-- Phase 6: party groups (segmentation).
--
-- Additive. Lets parties be grouped (region / zone / tier / salesperson) for
-- filtering and reporting. Posts NOTHING. Does NOT touch the forbidden draft
-- migration 0006.
--
-- Design notes:
--   * company_id from day one; group name unique per company.
--   * 'label' is an optional free categorisation (e.g. "region", "tier").
--   * parties.group_id is a nullable FK; a party may belong to one group.
--     It is assigned via PATCH /parties/:id (not at create), so the party
--     create path is unchanged.

CREATE TABLE IF NOT EXISTS party_groups (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id  TEXT    NOT NULL DEFAULT 'default',
  name        TEXT    NOT NULL,
  label       TEXT    NOT NULL DEFAULT '',
  description TEXT    NOT NULL DEFAULT '',
  created_at  TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_party_groups_company_name
  ON party_groups (company_id, name);

ALTER TABLE parties ADD COLUMN group_id INTEGER REFERENCES party_groups(id);

CREATE INDEX IF NOT EXISTS idx_parties_company_group
  ON parties (company_id, group_id);
