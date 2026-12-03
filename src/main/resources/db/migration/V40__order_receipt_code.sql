-- ============================================================================
-- V40 — Receipt barcode + exchange (return / edit) support for orders.
--
-- Every order carries a scannable `receipt_code`. An exchange creates a NEW
-- order that KEEPS the original's receipt_code (so the printed barcode keeps
-- working), links back to the order it replaced, and records the chain's
-- original order number. The superseded order's status becomes EXCHANGED.
-- ============================================================================

ALTER TABLE orders
    ADD COLUMN receipt_code VARCHAR(20),
    ADD COLUMN exchanged_from_order_id BIGINT REFERENCES orders (id),
    ADD COLUMN original_order_number BIGINT;

-- Backfill existing orders with a unique 12-digit code (so old receipts are
-- scannable too). id is unique per row → '9' + zero-padded id is unique.
UPDATE orders SET receipt_code = '9' || lpad(id::text, 11, '0') WHERE receipt_code IS NULL;
UPDATE orders SET original_order_number = order_number WHERE original_order_number IS NULL;

ALTER TABLE orders ALTER COLUMN receipt_code SET NOT NULL;

-- A receipt_code is shared across an exchange chain, so it is NOT unique on its
-- own; it is unique per (business, order_number) implicitly. We only index it
-- for fast scan lookups.
CREATE INDEX IF NOT EXISTS idx_orders_receipt_code ON orders (business_id, receipt_code);
