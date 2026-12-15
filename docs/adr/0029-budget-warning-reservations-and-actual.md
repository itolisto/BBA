# ADR-0029: Budgets of V270: the documents' warning, the reservations and the actual by dimension, with no change to the module order

- **Status:** Accepted 2026-12-14 (the user, in chat: "Accept"; open points 1 to 3 answered the same day, point 4 still open)
- **Date:** 2026-12-14
- **Deciders:** Mauricio Flores
- **Builds on:** 18c Decision 1 (`reporting` owns the budget tables, which feed no posting; it stands after V270 R-24), ADR-0013 (the module order), ADR-0015 (dimensions on the journal lines; its follow-up of 2026-11-30 settled statements by dimension as an aggregate over the lines, with no stored balance per dimension and no `journal_entry_line_result_idx`). It amends none of them.

## Context

V270's budgets (`docs/reviews/2026-12-13-prototype-v270.md` §2.1) are rows of account × cost centre × business line with twelve months, and they **control spending** in two ways: the expense form reserves an amount, posts the expense with a `presupuestoRef` and settles the reservation (`directExpense`, V270 L31541-31571); and, in the browser, `guardJournal` (V270 L10850, L32369) calls `checkSpending` before an entry is stored, which in the default "closed" mode refuses an expense line over its month's limit or with no allocation, POS cost lines included (V270 L15125, L30216).

The user decided against blocking (round 2, 2026-12-13, `docs/decisions/register.md` "V270"):

- **R-24, warn on documents:** purchase orders, supplier invoices and expenses show the available budget and a warning and never block; nothing posts or refuses because of a budget. 18c Decision 1 stands for posting.
- **R-25:** rows by account × cost centre × business line. **R-26:** families 1 to 6. **R-27:** negative months. **R-31:** years from the current −3 to +5.
- **N-28:** manual reservations as V270 (reserve, release, settle by reference). **N-27:** the policy is a warning threshold per year, never a closed mode. **N-26:** execution with Autorizado, Real, Comprometido, Disponible and % used, by group and by account × line × centre.
- **R-30:** closed months keep the amount in force (BR-REP-018 stands); an open month may not go below spent plus reserved.

The forces:

- **The module order.** `reporting` is the top module: it reads every module below it and writes only its own budget tables (`backend/CLAUDE.md`, "Modules"). The documents V270 warns on all belong to `purchasing`, below it: purchase orders, supplier invoices, expense reports and petty-cash vouchers. A lower module needing something from above declares an interface in its own `api` that the upper module implements (`backend/CLAUDE.md`); `app` wires nothing by hand (it scans every package).
- **The web's order.** Areas never import each other; data from another area comes through `@bba/api` (`web/CLAUDE.md`). The ledger's account card already shows the budget in force from `RepApi` (`web/projects/areas/ledger/src/chart/account-card.ts`), hidden without `budget.read`.
- **What the documents carry.** A supplier invoice line has an `account_id` for every kind but inventory, and the invoice a cost centre and a business line. An expense report and a petty-cash voucher carry account, cost centre and business line on the line. **A purchase-order line has no account** (`kind` INVENTARIO, ACTIVO_FIJO or GASTO, a product for inventory, a description otherwise) and the order has a cost centre but no business line.
- **The actual.** Today's budget against actual (UC-REP-016, BR-REP-020) reads `account_period_balance`, keyed by account and period, with no dimension. The journal lines carry four nullable dimensions (branch, cost centre, business line, project; ADR-0015), required only where an account's `require_*` flag is set (in the demo only `411010101` and `511010101`), so most expense lines carry no cost centre or business line.
- **Volume.** `ReportPlanTest` (720 000 lines, three years of a busy tenant) measured the result by dimension, the same shape of read: a month 3.8 to 6.2 ms; a year 55 to 71 ms on the planner's own sequential scan, over the 60 ms budget, which the user accepted on 2026-11-30 (ADR-0015's follow-up; `backend/usecase/UseCase-REP.md`, "Volume plan"). The parked `journal_entry_line_result_idx` read the year in 28 to 33 ms, with no measurable posting cost. The exact budget read (families 1 to 6 × centre × line × month) is **not measured yet**.

## Options considered

**Where the warning is computed**

1. **A `reporting` read the web composes into the document's screen.** The purchasing screen asks `reporting` for the available budget of the cells its lines touch and shows the hint and the warning. Cost: the warning lives only in the web; an API client posting a document sees none (acceptable: it never blocks).
2. **A port: an interface in `purchasing.api` that `reporting` implements**, so the document's own responses carry the figure. Cost: a dependency from below for a read the web can make itself, and every purchasing response pays a budget read; it earns its keep only if a lower module had to store a budget fact, which warn-only does not need.
3. **Move the budget tables down** (into `ledger` or `org`) so the documents read them directly. Cost: it reverses 18c Decision 1's ownership, moves 18c's and 18d's tables, services and tests, and still buys nothing a read does not.

**Where the actual by dimension comes from**

1. **An aggregate over the journal lines** by account × cost centre × business line × month, as the result by dimension does. Cost: the year's read sits near the 60 ms budget without an index.
2. **A stored balance per dimension combination**, kept by the posting path. Cost: an upsert on every posted line (ledger-core work, one track at a time, ahead of T-BUD and T-FIN), combinations that multiply with T-FIN's filters, and a reversal of ADR-0015's follow-up.

## Decision

**Option 1 for the warning and option 1 for the actual. The module order does not change, and nothing on the posting path changes.**

- **Nothing posts or refuses because of a budget.** V270's closed mode, `guardJournal`'s `checkSpending` and the `presupuestoRef` on the entry are **not ported**. The year's policy is a warning threshold (N-27).
- **The available budget is a `reporting` read.** For a fiscal year it answers, per cell (account × cost centre × business line × month), the amount in force, the actual, the committed (open reservations), the available (in force − actual − committed), the % used and the state against the year's threshold (Disponible, Alerta, Agotado, Sobregirado, Sin asignación). The documents' screens ask for the cells their lines touch; the execution report (N-26, UC-REP-016 revised) reads the same figures for the whole year.
- **The documents' warning is the web's.** The screens of the purchase order, the supplier invoice, the expense report and the petty-cash voucher show, beside a line whose account has a budget row, the available budget of its cell, and a warning when the line would take the cell past its threshold or below zero. The document saves, is approved and posts exactly as today. Nothing about the warning is stored on the document. **A line's cell is the account and dimensions it will post to, as `purchasing` resolves them**: an INVENTARIO line posts to its item's inventory account with the item's business line, else the document's (`SupplierInvoiceService`, BR-DIM-002 as revised); a GASTO or ACTIVO_FIJO line to the account chosen on it (for ACTIVO_FIJO an asset class's account, BR-AST-007). Where a document's response does not carry a line's resolved account and dimensions, T-BUD's list adds them to `purchasing`'s response; the web never copies the posting's rule.
- **Reservations live in `reporting`** (N-28): a reservation names a cell, an amount and, optionally, a document below (`purchasing`'s type and id). It is reserved, then released by a person, or **settled while the document it names is posted and not voided** (a voided document puts the reservation back to counting as committed, until a person releases it), derived on read from the document's state, never written back by the document's posting. *Widened 2026-12-14 (the user, the T-BUD list's B3 decision): a reservation may also name a purchase order; it counts its amount less the posted invoices billing that order in the cell, and is settled when the order is fully invoiced.* A settled reservation stops counting as committed, since the posted document is in the actual, so nothing counts twice; one that names no document counts until it is released. `reporting` reads the documents' state through the modules' `api`, as it reads everything below it.
- **The actual is the aggregate over the journal lines**, posted and voided entries alike (BR-FIN-001), each account in its own direction (BR-REP-014). Lines with no cost centre or no business line count under "Sin asignar" for that dimension. **Invariant:** for every account and month, the cells, "Sin asignar" included, sum to the account's movement in `account_period_balance`, with the year-end closing entries treated the same way on both sides. A test proves it. There is **no stored balance per dimension**.
- **The index stays a user decision.** T-BUD measures the exact statement in `ReportPlanTest` (the year by account × centre × line × month over families 1 to 6, with and without the parked index, which then needs the `closing` column to stay index-only). If the year's read fails the 60 ms budget, the index goes to the user, because ADR-0015's follow-up recorded "no `journal_entry_line_result_idx`" and applying it would reverse that.
- **R-30's floor is a check at the moment of approval.** When a reduction or a segment is approved, an open month of the current or a future year may not go below its actual plus its committed at that moment (past years load freely: register "R-30 × R-31 × N-25"). A posting after the approval may take the cell below its amount. That is harmless, since nothing blocks, and the execution report shows it as Sobregirado.

## Open points (1 to 3 answered by the user on 2026-12-14, register "ADR-0029 op. 1-3")

1. **The purchase order's hint.** R-24 names purchase orders, but an order line has no account and an order no business line. Options: (a) add an account to the order's GASTO and ACTIVO_FIJO lines (chosen, as on the invoice) and a business line to the order, an INVENTARIO line taking its item's inventory account and business line as the invoice posts it; (b) leave orders without the hint until a purchasing rework; (c) show orders a cost centre's total only. Claude recommends (a): it keeps R-24 whole, and the invoice raised from the order can copy both values. **The user: (a).**
2. **Who sees the warning.** `budget.read` is held by ADMIN, CONTADOR, FIN_GER and AUDITOR, not by the people who write purchasing documents. Options: (a) a new code that reads only a cell's available budget and state, given to the profiles that create the documents; (b) give those profiles `budget.read`, which shows them the whole budget. Claude recommends (a). **The user: (a).**
3. **"Sin asignar" in the budget.** Options: (a) a budget row may leave cost centre or business line empty, so a budget can match the actual that carries none (the row's key allows empty dimensions, held unique by an index that treats empty as equal); (b) every budgetable account requires both dimensions on its lines (`require_*`), so the actual is fully assigned from then on, and earlier lines stay unassigned. Claude recommends (a): (b) changes how every document is entered for every account with a budget. **The user: (a).**
4. **The index**, still open: it goes to the user only if T-BUD's measurement fails the budget (above).

## Consequences

- **No module moves and nothing is wired in `app`.** The note in `backend/CLAUDE.md` changes from "its own budget tables (`budget_version`, `budget_line`)" to the budget tables T-BUD's list names (versions, lines, segments, reservations, the year's policy). This is the only edit to the module table, and the architecture test (`ModuleDependencyTest`) is unchanged. ADR-0013's note follows.
- **Rules (all Draft), revised through `add-business-rule` with T-BUD's list:**
  - BR-REP-014: the dimensions, families 1-6, negatives, the years;
  - BR-REP-015 and BR-REP-016: segments and their editors;
  - BR-REP-018: restated for segments and past years;
  - BR-REP-020: the actual now comes from the journal lines, by cell;
  - a new rule for the floor and one for the warning.
- **Use cases:** UC-REP-010..016, 023 and 024 are revised, and new ones are added for the available-budget read, segments, reservations, simulation and the year's policy. The purchasing screens' use cases gain an alternative flow for the warning (UC-PUR for orders, invoices, expense reports and vouchers). The purchase order gains its columns (open point 1, (a)) with T-BUD's list, written in `purchasing` and coordinated with that module's owner.
- **The 18c and 18d tables are reworked** in a migration of T-BUD's: `budget_line` gains the two dimensions, its key and guard change, and its checks drop "≥ 0" and the annual amount ≥ 1. The db-reviewer reviews it and the advisor sees it before the merge, since it touches approvals (BUDGET rounds).
- **T-BUD and T-FIN have no serial ledger work ahead of them.** T-FIN's filters read the same aggregate (BR-FIN-016 revised).
- **Approval subjects:** segments need one of their own, since `BUDGET`'s guard ties a round to a version. That is an ADR-0017 amendment in T-BUD's list.
- **Not ported, recorded:** V270's closed mode, its refusal at posting, `presupuestoRef` and the budget "approval key" (a plaintext password in the prototype, never copied).
- `docs/architecture/arquitectura-tecnica.md` (checked 2026-12-14): it says nothing of budgets controlling spending, but its §"Presupuestos y presupuesto contra lo real" (L213) says the budget against the actual reads "los saldos guardados de los meses", true of what is built today. It is revised at T-BUD's merge, when the actual moves to the journal lines, with its version line in `docs/status.md`.
- **Harder:** a document posted through the API without the screen gets no warning. Budget figures are only as dimensioned as the lines are; a budget row may leave a dimension empty to match (open point 3).
