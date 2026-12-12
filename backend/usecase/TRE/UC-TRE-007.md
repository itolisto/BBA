### UC-TRE-007: Record a bank movement

**Goal:** The treasurer records what the bank did on an account of the company, and it is in the books at once.

**Description:** Records a deposit, a bank credit note, a bank debit note or a transfer between two of the company's bank accounts (BR-TRE-004), and posts its journal entry in the same transaction through `ledger.api.Postings` (BR-TRE-006, ADR-0016). A deposit or a credit note posts `IN` (debit the bank account's ledger account, credit the other account); a debit note posts `EG` (debit the other account, credit the bank account); a transfer posts `TB` (debit the receiving bank account, credit the sending one). Line 1 of the entry is always the bank account the movement is recorded on, line 2 the other side. The other account of a deposit or a note is any active posting account except a bank account's, those the system roles name (cash aside) and those beside a receivables, suppliers or inventory account (BR-TRE-005). The movement's dimension values go on both lines; each line must carry the values its account requires (BR-JRN-013). The movement has no number of its own: the entry's number and the bank's reference identify it. It needs no approval.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar movimiento" on the list or on a bank account's page, fills the dialog, "Registrar" |

**Preconditions:** Permissions `bank.read` and `bank_movement.create`; for the pickers, `account.read` (the other account) and `dimension.read` (the dimension values). An open accounting period for the date.

**Postconditions (Success):** A movement `REGISTRADO`; its journal entry `POSTED` with origin `TREASURY`, the document `BANK_MOVEMENT` and purpose `MAIN`, the next number of its type and year, `reference` the bank's reference; the bank account (both, for a transfer) marked as having movements (BR-TRE-002); an `audit_event` `bank_movement.create` and the ledger's `journal_entry.post`.

**Rules:** BR-TRE-002, BR-TRE-004, BR-TRE-018, BR-TRE-005, BR-TRE-006, BR-INV-015, BR-JRN-001, BR-JRN-003, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005

**Prototype:** none: no screen or function records a bank movement (see "Prototype parity"). The nearest are the supplier payment (`bba18PostPayment` L5837: date, amount, bank, method, reference required, "El período del pago no está abierto.", entry `EG`) and the customer receipt (L1049, entry `IN`), whose shape this follows.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the movement's reference is claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) on its bank account as its kind (`DEPOSITO`, `NOTA_CREDITO` for a credit note, `NOTA_DEBITO` for a debit note, `TRANSFERENCIA`), and a transfer's on its destination account too, after the validation and before the entry (E8).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar movimiento": bank account (the page's, when opened from a bank account), kind (Depósito by default), date (today), amount, the bank's reference, concept, and either the other account or, for a transfer, the receiving bank account; then sucursal, centro de costo, línea de negocio and proyecto, prefilled from the other account's defaults (BR-DIM-002); fills it and clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/bank-movements` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; the fields of the kind; unknown fields refused) |
| 4 | System | In one transaction: reads the bank account (and the receiving one), locked shared in id order, and checks each is the company's and active, and that a transfer's two differ (BR-TRE-004); reads the other account locked shared and checks it (BR-TRE-005); checks the dimension values are the company's |
| 5 | System | Posts the entry through `Postings.post` (UC-JRN-001's checks and SQL: the accounts posting and active, the dimensions each line requires and their state, the period of the date open under a shared lock, the next number of `IN`, `EG` or `TB` for the year); inserts the movement `REGISTRADO` with its entry (a trigger marks its bank accounts as having movements); inserts the `audit_event` `bank_movement.create` (kind, bank account, amount, the bank's reference, the entry's number) |
| 6 | System | Answers `201` with the movement, `Location` and `ETag` |
| 7 | Web | Closes the dialog, shows "Se registró el movimiento <número de partida>." and opens the movement's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_movement.create` |
| 2 | Web | A user without it sees no "Registrar movimiento" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`kind`, `bankAccountId`, `date`, `amount`, `bankReference`, `concept`; `counterpartAccountId` for a deposit or a note; `destinationBankAccountId` for a transfer), `INVALID_FORMAT` (a date, a UUID, an amount that is not an integer), `OUT_OF_RANGE` (`amount` below 1 or above 1 000 000 000 000, with `min` and `max`), `TOO_LONG` (`bankReference` over 30, `concept` over 200), `NOT_ALLOWED_VALUE` (`kind` outside the four), `UNKNOWN_FIELD` (`counterpartAccountId` on a transfer, `destinationBankAccountId` on the other kinds, `status`, `id` or an unknown field) |

**E3: Bank account cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `bankAccountId` or `destinationBankAccountId`: `REFERENCE_NOT_FOUND` for an id that is not a bank account of the company, `REFERENCE_INACTIVE` for an inactive one; a transfer to the same account: `NOT_ALLOWED_VALUE` on `destinationBankAccountId` |

**E4: The other account cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-TRE-005, BR-INV-015). Since slice 14h (2026-12-11; the user's N-9 b1) the accounts of the tax roles a payment to SAT debits (BR-TAX-026: `VAT_DEBIT` and the five tax roles) are refused through the same clause, as any role's account; one beside them that no role names stays allowed (TC-TRE-007-14)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `counterpartAccountId`: `REFERENCE_NOT_FOUND` for an id that is not an account of the company; `REFERENCE_NOT_ALLOWED` for a grouping account, the ledger account of any bank account of the company (active or not), an account a system role other than `CASH` names (**7d**, built 2026-11-26, the user's decision: any system role, the cash account included, so cash reaches a bank only through a cash session's deposit, UC-POS-004; BR-TRE-005 as revised; tested under UC-POS-004, TC-POS-004-11), or an account in the group (same parent) of the account the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` names, and, since slice 12a stage 3 (built 2026-12-02), an account a catalogue node or a product names as inventory, sales or cost or in the group of one it names as inventory, the node or product active or not (BR-INV-015, BR-TRE-005 as widened; the application's alone, as the group clause); `REFERENCE_INACTIVE` for an inactive account. A dimension id that is not a value of its kind in the company: `REFERENCE_NOT_FOUND` on `branchId`, `costCenterId`, `businessLineId` or `projectId` |
| 2 | Web | The picker offers active posting accounts and leaves out the bank accounts' and the system roles' (cash aside); a refusal reads "Esta cuenta no se puede usar en un movimiento bancario" |

**E5: The posting is refused** (at Step 5) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for the date (`409`), the period closed (`409`, `year` and `month`), the bank account's ledger account inactive (`422`, its code), a line without a value its account requires or with an inactive value (`422`, `line` 1 for the bank account and 2 for the other side). Nothing is saved and no number is taken Since slice 13b: recorded from a bank statement line, the document stays in its month and a closed month refuses it (UC-JRN-001 A-late step 3); otherwise its entry posts today in the current month, the document keeping its date (BR-JRN-018). |
| 2 | Web | Shows the ledger's message for the code in the dialog and keeps the values |

**E6: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: the same key with the same body answers the stored `201` again, with no second movement and no second entry |

**E7: Waited too long for a lock** (at Step 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-JRN-001 E16 (a close of the period holds it): `503` with `Retry-After`; nothing is saved |

**E8: Bank reference already used** (at Step 5, since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reference (compared upper-cased without spaces, a cheque's without its leading zeros) is held on the bank account, or a transfer's destination, as the same kind, by another live document of any module: `409` with `params.documentType` and `params.documentId`; nothing is saved |

#### Alternative Flows

**A1: A transfer between own accounts** (at Step 1) (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Transferencia entre cuentas propias": the other account gives way to "Cuenta destino", the other active bank accounts of the company |
| 2 | System | Posts `TB`: line 1 credits the sending bank account's ledger account, line 2 debits the receiving one's; both bank accounts are marked as having movements |

**A2: A debit note** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Nota de débito bancaria" (a fee, a charge) and picks the expense account |
| 2 | System | Posts `EG`: line 1 credits the bank account, line 2 debits the other account. A fee's IVA is not split: the whole amount goes to the account picked (the accountant's question on bank fees' IVA is open) |

#### API Endpoint

`POST /api/v1/bank-movements`: synchronous. **`Idempotency-Key` required** (it posts an entry: a retry must not post twice). Body: `kind`, `bankAccountId`, `date`, `amount` (cents), `bankReference` (1 to 30, trimmed), `concept` (1 to 200, trimmed), `counterpartAccountId` (deposit and notes) or `destinationBankAccountId` (transfer), and optionally `branchId`, `costCenterId`, `businessLineId`, `projectId`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "kind": "NOTA_DEBITO_BANCARIA", "bankAccountId": "0193c1a0-2b00-7a10-8c01-000000000k01", "date": "2026-11-30",
  "amount": 4500, "bankReference": "ND-30112026", "concept": "Comisión por manejo de cuenta",
  "counterpartAccountId": "0193a5c2-8a00-7b10-9c01-0000000006c2", "costCenterId": "0193c1a0-1b00-7a10-8c01-000000000c01" }
```

**Sample Response** `201`, `Location: /api/v1/bank-movements/{id}`, `ETag: "1"`: the movement's shape with `status` `REGISTRADO` and `entry` `{ "number": "EG-2026-000001", "status": "POSTED" }`.

**Error codes:** `VALIDATION_FAILED` (400), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

**7d** (built 2026-11-26): from the build of 7d the cash account is refused as the other side (E4), so TC-TRE-007-01 and TC-TRE-007-02 deposit against another account ("Depósitos en tránsito"), and TC-TRE-007-06 expects `REFERENCE_NOT_ALLOWED` for the cash account too; the new case is UC-POS-004's (TC-POS-004-11).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-007-01 | Record on screen | The treasurer of the first demo company; an open period | "Registrar movimiento", a deposit of Q5,000.00 against cash with a reference, "Registrar" | The notice with the entry's number; the movement's page | The movement shows on the bank account's page; in `finally` it is voided as the finance manager | e2e |
| TC-TRE-007-02 | A deposit posts its entry | An active bank account on `111020101`; the cash account | The sample, as a deposit of 500000 against cash | `201`, `Location`, `ETag: "1"` | `REGISTRADO`; the entry `IN-<year>-…` is `POSTED`, origin `TREASURY`, `reference` the bank's reference, `document` the movement; line 1 debits `111020101` 500000, line 2 credits cash; the bank account's `hasMovements` true; one `bank_movement.create` and one `journal_entry.post` | api |
| TC-TRE-007-03 | Each kind's sides and type | Two active bank accounts; an income and an expense account | A credit note; a debit note; a transfer | `201` each | `IN` debit bank / credit income; `EG` debit expense / credit bank; `TB` debit the receiving ledger account / credit the sending one, line 1 the sending; both accounts of the transfer marked | api |
| TC-TRE-007-04 | Validation | none | Each missing field; `amount` 0 and 1 000 000 000 001; `kind` `RETIRO`; a 31-character reference; `counterpartAccountId` on a transfer; `destinationBankAccountId` on a deposit; `"status": "ANULADO"` | `400 VALIDATION_FAILED` each | The field codes of E2 on their fields; every error in one answer; nothing saved | api |
| TC-TRE-007-05 | Bank accounts that cannot be used | An inactive bank account; another tenant's | Record on each; a transfer to the same account | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE` on `destinationBankAccountId`; nothing saved | api |
| TC-TRE-007-06 | The other account (BR-TRE-005) | The accounts the system roles name; a bank account's ledger account (an inactive bank account's too); a grouping account; another receivables and another suppliers account beside the role's; an inactive account; the cash account; deposits in transit | A deposit against each | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` for the roles (receivables, suppliers, inventory, IVA, sales), the bank ledger accounts, the grouping account and the two siblings, `REFERENCE_INACTIVE` for the inactive one; `201` for cash and for deposits in transit | Nothing saved for the refusals; an unknown dimension id gives `REFERENCE_NOT_FOUND` on its field | api |
| TC-TRE-007-07 | The ledger refuses | A closed period, and since slice 13b the current month closed too (refused for the current month: a closed month alone posts late, BR-JRN-018); a month with no period; an expense account that requires a cost centre; an inactive cost centre | A movement on each | `409 JRN_PERIOD_CLOSED`, `409 JRN_PERIOD_MISSING`, `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2, `422 JRN_LINE_DIMENSION_INACTIVE` | No movement, no entry, no number taken (the next movement takes the number the refused one would have) | api |
| TC-TRE-007-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice; then `422 IDEMPOTENCY_KEY_REUSED` | One movement and one entry | api |
| TC-TRE-007-09 | Tenant isolation and no permission | Tenants A and B | As B, a movement on A's bank account and against A's account; as a user with `bank.read` only | `400` with `REFERENCE_NOT_FOUND` on both fields; `403 AUTH_FORBIDDEN` with `bank_movement.create` | Nothing saved in A | api |
| TC-TRE-007-10 | The database keeps the movement and its entry together | A recorded deposit | As the owner role: a movement whose entry does not exist or names another document; a movement `ANULADO` whose entry is `POSTED`; a change of the amount, the kind or the bank account; a delete; the movement's entry voided alone by SQL, with a proper reversal; an entry inserted with the document of a movement that does not exist, or of a voided movement whose entry it is not | The database refuses each at commit or at once | The deferred checks (the movement's and the journal's side) and the guard name the failure; the entry stays `POSTED`; no delete grant for the application role | api |
| TC-TRE-007-11 | The other side an item controls (E4, slice 12a stage 3) | A product naming 411010202 as sales, 511010101 as cost and another 112040104 as inventory | A bank debit note against 511010101; 411010202; 112040102 (beside the inventory account); 612010110 | `400` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` three times; `201` | Tested in `purchasing` | api |
| TC-TRE-007-12 | A reference once per bank account and kind (E8, BR-TRE-018) | A live deposit `B-100` on account A; a live receipt by `DEPOSITO` `B-101` into A | A deposit `b-1 00` on A (the same key); a deposit `B-101` on A; a credit note `B-100` on A; a deposit `B-100` on B; a transfer `TR-5` from B to A, then a transfer `TR-5` from A to B; void the first deposit, then a deposit `B-100` on A | `409 TRE_REFERENCE_DUPLICATE` twice; `201` (another kind); `201`; `201`, then `409` (the first one's claim on its destination A); `200`, `201` | Both accounts' `TRANSFERENCIA` claims of the first transfer live | api |
| TC-TRE-007-13 | The registry's backfill claims each live reference once (BR-TRE-018) | A scratch database before `V20261211130000` with, in one company, a deposit `DEP-1` and a later receipt by `DEPOSITO` `dep-1` on account A, a transfer `TR-1` A to B, a voided deposit, a voided cheque `00123`, a rejected `ACH`, a posted `ELECTRONICO` `E 1`, a legacy `TRANSFERENCIA` payment, a voided and a cheque receipt; another company's deposit `DEP-1` | Run the migrations | The deposit's, the voided cheque's (`123`), the electronic payment's (`E1`) and the transfer's two claims (A and B) only; the receipt's duplicate unclaimed; the other company's claim | FORCE back on the five documents' tables, the registry forced with its guard | api |
| TC-TRE-007-14 | The tax roles' accounts (E4, slice 14h; BR-TRE-005 as widened by the user's N-9 b1) | A debit note against 211020209 before any role names it; then `VAT_DEBIT`, `ISR_PAYABLE`, `ISR_ANNUAL_PAYABLE`, `ISR_PREPAYMENT`, `ISO_PAYABLE` and `VAT_SPECIAL_WITHHELD` named on 211020201, 211020202, 211020205, 112020103, 211020209 and 211020206 | A debit note against each; one against 211020203 "ISR empleados", which no role names | `201` before; `400` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` six times; `201` | The role clause and `bank_movement_guard` refuse them with no change of their own | api |
