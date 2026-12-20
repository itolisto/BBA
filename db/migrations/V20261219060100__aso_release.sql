-- T-ASOC S4, stage 2: the release of an approved credit (ADR-0030, V338:Q1, Q6, Q9; UC-ASO-049, UC-ASO-050, UC-ASO-051, UC-ASO-055, UC-ASO-059;
-- BR-ASO-019, BR-ASO-020, BR-ASO-015, BR-ASO-017; BR-APR-002; ADR-0017 amendment 26; owner module `association`). It follows
-- `V20261219060000__aso_loans` (stage 1: the quote to the approved credit and the issued pagaré) and adds:
--   * the signed pagaré's columns on `association_loan` (the stored file, its SHA-256, who filed it and when, the signing date, the contract's
--     signed reference) and `release_round_id`, the loan's `ASOC_RELEASE` approval round; `APROBADO -> EN_LIBERACION` happens when the signed
--     pagaré is filed, once, and submits that round (two steps, ADR-0017 amendment 26);
--   * `loan_number` (`PR-NNNNNN`), `order_number` (`SD-NNNNNN`), `payee_fingerprint` and `released_at`, written when the second signature
--     authorises the loan: `EN_LIBERACION -> AUTORIZADO`;
--   * `association_release_signature`: one row per signature, two per release, each as one seat (`PRESIDENCIA`, `VICEPRESIDENCIA`,
--     `TESORERIA`, BR-ASO-033), append-only;
--   * `association_loan_guard` restated with those moves and `EN_LIBERACION -> RECHAZADO` (a signer's rejection); `VIGENTE` and `PAGADO` are
--     still refused, and so is every change to an `AUTORIZADO` loan: stage 3's migration (the disbursement) restates the function once more;
--   * `association_log` append-only, for the owner too (BR-ASO-015's trail: the table holds what the association's "Registro" shows).
-- The database proves what the application cannot be trusted to alone: the file is the loan's own attached pagaré of the right purpose and
-- type, the signing date is in bounds, the round is the loan's OPEN `ASOC_RELEASE` round with the steps the segregation of duties needs, and
-- the authorisation names an APPROVED round whose two decisions are the two signatures. What it cannot know is the SHA-256 of the object (the
-- service downloads the attached file and hashes it, the coordinator's ruling of 2026-12-19: no platform feature) and the payee fingerprint's
-- preimage (the bank code, type and number of the member, the service's hash): both are only checked for their shape (64 lowercase hex).
--
-- The status check, the `association_loan_request_ck`, `association_loan_credit_ck` and `association_loan_rejected_ck` of stage 1 stand:
-- a loan rejected at the release is a favourable credit with its round, its fingerprint and its rejection whole (the rejected check's third
-- form). `association_loan_approved_ck` is restated: a RECHAZADO loan may carry the approval's four columns (the release's rejection) or none
-- (the credit's), and `association_loan_release_ck` couples them to `release_round_id`.
--
-- Lock order (the service's and the guards'; one direction, so no cycle): the loan `FOR NO KEY UPDATE` (the service, with `If-Match`); the
-- member `FOR SHARE` (the signature guard takes it right after the loan; the authorisation reads the bank details whose fingerprint it
-- freezes, as stage 3's disbursement does); the `stored_file` row `FOR SHARE` (the filing's guard); the approval round (the engine's
-- `FOR UPDATE`, the guards' `FOR SHARE`); the signature rows. The numbers `PR-` and `SD-` are taken under the company's advisory lock
-- `association.loan:<tenant>` after the engine's round and step and just before the loan's update, as the credit's `CT-` and `PG-`
-- (backend/CLAUDE.md; Open conflict #55).
-- The signature's insert takes the loan `FOR NO KEY UPDATE` first, so two signers, or a signature and a rejection, take turns (a plain
-- foreign key's KEY SHARE does not block a loan's update; db/CLAUDE.md, "A guard that must see an in-flight child insert"). The application
-- writes the signature row BEFORE it asks the engine for the step: the second signature's APPROVE closes the round, and a signature is
-- written only while the round is OPEN.
--
-- Standard columns. `association_loan` keeps the full set. `association_release_signature` has `signed_at` and `signer` instead of `created_*`
-- and no `version`, `updated_at` or `updated_by` (db/CLAUDE.md, "Standard columns"; db/SCHEMA_NOTES.md, "Tables without the full standard
-- columns"): an append-only record with its own who and when, never changed, and the triggers refuse every UPDATE and DELETE for the owner too.
--
-- Indexes, each for a named query of UseCase-ASO.md:
--   - `association_loan_promissory_sha_uq (tenant_id, promissory_sha256)` among the loans that are not RECHAZADO or DESCARTADO: UC-ASO-049's
--     duplicate check and the guarantee that one signed file serves one live loan (BR-ASO-019); a loan rejected at the release frees its hash;
--   - `association_loan_contract_signed_uq (tenant_id, contract_signed_reference)`: UC-ASO-049's check of the contract's signed reference
--     (BR-ASO-019), whatever the loan's status;
--   - `association_loan_number_uq`, `association_loan_order_uq`: the loan's and the order's numbers (BR-NUM series PR and SD) and a loan found
--     by each (stage 3's orders);
--   - `association_loan_release_round_uq (tenant_id, release_round_id)`: one loan per release round and the lookup of UC-ASO-055's open
--     release rounds;
--   - `association_loan_promissory_file_uq (tenant_id, promissory_file_id)`: one file serves one loan, and the file's foreign key;
--   - `association_release_signature_round_seat_uq (tenant_id, round_id, seat)` and `..._round_signer_uq (tenant_id, round_id, signer)`: BR-ASO-020's
--     uniqueness (a seat signs once, a person signs once) and UC-ASO-050's check;
--   - `association_release_signature_loan_ix (tenant_id, loan_id, signed_at, id)`: UC-ASO-043's signatures in order, UC-ASO-055's "seats
--     already signed", and the loan's foreign key.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE association_loan
  -- The signed pagaré (BR-ASO-019): the stored file, its SHA-256 (the service's), who filed it, when, the signing date and the contract's
  -- signed reference.
  ADD COLUMN promissory_file_id         uuid,
  ADD COLUMN promissory_sha256          text        CONSTRAINT association_loan_promissory_sha256_ck CHECK (promissory_sha256 ~ '^[0-9a-f]{64}$'),
  ADD COLUMN promissory_uploaded_by     uuid,
  ADD COLUMN promissory_uploaded_at     timestamptz,
  ADD COLUMN signed_on                  date,
  ADD COLUMN contract_signed_reference  text        CONSTRAINT association_loan_contract_signed_reference_ck
                                                      CHECK (contract_signed_reference IS NULL
                                                             OR (btrim(contract_signed_reference) = contract_signed_reference
                                                                 AND char_length(contract_signed_reference) BETWEEN 1 AND 40
                                                                 AND contract_signed_reference !~ '[\x01-\x1f\x7f-\x9f]'
                                                                 AND contract_signed_reference IS DISTINCT FROM request_reference)),
  -- The release round (BR-ASO-020) and what its second signature writes.
  ADD COLUMN release_round_id           uuid,
  ADD COLUMN loan_number                text        CONSTRAINT association_loan_loan_number_ck CHECK (loan_number ~ '^PR-[0-9]{6,}$'),
  ADD COLUMN order_number               text        CONSTRAINT association_loan_order_number_ck CHECK (order_number ~ '^SD-[0-9]{6,}$'),
  ADD COLUMN payee_fingerprint          text        CONSTRAINT association_loan_payee_fingerprint_ck CHECK (payee_fingerprint ~ '^[0-9a-f]{64}$'),
  ADD COLUMN released_at                timestamptz,
  ADD CONSTRAINT association_loan_promissory_file_fk FOREIGN KEY (tenant_id, promissory_file_id) REFERENCES stored_file (tenant_id, id);

-- The seven filing columns come whole or not at all, and only for an issued pagaré; the signing date runs from the pagaré's issue to the
-- planned disbursement date (that it is not after today is the guard's: a CHECK has no clock).
ALTER TABLE association_loan
  ADD CONSTRAINT association_loan_filing_ck CHECK (
    num_nonnulls(promissory_file_id, promissory_sha256, promissory_uploaded_by, promissory_uploaded_at, signed_on, contract_signed_reference,
                 release_round_id) IN (0, 7)
    AND (promissory_file_id IS NULL OR promissory_number IS NOT NULL)),
  ADD CONSTRAINT association_loan_signed_on_ck CHECK (
    signed_on IS NULL
    OR (signed_on IS NOT NULL AND promissory_issued_on IS NOT NULL AND signed_on >= promissory_issued_on AND signed_on <= disbursement_date)),
  -- BR-ASO-020: a loan from EN_LIBERACION on has its release round, and no earlier one has; a rejected loan has it exactly when it was
  -- approved (a credit rejected has none, a release rejected has the approval and the round).
  ADD CONSTRAINT association_loan_release_ck CHECK (
    (status IN ('EN_LIBERACION', 'AUTORIZADO', 'VIGENTE', 'PAGADO') AND release_round_id IS NOT NULL)
    OR (status = 'RECHAZADO' AND (release_round_id IS NULL) = (approved_by IS NULL))
    OR (status IN ('COTIZACION', 'EN_APROBACION', 'APROBADO', 'DESCARTADO') AND release_round_id IS NULL)),
  -- The authorisation's four columns, from AUTORIZADO on and not before.
  ADD CONSTRAINT association_loan_released_ck CHECK (
    (status IN ('AUTORIZADO', 'VIGENTE', 'PAGADO') AND loan_number IS NOT NULL AND order_number IS NOT NULL AND payee_fingerprint IS NOT NULL
       AND released_at IS NOT NULL AND promissory_uploaded_at IS NOT NULL AND released_at >= promissory_uploaded_at)
    OR (status NOT IN ('AUTORIZADO', 'VIGENTE', 'PAGADO') AND loan_number IS NULL AND order_number IS NULL AND payee_fingerprint IS NULL
       AND released_at IS NULL));

-- A RECHAZADO loan carries the approval's four columns when its release was rejected, none when its credit was (and `association_loan_release_ck`
-- ties which to the release round). Restated from stage 1's text; the table is empty of such rows, so it is validated at once.
ALTER TABLE association_loan DROP CONSTRAINT association_loan_approved_ck;
ALTER TABLE association_loan ADD CONSTRAINT association_loan_approved_ck CHECK (
  (status IN ('APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE', 'PAGADO')
     AND approved_by IS NOT NULL AND approved_at IS NOT NULL AND approval_route IS NOT NULL AND contract_number IS NOT NULL)
  OR (status = 'RECHAZADO' AND num_nonnulls(approved_by, approved_at, approval_route, contract_number) IN (0, 4))
  OR (status NOT IN ('APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE', 'PAGADO', 'RECHAZADO')
     AND approved_by IS NULL AND approved_at IS NULL AND approval_route IS NULL AND contract_number IS NULL)) NOT VALID;
ALTER TABLE association_loan VALIDATE CONSTRAINT association_loan_approved_ck;

-- UC-ASO-049: the hash is unique among the company's live loans, and the contract's signed reference among all of them.
CREATE UNIQUE INDEX association_loan_promissory_sha_uq ON association_loan (tenant_id, promissory_sha256)
  WHERE promissory_sha256 IS NOT NULL AND status NOT IN ('RECHAZADO', 'DESCARTADO');
CREATE UNIQUE INDEX association_loan_contract_signed_uq ON association_loan (tenant_id, contract_signed_reference)
  WHERE contract_signed_reference IS NOT NULL;
CREATE UNIQUE INDEX association_loan_number_uq ON association_loan (tenant_id, loan_number) WHERE loan_number IS NOT NULL;
CREATE UNIQUE INDEX association_loan_order_uq ON association_loan (tenant_id, order_number) WHERE order_number IS NOT NULL;
CREATE UNIQUE INDEX association_loan_release_round_uq ON association_loan (tenant_id, release_round_id) WHERE release_round_id IS NOT NULL;
CREATE UNIQUE INDEX association_loan_promissory_file_uq ON association_loan (tenant_id, promissory_file_id) WHERE promissory_file_id IS NOT NULL;

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_release_signature (
  id             uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  loan_id        uuid        NOT NULL,
  -- The release round: `approval_round` is another module's table, so no foreign key; the guard reads it.
  round_id       uuid        NOT NULL,
  seat           text        NOT NULL CONSTRAINT association_release_signature_seat_ck CHECK (seat IN ('PRESIDENCIA', 'VICEPRESIDENCIA', 'TESORERIA')),
  signer         uuid        NOT NULL,
  signed_at      timestamptz NOT NULL DEFAULT now(),
  -- The act that gives the signer the seat, when the signer cites one (free text, 1 to 100 characters; never a secret).
  act_reference  text        CONSTRAINT association_release_signature_act_ck
                               CHECK (btrim(act_reference) = act_reference AND char_length(act_reference) BETWEEN 1 AND 100
                                      AND act_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  CONSTRAINT association_release_signature_loan_fk FOREIGN KEY (tenant_id, loan_id) REFERENCES association_loan (tenant_id, id),
  -- BR-ASO-020: a seat signs once and a person signs once, in a round.
  CONSTRAINT association_release_signature_round_seat_uq UNIQUE (tenant_id, round_id, seat),
  CONSTRAINT association_release_signature_round_signer_uq UNIQUE (tenant_id, round_id, signer)
);
CREATE INDEX association_release_signature_loan_ix ON association_release_signature (tenant_id, loan_id, signed_at, id);

-- 3 ---------------------------------------------------------------------------------------------------------------
-- A signature is written while the loan is EN_LIBERACION and its round is OPEN, at most two per round, by none of the people who made the
-- credit or filed the pagaré (the engine bars them as editors and the submitter; this is the database's own bar).
CREATE FUNCTION association_release_signature_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  l public.association_loan%ROWTYPE;
  r record;
  n integer;
BEGIN
  -- The loan first, in the lock a decision holds, so a signature and a signature or a rejection of the same loan take turns.
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = NEW.tenant_id AND id = NEW.loan_id FOR NO KEY UPDATE;
  IF l.status IS DISTINCT FROM 'EN_LIBERACION' OR l.release_round_id IS DISTINCT FROM NEW.round_id THEN
    RAISE EXCEPTION 'association_release_signature: a signature is written while the loan is EN_LIBERACION, for its own release round (BR-ASO-020)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- The member next, as every loan writer does (the loan, the member, the round): the second signature's loan update reads it too.
  PERFORM 1 FROM public.association_member WHERE tenant_id = NEW.tenant_id AND id = l.member_id FOR SHARE;
  SELECT subject_type, subject_id, status INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR SHARE;
  IF r.subject_type IS DISTINCT FROM 'ASOC_RELEASE' OR r.subject_id IS DISTINCT FROM l.id OR r.status IS DISTINCT FROM 'OPEN' THEN
    RAISE EXCEPTION 'association_release_signature: the round is the loan''s OPEN ASOC_RELEASE round (BR-ASO-020)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) INTO n FROM public.association_release_signature WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id;
  IF n >= 2 THEN
    RAISE EXCEPTION 'association_release_signature: a release takes two signatures (BR-ASO-020)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.signer = ANY (l.authors) OR NEW.signer = l.analyst_id OR NEW.signer = l.approved_by OR NEW.signer = l.promissory_issued_by
     OR NEW.signer = l.promissory_uploaded_by THEN
    RAISE EXCEPTION 'association_release_signature: the creator, the quote''s authors, the analyst, the approver, whoever issued the pagaré and whoever filed it do not sign the release (BR-ASO-020)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_release_signature_guard_tg BEFORE INSERT ON association_release_signature
  FOR EACH ROW EXECUTE FUNCTION association_release_signature_guard();

CREATE FUNCTION association_release_signature_frozen() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'association_release_signature: a signature is never changed or removed (BR-ASO-020)' USING ERRCODE = 'check_violation';
END
$$;
CREATE TRIGGER association_release_signature_frozen_tg BEFORE UPDATE OR DELETE ON association_release_signature
  FOR EACH ROW EXECUTE FUNCTION association_release_signature_frozen();
CREATE TRIGGER association_release_signature_no_truncate_tg BEFORE TRUNCATE ON association_release_signature
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The association's log is append-only for every role, the owner included.
CREATE FUNCTION association_log_append_only() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'association_log: the record is never changed or removed' USING ERRCODE = 'check_violation';
END
$$;
CREATE TRIGGER association_log_append_only_tg BEFORE UPDATE OR DELETE ON association_log
  FOR EACH ROW EXECUTE FUNCTION association_log_append_only();
CREATE TRIGGER association_log_no_truncate_tg BEFORE TRUNCATE ON association_log
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 4 ---------------------------------------------------------------------------------------------------------------
-- `association_loan_guard`, restated whole from stage 1's text (`V20261219060000__aso_loans`) with the release's moves. Every clause of stage
-- 1 stands; what is new is marked "stage 2".
CREATE OR REPLACE FUNCTION association_loan_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m       public.association_member%ROWTYPE;
  r       record;
  planned record;
  sg      record;
  stored  record;
  needed  uuid[];
  -- The day, in Guatemala, of the change (the application's clock, db/CLAUDE.md).
  today   date := (NEW.updated_at AT TIME ZONE 'America/Guatemala')::date;
  -- The columns a move may change, besides the three every update changes; anything else must equal what the row had.
  own     text[] := ARRAY['updated_at', 'updated_by', 'version'];
  terms   constant text[] := ARRAY['product', 'amount', 'rate_bps', 'band', 'policy', 'vehicle_note', 'method', 'term_months', 'fee',
                                    'overrides', 'disbursement_date', 'maturity_date', 'day_base', 'purpose'];
  pagare  constant text[] := ARRAY['promissory_number', 'promissory_issue_place', 'promissory_payment_place', 'promissory_issued_on',
                                    'promissory_issued_by'];
  review  constant text[] := ARRAY['status', 'request_reference', 'analysis_result', 'analysis_text', 'analyst_id'];
  -- Stage 2: the signed pagaré and the release round, written together by the move to EN_LIBERACION; the authorisation's columns.
  filing  constant text[] := ARRAY['promissory_file_id', 'promissory_sha256', 'promissory_uploaded_by', 'promissory_uploaded_at', 'signed_on',
                                    'contract_signed_reference', 'release_round_id'];
  release constant text[] := ARRAY['loan_number', 'order_number', 'payee_fingerprint', 'released_at'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    NEW.authors := ARRAY[NEW.created_by];
    IF NEW.status <> 'COTIZACION' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'association_loan %: a loan is written as a quote at version 1', NEW.folio USING ERRCODE = 'check_violation';
    END IF;
    IF num_nonnulls(NEW.request_reference, NEW.analysis_result, NEW.analysis_text, NEW.analyst_id, NEW.member_fingerprint, NEW.credit_round_id,
                    NEW.approved_by, NEW.approved_at, NEW.approval_route, NEW.rejected_by, NEW.rejected_at, NEW.rejection_reason,
                    NEW.contract_number, NEW.promissory_number, NEW.promissory_issue_place, NEW.promissory_payment_place,
                    NEW.promissory_issued_on, NEW.promissory_issued_by,
                    NEW.promissory_file_id, NEW.promissory_sha256, NEW.promissory_uploaded_by, NEW.promissory_uploaded_at, NEW.signed_on,
                    NEW.contract_signed_reference, NEW.release_round_id, NEW.loan_number, NEW.order_number, NEW.payee_fingerprint,
                    NEW.released_at) <> 0 THEN
      RAISE EXCEPTION 'association_loan %: a quote has no credit, contract or pagaré column', NEW.folio USING ERRCODE = 'check_violation';
    END IF;
    -- The member's row first, so a quote and a change of the member's status take turns.
    SELECT * INTO m FROM public.association_member WHERE tenant_id = NEW.tenant_id AND id = NEW.member_id FOR SHARE;
    IF m.status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'association_loan %: the member is not ACTIVO (BR-ASO-003)', NEW.folio USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.disbursement_date >= m.affiliated_on) IS NOT TRUE THEN
      RAISE EXCEPTION 'association_loan %: the disbursement date is before the member''s affiliation', NEW.folio USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- An update. Only the moves below exist; a terminal status, and every later one of the final design, does not change here.
  IF OLD.status NOT IN ('COTIZACION', 'EN_APROBACION', 'APROBADO', 'EN_LIBERACION') THEN
    RAISE EXCEPTION 'association_loan %: a % loan does not change', OLD.folio, OLD.status USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'association_loan %: every change raises the version by one', OLD.folio USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.updated_by IS NULL THEN
    RAISE EXCEPTION 'association_loan %: every change names who makes it', OLD.folio USING ERRCODE = 'check_violation';
  END IF;
  -- The quote's authors are the guard's: they only grow, with whoever changes the quote.
  NEW.authors := OLD.authors;

  IF OLD.status = 'COTIZACION' AND NEW.status = 'COTIZACION' THEN
    own := own || terms || ARRAY['purpose', 'authors'];
    IF NOT (NEW.updated_by = ANY (OLD.authors)) THEN
      NEW.authors := OLD.authors || NEW.updated_by;
    END IF;
    IF NEW.disbursement_date IS DISTINCT FROM OLD.disbursement_date THEN
      SELECT * INTO m FROM public.association_member WHERE tenant_id = NEW.tenant_id AND id = NEW.member_id FOR SHARE;
      IF (NEW.disbursement_date >= m.affiliated_on) IS NOT TRUE THEN
        RAISE EXCEPTION 'association_loan %: the disbursement date is before the member''s affiliation', OLD.folio USING ERRCODE = 'check_violation';
      END IF;
    END IF;

  ELSIF OLD.status = 'COTIZACION' AND NEW.status = 'DESCARTADO' THEN
    own := own || ARRAY['status'];

  ELSIF OLD.status = 'COTIZACION' AND NEW.status = 'RECHAZADO' THEN
    -- An unfavourable analysis ends the quote: no round, no fingerprint (the check proves it).
    own := own || review;
    IF NEW.analysis_result IS DISTINCT FROM 'DESFAVORABLE' OR NEW.analyst_id IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: a quote is rejected by an unfavourable analysis of the person who records it (BR-ASO-015)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    -- Three distinct people (BR-ASO-017, BR-APR-007): the analyst is none of the quote's authors, its creator and everyone who changed it.
    IF NEW.analyst_id = ANY (OLD.authors) THEN
      RAISE EXCEPTION 'association_loan %: the analyst is not an author of the quote (BR-ASO-017)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'COTIZACION' AND NEW.status = 'EN_APROBACION' THEN
    own := own || review || ARRAY['member_fingerprint', 'credit_round_id'];
    IF NEW.analysis_result IS DISTINCT FROM 'FAVORABLE' OR NEW.analyst_id IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: a credit is submitted by a favourable analysis of the person who records it (BR-ASO-015)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    -- Three distinct people (BR-ASO-017, BR-APR-007): the analyst is none of the quote's authors, its creator and everyone who changed it.
    IF NEW.analyst_id = ANY (OLD.authors) THEN
      RAISE EXCEPTION 'association_loan %: the analyst is not an author of the quote (BR-ASO-017)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    -- The member's row first (as the quote's insert does): the reception takes the member as it is now (BR-ASO-015).
    SELECT * INTO m FROM public.association_member WHERE tenant_id = NEW.tenant_id AND id = NEW.member_id FOR SHARE;
    IF m.status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'association_loan %: the member is not ACTIVO (BR-ASO-003)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = NEW.credit_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_CREDIT' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN' THEN
      RAISE EXCEPTION 'association_loan %: EN_APROBACION names the loan''s own OPEN ASOC_CREDIT round (BR-ASO-017)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    -- One submission, by the analyst; the only other steps the engine records now are the edits of the quote's authors (`authors`: its
    -- creator and every person who changed it), so the engine bars each of them from the decision (three people at least, BR-ASO-017).
    IF (SELECT count(*) FROM public.approval_step
         WHERE tenant_id = NEW.tenant_id AND round_id = NEW.credit_round_id AND kind = 'SUBMIT' AND actor_id = NEW.analyst_id) <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step s
                   WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.credit_round_id AND s.kind <> 'SUBMIT'
                     AND NOT (s.kind = 'EDIT' AND s.actor_id = ANY (OLD.authors))) THEN
      RAISE EXCEPTION 'association_loan %: the round has the analyst''s submission and the quote authors'' edits only (BR-ASO-017)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM unnest(OLD.authors) AS a(actor)
                WHERE a.actor <> NEW.analyst_id
                  AND NOT EXISTS (SELECT 1 FROM public.approval_step s
                                   WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.credit_round_id AND s.kind = 'EDIT'
                                     AND s.actor_id = a.actor)) THEN
      RAISE EXCEPTION 'association_loan %: every author of the quote is noted on the round, so the engine bars them from the decision (BR-ASO-017)',
        OLD.folio USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status = 'APROBADO' THEN
    own := own || ARRAY['status', 'approved_by', 'approved_at', 'approval_route', 'contract_number'] || pagare;
    IF NEW.approved_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: the approver is the person who updates', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.promissory_number IS NOT NULL AND NEW.promissory_issued_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: the pagaré is issued by the person who updates', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = OLD.credit_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_CREDIT' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'APPROVED'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = OLD.credit_round_id AND kind = 'APPROVE'
                         AND actor_id = NEW.approved_by) THEN
      RAISE EXCEPTION 'association_loan %: APROBADO names its ASOC_CREDIT round APPROVED by the approver (BR-ASO-017)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-ASO-018: the plan is stored with the approval, one instalment per term, and its capital is the amount.
    SELECT count(*) AS n, sum(capital) AS capital INTO planned FROM public.association_loan_instalment
     WHERE tenant_id = NEW.tenant_id AND loan_id = OLD.id;
    IF planned.n IS DISTINCT FROM coalesce(OLD.term_months, 1) OR planned.capital IS DISTINCT FROM OLD.amount::numeric THEN
      RAISE EXCEPTION 'association_loan %: APROBADO needs the stored plan, one instalment per term, its capital the amount (BR-ASO-018)',
        OLD.folio USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status = 'RECHAZADO' THEN
    own := own || ARRAY['status', 'rejected_by', 'rejected_at', 'rejection_reason'];
    IF NEW.rejected_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: the rejecter is the person who updates', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = OLD.credit_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_CREDIT' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'REJECTED'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = OLD.credit_round_id AND kind = 'REJECT'
                         AND actor_id = NEW.rejected_by) THEN
      RAISE EXCEPTION 'association_loan %: RECHAZADO names its ASOC_CREDIT round REJECTED by the rejecter (BR-ASO-017)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.association_loan_instalment WHERE tenant_id = NEW.tenant_id AND loan_id = OLD.id) THEN
      RAISE EXCEPTION 'association_loan %: a rejected credit keeps no plan (BR-ASO-018)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'APROBADO' AND NEW.status = 'APROBADO' THEN
    -- The pagaré's issue: once, with its number; nothing else changes (BR-ASO-018).
    own := own || pagare;
    IF OLD.promissory_number IS NOT NULL THEN
      RAISE EXCEPTION 'association_loan %: the pagaré is issued once', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.promissory_number IS NULL OR NEW.promissory_issued_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: the pagaré is issued whole, by the person who updates', OLD.folio USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'APROBADO' AND NEW.status = 'EN_LIBERACION' THEN
    -- Stage 2: the signed pagaré is filed, once, and the release round is submitted (BR-ASO-019, BR-ASO-020).
    own := own || ARRAY['status'] || filing;
    IF OLD.promissory_number IS NULL THEN
      RAISE EXCEPTION 'association_loan %: EN_LIBERACION needs the pagaré issued (BR-ASO-019)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    IF num_nonnulls(NEW.promissory_file_id, NEW.promissory_sha256, NEW.promissory_uploaded_by, NEW.promissory_uploaded_at, NEW.signed_on,
                    NEW.contract_signed_reference, NEW.release_round_id) <> 7
       OR NEW.promissory_uploaded_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: the signed pagaré is filed whole, by the person who updates (BR-ASO-019)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.signed_on > today THEN
      RAISE EXCEPTION 'association_loan %: the pagaré is not signed after today (BR-ASO-019)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    -- The file is this loan's, attached, of the pagaré's purpose and of a type the pagaré may be (the size is the policy's, at the attach), and
    -- the server's own copy, part `pagare-copia`: the client's upload is part `pagare`, so a link the client holds can never write the loan's file.
    SELECT id, purpose, owner_id, status, content_type, part INTO stored FROM public.stored_file
     WHERE tenant_id = NEW.tenant_id AND id = NEW.promissory_file_id FOR SHARE;
    IF stored.id IS NULL OR stored.purpose <> 'association-promissory-note' OR stored.owner_id <> OLD.id OR stored.status <> 'ATTACHED'
       OR stored.part <> 'pagare-copia' OR stored.content_type NOT IN ('application/pdf', 'image/jpeg', 'image/png') THEN
      RAISE EXCEPTION 'association_loan %: the file is the loan''s own attached pagaré copy (PDF, JPEG or PNG) (BR-ASO-019)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = NEW.release_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_RELEASE' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'OPEN' THEN
      RAISE EXCEPTION 'association_loan %: EN_LIBERACION names the loan''s own OPEN ASOC_RELEASE round (BR-ASO-020)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    -- The round holds the submission of whoever files the pagaré and the edits of the people who made the credit (the quote's authors, its
    -- analyst, its approver and whoever issued the pagaré), so the engine bars each of them from signing; the submitter is barred as such and
    -- needs no edit of their own.
    needed := OLD.authors || OLD.analyst_id || OLD.approved_by || OLD.promissory_issued_by;
    IF (SELECT count(*) FROM public.approval_step
         WHERE tenant_id = NEW.tenant_id AND round_id = NEW.release_round_id AND kind = 'SUBMIT' AND actor_id = NEW.promissory_uploaded_by) <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step s
                   WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.release_round_id AND s.kind <> 'SUBMIT'
                     AND NOT (s.kind = 'EDIT' AND s.actor_id = ANY (needed))) THEN
      RAISE EXCEPTION 'association_loan %: the release round has the submission of whoever files the pagaré and the edits of the credit''s people only (BR-ASO-020)',
        OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM unnest(needed) AS a(actor)
                WHERE a.actor <> NEW.promissory_uploaded_by
                  AND NOT EXISTS (SELECT 1 FROM public.approval_step s
                                   WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.release_round_id AND s.kind = 'EDIT'
                                     AND s.actor_id = a.actor)) THEN
      RAISE EXCEPTION 'association_loan %: the creator, the quote''s authors, the analyst, the approver and the pagaré''s issuer are all noted on the release round, so the engine bars them from signing (BR-ASO-020)',
        OLD.folio USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'EN_LIBERACION' AND NEW.status = 'AUTORIZADO' THEN
    -- Stage 2: the second signature authorises the loan (BR-ASO-020).
    own := own || ARRAY['status'] || release;
    -- The member's row, as the disbursement will read it: the payee fingerprint is frozen from the bank details as they are now.
    SELECT * INTO m FROM public.association_member WHERE tenant_id = NEW.tenant_id AND id = NEW.member_id FOR SHARE;
    -- Money leaves at the disbursement: the member is still ACTIVO when the loan is authorised (BR-ASO-020; the first signature needs no such check).
    IF m.status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'association_loan %: the member is not ACTIVO (BR-ASO-003, BR-ASO-020)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = OLD.release_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_RELEASE' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'association_loan %: AUTORIZADO names its ASOC_RELEASE round APPROVED (BR-ASO-020)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    -- The two decisions of the round are two people, the second the person who updates, and they are the two signatures of two seats.
    SELECT (SELECT actor_id FROM public.approval_step
             WHERE tenant_id = NEW.tenant_id AND round_id = OLD.release_round_id AND kind = 'VALIDATE') AS first_signer,
           (SELECT actor_id FROM public.approval_step
             WHERE tenant_id = NEW.tenant_id AND round_id = OLD.release_round_id AND kind = 'APPROVE') AS second_signer INTO sg;
    IF sg.first_signer IS NULL OR sg.second_signer IS NULL OR sg.first_signer = sg.second_signer
       OR NEW.updated_by IS DISTINCT FROM sg.second_signer THEN
      RAISE EXCEPTION 'association_loan %: AUTORIZADO follows two decisions of two people, the second the person who updates (BR-ASO-020)',
        OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    SELECT count(*) AS n,
           count(*) FILTER (WHERE signer = sg.first_signer) AS first_n,
           count(*) FILTER (WHERE signer = sg.second_signer) AS second_n,
           count(DISTINCT seat) AS seats,
           max(signed_at) FILTER (WHERE signer = sg.first_signer) AS first_at,
           max(signed_at) FILTER (WHERE signer = sg.second_signer) AS second_at INTO planned
      FROM public.association_release_signature WHERE tenant_id = NEW.tenant_id AND loan_id = OLD.id AND round_id = OLD.release_round_id;
    IF planned.n <> 2 OR planned.first_n <> 1 OR planned.second_n <> 1 OR planned.seats <> 2 OR planned.first_at > planned.second_at THEN
      RAISE EXCEPTION 'association_loan %: AUTORIZADO has the two signatures, of two seats, of the round''s two deciders (BR-ASO-020)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.released_at IS DISTINCT FROM planned.second_at THEN
      RAISE EXCEPTION 'association_loan %: the release is dated at the second signature (BR-ASO-020)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'EN_LIBERACION' AND NEW.status = 'RECHAZADO' THEN
    -- Stage 2: a signer's rejection ends the loan (BR-ASO-020); the plan, the contract and the pagaré stay as history.
    own := own || ARRAY['status', 'rejected_by', 'rejected_at', 'rejection_reason'];
    IF NEW.rejected_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: the rejecter is the person who updates', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = OLD.release_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_RELEASE' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'REJECTED'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = OLD.release_round_id AND kind = 'REJECT'
                         AND actor_id = NEW.rejected_by) THEN
      RAISE EXCEPTION 'association_loan %: RECHAZADO names its ASOC_RELEASE round REJECTED by the rejecter (BR-ASO-020)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;

  ELSE
    RAISE EXCEPTION 'association_loan %: a % loan cannot go % (BR-ASO-015)', OLD.folio, OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'association_loan %: the move % -> % touches a column it may not (BR-ASO-015)', OLD.folio, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE association_release_signature ENABLE ROW LEVEL SECURITY;
ALTER TABLE association_release_signature FORCE ROW LEVEL SECURITY;
CREATE POLICY association_release_signature_isolation ON association_release_signature
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-ASO-049 files the signed pagaré and submits the release round; UC-ASO-050 writes the signatures and, with the second, the authorisation;
-- UC-ASO-051 rejects. A signature is inserted and read, never changed. `authors` stays the guard's alone.
GRANT UPDATE (promissory_file_id, promissory_sha256, promissory_uploaded_by, promissory_uploaded_at, signed_on, contract_signed_reference,
              release_round_id, loan_number, order_number, payee_fingerprint, released_at)
  ON association_loan TO bba_app;
GRANT SELECT ON association_release_signature TO bba_app;
GRANT INSERT (id, tenant_id, loan_id, round_id, seat, signer, signed_at, act_reference) ON association_release_signature TO bba_app;
