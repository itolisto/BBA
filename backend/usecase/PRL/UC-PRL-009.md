### UC-PRL-009: Retired: End an employment

**Status: Retired** (2026-12-19, V338 HR-1 stage 3). The id is never reused. This use case was the direct termination of a labour file, `POST /api/v1/payroll/employees/{id}/termination` (operation `terminateLabourFile`): anyone holding `payroll.employee` ended an `ACTIVO` file on a date with a reason, with no authorisation. V338 ends a file only with a Baja movement that a run's approval authorises (V338:Q6), so the endpoint, its request schema `TerminationRequest` and `LabourFileService.terminate` are removed. The contract line below is the endpoint as it was, kept only so the use case table and the older documents that cite it stay readable.

**Replaced by:** UC-PRL-101 (record a Baja: the date and reason, checked against the file's latest salary and post), UC-PRL-022 (the run's approval authorises the fortnight's movements; the Baja then ends the file on its date, ends its open post the same day and writes `payroll_employee.terminate`, WARNING), UC-PRL-102 and UC-PRL-105 (correct or withdraw it while it is registered).

**Rules:** BR-PRL-019 (as revised: `BAJA` is for good and reached only through an authorised Baja).

#### API Endpoint (as it was)

`POST /api/v1/payroll/employees/{id}/termination`: synchronous, `If-Match` required, body `{ "terminationDate": "2026-11-30", "reason": "Renuncia voluntaria" }`. Today the path answers `404` or `405`.

#### Implementation Status

Retired 2026-12-19 (V338 HR-1 stage 3): the endpoint, `TerminationRequest` and `LabourFileService.terminate` are removed; the web page of a file has no "Dar de baja" button; `backend/openapi.json` is regenerated. The write of a `BAJA` file and its audit event moved into `LabourFileService.endByBaja`, called only by the authorisation (`prl.hr.MovementAuthorisation`). The database no longer lets an `ACTIVO` file become `BAJA` without an authorised Baja of the file on that date (migration `V20261219060500__prl_baja_by_movement.sql`; `payroll_employee_guard`). The tests moved as follows.

| Removed | Now covered by |
|---|---|
| The ended file (date, reason, audit event, later changes refused) | TC-PRL-022-55 (the approval ends the file with its reason and audit event), TC-PRL-022-58 (the open post ends on the date), TC-PRL-009-02 (an ended file refuses the file changes) |
| The date refused | TC-PRL-101-09 (a Baja before the file's latest salary, post or hire: `PRL_MOVEMENT_DATE_INVALID`, `params.min`), TC-PRL-101-10 (one overtaken between recording and approval) |
| Ended twice | TC-PRL-101-05 (a Baja for a `BAJA` file is refused) |
| The database keeps `BAJA` | TC-PRL-009-03 (`BAJA` back to `ACTIVO` refused), TC-PRL-101-08 (a file ends only with an authorised Baja on its date; the authorised Baja alone is refused at commit) |
| On screen | TC-PRL-009-04 (the file's page offers no termination); the Baja on screen is stage 5 of HR-1 (`payroll.movements.spec.ts`) |

The tests that only need an ended file (settlement, advances, contributions, period, attendance) write it as the owner with the guard disabled (`TerminationFixtures`, test sources); the real flow is the movement's.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-009-01 | The direct termination is gone | An active file | `POST .../termination` | `404` or `405` | The file stays `ACTIVO` | api |
| TC-PRL-009-02 | An ended file refuses the file changes | A `BAJA` file | A salary, a post, a change request | `409` | `PRL_EMPLOYEE_NOT_ACTIVE` | api |
| TC-PRL-009-03 | The database keeps `BAJA` | A `BAJA` file | `UPDATE` its status back to `ACTIVO` as the application role | Refused by the guard | | api |
| TC-PRL-009-04 | The page has no termination | Human resources; an active file | Open the file's page | No "Dar de baja" button | `terminate` absent | e2e |

---
