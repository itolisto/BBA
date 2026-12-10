-- The sales book's old index is dropped (small item 6 of the plan of 2026-12-10). Owning module: sales. Implements: UC-SAL-005
-- (the sales book's index, housekeeping; no rule). After V20261209001100__sal_sale_book_date, whose sale_book_date_idx (tenant_id, book_date,
-- fel_series, fel_number, id) WHERE book_date IS NOT NULL replaced sale_book_idx for the book (slice 13b: the book reads a DTE by the
-- date it was booked, not its sale date) and left this one "until its other readers are checked (none known)".
--
-- Checked 2026-12-10: no code, test, view or function names sale_book_idx; every other read of sale by a range of sale_date (the
-- statements of account, the receivables, the dashboards, the margins' SaleLineFacts, the boards) is served by sale_date_idx
-- (tenant_id, sale_date, number, id), sale_branch_idx, sale_customer_idx or sale_fel_open_idx, as the plan tests that name an index
-- assert (ReportPlanTest, AccountStatementPlanTest), and they pass without it. Dropping it removes one index maintained on every
-- certification and void.
--
-- No table, column, grant or row changes. A plain DROP INDEX (Flyway runs each migration in one transaction, so not CONCURRENTLY):
-- sale holds a few thousand rows a month per company, so the lock is brief.

DROP INDEX sale_book_idx;
