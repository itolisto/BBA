### UC-SAL-067: Void a posted refund

**Goal:** Undo a refund that was posted: the money is owed to the customer again.

**Description:** The reversal of its entry and a `REEMBOLSO_ANULADO` movement. What a returned cheque or a voided receipt left no longer owed moves back to the invoice by a transfer. Neither who prepared it nor who approved it voids it, `ADMIN` included (V344:Q3d, BR-APR-007). A voided cheque keeps its number; a voided transfer frees its reference.

| Field | Value |
|---|---|
| Primary Actor | Accountant or finance manager, a third person |
| Trigger | "Anular" on the refund's page |

**Preconditions:** Permission `customer_refund.void`; the refund is `CONTABILIZADO`.

**Postconditions (Success):** The refund `ANULADO` with the reason, its entry `VOIDED` with its reversal, the payable restored; `audit_event` `customer_refund.void` (CRITICAL).

**Rules:** BR-SAL-050, BR-SAL-051, BR-APR-007, BR-TRE-018, BR-JRN-009

**Prototype:** V344 `reembolso` (one person records it, L27655-27656); ours takes two people (BR-APR-002), pays one sale (V344:Q3e) and never refunds withheld IVA.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular" and writes the reason |
| 2 | Web | Sends `POST /api/v1/customer-refunds/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | In one transaction locks the refund, the sale and the customer; voids the entry; restores the payable; releases a transfer's reference; updates; moves what is no longer owed back to the invoice; audits |
| 4 | Web | Shows it voided, with the reversal |

#### Error Flows

**E1: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `customer_refund.void`, before any row is read |
| 2 | Web | Hides the menu entry and the button |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID (ADR-0004) |

**E3: Its preparer or approver** (at Step 3) [api] `JRN_VOID_BY_AUTHOR`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `document` `CUSTOMER_REFUND`; the database refuses it too (BR-APR-007) |

**E4: Not posted, or stale** (at Step 3) [api] `SAL_REFUND_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-064 E6 |

**E5: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` `REQUIRED` or `TOO_LONG` |

#### Alternative Flows

**A1: The cheque it came from came back since**

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | What is no longer owed moves back to the invoice by an `AJ` transfer (BR-SAL-050) |

#### API Endpoint

`POST /api/v1/customer-refunds/{id}/void`: synchronous; **`If-Match` required**. An entry matched in a bank reconciliation is refused as any void (`TRE_ENTRY_RECONCILED`).

**Lock order:** the refund, the sale, the customer, the posting. Every writer of a sale's money takes the sale before the customer, so an approval, a cheque's return, a confirmation's removal and a note's cancellation queue on the sale.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-067-01 | A third person voids | A posted transfer refund | Preparer, approver, then a third | `422`, `422`, `200` | Owed again; reference free; entry reversed | api |
| TC-SAL-067-02 | A voided cheque keeps its number |  | Prepare again with it | `409 TRE_REFERENCE_DUPLICATE` |  | api |
| TC-SAL-067-03 | After the cheque bounced (A1) |  | Void | The invoice owes again | A transfer entry | api |
| TC-SAL-067-23 | The database refuses a hand-made void |  | By preparer, approver, with no reversal | Refused |  | api |
| TC-SAL-067-24 | The database holds (BR-SAL-052) | A live refund | Void receipt, abono, note; remove the confirmation, by hand | Refused | The API does not cancel the note | api |
| TC-SAL-067-25 | A live claim is not released by hand | Pending, posted and a voided cheque | `released_at` by hand | Refused at commit (BR-TRE-018) | The claim stays | api |
| TC-SAL-067-26 | The claim is the refund's own | A pending refund, then posted | The claim replaced by one of another reference; a second claim added; a claim that names no refund | Refused at commit (BR-TRE-018) |  | api |
| TC-SAL-067-27 | Only in a read committed transaction | `REPEATABLE READ`, `SERIALIZABLE` | Prepare, approve, void, remove a confirmation by hand | Refused | A snapshot older than the refund does not remove its confirmation | api |
| TC-SAL-067-28 | The movement that gives it back is dated the reversal's day (BR-SAL-051) | A voided refund | The movement rewritten a day earlier | Refused | The same date passes | api |
| TC-SAL-067-29 | An approval races its cheque's return | A pending refund | Both queued on the sale, either order | Return first: `422` on the approval; approval first: both pass | Sale figures hold | api |
| TC-SAL-067-30 | An approval races the confirmation's removal | A pending refund | Both queued, either order | The approval passes; the removal is `409 SAL_HAS_REFUNDS` |  | api |
| TC-SAL-067-31 | An approval races the note's cancellation | A pending refund | Both queued, either order | The approval passes; the cancellation is refused | The note stays certified | api |
