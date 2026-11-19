# Phase 2 split-payment verification against local D1

This opt-in check exercises real HTTP requests and Wrangler's local D1, including
payment allocation persistence, supplier debit-note persistence, exact journals,
FIFO cost, retries and rejected requests. It uses an isolated database and test
credentials. It does not establish production deployment or completion of all
Phase 2 features.

## Prerequisites

- Run the following setup in **Windows PowerShell**, from the project root.
  Use Windows Node.js **22 or newer** with the installed Windows Wrangler
  dependencies. The recorded run used Windows Node.js 24 and Wrangler 4.136.3.
- Keep the existing dependency versions. If dependencies are absent, use the
  repository's documented `npm install` in `worker/` on Windows.
- Get explicit approval before applying local migrations. These steps allowlist
  only `0001`–`0005` and `0007`–`0008`; never use the default migrations directory for
  this check, because it also contains the deferred `0006` draft.
- Use a fresh persistence directory for a new verification session. If the
  directory below already contains another session, preserve it and agree on
  a new isolated session before proceeding; do not delete existing data.

## 1. Prepare the local-only configuration

From the project root, create the verification directory, then write this plain
JSON configuration. The test validates its name, entry point, fixed credentials
and dummy database identity before it reads D1 or submits fixtures.

```powershell
New-Item -ItemType Directory -Force .cloud-verification/local-migrations | Out-Null
@'
{
  "name": "pos-api-local-phase2-verify",
  "main": "../worker/src/index.js",
  "compatibility_date": "2026-09-01",
  "vars": {
    "POS_TOKEN": "test-token",
    "POS_ADMIN_TOKEN": "admin-token-x"
  },
  "d1_databases": [
    {
      "binding": "DB",
      "database_name": "pos-local-phase2-verify",
      "database_id": "00000000-0000-0000-0000-000000000007",
      "migrations_dir": "local-migrations"
    }
  ],
  "r2_buckets": [
    {
      "binding": "IMAGES",
      "bucket_name": "pos-images-local-phase2-verify",
      "remote": false
    }
  ]
}
'@ | Set-Content -Encoding ascii .cloud-verification/local-wrangler.jsonc
```

The optional local R2 binding is needed by image tests in the full Worker suite.
Both the dummy D1 identity and this bucket are local fixtures; use `--local`
and the configuration shown here for every Wrangler invocation.

## 2. Copy and apply the seven approved migrations

Still from the project root:

```powershell
$allowlist = @(
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0004_refunds.sql', '0005_actor_identity.sql', '0007_sale_payments.sql',
  '0008_supplier_returns.sql'
)
$allowlist | ForEach-Object {
  Copy-Item "worker/migrations/$_" ".cloud-verification/local-migrations/$_"
}
$actual = @(Get-ChildItem .cloud-verification/local-migrations -File | Select-Object -ExpandProperty Name)
if (Compare-Object ($allowlist | Sort-Object) ($actual | Sort-Object)) {
  throw 'Migration directory does not match the seven-file allowlist'
}
$env:CI = 'true'
$env:WRANGLER_SEND_METRICS = 'false'
node worker/node_modules/wrangler/bin/wrangler.js d1 migrations apply pos-local-phase2-verify --local --persist-to .cloud-verification/local-d1 --config .cloud-verification/local-wrangler.jsonc
```

Inspect the successful applied list. The test independently checks
`d1_migrations` contains exactly these seven names and no deferred auth tables.

## 3. Start the isolated Worker

From the project root, in a separate PowerShell window:

```powershell
$env:CI = 'true'
$env:WRANGLER_SEND_METRICS = 'false'
node worker/node_modules/wrangler/bin/wrangler.js dev --local --ip 127.0.0.1 --port 8817 --persist-to .cloud-verification/local-d1 --config .cloud-verification/local-wrangler.jsonc
```

Wait for `Ready on http://127.0.0.1:8817`. Keep this window open while checking.
The server and query commands must use the same persistence directory.

## 4. Run the split-payment check

Working directory: `worker/`, in another PowerShell window:

```powershell
$env:POS_API = 'http://127.0.0.1:8817'
$env:POS_TOKEN = 'test-token'
$env:POS_ADMIN_TOKEN = 'admin-token-x'
node --test test/split-payment-live.test.js
```

Run this test alone, against an otherwise idle database. It expects the reviewed
regular-dealer seed settings. Its zero-rated item fixtures and the supplier
debit-note fixture are created through the admin API; opening stock posts Stock
Dr / Opening Stock Adjustment Cr.
The split sale posts Cash Dr 200, Bank Dr 300, Sales Cr 500, COGS Dr 1000 and
Stock Cr 1000, all in integer paise. Each voucher and the trial balance must
balance. SQL inspection uses read-only `SELECT` queries on local D1.

Rejected allocations, incorrect totals, overstock and stale supplier-return
state must leave exact row, stock, voucher, invoice-series and SQLite sequence
snapshots unchanged. Retrying a successful sale or debit note must preserve the
complete stored snapshot.

With `POS_API` absent, the opt-in test skips without accessing the network or
D1. A different URL or credentials are rejected. It is run directly rather
than added to the default test list, because it requires this isolated setup.

## 5. Run the full suite and stop the server

After the split-payment check, from `worker/` with the same environment:

```powershell
npm test
```

The full suite changes fixture settings and stock, so perform the standalone
split check first. Save results and logs; the records remain in disposable
persistence for inspection. Stop the verification server with Ctrl+C in its
own window when finished. Do not reset or delete a shared/local database.
