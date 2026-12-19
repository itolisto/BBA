### UC-ASO-013: The authorisation matrix

**Goal:** See who may approve what: the Gerencia's limit, the routing and the officers of each seat.

**Description:** The limit (cents, 0 sends every credit to the Junta) with its act reference, who set it and when; the routing (`upToLimit` `association_credit.approve`, `aboveLimit` `association_credit.approve_unlimited`, BR-ASO-016); and the five seats (`PRESIDENCIA`, `VICEPRESIDENCIA`, `TESORERIA`, `GERENCIA`, `JUNTA`), each with its permission code and the active users whose profile holds it (BR-ASO-033: seats are codes, not passwords). `ETag` is the settings row's `version`.

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | "Matriz de autorización" opens |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ASO-016, BR-ASO-033

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/matrix` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the limit and the active users holding each seat code |
| 4 | System | System answers `200` with the matrix and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/matrix`: synchronous. Body: none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-013-01 | The officers of each seat | Users holding the Presidencia's code and the Gerencia's and the Junta's | `GET` | `200` | One officer for `PRESIDENCIA`, none for `TESORERIA`, one each for `GERENCIA` and `JUNTA`; the routing codes; the limit 0 | api |
| TC-ASO-013-02 | Permission | none | `GET` as a user without the permission | `403` | `AUTH_FORBIDDEN` | api |
| TC-ASO-013-03 | The authorisation matrix on screen | The seeded officers and limit | Open "Matriz de autorización" as the manager | Screen | Five seats, each with an officer; the limit and who approves up to it; no "Cambiar límite" (`aso.rates.spec.ts`) | e2e |

---
