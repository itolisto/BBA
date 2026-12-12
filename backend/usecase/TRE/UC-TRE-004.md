### UC-TRE-004: Change a bank account

**Goal:** The finance manager corrects a bank account or takes it out of use.

**Description:** Changes any of the name, bank, type, number, ledger account and the active flag. The currency is not changeable (quetzales only, BR-TRE-002) and is refused as an unknown field. A bank account is never deleted: it is deactivated (BR-TRE-003) and stays in the list. The same rules as at creation apply to a ledger account that is changed. The movements already posted to the old ledger account stay there: the link is only the pointer to read them.


**Revision 14b-5** (2026-12-11; BR-PAY-042): `bankCode` is changeable as `bankName` is (null clears it); the response carries it.
| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Editar" on the account's page, changes, "Guardar"; or "Desactivar" / "Activar" |

**Preconditions:** Permissions `bank.read` and `bank_account.update`.

**Postconditions (Success):** The bank account changed, `version` one higher; an `audit_event` `bank_account.update` with the name and the changed fields before and after.

**Rules:** BR-TRE-002, BR-TRE-003, BR-TRE-007, BR-TRE-008, BR-INV-015, BR-APR-005

**Prototype:** none (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the account's data; changes fields; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/bank-accounts/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-TRE-003 step 3 (no field can be `null`) |
| 4 | System | In one transaction: locks the bank account where the id and the version match; updates it; inserts the `audit_event` |
| 5 | System | Answers `200` with the bank account and the new `ETag` |
| 6 | Web | Shows "Se guardó la cuenta bancaria." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_account.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the account, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body, number used, ledger account cannot be used** (at Step 3) [api] `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E2 to E4 for the fields that can change (BR-INV-015 too, since slice 12a stage 3); `currency` gives `UNKNOWN_FIELD`; a field that is `null` gives `REQUIRED`; keeping the same ledger account is not a clash with itself; an inactive account's new ledger account may be shared with another inactive account without movements, never with one that has movements (`NOT_UNIQUE`) |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: A bank account with movements keeps its ledger account** (at Step 4) [api] `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `ledgerAccountId` other than the stored one on a bank account with `hasMovements`: answers `409`; nothing changes; the database guard refuses it too. **6c-2 (built):** a posted supplier payment sets `hasMovements` too (BR-TRE-008); a bank account with only pending payments can still change its ledger account or be deactivated, and those payments' approval is then refused (UC-PAY-009 E6, E7); tested under UC-PAY-009 (TC-PAY-009-06). **7b-1** (designed with UC-SAL, built with it): a cash sale received on the bank account sets `hasMovements` as well (BR-TRE-008 as revised; UC-SAL-003 A6, tested by TC-SAL-003-05). **7b-2** (designed with UC-SAL, 2026-11-25): so does a customer's receipt into it (UC-SAL-009 A3, tested by TC-SAL-009-03). **7d** (built with UC-POS, 2026-11-26): so does a cash session's deposit into it (UC-POS-004 step 5, tested by TC-POS-004-02); the web's E6 text names the deposits too |
| 2 | Web | The dialog shows the ledger account read-only on such an account |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the bank account as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

**A2: Deactivate or reactivate** (at Step 1) (BR-TRE-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Desactivar" or "Activar" sends `{ "active": false }` or `{ "active": true }`; an inactive account stays in the list with its state; closing it frees its number for another account and, when it has no movements, its ledger account too (BR-TRE-002); reactivating it is refused with `NOT_UNIQUE` while another active account holds either |

#### API Endpoint

`PATCH /api/v1/bank-accounts/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body: any of `name`, `bankName`, `accountType`, `accountNumber`, `ledgerAccountId`, `active`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "name": "BAC Monetaria operaciones", "active": true }
```

**Sample Response** `200`, `ETag: "2"`: the bank account with the new name.

**Error codes:** `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-004-01 | Change on screen | A bank account the spec creates in the second demo company as its administrator (deactivated in `finally`) | "Editar", change the name, "Guardar" | The notice; the page shows the new name | The list shows it | e2e |
| TC-TRE-004-02 | Change and audit | A bank account | `{ "name": "…", "accountNumber": "…" }` | `200`, `version` +1 | One `audit_event` `bank_account.update` with before and after of the changed fields; `{}` and the stored values again give `200` at the same `version` and no event | api |
| TC-TRE-004-03 | Stale and missing `If-Match` | A bank account at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Account unchanged; no audit event | api |
| TC-TRE-004-04 | Deactivate | An active bank account | `{ "active": false }` | `200`, inactive | Still listed and returned by id; a new account may take its ledger account, and then reactivating it is refused with `NOT_UNIQUE` on both fields; there is no endpoint that deletes it; not found for another tenant's id (`404`), no permission `403` with `bank_account.update` | api |
| TC-TRE-004-06 | A bank account with movements | A bank account with a recorded deposit, then deactivated | Change its `ledgerAccountId`; a new bank account on its ledger account; an inactive bank account without movements changed to its ledger account | `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS`; `400 VALIDATION_FAILED` with `NOT_UNIQUE` on `ledgerAccountId` (both) | Its other fields still change; as the owner role, the database refuses the change of ledger account | api |
| TC-TRE-004-07 | A new ledger account that an item controls (E3, slice 12a stage 3) | As TC-TRE-003-07; a bank account on 111020104 without movements | Change it to 113020101; to 112040105; to 111020105; as the owner, to 113020101 | `400` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId` twice; `200`; the database refuses the update | Tested in `purchasing` | api |
| TC-TRE-004-05 | Validation | Two bank accounts; a grouping account | `currency`; `"accountNumber": null`; the other account's number at the same bank; the other account's ledger account; the grouping account | `400 VALIDATION_FAILED` for each | `UNKNOWN_FIELD`, `REQUIRED`, `NOT_UNIQUE` on `accountNumber`, `NOT_UNIQUE` on `ledgerAccountId`, `REFERENCE_NOT_ALLOWED`; the account unchanged | api |

**The bank movement's shape** (`BankMovementResponse`), in every answer of UC-TRE-005 to UC-TRE-008:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `kind` | `DEPOSITO`, `NOTA_CREDITO_BANCARIA`, `NOTA_DEBITO_BANCARIA` or `TRANSFERENCIA` |
| `bankAccount` | `{ id, name, bankName, active }` of the bank account the movement is recorded on (for a transfer, the one the money leaves) |
| `destinationBankAccount` | The same for the account a transfer pays into; `null` for the other kinds |
| `counterpartAccount` | `{ id, code, name }` of the other side of a deposit or a bank note; `null` for a transfer |
| `date` | ISO date: the day of the movement at the bank and of its entry |
| `amount` | Cents, above zero |
| `bankReference` | The bank's slip, note or transfer number |
| `concept` | Text, the entry's concept |
| `branch`, `costCenter`, `businessLine`, `project` | `{ id, code, name, active }` of each dimension value the movement carries, or `null` |
| `status` | `REGISTRADO` or `ANULADO` |
| `entry` | `{ id, number, status }` of its journal entry |
| `reversal` | `{ id, number }` of the entry's reversal once voided, else `null` |
| `voidReason`, `voidedAt`, `voidedBy`, `voidedByName` | Set once voided, else `null`; the name read through the audit module's directory of people |
