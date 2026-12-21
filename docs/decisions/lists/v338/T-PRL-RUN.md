# T-PRL-RUN use-case lists (draft for approval, 2026-12-19)

T-PRL-RUN (`track/prl-run-v338`) brings V338's payroll run, calculation and posting (`PayrollGT`, ASTRA338 L34875-36010) into our built payroll (V270's T-PRL P1-P4, `backend/usecase/UseCase-PRL.md` "Implementation Status").

**What each slice delivers:**
- **RUN-1:** the run without the month-end close. The approval makes a payment lot; Treasury's payment of a lot posts its NOM and PROV, dated at the cut-off, and the NOM credits the bank. A zero-net run is posted and closed at its approval. A return from `APROBADA` drops the lot and posts nothing. Held per-person cases and complementary lots `-C01`, each lot with a snapshot of the bank details. The wider "makers" bar. UC-PRL-049 is retired.
- **RUN-2:** the fortnight advance's rules per cut, with the earned ceiling, the load confirmation, the preparer's recall, and the asset account and bank chosen per cut. An unabsorbed advance is carried as a balance and reconciled with the books.
- **RUN-3:** monthly entries per pay period (overtime hours, extra bonus, productivity) behind the contract flags; the mid-month hire's proration.
- **RUN-4:** the deductions:
  - the judicial deduction, on its own account role;
  - the extraordinary salary advance, recorded by T-TRE;
  - the monthly overrides of the loan and the association fee (3 %);
  - the ISR typed by the operator.
- **RUN-5:** the IGSS base with productivity always in; the operator's cards and report before sending; entries balanced by every dimension; the management payment-control report.

**Driving ids:**
- Register V338:Q5 (no close), V338:Q6 (V338 wins, except the invariants), V338:Q7 (labour items provisional; the judicial deduction's own role).
- Lane cards V3-C1..C13 (P1), C-L2, C-L3, C-L5, C-L6, C-L7 (P3), and P2-10, P2-11 (P2).
- Plan card map: `/Users/mauricioflores/.claude/plans/ok-there-s-a-new-peppy-hopper-of-b6288a7f-6ac6-4fdc-95b6-b878260a889e.md` L35-66.

**Provisional points:**
- Conflict #39 is updated: productivity is always in the base.
- New conflict #43 (BR-PRL-014, the one-run recoveries).
- The judicial deduction (labour).
- The operator's ISR (a-72).
- The provisions and accounts (a-71).
- The carried advance's recovery (RUN-D2 a, decided V338:Q13).
- Every point under "Taken provisionally".

**Out:** singleUserTrial and the master trial user (ASTRA338 L35862-35880; against BR-APR-002 and BR-APR-007), the practice runs and second-fortnight rehearsals (L36156-36300), and V338's sample people. Sample employees are named by EM-D code only.

**Ids taken:**
- UC-PRL-074..094; 095..099 stay free.
- BR-PRL-051..063; 064..069 stay free.
- Open conflict #43; #44..#47 stay free.

**Slice order (RECONCILE.md, "The merge queue"):** PRL-0 (T-PRL-HR's: the file flags, the registration migration, and the no-op seams of HR's internal interfaces) merges first, then T-TRE's stage 1 (the `payroll.api` seam: RUN-1's payment calls `SalaryAdvances.settle`). RUN-1 is the fifth serial merge, alone (posting and void; advisor before its merge). It codes against PRL-0's seams: the `RETIRAR_*` outcomes apply only to a movement of the fortnight, so before HR-1 none applies and they are refused (`PRL_CASE_OUTCOME_INVALID`); their tests land with HR-1, which rebases onto RUN-1 and wires `authoriseWithRun`. Then the payroll lane in order: HR-1, HR-2 (the gate; every run fixture), RUN-2, RUN-3 (parallel, needs PRL-0's flags; rebases onto whichever of RUN-1, HR-2, RUN-2 merged; RUN-4 does not wait for it), RUN-4 (after RUN-2's computation and T-TRE's stage 1; its e2e after T-TRE's stage 2), HR-4, RUN-5 stage 3 (after RUN-1, measured per RUN-D3 a). RUN-5 stages 1-2 run in parallel. The rows of UC-PRL-017/020/021/048/022 that HR edits rebase onto RUN's, which merge first; their TC numbers come from RECONCILE.md's blocks. No RUN test sets the file flags through UC-PRL-006's PATCH (HR-3 retires it): they use a test-support fixture.

**Decided by the user (2026-12-19, register V338:Q13, V338:Q16):** RUN-D1 (a) one bank line per movement; RUN-D2 (a) a carried advance is netted first at the next settlement, provisional under #43; RUN-D3 (a) keep `PRL_ENTRY_TOO_LARGE` and measure. **V338:Q11** binds this track too: guards (`TURNOS`) keep being paid their validated attendance up to the termination or suspension date. **V338:Q10:** a Baja's days worked in the fortnight are paid by its run up to the termination date (T-PRL-HR's BR-PRL-074); #49 is not opened.

**Reconciled 2026-12-19:** the merge queue, the registration migration, the migration stamps and the TC blocks of the shared use cases are in `docs/decisions/lists/v338/RECONCILE.md`, which wins over this list where they differ.

---

## RUN-1: The run without the close, payment lots, held cases, the makers' bar

### Entities
Owner `payroll`, migration `prl_run_lots_v338`, after PRL-0's registration migration.

**`payroll_run`:**
- **Status:** `BORRADOR → EN_REVISION → VALIDADA → APROBADA → PAGADA`, plus `ANULADA` and `DESCARTADA`.
- **What `CERRADA` now means:**
  - a run whose total net is 0, posted at its approval (ASTRA338 L35968, L36009);
  - and the legacy runs closed before this slice.
- **A zero advance** (no disbursement, L35962) ends `PAGADA` with no payment, V338's "Pagada" (L36009); `payroll_run_advance_open_ck` (`V20261214510200` L107) stays, and `payroll_run_payment_agrees` is restated to allow it.
- **A run stays `APROBADA`** while a lot of it is unpaid or a held case of it is open (L36009). It becomes `PAGADA` when neither is left.
- **New column `bank_account_id`:**
  - for an `ANTICIPO`, set at preparation (RUN-2);
  - for the other kinds, set by the first lot's payment;
  - every later lot of the run must pay from it (L35917, L35477).
- **`closed_by/at` stay**, written only by the zero-net approval (= the approver) and by the legacy rows.
- **Restated whole:**
  - `payroll_run_guard`, live text `V20261214510200__prl_advance_mode.sql` L199 onwards:
    - `VALIDADA→APROBADA` may also go to `CERRADA` when the net is 0;
    - `APROBADA→BORRADOR` (the return, below) clears the round's people;
    - `APROBADA→PAGADA` happens only when the last lot is paid and no case is open;
    - the `APROBADA→CERRADA` close transition is removed for new runs.
  - `payroll_run_entry_ck`: an entry exists only on `CERRADA`, or on `PAGADA` or `ANULADA` reached from `CERRADA`.
  - `payroll_run_closed_ck`.
  - `payroll_run_payment_agrees`.
- **The run's figures stay as submitted.** `payroll_run_line_guard` (`V20261212040000` L308-330) is unchanged: lines change only in `BORRADOR`. A released case's lines live on the case, never on the run.

**`payroll_run_recipient`** (new): per run and employee, the snapshot taken at the submission:
- `payroll_employee_id`;
- `method` (`TRANSFERENCIA`, `CHEQUE`);
- `bank_name`, `account_type`, `account_number`, all null for a cheque;
- `net`.

It is written by the submission and replaced only by a recomputation in `BORRADOR`. The reviewer and the approver see it (L35417, L35896).

**`payroll_lot`** (new):
- **Columns:**
  - `run_id`;
  - `number`: `LOT-YYYY-MM-<Q1|Q2|MES>` and, from the second lot of a run, `-Cnn` (L35442);
  - `sequence`: 0 for the first lot, 1.. for complementary lots;
  - `status`: `POR_PAGAR`, `PAGADO`, `ANULADO` (a lot dropped by a return or a void);
  - `amount`;
  - `bank_account_id`;
  - `created_by/at`.
- **Checks:**
  - one `POR_PAGAR` lot per run;
  - unique `number` per tenant;
  - `amount` = Σ its lines.

**`payroll_lot_line`** (new):
- **Columns:**
  - `lot_id`;
  - `payroll_employee_id`;
  - `source`: `RUN`, or `CASE` with its `held_case_id`;
  - `method`, `bank_name`, `account_type`, `account_number` (copied from the recipient snapshot, or from the case's answer);
  - `net` (≥ 0).
- **Uniqueness:** an employee is in at most one non-`ANULADO` lot of a run (L35431).
- **Inserted only**, never updated.

**`payroll_payment`:**
- Gains `lot_id`. One live payment per lot; `amount` = the lot's amount.
- **Restated:** `payroll_payment_guard`, `payroll_payment_agrees` and `payroll_run_payment_agrees`, live text `V20261212076000` as restated by `V20261214510100`.
- **The payer bar widens** (BR-PRL-040 rev.).
- A payment of a legacy `CERRADA` run keeps `lot_id` null.

**`payroll_held_case`** (new):
- **Columns:**
  - `run_id`, `payroll_employee_id`;
  - `stage`: `MARCADA`, `CONTABILIDAD`, `GERENCIA`, `RESUELTA` (L35722-35857);
  - `note` (3-400 characters, not just "no");
  - `marked_by`;
  - `sent_by/at` (the approval);
  - the answer: `outcome` (`CONFIRMAR`, `RETIRAR_ALTA`, `RETIRAR_BAJA`, `SUELDO_ANTERIOR`), `answer_note`, `answered_by/at`;
  - `round_id`;
  - `released_by/at`;
  - `final_net`.
- **Uniqueness:** one live case per run and employee.

**`payroll_held_case_line`** (new), the outcome's computed lines:
- same columns as `payroll_run_line`;
- written by the answer;
- compared again at the release;
- immutable once `RESUELTA`.

**`payroll_run_maker`** (new): `run_id`, `user_id`, `source`.
- **Sources:**
  - `PREPARER`;
  - `MONTHLY_ENTRY` (RUN-3);
  - `DEDUCTION`, `ISR` (RUN-4);
  - `CARD`, `OPERATOR_REPORT` (RUN-5);
  - `PAY_CHANGE`: a proposer of a change taking effect in the period;
  - `MOVEMENT` and `DECLARATION`: HR-1's and HR-2's authors of the fortnight, read through T-PRL-HR's internal service.
- Written at the submission (L35872), never changed.

**A view `payroll_posted_line`:**
- **What it holds:**
  - the run lines of a `CERRADA` run, or of a `PAGADA` run reached from it (legacy and zero-net);
  - plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the case).
- **One predicate for "posted"**, read by every reader that today reads `status IN ('CERRADA','PAGADA')`:
  - UC-PRL-033, 034, 035, 043, 044, 055, 060, 064, 065;
  - `BenefitRunReads`;
  - `PayrollContributionService`.

**Lock orders (they replace the close's order):**
- **A lot's payment:**
  1. the period `FOR SHARE`;
  2. the run;
  3. the lot `FOR NO KEY UPDATE`;
  4. the lot's employees' loans, in id order;
  5. a 20h run's applications;
  6. the bank account (`markUsed`);
  7. `BankReferences.claim`: the transfer, then the cheques by employee id;
  8. `Postings.post` (NOM, then PROV);
  9. `payroll.api.SalaryAdvances.settle(runId, the lot's employees, NOM's entry id, actor)`, T-TRE's implementation, which locks the advances;
  10. the payment.
- **Its void:** the period, the run, the lot, the entries (`Postings.voidFor`), `SalaryAdvances.unsettle(NOM's entry id, actor)`, the payment, the loans, the applications.
- **A case's release:** the run, the case, its round, the HR movement (HR-1's lock), the new lot.

**Audit:**
- `payroll_lot.create` and `.drop`;
- `payroll_held_case.mark`, `.unmark`, `.answer`, `.ask`, `.release`;
- `payroll_run.return` gains `from: APROBADA`;
- `payroll_run.close` is written only by the zero-net approval.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-074 (new) | See a payment lot with its lines (method and the bank details' snapshot) | `GET /api/v1/payroll/lots/{id}` | `payroll.pay` or `payroll.read` | BR-PRL-051 |
| UC-PRL-075 (new) | Hold an employee out of a run under review (Gerencia's note) | `POST /api/v1/payroll/runs/{id}/held-cases` (`If-Match` on the run) | `payroll.approve` | BR-PRL-052, BR-PRL-053 |
| UC-PRL-076 (new) | Take a hold back before the approval | `POST /api/v1/payroll/held-cases/{id}/remove` (`If-Match`) | `payroll.approve` | BR-PRL-052 |
| UC-PRL-077 (new) | Answer a held case with an outcome (the accountant), opening its round | `POST /api/v1/payroll/held-cases/{id}/answer` (`If-Match`) | `payroll.review` | BR-PRL-052, BR-APR-002 |
| UC-PRL-078 (new) | Release a held case: the outcome is applied and the employee joins a lot | `POST /api/v1/payroll/held-cases/{id}/release` (`If-Match`, `Idempotency-Key`) | `payroll.approve` | BR-PRL-052, BR-PRL-051, BR-APR-002 |
| UC-PRL-079 (new) | Send a held case back to the accountant with a note | `POST /api/v1/payroll/held-cases/{id}/ask` (`If-Match`) | `payroll.approve` | BR-PRL-052 |
| UC-PRL-080 (new) | List held cases (the ones to answer or release) | `GET /api/v1/payroll/held-cases` | `payroll.read` | BR-PRL-052 |
| UC-PRL-049 (**retired**) | The close: its endpoint and `payroll.close` are removed; its id is never reused | — | — | BR-PRL-030 |
| UC-PRL-021 (rev.) | Submit: the recipients' snapshot (unverified transfer details refused here), the makers recorded and noted as editors of the round | existing | existing | BR-PRL-030, BR-PRL-053, BR-SUP-023 |
| UC-PRL-048 (rev.) | Review: a maker is barred (by the engine, as an editor) | existing | existing | BR-PRL-053 |
| UC-PRL-022 (rev.) | Approve: no posting; the held employees are left out; the first lot is made from the snapshot, with recipients changed since the submission refused; a zero-net run posts its one PL and is `CERRADA` | existing | existing | BR-PRL-030, BR-PRL-031, BR-PRL-051, BR-PRL-052 |
| UC-PRL-023 (rev.) | Return to draft with a reason, also from `APROBADA` (by `payroll.approve`, not a maker): only while the lot is unpaid and no case or earlier lot exists; the lot is dropped and nothing is posted | existing | `payroll.review` or `payroll.approve`, by status | BR-PRL-030 |
| UC-PRL-025 (rev.) | Void an `APROBADA` run with no paid lot and no released case (its lots dropped, no entry), or a `CERRADA` one (its entry reversed) | existing | existing | BR-PRL-032 |
| UC-PRL-026 (rev.) | Pay a lot: `{lotId, bankAccountId, date, transferReference, cheques}`; `date` is the bank movement's date, kept on the payment and its references, while the entries are dated at the cut-off (BR-TRE-011 matches book items dated on or before a statement's month end, so a December statement line still matches a 30 November item). It posts NOM (crediting the bank) and PROV dated at the period's end, lowers the loans, nets the applications and applies the salary advances. An advance's lot posts its EG as built; a legacy `CERRADA` run is paid as built | existing (`POST /api/v1/payroll/runs/{id}/payment`) | existing | BR-PRL-031, BR-PRL-033, BR-PRL-040, BR-PRL-046, BR-PRL-051 |
| UC-PRL-027, 028 (rev.) | Bank file per lot, from the snapshot; payslips for the employees whose lot is paid | existing (`?lotId=`) | existing | BR-PRL-033, BR-PRL-051 |
| UC-PRL-029 (rev.) | Void a lot's payment: NOM and PROV reversed, the lot `POR_PAGAR` again, the run back to `APROBADA`; refused while a later lot of the run exists | existing (`?lotId=`) | existing | BR-PRL-033, BR-APR-007 |
| UC-PRL-050 (rev.) | Lotes de pago: lots, not runs (`POR_PAGAR` and `PAGADO`), with number, cut, amount, method split, bank, reference and entries | existing | existing | BR-PRL-051 |
| UC-PRL-018, 019 (rev.) | The statuses, the lots, the held cases, the makers, the recipients | existing | existing | BR-PRL-030, BR-PRL-051..053 |
| UC-PRL-043, 033, 034, 035, 044, 055, 060, 064, 065 (rev.) | Read `payroll_posted_line` instead of "closed runs" | existing | existing | BR-PRL-035, BR-PRL-048 |
| UC-PRL-030 (rev.) | A month's contributions are refused while a run of the month has an unpaid lot or an open case | existing | existing | BR-PRL-035 |
| UC-REP-004, UC-PER-003, 006 (rev.) | "Por atender": `PAYROLL_RUN_TO_CLOSE` leaves; `PAYROLL_LOT_TO_PAY` and `PAYROLL_HELD_CASE` (answer, release) come in; the close check per BR-PRL-037 rev. | existing | existing | BR-REP-009, BR-PRL-037 |

### Rules
- **BR-PRL-030 (rev., V338:Q5, R-39/R-48 reversed).** The `PAYROLL` round of two steps stays. The close is gone: an approved run is paid by its lots (L35921, L35963-35967).
  - The approver of a `VALIDADA` run may return it to `BORRADOR` with a reason.
  - A holder of `payroll.approve` who is not a maker may return an `APROBADA` run while its first lot is unpaid, no case is open or released and no earlier lot exists (L35859, L35911-35913).
  - Every run kind takes the flow (`ORDINARIA`, `COMPLEMENTARIA`, `AGUINALDO`, `BONO14`, `ANTICIPO`).
- **BR-PRL-031 (rev., V338:Q5).** Each lot's payment posts two entries, both type `PL` and dated on the period's end (BR-JRN-018 moves them to the recording day when that month is closed):
  - **NOM:** the salary, bonus, employer and withholding lines as built, and the net credited to the bank instead of `SALARIES_PAYABLE` (L35368);
  - **PROV:** the four provisions (L35349-35353), on its own document `PAYROLL_LOT`.
  - Both cover only the lot's employees.
  - A run whose total net is 0 posts its one `PL` at its approval (document `PAYROLL_RUN`, as built) and is `CERRADA` (L35968).
  - A lot whose total is 0 (every remaining net 0 while a case is open) is `PAGADO` at its creation with its NOM and PROV and no bank line, recorded by whoever made it (the approver, or the releaser for a `-Cnn`).
  - An `ANTICIPO` posts its EG at payment as built.
  - `SALARIES_PAYABLE` is no longer credited by new runs.
- **BR-PRL-032 (rev.).** A run is voided while `APROBADA` with no paid lot and no released case (no entry exists; its lots are dropped), or while `CERRADA` (its entry reversed). The voider is not its preparer, nor the zero-net approver (BR-APR-007).
- **BR-PRL-033 (rev., c-124 b and R-40 reversed under V338:Q6).** A run is paid in one or more lots.
  - Each lot is paid once, for its whole amount, from the run's bank (an active GTQ account):
    - one transfer for its `TRANSFERENCIA` lines and one cheque per `CHEQUE` line;
    - to the bank details of the snapshot, never re-read at the payment (L35468-35480);
    - each movement one bank line of the NOM (RUN-D1).
  - A transfer reference is not reused by another lot of the run (L35941).
  - A payment's void reverses NOM and PROV and is refused while a later lot of the run exists.
- **BR-PRL-035 (rev.).** A month's contribution payment counts `payroll_posted_line`. It is refused while a run of the month has an unpaid lot or an open case, and a lot is not paid while its month's contribution payment is live (`PRL_RUN_CONTRIBUTIONS_PAID`, as built for the close).
- **BR-PRL-036, BR-PRL-046, BR-PRL-048, BR-PRL-050 (rev.).** "The close" reads "the lot's payment", for the lot's employees: the loans lowered, a 20h run's applications netted, the provisions counted. The payment's void restores them.
- **BR-PRL-037 (rev.).**
  - A month with an `ORDINARIA` run neither `CERRADA` nor with its first lot `PAGADO`: BLOCKING (`PRL_PERIODS_UNPAID`).
  - An open held case or an unpaid complementary lot of the month: WARNING (`PRL_RUNS_UNPAID`).
- **BR-PRL-040 (rev., C-L7, P2-11).**
  - **Payer:** none of the run's makers (BR-PRL-053), its reviewer, its approver, or anyone who answered or released a held case of it (L35860, L35875). Checked by the service and proved by `payroll_payment_guard`.
  - The closer's clause leaves.
- **BR-PRL-051 (new, C-L2, C-L3).** The approval of a run with a net above 0 makes its first lot from the recipients' snapshot, leaving out the held employees. A recipient whose method or bank details changed since the submission refuses the approval.
  - A released case adds its employee to a new complementary lot (`-Cnn`), or to the open one when the run has no paid lot yet (L35445-35466).
  - The lot's lines are what Treasury pays.
- **BR-PRL-052 (new, P2-10, C-L2).** Held cases (L35707-35857):
  - **Marking:** while a run is `VALIDADA`, a holder of `payroll.approve` who may approve it marks an employee with a note (3-400 characters).
  - **The approval** sends every mark to the accountant and leaves those employees out of the lot.
  - **The answer:** an accountant (`payroll.review`; not the approver who sent it, not a maker) answers with an outcome among those that apply:
    - `CONFIRMAR`;
    - `RETIRAR_ALTA` (a hire recorded for the fortnight);
    - `RETIRAR_BAJA` (a termination or suspension of the fortnight);
    - `SUELDO_ANTERIOR` (a salary change effective in the period).
  - **The outcome's lines** are computed and stored.
  - **The release:** a holder of `payroll.approve`, who is neither the run's reviewer nor the answering accountant, releases the case (the lines are compared again) or sends it back with a note.
  - **What the release does:**
    - `RETIRAR_*` withdraws the HR-1 movement;
    - `SUELDO_ANTERIOR` writes the previous salary (BR-PRL-020 rev.);
    - an employee with lines joins a lot.
- **BR-PRL-053 (new, P2-11, C-L7).** The makers of a run are its preparer and everyone who recorded an input of it in its period: monthly entries, deductions, the ISR, cards, the operator report, pay changes effective in the period, HR-1's movements and HR-2's declarations (L35872).
  - They are recorded at the submission and noted as editors of the round, so the engine bars them from reviewing and approving.
  - Payroll bars them from returning an `APROBADA` run, from deciding cases and from paying.
- **BR-PRL-020 and BR-PRL-042 (rev.).** A salary row is also written by a released case with `SUELDO_ANTERIOR`. Its round is the authority (amendment below).
- **BR-APR-001 (rev.).** `PAYROLL_HELD_CASE` has 1 step; `PAYROLL` rounds may be withdrawn (RUN-2).

### Design
**The entry's owner (serial core).**
- **Two documents per lot, purpose `MAIN` each**, so `Postings`' one live entry per document and purpose holds with no new purpose:
  - **NOM:** document `PAYROLL_PAYMENT` (the lot's payment), type `PL`;
  - **PROV:** document `PAYROLL_LOT` (the lot itself), type `PL`; only the four provisions' expense and liability, as V338's `provision` branch (ASTRA338 L35349-35353; the employer's contributions stay in NOM, L35362-35366).
  - The payment's void calls `Postings.voidFor` on both documents.
- **The zero-net run** posts its one `PL` under `PAYROLL_RUN` as built today (the close's entry, holding the provisions too), at its approval.
- **`journal_entry_document_ck`** (live text `V20261214000000` L138-143) is restated in PRL-0's registration migration:
  - `PAYROLL_PAYMENT`: `EG` `MAIN` (an advance, a legacy run) or `PL` `MAIN` (a lot's NOM);
  - `PAYROLL_LOT` (new): `PL` `MAIN`;
  - the others unchanged. `ledger.api.PostingPurpose` does not change.
- **The 500-line cap (BR-JRN-001)** applies to each entry. A lot's NOM holds today's PL lines less the provisions', plus one bank line per movement (the transfer, each cheque); with RUN-5's split of every guard concept by project it grows to about one line per concept and project. RUN-D3 (a), V338:Q16: `PRL_ENTRY_TOO_LARGE` stays, measured before RUN-5 stage 3.
- **The roles a lot's entries resolve** (`PayrollRunEntry.kt:80-100` lists every payroll role up front): the NOM no longer credits `SALARIES_PAYABLE`, so it leaves the list for a lot's NOM and PROV; only a legacy `CERRADA` run's payment still resolves it. This lets the association's tenant `…0003`, where `SALARIES_PAYABLE` is unset, post payroll once its other roles are named (T-ASOC S1, "Taken provisionally").

**The bank line and the dimensions.**
- The NOM is built as today's PL: the net is a per-group credit, BR-PRL-041's check runs on it (`PayrollRunEntry.kt` L120-135), and then the net is moved to the bank's movement lines with no dimension:
  - one line for the transfer total;
  - one per cheque.
- V338 credits the bank per dimension instead (L35368, L35338-35341). RUN-D1 (a), V338:Q16: ours stays one line per movement.

**The approval (UC-PRL-022), in order:**
1. `PayrollRunService.approve` (`PayrollRunService.kt` L917-946) keeps its checks.
2. It refuses while a marked case has no note.
3. It moves the marks to `CONTABILIDAD` (`sent_by` = approver).
4. It re-reads the recipients from `partners.api.Employees.lockAll`. A changed method or bank details answers `PRL_RECIPIENT_CHANGED`.
5. It inserts lot 0 with every non-held employee, the zero nets included (L35448).
6. A run whose non-held total is 0 and has no case posts its one PL (as built) and ends `CERRADA`; a lot whose total is 0 while a case is open is `PAGADO` at once with its NOM and PROV.

**The payment (UC-PRL-026)** moves everything `close()` did (`PayrollRunService.kt` L951-1013) to the lot:
- `loans.lowerForClose` scoped to the lot's employees;
- `benefitReads.lockForClose` and `markNetted`;
- `SalaryAdvances.settle` for the lot's employees (T-TRE; a complementary lot settles the released employees);
- `refuseOverCeiling`;
- `refuseMissingDimensions`;
- `contributionHolds.refuse`.

Then the bank and reference logic of `PayrollPaymentService.pay` (L79-262), with the bank fixed to the run's and the lot's snapshot used instead of `lockMethods`. The run's `entry_id` stays null.

**Held cases and the round:**
- **The subject.** The accountant's answer submits a `PAYROLL_HELD_CASE` round. Gerencia's release approves it; "ask again" rejects it, and the next answer opens a new round.
- **Why this satisfies BR-APR-002:** the submitter (the accountant) never releases, and the marker is not the round's submitter, so the manager who marked may release (as V338, L35762).
- **The run's reviewer is barred** by payroll's own check (L35762).
- **The outcomes `RETIRAR_ALTA` and `RETIRAR_BAJA`** call T-PRL-HR's `prl.hr.PersonnelMovements.withdrawForCase(movementId, reason, actor)`; `CONFIRMAR` calls `authoriseForCase(movementId, runId, actor)` (`T-PRL-HR.md`, HR-1 "Design"). The approval calls `authoriseWithRun(runId, periodId, frequency, approver, heldEmployeeIds)` (HR-1's revision of UC-PRL-022). The makers bar reads `prl.hr.PersonnelControl.makers(periodId, frequency)` (HR-2: each movement's recorder, source `MOVEMENT`, and each declarant, source `DECLARATION`); `PersonnelMovements.registered(periodId, frequency)` serves the approval and HR-4's annex. Until HR-1 and HR-2 merge, PRL-0's no-op seams answer nothing and authorise nothing.
- **`SUELDO_ANTERIOR`** inserts a `payroll_salary` row of kind `CASO` with `held_case_id`, dated the change's effective date. `payroll_salary`'s unique key becomes `(tenant_id, payroll_employee_id, valid_from, created_at)`, and readers take the latest row of a date. Append-only holds; db-reviewer. The readers that change with the key (grep of `payroll_salary` in `backend/modules`): `LabourFileService`, `PayChangeService`, `PayrollRunComputation`, `PayrollExportPart`, and the tests `LabourFileApiTest`, `PayChangeApiTest`, `PayrollAdvanceApiTest`; the index `payroll_salary_first_uq` (`kind = 'INGRESO'`) is unaffected.

**ADR-0017 amendment 23: `PAYROLL_HELD_CASE` {1}** (numbered by RECONCILE.md).
- **Steps:** `SUBMIT` (the accountant's answer, `payroll.review`), then `APPROVE` (release) or `REJECT` (ask again) by a holder of `payroll.approve` other than the submitter.
- **Guard (RUN-1's migration):** a case in `GERENCIA` ties to an `OPEN` round of its own; `RESUELTA` ties to that round `APPROVED`.
- **No withdrawal.** The plan is `PayrollHeldCaseApprovalPlans`. "Por atender" gains `PAYROLL_HELD_CASE`.
- **The registration migration** adds the subject to the three approval checks.
- **The same amendment** admits `PAYROLL` in `approval_round_withdrawn_ck`, for RUN-2's recall.

**Existing data at the migration** (as V270's P1 did for `EN_APROBACION`):
- **A `CERRADA` unpaid run** (the demo story leaves one, `scripts/demo-data.py` §9a) is paid as built: an EG debiting `SALARIES_PAYABLE`, with no lot. V338 also pays a "Cerrada" cut (L35921).
- **A non-advance run `EN_REVISION`, `VALIDADA` or `APROBADA`** (no recipients, no makers, no lot): the migration refuses to run while one exists; it is closed or returned with the old build first.
- **An advance `APROBADA` or `PAGADA`:** backfilled, `advance_account_id` = the `PAYROLL_ADVANCES` account (what it posted to), `bank_account_id` = its payment's bank when paid, else null and chosen at payment as built; RUN-2's preparation checks apply only to runs submitted after the migration.

**Screens:**
- **The run page:**
  - the close button leaves;
  - "Retener a esta persona" appears in `VALIDADA` (payroll.approve);
  - the lots and cases are tabs.
- **`payroll-approvals`** lists the cases to answer and release.
- **`payroll-batches`** ("Lotes de pago") lists lots. Its label and group are T-UI's (V338 L14553: under Nóminas, and L14546 under Tesorería).

**Permissions:**
- `payroll.close` is retired: removed from `PrlPermissions`, from `PERMISSIONS.md` (row kept, struck, "retired V338") and from the `CONTADOR` and `ADMIN` seeds in `020_demo_profiles.sql`.
- No new code.

**Errors:**
- **New:**
  - `PRL_LOT_STATUS_INVALID` (409);
  - `PRL_LOT_BANK_MISMATCH` (422);
  - `PRL_LOT_LATER_EXISTS` (409);
  - `PRL_RECIPIENT_CHANGED` (409, `params.employees`);
  - `PRL_CASE_STATUS_INVALID` (409);
  - `PRL_CASE_OUTCOME_INVALID` (422);
  - `PRL_CASE_CHANGED` (409);
  - `PRL_CASES_OPEN` (409);
  - `PRL_MAKER_NOT_INDEPENDENT` (422, `params.role`, `params.source`);
  - `PRL_CONTRIBUTION_RUNS_PENDING` (409).
- **Retired with UC-PRL-049:** `PRL_CLOSER_NOT_INDEPENDENT` (never reused).
- **Kept:** `PRL_BANK_NOT_VERIFIED`, which moves to the submission.

### Stages
1. **Registration (PRL-0) and the migration** (db-reviewer): the lots, the recipients, the makers, the view and the restated guards; then UC-PRL-021, 022, 023, 025, 026, 029, the retirement of UC-PRL-049, and the readers moved to `payroll_posted_line`.
   - **Tests:**
     - **TC-PRL-026-\*:**
       - a lot posts NOM and PROV once, NOM credits the bank, both dated at the period's end;
       - a lot paid in a closed month posts on the recording day;
       - the payer bar for each maker source.
     - **TC-PRL-022-\*:**
       - the zero-net run is `CERRADA` with its one entry;
       - a zero lot is `PAGADO` at creation;
       - a changed recipient is refused.
     - **TC-PRL-023-\*:** a return from `APROBADA` leaves no entry and drops the lot.
     - **TC-PRL-029-\*:** the void of a lot's payment restores the loans.
   - **Advisor before the merge.**
2. **UC-PRL-074..080** with the subject, then UC-PRL-050, UC-PRL-027 and 028.
   - **Tests:** a held employee is paid once, through `-C01`, after the first lot was paid; `CONFIRMAR` and `SUELDO_ANTERIOR` now. `RETIRAR_ALTA` and `RETIRAR_BAJA` wait for HR-1, with their tests.
3. **"Por atender", the close check, the contribution refusal.**
4. **Web.**

**Specs:**
- `web/e2e/payroll.runs.spec.ts` (no close button);
- `payroll.batches.spec.ts` (lots);
- new `payroll.held-cases.spec.ts` (the approvals page's cases);
- `payroll.contributions.spec.ts`;
- `payroll.reports.spec.ts` (the readers moved to `payroll_posted_line`);
- `periods.spec.ts`;
- `apr.plans.spec.ts`;
- `reporting.home.spec.ts` (the pending kinds);
- `menu.rail.spec.ts`.

**Seeds and demo:**
- `020_demo_profiles.sql` (`payroll.close` leaves);
- `170_demo_payroll.sql` unchanged;
- `scripts/demo-data.py` §9a: `contador` reviews, `finanzas` approves (the lot is made), `tesoreria` pays the lot; one held case is answered and released, so one `-C01` lot.

### Touches the serial core and other tracks
- **Posting and void (the serial core):**
  - `journal_entry_document_ck` restated (`PAYROLL_PAYMENT` `PL`, the new `PAYROLL_LOT`);
  - entries move from the close to the lot's payment;
  - the run's void and the payment's void are reshaped.
- **Run alone:** this is the only posting rewrite of the build. T-TRE and T-ASOC S4 rebase onto it. Advisor before the merge.
- **The approval engine:** `PAYROLL_HELD_CASE`, and `PAYROLL` in `approval_round_withdrawn_ck` (PRL-0's registration migration).
- **`reporting`** (`Pending.kt`): the pending kinds. Coordinate with T-UI/T-FIN.
- **The period close:** BR-PRL-037's checks (`PayrollPeriodChecks.kt` L29-60).
- **T-PRL-HR:**
  - HR-1's `PersonnelMovements` (`T-PRL-HR.md`, HR-1 "Design"), for the approval and the cases; HR-2's `PersonnelControl.makers`, for the makers' read (both declared with no-op implementations by PRL-0);
  - HR-2's declarations, for the makers' read, and its gate `PRL_PERSONNEL_NOT_CONFIRMED` on UC-PRL-017, 020, 021, 048 and 022 (BR-PRL-076, V338's `verifyRoster` at send, L35925): T-PRL-HR's revision of the same use cases; whichever merges second rebases its rows onto the other's.
  - RUN-1 stage 2's `RETIRAR_*` outcomes wait for HR-1.
- **T-UI:** the menu labels of `payroll-batches` and `payroll-approvals`.

### Conflicts
- **New #44 (reconciled 2026-12-19): BR-NUM-002 (Confirmed) against BR-PRL-051.** The lot's number `LOT-YYYY-MM-<Q1|Q2|MES>`, `-Cnn` from the second lot (ASTRA338 L35442), is derived from its cut, not taken from a `TIPO-YYYY-NNNNNN` counter. Decided by V338:Q6 (V338 wins outside the invariants), provisional; BR-NUM-002's statement is widened through `add-business-rule`, its text otherwise unchanged.

Otherwise none with a Confirmed rule:
- BR-PRL-030..037, 040 and 046 are Draft.
- BR-APR-002 (Confirmed) holds through the round's shape.
- BR-APR-007 holds: the zero-net approver and the payer are the recorders of their entries.

### Reversed answers
- **R-39 and R-48** (register L536): the close step and the closer. Reversed by V338:Q5.
- **The built V270 posting "one `PL` per run holds the net and the provisions"** (BR-PRL-031): a lot posts NOM and PROV apart (V338:Q5); only the zero-net run keeps the one `PL`.
- **c-124 b** (L297, "one bank movement for the total") and **R-40** (L537), already reversed in part: a run is now paid in several lots. Reversed under V338:Q6.
- **The V270 T-PRL list, P1, "Taken provisionally":**
  - "the reviewer may close" and "the payer is not the closer either" lapse with the close;
  - "the payment method is read at payment" is reversed: method and bank details are taken at the submission (V338:Q6, L35417).

### Taken provisionally
- NOM and PROV are two `PL` entries per lot on two documents (the payment, the lot), no new purpose; each lot posts its own employees' provisions.
- Unpaid legacy `CERRADA` runs are paid as built.
- A held case's lines live on the case; the run's figures stay as submitted.
- The recipients' snapshot is taken at the submission and checked again at the approval.
- `SUELDO_ANTERIOR` writes a `CASO` salary row, with the unique key widened and the four readers above changed (money: the advisor reviews the merge).
- A month's contributions wait for its lots and cases.
- "Ask again" is the round's rejection, and a new answer opens a new round.
- A payment's void is refused while a later lot exists.
- The run is `PAGADA` only when no lot and no case is pending.

### Decided (V338:Q16)
- **RUN-D1 (a):** one bank line per movement (the transfer total, each cheque), as built; the per-dimension check holds on the net before it moves to the bank.
- **RUN-D3 (a):** `PRL_ENTRY_TOO_LARGE` stays and refuses the lot; the line count is measured on the client's real project count before RUN-5 stage 3, and (c) comes back to the user only if it falls short.

### V338 parity notes
- **Left out:**
  - singleUserTrial (L35862-35870, L36111);
  - V338's "visto" ticks (L35884-35888; ours is `If-Match` on the version read);
  - the trial journals' `ENSAYO` numbering;
  - V338's `close` action, kept in its table but never reachable for a new cut (L35889, L35963-35964).
- **Kept from ours:**
  - the run's void and the payment's void (V338 has neither);
  - the reviewer bar through the engine.

---

## RUN-2: The fortnight advance per cut, its account and bank, the recall, the carried balance

**Found at PRL-0's merge (2026-12-19).** The recall needs `approval_step_guard` and `approval_round_withdrawn_check` restated so a `PAYROLL` round may be withdrawn: RUN-2's migration carries both (RECONCILE §2, note after the SQL).

### Entities
Owner `payroll`, migration `prl_advance_rules_v338`, after RUN-1's.

**`payroll_run`** (on an `ANTICIPO` run):
- **New columns:**
  - `general_rate_bp` (0-10 000; default 5 000, ASTRA338 L39258);
  - `advance_account_id`;
  - `bank_account_id` (RUN-1's column, set here at preparation);
  - `excess_confirmed`;
  - `zero_confirmed`;
  - `month_confirmed` (V338's "periodicidad y salario devengado", L35950);
  - `load_confirmed_by/at` and `load_stamp` (a hash of the rules, the files' salaries and dimensions and the ceilings, L35016-35036).
- **The guard:**
  - the submission of an `ANTICIPO` needs `load_confirmed_by` = the submitter, with a current stamp;
  - with a net above 0 it needs both accounts set and different;
  - with a net of 0 it needs `zero_confirmed`.

**`payroll_advance_rule`** (new), one row per `ANTICIPO` run and labour file:
- `mode`: `GENERAL`, `PORCENTAJE`, `MONTO`, `OMITIR`;
- `rate_bp` (`PORCENTAJE`);
- `amount` (`MONTO`);
- `note`: 3-160 characters, required for `OMITIR` (L35028);
- written only while the run is `BORRADOR`.

**`payroll_run_revision`** (new): the recall's history (L35072-35092).
- **Columns:** `run_id`, `revision`, `prepared_by`, `reviewed_by`, `snapshot` (jsonb of the lines and the rules), `recalled_by/at`.
- **Append-only.**

**The carried balance has no table of its own.**
- **The advance ledger is a read**, like the benefit account: per employee and month, what the `PAGADO` advance lots paid, less the `ANTICIPO_APLICADO` lines in `payroll_posted_line`.
- **The settlement records what it carries** in a memo line `ANTICIPO_ARRASTRE` (amount ≥ 0, outside `gross` and `deductions`).
- **Restated:** `payroll_run_line_concept_ck` and `payroll_run_net_agrees_ck`, with the memo concept left out.

**Lock orders:**
- **A settlement's preparation:** the period, the month's `ANTICIPO` `FOR SHARE`, then the earlier months' carried balances (read).
- **The recall:** the run, then its round (withdrawn).

**Audit:**
- `payroll_run.advance_rules`;
- `payroll_run.load_confirm`;
- `payroll_run.recall`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-081 (new) | Set a cut's advance: the general rate, each file's mode, rate, amount or omission with a reason, the asset account, the bank and the confirmations (excess, zero, month) | `PUT /api/v1/payroll/runs/{id}/advance-rules` (`If-Match`) | `payroll.prepare` | BR-PRL-054, BR-PRL-055 |
| UC-PRL-082 (new) | Confirm the advance's load (the operator's seal before the report and the submission) | `POST /api/v1/payroll/runs/{id}/load-confirmation` (`If-Match`) | `payroll.prepare` | BR-PRL-054 |
| UC-PRL-083 (new) | Recall a submitted advance to edit it (its preparer, before the approval) | `POST /api/v1/payroll/runs/{id}/recall` (`If-Match`) | `payroll.prepare` | BR-PRL-054, BR-PRL-030 |
| UC-PRL-084 (new) | The advance ledger: per employee and month, advanced, applied, carried, and its reconciliation with the books | `GET /api/v1/payroll/advances?month=` | `payroll.read` | BR-PRL-056 |
| UC-PRL-017, 020 (rev.) | The `ANTICIPO` takes each file's amount from its rule (above the ceiling refused); the settlement nets the advance up to what is available and carries the rest | existing | existing | BR-PRL-021, BR-PRL-026, BR-PRL-054, BR-PRL-056 |
| UC-PRL-021, 022 (rev.) | Submit needs the load confirmed by the submitter, the accounts and the confirmations; the approval re-checks the ceilings and the accounts (L35957-35960); a zero advance ends `PAGADA` with no lot and no payment | existing | existing | BR-PRL-054, BR-PRL-055 |
| UC-PRL-026, 029 (rev.) | An advance's lot is paid from the cut's bank only, and its EG debits the cut's account; the void as built | existing | existing | BR-PRL-055, BR-PRL-033 |
| UC-PRL-019 (rev.) | The rules, the ceilings, the account and bank, the carried balance per employee | existing | existing | BR-PRL-054..056 |

### Rules
- **BR-PRL-021 (rev., V3-C1).**
  - The `ANTICIPO` line of each `MENSUAL_ANTICIPO` file comes from its rule (BR-PRL-054), not from ⌊salary ÷ 2⌋ (`PayrollCalculator.kt` L296).
  - A file hired after the 15th, or ended before it, still gets none (L35602).
  - The settlement nets the advance (BR-PRL-056) instead of refusing a negative net.
  - "The settlement waits until the advance is `PAGADA`" is unchanged: a zero advance is `PAGADA` with no payment (V338's "Pagada", L36009).
- **BR-PRL-026 (rev., V3-C3).**
  - The advance netted is min(the advance paid, its earned cap, the net available after IGSS, ISR, the loan and the fee) (L35257). The rest is carried (BR-PRL-056).
  - Only RUN-4's judicial and extraordinary deductions can still make the net negative, which is refused (`PRL_NET_NEGATIVE`, L35259).
  - With a loan or fee override, the net available must still cover the advance (L35258).
- **BR-PRL-054 (new, V3-C1, V3-C2).** A cut's advance per file:
  - **Modes:**
    - `GENERAL`: the cut's rate;
    - `PORCENTAJE`: the file's own rate (0-10 000 bp);
    - `MONTO`: a fixed amount;
    - `OMITIR`: nothing, with a reason.
  - **Rounding:** rate × salary ÷ 10 000, rounded half up to the cent (L35001-35006).
  - **The earned amount** = ⌊salary × days in service in the month up to a day ÷ 30⌋, less the absence losses of approved documents (L34975-34982).
  - **The ceiling:** the amount never exceeds what is earned to the month's end (`PRL_ADVANCE_OVER_CEILING`).
  - **The excess:** an amount above what is earned to the 15th needs `excess_confirmed` (L35700-35706).
  - **The hold:** a file held back at the cut must be `OMITIR` (L35700-35703: `advanceHold(s,p)` is `rosterReason(s,p,0)`). Reconciled with V338:Q10 and V338:Q11 (2026-12-19): held are a `SALARIO_FIJO` file whose suspension is in force at the cut (HR-2's `SUSPENSION_VIGENTE`) and a file with a Baja dated on or before the cut (registered or authorised; HR-1's movements). A guard is never held for a suspension (V338:Q11). A held Baja gets no advance, and the month-end run pays its days up to the termination date (BR-PRL-074, V338:Q10), so no worked day is dropped. The hold reads `PersonnelControl.roster(periodId, frequency)`: its `SUSPENSION_VIGENTE` exclusions and the included files whose projected termination is on or before the cut.
  - **The confirmations:** a cut that pays nothing needs `zero_confirmed`, and every cut needs `month_confirmed`.
  - **The load:** the preparer confirms the load (its stamp). A change of the rules, salaries or dimensions after that needs a new confirmation (L35030-35036).
  - **The recall:** the preparer may recall the submitted advance while it is `EN_REVISION` or `VALIDADA` with no lot and no entry. The recall withdraws its round and keeps a revision (L35072-35092).
- **BR-PRL-055 (new; reverses T-PRL D-1).** The cut's asset account and bank:
  - **The account:** an active posting asset account under 11204 "Otras cuentas por cobrar" (V41; both roles' accounts, 112040113 and 112040105, sit under 1120401) that is not a bank's or a petty-cash fund's ledger account. It holds no system role, or holds `PAYROLL_ADVANCES` or `ADVANCES` (V338's choice, L37647-37661, made structural). The default is `PAYROLL_ADVANCES`'s account.
  - **The bank:** an active GTQ account, different from the asset account (L35933-35934). The payment must use it (`PRL_LOT_BANK_MISMATCH`).
  - **The settlement** credits the account the advance's EG debited (L34987-34990).
- **BR-PRL-056 (new, V3-C3; RUN-D2).** An advance not absorbed by its settlement stays on the asset account as the employee's carried balance.
  - **The check before a settlement lot posts** (L35985-35988), per employee: advance paid = netted earlier + netted now + carried.
  - **The book side:** the posted lines on the account of the run's own documents must equal those sums (`Postings.lines`, `Postings.kt` L425). A difference refuses the payment (`PRL_ADVANCE_UNRECONCILED`).
  - **The next month's settlement** nets the carried balances first, oldest first, under the same cap (RUN-D2 a, V338:Q13, provisional on #43).
  - **Two advances on one account.** The cut's account may be `ADVANCES`'s (112040105), which T-TRE's extraordinary salary advances also debit (their own `advance.account_id`, fixed at their payment's approval). The book check therefore compares, per account, the run's own documents' lines on it (the `ANTICIPO` lot's EG debits; each settlement NOM's credits) with payroll's own posted lines of **both** concepts on that account: `ANTICIPO_APLICADO` (the cut's advance) and `ANTICIPO_EXTRAORDINARIO` (each line carries its `salary_advance_account_id`, RUN-4). PAY's own EG that paid an extraordinary advance is not a document of the run and is never read. So either account choice reconciles, and an extraordinary advance clears on the account its payment debited.

### Design
- **The computation:**
  - `PayrollRunComputation.advance` (L437-457) reads the rules.
  - The settlement's netting (L223) becomes BR-PRL-026's min and writes `ANTICIPO_ARRASTRE` for the rest.
- **The book check** reads the advance's EG and the settlements' NOM lines through `ledger.api.Postings.lines(entryId)` (it exists, `Postings.kt` L425). Payroll's lines carry no employee, so the books are compared per run in total; per employee, the source is payroll's own lines.
- **The advance lot's EG** debits the cut's account per branch × cost centre × business line, as built (`PayrollPaymentService.kt` L136-199), and credits the bank in one line.
- **The recall** uses `Approvals.withdraw` (`Approvals.kt` L258-262; `PAYROLL` is admitted by RUN-1's amendment). RUN-2's migration restates `payroll_run_guard` (RUN-1's text) so `EN_REVISION` or `VALIDADA` → `BORRADOR` is also allowed with the run's latest round `WITHDRAWN`, for an `ANTICIPO` only; today the return needs it `REJECTED`.
- **Screens:** the advance's run page gets a rules grid (mode, rate, amount, reason, earned to the 15th, ceiling), the account and bank selects, the three confirmations and "Confirmar carga". "Retirar para editar" is shown to the preparer.
- **New errors:**
  - `PRL_ADVANCE_RULE_INVALID` (422);
  - `PRL_ADVANCE_OVER_CEILING` (422, `params.employees`);
  - `PRL_ADVANCE_EXCESS_UNCONFIRMED` (422, `params.employees`);
  - `PRL_ADVANCE_ZERO_UNCONFIRMED` (422);
  - `PRL_ADVANCE_LOAD_UNCONFIRMED` (409);
  - `PRL_ADVANCE_ACCOUNT_INVALID` (422);
  - `PRL_ADVANCE_UNRECONCILED` (409);
  - `PRL_RECALL_NOT_PREPARER` (422).

### Stages
1. **The migration, UC-PRL-081..083 and UC-PRL-017, 021, 022.**
   - **Tests:** the four modes, the half-up rounding, the ceiling, the excess confirmation, the hold, a zero cut `PAGADA` with no payment, the recall withdrawing the round.
2. **The settlement's netting and carry, UC-PRL-084.**
   - **Tests:** absences after the 15th leave a carried balance; the next month nets it; the book check catches a manual entry's difference.
3. **Web.**

**Specs:**
- `payroll.runs.spec.ts`;
- `payroll.batches.spec.ts`;
- `payroll.reports.spec.ts` (the advance ledger).

**Seeds and demo:** `170_demo_payroll.sql` is unchanged. `scripts/demo-data.py` sets the general rate to 50 %, V338's sample (L39258).

### Touches the serial core and other tracks
- **Posting:** the advance's EG account is chosen per cut, and the settlement's credit follows it. Advisor before the merge, after RUN-1.
- **T-TRE:** its `SUELDO` advance posts to `ADVANCES` (T-TRE list), one of the selectable accounts. The book check reads per document, so the two never mix in it.

### Conflicts
- None with a Confirmed rule: BR-PRL-021 and BR-PRL-026 are Draft.
- The carried balance's recovery joins conflict #43 (RUN-4).

### Reversed answers
- **T-PRL D-1** (register L567): the advance's account is chosen per cut, with `PAYROLL_ADVANCES` as the default (V338:Q6, L35040-35044).
- **The V270 T-PRL list, P1 parity note** (`UseCase-PRL.md` L89, "the bank chosen at payment"): for an advance, the bank is chosen at preparation (L35031, L35917).
- **The V270 T-PRL list, P2 "Taken provisionally", "The advance is ⌊salary ÷ 2⌋":** now set by the cut's rules (V338:Q6).

### Taken provisionally
- The default account is `PAYROLL_ADVANCES`; V338's default is our `ADVANCES`.
- The eligible accounts are defined structurally.
- The recall applies to `ANTICIPO` runs only, as V338's `reopenAdvance`.
- A zero advance ends `PAGADA` with no payment.
- The earned amount counts 30-day months.
- The carried balance is a read plus a memo line.
- The book check is made per run, in total.

### Decided (V338:Q13)
**RUN-D2 (a):** the next settlement nets a carried advance first, whole, under the same cap, provisional under conflict #43 with the labour reviewer. The finiquito (T-PRL-HR's HR-5) shows any balance left.

### V338 parity notes
- **Left out:**
  - The account picker's name matching (L37653-37661): replaced by a structural set.
  - The advance's debit collapsed to one line (L35379-35386): ours keeps one debit per branch × cost centre × business line, because the account may require dimensions (BR-JRN-013). The bank side is one line, as in V338.
- **Not modelled by V338:** the next month. Its `period` is fixed (L34876).

---

## RUN-3: Monthly entries per period, contract flags, the mid-month hire

**Found at PRL-0's merge (2026-12-19).** A file opened through the API (POST, `scripts/demo-data.py`, the run fixtures) now starts with `overtime_allowed` and `productivity_allowed` false (seeded files keep true). Before RUN-3's monthly entries read them, `scripts/demo-data.py` and every run fixture that pays overtime or productivity set both flags, or the demo's guards lose those lines.

### Entities
Owner `payroll`, migration `prl_monthly_entries`.

**Read from PRL-0 (T-PRL-HR's list), never created here.** PRL-0 creates the file's contract flags and `isr_method`; this slice reads them under the names PRL-0 gives:
- `overtime_allowed` and `productivity_allowed` (ASTRA338 L34892-34898);
- `isr_method` (`AUTOMATICO`, `OPERADOR`).

**`payroll_monthly_entry`** (new):
- **Columns:**
  - `period_id`: the month's `Q2` or `MES` period;
  - `payroll_employee_id`;
  - `overtime_hours`: thousandths, 0-100 000, at most two decimals (L34925);
  - `extra_bonus` and `productivity`: cents, 0-100 000 000;
  - `support`: 3-160 characters when anything changes;
  - `agreement` and `indicator`: 3-160 each, when productivity changes (L34929-34932);
  - `status`: `BORRADOR`, `EN_PLANILLA` (frozen by a submission), `INTEGRADA` (approved with the run), `DESCARTADA`;
  - `run_id`;
  - `saved_by/at`.
- **Uniqueness:** one live entry per period and file.
- **Guard:** written only while the period's `ORDINARIA` run of the file's frequency is `BORRADOR` or does not exist (L34913).

**Concepts:** `BONO_EXTRA` and `INCENTIVO_PRODUCTIVIDAD` (P3) stay. `HORAS_EXTRA` is now also produced from an entry.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-085 (new) | Save an employee's monthly entries of a period (a draft) | `PUT /api/v1/payroll/periods/{id}/monthly-entries/{employeeId}` (`If-Match` when it exists) | `payroll.prepare` | BR-PRL-057 |
| UC-PRL-086 (new) | List a period's monthly entries | `GET /api/v1/payroll/periods/{id}/monthly-entries` | `payroll.read` | BR-PRL-057 |
| UC-PRL-087 (new) | Discard a draft entry | `POST /api/v1/payroll/monthly-entries/{id}/discard` (`If-Match`) | `payroll.prepare` | BR-PRL-057 |
| UC-PRL-017, 020 (rev.) | The month's closing run reads the entry (else the file's standing concept); a `SALARIO_FIJO` file's overtime comes from it; the contract flags enforced; the mid-month hire's proration tested | existing | existing | BR-PRL-057, BR-PRL-043, BR-PRL-025, BR-PRL-026 |
| UC-PRL-021, 022 (rev.) | Submit freezes the entries (`EN_PLANILLA`) and refuses a flag off or a missing support; the approval integrates them (L35963) | existing | existing | BR-PRL-057 |
| UC-PRL-014 (rev.) | `HORAS_EXTRA` is refused for a `SALARIO_FIJO` file; guards keep it | existing | existing | BR-PRL-057, BR-PRL-023 |
| UC-PRL-051 (rev.) | A `BONO_EXTRA` or `INCENTIVO_PRODUCTIVIDAD` change is refused when the file's flag is off | existing | existing | BR-PRL-043 |

### Rules
- **BR-PRL-057 (new, V3-C4).** A `SALARIO_FIJO` file's overtime hours, extra bonus and productivity incentive for a month are a monthly entry of the month's closing period:
  - saved as a draft by a holder of `payroll.prepare`, frozen into the run by its submission, and integrated by its approval (L34912-34974, L35963);
  - it replaces the file's standing value of the concept for that month (`variablesFor`, L34900-34907);
  - an amount of hours or productivity is refused when the file's flag is off, at the save, the submission and the approval (L34892-34898, L35898);
  - a change needs its support, and a productivity change its agreement and indicator;
  - overtime is valued as BR-PRL-025 says (salary ÷ 240 × 1.5).
- **BR-PRL-043 (rev.).** The standing monthly amount stays (P3's pay change), but a month's entry overrides it for that month. A productivity change is refused when the flag is off.
- **BR-PRL-025 (rev.).** A `SALARIO_FIJO` file's overtime comes from its monthly entry. The `HORAS_EXTRA` and `HORAS_DOBLES` novelties stay for guards (BR-PRL-023 unchanged for them).
- **BR-PRL-026 (V3-C13): no change.** Salary and bonus prorated by days in service (L35120-35123, L35230-35233) are already built (`PayrollCalculator.kt` L189-199 and L206-208); tests only.

### Design
- **What the run reads:** a period's entry that is `INTEGRADA` or `EN_PLANILLA`; at the preparation, its `BORRADOR` entry; otherwise the standing concept.
- **The makers:** an entry's saver is a maker (BR-PRL-053, `MONTHLY_ENTRY`).
- **Screens:** a "Novedades del mes" grid on the run page of a `MES` or `Q2` run, one row per employee: hours, extra bonus, productivity, support, agreement and indicator, with the flag shown. A draft can be saved and discarded.
- **New errors:** `PRL_CONCEPT_NOT_ALLOWED` (422, `params.employees`, `params.concept`), `PRL_MONTHLY_ENTRY_FROZEN` (409).

### Stages
1. **The migration (it waits for PRL-0's flags), UC-PRL-085..087, and UC-PRL-017, 021, 022, 014.**
   - **Tests:** the override; a flag off at each step; TC-PRL-017 for a hire on the 16th and on the 1st of a 31-day month.
2. **Web.**

**Specs:**
- `payroll.runs.spec.ts`;
- `payroll.attendance.spec.ts` (`HORAS_EXTRA` for a fixed-salary file);
- `payroll.files.spec.ts` (the flags, read only).

**Seeds:** `170_demo_payroll.sql` sets the flags on the demo's `SALARIO_FIJO` files, with one file having both off, as V338's EM-D02 (L34884).

### Touches the serial core and other tracks
- **The serial core:** none.
- **PRL-0 and T-PRL-HR:** the flags' columns, and their edit through HR-3's file-change requests.

### Conflicts
None: BR-PRL-023, BR-PRL-025 and BR-PRL-043 are Draft.

### Reversed answers
- **The V270 T-PRL list, P3 "Taken provisionally":**
  - "V270's overtime hours as a pay change stay novedades (UC-PRL-014)": reversed for `SALARIO_FIJO` files.
  - "Concepts recur monthly": reversed in part. The standing value recurs unless a month's entry replaces it (V338:Q6).

### Taken provisionally
- The entry sits on the month's closing period.
- Guards keep their novelties.
- A `SALARIO_FIJO` file has no double-time hours; V338 has none (L35115-35117).
- Hours carry two decimals.

### What the user decides
None.

### V338 parity notes
- **Left out:** V338's Q1 entries, "autorizadas para el día 15" (L34901-34907). An advance reads no novelty (BR-PRL-021), and V338's own Q1 hours code is dead (lane P1, notes).
- **Left out:** the cut-off fixed on the 30th (L34888).

---

## RUN-4: Deductions: judicial, extraordinary salary advance, loan and fee overrides, the operator's ISR

### Entities
Owner `payroll`, migration `prl_run_deductions`.

**`payroll_run_deduction`** (new): one per settlement run (the month's closing run) and file. Written only while the run is `BORRADOR`.
- `judicial_amount` (0-100 000 000 cents) and `court_order` (3-120 characters when the amount is above 0, L35152);
- `loan_amount` (0 up to the loan's balance) and `loan_reference` (3-120, L35204-35208);
- `fee_mode` (`TASA`, `MONTO`, `NINGUNA`), `fee_amount` and `fee_reference` (3-120, L35212-35219);
- `recorded_by/at`.

**No decisions table for salary advances.** The decisions live in T-TRE's table, written through `SalaryAdvances.decide` (T-TRE list, "Design").

**`payroll_run_line`** gains three columns, set only on `ANTICIPO_EXTRAORDINARIO` lines, with no foreign key (it would point up):
- `salary_advance_id`;
- `salary_advance_number`;
- `salary_advance_account_id`.

**`payroll_run_isr_entry`** (new): one per settlement run and file.
- `mode` (`AUTOMATICO`, `OPERADOR`);
- `amount` (0-100 000 000) and `reference` (3-160, L35125-35139);
- `estimated`: the rule's figure, kept as evidence;
- `recorded_by/at`.

**`payroll_run_line.concept`** gains two deductions, inside `deductions`: `RETENCION_JUDICIAL` and `ANTICIPO_EXTRAORDINARIO`. The concept check is restated.

**`system_account_role_ck`** gains `JUDICIAL_WITHHOLDINGS_PAYABLE` (V338:Q7). In the demo the role names a new provisional account, 211020113 "Retenciones judiciales por pagar (provisional)", under 2110201. V41 has 211020101..110; 111 and 112 are ours (`070_demo_system_accounts.sql` L134, L148).

**Lock orders:**
- **A settlement's recording:** the run, then `SalaryAdvances.decide`, which takes the advances' locks in T-TRE.
- **A lot's payment:** RUN-1's order, where `settle` comes after the NOM is posted.

**Audit:** `payroll_run.deductions` and `payroll_run.isr_entry`. The advances' own events are T-TRE's.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-088 (new) | Record an employee's deductions in a settlement: the judicial amount and order, the loan and fee overrides, and each salary advance discounted or deferred with a reason (through `SalaryAdvances.decide`) | `PUT /api/v1/payroll/runs/{id}/deductions/{employeeId}` (`If-Match` on the run) | `payroll.prepare` | BR-PRL-058, BR-PRL-059, BR-PRL-060 |
| UC-PRL-089 (new) | Record an employee's ISR for the month: the rule's figure, or the operator's amount with its reference | `PUT /api/v1/payroll/runs/{id}/isr/{employeeId}` (`If-Match` on the run) | `payroll.prepare` | BR-PRL-061 |
| UC-PRL-090 (new) | The salary advances open for a settlement (`SalaryAdvances.open`), with their decision | `GET /api/v1/payroll/runs/{id}/salary-advances` | `payroll.read` | BR-PRL-059 |
| UC-PRL-017, 020 (rev.) | The deductions in order: IGSS, ISR, the loan and the fee, then the advance (BR-PRL-026), then the judicial and extraordinary deductions; a negative net is refused | existing | existing | BR-PRL-026, BR-PRL-058..061 |
| UC-PRL-021, 022 (rev.) | Submit refuses an employee with a due advance and no decision (T-TRE), an `OPERADOR` file without its ISR, and a deduction changed since the preparation (L35898, L35958) | existing | existing | BR-PRL-059, BR-PRL-061 |
| UC-PRL-024, 025 (rev.) | A discard or a void calls `SalaryAdvances.release` | existing | existing | BR-PRL-059 |
| UC-PRL-026, 029 (rev.) | The NOM credits `JUDICIAL_WITHHOLDINGS_PAYABLE` and each advance's stored account; the payment calls `settle`, its void `unsettle` | existing | existing | BR-PRL-031, BR-PRL-059 |
| UC-PRL-055, 033, 028, 035, 044 (rev.) | The loan override in the loan report; "other deductions" in the salary book (L39441) and the payslip; the typed ISR in the ISR total and the certificate | existing | existing | BR-PRL-015, BR-PRL-060, BR-PRL-061 |

### Rules
- **BR-PRL-058 (new, V3-C6; V338:Q7 safety fix).** A judicial deduction, per employee in the month's settlement:
  - an amount with its court-order reference;
  - deducted after the advance (L35255-35259);
  - credited to the role `JUDICIAL_WITHHOLDINGS_PAYABLE`, not to IRTRA and INTECAP's account (V338 L34877 and L35362 put it on 211020204, our `ISR_WITHHELD`).
  - Provisional: for the labour reviewer, whether the legal limits of a wage garnishment (Código de Trabajo arts. 96-97) should apply; they are not applied.
- **BR-PRL-059 (new, V3-C7, C-L4; provisional, conflict #43).** A `SUELDO` advance of T-TRE that is confirmed and due by the month's end (T-TRE's BR-PAY-053; L35155-35158) is either discounted whole in the month's settlement or deferred with a reason.
  - An employee with a due advance and no decision refuses the submission.
  - A discounted advance becomes an `ANTICIPO_EXTRAORDINARIO` line that copies its id, number and account, and the NOM credits that stored account (L35361).
  - The payment of the lot that pays the employee settles it; the payment's void unsettles it; a run's discard or void releases the decisions.
- **BR-PRL-060 (new, V3-C8; provisional, conflict #43 for the loan).** The month's overrides:
  - **The loan's instalment** may be set from 0 up to the loan's whole balance, with a document reference (L35198-35208).
  - **The association fee** is the standing amount, or one of:
    - `TASA`: 3 % of the month's salary after absences, 300 bp rounded half up (L35213);
    - `MONTO`: an amount;
    - `NINGUNA`: no fee.
    An override carries an authorisation reference of 3-120 characters.
  - Both stay deductions of BR-PRL-026.
- **BR-PRL-061 (new, V3-C5; provisional on a-72).**
  - A file whose `isr_method` is `OPERADOR` needs, in each settlement, the operator's amount (0 allowed) with a reference of 3-160 characters. An `AUTOMATICO` file may take one too (L35124-35139).
  - The run withholds the typed amount, and the rule's figure is kept beside it. BR-PRL-028 still computes the projection.
- **BR-PRL-026 (rev.).** "No other deduction exists" now names the judicial and extraordinary deductions too.
- **BR-PRL-046 (rev.).** The ÷ 24..÷ 5 range binds the instalment, while a month's override may go from 0 to the balance (BR-PRL-060).
- **BR-PRL-028 (rev.).** The operator's typed amount (BR-PRL-061) replaces the rule's figure for that employee and month.
- **BR-PRL-031 (rev.).** The NOM's credits to `JUDICIAL_WITHHOLDINGS_PAYABLE` and to the advances' accounts.
- **BR-COA-007 (rev.).** The role `JUDICIAL_WITHHOLDINGS_PAYABLE`.

### Design
- **The seam is T-TRE's** (`docs/decisions/lists/v338/T-TRE.md`, "Design").
  - `payroll.api.SalaryAdvances` is declared in payroll and implemented by `purchasing`, with the new edge `purchasing -> payroll` (the `AttendanceHolds` pattern). It offers `open`, `decide`, `release`, `settle` and `unsettle`. T-TRE also declares and implements, in payroll, `payroll.api.SalaryAdvanceWindow` (eligibility).
  - T-TRE's stage 1 merges the declarations first, and RUN-4 waits only for that stage.
  - With no implementation wired, payroll sees no advances. Payroll's tests wire `StubSalaryAdvances`.
- **`decide` replaces the run's whole set** (an advance left out loses its row, `T-TRE.md`, "Design", `SalaryAdvances.decide`). The signatures are T-TRE's: `open(employeeIds, runId)`, `decide(runId, runNumber, monthEnd, decisions, actor)`, `release(runId, actor)`, `settle(runId, employeeIds, entryId, actor)`, `unsettle(entryId, actor)`. UC-PRL-088 is per employee, so it locks the run `FOR NO KEY UPDATE`, reads the run's current decisions through `open(the run's employees, runId)`, replaces this employee's, and sends the whole set; two employees' saves wait on the run's lock.
- **`decide`'s refusals** (`NOT_OPEN`, `NOT_CONFIRMED`, `NOT_DUE`, `CLAIMED`) are mapped to one payroll code, `PRL_SALARY_ADVANCE_REFUSED` (422, `params.advances`, `params.reason`), so no `PAY_` code reaches a payroll endpoint.
- **An advance changed or voided since the preparation** answers `PRL_DEDUCTION_CHANGED` (it exists) at the submission, the approval and the payment.
- **The NOM line's dimensions** are the employee's, as for the other deductions (BR-PRL-041). It credits the stored `accountId`, never the role read again.
- **The account clears (reconciled 2026-12-19).** `accountId` is the advance's `account_id` (`V20261211160200__pay_advance.sql:77`), which T-TRE's approval sets from the role `ADVANCES` (112040105 in the demo) when it debits it; the NOM's `ANTICIPO_EXTRAORDINARIO` credit goes to that same account, copied into `payroll_run_line.salary_advance_account_id`, so each advance's debit and credit meet on one account. V338 does the same with one fixed account: the treasury's `salaryAccount` is payroll's `accounts.bridge` 112040105 (ASTRA338 L27748, L36410, L34877), checked at L28036 and credited at L35361. This is **not** the Q1 advance's per-cut account (RUN-2, BR-PRL-055, default `PAYROLL_ADVANCES`, V338's `advanceCode`, L34985-34988); RUN-2's book check counts both concepts per account, so a cut that chooses `ADVANCES` still reconciles.
- **Screens:** the run page's employee card gains "Descuentos" (the judicial amount with its order, the loan and fee overrides, each advance to discount or defer) and "ISR del mes" (the rule or the operator).
- **New errors:**
  - `PRL_SALARY_ADVANCE_UNDECIDED` (422, `params.employees`);
  - `PRL_SALARY_ADVANCE_REFUSED` (422);
  - `PRL_ISR_ENTRY_MISSING` (422, `params.employees`);
  - `PRL_LOAN_OVERRIDE_INVALID` (422).

### Stages
1. **The migration (db-reviewer; the role in PRL-0's registration), UC-PRL-088 without advances, UC-PRL-089, and the order of the computation.**
   - **Tests:** the judicial line on its own role; the fee at 3 %; a loan override of the whole balance; an operator's ISR of 0 with its reference.
2. **After T-TRE's stage 1:** UC-PRL-090, the advances in UC-PRL-088 and UC-PRL-021, `release` from UC-PRL-024 and 025, and `settle` and `unsettle` from UC-PRL-026 and 029, on the stub.
   - **Tests:** discounted; deferred; voided in T-TRE before the payment (`PRL_DEDUCTION_CHANGED`); a held employee settled by `-C01`.
3. **Web.**

**Specs:**
- `payroll.runs.spec.ts`;
- `payroll.reports.spec.ts` (the salary book's other deductions);
- `coa.chart.spec.ts` (the role count).

**Seeds:** `070_demo_system_accounts.sql` (211020113 and its role).

### Touches the serial core and other tracks
- **`system_account_role_ck`:** a new role, in PRL-0's registration.
- **Posting:** new NOM credits. The advisor reviews before the merge.
- **T-TRE:** the seam and the edge `purchasing -> payroll`, which T-TRE adds to the module table in `backend/CLAUDE.md`.

### Conflicts
- **New #43: BR-PRL-014 (Draft) against BR-PRL-059, BR-PRL-060 and BR-PRL-056.** V338:Q7 asks for the row although BR-PRL-014 is Draft.
  - BR-PRL-014 recovers employer-worker debts in at least five pay periods (Código de Trabajo art. 99).
  - V338 recovers an extraordinary advance whole in one run (L35155-35163), and lets one month's loan instalment take the whole balance (L35204). RUN-D2 recovers a carried advance in the next settlement.
  - This is built provisionally, as V338 does: the use cases are marked provisional, the question goes to `pending.md` for the labour reviewer, and BR-PRL-014's text is not edited.
- **The judicial deduction** contradicts no rule. Its legal limits go to `pending.md` as a question, with no row.

### Reversed answers
- **R-43 and N-39** (register L540), in part: the instalment's ÷ 24..÷ 5 range no longer binds the month's override (V338:Q6; provisional by V338:Q7).
- **a-72** (provisional a) is not reversed. Each file chooses the rule or the operator, V338 is evidence for both, and a-72 stays open.

### Taken provisionally
- Deductions are recorded on the settlement run, not on the file.
- The judicial deduction comes after the advance, in V338's order.
- A court order has 3-120 characters.
- The fee's 3 % is of the month's salary after absences.
- `payroll.prepare` records deductions and the ISR.
- The new account 211020113.
- `decide`'s refusals map to one payroll code.

### What the user decides
None. Where the advance lives is decided: a PAY `SUELDO` advance (V338:Q16 a).

### V338 parity notes
- **Left out:** the judicial deduction on 211020204 (V338:Q7).
- **Left out:** V338's estimated ISR at the month's cut (L35243-35249). Ours keeps BR-PRL-028's projection, since R-42 stands.

---

## RUN-5: IGSS base, the operator's cards and report, every-dimension balance, the payment-control report

### Entities
Owner `payroll`, migration `prl_operator_report`.

**`payroll_run_card`** (new):
- **Columns:** `run_id`, `payroll_employee_id`, `stamp`, `saved_by/at`.
- **The stamp:** a hash of the employee's computed lines, entries, deductions, ISR and advances, like V338's `stamp` (L35318-35319).
- **Life:** one row per run and employee, replaced by a new save. A card is stale when its stamp no longer matches.

**`payroll_operator_report`** (new):
- **Columns:**
  - `run_id`, `revision`;
  - `number`: `<run number>-OPn` (L35297);
  - `stamp`: a hash of the run's lines, the excluded employees and the annex;
  - `generated_by/at`;
  - `checked_by/at`, set by the submission.
- **Append-only:** the checked columns are set once.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PRL-091 (new) | Save an employee's card (the operator's check of one computed employee) | `POST /api/v1/payroll/runs/{id}/cards/{employeeId}` (`If-Match` on the run) | `payroll.prepare` | BR-PRL-062 |
| UC-PRL-092 (new) | Generate the operator report of a draft run | `POST /api/v1/payroll/runs/{id}/operator-reports` | `payroll.prepare` | BR-PRL-062 |
| UC-PRL-093 (new) | See an operator report (what the reviewer reads) | `GET /api/v1/payroll/operator-reports/{id}` | `payroll.read` | BR-PRL-062 |
| UC-PRL-094 (new) | Management payment-control report: per employee, authorised, batched, posted and the difference, with the lots and the held cases | `GET /api/v1/payroll/reports/payment-control?runId=` | `payroll.payment_control` | BR-PRL-063 |
| UC-PRL-021 (rev.) | Submit takes `{operatorReportId, checked: true}`: the current report, generated by the submitter, and every live employee's card saved and current (L35303-35310, L35929) | existing | existing | BR-PRL-062 |
| UC-PRL-017 (rev.) | The IGSS base: productivity always in it; the opt-in adds only the bonus | existing | existing | BR-PRL-044, BR-PRL-045 |
| UC-PRL-019, 026 (rev.) | The preview, the NOM and the PROV balanced per branch × cost centre × business line × project | existing | existing | BR-PRL-041 |
| UC-PRL-048 (rev.) | The reviewer reads the checked report; the run's version is the `If-Match` | existing | existing | BR-PRL-062 |

### Rules
- **BR-PRL-044 (rev., V3-C9; provisional, conflict #39 updated).** The productivity incentive is always in the base of the worker's IGSS and the employer's IGSS, INTECAP and IRTRA, with the commission and the extra bonus (L35240).
- **BR-PRL-045 (rev.).** The opt-in adds only the incentive bonus (the Q250) to that base (L35240); `PayrollCalculator.kt` L258 changes accordingly.
- **BR-PRL-041 (rev., V3-C11).** The NOM and the PROV each net to 0 for every branch × cost centre × business line × project (L35373-35377).
  - For that to hold, every line of a guard whose salary is split by project (BR-PRL-031) is split in the same proportions, largest remainder per concept.
  - Region and agency follow from the branch (ADR-0015).
- **BR-PRL-062 (new, V3-C12, C-L6).** Before a run is submitted:
  - each employee it pays has a card saved on the current figures (a `MES` or `Q2` run; an advance has none, L35927-35929);
  - the submitter has generated the operator report on the current figures, and marks it checked at the submission.
  - Card savers and the report's author are makers (BR-PRL-053).
- **BR-PRL-063 (new, C-L5).** The management payment-control report:
  - **Per run and employee:** the net authorised (at submission), the net in lots, the net posted to the bank (per lot, from `payroll_posted_line`) and the difference.
  - **Also:** the held cases, and the lots with their references.
  - **Access:** read with `payroll.payment_control`. V338 L39133 gives it to ADMIN, FIN_GER, CONTADOR and AUDITOR.

### Design
- **Stamps** are SHA-256 over a canonical JSON of the figures. After a recomputation, the run page shows which cards are stale.
- **The proportional split** changes `PayrollRunEntry.build` (`PayrollRunEntry.kt` L135 on) and the computation's line dimensions. A unit test proves every tuple nets, as BR-PRL-041's defect clause asks.
- **New permission `payroll.payment_control`:**
  - granted to `FIN_GER`, `CONTADOR`, `AUDITOR` and `ADMIN` (`020_demo_profiles.sql`);
  - gated by the code, never by a profile name (BR-APR-005).
- **Screens:**
  - on the run page, "Fichas" and "Reporte del operador" (generate, read, check at the submission);
  - "Control de pagos de Gerencia" under `payroll-reports`.
- **New errors:**
  - `PRL_CARDS_UNSAVED` (409, `params.employees`);
  - `PRL_OPERATOR_REPORT_STALE` (409);
  - `PRL_OPERATOR_REPORT_NOT_CHECKED` (422).

### Stages
1. **The IGSS base (UC-PRL-017).**
   - **Tests:** productivity is in the base without the opt-in; the bonus only with it.
2. **The migration, UC-PRL-091..093 and the submission's check.**
3. **The four-dimension split and check.** It is posting: the advisor reviews it, after RUN-1, with the line count measured first (RUN-D3 a, V338:Q16).
4. **UC-PRL-094, then web.**

**Specs:**
- `payroll.runs.spec.ts` (the cards and the report before Enviar);
- `payroll.reports.spec.ts`.

**Seeds and demo:**
- `020_demo_profiles.sql` (`payroll.payment_control`);
- `scripts/demo-data.py` §9a saves the cards and checks the report before sending.

### Touches the serial core and other tracks
- **Posting:** a guard's NOM and PROV lines are split by project. The advisor reviews before the merge.
- **T-UI:** where the report sits in "Reportes e impresión".

### Conflicts
- **#39 (BR-PRL-002, Confirmed) is updated; it is not a new conflict.** Its row gains this text: "V338 (2026-12-19, V338:Q7): the productivity incentive is always in the base, and the opt-in covers only the incentive bonus (ASTRA338 L35240). BR-PRL-044 and BR-PRL-045 revised, provisional."
- BR-PRL-002's text is not edited, and the labour question goes to `pending.md`.

### Reversed answers
- **R-38** (register, 2026-12-13), in part: the opt-in no longer covers the productivity incentive, which is now always in the base (V338:Q7, provisional).

### Taken provisionally
- The stamp's hash.
- Cards only for the month's closing runs.
- The report is checked by its generator, at the submission.
- A guard's every concept is split by project in proportion.
- `payroll.payment_control` is a new permission.

### What the user decides
None.

### V338 parity notes
- **Left out:** V338's profit-centre dimension (L35338). Ours has no such dimension (ADR-0015).
- **Left out:** the report's personnel-annex columns, which are T-PRL-HR's (HR-4).

---

## Menu entries
The ids are T-UI's. The new screens are pages or tabs of existing entries.

| Id | Label | Group | Slice | Permission (`anyOf`) |
|---|---|---|---|---|
| `payroll-approvals` | Autorizaciones (+ held cases) | `payroll` | RUN-1 | `payroll.read` (`payroll.review`, `payroll.approve`) |
| `payroll-batches` | Lotes de pago (lots) | `payroll`, as V338 L14553 (T-UI decides with the Tesorería copy, L14546) | RUN-1 | `payroll.pay` (`payroll.read`) |
| `payroll-reports` | Reportes e impresión (+ the advance ledger, the payment control) | `payroll` | RUN-2, RUN-5 | `payroll.read` (`payroll.payment_control`) |

## Shared closed lists for PRL-0's registration migration
Collected with the other lists' needs into one migration, `V20261219000000__reg_v338_codes`, written whole in `RECONCILE.md`, "The registration migration" (ADR-0017 amendment 23 covers `PAYROLL_HELD_CASE` and the `PAYROLL` withdrawal).
- `journal_entry_document_ck`:
  - `PAYROLL_PAYMENT`: `EG` `MAIN`, or `PL` `MAIN` (a lot's NOM);
  - `PAYROLL_LOT` (new): `PL` `MAIN` (a lot's PROV).
- No change to `ledger.api.PostingPurpose`.
- Approval objects (the three checks and `approval_subject_steps()`): `PAYROLL_HELD_CASE` {1}.
- `approval_round_withdrawn_ck`: `PAYROLL`.
- `system_account_role_ck`: `JUDICIAL_WITHHOLDINGS_PAYABLE`.
- `payroll_run_line_concept_ck` is payroll's own, restated by RUN-2's and RUN-4's migrations: `ANTICIPO_ARRASTRE` (a memo line), `RETENCION_JUDICIAL`, `ANTICIPO_EXTRAORDINARIO`.
- `bank_reference_document_kind_ck`: unchanged (`PAYROLL_PAYMENT` with `TRANSFERENCIA` and `CHEQUE` is already in it).

## Questions for the labour reviewer (added to `pending.md` at the build)
1. **#39:** productivity always in the IGSS, IRTRA and INTECAP base.
2. **#43:** recovering in one run an extraordinary advance, a loan's balance or a carried advance, against art. 99's five periods.
3. **The judicial deduction:** its legal ceiling (arts. 96-97), and its priority over the advance.
4. **The advance's earned ceiling,** and a suspension forcing the advance's omission.

## Ids
- **UC-PRL:** 074..094 taken; 095..099 free. UC-PRL-049 is retired. UC-PRL-036..040 are untouched (HR-5's).
- **BR-PRL:** 051..063 taken; 064..069 free.
- **Open conflicts:** #43 taken; #44..#47 free. #39 is updated.
- **Permissions:** `payroll.payment_control` is new; `payroll.close` is retired.
- **Open conflict #44** (reconciled 2026-12-19): BR-NUM-002 (Confirmed) against BR-PRL-051, the lot number `LOT-YYYY-MM-<Q1|Q2|MES>[-Cnn]` derived from the cut (ASTRA338 L35442), not a `TIPO-YYYY-NNNNNN` counter. Decided by V338:Q6 (V338 wins outside the invariants), provisional; BR-NUM-002 is widened through `add-business-rule` as conflicts #28, #29, #31 did. #45..#47 free.
- **TC numbers of the shared payroll use cases** (UC-PRL-017, 020, 021, 022, 023, 026, 029, 048): the blocks in RECONCILE.md, "TC blocks"; a `-*` above means this slice's block.
- **ADR-0017:** amendment 23 (`PAYROLL_HELD_CASE` {1}, and `PAYROLL` withdrawable for RUN-2's recall).

## Build log (provisional)

One line per call the list did not settle; the orchestrator folds them into the register at merge.

- 2026-12-19, RUN-1 design: a zero lot (every remaining net 0 while a case is open) is `PAGADO` at creation and posts one `PL` of NOM and PROV together on document `PAYROLL_LOT`, with no payment row and no bank line, recorded by its creator; NOM's own document is a payment, which needs a bank and an amount above 0. Consequence: a run with a paid zero lot is refused for a lot's void.
- 2026-12-19, RUN-1 design: UC-PRL-074 shows account numbers masked to their last four digits; the unmasked number stays in `payroll_lot_line` and the bank file.
- 2026-12-19, RUN-1 design: a taken-back mark is a soft remove (`removed_by`/`removed_at`) so the case's history stays; `ask_note`/`asked_by`/`asked_at` are columns of `payroll_held_case` for the manager's question (UC-PRL-079).
- 2026-12-19, RUN-1 design: the makers' HR sources (`MOVEMENT`, `DECLARATION`) are read through T-PRL-HR's `PersonnelControl.makers`; until HR-1/HR-2 merge the seam is a no-op and the bar covers the preparer and the pay-change proposers only.
- 2026-12-19, RUN-1 design: an `ANTICIPO` run also gets lots (transfer only, no cheque); `RETIRAR_ALTA` and `RETIRAR_BAJA` answer `PRL_CASE_OUTCOME_INVALID` until HR-1 exists.
- 2026-12-19, RUN-1 design: UC-PRL-043 (contribution pay) answers the pending runs with `pendingRuns` and the check id `PRL_RUNS_UNPAID`/`PRL_PERIODS_UNPAID`, not an error; the new error `PRL_CONTRIBUTION_RUNS_PENDING` is UC-PRL-030's.
- 2026-12-19, RUN-1 design: TC numbers past RECONCILE's blocks (025: 06..09, 027: 03, 028: 05, 030: 04, 050: 11, UC-PER-003: 27, UC-PER-006: 08) are the next free ones; `TC-PRL-049-90` is kept on the retired UC-PRL-049 for the migration's refusal test.
- 2026-12-19, RUN-1 design: conflict #43 (a carried advance netted first) is RUN-2's and is not written here; #44 (BR-NUM-002 against BR-PRL-051) is written Confirmed-vs-provisional per V338:Q6 and carries the series `LOT` in BR-NUM-002.
- 2026-12-19, RUN-1 migration: the in-flight refusal runs after `NO FORCE ROW LEVEL SECURITY` on the three tables it touches (the owner role would otherwise see no tenant's rows; V20261214510100 does the same) and before every other change; a refusal rolls the file back whole.
- 2026-12-19, RUN-1 migration: `payroll_run.advance_account_id` is added here (RUN-1's backfill of the built advances sets it); RUN-2's migration must not add it again. `payroll_held_case_line.concept` has a length check only, not the run line's concept list, so a track adding a concept does not restate this table.
- 2026-12-19, RUN-1 migration: `payroll_salary` keeps `payroll_salary_file_date_uq` (valid_from unique) for `INGRESO`/`CAMBIO` rows and widens the full key to include `created_at` for `CASO` rows. Needs the user's go (RECONCILE section 9 item 5, money-related, forward-only).
- 2026-12-19, RUN-1 migration: `payroll_payment_live_uq` (one live payment per run) is replaced by one for payments without a lot and one live payment per lot; a legacy payment keeps `lot_id` null.
- 2026-12-19, RUN-1 migration: the held-case plan is one step (`payroll.review` submits, `payroll.approve` approves); the answerer and the run's makers and reviewer (noted as editors) are barred from the release.
- 2026-12-19, RUN-1 migration: `db-reviewer` read part 1 and found the backfill's FORCE/trigger gaps, a missing lot-line case FK, the recipient snapshot's missing replace path and `integer` versions; all fixed (the snapshot may be deleted only while its run is `BORRADOR`). Open for part 2: the `payroll_lot_agrees` proof, one RUN/CASE line per employee across live lots, a payment's lot status in step, `payroll_salary_guard` tying a `CASO` row's case to its employee, and the BR-PRL-020 reader breaking `valid_from` ties by `created_at`.
- 2026-12-19, RUN-1 Kotlin: BR-PRL-020's tie-break is `created_at` (the earlier of two equal dates is the one in force); why: the plan asked for a stable order and the table has no other time.
- 2026-12-19, RUN-1 Kotlin: a lot number that exists in another run of the tenant takes the first free `-Cnn` suffix; why: the number is unique per tenant and two runs can share a half-month.
- 2026-12-19, RUN-1 Kotlin: `PRL_LOT_LATER_EXISTS` counts only later PAGADO lots with an amount above 0; why: a zero lot posts nothing to reverse.
- 2026-12-19, RUN-1 Kotlin: the release of a held case bars its marker and answerer as well as the run's reviewer and makers (stricter than UC-078's first text); why: security review of 2026-12-19 (payment diversion); UC-078, BR-PRL-052 and TC-PRL-078 to be read with it.
- 2026-12-19, RUN-1 Kotlin: a case line's bank details are the submission's snapshot and the release re-verifies them; a transfer employee with a zero balance and no bank details is snapshotted as a cheque; why: nothing is paid and the snapshot must stay complete.
- 2026-12-19, RUN-1 Kotlin: a `CASO` salary row at stage GERENCIA is read by no general salary reader and the guard ties it to its case, date and the salary before it; why: security review gap on the salary keys.
- 2026-12-19, RUN-1 Kotlin: recomputing a run does not clear its makers; the held marks are taken back on a return from EN_REVISION or VALIDADA; why: a maker stays barred whatever the numbers, and a mark is only valid for the round that made it.
- 2026-12-19, RUN-1 Kotlin: the recipients are re-checked at approval (`PRL_RECIPIENT_CHANGED`, 422 with `employees`); why: the snapshot of the submission must still be what the employee's record says when the lot is made.
- 2026-12-19, RUN-1 Kotlin: a new advance gets its lot at approval; a zero-net run with marked cases gets a zero lot; the lot's amount may change POR_PAGAR to POR_PAGAR when a released case joins; why: the plan's one lot per approval needs a home for each of these.
- 2026-12-19, RUN-1 Kotlin: the return and the void of an APROBADA run refuse a live held case (`PRL_CASES_OPEN`); a PAGADO lot refuses the return (`PRL_LOT_STATUS_INVALID`) and the void (`PRL_RUN_PAID`); why: money is out, the payment must be voided first.
- 2026-12-19, RUN-1 Kotlin: the void of a lot's payment refuses while the month's contributions are paid (`PRL_RUN_CONTRIBUTIONS_PAID`), and the approval of a run holding the paid kind's concepts is refused too (TC-PRL-032-03); why: the contribution payment rests on the posted lines.
- 2026-12-19, RUN-1 Kotlin: known edges left open: an approved run whose employees are all held or resolved RETIRAR_ALTA has no path to PAGADA, and a PAGADO zero lot blocks the void of its run; why: not in the plan, flagged for the user.
- 2026-12-19, RUN-1 Kotlin: a run with lots called without `lotId` for the payment, the bank file or the payment's void answers `VALIDATION_FAILED` on `lotId` (REQUIRED); why: the lot is the unit of payment and a default would pick the wrong one.
- 2026-12-19, RUN-1 Kotlin: `PayrollRunService.returnApproved` bars every actor of the run's round, read from the round's own steps (submitter, editors, validator, approver), and then the run's columns (approver, reviewer, preparer, submitter, makers); the period's validator is barred for every status (`PRL_APPROVER_IS_VALIDATOR`); why: security review of 2026-12-19.
- 2026-12-19, RUN-1 migration: an advance run fixes its bank at its first lot payment like any lot (the draft's ANTICIPO clause is removed); a benefit application's netting is cleared when its run is voided or while no lot with an amount is paid; why: the advance flow and the 20h run paid by lots.
- 2026-12-19, RUN-1 Kotlin: the provisions report reads `payroll_posted_line`; the salary books and payroll payment book detail read the lot's number; why: what the books hold is what the reports show.
- 2026-12-19, RUN-1 Kotlin: the period's close check `PRL_PERIODS_UNPAID` clears with the first PAGADO lot of the month's run (TC-PER-003-27); why: the lot, not the month-end, is the payment now.
- 2026-12-19, RUN-1 migration: the snapshot rows, lot lines, case lines and run makers are written once and never updated (`payroll_written_once_guard`), because the insert guards would not see an UPDATE; why: the security review's diversion gap (TC-PRL-022-27).
- 2026-12-19, RUN-1 UC-PRL-078: the marker of a case may not release it (the first design let him); the database guard names the releaser as the round's approver who neither held nor answered it; BR-PRL-052 is untouched and the use case and TC-PRL-078-04 say so.
- 2026-12-19, RUN-1 web: the run page's "Devolver" also shows on an `APROBADA` run with no paid lot (TC-PRL-023-10); why: UC-PRL-023 allows the return from `APROBADA`.
- 2026-12-19, RUN-1 demo load: `scripts/demo-data.py` verifies the bank details of A-0001 and A-0002 as `finanzas@` before September's run is sent (PRL_BANK_NOT_VERIFIED now fires at the submission) and `tesoreria@` pays the first lot of both September runs, which the month's close needs; the guard's cheque and the live act of the first lot's payment move to the November fortnight.
- 2026-12-19, RUN-1 migration (security review): the lot-line deferred proof no longer skips a line for a sibling (it would fail open when a check ran early); every line proves its lot at commit, and the proof is one linear pass over the lot's lines (not a call per line); TC-PRL-026-23 (lines in several statements of one transaction, the last breaking the lot, commit refused).
- 2026-12-19, RUN-1 migration (db-reviewer): the NOM must be dated the run's period end and its bank credits total the lot's amount; zero-lot lines only in the lot's own transaction; a recomputation never sets a bank; a case's answerer is none of its marker, the run's preparer or approver, and its releaser is not the preparer; header and SCHEMA_NOTES name the written-once tables.
- 2026-12-19, RUN-1 migration (coordinator's review, db-reviewer blocker 2): the NOM and the PROV have a database proof no weaker than the run entry's: `payroll_lot_entry_lines` (the one home of the expected lines, which `PayrollLotService.entryGroups` posts from), `payroll_lot_entry_matches` (every line, account, side, amount and dimension, as a multiset in both directions; the account only while the lines were written in the same transaction, since a later void may follow a remap), `payroll_payment_agrees` (the NOM, with the bank's credits) and `payroll_lot_entry_agrees` (the PROV or a zero lot's one entry: exactly one live entry on `PAYROLL_LOT` for a paid lot that has lines for it, none otherwise) with a deferred trigger on `journal_entry`; TC-PRL-026-25..29. `PayrollRunEntry.build` stays for the run-level entries (zero-net run, legacy close).
- 2026-12-19, RUN-1 (review item 5, provisional): a lot paid after its month closed (the first lot, or a complementary `-C01` released after the close) posts both entries as BR-JRN-018 says (document date the period's end, entry on the recording day); the payment's `date` is kept on the payment and on each bank line's description as a human aid, while the treasury reconciliation matches on the entry's date within its window (-45/+5 days, `StatementQueryService`), so a payment dated far from the recording day is matched on the recording day; TC-PRL-026-14. Why: the user's list says a lot paid in a closed month posts on the recording day.
- 2026-12-19, RUN-1 (review item 6): one lock order for a lot's payment, the void of a payment, a case's release and the drop of lots by a return: period, run, held cases, the run's lots in id order (`PayrollLotService.lockLotsOf`), employees in id order, loans and applications, bank account, references, posting; written in the migration's header and the services.
- 2026-12-19, RUN-1 (found by TC-PRL-078-09): a released case joins any open lot of its run, not only the first one while none is paid; the second release after a paid first lot made a second lot to pay and answered 500.
- 2026-12-19, RUN-1 (review items 3, 4): BR-PRL-052 now says the one who marked a case may not release it (it was Draft, so revised in place); the return from `APROBADA` is barred to everyone of the run's round (preparer, submitter, editors, the reviewer `reviewedBy` that holds the round's validation step, the approver) and to `validatedBy`, which on the run is the PERIOD's validator (the person who validated the novelties the run rests on, stamped at preparation), not a step of the round; both are refused (the reviewer with 422 VALIDATOR by segregation, `validatedBy` with `PRL_APPROVER_IS_VALIDATOR`), TC-PRL-023-07, 023-11. The coordinator's 'the run's own validator' reads as the reviewer; the code bars both.
- 2026-12-19, RUN-1 (review item 2): the database's guards over the lots, snapshot, cases and the case salary are one test each, TC-PRL-022-27 and 022-30..47; not done: a test that tells the old lot-line proof (skip for a sibling) from the new with `SET CONSTRAINTS IMMEDIATE`, since immediate checks refuse the first line of any lot, old or new.
- 2026-12-19, RUN-1 migration (db-reviewer re-review): the PROV header proof fails closed (`ok IS NOT TRUE`; a NULL reference passed it), TC-PRL-026-31; the line trigger no longer runs the entry proof (`payroll_lot_agrees(..., false)`), the lot-row and journal triggers do, so a zero lot with many lines is not quadratic in it.
- 2026-12-19, RUN-1 (gate, provisional): `PAYROLL_LOT_TO_PAY` opens with `payroll.pay` alone (it needed `payroll.read` too, and the demo's treasurer holds none, so TC-REP-004-23 could not see its line); the alternative is seeding `payroll.read` for TESORERIA; TC-REP-004-19 and `DashboardGatesApiTest` follow.
- 2026-12-19, RUN-1 (screens, provisional): the run page lists the lots a run stands on and hides the `ANULADO` ones a return dropped (TC-PRL-023-10); the API still lists them, so a spec reads the lot it needs by status; a released case joins the lot still to pay, a complementary lot (`-Cnn`) is for a lot already paid (TC-PRL-078-02), so the specs no longer expect a `-C01` before the first lot is paid; a change of a file's method after the send does not move the lot (the recipients are the send's snapshot), so TC-PRL-026-08 no longer asserts a refusal on the pay dialog.
- 2026-12-19, RUN-1 (HR-3): HR-3 is on main (V20261219046000, 046100; none restates an object of V20261219050000); every reader of `payroll_salary` in the payroll code, HR-3's previous-salary read of a pay change included, skips `kind = 'CASO'`; the shared code registrations (`reg_v338_codes`) carry PAYROLL_FILE_CHANGE and PAYROLL_HELD_CASE together; `backend/CLAUDE.md` "Lock orders", payroll bullet, is stale (it lists the close and the old payment order: the new order is in the header of V20261219050000) and is for the coordinator to edit.
- 2026-12-19, RUN-1 (coordinator review 3): the proofs' "written in this transaction" test is `payroll_xid_is_ours(xmin)` (`pg_xact_status(...) = 'in progress'` on the xmin widened to the nearest 64-bit xid), not `xmin = pg_current_xact_id()`: a row written under a SAVEPOINT carries the subtransaction's xid, and the account comparison was skipped for it (TC-PRL-026-32 failed before, passes now); the zero-lot line guard uses it too; `payroll_lot_entry_matches` is VOLATILE for it. The lot row's and the payment row's own deferred triggers prove a paid lot with no live entry without the journal's trigger (TC-PRL-026-33).
- 2026-12-19, RUN-1 (coordinator review 3): runs paid under the old flow: TC-PRL-029-12 builds a `CERRADA` run with its one PL on `PAYROLL_RUN` and no lot (owner fixture, the old flow's rows; the deferred proofs run at its commit), pays it with no lot, voids that payment and pays it again through the API: all 200/201, the lot-less void of a lot request refused `PRL_RUN_STATUS_INVALID`; TC-PRL-022-32 now proves that the legacy run's entry proof stands. Not done: a test that seeds those rows on a scratch database before 050000 and migrates (the legacy rows are the same as the API fixture builds, and the migration changes none of the legacy clauses: its restatements of `payroll_payment_agrees` and `payroll_payment_guard` differ from the text before only by the lot clauses).
- 2026-12-19, RUN-1 (coordinator calls): `payroll.pay` alone reads a lot (`GET /payroll/lots/{id}`, TC-PRL-074-03). A paid zero lot's PL can never be undone (no return and no void of its run): RUN-2's first task is a void path for it. I6, measured by `PayrollRunVolumeTest` (-PvolumeTests, 600 employees; its transfer reference was fixed, `run.take(8)` repeated across runs of one minute): review, approve and the lot's creation with its 600 lines and every deferred proof 7.6 s; the pay of the lot 0.19 s; the line trigger's share is the quadratic part (db-reviewer's scratch figure 2.2 s at 400 lines, so about 5 s at 600), a candidate to bring to one proof for each lot and transaction in RUN-2; the 500-line cap (`PRL_ENTRY_TOO_LARGE`) is on the entry's lines, which 600 employees do not reach.
- 2026-12-19, RUN-1 (db-reviewer on `payroll_xid_is_ours`, PASS): one remote corner stays: a frozen row more than 2^31 transactions old whose raw xmin lands in the 2^24 window above the current xid and beyond the allocated ones makes `pg_xact_status` raise, which fails closed (about 1 in 256 such rows, after two billion transactions); `age(xmin) >= 0` as a guard refuses own subtransaction xids (age is negative above the top-level xid), so it is not added.
- 2026-12-19, RUN-2 (coordinator call A, provisional, for the wave-end batch): a paid zero lot's PL has no void path. A zero lot exists only beside a held case, which is permanent once sent (`liveOf` counts `RESUELTA`), so its run could neither be returned nor voided whatever happened to the lot; the PL is permanent like any paid lot's and a correction is a `COMPLEMENTARIA` run (BR-PRL-032, UC-PRL-025 E5 say so). Options not taken: B (void inside the run's void, needs BR-PRL-052 changed), C (a zero lot back to `POR_PAGAR` with a bank-less post action).
- 2026-12-19, RUN-2 stage 1 (scoping, provisional): the stage is split in two. 2a (built) is the cut: rules, ceilings, confirmations, the load's seal, the recall, the cut's account and bank, the zero cut; 2b is the settlement's netting, the carried balance, UC-PRL-084 and the book check. The carried balance is planned as a read (advances paid less `ANTICIPO_APLICADO` lines), so the memo concept `ANTICIPO_ARRASTRE` of the list's design is not added unless 2b finds it needed.
- 2026-12-19, RUN-2 stage 1 (hold, provisional): only the Baja hold is built (`files(activeFrom = period.endDate)` leaves out a file ended on or before the 15th). The suspension hold (V338:Q11) needs HR-2's `PersonnelControl.roster`, which still throws `UnsupportedOperationException` on main; it goes in with HR-2.
- 2026-12-19, RUN-2 stage 1 (earned amount, provisional): the earned amount takes the approved documents' absence days only (`documents.approvedDays`), not the guard's attendance absences, which a `MENSUAL_ANTICIPO` file (`SALARIO_FIJO`, an administrator) has not; the labour month is 30 days, floored to the cent. The rounding of the advance is half up (`PayrollMath.mulDiv`), so the old ⌊half salary⌋ becomes 250 001 for a salary of 500 001 (TC-PRL-017-11 updated).
- 2026-12-19, RUN-2 stage 1 (who seals, provisional): any holder of `payroll.prepare` may confirm the load; the database keeps the confirmer as `load_confirmed_by` and the submission needs it to be the submitter, so a different operator's seal does not carry the preparer's submission. A draft whose lines differ from what the cut computes now (a salary or a document moved) refuses the seal with `PRL_ADVANCE_LOAD_UNCONFIRMED` until it is recomputed. A recomputation, a change of the cut and any return clear the seal.
- 2026-12-19, RUN-2 stage 1 (account, provisional): the cut's account is checked as an active posting asset account under 11204 with only the roles `PAYROLL_ADVANCES` or `ADVANCES` (code prefix check, not the 1120401 parent); the EG debits the run's own `advance_account_id` and the legacy role only for a run approved before RUN-2. Tests now create the cut's account in the default chart (`112040102`).
- 2026-12-19, RUN-2 stage 1 (ADR-0017): a `PAYROLL` round is withdrawable by its submitter since this stage (`JdbcApprovals.WITHDRAWABLE`; the database admits it with the recall's revision, `approval_round_withdrawn_check`); the ADR text is amended with RUN-1's amendment 23 at the wave's end.
- 2026-12-19, RUN-2 stage 1 (one-cent excess, provisional; prototype-scout on V338 L34975-35006, L35700-35706): V338 rounds the advance half up (`Math.round`) and floors the earned amount to the 15th, and flags an excess with a strict `>` and no tolerance, so a salary of an odd number of cents (500 001) at the default 50 % is a one-cent excess that needs the confirmation. BBA does the same (BR-PRL-054); the demo's salaries are even. Also: V338 starts with no general rate (the 5 000 is set when the cut's bank is saved); BBA keeps the list's default 5 000.
- 2026-12-19, RUN-2 stage 1 (ceiling at the preparation, advisor): the preparation and a recomputation keep a draft whose default advance is above a file's ceiling (long approved absences) so that a rule can mend it; the seal, the submission and the approval refuse it (TC-PRL-081-09).
- 2026-12-19, RUN-2 stage 1 (db-reviewer): the rules cannot change while the load is sealed (the service updates the run first, clearing the seal); the seal changes no figure; a revision is tied to the round it withdrew (`round_id`, one per round). The run's lock is taken before the round's everywhere (recall, approve), the reverse of the engine's own order is never used.
- 2026-12-19, RUN-2 stage 2 (provisional): the settlement nets min(the month's advance plus the balance carried, the file's earned amount to the month's end, the pay available after IGSS, ISR, loan and fee); the rest is carried, so an advance above the month's pay no longer ends in `PRL_NET_NEGATIVE` (TC-PRL-017-14 revised). Not built: the loan or fee override clause (L35258), which is RUN-4's. No memo concept `ANTICIPO_ARRASTRE`: the balance is `payroll_advance_carried`, a read. The carried part is credited, at the settlement, to the account of the month's advance (not of the older one), so per-account figures are the posted lines.
- 2026-12-19, RUN-2 stage 2 (reconciliation, provisional): UC-PRL-084's account figures and the book check read only the runs' own documents through `payroll_posted_line` and `Postings.lines`; T-TRE's extraordinary advances (`ANTICIPO_EXTRAORDINARIO`, RUN-4) are not read, so when T-TRE and RUN-4 land the check must add their lines per account (BR-PRL-056). The check refuses a settlement's payment, not its approval. The advance's void also waits for a later month's settlement that nets part of it.
- 2026-12-19, RUN-2 stage 2 (db-reviewer second pass, PASS): the void of an advance's payment is refused by the service while any live settlement of a later month nets a line of one of its employees (`liveSettlementOf`), but the database does not re-prove the settlements' totals at the advance's `PAGADA` to `APROBADA` move; a write as the application role outside the service could void such an advance. Left for the wave's review (a guard clause on that move).
- 2026-12-19, RUN-2 stage 2 (security review): the book check (BR-PRL-056) runs at every posting of a settlement: the lot payment, `closeZeroNet` and `postZeroLot` (approval and a held case's release). Not needed: the advance's own EG, `postProvision`, the legacy payment of a closed run, the contributions and the benefit applications, none credits the advances' account.
- 2026-12-19, RUN-2 stage 2 (advisor): the book check's entries are the paid payments, the entry of a closed zero-net or legacy run and a zero lot's PL, so a month with no advance that nets a carry, a zero-net settlement and a zero lot reconcile (TC-PRL-084-06..08); the settlement is checked only when it has an `ANTICIPO_APLICADO` line. The ledger screen is the kind `ADVANCES` of the payroll reports page (no menu entry). Not built: a database re-proof of the settlements when an advance's payment is voided (service guard only).
- 2026-12-19, RUN-2 review (coordinator): the preparer's account and bank pickers are served by UC-PRL-085 (`GET /api/v1/payroll/advance-options`, `payroll.prepare`; active posting accounts under 11204 with no foreign role, active GTQ banks with the number masked); `account.read` and `bank.read` are not granted to RRHH. The cut's response names the saved bank. The database also refuses the void of an advance's payment while a later month's settlement nets part of it (TC-PRL-029-13).
- 2026-12-19, RUN-2 review (db-reviewer, race): a settlement holds `FOR SHARE`, in id order and before it reads the balance, every `PAGADA` advance of an earlier month behind a carried balance of its files (`PayrollRunComputation.carriedIn`), as it already holds the month's own advance, so the void of one waits for the settlement or the settlement reads it unpaid. Postgres detects the one deadlock cycle this order can make (the same as the month's advance's).
- 2026-12-20, RUN-2 advisor review: the race of a void and a settlement's preparation is held by a lock in both orders (TC-PRL-029-14), the guard of the later months passes where no live settlement nets the advance (TC-PRL-029-15), the migration is proved on rows of `V20261219060600` (TC-PRL-029-16), a shared `ADVANCES` account does not disturb the book check (TC-PRL-084-09: it reads payroll's own entries, so no restriction of cuts to `PAYROLL_ADVANCES` accounts), a recall clears the validation and the resubmitted round records its editors (TC-PRL-083-04). `carriedIn` is reached only from `create`, `recompute` and a held case's answer or release, every one a read-write transaction. Register row V338:Q6-D1; backlog B-040, B-041.
- 2026-12-20, RUN-3 numbering: the list's UC-PRL-085 collided with RUN-2's advance-options use case, so the entry's save is UC-PRL-095 (PUT), the list UC-PRL-086 (GET) and the discard UC-PRL-087 (POST); UC-PRL-088..094 stay free for RUN-4 and RUN-5, HR-2 holds 124-126.
- 2026-12-20, RUN-3 (list slip): the list's row for UC-PRL-051 names `BONO_EXTRA` among the concepts refused when the file's flag is off, but the contract has no flag for it (BR-PRL-070 holds `overtime_allowed` and `productivity_allowed` only): only `INCENTIVO_PRODUCTIVIDAD` is refused (UC-PRL-051 E10); `BONO_EXTRA` is always allowed.
- 2026-12-20, RUN-3 error codes: the list names `PRL_RUN_ENTRIES_CHANGED` and `PRL_CONCEPT_NOT_ALLOWED`; two more were needed and are registered with them: `PRL_MONTHLY_ENTRY_FROZEN` (409: the run left its draft) and `PRL_MONTHLY_ENTRY_PERIOD_INVALID` (422: a guard's file, a `Q1` period or a frequency the period does not close).
- 2026-12-20, RUN-3 provisional (V338:Q7 labour; coordinator, 2026-12-20): `overtime_allowed` binds only a `SALARIO_FIJO` file's monthly-entry overtime; a guard's (`TURNOS`) attendance-derived overtime (hours past 12) is paid whatever the flag says (TC-PRL-017-47). `productivity_allowed` binds every file. The question for the labour reviewer is in `docs/decisions/pending.md` ("BR-PRL-057: the monthly entry and the permissions of a guard").
- 2026-12-20, RUN-3 (advisor): a run is stale against an entry by `saved_at > computed_at`, not `updated_at`: only a save or a discard moves `saved_at` (the database proves it), so the run's own freeze, integration and thaw never trip it; a save and a discard hold the period `FOR SHARE` and read the clock after it, so a preparation holding it `FOR NO KEY UPDATE` is ordered with them (TC-PRL-095-07). The void thaws the entries (UC-PRL-025).
- 2026-12-20, RUN-3 choices: a `HORAS_EXTRA` novelty already recorded for a fixed-salary file is no longer read by a run (the API refuses a new one); the mid-month hire's proration (TC-PRL-017-48) needed no code, the run already paid the days in service; `PayrollCalculator` is unchanged (the entry only feeds `extraHours`, `extraBonus` and `productivity`); a saver of an entry is a maker of the run that freezes it (`payroll_run_maker.source = 'MONTHLY_ENTRY'`), and whoever discards one is not (the discarded row is no longer in the run); the discard needs the run to be a draft and nothing of the file's fit (TC-PRL-087-04); demo file A-0002 is seeded with both permissions off.
- 2026-12-20, RUN-4 notes (coordinator, from the T-TRE review; T-TRE's salary advances merge soon with migration 060800 and the `SalaryAdvanceWindow` api): a DESCONTAR recovery credits ADVANCES inside a run's entry, so it gets its own concept, never `ANTICIPO_APLICADO`, and is subtracted per account from the figure RUN-2's book check compares, or the first recovering run trips `PRL_ADVANCE_UNRECONCILED` (test it); the run is held before `decide`, and only what `open` returned is passed; `release` is called on discard, recall and void; `salary_advance_decision_guard` is restated so it rechecks the run's `BORRADOR` on every change, not only on insert. A salary advance still open at a Baja: the finiquito should net it (check with HR-5's netting; log here if it does not).
- 2026-12-20, RUN-3 migration stamp: `V20261219060800` was taken by T-TRE's salary advances, `060900` by the roster fingerprint and `061000` by the association's collections, so the monthly entries' migration is `V20261219061100`; re-stamp above main's latest at the final rebase.

- 2026-12-20, RUN-4 use cases and rules written (docs only, not built): UC-PRL-088 (deductions and the advances' decisions), 089 (ISR entry), 090 (open salary advances); BR-PRL-058..061; revisions of BR-PRL-026, 028, 031, 046, 056 and BR-COA-007; four error codes (`PRL_ISR_ENTRY_MISSING`, `PRL_LOAN_OVERRIDE_INVALID`, `PRL_SALARY_ADVANCE_REFUSED`, `PRL_SALARY_ADVANCE_UNDECIDED`) named in the use cases but NOT in `ERROR_CODES.md` or the web's `es.json` until stage 1 builds them (`ErrorCodeRegistryTest` and the translations check require every registry code in the enum and the web; found by the post-HR-2 gate, as T-TRE did); the glossary terms; the revision notes on UC-PRL-017, 020, 021, 022, 024, 025, 026, 028, 029, 033, 035, 044, 055. The list's rows for UC-PRL-021/022 refused `PRL_DEDUCTION_CHANGED` for a changed deduction: kept. Choices the list did not settle: the `PUT /deductions` sends the employee's advances in the same body and the run's `If-Match` guards it; a row with nothing set is not stored (A1); `AUTOMATICO` removes the ISR entry; the run's lock is `FOR NO KEY UPDATE`, taken before `decide`. Open for the build: whether HR-5's finiquito nets a salary advance still open at a Baja and a roster-excluded file's advance (BR-PRL-059 says it must; check and log when HR-2 and HR-5 are on main); the `salary_advance_decision_guard` restatement (every change of a decision, not only the insert) is part of RUN-4's migration; TC-PRL-088-08 is the book-check test.
- 2026-12-20, RUN-3 migration restamped again (coordinator): ASOC S5 merged with `061000`, HR-2 takes `061100` and `061200`, so the monthly entries' migration is `V20261219061300` (T-TRE takes `061400`); no code or test names the stamp. At the rebase: `describe.ts` conflicts resolve as the union of both action lists, and new response classes need unique simple names (`OpenApiSchemaNamesTest`).
- 2026-12-20, RUN-3 migration restamped once more (coordinator): T-TRE lands with `061400`, so the monthly entries' migration is `V20261219061500` (HR-4 takes `061600`). The rebase onto HR-2b/2c (main c7800a16) moved my TC ids again: UC-PRL-017-46..48, 021-24..26 (020-07 and 022-70..71 stay).
- 2026-12-20, RUN-4 built (builder, provisional; stages 1 and 2, backend): one migration `V20261219062100__prl_run_deductions` for both stages (still unmerged). Choices the plan did not settle: (1) the TASA fee base is the month's salary prorated by days in service, less THIS run's absences (a Q2 run does not subtract Q1's); (2) a deduction row is never deleted, a reset leaves a tombstone of defaults, and a save that changes nothing writes nothing; (3) a recomputation refuses a loan override above the balance (`PRL_LOAN_OVERRIDE_INVALID`, `params.employees`); (4) the judicial legal limits are not applied (provisional); (5) a recall of a submitted run to its draft keeps the salary advance decisions (the draft's set, replaced whole by the next save), so it does not call `release`, which UC-PRL-025 first said; (6) payroll also calls `settle` for a zero-net lot and a zero-net `CERRADA` run, and `unsettle` at the void of a `CERRADA` run; (7) `salary_advance_decision_guard` (T-TRE) is restated: a DESCONTAR decision is released only while the run is a draft, discarded or voided, a DIFERIR any time; (8) the pseudo-role `SALARY_ADVANCES` labels the NOM credit to the advance's stored account; (9) the reconciliation of the run's advance adds back the credits of `ANTICIPO_EXTRAORDINARIO` per entry and account. Open for the orchestrator: the maker status of whoever saves a deduction or an ISR entry (BR-PRL-053), HR-5's finiquito netting an open salary advance, an advance of an employee the roster leaves out or a Baja, the loan report's override (UC-055) and the payslip (UC-033), and held-case lines carrying an advance (coded, untested). Stage 3 (the web) is not built.
- 2026-12-20, RUN-4 stage 2 review round (builder): (10) whoever saves a deduction, an override, a decision on a salary advance (source `DEDUCTION`) or the operator's ISR (source `ISR`) is recorded in `payroll_run_maker` at the save and read into the run's makers at the submission, so the saver can neither approve nor release a held case (this closes the open question of BR-PRL-053 above); (11) `payroll_run_totals_agree` proves both ways that each ANTICIPO_EXTRAORDINARIO line has a live DESCONTAR decision of the run and, past the draft, each such decision has its line; `payroll_lot_agrees` proves the same for the lot's lines, case lines included (the db-reviewer found the accountant's case lines were not proven); (12) a recomputation decides again, without them, for an employee the run no longer pays (`RunDeductionChecks.pruneDecisions`; a refusal of the seam is `PRL_SALARY_ADVANCE_REFUSED`); (13) a return of a submitted run to its draft keeps the decisions (UC-PRL-025 states it); (14) the held-case copy of the run lines (`runLinesOf`) carries the advance's three columns; (15) a run with an open case is neither voided nor returned (`PRL_CASES_OPEN`, RUN-1, kept): its decisions stay claimed until the case is released, and the release of a `RETIRAR_ALTA` case frees the employee's decision in the same transaction (orchestrator's decision 2026-12-20, provisional: the new seam method `SalaryAdvances.releaseEmployees`, implemented in `JdbcSalaryAdvances`; the decision guard and `payroll_run_totals_agree` allow exactly that transition, TC-PRL-088-15); (15b) db-reviewer round 3: the deferred trigger `payroll_held_case_withdrawn_tg` (a case RESUELTA as RETIRAR_ALTA leaves no live DESCONTAR decision of its run on the employee's advances); (15c) db-reviewer on the final stamp (blocker B1, W1, W2): `payroll_lot_agrees` proves each live DESCONTAR decision of a lot employee has exactly one line in the lot, a case holds one line per advance (unique index), the RETIRAR_ALTA skip of the run proof applies only with no live decision of that advance, and a discarded or voided run holds no live decision; the zero-net run's entry and `payroll_posted_line`'s run branch cannot pick up a withdrawn employee's line (a run with a held case never takes the zero-net path, `held.isEmpty()`, and has no run entry); SUELDO_ANTERIOR and RETIRAR_BAJA with an advance line are tested (TC-PRL-088-20, 088-21); the run's reconciliation (`PayrollAdvanceLedger.requireReconciled`) is called at the approval, at a closed run's close and at each lot's payment, the reader TC-PRL-088-08 exercises; (16) tests by figure in `RunSalaryAdvanceApiTest` (TC-PRL-088-08..19); the "next month" book check is the ledger read for month + 1, not a second run, and the outcomes `SUELDO_ANTERIOR` and `RETIRAR_BAJA` with an advance line are untested (the lines are carried by `runLinesOf` and recomputed by `ordinary`).
- 2026-12-20, RUN-4 stage 2 db-reviewer round 2 (builder): the lot proof skips a dropped (`ANULADO`) lot, which a voided run keeps with no decision (TC-PRL-088-19 voids an approved run before payment and after its payment is voided), and both proofs tie the line's labour file to the advance's employee (an accountant's case line could not deduct another employee's advance).
- 2026-12-21, RUN-4 stage 3 (builder, web): the "Descuentos del mes" card of the settlement's page (`run-deductions.ts`, `deduction-dialog.ts`, `isr-dialog.ts`, `deduction-rules.ts`), after the month's entries: per employee the judicial, loan, fee and ISR the run's lines hold and the standing of the salary advances (UC-PRL-090 read), "Descuentos" and "ISR del mes" on a draft for `payroll.prepare`. Choices the plan left open: (1) a save replaces the employee's whole row, so the panel reads what the run stores (UC-PRL-127, `GET /payroll/runs/{id}/deductions`, `payroll.read`, added at the coordinator's request after the stage 3 review: without it a reload would send defaults over a stored override) and both dialogs start from it; (2) the "tab" of UC-PRL-090 is a card like the entries, not a `bba-tabs` page split; (3) the dialog's advance part sends the decisions made (none yet is omitted) and nothing when the employee has no open advance (the run's decisions stay); an advance another run claims is shown, not decidable; (4) the ISR dialog defaults to `OPERADOR` (the dialog exists to type an amount) with `AUTOMATICO` as the way back to the rule. Tests: `deduction-rules.spec.ts` (unit), TC-PRL-088-12 and TC-PRL-089-07 in `web/e2e/payroll.runs.spec.ts` (green); the advance decisions on screen have no e2e (T-TRE's advance cannot be undone in a spec; the backend tests of RUN-4 cover them).
- 2026-12-21, RUN-4 stage 3 (builder): TC-PRL-089-07 types the ISR on an ordinary file, not an `OPERADOR` one: a file a spec opens stays active (BR-PRL-019), and an `OPERADOR` file with no entry made the later specs' settlements fail with `PRL_ISR_ENTRY_MISSING` (the full gate caught it in TC-PRL-023-05 and TC-PRL-021-05); the missing-entry refusal is TC-PRL-089-03 (api). UC-PRL-127 added (the read), TC-PRL-127-01..04.
- 2026-12-21, RUN-5 IGSS base (builder; V3-C9, conflict #39 updated, provisional): `PayrollCalculator.ordinary` takes the productivity incentive into the base of the worker's IGSS and the employer's IGSS, INTECAP and IRTRA with no opt-in, and the opt-in adds the incentive bonus only; `isrOf`'s projected IGSS follows the same base. No migration (the proofs read the stored lines, not the base). Tests by figure: `PayrollCalculatorTest` TC-PRL-017-49, 017-50 and `PayrollConceptsRunApiTest` TC-PRL-017-49 (the base on four files, the employer's contributions, the NOM credits). Web: the opt-in's label and hint say it covers the incentive bonus only. Choices the plan left open: (1) the provisions and the ISR income are untouched (BR-PRL-029, BR-PRL-028); (2) the ISR's IGSS deduction counts the productivity incentive now, so the rule's ISR falls for a file paid one; (3) the IGSS report (UC-PRL-034, `PayrollReportService.igss`) sums its `base` from `SALARIO`, `AUSENCIA`, `RELEVO_ORDINARIO`, `HORAS_EXTRA`, `HORAS_DOBLES` and `VACACION` only, so it already left out the commission and the extra bonus (BR-PRL-044) and now the productivity incentive: left alone, it belongs to the read-only reports (RUN-5r). **Superseded by the entry below.**
- 2026-12-21, RUN-5 review (builder; the coordinator's two points): (1) UC-PRL-034's `base` now comes from the calculator's own list (`PayrollCalculator.CONTRIBUTION_CONCEPTS`, used by `ordinary` and by the report's SQL) plus `PayrollCalculator.contributionBase` (the incentive bonus only on an opt-in); no migration: the opt-in is read from `payroll_pay_concept` (`COTIZACION_INCENTIVO`, the last row with `valid_from` up to the month's end, the same read as the run's), the bonus from the closing run's `BONIFICACION` lines (a `Q1` run's bonus never joins the base, as in the run). Test: TC-PRL-017-49 (api) reads the four files back with bases 5,000.00, 6,800.00, 7,000.00 and 7,250.00, each times 4.83 % equal to its `IGSS_LABORAL`. (2) V338 wins on the ISR (ASTRA338 L35242, L35247; the scout): the productivity incentive is ISR income, BR-PRL-028 revised (Draft), `isrOf` adds it to the monthly income and the projected IGSS no longer adds it twice; TC-PRL-017-50 asserts the amounts (Q2,014.79 plain, Q2,109.96 with Q2,000.00 of productivity, Q2,014.19 with the opt-in). The Q250 stays out of the income (R-42): conflict #62 (new row, the accountant, a-72) records that V338 taxes both, and that V338's projection may count the current month twice (L35247): noted, not fixed. The number 62 is the next free on this branch: renumber on merge if another track took it.

- 2026-12-20, RUN-5 read-only half, docs only (UC-PRL-091..094, BR-PRL-062 and 063, `payroll.payment_control`, `PRL_CARDS_UNSAVED`, `PRL_OPERATOR_REPORT_STALE`, `PRL_OPERATOR_REPORT_NOT_CHECKED`; migration slug `prl_operator_report`, stamp `V20261219062200`): V3-C11 is a **non-blocking readout**: UC-PRL-019 and the operator report show the NOM and the PROV net per branch x cost centre x business line x project and flag a tuple that does not net; nothing is split and nothing refused, BR-PRL-041 stays per pair, and the split and the four-dimension refusal stay RUN-5 stage 3 (posting, the RUN builder). Why: the coordinator's scope decision; the readout also shows today's debit-only project tuples of a split guard as unbalanced, which is the point of it. Added a `document` (`NOM`/`PROV`, decided by the line's role and side: PROV is the debit of the four `PAYROLL_*` provision expense roles and the credit of the four `PROVISION_*` roles; a debit to a `PROVISION_*` role is a payment and stays NOM) to each row and kept the wire's `costCenterId`.
- 2026-12-20, RUN-5 read-only half: the **submission's gate** (UC-PRL-021 rev.: `{operatorReportId, checked: true}`, the three codes, the card savers and the report's generator recorded as makers) is described but **built last, after RUN-4 lands**, because it sits after RUN-4's checks; its cases are hosted under TC-PRL-091-11..14, TC-PRL-092-09..12, TC-PRL-093-03 and 093-05, tagged "(gate)", with parts of TC-PRL-091-13, 019-31, 092-14 and 093-08 (no new TC on the built UC-PRL-021 and UC-PRL-048, which `contract-check` would ask to be traced). **Nobody marks UC-PRL-091..093 "Implemented" before the gate is built: `contract-check` would then demand tests for these cases.** TC-PRL-019-30..34 is my choice of block (RECONCILE gives RUN-5 none on UC-PRL-019).
- 2026-12-20, RUN-5 read-only half: the **stamps hash only what is on main**: a card's stamp covers the employee's run lines and live monthly entry; the report's stamp covers the run's lines, the roster's exclusions and the annex fingerprint (UC-PRL-126). RUN-4's deductions, ISR rows and advances join both when it merges (new `D|`, `I|`, `S|` lines; the version tags stay). The cards' stamps are not in the report's.
- 2026-12-20, RUN-5 read-only half: **cards only for an `ORDINARIA` run of a `Q2` or `MES` period**; the **report for an `ORDINARIA` run and an `ANTICIPO`** (the kinds that freeze the annex, as V338's report covers both cuts); a run of another kind, a `Q1` run's card and an employee with no line answer `RESOURCE_NOT_FOUND`, because the plan allows three new codes only and none names a run kind.
- 2026-12-20, RUN-5 read-only half: a **card save does not move the run's version** (the `If-Match` proves the preparer read the current computation; a recomputation moves it) and is refused on a run stale against a monthly entry (`PRL_RUN_ENTRIES_CHANGED`); a card replaced by another saver keeps only the latest saver, so only the latest saver of each card is a maker (the earlier one is in the audit events only), as V338 overwrites the card and reads its authors from what is stored (L35326, L35306). The submitter need only hold `payroll.prepare`, so when it is not the run's preparer the `OPERATOR_REPORT` maker newly bars it from payroll's own steps (return of an `APROBADA` run, held cases, paying a lot); for the advisor's review before the gate merges.
- 2026-12-20, RUN-5 read-only half: the report keeps **no copy of the figures** (no body column, as the plan's columns): UC-PRL-093 rebuilds them from the run; `current` is only for a draft (null after), and the exclusions after the draft are the frozen annex's `outOfPay` records (`excludedSource` `ANNEX`), which may not list every roster exclusion. If the reviewer needs the exact list, a column `excluded` on the report is the fix (the builder decides with the migration).
- 2026-12-20, RUN-5 read-only half: a report revision is new when the author, the stamp or the checked state differs (a checked report is never reused after a return or a recall); the report's generator must be the submitter (V338 L35305); `payroll.payment_control` is not implied by `payroll.read`; the payment-control `state` has eight values (V338's status line plus `VOIDED`) and `DIFFERENCE` skips an employee with an open held case; `posted` is the net of the employee's `payroll_posted_line` rows per lot.
- 2026-12-20, RUN-5 read-only half: no line in `docs/status.md` (HR-4's docs commit added none; the line comes with the backend stage); the registry rows of the three codes and of the permission land with the docs, so the `app` registry tests stay red until the builder adds the enum constants and the permission constant (RUN-4's designed codes are not registered for the same reason).
- 2026-12-20, RUN-5r backend: the makers are read at the submission by `PayrollLotService.recordMakers` through `OperatorMakers`: the saver of every card of an employee the run pays, current or stale (stricter than BR-PRL-062's "current card": it bars more people and needs no stamp), and the generator of the run's latest report, since the gate that names the report is not built; why: segregation of duties fails closed.
- 2026-12-20, RUN-5r backend: a card's stamp numbers the employee's lines by position (1, 2, ...), not by the run's `line_no`, and its entry line is `E|<entryId>|<savedAt>` (microseconds since the epoch), not the entry's `version`; why: `line_no` is run-wide, so one employee's change made every later card stale, and the version also moves with the freeze, the integration and the thaw; UC-PRL-091's text changed to say so. A card's `current` in the report is `null` once the run has left its draft.
- 2026-12-20, RUN-5r backend: the report's checks run in the order status, version, kind, personnel control, entries, advance load, cards (the use case's); the roster gate is repeated in `OperatorReportService` rather than widening `PayrollRunService.requireRoster`, which another stage was editing; why: no shared-file conflict, three lines.
- 2026-12-20, RUN-5r backend: `refuse_delete` and `refuse_truncate` raise a plain exception, not `check_violation`, so TC-PRL-091-15 and TC-PRL-092-13 prove a delete by its refusal, not by the code (the db-reviewer's finding).
- 2026-12-20, RUN-5r backend: the report's `dimensionBalance` and `dimensionBalanced` are the run's own rows (`PayrollRunService.dimensionReadout`, entry lines built with a null account since only the dimensions count); the run's `employees[].card` (`{savedBy, savedByName, savedAt, current}`) and `operatorReport` (`{id, number, revision, generatedBy/Name/At, checkedBy/Name/At, current}`) come from `OperatorRunReads`, a component apart so `PayrollRunService` reads the stores without depending on the services that depend on it; `current` is computed for a draft run only. A report for an `ANTICIPO` shows on its run's `operatorReport` too.
- 2026-12-20, RUN-5r backend (UC-PRL-094): `authorised` is the recipients' snapshot only once the run is approved (`APROBADA`, `CERRADA`, `PAGADA`, `ANULADA`) and 0 before, on the rows of the snapshot (a draft has none: `employees` empty), so a submitted run shows its employees with 0 as TC-PRL-094-02 says; a run with no snapshot at all (older than RUN-1) is authorised for its own lines' net, so a legacy paid run shows `PAID`; a `DESCARTADA` run reads as `PENDING_AUTHORISATION`. `employees[].employeeId` and `heldCases[].employeeId` are the labour file's id, as in the lots.
- 2026-12-20, RUN-5r backend (UC-PRL-094): `DIFFERENCE` skips an employee whose case is not released, as the use case says; a released case whose `finalNet` differs from the authorised net (`SUELDO_ANTERIOR`, the `RETIRAR_*` outcomes) therefore shows `DIFFERENCE`, which is V338's literal `mismatch`; a case that is released is listed with its outcome and `finalNet`. With no lot and a legacy run the state is `PAID` when the books hold every authorised net, else `PENDING_LOT`; with no paid lot the state is `PENDING_PAYMENT` even when a case is open; an advance's posted lines carry no lot, so they count for the employee's one paid lot.
- 2026-12-20, RUN-5r backend (UC-PRL-094): `people.preparedBy.at` is the run's creation time (the run keeps no submission time), `reviewedBy` and `approvedBy` carry the run's own times, and `payers` lists every live payment of the run with its lot's number (null for a legacy payment). The report is served by the `prl.control` package (`PaymentControlController`, `PaymentControlReport`, the pure `PaymentControlFigures`); its tests of the seeded profiles use their permission sets (the seeds' SQL is not read by the backend's tests, ADR-0013), so `020_demo_profiles.sql`'s four rows are proved by the registry and reading only.
- 2026-12-20, RUN-5r backend (UC-PRL-019): the readout `dimensionBalance` is `prl.control.EntryDimensionBalance`, a pure function over the `entryPreview` lines (branch, cost centre, business line, project all travel on the preview line), built for `ORDINARIA` and `COMPLEMENTARIA` runs only (an `ANTICIPO` and a benefit run answer `[]` and `true`); `document` is `PROV` for the debit of the four `PAYROLL_*` provision roles and the credit of the four `PROVISION_*` roles, `NOM` for every other line; rows sort NOM first, then branch, cost centre, business line, project, a missing id last. No posting code changed. TC-PRL-019-32's advance half has no API test (an advance draft needs the RUN-2 cut); the unit tests prove the pure function and the benefit run proves the kind rule.
- 2026-12-20, RUN-5r web: the "Fichas" panel (UC-PRL-091) and the "Reporte del operador" panel (UC-PRL-092, UC-PRL-093) are not built; why: the run's `GET` carries neither `employees[].card` nor `operatorReport` (UC-PRL-019 promises both, the OpenAPI snapshot has neither), so after a reload the page cannot know a card's state or find the run's latest report id, and no other read lists cards. The backend must add the two members (UC-PRL-019, TC-PRL-019-33) before the panels are built; TC-PRL-091-16, TC-PRL-092-14 and TC-PRL-093-08 wait for them. The e2e helper `e2e/support/operator.ts` (save every card, generate the report over the API) is written for the gate.
- 2026-12-20, RUN-5r web: the four-dimension readout (`bba-dimension-readout`) is on the run page under the entry preview, fed by `PayrollRunResponse.dimensionBalance`; the report's own block waits for the report to carry the rows (the backend's note above). A tuple that does not net is a warning tag "No cuadra" and a banner saying it does not block; names are the active values the user may read, a dash otherwise.
- 2026-12-20, RUN-5r web: payment control (UC-PRL-094) is the kind `PAYMENT_CONTROL` of "Reportes de nómina": offered only with `payroll.payment_control`, every other kind with `payroll.read`; the route and the menu entry open for either code (`anyOf`). The run picker reads `GET /payroll/runs` (`payroll.read`), so a holder of the new code alone sees the picker's error state (only a custom profile; the four seeded ones hold both); `?planilla=<id>` opens a run without the picker. The profiles' deliberate gift of the code alone is the user's to settle.
- 2026-12-20, RUN-5r web: payment control's employee mark is the web's reading of the row (held case, lot net not the authorised one, reconciled, or still to pay), not a field of the API; TC-PRL-094-10 is split in two e2e cases in `payroll.cases.spec.ts` (open case, then a paid lot, which the spec voids again in `finally`) and one on the permission in `payroll.reports.spec.ts`.
- 2026-12-20, RUN-5r web (second pass, after the backend gave the run `employees[].card` and `operatorReport`): the "Fichas" and the report panels are built. The cards are shown for an ordinary run of a `Q2` or `MES` period (`showsEntries`' rule); a card with `current` null (the run left its draft) is a third state "Guardada", never "Desactualizada". The report panel sits after the run's body (outside `.run-body`) so "Imprimir reporte" can print it alone: the page marks the body and the annex `no-print` for the print and puts them back; the panel is `no-print` otherwise. The report's own button is disabled with a hint while a card of the run is unsaved or stale (the server would refuse with `PRL_CARDS_UNSAVED` all the same). The e2e month is the entries' (2026-10), in the same file, run after it.
- 2026-12-21, RUN-5 gate (UC-PRL-021 E15..E17, backend): the report is required of every `ORDINARIA` run (a `Q1` one too, no cards) and of an `ANTICIPO` (UC-PRL-021 and TC-PRL-091-13 say so; the coordinator's later note that an advance needs none was not followed: the UC text wins); a benefit run and a complementary run send no body and are not gated. The gate stands after the pending-changes check (E5) and before the round opens; `payroll_operator_report.checked_by/at` are set after the status update (the table's guard wants the run past its draft) and before the annex's freeze.
- 2026-12-21, RUN-5 gate: E17's precedence (the UC lists the three reasons without an order): no body at all is `NO_REPORT`; a body whose `checked` is not `true` (false, missing) is `NOT_CONFIRMED` even with no report named (TC-PRL-092-10 asks `{checked: false}` to be `NOT_CONFIRMED`); then a body with no report is `NO_REPORT`; then another author is `OTHER_AUTHOR`. A report of another run, one that does not exist and one that is not the latest are all `SUPERSEDED` (no 404, nothing about another company leaks); the order inside E16 is `SUPERSEDED`, `ALREADY_CHECKED`, `CHANGED`.
- 2026-12-21, RUN-5 gate (BR-PRL-053, merge condition): a card's saver is a maker from the save (`payroll_run_maker` source `CARD`, inserted by `OperatorCardService.save` while the run is a draft, never removed), so a replaced saver stays one; BR-PRL-053's text ("the earlier one is not a maker") is changed to say so and flagged to the orchestrator. The report's generator is recorded at the submission (`OperatorMakers`, the latest report), the earlier submitters stay makers from their own submissions.
- 2026-12-21, RUN-5 stamps with RUN-4: `D|<file>|<judicial>|<court order>|<loan>|<loan ref>|<fee mode>|<fee>|<fee ref>|<saved_at micros>` from `payroll_run_deduction`, `I|<file>|<mode>|<amount>|<ref>|<saved_at micros>` from `payroll_run_isr_entry` (`saved_at` in both: a save that changes back to the defaults still moves the stamp, as `RunDeductionChecks`' own test does; `estimated` is out, a recomputation moves the lines anyway), `S|<file>|<advance>|<decision>|<amount>|<reason>` for each decision the `SalaryAdvances` seam holds now (by advance id; none when no implementation is wired). Only for an `ORDINARIA` run of a `Q2` or `MES` period, as `RunDeductionChecks.settlement`. In a card they sit before `E`; in the report they follow the `X` lines, by employee id, before `A`.
- 2026-12-21, RUN-5 tests: one fixture, `OperatorFixtures.checkBody(client, run)` (`prl/operator`), saves every card (a `Q2`/`MES` ordinary run) and generates the report as the submitting client, and answers null when a step is refused (the submission then fails on its own, earlier check); every shared `act` helper of the payroll tests (`PayrollRunApiTest`, `PayrollAdvanceApiTest`, `PayrollConceptsRunApiTest`, `PayrollContributionApiTest`, `PaymentControlApiTest`, `DecisionBoardApiTest`, `PersonnelAnnexApiTest`) and `PayrollRunVolumeTest` call it for `submit`.
- 2026-12-21, RUN-5 gate, web: the box "He revisado el reporte del operador" sits under "Enviar" on the run page for the run's preparer; it is disabled, with the reason (`operator-hint`, `data-block`: CARDS, NO_REPORT, STALE, ALREADY_CHECKED, OTHER_AUTHOR), until the cards are saved and current and a current unchecked report generated by the sender exists, and it is cleared whenever the report or the run's version changes. The web only mirrors the API's order of refusals; `PRL_CARDS_UNSAVED` is shown with the employees named from `params.employees` (its core message now carries `{{employees}}`).
- 2026-12-21, RUN-5 gate, e2e: `runStep(..., 'submit')` makes the check as the sender (`operatorBody` saves the missing or stale cards and generates the report) and sends the body; the UI paths call `checkOnScreen` before they click "Enviar". TC-PRL-081-12 (advance cut) now reads its `PRL_PERSONNEL_NOT_CONFIRMED` refusal over the API instead of the dialog's message, because the report cannot be generated while the control is unconfirmed, so "Enviar" is closed on screen at that point. `scripts/demo-data.py` §9a saves the cards and generates the report as `rrhh@` before both submits.
- 2026-12-21, NUM stage 2 (builder; branch track/num-v338; the user's V338 wave-end decision, BR-NUM-002, conflict #44): `PayrollLotService.numberFor` is `numbers.next("LOT", year of the run's period end)`; the `LIKE base%` read, the `-Cnn` loop and the `payroll.lot:<tenant>:<base>` advisory lock are gone (nothing else took that lock, so backend/CLAUDE.md's lock orders needed no change: the `LOT` counter row serialises two lots of the tenant and year until the creating transaction ends, taken after the run's lock as NOM's is). Migration `V20261219062300__prl_lot_number_series.sql` changes only `payroll_lot_number_ck` to `^LOT-[0-9]{4}-[0-9]{6,7}$` (COLLATE C kept; no row is renumbered, an old-format row fails it loudly); its stamp is provisional until the final rebase. Tests re-keyed to `LOT-2026-00000n` (PayrollRunApiTest, PaymentControlApiTest, PayrollAdvanceRulesMigrationTest, the e2e `payroll.runs` regexes, `batches-rules`); new TC-PRL-074-05 (api). Web: a complementary lot is told by its `sequence` ("Complementario n") on the lot page and the run's lot row, since its number no longer says so (choice not in the plan).
