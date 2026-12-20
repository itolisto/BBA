-- Payment lots, held cases and the makers' bar: T-PRL-RUN RUN-1 (V338:Q5, Q10, Q11, Q16), 2026-12-19. Owning module: payroll (package prl).
-- Implements BR-PRL-030/031/032/033/040 (revised: no month-end close, an approved run is paid by lots), BR-PRL-051 (a lot and the recipients'
-- snapshot), BR-PRL-052 (a held case), BR-PRL-053 (the makers' bar); UC-PRL-021, 022, 023, 025, 026, 029, 074..080; UC-PRL-049 is retired.
--
-- The file has two parts: the tables, columns, checks, view and salary key (with the refusal first); then the guards and proofs restated whole
-- from their newest text (each header names its source file).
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
--
-- Lock order (one for everything that moves a lot; PayrollLotService.lockLotsOf): the period FOR NO KEY UPDATE, the run FOR NO KEY UPDATE, the run's
-- held cases one at a time, the run's lots FOR NO KEY UPDATE in id order, the employees of the lines in id order, the loans and applications, the
-- bank account, the bank references, the posting. A lot's payment, the void of that payment, a case's release and the drop of the lots by a return
-- all take them so. The guards below read the run and the lot FOR SHARE only as the last reader of rows the application already holds.
--
-- What the database proves of the entries a lot posts (BR-PRL-031, BR-PRL-041): payroll_lot_entry_lines is the one home of the expected lines (the
-- service posts what it answers); the payment's NOM is proved against it in payroll_payment_agrees (every debit and credit line, account and
-- dimensions, and the bank's credits), the lot's PROV (and a zero lot's one entry) in payroll_lot_entry_agrees, both through
-- payroll_lot_entry_matches; the run-level entry of a zero-net run keeps payroll_run_entry_agrees. PROV and NOM post once per lot: exactly one
-- live entry per paid lot, none for a lot not paid.
--
-- Standard columns: payroll_run_recipient, payroll_lot_line, payroll_held_case_line and payroll_run_maker are written once with their parent and never
-- updated (payroll_written_once_guard; no version, updated_at or updated_by), each with its own who and when (created_at, created_by). payroll_lot
-- and payroll_held_case are resources and carry the full set.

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
  -- The send of the mark to the accountant is the approval's (sent_by); the round (BR-APR-001, subject PAYROLL_HELD_CASE) opens with the answer.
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
  CONSTRAINT payroll_held_case_sent_ck CHECK ((sent_by IS NULL) = (sent_at IS NULL) AND (round_id IS NULL OR sent_by IS NOT NULL)),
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
CREATE FUNCTION payroll_held_case_line_delete_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  st text;
BEGIN
  SELECT stage INTO st FROM public.payroll_held_case WHERE tenant_id = OLD.tenant_id AND id = OLD.held_case_id FOR SHARE;
  IF st IS DISTINCT FROM 'CONTABILIDAD' THEN
    RAISE EXCEPTION 'payroll_held_case_line: the lines are replaced only while the case is with the accountant (BR-PRL-052)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN OLD;
END
$$;
CREATE TRIGGER payroll_held_case_line_delete_tg BEFORE DELETE ON payroll_held_case_line
  FOR EACH ROW EXECUTE FUNCTION payroll_held_case_line_delete_guard();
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
GRANT UPDATE (status, amount, bank_account_id, updated_at, updated_by, version) ON payroll_lot TO bba_app;
GRANT SELECT ON payroll_lot_line TO bba_app;
GRANT INSERT (tenant_id, lot_id, payroll_employee_id, source, held_case_id, method, bank_name, account_type, account_number, net,
              created_at, created_by) ON payroll_lot_line TO bba_app;
GRANT SELECT ON payroll_held_case TO bba_app;
GRANT INSERT (id, tenant_id, run_id, payroll_employee_id, stage, note, marked_by, marked_at, created_at, updated_at, updated_by, version)
  ON payroll_held_case TO bba_app;
GRANT UPDATE (stage, removed_by, removed_at, round_id, sent_by, sent_at, outcome, answer_note, answered_by, answered_at, ask_note, asked_by,
              asked_at, released_by, released_at, final_net, updated_at, updated_by, version) ON payroll_held_case TO bba_app;
GRANT SELECT, DELETE ON payroll_held_case_line TO bba_app;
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

-- =====================================================================================================================================
-- PART 2: the guards and the checks restated whole from their newest text (each one's header names the file it was copied from)
-- =====================================================================================================================================

-- payroll_lot_lines: the lines of a lot's employees, whichever the lot's status: the run's own lines for a line of source RUN, the held
-- case's stored lines for a line of source CASE. The proofs of the payment and of the lot read the lot through it (BR-PRL-051).
CREATE FUNCTION payroll_lot_lines(p_tenant uuid, p_lot uuid)
RETURNS TABLE (payroll_employee_id uuid, concept text, quantity bigint, amount bigint, branch_id uuid, cost_centre_id uuid,
               business_line_id uuid, project_id uuid)
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT l.payroll_employee_id, l.concept, l.quantity, l.amount, l.branch_id, l.cost_centre_id, l.business_line_id, l.project_id
    FROM public.payroll_lot t
    JOIN public.payroll_lot_line x ON x.tenant_id = t.tenant_id AND x.lot_id = t.id AND x.source = 'RUN'
    JOIN public.payroll_run_line l ON l.tenant_id = t.tenant_id AND l.run_id = t.run_id AND l.payroll_employee_id = x.payroll_employee_id
   WHERE t.tenant_id = p_tenant AND t.id = p_lot
  UNION ALL
  SELECT c.payroll_employee_id, c.concept, c.quantity, c.amount, c.branch_id, c.cost_centre_id, c.business_line_id, c.project_id
    FROM public.payroll_lot_line x
    JOIN public.payroll_held_case_line c ON c.tenant_id = x.tenant_id AND c.held_case_id = x.held_case_id
   WHERE x.tenant_id = p_tenant AND x.lot_id = p_lot AND x.source = 'CASE'
$$;
GRANT EXECUTE ON FUNCTION payroll_lot_lines(uuid, uuid) TO bba_app;

-- payroll_lot_entry_lines: THE one home of what a lot posts (BR-PRL-031, BR-PRL-041). It answers the lines of the lot's entry from the lot's
-- own lines (payroll_lot_lines): p_provisions false the NOM's (the net on SALARIES_PAYABLE still there; the payment credits the bank in its
-- place), true the PROV's (the four provisions), null both (a zero lot's one entry). Each line: the system role and the account the company
-- names for it now (null while it names none), one side, and the dimensions it carries (a project only on a debit line; the credit lines
-- carry the employee's branch, cost centre and business line and no project). The lines are summed per role, side and dimensions, never netted
-- across sides, and a sum of 0 drops. The posting service reads its lines from here and the payment's and the lot's proofs
-- (payroll_lot_entry_matches) compare the entry with it, so the two cannot drift apart; PayrollRunEntry.build keeps only the run-level
-- entries (a zero-net run's, a legacy close's), whose proof is payroll_run_entry_agrees. The order is the one PayrollRunEntry wrote.
CREATE FUNCTION payroll_lot_entry_lines(p_tenant uuid, p_lot uuid, p_provisions boolean)
RETURNS TABLE (role text, account_id uuid, debit bigint, credit bigint, branch_id uuid, cost_centre_id uuid, business_line_id uuid,
               project_id uuid)
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH sums AS (
    SELECT q.concept, q.branch_id, q.cost_centre_id, q.business_line_id, q.project_id, sum(q.amount) AS amount
      FROM public.payroll_lot_lines(p_tenant, p_lot) q
     WHERE p_provisions IS NULL
        OR (q.concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION')) = p_provisions
     GROUP BY q.concept, q.branch_id, q.cost_centre_id, q.business_line_id, q.project_id),
  debit_role(concept, role) AS (VALUES
    ('SALARIO', 'PAYROLL_SALARIES'), ('AUSENCIA', 'PAYROLL_SALARIES'), ('RELEVO_ORDINARIO', 'PAYROLL_SALARIES'),
    ('HORAS_EXTRA', 'PAYROLL_SALARIES'), ('HORAS_DOBLES', 'PAYROLL_SALARIES'), ('AJUSTE', 'PAYROLL_SALARIES'),
    ('VACACION', 'PROVISION_VACATION'), ('BONIFICACION', 'PAYROLL_INCENTIVE_BONUS'), ('COMISION', 'PAYROLL_COMMISSIONS'),
    ('BONO_EXTRA', 'PAYROLL_INCENTIVE_BONUS'), ('INCENTIVO_PRODUCTIVIDAD', 'PAYROLL_INCENTIVE_BONUS'),
    ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO'), ('BONO14_PAGO', 'PROVISION_BONO14'),
    ('IGSS_PATRONAL', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'), ('INTECAP', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'),
    ('IRTRA', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'), ('PROVISION_AGUINALDO', 'PAYROLL_AGUINALDO'),
    ('PROVISION_BONO14', 'PAYROLL_BONO14'), ('PROVISION_SEVERANCE', 'PAYROLL_SEVERANCE'), ('PROVISION_VACATION', 'PAYROLL_VACATION')),
  credit_role(concept, role) AS (VALUES
    ('IGSS_LABORAL', 'IGSS_EMPLOYEE_PAYABLE'), ('ISR', 'ISR_SALARIES_WITHHELD'), ('IGSS_PATRONAL', 'IGSS_EMPLOYER_PAYABLE'),
    ('INTECAP', 'IGSS_EMPLOYER_PAYABLE'), ('IRTRA', 'IRTRA_PAYABLE'), ('PROVISION_AGUINALDO', 'PROVISION_AGUINALDO'),
    ('PROVISION_BONO14', 'PROVISION_BONO14'), ('PROVISION_SEVERANCE', 'PROVISION_SEVERANCE'),
    ('PROVISION_VACATION', 'PROVISION_VACATION'), ('ANTICIPO_APLICADO', 'PAYROLL_ADVANCES'), ('PRESTAMO_ABONO', 'EMPLOYEE_LOANS'),
    ('CUOTA_ASOCIACION', 'ASSOCIATION_FEES_PAYABLE')),
  parts AS (
    -- BR-PRL-036: the application netted (-A) takes from the debit of the payment line on the same role and dimensions.
    SELECT CASE WHEN (SELECT r.kind FROM public.payroll_lot t JOIN public.payroll_run r ON r.tenant_id = t.tenant_id AND r.id = t.run_id
                       WHERE t.tenant_id = p_tenant AND t.id = p_lot) = 'BONO14' THEN 'PROVISION_BONO14' ELSE 'PROVISION_AGUINALDO' END AS role,
           false AS is_credit, s.branch_id, s.cost_centre_id, s.business_line_id, s.project_id, s.amount
      FROM sums s WHERE s.concept = 'APLICACION_NETEADA'
    UNION ALL
    SELECT d.role, false, s.branch_id, s.cost_centre_id, s.business_line_id, s.project_id, s.amount
      FROM sums s JOIN debit_role d ON d.concept = s.concept
    UNION ALL
    SELECT c.role, true, s.branch_id, s.cost_centre_id, s.business_line_id, NULL::uuid, s.amount
      FROM sums s JOIN credit_role c ON c.concept = s.concept
    UNION ALL
    SELECT 'SALARIES_PAYABLE', true, s.branch_id, s.cost_centre_id, s.business_line_id, NULL::uuid,
           CASE WHEN s.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
                                   'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'AGUINALDO_PAGO', 'BONO14_PAGO',
                                   'APLICACION_NETEADA', 'AJUSTE', 'ANTICIPO') THEN s.amount
                WHEN s.concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -s.amount
                ELSE 0 END
      FROM sums s),
  total AS (
    SELECT p.role, p.is_credit, p.branch_id, p.cost_centre_id, p.business_line_id, p.project_id, sum(p.amount) AS amount
      FROM parts p GROUP BY p.role, p.is_credit, p.branch_id, p.cost_centre_id, p.business_line_id, p.project_id
    HAVING sum(p.amount) <> 0)
  SELECT t.role, a.account_id,
         CASE WHEN t.is_credit THEN 0 ELSE t.amount END, CASE WHEN t.is_credit THEN t.amount ELSE 0 END,
         t.branch_id, t.cost_centre_id, t.business_line_id, t.project_id
    FROM total t
    LEFT JOIN public.system_account a ON a.tenant_id = p_tenant AND a.role = t.role
   ORDER BY t.is_credit,
            array_position(ARRAY['PAYROLL_SALARIES', 'PAYROLL_COMMISSIONS', 'PAYROLL_INCENTIVE_BONUS', 'PAYROLL_EMPLOYER_CONTRIBUTIONS',
                                 'PAYROLL_AGUINALDO', 'PAYROLL_BONO14', 'PAYROLL_SEVERANCE', 'PAYROLL_VACATION', 'PROVISION_AGUINALDO',
                                 'PROVISION_BONO14', 'PROVISION_VACATION', 'SALARIES_PAYABLE', 'IGSS_EMPLOYEE_PAYABLE',
                                 'ISR_SALARIES_WITHHELD', 'IGSS_EMPLOYER_PAYABLE', 'IRTRA_PAYABLE', 'PROVISION_SEVERANCE',
                                 'PAYROLL_ADVANCES', 'EMPLOYEE_LOANS', 'ASSOCIATION_FEES_PAYABLE'], t.role),
            t.branch_id NULLS FIRST, t.cost_centre_id NULLS FIRST, t.business_line_id NULLS FIRST, t.project_id NULLS FIRST
$$;
GRANT EXECUTE ON FUNCTION payroll_lot_entry_lines(uuid, uuid, boolean) TO bba_app;

-- payroll_xid_is_ours: whether a row's xmin belongs to the transaction in progress or to one of its subtransactions. A row written under a SAVEPOINT
-- carries the subtransaction's xid, which is never pg_current_xact_id(); but an xid still in progress that this session can see is its own (a row of
-- another session's open transaction is invisible), and pg_xact_status answers 'in progress' for the current transaction's subtransactions, released or
-- not. Every xid of the transaction is the top-level one or above it (a subtransaction takes its xid after the transaction's), so the 32-bit xmin is
-- widened by its offset above pg_current_xact_id(): an xmin behind it, a frozen one included, is never ours and asks nothing; an offset beyond 2^24
-- xids (more than a transaction's subtransactions can take) is not asked either, so pg_xact_status never meets an xid of the future (db-reviewer).
CREATE FUNCTION payroll_xid_is_ours(p_xmin xid) RETURNS boolean
LANGUAGE sql VOLATILE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT coalesce((SELECT pg_xact_status((c.cur + d.v)::text::xid8) = 'in progress'
                     FROM (SELECT pg_current_xact_id()::text::bigint AS cur) c,
                          LATERAL (SELECT ((p_xmin::text::bigint - c.cur % 4294967296) + 4294967296) % 4294967296 AS v) d
                    WHERE d.v < 16777216), false)
$$;
GRANT EXECUTE ON FUNCTION payroll_xid_is_ours(xid) TO bba_app;

-- payroll_lot_entry_matches: whether the lines of entry p_entry are exactly what payroll_lot_entry_lines answers for the lot (without the net on
-- SALARIES_PAYABLE when p_provisions is false: the bank's credits, of p_bank and the amounts p_bank_amounts, stand in its place), account,
-- side, amount and every dimension, as a multiset in both directions. The accounts are compared while the entry's lines were written by this
-- transaction or one of its subtransactions (the posting itself, under a SAVEPOINT too: payroll_xid_is_ours); afterwards (a void, a later proof) the company may have named another account for a role and the lines,
-- which are never updated, keep the one they were posted with, so only side, amount and dimensions are compared.
CREATE FUNCTION payroll_lot_entry_matches(p_tenant uuid, p_entry uuid, p_lot uuid, p_provisions boolean, p_bank uuid, p_bank_amounts bigint[])
RETURNS boolean
LANGUAGE sql VOLATILE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH fresh AS (
    SELECT EXISTS (SELECT 1 FROM public.journal_entry_line j
                    WHERE j.tenant_id = p_tenant AND j.entry_id = p_entry AND public.payroll_xid_is_ours(j.xmin)) AS yes),
  want AS (
    SELECT CASE WHEN (SELECT yes FROM fresh) THEN e.account_id END AS account_id, e.debit, e.credit, e.branch_id, e.cost_centre_id,
           e.business_line_id, e.project_id
      FROM public.payroll_lot_entry_lines(p_tenant, p_lot, p_provisions) e
     WHERE p_provisions IS DISTINCT FROM false OR e.role <> 'SALARIES_PAYABLE'
    UNION ALL
    SELECT CASE WHEN (SELECT yes FROM fresh) THEN p_bank END, 0::bigint, v, NULL::uuid, NULL::uuid, NULL::uuid, NULL::uuid
      FROM unnest(coalesce(p_bank_amounts, '{}'::bigint[])) v),
  have AS (
    SELECT CASE WHEN (SELECT yes FROM fresh) THEN j.account_id END AS account_id, j.debit, j.credit, j.branch_id, j.cost_center_id,
           j.business_line_id, j.project_id
      FROM public.journal_entry_line j WHERE j.tenant_id = p_tenant AND j.entry_id = p_entry)
  SELECT NOT EXISTS (SELECT * FROM (SELECT * FROM want EXCEPT ALL SELECT * FROM have) a)
     AND NOT EXISTS (SELECT * FROM (SELECT * FROM have EXCEPT ALL SELECT * FROM want) b)
$$;
GRANT EXECUTE ON FUNCTION payroll_lot_entry_matches(uuid, uuid, uuid, boolean, uuid, bigint[]) TO bba_app;
-- payroll_run_guard, restated whole from V20261214510200__prl_advance_mode (the newest text). Moves of T-PRL-RUN RUN-1 (BR-PRL-030..033,
-- BR-PRL-051): the submission needs the recipients' snapshot; APROBADA to CERRADA is the zero-net run's only (its approver the closer);
-- APROBADA to APROBADA sets the run's bank (the first lot's payment); APROBADA to BORRADOR is the return with the round already APPROVED;
-- APROBADA to PAGADA happens when every lot is paid and no held case is open, and PAGADA to APROBADA when a lot is to be paid again; a void
-- of an APROBADA run waits for its lots to be dropped; the legacy CERRADA run is paid and unpaid as built. Every clause of the earlier text
-- that is not named is kept.
CREATE OR REPLACE FUNCTION payroll_run_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
  r  record;
  a  record;
BEGIN
  -- The period, held FOR SHARE: a reopening of it (which takes it FOR NO KEY UPDATE) waits for this write, and this write waits for it.
  SELECT novelty_status, validated_by, validated_at, kind, end_date, period_month INTO p FROM public.payroll_period
   WHERE tenant_id = NEW.tenant_id AND id = NEW.period_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run %: its period does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.period_end <> p.end_date THEN
    RAISE EXCEPTION 'payroll_run %: its end date and frequency are its period''s (BR-PRL-021)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The frequency and the period's kind: an advance sits on Q1; any other run on MES is MENSUAL or MENSUAL_ANTICIPO, off MES it is neither.
  IF NEW.kind = 'ANTICIPO' THEN
    IF p.kind <> 'Q1' OR NEW.frequency <> 'MENSUAL_ANTICIPO' THEN
      RAISE EXCEPTION 'payroll_run %: an advance sits on the first fortnight (Q1) of the MENSUAL_ANTICIPO files (BR-PRL-021)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF (p.kind = 'MES') <> (NEW.frequency IN ('MENSUAL', 'MENSUAL_ANTICIPO')) THEN
    RAISE EXCEPTION 'payroll_run %: its end date and frequency are its period''s (BR-PRL-021)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.version <> 1 OR NEW.round_id IS NOT NULL OR NEW.entry_id IS NOT NULL OR NEW.submitted_by IS NOT NULL
       OR NEW.reviewed_by IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.closed_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a run is inserted BORRADOR at version 1, with no round and no entry (BR-PRL-030)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'ANTICIPO' THEN
      -- An advance reads no novelty: no validated period, no stamp. Once the month is settled whole (a live settlement exists) it is too late.
      IF NEW.validated_by IS NOT NULL OR NEW.validated_at IS NOT NULL THEN
        RAISE EXCEPTION 'payroll_run %: an advance carries no validation (BR-PRL-021)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM public.payroll_run s JOIN public.payroll_period sp ON sp.tenant_id = s.tenant_id AND sp.id = s.period_id
                  WHERE s.tenant_id = NEW.tenant_id AND s.kind = 'ORDINARIA' AND s.frequency = 'MENSUAL_ANTICIPO'
                    AND sp.period_month = p.period_month
                    AND s.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')) THEN
        RAISE EXCEPTION 'payroll_run %: the month has a live settlement already, so it takes no advance (BR-PRL-021)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      IF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at THEN
        RAISE EXCEPTION 'payroll_run %: a run copies the validation of its period, which must be VALIDADO (BR-PRL-030)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.prepared_by = NEW.validated_by THEN
        RAISE EXCEPTION 'payroll_run %: whoever validated the novedades does not prepare the run (BR-PRL-030)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    IF NEW.kind <> 'ANTICIPO' AND NEW.bank_account_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a run''s bank is fixed by its first lot''s payment (BR-PRL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.payroll_run_advance_tie(NEW.tenant_id, NEW.number, NEW.kind, NEW.frequency, NEW.advance_run_id, p.period_month);
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.period_id <> OLD.period_id
     OR NEW.kind <> OLD.kind OR NEW.frequency <> OLD.frequency OR NEW.prepared_by <> OLD.prepared_by
     OR NEW.advance_run_id IS DISTINCT FROM OLD.advance_run_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_run %: its number, period, kind, frequency, advance, preparer and creation never change', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_run %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR' THEN
    -- A recomputation: the period is validated now, and the run takes that validation (an advance takes none).
    IF NEW.kind = 'ANTICIPO' THEN
      IF NEW.validated_by IS NOT NULL OR NEW.validated_at IS NOT NULL OR NEW.updated_by IS DISTINCT FROM NEW.prepared_by THEN
        RAISE EXCEPTION 'payroll_run %: an advance is recomputed by its preparer and carries no validation (BR-PRL-021)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at
       OR NEW.validated_by = NEW.prepared_by OR NEW.updated_by IS DISTINCT FROM NEW.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: recomputed by its preparer, on its period''s current validation (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.payroll_run_advance_tie(NEW.tenant_id, NEW.number, NEW.kind, NEW.frequency, NEW.advance_run_id, p.period_month);
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.submitted_by IS DISTINCT FROM OLD.submitted_by OR NEW.entry_id IS NOT NULL
       OR NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
       OR NEW.closed_by IS DISTINCT FROM OLD.closed_by OR NEW.closed_at IS DISTINCT FROM OLD.closed_at
       OR NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id THEN
      RAISE EXCEPTION 'payroll_run %: a recomputation changes the figures only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The run's accounts: the bank is set and cleared only by a lot's payment (the move APROBADA to APROBADA, below); the advance's account is
  -- set while the draft is prepared (RUN-2) and never after. Every other move keeps both as they were (security review, 2026-12-19).
  IF NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id AND NOT (OLD.status = 'APROBADA' AND NEW.status = 'APROBADA') THEN
    RAISE EXCEPTION 'payroll_run %: its bank is set and cleared by a lot''s payment only (BR-PRL-051)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.advance_account_id IS DISTINCT FROM OLD.advance_account_id AND NOT (OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR') THEN
    RAISE EXCEPTION 'payroll_run %: its advance account is set while the draft is prepared only (BR-PRL-021)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- Every other move keeps the figures and the stamp as they were.
  IF NEW.gross <> OLD.gross OR NEW.deductions <> OLD.deductions OR NEW.net <> OLD.net OR NEW.employer_cost <> OLD.employer_cost
     OR NEW.provisions <> OLD.provisions OR NEW.employee_count <> OLD.employee_count OR NEW.line_count <> OLD.line_count
     OR NEW.validated_by IS DISTINCT FROM OLD.validated_by OR NEW.validated_at IS DISTINCT FROM OLD.validated_at
     OR NEW.pending_keys <> OLD.pending_keys THEN
    RAISE EXCEPTION 'payroll_run %: a run''s figures and validation change only by a recomputation of its draft (BR-PRL-030)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The round, its submitter, the review, the approval and the close are set by their own move only.
  IF NOT (OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION') AND NEW.submitted_by IS DISTINCT FROM OLD.submitted_by THEN
    RAISE EXCEPTION 'payroll_run %: its submitter is set by its submission only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION') AND NEW.round_id IS DISTINCT FROM OLD.round_id THEN
    RAISE EXCEPTION 'payroll_run %: a run keeps its round until it is submitted again', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'EN_REVISION' AND NEW.status = 'VALIDADA') AND NOT (OLD.status IN ('EN_REVISION', 'VALIDADA', 'APROBADA') AND NEW.status = 'BORRADOR')
     AND (NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at) THEN
    RAISE EXCEPTION 'payroll_run %: its review is set by its review only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'VALIDADA' AND NEW.status = 'APROBADA') AND NOT (OLD.status = 'APROBADA' AND NEW.status = 'BORRADOR')
     AND (NEW.approved_by IS DISTINCT FROM OLD.approved_by OR NEW.approved_at IS DISTINCT FROM OLD.approved_at) THEN
    RAISE EXCEPTION 'payroll_run %: its approval is set by its approval only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'APROBADA' AND NEW.status = 'CERRADA')
     AND (NEW.closed_by IS DISTINCT FROM OLD.closed_by OR NEW.closed_at IS DISTINCT FROM OLD.closed_at) THEN
    RAISE EXCEPTION 'payroll_run %: its close is set by its close only', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION' THEN
    IF NEW.kind <> 'ANTICIPO' AND (p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at) THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status, step_count INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF r.subject_type IS DISTINCT FROM 'PAYROLL' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR r.step_count IS DISTINCT FROM 2
       OR NEW.round_id IS NOT DISTINCT FROM OLD.round_id
       OR NOT EXISTS (SELECT 1 FROM public.approval_step s WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id
                       AND s.kind = 'SUBMIT' AND s.actor_id = NEW.submitted_by) THEN
      RAISE EXCEPTION 'payroll_run %: submitted on a new two-step PAYROLL round of its own, open and submitted by its submitter (BR-PRL-030)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NOT NULL OR NEW.reviewed_by IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.closed_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a submission has no entry, reviewer, approver or closer', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PRL-051: the recipients' snapshot is taken with the submission, one row for each employee of the run's lines and no other.
    IF EXISTS (SELECT 1 FROM (SELECT DISTINCT payroll_employee_id FROM public.payroll_run_line
                               WHERE tenant_id = NEW.tenant_id AND run_id = NEW.id) f
                WHERE NOT EXISTS (SELECT 1 FROM public.payroll_run_recipient q WHERE q.tenant_id = NEW.tenant_id AND q.run_id = NEW.id
                                   AND q.payroll_employee_id = f.payroll_employee_id))
       OR EXISTS (SELECT 1 FROM public.payroll_run_recipient q WHERE q.tenant_id = NEW.tenant_id AND q.run_id = NEW.id
                   AND NOT EXISTS (SELECT 1 FROM public.payroll_run_line l WHERE l.tenant_id = NEW.tenant_id AND l.run_id = NEW.id
                                    AND l.payroll_employee_id = q.payroll_employee_id)) THEN
      RAISE EXCEPTION 'payroll_run %: submitted with the recipients'' snapshot of its employees (BR-PRL-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- A settlement is submitted once the month's advance is paid and netted (BR-PRL-021).
    PERFORM public.payroll_run_advance_tie(NEW.tenant_id, NEW.number, NEW.kind, NEW.frequency, NEW.advance_run_id, p.period_month);
  ELSIF OLD.status = 'EN_REVISION' AND NEW.status = 'VALIDADA' THEN
    IF NEW.kind <> 'ANTICIPO' AND (p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at) THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.closed_by IS NOT NULL
       OR NEW.reviewed_by IS NULL OR NEW.reviewed_at IS NULL THEN
      RAISE EXCEPTION 'payroll_run %: reviewed on its own round, with its reviewer and no entry, approver or closer (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    SELECT s.actor_id INTO a FROM public.approval_step s
     WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id AND s.kind = 'VALIDATE' ORDER BY s.id LIMIT 1;
    IF r.status IS DISTINCT FROM 'OPEN' OR a.actor_id IS DISTINCT FROM NEW.reviewed_by THEN
      RAISE EXCEPTION 'payroll_run %: VALIDADA only with its open round holding the validation of its reviewer (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.reviewed_by = NEW.prepared_by OR NEW.reviewed_by = NEW.validated_by THEN
      RAISE EXCEPTION 'payroll_run %: its reviewer is neither its preparer nor its period''s validator (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'VALIDADA' AND NEW.status = 'APROBADA' THEN
    IF NEW.kind <> 'ANTICIPO' AND (p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at) THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL OR NEW.closed_by IS NOT NULL
       OR NEW.approved_by IS NULL OR NEW.approved_at IS NULL THEN
      RAISE EXCEPTION 'payroll_run %: approved on its own round, with its approver and no entry or closer (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    SELECT s.actor_id INTO a FROM public.approval_step s
     WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id AND s.kind = 'APPROVE' ORDER BY s.id LIMIT 1;
    IF r.status IS DISTINCT FROM 'APPROVED' OR a.actor_id IS DISTINCT FROM NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: APROBADA only with its round approved by its approver (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.approved_by = NEW.prepared_by OR NEW.approved_by = NEW.validated_by OR NEW.approved_by IS NOT DISTINCT FROM NEW.reviewed_by THEN
      RAISE EXCEPTION 'payroll_run %: its approver is neither its preparer, its reviewer nor its period''s validator (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('EN_REVISION', 'VALIDADA') AND NEW.status = 'BORRADOR' THEN
    -- A return (BR-PRL-030): the round is rejected, and the review it had is cleared with it.
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR r.status IS DISTINCT FROM 'REJECTED' OR NEW.entry_id IS NOT NULL
       OR NEW.reviewed_by IS NOT NULL OR NEW.reviewed_at IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: back to BORRADOR only with its round rejected and its review cleared (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a discard changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'CERRADA' THEN
    -- T-PRL-RUN RUN-1 (V338:Q5; V338 L35968): there is no month-end close any more. The one run that still closes is a run whose total net
    -- is 0: it posts its one PL at its approval and ends CERRADA, its approver the closer. Every other run is paid by lots (BR-PRL-051).
    IF NEW.kind = 'ANTICIPO' THEN
      RAISE EXCEPTION 'payroll_run %: an advance is never closed: it has no run entry (BR-PRL-031)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.net <> 0 OR EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id) THEN
      RAISE EXCEPTION 'payroll_run %: only a run whose net is 0 and that has no lot is closed (BR-PRL-031)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NULL OR NEW.closed_by IS NULL OR NEW.closed_at IS NULL OR NEW.round_id IS DISTINCT FROM OLD.round_id
       OR NEW.approved_by IS DISTINCT FROM OLD.approved_by OR NEW.closed_by IS DISTINCT FROM NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: closed with its entry, its approver the closer, on its approved round (BR-PRL-031)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'payroll_run %: CERRADA only on its approved round (BR-PRL-030)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'APROBADA' THEN
    -- The first lot's payment fixes the run's bank (set from null only to the bank of a live lot payment of the run); it is cleared when the
    -- last lot payment is voided (never while one is live), and never changes to another account.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by OR NEW.round_id IS DISTINCT FROM OLD.round_id
       OR (OLD.bank_account_id IS NOT NULL AND NEW.bank_account_id IS NOT NULL AND NEW.bank_account_id <> OLD.bank_account_id)
       OR (OLD.bank_account_id IS NULL AND NEW.bank_account_id IS NOT NULL
           AND NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO'
                            AND y.lot_id IS NOT NULL AND y.bank_account_id = NEW.bank_account_id))
       OR (OLD.bank_account_id IS NOT NULL AND NEW.bank_account_id IS NULL
           AND EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO'
                        AND y.lot_id IS NOT NULL)) THEN
      RAISE EXCEPTION 'payroll_run %: an approved run changes only its bank, set to the bank of a lot payment and cleared with none (BR-PRL-051)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'BORRADOR' THEN
    -- A return from APROBADA (UC-PRL-023, BR-PRL-030): its round is already APPROVED (the engine's rejection is not used), its lots are dropped
    -- and none is paid, no held case is live, nothing was posted; the reviewer and approver stamps are cleared.
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR r.status IS DISTINCT FROM 'APPROVED' OR NEW.entry_id IS NOT NULL
       OR NEW.reviewed_by IS NOT NULL OR NEW.reviewed_at IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.approved_at IS NOT NULL
       OR NEW.bank_account_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: back to BORRADOR only on its approved round, with its review and approval cleared (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status IN ('POR_PAGAR', 'PAGADO'))
       OR EXISTS (SELECT 1 FROM public.payroll_held_case c WHERE c.tenant_id = NEW.tenant_id AND c.run_id = NEW.id AND c.removed_by IS NULL) THEN
      RAISE EXCEPTION 'payroll_run %: a return waits until its lots are dropped and no held case is live (BR-PRL-030, BR-PRL-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'ANULADA' THEN
    -- Voided before any payment: it has no entry and no deductions to undo, and no lot of it is paid (BR-PRL-032).
    IF EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status IN ('POR_PAGAR', 'PAGADO')) THEN
      RAISE EXCEPTION 'payroll_run %: a void waits until its lots are dropped, none paid (BR-PRL-032)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NOT NULL OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a void before the close has no entry and keeps its approval', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever prepared a run cannot void it, the owner role included.
    IF NEW.voided_by IS NOT DISTINCT FROM OLD.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: whoever prepared a run cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CERRADA' AND NEW.status = 'ANULADA' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a void keeps its entry and its approval', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007, BR-PRL-032: whoever prepared a run or closed it (recorded its entry) cannot void it, the owner role included.
    IF NEW.voided_by IS NOT DISTINCT FROM OLD.prepared_by OR NEW.voided_by IS NOT DISTINCT FROM OLD.closed_by THEN
      RAISE EXCEPTION 'payroll_run %: whoever prepared or closed a run cannot void it (BR-APR-007, BR-PRL-032)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CERRADA' AND NEW.status = 'PAGADA' AND NEW.kind <> 'ANTICIPO' THEN
    -- A legacy run (closed before RUN-1, BR-PRL-033): paid by its one live payment, of its whole net, recorded before this move.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                    AND y.status = 'PAGADO' AND y.lot_id IS NULL AND y.amount = NEW.net) THEN
      RAISE EXCEPTION 'payroll_run %: PAGADA only with its live payment of its whole net (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'PAGADA' THEN
    -- BR-PRL-033, BR-PRL-051: paid when its last lot is paid and no held case is open; a zero advance has nothing to pay; an advance approved
    -- before the lots existed is paid whole by its one payment, as built.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id) THEN
      IF NOT EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status = 'PAGADO')
         OR EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status = 'POR_PAGAR')
         OR EXISTS (SELECT 1 FROM public.payroll_held_case c WHERE c.tenant_id = NEW.tenant_id AND c.run_id = NEW.id
                     AND c.removed_by IS NULL AND c.stage <> 'RESUELTA') THEN
        RAISE EXCEPTION 'payroll_run %: PAGADA only once every lot is paid and no held case is open (BR-PRL-033, BR-PRL-051)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.kind = 'ANTICIPO' AND NEW.net = 0 THEN
      NULL;
    ELSIF NEW.kind = 'ANTICIPO' THEN
      IF NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                      AND y.status = 'PAGADO' AND y.lot_id IS NULL AND y.amount = NEW.net) THEN
        RAISE EXCEPTION 'payroll_run %: PAGADA only with its live payment of its whole net (BR-PRL-033)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      RAISE EXCEPTION 'payroll_run %: an approved run is paid by its lots (BR-PRL-051)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PAGADA' AND NEW.status = 'CERRADA' AND NEW.kind <> 'ANTICIPO' AND OLD.entry_id IS NOT NULL THEN
    -- A legacy run's payment voided (UC-PRL-029): back to CERRADA only once its payment is voided, none live.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment''s void changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO')
       OR NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                       AND y.status = 'ANULADO') THEN
      RAISE EXCEPTION 'payroll_run %: back to CERRADA only with its payment voided (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PAGADA' AND NEW.status = 'APROBADA' THEN
    -- The void of a lot's payment (UC-PRL-029): the lot is POR_PAGAR again; an advance approved before the lots existed has its payment voided.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment''s void changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id) THEN
      IF NOT EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status = 'POR_PAGAR') THEN
        RAISE EXCEPTION 'payroll_run %: back to APROBADA only with a lot to pay again (BR-PRL-033)', OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.kind <> 'ANTICIPO' OR EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                                             AND y.status = 'PAGADO')
          OR NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'ANULADO') THEN
      RAISE EXCEPTION 'payroll_run %: back to APROBADA only with its payment voided (BR-PRL-033)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- An advance's payment is not voided while a live settlement nets it (BR-PRL-033, P2): the settlement's rows held FOR SHARE, after the
    -- payment, the run and its period (P1's order), so a settlement being written waits for this void and sees the advance unpaid.
    IF NEW.kind = 'ANTICIPO' THEN
      PERFORM 1 FROM public.payroll_run s
       WHERE s.tenant_id = NEW.tenant_id AND s.advance_run_id = NEW.id
         AND s.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') FOR SHARE;
      IF FOUND THEN
        RAISE EXCEPTION 'payroll_run %: its payment is not voided while a live settlement nets the advance (BR-PRL-033)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_run %: % to % is not a transition of BR-PRL-030', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- payroll_run_payment_agrees (deferred, through payroll_run_check and the lot's and payment's checks), restated whole from
-- V20261212076000__prl_payroll_payment (its only text). A legacy run is PAGADA exactly while its one live payment stands; a run with lots is
-- PAGADA exactly when it has a paid lot, no lot to pay and no held case open; a lot's live payment stands only on a PAGADO lot of an
-- APROBADA or PAGADA run; a zero advance is PAGADA with no payment (BR-PRL-033, BR-PRL-051).
CREATE OR REPLACE FUNCTION payroll_run_payment_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  legacy integer;
  lotpay integer;
  lots   integer;
BEGIN
  SELECT number, kind, status, net, bank_account_id INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment: its run % does not exist', p_run USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) FILTER (WHERE y.lot_id IS NULL), count(*) FILTER (WHERE y.lot_id IS NOT NULL) INTO legacy, lotpay
    FROM public.payroll_payment y WHERE y.tenant_id = p_tenant AND y.run_id = p_run AND y.status = 'PAGADO';
  SELECT count(*) INTO lots FROM public.payroll_lot t WHERE t.tenant_id = p_tenant AND t.run_id = p_run;
  IF legacy > 1 OR (legacy > 0 AND lots > 0) OR (lotpay > 0 AND r.status NOT IN ('APROBADA', 'PAGADA')) THEN
    RAISE EXCEPTION 'payroll_run %: at most one live payment without a lot, and none beside lots (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF lots > 0 AND r.kind <> 'ANTICIPO' THEN
    -- The run's bank is its live lot payments' bank, and only theirs (BR-PRL-051).
    IF EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = p_tenant AND y.run_id = p_run AND y.status = 'PAGADO'
                AND y.lot_id IS NOT NULL AND y.bank_account_id IS DISTINCT FROM r.bank_account_id)
       OR (r.bank_account_id IS NOT NULL AND lotpay = 0) THEN
      RAISE EXCEPTION 'payroll_run %: its bank is the bank of its live lot payments, and none without one (BR-PRL-051)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF lots > 0 THEN
    IF (r.status = 'PAGADA') <> (EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = p_tenant AND t.run_id = p_run AND t.status = 'PAGADO')
                                 AND NOT EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = p_tenant AND t.run_id = p_run
                                                  AND t.status = 'POR_PAGAR')
                                 AND NOT EXISTS (SELECT 1 FROM public.payroll_held_case c WHERE c.tenant_id = p_tenant AND c.run_id = p_run
                                                  AND c.removed_by IS NULL AND c.stage <> 'RESUELTA')
                                 AND r.status IN ('APROBADA', 'PAGADA')) THEN
      RAISE EXCEPTION 'payroll_run %: PAGADA exactly while every lot is paid and no held case is open (BR-PRL-033, BR-PRL-051)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF (r.status = 'PAGADA') <> (legacy = 1 OR (r.kind = 'ANTICIPO' AND r.net = 0 AND r.status IN ('APROBADA', 'PAGADA'))) THEN
    RAISE EXCEPTION 'payroll_run %: PAGADA exactly while it has one live payment (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- payroll_payment_guard, restated whole from V20261214510200__prl_advance_mode (the newest text). Moves of T-PRL-RUN RUN-1 (BR-PRL-033,
-- BR-PRL-040, BR-PRL-051): a payment is of a lot (a legacy payment of a CERRADA run, or of an advance approved before the lots, has none); the
-- lot is POR_PAGAR, of an APROBADA run whose bank is the payment's, and the payment is the lot's whole amount, its transfer lines verified; the
-- payer is none of the run's makers, reviewer, approver and case deciders (and, for a legacy run, its closer); a voided payment's run may be
-- APROBADA (a lot to pay again) or PAGADA.
CREATE OR REPLACE FUNCTION payroll_payment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  l      record;
  active boolean;
  bad    integer;
BEGIN
  -- The run, held FOR SHARE: a void or a change of it waits for this write, and this write waits for it.
  SELECT number, kind, status, net, period_end, prepared_by, reviewed_by, approved_by, closed_by, bank_account_id INTO r FROM public.payroll_run
   WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment: its run does not exist' USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PAGADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'payroll_payment of %: inserted PAGADO at version 1 (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.lot_id IS NULL THEN
      IF NOT ((r.kind <> 'ANTICIPO' AND r.status = 'CERRADA') OR (r.kind = 'ANTICIPO' AND r.status = 'APROBADA'))
         OR EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.run_id) THEN
        RAISE EXCEPTION 'payroll_payment of %: without a lot only on a CERRADA run, or an APROBADA advance that has none (BR-PRL-033)', r.number
          USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.amount <> r.net THEN
        RAISE EXCEPTION 'payroll_payment of %: the run''s whole net (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      SELECT t.run_id, t.status, t.amount INTO l FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.lot_id FOR SHARE;
      IF NOT FOUND OR l.run_id <> NEW.run_id OR l.status <> 'POR_PAGAR' OR r.status <> 'APROBADA' THEN
        RAISE EXCEPTION 'payroll_payment of %: the lot to pay of an APROBADA run (BR-PRL-051)', r.number USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.amount <> l.amount OR NEW.amount <= 0 THEN
        RAISE EXCEPTION 'payroll_payment of %: the lot''s whole amount, above 0 (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
      END IF;
      IF (r.bank_account_id IS NOT NULL AND r.bank_account_id <> NEW.bank_account_id)
         OR (r.bank_account_id IS NULL AND EXISTS (SELECT 1 FROM public.payroll_payment z WHERE z.tenant_id = NEW.tenant_id AND z.run_id = NEW.run_id
                                                    AND z.status = 'PAGADO' AND z.lot_id IS NOT NULL)) THEN
        RAISE EXCEPTION 'payroll_payment of %: every lot is paid from the run''s bank, which the first payment fixes (BR-PRL-051)', r.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    IF r.kind = 'ANTICIPO' AND NEW.transfer_amount <> NEW.amount THEN
      RAISE EXCEPTION 'payroll_payment of %: an advance is paid whole by transfer (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.payment_date < r.period_end THEN
      RAISE EXCEPTION 'payroll_payment of %: dated on or after its period''s end (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PRL-040: the payer is none of the run's preparer, reviewer, approver (and closer, on a legacy run), nor of its makers and the people who
    -- answered or released a held case of it, the owner role included.
    IF NEW.created_by IS NOT DISTINCT FROM r.prepared_by OR NEW.created_by IS NOT DISTINCT FROM r.reviewed_by
       OR NEW.created_by IS NOT DISTINCT FROM r.approved_by OR NEW.created_by IS NOT DISTINCT FROM r.closed_by
       OR EXISTS (SELECT 1 FROM public.payroll_run_maker m WHERE m.tenant_id = NEW.tenant_id AND m.run_id = NEW.run_id AND m.user_id = NEW.created_by)
       OR EXISTS (SELECT 1 FROM public.payroll_held_case c WHERE c.tenant_id = NEW.tenant_id AND c.run_id = NEW.run_id
                   AND (c.answered_by = NEW.created_by OR c.released_by = NEW.created_by)) THEN
      RAISE EXCEPTION 'payroll_payment of %: the payer is none of the run''s makers, reviewer, approver and case deciders (BR-PRL-040)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT b.active INTO active FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id FOR SHARE;
    IF active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'payroll_payment of %: paid from an active bank account (BR-TRE-008)', r.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-SUP-023, BR-PAY-015: every employee paid by transfer has verified bank details (the partner's flag, which a change of the details
    -- clears). A lot's lines say who is paid by transfer (the snapshot, BR-PRL-051); a legacy run reads the file's method now. A CHEQUE employee
    -- needs none: the cheques' agreement (deferred) proves who holds one. An advance has no cheque.
    IF NEW.lot_id IS NULL THEN
      SELECT count(*) INTO bad
        FROM (SELECT DISTINCT l2.payroll_employee_id FROM public.payroll_run_line l2
               WHERE l2.tenant_id = NEW.tenant_id AND l2.run_id = NEW.run_id) f
        JOIN public.payroll_employee pe ON pe.tenant_id = NEW.tenant_id AND pe.id = f.payroll_employee_id
        JOIN public.employee e ON e.tenant_id = pe.tenant_id AND e.id = pe.employee_id
       WHERE (pe.payment_method = 'TRANSFERENCIA' OR r.kind = 'ANTICIPO') AND NOT e.bank_verified;
    ELSE
      SELECT count(*) INTO bad
        FROM public.payroll_lot_line x
        JOIN public.payroll_employee pe ON pe.tenant_id = x.tenant_id AND pe.id = x.payroll_employee_id
        JOIN public.employee e ON e.tenant_id = pe.tenant_id AND e.id = pe.employee_id
       WHERE x.tenant_id = NEW.tenant_id AND x.lot_id = NEW.lot_id AND x.net > 0 AND x.method = 'TRANSFERENCIA' AND NOT e.bank_verified;
    END IF;
    IF bad > 0 THEN
      RAISE EXCEPTION 'payroll_payment of %: % employees paid by transfer have no verified bank details (BR-PRL-033, BR-SUP-023)', r.number, bad
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.bank_account_id <> OLD.bank_account_id
     OR NEW.lot_id IS DISTINCT FROM OLD.lot_id
     OR NEW.payment_date <> OLD.payment_date OR NEW.amount <> OLD.amount OR NEW.entry_id <> OLD.entry_id
     OR NEW.transfer_amount <> OLD.transfer_amount OR NEW.transfer_reference IS DISTINCT FROM OLD.transfer_reference
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_payment of %: its run, lot, account, date, amount, split, entry and recorder never change', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_payment of %: version goes up by one', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PAGADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'payroll_payment of %: its only change is the void, PAGADO to ANULADO (UC-PRL-029)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded a payment cannot void it, the owner role included.
  IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_payment of %: whoever recorded a payment cannot void it (BR-APR-007)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.status <> 'PAGADA' AND NOT (NEW.lot_id IS NOT NULL AND r.status = 'APROBADA') THEN
    RAISE EXCEPTION 'payroll_payment of %: voided while its run is PAGADA (a lot''s payment, while it is APROBADA too) (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
-- payroll_payment_cheque_guard, restated whole from V20261214510200__prl_advance_mode (its newest text): a lot's cheque is for a CHEQUE line of
-- the lot's snapshot.
CREATE OR REPLACE FUNCTION payroll_payment_cheque_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y      record;
  method text;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_payment_cheque: a cheque is written with its payment, never changed (BR-PRL-033)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT status, run_id, lot_id INTO y FROM public.payroll_payment WHERE tenant_id = NEW.tenant_id AND id = NEW.payment_id FOR SHARE;
  IF NOT FOUND OR y.status <> 'PAGADO' THEN
    RAISE EXCEPTION 'payroll_payment_cheque: a cheque belongs to a live payment (BR-PRL-033)' USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.payroll_run x WHERE x.tenant_id = NEW.tenant_id AND x.id = y.run_id AND x.kind = 'ANTICIPO') THEN
    RAISE EXCEPTION 'payroll_payment_cheque: an advance is paid by transfer, with no cheque (BR-PRL-033)' USING ERRCODE = 'check_violation';
  END IF;
  IF y.lot_id IS NOT NULL THEN
    -- A lot's cheque is for a line of the lot whose snapshot says CHEQUE (BR-PRL-051).
    SELECT x.method INTO method FROM public.payroll_lot_line x
     WHERE x.tenant_id = NEW.tenant_id AND x.lot_id = y.lot_id AND x.payroll_employee_id = NEW.payroll_employee_id;
    IF method IS DISTINCT FROM 'CHEQUE' THEN
      RAISE EXCEPTION 'payroll_payment_cheque: a cheque is for an employee of the lot who is paid by cheque (BR-PRL-033, BR-PRL-051)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  SELECT pe.payment_method INTO method FROM public.payroll_employee pe
   WHERE pe.tenant_id = NEW.tenant_id AND pe.id = NEW.payroll_employee_id
     AND EXISTS (SELECT 1 FROM public.payroll_run_line l WHERE l.tenant_id = pe.tenant_id AND l.run_id = y.run_id
                  AND l.payroll_employee_id = pe.id);
  IF method IS DISTINCT FROM 'CHEQUE' THEN
    RAISE EXCEPTION 'payroll_payment_cheque: a cheque is for an employee of the run who is paid by cheque (BR-PRL-033)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
-- payroll_payment_cheques_agree, restated whole from V20261214580200__prl_benefit_posting (its newest text): a lot's payment is proved against
-- the lot's lines; every other proof is as it was.
CREATE OR REPLACE FUNCTION payroll_payment_cheques_agree(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y       record;
  r       record;
  cheques bigint;
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment_cheque: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  SELECT coalesce(sum(amount), 0) INTO cheques FROM public.payroll_payment_cheque WHERE tenant_id = p_tenant AND payment_id = p_payment;
  IF y.lot_id IS NOT NULL THEN
    -- A lot's payment (BR-PRL-033, BR-PRL-051): the amount is the transfer plus the cheques; the transfer is what the lines paid by transfer
    -- hold; one cheque for each line paid by cheque, of that line's net.
    IF y.amount <> y.transfer_amount + cheques OR (r.kind = 'ANTICIPO' AND cheques <> 0)
       OR y.transfer_amount <> (SELECT coalesce(sum(x.net), 0) FROM public.payroll_lot_line x
                                 WHERE x.tenant_id = p_tenant AND x.lot_id = y.lot_id AND x.method = 'TRANSFERENCIA') THEN
      RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques, the transfer being the lot''s lines paid by transfer (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (
         SELECT 1 FROM public.payroll_payment_cheque c
          WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment
            AND NOT EXISTS (SELECT 1 FROM public.payroll_lot_line x WHERE x.tenant_id = p_tenant AND x.lot_id = y.lot_id
                             AND x.payroll_employee_id = c.payroll_employee_id AND x.method = 'CHEQUE' AND x.net = c.amount)
         UNION ALL
         SELECT 1 FROM public.payroll_lot_line x
          WHERE x.tenant_id = p_tenant AND x.lot_id = y.lot_id AND x.method = 'CHEQUE' AND x.net > 0
            AND NOT EXISTS (SELECT 1 FROM public.payroll_payment_cheque c
                             WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment AND c.payroll_employee_id = x.payroll_employee_id)) THEN
      RAISE EXCEPTION 'payroll_payment of %: one cheque for each line of the lot paid by cheque, of its net (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF y.amount <> y.transfer_amount + cheques OR (r.kind = 'ANTICIPO' AND cheques <> 0) THEN
    RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques, an advance having none (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH emp_net AS MATERIALIZED (
          SELECT payroll_employee_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                           'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                           'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = p_tenant AND run_id = y.run_id GROUP BY payroll_employee_id)
       SELECT 1 FROM public.payroll_payment_cheque c
        WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment
          AND NOT EXISTS (SELECT 1 FROM emp_net n WHERE n.payroll_employee_id = c.payroll_employee_id AND n.net = c.amount)
       UNION ALL
       SELECT 1 FROM emp_net n
         JOIN public.payroll_employee pe ON pe.tenant_id = p_tenant AND pe.id = n.payroll_employee_id
        WHERE pe.payment_method = 'CHEQUE' AND n.net <> 0 AND r.kind <> 'ANTICIPO'
          AND NOT EXISTS (SELECT 1 FROM public.payroll_payment_cheque c
                           WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment AND c.payroll_employee_id = n.payroll_employee_id)) THEN
    RAISE EXCEPTION 'payroll_payment of %: one cheque for each employee paid by cheque, of his net on the run (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
-- payroll_payment_agrees, restated whole from V20261214580200__prl_benefit_posting (its newest text): a lot's payment of an ordinary run has its
-- NOM, a PL with one bank credit line per movement, proved against the lot's lines; an advance's lot is proved as an advance's payment on the
-- lot's lines; a legacy payment is proved as it was.
CREATE OR REPLACE FUNCTION payroll_payment_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y      record;
  r      record;
  bank   uuid;
  s      record;
  expect bigint[];
  l      record;
  lotnet bigint;
  got    bigint[];
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment %: an entry of a payroll payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind, status, net, period_end INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  IF y.lot_id IS NOT NULL THEN
    SELECT t.number, t.amount, t.status INTO l FROM public.payroll_lot t WHERE t.tenant_id = y.tenant_id AND t.id = y.lot_id;
    IF NOT FOUND OR y.amount <> l.amount OR y.amount <= 0 OR (r.kind = 'ANTICIPO' AND y.transfer_amount <> y.amount)
       OR (y.status = 'PAGADO' AND (l.status <> 'PAGADO' OR r.status NOT IN ('APROBADA', 'PAGADA'))) THEN
      RAISE EXCEPTION 'payroll_payment of %: the lot''s whole amount, its lot PAGADO while it stands (BR-PRL-033, BR-PRL-051)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF y.lot_id IS NOT NULL AND r.kind <> 'ANTICIPO' THEN
    -- T-PRL-RUN RUN-1: the payment's entry is the lot's NOM, a PL of document PAYROLL_PAYMENT (BR-PRL-031); the lot's PROV is on the lot.
    IF NOT EXISTS (
         SELECT 1 FROM public.journal_entry e
          WHERE e.tenant_id = y.tenant_id AND e.id = y.entry_id AND e.origin = 'PAYROLL' AND e.type = 'PL'
            AND e.document_type = 'PAYROLL_PAYMENT' AND e.document_id = y.id AND e.document_purpose = 'MAIN'
            AND e.reference = l.number AND e.partner_id IS NULL AND e.document_date = r.period_end
            AND e.status = CASE y.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
      RAISE EXCEPTION 'payroll_payment of %: its entry must be the lot''s NOM, a PL referencing the lot, dated the run''s period end, posted while the payment stands and voided once annulled (BR-PRL-031, BR-JRN-014)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = y.tenant_id AND id = y.bank_account_id;
    SELECT coalesce(array_agg(v ORDER BY v), '{}') INTO expect
      FROM (SELECT y.transfer_amount AS v WHERE y.transfer_amount > 0
            UNION ALL
            SELECT c.amount FROM public.payroll_payment_cheque c WHERE c.tenant_id = y.tenant_id AND c.payment_id = y.id) x;
    SELECT coalesce(array_agg(credit ORDER BY credit), '{}') INTO got
      FROM public.journal_entry_line
     WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
       AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL;
    IF expect IS DISTINCT FROM got OR (SELECT coalesce(sum(v), 0) FROM unnest(got) v) <> y.amount THEN
      RAISE EXCEPTION 'payroll_payment of %: one credit line on the bank account for the transfer total and one for each cheque, the lot''s whole amount (BR-PRL-033, BR-TRE-011)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    -- Every line of the NOM is what the lot's own lines yield (payroll_lot_entry_lines, the one home): its debits and credits, account and
    -- every dimension, and nothing else but the bank's credits above.
    IF NOT public.payroll_lot_entry_matches(y.tenant_id, y.entry_id, y.lot_id, false, bank, expect) THEN
      RAISE EXCEPTION 'payroll_payment of %: the lines of its entry are the lot''s NOM: the earnings, the employer''s cost and the withholdings of the lot''s lines, with the net credited to the bank (BR-PRL-031, BR-PRL-041)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    -- The lot's amount is its lines' net: the gross concepts less the worker's IGSS, the ISR, the advance netted, the loan's instalment and the fee.
    SELECT coalesce(sum(CASE WHEN q.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                                 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                                 'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN q.amount
                                WHEN q.concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -q.amount
                                ELSE 0 END), 0)
      INTO lotnet FROM public.payroll_lot_lines(y.tenant_id, y.lot_id) q;
    IF lotnet <> y.amount THEN
      RAISE EXCEPTION 'payroll_payment of %: the lot''s amount is the net of its lines (BR-PRL-033, BR-PRL-051)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.payroll_run_payment_agrees(y.tenant_id, y.run_id);
    RETURN;
  END IF;
  IF y.lot_id IS NOT NULL THEN
    NULL; -- an advance's lot: the amount and the lot were proved above; its EG is proved as an advance's below, on the lot's lines
  ELSIF y.amount <> r.net OR (y.status = 'PAGADO' AND r.status <> 'PAGADA') OR (r.kind = 'ANTICIPO' AND y.transfer_amount <> y.amount) THEN
    RAISE EXCEPTION 'payroll_payment of %: the run''s whole net, and its run PAGADA while it stands (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = y.tenant_id AND e.id = y.entry_id AND e.origin = 'PAYROLL' AND e.type = 'EG'
          AND e.document_type = 'PAYROLL_PAYMENT' AND e.document_id = y.id AND e.document_purpose = 'MAIN'
          AND e.document_date = y.payment_date AND e.reference = r.number AND e.total = y.amount AND e.partner_id IS NULL
          AND e.status = CASE y.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_payment of %: its entry must be its own EG, dated the payment''s date, of the net, posted while the payment stands and voided once annulled (BR-PRL-033, BR-JRN-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = y.tenant_id AND id = y.bank_account_id;
  SELECT count(*) AS n,
         count(*) FILTER (WHERE credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
                           AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL) AS bank_lines,
         count(*) FILTER (WHERE debit > 0 AND credit = 0 AND project_id IS NULL) AS debit_lines,
         coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits,
         count(DISTINCT account_id) FILTER (WHERE debit > 0) AS debit_accounts
    INTO s
    FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id;
  IF s.n <> s.bank_lines + s.debit_lines OR s.debit_accounts <> 1 OR s.debits <> y.amount OR s.credits <> y.amount THEN
    RAISE EXCEPTION 'payroll_payment of %: credits on the bank account''s ledger account with no dimension, and debits on one account with no project (BR-PRL-033)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The bank's credit lines are one for the transfer total (when above 0) and one per cheque, each its own amount, so each bank
  -- movement is one book item (BR-TRE-011): the sorted amounts of the two sides are the same.
  SELECT coalesce(array_agg(v ORDER BY v), '{}') INTO expect
    FROM (SELECT y.transfer_amount AS v WHERE y.transfer_amount > 0
          UNION ALL
          SELECT c.amount FROM public.payroll_payment_cheque c WHERE c.tenant_id = y.tenant_id AND c.payment_id = y.id) x;
  SELECT coalesce(array_agg(credit ORDER BY credit), '{}') INTO got
    FROM public.journal_entry_line
   WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
     AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL;
  IF expect IS DISTINCT FROM got THEN
    RAISE EXCEPTION 'payroll_payment of %: one credit line on the bank account for the transfer total and one for each cheque (BR-PRL-033, BR-TRE-011)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The debits carry the dimensions the run's own lines do, each for the net of the lines there: gross concepts less the worker's IGSS,
  -- the ISR, the advance netted, the loan's instalment and the fee (the run's entry credited SALARIES_PAYABLE so).
  IF EXISTS (
       WITH run_net AS MATERIALIZED (
          SELECT branch_id, cost_centre_id AS cost_center_id, business_line_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                           'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                           'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -amount ELSE 0 END) AS net
            FROM (SELECT concept, amount, branch_id, cost_centre_id, business_line_id FROM public.payroll_lot_lines(y.tenant_id, y.lot_id)
                   WHERE y.lot_id IS NOT NULL
                  UNION ALL
                  SELECT concept, amount, branch_id, cost_centre_id, business_line_id FROM public.payroll_run_line
                   WHERE tenant_id = y.tenant_id AND run_id = y.run_id AND y.lot_id IS NULL) q
           GROUP BY branch_id, cost_centre_id, business_line_id),
       paid AS MATERIALIZED (
          SELECT branch_id, cost_center_id, business_line_id, sum(debit) AS net FROM public.journal_entry_line
           WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND debit > 0
           GROUP BY branch_id, cost_center_id, business_line_id)
       SELECT 1 FROM run_net a
        WHERE a.net <> 0 AND NOT EXISTS (SELECT 1 FROM paid p WHERE p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)
       UNION ALL
       SELECT 1 FROM paid p
        WHERE NOT EXISTS (SELECT 1 FROM run_net a WHERE a.net <> 0 AND p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)) THEN
    RAISE EXCEPTION 'payroll_payment of %: its debit lines are the run''s net per branch, cost centre and business line (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The run's side, whichever row moved: a payment voided with its entry while its run stays PAGADA leaves the run unpaid in fact
  -- (db-reviewer 2026-12-12). The run's own check (PAGADA exactly while one live payment stands) is the same function.
  PERFORM public.payroll_run_payment_agrees(y.tenant_id, y.run_id);
END
$$;
-- payroll_run_entry_agrees, restated whole from V20261214570000__sal_drop_payroll_instalments (its newest text): a run paid by lots has no entry.
CREATE OR REPLACE FUNCTION payroll_run_entry_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run %: an entry of a payroll run needs its run (BR-JRN-014)', p_run USING ERRCODE = 'check_violation';
  END IF;
  IF r.kind = 'ANTICIPO' THEN
    IF r.entry_id IS NOT NULL OR EXISTS (SELECT 1 FROM public.journal_entry e
                                          WHERE e.tenant_id = r.tenant_id AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id) THEN
      RAISE EXCEPTION 'payroll_run %: an advance has no run entry, its entry is its payment''s (BR-PRL-031)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  -- The entry exists on a CERRADA run (a zero-net run, or a legacy close) and on a PAGADA or ANULADA run that was closed first (closed_by is
  -- set exactly then); a run paid by lots has none: its lots post (RUN-1).
  IF NOT (r.status = 'CERRADA' OR (r.status IN ('PAGADA', 'ANULADA') AND r.closed_by IS NOT NULL)) THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = r.tenant_id AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id) THEN
      RAISE EXCEPTION 'payroll_run %: a % run has no entry (BR-PRL-031)', r.number, r.status USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'PAYROLL' AND e.type = 'PL'
          AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.document_date = r.period_end AND e.reference = r.number
          AND e.total = r.gross + r.employer_cost + r.provisions AND e.partner_id IS NULL
          AND e.status = CASE r.status WHEN 'ANULADA' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_run %: its entry must be its own PL, dated its period''s last day, of the total its lines give, posted while the run stands and voided once annulled (BR-PRL-031, BR-JRN-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- No line of the entry carries a dimension the run's own lines lack (a project only on a debit line, so a line with none matches
  -- any project of its branch, cost centre and business line). The accounts are the roles', which may be remapped later.
  IF EXISTS (
       WITH dims AS MATERIALIZED (SELECT DISTINCT branch_id, cost_centre_id, business_line_id, project_id
                       FROM public.payroll_run_line WHERE tenant_id = r.tenant_id AND run_id = r.id)
       SELECT 1 FROM public.journal_entry_line j
        WHERE j.tenant_id = r.tenant_id AND j.entry_id = r.entry_id
          AND NOT EXISTS (SELECT 1 FROM dims d WHERE d.branch_id IS NOT DISTINCT FROM j.branch_id
                             AND d.cost_centre_id IS NOT DISTINCT FROM j.cost_center_id
                             AND d.business_line_id IS NOT DISTINCT FROM j.business_line_id
                             AND (j.project_id IS NULL OR d.project_id = j.project_id))) THEN
    RAISE EXCEPTION 'payroll_run %: its entry''s lines carry the dimensions of the run''s lines and no other (BR-PRL-031)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
-- payroll_contribution_shares, restated whole from V20261214510100__prl_run_flow_v270 (its newest text): a month owes for what its books hold, the
-- posted lines (BR-PRL-031, BR-PRL-035): the lots paid, the zero-net and legacy closed runs.
CREATE OR REPLACE FUNCTION payroll_contribution_shares(p_tenant uuid, p_kind text, p_month date)
RETURNS TABLE (share text, branch_id uuid, cost_center_id uuid, business_line_id uuid, amount bigint)
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE WHEN l.concept = 'IGSS_LABORAL' THEN 'E' WHEN l.concept IN ('IGSS_PATRONAL', 'INTECAP') THEN 'P' ELSE 'I' END,
         l.branch_id, l.cost_centre_id, l.business_line_id, sum(l.amount)::bigint
    FROM public.payroll_posted_line l
    JOIN public.payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id
    JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
   WHERE l.tenant_id = p_tenant AND p.period_month = p_month
     AND ((p_kind = 'IGSS' AND l.concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP')) OR (p_kind = 'IRTRA' AND l.concept = 'IRTRA'))
   GROUP BY 1, 2, 3, 4
  HAVING sum(l.amount) <> 0
$$;
-- payroll_contribution_guard, restated whole from V20261214510100__prl_run_flow_v270 (its newest text): the same posted lines.
CREATE OR REPLACE FUNCTION payroll_contribution_guard() RETURNS trigger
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
      RAISE EXCEPTION 'payroll_contribution_payment %: the amount is what the month''s closed runs owe of the kind, above 0 (BR-PRL-035)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT max(r.period_end) INTO latest
      FROM public.payroll_run r JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
     WHERE r.tenant_id = NEW.tenant_id AND p.period_month = NEW.period_month
       AND EXISTS (SELECT 1 FROM public.payroll_posted_line l WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id);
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
-- payroll_benefit_application_guard, restated whole from V20261214580100__prl_benefit_accounts (its newest text): a 20h run nets an application once
-- it is closed or paid, or while it is APROBADA with a lot paid (its lots pay it, BR-PRL-051).
CREATE OR REPLACE FUNCTION payroll_benefit_application_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_hire  date;
  active  boolean;
  verified boolean;
  r       record;
  audit   text[] := ARRAY['updated_at', 'updated_by', 'version'];
  allowed text[];
BEGIN
  IF TG_OP = 'INSERT' THEN
    SELECT f.hire_date INTO f_hire FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'payroll_benefit_application %: its file does not exist', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.benefit = 'INDEMNIZACION' AND NEW.cycle_start <> f_hire THEN
      RAISE EXCEPTION 'payroll_benefit_application %: severance counts from the hire date (BR-PRL-048)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.created_by IS DISTINCT FROM NEW.proposed_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: a new application is PENDIENTE at version 1, requested by its creator (BR-PRL-050)',
        NEW.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_benefit_application %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;

  -- The one transition of this update, with the columns it alone may move; every other column is frozen.
  IF NEW.status = OLD.status THEN
    -- The netting by a 20h run (BR-PRL-036 rev.): only netted_run_id moves, on a PAGADA application, from NULL to a run or back.
    IF OLD.status <> 'PAGADA' THEN
      RAISE EXCEPTION 'payroll_benefit_application %: % to % is not a transition (BR-PRL-050)', OLD.id, OLD.status, NEW.status
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.netted_run_id IS NOT DISTINCT FROM OLD.netted_run_id
       OR (NEW.netted_run_id IS NOT NULL AND OLD.netted_run_id IS NOT NULL) THEN
      RAISE EXCEPTION 'payroll_benefit_application %: a PAGADA application is netted by one run, which is cleared before another nets it (BR-PRL-050)',
        OLD.id USING ERRCODE = 'check_violation';
    END IF;
    allowed := ARRAY['netted_run_id'] || audit;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'AUTORIZADA' THEN
    allowed := ARRAY['status', 'approved_by', 'approved_at'] || audit;
    IF NEW.updated_by IS DISTINCT FROM NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: approved by its approver', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RECHAZADA' THEN
    allowed := ARRAY['status', 'rejected_by', 'rejected_at', 'reject_reason'] || audit;
    IF NEW.updated_by IS DISTINCT FROM NEW.rejected_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: rejected by its rejecter', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'PAGADA' THEN
    allowed := ARRAY['status', 'paid_by', 'paid_at', 'bank_account_id', 'payment_kind', 'payment_reference', 'payment_date', 'entry_id'] || audit;
    IF NEW.updated_by IS DISTINCT FROM NEW.paid_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: paid by its payer', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-008: paid from an active bank account, held so it is not deactivated while the payment is written.
    SELECT b.active INTO active FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id FOR SHARE;
    IF active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'payroll_benefit_application %: paid from an active bank account (BR-TRE-008)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    -- BR-SUP-023, BR-PAY-015 (as `payroll_payment_guard` for a run): a TRANSFERENCIA goes to an employee whose bank details are verified (the
    -- partner's flag, which a change of the details clears). A CHEQUE needs none.
    IF NEW.payment_kind = 'TRANSFERENCIA' THEN
      SELECT e.bank_verified INTO verified
        FROM public.payroll_employee pe
        JOIN public.employee e ON e.tenant_id = pe.tenant_id AND e.id = pe.employee_id
       WHERE pe.tenant_id = NEW.tenant_id AND pe.id = NEW.payroll_employee_id;
      IF verified IS DISTINCT FROM true THEN
        RAISE EXCEPTION 'payroll_benefit_application %: paid by transfer to an employee with no verified bank details (BR-SUP-023, BR-PAY-015)',
          OLD.id USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSIF OLD.status = 'PAGADA' AND NEW.status = 'ANULADA' THEN
    allowed := ARRAY['status', 'voided_by', 'voided_at', 'void_reason'] || audit;
    IF NEW.updated_by IS DISTINCT FROM NEW.voided_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: voided by its voider', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PRL-050: once a 20h run nets the application, it stays (the run is voided first, which clears the netting).
    IF OLD.netted_run_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_benefit_application %: a run nets this application, so it is not voided (BR-PRL-050)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_benefit_application %: % to % is not a transition (BR-PRL-050)', OLD.id, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - allowed) IS DISTINCT FROM (to_jsonb(OLD) - allowed) THEN
    RAISE EXCEPTION 'payroll_benefit_application %: only the columns of its transition change (BR-PRL-050)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status = OLD.status THEN
    -- The netting: the run is the benefit's own 20h run of this cycle, live and past its approval; it is cleared once that run is ANULADA.
    SELECT x.kind, x.status, x.period_end INTO r FROM public.payroll_run x
     WHERE x.tenant_id = NEW.tenant_id AND x.id = coalesce(NEW.netted_run_id, OLD.netted_run_id) FOR SHARE;
    IF NEW.netted_run_id IS NOT NULL THEN
      IF NOT FOUND OR r.kind IS DISTINCT FROM NEW.benefit OR NOT (r.status IN ('CERRADA', 'PAGADA')
              OR (r.status = 'APROBADA' AND EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id
                                                     AND t.run_id = NEW.netted_run_id AND t.status = 'PAGADO')))
         OR r.period_end <> (NEW.cycle_start + interval '1 year' - interval '1 day')::date THEN
        RAISE EXCEPTION 'payroll_benefit_application %: netted only by a closed 20h run of its own benefit and cycle (BR-PRL-036)', OLD.id
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NOT FOUND OR NOT (r.status = 'ANULADA'
                            OR (r.status IN ('APROBADA', 'PAGADA') AND EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id
                                                                       AND t.run_id = OLD.netted_run_id)
                            AND NOT EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id
                                                                       AND t.run_id = OLD.netted_run_id AND t.status = 'PAGADO' AND t.amount > 0))) THEN
      RAISE EXCEPTION 'payroll_benefit_application %: the netting is cleared when its run is voided (BR-PRL-036)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- The snapshot of the recipients (security review, 2026-12-19: payment diversion): a row is written while the run is a draft, for an employee
-- of its lines, with the method of the labour file (an advance pays everyone by transfer) and, for a transfer, the bank details the employee's
-- record holds now, verified when the net is above 0. A transfer of a zero net with no bank details is recorded as a cheque (nothing is paid).
CREATE FUNCTION payroll_run_recipient_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  f record;
  e record;
BEGIN
  SELECT number, kind, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND OR r.status <> 'BORRADOR' THEN
    RAISE EXCEPTION 'payroll_run_recipient: the snapshot is written while its run is a draft (BR-PRL-051)' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.payroll_run_line l WHERE l.tenant_id = NEW.tenant_id AND l.run_id = NEW.run_id
                  AND l.payroll_employee_id = NEW.payroll_employee_id) THEN
    RAISE EXCEPTION 'payroll_run %: a recipient is an employee of its lines (BR-PRL-051)', r.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT payment_method, employee_id INTO f FROM public.payroll_employee
   WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_employee_id FOR SHARE;
  SELECT bank_name, bank_account_type, bank_account_number, bank_verified INTO e FROM public.employee
   WHERE tenant_id = NEW.tenant_id AND id = f.employee_id FOR SHARE;
  IF NEW.method = 'TRANSFERENCIA' THEN
    IF NOT (r.kind = 'ANTICIPO' OR f.payment_method = 'TRANSFERENCIA')
       OR NEW.bank_name IS DISTINCT FROM e.bank_name OR NEW.account_type IS DISTINCT FROM e.bank_account_type
       OR NEW.account_number IS DISTINCT FROM e.bank_account_number
       OR (NEW.net > 0 AND NOT coalesce(e.bank_verified, false)) THEN
      RAISE EXCEPTION 'payroll_run %: a transfer recipient takes the employee''s verified bank details as they stand (BR-PRL-051, BR-SUP-023)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF r.kind = 'ANTICIPO' OR (f.payment_method <> 'CHEQUE' AND NOT (NEW.net = 0 AND e.bank_name IS NULL)) THEN
    RAISE EXCEPTION 'payroll_run %: a cheque recipient is paid by cheque in the labour file (BR-PRL-051)', r.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER payroll_run_recipient_guard_tg BEFORE INSERT ON payroll_run_recipient FOR EACH ROW EXECUTE FUNCTION payroll_run_recipient_guard();

-- One CASO salary row per held case.
CREATE UNIQUE INDEX payroll_salary_case_uq ON payroll_salary (tenant_id, held_case_id) WHERE held_case_id IS NOT NULL;
-- payroll_salary_guard, restated whole from V20261211170200__prl_labour_file (its only text): a CASO row is the previous salary of a held case.
CREATE OR REPLACE FUNCTION payroll_salary_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status text;
  f_hire   date;
  first_from date;
  cs         record;
  chg        date;
  prev       bigint;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_salary %: a salary is never changed (BR-PRL-020)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  -- Shared, so a termination or a hire-date change of the file waits for this salary and then sees it (a direct SQL change
  -- included; the application already holds the file FOR UPDATE).
  SELECT f.status, f.hire_date INTO f_status, f_hire
    FROM public.payroll_employee f
   WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id
     FOR SHARE;
  IF f_status IS DISTINCT FROM 'ACTIVO' THEN
    RAISE EXCEPTION 'payroll_salary: only an active file takes a salary (BR-PRL-019)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.valid_from < f_hire THEN
    RAISE EXCEPTION 'payroll_salary: no salary before the hire (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT min(s.valid_from) INTO first_from
    FROM public.payroll_salary s
   WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.payroll_employee_id;
  IF NEW.kind = 'CASO' THEN
    -- The previous salary of a held case (BR-PRL-052; security review 2026-12-19): the case is the employee's, answered SUELDO_ANTERIOR and
    -- awaiting its release; the row is dated like the change of the run's period it overrides and holds the salary in force before that change.
    SELECT c.outcome, c.stage, c.payroll_employee_id, p.start_date, p.end_date INTO cs
      FROM public.payroll_held_case c
      JOIN public.payroll_run r ON r.tenant_id = c.tenant_id AND r.id = c.run_id
      JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
     WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.held_case_id FOR SHARE OF c;
    IF NOT FOUND OR cs.payroll_employee_id <> NEW.payroll_employee_id OR cs.outcome IS DISTINCT FROM 'SUELDO_ANTERIOR' OR cs.stage <> 'GERENCIA' THEN
      RAISE EXCEPTION 'payroll_salary: a case salary belongs to the employee''s held case answered with the previous salary, awaiting its release (BR-PRL-052)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT s.valid_from INTO chg FROM public.payroll_salary s
     WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.payroll_employee_id AND s.kind <> 'CASO'
       AND s.valid_from BETWEEN cs.start_date AND cs.end_date ORDER BY s.valid_from DESC LIMIT 1;
    SELECT s.monthly_salary INTO prev FROM public.payroll_salary s
     WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.payroll_employee_id AND s.kind <> 'CASO' AND s.valid_from < chg
     ORDER BY s.valid_from DESC LIMIT 1;
    IF chg IS NULL OR prev IS NULL OR NEW.valid_from <> chg OR NEW.monthly_salary <> prev THEN
      RAISE EXCEPTION 'payroll_salary: a case salary is dated as the period''s change and holds the salary before it (BR-PRL-052, BR-PRL-020)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.kind = 'INGRESO' AND first_from IS NOT NULL THEN
    RAISE EXCEPTION 'payroll_salary: the opening salary is the first (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'CAMBIO' AND (first_from IS NULL OR NEW.valid_from <= first_from) THEN
    RAISE EXCEPTION 'payroll_salary: a change follows the opening salary (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- the lot, its lines and the held case ------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_lot_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  SELECT number, status, bank_account_id INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_lot %: its run does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR r.status <> 'APROBADA' THEN
      RAISE EXCEPTION 'payroll_lot %: made at version 1 on an APROBADA run (BR-PRL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'ANULADO' OR (NEW.status = 'PAGADO' AND NEW.amount <> 0) THEN
      RAISE EXCEPTION 'payroll_lot %: made POR_PAGAR, or PAGADO when its amount is 0 (BR-PRL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.sequence <> (SELECT count(*) FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.run_id) THEN
      RAISE EXCEPTION 'payroll_lot %: its sequence follows the run''s earlier lots (BR-PRL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.number <> OLD.number OR NEW.sequence <> OLD.sequence
     OR (NEW.amount <> OLD.amount AND NOT (OLD.status = 'POR_PAGAR' AND NEW.status = 'POR_PAGAR'))
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    -- A lot still to pay takes the line of a released case, its amount following (UC-PRL-078); the lot's agreement proves the sum at commit.
    RAISE EXCEPTION 'payroll_lot %: its run, number, sequence and creation never change, nor its amount once paid', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_lot %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'POR_PAGAR' AND NEW.status = 'PAGADO' THEN
    IF NEW.amount = 0 OR NEW.bank_account_id IS NULL OR NEW.bank_account_id IS DISTINCT FROM r.bank_account_id
       OR NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.lot_id = NEW.id AND y.status = 'PAGADO'
                       AND y.amount = NEW.amount AND y.bank_account_id = NEW.bank_account_id) THEN
      RAISE EXCEPTION 'payroll_lot %: PAGADO with its live payment of its amount, from the run''s bank (BR-PRL-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PAGADO' AND NEW.status = 'POR_PAGAR' THEN
    IF NEW.amount = 0 OR EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.lot_id = NEW.id AND y.status = 'PAGADO')
       OR NEW.bank_account_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_lot %: back to POR_PAGAR with its payment voided and its bank cleared (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'POR_PAGAR' AND NEW.status = 'ANULADO' THEN
    IF EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.lot_id = NEW.id AND y.status = 'PAGADO') THEN
      RAISE EXCEPTION 'payroll_lot %: a lot with a live payment is not dropped (BR-PRL-051)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = NEW.status AND NEW.status = 'POR_PAGAR' THEN
    NULL;
  ELSE
    RAISE EXCEPTION 'payroll_lot %: % to % is not a move of a lot (BR-PRL-051)', OLD.number, OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER payroll_lot_guard_tg BEFORE INSERT OR UPDATE ON payroll_lot FOR EACH ROW EXECUTE FUNCTION payroll_lot_guard();

-- A lot's line: written with its lot (POR_PAGAR, or a zero lot made PAGADO); an employee is in at most one live lot of the run; a RUN line is of an
-- employee in the recipients' snapshot with no live held case; a CASE line is of a released case of the same run and employee.
CREATE FUNCTION payroll_lot_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  t record;
  c record;
  q record;
BEGIN
  SELECT run_id, status, amount, number, xmin INTO t FROM public.payroll_lot WHERE tenant_id = NEW.tenant_id AND id = NEW.lot_id FOR SHARE;
  IF NOT FOUND OR NOT (t.status = 'POR_PAGAR' OR (t.status = 'PAGADO' AND t.amount = 0 AND public.payroll_xid_is_ours(t.xmin))) THEN
    RAISE EXCEPTION 'payroll_lot_line: written with a lot to pay (BR-PRL-051)' USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.payroll_lot_line x JOIN public.payroll_lot o ON o.tenant_id = x.tenant_id AND o.id = x.lot_id
              WHERE x.tenant_id = NEW.tenant_id AND o.run_id = t.run_id AND o.id <> NEW.lot_id AND o.status <> 'ANULADO'
                AND x.payroll_employee_id = NEW.payroll_employee_id) THEN
    RAISE EXCEPTION 'payroll_lot %: an employee is paid in one live lot of the run (BR-PRL-051)', t.number USING ERRCODE = 'check_violation';
  END IF;
  -- The snapshot's row is the lot line's payment instruction: the method and the account are the snapshot's, character for character (payment
  -- diversion, security review 2026-12-19); a RUN line's net is the snapshot's too.
  SELECT method, bank_name, account_type, account_number, net INTO q FROM public.payroll_run_recipient
   WHERE tenant_id = NEW.tenant_id AND run_id = t.run_id AND payroll_employee_id = NEW.payroll_employee_id;
  IF NOT FOUND OR NEW.method <> q.method OR NEW.bank_name IS DISTINCT FROM q.bank_name OR NEW.account_type IS DISTINCT FROM q.account_type
     OR NEW.account_number IS DISTINCT FROM q.account_number OR (NEW.source = 'RUN' AND NEW.net <> q.net) THEN
    RAISE EXCEPTION 'payroll_lot %: a line pays as the run''s snapshot says: its method, account and (for a run line) net (BR-PRL-051)', t.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.source = 'RUN' THEN
    IF EXISTS (SELECT 1 FROM public.payroll_held_case h WHERE h.tenant_id = NEW.tenant_id AND h.run_id = t.run_id
                   AND h.payroll_employee_id = NEW.payroll_employee_id AND h.removed_by IS NULL) THEN
      RAISE EXCEPTION 'payroll_lot %: a line of the run is of a recipient of its snapshot who is not held (BR-PRL-051, BR-PRL-052)', t.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    SELECT run_id, payroll_employee_id, stage, final_net INTO c FROM public.payroll_held_case
     WHERE tenant_id = NEW.tenant_id AND id = NEW.held_case_id FOR SHARE;
    IF NOT FOUND OR c.run_id <> t.run_id OR c.payroll_employee_id <> NEW.payroll_employee_id OR c.stage <> 'RESUELTA' OR c.final_net <> NEW.net THEN
      RAISE EXCEPTION 'payroll_lot %: a case line is of a released case of the run, for its final net (BR-PRL-052)', t.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER payroll_lot_line_guard_tg BEFORE INSERT ON payroll_lot_line FOR EACH ROW EXECUTE FUNCTION payroll_lot_line_guard();

-- The lot's amount is its lines' sum, and its payment and its run agree with it (deferred, at commit).
CREATE FUNCTION payroll_lot_agrees(p_tenant uuid, p_lot uuid, p_entries boolean DEFAULT true) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  t record;
  s bigint;
BEGIN
  SELECT * INTO t FROM public.payroll_lot WHERE tenant_id = p_tenant AND id = p_lot;
  IF NOT FOUND THEN
    RETURN;
  END IF;
  SELECT coalesce(sum(net), 0) INTO s FROM public.payroll_lot_line WHERE tenant_id = p_tenant AND lot_id = p_lot;
  IF t.amount <> s THEN
    RAISE EXCEPTION 'payroll_lot %: its amount is the sum of its lines (BR-PRL-051)', t.number USING ERRCODE = 'check_violation';
  END IF;
  -- Each line's net is what its employee's lines come to: the gross concepts less the worker's IGSS, the ISR, the advance netted, the loan's
  -- instalment and the fee (the run's, or the released case's own lines).
  -- One pass over the lot's lines (the proof runs once per line at commit, so each pass is linear, not a call for every line).
  IF EXISTS (
       WITH nets AS MATERIALIZED (
          SELECT q.payroll_employee_id,
                 sum(CASE WHEN q.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                             'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO', 'COMISION',
                                             'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN q.amount
                          WHEN q.concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION')
                          THEN -q.amount ELSE 0 END) AS net
            FROM public.payroll_lot_lines(p_tenant, p_lot) q GROUP BY q.payroll_employee_id)
       SELECT 1 FROM public.payroll_lot_line x LEFT JOIN nets n ON n.payroll_employee_id = x.payroll_employee_id
        WHERE x.tenant_id = p_tenant AND x.lot_id = p_lot AND x.net <> coalesce(n.net, 0)) THEN
    RAISE EXCEPTION 'payroll_lot %: each line''s net is its employee''s lines'' net (BR-PRL-051)', t.number USING ERRCODE = 'check_violation';
  END IF;
  IF (t.status = 'PAGADO' AND t.amount > 0) <> EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = p_tenant AND y.lot_id = p_lot
                                                       AND y.status = 'PAGADO') THEN
    RAISE EXCEPTION 'payroll_lot %: PAGADO exactly while its live payment stands (a zero lot has none) (BR-PRL-033)', t.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The line trigger fires once per line: the lot-row and journal triggers prove the entries, so it skips them (a zero lot has many lines).
  IF p_entries THEN
    PERFORM public.payroll_lot_entry_agrees(t.tenant_id, t.id);
  END IF;
  PERFORM public.payroll_run_payment_agrees(t.tenant_id, t.run_id);
END
$$;
GRANT EXECUTE ON FUNCTION payroll_lot_agrees(uuid, uuid, boolean) TO bba_app;

-- payroll_lot_entry_agrees: the proof of what a lot posts on its own document PAYROLL_LOT (BR-PRL-031). A PAGADO lot with a payment posts its PROV,
-- the four provisions, once: exactly one live PL, dated the run's period end, referencing the lot, with the lines payroll_lot_entry_lines gives
-- (none when the lot has no provision, an advance's lot having none); a zero lot (PAGADO, amount 0, no payment) posts its one entry with both
-- the NOM's and the PROV's lines (or none when it has no line of either); any other lot has no live entry on its document. An entry
-- voided with its payment is not live; the lot's NOM is the payment's entry, proved by payroll_payment_agrees.
CREATE FUNCTION payroll_lot_entry_agrees(p_tenant uuid, p_lot uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  t       record;
  r       record;
  want    boolean;
  parts   boolean;
  live    bigint;
  ok      boolean;
BEGIN
  SELECT * INTO t FROM public.payroll_lot WHERE tenant_id = p_tenant AND id = p_lot;
  IF NOT FOUND THEN
    RETURN;
  END IF;
  SELECT number, period_end INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = t.run_id;
  SELECT count(*) INTO live FROM public.journal_entry e
   WHERE e.tenant_id = p_tenant AND e.document_type = 'PAYROLL_LOT' AND e.document_id = p_lot AND e.status = 'POSTED';
  IF t.status <> 'PAGADO' THEN
    IF live > 0 THEN
      RAISE EXCEPTION 'payroll_lot %: a lot not paid has no live entry (BR-PRL-031)', t.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  -- A paid lot's PROV is its provisions; a zero lot's one entry is everything it has.
  parts := CASE WHEN t.amount = 0 THEN NULL ELSE true END;
  SELECT EXISTS (SELECT 1 FROM public.payroll_lot_entry_lines(p_tenant, p_lot, parts)) INTO want;
  IF (live = 1) IS DISTINCT FROM want OR live > 1 THEN
    RAISE EXCEPTION 'payroll_lot %: a paid lot posts its entry on its own document exactly once, and none when it has no line for it (BR-PRL-031)',
      t.number USING ERRCODE = 'check_violation';
  END IF;
  IF want THEN
    SELECT public.payroll_lot_entry_matches(p_tenant, e.id, p_lot, parts, NULL::uuid, '{}'::bigint[])
           AND e.origin = 'PAYROLL' AND e.type = 'PL' AND e.document_purpose = 'MAIN' AND e.reference = t.number AND e.partner_id IS NULL
           AND e.document_date = r.period_end
           AND e.total = (SELECT coalesce(sum(j.debit), 0) FROM public.journal_entry_line j WHERE j.tenant_id = e.tenant_id AND j.entry_id = e.id)
      INTO ok
      FROM public.journal_entry e
     WHERE e.tenant_id = p_tenant AND e.document_type = 'PAYROLL_LOT' AND e.document_id = p_lot AND e.status = 'POSTED';
    IF ok IS NOT TRUE THEN
      RAISE EXCEPTION 'payroll_lot %: its entry must be a PL referencing the lot, dated the run''s period end, with the lines of the lot''s own lines (BR-PRL-031, BR-PRL-041)',
        t.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
END
$$;
GRANT EXECUTE ON FUNCTION payroll_lot_entry_agrees(uuid, uuid) TO bba_app;

-- The journal's side: an entry naming a lot is that lot's, and agrees with it whenever it is inserted or changes state.
CREATE FUNCTION journal_entry_payroll_lot_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a payroll lot needs its lot (BR-JRN-014)', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.payroll_lot_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER journal_entry_payroll_lot_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'PAYROLL_LOT') EXECUTE FUNCTION journal_entry_payroll_lot_check();

CREATE FUNCTION payroll_lot_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- Every line proves its lot at commit (no row stands in for another: a proof skipped for a sibling would fail open when a check ran early).
  PERFORM public.payroll_lot_agrees(NEW.tenant_id, NEW.lot_id, false);
  RETURN NULL;
END
$$;
CREATE FUNCTION payroll_lot_row_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.payroll_lot_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER payroll_lot_check_tg AFTER INSERT OR UPDATE ON payroll_lot DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_lot_row_check();
CREATE CONSTRAINT TRIGGER payroll_lot_line_check_tg AFTER INSERT ON payroll_lot_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_lot_check();

-- The payment's side: whichever payment row moved, its lot and run are checked again (a lot's payment voided while its lot stays PAGADO).
CREATE FUNCTION payroll_payment_lot_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.lot_id IS NOT NULL THEN
    PERFORM public.payroll_lot_agrees(NEW.tenant_id, NEW.lot_id);
  END IF;
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER payroll_payment_lot_check_tg AFTER INSERT OR UPDATE ON payroll_payment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_payment_lot_check();

-- BR-PRL-035: while a live payment of a kind covers the month, a lot with lines of the kind is neither paid nor voided (a run's contribution guard
-- does the same for a close and a void of the run itself).
CREATE FUNCTION payroll_lot_contribution_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m date;
BEGIN
  SELECT p.period_month INTO m FROM public.payroll_run r JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
   WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.run_id FOR SHARE OF p;
  IF EXISTS (
       SELECT 1 FROM public.payroll_contribution_payment c
        WHERE c.tenant_id = NEW.tenant_id AND c.period_month = m AND c.status = 'PAGADO'
          AND EXISTS (SELECT 1 FROM public.payroll_lot_lines(NEW.tenant_id, NEW.id) l
                       WHERE (c.kind = 'IGSS' AND l.concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP'))
                          OR (c.kind = 'IRTRA' AND l.concept = 'IRTRA'))) THEN
    RAISE EXCEPTION 'payroll_lot %: its month''s contributions are paid; void that payment first (BR-PRL-035)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER payroll_lot_contribution_tg BEFORE UPDATE OF status ON payroll_lot
  FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status AND (NEW.status = 'PAGADO' OR OLD.status = 'PAGADO'))
  EXECUTE FUNCTION payroll_lot_contribution_guard();

-- The held case (BR-PRL-052): marked on a VALIDADA run, sent with the approval, answered, asked or released; its who and when are set by their own
-- move only, the answerer and the releaser are none of the run's makers, the releaser is not the answerer.
CREATE FUNCTION payroll_held_case_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r       record;
  allowed text[] := ARRAY['updated_at', 'updated_by', 'version'];
BEGIN
  SELECT number, status, reviewed_by, prepared_by, approved_by INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_held_case: its run does not exist' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.stage <> 'MARCADA' OR NEW.version <> 1 OR r.status <> 'VALIDADA' OR NEW.sent_by IS NOT NULL OR NEW.outcome IS NOT NULL
       OR NEW.released_by IS NOT NULL OR NEW.removed_by IS NOT NULL OR NEW.ask_note IS NOT NULL OR NEW.round_id IS NOT NULL
       OR NEW.answered_by IS NOT NULL OR NEW.final_net IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_held_case of %: marked on a VALIDADA run, MARCADA at version 1 (BR-PRL-052)', r.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_run_recipient q WHERE q.tenant_id = NEW.tenant_id AND q.run_id = NEW.run_id
                    AND q.payroll_employee_id = NEW.payroll_employee_id) THEN
      RAISE EXCEPTION 'payroll_held_case of %: an employee of the run (BR-PRL-052)', r.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.payroll_employee_id <> OLD.payroll_employee_id
     OR NEW.note <> OLD.note OR NEW.marked_by <> OLD.marked_by OR NEW.marked_at <> OLD.marked_at THEN
    RAISE EXCEPTION 'payroll_held_case of %: its run, employee, note and mark never change (BR-PRL-052)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_held_case of %: version goes up by one', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.removed_by IS NOT NULL THEN
    RAISE EXCEPTION 'payroll_held_case of %: a mark taken back is final (BR-PRL-052)', r.number USING ERRCODE = 'check_violation';
  END IF;
  -- Each move writes its own columns and no other (security review, 2026-12-19): the rest of the row is compared whole.
  IF NEW.removed_by IS NOT NULL THEN
    IF OLD.stage <> 'MARCADA' OR NEW.stage <> 'MARCADA' OR r.status NOT IN ('VALIDADA', 'APROBADA', 'BORRADOR', 'ANULADA') THEN
      RAISE EXCEPTION 'payroll_held_case of %: only a mark not yet sent is taken back (BR-PRL-052)', r.number USING ERRCODE = 'check_violation';
    END IF;
    allowed := allowed || ARRAY['removed_by', 'removed_at'];
  ELSIF OLD.stage = 'MARCADA' AND NEW.stage = 'CONTABILIDAD' THEN
    IF NEW.sent_by IS NULL OR NEW.round_id IS NOT NULL OR r.status <> 'APROBADA' THEN
      RAISE EXCEPTION 'payroll_held_case of %: sent to the accountant with the approval (BR-PRL-052)', r.number USING ERRCODE = 'check_violation';
    END IF;
    allowed := allowed || ARRAY['stage', 'sent_by', 'sent_at'];
  ELSIF OLD.stage = 'CONTABILIDAD' AND NEW.stage = 'GERENCIA' THEN
    IF NEW.outcome IS NULL OR NEW.round_id IS NULL OR NEW.round_id IS NOT DISTINCT FROM OLD.round_id OR NEW.answered_by IS NULL
       OR NEW.answered_by IS NOT DISTINCT FROM OLD.sent_by OR NEW.answered_by = OLD.marked_by
       OR NEW.answered_by IN (r.prepared_by, r.approved_by)
       OR EXISTS (SELECT 1 FROM public.payroll_run_maker m WHERE m.tenant_id = NEW.tenant_id AND m.run_id = NEW.run_id AND m.user_id = NEW.answered_by)
       OR NOT EXISTS (SELECT 1 FROM public.approval_round a WHERE a.tenant_id = NEW.tenant_id AND a.id = NEW.round_id
                       AND a.subject_type = 'PAYROLL_HELD_CASE' AND a.subject_id = NEW.id)
       OR NOT EXISTS (SELECT 1 FROM public.approval_step s WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id AND s.kind = 'SUBMIT'
                       AND s.actor_id = NEW.answered_by)
       OR NOT EXISTS (SELECT 1 FROM public.payroll_held_case_line c WHERE c.tenant_id = NEW.tenant_id AND c.held_case_id = NEW.id)
          AND NEW.outcome <> 'RETIRAR_ALTA' THEN
      RAISE EXCEPTION 'payroll_held_case of %: answered by the round''s submitter, an accountant who is neither the sender nor a maker of the run, with the outcome''s lines stored (BR-PRL-053)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    allowed := allowed || ARRAY['stage', 'round_id', 'outcome', 'answer_note', 'answered_by', 'answered_at'];
  ELSIF OLD.stage = 'GERENCIA' AND NEW.stage = 'CONTABILIDAD' THEN
    IF NEW.ask_note IS NULL OR NEW.asked_by IS NULL OR NEW.outcome IS NOT NULL OR NEW.answered_by IS NOT NULL OR NEW.answer_note IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_held_case of %: asked back to the accountant with a note and the answer cleared (BR-PRL-052)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    allowed := allowed || ARRAY['stage', 'ask_note', 'asked_by', 'asked_at', 'outcome', 'answer_note', 'answered_by', 'answered_at'];
  ELSIF OLD.stage = 'GERENCIA' AND NEW.stage = 'RESUELTA' THEN
    -- SoD (BR-APR-007, BR-PRL-053): the releaser is the one who gave the round's APPROVE step, and is none of the one who held the case, the one
    -- who answered it, the run's reviewer and its makers.
    IF NEW.released_by IS NULL OR NEW.final_net IS NULL
       OR NEW.released_by IN (OLD.marked_by, OLD.answered_by) OR NEW.released_by IS NOT DISTINCT FROM r.reviewed_by
       OR NEW.released_by IS NOT DISTINCT FROM r.prepared_by
       OR EXISTS (SELECT 1 FROM public.payroll_run_maker m WHERE m.tenant_id = NEW.tenant_id AND m.run_id = NEW.run_id AND m.user_id = NEW.released_by)
       OR NOT EXISTS (SELECT 1 FROM public.approval_round a JOIN public.approval_step s ON s.tenant_id = a.tenant_id AND s.round_id = a.id
                       WHERE a.tenant_id = NEW.tenant_id AND a.id = OLD.round_id AND a.status = 'APPROVED'
                         AND a.subject_type = 'PAYROLL_HELD_CASE' AND a.subject_id = NEW.id
                         AND s.kind = 'APPROVE' AND s.actor_id = NEW.released_by) THEN
      RAISE EXCEPTION 'payroll_held_case of %: released by the approver of its round, who did not hold or answer it and is no maker or reviewer of the run (BR-APR-007, BR-PRL-053)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    allowed := allowed || ARRAY['stage', 'released_by', 'released_at', 'final_net'];
  ELSIF OLD.stage = NEW.stage AND NEW.stage <> 'RESUELTA' THEN
    NULL;
  ELSE
    RAISE EXCEPTION 'payroll_held_case of %: % to % is not a move of a case (BR-PRL-052)', r.number, OLD.stage, NEW.stage USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - allowed) IS DISTINCT FROM (to_jsonb(OLD) - allowed) THEN
    RAISE EXCEPTION 'payroll_held_case of %: a move changes its own columns only (BR-PRL-052)', r.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER payroll_held_case_guard_tg BEFORE INSERT OR UPDATE ON payroll_held_case FOR EACH ROW EXECUTE FUNCTION payroll_held_case_guard();

-- The case's lines (security review, 2026-12-19): written in the answer stage only, for the case's own employee, and never once a lot holds the
-- case; a deferred check proves again every lot that holds it.
CREATE FUNCTION payroll_held_case_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c record;
BEGIN
  SELECT stage, removed_by, payroll_employee_id INTO c FROM public.payroll_held_case
   WHERE tenant_id = NEW.tenant_id AND id = NEW.held_case_id FOR SHARE;
  IF NOT FOUND OR c.stage <> 'CONTABILIDAD' OR c.removed_by IS NOT NULL OR c.payroll_employee_id <> NEW.payroll_employee_id
     OR EXISTS (SELECT 1 FROM public.payroll_lot_line x WHERE x.tenant_id = NEW.tenant_id AND x.held_case_id = NEW.held_case_id) THEN
    RAISE EXCEPTION 'payroll_held_case_line: written for the case''s employee while the case is with the accountant and no lot holds it (BR-PRL-052)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER payroll_held_case_line_guard_tg BEFORE INSERT ON payroll_held_case_line FOR EACH ROW EXECUTE FUNCTION payroll_held_case_line_guard();
CREATE FUNCTION payroll_held_case_line_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  x record;
BEGIN
  FOR x IN SELECT DISTINCT lot_id FROM public.payroll_lot_line WHERE tenant_id = NEW.tenant_id AND held_case_id = NEW.held_case_id ORDER BY lot_id LOOP
    PERFORM public.payroll_lot_agrees(NEW.tenant_id, x.lot_id);
  END LOOP;
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER payroll_held_case_line_check_tg AFTER INSERT ON payroll_held_case_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_held_case_line_check();
-- Written once (security review, 2026-12-19): the snapshot's rows, the lot's lines, the case's lines and the run's makers are inserted and never
-- updated, whoever writes: the guards above check an insert, so an UPDATE would slip past every one of them.
CREATE FUNCTION payroll_written_once_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION '%: a row is written once and never updated (BR-PRL-051, BR-PRL-052)', TG_TABLE_NAME USING ERRCODE = 'check_violation';
END
$$;
CREATE TRIGGER payroll_run_recipient_no_update_tg BEFORE UPDATE ON payroll_run_recipient FOR EACH ROW EXECUTE FUNCTION payroll_written_once_guard();
CREATE TRIGGER payroll_lot_line_no_update_tg BEFORE UPDATE ON payroll_lot_line FOR EACH ROW EXECUTE FUNCTION payroll_written_once_guard();
CREATE TRIGGER payroll_held_case_line_no_update_tg BEFORE UPDATE ON payroll_held_case_line FOR EACH ROW EXECUTE FUNCTION payroll_written_once_guard();
CREATE TRIGGER payroll_run_maker_no_update_tg BEFORE UPDATE ON payroll_run_maker FOR EACH ROW EXECUTE FUNCTION payroll_written_once_guard();
