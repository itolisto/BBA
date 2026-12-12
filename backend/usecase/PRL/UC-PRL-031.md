### UC-PRL-031: List contribution payments

**Goal:** Treasury and the readers see the contribution payments.

**Description:** Slice 20g. Offset-paged; filters `kind`, `month`, `status`; default sort `-month`, then `kind`, then id. Open to `payroll.read` or `payroll.pay`.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | Opens "Pagos de cuotas" |

**Preconditions:** `payroll.read` or `payroll.pay`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-035

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/contribution-payments` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/contribution-payments`: synchronous; offset paging.

**Counts:** `COUNT` (two a month).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-031-01 | Default order | Three payments | Default | `200` | | api |

---
