-- T-ASOC S5, stage 1: the association's collections (ADR-0030, V338:Q6; UC-ASO-060..078; BR-ASO-022..028, BR-ASO-021; BR-APR-002, BR-APR-007;
-- ADR-0017 amendment 27; owner module `association`). No posting: every `entry_id` here is S6's (nullable, no foreign key until `aso_posting`).
-- PROVISIONAL STAMP: HR-1 holds 060300..060600 and RUN-2 sits above; the coordinator renames this file at the final rebase.
--   * `association_lot`: the HR deduction lot of a month (`RH-YYYYMM-NNN`), its frozen rows (one per due instalment), EMITIDO -> ENVIADO ->
--     APLICADO or ANULADO (through the `ASOC_LOT_CANCEL` round, a request by one person and a decision by another);
--   * `association_lot_return`: every upload of HR's return, kept whole (the server's own copy of the file, its SHA-256, the payroll entry's
--     reference, date and total, the cell errors and the parsed deductions), written once and never changed;
--   * `association_loan_payment`: a payment applied to a loan (`CB-NNNNNN`): an instalment (`CUOTA`), the recovery of arrears
--     (`RECUPERACION`), an extra capital payment (`ABONO_CAPITAL`) or one row of an applied lot (`LOTE`); it freezes the loan's standing before
--     and after, the instalment it took, the split per instalment and the instalments still owed after it;
--   * `association_loan_plan_revision`: the instalments still to come after an extra capital payment shortened the plan, keyed to that payment
--     (the original plan, `association_loan_instalment`, is never changed);
--   * `association_instalment_exception`: a request to collect less than the next instalment (`EX-NNNNNN`), decided by the credit's route;
--   * `association_loan` gains `instalments_taken` and the application's grant on its standing; `association_loan_guard` and
--     `association_disbursement_guard` are restated whole from `V20261219060200__aso_disbursement`.
--
-- THE STANDING. A loan's `balance`, `interest_due`, `arrears`, `payments_applied` and `instalments_taken` are what its LIVE payments imply,
-- and the database proves it three ways. (1) Each payment row carries the standing before and after, and its guard checks the chain: the
-- row's "before" is the previous live payment's "after" (or the opening values of the disbursement), `balance_after = balance_before - capital`,
-- the instalment taken is the next one (`taken_before + 1`, from the live plan: the original row, or the revision of the last live extra
-- payment), and the split (`lines`) and the owed instalments (`carry_after`) conserve every cent per instalment, interest first and oldest
-- first (BR-ASO-023). What it cannot recompute is the plan's arithmetic after an extra payment from the loan's terms: the revision's rows are
-- checked here (numbering, dates, the chain of balances, the interest of each period, the instalment kept, the end at zero) and the exact
-- engine is the service's. (2) The loan guard lets VIGENTE -> VIGENTE and VIGENTE -> PAGADO happen only with `payments_applied` moving by one
-- and the standing equal to `association_loan_expected_standing` (the last live payment's "after", or the opening values after a void), by the
-- person who recorded (or voided) that payment; PAGADO exactly when balance and interest due are both zero. (3) Deferred constraint triggers on
-- the payment, the revision and the loan call the same function at commit. A void restores the standing of the previous live payment; a
-- payment that settled the loan is not voided (PAGADO is final).
--
-- Statement order (the service's, as stage 3's): the payment row first, then (an extra payment's) revision rows in number order, then the
-- loan's update; the loan guard reads the newest payment `FOR SHARE`.
--
-- Lock order (one direction, no cycle; `backend/CLAUDE.md`). The loan row is the mutex of every payment, exception and lot membership.
--   * Issue a lot: the loans in id order `FOR SHARE` (the guard takes them in id order too), then the company's advisory lock
--     `association.loan:<tenant>` (the number `RH-`), then the lot's insert.
--   * Apply a lot: the lot `FOR NO KEY UPDATE`, the lot's update to APLICADO, the loans in id order `FOR NO KEY UPDATE`, the payments, each loan's
--     update (the advisory lock for `CB-` after the loans').
--   * A manual payment: the loan `FOR NO KEY UPDATE`, then the advisory lock for `CB-`; whether an open lot holds the loan is read in a plain
--     query after the loan lock, never with a lock on the lot (a lot's apply holds the lot and then the loans: taking them the other way is a
--     cycle). An exception's request and decision: the loan, then the exception; the number `EX-` after the loan.
--   * Cancel a lot: the lot `FOR NO KEY UPDATE`, the engine's round and step, the lot's update.
--
-- Standard columns: `association_lot`, `association_loan_payment` and `association_instalment_exception` keep the full set (`created_*` is the
-- issue, the recording or the request). `association_lot_return` and `association_loan_plan_revision` are written once and never changed:
-- `created_at` and `created_by` only, no `version` and no `updated_*`, every UPDATE and DELETE refused for the owner too (db/CLAUDE.md,
-- "Standard columns"). The application never deletes. None is a counter: no `COUNTERS.md` row.
--
-- Indexes, each for a named query of UseCase-ASO.md:
--   - `association_lot_number_uq`: the number; `association_lot_list_ix (tenant_id, month DESC, number DESC)`: UC-ASO-062's default order;
--     `association_lot_status_ix (tenant_id, status, month DESC, number DESC)`: its status filter;
--   - `association_lot_live_month_uq (tenant_id, month) WHERE status IN ('EMITIDO','ENVIADO')`: BR-ASO-024's one live non-applied lot per month,
--     UC-ASO-061's check and the guard's open-lot reads (an open lot is one of at most a few rows);
--   - `association_lot_applied_sha_uq (tenant_id, applied_sha256) WHERE applied_sha256 IS NOT NULL`: BR-ASO-026's file applied once;
--     `association_lot_file_uq`, `association_lot_applied_return_ix`, `association_lot_cancel_round_uq`: the foreign keys and the round's lookup;
--   - `association_lot_return_lot_ix (tenant_id, lot_id, created_at, id)`: a lot's returns in order, its last return (UC-ASO-065, 066, 075);
--     `association_lot_return_file_uq`: one file per return and its foreign key;
--   - `association_payment_number_uq`, `association_payment_loan_seq_uq (tenant_id, loan_id, seq)`: UC-ASO-043's payments in order, the chain's
--     previous payment and the last live one; `association_payment_reference_uq (tenant_id, loan_id, normalised reference) WHERE REGISTRADO`:
--     BR-ASO-025's reference unused on the loan; `association_payment_lot_loan_uq (tenant_id, lot_id, loan_id) WHERE LOTE and REGISTRADO`: one
--     live payment per loan and lot; `association_payment_lot_ix`, `association_payment_exception_ix`: the foreign keys and the lot's payments;
--   - `association_plan_revision_number_uq (tenant_id, payment_id, number)`: UC-ASO-078's remaining plan and the live-plan reads;
--     `association_plan_revision_loan_ix`: the loan's foreign key;
--   - `association_exception_number_uq`, `association_exception_reference_uq (tenant_id, normalised reference)`: BR-ASO-028's unique reference;
--     `association_exception_open_uq (tenant_id, loan_id, instalment) WHERE PENDIENTE or AUTORIZADA`: one open exception per instalment;
--     `association_exception_queue_ix (tenant_id, (status <> 'PENDIENTE'), number DESC)`: UC-ASO-073's queue, pending first;
--     `association_exception_loan_ix (tenant_id, loan_id, instalment DESC, id)`: UC-ASO-043's exceptions and the guards' reads.

-- 1 ---------------------------------------------------------------------------------------------------------------
-- The number of instalments taken (due, whether paid or not): the next instalment is `instalments_taken + 1`. The standing's check is
-- restated whole (V20261219060200): the standing exists from VIGENTE on; the owed amounts are inside the balance; a loan with nothing left to
-- pay is PAGADO and a loan that is PAGADO owes nothing.
ALTER TABLE association_loan
  ADD COLUMN instalments_taken integer NOT NULL DEFAULT 0 CONSTRAINT association_loan_instalments_taken_ck CHECK (instalments_taken >= 0);
ALTER TABLE association_loan DROP CONSTRAINT association_loan_standing_ck;
ALTER TABLE association_loan
  ADD CONSTRAINT association_loan_standing_ck CHECK (
    (status IN ('VIGENTE', 'PAGADO') AND num_nonnulls(balance, interest_due, arrears) = 3 AND balance <= amount
       AND instalments_taken <= coalesce(term_months, 1))
    OR (status NOT IN ('VIGENTE', 'PAGADO') AND num_nonnulls(balance, interest_due, arrears) = 0 AND payments_applied = 0
       AND instalments_taken = 0)),
  ADD CONSTRAINT association_loan_owed_ck CHECK (
    status NOT IN ('VIGENTE', 'PAGADO')
    OR (interest_due <= arrears AND arrears - interest_due <= balance
        AND (status = 'PAGADO') = (balance = 0 AND interest_due = 0)));

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_lot (
  -- Generated by the application: the lot's file is owned by this id.
  id                    uuid        PRIMARY KEY,
  tenant_id             uuid        NOT NULL REFERENCES tenant (id),
  number                text        NOT NULL CONSTRAINT association_lot_number_ck CHECK (number ~ '^RH-[0-9]{6}-[0-9]{3,}$'),
  month                 text        NOT NULL CONSTRAINT association_lot_month_ck CHECK (month ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
  status                text        NOT NULL CONSTRAINT association_lot_status_ck CHECK (status IN ('EMITIDO', 'ENVIADO', 'APLICADO', 'ANULADO')),
  -- The frozen rows, one per loan: loanId, loanNumber, memberCode, memberName, product, instalment, dueOn, planned, expected, exceptionId,
  -- opening, interest, loanVersion (BR-ASO-024). Never changed after the insert.
  rows                  jsonb       NOT NULL CONSTRAINT association_lot_rows_ck CHECK (jsonb_typeof(rows) = 'array'),
  row_count             integer     NOT NULL CONSTRAINT association_lot_row_count_ck CHECK (row_count >= 1),
  expected_total        bigint      NOT NULL CONSTRAINT association_lot_expected_total_ck CHECK (expected_total >= 0),
  file_id               uuid        NOT NULL,
  sent_reference        text        CONSTRAINT association_lot_sent_reference_ck
                                      CHECK (btrim(sent_reference) = sent_reference AND char_length(sent_reference) BETWEEN 1 AND 80
                                             AND sent_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  sent_by               uuid,
  sent_at               timestamptz,
  cancel_round_id       uuid,
  cancel_reason         text        CONSTRAINT association_lot_cancel_reason_ck
                                      CHECK (btrim(cancel_reason) = cancel_reason AND char_length(cancel_reason) BETWEEN 5 AND 300
                                             AND cancel_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  cancel_requested_by   uuid,
  cancel_requested_at   timestamptz,
  cancelled_by          uuid,
  cancelled_at          timestamptz,
  applied_return_id     uuid,
  applied_sha256        text        CONSTRAINT association_lot_applied_sha_ck CHECK (applied_sha256 ~ '^[0-9a-f]{64}$'),
  applied_by            uuid,
  applied_at            timestamptz,
  -- S6's: the DI that posts the applied lot.
  entry_id              uuid,
  created_at            timestamptz NOT NULL DEFAULT now(),
  created_by            uuid        NOT NULL,
  updated_at            timestamptz NOT NULL DEFAULT now(),
  updated_by            uuid,
  version               bigint      NOT NULL DEFAULT 1,
  CONSTRAINT association_lot_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT association_lot_file_fk FOREIGN KEY (tenant_id, file_id) REFERENCES stored_file (tenant_id, id),
  CONSTRAINT association_lot_number_month_ck CHECK (substring(number FROM 4 FOR 6) = replace(month, '-', '')),
  -- The sending is recorded before a return is accepted: ENVIADO and later (APLICADO) hold it whole, EMITIDO none; a lot cancelled from
  -- EMITIDO has none and one cancelled from ENVIADO has it.
  CONSTRAINT association_lot_sent_ck CHECK (
    num_nonnulls(sent_reference, sent_by, sent_at) IN (0, 3)
    AND (status NOT IN ('ENVIADO', 'APLICADO') OR sent_reference IS NOT NULL)
    AND (status <> 'EMITIDO' OR sent_reference IS NULL)),
  -- A cancellation request: four columns, whole or none; ANULADO has them and its decision; no other status holds a decision; an applied lot
  -- has no open request.
  CONSTRAINT association_lot_cancel_ck CHECK (
    num_nonnulls(cancel_round_id, cancel_reason, cancel_requested_by, cancel_requested_at) IN (0, 4)
    AND (status = 'ANULADO') = (cancelled_by IS NOT NULL)
    AND (cancelled_by IS NULL) = (cancelled_at IS NULL)
    AND (status <> 'ANULADO' OR cancel_round_id IS NOT NULL)
    AND (status <> 'APLICADO' OR cancel_round_id IS NULL)),
  -- BR-ASO-027, BR-APR-002, BR-APR-007: whoever asks for a cancellation neither approves nor rejects it, the administrator included.
  CONSTRAINT association_lot_cancel_author_ck CHECK (cancelled_by IS NULL OR cancelled_by IS DISTINCT FROM cancel_requested_by),
  -- BR-ASO-026: the applied return, its hash and who applied it, whole, exactly when APLICADO.
  CONSTRAINT association_lot_applied_ck CHECK (
    (status = 'APLICADO') = (num_nonnulls(applied_return_id, applied_sha256, applied_by, applied_at) = 4)
    AND num_nonnulls(applied_return_id, applied_sha256, applied_by, applied_at) IN (0, 4)),
  CONSTRAINT association_lot_entry_ck CHECK (entry_id IS NULL OR status = 'APLICADO')
);
CREATE UNIQUE INDEX association_lot_number_uq ON association_lot (tenant_id, number);
CREATE UNIQUE INDEX association_lot_live_month_uq ON association_lot (tenant_id, month) WHERE status IN ('EMITIDO', 'ENVIADO');
CREATE UNIQUE INDEX association_lot_applied_sha_uq ON association_lot (tenant_id, applied_sha256) WHERE applied_sha256 IS NOT NULL;
CREATE UNIQUE INDEX association_lot_file_uq ON association_lot (tenant_id, file_id);
CREATE UNIQUE INDEX association_lot_cancel_round_uq ON association_lot (tenant_id, cancel_round_id) WHERE cancel_round_id IS NOT NULL;
CREATE INDEX association_lot_list_ix ON association_lot (tenant_id, month DESC, number DESC);
CREATE INDEX association_lot_status_ix ON association_lot (tenant_id, status, month DESC, number DESC);

CREATE TABLE association_lot_return (
  id                       uuid        PRIMARY KEY,
  tenant_id                uuid        NOT NULL REFERENCES tenant (id),
  lot_id                   uuid        NOT NULL,
  -- The server's own copy of the upload (part `retorno-copia`), whose bytes were hashed.
  file_id                  uuid        NOT NULL,
  sha256                   text        NOT NULL CONSTRAINT association_lot_return_sha_ck CHECK (sha256 ~ '^[0-9a-f]{64}$'),
  payroll_entry_reference  text        NOT NULL CONSTRAINT association_lot_return_reference_ck
                                         CHECK (btrim(payroll_entry_reference) = payroll_entry_reference
                                                AND char_length(payroll_entry_reference) BETWEEN 1 AND 80
                                                AND payroll_entry_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  payroll_entry_date       date        NOT NULL,
  payroll_entry_total      bigint      NOT NULL CONSTRAINT association_lot_return_total_ck CHECK (payroll_entry_total >= 0),
  -- [{cell, code}]: empty exactly when the return is clean (BR-ASO-025).
  errors                   jsonb       NOT NULL CONSTRAINT association_lot_return_errors_ck CHECK (jsonb_typeof(errors) = 'array'),
  -- [{loanId, deducted, reason}]: what the file said per loan (empty when the file could not be read).
  deductions               jsonb       NOT NULL CONSTRAINT association_lot_return_deductions_ck CHECK (jsonb_typeof(deductions) = 'array'),
  actual_total             bigint      CONSTRAINT association_lot_return_actual_ck CHECK (actual_total >= 0),
  created_at               timestamptz NOT NULL DEFAULT now(),
  created_by               uuid        NOT NULL,
  CONSTRAINT association_lot_return_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT association_lot_return_lot_fk FOREIGN KEY (tenant_id, lot_id) REFERENCES association_lot (tenant_id, id),
  CONSTRAINT association_lot_return_file_fk FOREIGN KEY (tenant_id, file_id) REFERENCES stored_file (tenant_id, id),
  -- A clean return is one whose rows sum to the payroll entry's total (BR-ASO-025).
  CONSTRAINT association_lot_return_clean_ck CHECK (
    jsonb_array_length(errors) > 0 OR (actual_total IS NOT NULL AND actual_total = payroll_entry_total AND jsonb_array_length(deductions) >= 1))
);
CREATE INDEX association_lot_return_lot_ix ON association_lot_return (tenant_id, lot_id, created_at, id);
CREATE UNIQUE INDEX association_lot_return_file_uq ON association_lot_return (tenant_id, file_id);
ALTER TABLE association_lot
  ADD CONSTRAINT association_lot_applied_return_fk FOREIGN KEY (tenant_id, applied_return_id) REFERENCES association_lot_return (tenant_id, id);
CREATE INDEX association_lot_applied_return_ix ON association_lot (tenant_id, applied_return_id) WHERE applied_return_id IS NOT NULL;

CREATE TABLE association_instalment_exception (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  number              text        NOT NULL CONSTRAINT association_exception_number_ck CHECK (number ~ '^EX-[0-9]{6,}$'),
  loan_id             uuid        NOT NULL,
  instalment          integer     NOT NULL CONSTRAINT association_exception_instalment_ck CHECK (instalment >= 1),
  due_on              date        NOT NULL,
  -- The instalment's amount in the live plan when requested, and the amount asked: below it, 0 is a suspension (BR-ASO-028).
  planned             bigint      NOT NULL CONSTRAINT association_exception_planned_ck CHECK (planned > 0),
  amount              bigint      NOT NULL CONSTRAINT association_exception_amount_ck CHECK (amount >= 0 AND amount < planned),
  reason              text        NOT NULL CONSTRAINT association_exception_reason_ck
                                    CHECK (reason IN ('EMERGENCIA_FAMILIAR', 'SUSPENSION_O_ACCIDENTE', 'FALLECIMIENTO_FAMILIAR', 'OTRA')),
  reference           text        NOT NULL CONSTRAINT association_exception_reference_ck
                                    CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 90 AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  status              text        NOT NULL CONSTRAINT association_exception_status_ck
                                    CHECK (status IN ('PENDIENTE', 'AUTORIZADA', 'RECHAZADA', 'REVOCADA')),
  decided_by          uuid,
  decided_at          timestamptz,
  -- The permission the decider used: `association_exception.approve` (the Gerencia, up to the limit) or `.approve_unlimited` (BR-ASO-028).
  decided_with        text        CONSTRAINT association_exception_decided_with_ck CHECK (decided_with IN ('APPROVE', 'APPROVE_UNLIMITED')),
  decision_reference  text        CONSTRAINT association_exception_decision_reference_ck
                                    CHECK (btrim(decision_reference) = decision_reference AND char_length(decision_reference) BETWEEN 1 AND 120
                                           AND decision_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  revoked_by          uuid,
  revoked_at          timestamptz,
  revoke_reason       text        CONSTRAINT association_exception_revoke_reason_ck
                                    CHECK (btrim(revoke_reason) = revoke_reason AND char_length(revoke_reason) BETWEEN 1 AND 300
                                           AND revoke_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT association_exception_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT association_exception_loan_fk FOREIGN KEY (tenant_id, loan_id) REFERENCES association_loan (tenant_id, id),
  CONSTRAINT association_exception_decision_ck CHECK (
    (status = 'PENDIENTE' AND num_nonnulls(decided_by, decided_at, decided_with, decision_reference, revoked_by, revoked_at, revoke_reason) = 0)
    OR (status IN ('AUTORIZADA', 'RECHAZADA')
        AND num_nonnulls(decided_by, decided_at, decided_with, decision_reference) = 4
        AND num_nonnulls(revoked_by, revoked_at, revoke_reason) = 0)
    OR (status = 'REVOCADA' AND num_nonnulls(decided_by, decided_at, decided_with, decision_reference, revoked_by, revoked_at, revoke_reason) = 7)),
  -- BR-ASO-028, BR-APR-007: whoever requested an exception neither decides nor revokes it, the administrator included.
  CONSTRAINT association_exception_decider_ck CHECK (decided_by IS NULL OR decided_by <> created_by),
  CONSTRAINT association_exception_revoker_ck CHECK (revoked_by IS NULL OR revoked_by <> created_by)
);
CREATE UNIQUE INDEX association_exception_number_uq ON association_instalment_exception (tenant_id, number);
CREATE UNIQUE INDEX association_exception_reference_uq ON association_instalment_exception
  (tenant_id, lower(regexp_replace(reference, '[[:space:]]+', ' ', 'g')));
CREATE UNIQUE INDEX association_exception_open_uq ON association_instalment_exception (tenant_id, loan_id, instalment)
  WHERE status IN ('PENDIENTE', 'AUTORIZADA');
CREATE INDEX association_exception_queue_ix ON association_instalment_exception (tenant_id, (status <> 'PENDIENTE'), number DESC);
CREATE INDEX association_exception_loan_ix ON association_instalment_exception (tenant_id, loan_id, instalment DESC, id);

CREATE TABLE association_loan_payment (
  id                    uuid        PRIMARY KEY,
  tenant_id             uuid        NOT NULL REFERENCES tenant (id),
  number                text        NOT NULL CONSTRAINT association_payment_number_ck CHECK (number ~ '^CB-[0-9]{6,}$'),
  loan_id               uuid        NOT NULL,
  -- 1, 2, 3 ... per loan, voided payments included: the order of the loan's movements.
  seq                   integer     NOT NULL CONSTRAINT association_payment_seq_ck CHECK (seq >= 1),
  kind                  text        NOT NULL CONSTRAINT association_payment_kind_ck
                                      CHECK (kind IN ('CUOTA', 'RECUPERACION', 'ABONO_CAPITAL', 'LOTE')),
  lot_id                uuid,
  exception_id          uuid,
  paid_on               date        NOT NULL,
  reference             text        NOT NULL CONSTRAINT association_payment_reference_ck
                                      CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 80 AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  -- The instalment this payment took (taken: due, whether paid or not) and its interest and capital in the live plan; none for a recovery
  -- or an extra payment.
  instalment            integer     CONSTRAINT association_payment_instalment_ck CHECK (instalment >= 1),
  taken_interest        bigint      NOT NULL CONSTRAINT association_payment_taken_interest_ck CHECK (taken_interest >= 0),
  taken_capital         bigint      NOT NULL CONSTRAINT association_payment_taken_capital_ck CHECK (taken_capital >= 0),
  -- planned: the instalment's amount (CUOTA, LOTE), the arrears (RECUPERACION), 0 (ABONO_CAPITAL); requested: what was asked (an authorised
  -- exception's amount for a LOTE row, else planned); amount: what was received, interest first.
  planned               bigint      NOT NULL CONSTRAINT association_payment_planned_ck CHECK (planned >= 0),
  requested             bigint      NOT NULL CONSTRAINT association_payment_requested_ck CHECK (requested >= 0),
  amount                bigint      NOT NULL CONSTRAINT association_payment_amount_ck CHECK (amount >= 0 AND (amount > 0 OR kind = 'LOTE')),
  interest              bigint      NOT NULL CONSTRAINT association_payment_interest_ck CHECK (interest >= 0),
  capital               bigint      NOT NULL CONSTRAINT association_payment_capital_ck CHECK (capital >= 0),
  reason                text        CONSTRAINT association_payment_reason_ck
                                      CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 3 AND 300 AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  -- [{instalment (null: the extra payment), interest, capital}], only the non-zero ones.
  lines                 jsonb       NOT NULL CONSTRAINT association_payment_lines_ck CHECK (jsonb_typeof(lines) = 'array'),
  balance_before        bigint      NOT NULL CONSTRAINT association_payment_balance_before_ck CHECK (balance_before >= 0),
  interest_due_before   bigint      NOT NULL CONSTRAINT association_payment_interest_due_before_ck CHECK (interest_due_before >= 0),
  arrears_before        bigint      NOT NULL CONSTRAINT association_payment_arrears_before_ck CHECK (arrears_before >= 0),
  taken_before          integer     NOT NULL CONSTRAINT association_payment_taken_before_ck CHECK (taken_before >= 0),
  balance_after         bigint      NOT NULL CONSTRAINT association_payment_balance_after_ck CHECK (balance_after >= 0),
  interest_due_after    bigint      NOT NULL CONSTRAINT association_payment_interest_due_after_ck CHECK (interest_due_after >= 0),
  arrears_after         bigint      NOT NULL CONSTRAINT association_payment_arrears_after_ck CHECK (arrears_after >= 0),
  taken_after           integer     NOT NULL CONSTRAINT association_payment_taken_after_ck CHECK (taken_after >= 0),
  -- [{instalment, dueOn, interest, capital}]: what is still owed per instalment after this payment.
  carry_after           jsonb       NOT NULL CONSTRAINT association_payment_carry_ck CHECK (jsonb_typeof(carry_after) = 'array'),
  -- S6's: the DI that posts a manual payment (a LOTE row is posted with its lot).
  entry_id              uuid,
  status                text        NOT NULL DEFAULT 'REGISTRADO' CONSTRAINT association_payment_status_ck CHECK (status IN ('REGISTRADO', 'ANULADO')),
  void_reason           text        CONSTRAINT association_payment_void_reason_ck
                                      CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 200
                                             AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at             timestamptz,
  voided_by             uuid,
  created_at            timestamptz NOT NULL DEFAULT now(),
  created_by            uuid        NOT NULL,
  updated_at            timestamptz NOT NULL DEFAULT now(),
  updated_by            uuid,
  version               bigint      NOT NULL DEFAULT 1,
  CONSTRAINT association_payment_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT association_payment_loan_fk FOREIGN KEY (tenant_id, loan_id) REFERENCES association_loan (tenant_id, id),
  CONSTRAINT association_payment_lot_fk FOREIGN KEY (tenant_id, lot_id) REFERENCES association_lot (tenant_id, id),
  CONSTRAINT association_payment_exception_fk FOREIGN KEY (tenant_id, exception_id) REFERENCES association_instalment_exception (tenant_id, id),
  CONSTRAINT association_payment_split_ck CHECK (amount = interest + capital),
  -- BR-ASO-022: the shape of each kind.
  CONSTRAINT association_payment_kind_shape_ck CHECK (
    (kind = 'CUOTA' AND lot_id IS NULL AND exception_id IS NULL AND instalment IS NOT NULL AND planned = taken_interest + taken_capital
       AND requested = planned AND amount BETWEEN 1 AND planned)
    OR (kind = 'LOTE' AND lot_id IS NOT NULL AND instalment IS NOT NULL AND planned = taken_interest + taken_capital
       AND requested <= planned AND amount <= requested AND (exception_id IS NOT NULL) = (requested < planned))
    OR (kind = 'RECUPERACION' AND lot_id IS NULL AND exception_id IS NULL AND instalment IS NULL AND taken_interest = 0 AND taken_capital = 0
       AND planned = arrears_before AND requested = planned AND amount BETWEEN 1 AND planned)
    OR (kind = 'ABONO_CAPITAL' AND lot_id IS NULL AND exception_id IS NULL AND instalment IS NULL AND taken_interest = 0 AND taken_capital = 0
       AND planned = 0 AND requested = 0 AND interest = 0 AND amount >= 1)),
  -- A difference from what was asked needs its reason, and an exact payment has none. An extra payment is never "different" and a recovery
  -- takes none (a partial recovery is simply less than the arrears; UC-ASO-069 E3).
  CONSTRAINT association_payment_reason_shape_ck CHECK (
    (kind IN ('ABONO_CAPITAL', 'RECUPERACION') AND reason IS NULL)
    OR (kind IN ('CUOTA', 'LOTE') AND ((amount = requested AND reason IS NULL) OR (amount <> requested AND reason IS NOT NULL)))),
  -- BR-ASO-023: the standing moves by what was paid; capital is paid only once every owed interest is (interest first).
  CONSTRAINT association_payment_chain_ck CHECK (
    balance_after = balance_before - capital
    AND taken_after = taken_before + (CASE WHEN instalment IS NULL THEN 0 ELSE 1 END)
    AND interest_due_after <= arrears_after AND arrears_after - interest_due_after <= balance_after
    AND (kind = 'ABONO_CAPITAL' OR capital = 0 OR interest_due_after = 0)),
  CONSTRAINT association_payment_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADO' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  -- BR-APR-007: whoever recorded a payment cannot void it, the owner role and the administrator included.
  CONSTRAINT association_payment_void_author_ck CHECK (voided_by IS NULL OR voided_by <> created_by)
);
CREATE UNIQUE INDEX association_payment_number_uq ON association_loan_payment (tenant_id, number);
CREATE UNIQUE INDEX association_payment_loan_seq_uq ON association_loan_payment (tenant_id, loan_id, seq);
CREATE UNIQUE INDEX association_payment_reference_uq ON association_loan_payment
  (tenant_id, loan_id, lower(regexp_replace(reference, '[[:space:]]+', ' ', 'g'))) WHERE status = 'REGISTRADO';
CREATE UNIQUE INDEX association_payment_lot_loan_uq ON association_loan_payment (tenant_id, lot_id, loan_id)
  WHERE kind = 'LOTE' AND status = 'REGISTRADO';
CREATE INDEX association_payment_lot_ix ON association_loan_payment (tenant_id, lot_id) WHERE lot_id IS NOT NULL;
CREATE INDEX association_payment_exception_ix ON association_loan_payment (tenant_id, exception_id) WHERE exception_id IS NOT NULL;

CREATE TABLE association_loan_plan_revision (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  loan_id     uuid        NOT NULL,
  payment_id  uuid        NOT NULL,
  number      integer     NOT NULL CONSTRAINT association_plan_revision_number_ck CHECK (number >= 1),
  due_on      date        NOT NULL,
  opening     bigint      NOT NULL CONSTRAINT association_plan_revision_opening_ck CHECK (opening > 0),
  interest    bigint      NOT NULL CONSTRAINT association_plan_revision_interest_ck CHECK (interest >= 0),
  capital     bigint      NOT NULL CONSTRAINT association_plan_revision_capital_ck CHECK (capital >= 0),
  payment     bigint      NOT NULL CONSTRAINT association_plan_revision_payment_ck CHECK (payment > 0),
  closing     bigint      NOT NULL CONSTRAINT association_plan_revision_closing_ck CHECK (closing >= 0),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid        NOT NULL,
  CONSTRAINT association_plan_revision_loan_fk FOREIGN KEY (tenant_id, loan_id) REFERENCES association_loan (tenant_id, id),
  CONSTRAINT association_plan_revision_payment_fk FOREIGN KEY (tenant_id, payment_id) REFERENCES association_loan_payment (tenant_id, id),
  CONSTRAINT association_plan_revision_number_uq UNIQUE (tenant_id, payment_id, number),
  CONSTRAINT association_plan_revision_balance_ck CHECK (opening + interest - payment = closing AND payment = interest + capital)
);
CREATE INDEX association_plan_revision_loan_ix ON association_loan_plan_revision (tenant_id, loan_id, payment_id);

-- 3 ---------------------------------------------------------------------------------------------------------------
-- Readers shared by the guards. They run as the caller (RLS applies) and lock nothing.

-- The live plan's row for an instalment: the revision of the loan's last live extra payment when there is one (it covers every instalment not
-- yet taken, and ends where the shortened plan does), else the original plan's row.
CREATE FUNCTION association_plan_row(p_tenant uuid, p_loan uuid, p_number integer)
RETURNS TABLE (due date, open_bal bigint, int_amt bigint, cap_amt bigint, pay_amt bigint, is_revised boolean)
LANGUAGE plpgsql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  latest uuid;
BEGIN
  SELECT p.id INTO latest FROM public.association_loan_plan_revision r
    JOIN public.association_loan_payment p ON p.tenant_id = r.tenant_id AND p.id = r.payment_id
   WHERE r.tenant_id = p_tenant AND r.loan_id = p_loan AND p.status = 'REGISTRADO'
   ORDER BY p.seq DESC LIMIT 1;
  IF latest IS NOT NULL THEN
    RETURN QUERY SELECT r.due_on, r.opening, r.interest, r.capital, r.payment, true
      FROM public.association_loan_plan_revision r WHERE r.tenant_id = p_tenant AND r.payment_id = latest AND r.number = p_number;
  ELSE
    RETURN QUERY SELECT i.due_on, i.opening, i.interest, i.capital, i.payment, false
      FROM public.association_loan_instalment i WHERE i.tenant_id = p_tenant AND i.loan_id = p_loan AND i.number = p_number;
  END IF;
END
$$;

-- What the loan's standing must be: the last live payment's "after", or the opening values (the amount, nothing owed, nothing taken).
CREATE FUNCTION association_loan_expected_standing(p_tenant uuid, p_loan uuid)
RETURNS TABLE (n integer, bal bigint, int_due bigint, arr bigint, taken integer)
LANGUAGE plpgsql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  amt bigint;
  c   integer;
  lp  record;
BEGIN
  SELECT l.amount INTO amt FROM public.association_loan l WHERE l.tenant_id = p_tenant AND l.id = p_loan;
  SELECT count(*)::integer INTO c FROM public.association_loan_payment p
   WHERE p.tenant_id = p_tenant AND p.loan_id = p_loan AND p.status = 'REGISTRADO';
  SELECT p.balance_after, p.interest_due_after, p.arrears_after, p.taken_after INTO lp FROM public.association_loan_payment p
   WHERE p.tenant_id = p_tenant AND p.loan_id = p_loan AND p.status = 'REGISTRADO' ORDER BY p.seq DESC LIMIT 1;
  IF FOUND THEN
    RETURN QUERY SELECT c, lp.balance_after, lp.interest_due_after, lp.arrears_after, lp.taken_after;
  ELSE
    RETURN QUERY SELECT 0, amt, 0::bigint, 0::bigint, 0;
  END IF;
END
$$;

-- Whether an open lot (EMITIDO or ENVIADO) holds the loan: the loan then takes payments from the lot only (BR-ASO-022).
CREATE FUNCTION association_lot_holds(p_tenant uuid, p_loan uuid) RETURNS boolean
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT EXISTS (SELECT 1 FROM public.association_lot l
                  WHERE l.tenant_id = p_tenant AND l.status IN ('EMITIDO', 'ENVIADO')
                    AND l.rows @> jsonb_build_array(jsonb_build_object('loanId', p_loan::text)))
$$;

-- BR-ASO-023: the split of a payment, checked against the instalments owed before it. Every cent is accounted for per instalment (what was
-- owed, plus the instalment the payment takes, less what it pays, is what is owed after), interest is paid oldest instalment first, then
-- capital oldest first, the extra payment's own line (no instalment) only once no owed capital is left, and a payment never pays more
-- than is owed.
CREATE FUNCTION association_payment_split_check(p public.association_loan_payment) RETURNS void
LANGUAGE plpgsql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  prior jsonb;
  bad   integer;
  si    bigint;
  sc    bigint;
  a_n   integer;
  d_n   integer;
BEGIN
  IF jsonb_typeof(p.lines) IS DISTINCT FROM 'array' OR jsonb_typeof(p.carry_after) IS DISTINCT FROM 'array' THEN
    RAISE EXCEPTION 'association_loan_payment %: the split and the owed instalments are arrays', p.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) INTO bad FROM jsonb_array_elements(p.lines) x
   WHERE jsonb_typeof(x) <> 'object' OR coalesce(x ->> 'interest', '') !~ '^[0-9]{1,15}$' OR coalesce(x ->> 'capital', '') !~ '^[0-9]{1,15}$'
      OR (x ->> 'interest')::bigint + (x ->> 'capital')::bigint = 0
      OR (x -> 'instalment' IS NOT NULL AND jsonb_typeof(x -> 'instalment') <> 'null' AND coalesce(x ->> 'instalment', '') !~ '^[0-9]{1,4}$');
  IF bad > 0 THEN
    RAISE EXCEPTION 'association_loan_payment %: every line of the split has an instalment (or none), an interest and a capital, not both zero (BR-ASO-023)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) INTO bad FROM jsonb_array_elements(p.carry_after) x
   WHERE jsonb_typeof(x) <> 'object' OR coalesce(x ->> 'instalment', '') !~ '^[0-9]{1,4}$' OR coalesce(x ->> 'interest', '') !~ '^[0-9]{1,15}$'
      OR coalesce(x ->> 'capital', '') !~ '^[0-9]{1,15}$' OR coalesce(x ->> 'dueOn', '') !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
      OR (x ->> 'interest')::bigint + (x ->> 'capital')::bigint = 0;
  IF bad > 0 THEN
    RAISE EXCEPTION 'association_loan_payment %: every owed instalment has its number, date, interest and capital, not both zero (BR-ASO-023)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(t.interest), 0), coalesce(sum(t.capital), 0), count(*) FILTER (WHERE t.instalment IS NULL) INTO si, sc, bad
    FROM jsonb_to_recordset(p.lines) AS t(instalment integer, interest bigint, capital bigint);
  IF si IS DISTINCT FROM p.interest OR sc IS DISTINCT FROM p.capital THEN
    RAISE EXCEPTION 'association_loan_payment %: the lines add up to the interest and the capital paid (BR-ASO-023)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF bad > 1 OR (bad = 1 AND p.kind IS DISTINCT FROM 'ABONO_CAPITAL') THEN
    RAISE EXCEPTION 'association_loan_payment %: only an extra capital payment has a line with no instalment, and one (BR-ASO-023)', p.number
      USING ERRCODE = 'check_violation';
  END IF;

  SELECT x.carry_after INTO prior FROM public.association_loan_payment x
   WHERE x.tenant_id = p.tenant_id AND x.loan_id = p.loan_id AND x.status = 'REGISTRADO' AND x.seq < p.seq ORDER BY x.seq DESC LIMIT 1;
  prior := coalesce(prior, '[]'::jsonb);
  WITH o AS (
         SELECT t.instalment, t.interest, t.capital FROM jsonb_to_recordset(prior) AS t(instalment integer, interest bigint, capital bigint)
         UNION ALL
         SELECT p.instalment, p.taken_interest, p.taken_capital WHERE p.instalment IS NOT NULL),
       o2 AS (SELECT instalment, sum(interest)::bigint AS i, sum(capital)::bigint AS c FROM o GROUP BY instalment),
       pd AS (SELECT t.instalment, sum(t.interest)::bigint AS i, sum(t.capital)::bigint AS c
                FROM jsonb_to_recordset(p.lines) AS t(instalment integer, interest bigint, capital bigint)
               WHERE t.instalment IS NOT NULL GROUP BY t.instalment),
       a AS (SELECT t.instalment, t.interest AS i, t.capital AS c FROM jsonb_to_recordset(p.carry_after) AS t(instalment integer, interest bigint, capital bigint)),
       calc AS (SELECT o2.instalment, o2.i - coalesce(pd.i, 0) AS i, o2.c - coalesce(pd.c, 0) AS c FROM o2 LEFT JOIN pd ON pd.instalment = o2.instalment)
  SELECT (SELECT count(*) FROM pd WHERE NOT EXISTS (SELECT 1 FROM o2 WHERE o2.instalment = pd.instalment))
         + (SELECT count(*) FROM calc WHERE i < 0 OR c < 0)
         + (SELECT count(*) FROM (SELECT instalment, i, c FROM calc WHERE i + c > 0 EXCEPT SELECT instalment, i, c FROM a) q1)
         + (SELECT count(*) FROM (SELECT instalment, i, c FROM a EXCEPT SELECT instalment, i, c FROM calc WHERE i + c > 0) q2),
         (SELECT count(*) - count(DISTINCT instalment) FROM a)
    INTO bad, a_n;
  IF bad > 0 OR a_n > 0 THEN
    RAISE EXCEPTION 'association_loan_payment %: what is owed after is what was owed, plus the instalment taken, less what was paid, per instalment (BR-ASO-023)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(t.interest), 0), coalesce(sum(t.interest + t.capital), 0) INTO si, sc
    FROM jsonb_to_recordset(p.carry_after) AS t(instalment integer, interest bigint, capital bigint);
  IF si IS DISTINCT FROM p.interest_due_after OR sc IS DISTINCT FROM p.arrears_after THEN
    RAISE EXCEPTION 'association_loan_payment %: the interest due and the arrears are the owed instalments'' sums (BR-ASO-023)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Oldest first: no instalment is paid (interest, or capital) while an older one still owes the same.
  SELECT count(*) INTO d_n
    FROM jsonb_to_recordset(p.lines) AS pl(instalment integer, interest bigint, capital bigint)
    JOIN jsonb_to_recordset(p.carry_after) AS ca(instalment integer, interest bigint, capital bigint) ON ca.instalment < pl.instalment
   WHERE pl.instalment IS NOT NULL AND ((pl.interest > 0 AND ca.interest > 0) OR (pl.capital > 0 AND ca.capital > 0));
  IF d_n > 0 THEN
    RAISE EXCEPTION 'association_loan_payment %: a payment goes to the oldest owed instalment first (BR-ASO-023)', p.number USING ERRCODE = 'check_violation';
  END IF;
  -- The extra payment's own line comes after every owed capital.
  SELECT count(*) INTO d_n
    FROM jsonb_to_recordset(p.lines) AS pl(instalment integer, interest bigint, capital bigint)
   WHERE pl.instalment IS NULL AND EXISTS (SELECT 1 FROM jsonb_to_recordset(p.carry_after) AS ca(instalment integer, interest bigint, capital bigint) WHERE ca.capital > 0);
  IF d_n > 0 THEN
    RAISE EXCEPTION 'association_loan_payment %: an extra payment reaches the plan only once the owed capital is paid (BR-ASO-023)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The lot's guard (BR-ASO-024, BR-ASO-026, BR-ASO-027).
CREATE FUNCTION association_lot_guard() RETURNS trigger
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
                    NEW.applied_at, NEW.entry_id) <> 0 THEN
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
CREATE TRIGGER association_lot_guard_tg BEFORE INSERT OR UPDATE ON association_lot FOR EACH ROW EXECUTE FUNCTION association_lot_guard();
CREATE TRIGGER association_lot_no_delete_tg BEFORE DELETE ON association_lot FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER association_lot_no_truncate_tg BEFORE TRUNCATE ON association_lot FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The return's guard (BR-ASO-025): written once, for a sent lot with no cancellation waiting, as the server's own copy of the upload; a clean
-- return covers the lot's loans exactly, each deduction at most what was asked and explained when lower.
CREATE FUNCTION association_lot_return_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  lot    record;
  stored record;
  n      integer;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'association_lot_return: a return is never changed or removed (BR-ASO-025)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT l.status, l.rows, l.cancel_round_id INTO lot FROM public.association_lot l WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.lot_id FOR SHARE;
  IF NOT FOUND OR lot.status IS DISTINCT FROM 'ENVIADO' OR lot.cancel_round_id IS NOT NULL THEN
    RAISE EXCEPTION 'association_lot_return: a return is accepted for a sent lot with no cancellation waiting (BR-ASO-024, BR-ASO-025)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT s.purpose, s.owner_id, s.status, s.part, s.content_type INTO stored FROM public.stored_file s
   WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.file_id FOR SHARE;
  IF NOT FOUND OR stored.purpose IS DISTINCT FROM 'association-lot-return' OR stored.owner_id IS DISTINCT FROM NEW.lot_id
     OR stored.status IS DISTINCT FROM 'ATTACHED' OR stored.part IS DISTINCT FROM 'retorno-copia' THEN
    RAISE EXCEPTION 'association_lot_return: the file is the lot''s own attached copy of the upload, part retorno-copia (BR-ASO-025)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF jsonb_array_length(NEW.errors) = 0 THEN
    SELECT count(*) INTO n FROM jsonb_to_recordset(NEW.deductions) AS d("loanId" uuid, deducted bigint, reason text);
    IF n IS DISTINCT FROM jsonb_array_length(lot.rows) OR NEW.actual_total IS DISTINCT FROM (SELECT sum(d.deducted) FROM jsonb_to_recordset(NEW.deductions) AS d("loanId" uuid, deducted bigint, reason text))
       OR EXISTS (SELECT 1 FROM jsonb_to_recordset(lot.rows) AS t("loanId" uuid, expected bigint)
                   WHERE NOT EXISTS (SELECT 1 FROM jsonb_to_recordset(NEW.deductions) AS d("loanId" uuid, deducted bigint, reason text)
                                      WHERE d."loanId" = t."loanId" AND d.deducted BETWEEN 0 AND t.expected
                                        AND ((d.deducted = t.expected AND d.reason IS NULL)
                                             OR (d.deducted < t.expected AND char_length(d.reason) BETWEEN 3 AND 300
                                                AND btrim(d.reason) = d.reason AND d.reason !~ '[\x01-\x1f\x7f-\x9f]')))) THEN
      RAISE EXCEPTION 'association_lot_return: a clean return has one deduction per loan of the lot, at most what was asked, a reason when lower, adding up to its total (BR-ASO-025)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_lot_return_guard_tg BEFORE INSERT OR UPDATE ON association_lot_return
  FOR EACH ROW EXECUTE FUNCTION association_lot_return_guard();
CREATE TRIGGER association_lot_return_no_delete_tg BEFORE DELETE ON association_lot_return FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER association_lot_return_no_truncate_tg BEFORE TRUNCATE ON association_lot_return FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The exception's guard (BR-ASO-028): requested for the loan's next instalment, outside an open lot; decided or revoked by someone who is not
-- the requester, the loan's route by amount; each decision only while the instalment is still the next one at the same amount and date.
CREATE FUNCTION association_exception_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  l    public.association_loan%ROWTYPE;
  f    record;
  lim  bigint;
  kept constant text[] := ARRAY['status', 'decided_by', 'decided_at', 'decided_with', 'decision_reference', 'revoked_by', 'revoked_at',
                                'revoke_reason', 'updated_at', 'updated_by', 'version'];
BEGIN
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = NEW.tenant_id AND id = NEW.loan_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'association_instalment_exception %: its loan does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status IS DISTINCT FROM 'PENDIENTE' OR NEW.version IS DISTINCT FROM 1 THEN
      RAISE EXCEPTION 'association_instalment_exception %: inserted PENDIENTE at version 1 (BR-ASO-028)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF (to_jsonb(NEW) - kept) IS DISTINCT FROM (to_jsonb(OLD) - kept) THEN
      RAISE EXCEPTION 'association_instalment_exception %: only the decision and the revocation change an exception (BR-ASO-028)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version IS DISTINCT FROM OLD.version + 1 OR NEW.updated_by IS NULL THEN
      RAISE EXCEPTION 'association_instalment_exception %: every change raises the version by one and names who makes it', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT ((OLD.status = 'PENDIENTE' AND NEW.status IN ('AUTORIZADA', 'RECHAZADA')) OR (OLD.status = 'AUTORIZADA' AND NEW.status = 'REVOCADA')) THEN
      RAISE EXCEPTION 'association_instalment_exception %: a % exception cannot go % (BR-ASO-028)', OLD.number, OLD.status, NEW.status
        USING ERRCODE = 'check_violation';
    END IF;
    -- A decision leaves the revocation columns empty; a revocation keeps the decision as it was.
    IF OLD.status = 'PENDIENTE' AND num_nonnulls(NEW.revoked_by, NEW.revoked_at, NEW.revoke_reason) IS DISTINCT FROM 0 THEN
      RAISE EXCEPTION 'association_instalment_exception %: a decision carries no revocation (BR-ASO-028)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'AUTORIZADA' AND (NEW.decided_by IS DISTINCT FROM OLD.decided_by OR NEW.decided_at IS DISTINCT FROM OLD.decided_at
       OR NEW.decided_with IS DISTINCT FROM OLD.decided_with OR NEW.decision_reference IS DISTINCT FROM OLD.decision_reference) THEN
      RAISE EXCEPTION 'association_instalment_exception %: a revocation keeps the decision as it was (BR-ASO-028)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-ASO-028, BR-APR-007: the decider (or the revoker) is the person who updates, and is not the requester, the administrator included.
    IF OLD.status = 'PENDIENTE' AND (NEW.decided_by IS DISTINCT FROM NEW.updated_by OR NEW.decided_by IS NOT DISTINCT FROM OLD.created_by) THEN
      RAISE EXCEPTION 'association_instalment_exception %: decided by the person who updates, who did not request it (BR-ASO-028)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'AUTORIZADA' AND (NEW.revoked_by IS DISTINCT FROM NEW.updated_by OR NEW.revoked_by IS NOT DISTINCT FROM OLD.created_by) THEN
      RAISE EXCEPTION 'association_instalment_exception %: revoked by the person who updates, who did not request it (BR-ASO-028)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- The route: the Gerencia's permission only for a loan up to the limit in force (a limit of 0 sends every credit to the Junta).
    IF OLD.status = 'PENDIENTE' THEN
      SELECT approval_limit INTO lim FROM public.association_settings WHERE tenant_id = NEW.tenant_id;
      IF NEW.decided_with IS NOT DISTINCT FROM 'APPROVE' AND (lim IS NULL OR lim = 0 OR l.amount IS NULL OR l.amount > lim) THEN
        RAISE EXCEPTION 'association_instalment_exception %: above the Gerencia''s limit the Junta decides (BR-ASO-016, BR-ASO-028)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  END IF;
  IF l.status IS DISTINCT FROM 'VIGENTE' OR NEW.instalment IS DISTINCT FROM l.instalments_taken + 1 THEN
    RAISE EXCEPTION 'association_instalment_exception %: for the next instalment of a VIGENTE loan (BR-ASO-028)', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF public.association_lot_holds(NEW.tenant_id, NEW.loan_id) THEN
    RAISE EXCEPTION 'association_instalment_exception %: the loan is in an open lot (BR-ASO-022, BR-ASO-028)', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO f FROM public.association_plan_row(NEW.tenant_id, NEW.loan_id, NEW.instalment);
  IF NOT FOUND OR f.due IS DISTINCT FROM NEW.due_on OR f.pay_amt IS DISTINCT FROM NEW.planned THEN
    RAISE EXCEPTION 'association_instalment_exception %: the instalment and its amount are the live plan''s (BR-ASO-028)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_exception_guard_tg BEFORE INSERT OR UPDATE ON association_instalment_exception
  FOR EACH ROW EXECUTE FUNCTION association_exception_guard();
CREATE TRIGGER association_exception_no_delete_tg BEFORE DELETE ON association_instalment_exception FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER association_exception_no_truncate_tg BEFORE TRUNCATE ON association_instalment_exception FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The payment's guard (BR-ASO-022, BR-ASO-023, BR-ASO-025, BR-ASO-026).
CREATE FUNCTION association_loan_payment_guard() RETURNS trigger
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
BEGIN
  -- The loan first, in the lock every move of the loan holds.
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = NEW.tenant_id AND id = NEW.loan_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'association_loan_payment %: its loan does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    today := (NEW.created_at AT TIME ZONE 'America/Guatemala')::date;
    IF NEW.status IS DISTINCT FROM 'REGISTRADO' OR NEW.version IS DISTINCT FROM 1 OR NEW.entry_id IS NOT NULL THEN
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

  -- An update: the void and nothing else (S6 restates the guard to post a manual payment).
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
CREATE TRIGGER association_loan_payment_guard_tg BEFORE INSERT OR UPDATE ON association_loan_payment
  FOR EACH ROW EXECUTE FUNCTION association_loan_payment_guard();
CREATE TRIGGER association_loan_payment_no_delete_tg BEFORE DELETE ON association_loan_payment FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER association_loan_payment_no_truncate_tg BEFORE TRUNCATE ON association_loan_payment FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The revision's guard (BR-ASO-023): the instalments still to come after an extra capital payment, numbered on from the last instalment taken,
-- from the capital not yet due, with the original plan's dates, each period's interest recomputed (half-up, the engine's), the instalment kept
-- (the level or given payment, the equal capital plus the interest, an override), and the last row closing at zero.
CREATE FUNCTION association_plan_revision_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  l      public.association_loan%ROWTYPE;
  p      public.association_loan_payment%ROWTYPE;
  prev   record;
  orig   record;
  rem    bigint;
  n      integer;
  intr   bigint;
  expect bigint;
  target bigint;
  ovr    boolean;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'association_loan_plan_revision: a revision is never changed or removed (BR-ASO-023)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = NEW.tenant_id AND id = NEW.loan_id FOR NO KEY UPDATE;
  SELECT * INTO p FROM public.association_loan_payment WHERE tenant_id = NEW.tenant_id AND id = NEW.payment_id FOR SHARE;
  IF NOT FOUND OR p.loan_id IS DISTINCT FROM NEW.loan_id OR p.kind IS DISTINCT FROM 'ABONO_CAPITAL' OR p.status IS DISTINCT FROM 'REGISTRADO'
     OR NOT EXISTS (SELECT 1 FROM jsonb_to_recordset(p.lines) AS t(instalment integer, capital bigint) WHERE t.instalment IS NULL) THEN
    RAISE EXCEPTION 'association_loan_plan_revision: a revision belongs to a live extra capital payment that paid down the plan (BR-ASO-023)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- The capital not yet due: the balance less what is owed.
  rem := p.balance_after - (p.arrears_after - p.interest_due_after);
  n := coalesce(l.term_months, 1);
  SELECT r.number, r.closing INTO prev FROM public.association_loan_plan_revision r
   WHERE r.tenant_id = NEW.tenant_id AND r.payment_id = NEW.payment_id ORDER BY r.number DESC LIMIT 1;
  IF NOT FOUND THEN
    IF NEW.number IS DISTINCT FROM p.taken_after + 1 OR NEW.opening IS DISTINCT FROM rem THEN
      RAISE EXCEPTION 'association_loan_plan_revision: the first row is the next instalment, opening at the capital not yet due (BR-ASO-023)'
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF prev.closing IS NOT DISTINCT FROM 0 OR NEW.number IS DISTINCT FROM prev.number + 1 OR NEW.opening IS DISTINCT FROM prev.closing THEN
    RAISE EXCEPTION 'association_loan_plan_revision: each row follows the previous one, which did not close the plan (BR-ASO-023)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT i.due_on, i.payment, i.capital INTO orig FROM public.association_loan_instalment i
   WHERE i.tenant_id = NEW.tenant_id AND i.loan_id = NEW.loan_id AND i.number = NEW.number;
  IF NOT FOUND OR orig.due_on IS DISTINCT FROM NEW.due_on THEN
    RAISE EXCEPTION 'association_loan_plan_revision: an instalment keeps its number and its date (BR-ASO-023)' USING ERRCODE = 'check_violation';
  END IF;
  -- The interest of the period: half-up on the opening balance (an anticipated plan's first instalment has none; a single payment's is simple
  -- interest over the days).
  IF l.method = 'UNICO' THEN
    intr := floor((2::numeric * NEW.opening * l.rate_bps * (l.maturity_date - l.disbursement_date) + l.day_base::numeric * 10000)
                  / (2::numeric * l.day_base * 10000))::bigint;
  ELSIF l.method = 'ANTICIPADA' AND NEW.number = 1 THEN
    intr := 0;
  ELSE
    intr := floor((2::numeric * NEW.opening * l.rate_bps + 120000) / 240000)::bigint;
  END IF;
  -- The instalment is kept: the last one, and a single payment, take the balance and its interest; the others the original's payment (the
  -- equal capital plus the interest for CAPITAL_UNIFORME unless the instalment was given), never more than the balance and its interest.
  ovr := EXISTS (SELECT 1 FROM jsonb_to_recordset(l.overrides) AS o(number integer) WHERE o.number = NEW.number);
  IF l.method = 'UNICO' OR NEW.number = n THEN
    expect := NEW.opening + intr;
  ELSE
    target := CASE WHEN l.method = 'CAPITAL_UNIFORME' AND NOT ovr THEN orig.capital + intr ELSE orig.payment END;
    expect := least(NEW.opening + intr, target);
  END IF;
  IF NEW.interest IS DISTINCT FROM intr OR NEW.payment IS DISTINCT FROM expect THEN
    RAISE EXCEPTION 'association_loan_plan_revision: the row % has the interest of its period and the instalment kept (BR-ASO-023)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_plan_revision_guard_tg BEFORE INSERT OR UPDATE ON association_loan_plan_revision
  FOR EACH ROW EXECUTE FUNCTION association_plan_revision_guard();
CREATE TRIGGER association_plan_revision_no_delete_tg BEFORE DELETE ON association_loan_plan_revision FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER association_plan_revision_no_truncate_tg BEFORE TRUNCATE ON association_loan_plan_revision FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 5 ---------------------------------------------------------------------------------------------------------------
-- The agreements at commit (BR-ASO-023, BR-ASO-026).
CREATE FUNCTION association_loan_standing_agrees(p_tenant uuid, p_loan uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  l  record;
  e  record;
  p  record;
  rc record;
  rem bigint;
BEGIN
  SELECT * INTO l FROM public.association_loan WHERE tenant_id = p_tenant AND id = p_loan;
  SELECT * INTO e FROM public.association_loan_expected_standing(p_tenant, p_loan);
  IF l.status IN ('VIGENTE', 'PAGADO') THEN
    IF l.payments_applied IS DISTINCT FROM e.n OR l.balance IS DISTINCT FROM e.bal OR l.interest_due IS DISTINCT FROM e.int_due
       OR l.arrears IS DISTINCT FROM e.arr OR l.instalments_taken IS DISTINCT FROM e.taken THEN
      RAISE EXCEPTION 'association_loan %: its standing is what its live payments imply: the last one''s balance, interest due, arrears and instalments taken, and their count (BR-ASO-023)',
        l.folio USING ERRCODE = 'check_violation';
    END IF;
    IF (l.status = 'PAGADO') IS DISTINCT FROM (e.bal = 0 AND e.int_due = 0) THEN
      RAISE EXCEPTION 'association_loan %: PAGADO exactly when the balance and the interest due are both zero (BR-ASO-022)', l.folio
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF e.n IS DISTINCT FROM 0 THEN
    RAISE EXCEPTION 'association_loan %: a loan that is not VIGENTE has no live payment (BR-ASO-022)', l.folio USING ERRCODE = 'check_violation';
  END IF;
  -- An extra payment that paid the plan down has its revision, whole, closing at zero; every other payment has none.
  FOR p IN SELECT * FROM public.association_loan_payment x
            WHERE x.tenant_id = p_tenant AND x.loan_id = p_loan AND x.status = 'REGISTRADO' AND x.kind = 'ABONO_CAPITAL' LOOP
    rem := p.balance_after - (p.arrears_after - p.interest_due_after);
    SELECT count(*) AS n, min(r.number) AS first_no, max(r.number) AS last_no,
           (SELECT r2.opening FROM public.association_loan_plan_revision r2 WHERE r2.tenant_id = p_tenant AND r2.payment_id = p.id ORDER BY r2.number LIMIT 1) AS first_open,
           (SELECT r3.closing FROM public.association_loan_plan_revision r3 WHERE r3.tenant_id = p_tenant AND r3.payment_id = p.id ORDER BY r3.number DESC LIMIT 1) AS last_close
      INTO rc FROM public.association_loan_plan_revision r WHERE r.tenant_id = p_tenant AND r.payment_id = p.id;
    IF EXISTS (SELECT 1 FROM jsonb_to_recordset(p.lines) AS t(instalment integer, capital bigint) WHERE t.instalment IS NULL) AND rem > 0 THEN
      IF rc.n = 0 OR rc.first_no IS DISTINCT FROM p.taken_after + 1 OR rc.first_open IS DISTINCT FROM rem OR rc.last_close IS DISTINCT FROM 0
         OR rc.last_no - rc.first_no + 1 IS DISTINCT FROM rc.n THEN
        RAISE EXCEPTION 'association_loan_payment %: an extra payment that paid the plan down has its revised plan, from the next instalment to the last, closing at zero (BR-ASO-023)',
          p.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF rc.n IS DISTINCT FROM 0 THEN
      RAISE EXCEPTION 'association_loan_payment %: only an extra payment that paid the plan down has a revised plan (BR-ASO-023)', p.number
        USING ERRCODE = 'check_violation';
    END IF;
  END LOOP;
END
$$;

CREATE FUNCTION association_lot_agrees(p_tenant uuid, p_lot uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  lot record;
  ret record;
  s   record;
BEGIN
  SELECT * INTO lot FROM public.association_lot WHERE tenant_id = p_tenant AND id = p_lot;
  -- One live payment per loan and lot (the unique index) and each is proved against the lot's own row when written, so the count and the
  -- sum prove the rest; the check runs once per lot write, at commit, and must stay cheap (db/CLAUDE.md, "A deferred agreement over a document").
  SELECT count(*) AS n, coalesce(sum(p.amount), 0) AS total
    INTO s FROM public.association_loan_payment p
   WHERE p.tenant_id = p_tenant AND p.lot_id = p_lot AND p.kind = 'LOTE' AND p.status = 'REGISTRADO';
  IF lot.status = 'APLICADO' THEN
    SELECT * INTO ret FROM public.association_lot_return WHERE tenant_id = p_tenant AND id = lot.applied_return_id;
    IF s.n IS DISTINCT FROM lot.row_count OR s.total IS DISTINCT FROM ret.actual_total OR ret.actual_total IS DISTINCT FROM ret.payroll_entry_total THEN
      RAISE EXCEPTION 'association_lot %: an applied lot has one payment per loan, adding up to the payroll entry''s total (BR-ASO-026)', lot.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF s.n IS DISTINCT FROM 0 THEN
    RAISE EXCEPTION 'association_lot %: a lot that is not applied has no payment (BR-ASO-026)', lot.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION association_loan_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- The lot's agreement runs once, on the lot's own deferred trigger (a lot's apply updates the lot): per payment row it would be quadratic.
  PERFORM public.association_loan_standing_agrees(NEW.tenant_id, NEW.loan_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER association_loan_payment_check_tg AFTER INSERT OR UPDATE ON association_loan_payment
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION association_loan_payment_check();

CREATE FUNCTION association_plan_revision_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.association_loan_standing_agrees(NEW.tenant_id, NEW.loan_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER association_plan_revision_check_tg AFTER INSERT ON association_loan_plan_revision
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION association_plan_revision_check();

CREATE FUNCTION association_loan_standing_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.association_loan_standing_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER association_loan_standing_check_tg AFTER UPDATE ON association_loan
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
  WHEN (OLD.status IS DISTINCT FROM NEW.status OR OLD.balance IS DISTINCT FROM NEW.balance OR OLD.interest_due IS DISTINCT FROM NEW.interest_due
        OR OLD.arrears IS DISTINCT FROM NEW.arrears OR OLD.payments_applied IS DISTINCT FROM NEW.payments_applied
        OR OLD.instalments_taken IS DISTINCT FROM NEW.instalments_taken)
  EXECUTE FUNCTION association_loan_standing_check();

CREATE FUNCTION association_lot_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.association_lot_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER association_lot_check_tg AFTER INSERT OR UPDATE ON association_lot
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION association_lot_check();

GRANT EXECUTE ON FUNCTION association_plan_row(uuid, uuid, integer), association_loan_expected_standing(uuid, uuid),
  association_lot_holds(uuid, uuid), association_payment_split_check(association_loan_payment),
  association_loan_standing_agrees(uuid, uuid), association_lot_agrees(uuid, uuid) TO bba_app;

-- 6 ---------------------------------------------------------------------------------------------------------------
-- `association_loan_guard`, restated whole from `V20261219060200__aso_disbursement` (the newest text on main; diffed 2026-12-20). Every clause
-- stands; what stage 5 adds: `instalments_taken` in the quote's "no column" test, two moves, `VIGENTE -> VIGENTE` and `VIGENTE -> PAGADO` (a
-- payment applied or voided, the standing proved against `association_loan_expected_standing`), and the standing at its disbursement values (as
-- well as no payment) for `VIGENTE -> AUTORIZADO`. A VIGENTE move that does not change `payments_applied` by one is still refused.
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
  e       record;
  pay     record;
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
                    NEW.balance, NEW.interest_due, NEW.arrears) <> 0 OR NEW.payments_applied <> 0 OR NEW.instalments_taken <> 0 THEN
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

  -- An update. Only the moves below exist; a terminal status (and PAGADO, which a payment reaches and nothing leaves) does not change here.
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
    IF NOT COALESCE(NEW.updated_by = ANY (OLD.authors), FALSE) THEN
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
    IF COALESCE(NEW.analyst_id = ANY (OLD.authors), TRUE) THEN
      RAISE EXCEPTION 'association_loan %: the analyst is not an author of the quote (BR-ASO-017)', OLD.folio USING ERRCODE = 'check_violation';
    END IF;

  ELSIF OLD.status = 'COTIZACION' AND NEW.status = 'EN_APROBACION' THEN
    own := own || review || ARRAY['member_fingerprint', 'credit_round_id'];
    IF NEW.analysis_result IS DISTINCT FROM 'FAVORABLE' OR NEW.analyst_id IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_loan %: a credit is submitted by a favourable analysis of the person who records it (BR-ASO-015)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    -- Three distinct people (BR-ASO-017, BR-APR-007): the analyst is none of the quote's authors, its creator and everyone who changed it.
    IF COALESCE(NEW.analyst_id = ANY (OLD.authors), TRUE) THEN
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
                     AND NOT COALESCE(s.kind = 'EDIT' AND s.actor_id = ANY (OLD.authors), FALSE)) THEN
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
                     AND NOT COALESCE(s.kind = 'EDIT' AND s.actor_id = ANY (needed), FALSE)) THEN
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
    IF OLD.payments_applied <> 0 OR OLD.balance IS DISTINCT FROM OLD.amount OR OLD.interest_due IS DISTINCT FROM 0 OR OLD.arrears IS DISTINCT FROM 0
       OR OLD.instalments_taken IS DISTINCT FROM 0 THEN
      RAISE EXCEPTION 'association_loan %: a loan with a payment applied, or a standing other than its disbursement''s, is not sent back to AUTORIZADO (BR-ASO-021)', OLD.folio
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

  ELSIF OLD.status = 'VIGENTE' AND NEW.status IN ('VIGENTE', 'PAGADO') AND abs(NEW.payments_applied - OLD.payments_applied) = 1 THEN
    -- Stage 5: a payment is applied (+1) or voided (-1) (BR-ASO-022, BR-ASO-023). The standing is exactly what the loan's live payments imply
    -- (`association_loan_expected_standing`, the payment row written first), the loan is PAGADO exactly when the balance and the interest due are
    -- both zero, and the person who updates is the one who recorded the newest live payment (or voided the newest voided one).
    own := own || ARRAY['status', 'balance', 'interest_due', 'arrears', 'payments_applied', 'instalments_taken'];
    SELECT * INTO e FROM public.association_loan_expected_standing(NEW.tenant_id, OLD.id);
    IF NEW.payments_applied IS DISTINCT FROM e.n OR NEW.balance IS DISTINCT FROM e.bal OR NEW.interest_due IS DISTINCT FROM e.int_due
       OR NEW.arrears IS DISTINCT FROM e.arr OR NEW.instalments_taken IS DISTINCT FROM e.taken THEN
      RAISE EXCEPTION 'association_loan %: the standing is what the live payments imply: the last one''s balance, interest due, arrears and instalments taken (BR-ASO-023)',
        OLD.folio USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.status = 'PAGADO') IS DISTINCT FROM (NEW.balance = 0 AND NEW.interest_due = 0) THEN
      RAISE EXCEPTION 'association_loan %: PAGADO exactly when the balance and the interest due are both zero (BR-ASO-022)', OLD.folio
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.payments_applied = OLD.payments_applied + 1 THEN
      SELECT p.created_by, p.lot_id INTO pay FROM public.association_loan_payment p
       WHERE p.tenant_id = NEW.tenant_id AND p.loan_id = OLD.id AND p.status = 'REGISTRADO' ORDER BY p.seq DESC LIMIT 1 FOR SHARE;
      IF NOT FOUND OR pay.created_by IS DISTINCT FROM NEW.updated_by THEN
        RAISE EXCEPTION 'association_loan %: a payment is applied by the person who recorded it (BR-ASO-023)', OLD.folio USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      IF NEW.status IS DISTINCT FROM 'VIGENTE' THEN
        RAISE EXCEPTION 'association_loan %: a void never settles a loan (BR-ASO-022)', OLD.folio USING ERRCODE = 'check_violation';
      END IF;
      SELECT p.voided_by, p.seq INTO pay FROM public.association_loan_payment p
       WHERE p.tenant_id = NEW.tenant_id AND p.loan_id = OLD.id AND p.status = 'ANULADO' ORDER BY p.voided_at DESC, p.seq LIMIT 1 FOR SHARE;
      IF NOT FOUND OR pay.voided_by IS DISTINCT FROM NEW.updated_by
         OR pay.seq <= coalesce((SELECT max(p.seq) FROM public.association_loan_payment p
                                  WHERE p.tenant_id = NEW.tenant_id AND p.loan_id = OLD.id AND p.status = 'REGISTRADO'), 0) THEN
        RAISE EXCEPTION 'association_loan %: a void is applied by the person who voided the loan''s last payment (BR-ASO-023, BR-APR-007)', OLD.folio
          USING ERRCODE = 'check_violation';
      END IF;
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


-- `association_disbursement_guard`, restated whole from `V20261219060200__aso_disbursement`: the void branch also needs the loan's standing as
-- the disbursement left it (the balance the amount, nothing due or in arrears, no instalment taken); every other clause stands.
CREATE OR REPLACE FUNCTION association_disbursement_guard() RETURNS trigger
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
  IF public.association_lot_holds(NEW.tenant_id, l.id) THEN
    RAISE EXCEPTION 'association_disbursement %: the loan is in an open lot, so the disbursement is not voided (BR-ASO-022)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF l.status IS DISTINCT FROM 'VIGENTE' OR l.payments_applied <> 0 OR l.balance IS DISTINCT FROM l.amount OR l.interest_due IS DISTINCT FROM 0
     OR l.arrears IS DISTINCT FROM 0 OR l.instalments_taken <> 0 THEN
    RAISE EXCEPTION 'association_disbursement %: voided while its loan is VIGENTE and no payment is applied, its standing as the disbursement left it (BR-ASO-021)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- Person-bars that fail closed. The functions below are restated whole from their latest text (`V20261219045000__aso_core`, `V20261219048500__aso_savings`,
-- `V20261219060100__aso_release`); each changes only the spots where a NULL let a bar pass (BR-APR-007, BR-ASO-004, BR-ASO-017, BR-ASO-020). The
-- loan guard above gets the same treatment on its `= ANY (authors)` tests.
-- The bank details are verified by someone who is definitely not whoever set them (BR-ASO-004, BR-APR-002).
CREATE OR REPLACE FUNCTION association_member_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  -- The application's day: updated_at is stamped from its Clock (db/CLAUDE.md, "Times the application decides on"), never SQL now().
  today date := (NEW.updated_at AT TIME ZONE 'America/Guatemala')::date;
  bank_changed boolean;
BEGIN
  IF NEW.status = 'ACTIVO' AND (NEW.affiliated_on IS NULL OR NEW.affiliated_on > today
       OR (NEW.hired_on IS NOT NULL AND NEW.hired_on > NEW.affiliated_on)) THEN
    RAISE EXCEPTION 'association_member %: an ACTIVO member needs an affiliation date from the hire date to today', NEW.member_number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'INACTIVO' AND (NEW.left_on IS NULL OR NEW.left_on > today
       OR (NEW.affiliated_on IS NOT NULL AND NEW.left_on < NEW.affiliated_on)) THEN
    RAISE EXCEPTION 'association_member %: an INACTIVO member needs a leaving date from the affiliation date to today', NEW.member_number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.left_on IS NOT NULL AND NEW.status <> 'INACTIVO' THEN
    RAISE EXCEPTION 'association_member %: a leaving date only on an INACTIVO member', NEW.member_number USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    bank_changed := NEW.bank_code IS NOT NULL;
  ELSE
    bank_changed := (NEW.bank_code, NEW.bank_account_type, NEW.bank_account_number)
                    IS DISTINCT FROM (OLD.bank_code, OLD.bank_account_type, OLD.bank_account_number);
  END IF;
  IF bank_changed THEN
    -- A change of the details stamps who and when, and clears the verification (BR-ASO-004).
    NEW.bank_set_by := CASE WHEN NEW.bank_code IS NULL THEN NULL ELSE COALESCE(NEW.updated_by, NEW.created_by) END;
    NEW.bank_set_at := CASE WHEN NEW.bank_code IS NULL THEN NULL ELSE NEW.updated_at END;
    IF TG_OP = 'UPDATE' AND NEW.bank_verified_by IS DISTINCT FROM OLD.bank_verified_by AND NEW.bank_verified_by IS NOT NULL THEN
      RAISE EXCEPTION 'association_member %: the details cannot change and be verified in one update', NEW.member_number
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.bank_verified_by := NULL;
    NEW.bank_verified_at := NULL;
  ELSIF TG_OP = 'UPDATE' AND NEW.bank_verified_by IS NOT NULL AND NEW.bank_verified_by IS DISTINCT FROM OLD.bank_verified_by THEN
    -- The verifier is not whoever last set the details (BR-ASO-004, BR-APR-002).
    IF COALESCE(NEW.bank_verified_by = NEW.bank_set_by, TRUE) THEN
      RAISE EXCEPTION 'association_member %: the bank details are verified by another person than whoever set them', NEW.member_number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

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
    IF NEW.status <> 'REGISTRADO' OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'association_saving %: a record is written REGISTRADO and unposted', NEW.saving_number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- An update: only the void (and, once, the posting's entry) changes a record.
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
  IF OLD.entry_id IS NOT NULL AND NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
    RAISE EXCEPTION 'association_saving %: the posting''s entry is set once', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IS DISTINCT FROM OLD.status THEN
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

-- A release signer is definitely none of the people who made the credit or filed the pagare (BR-ASO-020).
CREATE OR REPLACE FUNCTION association_release_signature_guard() RETURNS trigger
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
  IF COALESCE(NEW.signer = ANY (l.authors), TRUE) OR COALESCE(NEW.signer = l.analyst_id, TRUE) OR COALESCE(NEW.signer = l.approved_by, TRUE)
     OR COALESCE(NEW.signer = l.promissory_issued_by, TRUE) OR COALESCE(NEW.signer = l.promissory_uploaded_by, TRUE) THEN
    RAISE EXCEPTION 'association_release_signature: the creator, the quote''s authors, the analyst, the approver, whoever issued the pagaré and whoever filed it do not sign the release (BR-ASO-020)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 7 ---------------------------------------------------------------------------------------------------------------
DO $$
DECLARE
  t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['association_lot', 'association_lot_return', 'association_loan_payment', 'association_loan_plan_revision',
                           'association_instalment_exception']
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY %I ON %I USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant())',
                   t || '_isolation', t);
  END LOOP;
END
$$;

-- UC-ASO-061 issues a lot; UC-ASO-064 records its sending; UC-ASO-065 writes a return; UC-ASO-066 applies the lot (its payments, the loans'
-- standing); UC-ASO-067, 068 and 076 move its cancellation; UC-ASO-069 and 070 write and void a payment (an extra one with its revision);
-- UC-ASO-071, 072 and 077 write and decide an exception. Nothing deletes. `entry_id` is S6's: no grant on it yet.
GRANT SELECT ON association_lot, association_lot_return, association_loan_payment, association_loan_plan_revision, association_instalment_exception
  TO bba_app;
GRANT INSERT (id, tenant_id, number, month, status, rows, row_count, expected_total, file_id, created_at, created_by, updated_at, updated_by)
  ON association_lot TO bba_app;
GRANT UPDATE (status, sent_reference, sent_by, sent_at, cancel_round_id, cancel_reason, cancel_requested_by, cancel_requested_at, cancelled_by,
              cancelled_at, applied_return_id, applied_sha256, applied_by, applied_at, updated_at, updated_by, version)
  ON association_lot TO bba_app;
GRANT INSERT (id, tenant_id, lot_id, file_id, sha256, payroll_entry_reference, payroll_entry_date, payroll_entry_total, errors, deductions,
              actual_total, created_at, created_by)
  ON association_lot_return TO bba_app;
GRANT INSERT (id, tenant_id, number, loan_id, seq, kind, lot_id, exception_id, paid_on, reference, instalment, taken_interest, taken_capital,
              planned, requested, amount, interest, capital, reason, lines, balance_before, interest_due_before, arrears_before, taken_before,
              balance_after, interest_due_after, arrears_after, taken_after, carry_after, status, created_at, created_by, updated_at, updated_by)
  ON association_loan_payment TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON association_loan_payment TO bba_app;
GRANT INSERT (id, tenant_id, loan_id, payment_id, number, due_on, opening, interest, capital, payment, closing, created_at, created_by)
  ON association_loan_plan_revision TO bba_app;
GRANT INSERT (id, tenant_id, number, loan_id, instalment, due_on, planned, amount, reason, reference, status, created_at, created_by, updated_at,
              updated_by)
  ON association_instalment_exception TO bba_app;
GRANT UPDATE (status, decided_by, decided_at, decided_with, decision_reference, revoked_by, revoked_at, revoke_reason, updated_at, updated_by,
              version)
  ON association_instalment_exception TO bba_app;
-- The standing's two counters (the application had no privilege on them until now) join the three it already updates.
GRANT UPDATE (payments_applied, instalments_taken) ON association_loan TO bba_app;
