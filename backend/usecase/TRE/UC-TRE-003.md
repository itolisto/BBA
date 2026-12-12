### UC-TRE-003: Create a bank account

**Goal:** The finance manager registers a bank account of the company and ties it to its ledger account.

**Description:** Creates the bank account with its bank, type, number, name and ledger account. The ledger account must be a posting, active asset account (family 1) of the company that no other bank account names (BR-TRE-002). The currency is quetzales.


**Revision 14b-5** (2026-12-11; BR-PAY-042): the body may carry `bankCode`, a code of the list of banks (`org.api.BankInstitutions`: `BI`, `BAC`, `GYT`, `INTERNACIONAL`, `BANRURAL`, `BANTRAB`, `PROMERICA`, `AGROMERCANTIL`, `VIVIBANCO`, `CITIBANK`, `INTERBANCO`, `AZTECA`; provisional, to the treasurer), kept beside the free-text `bankName`; an unknown code is `VALIDATION_FAILED` (`NOT_ALLOWED_VALUE`). Without a code the account cannot pay a supplier by `ACH` or `ELECTRONICO`.
| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Nueva cuenta bancaria" on the list, fills the dialog, "Crear" |

**Preconditions:** Permissions `bank.read` and `bank_account.create`; for the picker of the ledger account, `account.read`.

**Postconditions (Success):** A bank account; an `audit_event` `bank_account.create` with the name, the bank, the number and the ledger account's code.

**Rules:** BR-TRE-002, BR-TRE-007, BR-INV-015, BR-APR-005

**Prototype:** none: the prototype has no bank-account master (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva cuenta bancaria": name, bank, type (Monetaria by default), number, and the ledger account picked from the active posting asset accounts; fills it and clicks "Crear" |
| 2 | Web | Sends `POST /api/v1/bank-accounts` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused); checks the ledger account (BR-TRE-002), reading it shared |
| 4 | System | In one transaction: inserts the bank account (the unique indexes refuse a number already used at the bank and a ledger account already named) and the `audit_event` `bank_account.create` |
| 5 | System | Answers `201` with the bank account, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se creó la cuenta bancaria." and opens its page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_account.create` |
| 2 | Web | A user without it sees no "Nueva cuenta bancaria" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`name`, `bankName`, `accountNumber`, `ledgerAccountId`), `TOO_LONG`, `INVALID_FORMAT` (`accountNumber` with a character other than digits, spaces and dashes; a UUID), `NOT_ALLOWED_VALUE` (`accountType` outside the two; `currency` other than `GTQ`), `UNKNOWN_FIELD` (`active`, `id` or an unknown field) |

**E3: Ledger account cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-TRE-002, BR-TRE-007, BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account of the company: `REFERENCE_NOT_FOUND`; a grouping account, one that is not an asset account (not family 1), one named by a system role other than `BANK`, or one in the group of the receivables, suppliers or inventory account (BR-TRE-007): `REFERENCE_NOT_ALLOWED`; an inactive account: `REFERENCE_INACTIVE`; an account another bank account already names: `NOT_UNIQUE` on `ledgerAccountId`. All on `ledgerAccountId`. **Since slice 12a stage 3 (built 2026-12-02)** the same `REFERENCE_NOT_ALLOWED` for an account a catalogue node or a product names as inventory, sales or cost, or one in the group of an inventory account one names, the node or product active or not (BR-INV-015; asked through `ledger.api.ControlledAccounts`; the database refuses it too, `bank_account_item_guard`) |

**E4: Number already used at the bank** (at Step 4) `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another bank account of the company has the same bank (ignoring case) and the same number: field error `NOT_UNIQUE` on `accountNumber`. Two requests at once: the unique index refuses the second the same way |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` header, or one that is not a UUID: `400 VALIDATION_FAILED` with the field error on `Idempotency-Key`. The same key with the same body answers the stored `201` again, with no second bank account; with another body `422 IDEMPOTENCY_KEY_REUSED`; while the first is running `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/bank-accounts`: synchronous. **`Idempotency-Key` required.** Body: `name`, `bankName`, `accountType` (default `MONETARIA`), `accountNumber`, `currency` (default `GTQ`, the only value), `ledgerAccountId`. Limits: `name` 1 to 80, `bankName` 1 to 80, `accountNumber` 1 to 30 (digits, spaces, dashes; trimmed).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "name": "BAC Monetaria", "bankName": "BAC Credomatic", "accountType": "MONETARIA", "accountNumber": "90-123-456-7",
  "ledgerAccountId": "0193c1a0-2b00-7a10-8c01-000000000a02" }
```

**Sample Response** `201`, `Location: /api/v1/bank-accounts/{id}`, `ETag: "1"`: the bank account with `currency` `GTQ` and `active` true.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-003-01 | Create on screen | The administrator of the second demo company | "Nueva cuenta bancaria", fill the data, pick an account, "Crear" | The notice; the account's page | The account shows in the list; in `finally` it is deactivated, which frees its ledger account and number for the next run (BR-TRE-002) | e2e |
| TC-TRE-003-02 | Created with audit | An active posting asset account | The sample request | `201`, `Location`, `ETag: "1"` | `currency` `GTQ`, `accountType` `MONETARIA`, active; one `audit_event` `bank_account.create` with name, bank, number and ledger account code in `after` | api |
| TC-TRE-003-03 | Validation | A bank account at the same bank with number `90-123-456-7` on account `111020102`; a grouping account, an inactive account, a liability account | Number `12 AB`; `accountType` `CORRIENTE`; `currency` `USD`; `"active": false`; the same number at the same bank in other case; a ledger account that is grouping, inactive, a liability, already named, unknown | `400 VALIDATION_FAILED` for each | `INVALID_FORMAT`, `NOT_ALLOWED_VALUE` twice, `UNKNOWN_FIELD`, `NOT_UNIQUE` on `accountNumber`, then on `ledgerAccountId`, `REFERENCE_NOT_ALLOWED` twice, `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`; nothing saved | api |
| TC-TRE-003-04 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one bank account; then `422 IDEMPOTENCY_KEY_REUSED` | One bank account | api |
| TC-TRE-003-05 | No permission | A user with `bank.read` only | `POST /bank-accounts` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank_account.create` | api |
| TC-TRE-003-06 | A controlled ledger account | The chart with the system roles of the demo (cash `111010101`, bank `111020101`, receivables `112010102`, inventory `113010201`, IVA credit `112020101`) | Ledger account `111010101`; `112010102`; `112010103` (beside receivables); `112020101` (IVA credit); then `111020101` (the bank role) and, as the owner, an insert on `113010201` | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId` for the first four; `201` for the bank role's account; the database refuses the insert | Nothing written by the refusals | api |
| TC-TRE-003-07 | An item's controlled account (E3, slice 12a stage 3) | A product naming 113020101 as inventory and another naming 112040104 as inventory | Create with 113020101; with 112040105 (beside the second); with 111020104; as the owner, insert one on 112040106 | `400` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId` twice; `201`; the database refuses the insert (`bank_account_item_guard`) | Tested in `purchasing`, which sees inventory and treasury | api |
| TC-TRE-003-08 | A node's sales account for a branch (E3, T-PRICE stage 4, R-21 b) | As TC-TRE-003-07; as the owner, a node naming 111020105 for a branch (an asset account only the owner can name there: the application refuses one outside the income family, and a bank's ledger account is an asset one, BR-TRE-002) | Create with 111020105; as the owner, insert one on 111020105 | `400` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId`; the database refuses the insert (`bank_account_item_guard`, BR-INV-015) | Tested in `purchasing` | api |
