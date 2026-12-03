-- ============================================================================
-- V41 — Exchange settlement: remember what was paid on the superseded order so
-- the new receipt can show the refund due (or extra to collect) at the counter.
-- Split out from V40 because V40 was already applied before this column existed.
-- ============================================================================

ALTER TABLE orders ADD COLUMN exchange_prev_paid NUMERIC(12, 2);
