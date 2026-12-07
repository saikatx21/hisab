-- Phase 6: explicit, invite-only links between local party records.
--
-- A link exposes no remote contact, balance, statement, or ledger fields. Each
-- company sees only the local party row it selected when accepting the invite.
-- The one-time invite secret is stored only as a SHA-256 hash.

CREATE TABLE IF NOT EXISTS party_network_invites (
  id                    TEXT PRIMARY KEY,
  inviter_company_id    TEXT NOT NULL,
  inviter_party_id      INTEGER NOT NULL REFERENCES parties(id) ON DELETE RESTRICT,
  invite_code_hash      TEXT NOT NULL UNIQUE,
  status                TEXT NOT NULL DEFAULT 'pending'
                        CHECK (status IN ('pending', 'accepted', 'revoked')),
  expires_at            TEXT NOT NULL,
  created_by_user_id    INTEGER,
  last_action_company_id TEXT NOT NULL,
  last_actor_user_id    INTEGER,
  accepting_company_id  TEXT,
  accepting_party_id    INTEGER REFERENCES parties(id) ON DELETE RESTRICT,
  accepted_at           TEXT,
  created_at            TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (accepting_company_id IS NULL OR accepting_company_id <> inviter_company_id),
  CHECK (
    (status = 'pending' AND accepting_company_id IS NULL AND accepting_party_id IS NULL AND accepted_at IS NULL)
    OR
    (status = 'accepted' AND accepting_company_id IS NOT NULL AND accepting_party_id IS NOT NULL AND accepted_at IS NOT NULL)
    OR
    (status = 'revoked' AND (
      (accepting_company_id IS NULL AND accepting_party_id IS NULL AND accepted_at IS NULL)
      OR
      (accepting_company_id IS NOT NULL AND accepting_party_id IS NOT NULL AND accepted_at IS NOT NULL)
    ))
  )
);

CREATE INDEX IF NOT EXISTS idx_party_network_invites_inviter
  ON party_network_invites (inviter_company_id, status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_party_network_invites_accepting
  ON party_network_invites (accepting_company_id, status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_party_network_invites_inviter_party
  ON party_network_invites (inviter_company_id, inviter_party_id, status);
CREATE INDEX IF NOT EXISTS idx_party_network_invites_accepting_party
  ON party_network_invites (accepting_company_id, accepting_party_id, status);

CREATE TRIGGER IF NOT EXISTS party_network_invite_audit_insert
AFTER INSERT ON party_network_invites
BEGIN
  INSERT INTO audit_log (company_id, actor_user_id, action, entity_type, entity_id, detail)
  VALUES (NEW.inviter_company_id, NEW.created_by_user_id, 'party_network.invite',
          'party_network_invite', NEW.id,
          'party_id=' || NEW.inviter_party_id || '; status=pending');
END;

CREATE TRIGGER IF NOT EXISTS party_network_invite_audit_status
AFTER UPDATE OF status ON party_network_invites
WHEN OLD.status <> NEW.status
BEGIN
  INSERT INTO audit_log (company_id, actor_user_id, action, entity_type, entity_id, detail)
  VALUES (NEW.last_action_company_id, NEW.last_actor_user_id,
          CASE NEW.status
            WHEN 'accepted' THEN 'party_network.accept'
            ELSE 'party_network.revoke'
          END,
          'party_network_invite', NEW.id,
          'status=' || OLD.status || '->' || NEW.status);
  INSERT INTO audit_log (company_id, actor_user_id, action, entity_type, entity_id, detail)
  SELECT CASE
           WHEN NEW.last_action_company_id = NEW.inviter_company_id THEN NEW.accepting_company_id
           ELSE NEW.inviter_company_id
         END,
         NULL, 'party_network.link_changed', 'party_network_invite', NEW.id,
         'status=' || NEW.status
   WHERE OLD.status = 'accepted' OR NEW.status = 'accepted';
END;
