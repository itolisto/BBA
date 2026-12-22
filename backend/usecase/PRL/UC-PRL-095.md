### UC-PRL-095: Save an employee's monthly entry of a period (hours, extra bonus, productivity)

**Goal:** Human resources states, for one fixed-salary employee, the overtime hours, the extra bonus and the productivity incentive the month's closing run pays, with their support.

**Description:** T-PRL-RUN RUN-3 (2026-12-20; V338:Q6, V3-C4; V338 L34892-34974; BR-PRL-057). The id is UC-PRL-095: the list's UC-PRL-085 was taken by RUN-2's advance options. A *monthly entry* is one row per closing period (`Q2` or `MES`) and labour file with `SALARIO_FIJO` scheme (a guard's `TURNOS` hours come from its attendance and its standing concepts stay as they are). It holds the three values the run pays that month and it **replaces** the file's standing value of each (BR-PRL-043) for that month only, with no split of the 16th. Written by a holder of `payroll.prepare`, as a draft (`BORRADOR`); one live row per period and file, so a second save replaces the first (`If-Match` on its version). The period's `ORDINARIA` run of the file's frequency may not exist yet; if it does, it must be a `BORRADOR` (E5). A value of hours or productivity above 0 needs the file's permission (`overtimeAllowed`, `productivityAllowed`, BR-PRL-070; E4). Saving moves the run's inputs, so a draft run computed before the save is stale until it is recomputed (UC-PRL-021 E9).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Guardar" on a row of the grid "Novedades del mes" |

**Preconditions:** Permission `payroll.prepare`; the period is a `Q2` or `MES` period; the file belongs to the frequency that period closes (`QUINCENAL` for `Q2`; `MENSUAL` and `MENSUAL_ANTICIPO` for `MES`), is `SALARIO_FIJO` and was employed in the period.

**Postconditions (Success):** The entry is stored `BORRADOR` with the saver and the time; an `audit_event` `payroll_monthly_entry.save`.

**Rules:** BR-PRL-057, BR-PRL-043, BR-PRL-070

**Prototype:** V338 `PayrollGT` L34892-34974 (`saveVariables`, `checkEntitlements`).

**Implementation Status:** Implemented (T-PRL-RUN RUN-3, 2026-12-20, backend and web): `MonthlyEntryService.save`, `MonthlyEntryController`, the guard `payroll_monthly_entry_guard`; the grid and its dialog on the draft run's page (`monthly-entries.ts`, `monthly-entry-dialog.ts`); TC-PRL-095-01..10.

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/periods/{id}/monthly-entries/{employeeId}` with `{overtimeHours, extraBonus, productivity, support?, agreement?, indicator?}` (`If-Match` when the entry exists) |
| 2 | System | Holds the period `FOR SHARE` (as a movement write does), reads the file and the period: the period closes a month and fits the file's frequency (E3); the file is `SALARIO_FIJO` (E4) |
| 3 | System | Checks the values: hours 0 to 100, at most two decimals (sent as thousandths, multiples of 10); the amounts 0 to Q1,000,000.00; the texts 3 to 160 characters when sent (E2) |
| 4 | System | Checks the permissions of the file for the hours and the productivity (E4) and, for a change against the standing value, the support (and, for a productivity change above 0, the agreement and the indicator) (E2) |
| 5 | System | Checks that the period's `ORDINARIA` run of the file's frequency is a `BORRADOR` or does not exist (E5) |
| 6 | System | Inserts the entry, or replaces the live one at its version; the sender is its saver; writes the audit event |
| 7 | System | `200` (`201` when new) with the entry and the standing values it replaces, `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid body, missing support** (at Steps 3, 4) `VALIDATION_FAILED` (BR-PRL-057)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with field errors: a value out of range or with more than two decimals of hours; a text outside 3 to 160; the support missing when a value differs from the standing one (or the hours are above 0); the agreement or the indicator missing when the productivity is above 0 and differs from the standing one |

**E3: A period that closes no month, or a file of another frequency** (at Step 2) `PRL_MONTHLY_ENTRY_PERIOD_INVALID` (BR-PRL-057)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.periodKind`, `params.frequency`; nothing written |

**E4: A concept the file does not allow** (at Steps 2, 4) `PRL_CONCEPT_NOT_ALLOWED` (BR-PRL-057, BR-PRL-070)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.concept` (`HORAS_EXTRA`, `INCENTIVO_PRODUCTIVIDAD` or `MONTHLY_ENTRY` for a guard's file), `params.employees` (the file's code); nothing written |

**E5: The run has left its draft** (at Step 5) `PRL_MONTHLY_ENTRY_FROZEN` (BR-PRL-057)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.runNumber`, `params.status`: the run is `EN_REVISION`, `VALIDADA`, `APROBADA`, `CERRADA` or `PAGADA`; it is returned to draft first. The database refuses the same write |

**E6: Stale, unknown** (at Steps 1, 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` (the entry changed), `428` (it exists and no `If-Match`), `404` (a period or file of another company, or a file that is not in the period) |
| 2 | Web | The answer never overwrites by itself (GEN-9, GEN-11, case 1): the dialog reads the period's entries (UC-PRL-086) again and takes the version that read gave. Nothing the person edits moved: it says so and "Guardar" saves. Something moved: it lists those fields, "Guardado ahora" against "Lo que usted guardará", offers "Usar lo guardado", and only "Sobrescribir" writes over them. A read that fails keeps the old version. A `428` on a first save (another person saved the entry meanwhile) is answered the same way |

#### Alternative Flows

**A1: A value equal to the standing one** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An entry whose three values equal what the file's standing concepts give, and with no hours, is a valid entry with no support needed: it pins the month's values against a later standing change |

**A2: The entry replaces a discarded one** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The unique row is the live one (not `DESCARTADA`); after a discard a new save inserts a new row. An entry `INTEGRADA` or `EN_PLANILLA` is never saved over: the run's return or void makes it a draft first (BR-PRL-057) |

#### API Endpoint

`PUT /api/v1/payroll/periods/{id}/monthly-entries/{employeeId}`: synchronous, `If-Match` when the entry exists.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_MONTHLY_ENTRY_FROZEN` (409), `VERSION_CONFLICT` (412), `PRL_MONTHLY_ENTRY_PERIOD_INVALID` (422), `PRL_CONCEPT_NOT_ALLOWED` (422), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-095-01 | A first entry | A `SALARIO_FIJO` file with both permissions and a standing bonus; a `MES` period | Hours 8.50, a bonus, a productivity with its agreement and indicator, and the support | `201` `BORRADOR` | The entry names its saver; the standing values it replaces are returned; one audit event | api |
| TC-PRL-095-02 | A second save replaces the first | The entry above | `PUT` with its `If-Match`; then without; then with an old one | `200`; `428`; `412` | One live row, its version up | api |
| TC-PRL-095-03 | The body | The same | Hours of 100.01 and 8.505, an amount of Q1,000,000.01, a one-character support, a productivity with no agreement | `400` with the field errors | Nothing written | api |
| TC-PRL-095-04 | The file's permissions and scheme | A file with the overtime flag off; one with the productivity flag off; a guard's file | Hours above 0; productivity above 0; any entry | `422` `PRL_CONCEPT_NOT_ALLOWED` for each, with the concept | The hours at 0 and the productivity at 0 are accepted on the first file | api |
| TC-PRL-095-05 | The period and the frequency | A `Q1` period; a `Q2` period and a `MENSUAL` file | Each | `422` `PRL_MONTHLY_ENTRY_PERIOD_INVALID` | Nothing written | api |
| TC-PRL-095-06 | The run has left its draft | The month's run submitted | A save | `409` `PRL_MONTHLY_ENTRY_FROZEN`; the same write as the owner is refused by the database | The entry unchanged | api |
| TC-PRL-095-07 | A save and a discard take the period lock | A draft run and an entry; the owner holds the period `FOR NO KEY UPDATE` (as a preparation does) | A save and a discard meanwhile | Both wait until the holder commits, then answer `200` | `saved_at` is later than the holder's instant; a submission then refuses the run as stale | api |
| TC-PRL-095-08 | Another company's period or file; no permission | Two companies | Each | `404`; `403` | Nothing written | api |
| TC-PRL-095-09 | The database refuses what the service refuses | Fixed-salary files, one with each permission off; a guard; a Q1 period; a month period; a draft run and, after its submission, the same run in review | The owner role writing an entry for the guard, for the Q1 period, for the file with the hours or the productivity above 0 without the permission, with hours and no support; an update of a draft that keeps `saved_at`; a freeze into the draft run that also moves `saved_at`; an integration while the run is in review and one naming another run; a write that moves `saved_at` of a frozen entry; a delete | Refused | `check_violation` each (`payroll_monthly_entry_guard` and the table's checks); a delete is refused by the no-delete trigger; the row is unchanged | api |
| TC-PRL-095-10 | On screen | A draft ordinary run of a month with a fixed-salary file | Open "Novedades del mes"; edit the file with hours, a bonus and no support; add the support; save; edit again; recompute | The dialog refuses without the support; the row shows the entry as "Borrador" with its hours and bonus; the second save replaces the first | | e2e |

---
