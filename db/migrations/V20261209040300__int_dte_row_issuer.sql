-- The received DTEs of one issuer NIT across batches (slice T-SUP, stage 3). Owning module: integrations. Implements: UC-INT-008
-- (BR-INT-004: each row analysed as UC-INT-003 analyses a batch's).
--
-- UC-INT-008 reads the tenant's rows of one issuer NIT whose issue date falls in a range of at most 366 days, from every batch, and
-- sorts and pages them in memory. `dte_import_row_dte_uq (tenant_id, issuer_nit, series_key, number_key)` leads with the NIT but is
-- partial (live rows only, `V20261128120100`) and carries no date, so it would miss the discarded rows UC-INT-008 lists (A2) and
-- read every year of the NIT. This index reads exactly the range, the discarded rows included, in date order; the id ends it as
-- the unique tiebreaker of the default sort (issue date, then the id, descending).
--
-- Plan: one supplier's DTEs of a year are tens to hundreds of rows; an Index Scan on dte_import_row_issuer_idx bounded by
-- (tenant_id, issuer_nit, issue_date range), no sort. No backfill; the table is small enough per tenant for a plain CREATE INDEX
-- inside Flyway's transaction (a brief write lock on dte_import_row).

CREATE INDEX dte_import_row_issuer_idx ON dte_import_row (tenant_id, issuer_nit, issue_date, id);
