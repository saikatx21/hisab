-- Company-level reminder schedule preferences. This stores configuration only;
-- no SMS, WhatsApp, email, or automatic reminder delivery is performed.
CREATE TABLE IF NOT EXISTS party_reminder_settings (
  company_id TEXT PRIMARY KEY,
  enabled INTEGER NOT NULL DEFAULT 0 CHECK (enabled IN (0, 1)),
  first_after_days INTEGER CHECK (first_after_days IS NULL OR first_after_days BETWEEN 1 AND 365),
  repeat_every_days INTEGER CHECK (repeat_every_days IS NULL OR repeat_every_days BETWEEN 1 AND 365),
  updated_by_user_id INTEGER REFERENCES auth_users(id),
  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CHECK (enabled = 0 OR (first_after_days IS NOT NULL AND repeat_every_days IS NOT NULL))
);
