### UC-PRL-091: Save an employee's card (the operator's check of one computed employee)

**Goal:** The preparer records, employee by employee, that they read the figures the run computed for that person, so the run is not sent to the accountant with a line nobody looked at.

**Description:** T-PRL-RUN RUN-5, read-only half (designed 2026-12-20; V338:Q6, V3-C12, C-L6; BR-PRL-062; V338 `markCard` ASTRA338 L35324-35329, `monthlyCards` L35311-35323). A *card* ("ficha") is one row of `payroll_run_card` per run and employee: the employee's `stamp` at the moment the preparer saved it, and who and when. It exists only for an `ORDINARIA` run of a closing period (`Q2` or `MES`): an `ANTICIPO` and a run of any other kind have none (V338 L35927-35929), and a `Q1` run is outside the month's check (taken provisionally, build log). It is written only while the run is `BORRADOR`, by a holder of `payroll.prepare`, for an employee the run pays (a file with lines in it); a second save of the same employee replaces the first (a new `saved_by`, `saved_at` and `stamp`). Saving a card changes **no figure and not the run's version**: the `If-Match` proves that the preparer read the run's current computation (a recomputation, UC-PRL-020, moves the version).

**The stamp (exact).** `stamp` is the lowercase hexadecimal SHA-256 of the UTF-8 text made by joining these lines with `\n` (no trailing newline). A `null` or absent value is `-`, a boolean `true` is `T` and `false` `F`, and in a text value `\` is written `\\` and `|` `\|` (the conventions of UC-PRL-126's fingerprint):

```
CARD1|<runId>|<employeeId>
L|<n>|<concept>|<quantity>|<amount>|<branchId>|<costCentreId>|<businessLineId>|<projectId>|<adjustReason>|<salaryChanged>   one per line of the employee in the run, by line_no; <n> is the line's position among the employee's lines (1, 2, ...), not the run's line_no, which moves when another employee's lines change
E|<entryId>|<savedAt>       the employee's live monthly entry of the run's period (UC-PRL-095) and its saved_at in microseconds since the epoch (only a save or a discard moves it; its version also moves with a run's freeze, integration and thaw), or E|-|-
```

The stamp holds the employee's computed lines, their settlement inputs and the monthly entry the computation read: **RUN-4's deduction row, ISR entry and decisions on salary advances (UC-PRL-088..090) are the lines `D|`, `I|` and `S|` before `E`**, for the ordinary run of a `Q2` or `MES` period (`OperatorComposition`; a save moves `saved_at`, which is in `D` and `I`, so a change back to the defaults is a change too; one version of the stamp: `CARD1`). A card is **current** while its stored stamp equals the stamp computed now from the run's lines and inputs; a recomputation that changes the employee's lines, or an entry saved or discarded after the save, makes the card stale. A stale card is not deleted: the run's page shows it as stale (UC-PRL-019, `employees[].card.current`) and the preparer saves it again.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Guardar ficha" on an employee of a draft run, in the "Fichas" panel of the run's page |

**Preconditions:** Permission `payroll.prepare`; the run is a `BORRADOR` `ORDINARIA` run of a `Q2` or `MES` period; the employee has lines in it; the run is not stale against a monthly entry (E6).

**Postconditions (Success):** One `payroll_run_card` row for the run and employee, its stamp the current one; an `audit_event` `payroll_run_card.save` with the actor, the run, the employee and the stamp. The run row is not written (its version stays).

**Rules:** BR-PRL-062, BR-PRL-053, BR-PRL-030

**Prototype:** V338 `PayrollGT` `markCard` L35324-35329 (the card holds `stamp`, `user`, `at`; the event "Ficha de nómina guardada"); `monthlyCards` L35311-35323 (a card is `saved` only when its stamp equals the current one); the save on screen L38153.

**Implementation Status:** Built (2026-12-20, T-PRL-RUN RUN-5 read-only half, backend): `POST /api/v1/payroll/runs/{id}/cards/{employeeId}`, `payroll_run_card` (`V20261219062200`), package `prl.operator`; TC-PRL-091-01..10, 14 (the makers) and 15 are `OperatorCardApiTest`. The submission's gate is built (2026-12-21, after RUN-4: TC-PRL-091-11..13 and 17 are `OperatorGateApiTest`; the saver of a card is recorded as a maker **at the save**, a replaced saver included, TC-PRL-091-14, TC-PRL-021-31); the card in UC-PRL-019's `employees[]` is built. Web built 2026-12-20: the "Fichas" panel of the draft run's page (`operator-cards.ts`, state by `employees[].card`, "Guardar ficha" and "Guardar las fichas pendientes"), TC-PRL-091-16 in `payroll.runs.spec.ts`; `e2e/support/operator.ts` saves the cards over the API for the gate.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/cards/{employeeId}` with `If-Match` (the run's version) and `{"checked": true}` |
| 2 | System | Locks the period `FOR NO KEY UPDATE`, then the run (as every draft writer does); checks the status (E3), the version (E2), that the run is of a kind and period that has cards and the employee has lines in it (E4) and that no monthly entry changed since the computation (E6) |
| 3 | System | Computes the employee's stamp; inserts the card, or replaces the run's card of that employee (`saved_by`, `saved_at`, `stamp`); writes the audit event |
| 4 | System | `201` the first time, `200` on a replacement, with the card; the run's `ETag` is unchanged |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Stale or missing version** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` (the run was recomputed or changed since the preparer read it: the figures they checked are gone); `428` (no `If-Match`) |

**E3: The run has left its draft** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030, BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status`; nothing written. The database refuses the same write (TC-PRL-091-15) |

**E4: No card exists for this** (at Step 2) `RESOURCE_NOT_FOUND` (BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: an unknown run or employee, another company's, an employee with no line in the run, or a run that has no cards (an `ANTICIPO`, a run of another kind, a `Q1` run). No error code is minted for a run kind (build log) |

**E5: The body** (at Step 1) `VALIDATION_FAILED` (BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with a field error on `checked` when it is missing or not `true` (the card is an attestation, V338 L38153); nothing written |

**E6: The run is stale against a monthly entry** (at Step 2) `PRL_RUN_ENTRIES_CHANGED` (BR-PRL-057, BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.employees`: an entry of the period was saved or discarded after the run was computed (`computed_at`, RUN-3); the card would attest figures the entry has already moved. The way out is the recomputation (UC-PRL-020) |

#### Alternative Flows

**A1: A second save replaces the first** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The unique row `(run, employee)` is updated in place: another preparer may replace it, and the new saver is the card's `saved_by`. The earlier saver is not kept on the row (the audit events keep it), but **every saver of a card, a replaced one too, is a maker of the run** (BR-PRL-053): the row `payroll_run_maker` (`CARD`) is written at the save and by the card's database guard, and never removed (V338 reads its authors from what is stored, L35326, L35306; the invariant of segregation of duties wins) |

**A2: A recomputation does not delete cards** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-PRL-020 keeps the cards; each is current or stale by its stamp. A card of an employee the recomputation no longer pays is kept and ignored by the submission's check |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/cards/{employeeId}`: synchronous. `{employeeId}` is the labour file's id. **`If-Match` required** (the run's version; the call does not change it). **`Idempotency-Key` accepted, not required** (a save is a replacement: a repeat gives the same row). Permission `payroll.prepare`.

Request: `{ "checked": true }`

Response `201` (first save) or `200` (replacement), no `ETag` of its own:

```json
{
  "runId": "5d0c0f6e-0000-4000-8000-000000000001",
  "employeeId": "5d0c0f6e-0000-4000-8000-0000000000e1",
  "code": "EM-D01",
  "stamp": "3b9f…(64 lowercase hex digits)",
  "savedBy": "5d0c0f6e-0000-4000-8000-0000000000a1",
  "savedByName": "…",
  "savedAt": "2026-12-20T15:04:05Z",
  "current": true
}
```

**Counts:** none (one row). **Pagination / filters:** none.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_RUN_ENTRIES_CHANGED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

The gate that reads the cards is the submission's (UC-PRL-021, rev.): `PRL_CARDS_UNSAVED` (409, `params.employees`, at most 100 codes). Its cases are TC-PRL-091-11..14 below, tagged "(gate)": built with the submission's gate (2026-12-21).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-091-01 | A first card and its replacement | A computed `MES` `ORDINARIA` draft with two employees | Save employee 1's card with `If-Match`; save it again as another preparer | `201`; `200` | One row for the pair; the second saver is `saved_by`; the run's `version` and `ETag` unchanged; `current` true; an `audit_event` `payroll_run_card.save` each time with the actor, the employee and the stamp | api |
| TC-PRL-091-02 | The stamp is exact | The same run | Read the card; recompute the stamp from the employee's lines and entry as the use case states (an independent test helper) | Equal | The stamp is 64 lowercase hex digits; two employees' stamps differ; the same inputs give the same stamp on a second run of the helper | api |
| TC-PRL-091-03 | A recomputation or an entry makes the card stale | A saved card; then (a) an employee's absence novedad changed and the run recomputed, (b) another run: a monthly entry saved after the card | Read the run (UC-PRL-019) | `200` | (a) the card's `current` is false and the stored row is unchanged; (b) the save of the entry leaves the run stale and the card stale; saving the card again after the recomputation makes it current | api |
| TC-PRL-091-04 | Stale or missing `If-Match` | A draft run recomputed once after the preparer read it | Save with the old version; save with no header | `412` `VERSION_CONFLICT`; `428` `VERSION_REQUIRED` | No row written | api |
| TC-PRL-091-05 | The body | A draft | `{}`; `{"checked": false}`; no body | `400` `VALIDATION_FAILED` with the field `checked` | No row written | api |
| TC-PRL-091-06 | The run has left its draft | The same run submitted (`EN_REVISION`) | Save a card | `409` `PRL_RUN_STATUS_INVALID`, `params.status` | The card unchanged | api |
| TC-PRL-091-07 | No card exists for this | An `ANTICIPO` run; a `Q1` run; a `COMPLEMENTARIA`; an employee with no line in a `MES` run; an unknown employee | Save a card on each | `404` `RESOURCE_NOT_FOUND` | Nothing written | api |
| TC-PRL-091-08 | The run is stale against an entry | A computed draft, a monthly entry saved afterwards | Save a card | `409` `PRL_RUN_ENTRIES_CHANGED` with `params.employees` | No row written; after the recomputation the same call answers `201` | api |
| TC-PRL-091-09 | Tenant isolation and permission | Company B's run and employee; a session without `payroll.prepare` (holding `payroll.read`) | Save each | `404`; `403` | Nothing written | api |
| TC-PRL-091-10 | A replayed `Idempotency-Key` | A first save with a key | The same request and key; then another body with the key | The same response; `422` `IDEMPOTENCY_KEY_REUSED` | One row, one audit event | api |
| TC-PRL-091-11 | The submission refuses a run with unsaved cards (gate) | A `MES` draft of three employees, two cards saved, one never saved | Submit (UC-PRL-021) | `409` `PRL_CARDS_UNSAVED`, `params.employees` the third's code | The run stays `BORRADOR`; nothing written | api |
| TC-PRL-091-12 | The submission refuses a stale card (gate) | All three saved, then an employee's lines changed by a recomputation | Submit | `409` `PRL_CARDS_UNSAVED` naming that employee | The saved card of the other two is current | api |
| TC-PRL-091-13 | An advance and a `Q1` run need no card (gate: submits them) | A draft `ANTICIPO` with its load confirmed and its report; a `Q1` `ORDINARIA` draft | Submit each | `200` | No `payroll_run_card` row exists for either | api |
| TC-PRL-091-14 | A card saver becomes a maker (gate), a replaced saver too | A `MES` draft whose cards were saved by user X (another holder of `payroll.prepare`) and the report generated and checked by the submitter Y | Submit; X, holding `payroll.review`, reviews; later X, holding `payroll.pay`, pays a lot | `200`; `422` `APR_SEGREGATION_OF_DUTIES` (`params.role` `EDITOR`); `422` `PRL_PAYER_NOT_INDEPENDENT` | A `payroll_run_maker` row of source `CARD` for X (BR-PRL-053); an administrator who saved a card is barred the same way | api |
| TC-PRL-091-15 | The database proves the card | The owner role | Insert a card for an employee with no line in the run; for a run past `BORRADOR`; for an `ANTICIPO` run; a card whose stamp is not 64 lowercase hex digits; update a card of a run past `BORRADOR`; delete a card | Refused | `check_violation` each (`payroll_run_card_guard` and the table's checks); the row is unchanged | api |
| TC-PRL-091-16 | On screen | A draft `MES` run of two employees | Open "Fichas"; save the first card; recompute; look at the list; save it again | The first row shows "Guardada" with its saver and time; after the recomputation it shows "Desactualizada"; the second is "Pendiente"; saving makes it current | | e2e |
| TC-PRL-091-17 | A card saved by A and saved again by B: both are makers (BR-PRL-053) | A draft run; A (holding `payroll.review`) saves an employee's card, B saves it again; the submitter generates the report and submits | Submit; A reviews | `200`; `422` `APR_SEGREGATION_OF_DUTIES` (`params.role` `EDITOR`) | `payroll_run_maker` holds `CARD` rows for A and B; A holds no card now. The saver is recorded at the save, while the run is a draft, and never removed; a card saved after the submission is refused (TC-PRL-092-15) | api |
| TC-PRL-091-18 | A card replaced by a direct statement keeps both savers as makers (BR-PRL-053) | The owner role; a draft run | Insert a card for user X without the application; update its `saved_by` to user Y | Accepted | `payroll_run_maker` holds `CARD` rows for X (written by `payroll_run_card_guard` at the insert) and for Y; the card's `saved_by` is Y; no maker is removed | api |

---
