-- Phase 6: stock add/remove adjustments.
--
-- Additive. Records non-trade stock movements that are neither a purchase nor a
-- sale: a positive count correction / found stock / production in (direction
-- 'in'), or a negative count correction / shrinkage (direction 'out'). Each row
-- links to the balanced voucher the ledger posts for it.
--
-- This migration posts NOTHING by itself. The journal is posted at RUNTIME by
-- POST /stock-adjustments in the same D1 batch as the row. It does NOT touch the
-- forbidden draft 0006.
--
-- COMPLIANCE BOUNDARY (AGENTS.md 5.2, spec 3.6): damage / theft / free sample /
-- expiry are 17(5)(h) events that require an ITC reversal, which is a separate
-- CA-reviewed workflow. Those reasons are REFUSED by the route; this table and
-- route cover only quantity corrections that do not themselves trigger an ITC
-- reversal (found / recount_up / production_in / recount_down / shrinkage).
--
-- Design notes:
--   * company_id from day one, scoping every query.
--   * direction 'in' adds a FIFO lot at cost_paise; 'out' consumes FIFO lots and
--     cost_paise records the exact cost removed.
--   * reason is a closed set (CHECK). The route further restricts which reasons
--     are allowed per direction and refuses the ITC-reversal reasons.
--   * client_ref is the idempotency key (unique per company).
--   * voucher_ref ties to the posted voucher (type stock_adjustment).

CREATE TABLE IF NOT EXISTS stock_adjustments (
  id            INTEGER PRIMARY KEY AUTOINCREMENT,
  company_id    TEXT    NOT NULL DEFAULT 'default',
  product_id    TEXT    NOT NULL REFERENCES products(id),
  direction     TEXT    NOT NULL CHECK (direction IN ('in', 'out')),
  qty           INTEGER NOT NULL CHECK (qty > 0),
  cost_paise    INTEGER NOT NULL CHECK (cost_paise >= 0),
  reason        TEXT    NOT NULL
                CHECK (reason IN ('found', 'recount_up', 'production_in',
                                  'recount_down', 'shrinkage')),
  txn_date      TEXT    NOT NULL,
  narration     TEXT    NOT NULL DEFAULT '',
  client_ref    TEXT    NOT NULL,
  voucher_ref   TEXT    NOT NULL,
  actor_id      TEXT,
  business_date TEXT,
  created_at    TEXT    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_stock_adj_company_clientref
  ON stock_adjustments (company_id, client_ref);

CREATE INDEX IF NOT EXISTS idx_stock_adj_product_date
  ON stock_adjustments (company_id, product_id, txn_date);
