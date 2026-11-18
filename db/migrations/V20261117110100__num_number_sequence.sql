-- The counters behind business numbers. Owning module: numbering.
-- Implements: BR-NUM-001 (entry numbers TIPO-YYYY-NNNNNN, a sequence per tenant, type and year); first user:
-- UC-JRN-001 and UC-JRN-004.
--
-- One row per (tenant, type, year). A number is taken with one atomic upsert inside the transaction of the
-- document it numbers, so a document that fails leaves no gap, two documents never get the same number, and
-- postings of one type and year queue on the row (they commit one after another, which is what a gap-free
-- sequence costs).
--
-- A counter starts at 1 and only ever goes up by exactly one: triggers refuse any other value, even from the owner role.

CREATE TABLE number_sequence (
  tenant_id   uuid    NOT NULL REFERENCES tenant (id),
  type        text    NOT NULL CHECK (type ~ '^[A-Z]{2,4}$'),
  year        integer NOT NULL CHECK (year BETWEEN 2000 AND 2999),
  last_value  bigint  NOT NULL CHECK (last_value >= 1),
  PRIMARY KEY (tenant_id, type, year)
);

ALTER TABLE number_sequence ENABLE ROW LEVEL SECURITY;
ALTER TABLE number_sequence FORCE ROW LEVEL SECURITY;

CREATE POLICY number_sequence_isolation ON number_sequence
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON number_sequence TO bba_app;
GRANT UPDATE (last_value) ON number_sequence TO bba_app;

CREATE FUNCTION number_sequence_start() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.last_value <> 1 THEN
    RAISE EXCEPTION 'number_sequence: a counter starts at 1';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER number_sequence_start_tg
  BEFORE INSERT ON number_sequence
  FOR EACH ROW EXECUTE FUNCTION number_sequence_start();

CREATE FUNCTION number_sequence_step() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.tenant_id <> OLD.tenant_id OR NEW.type <> OLD.type OR NEW.year <> OLD.year
     OR NEW.last_value <> OLD.last_value + 1 THEN
    RAISE EXCEPTION 'number_sequence: a counter moves up by exactly one';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER number_sequence_step_tg
  BEFORE UPDATE ON number_sequence
  FOR EACH ROW EXECUTE FUNCTION number_sequence_step();

-- No DELETE privilege for the application role, and none is needed: a counter is never removed.
