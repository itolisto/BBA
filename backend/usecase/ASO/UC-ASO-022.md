### UC-ASO-022: A member's savings ledger, with running balances (ordinary, extraordinary, employer, own)

**Goal:** See every savings record of a member with the balances after each.

**Description:** The member's records, void ones included, oldest first (date, then the time recorded, then id), each with the running balances after it: ordinary, extraordinary, employer, `own` (ordinary + extraordinary) and `total` (own + employer). Only `REGISTRADO` records count; a void record leaves the balances as they were. The answer also carries the closing balances. The order is fixed: the endpoint takes no query parameter and no `sort`. Read-only.

| Field | Value |
|---|---|
| Primary Actor | Association user (`association_member.read`) |
| Trigger | The member's savings card |

**Preconditions:** Permission `association_member.read`. The member exists in the company.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-008

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S2: Savings and contributions"): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none (hasNext): the member's whole history is returned.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET .../members/{id}/savings` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the member's records in order and works the running balances out |
| 4 | System | System answers `200` with the member, the closing balances and the rows |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found, a parameter** (at Step 3) `RESOURCE_NOT_FOUND, QUERY_PARAM_INVALID` (BR-ASO-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such member, or another company's); `400` with `params.param` for any query parameter |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/members/{id}/savings`: synchronous; not paged (a member's records are few); the order is fixed (date, time recorded, id) and no filter or sort is accepted. No `Idempotency-Key`, no `If-Match`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-022-01 | The ledger and its running balances | A member with a payroll record (ordinary 50000, extraordinary 10000, employer 30000), a deposit (ordinary 20000), a withdrawal (ordinary 30000) and a voided deposit | `GET` | `200` | Rows in date, time, id order; ordinary after each 50000, 70000, 40000, extraordinary 10000, employer 30000, own 50000, total 80000 at the end; the void record leaves the balances as they were; the closing balances equal the last row's | api |
| TC-ASO-022-02 | Empty, not found, tenant, parameters, permission | A member with no records; another company's member | `GET`; `GET` of the other company's member; `GET` with `?sort=date`; a user without `association_member.read` | `200` with no rows; `404`; `400`; `403` | Zero balances; `RESOURCE_NOT_FOUND`; `QUERY_PARAM_INVALID`; `AUTH_FORBIDDEN` | api |
| TC-ASO-022-03 | The order breaks a tie by the time recorded | Two records of one date | `GET` | `200` | The earlier recorded comes first | api |
| TC-ASO-022-04 | The member's savings card | A member with records | Open the member's page | Screen | The card shows the balances and the ledger with its running balances (`aso.savings.spec.ts`) | e2e |

---
