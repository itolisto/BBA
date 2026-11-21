-- The suppliers of a company. Owning module: partners. Implements: UC-SUP-001..009; BR-SUP-003 (the status lifecycle, tied to
-- the approval rounds of ADR-0017), BR-SUP-007 (NIT required, normalised and unique), BR-SUP-008 (the codes of the tax
-- regimes), BR-NUM-002 (the `PRV-YYYY-NNNNNN` code).
--
-- One row per supplier; a supplier is never deleted. The status changes only along BR-SUP-003, checked by a trigger for the
-- owner role too: ACTIVO only from PENDIENTE_APROBACION with its current round approved, or from INACTIVO; a status under
-- review names an open round; a new round is the only way back to PENDIENTE_VALIDACION; a change of its data during a round is
-- by a person the round records. Which changes start a new round (BR-SUP-001) is the application's: the database lets an
-- ACTIVO supplier's NIT change. The accounts and the cost centre are
-- composite foreign keys with partial indexes. Standard columns; the version goes up by one on every change.

CREATE TABLE supplier (
  id                              uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id                       uuid        NOT NULL REFERENCES tenant (id),
  code                            text        NOT NULL CONSTRAINT supplier_code_ck CHECK (code ~ '^PRV-[0-9]{4}-[0-9]{6,7}$'),
  status                          text        NOT NULL CONSTRAINT supplier_status_ck CHECK (status IN (
                                                'PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION', 'ACTIVO', 'RECHAZADO', 'INACTIVO', 'BLOQUEADO')),
  current_round_id                uuid        NOT NULL,
  legal_name                      text        NOT NULL CONSTRAINT supplier_legal_name_ck CHECK (char_length(btrim(legal_name)) BETWEEN 1 AND 200),
  trade_name                      text        CONSTRAINT supplier_trade_name_ck CHECK (char_length(trade_name) <= 200),
  nit                             text        NOT NULL CONSTRAINT supplier_nit_ck CHECK (nit ~ '^[0-9]{1,12}[0-9K]$'),
  description                     text        CONSTRAINT supplier_description_ck CHECK (char_length(description) <= 500),
  products                        text        CONSTRAINT supplier_products_ck CHECK (char_length(products) <= 500),
  contact_name                    text        CONSTRAINT supplier_contact_name_ck CHECK (char_length(contact_name) <= 120),
  email                           text        CONSTRAINT supplier_email_ck CHECK (char_length(email) <= 254),
  phone                           text        CONSTRAINT supplier_phone_ck CHECK (char_length(phone) <= 30),
  address                         text        CONSTRAINT supplier_address_ck CHECK (char_length(address) <= 300),
  legal_docs_reviewed             boolean     NOT NULL DEFAULT false,
  due_diligence_done              boolean     NOT NULL DEFAULT false,
  conflict_of_interest_reviewed   boolean     NOT NULL DEFAULT false,
  fiscal_verified                 boolean     NOT NULL DEFAULT false,
  bank_verified                   boolean     NOT NULL DEFAULT false,
  isr_regime                      text        NOT NULL CONSTRAINT supplier_isr_regime_ck CHECK (isr_regime IN (
                                                'UTILIDADES', 'OPCIONAL_SIMPLIFICADO', 'PEQUENO', 'EXENTO', 'NO_RESIDENTE', 'OTRO')),
  vat_regime                      text        NOT NULL CONSTRAINT supplier_vat_regime_ck CHECK (vat_regime IN ('GENERAL_12', 'PEQUENO', 'EXENTO')),
  isr_withholding_mode            text        NOT NULL CONSTRAINT supplier_isr_withholding_mode_ck CHECK (isr_withholding_mode IN ('NO_APLICA', 'AUTO', 'MANUAL')),
  isr_paid_directly               boolean     NOT NULL DEFAULT false,
  usual_purchase_type             text        NOT NULL CONSTRAINT supplier_usual_purchase_type_ck CHECK (usual_purchase_type IN ('INVENTARIO', 'ACTIVO', 'GASTO')),
  suggested_cost_center_id        uuid,
  debit_account_id                uuid,
  vat_credit_account_id           uuid,
  payables_account_id             uuid,
  isr_withheld_account_id         uuid,
  payment_account_id              uuid,
  credit_limit                    bigint      NOT NULL DEFAULT 0 CONSTRAINT supplier_credit_limit_ck CHECK (credit_limit BETWEEN 0 AND 99999999999),
  credit_days                     integer     NOT NULL DEFAULT 30 CONSTRAINT supplier_credit_days_ck CHECK (credit_days BETWEEN 0 AND 365),
  currency                        text        NOT NULL CONSTRAINT supplier_currency_ck CHECK (currency IN ('GTQ', 'USD')),
  payment_method                  text        NOT NULL CONSTRAINT supplier_payment_method_ck CHECK (payment_method IN ('TRANSFERENCIA', 'ACH', 'CHEQUE', 'ELECTRONICO')),
  bank_name                       text        CONSTRAINT supplier_bank_name_ck CHECK (char_length(bank_name) <= 80),
  bank_account_type               text        NOT NULL CONSTRAINT supplier_bank_account_type_ck CHECK (bank_account_type IN ('MONETARIA', 'AHORRO')),
  bank_account_number             text        CONSTRAINT supplier_bank_account_number_ck CHECK (char_length(bank_account_number) <= 40),
  beneficiary                     text        CONSTRAINT supplier_beneficiary_ck CHECK (char_length(beneficiary) <= 200),
  stop_reason                     text        CONSTRAINT supplier_stop_reason_ck CHECK (char_length(btrim(stop_reason)) BETWEEN 1 AND 500),
  stopped_at                      timestamptz,
  stopped_by                      uuid,
  created_at                      timestamptz NOT NULL DEFAULT now(),
  created_by                      uuid,
  updated_at                      timestamptz NOT NULL DEFAULT now(),
  updated_by                      uuid,
  version                         bigint      NOT NULL DEFAULT 1,
  CONSTRAINT supplier_stopped_ck CHECK (
    (status IN ('INACTIVO', 'BLOQUEADO')) = (stop_reason IS NOT NULL AND stopped_at IS NOT NULL)),
  CONSTRAINT supplier_tenant_id_uq UNIQUE (tenant_id, id),
  -- The default sort and the lookup by code.
  CONSTRAINT supplier_code_uq UNIQUE (tenant_id, code),
  -- BR-SUP-007; also the lookup by NIT of the SAT import (UC-INT, later).
  CONSTRAINT supplier_nit_uq UNIQUE (tenant_id, nit),
  CONSTRAINT supplier_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT supplier_cost_center_fk FOREIGN KEY (tenant_id, suggested_cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT supplier_debit_account_fk FOREIGN KEY (tenant_id, debit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_vat_credit_account_fk FOREIGN KEY (tenant_id, vat_credit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_payables_account_fk FOREIGN KEY (tenant_id, payables_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_isr_withheld_account_fk FOREIGN KEY (tenant_id, isr_withheld_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_payment_account_fk FOREIGN KEY (tenant_id, payment_account_id) REFERENCES account (tenant_id, id)
);

-- The status filter of the list and its counts (UC-SUP-001), in code order.
CREATE INDEX supplier_status_idx ON supplier (tenant_id, status, code);
-- Foreign-key indexes.
CREATE INDEX supplier_round_idx ON supplier (tenant_id, current_round_id);
CREATE INDEX supplier_cost_center_idx ON supplier (tenant_id, suggested_cost_center_id) WHERE suggested_cost_center_id IS NOT NULL;
CREATE INDEX supplier_debit_account_idx ON supplier (tenant_id, debit_account_id) WHERE debit_account_id IS NOT NULL;
CREATE INDEX supplier_vat_credit_account_idx ON supplier (tenant_id, vat_credit_account_id) WHERE vat_credit_account_id IS NOT NULL;
CREATE INDEX supplier_payables_account_idx ON supplier (tenant_id, payables_account_id) WHERE payables_account_id IS NOT NULL;
CREATE INDEX supplier_isr_withheld_account_idx ON supplier (tenant_id, isr_withheld_account_id) WHERE isr_withheld_account_id IS NOT NULL;
CREATE INDEX supplier_payment_account_idx ON supplier (tenant_id, payment_account_id) WHERE payment_account_id IS NOT NULL;

-- BR-SUP-003, for the owner too. The current round must be this supplier's; a status under review names an open round
-- (PENDIENTE_APROBACION a validated one); ACTIVO is reached from PENDIENTE_APROBACION with the round approved, or from INACTIVO;
-- RECHAZADO with the round rejected; INACTIVO and BLOQUEADO only from ACTIVO; PENDIENTE_VALIDACION from another status only
-- with a new round. id, tenant and code never change; the version goes up by one.
CREATE FUNCTION supplier_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  validated boolean;
BEGIN
  SELECT subject_type, subject_id, status INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SUPPLIER' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'supplier %: the current round is not this supplier''s', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND r.status <> 'OPEN' THEN
    RAISE EXCEPTION 'supplier %: a supplier under review has an open round', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'PENDIENTE_APROBACION' THEN
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'VALIDATE') INTO validated;
    IF NOT validated THEN
      RAISE EXCEPTION 'supplier %: awaiting approval only after validation', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_VALIDACION' THEN
      RAISE EXCEPTION 'supplier %: a new supplier waits for review', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    -- Its first round, submitted and not yet validated (db-reviewer 2026-11-21: otherwise it could never move forward).
    IF NOT EXISTS (SELECT 1 FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id AND number = 1)
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT')
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'supplier %: a new supplier names its first round, just submitted', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
    RAISE EXCEPTION 'supplier %: id, tenant and code never change', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.current_round_id <> OLD.current_round_id AND NEW.status <> 'PENDIENTE_VALIDACION' THEN
    RAISE EXCEPTION 'supplier %: a new round starts at PENDIENTE_VALIDACION', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-002: a change of the supplier's data during its round is by someone the round knows (its submitter or an editor), so
  -- segregation can bar them; the application records the EDIT step before the change.
  IF OLD.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND NEW.current_round_id = OLD.current_round_id
     AND (to_jsonb(NEW) - ARRAY['status', 'updated_at', 'updated_by', 'version'])
         IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'updated_at', 'updated_by', 'version'])
     AND NOT EXISTS (SELECT 1 FROM public.approval_step
                      WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind IN ('SUBMIT', 'EDIT')
                        AND actor_id = NEW.updated_by) THEN
    RAISE EXCEPTION 'supplier %: a change during review is recorded in the round first (BR-APR-002)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IS DISTINCT FROM OLD.status THEN
    IF NEW.status = 'PENDIENTE_VALIDACION' AND NEW.current_round_id = OLD.current_round_id THEN
      RAISE EXCEPTION 'supplier %: back to review only with a new round', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'PENDIENTE_APROBACION' AND OLD.status <> 'PENDIENTE_VALIDACION' THEN
      RAISE EXCEPTION 'supplier %: awaiting approval only from review', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'ACTIVO' AND NOT (
         (OLD.status = 'PENDIENTE_APROBACION' AND r.status = 'APPROVED')
         OR (OLD.status = 'INACTIVO' AND NEW.current_round_id = OLD.current_round_id AND r.status = 'APPROVED')) THEN
      RAISE EXCEPTION 'supplier %: ACTIVO only by approval or from INACTIVO', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'RECHAZADO' AND NOT (OLD.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND r.status = 'REJECTED') THEN
      RAISE EXCEPTION 'supplier %: RECHAZADO only by a rejection', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status IN ('INACTIVO', 'BLOQUEADO') AND OLD.status <> 'ACTIVO' THEN
      RAISE EXCEPTION 'supplier %: only an active supplier is stopped', OLD.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_guard_tg
  BEFORE INSERT OR UPDATE ON supplier
  FOR EACH ROW EXECUTE FUNCTION supplier_guard();

-- A supplier is never deleted (BR-SUP-003), for the owner too.
CREATE TRIGGER supplier_no_delete_tg BEFORE DELETE ON supplier FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER supplier_no_truncate_tg BEFORE TRUNCATE ON supplier FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE supplier ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_isolation ON supplier
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-SUP-003 inserts; UC-SUP-004..009 update every column but the id, the tenant, the code and the creation; nothing deletes.
GRANT SELECT ON supplier TO bba_app;
GRANT INSERT (id, tenant_id, code, status, current_round_id, legal_name, trade_name, nit, description, products, contact_name,
  email, phone, address, legal_docs_reviewed, due_diligence_done, conflict_of_interest_reviewed, fiscal_verified, bank_verified,
  isr_regime, vat_regime, isr_withholding_mode, isr_paid_directly, usual_purchase_type, suggested_cost_center_id,
  debit_account_id, vat_credit_account_id, payables_account_id, isr_withheld_account_id, payment_account_id, credit_limit,
  credit_days, currency, payment_method, bank_name, bank_account_type, bank_account_number, beneficiary, created_at, created_by,
  updated_at, updated_by) ON supplier TO bba_app;
GRANT UPDATE (status, current_round_id, legal_name, trade_name, nit, description, products, contact_name, email, phone, address,
  legal_docs_reviewed, due_diligence_done, conflict_of_interest_reviewed, fiscal_verified, bank_verified, isr_regime, vat_regime,
  isr_withholding_mode, isr_paid_directly, usual_purchase_type, suggested_cost_center_id, debit_account_id, vat_credit_account_id,
  payables_account_id, isr_withheld_account_id, payment_account_id, credit_limit, credit_days, currency, payment_method,
  bank_name, bank_account_type, bank_account_number, beneficiary, stop_reason, stopped_at, stopped_by, updated_at, updated_by,
  version) ON supplier TO bba_app;

-- Plans (db-reviewer, 2026-11-21, 505 and 500 suppliers in two tenants, ANALYZEd, as bba_app): the default page and the review
-- queue read supplier_code_uq with the status as a filter, 0.04 to 0.08 ms; a rare status (BLOQUEADO) reads supplier_status_idx,
-- an index-only scan for its count, 0.03 ms; sorting by legal name is a top-N heap sort of the tenant's rows, 0.21 ms; the search
-- (five folded columns) 1.3 ms and its count 1.8 ms, sequential: within budget to about 20 000 suppliers per tenant; the NIT
-- check an index-only scan of supplier_nit_uq, 0.02 ms; the account foreign-key checks their partial indexes.
