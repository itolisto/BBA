-- An asset's write-off and its void (slice 19b stage 2). Owning module: assets. Implements: UC-AST-011 (a write-off requested),
-- UC-AST-013 (approved: it posts its entry BAJ and sets the asset BAJA), UC-AST-015 (an approved write-off voided by another person
-- than its requester; provisional id, user 2026-12-08, the 19b list's point 5 revised), UC-AST-009 as revised (a run is not voided
-- while one of its assets is BAJA), UC-AST-010 as revised (disposed_on); BR-AST-015 (a write-off), BR-AST-011, BR-AST-016,
-- BR-AST-018 (the application's check, below), BR-APR-002, BR-APR-007, BR-JRN-014.
-- After V20261209002000__ast_fixed_asset_movement (the movement, a transfer) and V20261209002100__jrn_asset_write_off_type (the
-- ledger admits origin ASSETS, type BAJ and the document type FIXED_ASSET_MOVEMENT, and the role ASSET_WRITE_OFF).
--
-- 1. fixed_asset_movement gains the kind BAJA and the status ANULADO (a voided write-off), a write-off's cause (ROBO, EXTRAVIO,
--    INSERVIBLE, OTRO), the day it occurred (for information, not after the request's business date), its evidence reference
--    (required for a theft or a loss), the amounts set at approval (cost, accumulated depreciation, book value) with its entry, and a
--    void's reason, who and when. Each kind carries exactly its own fields (a write-off names no destination); the amounts and the
--    entry exist exactly when a write-off is APROBADO or ANULADO, and book value = cost - accumulated; ANULADO only for a write-off.
-- 2. fixed_asset_movement_guard is replaced (CREATE OR REPLACE from V20261209002000, its trigger and grants kept): a write-off is
--    inserted with its cause, its day not after the request's business date and no amounts; a pending movement is decided once as
--    before (a write-off's amounts and entry set with its approval); an APROBADO write-off turns ANULADO once, with its void's reason,
--    who and when and nothing else, never by its requester (BR-APR-007: whoever recorded it; the decider may void it); nothing else
--    changes a decided movement.
-- 3. The write-off <-> entry agreement (ADR-0016, the document pattern of db/CLAUDE.md): deferred triggers on fixed_asset_movement
--    (WHEN a write-off turns APROBADO or ANULADO) and on journal_entry (WHEN document_type = 'FIXED_ASSET_MOVEMENT') call
--    fixed_asset_write_off_agrees: the entry is the movement's (origin ASSETS, type BAJ, purpose MAIN, its document date
--    effective_date: journal_entry.document_date, compared as every document type's since slice 13b, never entry_date; its
--    code as reference, its cost as total), POSTED while APROBADO and VOIDED once ANULADO. The reversal's date is the ledger's
--    (BR-JRN-019: the entry's date while its month is open, else today), never read here. While APROBADO (the approval's commit, the
--    one event that writes lines) also: effective_date is the business day of decided_at and no live depreciation of the asset falls
--    in a later month (BR-AST-018's database half; db-reviewer 2026-12-08); the asset is BAJA, disposed on effective_date, with this
--    movement as its last; its cost and
--    accumulated depreciation (opening amount plus live depreciation) are the movement's; and the entry's lines, as a multiset, are a
--    debit on the class's accumulated account for the accumulated amount (none when 0), a debit on the ASSET_WRITE_OFF account for
--    the book value (none when 0) and a credit on the asset's account for the cost, each with the asset's branch, cost centre and
--    business line (BR-AST-015). A void's commit checks the states only (the entry VOIDED, the asset no longer BAJA by it): the role
--    and the class may name other accounts by then.
-- 4. fixed_asset gains the status BAJA and disposed_on (set exactly when BAJA). fixed_asset_guard is replaced (CREATE OR REPLACE
--    from V20261209002000): an ACTIVO asset becomes BAJA only when last_movement_id moves, in the same write, to an APROBADO BAJA of
--    this asset decided in this transaction, disposed_on its effective_date, nothing else changed; a BAJA asset changes only back to
--    ACTIVO, when its last movement (unchanged) is a write-off voided in this transaction, disposed_on cleared, nothing else changed;
--    the TRASLADO block is kept; a kind still unknown is refused (fail closed: slice 19c restates the block for VENTA).
--    fixed_asset_class_guard is replaced (from V20261208140000): a BAJA asset holds its class's asset account and rate as an ACTIVO
--    one does, so its write-off's void finds them as they were.
-- 5. depreciation_line_disposed_tg (BEFORE UPDATE OF live, on assets' own table): a run's line stops being live only while its asset
--    is not BAJA (BR-AST-011 as revised: a write-off's month keeps its depreciation, BR-AST-018); the asset locked FOR NO KEY UPDATE
--    first, as depreciation_line_guard does, so a write-off approved concurrently is seen once it commits.
--
-- BR-AST-018 (every open month that needs the asset's depreciation has a live one, through the disposal month) is the application's
-- check, under the asset's lock and the depreciation's advisory lock (UC-AST-013 E10): the database keeps no "month waiting"
-- definition of its own (DepreciationQueue is the one definition), and a write-off dated today cannot be followed by a live
-- depreciation of a later month, since an asset BAJA is never depreciated (depreciation_line_guard: ACTIVO only).
--
-- The guards and checks read the ledger's journal_entry, journal_entry_line and system_account, the engine's approval_round and
-- approval_step, and the asset's tables under RLS: a backfill that lifts FORCE on one table binds the tenant. No definer function;
-- one trigger on a lower module's table, journal_entry_fixed_asset_movement_tg (the document pattern's half on journal_entry).
-- Nothing to back-fill: no row is BAJA or ANULADO yet. The checks are added NOT VALID and validated (every row passes).

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE fixed_asset_movement ADD COLUMN cause text CONSTRAINT fixed_asset_movement_cause_ck
  CHECK (cause IN ('ROBO', 'EXTRAVIO', 'INSERVIBLE', 'OTRO'));
ALTER TABLE fixed_asset_movement ADD COLUMN occurred_on date;
ALTER TABLE fixed_asset_movement ADD COLUMN evidence_reference text CONSTRAINT fixed_asset_movement_evidence_ck
  CHECK (btrim(evidence_reference) = evidence_reference AND char_length(evidence_reference) BETWEEN 1 AND 100
         AND evidence_reference !~ '[\x01-\x1f\x7f-\x9f]');
ALTER TABLE fixed_asset_movement ADD COLUMN cost bigint;
ALTER TABLE fixed_asset_movement ADD COLUMN accumulated bigint;
ALTER TABLE fixed_asset_movement ADD COLUMN book_value bigint;
ALTER TABLE fixed_asset_movement ADD COLUMN entry_id uuid;
ALTER TABLE fixed_asset_movement ADD COLUMN void_reason text CONSTRAINT fixed_asset_movement_void_reason_ck
  CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
         AND void_reason !~ '[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]');
ALTER TABLE fixed_asset_movement ADD COLUMN voided_at timestamptz;
ALTER TABLE fixed_asset_movement ADD COLUMN voided_by uuid;

ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_kind_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_kind_ck CHECK (kind IN ('TRASLADO', 'BAJA')) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_kind_ck;
ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_status_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_status_ck
  CHECK (status IN ('PENDIENTE', 'APROBADO', 'RECHAZADO', 'ANULADO')) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_status_ck;

-- V20261209002000's text, an ANULADO movement keeping its approval's who, when and date.
ALTER TABLE fixed_asset_movement DROP CONSTRAINT fixed_asset_movement_decided_ck;
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_decided_ck CHECK (
  (status = 'PENDIENTE' AND decided_by IS NULL AND decided_at IS NULL AND reject_reason IS NULL AND effective_date IS NULL)
  OR (status IN ('APROBADO', 'ANULADO') AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NULL
      AND effective_date IS NOT NULL)
  OR (status = 'RECHAZADO' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NOT NULL
      AND effective_date IS NULL)) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_decided_ck;

-- BR-AST-015: a write-off's own fields, a reference for a theft or a loss, no destination; another kind carries none of them.
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_write_off_ck CHECK (
  (kind = 'BAJA' AND cause IS NOT NULL AND occurred_on IS NOT NULL
   AND (cause NOT IN ('ROBO', 'EXTRAVIO') OR evidence_reference IS NOT NULL)
   AND to_branch_id IS NULL AND to_cost_center_id IS NULL AND to_custodian IS NULL)
  OR (kind <> 'BAJA' AND cause IS NULL AND occurred_on IS NULL AND evidence_reference IS NULL)) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_write_off_ck;

-- The amounts and the entry exactly when a write-off is approved (or voided after), book value = cost - accumulated.
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_amounts_ck CHECK (
  (kind = 'BAJA' AND status IN ('APROBADO', 'ANULADO')
   AND cost > 0 AND accumulated BETWEEN 0 AND cost AND book_value = cost - accumulated AND entry_id IS NOT NULL)
  OR (NOT (kind = 'BAJA' AND status IN ('APROBADO', 'ANULADO'))
      AND cost IS NULL AND accumulated IS NULL AND book_value IS NULL AND entry_id IS NULL)) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_amounts_ck;

-- A void says why, who and when, and only a write-off is voided (UC-AST-015).
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_void_ck CHECK (
  (status = 'ANULADO') = (void_reason IS NOT NULL)
  AND (void_reason IS NULL) = (voided_at IS NULL)
  AND (void_reason IS NULL) = (voided_by IS NULL)
  AND (status <> 'ANULADO' OR kind = 'BAJA')) NOT VALID;
ALTER TABLE fixed_asset_movement VALIDATE CONSTRAINT fixed_asset_movement_void_ck;

-- One entry per movement; also the entry's foreign-key index.
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_entry_uq UNIQUE (tenant_id, entry_id);
ALTER TABLE fixed_asset_movement ADD CONSTRAINT fixed_asset_movement_entry_fk
  FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id);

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
  RETURN NEW;
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION fixed_asset_write_off_agrees(p_tenant uuid, p_movement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m record;
  f record;
  k record;
  loss uuid;
  live_sum bigint;
  wrong integer;
  expected integer;
BEGIN
  SELECT * INTO m FROM public.fixed_asset_movement WHERE tenant_id = p_tenant AND id = p_movement;
  IF NOT FOUND OR m.kind <> 'BAJA' OR m.status NOT IN ('APROBADO', 'ANULADO') THEN
    RAISE EXCEPTION 'fixed_asset_movement %: an entry of a movement needs its approved write-off (BR-JRN-014)', p_movement
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = m.tenant_id AND e.id = m.entry_id AND e.origin = 'ASSETS' AND e.type = 'BAJ'
          AND e.document_type = 'FIXED_ASSET_MOVEMENT' AND e.document_id = m.id AND e.document_purpose = 'MAIN'
          AND e.document_date = m.effective_date AND e.reference = m.code AND e.total = m.cost
          AND ((m.status = 'APROBADO' AND e.status = 'POSTED') OR (m.status = 'ANULADO' AND e.status = 'VOIDED'))) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: its entry is its own, dated its approval, of its cost, posted while it is approved and voided once it is (BR-AST-015, BR-JRN-014)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
  IF m.status <> 'APROBADO' THEN
    -- A voided write-off left its asset ACTIVO again (UC-AST-015).
    IF EXISTS (SELECT 1 FROM public.fixed_asset a
                WHERE a.tenant_id = m.tenant_id AND a.id = m.asset_id AND a.last_movement_id = m.id AND a.status = 'BAJA') THEN
      RAISE EXCEPTION 'fixed_asset_movement %: a voided write-off leaves its asset ACTIVO again (BR-AST-015)', m.code
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT a.status, a.disposed_on, a.last_movement_id, a.cost, a.opening_accumulated, a.class_id, a.asset_account_id, a.branch_id,
         a.cost_center_id, a.business_line_id INTO f
    FROM public.fixed_asset a WHERE a.tenant_id = m.tenant_id AND a.id = m.asset_id;
  SELECT coalesce(sum(l.amount), 0) INTO live_sum
    FROM public.depreciation_line l WHERE l.tenant_id = m.tenant_id AND l.asset_id = m.asset_id AND l.live;
  IF f.status IS DISTINCT FROM 'BAJA' OR f.disposed_on IS DISTINCT FROM m.effective_date
     OR f.last_movement_id IS DISTINCT FROM m.id
     OR f.cost <> m.cost OR f.opening_accumulated + live_sum <> m.accumulated THEN
    RAISE EXCEPTION 'fixed_asset_movement %: an approved write-off leaves its asset BAJA on its date, at the asset''s cost and accumulated depreciation (BR-AST-015)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
  -- Dated the business day of its approval, and no live depreciation of a later month (BR-AST-015, BR-AST-018; db-reviewer 2026-12-08).
  IF m.effective_date IS DISTINCT FROM (m.decided_at AT TIME ZONE 'America/Guatemala')::date
     OR EXISTS (SELECT 1 FROM public.depreciation_line l
                 WHERE l.tenant_id = m.tenant_id AND l.asset_id = m.asset_id AND l.live
                   AND make_date(l.year, l.month, 1) > date_trunc('month', m.effective_date)::date) THEN
    RAISE EXCEPTION 'fixed_asset_movement %: a write-off is dated the business day of its approval, after its asset''s last live depreciation (BR-AST-015, BR-AST-018)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
  SELECT c.accumulated_account_id INTO k FROM public.fixed_asset_class c WHERE c.tenant_id = m.tenant_id AND c.id = f.class_id;
  SELECT s.account_id INTO loss FROM public.system_account s WHERE s.tenant_id = m.tenant_id AND s.role = 'ASSET_WRITE_OFF';
  -- The entry's lines, as a multiset (BR-AST-015).
  WITH expected_lines AS (
    SELECT k.accumulated_account_id AS account_id, m.accumulated AS debit, 0::bigint AS credit WHERE m.accumulated > 0
    UNION ALL
    SELECT loss, m.book_value, 0::bigint WHERE m.book_value > 0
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
    RAISE EXCEPTION 'fixed_asset_movement %: a write-off debits the accumulated depreciation and the write-off account, and credits the asset''s cost, with the asset''s dimensions (BR-AST-015)',
      m.code USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION fixed_asset_movement_write_off_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.fixed_asset_write_off_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER fixed_asset_movement_write_off_tg
  AFTER UPDATE OF status ON fixed_asset_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.kind = 'BAJA' AND NEW.status IN ('APROBADO', 'ANULADO'))
  EXECUTE FUNCTION fixed_asset_movement_write_off_check();

-- The journal's side: an entry naming a movement is that movement's entry, and agrees with it whenever it is inserted or changes
-- state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_fixed_asset_movement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.fixed_asset_movement x
                  WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.document_id AND x.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of an asset''s movement is that movement''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.fixed_asset_write_off_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_fixed_asset_movement_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'FIXED_ASSET_MOVEMENT') EXECUTE FUNCTION journal_entry_fixed_asset_movement_check();

-- 4 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE fixed_asset ADD COLUMN disposed_on date;
ALTER TABLE fixed_asset DROP CONSTRAINT fixed_asset_status_ck;
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_status_ck CHECK (status IN ('PENDIENTE', 'ACTIVO', 'ANULADO', 'BAJA')) NOT VALID;
ALTER TABLE fixed_asset VALIDATE CONSTRAINT fixed_asset_status_ck;
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_disposed_ck CHECK ((status = 'BAJA') = (disposed_on IS NOT NULL)) NOT VALID;
ALTER TABLE fixed_asset VALIDATE CONSTRAINT fixed_asset_disposed_ck;

-- V20261209002000's definition, with: an ACTIVO asset becomes BAJA through an approved write-off applied in the same write; a BAJA
-- asset changes only back to ACTIVO by its write-off's void in this transaction.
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
    IF OLD.status = 'PENDIENTE' AND NEW.status NOT IN ('ACTIVO', 'ANULADO') THEN
      RAISE EXCEPTION 'fixed_asset %: a PENDIENTE asset changes only by its completion or its invoice''s void (BR-AST-006)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'ACTIVO' AND NEW.status NOT IN ('ACTIVO', 'ANULADO', 'BAJA') THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset stays ACTIVO or becomes ANULADO or BAJA', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.origin = 'FACTURA' AND (NEW.cost <> OLD.cost OR NEW.acquisition_date <> OLD.acquisition_date
                                   OR NEW.asset_account_id <> OLD.asset_account_id) THEN
      RAISE EXCEPTION 'fixed_asset %: an invoice asset keeps its invoice line''s cost, date and account (BR-AST-005)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-AST-006, BR-AST-014, BR-AST-015: a movement applied in this write. The movement is this asset's, approved in this
    -- transaction (its row's xmin is this transaction's: the decision's update), and the asset changes exactly as it says.
    IF NEW.last_movement_id IS DISTINCT FROM OLD.last_movement_id THEN
      SELECT x.asset_id, x.kind, x.status, x.from_branch_id, x.from_cost_center_id, x.to_branch_id, x.to_cost_center_id,
             x.to_custodian, x.effective_date, x.xmin INTO m
        FROM public.fixed_asset_movement x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.last_movement_id;
      IF NOT FOUND OR m.asset_id <> NEW.id OR m.status <> 'APROBADO' OR m.xmin <> pg_current_xact_id()::xid
         OR OLD.status <> 'ACTIVO' THEN
        RAISE EXCEPTION 'fixed_asset %: a movement applies to its ACTIVO asset when it is approved (BR-AST-016)', OLD.code
          USING ERRCODE = 'check_violation';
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
      ELSE
        -- Fail closed: a kind a later migration adds is refused here until it restates this block with its own effect.
        RAISE EXCEPTION 'fixed_asset %: a movement of kind % is not applied by this guard', OLD.code, m.kind
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF OLD.status = 'ACTIVO' AND (NEW.branch_id IS DISTINCT FROM OLD.branch_id
                                     OR NEW.cost_center_id IS DISTINCT FROM OLD.cost_center_id) THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset moves only by an approved transfer (BR-AST-006, BR-AST-014)', OLD.code
        USING ERRCODE = 'check_violation';
    ELSIF NEW.status = 'BAJA' THEN
      RAISE EXCEPTION 'fixed_asset %: an asset becomes BAJA only by an approved write-off (BR-AST-015)', OLD.code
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

-- V20261208140000's definition, with a BAJA asset holding its class's asset account and rate as an ACTIVO one does.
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
          WHERE f.tenant_id = OLD.tenant_id AND f.class_id = OLD.id AND f.status IN ('ACTIVO', 'PENDIENTE', 'BAJA')) THEN
      RAISE EXCEPTION 'fixed_asset_class %: its asset account does not change while a live asset names it (BR-AST-006)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.rate_bp < OLD.rate_bp AND EXISTS (
         SELECT 1 FROM public.fixed_asset f
          WHERE f.tenant_id = OLD.tenant_id AND f.class_id = OLD.id AND f.status IN ('ACTIVO', 'BAJA')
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
CREATE FUNCTION depreciation_line_disposed_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s text;
BEGIN
  SELECT a.status INTO s FROM public.fixed_asset a WHERE a.tenant_id = OLD.tenant_id AND a.id = OLD.asset_id FOR NO KEY UPDATE;
  IF OLD.live AND NOT NEW.live AND s = 'BAJA' THEN
    RAISE EXCEPTION 'depreciation_line %: a written-off asset keeps its depreciation; its write-off is voided first (BR-AST-011, BR-AST-018)',
      OLD.asset_id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER depreciation_line_disposed_tg
  BEFORE UPDATE OF live ON depreciation_line FOR EACH ROW EXECUTE FUNCTION depreciation_line_disposed_guard();

-- ---- grants ------------------------------------------------------------------------------------------------------------------
-- A write-off's request; its approval's amounts and entry; its void.
GRANT INSERT (cause, occurred_on, evidence_reference) ON fixed_asset_movement TO bba_app;
GRANT UPDATE (cost, accumulated, book_value, entry_id, void_reason, voided_at, voided_by) ON fixed_asset_movement TO bba_app;
GRANT UPDATE (disposed_on) ON fixed_asset TO bba_app;
GRANT EXECUTE ON FUNCTION fixed_asset_write_off_agrees(uuid, uuid) TO bba_app;
