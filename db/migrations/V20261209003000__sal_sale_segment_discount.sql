-- The discount of a customer's segment on a sale, and a SOCIO's credit sale counted in its issuer's cash session (T-PRICE stage 5).
-- Owning module: sales. Implements: BR-SAL-024 as revised (the segment's discount, in place of the associate's), BR-SAL-006 as
-- revised (a header discount is none, manual or the segment's), BR-POS-004 as revised (a SOCIO's credit sale is bound to its
-- issuer's open session); UC-SAL-003 and UC-SAL-002 as revised.
--
-- 1. sale     `discount_segment` (`SOCIO`, `EMPLEADO` or `INSTITUCIONAL`) and `segment_rate_bp` (1 to 5 000), set together on a sale
--             whose `discount_kind` is the new `SEGMENT`, else null. `ASSOCIATE` stays valid for the sales issued before this
--             migration, with its own column `associate_rate_bp`: nothing is converted and no row is touched.
-- 2. `sale_discount_kind_ck` and `sale_discount_shape_ck` are replaced whole (each branch false, never null, on a row it does not
--    describe): the `SEGMENT` branch needs the segment and its rate, no co-signature, the discount as round half up(subtotal x
--    rate / 10 000) (BR-SAL-024; it may be 0 on a tiny subtotal), and, for SOCIO and EMPLEADO, a cash session; an INSTITUCIONAL
--    sale needs none (the user's decision of 2026-12-08: its discount applies on any sale). The other branches are the ones of
--    `V20261207140200__sal_price_cosignature`, plus a null segment and rate.
-- 3. `sale_cash_session_ck` is widened: a credit sale may name a session (the SOCIO's, below). Before, only a CASH or CARD sale did.
-- 4. `sale_insert_check` is replaced (`CREATE OR REPLACE` from its live text, `V20261126110100__pos_cash_review`; its trigger is
--    kept): a sale that names a session, as before every CASH or CARD one, names an open session of its issuer at its branch; a
--    credit sale to a customer of the segment SOCIO names one (user decision, 2026-12-08: the cashier's open session), and a credit
--    sale to any other customer names none; and a sale's `discount_segment` is its customer's segment, read here (the customer
--    row is shared by the issuing transaction, so the segment cannot move before the commit).
--
-- A credit sale in a session adds nothing to the session's figures: `cash_session_totals` sums only the CASH and CARD sales, and
-- its count of sales waiting for the certifier counts only those too, so a credit sale never holds the session's close.
--
-- Read, not replaced: `sale_cosignatures_agree` (a SEGMENT sale has no co-signature and a discount with a kind passes), `sale_guard`
-- (compares whole rows, so the two new columns are frozen with the sale) and `cash_session_totals`.
--
-- Reads: the customer by primary key (one row) and, for a sale with a session, the session by primary key, at the insert only.
-- No index: the session's sales are read by `cash_session_id` as before (`sale_cash_session_idx`).
-- Grants: the application inserts the two new columns; `sale_guard` compares whole rows, so they are frozen with the sale.

-- One statement, so the table is scanned once for all the checks it re-adds.
ALTER TABLE sale
  ADD COLUMN discount_segment text CONSTRAINT sale_discount_segment_ck CHECK (discount_segment IN ('SOCIO', 'EMPLEADO', 'INSTITUCIONAL')),
  ADD COLUMN segment_rate_bp integer CONSTRAINT sale_segment_rate_ck CHECK (segment_rate_bp BETWEEN 1 AND 5000),
  DROP CONSTRAINT sale_discount_shape_ck,
  DROP CONSTRAINT sale_discount_kind_ck,
  DROP CONSTRAINT sale_cash_session_ck,
  ADD CONSTRAINT sale_discount_kind_ck CHECK (discount_kind IN ('NONE', 'MANUAL', 'ASSOCIATE', 'SEGMENT')),
  ADD CONSTRAINT sale_discount_shape_ck CHECK (
    (discount_kind IS NULL AND associate_rate_bp IS NULL AND discount_cosignature_id IS NULL
        AND discount_segment IS NULL AND segment_rate_bp IS NULL)
    OR (discount_kind IS NOT NULL AND discount_kind = 'NONE' AND discount = 0 AND associate_rate_bp IS NULL
        AND discount_cosignature_id IS NULL AND discount_segment IS NULL AND segment_rate_bp IS NULL)
    OR (discount_kind IS NOT NULL AND discount_kind = 'MANUAL' AND discount > 0 AND associate_rate_bp IS NULL
        AND discount_cosignature_id IS NOT NULL AND discount_segment IS NULL AND segment_rate_bp IS NULL)
    OR (discount_kind IS NOT NULL AND discount_kind = 'ASSOCIATE' AND associate_rate_bp IS NOT NULL
        AND discount_cosignature_id IS NULL AND cash_session_id IS NOT NULL
        AND discount = (subtotal * associate_rate_bp + 5000) / 10000 AND discount_segment IS NULL AND segment_rate_bp IS NULL)
    OR (discount_kind IS NOT NULL AND discount_kind = 'SEGMENT' AND discount_segment IS NOT NULL AND segment_rate_bp IS NOT NULL
        AND associate_rate_bp IS NULL AND discount_cosignature_id IS NULL
        AND discount = (subtotal * segment_rate_bp + 5000) / 10000
        AND (discount_segment = 'INSTITUCIONAL' OR cash_session_id IS NOT NULL))),
  ADD CONSTRAINT sale_cash_session_ck CHECK (
    cash_session_id IS NULL OR condition = 'CREDITO' OR coalesce(received_in IN ('CASH', 'CARD'), false));

CREATE OR REPLACE FUNCTION sale_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
  seg text;
BEGIN
  SELECT segment INTO seg FROM public.customer WHERE tenant_id = NEW.tenant_id AND id = NEW.customer_id;
  IF NEW.condition = 'CREDITO' AND (seg = 'SOCIO') IS DISTINCT FROM (NEW.cash_session_id IS NOT NULL) THEN
    RAISE EXCEPTION 'sale %: a credit sale to a SOCIO names its issuer''s open cash session, and one to any other customer names none (BR-POS-004)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.discount_segment IS NOT NULL AND seg IS DISTINCT FROM NEW.discount_segment THEN
    RAISE EXCEPTION 'sale %: its segment discount is the one of its customer''s segment (BR-SAL-024)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.received_in IN ('CASH', 'CARD') OR NEW.cash_session_id IS NOT NULL THEN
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
  IF NEW.received_in = 'CASH' AND NOT EXISTS (
       SELECT 1 FROM public.system_account a
        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: a sale received in Caja debits the account the CASH role names (BR-POS-004)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

GRANT INSERT (discount_segment, segment_rate_bp) ON sale TO bba_app;
