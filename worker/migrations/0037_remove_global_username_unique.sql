-- Usernames are scoped to a company, as defined by migration 0018.
-- An older production entity-scope rollout added a conflicting global index,
-- which prevents the same owner username from creating another company.
-- Keep the composite per-company uniqueness and remove only the bad index.
DROP INDEX IF EXISTS auth_users_username_global_idx;
