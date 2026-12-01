-- ============================================================================
-- V39 — Labels become per-STORE (like the catalog), not shared business-wide.
--
-- A store's labels are no longer visible in another store of the same business.
-- Existing labels are moved to each business's main store (or its first store).
-- ============================================================================

ALTER TABLE labels
    ADD COLUMN store_id BIGINT REFERENCES stores (id) ON DELETE CASCADE;

-- Backfill: attach each existing label to its business's main store (fallback: first).
UPDATE labels l SET store_id = COALESCE(
    (SELECT s.id FROM stores s WHERE s.business_id = l.business_id AND s.is_main = TRUE ORDER BY s.id LIMIT 1),
    (SELECT s.id FROM stores s WHERE s.business_id = l.business_id ORDER BY s.created_at ASC LIMIT 1)
);
-- Drop any label whose business somehow has no store (cannot be scoped).
DELETE FROM labels WHERE store_id IS NULL;
ALTER TABLE labels ALTER COLUMN store_id SET NOT NULL;

-- Uniqueness and lookups move from (business_id, name) to (store_id, name).
ALTER TABLE labels DROP CONSTRAINT IF EXISTS uq_labels_business_name;
ALTER TABLE labels ADD CONSTRAINT uq_labels_store_name UNIQUE (store_id, name);
CREATE INDEX IF NOT EXISTS idx_labels_store ON labels (store_id);
