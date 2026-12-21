### UC-PRL-019: See a run

**Goal:** The reviewer and the approver check a run whole before acting on it; the closer and the payer see who did what.

**Description:** Slice 20d. The run with each employee's concepts (salary, overtime, double pay, relief, absences, bonus, IGSS, ISR, net), the employer's contributions and provisions, the totals, the entry's preview grouped by account and dimensions (BR-PRL-031), the approval round with its steps and the people who acted (preparer, reviewer, approver, closer, each with the time), the reason of the last return (BR-PRL-030), each employee's payment method (read at payment, UC-PRL-026), the entry's number once the run is `CERRADA` (until then the preview), and the flags (salary or file changed since the last approved run, BR-PRL-020; a parameter `PENDIENTE`, BR-PRL-038). **T-PRL P2 (built 2026-12-14):** an `ANTICIPO` run shows its one line per employee and no entry; a settlement shows each employee's `ANTICIPO_APLICADO` among the deductions; the entry's preview is grouped by business line × cost centre, each pair with its debits and credits, which net to 0 (BR-PRL-041), with the role `PAYROLL_ADVANCES` credited by the advance netted (BR-PRL-031), and a role with no account is shown as such.

**T-PRL P3 (built 2026-12-15).** The run also shows, for each employee, the lines `COMISION`, `BONO_EXTRA` and `INCENTIVO_PRODUCTIVIDAD` among the earnings and `PRESTAMO_ABONO` and `CUOTA_ASOCIACION` among the deductions (BR-PRL-043, BR-PRL-046), with the loan's balance before the instalment; the entry's preview adds `PAYROLL_COMMISSIONS` and `PAYROLL_INCENTIVE_BONUS` debits and `EMPLOYEE_LOANS` and `ASSOCIATION_FEES_PAYABLE` credits on each file's own pair (BR-PRL-031, BR-PRL-041); and a flag lists the employees with a pay change or a staff document still pending that the run's submission would refuse (`PRL_CHANGES_PENDING`, UC-PRL-021).

**T-PRL-RUN RUN-1 (2026-12-19).** The run's page shows its lots, its held cases and the recipients' snapshot; the entry's preview shows the NOM and the PROV that each lot will post (BR-PRL-031) and no close.

**T-PRL-RUN RUN-2 (2026-12-19; BR-PRL-054, BR-PRL-055).** An `ANTICIPO` run's response carries `advance`: the cut's general rate, the account (id, code, name), the three confirmations, who confirmed the load and when, whether the seal is still current (`loadCurrent`), the number of revisions kept by recalls and, for each eligible file, its code, name, salary, rule (mode, rate, amount, note), the amount it comes to, what it has earned to the 15th and its ceiling (the earned amount to the month's end). Every other run has `advance` null.

**T-PRL-RUN RUN-5 read-only half (designed 2026-12-20; V338:Q6, V3-C11, V3-C12; BR-PRL-041, BR-PRL-062).** The response gains three members and no refusal:

- **`dimensionBalance`** and **`dimensionBalanced`** (V3-C11, a **non-blocking readout**): for the NOM and the PROV the run would post, one row per branch x cost centre x business line x project tuple (project nullable): `document` (`NOM` or `PROV`, by role and side as UC-PRL-093 states), `branchId`, `costCenterId`, `businessLineId`, `projectId`, `debit`, `credit`, `net` (`debit` less `credit`, cents) and `balanced` (`net` is 0); `dimensionBalanced` is true when every row is. A tuple that does not net is flagged and **nothing is split and nothing refused**: BR-PRL-041 stays as enforced today, per business line x cost centre pair (`PRL_EMPLOYEE_DIMENSION_MISSING` and the internal check before posting). The proportional split of a guard's lines by project and the four-dimension refusal are RUN-5 stage 3, posting, owned by the RUN builder and not built here; until then a guard whose salary is split by project shows tuples that do not net (the debit carries the project, the credits do not, `PayrollRunEntry.build`) while the pair nets. An `ANTICIPO` and a benefit run answer `[]` and `true`.
- **`employees[].card`**: `null` for a run with no cards (UC-PRL-091), else `{savedBy, savedByName, savedAt, current}` or `null` for an employee with no card yet.
- **`operatorReport`**: the run's latest report `{id, number, revision, generatedBy, generatedAt, checkedBy, checkedAt, current}` or `null` (UC-PRL-092, UC-PRL-093).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.read`) |
| Trigger | Opens a run |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-062, BR-PRL-021, BR-PRL-041, BR-PRL-026, BR-PRL-031, BR-PRL-020, BR-PRL-030, BR-PRL-019, BR-PRL-043, BR-PRL-046, BR-PRL-051, BR-PRL-052, BR-PRL-054, BR-PRL-055

**Implementation Status:** **RUN-5 read-only half (2026-12-20): the four-dimension readout is built, backend** (`dimensionBalance` and `dimensionBalanced`, `prl.control.EntryDimensionBalance`, a pure function of the preview's own lines; TC-PRL-019-30..32 and 034's readout half in `PaymentControlApiTest` (the advance half of 032 is not covered), the unit cases in `EntryDimensionBalanceTest`); `employees[].card` and `operatorReport` (TC-PRL-019-33 and 034's tenant half, `OperatorReportApiTest`) are built, backend, 2026-12-20: `OperatorRunReads` reads the stores and computes `current` with the cards' and the report's own stamps, for a draft run only (null once it has left its draft); `card` is `{savedBy, savedByName, savedAt, current}`, `operatorReport` is `{id, number, revision, generatedBy, generatedByName, generatedAt, checkedBy, checkedByName, checkedAt, current}`. Built (T-PRL-RUN RUN-2, 2026-12-19, backend; web pending). Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): the lots, the cases, the NOM and PROV preview. Before RUN-1: Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-18, V270 parity: the run's page shows each file's loan balance before the instalment under its code and on the `PRESTAMO_ABONO` line, and, on a draft, a warning banner listing the codes of `pendingEmployees` (pay change or staff document pending; the submission would refuse them, UC-PRL-021), gone once they are decided; e2e TC-PRL-019-06 in `payroll.runs.spec.ts`; the lines, the new PL roles, `loanBalance` on each employee and `pendingEmployees` on a draft; read in `PayrollConceptsRunApiTest` TC-PRL-017-24 and TC-PRL-021-03 (TC-PRL-019-05 in `PayrollConceptsRunApiTest`: the lines, the loan's balance before, the roles on the pair and the pending file flagged and refused; the balances through a close and a void are TC-PRL-049-14)). As built before it: The advance, `ANTICIPO_APLICADO` and the preview by pair: backend built 2026-12-14 (T-PRL P2; web built 2026-12-15, stage 3: the run's page of an advance with no validator, no entry and no close, the settlement's "Anticipo aplicado" among the deductions with a link to the advance, the preview grouped by business line and cost centre with each pair's totals (the names read through `dimension.read`, "—" for a person without it); TC-PRL-017-18; `validatedBy`/`validatedAt` are null for an `ANTICIPO`, `advanceRunId` names the advance a settlement nets, `entryPreview` of an advance is empty); TC-PRL-019-04. Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the statuses, the reviewer, approver and closer, and the step count and validator of the round. Also built (2026-12-14): `returnReason`, the reason of the last return to draft (the newest rejected round, kept after the run is sent again), and each employee's `paymentMethod` and `chequeNumber`, the run's `payments` with their `transferAmount`, `transferReference` and `cheques`. `PayrollRunService.get`; TC-PRL-019-03, TC-PRL-021-01, TC-PRL-049-01. Web built (T-PRL P1 stage 3, 2026-12-15): the run's page shows the four people with their times (preparer, reviewer, approver, closer), the return reason (a banner on a draft and a line of the people's card), each employee's method and cheque number, the payments' split (transfer and reference, one line per cheque) and the entry's number only from `CERRADA`; its route opens for the holders of `payroll.read` and of a step's permission (treasury pays without reading salaries).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs/{id}` |
| 2 | System | `200` with the run and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not found** (at Step 1) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

#### API Endpoint

`GET /api/v1/payroll/runs/{id}`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-019-01 | The run, its preview and flags | A draft run after a raise | GET | `200` | The preview balances; the raise flagged | api |
| TC-PRL-019-02 | Another tenant | Company B's run | GET | `404` | | api |
| TC-PRL-019-03 | The four people and the return (T-PRL P1) | A run returned once, then reviewed, approved and closed by four people | GET | `200` | `reviewedBy`, `approvedBy`, `closedBy` and their times; the last return's reason; the entry's number; each employee's `paymentMethod` | api |
| TC-PRL-019-04 | The advance, the settlement and the preview by pair (T-PRL P2) | An `ANTICIPO` run; a settlement netting it, over files on two pairs | GET each | `200` | The advance with its lines and no entry; the settlement's `ANTICIPO_APLICADO` among the deductions and net = gross − deductions; the preview grouped by pair, each pair's debits equal to its credits, `PAYROLL_ADVANCES` credited | api |
| TC-PRL-019-05 | The concepts, the loan, the fee and the pending flag (T-PRL P3) | A `MES` run of a file with a commission, a loan and a fee; another file with a change pending | GET | `200` | The earning and deduction lines with the loan's balance before; the preview holds the four roles on the file's pair and nets per pair; the pending file is flagged and a submission refuses it | api |
| TC-PRL-019-06 | The loan's balance and the pending warning on screen (T-PRL P3, V270 parity) | Human resources; a file with an approved loan of Q12,000.00 and a commission change still pending; a draft run of the month | Open the draft; decide the change and reload | The file's code is in the warning and its balance Q12,000.00 shows under its code and on its loan line; after the decision the warning is gone and the run is sent | | e2e |
| TC-PRL-019-07 | The advance's cut on the response (RUN-2) | A draft advance with a rule of each mode | Open the run | `200` | `advance.employees` lists the file with its mode, amount, `earnedTo15` and `ceiling`; `loadCurrent` false until the load is confirmed, then true; a run that is not an advance has `advance` null | api |
| TC-PRL-019-30 | The readout nets for an administrator's run (RUN-5, V3-C11) | A `MES` run of two administrators on one business line and cost centre, no project | GET | `200` | `dimensionBalance` rows for NOM and PROV, each `balanced` true, `dimensionBalanced` true; NOM rows first | api |
| TC-PRL-019-31 | The readout flags a tuple that does not net and refuses nothing (RUN-5; the submission step is the gate's, built after RUN-4) | A run holding a guard whose salary is split by two projects | GET; then submit the run (once the gate is built) | `200`; `200` | The guard's project tuples `balanced` false and `dimensionBalanced` false, the sum of nets per business line x cost centre pair 0 (BR-PRL-041 intact); no `PRL_*` refusal for the tuples | api |
| TC-PRL-019-32 | An advance and a benefit run (RUN-5) | A draft `ANTICIPO`; an `AGUINALDO` run | GET each | `200` | `dimensionBalance` `[]`, `dimensionBalanced` true | api |
| TC-PRL-019-33 | The cards and the report on the run (RUN-5) | A `MES` draft with one card saved and a report | GET; recompute; GET | `200` | `employees[].card` for the saved employee `current` true, `null` for the other; `operatorReport` the latest revision; after the recomputation `card.current` false and `operatorReport.current` false | api |
| TC-PRL-019-34 | Tenant isolation and the new members (RUN-5) | Company B's run; a `MES` draft in company A | GET each | `404`; `200` | The readout and the cards exist only in the answer to the owner of the run | api |

---
