-- Slice 13b stage 2: a card settlement matched in a closed reconciliation is voided across its closed month (BR-JRN-019; BR-TRE-013
-- as revised by conflict #14, the user 2026-12-08: a document matched in a closed reconciliation may be voided; its reversal is
-- dated today and is an unmatched book item of the next reconciliation). Owning module: treasury (treasury.card). UC-TRE-018.
--
-- `card_settlement_entry_agrees` (deferred, at commit) refused an ANULADA settlement whose entry's line 1 still had a live match:
-- the void removes the match in an open statement, and a match in a closed one held the void (journal_entry_reconciled_guard).
-- Since conflict #14 the guard lets a void through when the reversal is dated after the closed statement's month end
-- (V20261207150400__tre_later_reversal_items, section 3), and the closed month keeps its match. The function is replaced from its
-- live text (V20261209100000__jrn_posting_date; pg_get_functiondef on a database migrated to it, 2026-12-08, differs from this
-- file only in the block below) with one change, the ANULADA block: a live match of the entry's line 1 is accepted only in a
-- CERRADO statement whose month ends before the reversal's date, the guard's own terms; otherwise refused as before. The payout
-- line stays matched in the closed month and its claim is released; the line is free again only if that statement is reopened.
--
--   -  IF c.status = 'ANULADA' AND EXISTS (SELECT 1 FROM bank_match_item i WHERE <the entry's line 1> AND i.active) THEN
--   +  IF c.status = 'ANULADA' AND EXISTS (SELECT 1 FROM bank_match_item i JOIN bank_match m JOIN bank_statement s
--   +       JOIN journal_entry e LEFT JOIN journal_entry r ON r.id = e.reversed_by
--   +       WHERE <the entry's line 1> AND i.active AND (s.status = 'CERRADO' AND r.entry_date > <s's month end>) IS NOT TRUE) THEN
--
-- `IS NOT TRUE`, not `NOT`: an entry with no reversal (a null `r.entry_date`) keeps the block's refusal rather than escaping it.
--
-- The lookups are by primary key (bank_match, bank_statement, journal_entry) after bank_match_item_line_uq, made only for an
-- ANULADA settlement. The trigger and grants are kept (CREATE OR REPLACE). No new index, grant, trigger or definer function.

CREATE OR REPLACE FUNCTION public.card_settlement_entry_agrees(p_tenant uuid, p_settlement uuid, p_recorded boolean)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  c record;
  k record;
  lines integer;
BEGIN
  SELECT * INTO c FROM public.card_settlement WHERE tenant_id = p_tenant AND id = p_settlement;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'card_settlement %: an entry of a card settlement needs its settlement (BR-JRN-014)', p_settlement
      USING ERRCODE = 'check_violation';
  END IF;
  lines := CASE WHEN c.fee > 0 THEN 3 ELSE 2 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = c.tenant_id AND e.id = c.entry_id AND e.origin = 'TREASURY' AND e.type = 'IN'
          AND e.document_type = 'CARD_SETTLEMENT' AND e.document_id = c.id AND e.document_purpose = 'MAIN'
          AND e.document_date = c.settlement_date AND e.total = c.gross AND e.reference = c.processor_reference
          AND e.line_count = lines
          AND e.status = CASE c.status WHEN 'REGISTRADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'card_settlement %: its entry must be its own, of its date, gross and reference, posted while registered and voided once annulled (BR-TRE-014, BR-JRN-014)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = c.tenant_id AND l.entry_id = c.entry_id) <> lines
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
         JOIN public.bank_account b ON b.tenant_id = c.tenant_id AND b.id = c.bank_account_id
        WHERE l.tenant_id = c.tenant_id AND l.entry_id = c.entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM c.branch_id AND l.cost_center_id IS NOT DISTINCT FROM c.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM c.business_line_id AND l.project_id IS NOT DISTINCT FROM c.project_id
            AND ((l.line_no = 1 AND l.account_id = b.ledger_account_id AND l.debit = c.net AND l.credit = 0)
                 OR (l.line_no = 2 AND lines = 3 AND l.account_id = c.fee_account_id AND l.debit = c.fee AND l.credit = 0)
                 OR (l.line_no = lines AND l.account_id = c.receivable_account_id AND l.credit = c.gross AND l.debit = 0)))) THEN
    RAISE EXCEPTION 'card_settlement %: its entry debits the net to the bank on line 1, the commission to CARD_FEES on line 2 and credits the gross to CARD_RECEIVABLES last, with its dimensions (BR-TRE-014)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.bank_account b WHERE b.tenant_id = c.tenant_id AND b.id = c.bank_account_id AND b.has_movements) THEN
    RAISE EXCEPTION 'card_settlement %: its bank account is marked as having movements (BR-TRE-008)', c.processor_reference
      USING ERRCODE = 'check_violation';
  END IF;
  IF p_recorded AND NOT EXISTS (
       SELECT 1 FROM public.bank_statement_line l
         JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        WHERE l.tenant_id = c.tenant_id AND l.id = c.statement_line_id AND l.status = 'CONCILIADA' AND m.status = 'ACTIVA'
          AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1 AND m.item_count = 1
          AND i.entry_id = c.entry_id AND i.line_no = 1 AND s.status = 'ABIERTO'
          AND c.settlement_date >= l.line_date AND c.settlement_date >= make_date(s.year, s.month, 1)
          AND c.settlement_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
    RAISE EXCEPTION 'card_settlement %: it is matched with its payout line when it is recorded, dated within the line''s window (BR-TRE-015)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF c.status = 'ANULADA' AND EXISTS (
       SELECT 1 FROM public.bank_match_item i
         JOIN public.bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.journal_entry e ON e.tenant_id = i.tenant_id AND e.id = i.entry_id
         LEFT JOIN public.journal_entry r ON r.tenant_id = e.tenant_id AND r.id = e.reversed_by
        WHERE i.tenant_id = c.tenant_id AND i.entry_id = c.entry_id AND i.line_no = 1 AND i.active
          AND (s.status = 'CERRADO'
               AND r.entry_date > (make_date(s.year, s.month, 1) + interval '1 month' - interval '1 day')::date) IS NOT TRUE) THEN
    RAISE EXCEPTION 'card_settlement %: its void removes the match of its entry, unless a closed month before its reversal keeps it (UC-TRE-018, BR-TRE-013)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: it holds its payout line's claim for its entry, live while it is and released once voided.
  SELECT x.statement_line_id, x.entry_id, x.status INTO k FROM public.bank_statement_line_claim x
   WHERE x.tenant_id = c.tenant_id AND x.document_type = 'CARD_SETTLEMENT' AND x.document_id = c.id;
  IF NOT FOUND OR (k.statement_line_id, k.entry_id, k.status)
                  IS DISTINCT FROM (c.statement_line_id, c.entry_id, CASE c.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END) THEN
    RAISE EXCEPTION 'card_settlement %: it holds its payout line''s claim while registered and releases it once annulled (BR-TRE-016)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
END
$function$;
