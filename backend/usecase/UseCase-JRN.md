# UseCase-JRN

## Module Overview

The journal of a tenant: entries (partidas) posted by hand, listed and read, and voided by a reversal. An entry balances to the cent, uses posting accounts only and lives in an open accounting period (BR-JRN-001..004). Backend module `ledger`, package `ledger.jrn`, with the entry counter in module `numbering`; web area `ledger`.

Written so far (first ledger slice, designed 2026-11-17): UC-JRN-001..004. Since 2026-11-20 (roadmap increment 2, approved by the user) lines carry a branch, a cost centre, a business line and a project (ADR-0015, BR-JRN-013). The decisions below are defaults taken when the user answered "continue" to the plan, and are listed in "Open points" to confirm.

**Posting for other modules.** Treasury, purchasing, sales, payroll and the others post their entries through the same code as UC-JRN-001: `ledger.api.Postings` (ADR-0016), an in-process call in the caller's transaction (ADR-0013, rule 3), with their own origin and type and the document the entry belongs to. `Postings.voidFor` reverses a document's live entries the way UC-JRN-004 does, from the document's own void. Those use cases are written with their modules, since a use case needs an endpoint: the first is the bank movement (UC-TRE-007, UC-TRE-008, increment 6a). The checks, the codes and the SQL are those of UC-JRN-001 and UC-JRN-004; the codes' `line` is the line of the posting the module built, which its use case describes.

Not written yet, with where each belongs:

- Drafts, review and approval before posting: a journal approval plan, not designed (BR-JRN-006, BR-APR-001; UC-APR-001 shows the plans the engine runs since slice 23a, none for the journal). `journal.create`, `journal.review` and `journal.approve` wait for it.
- Folios and the legal format of the journal book and the general ledger: a later reporting slice, after the law on authorised folios (BR-REP-001). The books themselves are UC-FIN-002 and UC-FIN-003; here only a register and the detail of an entry.
- Filters and totals by dimension: the result by dimension is UC-REP-002 (slice 11a-1, built 2026-11-30: regions, branches, cost centres, business lines, projects). The books do not show dimensions, as in the prototype (UseCase-FIN.md).
- A partner on a module's entry: none (D2 of 2026-12-01). A module's entry names its document, which names its supplier or customer. Since slice 12e (2026-12-07) a manual entry may name one partner, a customer or a supplier, copied to its lines and required by the accounts that say so (BR-JRN-017, BR-COA-008; UC-JRN-001..004); since slice 14b stage 4 (2026-12-11) an employee of the company too (`EMPLOYEE`, the employee record of UC-SUP-010..015; `V20261211120100__jrn_employee_partner_kind`). The partner in the journal book and the general ledger (UC-FIN-002, UC-FIN-003) is not written yet.
- Foreign currency lines and attachments: not in the winning prototype code for entries.
- Importing entries, recurring entries, templates.

## Open points

- **Post on save.** The prototype posts when the entry is created (BR-JRN-006); the registry already separates `journal.create` from `journal.post`. The default is one action guarded by `journal.post`; when UC-APR exists, a profile that needs approval gets a draft state instead. Default taken; to confirm.
- **Voiding.** The prototype has no manual void (BR-JRN-008). The default: a reason is required, the permission is `journal.void`, a reversal cannot be voided, and a closed period refuses the reversal (the user reopens the period with a motive, UC-PER-004). Default taken; to confirm.
- **Inactive accounts.** The prototype does not check the status of an account when posting. The design refuses an inactive account (BR-JRN-011). The V41 chart has inactive grouping accounts only, so this changes nothing today. Confirmed by the user on 2026-11-18.
- **Entry types.** `DI` for a manual entry and `AJ` for a reversal (BR-NUM-001); since slice 12e (2026-12-07, user decisions D1 and c-20 c) a manual entry is `DI`, `AJ` (ajuste) or `AP` (apertura), as the person posting it chooses, and a reversal is `RV` (the reversals posted before as `AJ`, their lines' copied number and the `AJ` counters were renamed `RV` by the migration `V20261207150100__jrn_reversal_class`); since increment 6a `IN`, `EG` and `TB`, posted by `treasury` (`EG` also by `purchasing` for the supplier payments since increment 6c-2, UC-PAY-009, whose debit lines copy their invoices' credit lines and are not refused for an inactive account or value, BR-JRN-015); since increment 6c-1 `CO`, a supplier invoice's entry, posted by `purchasing` (UC-PAY-003); designed with increment 7b-1, `VE`, a sale's entry and its cost entry, posted by `sales` with origin `SALES` (UC-SAL-003; the prototype's VENTAS and COSTO_VENTAS → VE, L2850); designed with increment 7b-2 (2026-11-25), `IN` also posted by `sales` (origin `SALES`) for a customer's receipt (UC-SAL-009; the prototype's COBROS → IN, L2850), whose credit lines copy their sales' debit lines and are not refused for an inactive account or value, nor a dimension required now (BR-JRN-016, Draft); designed with increment 7d (2026-11-26, `UseCase-POS.md`), `IN` posted by `sales` for a cash session's deposit (document `CASH_DEPOSIT`, UC-POS-004) and `IN` or `EG` for a session's close with an overage or a shortage (document `CASH_SESSION`, UC-POS-005), whose lines copy nothing and pass every check; built with increment 10a (2026-11-26, `UseCase-TRE.md`), `IN` posted by `treasury` for a card settlement (document `CARD_SETTLEMENT`, UC-TRE-015: the net to the bank, the commission to `CARD_FEES`, the gross credited to `CARD_RECEIVABLES`), with no new series; built with increment 10a-2 (2026-11-27, `UseCase-POS.md`, `UseCase-SAL.md`), `sales` posts `TB`, `EG` or `IN` for a deposit correction (document `CASH_DEPOSIT_CORRECTION`, UC-POS-010; origin `SALES` may post `TB` since then), whose lines copy nothing and pass every check, and `EG` for a returned cheque (document `RECEIPT_RETURN`, UC-SAL-011), whose debit lines copy the receipt's credit lines and are exempt from the same checks on them (BR-JRN-016 as widened); and since 10a every void of a document or a manual entry asks the bank reconciliation through `ledger.api.EntryVoidHolds` (BR-TRE-013), and the reconciliation reads the bank accounts' lines through `ledger.api.AccountLines` (UseCase-TRE.md, "Entities"). `LEDGER_DOCS` L2773 lists more, and the codes the prototype uses differ from it; they are settled with the modules that post them.
- **The account picker** loads the chart through UC-COA-002 (all accounts, two pages today) and filters posting, active accounts in the browser, as the chart screen already searches. A server-side lookup arrives if charts grow to thousands of accounts.
- **New components for the entry screen** (design system, `components.md`): a money input, a date input and an account combobox are catalogued but not built; the web stage builds them first.
- **Concept text of a reversal.** The reversal's concept is empty and its `reference` is the voided entry's number; the web writes "Reversión de DI-2026-000001". The API never stores generated display text (`backend/CLAUDE.md`, "Errors are codes, not text").
- **Severity.** `journal_entry.void` is not one of the critical events of BR-AUD-002 (voiding a journal entry is listed there only as a gap to audit).

## Entities

| Table | Scope | Holds |
|---|---|---|
| `journal_entry` | tenant, RLS | `number` (`TIPO-YYYY-NNNNNN`, unique per tenant), `type` (`DI`, `AJ`, `AP` (`MANUAL`), `RV` (`REVERSAL`, since slice 12e; `AJ` before), `IN`, `EG`, `TB`; `CO` with increment 6c-1; `VE` designed with 7b-1; `DEP` since slice 19a stage 4), `origin` (`MANUAL`, `REVERSAL`, `TREASURY`; `ASSETS` since slice 19a stage 4, which posts `DEP` for the document `DEPRECIATION_RUN` (purpose `MAIN`; the migration `V20261208150000__jrn_depreciation_type`, tested under UC-AST-007, TC-AST-007-01); `INVENTORY` since slice 12f (ADR-0016 amendment 4), which posts `AP` for the document `STOCK_OPENING` (purpose `MAIN`; the migration `V20261208170000__jrn_stock_opening_type`, tested under UC-INV-021); `PURCHASING` with increment 6c-1, which posts `CO` and, since 6c-2, `EG`; `SALES`, designed with 7b-1, which posts `VE`, and from 7b-2 (designed) `IN`), `document_type`, `document_id` and `document_purpose` (the document a module posted the entry for, ADR-0016: all three set on a module's entry, all three empty on a manual entry and on a reversal; `BANK_MOVEMENT` and `MAIN` today, `SUPPLIER_INVOICE` with increment 6c-1, `SUPPLIER_PAYMENT` with increment 6c-2 (the ledger's migration `V20261123160000__jrn_payment_types`; tested under UC-PAY-009, TC-PAY-009-11); designed with increment 7b-1, `SALE` with the purposes `MAIN` and `COST`, origin `SALES` and type `VE` (the migration `jrn_sales_types`; tested under UC-SAL-003, TC-SAL-003-03); designed with increment 7b-2, `RECEIPT` with the purpose `MAIN`, origin `SALES` and type `IN` (the migration `jrn_receipt_types`; tested under UC-SAL-009, TC-SAL-009-02); designed with increment 7d, `CASH_DEPOSIT` (type `IN`) and `CASH_SESSION` (type `IN` or `EG`), purpose `MAIN`, origin `SALES` (the migration `jrn_cash_types`; tested under UC-POS-004 and UC-POS-005, TC-POS-004-10, TC-POS-005-11); built with increment 10a (2026-11-26), `CARD_SETTLEMENT` with the purpose `MAIN`, origin `TREASURY` and type `IN` (the migration `jrn_reconciliation`; tested under UC-TRE-015, TC-TRE-015-02); built with increment 10a-2 (2026-11-27), `CASH_DEPOSIT_CORRECTION` (origin `SALES`, type `TB`, `EG` or `IN`, `V20261127120200__jrn_deposit_correction_type`; tested under UC-POS-010, TC-POS-010-02 to TC-POS-010-04) and `RECEIPT_RETURN` (origin `SALES`, type `EG`, `V20261127140000__jrn_receipt_return_type`; tested under UC-SAL-011, TC-SAL-011-02), purpose `MAIN`), `entry_date`, `period_id` (the period of the date, a foreign key to `accounting_period`), `concept` (nullable), `status` (`POSTED` / `VOIDED`), `reference` (on a manual entry, the document behind it, optional; on a reversal, the number of the voided entry), `reversal_of` (on a reversal) and `reversed_by` (on a voided entry), `void_reason`, `total` (cents, the sum of the debits), `line_count`, `currency` (`GTQ`), `posting_seq` (the order of posting, set by the database on insert, never shown; the books' order inside a day, UC-FIN-002), `partner_kind` and `partner_id` (since slice 12e, BR-JRN-017: both empty, or `CUSTOMER`, `SUPPLIER` or (since slice 14b stage 4) `EMPLOYEE` and the partner's id, only on a `MANUAL` entry and its reversal, `journal_entry_partner_ck`; no foreign key, the kind names the table; checked by `ledger.api.PartnerDirectory` at the posting), `counterpart_date` (since slice 12e stage 1b: a reversal's original's date, or a voided entry's reversal's date, else null; set by `journal_entry_counterpart_date_tg` only, whatever the caller sends; `account_book_lines` reads it to tell a pair dated apart, BR-TRE-011, `V20261207150300`), standard columns |
| `journal_entry_line` | tenant, RLS | `entry_id`, `line_no` (1-based), `account_id`, `description` (nullable), `debit` and `credit` (cents, one of them zero); `branch_id`, `cost_center_id`, `business_line_id`, `project_id` (nullable, composite foreign keys to the tables of `org`, written once with the line; the region follows from the branch, ADR-0015); `entry_date`, `period_id`, `entry_number` and `posting_seq` (and since slice 12e `partner_kind` and `partner_id`), copies of its entry's date, period, number, posting order and partner that a trigger writes whatever the caller sent (they let the lines of an account be read in date and posting order without the entry: the register's account filter, the stored balances, the general ledger of UC-FIN-003); no `version`: a line is never updated |
| `number_sequence` | tenant, RLS (module `numbering`) | `type`, `year`, `last_value`: the counter row of BR-NUM-001 |
| `balance_check_run` (designed with slice 11a-2 and built with its stage 1, 2026-11-30) | tenant, RLS | One row per run of the weekly balance check for the company (below): `ran_at`, `status` (`OK`, `DIFFERENCES`, `FAILED`), `rows_checked`, `differences`; append-only |

**Cost of the dimensions** (ADR-0015, "Outcome of the measurement"; measured 2026-11-20 by `JournalPostingCostTest`, figures in the migration `jrn_line_dimensions`): a 2-line entry carrying four dimensions posts within the budget (+3% serially against one with none, no slower under concurrency); a 500-line entry costs +48% to +52% at its p95 against one with none, voiding it +48% to +59%; the WAL per entry grows 29% (2 lines) to 62% (500 lines). The cost for large entries was accepted by the user on 2026-11-20.

Immutability is a property of the database, not only of the code (ADR-0010 for the same reason on `audit_event`): the application role may `INSERT` and `SELECT` lines and never `UPDATE` or `DELETE` them; on `journal_entry` it may update only the columns a void changes, and a trigger lets `status` move from `POSTED` to `VOIDED` and nothing else.

Indexes, each for a named query: unique `(tenant_id, number)` serves the lookup by number and the register sorted by number; `(tenant_id, entry_date DESC, number DESC)` serves the register's default sort and its date range; `journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, posting_seq, line_no)`, with the entry id included, serves the filter by account and the general ledger of an account (UC-FIN-003); it replaced `(tenant_id, account_id, entry_id)`, then `(tenant_id, account_id, entry_date DESC, entry_id)`, then the same columns with `entry_number` in place of `posting_seq` (migrations `V20261118100300`, `V20261119110000`, `V20261120110000`). Unique `journal_entry_book_uq (tenant_id, entry_date, posting_seq)` serves the journal book (UC-FIN-002). Unique `journal_entry_document_uq (tenant_id, document_type, document_id, document_purpose) WHERE status = 'POSTED' AND document_type IS NOT NULL` refuses a second live entry for one document and purpose (ADR-0016) and serves `Postings.voidFor`'s lookup of a document's entries; a voided entry leaves it, and a reversal never carries a document. Each dimension column has a partial index `(tenant_id, x_id) WHERE x_id IS NOT NULL`, for its foreign key (a delete of the value, UC-DIM-004) and for the bounded count of lines per value (UC-DIM-001); no index serves a report by dimension until one is written (ADR-0015). Since slice 12e `journal_entry_partner_idx (tenant_id, partner_id, entry_date DESC, number DESC) WHERE partner_id IS NOT NULL` serves the register by partner (UC-JRN-002, measured by `JournalIndexPlanTest`); the lines' partner columns have no index until the general ledger filters by partner (UC-FIN-003). EXPLAIN evidence at the projected 12-month volume goes at the end of the migration (`db/CLAUDE.md`, "Indexes").

**The register's wide search (V338 F1, BR-JRN-024), measured 2026-12-19 with `JournalIndexPlanTest` (`-PvolumeTests`) over one year of the busy tenant (360 000 entries in three years):** no index serves it, so the statement reads the year's entries: one rare token 100.6 ms (the plain search of before, 57.2 ms), against `SEARCH_BUDGET_MS` 150 ms. A line's description is not searched: with it the statement read every line of the tenant (the planner hashes a sequential read, 180 ms) and took 297 ms. The id sets (accounts, dimension values, partners, users) are resolved before the statement; the amount and date terms are exact.

## The weekly balance check

Every Sunday at 03:47 in `America/Guatemala`, the ledger's job `BalanceCheck` (package `ledger.jrn`) compares each company's stored balances (`account_period_balance`, `db/COUNTERS.md` C-001 and C-002) with the sum of their journal lines, through `account_period_balance_drift()`. It reports and never repairs: a difference means a write path skipped the balances' trigger, which is a defect to find. Until slice 11a-2 its result was only logged. From 11a-2 (the user's decision; built with stage 1, 2026-11-30) each run is also stored, so the control centre can show it (UC-REP-006, BR-REP-010).

- **Table `balance_check_run`** (owner `ledger`, migration `jrn_balance_check_run`): `id` (uuid v7), `tenant_id`, `ran_at` (`timestamptz`, the application's clock when the company's check started, never SQL `now()`), `status` (`OK`, `DIFFERENCES`, `FAILED`), `rows_checked` (`bigint`, the company's `account_period_balance` rows compared), `differences` (`integer`, the rows `account_period_balance_drift()` returns), `created_at`. Checks: `OK` has `differences` 0, `DIFFERENCES` has it above 0, and `FAILED` has both figures null. It has no `version` and no `updated_*`: a run is written once and never edited, like `audit_event`, which is the reason in its migration's header.
- **History, not only the latest.** A new row per run, none replaced. It costs about 52 rows a year per company, so there is no purge. The history shows when a difference first appeared and that the check ran each week, which is the evidence an auditor asks of a control. The application role needs only `INSERT` and `SELECT`, with no `UPDATE`, so a stored result cannot be rewritten. Keeping only the latest would need an upsert, and so an `UPDATE` grant, and would lose both.
- **Tenancy and grants.** `tenant_id NOT NULL`, RLS enabled and forced, the policy on `app_current_tenant()`; `bba_app` has `INSERT` and `SELECT` only, no `UPDATE`, `DELETE` or `TRUNCATE`. Triggers refuse an `UPDATE`, a `DELETE` and a `TRUNCATE` for the owner role too, as on the journal's lines (the coordinator's call, 2026-11-30, at build; designed with none). No definer function.
- **Writer.** Only the job writes, per company, in that company's own `TenantTransaction`: it counts the rows, counts the drift and inserts the run, all in one transaction. When that transaction fails (a statement time-out, an error), the job inserts a `FAILED` run in a second transaction of the same company and logs the error, then goes on to the next company. The companies are those `TenantDirectory.tenantsWithUsers()` lists, as today; a company with no user gets no run, and the control centre then shows none. `BalanceCheck.run()` loops over `BalanceCheck.runFor(tenant)`, the check of one company, which `BalanceDatabaseTest` calls for its own companies only (the shared container holds every other test's). Since the fix round of slice 11a-2 (2026-11-30, security review I4 and L2): the pass runs on one instance at a time, holding a PostgreSQL advisory lock on its own connection for the whole pass, as `Housekeeping` does (a constant key, `BalanceCheck.LOCK_KEY`; a second instance finds it taken, writes nothing and logs that it skipped), so two instances never both store a company's run of the same week; and the job logs one summary counting the companies `OK`, with differences, `FAILED` and not stored at all, at INFO only when every company returned `OK`, else at ERROR (it never says every balance matches while a run failed).
- **Index.** `balance_check_run_latest_idx (tenant_id, ran_at DESC, id DESC)`, for the last run of the company (UC-REP-006).
- **Reader.** `reporting` reads the table directly, as it reads `account_period_balance` and the journal for the statements (`backend/CLAUDE.md`, "Modules": `reporting` only reads the modules below it). The table is append-only and its columns are its contract. A `ledger.api` read would wrap a one-row select and add a surface for no gain.

Its tests are TC-REP-006-03 (`UseCase-REP.md`): the rows, the three results, the failure, the time from the clock, the grants, and a company with no user.

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants the permission of the use case |


## Prototype parity

From the inventories of the prototype's winning definitions made for the coverage review of 2026-11-20 (`docs/reviews/2026-11-20-prototype-coverage.md`); the lines behind its findings were re-read in the file, the others come from the inventories (confirm a line before citing it in a rule). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

Entry form opened by the menu: the overlay `open18` L9016 (save `save18` L9008; the page form `manual48` L8427 is reached by no link). Engine `crearPartida` L2848-2854. List `VISTAS.partidas` L2157 (no link in the final menu) and detail `verPartida` L2196. Void `anularPartida` L758-774.

| Prototype (element and line) | Here | Status |
|---|---|---|
| "Tipo de partida", the 18 types of `LEDGER_DOCS` (L2773-2792) | UC-JRN-001 (`type`) | since slice 12e (2026-12-07) a manual entry is `DI`, `AJ` or `AP` (D1); deferred: the other classes, with the modules that post them (BR-NUM-001) |
| "Fecha", today by default | UC-JRN-001 | same |
| "Empresa" | none | deliberate: one company per tenant (ADR-0004) |
| "Sucursal / Agencia", once per entry: the active branches grouped by their active regions, with no empty choice, so a line always has one (`branches18` L9013), written into every line (`save18` L9008) | UC-JRN-001 (`branchId` on each line) | same: one "Sucursal" for the entry, sent on each line (since 2026-11-20); deliberate: a flat list of the active branches, codes first (a branch's code begins with its region's), whatever its region's state; optional, since no account requires a branch |
| "Socio" and "Cliente / Proveedor" | UC-JRN-001 (`partner`) | same since slice 12e: one partner per manual entry, copied to its lines (BR-JRN-017); deliberate: an entry posted for a document names the document (ADR-0016), which names its supplier or customer, and carries no partner (D2) |
| "Referencia" (`j18Ref`, stored L2853) | UC-JRN-001 | same (since 2026-11-20, review P2) |
| No concept field: the first line description, else "Partida <tipo>" (L9008) | UC-JRN-001, A2 | deliberate: an optional "Concepto" field; with none, the first line description, else none (BR-JRN-010) |
| Line "Cuenta contable · código + nombre": posting and active accounts, by code or name (L8982, L8995) | UC-JRN-001 | same |
| Line "Descripción", "Debe", "Haber" | UC-JRN-001 | same |
| Line "Centro de costo", "Dimensión de negocio", "Proyecto", active values only (`ccs18` L8983, `bls18` L8984, `prjs18` L8985) | UC-JRN-001 | same (since 2026-11-20), labelled "Línea de negocio"; deliberate: each must be a value of the catalogue (the prototype keeps a typed code that matches none, `collect18`) |
| `autoDims18` (L8991) fills an empty cost centre and business line from the account's rule, with active values only | UC-JRN-001 step 1 | same; deliberate: the project's default too (BR-DIM-002) |
| At posting, `ledgerNormalizeDims` (L2844-2846) fills an empty cost centre from the account's rule or guesses it from the account's code (`inferCC` L2609), and an empty business line with `LN-CORP` | UC-JRN-001 | deliberate: nothing fills a value at posting; a line carries what the user gave (BR-DIM-002, ADR-0015) |
| Three lines to start, none removed below two (L9002-9006) | UC-JRN-001 | deliberate: two to start, as the page form (L8442) |
| "PARTIDA CUADRADA · Q d = Q h" / "PARTIDA DESCUADRADA · NO SE PUEDE GUARDAR · Diferencia Q" (L9005); save enabled only when balanced | UC-JRN-001 | same |
| Checks: account valid, not both sides, an amount, two lines, balance (L9008, L2851-2852) | UC-JRN-001 E6-E13 | same; deliberate: a line with no amount is refused (the engine drops it) |
| An inactive account: hidden by the picker, accepted by the engine | UC-JRN-001 E11 | deliberate: refused (BR-JRN-011) |
| An account that requires a dimension: not read | UC-JRN-001 E12 | deliberate: the line must carry it (BR-JRN-013; from 2026-11-17 to 2026-11-20 the account was refused, BR-JRN-009) |
| Number `TIPO-AAAA-NNNNNN` from a count of the year's entries of that type (L2853) | UC-JRN-001 | same format; deliberate: a counter row (BR-NUM-001) |
| No log from the overlay; `PARTIDA_CONTABILIZADA`, INFO, from the page form (L7457) | `journal_entry.post`, INFO | deliberate: always audited |
| After saving: a message with the number, the form cleared except date, company and branch | UC-JRN-001 | deliberate: a banner with the number, "Ver la partida" and "Nueva partida" |
| No currency: GTQ | UC-JRN-001 | same |
| List: filter "Todos los orígenes"; columns Número, Fecha, Concepto, Origen (Manual / Automática), Importe, Estado, Ver; newest first; no pages (L2157-2194) | UC-JRN-002 | deliberate: date, state, type and account filters, a search, pages; the number of lines instead of an origin column; since increment 6a a module's entry reads its origin ("Tesorería") beside its type, and the type filter tells IN, EG and TB from manual entries |
| Detail: number, date, concept, origin, state, "Anulada: … · Reversión …", "Esta es la reversión de …", lines (Cuenta, Debe, Haber) and totals; only "Cerrar" (L2196-2220) | UC-JRN-003 | same; deliberate: links to the counterpart and the void action; each line shows its dimensions (the prototype stores them and shows them nowhere) |
| Void only from a sale's void: a reversal on the same date with the sides swapped, the original `ANULADA` with its motive (L758-774) | UC-JRN-004 | same mechanics; deliberate: a manual void with a reason and its own permission, a reversal cannot be voided, atomic |
| No permission on creating, listing or voiding | `journal.post`, `journal.read`, `journal.void` | deliberate: BR-APR-005 |
| Automatic entries of sales, purchases, collections, expenses, assets, payroll, SAT (their own origins and types) | `ledger.api.Postings` (ADR-0016); the first caller is UC-TRE-007 | deliberate: the entry knows its document and is voided from it (BR-JRN-014); deferred: each module's postings with its module |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-JRN-001 | Post a manual journal entry | `POST /api/v1/journal-entries` | `journal.post` | BR-JRN-001, BR-JRN-002, BR-JRN-003, BR-JRN-004, BR-JRN-006, BR-JRN-007, BR-JRN-010, BR-JRN-011, BR-JRN-013, BR-JRN-017, BR-COA-008, BR-DIM-002, BR-PER-004, BR-NUM-001, BR-APR-005 |
| UC-JRN-002 | List journal entries | `GET /api/v1/journal-entries` | `journal.read` | BR-FIN-001, BR-JRN-017, BR-JRN-024, BR-APR-005 |
| UC-JRN-003 | Get one journal entry | `GET /api/v1/journal-entries/{id}` | `journal.read` | BR-JRN-017, BR-JRN-023, BR-APR-005 |
| UC-JRN-004 | Void a journal entry | `POST /api/v1/journal-entries/{id}/void` | `journal.void` | BR-JRN-004, BR-JRN-005, BR-JRN-006, BR-JRN-008, BR-JRN-013, BR-JRN-014, BR-JRN-017, BR-NUM-001, BR-APR-005, BR-APR-007, BR-TRE-013 |
| UC-JRN-005 | The closing of a year and its preview | `GET /api/v1/year-closes` | `period.read` | BR-JRN-020, BR-FIN-015, BR-APR-005 |
| UC-JRN-006 | Void a year's closing | `POST /api/v1/year-closes/{id}/void` | `year_close.post` | BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-APR-007, BR-FIN-015, BR-AUD-002, BR-APR-005 |
| UC-JRN-007 | Get a year's closing | `GET /api/v1/year-closes/{id}` | `period.read` | BR-JRN-020, BR-APR-005 |

---

## Use Cases

All four endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

- [UC-JRN-001: Post a manual journal entry](JRN/UC-JRN-001.md)

- [UC-JRN-002: List journal entries](JRN/UC-JRN-002.md)

- [UC-JRN-003: Get one journal entry](JRN/UC-JRN-003.md)

- [UC-JRN-004: Void a journal entry](JRN/UC-JRN-004.md)

- [UC-JRN-005: The closing of a year and its preview](JRN/UC-JRN-005.md)

- [UC-JRN-006: Void a year's closing](JRN/UC-JRN-006.md)

- [UC-JRN-007: Get a year's closing](JRN/UC-JRN-007.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-JRN-001 | Implemented (backend and web); slice 12e (2026-12-07): the class (`DI`, `AJ`, `AP`) and the partner (E19 to E21) backend built (stage 1), web built (stage 2: the "Clase" select, the "Socio de la partida" picker with the account's partner kind checked before posting); A4 the banner's "Imprimir" (web) built 2026-12-19 (V338 F1, C-JRN1; TC-JRN-001-57) |
| UC-JRN-002 | Implemented (backend and web); slice 12e: the partner filters and the classes `AP` and `RV` backend built (stage 1), web built (stage 2: the "Socio" filter, `?socio=KIND:id`, and the classes in the type filter); "Consultar partidas" (the wide search of A1, A2) built 2026-12-19 (V338 F1, C-JRN2, BR-JRN-024; TC-JRN-002-19..23) |
| UC-JRN-003 | Implemented (backend and web); slice 12e: the partner, named for `supplier.read` or `customer.read`, backend built (stage 1), web built (stage 2: the "Socio" fact on the entry page); a supplier payment's entry reads "Pago a proveedor" with a link to its page for `payment.read` (increment 6c-2, web 2026-11-23); a sale's entries "Venta" and "Costo de venta" with a link for `sale.read`, increment 7b-1: the document `SALE` (purposes `MAIN` and `COST`) backend built 2026-11-25 (TC-SAL-003-03), the label and the link web built 2026-11-25 (fix round of 7b-1); a receipt's entry "Cobro", document `RECEIPT`, designed with increment 7b-2 (2026-11-25; TC-SAL-009-02), backend built 2026-11-25, the label and the link (for `receipt.read`) web built 2026-11-25; a cash deposit's and a session close's entries (`CASH_DEPOSIT`, `CASH_SESSION`, "Depósito de caja", "Cierre de caja") designed with increment 7d (2026-11-26; TC-POS-004-10, TC-POS-005-11), backend built 2026-11-26 (migration `jrn_cash_types`), the labels translated; web 2026-11-26: the close's entry links to the session for `cash.read`; since the fix round of 2026-11-26 a deposit's entry links to its session too, through UC-POS-001's `depositId` (P14), and both for the session's own cashier with `cash.operate`; the document `CARD_SETTLEMENT` (10a stage 2, 2026-11-26) in `document.type`, labelled in the web; a card settlement's entry reads "Liquidación de tarjetas" with a link to its page for `bank.read` (increment 10a, web 2026-11-27); 10a-2 (web 2026-11-27): a cheque return's entry reads "Cheque devuelto" (`RECEIPT_RETURN`) with a link to its receipt for `receipt.read`, found through UC-SAL-007's `q` with the entry's reference (the REC number) and taken only when the receipt's `returns` name the entry's document; a deposit correction's entry reads "Corrección de depósito de caja" (`CASH_DEPOSIT_CORRECTION`), with no link at first (web f98a692) and, since the 10a-2 fix round (2026-11-27, 286a7a7), linked to its session through UC-POS-001's `correctionId` (TC-POS-001-09); N-21 c (T-PRICE, 2026-12-08, web only): "Agrupar por cuenta" on the entry's page sums the lines of one account, side and dimensions (the partner is the entry's, BR-JRN-017), on screen and in the print, the stored lines untouched (TC-JRN-003-10); `createdByName` and A1 the printable "Comprobante contable" built 2026-12-19 (V338 F1, C-JRN1, BR-JRN-023; TC-JRN-003-11, TC-JRN-003-12) |
| UC-JRN-004 | Implemented (backend and web); E10, the `document` of a module's entry and the types `IN`, `EG`, `TB` added 2026-11-22 (increment 6a); a receipt's entry refused by E10, designed with increment 7b-2 (2026-11-25; TC-SAL-010-08), backend built 2026-11-25; E11, whoever recorded it cannot void it (BR-APR-007, `JRN_VOID_BY_AUTHOR`, application and database), built 2026-11-25, committed 41155f2; a cash deposit's and a session close's entries refused by E10, designed with increment 7d (2026-11-26; TC-POS-004-10, TC-POS-005-11), backend built 2026-11-26; E12, a manual entry matched in a closed bank reconciliation (BR-TRE-013), and the card settlement's entry refused by E10, built with increment 10a (2026-11-26), tested under UC-TRE-013 and UC-TRE-015; E12, a manual entry matched in a closed bank reconciliation (BR-TRE-013, `TRE_ENTRY_RECONCILED` through `ledger.api.EntryVoidHolds`, asked after the entry is locked), backend built 2026-11-26 (10a stage 1), tested under UC-TRE-013 (TC-TRE-013-09, TC-TRE-013-11); since 10a stage 2 (2026-11-26) a card settlement's entry (`CARD_SETTLEMENT`, origin `TREASURY`, type `IN`, `V20261126140100__jrn_card_settlement_type`) is refused by E10 too, voided by UC-TRE-018; E12's refusal (`TRE_ENTRY_RECONCILED`) links to the month's reconciliation for `bank.read` (web, 2026-11-27); since 10a-2 (2026-11-27) a deposit correction's entry (`CASH_DEPOSIT_CORRECTION`, TC-POS-010-17) and a cheque return's (`RECEIPT_RETURN`, TC-SAL-011-15) are refused by E10 too, voided by UC-POS-011 and UC-SAL-012; slice 12e (2026-12-07): the reversal class `RV`, the later reversal date of a manual entry (A3, E13, E14, ADR-0021) and the partner copied, backend built (stage 1), web built (stage 2: "Fecha de la reversión" in the void dialog, the confirm dialog's `date` option) |
| UC-JRN-005 | Implemented (backend and web, slice 22) |
| UC-JRN-006 | Implemented (backend and web, slice 22) |
| UC-JRN-007 | Implemented (backend and web, slice 22) |

The web (2026-11-18, completed 2026-11-19): the register (`/contabilidad/partidas`) with date, type, account, text and voided filters, the entry screen (`/contabilidad/nueva-partida`) and the entry detail with the void action. The date field takes typed dates and a calendar. The account picker and the register's account filter need `account.read`: without it the entry screen shows the error state of the 403 and the register does not offer the filter.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-JRN-001..004 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-JRN-001..004 |
| `CSRF_TOKEN_INVALID` | 403 | UC-JRN-001, UC-JRN-004 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-JRN-001 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-JRN-001 |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-JRN-001 |
| `JRN_ACCOUNT_NOT_POSTING` | 422 | UC-JRN-001 |
| `JRN_ACCOUNT_REQUIRES_DIMENSION` | 422 | UC-JRN-001 |
| `JRN_ENTRY_BELONGS_TO_DOCUMENT` | 409 | UC-JRN-004 |
| `JRN_ENTRY_IS_REVERSAL` | 422 | UC-JRN-004 |
| `JRN_ENTRY_NOT_POSTED` | 409 | UC-JRN-004 |
| `JRN_ENTRY_UNBALANCED` | 422 | UC-JRN-001 |
| `JRN_LINE_BOTH_SIDES` | 422 | UC-JRN-001 |
| `JRN_LINE_NO_AMOUNT` | 422 | UC-JRN-001 |
| `JRN_PERIOD_CLOSED` | 409 | UC-JRN-001, UC-JRN-004 |
| `JRN_PERIOD_MISSING` | 409 | UC-JRN-001, UC-JRN-004 (E14, slice 12e) |
| `JRN_PARTNER_KIND_MISMATCH` | 422 | UC-JRN-001 (E21, slice 12e) |
| `JRN_PARTNER_REQUIRED` | 422 | UC-JRN-001 (E20, slice 12e) |
| `JRN_REVERSAL_DATE_BEFORE_ENTRY` | 422 | UC-JRN-004 (E13, slice 12e) |
| `JRN_TOO_FEW_LINES` | 422 | UC-JRN-001 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-JRN-004 (BR-APR-007; also raised for the documents' voids, UC-TRE-008, UC-PAY-004, UC-PAY-010, UC-SAL-004, UC-SAL-010) |
| `PAGE_SIZE_INVALID` | 400 | UC-JRN-002 |
| `QUERY_PARAM_INVALID` | 400 | UC-JRN-002 |
| `RESOURCE_NOT_FOUND` | 404 | UC-JRN-003, UC-JRN-004 |
| `SERVICE_UNAVAILABLE` | 503 | UC-JRN-001 (E16) |
| `SORT_FIELD_INVALID` | 400 | UC-JRN-002 |
| `TRE_ENTRY_RECONCILED` | 409 | UC-JRN-004 (E12, BR-TRE-013; raised by treasury through `ledger.api.EntryVoidHolds`; built with 10a) |
| `VALIDATION_FAILED` | 400 | UC-JRN-001 (field codes `REQUIRED`, `INVALID_FORMAT`, `OUT_OF_RANGE`, `TOO_LONG`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE`, `UNKNOWN_FIELD`), UC-JRN-004 (`REQUIRED`, `TOO_LONG`, `INVALID_FORMAT`, `UNKNOWN_FIELD`) |
| `VERSION_CONFLICT` | 412 | UC-JRN-004 |
| `VERSION_REQUIRED` | 428 | UC-JRN-004 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `journal.post` | UC-JRN-001 | `ADMIN`, `CONTADOR` |
| `journal.read` | UC-JRN-002, UC-JRN-003 | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `journal.void` | UC-JRN-004 | `ADMIN`, `FIN_GER` |

The entry screen's account picker reads the chart, so a profile that posts also needs `account.read` (`CONTADOR` has it since 2026-11-18).

Audit actions written by this module (ADR-0010): `journal_entry.post`, `journal_entry.void`.

**V338, C-BIL-1 (T-UI U5, web only, 2026-12-19).** The entry's page takes `?volver=` (a path inside the app) for its back button, "Regresar al comprobante" (UC-JRN-003 A2, TC-JRN-003-13).
