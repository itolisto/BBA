# T-TRE use-case lists (draft for approval, 2026-12-19)

**What T-TRE delivers.** T-TRE (`track/tre-v338`) builds V338's "Anticipo extraordinario de sueldo" (ASTRA338 L27738-27789, L28035-28037, L28065). Treasury pays an employee by cheque or transfer, debiting the advance account (112040105, our role `ADVANCES`) and crediting the bank. Payroll then recovers the advance at the month's settlement or defers it with a reason (ASTRA338 L35143-35167, L36385-36410, L37979-38016).

**What drives it:**
- cards C-TRE-1 (lane TRE-POS-BUD), C-L4 (P3) and V3-C7 (P1, the payroll half: T-PRL-RUN slice RUN-4);
- register V338:Q6 (V338 wins, but V338 records and posts in one step by one person, which breaks BR-APR-002, so we build it as prepare, then approve by another person);
- V338:Q5 (the month posts when Treasury pays: the advance is settled by that entry);
- V338:Q7 (recovery in one run is T-PRL-RUN's labour conflict; see below).

**Provisional points:**
- an existing approval subject (`PAYMENT`) is reused;
- the advance is recorded and its payment prepared in one call;
- `ADVANCES` is shared with the other advances (a-71);
- the reference freezes once payroll decides on the advance;
- a deferred advance is offered again to the next month.

**Labour:** one-run recovery against BR-PRL-014 (Draft) is T-PRL-RUN's Open-conflicts row under V338:Q7. This list only cites it.

**One slice, TRE-1.** Its first stage is the `payroll.api` seam (two small files and the module edge): the **second serial merge**, right after PRL-0, because RUN-1's lot payment calls `SalaryAdvances.settle` and the module table changes. Stage 2 (the migration and the posting of the `SUELDO` payment) merges after RUN-2, before RUN-4 (RECONCILE.md, "The merge queue", which wins over this list where they differ).

**Decided by the user (2026-12-19, V338:Q16):** the advance is a PAY `SUELDO` advance with the edge `purchasing -> payroll`.

---

## TRE-1: The extraordinary salary advance

### Entities
**Owner: `purchasing`** (package `pay`). Migration `pay_salary_advance`. The two interfaces are declared in `payroll.api` (see Design).

**`advance` (V20261211160200__pay_advance.sql:59):**
- **Kind.** `advance_kind_ck` gains `SUELDO`. `advance_party_ck` treats `SUELDO` as `EMPLEADO` (an employee, no supplier). `advance_liquidated_ck` allows `LIQUIDADO` for `EMPLEADO` and `SUELDO`. `advance_order_ck` is unchanged.
- **New column `discount_date`:**
  - `advance_discount_date_ck`: not null exactly for `SUELDO`, at least `advance_date`, and at most `advance_date + 365`.
  - It feeds payroll's "due" test (discount date ≤ the run's month end, ASTRA338 L35155).
- **Statuses of a `SUELDO` advance:**
  - `PENDIENTE_PAGO` → `PAGADO` when its payment is approved.
  - `PAGADO` → `LIQUIDADO` when a payroll entry settles it, and back when that entry's payment is voided.
  - `PENDIENTE_PAGO` → `CANCELADO` when its payment is rejected or voided.
  - It is never applied by an invoice, an expense report or a refund.

**New table `salary_advance_decision` (purchasing):** one home for payroll's choice on each advance.
- **Columns:**
  - `id`, `tenant_id`;
  - `advance_id`, FK to `advance`;
  - `payroll_run_id`, FK `(tenant_id, payroll_run_id)` to `payroll_run`. This points down the module order and needs the new edge (Design).
  - `run_number` (copied, for the lists);
  - `decision`: `DESCONTAR` or `DIFERIR`;
  - `reason`: 3-160 characters, one line, required exactly for `DIFERIR`;
  - `status`: `VIGENTE`, `LIBERADA` or `LIQUIDADA`;
  - `entry_id`: the payroll entry that credited the advance, set exactly when `LIQUIDADA`;
  - `decided_by/at`, `released_by/at`, `settled_by/at`;
  - the standard columns and `version`.
- **Indexes:**
  - `salary_advance_decision_live_uq (tenant_id, advance_id, payroll_run_id) WHERE status <> 'LIBERADA'`;
  - `salary_advance_decision_claim_uq (tenant_id, advance_id) WHERE decision = 'DESCONTAR' AND status <> 'LIBERADA'`: one run counts an advance;
  - an index for each FK;
  - `(tenant_id, payroll_run_id)` for release and settle.
- **Guard `salary_advance_decision_guard`:**
  - insert only `VIGENTE`, on a `SUELDO` advance that is `PAGADO`;
  - the moves allowed are `VIGENTE` → `LIBERADA`, `VIGENTE` ↔ `LIQUIDADA` (`DESCONTAR` only), and `VIGENTE` `DESCONTAR` ↔ `DIFERIR` (a new decision in the same draft);
  - no delete and no truncate.
- **A `DIFERIR` row is a record, not a claim.**
  - It becomes `LIBERADA` when its run's payment settles that employee, or when the run is discarded or voided. The advance is then offered to the next month.
  - Only a `DESCONTAR` row that is `VIGENTE` or `LIQUIDADA` freezes the reference and blocks the void.
- **The `payroll` object** of UC-PAY-048, 061 and 068 shows the claim (a `DESCONTAR` row, `VIGENTE` or `LIQUIDADA`) if there is one, else the newest `DIFERIR` row with its reason. UC-PAY-048 also lists every row as `payrollHistory`.
- **RLS and FORCE** on the new table, the grants name its columns, and it is claimed in `PurchasingExportPart`.

**Restated whole (live text):**
- **`advance_guard`** (V20261213400000:363): `SUELDO`'s moves. `PAGADO` → `LIQUIDADO` only with a `LIQUIDADA` decision.
- **`advance_balance`** (V20261213400000:429): a `SUELDO` advance's balance is its amount once `PAGADO`, and 0 once `LIQUIDADO`.
- **`advance_agrees`** (V20261213950000:41). A `SUELDO` advance:
  - is paid by exactly one employee payment whose only line is it;
  - is `PAGADO` exactly while that payment is posted;
  - is `LIQUIDADO` exactly while one decision on it is `LIQUIDADA`;
  - is `CANCELADO` with no live line.
- **`supplier_payment_lines_agree`** (V20261213700100:621): a payment holding a `SUELDO` line holds that line alone (no other `ANTICIPO`, no `FONDO`, no `AJUSTE`), and its `payment_date = advance_date`.
- **`supplier_payment_guard`** (V20261211160200:244): an employee payment's `reference` is frozen while its `SUELDO` advance has a `DESCONTAR` decision that is `VIGENTE` or `LIQUIDADA` (BR-PAY-054). The reconciliation freeze of BR-PAY-029 is kept.
- **These refuse `SUELDO`:**
  - `expense_report_agrees` (V20261213970000:74);
  - `supplier_invoice_advance_applies` (V20261213400000:643);
  - `advance_refund_agrees` (V20261213400000:548).

**Lock orders** (UseCase-PAY.md:848, extended):
- **Prepare (UC-PAY-071):** the employee (`Employees.lock`); the branch `FOR SHARE`; payroll's window read (no lock); the bank `FOR SHARE`; the cheque check; `BankReferences.claim`; the `ANT` counter; the `PAG` counter; `Approvals.submit`; the inserts.
- **Approve:** as built (`EmployeePaymentService.kt:251-350`), with the window re-read after the employee lock.
- **Late reference (UC-PAY-072)** of a payment of a `SUELDO` advance. Order: the payment `FOR NO KEY UPDATE`; then its advance `FOR NO KEY UPDATE`; then the claim read under it; then the entry (`Postings.lockEntry`); then the registry.
  - Because the advance is locked, a change cannot slip past a `decide` that has not yet committed.
  - Any other employee payment keeps UC-PAY-025's order.
- **Payroll's calls** run in payroll's transaction, after its period and run (and, at payment, its employees):
  - each call locks the advances `FOR NO KEY UPDATE` in id order, then their decisions;
  - PAY's writers lock the employee, then the advance.
  - Nobody locks a run after an advance, so there is no cycle.

**Audit actions:**
- `advance.create` (kind `SUELDO`) and `supplier_payment.prepare` in one transaction;
- `salary_advance.decide`, `.release`, `.settle` and `.unsettle` (entity `advance`);
- `supplier_payment.reference`, as UC-PAY-025.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-071 (new) | Prepare an extraordinary salary advance: record the `SUELDO` advance and prepare its payment, for another person to approve | `POST /api/v1/salary-advances` (`Idempotency-Key`; `201`, the employee payment) | `payment.prepare` | BR-PAY-053, BR-PAY-044, BR-PAY-042, BR-PAY-020, BR-APR-001, BR-NUM-002, BR-TRE-018 |
| UC-PAY-072 (new) | Complete an employee payment's bank reference | `PATCH /api/v1/employee-payments/{id}/bank-reference` (`If-Match`) | `payment_reference.update` | BR-PAY-029, BR-PAY-054, BR-TRE-018 |
| UC-PAY-073 (new) | The employees who may receive a salary advance on a date | `GET /api/v1/salary-advances/eligible-employees?date=` | `payment.prepare` | BR-PAY-053 |
| UC-PAY-062 (rev.) | Approve: for `SUELDO`, re-check the window, the dates and the employee; Dr the advance's account (`ADVANCES`) with its branch, Cr the bank | existing | existing | + BR-PAY-053 |
| UC-PAY-063 (rev.) | Reject: the `SUELDO` advance becomes `CANCELADO` with the rejection's reason | existing | existing | + BR-PAY-053 |
| UC-PAY-064 (rev.) | Void: refused while its `SUELDO` advance has a `DESCONTAR` decision that is `VIGENTE` or `LIQUIDADA` (`PAY_ADVANCE_IN_USE`, `document` = the run's number); otherwise it reverses and the advance becomes `CANCELADO` | existing | existing | + BR-PAY-054, BR-APR-007 |
| UC-PAY-060 (rev.) | A generic employee payment refuses a `SUELDO` advance (`PAY_ADVANCE_NOT_ALLOWED`, `reason` `KIND`) | existing | existing | + BR-PAY-053 |
| UC-PAY-061, 048 (rev.) | The payment and the advance show `kind`, `discountDate`, `confirmed` and `payroll`: `{status, runNumber, decision, reason, entryNumber}` | existing | existing | + BR-PAY-054 |
| UC-PAY-068 (rev.) | The list gains filters `kind` and `discountMonth` and a column of payroll state (the band in Lotes de pago) | existing | existing (`advance.read`) | + BR-PAY-054 |
| UC-PAY-047, 003, 033, 043 (rev.) | A `SUELDO` advance is never recorded by UC-PAY-047, applied by an invoice, refunded or settled by a report (`PAY_ADVANCE_NOT_ALLOWED`, `reason` `KIND`) | existing | existing | BR-PAY-045, BR-PAY-047 |

**Body of UC-PAY-071:**
- **Fields:** `{ employeeId, branchId, bankAccountId, method (CHEQUE, ACH, ELECTRONICO), reference?, advanceDate, discountDate, amount, purpose? }`.
- **Defaults:**
  - `purpose` is "Anticipo extraordinario de sueldo";
  - on screen, `discountDate` is the month's last day;
  - `paymentDate = advanceDate`.
- **Errors:**
  - E-ELIG `PAY_SALARY_ADVANCE_NOT_ELIGIBLE`;
  - field `OUT_OF_RANGE` on `discountDate` and `advanceDate`;
  - the existing errors of UC-PAY-060: E3, E4, E6, E7, E8.

### Rules
**New:**
- **BR-PAY-053 (C-TRE-1, V338:Q6): the extraordinary salary advance.**
  - **Who:** a holder of `payment.prepare` records a `SUELDO` advance and prepares its own payment in one step. Another person approves it with `payment.approve` (BR-APR-002). The approval debits the role `ADVANCES` and credits the bank.
  - **Eligibility,** asked of payroll (ASTRA338 L27768, L36403-36410):
    - the employee is `ACTIVO` with an active labour file;
    - `hire_date` ≤ `advanceDate` ≤ today;
    - `advanceDate` falls in a month whose run that closes the month is not past `BORRADOR`;
    - no pending personnel movement (once T-PRL-HR HR-1 lands).
  - **Dates:** `discountDate` ≥ `advanceDate`.
  - **Method:** cheque, ACH or electronic only: no BancaSAT, legacy transfer, purchase order, import or third party. The payment holds that one line only (ASTRA338 L27894).
  - **The approval re-checks** eligibility and the dates (ASTRA338 L27775).
  - **Rejection or void** cancels the advance.
- **BR-PAY-054 (C-TRE-1, V3-C7, C-L4; V338:Q5): its recovery by payroll.**
  - **When it is offered:** a `PAGADO` `SUELDO` advance is offered to every run that closes a month once it is:
    - confirmed: a cheque, or a transfer whose bank reference is recorded (ASTRA338 L36397);
    - due: `discountDate` ≤ the month's end (L35155).
  - **Payroll's decision:** deduct the whole amount (`DESCONTAR`), or defer it with a reason (`DIFERIR`, 3-160 characters, L35160-35162). One run at a time counts an advance.
  - **Settlement:** the entry that pays the employee's net (V338:Q5) credits the advance's own account (`accountId`), and the advance becomes `LIQUIDADO`; that settlement also releases the run's deferrals. The void of that payment reopens the advance.
  - **Dimensions of the credit line** (branch, cost centre, business line; BR-PRL-041, Open conflict #42) are RUN-4's call. `open` returns the advance's branch.
  - **Release:** a discarded or voided run releases its decisions.
  - **What freezes:** while a `DESCONTAR` decision is `VIGENTE` or the advance is settled:
    - the payment's bank reference is frozen (ASTRA338 L28065);
    - the payment is not voided.
  - **Labour:** recovery in one run is provisional under T-PRL-RUN's conflict with BR-PRL-014.
  - **Payee:** the employee paid never prepares or approves their own advance (`PAY_SALARY_ADVANCE_OWN`).

**Revised (all Draft, through `add-business-rule`):**
- **BR-PAY-045:** the kind `SUELDO` (C-TRE-1).
- **BR-PAY-044:** a payment of a `SUELDO` advance holds it alone (C-TRE-1).
- **BR-PAY-047:** a `SUELDO` advance is settled by payroll, never by a report (c-78 b reversed in part).
- **BR-PAY-029:** employee payments get the late reference, with a second freeze, payroll's (C-TRE-1).

**Not revised here:** payroll's rules BR-PRL-026 and BR-PRL-031 (the credit to the advance's account). RUN-4 revises them.

### Design
**Where the advance lives (decided by the user, V338:Q16 a):** in `purchasing`, as an `advance` of kind `SUELDO` paid by an employee payment.

Reasons:
- **It is already built.** An employee advance's payment already does V338's posting: Dr the advance's `ADVANCES` account, Cr the bank (`EmployeePaymentService.kt:279-320`). The account `ADVANCES` = 112040105 (`db/seeds/070_demo_system_accounts.sql:168`).
- **The account is fixed per advance and is the one payroll credits (reconciled 2026-12-19).** The approval sets `advance.account_id` once, from the role `ADVANCES` (`V20261211160200__pay_advance.sql:11-12, 77`); `SalaryAdvances.open` returns it as `accountId`, and RUN-4's NOM credits that stored account (BR-PRL-059), so the advance clears on the account its payment debited even if the role later moves. V338 does the same with a fixed account: the treasury's `salaryAccount` is payroll's `accounts.bridge` 112040105 (ASTRA338 L27748, L36410, L34877; checked at L28036; credited at L35361), not the Q1 advance's per-cut `assetCode` (L34985-34988), which is RUN-2's BR-PRL-055 (default `PAYROLL_ADVANCES`).
- **Prepare and approve come with it.** The subject `PAYMENT` with one step (`approval/api/Approvals.kt:23`; `EmployeePaymentService.kt:169`). So no ADR-0017 amendment is needed, and PRL-0 registers no salary-advance subject.
- **The checks come with it:** the payee fingerprint, the verified bank details, the cheque register, the reference claims, the void by another person, the lists and the pages.
- **A treasury document would add three edges.** `treasury` depends only on base, org and ledger (`backend/CLAUDE.md:29`), so it would need edges to `approval`, `numbering` and `partners`, plus a second payment machine.

**The module edge.** `purchasing` and `payroll` do not depend on each other today (`backend/CLAUDE.md:30-31`; `modules/purchasing/build.gradle.kts`).
- **Edge `purchasing -> payroll`.** TRE-1 adds it: one change to the module table and to `build.gradle.kts`. It points down the order, so there is no cycle: `payroll` never reads `purchasing`.
- **Not "implemented in `app`".** The brief's wording ("implemented in `app`") would contradict `backend/CLAUDE.md` "No feature code in `app`", and `app` holds only `BbaApplication.kt`. The working precedent is `payroll.api.AttendanceHolds`, declared in `payroll` and implemented by `sales` (`payroll/api/VerifiedHours.kt:55`), so we follow it.

**`payroll.api.SalaryAdvanceWindow`** (declared and implemented by `payroll`, read by `purchasing`). Read-only, no lock:
- `check(employeeId, date)`: `{ eligible, reason, hireDate, monthStart, monthEnd }`. `reason` is one of `NO_FILE`, `FILE_NOT_ACTIVE`, `HIRED_AFTER`, `MONTH_IN_PROCESS` or `PENDING_MOVEMENT`.
- `eligible(date)`: the employee ids (for UC-PAY-073).
- The implementation is a new file in `payroll.prl` reading `payroll_employee`, `payroll_period` and `payroll_run`. It is status-agnostic: "the run that closes the month is past `BORRADOR`". HR-1 adds `PENDING_MOVEMENT`.

**`payroll.api.SalaryAdvances`** (declared by `payroll`, implemented by `purchasing`; with none wired payroll sees no advances, the `AttendanceHolds` way):
- **`open(employeeIds, runId)`:** a read with no lock. Returns `OpenSalaryAdvance`:
  - the advance: `{ advanceId, number, employeeId, amount, advanceDate, discountDate, accountId, branchId }`;
  - its payment: `paymentId`, `paymentNumber`, `method`, `reference?`, `confirmed`, `entryNumber`;
  - payroll's side: `decision?` and `reason?` in `runId`, and `claimedByRunNumber?` (another live run).
  - NOM credits `accountId` as stored, never the role read again. The line's dimensions are RUN-4's (BR-PRL-041, #42).
- **`decide(runId, runNumber, monthEnd, decisions: [{advanceId, decision, reason?}], actor)`:** written in a draft run.
  - Re-checks under the advance lock and returns refusals `{advanceId, reason: NOT_OPEN | NOT_CONFIRMED | NOT_DUE | CLAIMED}`.
  - Payroll maps the refusals to its own `PRL_` code (RUN-4), so no `PAY_` code crosses into a payroll endpoint.
  - An advance left out of `decisions` loses its live row in that run.
- **`release(runId, actor)`:** discard or void of a run.
- **`settle(runId, employeeIds, entryId, actor)`:** the run's payment, or a complementary lot's for the held employees (RUN-1).
- **`unsettle(entryId, actor)`:** that payment's void.

**Payroll keeps no FK to `advance`** (that FK would point up). Its run lines copy the advance id, number and amount (RUN-4).

**Screens** (`web/projects/areas/purchasing`; no new menu entry, no `rail.ts` edit):
- **New page `/compras/pagos-empleados/anticipo-sueldo`, "Anticipo extraordinario de sueldo":**
  - the bank account;
  - the medium: "Cheque", "ACH interbancario" or "Pago electrónico";
  - the cheque number or the bank reference (optional for a transfer);
  - the date;
  - the employee, picked from UC-PAY-073;
  - "Fecha de descuento" and "Descuento: Nómina de fin de mes" (read only);
  - the amount and the concept;
  - the note "Al emitir el cheque, el anticipo quedará vinculado a la nómina de fin de mes" (L27811).
  - `?medio=cheque|transferencia&desde=lotes` preselects the medium and shows "Volver a lotes de pago" (L28066).
- **"Pagos a empleados"** (`purchasing.routes.ts:97`) gains the button "Anticipo de sueldo".
- **The employee payment's page** shows a panel with the discount date, the payroll state and the run, plus "Completar referencia bancaria" (UC-PAY-072).
- **Payroll's "Lotes de pago" page** (`payroll/src/batches`, the screen of UC-PRL-050) gains:
  - the band "Anticipos extraordinarios de sueldo", from UC-PAY-068 (`kind=SUELDO`, `advance.read`; L38005-38016), with columns Código, Empleado, Comprobante, Entrega, Descuento, Importe and Estado;
  - the state labels "Pendiente de aprobación", "Falta referencia bancaria", "Pendiente", "En nómina", "Diferido · motivo" and "Descontado";
  - the buttons "Emitir cheque" and "Registrar transferencia", for `payment.prepare` while the month's closing run is in draft (L39710).
  - It links to the purchasing route by URL; no area imports another (`web/CLAUDE.md:51`).

**Errors:**
- new:
  - `PAY_SALARY_ADVANCE_NOT_ELIGIBLE` (422, `reason` as the window's);
  - `PAY_SALARY_ADVANCE_OWN` (422, the payee prepares or approves);
- reused:
  - `PAY_REFERENCE_FROZEN` gains `reason` `PAYROLL`;
  - `PAY_ADVANCE_IN_USE` (`document` = the run's number);
  - `PAY_ADVANCE_NOT_ALLOWED` (`reason` `KIND`).

**Permissions:** none new. `payment.prepare` is TESORERIA's, `payment.approve` FIN_GER's, and `payment_reference.update` TESORERIA's and CONTADOR's (`backend/PERMISSIONS.md:366-367`, `:490-491`).

### Stages
1. **The seam.**
   - The edge, `SalaryAdvanceWindow` with its implementation and tests, and the `SalaryAdvances` declaration with its KDoc.
   - `backend/MODULE_API.md`, and the module table in `backend/CLAUDE.md`.
   - Tests TC-PAY-073-01 (the window's reasons; TC-PAY-073-02 is T-PRL-HR's `PENDING_MOVEMENT`).
   - The second serial merge, right after PRL-0 (it also edits the module table, which T-ASOC's S1 stage 3 edits later). RUN-1 and RUN-4 wait for it and write their own `StubSalaryAdvances` in payroll's tests.
2. **The migration and the back end.**
   - The migration (db-reviewer, then the advisor: money, posting, approvals).
   - UC-PAY-071; UC-PAY-060..064, 048 and 068 as revised; the `SalaryAdvances` implementation.
   - Tests:
     - TC-PAY-071-01..06: eligible; each window reason; dates; method; one line; idempotency;
     - TC-PAY-062-03 (the re-check at approval);
     - TC-PAY-063-03 (cancels);
     - TC-PAY-064-02 (refused while claimed);
     - TC-PAY-071-13 (the payee is refused as preparer and as approver);
     - TC-PAY-071-07..10: decide, release, settle and unsettle through the interface, on a fixture run inserted by owner SQL;
     - TC-PAY-071-11 (the database refuses a second claim).
3. **The late reference:** UC-PAY-072 (TC-PAY-072-01..03: completes, frozen by the reconciliation, frozen by payroll).
4. **The web:**
   - new spec `web/e2e/pay.salary-advances.spec.ts` (TC-PAY-071-12, TC-PAY-072-04);
   - `pay.employee-advances.spec.ts` (the payments list gains a row kind);
   - `payroll.batches.spec.ts` (the band, the buttons).
5. **The demo:**
   - `scripts/demo-data.py` after L1197: one salary advance by `tesoreria`, approved by `finanzas`, left `PAGADO` for the month's run.
   - No seed changes. The specs counting employee payments or advances are re-checked: `pay.employee-advances.spec.ts`, `payroll.batches.spec.ts`.

Each stage ends green on `scripts/verify.sh` and the specs of the areas it touched.

### Touches the serial core and other tracks
- **The module table** (`backend/CLAUDE.md:31`, `ModuleDependencyTest`): the new edge `purchasing -> payroll`. It is an architecture change; the advisor sees it with stage 1.
- **Posting:** no new posting code; the payment's EG is unchanged. The credit to the advance's account sits in RUN-1/RUN-4's NOM. T-TRE rebases onto RUN-1 if a shared posting file moves.
- **Approval engine:** untouched (`PAYMENT` reused). The orchestrator's PRL-0 registration needs no salary-advance subject.
- **T-PRL-RUN:**
  - RUN-4 consumes `open`, `decide` and `release`;
  - RUN-1's payment and its complementary lots call `settle` and `unsettle`;
  - the run lines store the advance ids without an FK;
  - the deferral reason's home is PAY's `salary_advance_decision`.
- **T-PRL-HR:**
  - HR-1 adds `PENDING_MOVEMENT` to the window;
  - HR-5 (finiquito) may later net an open salary advance. It is not designed here.
- **Code in payroll's package.** Stage 1 writes one new file in `payroll.prl` (the window) while RUN and HR are live. It is read-only SQL and status-agnostic, but RUN-1 changes the run's statuses and HR-1 the files. It merges right after PRL-0, and RUN/HR rebase onto it.
- **RUN-4 must refuse to submit** a run while a due and confirmed advance of an employee in it has no decision (V338 L35162: deduct, or defer with a reason).
- **Payroll's web:** the batches page is RUN-1's. The band is its own component, added after RUN-1's web stage.

### Conflicts
None new; #53 and #54 are unused.
- **BR-APR-002** (Confirmed) is kept: the one-step V338 flow is built as prepare and approve, under V338:Q6's invariant.
- **BR-PRL-014** (Draft) against one-run recovery is T-PRL-RUN's row (V338:Q7). BR-PAY-054 cites it.
- **BR-PAY-044, 045, 047 and 029** are Draft revisions, not conflicts.
- **BR-NUM-002** (Confirmed): `ANT` and `PAG` already exist.
- **BR-TRE-005** (Confirmed): untouched (no bank movement).

### Reversed answers
- **c-78 b / R-5 B, in part** (V338:Q6): a `SUELDO` advance is settled by a payroll deduction, the "payroll deduction" half of option c, not by an expense report. Employee advances (`EMPLEADO`) keep the expense report.

### Taken provisionally
- The subject `PAYMENT` (one step, FIN_GER) serves the salary advance; no new subject.
- One call records the advance and prepares its payment. A rejection or a void cancels the advance; a new one is recorded instead.
- `payment.prepare` alone suffices (V338 `canPrepare111`), without `advance.create`.
- The account is `ADVANCES` (112040105, as V338), shared with supplier and employee advances, not D-1's `PAYROLL_ADVANCES` (with a-71).
- The bank reference freezes from payroll's first decision on the advance. V338 freezes it on its first record (L28065).
- A deferred or not-yet-due advance is offered again to each later run that closes a month. V338's scope key leaves this unclear.
- **Payee segregation:** the employee being paid, through the user linked to the employee (`partners.api.Employees` `userId`), neither prepares nor approves their own salary advance. The error is a new code `PAY_SALARY_ADVANCE_OWN` (422), in petty cash's spirit (`PAY_FUND_CUSTODIAN_APPROVAL`).
- A `DIFERIR` row is released when its run settles the employee, so it never freezes anything.
- The window is read without a lock. A run submitted meanwhile leaves the advance to the next month; the approval re-checks.
- `discountDate` is at most a year after `advanceDate`; V338 has no bound.
- The payment date is the advance date.
- No amount cap (V338 has none).
- Recovery is of the whole amount only (V338).

### Decided (V338:Q16)
**Where the salary advance lives: (a).** A PAY advance of kind `SUELDO`, paid by an employee payment, with the new edge `purchasing -> payroll` (the window's facts are payroll's own, and the edge points down). The no-edge variant (interfaces in `treasury.api`) and options (b) and (c) are not built.

### V338 parity notes
- **Left out:**
  - one person records and posts (BR-APR-002);
  - the practice book and "trial" scope (`payDirectory.trial`, L27767): scaffolding;
  - the cost centre copied from the file (L27757): our advance carries only its branch, on a balance-sheet account;
  - the "Ensayo bancario" panel.
- **No exit for a terminated employee's open salary advance:** refunds refuse employee advances (`AdvanceRefunds.kt:237`), and V338 has no exit either. It stays "Pendiente" in the band. This is a backlog item for T-PRL-HR's finiquito or a refund.
- **Kept from ours:** the cheque register, the verified bank details for a transfer, the payee fingerprint at approval, and the void by another person.

---

## Note for T-ASOC (not designed here)
V338's `desembolso335` (ASOC338 L28417; booking L28370-28410) is a one-step EG for a member: Dr the member receivable, Cr the bank, by cheque or electronic transfer. Its payee is a member and its approval is the credit workflow's two-of-three release.

Recommendation:
- **Do not reuse PAY's employee payment, or a third `payee_kind` on `supplier_payment`.** ASOC's members are not the tenant's employees or suppliers, and that would tie ASOC to `purchasing`.
- **Reuse the primitives,** as payroll's own payments do (UC-PRL-026, UC-PRL-071):
  - `treasury.api` `BankAccounts.markUsed` and `BankReferences.claim` (a new document kind in `bank_reference_document_kind_ck`);
  - `ledger.api.Postings` (EG);
  - the approval engine for the release;
  - a payer who is none of the signers.
- **Reuse this list's "the consumer freezes the reference" pattern** for collections through the deduction lots.
- **The destination-bank check** (BR-PAY-042) lives in `purchasing`. T-ASOC needs its own copy or a promotion to `treasury.api`.
- Placement waits for ADR-0030.

## Ids
- **Taken:**
  - UC-PAY-071, UC-PAY-072, UC-PAY-073;
  - BR-PAY-053, BR-PAY-054;
  - TC-PAY-071-01..13, TC-PAY-072-01..04, TC-PAY-073-01, TC-PAY-062-03, TC-PAY-063-03, TC-PAY-064-02 (TC-PAY-073-02 is T-PRL-HR's).
- **Unused:**
  - UC-PAY-074..080;
  - BR-PAY-055..060;
  - UC-TRE-046..050, BR-TRE-026..030;
  - Open conflicts #53, #54.

## Build log (provisional)

- 2026-12-19, TRE-1 stage 1: `employeeId` in `SalaryAdvanceWindow` and in every `SalaryAdvances` call is the `partners` employee's id (`employee.id`, what PAY's advances and payments carry), not the labour file's id; RUN maps its file to `payroll_employee.employee_id`. Why: PAY has no labour-file id, and the list did not say.
- 2026-12-19, TRE-1 stage 1: "the run that closes the month" is the file's own: an `ORDINARIA` run of the file's frequency on the month's `Q2` period (`QUINCENAL`) or `MES` period (`MENSUAL`, `MENSUAL_ANTICIPO`); a fortnight's `ANTICIPO`, `Q1` runs, benefit and complementary runs never close it. In process = any status but `BORRADOR`, `DESCARTADA`, `ANULADA` (written as the complement, so RUN-1's new statuses count). Why: the list said only "past `BORRADOR`".
- 2026-12-19, TRE-1 stage 1: `PENDING_MOVEMENT` is declared in `SalaryAdvanceIneligibility` now and never answered; HR-1 fills `JdbcSalaryAdvanceWindow.pendingMovementFiles` (set-based). `advanceDate <= today` is PAY's field error in stage 2, not a window reason.
- 2026-12-19, TRE-1 stage 1: the edge is written in `backend/CLAUDE.md`'s table only; `purchasing/build.gradle.kts` gets `implementation(project(":modules:payroll"))` in stage 2, when the first code needs it (`ModuleDependencyTest` accepts a table edge with no Gradle line; `backend/CLAUDE.md` says to declare an edge when first needed).
- 2026-12-19, TRE-1 stage 1: `PAY_SALARY_ADVANCE_NOT_ELIGIBLE` and `PAY_SALARY_ADVANCE_OWN` are not yet in `ERROR_CODES.md` or the web's `es.json`: `ErrorCodeRegistryTest` requires every registry code of a module that has code to be in an enum, and nothing raises them before stage 2. UC-PAY-071 names them in its flows and lists them in "Error codes"; they join the registry, the `PayCodes` enum and `es.json` in stage 2.
- 2026-12-19, TRE-1 stage 1: the revisions of UC-PAY-060..064, 048, 061, 068 and of BR-PAY-029, 044, 045, 047 are left to stage 2 (they describe behaviour the migration brings); BR-PAY-053 and 054 list them under "Enforced by".
- 2026-12-19, TRE-1 stage 2: the database refuses a `SUELDO` advance on an invoice, a refund or an expense report through `advance_agrees` (restated whole; the three writers' own deferred triggers all end in it) instead of restating `expense_report_agrees`, `supplier_invoice_advance_applies` and `advance_refund_agrees` as the list says: a smaller blast radius, the same refusals; the application refuses each with `PAY_ADVANCE_NOT_ALLOWED` `reason` `KIND` first (`SupplierInvoiceService`, `AdvanceRefunds`, `ExpenseReportService`, `SupplierPaymentService`).
- 2026-12-19, TRE-1 stage 2: UC-PAY-071's invalid method is `VALIDATION_FAILED` `NOT_ALLOWED_VALUE` and another tenant's employee, branch or bank account `VALIDATION_FAILED` `REFERENCE_NOT_FOUND` (400), the convention of UC-PAY-060 and UC-PAY-029, not `INVALID_FORMAT` and `404` as the use case first said; the use case now says so.
- 2026-12-19, TRE-1 stage 2: `salary_advance_decision_guard` also checks, at insert, that the run is `BORRADOR` (held `FOR SHARE`) and its number is the copied `run_number`; `SalaryAdvances.decide` does not check that an advance's employee is in the run (payroll's RUN-4 passes only what `open` returned), so `NOT_OPEN` here means not a paid `SUELDO` advance. A discarded or voided run must call `release`; the database does not tie a live decision to its run's later state (db-reviewer, accepted).
- 2026-12-19, TRE-1 stage 2: a DIFERIR decision keeps the advance from being voided at the database (`advance_agrees`: a decision `VIGENTE` or `LIQUIDADA` keeps it paid, stricter than BR-PAY-054's freeze, which is `DESCONTAR` only) while the application refuses the void only for a `DESCONTAR` one (`PAY_ADVANCE_IN_USE`): the void releases the deferrals first, then cancels the advance (`salary_advance.release` with cause `PAYMENT_VOIDED`, `advance.cancel`).
- 2026-12-19, TRE-1 stage 2: `payroll` on UC-PAY-048/061/068 is `{ status, runNumber, decision, reason, entryNumber }` with `status` `SIN_CONFIRMAR`, `PENDIENTE`, `EN_CORRIDA` or `DESCONTADO` (null while not paid); `confirmed` is the live payment's (cheque, or a reference recorded); the `kind` filter of UC-PAY-068 accepts `EMPLEADO` and `SUELDO` only and `discountMonth` is `YYYY-MM`.
- 2026-12-19, TRE-1 stage 2: the preparation takes the payment date as the advance date, the `ANT` then `PAG` counters of that year, the purpose defaults to "Anticipo extraordinario de sueldo"; the approval asks the window at the advance's date (`checkAtApproval`), not today's.
- 2026-12-19, TRE-1 stage 3: `PATCH /api/v1/employee-payments/{id}/bank-reference` takes `reference` only (no `lot`: UC-PAY-072 has none); a payment that pays no salary advance, like a cheque, answers `PAY_REFERENCE_METHOD`; `PAY_REFERENCE_FROZEN` carries `reason` `RECONCILED` or `PAYROLL` (with `document` the run's number for `PAYROLL`) here, while UC-PAY-025's supplier endpoint keeps answering it with no params.
- 2026-12-19, TRE-1 stage 4: no endpoint sets `employee.bank_code` (UC-SUP, "null until stage 14b-5"), so no transfer to an employee could be prepared (`PAY_DESTINATION_BANK` `UNKNOWN`); the e2e of UC-PAY-072 and the demo need one, so seed 160 gives `bank_code` `BAM` to the two verified demo employees (provisional, kept by the coordinator 2026-12-19; the list said no seed change; a database seeded before keeps its employees as they are, the seed being idempotent by CUI).
- 2026-12-19, TRE-1 stage 4: payroll's band "Anticipos extraordinarios de sueldo" and its buttons on "Lotes de pago" are not built: the page is RUN-1's (the list says the band is added after RUN-1's web stage). The form reads `?medio=cheque|transferencia&desde=lotes` already, and returns to `/nomina/lotes` from there. The payment's panel reads `payroll.status` (`SIN_CONFIRMAR` "Falta referencia bancaria", `PENDIENTE` "Pendiente", `EN_CORRIDA` "En nómina" or, for a deferral, "Diferido", `DESCONTADO` "Descontado").
- 2026-12-19, TRE-1 stage 4: the employee advance page offers neither "Pagar" nor "Liquidar" for a `SUELDO` advance (UC-PAY-060 and the expense report refuse it); the list tags it "Sueldo". The reject and void dialogs of a payment say, for a salary advance, that it is cancelled (`confirm.reject.messageSalary`, `confirm.void.messageSalary`, chosen by `confirmMessageKey`).
- 2026-12-19, TRE-1 stage 5: the demo's salary advance is a Q300.00 cheque for the first employee the window offers on the load's date, discounted at the month's end, skipped (not failed) when the window offers none or refuses.
- 2026-12-20, rebase onto RUN-2 (8e5a19c2): the migration is re-stamped (060800, then 061200, 061400, finally the coordinator's plan: ASOC S5 061000 merged, HR-2 061100 and 061200, RUN-3 061500, HR-4 061600) `V20261219061700__pay_salary_advance` (was `090000`; no earlier migration of main restates `advance_guard`, `advance_balance`, `advance_agrees`, `supplier_payment_lines_agree` or `supplier_payment_guard`, so the restated texts stand). RUN-2's advance book check (BR-PRL-056, `PayrollAdvanceLedger`) needs no change: it sums the debit less credit of the entries of payroll's own payments (`payroll_payment`, the closed run's entry, the zero lot's entry) on each account, and a salary advance's payment is an employee payment, never one of those entries; this rests on reading the code; TC-PAY-071-14 covers only that the ledger's employee and account reads hold nothing for a paid advance (with no payroll advance run the books are not computed), so a payroll-side case with both an `ANTICIPO` run and a salary advance on one account is not tested and belongs to RUN-4. Obligation of RUN-4 (not built here): the recovery of a `DESCONTAR` advance credits `ADVANCES` inside a run's entry, so RUN-4 must give it its own concept (not `ANTICIPO_APLICADO`) and subtract it from the figure the books are compared with (or exclude that line from `books`), per account; otherwise the first run that recovers one trips `PRL_ADVANCE_UNRECONCILED`. `PENDING_MOVEMENT` in the window stays HR-1 stage 4 (T-PRL-HR.md lists it as theirs); T-TRE adds nothing.
- 2026-12-20, advisor review of 25507751: (1) TC-PAY-071-15 shows a salary advance refused (`422 PAY_ADVANCE_NOT_ALLOWED`, reason `KIND`) by an expense report, a supplier invoice and a refund, each already refused in the service; the database side stays `advance_agrees` (an expense report, an invoice application or a refund of a `SUELDO` advance never reaches a state it accepts). (2) Segregation of duties: the engine refuses the preparer's approval (`APR_SEGREGATION_OF_DUTIES`), `refuseVoidByAuthor` the recorder's void (`JRN_VOID_BY_AUTHOR`, no ADMIN exemption) and `supplier_payment_guard` the database's (`voided_by = created_by`), all on the one employee payment of the advance; TC-PAY-071-16 covers each, with the owner's SQL for the database. (3) TC-PAY-071-17 pays a salary advance on the `ADVANCES` account, then a payroll `ANTICIPO` run whose cut names that account and its settlement, paid with no `PRL_ADVANCE_UNRECONCILED`. (4) A void of a `DIFERIR` advance is answered by the service (it releases the deferral first, TC-PAY-064-02), never by the database's refusal, and BR-PAY-054 is Draft, so no conflict row is opened for the database's stricter line. (5) Routes today: the lot payment calls `settle` and the payment's void `unsettle`; a run's discard and void call `release`; no route calls `open` or `decide` yet (RUN-4). The guard therefore changes a live decision only in a draft run (TC-PAY-071-11); a release and a settlement stay free of the run's state, as they run after it left its draft. RUN-4 restates the guard if it needs more.
