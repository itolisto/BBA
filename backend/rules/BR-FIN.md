# BR-FIN: Financial statements

The statements are the formal ones installed by `install()` at L12351, which overrides every earlier definition. Account families follow the V41 chart (BR-COA-001).

### BR-FIN-001: Voided entries stay in the books
| Field | Value |
|---|---|
| Statement | Statements and books include both CONTABILIZADA and ANULADA entries, so an original and its reversal both appear and net to zero. |
| Source | Prototype `postings` L12093-12096 (same rule in `enLibros` L777 and `ledgerLines` L2858); journal book `journalRecords` L12238 |
| Status | Draft |
| Enforced by | UC-JRN-002 (a voided entry and its reversal are both listed); UC-FIN-001 (TC-FIN-001-06), UC-FIN-002 (main flow), UC-FIN-003 (main flow); UC-REP-002 (the lines of an entry and of its reversal both summed, so they net to zero; TC-REP-002-03), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01: the screen shows what the API answers); UC-REP-003 (the year's results and the balances at a date count posted and voided entries alike; TC-REP-003-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-REP-007 (each month's sections count posted and voided entries alike, so an entry and its reversal net to zero in their month; TC-REP-007-05), designed 2026-12-01 (slice 11b); backend built 2026-12-01 (`rep.MonthlyResultsApiTest`); web 2026-12-01 (TC-REP-003-12, TC-REP-005-07); UC-FIN-010 (an entry and its reversal are both lines of the account's block, and both count in its totals; TC-FIN-010-02), designed 2026-12-07 (slice 18a); UC-REP-016 (the actual from the stored balances, posted and voided alike; TC-REP-016-02), designed 2026-12-08 (slice 18d); UC-REP-018 (a voided entry and its reversal net to zero in their column), designed 2026-12-08 (slice 18b); UC-FIN-011 (TC-FIN-011-03: a void counts on its own date), UC-FIN-012, designed 2026-12-08 (slice 18e); UC-REP-046 (the Real of the budgeted income statement, BR-REP-037), designed 2026-12-15 (V270 T-BUD B4) |
| Related / Conflicts | BR-JRN-005. Gross debits and credits therefore show the voided amounts in the trial balance and the journal book: confirm this is wanted |
| Last reviewed | 2026-12-08 (slice 18d: Enforced by, UC-REP-016); 2026-12-07 (slice 18a designed: Enforced by); 2026-12-01 (slice 11b built: Enforced by); 2026-12-01 (slice 11b designed: Enforced by); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by); 2026-11-19 |
### BR-FIN-002: Only official postable accounts reach the statements
| Field | Value |
|---|---|
| Statement | Statements include only lines whose account is postable and belongs to the official catalogue. |
| Source | Prototype `isOfficial` L12081, `amounts` L12105, skip at L12099 |
| Status | Draft |
| Enforced by | UC-FIN-001, UC-FIN-002, UC-FIN-003 (they read the lines and the stored balances, which the database only lets exist on posting accounts: guard `journal_entry_line_account_guard`); UC-FIN-010 (one block per posting account, read the same way), designed 2026-12-07 (slice 18a) |
| Related / Conflicts | BR-COA-001, BR-JRN-003 |
| Last reviewed | 2026-12-07 (slice 18a designed: Enforced by); 2026-11-19 |
### BR-FIN-003: Trial balance
| Field | Value |
|---|---|
| Statement | The trial balance shows opening, period and closing debtor and creditor balances up to a chosen level (default 4) for any range of dates within one fiscal year, and warns of a mismatch unless the opening, the period (debits equal credits) and the closing all balance. The opening follows BR-FIN-007 and, when `from` is not the first of its month, includes the days of that month before `from`. Under a dimension filter (BR-FIN-016) the checks are still answered and the web shows no mismatch warning, the lines of the other dimensions being absent by design. |
| Source | Prototype V52 `renderBC` L12219; level default `GL.depth` L12087; opening balance is everything before the start date, from 1900-01-01 (`FIRST` L12080). Revised 2026-12-07 by B4 (user, 2026-12-01; `docs/reviews/2026-12-01-prototype-v136-and-manuals.md`) and the §5d default (any dates of one fiscal year), slice 18a: V136 `renderBC` L12813 takes any two dates |
| Status | Draft |
| Enforced by | UC-FIN-001 (main flow, E1; TC-FIN-001-11..13: a range cut in two months, one day, from the 2nd of January), revised 2026-12-07 (slice 18a); the filtered answer (TC-FIN-001-14), designed and built 2026-12-14 (slice F1-2) |
| Related / Conflicts | BR-FIN-001, BR-FIN-007, BR-REP-001. The prototype opened with everything since 1900 and took any two dates; the year reset is the decision of 2026-11-19, and BR-FIN-007 (Confirmed) still holds: a range never crosses a year end. Whole months (2026-11-18) gave way to any dates with slice 18a |
| Last reviewed | 2026-12-14 (slice F1-2: under a filter); 2026-12-07 (revised for slice 18a: any dates of one fiscal year); 2026-11-19 |
### BR-FIN-004: Income statement
| Field | Value |
|---|---|
| Statement | Net sales are the credits of family 41 less the discount accounts 4110105 and 4110205; gross profit is net sales less family 5; the result before ISR is the operating result plus family 42 and 6130102 minus 6130101; no ISR is computed. |
| Source | Prototype `renderER` L12181, `resultRows` L12162, `finance` L12109-12119, note L12184. Two other views estimate ISR (L3339, L4481) but are overridden. Answered on the Decisiones page: a-28 a (2026-12-02) |
| Status | Draft |
| Enforced by | UC-FIN-004 (main flow, the sections table); UC-REP-002 (the same sections by dimension, its totals equal to UC-FIN-004's: BR-REP-005; TC-REP-002-03), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01: the screen shows what the API answers); UC-REP-003 (`results`: the sections to a date, equal to UC-FIN-004 at a month's end; TC-REP-003-02), UC-REP-005 (`years`, `kpis`; TC-REP-005-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-REP-007 (the sections of each month to the date, which add up to UC-FIN-004's: BR-REP-011; TC-REP-007-01, TC-REP-007-02), designed 2026-12-01 (slice 11b); backend built 2026-12-01 (`rep.MonthlyResultsApiTest`); web 2026-12-01 (TC-REP-003-12, TC-REP-005-07); UC-FIN-004's comparative column, computed by the same sections (BR-FIN-010; TC-FIN-004-07), designed 2026-12-07 (slice 18a); UC-REP-016 (the rows and the budget lines by the same sections, the actual's totals equal to UC-FIN-004's; TC-REP-016-02), UC-REP-005 and UC-REP-007 (the budget's net sales and result cut by the same sections, BR-REP-021), designed 2026-12-08 (slice 18d); UC-REP-008, UC-REP-009 (the range's sections) and UC-REP-018 (the matrix's "Total" equals them, BR-REP-023), designed 2026-12-08 (slice 18b); UC-REP-046 (the budgeted income statement by the same sections, BR-REP-037), designed 2026-12-15 (V270 T-BUD B4) |
| Related / Conflicts | BR-FIN-006, BR-FIN-010, BR-TAX-005 |
| Last reviewed | 2026-12-08 (slice 18d: Enforced by, UC-REP-016); 2026-12-07 (slice 18a designed: Enforced by, the comparative); 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-12-01 (slice 11b built: Enforced by); 2026-12-01 (slice 11b designed: Enforced by); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by); 2026-11-19 |
### BR-FIN-005: Balance sheet
| Field | Value |
|---|---|
| Statement | The balance sheet groups accounts into current assets (11), non-current assets (12-13), current liabilities (21), non-current liabilities (22-23) and equity (3), adds the year-to-date result as "resultado del ejercicio no trasladado", and flags any difference between assets and liabilities plus equity plus result. Under a dimension filter (BR-FIN-016) the difference and `balanced` are still answered and the web shows no mismatch warning, the lines of the other dimensions being absent by design. |
| Source | Prototype `renderBG` L12190, result L12192-12195, check L12212-12216. Statements are marked "PRELIMINAR — no habilitado" (L12154, L12161) and cite NIC 1 and NIIF 18 from 2027 |
| Status | Draft |
| Enforced by | UC-FIN-005 (main flow); UC-REP-003 (`liquidity`: groups 11 and 21 and row 113 as the balance sheet's; TC-REP-003-03), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-FIN-005's comparative column, computed by the same groups (BR-FIN-010; TC-FIN-005-08), designed 2026-12-07 (slice 18a); UC-REP-009 (`position`: the balance sheet's totals at the range's end, BR-REP-013), designed 2026-12-08 (slice 18b); UC-FIN-005's filtered answer (TC-FIN-005-11), designed and built 2026-12-14 (slice F1-2) |
| Related / Conflicts | BR-FIN-010, BR-REP-001. Which accounting framework applies in Guatemala (NIIF for SMEs or full NIIF) is not researched: pending |
| Last reviewed | 2026-12-14 (slice F1-2: under a filter); 2026-12-07 (slice 18a designed: Enforced by, the comparative); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-19 |
### BR-FIN-006: Statement of changes in equity
| Field | Value |
|---|---|
| Statement | Closing equity is opening equity plus direct movements in family 3 plus the period result, which is family 4 minus families 5 and 6. |
| Source | Prototype `equityView` L3822, `equityRender` L3825, `VISTAS.patrimonio` L3900; the code reads the result as families 4 and 9 minus 5, 6, 7 and 8, but the V41 catalogue has no accounts in families 7, 8 or 9 (checked 2026-11-09), so on V41 it equals the income statement's result. Answered on the Decisiones page: c-45 a (2026-12-02) |
| Status | Draft |
| Enforced by | UC-FIN-006 (main flow) |
| Related / Conflicts | BR-FIN-004, BR-COA-002 (legacy families, open conflict #1) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-11-19 |

### BR-FIN-007: A year opens by computation
| Field | Value |
|---|---|
| Statement | No closing entry is posted at year end. In every report, accounts of families 4, 5 and 6 open each fiscal year at zero, accounts of families 1, 2 and 3 carry everything before, and the net result of all earlier years appears once in equity as "Resultados de ejercicios anteriores". |
| Source | User decision 2026-11-18. The prototype has no closing entry either and never resets: `renderBC` L12219 and `renderMA` L12270 sum everything since 1900 (`FIRST` L12080), and `renderBG` L12192-12209 shows only the cut-off year's result, so earlier results surface as a difference |
| Status | Confirmed (user, 2026-11-18) |
| Enforced by | UC-FIN-001 (TC-FIN-001-04), UC-FIN-003 (TC-FIN-003-04; E2: a range is one fiscal year), UC-FIN-004 (the range is one year), UC-FIN-005 (TC-FIN-005-03), UC-FIN-006 (the opening); UC-REP-002 (E1: the range is one fiscal year; TC-REP-002-06), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01: the screen shows what the API answers); UC-REP-003 (the result from January 1 of the date's year, the groups 11, 113 and 21 carrying every year; TC-REP-003-03), UC-REP-005 (each year's figures; TC-REP-005-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-REP-007 (the months of the date's year only, from January; TC-REP-007-01), designed 2026-12-01 (slice 11b); backend built 2026-12-01 (`rep.MonthlyResultsApiTest`); web 2026-12-01 (TC-REP-003-12, TC-REP-005-07); UC-FIN-001 (E1: any dates, still one fiscal year), UC-FIN-010 (E1: one fiscal year; TC-FIN-010-04, the year reset of each block's opening), UC-FIN-004 and UC-FIN-005 (each comparative column inside its own fiscal year, BR-FIN-010), designed 2026-12-07 (slice 18a); UC-REP-016 (E2: the range is months of one fiscal year; TC-REP-016-07), designed 2026-12-08 (slice 18d); UC-REP-008, UC-REP-009 and UC-REP-018 (one fiscal year, the balances carried; BR-REP-024), designed 2026-12-08 (slice 18b); UC-FIN-011 (TC-FIN-011-02: cash is carried across years), designed 2026-12-08 (slice 18e) |
| Related / Conflicts | BR-FIN-003, BR-FIN-005, BR-FIN-006, BR-FIN-010, BR-FIN-011, BR-TAX-014 (the fiscal year is the calendar year). A real closing entry, if the accountant wants one in the books, is a later use case and must not change these reports' answers; the user decided 2026-12-01 to build it as its own increment after the foundations, its procedure pending the CPA (`docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, 4a) Slice 22 (conflict #23, decided 2026-12-11 under the standing decision and by the user on 2026-12-12, as built): a year closed by BR-JRN-020's entry reads its earlier years' result from the year result account; the computation stands for a year with no closing (BR-FIN-015). |
| Last reviewed | 2026-12-08 (slice 18d: Enforced by, UC-REP-016); 2026-12-07 (slice 18a designed: Enforced by); 2026-12-01 (slice 11b built: Enforced by); 2026-12-01 (slice 11b designed: Enforced by); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by); 2026-11-19 |

### BR-FIN-010: A statement's comparative column
| Field | Value |
|---|---|
| Statement | Beside the income statement may stand a range of whole months of one fiscal year that ends before the statement's own range starts, and beside the balance sheet the end of a month before its own; the comparative column is computed by the rules of the current one (BR-FIN-004, BR-FIN-005, BR-FIN-007), each column inside its own fiscal year; every row, section, group and computed line carries the comparative amount, the variation (current less comparative) and the variation in basis points of the comparative's absolute value, rounded half away from zero and empty when the comparative is zero; a row present in either column shows in both; a compared period with no journal line (the income statement: none in its months; the balance sheet: none up to its month) answers "no data", every comparative figure empty and never zero, while lines that net to zero, such as an entry and its void, are data. |
| Source | Decisiones page c-44 c (review 4i, 2026-12-02: against a period the user picks) and c-113 a (2026-12-07: both statements, "Sin datos" when that period has no movements); the variation in % over the comparative's absolute value, empty on a zero base, and the defaults (the same months a year earlier; December of the year before) approved by the user with list 18a (2026-12-07). V136 `renderER` L12775, `renderBG` L12784, the note at L12755 ("sin cifras, no como un saldo cero"); manual MT-CT-01 p.14. V136 shows no variation: an addition under c-113 a |
| Status | Draft |
| Enforced by | UC-FIN-004 (`compareFrom`, `compareTo`; E1; TC-FIN-004-07..10), UC-FIN-005 (`compareAsOf`; E1; TC-FIN-005-08..10), designed 2026-12-07 (slice 18a) |
| Related / Conflicts | BR-FIN-004, BR-FIN-005, BR-FIN-007 (each column inside its own fiscal year). No comparative on the trial balance or the changes in equity (c-113 a, not b). Slice 22's closing entry (c-56 a) must stay out of the result's sums, or a comparative that includes 31 December shows the year at zero |
| Last reviewed | 2026-12-07 |

### BR-FIN-011: The general ledger of many accounts
| Field | Value |
|---|---|
| Statement | The general ledger of every account, or of a range of codes, lists every posting account whose code is in the range, in any status, that has an opening other than zero at `from` (BR-FIN-007) or a line in the range, by code; for each account its "Saldo anterior", its lines in date and posting order with the running balance (debit positive), and its totals and closing; an account that runs past a page continues on the next with the balance carried ("saldo trasladado"); the range of dates lies within one fiscal year; in a range of codes, an end that is a grouping code takes that group's descendants. |
| Source | B4 (user, 2026-12-01; `docs/reviews/2026-12-01-prototype-v136-and-manuals.md`), the §5d default (a range of codes, print and CSV, 2026-12-06); the grouping end approved by the user with list 18a (2026-12-07). V136 `renderMA` L12861-12885 |
| Status | Draft |
| Enforced by | UC-FIN-010 (main flow, E1, A1..A3; TC-FIN-010-02..06), designed 2026-12-07 (slice 18a) |
| Related / Conflicts | BR-FIN-001, BR-FIN-002, BR-FIN-007; BR-REP-001 (the legal folios, later). The CSV and the print keep the books' limits (50 000 lines, about 5 000 rows): a whole year of every account outgrows them (user, 2026-12-07: keep the limits, the refusal says to narrow the dates or the codes) |
| Last reviewed | 2026-12-07 |

### BR-FIN-012: The cash-flow statement
| Field | Value |
|---|---|
| Statement | The cash-flow statement of a range of months of one fiscal year (the direct method, BR-TRE-001) shows, for each month: the opening cash, the balance at the month's start; the inflows and outflows of the operating, investing and financing activities, each by rubro (BR-TRE-017), with each activity's net; the cash that no rubro covers ("Sin clasificar", BR-FIN-014); the cash of opening entries ("Saldos de apertura", BR-FIN-013); the net change; and the closing cash. Cash is every posting account under group 111, in any status (F-1 b, provisional on the accountant's 11a-2-A(4)); every year's balances are carried (BR-FIN-007). The statement agrees to the cent: the opening plus the net change is the closing, and the closing is the sum of the cash accounts' balance in the trial balance at that month's end (a line of the current month dated after today counts, as the income statement counts it) and the "Caja y bancos" tile of "Inicio" at the same date. Every column carries "PRELIMINAR" like the other statements. Whole months: a month shows what its lines add up to, whatever the state of its period. |
| Source | List 18e (user, 2026-12-08: #2 `report.read` alone; the direct method by counterpart, a-67 a, provisional) and its design note (the cash set of F-1 b). The prototype's V52 `cashFlowView` L3829 and V231 `cashFlowView` L11834 by activity and month, over the legacy cash accounts |
| Status | Draft |
| Enforced by | UC-FIN-011 (main flow, E1, A1; TC-FIN-011-02..07), UC-FIN-012, designed 2026-12-08 (slice 18e) |
| Related / Conflicts | BR-TRE-001, BR-TRE-017, BR-FIN-001 (posted and voided entries both count), BR-FIN-007 (cash is an asset: it carries across years), BR-FIN-013, BR-FIN-014; BR-REP-006 (the tile's cash set) |
| Last reviewed | 2026-12-08 |

### BR-FIN-013: How a cash movement is classified
| Field | Value |
|---|---|
| Statement | In an entry, the net of the lines on cash accounts (debit less credit) equals minus the net of the other lines, so each non-cash line contributes its credit less its debit to the cash flow, under the activity and the rubro of its own account (BR-TRE-017): its credit is an inflow and its debit an outflow, gross by line and never netted per account, so a payment of 1,000 with 100 withheld (debit 1,000 to the supplier, credit 900 to the bank, credit 100 to the tax withheld) is an outflow of 1,000 under the supplier's rubro and an inflow of 100 under the tax's, a net of 900 out. Nothing is prorated: the parts add up to the cash movement to the cent. Left out of the statement: an entry whose cash lines net to zero (a transfer between two cash accounts, such as a bank deposit to a petty-cash fund, whatever else the entry holds) and an entry with no cash line (the year-end closing entry among them). An entry of class AP (apertura) puts its cash lines in "Saldos de apertura", outside the three activities (never financing, against V231's classifier), and its reversal (class RV) follows the entry it reverses: a voided AP entry's reversal is in "Saldos de apertura" too, and for any other entry the counterpart classification already mirrors the original. A voided entry and its reversal each count on their own date (BR-FIN-001), so a void made in a later month shows in that month. A month is the entry's posting date (`entry_date`), never a document's own date (BR-JRN-018). |
| Source | List 18e's rules and design note (orchestrator, 2026-12-08: the reversal follows its original, and an entry whose cash nets to zero is left out whole, mixed ones included); Claude's reading of the direct method by counterpart (a-67 a, provisional) |
| Status | Draft |
| Enforced by | UC-FIN-011 (main flow; TC-FIN-011-03..06), UC-FIN-012 (TC-FIN-012-02), designed 2026-12-08 (slice 18e) |
| Related / Conflicts | BR-TRE-001, BR-TRE-017, BR-FIN-001, BR-FIN-012, BR-JRN-005 (a void is a reversal), BR-JRN-018, BR-JRN-019. The weakness of the method: a payment through payables reads as operating even when the invoice bought a fixed asset, since its counterpart is the supplier's account; the remedies (a payables account apart for asset suppliers, or looking through to the invoice's lines) are for the accountant later |
| Last reviewed | 2026-12-08 |

### BR-FIN-014: Cash with no rubro
| Field | Value |
|---|---|
| Statement | The cash of a non-cash line whose account has no rubro, of its own or of an ancestor, is shown in "Sin clasificar", apart from the three activities and counted in the net change, so the totals still agree. The screen warns when a month has any, with the amount and a link to the map (UC-TRE-027). A company with no map at all (a new tenant before its accountant maps anything) shows all its cash there. |
| Source | List 18e (the design note: a default map that leaves some accounts unmapped on purpose, for the accountant to see) |
| Status | Draft |
| Enforced by | UC-FIN-011 (main flow; TC-FIN-011-05), UC-FIN-012 (TC-FIN-012-03), designed 2026-12-08 (slice 18e); UC-TRE-027 (the map shows what has no rubro) |
| Related / Conflicts | BR-FIN-012, BR-FIN-013, BR-TRE-017 |
| Last reviewed | 2026-12-08 |

### BR-FIN-015: The closing entry changes no result reader
| Field | Value |
|---|---|
| Statement | A closing entry's lines (`journal_entry_line.closing`) and their reversals are read apart: `account_period_balance.debit` and `credit` and every reader of a year's operations (the income statement and its dimension and monthly cuts, the result by dimension, the business-line matrix, the budget against the actual, the boards' results) read the operations only and answer the same before the closing, after it and after its void. The balance sheet, the equity statement, the trial balance's opening and closing balances, the general ledger and the chart's balances count the closing too, so the year result account holds the profit and the result accounts open the next year at zero; the trial balance shows the closing entry in its own columns "Cierre" (BR-FIN-007 revised by conflict #23). Under a dimension filter (BR-FIN-016) the trial balance, the balance sheet and the changes in equity leave the closing lines out on both sides and the years before open by computation (BR-FIN-007): the closing entry puts the year's net on the year result account in a line with no dimension, which a filter never matches, so counting the closing under a filter would lose a closed year's result for the value. An unfiltered reader is unchanged, and the filtered general ledgers and journal book still list and total a closing entry's matching lines as they are, so inside a closed year a result account's filtered ledger and its filtered trial balance differ by the closing lines (Claude's, provisional). |
| Source | The user's c-20 c restricted by c-130 a, c-56 a and c-131 a (2026-12-07), the 22 list; the standing decision of 2026-12-11. The accountant's a-55 (the account of the year's result) is open: 311040101 is provisional (conflict #23, BR-FIN-007 revised). Revised 2026-12-14 (slice F1-2): the filtered readers (N-49, N-50), and the filtered changes in equity of slice 18g, which had the fault; found by reading `YearClose` (the result line is built with no dimension) and proved by TC-FIN-006-07, written to fail first (Claude's, provisional, V270 build plan; the alternative, giving the year result line dimensions, would touch the serial core's close) |
| Status | Draft |
| Enforced by | UC-FIN-001, UC-FIN-003..006, UC-REP-002, UC-REP-007, UC-REP-018 (TC-PER-011-16, TC-PER-011-17, the readers before, after and after the void); `account_period_balance.closing_debit` and `closing_credit` and `account_period_balance_drift` (TC-PER-011-07); `reporting.fin.PostingBalance.withClosing`; UC-JRN-005, UC-JRN-006, UC-PER-010, UC-PER-011 (slice 22); UC-FIN-005, UC-FIN-006 and the filtered UC-FIN-001 (TC-FIN-001-14, TC-FIN-005-11, TC-FIN-006-07); `reporting.fin.PostingBalance.operationsOnly` |
| Related / Conflicts | BR-FIN-001, BR-FIN-007, BR-JRN-020, BR-COA-009 |
| Last reviewed | 2026-12-14 (slice F1-2: filtered readers); 2026-12-12 (slice 22) |

### BR-FIN-016: A book or statement by dimension
| Field | Value |
|---|---|
| Statement | The general ledger of an account or of many (UC-FIN-003, UC-FIN-010), the trial balance (UC-FIN-001), the journal book (UC-FIN-002), the income statement (UC-FIN-004), the balance sheet (UC-FIN-005) and the changes in equity (UC-FIN-006) take four optional filters, `regionId`, `branchId`, `costCenterId` and `businessLineId`, all together. A filter keeps the journal lines whose value is the one named; a region keeps the lines of its branches (BR-ORG-001). A line with no value never matches a filter and shows "Sin asignar" (BR-DIM-002). Under a filter "Saldo anterior", the running balance, the totals and the statements' figures are those of the matching lines, the year reset of BR-FIN-007 unchanged, and the comparative column is filtered alike. Such an answer says `filtered`, and the income statement's total for a branch, a cost centre or a business line equals UC-REP-002's row for that value (BR-REP-005). The general ledgers show each line's branch and business line. An unfiltered answer is unchanged to the cent and reads the stored balances; a filtered one reads the journal lines, since no balance is stored per dimension. A filtered journal book lists the entries with a matching line and shows only those lines, its `totals` being those lines' debit and credit, which need not be equal, and its cursor is bound to the filter. A filtered trial balance and balance sheet leave the closing entry's lines out and compute the earlier years' result from the matching result lines (BR-FIN-015). The aggregate the budget reads by cost centre and business line (BR-FIN-018) has the same source, the journal lines. |
| Source | Prototype V231 (`renderMayor41` L20439, the filter bar L20414, `equityView` L11827), list 18g; the user's deferrals of 2026-11-28 (the income statement by dimension) and 2026-11-30 (the changes in equity by dimension) overturned under the standing decision of 2026-12-11, which the user may put back; the four filters on every reader, not only the business line V231 puts on the income statement, and no balance sheet by dimension (list 18g, decisions 1 to 4) **Revised 2026-12-14 (slice F1-2):** the user's answer "both" to N-49 and N-50 (`docs/decisions/register.md`, "V270") puts the trial balance, the journal book and the balance sheet among the readers and reverses 18g's decision 3 ("the balance sheet has no filter") by the later answer; all four filters on them, not only V270's line and centre (`accountingFilters` L20821-20826), as 18g's decision 2 did, and the filtered journal book shows the matching lines only, as V270's (`filteredRows` L20802-20812, `journalRecords` L20995): Claude's, provisional, V270 build plan |
| Status | Draft |
| Enforced by | UC-FIN-003 (TC-FIN-003-11), UC-FIN-010 (TC-FIN-010-12), UC-FIN-004 (TC-FIN-004-11, TC-FIN-004-13), UC-FIN-006 (TC-FIN-006-06), designed and built 2026-12-12 (slice 18g); UC-FIN-001 (TC-FIN-001-14), UC-FIN-002 (TC-FIN-002-11), UC-FIN-005 (TC-FIN-005-11), UC-FIN-006 (TC-FIN-006-07), designed and built 2026-12-14 (slice F1-2) |
| Related / Conflicts | BR-FIN-001, BR-FIN-007, BR-FIN-011, BR-DIM-002, BR-ORG-001, BR-REP-005. Accountant flag 11a-2-B: which equity accounts should carry a dimension. BR-FIN-003, BR-FIN-005, BR-FIN-015 (revised alike), BR-FIN-018, BR-FIN-019, BR-JRN-013 (a reversal copies its original's dimensions, so a filtered book lists both) |
| Last reviewed | 2026-12-14 (slice F1-2: revised); 2026-12-12 (slice 18g) |

### BR-FIN-017: The income statement's named rows
| Field | Value |
|---|---|
| Statement | Inside three sections of BR-FIN-004 the income statement shows named rows that add up to the section, as V231 does: gross sales, "Ventas de bienes y productos" (accounts under 41101) and "Ingresos por servicios y arrendamientos" (under 41102), and "Otras ventas" for the rest of the section, only when not zero; cost of sales, "Costos de productos" (51101), "Costos de servicios y arrendamientos" (51102) and "Otros costos comerciales" for the rest, only when not zero; operating expenses, "Gastos de operación (612)" and "Otros gastos clasificados en 6" for the rest of the section (family 6 less 612 and the two financial lines of BR-FIN-004), only when not zero. The returns and discounts (4110105, 4110205) are the section "Descuentos y devoluciones sobre ventas" already. The section totals and `IncomeSection` are untouched, so the budgets, the boards and the matrix keep agreeing. |
| Source | Prototype V231 `finance` (L20785-20797) and `resultRows` (L20838-20852), last definitions; list 18g. The prefixes are V231's and the grouping is Claude's reading of the list's net-sales wording (a gross presentation, the discounts apart, so the rows add up to their section): provisional (P9, `docs/reviews/2026-11-20-prototype-coverage.md`), waiting for the accountant |
| Status | Draft |
| Enforced by | UC-FIN-004 (main flow; TC-FIN-004-12), designed and built 2026-12-12 (slice 18g) |
| Related / Conflicts | BR-FIN-004, BR-FIN-016, BR-REP-005. Provisional P9 |
| Last reviewed | 2026-12-12 (slice 18g) |


### BR-FIN-018: The actual by dimension
| Field | Value |
|---|---|
| Statement | The journal lines of a fiscal year are read by account × cost centre × business line × month, posted and voided entries alike (BR-FIN-001); a line with no value of a dimension goes to that dimension's unassigned cell. For every account and period the cells sum to `account_period_balance`'s `debit`, `credit`, `closing_debit` and `closing_credit`, the closing lines (BR-JRN-020) kept apart on both sides. No balance is stored per dimension. The account's direction is the caller's (BR-REP-014). |
| Source | ADR-0029, accepted 2026-12-14 (the actual by dimension: the budget's available figure and its execution report read it); V270 build plan, track T-FIN's list approved 2026-12-14 |
| Status | Draft |
| Enforced by | `reporting.fin.DimensionActuals` and `DimensionActualsTest` (BR-FIN-018 cases 1 to 5: the cells against the stored balances through a void, a later-dated reversal and a year close with its void; one cost centre's cells against `FinData.balancesBetween`; another company's lines). It has no use case or endpoint of its own: it is read by UC-REP-016, the budget's actual (BR-REP-020; V270 T-BUD B1, `rep.BudgetActualInvariantTest`: through a void, a reversal and a year close the budget's actual of every account and month equals `account_period_balance`'s movement); UC-REP-044 (the base), UC-REP-046 (the Real), designed 2026-12-15 (V270 T-BUD B4) |
| Related / Conflicts | BR-FIN-001, BR-FIN-015, BR-FIN-016 (its filters read the same source, the journal lines, through `FinData`, not this class), BR-JRN-013, BR-JRN-019, BR-JRN-020, BR-DIM-002, BR-REP-014, BR-REP-020 |
| Last reviewed | 2026-12-14 (slice F1-1) |

### BR-FIN-019: The 612 breakdown
| Field | Value |
|---|---|
| Statement | The income statement lists one row per posting account whose code starts `612` that has a debit or a credit in the range (code, name, debit less credit), in code order, filtered with the statement (BR-FIN-016); the rows add up to the posting part of the named row "Gastos de operación (612)" (BR-FIN-017). It has no comparative column. |
| Source | The user's answer "both" to N-50 (`docs/decisions/register.md`, "V270"); V270 `integration` L20827-20832 (called from `renderER` L20941): a "Ver cuentas de gastos de operación" list of the 612 posting accounts with movement. V270 shows it only under a filter or the payroll practice book; here it is always available, collapsed (Claude's, provisional, V270 build plan) |
| Status | Draft |
| Enforced by | UC-FIN-004 (A4; TC-FIN-004-15), designed and built 2026-12-14 (slice F1-2) |
| Related / Conflicts | BR-FIN-004, BR-FIN-016, BR-FIN-017 |
| Last reviewed | 2026-12-14 (slice F1-2) |
