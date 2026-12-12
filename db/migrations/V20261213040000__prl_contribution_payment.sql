-- The payment of a month's IGSS (with INTECAP) or IRTRA (slice 20g, lane D4 of the parity sprint). Owning module: payroll (package prl).
-- Implements: UC-PRL-030 (record), UC-PRL-032 (void) and the reads UC-PRL-031, UC-PRL-042, UC-PRL-043, which write nothing; BR-PRL-035,
-- BR-APR-007, BR-JRN-014, BR-JRN-018, BR-JRN-019, BR-TRE-008, BR-TRE-013, BR-TAX-017, BR-TAX-019; ADR-0016 amendment 6. The registration
-- migration V20261212000000 already admits the document PAYROLL_CONTRIBUTION_PAYMENT (origin PAYROLL, type EG, purpose MAIN); nothing of it is
-- restated here. The list's decision 8 (2026-12-11): no approval round. The amount is computed, never typed, and a void needs another person.
--
-- `payroll_contribution_payment`: the payment of what the approved runs of one month owe for one kind, from an active bank account;
-- `PAGADO` while it stands, `ANULADO` once voided (a month may be paid again after a void, so a kind and month have any number of annulled
-- payments and at most one live one, `payroll_contribution_live_uq`: BR-PRL-035). `kind` IGSS is the worker's IGSS (concept IGSS_LABORAL),
-- the employer's IGSS and INTECAP (IGSS_PATRONAL, INTECAP: BR-TAX-019), and IRTRA (IRTRA) apart. Its entry EG debits the liability roles
-- (IGSS_EMPLOYEE_PAYABLE and IGSS_EMPLOYER_PAYABLE for IGSS, IRTRA_PAYABLE for IRTRA), one line per account and per branch, cost centre
-- and business line the run's own lines carry (the dimensions the run's entry PL credited them with: the payment cancels the liability where
-- it was raised), and credits the bank's ledger account with the amount, no dimension. Full standard columns; `created_by` is the recorder,
-- frozen (BR-APR-007: the void is never the recorder's).
--
-- A month's contributions are what the runs of its periods (`payroll_period.period_month`) in status APROBADA or PAGADA carry. A run
-- approved or voided later would change what the month owes, so while a payment is live the run of that month whose lines hold its kind's
-- concepts is neither approved nor voided (`payroll_run_contribution_tg`, a trigger of its own: `payroll_run_guard` is not restated).
-- Correcting a month already paid is: void the payment (by another person), approve or void the run, pay the month again.
--
-- The database keeps every invariant for every writer, `bba_owner` included (TC-PRL-030..032 break each one):
--   - payroll_contribution_guard: a payment is inserted `PAGADO` at version 1 for the month's first day, for exactly what the month's runs
--     owe of the kind (above 0), on or after the latest period end of those runs, from an active bank account (FOR SHARE); the periods of
--     the month are held FOR NO KEY UPDATE, which conflicts with a run's approval or void (its period held at least FOR SHARE), so each
--     waits for the other and reads the other's committed state; its number is PCS and its year the payment's date's; the only change is the void, `PAGADO` to
--     `ANULADO` by someone other than its recorder.
--   - payroll_contribution_agrees (deferred, on the payment and on its entry): its entry is its own EG (origin PAYROLL, document
--     PAYROLL_CONTRIBUTION_PAYMENT, dated the payment's date, referencing its number, of the amount, no partner, POSTED while the payment
--     stands, VOIDED once annulled); one credit on the bank account's ledger account for the amount with no dimension; debit lines with no
--     project that add up to the amount; while PAGADO, the debit lines are the month's shares per branch, cost centre and business line
--     (the worker's share, the employer's with INTECAP, or IRTRA's), on one account per share: each account's debits, per dimensions, are
--     one share whole (a signature of the sorted dimensions-and-amount pairs of each account and of each share, compared as multisets, so
--     two shares of equal total cannot be mixed across two accounts). Left open on purpose: the proof does not read which account is which
--     (the worker's liability and the employer's can be swapped by a direct writer), as 20e's does not read the role. The account each debit names is the role's at
--     the posting: the proof does not read the role, so a later remap never blocks a void (as the IDP line of V20261210130100). Once
--     ANULADO the figures are not compared with the runs again: the runs may have changed since.
--   - payroll_run_contribution_guard: see above.
--
-- Lock order (UseCase-PRL.md): the periods of the month `FOR NO KEY UPDATE` in id order, then the bank account (`markUsed`), then the
-- posting, then the payment; the void takes the periods, the posting's void, then the payment.
--
-- Indexes, each for a named query: `payroll_contribution_tenant_id_uq (tenant_id, id)` the target of the entry's document id;
-- `payroll_contribution_live_uq` one live payment per kind and month (UC-PRL-030's check, UC-PRL-043's read);
-- `payroll_contribution_month_idx (tenant_id, period_month, kind, id)` UC-PRL-031's list (default sort `-month`, kind, id) and the run
-- guard's read of a month's live payments; `payroll_contribution_bank_idx (tenant_id, bank_account_id)` the bank account's foreign key;
-- `payroll_contribution_entry_uq` one payment per entry (and the entry's foreign key). A company has two payments a month.

CREATE TABLE payroll_contribution_payment (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  number            text        COLLATE "C" NOT NULL CONSTRAINT payroll_contribution_number_ck CHECK (number ~ '^PCS-[0-9]{4}-[0-9]{6,7}$'),
  kind              text        NOT NULL CONSTRAINT payroll_contribution_kind_ck CHECK (kind IN ('IGSS', 'IRTRA')),
  -- The month's first day.
  period_month      date        NOT NULL CONSTRAINT payroll_contribution_month_ck CHECK (extract(day FROM period_month) = 1),
  bank_account_id   uuid        NOT NULL,
  payment_date      date        NOT NULL,
  -- Cents: what the month's approved runs owe of the kind.
  amount            bigint      NOT NULL CONSTRAINT payroll_contribution_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  status            text        NOT NULL CONSTRAINT payroll_contribution_status_ck CHECK (status IN ('PAGADO', 'ANULADO')),
  entry_id          uuid        NOT NULL,
  void_reason       text        CONSTRAINT payroll_contribution_void_reason_ck
                                  CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                         AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at         timestamptz,
  voided_by         uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_contribution_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADO' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  CONSTRAINT payroll_contribution_void_author_ck CHECK (voided_by IS NULL OR voided_by <> created_by),
  CONSTRAINT payroll_contribution_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM payment_date)::integer),
  CONSTRAINT payroll_contribution_number_key UNIQUE (tenant_id, number),
  CONSTRAINT payroll_contribution_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_contribution_bank_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT payroll_contribution_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

CREATE UNIQUE INDEX payroll_contribution_live_uq ON payroll_contribution_payment (tenant_id, kind, period_month) WHERE status = 'PAGADO';
CREATE INDEX payroll_contribution_month_idx ON payroll_contribution_payment (tenant_id, period_month, kind, id);
CREATE INDEX payroll_contribution_bank_idx ON payroll_contribution_payment (tenant_id, bank_account_id);
CREATE UNIQUE INDEX payroll_contribution_entry_uq ON payroll_contribution_payment (tenant_id, entry_id);

-- ---- what a month owes -----------------------------------------------------------------------------------------------------------------

-- A month's shares of a kind, per branch, cost centre and business line: the lines of the runs of the month's periods that are APROBADA or
-- PAGADA. Share 'E' is the worker's IGSS, 'P' the employer's IGSS and INTECAP, 'I' IRTRA. Invoker: the caller's tenant binding applies.
CREATE FUNCTION payroll_contribution_shares(p_tenant uuid, p_kind text, p_month date)
RETURNS TABLE (share text, branch_id uuid, cost_center_id uuid, business_line_id uuid, amount bigint)
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE WHEN l.concept = 'IGSS_LABORAL' THEN 'E' WHEN l.concept IN ('IGSS_PATRONAL', 'INTECAP') THEN 'P' ELSE 'I' END,
         l.branch_id, l.cost_centre_id, l.business_line_id, sum(l.amount)::bigint
    FROM public.payroll_run_line l
    JOIN public.payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id
    JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
   WHERE l.tenant_id = p_tenant AND r.status IN ('APROBADA', 'PAGADA') AND p.period_month = p_month
     AND ((p_kind = 'IGSS' AND l.concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP')) OR (p_kind = 'IRTRA' AND l.concept = 'IRTRA'))
   GROUP BY 1, 2, 3, 4
  HAVING sum(l.amount) <> 0
$$;

-- ---- the payment's guard ---------------------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_contribution_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  owed   bigint;
  latest date;
  active boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PAGADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'payroll_contribution_payment %: inserted PAGADO at version 1 (BR-PRL-035)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- The month's periods, held FOR NO KEY UPDATE (the service already holds it, so no upgrade): a run's approval or void, which holds its
    -- period at least FOR SHARE, waits for this write, and this write waits for it, so each sees the other's committed state.
    PERFORM 1 FROM public.payroll_period WHERE tenant_id = NEW.tenant_id AND period_month = NEW.period_month ORDER BY id FOR NO KEY UPDATE;
    SELECT coalesce(sum(s.amount), 0) INTO owed FROM public.payroll_contribution_shares(NEW.tenant_id, NEW.kind, NEW.period_month) s;
    IF owed <= 0 OR NEW.amount <> owed THEN
      RAISE EXCEPTION 'payroll_contribution_payment %: the amount is what the month''s approved runs owe of the kind, above 0 (BR-PRL-035)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT max(r.period_end) INTO latest
      FROM public.payroll_run r JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
     WHERE r.tenant_id = NEW.tenant_id AND p.period_month = NEW.period_month AND r.status IN ('APROBADA', 'PAGADA');
    IF NEW.payment_date < latest THEN
      RAISE EXCEPTION 'payroll_contribution_payment %: dated on or after the last period end of the month''s runs (BR-PRL-035)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT b.active INTO active FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id FOR SHARE;
    IF active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'payroll_contribution_payment %: paid from an active bank account (BR-TRE-008)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.kind <> OLD.kind
     OR NEW.period_month <> OLD.period_month OR NEW.bank_account_id <> OLD.bank_account_id OR NEW.payment_date <> OLD.payment_date
     OR NEW.amount <> OLD.amount OR NEW.entry_id <> OLD.entry_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: its number, kind, month, account, date, amount, entry and recorder never change', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PAGADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: its only change is the void, PAGADO to ANULADO (UC-PRL-032)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded a payment cannot void it, the owner role included.
  IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: whoever recorded a payment cannot void it (BR-APR-007)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_contribution_guard_tg BEFORE INSERT OR UPDATE ON payroll_contribution_payment
  FOR EACH ROW EXECUTE FUNCTION payroll_contribution_guard();
CREATE TRIGGER payroll_contribution_no_delete_tg BEFORE DELETE ON payroll_contribution_payment FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_contribution_no_truncate_tg BEFORE TRUNCATE ON payroll_contribution_payment
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- a run of a paid month -------------------------------------------------------------------------------------------------------------

-- BR-PRL-035: while a live payment of a kind covers a month, a run of that month with lines of the kind is neither approved nor voided: the
-- payment's amount rests on what the approved runs carry. A payment's void or a run's payment (APROBADA to PAGADA and back) move nothing here.
CREATE FUNCTION payroll_run_contribution_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m date;
BEGIN
  SELECT period_month INTO m FROM public.payroll_period WHERE tenant_id = NEW.tenant_id AND id = NEW.period_id FOR SHARE;
  IF EXISTS (
       SELECT 1 FROM public.payroll_contribution_payment c
        WHERE c.tenant_id = NEW.tenant_id AND c.period_month = m AND c.status = 'PAGADO'
          AND EXISTS (SELECT 1 FROM public.payroll_run_line l
                       WHERE l.tenant_id = NEW.tenant_id AND l.run_id = NEW.id
                         AND ((c.kind = 'IGSS' AND l.concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP'))
                              OR (c.kind = 'IRTRA' AND l.concept = 'IRTRA')))) THEN
    RAISE EXCEPTION 'payroll_run %: its month''s contributions are paid; void that payment first (BR-PRL-035)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- Named to fire before payroll_run_guard_tg (alphabetical order): the period is read FOR SHARE first, as the guard does.
CREATE TRIGGER payroll_run_contribution_tg BEFORE UPDATE OF status ON payroll_run
  FOR EACH ROW WHEN ((OLD.status = 'EN_APROBACION' AND NEW.status = 'APROBADA') OR NEW.status = 'ANULADA')
  EXECUTE FUNCTION payroll_run_contribution_guard();

-- ---- the checks at commit ------------------------------------------------------------------------------------------------------------

-- The payment and its entry (BR-PRL-035, BR-JRN-014).
CREATE FUNCTION payroll_contribution_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y    record;
  bank uuid;
  s    record;
BEGIN
  SELECT * INTO y FROM public.payroll_contribution_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: an entry of a contribution payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = y.tenant_id AND e.id = y.entry_id AND e.origin = 'PAYROLL' AND e.type = 'EG'
          AND e.document_type = 'PAYROLL_CONTRIBUTION_PAYMENT' AND e.document_id = y.id AND e.document_purpose = 'MAIN'
          AND e.document_date = y.payment_date AND e.reference = y.number AND e.total = y.amount AND e.partner_id IS NULL
          AND e.status = CASE y.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: its entry must be its own EG, dated the payment''s date, of the amount, posted while the payment stands and voided once annulled (BR-PRL-035, BR-JRN-014)',
      y.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = y.tenant_id AND id = y.bank_account_id;
  SELECT count(*) AS n,
         count(*) FILTER (WHERE credit > 0 AND debit = 0 AND account_id = bank AND credit = y.amount AND branch_id IS NULL
                           AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL) AS bank_lines,
         count(*) FILTER (WHERE debit > 0 AND credit = 0 AND project_id IS NULL) AS debit_lines,
         coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits
    INTO s
    FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id;
  IF s.bank_lines <> 1 OR s.n <> s.bank_lines + s.debit_lines OR s.debits <> y.amount OR s.credits <> y.amount THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: one credit on the bank account''s ledger account for the amount with no dimension, and debits with no project that add up to it (BR-PRL-035)',
      y.number USING ERRCODE = 'check_violation';
  END IF;
  IF y.status = 'ANULADO' THEN
    RETURN;
  END IF;

  -- While it stands: the debits are the month's shares per dimensions, each share on one account, the two of IGSS on two.
  IF (SELECT count(DISTINCT account_id) FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND debit > 0)
     <> (SELECT count(DISTINCT sh.share) FROM public.payroll_contribution_shares(y.tenant_id, y.kind, y.period_month) sh) THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: one account for each share of the month (BR-PRL-035)', y.number USING ERRCODE = 'check_violation';
  END IF;
  -- Each account carries one share whole: its debits per branch, cost centre and business line are that share's, both ways. A signature
  -- of the sorted (dimensions, amount) pairs stands for each, so two shares of equal total cannot be mixed across two accounts.
  IF EXISTS (
       WITH shares AS MATERIALIZED (
          SELECT share, string_agg(piece, ',' ORDER BY piece) AS sig
            FROM (SELECT share, coalesce(branch_id::text, '-') || '|' || coalesce(cost_center_id::text, '-') || '|'
                          || coalesce(business_line_id::text, '-') || '|' || sum(amount)::text AS piece
                    FROM public.payroll_contribution_shares(y.tenant_id, y.kind, y.period_month)
                   GROUP BY share, branch_id, cost_center_id, business_line_id) g
           GROUP BY share),
       accounts AS MATERIALIZED (
          SELECT account_id, string_agg(piece, ',' ORDER BY piece) AS sig
            FROM (SELECT account_id, coalesce(branch_id::text, '-') || '|' || coalesce(cost_center_id::text, '-') || '|'
                          || coalesce(business_line_id::text, '-') || '|' || sum(debit)::text AS piece
                    FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND debit > 0
                   GROUP BY account_id, branch_id, cost_center_id, business_line_id) g
           GROUP BY account_id),
       a AS (SELECT sig, count(*) AS n FROM accounts GROUP BY sig),
       b AS (SELECT sig, count(*) AS n FROM shares GROUP BY sig)
       SELECT 1 FROM a FULL JOIN b USING (sig) WHERE a.n IS DISTINCT FROM b.n) THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: each account''s debits are one share of the month, per branch, cost centre and business line (BR-PRL-035)',
      y.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION payroll_contribution_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.payroll_contribution_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER payroll_contribution_check_tg
  AFTER INSERT OR UPDATE ON payroll_contribution_payment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_contribution_check();

-- The journal's side: an entry naming a contribution payment is that payment's entry, and agrees with it whenever it is inserted or changes state.
CREATE FUNCTION journal_entry_payroll_contribution_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.payroll_contribution_payment y WHERE y.tenant_id = NEW.tenant_id AND y.id = NEW.document_id AND y.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a contribution payment is that payment''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.payroll_contribution_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_payroll_contribution_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'PAYROLL_CONTRIBUTION_PAYMENT') EXECUTE FUNCTION journal_entry_payroll_contribution_check();

-- Called by the trigger functions above and by the service's reads, which run as the application role.
GRANT EXECUTE ON FUNCTION payroll_contribution_shares(uuid, text, date) TO bba_app;
GRANT EXECUTE ON FUNCTION payroll_contribution_agrees(uuid, uuid) TO bba_app;

-- ---- isolation and grants ----------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_contribution_payment ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_contribution_payment FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_contribution_isolation ON payroll_contribution_payment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-030 inserts the payment; UC-PRL-032 voids it. Nothing deletes one.
GRANT SELECT ON payroll_contribution_payment TO bba_app;
GRANT INSERT (id, tenant_id, number, kind, period_month, bank_account_id, payment_date, amount, status, entry_id, created_at, created_by,
              updated_at, updated_by)
  ON payroll_contribution_payment TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON payroll_contribution_payment TO bba_app;
