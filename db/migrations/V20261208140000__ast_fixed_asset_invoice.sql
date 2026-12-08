-- An asset from a supplier invoice's ACTIVO_FIJO line (slice 19a stage 2). Owning module: assets. Implements: UC-AST-004 (a pending
-- asset completed), UC-PAY-003 and UC-PAY-012/014 as revised (posting an invoice creates its pending assets), UC-PAY-004 as revised
-- (its void sets them ANULADO), UC-AST-002, UC-AST-003; BR-AST-003, BR-AST-005 (one PENDIENTE asset per whole unit, each the base
-- divided by the units, the last taking the remaining cents, dated the invoice date, on the line's account), BR-AST-006 (completion),
-- BR-AST-007 (the line's account is a class's asset account, so the class follows from it: the 19 list's decision 1), BR-AST-013.
-- After V20261207230000__ast_fixed_asset (stage 1), whose header announced these columns.
--
-- 1. fixed_asset gains the invoice line it comes from (invoice_id, invoice_line_no: a composite foreign key to supplier_invoice_line,
--    both set exactly when origin is FACTURA), the origin FACTURA and the status PENDIENTE. A pending asset already names its class
--    and that class's rate (the class whose asset account is the line's: one class per asset account, fixed_asset_class_asset_account_uq)
--    and has no branch, cost centre, business line nor start month until it is completed (the stage 1 header): those three columns
--    become nullable, NOT NULL for an ACTIVO asset (fixed_asset_completed_ck). An invoice asset carries no opening amount.
-- 2. fixed_asset_guard is replaced (CREATE OR REPLACE, its trigger and grants kept): an opening asset starts ACTIVO, an invoice asset
--    PENDIENTE; PENDIENTE becomes ACTIVO (completion, at its class's rate) or ANULADO (its invoice's void), ACTIVO becomes ANULADO;
--    nothing else changes a PENDIENTE asset; an invoice asset's line, cost, acquisition date and asset account never change; an ACTIVO
--    asset's branch and cost centre never change (19b's transfer), a PENDIENTE asset's are set by its completion.
-- 3. fixed_asset_class_guard is replaced: a class's asset account does not change while a PENDIENTE asset names it either (it
--    could never be completed: the guard keeps an asset on its class's account). The rate floor stays the ACTIVO assets' only: a
--    pending asset takes its class's rate again at its completion.
-- 4. A deferred check on fixed_asset (the 19 list: purchasing's own tests run without assets, so no posting-side trigger on
--    supplier_invoice_line): an invoice asset names an ACTIVO_FIJO line of whole units (1 to 100) on its own account, dated its
--    invoice's date; it is ANULADO exactly when its invoice is ANULADA, else the invoice is CONTABILIZADA (a waiting invoice has
--    none, BR-AST-005); a line's assets are at most its units, and once they are all there their costs sum to its base. That every
--    unit of a posted line has its asset is proven by the assets module's api test of the invoice (TC-AST-004-02), not here.
-- 5. The void's other half (db-reviewer 2026-12-08): a deferred trigger on purchasing's supplier_invoice, supplier_invoice_fixed_asset_tg
--    (AFTER UPDATE OF status, WHEN the invoice turns ANULADA), refuses the void while one of its assets is not ANULADO, so a void that
--    skips purchasing.api.FixedAssetIntake is refused at commit whatever writes it. It fires only on a void and probes
--    fixed_asset_invoice_idx once; where no asset exists (purchasing's tests) it finds none and passes. It is a trigger on a lower
--    module's table naming an upper module's table, as the document pattern's (db/CLAUDE.md).
--
-- The check reads purchasing's supplier_invoice and supplier_invoice_line (a lower module's tables) under RLS: a backfill that lifts
-- FORCE on fixed_asset alone sees no invoice and is refused, so such a fix binds the tenant; likewise section 5 reads fixed_asset
-- under RLS. No new definer function. fixed_asset holds no rows of origin FACTURA yet (nothing to back-fill: scripts/demo-data.py records no
-- asset line).

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE fixed_asset
  ADD COLUMN invoice_id      uuid,
  ADD COLUMN invoice_line_no smallint;

ALTER TABLE fixed_asset ALTER COLUMN branch_id DROP NOT NULL;
ALTER TABLE fixed_asset ALTER COLUMN cost_center_id DROP NOT NULL;
ALTER TABLE fixed_asset ALTER COLUMN start_month DROP NOT NULL;

ALTER TABLE fixed_asset DROP CONSTRAINT fixed_asset_origin_ck;
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_origin_ck CHECK (origin IN ('CARGA_INICIAL', 'FACTURA'));
ALTER TABLE fixed_asset DROP CONSTRAINT fixed_asset_status_ck;
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_status_ck CHECK (status IN ('PENDIENTE', 'ACTIVO', 'ANULADO'));

ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_invoice_ck CHECK (
  (origin = 'FACTURA') = (invoice_id IS NOT NULL) AND (invoice_id IS NULL) = (invoice_line_no IS NULL)
  AND (origin = 'CARGA_INICIAL' OR opening_accumulated = 0));
-- A completed asset has its location and start month; a pending one none of them (BR-AST-006).
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_completed_ck CHECK (
  (status <> 'ACTIVO' OR (branch_id IS NOT NULL AND cost_center_id IS NOT NULL AND start_month IS NOT NULL))
  AND (status <> 'PENDIENTE'
       OR (branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND start_month IS NULL)));
ALTER TABLE fixed_asset ADD CONSTRAINT fixed_asset_invoice_line_fk FOREIGN KEY (tenant_id, invoice_id, invoice_line_no)
  REFERENCES supplier_invoice_line (tenant_id, invoice_id, line_no);

-- The foreign key's index; also UC-AST-002's invoiceId filter, an invoice's void (its assets locked in id order) and the check below
-- (a line's assets).
CREATE INDEX fixed_asset_invoice_idx ON fixed_asset (tenant_id, invoice_id, invoice_line_no) WHERE invoice_id IS NOT NULL;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION fixed_asset_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT ((NEW.origin = 'FACTURA' AND NEW.status = 'PENDIENTE') OR (NEW.origin = 'CARGA_INICIAL' AND NEW.status = 'ACTIVO')) THEN
      RAISE EXCEPTION 'fixed_asset %: an opening asset starts ACTIVO, an invoice asset PENDIENTE (BR-AST-005, BR-AST-008)', NEW.code
        USING ERRCODE = 'check_violation';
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
    IF OLD.status = 'ACTIVO' AND (NEW.branch_id IS DISTINCT FROM OLD.branch_id
                                  OR NEW.cost_center_id IS DISTINCT FROM OLD.cost_center_id) THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset keeps its branch and cost centre', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'ANULADO' AND (
         NEW.previous_code IS DISTINCT FROM OLD.previous_code OR NEW.description <> OLD.description
         OR NEW.serial IS DISTINCT FROM OLD.serial OR NEW.custodian IS DISTINCT FROM OLD.custodian
         OR NEW.reference IS DISTINCT FROM OLD.reference OR NEW.acquisition_date <> OLD.acquisition_date OR NEW.cost <> OLD.cost
         OR NEW.asset_account_id <> OLD.asset_account_id OR NEW.class_id <> OLD.class_id OR NEW.rate_bp <> OLD.rate_bp
         OR NEW.branch_id IS DISTINCT FROM OLD.branch_id OR NEW.cost_center_id IS DISTINCT FROM OLD.cost_center_id
         OR NEW.business_line_id IS DISTINCT FROM OLD.business_line_id OR NEW.start_month IS DISTINCT FROM OLD.start_month
         OR NEW.opening_accumulated <> OLD.opening_accumulated
         OR NEW.depreciated_through IS DISTINCT FROM OLD.depreciated_through) THEN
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

-- 3 ---------------------------------------------------------------------------------------------------------------------------
-- As in V20261207230000, but a PENDIENTE asset holds the class's asset account as an ACTIVO one does.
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
          WHERE f.tenant_id = OLD.tenant_id AND f.class_id = OLD.id AND f.status IN ('ACTIVO', 'PENDIENTE')) THEN
      RAISE EXCEPTION 'fixed_asset_class %: its asset account does not change while a live asset names it (BR-AST-006)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.rate_bp < OLD.rate_bp AND EXISTS (
         SELECT 1 FROM public.fixed_asset f
          WHERE f.tenant_id = OLD.tenant_id AND f.class_id = OLD.id AND f.status = 'ACTIVO'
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

-- 4 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION fixed_asset_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
  l record;
  units bigint;
  assets int;
  costs bigint;
BEGIN
  -- The row as it stands at commit.
  SELECT * INTO a FROM public.fixed_asset WHERE tenant_id = NEW.tenant_id AND id = NEW.id;
  SELECT il.kind, il.account_id, il.quantity, il.base, i.status, i.invoice_date INTO l
    FROM public.supplier_invoice_line il
    JOIN public.supplier_invoice i ON i.tenant_id = il.tenant_id AND i.id = il.invoice_id
   WHERE il.tenant_id = a.tenant_id AND il.invoice_id = a.invoice_id AND il.line_no = a.invoice_line_no;
  IF NOT FOUND OR l.kind <> 'ACTIVO_FIJO' OR l.account_id <> a.asset_account_id OR l.invoice_date <> a.acquisition_date
     OR l.quantity % 1000 <> 0 OR l.quantity NOT BETWEEN 1000 AND 100000 THEN
    RAISE EXCEPTION 'fixed_asset %: an invoice asset names an ACTIVO_FIJO line of whole units on its account, of its date (BR-AST-005, BR-AST-007)',
      a.code USING ERRCODE = 'check_violation';
  END IF;
  IF (a.status = 'ANULADO') <> (l.status = 'ANULADA') OR (a.status <> 'ANULADO' AND l.status <> 'CONTABILIZADA') THEN
    RAISE EXCEPTION 'fixed_asset %: an invoice asset is ANULADO exactly when its invoice is, and lives only with a posted invoice (BR-AST-005, BR-AST-013)',
      a.code USING ERRCODE = 'check_violation';
  END IF;
  units := l.quantity / 1000;
  SELECT count(*), coalesce(sum(f.cost), 0) INTO assets, costs FROM public.fixed_asset f
   WHERE f.tenant_id = a.tenant_id AND f.invoice_id = a.invoice_id AND f.invoice_line_no = a.invoice_line_no;
  IF assets > units OR (assets = units AND costs <> l.base) THEN
    RAISE EXCEPTION 'fixed_asset %: a line''s assets are at most its units and their costs sum to its base (BR-AST-005)', a.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER fixed_asset_invoice_check_tg
  AFTER INSERT OR UPDATE ON fixed_asset DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.origin = 'FACTURA') EXECUTE FUNCTION fixed_asset_invoice_check();

-- 5 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION supplier_invoice_fixed_asset_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM public.fixed_asset f
              WHERE f.tenant_id = NEW.tenant_id AND f.invoice_id = NEW.id AND f.status <> 'ANULADO') THEN
    RAISE EXCEPTION 'supplier_invoice %: a voided invoice has no live fixed asset (BR-AST-013)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_invoice_fixed_asset_tg
  AFTER UPDATE OF status ON supplier_invoice DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'ANULADA' AND OLD.status IS DISTINCT FROM 'ANULADA')
  EXECUTE FUNCTION supplier_invoice_fixed_asset_check();

-- ---- grants ------------------------------------------------------------------------------------------------------------------
-- The invoice's posting inserts a pending asset (status PENDIENTE, its line); the completion sets its branch and cost centre (the
-- guard refuses that change for an ACTIVO asset).
GRANT INSERT (invoice_id, invoice_line_no, status) ON fixed_asset TO bba_app;
GRANT UPDATE (branch_id, cost_center_id) ON fixed_asset TO bba_app;
