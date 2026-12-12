### UC-PAY-027: List advances

**Goal:** Purchasing, treasury and accounting see the advances given to suppliers and for imports, with what each still holds.

**Description:** Designed and built with slice 14c-1 (2026-12-11; BR-PAY-045). A paged list of the company's advances, filtered by supplier, kind, status, branch, order, an open balance and a range of dates, or a text in the number or the purpose. Its rows answer as UC-PAY-028 without `payments`.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, accountant, treasurer, managers, auditor |
| Trigger | "Anticipos" under "Cuentas por pagar"; the payment form's advance picker |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-045, BR-APR-005

**Prototype:** V231's supplier advances (the 14-rest list, G-19).

**Counts:** none: a paged list with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/advances` with the filters and a sort |
| 2 | System | Validates the parameters; reads the company's advances with their balance (`advance_balance`), supplier, branch, order and account; `open=true` keeps those `PAGADO` with a balance above 0 |
| 3 | System | Answers `200` with `{ "items": [...], "page": {...} }` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance.read`).

**E2: Invalid parameter** `QUERY_PARAM_INVALID` with `params.param`, `SORT_FIELD_INVALID`: a `kind` or `status` outside its values, `open` other than `true` or `false`, a date that is not `YYYY-MM-DD`, an id that is not a UUID, `q` above 50 characters; a sort other than `advanceDate`, `number`, `amount`.

#### Alternative Flows

**A1: Default order** `-advanceDate` (then the number, then the id, newest first).

**A2: Another company's advances** are never listed (ADR-0004).

#### API Endpoint

`GET /api/v1/advances` (`listAdvances`): synchronous. Filters `supplierId`, `kind` (repeatable), `status` (repeatable), `branchId`, `purchaseOrderId`, `open`, `from`, `to` (the advance date), `q`. Sort `advanceDate`, `number`, `amount` (default `-advanceDate`).

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-027-01 | The list, its default order and its filters | Four advances, one dated two days back, one an import's, one paid; a second company | The default; `sort=amount`; `kind`, `open`, `status`, `q`, `to`, `supplierId`; as the second company | `200` each | The default by date then number newest first; by amount; each filter; the paid one's balance; the second company sees none and gets `404` on one | api |
| TC-PAY-027-02 | Invalid parameters and permission | | `sort=purpose`; an unknown `kind` or `status`; `open=yes`; `from=2026-02-30`; `supplierId=1`; a user without `advance.read` | `400` each with its code; `403` | | api |

---
