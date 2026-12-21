### UC-ASO-020: Record the month's payroll savings confirmed by HR

**Goal:** Record what HR confirms was deducted from a member's pay for the month and what the employer contributed, so the member's savings carry it.

**Description:** Fields: `date` (the record's day, not in the future and not before the affiliation; its month, `YYYY-MM`, is the record's), `reference` (1-60 characters), `salary` (cents, above 0), `ordinary`, `extraordinary`, `employer` (cents, 0 or more, not all three 0) and `reason` (1-300 characters, optional). The member is `ACTIVO`. One live payroll record per member and month (BR-ASO-007). The employer's contribution is at most 300 bps of the salary, half-up (BR-ASO-006). The instruction in force for the record's month (the member's instruction with the greatest effective month not after it, the highest `seq` among equals) says what is expected: when the ordinary amount differs from the enabled instruction's (or, with none enabled, from 300 bps of the salary), the employer amount is not 300 bps, the extraordinary amount is over 2 700 bps of the salary, or the salary or the extraordinary amount differs from an enabled instruction's, the record is stored `flagged` and needs a `reason`. The record is numbered `AH-YYYY-NNNNNN` (from the counter of `AH-` of the year of the record's date, BR-NUM-002; its row is the lock). Nothing is posted to the ledger here (slice S6). `Idempotency-Key` required.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_saving.create`) |
| Trigger | "Ahorro por planilla" on the member or the month |

**Preconditions:** Permission `association_saving.create`. The member exists in the company.

**Postconditions (Success):** A new `PLANILLA` record `REGISTRADO` (flagged when it differs); `association_saving.create` in the log and the audit (INFO; the log's flag is on when the record is flagged). The salary is in neither (the amounts and the flag are); it is read in the record's answers by `association_member.read`, as the instruction's base salary is.

**Rules:** BR-ASO-007, BR-ASO-006, BR-ASO-029

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S2: Savings and contributions"): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none (a create).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST .../members/{id}/savings/payroll` with the body and `Idempotency-Key` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the member (`FOR NO KEY UPDATE`) and checks that it is `ACTIVO` and that the date is from its affiliation to today |
| 4 | System | System refuses a second live payroll record of the month and an employer amount over 300 bps of the salary |
| 5 | System | System reads the instruction in force for the month and works out the differences; a difference needs the reason |
| 6 | System | System numbers the record under the company's savings lock, inserts it, writes the log and the audit event |
| 7 | System | System answers `201` with the record and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_saving.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not active** (at Step 3) `ASO_MEMBER_NOT_ACTIVE` (BR-ASO-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.status` |

**E4: Before the affiliation, or in the future** (at Step 3) `ASO_MEMBER_DATES_INVALID, VALIDATION_FAILED` (BR-ASO-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.rule` `SAVING_BEFORE_AFFILIATION`; a date after today is `400` with `fieldErrors[date]` `OUT_OF_RANGE` and `max` |

**E5: The month has a payroll record** (at Step 4) `ASO_PAYROLL_SAVING_DUPLICATE` (BR-ASO-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.month`; the database's partial unique index refuses it alike |

**E6: Employer over 300 bps** (at Step 4) `ASO_EMPLOYER_OVER_LIMIT` (BR-ASO-007, BR-ASO-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.max` (cents) |

**E7: A difference with no reason** (at Step 5) `ASO_SAVING_DIFFERENCE_REASON` (BR-ASO-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.differences`: `ORDINARY`, `EMPLOYER`, `EXTRAORDINARY_OVER_CAP`, `SALARY`, `EXTRAORDINARY` |

**E8: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` (a missing field, a negative amount, all three amounts 0, an unknown field); `404` (no such member, or another company's) |

**E9: The month is not open** (at Step 3) `JRN_PERIOD_CLOSED, JRN_PERIOD_MISSING, JRN_PERIOD_FUTURE` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The record's date falls in a closed month, one with no period or one not yet started: System answers `409` with `params.year` and `params.month`, read through the ledger's period (`Postings.checkPeriod`, strict): a month the ledger does not take is refused where it is recorded, so nothing waits in the posting queue for good (the user, 2026-12-21; Open conflict #61); nothing is written |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/members/{id}/savings/payroll`: synchronous. Body: `{date, reference, salary, ordinary, extraordinary, employer, reason?}`. `Idempotency-Key` required; no `If-Match` (a create). Answers `201` with `ETag` and the record (`SavingResponse`: amounts signed, `flagged`, `reason`, `status`, `version`). It writes an `audit_event` (`association_saving.create`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_MEMBER_NOT_ACTIVE` (422), `ASO_MEMBER_DATES_INVALID` (422), `ASO_PAYROLL_SAVING_DUPLICATE` (409), `ASO_EMPLOYER_OVER_LIMIT` (422), `ASO_SAVING_DIFFERENCE_REASON` (422), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `IDEMPOTENCY_KEY_REUSED` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_FUTURE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-020-01 | A record that is what the instruction expects | An `ACTIVO` member with an enabled instruction (base Q10,000.00, 500 bps) | `POST` the month with salary 1000000, ordinary 50000, extraordinary 0, employer 30000 | `201` | Number `AH-2026-000001`; `flagged` false; `status` `REGISTRADO`; `ETag` `"1"`; one `association_saving.create` audit event and one log row, neither carrying the salary | api |
| TC-ASO-020-02 | One live payroll record per month | A record of one month | A second one the same month; after the first is voided; another month | `409`; `201`; `201` | `ASO_PAYROLL_SAVING_DUPLICATE` with `params.month`; a voided record does not hold the month; the numbers are 1, 2, 3 (never reused) | api |
| TC-ASO-020-03 | A difference is flagged and needs a reason | The same member | Ordinary 60000, no reason, then with a reason; a salary other than the instruction's; an extraordinary amount over 2 700 bps; employer 20000 | `422`; `201`; `422` | `ASO_SAVING_DIFFERENCE_REASON` with `params.differences` naming each difference; the stored record is `flagged` with its `reason`; the log row's flag is on | api |
| TC-ASO-020-04 | The employer's contribution is capped | The same member | Employer 30001 on a salary of 1000000; 30000; 0 with an ordinary amount | `422`; `201`; `201` | `ASO_EMPLOYER_OVER_LIMIT` with `params.max` 30000; an employer amount of 0 is a difference (`EMPLOYER`) and needs a reason | api |
| TC-ASO-020-05 | Member and date | Members `POR_CONFIRMAR` and `INACTIVO`; an `ACTIVO` one affiliated 2020-02-15 | A record for each; a date before 2020-02-15; tomorrow | `422`; `422`; `400` | `ASO_MEMBER_NOT_ACTIVE` with `params.status`; `ASO_MEMBER_DATES_INVALID` with `params.rule`; `VALIDATION_FAILED` with `fieldErrors[date]` `OUT_OF_RANGE` | api |
| TC-ASO-020-06 | The instruction in force for the record's month | A member with an instruction from 2026-01, another from 2026-07 and a suspension from 2026-09; a member with none | A record of 2026-03 at the first one's amounts; of 2026-08 at the second's; of 2026-10 at the second's; a member with none at 300 bps of the salary | `201` unflagged; `201` unflagged; `422`; `201` unflagged | Each month reads the instruction with the greatest effective month not after it; a suspended one is not enabled, so the ordinary amount is compared with 300 bps of the salary and the difference needs a reason | api |
| TC-ASO-020-07 | Body, permission, tenant, replay | An association and a second company | No fields; a negative amount; all three amounts 0; an unknown field; a reader; the id of another company's member; the same key twice | `400`; `403`; `404`; the same `201` | `VALIDATION_FAILED`; `AUTH_FORBIDDEN` with `params.permission`; `RESOURCE_NOT_FOUND`; the replay returns the stored answer and writes one record | api |
| TC-ASO-020-08 | The database keeps the shape (`association_saving_guard`, the checks, the partial index) | An `ACTIVO` member | As the owner role: a second live payroll record of a month; a payroll record with a channel; a negative ordinary amount; an employer amount on a deposit; a flagged record with no reason; a record with no `created_by`; a record of an `INACTIVO` member; a date in the future; an update of the amount | Each refused | The checks', the guard's and the grants' messages; the unique index is `association_saving_payroll_month_uq` | api |
| TC-ASO-020-09 | "Ahorro por planilla" on screen | An `ACTIVO` member with an enabled instruction | Open the form for a month; the amounts are the instruction's; change the ordinary amount | Screen | The form proposes the instruction's amounts; a difference marks the record and asks for the reason before saving (`aso.savings.spec.ts`) | e2e |
| TC-ASO-020-10 | A closed month refuses the record | A member; the month of the record's date closed; another year the ledger has no period for | `POST` a payroll record dated in the closed month and one in the year with no period; then one in an open month | `409`; `409`; `201` | `JRN_PERIOD_CLOSED` with `params.year` and `params.month`; `JRN_PERIOD_MISSING`; nothing written for the first two | api |

---
