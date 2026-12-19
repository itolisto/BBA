-- Payment lots, held cases and the makers' bar: T-PRL-RUN RUN-1 (V338:Q5, Q10, Q11, Q16), 2026-12-19. Owning module: payroll (package prl).
-- Implements BR-PRL-030/031/032/033/040 (revised: no month-end close, an approved run is paid by lots), BR-PRL-051 (a lot and the recipients'
-- snapshot), BR-PRL-052 (a held case), BR-PRL-053 (the makers' bar); UC-PRL-021, 022, 023, 025, 026, 029, 074..080; UC-PRL-049 is retired.
--
-- STATE OF THIS FILE (builder note, to be removed when the slice is ready): PART 1 of 2 is written and applies on its own: the refusal, the
-- tables, the columns, the checks, the view and the salary key. PART 2 (the guards restated whole: payroll_run_guard, payroll_payment_guard,
-- payroll_payment_agrees, payroll_run_payment_agrees, payroll_payment_cheques_agree, payroll_run_entry_agrees) waits for T-PRL-HR PRL-0 and
-- T-TRE stage 1 on main, because it reads their newest text. The stamp is re-checked against main's latest at the rebase.
--
-- Registration (PRL-0's V20261219000000__reg_v338_codes): PAYROLL_LOT on journal_entry_document_ck, PAYROLL_HELD_CASE {1} and PAYROLL on
-- approval_round_withdrawn_ck are already admitted there; this file never restates them.
--
-- Tenant: every new table carries tenant_id, a tenant-bound foreign key to its parent and the isolation policy (ADR-0004). The bank file,
-- the payslips and the lot page read account numbers; they live only in payroll_run_recipient and payroll_lot_line, which the API masks.
--
-- Indexes, each for a named query: payroll_lot_run_sequence_uq (the run's lots, in order); payroll_lot_status_idx (the payer's tray of lots to pay,
-- UC-REP-004 PAYROLL_LOT_TO_PAY); payroll_lot_line_employee_idx (an employee's lots, the employee's foreign key); payroll_held_case_run_idx
-- (a run's cases); payroll_held_case_stage_idx (the accountant's and the manager's trays and UC-PRL-080's list, newest first);
-- payroll_run_maker_user_idx (is this user a maker of any run, the bar's lookup by user); payroll_payment_lot_idx (the lot's payment).
-- payroll_run_recipient_employee_idx (the employee's foreign key). Row counts at the launch tenant: a run has 100 to 400 recipients and a
-- handful of lots and cases.

-- ---- the refusal: an in-flight run of the old flow --------------------------------------------------------------------------------
-- A run that is EN_REVISION, VALIDADA or APROBADA was submitted before the recipients' snapshot existed; approving it now would have no
-- snapshot to pay from. The migration refuses until each is returned or approved and closed (RECONCILE.md section 9). An ANTICIPO run is
-- exempt: it keeps its own flow (RUN-2). The first statement lets the owner role see every tenant's rows (FORCE off, restored at the end, as
-- V20261214510100 does); nothing else is changed before the check, and a refusal rolls the whole file back.
ALTER TABLE payroll_run NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_payment NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_salary NO FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
  n        integer;
  statuses text;
BEGIN
  SELECT count(*), string_agg(DISTINCT status, ', ' ORDER BY status) INTO n, statuses
    FROM public.payroll_run WHERE kind <> 'ANTICIPO' AND status IN ('EN_REVISION', 'VALIDADA', 'APROBADA');
  IF n > 0 THEN
    RAISE EXCEPTION 'payroll_run: % run(s) are in flight (%); return or close them before this migration (T-PRL-RUN RUN-1, BR-PRL-051)', n, statuses;
  END IF;
END
$$;

-- ---- the run's columns ------------------------------------------------------------------------------------------------------------
-- bank_account_id: the bank the run pays from, fixed by its first lot's payment (BR-PRL-051); an ANTICIPO's is set at its preparation (RUN-2).
-- advance_account_id: the ledger account an ANTICIPO run's advance debits (RUN-2 sets it at preparation; this slice backfills what the built
-- advances posted to, so RUN-2's migration must not add it again).
ALTER TABLE payroll_run ADD COLUMN bank_account_id uuid;
ALTER TABLE payroll_run ADD COLUMN advance_account_id uuid;
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_bank_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id);
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_advance_account_fk FOREIGN KEY (tenant_id, advance_account_id) REFERENCES account (tenant_id, id);
CREATE INDEX payroll_run_bank_idx ON payroll_run (tenant_id, bank_account_id) WHERE bank_account_id IS NOT NULL;
CREATE INDEX payroll_run_advance_account_idx ON payroll_run (tenant_id, advance_account_id) WHERE advance_account_id IS NOT NULL;
GRANT UPDATE (bank_account_id, advance_account_id) ON payroll_run TO bba_app;

-- Backfill (db/CLAUDE.md, "A guard reads other tables under RLS": no tenant is bound here, so FORCE is lifted on every table read or
-- written and restored below, and the run's guard and its deferred agreement are disabled for these statements only, as V20261214510100
-- does): a PAGADA run's bank is its live payment's; an advance that posted names the ledger account its payment debited.
ALTER TABLE account NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_guard_tg;
ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_check_tg;
UPDATE payroll_run r SET bank_account_id = y.bank_account_id
  FROM payroll_payment y
 WHERE y.tenant_id = r.tenant_id AND y.run_id = r.id AND y.status = 'PAGADO';
UPDATE payroll_run r SET advance_account_id = a.id
  FROM account a
 WHERE r.kind = 'ANTICIPO' AND r.status IN ('APROBADA', 'PAGADA')
   AND a.tenant_id = r.tenant_id
   AND a.id = (SELECT x.account_id FROM public.journal_entry_line x
                JOIN public.payroll_payment y ON y.tenant_id = x.tenant_id AND y.entry_id = x.entry_id
               WHERE y.tenant_id = r.tenant_id AND y.run_id = r.id AND y.status = 'PAGADO' AND x.debit > 0
               ORDER BY x.debit DESC, x.line_no LIMIT 1);
ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_check_tg;
ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_guard_tg;
ALTER TABLE account FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line FORCE ROW LEVEL SECURITY;

-- ---- the run's checks: a lot-paid run has no entry of its own (its lots post) --------------------------------------------------------
-- entry_ck: an entry exists on CERRADA (a zero-net run, or a legacy close), and on PAGADA or ANULADA only when the run was closed first
-- (closed_by is set exactly then); a run paid by lots has none. An ANTICIPO never has one.
ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_entry_ck;
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_entry_ck
  CHECK (CASE WHEN kind = 'ANTICIPO' THEN entry_id IS NULL
              ELSE (status = 'CERRADA' OR (status IN ('PAGADA', 'ANULADA') AND closed_by IS NOT NULL)) = (entry_id IS NOT NULL) END) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_entry_ck;
-- closed_ck: the stamp is set with the entry only (the zero-net approval, which is the approver, or a legacy close), never on an ANTICIPO.
ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_closed_ck;
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_closed_ck
  CHECK ((closed_by IS NULL) = (closed_at IS NULL)
         AND (status <> 'CERRADA' OR closed_by IS NOT NULL)
         AND (closed_by IS NULL OR (kind <> 'ANTICIPO' AND status IN ('CERRADA', 'PAGADA', 'ANULADA')))
         AND (entry_id IS NULL OR closed_by IS NOT NULL)) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_closed_ck;
-- advance_open_ck is unchanged (an advance is never CERRADA); a zero advance ends PAGADA with no payment (BR-PRL-033 rev.).

-- ---- the recipients' snapshot (BR-PRL-051) ----------------------------------------------------------------------------------------
CREATE TABLE payroll_run_recipient (
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  run_id              uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  method              text        NOT NULL CONSTRAINT payroll_run_recipient_method_ck CHECK (method IN ('TRANSFERENCIA', 'CHEQUE')),
  bank_name           text        CONSTRAINT payroll_run_recipient_bank_ck CHECK (btrim(bank_name) = bank_name AND char_length(bank_name) BETWEEN 1 AND 80),
  account_type        text        CONSTRAINT payroll_run_recipient_type_ck CHECK (account_type IN ('MONETARIA', 'AHORRO')),
  account_number      text        COLLATE "C" CONSTRAINT payroll_run_recipient_account_ck CHECK (account_number ~ '^[0-9A-Za-z-]{4,34}$'),
  -- Cents: the employee's net on the run (0 or more; a zero is kept so the roster is whole).
  net                 bigint      NOT NULL CONSTRAINT payroll_run_recipient_net_ck CHECK (net BETWEEN 0 AND 1000000000000),
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  PRIMARY KEY (tenant_id, run_id, payroll_employee_id),
  -- A transfer names the account in full; a cheque names none.
  CONSTRAINT payroll_run_recipient_account_agree_ck
    CHECK ((method = 'TRANSFERENCIA') = (bank_name IS NOT NULL AND account_type IS NOT NULL AND account_number IS NOT NULL)
           AND (method = 'TRANSFERENCIA' OR (bank_name IS NULL AND account_type IS NULL AND account_number IS NULL))),
  CONSTRAINT payroll_run_recipient_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_run_recipient_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);
CREATE INDEX payroll_run_recipient_employee_idx ON payroll_run_recipient (tenant_id, payroll_employee_id);

-- ---- the lot and its lines (BR-PRL-051) -------------------------------------------------------------------------------------------
CREATE TABLE payroll_lot (
  id              uuid        PRIMARY KEY,
  tenant_id       uuid        NOT NULL REFERENCES tenant (id),
  run_id          uuid        NOT NULL,
  -- LOT-YYYY-MM-<Q1, Q2 or MES>, and -Cnn from the second lot (BR-NUM-002, series LOT).
  number          text        COLLATE "C" NOT NULL CONSTRAINT payroll_lot_number_ck CHECK (number ~ '^LOT-[0-9]{4}-[0-9]{2}-(Q1|Q2|MES)(-C[0-9]{2})?$'),
  -- 0 for the first lot, 1.. for a complementary lot.
  sequence        integer     NOT NULL CONSTRAINT payroll_lot_sequence_ck CHECK (sequence BETWEEN 0 AND 99),
  status          text        NOT NULL CONSTRAINT payroll_lot_status_ck CHECK (status IN ('POR_PAGAR', 'PAGADO', 'ANULADO')),
  -- Cents: the sum of its lines (proved by payroll_lot_agrees at commit). 0 is a zero lot: PAGADO at creation, one PL, no bank line.
  amount          bigint      NOT NULL CONSTRAINT payroll_lot_amount_ck CHECK (amount BETWEEN 0 AND 1000000000000),
  bank_account_id uuid,
  created_at      timestamptz NOT NULL DEFAULT now(),
  created_by      uuid        NOT NULL,
  updated_at      timestamptz NOT NULL DEFAULT now(),
  updated_by      uuid        NOT NULL,
  version         bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_lot_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_lot_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT payroll_lot_run_sequence_uq UNIQUE (tenant_id, run_id, sequence),
  CONSTRAINT payroll_lot_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_lot_bank_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  -- A lot with money names no bank until paid; a zero lot never does.
  CONSTRAINT payroll_lot_bank_ck CHECK (amount > 0 OR bank_account_id IS NULL)
);
-- One POR_PAGAR lot per run (BR-PRL-051).
CREATE UNIQUE INDEX payroll_lot_open_uq ON payroll_lot (tenant_id, run_id) WHERE status = 'POR_PAGAR';
CREATE INDEX payroll_lot_status_idx ON payroll_lot (tenant_id, status, created_at DESC, id) WHERE status = 'POR_PAGAR';
CREATE INDEX payroll_lot_bank_idx ON payroll_lot (tenant_id, bank_account_id) WHERE bank_account_id IS NOT NULL;

CREATE TABLE payroll_lot_line (
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  lot_id              uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  -- RUN: the employee's lines on the run; CASE: the lines of his released held case.
  source              text        NOT NULL CONSTRAINT payroll_lot_line_source_ck CHECK (source IN ('RUN', 'CASE')),
  held_case_id        uuid,
  method              text        NOT NULL CONSTRAINT payroll_lot_line_method_ck CHECK (method IN ('TRANSFERENCIA', 'CHEQUE')),
  bank_name           text        CONSTRAINT payroll_lot_line_bank_ck CHECK (btrim(bank_name) = bank_name AND char_length(bank_name) BETWEEN 1 AND 80),
  account_type        text        CONSTRAINT payroll_lot_line_type_ck CHECK (account_type IN ('MONETARIA', 'AHORRO')),
  account_number      text        COLLATE "C" CONSTRAINT payroll_lot_line_account_ck CHECK (account_number ~ '^[0-9A-Za-z-]{4,34}$'),
  net                 bigint      NOT NULL CONSTRAINT payroll_lot_line_net_ck CHECK (net BETWEEN 0 AND 1000000000000),
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  PRIMARY KEY (tenant_id, lot_id, payroll_employee_id),
  CONSTRAINT payroll_lot_line_case_ck CHECK ((source = 'CASE') = (held_case_id IS NOT NULL)),
  CONSTRAINT payroll_lot_line_account_agree_ck
    CHECK ((method = 'TRANSFERENCIA') = (bank_name IS NOT NULL AND account_type IS NOT NULL AND account_number IS NOT NULL)
           AND (method = 'TRANSFERENCIA' OR (bank_name IS NULL AND account_type IS NULL AND account_number IS NULL))),
  CONSTRAINT payroll_lot_line_lot_fk FOREIGN KEY (tenant_id, lot_id) REFERENCES payroll_lot (tenant_id, id),
  CONSTRAINT payroll_lot_line_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);
CREATE INDEX payroll_lot_line_employee_idx ON payroll_lot_line (tenant_id, payroll_employee_id, lot_id);

-- ---- the held case and its lines (BR-PRL-052) -------------------------------------------------------------------------------------
CREATE TABLE payroll_held_case (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  run_id              uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  stage               text        NOT NULL CONSTRAINT payroll_held_case_stage_ck CHECK (stage IN ('MARCADA', 'CONTABILIDAD', 'GERENCIA', 'RESUELTA')),
  note                text        NOT NULL CONSTRAINT payroll_held_case_note_ck
                                    CHECK (btrim(note) = note AND char_length(note) BETWEEN 3 AND 400 AND note !~ '[\x01-\x1f\x7f-\x9f]'),
  marked_by           uuid        NOT NULL,
  marked_at           timestamptz NOT NULL DEFAULT now(),
  -- A taken-back mark (UC-PRL-076): the case stays, off the live set.
  removed_by          uuid,
  removed_at          timestamptz,
  -- The send of the mark to the accountant is the round's submission (BR-APR-001, subject PAYROLL_HELD_CASE).
  round_id            uuid,
  sent_by             uuid,
  sent_at             timestamptz,
  outcome             text        CONSTRAINT payroll_held_case_outcome_ck
                                    CHECK (outcome IN ('CONFIRMAR', 'RETIRAR_ALTA', 'RETIRAR_BAJA', 'SUELDO_ANTERIOR')),
  answer_note         text        CONSTRAINT payroll_held_case_answer_note_ck
                                    CHECK (btrim(answer_note) = answer_note AND char_length(answer_note) BETWEEN 3 AND 400
                                           AND answer_note !~ '[\x01-\x1f\x7f-\x9f]'),
  answered_by         uuid,
  answered_at         timestamptz,
  -- The manager's question to the accountant (UC-PRL-079): the next answer is a new round.
  ask_note            text        CONSTRAINT payroll_held_case_ask_note_ck
                                    CHECK (btrim(ask_note) = ask_note AND char_length(ask_note) BETWEEN 3 AND 400 AND ask_note !~ '[\x01-\x1f\x7f-\x9f]'),
  asked_by            uuid,
  asked_at            timestamptz,
  released_by         uuid,
  released_at         timestamptz,
  -- Cents: the employee's net once released (the lot line's), 0 or more.
  final_net           bigint      CONSTRAINT payroll_held_case_net_ck CHECK (final_net BETWEEN 0 AND 1000000000000),
  created_at          timestamptz NOT NULL DEFAULT now(),
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid        NOT NULL,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_held_case_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_held_case_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_held_case_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_held_case_round_fk FOREIGN KEY (tenant_id, round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT payroll_held_case_removed_ck CHECK ((removed_by IS NULL) = (removed_at IS NULL)),
  CONSTRAINT payroll_held_case_sent_ck CHECK ((sent_by IS NULL) = (sent_at IS NULL) AND (sent_by IS NULL) = (round_id IS NULL)),
  CONSTRAINT payroll_held_case_answer_ck CHECK ((answered_by IS NULL) = (answered_at IS NULL) AND (answered_by IS NULL) = (outcome IS NULL)),
  CONSTRAINT payroll_held_case_ask_ck CHECK ((asked_by IS NULL) = (asked_at IS NULL) AND (asked_by IS NULL) = (ask_note IS NULL)),
  CONSTRAINT payroll_held_case_release_ck CHECK ((released_by IS NULL) = (released_at IS NULL) AND (released_by IS NULL) = (final_net IS NULL)),
  -- RESUELTA exactly once released; nothing is released before it is answered.
  CONSTRAINT payroll_held_case_stage_agree_ck
    CHECK ((stage = 'RESUELTA') = (released_by IS NOT NULL) AND (released_by IS NULL OR answered_by IS NOT NULL)
           AND (stage IN ('CONTABILIDAD', 'GERENCIA') <= (sent_by IS NOT NULL)))
);
-- One live case per run and employee: not taken back, or taken back and marked again later is a new row.
CREATE UNIQUE INDEX payroll_held_case_live_uq ON payroll_held_case (tenant_id, run_id, payroll_employee_id) WHERE removed_by IS NULL;
CREATE INDEX payroll_held_case_run_idx ON payroll_held_case (tenant_id, run_id, payroll_employee_id);
CREATE INDEX payroll_held_case_stage_idx ON payroll_held_case (tenant_id, stage, marked_at DESC, id) WHERE removed_by IS NULL;
CREATE INDEX payroll_held_case_employee_idx ON payroll_held_case (tenant_id, payroll_employee_id);
CREATE INDEX payroll_held_case_round_idx ON payroll_held_case (tenant_id, round_id) WHERE round_id IS NOT NULL;

ALTER TABLE payroll_lot_line ADD CONSTRAINT payroll_lot_line_case_fk FOREIGN KEY (tenant_id, held_case_id) REFERENCES payroll_held_case (tenant_id, id);
CREATE INDEX payroll_lot_line_case_idx ON payroll_lot_line (tenant_id, held_case_id) WHERE held_case_id IS NOT NULL;

-- The outcome's computed lines, as payroll_run_line's: written by the answer, compared again at the release, immutable once RESUELTA.
-- The concept set is the service's (the run's own computation produces it); the run line's check is not repeated here so that a track
-- adding a concept to payroll_run_line_concept_ck does not have to restate this table too.
CREATE TABLE payroll_held_case_line (
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  held_case_id         uuid        NOT NULL,
  line_no              integer     NOT NULL CONSTRAINT payroll_held_case_line_no_ck CHECK (line_no BETWEEN 1 AND 1000000),
  payroll_employee_id  uuid        NOT NULL,
  concept              text        NOT NULL CONSTRAINT payroll_held_case_line_concept_ck CHECK (char_length(concept) BETWEEN 1 AND 40),
  quantity             bigint      CONSTRAINT payroll_held_case_line_quantity_ck CHECK (quantity BETWEEN 0 AND 744000),
  amount               bigint      NOT NULL CONSTRAINT payroll_held_case_line_amount_ck CHECK (amount BETWEEN -1000000000000 AND 1000000000000 AND amount <> 0),
  branch_id            uuid        NOT NULL,
  cost_centre_id       uuid,
  business_line_id     uuid,
  project_id           uuid,
  adjust_reason        text        CONSTRAINT payroll_held_case_line_reason_ck
                                     CHECK (btrim(adjust_reason) = adjust_reason AND char_length(adjust_reason) BETWEEN 1 AND 200
                                            AND adjust_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  salary_changed       boolean     NOT NULL DEFAULT false,
  PRIMARY KEY (tenant_id, held_case_id, line_no),
  CONSTRAINT payroll_held_case_line_case_fk FOREIGN KEY (tenant_id, held_case_id) REFERENCES payroll_held_case (tenant_id, id),
  CONSTRAINT payroll_held_case_line_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_held_case_line_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT payroll_held_case_line_cost_centre_fk FOREIGN KEY (tenant_id, cost_centre_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT payroll_held_case_line_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT payroll_held_case_line_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);
CREATE INDEX payroll_held_case_line_employee_idx ON payroll_held_case_line (tenant_id, payroll_employee_id, held_case_id);
CREATE INDEX payroll_held_case_line_branch_idx ON payroll_held_case_line (tenant_id, branch_id);
CREATE INDEX payroll_held_case_line_cost_centre_idx ON payroll_held_case_line (tenant_id, cost_centre_id) WHERE cost_centre_id IS NOT NULL;
CREATE INDEX payroll_held_case_line_business_line_idx ON payroll_held_case_line (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX payroll_held_case_line_project_idx ON payroll_held_case_line (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- ---- the makers of a run (BR-PRL-053) -----------------------------------------------------------------------------------------------
CREATE TABLE payroll_run_maker (
  tenant_id  uuid        NOT NULL REFERENCES tenant (id),
  run_id     uuid        NOT NULL,
  user_id    uuid        NOT NULL,
  -- PREPARER; MONTHLY_ENTRY (RUN-3); DEDUCTION and ISR (RUN-4); CARD and OPERATOR_REPORT (RUN-5); PAY_CHANGE; MOVEMENT and DECLARATION (HR).
  source     text        NOT NULL CONSTRAINT payroll_run_maker_source_ck
                           CHECK (source IN ('PREPARER', 'MONTHLY_ENTRY', 'DEDUCTION', 'ISR', 'CARD', 'OPERATOR_REPORT', 'PAY_CHANGE',
                                             'MOVEMENT', 'DECLARATION')),
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, run_id, user_id, source),
  CONSTRAINT payroll_run_maker_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id)
);
CREATE INDEX payroll_run_maker_user_idx ON payroll_run_maker (tenant_id, user_id, run_id);

-- ---- the payment is of a lot -------------------------------------------------------------------------------------------------------
-- A legacy payment of a CERRADA run keeps lot_id null. Several live payments of one run (one per lot) replace the one-live-payment index.
ALTER TABLE payroll_payment ADD COLUMN lot_id uuid;
ALTER TABLE payroll_payment ADD CONSTRAINT payroll_payment_lot_fk FOREIGN KEY (tenant_id, lot_id) REFERENCES payroll_lot (tenant_id, id);
DROP INDEX payroll_payment_live_uq;
CREATE UNIQUE INDEX payroll_payment_live_uq ON payroll_payment (tenant_id, run_id) WHERE status = 'PAGADO' AND lot_id IS NULL;
CREATE UNIQUE INDEX payroll_payment_lot_live_uq ON payroll_payment (tenant_id, lot_id) WHERE status = 'PAGADO' AND lot_id IS NOT NULL;
CREATE INDEX payroll_payment_lot_idx ON payroll_payment (tenant_id, lot_id, created_at) WHERE lot_id IS NOT NULL;
GRANT INSERT (lot_id) ON payroll_payment TO bba_app;

-- ---- the salary row of a held case (UC-PRL-077, outcome SUELDO_ANTERIOR) -----------------------------------------------------------
-- A case's outcome takes the previous salary for this run only: a CASO row, dated like the salary it overrides, tied to its case. Two rows of
-- one file may now share valid_from; the later created wins (BR-PRL-020's reader orders by valid_from, then created_at). RECONCILE.md section
-- 9 item 5: this changes a unique key of money-related data and needs the user's go before merge.
ALTER TABLE payroll_salary DROP CONSTRAINT payroll_salary_kind_ck;
ALTER TABLE payroll_salary ADD CONSTRAINT payroll_salary_kind_ck CHECK (kind IN ('INGRESO', 'CAMBIO', 'CASO')) NOT VALID;
ALTER TABLE payroll_salary VALIDATE CONSTRAINT payroll_salary_kind_ck;
ALTER TABLE payroll_salary ADD COLUMN held_case_id uuid;
ALTER TABLE payroll_salary ADD CONSTRAINT payroll_salary_case_fk FOREIGN KEY (tenant_id, held_case_id) REFERENCES payroll_held_case (tenant_id, id);
ALTER TABLE payroll_salary ADD CONSTRAINT payroll_salary_case_ck CHECK ((kind = 'CASO') = (held_case_id IS NOT NULL)) NOT VALID;
ALTER TABLE payroll_salary VALIDATE CONSTRAINT payroll_salary_case_ck;
ALTER TABLE payroll_salary DROP CONSTRAINT payroll_salary_file_from_uq;
ALTER TABLE payroll_salary ADD CONSTRAINT payroll_salary_file_from_uq UNIQUE (tenant_id, payroll_employee_id, valid_from, created_at);
-- A CAMBIO and an INGRESO still never share a date: the old key survives for them.
CREATE UNIQUE INDEX payroll_salary_file_date_uq ON payroll_salary (tenant_id, payroll_employee_id, valid_from) WHERE kind <> 'CASO';
CREATE INDEX payroll_salary_case_idx ON payroll_salary (tenant_id, held_case_id) WHERE held_case_id IS NOT NULL;
GRANT INSERT (held_case_id) ON payroll_salary TO bba_app;

-- ---- append-only (no UPDATE grant; deletes refused except the snapshot's, above) and tenant isolation ------------------------------------------------------------------------------------------------
CREATE FUNCTION payroll_run_recipient_delete_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  st text;
BEGIN
  SELECT status INTO st FROM public.payroll_run WHERE tenant_id = OLD.tenant_id AND id = OLD.run_id FOR SHARE;
  IF st IS DISTINCT FROM 'BORRADOR' THEN
    RAISE EXCEPTION 'payroll_run_recipient: the snapshot is replaced only while its run is BORRADOR (BR-PRL-051)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN OLD;
END
$$;
CREATE TRIGGER payroll_run_recipient_delete_tg BEFORE DELETE ON payroll_run_recipient
  FOR EACH ROW EXECUTE FUNCTION payroll_run_recipient_delete_guard();
CREATE TRIGGER payroll_run_recipient_no_truncate_tg BEFORE TRUNCATE ON payroll_run_recipient FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER payroll_lot_line_no_delete_tg BEFORE DELETE ON payroll_lot_line FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_lot_line_no_truncate_tg BEFORE TRUNCATE ON payroll_lot_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER payroll_lot_no_delete_tg BEFORE DELETE ON payroll_lot FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_lot_no_truncate_tg BEFORE TRUNCATE ON payroll_lot FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER payroll_held_case_no_delete_tg BEFORE DELETE ON payroll_held_case FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_held_case_no_truncate_tg BEFORE TRUNCATE ON payroll_held_case FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER payroll_held_case_line_no_delete_tg BEFORE DELETE ON payroll_held_case_line FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_held_case_line_no_truncate_tg BEFORE TRUNCATE ON payroll_held_case_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER payroll_run_maker_no_delete_tg BEFORE DELETE ON payroll_run_maker FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_run_maker_no_truncate_tg BEFORE TRUNCATE ON payroll_run_maker FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_run_recipient ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_recipient FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_recipient_isolation ON payroll_run_recipient
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_lot ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_lot FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_lot_isolation ON payroll_lot
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_lot_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_lot_line FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_lot_line_isolation ON payroll_lot_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_held_case ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_held_case FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_held_case_isolation ON payroll_held_case
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_held_case_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_held_case_line FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_held_case_line_isolation ON payroll_held_case_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_run_maker ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_maker FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_maker_isolation ON payroll_run_maker
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE payroll_run FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_payment FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_salary FORCE ROW LEVEL SECURITY;

-- ---- grants ---------------------------------------------------------------------------------------------------------------------------
GRANT SELECT, DELETE ON payroll_run_recipient TO bba_app;
GRANT INSERT (tenant_id, run_id, payroll_employee_id, method, bank_name, account_type, account_number, net, created_at, created_by)
  ON payroll_run_recipient TO bba_app;
-- The snapshot is written by the submission and never updated (no UPDATE grant). A return to BORRADOR and a new submission replace it: the
-- application deletes the run's rows, which the guard below allows only while the run is BORRADOR (a return clears it first).
GRANT SELECT ON payroll_lot TO bba_app;
GRANT INSERT (id, tenant_id, run_id, number, sequence, status, amount, bank_account_id, created_at, created_by, updated_at, updated_by, version)
  ON payroll_lot TO bba_app;
GRANT UPDATE (status, bank_account_id, updated_at, updated_by, version) ON payroll_lot TO bba_app;
GRANT SELECT ON payroll_lot_line TO bba_app;
GRANT INSERT (tenant_id, lot_id, payroll_employee_id, source, held_case_id, method, bank_name, account_type, account_number, net,
              created_at, created_by) ON payroll_lot_line TO bba_app;
GRANT SELECT ON payroll_held_case TO bba_app;
GRANT INSERT (id, tenant_id, run_id, payroll_employee_id, stage, note, marked_by, marked_at, created_at, updated_at, updated_by, version)
  ON payroll_held_case TO bba_app;
GRANT UPDATE (stage, removed_by, removed_at, round_id, sent_by, sent_at, outcome, answer_note, answered_by, answered_at, ask_note, asked_by,
              asked_at, released_by, released_at, final_net, updated_at, updated_by, version) ON payroll_held_case TO bba_app;
GRANT SELECT ON payroll_held_case_line TO bba_app;
GRANT INSERT (tenant_id, held_case_id, line_no, payroll_employee_id, concept, quantity, amount, branch_id, cost_centre_id,
              business_line_id, project_id, adjust_reason, salary_changed) ON payroll_held_case_line TO bba_app;
GRANT SELECT ON payroll_run_maker TO bba_app;
GRANT INSERT (tenant_id, run_id, user_id, source, created_at) ON payroll_run_maker TO bba_app;

-- ---- the one predicate for "posted" (BR-PRL-031) -----------------------------------------------------------------------------------------
-- payroll_posted_line: the lines the books hold. (a) The lines of a legacy or zero-net run (an entry of its own: CERRADA, or PAGADA reached
-- from it) and of a paid advance (which never has an entry of its own); (b) for every PAGADO lot of a run paid by lots, the lines of the lot's
-- employees, from the run or from the released case. security_invoker: it is read as the caller, so the tenant policies of the three tables
-- apply to it; it is never granted past SELECT.
CREATE VIEW payroll_posted_line WITH (security_invoker = true) AS
SELECT l.tenant_id, l.run_id, NULL::uuid AS lot_id, l.line_no, l.payroll_employee_id, l.concept, l.quantity, l.amount, l.branch_id,
       l.cost_centre_id, l.business_line_id, l.project_id, l.adjust_reason, l.salary_changed
  FROM payroll_run_line l
  JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id
 WHERE r.status IN ('CERRADA', 'PAGADA') AND (r.entry_id IS NOT NULL OR r.kind = 'ANTICIPO')
UNION ALL
SELECT l.tenant_id, l.run_id, x.lot_id, l.line_no, l.payroll_employee_id, l.concept, l.quantity, l.amount, l.branch_id,
       l.cost_centre_id, l.business_line_id, l.project_id, l.adjust_reason, l.salary_changed
  FROM payroll_lot_line x
  JOIN payroll_lot t ON t.tenant_id = x.tenant_id AND t.id = x.lot_id
  JOIN payroll_run r ON r.tenant_id = t.tenant_id AND r.id = t.run_id
  JOIN payroll_run_line l ON l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.payroll_employee_id = x.payroll_employee_id
 WHERE t.status = 'PAGADO' AND x.source = 'RUN' AND r.kind <> 'ANTICIPO' AND r.entry_id IS NULL
UNION ALL
SELECT c.tenant_id, t.run_id, x.lot_id, c.line_no, c.payroll_employee_id, c.concept, c.quantity, c.amount, c.branch_id,
       c.cost_centre_id, c.business_line_id, c.project_id, c.adjust_reason, c.salary_changed
  FROM payroll_lot_line x
  JOIN payroll_lot t ON t.tenant_id = x.tenant_id AND t.id = x.lot_id
  JOIN payroll_held_case_line c ON c.tenant_id = x.tenant_id AND c.held_case_id = x.held_case_id
 WHERE t.status = 'PAGADO' AND x.source = 'CASE';
GRANT SELECT ON payroll_posted_line TO bba_app;
