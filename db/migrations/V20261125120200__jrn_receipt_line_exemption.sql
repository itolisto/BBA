-- The ledger's line guard exempts a receipt's copied credit lines from the "active" and the "required dimension" tests (BR-JRN-016,
-- Draft, accepted by the user 2026-11-25: "Yes, same as payments"), as it exempts a supplier payment's copied debit lines
-- (BR-JRN-015). Owning module: ledger. Implements: UC-SAL-009 (step 9, E9).
--
-- journal_entry_line_account_guard, replaced (its fifth definition, after V20261124100100__jrn_payment_required_dimension). The only
-- change: each of the six exemption predicates, NOT (the supplier payment's debit line), becomes NOT (the supplier payment's debit
-- line OR a credit line of an entry of origin SALES, type IN and document RECEIPT). So such a credit line is not refused for an
-- account inactive now, for lacking a dimension its account requires now, nor for a dimension value inactive now; like a reversal's
-- line, it copies what was posted (the debit line of the sale's entry). Every other test stays for those lines (their account is a
-- posting account, BR-JRN-003), and every other line, the receipt's debit to the cash or bank account included, keeps every test,
-- the required dimensions with them. The payment's exemption is unchanged.
--
-- The exemption stays narrow and proven, not trusted: sales' deferred check receipt_entry_agrees (V20261125120100__sal_receipt, run
-- by journal_entry_receipt_tg and the receipt's own check) refuses at commit any RECEIPT entry that is not its receipt's, and any of
-- its credit lines that is not, in account, the four dimension values (compared IS NOT DISTINCT FROM, so a missing cost centre is
-- copied as missing) and amount, line 1 (the debit) of the entry of the sale its application collects. The guard keeps its shape:
-- one disjunct added to each predicate of blocks that already join the entry.

-- The definition of V20261124100100 with the receipt's credit lines exempted beside the payment's debit lines.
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
           AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual entry uses active posting accounts (BR-JRN-003, BR-JRN-011, BR-JRN-015)';
  END IF;
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE ((a.require_cost_center AND n.cost_center_id IS NULL)
           OR (a.require_business_line AND n.business_line_id IS NULL)
           OR (a.require_project AND n.project_id IS NULL))
      AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
               OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries the dimensions its account requires (BR-JRN-013, BR-JRN-015)';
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
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.cost_center v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.cost_center_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.cost_center_id IS NOT NULL
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.business_line v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.business_line_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.business_line_id IS NOT NULL
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.project v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.project_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.project_id IS NOT NULL
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries active dimension values only (BR-JRN-013, BR-JRN-015)';
  END IF;
  RETURN NULL;
END
$$;
