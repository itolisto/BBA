### UC-SAL-056: Apply RR.HH.'s return: one receipt per associate

**Goal:** Another person than the one who emitted the batch confirms the money RR.HH. paid and applies the return: each associate's invoices are collected by a receipt in the bank account, the books show it and the arrears are what RR.HH. did not deduct.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-048, BR-SAL-017..019, BR-JRN-016, BR-TRE-018, BR-APR-007; V270's "Aplicar pago", L28882-L28888, `registrarCobro` L8999-L9035; R-36). One bank deposit of RR.HH. is the batch's one reference, claimed **once** by the batch as `STORE_CREDIT_BATCH` / `TRANSFERENCIA` on the chosen bank account (the user's decision "T-AR batch reference"); the receipts claim no reference of their own. In one transaction, for each associate with an amount in the loaded return (UC-SAL-055), in customer-code order, it records a receipt `TRANSFERENCIA` into that bank account, dated the pay date, applied to the associate's invoices as the return was allocated (oldest due first, AB and SO added per invoice) and posted exactly as UC-SAL-009 posts a receipt (BR-SAL-019, BR-JRN-016: the credit lines copy each sale's receivable line). The receipts point at the batch (`receipt.store_credit_batch_id`) and their recorder is the person who applies. The batch becomes `APLICADA`; **there is no undo** (R-36, "undo"): a wrong application is corrected by voiding the receipts one by one (UC-SAL-010, BR-APR-007 applying to each). Always on since slice A3 (the switch is removed, UC-SAL-053). Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Treasurer or finance manager (`store_credit.post`) |
| Trigger | "Aplicar pago" on an emitted batch with a loaded return: fills the reference, the pay date, the bank account and the amount received; confirms |

**Preconditions:** Permissions `store_credit.post` and `bank.read` (the bank form of BR-SAL-018; `bank.read` is checked by the first receipt, after the checks of Steps 4 and 5). The batch is `EMITIDA` with a return loaded. The user is not the one who emitted the batch (an administrator who emitted it is refused too, E3).

**Postconditions (Success):**

- The batch `APLICADA` with `reference`, `pay_date`, `bank_account_id`, `received`, `applied_by` and `applied_at`, its `version` one higher.
- One receipt per associate with an allocated amount (A3 for more than 50 invoices): `CONTABILIZADO`, `TRANSFERENCIA`, `receipt_date` the pay date, the next `REC` number of that date's year, its `reference` the batch's (shown, never claimed), `store_credit_batch_id`, its recorder (`created_by`) the applier, its applications naming the invoices, its `notes` "Planilla de descuentos {month}", and its entry `IN` posted as UC-SAL-009's; the bank account's `has_movements` set.
- `store_credit_application` rows `(batch_id, line_no, receipt_id, amount)`: the history of what each line collected, kept even if a receipt is voided later (UC-SAL-010 A4).
- The batch's reference claimed in the bank reference registry; the invoices' balances and the customers' balances lower by the applications (the balance trigger).
- `audit_event` `store_credit_batch.apply` (INFO) with the month, the reference, the pay date, the amount received and the number of receipts; and, per receipt, the `receipt.record` of UC-SAL-009.

**Rules:** BR-SAL-048, BR-SAL-017, BR-SAL-018, BR-SAL-019, BR-JRN-016, BR-TRE-018, BR-APR-007, BR-APR-005

**Prototype:** V270 `PlanillaBBA`: "Aplicar pago" with reference, pay date, bank account and received (L29214-L29216; checks L28882-L28888); `registrarCobro` L8999-L9035 for the receipt. V270 lets a holder of `payment.prepare`, `invoice.post` or `journal.post` apply (L29107); ours requires `store_credit.post`. Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

**Lock order:** the batch `FOR NO KEY UPDATE` → per associate in customer-code order the receipt's own order, UC-SAL-009's (the sales of its lines, the customer, the bank account, the `REC` counter, `Postings.post`; `backend/CLAUDE.md`, "Lock orders") → the reference's claim, once, after the last receipt. The bank account is taken inside each receipt as for an ordinary one, so an apply and an ordinary receipt into the same account lock in the same order.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the emitted batch, whose return is loaded (UC-SAL-055); "Aplicar pago": Referencia (RR.HH.'s transfer), Fecha de pago (today by default), Cuenta bancaria (active accounts in GTQ), Monto recibido; confirms. The dialog shows the file's total and the shortfall |
| 2 | Web | Sends `POST /api/v1/store-credit-batches/{id}/apply` with `If-Match` (the batch's version), an `Idempotency-Key` and `{ reference, payDate, bankAccountId, received }` |
| 3 | System | Checks the permission `store_credit.post` (E1) and validates the body (E7): `reference` 1 to 40 of `[A-Za-z0-9-/ ]` trimmed, `payDate` an ISO date, `bankAccountId`, `received` an integer from 1 |
| 4 | System | In one transaction: locks the batch, checks it is `EMITIDA` (E2), the version (E12) and that the user is not its emitter (E3, also checked by the database); reads the return and its allocation |
| 5 | System | Checks `received` equals the return's total (E4: with no return, or a return of 0, the file's total is 0) and the pay date (E5): not before the latest of the batch month's 1st and the latest sale date among the batch's lines, and not after today in Guatemala. The batch's lines are not read for holds again (the return's load did, UC-SAL-055 E4) |
| 6 | System | Per associate with an allocated amount, in customer-code order, in chunks of 50 invoices (A3), records the receipt through UC-SAL-009's recorder (`bank.read`, E1; the bank account: the company's, active, in GTQ, on the same ledger account, E10; the sales and the customer locked; each application checked as UC-SAL-009 checks it; E8) with the form `TRANSFERENCIA` into the chosen bank account, dated the pay date, the batch's reference shown and **not claimed**, the amount the sum of its applications and the batch's id |
| 7 | System | For each receipt takes the next `REC` number of the pay date's year, posts the entry through `Postings.post` with UC-SAL-009's checks (period open, accounts active, the dimensions each line requires; the copied credit lines exempt, BR-JRN-016; E11), inserts the receipt `CONTABILIZADO` with its applications per invoice, its `audit_event` `receipt.record`, and the `store_credit_application` rows of the lines it paid |
| 8 | System | Claims the reference once in the registry (`BankReferences`, kind `TRANSFERENCIA`, document type `STORE_CREDIT_BATCH`, the bank account), compared by BR-PAY-016's key; a reference already live on that account ends the transaction in E9 and nothing is saved |
| 9 | System | Sets the batch `APLICADA` with its reference, pay date, bank account, `received`, who applied and when, raising its version by 1 |
| 10 | System | The deferred agreement is checked at commit: each receipt's applications per sale equal its `receipt_application` rows and the applications add up to `received`; inserts the `audit_event` `store_credit_batch.apply`; stores the answer for the `Idempotency-Key`. Commits |
| 11 | System | Answers `200` with the batch as UC-SAL-052 shows it (with its receipts) and the new `ETag` |
| 12 | Web | Shows "Se aplicó el pago: {n} cobros por {Q}." and the batch with its receipts, each a link |

#### Error Flows

**E1: No permission** (at Step 3, or Step 6 for the second) `AUTH_FORBIDDEN` (BR-APR-005, BR-SAL-018): `403` with `params.permission` = `store_credit.post`, or `bank.read` for a user who holds the first only (nothing is saved).

**E2: The batch is not open** (at Step 4) `SAL_STORE_CREDIT_STATUS_INVALID` (BR-SAL-048): `409` with `params.status` (`APLICADA`: a second apply, or one that lost a race).

**E3: The emitter cannot apply** (at Step 4) `SAL_STORE_CREDIT_EMITTER_NOT_APPLY` (BR-SAL-048, R-36): `403`; the administrator who emitted is refused as well, and the database's check `applied_by <> emitted_by` refuses it whoever writes.

**E4: The total does not match** (at Step 5) `SAL_STORE_CREDIT_TOTAL_MISMATCH` (BR-SAL-048): `422` with `params.file` (the return's total, cents; 0 with no return) and `params.received`.

**E5: The pay date does not fit** (at Step 5) `SAL_STORE_CREDIT_PAY_DATE_INVALID` (BR-SAL-048): `422` with `params.min` (the latest of the month's 1st and the latest sale date among the batch's lines, ISO) and `params.max` (today in Guatemala, ISO). A period that is missing or closed is E11, as for any receipt.

**E6: Retired** (slice A3, 2026-12-15; the id is never reused): the batch's switch is removed, so `SAL_STORE_CREDIT_BATCH_OFF` (retired, never reused) is never answered.

**E7: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-048, BR-SAL-018): a `reference` empty, over 40 characters or with other characters, a `payDate` that is not a date, a missing or malformed `bankAccountId`, a `received` that is not a whole number from 1, an unknown field: `400` with `fieldErrors`.

**E8: An invoice that cannot be collected** (at Step 6) UC-SAL-009's refusals of an application (`SAL_SALE_NOT_COLLECTABLE`, an application above the invoice's balance and the like): nothing is saved. Before the first receipt the application reads the holds again as the load of the return does (UC-SAL-055 E4): an invoice of the batch held since the load (an outside receipt, a credit note) answers `409 SAL_STORE_CREDIT_INVOICE_CHANGED` with `params.sale`, and nothing is saved.

**E9: The reference is already used** (at Step 8) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018): `409` with the holder's type and id, on that bank account.

**E10: The bank account cannot be used** (at Step 6, by the first receipt) `VALIDATION_FAILED` (BR-SAL-018, BR-TRE-008): `400` with `fieldErrors` on `bankAccountId` (not the company's, inactive, not in GTQ, changed ledger account).

**E11: The posting is refused** (at Step 7) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013): as UC-SAL-009 E9; nothing is saved, no receipt, no claim, no number taken.

**E12: Stale or missing version** (at Steps 2 and 4) [api] `VERSION_CONFLICT` (`412` with `params.current`; the return was loaded again meanwhile), `VERSION_REQUIRED` (`428`, before the body is read).

**E13: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`.

**E14: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND`: `404` for an unknown id or another company's (ADR-0004).

**E15: Waited too long for a lock** (at Steps 4 to 8) [api] `SERVICE_UNAVAILABLE`.

#### Alternative Flows

**A1: A shortfall** (at Step 6) (BR-SAL-048): RR.HH. returned less than it was sent; the receipts collect what was returned and the rest stays due, applied to nothing, as arrears in the next preview (UC-SAL-050), oldest first. An associate whose row is 0 or missing gets no receipt.

**A2: One reference, many receipts** (at Step 8) (BR-TRE-018): the batch holds the one claim; each receipt shows the same `reference` but claims none, so voiding a receipt releases nothing and the reference stays used by the batch (UC-SAL-010 A4).

**A3: More than 50 invoices of one associate** (at Step 6) (BR-SAL-017): a receipt applies at most 50 sales (`receipt_application_count_ck`), so an associate with more is paid by as many receipts as needed, 50 invoices each, in the order of the invoices' ids (provisional call "T-AR A2 calls", the exception to "one receipt per associate").

**A4: Why the emitter is refused** (at Step 4, E3) (R-36): the person who generated the file cannot confirm its money; the temptation is the one BR-APR-007 closes for the receipt itself. The application is also not offered to them on the web.

**A5: The database keeps the application** (at Step 9) [api]: the check `applied_by <> emitted_by`; a batch leaving `EMITIDA` only with its reference, pay date, bank account, amount, who and when; applications written only at that change; the deferred agreement (each receipt's applications per sale equal its `receipt_application`, their total equals `received`); a receipt naming a batch only while the batch is `EMITIDA` (the application writes it before the change of state); and UC-SAL-009 A7's guards. TC-SAL-056-05 breaks the first, and TC-SAL-056-12 the rest as the owner role.

#### API Endpoint

`POST /api/v1/store-credit-batches/{id}/apply`: synchronous, one transaction for a few hundred receipts (a company has a few hundred associates; each posting is UC-SAL-009's; the volume is measured in the build and, if it does not fit the 10-second budget of an ordinary request, the endpoint becomes a job in a later change, the contract of the body unchanged). **`If-Match` required** (the batch's version), **`Idempotency-Key` required** (it records receipts, takes numbers and posts entries: a retry must not apply twice).

**Body:** `reference` (1 to 40 of `[A-Za-z0-9-/ ]`, trimmed), `payDate` (`YYYY-MM-DD`), `bankAccountId`, `received` (cents, the deposit RR.HH. made).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reference": "TRF-77120", "payDate": "2027-02-05", "bankAccountId": "0193c3b0-2b00-7a10-8c01-0000000000b1", "received": 173334 }
```

**Sample Response** `200`, `ETag: "3"`: UC-SAL-052's sample with `status` `APLICADA`, the `reference`, `payDate`, `bankAccountId`, `received`, `appliedBy`, `appliedAt`, each line's `allocated` as paid and `receipts` `[ { "receiptId": "0193…", "number": "REC-2027-000002", "customerId": "0193…", "amount": 173334, "status": "CONTABILIZADO" } ]`.

**Error codes:** `SAL_STORE_CREDIT_STATUS_INVALID` (409), `SAL_STORE_CREDIT_EMITTER_NOT_APPLY` (403), `SAL_STORE_CREDIT_PAY_DATE_INVALID` (422), `SAL_STORE_CREDIT_TOTAL_MISMATCH` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `TRE_REFERENCE_DUPLICATE` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

**Fixture of the e2e cases:** a `SOCIO` credit sale is first due the month after its date, a pay date cannot be after today and a sale may be back-dated only 5 days (BR-SAL-008), so the spec needs a certified `SOCIO` credit sale dated in an earlier open month, which the seed `190_demo_store_credit_sale.sql` (to be written in stage 3, under the demo seeds) provides: one invented associate (`DEMO-0001`) with its sale and entries. How the e2e stack loads it is unverified, and the receipt counts of the other e2e specs are unverified until then.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-056-01 | Another user loads the return and applies it: receipts and entries on screen | The seed's sale; the commercial manager emitted the batch of the month after it (UC-SAL-053) | The commercial manager downloads the file, writes the associate's amounts in `H` and `I` and loads it (UC-SAL-055); the treasurer opens the batch, "Aplicar pago": reference, pay date, bank account, the file's total; confirms | The message "Se aplicó el pago: 1 cobros por {Q}."; the batch `APLICADA` with its receipt as a link | The receipt `TRANSFERENCIA` in the bank account naming the sale; its entry `IN` posted (Dr bank, Cr the sale's receivable); the sale's balance lower; the associate's customer page shows the receipt; the batch's reference is not claimed by the receipt | e2e |
| TC-SAL-056-02 | The emitter cannot apply | An emitted batch with a loaded return; the administrator who emitted it | The administrator opens the batch and tries "Aplicar pago" | The action is disabled with "Quien generó la planilla no puede aplicar el pago"; the API answers `403` | `SAL_STORE_CREDIT_EMITTER_NOT_APPLY`; the batch stays `EMITIDA` | e2e |
| TC-SAL-056-03 | The receipts and the applications (BR-SAL-048, BR-SAL-019, BR-JRN-016; with TC-SAL-055-01) | A batch sending `DEMO-T001` (AB 100000, SO 10000) and `DEMO-T002` (AB 20000); a return of 100000 and 5000, and 20000; the applier holds `store_credit.post` and `bank.read` | `POST` with the return's total 125000 | `200`, `status` `APLICADA` | Two receipts `CONTABILIZADO` `TRANSFERENCIA` of 20000 and 105000 pointing at the batch; `store_credit_application` rows AB 100000 and SO 5000 for the first associate (the oldest Souvenirs instalment is paid, the next stays arrears); the customers' balances 35000 and 0; one `bank_reference` row, of the batch; a second apply and a second return answer `409 SAL_STORE_CREDIT_STATUS_INVALID` | api |
| TC-SAL-056-04 | A shortfall stays arrears, and an associate who returned nothing gets no receipt (A1, BR-SAL-048) | An emitted batch; a return with `DEMO-T001` 100000 and 0 and `DEMO-T002` 0 and 0 | `POST` the application with `received` 100000; then the clock a month later and `GET` the preview | `200` | One receipt (the first associate's, 100000) and one application; the balances are 40000 and 20000; the audit counts one receipt; the next preview sends the second associate's Abarrotes 20000 as arrears and the first associate's Souvenirs 20000 with arrears 10000 (total 40000) | api |
| TC-SAL-056-05 | The emitter is refused (E3, A4, R-36) | The emitter holds `store_credit.prepare` and `store_credit.post`; the return is loaded | `POST` by the emitter; as the owner role, an `UPDATE` setting the batch `APLICADA` with `applied_by` equal to `emitted_by` | `403 SAL_STORE_CREDIT_EMITTER_NOT_APPLY`; refused by `store_credit_batch_segregation_ck` | No receipt saved | api |
| TC-SAL-056-06 | The total (E4) | A batch with no return; then the return loaded, totalling 130000 | `POST` with `received` 1; 129999; 130001 | `422 SAL_STORE_CREDIT_TOTAL_MISMATCH` ×3 | `params.file` 0 for the first and 130000 for the second | api |
| TC-SAL-056-07 | The pay date, the permission and a good application (E5, E1) | The same batch, the return loaded, the clock in the month after the sales | `payDate` tomorrow; three months back; the same body by a user without `store_credit.post`; then `reference` `T-88` and today | `422 SAL_STORE_CREDIT_PAY_DATE_INVALID` ×2; `403 AUTH_FORBIDDEN`; `200` | No batch stays `EMITIDA` | api |
| TC-SAL-056-08 | A second application is refused whatever its key and its version (E1, A2) | A batch applied | `POST` again with another key; with `If-Match` 99 and another total | `409 SAL_STORE_CREDIT_STATUS_INVALID` | `params.status` `APLICADA`; the state answers before the version, the emitter and the total; the version, the receipts, the counter, the batch's one bank reference and its one audit event stand; no switch exists (E5 retired) | api |
| TC-SAL-056-09 | The deposit's reference: a live receipt's, another account, the batch's own claim (E9, BR-TRE-018) | An ordinary transfer receipt with reference `RRHH-DUP` in the bank account; an emitted batch with a return | `POST` the application with `RRHH-DUP`; with `RRHH-DUP` in another account; the next month's batch with `RRHH-DUP` in that account, then with `RRHH-DUP-2` | `409 TRE_REFERENCE_DUPLICATE`; `200` | The first refusal saves nothing (batch open at its version, no receipt, application or claim, the receipt counter unmoved); the same text in another account is another deposit and the batch claims it (`STORE_CREDIT_BATCH`); the second batch cannot reuse the batch's own claim and saves nothing, and with a new reference it is applied | api |
| TC-SAL-056-10 | An invoice changed since the batch was sent (UC-SAL-055 E4; with TC-SAL-050-02) | A batch emitted, a return loaded; then an ordinary receipt of 5000 on the second associate's sale | The return loaded again | `409 SAL_STORE_CREDIT_INVOICE_CHANGED` | The preview's holds name the sale `OUTSIDE_PAYMENT` | api |
| TC-SAL-056-11 | The body, the bank account, `bank.read`, the versions, a replay, the company and the audit (E7, E10, E1, E12, E13, E14, A1) | An emitted batch with the return loaded; a second company | `POST` bodies `{}`, with no or an empty or 41-character or `BAD#REF` reference, a bad or missing `payDate`, a missing or malformed bank account, `received` 0, -1, as text or with decimals, a field `x`; no `Idempotency-Key`; an unknown, inactive or another company's bank account; as `store_credit.post` without `bank.read`; `If-Match` 99; none; the batch of the other company, an unknown one, no session; a good one, repeated with its key and with another body | `400 VALIDATION_FAILED`; `403 AUTH_FORBIDDEN`; `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED`; `404 RESOURCE_NOT_FOUND`; `401 AUTH_UNAUTHENTICATED`; `200`; `422 IDEMPOTENCY_KEY_REUSED` | A bad bank account answers a field error on `bankAccountId`; the `403` carries `params.permission` `bank.read`; `params.current` is the version; every refusal saves nothing; the good one answers `ETag` the version plus 1, its replay answers the same body and creates nothing, two receipts and two numbers in all; the audit has one `store_credit_batch.apply` with `month`, `reference`, `payDate`, `received` and `receipts` 2, and two `receipt.record` events | api |
| TC-SAL-056-12 | The database keeps the application (A5, BR-SAL-048) | A batch with its return loaded; then applied | As the owner role: mark the batch `APLICADA` with no reference and the rest missing, then with everything and no application; an application for a receipt that is not the batch's; after the application: an update of the batch, a return of its status to `EMITIDA`, an update and a delete of an application, a new application, a delete of a return row, an ordinary receipt pointed at the batch, a copy of the batch's receipt written after the application | Each statement is refused by the database | The refusals are `store_credit_batch_applied_ck`, `the applications total the amount received` (deferred, at commit), `a receipt of the batch, of the line's associate`, `an applied batch never changes`, `a row is never changed or deleted`, `written while its batch is applied` and `the return changes only while its batch is EMITIDA`, the receipt's own guard (`is not a change of BR-SAL-020`) and `written by its application, while the batch is EMITIDA` | api |
| TC-SAL-056-13 | More than 50 invoices of one associate are paid by as many receipts as needed (A3, BR-SAL-048) | An associate with 51 Abarrotes invoices of 1000 each; an emitted batch of 51 lines; a return of 51000 | `POST` the application with `received` 51000 | `200` | Two receipts of that associate, of 50000 (50 sales) and 1000 (1 sale), covering the 51 sales once each; 51 applications; the associate's balance is 0 and the ledger shows no drift | api |
| TC-SAL-056-14 | A refused posting saves nothing: a closed period, a missing one (E11, BR-JRN-001) | A batch with its return loaded; the period of the payment's month closed; in another company the clock moved past its periods | `POST` the application | `409 JRN_PERIOD_CLOSED`; `409 JRN_PERIOD_MISSING` | The batch stays `EMITIDA` at its version, with no receipt, application or bank reference, and the receipt counter unmoved | api |
| TC-SAL-056-15 | Two applications at once, and an application against ordinary receipts (R-36, BR-SAL-047) | An emitted batch with its return; two appliers holding the same version; ordinary receipts into the same bank account | Two `POST` at once; an application and another customer's ordinary receipt at once; an application and an ordinary receipt on a sale of the batch at once; repeated | `200`; `409 SAL_STORE_CREDIT_STATUS_INVALID`; `201` | Exactly one application passes, the other finds the batch applied; two receipts and one bank reference; the application and the other customer's receipt both pass; against a receipt on a sale of the batch either the application passes and the receipt is refused, or the receipt was first and the application is refused as E8 says (`SAL_STORE_CREDIT_INVOICE_CHANGED` when the holds are read again, or UC-SAL-009's `SAL_RECEIPT_ABOVE_BALANCE` when the receipt lands between that read and the recording) leaving the batch `EMITIDA` with no receipt; no sale is collected beyond its total and the ledger shows no drift | api |
| TC-SAL-056-16 | The batch holds the reference once (UC-SAL-009 A8, BR-TRE-018) | A batch applied with reference `TRF-77120` into the bank account | `POST /receipts` by `TRANSFERENCIA` into the same account with `TRF-77120` | `409 TRE_REFERENCE_DUPLICATE` | `bank_reference` holds one claim, the batch's (`STORE_CREDIT_BATCH`), and none of the receipts | api |
| TC-SAL-056-17 | A voided receipt puts its lines back as arrears (UC-SAL-010 A4, BR-SAL-048) | The same batch | Another user (not the applier) voids the first associate's receipt; `GET` the preview | `200` | The receipt `ANULADO`, the batch still `APLICADA`; the preview's first associate `total` 110000 | api |
| TC-SAL-056-18 | The batch's applier cannot void its receipts (UC-SAL-010 E9, BR-APR-007) | The same batch; the applier holds `receipt.void` | The applier voids a receipt of the batch | `422 JRN_VOID_BY_AUTHOR` | The receipt stays `CONTABILIZADO` until another user voids it | api |

---
