-- T-ASOC S4, stage 1: the association's loans, up to the approval of the credit and the pagaré's issue (ADR-0030, V338:Q1, Q9; UC-ASO-040..048,
-- UC-ASO-055, UC-ASO-057; BR-ASO-015, BR-ASO-017, BR-ASO-018, BR-ASO-016; BR-APR-002; owner module `association`). Two tables:
--   * `association_loan`: a request from its quote (`SC-NNNNNN`, the folio) through the signed request and the analysis, the credit's
--     approval (`ASOC_CREDIT` round, ADR-0017 amendment 25) and the issue of the pagaré (`PG-NNNNNN`). The terms are stored frozen
--     (product, amount, rate, band, policy, method, term, fee, overrides, dates, purpose): the plan is recomputed from them until the
--     approval and stored then. Money is integer cents, rates are basis points. A loan the credit rejects, or a quote dropped, is final.
--   * `association_loan_instalment`: the original plan, numbered, written once when the credit is approved and never changed or removed.
-- The status check lists every status of the final design (`COTIZACION`, `EN_APROBACION`, `APROBADO`, `EN_LIBERACION`, `AUTORIZADO`, `VIGENTE`,
-- `PAGADO`, `RECHAZADO`, `DESCARTADO`), but `association_loan_guard` of this stage lets a loan reach only `COTIZACION`, `DESCARTADO`, `RECHAZADO`,
-- `EN_APROBACION` and `APROBADO`: it fails closed, and stage 2's migration restates the function with its transitions (the signed pagaré, the
-- release round, the payee fingerprint) and the disbursement table is stage 3's. The signed-file columns are stage 2's too.
-- `credit_round_id` has no foreign key: `approval_round` is another module's table; the guard reads the round (subject `ASOC_CREDIT`, this loan,
-- its status and its steps) with `FOR SHARE`, and a partial unique index keeps one loan per round.
--
-- Standard columns. `association_loan`: the full set (`version`, `updated_*`), `created_by` NOT NULL and no row a check skips: a seed names its
-- actor. `association_loan_instalment` has `created_at` and `created_by` only, no `version` and no `updated_*` (db/CLAUDE.md, "Standard columns";
-- db/SCHEMA_NOTES.md, "Tables without the full standard columns"): a row written once with its parent and never changed, so there is no later
-- writer to record; the trigger refuses every UPDATE and DELETE, for the owner too. The application role never deletes.
--
-- What no CHECK can hold (it reads other rows) goes in the triggers:
--   * `association_loan_guard` (BEFORE INSERT OR UPDATE): a new loan is a quote of an ACTIVO member (the member is read `FOR SHARE`, so a loan and
--     a change of the member's status take turns) dated no earlier than the affiliation, with no credit or pagaré column; afterwards only
--       COTIZACION -> COTIZACION   (terms and purpose change),
--       COTIZACION -> DESCARTADO,
--       COTIZACION -> RECHAZADO    (an unfavourable analysis: no round),
--       COTIZACION -> EN_APROBACION (a favourable analysis; the loan's own OPEN `ASOC_CREDIT` round, submitted by the analyst),
--         both analyses by someone who is not in `authors`: creator, analyst and approver are three distinct people (BR-ASO-017),
--       EN_APROBACION -> APROBADO  (the round APPROVED by `approved_by`; the stored plan complete: one instalment per term, its capital the amount),
--       EN_APROBACION -> RECHAZADO (the round REJECTED by `rejected_by`),
--       APROBADO -> APROBADO       (the pagaré's issue, once),
--     each raising `version` by exactly one and touching only the columns of its move (`to_jsonb(NEW) - own` against OLD, so the frozen columns
--     `id, tenant_id, folio, member_id, created_at, created_by` and the terms after the quote never change). Every other move raises.
--   * `association_loan_instalment_guard` (BEFORE INSERT): the loan is EN_APROBACION (read `FOR SHARE`, so the approval, which updates it, and an
--     insert take turns), numbers run from 1 without a gap, the first opens at the loan's amount on or after the disbursement date, each opens at
--     the previous closing and falls after the previous due date.
--   * `association_loan_plan_check` (deferred constraint trigger on the instalment numbered 1, so once per loan at commit): the plan's capital adds
--     up to the loan's amount. Numbering without a gap puts an instalment numbered 1 in every plan.
-- The business dates a loan carries are read in America/Guatemala by the application.
--
-- Indexes, each for a named query of UseCase-ASO.md:
--   - `association_loan_folio_uq (tenant_id, folio)`: the folio's uniqueness and UC-ASO-042's default order, folio descending (the same btree
--     read backwards, so no second index);
--   - `association_loan_request_uq`, `association_loan_contract_uq`, `association_loan_promissory_uq` (where set): the uniqueness of the request
--     reference, the contract and the pagaré numbers, and a loan found by each;
--   - `association_loan_round_uq (tenant_id, credit_round_id) WHERE credit_round_id IS NOT NULL`: one loan per round and the round's lookup
--     (UC-ASO-055's open rounds name their loan);
--   - `association_loan_status_ix (tenant_id, status, folio DESC)`: UC-ASO-042 filtered by status;
--   - `association_loan_member_ix (tenant_id, member_id, folio DESC)`: UC-ASO-042 filtered by a member, and the member's foreign key;
--   - `association_loan_tenant_id_uq (tenant_id, id)`: the instalment's foreign key;
--   - `association_loan_instalment_number_uq (tenant_id, loan_id, number)`: UC-ASO-043's plan in order, UC-ASO-057's export, the guard's
--     previous instalment, and the foreign key.
-- The product filter of UC-ASO-042 has no index: an association holds a few thousand loans, and the status or the member narrows first.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_loan (
  id                        uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id                 uuid        NOT NULL REFERENCES tenant (id),
  folio                     text        NOT NULL CONSTRAINT association_loan_folio_ck CHECK (folio ~ '^SC-[0-9]{6,}$'),
  contract_number           text        CONSTRAINT association_loan_contract_ck CHECK (contract_number ~ '^CT-[0-9]{6,}$'),
  promissory_number         text        CONSTRAINT association_loan_promissory_ck CHECK (promissory_number ~ '^PG-[0-9]{6,}$'),
  member_id                 uuid        NOT NULL,
  -- The terms, frozen from the quote (BR-ASO-011..014; the application validates the rate, the band and the overrides).
  product                   text        NOT NULL CONSTRAINT association_loan_product_ck
                                          CHECK (product IN ('FINANCIAMIENTO', 'EXTRAFINANCIAMIENTO', 'BONO14', 'AGUINALDO')),
  amount                    bigint      NOT NULL CONSTRAINT association_loan_amount_ck CHECK (amount > 0),
  rate_bps                  integer     NOT NULL CONSTRAINT association_loan_rate_ck CHECK (rate_bps BETWEEN 0 AND 10000),
  -- LIBRE is a simulator's band: a loan is never formalised at a free rate (BR-ASO-010).
  band                      text        NOT NULL CONSTRAINT association_loan_band_ck CHECK (band IN ('HASTA_100K', 'TRAMO_100K_101K', 'MAYOR_101K')),
  policy                    text        NOT NULL CONSTRAINT association_loan_policy_ck CHECK (policy IN ('TARIFARIO', 'VEHICULO')),
  vehicle_note              text        CONSTRAINT association_loan_vehicle_note_ck
                                          CHECK (btrim(vehicle_note) = vehicle_note AND char_length(vehicle_note) BETWEEN 1 AND 300
                                                 AND vehicle_note !~ '[\x01-\x1f\x7f-\x9f]'),
  method                    text        NOT NULL CONSTRAINT association_loan_method_ck
                                          CHECK (method IN ('ANTICIPADA', 'VENCIDA', 'CAPITAL_UNIFORME', 'PLAN_VARIABLE', 'UNICO')),
  term_months               integer     CONSTRAINT association_loan_term_ck CHECK (term_months BETWEEN 1 AND 60),
  fee                       bigint      CONSTRAINT association_loan_fee_ck CHECK (fee > 0),
  overrides                 jsonb       NOT NULL DEFAULT '[]' CONSTRAINT association_loan_overrides_ck CHECK (jsonb_typeof(overrides) = 'array'),
  disbursement_date         date        NOT NULL,
  maturity_date             date,
  day_base                  integer     CONSTRAINT association_loan_day_base_ck CHECK (day_base IN (360, 365)),
  purpose                   text        NOT NULL CONSTRAINT association_loan_purpose_ck
                                          CHECK (btrim(purpose) = purpose AND char_length(purpose) BETWEEN 1 AND 200 AND purpose !~ '[\x01-\x1f\x7f-\x9f]'),
  -- The credit (BR-ASO-015, BR-ASO-017). `member_fingerprint` is a SHA-256 of the member's identity at the reception, a hash and no more.
  request_reference         text        CONSTRAINT association_loan_request_reference_ck
                                          CHECK (btrim(request_reference) = request_reference AND char_length(request_reference) BETWEEN 1 AND 40
                                                 AND request_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  analysis_result           text        CONSTRAINT association_loan_analysis_result_ck CHECK (analysis_result IN ('FAVORABLE', 'DESFAVORABLE')),
  analysis_text             text        CONSTRAINT association_loan_analysis_text_ck CHECK (btrim(analysis_text) <> '' AND char_length(analysis_text) <= 1000),
  analyst_id                uuid,
  member_fingerprint        text        CONSTRAINT association_loan_member_fingerprint_ck CHECK (member_fingerprint ~ '^[0-9a-f]{64}$'),
  credit_round_id           uuid,
  approved_by               uuid,
  approved_at               timestamptz,
  approval_route            text        CONSTRAINT association_loan_approval_route_ck CHECK (approval_route IN ('GERENCIA', 'JUNTA')),
  rejected_by               uuid,
  rejected_at               timestamptz,
  rejection_reason          text        CONSTRAINT association_loan_rejection_reason_ck
                                          CHECK (btrim(rejection_reason) <> '' AND char_length(rejection_reason) <= 500),
  -- The pagaré's issue (BR-ASO-018). The signed file's columns are stage 2's.
  promissory_issue_place    text        CONSTRAINT association_loan_issue_place_ck
                                          CHECK (btrim(promissory_issue_place) = promissory_issue_place AND char_length(promissory_issue_place) BETWEEN 1 AND 100),
  promissory_payment_place  text        CONSTRAINT association_loan_payment_place_ck
                                          CHECK (btrim(promissory_payment_place) = promissory_payment_place AND char_length(promissory_payment_place) BETWEEN 1 AND 100),
  promissory_issued_on      date,
  promissory_issued_by      uuid,
  status                    text        NOT NULL DEFAULT 'COTIZACION' CONSTRAINT association_loan_status_ck CHECK (status IN (
                                          'COTIZACION', 'EN_APROBACION', 'APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE', 'PAGADO',
                                          'RECHAZADO', 'DESCARTADO')),
  created_at                timestamptz NOT NULL DEFAULT now(),
  created_by                uuid        NOT NULL,
  -- Everyone who wrote the quote: its creator and every person who changed it (maintained by the guard alone, never granted to the
  -- application). The credit round notes each of them as an editor, so none of them decides it (BR-ASO-017).
  authors                   uuid[]      NOT NULL DEFAULT '{}' CONSTRAINT association_loan_authors_ck CHECK (cardinality(authors) >= 1),
  updated_at                timestamptz NOT NULL DEFAULT now(),
  updated_by                uuid,
  version                   bigint      NOT NULL DEFAULT 1,
  CONSTRAINT association_loan_member_fk FOREIGN KEY (tenant_id, member_id) REFERENCES association_member (tenant_id, id),
  CONSTRAINT association_loan_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT association_loan_folio_uq UNIQUE (tenant_id, folio),
  -- BR-ASO-011, BR-ASO-013: the shape of the terms per product. Every test names IS NULL or IS NOT NULL: a comparison with a NULL is not false and
  -- a CHECK passes on it.
  CONSTRAINT association_loan_terms_ck CHECK (
    (product = 'FINANCIAMIENTO' AND term_months IS NOT NULL AND term_months BETWEEN 13 AND 60
       AND method IN ('ANTICIPADA', 'VENCIDA', 'CAPITAL_UNIFORME', 'PLAN_VARIABLE') AND maturity_date IS NULL AND day_base IS NULL)
    OR (product = 'EXTRAFINANCIAMIENTO' AND term_months IS NOT NULL AND term_months BETWEEN 1 AND 12
       AND method IN ('ANTICIPADA', 'VENCIDA', 'CAPITAL_UNIFORME', 'PLAN_VARIABLE') AND maturity_date IS NULL AND day_base IS NULL)
    OR (product IN ('BONO14', 'AGUINALDO') AND term_months IS NULL AND method = 'UNICO' AND maturity_date IS NOT NULL
       AND maturity_date > disbursement_date AND day_base IS NOT NULL AND overrides = '[]'::jsonb)),
  -- BR-ASO-013: a fee only with the variable plan, and the variable plan has one.
  CONSTRAINT association_loan_fee_method_ck CHECK ((fee IS NOT NULL) = (method = 'PLAN_VARIABLE')),
  -- BR-ASO-010: the vehicle policy carries its note, and only it.
  CONSTRAINT association_loan_policy_note_ck CHECK ((policy = 'VEHICULO') = (vehicle_note IS NOT NULL)),
  -- Whoever reaches EN_APROBACION or later has the signed request's reference and the analysis (BR-ASO-015); a quote, and one dropped, have none.
  CONSTRAINT association_loan_request_ck CHECK (
    (status IN ('COTIZACION', 'DESCARTADO') AND request_reference IS NULL AND analysis_result IS NULL AND analysis_text IS NULL
       AND analyst_id IS NULL AND member_fingerprint IS NULL AND credit_round_id IS NULL)
    OR (status NOT IN ('COTIZACION', 'DESCARTADO') AND request_reference IS NOT NULL AND analysis_result IS NOT NULL
       AND analysis_text IS NOT NULL AND analyst_id IS NOT NULL)),
  -- A favourable analysis opened a credit round and froze the member's fingerprint: every status on that path has both.
  CONSTRAINT association_loan_credit_ck CHECK (
    status NOT IN ('EN_APROBACION', 'APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE', 'PAGADO')
    OR (analysis_result IS NOT DISTINCT FROM 'FAVORABLE' AND credit_round_id IS NOT NULL AND member_fingerprint IS NOT NULL)),
  -- BR-ASO-016, BR-ASO-017, BR-ASO-018: the approval's four columns from APROBADO on, and none before.
  CONSTRAINT association_loan_approved_ck CHECK (
    (status IN ('APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE', 'PAGADO')
       AND approved_by IS NOT NULL AND approved_at IS NOT NULL AND approval_route IS NOT NULL AND contract_number IS NOT NULL)
    OR (status NOT IN ('APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE', 'PAGADO')
       AND approved_by IS NULL AND approved_at IS NULL AND approval_route IS NULL AND contract_number IS NULL)),
  -- RECHAZADO is reached by an unfavourable analysis (no round, no fingerprint, no rejection) or by a rejected round (the rejection whole).
  CONSTRAINT association_loan_rejected_ck CHECK (
    (status <> 'RECHAZADO' AND rejected_by IS NULL AND rejected_at IS NULL AND rejection_reason IS NULL)
    OR (status = 'RECHAZADO' AND analysis_result IS NOT DISTINCT FROM 'DESFAVORABLE' AND credit_round_id IS NULL
       AND member_fingerprint IS NULL AND rejected_by IS NULL AND rejected_at IS NULL AND rejection_reason IS NULL)
    OR (status = 'RECHAZADO' AND analysis_result IS NOT DISTINCT FROM 'FAVORABLE' AND credit_round_id IS NOT NULL
       AND member_fingerprint IS NOT NULL AND rejected_by IS NOT NULL AND rejected_at IS NOT NULL AND rejection_reason IS NOT NULL)),
  -- BR-ASO-018: the pagaré's number, places, date and issuer are given whole or not at all, and only with a contract.
  CONSTRAINT association_loan_promissory_whole_ck CHECK (
    num_nonnulls(promissory_number, promissory_issue_place, promissory_payment_place, promissory_issued_on, promissory_issued_by) IN (0, 5)
    AND (promissory_number IS NULL OR contract_number IS NOT NULL))
);
-- Uniqueness of the numbers and the request reference (BR-NUM series SC, CT and PG; BR-ASO-015's reference).
CREATE UNIQUE INDEX association_loan_request_uq ON association_loan (tenant_id, request_reference) WHERE request_reference IS NOT NULL;
CREATE UNIQUE INDEX association_loan_contract_uq ON association_loan (tenant_id, contract_number) WHERE contract_number IS NOT NULL;
CREATE UNIQUE INDEX association_loan_promissory_uq ON association_loan (tenant_id, promissory_number) WHERE promissory_number IS NOT NULL;
-- UC-ASO-055: the round of a loan, and a round serves one loan.
CREATE UNIQUE INDEX association_loan_round_uq ON association_loan (tenant_id, credit_round_id) WHERE credit_round_id IS NOT NULL;
-- UC-ASO-042: the list by status, and by member (this also serves the member's foreign key), the default order folio descending.
CREATE INDEX association_loan_status_ix ON association_loan (tenant_id, status, folio DESC);
CREATE INDEX association_loan_member_ix ON association_loan (tenant_id, member_id, folio DESC);

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_loan_instalment (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  loan_id     uuid        NOT NULL,
  number      integer     NOT NULL CONSTRAINT association_loan_instalment_number_ck CHECK (number >= 1),
  due_on      date        NOT NULL,
  opening     bigint      NOT NULL CONSTRAINT association_loan_instalment_opening_ck CHECK (opening > 0),
  interest    bigint      NOT NULL CONSTRAINT association_loan_instalment_interest_ck CHECK (interest >= 0),
  capital     bigint      NOT NULL CONSTRAINT association_loan_instalment_capital_ck CHECK (capital >= 0),
  payment     bigint      NOT NULL CONSTRAINT association_loan_instalment_payment_ck CHECK (payment > 0),
  closing     bigint      NOT NULL CONSTRAINT association_loan_instalment_closing_ck CHECK (closing >= 0),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid        NOT NULL,
  CONSTRAINT association_loan_instalment_loan_fk FOREIGN KEY (tenant_id, loan_id) REFERENCES association_loan (tenant_id, id),
  CONSTRAINT association_loan_instalment_number_uq UNIQUE (tenant_id, loan_id, number),
  -- BR-ASO-014: an instalment is its interest and its capital, and the balance falls by the capital.
  CONSTRAINT association_loan_instalment_balance_ck CHECK (opening + interest - payment = closing AND payment = interest + capital)
);

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The shape that no CHECK can hold (it reads the member, the credit round and the plan) and what may change afterwards. The application checks
-- the same first and answers with codes; the text of an exception is for developers.
CREATE FUNCTION association_loan_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m       public.association_member%ROWTYPE;
  r       record;
  planned record;
  -- The columns a move may change, besides the three every update changes; anything else must equal what the row had.
  own     text[] := ARRAY['updated_at', 'updated_by', 'version'];
  terms   constant text[] := ARRAY['product', 'amount', 'rate_bps', 'band', 'policy', 'vehicle_note', 'method', 'term_months', 'fee',
                                    'overrides', 'disbursement_date', 'maturity_date', 'day_base', 'purpose'];
  pagare  constant text[] := ARRAY['promissory_number', 'promissory_issue_place', 'promissory_payment_place', 'promissory_issued_on',
                                    'promissory_issued_by'];
  review  constant text[] := ARRAY['status', 'request_reference', 'analysis_result', 'analysis_text', 'analyst_id'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    NEW.authors := ARRAY[NEW.created_by];
    IF NEW.status <> 'COTIZACION' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'association_loan %: a loan is written as a quote at version 1', NEW.folio USING ERRCODE = 'check_violation';
    END IF;
    IF num_nonnulls(NEW.request_reference, NEW.analysis_result, NEW.analysis_text, NEW.analyst_id, NEW.member_fingerprint, NEW.credit_round_id,
                    NEW.approved_by, NEW.approved_at, NEW.approval_route, NEW.rejected_by, NEW.rejected_at, NEW.rejection_reason,
                    NEW.contract_number, NEW.promissory_number, NEW.promissory_issue_place, NEW.promissory_payment_place,
                    NEW.promissory_issued_on, NEW.promissory_issued_by) <> 0 THEN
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
  IF OLD.status NOT IN ('COTIZACION', 'EN_APROBACION', 'APROBADO') THEN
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
CREATE TRIGGER association_loan_guard_tg BEFORE INSERT OR UPDATE ON association_loan
  FOR EACH ROW EXECUTE FUNCTION association_loan_guard();
CREATE TRIGGER association_loan_no_delete_tg BEFORE DELETE ON association_loan FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER association_loan_no_truncate_tg BEFORE TRUNCATE ON association_loan FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The plan is written while the credit is being approved, in order, and never again.
CREATE FUNCTION association_loan_instalment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  l    public.association_loan%ROWTYPE;
  prev public.association_loan_instalment%ROWTYPE;
BEGIN
  -- The loan first (the approval updates it under a lock that conflicts with this one), then the previous instalment.
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = NEW.tenant_id AND id = NEW.loan_id FOR SHARE;
  IF l.status IS DISTINCT FROM 'EN_APROBACION' THEN
    RAISE EXCEPTION 'association_loan_instalment: the plan of % is written while it is EN_APROBACION (BR-ASO-018)', l.folio
      USING ERRCODE = 'check_violation';
  END IF;
  -- The plan is the approved credit's: its round is closed APPROVED before the plan is written (lock order: the loan, then the round).
  IF NOT EXISTS (SELECT 1 FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = l.credit_round_id AND status = 'APPROVED'
                    AND subject_type = 'ASOC_CREDIT' AND subject_id = l.id FOR SHARE) THEN
    RAISE EXCEPTION 'association_loan_instalment: the plan of % is written once its ASOC_CREDIT round is APPROVED (BR-ASO-018)', l.folio
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO prev FROM public.association_loan_instalment
   WHERE tenant_id = NEW.tenant_id AND loan_id = NEW.loan_id ORDER BY number DESC LIMIT 1;
  IF NEW.number <> coalesce(prev.number, 0) + 1 OR NEW.number > coalesce(l.term_months, 1) THEN
    RAISE EXCEPTION 'association_loan_instalment: the plan of % numbers its instalments from 1 without a gap, one per term', l.folio
      USING ERRCODE = 'check_violation';
  END IF;
  IF prev.id IS NULL THEN
    -- The first opens at the amount; an anticipated plan collects it on the disbursement date itself.
    IF NEW.opening <> l.amount OR NEW.due_on < l.disbursement_date THEN
      RAISE EXCEPTION 'association_loan_instalment: the first instalment of % opens at the amount, on or after the disbursement date', l.folio
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.opening <> prev.closing OR NEW.due_on <= prev.due_on THEN
    RAISE EXCEPTION 'association_loan_instalment: instalment % of % opens at the previous closing and falls after it', NEW.number, l.folio
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_loan_instalment_guard_tg BEFORE INSERT ON association_loan_instalment
  FOR EACH ROW EXECUTE FUNCTION association_loan_instalment_guard();

CREATE FUNCTION association_loan_instalment_frozen() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'association_loan_instalment: the plan is never changed or removed (BR-ASO-018)' USING ERRCODE = 'check_violation';
END
$$;
CREATE TRIGGER association_loan_instalment_frozen_tg BEFORE UPDATE OR DELETE ON association_loan_instalment
  FOR EACH ROW EXECUTE FUNCTION association_loan_instalment_frozen();
CREATE TRIGGER association_loan_instalment_no_truncate_tg BEFORE TRUNCATE ON association_loan_instalment
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The plan is whole at commit: once per loan (the instalment numbered 1 is in every plan, the guard numbers without a gap), the capital of
-- every instalment of the loan adds up to its amount.
CREATE FUNCTION association_loan_plan_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  l public.association_loan%ROWTYPE;
  s record;
BEGIN
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = NEW.tenant_id AND id = NEW.loan_id;
  SELECT count(*) AS n, sum(capital) AS capital INTO s FROM public.association_loan_instalment
   WHERE tenant_id = NEW.tenant_id AND loan_id = NEW.loan_id;
  IF s.capital IS DISTINCT FROM l.amount::numeric OR s.n IS DISTINCT FROM coalesce(l.term_months, 1) THEN
    RAISE EXCEPTION 'association_loan %: its plan is one instalment per term and its capital adds up to the amount (BR-ASO-018)', l.folio
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER association_loan_instalment_plan_tg
  AFTER INSERT ON association_loan_instalment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.number = 1) EXECUTE FUNCTION association_loan_plan_check();

-- 5 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE association_loan ENABLE ROW LEVEL SECURITY;
ALTER TABLE association_loan FORCE ROW LEVEL SECURITY;
CREATE POLICY association_loan_isolation ON association_loan
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE association_loan_instalment ENABLE ROW LEVEL SECURITY;
ALTER TABLE association_loan_instalment FORCE ROW LEVEL SECURITY;
CREATE POLICY association_loan_instalment_isolation ON association_loan_instalment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-ASO-040 quotes (the terms and the folio); UC-ASO-041 changes the terms of a quote or drops it; UC-ASO-044 records the analysis and, when it
-- is favourable, the round; UC-ASO-045 and 046 decide; UC-ASO-045 and 047 issue the pagaré. Nothing deletes. The plan is inserted and read.
GRANT SELECT ON association_loan, association_loan_instalment TO bba_app;
GRANT INSERT (id, tenant_id, folio, member_id, product, amount, rate_bps, band, policy, vehicle_note, method, term_months, fee, overrides,
              disbursement_date, maturity_date, day_base, purpose, created_at, created_by, updated_at, updated_by)
  ON association_loan TO bba_app;
GRANT UPDATE (product, amount, rate_bps, band, policy, vehicle_note, method, term_months, fee, overrides, disbursement_date, maturity_date,
              day_base, purpose, status, request_reference, analysis_result, analysis_text, analyst_id, member_fingerprint, credit_round_id,
              approved_by, approved_at, approval_route, rejected_by, rejected_at, rejection_reason, contract_number, promissory_number,
              promissory_issue_place, promissory_payment_place, promissory_issued_on, promissory_issued_by, updated_at, updated_by, version)
  ON association_loan TO bba_app;
GRANT INSERT (id, tenant_id, loan_id, number, due_on, opening, interest, capital, payment, closing, created_at, created_by)
  ON association_loan_instalment TO bba_app;
