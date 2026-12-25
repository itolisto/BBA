### UC-REP-027: The cash flow, historical and projected ("Flujo de caja histórico y proyectado")

**Goal:** The treasurer sees the cash of the past months, then the cash expected week by week or month by month, by rubro, against the minimum reserve, and tries scenarios.

**Description:** BR-TRE-024 (G-08 c-90 c, §5d, slice 14g). Nothing stored. `history` months (0 to 12, default 6) before the current one come from the cash-flow statement (UC-FIN-011, one call per year they span): inflow, outflow, net and closing per month. The projection starts from `openingCash`, the cash at today (every posting account under 111, F-1 b, `treasury.api.CashAccounts`, the balance at today as UC-REP-003 reads it), and places in `grain` periods (`WEEK`: 13 weeks from the Monday of today's week; `MONTH`: 12 months from the current one) the open items: credit sales' open balances (a voided sale's once it owes again, BR-SAL-050) at today (the receivables aging's formula, BR-SAL-021) as inflows; supplier invoices' open payables (`total - advance_applied - payments`, BR-PAY-007, BR-PAY-032), the ISR withheld still owed to SAT (`PENDIENTE_SAT`, `EN_PAGO_SAT`, on its due date, BR-TAX-025; its payment to SAT counted only through it), payments to SAT of another tax awaiting approval (on their date), advances awaiting payment (on their date) as outflows; and the planned commitments (BR-TRE-021) either way. A sale's or invoice's moved date (BR-TRE-022) replaces its due date. An item dated before today falls in the first period (overdue, also summed apart before the scenario); one after the horizon is left out. Each flow is classified by its counterpart account's effective rubro (BR-TRE-017: the sale's receivable account, the invoice's payables account (its supplier's own, else the role `SUPPLIERS` or, from abroad, `SUPPLIERS_FOREIGN`, BR-SUP-010), the withholding's account, the tax line's account, the role `ADVANCES`' account) or the commitment's; none is "Sin clasificar" (`rubro: null`). The scenario: `collectionPct` on every inflow cell and `paymentPct` on every outflow cell (0 to 200, default 100), half up, at read. Per period: inflow, outflow, net and the closing balance; `lowestClosing` is the lowest of the opening cash and every closing; `light` (BR-TRE-023): `ROJO` below zero, `AMARILLO` below the reserve, else `VERDE`. The totals count every source for `cash_flow_plan.read` (decision 5); the flows behind a cell, each by its source's read code, are UC-REP-028. Since slice 14e a deposit in transit is cash already held (the transit account is under 111, so `CashAccounts` counts it in the opening cash) and no source projects it again; its confirmation moves cash between two accounts under 111 and changes no figure.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager (`cash_flow_plan.read`) |
| Trigger | Opens "Flujo de caja histórico y proyectado" |

**Preconditions:** Permission `cash_flow_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-024, BR-TRE-017, BR-TRE-021, BR-TRE-022, BR-TRE-023, BR-REP-008, BR-SAL-050

**Prototype:** V231 `flow113` L26999, `flowModel` L26346, `baseSources111` L26322, `commitments111` L26923, stress L27049, `reserve110` L26382, `traffic110` L26383.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page; picks weeks or months and the percentages |
| 2 | Web | Sends `GET /api/v1/reports/cash-flow-projection?grain=WEEK&history=6&collectionPct=100&paymentPct=100` |
| 3 | System | In one repeatable-read snapshot: the history from UC-FIN-011, the cash at today, the open items, treasury's plans, the map |
| 4 | System | Places, classifies, scales, sums; answers `200` |

#### Alternative Flows

**A1: The flows behind a figure**: UC-REP-028, from a cell of the chart or the table.

#### Error Flows

**E1: Bad parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): an unknown or repeated parameter, `grain` outside its values, `history` outside 0 to 12, a percentage outside 0 to 200 or not a whole number.

#### API Endpoint

`GET /api/v1/reports/cash-flow-projection`: synchronous, no paging.

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

**Volume plan, measured 2026-12-11 (slice 14g stage 2).** `CashFlowProjectionPlanTest` (`-PvolumeTests`; written to `build/cash-flow-projection-plans.txt`), the clock at 2026-11-17, on `RepVolume` (720 000 lines, 15 000 supplier invoices, 12 929 of them open) and `DashVolume`, 6 000 of its certified sales turned into open credit sales due over the next year. Each read timed whole, warm, five runs (min / median / max), as the application role, parallel workers off:
1. The open credit sales at today 3.1 to 6.1 ms and the open invoices 6.5 to 9.5 ms (`EXPLAIN ANALYZE`, two runs, the second with each sorted by id). First written with a sublink per document (each one's collections or payments, and the invoice's payables account from its entry's lines), they took 19 and 35 to 73 ms, half of it JIT: costed per row, the sublinks crossed `jit_above_cost` (as `fin.SalesBook`'s summary did). Now each is one pass that sums the collections or payments once per document, and the invoice's payables account is its supplier's own, else its origin's role (BR-SUP-010).
2. The projection alone (13 weeks, no history): 32.1 / 34.3 / 46.7 ms, then 32.3 / 36.4 / 59.2 ms. A cell's flows (UC-REP-028, the overdue week): 23.9 / 25.3 / 29.4 ms, then 35.9 / 39.2 / 42.4 ms. Both medians asserted under the 60 ms list budget.
3. With the default 6 months of history: 79.6 / 84.7 / 99.2 ms, then 91.0 / 105.8 / 162.8 ms; 12 months by month with 12 of history: 101.1 / 114.8 / 139.1 ms, then 109.6 / 132.8 / 168.2 ms. The history is the cash-flow statement's months (UC-FIN-011, its year view accepted by the user at 57 to 63 ms, 2026-12-09), read in the same snapshot; recorded here and held only to twice the budget, as the boards' year read is (UC-REP-003). No index is proposed.
4. The treasury tray (UC-REP-025), its first page of 50, every kind: the month 2.1 / 2.8 / 3.1 ms (then 3.8 / 4.3 / 4.8), the year 0.5 / 2.2 / 2.3 ms (then 0.7 / 2.5 / 6.4), asserted under 60 ms; rerun after slice 14e's deposit confirmation joined the kinds: the month 2.6 / 2.9 / 3.3 ms, the year 0.5 / 2.2 / 2.5 ms, and the projection alone 31.1 / 34.3 / 41.7 ms, a cell's flows 24.4 / 27.6 / 31.2 ms, 6 months of history 88.2 / 93.5 / 104.8 ms, 12 by 12 106.1 / 120.9 / 134.9 ms, the open sales 4.3 ms and invoices 8.2 ms; but the volume holds none of the tray's documents (no receipts, payments, deposits or bank movements), so this measures the statement's shape, not its load: **not yet measured at volume** (db-reviewer 2026-12-11, W1). The filters sit outside the `UNION ALL`, so each page reads and sorts every readable kind's range (at most 366 days). **The note refunds' branch** (V344 T-REF, measured 2026-12-24 with 12 000 sale notes of the year, 6 000 of them bank refunds): read alone, newest 51, `sale_note_date_idx` scanned backward with the form and type as a filter, the month 0.11 ms and the year 0.11 ms (101 shared buffers each); the tray's first page with that branch in the union, the month 4.2 / 4.6 / 5.3 ms, the year 5.8 / 7.2 / 10.7 ms. No new index.
5. Likewise the open items were measured with every credit sale and most invoices open and no collection or payment: `collected` and `paid` sum the company's whole history of applications and payment lines on every read. **To measure with a paid history** (db-reviewer W3) before the figures of 1 and 2 are taken as the load's.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-027-01 | Each source in its period and rubro | Cash (and, since 14e, a part sent to the transit account), an open credit sale due next week partly collected, an open invoice due in two weeks, an advance awaiting payment, a payment to SAT of IVA awaiting approval, a commitment, a cancelled commitment, an overdue sale whose receipt was voided | `grain=WEEK` | Each in its week and its rubro's row; the overdue one in week 0 and in `overdueInflow`; the closing balances chain from `openingCash` | The open sales and invoices agree with `ReceivablesTotal` and `PayablesTotal` at today | api |
| TC-REP-027-02 | A moved date | The sale moved two weeks later (UC-TRE-040), then cleared | `grain=WEEK` | It leaves its week and enters the other; back after the clear | | api |
| TC-REP-027-03 | A fulfilled commitment leaves | The commitment closed `CUMPLIDO` | | Not counted | | api |
| TC-REP-027-04 | Scenarios and the light | A reserve above the lowest closing; then below; then no reserve | `collectionPct=50&paymentPct=150` | The cells scaled half up; `AMARILLO`, `VERDE`, `ROJO` when below zero | | api |
| TC-REP-027-05 | Months and history | Statement months before | `grain=MONTH&history=3` | Twelve months; three history months equal to UC-FIN-011's | | api |
| TC-REP-027-07 | Bad parameters, permission, tenant | Tenant B with a commitment | `grain=DAY`; `collectionPct=201`; no code; A's session | `400` each; `403`; B's never counted | | api |
| TC-REP-027-08 | The page | The demo's treasurer | Weeks, then months; the scenario; a figure's flows; "Mover fecha" | The chart, the table, the light | | e2e |
