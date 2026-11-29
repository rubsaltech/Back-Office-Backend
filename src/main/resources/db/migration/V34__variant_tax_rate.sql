-- ============================================================================
-- V34 — Per-variant tax as a RATE (%) with an inclusive/exclusive flag.
--
-- Tax moves from a flat per-unit amount to a percentage rate. `tax_inclusive`
-- decides whether that rate is already inside the price (receipt splits it out)
-- or added on top. The old `tax_amount` column is left in place but unused for
-- variants; the line's computed tax amount still lives on order_items.
-- ============================================================================

ALTER TABLE product_variants
    ADD COLUMN tax_rate      NUMERIC(6,3) NOT NULL DEFAULT 0,
    ADD COLUMN tax_inclusive BOOLEAN      NOT NULL DEFAULT FALSE;
