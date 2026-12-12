-- A customer advance with its own invoice, and its application to later sales (slice 14f stage 3, 2026-12-11; gap G-39; R2, a-63 a
-- provisional). Owning module: sales (sales.sal). Implements: BR-SAL-033 (an advance is a cash sale of kind ANTICIPO, one line of kind
-- ANTICIPO, no product, no discount, never credit, an asset sale or a quote's; its base credited to the CUSTOMER_ADVANCES role's
-- account, its IVA to VAT_DEBIT), BR-SAL-034 (a sale of the same customer, dated on or after a certified advance, applies up to its
-- balance; its invoice is for the balance only: each line's net less its share of the applied amount, the entry moving the applied
-- base from CUSTOMER_ADVANCES to the lines' sales accounts), BR-SAL-005 as widened (conflict #20), BR-SAL-014 as revised; UC-SAL-003
-- as revised, UC-SAL-004 E-SAL_ADVANCE_APPLIED, UC-SAL-026.
--
-- 1. sale: `kind` (VENTA for every row before), `advance_applied` (cents, IVA included, the applications' sum) and `advance_base` (the
--    applications' base, debited to CUSTOMER_ADVANCES); `sale_advance_kind_ck` (an advance is CONTADO, not an asset sale, with no
--    discount, no quote, one line and no application of its own) and `sale_advance_applied_ck`. `sale_discount_shape_ck` is read, not
--    restated: its NONE branch already holds an advance's (the server writes NONE), and the kind check refuses any discount on one.
--    `sale_totals_ck` restated from V20261125100300 (the total is the subtotal less the discount and the advances applied).
-- 2. sale_line: `advance_share` (IVA included) and `advance_base`; `sale_line_split_ck` restated from V20261125100300 (the net is the
--    amount less the discount and the advance share), `sale_line_product_kind_ck` and `sale_line_asset_ck` from V20261209004200 (the
--    kind ANTICIPO, which has no product either), and `sale_line_advance_ck` (an advance line: one unit at its list price, no discount,
--    no share, no cost, no co-signature, a description).
-- 3. sale_lines_agree restated from V20261209004200: the split on the net after the advance share; the shares' sums are the header's;
--    an ANTICIPO line's base counts in services_base (the sales book's column for a service; provisional under a-63); an advance has
--    exactly one line, of kind ANTICIPO, and only an advance has one.
-- 4. sale_insert_check restated from V20261211110200: an advance credits its base, the line after the money's debit lines, to the
--    account the CUSTOMER_ADVANCES role names now; a sale applying advances debits their base there, on that same line number.
-- 5. sale_entry_agrees restated from V20261211110200: the entry's total is the sale's total plus the applied base, and the line after
--    the money's debit lines debits the applied base (a sale applying advances) or credits the base (an advance).
-- 6. sale_advance_application (new; written once with its final sale, never changed, deleted or truncated) with the deferred checks
--    sale_advance_applications_agree (a sale's applications sum to its header, each of an advance of its customer dated on or before
--    it) and sale_advance_holds (under the advance's lock: its live applications, those of a sale still EMITIDA, take at most its
--    total, its base and its IVA, and exist only while it is an EMITIDA, CERTIFICADO advance: its void is refused while applied).
--    An application's liveness is its final sale's status, so a sale's void or rejection frees it with no write.
--
-- Every existing row takes the defaults (VENTA, 0); the ADD COLUMNs with constant defaults rewrite no row, and the checks are added NOT
-- VALID then validated. No trigger on another module's table; no definer function. Lock order (UseCase-SAL.md): the advances FOR NO KEY
-- UPDATE in id order after the quote and before the customer (a sale's void or rejection locks the sale, then the customer).

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE sale
  ADD COLUMN kind text NOT NULL DEFAULT 'VENTA',
  ADD COLUMN advance_applied bigint NOT NULL DEFAULT 0,
  ADD COLUMN advance_base bigint NOT NULL DEFAULT 0;
ALTER TABLE sale
  ADD CONSTRAINT sale_kind_ck CHECK (kind IN ('VENTA', 'ANTICIPO')) NOT VALID,
  ADD CONSTRAINT sale_advance_amounts_ck CHECK (advance_applied >= 0 AND advance_base BETWEEN 0 AND advance_applied) NOT VALID,
  ADD CONSTRAINT sale_advance_kind_ck CHECK (
    kind = 'VENTA'
    OR (condition = 'CONTADO' AND NOT asset_sale AND discount = 0 AND coalesce(discount_kind, 'NONE') = 'NONE'
        AND advance_applied = 0 AND quote_id IS NULL AND line_count = 1)) NOT VALID,
  ADD CONSTRAINT sale_advance_applied_ck CHECK (advance_applied = 0 OR (kind = 'VENTA' AND NOT asset_sale)) NOT VALID,
  DROP CONSTRAINT sale_totals_ck,
  ADD CONSTRAINT sale_totals_ck CHECK (
    total = subtotal - discount - advance_applied AND total = base_total + vat_total AND base_total = goods_base + services_base)
    NOT VALID;
ALTER TABLE sale VALIDATE CONSTRAINT sale_kind_ck;
ALTER TABLE sale VALIDATE CONSTRAINT sale_advance_amounts_ck;
ALTER TABLE sale VALIDATE CONSTRAINT sale_advance_kind_ck;
ALTER TABLE sale VALIDATE CONSTRAINT sale_advance_applied_ck;
ALTER TABLE sale VALIDATE CONSTRAINT sale_totals_ck;
-- UC-SAL-026's list: the advances of the company by date (and of one customer through sale_customer_idx, which leads with the customer).
CREATE INDEX sale_advance_idx ON sale (tenant_id, sale_date, number, id) WHERE kind = 'ANTICIPO';

-- 2 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE sale_line
  ADD COLUMN advance_share bigint NOT NULL DEFAULT 0,
  ADD COLUMN advance_base bigint NOT NULL DEFAULT 0;
ALTER TABLE sale_line
  ADD CONSTRAINT sale_line_advance_amounts_ck CHECK (advance_share >= 0 AND advance_base BETWEEN 0 AND advance_share) NOT VALID,
  DROP CONSTRAINT sale_line_split_ck,
  ADD CONSTRAINT sale_line_split_ck CHECK (
    discount + advance_share <= amount AND base + vat = amount - discount - advance_share) NOT VALID,
  DROP CONSTRAINT sale_line_product_kind_ck,
  ADD CONSTRAINT sale_line_product_kind_ck CHECK (product_kind IN ('PRODUCTO', 'SERVICIO', 'ACTIVO_FIJO', 'ANTICIPO')) NOT VALID,
  DROP CONSTRAINT sale_line_asset_ck,
  ADD CONSTRAINT sale_line_asset_ck CHECK (
    (product_kind = 'ACTIVO_FIJO') = (fixed_asset_id IS NOT NULL)
    AND (product_kind = 'ACTIVO_FIJO') = (asset_code IS NOT NULL)
    AND (product_kind IN ('ACTIVO_FIJO', 'ANTICIPO')) = (product_id IS NULL)
    AND (product_kind <> 'ACTIVO_FIJO'
         OR (quantity = 1000 AND list_price = unit_price AND discount = 0 AND cost IS NULL AND price_cosignature_id IS NULL
             AND description IS NOT NULL))) NOT VALID,
  ADD CONSTRAINT sale_line_advance_ck CHECK (
    product_kind <> 'ANTICIPO'
    OR (quantity = 1000 AND list_price = unit_price AND discount = 0 AND advance_share = 0 AND cost IS NULL
        AND price_cosignature_id IS NULL AND description IS NOT NULL)) NOT VALID;
ALTER TABLE sale_line VALIDATE CONSTRAINT sale_line_advance_amounts_ck;
ALTER TABLE sale_line VALIDATE CONSTRAINT sale_line_split_ck;
ALTER TABLE sale_line VALIDATE CONSTRAINT sale_line_product_kind_ck;
ALTER TABLE sale_line VALIDATE CONSTRAINT sale_line_asset_ck;
ALTER TABLE sale_line VALIDATE CONSTRAINT sale_line_advance_ck;

GRANT INSERT (kind, advance_applied, advance_base) ON sale TO bba_app;
GRANT INSERT (advance_share, advance_base) ON sale_line TO bba_app;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
-- Diff against V20261209004200, the live text: the net split on amount - discount - advance_share; the sums of advance_share and
-- advance_base checked against the header; an ANTICIPO line counted in services_base; the advance's one ANTICIPO line. Nothing dropped.
CREATE OR REPLACE FUNCTION sale_lines_agree(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  l  record;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_line: its sale % does not exist', p_sale USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(line_no) AS hi, sum(amount) AS amount, sum(discount) AS discount, sum(base) AS base, sum(vat) AS vat,
         sum(advance_share) AS advance, sum(advance_base) AS advance_base,
         coalesce(sum(base) FILTER (WHERE product_kind IN ('PRODUCTO', 'ACTIVO_FIJO')), 0) AS goods,
         coalesce(sum(base) FILTER (WHERE product_kind IN ('SERVICIO', 'ANTICIPO')), 0) AS services,
         count(*) FILTER (WHERE product_kind = 'ACTIVO_FIJO') AS assets,
         count(*) FILTER (WHERE product_kind = 'ANTICIPO') AS advances,
         bool_and(CASE WHEN s.vat_exempt THEN vat = 0
                       ELSE base = round((amount - discount - advance_share)::numeric * 10000 / (10000 + s.vat_rate_bp))::bigint
                  END) AS split
    INTO l
    FROM public.sale_line WHERE tenant_id = p_tenant AND sale_id = p_sale;
  IF l.n <> s.line_count OR l.hi IS DISTINCT FROM s.line_count::integer THEN
    RAISE EXCEPTION 'sale %: % lines, numbered up to %, but line_count is % (BR-SAL-005)', s.number, l.n, l.hi, s.line_count
      USING ERRCODE = 'check_violation';
  END IF;
  IF l.amount IS DISTINCT FROM s.subtotal::numeric OR l.discount IS DISTINCT FROM s.discount::numeric
     OR l.base IS DISTINCT FROM s.base_total::numeric OR l.vat IS DISTINCT FROM s.vat_total::numeric
     OR l.goods IS DISTINCT FROM s.goods_base::numeric OR l.services IS DISTINCT FROM s.services_base::numeric
     OR l.advance IS DISTINCT FROM s.advance_applied::numeric OR l.advance_base IS DISTINCT FROM s.advance_base::numeric THEN
    RAISE EXCEPTION 'sale %: its totals are not its lines'' sums (BR-SAL-005, BR-SAL-006, BR-SAL-034)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT l.split THEN
    RAISE EXCEPTION 'sale %: a line''s base and IVA do not follow the stored rate (BR-SAL-005)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (l.assets > 0) IS DISTINCT FROM s.asset_sale OR (s.asset_sale AND l.assets <> l.n) THEN
    RAISE EXCEPTION 'sale %: a sale of assets has asset lines only, and only it has them (BR-AST-017)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-033): an advance has exactly one line, of kind ANTICIPO, and only an advance has one.
  IF (l.advances > 0) IS DISTINCT FROM (s.kind = 'ANTICIPO') OR (s.kind = 'ANTICIPO' AND (l.advances <> 1 OR l.n <> 1)) THEN
    RAISE EXCEPTION 'sale %: an advance has one ANTICIPO line, and only an advance has one (BR-SAL-033)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.sale_line x
               JOIN public.product p ON p.tenant_id = x.tenant_id AND p.id = x.product_id
              WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND p.kind <> x.product_kind) THEN
    RAISE EXCEPTION 'sale %: a line''s kind is not its product''s (BR-INV-003)', s.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- 4 ---------------------------------------------------------------------------------------------------------------------------
-- Diff against V20261211110200, the live text: the CUSTOMER_ADVANCES line (an advance's credit, or an applying sale's debit) after
-- the money's debit lines (next_no 2, or 3 for a mixed sale). Nothing dropped.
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
  -- Slice 14f stage 3 (BR-SAL-033, BR-SAL-034): the line after the money's debit lines (line 2, line 3 for a mixed sale) is on the
  -- account the CUSTOMER_ADVANCES role names now: an advance's credit of its base, a sale's debit of the base of the advances it
  -- applies.
  IF (NEW.kind = 'ANTICIPO' OR NEW.advance_base > 0) AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
         JOIN public.system_account a ON a.tenant_id = l.tenant_id AND a.role = 'CUSTOMER_ADVANCES' AND a.account_id = l.account_id
        WHERE l.tenant_id = NEW.tenant_id AND l.entry_id = NEW.entry_id
          AND l.line_no = CASE WHEN NEW.received_in = 'MIXED' THEN 3 ELSE 2 END) THEN
    RAISE EXCEPTION 'sale %: an advance credits, and a sale applying advances debits, the account the CUSTOMER_ADVANCES role names after the money''s lines (BR-SAL-033, BR-SAL-034)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------------------
-- Diff against V20261211110200, the live text: the entry's total is total + advance_base, and the CUSTOMER_ADVANCES line after the
-- money's debit lines. Nothing dropped.
CREATE OR REPLACE FUNCTION public.sale_entry_agrees(p_tenant uuid, p_sale uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  s       record;
  state   text;
  cost    numeric;
  next_no integer;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale %: an entry of a sale needs its sale (BR-JRN-014)', p_sale USING ERRCODE = 'check_violation';
  END IF;
  state := CASE s.status WHEN 'EMITIDA' THEN 'POSTED' ELSE 'VOIDED' END;
  next_no := CASE WHEN s.received_in = 'MIXED' THEN 3 ELSE 2 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = s.tenant_id AND e.id = s.entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE' AND e.document_id = s.id AND e.document_purpose = 'MAIN'
          AND e.document_date = s.sale_date AND e.total = s.total + s.advance_base AND e.reference = s.number AND e.status = state)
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
  -- Slice 14f stage 3 (BR-SAL-033, BR-SAL-034): after the money's lines, a sale applying advances debits their base, and an advance
  -- credits its base.
  IF (s.advance_base > 0 AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = next_no AND l.debit = s.advance_base))
     OR (s.kind = 'ANTICIPO' AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = next_no AND l.credit = s.base_total)) THEN
    RAISE EXCEPTION 'sale %: after the money''s lines its entry debits the base of the advances it applies, or an advance credits its base (BR-SAL-033, BR-SAL-034)',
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

-- 6 ---------------------------------------------------------------------------------------------------------------------------
-- An application of an advance (BR-SAL-034): written once with its final sale; `amount` IVA included, `base` and `vat` its split in
-- the advance's proportion (the last application of an advance takes what is left of each). No standard columns: written once with
-- its sale, which carries the version and who issued it (as sale_line).
CREATE TABLE sale_advance_application (
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  sale_id          uuid        NOT NULL,
  line_no          smallint    NOT NULL CONSTRAINT sale_advance_application_line_no_ck CHECK (line_no BETWEEN 1 AND 10),
  advance_sale_id  uuid        NOT NULL,
  amount           bigint      NOT NULL CONSTRAINT sale_advance_application_amount_ck CHECK (amount BETWEEN 1 AND 50000000000000),
  base             bigint      NOT NULL CONSTRAINT sale_advance_application_base_ck CHECK (base >= 0),
  vat              bigint      NOT NULL CONSTRAINT sale_advance_application_vat_ck CHECK (vat >= 0),
  created_at       timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT sale_advance_application_split_ck CHECK (base + vat = amount),
  CONSTRAINT sale_advance_application_self_ck CHECK (advance_sale_id <> sale_id),
  -- A sale's applications in order (UC-SAL-002), the deferred check, and the final sale foreign key's index.
  PRIMARY KEY (tenant_id, sale_id, line_no),
  -- Each advance once per sale.
  CONSTRAINT sale_advance_application_advance_uq UNIQUE (tenant_id, sale_id, advance_sale_id),
  CONSTRAINT sale_advance_application_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT sale_advance_application_advance_fk FOREIGN KEY (tenant_id, advance_sale_id) REFERENCES sale (tenant_id, id)
);
-- An advance's balance (sale_advance_holds, UC-SAL-026, UC-SAL-002's applications of an advance) and the advance foreign key's index.
CREATE INDEX sale_advance_application_advance_idx ON sale_advance_application (tenant_id, advance_sale_id, sale_id);

CREATE FUNCTION sale_advance_application_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'sale_advance_application: an application is written once with its sale, never changed or removed (BR-SAL-034)'
    USING ERRCODE = 'check_violation';
END
$$;
CREATE TRIGGER sale_advance_application_guard_tg BEFORE UPDATE OR DELETE ON sale_advance_application
  FOR EACH ROW EXECUTE FUNCTION sale_advance_application_guard();
CREATE TRIGGER sale_advance_application_no_truncate_tg BEFORE TRUNCATE ON sale_advance_application
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- A sale's applications (BR-SAL-034): numbered 1 to n, summing to its header's amount and base, each of an advance of its own customer
-- dated on or before it.
CREATE FUNCTION sale_advance_applications_agree(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  x  record;
BEGIN
  SELECT number, customer_id, sale_date, advance_applied, advance_base INTO s FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_advance_application: its sale % does not exist (BR-SAL-034)', p_sale USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(line_no) AS hi, coalesce(sum(amount), 0) AS amount, coalesce(sum(base), 0) AS base INTO x
    FROM public.sale_advance_application WHERE tenant_id = p_tenant AND sale_id = p_sale;
  IF x.hi IS DISTINCT FROM (CASE WHEN x.n = 0 THEN NULL ELSE x.n END)::integer
     OR x.amount <> s.advance_applied OR x.base <> s.advance_base THEN
    RAISE EXCEPTION 'sale %: its advance applications, numbered up to %, apply % with a base of %, but it says % and % (BR-SAL-034)',
      s.number, x.hi, x.amount, x.base, s.advance_applied, s.advance_base USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.sale_advance_application a
               JOIN public.sale v ON v.tenant_id = a.tenant_id AND v.id = a.advance_sale_id
              WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale
                AND (v.kind <> 'ANTICIPO' OR v.customer_id <> s.customer_id OR v.sale_date > s.sale_date)) THEN
    RAISE EXCEPTION 'sale %: it applies only advances of its own customer dated on or before it (BR-SAL-034)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- An advance's balance (BR-SAL-033, BR-SAL-034), under its lock: its live applications (those of a sale still EMITIDA) take at most
-- its total, its base and its IVA, and exist only while it is an EMITIDA, CERTIFICADO advance.
CREATE FUNCTION sale_advance_holds(p_tenant uuid, p_advance uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a  record;
  u  record;
BEGIN
  SELECT number, kind, status, fel_status, total, base_total, vat_total INTO a FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_advance FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_advance_application: its advance % does not exist (BR-SAL-034)', p_advance USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, coalesce(sum(x.amount), 0) AS amount, coalesce(sum(x.base), 0) AS base, coalesce(sum(x.vat), 0) AS vat INTO u
    FROM public.sale_advance_application x
    JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
   WHERE x.tenant_id = p_tenant AND x.advance_sale_id = p_advance AND s.status = 'EMITIDA';
  IF u.n > 0 AND (a.kind IS DISTINCT FROM 'ANTICIPO' OR a.status IS DISTINCT FROM 'EMITIDA' OR a.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale of kind % is applied by % live sales; only a certified advance is, and it is not voided while applied (BR-SAL-034)',
      a.number, a.status, a.fel_status, a.kind, u.n USING ERRCODE = 'check_violation';
  END IF;
  IF u.amount > a.total OR u.base > a.base_total OR u.vat > a.vat_total THEN
    RAISE EXCEPTION 'sale %: its live applications take % of %, a base of % of % and IVA of % of % (BR-SAL-034)',
      a.number, u.amount, a.total, u.base, a.base_total, u.vat, a.vat_total USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION sale_advance_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'sale_advance_application' THEN
    PERFORM public.sale_advance_applications_agree(NEW.tenant_id, NEW.sale_id);
    PERFORM public.sale_advance_holds(NEW.tenant_id, NEW.advance_sale_id);
    RETURN NULL;
  END IF;
  IF NEW.kind = 'ANTICIPO' THEN
    PERFORM public.sale_advance_holds(NEW.tenant_id, NEW.id);
  ELSE
    PERFORM public.sale_advance_applications_agree(NEW.tenant_id, NEW.id);
  END IF;
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER sale_advance_application_check_tg
  AFTER INSERT ON sale_advance_application DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_advance_check();
CREATE CONSTRAINT TRIGGER sale_advance_check_tg
  AFTER INSERT OR UPDATE OF status, fel_status ON sale DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.kind = 'ANTICIPO' OR NEW.advance_applied > 0)
  EXECUTE FUNCTION sale_advance_check();

ALTER TABLE sale_advance_application ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_advance_application FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_advance_application_isolation ON sale_advance_application
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON sale_advance_application TO bba_app;
GRANT INSERT (tenant_id, sale_id, line_no, advance_sale_id, amount, base, vat) ON sale_advance_application TO bba_app;
GRANT EXECUTE ON FUNCTION sale_advance_applications_agree(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_advance_holds(uuid, uuid) TO bba_app;
