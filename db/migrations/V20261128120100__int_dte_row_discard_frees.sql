-- A discarded received DTE no longer holds its identity (fix round of increment 10b, the user's decision 2026-11-28, L1). Owning
-- module: integrations (package integrations.dte). Implements: BR-INT-007 as revised (Draft): a DTE is stored once per company
-- among its rows that are not DESCARTADA; a DESCARTADA row frees its DTE, so a later import of that DTE brings it in again as a new
-- PENDIENTE row (UC-INT-002 step 4, UC-INT-006).
--
-- The two unique indexes of V20261127180100__int_dte_import become partial on status <> 'DESCARTADA' (a predicate cannot be
-- altered, so each is dropped and created again, under its own name, in this one transaction):
--   dte_import_row_dte_uq            (tenant_id, issuer_nit, series_key, number_key) WHERE status <> 'DESCARTADA'
--   dte_import_row_authorization_uq  (tenant_id, dte_authorization) WHERE dte_authorization IS NOT NULL AND status <> 'DESCARTADA'
--
-- Why a row cannot come back into the index: DESCARTADA is terminal. dte_import_row_guard (unchanged) refuses every change of
-- status out of DESCARTADA (only PENDIENTE to REGISTRADA or DESCARTADA, REGISTRADA to REGISTRADA or DESCARTADA, are allowed; any
-- other pair raises), and while a row stays DESCARTADA only sat_status may still change, VIGENTE to ANULADO. So a row only ever
-- leaves these indexes, and two non-discarded rows of one DTE still cannot exist.
--
-- Readers: UC-INT-002's lookup of the request's DTEs among the stored rows (DteImportService.earlier) carries
-- r.status <> 'DESCARTADA' as a literal in both halves of its UNION, so the planner can use the partial indexes (the generic plan
-- probes both). Two imports of a company are serialised by their advisory lock, a discard only ever takes a row out of the
-- indexes, and the import skips every DTE the lookup finds, so neither index refuses an import of the application. No ON CONFLICT
-- names either index (DteStore and DteImportService write with plain INSERT and conditional UPDATE).
--
-- Plan: DteIndexPlanTest (-PvolumeTests; EXPLAIN (ANALYZE, BUFFERS) as the application role, tenant bound, parallel workers off,
-- warm), 60 batches of 2 000 rows (120 000), one in ten discarded; 2026-11-28:
--   UC-INT-002, a request's 2 000 DTEs among the stored rows: custom plan a hash join over the rows that are not discarded for the
--     keys (Filter status <> 'DESCARTADA', cheaper than 2 000 probes at this size) and an Index Scan on
--     dte_import_row_authorization_uq for the authorisations, 31 ms; generic plan probes dte_import_row_dte_uq and
--     dte_import_row_authorization_uq, 6.4 ms (26 ms and 6.7 ms before, with the full indexes).
--
-- Review: db-reviewer 2026-11-28, PASS (DESCARTADA terminal in the guard, no ON CONFLICT on either index, the predicate literal in
-- both halves of the lookup, no unique violation reachable by an import against a concurrent discard).

DROP INDEX dte_import_row_dte_uq;
CREATE UNIQUE INDEX dte_import_row_dte_uq ON dte_import_row (tenant_id, issuer_nit, series_key, number_key)
  WHERE status <> 'DESCARTADA';

DROP INDEX dte_import_row_authorization_uq;
CREATE UNIQUE INDEX dte_import_row_authorization_uq ON dte_import_row (tenant_id, dte_authorization)
  WHERE dte_authorization IS NOT NULL AND status <> 'DESCARTADA';
