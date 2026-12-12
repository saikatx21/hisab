import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import worker from '../src/index.js';

const POS = 'test-pos-token';
const ADMIN = 'test-admin-token';
const migrations = [
  '0001_initial.sql', '0002_foundation.sql', '0003_items_images.sql',
  '0025_core_catalog_company_scope.sql', '0004_refunds.sql', '0005_actor_identity.sql',
  '0007_sale_payments.sql', '0008_supplier_returns.sql', '0009_service_rate_cards.sql',
  '0010_projects_timesheets.sql', '0011_service_posting_foundation.sql',
  '0012_service_billing_gating.sql', '0013_service_invoices.sql',
  '0014_service_receipts.sql', '0015_tds_receipts_26as.sql', '0016_service_wip.sql',
  '0017_service_over_time.sql', '0018_auth_users_sessions.sql',
  '0069_auth_session_refresh_tokens.sql', '0019_parties.sql',
  '0020_party_transactions.sql', '0021_party_invoices.sql', '0022_stock_adjustments.sql',
  '0023_party_groups.sql', '0026_core_financial_company_scope.sql',
  '0027_credit_note_company_scope.sql', '0040_locations.sql',
  '0049_import_template_fields.sql', '0050_quantity_milliunits.sql',
  '0051_stock_adjustment_quantity_milli.sql', '0052_item_party_attribution.sql',
  '0046_security.sql', '0055_party_network_invites.sql', '0056_party_reminder_settings.sql',
].map(name => readFileSync(new URL(`../migrations/${name}`, import.meta.url), 'utf8'));

function fixture(t) {
  const sqlite = new DatabaseSync(':memory:');
  sqlite.exec('PRAGMA foreign_keys = ON');
  for (const sql of migrations) sqlite.exec(sql);
  t.after(() => sqlite.close());
  function statement(sql, params = []) {
    return {
      bind: (...values) => statement(sql, values),
      async all() { return { results: sqlite.prepare(sql).all(...params) }; },
      async first() { return sqlite.prepare(sql).get(...params) ?? null; },
      async run() { return sqlite.prepare(sql).run(...params); },
    };
  }
  const DB = {
    prepare: sql => statement(sql),
    async batch(statements) {
      sqlite.exec('BEGIN');
      try {
        const results = [];
        for (const item of statements) results.push(await item.run());
        sqlite.exec('COMMIT');
        return results;
      } catch (error) {
        sqlite.exec('ROLLBACK');
        throw error;
      }
    },
  };
  const callAs = companyId => (path, { token = ADMIN, method = 'GET', body } = {}) => {
    const headers = new Headers({ Authorization: `Bearer ${token}` });
    if (body !== undefined) headers.set('Content-Type', 'application/json');
    return worker.fetch(new Request(`https://worker.test${path}`, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    }), { DB, COMPANY_ID: companyId, POS_TOKEN: POS, POS_ADMIN_TOKEN: ADMIN });
  };
  return { sqlite, callAs };
}

function insertParty(sqlite, companyId, code, name) {
  const result = sqlite.prepare(
    `INSERT INTO parties (company_id, code, name, party_type)
     VALUES (?, ?, ?, 'customer')`
  ).run(companyId, code, name);
  return Number(result.lastInsertRowid);
}

test('party network shares only a local party name after explicit one-time acceptance', async t => {
  const f = fixture(t);
  const inviter = f.callAs('company-a');
  const invitee = f.callAs('company-b');
  const inviterPartyId = insertParty(f.sqlite, 'company-a', 'VEND-A', 'Local Vendor Contact');
  const inviteePartyId = insertParty(f.sqlite, 'company-b', 'CUST-B', 'Local Customer Contact');

  const issued = await inviter('/party-network/invitations', {
    method: 'POST', body: { party_id: inviterPartyId },
  });
  const invite = await issued.json();
  assert.equal(issued.status, 201, JSON.stringify(invite));
  assert.match(invite.invite_code, /^[0-9a-f]{64}$/);
  assert.notEqual(
    f.sqlite.prepare('SELECT invite_code_hash FROM party_network_invites WHERE id = ?').get(invite.invitation_id).invite_code_hash,
    invite.invite_code,
  );
  assert.equal(
    f.sqlite.prepare("SELECT COUNT(*) n FROM audit_log WHERE action = 'party_network.invite'").get().n,
    1,
  );

  const pending = await (await inviter('/party-network')).json();
  assert.equal(pending.length, 1);
  assert.equal(pending[0].name, 'Local Vendor Contact');
  assert.equal(pending[0].status, 'pending');
  assert.equal(JSON.stringify(pending).includes('company-b'), false);

  const accepted = await invitee('/party-network/accept', {
    method: 'POST', body: { invite_code: invite.invite_code, party_id: inviteePartyId },
  });
  assert.equal(accepted.status, 200, await accepted.text());
  assert.equal(
    f.sqlite.prepare("SELECT COUNT(*) n FROM audit_log WHERE action = 'party_network.accept'").get().n,
    1,
  );
  assert.equal(
    f.sqlite.prepare("SELECT COUNT(*) n FROM audit_log WHERE company_id = 'company-a' AND action = 'party_network.link_changed'").get().n,
    1,
  );

  const inviterNetwork = await (await inviter('/party-network')).json();
  const inviteeNetwork = await (await invitee('/party-network')).json();
  assert.deepEqual(inviterNetwork.map(row => [row.party_id, row.name, row.status]), [
    [inviterPartyId, 'Local Vendor Contact', 'accepted'],
  ]);
  assert.deepEqual(inviteeNetwork.map(row => [row.party_id, row.name, row.status]), [
    [inviteePartyId, 'Local Customer Contact', 'accepted'],
  ]);
  assert.equal(JSON.stringify(inviterNetwork).includes('Local Customer Contact'), false);
  assert.equal(JSON.stringify(inviteeNetwork).includes('Local Vendor Contact'), false);

  const inviterParties = await (await inviter('/parties')).json();
  const inviteeParties = await (await invitee('/parties')).json();
  assert.equal(inviterParties[0].network_linked, 1);
  assert.equal(inviteeParties[0].network_linked, 1);

  const replay = await invitee('/party-network/accept', {
    method: 'POST', body: { invite_code: invite.invite_code, party_id: inviteePartyId },
  });
  assert.equal(replay.status, 409);

  const unlinked = await invitee(`/party-network/invitations/${invite.invitation_id}/revoke`, { method: 'POST' });
  assert.equal(unlinked.status, 200);
  assert.deepEqual(await (await inviter('/party-network')).json(), []);
  assert.deepEqual(await (await invitee('/party-network')).json(), []);
  const inviterPartiesAfterRemoval = await (await inviter('/parties')).json();
  assert.equal(inviterPartiesAfterRemoval[0].network_linked, 0);
  assert.equal(
    f.sqlite.prepare("SELECT COUNT(*) n FROM audit_log WHERE company_id = 'company-a' AND action = 'party_network.link_changed'").get().n,
    2,
  );
});

test('party network is tenant-scoped, revocable, and unavailable to the till token', async t => {
  const f = fixture(t);
  const inviter = f.callAs('company-a');
  const other = f.callAs('company-c');
  const partyId = insertParty(f.sqlite, 'company-a', 'CUST-A', 'Company A Customer');
  const issued = await inviter('/party-network/invitations', { method: 'POST', body: { party_id: partyId } });
  const invite = await issued.json();

  const denied = await inviter('/party-network', { token: POS });
  assert.equal(denied.status, 401);
  assert.deepEqual(await (await other('/party-network')).json(), []);
  const wrongTenantRevoke = await other(`/party-network/invitations/${invite.invitation_id}/revoke`, { method: 'POST' });
  assert.equal(wrongTenantRevoke.status, 404);

  const revoked = await inviter(`/party-network/invitations/${invite.invitation_id}/revoke`, { method: 'POST' });
  assert.equal(revoked.status, 200);
  assert.equal(
    f.sqlite.prepare("SELECT COUNT(*) n FROM audit_log WHERE action = 'party_network.revoke'").get().n,
    1,
  );
  const replay = await other('/party-network/accept', {
    method: 'POST', body: { invite_code: invite.invite_code, party_id: insertParty(f.sqlite, 'company-c', 'CUST-C', 'Company C Customer') },
  });
  assert.equal(replay.status, 409);
});

test('party reminder settings are company-scoped, validated, and audited without sending messages', async t => {
  const f = fixture(t);
  const companyA = f.callAs('company-a');
  const companyB = f.callAs('company-b');
  const initial = await companyA('/party-reminder-settings');
  assert.equal(initial.status, 200);
  assert.deepEqual(await initial.json(), {
    enabled: false, first_after_days: null, repeat_every_days: null,
  });

  const invalid = await companyA('/party-reminder-settings', {
    method: 'POST', body: { enabled: true, first_after_days: 0, repeat_every_days: 7 },
  });
  assert.equal(invalid.status, 400);
  const missingSchedule = await companyA('/party-reminder-settings', {
    method: 'POST', body: { enabled: true, first_after_days: 7, repeat_every_days: null },
  });
  assert.equal(missingSchedule.status, 400);

  const saved = await companyA('/party-reminder-settings', {
    method: 'POST', body: { enabled: true, first_after_days: 10, repeat_every_days: 5 },
  });
  assert.equal(saved.status, 200);
  assert.deepEqual(await saved.json(), {
    enabled: true, first_after_days: 10, repeat_every_days: 5,
  });
  assert.deepEqual(await (await companyB('/party-reminder-settings')).json(), {
    enabled: false, first_after_days: null, repeat_every_days: null,
  });
  const audit = f.sqlite.prepare(
    "SELECT action, detail FROM audit_log WHERE action = 'party.reminder_settings.update'",
  ).get();
  assert.equal(audit.action, 'party.reminder_settings.update');
  assert.match(audit.detail, /"before"/);
  assert.match(audit.detail, /"after"/);
});

test('party network excludes expired invitations and rejects their codes', async t => {
  const f = fixture(t);
  const inviter = f.callAs('company-a');
  const invitee = f.callAs('company-b');
  const inviterPartyId = insertParty(f.sqlite, 'company-a', 'VEND-EXP', 'Expiring Vendor');
  const inviteePartyId = insertParty(f.sqlite, 'company-b', 'CUST-EXP', 'Local Customer');
  const response = await inviter('/party-network/invitations', {
    method: 'POST', body: { party_id: inviterPartyId },
  });
  const invite = await response.json();
  assert.equal(response.status, 201);
  f.sqlite.prepare('UPDATE party_network_invites SET expires_at = ? WHERE id = ?')
    .run('2000-01-01T00:00:00.000Z', invite.invitation_id);

  assert.deepEqual(await (await inviter('/party-network')).json(), []);
  const accepted = await invitee('/party-network/accept', {
    method: 'POST', body: { invite_code: invite.invite_code, party_id: inviteePartyId },
  });
  assert.equal(accepted.status, 409);
  assert.equal(f.sqlite.prepare("SELECT status FROM party_network_invites WHERE id = ?")
    .get(invite.invitation_id).status, 'pending');
});

test('party profitability report route is company-scoped and admin-only', async t => {
  const f = fixture(t);
  const owner = f.callAs('company-a');
  const empty = await owner('/reports/party-profitability?from=2026-04-01&to=2026-04-30');
  const body = await empty.json();
  assert.equal(empty.status, 200, JSON.stringify(body));
  assert.deepEqual(body.sales.parties, []);
  assert.equal(body.sales.totals.gross_profit_paise, 0);
  assert.equal(body.purchases.totals.net_paise, 0);
  const till = await owner('/reports/party-profitability?from=2026-04-01&to=2026-04-30', { token: POS });
  assert.equal(till.status, 401);
});

test('party network rejects malformed input and cross-company party IDs', async t => {
  const f = fixture(t);
  const inviter = f.callAs('company-a');
  const other = f.callAs('company-b');
  const partyId = insertParty(f.sqlite, 'company-a', 'CUST-A', 'Company A Customer');
  const notFound = await other('/party-network/invitations', { method: 'POST', body: { party_id: partyId } });
  assert.equal(notFound.status, 404);
  const malformed = await other('/party-network/accept', {
    method: 'POST', body: { invite_code: 'short', party_id: partyId },
  });
  assert.equal(malformed.status, 400);
  const ownCode = await inviter('/party-network/invitations', { method: 'POST', body: { party_id: partyId } });
  const invite = await ownCode.json();
  const sameCompany = await inviter('/party-network/accept', {
    method: 'POST', body: { invite_code: invite.invite_code, party_id: partyId },
  });
  assert.equal(sameCompany.status, 409);
});
