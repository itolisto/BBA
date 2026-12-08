-- An institutional customer's contracts (track T-AR, stage 4). Owning module: partners (package partners.cli). Implements:
-- UC-CLI-015 (replace an institutional customer's contracts), UC-CLI-002 (the customer's page shows them); BR-CLI-016.
--
-- customer_contract: the contracts of a customer of segment INSTITUCIONAL (V231's `ar-contracts`): a reference unique per customer
-- ignoring case, a unit or plate, optionally a business line and the dates it is valid from and to. The set is replaced whole by
-- UC-CLI-015 under the customer's lock (FOR UPDATE, UC-CLI-004's), outside the approval round; a contract kept by its reference
-- keeps its row and its version rises. Until slice 21 bills a contract nothing references one, so a contract left out of the set
-- is deleted (its audit event keeps it); from slice 21 it is ended instead (BR-CLI-016).
--
-- The guard: a contract is inserted, changed or deleted only while its customer is INSTITUCIONAL. A customer that leaves the
-- segment keeps its contracts, read only (BR-CLI-016); customer.segment is UC-CLI-004's and this migration leaves it alone. The
-- guard reads the customer as the invoker (bba_app reads customer); the service has the customer locked FOR UPDATE before it
-- writes, so the segment it reads cannot change under it. customer_id is never updated (no update grant).
--
-- No customer constraint is restated here.

CREATE TABLE customer_contract (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  customer_id       uuid        NOT NULL,
  -- One line, no control character (V231 L28385).
  reference         text        NOT NULL CONSTRAINT customer_contract_reference_ck
                                  CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 40
                                         AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  -- "Unidad / placa".
  unit              text        NOT NULL CONSTRAINT customer_contract_unit_ck
                                  CHECK (btrim(unit) = unit AND char_length(unit) BETWEEN 1 AND 60
                                         AND unit !~ '[\x01-\x1f\x7f-\x9f]'),
  business_line_id  uuid,
  valid_from        date,
  valid_to          date,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT customer_contract_dates_ck CHECK (valid_to IS NULL OR valid_from IS NULL OR valid_to >= valid_from),
  CONSTRAINT customer_contract_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT customer_contract_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id)
);

-- BR-CLI-016: the reference unique per customer ignoring case. Also the foreign key's index on the customer, and the read of a
-- customer's contracts (UC-CLI-002, UC-CLI-015) by its leading columns.
CREATE UNIQUE INDEX customer_contract_reference_uq ON customer_contract (tenant_id, customer_id, lower(reference));

-- The business line's foreign key (a value's inactivation or deletion looks its users up).
CREATE INDEX customer_contract_business_line_idx ON customer_contract (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;

CREATE FUNCTION customer_contract_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  row_tenant   uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END;
  row_customer uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.customer_id ELSE NEW.customer_id END;
  seg          text;
BEGIN
  IF TG_OP = 'UPDATE' AND (NEW.customer_id IS DISTINCT FROM OLD.customer_id OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id) THEN
    RAISE EXCEPTION 'customer_contract %: a contract stays with its customer (BR-CLI-016)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.version IS DISTINCT FROM OLD.version + 1 THEN
    RAISE EXCEPTION 'customer_contract %: every change raises the version by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  SELECT c.segment INTO seg FROM public.customer c WHERE c.tenant_id = row_tenant AND c.id = row_customer;
  IF seg IS DISTINCT FROM 'INSTITUCIONAL' THEN
    RAISE EXCEPTION 'customer_contract: only an INSTITUCIONAL customer''s contracts are written (BR-CLI-016)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TRIGGER customer_contract_guard_tg
  BEFORE INSERT OR UPDATE OR DELETE ON customer_contract
  FOR EACH ROW EXECUTE FUNCTION customer_contract_guard();
CREATE TRIGGER customer_contract_no_truncate_tg BEFORE TRUNCATE ON customer_contract FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants -------------------------------------------------------------------------------------------
ALTER TABLE customer_contract ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_contract FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_contract_isolation ON customer_contract
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, DELETE ON customer_contract TO bba_app;
GRANT INSERT (id, tenant_id, customer_id, reference, unit, business_line_id, valid_from, valid_to, created_at, created_by, updated_at,
  updated_by, version) ON customer_contract TO bba_app;
GRANT UPDATE (reference, unit, business_line_id, valid_from, valid_to, updated_at, updated_by, version) ON customer_contract TO bba_app;
