# T-FIN use-case lists (draft for approval, 2026-12-14)

Track T-FIN, branch `track/books-v270`, one slice **F1**. Its scope is the user's answer to N-49 and N-50 (`docs/decisions/register.md:524`: "both", with BR-FIN-016 (Draft) revised; review `docs/reviews/2026-12-13-prototype-v270.md:172,287-288`). F1 delivers dimension filters on the trial balance, the journal book and the balance sheet (the general ledger and the income statement have them since slice 18g), the 612* breakdown on the income statement, and the shared dimension aggregate that T-BUD's B1 reads (ADR-0029). A reversal already inherits its original's dimensions, so F1 has **no ledger work and nothing serial**. F1 is read-only: no migration, no table, no new permission or error code. Reference: V270 `astra-v46-libs-auditoria-js` L20789-20848. The provisional points are in section 8.

## F1: books by dimension, the 612* breakdown, the dimension aggregate

### What already exists (checked 2026-12-14)
- **BR-FIN-016 (Draft)** (`backend/rules/BR-FIN.md:130-138`) puts `regionId`, `branchId`, `costCenterId` and `businessLineId` on UC-FIN-003, UC-FIN-004, UC-FIN-006 and UC-FIN-010. Its "The balance sheet has no filter" was 18g Decision 3 (`register.md:1124`), which N-49 overturns.
- **Backend, built:** `reporting.fin.DimensionFilter` (`backend/modules/reporting/src/main/kotlin/com/bbacore/reporting/fin/DimensionFilter.kt:18-57`); `FinData.requireExists` (`FinData.kt:146`, 404 for another company's value); `FinData.balances(year, from, to, filter)` and `balancesBetween(from, to, filter)` (`FinData.kt:169-188`), over `FILTERED_BALANCES_SQL` (`FinData.kt:457-481`), which splits the prior years, the year before `from`, the range and the closing lines.
- **Backend, missing:** the trial balance calls the unfiltered `balancesBetween` (`Statements.kt:196`); the balance sheet the unfiltered `balances`, for the statement and its comparative (`Statements.kt:374,377`); the journal book has no filter (`Books.kt:131-194`), and its `totals` assume debits equal credits (`Books.kt:187,192`).
- **Found: a filtered reader after a closed year loses that year's result.** The closing entry zeroes each result account by dimension, but puts the net on the year-result account in a line with no dimension (`ledger/.../per/YearClose.kt:488-497`, `PostingLine(account, debit, credit)`). A filter never matches a line with no value (`DimensionFilter.kt:14-16`). So with the closing counted, which is what `withClosing`/`withClosingBefore` do (`FinData.kt:64-72`; `Statements.kt:402,457`), the filtered prior years' result is zero, and the profit sits on a line the filter drops. This affects the built filtered changes in equity (18g, UC-FIN-006 opening), and would affect the new balance sheet and trial balance. It was read, not run: TC-FIN-006-06 has no closed year.
- **No reader groups account × cost centre × business line × month.** `rep/ResultsByDimension.kt:266-272` (UC-REP-002) and `rep/BusinessLineMatrix.kt:315-318` (UC-REP-018) group one dimension over families 4-6; the budget's actual reads the stored balances (`BudgetExecution.kt:229-261`).
- **Web:** `bba-dimension-filter` (`web/projects/areas/reporting/src/shared/dimension-filter.ts`) sits only on the income statement, the general ledger and the changes in equity. The pages `trial-balance/`, `journal-book/` and `balance-sheet/` have none.
- **The reversal already copies the dimensions:**
  - `JournalService.reverse` copies `branch_id`, `cost_center_id`, `business_line_id` and `project_id` onto the mirror lines (`backend/modules/ledger/src/main/kotlin/com/bbacore/ledger/jrn/JournalService.kt:449-461`). Every void runs through it, documents' (`Postings.voidFor`) and year closes' (`per/YearClose.kt:364`) included; the insert at `:919` is the ordinary posting.
  - The last `journal_entry_void_only` refuses a reversal that differs in any of the four (`db/migrations/V20261209000700__jrn_posting_date.sql:176-185`), and a trigger sets `closing` on a reversal's lines (`V20261212075100__jrn_year_close.sql:54-55`).
  - BR-JRN-013; TC-JRN-004-19 and TC-JRN-004-20 (`JournalDimensionApiTest.kt:275,315`); built 2026-11-20 (`V20261120170200__jrn_line_dimensions.sql:16-17`). **No change to `ledger`'s write path.**
- **The 612* breakdown in V270** (`integration` L20827-20832, called from `renderER` L20941): a `<details>` "Ver cuentas de gastos de operación" with "N.º de cuenta", "Descripción de la cuenta" and "Gasto del período" (debit − credit), over the posting accounts starting `612` with a debit or a credit in the range; shown only under a filter or the payroll practice book. Ours lists level 5 (`6120101`) and the named row "Gastos de operación (612)" (BR-FIN-017), so the 58 posting accounts under 612 (`db/seeds/data/chart_of_accounts_v41.csv`) never show. Permission: `report.read`.
- **Volume** (`reporting/src/test/.../fin/ReportPlanTest.kt` on `RepVolume`, 720 000 lines):
  - ADR-0015's follow-up (`docs/adr/0015-dimensions-on-journal-lines.md:73`): no `journal_entry_line_result_idx`; one dimension's year read 55-71 ms, accepted; a month 3.8-6.2 ms (`backend/usecase/UseCase-REP.md:47-60`).
  - 18g's filtered statements took 17-30 ms, and the changes in equity by region 81 ms, recorded and not asserted. The parked index stays T-BUD's (`docs/decisions/pending.md:33`).

### 1. Entities
- **Owner and tables:** `reporting`, package `reporting.fin`; no table, migration, guard or lock. Each read is one `REPEATABLE READ` snapshot. Audit: `report.export` only, whose `after` already carries the parameters, the filters included.
- **The shared aggregate:** class `reporting.fin.DimensionActuals` (internal `@Component`; `BudgetExecution` already reads `FinData` across packages), with `fun cells(year: Int, fromMonth: Int, toMonth: Int, families: Set<String>? = null, filter: DimensionFilter = DimensionFilter.NONE): List<DimensionCell>`, where `DimensionCell(accountId, costCenterId: UUID?, businessLineId: UUID?, month, debit, credit, closingDebit, closingCredit)` is in cents.
  - **SQL:** one statement over `journal_entry_line l`, joined to `accounting_period p` on `l.period_id` and to `account a`; it filters `p.year`, the months, `a.family = ANY(:families)` and `filter.conditions()`, and groups by `l.account_id, l.cost_center_id, l.business_line_id, p.month`.
  - **Sums:** debit and credit `FILTER (WHERE NOT l.closing)`, the closing pair `FILTER (WHERE l.closing)`: the balance trigger's and `account_period_balance_drift`'s own sums (`V20261212075100__jrn_year_close.sql:72-84,105-108`).
  - **What counts:** posted and voided entries alike (BR-FIN-001). A null cost centre or business line is its own cell, which the web labels "Sin asignar" (BR-DIM-002). The account's direction is the caller's (BR-REP-014, T-BUD).
  - **Choosing cells:** the filter never selects a null cell (`DimensionFilter.kt:14-16`), so a caller that needs "Sin asignar" picks it from the returned grid. An optional `accountIds` parameter may be added if B1's document warning needs a few cells (T-BUD's call).
  - **Not used by the statements' filters,** which stay on `FILTERED_BALANCES_SQL` because they take a region, a branch and any dates. ADR-0029:70 ("T-FIN's filters read the same aggregate") holds for the source, the journal lines, not for the class.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-FIN-001 (rev.) | Trial balance by dimension: opening, movements, closing and "Cierre" of the matching lines; `filtered: true` | `GET /api/v1/reports/trial-balance` + `regionId`, `branchId`, `costCenterId`, `businessLineId` (CSV alike) | `report.read` | BR-FIN-016 (rev.), BR-FIN-003 (rev.), BR-FIN-001, BR-FIN-007, BR-FIN-015 |
| UC-FIN-002 (rev.) | Journal book by dimension: entries with a matching line, showing those lines; the matching lines' totals | `GET /api/v1/reports/journal-book` + the four (CSV alike; cursor bound to the filter) | `report.read` | BR-FIN-016 (rev.), BR-FIN-001 |
| UC-FIN-005 (rev.) | Balance sheet by dimension, comparative filtered alike; `filtered: true` | `GET /api/v1/reports/balance-sheet` + the four (CSV alike) | `report.read` | BR-FIN-016 (rev.), BR-FIN-005 (rev.), BR-FIN-007, BR-FIN-010, BR-FIN-015 |
| UC-FIN-006 (rev.) | Changes in equity by dimension after a closed year: the closing lines left out under a filter (the fix above) | existing | `report.read` | BR-FIN-016 (rev.), BR-FIN-015 (rev.), BR-FIN-007 |
| UC-FIN-004 (rev.) | Income statement: `operatingExpenseAccounts`, the 612* posting accounts with movement, filtered with the statement | existing | `report.read` | BR-FIN-019, BR-FIN-017, BR-FIN-016 |

- **Error flows:** the existing ones. Another company's value answers `404 RESOURCE_NOT_FOUND`, a value that is not an id `400 QUERY_PARAM_INVALID`, a cursor reused under another filter `CURSOR_INVALID`.
- **Ids not used:** UC-FIN-015..019, since the aggregate has no endpoint and so is not a use case. UC-JRN-004 is unchanged: BR-JRN-013 and its two tests already hold.
- **Test cases:** api TC-FIN-001-14, TC-FIN-002-11 and TC-FIN-005-11 (the filtered figures; another company's value; the unfiltered answer the same to the cent; for the trial balance and the balance sheet, a closed prior year whose result for the value still shows), TC-FIN-006-07 (the same closed year in the filtered changes in equity) and TC-FIN-004-15 (the breakdown adds up to the posting accounts of `OPERATING_612`, filtered alike); e2e TC-FIN-001-15, TC-FIN-002-12, TC-FIN-005-12 and TC-FIN-004-16.

### 3. Rules (through `add-business-rule`)
- **BR-FIN-016 (Draft) revised** (N-49, `register.md:524`): the trial balance, the journal book and the balance sheet join the readers; "The balance sheet has no filter" is struck, reversing 18g Decision 3 by the later answer; a filtered journal book lists the entries with a matching line and shows only those lines.
- **BR-FIN-003 and BR-FIN-005 (Draft) revised** (N-49): under a filter the checks and `difference`/`balanced` are still answered, and the web shows no mismatch warning, since the other dimensions' lines are absent by design.
- **BR-FIN-015 (Draft) revised** (N-49; the fix above): under a dimension filter the closing lines are left out on both sides, and the years before open by computation (BR-FIN-007, Confirmed, unchanged), because the year-result line carries no dimension. An unfiltered reader is unchanged.
- **BR-FIN-018 (new, Draft): the actual by dimension** (ADR-0029, accepted 2026-12-14). The journal lines by account × cost centre × business line × month, posted and voided alike; a line with no value of a dimension goes to that dimension's unassigned cell. For every account and period the cells sum to `account_period_balance`'s `debit`, `credit`, `closing_debit` and `closing_credit`, the closing lines apart on both sides. No balance is stored per dimension.
- **BR-FIN-019 (new, Draft): the 612* breakdown** (N-50; V270 L20827-20832). One row per posting account whose code starts `612` with a debit or a credit in the range (code, name, debit − credit); the rows add up to the posting part of `OPERATING_612`.
- **BR-FIN-020 and BR-FIN-021:** spare.

### 4. Design
- **Closing under a filter** (BR-FIN-015 rev.): the filtered readers use the operations parts of `PostingBalance` and drop `priorClosing`, `yearBeforeClosing` and `rangeClosing`. The changes in equity's filtered opening is fixed the same way.
- **Trial balance:** `balancesBetween(from, to, filter)`. Under a filter, "Resultados de ejercicios anteriores" is computed from the matching result lines, and the "Cierre" columns are empty.
- **Balance sheet:** `balances(asOf.year, 1, month, filter)` for the statement and its comparative. Its "Resultado del ejercicio" equals the filtered UC-FIN-004 from January to `asOf` (TC-FIN-005-11).
- **Journal book:** the page reads the matching lines by keyset on `(entry_date, posting_seq)` (both on the line), `DISTINCT` per entry, then those entries with their matching lines. `totals` holds the matching lines' debit and credit apart; the CSV counts the matching lines against `FIN_EXPORT_TOO_LARGE`; the cursor's scope adds `filter.scope()`.
- **612* breakdown:** taken from the posting balances the statement already reads, so no new SQL; no comparative column; the CSV appends the block.
- **Web** (area `reporting`; no menu change, nothing in `rail.ts`):
  - `bba-dimension-filter` on the three pages, with the URL's `region`, `sucursal`, `centro` and `linea`;
  - the existing filtered-figures banner replaces "ADVERTENCIA: EXISTE DESCUADRE", "DIFERENCIA DE CUADRE" and the journal book's per-entry mismatch;
  - on the income statement, a collapsed `<details>` "Ver cuentas de gastos de operación" with "N.º de cuenta", "Descripción de la cuenta" and "Gasto del período"; Spanish keys under `reporting.*`.
- **Volume** (`ReportPlanTest`, recorded and not asserted past 60 ms, as on 2026-11-30 and in 18g; no index proposed; the figures go to `UseCase-FIN.md` "Entities"): the aggregate's year (families 1-6, then 4-6) and a month; the filtered trial balance (a year, one business line); the balance sheet (December, one region, with its comparative, reading every year up to `asOf`); the journal book's first page (a year, one cost centre).

### 5. Stages (each ends green on `scripts/verify.sh`)
1. **F1-1, the aggregate (backend only). Merges first; T-BUD's B1 rebases on it.** `DimensionActuals`, BR-FIN-018 (Draft, so `scripts/contract-check.py:8` asks for no enforcing use case; its "Enforced by" names the class and its test), its `ReportPlanTest` figures, and `fin.DimensionActualsTest`, with tests named after BR-FIN-018. Over lines with and without each dimension, a void, a later-dated reversal (BR-JRN-019) and a year close with its void, the test checks that the cells sum to the four columns of `account_period_balance` per account and period, that one cost centre's cells equal `FinData.balancesBetween(…, filter)` for it, and that tenant B sees none of A's.
2. **F1-2, the filters and the breakdown (backend).**
   - UC-FIN-001, UC-FIN-002 and UC-FIN-005 filtered; the closed-year fix on UC-FIN-006; the breakdown on UC-FIN-004. BR-FIN-016, BR-FIN-015, BR-FIN-003 and BR-FIN-005 revised; BR-FIN-019 added.
   - api tests in `fin.DimensionBooksApiTest` and `fin.ReportApiTest`; the filtered figures in `ReportPlanTest`; `backend/openapi.json` regenerated.
   - `UseCase-FIN.md`: the parity rows, the stale bullets "Filters by dimension" and "Dimensions on the books" (`UseCase-FIN.md:25-26`), and the Implementation Status.
3. **F1-3, the web.** The three pages' filters, the 612* block and the doc comment of `dimension-filter.ts`. `scripts/verify.sh --e2e` with `web/e2e/fin.reports.spec.ts`: the new TC-FIN-001-15, -002-12, -005-12 and -004-16, with the existing TC-FIN-001-01, -002-01, -004-01, -004-14 and -005-01 still passing. No seed or demo count moves.

### 6. Touches the serial core and other tracks
- **Serial core:** none. The reversal is built; no posting, void, close, guard or shared constraint is touched. The merges are reads, with none of the money, posting, void, RLS or migration triggers for the advisor.
- **T-BUD:** B1 reads `DimensionActuals`, adds the direction, the budget cells and the index measurement, and revises BR-REP-020 to cite BR-FIN-018. The two tracks share `reporting` (F1 writes only `reporting.fin`, T-BUD `reporting.rep`) and `ReportPlanTest.kt` (each adds its own methods; F1 merges first).

### 7. Conflicts
None new. BR-FIN-007 (Confirmed) is unchanged: the year reset holds under a filter. Open conflict #23 (BR-FIN-007 × BR-FIN-015, `backend/rules/README.md:46`): under a filter the closing lines are left out and the years open by computation, which is what BR-FIN-007 itself says, so the BR-FIN-015 (Draft) revision adds no new contradiction. Unfiltered readers keep BR-FIN-015 as it is.

### 8. Taken provisionally (Claude's, provisional, V270 build plan)
- All four filters on the three new readers, not only V270's line and centre (`accountingFilters` L20821-20826), as 18g Decision 2 did.
- Under a filter the checks stay in the answer and the web shows the banner. V270 warns of a mismatch (L20970-20973, L20992, L21021).
- The filtered journal book shows only the entries with a matching line and only their matching lines, as V270 does (`filteredRows` L20802-20812, `journalRecords` L20995). Its totals need not be equal.
- The 612* breakdown is always available, collapsed, where V270 shows it only under a filter (L20941). It has no comparative column; the CSV carries it.
- Under a filter the closing lines are left out and the prior years' result is computed (BR-FIN-015 rev.). This fixes the 18g changes in equity too. The alternative, giving the closing's year-result line dimensions, would touch the ledger's posting of the close (serial).
- ADR-0029:70 ("T-FIN's filters read the same aggregate") is read as "the same source, the journal lines": the statements' filters keep `FILTERED_BALANCES_SQL`, and only the budget reads `DimensionActuals`.
- The aggregate's tests are named after BR-FIN-018, since it has no use case. F1 records its volume and asserts nothing; the index stays T-BUD's (`pending.md:33`).

### 9. What the user decides
Nothing: every point is a small call, listed in section 8.

### 10. V270 parity notes
- **Left out:** the payroll practice journal merged into the books (`includePayroll`, `bookDocuments`, "Libro de consulta"; L20791-20797, L20823, L20836-20846). It is demo-only.
- **Same result:** V270 rebuilds a reversal's dimensions from its original at read time (L20808-20810). Ours stores them when the reversal posts, and the database guards them.
- **Deliberate:** V270 matches a value by its id, code or legacy code (`aliasSet` L20798-20801), ours by id; V270 shows the scope as header text (`scopeLabel` L20817-20820), ours the filter bar and the banner.
