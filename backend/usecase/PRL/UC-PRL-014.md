### UC-PRL-014: Record an employee's novedades of a period

**Goal:** Human resources record an employee's days of absence and vacation and the overtime and double hours of a period, mostly for staff on a fixed salary.

**Description:** Slice 20c. *T-PRL P3 (built 2026-12-15): V270's overtime hours entered as a pay change (L33677) are not taken; they stay novedades here (`HORAS_EXTRA`, `HORAS_DOBLES`), and the days of an approved staff document are added to `AUSENCIA_DIAS` by the run without a row being written here (UC-PRL-017, BR-PRL-047).* A whole replacement of the employee's novedades of the period: `AUSENCIA_DIAS`, `VACACION_DIAS`, `HORAS_EXTRA`, `HORAS_DOBLES`, each a quantity in thousandths (0 removes it; days up to the period's days, hours up to 24 000 a day of the period) with a `reason`, for an `ACTIVO` file (or one ended within the period) of the period's frequency (`NOT_ALLOWED_VALUE` on `employeeId` otherwise, slice 20c), at the period's version, while it is `ABIERTO` or `REABIERTO`. The answer is the employee's novedades now and the period's new version (`periodVersion`, also the `ETag`); they are replaced by deleting the employee's rows of the period and inserting the kept ones. Vacation days count against the balance (UC-PRL-005; a balance below zero is shown, not refused: the labour reviewer's point). The recorder joins the period's `contributors`.

**Revision, T-PRL P4 (R-47; built 2026-12-15; provisional on open conflict #40).** Vacation days are checked against the accrual of BR-PRL-049, which replaces "a balance below zero is shown, not refused" above: a `VACACION_DIAS` quantity is refused when it exceeds the days available at the period's end, which are the days accrued over the file's vacation cycles to that date (1.25 for each full month of each cycle, up to 15 per cycle; in a cycle with an approved opening, only the months after the day the opening was recorded, BR-PRL-049, user 2026-12-18) plus the approved openings' days, less the days taken elsewhere: those of the `VACACION` lines of the closed runs and the `VACACION_DIAS` novedades recorded in other periods whose run has not closed (this employee's rows of this period, which the request replaces, do not count; two open periods therefore cannot each take the same days). The refusal keeps E2's code: `VALIDATION_FAILED`, `OUT_OF_RANGE` on `items[i].quantity`, with `params.maximum` now the smaller of the period's days and the days available, in thousandths. BR-PRL-011's text is unchanged.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.attendance`) |
| Trigger | "Novedades" on an employee of the period |

**Preconditions:** Permission `payroll.attendance`.

**Postconditions (Success):** The employee's `payroll_novelty` rows replaced; the period one version up; an `audit_event` `payroll_novelty.update` with before and after.

**Rules:** BR-PRL-023, BR-PRL-011, BR-PRL-049, BR-PRL-057

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the check against the accrual (`AttendanceService.replaceNovelties`, `VacationDays`; TC-PRL-014-04 and -05 in `PeriodApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)). Note: the brief's "keeps its error code" is read as E2's `OUT_OF_RANGE`; before this revision no vacation limit was refused, so this turns "shown" into "refused" (provisional, to the labour reviewer). RUN-3 (2026-12-20): a fixed-salary file's `HORAS_EXTRA` above 0 is refused (`PRL_CONCEPT_NOT_ALLOWED`, `AttendanceService`; TC-PRL-014-06, 014-07), the dialog no longer offers it.

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`).

**Prototype:** None: V231 hard-codes each employee's overtime (`BT_EMPLOYEES`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/periods/{id}/novelties/{employeeId}` with `If-Match` (the period's) and `{items}` |
| 2 | System | Locks the period; compares its version; checks the status and the file |
| 3 | System | Replaces the rows; adds the contributor; raises the period's version; writes the audit event |
| 4 | System | `200` with the employee's novedades and the period's new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A kind repeated (`NOT_UNIQUE`) or unknown; a quantity out of range (also, from T-PRL P4, above the vacation days available: `OUT_OF_RANGE` with `params.maximum`, BR-PRL-049); a reason missing for a quantity above 0; the employee id not a labour file of the company (`REFERENCE_NOT_FOUND`), or one ended before the period (`OUT_OF_RANGE`). `400` |

**E3: Period frozen** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |
| 2 | Web | The answer never overwrites by itself (GEN-9, GEN-11, case 2; the version is the period's): the dialog reads the period and the employee's novedades (UC-PRL-012) again and takes the version that read gave. This employee's data did not move: it says so and "Guardar" saves. It moved: it lists those fields, "Guardado ahora" against "Lo que usted guardará", offers "Usar lo guardado", and only "Sobrescribir" writes over them. A read that fails keeps the old version |

**E5: Overtime of a fixed-salary file** (at Step 2) `PRL_CONCEPT_NOT_ALLOWED` (BR-PRL-057)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `HORAS_EXTRA` item for a `SALARIO_FIJO` file: `422`, `params.concept` `HORAS_EXTRA`, `params.employees` (the code). The hours of such a file are a monthly entry (UC-PRL-095); a guard's hours come from its attendance and its novelty keeps this item |

#### API Endpoint

`PUT /api/v1/payroll/periods/{id}/novelties/{employeeId}`: synchronous; `{employeeId}` is the labour file's id. **`If-Match` required** (the period's).

```json
{ "items": [ { "kind": "HORAS_EXTRA", "quantity": 6000, "reason": "Inventario de cierre" },
             { "kind": "VACACION_DIAS", "quantity": 2000, "reason": "Vacaciones" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_CONCEPT_NOT_ALLOWED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-014-01 | Recorded, then replaced | An open period; an administrator's file | Overtime and vacation; then absence alone | `200` twice | The second leaves one row; the vacation balance moves on the file; the recorder a contributor | api |
| TC-PRL-014-02 | Refused | A frozen period; an open one | Any; a kind twice; a file ended before the period | `409`, `400`, `400` | | api |
| TC-PRL-014-03 | On screen | Human resources; an administrator's file of the spec's own; its own `MES` of 2026-08 | "Registrar novedades", the employee, overtime, "Guardar novedades" | The employee's novedades | | e2e |
| TC-PRL-014-04 | Vacation days against the accrual (T-PRL P4) | A file hired 2026-03-01, the period ending 2026-08-31 (five full months: 6 250 accrued), no earlier days taken | Record `VACACION_DIAS` 6 250; 6 251 | `200`, `400` | `OUT_OF_RANGE` on `items[0].quantity` with `params.maximum` 6 250; nothing replaced by the refusal | api |
| TC-PRL-014-05 | Two open periods cannot take the same days (T-PRL P4) | The same file; 4 000 recorded in an open period | Record 3 000 in another open period; replace the first with 2 000, then record 3 000 in the second | `400`, `200`, `200` | The first refusal has `maximum` 2 250; replacing a period's own rows does not count against it; an approved opening's days add to what is available | api |
| TC-PRL-014-06 | A fixed-salary file's overtime is not a novelty | A `SALARIO_FIJO` file; a guard | `HORAS_EXTRA` for each | `422` `PRL_CONCEPT_NOT_ALLOWED`; `200` | Nothing written for the first | api |
| TC-PRL-014-07 | On screen | A fixed-salary file; a period of its month | "Registrar novedades", pick the file | The dialog offers the absences, vacation and double hours, not "Horas extra" | | e2e |

---
