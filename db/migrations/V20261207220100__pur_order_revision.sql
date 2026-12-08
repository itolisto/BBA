-- The revision of an approved purchase order, slice 12c stage 4 (c-62 b, list approved by the user 2026-12-07). Owning module:
-- purchasing. Implements: BR-PUR-010 (revising an approved order), BR-PUR-002 as revised (the content of an approved order changes
-- only through an approved revision; no cancel while a revision is pending), BR-PUR-001 (a revision's steps by its revised total,
-- R3), BR-PUR-003 (its quote reference above Q5,000.00), BR-PUR-004 (no changed line below what posted invoices bill on it);
-- UC-PUR-009 (E6), UC-PUR-011..015.
--
-- 1. purchase_order.revision_no: the number of the revision its content is (0, the original).
-- 2. purchase_order_revision: one proposal to change an approved (or invoiced) order's lines after a rejected difference of one of
--    its invoices (invoice_id, DIFERENCIA_RECHAZADA when proposed). It holds its whole proposed content: the lines (below), their
--    total and count, the quote reference and the reason. Statuses PENDIENTE_REVISION, PENDIENTE_AUTORIZACION, APROBADA, RECHAZADA,
--    RETIRADA; the last three are terminal and every revision is kept. One pending revision per order (a partial unique index).
--    Its own PURCHASE_ORDER_REVISION round (ADR-0017, amendment 5) is named once, in the transaction that proposes it: the revision
--    is inserted with its lines and no round, the round opens (its count read from the revision's level), and the revision names
--    it; a deferred check refuses a pending revision with no round at commit.
-- 3. purchase_order_revision_line: the order's lines as proposed, numbered from 1; those up to the order's line count are its
--    existing lines with their kind, product, description, presentation and factor unchanged (only the quantity and the price may
--    differ), the rest are new lines. Written once with its revision (no standard columns: the revision carries them).
-- 4. purchase_order_revision_guard: the revision's insert and transitions, tied to its round as the order's guard ties the order's
--    (the submission's count and quote reference; L1 at authorisation; APROBADA with the round APPROVED; RECHAZADA with it
--    REJECTED; RETIRADA with it WITHDRAWN by the proposer). Its content never changes.
-- 5. purchase_order_revision_check (deferred, on both tables): a pending revision names its round; its lines are numbered 1 to
--    line_count and sum to its total; at its proposal they keep the order's lines and add to them; once APROBADA the order is its
--    content (purchase_order_revision_applied).
-- 6. purchase_order_guard replaced (live text: V20261207210400): the content of an approved or invoiced order changes only when
--    revision_no steps up to an APROBADA revision of it, to that revision's total, line count and quote reference; revision_no
--    never changes otherwise; an approved order is not cancelled while a revision of it is pending (UC-PUR-009 E6).
-- 7. purchase_order_line_guard replaced (live text: V20261123120100): a draft's lines as before; an approved or invoiced order's line
--    is inserted, or updated in its quantity and price only, to its applied revision's line, and never deleted; a changed quantity
--    is never below what its posted invoices bill on it (BR-PUR-010; a quantity the revision leaves alone may stay below it, billed
--    above by an authorised excess, BR-PUR-004).
-- 8. purchase_order_applied_tg (deferred, on purchase_order, AFTER UPDATE OF revision_no): the order is its revision's content, and
--    its status agrees with its posted invoices (purchase_order_billing_agrees; the billing trigger fires on a status change alone,
--    and a revision may change the lines without changing the status, or must change it).
-- 9. purchase_order_round_step_count replaced (live text: V20261207210000) and its trigger on approval_round widened to
--    PURCHASE_ORDER_REVISION: a revision's round opens only for a pending revision that names no round yet, with the count of its
--    revised total's level (R3: levels 1 and 2 one step, level 3 two).
-- 10. approval_round_withdrawn_check replaced (live text: V20261207220010) and its trigger recreated, its WHEN widened: a
--    revision's round is withdrawn only with the revision RETIRADA by its proposer, approved only with it APROBADA, rejected only
--    with it RECHAZADA. The SUPPLIER_INVOICE branch is unchanged.
-- 11. product_purchase_history_guard replaced (live text: V20261202100000): a product on a revision's line keeps its kind.
-- purchase_order_round_step_count's message now names the subject and prints the round's count before the wanted one.
--
-- Lock order (UseCase-PUR.md, "Revisions"): the proposal locks the order FOR NO KEY UPDATE, reads its rejected invoice unlocked (an
-- invoice's discard and comparison lock the invoice, then the order, so they wait for the proposal and then see it) and inserts the
-- revision; each action on a revision locks the revision, then (at the approval) the order, then the round.
--
-- Purchasing's two triggers on approval_round (approval_round_purchase_order_tg and approval_round_withdrawn_tg of
-- V20261207220010, both recreated here with a wider WHEN) add none (db/CLAUDE.md, "BBA addition"). Grants: the order's revision_no and its lines' quantity and price, the revision's columns as each use case writes
-- them. No new definer function. No row changes: every order's revision_no is 0.

-- ---- 1. the order's revision number --------------------------------------------------------------------------------------------

ALTER TABLE purchase_order ADD COLUMN revision_no integer NOT NULL DEFAULT 0
  CONSTRAINT purchase_order_revision_no_ck CHECK (revision_no >= 0);

-- ---- 2. and 3. the revision and its lines --------------------------------------------------------------------------------------

CREATE TABLE purchase_order_revision (
  id                uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  order_id          uuid        NOT NULL,
  revision_no       integer     NOT NULL CONSTRAINT purchase_order_revision_number_ck CHECK (revision_no >= 1),
  invoice_id        uuid        NOT NULL,
  reason            text        NOT NULL CONSTRAINT purchase_order_revision_reason_ck
                                  CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500),
  quote_reference   text        CONSTRAINT purchase_order_revision_quote_ck
                                  CHECK (btrim(quote_reference) = quote_reference AND char_length(quote_reference) BETWEEN 1 AND 60),
  status            text        NOT NULL DEFAULT 'PENDIENTE_REVISION' CONSTRAINT purchase_order_revision_status_ck
                                  CHECK (status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION', 'APROBADA', 'RECHAZADA', 'RETIRADA')),
  total             bigint      NOT NULL CONSTRAINT purchase_order_revision_total_ck CHECK (total BETWEEN 1 AND 50000000000000),
  line_count        smallint    NOT NULL CONSTRAINT purchase_order_revision_line_count_ck CHECK (line_count BETWEEN 1 AND 50),
  -- BR-PUR-001: the level of the revised total, as the order's.
  approval_level    smallint    NOT NULL GENERATED ALWAYS AS (
                                  CASE WHEN total <= 500000 THEN 1 WHEN total <= 2500000 THEN 2 ELSE 3 END) STORED,
  current_round_id  uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT purchase_order_revision_tenant_id_uq UNIQUE (tenant_id, id),
  -- An order's revisions in order (UC-PUR-002), the number's uniqueness, and the order foreign key's index.
  CONSTRAINT purchase_order_revision_number_uq UNIQUE (tenant_id, order_id, revision_no),
  CONSTRAINT purchase_order_revision_order_fk FOREIGN KEY (tenant_id, order_id) REFERENCES purchase_order (tenant_id, id),
  CONSTRAINT purchase_order_revision_invoice_fk FOREIGN KEY (tenant_id, invoice_id) REFERENCES supplier_invoice (tenant_id, id),
  CONSTRAINT purchase_order_revision_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id)
);

-- One pending revision per order (BR-PUR-010); also "has this order a pending revision" (UC-PUR-001's filter, UC-PUR-009 E6,
-- UC-PUR-010, UC-PAY-003 E20, UC-PAY-014 E4) as an index-only lookup, its number
-- included (`pendingRevisionOf`).
CREATE UNIQUE INDEX purchase_order_revision_pending_uq ON purchase_order_revision (tenant_id, order_id) INCLUDE (revision_no)
  WHERE status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION');
-- Foreign keys.
CREATE INDEX purchase_order_revision_invoice_idx ON purchase_order_revision (tenant_id, invoice_id);
CREATE INDEX purchase_order_revision_round_idx ON purchase_order_revision (tenant_id, current_round_id)
  WHERE current_round_id IS NOT NULL;

CREATE TABLE purchase_order_revision_line (
  tenant_id     uuid     NOT NULL REFERENCES tenant (id),
  revision_id   uuid     NOT NULL,
  line_no       smallint NOT NULL CONSTRAINT purchase_order_revision_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  kind          text     NOT NULL CONSTRAINT purchase_order_revision_line_kind_ck CHECK (kind IN ('INVENTARIO', 'ACTIVO_FIJO', 'GASTO')),
  product_id    uuid,
  description   text     CONSTRAINT purchase_order_revision_line_description_ck CHECK (
                           btrim(description) = description AND char_length(description) BETWEEN 1 AND 200),
  presentation  text     NOT NULL CONSTRAINT purchase_order_revision_line_presentation_ck
                           CHECK (presentation IN ('UNIDAD', 'DOCENA', 'CAJA', 'PAQUETE')),
  factor        integer  NOT NULL CONSTRAINT purchase_order_revision_line_factor_range_ck CHECK (factor BETWEEN 1 AND 100000),
  -- Base units in thousandths, a whole number of thousandths of a presentation; the price per presentation, IVA included, in cents.
  quantity      bigint   NOT NULL CONSTRAINT purchase_order_revision_line_quantity_ck CHECK (quantity BETWEEN 1 AND 1000000000),
  unit_price    bigint   NOT NULL CONSTRAINT purchase_order_revision_line_unit_price_ck CHECK (unit_price BETWEEN 1 AND 1000000000000),
  -- The order line's expression (V20261207210200).
  amount        bigint   NOT NULL GENERATED ALWAYS AS (round(quantity::numeric * unit_price / (1000::numeric * factor))::bigint) STORED,
  -- The presentations the line says (thousandths), as the order line's (V20261207210200).
  presentation_quantity  bigint NOT NULL GENERATED ALWAYS AS (quantity / factor) STORED,
  -- The order line's base quantity and price at the proposal, so the revision shows what it changes after the order has moved on;
  -- null for a new line (purchase_order_revision_check).
  quantity_before    bigint,
  unit_price_before  bigint,
  CONSTRAINT purchase_order_revision_line_before_ck CHECK ((quantity_before IS NULL) = (unit_price_before IS NULL)),
  CONSTRAINT purchase_order_revision_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  CONSTRAINT purchase_order_revision_line_product_ck CHECK ((kind = 'INVENTARIO') = (product_id IS NOT NULL)),
  CONSTRAINT purchase_order_revision_line_description_required_ck CHECK (kind = 'INVENTARIO' OR description IS NOT NULL),
  CONSTRAINT purchase_order_revision_line_unit_ck CHECK (presentation <> 'UNIDAD' OR factor = 1),
  CONSTRAINT purchase_order_revision_line_pack_kind_ck CHECK (kind = 'INVENTARIO' OR (presentation = 'UNIDAD' AND factor = 1)),
  CONSTRAINT purchase_order_revision_line_factor_ck CHECK (quantity % factor = 0),
  -- A revision's lines in order, the checks below, and the revision foreign key's index.
  PRIMARY KEY (tenant_id, revision_id, line_no),
  CONSTRAINT purchase_order_revision_line_revision_fk FOREIGN KEY (tenant_id, revision_id)
    REFERENCES purchase_order_revision (tenant_id, id),
  CONSTRAINT purchase_order_revision_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

-- The product foreign key.
CREATE INDEX purchase_order_revision_line_product_idx ON purchase_order_revision_line (tenant_id, product_id)
  WHERE product_id IS NOT NULL;

-- ---- 4. the revision's guard ---------------------------------------------------------------------------------------------------

CREATE FUNCTION purchase_order_revision_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o          record;
  r          record;
  last_no    integer;
  submitted  boolean;
  validated  boolean;
  other      boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- Proposed pending, with no round yet, by its creator, on an approved or invoiced order with a rejected difference of one of
    -- its invoices, numbered after the order's last revision (BR-PUR-010). The order is read shared: the proposal holds it.
    SELECT status INTO o FROM public.purchase_order WHERE tenant_id = NEW.tenant_id AND id = NEW.order_id FOR SHARE;
    SELECT max(revision_no) INTO last_no FROM public.purchase_order_revision
     WHERE tenant_id = NEW.tenant_id AND order_id = NEW.order_id;
    IF NEW.status <> 'PENDIENTE_REVISION' OR NEW.current_round_id IS NOT NULL OR NEW.version <> 1
       OR NEW.updated_by IS DISTINCT FROM NEW.created_by THEN
      RAISE EXCEPTION 'purchase_order_revision: proposed pending, with no round yet, by its creator' USING ERRCODE = 'check_violation';
    END IF;
    IF o.status IS DISTINCT FROM 'APROBADA' AND o.status IS DISTINCT FROM 'FACTURADA_PARCIAL' AND o.status IS DISTINCT FROM 'FACTURADA' THEN
      RAISE EXCEPTION 'purchase_order_revision: a % order is not revised (BR-PUR-010)', coalesce(o.status, 'missing')
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.supplier_invoice i
                    WHERE i.tenant_id = NEW.tenant_id AND i.id = NEW.invoice_id AND i.purchase_order_id = NEW.order_id
                      AND i.status = 'DIFERENCIA_RECHAZADA') THEN
      RAISE EXCEPTION 'purchase_order_revision: proposed for a rejected difference of an invoice of the order (BR-PUR-010)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.revision_no <> coalesce(last_no, 0) + 1 THEN
      RAISE EXCEPTION 'purchase_order_revision: the order''s next revision is number %', coalesce(last_no, 0) + 1
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'purchase_order_revision %: version goes up by one', OLD.revision_no USING ERRCODE = 'check_violation';
  END IF;
  -- approval_level is generated, so not yet computed here (null in NEW); it follows total, which this freezes.
  IF (to_jsonb(NEW) - ARRAY['status', 'current_round_id', 'approval_level', 'updated_at', 'updated_by', 'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'current_round_id', 'approval_level', 'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'purchase_order_revision %: its content never changes', OLD.revision_no USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.current_round_id IS DISTINCT FROM OLD.current_round_id
     AND NOT (OLD.current_round_id IS NULL AND OLD.status = 'PENDIENTE_REVISION' AND NEW.status = 'PENDIENTE_REVISION') THEN
    RAISE EXCEPTION 'purchase_order_revision %: the round is named once, at the submission', OLD.revision_no
      USING ERRCODE = 'check_violation';
  END IF;

  SELECT subject_type, subject_id, status, step_count INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'PURCHASE_ORDER_REVISION' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'purchase_order_revision %: the round is not this revision''s', OLD.revision_no USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.current_round_id IS NULL THEN
    -- The submission is the proposer's, so segregation bars the proposer from every later step (BR-APR-002).
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                      AND actor_id = OLD.created_by),
           EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
      INTO submitted, other;
    IF r.status IS DISTINCT FROM 'OPEN' OR NOT submitted OR other OR NEW.updated_by IS DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'purchase_order_revision %: submitted with an open round of its own, just submitted by its proposer',
        OLD.revision_no USING ERRCODE = 'check_violation';
    END IF;
    -- R3 (BR-PUR-001): one step up to 2 500 000 cents.
    IF r.step_count IS DISTINCT FROM (CASE WHEN NEW.total <= 2500000 THEN 1 ELSE 2 END) THEN
      RAISE EXCEPTION 'purchase_order_revision %: the round has % steps, not those of a total of % (BR-PUR-001)', OLD.revision_no,
        r.step_count, NEW.total USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PUR-003: above Q5,000.00 with its quote reference.
    IF NEW.total > 500000 AND NEW.quote_reference IS NULL THEN
      RAISE EXCEPTION 'purchase_order_revision %: a total of % is submitted with a quote reference (BR-PUR-003)', OLD.revision_no,
        NEW.total USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status IS DISTINCT FROM OLD.status THEN
      RAISE EXCEPTION 'purchase_order_revision %: submitted pending review', OLD.revision_no USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.status IS NOT DISTINCT FROM OLD.status THEN
    RETURN NEW;
  END IF;
  IF OLD.status = 'PENDIENTE_REVISION' AND NEW.status = 'PENDIENTE_AUTORIZACION' THEN
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'VALIDATE') INTO validated;
    IF r.status IS DISTINCT FROM 'OPEN' OR r.step_count IS DISTINCT FROM 2 OR NOT validated THEN
      RAISE EXCEPTION 'purchase_order_revision %: awaiting authorisation only after the review of a two-step round', OLD.revision_no
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'APROBADA' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' OR (OLD.status = 'PENDIENTE_REVISION' AND r.step_count IS DISTINCT FROM 1) THEN
      RAISE EXCEPTION 'purchase_order_revision %: APROBADA only with its round approved', OLD.revision_no
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'RECHAZADA' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'purchase_order_revision %: RECHAZADA only with its round rejected', OLD.revision_no
        USING ERRCODE = 'check_violation';
    END IF;
    -- L1 (BR-PUR-002, as for an order): at authorisation, the round's validator does not reject.
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND EXISTS (
         SELECT 1 FROM public.approval_step j
           JOIN public.approval_step v ON v.tenant_id = j.tenant_id AND v.round_id = j.round_id AND v.kind = 'VALIDATE'
          WHERE j.tenant_id = NEW.tenant_id AND j.round_id = NEW.current_round_id AND j.kind = 'REJECT'
            AND j.actor_id = v.actor_id) THEN
      RAISE EXCEPTION 'purchase_order_revision %: the round''s validator does not reject it at authorisation (BR-PUR-002)',
        OLD.revision_no USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'RETIRADA' THEN
    -- UC-PUR-015: withdrawn by its proposer, its round with it.
    IF r.status IS DISTINCT FROM 'WITHDRAWN' OR NEW.updated_by IS DISTINCT FROM OLD.created_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'WITHDRAW' AND actor_id = OLD.created_by) THEN
      RAISE EXCEPTION 'purchase_order_revision %: withdrawn by its proposer with its round (BR-PUR-010)', OLD.revision_no
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'purchase_order_revision %: % to % is not a transition of BR-PUR-010', OLD.revision_no, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER purchase_order_revision_guard_tg BEFORE INSERT OR UPDATE ON purchase_order_revision
  FOR EACH ROW EXECUTE FUNCTION purchase_order_revision_guard();
CREATE TRIGGER purchase_order_revision_no_delete_tg BEFORE DELETE ON purchase_order_revision
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER purchase_order_revision_no_truncate_tg BEFORE TRUNCATE ON purchase_order_revision
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- A revision's lines are inserted with it, before its round is named, and never changed or removed.
CREATE FUNCTION purchase_order_revision_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' AND EXISTS (SELECT 1 FROM public.purchase_order_revision
                                   WHERE tenant_id = NEW.tenant_id AND id = NEW.revision_id
                                     AND status = 'PENDIENTE_REVISION' AND current_round_id IS NULL) THEN
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'purchase_order_revision_line: written once with its revision, before its submission' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER purchase_order_revision_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON purchase_order_revision_line
  FOR EACH ROW EXECUTE FUNCTION purchase_order_revision_line_guard();
CREATE TRIGGER purchase_order_revision_line_no_truncate_tg BEFORE TRUNCATE ON purchase_order_revision_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 5. the checks at commit ---------------------------------------------------------------------------------------------------

-- The order [p_order] is the content of its revision number revision_no (APROBADA): its total, line count and quote reference,
-- and each line's kind, product, description, presentation, factor, quantity and price; and its status agrees with its posted
-- invoices (BR-PUR-004).
CREATE FUNCTION purchase_order_revision_applied(p_tenant uuid, p_order uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o  record;
  v  record;
BEGIN
  SELECT number, revision_no, total, line_count, quote_reference INTO o FROM public.purchase_order
   WHERE tenant_id = p_tenant AND id = p_order;
  IF o.revision_no = 0 THEN
    RETURN;
  END IF;
  SELECT id, status, total, line_count, quote_reference INTO v FROM public.purchase_order_revision
   WHERE tenant_id = p_tenant AND order_id = p_order AND revision_no = o.revision_no;
  IF v.status IS DISTINCT FROM 'APROBADA' OR v.total <> o.total OR v.line_count <> o.line_count
     OR v.quote_reference IS DISTINCT FROM o.quote_reference
     OR EXISTS (
          (SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price
             FROM public.purchase_order_line WHERE tenant_id = p_tenant AND order_id = p_order
           EXCEPT
           SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price
             FROM public.purchase_order_revision_line WHERE tenant_id = p_tenant AND revision_id = v.id)
          UNION ALL
          (SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price
             FROM public.purchase_order_revision_line WHERE tenant_id = p_tenant AND revision_id = v.id
           EXCEPT
           SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price
             FROM public.purchase_order_line WHERE tenant_id = p_tenant AND order_id = p_order)) THEN
    RAISE EXCEPTION 'purchase_order %: its content is not its approved revision %''s (BR-PUR-010)', o.number, o.revision_no
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.purchase_order_billing_agrees(p_tenant, p_order);
END
$$;

CREATE FUNCTION purchase_order_revision_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_id   uuid;
  v      record;
  n      integer;
  s      numeric;
  hi     integer;
BEGIN
  -- Each table's row has only its own key: the revision's id, or the line's revision.
  IF TG_TABLE_NAME = 'purchase_order_revision' THEN
    v_id := NEW.id;
  ELSE
    v_id := NEW.revision_id;
  END IF;
  SELECT id, order_id, revision_no, status, current_round_id, total, line_count INTO v FROM public.purchase_order_revision
   WHERE tenant_id = NEW.tenant_id AND id = v_id;
  IF v.status = 'PENDIENTE_REVISION' AND v.current_round_id IS NULL THEN
    RAISE EXCEPTION 'purchase_order_revision %: a pending revision names its round', v.revision_no USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    -- Its lines, numbered 1 to line_count, sum to its total (BR-PUR-006), and at its proposal they keep each of the order's lines
    -- with its kind, product, description, presentation and factor (BR-PUR-010: a revision never removes a line nor changes what
    -- it buys), with that line's quantity and price as they stood; a new line has none.
    SELECT count(*), sum(amount), max(line_no) INTO n, s, hi
      FROM public.purchase_order_revision_line WHERE tenant_id = NEW.tenant_id AND revision_id = v.id;
    IF n <> v.line_count OR hi IS DISTINCT FROM v.line_count::integer OR s IS DISTINCT FROM v.total::numeric THEN
      RAISE EXCEPTION 'purchase_order_revision %: total % and % lines, but the lines are % of % (BR-PUR-006)', v.revision_no, v.total,
        v.line_count, n, s USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.purchase_order_line ol
                 LEFT JOIN public.purchase_order_revision_line rl
                   ON rl.tenant_id = ol.tenant_id AND rl.revision_id = v.id AND rl.line_no = ol.line_no
                WHERE ol.tenant_id = NEW.tenant_id AND ol.order_id = v.order_id
                  AND (rl.line_no IS NULL
                       OR (rl.kind, rl.product_id, rl.description, rl.presentation, rl.factor, rl.quantity_before, rl.unit_price_before)
                          IS DISTINCT FROM (ol.kind, ol.product_id, ol.description, ol.presentation, ol.factor, ol.quantity, ol.unit_price)))
       OR EXISTS (SELECT 1 FROM public.purchase_order_revision_line rl
                   WHERE rl.tenant_id = NEW.tenant_id AND rl.revision_id = v.id AND rl.quantity_before IS NOT NULL
                     AND NOT EXISTS (SELECT 1 FROM public.purchase_order_line ol
                                      WHERE ol.tenant_id = rl.tenant_id AND ol.order_id = v.order_id AND ol.line_no = rl.line_no)) THEN
      RAISE EXCEPTION 'purchase_order_revision %: it keeps every line of the order and what each buys (BR-PUR-010)', v.revision_no
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF TG_TABLE_NAME = 'purchase_order_revision' AND NEW.status = 'APROBADA' AND OLD.status IS DISTINCT FROM 'APROBADA' THEN
    -- Approved and applied in one transaction: the order steps up to it.
    IF NOT EXISTS (SELECT 1 FROM public.purchase_order
                    WHERE tenant_id = NEW.tenant_id AND id = v.order_id AND revision_no = v.revision_no) THEN
      RAISE EXCEPTION 'purchase_order_revision %: approved and applied to its order together (BR-PUR-010)', v.revision_no
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.purchase_order_revision_applied(NEW.tenant_id, v.order_id);
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER purchase_order_revision_check_tg
  AFTER INSERT OR UPDATE ON purchase_order_revision DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION purchase_order_revision_check();
CREATE CONSTRAINT TRIGGER purchase_order_revision_line_check_tg
  AFTER INSERT ON purchase_order_revision_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION purchase_order_revision_check();

-- ---- 6. the order's guard ------------------------------------------------------------------------------------------------------

-- V20261207210400's definition; an approved or invoiced order takes its approved revision's content (BR-PUR-010), and is not
-- cancelled while a revision of it is pending; a new order is revision 0.
CREATE OR REPLACE FUNCTION purchase_order_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r          record;
  rv         record;
  frozen     text[];
  submitted  boolean;
  validated  boolean;
  other      boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.current_round_id IS NOT NULL OR NEW.revision_no <> 0 THEN
      RAISE EXCEPTION 'purchase_order %: a new order is a draft with no round', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.created_at <> OLD.created_at
     OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'purchase_order %: id, tenant, number and creation never change', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'purchase_order %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A draft is changed, submitted and cancelled by its creator only.
  IF OLD.status = 'BORRADOR' AND NEW.updated_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'purchase_order %: a draft is changed by its creator only (BR-PUR-002)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Once submitted, the content never changes: only the status, the round (at the submission), the cancellation and the
  -- standard columns. approval_level follows total. The one exception (BR-PUR-010, slice 12c stage 4): an approved or invoiced
  -- order takes the content of its APROBADA revision whose number revision_no steps up to, in that revision's transaction: its
  -- total, line count and quote reference here, its lines by purchase_order_line_guard, all of it proved at commit by
  -- purchase_order_revision_applied.
  IF NEW.revision_no IS DISTINCT FROM OLD.revision_no THEN
    SELECT total, line_count, quote_reference, status INTO rv FROM public.purchase_order_revision
     WHERE tenant_id = NEW.tenant_id AND order_id = NEW.id AND revision_no = NEW.revision_no;
    IF NEW.revision_no < OLD.revision_no OR OLD.status NOT IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA')
       OR rv.status IS DISTINCT FROM 'APROBADA' OR NEW.total <> rv.total OR NEW.line_count <> rv.line_count
       OR NEW.quote_reference IS DISTINCT FROM rv.quote_reference THEN
      RAISE EXCEPTION 'purchase_order %: its content changes only to its approved revision''s (BR-PUR-010)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    frozen := ARRAY['status', 'revision_no', 'total', 'line_count', 'quote_reference', 'approval_level', 'updated_at', 'updated_by',
                    'version'];
  ELSE
    frozen := ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'approval_level', 'updated_at',
                    'updated_by', 'version'];
  END IF;
  IF OLD.status <> 'BORRADOR' AND (to_jsonb(NEW) - frozen) IS DISTINCT FROM (to_jsonb(OLD) - frozen) THEN
    RAISE EXCEPTION 'purchase_order %: a submitted order''s content never changes (BR-PUR-002)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.current_round_id IS DISTINCT FROM OLD.current_round_id
     AND NOT (OLD.status = 'BORRADOR' AND NEW.status = 'PENDIENTE_REVISION') THEN
    RAISE EXCEPTION 'purchase_order %: the round is named once, at the submission', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF (OLD.cancel_reason, OLD.cancelled_at, OLD.cancelled_by) IS DISTINCT FROM (NEW.cancel_reason, NEW.cancelled_at, NEW.cancelled_by)
     AND NOT (OLD.status IN ('BORRADOR', 'APROBADA') AND NEW.status = 'CANCELADA') THEN
    RAISE EXCEPTION 'purchase_order %: the cancellation is set only by cancelling', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status IS NOT DISTINCT FROM OLD.status THEN
    RETURN NEW;
  END IF;

  -- No row (no round) leaves every field of r null, which the checks below refuse where a round is needed.
  SELECT subject_type, subject_id, status, step_count INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF NEW.current_round_id IS NOT NULL
     AND (r.subject_type IS DISTINCT FROM 'PURCHASE_ORDER' OR r.subject_id IS DISTINCT FROM NEW.id) THEN
    RAISE EXCEPTION 'purchase_order %: the round is not this order''s', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'PENDIENTE_REVISION' THEN
    -- The submission is the creator's (BR-PUR-002), so segregation bars the creator from every later step.
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                      AND actor_id = OLD.created_by),
           EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
      INTO submitted, other;
    IF r.status IS DISTINCT FROM 'OPEN' OR NOT submitted OR other THEN
      RAISE EXCEPTION 'purchase_order %: submitted with an open round of its own, just submitted', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- The submitting statement may still change the total (the freeze starts after it), so the round's count is compared with
    -- the total the order is frozen at (BR-PUR-001; db-reviewer 2026-11-23, B1). R3: one step up to 2 500 000 cents.
    IF r.step_count IS DISTINCT FROM (CASE WHEN NEW.total <= 2500000 THEN 1 ELSE 2 END) THEN
      RAISE EXCEPTION 'purchase_order %: the round has % steps, not those of a total of % (BR-PUR-001)', OLD.number, r.step_count,
        NEW.total USING ERRCODE = 'check_violation';
    END IF;
    -- L2 (BR-PUR-003): above Q5,000.00 an order is submitted with its quote reference.
    IF NEW.total > 500000 AND NEW.quote_reference IS NULL THEN
      RAISE EXCEPTION 'purchase_order %: a total of % is submitted with a quote reference (BR-PUR-003)', OLD.number, NEW.total
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_REVISION' AND NEW.status = 'PENDIENTE_AUTORIZACION' THEN
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'VALIDATE') INTO validated;
    IF r.status IS DISTINCT FROM 'OPEN' OR r.step_count IS DISTINCT FROM 2 OR NOT validated THEN
      RAISE EXCEPTION 'purchase_order %: awaiting authorisation only after the review of a two-step round', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'APROBADA' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' OR (OLD.status = 'PENDIENTE_REVISION' AND r.step_count IS DISTINCT FROM 1) THEN
      RAISE EXCEPTION 'purchase_order %: APROBADA only with its round approved', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'RECHAZADA' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'purchase_order %: RECHAZADA only with its round rejected', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- L1 (BR-PUR-002): at authorisation, the round's validator does not reject.
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND EXISTS (
         SELECT 1 FROM public.approval_step j
           JOIN public.approval_step v ON v.tenant_id = j.tenant_id AND v.round_id = j.round_id AND v.kind = 'VALIDATE'
          WHERE j.tenant_id = NEW.tenant_id AND j.round_id = NEW.current_round_id AND j.kind = 'REJECT'
            AND j.actor_id = v.actor_id) THEN
      RAISE EXCEPTION 'purchase_order %: the round''s validator does not reject it at authorisation (BR-PUR-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA') AND NEW.status IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA') THEN
    NULL; -- the invoices bill it (BR-PUR-004): purchase_order_billing_tg checks the status against them at commit.
  ELSIF OLD.status IN ('BORRADOR', 'APROBADA') AND NEW.status = 'CANCELADA' THEN
    -- The cancellation's columns: purchase_order_cancelled_ck. An approved order only with nothing invoiced and no invoice waiting
    -- (BR-PUR-002 as revised 2026-12-07).
    IF OLD.status = 'APROBADA' AND EXISTS (
         SELECT 1 FROM public.supplier_invoice i
          WHERE i.tenant_id = NEW.tenant_id AND i.purchase_order_id = NEW.id
            AND i.status IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')) THEN
      RAISE EXCEPTION 'purchase_order %: an order with a live or waiting invoice is not cancelled (BR-PUR-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PUR-010: nor while a revision of it is pending.
    IF EXISTS (SELECT 1 FROM public.purchase_order_revision v
                WHERE v.tenant_id = NEW.tenant_id AND v.order_id = NEW.id AND v.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION')) THEN
      RAISE EXCEPTION 'purchase_order %: an order with a pending revision is not cancelled (BR-PUR-010)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'purchase_order %: % to % is not a transition of BR-PUR-002', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- 7. the order's lines ------------------------------------------------------------------------------------------------------

-- V20261123120100's definition for a draft; an approved or invoiced order's lines follow its applied revision (BR-PUR-010). The
-- order is read FOR SHARE, as before: a submission (which updates it) waits for this transaction, or this one waits for it.
CREATE OR REPLACE FUNCTION purchase_order_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o       record;
  x       record;
  posted  numeric;
BEGIN
  SELECT status, revision_no INTO o FROM public.purchase_order
   WHERE tenant_id = CASE TG_OP WHEN 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END
     AND id = CASE TG_OP WHEN 'DELETE' THEN OLD.order_id ELSE NEW.order_id END
   FOR SHARE;
  IF o.status = 'BORRADOR' THEN
    IF TG_OP = 'UPDATE' THEN
      RAISE EXCEPTION 'purchase_order_line: a line is never changed; the lines are replaced' USING ERRCODE = 'check_violation';
    END IF;
    RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
  END IF;
  IF TG_OP = 'DELETE' OR o.status IS DISTINCT FROM 'APROBADA' AND o.status IS DISTINCT FROM 'FACTURADA_PARCIAL'
     AND o.status IS DISTINCT FROM 'FACTURADA' THEN
    RAISE EXCEPTION 'purchase_order_line: the lines of a % order never change (BR-PUR-002)', coalesce(o.status, 'missing')
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PUR-010: the line of the approved revision the order now is, as it stands there.
  SELECT rl.kind, rl.product_id, rl.description, rl.presentation, rl.factor, rl.quantity, rl.unit_price INTO x
    FROM public.purchase_order_revision rv
    JOIN public.purchase_order_revision_line rl ON rl.tenant_id = rv.tenant_id AND rl.revision_id = rv.id AND rl.line_no = NEW.line_no
   WHERE rv.tenant_id = NEW.tenant_id AND rv.order_id = NEW.order_id AND rv.revision_no = o.revision_no AND rv.status = 'APROBADA';
  IF NOT FOUND OR (NEW.kind, NEW.product_id, NEW.description, NEW.presentation, NEW.factor, NEW.quantity, NEW.unit_price)
                  IS DISTINCT FROM (x.kind, x.product_id, x.description, x.presentation, x.factor, x.quantity, x.unit_price) THEN
    RAISE EXCEPTION 'purchase_order_line %: an approved order''s line changes only to its approved revision''s (BR-PUR-010)', NEW.line_no
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'UPDATE' THEN
    IF (to_jsonb(NEW) - ARRAY['quantity', 'unit_price', 'amount', 'presentation_quantity'])
       IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['quantity', 'unit_price', 'amount', 'presentation_quantity']) THEN
      RAISE EXCEPTION 'purchase_order_line %: a revision changes a line''s quantity and price only (BR-PUR-010)', NEW.line_no
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.quantity <> OLD.quantity THEN
      SELECT coalesce(sum(l.quantity), 0) INTO posted
        FROM public.supplier_invoice_line l
        JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id AND i.status = 'CONTABILIZADA'
       WHERE l.tenant_id = NEW.tenant_id AND l.purchase_order_id = NEW.order_id AND l.order_line_no = NEW.line_no;
      IF NEW.quantity < posted THEN
        RAISE EXCEPTION 'purchase_order_line %: % is below the % its posted invoices bill (BR-PUR-010)', NEW.line_no, NEW.quantity, posted
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- ---- 8. the order steps up to its revision -------------------------------------------------------------------------------------

CREATE FUNCTION purchase_order_applied_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.revision_no IS DISTINCT FROM OLD.revision_no THEN
    PERFORM public.purchase_order_revision_applied(NEW.tenant_id, NEW.id);
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER purchase_order_applied_tg
  AFTER UPDATE OF revision_no ON purchase_order DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION purchase_order_applied_check();

-- ---- 9. the round's step count -------------------------------------------------------------------------------------------------

-- V20261207210000's definition for an order's round; a revision's round opens for a pending revision that names no round yet, with
-- the count of its revised total's level (R3). The subject is read FOR SHARE, so its total cannot change while the round opens.
CREATE OR REPLACE FUNCTION purchase_order_round_step_count() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o_status text;
  o_level  smallint;
  o_round  uuid;
  wanted   smallint;
BEGIN
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' THEN
    SELECT status, approval_level, current_round_id INTO o_status, o_level, o_round FROM public.purchase_order_revision
     WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id
     FOR SHARE;
    IF o_status IS DISTINCT FROM 'PENDIENTE_REVISION' OR o_round IS NOT NULL THEN
      RAISE EXCEPTION 'approval_round: a purchase order revision''s round opens once, for its proposal (BR-PUR-010)'
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    SELECT status, approval_level INTO o_status, o_level FROM public.purchase_order
     WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id
     FOR SHARE;
    IF o_status IS DISTINCT FROM 'BORRADOR' THEN
      RAISE EXCEPTION 'approval_round: a purchase order''s round opens for a draft order (BR-PUR-002), not %', coalesce(o_status, 'missing')
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  -- R3: one step up to Q25,000.00 (levels 1 and 2), two above (level 3).
  wanted := CASE WHEN o_level <= 2 THEN 1 ELSE 2 END;
  IF NEW.step_count IS NOT NULL AND NEW.step_count <> wanted THEN
    RAISE EXCEPTION 'approval_round: a level-% %''s round has % steps, not % (BR-PUR-001)', o_level, lower(NEW.subject_type), NEW.step_count,
      wanted USING ERRCODE = 'check_violation';
  END IF;
  NEW.step_count := wanted;
  RETURN NEW;
END
$$;

DROP TRIGGER approval_round_purchase_order_tg ON approval_round;
CREATE TRIGGER approval_round_purchase_order_tg BEFORE INSERT ON approval_round
  FOR EACH ROW WHEN (NEW.subject_type IN ('PURCHASE_ORDER', 'PURCHASE_ORDER_REVISION'))
  EXECUTE FUNCTION purchase_order_round_step_count();

-- ---- 10. a closed round's subject ----------------------------------------------------------------------------------------------

-- V20261207220010's definition, the SUPPLIER_INVOICE branch unchanged (it runs for a WITHDRAWN round only, as before). A
-- PURCHASE_ORDER_REVISION round closes only with its revision (UC-PUR-012..015; db-reviewer W2 of stage 4b): WITHDRAWN with the
-- revision RETIRADA by its proposer (the WITHDRAW step's actor is its creator), APPROVED with it APROBADA, REJECTED with it
-- RECHAZADA, the revision naming the round. The revision's guard checks the converse; so a revision is never left pending with a
-- closed round. The trigger is recreated with its WHEN widened to the three closing statuses; the name stays.
CREATE OR REPLACE FUNCTION approval_round_withdrawn_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  withdrawer uuid;
BEGIN
  SELECT actor_id INTO withdrawer FROM public.approval_step
   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.id AND kind = 'WITHDRAW';
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NEW.status IN ('APPROVED', 'REJECTED') AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order_revision
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id
          AND status = CASE NEW.status WHEN 'APPROVED' THEN 'APROBADA' ELSE 'RECHAZADA' END) THEN
    RAISE EXCEPTION 'approval_round %: a purchase order revision''s round is % only with it (BR-PUR-010)', NEW.id, lower(NEW.status)
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status <> 'WITHDRAWN' THEN
    RETURN NULL;
  END IF;
  IF NEW.subject_type = 'SUPPLIER_INVOICE' AND NOT EXISTS (
       SELECT 1 FROM public.supplier_invoice
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id AND status = 'DESCARTADA'
          AND discarded_by = withdrawer) THEN
    RAISE EXCEPTION 'approval_round %: a supplier invoice''s round is withdrawn only by its discard (BR-PAY-023)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order_revision
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id AND status = 'RETIRADA'
          AND created_by = withdrawer) THEN
    RAISE EXCEPTION 'approval_round %: a purchase order revision''s round is withdrawn only by its proposer, with it (BR-PUR-010)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

DROP TRIGGER approval_round_withdrawn_tg ON approval_round;
CREATE CONSTRAINT TRIGGER approval_round_withdrawn_tg AFTER UPDATE OF status ON approval_round
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
  WHEN (NEW.status = 'WITHDRAWN' OR (NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NEW.status IN ('APPROVED', 'REJECTED')))
  EXECUTE FUNCTION approval_round_withdrawn_check();

-- ---- 11. a product on a revision keeps its kind --------------------------------------------------------------------------------

-- V20261202100000's definition (the only one), with a third probe: a product named on a revision's line (any status, as an order
-- line counts whatever its order's status) has purchase history, so its kind stays (BR-INV-010; db-reviewer W1 of stage 4b): a
-- pending revision's new line is applied as an order line of that product. The probe uses
-- purchase_order_revision_line_product_idx. The application's twin is PurchaseProductHistory.
CREATE OR REPLACE FUNCTION product_purchase_history_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM 1 FROM public.product p WHERE p.tenant_id = OLD.tenant_id AND p.id = OLD.id FOR UPDATE;
  IF EXISTS (SELECT 1 FROM public.purchase_order_line l WHERE l.tenant_id = OLD.tenant_id AND l.product_id = OLD.id)
     OR EXISTS (SELECT 1 FROM public.purchase_order_revision_line l WHERE l.tenant_id = OLD.tenant_id AND l.product_id = OLD.id)
     OR EXISTS (SELECT 1 FROM public.supplier_invoice_line l WHERE l.tenant_id = OLD.tenant_id AND l.product_id = OLD.id) THEN
    RAISE EXCEPTION 'product %: a product with purchase lines keeps its kind (BR-INV-010)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- isolation and grants ------------------------------------------------------------------------------------------------------

ALTER TABLE purchase_order_revision ENABLE ROW LEVEL SECURITY;
ALTER TABLE purchase_order_revision FORCE ROW LEVEL SECURITY;
CREATE POLICY purchase_order_revision_isolation ON purchase_order_revision
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE purchase_order_revision_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE purchase_order_revision_line FORCE ROW LEVEL SECURITY;
CREATE POLICY purchase_order_revision_line_isolation ON purchase_order_revision_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PUR-011 inserts a revision and its lines and names its round; UC-PUR-012..015 its status; UC-PUR-013 applies it to the order
-- (revision_no, total, line_count, quote_reference, its lines' quantity and price, its new lines).
GRANT SELECT ON purchase_order_revision, purchase_order_revision_line TO bba_app;
GRANT INSERT (id, tenant_id, order_id, revision_no, invoice_id, reason, quote_reference, total, line_count, created_at, created_by,
  updated_at, updated_by) ON purchase_order_revision TO bba_app;
GRANT UPDATE (status, current_round_id, updated_at, updated_by, version) ON purchase_order_revision TO bba_app;
GRANT INSERT (tenant_id, revision_id, line_no, kind, product_id, description, presentation, factor, quantity, unit_price,
  quantity_before, unit_price_before) ON purchase_order_revision_line TO bba_app;
GRANT UPDATE (revision_no) ON purchase_order TO bba_app;
GRANT UPDATE (quantity, unit_price) ON purchase_order_line TO bba_app;
GRANT EXECUTE ON FUNCTION purchase_order_revision_applied(uuid, uuid) TO bba_app;
