### UC-BIL-002: List extra services

**Goal:** A reader sees the extra services of a period, a contract or a customer and whether each is billed.

**Description:** The tab "Servicios adicionales". Read-only; one statement over `billing_extra_service` with the contract and line names from `partners.api.CustomerContracts`.

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | The tab "Servicios adicionales" |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-007, BR-APR-005

**Prototype:** none (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/extra-services?from=&to=&status=&contractId=&customerId=` |
| 2 | System | Validates the parameters (E2) and reads the page in one read-only transaction |
| 3 | System | Answers `200` with `items` (UC-BIL-001's shape, with `bill` `{ id, status }` when billed and `cancelReason`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed date or id, `from` after `to`, more than 366 days, an unknown status: `400` with `params.param`; an unknown sort `400`; `size` above 200 `400` |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `from` and `to`: the current month in Guatemala |

#### API Endpoint

`GET /api/v1/billing/extra-services`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filters: `from`, `to` (work dates), `status` (repeatable), `contractId`, `customerId`. Sortable: `workDate`, `reference`; default `workDate` descending, then the id. Served by `(tenant_id, work_date, id)` and `(tenant_id, contract_line_id, work_date)`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-002-01 | Filters and order | Five extras on three days, two on one day; one billed, one cancelled | No filter; `status=PENDIENTE`; `contractId`; `sort=reference` | `200` each | The default by day descending, the tie by id; the billed one names its pre-invoice | api |
| TC-BIL-002-02 | Parameters, permission, tenancy | Company B's extras | A bad date; 367 days; `sort=hours`; `size=201`; as a user without `billing.read`; as company A | `400` each; `403`; none of B's | | api |
