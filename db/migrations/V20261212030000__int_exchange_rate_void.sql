-- The correction of a stored exchange rate: a void by another person, then the rate typed again. Owning module: ledger.
-- Implements: UC-INT-018, BR-INT-014 (slice 16b stage 1; the 16a list's "As built" note: a mistyped rate could not be corrected, and
-- the correction comes before any document converts at a rate). BR-APR-007's order: whoever typed a rate cannot void it.
--
-- 1. exchange_rate gains `status` (`ACTIVE`, `VOIDED`) and who, when and why it was voided. The unique key of a date is now a
--    partial unique index on the active rates, so a voided date takes a new rate (the retyped one) and the voided row stays as
--    the record of what was wrong.
-- 2. exchange_rate_guard: a rate is written once, and its only change is its void, once: ACTIVE to VOIDED with the three void
--    columns, the version one up. Every other column is frozen, whoever writes. For every role but bba_owner the voider is not the
--    rate's creator.
-- 3. The application role may UPDATE only the void's columns. Nothing deletes a rate.
--
-- That no document converted at the rate is the purchasing module's to prove (supplier_invoice.rate_id, V20261212030100) and the
-- application's to check before it voids (`ledger.api.ExchangeRateHolds`, asked with the rate locked).

ALTER TABLE exchange_rate
  ADD COLUMN status      text        NOT NULL DEFAULT 'ACTIVE' CONSTRAINT exchange_rate_status_ck CHECK (status IN ('ACTIVE', 'VOIDED')),
  ADD COLUMN voided_at   timestamptz,
  ADD COLUMN voided_by   uuid,
  ADD COLUMN void_reason text        CONSTRAINT exchange_rate_void_reason_ck
                                       CHECK (void_reason IS NULL
                                              OR (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 3 AND 500
                                                  AND void_reason !~ '[\x01-\x1f\x7f-\x9f]')),
  ADD CONSTRAINT exchange_rate_void_ck CHECK ((status = 'VOIDED') = (voided_at IS NOT NULL AND voided_by IS NOT NULL
                                                                      AND void_reason IS NOT NULL)
                                              AND (status = 'VOIDED' OR (voided_at IS NULL AND voided_by IS NULL AND void_reason IS NULL)));

-- BR-INT-003: one active rate per currency and date. Also the index of the lookup (a backward step) and of the list.
ALTER TABLE exchange_rate DROP CONSTRAINT exchange_rate_date_uq;
CREATE UNIQUE INDEX exchange_rate_date_uq ON exchange_rate (tenant_id, currency, rate_date) WHERE status = 'ACTIVE';
-- The list shows voided rates too, so it cannot use the partial index: a plain one of the same shape serves it (the 16a plan,
-- a backward scan of an index that starts with tenant_id and currency; V20261211100000 said "no other index": it holds no more).
CREATE INDEX exchange_rate_list_idx ON exchange_rate (tenant_id, currency, rate_date, id);
-- A composite key a document's foreign key can name with the tenant (db/CLAUDE.md: cross-row foreign keys include tenant_id).
ALTER TABLE exchange_rate ADD CONSTRAINT exchange_rate_tenant_id_uq UNIQUE (tenant_id, id);

CREATE OR REPLACE FUNCTION exchange_rate_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'exchange_rate: a rate is never deleted (BR-INT-014)' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'ACTIVE' THEN
    RAISE EXCEPTION 'exchange_rate %: a voided rate does not change (BR-INT-014)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status <> 'VOIDED' OR NEW.version <> OLD.version + 1
     OR (to_jsonb(NEW) - ARRAY['status', 'voided_at', 'voided_by', 'void_reason', 'version', 'updated_at', 'updated_by'])
        IS DISTINCT FROM
        (to_jsonb(OLD) - ARRAY['status', 'voided_at', 'voided_by', 'void_reason', 'version', 'updated_at', 'updated_by']) THEN
    RAISE EXCEPTION 'exchange_rate %: a rate changes only by its void, once (BR-INT-014)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  -- The voider is the one who writes the row (updated_by), so it cannot be named by a caller who wants to hide itself.
  IF current_user <> 'bba_owner'
     AND (NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.updated_by IS NOT DISTINCT FROM OLD.created_by) THEN
    RAISE EXCEPTION 'exchange_rate %: whoever typed a rate cannot void it (BR-INT-014, BR-APR-007)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER exchange_rate_guard_tg BEFORE UPDATE OR DELETE ON exchange_rate
  FOR EACH ROW EXECUTE FUNCTION exchange_rate_guard();

GRANT UPDATE (status, voided_at, voided_by, void_reason, version, updated_at, updated_by) ON exchange_rate TO bba_app;
