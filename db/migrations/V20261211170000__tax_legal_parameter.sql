-- The legal parameters (ADR-0012 as amended 2026-12-11, provisional; slice 20a, the 20-21 list taken under the user's standing
-- decision of 2026-12-11). Owning module: tax (`tax.api.LegalParameters`). Implements: BR-PRL-038 (every legal rate and amount payroll
-- uses is a dated row; a key with no row in force refuses, nothing is guessed) and the table ADR-0012 named for payroll; read by
-- UC-PRL-002 and by the minimum-wage check of UC-PRL-003, UC-PRL-006 and UC-PRL-007 (their E5).
--
-- Shared by every company: the law is the same for all, so the table has no `tenant_id` and no RLS. This is the exception ADR-0012
-- as amended names; like the platform-level identity tables it holds no company's data. The application role only reads it
-- (SELECT); rows are loaded and signed by migrations alone (platform staff), never by the application.
--
-- A row: `key` (UPPER_SNAKE), `valid_from`, `valid_to` (null: open-ended), `value` (bigint, in the `unit` the row names: `CENTS`,
-- `BP` basis points, `THOUSANDTHS`), the rule it comes from (`rule_id`, whose file is the amount's home: BR-TAX.md, BR-PRL.md) and
-- its legal `citation`, and the review: `PENDIENTE` until the labour reviewer or the accountant signs it (c-55 a), then `FIRMADO`
-- with who signed (a person's name, text: the reviewers are not users of any company) and on what date.
--
-- The guard holds for every role, `bba_owner` included:
--   - two rows of one key never overlap in time. A constraint trigger checks it at commit, so a migration may end a row and start
--     its successor in either order; an exclusion constraint would need the `btree_gist` extension, which no migration creates.
--     Rows of one key are serialised by a transaction-level advisory lock on the key, so two concurrent loads cannot both pass at
--     READ COMMITTED (Flyway's and the application's level; a REPEATABLE READ or SERIALIZABLE load would not see the other's rows).
--     The check re-reads the row's end date, so a row inserted open and ended later in the same transaction is checked as ended;
--   - a row's key, start, value, unit and rule never change: a new value is a new dated row. `valid_to` is set once (from null to
--     a date on or after the start), `citation` may be corrected while `PENDIENTE`, and the review moves only from `PENDIENTE` to
--     `FIRMADO`; a signed row's review and citation never change (the signature covers the value, the rule and the citation);
--   - a row is never deleted.
--
-- Index: the primary key `(key, valid_from)` serves `LegalParameters.find(key, date)` (the row of a key with the latest start on or
-- before the date) and `inForce(date)` reads the whole table (about twenty rows, a few more each year): no other index.

CREATE TABLE legal_parameter (
  key           text    NOT NULL CONSTRAINT legal_parameter_key_ck CHECK (key ~ '^[A-Z][A-Z0-9_]{2,59}$'),
  valid_from    date    NOT NULL,
  valid_to      date,
  value         bigint  NOT NULL CONSTRAINT legal_parameter_value_ck CHECK (value >= 0),
  unit          text    NOT NULL CONSTRAINT legal_parameter_unit_ck CHECK (unit IN ('CENTS', 'BP', 'THOUSANDTHS')),
  rule_id       text    NOT NULL CONSTRAINT legal_parameter_rule_ck CHECK (rule_id ~ '^BR-[A-Z]+-[0-9]{3}$'),
  citation      text    NOT NULL CONSTRAINT legal_parameter_citation_ck
                          CHECK (btrim(citation) = citation AND char_length(citation) BETWEEN 1 AND 300
                                 AND citation !~ '[\x01-\x1f\x7f-\x9f]'),
  review        text    NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT legal_parameter_review_ck CHECK (review IN ('PENDIENTE', 'FIRMADO')),
  reviewed_by   text    CONSTRAINT legal_parameter_reviewed_by_ck
                          CHECK (btrim(reviewed_by) = reviewed_by AND char_length(reviewed_by) BETWEEN 1 AND 120
                                 AND reviewed_by !~ '[\x01-\x1f\x7f-\x9f]'),
  reviewed_on   date,
  CONSTRAINT legal_parameter_pk PRIMARY KEY (key, valid_from),
  CONSTRAINT legal_parameter_dates_ck CHECK (valid_to IS NULL OR valid_to >= valid_from),
  CONSTRAINT legal_parameter_signed_ck CHECK (
    (review = 'FIRMADO') = (reviewed_by IS NOT NULL) AND (reviewed_by IS NULL) = (reviewed_on IS NULL))
);

CREATE FUNCTION legal_parameter_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.key <> OLD.key OR NEW.valid_from <> OLD.valid_from OR NEW.value <> OLD.value OR NEW.unit <> OLD.unit
       OR NEW.rule_id <> OLD.rule_id THEN
      RAISE EXCEPTION 'legal_parameter % from %: a value changes only by a new dated row (ADR-0012)', OLD.key, OLD.valid_from
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.valid_to IS NOT NULL AND NEW.valid_to IS DISTINCT FROM OLD.valid_to THEN
      RAISE EXCEPTION 'legal_parameter % from %: an end date is set once (ADR-0012)', OLD.key, OLD.valid_from
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.review = 'FIRMADO' AND (NEW.review, NEW.reviewed_by, NEW.reviewed_on, NEW.citation)
                                  IS DISTINCT FROM (OLD.review, OLD.reviewed_by, OLD.reviewed_on, OLD.citation) THEN
      RAISE EXCEPTION 'legal_parameter % from %: a signature and the citation it covers are final (ADR-0012)', OLD.key, OLD.valid_from
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER legal_parameter_guard_tg
  BEFORE INSERT OR UPDATE ON legal_parameter
  FOR EACH ROW EXECUTE FUNCTION legal_parameter_guard();

-- No two rows of a key overlap: checked at commit, after every row of the transaction is written, under the key's advisory lock.
CREATE FUNCTION legal_parameter_no_overlap() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  cur_to date;
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended('legal_parameter:' || NEW.key, 0));
  -- The row as it stands at commit: a deferred insert event carries the end date the row had when inserted.
  SELECT c.valid_to INTO cur_to FROM public.legal_parameter c WHERE c.key = NEW.key AND c.valid_from = NEW.valid_from;
  IF EXISTS (
    SELECT 1 FROM public.legal_parameter o
     WHERE o.key = NEW.key AND o.valid_from <> NEW.valid_from
       AND o.valid_from <= COALESCE(cur_to, 'infinity'::date)
       AND NEW.valid_from <= COALESCE(o.valid_to, 'infinity'::date)) THEN
    RAISE EXCEPTION 'legal_parameter %: two rows of a key overlap from % (ADR-0012)', NEW.key, NEW.valid_from
      USING ERRCODE = 'exclusion_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER legal_parameter_no_overlap_tg
  AFTER INSERT OR UPDATE OF valid_to ON legal_parameter
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION legal_parameter_no_overlap();

CREATE TRIGGER legal_parameter_no_delete_tg BEFORE DELETE ON legal_parameter FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER legal_parameter_no_truncate_tg BEFORE TRUNCATE ON legal_parameter FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

GRANT SELECT ON legal_parameter TO bba_app;

-- The load (the 20-21 list, "Legal parameters"): every row PENDIENTE until the reviewer signs it (c-55 a). The minimum wages and the
-- ISR single deduction are the 2026 figures and end with the year; the 2027 rows are loaded by a later migration once published.
INSERT INTO legal_parameter (key, valid_from, valid_to, value, unit, rule_id, citation) VALUES
  ('IGSS_LABORAL_BP',                '2026-01-01', NULL,          483,      'BP',          'BR-TAX-002', 'Acuerdo 1520 de Junta Directiva del IGSS art. 2, aprobado por AG 239-2022'),
  ('IGSS_PATRONAL_BP',               '2026-01-01', NULL,          1067,     'BP',          'BR-TAX-017', 'Acuerdo 1520 de Junta Directiva del IGSS art. 2, aprobado por AG 239-2022'),
  ('IRTRA_BP',                       '2026-01-01', NULL,          100,      'BP',          'BR-TAX-018', 'Decreto 1528 art. 12, reformado por Decreto 43-92 art. 2'),
  ('INTECAP_BP',                     '2026-01-01', NULL,          100,      'BP',          'BR-TAX-019', 'Decreto 17-72 art. 28'),
  ('BONIFICACION_INCENTIVO_MES',     '2026-01-01', NULL,          25000,    'CENTS',       'BR-TAX-022', 'Decreto 37-2001 art. 1'),
  ('SALARIO_MINIMO_CE1_NO_AGRICOLA', '2026-01-01', '2026-12-31',  400228,   'CENTS',       'BR-TAX-023', 'AG 256-2025 art. 8 y anexo'),
  ('SALARIO_MINIMO_CE1_AGRICOLA',    '2026-01-01', '2026-12-31',  379120,   'CENTS',       'BR-TAX-023', 'AG 256-2025 art. 8 y anexo'),
  ('SALARIO_MINIMO_CE1_EXPORTADORA', '2026-01-01', '2026-12-31',  340973,   'CENTS',       'BR-TAX-023', 'AG 256-2025 art. 8 y anexo'),
  ('SALARIO_MINIMO_CE2_NO_AGRICOLA', '2026-01-01', '2026-12-31',  381690,   'CENTS',       'BR-TAX-023', 'AG 256-2025 art. 8 y anexo'),
  ('SALARIO_MINIMO_CE2_AGRICOLA',    '2026-01-01', '2026-12-31',  362589,   'CENTS',       'BR-TAX-023', 'AG 256-2025 art. 8 y anexo'),
  ('SALARIO_MINIMO_CE2_EXPORTADORA', '2026-01-01', '2026-12-31',  322110,   'CENTS',       'BR-TAX-023', 'AG 256-2025 art. 8 y anexo'),
  ('ISR_ASALARIADO_DEDUCCION_UNICA', '2026-01-01', '2026-12-31',  5102400,  'CENTS',       'BR-TAX-012', 'Decreto 13-2026 arts. 1-4'),
  ('ISR_ASALARIADO_TRAMO1_LIMITE',   '2026-01-01', NULL,          30000000, 'CENTS',       'BR-TAX-012', 'Ley de Actualización Tributaria, Decreto 10-2012, arts. 72-81'),
  ('ISR_ASALARIADO_TASA1_BP',        '2026-01-01', NULL,          500,      'BP',          'BR-TAX-012', 'Ley de Actualización Tributaria, Decreto 10-2012, arts. 72-81'),
  ('ISR_ASALARIADO_CUOTA_FIJA2',     '2026-01-01', NULL,          1500000,  'CENTS',       'BR-TAX-012', 'Ley de Actualización Tributaria, Decreto 10-2012, arts. 72-81'),
  ('ISR_ASALARIADO_TASA2_BP',        '2026-01-01', NULL,          700,      'BP',          'BR-TAX-012', 'Ley de Actualización Tributaria, Decreto 10-2012, arts. 72-81'),
  ('AGUINALDO_BONO14_EXENTO_PCT',    '2026-01-01', NULL,          10000,    'BP',          'BR-PRL-016', 'Ley de Actualización Tributaria, Decreto 10-2012, art. 70'),
  ('RECARGO_EXTRA_BP',               '2026-01-01', NULL,          15000,    'BP',          'BR-PRL-006', 'Código de Trabajo art. 121'),
  ('RECARGO_DOBLE_BP',               '2026-01-01', NULL,          20000,    'BP',          'BR-PRL-007', 'Código de Trabajo arts. 126-129; decisión del usuario b-03 b'),
  ('JORNADA_MAX_DIA_MILESIMAS',      '2026-01-01', NULL,          12000,    'THOUSANDTHS', 'BR-PRL-009', 'Código de Trabajo arts. 116, 117, 122 y 124 c');
