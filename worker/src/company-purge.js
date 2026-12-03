const quote = identifier => `"${identifier.replaceAll('"', '""')}"`;

function rows(result) {
  return result?.results ?? [];
}

/** Delete one non-default tenant and all rows that exist only beneath it. */
export async function purgeCompanyData(db, companyId) {
  const tableRows = rows(await db.prepare(
    "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
  ).all());
  const schemaRequests = [];
  for (const { name } of tableRows) {
    if (typeof name !== 'string' || !/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) continue;
    const table = quote(name);
    schemaRequests.push(
      { name, kind: 'columns', sql: 'PRAGMA table_info(' + table + ')' },
      { name, kind: 'foreignKeys', sql: 'PRAGMA foreign_key_list(' + table + ')' },
    );
  }

  // One D1 batch keeps schema discovery below the per-invocation query budget
  // even as the product gains tenant-scoped tables. Results stay paired by index.
  const schemaResults = await db.batch(schemaRequests.map(request => db.prepare(request.sql)));
  const schemas = new Map();
  schemaRequests.forEach((request, index) => {
    const metadata = rows(schemaResults[index]);
    const schema = schemas.get(request.name) ?? {
      columns: new Set(),
      primaryKey: [],
      foreignKeys: [],
    };
    if (request.kind === 'columns') {
      schema.columns = new Set(metadata.map(column => column.name));
      schema.primaryKey = metadata.filter(column => Number(column.pk) > 0)
        .sort((a, b) => Number(a.pk) - Number(b.pk)).map(column => column.name);
    } else {
      schema.foreignKeys = metadata;
    }
    schemas.set(request.name, schema);
  });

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
          const selected = parentColumns.length === 1 ? parentColumns[0] : `(${parentColumns.join(', ')})`;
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

  const statements = [db.prepare('PRAGMA defer_foreign_keys = ON'), ...orderedTables.map(name => {
    const alternatives = predicates.get(name);
    const where = alternatives.map(item => `(${item.sql})`).join(' OR ');
    const params = alternatives.flatMap(item => item.params);
    return db.prepare(`DELETE FROM ${quote(name)} WHERE ${where}`).bind(...params);
  })];
  if (!statements.length) throw new Error('company data schema is empty');
  await db.batch(statements);
}
