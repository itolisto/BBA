### UC-PRL-093: See an operator report (what the reviewer reads)

**Goal:** The preparer, the accountant, Gerencia and the auditor read the report the operator checked: who generated it, who checked it, the run's totals, each employee with the state of their card, who the run leaves out, and whether the entry nets on every dimension.

**Description:** T-PRL-RUN RUN-5, read-only half (designed 2026-12-20; V338:Q6, V3-C12, C-L6, V3-C11; BR-PRL-062; V338 `operatorReportData` ASTRA338 L35273-35279). A `payroll` read of one report by its id. The row holds only the stamp (UC-PRL-092): the answer is **rebuilt from the run itself** (its lines, its recipients, its cards and, for the exclusions, the personnel control or the frozen annex), so it shows what the run says now, and `current` says whether that is still what the report's stamp covers.

**What the answer holds.**

- The report: `id`, `runId`, `runNumber`, `number`, `revision`, `stamp`, `generatedBy` (id, name) and `generatedAt`, `checkedBy` and `checkedAt` (null until the run is submitted), and **`current`**: for a run still `BORRADOR`, `true` when the stamp equals the stamp computed now; **`null` once the run has left the draft** (its lines are frozen and the annex is compared by the review, UC-PRL-048, so there is nothing left to compare).
- The run's header: `kind`, `status`, the period (`periodId`, `periodStart`, `periodEnd`, `frequency`) and, in integer cents, `gross`, `deductions`, `net`, `employerCost`, `provisions`, with `employeeCount`.
- `employees`, by code: `employeeId`, `code`, `name`, `gross`, `deductions`, `net` (cents) and `card`: `null` when the run has no cards (an `ANTICIPO`, a `Q1` run), else `{savedBy, savedByName, savedAt, current}` or `null` for an employee with no card yet.
- `excluded`, by code: `employeeId`, `code`, `name`, `reason` (`ALTA_POSTERIOR`, `SUSPENSION_VIGENTE`, BR-PRL-075). While the run is a draft they are the roster's exclusions now; once it has left the draft they are the records of the frozen annex flagged `outOfPay` (UC-PRL-126), the same list the reviewer compares, and `excludedSource` says which (`ROSTER` or `ANNEX`; taken provisionally, build log).
- `annexFingerprint`: the fingerprint of the annex: the one frozen at the run's latest submission once the run has left the draft, the one built now while it is a draft (UC-PRL-126's builder).
- **`dimensionBalance`** and `dimensionBalanced` (V3-C11, a **readout, never a refusal**): the same rows UC-PRL-019 shows (below).

**The four-dimension readout (V3-C11).** For the NOM and the PROV the run would post, the net of every branch × cost centre × business line × project tuple is shown, and a tuple that does not net is flagged. A row: `document` (`NOM` or `PROV`, decided by the line's role **and side**, BR-PRL-031: `PROV` is the debit side of `PAYROLL_AGUINALDO`, `PAYROLL_BONO14`, `PAYROLL_SEVERANCE` and `PAYROLL_VACATION` (the provisions' expense) and the credit side of `PROVISION_AGUINALDO`, `PROVISION_BONO14`, `PROVISION_SEVERANCE` and `PROVISION_VACATION`; every other line is `NOM`, including a debit to a `PROVISION_*` role, which is a vacation taken or an aguinaldo or Bono 14 paid), `branchId`, `costCenterId`, `businessLineId`, `projectId` (null for a line with none), `debit`, `credit`, `net` (`debit` less `credit`) and `balanced` (`net` is 0). `dimensionBalanced` is true when every row is. The rows are sorted by `document` (NOM first), branch, cost centre, business line, project (nulls last). The field names are those of `entryPreview` (`costCenterId`). The readout is built for the runs that post a NOM and a PROV (`ORDINARIA`, `COMPLEMENTARIA`); an `ANTICIPO` or a benefit run answers `[]` and `true`. **BR-PRL-041 is unchanged and not enforced here**: the refusal stays per business line × cost centre pair, and the proportional split of a guard's lines by project (V3-C11's second half) is RUN-5 stage 3, built with posting. **Until it is, a tuple that carries a project does not net**: `PayrollRunEntry.build` keys a debit by the line's project and a credit with none, so a guard whose salary is split by project shows a debit-only tuple and a credit-heavy tuple with no project (`balanced` false) while its pair still nets. That is the readout doing its job, not a defect to hide.

| Field | Value |
|---|---|
| Primary Actor | Human resources, the accountant, Gerencia, the auditor (`payroll.read`) |
| Trigger | The report on the run's page; the reviewer opening it before "Revisar" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-062, BR-PRL-031, BR-PRL-075

**Prototype:** V338 `operatorReportData` L35273-35279 (rows, annex, excluded, changes, cards by employee with user and time, the cut's answers, roster, bank); the report on screen L37720, L38184.

**Implementation Status:** Built (2026-12-20, T-PRL-RUN RUN-5 read-only half, backend): `GET /api/v1/payroll/operator-reports/{id}`; TC-PRL-093-01..03, 06 and 07 are `OperatorReportApiTest`. `dimensionBalance` and `dimensionBalanced` are built (2026-12-20): the run's own rows, `PayrollRunService.dimensionReadout`; TC-PRL-093-04 is covered by its administrators' half (the guard's half is TC-PRL-019-31 on the same rows), TC-PRL-093-06 asserts the advance's `[]` and `true`. TC-PRL-093-05 (gate) and the web (TC-PRL-093-08) are not built. Web built 2026-12-20: the report is a section of the run's page (`operator-report.ts`: number, generator, checker, totals, employees with their card, exclusions, fingerprint, and the report's own `dimensionBalance` in `bba-dimension-readout`); TC-PRL-093-08 in `payroll.runs.spec.ts` (the checker's name waits for the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/operator-reports/{id}` |
| 2 | System | Reads the report of the company, the run, its lines, recipients and cards; computes the stamp now for a draft run; builds the exclusions and the dimension rows |
| 3 | System | `200` with the report |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`, another company's report included |

#### API Endpoint

`GET /api/v1/payroll/operator-reports/{id}`: synchronous, not a list (**pagination** none, **filters** none; the employees are all returned, sorted by code then id). **`If-Match` and `Idempotency-Key` not used.** No `ETag` (the report is read-only here; its two checked columns are written once by the submission).

Response `200` (the shape UC-PRL-092 returns too; amounts in cents):

```json
{
  "id": "…", "runId": "…", "runNumber": "NOM-2026-000123", "number": "NOM-2026-000123-OP1", "revision": 1,
  "stamp": "7c1e…(64 hex)", "current": true,
  "generatedBy": {"id": "…", "name": "…"}, "generatedAt": "2026-12-20T15:10:00Z",
  "checkedBy": null, "checkedAt": null,
  "run": {"kind": "ORDINARIA", "status": "BORRADOR", "periodId": "…", "periodStart": "2026-12-01", "periodEnd": "2026-12-31",
          "frequency": "MENSUAL", "employeeCount": 2, "gross": 1000000, "deductions": 120000, "net": 880000,
          "employerCost": 130000, "provisions": 90000},
  "employees": [{"employeeId": "…", "code": "EM-D01", "name": "…", "gross": 500000, "deductions": 60000, "net": 440000,
                 "card": {"savedBy": "…", "savedByName": "…", "savedAt": "2026-12-20T15:05:00Z", "current": true}}],
  "excluded": [{"employeeId": "…", "code": "EM-D03", "name": "…", "reason": "ALTA_POSTERIOR"}], "excludedSource": "ROSTER",
  "annexFingerprint": "…",
  "dimensionBalance": [{"document": "NOM", "branchId": "…", "costCenterId": "…", "businessLineId": "…", "projectId": null,
                        "debit": 1130000, "credit": 1130000, "net": 0, "balanced": true}],
  "dimensionBalanced": true
}
```

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-093-01 | The report of a draft | A `MES` draft of two employees, one card saved, one file excluded (`ALTA_POSTERIOR`); a report | `GET` | `200` | The header's totals equal the run's; the employees by code with their nets; the first card `current`, the second `null`; the exclusion with its reason and `excludedSource` `ROSTER`; `current` true | api |
| TC-PRL-093-02 | `current` follows the figures | The report above; then an employee's novedad changed and the run recomputed | `GET` | `200` | `current` false; a new revision is `current` true; the card of the changed employee is not `current` | api |
| TC-PRL-093-03 | After the submission (gate: needs the submission's check, built after RUN-4) | The run submitted with the report | `GET` | `200` | `checkedBy` the submitter, `checkedAt` set; `current` null; `excludedSource` `ANNEX`; `annexFingerprint` equals UC-PRL-126's | api |
| TC-PRL-093-04 | The dimensions net per pair, and the readout flags a tuple that does not (V3-C11) | A run of administrators on one pair (no project) and a guard whose salary is split by two projects | `GET` | `200` | Every administrator tuple `balanced` true; the guard's project tuples show the debit by project and the credit with `projectId` null, `balanced` false, `dimensionBalanced` false, while the sum of the nets of each business line × cost centre pair is 0 (BR-PRL-041 intact); NOM rows come before PROV rows; no request is refused | api |
| TC-PRL-093-05 | The readout is not a refusal (gate: submits the run) | The run above | Submit it (once the gate is built) | `200` | The submission is not refused for an unbalanced tuple | api |
| TC-PRL-093-06 | An `ANTICIPO` | A draft advance and its report | `GET` | `200` | `card` null on each employee; `dimensionBalance` `[]` and `dimensionBalanced` true | api |
| TC-PRL-093-07 | Another company, no permission, unknown id | Company B's report; a session with `payroll.prepare` only; an unknown id | `GET` each | `404`; `403` with `params.permission`; `404` | | api |
| TC-PRL-093-08 | On screen (the checker's name needs the gate) | The accountant opens a submitted run | Open "Reporte del operador" | The number, the generator and the checker with their times; the table of employees with the card's state; the exclusions; the dimension block with a flagged tuple marked and a note that it does not block the run | | e2e |

---
