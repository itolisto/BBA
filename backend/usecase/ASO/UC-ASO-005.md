### UC-ASO-005: Create a member

**Goal:** Register an associate.

**Description:** Required: `employerCode` (1 to 20 characters, unique) and `name` (1 to 200). Optional: `legacyCode` (unique), `position`, `area`, `workEmail`, `phone`, `address`, `hiredOn`, `affiliatedOn`, `leftOn`, `status` (`POR_CONFIRMAR` by default). The member is numbered `ASO-YYYY-NNNNNN`, from the company's counter of the year of the creation (BR-NUM-002, decided by the user 2026-12-21, V338:Q17; the counter's row is the lock, so two creations at once take two numbers). The bank details have their own use cases (UC-ASO-007, UC-ASO-008). `Idempotency-Key` required.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_member.create`) |
| Trigger | "Nuevo socio" |

**Preconditions:** Permission `association_member.create`.

**Postconditions (Success):** The member exists; its number; `version` 1; `association_member.create` in the log and the audit (INFO).

**Rules:** BR-ASO-003

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/members` with the body and `Idempotency-Key` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System validates the fields, the codes' uniqueness and the status against the dates |
| 4 | System | System numbers and inserts the member, writes the log and the audit event |
| 5 | System | System answers `201` with the member, `Location` and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.create` |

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
| 1 | System | `409` with `params.field` |

**E5: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/members`: synchronous. Body: `{employerCode, name, legacyCode?, position?, area?, workEmail?, phone?, address?, hiredOn?, affiliatedOn?, leftOn?, status?}`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_MEMBER_DATES_INVALID` (422), `ASO_EMPLOYER_CODE_DUPLICATE` (409), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-005-01 | Numbered one more than the highest | Two members | `POST` a third | `201` | `ASO-2026-000002` after the first; `Location`; `ETag` `"1"`; an audit event with the number | api |
| TC-ASO-005-02 | Unique codes | A member with an employer code and a legacy code | `POST` with the same employer code; with the same legacy code | `409` | `ASO_EMPLOYER_CODE_DUPLICATE` with `params.field` | api |
| TC-ASO-005-03 | The status and the dates agree | none | `ACTIVO` with no affiliation; with a hire date after it; with a future one; `INACTIVO` with no leaving date; a leaving date on `POR_CONFIRMAR` | `422` | `ASO_MEMBER_DATES_INVALID` with each `params.rule`; a valid `ACTIVO` is created | api |
| TC-ASO-005-04 | The body is validated | none | No employer code; empty fields; a reader | `400`; `403` | `VALIDATION_FAILED` | api |
| TC-ASO-005-05 | Registered on screen | The operator on the master | "Nuevo asociado" without the employer's code; then with it | Screen | The dialog asks for the code; the member opens on its page, numbered `ASO-YYYY-NNNNNN`, `Por confirmar` (`aso.members.spec.ts`) | e2e |

---
