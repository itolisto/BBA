### UC-SAL-064: Approve a refund to a customer

**Goal:** A second person approves a prepared refund, which posts the payment.

**Description:** The approval checks again the amount, the waiting notes, the cheques, the date and the bank account, then posts the `EG` entry: debit the sale's customer-refunds payable (with the dimensions of the sale's receivable line), credit the bank's ledger account. Who prepared it never approves it, nor who confirmed a cheque counted in it, `ADMIN` included (V344:Q3h). The person who authorised the credit note may.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" on the refund's page |

**Preconditions:** Permission `customer_refund.approve`. The refund is `PENDIENTE`.

**Postconditions (Success):** The refund `CONTABILIZADO` with its entry, a `REEMBOLSO` movement lowering what is owed, the round approved; `audit_event` `customer_refund.approve` (CRITICAL).

**Rules:** BR-SAL-051, BR-SAL-053, BR-APR-002, BR-APR-005, BR-APR-007, BR-JRN-004, BR-JRN-016, BR-JRN-018

**Prototype:** V344 `reembolso` (one person records it, L27655-27656); ours takes two people (BR-APR-002), pays one sale (V344:Q3e) and never refunds withheld IVA.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar" and confirms |
| 2 | Web | Sends `POST /api/v1/customer-refunds/{id}/approve` with `If-Match` |
| 3 | System | In one transaction locks the refund, the sale and the customer; approves the round; checks the amount, the cheques, the date and the bank account; posts; writes the movement; raises the version; audits |
| 4 | Web | Shows the refund posted, with its entry |

#### Error Flows

**E1: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `customer_refund.approve`, before any row is read |
| 2 | Web | Hides the menu entry and the button |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID (ADR-0004) |

**E3: A credit note waits, above what may be paid, a cheque not confirmed** (at Step 3) [api] `SAL_REFUND_NOTE_PENDING`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-063 E3 to E5, read again under the sale's lock: `SAL_REFUND_NOTE_PENDING`, `SAL_REFUND_ABOVE_PAYABLE` (for instance a cheque came back, A1) or `SAL_REFUND_CHEQUE_UNCONFIRMED`; the refund stays pending |

**E4: Date or bank account no longer good** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `refundDate` `OUT_OF_RANGE` with `min` when the payable or a cheque's funds now come after it; `bankAccountId` `REFERENCE_INACTIVE` or `REFERENCE_NOT_ALLOWED`. The preparer withdraws it and prepares another |

**E5: Segregation of duties** (at Step 3) [api] `APR_SEGREGATION_OF_DUTIES`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `role` `SUBMITTER` (the preparer) or `CONFIRMER` (who confirmed a cheque counted in it); the database refuses both too (BR-APR-002, BR-SAL-053) |
| 2 | Web | "Aprobar" is disabled and says why beside it |

**E6: Not pending, or stale** (at Step 3) [api] `SAL_REFUND_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another status: `409` with `status`; a stale `If-Match` `412 VERSION_CONFLICT`, none `428 VERSION_REQUIRED` |

#### Alternative Flows

**A1: A cheque came back while it was pending**

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The return is recorded as always (UC-SAL-011); what is owed falls, so the approval answers E3 and the refund is withdrawn or rejected |

**A2: The refund's month is closed**

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry is posted dated today (BR-JRN-018) |

#### API Endpoint

`POST /api/v1/customer-refunds/{id}/approve`: synchronous; **`If-Match` required**; no body. Posting errors are the ledger's (`JRN_PERIOD_MISSING`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`).

**Lock order:** the refund, the sale, the customer, the round, the bank account, the posting.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-064-01 | Approve | A pending refund | Another person approves | `200`, `CONTABILIZADO` | Debit payable, credit bank; nothing left owed | api |
| TC-SAL-064-02 | Segregation, ADMIN included (E5) | A cheque confirmed by one person | Preparer, confirmer, ADMIN | `422` with the role | `barred` says it | api |
| TC-SAL-064-03 | Versions and two at once (E6) |  | Stale, repeated, simultaneous | One posts | One entry | api |
| TC-SAL-064-04 | A returned cheque (A1) | Pending refund | Return, then approve | Return recorded; `422` |  | api |
| TC-SAL-064-05 | A note waiting (E3) | A note with the certifier | Prepare and approve | `409` with `notes` |  | api |
| TC-SAL-064-06 | Closed month (A2) | The refund's month closed | Approve | Entry dated today |  | api |
| TC-SAL-064-07 | Bank deactivated (E4) |  | Approve | `400 REFERENCE_INACTIVE` |  | api |
| TC-SAL-067-20 | The database refuses a hand-made approval |  | By the preparer, the confirmer, with no round, no entry | Refused |  | api |
| TC-SAL-067-22 | The database refuses a hand-made movement |  | A `REEMBOLSO` naming no refund or a pending one | Refused |  | api |
| TC-SAL-064-10 | The whole path on screen | A paid credit sale with a credit note | Prepare, approve as another, print, void as a third | Each notice; the invoice owes nothing | The preparer sees no "Aprobar" | e2e |
| TC-SAL-064-11 | "Aprobar" disabled with its reason (E5) | A paid credit sale whose cheque the administrator confirmed; refunds prepared by the treasurer, then by the administrator | The administrator opens each | "Aprobar" disabled: the confirmed cheque, then the preparer (who may neither reject, and may withdraw) | No approval | e2e |
| TC-SAL-064-12 | Collect, void, refund on screen (UC-SAL-004 A7) | A credit sale collected in full by transfer | The finance manager voids it from its page; the treasurer prepares the refund of it all; the finance manager approves | The confirmation says what will be owed back; the voided sale shows "Por devolver al cliente" | After the approval nothing is owed and "Por reembolsar" no longer lists it | e2e |
