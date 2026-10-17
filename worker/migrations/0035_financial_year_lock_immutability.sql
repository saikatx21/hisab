-- Phase 5: financial-year locks and immutable posted ledger evidence.

CREATE TABLE financial_year_locks (
  company_id   TEXT NOT NULL,
  fy           TEXT NOT NULL,
  period_start TEXT NOT NULL,
  period_end   TEXT NOT NULL,
  locked_at    TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
  locked_by    INTEGER,
  reason       TEXT,
  PRIMARY KEY (company_id, fy),
  FOREIGN KEY (locked_by) REFERENCES auth_users(id)
);

CREATE INDEX financial_year_locks_company_idx
  ON financial_year_locks (company_id, period_start, period_end);

CREATE TRIGGER financial_year_locks_no_update
BEFORE UPDATE ON financial_year_locks
BEGIN
  SELECT RAISE(ABORT, 'financial year locks are immutable');
END;

CREATE TRIGGER financial_year_locks_no_delete
BEFORE DELETE ON financial_year_locks
BEGIN
  SELECT RAISE(ABORT, 'financial year locks are immutable');
END;

CREATE TRIGGER vouchers_locked_year_insert
BEFORE INSERT ON vouchers
WHEN EXISTS (
  SELECT 1
    FROM financial_year_locks l
   WHERE l.company_id = NEW.company_id
     AND date(NEW.date) >= l.period_start
     AND date(NEW.date) < l.period_end
)
BEGIN
  SELECT RAISE(ABORT, 'financial year is locked');
END;

CREATE TRIGGER vouchers_no_update
BEFORE UPDATE ON vouchers
BEGIN
  SELECT RAISE(ABORT, 'posted vouchers are immutable');
END;

CREATE TRIGGER vouchers_no_delete
BEFORE DELETE ON vouchers
BEGIN
  SELECT RAISE(ABORT, 'posted vouchers are immutable');
END;

CREATE TRIGGER voucher_lines_no_update
BEFORE UPDATE ON voucher_lines
BEGIN
  SELECT RAISE(ABORT, 'posted voucher lines are immutable');
END;

CREATE TRIGGER voucher_lines_no_delete
BEFORE DELETE ON voucher_lines
BEGIN
  SELECT RAISE(ABORT, 'posted voucher lines are immutable');
END;

CREATE TRIGGER auth_audit_events_no_update
BEFORE UPDATE ON auth_audit_events
BEGIN
  SELECT RAISE(ABORT, 'authentication audit events are immutable');
END;

CREATE TRIGGER auth_audit_events_no_delete
BEFORE DELETE ON auth_audit_events
BEGIN
  SELECT RAISE(ABORT, 'authentication audit events are immutable');
END;
