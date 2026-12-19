### UC-ASO-006: Update a member's data, status and dates

**Goal:** Correct an associate's data, confirm the affiliation or record the leaving.

**Description:** A merge patch over the fields of UC-ASO-005: an absent field stays, `null` clears an optional one, nothing is changed when every value is as it is (`200` with the same `ETag`). The status and the dates are checked together (BR-ASO-003). A member that becomes `INACTIVO` gets a `SUSPENDIDA` instruction from its leaving month, or from its last instruction's month if later (BR-ASO-005). `If-Match` required.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_member.update`) |
| Trigger | "Editar" on the member's card |

**Preconditions:** Permission `association_member.update`; the version the client read.

**Postconditions (Success):** The fields changed; `version` + 1; for a leaving, the suspending instruction; `association_member.update` in the log and the audit (INFO).

**Rules:** BR-ASO-003, BR-ASO-005

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `PATCH /api/v1/association/members/{id}` with the fields and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the member and checks the version, the dates and the codes |
| 4 | System | System writes the change, the suspension if any, the log and the audit event |
| 5 | System | System answers `200` with the member and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.update` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Dates** (at Step 2) `ASO_MEMBER_DATES_INVALID` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.rule` |

**E4: Duplicate code** (at Step 2) `ASO_EMPLOYER_CODE_DUPLICATE` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E5: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`; `name` and `employerCode` are never cleared |

**E6: Stale or missing version, not found** (at Step 2) `VERSION_CONFLICT, VERSION_REQUIRED, RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

**A1: Nothing changed** (at Step 3): `200` with the member as it is, no new version, no event.

#### API Endpoint

`PATCH /api/v1/association/members/{id}`: synchronous. Body: `{employerCode?, legacyCode?, name?, position?, area?, workEmail?, phone?, address?, hiredOn?, affiliatedOn?, leftOn?, status?}`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_MEMBER_DATES_INVALID` (422), `ASO_EMPLOYER_CODE_DUPLICATE` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-006-01 | A member changes under If-Match | A `POR_CONFIRMAR` member | `PATCH` a position, `area` null, the affiliation date and `ACTIVO`; again the same; with an old version | `200`; `200`; `412` | `ETag` `"2"` then unchanged; one audit event; `VERSION_CONFLICT` | api |
| TC-ASO-006-02 | Leaving suspends the instruction | An `ACTIVO` member with an instruction from 2026-01 | `PATCH` `INACTIVO` with the leaving date 2026-04-10; then an enabled instruction | `200`; `422` | The member's instruction is `SUSPENDIDA` from 2026-04; two rows; `ASO_MEMBER_NOT_ACTIVE` | api |
| TC-ASO-006-03 | Refusals | Two members, one with a legacy code | `ACTIVO` with no affiliation; the other's legacy code; `name` null; an unknown id; no `If-Match`; a reader | `422`; `409`; `400`; `404`; `428`; `403` |  | api |
| TC-ASO-006-05 | Changed on screen, and a stale version asks to review | A member; another person changes it while the dialog is open | Save the dialog; save again | Screen | The first save is refused with the review message; the second goes through with the stored version (`aso.members.spec.ts`) | e2e |

---
