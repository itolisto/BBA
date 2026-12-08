-- An asset's movement: its transfer (slice 19b stage 1). Owning module: assets. Implements: UC-AST-011 (a movement requested),
-- UC-AST-012 (listed), UC-AST-013 (approved: a transfer moves the asset), UC-AST-014 (rejected), UC-AST-005 as revised (an asset is
-- not voided while a movement waits); BR-AST-014 (a transfer), BR-AST-016 (its authorisation, one step by another holder of
-- fixed_asset.move), BR-AST-006 as revised (an ACTIVO asset's branch and cost centre change only through an approved transfer),
-- BR-AST-008 and BR-AST-013 as revised (no void while a movement waits), BR-APR-002, BR-NUM-002 (the MAF code).
-- After V20261209001900__apr_fixed_asset_movement_subject (the subject type FIXED_ASSET_MOVEMENT).
--
-- What this migration admits is what stage 1 creates: a movement of kind TRASLADO, PENDIENTE, then APROBADO or RECHAZADO. Stage 2
-- (the write-off) adds in its own forward migration the kind BAJA with its cause and amounts, the asset's status BAJA and the void
-- of an approved write-off; slice 19c the kind VENTA.
--
-- 1. fixed_asset_movement: one request, numbered MAF-YYYY-NNNNNN (BR-NUM-002, the 19b list's Conflict 1, accepted by the user
--    2026-12-08), its kind, its reason, its own FIXED_ASSET_MOVEMENT round (subject id: the movement's id), the asset's location and
--    custodian when requested (from_*: a snapshot, for every kind; the 19b list named them for a transfer only, kept for every kind
--    so the history shows where a write-off or a sale took the asset from), a transfer's destination (to_*; the custodian optional),
--    and its decision: who, when, a rejection's reason, and an approval's business date (effective_date, the application's clock).
--    One PENDIENTE movement per asset (fixed_asset_movement_pending_uq). Never deleted.
-- 2. fixed_asset_movement_guard (BEFORE INSERT OR UPDATE): inserted PENDIENTE at version 1 by its requester, for an ACTIVO asset
--    locked FOR SHARE whose location and custodian are the snapshot, with its own open round submitted by the requester (as
--    period_reopen_request_guard, V20261209000100); a transfer's destination differs from its origin in branch or cost centre and
--    names active values. A change decides it once: APROBADO only with its round APPROVED, RECHAZADO only with it REJECTED, never by
--    its requester (BR-APR-002), by the person whose step closed the round; nothing but the decision changes; the version goes up by
--    one; a decided movement never changes (stage 2 adds the void of an approved write-off).
-- 3. fixed_asset_movement_applied_tg (deferred, AFTER UPDATE OF status WHEN it turns APROBADO): at commit an approved movement is its
--    asset's last_movement_id, so an approval never commits without moving its asset.
-- 4. fixed_asset gains last_movement_id (the last approved movement applied to it; unique, a movement applies to one asset once).
--    fixed_asset_guard is replaced (CREATE OR REPLACE from its live text, V20261208140000, its trigger and grants kept): an ACTIVO
--    asset's branch and cost centre change only when last_movement_id moves, in the same write, to an APROBADO TRASLADO of this asset
--    decided in this transaction whose from_* are the old values and whose to_* the new ones (and its custodian to the movement's,
--    when the movement names one, else its own custodian kept); last_movement_id never moves otherwise, nor back to null; a movement
--    of any other kind is refused there (fail closed: stage 2 and slice 19c restate the block with their kinds' effects); and an
--    asset is not set ANULADO while a movement of it is PENDIENTE (its invoice's void and an opening asset's void alike).
--
-- Recovery, a movement stuck PENDIENTE with its round closed (only a direct write to the engine's tables can leave one; db-reviewer
-- 2026-12-08 W2): a closed round never reopens (approval_round_guard), so a data fix, as the owner with the tenant bound, decides the
-- movement as its round was decided, in one transaction and outside any savepoint: RECHAZADO with reject_reason (the REJECT step's),
-- or APROBADO with decided_at and effective_date and the asset moved in the same transaction (last_movement_id, the destination, the
-- movement's custodian or else the asset's own), decided_by the person whose step closed the round, each row's version up by one;
-- the guards accept that and nothing else (TC-AST-013-06 runs the approval's statements). Find one with: SELECT m.code FROM fixed_asset_movement m JOIN approval_round r ON
-- r.tenant_id = m.tenant_id AND r.id = m.round_id WHERE m.status = 'PENDIENTE' AND r.status <> 'OPEN'.
--
-- At merge (db-reviewer 2026-12-08 W1): V20261209001900 restates the approval's subject checks and approval_subject_steps(); a
-- subject type another track adds before it (a budget's, V20261209010100) is lost unless this file is regenerated from the live text
-- after rebasing. ApprovalSubjectTypesTest (assets, TC-APR-001-04) fails when a SubjectType is missing from either check or the function.
--
-- Not guarded at commit: a FIXED_ASSET_MOVEMENT round closed by a direct step leaves its movement PENDIENTE, as a PERIOD_REOPEN round
-- (V20261209000100's header): a check on approval_round would be an assets trigger on the engine's table, an exception db/CLAUDE.md
-- does not list. The application decides the round and its movement in one transaction; the movement's guard proves the other way.
--
-- The guards read org's branch and cost_center, the engine's approval_round and approval_step and the asset under RLS: a backfill
-- that lifts FORCE on one table binds the tenant. No definer function, no trigger on another module's table. Nothing to back-fill.
--
-- Lock order (UseCase-AST.md, "Lock order"): the asset FOR NO KEY UPDATE before the movement, always: the request locks the asset,
-- then the destination values FOR SHARE, the MAF counter, the round and the insert (whose guard takes the asset FOR SHARE again, the
-- same transaction's lock); the decision reads the movement's asset unlocked, locks the asset, then the movement FOR UPDATE.

-- 1 ---------------------------------------------------------------------------------------------------------------------------
CREATE TABLE fixed_asset_movement (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  -- MAF-YYYY-NNNNNN from `numbering` (BR-NUM-002: the year of the business date it is requested; seven digits past 999 999).
  code                 text        COLLATE "C" NOT NULL CONSTRAINT fixed_asset_movement_code_ck CHECK (code ~ '^MAF-[0-9]{4}-[0-9]{6,7}$'),
  asset_id             uuid        NOT NULL,
  -- Stage 2 adds BAJA, slice 19c VENTA (header).
  kind                 text        NOT NULL CONSTRAINT fixed_asset_movement_kind_ck CHECK (kind IN ('TRASLADO')),
  status               text        NOT NULL DEFAULT 'PENDIENTE'
                                   CONSTRAINT fixed_asset_movement_status_ck CHECK (status IN ('PENDIENTE', 'APROBADO', 'RECHAZADO')),
  reason               text        NOT NULL CONSTRAINT fixed_asset_movement_reason_ck
                                   CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500
                                          AND reason !~ '[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]'),
  -- Its FIXED_ASSET_MOVEMENT round, whose subject id is this movement's id (one round per movement).
  round_id             uuid        NOT NULL,
  requested_by         uuid        NOT NULL,
  requested_at         timestamptz NOT NULL,
  -- The asset's location and custodian when requested (a snapshot; every kind).
  from_branch_id       uuid        NOT NULL,
  from_cost_center_id  uuid        NOT NULL,
  from_custodian       text,
  -- A transfer's destination; the custodian optional (absent: the asset keeps its own).
  to_branch_id         uuid,
  to_cost_center_id    uuid,
  to_custodian         text        CONSTRAINT fixed_asset_movement_to_custodian_ck
                                   CHECK (btrim(to_custodian) = to_custodian AND char_length(to_custodian) BETWEEN 1 AND 100
                                          AND to_custodian !~ '[\x01-\x1f\x7f-\x9f]'),
  decided_by           uuid,
  decided_at           timestamptz,
  reject_reason        text        CONSTRAINT fixed_asset_movement_reject_reason_ck
                                   CHECK (btrim(reject_reason) = reject_reason AND char_length(reject_reason) BETWEEN 1 AND 500
                                          AND reject_reason !~ '[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]'),
  -- An approval's business date (America/Guatemala, the application's clock): the day the asset moved.
  effective_date       date,
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid        NOT NULL,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT fixed_asset_movement_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT fixed_asset_movement_code_uq UNIQUE (tenant_id, code),
  -- One movement per round; also the round's foreign-key index.
  CONSTRAINT fixed_asset_movement_round_uq UNIQUE (tenant_id, round_id),
  -- A transfer names its destination, somewhere other than its origin (BR-AST-014).
  CONSTRAINT fixed_asset_movement_transfer_ck CHECK (
    kind <> 'TRASLADO'
    OR (to_branch_id IS NOT NULL AND to_cost_center_id IS NOT NULL
        AND (to_branch_id <> from_branch_id OR to_cost_center_id <> from_cost_center_id))),
  -- A decision says who and when; a pending movement says neither. A rejection has its reason, an approval its date.
  CONSTRAINT fixed_asset_movement_decided_ck CHECK (
    (status = 'PENDIENTE' AND decided_by IS NULL AND decided_at IS NULL AND reject_reason IS NULL AND effective_date IS NULL)
    OR (status = 'APROBADO' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NULL
        AND effective_date IS NOT NULL)
    OR (status = 'RECHAZADO' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NOT NULL
        AND effective_date IS NULL)),
  CONSTRAINT fixed_asset_movement_asset_fk FOREIGN KEY (tenant_id, asset_id) REFERENCES fixed_asset (tenant_id, id),
  CONSTRAINT fixed_asset_movement_round_fk FOREIGN KEY (tenant_id, round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT fixed_asset_movement_from_branch_fk FOREIGN KEY (tenant_id, from_branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT fixed_asset_movement_from_cost_center_fk
    FOREIGN KEY (tenant_id, from_cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT fixed_asset_movement_to_branch_fk FOREIGN KEY (tenant_id, to_branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT fixed_asset_movement_to_cost_center_fk FOREIGN KEY (tenant_id, to_cost_center_id) REFERENCES cost_center (tenant_id, id)
);

-- BR-AST-016: one waiting movement per asset; also the lookup of an asset's waiting movement (UC-AST-002's pendingMovement,
-- UC-AST-011 E5, UC-AST-005 E14).
CREATE UNIQUE INDEX fixed_asset_movement_pending_uq ON fixed_asset_movement (tenant_id, asset_id) WHERE status = 'PENDIENTE';
-- The asset's foreign key; also UC-AST-003's movements of an asset (newest first) and UC-AST-012's assetId filter.
CREATE INDEX fixed_asset_movement_asset_idx ON fixed_asset_movement (tenant_id, asset_id, requested_at, id);
-- UC-AST-012's default sort (requested_at descending, then id) and its date filters.
CREATE INDEX fixed_asset_movement_requested_idx ON fixed_asset_movement (tenant_id, requested_at, id);
-- The dimension values' foreign keys; also UC-AST-012's branchId filter (origin or destination).
CREATE INDEX fixed_asset_movement_from_branch_idx ON fixed_asset_movement (tenant_id, from_branch_id);
CREATE INDEX fixed_asset_movement_from_cost_center_idx ON fixed_asset_movement (tenant_id, from_cost_center_id);
CREATE INDEX fixed_asset_movement_to_branch_idx ON fixed_asset_movement (tenant_id, to_branch_id) WHERE to_branch_id IS NOT NULL;
CREATE INDEX fixed_asset_movement_to_cost_center_idx ON fixed_asset_movement (tenant_id, to_cost_center_id)
  WHERE to_cost_center_id IS NOT NULL;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION fixed_asset_movement_guard() RETURNS trigger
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
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'fixed_asset_movement %: only the decision of a movement changes', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'fixed_asset_movement %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PENDIENTE' OR NEW.status = 'PENDIENTE' THEN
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
  RETURN NEW;
END
$$;

CREATE TRIGGER fixed_asset_movement_guard_tg
  BEFORE INSERT OR UPDATE ON fixed_asset_movement FOR EACH ROW EXECUTE FUNCTION fixed_asset_movement_guard();
CREATE TRIGGER fixed_asset_movement_no_delete_tg BEFORE DELETE ON fixed_asset_movement FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER fixed_asset_movement_no_truncate_tg BEFORE TRUNCATE ON fixed_asset_movement
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 4 (the column first: the check below names it) ------------------------------------------------------------------------------
ALTER TABLE fixed_asset ADD COLUMN last_movement_id uuid;
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_last_movement_uq UNIQUE (tenant_id, last_movement_id);
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_last_movement_fk
  FOREIGN KEY (tenant_id, last_movement_id) REFERENCES fixed_asset_movement (tenant_id, id);

-- 3 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION fixed_asset_movement_applied_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.fixed_asset f
                  WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.asset_id AND f.last_movement_id = NEW.id) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: an approved movement is applied to its asset (BR-AST-014, BR-AST-016)', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER fixed_asset_movement_applied_tg
  AFTER UPDATE OF status ON fixed_asset_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'APROBADO' AND OLD.status IS DISTINCT FROM 'APROBADO')
  EXECUTE FUNCTION fixed_asset_movement_applied_check();

-- 4 ---------------------------------------------------------------------------------------------------------------------------
-- V20261208140000's definition, with: an ACTIVO asset's branch and cost centre change only through an approved transfer applied in
-- the same write (last_movement_id); last_movement_id moves only so, never back; no void while a movement waits.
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
    IF OLD.status = 'PENDIENTE' AND NEW.status NOT IN ('ACTIVO', 'ANULADO') THEN
      RAISE EXCEPTION 'fixed_asset %: a PENDIENTE asset changes only by its completion or its invoice''s void (BR-AST-006)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'ACTIVO' AND NEW.status NOT IN ('ACTIVO', 'ANULADO') THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset stays ACTIVO or becomes ANULADO', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.origin = 'FACTURA' AND (NEW.cost <> OLD.cost OR NEW.acquisition_date <> OLD.acquisition_date
                                   OR NEW.asset_account_id <> OLD.asset_account_id) THEN
      RAISE EXCEPTION 'fixed_asset %: an invoice asset keeps its invoice line''s cost, date and account (BR-AST-005)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-AST-006, BR-AST-014: a movement applied in this write. The movement is this asset's, approved in this transaction (its row's
    -- xmin is this transaction's: the decision's update), and the asset changes exactly as it says.
    IF NEW.last_movement_id IS DISTINCT FROM OLD.last_movement_id THEN
      SELECT x.asset_id, x.kind, x.status, x.from_branch_id, x.from_cost_center_id, x.to_branch_id, x.to_cost_center_id,
             x.to_custodian, x.xmin INTO m
        FROM public.fixed_asset_movement x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.last_movement_id;
      IF NOT FOUND OR m.asset_id <> NEW.id OR m.status <> 'APROBADO' OR m.xmin <> pg_current_xact_id()::xid
         OR OLD.status <> 'ACTIVO' THEN
        RAISE EXCEPTION 'fixed_asset %: a movement applies to its ACTIVO asset when it is approved (BR-AST-016)', OLD.code
          USING ERRCODE = 'check_violation';
      END IF;
      -- Fail closed: a kind a later migration adds is refused here until it restates this block with its own effect.
      IF m.kind <> 'TRASLADO' THEN
        RAISE EXCEPTION 'fixed_asset %: a movement of kind % is not applied by this guard', OLD.code, m.kind
          USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.status <> 'ACTIVO' OR OLD.branch_id <> m.from_branch_id OR OLD.cost_center_id <> m.from_cost_center_id
           OR NEW.branch_id <> m.to_branch_id OR NEW.cost_center_id <> m.to_cost_center_id
           OR (m.to_custodian IS NOT NULL AND NEW.custodian IS DISTINCT FROM m.to_custodian)
           OR (m.to_custodian IS NULL AND NEW.custodian IS DISTINCT FROM OLD.custodian) THEN
        RAISE EXCEPTION 'fixed_asset %: a transfer moves the asset from its origin to its destination (BR-AST-014)', OLD.code
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF OLD.status = 'ACTIVO' AND (NEW.branch_id IS DISTINCT FROM OLD.branch_id
                                     OR NEW.cost_center_id IS DISTINCT FROM OLD.cost_center_id) THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset moves only by an approved transfer (BR-AST-006, BR-AST-014)', OLD.code
        USING ERRCODE = 'check_violation';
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

-- ---- isolation and grants ----------------------------------------------------------------------------------------------------
ALTER TABLE fixed_asset_movement ENABLE ROW LEVEL SECURITY;
ALTER TABLE fixed_asset_movement FORCE ROW LEVEL SECURITY;
CREATE POLICY fixed_asset_movement_isolation ON fixed_asset_movement
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON fixed_asset_movement TO bba_app;
GRANT INSERT (id, tenant_id, code, asset_id, kind, reason, round_id, requested_by, requested_at, from_branch_id, from_cost_center_id,
  from_custodian, to_branch_id, to_cost_center_id, to_custodian, created_at, created_by, updated_at, updated_by)
  ON fixed_asset_movement TO bba_app;
GRANT UPDATE (status, decided_by, decided_at, reject_reason, effective_date, updated_at, updated_by, version)
  ON fixed_asset_movement TO bba_app;
-- The approval applies a transfer: the branch and cost centre (granted by V20261208140000 for the completion) and the movement.
GRANT UPDATE (last_movement_id) ON fixed_asset TO bba_app;
