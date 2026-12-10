-- The discount per customer segment replaces the associate discount (T-PRICE stage 5, R-14 b; user answers 2026-12-08).
-- Owning module: inventory. Implements: BR-SAL-024 as rewritten (a rate per segment, 0 to 5 000 bp, set by `sale_price.update` with a
-- reason and kept in a history), BR-INV-026 as revised (4-L a: the store-segment price is the one at the higher of the SOCIO's and the
-- EMPLEADO's rates); UC-INV-027, UC-INV-028, UC-INV-023.
--
-- price_setting         `associate_discount_bp` is renamed `socio_bp` (the associate was the SOCIO: every company keeps its rate, no
--                       backfill, no guard to cross) and two columns join it, `empleado_bp` and `institucional_bp`, 0 until a company sets
--                       them. The defaults without a row are 500 / 0 / 0 (the application's). PUBLICO and ANTERIOR have no rate. The
--                       sale reads the three rates (BR-SAL-024); the price list the higher of the first two.
-- price_setting_change  one row per change of one segment's rate: the segment, the rate before and after, the reason (5 to 200
--                       characters), who and when. Append-only for every role, the owner too (no update, delete or truncate), and it is
--                       the "versioned with a reason" of R-14 b. A change of a rate with no row of its own in the same transaction is
--                       refused at commit (price_setting_history_tg, the pattern of margin_light_rule_history_tg), for every role but
--                       the owner (seeds and fixtures).
--
-- Rates changed before this migration have no history row: their record is the audit log's `price_setting.update` events.
--
-- Standard columns: price_setting keeps its full set. price_setting_change is a record written once (`changed_by`, `changed_at`), as
-- product_price_change and margin_light_rule_change.
--
-- Reads: UC-INV-027 lists the latest changes of a company, newest first (price_setting_change_changed_idx); the sale and the price list
-- read the one price_setting row by its unique tenant key.

ALTER TABLE price_setting RENAME COLUMN associate_discount_bp TO socio_bp;
ALTER TABLE price_setting RENAME CONSTRAINT price_setting_associate_ck TO price_setting_socio_ck;
ALTER TABLE price_setting
  ADD COLUMN empleado_bp      integer NOT NULL DEFAULT 0 CONSTRAINT price_setting_empleado_ck CHECK (empleado_bp BETWEEN 0 AND 5000),
  ADD COLUMN institucional_bp integer NOT NULL DEFAULT 0 CONSTRAINT price_setting_institucional_ck CHECK (institucional_bp BETWEEN 0 AND 5000);

-- The renamed column keeps its grants; the new ones need theirs.
GRANT INSERT (empleado_bp, institucional_bp) ON price_setting TO bba_app;
GRANT UPDATE (empleado_bp, institucional_bp) ON price_setting TO bba_app;

-- ---- price_setting_change -----------------------------------------------------------------------------------------------------

CREATE TABLE price_setting_change (
  id          uuid        PRIMARY KEY,
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  segment     text        NOT NULL CONSTRAINT price_setting_change_segment_ck CHECK (segment IN ('SOCIO', 'EMPLEADO', 'INSTITUCIONAL')),
  before_bp   integer     NOT NULL CONSTRAINT price_setting_change_before_ck CHECK (before_bp BETWEEN 0 AND 5000),
  after_bp    integer     NOT NULL CONSTRAINT price_setting_change_after_ck CHECK (after_bp BETWEEN 0 AND 5000),
  reason      text        NOT NULL CONSTRAINT price_setting_change_reason_ck
                            CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 5 AND 200
                                   AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  changed_by  uuid        NOT NULL,
  changed_at  timestamptz NOT NULL,
  -- A change changes something.
  CONSTRAINT price_setting_change_changes_ck CHECK (before_bp <> after_bp)
);

-- UC-INV-027's history, newest first.
CREATE INDEX price_setting_change_changed_idx ON price_setting_change (tenant_id, changed_at DESC, id DESC);

CREATE FUNCTION price_setting_change_refuse() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'price_setting_change: a history row is never changed or deleted (BR-SAL-024)' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER price_setting_change_append_only_tg BEFORE UPDATE OR DELETE ON price_setting_change
  FOR EACH ROW EXECUTE FUNCTION price_setting_change_refuse();
CREATE TRIGGER price_setting_change_no_truncate_tg BEFORE TRUNCATE ON price_setting_change
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE price_setting_change ENABLE ROW LEVEL SECURITY;
ALTER TABLE price_setting_change FORCE ROW LEVEL SECURITY;
CREATE POLICY price_setting_change_isolation ON price_setting_change
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON price_setting_change TO bba_app;
GRANT INSERT (id, tenant_id, segment, before_bp, after_bp, reason, changed_by, changed_at) ON price_setting_change TO bba_app;

-- ---- the record proved at commit (BR-SAL-024) ---------------------------------------------------------------------------------

-- Each segment whose rate differs from what the row held before (the defaults 500 / 0 / 0 for an insert) has a history row of this
-- transaction that records exactly that change.
CREATE FUNCTION price_setting_change_required() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  seg  text;
  was  integer;
  now_ integer;
BEGIN
  IF current_user = 'bba_owner' THEN
    RETURN NULL;
  END IF;
  FOREACH seg IN ARRAY ARRAY['SOCIO', 'EMPLEADO', 'INSTITUCIONAL'] LOOP
    now_ := CASE seg WHEN 'SOCIO' THEN NEW.socio_bp WHEN 'EMPLEADO' THEN NEW.empleado_bp ELSE NEW.institucional_bp END;
    IF TG_OP = 'INSERT' THEN
      was := CASE seg WHEN 'SOCIO' THEN 500 ELSE 0 END;
    ELSE
      was := CASE seg WHEN 'SOCIO' THEN OLD.socio_bp WHEN 'EMPLEADO' THEN OLD.empleado_bp ELSE OLD.institucional_bp END;
    END IF;
    IF now_ <> was AND NOT EXISTS (
         SELECT 1 FROM public.price_setting_change c
          WHERE c.tenant_id = NEW.tenant_id AND c.segment = seg AND c.before_bp = was AND c.after_bp = now_
            AND c.xmin = pg_current_xact_id()::xid) THEN
      RAISE EXCEPTION 'price_setting: the % rate changed without its history row (BR-SAL-024)', seg USING ERRCODE = 'check_violation';
    END IF;
  END LOOP;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER price_setting_history_tg
  AFTER INSERT OR UPDATE ON price_setting DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION price_setting_change_required();
