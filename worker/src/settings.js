/**
 * Entity-aware settings access during the multi-entity migration.
 *
 * The old `settings` table is retained for one-company deployments and for
 * fixtures that intentionally stop before migration 0029. Once the additive
 * entity_settings table exists, selected entities read and write their own
 * rows. No caller supplies the company id; it comes from the server context.
 */

async function hasEntitySettingsTable(db) {
  const row = await db.prepare(
    "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'entity_settings'",
  ).first();
  return Boolean(row);
}

export async function loadSettings(db, companyId = 'default') {
  if (await hasEntitySettingsTable(db)) {
    const { results } = await db.prepare(
      'SELECT key, value FROM entity_settings WHERE company_id = ?',
    ).bind(companyId).all();
    if (results.length) return Object.fromEntries(results.map(row => [row.key, row.value]));
  }
  const { results } = await db.prepare('SELECT key, value FROM settings').all();
  return Object.fromEntries(results.map(row => [row.key, row.value]));
}

export async function copyLegacySettingsToEntity(db, companyId) {
  if (!(await hasEntitySettingsTable(db))) return;
  const { results } = await db.prepare('SELECT key, value FROM settings').all();
  if (!results.length) return;
  await db.batch(results.map(row => db.prepare(
    `INSERT INTO entity_settings (company_id, key, value)
     VALUES (?, ?, ?)
     ON CONFLICT(company_id, key) DO NOTHING`,
  ).bind(companyId, row.key, row.value)));
}

export async function writeSettings(db, companyId, entries) {
  await db.batch(await settingsWriteStatements(db, companyId, entries));
}

export async function settingsWriteStatements(db, companyId, entries) {
  if (await hasEntitySettingsTable(db)) {
    return entries.map(([key, value]) => db.prepare(
      `INSERT INTO entity_settings (company_id, key, value, updated_at)
       VALUES (?, ?, ?, CURRENT_TIMESTAMP)
       ON CONFLICT(company_id, key) DO UPDATE SET
          value = excluded.value, updated_at = CURRENT_TIMESTAMP`,
    ).bind(companyId, key, value));
  }
  const statement = db.prepare(
    `INSERT INTO settings (key, value) VALUES (?, ?)
     ON CONFLICT(key) DO UPDATE SET value = excluded.value`,
  );
  return entries.map(([key, value]) => statement.bind(key, value));
}
