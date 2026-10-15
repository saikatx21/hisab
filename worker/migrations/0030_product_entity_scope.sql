-- Phase 5 slice 5: begin entity scoping at the item/catalog boundary.
-- Product ids remain globally unique for compatibility with existing sale-line
-- references; company_id prevents one entity from reading another's catalog.

ALTER TABLE products ADD COLUMN company_id TEXT NOT NULL DEFAULT 'default';

CREATE INDEX IF NOT EXISTS products_company_active_idx
  ON products (company_id, is_active, name);
