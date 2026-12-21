### UC-ASO-021: Record a deposit or withdrawal of ordinary or extraordinary savings

**Goal:** Record the money a member deposits to, or withdraws from, its ordinary or extraordinary savings outside payroll.

**Description:** Fields: `kind` (`DEPOSITO` or `RETIRO`), `channel` (`CAJA`, `BANCO` or `TRANSFERENCIA`), `date` (not in the future, not before the affiliation), `reference` (1-60 characters), `ordinary` and `extraordinary` (cents, magnitudes: 0 or more, at least one above 0; a withdrawal is stored negative). The member is `ACTIVO`. A withdrawal never takes the ordinary or the extraordinary running balance below zero at the end of any date: the member's `REGISTRADO` records are replayed in date order from the new record's date, the new one included, and within one date every record counts before the check (BR-ASO-008). The record is numbered `AH-YYYY-NNNNNN`. Nothing is posted here (slice S6). `Idempotency-Key` required.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_saving.create`) |
| Trigger | "Otros aportes y retiros" |

**Preconditions:** Permission `association_saving.create`. The member exists in the company.

**Postconditions (Success):** A new `DEPOSITO` or `RETIRO` record `REGISTRADO`; `association_saving.create` in the log and the audit (INFO).

**Rules:** BR-ASO-008, BR-ASO-007, BR-ASO-029

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S2: Savings and contributions"): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none (a create).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST .../members/{id}/savings/movements` with the body and `Idempotency-Key` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the member (`FOR NO KEY UPDATE`) and checks that it is `ACTIVO` and the date |
| 4 | System | For a withdrawal System reads the member's records and replays the balances from the date; a balance below zero at any date refuses it |
| 5 | System | System numbers the record under the company's savings lock, inserts it, writes the log and the audit event |
| 6 | System | System answers `201` with the record |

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
| 1 | System | `422` with `params.rule` `SAVING_BEFORE_AFFILIATION`; a date after today is `400` with `fieldErrors[date]` |

**E5: Below zero** (at Step 4) `ASO_SAVING_BELOW_ZERO` (BR-ASO-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.kind` (`ORDINARY` or `EXTRAORDINARY`) and `params.date`, the first date whose balance would be negative |

**E6: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` (a kind or channel outside the lists, a negative amount, both amounts 0); `404` |

**E7: The month is not open** (at Step 3) `JRN_PERIOD_CLOSED, JRN_PERIOD_MISSING, JRN_PERIOD_FUTURE` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The movement's date falls in a closed month, one with no period or one not yet started: System answers `409` with `params.year` and `params.month`, read through the ledger's period (`Postings.checkPeriod`, strict): a month the ledger does not take is refused where it is recorded, so nothing waits in the posting queue for good (the user, 2026-12-21; Open conflict #61); nothing is written |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/members/{id}/savings/movements`: synchronous. Body: `{kind, channel, date, reference, ordinary?, extraordinary?}`. `Idempotency-Key` required; no `If-Match`. Answers `201` with `ETag` and the record. It writes an `audit_event` (`association_saving.create`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_MEMBER_NOT_ACTIVE` (422), `ASO_MEMBER_DATES_INVALID` (422), `ASO_SAVING_BELOW_ZERO` (422), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `IDEMPOTENCY_KEY_REUSED` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_FUTURE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-021-01 | A deposit and a withdrawal | An `ACTIVO` member | A deposit of ordinary 100000 and extraordinary 50000 by `CAJA`; a withdrawal of ordinary 30000 by `BANCO` | `201`, `201` | The withdrawal is stored negative; `employer` 0 and `salary` null; the ledger balances read 70000 and 50000; `association_saving.create` audited twice | api |
| TC-ASO-021-02 | A withdrawal over the balance | A member with ordinary 70000 and extraordinary 50000 | A withdrawal of ordinary 70001; of extraordinary 50001; of both exactly | `422`; `422`; `201` | `ASO_SAVING_BELOW_ZERO` with `params.kind` `ORDINARY` and `EXTRAORDINARY` and `params.date`; a balance may reach 0 | api |
| TC-ASO-021-03 | Below zero at a past date | A member with a deposit of 100000 dated 10 days ago, a withdrawal of 80000 dated 5 days ago and a deposit of 500000 dated yesterday | A withdrawal of 30000 dated 7 days ago; one of 20000 dated 5 days ago; then one of 1 dated 3 days ago | `422`; `201`; `422` | The first leaves -10000 from the day of the 80000 withdrawal (5 days ago): `params.date` is that day, `params.kind` `ORDINARY`; the second ends that day at exactly 0; the third would be -1 three days ago, although yesterday's deposit makes today's balance large | api |
| TC-ASO-021-04 | Within one date every record counts before the check | A member with no records | A withdrawal of 50000 dated today; a deposit of 50000 dated today; the withdrawal again | `422`; `201`; `201` | The end-of-day balance is what is checked: once the day's deposit exists the withdrawal passes; recorded first it was refused | api |
| TC-ASO-021-05 | Member, date, body, permission, tenant, replay | A `POR_CONFIRMAR` member; an `INACTIVO` one; another company | A deposit for each; a date before the affiliation; tomorrow; kind `PLANILLA`; channel `EFECTIVO`; both amounts 0; a reader; another company's member; the same key twice | `422`; `422`; `400`; `403`; `404`; the same `201` | `ASO_MEMBER_NOT_ACTIVE`; `ASO_MEMBER_DATES_INVALID`; `VALIDATION_FAILED`; `AUTH_FORBIDDEN`; `RESOURCE_NOT_FOUND`; one record for the replay | api |
| TC-ASO-021-06 | Two withdrawals at once never overdraw | A member with ordinary 100000 | Two withdrawals of 80000 sent at the same time | One `201`, one `422` | The member's lock serialises them: the second sees the first and answers `ASO_SAVING_BELOW_ZERO`; the balance is 20000 | api |
| TC-ASO-021-07 | The database keeps the signs | An `ACTIVO` member | As the owner role: a positive withdrawal; a negative deposit; a movement with no channel; an employer amount on a withdrawal | Each refused | `association_saving_signs_ck`, `association_saving_channel_kind_ck` | api |
| TC-ASO-021-08 | "Otros aportes y retiros" on screen | An `ACTIVO` member with savings | A deposit by `CAJA`; a withdrawal over the balance | Screen | The deposit joins the card's balances; the over-balance withdrawal shows the date (`aso.savings.spec.ts`) | e2e |
| TC-ASO-021-09 | A closed month refuses a deposit and a withdrawal | A member; the month of a date closed | `POST` a deposit and a withdrawal dated in it; a deposit in an open month | `409`; `409`; `201` | `JRN_PERIOD_CLOSED` with `params.month`; only the earlier record exists | api |

---
