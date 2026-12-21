-- Keep only a one-way digest of the canonical request used for credit-note retries.
-- Cheque numbers are included in the digest input but never stored here in plaintext.
ALTER TABLE credit_notes ADD COLUMN request_fingerprint TEXT;
