-- A sale's prices off the list and its discount, each with the supervisor's co-signature, and the associate discount at the till
-- (slice 12d stage 3). Owning module: sales. Implements: BR-SAL-023 (a line priced off its list price, and a manual discount, each
-- name a co-signature of their own, used by that sale), BR-SAL-024 (the associate discount: the rate stored on the sale, the
-- discount computed from it, only on a sale counted in a cash session), BR-SAL-006 as revised (one header discount, manual or the
-- associate's); UC-SAL-003, UC-SAL-002 and UC-SAL-013 as revised by slice 12d.
--
-- sale       `discount_kind` (`NONE`, `MANUAL`, `ASSOCIATE`; null on the sales issued before slice 12d, which a read takes as
--            `MANUAL` when their discount is above 0, else `NONE`), `associate_rate_bp` (the rate of an `ASSOCIATE` sale, else null)
--            and `discount_cosignature_id` (a `MANUAL` sale's co-signature, else null). `sale_discount_shape_ck` keeps the three
--            together and, for an associate sale, the discount as round half up(subtotal x rate / 10000) on a sale counted in a cash
--            session (BR-SAL-024).
-- sale_line  `price_cosignature_id`: the co-signature of a line whose unit price differs from its list price, else null
--            (`sale_line_price_cosignature_ck` refuses one on a line sold at its list price).
--
-- Both name auth's `co_signature` by composite foreign key, so a proof is one of the sale's company; each proof is named at most
-- once (the two unique partial indexes, which also serve the foreign keys and UC-SAL-013's list, which reads every co-signed line
-- and discount of the company: few rows, a small share of the sales).
--
-- Guard: a deferred constraint trigger on `sale`, `AFTER INSERT` only, so it runs for the sales issued from slice 12d on and never
-- for one issued before (whose off-list lines and discounts have no proof), as `sale_line_inventory_tg` did for 12b. At commit,
-- `sale_cosignatures_agree` checks the sale and its lines: a discount above 0 has its kind (a null kind is a sale of no discount);
-- every line priced off its list price, and a `MANUAL` discount, names a co-signature, read through auth's `co_signature_use`
-- (this migration never reads `co_signature`), whose purpose is `PRICE_OVERRIDE` (a line) or `SALE_DISCOUNT` (the discount), which
-- this sale used for that line (`used_line` = its number, 0 for the discount), which the sale's author asked for and someone else
-- signed, and whose bound values are the sale's own (BR-AUTH-011: branch, customer, product, quantity, list and unit price; branch,
-- customer, subtotal and discount). A line cannot be added to a sale afterwards (`sale_lines_agree` keeps them with the header).
-- Reads: the sale by primary key, its lines by primary key prefix (at most 50), one proof per co-signed line and per discount by
-- primary key.
--
-- Lock order: the application locks each proof FOR UPDATE after the cash session and the bank account and before the `VTA`
-- counter (UseCase-SAL.md, "Lock order"); the inserts below only take the foreign keys' share locks on rows it already holds.

ALTER TABLE sale
  ADD COLUMN discount_kind text CONSTRAINT sale_discount_kind_ck CHECK (discount_kind IN ('NONE', 'MANUAL', 'ASSOCIATE')),
  ADD COLUMN associate_rate_bp integer CONSTRAINT sale_associate_rate_ck CHECK (associate_rate_bp BETWEEN 0 AND 5000),
  ADD COLUMN discount_cosignature_id uuid,
  ADD CONSTRAINT sale_discount_cosignature_fk FOREIGN KEY (tenant_id, discount_cosignature_id) REFERENCES co_signature (tenant_id, id),
  -- Each branch is false, never null, on a row it does not describe (a null kind makes `discount_kind = ...` null, and a CHECK
  -- that is null passes).
  ADD CONSTRAINT sale_discount_shape_ck CHECK (
    (discount_kind IS NULL AND associate_rate_bp IS NULL AND discount_cosignature_id IS NULL)
    OR (discount_kind IS NOT NULL AND discount_kind = 'NONE' AND discount = 0 AND associate_rate_bp IS NULL
        AND discount_cosignature_id IS NULL)
    OR (discount_kind IS NOT NULL AND discount_kind = 'MANUAL' AND discount > 0 AND associate_rate_bp IS NULL
        AND discount_cosignature_id IS NOT NULL)
    OR (discount_kind IS NOT NULL AND discount_kind = 'ASSOCIATE' AND associate_rate_bp IS NOT NULL
        AND discount_cosignature_id IS NULL AND cash_session_id IS NOT NULL
        AND discount = (subtotal * associate_rate_bp + 5000) / 10000));

ALTER TABLE sale_line
  ADD COLUMN price_cosignature_id uuid,
  ADD CONSTRAINT sale_line_price_cosignature_fk FOREIGN KEY (tenant_id, price_cosignature_id) REFERENCES co_signature (tenant_id, id),
  ADD CONSTRAINT sale_line_price_cosignature_ck CHECK (price_cosignature_id IS NULL OR unit_price <> list_price);

-- One use per proof; the foreign keys' index; UC-SAL-013's list of the company's co-signed lines and discounts.
CREATE UNIQUE INDEX sale_discount_cosignature_uq ON sale (tenant_id, discount_cosignature_id)
  WHERE discount_cosignature_id IS NOT NULL;
CREATE UNIQUE INDEX sale_line_price_cosignature_uq ON sale_line (tenant_id, price_cosignature_id)
  WHERE price_cosignature_id IS NOT NULL;

-- The check of one sale, callable alone so a test can break it.
CREATE FUNCTION sale_cosignatures_agree(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  l  record;
  u  record;
BEGIN
  SELECT id, number, branch_id, customer_id, subtotal, discount, discount_kind, discount_cosignature_id, created_by
    INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RETURN;
  END IF;
  IF s.discount_kind IS NULL AND s.discount > 0 THEN
    RAISE EXCEPTION 'sale %: a discount states its kind, MANUAL with a co-signature or ASSOCIATE (BR-SAL-006, BR-SAL-023)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.discount_cosignature_id IS NOT NULL THEN
    SELECT * INTO u FROM public.co_signature_use(p_tenant, s.discount_cosignature_id);
    IF NOT FOUND OR u.purpose <> 'SALE_DISCOUNT' OR u.used_document_type IS DISTINCT FROM 'SALE'
       OR u.used_document_id IS DISTINCT FROM s.id OR u.used_line IS DISTINCT FROM 0
       OR u.requester_id <> s.created_by OR u.cosigner_id = s.created_by
       OR u.bound IS DISTINCT FROM jsonb_build_object('branchId', s.branch_id, 'customerId', s.customer_id, 'subtotal', s.subtotal,
                                                      'discount', s.discount) THEN
      RAISE EXCEPTION 'sale %: its discount''s co-signature is a SALE_DISCOUNT this sale used, for its own values (BR-SAL-023)',
        s.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  FOR l IN SELECT line_no, product_id, quantity, list_price, unit_price, price_cosignature_id
             FROM public.sale_line WHERE tenant_id = p_tenant AND sale_id = p_sale ORDER BY line_no LOOP
    CONTINUE WHEN l.unit_price = l.list_price; -- sale_line_price_cosignature_ck keeps its proof null
    IF l.price_cosignature_id IS NULL THEN
      RAISE EXCEPTION 'sale % line %: a price off the list price names a co-signature (BR-SAL-023)', s.number, l.line_no
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO u FROM public.co_signature_use(p_tenant, l.price_cosignature_id);
    IF NOT FOUND OR u.purpose <> 'PRICE_OVERRIDE' OR u.used_document_type IS DISTINCT FROM 'SALE'
       OR u.used_document_id IS DISTINCT FROM s.id OR u.used_line IS DISTINCT FROM l.line_no
       OR u.requester_id <> s.created_by OR u.cosigner_id = s.created_by
       OR u.bound IS DISTINCT FROM jsonb_build_object('branchId', s.branch_id, 'customerId', s.customer_id, 'productId', l.product_id,
                                                      'quantity', l.quantity, 'listPrice', l.list_price, 'unitPrice', l.unit_price) THEN
      RAISE EXCEPTION 'sale % line %: its co-signature is a PRICE_OVERRIDE this sale used for the line, for its own values (BR-SAL-023)',
        s.number, l.line_no USING ERRCODE = 'check_violation';
    END IF;
  END LOOP;
END
$$;

CREATE FUNCTION sale_cosignature_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.sale_cosignatures_agree(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sale_cosignature_tg
  AFTER INSERT ON sale DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_cosignature_check();

GRANT INSERT (discount_kind, associate_rate_bp, discount_cosignature_id) ON sale TO bba_app;
GRANT INSERT (price_cosignature_id) ON sale_line TO bba_app;
GRANT EXECUTE ON FUNCTION sale_cosignatures_agree(uuid, uuid) TO bba_app;
