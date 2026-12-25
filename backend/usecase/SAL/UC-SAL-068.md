### UC-SAL-068: Confirm a receipt's cheque

**Goal:** Treasury records that the bank paid a customer's cheque, so that its money may be counted as the company's (a refund waits for it, V344 T-REF part 5b).

**Description:** On a posted receipt of form `CHEQUE`, treasury confirms by hand that the bank released the funds and gives the date (V344:Q3f, BR-SAL-053). A line on the bank statement is no proof and confirms nothing. The confirmation posts no entry and changes no balance. A confirmed cheque can still come back unpaid: the return is recorded as always (V344:Q3g, UC-SAL-011).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Confirmar fondos del cheque" on a cheque receipt's page, writes the date and confirms |

**Preconditions:** Permissions `receipt.confirm_cheque` and `bank.read`. The receipt is `CONTABILIZADO`, of form `CHEQUE`, and not confirmed.

**Postconditions (Success):** The receipt holds `funds_released_on`, `funds_confirmed_at` and `funds_confirmed_by`, its `version` one higher; an `audit_event` `receipt.confirm_cheque` (INFO) with the number, the cheque's reference, the amount, the date and the sales' numbers. No journal entry, no balance moved.

**Rules:** BR-SAL-053, BR-SAL-020, BR-SAL-022, BR-APR-005

**Prototype:** none: no prototype confirms a cheque; the user proposed it (V344:Q3f).

**Lock order:** the receipt `FOR NO KEY UPDATE` → its sales in id order `FOR NO KEY UPDATE` ("Entities", "The receipts", "Lock order"). No customer and no period: nothing is posted and no balance changes.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Confirmar fondos del cheque"; the dialog names the receipt, the cheque's number and the amount, and asks for the date the bank released the funds (today by default, from the receipt's date to today). The user confirms |
| 2 | Web | Sends `POST /api/v1/receipts/{id}/confirm-cheque` with `{ "fundsReleasedOn": "YYYY-MM-DD" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body and requires `bank.read` |
| 4 | System | In one transaction: locks the receipt; checks it is a `CHEQUE` receipt, `CONTABILIZADO`, not confirmed, then the version, then the date; locks its sales; writes the date, the time and the user, raising the version; inserts the `audit_event` |
| 5 | System | Answers `200` with the receipt, its `chequeConfirmation` and the new `ETag` |
| 6 | Web | Shows "Se confirmaron los fondos del cheque de {REC}." and, on the page, the date, who confirmed and when |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `receipt.confirm_cheque`, or `bank.read` when only that one is missing, before any row is read |
| 2 | Web | A user without both sees no "Confirmar fondos del cheque" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Not a cheque** (at Step 4) [api] `SAL_RECEIPT_NOT_CHEQUE` (BR-SAL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt's form is `EFECTIVO`, `TRANSFERENCIA` or `DEPOSITO`. Answers `422` with `params.form`; nothing changes. The database refuses it too (`receipt_funds_confirmation_ck`) |

**E4: Not posted** (at Step 4) `SAL_RECEIPT_STATUS_INVALID` (BR-SAL-020, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt is `ANULADO` or `DEVUELTO`. Answers `409` with `params.status`; nothing changes. The database refuses it too (`receipt_guard`) |
| 2 | Web | Reloads the receipt |

**E5: Already confirmed** (at Step 4) `SAL_CHEQUE_ALREADY_CONFIRMED` (BR-SAL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt holds a confirmation, also when two confirmations run at once and the other got there first. Answers `409`; nothing changes. Another date needs the confirmation removed first (UC-SAL-069). The database refuses a confirmation changed in place too |
| 2 | Web | Reloads the receipt |

**E6: Date out of range** (at Step 4) `VALIDATION_FAILED` (BR-SAL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A date before the receipt's date or after today in Guatemala: `400` with `OUT_OF_RANGE` on `fundsReleasedOn`, `params.min` and `params.max`; no date, a malformed one or another field: `REQUIRED`, `INVALID_FORMAT`, `UNKNOWN_FIELD`. The database bounds the date too (`receipt_funds_released_on_ck`) |
| 2 | Web | The dialog says under the date what is wrong and sends nothing |

**E7: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current`; a missing `If-Match` answers `428 VERSION_REQUIRED` |
| 2 | Web | Reloads the receipt |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: The confirmed cheque comes back unpaid** (after Step 6) (BR-SAL-022, V344:Q3g)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The return is recorded as for any cheque (UC-SAL-011): a confirmation never refuses it. The `DEVUELTO` receipt keeps the confirmation as history; its money counts nowhere |
| 2 | System | If the return is voided (UC-SAL-012) the confirmation is cleared: treasury confirms the cheque again |

**A3: The receipt is voided** (after Step 6) (BR-SAL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The void (UC-SAL-010) is not refused by the confirmation; the `ANULADO` receipt keeps it as history |

#### API Endpoint

`POST /api/v1/receipts/{id}/confirm-cheque`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: nothing is posted, and a repeat finds the cheque confirmed (`409 SAL_CHEQUE_ALREADY_CONFIRMED`).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "fundsReleasedOn": "2026-11-27" }
```

**Sample Response** `200`, `ETag: "2"`: the receipt (UC-SAL-008) with

```json
{ "chequeConfirmation": { "fundsReleasedOn": "2026-11-27", "confirmedAt": "2026-11-27T16:00:00Z", "confirmedBy": { "id": "0195…", "name": "Tesorería" } } }
```

**Error codes:** `SAL_RECEIPT_NOT_CHEQUE` (422), `SAL_RECEIPT_STATUS_INVALID` (409), `SAL_CHEQUE_ALREADY_CONFIRMED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-068-01 | Confirm and remove on screen | A cheque receipt the spec records on its own credit sale | The treasurer: "Confirmar fondos del cheque", the date, confirm; then "Quitar confirmación" (UC-SAL-069) | Both notices; the page shows the date and who confirmed, then "Sin confirmar" | The finance manager, without `receipt.confirm_cheque`, sees neither button; in `finally` the receipt and the sale are voided | e2e |
| TC-SAL-068-02 | Confirm a cheque | A posted `CHEQUE` receipt | `POST` with a date between its date and today | `200`, `ETag: "2"`, `chequeConfirmation` with the date, the time and the user | No journal entry and no balance changed; `GET` answers the same; one `audit_event` `receipt.confirm_cheque` | api |
| TC-SAL-068-03 | What cannot be confirmed (E3, E4, E5) | A bank receipt; a voided cheque; a returned cheque; a confirmed one | `POST` each | `422 SAL_RECEIPT_NOT_CHEQUE` with `form`; `409 SAL_RECEIPT_STATUS_INVALID` with `ANULADO`, `DEVUELTO`; `409 SAL_CHEQUE_ALREADY_CONFIRMED` | Nothing changes, no audit event | api |
| TC-SAL-068-04 | The date and the body (E6) | A cheque receipt dated before today | The day before its date; tomorrow; none; `"27/11/2026"`; an extra field; the receipt's date; today | `400` (`OUT_OF_RANGE` with `min`, `max` twice; `REQUIRED`; `INVALID_FORMAT`; `UNKNOWN_FIELD`); `200` for each end of the range | A refused request changes nothing | api |
| TC-SAL-068-05 | Versions (E7) | A cheque receipt at version 1 | `If-Match: "0"`; no header | `412` with `current` 1; `428` | Unchanged | api |
| TC-SAL-068-06 | Permissions and tenant isolation (E1, E2) | A cheque receipt of tenant A | As the finance manager; with `receipt.confirm_cheque` and no `bank.read`; as a user of B holding both; an id that is no UUID | `403 AUTH_FORBIDDEN` with `receipt.confirm_cheque`; with `bank.read`; `404`; `404` | Unchanged; UC-SAL-069 answers the same | api |
| TC-SAL-068-07 | Two confirmations at once (E5) | A posted cheque receipt | Two `POST` at once by two users, several rounds | One `200`; the other `409 SAL_CHEQUE_ALREADY_CONFIRMED` or `412` | One confirmation, one audit event, version 2 | api |
| TC-SAL-068-08 | The database refuses hand-made rows (BR-SAL-053) | A bank receipt, cheque receipts posted, confirmed and returned | As the owner role: a confirmation on a bank receipt; a date without person and time; a date before the receipt's or after the confirmation's day; a confirmation changed in place; one with another writer's id; one that also changes the amount; one on a voided or returned receipt; a return's void that keeps it | Each refused by `receipt_guard` or the checks | Rows unchanged | api |
| TC-SAL-068-09 | The money a refund may count (BR-SAL-053) | A sale collected by a transfer with IVA withheld, a confirmed cheque and an unconfirmed one; then the cheque confirmed, a receipt voided | The module's reader of a sale's money (for part 5b) | Received without the IVA withheld; confirmed leaves out the unconfirmed cheque, which is listed with its number; the latest release date and who confirmed | A voided or returned receipt counts nothing; another tenant reads nothing | api |
