-- F44: multi-firm membership.
--
-- Today one auth_users row is scoped to exactly one company_id (migration
-- 0018), and 0037 only allowed the SAME username text to be reused across
-- companies — it did not link those rows as the same person. Matching
-- username text alone is not proof of identity: two unrelated owners could
-- each pick "owner" in their own company and would then look linkable when
-- they are not. Linking must be an explicit action that re-proves the second
-- company's own password (see linkCompany in userauth.js), never inferred
-- from username equality.
--
-- A link row means "this auth_users row and that auth_users row are operated
-- by the same person, who proved both passwords once." It does NOT change
-- login, sessions, or any company's data scoping — switching companies still
-- issues a normal company-scoped session via the existing createSession path.
--
-- Additive. Posts nothing to the ledger.

CREATE TABLE IF NOT EXISTS user_company_links (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  -- The auth_users row that performed the link (the "home" identity used to
  -- list available companies). Not privileged over linked_user_id in any way;
  -- it is simply which row this link was created from.
  owner_user_id   INTEGER NOT NULL REFERENCES auth_users(id),
  -- The auth_users row in the OTHER company, proven by that company's own
  -- password check in linkCompany().
  linked_user_id  INTEGER NOT NULL REFERENCES auth_users(id),
  created_at      TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (owner_user_id <> linked_user_id)
);

-- A link is symmetric in effect (either side can switch to the other), but
-- stored once. Look up with the OR query in listLinkedCompanies(); this index
-- covers the owner_user_id direction, and linked_user_id is also indexed
-- below for the reverse lookup.
CREATE UNIQUE INDEX IF NOT EXISTS idx_user_company_links_pair
  ON user_company_links (owner_user_id, linked_user_id);

CREATE INDEX IF NOT EXISTS idx_user_company_links_linked
  ON user_company_links (linked_user_id);
