-- The sale of a fixed asset, the link between the sale and its movement, and the cancellation of an unused authorisation (slice 19c
-- stage 2). Owning module: assets. Implements: BR-AST-017 (the sale: a sale's line, its movement and its entry agree), UC-AST-016 (an
-- approved authorisation nobody used is cancelled by another holder of fixed_asset.move, with a reason; the user's decision of
-- 2026-12-09), UC-SAL-003 and UC-SAL-004 as revised (the sale's side, V20261209004200__sal_sale_fixed_asset_line). After
-- V20261209004100__ast_fixed_asset_sale (whose fixed_asset_movement_guard and fixed_asset_sale_agrees are restated here from their live
-- text; no later migration rewrote them) and V20261209004200 (the line's kind and the sale's flag, which these checks read).
--
-- 1. fixed_asset_movement gains the status CANCELADO, for a VENTA only: an APROBADO authorisation cancelled before any sale used it,
--    with void_reason, voided_by and voided_at (the columns of the void, as ANULADO's; ANULADO stays the void of an applied one) and
--    nothing of a sale, no amounts and no entry. Its decision's fields stay (decided_ck, sale_ck widened), and its authorized_until
--    stays too. It no longer counts as a movement waiting (BR-AST-016 counts an APROBADO one in force), so the asset is free.
-- 2. fixed_asset_movement_guard is replaced (CREATE OR REPLACE): APROBADO to CANCELADO once, only for a VENTA, only the cancellation's
--    own columns, never by the requester. Everything else is as it was.
-- 3. The sale's foreign key and agreement: fixed_asset_movement_sale_fk (tenant_id, sale_id, sale_line_no) to sale_line; the
--    movement's agreement (fixed_asset_sale_agrees, replaced) also proves the line sells this asset at no less than the authorised
--    price, the sale is an asset sale of the movement's number and date, EMITIDA while the movement is APLICADO and ANULADA once it is
--    ANULADO, dated no later than the day it was issued (its stock_date) and issued no later than the authorisation's last day: a sale
--    cannot be back-dated across an authorisation's lapse, and the line's snapshot of the asset's code is the asset's code. The
--    sale's side, fixed_asset_sale_lines_agree: every ACTIVO_FIJO line of a sale has exactly one movement of its asset, APLICADO while
--    the sale is EMITIDA and ANULADO once it is ANULADA (that an asset sale has no other lines is sales' own sale_lines_agree);
--    called at commit by one deferred trigger on the sale (insert and status; a line cannot be added later, sale_lines_agree counts
--    them). The trigger is on sales' table, the document pattern of db/CLAUDE.md with the roles turned (assets is the upper module
--    here); the movement's foreign key to the sale's line and the sale line's to the asset are the other two ties between the modules.
--
-- Reads the sale, its lines and the movement by primary key or its prefix. No definer function. Nothing to back-fill: no sale of an
-- asset exists. The checks are added NOT VALID and validated.

ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_status_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_status_ck
  CHECK (status IN ('PENDIENTE', 'APROBADO', 'RECHAZADO', 'ANULADO', 'APLICADO', 'CANCELADO')) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_status_ck;

ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_decided_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_decided_ck CHECK (
  (status = 'PENDIENTE' AND decided_by IS NULL AND decided_at IS NULL AND reject_reason IS NULL AND effective_date IS NULL)
  OR (status IN ('APROBADO', 'ANULADO', 'APLICADO', 'CANCELADO') AND decided_by IS NOT NULL AND decided_at IS NOT NULL
      AND reject_reason IS NULL AND effective_date IS NOT NULL)
  OR (status = 'RECHAZADO' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NOT NULL
      AND effective_date IS NULL)) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_decided_ck;

ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_void_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_void_ck CHECK (
  (status IN ('ANULADO', 'CANCELADO')) = (void_reason IS NOT NULL)
  AND (void_reason IS NULL) = (voided_at IS NULL)
  AND (void_reason IS NULL) = (voided_by IS NULL)
  AND (status <> 'ANULADO' OR kind IN ('BAJA', 'VENTA'))
  AND (status <> 'CANCELADO' OR kind = 'VENTA')) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_void_ck;

ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_sale_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_sale_ck CHECK (
  (kind = 'VENTA' AND price IS NOT NULL
   AND to_branch_id IS NULL AND to_cost_center_id IS NULL AND to_custodian IS NULL
   AND (authorized_until IS NOT NULL) = (status IN ('APROBADO', 'APLICADO', 'ANULADO', 'CANCELADO'))
   AND (authorized_until IS NULL OR authorized_until >= effective_date)
   AND (sale_id IS NOT NULL) = (status IN ('APLICADO', 'ANULADO'))
   AND (sale_line_no IS NOT NULL) = (sale_id IS NOT NULL)
   AND (sale_number IS NOT NULL) = (sale_id IS NOT NULL)
   AND (sale_date IS NOT NULL) = (sale_id IS NOT NULL)
   AND (sale_date IS NULL OR (sale_date >= effective_date AND sale_date <= authorized_until)))
  OR (kind <> 'VENTA' AND price IS NULL AND authorized_until IS NULL AND sale_id IS NULL AND sale_line_no IS NULL
      AND sale_number IS NULL AND sale_date IS NULL)) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_sale_ck;

-- 3: the foreign key to the sale's line, checked at commit (the sale's own transaction writes the lines, then applies the movement).
-- The unique (tenant_id, sale_id, sale_line_no) of V20261209004100 is its index.
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_sale_fk
  FOREIGN KEY (tenant_id, sale_id, sale_line_no) REFERENCES sale_line (tenant_id, sale_id, line_no) DEFERRABLE INITIALLY DEFERRED;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fixed_asset_movement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
  round_status text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.created_by <> NEW.requested_by THEN
      RAISE EXCEPTION 'fixed_asset_movement %: a movement is inserted PENDIENTE at version 1 by its requester', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT f.status, f.branch_id, f.cost_center_id, f.custodian INTO a
      FROM public.fixed_asset f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.asset_id FOR SHARE;
    IF NOT FOUND OR a.status <> 'ACTIVO' THEN
      RAISE EXCEPTION 'fixed_asset_movement %: only an ACTIVO asset moves (BR-AST-016)', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.from_branch_id <> a.branch_id OR NEW.from_cost_center_id <> a.cost_center_id
       OR NEW.from_custodian IS DISTINCT FROM a.custodian THEN
      RAISE EXCEPTION 'fixed_asset_movement %: its origin is where the asset is, with its custodian (BR-AST-014)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'TRASLADO' AND (
         NOT EXISTS (SELECT 1 FROM public.branch b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.to_branch_id AND b.active)
         OR NOT EXISTS (SELECT 1 FROM public.cost_center c
                         WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.to_cost_center_id AND c.active)) THEN
      RAISE EXCEPTION 'fixed_asset_movement %: a transfer goes to an active branch and cost centre (BR-AST-014)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-AST-015: the day a write-off occurred is not after the business date of its request.
    IF NEW.kind = 'BAJA' AND NEW.occurred_on > (NEW.requested_at AT TIME ZONE 'America/Guatemala')::date THEN
      RAISE EXCEPTION 'fixed_asset_movement %: a write-off occurred on or before its request (BR-AST-015)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-AST-016, BR-AST-017: an authorisation of a sale in force on the request's business date counts as a movement waiting (the
    -- asset is locked FOR SHARE above, and the application's request holds it FOR NO KEY UPDATE).
    IF EXISTS (SELECT 1 FROM public.fixed_asset_movement x
                WHERE x.tenant_id = NEW.tenant_id AND x.asset_id = NEW.asset_id AND x.kind = 'VENTA' AND x.status = 'APROBADO'
                  AND x.authorized_until >= (NEW.requested_at AT TIME ZONE 'America/Guatemala')::date) THEN
      RAISE EXCEPTION 'fixed_asset_movement %: an authorisation of a sale in force counts as a movement waiting (BR-AST-016, BR-AST-017)',
        NEW.code USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO round_status FROM public.approval_round
     WHERE id = NEW.round_id AND tenant_id = NEW.tenant_id AND subject_type = 'FIXED_ASSET_MOVEMENT' AND subject_id = NEW.id;
    IF round_status IS DISTINCT FROM 'OPEN' OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'SUBMIT' AND actor_id = NEW.requested_by) THEN
      RAISE EXCEPTION 'fixed_asset_movement %: a movement has its own open FIXED_ASSET_MOVEMENT round, submitted by its requester (BR-AST-016)',
        NEW.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code OR NEW.asset_id <> OLD.asset_id
     OR NEW.kind <> OLD.kind OR NEW.reason <> OLD.reason OR NEW.round_id <> OLD.round_id
     OR NEW.requested_by <> OLD.requested_by OR NEW.requested_at <> OLD.requested_at
     OR NEW.from_branch_id <> OLD.from_branch_id OR NEW.from_cost_center_id <> OLD.from_cost_center_id
     OR NEW.from_custodian IS DISTINCT FROM OLD.from_custodian
     OR NEW.to_branch_id IS DISTINCT FROM OLD.to_branch_id OR NEW.to_cost_center_id IS DISTINCT FROM OLD.to_cost_center_id
     OR NEW.to_custodian IS DISTINCT FROM OLD.to_custodian
     OR NEW.cause IS DISTINCT FROM OLD.cause OR NEW.occurred_on IS DISTINCT FROM OLD.occurred_on
     OR NEW.evidence_reference IS DISTINCT FROM OLD.evidence_reference
     OR NEW.price IS DISTINCT FROM OLD.price
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'fixed_asset_movement %: only the decision of a movement changes', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'fixed_asset_movement %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  -- UC-AST-015: an approved write-off is voided once, with its reason, who and when, and nothing else; never by its requester.
  IF OLD.status = 'APROBADO' AND NEW.status = 'ANULADO' THEN
    IF OLD.kind <> 'BAJA'
       OR (to_jsonb(NEW) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'])
          IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version']) THEN
      RAISE EXCEPTION 'fixed_asset_movement %: only an approved write-off is voided, and its void changes nothing else (BR-AST-015)',
        OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.voided_by = NEW.requested_by THEN
      RAISE EXCEPTION 'fixed_asset_movement %: its requester does not void it (BR-APR-007)', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- UC-AST-016: an approved sale authorisation nobody used is cancelled once, with its reason, who and when, and nothing else;
  -- never by its requester (BR-APR-007's segregation, the user's decision of 2026-12-09).
  IF OLD.status = 'APROBADO' AND NEW.status = 'CANCELADO' THEN
    IF OLD.kind <> 'VENTA'
       OR (to_jsonb(NEW) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'])
          IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version']) THEN
      RAISE EXCEPTION 'fixed_asset_movement %: only an approved sale authorisation is cancelled, and its cancellation changes nothing else (BR-AST-017)',
        OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.voided_by = NEW.requested_by THEN
      RAISE EXCEPTION 'fixed_asset_movement %: its requester does not cancel it (BR-APR-007, BR-AST-017)', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-AST-017: an authorisation in force is applied once, by the sale that uses it, on a date it is in force for; the amounts, the
  -- entry and the sale's fields are set with it and nothing else changes.
  IF OLD.status = 'APROBADO' AND NEW.status = 'APLICADO' THEN
    IF OLD.kind <> 'VENTA'
       OR (to_jsonb(NEW) - ARRAY['status', 'sale_id', 'sale_line_no', 'sale_number', 'sale_date', 'cost', 'accumulated', 'book_value',
                                  'entry_id', 'updated_at', 'updated_by', 'version'])
          IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'sale_id', 'sale_line_no', 'sale_number', 'sale_date', 'cost', 'accumulated',
                                                   'book_value', 'entry_id', 'updated_at', 'updated_by', 'version']) THEN
      RAISE EXCEPTION 'fixed_asset_movement %: an authorisation of a sale is applied with the sale''s fields and nothing else (BR-AST-017)',
        OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.sale_date < OLD.effective_date OR NEW.sale_date > OLD.authorized_until THEN
      RAISE EXCEPTION 'fixed_asset_movement %: the sale''s date is within the authorisation''s days (BR-AST-017)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-AST-017: an applied sale authorisation turns ANULADO once, when its sale is voided, with the void's reason, who and when.
  IF OLD.status = 'APLICADO' AND NEW.status = 'ANULADO' THEN
    IF OLD.kind <> 'VENTA'
       OR (to_jsonb(NEW) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'])
          IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version']) THEN
      RAISE EXCEPTION 'fixed_asset_movement %: only an applied sale authorisation is voided, and its void changes nothing else (BR-AST-017)',
        OLD.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'PENDIENTE' OR NEW.status NOT IN ('APROBADO', 'RECHAZADO') THEN
    RAISE EXCEPTION 'fixed_asset_movement %: a pending movement is decided once (BR-AST-016)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.decided_by = NEW.requested_by THEN
    RAISE EXCEPTION 'fixed_asset_movement %: its requester does not decide it (BR-APR-002)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  SELECT status INTO round_status FROM public.approval_round WHERE id = NEW.round_id AND tenant_id = NEW.tenant_id;
  IF (NEW.status = 'APROBADO' AND round_status IS DISTINCT FROM 'APPROVED')
     OR (NEW.status = 'RECHAZADO' AND round_status IS DISTINCT FROM 'REJECTED')
     OR NOT EXISTS (
       SELECT 1 FROM public.approval_step
        WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND actor_id = NEW.decided_by
          AND kind = CASE NEW.status WHEN 'APROBADO' THEN 'APPROVE' ELSE 'REJECT' END) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: its decision is its round''s, by the same person (BR-AST-016, BR-APR-001)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-AST-017: an authorisation is in force from the business day of its approval through the last day of the month after it.
  IF NEW.kind = 'VENTA' AND NEW.status = 'APROBADO' AND (
       NEW.effective_date <> (NEW.decided_at AT TIME ZONE 'America/Guatemala')::date
       OR NEW.authorized_until IS DISTINCT FROM
          (date_trunc('month', NEW.effective_date::timestamp) + interval '2 months' - interval '1 day')::date) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: an authorisation of a sale lasts through the end of the month after its approval (BR-AST-017)',
      OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fixed_asset_sale_agrees(p_tenant uuid, p_movement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m record;
  f record;
  k record;
  cost_account uuid;
  live_sum bigint;
  wrong integer;
  expected integer;
BEGIN
  SELECT * INTO m FROM public.fixed_asset_movement WHERE tenant_id = p_tenant AND id = p_movement;
  IF NOT FOUND OR m.kind <> 'VENTA' OR m.status NOT IN ('APLICADO', 'ANULADO') THEN
    RAISE EXCEPTION 'fixed_asset_movement %: an entry of a movement needs its applied sale authorisation (BR-JRN-014)', p_movement
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = m.tenant_id AND e.id = m.entry_id AND e.origin = 'ASSETS' AND e.type = 'BAJ'
          AND e.document_type = 'FIXED_ASSET_MOVEMENT' AND e.document_id = m.id AND e.document_purpose = 'MAIN'
          AND e.document_date = m.sale_date AND e.reference = m.sale_number AND e.total = m.cost
          AND ((m.status = 'APLICADO' AND e.status = 'POSTED') OR (m.status = 'ANULADO' AND e.status = 'VOIDED'))) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: its entry is its own, dated its sale, of its cost, posted while the sale stands and voided once it is voided (BR-AST-017, BR-JRN-014)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
  -- BR-AST-017 (slice 19c stage 2): the movement names its sale's line: the line sells this asset, at no less than the authorised
  -- price, in the sale of the movement's number and date, which stands while the movement is applied and is annulled once it is voided;
  -- the sale is dated no later than the day it was issued and was issued within the authorisation's days.
  IF NOT EXISTS (
       SELECT 1 FROM public.sale s
         JOIN public.sale_line l ON l.tenant_id = s.tenant_id AND l.sale_id = s.id
        WHERE s.tenant_id = m.tenant_id AND s.id = m.sale_id AND l.line_no = m.sale_line_no
          AND s.asset_sale AND s.number = m.sale_number AND s.sale_date = m.sale_date
          AND s.status = CASE m.status WHEN 'APLICADO' THEN 'EMITIDA' ELSE 'ANULADA' END
          AND s.sale_date <= s.stock_date AND s.stock_date <= m.authorized_until
          AND l.product_kind = 'ACTIVO_FIJO' AND l.fixed_asset_id = m.asset_id AND l.unit_price >= m.price
          AND l.asset_code = (SELECT a.code FROM public.fixed_asset a WHERE a.tenant_id = m.tenant_id AND a.id = m.asset_id)) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: its sale line sells this asset at no less than the authorised price, in the sale of its number and date, issued within the authorisation (BR-AST-017)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
  IF m.status <> 'APLICADO' THEN
    -- A voided sale left its asset ACTIVO again.
    IF EXISTS (SELECT 1 FROM public.fixed_asset a
                WHERE a.tenant_id = m.tenant_id AND a.id = m.asset_id AND a.last_movement_id = m.id AND a.status = 'VENDIDO') THEN
      RAISE EXCEPTION 'fixed_asset_movement %: a voided sale leaves its asset ACTIVO again (BR-AST-017)', m.code
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT a.status, a.disposed_on, a.last_movement_id, a.cost, a.opening_accumulated, a.class_id, a.asset_account_id, a.branch_id,
         a.cost_center_id, a.business_line_id INTO f
    FROM public.fixed_asset a WHERE a.tenant_id = m.tenant_id AND a.id = m.asset_id;
  SELECT coalesce(sum(l.amount), 0) INTO live_sum
    FROM public.depreciation_line l WHERE l.tenant_id = m.tenant_id AND l.asset_id = m.asset_id AND l.live;
  IF f.status IS DISTINCT FROM 'VENDIDO' OR f.disposed_on IS DISTINCT FROM m.sale_date
     OR f.last_movement_id IS DISTINCT FROM m.id
     OR f.cost <> m.cost OR f.opening_accumulated + live_sum <> m.accumulated THEN
    RAISE EXCEPTION 'fixed_asset_movement %: an applied sale leaves its asset VENDIDO on its date, at the asset''s cost and accumulated depreciation (BR-AST-017)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
  -- BR-AST-018's database half: no live depreciation of a month after the sale's (the application checks the months that wait).
  IF EXISTS (SELECT 1 FROM public.depreciation_line l
              WHERE l.tenant_id = m.tenant_id AND l.asset_id = m.asset_id AND l.live
                AND make_date(l.year, l.month, 1) > date_trunc('month', m.sale_date::timestamp)::date) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: no live depreciation of the asset falls in a month after its sale''s (BR-AST-017, BR-AST-018)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
  SELECT c.accumulated_account_id INTO k FROM public.fixed_asset_class c WHERE c.tenant_id = m.tenant_id AND c.id = f.class_id;
  SELECT s.account_id INTO cost_account FROM public.system_account s WHERE s.tenant_id = m.tenant_id AND s.role = 'ASSET_SALE_COST';
  -- The entry's lines, as a multiset (BR-AST-017).
  WITH expected_lines AS (
    SELECT k.accumulated_account_id AS account_id, m.accumulated AS debit, 0::bigint AS credit WHERE m.accumulated > 0
    UNION ALL
    SELECT cost_account, m.book_value, 0::bigint WHERE m.book_value > 0
    UNION ALL
    SELECT f.asset_account_id, 0::bigint, m.cost
  ), entry_lines AS (
    SELECT j.account_id, j.debit, j.credit
      FROM public.journal_entry_line j
     WHERE j.tenant_id = m.tenant_id AND j.entry_id = m.entry_id AND j.branch_id = f.branch_id
       AND j.cost_center_id = f.cost_center_id AND j.business_line_id IS NOT DISTINCT FROM f.business_line_id
       AND j.project_id IS NULL
  )
  SELECT (SELECT count(*) FROM (SELECT * FROM expected_lines EXCEPT ALL SELECT * FROM entry_lines) x)
         + (SELECT count(*) FROM (SELECT * FROM entry_lines EXCEPT ALL SELECT * FROM expected_lines) y),
         (SELECT count(*) FROM expected_lines)
    INTO wrong, expected;
  IF wrong > 0 OR expected <> (SELECT count(*) FROM public.journal_entry_line j
                                WHERE j.tenant_id = m.tenant_id AND j.entry_id = m.entry_id) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: a sale''s disposal debits the accumulated depreciation and the sale-cost account, and credits the asset''s cost, with the asset''s dimensions (BR-AST-017)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The sale's side: every asset line has its movement and every movement of the sale its line.
CREATE FUNCTION fixed_asset_sale_lines_agree(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
  wanted text;
BEGIN
  SELECT s2.number, s2.status INTO s FROM public.sale s2 WHERE s2.tenant_id = p_tenant AND s2.id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_line: its sale % does not exist', p_sale USING ERRCODE = 'check_violation';
  END IF;
  wanted := CASE s.status WHEN 'EMITIDA' THEN 'APLICADO' ELSE 'ANULADO' END;
  IF EXISTS (
       SELECT 1 FROM public.sale_line l
        WHERE l.tenant_id = p_tenant AND l.sale_id = p_sale AND l.product_kind = 'ACTIVO_FIJO'
          AND NOT EXISTS (
            SELECT 1 FROM public.fixed_asset_movement m
             WHERE m.tenant_id = l.tenant_id AND m.sale_id = l.sale_id AND m.sale_line_no = l.line_no AND m.kind = 'VENTA'
               AND m.asset_id = l.fixed_asset_id AND m.status = wanted))
     OR EXISTS (
       SELECT 1 FROM public.fixed_asset_movement m
        WHERE m.tenant_id = p_tenant AND m.sale_id = p_sale
          AND NOT EXISTS (SELECT 1 FROM public.sale_line l
                           WHERE l.tenant_id = m.tenant_id AND l.sale_id = m.sale_id AND l.line_no = m.sale_line_no
                             AND l.product_kind = 'ACTIVO_FIJO' AND l.fixed_asset_id = m.asset_id)) THEN
    RAISE EXCEPTION 'sale %: each asset line has exactly its asset''s movement, applied while the sale is issued and voided once it is annulled (BR-AST-017)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION sale_fixed_asset_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.fixed_asset_sale_lines_agree(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sale_fixed_asset_tg
  AFTER INSERT OR UPDATE OF status ON sale DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.asset_sale) EXECUTE FUNCTION sale_fixed_asset_check();

GRANT EXECUTE ON FUNCTION fixed_asset_sale_lines_agree(uuid, uuid) TO bba_app;

-- 4 ---------------------------------------------------------------------------------------------------------------------------
-- The movement's side runs at commit when its status or a column the sale writes changes (price, the sale's id, line, number and
-- date): a price raised after the sale, or a sale's number or date edited, is caught even when a guard has been switched off. The
-- other columns its agreement reads (cost, accumulated, book value, entry, asset, authorised until) are refused by the movement's
-- guard alone.
DROP TRIGGER fixed_asset_movement_sale_tg ON fixed_asset_movement;
CREATE CONSTRAINT TRIGGER fixed_asset_movement_sale_tg
  AFTER UPDATE OF status, price, sale_id, sale_line_no, sale_number, sale_date ON fixed_asset_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.kind = 'VENTA' AND NEW.status IN ('APLICADO', 'ANULADO'))
  EXECUTE FUNCTION fixed_asset_movement_sale_check();
