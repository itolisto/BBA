### UC-ASO-009: Record the member's payroll instruction from a month

**Goal:** Tell the employer what to deduct from the associate's pay each month, from a month on.

**Description:** Fields: `effectiveMonth` (`YYYY-MM`), `state` (`PENDIENTE`, `HABILITADA`, `SUSPENDIDA`), `baseSalary` (cents), `ordinaryBps`, `extraMode` (`NO_APLICA`, `PORCENTAJE` with `extraBps`, `MONTO_FIJO` with `extraAmount`), `otherAmount` and `otherLabel`. An `HABILITADA` instruction needs an `ACTIVO` member, a base above 0, an ordinary deduction of at least 300 bps, a month from the affiliation's, an extraordinary deduction of at most 2 700 bps of the base, a total within the base and a label for "other" (BR-ASO-005). The month is not before the member's last one. The instruction is never changed afterwards. The answer carries V338's projection: ordinary, extraordinary, the member's deduction and the employer's contribution (300 bps, half-up, shown apart, BR-ASO-006). `Idempotency-Key` required.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_member.update`) |
| Trigger | "Instrucción de descuento" on the member's card |

**Preconditions:** Permission `association_member.update`.

**Postconditions (Success):** A new row; `association_instruction.create` in the log and the audit (INFO).

**Rules:** BR-ASO-005, BR-ASO-006

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST .../instructions` with the body and `Idempotency-Key` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the member and checks the state, the month and the limits |
| 4 | System | System inserts the instruction, writes the log and the audit event |
| 5 | System | System answers `201` with the instruction and its projection |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.update` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not active** (at Step 2) `ASO_MEMBER_NOT_ACTIVE` (BR-ASO-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.status` |

**E4: A limit** (at Step 2) `ASO_INSTRUCTION_LIMITS` (BR-ASO-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.limit`: `ORDINARY_MIN`, `EXTRA_CAP`, `TOTAL_OVER_SALARY`, `OTHER_LABEL` |

**E5: Month backwards** (at Step 2) `ASO_INSTRUCTION_MONTH_BACKWARDS` (BR-ASO-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.last` |

**E6: Before the affiliation** (at Step 2) `ASO_MEMBER_DATES_INVALID` (BR-ASO-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.rule` `MONTH_BEFORE_AFFILIATION` |

**E7: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/members/{id}/instructions`: synchronous. Body: `{effectiveMonth, state, baseSalary?, ordinaryBps?, extraMode?, extraBps?, extraAmount?, otherAmount?, otherLabel?}`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_MEMBER_NOT_ACTIVE` (422), `ASO_INSTRUCTION_LIMITS` (422), `ASO_INSTRUCTION_MONTH_BACKWARDS` (422), `ASO_MEMBER_DATES_INVALID` (422), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-009-01 | An enabled instruction and its projection | An `ACTIVO` member | `POST` a base of Q10,000.50 at 500 bps, 1 000 bps extra and Q25.00 other; another with a fixed extra | `201` | Ordinary 50003, extraordinary 100005, employer 30002, deduction 152508 (cents); the member's latest instruction is the newest | api |
| TC-ASO-009-02 | The limits | An `ACTIVO` member | Ordinary 299; extra 2 701 bps; a fixed extra over the cap; other with no label; a total over the base; a base of 0; a fixed mode with no amount | `422`; `400` | `ASO_INSTRUCTION_LIMITS` with each `params.limit`; `VALIDATION_FAILED`; the cap itself is accepted | api |
| TC-ASO-009-03 | Month, status and affiliation | A member with an instruction in 2026-05 | An earlier month; the same month; a month before the affiliation; an enabled one for a `POR_CONFIRMAR` member; a pending one; `2026-5`; a reader | `422`; `201`; `422`; `422`; `201`; `400`; `403` | `ASO_INSTRUCTION_MONTH_BACKWARDS` with `params.last`; `ASO_MEMBER_DATES_INVALID`; `ASO_MEMBER_NOT_ACTIVE` | api |
| TC-ASO-009-04 | The database keeps BR-ASO-005 (`association_instruction_guard`) | An `ACTIVO` member | As the owner role: an earlier month; an enabled instruction at 299 bps; one before the affiliation | Each refused | The guard's and the check's messages | api |
| TC-ASO-009-05 | The instruction and its projection on screen | An `ACTIVO` member | A base of Q10,000.50 at 2 %; at 5 % with an extraordinary 10 % | Screen | The limit is named; the tiles read Q 500.03, Q 1,000.05, Q 300.02 apart and Q 1,500.08; one row of history (`aso.members.spec.ts`) | e2e |

---
