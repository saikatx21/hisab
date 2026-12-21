import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const schemaDir = new URL('../app/schemas/com.example.pos.data.PosDb/', import.meta.url);
const sourcePath = fileURLToPath(new URL('../app/src/main/java/com/example/pos/data/Db.kt', import.meta.url));
const schema = version => JSON.parse(readFileSync(new URL(`${version}.json`, schemaDir), 'utf8')).database.entities;
const entity = (entities, tableName) => {
  const value = entities.find(row => row.tableName === tableName);
  assert.ok(value, `Room schema is missing ${tableName}`);
  return value;
};

test('Room 17 to 18 preserves rows, quarantines unsequenced outbox entries and matches schema 18', () => {
  const oldEntities = schema('17');
  const newEntities = schema('18');
  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    for (const tableName of ['local_sale_documents', 'local_sale_verification_outbox']) {
      const table = entity(oldEntities, tableName);
      db.exec(table.createSql.replaceAll('${TABLE_NAME}', tableName));
      for (const index of table.indices) db.exec(index.createSql.replaceAll('${TABLE_NAME}', tableName));
    }

    const insertDocument = db.prepare(
      'INSERT INTO local_sale_documents VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
    );
    const insertOutbox = db.prepare(
      `INSERT INTO local_sale_verification_outbox
       (scope, client_ref, business_date, created_at_millis, status, attempt_count, verified_at_millis)
       VALUES (?, ?, ?, ?, ?, ?, ?)`,
    );
    insertDocument.run('company-a', 'legacy-pending', '2026-12-16', 'INV-1', 100, 'cash', null, '{}', '{}', 1000);
    insertOutbox.run('company-a', 'legacy-pending', '2026-12-16', 1000, 'pending', 2, null);
    insertDocument.run('company-a', 'legacy-verified', '2026-12-16', 'INV-2', 200, 'cash', null, '{}', '{}', 2000);
    insertOutbox.run('company-a', 'legacy-verified', '2026-12-16', 2000, 'verified', 1, 3000);

    const source = readFileSync(sourcePath, 'utf8');
    const start = source.indexOf('val MIGRATION_17_18');
    const end = source.indexOf('val MIGRATION_18_19', start);
    assert.ok(start >= 0 && end > start, 'Room migrations 17→18 and 18→19 must be present');
    const block = source.slice(start, end);
    const statements = [...block.matchAll(/db\.execSQL\(\s*"([^"]+)"\s*(?:,\s*)?\)/g)]
      .map(match => match[1]);
    assert.equal(statements.length, 4, 'all migration SQL statements must be exercised');
    for (const statement of statements) db.exec(statement);

    for (const tableName of ['local_sale_documents', 'local_sale_verification_outbox']) {
      assert.deepEqual(
        db.prepare(`PRAGMA table_info(${tableName})`).all().map(column => column.name),
        entity(newEntities, tableName).fields.map(field => field.columnName),
      );
      const actualIndexes = new Set(db.prepare(`PRAGMA index_list(${tableName})`).all().map(index => index.name));
      for (const expected of entity(newEntities, tableName).indices) assert.ok(actualIndexes.has(expected.name));
    }

    const migratedDocument = db.prepare(
      `SELECT scope, client_ref, business_date, document_number, total_paise, payment_mode,
              party_id, source_json, calculation_json, created_at_millis, device_id, device_sequence
       FROM local_sale_documents WHERE client_ref = ?`,
    ).get('legacy-pending');
    assert.deepEqual({ ...migratedDocument }, {
      scope: 'company-a',
      client_ref: 'legacy-pending',
      business_date: '2026-12-16',
      document_number: 'INV-1',
      total_paise: 100,
      payment_mode: 'cash',
      party_id: null,
      source_json: '{}',
      calculation_json: '{}',
      created_at_millis: 1000,
      device_id: null,
      device_sequence: null,
    }, 'migration must preserve the posted source document and leave legacy sequence fields empty');

    const pending = db.prepare(
      'SELECT status, last_error_code, attempt_count FROM local_sale_verification_outbox WHERE client_ref = ?',
    ).get('legacy-pending');
    assert.equal(pending.status, 'unsequenced_legacy');
    assert.equal(pending.last_error_code, 'unsequenced_legacy');
    assert.equal(pending.attempt_count, 2);
    const verified = db.prepare(
      'SELECT status, verified_at_millis FROM local_sale_verification_outbox WHERE client_ref = ?',
    ).get('legacy-verified');
    assert.equal(verified.status, 'verified');
    assert.equal(verified.verified_at_millis, 3000);

    db.prepare('UPDATE local_sale_documents SET device_id = ?, device_sequence = ? WHERE client_ref = ?')
      .run('device-x', 1, 'legacy-pending');
    assert.throws(
      () => db.prepare('UPDATE local_sale_documents SET device_id = ?, device_sequence = ? WHERE client_ref = ?')
        .run('device-x', 1, 'legacy-verified'),
      /unique/i,
      'the per-company device sequence index must reject duplicates',
    );
  } finally {
    db.close();
  }
});

test('an upgraded v17 outbox keeps its CHECK, pending history and immutable documents on opening v18', () => {
  const db = new DatabaseSync(':memory:');
  try {
    db.exec('PRAGMA foreign_keys = ON');
    const source = readFileSync(sourcePath, 'utf8');
    const migration = name => {
      const start = source.indexOf('val ' + name + ' = object : Migration(');
      assert.ok(start >= 0, name + ' is declared');
      const block = source.slice(start, source.indexOf('\n}', start));
      const statements = [...block.matchAll(/db\.execSQL\(\s*(?:"""([\s\S]*?)"""|"([^"]+)")\s*,?\s*\)/g)];
      assert.ok(statements.length, name + ' has SQL');
      for (const [, multiline, single] of statements) db.exec(multiline ?? single);
    };
    // Generated Room CREATE statements omit CHECKs and triggers from installed migrations.
    for (const name of ['MIGRATION_11_12', 'MIGRATION_12_13', 'MIGRATION_14_15']) migration(name);
    const sale = db.prepare('INSERT INTO local_sale_documents VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?, ?)');
    const outbox = db.prepare('INSERT INTO local_sale_verification_outbox VALUES (?, ?, ?, ?, ?, 3, 700, NULL, ?)');
    for (const scope of ['shop-a', 'shop-b']) {
      for (const status of ['pending', 'verified', 'mismatch']) {
        sale.run(scope, status, '2026-12-15', 'INV-' + status, 100, 'cash', '{}', '{}', 500);
        outbox.run(scope, status, '2026-12-15', 500, status, status === 'verified' ? 800 : null);
      }
    }
    assert.match(source, /addMigrations\([^)]*COMPATIBLE_17_18/);
    assert.match(source, /val COMPATIBLE_17_18[^]*?MIGRATION_17_18\.migrate\(db\)/);
    migration('COMPATIBLE_17_18');
    migration('MIGRATION_17_18');
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM local_sale_documents WHERE device_sequence IS NULL AND device_id IS NULL').get().n, 6);
    const rows = db.prepare('SELECT * FROM local_sale_verification_outbox ORDER BY scope, client_ref').all();
    assert.equal(rows.length, 6);
    for (const row of rows) {
      assert.equal(row.attempt_count, 3);
      assert.equal(row.last_attempt_at_millis, 700);
      assert.equal(row.verified_at_millis, row.client_ref === 'verified' ? 800 : null);
      if (row.client_ref === 'pending') {
        assert.equal(row.last_error_code, 'unsequenced_legacy');
        assert.notEqual(row.status, 'pending');
        assert.notEqual(row.status, 'verified');
      } else assert.equal(row.status, row.client_ref);
    }
    assert.deepEqual(db.prepare('PRAGMA foreign_key_check').all(), []);
    assert.throws(() => db.exec("UPDATE local_sale_verification_outbox SET status = 'bad'"), /CHECK/);
    assert.throws(() => db.exec('UPDATE local_sale_documents SET total_paise = 1'), /immutable/);
  } finally {
    db.close();
  }
});
