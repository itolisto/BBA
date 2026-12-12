### UC-PER-002: Open a fiscal year

**Goal:** The user makes a year available for posting.

**Description:** Creates the twelve monthly periods of a year: since slice 13a (BR-PER-006) the months after the current one (America/Guatemala) are `FUTURE` and the others `OPEN`, so a year before the current one is all open (its old months are closed by 13b's forced close; loading a past year for history belongs to the onboarding plan) and the next year is all `FUTURE`. A year can be opened once. Nothing can be posted into a month whose period does not exist (BR-PER-004).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Abrir ejercicio" on the periods screen |

**Preconditions:** Permission `period.open`.

**Postconditions (Success):** Twelve `accounting_period` rows exist for the year, `FUTURE` after the current month and `OPEN` up to it, and an `audit_event` `fiscal_year.open` exists.

**Rules:** BR-PER-001, BR-PER-004, BR-TAX-014, BR-APR-005

**Prototype:** `ledgerAddYear` L2914 (a prompt that defaults to next year, no range check, creates the twelve months). Deliberate differences: the year is range-checked; opening an existing year is refused; the action needs a permission and is audited.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Abrir ejercicio 2027" (or types a year) |
| 2 | Web | Sends `POST /api/v1/fiscal-years` with `{ "year": 2027 }`, `Idempotency-Key` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body: `year` an integer from 2000 to the year after the current one |
| 4 | System | In one transaction, inserts the twelve periods (`FUTURE` after the current month, `OPEN` the others) and the `audit_event` `fiscal_year.open` (entity type `fiscal_year`, no entity id; `after` holds the year) |
| 5 | System | Answers `201` with `Location: /api/v1/periods?year=2027` and the twelve periods in the list shape of UC-PER-001 |
| 6 | Web | Shows the twelve rows and a saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.open` |

**E2: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-PER-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing `year` gives `REQUIRED`; a value that is not an integer gives `INVALID_FORMAT`; a year outside the range gives `OUT_OF_RANGE` with `min` and `max`; any other field gives `UNKNOWN_FIELD`. Answers `400` with `fieldErrors` and creates nothing |

**E3: The year is already open** (at Step 4) `PER_YEAR_EXISTS` (BR-PER-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year already has periods, including when two requests open it at the same moment (the unique index lets one succeed). Answers `409` with `params.year` and creates nothing |
| 2 | Web | Shows the year's existing periods |

**E4: Missing `Idempotency-Key`** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `fieldErrors` naming the header |

**E5: Same key, different request, or the first still running** (at Step 3) [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` for the reused key, `409` while the first request runs (`API_CONVENTIONS.md`, section 8) |

**E6: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and creates nothing |

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body returns the original `201` and creates nothing more |

#### API Endpoint

`POST /api/v1/fiscal-years`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match` (nothing exists to guard).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "year": 2027 }
```

**Sample Response** `201`, `Location: /api/v1/periods?year=2027`: the list shape of UC-PER-001 with twelve items, each `"version": 1`; opened in 2026, every `"status"` is `"FUTURE"`.

**Error codes:** `PER_YEAR_EXISTS` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-002-01 | Open the next year | User with `period.open`, 2027 not opened | Click "Abrir ejercicio 2027" | Twelve rows "Por abrir" appear | Since 13a a date in 2027 is refused until January comes (`JRN_PERIOD_FUTURE`) | e2e |
| TC-PER-002-02 | Twelve periods | 2027 not opened, the clock in 2026 | `POST { "year": 2027 }` | `201`, twelve items | Months 1 to 12, all `FUTURE`, `version` 1; `Location` header | api |
| TC-PER-002-13 | The current year (slice 13a) | The clock on 15/05/2026 (Guatemala) in a new company | `POST { "year": 2026 }`; then `{ "year": 2025 }` | `201` each | 2026: January to May `OPEN`, June to December `FUTURE`; 2025: all `OPEN` | api |
| TC-PER-002-14 | The years opened before 13a | Two companies with open months after the current one, one with an entry, a closed one (scratch database migrated to the version before) | Migrate | | The open months after the current one with no entry `FUTURE`, a version higher, in every company; the others unchanged; FORCE and the period's guard back on | api |
| TC-PER-002-03 | Audit event | 2027 not opened | `POST` | `201` | One `audit_event` `fiscal_year.open` with the actor and `after.year` 2027 | api |
| TC-PER-002-04 | Year already open | 2027 opened | `POST { "year": 2027 }` with a new key | `409 PER_YEAR_EXISTS` | `params.year` is 2027; still twelve periods | api |
| TC-PER-002-05 | Two requests at once | 2027 not opened | Two `POST`s at the same instant with different keys | One `201`, one `409 PER_YEAR_EXISTS` | Exactly twelve periods exist | api |
| TC-PER-002-06 | Year out of range | none | `year` 1999, and the year after next | `400 VALIDATION_FAILED` | `fieldErrors` has `year` `OUT_OF_RANGE` with `min` and `max`; nothing created | api |
| TC-PER-002-07 | Invalid body | none | No `year`; `"2027"`; `2027.5`; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `INVALID_FORMAT`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-PER-002-08 | Replayed key | 2027 not opened | The same request twice with one key | The same `201` twice | One set of twelve periods and one audit event | api |
| TC-PER-002-09 | Missing key, reused key | none | No header; one key with two different years | `400 VALIDATION_FAILED`; `422 IDEMPOTENCY_KEY_REUSED` | Nothing created in either case | api |
| TC-PER-002-10 | No permission | User without `period.open` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `period.open`; nothing created | api |
| TC-PER-002-11 | Missing XSRF header | User with `period.open` | No `X-XSRF-TOKEN` | `403 CSRF_TOKEN_INVALID` | Nothing created | api |
| TC-PER-002-12 | Tenant isolation | 2027 opened in tenant A only | `POST { "year": 2027 }` as a user of B | `201` | A's periods unchanged; B has its own twelve | api |
