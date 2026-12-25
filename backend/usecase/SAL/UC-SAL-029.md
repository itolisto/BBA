### UC-SAL-029: Request a customer note

**Goal:** A treasurer or accountant asks to charge a customer something (a cargo) or to lower what it owes (an abono), with no fiscal document, so that another person approves it.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036, BR-SAL-037). The request validates the note, takes its `NRC` number and opens its approval round (subject `CUSTOMER_NOTE`, one step, ADR-0017 amendment 13); nothing posts. A **cargo** names the customer, the date, the branch, the amount, the counter account that its entry will credit and a reason. An **abono** names the same and 1 to 50 documents of the customer to lower (credit sales and posted cargos), each for an amount up to its open balance, adding up to the abono's amount. The alternative flow A1 is the returned cheque's fee. Nothing is posted, no balance moves, until UC-SAL-030.

| Field | Value |
|---|---|
| Primary Actor | Treasurer or accountant (holder of `customer_note.create`) |
| Trigger | "Nueva nota" in "Notas de cargo y abono"; "Cargar comisión al cliente" on a returned cheque's page (web stage, not built in this slice) |

**Preconditions:** Permission `customer_note.create`. For an abono, `receipt.read` is not needed; the targets are read by the system. The date's month is not closed in a way that stops the later posting (checked at approval, UC-SAL-030).

**Postconditions (Success):** A `customer_note` `PENDIENTE` with its `NRC-YYYY-NNNNNN` number (the year of its date) and its open round; its applications (an abono); audit `customer_note.request`. No entry, no balance change.

**Rules:** BR-SAL-036, BR-SAL-037, BR-NUM-002, BR-CLI-007, BR-APR-002

**Prototype:** V231's `ledgerNewPartnerMemo` (L10908): CARGO or ABONO with a contra account, no second person. Ours adds the approval, the named targets and the fee case.

**Lock order:** the targets (sales in id order, then cargos in id order, `FOR NO KEY UPDATE`; the receipts' order) → the customer shared (`Customers.share`) → the return and the bank movement `FOR SHARE` (A1) → the dimensions and the counter account shared → the `NRC` counter → the round. A receipt locks its sales, its cargos, then the customer, so the two never wait for each other in a cycle.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the kind, the customer, the date, the branch (and cost centre, business line, project if the counter account asks for them), the amount, the counter account and the reason; for an abono picks the documents and the amount of each |
| 2 | Web | Sends `POST /api/v1/customer-notes` with `Idempotency-Key` |
| 3 | System | Validates the body (E3) and runs under the idempotency key |
| 4 | System | Locks the targets, shares the customer, reads the dimensions and the counter account, and checks them (E2, E4, E5, E6, E7) |
| 5 | System | Takes the `NRC` number, inserts the note and its applications `PENDIENTE`, submits its round and sets `current_round_id`, writes the audit `customer_note.request` |
| 6 | System | Answers `201` with the note (UC-SAL-028's shape) and `ETag: "1"` |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `customer_note.create`.

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND`: a customer, branch, dimension, counter account, document, return or bank movement that does not exist or is another company's: `404`.

**E3: Bad body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing required field (`REQUIRED`), `kind` not `CARGO`/`ABONO`, a date in the future or not ISO (`INVALID`, `OUT_OF_RANGE`), an amount below 1 or above 10^12 (`OUT_OF_RANGE`), a reason that is blank or over 500 characters (`REQUIRED`, `TOO_LONG`), a cargo with applications (`NOT_ALLOWED_VALUE`), an abono with none (`REQUIRED`) or with more than 50 (`OUT_OF_RANGE`), an application naming both or neither of `saleId` and `customerNoteId` or a document twice (`NOT_UNIQUE`), applications that do not add up to the amount (`OUT_OF_RANGE` on `amount`), any other field (`UNKNOWN_FIELD`). In the fee case a `customerId`, `amount` or `counterAccountId` is `UNKNOWN_FIELD`. Answers `400` with every field error |

**E4: The consumer final** (at Step 4) `SAL_CUSTOMER_NOTE_FINAL_CONSUMER` (BR-CLI-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is the consumer final: a cargo to an unnamed buyer could never be collected. Answers `422` |

**E5: The customer or a document is not usable** (at Step 4) `CLI_CUSTOMER_STATUS_INVALID`, `SAL_CUSTOMER_NOTE_STATUS_INVALID`, `SAL_SALE_NOT_COLLECTABLE` (BR-SAL-036, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is not `ACTIVO` (`CLI_CUSTOMER_STATUS_INVALID`, `409`); a target that is not the customer's, a sale not on credit or a document that is not a cargo is `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `applications[n].saleId` or `.customerNoteId`, one dated after the note `OUT_OF_RANGE`; a target sale not `EMITIDA` and `CERTIFICADO` is `409 SAL_SALE_NOT_COLLECTABLE` (`params.line`, `sale`, `status`, `felStatus`); a target cargo not `CONTABILIZADA` is `409 SAL_CUSTOMER_NOTE_STATUS_INVALID` (`params.line`, `note`, `status`) |

**E6: Above a balance** (at Step 4) `SAL_CUSTOMER_NOTE_ABOVE_BALANCE` (BR-SAL-036)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An application is above its target's open balance, read under the lock (its total less the posted receipts' and abonos' applications). Answers `422` with `params.line` (1-based), `params.document`, `params.balance` and `params.amount` |

**E7: The counter account is not allowed** (at Step 4) `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` (BR-SAL-036)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not a posting account (`NOT_POSTING`), inactive (`INACTIVE`), named by a system role (`SYSTEM_ROLE`), a bank account's ledger account (`BANK`), in the receivables' group (`SUBLEDGER`), controlled by an item or a node (`ITEM`) or missing a dimension it requires (`REQUIRED_DIMENSION` with `params.dimension`). Answers `422` |

**E8: The fee's bank movement is not usable** (at Step 4, A1) `SAL_FEE_MOVEMENT_INVALID` (BR-SAL-037)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The movement is of another bank account than the return's (`OTHER_BANK`), not a bank debit note (`NOT_DEBIT`), voided (`VOIDED`) or already taken by a live cargo (`TAKEN`, also when two requests race and the unique index refuses the second). Answers `422` with `params.reason` |

**E9: The return is not live** (at Step 4, A1) `VALIDATION_FAILED`: the receipt's return is voided: `400` with `REFERENCE_NOT_ALLOWED` on `receiptReturnId`; an unknown return or movement is `REFERENCE_NOT_FOUND` on its field.

**E10: Idempotency** [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_KEY_REQUIRED` (API_CONVENTIONS).

**E11: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`: `503` with `Retry-After: 1`; nothing changes.

#### Alternative Flows

**A1: A returned cheque's fee** (at Step 1) (BR-SAL-037)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a returned cheque's page chooses "Cargar comisión al cliente" and picks the bank's debit movement of that account |
| 2 | Web | Sends `receiptReturnId`, `bankMovementId`, the date, the branch and the reason, with no customer, amount or counter account |
| 3 | System | Takes the customer from the receipt, the amount from the movement and the counter account from the movement's counterpart account; the note is a `CARGO`; the return is shared, then the movement; the rest as the main flow |

#### API Endpoint

`POST /api/v1/customer-notes`: synchronous. `@RequiresPermission("customer_note.create")`. `Idempotency-Key` required.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** (an abono)

```json
{ "kind": "ABONO", "customerId": "…", "noteDate": "2026-12-10", "branchId": "…", "amount": 50000, "counterAccountId": "…",
  "reason": "Descuento pactado con el cliente", "applications": [ { "saleId": "…", "amount": 50000 } ] }
```

**Sample Request** (the fee case): `{ "receiptReturnId": "…", "bankMovementId": "…", "noteDate": "2026-12-10", "branchId": "…", "reason": "Comisión del banco por el cheque devuelto" }`

**Sample Response** `201`, `ETag: "1"`, `Location`: the note `PENDIENTE` (UC-SAL-028).

**Error codes:** `SAL_CUSTOMER_NOTE_FINAL_CONSUMER` (422), `SAL_CUSTOMER_NOTE_ABOVE_BALANCE` (422), `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` (422), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `SAL_FEE_MOVEMENT_INVALID` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `CLI_CUSTOMER_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `IDEMPOTENCY_KEY_REUSED` (422), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-029-01 | A cargo and an abono requested | A customer with a credit sale of 100 000 | A cargo of 30 000; an abono of 50 000 to the sale | `201` each, `ETag: "1"` | `PENDIENTE`, numbers `NRC-` of the year; an open round; no entry; the customer's balance and the sale's balance unchanged; audit `customer_note.request` | api |
| TC-SAL-029-02 | Body (E3) | None | No reason; 501 characters; a future date; amount 0; a cargo with applications; an abono with none; sums that differ; a document twice; both `saleId` and `customerNoteId`; an extra field | `400` each | The field and code of each | api |
| TC-SAL-029-03 | The consumer final, status (E4, E5) | The consumer final; a stopped customer; a sale of another customer | A cargo to each; an abono to the other's sale | `422 SAL_CUSTOMER_NOTE_FINAL_CONSUMER`; `409 CLI_CUSTOMER_STATUS_INVALID`; `400 VALIDATION_FAILED` (`REFERENCE_NOT_ALLOWED`) | Nothing created, no number taken | api |
| TC-SAL-029-04 | Above a balance (E6) | A sale of 100 000 with a posted receipt of 40 000; a posted cargo of 20 000 | An abono of 70 000 to the sale; of 30 000 to the cargo | `422 SAL_CUSTOMER_NOTE_ABOVE_BALANCE` twice | `line`, `balance`, `amount` | api |
| TC-SAL-029-05 | The counter account (E7) | A bank account's ledger account; a role's account; an inactive one; a receivables-group one; an item's; one requiring a business line | A cargo naming each | `422 SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` with the six `reason`s and `dimension` | Nothing created | api |
| TC-SAL-029-06 | The fee case (A1, E8, E9) | A returned cheque and a bank debit note of its bank account; a note of another bank account; a voided one; a credit; a cargo already taking the first | The request from the return and each movement | `201`; `422` with `OTHER_BANK`, `VOIDED`, `NOT_DEBIT`, `TAKEN`; a voided return `409` | The cargo's customer, amount and counter account are the receipt's and the movement's; a second request at once: one `201`, one `TAKEN` | api |
| TC-SAL-029-07 | Permission, tenancy, idempotency (E1, E10) | None | A reader without `customer_note.create`; company B's customer; the same key twice; the same key with another body | `403`; `404`; the same `201` answer; `422 IDEMPOTENCY_KEY_REUSED` | One note | api |
| TC-SAL-029-08 | On screen | The demo's customer | "Nueva nota", a cargo | The note pending in the list | | e2e (web stage) |
| TC-SAL-029-40 | An abono after a refund and a returned cheque (BR-SAL-050) | A sale of 100 000 with a note of 30 000, its cheque confirmed, refunded 30 000 and returned | An abono of 70 001; then 70 000 and a receipt of 30 000 | `422 SAL_CUSTOMER_NOTE_ABOVE_BALANCE` with `balance` 70 000; then both posted | The sale closes; the refunded part is paid by money only | api |
