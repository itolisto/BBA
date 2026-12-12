-- Treasury's cash-flow planning (slice 14g, G-08 c-90 c, §5d). Owning module: treasury. Implements: UC-TRE-036..043;
-- BR-TRE-021 (a planned commitment: projection only, never posts; its date or amount moves with a reason kept; closed once, as
-- fulfilled by a named real document or cancelled with a reason), BR-TRE-022 (an open item's expected date, moved with a reason,
-- one row per document) and BR-TRE-023 (one minimum reserve per company).
--
-- Four tables, no amount of the books: `reporting`'s projection (UC-REP-027) reads them with the open documents when it is asked.
-- `cash_flow_commitment` and `cash_flow_expected_date` and `cash_flow_setting` carry the full standard columns.
-- `cash_flow_commitment_change` is a record written once and never edited (`changed_at`, `changed_by`, no `version` or
-- `updated_*`), as `product_price_change`: the commitment carries the version and who changed it.
--
-- An expected date names its document by type and id with no foreign key: the document is `sales`' or `purchasing`' (above
-- `treasury`), and a polymorphic reference has none; `treasury.api.CashFlowOpenItems`, implemented by those modules, checks the
-- document open under its share lock before the write (UC-TRE-040 E3). A row whose document has since closed stays and is ignored
-- by the projection (BR-TRE-022: "dropped once the document is closed", read, not deleted). A fulfilled commitment's document is
-- named the same way, checked by the same interface, with its number copied for display.
--
-- No whole constraint or function of another migration is restated: nothing here touches `journal_entry_document_ck`,
-- `system_account_role_ck`, the approval checks or the `stock_movement` checks (the 14g list, stage 1). No trigger on another
-- module's table; the commitment's guard reads treasury's own `cash_flow_rubro` FOR SHARE. No definer function.

-- ---- cash_flow_commitment --------------------------------------------------------------------------------------------------

CREATE TABLE cash_flow_commitment (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  direction        text        NOT NULL CONSTRAINT cash_flow_commitment_direction_ck CHECK (direction IN ('ENTRADA', 'SALIDA')),
  rubro_id         uuid        NOT NULL,
  description      text        NOT NULL CONSTRAINT cash_flow_commitment_description_ck
                                 CHECK (btrim(description) = description AND char_length(description) BETWEEN 1 AND 200
                                        AND description !~ '[\x01-\x1f\x7f-\x9f]'),
  counterparty     text        CONSTRAINT cash_flow_commitment_counterparty_ck
                                 CHECK (btrim(counterparty) = counterparty AND char_length(counterparty) BETWEEN 1 AND 120
                                        AND counterparty !~ '[\x01-\x1f\x7f-\x9f]'),
  amount           bigint      NOT NULL CONSTRAINT cash_flow_commitment_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  expected_date    date        NOT NULL CONSTRAINT cash_flow_commitment_date_ck CHECK (expected_date >= DATE '2026-01-01'),
  status           text        NOT NULL DEFAULT 'PLANIFICADO' CONSTRAINT cash_flow_commitment_status_ck
                                 CHECK (status IN ('PLANIFICADO', 'CUMPLIDO', 'CANCELADO')),
  document_type    text        CONSTRAINT cash_flow_commitment_document_type_ck
                                 CHECK (document_type IN ('SALE', 'RECEIPT', 'SUPPLIER_INVOICE', 'SUPPLIER_PAYMENT', 'SAT_PAYMENT',
                                                          'ADVANCE_REFUND', 'BANK_MOVEMENT')),
  document_id      uuid,
  document_number  text        CONSTRAINT cash_flow_commitment_document_number_ck
                                 CHECK (char_length(document_number) BETWEEN 1 AND 40),
  cancel_reason    text        CONSTRAINT cash_flow_commitment_cancel_reason_ck
                                 CHECK (btrim(cancel_reason) = cancel_reason AND char_length(cancel_reason) BETWEEN 1 AND 500
                                        AND cancel_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  closed_at        timestamptz,
  closed_by        uuid,
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid        NOT NULL,
  updated_at       timestamptz NOT NULL DEFAULT now(),
  updated_by       uuid,
  version          bigint      NOT NULL DEFAULT 1,
  -- BR-TRE-021: a fulfilled commitment names its document, a cancelled one its reason, a planned one neither; both carry who closed.
  CONSTRAINT cash_flow_commitment_close_ck CHECK (
    CASE status
      WHEN 'PLANIFICADO' THEN document_type IS NULL AND document_id IS NULL AND document_number IS NULL AND cancel_reason IS NULL
                              AND closed_at IS NULL AND closed_by IS NULL
      WHEN 'CUMPLIDO' THEN document_type IS NOT NULL AND document_id IS NOT NULL AND document_number IS NOT NULL
                           AND cancel_reason IS NULL AND closed_at IS NOT NULL AND closed_by IS NOT NULL
      ELSE document_type IS NULL AND document_id IS NULL AND document_number IS NULL AND cancel_reason IS NOT NULL
           AND closed_at IS NOT NULL AND closed_by IS NOT NULL
    END),
  CONSTRAINT cash_flow_commitment_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT cash_flow_commitment_rubro_fk FOREIGN KEY (tenant_id, rubro_id) REFERENCES cash_flow_rubro (tenant_id, id)
);

-- UC-TRE-036's list: filters on status, direction, rubro and a range of expected dates, sorted by expected date then id.
CREATE INDEX cash_flow_commitment_date_idx ON cash_flow_commitment (tenant_id, expected_date, id);
-- UC-REP-027: the planned commitments of the projection's horizon, the only ones it reads.
CREATE INDEX cash_flow_commitment_planned_idx ON cash_flow_commitment (tenant_id, expected_date, id) WHERE status = 'PLANIFICADO';
-- The foreign key to the rubro, and UC-TRE-036's `rubroId` filter.
CREATE INDEX cash_flow_commitment_rubro_idx ON cash_flow_commitment (tenant_id, rubro_id, expected_date, id);

-- ---- cash_flow_commitment_change -------------------------------------------------------------------------------------------

CREATE TABLE cash_flow_commitment_change (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  commitment_id  uuid        NOT NULL,
  -- The commitment's version this change produced.
  version        bigint      NOT NULL CONSTRAINT cash_flow_commitment_change_version_ck CHECK (version >= 2),
  old_amount     bigint      NOT NULL,
  new_amount     bigint      NOT NULL,
  old_date       date        NOT NULL,
  new_date       date        NOT NULL,
  reason         text        NOT NULL CONSTRAINT cash_flow_commitment_change_reason_ck
                               CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500
                                      AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  changed_at     timestamptz NOT NULL,
  changed_by     uuid        NOT NULL,
  CONSTRAINT cash_flow_commitment_change_moves_ck CHECK (old_amount <> new_amount OR old_date <> new_date),
  CONSTRAINT cash_flow_commitment_change_bounds_ck CHECK (
    old_amount BETWEEN 1 AND 1000000000000 AND new_amount BETWEEN 1 AND 1000000000000
    AND old_date >= DATE '2026-01-01' AND new_date >= DATE '2026-01-01'),
  -- One change per version of a commitment; also UC-TRE-036's history of one commitment, by version.
  CONSTRAINT cash_flow_commitment_change_version_uq UNIQUE (tenant_id, commitment_id, version),
  CONSTRAINT cash_flow_commitment_change_commitment_fk FOREIGN KEY (tenant_id, commitment_id)
    REFERENCES cash_flow_commitment (tenant_id, id)
);

-- Written once, never changed or removed.
CREATE FUNCTION cash_flow_commitment_change_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'cash_flow_commitment_change is written once' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER cash_flow_commitment_change_guard_tg
  BEFORE UPDATE OR DELETE ON cash_flow_commitment_change
  FOR EACH ROW EXECUTE FUNCTION cash_flow_commitment_change_guard();
CREATE TRIGGER cash_flow_commitment_change_truncate_tg
  BEFORE TRUNCATE ON cash_flow_commitment_change
  FOR EACH STATEMENT EXECUTE FUNCTION cash_flow_commitment_change_guard();

-- A record belongs to the update that made its version: checked at commit, so the application writes the record first and the
-- commitment's update after (the commitment's guard asks for the record), and an orphan record is refused (db-reviewer, 14g).
-- Strict: one move of a commitment per transaction (a later update in the same transaction raises its version past the record's
-- and fails this check at commit); the service writes once per request.
CREATE FUNCTION cash_flow_commitment_change_agrees() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.cash_flow_commitment c
                 WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.commitment_id AND c.version = NEW.version
                   AND c.amount = NEW.new_amount AND c.expected_date = NEW.new_date) THEN
    RAISE EXCEPTION 'cash_flow_commitment_change: a record belongs to the update that made its version (BR-TRE-021)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER cash_flow_commitment_change_agrees_tg
  AFTER INSERT ON cash_flow_commitment_change
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION cash_flow_commitment_change_agrees();

ALTER TABLE cash_flow_commitment_change ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_flow_commitment_change FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_flow_commitment_change_isolation ON cash_flow_commitment_change
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON cash_flow_commitment_change TO bba_app;
GRANT INSERT (id, tenant_id, commitment_id, version, old_amount, new_amount, old_date, new_date, reason, changed_at, changed_by)
  ON cash_flow_commitment_change TO bba_app;

-- The commitment's guard, for every writer (BR-TRE-021):
-- * inserted `PLANIFICADO` at version 1, on an active rubro (read FOR SHARE, so a deactivation waits for it);
-- * the id, the tenant, the direction and the creation never change; the version goes up by one;
-- * a closed commitment (`CUMPLIDO`, `CANCELADO`) never changes again, and a planned one closes only from `PLANIFICADO`, with no
--   other change in the same update;
-- * a new rubro is an active one;
-- * a change of the amount or the expected date has its record of the same version, old and new values (inserted first, in the
--   same transaction by the application; the record's foreign key needs the commitment, which exists).
-- No delete; truncate refused.
CREATE FUNCTION cash_flow_commitment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  rubro_active boolean;
BEGIN
  IF TG_OP IN ('DELETE', 'TRUNCATE') THEN
    RAISE EXCEPTION 'cash_flow_commitment: a commitment is closed, never deleted (BR-TRE-021)' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PLANIFICADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_flow_commitment: inserted planned at version 1' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.direction <> OLD.direction
       OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
      RAISE EXCEPTION 'cash_flow_commitment: id, tenant, direction and creation never change' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'cash_flow_commitment: version goes up by one' USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status <> 'PLANIFICADO' THEN
      RAISE EXCEPTION 'cash_flow_commitment: a closed commitment never changes (BR-TRE-021)' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'PLANIFICADO' AND (NEW.rubro_id <> OLD.rubro_id OR NEW.description <> OLD.description
       OR NEW.counterparty IS DISTINCT FROM OLD.counterparty OR NEW.amount <> OLD.amount
       OR NEW.expected_date <> OLD.expected_date) THEN
      RAISE EXCEPTION 'cash_flow_commitment: a close changes nothing else' USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.amount <> OLD.amount OR NEW.expected_date <> OLD.expected_date) AND NOT EXISTS (
         SELECT 1 FROM public.cash_flow_commitment_change c
         WHERE c.tenant_id = NEW.tenant_id AND c.commitment_id = NEW.id AND c.version = NEW.version
           AND c.old_amount = OLD.amount AND c.new_amount = NEW.amount
           AND c.old_date = OLD.expected_date AND c.new_date = NEW.expected_date) THEN
      RAISE EXCEPTION 'cash_flow_commitment: an amount or date moves with its reason kept (BR-TRE-021)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF TG_OP = 'INSERT' OR NEW.rubro_id <> OLD.rubro_id THEN
    SELECT active INTO rubro_active FROM public.cash_flow_rubro WHERE tenant_id = NEW.tenant_id AND id = NEW.rubro_id FOR SHARE;
    IF rubro_active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'cash_flow_commitment: an inactive rubro takes no new commitment' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_flow_commitment_guard_tg
  BEFORE INSERT OR UPDATE OR DELETE ON cash_flow_commitment
  FOR EACH ROW EXECUTE FUNCTION cash_flow_commitment_guard();
CREATE TRIGGER cash_flow_commitment_truncate_tg
  BEFORE TRUNCATE ON cash_flow_commitment
  FOR EACH STATEMENT EXECUTE FUNCTION cash_flow_commitment_guard();

ALTER TABLE cash_flow_commitment ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_flow_commitment FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_flow_commitment_isolation ON cash_flow_commitment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-TRE-037 inserts; UC-TRE-038 changes the rubro, the description, the counterparty, the amount and the date; UC-TRE-039 closes.
GRANT SELECT ON cash_flow_commitment TO bba_app;
GRANT INSERT (id, tenant_id, direction, rubro_id, description, counterparty, amount, expected_date, created_at, created_by,
              updated_at, updated_by) ON cash_flow_commitment TO bba_app;
GRANT UPDATE (rubro_id, description, counterparty, amount, expected_date, status, document_type, document_id, document_number,
              cancel_reason, closed_at, closed_by, updated_at, updated_by, version) ON cash_flow_commitment TO bba_app;

-- ---- cash_flow_expected_date -----------------------------------------------------------------------------------------------

CREATE TABLE cash_flow_expected_date (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  -- The open items a date may move for: a credit sale's receivable and a supplier invoice's payable (the notes wait for 15d).
  document_type  text        NOT NULL CONSTRAINT cash_flow_expected_date_type_ck CHECK (document_type IN ('SALE', 'SUPPLIER_INVOICE')),
  document_id    uuid        NOT NULL,
  expected_date  date        NOT NULL CONSTRAINT cash_flow_expected_date_date_ck CHECK (expected_date >= DATE '2026-01-01'),
  reason         text        NOT NULL CONSTRAINT cash_flow_expected_date_reason_ck
                               CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500
                                      AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid        NOT NULL,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  updated_by     uuid,
  version        bigint      NOT NULL DEFAULT 1,
  -- BR-TRE-022: one moved date per document (the latest wins; its history is the audit's); also UC-TRE-040's and UC-TRE-041's
  -- lookup and the projection's join by document.
  CONSTRAINT cash_flow_expected_date_document_uq UNIQUE (tenant_id, document_type, document_id)
);

-- The id, the tenant, the document and the creation never change; the version goes up by one.
CREATE FUNCTION cash_flow_expected_date_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.document_type <> OLD.document_type
     OR NEW.document_id <> OLD.document_id OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'cash_flow_expected_date: id, tenant, document and creation never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_flow_expected_date: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_flow_expected_date_guard_tg
  BEFORE UPDATE ON cash_flow_expected_date
  FOR EACH ROW EXECUTE FUNCTION cash_flow_expected_date_guard();

ALTER TABLE cash_flow_expected_date ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_flow_expected_date FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_flow_expected_date_isolation ON cash_flow_expected_date
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-TRE-040 inserts a document's first move and changes it after; UC-TRE-041 deletes it (back to the due date).
GRANT SELECT, DELETE ON cash_flow_expected_date TO bba_app;
GRANT INSERT (id, tenant_id, document_type, document_id, expected_date, reason, created_at, created_by, updated_at, updated_by)
  ON cash_flow_expected_date TO bba_app;
GRANT UPDATE (expected_date, reason, updated_at, updated_by, version) ON cash_flow_expected_date TO bba_app;

-- ---- cash_flow_setting -----------------------------------------------------------------------------------------------------

CREATE TABLE cash_flow_setting (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  -- BR-TRE-023: the minimum reserve in cents; null when none is set (the light then compares with zero).
  minimum_reserve  bigint      CONSTRAINT cash_flow_setting_reserve_ck CHECK (minimum_reserve BETWEEN 0 AND 1000000000000),
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid        NOT NULL,
  updated_at       timestamptz NOT NULL DEFAULT now(),
  updated_by       uuid,
  version          bigint      NOT NULL DEFAULT 1,
  -- One row per company (BR-TRE-023); its lookup.
  CONSTRAINT cash_flow_setting_tenant_uq UNIQUE (tenant_id)
);

CREATE FUNCTION cash_flow_setting_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'cash_flow_setting: id, tenant and creation never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_flow_setting: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_flow_setting_guard_tg
  BEFORE UPDATE ON cash_flow_setting
  FOR EACH ROW EXECUTE FUNCTION cash_flow_setting_guard();

ALTER TABLE cash_flow_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_flow_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_flow_setting_isolation ON cash_flow_setting
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-TRE-043 inserts the company's row the first time and changes the reserve after; nothing deletes it.
GRANT SELECT ON cash_flow_setting TO bba_app;
GRANT INSERT (id, tenant_id, minimum_reserve, created_at, created_by, updated_at, updated_by) ON cash_flow_setting TO bba_app;
GRANT UPDATE (minimum_reserve, updated_at, updated_by, version) ON cash_flow_setting TO bba_app;

-- Plans: UC-TRE-036 reads cash_flow_commitment_date_idx (or _rubro_idx with a rubro) within one company's commitments, a planning
-- list of hundreds; UC-REP-027 reads cash_flow_commitment_planned_idx over its horizon, and the company's expected dates whole
-- through cash_flow_expected_date_document_uq (one row per moved document, tens to hundreds); the setting is one row. The guard's
-- FOR SHARE on cash_flow_rubro needs bba_app's UPDATE on some column of it (V20261209003100 grants it).
