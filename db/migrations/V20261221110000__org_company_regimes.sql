-- The company's own IVA affiliation and ISR regime (UX audit, decisions UX-28 and UX-52; 2026-12-21). Owning module: org.
-- Implements: UC-ORG-001 (the read), UC-ORG-002 (the change); BR-ORG-006.
--
-- company_profile gains two nullable columns, vat_regime and isr_regime, empty until a holder of company.update sets them. A value
-- may change to another of its list but never goes back to empty (BR-ORG-006); the guard is restated to keep that true for every
-- writer, the owner role included. Nothing reads the columns yet: they are the company's declared status.
-- No new table, policy or index: the profile is one row per tenant, read by company_profile_tenant_uq, and its RLS covers the new columns.

ALTER TABLE company_profile
  ADD COLUMN vat_regime text CONSTRAINT company_profile_vat_regime_ck CHECK (vat_regime IN ('GENERAL_12', 'PEQUENO', 'EXENTO')),
  ADD COLUMN isr_regime text CONSTRAINT company_profile_isr_regime_ck CHECK (isr_regime IN ('UTILIDADES', 'OPCIONAL_SIMPLIFICADO', 'EXENTO'));

-- company_profile_guard (live text: V20261207173000) restated whole: a regime once set is never cleared.
CREATE OR REPLACE FUNCTION company_profile_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id THEN
    RAISE EXCEPTION 'company_profile: id and tenant never change (BR-ORG-002)';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'company_profile: version goes up by one';
  END IF;
  IF (OLD.vat_regime IS NOT NULL AND NEW.vat_regime IS NULL) OR (OLD.isr_regime IS NOT NULL AND NEW.isr_regime IS NULL) THEN
    RAISE EXCEPTION 'company_profile: a regime once set is changed, never cleared (BR-ORG-006)';
  END IF;
  RETURN NEW;
END
$$;

GRANT INSERT (vat_regime, isr_regime) ON company_profile TO bba_app;
GRANT UPDATE (vat_regime, isr_regime) ON company_profile TO bba_app;
