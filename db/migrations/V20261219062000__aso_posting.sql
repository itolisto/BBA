-- T-ASOC S6, stage 1: the association's subledger movements post to the ledger (ADR-0030, ADR-0016; UC-ASO-080, UC-ASO-081, UC-ASO-082;
-- BR-ASO-029, BR-JRN-014, BR-APR-007; owner module `association`). Three tables already carried a nullable, unconstrained `entry_id`
-- (S2: `association_saving`; S5: `association_loan_payment` and `association_lot`); this migration finishes them:
--   * `posted_by` and `posted_at` on each, and a CHECK that the three posting columns are all null or all set (an unposted record has none,
--     a posted one has its entry, its poster and the time);
--   * the foreign key `(tenant_id, entry_id) -> journal_entry` and a unique index per table (an entry belongs to one record; the NULLs of
--     the unposted do not collide), the partial indexes the queue (UC-ASO-080) and the close check read, and the application's UPDATE
--     privilege on the three columns (S2 and S5 gave none);
--   * the three guards restated WHOLE from their newest text (`V20261219061000__aso_collections`; no later migration restates them): the
--     entry is set once (NULL -> value, with its poster and time together, the poster being the person who updates) and cleared whole only
--     through the void (the ledger has voided that entry first, and the person who clears it is not the poster: fail closed, a NULL poster or
--     voider is refused); an APPLIED lot changes only by those two moves; a lot's own payment (`LOTE`) is never posted alone;
--   * the document pattern of ADR-0016 (db/CLAUDE.md), state-based: `association_posting_agrees` proves a record and its entry, called by a
--     deferred constraint trigger on each of the three tables and one on `journal_entry` (`WHEN document_type` is one of the three), so
--     neither a record, its entry, nor its capital lines can move alone. Unlike the disbursement's, it does not require the entry to name
--     the record back: a void clears `entry_id`, so a voided entry names a record that no longer names it, and a repost adds a second entry
--     for the same document. It requires instead: with `entry_id` set, that entry is the one POSTED entry of the document (origin
--     `ASSOCIATION`, type `DI`, purpose `MAIN`, the record's date, the reference `AS-<number>`, the record's total, balanced) and a payment's
--     or lot's CAPITAL lines credit exactly each loan's stored receivable account (the live disbursement's); with it NULL (or the record
--     void), no POSTED entry names the document.
-- The ledger's codes (origin `ASSOCIATION`, type `DI`, documents `ASSOCIATION_SAVING`, `ASSOCIATION_PAYMENT`, `ASSOCIATION_LOT`, purpose `MAIN`)
-- came with `V20261219000000__reg_v338_codes`; this file changes no journal constraint. The EXISTING restatements of the three guards stand
-- clause by clause: only the posting's moves and the posting columns' insert test are added.
-- A movement's date: a saving's `saving_date`, a payment's `paid_on`, a lot's applied return's `payroll_entry_date` (it can fall in a later
-- month than the lot's `month`); its total: the saving's parts (absolute values: a withdrawal's are negative), the payment's `amount`, the
-- applied return's `actual_total` (a zero lot posts nothing: the ledger refuses a zero entry).
-- Lock order (the same as the application's): a saving: the member, the saving; a payment: the loan, the payment; a lot: the lot; then the
-- ledger's own locks, then the record's update. The guards read `journal_entry` unlocked.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE association_saving ADD COLUMN posted_by uuid, ADD COLUMN posted_at timestamptz;
ALTER TABLE association_loan_payment ADD COLUMN posted_by uuid, ADD COLUMN posted_at timestamptz;
ALTER TABLE association_lot ADD COLUMN posted_by uuid, ADD COLUMN posted_at timestamptz;

ALTER TABLE association_saving
  ADD CONSTRAINT association_saving_posting_ck CHECK (num_nonnulls(entry_id, posted_by, posted_at) IN (0, 3) AND (entry_id IS NULL OR status = 'REGISTRADO')),
  ADD CONSTRAINT association_saving_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id);
ALTER TABLE association_loan_payment
  ADD CONSTRAINT association_payment_posting_ck CHECK (num_nonnulls(entry_id, posted_by, posted_at) IN (0, 3)
                                                       AND (entry_id IS NULL OR (status = 'REGISTRADO' AND kind <> 'LOTE'))),
  ADD CONSTRAINT association_payment_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id);
ALTER TABLE association_lot
  ADD CONSTRAINT association_lot_posting_ck CHECK (num_nonnulls(entry_id, posted_by, posted_at) IN (0, 3)
                                                      AND (entry_id IS NULL OR status = 'APLICADO')),
  ADD CONSTRAINT association_lot_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id);

-- An entry belongs to one record (a void clears the column, so a voided entry is named by none).
CREATE UNIQUE INDEX association_saving_entry_uq ON association_saving (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
CREATE UNIQUE INDEX association_payment_entry_uq ON association_loan_payment (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
CREATE UNIQUE INDEX association_lot_entry_uq ON association_lot (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
-- UC-ASO-080's queue (`state=UNPOSTED`, by date) and the close check's count (UC-PER, `ASO_MOVEMENTS_UNPOSTED`): the live unposted movements by
-- date; a lot's date is its return's, so the lots (a dozen a year) are read by status. `state=POSTED` reads the posted ones by date.
CREATE INDEX association_saving_unposted_ix ON association_saving (tenant_id, saving_date, id) WHERE status = 'REGISTRADO' AND entry_id IS NULL;
CREATE INDEX association_saving_posted_ix ON association_saving (tenant_id, saving_date, id) WHERE entry_id IS NOT NULL;
CREATE INDEX association_payment_unposted_ix ON association_loan_payment (tenant_id, paid_on, id)
  WHERE status = 'REGISTRADO' AND kind <> 'LOTE' AND entry_id IS NULL;
CREATE INDEX association_payment_posted_ix ON association_loan_payment (tenant_id, paid_on, id) WHERE entry_id IS NOT NULL;
CREATE INDEX association_lot_unposted_ix ON association_lot (tenant_id, id) WHERE status = 'APLICADO' AND entry_id IS NULL;

-- 2 ---------------------------------------------------------------------------------------------------------------
-- The three guards, restated whole from `V20261219061000__aso_collections` (the newest text of each: `grep -l "FUNCTION association_..._guard"`,
-- diffed 2026-12-20; no later migration restates them).
-- A record's date is definitely within the member's affiliation to today; its voider is named, is the person who updates and is definitely
-- not whoever recorded it (BR-APR-007).

CREATE OR REPLACE FUNCTION association_saving_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  member public.association_member%ROWTYPE;
  -- The application's day: created_at is stamped from its Clock (db/CLAUDE.md, "Times the application decides on"), never SQL now().
  today date := (NEW.created_at AT TIME ZONE 'America/Guatemala')::date;
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- The member's row first, as the application does: a record and a change of the member's status take turns.
    SELECT * INTO member FROM public.association_member WHERE tenant_id = NEW.tenant_id AND id = NEW.member_id FOR NO KEY UPDATE;
    IF member.status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'association_saving: the member of % is not ACTIVO', NEW.saving_number USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.saving_date >= member.affiliated_on AND NEW.saving_date <= today) IS NOT TRUE THEN
      RAISE EXCEPTION 'association_saving %: the date is outside the member''s affiliation to today', NEW.saving_number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'REGISTRADO' OR num_nonnulls(NEW.entry_id, NEW.posted_by, NEW.posted_at) <> 0 THEN
      RAISE EXCEPTION 'association_saving %: a record is written REGISTRADO and unposted', NEW.saving_number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- An update: only the void and the posting's two moves (S6) change a record.
  IF (NEW.id, NEW.tenant_id, NEW.saving_number, NEW.member_id, NEW.kind, NEW.channel, NEW.saving_date, NEW.month, NEW.reference,
      NEW.ordinary, NEW.extraordinary, NEW.employer, NEW.salary, NEW.flagged, NEW.reason, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.saving_number, OLD.member_id, OLD.kind, OLD.channel, OLD.saving_date, OLD.month, OLD.reference,
      OLD.ordinary, OLD.extraordinary, OLD.employer, OLD.salary, OLD.flagged, OLD.reason, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'association_saving %: only the void changes a record', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'REGISTRADO' THEN
    RAISE EXCEPTION 'association_saving %: a void record does not change', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'association_saving %: every change raises the version by one', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
    -- The posting's two moves (UC-ASO-081, UC-ASO-082): the entry is set once with its poster and time, and cleared only by the void of that
    -- entry, by someone who is not the poster. Nothing else of the record moves with them.
    IF NEW.status IS DISTINCT FROM OLD.status
       OR (NEW.voided_by, NEW.voided_at, NEW.void_reason) IS DISTINCT FROM (OLD.voided_by, OLD.voided_at, OLD.void_reason) THEN
      RAISE EXCEPTION 'association_saving %: a posting changes nothing but its entry', OLD.saving_number USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.entry_id IS NULL THEN
      IF NEW.entry_id IS NULL OR NEW.posted_by IS NULL OR NEW.posted_at IS NULL OR NEW.updated_by IS NULL
         OR NEW.posted_by IS DISTINCT FROM NEW.updated_by THEN
        RAISE EXCEPTION 'association_saving %: the entry is set once, with the person who posts it and when', OLD.saving_number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      IF NEW.entry_id IS NOT NULL OR NEW.posted_by IS NOT NULL OR NEW.posted_at IS NOT NULL THEN
        RAISE EXCEPTION 'association_saving %: a posting is cleared whole, never replaced', OLD.saving_number USING ERRCODE = 'check_violation';
      END IF;
      -- BR-APR-007, fail closed: a NULL poster or voider is no proof of another person, so it is refused.
      IF (NEW.updated_by <> OLD.posted_by) IS NOT TRUE THEN
        RAISE EXCEPTION 'association_saving %: a posting is voided by another person than whoever posted it', OLD.saving_number
          USING ERRCODE = 'check_violation';
      END IF;
      IF NOT EXISTS (SELECT 1 FROM public.journal_entry e WHERE e.tenant_id = OLD.tenant_id AND e.id = OLD.entry_id AND e.status = 'VOIDED') THEN
        RAISE EXCEPTION 'association_saving %: the entry is cleared only once the ledger has voided it', OLD.saving_number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSIF (NEW.posted_by, NEW.posted_at) IS DISTINCT FROM (OLD.posted_by, OLD.posted_at) THEN
    RAISE EXCEPTION 'association_saving %: the poster and the time move with the entry', OLD.saving_number USING ERRCODE = 'check_violation';
  ELSIF NEW.status IS DISTINCT FROM OLD.status THEN
    IF NEW.status <> 'ANULADO' THEN
      RAISE EXCEPTION 'association_saving %: a record only turns ANULADO', OLD.saving_number USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'association_saving %: a posted record is not voided here', OLD.saving_number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.updated_by IS NULL OR NEW.voided_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_saving %: the voider is the person who updates', OLD.saving_number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever recorded it does not void it (the application refuses it first, JRN_VOID_BY_AUTHOR).
    IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'association_saving %: a record is voided by another person than whoever recorded it', OLD.saving_number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF (NEW.voided_by, NEW.voided_at, NEW.void_reason) IS DISTINCT FROM (OLD.voided_by, OLD.voided_at, OLD.void_reason) THEN
    RAISE EXCEPTION 'association_saving %: the void is written once', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION association_loan_payment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  l      public.association_loan%ROWTYPE;
  e      record;
  f      record;
  lot    public.association_lot%ROWTYPE;
  ret    public.association_lot_return%ROWTYPE;
  rw     record;
  dd     record;
  lot_row jsonb;
  ret_row jsonb;
  disb   text;
  today  date;
  moved  date;
  kept   constant text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  posted constant text[] := ARRAY['entry_id', 'posted_by', 'posted_at', 'updated_at', 'updated_by', 'version'];
BEGIN
  -- The loan first, in the lock every move of the loan holds.
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = NEW.tenant_id AND id = NEW.loan_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'association_loan_payment %: its loan does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    today := (NEW.created_at AT TIME ZONE 'America/Guatemala')::date;
    IF NEW.status IS DISTINCT FROM 'REGISTRADO' OR NEW.version IS DISTINCT FROM 1
       OR num_nonnulls(NEW.entry_id, NEW.posted_by, NEW.posted_at) <> 0 THEN
      RAISE EXCEPTION 'association_loan_payment %: inserted REGISTRADO at version 1, unposted (BR-ASO-022)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF l.status IS DISTINCT FROM 'VIGENTE' THEN
      RAISE EXCEPTION 'association_loan_payment %: a payment is applied to a VIGENTE loan (BR-ASO-022)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO e FROM public.association_loan_expected_standing(NEW.tenant_id, NEW.loan_id);
    IF NEW.seq IS DISTINCT FROM (SELECT coalesce(max(p.seq), 0) + 1 FROM public.association_loan_payment p WHERE p.tenant_id = NEW.tenant_id AND p.loan_id = NEW.loan_id)
       OR NEW.balance_before IS DISTINCT FROM e.bal OR NEW.interest_due_before IS DISTINCT FROM e.int_due OR NEW.arrears_before IS DISTINCT FROM e.arr
       OR NEW.taken_before IS DISTINCT FROM e.taken THEN
      RAISE EXCEPTION 'association_loan_payment %: it follows the loan''s last live payment, from the standing that payment left (BR-ASO-023)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-ASO-022: the date is not before the loan's last movement, and not after today.
    SELECT greatest(l.disbursement_date, max(p.paid_on)) INTO moved FROM public.association_loan_payment p
     WHERE p.tenant_id = NEW.tenant_id AND p.loan_id = NEW.loan_id AND p.status = 'REGISTRADO';
    IF (NEW.paid_on >= coalesce(moved, l.disbursement_date) AND NEW.paid_on <= today) IS NOT TRUE THEN
      RAISE EXCEPTION 'association_loan_payment %: dated from the loan''s last movement to today (BR-ASO-022)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT d.reference INTO disb FROM public.association_disbursement d WHERE d.tenant_id = NEW.tenant_id AND d.loan_id = NEW.loan_id AND d.status = 'REGISTRADO';
    IF lower(regexp_replace(NEW.reference, '[[:space:]]+', ' ', 'g')) = lower(regexp_replace(coalesce(disb, ''), '[[:space:]]+', ' ', 'g')) THEN
      RAISE EXCEPTION 'association_loan_payment %: the reference is not the loan''s disbursement reference (BR-ASO-025)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;

    IF NEW.kind IS DISTINCT FROM 'LOTE' THEN
      -- A loan in an open lot, or with an open exception on its next instalment, takes payments from the lot only (BR-ASO-022).
      IF public.association_lot_holds(NEW.tenant_id, NEW.loan_id) THEN
        RAISE EXCEPTION 'association_loan_payment %: the loan is in an open lot (BR-ASO-022)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM public.association_instalment_exception x
                  WHERE x.tenant_id = NEW.tenant_id AND x.loan_id = NEW.loan_id AND x.instalment = NEW.taken_before + 1
                    AND x.status IN ('PENDIENTE', 'AUTORIZADA')) THEN
        RAISE EXCEPTION 'association_loan_payment %: the loan''s next instalment has an open exception (BR-ASO-022)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
    END IF;

    IF NEW.kind IN ('CUOTA', 'LOTE') THEN
      -- The instalment taken is the next one, as the live plan has it.
      SELECT * INTO f FROM public.association_plan_row(NEW.tenant_id, NEW.loan_id, NEW.taken_before + 1);
      IF NOT FOUND OR NEW.instalment IS DISTINCT FROM NEW.taken_before + 1 OR f.int_amt IS DISTINCT FROM NEW.taken_interest
         OR f.cap_amt IS DISTINCT FROM NEW.taken_capital THEN
        RAISE EXCEPTION 'association_loan_payment %: it takes the loan''s next instalment, as the live plan has it (BR-ASO-023)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.kind = 'RECUPERACION' THEN
      IF NEW.arrears_before IS NOT DISTINCT FROM 0 THEN
        RAISE EXCEPTION 'association_loan_payment %: a recovery needs arrears (BR-ASO-022)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      -- An extra payment: at most the balance, and the whole balance only with no interest due (BR-ASO-022).
      IF (NEW.amount <= NEW.balance_before AND NOT (NEW.amount = NEW.balance_before AND NEW.interest_due_before > 0)) IS NOT TRUE THEN
        RAISE EXCEPTION 'association_loan_payment %: an extra payment is less than the balance while interest is due, never more (BR-ASO-022)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    PERFORM public.association_payment_split_check(NEW);

    IF NEW.kind = 'LOTE' THEN
      -- One row of the applied lot: the lot's own frozen row and the applied return's deduction (the lot is read, never locked here: the
      -- application holds it already).
      SELECT * INTO lot FROM public.association_lot WHERE tenant_id = NEW.tenant_id AND id = NEW.lot_id;
      IF NOT FOUND OR lot.status IS DISTINCT FROM 'APLICADO' OR NEW.created_by IS DISTINCT FROM lot.applied_by
         OR (to_char(NEW.paid_on, 'YYYY-MM') >= lot.month) IS NOT TRUE THEN
        RAISE EXCEPTION 'association_loan_payment %: a lot''s payment is written by whoever applied the lot, once it is APLICADO, dated in its month or later (BR-ASO-026)',
          NEW.number USING ERRCODE = 'check_violation';
      END IF;
      -- S6: a posted lot's entry was proved against the payments it had, so a payment is not added once the lot is posted.
      IF lot.entry_id IS NOT NULL THEN
        RAISE EXCEPTION 'association_loan_payment %: the lot is posted already (BR-ASO-029)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
      SELECT * INTO ret FROM public.association_lot_return WHERE tenant_id = NEW.tenant_id AND id = lot.applied_return_id;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'association_loan_payment %: the applied lot has no applied return (BR-ASO-026)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
      -- A path that matches nothing is NULL, and jsonb_to_record(NULL) still gives one all-NULL row (NOT FOUND is then false): test the match first.
      lot_row := jsonb_path_query_first(lot.rows, '$[*] ? (@.loanId == $id)', jsonb_build_object('id', NEW.loan_id::text));
      IF lot_row IS NULL THEN
        RAISE EXCEPTION 'association_loan_payment %: the loan is not in the lot''s rows (BR-ASO-026)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
      SELECT t.* INTO rw FROM jsonb_to_record(lot_row)
             AS t("loanId" uuid, instalment integer, planned bigint, expected bigint, "exceptionId" uuid);
      IF rw."loanId" IS DISTINCT FROM NEW.loan_id OR NEW.instalment IS DISTINCT FROM rw.instalment OR NEW.planned IS DISTINCT FROM rw.planned
         OR NEW.requested IS DISTINCT FROM rw.expected OR NEW.exception_id IS DISTINCT FROM rw."exceptionId" THEN
        RAISE EXCEPTION 'association_loan_payment %: it is the lot''s row of this loan: the instalment, the planned amount, the amount asked and the exception (BR-ASO-026)',
          NEW.number USING ERRCODE = 'check_violation';
      END IF;
      ret_row := jsonb_path_query_first(ret.deductions, '$[*] ? (@.loanId == $id)', jsonb_build_object('id', NEW.loan_id::text));
      IF ret_row IS NULL THEN
        RAISE EXCEPTION 'association_loan_payment %: the loan is not in the applied return''s deductions (BR-ASO-025, BR-ASO-026)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
      SELECT d.* INTO dd FROM jsonb_to_record(ret_row) AS d("loanId" uuid, deducted bigint, reason text);
      IF dd."loanId" IS DISTINCT FROM NEW.loan_id OR NEW.amount IS DISTINCT FROM dd.deducted OR NEW.reason IS DISTINCT FROM dd.reason
         OR NEW.paid_on IS DISTINCT FROM ret.payroll_entry_date OR NEW.reference IS DISTINCT FROM ret.payroll_entry_reference THEN
        RAISE EXCEPTION 'association_loan_payment %: it is what the applied return says: the deduction, its reason, the payroll entry''s date and reference (BR-ASO-025, BR-ASO-026)',
          NEW.number USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  -- An update: the posting's two moves of a manual payment (S6), or the void; nothing else.
  IF NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
    -- The loan's state, its place in the sequence and an open lot do not matter here: a payment is posted whenever it stands, last or not.
    IF (to_jsonb(NEW) - posted) IS DISTINCT FROM (to_jsonb(OLD) - posted) THEN
      RAISE EXCEPTION 'association_loan_payment %: a posting changes nothing but its entry (UC-ASO-081)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version IS DISTINCT FROM OLD.version + 1 OR OLD.status IS DISTINCT FROM 'REGISTRADO' OR NEW.updated_by IS NULL THEN
      RAISE EXCEPTION 'association_loan_payment %: a live payment is posted, one version higher, by the person who updates', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.kind IS NOT DISTINCT FROM 'LOTE' THEN
      RAISE EXCEPTION 'association_loan_payment %: a lot''s payment is posted with its lot, never alone (BR-ASO-029)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.entry_id IS NULL THEN
      IF NEW.entry_id IS NULL OR NEW.posted_by IS NULL OR NEW.posted_at IS NULL OR NEW.posted_by IS DISTINCT FROM NEW.updated_by THEN
        RAISE EXCEPTION 'association_loan_payment %: the entry is set once, with the person who posts it and when', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      IF NEW.entry_id IS NOT NULL OR NEW.posted_by IS NOT NULL OR NEW.posted_at IS NOT NULL THEN
        RAISE EXCEPTION 'association_loan_payment %: a posting is cleared whole, never replaced', OLD.number USING ERRCODE = 'check_violation';
      END IF;
      -- BR-APR-007, fail closed: a NULL poster or voider is no proof of another person, so it is refused.
      IF (NEW.updated_by <> OLD.posted_by) IS NOT TRUE THEN
        RAISE EXCEPTION 'association_loan_payment %: a posting is voided by another person than whoever posted it', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
      IF NOT EXISTS (SELECT 1 FROM public.journal_entry je WHERE je.tenant_id = OLD.tenant_id AND je.id = OLD.entry_id AND je.status = 'VOIDED') THEN
        RAISE EXCEPTION 'association_loan_payment %: the entry is cleared only once the ledger has voided it', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - kept) IS DISTINCT FROM (to_jsonb(OLD) - kept) THEN
    RAISE EXCEPTION 'association_loan_payment %: only the void changes a payment (BR-ASO-023)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version IS DISTINCT FROM OLD.version + 1 OR OLD.status IS DISTINCT FROM 'REGISTRADO' OR NEW.status IS DISTINCT FROM 'ANULADO' THEN
    RAISE EXCEPTION 'association_loan_payment %: its only change is the void, REGISTRADO to ANULADO, one version higher (BR-ASO-023)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded a payment cannot void it, the owner role and the administrator included.
  IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by OR NEW.voided_by IS DISTINCT FROM NEW.updated_by THEN
    RAISE EXCEPTION 'association_loan_payment %: whoever recorded a payment cannot void it, and the voider is the person who updates (BR-APR-007)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Only a manual payment, unposted, its loan's last live one, while the loan is VIGENTE (a payment that settled it is final).
  IF OLD.kind IS NOT DISTINCT FROM 'LOTE' OR OLD.entry_id IS NOT NULL THEN
    RAISE EXCEPTION 'association_loan_payment %: a lot''s payment, or a posted one, is not voided (BR-ASO-023)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF l.status IS DISTINCT FROM 'VIGENTE' THEN
    RAISE EXCEPTION 'association_loan_payment %: a payment of a loan that is not VIGENTE is not voided (BR-ASO-023)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.association_loan_payment p WHERE p.tenant_id = OLD.tenant_id AND p.loan_id = OLD.loan_id
                AND p.status = 'REGISTRADO' AND p.seq > OLD.seq) THEN
    RAISE EXCEPTION 'association_loan_payment %: only the loan''s last live payment is voided (BR-ASO-023)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- An open lot holds the loan's standing as it froze it: the payment stays while it is open (BR-ASO-022).
  IF public.association_lot_holds(OLD.tenant_id, OLD.loan_id) THEN
    RAISE EXCEPTION 'association_loan_payment %: the loan is in an open lot, so its payment is not voided (BR-ASO-022)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION association_lot_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  rw      record;
  l       record;
  f       record;
  r       record;
  ret     record;
  stored  record;
  n       integer;
  own     text[] := ARRAY['updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status IS DISTINCT FROM 'EMITIDO' OR NEW.version IS DISTINCT FROM 1 THEN
      RAISE EXCEPTION 'association_lot %: a lot is written EMITIDO at version 1 (BR-ASO-024)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF num_nonnulls(NEW.sent_reference, NEW.sent_by, NEW.sent_at, NEW.cancel_round_id, NEW.cancel_reason, NEW.cancel_requested_by,
                    NEW.cancel_requested_at, NEW.cancelled_by, NEW.cancelled_at, NEW.applied_return_id, NEW.applied_sha256, NEW.applied_by,
                    NEW.applied_at, NEW.entry_id, NEW.posted_by, NEW.posted_at) <> 0 THEN
      RAISE EXCEPTION 'association_lot %: a lot is issued with no sending, cancellation, application or entry (BR-ASO-024)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- Every row is an object holding every key, and its loanId is the canonical lower-case text (the open-lot reads compare the jsonb as text).
    IF EXISTS (SELECT 1 FROM jsonb_array_elements(NEW.rows) AS e
                WHERE jsonb_typeof(e) IS DISTINCT FROM 'object'
                   OR NOT (e ?& ARRAY['loanId', 'loanNumber', 'memberCode', 'memberName', 'product', 'instalment', 'dueOn', 'planned', 'expected',
                                      'exceptionId', 'opening', 'interest', 'loanVersion'])
                   OR jsonb_typeof(e -> 'loanId') IS DISTINCT FROM 'string' OR (e ->> 'loanId') !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
                   OR jsonb_typeof(e -> 'instalment') IS DISTINCT FROM 'number' OR jsonb_typeof(e -> 'planned') IS DISTINCT FROM 'number'
                   OR jsonb_typeof(e -> 'expected') IS DISTINCT FROM 'number' OR jsonb_typeof(e -> 'opening') IS DISTINCT FROM 'number'
                   OR jsonb_typeof(e -> 'interest') IS DISTINCT FROM 'number' OR jsonb_typeof(e -> 'loanVersion') IS DISTINCT FROM 'number'
                   OR jsonb_typeof(e -> 'dueOn') IS DISTINCT FROM 'string') THEN
      RAISE EXCEPTION 'association_lot %: every row holds its loan, instalment, due date, amounts and version, the loan''s id in lower case (BR-ASO-024)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT count(*) AS n_rows, count(DISTINCT t."loanId") AS n_loans, coalesce(sum(t.expected), 0) AS total INTO f
      FROM jsonb_to_recordset(NEW.rows) AS t("loanId" uuid, instalment integer, "dueOn" date, planned bigint, expected bigint, "exceptionId" uuid,
                                              opening bigint, interest bigint, "loanVersion" bigint);
    IF f.n_rows IS DISTINCT FROM NEW.row_count OR f.n_rows IS DISTINCT FROM jsonb_array_length(NEW.rows) OR f.n_rows IS DISTINCT FROM f.n_loans
       OR f.total IS DISTINCT FROM NEW.expected_total THEN
      RAISE EXCEPTION 'association_lot %: its rows are one per loan and add up to the expected total (BR-ASO-024)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- The loans first, in id order (the service holds them FOR SHARE already): a lot and a payment of one of its loans take turns.
    PERFORM 1 FROM public.association_loan
     WHERE tenant_id = NEW.tenant_id AND id IN (SELECT t."loanId" FROM jsonb_to_recordset(NEW.rows) AS t("loanId" uuid))
     ORDER BY id FOR SHARE;
    -- BR-ASO-024: no pending exception due in the month.
    IF EXISTS (SELECT 1 FROM public.association_instalment_exception x
                WHERE x.tenant_id = NEW.tenant_id AND x.status = 'PENDIENTE' AND to_char(x.due_on, 'YYYY-MM') = NEW.month) THEN
      RAISE EXCEPTION 'association_lot %: an exception due in the month is still pending (BR-ASO-024)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    FOR rw IN SELECT t.* FROM jsonb_to_recordset(NEW.rows) AS t("loanId" uuid, instalment integer, "dueOn" date, planned bigint, expected bigint,
                                                               "exceptionId" uuid, opening bigint, interest bigint, "loanVersion" bigint)
               ORDER BY t."loanId" LOOP
      SELECT loan.status, loan.version, loan.balance, loan.instalments_taken, loan.member_id INTO l FROM public.association_loan loan
       WHERE loan.tenant_id = NEW.tenant_id AND loan.id = rw."loanId";
      IF NOT FOUND OR l.status IS DISTINCT FROM 'VIGENTE' OR l.version IS DISTINCT FROM rw."loanVersion" OR l.balance IS DISTINCT FROM rw.opening
         OR l.instalments_taken + 1 IS DISTINCT FROM rw.instalment THEN
        RAISE EXCEPTION 'association_lot %: every row is a VIGENTE loan as it stands now, taking its next instalment (BR-ASO-024)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
      SELECT * INTO f FROM public.association_plan_row(NEW.tenant_id, rw."loanId", rw.instalment);
      IF NOT FOUND OR f.due IS DISTINCT FROM rw."dueOn" OR f.pay_amt IS DISTINCT FROM rw.planned OR f.int_amt IS DISTINCT FROM rw.interest
         OR to_char(rw."dueOn", 'YYYY-MM') IS DISTINCT FROM NEW.month THEN
        RAISE EXCEPTION 'association_lot %: a row is the loan''s next instalment of the month in the live plan (BR-ASO-024)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
      IF rw."exceptionId" IS NULL THEN
        IF rw.expected IS DISTINCT FROM rw.planned OR EXISTS (SELECT 1 FROM public.association_instalment_exception x
                                                  WHERE x.tenant_id = NEW.tenant_id AND x.loan_id = rw."loanId" AND x.instalment = rw.instalment
                                                    AND x.status IN ('PENDIENTE', 'AUTORIZADA')) THEN
          RAISE EXCEPTION 'association_lot %: a row asks the planned amount unless an authorised exception lowers it (BR-ASO-024, BR-ASO-028)', NEW.number
            USING ERRCODE = 'check_violation';
        END IF;
      ELSIF NOT EXISTS (SELECT 1 FROM public.association_instalment_exception x
                         WHERE x.tenant_id = NEW.tenant_id AND x.id = rw."exceptionId" AND x.loan_id = rw."loanId" AND x.instalment = rw.instalment
                           AND x.status = 'AUTORIZADA' AND x.planned = rw.planned AND x.amount = rw.expected AND x.due_on = rw."dueOn") THEN
        RAISE EXCEPTION 'association_lot %: a row''s exception is the loan''s authorised one for that instalment and amount (BR-ASO-028)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
      SELECT m.status, m.affiliated_on INTO r FROM public.association_member m WHERE m.tenant_id = NEW.tenant_id AND m.id = l.member_id;
      IF r.status IS DISTINCT FROM 'ACTIVO' OR (r.affiliated_on <= rw."dueOn") IS NOT TRUE THEN
        RAISE EXCEPTION 'association_lot %: the member of every row is ACTIVO and affiliated by the due date (BR-ASO-003, BR-ASO-024)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM public.association_lot o
                  WHERE o.tenant_id = NEW.tenant_id AND o.id <> NEW.id AND o.status IN ('EMITIDO', 'ENVIADO')
                    AND o.rows @> jsonb_build_array(jsonb_build_object('loanId', rw."loanId"::text))) THEN
        RAISE EXCEPTION 'association_lot %: a loan is in one open lot only (BR-ASO-022, BR-ASO-024)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
    END LOOP;
    -- The lot's file is the server's own XLSX, owned by the lot (the part `lote`), attached.
    SELECT s.purpose, s.owner_id, s.status, s.part, s.content_type INTO stored FROM public.stored_file s
     WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.file_id FOR SHARE;
    IF NOT FOUND OR stored.purpose IS DISTINCT FROM 'association-lot-file' OR stored.owner_id IS DISTINCT FROM NEW.id
       OR stored.status IS DISTINCT FROM 'ATTACHED' OR stored.part IS DISTINCT FROM 'lote' THEN
      RAISE EXCEPTION 'association_lot %: the file is the lot''s own attached XLSX (BR-ASO-024)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- An update: the lot's moves. The frozen columns (the rows, the totals, the number, the file) never change.
  IF OLD.status = 'APLICADO' THEN
    -- S6: an applied lot changes only by its posting's two moves (UC-ASO-081, UC-ASO-082), by the person who updates, one version higher.
    own := own || ARRAY['entry_id', 'posted_by', 'posted_at'];
    IF NEW.version IS DISTINCT FROM OLD.version + 1 OR NEW.updated_by IS NULL
       OR (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own)
       OR NEW.entry_id IS NOT DISTINCT FROM OLD.entry_id THEN
      RAISE EXCEPTION 'association_lot %: a APLICADO lot does not change but by its posting, one version higher (BR-ASO-029)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.entry_id IS NULL THEN
      IF NEW.entry_id IS NULL OR NEW.posted_by IS NULL OR NEW.posted_at IS NULL OR NEW.posted_by IS DISTINCT FROM NEW.updated_by THEN
        RAISE EXCEPTION 'association_lot %: the entry is set once, with the person who posts it and when', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      IF NEW.entry_id IS NOT NULL OR NEW.posted_by IS NOT NULL OR NEW.posted_at IS NOT NULL THEN
        RAISE EXCEPTION 'association_lot %: a posting is cleared whole, never replaced', OLD.number USING ERRCODE = 'check_violation';
      END IF;
      -- BR-APR-007, fail closed: a NULL poster or voider is no proof of another person, so it is refused.
      IF (NEW.updated_by <> OLD.posted_by) IS NOT TRUE THEN
        RAISE EXCEPTION 'association_lot %: a posting is voided by another person than whoever posted it', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
      IF NOT EXISTS (SELECT 1 FROM public.journal_entry e WHERE e.tenant_id = OLD.tenant_id AND e.id = OLD.entry_id AND e.status = 'VOIDED') THEN
        RAISE EXCEPTION 'association_lot %: the entry is cleared only once the ledger has voided it', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status NOT IN ('EMITIDO', 'ENVIADO') THEN
    RAISE EXCEPTION 'association_lot %: a % lot does not change', OLD.number, OLD.status USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version IS DISTINCT FROM OLD.version + 1 OR NEW.updated_by IS NULL THEN
    RAISE EXCEPTION 'association_lot %: every change raises the version by one and names who makes it', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'EMITIDO' AND NEW.status = 'ENVIADO' THEN
    -- The sending, with its reference, by the person who updates; not while a cancellation waits.
    own := own || ARRAY['status', 'sent_reference', 'sent_by', 'sent_at'];
    IF OLD.cancel_round_id IS NOT NULL OR NEW.sent_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_lot %: the sending is recorded by the person who updates, and not while a cancellation waits (BR-ASO-024)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;

  ELSIF NEW.status = OLD.status AND OLD.cancel_round_id IS NULL AND NEW.cancel_round_id IS NOT NULL THEN
    -- A cancellation is requested: the lot's own OPEN `ASOC_LOT_CANCEL` round, submitted by the person who updates (BR-ASO-027).
    own := own || ARRAY['cancel_round_id', 'cancel_reason', 'cancel_requested_by', 'cancel_requested_at'];
    IF NEW.cancel_requested_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_lot %: the cancellation is requested by the person who updates (BR-ASO-027)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.cancel_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_LOT_CANCEL' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'OPEN'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.cancel_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.cancel_requested_by) THEN
      RAISE EXCEPTION 'association_lot %: a cancellation names the lot''s own OPEN ASOC_LOT_CANCEL round, submitted by the requester (BR-ASO-027)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;

  ELSIF NEW.status = OLD.status AND OLD.cancel_round_id IS NOT NULL AND NEW.cancel_round_id IS NULL THEN
    -- A rejection leaves the lot as it was: the request's columns are cleared, by someone who is not the requester (BR-APR-002).
    own := own || ARRAY['cancel_round_id', 'cancel_reason', 'cancel_requested_by', 'cancel_requested_at'];
    IF NEW.updated_by IS NOT DISTINCT FROM OLD.cancel_requested_by THEN
      RAISE EXCEPTION 'association_lot %: whoever asked for the cancellation does not reject it (BR-ASO-027, BR-APR-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = OLD.cancel_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_LOT_CANCEL' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'REJECTED'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = OLD.cancel_round_id AND kind = 'REJECT'
                         AND actor_id = NEW.updated_by) THEN
      RAISE EXCEPTION 'association_lot %: a rejection follows the round REJECTED by the person who updates (BR-ASO-027)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;

  ELSIF NEW.status = 'ANULADO' THEN
    -- The cancellation is approved: another person than the requester, the round APPROVED by them (BR-ASO-027, BR-APR-002, BR-APR-007).
    own := own || ARRAY['status', 'cancelled_by', 'cancelled_at'];
    IF OLD.cancel_round_id IS NULL OR NEW.cancelled_by IS DISTINCT FROM NEW.updated_by OR NEW.cancelled_by IS NOT DISTINCT FROM OLD.cancel_requested_by THEN
      RAISE EXCEPTION 'association_lot %: ANULADO follows a request, approved by the person who updates, who is not the requester (BR-ASO-027, BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = OLD.cancel_round_id FOR SHARE;
    IF r.subject_type IS DISTINCT FROM 'ASOC_LOT_CANCEL' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'APPROVED'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = OLD.cancel_round_id AND kind = 'APPROVE'
                         AND actor_id = NEW.cancelled_by) THEN
      RAISE EXCEPTION 'association_lot %: ANULADO names its ASOC_LOT_CANCEL round APPROVED by the approver (BR-ASO-027)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'ENVIADO' AND NEW.status = 'APLICADO' THEN
    -- The application, once: the lot's last return, clean, whose payroll entry total is what the rows sum to (BR-ASO-026). The payments follow
    -- in the same transaction and are proved at commit.
    own := own || ARRAY['status', 'applied_return_id', 'applied_sha256', 'applied_by', 'applied_at'];
    IF OLD.cancel_round_id IS NOT NULL OR NEW.applied_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_lot %: the lot is applied by the person who updates, with no cancellation waiting (BR-ASO-026)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO ret FROM public.association_lot_return
     WHERE tenant_id = NEW.tenant_id AND lot_id = OLD.id ORDER BY created_at DESC, id DESC LIMIT 1;
    IF NOT FOUND OR ret.id IS DISTINCT FROM NEW.applied_return_id OR ret.sha256 IS DISTINCT FROM NEW.applied_sha256
       OR jsonb_array_length(ret.errors) IS DISTINCT FROM 0 OR ret.actual_total IS DISTINCT FROM ret.payroll_entry_total
       OR (to_char(ret.payroll_entry_date, 'YYYY-MM') >= OLD.month) IS NOT TRUE THEN
      RAISE EXCEPTION 'association_lot %: only the last return is applied, and it is clean, of the payroll entry''s total and dated in the month or later (BR-ASO-025, BR-ASO-026)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM jsonb_to_recordset(OLD.rows) AS t("loanId" uuid, expected bigint)
                WHERE NOT EXISTS (SELECT 1 FROM jsonb_to_recordset(ret.deductions) AS d("loanId" uuid, deducted bigint, reason text)
                                   WHERE d."loanId" = t."loanId" AND d.deducted <= t.expected)) THEN
      RAISE EXCEPTION 'association_lot %: every row of the lot has its deduction, at most what was asked (BR-ASO-025)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;

  ELSE
    RAISE EXCEPTION 'association_lot %: a % lot cannot go % (BR-ASO-024)', OLD.number, OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'association_lot %: the move % -> % touches a column it may not (BR-ASO-024)', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The agreement of a record and its entry (BR-ASO-029, BR-JRN-014). Cheap when nothing is posted: one probe of the document's live-entry
-- index. It runs once per record write, at commit (db/CLAUDE.md, "A deferred agreement over a document").
CREATE FUNCTION association_posting_agrees(p_tenant uuid, p_type text, p_id uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r_entry uuid;
  r_live  boolean;
  r_date  date;
  r_ref   text;
  r_total bigint;
  r_label text;
  e       record;
  sums    record;
  cap     record;
BEGIN
  IF p_type = 'ASSOCIATION_SAVING' THEN
    SELECT s.entry_id, s.status = 'REGISTRADO', s.saving_date, 'AS-' || s.saving_number,
           abs(s.ordinary) + abs(s.extraordinary) + abs(s.employer), s.saving_number
      INTO r_entry, r_live, r_date, r_ref, r_total, r_label
      FROM public.association_saving s WHERE s.tenant_id = p_tenant AND s.id = p_id;
  ELSIF p_type = 'ASSOCIATION_PAYMENT' THEN
    SELECT p.entry_id, p.status = 'REGISTRADO' AND p.kind <> 'LOTE', p.paid_on, 'AS-' || p.number, p.amount, p.number
      INTO r_entry, r_live, r_date, r_ref, r_total, r_label
      FROM public.association_loan_payment p WHERE p.tenant_id = p_tenant AND p.id = p_id;
  ELSIF p_type = 'ASSOCIATION_LOT' THEN
    SELECT l.entry_id, l.status = 'APLICADO', ret.payroll_entry_date, 'AS-' || l.number, ret.actual_total, l.number
      INTO r_entry, r_live, r_date, r_ref, r_total, r_label
      FROM public.association_lot l
      LEFT JOIN public.association_lot_return ret ON ret.tenant_id = l.tenant_id AND ret.id = l.applied_return_id
     WHERE l.tenant_id = p_tenant AND l.id = p_id;
  ELSE
    RAISE EXCEPTION 'association_posting: % is not a document of the association''s postings', p_type USING ERRCODE = 'check_violation';
  END IF;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'association_posting: an entry of % needs its record (BR-JRN-014)', p_type USING ERRCODE = 'check_violation';
  END IF;

  -- The document's one live entry is the record's own; with none named, no live entry names the document.
  IF EXISTS (SELECT 1 FROM public.journal_entry x
              WHERE x.tenant_id = p_tenant AND x.document_type = p_type AND x.document_id = p_id AND x.status = 'POSTED'
                AND x.id IS DISTINCT FROM r_entry) THEN
    RAISE EXCEPTION 'association_posting %: a live entry of the document is the one the record names, and none when it names none (BR-ASO-029)', r_label
      USING ERRCODE = 'check_violation';
  END IF;
  IF r_entry IS NULL THEN
    RETURN;
  END IF;
  IF r_live IS NOT TRUE THEN
    RAISE EXCEPTION 'association_posting %: only a live movement is posted (BR-ASO-029)', r_label USING ERRCODE = 'check_violation';
  END IF;

  SELECT * INTO e FROM public.journal_entry WHERE tenant_id = p_tenant AND id = r_entry;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'association_posting %: its entry is not there (BR-ASO-029)', r_label USING ERRCODE = 'check_violation';
  END IF;
  IF e.status <> 'POSTED' OR e.origin <> 'ASSOCIATION' OR e.type <> 'DI' OR e.document_type IS DISTINCT FROM p_type
     OR e.document_id IS DISTINCT FROM p_id OR e.document_purpose IS DISTINCT FROM 'MAIN' OR e.document_date IS DISTINCT FROM r_date
     OR e.reference IS DISTINCT FROM r_ref OR e.total IS DISTINCT FROM r_total OR e.partner_id IS NOT NULL THEN
    RAISE EXCEPTION 'association_posting %: its entry is its own posted DI, dated the movement''s date, of the movement''s total, referenced AS-<number> (BR-ASO-029)', r_label
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(l.debit), 0) AS dr, coalesce(sum(l.credit), 0) AS cr INTO sums
    FROM public.journal_entry_line l WHERE l.tenant_id = p_tenant AND l.entry_id = r_entry;
  IF sums.dr IS DISTINCT FROM r_total OR sums.cr IS DISTINCT FROM r_total THEN
    RAISE EXCEPTION 'association_posting %: its entry balances to the movement''s total (BR-ASO-029)', r_label USING ERRCODE = 'check_violation';
  END IF;

  -- A payment's and a lot's capital is credited to each loan's stored receivable account (the live disbursement's), exactly: the poster cannot
  -- move it (BR-ASO-029; the service refuses an interest or counterpart account equal to one of them).
  IF p_type = 'ASSOCIATION_PAYMENT' THEN
    FOR cap IN SELECT d.receivable_account_id AS account, p.capital AS capital
                 FROM public.association_loan_payment p
                 LEFT JOIN public.association_disbursement d ON d.tenant_id = p.tenant_id AND d.loan_id = p.loan_id AND d.status = 'REGISTRADO'
                WHERE p.tenant_id = p_tenant AND p.id = p_id LOOP
      PERFORM public.association_posting_capital(p_tenant, r_entry, r_label, cap.account, cap.capital::bigint);
    END LOOP;
  ELSIF p_type = 'ASSOCIATION_LOT' THEN
    FOR cap IN SELECT d.receivable_account_id AS account, sum(p.capital) AS capital
                 FROM public.association_loan_payment p
                 LEFT JOIN public.association_disbursement d ON d.tenant_id = p.tenant_id AND d.loan_id = p.loan_id AND d.status = 'REGISTRADO'
                WHERE p.tenant_id = p_tenant AND p.lot_id = p_id AND p.kind = 'LOTE' AND p.status = 'REGISTRADO'
                GROUP BY d.receivable_account_id LOOP
      PERFORM public.association_posting_capital(p_tenant, r_entry, r_label, cap.account, cap.capital::bigint);
    END LOOP;
  END IF;
END
$$;

-- One receivable account's capital: its credit is exactly the capital and it has no debit in the entry; a capital of zero leaves it untouched.
CREATE FUNCTION association_posting_capital(p_tenant uuid, p_entry uuid, p_label text, p_account uuid, p_capital bigint) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
BEGIN
  IF p_capital > 0 AND p_account IS NULL THEN
    RAISE EXCEPTION 'association_posting %: a loan with capital has its live disbursement and its receivable account (BR-ASO-029)', p_label
      USING ERRCODE = 'check_violation';
  END IF;
  IF p_account IS NULL THEN
    RETURN;
  END IF;
  SELECT coalesce(sum(l.credit), 0) AS cr, coalesce(sum(l.debit), 0) AS dr INTO s
    FROM public.journal_entry_line l WHERE l.tenant_id = p_tenant AND l.entry_id = p_entry AND l.account_id = p_account;
  IF s.dr <> 0 OR s.cr <> p_capital THEN
    RAISE EXCEPTION 'association_posting %: the capital is credited to the loans'' stored receivable accounts, exactly (BR-ASO-029)', p_label
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The record's side: any change of its entry or its status is proved at commit. The document's type is the trigger's argument.
CREATE FUNCTION association_posting_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.association_posting_agrees(NEW.tenant_id, TG_ARGV[0], NEW.id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER association_saving_posting_tg AFTER UPDATE ON association_saving DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (OLD.entry_id IS DISTINCT FROM NEW.entry_id OR OLD.status IS DISTINCT FROM NEW.status)
  EXECUTE FUNCTION association_posting_check('ASSOCIATION_SAVING');
CREATE CONSTRAINT TRIGGER association_payment_posting_tg AFTER UPDATE ON association_loan_payment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (OLD.entry_id IS DISTINCT FROM NEW.entry_id OR OLD.status IS DISTINCT FROM NEW.status)
  EXECUTE FUNCTION association_posting_check('ASSOCIATION_PAYMENT');
CREATE CONSTRAINT TRIGGER association_lot_posting_tg AFTER UPDATE ON association_lot DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (OLD.entry_id IS DISTINCT FROM NEW.entry_id OR OLD.status IS DISTINCT FROM NEW.status)
  EXECUTE FUNCTION association_posting_check('ASSOCIATION_LOT');

-- The journal's side: a live entry naming one of the three documents is that record's entry, and the record agrees whenever the entry is
-- inserted or changes state (a void: the record has cleared its column, no live entry names it).
CREATE FUNCTION journal_entry_association_posting_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  named uuid;
BEGIN
  IF NEW.status = 'POSTED' THEN
    IF NEW.document_type = 'ASSOCIATION_SAVING' THEN
      SELECT s.entry_id INTO named FROM public.association_saving s WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.document_id;
    ELSIF NEW.document_type = 'ASSOCIATION_PAYMENT' THEN
      SELECT p.entry_id INTO named FROM public.association_loan_payment p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.document_id;
    ELSE
      SELECT l.entry_id INTO named FROM public.association_lot l WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.document_id;
    END IF;
    IF named IS DISTINCT FROM NEW.id THEN
      RAISE EXCEPTION 'journal_entry %: a live entry of an association movement is the entry that movement names (BR-JRN-014, BR-ASO-029)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  PERFORM public.association_posting_agrees(NEW.tenant_id, NEW.document_type, NEW.document_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER journal_entry_association_posting_tg AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type IN ('ASSOCIATION_SAVING', 'ASSOCIATION_PAYMENT', 'ASSOCIATION_LOT'))
  EXECUTE FUNCTION journal_entry_association_posting_check();

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION association_posting_agrees(uuid, text, uuid), association_posting_capital(uuid, uuid, text, uuid, bigint) TO bba_app;

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The application posts and voids a posting: the three columns of each table (S2 and S5 gave it none).
GRANT UPDATE (entry_id, posted_by, posted_at) ON association_saving, association_loan_payment, association_lot TO bba_app;
