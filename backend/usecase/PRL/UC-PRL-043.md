### UC-PRL-043: What a month owes of IGSS and IRTRA

**Goal:** Treasury sees what to pay before recording it.

**Description:** Slice 20g (split from the list's UC-PRL-031). `month` required: per kind, what the month's closed runs (`CERRADA` or `PAGADA`: their entry is posted, BR-PRL-035) owe, what live payments cover and the rest, with the due date. T-PRL P1 (R-39; built 2026-12-14): slice 20g read the approved runs; an approved run not yet closed owes nothing.

**T-PRL-RUN RUN-1 (2026-12-19; V338:Q5).** A reader of posted payroll: what a month owes is read from `payroll_posted_line`, and the page also lists the runs of the month with an unpaid lot or an open held case (`pendingRuns`), which UC-PRL-030 refuses. `payroll_posted_line` is the view of the run lines of a `CERRADA` run (a zero-net one, or one closed before RUN-1) or of a `PAGADA` run reached from it, plus, for every `PAGADO` lot, the lines of its employees taken from their source (the run or the held case); one predicate for what is "posted" (BR-PRL-051). No other behaviour changes.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Pagos de cuotas", a month |

**Preconditions:** `payroll.read` or `payroll.pay`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-035

**Implementation Status:** Built (slice 20g, revised by T-PRL P1 on 2026-12-14): the month's contributions are what the `CERRADA` and `PAGADA` runs carry. `PayrollContributionService`; TC-PRL-032-01, TC-PRL-032-02, TC-PRL-032-03, TC-PRL-032-05. Web: the page's texts read "cerradas" (2026-12-15).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/contribution-payments/due?month=2026-11` |
| 2 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: No month** (at Step 1) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/contribution-payments/due?month=YYYY-MM`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-043-01 | Owed less paid | Closed runs (and an approved run not closed, which owes nothing); an IGSS payment | GET | `200` | IGSS 0 left, IRTRA all | api |
| TC-PRL-043-02 | On screen | A month with no closed run | Open "Pagos de cuotas" | Both kinds listed, nothing to pay | | e2e |

---
