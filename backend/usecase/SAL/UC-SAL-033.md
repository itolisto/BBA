### UC-SAL-033: Void a customer note

**Goal:** A finance manager undoes a posted note: the customer's balance and the targets' balances go back to what they were.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036, BR-APR-007). A holder of `customer_note.approve` who is neither the note's requester nor its approver voids it with a reason: its entry is reversed through `Postings.voidFor` (on its date while that month is open, else today, BR-JRN-019), the note becomes `ANULADA`, the customer's stored balance goes back and the abono's targets are open again by their applications. A cargo that a posted receipt or abono applies to is not voided: those are voided first.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (holder of `customer_note.approve`, not the requester nor the approver) |
| Trigger | "Anular" on a posted note |

**Preconditions:** Permission `customer_note.approve`; the note `CONTABILIZADA` at the version of `If-Match`; the caller neither requested nor approved it.

**Postconditions (Success):** The note `ANULADA` with `void_reason`, `voided_at`, `voided_by`; its entry `VOIDED` with a reversal `RV`; the customer's balance restored; audit `customer_note.void` (CRITICAL).

**Rules:** BR-SAL-036, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-JRN-019, BR-CLI-005, BR-SAL-050

**Prototype:** none.

**Lock order:** the note `FOR NO KEY UPDATE` → its target sales → its target cargos (id order) → the customer (`Customers.lock`) → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/customer-notes/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 2 | System | Validates the reason (E3); locks the note, checks its status (E4) and version (E5), that the caller is neither requester nor approver (E6) |
| 3 | System | Locks the targets and the customer; for a cargo, refuses while a posted receipt or abono applies to it (E7); for an abono, checks each target is still a document the abono can lower back (a target voided since stays voided) |
| 4 | System | Reverses the entry (E8, E9), sets the note `ANULADA`, moves the customer's balance back, writes the audit |
| 5 | System | Answers `200` with the note, its reversal and the new `ETag` |

**What is owed to the customer** (BR-SAL-050, T-REF stage 4): voiding an abono applied to a sale that owes the customer takes from the payable first, with an `AJ` transfer per sale in the same transaction, never dated before the sale's latest movement. Each transfer writes the `audit_event` `customer_refund_payable.transfer` (WARNING) on the sale, with its number, the signed amount, the entry and the causing document.

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: `403` with `params.permission` = `customer_note.approve`. **E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404`.

**E3: No reason** [api] `VALIDATION_FAILED` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`): `400`.

**E4: Not posted** `SAL_CUSTOMER_NOTE_STATUS_INVALID`: `409` with `params.status`. **E5: Version** `VERSION_CONFLICT` (`412`), [api] `VERSION_REQUIRED` (`428`).

**E6: The requester or the approver voids** `JRN_VOID_BY_AUTHOR` (BR-APR-007): `422` with `params.document` `CUSTOMER_NOTE`, the administrator included. The database refuses it too.

**E7: A cargo already collected or lowered** `SAL_CUSTOMER_NOTE_APPLIED` (BR-SAL-036): a posted receipt or abono applies to the cargo. Answers `409` with `params.collected` and `params.amount`; void those first.

**E8: Period closed** `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-019): only when the current month is closed too. Answers `409`.

**E10: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE`: `503` with `Retry-After: 1`.

#### API Endpoint

`POST /api/v1/customer-notes/{id}/void`: synchronous. `@RequiresPermission("customer_note.approve")`. **`If-Match` required.**

**Sample Request** `{ "reason": "Se aplicó al cliente equivocado" }`

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `SAL_CUSTOMER_NOTE_APPLIED` (409), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-033-01 | A cargo's void | A posted cargo of 30 000, uncollected | A third person voids it | `200`, `ETag: "3"` | `ANULADA`; the entry `VOIDED` with an `RV` mirroring it; the customer's balance back; drift empty | api |
| TC-SAL-033-02 | An abono's void | A posted abono of 50 000 on a sale | A third person voids it | `200` | The sale's balance back up by 50 000; the customer's balance up | api |
| TC-SAL-033-03 | The requester or approver (E6) | A posted note | The requester (an administrator); the approver; a third holder | `422 JRN_VOID_BY_AUTHOR` twice; `200` | `params.document` `CUSTOMER_NOTE` | api |
| TC-SAL-033-04 | A collected cargo (E7) | A posted cargo with a posted receipt of 10 000 on it; another with a posted abono | Void each; void the receipt; void again | `409 SAL_CUSTOMER_NOTE_APPLIED` twice; `200`; `200` | `collected` 10 000; the second void passes | api |
| TC-SAL-033-05 | A closed month (E8) | A note dated in a month closed since | Void | `200` | The reversal dated today (BR-JRN-019) | api |
| TC-SAL-033-07 | State, version, body (E3..E5) | A pending note; a voided one | Void each; no reason; 501 characters; `If-Match: "0"`; none | `409` twice; `400`; `412`; `428` | Unchanged | api |
| TC-SAL-033-08 | Permission, tenancy | A note of company A | A holder without the code; company B | `403`; `404` | | api |
| TC-SAL-033-09 | The database refuses (owner role) | None | A note `ANULADA` with its entry live; a voided cargo with a live application | Refused at commit | `customer_note_check`, `customer_note_holds` | api |
| TC-SAL-033-10 | An abono's void and what is owed (BR-SAL-050) | A sale with an abono, a receipt and a note that owes | Void the abono | The payable falls first, the rest reopens the balance | Ledger and balances agree | api |
| TC-SAL-033-20 | A live refund holds the abono (BR-SAL-052) | A sale with an abono, a receipt and a refund pending | Void the abono; reject the refund; void it | `409 SAL_HAS_REFUNDS`; `200` |  | api |
