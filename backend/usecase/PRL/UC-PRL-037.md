### UC-PRL-037: See an employee's finiquito draft and its computation, to print

**Goal:** Human resources and Gerencia read an employee's finiquito draft with its computed table, to review and print it.

**Description:** V338 HR-5 stage 1 (BR-PRL-082; ASTRA338 L38951-39028). The answer is the draft's typed figures and the computation, **recomputed at every read** from the file as it stands now (its hire date, its `PAGADA` severance applications): nothing computed is stored. It carries every line of the table (concept, base or period, earned, paid, pending) so the web only prints it (the print is "Proyecto de finiquito laboral", letter, portrait, with the signature lines of V338; the text is the web's).

If a draft no longer computes (the file's hire date moved after the save, so that the months of the average or the last day now fail their check), the answer is still `200` with the typed figures, `computation` null and `computationError` carrying the reason, so the screen can show the form to correct it; it is never a `500`.

The computation:

| Field | Meaning |
|---|---|
| `lines` | four lines, in this order: `AGUINALDO`, `BONO14`, `VACACION`, `INDEMNIZACION` |
| line `base` | the typed base (cents); for `INDEMNIZACION` with `SI`, the monthly base `(severanceBase x months + aguinaldoInAverage + bono14InAverage) / months` rounded half up (cents; null otherwise) |
| line `periodStart`, `periodEnd`, `days`, `cycleDays` | the cycle (or the anniversary year, or the last anniversary year of the severance), the last day, the days counted and the cycle's days: the earned fraction is `days / cycleDays` |
| line `years` | `INDEMNIZACION` only: the whole years of service |
| line `quantity` | `VACACION` only: the pending days, thousandths, rounded half up |
| line `earned`, `paid`, `pending` | cents; `pending` = `earned` - `paid` (`VACACION`: `paid` 0 and `pending` = `earned`, the value of the days); except the severance of a `PENDIENTE` draft, whose `earned` and `pending` are 0 while `paid` still shows (nothing is netted until the decision is made) |
| `severanceCashPaid`, `severancePaidOutside` | the sum of the file's `PAGADA` `INDEMNIZACION` applications, and the typed amount; the `INDEMNIZACION` line's `paid` is their sum |
| `total` | the sum of the lines' `pending` (it may be negative) |
| `subtotal` | true with `severanceDecision` `PENDIENTE`: the total is a subtotal, "con indemnización pendiente de determinación" |
| `needsReview` | true when the severance's `pending` is negative: the severance paid exceeds what is owed, for the labour reviewer |

| Field | Value |
|---|---|
| Primary Actor | Human resources, Gerencia, a reader (`payroll.read`) |
| Trigger | "Liquidaciones y finiquitos", an employee picked; "Imprimir proyecto de finiquito" |

**Preconditions:** Permission `payroll.read`; the file has a draft.

**Postconditions (Success):** None (a read).

**Entities:** `payroll_settlement_draft`, the file's code, hire date and status, the employee's name (through `partners.api`), `payroll_benefit_application` (read).

**Rules:** BR-PRL-082

**Prototype:** V338's "Proyecto de finiquito laboral" paper (ASTRA338 L39008-39014), without the three pending-pay lines (V338:Q10).

**Implementation Status:** Backend built 2026-12-19 (V338 HR-5 stage 1): `SettlementController.get`, `SettlementService.get`; `SettlementApiTest` TC-PRL-037-01 to -03. Web built 2026-12-19 (V338 HR-5 stage 2): the paper (`settlement-paper.ts`) and "Imprimir proyecto de finiquito", printed by the browser from the print layout (ADR-0024); `e2e/payroll.settlements.spec.ts` (TC-PRL-037-04, -05).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/employees/{id}/settlement-draft` |
| 2 | System | Reads the draft of the company's file, the file's hire date and status, its `PAGADA` `INDEMNIZACION` applications |
| 3 | System | Computes (BR-PRL-082) |
| 4 | System | `200` with the draft, the computation and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: No draft, or not the company's file** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: the file has no draft yet (the web then shows the empty form), or is another company's, or does not exist |

#### Alternative Flows

**A1: A draft that no longer computes** (at Step 3) `200` with `computation` null and `computationError` (`reason`: one of UC-PRL-036's four, or `LAST_DAY_BEFORE_HIRE` when the hire date now falls after the last day; and `concept` for `APPLIED_EXCEEDS_EARNED`).

#### API Endpoint

`GET /api/v1/payroll/employees/{id}/settlement-draft`: synchronous; `ETag: "<version>"`.

```json
{ "id": "0193…", "employeeId": "0193…", "employeeCode": "EM-D01", "employeeName": "Empleado Demo 01", "fileStatus": "BAJA",
  "hireDate": "2024-03-15", "lastDay": "2026-12-15", "cause": "DESPIDO_INJUSTIFICADO", "severanceDecision": "SI", "basis": "…",
  "aguinaldoBase": 1200000, "severancePaidOutside": 0, "savedBy": "0193…", "savedAt": "2026-12-19T15:00:00Z", "version": 1,
  "computation": { "lines": [ { "concept": "AGUINALDO", "base": 1200000, "periodStart": "2026-12-01", "periodEnd": "2026-12-15",
                               "days": 15, "cycleDays": 365, "earned": 49315, "paid": 0, "pending": 49315 } ],
                   "severanceCashPaid": 0, "severancePaidOutside": 0, "total": 49315, "subtotal": false, "needsReview": false },
  "computationError": null }
```

(The typed figures are all present; the sample shows a few.)

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-037-01 | The draft and its table | A saved draft with `SI` | GET as a reader (`payroll.read`) | `200` | The typed figures; four lines in order; each `pending` = `earned` - `paid`; `total` the sum of the `pending`; `ETag` the version | api |
| TC-PRL-037-02 | No draft, another company's file, no permission | A file with no draft; a file of company B; a user with no payroll permission | GET each | `404`, `404`, `403` | `RESOURCE_NOT_FOUND`; `AUTH_FORBIDDEN` | api |
| TC-PRL-037-03 | A draft that no longer computes | A draft saved, then the file's hire date moved past the last day by the database owner role | GET | `200` | `computation` null, `computationError.reason` set; no `500` | api |
| TC-PRL-037-04 | Screen: the printed sheet | A draft, opened by a reader | "Imprimir proyecto de finiquito" (the browser's print stubbed), then the print layout | One print; the sheet | The form, the list and the button are hidden on paper; the title "Proyecto de finiquito", the draft notice (posts and pays nothing), the employee, the table, the total (a subtotal when pending), the two signature lines show | e2e |
| TC-PRL-037-05 | Screen: a file with no draft | A file with no draft | Pick it | `404` read as the empty form | "Este expediente aún no tiene proyecto", no paper, the defaults in the form | e2e |
