### UC-ASO-010: A member's instruction history and projected deductions

**Goal:** See what was instructed and what each instruction deducts.

**Description:** Every instruction of the member, the latest month first (then newest first), each with its projection: ordinary, extraordinary, the member's deduction and the employer's contribution beside it (BR-ASO-006).

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | The instruction tab of the member's card |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ASO-005, BR-ASO-006

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET .../instructions` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the member's instructions |
| 4 | System | System answers `200` with `items` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found** (at Step 2) `RESOURCE_NOT_FOUND` (BR-ASO-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/members/{id}/instructions`: synchronous. Body: none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-010-01 | The history with the projections | A member with an enabled instruction and a later suspended one | `GET`; a month before the last; an unknown id; another company's member | `200`; `422`; `404`; `404` | `2026-03` before `2026-01`; ordinary 0 and 50000 (cents) | api |

---
