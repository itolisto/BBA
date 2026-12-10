-- An asset is not voided while an approved authorisation of its sale is in force (slice 19c's follow-up, small item 3 of the plan of
-- 2026-12-10). Owning module: assets. Implements: BR-AST-016 and BR-AST-017 (an authorisation of a sale in force counts as a movement
-- waiting, and no asset is voided while a movement of it waits). After V20261209004100__ast_fixed_asset_sale, whose fixed_asset_guard is
-- restated here from its live text (no later migration rewrote it; V20261209004300 restated fixed_asset_movement_guard only) with one
-- block added after the void-while-waiting check: the application already refused it (UC-AST-005 E14, through
-- AssetMovements.pendingOf), and the database now refuses it too, whoever writes. The void's date is NEW.voided_at in America/Guatemala,
-- the same business date the application reads from its clock, and never the SQL clock (backend/CLAUDE.md, "Time").
--
-- No table, column, index or grant changes. The lookup reads fixed_asset_movement by (tenant_id, asset_id) through
-- fixed_asset_movement_asset_idx (an asset has a handful of movements).
--
-- No back-fill: the function runs on later writes only, and an asset voided before it is ANULADO, which never changes again.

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
    -- BR-AST-016, BR-AST-017: nor while an approved authorisation of its sale is in force on the void's business date (it counts as a
    -- movement waiting). The date is the void's own voided_at in Guatemala, never the SQL clock; a CANCELADO or ANULADO one, or one
    -- that lapsed before that date, does not hold it.
    IF NEW.status = 'ANULADO' AND EXISTS (
         SELECT 1 FROM public.fixed_asset_movement x
          WHERE x.tenant_id = OLD.tenant_id AND x.asset_id = OLD.id AND x.kind = 'VENTA' AND x.status = 'APROBADO'
            AND x.authorized_until >= (NEW.voided_at AT TIME ZONE 'America/Guatemala')::date) THEN
      RAISE EXCEPTION 'fixed_asset %: an asset is not voided while an authorisation of its sale is in force (BR-AST-016, BR-AST-017)',
        OLD.code USING ERRCODE = 'check_violation';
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
