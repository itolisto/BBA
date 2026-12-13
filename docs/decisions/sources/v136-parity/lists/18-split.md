# Increment 18 "reports" split into slices (draft for approval, 2026-12-07)

Track T6 (read side). The whole increment has these ids (plan §5e): UC-FIN-010..014, UC-REP-008..024, BR-FIN-010..014 and
BR-REP-012..029. Each slice below takes a sub-range.

Two things are left out of 18:
- **Customer profitability** moves to after payroll (c-116 b). Its design is already answered (c-115 b): a cost centre per customer,
  allocated administrative expenses, and a margin light at 18 % and 10 %. UC-REP-018..019 and BR-REP-023..024 are kept for it.
- **Account inactivation** (c-109 c) is a ledger write, so it belongs to T1.

**What the reports need from T1's inactivation**, for T1's list. Today no report filters by `account.status` (`FinData.kt:60-102`), and
the ledger's account picker keeps inactive accounts (`web/projects/areas/reporting/src/general-ledger/general-ledger-page.ts:122-131`).
So inactivation must:
- never delete or re-code an account;
- never touch `account_period_balance`;
- leave the status readable, so the reports can tag "Inactiva".

c-109 c lets a result account be inactivated with a balance, and the copy exemptions of BR-JRN-015 and BR-JRN-016 can still put lines on
an inactive account. That account keeps appearing in the year's trial balance, ledger and statements. A balance-sheet account's "zero
balance" must count every dated line, later dates included, or its ledger can end with a balance on an inactive account.

Two notes for later slices:
- **Budgets (18c):** a new budget is not asked of an inactive account, but an approved one stays.
- **Activity map (18e):** an inactive account keeps its activity.

**13 (c-75 a):** a document of a closed month is voided in the current month. Its original and its reversal then fall in different
months and in different comparative columns. That is BR-FIN-001 as 12e keeps it, not a change to it.

## Slices, in dependency order

**18a: the books and the statements over what is built (M; UC-FIN-010; BR-FIN-010..011).** It delivers:
- the general ledger for every account or a range of codes, as a new use case and endpoint;
- the trial balance over any dates of one fiscal year (UC-FIN-001 and Draft BR-FIN-003 revised by B4, 2026-12-01, and §5d);
- a comparative column with its variation on the income statement and the balance sheet (c-44 c, c-113 a; UC-FIN-004 and UC-FIN-005
  revised).

It is made of pure reads in `reporting.fin`, with no migration, permission or error code. It shares `UseCase-FIN.md`, `BR-FIN.md`,
`FinData.kt` and `Books.kt` with T1: 12e adds the partner to the ledger, and 22 adds the closing entry and rewords BR-FIN-007 (c-56 a). So
18a merges after 12e or rebases on it, and 22 must keep its CI entry out of the result's sums. Full list: `lists/18a.md`.

**18b: Panel de Control and Gerencia (S-M; UC-REP-008..009; BR-REP-012..013).**
- Two pages of their own, as V136 has them (c-117 a), each figure read from the source Inicio uses: `rep.KeyFigures`, the statements'
  cuts and the subledger totals. No debt ratio: that was option c.
- What they add to Inicio:
  - the balance sheet's totals of assets, liabilities and equity at a date;
  - for Gerencia, the interpretation of each indicator by its level (text in the web) and a print.
- **Question for 18b's list: the Panel's "eventos críticos".** The user left the audit log's critical-events count out on 2026-11-30
  (`UseCase-REP.md:257`), and c-117 a says each figure comes from Inicio's sources, which do not count audit events. If it comes back, it
  needs `audit.read` and a revision of BR-REP-008.
- The slice supersedes the parity rows "merged into Inicio" (`UseCase-REP.md:251`, `:266`).
- Its two menu entries wait for `track/ui-v136` stage 2's menu model. No table and no serial-core touch.
- It is placed before budgets because it is a pure read of what is built. Budgets come third: they add a table and touch the approval
  engine.

**18c: budgets, entry and approval (L; UC-REP-010..015; BR-REP-014..019).**
- What c-46 b, c-110 b and c-111 b ask:
  - an annual amount per budgetable account (BR-COA-004) and fiscal year;
  - twelve equal parts by default, editable month by month, which must add up to the annual amount;
  - each version is approved by another person and then frozen;
  - a change is a new version, approved again, and the original and the modified version are both shown.
- **These are T6's first tables:** a version, its lines and their months, under RLS. With REP ids the owner is `reporting`, which then
  writes its own tables. That needs a note in `backend/CLAUDE.md` ("`reporting` only reads the modules below it") and in ADR-0013 ("the
  top, read-only module"). The alternative is to put them in `ledger` with T1's ids. The user chooses at 18c's list.
- **The approval is a new subject type of the approval engine.** That amends ADR-0017 and touches the serial core, so the advisor goes
  first and the order is set against T1. T7's read-only screen of approval plans (c-133 a) then lists the new plan.
- **c-110 b puts the annual amount on the account card**, which is T1's UC-COA screen. Recommended: the card shows the approved amount read
  only and links to "Presupuestos", so a budget changes only through a version.
- New permission codes in the REP section, for example `budget.read`, `budget.prepare` and `budget.approve`.

**18d: budget against actual (M; UC-REP-016..017; BR-REP-020..022).** c-112 b asks for three displays:
- the report "Presupuesto y ejecución": per account and month, the budget, the actual and the variation in Q and in %;
- the board's tile "Presupuesto ingresos" with its variation (UC-REP-005 revised);
- a budget series on the monthly chart (UC-REP-007 and BR-REP-011 revised).

"Actual" is `StatementService.income` month by month, so it equals UC-FIN-004 to the cent. There is no light on Inicio, which was
option c. Who sees budget figures is a revision of BR-REP-008. 18d depends on 18c.

**18e: the cash-flow statement (M; UC-FIN-011..013; BR-FIN-012..014; BR-TRE-001 revised).**
- c-114 a: two screens on the same cash. The statement by activity and month sits with the financial statements; the planning is T3's.
  Both read Inicio's "Caja y bancos": the CASH role's account and every bank account's ledger account (`UseCase-REP.md:89`).
- **Provisional on a-67 (unanswered)**, drafted on its recommendation (a): the direct method, each cash line taking the activity of its
  counterpart account from a table Accounting maintains. Draft BR-TRE-001 (the prototype's classification by entry type and concept) is
  revised accordingly, marked provisional.
- **To settle with T3's list for increment 14:** c-90 c also maps each counterpart account, to a rubro. Recommended: one chain, account →
  rubro → activity, so the statement and the planning cannot classify the same cash two ways.
- Who owns the map is decided at 18e's list. The slice can start any time after 18a.

**18f: Centro de reportería (S, web only, no id).**
- A page of report cards filtered by permission (§5d; V136 `reportCenter` L5699-5712). It reads no data, so it has neither endpoint nor
  use case (`UseCase-REP.md:198`); it is recorded in UseCase-REP's parity and web sections.
- The cards come from the menu model (`track/ui-v136` stage 2) with their tags (Contabilidad, Financiero, Fiscal, Gerencial) and
  descriptions, each shown with its menu entry's permission.
- It goes last so the cards cover 18a..18e. Its cash-flow card opens 18e's statement, where V136's opens Treasury's dashboard.

**Spare:** UC-FIN-014, UC-REP-020..024, BR-REP-025..029.

## Order and parallelism

- 18a now, rebased on 12e.
- 18b alongside it; its web after `track/ui-v136` stage 2.
- 18c once its approval-engine change is cleared against T1; then 18d.
- 18e alongside 18c and 18d, once its map is agreed with T3.
- 18f last.

No slice of 18 posts, voids or closes a period. Only 18c touches the serial core: the approval engine.
