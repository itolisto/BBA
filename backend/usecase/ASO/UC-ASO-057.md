### UC-ASO-057: Export a loan's plan as XLSX

**Goal:** Take away a loan's plan as a sheet, the stored plan once approved and the computed one before.

**Description:** Query `format` (`xlsx`, required; the parameter stays so that another format can be added without a new route). The file holds the loan's plan: the stored one (`APROBADO` and later) or the one computed from the stored terms, exactly as UC-ASO-043 answers it, in the layout and with the writer of UC-ASO-031 (`platform.api.xlsx.XlsxWriter`): one sheet, `PLAN`, with a header (the folio, the member's number and name, the product, the amount, the rate, the method, the policy, the disbursement date, the term or maturity, the contract number when approved), one row per instalment (`number`, `dueOn`, `opening`, `interest`, `capital`, `payment`, `closing`) and the totals; figures are numbers of cents with the sheet's own format, never floating point arithmetic. **There is no PDF on the server** (ADR-0024): a printed plan is the browser's print of UC-ASO-048's data. The export is audited (`association_loan.export`: folio, source `STORED` or `COMPUTED` and the number of instalments, as UC-ASO-024's) because it takes a member's figures out of the system. Split from the T-ASOC list's UC-ASO-031 (its narrowing note of 2026-12-19); the id 057 is this slice's.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_loan.read` |
| Trigger | "Descargar XLSX" on a loan |

**Preconditions:** Permission `association_loan.read`.

**Postconditions (Success):** Nothing but the log and the audit event of the download (`association_loan.export`, INFO).

**Rules:** BR-ASO-013, BR-ASO-015

**Prototype:** V338's loan screen (`ASOC338` L42359-42410, the plan of a loan) and its simulator's export (`ASOC338` L40828-40869): ported with the deliberate changes of the list's notes (exact amortisation; the XLSX is written on the server, the PDF is the browser's print).

**Counts:** none (one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/loans/{id}/plan?format=xlsx` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the query |
| 3 | System | System reads the loan and its stored instalments, or computes the plan from the terms |
| 4 | System | System writes the sheet with the `XlsxWriter`, then the log and the audit event |
| 5 | System | System answers `200` with the file (`application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`) and its name taken from the folio |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Loan not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, or another company's) |

**E4: Invalid query** (at Step 2) `QUERY_PARAM_INVALID` (BR-ASO-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param`: `format` missing, empty, repeated, `pdf`, `csv`, `XLSX`, or any other parameter |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/loans/{id}/plan?format=xlsx`: synchronous, a file in the answer; no `Idempotency-Key`, no `If-Match`, no list. Query: `format` (required, `xlsx`). It writes an `audit_event` (`association_loan.export`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-057-01 | The plan of a quote and of an approved loan | A `COTIZACION` loan and an `APROBADO` one | `GET ?format=xlsx` for each | `200` | A valid workbook with the sheet `PLAN` that the XLSX reader (`platform.api.xlsx`) opens; one row per instalment with the cents as UC-ASO-043's `plan` for the same loan, and the totals; the approved loan's rows are the stored ones; the file name carries the folio | api |
| TC-ASO-057-02 | `format` is strict | A loan | No `format`; `pdf`; `csv`; `XLSX`; `xlsx&xlsx`; `xlsx&x=1` | `400` each | `QUERY_PARAM_INVALID` with `params.param`; nothing audited | api |
| TC-ASO-057-03 | The export is audited and carries no free text in the event | A loan with a purpose | Read `audit_event` and the log row | Rows | `association_loan.export` with the folio, the source and the number of instalments; no purpose, no member name | api |
| TC-ASO-057-04 | Permission, gate and tenant | A user without `association_loan.read`; a company without settings; another company's loan | `GET` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_loan.read`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-057-05 | Download the plan on the loan | A quote | "Descargar plan (XLSX)" | Screen | A `.xlsx` named with the folio whose numbers are the plan's (`aso.loans.spec.ts`) | e2e |

---
