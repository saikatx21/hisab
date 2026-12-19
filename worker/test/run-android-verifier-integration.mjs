import { createServer } from 'node:http';
import { spawn } from 'node:child_process';
import { createHash, generateKeyPairSync } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, '../..');
const migrationNames = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql', '0004_refunds.sql', '0005_actor_identity.sql',
  '0007_sale_payments.sql', '0008_supplier_returns.sql',
  '0026_core_financial_company_scope.sql', '0040_locations.sql',
  '0050_quantity_milliunits.sql', '0018_auth_users_sessions.sql',
  '0086_offline_sync_devices.sql', '0087_offline_sale_verification_checkpoints.sql',
  '0090_product_gst_rate_history.sql',
];
const sqlite = new DatabaseSync(':memory:');
sqlite.exec('PRAGMA foreign_keys = ON');
for (const name of migrationNames) sqlite.exec(readFileSync(resolve(here, '../migrations', name), 'utf8'));

const companyId = 'company-a';
const sessionToken = 'a'.repeat(64);
const user = sqlite.prepare(`INSERT INTO auth_users (company_id, username, password_hash, role, display_name)
  VALUES (?, 'android-verifier-test', 'unused', 'admin', 'Android Verifier Test')`).run(companyId);
const userId = Number(user.lastInsertRowid);
sqlite.prepare('INSERT INTO auth_sessions (token_hash, user_id, company_id, expires_at) VALUES (?, ?, ?, ?)')
  .run(createHash('sha256').update(sessionToken).digest('hex'), userId, companyId, '2999-01-01T00:00:00Z');
const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
const publicKeySpki = publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
const deviceId = createHash('sha256').update(publicKey.export({ type: 'spki', format: 'der' })).digest('hex');
sqlite.prepare(`INSERT INTO offline_sync_devices
  (company_id, device_id, user_id, public_key_spki, display_name, role, status, is_primary_writer)
  VALUES (?, ?, ?, ?, 'Robolectric verifier device', 'admin', 'active', 1)`)
  .run(companyId, deviceId, userId, publicKeySpki);
sqlite.prepare(`INSERT INTO products
  (id, name, price, stock, category, company_id, kind, gst_rate_bps, unit)
  VALUES ('tea-1', 'Tea', 11800, 0, 'tea', ?, 'good', 1800, 'PCS')`).run(companyId);
sqlite.prepare(`INSERT INTO product_gst_rate_history
  (company_id, product_id, gst_rate_bps, effective_from) VALUES (?, 'tea-1', 1800, '2026-12-01')`).run(companyId);
sqlite.prepare('INSERT INTO locations (id, company_id, name) VALUES (?, ?, ?)')
  .run('loc_main_company-a', companyId, 'Main');
sqlite.prepare(`INSERT INTO stock_lots
  (id, product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise,
   purchase_line_id, received_at, company_id, qty_in_milli, qty_remaining_milli, location_id)
  VALUES (17, 'tea-1', 2.5, 2.5, 6250, 6250, NULL, '2026-12-15T00:00:00Z', ?, 2500, 2500, 'loc_main_company-a')`).run(companyId);

function statement(sql, params = []) {
  return {
    bind: (...values) => statement(sql, values),
    async all() { return { results: sqlite.prepare(sql).all(...params) }; },
    async first() { return sqlite.prepare(sql).get(...params) ?? null; },
    async run() { return sqlite.prepare(sql).run(...params); },
  };
}
const env = {
  COMPANY_ID: companyId,
  POS_ADMIN_TOKEN: 'admin-token-x',
  POS_TOKEN: 'test-token',
  DB: { prepare: sql => statement(sql) },
};

const server = createServer(async (incoming, outgoing) => {
  try {
    const chunks = [];
    for await (const chunk of incoming) chunks.push(chunk);
    const body = Buffer.concat(chunks);
    const request = new Request(`https://worker.test${incoming.url}`, {
      method: incoming.method,
      headers: incoming.headers,
      ...(body.length ? { body } : {}),
    });
    const response = await worker.fetch(request, env);
    outgoing.writeHead(response.status, Object.fromEntries(response.headers.entries()));
    outgoing.end(Buffer.from(await response.arrayBuffer()));
  } catch (error) {
    outgoing.writeHead(500, { 'content-type': 'application/json' });
    outgoing.end(JSON.stringify({ error: String(error?.stack ?? error) }));
  }
});

const address = await new Promise((resolveAddress, reject) => {
  server.once('error', reject);
  server.listen(0, '127.0.0.1', () => resolveAddress(server.address()));
});
const gradle = process.env.GRADLE_EXE;
if (!gradle || !process.env.JAVA_HOME) throw new Error('Set GRADLE_EXE and JAVA_HOME before running this integration test');

function launchGradle(args, env) {
  if (process.platform !== 'win32') return spawn(gradle, args, { cwd: repo, stdio: 'inherit', env });
  const quote = value => `'${value.replaceAll("'", "''")}'`;
  const script = `$exe=${quote(gradle)}; $gradleArgs=@(${args.map(quote).join(',')}); & $exe @gradleArgs; exit $LASTEXITCODE`;
  const encoded = Buffer.from(script, 'utf16le').toString('base64');
  return spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', encoded], {
    cwd: repo,
    stdio: 'inherit',
    env,
  });
}

try {
  const args = [
    '--no-daemon', '--project-dir', resolve(repo, 'android'),
    `--project-prop=buildOut=${resolve(process.env.ANDROID_BUILD_OUT ?? resolve(repo, '..', 'pos-build', 'slice2-integration')).replaceAll('\\', '/')}`,
    '--project-prop=ksp.incremental=false',
    `--project-prop=apiBase=http://127.0.0.1:${address.port}`,
    '--project-prop=apiToken=robolectric-local-worker-test',
    ':app:testDebugUnitTest',
    '--tests', 'com.example.pos.sync.LocalSaleVerificationWorkerRecoveryTest.androidSignedSalePassesThroughRealWorker',
  ];
  const child = launchGradle(args, {
      ...process.env,
      ANDROID_LOCAL_VERIFIER_INTEGRATION: '1',
      ANDROID_LOCAL_VERIFIER_BASE: `http://127.0.0.1:${address.port}`,
      ANDROID_LOCAL_VERIFIER_COMPANY: companyId,
      ANDROID_LOCAL_VERIFIER_SESSION: sessionToken,
      ANDROID_LOCAL_VERIFIER_PRIVATE_KEY: privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64'),
      ANDROID_LOCAL_VERIFIER_PUBLIC_KEY: publicKey.export({ type: 'spki', format: 'der' }).toString('base64'),
  });
  const exitCode = await new Promise((resolveExit, reject) => {
    child.once('error', reject);
    child.once('close', resolveExit);
  });
  if (exitCode !== 0) process.exitCode = exitCode ?? 1;
  else {
    const checkpoints = sqlite.prepare(`SELECT sale_count, first_sequence, last_sequence, cutoff_kind
      FROM offline_sale_verification_checkpoints
      WHERE company_id = ? AND device_id = ? AND business_date = '2026-12-15' ORDER BY cutoff_kind`).all(companyId, deviceId);
    const interim = checkpoints.find(row => row.cutoff_kind === '16:00');
    const close = checkpoints.find(row => row.cutoff_kind === '00:00');
    if (checkpoints.length !== 2 || !interim || Number(interim.sale_count) !== 1 ||
        Number(interim.first_sequence) !== 1 || Number(interim.last_sequence) !== 1 ||
        !close || Number(close.sale_count) !== 2 || Number(close.first_sequence) !== 1 || Number(close.last_sequence) !== 2) {
      throw new Error('The real Worker did not persist the expected signed 16:00 and midnight checkpoints');
    }
    const mismatchCheckpointCount = Number(sqlite.prepare(`SELECT COUNT(*) AS count
      FROM offline_sale_verification_checkpoints
      WHERE company_id = ? AND device_id = ? AND business_date = '2026-12-16'`).get(companyId, deviceId).count);
    if (mismatchCheckpointCount !== 0) throw new Error('A mismatched sale unexpectedly advanced the signed checkpoint');
    const transactionRows = ['sales', 'vouchers', 'voucher_lines']
      .map(table => Number(sqlite.prepare(`SELECT COUNT(*) AS count FROM ${table}`).get().count));
    const lot = sqlite.prepare('SELECT qty_remaining_milli, cost_remaining_paise FROM stock_lots WHERE id = 17').get();
    if (transactionRows.some(count => count !== 0) || Number(lot.qty_remaining_milli) !== 2500 || Number(lot.cost_remaining_paise) !== 6250) {
      throw new Error('The verifier changed transaction tables or trusted FIFO stock');
    }
    console.log('Real Worker accepted Android signatures, replayed 16:00 and midnight, retained the day prefix, reported a later mismatch without advancing its checkpoint, and left transaction/FIFO data unchanged.');
  }
} finally {
  await new Promise(resolveClose => server.close(resolveClose));
  sqlite.close();
}
