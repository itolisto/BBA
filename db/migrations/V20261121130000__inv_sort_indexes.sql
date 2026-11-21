-- The two sorts of increment 5's lists that had no index (db-reviewer 2026-11-21, W1 and W2). Owning module: inventory.
-- Implements: UC-INV-001 (sort by `name`), UC-INV-008 (sort by `requestedOn`); backend/CLAUDE.md, "Lists always have a sort".
--
-- Plans (db-reviewer, 2 008 products and 10 001 transfers, warm, as the owner under forced RLS): the product list by name went
-- from a sequential scan and top-N sort, 9.0 ms, to an index scan, 0.35 ms (descending 0.37 ms); the transfers by request date
-- from a hash join and sort, 4.8 ms, to 0.15 ms descending and 0.09 ms ascending.

CREATE INDEX product_name_idx ON product (tenant_id, name, id);
CREATE INDEX stock_transfer_requested_idx ON stock_transfer (tenant_id, requested_on, id);
