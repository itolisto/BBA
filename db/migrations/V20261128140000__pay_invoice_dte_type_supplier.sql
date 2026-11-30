-- A supplier invoice stores its DTE type and the supplier's NIT and name as copied at recording (slice 11a-1, the user's decisions
-- D1 and D3 of 2026-11-28). Owning module: purchasing (package purchasing.pay). Implements: BR-PAY-008 as revised (an FPEQ claims no
-- IVA credit), BR-PAY-009 as revised (a DTE type FACT, FCAM or FPEQ), BR-REP-004 (what the purchases book shows), and the column
-- BR-INT-005 compares (a row's invoice has the row's type: checked by the application only, UC-INT-004 E4; the row-invoice
-- agreement check dte_import_row_invoice_check is not extended to the type, which the design does not name; db-reviewer W2,
-- reported for the user); UC-PAY-003 (E2, E6, step 4), UC-PAY-001/002 (the answer), UC-INT-004 (E4),
-- UC-INT-005; TC-REP-001-08..10 break what this migration adds (UseCase-PAY.md, "What slice 11a-1 adds").
--
-- 1. Four columns, added nullable:
--    - dte_type: FACT, FCAM or FPEQ (the glossary's codes, those the import records, BR-INT-004);
--    - dte_type_inferred: true only on an invoice this migration typed without its DTE (NOT NULL, default false; the application
--      never sends it, so it has no INSERT grant);
--    - supplier_nit, supplier_name: the supplier's NIT and legal name read under the supplier's lock at recording (UC-PAY-003 step 4),
--      a copy as a sale keeps its receiver (UC-SAL-003); a later change of the supplier does not reach them. Their checks are
--      bounds only, not the supplier's format (supplier_nit_ck changed once already, V20261124140000): a snapshot must never refuse
--      a record because the supplier's own check was loosened later (db-reviewer W1).
-- 2. The backfill, in one UPDATE, each invoice's type by the first rule that applies:
--    a. An invoice a received DTE row records (dte_import_row.invoice_id, the row REGISTRADA) takes the row's dte_type, not inferred.
--       Only FACT, FCAM and FPEQ rows are ever recorded (BR-INT-004, the analysis' accepted types; dte_import_row's own check
--       allows any code), so a database holding another recorded type, or an FPEQ row whose invoice claimed credit, fails the
--       checks of 3 and the whole migration rolls back (fail closed). Read literally (the design):
--       a DESCARTADA row still linking its voided invoice (UC-INT-006 A1) does not count; that voided invoice falls to b.
--    b. Any other invoice, inferred: FACT when it claims IVA credit (its supplier was GENERAL_12 at recording, UC-PAY-003 E6, and an
--       FPEQ never gives credit); FPEQ when it claims none and its supplier's IVA regime is PEQUENO now; FACT otherwise.
--    c. Every invoice takes supplier_nit and supplier_name from its supplier's current row, the only source there is (no mark: no
--       production data exists yet, the backfill reaches development and demo data only; Claude's choice, UseCase-PAY.md).
--    Reading dte_import_row, integrations' table, from this purchasing migration is a one-time read under the owner role, never a
--    dependency of the code (the module edge integrations -> purchasing is untouched). Accepted by the db-reviewer (2026-11-28):
--    the alternative, an integrations migration typing the invoices, would have integrations write purchasing's table.
--    Dev database before the migration (2026-11-28, a read-only count): 83 invoices (all voided), none recorded by a DTE row; 83
--    claim IVA credit (FACT, inferred); 0 without credit from a PEQUENO supplier (FPEQ, inferred); 0 other (FACT, inferred); 83
--    NIT and name copied.
--    One statement, not one per rule: each invoice gets one new row version, and the foreign keys of supplier_invoice are not
--    checked again (PostgreSQL re-checks them on an update of a row this transaction has already updated, which the per-rule form
--    did for every invoice typed by a or b; found by TC-REP-001-10).
-- 3. SET NOT NULL on the four, then the checks: the type's values, and dte_type = 'FPEQ' implies NOT vat_credit (BR-PAY-008).
--
-- Tenancy: the backfill must reach every company's rows, and supplier_invoice, supplier and dte_import_row are under forced RLS
-- (the owner with no tenant bound sees nothing), so FORCE is lifted on the three for its statement and restored below
-- (db/CLAUDE.md, "Tenancy and data types"; each lift holds its table ACCESS EXCLUSIVE until the migration commits). The UPDATE
-- would meet two triggers of supplier_invoice: supplier_invoice_guard_tg (BEFORE UPDATE: its only allowed change is a void) and
-- supplier_invoice_check_tg (deferred AFTER INSERT OR UPDATE: its queued events would re-read the invoice at commit with no tenant
-- bound, and would also make the ALTER TABLE of 3 fail on pending trigger events). Both are disabled for the backfill and enabled
-- again before 3, by name (pg_trigger of the dev database, 2026-11-28); supplier_invoice_balance_tg fires only on UPDATE OF status,
-- which no statement here names, and no trigger of supplier or dte_import_row fires on a read.
--
-- The guard needs no new definition: supplier_invoice_guard (its second definition, V20261125140200__pay_void_by_author) compares
-- the whole row as jsonb minus the void's columns, so the four new columns are frozen by it from now on, for every writer
-- (TC-REP-001-09 changes each inside an otherwise valid void and is refused). No new index: the purchases book reads the columns
-- with the invoice row (UseCase-PAY.md). No new definer function, no trigger on another module's table.
--
-- Review: db-reviewer 2026-11-28, PASS with notes. It ran the file verbatim as bba_owner on the dev database inside a rolled-back
-- transaction (its first form, one UPDATE per rule: 0, 83, 83 rows; every trigger enabled and the three tables forced again
-- afterwards) and proved the guard refuses a void that also changes a new column. Applied: W1 (the copies' checks are bounds, not the supplier's format), I1
-- (the header's claims), W2 recorded above (the type match stays the application's). W3 (the raw owner inserts of the tests) is
-- answered in the tests. I2 (a DESCARTADA row's voided invoice could take its row's type) is left as the design reads.
-- Second pass (db-reviewer 2026-11-28, on the one-UPDATE form): PASS. Run verbatim as bba_owner on dev inside a rolled-back
-- transaction: 83 rows updated, all FACT and inferred, every NIT and name equal to its supplier's, FORCE and the triggers restored.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE supplier_invoice ADD COLUMN dte_type text;
ALTER TABLE supplier_invoice ADD COLUMN dte_type_inferred boolean NOT NULL DEFAULT false;
ALTER TABLE supplier_invoice ADD COLUMN supplier_nit text;
ALTER TABLE supplier_invoice ADD COLUMN supplier_name text;

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE supplier_invoice NO FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier NO FORCE ROW LEVEL SECURITY;
ALTER TABLE dte_import_row NO FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg;
ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_check_tg;

-- a, b and c (the header): the DTE row that records the invoice (dte_import_row_invoice_key: at most one row per invoice), else
-- the inference; the supplier's NIT and legal name as they stand.
UPDATE supplier_invoice i
   SET dte_type = coalesce(x.row_type,
                           CASE WHEN x.vat_credit THEN 'FACT' WHEN x.vat_regime = 'PEQUENO' THEN 'FPEQ' ELSE 'FACT' END),
       dte_type_inferred = x.row_type IS NULL,
       supplier_nit = x.nit,
       supplier_name = x.legal_name
  FROM (SELECT si.tenant_id, si.id, si.vat_credit, s.vat_regime, s.nit, s.legal_name, r.dte_type AS row_type
          FROM supplier_invoice si
          JOIN supplier s ON s.tenant_id = si.tenant_id AND s.id = si.supplier_id
          LEFT JOIN dte_import_row r ON r.tenant_id = si.tenant_id AND r.invoice_id = si.id AND r.status = 'REGISTRADA') x
 WHERE i.tenant_id = x.tenant_id AND i.id = x.id;

ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_check_tg;
ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_guard_tg;
ALTER TABLE dte_import_row FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier_invoice FORCE ROW LEVEL SECURITY;

-- 3 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE supplier_invoice ALTER COLUMN dte_type SET NOT NULL;
ALTER TABLE supplier_invoice ALTER COLUMN supplier_nit SET NOT NULL;
ALTER TABLE supplier_invoice ALTER COLUMN supplier_name SET NOT NULL;
-- BR-PAY-009 as revised.
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_dte_type_ck CHECK (dte_type IN ('FACT', 'FCAM', 'FPEQ'));
-- BR-PAY-008 as revised: a small taxpayer's DTE gives no IVA credit (BR-TAX-006), whoever records it.
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_fpeq_vat_ck CHECK (dte_type <> 'FPEQ' OR NOT vat_credit);
-- The copies: bounds only; the format is the supplier's own check (W1).
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_supplier_nit_ck
  CHECK (supplier_nit = btrim(supplier_nit) AND char_length(supplier_nit) BETWEEN 1 AND 20);
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_supplier_name_ck
  CHECK (char_length(btrim(supplier_name)) BETWEEN 1 AND 250);

-- UC-PAY-003 inserts the three; dte_type_inferred keeps its default (false) for every invoice the application records.
GRANT INSERT (dte_type, supplier_nit, supplier_name) ON supplier_invoice TO bba_app;
