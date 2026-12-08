-- A customer's segment, its employee code and a CUI in place of the NIT (track T-AR, stage 1). Owning module: partners. Implements:
-- BR-CLI-013 (the five segments; the consumer final PUBLICO; ANTERIOR only as migrated; credit only for SOCIO, INSTITUCIONAL and
-- ANTERIOR; a SOCIO's employee code, unique per company), BR-CLI-002 as revised (a NIT, or for a PERSONA a CUI of 13 digits,
-- unique per kind), BR-CLI-007 as revised (the consumer final is PUBLICO, on a NIT, with no employee code), BR-CLI-004 as revised
-- (the segment, the employee code and the id kind are sensitive: the application's decision); UC-CLI-001..004 as revised. Replaces
-- the associate flag of slice 12d (`cli_customer_associate`): an associate is now the segment SOCIO.
--
-- 1. Three columns. `segment` is added with the constant default ANTERIOR, so every existing row reads ANTERIOR without a rewrite
--    of the table, and the default is dropped once the backfill is done: from then on every insert names its segment.
--    `employee_code` (1 to 20 characters, no surrounding spaces) is the company's own employee (SAP) code, unique per company where
--    set. `id_kind` says what `nit` holds: `NIT` (the default, every existing row) or `CUI`.
-- 2. The backfill, one UPDATE: the consumer final becomes PUBLICO and an associate SOCIO; every other customer stays ANTERIOR
--    ("pendiente de clasificar"). customer is under forced RLS, so FORCE is lifted for the statement and restored in this
--    transaction (db/CLAUDE.md, "Tenancy"); customer_guard_tg is disabled for the one UPDATE, since it reads approval_round (still
--    under forced RLS) and refuses any change of the consumer final but its contact details, while this is a data change of the
--    schema's own, not a person's. The version goes up by one on the rows it changes; updated_at and updated_by stay, and no audit
--    event is written: this migration is the record (the stance of `cli_nit_leading_zeros`).
-- 3. The checks, on the backfilled rows: the segments; the consumer final PUBLICO on a NIT with no employee code; credit only for
--    SOCIO, INSTITUCIONAL and ANTERIOR (EMPLEADO and PUBLICO are cash only); a CUI only for the new type PERSONA ("Persona
--    individual"). Restated whole (dropped and added again under their names): `customer_type_ck` (PERSONA added),
--    `customer_nit_ck` (a NIT as before, or a CUI of 13 digits, which may start with 0) and `customer_nit_uq` (now
--    `(tenant_id, id_kind, nit)`: a NIT and a CUI are separate keys).
-- 4. `customer_segment_guard`: ANTERIOR is refused on an insert and on a change to it, for every role but the owner (`bba_owner`),
--    whose seeds and test fixtures may write customers that existed before (as the price tiers' owner exemption, BR-INV-025). The
--    application never sends it (UC-CLI-003, UC-CLI-004). A row may leave ANTERIOR; it never comes back.
-- 5. The associate flag and its check go. Nothing else reads the column: `partners.api.Customers` derives `associate` from the
--    segment until the segment discount (track T-PRICE) replaces that read.
-- 6. `customer_final_consumer_create` names the segment PUBLICO (CREATE OR REPLACE: its owner, its revoked PUBLIC and its no grant
--    to bba_app are kept).
--
-- customer_guard needs no change: it compares the whole row but the contact columns for the consumer final, and the whole row but
-- the status for a change during review, so the new columns are covered by both.
--
-- No index for the segment filter of UC-CLI-001 or its tiles: one company's customers are hundreds, read in a sequential scan of the
-- tenant's rows as the search already is (`cli_customer`'s plans; UC-CLI-001, "Counts"). customer_employee_code_uq serves only the
-- employee code's uniqueness (the constraint and the service's check); the list's search over the code is the same sequential read.

ALTER TABLE customer
  ADD COLUMN segment text NOT NULL DEFAULT 'ANTERIOR',
  ADD COLUMN employee_code text CONSTRAINT customer_employee_code_ck
    CHECK (char_length(employee_code) BETWEEN 1 AND 20 AND employee_code = btrim(employee_code)),
  ADD COLUMN id_kind text NOT NULL DEFAULT 'NIT' CONSTRAINT customer_id_kind_ck CHECK (id_kind IN ('NIT', 'CUI'));

ALTER TABLE customer NO FORCE ROW LEVEL SECURITY;
ALTER TABLE customer DISABLE TRIGGER customer_guard_tg;
UPDATE customer
   SET segment = CASE WHEN final_consumer THEN 'PUBLICO' ELSE 'SOCIO' END,
       version = version + 1
 WHERE final_consumer OR associate;
ALTER TABLE customer ENABLE TRIGGER customer_guard_tg;
ALTER TABLE customer FORCE ROW LEVEL SECURITY;

ALTER TABLE customer ALTER COLUMN segment DROP DEFAULT;

ALTER TABLE customer DROP CONSTRAINT customer_type_ck;
ALTER TABLE customer DROP CONSTRAINT customer_nit_ck;
ALTER TABLE customer DROP CONSTRAINT customer_nit_uq;
ALTER TABLE customer DROP CONSTRAINT customer_associate_ck;
ALTER TABLE customer DROP COLUMN associate;

ALTER TABLE customer
  ADD CONSTRAINT customer_segment_ck CHECK (segment IN ('SOCIO', 'EMPLEADO', 'PUBLICO', 'INSTITUCIONAL', 'ANTERIOR')),
  -- BR-CLI-007, BR-CLI-013: the consumer final is PUBLICO, on a NIT (CF), with no employee code.
  ADD CONSTRAINT customer_segment_cf_ck CHECK (NOT final_consumer OR segment = 'PUBLICO'),
  ADD CONSTRAINT customer_final_consumer_id_ck CHECK (NOT final_consumer OR (id_kind = 'NIT' AND employee_code IS NULL)),
  -- BR-CLI-013: EMPLEADO and PUBLICO are cash only.
  ADD CONSTRAINT customer_segment_credit_ck CHECK (NOT credit_enabled OR segment IN ('SOCIO', 'INSTITUCIONAL', 'ANTERIOR')),
  ADD CONSTRAINT customer_type_ck CHECK (customer_type IN (
    'EMPRESA', 'FUNDACION', 'GOBIERNO', 'OTRO', 'PERSONA', 'CONSUMIDOR_FINAL')),
  -- BR-CLI-002 as revised: a CUI only for a person.
  ADD CONSTRAINT customer_cui_person_ck CHECK (id_kind = 'NIT' OR customer_type = 'PERSONA'),
  -- BR-CLI-002: a NIT without leading zeros (or CF), or a CUI of exactly 13 digits.
  ADD CONSTRAINT customer_nit_ck CHECK (
    (id_kind = 'NIT' AND (nit ~ '^[1-9][0-9]{0,11}[0-9K]$' OR nit = 'CF')) OR (id_kind = 'CUI' AND nit ~ '^[0-9]{13}$')),
  -- BR-CLI-002 (UC-CLI-003 E3, UC-CLI-004 E3): unique per kind.
  ADD CONSTRAINT customer_nit_uq UNIQUE (tenant_id, id_kind, nit);

-- BR-CLI-013: one employee code per company (UC-CLI-003 E3, UC-CLI-004 E3).
CREATE UNIQUE INDEX customer_employee_code_uq ON customer (tenant_id, employee_code) WHERE employee_code IS NOT NULL;

-- BR-CLI-013: ANTERIOR is never chosen, so no row enters it after this migration but by the owner (header, 4).
CREATE FUNCTION customer_segment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.segment = 'ANTERIOR' AND (TG_OP = 'INSERT' OR OLD.segment <> 'ANTERIOR') AND current_user <> 'bba_owner' THEN
    RAISE EXCEPTION 'customer %: ANTERIOR is never chosen, only kept from before (BR-CLI-013)', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER customer_segment_guard_tg
  BEFORE INSERT OR UPDATE OF segment ON customer
  FOR EACH ROW EXECUTE FUNCTION customer_segment_guard();

-- UC-CLI-003 inserts them, UC-CLI-004 changes them.
GRANT INSERT (segment, employee_code, id_kind), UPDATE (segment, employee_code, id_kind) ON customer TO bba_app;

-- BR-CLI-007 as revised: the consumer final is PUBLICO. As in `cli_customer` but for the segment named.
CREATE OR REPLACE FUNCTION customer_final_consumer_create(p_tenant uuid) RETURNS uuid
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  cid uuid;
  num bigint;
  yr  integer;
BEGIN
  IF p_tenant IS NULL OR public.app_current_tenant() IS DISTINCT FROM p_tenant THEN
    RAISE EXCEPTION 'customer_final_consumer_create: bind the tenant % first', p_tenant USING ERRCODE = 'invalid_parameter_value';
  END IF;
  SELECT c.id INTO cid FROM public.customer c WHERE c.tenant_id = p_tenant AND c.final_consumer;
  IF FOUND THEN
    RETURN cid;
  END IF;
  yr := extract(year FROM (now() AT TIME ZONE 'America/Guatemala'))::integer;
  INSERT INTO public.number_sequence (tenant_id, type, year, last_value) VALUES (p_tenant, 'CLI', yr, 1)
  ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = public.number_sequence.last_value + 1
  RETURNING last_value INTO num;
  cid := uuidv7();
  INSERT INTO public.customer (id, tenant_id, code, status, final_consumer, legal_name, nit, customer_type, segment)
  VALUES (cid, p_tenant, format('CLI-%s-%s', yr, CASE WHEN num > 999999 THEN num::text ELSE lpad(num::text, 6, '0') END),
          'ACTIVO', true, 'Consumidor Final', 'CF', 'CONSUMIDOR_FINAL', 'PUBLICO');
  RETURN cid;
END
$$;
