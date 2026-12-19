### UC-ASO-011: The rates table at a date, with the agreements' history

**Goal:** See the rate each band charges (or pays) on a date and how it got there.

**Description:** `date` (`YYYY-MM-DD`, today by default). For each of the five bands (`HASTA_100K`, `TRAMO_100K_101K`, `MAYOR_101K`, `VEHICULO`, `RENDIMIENTO_AHORRO`) the rate in force on the date (the latest agreement dated on or before it, in basis points; null is "Por definir" and `formalisable` is false), and the whole history, the latest effective date first (BR-ASO-010).

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | "Tabla de tasas" opens |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ASO-010

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/rates?date=` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the agreements and picks each band's rate in force |
| 4 | System | System answers `200` with `bands` and `history` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Bad date** (at Step 2) `QUERY_PARAM_INVALID` (BR-ASO-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` `date` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/rates`: synchronous. Body: none (query: `date`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-011-01 | The table at a date | Two initial agreements (one with no rate) | `GET` at 2026-06-01 and at 2025-12-31 | `200` | 1450 for the first band; null and not formalisable for the second; null before the agreements; five bands; two history rows | api |
| TC-ASO-011-02 | A bad date, no permission | none | `date=01/02/2026`; a user without the permission | `400`; `403` | `QUERY_PARAM_INVALID` | api |
| TC-ASO-011-03 | The rates table on screen | The seeded rates | Open "Tabla de tasas" as the manager; at 2025-12-31 | Screen | Five bands, "Por definir" for two, the history, no "Registrar acuerdo"; every band "Por definir" before the first agreement (`aso.rates.spec.ts`) | e2e |

---
