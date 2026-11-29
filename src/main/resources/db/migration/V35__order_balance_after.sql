-- ============================================================================
-- V35 — Snapshot the customer's account balance after an order.
--
-- Lets the receipt show "Previous balance / Paid / New balance" (khata style),
-- and lets a POS operator collect a regular customer's previous outstanding
-- along with the new purchase (amount received may exceed the order total).
-- ============================================================================

ALTER TABLE orders
    ADD COLUMN customer_balance_after NUMERIC(12,2);
