-- One live supplier invoice per DTE authorisation in a company (fix round of increment 10b, the user's decision 2026-11-28, L3).
-- Owning module: purchasing (package purchasing.pay). Implements: BR-PAY-002 as widened (Draft): no two live (status <> 'ANULADA')
-- supplier invoices of a company carry the same DTE authorisation, whatever their supplier, series and number; UC-PAY-003 E17
-- (PAY_DUPLICATE_AUTHORIZATION), and through it UC-INT-004 E6 and UC-INT-005 E5.
--
-- dte_authorization is a uuid (V20261123140200__pay_supplier_invoice), so it has one canonical form already: the type folds case
-- and refuses whitespace and the empty text, so no normalised key or canonicalising check is needed. The column is frozen by
-- supplier_invoice_guard and status moves one way (CONTABILIZADA to ANULADA), so a row only ever leaves the index: a voided
-- invoice frees its authorisation (BR-PAY-011), as it frees its series and number (supplier_invoice_dte_uq).
--
-- The application answers first, under the supplier's lock, with a check of the live invoices of the authorisation (step 8 of
-- UC-PAY-003, beside the series and number check). Two invoices of different suppliers do not share a lock, so both may pass the
-- check; the second's insert then waits for the first to commit and is refused here: the service catches the unique violation at
-- the insert (a statement inside the request, never at commit) and answers PAY_DUPLICATE_AUTHORIZATION without params.invoice
-- (the failed insert aborts the transaction, as PAY_CHEQUE_DUPLICATE's race does), and a bulk record of received DTEs answers it
-- as the refusal of that row (UC-INT-005 E5). No ON CONFLICT names this index.
--
-- Replaces supplier_invoice_dte_authorization_idx (V20261127180000, not unique): its one reader, ReceivedDteChecks' lookup of the
-- live invoices of a set of authorisations (UseCase-INT.md, "The analysis' queries"), carries status <> 'ANULADA' as a literal and
-- dte_authorization = ANY(...), which implies dte_authorization IS NOT NULL, so this partial index serves it; the application's
-- new check reads it the same way. No reader looks up voided invoices by authorisation.
--
-- Data: the dev database and the seeds hold no two live invoices with one authorisation (checked 2026-11-28: SELECT only; the e2e
-- fixtures and the test fixtures draw a random UUID per DTE). Were there any, the CREATE would fail and name the index, before
-- anything changed.
--
-- Plan: DteIndexPlanTest (-PvolumeTests; EXPLAIN (ANALYZE, BUFFERS) as the application role, tenant bound, parallel workers off,
-- warm), 20 000 invoices of 50 suppliers, half with an authorisation, one in twenty voided; 2026-11-28:
--   ReceivedDteChecks, the live invoices of 1 000 authorisations: Bitmap Index Scan on supplier_invoice_dte_authorization_uq,
--     0.63 ms (0.78 ms on the dropped _idx).
--   UC-PAY-003 step 8 (E17), the live invoice of one authorisation: Index Scan on supplier_invoice_dte_authorization_uq, 0.018 ms;
--     generic plan the same index, 0.027 ms.
--
-- Review: db-reviewer 2026-11-28, PASS (the readers' claim, the header's claims, the catch at the insert with no SQL after it, the
-- waits). Its one note on waits is recorded in UseCase-PAY.md, UC-PAY-003 E17: two records of one authorisation dated in different
-- years, one a bulk already holding the other year's counter, can wait for each other; PostgreSQL ends it as a deadlock (40P01),
-- answered 503 with Retry-After, nothing saved.

CREATE UNIQUE INDEX supplier_invoice_dte_authorization_uq ON supplier_invoice (tenant_id, dte_authorization)
  WHERE status <> 'ANULADA' AND dte_authorization IS NOT NULL;

DROP INDEX supplier_invoice_dte_authorization_idx;
