### UC-PAY-041: List the expense reports of employee advances

**Goal:** See the reports, newest first.

**Description:** Slice 14c-2 (BR-PAY-047). Offset paging; default sort `-reportDate` (then number and id, descending); sortable `reportDate`, `number`, `total`; filters `advanceId`, `status` (repeatable), `from`, `to` (the report date), `q` (part of the `GAS` number).

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager |
| Trigger | The page "Liquidaciones" |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-047

**Counts:** none.

**API Endpoint:** `GET /api/v1/expense-reports` answers `200` with a list.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | System | Reads the page and its advances, employees, accounts and rounds in one call per kind |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-041-01 | The reports, their default order and an invalid sort | Two reports | The list, `sort=bogus` | `200`, `400` | order, tie, code | api |
