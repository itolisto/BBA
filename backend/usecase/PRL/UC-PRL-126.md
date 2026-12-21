### UC-PRL-126: A run's personnel annex as submitted, to read and print

**Goal:** Anyone who reads the run sees, and prints, the personnel annex that was frozen when the run was submitted: who joined, who left, the IGSS suspensions, the declarations and the pay changes of the fortnight, with the four signature blocks.

**Description:** V338 HR-4 (BR-PRL-081; ASTRA338 L35570-35591, L35597-35598, L39139-39161; designed 2026-12-20). `GET /api/v1/payroll/runs/{id}/personnel-annex` answers **the stored row of the run's latest submission** of `payroll_run_annex`, exactly as it was frozen: never a rebuild, so the page and the print cannot drift from what the reviewer and the approver compared. A run that has none (a benefit or complementary run, a draft never submitted, or an `ORDINARIA` or `ANTICIPO` run submitted before this slice) answers `404`. The signers (preparer, reviewer, approver) are read live from the run, not frozen; the people's names come from `audit.api.ActorDirectory`, as the held cases' do.

**The annex (the whole of what is frozen).** One JSON object, `annex` of the row, with these members and nothing else:

| Member | Content |
|---|---|
| `periodId`, `periodStart`, `periodEnd`, `frequency`, `runKind` | The run's period (ISO dates), the frequency and `ORDINARIA` or `ANTICIPO` |
| `declarations` | Three objects, one per kind in the order `ALTA`, `BAJA`, `SUSPENSION`: `kind`, `answer` (`true` "Sí", `false` "No", `null` never declared), `by` (user id or `null`), `at` (instant or `null`): the control's latest answer of the kind (UC-PRL-109) |
| `records` | One object per record, sorted by (`kind` in the order above, `code`, `origin`, `movementId` or `employeeId`): `origin` (`MOVEMENT` or `FILE`), `kind`, `movementId` and `number` (`MOV-YYYY-NNNNNN`; `null` for a `FILE` record), `employeeId`, `code` (`EM-NNNNNN`), `givenNames`, `surnames` (the file's, `null` when it has none), `name` (the employee partner's name, shown when the file has no given names or surnames), `from`, `to` (a suspension's last day; `null` otherwise), `position`, `salary` (monthly cents in force on the period's end, `null` when none), `extraBonus` (cents of the `BONO_EXTRA` concept in force on the period's end, 0 when none), `overtimeAllowed`, `productivityAllowed`, `adjustment` (a suspension's backed adjustment in cents; `null` otherwise), `recordedBy` (the movement's recorder; `null` for a `FILE` record), `revision` (the movement's; `null` for a `FILE` record), `outOfPay` (`true` when the roster leaves the file out), `outReason` (`ALTA_POSTERIOR`, `SUSPENSION_VIGENTE`, or `null`) |
| `payChanges` | One object per pay change, sorted by id: `id`, `employeeId`, `code`, `givenNames`, `surnames`, `kind`, `before` (the stored `previous_amount`, cents; `null` when none), `after` (the amount, cents), `optIn` (`COTIZACION_INCENTIVO` only), `from` (the date applied), `proposedBy`, `approvedBy`, `reason` (the change's `support` text) |

**Which records.** (1) Every movement of the control of the run's period and frequency in `REGISTRADA` or `AUTORIZADA` (`origin` `MOVEMENT`; the same list as UC-PRL-109), whatever its kind. (2) **A file "En expediente"** (`origin` `FILE`; V338 L35633 `status:'En expediente'`): a labour file of the run's frequency that is `ACTIVO` or `BAJA` (never `ALTA_REGISTRADA`, whose own `REGISTRADA` Alta is already a `MOVEMENT` record, nor `ALTA_RETIRADA`) and whose **hire date** falls in the control's window (`PersonnelControlPeriod.windowStart(frequency)` to the period's end) with **no `REGISTRADA` or `AUTORIZADA` Alta movement of that file** (a file from the initial load: `kind` `ALTA`, `from` the hire date), or whose **termination date** falls in the window with **no `REGISTRADA` or `AUTORIZADA` Baja movement of that file** (a Baja that predates HR-1: `kind` `BAJA`, `from` the termination date). A suspension is never a `FILE` record. A `FILE` record has no number, no recorder and no revision, so it adds no maker.

**Which pay changes.** Every pay change `APROBADO`, of a kind other than `PRESTAMO`, whose date applied (`effective_from`) falls from the run period's start to its end, on a file of the run's frequency. (V338 reads the whole cut; a loan is not a compensation change, V338 `compensationKeys` L35407.)

**The fingerprint (exact).** `fingerprint` is the lowercase hexadecimal SHA-256 of the UTF-8 text made by joining these lines with `\n` (no trailing newline), a pure function of the `annex` object alone (so it can be recomputed from the stored row, TC-PRL-126-03). In a line a value is its plain text; a `null` or absent value is `-`; a boolean `true` is `T` and `false` `F`; an answer is `Y`, `N` or `-`; and in a text value `\` is written `\\` and `|` `\|`. **No line carries a movement's or a file's status, nor any time, nor the declaration's `at`, nor a user's name** (so authorising a movement, a decision's timestamp or a rename of a user never changes it):

```
ANNEX1|<periodId>|<frequency>|<runKind>
D|<kind>|<answer>|<by>                      three lines, ALTA, BAJA, SUSPENSION
R|<origin>|<kind>|<movementId>|<number>|<employeeId>|<code>|<givenNames>|<surnames>|<name>|<from>|<to>|<position>|<salary>|<extraBonus>|<overtimeAllowed>|<productivityAllowed>|<adjustment>|<recordedBy>|<revision>|<outOfPay as X or I>|<outReason>
C|<id>|<employeeId>|<code>|<kind>|<before>|<after>|<optIn>|<from>|<proposedBy>|<approvedBy>|<reason>
```

The `R` lines follow `records` and the `C` lines `payChanges`, in the sorted order above. `outOfPay` is `X` when true and `I` when false. The dates are ISO.

**The people in it.** The annex holds personal data and pay: names, positions, salaries, a bonus, the recorders. It holds no bank account, no CUI or IGSS number and no suspension proof. It is tenant data (row-level security, `tenant_id`) and part of the company export: the owner of the migration claims `payroll_run_annex` in `PayrollExportPart` (`db/CLAUDE.md`, "Every table with `tenant_id` is claimed").

**The makers.** The annex adds **no maker** (BR-PRL-081, BR-PRL-053). `PersonnelControl.makers` stays as built: the recorders of the movements that take effect, the control's latest declarants and its confirmer; `PayrollLotService.recordMakers` already adds, from the pay changes, **the proposers** of every `APROBADO` change taking effect in the run's period for an employee of the run (source `PAY_CHANGE`; it does not read the approvers). The `approvedBy` shown in the annex is the decider of a pay change (a holder of `payroll_change.approve`), who may also be the run's reviewer or approver: **the annex never makes a decider a maker**, and nothing reads `approvedBy` for any bar (TC-PRL-126-14). A `FILE` record carries no recorder. The annex's pay changes are chosen by the run's frequency, not by the run's lines as `recordMakers` does; a proposer of a change for a file the run does not pay is shown in the annex and is no maker (recorded as a provisional choice in the build log).

**The seam.** `prl.hr.PersonnelAnnexes` (`freeze`, `requireUnchanged`; declared by PRL-0 with the no-op `NoPersonnelAnnexes`) is implemented by `PersonnelAnnexService` and `NoPersonnelAnnexes` is removed. Both keep the signatures PRL-0 declared (`freeze(runId)`, RECONCILE contract 1): `freeze` reads the submitter from the run's `submitted_by`, which the submission's status update has already set in the same transaction. A builder `PersonnelAnnexBuilder.build(runId)` reads the run, the period, `PersonnelControlReader.snapshot` (declarations, movements, roster), the files, the salaries and concepts, and the pay changes, and answers the annex object and its fingerprint; `freeze` and `requireUnchanged` both use it. Neither takes a lock of its own: they run inside the run's transaction, after `lockRun` (the period `FOR NO KEY UPDATE`, then the run), so no movement or declaration is recorded meanwhile (those take the period `FOR SHARE`). The run's services keep the order: `lockRun`, status and version, `requireStamp`, **`requireRoster` (BR-PRL-076) and then `requireUnchanged`**, then the rest. Each of the three calls in `PayrollRunService` is **one line**: `annexes.freeze(id)` in `submit` (immediately after the status update to `EN_REVISION`, so `submitted_by` is set; a refused submission still writes nothing, the transaction rolls back), `annexes.requireUnchanged(id)` in `review` and in `approve` (RUN-3 edits the same paths). A decision service (UC-PRL-053, 117, 058) does not take the run's lock, so a change committed between the check and the end of the same transaction is not seen until the next step: the accepted window of `requireRoster` too.

| Field | Value |
|---|---|
| Primary Actor | Anyone who reads payroll (`payroll.read`): human resources, the accountant, Gerencia, the auditor |
| Trigger | The annex on the run's page ("Anexo de personal") and its print |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing is written.

**Entities:** `payroll_run_annex` (new; owner `payroll`; the migration slug `prl_run_annex`, its stamp left to the migration builder: RUN-3 holds `061500` and T-TRE `061700`, so `061800`), read. `run_id`, `submission` (1, 2, ... per run), `folio` (the run's number and `-R` and the submission, V338 L35597-35598), `annex` jsonb, `fingerprint` (64 lowercase hex), `created_by` (the submitter, the run's `submitted_by`), `created_at`; unique `(tenant_id, run_id, submission)` (it serves "the latest": `ORDER BY submission DESC LIMIT 1`); foreign key to the run; row-level security forced; grants `SELECT` and `INSERT` only; update, delete and truncate refused by triggers (append-only); a guard that the run is `ORDINARIA` or `ANTICIPO` and that `submission` is one more than the run's highest. No standard `updated_*`, `version`: an append-only record with its own who and when, as `payroll_hr_declaration`. An annex is never rewritten: a resubmission writes a new row.

**Rules:** BR-PRL-081, BR-PRL-053, BR-PRL-076

**Prototype:** V338 `staffAnnex` (ASTRA338 L35570-35591), the folio (L35597-35598), `annexView` and its print (L39139-39161); the signature blocks "Preparó", "Revisó · Contabilidad", "Autorizó · Gerencia" and "Junta Directiva".

**Implementation Status:** Backend built 2026-12-20 (V338 HR-4 stage 1): `V20261219061800__prl_run_annex` (the table, its guard, append-only triggers, RLS, `INSERT`/`SELECT` grants; claimed in `PayrollExportPart`), `prl.hr.PersonnelAnnexBuilder`, `PersonnelAnnexLines` (the fingerprint's lines), `PersonnelAnnexStore`, `PersonnelAnnexService` (the seam; `NoPersonnelAnnexes` removed) and `PersonnelAnnexController`; TC-PRL-126-01..16 (`PersonnelAnnexApiTest`, TC-PRL-126-13 in `PayrollRunApiTest`, TC-PRL-126-19 in `PayrollAdvanceApiTest`). Web built 2026-12-20 (V338 HR-4 stage 3): `bba-personnel-annex` (`web/projects/areas/payroll/src/runs/personnel-annex.ts`) is the run page's section "Anexo de personal" for an `ORDINARIA` or `ANTICIPO` run past `BORRADOR` (holders of `payroll.read`), with "Imprimir anexo" (the rest of the page is `no-print`); the run page keeps a `PRL_ANNEX_CHANGED` refusal of the review or the approval as a notice with "Devolver a preparación"; the audit labels `payroll_run.annex_freeze` and `payroll_run_annex`; TC-PRL-126-17 and 126-18 in `web/e2e/payroll.decisions.spec.ts`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs/{id}/personnel-annex` |
| 2 | System | Checks `payroll.read`; reads the run (another company's run is `404`); reads the highest-`submission` row of `payroll_run_annex` of the run |
| 3 | System | Reads the run's preparer, reviewer and approver and the names of every user the annex and the run name (`ActorDirectory`) |
| 4 | System | `200` with the stored row, the run's status and the names |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: No such run, or the run has no annex** (at Step 2) `RESOURCE_NOT_FOUND` (BR-PRL-081)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: the id is not the company's run (another company's included), or the run has no row (a benefit or complementary run, a run never submitted, a run submitted before this slice). Nothing is rebuilt to answer it |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}/personnel-annex`: synchronous, no body, no `Idempotency-Key`, no list mode (one row). `ETag` is the submission number. No filter; to read an older submission the web has none (the row is replaced in the page by the new submission's after a return).

**Sample response (synthetic):**

```json
{
  "runId": "0192e5a0-0000-7000-8000-000000000001", "runNumber": "PL-2026-000012", "runStatus": "EN_REVISION",
  "submission": 2, "folio": "PL-2026-000012-R2", "fingerprint": "9f2c...64 hex", "frozenBy": "0192e5a0-0000-7000-8000-0000000000a1", "frozenAt": "2026-12-16T15:04:05Z",
  "annex": {
    "periodId": "0192e5a0-0000-7000-8000-000000000002", "periodStart": "2026-12-16", "periodEnd": "2026-12-31", "frequency": "QUINCENAL", "runKind": "ORDINARIA",
    "declarations": [
      { "kind": "ALTA", "answer": true, "by": "0192e5a0-0000-7000-8000-0000000000a2", "at": "2026-12-15T14:00:00Z" },
      { "kind": "BAJA", "answer": false, "by": "0192e5a0-0000-7000-8000-0000000000a2", "at": "2026-12-15T14:01:00Z" },
      { "kind": "SUSPENSION", "answer": false, "by": "0192e5a0-0000-7000-8000-0000000000a2", "at": "2026-12-15T14:02:00Z" }
    ],
    "records": [
      { "origin": "MOVEMENT", "kind": "ALTA", "movementId": "0192e5a0-0000-7000-8000-0000000000b1", "number": "MOV-2026-000007", "employeeId": "0192e5a0-0000-7000-8000-0000000000c1",
        "code": "EM-D01", "givenNames": "Persona", "surnames": "Sintetica Uno", "name": "Persona Sintetica Uno", "from": "2026-12-16", "to": null,
        "position": "Auxiliar administrativo", "salary": 400000, "extraBonus": 25000, "overtimeAllowed": false, "productivityAllowed": false,
        "adjustment": null, "recordedBy": "0192e5a0-0000-7000-8000-0000000000a2", "revision": 1, "outOfPay": false, "outReason": null }
    ],
    "payChanges": []
  },
  "signers": { "preparedBy": "0192e5a0-0000-7000-8000-0000000000a1", "reviewedBy": null, "approvedBy": null },
  "actors": { "0192e5a0-0000-7000-8000-0000000000a1": "Preparador Sintetico", "0192e5a0-0000-7000-8000-0000000000a2": "RRHH Sintetico" }
}
```

`signers` are the run's own columns now (`null` until reviewed or approved); `actors` maps every user id in the response to the name the directory knows (`null` when it has none). The web prints the four blocks "Preparó" (`preparedBy`), "Revisó · Contabilidad" (`reviewedBy`), "Autorizó · Gerencia" (`approvedBy`) and "Junta Directiva" (empty), on a letter page in portrait, beside the net authorised or presented (the run's net) and the folio.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404). The error `PRL_ANNEX_CHANGED` (409) is raised by the run's steps (UC-PRL-048, UC-PRL-022), never by this read; its registry row and Spanish message are written with this slice (`backend/ERROR_CODES.md`, `web/projects/core/i18n/es.json`); the code builder adds `PRL_ANNEX_CHANGED` to `PrlCodes.kt` (409, `params.reason` and `params.employees`).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-126-01 | The annex is frozen at the submission and read back | A prepared `ORDINARIA` run on a confirmed control with an Alta, a Baja and a suspension registered, the three declared "Sí"; a pay change of a salary approved with a date in the period | Submit; read the annex | `200` | One row `payroll_run_annex` with `submission` 1 and `folio` ending `-R1`, `created_by` the submitter; the records hold the three movements (`origin` `MOVEMENT`, with `number`, `recordedBy`, `revision`) and the pay change (`before` the stored `previous_amount`, `after`, `approvedBy`); the three declarations with `by` and `at`; `fingerprint` is 64 lowercase hex; an `audit_event` `payroll_run.annex_freeze` | api |
| TC-PRL-126-02 | The read is the stored row, never a rebuild | The run above, submitted; then a file's position changed by the owner | Read the annex | `200` | The stored annex and fingerprint are unchanged and the new position does not appear | api |
| TC-PRL-126-03 | The fingerprint is a pure function of the stored annex, with no status and no time | The run above | Recompute the fingerprint from the stored `annex` with `ControlFingerprints`'s helper over the lines of this use case; then approve the run and rebuild the annex with `PersonnelAnnexBuilder` (the movements are now `AUTORIZADA`) | Equal, equal | The recomputed value equals the stored `fingerprint`; after the approval the rebuilt fingerprint still equals the frozen one (status not in it); changing only a declaration's `at` leaves it equal; changing the position, a date, the salary, a recorder or a revision changes it | api |
| TC-PRL-126-04 | A file "En expediente" is a record | A file of the frequency hired in the window with no Alta movement (the initial load); a file whose termination date is in the window with no Baja movement (written by the owner); a file `ALTA_REGISTRADA` with its registered Alta | Submit; read | `200` | Two `FILE` records (`ALTA`, `BAJA`) with `number`, `recordedBy` and `revision` null; the registered Alta appears once, as a `MOVEMENT` record, never also as `FILE`; the `ALTA_RETIRADA` file and a file hired outside the window do not appear | api |
| TC-PRL-126-05 | A suspension in force on the cut-off is paid to the day before it; one with no day left is out of the pay (V338:Q7-SUSP) | A `SALARIO_FIJO` file and a guard (`TURNOS`) with a suspension from inside the period; a file whose suspension began before the period | Submit; read | `200` | The first two have `outOfPay` false (and the fixed file's suspension record `adjustment` is its backed amount); the third has `outOfPay` true and `outReason` `SUSPENSION_VIGENTE` | api |
| TC-PRL-126-06 | A pay change is in the annex only when approved, dated in the period, not a loan | A `PENDIENTE` change, a `RECHAZADO` one, an approved `PRESTAMO`, an approved commission dated in the period, an approved salary dated in the next fortnight | Submit (the pending change is decided first: UC-PRL-021 E5); read | `200` | `payChanges` holds the commission only (with `kind` `COMISION`) | api |
| TC-PRL-126-07 | Each submission freezes its own annex | A run submitted, returned (UC-PRL-023) by the reviewer, a registered movement changed meanwhile (the control confirmed again, the run recomputed), submitted again | Read after each submission | `200`, `200` | Two rows, `submission` 1 and 2, `folio` `-R1` and `-R2`; the read answers submission 2; submission 1 is untouched; a recall of an advance (UC-PRL-083) and its resubmission add a row the same way | api |
| TC-PRL-126-08 | A benefit or complementary run gets none and is never checked | A prepared `AGUINALDO` run, a `COMPLEMENTARIA` run | Submit each; review; read the annex | `200`, `200`, `404` | No row in `payroll_run_annex`; the review of each passes with no `PRL_ANNEX_CHANGED`; the annex read answers `RESOURCE_NOT_FOUND` | api |
| TC-PRL-126-09 | A draft never submitted, another company's run, no permission | A prepared draft; a run of company B; a user with no `payroll.read` | Read each | `404`, `404`, `403` | `RESOURCE_NOT_FOUND` for the draft and for company B's run (tenant isolation); `AUTH_FORBIDDEN` with `params.permission` `payroll.read` | api |
| TC-PRL-126-10 | The review is refused when the annex changed, and the way out is a return and a resubmission | A submitted run; a file change `IDENTIDAD` of an employee in the annex (the given names) authorised after the submission (the API does not run-lock the identity, BR-PRL-077) | Review; return (UC-PRL-023); confirm the control again if asked, recompute, submit, review | `409`, `200`, `200` | `PRL_ANNEX_CHANGED` with `params.reason` `CHANGED` and `params.employees` the changed employee's code; the run stays `EN_REVISION`, nothing written; after the resubmission a new annex (`submission` 2) holds the new names and the review passes | api |
| TC-PRL-126-11 | The approval is refused the same way, before anything is authorised | A submitted and reviewed run with a registered Alta; an approved `COMISION` change dated in the period written by the owner after the review (a kind the roster's fingerprint does not carry, so the gate of BR-PRL-076 passes and the annex is what refuses) | Approve | `409` | `PRL_ANNEX_CHANGED` `CHANGED`; the run stays `VALIDADA`; the Alta stays `REGISTRADA` (the check is before `PersonnelMovements.authoriseWithRun`), no lot, no round step taken | api |
| TC-PRL-126-12 | A run past its draft with no annex is refused, and a return and a resubmission clear it | A run submitted before this slice (the test erases its annex row as the table owner, the append-only trigger disabled for that one statement and restored); the same again after the review | Review (then approve); return; submit; review; approve | `409` `PRL_ANNEX_CHANGED` `params.reason` `NO_ANNEX` each time; `200`s | The return (UC-PRL-023) never reads the annex; the resubmission freezes `submission` 1 of the run: the steps then pass. Follows TC-PRL-022-69 | api |
| TC-PRL-126-13 | The held cases act only after the approval: a `RETIRAR_ALTA` is never compared | A run submitted and reviewed with an Alta; a case marked on its employee while `VALIDADA` (UC-PRL-075); the run approved; the case answered `RETIRAR_ALTA` and released (UC-PRL-077, 078) | Approve; answer; release; read the annex | `200`, `200`, `200`, `200` | The approval passes (marking a case moves no movement); `answer` and `release` need `APROBADA`, and the release withdraws the Alta (`RETIRADA`, the file `ALTA_RETIRADA`) and calls no annex check; the annex read still returns the frozen row with the Alta record and the same fingerprint; no row is added. A `RETIRAR_ALTA` cannot happen between the submission and the approval | api |
| TC-PRL-126-14 | The decider of a pay change is no maker, and the reviewer who decided it is not barred by the annex | A pay change approved by user D (holder of `payroll_change.approve` and `payroll.review`) with a date in the period, before the submission; user P proposed it; the run submitted by another preparer | Submit; D reviews | `200` | `payroll_run_maker` holds P (`PAY_CHANGE`) and not D; D's review passes (no `APR_SEGREGATION_OF_DUTIES`, no `PRL_ANNEX_CHANGED`); the annex shows P as `proposedBy` and D as `approvedBy`; P is barred from the review (TC-PRL-021-08) | api |
| TC-PRL-126-15 | Names, positions and salaries are tenant data, no bank account is in it | A run submitted in company A with a transfer employee holding verified bank details | Read the annex in A; in B | `200`, `404` | No member of the annex holds an account number, a bank, a CUI, an IGSS number or a proof; B cannot read A's run; the `ExportPart` coverage test counts `payroll_run_annex` | api |
| TC-PRL-126-16 | The database proves the table | The owner role updates or deletes an annex row, truncates the table, inserts submission 3 with no 2, inserts a row for a `COMPLEMENTARIA` run, inserts a fingerprint of 63 characters | Write each | Refused with the guard's or the constraint's own text | Append-only and the `submission` and kind guards; `payroll_run_annex_fingerprint_ck` | api |
| TC-PRL-126-17 | The annex on the run's page and its print | A prepared run; a registered Alta and a registered Baja; human resources submit it | Open the run, "Anexo de personal"; "Imprimir anexo" | The page | The folio `...-R1`, the three declarations with their author, the Alta and the Baja with their detail and recorder, "Sin cambios" in the pay changes; the four signature blocks (the reviewer's and the approver's empty until each acts); the print is a letter page in portrait with `window.print` and the blocks "Preparó", "Revisó · Contabilidad", "Autorizó · Gerencia", "Junta Directiva" | e2e |
| TC-PRL-126-18 | The refusal on screen | A submitted run; its annex changed after the submission (a file change of the identity authorised in the board) | The accountant presses "Revisar" | The page | The notice says the annex changed and names the employee; the run stays "En revisión"; the notice offers "Devolver a preparación" (UC-PRL-023) | e2e |
| TC-PRL-126-19 | An advance (`ANTICIPO`) has its annex too: frozen, compared at the review, a recall and a resubmission freeze a new one | An advance submitted by its preparer, a file of which was hired inside the period (an Alta "En expediente" record); that file's names changed afterwards (a file change authorised), which moves the annex and not the roster | The review; then the preparer's recall (UC-PRL-083), the submission again and the review again | `409`, `200`, `200`, `200` | The annex row 1 reads `runKind` `ANTICIPO`; the review answers `PRL_ANNEX_CHANGED` with `params.reason` `CHANGED` and `params.employees` that file's code, the run stays `EN_REVISION`; after the recall and the second submission there are two rows (`-R1`, `-R2`), the read answers submission 2 with the new name, and the review passes | api |

---
