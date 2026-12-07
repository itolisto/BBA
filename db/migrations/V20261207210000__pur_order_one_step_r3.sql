-- R3: a purchase order is approved in one step up to Q25,000.00 and in two above (review 4i, c-32 c; ADR-0017, amendment 5 of
-- 2026-12-07, which replaces amendment 2's mapping). Owning module: purchasing. Implements: BR-PUR-001 (as revised 2026-12-07),
-- BR-APR-001 (the counts); UC-PUR-005 (the round's count), UC-PUR-006..008 (the step the count leaves).
--
-- Two functions are replaced with CREATE OR REPLACE, which keeps their triggers (db/CLAUDE.md, "Migrations"); no table, check,
-- grant or approval migration changes: approval_round_step_count_ck already allows {1, 2} for PURCHASE_ORDER.
-- - purchase_order_round_step_count (V20261123120100, on approval_round, BEFORE INSERT, PURCHASE_ORDER rounds): the count from the
--   order's stored level is now 1 for levels 1 and 2 and 2 for level 3 (was 1 for level 1, 2 for levels 2 and 3).
-- - purchase_order_guard (last defined in V20261123140200): at the submission the round's count is compared with the total the
--   order is frozen at by the same mapping (a total up to 2 500 000 cents takes one step). Nothing else changes; in particular the
--   quote reference above 500 000 cents (BR-PUR-003, Confirmed) is untouched.
--
-- A round already open keeps its stored count (approval_round_guard never lets step_count change): a level-2 order submitted before
-- this migration with two steps is still validated, then authorised, and the guard's later transitions read the round's own count,
-- never the level, so they accept both. The submission check runs only on BORRADOR -> PENDIENTE_REVISION, so no stored order is
-- re-checked. TC-PUR-005-09 proves it on a scratch database migrated to the version before this one.

-- The definition of V20261123120100 with R3's mapping (BR-PUR-001 as revised 2026-12-07).
CREATE OR REPLACE FUNCTION purchase_order_round_step_count() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o_status text;
  o_level  smallint;
  wanted   smallint;
BEGIN
  SELECT status, approval_level INTO o_status, o_level FROM public.purchase_order
   WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id
   FOR SHARE;
  IF o_status IS DISTINCT FROM 'BORRADOR' THEN
    RAISE EXCEPTION 'approval_round: a purchase order''s round opens for a draft order (BR-PUR-002), not %', coalesce(o_status, 'missing')
      USING ERRCODE = 'check_violation';
  END IF;
  -- R3: one step up to Q25,000.00 (levels 1 and 2), two above (level 3).
  wanted := CASE WHEN o_level <= 2 THEN 1 ELSE 2 END;
  IF NEW.step_count IS NOT NULL AND NEW.step_count <> wanted THEN
    RAISE EXCEPTION 'approval_round: a level-% purchase order''s round has % steps, not % (BR-PUR-001)', o_level, wanted, NEW.step_count
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.step_count := wanted;
  RETURN NEW;
END
$$;

-- The definition of V20261123140200 with R3's mapping at the submission (BR-PUR-001 as revised 2026-12-07). Redefined in a
-- versioned migration because a trigger depends on it (db/CLAUDE.md, "Migrations").
CREATE OR REPLACE FUNCTION purchase_order_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r          record;
  submitted  boolean;
  validated  boolean;
  other      boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.current_round_id IS NOT NULL THEN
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
  -- standard columns. approval_level follows total, which is frozen.
  IF OLD.status <> 'BORRADOR'
     AND (to_jsonb(NEW) - ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'approval_level',
                                'updated_at', 'updated_by', 'version'])
         IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by',
                                                 'approval_level', 'updated_at', 'updated_by', 'version']) THEN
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
    -- The cancellation's columns: purchase_order_cancelled_ck. An approved order only with nothing invoiced (BR-PUR-002).
    IF OLD.status = 'APROBADA' AND EXISTS (
         SELECT 1 FROM public.supplier_invoice_line l
           JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id AND i.status = 'CONTABILIZADA'
          WHERE l.tenant_id = NEW.tenant_id AND l.purchase_order_id = NEW.id) THEN
      RAISE EXCEPTION 'purchase_order %: an order with a live invoice is not cancelled (BR-PUR-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'purchase_order %: % to % is not a transition of BR-PUR-002', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
