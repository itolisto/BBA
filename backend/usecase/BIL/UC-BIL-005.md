### UC-BIL-005: List batches

**Goal:** A reader sees the batches generated and what each holds.

**Description:** Each batch with its period, its number and its pre-invoices counted by status with their totals (one grouped read).

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | The tab "Pre-facturas", its batch selector |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-004, BR-BIL-013, BR-APR-005

**Prototype:** the earlier prototype's lot `FM-YYYYMM-half` (V52 L8550).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/batches?from=&to=` |
| 2 | System | Validates the parameters (E2); reads the batches of the range and, for them, the pre-invoices grouped by status |
| 3 | System | Answers `200` with `items` (`id`, `number`, `frequency`, `periodStart`, `periodEnd`, `createdBy`, `createdAt`, `bills` by status `{ status, count, total }`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-BIL-002 E2 |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The current year in Guatemala |

#### API Endpoint

`GET /api/v1/billing/batches`: synchronous. **Offset pagination** (`size` up to 200). Filters: `from`, `to` (period ends). Sortable: `number`, `periodEnd`; default `periodEnd` descending, then `number` descending and the id.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-005-01 | Order and counts | Two batches of one period, one of another; pre-invoices in four statuses | No filter | `200` | By period end, then number, descending; the counts and totals by status | api |
| TC-BIL-005-02 | Parameters, permission, tenancy | Company B's batch | A bad date; `sort=total`; without `billing.read`; as company A | `400`; `400`; `403`; none of B's | | api |
