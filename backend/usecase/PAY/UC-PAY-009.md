### UC-PAY-009: Approve a supplier payment

**Goal:** A finance manager who did not prepare the payment approves it, and it is in the books at once.

**Description:** Moves a `PENDIENTE_APROBACION` payment to `CONTABILIZADO` with the round's single `APPROVE` step (`Approvals.approve`; the preparer cannot approve, BR-APR-002), when the supplier is still `ACTIVO` (BR-PAY-014) with its bank details verified for an electronic method (BR-PAY-015) and its payee still the one the payment was prepared for (BR-PAY-020), the bank account still active (BR-PAY-006) and still on the ledger account read at preparation (BR-PAY-018), and each amount still within its invoice's balance less the other pending payments (BR-PAY-013). In the same transaction it posts the entry `EG` through `ledger.api.Postings`, dated the payment date (BR-PAY-018): one debit per invoice on the payables account that invoice's entry credited, with that line's dimensions (copied values, not refused for being inactive now, nor for a dimension the account requires now: BR-JRN-015), and the credit of the total on the bank account's ledger account; marks the bank account as having movements (BR-TRE-008); and lowers the supplier's balance by the total (C-004). A closed period refuses it and the payment stays pending.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" on a pending payment's page (from "Por aprobar"), confirms |

**Preconditions:** Permissions `payment.read` and `payment.approve`; the payment is `PENDIENTE_APROBACION`; an open accounting period for the payment date.

**Postconditions (Success):** Status `CONTABILIZADO` with `entry_id`; the round `APPROVED` with the `APPROVE` step by the approver; `version` one higher; its entry `POSTED` with type `EG`, origin `PURCHASING`, document `SUPPLIER_PAYMENT` and purpose `MAIN`, the next number of `EG` for the payment date's year, `reference` the PAG number; each invoice's balance lower by its amount; `supplier_balance` lower by the total; the bank account's `has_movements` set; an `audit_event` `supplier_payment.approve` (INFO) with the number, the total, the entry's number and the payee paid (`beneficiary`, `bankName`, and `bankAccountNumber` masked to its last four characters, BR-PAY-020), and the ledger's `journal_entry.post`.

**Rules:** BR-PAY-006, BR-PAY-013, BR-PAY-014, BR-PAY-015, BR-PAY-017, BR-PAY-018, BR-PAY-020, BR-TRE-008, BR-APR-001, BR-APR-002, BR-APR-005, BR-SUP-003, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-JRN-015, BR-PER-004, BR-NUM-001, BR-DIM-002, BR-PAY-045

**Prototype:** the posting `bba18PostPayment` L5837 (there at once, from the modal); the plan 'PAY' L6791. Deliberate differences: rows of "Prototype parity", "Payments".

**Lock order:** the payment → its round → its invoices in id order → the supplier → (since slice 14c-1) its advances in id order → the bank account `FOR NO KEY UPDATE` → `Postings.post` → the payment's status → the advances' status ("Entities", "The payments' lock order").

**Revision 14c-1** (2026-12-11; BR-PAY-045, BR-PAY-018 as revised): step 5 also locks the advances the payment's `ANTICIPO` lines pay and checks each again as UC-PAY-008 E15 and E16 do (another pending payment aside from this one); step 7 posts, for each `ANTICIPO` line in line order, a debit of its amount on the account the advance lives on, described "Anticipo {ANT}", with the advance's branch and no other dimension: at its first payment the account the role `ADVANCES` names (BR-COA-007; 112040105 "Cuentas por liquidar" in the demo, provisional a-52 a), written on the advance and kept from then on, so a later change of the role never moves an advance already paid. The bank credit is `bankAmount`. After the entry the advances turn `PAGADO`. The supplier's stored balance (C-004) falls by the `total` alone: an advance is no payable.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar"; the confirmation shows the supplier, the payee's bank details, the bank account, the method and reference and the total, and says the payment posts now; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-payments/{id}/approve` with `If-Match` |
| 3 | System | In one transaction: locks the payment `FOR NO KEY UPDATE` by its id; checks it is `PENDIENTE_APROBACION`, then the version |
| 4 | System | Adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002 and closes the one-step round `APPROVED`; BR-APR-001, BR-PAY-017) |
| 5 | System | Locks its invoices `FOR NO KEY UPDATE` in id order; locks the supplier (`Suppliers.lock`) and checks it is `ACTIVO` (BR-PAY-014) and, for an electronic method, that its bank details are verified (BR-PAY-015); computes the fingerprint of the supplier's payee as it is now and checks it is the payment's (BR-PAY-020; a payment prepared before 2026-11-24 has none and is refused too, E11) |
| 6 | System | Locks the bank account `FOR NO KEY UPDATE` through `BankAccounts.markUsed(id, bank_ledger_account_id)`, which answers its state and, only when it is active (BR-PAY-006) and still names the payment's `bank_ledger_account_id` (BR-PAY-018), sets `has_movements` when not set (BR-TRE-008); otherwise nothing is written and E6 or E7 answers; checks under the invoices' locks that each amount is still within the invoice's balance less the other pending payments (BR-PAY-013; it holds while pending amounts hold, and the database checks it at commit) |
| 7 | System | Reads each invoice's entry's credit line (`Postings.lines`: its payables account and dimensions); posts the entry through `Postings.post` (UC-JRN-001's checks: accounts posting and active, the dimensions each line requires and their state, but the active and the required-dimension checks of the copied debit lines, BR-JRN-015, the period of the payment date open under a shared lock, the next `EG` number of the year; BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001): dated the payment date, `reference` the PAG number, `concept` "Pago {PAG} · {razón social} · {método} {referencia}" (cut at 200 characters), lines 1 to n the debits of the payment's lines in line order on each invoice's payables account with that account's line's branch, cost centre, business line and project (description "Aplicación factura {CMP}"; none filled in, BR-DIM-002), line n + 1 the credit of the total on the stored ledger account with no dimension (description "{método} · {referencia}") |
| 8 | System | Sets `CONTABILIZADO` with the entry, raising the version (the balance trigger lowers `supplier_balance`); inserts the `audit_event` `supplier_payment.approve` |
| 9 | System | Answers `200` with the payment and the new `ETag` |
| 10 | Web | Shows "Se aprobó y contabilizó el pago {número} con la partida {partida}." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.approve` |
| 2 | Web | A user without it sees no "Aprobar" |

**E2: Wrong status** (at Step 3) `PAY_PAYMENT_STATUS_INVALID` (BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment is not `PENDIENTE_APROBACION` (approved, rejected or voided, also when two approvals run at once and the other got there first). Answers `409` with `params.status`; nothing changes |
| 2 | Web | Reloads the payment |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The approver prepared the payment (the administrator included; a payment has no edit, so the role is `SUBMITTER`). Answers `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes |
| 2 | Web | "Aprobar" was already disabled with "Usted preparó este pago" |

**E4: Supplier not active** (at Step 5) `PAY_SUPPLIER_NOT_ACTIVE` (BR-PAY-014, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier left `ACTIVO` since the preparation (a sensitive change sent it back to approval, BR-SUP-001). Answers `422` with `params.supplier` and `params.status`; nothing changes: the payment stays pending, to be approved once the supplier is approved again, or rejected |
| 2 | Web | Says the supplier must be approved again before it is paid |

**E5: Bank details not verified** (at Step 5) `PAY_BANK_NOT_VERIFIED` (BR-PAY-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An electronic payment whose supplier's "datos bancarios verificados" is no longer set. Answers `422` with `params.method`; nothing changes |

**E6: Bank account inactive** (at Step 6) `PAY_BANK_ACCOUNT_INACTIVE` (BR-PAY-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account was deactivated since the preparation (UC-TRE-004). Answers `422`; nothing changes |
| 2 | Web | Says the payment must be rejected and prepared again from an active bank account |

**E7: The bank account's ledger account changed** (at Step 6) `PAY_BANK_ACCOUNT_CHANGED` (BR-PAY-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account had no movements and its ledger account was changed since the preparation (UC-TRE-004), so the account the payment would credit is not the one it was prepared with. Answers `409`; nothing changes |
| 2 | Web | Says the payment must be rejected and prepared again |

**E8: The posting is refused** (at Step 7) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-015, BR-PAY-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for the payment date (`409`), the period closed (`409`, `year` and `month`), the bank's ledger account inactive (`422`, its code), a dimension the bank's ledger account requires (`422`, `line` n + 1, the bank line, which carries none). A payables account or a dimension value of a debit line deactivated since the invoice was recorded is not refused (BR-JRN-015, user decision 2026-11-23), nor a dimension the payables account requires now that the invoice's line did not carry (user decision 2026-11-24): the payment clears the payable where it was booked. Nothing changes and no number is taken: the payment stays pending Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the ledger's message for the code; for a closed period, that the payment can be approved once the period is open, or rejected and prepared again with another date |

**E9: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the payment is still pending: `412` with `params.current`; no `If-Match`: `428`; an unknown id, another tenant's, or not a UUID: `404` |
| 2 | Web | On `412` reloads the payment |

**E10: Waited too long for a lock** (at Steps 3 to 8) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds an invoice, the supplier, the bank account, the `EG` counter or the period (a close) past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E11: The payee changed since the preparation** (at Step 5) `PAY_PAYEE_CHANGED` (BR-PAY-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is `ACTIVO` but its beneficiary (or legal name standing in for it), bank, account type or account number differ from those the payment was prepared for (changed, verified and approved again since, BR-SUP-001): the money would go to a payee neither the preparer nor the approver chose. A payment prepared before 2026-11-24 has no stored payee and answers the same (the check fails closed). Answers `409`; nothing changes: the payment stays pending, to be rejected and prepared again |
| 2 | Web | Says the supplier's bank details changed since the payment was prepared, and that it must be rejected and prepared again |

**E14: An advance that can no longer be paid** (at Step 5, since slice 14c-1) `PAY_ADVANCE_NOT_ALLOWED`, `PAY_ADVANCE_STATUS_INVALID`, `PAY_ADVANCE_IN_USE` (BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-PAY-008 E15 and E16 read again under the locks; the payment stays pending |

**E15: No account for the advances** (at Step 7, since slice 14c-1) `PAY_SYSTEM_ACCOUNT_MISSING` (422) (BR-COA-007, BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An advance paid for the first time and the role `ADVANCES` names no account: answers `422` with `params.role` `ADVANCES`; nothing changes |

**E16: The advance's account cannot take its debit** (at Step 7, since slice 14c-1) `PAY_ADVANCE_NOT_ALLOWED` (422) with `params.reason` `ACCOUNT` (BR-PAY-018, BR-JRN-015)

**E17: An adjustment's account cannot take it now** (at Step 7, since slice 14b-5) `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (422), as UC-PAY-008 E17: the accounts read shared until the posting; the ledger exempts a payment's debits from the active and required-dimension checks (BR-JRN-015) and an adjustment copies nothing, so the database proves its debit's account itself at the approval (`supplier_payment_adjustment_guard`) (BR-PAY-043)

**E18: The banks do not fit the method now** (at Step 6, since slice 14b-5) `PAY_DESTINATION_BANK` (422), as UC-PAY-008 E18, against the bank codes now (a supplier's bank changed after the preparation restarts its approval, BR-SUP-001) (BR-PAY-042)

**Revised by slice 14d-2 (BR-PAY-052):** the sources the lines name are locked before the invoices and read again; the entry's debits follow UC-PAY-008's order (a `REGULARIZACION` debit copies the note's credit line, the offsets credit the note's supplier-side account with the note's branch, after the credit adjustments and before the bank line).

**E19: A source no longer open** (under the locks) `PAY_OFFSET_ABOVE_OPEN` (422), as UC-PAY-008 E21 against what the other payments hold now; the payment stays pending (BR-PAY-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account the advance lives on (or the role's, at its first payment), read `FOR SHARE`, is not an active posting account or requires a dimension (the debit carries the advance's branch alone): answers `422` with `params.advance` and `params.account`; nothing changes. The ledger exempts a payment's debits because they copy their invoices' credit lines (BR-JRN-015); an advance's debit copies nothing, so the payment checks it itself |

#### Alternative Flows

**A1: The database keeps the payment, its lines, its round and its entry** (at Step 8) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Whoever writes them (the application or a data fix), the guards and deferred checks of "Entities" ("The payments' triggers and checks") refuse a status the round does not allow, a total that is not the lines', amounts above an invoice's total, an entry that does not agree with the payment, a posted payment whose bank account has no movements or another ledger account, and a second live cheque number. TC-PAY-009-09 breaks each one as the owner role |

**A2: An invoice paid in full** (at Step 8) (BR-PAY-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An invoice whose balance reaches 0 stays `CONTABILIZADA`; UC-PAY-001 leaves it out of `open=true` and UC-PAY-005 out of the aging |
| 2 | Web | Its page and the list show "Pagada" |

#### API Endpoint

`POST /api/v1/supplier-payments/{id}/approve`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used: the version guards it (a second call finds the payment `CONTABILIZADO` and answers `409 PAY_PAYMENT_STATUS_INVALID`), as for every action on a document here.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the payment with `status` `CONTABILIZADO`, `round` `{ "status": "APPROVED", "closedBy": "<the caller>" }`, `decidedBy` the caller, `entry` `{ "number": "EG-2026-000012", "status": "POSTED" }`, `payee` `null`, and its `lines` with each invoice's `balance` after the payment (0 and 200000 for the sample of UC-PAY-008). The entry: line 1 debits the payables account of `CMP-2026-000001`'s entry 649600, line 2 that of `CMP-2026-000004` 200000, line 3 credits `111020101` 849600.

**Error codes:** `PAY_PAYMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_BANK_NOT_VERIFIED` (422), `PAY_PAYEE_CHANGED` (409), `PAY_BANK_ACCOUNT_INACTIVE` (422), `PAY_BANK_ACCOUNT_CHANGED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-009-01 | Approve on screen | A payment of one invoice the spec prepares as the treasurer | The finance manager opens "Por aprobar", the payment, "Aprobar", confirms | The notice with the entry's number; the page "Contabilizado" with the entry as a link | The invoice's page shows its balance lower and the payment under "Pagos"; the bank account's page (UC-TRE-002) shows the balance lower; in `finally` the payment is voided (UC-PAY-010) and the invoice voided | e2e |
| TC-PAY-009-02 | Approval posts the entry and lowers the balances (UC-PAY-001, UC-PAY-002, UC-TRE-002) | The payment of TC-PAY-008-02, prepared by A; invoices with the branch and a cost centre | B approves | `200`, `ETag: "2"` | `CONTABILIZADO`; the entry `EG-<year>-…` `POSTED`, origin `PURCHASING`, `document` `{ SUPPLIER_PAYMENT, id, MAIN }`, `reference` the PAG number, dated the payment date; three lines: 649600 and 200000 debited to the `SUPPLIERS` role's account with each invoice's branch and cost centre, 849600 credited to `111020101` with none; UC-PAY-001: `balance` 0 and 200000, `pendingPayments` 0, the first not in `open=true`; UC-PAY-002 `payments` with the PAG number and the amount (and `null` for a reader without `payment.read`); `supplier_balance` 849600 lower; the bank account's `hasMovements` true (UC-TRE-002); round `APPROVED`, `closedBy` B | api |
| TC-PAY-009-03 | The payables account the invoice credited | A supplier with its own payables account P1 when an invoice was recorded; then P2 (a sensitive change, approved again) | Prepare and approve a payment of that invoice | `200` | The debit line is on P1, the account the invoice's entry credited, not P2 nor the role's | api |
| TC-PAY-009-04 | The preparer cannot approve | A payment prepared by the administrator; one prepared by A, A given `payment.approve` | The administrator approves the first; A approves the second | `422 APR_SEGREGATION_OF_DUTIES` with `params.step` `APPROVE` and `params.role` `SUBMITTER` twice | Nothing changed: still pending, round `OPEN`, no entry, no number taken | api |
| TC-PAY-009-05 | The supplier or its bank details changed since | A pending electronic payment whose supplier then changed its beneficiary (back to `PENDIENTE_VALIDACION`); another whose supplier's "datos bancarios verificados" was unset (UC-SUP-004) | B approves each | `422 PAY_SUPPLIER_NOT_ACTIVE` with `status` `PENDIENTE_VALIDACION`; `422 PAY_BANK_NOT_VERIFIED` with `method` | Both still pending; no entry | api |
| TC-PAY-009-06 | The bank account changed since, and its ledger account frozen after (UC-TRE-004) | A pending payment from bank account K (no movements) whose ledger account was then changed; another from K2, then deactivated; another from K4 (no movements), then deactivated, and a new bank account created on K4's ledger account; a fourth from K3, approved | B approves the first three; then K3's ledger account is changed (UC-TRE-004) | `409 PAY_BANK_ACCOUNT_CHANGED`; `422 PAY_BANK_ACCOUNT_INACTIVE` twice (never a `500` from the ledger account's unique index); the change `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS` | The first three still pending, K, K2 and K4 still without `hasMovements`; K3 `hasMovements` true after the approval; no bank movement exists for any (UC-TRE-005 lists none: BR-TRE-004) | api |
| TC-PAY-009-07 | The posting is refused, and the copied values are not (BR-JRN-015) | A pending payment dated in a closed period (since slice 13b it posts late in the current month, January 2027, a year not opened: `409 JRN_PERIOD_MISSING` for 2027); one dated in a month with no period; one whose invoice's cost centre was deactivated; one whose supplier's own payables account (the invoice's credit) was deactivated as the owner role; one from a bank account whose ledger account was deactivated as the owner role | B approves each | `409 JRN_PERIOD_CLOSED`; `409 JRN_PERIOD_MISSING`; `200` twice, the debit on the deactivated cost centre and payables account; `422 JRN_ACCOUNT_INACTIVE` with the bank's code | The refused ones still pending, round `OPEN`, no entry, no `EG` number taken; `supplier_balance` lower only by the two posted | api |
| TC-PAY-009-08 | Wrong status, stale and missing version, not found, no permission | An approved payment; a rejected one; a voided one; a pending one at version 1 | B approves each of the first three; `If-Match: "0"`; no header; another tenant's id; as the treasurer (no `payment.approve`) | `409 PAY_PAYMENT_STATUS_INVALID` with `params.status` three times; `412` with `params.current`; `428`; `404`; `403` with `payment.approve` | Nothing changed | api |
| TC-PAY-009-09 | The database keeps the payment, its lines, its round and its entry | A pending, a posted and a voided payment | As the owner role: a payment inserted `CONTABILIZADO`, or with another payment's round; set to `CONTABILIZADO` while its round is `OPEN`, to `RECHAZADO` while it is `APPROVED`; an `ANULADO` payment set back; the total, the supplier, the bank account, the reference or a line changed; a line deleted; a `total` that is not the lines' sum; a line of another supplier's invoice; lines whose pending and posted amounts exceed the invoice's total; an invoice set to `ANULADA` with a posted payment; the payment's entry voided alone by SQL; an entry inserted naming the payment; a posted payment whose entry credits another account, or whose bank account has `has_movements` false; a `PAYMENT` round inserted with `step_count` 2, or a second round of a payment; a `VALIDATE` step on a `PAYMENT` round; BR-JRN-015's narrowness: a payment's entry whose debit line is on an inactive account, or carries an inactive cost centre, that is not its invoice's credit line's, one whose bank credit is on an inactive account, one naming no payment, and a manual entry's debit on the inactive account (an approval written by hand as the application writes it passes first); since 2026-11-24: with the payables account and another account set to require a cost centre, a payment's debit on the other account (not a copy), and a manual entry's line on it without one, then the copy with no cost centre written by hand (it passes); a payment inserted without `payee_fingerprint`, and the fingerprint changed | The database refuses each at commit or at once | The guards and the deferred checks name the failure; no update or delete grant for the application role on the payment lines (ADR-0017, BR-PAY-013, BR-PAY-017, BR-PAY-018, BR-TRE-008) | api |
| TC-PAY-009-10 | Dates of the entry and the number | The test clock moved to 2027-01-05; the periods of December 2026 and January 2027 open; a payment dated 2026-12-31 prepared on 2027-01-05 | B approves it | `200` | `PAG-2026-…`; the entry in the 2026 `EG` series dated 2026-12-31; UC-PAY-005 at 2026-12-31 counts it | api |
| TC-PAY-009-11 | The payment's entry in the journal (UC-JRN-002, UC-JRN-003, UC-JRN-004) | A posted payment | `GET /journal-entries?type=EG`; `GET` its entry; `POST /journal-entries/{id}/void` with `journal.void` | The entry listed with `origin` `PURCHASING`; `document` `{ type: SUPPLIER_PAYMENT, id, purpose: MAIN }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `SUPPLIER_PAYMENT` and `documentId` | The entry stays `POSTED` | api |
| TC-PAY-009-12 | Concurrency on one bank account and one supplier | Two pending payments of two suppliers from bank account K, which has no movements yet; a pending payment and a change of K2's ledger account (UC-TRE-004); two pending payments of one supplier | Both approved at once; the approval and the change at once; both approved at once | Both `200`, no deadlock; either the approval and then `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (or `412 VERSION_CONFLICT`: marking the account raises its version, which the change checks first), or the change and then `409 PAY_BANK_ACCOUNT_CHANGED`; both `200` | `supplier_balance` lower by both totals; `has_movements` set once and never unset | api |
| TC-PAY-009-13 | Audit events | none | Approve a payment; approve a transfer to a supplier with bank details | `200` twice | One `audit_event` `supplier_payment.approve` INFO with `number`, `total` and `entry` in `after`, `before` and `after` status; the ledger's `journal_entry.post`; the transfer's event names `payee` with `beneficiary` (the legal name, no beneficiary set), `bankName` and `bankAccountNumber` `****` and its last four characters, never the whole number (BR-PAY-020) | api |
| TC-PAY-009-14 | The payee changed since the preparation (BR-PAY-020) | Two pending transfers of two suppliers with verified bank details | The first supplier's account number changed with `bankVerified` true, validated and approved again (UC-SUP-004..006); the second's credit days changed and approved again; B approves each; then the first rejected and prepared again, and approved; then a pending payment whose stored payee is removed by the owner (a payment from before 2026-11-24) | `409 PAY_PAYEE_CHANGED`; `200`; the new one `200`; the one without a payee `409 PAY_PAYEE_CHANGED` | The first still pending, round `OPEN`, no entry | api |
| TC-PAY-009-15 | A payables account that requires a dimension now (BR-JRN-015) | A pending payment of an invoice with no cost centre; another from bank account `111020102` | The `SUPPLIERS` role's account set to require a cost centre (owner); B approves the first; `111020102` set to require one; B approves the second | `200`, the debit on the role's account with no cost centre; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2 | The second still pending | api |
| TC-PAY-009-16 | Approval posts the ISR and creates the withholding (BR-PAY-005, BR-PAY-025; slice 14a) | A prepared payment of one invoice of Q11 200.00 with IVA, supplier OPCIONAL_SIMPLIFICADO in AUTO | Approve it | `200`; an entry of three lines: the debit, the ISR credit on `ISR_WITHHELD` with no dimension (Q500.00), the bank credit of Q10 700.00 last; a withholding `PENDIENTE_SAT` with its base, month and due date | The invoice's balance falls by the gross amount; its `isr.withheld` is the withholding | api |
| TC-PAY-009-17 | A withholding of 0 | The same with `isrAmount` 0 and a reason | Approve it | The entry has the debit and the bank credit of the whole total; no withholding row | `isr_total` 0 | api |
| TC-PAY-009-18 | Two invoices with ISR | Two invoices of one supplier, Q11 200.00 and Q22 400.00 | Approve one payment of both | Five lines: two debits, the two ISR credits in line order, the bank credit last; two withholdings numbered by line | The entry balances | api |
| TC-PAY-009-19 | The fiscal profile is read again at approval (E12, BR-PAY-026) | A prepared payment; the supplier's profile then marked not verified | Approve it | `422 PAY_SUPPLIER_FISCAL_NOT_VERIFIED` | The payment stays pending; no withholding | api |
| TC-PAY-009-20 | The database freezes the withholding (BR-PAY-005) | A posted payment with its withholding | As the owner role, change its amount or month, delete it, jump its state, change its line's ISR | Each refused | The certificate columns alone accept an update | api |
| TC-PAY-009-21 | The approval debits the advance's account with its branch and pays it (slice 14c-1) | An invoice of 300 000; an advance of 500 000 at branch 2; the role `ADVANCES` on 112040105 | Prepare and approve one payment of both | `200` | The entry of 800 000: the payables debit of 300 000, the debit of 500 000 on 112040105 with branch 2, the bank credit of 800 000; the advance `PAGADO` on 112040105; the supplier's balance down by 300 000 only; C-004 without drift | api |
| TC-PAY-009-24 | An advance's line first, then an invoice with ISR | A posted payment whose line 1 pays an advance and line 2 an invoice of a supplier whose ISR is withheld | Read its entry; void it | The advance's debit, the invoice's debit, the ISR credit and the bank's credit of total - ISR + advance, in that order; the withholding on line 2; after the void the advance `PENDIENTE_PAGO`, the withholding `ANULADA` and the invoice's balance back | The C-004 drift empty | api |
| TC-PAY-009-23 | The advance's account requires a dimension or is inactive (E16) | A prepared payment of an advance; the role's account set to require a cost centre | Approve it; then the requirement lifted | `422 PAY_ADVANCE_NOT_ALLOWED` with `reason` `ACCOUNT`; then `200` | The advance `PENDIENTE_PAGO` after the refusal | api |
| TC-PAY-009-22 | No account for the advances (E15) | The role `ADVANCES` names no account; a prepared payment of an advance | Approve it | `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `ADVANCES` | The advance `PENDIENTE_PAGO` | api |
| TC-PAY-009-30 | The destination bank is checked again at the approval (E18, BR-PAY-042) | An ACH payment to a supplier of another bank, pending | The paying account's bank code is changed to the supplier's; the approval | `422` | `PAY_DESTINATION_BANK` with `params.reason` `SAME`; the payment stays pending | api |
| TC-PAY-009-31 | An adjustment's account closed after the preparation (E17, BR-PAY-043) | A payment with a debit adjustment, pending | The adjustment's account is deactivated; the approval | `422` | `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` with `params.reason` `INACTIVE` | api |
| TC-PAY-009-32 | The payee's bank code is part of the fingerprint (E11, BR-PAY-020; security review of 14b-5) | An ACH payment to a supplier of bank BAC, pending | The supplier's bank code is changed to GYT and the supplier approved again; the approval | `409` | `PAY_PAYEE_CHANGED`; the payment stays pending, it is rejected and prepared again | api |
| TC-PAY-009-33 | A payment prepared under the earlier four-field fingerprint is refused (E11) | A payment pending with the hash that had no bank code, and a control one written with it | The approvals | `409` | The earlier one answers `PAY_PAYEE_CHANGED` (never a 500) and stays pending; the control one is approved | api |
| TC-PAY-009-40 | The database proves the adjustments at the approval (BR-PAY-043) | A payment with a debit adjustment, pending | The adjustment's account is deactivated; the status set to `CONTABILIZADO` as the owner | Refused | `supplier_payment_adjustment_guard` with the text of its check | api |
| TC-PAY-009-41 | The entry's agreement holds the adjustment (BR-PAY-043) | A hand-written payment with one debit adjustment | Entries written by hand: the adjustment on another account, on another cost centre, with another total; the entry as the application writes it | Refused; accepted | `supplier_payment_entry_agrees` with the text of each check | api |
