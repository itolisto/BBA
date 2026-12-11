-- The mixed payment of a cash sale: part in Caja, part by card (slice 15b stage 3). Owning module: sales. Implements: BR-POS-012
-- (new: cash plus card, both above 0, adding up exactly to the total, no change; user decision c-92 a of 2026-12-07), BR-POS-003
-- (revised: the fourth form `MIXED`), BR-POS-004 (revised: a mixed sale is counted in its issuer's open session), BR-POS-011 (the
-- card part names the voucher's authorisation), BR-SAL-014 (revised: the entry debits the cash part on line 1 and the card part on
-- line 2), UC-SAL-003 (`receivedIn` `{ kind: "MIXED", cashAmount, cardAmount, reference }`), UC-SAL-001 and UC-SAL-002, UC-POS-002
-- (the session's sales and figures). After V20261210140100__sal_sale_payment_reference.
--
-- 1. sale  `cash_amount` and `card_amount` (cents), set only at the insert: both above 0 and adding up to `total` exactly when
--          `received_in` is `MIXED`, both null otherwise (`sale_mixed_payment_ck`); a mixed sale has no `cash_tendered` (the check
--          `sale_cash_tendered_kind_ck` already allows it only for `CASH`). Restated whole, `NOT VALID` then validated, each widened by
--          `MIXED` only:
--          - `sale_received_in_ck` (V20261126100200:211): `('CASH', 'CARD', 'BANK_ACCOUNT')` + `'MIXED'`;
--          - `sale_cash_session_ck` (V20261209003000:53, the live text): `received_in IN ('CASH', 'CARD')` + `'MIXED'`;
--          - `sale_payment_reference_ck` (V20261210140100:20): `received_in IN ('CARD', 'BANK_ACCOUNT')` + `'MIXED'`.
--          `sale_received_in_bank_ck`, `sale_asset_sale_ck` and `sale_discount_shape_ck` key on the bank account, the session and
--          the asset flag, not on the list of forms (verified in their live text), so a mixed sale names no bank account, is never
--          an asset sale (it names its session, which `sale_asset_sale_ck` refuses with the flag) and takes the segment discount as
--          any sale counted in a session.
-- 2. sale_insert_check is replaced (`CREATE OR REPLACE` from V20261210140100's text, its trigger kept; diff below): a mixed sale is
--          counted in its issuer's open session at its branch, debits the CASH role's account on its sale (line 1), its entry's line 2
--          is the CARD_RECEIVABLES role's account at the insert, and it names its payment reference.
-- 3. sale_entry_agrees is replaced (`CREATE OR REPLACE` from V20261209000700:659, the live text; diff below): a mixed sale's entry
--          debits `cash_amount` on line 1 on the sale's account and `card_amount` on line 2; every other form line 1 with the total,
--          as before.
-- 4. cash_session_totals is replaced (`CREATE OR REPLACE` from V20261126110100:321, the live text; diff below): a mixed sale's
--          `cash_amount` is among the session's cash sales and its `card_amount` among its card sales; its pending certification
--          counts as any counted sale's.
--
-- The role checks of line 2 run at the insert only (as line 1's in `sale_insert_check`): a later change of the role never blocks
-- the sale's void.
--
-- 5. Index `sale_mixed_session_idx` (partial, `received_in = 'MIXED'`): `cash_session_totals`' two new sums of a session's mixed
--          parts. `sale_cash_session_idx` covers `received_in`, `status`, `fel_status` and `total` only, so the session's `CASH`
--          and `CARD` sums and its pending count stay index-only on it (each figure is two sums for that reason); without this one, each mixed
--          sum would fetch every sale of the session from the heap (db-reviewer, 2026-12-10). It holds only the mixed sales.
--
-- Grants: the application inserts the two columns; `sale_guard` compares whole rows, so they are frozen with the sale. No trigger on
-- another module's table; no new definer function.

ALTER TABLE sale ADD COLUMN cash_amount bigint, ADD COLUMN card_amount bigint;

ALTER TABLE sale
  DROP CONSTRAINT sale_received_in_ck,
  DROP CONSTRAINT sale_cash_session_ck,
  DROP CONSTRAINT sale_payment_reference_ck,
  ADD CONSTRAINT sale_received_in_ck CHECK (received_in IN ('CASH', 'CARD', 'BANK_ACCOUNT', 'MIXED')) NOT VALID,
  ADD CONSTRAINT sale_cash_session_ck CHECK (
    cash_session_id IS NULL OR condition = 'CREDITO' OR coalesce(received_in IN ('CASH', 'CARD', 'MIXED'), false)) NOT VALID,
  ADD CONSTRAINT sale_payment_reference_ck CHECK (
    payment_reference IS NULL
    OR (payment_reference ~ '^[A-Za-z0-9/ -]{1,30}$' AND btrim(payment_reference) = payment_reference
        AND coalesce(received_in IN ('CARD', 'BANK_ACCOUNT', 'MIXED'), false))) NOT VALID,
  ADD CONSTRAINT sale_mixed_payment_ck CHECK (
    CASE WHEN received_in IS NOT DISTINCT FROM 'MIXED'
         THEN cash_amount IS NOT NULL AND card_amount IS NOT NULL AND cash_amount > 0 AND card_amount > 0
              AND cash_amount + card_amount = total
         ELSE cash_amount IS NULL AND card_amount IS NULL END) NOT VALID;
ALTER TABLE sale VALIDATE CONSTRAINT sale_received_in_ck;
ALTER TABLE sale VALIDATE CONSTRAINT sale_cash_session_ck;
ALTER TABLE sale VALIDATE CONSTRAINT sale_payment_reference_ck;
ALTER TABLE sale VALIDATE CONSTRAINT sale_mixed_payment_ck;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
-- Diff against V20261210140100__sal_sale_payment_reference.sql (line 31), the live text:
--   -  IF NEW.received_in IN ('CASH', 'CARD') OR NEW.cash_session_id IS NOT NULL THEN
--   +  IF NEW.received_in IN ('CASH', 'CARD', 'MIXED') OR NEW.cash_session_id IS NOT NULL THEN
--   -  IF NEW.received_in = 'CASH' AND NOT EXISTS (
--   +  IF NEW.received_in IN ('CASH', 'MIXED') AND NOT EXISTS (
--   +  IF NEW.received_in = 'MIXED' AND NOT EXISTS (... line 2 of its entry on the CARD_RECEIVABLES role's account ...) THEN RAISE
--   -  IF NEW.received_in IN ('CARD', 'BANK_ACCOUNT') AND NEW.payment_reference IS NULL THEN
--   +  IF NEW.received_in IN ('CARD', 'BANK_ACCOUNT', 'MIXED') AND NEW.payment_reference IS NULL THEN
CREATE OR REPLACE FUNCTION sale_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
  seg text;
BEGIN
  SELECT segment INTO seg FROM public.customer WHERE tenant_id = NEW.tenant_id AND id = NEW.customer_id;
  IF NEW.condition = 'CREDITO' AND NOT NEW.asset_sale AND (seg = 'SOCIO') IS DISTINCT FROM (NEW.cash_session_id IS NOT NULL) THEN
    RAISE EXCEPTION 'sale %: a credit sale to a SOCIO names its issuer''s open cash session, and one to any other customer names none (BR-POS-004)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.discount_segment IS NOT NULL AND seg IS DISTINCT FROM NEW.discount_segment THEN
    RAISE EXCEPTION 'sale %: its segment discount is the one of its customer''s segment (BR-SAL-024)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.received_in IN ('CASH', 'CARD', 'MIXED') OR NEW.cash_session_id IS NOT NULL THEN
    SELECT status, cashier_id, branch_id INTO s FROM public.cash_session
     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
    IF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by OR s.branch_id IS DISTINCT FROM NEW.branch_id THEN
      RAISE EXCEPTION 'sale %: a sale counted in a cash session names an open cash session of its issuer at its branch (BR-POS-004)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.received_in = 'CARD' AND NOT EXISTS (
       SELECT 1 FROM public.system_account a
        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CARD_RECEIVABLES' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: a card sale debits the account the CARD_RECEIVABLES role names (BR-POS-003)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- L6 (fix round 2026-11-26): a sale received in Caja debits the account the CASH role names now (BR-SAL-014, BR-POS-004).
  -- Slice 15b stage 3: a mixed sale's account is its cash part's, line 1 of its entry (BR-POS-012).
  IF NEW.received_in IN ('CASH', 'MIXED') AND NOT EXISTS (
       SELECT 1 FROM public.system_account a
        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: a sale received in Caja debits the account the CASH role names (BR-POS-004)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15b stage 3 (BR-POS-012, BR-SAL-014): a mixed sale's card part, line 2 of its entry (posted before the sale), debits the
  -- account the CARD_RECEIVABLES role names now.
  IF NEW.received_in = 'MIXED' AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
         JOIN public.system_account a ON a.tenant_id = l.tenant_id AND a.role = 'CARD_RECEIVABLES' AND a.account_id = l.account_id
        WHERE l.tenant_id = NEW.tenant_id AND l.entry_id = NEW.entry_id AND l.line_no = 2) THEN
    RAISE EXCEPTION 'sale %: a mixed sale''s card part debits the account the CARD_RECEIVABLES role names (BR-POS-012)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15b stage 2 (BR-POS-011; c-40, D2): a new sale received by card or on a bank account names its payment reference, an asset
  -- sale's too. The sales issued before keep none, so this is the insert's check, not a constraint. Stage 3: a mixed sale's card part
  -- too.
  IF NEW.received_in IN ('CARD', 'BANK_ACCOUNT', 'MIXED') AND NEW.payment_reference IS NULL THEN
    RAISE EXCEPTION 'sale %: a sale received by card or on a bank account names its payment reference (BR-POS-011)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
-- Diff against V20261209000700__jrn_posting_date.sql (line 659), the live text:
--   -        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 1 AND l.debit = s.total
--   -          AND l.account_id = s.debit_account_id) THEN
--   +        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 1
--   +          AND l.debit = coalesce(s.cash_amount, s.total) AND l.account_id = s.debit_account_id)
--   +     OR (s.received_in = 'MIXED' AND NOT EXISTS (
--   +       SELECT 1 FROM public.journal_entry_line l
--   +        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 2 AND l.debit = s.card_amount)) THEN
--   (the message names BR-POS-012 too)
CREATE OR REPLACE FUNCTION public.sale_entry_agrees(p_tenant uuid, p_sale uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  s       record;
  state   text;
  cost    numeric;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale %: an entry of a sale needs its sale (BR-JRN-014)', p_sale USING ERRCODE = 'check_violation';
  END IF;
  state := CASE s.status WHEN 'EMITIDA' THEN 'POSTED' ELSE 'VOIDED' END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = s.tenant_id AND e.id = s.entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE' AND e.document_id = s.id AND e.document_purpose = 'MAIN'
          AND e.document_date = s.sale_date AND e.total = s.total AND e.reference = s.number AND e.status = state)
     OR NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 1
          AND l.debit = coalesce(s.cash_amount, s.total) AND l.account_id = s.debit_account_id)
     OR (s.received_in = 'MIXED' AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 2 AND l.debit = s.card_amount)) THEN
    RAISE EXCEPTION 'sale %: its entry must be its own, of its date and total, debiting its account (a mixed sale its cash part, then its card part), posted while it is issued and voided once it is annulled (BR-JRN-014, BR-SAL-014, BR-POS-012)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT sum(x.cost) FILTER (WHERE x.cost > 0) INTO cost FROM public.sale_line x WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale;
  IF (cost IS NOT NULL) <> (s.cost_entry_id IS NOT NULL)
     OR (s.cost_entry_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = s.tenant_id AND e.id = s.cost_entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE' AND e.document_id = s.id AND e.document_purpose = 'COST'
          AND e.document_date = s.sale_date AND e.total = cost AND e.reference = s.number AND e.status = state)) THEN
    RAISE EXCEPTION 'sale %: its cost entry exists exactly when a line has a cost, of the lines'' costs, in the sale''s state (BR-SAL-015)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.bank_account_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = s.tenant_id AND b.id = s.bank_account_id AND b.ledger_account_id = s.debit_account_id
          AND b.has_movements) THEN
    RAISE EXCEPTION 'sale %: a sale received on a bank account debits its ledger account, which then has movements (BR-TRE-008)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

-- 4 ---------------------------------------------------------------------------------------------------------------------------
-- Diff against V20261126110100__pos_cash_review.sql (line 321), the live text:
--   cash_sales:  + coalesce((SELECT sum(s.cash_amount) ... AND s.received_in = 'MIXED' AND s.status = 'EMITIDA'), 0)
--   card_sales:  + coalesce((SELECT sum(s.card_amount) ... AND s.received_in = 'MIXED' AND s.status = 'EMITIDA'), 0)
--   pending:     - s.received_in IN ('CASH', 'CARD')   + s.received_in IN ('CASH', 'CARD', 'MIXED')
--   (the CASH and CARD sums unchanged, so they still read `sale_cash_session_idx` alone)
CREATE OR REPLACE FUNCTION cash_session_totals(p_tenant uuid, p_session uuid,
  OUT cash_sales bigint, OUT cash_receipts bigint, OUT card_sales bigint, OUT deposits bigint, OUT pending bigint)
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT
    (coalesce((SELECT sum(s.total) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CASH' AND s.status = 'EMITIDA'), 0)
     + coalesce((SELECT sum(s.cash_amount) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'MIXED' AND s.status = 'EMITIDA'), 0)
    )::bigint,
    coalesce((SELECT sum(r.amount) FROM public.receipt r
               WHERE r.tenant_id = p_tenant AND r.cash_session_id = p_session AND r.status = 'CONTABILIZADO'), 0)::bigint,
    (coalesce((SELECT sum(s.total) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CARD' AND s.status = 'EMITIDA'), 0)
     + coalesce((SELECT sum(s.card_amount) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'MIXED' AND s.status = 'EMITIDA'), 0)
    )::bigint,
    coalesce((SELECT sum(d.amount) FROM public.cash_deposit d
               WHERE d.tenant_id = p_tenant AND d.cash_session_id = p_session AND d.status <> 'ANULADO'), 0)::bigint,
    (SELECT count(*) FROM public.sale s
      WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in IN ('CASH', 'CARD', 'MIXED')
        AND s.status = 'EMITIDA' AND s.fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE'))::bigint
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------------------
CREATE INDEX sale_mixed_session_idx ON sale (tenant_id, cash_session_id) INCLUDE (status, cash_amount, card_amount)
  WHERE received_in = 'MIXED';

GRANT INSERT (cash_amount, card_amount) ON sale TO bba_app;
