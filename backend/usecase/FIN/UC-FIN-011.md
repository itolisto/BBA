### UC-FIN-011: Cash-flow statement ("Estado de flujo de efectivo")

**Goal:** The user sees where the company's cash came from and went, month by month, by activity and rubro.

**Description:** The direct method (BR-TRE-001, provisional on the accountant's a-67): for each month of a range of one fiscal year, the opening cash, the inflows and outflows of the operating, investing and financing activities, each by rubro, the cash with no rubro ("Sin clasificar"), the cash of opening entries ("Saldos de apertura"), the net change and the closing cash (BR-FIN-012). A cash movement is classified by its counterpart accounts' rubros (BR-FIN-013, BR-TRE-017), gross by line. The cash is every posting account under group 111, in any status (`treasury.api.CashAccounts`, F-1 b). Nothing is stored: the statement reads the stored balances (C-001) for the opening and the closing, and the journal's lines for the classification, so a change of the map restates every statement. Preliminary.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, "Flujo de efectivo", or changes the year or the months |

**Preconditions:** Permission `report.read` (list 18e, decision 2: as the balance sheet, which shows the cash to the same permission).

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-012, BR-FIN-013, BR-FIN-014, BR-TRE-001, BR-TRE-017, BR-FIN-001, BR-FIN-007, BR-APR-005

**Prototype:** V231 `cashFlowView` L11834, `cashFlowRender` L11837-11839 (the legacy cash accounts 110101..110104; AF or ACTIVOS investing, AP, CI, "capital" or "préstamo" financing). Deliberate differences: the cash of group 111, classified by the counterpart through the map; the AP opening apart, never financing.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the statement; the range is January to the current month of the current year |
| 2 | Web | Sends `GET /api/v1/reports/cash-flow?year=2026&fromMonth=1&toMonth=11` |
| 3 | System | Reads the cash accounts and the map, the cash's stored balances up to the range (the opening of each month) and, in one statement, the other lines of every entry with cash lines in the range, summed by month, opening flag and account |
| 4 | System | Classifies each account's sums by its effective rubro and activity, adds the months up, and checks opening plus net change against the stored closing |
| 5 | System | Answers `200` |
| 6 | Web | Shows the months as columns, the activities with their rubros folded, "Sin clasificar" and "Saldos de apertura", the opening and the closing rows, and the check "Cuadra con Caja y bancos"; each figure opens UC-FIN-012 |

#### Error Flows

**E1: Invalid parameters** [api] `QUERY_PARAM_INVALID` (BR-FIN-012): an unknown parameter, a parameter twice, a `year` that is not a whole number from 2000 to 2100, a month outside 1 to 12, or `fromMonth` after `toMonth` answers `400` with `params.param`.

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, a file of rows `Mes, Línea, Actividad, Rubro, Entradas, Salidas, Neto`: for each month its opening row, each rubro's row under its activity, the activity's net, "Sin clasificar", "Saldos de apertura", the net change and the closing; the title row names "Estado de flujo de efectivo (método directo) · PRELIMINAR". Writes `report.export`.

**A2: Defaults:** without `year` the current year (Guatemala date), without `fromMonth` January, without `toMonth` the current month of the current year (December of any other year).

**A3: Print:** the web prints the screen through its print layout: the title, the method, the company, the range and "PRELIMINAR".

#### API Endpoint

`GET /api/v1/reports/cash-flow`: synchronous, not paginated. Parameters: `year`, `fromMonth`, `toMonth` (all optional, A2). One snapshot (`REPEATABLE READ`), so the opening, the lines and the closing agree.

**Counts:** stored balances (C-001) for the opening and the closing; the classification reads the cash accounts' lines through `journal_entry_line_account_book_idx` and their entries' other lines through `journal_entry_line_entry_uq`, measured on the 720 000-line volume (`ReportPlanTest`, `build/cash-flow-plans.txt`, 2026-12-09, warm, median of five). With a tenth of the entries on the cash, a year (UC-FIN-011, January to December) takes 57-63 ms (at the 60 ms budget), a month 7 ms and a page of movements (UC-FIN-012, its entries and its totals) 8-13 ms, the plan the same with sequential scans off. With every entry on the cash (the worst case, 120 000 cash entries a year) the year takes about 410-425 ms, a month 35-43 ms, a page of movements of an activity or of "Sin clasificar" 70-78 ms and one of "Saldos de apertura" 35 ms: the year and those two pages are over the budget, recorded and not fixed with a stored sum (the slice brief); the cost is the 120 000 entries' counterpart lines read once each (`journal_entry_line_entry_uq`, one lookup an entry), and, for a page, the entries and the figure's totals each reading them. The entries are bounded to the range (`journal_entry_book_uq`), so the cost follows the range's cash entries, not the company's total. The stored opening and closing (`account_period_balance`) take 0.1 ms. **Accepted by the user on 2026-12-09:** the year view as measured (57-63 ms typical, 410-425 ms in the worst case, every entry on the cash), recorded here and not asserted by a test; the volume test keeps asserting the month and the page.

**Sample Response** `200` (one month)

```json
{
  "year": 2026, "fromMonth": 11, "toMonth": 11, "preliminary": true, "method": "DIRECT",
  "cashAccounts": [ { "id": "0193a5c2-7d10-7001-8a00-0000000a0101", "code": "111010101", "name": "Caja general" } ],
  "months": [
    {
      "month": 11, "opening": 1000000,
      "activities": [
        { "activity": "OPERACION", "inflow": 500000, "outflow": 350000, "net": 150000,
          "rubros": [ { "rubroId": "0193a5c2-7d10-7001-8a00-0000000c0011", "code": "COBROS", "name": "Cobros previstos",
                        "inflow": 500000, "outflow": 0, "net": 500000 } ] },
        { "activity": "INVERSION", "inflow": 0, "outflow": 0, "net": 0, "rubros": [] },
        { "activity": "FINANCIAMIENTO", "inflow": 0, "outflow": 0, "net": 0, "rubros": [] }
      ],
      "unclassified": { "inflow": 0, "outflow": 20000, "net": -20000 },
      "openingEntries": { "inflow": 0, "outflow": 0, "net": 0 },
      "netChange": 130000, "closing": 1130000, "balanced": true
    }
  ],
  "totals": { "opening": 1000000, "activities": [], "unclassified": { "inflow": 0, "outflow": 20000, "net": -20000 },
              "openingEntries": { "inflow": 0, "outflow": 0, "net": 0 }, "netChange": 130000, "closing": 1130000 }
}
```

Amounts are cents; an inflow and an outflow are never negative (`net` is inflow less outflow). `balanced` is opening plus net change equal to the closing read from the stored balances, which the trial balance and "Caja y bancos" show; it is `false` only when the books and the lines disagree, which the weekly balance check also looks for. `totals.opening` is the first month's, `totals.closing` the last month's, and `totals.activities` merges the months' rubros.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-011-01 | The statement on screen | Cash sales, a supplier payment and a loan in the year | Open "Flujo de efectivo" | The months with the three activities, the check "Cuadra con Caja y bancos", a "Preliminar" tag | Print layout | e2e |
| TC-FIN-011-02 | It agrees with the trial balance and "Inicio" | Entries in three months across a year end | `year`, `fromMonth`, `toMonth` over them | Each month's closing equals the cash accounts' balance in the trial balance at the month's end and the tile at that date | Opening plus net change is the closing; `balanced` true; every account under 111 counted, a petty-cash fund and a bank account outside the `CASH` and bank roles included | api |
| TC-FIN-011-03 | Opening entries apart | An AP entry with cash, voided in a later month | The range | The AP's cash in `openingEntries` in its month, its reversal's in its own month, also there | Neither in the three activities; the totals still agree | api |
| TC-FIN-011-04 | What is left out | A transfer from a bank to the petty-cash fund; an entry with no cash line; a mixed entry whose cash nets to zero | The range | None of them in any figure | The closing agrees | api |
| TC-FIN-011-05 | Unclassified | A company with no map; a map that leaves one account out | The range | The cash of the unmapped accounts in `unclassified`; the rest by rubro | The net change includes it | api |
| TC-FIN-011-06 | Gross by line | A payment of 1,000 with 100 withheld: debit to the supplier, credit 900 to the bank, credit 100 to the tax withheld | The range | An outflow of 1,000 under the supplier's rubro and an inflow of 100 under the tax's, the activity net 900 out | Nothing prorated | api |
| TC-FIN-011-07 | A change of the map restates | A month classified; the map then changed | The same range | The new rubros and activity, the same net change | | api |
| TC-FIN-011-08 | The month of the entry's own date | An entry on the last day of a month and one on the first of the next | The range | Each in the month of its date (a document posted late keeps the entry's date the ledger gave it, BR-JRN-018) | The opening of the second month is the closing of the first; the closing agrees | api |
| TC-FIN-011-09 | Invalid parameters, permission, tenant | Tenant B has cash | A month 13; `fromMonth` after `toMonth`; no `report.read`; B's session | `400`; `403`; B's figures only | | api |
| TC-FIN-011-10 | CSV | Entries this year | `Accept: text/csv` | The rows of A1 | `report.export` written | api |
