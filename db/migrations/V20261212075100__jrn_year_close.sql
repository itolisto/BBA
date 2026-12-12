-- The year-end closing entry (BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-FIN-015, BR-PER-012, Draft; slice 22, G-02; c-20 c restricted by
-- c-130 a, c-56 a, c-131 a, user 2026-12-07; provisional on a-55). Owning module: ledger (ledger.per, ledger.jrn). Implements: UC-PER-010
-- (request), UC-PER-011 (approve), UC-PER-012 (reject), UC-JRN-005, UC-JRN-007 (read), UC-JRN-006 (void).
--
-- The codes CI, LEDGER, YEAR_CLOSE, YEAR_RESULT and the approval subject YEAR_CLOSE (one step) are registered by
-- V20261212000000__reg_v231_codes; no whole constraint is restated here.
--
-- 1. `journal_entry_line.closing`: true on every line of a CI and of the reversal of one. Set by `journal_entry_line_copy_entry` (its
--    fifth definition, after V20261207150200__jrn_entry_partner, the text live until now; the change: type, origin and reversal_of
--    are read and `closing` assigned, whatever the caller sent).
-- 2. `account_period_balance.closing_debit` and `closing_credit`: the closing lines' totals, apart from `debit` and `credit`, which
--    keep meaning the year's operations. `account_period_balance_add` (its third definition, after V20261120120000__jrn_line_count)
--    routes by `closing`; `line_count` counts every line. `account_period_balance_drift` (its second, same source) compares both
--    pairs; its result gains four columns (dropped and created again, with its grant).
-- 3. `year_close` (one live row per fiscal year) and `year_close_part` (one CI entry each; at most 499 result lines and one on the
--    role YEAR_RESULT's account, as `journal_entry_line.line_no` is 1 to 500), with their guards: the requester never decides
--    (BR-APR-002), the voider is neither requester nor approver (BR-APR-007 widened), every other column frozen, December open at a
--    posting and at a void (BR-JRN-022).
-- 4. `journal_entry_year_close_check`: a deferred agreement of a CI with its part and year (date 31 December, every line a closing
--    line, at most one on the year result account), and a void of the entry alone refused (BR-JRN-014).
-- 5. `journal_entry_line_account_guard` (its eighth definition, after V20261207150200__jrn_entry_partner): a closing line is
--    exempt from the active-account, active-dimension and required-dimension checks, as a reversal's are, because it copies
--    balances (BR-JRN-020; conflict #24 of this slice), and a new last block refuses a result-account line dated in a year with a
--    standing closing (BR-JRN-021).
-- 6. `account_status_guard` (its second definition, after V20261212075000__coa_account_inactivation): the zero-balance test adds the
--    closing columns, since 311040101 carries its balance there.
--
-- `year_close_part` is write-once (a part is inserted in its closing's approval and never changed or deleted), so it has `created_at` and
-- `created_by` and no `version`, `updated_at` or `updated_by` (the standard columns' exemption for a write-once row).
--
-- No backfill: no existing line is a closing line. `closing` has a constant default, so the table is not rewritten.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry_line ADD COLUMN closing boolean NOT NULL DEFAULT false;

CREATE OR REPLACE FUNCTION journal_entry_line_copy_entry() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  e record;
BEGIN
  SELECT entry_date, period_id, number, posting_seq, partner_kind, partner_id, type, origin, reversal_of INTO e
    FROM public.journal_entry WHERE tenant_id = NEW.tenant_id AND id = NEW.entry_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'journal_entry_line: its entry does not exist';
  END IF;
  NEW.entry_date := e.entry_date;
  NEW.period_id := e.period_id;
  NEW.entry_number := e.number;
  NEW.posting_seq := e.posting_seq;
  NEW.partner_kind := e.partner_kind;
  NEW.partner_id := e.partner_id;
  -- BR-JRN-020 (slice 22): a line of a closing entry, or of the reversal of one, is a closing line, whatever the caller sent.
  NEW.closing := e.type = 'CI' OR (e.origin = 'REVERSAL' AND EXISTS (
    SELECT 1 FROM public.journal_entry o WHERE o.tenant_id = NEW.tenant_id AND o.id = e.reversal_of AND o.type = 'CI'));
  RETURN NEW;
END
$$;

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account_period_balance
  ADD COLUMN closing_debit  bigint NOT NULL DEFAULT 0 CHECK (closing_debit >= 0),
  ADD COLUMN closing_credit bigint NOT NULL DEFAULT 0 CHECK (closing_credit >= 0);

CREATE OR REPLACE FUNCTION account_period_balance_add() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  INSERT INTO public.account_period_balance (tenant_id, period_id, account_id, debit, credit, closing_debit, closing_credit, line_count)
  SELECT tenant_id, period_id, account_id,
         coalesce(sum(debit) FILTER (WHERE NOT closing), 0), coalesce(sum(credit) FILTER (WHERE NOT closing), 0),
         coalesce(sum(debit) FILTER (WHERE closing), 0), coalesce(sum(credit) FILTER (WHERE closing), 0), count(*)
  FROM new_lines
  GROUP BY tenant_id, period_id, account_id
  -- A fixed order: every writer locks the balance rows of an entry account by account.
  ORDER BY tenant_id, account_id, period_id
  ON CONFLICT (tenant_id, period_id, account_id) DO UPDATE
    SET debit = public.account_period_balance.debit + EXCLUDED.debit,
        credit = public.account_period_balance.credit + EXCLUDED.credit,
        closing_debit = public.account_period_balance.closing_debit + EXCLUDED.closing_debit,
        closing_credit = public.account_period_balance.closing_credit + EXCLUDED.closing_credit,
        line_count = public.account_period_balance.line_count + EXCLUDED.line_count;
  RETURN NULL;
END
$$;

DROP FUNCTION account_period_balance_drift();

CREATE FUNCTION account_period_balance_drift()
RETURNS TABLE (
  period_id uuid, account_id uuid,
  stored_debit bigint, stored_credit bigint, stored_lines bigint,
  lines_debit bigint, lines_credit bigint, lines_count bigint,
  stored_closing_debit bigint, stored_closing_credit bigint, lines_closing_debit bigint, lines_closing_credit bigint
)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH lines AS (
    SELECT l.period_id, l.account_id,
           coalesce(sum(l.debit) FILTER (WHERE NOT l.closing), 0)::bigint AS debit,
           coalesce(sum(l.credit) FILTER (WHERE NOT l.closing), 0)::bigint AS credit,
           coalesce(sum(l.debit) FILTER (WHERE l.closing), 0)::bigint AS closing_debit,
           coalesce(sum(l.credit) FILTER (WHERE l.closing), 0)::bigint AS closing_credit,
           count(*) AS lines
    FROM public.journal_entry_line l
    WHERE l.tenant_id = public.app_current_tenant()
    GROUP BY l.period_id, l.account_id
  ), stored AS (
    SELECT b.period_id, b.account_id, b.debit, b.credit, b.closing_debit, b.closing_credit, b.line_count
    FROM public.account_period_balance b
    WHERE b.tenant_id = public.app_current_tenant()
  )
  SELECT coalesce(s.period_id, l.period_id), coalesce(s.account_id, l.account_id),
         coalesce(s.debit, 0), coalesce(s.credit, 0), coalesce(s.line_count, 0),
         coalesce(l.debit, 0), coalesce(l.credit, 0), coalesce(l.lines, 0),
         coalesce(s.closing_debit, 0), coalesce(s.closing_credit, 0), coalesce(l.closing_debit, 0), coalesce(l.closing_credit, 0)
  FROM stored s FULL JOIN lines l ON l.period_id = s.period_id AND l.account_id = s.account_id
  WHERE coalesce(s.debit, 0) <> coalesce(l.debit, 0)
     OR coalesce(s.credit, 0) <> coalesce(l.credit, 0)
     OR coalesce(s.closing_debit, 0) <> coalesce(l.closing_debit, 0)
     OR coalesce(s.closing_credit, 0) <> coalesce(l.closing_credit, 0)
     OR coalesce(s.line_count, 0) <> coalesce(l.lines, 0)
$$;

GRANT EXECUTE ON FUNCTION account_period_balance_drift() TO bba_app;

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE year_close (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  fiscal_year    integer     NOT NULL CONSTRAINT year_close_year_ck CHECK (fiscal_year BETWEEN 2000 AND 2999),
  status         text        NOT NULL DEFAULT 'PENDIENTE'
                             CONSTRAINT year_close_status_ck CHECK (status IN ('PENDIENTE', 'RECHAZADO', 'CONTABILIZADO', 'ANULADO')),
  requested_by   uuid        NOT NULL,
  requested_at   timestamptz NOT NULL,
  -- Its YEAR_CLOSE round, whose subject id is this closing's id.
  round_id       uuid        NOT NULL,
  -- The SHA-256 of the preview's lines at the request; the approval computes it again and refuses a change.
  fingerprint    text        NOT NULL CONSTRAINT year_close_fingerprint_ck CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
  decided_by     uuid,
  decided_at     timestamptz,
  reject_reason  text        CONSTRAINT year_close_reject_reason_ck
                             CHECK (reject_reason IS NULL OR char_length(btrim(reject_reason)) BETWEEN 1 AND 500),
  void_reason    text        CONSTRAINT year_close_void_reason_ck
                             CHECK (void_reason IS NULL OR char_length(btrim(void_reason)) BETWEEN 1 AND 500),
  voided_by      uuid,
  voided_at      timestamptz,
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid        NOT NULL,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  updated_by     uuid,
  version        bigint      NOT NULL DEFAULT 1,
  CONSTRAINT year_close_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT year_close_round_uq UNIQUE (tenant_id, round_id),
  CONSTRAINT year_close_round_fk FOREIGN KEY (tenant_id, round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT year_close_state_ck CHECK (
    (status = 'PENDIENTE' AND decided_by IS NULL AND decided_at IS NULL AND reject_reason IS NULL AND void_reason IS NULL
       AND voided_by IS NULL AND voided_at IS NULL)
    OR (status = 'RECHAZADO' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NOT NULL
       AND void_reason IS NULL AND voided_by IS NULL AND voided_at IS NULL)
    OR (status = 'CONTABILIZADO' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NULL
       AND void_reason IS NULL AND voided_by IS NULL AND voided_at IS NULL)
    OR (status = 'ANULADO' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NULL
       AND void_reason IS NOT NULL AND voided_by IS NOT NULL AND voided_at IS NOT NULL)
  )
);

-- One live closing per year. It also serves the line guard's lookup (status = 'CONTABILIZADO' implies the predicate).
CREATE UNIQUE INDEX year_close_live_uq ON year_close (tenant_id, fiscal_year) WHERE status IN ('PENDIENTE', 'CONTABILIZADO');
-- UC-JRN-005's list: the year's closings, newest first.
CREATE INDEX year_close_year_idx ON year_close (tenant_id, fiscal_year, requested_at DESC, id DESC);

CREATE TABLE year_close_part (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  year_close_id  uuid        NOT NULL,
  part_no        integer     NOT NULL CONSTRAINT year_close_part_no_ck CHECK (part_no >= 1),
  entry_id       uuid        NOT NULL,
  line_count     integer     NOT NULL CONSTRAINT year_close_part_lines_ck CHECK (line_count BETWEEN 2 AND 500),
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid        NOT NULL,
  CONSTRAINT year_close_part_close_fk FOREIGN KEY (tenant_id, year_close_id) REFERENCES year_close (tenant_id, id),
  CONSTRAINT year_close_part_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT year_close_part_no_uq UNIQUE (tenant_id, year_close_id, part_no),
  CONSTRAINT year_close_part_entry_uq UNIQUE (tenant_id, entry_id),
  CONSTRAINT year_close_part_tenant_id_uq UNIQUE (tenant_id, id)
);

ALTER TABLE year_close ENABLE ROW LEVEL SECURITY;
ALTER TABLE year_close FORCE ROW LEVEL SECURITY;
CREATE POLICY year_close_isolation ON year_close
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE year_close_part ENABLE ROW LEVEL SECURITY;
ALTER TABLE year_close_part FORCE ROW LEVEL SECURITY;
CREATE POLICY year_close_part_isolation ON year_close_part
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON year_close, year_close_part TO bba_app;
GRANT UPDATE (status, decided_by, decided_at, reject_reason, void_reason, voided_by, voided_at, updated_at, updated_by, version)
  ON year_close TO bba_app;

CREATE FUNCTION year_close_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  round_status text;
  december text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.created_by <> NEW.requested_by THEN
      RAISE EXCEPTION 'year_close: a closing is inserted PENDIENTE at version 1 by its requester';
    END IF;
    SELECT status INTO round_status FROM public.approval_round
     WHERE id = NEW.round_id AND tenant_id = NEW.tenant_id AND subject_type = 'YEAR_CLOSE' AND subject_id = NEW.id;
    IF round_status IS DISTINCT FROM 'OPEN' OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'SUBMIT' AND actor_id = NEW.requested_by) THEN
      RAISE EXCEPTION 'year_close: a closing has its own open YEAR_CLOSE round, submitted by its requester';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.fiscal_year <> OLD.fiscal_year OR NEW.requested_by <> OLD.requested_by
     OR NEW.requested_at <> OLD.requested_at OR NEW.round_id <> OLD.round_id OR NEW.fingerprint <> OLD.fingerprint
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'year_close: only the decision and the void of a closing change';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'year_close: version goes up by one';
  END IF;
  -- BR-JRN-022: the closing's entries are dated 31 December and reversed on that date, never in a closed December.
  SELECT status INTO december FROM public.accounting_period
   WHERE tenant_id = NEW.tenant_id AND year = NEW.fiscal_year AND month = 12 FOR SHARE;

  IF OLD.status = 'PENDIENTE' AND NEW.status IN ('RECHAZADO', 'CONTABILIZADO') THEN
    IF NEW.decided_by = NEW.requested_by THEN
      RAISE EXCEPTION 'year_close: its requester does not decide it (BR-APR-002)';
    END IF;
    SELECT status INTO round_status FROM public.approval_round WHERE id = NEW.round_id AND tenant_id = NEW.tenant_id;
    IF (NEW.status = 'CONTABILIZADO' AND round_status IS DISTINCT FROM 'APPROVED')
       OR (NEW.status = 'RECHAZADO' AND round_status IS DISTINCT FROM 'REJECTED')
       OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND actor_id = NEW.decided_by
            AND kind = CASE NEW.status WHEN 'CONTABILIZADO' THEN 'APPROVE' ELSE 'REJECT' END) THEN
      RAISE EXCEPTION 'year_close: its decision is its round''s, by the same person (BR-APR-001)';
    END IF;
    IF NEW.status = 'CONTABILIZADO' THEN
      IF december IS DISTINCT FROM 'OPEN' THEN
        RAISE EXCEPTION 'year_close: a closing is posted while December is open (BR-JRN-022)';
      END IF;
      IF NOT EXISTS (SELECT 1 FROM public.year_close_part p WHERE p.tenant_id = NEW.tenant_id AND p.year_close_id = NEW.id)
         OR EXISTS (SELECT 1 FROM public.year_close_part p
                      JOIN public.journal_entry e ON e.tenant_id = p.tenant_id AND e.id = p.entry_id
                     WHERE p.tenant_id = NEW.tenant_id AND p.year_close_id = NEW.id AND e.status <> 'POSTED') THEN
        RAISE EXCEPTION 'year_close: a posted closing has its parts, each a posted entry (BR-JRN-020)';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
    IF NEW.voided_by IN (NEW.requested_by, NEW.decided_by) THEN
      RAISE EXCEPTION 'year_close: its requester and its approver do not void it (BR-APR-007)';
    END IF;
    IF december IS DISTINCT FROM 'OPEN' THEN
      RAISE EXCEPTION 'year_close: a closing is voided while December is open (BR-JRN-022)';
    END IF;
    IF EXISTS (SELECT 1 FROM public.year_close_part p
                 JOIN public.journal_entry e ON e.tenant_id = p.tenant_id AND e.id = p.entry_id
                WHERE p.tenant_id = NEW.tenant_id AND p.year_close_id = NEW.id AND e.status <> 'VOIDED') THEN
      RAISE EXCEPTION 'year_close: a voided closing has every part voided (BR-JRN-020)';
    END IF;
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'year_close: a pending closing is decided once and a posted one voided once (BR-JRN-020)';
END
$$;

CREATE TRIGGER year_close_guard_tg BEFORE INSERT OR UPDATE ON year_close
  FOR EACH ROW EXECUTE FUNCTION year_close_guard();
CREATE TRIGGER year_close_no_truncate_tg BEFORE TRUNCATE ON year_close FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER year_close_no_delete_tg BEFORE DELETE ON year_close FOR EACH ROW EXECUTE FUNCTION refuse_delete();

CREATE FUNCTION year_close_part_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y_status text;
BEGIN
  SELECT status INTO y_status FROM public.year_close WHERE tenant_id = NEW.tenant_id AND id = NEW.year_close_id;
  IF y_status IS DISTINCT FROM 'PENDIENTE' THEN
    RAISE EXCEPTION 'year_close_part: parts are written while their closing is pending, in its approval (BR-JRN-020)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER year_close_part_guard_tg BEFORE INSERT ON year_close_part
  FOR EACH ROW EXECUTE FUNCTION year_close_part_guard();
CREATE TRIGGER year_close_part_no_update_tg BEFORE UPDATE ON year_close_part FOR EACH ROW EXECUTE FUNCTION journal_refuse_change();
CREATE TRIGGER year_close_part_no_truncate_tg BEFORE TRUNCATE ON year_close_part FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER year_close_part_no_delete_tg BEFORE DELETE ON year_close_part FOR EACH ROW EXECUTE FUNCTION refuse_delete();

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The journal's side: an entry naming a closing's part is that part's entry, dated 31 December, and agrees with its closing's state
-- whenever it is inserted or changes state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_year_close_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p record;
  result_account uuid;
  on_result integer;
  off_result integer;
BEGIN
  SELECT yp.line_count, y.fiscal_year, y.status INTO p
    FROM public.year_close_part yp JOIN public.year_close y ON y.tenant_id = yp.tenant_id AND y.id = yp.year_close_id
   WHERE yp.tenant_id = NEW.tenant_id AND yp.id = NEW.document_id AND yp.entry_id = NEW.id;
  IF NOT FOUND
     OR NEW.entry_date <> make_date(p.fiscal_year, 12, 31) OR NEW.document_date <> make_date(p.fiscal_year, 12, 31)
     OR NEW.line_count <> p.line_count
     OR (NEW.status = 'POSTED' AND p.status <> 'CONTABILIZADO')
     OR (NEW.status = 'VOIDED' AND p.status <> 'ANULADO') THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a year-end closing is its part''s, dated 31 December, of a posted closing while it stands (BR-JRN-014, BR-JRN-020)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT s.account_id INTO result_account FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'YEAR_RESULT';
  -- Every line is a closing line on a posting result account (families 4 to 6) but one at most, the line on the YEAR_RESULT account
  -- (a part whose lines net to zero has none): the closing's exemption from the active and dimension checks reaches no other account.
  SELECT count(*) FILTER (WHERE l.account_id IS NOT DISTINCT FROM result_account),
         count(*) FILTER (WHERE l.account_id IS DISTINCT FROM result_account
                            AND NOT (a.role = 'POSTING' AND left(a.code, 1) IN ('4', '5', '6')))
    INTO on_result, off_result
    FROM public.journal_entry_line l
    JOIN public.account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id
   WHERE l.tenant_id = NEW.tenant_id AND l.entry_id = NEW.id;
  IF result_account IS NULL OR on_result > 1 OR off_result > 0 OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l WHERE l.tenant_id = NEW.tenant_id AND l.entry_id = NEW.id AND NOT l.closing) THEN
    RAISE EXCEPTION 'journal_entry %: a closing entry has closing lines on result accounts and at most one line on the year result account (BR-JRN-020)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_year_close_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'YEAR_CLOSE') EXECUTE FUNCTION journal_entry_year_close_check();

-- 5 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION journal_entry_line_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.role <> 'POSTING'
       OR (a.status <> 'ACTIVE' AND NOT n.closing
           AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual entry uses active posting accounts (BR-JRN-003, BR-JRN-011, BR-JRN-015)';
  END IF;
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE ((a.require_cost_center AND n.cost_center_id IS NULL)
           OR (a.require_business_line AND n.business_line_id IS NULL)
           OR (a.require_project AND n.project_id IS NULL))
      AND NOT n.closing
      AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
               OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
               OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries the dimensions its account requires (BR-JRN-013, BR-JRN-015)';
  END IF;
  -- Each kind: the distinct values of the checked lines that are not copied, locked shared in id order, then read. The locking
  -- select is aggregated over, never filtered from outside (db-reviewer, 2026-11-20). A statement inserts the lines of one tenant.
  IF coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.branch v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.branch_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.branch_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.cost_center v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.cost_center_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.cost_center_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.business_line v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.business_line_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.business_line_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.project v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.project_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.project_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries active dimension values only (BR-JRN-013, BR-JRN-015)';
  END IF;
  -- BR-JRN-017 (slice 12e): a line of a MANUAL entry on an account with a partner kind (BR-COA-008) carries a partner of that kind,
  -- copied from its entry by journal_entry_line_copy_entry. Its own block, for MANUAL entries only: a module's posting carries no
  -- partner (D2), and a reversal copies its original's whatever the account says now.
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'MANUAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.partner_kind IS NOT NULL AND n.partner_kind IS DISTINCT FROM a.partner_kind
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line on an account with a partner kind names a partner of that kind (BR-JRN-017)';
  END IF;
  -- BR-JRN-021 (slice 22): a line on a result account (families 4 to 6) dated in a year with a live closing is refused, except the
  -- closing's own lines and their reversal's (`closing`). Lines on families 1 to 3 are not refused. A reading of `year_close` that
  -- the application's posting and void make again under the December period's lock (the approval holds every open period of the
  -- year `FOR NO KEY UPDATE`), so this is the backstop.
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id AND left(a.code, 1) IN ('4', '5', '6')
    JOIN public.year_close y ON y.tenant_id = n.tenant_id AND y.status = 'CONTABILIZADO'
                            AND y.fiscal_year = extract(year FROM n.entry_date)::integer
    WHERE NOT n.closing
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a result account takes no line in a year whose closing entry stands (BR-JRN-021)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

-- 6 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION account_status_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  parent_status text;
  net bigint;
BEGIN
  IF NEW.status = OLD.status THEN
    RETURN NEW;
  END IF;
  IF NEW.status = 'INACTIVE' THEN
    IF NEW.role = 'GROUP' THEN
      IF EXISTS (
        SELECT 1 FROM public.account c WHERE c.tenant_id = NEW.tenant_id AND c.parent_id = NEW.id AND c.status = 'ACTIVE'
      ) THEN
        RAISE EXCEPTION 'account %: a grouping account is inactivated when every sub-account is inactive (BR-COA-009)', NEW.code
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF left(NEW.code, 1) IN ('1', '2', '3') THEN
      SELECT coalesce(sum(b.debit + b.closing_debit), 0) - coalesce(sum(b.credit + b.closing_credit), 0) INTO net
      FROM public.account_period_balance b
      WHERE b.tenant_id = NEW.tenant_id AND b.account_id = NEW.id;
      IF net <> 0 THEN
        RAISE EXCEPTION 'account %: a balance-sheet account is inactivated at a zero balance (BR-COA-009)', NEW.code
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSE
    -- Locked shared, so the parent cannot be inactivated between this check and the commit.
    SELECT p.status INTO parent_status FROM public.account p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.parent_id FOR SHARE;
    IF NEW.parent_id IS NOT NULL AND parent_status IS DISTINCT FROM 'ACTIVE' THEN
      RAISE EXCEPTION 'account %: an account is reactivated under an active parent (BR-COA-009)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

