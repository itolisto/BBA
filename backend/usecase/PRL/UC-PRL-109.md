### UC-PRL-109: See a fortnight's control: declarations, movements, roster, pending items and fingerprints

**Goal:** Human resources and Gerencia see, for a period and frequency, whether the "Control de personal" is complete: the three declarations with author and time, each kind's movements, the files the run would pay and those it would leave out with their reason, what still blocks the confirmation, and the two fingerprints a declaration and the confirmation must carry.

**Description:** V338 HR-2 stage 1 (BR-PRL-075, BR-PRL-076; ASTRA338 L35619-35697, L39076-39099). The control is one per period and frequency; a period never declared answers the same shape with every declaration `NONE`. The answer is also UC-PRL-110's and UC-PRL-111's. Nothing is stored about staleness: every standing is computed from the movements and the files as they are at the read.

- `declarations`: the three kinds in the order `ALTA`, `BAJA`, `SUSPENSION`, each with its `standing` (`NONE` never declared, `CURRENT` the latest answer saw the kind's movements as they are, `STALE` they changed since), the latest `answer` (`true` is "Sí"), `declaredBy`, `declaredAt`, the `declaredFingerprint` and `movementIds` it saw, `seen` (the fingerprint of the kind's movements now, which UC-PRL-110 must carry) and `drafts` (the movement drafts of the kind that concern the frequency). `history` holds every answer ever given, newest first.
- `movements`: the `REGISTRADA` and `AUTORIZADA` movements of the control's period and frequency, by kind, date and id, with the file's code.
- `roster`: `included` (file id, code, scheme, `projectedTerminationDate` (a registered or authorised Baja's date: the person is leaving; null when not), `payEndDate` (the last day the run pays: the earlier of the Baja and the day before a suspension in force on the cut-off begins; null when the whole period is paid; **never a termination**), `absenceAdjustmentCents`, the file's prorated adjustment) and `excluded` (file id, code, `reason` `ALTA_POSTERIOR` or `SUSPENSION_VIGENTE`), by BR-PRL-075: a person with a suspension in force on the cut-off is `included` with his `payEndDate` (V338:Q7-SUSP, the user's decision of 2026-12-20), and is `excluded` `SUSPENSION_VIGENTE` only when no day is left to pay, whatever his scheme; `rosterFingerprint` is what UC-PRL-111 must carry (it covers each file's termination and pay end).
- `pendingChanges`: the `PENDIENTE` file changes of the included files (they, with the drafts, stop the confirmation).
- `confirmation`: who confirmed, when, the roster fingerprint confirmed and whether it is still the current one (`current`); null when never confirmed.
- `ready`: the three answers are current and nothing is pending (the confirmation may be made). `gate`: what the run's steps would answer now, `reason` null when open, else `DECLARATION_MISSING`, `DECLARATION_STALE`, `HR_PENDING`, `NOT_CONFIRMED` or `ROSTER_CHANGED` with the `kinds` concerned (BR-PRL-076's order).
- **What the roster fingerprint covers** (checked by TC-PRL-021-17, 20, 21, 22 and 021-14): for each file of the frequency its id, hire date, projected termination date (a Baja's date), the salary in force at the period's end and whether the roster includes it and why not; each staff document that overlaps the window (id, file, kind, status, dates, days, `salary_adjustment`, revision); each live suspension that overlaps it (id, file, dates, revision, `salary_adjustment`); each live movement of the control (id, kind, file, dates, revision). Anything that moves a figure of the run moves the fingerprint, so a run computed on another one is refused (UC-PRL-021 E9).
- `windowFrom`, `windowTo` and `cutoff`: the window of BR-PRL-075 (days 16 to the end for the month period of `MENSUAL_ANTICIPO`) and the cut-off date (the period's end).

**Fingerprints** (SHA-256 as 64 lower-case hex over UTF-8 text; lines joined by `\n`, fields by `|`, null as `-`, ISO dates, cents, every set sorted by id; no movement status, version or time enters, so the run's authorisation of a movement changes nothing): a kind's: `KIND1|<kind>|<periodId>|<frequency>` and, for each movement of the kind, `<id>|<fileId>|<effectiveFrom>|<effectiveTo>|<revision>`; the roster's: `ROSTER1|<periodId>|<frequency>`, then `F|<fileId>|<hire>|<projectedTermination>|<salaryInForce>|<I|X>|<reason>` per file, `D|...` per staff document and `S|...` per suspension overlapping the window, and `M|...` per live movement of the control (`db/SCHEMA_NOTES.md`, V20261219061100).

| Field | Value |
|---|---|
| Primary Actor | Human resources, Gerencia, a reader (`payroll.read`) |
| Trigger | "Control de personal" opened on a fortnight |

**Preconditions:** Permission `payroll.read` (a holder of `payroll.employee` holds it in every seeded profile; the annotation takes one code).

**Postconditions (Success):** None (a read; the control's row is never created by a read).

**Entities:** `payroll_hr_control`, `payroll_hr_declaration`; reads `payroll_period`, `payroll_personnel_movement`, `payroll_employee`, `payroll_salary`, `payroll_staff_document`, `payroll_file_change`.

**Rules:** BR-PRL-075, BR-PRL-076

**Prototype:** V338's control and its screen (ASTRA338 L35553-35697, L39076-39099).

**Implementation Status:** Backend implemented 2026-12-20 (V338 HR-2 stage 1). `com.bbacore.payroll.prl.hr`: `PersonnelControlController`, `PersonnelControlService`, `PersonnelControlReader`, `PersonnelRosterReader`, `PersonnelControlStore`; `PersonnelControlApiTest` TC-PRL-109-01 to -05 and TC-PRL-109-10 (the database's guards, tried as the owner role), TC-PRL-110-01 to -06, TC-PRL-111-01 to -05. The run reads the roster and the gate in stage 2; web built 2026-12-20 (V338 HR-2 stage 3): `payroll/src/control` (`ControlPage`, `/nomina/personal/control`, menu id `payroll-staff-control`; `control-rules.ts`), e2e TC-PRL-109-11 and -12 in `payroll.control.spec.ts`. The page shows the period and frequency (`?periodo=&frecuencia=`), the three declarations with author and time, each kind's movements count and drafts, what blocks the confirmation, the included staff (code, names, monthly salary and cost centre read from the files and the dimensions, 25 a page, by code) and the excluded in a closed disclosure with the reason in words. Left out: the advance paid at month end of V338's table (no field in the answer yet); a person who is neither the user nor readable by `user.read` shows as "Otra persona" (the answer carries user ids only). Names, cost centres and salaries of the included files are not in the answer (the web reads them from the files).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/periods/{id}/personnel-control?frequency=QUINCENAL` |
| 2 | System | Checks `payroll.read`; reads the period (404 when not the company's) and checks the frequency runs on its kind |
| 3 | System | Reads the control (if any), its answers, the movements, the roster, the drafts and the pending changes; computes each standing, the fingerprints and the gate |
| 4 | System | `200` with the control |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: The frequency is missing, unknown or not run on the period** (at Step 2) `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`, `params.param` `frequency`: absent, not a frequency, or one the period's kind is not run on (`Q1` and `Q2` for `QUINCENAL`, `MES` for `MENSUAL`, `Q1` and `MES` for `MENSUAL_ANTICIPO`) |

**E3: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for a period that is not the company's, another tenant's included, or an id that is not a UUID |

#### Alternative Flows

**A1: A kind never declared** (at Step 3): the declaration is `NONE` with no author and `seen` the fingerprint of an empty or current list; `confirmation` is null and `gate.reason` `DECLARATION_MISSING`.

**A2: A movement withdrawn back to the declared state** (at Step 3): the standing is computed from the fingerprints, so an answer whose kind's movements are again exactly as it saw them is `CURRENT` again.

#### API Endpoint

`GET /api/v1/payroll/periods/{id}/personnel-control?frequency=<QUINCENAL|MENSUAL|MENSUAL_ANTICIPO>`: synchronous, no `ETag` (the fingerprints are the tokens).

```json
{ "periodId": "…", "frequency": "QUINCENAL", "windowFrom": "2026-07-01", "windowTo": "2026-07-15", "cutoff": "2026-07-15",
  "declarations": [ { "kind": "ALTA", "standing": "CURRENT", "answer": false, "declaredBy": "…", "declaredAt": "…",
                      "declaredFingerprint": "…", "movementIds": [], "seen": "…", "drafts": 0 } ],
  "history": [], "movements": [], "pendingChanges": [],
  "roster": { "included": [ { "employeeId": "…", "employeeCode": "EXP-2026-000001", "scheme": "SALARIO_FIJO",
                              "projectedTerminationDate": null, "payEndDate": null, "absenceAdjustmentCents": 0 } ],
              "excluded": [ { "employeeId": "…", "employeeCode": "EXP-2026-000002", "reason": "ALTA_POSTERIOR" } ] },
  "rosterFingerprint": "…", "confirmation": null, "ready": false, "gate": { "reason": "DECLARATION_MISSING", "kinds": ["ALTA"] } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-109-01 | A control never declared | A `Q1` period, two files, one hired after the 15th | `GET` | `200` | Three declarations `NONE`; `history` empty; `confirmation` null; the first file included, the second excluded `ALTA_POSTERIOR`; `gate.reason` `DECLARATION_MISSING`; no `payroll_hr_control` row was created; two reads answer the same fingerprints | api |
| TC-PRL-109-02 | The roster by BR-PRL-075 | A `SALARIO_FIJO` file with a registered suspension covering the 15th, a guard with one, a file with a registered Baja on the 10th, a registered Alta hired on the 5th | `GET` | `200` | The suspended `SALARIO_FIJO` file and the guard included with `payEndDate` the 9th and no termination; the Baja file included with `projectedTerminationDate` and `payEndDate` the 10th; the Alta file included; the movements listed by kind | api |
| TC-PRL-109-03 | The fingerprints follow the movements | A control with a declaration | Record a Baja; correct it; withdraw it; read after each | `200` each | The kind's `seen` and the `rosterFingerprint` change with the record and the correction, and the withdrawal brings them back to the first values; the declaration is `STALE` after the record and `CURRENT` again after the withdrawal (A2) | api |
| TC-PRL-109-04 | Window, frequencies and the monthly advance | A `MES` period of a `MENSUAL_ANTICIPO` file; a `Q1` of it; a `MES` of `QUINCENAL` | `GET` with each | `200`; `200`; `400` | `windowFrom` the 16th for the month period, the period's own start for the `Q1`; the last: `QUERY_PARAM_INVALID` `frequency`; a leaver of the first half stays in the month's roster | api |
| TC-PRL-109-05 | Refusals | A reader; a user with no payroll permission; a period of company B | `GET` without `frequency`; with `X`; as each; the foreign id | `400`; `400`; `403`; `404` | `QUERY_PARAM_INVALID`; `AUTH_FORBIDDEN` with `payroll.read`; `RESOURCE_NOT_FOUND` | api |
| TC-PRL-109-10 | The tables keep what the application leaves to them | The two tables | Update a declaration; delete one; truncate; confirm with two kinds declared; withdraw a confirmation; declare movements of another kind, period or tenant, or a repeated id; read as another tenant | Each refused | Each raises; RLS hides the rows of another tenant | db |
| TC-PRL-109-11 | The screen of the control | Human resources; a `MES` period of June 2026; two `MENSUAL` files, one hired after the cut-off | Open "Control de personal" from the menu, then the fortnight | The page | The window and three rows `Sin declarar`; the first file in the included list with its names, cost centre and Q4,500.00; the second in the excluded list with `ALTA_POSTERIOR` in words; the confirmation off, saying a declaration is missing | e2e |
| TC-PRL-109-12 | A reader sees no way to declare | A user with `payroll.read` and no `payroll.employee`; the recorder | Open the control as each | The page | The reader sees the three rows and the note "read only", no answer, "Declarar" nor confirm; the recorder has them | e2e |
| TC-PRL-109-13 | A suspension in force on the cut-off keeps the file, paid to the day before it begins (HR-2b, rev. HR-2d) | A monthly July control; five files, each with an authorised suspension to the 31st, four with a Baja of the 20th: suspension from the 10th, from the 25th, from 25 June, from the 1st; the fifth not leaving, from the 10th | Read the control | `200` | Included: the leavers with `payEndDate` 2026-07-09 and 2026-07-20 (`projectedTerminationDate` the 20th), the file not leaving with `payEndDate` the 9th and no termination, `absenceAdjustmentCents` 0; the two with no day to pay excluded `SUSPENSION_VIGENTE` | api |
