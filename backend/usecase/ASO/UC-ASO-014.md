### UC-ASO-014: Change the Gerencia limit (with an act reference)

**Goal:** The Board moves the amount up to which the Gerencia approves a credit, leaving the act behind.

**Description:** `{approvalLimit (cents, 0 to 10^12), actReference}`; `If-Match` is the settings row's `version`. A limit of 0 sends every credit to the Junta. The change is written to the association's log flagged (the Board report's "Avisos") with the old and new amounts (BR-ASO-016, BR-ASO-033). Lowering the limit re-routes the open requests when they exist (slice S3).

| Field | Value |
|---|---|
| Primary Actor | The Board (`association_policy.update`) |
| Trigger | "Cambiar límite" on the matrix |

**Preconditions:** Permission `association_policy.update`; the version the client read.

**Postconditions (Success):** The limit, its reference, who and when; settings `version` + 1; `association_settings.limit` in the log (flagged) and the audit (INFO).

**Rules:** BR-ASO-016, BR-ASO-033

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `PUT .../matrix/limit` with the body and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the settings row and checks the version |
| 4 | System | System writes the limit, the log and the audit event |
| 5 | System | System answers `200` with the matrix and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_policy.update` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a negative limit or no act reference |

**E4: Stale or missing version** (at Step 2) `VERSION_CONFLICT, VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

#### Alternative Flows

none.

#### API Endpoint

`PUT /api/v1/association/matrix/limit`: synchronous. Body: `{approvalLimit, actReference}`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-014-01 | The limit changes and is flagged | An association | `PUT` Q50,000.00 with an act | `200`, `ETag` `"2"` | The matrix and the settings show it; the log row is flagged; one audit event | api |
| TC-ASO-014-02 | Refusals | An association | A negative limit; no act; a stale version; an operator; a limit of 0 | `400`; `400`; `412`; `403`; `200` | `VALIDATION_FAILED`; `VERSION_CONFLICT` | api |
| TC-ASO-014-03 | The Board changes the limit on screen | The seeded limit | "Cambiar límite" with no act; with an act and Q60,000.00 | Screen | The act is asked for; the matrix shows the new limit and routing (put back afterwards) (`aso.rates.spec.ts`) | e2e |

---
