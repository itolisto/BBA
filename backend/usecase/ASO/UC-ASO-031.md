### UC-ASO-031: Export a simulated plan as PDF or XLSX

**Goal:** Take away the plan a simulation shows, as a document to hand to the associate or a sheet to work on.

**Description:** Query `format` (`pdf` or `xlsx`, required). The body is UC-ASO-030's, and the file holds the plan that request would answer, computed again by the server (the web never sends figures to print): a header with the product, the amount, the disbursement date, the term or maturity, the method, the policy, the rate and whether it can be formalised, one row per instalment (`number`, `dueOn`, `opening`, `interest`, `capital`, `payment`, `closing`) and the totals. The PDF is drawn by the server's renderer, as for the books; the XLSX is written by `platform.api.xlsx` (ADR-0030), money cells as numbers of cents with the currency format, no formulas. A request UC-ASO-030 would refuse is refused here alike. Bounded (at most 60 instalments), so it answers in the request, with `Content-Disposition: attachment` and the file's content type; no job. No audit event (nothing is stored).

**Narrowing (2026-12-19, S3):** the T-ASOC list's UC-ASO-031 also covered the export of a loan's plan, `GET /api/v1/association/loans/{id}/plan` (permission `association_loan.read`). That half is not here: it is a new use case written with S4, when loans exist (ids are never reused).

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | "Descargar PDF" or "Descargar XLSX" on the loan simulator |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-013

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S3: Loan engine and simulator"): V338 prints its plan from the browser; here the server draws it so the file always equals the engine's plan.

**Counts:** none (a file).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loan-simulations/export?format=pdf` (or `xlsx`) with the simulation's body |
| 2 | System | System runs the checks of "Every authenticated request" and of UC-ASO-030 (Steps 2 to 5) |
| 3 | System | System writes the PDF or the XLSX from the plan (BR-ASO-013) |
| 4 | System | System answers `200` with the file as an attachment |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid format or body** (at Step 2) `VALIDATION_FAILED, QUERY_PARAM_INVALID` (BR-ASO-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` `QUERY_PARAM_INVALID` for a missing or unknown `format`; `400` `VALIDATION_FAILED` for a body UC-ASO-030 E3 refuses |

**E4: A plan UC-ASO-030 refuses** (at Step 2) `ASO_TERM_OUT_OF_RANGE, ASO_SEASON_INVALID, ASO_VEHICLE_NOTE_REQUIRED, ASO_RATE_UNDEFINED, ASO_AMOUNT_BELOW_TERM, ASO_INSTALMENT_BELOW_INTEREST, ASO_PLAN_SETTLES_EARLY` (BR-ASO-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with the code and `params` of UC-ASO-030's E4 to E10; no file |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/loan-simulations/export?format=pdf|xlsx`: synchronous, a file in the answer (`application/pdf`; `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`); a calculation, so no `Idempotency-Key` and no `If-Match`. Body: UC-ASO-030's. Query: `format` (required).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_TERM_OUT_OF_RANGE` (422), `ASO_SEASON_INVALID` (422), `ASO_VEHICLE_NOTE_REQUIRED` (422), `ASO_RATE_UNDEFINED` (422), `ASO_AMOUNT_BELOW_TERM` (422), `ASO_INSTALMENT_BELOW_INTEREST` (422), `ASO_PLAN_SETTLES_EARLY` (422), `VALIDATION_FAILED` (400), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-031-01 | The XLSX holds the plan | The body of a 24-instalment plan | `format=xlsx` | `200`, an attachment | Opened with the platform reader: the header, 24 rows and a totals row equal UC-ASO-030's answer cent for cent; money cells are numbers; no formula | api |
| TC-ASO-031-02 | The PDF holds the plan | The same body | `format=pdf` | `200`, an attachment | `application/pdf`, starts with `%PDF`; the text holds the amount, the rate and the last payment | api |
| TC-ASO-031-03 | Format, body, a refused plan, permission | none | No `format`; `format=csv`; a plan UC-ASO-030 refuses; a user without the permission | `400`; `400`; `422`; `403` | `QUERY_PARAM_INVALID`; `QUERY_PARAM_INVALID`; the code of UC-ASO-030 and no file; `AUTH_FORBIDDEN` | api |
| TC-ASO-031-04 | The downloads on screen | A simulated plan | "Descargar PDF" and "Descargar XLSX" | Screen | Two downloads start with the plan's figures; with no plan simulated the buttons are disabled (`aso.simulator.spec.ts`) | e2e |

---
