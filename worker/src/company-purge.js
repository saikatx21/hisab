const quote = identifier => `"${identifier.replaceAll('"', '""')}"`;

function rows(result) {
  return result?.results ?? [];
}

function stripSqlComments(sql) {
  let output = '';
  let quote = '';
  for (let i = 0; i < sql.length; i += 1) {
    const char = sql[i];
    const next = sql[i + 1];
    if (quote) {
      output += char;
      if (char === quote) {
        if (next === quote && quote !== ']') output += sql[++i];
        else quote = '';
      } else if (quote === ']' && char === ']') {
        quote = '';
      }
      continue;
    }
    if (char === "'" || char === '"' || char === '`') {
      quote = char;
      output += char;
    } else if (char === '[') {
      quote = ']';
      output += char;
    } else if (char === '-' && next === '-') {
      while (i < sql.length && sql[i] !== '\n') i += 1;
      output += ' ';
    } else if (char === '/' && next === '*') {
      i += 2;
      while (i < sql.length && !(sql[i] === '*' && sql[i + 1] === '/')) i += 1;
      i += 1;
      output += ' ';
    } else {
      output += char;
    }
  }
  return output;
}

function splitSqlList(sql) {
  const parts = [];
  let start = 0;
  let depth = 0;
  let quote = '';
  for (let i = 0; i < sql.length; i += 1) {
    const char = sql[i];
    const next = sql[i + 1];
    if (quote) {
      if (char === quote) {
        if (next === quote && quote !== ']') i += 1;
        else quote = '';
      } else if (quote === ']' && char === ']') {
        quote = '';
      }
    } else if (char === "'" || char === '"' || char === '`') {
      quote = char;
    } else if (char === '[') {
      quote = ']';
    } else if (char === '(') {
      depth += 1;
    } else if (char === ')') {
      depth -= 1;
    } else if (char === ',' && depth === 0) {
      parts.push(sql.slice(start, i).trim());
      start = i + 1;
    }
  }
  parts.push(sql.slice(start).trim());
  return parts.filter(Boolean);
}

function readIdentifier(value) {
  const text = value.trimStart();
  const opener = text[0];
  const closer = opener === '[' ? ']' : opener;
  if (opener === '"' || opener === '`' || opener === '[') {
    let result = '';
    for (let i = 1; i < text.length; i += 1) {
      if (text[i] === closer) {
        if (text[i + 1] === closer && closer !== ']') {
          result += closer;
          i += 1;
        } else {
          return result;
        }
      } else {
        result += text[i];
      }
    }
    return '';
  }
  return /^[A-Za-z_][A-Za-z0-9_$]*/.exec(text)?.[0] ?? '';
}

function parseIdentifierList(value) {
  return splitSqlList(value).map(readIdentifier).filter(Boolean);
}

function tableBody(sql) {
  const cleaned = stripSqlComments(sql);
  const open = cleaned.indexOf('(');
  if (open < 0) return null;
  let depth = 0;
  let quote = '';
  for (let i = open; i < cleaned.length; i += 1) {
    const char = cleaned[i];
    const next = cleaned[i + 1];
    if (quote) {
      if (char === quote) {
        if (next === quote && quote !== ']') i += 1;
        else quote = '';
      } else if (quote === ']' && char === ']') {
        quote = '';
      }
    } else if (char === "'" || char === '"' || char === '`') {
      quote = char;
    } else if (char === '[') {
      quote = ']';
    } else if (char === '(') {
      depth += 1;
    } else if (char === ')' && --depth === 0) {
      return cleaned.slice(open + 1, i);
    }
  }
  return null;
}

function referencedTableAndColumns(definition) {
  const match = /\bREFERENCES\s+("(?:""|[^"])+"|`[^`]+`|\[[^\]]+\]|[A-Za-z_][A-Za-z0-9_$]*)(?:\s*\(([^)]*)\))?/i.exec(definition);
  if (!match) return null;
  return { table: readIdentifier(match[1]), columns: match[2] ? parseIdentifierList(match[2]) : [] };
}

/** Parse only structural facts from SQLite's stored CREATE TABLE statement. */
function parseTableSchema(name, sql) {
  const body = typeof sql === 'string' ? tableBody(sql) : null;
  if (body == null) throw new Error(`could not read schema for table ${name}`);
  const columns = new Set();
  const primaryColumns = [];
  const foreignKeys = [];
  let foreignKeyId = 0;

  for (const rawDefinition of splitSqlList(body)) {
    let definition = rawDefinition.trim();
    definition = definition.replace(/^CONSTRAINT\s+(?:"(?:""|[^"])+"|`[^`]+`|\[[^\]]+\]|[A-Za-z_][A-Za-z0-9_$]+)\s+/i, '');
    if (/^PRIMARY\s+KEY\b/i.test(definition)) {
      const key = /\(([^)]*)\)/.exec(definition);
      if (key) parseIdentifierList(key[1]).forEach((column, index) => primaryColumns.push({ column, index: index + 1 }));
      continue;
    }
    if (/^FOREIGN\s+KEY\b/i.test(definition)) {
      const key = /FOREIGN\s+KEY\s*\(([^)]*)\)/i.exec(definition);
      const target = referencedTableAndColumns(definition);
      if (!key || !target?.table) continue;
      const from = parseIdentifierList(key[1]);
      const id = foreignKeyId++;
      from.forEach((column, index) => foreignKeys.push({
        id,
        seq: index,
        table: target.table,
        from: column,
        to: target.columns[index] ?? null,
      }));
      continue;
    }

    const column = readIdentifier(definition);
    if (!column) continue;
    columns.add(column);
    if (/\bPRIMARY\s+KEY\b/i.test(definition)) primaryColumns.push({ column, index: 1 });
    const target = referencedTableAndColumns(definition);
    if (target?.table) foreignKeys.push({
      id: foreignKeyId++,
      seq: 0,
      table: target.table,
      from: column,
      to: target.columns[0] ?? null,
    });
  }

  return {
    columns,
    primaryKey: primaryColumns.sort((a, b) => a.index - b.index).map(item => item.column),
    foreignKeys,
  };
}

/** Delete one non-default tenant and all rows that exist only beneath it. */
export async function purgeCompanyData(db, companyId) {
  const tableRows = rows(await db.prepare(
    "SELECT name, sql FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
  ).all());
  const schemas = new Map();
  for (const { name, sql } of tableRows) {
    if (typeof name !== 'string' || !/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) continue;
    schemas.set(name, parseTableSchema(name, sql));
  }

  if (!schemas.has('companies') || !schemas.has('auth_users')) {
    throw new Error('company registry is unavailable');
  }

  // Each predicate selects only rows owned by this company. Tables with a
  // company_id are roots; unscoped detail tables are reached through their
  // foreign keys. Global identities and shared ledgers are deliberately not
  // roots, so deleting one tenant cannot remove a person's other companies.
  const predicates = new Map();
  const queue = [];
  for (const [name, schema] of schemas) {
    if (name === 'companies') {
      predicates.set(name, [{ sql: `${quote('id')} = ?`, params: [companyId], path: new Set([name]) }]);
      queue.push(name);
    } else if (schema.columns.has('company_id')) {
      predicates.set(name, [{ sql: `${quote('company_id')} = ?`, params: [companyId], path: new Set([name]) }]);
      queue.push(name);
    }
  }

  while (queue.length) {
    const parentName = queue.shift();
    const parentSchema = schemas.get(parentName);
    const parentPredicates = predicates.get(parentName) ?? [];
    for (const [childName, childSchema] of schemas) {
      if (childName === 'people' || childSchema.columns.has('company_id')) continue;
      const groups = new Map();
      for (const foreignKey of childSchema.foreignKeys) {
        if (foreignKey.table !== parentName) continue;
        const group = groups.get(foreignKey.id) ?? [];
        group.push(foreignKey);
        groups.set(foreignKey.id, group);
      }
      if (!groups.size) continue;

      const childPredicates = predicates.get(childName) ?? [];
      let added = false;
      for (const foreignKeys of groups.values()) {
        const ordered = foreignKeys.sort((a, b) => Number(a.seq) - Number(b.seq));
        for (const parentPredicate of parentPredicates) {
          if (parentPredicate.path.has(childName)) continue;
          const rawParentColumns = ordered.map(key => key.to || parentSchema.primaryKey[0]);
          if (ordered.some(key => !key.from) || rawParentColumns.some(column => !column)) continue;
          const childColumns = ordered.map(key => quote(key.from));
          const parentColumns = rawParentColumns.map(quote);
          const tuple = childColumns.length === 1 ? childColumns[0] : `(${childColumns.join(', ')})`;
          const selected = parentColumns.join(', ');
          const sql = `${tuple} IN (SELECT ${selected} FROM ${quote(parentName)} WHERE ${parentPredicate.sql})`;
          if (childPredicates.some(item => item.sql === sql)) continue;
          childPredicates.push({
            sql,
            params: [...parentPredicate.params],
            path: new Set([...parentPredicate.path, childName]),
          });
          added = true;
        }
      }
      if (added) {
        predicates.set(childName, childPredicates);
        queue.push(childName);
      }
    }
  }

  // Build a child-before-parent order from the discovered schema graph.
  const targeted = new Set(predicates.keys());
  const children = new Map([...targeted].map(name => [name, new Set()]));
  for (const [childName, schema] of schemas) {
    if (!targeted.has(childName)) continue;
    for (const foreignKey of schema.foreignKeys) {
      // Self-referencing company tables (such as the chart of accounts) are
      // deleted by one company-scoped DELETE statement. Treating the self FK
      // as a table-order dependency creates a false graph cycle and aborts the purge.
      if (foreignKey.table !== childName && targeted.has(foreignKey.table)) {
        children.get(foreignKey.table).add(childName);
      }
    }
  }
  const orderedTables = [];
  const visiting = new Set();
  const visited = new Set();
  const visit = name => {
    if (visited.has(name)) return;
    // The batch below defers FK checks until its transaction commits, so a
    // cycle between tenant tables is safe to delete as one atomic operation.
    if (visiting.has(name)) return;
    visiting.add(name);
    for (const child of children.get(name) ?? []) visit(child);
    visiting.delete(name);
    visited.add(name);
    orderedTables.push(name);
  };
  for (const name of targeted) visit(name);

  const statements = [
    db.prepare('PRAGMA defer_foreign_keys = ON'),
    // This single-use marker is created and consumed inside the same atomic
    // batch. Database immutability triggers allow deletion only while this
    // owner-authorized company purge is in progress.
    db.prepare('INSERT INTO company_purge_permits (company_ref) VALUES (?)').bind(companyId),
    ...orderedTables.map(name => {
      const alternatives = predicates.get(name);
      const where = alternatives.map(item => `(${item.sql})`).join(' OR ');
      const params = alternatives.flatMap(item => item.params);
      return db.prepare(`DELETE FROM ${quote(name)} WHERE ${where}`).bind(...params);
    }),
    db.prepare('DELETE FROM company_purge_permits WHERE company_ref = ?').bind(companyId),
  ];
  if (!statements.length) throw new Error('company data schema is empty');
  await db.batch(statements);
}
