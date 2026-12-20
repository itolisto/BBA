### UC-PRL-036: Save an employee's finiquito draft (computed and checked)

**Goal:** Human resources prepare an employee's finiquito: the benefits owed at termination, from figures typed and checked, printed for review. Nothing is posted or paid.

**Description:** V338 HR-5 stage 1 (V338:Q7, labour items provisional; V338:Q10, the finiquito covers benefits only; ASTRA338 L38951-39028). One draft per labour file, `ACTIVO` or `BAJA`, replaced whole by each save: the first save creates it (no `If-Match`), the next ones carry the draft's `If-Match`. The body holds the typed figures only; **nothing computed is stored**. Before it writes, the server runs the computation of BR-PRL-082 over the figures, the file's hire date and the file's severance already paid, and refuses a draft that cannot be computed. The computation is returned with the saved draft (UC-PRL-037 shape).

**Wages, the incentive bonus and productivity of the last days are not typed here**: the fortnight's run pays them up to the termination date (V338:Q10). A terminated employee's open salary advance is not netted (the backlog).

The body (JSON names; cents unless stated; days in thousandths):

| Field | Meaning | Range |
|---|---|---|
| `lastDay` | the last day worked | an ISO date from the file's hire date (a guard of the database proves it too) to 2199-12-31 |
| `cause` | `DESPIDO_INJUSTIFICADO`, `DESPIDO_JUSTIFICADO`, `DESPIDO_INDIRECTO`, `RENUNCIA`, `OTRA` | documentary: it changes no figure |
| `severanceDecision` | the reviewed criterion on severance: `SI`, `NO`, `PENDIENTE` | |
| `basis` | the file's reference and the criterion on severance | 3 to 200 characters, trimmed, one line |
| `aguinaldoBase`, `bono14Base` | the annual base of the benefit, from the ordinary salaries of its cycle | 0 to 100 000 000 |
| `aguinaldoPaid`, `bono14Paid` | what was paid of the benefit in its cycle | 0 to 100 000 000 |
| `vacationCarryDays` | days pending from earlier cycles | 0 to 1 000 000 |
| `vacationAnnualDays` | working days a year agreed | 15 000 to 365 000 |
| `vacationUsedDays` | days taken or applied in the current cycle | 0 to 1 000 000 |
| `vacationBase` | the monthly average, ordinary and extraordinary, for vacation | 0 to 100 000 000 |
| `severanceBase` | the indemnifiable salary average of the last months | 0 to 100 000 000 |
| `averageMonths` | the months of the average | 1 to 6 |
| `aguinaldoInAverage`, `bono14InAverage` | the aguinaldo and Bono 14 earned in those months | 0 to 100 000 000 |
| `severancePaidOutside` | severance paid outside the system | 0 to 1 000 000 000 |

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Liquidaciones y finiquitos", "Calcular y guardar proyecto" (the web stage) |

**Preconditions:** Permission `payroll.employee`; a labour file of the company, `ACTIVO` or `BAJA`.

**Postconditions (Success):** The company's one `payroll_settlement_draft` of the file inserted at `version` 1 or replaced and raised by one, with `saved_by` and `saved_at`; an `audit_event` `payroll_settlement_draft.save` with the typed figures before (an update) and after, and the total; no journal entry, no payment, no change to the file, the applications or the provisions.

**Entities:** `payroll_settlement_draft` (new, `V20261219047000__prl_settlement_draft`): `payroll_employee_id` (unique), `last_day`, `cause`, `severance_decision`, `basis`, the typed figures above, `saved_by`, `saved_at`, standard columns; the database's checks bound every figure and its guard keeps the file, the tenant and the creation fixed, the version rising by one, and `last_day` on or after the hire.

**Rules:** BR-PRL-082, BR-PRL-013, BR-PRL-011, BR-PRL-050

**Open question (provisional, V338:Q7):** a negative net severance (what was paid exceeds what is computed, or the decision is `NO` with severance already paid) is shown, reduces the total and flags the draft for the labour reviewer, as built; `docs/decisions/pending.md`, "BR-PRL-082: a negative net severance on the finiquito", asks the reviewer whether to clamp it at 0 or refuse the draft.

**Prototype:** V338's "Proyecto de baja y finiquito" form, "Calcular y guardar proyecto" and its estimate (ASTRA338 L38951-39028), less the three pending-pay fields (V338:Q10). V338 computes in floating point and one draft per employee with a revision number (L39021); ours is exact and versioned by `If-Match`.

**Implementation Status:** Backend built 2026-12-19 (V338 HR-5 stage 1): `SettlementController.save`, `SettlementService.save`, the pure `SettlementComputation`; `SettlementApiTest` and `SettlementComputationTest` (TC-PRL-036-01 to -13). Web built 2026-12-19 (V338 HR-5 stage 2): "Liquidaciones y finiquitos", `/nomina/liquidaciones`, menu `payroll-settlements`; the form (`settlement-form.ts`), the pure mapping to the body (`settlements-rules.ts`), `e2e/payroll.settlements.spec.ts` (TC-PRL-036-14 to -18). The first save sends an empty `If-Match`, which `core`'s interceptor removes (it would send the file's version otherwise).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/employees/{id}/settlement-draft` with the body (and `If-Match` once a draft exists) |
| 2 | System | Reads the body and checks every field's shape and range |
| 3 | System | Locks the labour file of the company (another company's id is `RESOURCE_NOT_FOUND`); reads its hire date and its `PAGADA` `INDEMNIZACION` applications |
| 4 | System | Compares the version: no draft and no `If-Match`, or the draft's version |
| 5 | System | Computes (BR-PRL-082) and refuses what cannot be computed |
| 6 | System | Inserts or updates the draft; writes the audit event |
| 7 | System | `200` with the draft, its computation and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-082)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`), of another type, outside its range (`OUT_OF_RANGE`), an enumeration outside its values (`NOT_ALLOWED_VALUE`), `basis` shorter than 3 (`TOO_SHORT`), longer than 200 (`TOO_LONG`) or not a trimmed single line (`INVALID_FORMAT`), `lastDay` not a date (`INVALID_FORMAT`) or before the file's hire date (`OUT_OF_RANGE`, `params.min` the hire date), an unknown field (`UNKNOWN_FIELD`). `400`, nothing written |

**E3: Not the company's file** (at Step 3) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for a file of another company or one that does not exist; nothing written |

**E4: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `428 VERSION_REQUIRED` when a draft exists and the request has no `If-Match` (the first save, with no draft, goes without it). `412 VERSION_CONFLICT`, `params.current` the draft's version (0 when none): the request has an older `If-Match`, or an `If-Match` and no draft exists (a draft saved or lost meanwhile; two first saves at once end so too). An `If-Match` that is not a quoted number is `VALIDATION_FAILED` on `If-Match` |

**E5: A draft that cannot be computed** (at Step 5) `PRL_SETTLEMENT_INVALID` (BR-PRL-082)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason`, nothing written, in this order: `APPLIED_EXCEEDS_EARNED` (a paid aguinaldo or Bono 14 above its earned amount; `params.concept` `AGUINALDO` or `BONO14`), `VACATION_NEGATIVE` (the days used above those available), `MONTHS_INVALID` (with `SI`: the months are not 6 once six months from the hire have run, or exceed the time worked), `BASE_MISSING` (with `SI`: `severanceBase` is 0) |

#### Alternative Flows

**A1: A file already `BAJA`** (at Step 3) The draft is saved as for an `ACTIVO` file; the finiquito of a terminated employee is the usual case.

**A2: Severance already paid** (at Step 5) The cash applications of the file (`PAGADA` `INDEMNIZACION`, BR-PRL-050) and `severancePaidOutside` are netted from the severance; a negative net is saved and flagged (`needsReview`), never refused. With `NO` the severance line is 0 and the paid severance still shows; with `PENDIENTE` the total is a subtotal.

#### API Endpoint

`PUT /api/v1/payroll/employees/{id}/settlement-draft` (`{id}` is the labour file's id): synchronous. **`If-Match` is required once a draft exists**; the first save has none.

```json
{ "lastDay": "2026-12-15", "cause": "DESPIDO_INJUSTIFICADO", "severanceDecision": "SI", "basis": "Expediente de prueba, criterio revisado",
  "aguinaldoBase": 1200000, "aguinaldoPaid": 0, "bono14Base": 1200000, "bono14Paid": 0,
  "vacationCarryDays": 0, "vacationAnnualDays": 15000, "vacationUsedDays": 5000, "vacationBase": 360000,
  "severanceBase": 300000, "averageMonths": 6, "aguinaldoInAverage": 150000, "bono14InAverage": 150000, "severancePaidOutside": 0 }
```

The answer is the draft of UC-PRL-037, `ETag: "<version>"`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_SETTLEMENT_INVALID` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-036-01 | First save, then a replacement | An `ACTIVO` file, no draft | PUT with no `If-Match`; then PUT at `"1"` with other figures | `200`, `200` | `ETag` `"1"` then `"2"`; the second replaces every figure; one `audit_event` `payroll_settlement_draft.save` each, the second with before and after; a GET answers the second | api |
| TC-PRL-036-02 | Versions | A draft at version 2 | PUT with no `If-Match`; PUT at `"1"`; PUT at `"1"` on a file with no draft | `428`, `412`, `412` | `VERSION_REQUIRED`; `VERSION_CONFLICT` with `params.current` 2, then 0; the draft unchanged | api |
| TC-PRL-036-03 | Every field error | none | A body with a missing field, `averageMonths` 7, `vacationAnnualDays` 14 000, `cause` `OTRO`, `basis` of 2 characters, `lastDay` before the hire date, a negative base, `foo` | `400 VALIDATION_FAILED` | One field error per field with its code; nothing written | api |
| TC-PRL-036-04 | Paid above earned | A file hired years ago | `aguinaldoPaid` above the aguinaldo earned in the cycle; the same for Bono 14 | `422 PRL_SETTLEMENT_INVALID` | `params.reason` `APPLIED_EXCEEDS_EARNED`, `params.concept` `AGUINALDO` then `BONO14`; nothing written | api |
| TC-PRL-036-05 | Vacation below 0 | As above | `vacationUsedDays` above the carried days plus the annual days x the fraction | `422 PRL_SETTLEMENT_INVALID` | `params.reason` `VACATION_NEGATIVE`; nothing written | api |
| TC-PRL-036-06 | Months and base | A file hired 3 months before the last day; another hired years before | `SI` with 6 months on the first; `SI` with 5 months on the second; `SI` with `severanceBase` 0; `NO` with `severanceBase` 0 and 6 months on the first | `422`, `422`, `422`, `200` | `MONTHS_INVALID`, `MONTHS_INVALID`, `BASE_MISSING`; the `NO` draft saved | api |
| TC-PRL-036-07 | Another company's file, and the permission | A file of company B; a user with `payroll.read` only | PUT on company B's file as company A; PUT as the reader | `404`, `403` | `RESOURCE_NOT_FOUND`; `params.permission` `payroll.employee`; nothing written in either company | api |
| TC-PRL-036-08 | A `BAJA` file | A terminated file | PUT | `200` | The draft saved; `fileStatus` `BAJA` | api |
| TC-PRL-036-09 | Severance already paid is netted | A file with a `PAGADA` `INDEMNIZACION` application of Q2 000.00 and `severancePaidOutside` Q500.00 | PUT with `SI`, then with `NO`, then with `PENDIENTE` | `200` | The severance line's `paid` is Q2 500.00 (`severanceCashPaid` and `severancePaidOutside` apart), its `pending` the earned less that, negative and `needsReview` true when it exceeds; `NO`: earned 0, pending negative, `needsReview`; `PENDIENTE`: pending 0, `subtotal` true; an `AUTORIZADA` or `ANULADA` application is not netted | api |
| TC-PRL-036-10 | Nothing else is written | A file with a draft saved | Count the journal entries, payments, applications and the file before and after a save | `200` | No row created or changed outside `payroll_settlement_draft` and the audit event | api |
| TC-PRL-036-11 | The arithmetic | none | The pure computation over generated cases: a full cycle, days one by one, the maximum figures, halves | n/a | The lines add to the total; a last day of 30 November earns the whole base; the earned amount never falls as the last day grows within a cycle; the maximum figures overflow nothing (`Long` and the exact fractions); a half cent rounds up | unit |
| TC-PRL-036-12 | The day counts | none | Fixed cases: a 29 February hire on a common year, the eve of an anniversary, the first day of a cycle, a hire inside the cycle | n/a | The figures of BR-PRL-082's conventions to the cent | unit |
| TC-PRL-036-13 | The database's guard and checks | An `ACTIVO` file | As the owner role: insert at version 2; a last day before the hire; a figure out of its bound; a duplicate for the file; an update with no version rise, changing the file or the creation; a delete; a truncate; another company's read | Each refused | The checks and the guard refuse; one draft per file; the other company sees none | api |
| TC-PRL-036-14 | Screen: pick, save, read the table, replace, find it in the list | An `ACTIVO` file with no draft | The menu entry, the picker by code, the empty form, a save with missing figures, then the figures and "Calcular y guardar proyecto"; a second save with another base; the list | Saved at versions 1 and 2 | The empty form has V338's defaults (15 days, 6 months); a missing figure is not sent; four lines, the aguinaldo of 15/365 days and Bono 14 of 168/365 to the cent; the total equals the API's; the list row has the total; the form of a reopened draft holds its figures | e2e |
| TC-PRL-036-15 | Screen: severance paid is netted and flagged | A file with a draft saved by the API | `NO` with Q 500.00 paid outside; `PENDIENTE`; `SI` | The paper of each | `NO`: the severance line paid Q 500.00, pending -Q 500.00, the review notice and "Revisar" in the list; `PENDIENTE`: pending 0, paid shown, "Subtotal con indemnización pendiente de determinación", no notice; `SI`: earned on the monthly base, pending = earned - paid | e2e |
| TC-PRL-036-16 | Screen: a refusal and a bad figure | A file with no draft | A paid aguinaldo above the earned one; days with four decimals | The reason text; the field's error | `PRL_SETTLEMENT_INVALID` `APPLIED_EXCEEDS_EARNED` shown with its concept, nothing saved (`404` on the GET); the days field refuses and nothing is sent | e2e |
| TC-PRL-036-17 | Screen: a version conflict | A draft at version 1 open in the form, replaced by another save | A save from the stale form; "Cargar el proyecto vigente"; a save | `412`, then the draft in force, then saved at 3 | The banner shows, the typed figure stays; the reload brings the other figures; the save goes through | e2e |
| TC-PRL-036-18 | Screen: a reader | A user with `payroll.read` and no `payroll.employee` | Open the draft; PUT through the API | The paper and the form disabled; `403` | No save button, the read-only note; the server refuses the PUT | e2e |
