### UC-PRL-084: The advance ledger of a month, with its reconciliation with the books

**Goal:** Human resources and the accountant see, for each employee, what was advanced, what the settlement took and what is carried, and whether the advances' asset account agrees with its entries.

**Description:** T-PRL-RUN RUN-2 (2026-12-19; V338:Q13; V338 L35985-35988). A read for a month (`YYYY-MM`): for each employee with something in the advances up to the month, the balance carried in (the advances paid before the month, less what their settlements took), the advance paid for the month, what the month's settlement took and the balance carried out; and for each asset account the advances use, payroll's advanced and applied totals up to the month's end, their balance, what the entries of those payments hold on the account (`Postings.lines`) and whether the two agree (BR-PRL-056). The check runs wherever a settlement's entry posts: its lot's payment, the close of a zero-net run at its approval, and a zero lot's PL (approval or a held case's release); the advance's own payment, the provisions' PL, the legacy payment of a closed run and the contributions never credit the advances' account and run none. The books side reads the entries of the paid payments, of a closed zero-net or legacy run and of a zero lot (BR-PRL-031), whichever account the run's advance used, a settlement naming no advance included. Only paid documents count (the view `payroll_posted_line`); an advance or a settlement not yet paid is not in it. T-TRE's extraordinary salary advances are not read. Employees are listed by code, accounts by id.

| Field | Value |
|---|---|
| Primary Actor | Human resources or the accountant (`payroll.read`) |
| Trigger | "Libro de anticipos" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** None (a read).

**Rules:** BR-PRL-056, BR-PRL-021, BR-PRL-026

**Prototype:** V338 `PayrollGT` L35985-35988.

**Implementation Status:** Built (T-PRL-RUN RUN-2, 2026-12-19, backend and web): `PayrollAdvanceLedger`, `PayrollAdvanceLedgerController`; TC-PRL-084-01..03, 084-05..08; web: `advances-report.ts` (the kind `ADVANCES` of the payroll reports page), e2e TC-PRL-084-04.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/advances?month=2026-11` |
| 2 | System | Reads the paid advances' and settlements' lines up to the month per employee and per account, and the entries of their payments |
| 3 | System | `200` with `{month, employees[], accounts[]}` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: A bad month** (at Step 1) `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A month that is not `YYYY-MM`, missing or repeated, or any other parameter: `400`, `params.param` |

#### API Endpoint

`GET /api/v1/payroll/advances?month=YYYY-MM`: synchronous, not paged (the employees with a balance or a movement).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-084-01 | The ledger and its reconciliation | A November advance of 500 000 netted for 400 228 (the earned cap) and paid | The ledger of November and of December; another permission; a bad month | `200`, `200`, `403`, `400` | `advanced` 500 000, `applied` 400 228, `carriedOut` 99 772; the account's books 99 772 and `reconciled`; December `carriedIn` 99 772; `QUERY_PARAM_INVALID` | api |
| TC-PRL-084-02 | The carried balance is netted first | The above, then December's advance paid and its settlement prepared | Prepare; set a line above the advance and the balance; void the advances | `201`; refused; `409` | `ANTICIPO_APLICADO` 299 886 (200 114 + 99 772); the table refuses 400 000; `PRL_ADVANCE_SETTLED` for December's advance and, with November's settlement voided, for November's (December's settlement nets part of it) | api |
| TC-PRL-084-03 | A difference stops the payment | A November advance paid and its settlement approved | A line of the advance's entry moved by a cent (as the owner); pay the settlement | `409` | `PRL_ADVANCE_UNRECONCILED`, nothing posted | api |
| TC-PRL-084-05 | A zero-net settlement is checked too | A November advance paid, its entry moved by a cent, a settlement whose every net is zero submitted and reviewed | Approve | `409` | `PRL_ADVANCE_UNRECONCILED`; the run stays `EN_REVISION`/`VALIDADA`, no entry | api |
| TC-PRL-084-06 | A month with no advance nets the carry | November's carry of 99 772; December has no advance | Prepare, approve, pay the December settlement; the ledger of December | `201`; paid; `200` | `advanceRunId` null, `ANTICIPO_APLICADO` 99 772; account `reconciled`, `carriedOut` 0 | api |
| TC-PRL-084-07 | A zero-net settlement posts and is counted | A paid advance of 200 114; the settlement's net 0 | Approve; the ledger of November | `200` `CERRADA`; `200` | `applied` 200 114, `balance` 0, `reconciled` | api |
| TC-PRL-084-08 | A zero lot posts and is counted | The above, with the other employee held | Approve; the ledger | `200`; `200` | the lot `PAGADO` with amount 0; `applied` 200 114, `reconciled` | api |
| TC-PRL-084-09 | An entry of another module on the cut's account does not disturb the check | The cut's account also holds the role `ADVANCES`, and a manual entry of an employee's advance (T-PAY's shape) is posted on it | Pay the advance, prepare, approve and pay the settlement | `201`; `201`; paid | The check reads payroll's own entries on the account, never the account's whole balance: the settlement credits the cut's account 700 114 | api |
| TC-PRL-084-04 | On screen | The accountant opens the ledger | Month November | The employees' table and the account's reconciliation | | e2e |

---
