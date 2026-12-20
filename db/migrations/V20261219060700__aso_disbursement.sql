-- T-ASOC S4, stage 3: the disbursement of an authorised loan (ADR-0030, V338:Q1, Q6; UC-ASO-052, UC-ASO-053, UC-ASO-054, UC-ASO-056;
-- BR-ASO-021, BR-ASO-020; BR-TRE-018, BR-APR-007, BR-JRN-014; owner module `association`). It follows `V20261219060100__aso_release` (the
-- release: `AUTORIZADO`, the order `SD-`, the payee fingerprint frozen) and adds:
--   * `association_disbursement`: one row per disbursement (`DS-NNNNNN`), by cheque, ACH or electronic transfer, REGISTRADO or ANULADO, with
--     the posted EG (`entry_id`), the bank account, the reference, the receivable account the EG debits and the order's frozen payee
--     fingerprint (the account number itself is never copied here);
--   * `balance`, `interest_due`, `arrears` and `payments_applied` on `association_loan`: the standing S5's payments will keep. Here only the
--     move to `VIGENTE` sets the first three (balance = the amount, no interest due, no arrears) and the void clears them; `payments_applied`
--     is S5's (the application has no privilege on it yet), so "no payment applied" is decidable now;
--   * `association_loan_guard` restated whole from `V20261219060100`: every clause stands, with `AUTORIZADO -> VIGENTE` (a live REGISTRADO
--     disbursement of this loan) and `VIGENTE -> AUTORIZADO` (its void) added; `PAGADO` is still refused (S5);
--   * the document pattern of ADR-0016 (db/CLAUDE.md): two deferred constraint triggers, on the disbursement and on `journal_entry`
--     (`WHEN document_type = 'ASSOCIATION_DISBURSEMENT'`), calling `association_disbursement_agrees`, so neither the disbursement, its entry,
--     its bank-reference claim nor its loan can change state alone. The ledger's codes (origin `ASSOCIATION`, type `EG`, document
--     `ASSOCIATION_DISBURSEMENT`, purpose `MAIN`) and the bank-reference kind came with `V20261219000000__reg_v338_codes`; this file changes
--     no journal constraint, and the EG copies no other entry's lines, so no line exemption applies.
-- The database proves what the application cannot be trusted to alone: a disbursement is written only for an AUTORIZADO loan, once live, for
-- the approved amount on the planned date (not before the signing date, not after today) to the order's frozen payee, by someone who signed
-- neither side of the release; a transfer needs a member whose bank details are verified; the member is ACTIVO; the bank account is active; and
-- the void is by another person than the recorder, only while the loan is VIGENTE with no payment applied. What it cannot know, the service
-- checks first: that the member's identity and current payee fingerprint (a SHA-256 of the bank code, the type and the number, the service's
-- function) are still the loan's (`ASO_MEMBER_CHANGED`, `ASO_PAYEE_CHANGED`), and BR-PAY-042's destination-bank check (`ASO_DESTINATION_BANK`,
-- copied into the association; promoting it to `treasury.api` is the backlog).
--
-- Lock order (the service's and the guards'; one direction, so no cycle). The disbursement: the loan `FOR NO KEY UPDATE`; the member
-- `FOR SHARE`; the bank account (`BankAccounts.markUsed`); `BankReferences.claim`; the number `DS-` (the company's advisory lock
-- `association.loan:<tenant>`, taken after those row locks; Open conflict #55); `Postings.post`; the insert, whose guard repeats the loan,
-- the member and the bank account; then the loan's update to VIGENTE. The void: the loan, the disbursement, `Postings.voidFor`,
-- `BankReferences.release` (a transfer's reference; a cheque's number stays claimed, BR-TRE-018, c-82 c), then the disbursement's and the
-- loan's updates. The loan guard takes the disbursement `FOR SHARE` after the loan; the disbursement guard takes the loan first.
--
-- Standard columns: `association_disbursement` keeps the full set. Not a counter and no `COUNTERS.md` row.
--
-- Indexes, each for a named query of UseCase-ASO.md:
--   - `association_disbursement_live_uq (tenant_id, loan_id)` among the REGISTRADO rows: BR-ASO-021's one live disbursement per loan, UC-ASO-053's
--     check and UC-ASO-043's disbursement of a loan; `association_disbursement_loan_ix (tenant_id, loan_id, created_at, id)` serves the loan's
--     history (a voided one included) and the foreign key;
--   - `association_disbursement_number_uq`: the number `DS-` (BR-NUM series, conflict #55); `association_disbursement_entry_uq`: one disbursement
--     per entry, the entry's foreign key and the journal side of the agreement;
--   - `association_disbursement_bank_ix (tenant_id, bank_account_id)` and `association_disbursement_receivable_ix (tenant_id,
--     receivable_account_id)`: the two accounts' foreign keys;
--   - `association_loan_orders_ix (tenant_id, released_at DESC, id DESC) WHERE status = 'AUTORIZADO'`: UC-ASO-052's orders, newest first, which
--     are exactly the AUTORIZADO loans (a loan with a live disbursement is VIGENTE).

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE association_loan
  ADD COLUMN balance          bigint  CONSTRAINT association_loan_balance_ck CHECK (balance >= 0),
  ADD COLUMN interest_due     bigint  CONSTRAINT association_loan_interest_due_ck CHECK (interest_due >= 0),
  ADD COLUMN arrears          bigint  CONSTRAINT association_loan_arrears_ck CHECK (arrears >= 0),
  ADD COLUMN payments_applied integer NOT NULL DEFAULT 0 CONSTRAINT association_loan_payments_applied_ck CHECK (payments_applied >= 0);

-- The standing exists from VIGENTE on and not before; a payment is applied only to a loan that is (or was) VIGENTE; the balance is part of the
-- amount lent.
ALTER TABLE association_loan
  ADD CONSTRAINT association_loan_standing_ck CHECK (
    (status IN ('VIGENTE', 'PAGADO') AND num_nonnulls(balance, interest_due, arrears) = 3 AND balance <= amount)
    OR (status NOT IN ('VIGENTE', 'PAGADO') AND num_nonnulls(balance, interest_due, arrears) = 0 AND payments_applied = 0));

CREATE INDEX association_loan_orders_ix ON association_loan (tenant_id, released_at DESC, id DESC) WHERE status = 'AUTORIZADO';

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_disbursement (
  -- Generated by the application before the entry is posted: the entry names this id as its document.
  id                     uuid        PRIMARY KEY,
  tenant_id              uuid        NOT NULL REFERENCES tenant (id),
  number                 text        NOT NULL CONSTRAINT association_disbursement_number_ck CHECK (number ~ '^DS-[0-9]{6,}$'),
  loan_id                uuid        NOT NULL,
  bank_account_id        uuid        NOT NULL,
  method                 text        NOT NULL CONSTRAINT association_disbursement_method_ck CHECK (method IN ('CHEQUE', 'ACH', 'ELECTRONICO')),
  -- The cheque's number or the transfer's reference, as typed (the registry compares its normal form, BR-PAY-016).
  reference              text        NOT NULL CONSTRAINT association_disbursement_reference_ck
                                       CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 40
                                              AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  disbursement_date      date        NOT NULL,
  -- Cents: the loan's approved amount.
  amount                 bigint      NOT NULL CONSTRAINT association_disbursement_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- The account the EG debits: the product's `LOAN_*` default, or another posting account the recorder chose (the ledger proves it posts).
  receivable_account_id  uuid        NOT NULL,
  -- The order's payee fingerprint (the loan's, frozen at the release): a hash, never the account number.
  payee_fingerprint      text        NOT NULL CONSTRAINT association_disbursement_payee_fingerprint_ck CHECK (payee_fingerprint ~ '^[0-9a-f]{64}$'),
  entry_id               uuid        NOT NULL,
  status                 text        NOT NULL CONSTRAINT association_disbursement_status_ck CHECK (status IN ('REGISTRADO', 'ANULADO')),
  void_reason            text        CONSTRAINT association_disbursement_void_reason_ck
                                       CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                              AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at              timestamptz,
  voided_by              uuid,
  created_at             timestamptz NOT NULL DEFAULT now(),
  created_by             uuid        NOT NULL,
  updated_at             timestamptz NOT NULL DEFAULT now(),
  updated_by             uuid,
  version                bigint      NOT NULL DEFAULT 1,
  CONSTRAINT association_disbursement_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADO' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  -- BR-APR-007: whoever recorded a disbursement cannot void it, the owner role and the administrator included.
  CONSTRAINT association_disbursement_void_author_ck CHECK (voided_by IS NULL OR voided_by <> created_by),
  CONSTRAINT association_disbursement_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT association_disbursement_loan_fk FOREIGN KEY (tenant_id, loan_id) REFERENCES association_loan (tenant_id, id),
  CONSTRAINT association_disbursement_bank_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT association_disbursement_receivable_fk FOREIGN KEY (tenant_id, receivable_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT association_disbursement_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);
CREATE UNIQUE INDEX association_disbursement_live_uq ON association_disbursement (tenant_id, loan_id) WHERE status = 'REGISTRADO';
CREATE INDEX association_disbursement_loan_ix ON association_disbursement (tenant_id, loan_id, created_at, id);
CREATE UNIQUE INDEX association_disbursement_number_uq ON association_disbursement (tenant_id, number);
CREATE UNIQUE INDEX association_disbursement_entry_uq ON association_disbursement (tenant_id, entry_id);
CREATE INDEX association_disbursement_bank_ix ON association_disbursement (tenant_id, bank_account_id);
CREATE INDEX association_disbursement_receivable_ix ON association_disbursement (tenant_id, receivable_account_id);

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The disbursement's own guard (BR-ASO-021). The loan first, in the lock every decision of the loan holds, so a disbursement, a void and any
-- other move of the loan take turns (db/CLAUDE.md, "A guard that must see an in-flight child insert").
CREATE FUNCTION association_disbursement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  l      public.association_loan%ROWTYPE;
  m      record;
  b      record;
  -- The day, in Guatemala, of the change (the application's clock, db/CLAUDE.md).
  today  date;
  kept   constant text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
BEGIN
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = NEW.tenant_id AND id = NEW.loan_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'association_disbursement %: its loan does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    today := (NEW.created_at AT TIME ZONE 'America/Guatemala')::date;
    IF NEW.status <> 'REGISTRADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'association_disbursement %: inserted REGISTRADO at version 1 (BR-ASO-021)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF l.status IS DISTINCT FROM 'AUTORIZADO' THEN
      RAISE EXCEPTION 'association_disbursement %: a disbursement is written for an AUTORIZADO loan (BR-ASO-021)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.association_disbursement WHERE tenant_id = NEW.tenant_id AND loan_id = NEW.loan_id AND status = 'REGISTRADO') THEN
      RAISE EXCEPTION 'association_disbursement %: the loan has a live disbursement already (BR-ASO-021)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- The approved amount, on the planned date, to the order's frozen payee; the date is not before the signing date nor after today.
    IF NEW.amount <> l.amount OR NEW.disbursement_date IS DISTINCT FROM l.disbursement_date
       OR NEW.payee_fingerprint IS DISTINCT FROM l.payee_fingerprint THEN
      RAISE EXCEPTION 'association_disbursement %: the approved amount, on the planned date, to the order''s payee (BR-ASO-021)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF l.signed_on IS NULL OR NEW.disbursement_date < l.signed_on OR NEW.disbursement_date > today THEN
      RAISE EXCEPTION 'association_disbursement %: the date is not before the pagaré''s signing date nor after today (BR-ASO-021)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- The member next (the loan, the member, the bank account), still ACTIVO; a transfer goes to verified bank details.
    SELECT status, bank_code, bank_verified_by INTO m FROM public.association_member
     WHERE tenant_id = NEW.tenant_id AND id = l.member_id FOR SHARE;
    IF m.status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'association_disbursement %: the member is not ACTIVO (BR-ASO-003, BR-ASO-021)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.method IN ('ACH', 'ELECTRONICO') AND (m.bank_code IS NULL OR m.bank_verified_by IS NULL) THEN
      RAISE EXCEPTION 'association_disbursement %: a transfer goes to verified bank details (BR-ASO-004, BR-ASO-021)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT active, ledger_account_id INTO b FROM public.bank_account WHERE tenant_id = NEW.tenant_id AND id = NEW.bank_account_id FOR SHARE;
    IF b.active IS DISTINCT FROM true OR NEW.receivable_account_id = b.ledger_account_id THEN
      RAISE EXCEPTION 'association_disbursement %: paid from an active bank account to another account than its own (BR-TRE-008, BR-ASO-021)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- The recorder is neither of the release's two signers, whatever profile they hold (BR-ASO-021, BR-APR-007).
    IF EXISTS (SELECT 1 FROM public.association_release_signature
                WHERE tenant_id = NEW.tenant_id AND loan_id = NEW.loan_id AND signer = NEW.created_by) THEN
      RAISE EXCEPTION 'association_disbursement %: whoever signed the release does not record the disbursement (BR-ASO-021)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- An update: the void and nothing else.
  IF (to_jsonb(NEW) - kept) IS DISTINCT FROM (to_jsonb(OLD) - kept) THEN
    RAISE EXCEPTION 'association_disbursement %: only the void changes a disbursement (BR-ASO-021)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'association_disbursement %: every change raises the version by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'REGISTRADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'association_disbursement %: its only change is the void, REGISTRADO to ANULADO (BR-ASO-021)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded a disbursement cannot void it, the owner role and the administrator included.
  IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by OR NEW.voided_by IS DISTINCT FROM NEW.updated_by THEN
    RAISE EXCEPTION 'association_disbursement %: whoever recorded a disbursement cannot void it, and the voider is the person who updates (BR-APR-007)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- Only while the loan stands VIGENTE with no payment applied (the loan goes back to AUTORIZADO in the same transaction).
  IF l.status IS DISTINCT FROM 'VIGENTE' OR l.payments_applied <> 0 THEN
    RAISE EXCEPTION 'association_disbursement %: voided while its loan is VIGENTE and no payment is applied (BR-ASO-021)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_disbursement_guard_tg BEFORE INSERT OR UPDATE ON association_disbursement
  FOR EACH ROW EXECUTE FUNCTION association_disbursement_guard();
CREATE TRIGGER association_disbursement_no_delete_tg BEFORE DELETE ON association_disbursement FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER association_disbursement_no_truncate_tg BEFORE TRUNCATE ON association_disbursement FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The disbursement, its entry, its bank-reference claim and its loan, in agreement at commit (BR-ASO-021, BR-JRN-014, BR-TRE-018).
CREATE FUNCTION association_disbursement_agrees(p_tenant uuid, p_disbursement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  d      record;
  l      record;
  bank   uuid;
  s      record;
BEGIN
  SELECT * INTO d FROM public.association_disbursement WHERE tenant_id = p_tenant AND id = p_disbursement;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'association_disbursement %: an entry of a disbursement needs its row (BR-JRN-014)', p_disbursement
      USING ERRCODE = 'check_violation';
  END IF;
  -- The entry: its own EG, dated the disbursement's date, of the amount, referencing the disbursement's number, posted while the
  -- disbursement stands and voided once annulled.
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = d.tenant_id AND e.id = d.entry_id AND e.origin = 'ASSOCIATION' AND e.type = 'EG'
          AND e.document_type = 'ASSOCIATION_DISBURSEMENT' AND e.document_id = d.id AND e.document_purpose = 'MAIN'
          AND e.document_date = d.disbursement_date AND e.reference = d.number AND e.total = d.amount AND e.partner_id IS NULL
          AND e.status = CASE d.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'association_disbursement %: its entry must be its own EG, dated the disbursement''s date, of the amount, posted while the disbursement stands and voided once annulled (BR-ASO-021, BR-JRN-014)',
      d.number USING ERRCODE = 'check_violation';
  END IF;
  -- Its lines: one debit on the receivable account and one credit on the bank account's ledger account, each for the amount.
  SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = d.tenant_id AND id = d.bank_account_id;
  SELECT count(*) AS n,
         count(*) FILTER (WHERE debit = d.amount AND credit = 0 AND account_id = d.receivable_account_id) AS debit_lines,
         count(*) FILTER (WHERE credit = d.amount AND debit = 0 AND account_id = bank AND branch_id IS NULL AND cost_center_id IS NULL
                           AND business_line_id IS NULL AND project_id IS NULL) AS credit_lines
    INTO s FROM public.journal_entry_line WHERE tenant_id = d.tenant_id AND entry_id = d.entry_id;
  IF s.n <> 2 OR s.debit_lines <> 1 OR s.credit_lines <> 1 THEN
    RAISE EXCEPTION 'association_disbursement %: its entry is one debit on the receivable account and one credit on the bank account''s ledger account, each the amount (BR-ASO-021)',
      d.number USING ERRCODE = 'check_violation';
  END IF;
  -- Its reference is claimed while it stands (a voided transfer's is released, a voided cheque's number stays: BR-TRE-018, c-82 c).
  IF d.status = 'REGISTRADO' AND NOT EXISTS (
       SELECT 1 FROM public.bank_reference r
        WHERE r.tenant_id = d.tenant_id AND r.document_type = 'ASSOCIATION_DISBURSEMENT' AND r.document_id = d.id
          AND r.bank_account_id = d.bank_account_id AND r.voucher_kind = d.method AND r.released_at IS NULL) THEN
    RAISE EXCEPTION 'association_disbursement %: a live disbursement holds its bank reference as its method''s kind (BR-TRE-018)', d.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Its loan: VIGENTE (or later) while a live disbursement stands; never VIGENTE with none.
  SELECT status INTO l FROM public.association_loan WHERE tenant_id = d.tenant_id AND id = d.loan_id;
  IF (d.status = 'REGISTRADO' AND l.status NOT IN ('VIGENTE', 'PAGADO'))
     OR (d.status = 'ANULADO' AND l.status = 'VIGENTE' AND NOT EXISTS (
           SELECT 1 FROM public.association_disbursement x WHERE x.tenant_id = d.tenant_id AND x.loan_id = d.loan_id AND x.status = 'REGISTRADO')) THEN
    RAISE EXCEPTION 'association_disbursement %: its loan is VIGENTE exactly while a live disbursement stands (BR-ASO-021)', d.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION association_disbursement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.association_disbursement_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER association_disbursement_check_tg
  AFTER INSERT OR UPDATE ON association_disbursement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION association_disbursement_check();

-- The journal's side: an entry naming a disbursement is that disbursement's entry, and agrees with it whenever it is inserted or changes state.
CREATE FUNCTION journal_entry_association_disbursement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.association_disbursement d
                  WHERE d.tenant_id = NEW.tenant_id AND d.id = NEW.document_id AND d.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a loan disbursement is that disbursement''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.association_disbursement_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER journal_entry_association_disbursement_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'ASSOCIATION_DISBURSEMENT') EXECUTE FUNCTION journal_entry_association_disbursement_check();

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION association_disbursement_agrees(uuid, uuid) TO bba_app;

-- 5 ---------------------------------------------------------------------------------------------------------------
-- `association_loan_guard`, restated whole from `V20261219060100__aso_release` (the newest text; diffed 2026-12-20). Every clause stands; what
-- stage 3 adds: the standing columns in the quote's "no column" test, `AUTORIZADO` and `VIGENTE` as statuses that may change, and the two
-- moves `AUTORIZADO -> VIGENTE` and `VIGENTE -> AUTORIZADO`.
CREATE OR REPLACE FUNCTION association_loan_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m       public.association_member%ROWTYPE;
  r       record;
  planned record;
  sg      record;
  disb    record;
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
                    NEW.released_at,
                    NEW.balance, NEW.interest_due, NEW.arrears) <> 0 OR NEW.payments_applied <> 0 THEN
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

  -- An update. Only the moves below exist; a terminal status, and PAGADO of the final design (S5), does not change here.
  IF OLD.status NOT IN ('COTIZACION', 'EN_APROBACION', 'APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE') THEN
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

  ELSIF OLD.status = 'AUTORIZADO' AND NEW.status = 'VIGENTE' THEN
    -- Stage 3: the disbursement is recorded (BR-ASO-021). The loan opens at its approved amount, owing no interest and in no arrears; the
    -- application's own `balance`, `interest_due` and `arrears` are S5's to keep afterwards.
    own := own || ARRAY['status', 'balance', 'interest_due', 'arrears'];
    SELECT amount, payee_fingerprint, created_by, disbursement_date INTO disb FROM public.association_disbursement
     WHERE tenant_id = NEW.tenant_id AND loan_id = OLD.id AND status = 'REGISTRADO' FOR SHARE;
    IF NOT FOUND OR disb.amount IS DISTINCT FROM OLD.amount OR disb.payee_fingerprint IS DISTINCT FROM OLD.payee_fingerprint
       OR disb.disbursement_date IS DISTINCT FROM OLD.disbursement_date OR disb.created_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: VIGENTE follows a live REGISTRADO disbursement of the approved amount, on the planned date, to the frozen payee, recorded by the person who updates (BR-ASO-021)',
        OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.balance IS DISTINCT FROM OLD.amount OR NEW.interest_due IS DISTINCT FROM 0 OR NEW.arrears IS DISTINCT FROM 0 THEN
      RAISE EXCEPTION 'association_loan %: a loan opens with its balance the approved amount and no interest due nor arrears (BR-ASO-021)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'VIGENTE' AND NEW.status = 'AUTORIZADO' THEN
    -- Stage 3: the void of the disbursement sends the loan back to its order (BR-ASO-021): only while no payment is applied, the disbursement
    -- voided by the person who updates, and the standing cleared.
    own := own || ARRAY['status', 'balance', 'interest_due', 'arrears'];
    IF OLD.payments_applied <> 0 THEN
      RAISE EXCEPTION 'association_loan %: a loan with a payment applied is not sent back to AUTORIZADO (BR-ASO-021)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.balance IS NOT NULL OR NEW.interest_due IS NOT NULL OR NEW.arrears IS NOT NULL THEN
      RAISE EXCEPTION 'association_loan %: AUTORIZADO has no balance, interest due nor arrears (BR-ASO-021)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.association_disbursement WHERE tenant_id = NEW.tenant_id AND loan_id = OLD.id AND status = 'REGISTRADO')
       OR (SELECT d.voided_by FROM public.association_disbursement d
            WHERE d.tenant_id = NEW.tenant_id AND d.loan_id = OLD.id AND d.status = 'ANULADO'
            ORDER BY d.voided_at DESC, d.id DESC LIMIT 1) IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: back to AUTORIZADO only once its disbursement is voided, by the person who updates, and no live one stands (BR-ASO-021)',
        OLD.folio USING ERRCODE = 'check_violation';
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

-- 6 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE association_disbursement ENABLE ROW LEVEL SECURITY;
ALTER TABLE association_disbursement FORCE ROW LEVEL SECURITY;
CREATE POLICY association_disbursement_isolation ON association_disbursement
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-ASO-053 inserts the disbursement and moves the loan to VIGENTE (the standing's first three columns); UC-ASO-054 voids it and sends the
-- loan back. Nothing deletes. `payments_applied` is S5's: no privilege on it yet.
GRANT SELECT ON association_disbursement TO bba_app;
GRANT INSERT (id, tenant_id, number, loan_id, bank_account_id, method, reference, disbursement_date, amount, receivable_account_id,
              payee_fingerprint, entry_id, status, created_at, created_by, updated_at, updated_by)
  ON association_disbursement TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON association_disbursement TO bba_app;
GRANT UPDATE (balance, interest_due, arrears) ON association_loan TO bba_app;
