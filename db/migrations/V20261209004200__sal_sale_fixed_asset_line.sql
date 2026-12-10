-- The sale of a fixed asset, the sale's side (slice 19c stage 2). Owning module: sales. Implements: BR-AST-017 (the sale of an asset), BR-SAL-005
-- and BR-SAL-006 as revised (a line may be an asset; an asset sale has no discount), BR-SAL-024 as revised (the segment discount never
-- applies to an asset sale, the user's decision of 2026-12-09), BR-POS-004 as revised (an asset sale is never counted in a cash session,
-- a SOCIO's credit sale of an asset included, the same decision), UC-SAL-003, UC-SAL-002, UC-SAL-004 as revised. After
-- V20261209004100__ast_fixed_asset_sale (the asset's side) and V20261209003000__sal_sale_segment_discount (whose sale_insert_check is
-- restated here from its live text).
--
-- What an asset sale is, in the database: a sale whose header says `asset_sale` and whose lines are all of the new kind ACTIVO_FIJO.
-- It is a back-office invoice at the asset's authorised price: no discount of any kind (so no segment discount, INSTITUCIONAL
-- included, and no co-signature), no quote, never counted in a cash session and never received in Caja, by card or at the counter: it
-- is either on credit or received on a bank account. The unit is one (quantity 1 000 thousandths), the list price is the unit price
-- (a price above the authorisation's minimum is the seller's, not a price off a list), and the line names its asset and keeps the
-- asset's code and description as they were (sales does not read the assets' tables).
--
-- 1. sale      `asset_sale` (default false), set only at the insert. `sale_asset_sale_ck` (NOT VALID, then validated: every row has the
--              default): an asset sale has `discount_kind` NONE and no discount, no cash session, no quote, no cash tendered, and is on
--              credit or received on a bank account. `sale_discount_shape_ck` is read, not replaced: its NONE branch already asks for no
--              discount, associate rate, co-signature or segment, and `sale_asset_sale_ck` itself asks for no cash session (the
--              branch has no session clause), so the exemption is `sale_asset_sale_ck` alone. `sale_cash_session_ck` is unchanged.
-- 2. sale_line `product_id` may be null; `fixed_asset_id` and `asset_code` (a snapshot, the code as `AF-YYYY-NNNNNN`) exist exactly for
--              a line of the new kind ACTIVO_FIJO, which has no product, one unit, no discount, no cost (it moves no stock), no
--              co-signature and a list price equal to its unit price, and always a description. A foreign key to the asset
--              (`sale_line_fixed_asset_fk`) and a partial index for it (the asset's sale history: one probe by asset).
-- 3. sale_insert_check is replaced (`CREATE OR REPLACE` from V20261209003000's text, its trigger kept): the SOCIO's credit sale names its
--              issuer's open cash session and any other credit sale names none, except an asset sale, which names none whoever the
--              customer is. Everything else is as it was.
-- 4. sale_lines_agree is replaced (`CREATE OR REPLACE` from V20261125100300's text; no later migration rewrote it): the goods base is
--              that of the PRODUCTO and the ACTIVO_FIJO lines (an asset is goods, "bienes", in the sales book), and a sale is an asset
--              sale exactly when it has asset lines, and then all its lines are. The kind-of-product check reads the lines that name a
--              product, as before.
--
-- Not here: the foreign key from the asset's movement to the line and the proof that each asset line has its movement (assets'
-- V20261209004300, which reads these tables). Nothing to back-fill. The checks are added NOT VALID and validated.
-- Reads: the customer by primary key and the session by primary key (sale_insert_check, at the insert only); the sale's lines by the
-- primary key prefix (at most 50). Grants: the application inserts the new columns; sale_guard compares whole rows, so `asset_sale` is
-- frozen with the sale and a line is never updated.

ALTER TABLE sale ADD COLUMN asset_sale boolean NOT NULL DEFAULT false;
ALTER TABLE sale ADD CONSTRAINT sale_asset_sale_ck CHECK (
  NOT asset_sale
  OR (discount_kind IS NOT NULL AND discount_kind = 'NONE' AND discount = 0 AND cash_session_id IS NULL AND quote_id IS NULL
      AND cash_tendered IS NULL AND (condition = 'CREDITO' OR coalesce(received_in = 'BANK_ACCOUNT', false)))) NOT VALID;
ALTER TABLE sale VALIDATE CONSTRAINT sale_asset_sale_ck;

ALTER TABLE sale_line ALTER COLUMN product_id DROP NOT NULL;
ALTER TABLE sale_line ADD COLUMN fixed_asset_id uuid;
ALTER TABLE sale_line ADD COLUMN asset_code text COLLATE "C" CONSTRAINT sale_line_asset_code_ck CHECK (asset_code ~ '^AF-[0-9]{4}-[0-9]{6,7}$');
ALTER TABLE sale_line DROP CONSTRAINT sale_line_product_kind_ck;
ALTER TABLE sale_line ADD CONSTRAINT sale_line_product_kind_ck CHECK (product_kind IN ('PRODUCTO', 'SERVICIO', 'ACTIVO_FIJO')) NOT VALID;
ALTER TABLE sale_line VALIDATE CONSTRAINT sale_line_product_kind_ck;
ALTER TABLE sale_line ADD CONSTRAINT sale_line_asset_ck CHECK (
  (product_kind = 'ACTIVO_FIJO') = (fixed_asset_id IS NOT NULL)
  AND (product_kind = 'ACTIVO_FIJO') = (asset_code IS NOT NULL)
  AND (product_kind = 'ACTIVO_FIJO') = (product_id IS NULL)
  AND (product_kind <> 'ACTIVO_FIJO'
       OR (quantity = 1000 AND list_price = unit_price AND discount = 0 AND cost IS NULL AND price_cosignature_id IS NULL
           AND description IS NOT NULL))) NOT VALID;
ALTER TABLE sale_line VALIDATE CONSTRAINT sale_line_asset_ck;
ALTER TABLE sale_line ADD CONSTRAINT sale_line_fixed_asset_fk FOREIGN KEY (tenant_id, fixed_asset_id) REFERENCES fixed_asset (tenant_id, id);
CREATE INDEX sale_line_fixed_asset_idx ON sale_line (tenant_id, fixed_asset_id) WHERE fixed_asset_id IS NOT NULL;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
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

-- 4 ---------------------------------------------------------------------------------------------------------------------------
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
         coalesce(sum(base) FILTER (WHERE product_kind IN ('PRODUCTO', 'ACTIVO_FIJO')), 0) AS goods,
         coalesce(sum(base) FILTER (WHERE product_kind = 'SERVICIO'), 0) AS services,
         count(*) FILTER (WHERE product_kind = 'ACTIVO_FIJO') AS assets,
         bool_and(CASE WHEN s.vat_exempt THEN vat = 0
                       ELSE base = round((amount - discount)::numeric * 10000 / (10000 + s.vat_rate_bp))::bigint END) AS split
    INTO l
    FROM public.sale_line WHERE tenant_id = p_tenant AND sale_id = p_sale;
  IF l.n <> s.line_count OR l.hi IS DISTINCT FROM s.line_count::integer THEN
    RAISE EXCEPTION 'sale %: % lines, numbered up to %, but line_count is % (BR-SAL-005)', s.number, l.n, l.hi, s.line_count
      USING ERRCODE = 'check_violation';
  END IF;
  IF l.amount IS DISTINCT FROM s.subtotal::numeric OR l.discount IS DISTINCT FROM s.discount::numeric
     OR l.base IS DISTINCT FROM s.base_total::numeric OR l.vat IS DISTINCT FROM s.vat_total::numeric
     OR l.goods IS DISTINCT FROM s.goods_base::numeric OR l.services IS DISTINCT FROM s.services_base::numeric THEN
    RAISE EXCEPTION 'sale %: its totals are not its lines'' sums (BR-SAL-005, BR-SAL-006)', s.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT l.split THEN
    RAISE EXCEPTION 'sale %: a line''s base and IVA do not follow the stored rate (BR-SAL-005)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (l.assets > 0) IS DISTINCT FROM s.asset_sale OR (s.asset_sale AND l.assets <> l.n) THEN
    RAISE EXCEPTION 'sale %: a sale of assets has asset lines only, and only it has them (BR-AST-017)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.sale_line x
               JOIN public.product p ON p.tenant_id = x.tenant_id AND p.id = x.product_id
              WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND p.kind <> x.product_kind) THEN
    RAISE EXCEPTION 'sale %: a line''s kind is not its product''s (BR-INV-003)', s.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

GRANT INSERT (asset_sale) ON sale TO bba_app;
GRANT INSERT (fixed_asset_id, asset_code) ON sale_line TO bba_app;
