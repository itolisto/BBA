-- The ledger's line guard exempts a supplier payment's copied debit lines from the active checks (BR-JRN-015, Draft; user
-- decision 2026-11-23, refining BR-JRN-011 and BR-JRN-013). Owning module: ledger. Implements: UC-PAY-009 (step 7, E8).
--
-- journal_entry_line_account_guard, replaced (its third definition, after V20261120170200). A debit line of an entry of origin
-- PURCHASING, type EG and document SUPPLIER_PAYMENT copies the payables account and the four dimension values of the credit line
-- of the invoice it pays (BR-PAY-018); like a reversal's line, it is not refused because that account or those values are inactive
-- now. Every other test stays for it: its account is a posting account (BR-JRN-003) and carries the dimensions the account
-- requires (BR-JRN-013); and every other line, the payment's credit to the bank included, keeps every test.
--
-- The exemption is narrow and proven, not trusted: purchasing's deferred check of the payment and its entry
-- (supplier_payment_entry_agrees, run by journal_entry_supplier_payment_tg and by the payment's own check; migration
-- V20261123160200__pay_supplier_payment, applied before this one so the exemption is never live without it) refuses at commit
-- any SUPPLIER_PAYMENT entry that is not its payment's, and any of its debit lines that is not, in account and the four
-- dimensions, a credit line of the entry of the invoice the payment line pays, for that line's amount. A payment entry's lines are
-- inserted with it and never after (journal_entry_complete_tg checks line_count). The guard keeps its shape (one check per
-- statement, the same joins; ADR-0015's measured cost): only predicates are added; a 500-line manual entry with four dimensions
-- costs 42.1 ms against 40.9 ms with the previous guard, about +3% (db-reviewer 2026-11-23, median of runs).

-- The definition of V20261120170200 with BR-JRN-015: "checked" lines are those of an entry that is not a reversal; "copied"
-- lines are the debit lines of a supplier payment's entry. A checked line's account is a posting account, active unless the line
-- is copied; it carries what its account requires; the values it carries are active (locked shared) unless it is copied.
CREATE OR REPLACE FUNCTION journal_entry_line_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.role <> 'POSTING'
       OR (a.status <> 'ACTIVE'
           AND NOT (e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual entry uses active posting accounts (BR-JRN-003, BR-JRN-011, BR-JRN-015)';
  END IF;
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE (a.require_cost_center AND n.cost_center_id IS NULL)
       OR (a.require_business_line AND n.business_line_id IS NULL)
       OR (a.require_project AND n.project_id IS NULL)
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries the dimensions its account requires (BR-JRN-013)';
  END IF;
  -- Each kind: the distinct values of the checked lines that are not copied, locked shared in id order, then read. The locking
  -- select is aggregated over, never filtered from outside (db-reviewer, 2026-11-20). A statement inserts the lines of one tenant.
  IF coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.branch v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.branch_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.branch_id IS NOT NULL
          AND NOT (e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.cost_center v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.cost_center_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.cost_center_id IS NOT NULL
          AND NOT (e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.business_line v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.business_line_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.business_line_id IS NOT NULL
          AND NOT (e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.project v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.project_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.project_id IS NOT NULL
          AND NOT (e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0))
      ORDER BY v.id FOR SHARE
    ) locked), false) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries active dimension values only (BR-JRN-013, BR-JRN-015)';
  END IF;
  RETURN NULL;
END
$$;
