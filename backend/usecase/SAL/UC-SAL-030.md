### UC-SAL-030: Approve a customer note

**Goal:** A finance manager or accountant, another person than the requester, approves a note so that it posts and moves the customer's balance.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036, ADR-0017 amendment 13). The approval takes the round's one step (`Approvals.approve`, which refuses the requester, BR-APR-002) and, in the same transaction, posts the note's entry through `Postings.post` (type `AJ`, origin `SALES`, document `CUSTOMER_NOTE`, purpose `MAIN`, dated as every document, BR-JRN-018, the document date kept as the note's). A cargo: line 1 debit the customer's receivables account (its own, else the role `RECEIVABLES`'s), line 2 credit the counter account, both with the note's branch and dimensions. An abono: line 1 debit the counter account, then one credit per application copying its target's own receivable line (account, branch and dimensions as issued; BR-JRN-016 as widened). The customer's stored balance moves by the amount, up for a cargo, down for an abono, in the same transaction.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or accountant (holder of `customer_note.approve`, not the requester) |
| Trigger | "Aprobar" on a pending note |

**Preconditions:** Permission `customer_note.approve`. The note is `PENDIENTE` at the version of `If-Match`. The caller did not request it. The note's period is open (a closed month posts today, BR-JRN-018).

**Postconditions (Success):** The note `CONTABILIZADA`, its round `APPROVED`, `entry_id` set, `version` one higher; its entry `POSTED`; the customer's balance moved; an abono's targets with a lower open balance; audit `customer_note.approve` (CRITICAL).

**Rules:** BR-SAL-036, BR-SAL-037, BR-APR-002, BR-JRN-016, BR-JRN-018, BR-CLI-005

**Prototype:** V231's `ledgerApproveMemo` (L10910) approves with no check of who requested.

**Lock order:** the note `FOR NO KEY UPDATE` → its target sales in id order → its target cargos in id order → the customer (`Customers.lock`) → the round's step → the system account and the customer's account shared → `Postings.post` (the period, the AJ counter) → `customer_balance`. The note is first so that approving and a receipt's record never wait for each other in a cycle (the receipt locks sales, cargos, the customer).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a pending note and chooses "Aprobar" |
| 2 | Web | Sends `POST /api/v1/customer-notes/{id}/approve` with `If-Match: "<version>"` |
| 3 | System | Locks the note and checks its status (E4) and version (E5), then the targets and the customer |
| 4 | System | Re-reads each target's open balance (E6), approves the round (E3 the requester), posts the entry (E7, E8) and sets the note `CONTABILIZADA` with its entry; moves the customer's balance; writes the audit |
| 5 | System | Answers `200` with the note and the new `ETag` |

#### Error Flows

Every refusal changes nothing.

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `customer_note.approve`.

**E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404`.

**E3: The requester approves** `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): `422`, the administrator included. The database refuses it too (`customer_note_guard`).

**E4: Not pending** `SAL_CUSTOMER_NOTE_STATUS_INVALID` (BR-SAL-036): `409` with `params.status`.

**E5: Stale or missing version** `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`: `412` with `params.current`, `428`.

**E6: A target changed since the request** `SAL_CUSTOMER_NOTE_ABOVE_BALANCE`, `SAL_SALE_NOT_COLLECTABLE`, `SAL_CUSTOMER_NOTE_STATUS_INVALID`: another receipt or abono collected a target, or a sale was voided: `422` or `409` as UC-SAL-029 E5 and E6, with the line. The note stays pending and may be rejected or withdrawn.

**E7: Period** `JRN_PERIOD_CLOSED`, `JRN_NO_PERIOD` (BR-JRN-004): the month of today is closed or missing. Answers `409`.

**E8: A system role or the counter account unusable** `JRN_ACCOUNT_INVALID`, `SAL_ACCOUNT_ROLE_MISSING` and the like (BR-JRN-013, BR-COA-007), and `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` when the counter account was deactivated or named by a role since the request (a cargo's credit is not copied from another entry, so it is checked again). Answers `422`.

**E9: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE`: `503` with `Retry-After: 1`.

**E10: The fee's return or movement changed since the request** `SAL_FEE_MOVEMENT_INVALID` (BR-SAL-037): a fee note's returned cheque and bank movement are locked `FOR SHARE` (after the note and before the customer) and read again: the return is no longer registered (`params.reason` `RETURN_VOIDED`), the movement is no longer registered (`VOIDED`) or its amount or counter account is not the note's (`CHANGED`). `422`; the note stays `PENDIENTE`; no entry. Both voids refuse while the note is live (UC-SAL-012 E13, UC-TRE-008 E10), so this is the second line.

#### API Endpoint

`POST /api/v1/customer-notes/{id}/approve`: synchronous. `@RequiresPermission("customer_note.approve")`. **`If-Match` required** (the note's version). `Idempotency-Key` not used: the version guards it.

**Sample Response** `200`, `ETag: "2"`: the note `CONTABILIZADA` with its `entry`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `SAL_CUSTOMER_NOTE_ABOVE_BALANCE` (422), `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` (422), `SAL_FEE_MOVEMENT_INVALID` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-030-01 | A cargo posts | A pending cargo of 30 000 | Another person approves | `200`, `ETag: "2"` | `CONTABILIZADA`; the `AJ` entry: Dr the customer's receivables account, Cr the counter account, 30 000, the branch on both lines; the customer's balance up by 30 000 and equal to the sum of its open documents (`customer_balance_drift` empty); the cargo is an open document of 30 000 | api |
| TC-SAL-030-02 | The requester cannot approve (E3) | A pending note; an administrator who requested it | The administrator approves; another person | `422 APR_SEGREGATION_OF_DUTIES`; `200` | The note unchanged after the first | api |
| TC-SAL-030-03 | An abono posts and lowers its targets | A credit sale of 100 000 and a posted cargo of 20 000, both open | An abono of 50 000 (30 000 to the sale, 20 000 to the cargo) approved | `200` | Entry: Dr the counter account 50 000, Cr 30 000 and Cr 20 000 on each target's receivable account with its branch; the sale's balance 70 000, the cargo's 0; the customer's balance down by 50 000; the aging shows the new balances | api |
| TC-SAL-030-04 | A target changed since (E6) | A pending abono of 60 000 on a sale of 100 000; then a receipt of 70 000 posted on the sale | Approve | `422 SAL_CUSTOMER_NOTE_ABOVE_BALANCE` | The note still `PENDIENTE`; no entry | api |
| TC-SAL-030-05 | State and version (E4, E5) | A posted note; a rejected one; a pending one at version 1 | Approve each; `If-Match: "0"`; none | `409` twice; `412` with `current`; `428` | Unchanged | api |
| TC-SAL-030-06 | The counter account turned unusable (E8), the month closed (E7) | A pending cargo whose counter account is deactivated, then named by a role; a note dated in a month closed since | Approve | `422 SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED`; the entry dated today (BR-JRN-018) | No number taken on the first | api |
| TC-SAL-030-07 | Two at once | A pending cargo | Two approvals at once, by two people | One `200`, one `409` or `412` | One entry | api |
| TC-SAL-030-08 | A receipt at once (the lock order) | A posted cargo; a pending abono on it | The abono's approval and a receipt of the cargo at once, many times | Both end; the balances agree | No deadlock, no balance below zero | api |
| TC-SAL-030-09 | The database keeps the note and its decision (owner role) | A pending note, a posted one, an abono with an application | As the owner role: a column other than the decision's changed; the version not raised by one; `CONTABILIZADA` without its round approved by the updater; `RETIRADA` without its round withdrawn by the requester; a status outside the transitions; a void by the requester; an application deleted or changed | Each refused | The texts of `customer_note_guard` ("only the status and the decision's columns change", "version goes up by one", "CONTABILIZADA only with its round approved by the updater", "RETIRADA only with its round withdrawn by its requester", "is not a change of BR-SAL-036", "voided by a person who neither requested nor approved it", "an application is written once with its note") | api |
| TC-SAL-030-10 | Permission, tenancy (E1, E2) | A note of company A | A holder without the code; company B | `403`; `404` | | api |
| TC-SAL-030-11 | A sale with a posted abono is not voided | A posted abono on a credit sale | The sale's void; as the owner role, its cancellation asked | `409 SAL_HAS_COLLECTIONS`; refused at commit | `sale_note_applications_tg` over `sale_receipts_hold`: "has a posted receipt or abono" | api |
| TC-SAL-030-12 | The ledger's line guard keeps its debit side | A pending note; a posted cargo | As the owner role: its entry copied onto the pending note with the receivables account inactive; the same over a counter account deactivated since | Refused at commit | "a manual entry uses active posting accounts"; "a cargo credits an active posting account no system role names and no bank account uses" | api |
| TC-SAL-030-13 | The stored balance and a collected cargo | A posted cargo with a receipt of 5 000 | As the owner role: the customer's stored balance moved by one; the cargo annulled | The drift shows; the annulment refused | `customer_balance_drift`; "a receipt or an abono applied" | api |
| TC-SAL-030-14 | The note's entry agrees with it | Two posted cargos; a pending note | As the owner role: another receivables account; the other cargo's entry; an entry naming a pending note | Refused at commit | "its entry debits and credits as a cargo or an abono does"; "its entry must be its own, of its date and amount"; "an entry of a customer note is that note's entry" | api |
| TC-SAL-030-16 | The fee's return or movement changed since the request (E10) | A pending fee note; as the owner role with the triggers off (`session_replication_role = replica`), the movement voided; the return voided; the movement's amount changed | Approve each time | `422 SAL_FEE_MOVEMENT_INVALID` with `reason` `VOIDED`, `RETURN_VOIDED`, `CHANGED` | The note `PENDIENTE`; no entry | api |
| TC-SAL-030-15 | The new note's round, counter account and fee | A returned cheque and its fee movement | As the owner role: a note written whole, then with its status posted, a role's account, a bank account, a fee not the movement's | The first accepted; the rest refused | "a new note is PENDIENTE at version 1"; "the counter account is an active posting account no system role names and no bank account uses"; "a fee cargo is for exactly the live debit movement" | api |
