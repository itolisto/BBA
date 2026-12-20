### UC-ASO-023: Simulate the year's yield distribution

**Goal:** Show how a year's yield on a member's savings would be worked out and shared, without storing or posting anything.

**Description:** Body: `year` (2000-2100, not after the current year) and `scenarioRateBps` (1-10 000, optional). The rate is the year's `RENDIMIENTO_AHORRO` agreement in force at the last day counted (31 December, or today in the current year); while there is none (the band is "Por definir") the scenario rate is used, and without one the answer is `ASO_RATE_UNDEFINED`. `rateSource` says `AGREEMENT` or `SCENARIO`; an agreement wins over a scenario rate sent. The balance at the end of each day is the member's `REGISTRADO` ordinary + extraordinary + employer; the sum of those balances over the days from 1 January to the last day counted is `sumOfDailyBalances`. The yield is that sum x the rate in bps / (`daysInYear`, 365 or 366, x 10 000), rounded half-up once in exact integer arithmetic; the reserve is 10 % of the yield (half-up) and the member's share the rest (BR-ASO-009). The current year is counted to today (the yield accrued so far). Read-only: no `Idempotency-Key`.

| Field | Value |
|---|---|
| Primary Actor | Association user (`association_member.read`) |
| Trigger | The simulation's disclosure on the member's savings card |

**Preconditions:** Permission `association_member.read`. The member exists in the company.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-009

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S2: Savings and contributions"): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none (a calculation).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST .../members/{id}/savings/yield-simulation` with the year |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the rate in force and the member's daily balances |
| 4 | System | System answers `200` with every intermediate figure: the days, the sum, the average, the rate and its source, the yield, the reserve and the member's share |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: No rate** (at Step 3) `ASO_RATE_UNDEFINED` (BR-ASO-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.year` |

**E4: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` (no year, a year after the current one or out of range, a rate out of range, an unknown field); `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/members/{id}/savings/yield-simulation`: synchronous; a calculation, so no `Idempotency-Key` and no `If-Match`. Body: `{year, scenarioRateBps?}`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_RATE_UNDEFINED` (422), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-023-01 | A yield against a hand-computed figure | A rate of 450 bps agreed from 2025-01-01. A member with a deposit of Q1,000.00 dated 2025-03-01, one of Q500.00 dated 2025-07-01 and a payroll record dated 2025-07-01 with an employer contribution of Q30.00 only | Year 2025 | `200` | Independent calculation: balance 0 for 59 days (1 Jan-28 Feb), 100000 for 122 days (1 Mar-30 Jun), 153000 for 184 days (1 Jul-31 Dec): 12200000 + 28152000 = 40352000 cent-days; average 40352000 / 365 = 110553 (half-up); yield 40352000 x 450 / 3650000 = 4974.9 -> 4975, reserve 497.5 -> 498, member 4477 | api |
| TC-ASO-023-02 | A scenario rate while there is no agreement | The band is "Por definir" | Year 2025 with `scenarioRateBps` 600; without it; with it once an agreement exists | `200` with `rateSource` `SCENARIO`; `422`; `200` `AGREEMENT` | `ASO_RATE_UNDEFINED` with `params.year`; the agreement wins | api |
| TC-ASO-023-03 | The current year counts to today; a leap year | Records in the current year; records in 2024 | The current year; 2024 | `200` | `through` is today and `daysCounted` its day of the year; 2024 has `daysInYear` 366 | api |
| TC-ASO-023-04 | Opening balance, voided records, body, permission, tenant | A member with a deposit in 2024 and a voided one in 2025 | Year 2025; a year after the current; 1999; no body; another company's member; a user without the permission | `200`; `400`; `400`; `400`; `404`; `403` | The balance carries over from 2024 and a void record counts for nothing; `VALIDATION_FAILED`; `RESOURCE_NOT_FOUND`; `AUTH_FORBIDDEN`; nothing is stored | api |
| TC-ASO-023-05 | The simulation's disclosure on screen | A member with savings | Open the disclosure, type a year | Screen | Every intermediate figure and the rate's source are shown (`aso.savings.spec.ts`) | e2e |

---
