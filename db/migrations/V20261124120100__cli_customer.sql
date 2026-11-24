-- The customers of a company. Owning module: partners. Implements: UC-CLI-001..009; BR-CLI-001 (the status lifecycle, tied to
-- the approval rounds of ADR-0017, amendment 4), BR-CLI-002 (NIT required, normalised and unique; CF only for the consumer
-- final), BR-CLI-003 (credit terms), BR-CLI-007 (one consumer final per company, active without a round, its fiscal, credit and
-- accounting fields fixed), BR-SAL-007 (an exempt customer has its exemption document and validity), BR-NUM-002 (the
-- `CLI-YYYY-NNNNNN` code).
--
-- One row per customer; a customer is never deleted. The status changes only along BR-CLI-001, checked by a trigger for the
-- owner role too, as the supplier's (sup_supplier): ACTIVO only from PENDIENTE_APROBACION with its current round approved, or
-- from INACTIVO; a status under review names an open round; a new round is the only way back to PENDIENTE_VALIDACION; a change
-- of its data during a round is by a person the round records. Which changes start a new round (BR-CLI-004) is the
-- application's: the database lets an ACTIVO customer's NIT change.
--
-- The one exception is the consumer final (BR-CLI-007; ADR-0017, amendment 4, accepted by the user 2026-11-24): the company's one
-- row with final_consumer true has no round, is ACTIVO from its insert, has NIT CF, type CONSUMIDOR_FINAL, credit off, no
-- exemption, the fiscal mark off and no account or dimension of its own (table checks), and after its insert only its trade name
-- and contact details change (the trigger). No other row has NIT CF, type CONSUMIDOR_FINAL or a null round, and final_consumer
-- never changes on any row, so the exception opens no path to ACTIVO for another customer. The application has no grant on
-- final_consumer: only the owner creates a consumer final, through customer_final_consumer_create() below.
--
-- The accounts and the dimensions are composite foreign keys with partial indexes. Standard columns; the version goes up by one
-- on every change. No counter: the list's total is a COUNT under its filters (UC-CLI-001, "Counts").

CREATE TABLE customer (
  id                      uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  code                    text        NOT NULL CONSTRAINT customer_code_ck CHECK (code ~ '^CLI-[0-9]{4}-[0-9]{6,7}$'),
  status                  text        NOT NULL CONSTRAINT customer_status_ck CHECK (status IN (
                                        'PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION', 'ACTIVO', 'RECHAZADO', 'INACTIVO', 'BLOQUEADO')),
  current_round_id        uuid,
  final_consumer          boolean     NOT NULL DEFAULT false,
  legal_name              text        NOT NULL CONSTRAINT customer_legal_name_ck CHECK (char_length(btrim(legal_name)) BETWEEN 1 AND 200),
  trade_name              text        CONSTRAINT customer_trade_name_ck CHECK (char_length(trade_name) <= 200),
  nit                     text        NOT NULL CONSTRAINT customer_nit_ck CHECK (nit ~ '^[0-9]{1,12}[0-9K]$' OR nit = 'CF'),
  customer_type           text        NOT NULL CONSTRAINT customer_type_ck CHECK (customer_type IN (
                                        'EMPRESA', 'FUNDACION', 'GOBIERNO', 'OTRO', 'CONSUMIDOR_FINAL')),
  contact_name            text        CONSTRAINT customer_contact_name_ck CHECK (char_length(contact_name) <= 120),
  email                   text        CONSTRAINT customer_email_ck CHECK (char_length(email) <= 254),
  phone                   text        CONSTRAINT customer_phone_ck CHECK (char_length(phone) <= 30),
  address                 text        CONSTRAINT customer_address_ck CHECK (char_length(address) <= 300),
  fiscal_verified         boolean     NOT NULL DEFAULT false,
  credit_enabled          boolean     NOT NULL DEFAULT false,
  credit_limit            bigint      NOT NULL DEFAULT 0 CONSTRAINT customer_credit_limit_ck CHECK (credit_limit BETWEEN 0 AND 99999999999),
  credit_days             integer     NOT NULL DEFAULT 0 CONSTRAINT customer_credit_days_ck CHECK (credit_days BETWEEN 0 AND 365),
  vat_exempt              boolean     NOT NULL DEFAULT false,
  exemption_document      text        CONSTRAINT customer_exemption_document_ck CHECK (char_length(btrim(exemption_document)) BETWEEN 1 AND 60),
  exemption_valid_until   date,
  receivables_account_id  uuid,
  sales_account_id        uuid,
  vat_debit_account_id    uuid,
  default_branch_id       uuid,
  cost_center_id          uuid,
  business_line_id        uuid,
  project_id              uuid,
  stop_reason             text        CONSTRAINT customer_stop_reason_ck CHECK (char_length(btrim(stop_reason)) BETWEEN 1 AND 500),
  stopped_at              timestamptz,
  stopped_by              uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT customer_stopped_ck CHECK (
    (status IN ('INACTIVO', 'BLOQUEADO')) = (stop_reason IS NOT NULL AND stopped_at IS NOT NULL)),
  -- BR-CLI-003: on credit, a limit and days above zero; on cash, both zero.
  CONSTRAINT customer_credit_ck CHECK (
    (credit_enabled AND credit_limit > 0 AND credit_days > 0) OR (NOT credit_enabled AND credit_limit = 0 AND credit_days = 0)),
  -- BR-SAL-007: an exempt customer has its exemption document and validity; one that is not exempt has neither.
  CONSTRAINT customer_exemption_ck CHECK (
    vat_exempt = (exemption_document IS NOT NULL) AND vat_exempt = (exemption_valid_until IS NOT NULL)),
  -- BR-CLI-007: the consumer final, and only it, has no round, NIT CF and type CONSUMIDOR_FINAL, and it is always ACTIVO on cash,
  -- not exempt, not marked verified, with no account or dimension of its own.
  CONSTRAINT customer_final_consumer_round_ck CHECK (final_consumer = (current_round_id IS NULL)),
  CONSTRAINT customer_final_consumer_nit_ck CHECK (final_consumer = (nit = 'CF')),
  CONSTRAINT customer_final_consumer_type_ck CHECK (final_consumer = (customer_type = 'CONSUMIDOR_FINAL')),
  CONSTRAINT customer_final_consumer_shape_ck CHECK (NOT final_consumer OR (
    status = 'ACTIVO' AND NOT credit_enabled AND NOT vat_exempt AND NOT fiscal_verified
    AND receivables_account_id IS NULL AND sales_account_id IS NULL AND vat_debit_account_id IS NULL
    AND default_branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL)),
  CONSTRAINT customer_tenant_id_uq UNIQUE (tenant_id, id),
  -- The default sort and the lookup by code.
  CONSTRAINT customer_code_uq UNIQUE (tenant_id, code),
  -- BR-CLI-002 (UC-CLI-003 E3, UC-CLI-004 E3).
  CONSTRAINT customer_nit_uq UNIQUE (tenant_id, nit),
  CONSTRAINT customer_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT customer_receivables_account_fk FOREIGN KEY (tenant_id, receivables_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT customer_sales_account_fk FOREIGN KEY (tenant_id, sales_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT customer_vat_debit_account_fk FOREIGN KEY (tenant_id, vat_debit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT customer_default_branch_fk FOREIGN KEY (tenant_id, default_branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT customer_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT customer_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT customer_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);

-- BR-CLI-007: one consumer final per company. customer_nit_uq with customer_final_consumer_nit_ck already implies it (a second
-- consumer final is refused by the NIT first); kept because it states the rule the use case names (db-reviewer 2026-11-24, INFO-3).
CREATE UNIQUE INDEX customer_final_consumer_uq ON customer (tenant_id) WHERE final_consumer;
-- The status filter of the list and its counts, in code order (UC-CLI-001: the tiles and the tray).
CREATE INDEX customer_status_idx ON customer (tenant_id, status, code);
-- Foreign-key indexes.
CREATE INDEX customer_round_idx ON customer (tenant_id, current_round_id) WHERE current_round_id IS NOT NULL;
CREATE INDEX customer_receivables_account_idx ON customer (tenant_id, receivables_account_id) WHERE receivables_account_id IS NOT NULL;
CREATE INDEX customer_sales_account_idx ON customer (tenant_id, sales_account_id) WHERE sales_account_id IS NOT NULL;
CREATE INDEX customer_vat_debit_account_idx ON customer (tenant_id, vat_debit_account_id) WHERE vat_debit_account_id IS NOT NULL;
CREATE INDEX customer_default_branch_idx ON customer (tenant_id, default_branch_id) WHERE default_branch_id IS NOT NULL;
CREATE INDEX customer_cost_center_idx ON customer (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX customer_business_line_idx ON customer (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX customer_project_idx ON customer (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- BR-CLI-001 and BR-CLI-007, for the owner too. id, tenant, code and final_consumer never change; the version goes up by one.
-- The consumer final changes only its trade name and contact details. Any other customer: the current round must be its own; a
-- status under review names an open round (PENDIENTE_APROBACION a validated one); ACTIVO is reached from PENDIENTE_APROBACION
-- with the round approved, or from INACTIVO; RECHAZADO with the round rejected; INACTIVO and BLOQUEADO only from ACTIVO;
-- PENDIENTE_VALIDACION from another status only with a new round.
CREATE FUNCTION customer_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  validated boolean;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code OR NEW.final_consumer <> OLD.final_consumer THEN
      RAISE EXCEPTION 'customer %: id, tenant, code and final_consumer never change', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'customer %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  -- BR-CLI-007: the consumer final. Its shape is kept by the table checks; after its insert only these columns change.
  IF NEW.final_consumer THEN
    IF TG_OP = 'UPDATE'
       AND (to_jsonb(NEW) - ARRAY['trade_name', 'contact_name', 'phone', 'email', 'address', 'updated_at', 'updated_by', 'version'])
           IS DISTINCT FROM
           (to_jsonb(OLD) - ARRAY['trade_name', 'contact_name', 'phone', 'email', 'address', 'updated_at', 'updated_by', 'version']) THEN
      RAISE EXCEPTION 'customer %: the consumer final changes only its trade name and contact details (BR-CLI-007)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  SELECT subject_type, subject_id, status INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'CUSTOMER' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'customer %: the current round is not this customer''s', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND r.status <> 'OPEN' THEN
    RAISE EXCEPTION 'customer %: a customer under review has an open round', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'PENDIENTE_APROBACION' THEN
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'VALIDATE') INTO validated;
    IF NOT validated THEN
      RAISE EXCEPTION 'customer %: awaiting approval only after validation', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_VALIDACION' THEN
      RAISE EXCEPTION 'customer %: a new customer waits for review', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    -- Its first round, submitted and not yet validated.
    IF NOT EXISTS (SELECT 1 FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id AND number = 1)
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT')
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'customer %: a new customer names its first round, just submitted', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.current_round_id <> OLD.current_round_id AND NEW.status <> 'PENDIENTE_VALIDACION' THEN
    RAISE EXCEPTION 'customer %: a new round starts at PENDIENTE_VALIDACION', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-002: a change of the customer's data during its round is by someone the round knows (its submitter or an editor), so
  -- segregation can bar them; the application records the EDIT step before the change.
  IF OLD.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND NEW.current_round_id = OLD.current_round_id
     AND (to_jsonb(NEW) - ARRAY['status', 'updated_at', 'updated_by', 'version'])
         IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'updated_at', 'updated_by', 'version'])
     AND NOT EXISTS (SELECT 1 FROM public.approval_step
                      WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind IN ('SUBMIT', 'EDIT')
                        AND actor_id = NEW.updated_by) THEN
    RAISE EXCEPTION 'customer %: a change during review is recorded in the round first (BR-APR-002)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IS DISTINCT FROM OLD.status THEN
    IF NEW.status = 'PENDIENTE_VALIDACION' AND NEW.current_round_id = OLD.current_round_id THEN
      RAISE EXCEPTION 'customer %: back to review only with a new round', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'PENDIENTE_APROBACION' AND OLD.status <> 'PENDIENTE_VALIDACION' THEN
      RAISE EXCEPTION 'customer %: awaiting approval only from review', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'ACTIVO' AND NOT (
         (OLD.status = 'PENDIENTE_APROBACION' AND r.status = 'APPROVED')
         OR (OLD.status = 'INACTIVO' AND NEW.current_round_id = OLD.current_round_id AND r.status = 'APPROVED')) THEN
      RAISE EXCEPTION 'customer %: ACTIVO only by approval or from INACTIVO', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'RECHAZADO' AND NOT (OLD.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND r.status = 'REJECTED') THEN
      RAISE EXCEPTION 'customer %: RECHAZADO only by a rejection', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status IN ('INACTIVO', 'BLOQUEADO') AND OLD.status <> 'ACTIVO' THEN
      RAISE EXCEPTION 'customer %: only an active customer is stopped', OLD.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER customer_guard_tg
  BEFORE INSERT OR UPDATE ON customer
  FOR EACH ROW EXECUTE FUNCTION customer_guard();

-- A customer is never deleted (BR-CLI-001), for the owner too.
CREATE TRIGGER customer_no_delete_tg BEFORE DELETE ON customer FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER customer_no_truncate_tg BEFORE TRUNCATE ON customer FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE customer ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_isolation ON customer
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-CLI-003 inserts; UC-CLI-004..009 update every column but the id, the tenant, the code, final_consumer and the creation;
-- nothing deletes. No grant on final_consumer: the application never creates or names a consumer final (BR-CLI-007).
GRANT SELECT ON customer TO bba_app;
GRANT INSERT (id, tenant_id, code, status, current_round_id, legal_name, trade_name, nit, customer_type, contact_name, email,
  phone, address, fiscal_verified, credit_enabled, credit_limit, credit_days, vat_exempt, exemption_document,
  exemption_valid_until, receivables_account_id, sales_account_id, vat_debit_account_id, default_branch_id, cost_center_id,
  business_line_id, project_id, created_at, created_by, updated_at, updated_by) ON customer TO bba_app;
GRANT UPDATE (status, current_round_id, legal_name, trade_name, nit, customer_type, contact_name, email, phone, address,
  fiscal_verified, credit_enabled, credit_limit, credit_days, vat_exempt, exemption_document, exemption_valid_until,
  receivables_account_id, sales_account_id, vat_debit_account_id, default_branch_id, cost_center_id, business_line_id,
  project_id, stop_reason, stopped_at, stopped_by, updated_at, updated_by, version) ON customer TO bba_app;

-- BR-CLI-007: the company's consumer final, created with the company (UseCase-CLI.md, "Entities"). Called by the owner only: the
-- demo seeds, the partners test fixtures that make a company and, later, the company's creation (UC-ORG, not written). The
-- tenant must be the one bound (RLS is forced for the owner too); the function never binds one itself. It takes the next number
-- of the company's CLI series for the year of today in Guatemala, like any customer, and does nothing but answer the existing
-- id when the company has one. An invoker function, not a definer: no grant to bba_app.
CREATE FUNCTION customer_final_consumer_create(p_tenant uuid) RETURNS uuid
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
  INSERT INTO public.customer (id, tenant_id, code, status, final_consumer, legal_name, nit, customer_type)
  VALUES (cid, p_tenant, format('CLI-%s-%s', yr, CASE WHEN num > 999999 THEN num::text ELSE lpad(num::text, 6, '0') END),
          'ACTIVO', true, 'Consumidor Final', 'CF', 'CONSUMIDOR_FINAL');
  RETURN cid;
END
$$;

REVOKE ALL ON FUNCTION customer_final_consumer_create(uuid) FROM PUBLIC;

-- Plans (2026-11-24, a scratch database with 505 and 510 customers in two tenants in every status, ANALYZEd, as bba_app with the
-- tenant bound): the default page reads customer_code_uq, 0.16 ms; the review queue (status PENDIENTE_VALIDACION) reads
-- customer_status_idx in code order, 0.09 ms; the tiles' counts are a sequential read of the tenant's rows, 0.34 ms for all and
-- 0.09 ms for the stopped ones (the planner prefers it at this size); sorting by legal name is a top-N heap sort of the tenant's
-- rows, 0.25 ms (the recorded exception of UC-SUP-001); the search (four folded columns) 1.3 ms with no match and its count
-- 1.4 ms, sequential: within budget to about 20 000 customers per tenant, as the suppliers'; the NIT check an index-only scan of
-- customer_nit_uq, 0.03 ms; the lock by id customer_tenant_id_uq, 0.1 ms; the account and dimension foreign-key checks their
-- partial indexes.
