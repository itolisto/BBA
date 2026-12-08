# BR-FIN: Financial statements

The statements are the formal ones installed by `install()` at L12351, which overrides every earlier definition. Account families follow the V41 chart (BR-COA-001).

### BR-FIN-001: Voided entries stay in the books
| Field | Value |
|---|---|
| Statement | Statements and books include both CONTABILIZADA and ANULADA entries, so an original and its reversal both appear and net to zero. |
| Source | Prototype `postings` L12093-12096 (same rule in `enLibros` L777 and `ledgerLines` L2858); journal book `journalRecords` L12238 |
| Status | Draft |
| Enforced by | UC-JRN-002 (a voided entry and its reversal are both listed); UC-FIN-001 (TC-FIN-001-06), UC-FIN-002 (main flow), UC-FIN-003 (main flow); UC-REP-002 (the lines of an entry and of its reversal both summed, so they net to zero; TC-REP-002-03), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01: the screen shows what the API answers); UC-REP-003 (the year's results and the balances at a date count posted and voided entries alike; TC-REP-003-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-REP-007 (each month's sections count posted and voided entries alike, so an entry and its reversal net to zero in their month; TC-REP-007-05), designed 2026-12-01 (slice 11b); backend built 2026-12-01 (`rep.MonthlyResultsApiTest`); web 2026-12-01 (TC-REP-003-12, TC-REP-005-07); UC-FIN-010 (an entry and its reversal are both lines of the account's block, and both count in its totals; TC-FIN-010-02), designed 2026-12-07 (slice 18a); UC-REP-016 (the actual from the stored balances, posted and voided alike; TC-REP-016-02), designed 2026-12-08 (slice 18d); UC-REP-018 (a voided entry and its reversal net to zero in their column), designed 2026-12-08 (slice 18b) |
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
| Statement | The trial balance shows opening, period and closing debtor and creditor balances up to a chosen level (default 4) for any range of dates within one fiscal year, and warns of a mismatch unless the opening, the period (debits equal credits) and the closing all balance. The opening follows BR-FIN-007 and, when `from` is not the first of its month, includes the days of that month before `from`. |
| Source | Prototype V52 `renderBC` L12219; level default `GL.depth` L12087; opening balance is everything before the start date, from 1900-01-01 (`FIRST` L12080). Revised 2026-12-07 by B4 (user, 2026-12-01; `docs/reviews/2026-12-01-prototype-v136-and-manuals.md`) and the §5d default (any dates of one fiscal year), slice 18a: V136 `renderBC` L12813 takes any two dates |
| Status | Draft |
| Enforced by | UC-FIN-001 (main flow, E1; TC-FIN-001-11..13: a range cut in two months, one day, from the 2nd of January), revised 2026-12-07 (slice 18a) |
| Related / Conflicts | BR-FIN-001, BR-FIN-007, BR-REP-001. The prototype opened with everything since 1900 and took any two dates; the year reset is the decision of 2026-11-19, and BR-FIN-007 (Confirmed) still holds: a range never crosses a year end. Whole months (2026-11-18) gave way to any dates with slice 18a |
| Last reviewed | 2026-12-07 (revised for slice 18a: any dates of one fiscal year); 2026-11-19 |
### BR-FIN-004: Income statement
| Field | Value |
|---|---|
| Statement | Net sales are the credits of family 41 less the discount accounts 4110105 and 4110205; gross profit is net sales less family 5; the result before ISR is the operating result plus family 42 and 6130102 minus 6130101; no ISR is computed. |
| Source | Prototype `renderER` L12181, `resultRows` L12162, `finance` L12109-12119, note L12184. Two other views estimate ISR (L3339, L4481) but are overridden. Answered on the Decisiones page: a-28 a (2026-12-02) |
| Status | Draft |
| Enforced by | UC-FIN-004 (main flow, the sections table); UC-REP-002 (the same sections by dimension, its totals equal to UC-FIN-004's: BR-REP-005; TC-REP-002-03), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01: the screen shows what the API answers); UC-REP-003 (`results`: the sections to a date, equal to UC-FIN-004 at a month's end; TC-REP-003-02), UC-REP-005 (`years`, `kpis`; TC-REP-005-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-REP-007 (the sections of each month to the date, which add up to UC-FIN-004's: BR-REP-011; TC-REP-007-01, TC-REP-007-02), designed 2026-12-01 (slice 11b); backend built 2026-12-01 (`rep.MonthlyResultsApiTest`); web 2026-12-01 (TC-REP-003-12, TC-REP-005-07); UC-FIN-004's comparative column, computed by the same sections (BR-FIN-010; TC-FIN-004-07), designed 2026-12-07 (slice 18a); UC-REP-016 (the rows and the budget lines by the same sections, the actual's totals equal to UC-FIN-004's; TC-REP-016-02), UC-REP-005 and UC-REP-007 (the budget's net sales and result cut by the same sections, BR-REP-021), designed 2026-12-08 (slice 18d); UC-REP-008, UC-REP-009 (the range's sections) and UC-REP-018 (the matrix's "Total" equals them, BR-REP-023), designed 2026-12-08 (slice 18b) |
| Related / Conflicts | BR-FIN-006, BR-FIN-010, BR-TAX-005 |
| Last reviewed | 2026-12-08 (slice 18d: Enforced by, UC-REP-016); 2026-12-07 (slice 18a designed: Enforced by, the comparative); 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-12-01 (slice 11b built: Enforced by); 2026-12-01 (slice 11b designed: Enforced by); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by); 2026-11-19 |
### BR-FIN-005: Balance sheet
| Field | Value |
|---|---|
| Statement | The balance sheet groups accounts into current assets (11), non-current assets (12-13), current liabilities (21), non-current liabilities (22-23) and equity (3), adds the year-to-date result as "resultado del ejercicio no trasladado", and flags any difference between assets and liabilities plus equity plus result. |
| Source | Prototype `renderBG` L12190, result L12192-12195, check L12212-12216. Statements are marked "PRELIMINAR — no habilitado" (L12154, L12161) and cite NIC 1 and NIIF 18 from 2027 |
| Status | Draft |
| Enforced by | UC-FIN-005 (main flow); UC-REP-003 (`liquidity`: groups 11 and 21 and row 113 as the balance sheet's; TC-REP-003-03), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-FIN-005's comparative column, computed by the same groups (BR-FIN-010; TC-FIN-005-08), designed 2026-12-07 (slice 18a); UC-REP-009 (`position`: the balance sheet's totals at the range's end, BR-REP-013), designed 2026-12-08 (slice 18b) |
| Related / Conflicts | BR-FIN-010, BR-REP-001. Which accounting framework applies in Guatemala (NIIF for SMEs or full NIIF) is not researched: pending |
| Last reviewed | 2026-12-07 (slice 18a designed: Enforced by, the comparative); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-19 |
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
| Enforced by | UC-FIN-001 (TC-FIN-001-04), UC-FIN-003 (TC-FIN-003-04; E2: a range is one fiscal year), UC-FIN-004 (the range is one year), UC-FIN-005 (TC-FIN-005-03), UC-FIN-006 (the opening); UC-REP-002 (E1: the range is one fiscal year; TC-REP-002-06), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01: the screen shows what the API answers); UC-REP-003 (the result from January 1 of the date's year, the groups 11, 113 and 21 carrying every year; TC-REP-003-03), UC-REP-005 (each year's figures; TC-REP-005-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-REP-007 (the months of the date's year only, from January; TC-REP-007-01), designed 2026-12-01 (slice 11b); backend built 2026-12-01 (`rep.MonthlyResultsApiTest`); web 2026-12-01 (TC-REP-003-12, TC-REP-005-07); UC-FIN-001 (E1: any dates, still one fiscal year), UC-FIN-010 (E1: one fiscal year; TC-FIN-010-04, the year reset of each block's opening), UC-FIN-004 and UC-FIN-005 (each comparative column inside its own fiscal year, BR-FIN-010), designed 2026-12-07 (slice 18a); UC-REP-016 (E2: the range is months of one fiscal year; TC-REP-016-07), designed 2026-12-08 (slice 18d); UC-REP-008, UC-REP-009 and UC-REP-018 (one fiscal year, the balances carried; BR-REP-024), designed 2026-12-08 (slice 18b) |
| Related / Conflicts | BR-FIN-003, BR-FIN-005, BR-FIN-006, BR-FIN-010, BR-FIN-011, BR-TAX-014 (the fiscal year is the calendar year). A real closing entry, if the accountant wants one in the books, is a later use case and must not change these reports' answers; the user decided 2026-12-01 to build it as its own increment after the foundations, its procedure pending the CPA (`docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, 4a) |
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
