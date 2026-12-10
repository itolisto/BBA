-- The sale of an asset, the asset's side (slice 19c stage 1). Owning module: assets. Implements: UC-AST-011 (a sale's authorisation
-- requested: the kind VENTA with its minimum price), UC-AST-013 (approved: it authorises, it moves nothing), UC-AST-014 (rejected, as
-- any movement), the contract `sales.api.FixedAssetSales` (a sale issued applies the authorisation and posts the disposal; its void
-- gives the asset back), UC-AST-005, UC-AST-009, UC-AST-010 and UC-PAY-004 as revised (a VENDIDO asset is never changed, its run and
-- its invoice are not voided, the book drops it from its disposal date); BR-AST-017 (the sale), BR-AST-016 (an authorisation in force
-- counts as a movement waiting), BR-AST-011, BR-AST-012, BR-AST-013 (VENDIDO as BAJA), BR-AST-018 (the last depreciation first),
-- BR-APR-002, BR-JRN-014. The accounts are provisional on a-70 a. After V20261209002200__ast_fixed_asset_write_off (whose guards are
-- restated here from their live text; no later migration rewrote them) and V20261209004000__coa_asset_sale_roles (ASSET_SALE_COST).
--
-- What an asset's sale is, in the database (the 19c list, decision 1 (b), the user 2026-12-08): a movement of kind VENTA, requested by
-- a holder of fixed_asset.move with the lowest unit price it authorises (price, cents, IVA included), approved or rejected in one step
-- by another holder (the FIXED_ASSET_MOVEMENT round of V20261209001900, unchanged). Its statuses: PENDIENTE, then APROBADO (the
-- authorisation, in force from the approval's business date through the last day of the month after it: authorized_until, a stored
-- date the sale's own date is compared with, never the clock) or RECHAZADO; then APLICADO when a sale invoice uses it, and ANULADO
-- when that sale is voided. Approving moves nothing: the asset stays ACTIVO and last_movement_id stays. Applying it (the sale's
-- transaction, `FixedAssetSales.sold`) posts one entry BAJ, dated the sale's date, that debits the class's accumulated depreciation,
-- debits the book value to ASSET_SALE_COST and credits the cost (the sale's own entry VE credits the price to ASSET_SALE_REVENUE:
-- sales' side, stage 2), keeps the amounts and the entry on the movement, names the sale (its id, line, number and date, copied) and
-- sets the asset VENDIDO on that date with this movement as its last. Voiding the sale (`voided`) reverses the entry, sets the
-- movement ANULADO with the void's reason, who and when, and the asset ACTIVO again.
--
-- 1. fixed_asset_movement gains the kind VENTA, the status APLICADO, price, authorized_until and the sale's id, line, number and date.
--    Each kind carries exactly its own fields: a sale authorisation names no destination and no cause; price exists exactly for it,
--    authorized_until from its approval on and the sale's fields exactly while it is APLICADO or ANULADO. The amounts and the entry
--    exist for a VENTA exactly when it is APLICADO or ANULADO, as for a BAJA when APROBADO or ANULADO. ANULADO only for a BAJA or
--    a VENTA. One movement per sale line (fixed_asset_movement_sale_line_uq).
--    NOT DONE HERE, stage 2 (the sales side): the foreign key (tenant_id, sale_id, sale_line_no) to sale_line, the proof that the sale
--    agrees with its movement (its number and date, its line of kind ACTIVO_FIJO at a unit price of at least price and one unit, its
--    status ANULADA exactly when the movement is ANULADO) and that every ACTIVO_FIJO line has its movement; sale_line has no asset line
--    yet, and no sale of an asset can be issued before then. Until then the movement carries the sale's number and date as the
--    interface gave them, and its entry is proven against those.
-- 2. fixed_asset_movement_guard is replaced (CREATE OR REPLACE from V20261209002200, its trigger and grants kept): an authorisation
--    in force for the request's date counts as a movement waiting (BR-AST-016); price never changes; a VENTA approved carries its
--    approval's business date (the day of decided_at) and authorized_until the last day of the month after it; an APROBADO VENTA turns
--    APLICADO once, in force on its sale's date (effective_date <= sale_date <= authorized_until), with the sale's fields, the amounts
--    and the entry set and nothing else changed; an APLICADO VENTA turns ANULADO once, with its void's reason, who and when and nothing
--    else. A sale's void is its sale's, so the requester of the authorisation may be the one who voids the sale (no BR-APR-007 bar
--    here: the sale's void has its own, BR-SAL-012); the BAJA void's branch is unchanged.
-- 3. The agreement of a sale's entry with its movement (ADR-0016, the document pattern of db/CLAUDE.md): a deferred trigger on
--    fixed_asset_movement (WHEN a VENTA turns APLICADO or ANULADO) and the journal's (journal_entry_fixed_asset_movement_check, replaced
--    to dispatch by the movement's kind) call fixed_asset_sale_agrees: the entry is the movement's (origin ASSETS, type BAJ, purpose MAIN,
--    document_date = the sale's date, the sale's number as reference, the cost as total), POSTED while APLICADO and VOIDED once ANULADO;
--    while APLICADO also: the asset is VENDIDO on the sale's date with this movement as its last, at the movement's cost and accumulated
--    depreciation, no live depreciation of the asset falls in a month after the sale's (BR-AST-018's database half), and the entry's lines
--    are, as a multiset, a debit on the class's accumulated account for the accumulated amount (none when 0), a debit on the
--    ASSET_SALE_COST account for the book value (none when 0) and a credit on the asset's account for the cost, each with the asset's
--    branch, cost centre and business line. A void's commit checks the states only (the entry VOIDED, the asset no longer VENDIDO by it).
--    fixed_asset_movement_applied_tg (an approved movement is its asset's last) is recreated for the other kinds: a sale's approval
--    applies nothing to the asset.
-- 4. fixed_asset gains the status VENDIDO; disposed_on is set exactly for BAJA and VENDIDO. fixed_asset_guard is replaced (CREATE OR
--    REPLACE from V20261209002200): an ACTIVO asset becomes VENDIDO only when last_movement_id moves, in the same write, to an APLICADO
--    VENTA of this asset applied in this transaction, disposed_on its sale's date, nothing else changed; a VENDIDO asset changes only
--    back to ACTIVO, when its last movement (unchanged) is a VENTA voided in this transaction, disposed_on cleared, nothing else
--    changed; the TRASLADO and BAJA blocks are kept; a kind still unknown stays refused. fixed_asset_class_guard is replaced (from
--    V20261209002200): a VENDIDO asset holds its class's asset account and rate as a BAJA one does, so its sale's void finds them as
--    they were.
-- 5. depreciation_line_disposed_guard is replaced (from V20261209002200): a run's line stops being live only while its asset is neither
--    BAJA nor VENDIDO (BR-AST-011 as revised: the sale's month keeps its depreciation, BR-AST-018).
--
-- The guards and checks read the ledger's journal_entry, journal_entry_line and system_account, the engine's approval_round and
-- approval_step, and the asset's tables under RLS: a backfill that lifts FORCE on one table binds the tenant. No definer function and
-- no new trigger on another module's table (journal_entry_fixed_asset_movement_tg of V20261209002200 now serves both kinds). Nothing to
-- back-fill: no row is VENTA, APLICADO or VENDIDO yet. The checks are added NOT VALID and validated (every row passes).
--
-- Lock order (UseCase-AST.md, "Lock order"; the 19c list): the customer, then the depreciation's advisory lock, then the assets in id
-- order FOR NO KEY UPDATE, then their VENTA movements FOR UPDATE, then the sale's VTA counter, then the ledger (first the sale's entry
-- VE, then the disposal's BAJ). The authorisation's own request and decision keep UC-AST-011's and UC-AST-013's order (the asset, then
-- the movement).

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE fixed_asset_movement ADD COLUMN price bigint CONSTRAINT fixed_asset_movement_price_ck CHECK (price BETWEEN 1 AND 1000000000000);
ALTER TABLE fixed_asset_movement ADD COLUMN authorized_until date;
ALTER TABLE fixed_asset_movement ADD COLUMN sale_id uuid;
ALTER TABLE fixed_asset_movement ADD COLUMN sale_line_no smallint CONSTRAINT fixed_asset_movement_sale_line_no_ck CHECK (sale_line_no BETWEEN 1 AND 50);
ALTER TABLE fixed_asset_movement ADD COLUMN sale_number text COLLATE "C"
  CONSTRAINT fixed_asset_movement_sale_number_ck CHECK (sale_number ~ '^VTA-[0-9]{4}-[0-9]{6,7}$');
ALTER TABLE fixed_asset_movement ADD COLUMN sale_date date;

ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_kind_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_kind_ck CHECK (kind IN ('TRASLADO', 'BAJA', 'VENTA')) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_kind_ck;
ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_status_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_status_ck
  CHECK (status IN ('PENDIENTE', 'APROBADO', 'RECHAZADO', 'ANULADO', 'APLICADO')) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_status_ck;

-- V20261209002200's text, an APLICADO movement keeping its approval's who, when and date.
ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_decided_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_decided_ck CHECK (
  (status = 'PENDIENTE' AND decided_by IS NULL AND decided_at IS NULL AND reject_reason IS NULL AND effective_date IS NULL)
  OR (status IN ('APROBADO', 'ANULADO', 'APLICADO') AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NULL
      AND effective_date IS NOT NULL)
  OR (status = 'RECHAZADO' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NOT NULL
      AND effective_date IS NULL)) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_decided_ck;

-- V20261209002200's text, widened: the amounts and the entry of a write-off (approved or voided) and of a sale (applied or voided).
ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_amounts_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_amounts_ck CHECK (
  ((kind = 'BAJA' AND status IN ('APROBADO', 'ANULADO')) OR (kind = 'VENTA' AND status IN ('APLICADO', 'ANULADO')))
    = (cost IS NOT NULL AND accumulated IS NOT NULL AND book_value IS NOT NULL AND entry_id IS NOT NULL)
  AND (cost IS NULL OR (cost > 0 AND accumulated BETWEEN 0 AND cost AND book_value = cost - accumulated))
  AND ((cost IS NULL) = (accumulated IS NULL) AND (cost IS NULL) = (book_value IS NULL) AND (cost IS NULL) = (entry_id IS NULL))) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_amounts_ck;

-- V20261209002200's text, widened: only a write-off or a sale is voided (UC-AST-015; the sale's void).
ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_void_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_void_ck CHECK (
  (status = 'ANULADO') = (void_reason IS NOT NULL)
  AND (void_reason IS NULL) = (voided_at IS NULL)
  AND (void_reason IS NULL) = (voided_by IS NULL)
  AND (status <> 'ANULADO' OR kind IN ('BAJA', 'VENTA'))) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_void_ck;

-- BR-AST-017: a sale authorisation's own fields, and no other kind carries them.
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_sale_ck CHECK (
  (kind = 'VENTA' AND price IS NOT NULL
   AND to_branch_id IS NULL AND to_cost_center_id IS NULL AND to_custodian IS NULL
   AND (authorized_until IS NOT NULL) = (status IN ('APROBADO', 'APLICADO', 'ANULADO'))
   AND (authorized_until IS NULL OR authorized_until >= effective_date)
   AND (sale_id IS NOT NULL) = (status IN ('APLICADO', 'ANULADO'))
   AND (sale_line_no IS NOT NULL) = (sale_id IS NOT NULL)
   AND (sale_number IS NOT NULL) = (sale_id IS NOT NULL)
   AND (sale_date IS NOT NULL) = (sale_id IS NOT NULL)
   AND (sale_date IS NULL OR (sale_date >= effective_date AND sale_date <= authorized_until)))
  OR (kind <> 'VENTA' AND price IS NULL AND authorized_until IS NULL AND sale_id IS NULL AND sale_line_no IS NULL
      AND sale_number IS NULL AND sale_date IS NULL)) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_sale_ck;

-- One movement per sale line, also the lookup of a sale's movements (the sale's void) by its id.
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_sale_line_uq UNIQUE (tenant_id, sale_id, sale_line_no);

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
CREATE FUNCTION fixed_asset_sale_agrees(p_tenant uuid, p_movement uuid) RETURNS void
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

CREATE FUNCTION fixed_asset_movement_sale_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.fixed_asset_sale_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER fixed_asset_movement_sale_tg
  AFTER UPDATE OF status ON fixed_asset_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.kind = 'VENTA' AND NEW.status IN ('APLICADO', 'ANULADO'))
  EXECUTE FUNCTION fixed_asset_movement_sale_check();

-- The journal's side serves both kinds (V20261209002200's text for a write-off, kept): an entry naming a movement is that movement's
-- entry and agrees with it whenever it is inserted or changes state.
CREATE OR REPLACE FUNCTION journal_entry_fixed_asset_movement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  movement_kind text;
BEGIN
  SELECT x.kind INTO movement_kind FROM public.fixed_asset_movement x
   WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.document_id AND x.entry_id = NEW.id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'journal_entry %: an entry of an asset''s movement is that movement''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF movement_kind = 'VENTA' THEN
    PERFORM public.fixed_asset_sale_agrees(NEW.tenant_id, NEW.document_id);
  ELSE
    PERFORM public.fixed_asset_write_off_agrees(NEW.tenant_id, NEW.document_id);
  END IF;
  RETURN NULL;
END
$$;

-- V20261209002000's trigger, recreated for the kinds that apply to their asset when approved: a sale's approval is its authorisation
-- and applies nothing (the asset moves when a sale uses it, fixed_asset_sale_agrees).
DROP TRIGGER fixed_asset_movement_applied_tg ON fixed_asset_movement;
CREATE CONSTRAINT TRIGGER fixed_asset_movement_applied_tg
  AFTER UPDATE OF status ON fixed_asset_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'APROBADO' AND OLD.status IS DISTINCT FROM 'APROBADO' AND NEW.kind <> 'VENTA')
  EXECUTE FUNCTION fixed_asset_movement_applied_check();

-- 4 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE fixed_asset DROP CONSTRAINT fixed_asset_status_ck;
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_status_ck
  CHECK (status IN ('PENDIENTE', 'ACTIVO', 'ANULADO', 'BAJA', 'VENDIDO')) NOT VALID;
ALTER TABLE fixed_asset VALIDATE CONSTRAINT fixed_asset_status_ck;
ALTER TABLE fixed_asset DROP CONSTRAINT fixed_asset_disposed_ck;
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_disposed_ck
  CHECK ((status IN ('BAJA', 'VENDIDO')) = (disposed_on IS NOT NULL)) NOT VALID;
ALTER TABLE fixed_asset VALIDATE CONSTRAINT fixed_asset_disposed_ck;

-- V20261209002200's definition, with: an ACTIVO asset becomes VENDIDO through an applied sale authorisation in the same write; a
-- VENDIDO asset changes only back to ACTIVO by its sale's void in this transaction.
CREATE OR REPLACE FUNCTION fixed_asset_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c record;
  m record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT ((NEW.origin = 'FACTURA' AND NEW.status = 'PENDIENTE') OR (NEW.origin = 'CARGA_INICIAL' AND NEW.status = 'ACTIVO')) THEN
      RAISE EXCEPTION 'fixed_asset %: an opening asset starts ACTIVO, an invoice asset PENDIENTE (BR-AST-005, BR-AST-008)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.last_movement_id IS NOT NULL THEN
      RAISE EXCEPTION 'fixed_asset %: a new asset has no movement', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code OR NEW.origin <> OLD.origin
       OR NEW.created_at <> OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by
       OR NEW.invoice_id IS DISTINCT FROM OLD.invoice_id OR NEW.invoice_line_no IS DISTINCT FROM OLD.invoice_line_no THEN
      RAISE EXCEPTION 'fixed_asset %: id, tenant, code, origin, invoice line and creation never change', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'fixed_asset %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'ANULADO' THEN
      RAISE EXCEPTION 'fixed_asset %: an ANULADO asset never changes', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    -- UC-AST-015: a BAJA asset changes only back to ACTIVO, by the void in this transaction of the write-off that is its last
    -- movement; nothing else changes.
    IF OLD.status = 'BAJA' THEN
      SELECT x.kind, x.status, x.xmin INTO m
        FROM public.fixed_asset_movement x WHERE x.tenant_id = OLD.tenant_id AND x.id = OLD.last_movement_id;
      IF NOT FOUND OR m.kind <> 'BAJA' OR m.status <> 'ANULADO' OR m.xmin <> pg_current_xact_id()::xid
         OR NEW.status <> 'ACTIVO' OR NEW.disposed_on IS NOT NULL
         OR (to_jsonb(NEW) - ARRAY['status', 'disposed_on', 'updated_at', 'updated_by', 'version'])
            IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'disposed_on', 'updated_at', 'updated_by', 'version']) THEN
        RAISE EXCEPTION 'fixed_asset %: a BAJA asset changes only back to ACTIVO by its write-off''s void (BR-AST-015)', OLD.code
          USING ERRCODE = 'check_violation';
      END IF;
      RETURN NEW;
    END IF;
    -- BR-AST-017: a VENDIDO asset changes only back to ACTIVO, by the void in this transaction of the sale authorisation that is its
    -- last movement; nothing else changes.
    IF OLD.status = 'VENDIDO' THEN
      SELECT x.kind, x.status, x.xmin INTO m
        FROM public.fixed_asset_movement x WHERE x.tenant_id = OLD.tenant_id AND x.id = OLD.last_movement_id;
      IF NOT FOUND OR m.kind <> 'VENTA' OR m.status <> 'ANULADO' OR m.xmin <> pg_current_xact_id()::xid
         OR NEW.status <> 'ACTIVO' OR NEW.disposed_on IS NOT NULL
         OR (to_jsonb(NEW) - ARRAY['status', 'disposed_on', 'updated_at', 'updated_by', 'version'])
            IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'disposed_on', 'updated_at', 'updated_by', 'version']) THEN
        RAISE EXCEPTION 'fixed_asset %: a VENDIDO asset changes only back to ACTIVO by its sale''s void (BR-AST-017)', OLD.code
          USING ERRCODE = 'check_violation';
      END IF;
      RETURN NEW;
    END IF;
    IF OLD.status = 'PENDIENTE' AND NEW.status NOT IN ('ACTIVO', 'ANULADO') THEN
      RAISE EXCEPTION 'fixed_asset %: a PENDIENTE asset changes only by its completion or its invoice''s void (BR-AST-006)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'ACTIVO' AND NEW.status NOT IN ('ACTIVO', 'ANULADO', 'BAJA', 'VENDIDO') THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset stays ACTIVO or becomes ANULADO, BAJA or VENDIDO', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.origin = 'FACTURA' AND (NEW.cost <> OLD.cost OR NEW.acquisition_date <> OLD.acquisition_date
                                   OR NEW.asset_account_id <> OLD.asset_account_id) THEN
      RAISE EXCEPTION 'fixed_asset %: an invoice asset keeps its invoice line''s cost, date and account (BR-AST-005)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-AST-006, BR-AST-014, BR-AST-015, BR-AST-017: a movement applied in this write. The movement is this asset's, decided (a
    -- transfer or a write-off: APROBADO) or applied (a sale: APLICADO) in this transaction (its row's xmin is this transaction's:
    -- the decision's or the application's update), and the asset changes exactly as it says.
    IF NEW.last_movement_id IS DISTINCT FROM OLD.last_movement_id THEN
      SELECT x.asset_id, x.kind, x.status, x.from_branch_id, x.from_cost_center_id, x.to_branch_id, x.to_cost_center_id,
             x.to_custodian, x.effective_date, x.sale_date, x.xmin INTO m
        FROM public.fixed_asset_movement x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.last_movement_id;
      IF NOT FOUND OR m.asset_id <> NEW.id
         OR (m.kind = 'VENTA' AND m.status <> 'APLICADO') OR (m.kind <> 'VENTA' AND m.status <> 'APROBADO')
         OR m.xmin <> pg_current_xact_id()::xid OR OLD.status <> 'ACTIVO' THEN
        RAISE EXCEPTION 'fixed_asset %: a movement applies to its ACTIVO asset when it is approved, or a sale''s when it is applied (BR-AST-016, BR-AST-017)',
          OLD.code USING ERRCODE = 'check_violation';
      END IF;
      IF m.kind = 'TRASLADO' THEN
        IF NEW.status <> 'ACTIVO' OR OLD.branch_id <> m.from_branch_id OR OLD.cost_center_id <> m.from_cost_center_id
             OR NEW.branch_id <> m.to_branch_id OR NEW.cost_center_id <> m.to_cost_center_id
             OR (m.to_custodian IS NOT NULL AND NEW.custodian IS DISTINCT FROM m.to_custodian)
             OR (m.to_custodian IS NULL AND NEW.custodian IS DISTINCT FROM OLD.custodian) THEN
          RAISE EXCEPTION 'fixed_asset %: a transfer moves the asset from its origin to its destination (BR-AST-014)', OLD.code
            USING ERRCODE = 'check_violation';
        END IF;
      ELSIF m.kind = 'BAJA' THEN
        IF NEW.status <> 'BAJA' OR NEW.disposed_on IS DISTINCT FROM m.effective_date
           OR (to_jsonb(NEW) - ARRAY['status', 'disposed_on', 'last_movement_id', 'updated_at', 'updated_by', 'version'])
              IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'disposed_on', 'last_movement_id', 'updated_at', 'updated_by', 'version']) THEN
          RAISE EXCEPTION 'fixed_asset %: a write-off sets the asset BAJA on its date and changes nothing else (BR-AST-015)', OLD.code
            USING ERRCODE = 'check_violation';
        END IF;
      ELSIF m.kind = 'VENTA' THEN
        IF NEW.status <> 'VENDIDO' OR NEW.disposed_on IS DISTINCT FROM m.sale_date
           OR (to_jsonb(NEW) - ARRAY['status', 'disposed_on', 'last_movement_id', 'updated_at', 'updated_by', 'version'])
              IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'disposed_on', 'last_movement_id', 'updated_at', 'updated_by', 'version']) THEN
          RAISE EXCEPTION 'fixed_asset %: a sale sets the asset VENDIDO on its date and changes nothing else (BR-AST-017)', OLD.code
            USING ERRCODE = 'check_violation';
        END IF;
      ELSE
        -- Fail closed: a kind a later migration adds is refused here until it restates this block with its own effect.
        RAISE EXCEPTION 'fixed_asset %: a movement of kind % is not applied by this guard', OLD.code, m.kind
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF OLD.status = 'ACTIVO' AND (NEW.branch_id IS DISTINCT FROM OLD.branch_id
                                     OR NEW.cost_center_id IS DISTINCT FROM OLD.cost_center_id) THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset moves only by an approved transfer (BR-AST-006, BR-AST-014)', OLD.code
        USING ERRCODE = 'check_violation';
    ELSIF NEW.status IN ('BAJA', 'VENDIDO') THEN
      RAISE EXCEPTION 'fixed_asset %: an asset becomes BAJA only by an approved write-off and VENDIDO only by an applied sale (BR-AST-015, BR-AST-017)',
        OLD.code USING ERRCODE = 'check_violation';
    END IF;
    -- BR-AST-008, BR-AST-013, BR-AST-016: no void while a movement waits.
    IF NEW.status = 'ANULADO' AND EXISTS (
         SELECT 1 FROM public.fixed_asset_movement x
          WHERE x.tenant_id = OLD.tenant_id AND x.asset_id = OLD.id AND x.status = 'PENDIENTE') THEN
      RAISE EXCEPTION 'fixed_asset %: an asset is not voided while a movement of it waits (BR-AST-016)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'ANULADO' AND (
         NEW.previous_code IS DISTINCT FROM OLD.previous_code OR NEW.description <> OLD.description
         OR NEW.serial IS DISTINCT FROM OLD.serial OR NEW.custodian IS DISTINCT FROM OLD.custodian
         OR NEW.reference IS DISTINCT FROM OLD.reference OR NEW.acquisition_date <> OLD.acquisition_date OR NEW.cost <> OLD.cost
         OR NEW.asset_account_id <> OLD.asset_account_id OR NEW.class_id <> OLD.class_id OR NEW.rate_bp <> OLD.rate_bp
         OR NEW.branch_id IS DISTINCT FROM OLD.branch_id OR NEW.cost_center_id IS DISTINCT FROM OLD.cost_center_id
         OR NEW.business_line_id IS DISTINCT FROM OLD.business_line_id OR NEW.start_month IS DISTINCT FROM OLD.start_month
         OR NEW.opening_accumulated <> OLD.opening_accumulated
         OR NEW.depreciated_through IS DISTINCT FROM OLD.depreciated_through
         OR NEW.last_movement_id IS DISTINCT FROM OLD.last_movement_id) THEN
      RAISE EXCEPTION 'fixed_asset %: a void changes nothing but the status and its reason (BR-AST-008, BR-AST-013)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.status IN ('ACTIVO', 'PENDIENTE') THEN
    SELECT k.asset_account_id, k.rate_bp, k.active INTO c
      FROM public.fixed_asset_class k WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.class_id;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'fixed_asset %: its class does not exist', NEW.code USING ERRCODE = 'foreign_key_violation';
    END IF;
    IF NEW.asset_account_id <> c.asset_account_id THEN
      RAISE EXCEPTION 'fixed_asset %: an asset sits on its class''s asset account (BR-AST-006, BR-AST-007)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.rate_bp > c.rate_bp THEN
      RAISE EXCEPTION 'fixed_asset %: its rate is at most its class''s (BR-AST-002)', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    -- BR-AST-002: an invoice asset takes its class's rate when it is created and when it is completed.
    IF NEW.origin = 'FACTURA' AND (TG_OP = 'INSERT' OR OLD.status = 'PENDIENTE') AND NEW.rate_bp <> c.rate_bp THEN
      RAISE EXCEPTION 'fixed_asset %: an invoice asset is at its class''s rate (BR-AST-002)', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    IF (TG_OP = 'INSERT' OR NEW.class_id <> OLD.class_id OR OLD.status = 'PENDIENTE') AND NOT c.active THEN
      RAISE EXCEPTION 'fixed_asset %: its class is inactive', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- V20261209002200's definition, with a VENDIDO asset holding its class's asset account and rate as a BAJA one does.
CREATE OR REPLACE FUNCTION fixed_asset_class_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  usable int;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
      RAISE EXCEPTION 'fixed_asset_class %: id, tenant and code never change', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'fixed_asset_class %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.asset_account_id <> OLD.asset_account_id AND EXISTS (
         SELECT 1 FROM public.fixed_asset f
          WHERE f.tenant_id = OLD.tenant_id AND f.class_id = OLD.id AND f.status IN ('ACTIVO', 'PENDIENTE', 'BAJA', 'VENDIDO')) THEN
      RAISE EXCEPTION 'fixed_asset_class %: its asset account does not change while a live asset names it (BR-AST-006)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.rate_bp < OLD.rate_bp AND EXISTS (
         SELECT 1 FROM public.fixed_asset f
          WHERE f.tenant_id = OLD.tenant_id AND f.class_id = OLD.id AND f.status IN ('ACTIVO', 'BAJA', 'VENDIDO')
            AND f.rate_bp > NEW.rate_bp) THEN
      RAISE EXCEPTION 'fixed_asset_class %: its rate does not fall below an ACTIVO asset''s own (BR-AST-002)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.active THEN
    SELECT count(*) INTO usable FROM public.account a
     WHERE a.tenant_id = NEW.tenant_id
       AND a.id IN (NEW.asset_account_id, NEW.accumulated_account_id, NEW.expense_account_id)
       AND a.role = 'POSTING' AND a.status = 'ACTIVE';
    IF usable <> 3 THEN
      RAISE EXCEPTION 'fixed_asset_class %: an active class names three active posting accounts (BR-AST-001)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION depreciation_line_disposed_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s text;
BEGIN
  SELECT a.status INTO s FROM public.fixed_asset a WHERE a.tenant_id = OLD.tenant_id AND a.id = OLD.asset_id FOR NO KEY UPDATE;
  IF OLD.live AND NOT NEW.live AND s IN ('BAJA', 'VENDIDO') THEN
    RAISE EXCEPTION 'depreciation_line %: a written-off or sold asset keeps its depreciation; its write-off or its sale is voided first (BR-AST-011, BR-AST-017, BR-AST-018)',
      OLD.asset_id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- grants ------------------------------------------------------------------------------------------------------------------
-- A sale authorisation's request (its minimum price); its approval's last day; its application's sale fields (the amounts, the entry
-- and the void's fields are granted by V20261209002200).
GRANT INSERT (price) ON fixed_asset_movement TO bba_app;
GRANT UPDATE (authorized_until, sale_id, sale_line_no, sale_number, sale_date) ON fixed_asset_movement TO bba_app;
GRANT EXECUTE ON FUNCTION fixed_asset_sale_agrees(uuid, uuid) TO bba_app;
