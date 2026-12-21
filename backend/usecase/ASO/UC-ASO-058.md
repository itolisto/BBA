### UC-ASO-058: Discard a quote

**Goal:** Drop a quote that will not go ahead, so that it leaves the work queue and keeps its folio as history.

**Description:** A discard has no body. `If-Match` required. Only a loan `COTIZACION` is discarded (`ASO_LOAN_STATUS_INVALID`, `params.action` `DISCARD`): a loan the analysis has rejected or the credit has decided is closed by its own outcome. The loan becomes `DESCARTADO`, keeps its terms and its folio (never reused), and is read-only. Nothing else is written: a quote has no round, no number but the folio. Split from the T-ASOC list's UC-ASO-041 (change or discard) because a use case has one endpoint (`scripts/contract-check.py`); the id 058 is this slice's choice.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_loan.create`) |
| Trigger | "Descartar" on a quote |

**Preconditions:** Permission `association_loan.create`; the loan is `COTIZACION`.

**Postconditions (Success):** The loan `DESCARTADO`, version one higher; `association_loan.discard` in the log and the audit (INFO; folio and member number).

**Rules:** BR-ASO-015

**Prototype:** V338's association layer (`ASOC338` L42359-42410 the stage and its guard, L42129-42133 and L42232 the numbers, L41989-41996 the rate at the date; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (the plan is exact, the quote stores the terms and never the plan, the folio is a series of the company).

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loans/{id}/discard` with `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the loan `FOR NO KEY UPDATE`, checks the version and that it is `COTIZACION` |
| 4 | System | System sets `DESCARTADO`, writes the log and the audit event |
| 5 | System | System answers `200` with the loan and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Loan not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, or another company's) |

**E5: Not a quote** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `DISCARD` (an already discarded quote is refused alike) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/loans/{id}/discard`: synchronous, no body. `If-Match` required; no `Idempotency-Key` (replayed it answers `412`). Answers `200` with `ETag` and the loan. It writes an `audit_event` (`association_loan.discard`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-058-01 | A quote is discarded | A `COTIZACION` loan | `POST` discard | `200` | `DESCARTADO`; the version is 2; the folio and the terms are kept; the list (UC-ASO-042) shows it under the status `DESCARTADO`; `association_loan.discard` audited | api |
| TC-ASO-058-02 | Only a quote is discarded | Loans `DESCARTADO`, `EN_APROBACION`, `APROBADO`, `RECHAZADO` | `POST` discard on each | `409` each | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `DISCARD`; nothing changes | api |
| TC-ASO-058-03 | A discarded quote cannot be changed or received, and its folio is not reused | A discarded quote | UC-ASO-041 and UC-ASO-044 on it; a new quote | `409`; `409`; `201` | `ASO_LOAN_STATUS_INVALID`; the new quote's folio is the next of the year's counter, not the discarded one's | api |
| TC-ASO-058-04 | Version | A quote | A stale `If-Match`; none; twice | `412`; `428`; `200` then `412` | `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED` | api |
| TC-ASO-058-05 | Permission, gate, tenant | A reader; a company without settings; another company's loan | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_loan.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |

---
