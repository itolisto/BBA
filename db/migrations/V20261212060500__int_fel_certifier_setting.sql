-- A company's FEL certifier setting (slice 23e, ADR-0018 amendment 3). Owning module: integrations. Implements: BR-INT-013, BR-INT-006
-- (production fails closed with no setting). After V20261212060400__sal_sale_fel_issuer.
--
-- One row per company and provider: which certifier the company chose (`INFILE`, the only one named, a-11), whether it is on, and
-- `secret_ref`, a reference to the entry of the secret store that holds the company's credentials, resolved at call time. The
-- credentials themselves are never in this table, in a log or in an export (the company export lists the table among the ones it
-- never exports, ADR-0026). The check on `secret_ref` is only a shape guard (letters, digits and `/ _ . : -`, up to 200
-- characters: no space, quote or `=`); it cannot tell a reference from a bare token, so the control is the endpoint's own validation
-- when it is built (a reference must name an entry the secret store holds), and BR-INT-013 does not rest on this check.
--
-- Nothing writes the table yet: the settings endpoint waits for the contract, to know its fields. The application role therefore
-- reads only; the endpoint's migration adds its grants. No guard trigger for the same reason: the endpoint's migration adds the
-- change rules with it, as the other settings tables do. A row is never deleted (`refuse_delete`, db/CLAUDE.md). Row level security
-- by tenant, forced, as every tenant table (ADR-0004).

CREATE TABLE fel_certifier_setting (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  provider    text        NOT NULL CONSTRAINT fel_certifier_setting_provider_ck CHECK (provider IN ('INFILE')),
  secret_ref  text        NOT NULL CONSTRAINT fel_certifier_setting_secret_ref_ck CHECK (secret_ref ~ '^[A-Za-z0-9/_.:-]{1,200}$'),
  active      boolean     NOT NULL DEFAULT true,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  CONSTRAINT fel_certifier_setting_tenant_provider_uq UNIQUE (tenant_id, provider)
);

ALTER TABLE fel_certifier_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE fel_certifier_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY fel_certifier_setting_tenant ON fel_certifier_setting
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON fel_certifier_setting TO bba_app;

CREATE TRIGGER fel_certifier_setting_no_delete_tg BEFORE DELETE ON fel_certifier_setting FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER fel_certifier_setting_no_truncate_tg BEFORE TRUNCATE ON fel_certifier_setting FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
