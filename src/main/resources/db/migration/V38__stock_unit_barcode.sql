-- ============================================================================
-- V38 — Per-piece barcode for serialized units (mobiles).
--
-- Each physical unit gets its own generated 13-digit (EAN-13) barcode at
-- stock-in. The IMEI stays captured in the unit's attributes/serial (preserved
-- and printed as text); the scannable code is this barcode. POS search is now
-- barcode/name/SKU only — IMEI is no longer a search key.
-- ============================================================================

ALTER TABLE stock_units
    ADD COLUMN barcode VARCHAR(20);
CREATE INDEX IF NOT EXISTS idx_units_business_barcode ON stock_units (business_id, barcode);
