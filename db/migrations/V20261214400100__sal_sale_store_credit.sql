-- A SOCIO credit sale's store-credit plan, V270 build track T-AR, slice A1 (the approved list of 2026-12-14, `T-AR.md`; register R-33,
-- N-31, N-32). Owning module: sales (`sales.sal`). Implements: BR-SAL-046 (the Abarrotes / Souvenirs split frozen at issue, the plan
-- and its turn), UC-SAL-003 A20 (written with the sale), UC-SAL-049 (the plans per invoice); reads `store_credit_matrix`
-- (V20261214400000, owned by partners) only through the application's `partners.api.StoreCreditMatrices`, the matrix id being a
-- plain foreign key.
--
-- sale_store_credit: one row per CREDITO sale of a SOCIO customer, inserted with the sale (a plan of V270's monthly path; slice 20f's
--   sale_payroll_plan stays until A3, which removes it). Columns: the split of the sale's total into Abarrotes (`groceries`),
--   Souvenirs (`souvenirs`) and `other` (cents, summing to the sale's total; each line's amount net of its discount, IVA included, is
--   Abarrotes or Souvenirs by its product's top-level item class AB or SO, the rest is other); `first_month` (the 1st of the month
--   after the sale: Abarrotes is due whole then and the Souvenirs instalments start then); `matrix_id`, `turn` (1 or 2: the
--   associate's open Souvenirs plans at the sale's date plus one) and `instalments` (1 to 120) for the Souvenirs, null while they
--   are pending (no version in force, an amount above the last ceiling, a third purchase: BR-SAL-046, resolved at an emission or by
--   UC-SAL-054, slice A2); `carried` (slice A3's carry-over of a slice 20f plan, never set by A1 or A2).
--   The guard: inserted at version 1 for a live CREDITO sale of a SOCIO customer, the split adding to the total, the customer the
--   sale's, first_month the 1st of the month after the sale; the split, the customer and first_month never change; matrix_id, turn
--   and instalments are set once, together when a version is stamped (a check) and then naming one that is or was in force, while the Souvenirs are pending (souvenirs > 0 and instalments null); `carried` goes
--   false to true once, with the instalments, on a row with no matrix (A3's carry-over; A3 adds "no batch line" to this guard).
--   created_by is the sale's author (the plan is written with the sale and the backfill copies the sale's).
-- Backfill (decision B4): every live SOCIO credit sale gets its row, split from its lines, stamped with no version (Souvenirs
--   pending). The new table's triggers and RLS follow the rows (db/CLAUDE.md, "Migrations"), and FORCE is lifted on the tables read
--   and restored in this migration.

CREATE TABLE sale_store_credit (
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  sale_id       uuid        NOT NULL,
  customer_id   uuid        NOT NULL,
  matrix_id     uuid,
  -- Cents; with other they add up to the sale's total (checked by the guard).
  groceries     bigint      NOT NULL CONSTRAINT sale_store_credit_groceries_ck CHECK (groceries BETWEEN 0 AND 50000000000000),
  souvenirs     bigint      NOT NULL CONSTRAINT sale_store_credit_souvenirs_ck CHECK (souvenirs BETWEEN 0 AND 50000000000000),
  other         bigint      NOT NULL CONSTRAINT sale_store_credit_other_ck CHECK (other BETWEEN 0 AND 50000000000000),
  turn          smallint    CONSTRAINT sale_store_credit_turn_ck CHECK (turn BETWEEN 1 AND 2),
  instalments   smallint    CONSTRAINT sale_store_credit_instalments_ck CHECK (instalments BETWEEN 1 AND 120),
  first_month   date        NOT NULL CONSTRAINT sale_store_credit_first_month_ck
                              CHECK (first_month >= DATE '2026-01-01' AND extract(day FROM first_month) = 1),
  carried       boolean     NOT NULL DEFAULT false,
  created_at    timestamptz NOT NULL DEFAULT now(),
  created_by    uuid        NOT NULL,
  updated_at    timestamptz NOT NULL DEFAULT now(),
  updated_by    uuid,
  version       bigint      NOT NULL DEFAULT 1,
  PRIMARY KEY (tenant_id, sale_id),
  -- Instalments only for Souvenirs; a stamped matrix names its turn and instalments, and a turn is the matrix's. A plan with
  -- instalments and no matrix is one set by hand (slice A2's reconciliation, UC-SAL-054) or carried over (slice A3); the guard lets
  -- only those be set later, never written so.
  CONSTRAINT sale_store_credit_instalments_so_ck CHECK (instalments IS NULL OR souvenirs > 0),
  CONSTRAINT sale_store_credit_matrix_ck CHECK (matrix_id IS NULL OR (turn IS NOT NULL AND instalments IS NOT NULL)),
  CONSTRAINT sale_store_credit_turn_matrix_ck CHECK ((turn IS NULL) = (matrix_id IS NULL)),
  CONSTRAINT sale_store_credit_carried_ck CHECK (NOT carried OR (instalments IS NOT NULL AND matrix_id IS NULL)),
  CONSTRAINT sale_store_credit_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT sale_store_credit_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT sale_store_credit_matrix_fk FOREIGN KEY (tenant_id, matrix_id) REFERENCES store_credit_matrix (tenant_id, id)
);

-- An associate's plans in order (UC-SAL-003 A20's turn: the open Souvenirs plans of the customer; UC-SAL-049's customer filter).
CREATE INDEX sale_store_credit_customer_idx ON sale_store_credit (tenant_id, customer_id, first_month, sale_id);
-- The plans of a month (UC-SAL-049: first_month on or before the month; slice A2's emission).
CREATE INDEX sale_store_credit_month_idx ON sale_store_credit (tenant_id, first_month, sale_id);
-- The matrix foreign key's index.
CREATE INDEX sale_store_credit_matrix_idx ON sale_store_credit (tenant_id, matrix_id) WHERE matrix_id IS NOT NULL;

-- ---- backfill (decision B4) ---------------------------------------------------------------------------------------------------------------

ALTER TABLE sale NO FORCE ROW LEVEL SECURITY;
ALTER TABLE sale_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE customer NO FORCE ROW LEVEL SECURITY;
ALTER TABLE product NO FORCE ROW LEVEL SECURITY;
ALTER TABLE item_class NO FORCE ROW LEVEL SECURITY;

INSERT INTO sale_store_credit (tenant_id, sale_id, customer_id, groceries, souvenirs, other, first_month, created_by)
SELECT s.tenant_id, s.id, s.customer_id,
       coalesce(sum(l.base + l.vat) FILTER (WHERE split_part(k.path, '/', 1) = 'AB'), 0),
       coalesce(sum(l.base + l.vat) FILTER (WHERE split_part(k.path, '/', 1) = 'SO'), 0),
       s.total - coalesce(sum(l.base + l.vat) FILTER (WHERE split_part(k.path, '/', 1) IN ('AB', 'SO')), 0),
       (date_trunc('month', s.sale_date::timestamp) + interval '1 month')::date,
       s.created_by
  FROM sale s
  JOIN customer c ON c.tenant_id = s.tenant_id AND c.id = s.customer_id
  JOIN sale_line l ON l.tenant_id = s.tenant_id AND l.sale_id = s.id
  LEFT JOIN product p ON p.tenant_id = l.tenant_id AND p.id = l.product_id
  LEFT JOIN item_class k ON k.tenant_id = p.tenant_id AND k.id = p.class_id
 WHERE s.condition = 'CREDITO' AND s.status = 'EMITIDA' AND c.segment = 'SOCIO'
 GROUP BY s.tenant_id, s.id, s.customer_id, s.total, s.sale_date, s.created_by;

ALTER TABLE sale FORCE ROW LEVEL SECURITY;
ALTER TABLE sale_line FORCE ROW LEVEL SECURITY;
ALTER TABLE customer FORCE ROW LEVEL SECURITY;
ALTER TABLE product FORCE ROW LEVEL SECURITY;
ALTER TABLE item_class FORCE ROW LEVEL SECURITY;

-- ---- guard ---------------------------------------------------------------------------------------------------------------------------------

-- Whether a matrix version is one that was approved (APROBADA, or REEMPLAZADA since): a plan never names a draft, a version in approval
-- or a discarded one. An invoker function the guard calls as the writer (the budget version's pattern). It takes no lock: an approved version is
-- never changed afterwards but to REEMPLAZADA, which this check also accepts.
CREATE FUNCTION sale_store_credit_matrix_approved(t uuid, m uuid) RETURNS boolean
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT v.status IN ('APROBADA', 'REEMPLAZADA') FROM public.store_credit_matrix v WHERE v.tenant_id = t AND v.id = m
$$;

GRANT EXECUTE ON FUNCTION sale_store_credit_matrix_approved(uuid, uuid) TO bba_app;

CREATE FUNCTION sale_store_credit_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.carried THEN
      RAISE EXCEPTION 'sale_store_credit: a plan is inserted at version 1, not carried' USING ERRCODE = 'check_violation';
    END IF;
    SELECT x.number, x.condition, x.status, x.total, x.sale_date, x.customer_id, c.segment INTO s
      FROM public.sale x JOIN public.customer c ON c.tenant_id = x.tenant_id AND c.id = x.customer_id
     WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.sale_id;
    IF NOT FOUND OR s.condition <> 'CREDITO' OR s.segment <> 'SOCIO' OR s.status <> 'EMITIDA' THEN
      RAISE EXCEPTION 'sale_store_credit: a plan belongs to a live credit sale of a SOCIO customer (BR-SAL-046)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.customer_id <> s.customer_id OR NEW.groceries + NEW.souvenirs + NEW.other <> s.total THEN
      RAISE EXCEPTION 'sale %: the plan''s customer is the sale''s and its split adds up to the total (BR-SAL-046)', s.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.first_month <> (date_trunc('month', s.sale_date::timestamp) + interval '1 month')::date THEN
      RAISE EXCEPTION 'sale %: a plan starts the month after the sale (BR-SAL-046)', s.number USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.matrix_id IS NULL) <> (NEW.instalments IS NULL) THEN
      RAISE EXCEPTION 'sale %: a plan is written stamped with its matrix and instalments, or pending with neither (BR-SAL-046)', s.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.matrix_id IS NOT NULL AND public.sale_store_credit_matrix_approved(NEW.tenant_id, NEW.matrix_id) IS NOT TRUE THEN
      RAISE EXCEPTION 'sale %: the matrix stamped is an approved version (BR-SAL-046)', s.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.tenant_id <> OLD.tenant_id OR NEW.sale_id <> OLD.sale_id OR NEW.customer_id <> OLD.customer_id
     OR NEW.groceries <> OLD.groceries OR NEW.souvenirs <> OLD.souvenirs OR NEW.other <> OLD.other
     OR NEW.first_month <> OLD.first_month OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'sale_store_credit: the split, the customer and the first month never change (BR-SAL-046)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'sale_store_credit: every change raises the version by one' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.matrix_id IS DISTINCT FROM OLD.matrix_id OR NEW.turn IS DISTINCT FROM OLD.turn
     OR NEW.instalments IS DISTINCT FROM OLD.instalments THEN
    -- Set once, while the Souvenirs are pending (BR-SAL-046, decision B3).
    IF OLD.souvenirs = 0 OR OLD.instalments IS NOT NULL OR NEW.instalments IS NULL THEN
      RAISE EXCEPTION 'sale_store_credit: the Souvenirs plan is set once, while pending (BR-SAL-046)' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.matrix_id IS NOT NULL AND public.sale_store_credit_matrix_approved(NEW.tenant_id, NEW.matrix_id) IS NOT TRUE THEN
      RAISE EXCEPTION 'sale_store_credit: the matrix stamped is an approved version (BR-SAL-046)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.carried IS DISTINCT FROM OLD.carried AND (OLD.carried OR NEW.instalments IS NULL OR OLD.instalments IS NOT NULL) THEN
    RAISE EXCEPTION 'sale_store_credit: a plan is carried over once, with its instalments (BR-SAL-046)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_store_credit_guard_tg BEFORE INSERT OR UPDATE ON sale_store_credit
  FOR EACH ROW EXECUTE FUNCTION sale_store_credit_guard();
CREATE TRIGGER sale_store_credit_no_delete_tg BEFORE DELETE ON sale_store_credit FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER sale_store_credit_no_truncate_tg BEFORE TRUNCATE ON sale_store_credit FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants ------------------------------------------------------------------------------------------------------------------

ALTER TABLE sale_store_credit ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_store_credit FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_store_credit_isolation ON sale_store_credit
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-SAL-003 A20 inserts the plan with the sale; slice A2 (an emission, UC-SAL-054) sets the Souvenirs plan; slice A3 (the carry-over)
-- adds `carried` to the update grant with its own migration.
GRANT SELECT ON sale_store_credit TO bba_app;
GRANT INSERT (tenant_id, sale_id, customer_id, matrix_id, groceries, souvenirs, other, turn, instalments, first_month,
              created_at, created_by, updated_at, updated_by)
  ON sale_store_credit TO bba_app;
GRANT UPDATE (matrix_id, turn, instalments, updated_at, updated_by, version) ON sale_store_credit TO bba_app;
