### UC-PRL-092: Generate the operator report of a draft run

**Goal:** The preparer produces, from the draft's current figures, the report they read and check before the run goes to the accountant; the submission then names it.

**Description:** T-PRL-RUN RUN-5, read-only half (designed 2026-12-20; V338:Q6, V3-C12, C-L6, V3-C11; BR-PRL-062; V338 `generateOperatorReport` ASTRA338 L35284-35302, `operatorReportData` L35273-35279, `currentOperatorReport` L35280-35283). The *operator report* ("reporte del operador") is one row of `payroll_operator_report` per **revision** of a run: `number` `<run number>-OP<revision>` (`NOM-2026-000123-OP1`; V338 L35297), the report's `stamp`, who generated it and when, and, once the run is submitted, who checked it and when. It exists for an `ORDINARIA` run and an `ANTICIPO` (the two kinds that freeze the personnel annex, BR-PRL-081); a run of another kind has none. The report holds **no copy of the figures**: it is the stamp over what the draft says now, and UC-PRL-093 rebuilds what the reviewer reads from the run itself, so there is nothing to drift.

**The stamp (exact).** The lowercase hexadecimal SHA-256 of the UTF-8 text made by joining these lines with `\n` (no trailing newline), with the escaping of UC-PRL-091 (`-` for a null, `T`/`F`, `\\` and `\|`):

```
REPORT1|<runId>|<runKind>
L|<employeeId>|<lineNo>|<concept>|<quantity>|<amount>|<branchId>|<costCentreId>|<businessLineId>|<projectId>|<adjustReason>|<salaryChanged>   every line of the run, by employee id then line_no
X|<employeeId>|<reason>    each file the personnel control's roster leaves out of the run (`ALTA_POSTERIOR`, `SUSPENSION_VIGENTE`, BR-PRL-075), by employee id
A|<annexFingerprint>       the fingerprint of the personnel annex as PersonnelAnnexBuilder.build(runId) gives it now (UC-PRL-126)
```

Only what is on main is hashed: the run's computed lines, the excluded employees and the annex's fingerprint (T-PRL-HR HR-4). **RUN-4's deduction rows, ISR entries and decisions on salary advances (UC-PRL-088..090) are the `D|`, `I|` and `S|` lines of every employee, by employee id, before `A`** (for an `ORDINARIA` run of a `Q2` or `MES` period; an advance and a `Q1` run have none). The cards' stamps are not in it: the cards are checked on their own (UC-PRL-091, E-gate). The report is **current** while its stamp equals the stamp computed now.

**Revisions.** A request by the author of the run's latest report that is **not checked yet**, with the same stamp, returns that report (`200`, no new row; V338 L35296). Any other request inserts the next revision (`201`): the figures changed, another preparer generates it, or the latest was already checked at an earlier submission (a return, UC-PRL-023, or a recall, UC-PRL-083, sends the run back to draft: V338 deletes the report then; ours keeps the rows, append-only, and the next submission needs a new revision).

**Which draft may have one.** The checks are the submission's own, so the report cannot be generated on a run the submission would refuse for them (V338 L35286-35294): the personnel control confirmed and the roster the run's (BR-PRL-076); no monthly entry changed since the computation (BR-PRL-057); for an `ANTICIPO`, its load confirmed **by the one generating** with a current seal (BR-PRL-054); for a `MES` or `Q2` run, every card saved and current (BR-PRL-062).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`), the one who will submit |
| Trigger | "Generar reporte" in "Reporte del operador" on a draft run's page |

**Preconditions:** Permission `payroll.prepare`; the run is a `BORRADOR` `ORDINARIA` run or `ANTICIPO`.

**Postconditions (Success):** A `payroll_operator_report` row (a new revision) or the existing one returned; an `audit_event` `payroll_operator_report.generate` with the actor, the run, the revision and the stamp (not written for a returned existing report). The run row is not written.

**Rules:** BR-PRL-062, BR-PRL-053, BR-PRL-030, BR-PRL-054, BR-PRL-057, BR-PRL-076

**Prototype:** V338 `generateOperatorReport` L35284-35302 (who may: the operator; the draft; the roster verified; the first fortnight's advance paid before the month's report; the cards saved; the load confirmed by the same user; the event "Reporte de nómina generado" with its reference `-OPn`); `operatorReportData` L35273-35279 (what the report holds); `currentOperatorReport` L35280-35283 (current only while the data is the same).

**Implementation Status:** Built (2026-12-20, T-PRL-RUN RUN-5 read-only half, backend): `POST /api/v1/payroll/runs/{id}/operator-reports`, `payroll_operator_report` (`V20261219062200`), package `prl.operator`; TC-PRL-092-01..08 and 13 are `OperatorReportApiTest`. The stamp holds the lines, RUN-4's rows (`D`, `I`, `S`), the roster exclusions and the annex fingerprint. The submission's gate is built (2026-12-21, after RUN-4): TC-PRL-092-09..12, 15 and 16 are `OperatorGateApiTest`. Web built 2026-12-20 (`operator-report.ts`, "Generar reporte", "Vigente"/"Desactualizado", print; TC-PRL-092-14 in `payroll.runs.spec.ts` up to the new revision `-OP2`; "Enviar" disabled until the box "He revisado el reporte del operador" is ticked against the current report the sender generated, with the reason named when it is not (`operator-hint`, `operatorBlock`), built 2026-12-21 in `run-page.ts` and `operator-rules.ts`: `submitBlock`, `submitBody`; the same TC-PRL-092-14 walks it); `e2e/support/operator.ts` (`operatorBody`, `checkOnScreen`) makes the check over the API for every spec that submits an ordinary run or an advance.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/operator-reports` with `If-Match` (the run's version) and `Idempotency-Key`, no body |
| 2 | System | Locks the period `FOR NO KEY UPDATE`, then the run; checks the status (E3), the version (E2), the kind (E4), the personnel control (E5), the entries (E6), the advance's load (E7) and the cards (E8) |
| 3 | System | Computes the stamp; reads the run's latest report; returns it when it is the caller's, unchecked and of the same stamp (A1), or inserts the next revision with its number; writes the audit event |
| 4 | System | `201` (new) or `200` (existing) with the report as UC-PRL-093 describes it |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Stale or missing version** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` (the run was recomputed since it was read); `428` |

**E3: The run has left its draft** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: The run has no operator report** (at Step 2) `RESOURCE_NOT_FOUND` (BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: an unknown run, another company's, or a run of a kind outside `ORDINARIA` and `ANTICIPO` (`COMPLEMENTARIA`, `AGUINALDO`, `BONO14`); no code is minted for a run kind (build log) |

**E5: The personnel control is not confirmed or the roster moved** (at Step 2) `PRL_PERSONNEL_NOT_CONFIRMED` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason`: the same gate the submission applies (`PayrollRunService.requireRoster`) |

**E6: A monthly entry changed after the computation** (at Step 2) `PRL_RUN_ENTRIES_CHANGED` (BR-PRL-057)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.employees` |

**E7: The advance's load is not confirmed by the generator** (at Step 2) `PRL_ADVANCE_LOAD_UNCONFIRMED` (BR-PRL-054)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: an `ANTICIPO` whose load is not confirmed, whose seal is not current, or was confirmed by another user (V338 L35295 reads `load.operator === user`) |

**E8: Cards are unsaved or stale** (at Step 2) `PRL_CARDS_UNSAVED` (BR-PRL-062)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.employees` (the codes, at most 100): an employee the run pays with no card or a stale one, in a `MES` or `Q2` `ORDINARIA` run (V338 L35291) |

#### Alternative Flows

**A1: The same report is asked again** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller's latest unchecked revision with the same stamp: `200`, no insert, no audit event, the same `number` |

**A2: The figures moved after the report** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The next revision (`-OP2`, ...) is inserted; the earlier ones stay and are *superseded*: the submission refuses them (UC-PRL-021, rev.) |

#### The submission's gate (UC-PRL-021, rev.; built last, after RUN-4 lands)

The submission of an `ORDINARIA` run or an `ANTICIPO` takes the body `{"operatorReportId": "<uuid>", "checked": true}` and, after every other check of UC-PRL-021 (E2 to E11) and before the freeze of the annex, refuses in this order:

1. Every card of a `MES` or `Q2` run saved and current (`PRL_CARDS_UNSAVED`, 409, `params.employees`).
2. The named report belongs to the run and is its **latest** revision, not yet checked, with a stamp equal to the stamp now (`PRL_OPERATOR_REPORT_STALE`, 409, `params.reason`: `SUPERSEDED`, `CHANGED` or `ALREADY_CHECKED`).
3. `checked` is `true`, a report was named, and its generator is **the one submitting** (V338 L35305 `r.by === user`): otherwise `PRL_OPERATOR_REPORT_NOT_CHECKED` (422, `params.reason`: `NO_REPORT`, `NOT_CONFIRMED` or `OTHER_AUTHOR`).

On success the submission sets the report's `checked_by` and `checked_at` once (V338 L35309), records the report's generator as a maker (source `OPERATOR_REPORT`; the card savers were recorded at each save, source `CARD`, BR-PRL-053) and writes the audit event `payroll_run.submit` with the report's number. A run of another kind is submitted with no body, as before. **The gate is built (2026-12-21, `OperatorGate`; its submission checks, RUN-4's included, come first).** The report's own `checked_by` stays after a return to the draft, so a resubmission needs a new revision (`ALREADY_CHECKED`): generating again, with the same figures, inserts it; the generator of the report the submission checks is a maker, the earlier submitters stay makers. `{checked: false}` or a body with no `checked` is `NOT_CONFIRMED`, no body at all or no report named is `NO_REPORT`.

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/operator-reports`: synchronous. **`If-Match` required** (the run's version; the call does not change it). **`Idempotency-Key` required** (it can create a revision). Permission `payroll.prepare`. No body.

Response `201` or `200`: the report of UC-PRL-093 (its `id`, `number`, `revision`, `stamp`, `current`, the run's figures). A replayed key returns the same response.

**Counts:** none. **Pagination / filters:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_PERSONNEL_NOT_CONFIRMED` (409), `PRL_RUN_ENTRIES_CHANGED` (409), `PRL_ADVANCE_LOAD_UNCONFIRMED` (409), `PRL_CARDS_UNSAVED` (409), `VERSION_CONFLICT` (412), `VALIDATION_FAILED` (400, a missing `Idempotency-Key`), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `VERSION_REQUIRED` (428). The gate's own, raised by the submission: `PRL_OPERATOR_REPORT_STALE` (409), `PRL_OPERATOR_REPORT_NOT_CHECKED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-092-01 | A first report | A computed `MES` `ORDINARIA` draft, personnel confirmed, every card saved | Generate with `If-Match` and a key | `201` | `number` `<run number>-OP1`, `revision` 1, a 64-hex `stamp`, `generatedBy`, `checkedBy` null; one audit event `payroll_operator_report.generate`; the run's `version` unchanged | api |
| TC-PRL-092-02 | The same report is returned | The report above | Generate again (new key) | `200` | The same `id` and `number`; no new row, no new audit event | api |
| TC-PRL-092-03 | The stamp is exact | The same run | Recompute the stamp with an independent helper from the lines, the roster's exclusions and the annex fingerprint | Equal | A changed line, a changed exclusion or a changed annex gives another stamp; the cards' stamps do not move it | api |
| TC-PRL-092-04 | A change makes the next revision | The report above; an employee's novedad changed and the run recomputed; the cards saved again | Generate | `201` | `-OP2`; `-OP1` stays, its `current` is false (UC-PRL-093); another preparer asking for the same figures also gets a new revision | api |
| TC-PRL-092-05 | Each refusal before the report | A `MES` draft with (a) a card unsaved, (b) the personnel control unconfirmed, (c) an entry saved after the computation, (d) an `ANTICIPO` whose load another user confirmed | Generate on each | `409` `PRL_CARDS_UNSAVED` with the code; `409` `PRL_PERSONNEL_NOT_CONFIRMED`; `409` `PRL_RUN_ENTRIES_CHANGED`; `409` `PRL_ADVANCE_LOAD_UNCONFIRMED` | No row written | api |
| TC-PRL-092-06 | The run has left its draft; a kind with no report | A submitted run; a `COMPLEMENTARIA`; an unknown id | Generate | `409` `PRL_RUN_STATUS_INVALID`; `404`; `404` | No row written | api |
| TC-PRL-092-07 | Version, key, permission, tenant | A draft; company B's run; a session with `payroll.read` only | Old `If-Match`; none; no key; a key reused with another request; the others | `412`; `428`; `400` `VALIDATION_FAILED`; `422` `IDEMPOTENCY_KEY_REUSED`; `403`; `404` | Nothing written | api |
| TC-PRL-092-08 | An advance has a report and no cards | A draft `ANTICIPO` with its load confirmed by the generator | Generate | `201` | A report; no card exists or is needed | api |
| TC-PRL-092-09 | The submission names the report (gate) | A `MES` draft, cards saved, a report | Submit with `{operatorReportId, checked: true}` as the generator | `200` | The report's `checked_by` is the submitter and `checked_at` set once; `payroll_run_maker` rows `OPERATOR_REPORT` for the generator and `CARD` for each card saver; the audit event names the report's number | api |
| TC-PRL-092-10 | The submission without the check (gate) | The same | No body; `{checked: false}`; a body with no `operatorReportId`; a report generated by another preparer | `422` `PRL_OPERATOR_REPORT_NOT_CHECKED` with `reason` `NO_REPORT`; `NOT_CONFIRMED`; `NO_REPORT`; `OTHER_AUTHOR` | The run stays `BORRADOR` | api |
| TC-PRL-092-11 | The submission with a stale report (gate) | A report; then (a) a recomputation changed a line, (b) a second revision generated, (c) the run returned after its submission and resubmitted with the old report | Submit naming the old report each time | `409` `PRL_OPERATOR_REPORT_STALE` with `reason` `CHANGED`; `SUPERSEDED`; `ALREADY_CHECKED` | Nothing written; a new generation clears each | api |
| TC-PRL-092-12 | The order of the gate (gate) | A draft with a card unsaved and a stale report | Submit | `409` `PRL_CARDS_UNSAVED` (not the report's) | The cards come first, as V338 L35929 | api |
| TC-PRL-092-13 | The database proves the report | The owner role | Insert a report for a `COMPLEMENTARIA` run; a number that is not `<run number>-OP<n>`; two with one revision; set the checked columns on a run still in draft; set them for a user who did not generate the report (the gate's `OTHER_AUTHOR`); set them twice; change a stamp; delete a report | Refused | `check_violation` each (`payroll_operator_report_guard` and the table's checks); the row is unchanged | api |
| TC-PRL-092-14 | On screen (the last step, the check at the submission, is the gate's) | A draft `MES` run with every card saved | Open "Reporte del operador"; generate; read the table; change an employee and recompute; look again; save the cards and generate again | The report shows its number and who generated it; after the recomputation it is marked "Desactualizado" and "Enviar" is disabled until a new report is generated and checked; the new number is `-OP2` | | e2e |
| TC-PRL-092-15 | A card or a report after the submission is refused | A submitted run | Save a card as another preparer; generate a report as another | `409` `PRL_RUN_STATUS_INVALID` each | Neither joins the makers |  api |
| TC-PRL-092-16 | A run returned and sent again takes a new report | A submitted run, returned by the reviewer, nothing changed | Submit naming the old report; another preparer submits; return again, change an entry and recompute; submit | `409` `ALREADY_CHECKED`; `200`; `409` `PRL_CARDS_UNSAVED`, then `PRL_OPERATOR_REPORT_STALE` until cards and report are made again | The second submitter's report is checked and its generator is a maker (`OPERATOR_REPORT` rows for both submitters) | api |

---
