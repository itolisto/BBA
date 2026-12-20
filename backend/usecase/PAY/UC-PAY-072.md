### UC-PAY-072: Complete an employee payment's bank reference

**Goal:** The treasurer or the accountant gives, once a transfer payment to an employee is posted, the reference the bank answered, or corrects it until it is frozen.

**Description:** Designed 2026-12-19 (T-TRE, C-TRE-1); built 2026-12-19 by stage 3. The employee payment's counterpart of UC-PAY-025: sets or changes the bank reference (1 to 40 letters, digits, dashes, slashes and spaces) of a `CONTABILIZADO` employee payment by `ACH` or `ELECTRONICO` that pays a `SUELDO` advance, claimed in the registry (`treasury.api.BankReferences`, BR-TRE-018). It is **frozen** (`PAY_REFERENCE_FROZEN`) for the two causes of BR-PAY-029 and BR-PAY-054: the payment's entry was matched in a bank reconciliation, or the advance has a `DESCONTAR` decision that is `VIGENTE` or `LIQUIDADA` (`reason` `PAYROLL`). A transfer advance is offered to payroll only once its reference is recorded (BR-PAY-054). Any other employee payment keeps UC-PAY-025's order. **Lock order:** the payment `FOR NO KEY UPDATE`; then its advance `FOR NO KEY UPDATE`; then the claim read under it; then the entry (`Postings.lockEntry`); then the registry. Locking the advance means a `decide` that has not committed cannot slip past.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant |
| Trigger | "Completar referencia bancaria" on the posted payment's page |

**Preconditions:** Permissions `payment.read` and `payment_reference.update`; the payment is `CONTABILIZADO`, by `ACH` or `ELECTRONICO`, of a `SUELDO` advance.

**Postconditions (Success):** The reference, its key, `reference_set_at` and `reference_set_by` set, `version` one higher; the registry's row of the old reference released and one of the new claimed; an `audit_event` `supplier_payment.reference`.

**Rules:** BR-PAY-029, BR-PAY-054, BR-TRE-018

**Prototype:** V338 (ASTRA338 L28065: the reference is frozen once the advance is recorded in the payroll).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Completar referencia bancaria"; types the reference; confirms |
| 2 | Web | Sends `PATCH /api/v1/employee-payments/{id}/bank-reference` with `{ "reference": "…" }` and `If-Match` |
| 3 | System | Checks the permissions; validates the body; locks the payment, then its advance; checks the status, the method and the version |
| 4 | System | Refuses when payroll holds a claim (E5, `reason` `PAYROLL`); locks the entry and refuses when it is matched (E5, `reason` `RECONCILED`) |
| 5 | System | Claims the reference on the payment's bank account (E6), releasing the old one; writes it; audits |
| 6 | System | Answers `200` with the payment (UC-PAY-061) and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`. **E2: Invalid body** `VALIDATION_FAILED`. **E3: Wrong status** `PAY_PAYMENT_STATUS_INVALID` (409). **E4: Stale version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`. **E5: Frozen** `PAY_REFERENCE_FROZEN` (409) with `params.reason` `RECONCILED` or `PAYROLL` (BR-PAY-029, BR-PAY-054). **E6: Duplicate** `TRE_REFERENCE_DUPLICATE` (BR-TRE-018). **E7: Method** `PAY_REFERENCE_METHOD`: a cheque, or a payment that is not of a salary advance.

#### API Endpoint

`PATCH /api/v1/employee-payments/{id}/bank-reference` (`updateEmployeePaymentBankReference`): synchronous. **`If-Match` required.** Body `{ "reference": "ACH-20270112-0041" }`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_PAYMENT_STATUS_INVALID` (409), `PAY_REFERENCE_FROZEN` (409), `TRE_REFERENCE_DUPLICATE` (409), `PAY_REFERENCE_METHOD` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401). `PAY_REFERENCE_FROZEN` carries `reason` `RECONCILED` or `PAYROLL` (with `document`, the run's number, for `PAYROLL`).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-072-01 | Complete and change | A posted `ACH` salary-advance payment with no reference | Set R1; change to R2 | `200` each | `reference_set_by`, the registry's rows, one `supplier_payment.reference` event each | api |
| TC-PAY-072-02 | Frozen by the reconciliation | The payment's entry matched | Change the reference | `409 PAY_REFERENCE_FROZEN` `reason` `RECONCILED` | unchanged | api |
| TC-PAY-072-03 | Frozen by payroll | A `DESCONTAR` decision `VIGENTE` on the advance | Change the reference | `409 PAY_REFERENCE_FROZEN` `reason` `PAYROLL` | unchanged; allowed again once the decision is released | api |
| TC-PAY-072-04 | On screen: complete the reference | A posted transfer salary advance | "Completar referencia bancaria" on the payment's page | the page shows it; the advance is offered to payroll | the panel's state | e2e |

#### Implementation Status

Built 2026-12-19 by T-TRE stage 3: `EmployeePaymentController.reference`, `EmployeePaymentService.setReference` (the payment, its advance `FOR NO KEY UPDATE`, the claim read, the entry, the registry; audit `supplier_payment.reference`) and the migration's `supplier_payment_guard` (stage 2) that freezes the reference while a `DESCONTAR` decision is live; tests TC-PAY-072-01..03 in `SalaryAdvanceApiTest`. Web built 2026-12-19 by stage 4 (`SalaryAdvanceReferenceDialog`, opened from the payment's panel; e2e TC-PAY-072-04 in `web/e2e/pay.salary-advances.spec.ts`). The transfer needs an employee whose bank code is known (`employee.bank_code`, which no endpoint sets yet): seed 160 gives it to the two verified demo employees. Deviation from UC-PAY-025: no `lot` field (a salary advance's payment has none).
