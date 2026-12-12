### UC-PER-010: Request a fiscal year's closing entry

**Goal:** A holder of `year_close.post` asks for the closing entry of a year that has ended, which another person approves.

**Description:** The request is made from 1 January of the next year while December of the year is `OPEN` (BR-JRN-022). It checks December's other blocking checks (BR-PER-008), reads the year's result lines (families 4 to 6, the closing lines left out, BR-FIN-015) and keeps their SHA-256 as the request's `fingerprint`; it opens a one-step `YEAR_CLOSE` round (ADR-0017 amendment 12) and posts nothing. The preview of what the entry would post is UC-JRN-005. Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (CONTADOR, FIN_GER or ADMIN) |
| Trigger | On "Cierre del ejercicio" under Periodos, picks the year and clicks "Solicitar cierre" |

**Preconditions:** Permission `year_close.post`. The year has ended in America/Guatemala; its December is `OPEN`; the role `YEAR_RESULT` names an account; no closing of the year is `PENDIENTE` or `CONTABILIZADO`.

**Postconditions (Success):** A `year_close` row `PENDIENTE` with its round `OPEN` (one step) and the fingerprint; no entry; an `audit_event` `year_close.request` (`CRITICAL`) with the year, the lines, the parts and the fingerprint.

**Rules:** BR-JRN-020, BR-JRN-022, BR-PER-012, BR-PER-013, BR-FIN-015, BR-APR-001, BR-APR-002, BR-APR-005, BR-AUD-002

**Prototype:** none (V231 has no year-end closing). Deliberate: c-20 c restricted by c-130 a, c-56 a, c-131 a (user, 2026-12-07); the standing decision of 2026-12-11.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Reads the preview (UC-JRN-005), clicks "Solicitar cierre" and confirms |
| 2 | Web | Sends `POST /api/v1/year-closes` with `{ "year": 2025 }`, `Idempotency-Key` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body |
| 4 | System | In one transaction: December `FOR SHARE`, December's other blocking checks, the preview, the round, the closing row (`year_close_live_uq` makes a second live request fail), the audit event |
| 5 | System | Answers `201` with the closing and `Location` |

#### Error Flows

**E1: Invalid year** (at Step 3) `VALIDATION_FAILED` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `year` missing or not an integer of 2000 to 2999. Answers `400` |

**E2: The year has not ended** (at Step 4) `PER_YEAR_NOT_ENDED` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Today (America/Guatemala) is before 31 December of the year. Answers `409` with `params.year` |

**E3: A closing is live** (at Step 4) `PER_YEAR_CLOSE_EXISTS` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `PENDIENTE` or `CONTABILIZADO` already. Answers `409` with `params.closeId` and `params.status` |

**E4: December is closed** (at Step 4) `PER_DECEMBER_CLOSED` (BR-JRN-022, BR-PER-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.year`; reopen December first (UC-PER-004) |

**E5: Nothing to close** (at Step 4) `PER_YEAR_CLOSE_NOTHING` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no December or no result account at a balance. Answers `422` |

**E6: No year result account** (at Step 4) `PER_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The role `YEAR_RESULT` names no account. Answers `422` with `params.role` |

**E7: December's other checks** (at Step 4) `PER_YEAR_CLOSE_CHECKS_FAILED` (BR-PER-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A blocking check of December other than the closing's own fails. Answers `409` with `params.failed` (the codes) |

**E8: No permission; XSRF; repeated key** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`; `403 CSRF_TOKEN_INVALID`; the same `Idempotency-Key` answers the first answer |

#### Alternative Flows

**A1: Preview first** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page and sees UC-JRN-005's preview before asking |

#### API Endpoint

`POST /api/v1/year-closes`: synchronous. **`Idempotency-Key` required.**

**Headers Required:** `Idempotency-Key`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Sample Request**

```json
{ "year": 2025 }
```

**Sample Response** `201`, `Location: /api/v1/year-closes/{id}`, `ETag: "1"`:

```json
{ "id": "01a1...", "fiscalYear": 2025, "status": "PENDIENTE", "requestedBy": "...", "requestedAt": "2026-01-05T16:00:00Z", "decidedBy": null, "fingerprint": "3baea294...", "parts": [], "version": 1 }
```

**Error codes:** `PER_YEAR_NOT_ENDED` (409), `PER_YEAR_CLOSE_EXISTS` (409), `PER_DECEMBER_CLOSED` (409), `PER_YEAR_CLOSE_NOTHING` (422), `PER_SYSTEM_ACCOUNT_MISSING` (422), `PER_YEAR_CLOSE_CHECKS_FAILED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-010-01 | Request | A year ended, 2025's result 600.00 | `POST` `{year: 2025}` | `201` `PENDIENTE` | The fingerprint equals the preview's; one round `OPEN` with one step; no entry posted; one `year_close.request`, `CRITICAL` | api |
| TC-PER-010-02 | The year has not ended | Today in 2026 | `POST` `{year: 2026}` | `409 PER_YEAR_NOT_ENDED` |  | api |
| TC-PER-010-03 | One live closing | A closing `PENDIENTE` | `POST` again | `409 PER_YEAR_CLOSE_EXISTS` | `params.closeId` | api |
| TC-PER-010-04 | Nothing to close | A year with no December | `POST` `{year: 2024}` | `422 PER_YEAR_CLOSE_NOTHING` |  | api |
| TC-PER-010-05 | No year result account | A rejected closing; the role removed | `POST` | `422 PER_SYSTEM_ACCOUNT_MISSING` | `params.role` | api |
| TC-PER-010-06 | December closed | December `CLOSED` | `POST` | `409 PER_DECEMBER_CLOSED` |  | api |
| TC-PER-010-07 | December's other checks | A blocking check of December failing | `POST` | `409 PER_YEAR_CLOSE_CHECKS_FAILED` | `params.failed` | api |
| TC-PER-010-08 | Request from the screen | A year ended with result lines | Open "Cierre del ejercicio", pick the year, click "Solicitar cierre" | The page shows the closing "Pendiente" and its fingerprint |  | e2e |
