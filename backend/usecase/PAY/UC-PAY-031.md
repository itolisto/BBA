### UC-PAY-031: List the advances' refunds

**Goal:** Treasury and accounting see the money suppliers gave back of their advances.

**Description:** Designed and built with slice 14c-1 stage c (2026-12-11; BR-PAY-031). A paged list of the company's refunds, filtered by advance, supplier, bank account, status and a range of dates, or a text in the `RAN` number, the advance's `ANT` number or the deposit reference. Its rows answer as UC-PAY-032.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, managers, auditor |
| Trigger | The refunds of an advance's page; a future "Reintegros de anticipos" (stage d) |

**Preconditions:** Permission `advance.read` (the 14-rest list; 14-v231's `payment.read` superseded).

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-031, BR-APR-005

**Prototype:** V231's supplier advances (the 14-rest list, G-19).

**Counts:** none: a paged list with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/advance-refunds` with the filters and a sort |
| 2 | System | Validates the parameters; reads the company's refunds with their advance (and its balance), supplier, payment, bank account and entry |
| 3 | System | Answers `200` with `{ "items": [...], "page": {...} }` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance.read`).

**E2: Invalid parameter** `QUERY_PARAM_INVALID` with `params.param`, `SORT_FIELD_INVALID`: a `status` outside its values, a date that is not `YYYY-MM-DD` or `from` after `to`, an id that is not a UUID, `q` above 50 characters; a sort other than `refundDate`, `number`, `amount`.

#### Alternative Flows

**A1: Default order** `-refundDate` (then the number, then the id, newest first; index `advance_refund_date_idx`); by `amount`, `advance_refund_amount_idx`; one advance's, `advance_refund_advance_idx`.

**A2: Another company's refunds** are never listed (ADR-0004).

#### API Endpoint

`GET /api/v1/advance-refunds` (`listAdvanceRefunds`): synchronous. Filters `advanceId`, `supplierId`, `bankAccountId`, `status` (repeatable), `from`, `to` (the refund date), `q`. Sort `refundDate`, `number`, `amount` (default `-refundDate`).

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-031-01 | The list, its default order and its filters | Three refunds of one date on two advances, one voided; a second company | The default; `advanceId` with `sort=amount`; `status=ANULADO`; `q` (a number, lower case); `sort=reference`; `status=VIVO`; as the second company; without `advance.read` | `200`; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `404`; `403` | The default by number newest first on a tie of dates; each filter | api |

---
