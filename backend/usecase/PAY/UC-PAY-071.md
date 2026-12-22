### UC-PAY-071: Prepare an extraordinary salary advance

**Goal:** The treasurer records an advance of salary to an employee and prepares its payment in one step, for another person to approve; payroll recovers it at the month's settlement (BR-PAY-054).

**Description:** Designed 2026-12-19 (T-TRE, V338:Q16 a); built 2026-12-19 (stage 1 the payroll seam, stage 2 this use case, the migration `pay_salary_advance`, `SalaryAdvanceService`, `JdbcSalaryAdvances`). One call writes an advance of kind `SUELDO` (an employee's, with a `discountDate`) and the employee payment that pays it, as UC-PAY-060 does for existing advances. Body `{ employeeId, branchId, bankAccountId, method (CHEQUE, ACH, ELECTRONICO), reference?, advanceDate, discountDate, amount, purpose? }`: `amount` is integer cents, `purpose` defaults to "Anticipo extraordinario de sueldo", `paymentDate` is `advanceDate`, and `reference` is the cheque number (cheque) or the bank reference (optional for a transfer, completed later by UC-PAY-072). The employee must be eligible on `advanceDate` according to `payroll.api.SalaryAdvanceWindow.check` (BR-PAY-053); `advanceDate` is not after today and `discountDate` is on or after it and at most a year later. **Lock order:** the employee (`Employees.lock`); the branch `FOR SHARE`; payroll's window read (no lock); the bank `FOR SHARE`; the cheque check; `BankReferences.claim`; the `ANT` counter; the `PAG` counter; `Approvals.submit`; the inserts. The payment is approved, rejected and voided by UC-PAY-062, UC-PAY-063 and UC-PAY-064, which re-check the window and the dates at approval and cancel the advance on a rejection or a void (stage 2).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Anticipo de sueldo" on "Pagos a empleados", or "Emitir cheque" / "Registrar transferencia" on payroll's "Lotes de pago" |

**Preconditions:** Permission `payment.prepare` (no `advance.create` is needed); the user is not the employee paid.

**Postconditions (Success):** An advance `SUELDO` `PENDIENTE_PAGO` (`AEM-YYYY-NNNNNN` since revision UX-17, `ANT-YYYY-NNNNNN` before) and an employee payment `PENDIENTE_APROBACION` (`PAG-YYYY-NNNNNN`) holding that one line, with its approval round; the cheque or the reference claimed in the registry; `audit_event` `advance.create` (kind `SUELDO`) and `supplier_payment.prepare` in the same transaction.

**Rules:** BR-PAY-053, BR-PAY-044, BR-PAY-042, BR-PAY-020, BR-APR-001, BR-NUM-002, BR-NUM-004, BR-TRE-018

**Revision UX-17 (designed 2026-12-21; BR-NUM-004; backend built 2026-12-21; the split is the user's answer, BR-NUM-004 Confirmed):** a salary advance (kind `SUELDO`) is an employee's advance and takes its number from `AEM`, `AEM-YYYY-NNNNNN` (step 6 takes the `AEM` and `PAG` numbers); `ANT` stays the supplier's and the import's. TC-PAY-071-01 and -13 read the new prefix at the build. Provisional: placing `SUELDO` with the employees' kind is Claude's recommendation (user pre-authorised 2026-12-21).


**Prototype:** V338 `salaryAdvance`, `salaryInputs`, `salaryCheck` (ASTRA338 L27738-27789), the note of the form (L27811) and its return to the batches (L28066).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the employee among those UC-PAY-073 offers, the bank account, the medium, the dates and the amount; confirms |
| 2 | Web | Sends `POST /api/v1/salary-advances` with `Idempotency-Key` |
| 3 | System | Checks `payment.prepare`; validates the body (E2); locks the employee (E3) |
| 4 | System | Asks `SalaryAdvanceWindow.check(employeeId, advanceDate)` (E-ELIG); checks the dates (E2), the payee is not the user (E9) |
| 5 | System | Checks the bank (E4), the destination (E6), the cheque (E7) and the system account (E8) |
| 6 | System | Takes the `ANT` and `PAG` numbers, submits the round, writes the advance and the payment with its one line, audits |
| 7 | System | Answers `201` with the employee payment (UC-PAY-061) |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.prepare`). **E2: Invalid body** `VALIDATION_FAILED`: `REQUIRED`, `OUT_OF_RANGE` (`advanceDate` after today, `discountDate` before `advanceDate` or more than a year after it, `amount` not positive), `INVALID_FORMAT`, `UNKNOWN_FIELD`. **E3: The employee is not active** `PAY_EMPLOYEE_NOT_ACTIVE` (BR-PAY-044). **E-ELIG: Not eligible** `PAY_SALARY_ADVANCE_NOT_ELIGIBLE` (422), `params.reason` the window's (`NO_FILE`, `FILE_NOT_ACTIVE`, `HIRED_AFTER`, `MONTH_IN_PROCESS`, `PENDING_MOVEMENT`) (BR-PAY-053). **E4: The destination is not verified** `PAY_BANK_NOT_VERIFIED` (BR-PAY-042). **E6: Destination bank** `PAY_DESTINATION_BANK` (BR-PAY-042). **E7: Cheque in use** `PAY_CHEQUE_DUPLICATE` (BR-PAY-020). **E8: No system account** `PAY_SYSTEM_ACCOUNT_MISSING` (the role `ADVANCES`). **E9: The payee prepares** `PAY_SALARY_ADVANCE_OWN` (422) (BR-PAY-053). **E10: Method** `VALIDATION_FAILED` `NOT_ALLOWED_VALUE` on `method` (the convention of UC-PAY-060): BancaSAT, a legacy transfer, an order, an import or a third party are not allowed (BR-PAY-053). **E11: Unknown** [api] `VALIDATION_FAILED` `REFERENCE_NOT_FOUND` on `employeeId`, `branchId` or `bankAccountId` (another tenant's, as UC-PAY-060), `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`.

#### Alternative Flows

**A1: Replay:** the same `Idempotency-Key` and body answer the first response; nothing is written twice.

#### API Endpoint

`POST /api/v1/salary-advances` (`prepareSalaryAdvance`): synchronous; **`Idempotency-Key` required**; no `If-Match`; answers `201` with `Location` of the payment.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_EMPLOYEE_NOT_ACTIVE` (422), `PAY_SALARY_ADVANCE_NOT_ELIGIBLE` (422), `PAY_SALARY_ADVANCE_OWN` (422), `PAY_BANK_NOT_VERIFIED` (422), `PAY_DESTINATION_BANK` (422), `PAY_CHEQUE_DUPLICATE` (409), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401). The two `PAY_SALARY_ADVANCE_*` codes are in `backend/ERROR_CODES.md` and `PayCodes`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-071-01 | An eligible employee's advance is prepared | An employee with an active file; a verified bank | `POST /api/v1/salary-advances` | `201`, the payment pending approval | the advance `SUELDO` `PENDIENTE_PAGO` with `discountDate`, one line, the numbers, `advance.create` and `supplier_payment.prepare` events with the actor | api |
| TC-PAY-071-02 | Each reason of the window | An employee with no file; a `BAJA`; hired after the date; the month's closing run past `BORRADOR` | The call on each | `422 PAY_SALARY_ADVANCE_NOT_ELIGIBLE` | `reason` of each; nothing written | api |
| TC-PAY-071-03 | Dates, validation and isolation | The employee of TC-PAY-071-01; another tenant's employee | A date after today; a discount date before the advance date or over a year after it; a zero amount; an unknown field; another tenant's ids | `400`s | field errors; nothing written | api |
| TC-PAY-071-04 | The method | An eligible employee | `BANCASAT`, a legacy transfer, `ACH` and `CHEQUE` with and without a reference | `400` for the three not allowed (and a cheque with no reference); `422 PAY_BANK_NOT_VERIFIED` for a transfer to an unverified employee; `201` for the cheque | the registry claims the cheque or the reference | api |
| TC-PAY-071-05 | One line alone | A prepared salary advance | Another employee payment naming its advance (UC-PAY-060) | `422 PAY_ADVANCE_NOT_ALLOWED` `reason` `KIND` | the payment holds the one line | api |
| TC-PAY-071-06 | Idempotency | The call of TC-PAY-071-01 | The same call twice; the same key with another body | the same `201`; `422 IDEMPOTENCY_KEY_REUSED` | one advance, one payment | api |
| TC-PAY-071-07 | `decide` through the interface | A paid `SUELDO` advance, confirmed and due, and a draft run inserted by owner SQL | `SalaryAdvances.decide` with `DESCONTAR`, then `DIFERIR` with a reason, then an advance not due | the decisions written; the refusals `NOT_DUE`, `NOT_CONFIRMED` | `open` shows the decision; an advance left out loses its row | api |
| TC-PAY-071-08 | `release` through the interface | A `DIFERIR` and a `DESCONTAR` decision | `SalaryAdvances.release` | both `LIBERADA` | the advance is offered again | api |
| TC-PAY-071-09 | `settle` through the interface | A `DESCONTAR` decision and a `DIFERIR` of the same run | `SalaryAdvances.settle` with an entry id | the advance `LIQUIDADO`, the decision `LIQUIDADA`, the deferral released | `salary_advance.settle` event | api |
| TC-PAY-071-10 | `unsettle` through the interface | The settled advance | `SalaryAdvances.unsettle` with the entry id | the advance `PAGADO` again, the decision `VIGENTE` | `salary_advance.unsettle` event | api |
| TC-PAY-071-11 | The database refuses a second claim | A `DESCONTAR` decision `VIGENTE` | Owner SQL: a second `DESCONTAR` of another run | refused by `salary_advance_decision_claim_uq` | message | api |
| TC-PAY-071-12 | On screen: prepare and have it approved | A treasurer, a finance manager, an eligible employee | "Anticipo de sueldo" on "Pagos a empleados"; the finance manager approves | the payment `CONTABILIZADO`, the advance `PAGADO` | the discount date, the entry's link, the panel on the payment's page | e2e |
| TC-PAY-071-13 | The employee paid is not the preparer or the approver | The user linked to the employee | The call; the approval | `422 PAY_SALARY_ADVANCE_OWN` each | nothing written | api |
| TC-PAY-071-14 | A paid salary advance is outside the run advance book | A salary advance posted to the `ADVANCES` account | `GET /api/v1/payroll/advances?month=` (UC-PRL-084) | no employee and no account: the book reads the entries of payroll's own payments, never this payment's (BR-PRL-056) | none | api |
| TC-PAY-071-15 | A salary advance is applied by no expense report, no supplier invoice and refunded by no one | A paid salary advance | The call of each: UC-PAY-043's report of that advance, UC-PAY-003's invoice naming it, UC-PAY-033's refund of it | `422 PAY_ADVANCE_NOT_ALLOWED`, `params.reason` `KIND`, each | nothing written | api |
| TC-PAY-071-16 | The preparer of the payment neither approves nor voids it, whatever they may do | One person holding `payment.prepare`, `payment.approve` and `payment.void` (as ADMIN does) | They prepare the advance, approve it; another approves, they void it; owner SQL voids it as its preparer | `422 APR_SEGREGATION_OF_DUTIES` on the approval; `422 JRN_VOID_BY_AUTHOR` on the void; the database refuses `voided_by = created_by` (`supplier_payment_guard`, BR-APR-007) | the payment stays `PENDIENTE_APROBACION`, then `CONTABILIZADO`; another person's void cancels the advance | api |
| TC-PAY-071-17 | A paid salary advance and a run's advance on one account both reconcile | A paid salary advance on the `ADVANCES` account; a payroll `ANTICIPO` run whose cut names that account, paid, and the month's settlement | The settlement's payment (BR-PRL-056) | paid, with no `PRL_ADVANCE_UNRECONCILED`; the ledger (UC-PRL-084) holds that account reconciled with payroll's own figures; the account's posted balance exceeds them by exactly the salary advance | none | api |

#### Implementation Status

Built 2026-12-19 by T-TRE stage 2: `SalaryAdvanceController`, `SalaryAdvanceService`, `SalaryAdvanceStates`, `JdbcSalaryAdvances` (`payroll.api.SalaryAdvances`) and `SalaryAdvanceApiTest` (TC-PAY-071-01..11, 13, TC-PAY-073-02, TC-PAY-062-03, TC-PAY-063-03, TC-PAY-064-02) in `purchasing`; the migration `V20261219061700__pay_salary_advance`. Web built 2026-12-19 by stage 4 (`SalaryAdvanceFormPage` at `/compras/pagos-empleados/anticipo-sueldo`, the button "Anticipo de sueldo" on "Pagos a empleados", the panel "Anticipo de sueldo" on the payment's page, the tag "Sueldo" in "Anticipos a empleados"; e2e TC-PAY-071-12 in `web/e2e/pay.salary-advances.spec.ts`). Not built: payroll's band "Anticipos extraordinarios de sueldo" and its buttons on "Lotes de pago" (the page is T-PRL-RUN's RUN-1; `?medio=` and `desde=lotes` are read by the form already). Not covered by a test here: an `ACH` or `ELECTRONICO` advance to an employee with verified bank details (no fixture sets an employee's `bank_code`, so the destination check answers `UNKNOWN`); stage 3's tests cover it with a hand-written bank code.
