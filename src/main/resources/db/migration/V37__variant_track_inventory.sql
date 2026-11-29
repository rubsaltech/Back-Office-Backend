-- ============================================================================
-- V37 — Per-product "track inventory" toggle (stored per variant).
--
-- When FALSE, the item is sold without any stock: no on-hand check, no stock
-- deduction, no low-stock alerts. Defaults TRUE so existing items keep tracking.
-- ============================================================================

ALTER TABLE product_variants
    ADD COLUMN track_inventory BOOLEAN NOT NULL DEFAULT TRUE;
