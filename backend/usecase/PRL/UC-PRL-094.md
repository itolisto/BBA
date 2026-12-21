### UC-PRL-094: Management payment-control report: authorised, batched, posted and the difference, per employee

**Goal:** Gerencia, the accountant and the auditor see, for one run, what each employee was authorised to be paid, what is in the payment lots, what the books hold as paid, and what is still unreconciled, with the lots, their references and the held cases.

**Description:** T-PRL-RUN RUN-5, read-only half (designed 2026-12-20; V338:Q6, C-L5; BR-PRL-063; V338 `managementReport` ASTRA338 L39183-39215, access `mayReadPaymentControl` L39133). A read for one run (`runId`). Per employee, in integer cents:

- **`authorised`**: the net the run was authorised for, taken from the recipients' snapshot of the submission (`payroll_run_recipient.net`, BR-PRL-051), zero for a run never submitted (V338 L39193: the authorised rows are those of the submission). **A held case released with a changed net** (BR-PRL-052) moves what is owed: the employee's `authorised` stays the submission's snapshot, their `batched` is the released case's `finalNet`, and the difference is explained by the case, which is listed with its `outcome` and `finalNet` (not `DIFFERENCE`: the comparison skips an employee with a released or open case, and compares `batched` with `posted` for them);
- **`batched`**: the net of the employee's lines in the run's lots that are not void (`payroll_lot_line.net`, from `POR_PAGAR` and `PAGADO` lots, a released case's line included), or `null` when the run has no lot (V338 L39199 shows "—");
- **`posted`**: the net the books hold as paid: the earnings less the deductions (the run's own sign, BR-PRL-026) of the employee's rows of `payroll_posted_line` (BR-PRL-031: the lines of the `PAGADO` lots, and of a legacy or zero-net run), 0 when nothing is posted, with the same net **per lot** in `lots`;
- **`difference`**: `authorised - posted` (V338 L39200 `net - paid`).

The answer also lists the run's **lots** (`number`, `sequence`, `status`, `amount`, the bank account's name, the payment's `transferReference` and date and the numbers of the NOM and PROV entries once paid) and its **held cases** (`id`, employee, `stage`, `outcome`, `finalNet`), the people who acted (preparer, reviewer, approver and the lots' payers with their times: V338 L39206) and a **`state`**, which mirrors V338's status line (L39202):

| `state` | When |
|---|---|
| `PENDING_AUTHORISATION` | The run has not been approved (`BORRADOR`, `EN_REVISION`, `VALIDADA`): `authorised` is the submission's snapshot if one exists (an `EN_REVISION` or `VALIDADA` run has it; a draft has none and every `authorised` is 0), so the report may be read as the run goes through review |
| `NO_DISBURSEMENT` | Approved, the authorised total is 0 |
| `PENDING_LOT` | Approved with a total above 0 and no lot (a lot is made at the approval: a defect state, shown so it is seen) |
| `PENDING_PAYMENT` | Lots exist and none is paid |
| `PARTIAL_PAYMENT` | A lot is paid and another is unpaid, or a held case is open, or an authorised employee has no paid line yet |
| `PAID` | Every authorised net is posted and no case is open |
| `DIFFERENCE` | An employee's `batched` differs from their `authorised`, or, with a paid lot, an employee's `posted` differs from the net of their paid lot line (V338 L39199-39201 `mismatch`) |
| `VOIDED` | The run is `ANULADA` (not in V338; the authorised column is kept, `posted` is 0) |

`DIFFERENCE` wins over the others, as V338's status does. A held employee's `authorised` differs from `batched` until the case is released, and from `posted` afterwards when the released net changed: the held case is listed so the difference is explained, and the comparison of `authorised` skips an employee with an open or a released held case (their `batched` is compared with their `posted` instead); a run with an open case shows `PARTIAL_PAYMENT` or `PENDING_PAYMENT`, not `DIFFERENCE` (taken provisionally, build log).

**Access.** Read with the permission `payroll.payment_control`, which the seeded profiles `ADMIN`, `FIN_GER`, `CONTADOR` and `AUDITOR` hold (V338 L39133) and which is checked **by the code, never by the profile's name** (BR-APR-005). It is **not** implied by `payroll.read` and does not imply it: the report names every employee with their net, so a custom profile is given it deliberately. The report is the "Control de pagos de Gerencia" under "Reportes e impresión" (`payroll-reports`, T-PRL-RUN menu entries).

| Field | Value |
|---|---|
| Primary Actor | Finance manager, accountant, auditor (`payroll.payment_control`) |
| Trigger | "Control de pagos de Gerencia" in "Reportes e impresión", choosing a run |

**Preconditions:** Permission `payroll.payment_control`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-063, BR-PRL-051, BR-PRL-031, BR-PRL-052, BR-PRL-026

**Prototype:** V338 `managementReport` L39183-39215 (the context group, the people, the table "Autorizado y registrado por empleado" with its total row; the personnel-annex columns of V338's report, `annexView`, are the run's annex, UC-PRL-126, and are not repeated here), `mayReadPaymentControl` L39133.

**Implementation Status:** Built, backend (T-PRL-RUN RUN-5 read-only half, 2026-12-20): `prl.control.PaymentControlController`, `PaymentControlReport` and the pure `PaymentControlFigures`, the permission `payroll.payment_control` (seeded in `020_demo_profiles.sql`), `PaymentControlApiTest` (TC-PRL-094-01..09) and `PaymentControlFiguresTest`; web built 2026-12-20: the kind `PAYMENT_CONTROL` of "Reportes de nómina" (`payment-control-report.ts`), offered only with the permission; TC-PRL-094-10 in `payroll.cases.spec.ts` (an open case, a paid lot) and `payroll.reports.spec.ts` (the permission)

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/payment-control?runId=<uuid>` |
| 2 | System | Reads the run of the company (E3), its recipients' snapshot, its lots and their lines, its live held cases, the lines of `payroll_posted_line` for the run and the payments of its lots |
| 3 | System | Builds the rows (one per employee in the snapshot, in a lot, or in the posted lines), the totals and the `state`; `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005, BR-PRL-063)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.payment_control` (a holder of `payroll.read` alone, a `RRHH` or `TESORERIA` profile, is refused) |

**E2: A bad `runId`** (at Step 1) `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`, `params.param`: `runId` missing, repeated or not a uuid, or any other parameter |

**E3: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: an unknown run, another company's included |

#### API Endpoint

`GET /api/v1/payroll/reports/payment-control?runId=<uuid>`: synchronous, not paged (one run: its employees, lots and cases), **sort** fixed: employees by code then id, lots by `sequence`, cases by employee code then id. **Filter whitelist:** `runId` only (required). `If-Match` and `Idempotency-Key` not used; no `ETag`. **Counts:** none (the rows are the answer). No CSV (not asked).

Response `200` (cents; `null` where V338 shows "—"):

```json
{
  "run": {"id": "…", "number": "NOM-2026-000123", "kind": "ORDINARIA", "status": "APROBADA", "periodStart": "2026-12-01", "periodEnd": "2026-12-31"},
  "state": "PARTIAL_PAYMENT",
  "people": {"preparedBy": {"id": "…", "name": "…", "at": "…"}, "reviewedBy": {…}, "approvedBy": {…}, "payers": [{"lotNumber": "LOT-2026-000001", "id": "…", "name": "…", "at": "…"}]},
  "lots": [{"id": "…", "number": "LOT-2026-000001", "sequence": 0, "status": "PAGADO", "amount": 880000, "bankAccount": {"id": "…", "name": "…"},
            "transferReference": "TR-0001", "paidOn": "2026-12-31", "entryNumber": "PL-…", "provisionEntryNumber": "PL-…"}],
  "employees": [{"employeeId": "…", "code": "EM-D01", "name": "…", "authorised": 440000, "batched": 440000, "posted": 440000, "difference": 0,
                 "lots": [{"lotId": "…", "number": "LOT-2026-000001", "batched": 440000, "posted": 440000}]}],
  "totals": {"authorised": 880000, "batched": 880000, "posted": 440000, "difference": 440000},
  "heldCases": [{"id": "…", "employeeId": "…", "code": "EM-D02", "stage": "GERENCIA", "outcome": null, "finalNet": null}]
}
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-094-01 | A paid run reconciles | An approved run of two employees, one lot paid | `GET` | `200` | `state` `PAID`; each employee's `authorised`, `batched` and `posted` equal; `difference` 0 on each; the totals agree with the run's net; the lot with its transfer reference and entry numbers; `posted` per lot read from `payroll_posted_line` | api |
| TC-PRL-094-02 | Before the approval | A run `EN_REVISION` | `GET` | `200` | `state` `PENDING_AUTHORISATION`; each `authorised` is the net of the submission's snapshot, `batched` null, `posted` 0; no lot. A draft never submitted: the rows empty | api |
| TC-PRL-094-03 | A lot not yet paid | The same run approved, its lot `POR_PAGAR` | `GET` | `200` | `PENDING_PAYMENT`; `batched` equal to `authorised`; `posted` 0; `difference` equal to `authorised` | api |
| TC-PRL-094-04 | A held case explains a difference | Two employees, one held and the case open; the other's lot paid | `GET` | `200` | `PARTIAL_PAYMENT`, not `DIFFERENCE`; the held case listed with its stage; the held employee's `batched` null or 0 and `posted` 0 | api |
| TC-PRL-094-05 | A released case and a second lot | The case released to a second lot (sequence 1) and paid | `GET` | `200` | `PAID`; the employee's `posted` is split across the two lots in `lots`; `authorised` equal to the sum | api |
| TC-PRL-094-06 | A real difference | A lot line whose net the owner role moved by a cent after the approval | `GET` | `200` | `DIFFERENCE`; the employee's row shows `batched` ≠ `authorised` | api |
| TC-PRL-094-07 | A zero-net run and a voided one | An approved run whose total is 0; a run whose payment was voided and the run voided | `GET` each | `200` | `NO_DISBURSEMENT`; `VOIDED` with `posted` 0 | api |
| TC-PRL-094-08 | The permission, by the code | A custom profile with `payroll.payment_control` only; one with `payroll.read` only; `FIN_GER`, `CONTADOR`, `AUDITOR`, `ADMIN`; `RRHH` and `TESORERIA` | `GET` each | `200`; `403` with `params.permission`; `200`; `403` | The first reads without `payroll.read`; the decision never reads a profile name | api |
| TC-PRL-094-09 | A bad `runId`, another company, an unknown run | No `runId`; a repeated one; `runId=x`; company B's run; an unknown uuid | `GET` each | `400` `QUERY_PARAM_INVALID` three times with `params.param` `runId`; `404`; `404` | | api |
| TC-PRL-094-10 | On screen | a finance-manager session opens the report for a run with a paid lot and an open case | "Reportes e impresión", "Control de pagos de Gerencia", the run | The state tag, the people, the lots with their references, the table with the total row and the held case; a human-resources session does not see the entry in the menu | | e2e |

---
