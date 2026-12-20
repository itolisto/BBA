### UC-ASO-031: Export a simulated plan as XLSX (its PDF is the simulator's print view)

**Goal:** Take away the plan a simulation shows, as a sheet to work on or, printed by the browser from the simulator's print view, a document to hand to the associate.

**Description:** Query `format` (`xlsx`, required; the parameter stays so that another format can be added without a new route). The body is UC-ASO-030's, and the file holds the plan that request would answer, computed again by the server (the web never sends figures to print): a header with the product, the amount, the disbursement date, the term or maturity, the method, the policy, the rate and whether it can be formalised, one row per instalment (`number`, `dueOn`, `opening`, `interest`, `capital`, `payment`, `closing`) and the totals. The XLSX is written by the server from `platform.api.xlsx`; **there is no PDF on the server** (decision 2026-12-19, ADR-0024): the PDF is the browser's print ("Imprimir / PDF") of the simulator page's print view, which shows the same plan from UC-ASO-030's answer.

**Narrowing (2026-12-19, S3):** the T-ASOC list's UC-ASO-031 also covered the export of a loan's plan, `GET /api/v1/association/loans/{id}/plan` (permission `association_loan.read`). That half is not here: it is a new use case written with S4, when loans exist (ids are never reused).

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | "Descargar XLSX" or "Imprimir / PDF" on the loan simulator |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-013

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S3: Loan engine and simulator"): V338 prints its plan from the browser, and so does this build (ADR-0024); the XLSX is written by the server so that it always equals the engine's plan.

**Counts:** none (a file).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loan-simulations/export?format=xlsx` with the simulation's body |
| 2 | System | System runs the checks of "Every authenticated request" and of UC-ASO-030 (Steps 2 to 5) |
| 3 | System | System writes the XLSX from the plan (BR-ASO-013) |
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

`POST /api/v1/association/loan-simulations/export?format=xlsx`: synchronous, a file in the answer (`application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`); a calculation, so no `Idempotency-Key` and no `If-Match`. Body: UC-ASO-030's. Query: `format` (required).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_TERM_OUT_OF_RANGE` (422), `ASO_SEASON_INVALID` (422), `ASO_VEHICLE_NOTE_REQUIRED` (422), `ASO_RATE_UNDEFINED` (422), `ASO_AMOUNT_BELOW_TERM` (422), `ASO_INSTALMENT_BELOW_INTEREST` (422), `ASO_PLAN_SETTLES_EARLY` (422), `VALIDATION_FAILED` (400), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-031-01 | The XLSX holds the plan | The body of a 24-instalment plan | `format=xlsx` | `200`, an attachment | Opened with the platform reader: the header, 24 rows and a totals row equal UC-ASO-030's answer cent for cent; money cells are numbers; no formula | api |
| TC-ASO-031-02 | The print view holds the plan | A simulated plan on the simulator page | "Imprimir / PDF" (`window.print` stubbed) | Screen | The print view shows the amount, the rate, the method, the 24 rows and the totals equal to the simulation's, and no button or filter; the browser's print is called once (`aso.simulator.spec.ts`) | e2e |
| TC-ASO-031-03 | Format, body, a refused plan, permission | none | No `format`; `format=pdf` or `format=csv` (the server renders no PDF); a plan UC-ASO-030 refuses; a user without the permission | `400`; `400`; `422`; `403` | `QUERY_PARAM_INVALID`; `QUERY_PARAM_INVALID`; the code of UC-ASO-030 and no file; `AUTH_FORBIDDEN` | api |
| TC-ASO-031-04 | The download on screen | A simulated plan | "Descargar XLSX" | Screen | A download starts with the plan's figures; with no plan simulated "Descargar XLSX" and "Imprimir / PDF" are disabled (`aso.simulator.spec.ts`) | e2e |

---
