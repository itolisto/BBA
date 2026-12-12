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
| UC-JRN-002 | List journal entries | `GET /api/v1/journal-entries` | `journal.read` | BR-FIN-001, BR-JRN-017, BR-APR-005 |
| UC-JRN-003 | Get one journal entry | `GET /api/v1/journal-entries/{id}` | `journal.read` | BR-JRN-017, BR-APR-005 |
| UC-JRN-004 | Void a journal entry | `POST /api/v1/journal-entries/{id}/void` | `journal.void` | BR-JRN-004, BR-JRN-005, BR-JRN-006, BR-JRN-008, BR-JRN-013, BR-JRN-014, BR-JRN-017, BR-NUM-001, BR-APR-005, BR-APR-007, BR-TRE-013 |
| UC-JRN-005 | The closing of a year and its preview | `GET /api/v1/year-closes` | `period.read` | BR-JRN-020, BR-FIN-015, BR-APR-005 |
| UC-JRN-006 | Void a year's closing | `POST /api/v1/year-closes/{id}/void` | `year_close.post` | BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-APR-007, BR-FIN-015, BR-AUD-002, BR-APR-005 |
| UC-JRN-007 | Get a year's closing | `GET /api/v1/year-closes/{id}` | `period.read` | BR-JRN-020, BR-APR-005 |

---

## Use Cases

All four endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case below and not described again.

### UC-JRN-001: Post a manual journal entry

**Goal:** The user records an accounting entry that is in the books at once.

**Description:** The user gives a date, the entry's class (`DI` diario, `AJ` ajuste or `AP` apertura; `DI` when none is given; since slice 12e), an optional partner (a customer, a supplier or, since slice 14b stage 4, an employee of the company, copied to every line; required when a line's account says so, BR-JRN-017; since slice 12e), an optional concept, an optional reference (the number of the document behind the entry) and the lines (account, debit or credit, optional description, and the branch, cost centre, business line and project the line belongs to; each optional unless its account requires it, BR-JRN-013). The system checks the entry, gives it a number and posts it in the same transaction. An entry is never edited afterwards: a mistake is voided by a reversal (UC-JRN-004).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Contabilizar" on the entry screen |

**Preconditions:** Permission `journal.post`. The period of the date has been opened (UC-PER-002) and is open.

**Postconditions (Success):** One `journal_entry` with status `POSTED`, the type sent (`DI` when none), origin `MANUAL`, its number and its partner, if any, exists with its lines, each carrying the entry's partner; the counter of that type and the entry's year has moved by one; an `audit_event` `journal_entry.post` exists; the request's idempotency record is stored. Nothing else changes: no balance is stored (balances are computed by reports).

**Rules:** BR-JRN-001, BR-JRN-002, BR-JRN-003, BR-JRN-004, BR-JRN-006, BR-JRN-007, BR-JRN-012, BR-JRN-010, BR-JRN-011, BR-JRN-013, BR-JRN-017, BR-COA-008, BR-DIM-002, BR-PER-004, BR-NUM-001, BR-APR-005

**Prototype:** `crearPartida` L2848-2854 (the override; the base at L718-756 is dead), the manual screen `partidaManual` L8448 with its save `ledgerSaveJournal` L7430-7468. Kept from the prototype's form: the optional reference (`j18Ref` L9016, stored at L2853; added 2026-11-20 after the coverage review, P2). Deliberate differences: the number comes from a counter row, not a count of existing entries (BR-NUM-001); a month with no period is refused instead of created (BR-PER-004); a line with no amount is refused instead of dropped silently; amounts are validated as integers; inactive accounts are refused (BR-JRN-011), and a line on an account that requires a dimension must carry it (BR-JRN-013; the prototype stores the flags and never reads them); a dimension value must exist and be active (the prototype keeps a typed cost centre or project that matches none); the action needs a permission and is audited (the prototype checks neither); the origin of the lines is not in this slice. Since slice 12e (2026-12-07) the class and the partner of V136's entry form are ported (D1, c-17 a, c-68 a).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the date, the class ("Diario" by default, "Ajuste" or "Apertura"; since slice 12e, the web with stage 2), optionally the partner (required when a line's account says so; since slice 12e), the concept, the reference and the entry's "Sucursal" (active branches by region; sent on each line), and the lines on the entry screen. Picking a line's account fills its empty cost centre, business line and project with the account's defaults that are active (BR-DIM-002), and marks the ones the account requires. The pickers offer active values only (UC-DIM-001). The screen shows the running totals and the difference, and enables "Contabilizar" only when debits equal credits and are above zero and every required dimension is filled |
| 2 | Web | Sends `POST /api/v1/journal-entries` with `Idempotency-Key` (one key per entry on screen, kept on a retry) and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request", then validates the body: `date` a valid date; `type` absent, `null` (both `DI`) or one of `DI`, `AJ`, `AP`; `partner` absent, `null` (no partner) or `{ "kind", "id" }` with `kind` `CUSTOMER`, `SUPPLIER` or `EMPLOYEE` (since slice 14b stage 4) and `id` a UUID; `concept` at most 200 characters; `reference` at most 30 characters, without control characters, trimmed (blank is no reference); `lines` between 2 and 500 items; each line with `accountId` a UUID, `branchId`, `costCenterId`, `businessLineId` and `projectId` each a UUID or `null` (or absent), `description` at most 200 characters, `debit` and `credit` JSON integers, not negative and at most 1 000 000 000 000 cents (BR-JRN-012), and both present. Then, when the entry names a partner, asks `ledger.api.PartnerDirectory` (implemented by `partners`) whether it is a customer, supplier or employee of the company, of any status, and holds its row `FOR SHARE` until the commit (E19, BR-JRN-017; since slice 12e; before the accounts, as every writer that names a partner locks it first) |
| 4 | System | Checks each line's amounts: not both above zero, not both zero (BR-JRN-002) |
| 5 | System | Checks that at least two lines remain (BR-JRN-002) |
| 6 | System | Reads the accounts of the lines in one query under RLS. Each must exist, be a posting account and be active (BR-JRN-003, BR-JRN-011). Where a line's account requires a partner kind (BR-COA-008), the entry must name a partner (E20) of that kind (E21), in line order; a partner on lines whose accounts require none is accepted and only informs. Then reads the dimension values the lines name, one query per kind, through `org` (`org.api.Dimensions`): each must be a value of its kind in the tenant; a line whose account requires a cost centre, a business line or a project carries it; every value carried is active (BR-JRN-013). The values are read locked shared (one statement for the four kinds), so an inactivation waits for the posting and one in progress is read as it committed. The database checks the same once per insert of the lines (`journal_entry_line_account_guard`, a statement trigger over the inserted lines) |
| 7 | System | Adds the debits and the credits and checks that they are equal (BR-JRN-001) |
| 8 | System | In one transaction: takes a shared lock on the row of the date's period and checks that it exists and is open (BR-PER-004, BR-JRN-004); takes the next number of the entry's type and year from `number_sequence` (BR-NUM-001); inserts the entry and its lines; inserts the `audit_event` `journal_entry.post` (entity: the entry; `after` holds the number, the date, the total and the line count, and since slice 12e the partner's kind and id); stores the idempotency record |
| 9 | System | Answers `201` with `Location: /api/v1/journal-entries/{id}`, `ETag` and the entry with its lines |
| 10 | Web | Shows "DI-2026-000001 contabilizada", and offers to start a new entry or open the one just posted |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `journal.post` |
| 2 | Web | The menu does not offer the screen to this user; on a direct link it shows the no-access page |

**E2: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-JRN-007, BR-JRN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing field gives `REQUIRED`; an invalid date or an amount that is not an integer gives `INVALID_FORMAT`; a negative amount or one over the cap gives `OUT_OF_RANGE` with `min` and `max`; more than 500 lines, or a text over its limit, gives `TOO_LONG` with `max`; fewer than two items in `lines` is E8; any other field gives `UNKNOWN_FIELD`. The `field` names the path, such as `lines[2].debit`. Answers `400` with every error found and writes nothing |

**E3: Missing `Idempotency-Key`** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `fieldErrors` naming the header |

**E4: No period for the date** (at Step 8) `JRN_PERIOD_MISSING` (BR-PER-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year of the date has not been opened. Answers `409` with `params.year` and `params.month`; nothing is written and no number is taken |
| 2 | Web | Says the year is not open and, for a user with `period.open`, offers "Abrir ejercicio" (UC-PER-002) |

**E5: Period closed** (at Step 8) `JRN_PERIOD_CLOSED` (BR-JRN-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period exists but is closed, including when it was closed after the entry was validated: the check is made under the lock. Answers `409` with `params.year` and `params.month`; nothing is written and no number is taken. Since slice 13b a module's posting of a document whose month is closed posts in the current month instead (A-late); it answers this code only when the current month is closed too (its `year` and `month`), or when the document's month is the current one or later (that month). A manual entry has no document date to keep and is refused as before |

**E6: A line with both sides** (at Step 4) `JRN_LINE_BOTH_SIDES` (BR-JRN-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line has a debit and a credit above zero. Answers `422` with `params.line` (1-based), the first such line |

**E7: A line with no amount** (at Step 4) `JRN_LINE_NO_AMOUNT` (BR-JRN-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line has debit and credit both zero. Answers `422` with `params.line`. The web drops empty rows before sending, so a user does not reach this flow |

**E8: Fewer than two lines** (at Step 5) `JRN_TOO_FEW_LINES` (BR-JRN-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `lines` holds fewer than two items. Answers `422` with `params.minimum` 2 |

**E9: Unknown account** (at Step 6) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `accountId` does not exist or belongs to another tenant. Answers `400`, with `REFERENCE_NOT_FOUND` on `lines[i].accountId`, the same in both cases |

**E10: Grouping account** (at Step 6) `JRN_ACCOUNT_NOT_POSTING` (BR-JRN-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line uses an account whose role is `GROUP`. Answers `422` with `params.account` (the code of the first such account) |

**E11: Inactive account** (at Step 6) `JRN_ACCOUNT_INACTIVE` (BR-JRN-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line uses an account whose status is `INACTIVE`. Answers `422` with `params.account` |

**E12: A required dimension is missing** (at Step 6) `JRN_LINE_DIMENSION_REQUIRED` (BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line's account has `requireCostCenter`, `requireBusinessLine` or `requireProject` on and the line carries no value of that kind. Answers `422` with `params.line` (1-based), `params.account` (its code) and `params.dimension` (`COST_CENTER`, `BUSINESS_LINE` or `PROJECT`), the first such case in line order and in that order of kinds. Until 2026-11-20 the account itself was refused with `JRN_ACCOUNT_REQUIRES_DIMENSION` (BR-JRN-009, retired) |
| 2 | Web | Does not reach this flow: a required dimension is marked on the line and "Contabilizar" stays disabled until it is filled |

**E13: Unbalanced** (at Step 7) `JRN_ENTRY_UNBALANCED` (BR-JRN-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sum of the debits differs from the sum of the credits. Answers `422` with `params.debit` and `params.credit` in cents; nothing is written |

**E14: Same key, different request, or the first still running** (at Step 3) [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` for the reused key, `409` while the first request runs (`API_CONVENTIONS.md`, section 8) |

**E15: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and writes nothing |

**E17: Unknown dimension value** (at Step 6) [api] `VALIDATION_FAILED` (ADR-0004, ADR-0015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `branchId`, `costCenterId`, `businessLineId` or `projectId` is not a value of that kind in the tenant (a value of another kind, another tenant's, none). Answers `400` with `REFERENCE_NOT_FOUND` on the field, such as `lines[1].costCenterId`, the same in every case |

**E18: Inactive dimension value** (at Step 6) `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line carries a value that is inactive, including one made inactive while the entry was on screen. Answers `422` with `params.line`, `params.dimension` (`BRANCH`, `COST_CENTER`, `BUSINESS_LINE` or `PROJECT`) and `params.code` |
| 2 | Web | Says which line and value, and reloads the pickers |

**E19: Unknown partner** (at Step 3) [api] `VALIDATION_FAILED` (BR-JRN-017, ADR-0004), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `partner.id` is not a customer (for `CUSTOMER`), a supplier (for `SUPPLIER`) or an employee (for `EMPLOYEE`) of the company: another kind's id, another tenant's, none. Answers `400` with `REFERENCE_NOT_FOUND` on `partner.id`, the same in every case; nothing is written and no number is taken |

**E20: A partner is required** (at Step 6) `JRN_PARTNER_REQUIRED` (BR-JRN-017, BR-COA-008), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line is on an account that requires a partner kind and the entry names no partner. Answers `422` with `params.line` (1-based), `params.account` (its code) and `params.partnerKind`, the first such line |
| 2 | Web | Marks the partner as required as soon as such an account is picked, and keeps "Contabilizar" disabled until one is chosen (stage 2) |

**E21: A partner of another kind** (at Step 6) `JRN_PARTNER_KIND_MISMATCH` (BR-JRN-017), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line is on an account that requires one kind and the entry's partner is of the other, including an entry whose lines' accounts require both kinds. Answers `422` with `params.line`, `params.account` and `params.partnerKind` (the kind the account requires), the first such line |

**E22: A month the calendar has not reached** (at Step 8) `JRN_PERIOD_FUTURE` (BR-PER-006), since slice 13a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the date is `FUTURE` and its first day is after today (America/Guatemala). Answers `409` with `params.year` and `params.month`; nothing is written and no number is taken. A `FUTURE` period whose month has started is opened first (A-open below), so it never answers this code |

**A-open: The month has started but is still `FUTURE`** (at Step 8) [api], since slice 13a (BR-PER-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Before taking the period's shared lock, a conditional update opens it (`FUTURE` to `OPEN` where its first day is on or before today), with the audit event `period.open` (CRITICAL, the system actor, `after.status` `OPEN`). Two first postings of a month do not deadlock: the second waits for the first's update, finds the month open and goes on. Every module's posting and `Postings.checkPeriod`, `checkVoid` share this step |

**A-late: A document of a closed month** (at Step 8) [api], since slice 13b (BR-JRN-018; ADR-0023, ADR-0016 amendment 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only a module's posting through `ledger.api.Postings` (never a manual entry). The module passes its document's date; the period of that date is read under its shared lock (A-open first). Open: the entry is dated the document's date, as before. Closed, and today (America/Guatemala) in a later month: the current month's period is taken under its shared lock too (A-open first, so a missed nightly opening never blocks it), and the entry is dated today, numbered in today's year (BR-NUM-001); the closed month stays locked shared, so a reopening waits for the posting. Missing or `FUTURE`: E4 or E22 for the document's month (Decision 2 of the 13 list: no posting into a future month) |
| 2 | System | The entry stores the document's date (`document_date`, written once) beside its own; `Postings.post` answers the entry's date (`PostedEntry.date`), the audit event `journal_entry.post` carries both (`after.date`, `after.documentDate`), and UC-JRN-003 shows it (`document.date`). The database proves the pair at the insert: the entry's date is the document's, or later only while the document's month is `CLOSED`, read `FOR SHARE` (`journal_entry_insert_guard`, `V20261209000700__jrn_posting_date`), and the document's agreement function compares the document's date with `document_date` |
| 3 | System | A document whose own rule keeps it in its month checks its period strictly first with `Postings.checkPeriod` and is refused E5 for a closed month: a depreciation run (BR-AST-009), an opening load of stock (BR-INV-021), and a document recorded from a bank statement line, which is matched with that line in its month (BR-TRE-015: a bank movement, a card settlement, a deposit's correction, a cheque's return). A supplier invoice that waits for its authorisation holds the month it would post in now (`Postings.postingDate`, BR-PAY-021) |

**E16: Waited too long for a lock** (at Step 8) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The counter row or the period row stayed locked by other work longer than the database's lock timeout (5 seconds). Everything is rolled back, so no entry and no number exist. Answers `503` with `Retry-After: 1` |
| 2 | Web | Keeps the entry on screen and offers "Reintentar" with the same `Idempotency-Key` |

The checks run in the order of the steps: when an entry has several faults, the answer is the first of that order (a bad body before an unknown partner, an unknown partner before a bad line, a bad line before an unknown account, an unknown account before a partner the accounts require, the partner before a dimension, an unknown dimension value before a missing one and a missing one before an inactive one, an unbalanced entry before a closed period).

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body returns the original `201`, with the same number, and writes nothing more |

**A2: Empty concept** (at Step 8) (BR-JRN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Stores the first non-empty line description as the concept; with none, the concept stays `null` and the register shows "—" |

**A3: Entries posted at the same moment** (at Step 8) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Postings of the same type and year queue on the counter row, one after another. Each gets the next number; there is no duplicate and no gap, because a posting that fails rolls the counter back with the rest |

#### API Endpoint

`POST /api/v1/journal-entries`: synchronous. **`Idempotency-Key` required** (a create that writes accounting data, so a retry must not post twice). No `If-Match` (nothing exists to guard).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{
  "date": "2026-11-12",
  "type": "DI",
  "partner": { "kind": "SUPPLIER", "id": "0193c0a1-4e00-7a10-8c01-000000000s01" },
  "concept": "Pago en efectivo a proveedor local",
  "reference": "FAC-4471",
  "lines": [
    { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000d3", "description": "Factura 4471", "debit": 12500, "credit": 0,
      "branchId": "0193c1a0-1b00-7a10-8c01-000000000101", "costCenterId": "0193c1a0-1b00-7a10-8c01-000000000c03" },
    { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a7", "description": null, "debit": 0, "credit": 12500,
      "branchId": "0193c1a0-1b00-7a10-8c01-000000000101" }
  ]
}
```

**Sample Response** `201`, `Location: /api/v1/journal-entries/0193b2a4-5c00-7d20-8e02-000000000101`, `ETag: "1"`

```json
{
  "id": "0193b2a4-5c00-7d20-8e02-000000000101",
  "number": "DI-2026-000001", "type": "DI", "origin": "MANUAL",
  "date": "2026-11-12", "periodId": "0193b1d0-3a00-7a10-8c01-00000000000b",
  "concept": "Pago en efectivo a proveedor local",
  "status": "POSTED", "currency": "GTQ", "total": 12500, "lineCount": 2,
  "reference": "FAC-4471", "reversalOf": null, "reversedBy": null, "voidReason": null,
  "partner": { "kind": "SUPPLIER", "id": "0193c0a1-4e00-7a10-8c01-000000000s01", "code": "PRV-0007", "name": "Distribuidora La Paz, S.A." },
  "lines": [
    { "lineNo": 1, "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000d3", "code": "211010101", "name": "Proveedores Locales de articulos para la vent" },
      "description": "Factura 4471", "debit": 12500, "credit": 0,
      "branch": { "id": "0193c1a0-1b00-7a10-8c01-000000000101", "code": "0101", "name": "ASTRA Zona 12", "active": true },
      "costCenter": { "id": "0193c1a0-1b00-7a10-8c01-000000000c03", "code": "03", "name": "Operaciones", "active": true },
      "businessLine": null, "project": null },
    { "lineNo": 2, "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda" },
      "description": null, "debit": 0, "credit": 12500,
      "branch": { "id": "0193c1a0-1b00-7a10-8c01-000000000101", "code": "0101", "name": "ASTRA Zona 12", "active": true },
      "costCenter": null, "businessLine": null, "project": null }
  ],
  "version": 1, "createdAt": "2026-11-12T16:20:00Z", "createdBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11",
  "updatedAt": "2026-11-12T16:20:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11"
}
```

`partner` is `null` on an entry with none; its `code` and `name` are sent only to a caller holding `supplier.read` (for a supplier) or `customer.read` (for a customer), and are `null` otherwise (UC-JRN-003).

**Sample Error** `422`

```json
{ "code": "JRN_ENTRY_UNBALANCED", "params": { "debit": 12500, "credit": 12000 }, "fieldErrors": [],
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

**Error codes:** `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_FUTURE` (409, slice 13a), `JRN_LINE_BOTH_SIDES` (422), `JRN_LINE_NO_AMOUNT` (422), `JRN_TOO_FEW_LINES` (422), `JRN_ACCOUNT_NOT_POSTING` (422), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `JRN_PARTNER_REQUIRED` (422), `JRN_PARTNER_KIND_MISMATCH` (422), `JRN_ENTRY_UNBALANCED` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-001-01 | Post from the screen | User with `journal.post`, an open period | Pick the date, two accounts, type 125.00 on each side, click "Contabilizar" | A notice with the number; the screen is ready for a new entry | "Contabilizar" was disabled until debits equalled credits; the entry opens from the notice | e2e |
| TC-JRN-001-02 | Running totals | Entry screen | Type amounts that differ | The difference is shown and the button is disabled | A line with both sides filled shows an inline error and keeps the button disabled | e2e |
| TC-JRN-001-03 | Post | Open period, two posting accounts | The sample request | `201`, `Location`, `ETag: "1"` | Number `DI-<year>-000001`, `status` `POSTED`, `total` 12500, `lineCount` 2, lines in order with their accounts; `periodId` is the date's period | api |
| TC-JRN-001-04 | Audit event | Same | `POST` | `201` | One `audit_event` `journal_entry.post` with the actor, the entry id and `after` holding number, date, total, line count | api |
| TC-JRN-001-05 | Numbers follow the year | Open 2026 and 2027, one entry posted in 2026 | Post dated 2027, then dated 2026 | `DI-2027-000001`, then `DI-2026-000002` | The sequence is per year and type | api |
| TC-JRN-001-06 | Numbers at the same moment | Open period | 20 postings sent together | Twenty `201` | Numbers 1 to 20 each used once, no gap | api |
| TC-JRN-001-07 | A failed posting leaves no gap | Open period | A posting that fails after taking its number (the audit insert is made to fail), then a normal one | The failure is `500 INTERNAL_ERROR`, the next posting is `201` | The next number is the one the failed posting would have taken; no entry or line of the failure exists | api |
| TC-JRN-001-08 | Empty concept | Open period | No `concept`; first line described "Factura 4471" | `201` | `concept` is "Factura 4471"; with no description either, `concept` is null | api |
| TC-JRN-001-09 | Invalid body | none | No `date`; `"2026-02-30"`; `"debit": 12.5`; `"debit": -1`; 501 lines; a 201-character concept; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `INVALID_FORMAT`, `INVALID_FORMAT`, `OUT_OF_RANGE`, `TOO_LONG`, `TOO_LONG`, `UNKNOWN_FIELD`, each on its path; nothing written | api |
| TC-JRN-001-10 | Every fault in one answer | none | A bad date and a bad amount together | `400` | `fieldErrors` lists both | api |
| TC-JRN-001-11 | Both sides on a line | Open period | Line 2 with debit and credit above zero | `422 JRN_LINE_BOTH_SIDES` | `params.line` is 2; nothing written | api |
| TC-JRN-001-12 | A line with no amount | Open period | Line 2 with debit 0 and credit 0 | `422 JRN_LINE_NO_AMOUNT` | `params.line` is 2 | api |
| TC-JRN-001-13 | One line, or two lines of which one is empty | Open period | One line; two lines with one at zero | `422 JRN_TOO_FEW_LINES` for the first, `422 JRN_LINE_NO_AMOUNT` for the second | `params.minimum` is 2 | api |
| TC-JRN-001-14 | Unbalanced | Open period | Debit 12500, credit 12000 | `422 JRN_ENTRY_UNBALANCED` | `params.debit` 12500, `params.credit` 12000; nothing written; no number taken | api |
| TC-JRN-001-15 | One cent of difference | Open period | Debit 10000, credit 10001 | `422 JRN_ENTRY_UNBALANCED` | Compared as integers, no tolerance | api |
| TC-JRN-001-16 | Grouping account | Open period | A line on account `1` (`GROUP`) | `422 JRN_ACCOUNT_NOT_POSTING` | `params.account` is `1` | api |
| TC-JRN-001-17 | Inactive account | A posting account set inactive by a fixture | A line on it | `422 JRN_ACCOUNT_INACTIVE` | `params.account` is its code | api |
| TC-JRN-001-18 | Account that requires a dimension | A posting account with `requireCostCenter` and `requireProject` on | A line on it with neither; with the cost centre only; with both | `422 JRN_LINE_DIMENSION_REQUIRED`, `dimension` `COST_CENTER`; then `PROJECT`; then `201` | `params.line` and `params.account`; nothing written by the refusals | api |
| TC-JRN-001-19 | Unknown account and another tenant's | Account of tenant A | A random id; the id of A's account as a user of B | `400 VALIDATION_FAILED` for both | `REFERENCE_NOT_FOUND` on `lines[0].accountId`, the same body | api |
| TC-JRN-001-20 | No period for the date | 2030 not opened | Date in 2030 | `409 JRN_PERIOD_MISSING` | `params.year` 2030, `params.month`; no number taken | api |
| TC-JRN-001-21 | Closed period | Period of the date closed | `POST` | `409 JRN_PERIOD_CLOSED` | `params.year` and `params.month`; nothing written | api |
| TC-JRN-001-22 | Period closed between validation and posting | Open period; the posting held after validation | Close the period, then let the posting continue | `409 JRN_PERIOD_CLOSED` | The check is made under the lock; no entry, no number | api |
| TC-JRN-001-23 | Checks run in order | Closed period, unbalanced entry | `POST` | `422 JRN_ENTRY_UNBALANCED` | The balance is checked before the period | api |
| TC-JRN-001-24 | Replayed key | Open period | The same request twice with one key | The same `201` twice | One entry, one audit event, one number | api |
| TC-JRN-001-25 | Missing key, reused key | Open period | No header; one key with two different bodies | `400 VALIDATION_FAILED`; `422 IDEMPOTENCY_KEY_REUSED` | Nothing posted in either case | api |
| TC-JRN-001-26 | Posted lines cannot change | A posted entry | `UPDATE` and `DELETE` of its lines as the application role; `UPDATE` of its date, total or number | The database refuses each | `permission denied` for the lines; the entry accepts only the columns of a void, and `status` moves only from `POSTED` to `VOIDED` | api |
| TC-JRN-001-27 | No permission | User without `journal.post` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `journal.post`; nothing written | api |
| TC-JRN-001-28 | Missing XSRF header | User with `journal.post` | No header | `403 CSRF_TOKEN_INVALID` | Nothing written | api |
| TC-JRN-001-29 | Tenant isolation | Open periods in tenants A and B | Post as a user of B | `201` with B's own number sequence | A's counter and entries unchanged; B's first number is 1 | api |
| TC-JRN-001-30 | Amounts at the cap | Open period | Debit and credit of 1 000 000 000 000; then 1 000 000 000 001 | `201`; then `400 VALIDATION_FAILED` | `OUT_OF_RANGE` on `lines[0].debit` with `min` and `max` | api |
| TC-JRN-001-31 | A lock held too long | Open period; another posting holds the counter row | `POST` | `503 SERVICE_UNAVAILABLE` with `Retry-After` | Nothing is written; the same request goes through when the lock is gone and gets the next number | api |
| TC-JRN-001-32 | The calendar keeps the day | Browser 14 hours ahead of UTC, and 11 behind | Open the calendar of the date field and pick the 15th | The field reads the 15th of that month | The same in both browsers: the day picked never shifts | e2e |
| TC-JRN-001-33 | Reference | Open period | `"reference": "  FAC-4471 "`; then 31 characters; then one with a tab | `201`; then `400 VALIDATION_FAILED` twice | Stored and answered as `FAC-4471`, also in the audit event's `after`; `TOO_LONG` with `max` 30, then `INVALID_FORMAT`, on `reference`; a blank reference is no reference | api |
| TC-JRN-001-34 | Reference on screen | Open period | Type a reference on the entry screen and post | The entry's detail shows it | In the journal book: TC-FIN-002-01 | e2e |
| TC-JRN-001-35 | Dimensions stored and answered | Open period, one value of each kind | Line 1 with all four, line 2 with the branch only | `201` | Each line answers its values with id, code and name, the others `null`; the stored columns hold the ids | api |
| TC-JRN-001-36 | Unknown dimension values | A business line's id; a cost centre of another tenant; a random id | As `costCenterId` of line 2 | `400 VALIDATION_FAILED` each time | `REFERENCE_NOT_FOUND` on `lines[1].costCenterId`, the same body; nothing written | api |
| TC-JRN-001-37 | Inactive dimension value | An inactive project; an inactive branch | On line 1 | `422 JRN_LINE_DIMENSION_INACTIVE` | `params.line` 1, `params.dimension` and `params.code`; nothing written | api |
| TC-JRN-001-38 | The database keeps the dimension rules | An account requiring a cost centre; an inactive business line; a business line's id | As the owner role: a manual line without the cost centre; a line carrying the inactive value; the business line's id in `cost_center_id` | The database refuses each | The guard for the first two, the foreign key for the third; a reversal's line with the inactive value is accepted (TC-JRN-004-19) | api |
| TC-JRN-001-39 | Dimensions on the entry screen | Seeded demo tenant (`411010101` requires a cost centre and a business line, defaults 02 and 05) | Pick the branch, a line on `411010101` and one on a cash account, post | The first line is filled with 02 and 05 and marked required; the detail shows both lines' values | Clearing a required value disables "Contabilizar" | e2e |
| TC-JRN-001-40 | An inactivation waits for the posting | A cost centre; a posting with it held after its lines are inserted | Make the value inactive from another session, then let the posting commit | The inactivation waits, then commits | The line keeps the value; the next posting with it gets `JRN_LINE_DIMENSION_INACTIVE` | api |
| TC-JRN-001-41 | The database locks the values a direct insert carries | Active values of the four kinds | As the owner role, insert a manual entry's lines carrying them and keep the transaction open; from another session, lock each value for an update without waiting | Each lock is refused while the insert is open | The guard locks every value it reads, not only an inactive one | api |
| TC-JRN-001-42 | The accountant posts with dimensions | The accountant (`journal.post`, `dimension.read`, no write on dimensions or accounts) | On the entry screen, a line on `411010101` (requires a cost centre and a business line) and one on cash; post | Posted; the required values came from the account's defaults | The pickers list the values for a user who cannot change them | e2e |
| TC-JRN-001-43 | The entry's class (slice 12e) | Open period | No `type`; `AJ`; `AP`; `DI`; then `RV`, `IN`, `XX` | `201` four times: `DI-<year>-000001`, `AJ-<year>-000001`, `AP-<year>-000001`, `DI-<year>-000002`; `400 VALIDATION_FAILED` for the others | `NOT_ALLOWED_VALUE` on `type`; origin `MANUAL`; each class its own series | api |
| TC-JRN-001-44 | A partner is required (E20) | An account that requires a supplier, no partner directory deployed | A line on it, no partner | `422 JRN_PARTNER_REQUIRED` | `params.line`, `params.account`, `params.partnerKind`; nothing written, no number taken | api |
| TC-JRN-001-45 | The partner's shape (E2, E19) | Open period, no partner directory deployed | A well-formed partner; then `type` `ZZ` with a partner of kind `TERCERO` (not a kind), no `id` and an extra field; then `partner` `null` | `400 VALIDATION_FAILED` twice, then `201` | `REFERENCE_NOT_FOUND` on `partner.id`; errors on `type`, `partner.kind`, `partner.id` and `partner.extra` in one answer; the `null` partner is none; nothing written by the refusals | api |
| TC-JRN-001-46 | The database keeps the partner (BR-JRN-017) | An account that requires a supplier | As the owner role: a manual entry's line on it with no partner or a customer; a partner on a module's entry; a kind without an id; lines inserted with another partner than their entry's; a reversal with another partner | Each refused, except the lines, which carry their entry's partner; a reversal copies the original's partner after the account's kind changed | `journal_entry_line_account_guard`, `journal_entry_partner_ck`, `journal_entry_line_copy_entry`, `journal_entry_insert_guard` | api |
| TC-JRN-001-47 | The partner against the company's customers and suppliers (E19, E21) | `partners` deployed; the payables account requires a supplier; a supplier pending approval | A customer on the payables line; another company's customer; a customer's id as a supplier; the pending supplier; a customer on lines that require none | `422 JRN_PARTNER_KIND_MISMATCH`; `400` with `REFERENCE_NOT_FOUND` on `partner.id` twice; `201`; `201` | The lines carry the supplier; a poster without `supplier.read` gets its kind and id with `code` and `name` null | api |
| TC-JRN-001-48 | A month not reached (E22, slice 13a) | The next month's period `FUTURE` | `POST` dated in it | `409 JRN_PERIOD_FUTURE` | `params.year`, `params.month`; no number taken; the database refuses the same insert as the owner role (the period is not `OPEN`) | api |
| TC-JRN-001-49 | The month opens at its first posting (A-open, slice 13a) | The current month's period still `FUTURE` (the clock moved past its first day) | `POST` dated today | `201` | The period is `OPEN`, `version` one higher, `updatedBy` null; one `audit_event` `period.open` by the system, `CRITICAL` | api |
| TC-JRN-001-50 | Two first postings at once (A-open, slice 13a) | The current month `FUTURE` | Two postings sent together | Both `201` | One `period.open` event; no deadlock | api |
| TC-JRN-001-51 | A document of a closed month posts late (A-late, slice 13b, BR-JRN-018) | March closed, April open, today 15/04 | `Postings.post` of a bank movement dated 10/03; another dated 02/04; `postingDate(10/03)`; on 05/01/2027, December closed, one dated 20/12 | Dated 15/04 in April's period, `document_date` 10/03; the second on its own date; `postingDate` 15/04; the last dated 05/01/2027, numbered `IN-2027-` | The audit event carries `date` and `documentDate`; each case rolled back before its commit (the ledger has no document) | api |
| TC-JRN-001-52 | A late document still refuses (E4, E5, E22; slice 13b) | March closed | A document of April with April closed; one of March with April closed; one of a `FUTURE` June; one of 2025; one of March on 05/01/2027 with 2027 not opened | `JRN_PERIOD_CLOSED` for April twice; `JRN_PERIOD_FUTURE`; `JRN_PERIOD_MISSING`; `JRN_PERIOD_MISSING` for 2027 | Nothing written | api |
| TC-JRN-001-53 | The database dates a document's entry (BR-JRN-018, `V20261209000700`) | March closed, April open | As the application role: an entry dated 15/04 for a document of 02/04; one for a document of 10/03; one naming no document date; a document date after the entry's; a depreciation run's and an opening load's entry dated after their closed month; a document date on a manual entry | `BR-JRN-018` refusal; accepted; accepted with `document_date` = entry date; `BR-JRN-018` refusal; refused twice (ADR-0023 amendment 1, point 1); `journal_entry_document_date_ck` | `journal_entry_insert_guard` | api |
| TC-JRN-001-55 | Every module's document of a closed month (BR-JRN-018; ADR-0023 amendment 1, point 1) | Documents recorded on 26/11; then 03/12 with November closed (`integrations`, `ClosedMonthDocumentsApiTest`) | A bank movement of 20/11; a supplier invoice of 10/11 and its payment of 20/11; a credit sale of goods of 30/11 and its receipt of 30/11; then from lines of November's statement a bank movement, a card settlement, a cheque's return and a deposit's correction | The first five post their entries (the sale's `MAIN` and `COST`) on 03/12 with `document_date` their own date; the four from a line `409 JRN_PERIOD_CLOSED` with month 11 | No line claimed | api |
| TC-JRN-001-54 | The migration gives each document's entry its date (`V20261209000700`; db-reviewer 2026-12-08) | A scratch database migrated to `V20261209000100`; two companies, each with a posted and a voided bank movement's entry, the reversal and a manual entry | Migrate to `V20261209000700` | Each document's entry carries its own date as `document_date`, in both companies; the reversals and manual entries none | FORCE back on `journal_entry`; `journal_entry_void_only_tg` enabled again; `journal_entry_document_date_ck` validated | api |
| TC-JRN-001-56 | An employee as the partner (E19, E21; slice 14b stage 4, BR-JRN-017 and BR-COA-008 as revised) | `partners` deployed; an account that requires an employee; an employee `INACTIVO`; another company's employee | A manual entry on the account naming the inactive employee; one naming a supplier; one naming the other company's employee; the register filtered by the employee; the entry read with and without `employee.read`; its void | `201`; `422 JRN_PARTNER_KIND_MISMATCH`; `400 VALIDATION_FAILED`; `200` | The entry and its lines name `EMPLOYEE` and the employee's id; `params.partnerKind` `EMPLOYEE`; `REFERENCE_NOT_FOUND` on `partner.id`; the register holds that entry alone; the employee's `code` and `name` only for `employee.read`; the reversal names the employee | api |

### UC-JRN-002: List journal entries

**Goal:** The user finds entries by date, number, state or account.

**Description:** Returns the entries of the tenant, newest first, in pages. Each item is a summary without its lines (UC-JRN-003 gives them). Voided entries and their reversals are both listed (BR-FIN-001).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Contabilidad, Partidas, or changes a filter |

**Preconditions:** Permission `journal.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-FIN-001, BR-JRN-017, BR-APR-005

**Prototype:** `VISTAS.partidas` L2157-2175 and `tablaPartidas` L2177-2194 (filter by origin only; columns Número, Fecha, Concepto, Origen, Importe, Estado; newest first; no search, no pages). Deliberate differences: date range, state, type and account filters, a text search, pages, and the sort the use case documents; the number of lines instead of a "Manual or Automática" origin column (a module's entry reads its origin beside its type, increment 6a).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the register; the range is the current year |
| 2 | Web | Sends `GET /api/v1/journal-entries?from=2026-01-01&to=2026-12-31` |
| 3 | System | Selects the tenant's entries with `entry_date` in the range and the other filters, ordered by the sort, and takes `size + 1` rows |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows number, date, concept ("—" when empty), type, state as a tag ("Contabilizada" or "Anulada"; a reversal also reads "Reversión de ..."), the total and the number of lines. A row opens the detail (UC-JRN-003). An entry with a document carries it (`document`), which the detail links to |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `journal.read` |

**E2: Invalid list parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a date that does not parse, `from` after `to`, a `status` or `type` outside its set, a malformed `accountId`, a `partnerKind` outside `CUSTOMER`, `SUPPLIER` and `EMPLOYEE`, a malformed `partnerId` or one sent without `partnerKind` (reported on `partnerKind`) or a `q` over 100 characters gives `QUERY_PARAM_INVALID`, and so does a `q` sent with a range longer than 366 days (no index can serve a contains-search under RLS, so a search reads at most a year), and a `page` whose rows lie past the first 10 000 (`page` × `size` over 10 000: a narrower date range finds them); a sort field outside the whitelist gives `SORT_FIELD_INVALID`; `size` above 200 or below 1 gives `PAGE_SIZE_INVALID`. All `400` |

#### Alternative Flows

**A1: Search by text** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types in the search box |
| 2 | Web | Sends `q`, which matches the number or the concept, ignoring case (not accents: the database has no accent-folding collation), after the box has been idle for 300 ms |

#### API Endpoint

`GET /api/v1/journal-entries`: synchronous. Pagination mode **offset** (`page`, `size`; default 50, at most 200): a register is bounded by the date range and browsed by a person. Filter whitelist: `from` and `to` (dates, default 1 January and 31 December of the current year in `America/Guatemala`), `status` (repeatable, `POSTED` or `VOIDED`), `type` (repeatable, `DI`, `AJ`, `IN`, `EG` or `TB`; `CO` with increment 6c-1; since slice 12e `AP` and `RV`, and `AJ` names manual adjustments only), `accountId` (entries with a line on that account), `partnerKind` and `partnerId` (since slice 12e: the entries naming a partner of that kind, or that partner; `partnerId` needs `partnerKind`), `q` (number or concept, at most 100 characters). Default sort `-date` (date descending, then number descending, then `id`); sortable fields: `date`, `number`.

**Counts:** none (`hasNext`). The screen never shows a total it does not have.

**Sample Response** `200`, shortened

```json
{
  "items": [
    { "id": "0193b2a4-5c00-7d20-8e02-000000000101", "number": "DI-2026-000001", "type": "DI", "origin": "MANUAL",
      "date": "2026-11-12", "periodId": "0193b1d0-3a00-7a10-8c01-00000000000b", "concept": "Pago en efectivo a proveedor local",
      "status": "POSTED", "currency": "GTQ", "total": 12500, "lineCount": 2,
      "reference": null, "reversalOf": null, "reversedBy": null, "voidReason": null, "document": null,
      "version": 1, "createdAt": "2026-11-12T16:20:00Z", "createdBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11",
      "updatedAt": "2026-11-12T16:20:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11" },
    { "id": "0193b2a4-5c00-7d20-8e02-000000000102", "number": "IN-2026-000001", "type": "IN", "origin": "TREASURY",
      "date": "2026-11-12", "concept": "Depósito de efectivo", "status": "POSTED", "total": 500000, "lineCount": 2,
      "reference": "BOL-778812", "document": { "type": "BANK_MOVEMENT", "id": "0193d0b1-2c00-7a10-8c01-000000000m01", "purpose": "MAIN" },
      "…": "the other fields as above" }
  ],
  "page": { "size": 50, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-002-01 | Register on screen | Entries of this year, one voided with its reversal | Open the register | Rows newest first; the voided entry reads "Anulada" and its reversal "Reversión de ..." | A row opens its detail | e2e |
| TC-JRN-002-02 | Default range and order | Entries in this year and last year | `GET` | Only this year's entries | Ordered by date descending, then number descending | api |
| TC-JRN-002-03 | Order with a tie | Three entries on one date | `GET` | Ordered by number descending inside the date | No entry repeated or skipped between pages of size 2 | api |
| TC-JRN-002-04 | Sort by number | Entries | `sort=number`, `sort=-number` | Ascending, then descending | The last key is `id` | api |
| TC-JRN-002-05 | Date range | Entries on several dates | `from` and `to` inside the data | Only the entries in range, both ends included | `from` alone keeps the default `to` of its own year | api |
| TC-JRN-002-06 | Filters | Posted and voided entries, two accounts | `status=VOIDED`; `type=RV`; `accountId` of an account used by one entry | Only matching entries | Two filters together narrow the result | api |
| TC-JRN-002-07 | Text search | Entries with different concepts | `q=papeler`; `q=DI-2026-000003` | Entries whose concept or number contains it | Case-insensitive | api |
| TC-JRN-002-08 | A voided entry and its reversal both appear | A voided entry | `GET` | Both rows | The original has `status` `VOIDED` and `reversedBy`; the reversal has `reversalOf`, `reference` and type `RV` | api |
| TC-JRN-002-09 | Items have no lines | Entries | `GET` | `lineCount` is present | No `lines` field | api |
| TC-JRN-002-10 | Pages | 120 entries | `size=50`, then `page=2`, `page=3` | 50 with `hasNext` true, 50 true, 20 false | `size=201` gives `400 PAGE_SIZE_INVALID` | api |
| TC-JRN-002-11 | Invalid parameters | none | `from=2026-13-01`; `from` after `to`; `status=OTHER`; `sort=concept`; an unknown parameter; `q` of 101 characters | `400` for each | `QUERY_PARAM_INVALID` with `params.param`, `SORT_FIELD_INVALID` with `params.allowed` `["date","number"]` | api |
| TC-JRN-002-12 | No permission | User without `journal.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `journal.read` | api |
| TC-JRN-002-13 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B, also with `accountId` of A's account | Only B's entries, none for A's account | No id of A appears | api |
| TC-JRN-002-15 | A module's entry in the register | A bank deposit (UC-TRE-007) | `GET`; `type=IN` | The deposit's entry with `origin` `TREASURY`, `type` `IN`, `reference` the bank's reference and `document` `{ type: BANK_MOVEMENT, id, purpose: MAIN }`; a manual entry has `document` null | `type=TB` gives only transfers | api |
| TC-JRN-002-16 | The partner filters are checked (slice 12e) | none | `partnerKind=TERCERO` (not a kind); `partnerId` without `partnerKind`; `partnerId=x` with a kind; `partnerKind=CUSTOMER` | `400 QUERY_PARAM_INVALID` three times, then `200` | `params.param` is `partnerKind`, `partnerKind`, `partnerId` | api |
| TC-JRN-002-17 | The register by partner at volume (slice 12e) | The projected 12-month volume, one supplier of 100 on every twentieth manual entry | `partnerKind=SUPPLIER&partnerId=…` over the year, first page | Within the register's budget | The plan uses `journal_entry_partner_idx` (`JournalIndexPlanTest`, volume tag) | api |
| TC-JRN-002-18 | The register by partner (slice 12e) | `partners` deployed; an entry naming a supplier, one naming a customer, one with none | `partnerKind` and `partnerId` of the supplier; `partnerKind=CUSTOMER`; the customer kind with the supplier's id; no filter | The supplier's entry; the customer's; none; the three | | api |
| TC-JRN-002-14 | Filters and sort on screen | A voided entry of today and its reversal | Choose type "Reversión" ("Ajuste" until slice 12e stage 2), then an account, then click the Número header twice | Only reversals; the account narrows the list; the header reads ascending, then descending | Type, account and sort are in the URL | e2e |

### UC-JRN-003: Get one journal entry

**Goal:** The user reads an entry with its lines.

**Description:** Returns one entry with all its lines, in line order, each with its account's code and name and its dimension values (code and name, read through `org`). **Revision 12f** (designed 2026-12-08): an entry of an opening load of stock (origin `INVENTORY`, type `AP`, `documentType` `STOCK_OPENING`) names its load, and the entry's page links the load's page (UC-INV-020) for `stock_cost.read`, as it links the other documents (ADR-0016, amendment 4).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens a row of the register, or follows a link to an entry |

**Preconditions:** Permission `journal.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-JRN-017, BR-APR-005

**Prototype:** `verPartida` L2196-2220 (number, date, concept, origin, status, reversal notes, lines, totals; only "Cerrar"). Deliberate differences: a link for the voided or reversal counterpart; the void action is offered here (UC-JRN-004).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/journal-entries/{id}` |
| 2 | System | Reads the entry and its lines under RLS, lines ordered by `line_no`; since slice 12e, for an entry naming a partner, asks `ledger.api.PartnerDirectory` for its code and name only when the caller holds `supplier.read` (a supplier) or `customer.read` (a customer); otherwise the partner is its kind and id (BR-JRN-017; the register's items likewise) |
| 3 | System | Answers `200` with the entry and `ETag: "<version>"` |
| 4 | Web | Shows number, date, concept, type, state, the lines with account code and name and the dimension values each carries (branch, cost centre, business line and project as code and name; a kind the line does not carry is left out), the total, and for a voided entry its reason and a link to the reversal; for a reversal a link to the original. An entry with a document reads its origin ("Movimiento bancario") with a link to the document's page (UC-TRE-006); designed with increment 6c-2, a supplier payment's entry reads "Pago a proveedor" with a link to the payment's page (UC-PAY-007) for a user with `payment.read`; since increment 7b-1 (web 2026-11-25), a sale's entry reads "Venta" and its cost entry (purpose `COST`) "Costo de venta", each with a link to the sale's page (UC-SAL-002) for a user with `sale.read`; designed with increment 7b-2, a receipt's entry reads "Cobro" with a link to the receipt's page (UC-SAL-008) for a user with `receipt.read`; built with increment 7d, a cash deposit's entry reads "Depósito de caja" and a session's close "Cierre de caja", each with a link to the session's page (UC-POS-002) for a user with `cash.read`, or with `cash.operate` for one's own session; built with increment 10a (web 2026-11-27), a card settlement's entry reads "Liquidación de tarjetas" with a link to its page for `bank.read`; built with increment 10a-2 (2026-11-27), a cheque return's entry reads "Cheque devuelto" with a link to its receipt for `receipt.read`, and a deposit correction's "Corrección de depósito de caja"; a deposit's entry names the deposit (`document.id`), so the page asks UC-POS-001 for the session holding it (`GET /cash-sessions?depositId=…`, which finds only one's own session without `cash.read`) and links to it when it answers one (the fix round of 7d, 2026-11-26, P14: no change to the ledger's answer). A deposit correction's entry (`CASH_DEPOSIT_CORRECTION`) links to its session the same way, through `GET /cash-sessions?correctionId=…` (the 10a-2 fix round, 2026-11-27). "Anular partida" is offered to a user with `journal.void` on a posted entry that is not a reversal and has no document (BR-JRN-014), disabled for whoever posted it with "Usted registró esta partida: debe anularla otra persona." (BR-APR-007, UC-JRN-004 E11) |

#### Error Flows

**E1: Entry not found** (at Step 2) `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant or is not a UUID. Answers `404`, the same in the three cases |

**E2: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`, whether or not the id exists |

#### API Endpoint

`GET /api/v1/journal-entries/{id}`: synchronous, nothing beyond `API_CONVENTIONS.md`.

**Sample Response** `200`, `ETag: "1"`: the entry of UC-JRN-001 with its `lines`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-003-01 | Detail on screen | A posted entry | Open it from the register | Number, lines with account code and name, totals | A voided entry shows its reason and a link to its reversal | e2e |
| TC-JRN-003-02 | Body and ETag | A posted entry | `GET` | `200` | `ETag` equals `version`; lines ordered by `lineNo`; every field present, `null` when empty | api |
| TC-JRN-003-03 | Unknown id | none | Random UUID | `404 RESOURCE_NOT_FOUND` | | api |
| TC-JRN-003-04 | Tenant isolation | Entry of tenant A | `GET` as a user of B | `404 RESOURCE_NOT_FOUND` | Same body as TC-JRN-003-03 | api |
| TC-JRN-003-05 | Id is not a UUID | none | `/journal-entries/abc` | `404 RESOURCE_NOT_FOUND` | | api |
| TC-JRN-003-06 | No permission | User without `journal.read` | Existing id | `403 AUTH_FORBIDDEN` | Same answer for a random id | api |
| TC-JRN-003-07 | A module's entry | A bank deposit's entry, then its void | `GET` the entry and its reversal | The entry has `document` and `origin` `TREASURY`; the reversal has `document` null, `origin` `REVERSAL` and `reference` the entry's number | The lines are the movement's (line 1 the bank account) | api |
| TC-JRN-003-08 | A module's entry on screen | A bank deposit the spec records as the finance manager (voided in `finally` by the administrator, BR-APR-007; the movement's page shows "Anular movimiento" disabled with the reason to its recorder) | Open its entry from the movement's page | The entry reads "Movimiento bancario" with a link back to the movement; no "Anular partida" | The link opens the movement | e2e |
| TC-JRN-003-09 | The partner's name for who may read it (slice 12e) | `partners` deployed; an entry naming a supplier | `GET` as a reader with `supplier.read`, then as one without | `200` both | The first has the partner's `code` and `name`; the second its `kind` and `id` with `code` and `name` null | api |
| TC-JRN-003-10 | The lines grouped by account (N-21 c, T-PRICE, web only) | An entry of three lines: 211010101 debit 100.00 and debit 25.00, 111010101 credit 125.00 | "Agrupar por cuenta" on the entry's page, then off again | Two rows: 211010101 debit 125.00 "2 líneas agrupadas", 111010101 credit 125.00; off, the three lines; the totals 125.00 throughout | The entry keeps its three lines; voided in `finally` | e2e |

### UC-JRN-004: Void a journal entry

**Goal:** The user cancels a posted entry without erasing it.

**Description:** Creates a reversal (debits and credits swapped, the partner copied, type `RV`; `AJ` until slice 12e) and marks the original voided with the reason. Both stay in the books and net to zero (BR-JRN-005, BR-FIN-001). The reversal is dated like the original and posted into its period, so a closed period refuses the void; since slice 12e (ADR-0021) the user may date it later instead, on or after the original's date in an open period, and the original's own period may then be closed.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Anular partida" on the detail of a posted entry, writes the reason and confirms |

**Preconditions:** Permission `journal.void`. The user did not post the entry (BR-APR-007). The entry is posted, is not a reversal and belongs to no document (BR-JRN-014). The period of the reversal's date (the original's, or the date the user chose) is open. (10a, built 2026-11-26) No line of it is matched in a closed bank reconciliation (BR-TRE-013).

**Postconditions (Success):** The original is `VOIDED` with `void_reason` and `reversed_by`, its `version` one higher; a reversal exists with status `POSTED`, type `RV`, origin `REVERSAL`, the chosen date or the original's, `reversal_of` and `reference` pointing at the original, the lines swapped, the original's partner, and the next `RV` number of its date's year; two audit events exist (`journal_entry.void`, `journal_entry.post`).

**Rules:** BR-JRN-004, BR-JRN-005, BR-JRN-006, BR-JRN-008, BR-JRN-013, BR-JRN-017, BR-NUM-001, BR-APR-005, BR-APR-007, BR-TRE-013

**Prototype:** `anularPartida` L758-774 (the reversal through `crearPartida` with the lines swapped, type taken from the origin map so `AJ`, original marked `ANULADA` with `motivo` and `reversaId`), reached only from the sale void `anularVenta` L1036. Deliberate differences: a manual action with a required reason and its own permission; a reversal cannot be voided; the void is atomic (the prototype can stop after the first of two reversals when the period is closed); both events are audited; the reversal has no generated concept text.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular partida"; a dialog shows the number, says that a reversal will be created and the original stays visible as annulled, and asks for the reason and, since slice 12e (the web with stage 2), the reversal's date, the original's by default. The user writes the reason and confirms |
| 2 | Web | Sends `POST /api/v1/journal-entries/{id}/void` with `{ "reason": "...", "reversalDate": "..." }` (the date only when it differs from the original's), `If-Match: "<version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request", validates the body (`reason` 1 to 500 characters after trimming; `reversalDate` absent, `null` or a valid date) and reads the entry under RLS |
| 4 | System | Checks that the entry is `POSTED`, not a reversal (BR-JRN-008), not a module's entry (BR-JRN-014), and that the user did not post it (E11, BR-APR-007; the entry's `created_by`, which never changes); then that a `reversalDate` is not before the entry's date (E13, BR-JRN-008) |
| 5 | System | In one transaction: takes a shared lock on the period of the reversal's date (the original's date when none was sent) and checks that it exists (E14) and is open (E3, BR-JRN-004); locks the original; asks the void holds (E12); takes the next `RV` number of the reversal date's year (BR-NUM-001); inserts the reversal on that date and its lines (the same accounts in the same order, each debit and credit swapped, descriptions, dimension values and the partner copied, whatever their state or the accounts' settings now: BR-JRN-013, BR-JRN-017); then updates the original where the id and the version match and the status is `POSTED`, setting `VOIDED`, the reason and `reversed_by` (the reversal comes first because `reversed_by` points at it, and the database checks that the pair mirrors each other), and raising the version |
| 6 | System | Inserts the `audit_event` `journal_entry.void` on the original (`after` holds the reason and the reversal's number, and since slice 12e its date) and `journal_entry.post` on the reversal (`after` holds its number and `origin` `REVERSAL`) |
| 7 | System | Answers `200` with the original (now `VOIDED`, `reversedBy` set, with its lines) and the new `ETag` |
| 8 | Web | Shows the original as annulled with a link to the reversal, and a saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `journal.void`, whether or not the id exists |

**E2: Entry not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant or is not a UUID. Answers `404`, the same in the three cases |

**E3: Period closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the reversal's date (the original's when none was sent) is closed. Answers `409` with `params.year` and `params.month`; nothing changes and no number is taken. A document's void through `Postings.voidFor` is dated today when its entry's month is closed (A4) and answers this code only when the current month is closed too |
| 2 | Web | Says the period is closed and, for a user with `period.reopen`, points to the periods screen; for a manual entry it suggests a later date in an open period (stage 2) |

**E4: Already voided** (at Step 5) `JRN_ENTRY_NOT_POSTED` (BR-JRN-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry is `VOIDED`, including when two requests void it at the same moment: the second finds the status changed. Answers `409`; nothing changes |

**E5: A reversal** (at Step 4) `JRN_ENTRY_IS_REVERSAL` (BR-JRN-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry is a reversal. Answers `422`; nothing changes. The web does not offer the action on a reversal |

**E10: The entry belongs to a document** (at Step 4) `JRN_ENTRY_BELONGS_TO_DOCUMENT` (BR-JRN-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry was posted by a module for a document (a bank movement, a supplier invoice or payment; designed with 7b-1, a sale's entry or cost entry, `SALE`, voided by UC-SAL-004; designed with 7b-2, a receipt's entry, `RECEIPT`, voided by UC-SAL-010; designed with 7d, a cash deposit's or a session close's entry, `CASH_DEPOSIT`, voided by UC-POS-006, or `CASH_SESSION`, which nothing voids; built with 10a, a card settlement's, `CARD_SETTLEMENT`, voided by UC-TRE-018; built with 10a-2, a deposit correction's, `CASH_DEPOSIT_CORRECTION`, voided by UC-POS-011, and a cheque return's, `RECEIPT_RETURN`, voided by UC-SAL-012). Answers `409` with `params.documentType` and `params.documentId`; nothing changes |
| 2 | Web | The detail does not offer "Anular partida" on such an entry; it links to the document, which is voided there (UC-TRE-008) |

**E6: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-JRN-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason` gives `REQUIRED`; one over 500 characters gives `TOO_LONG` with `max`; any other field gives `UNKNOWN_FIELD`. Answers `400`; nothing changes |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E7: Stale version** (at Step 5) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the entry is still `POSTED`. Answers `412` with `params.current` |
| 2 | Web | Reloads the entry |

**E8: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E9: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and changes nothing |

**E11: Whoever posted it voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user posted the manual entry (`created_by`), administrator included. Answers `422` with `params.document` `JOURNAL_ENTRY`; nothing changes and no number is taken. The database refuses it too (`journal_entry_void_only: an entry of origin `MANUAL` whose void names `updated_by` equal to `created_by`; a module's entry is voided from its document, under its document's own author`) |
| 2 | Web | For whoever posted it, the entry's page shows "Anular partida" disabled with "Usted registró esta partida: debe anularla otra persona." (UC-JRN-003) |

**E12: Matched in a closed bank reconciliation** (at Step 5) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26; Claude's choice for the user: the manual void is bound too, since a manual entry on a bank's ledger account is a book item of the reconciliation)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line of the manual entry is on a bank account's ledger account and matched in a `CERRADO` bank reconciliation: after locking the original, the void asks `ledger.api.EntryVoidHolds` (implemented by `treasury`), which refuses. Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no `RV` number is kept. The database refuses it too (treasury's guard on `journal_entry`). Tested under UC-TRE-013 (TC-TRE-013-09, TC-TRE-013-11). Since slice 12e stage 1b (BR-TRE-013 as revised, user decision 2026-12-07, conflict #13) the void holds receive the reversal date (A3): a closed month that ends before it does not hold the void, the entry staying matched in it and its reversal a book item of its own month; with no date, or a date in that month, refused as before (TC-TRE-013-17). Since slice 13b a document's void across its closed month (A4) is asked the same way, with its reversal dated today (BR-TRE-013 as revised by conflict #14, the user 2026-12-08; TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024) |

**E13: A reversal date before the entry** (at Step 4) `JRN_REVERSAL_DATE_BEFORE_ENTRY` (BR-JRN-008, ADR-0021), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reversalDate` is before the original's date. Answers `422` with `params.date` (the original's date); nothing changes and no number is taken |
| 2 | Web | The date field does not offer a date before the entry's (stage 2) |

**E14: No period for the reversal's date** (at Step 5) `JRN_PERIOD_MISSING` (BR-PER-004), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year of the chosen `reversalDate` has not been opened. Answers `409` with `params.year` and `params.month`; nothing changes and no number is taken |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar" in the dialog. Nothing is sent |

**A2: The period is closed while the void runs** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period (UC-PER-003) waits for the void to finish, as for a posting; a void that starts after the close is E3 |

**A3: A later reversal date** (at Step 2) (BR-JRN-005, BR-JRN-008, ADR-0021), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses a later date in the dialog, such as the first day of the open month when the entry's month is closed |
| 2 | System | Posts the reversal on that date into that date's period; the original stays in its own period (open or closed) and only its status, reason and `reversed_by` change. The two sit in different periods' balances; both stay in the books (BR-FIN-001). A `null` date is the original's. A document's entry has no such choice: `Postings.voidFor` dates it by A4 |

**A4: A document's void across a closed month** (at Step 5) [api], since slice 13b (BR-JRN-019; ADR-0023, ADR-0016 amendment 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only `Postings.voidFor` and `Postings.checkVoid`, a module voiding its document. The period of the entry's date is read under its shared lock: open, the reversal keeps the entry's date, as before; closed, the reversal is dated today in the current month, taken under its shared lock (A-open of UC-JRN-001 first), and the original stays in its closed month. `checkVoid` answers the same refusal before the document changes; asked with `keepDate`, it keeps the entry's own month and a closed one refuses (`JRN_PERIOD_CLOSED`): a sale, undone after its closed month only by a credit note (BR-JRN-019, a-12; UC-SAL-004 E7; TC-JRN-004-38). The void holds (E12) are asked with the reversal's date whenever it is not the entry's own, as a manual void's chosen date is: a closed bank reconciliation of a month that ends before today keeps the entry as it matched it, and the reversal is an unmatched book item of its own month (BR-TRE-013 as revised by conflict #14, the user 2026-12-08; ADR-0023 amendment 1, point 5; TC-TRE-013-18) |
| 2 | System | The database allows a document's reversal on a later date only while the original's period is `CLOSED`, read `FOR SHARE` (`journal_entry_insert_guard` and `journal_entry_void_only`, `V20261209000700__jrn_posting_date`); the original's `document_date` stays frozen |

#### API Endpoint

`POST /api/v1/journal-entries/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version makes a repeat harmless (the second attempt gets `409` or `412`).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Registrada contra la cuenta equivocada", "reversalDate": "2026-12-01" }
```

**Sample Response** `200`, `ETag: "2"`: the entry of UC-JRN-001 with `"status": "VOIDED"`, `"voidReason": "Registrada contra la cuenta equivocada"`, `"reversedBy": "<id of the reversal>"` and `"version": 2`. The reversal is read with UC-JRN-003: `"number": "RV-2026-000001"`, `"type": "RV"`, `"origin": "REVERSAL"`, `"date": "2026-12-01"`, the original's `partner`, `"reversalOf"` the original's id, `"reference": "DI-2026-000001"`, `"concept": null`, the same lines with debit and credit swapped.

**Error codes:** `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_REVERSAL_DATE_BEFORE_ENTRY` (422), `JRN_ENTRY_NOT_POSTED` (409), `JRN_ENTRY_BELONGS_TO_DOCUMENT` (409), `TRE_ENTRY_RECONCILED` (409, 10a), `JRN_ENTRY_IS_REVERSAL` (422), `JRN_VOID_BY_AUTHOR` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-004-01 | Void from the screen | An entry the spec posts as the administrator; the finance manager (`journal.void`) | The administrator opens it; the finance manager clicks "Anular partida", writes a reason, confirms | The administrator sees "Anular partida" disabled with "Usted registró esta partida: debe anularla otra persona." (E11); the entry reads "Anulada" with a link to its reversal | The confirm button is disabled with an empty reason; the action is not offered on a reversal or on a voided entry | e2e |
| TC-JRN-004-02 | Void | Posted entry at version 1 | `POST` with a reason, `If-Match: "1"` | `200`, `ETag: "2"` | `status` `VOIDED`, `voidReason`, `reversedBy` set | api |
| TC-JRN-004-03 | The reversal | Same | Read the reversal with `GET` | `200` | Type `RV`, origin `REVERSAL`, `RV-<year>-000001`, `reversalOf`, `reference` the original's number, `concept` null; same date and period; the same accounts in the same order with debit and credit swapped | api |
| TC-JRN-004-04 | The pair nets to zero | A posted entry | Void it | `200` | For each account, the debits and credits of the pair are equal; `total` of both equal | api |
| TC-JRN-004-05 | Audit events | A posted entry | Void it | `200` | One `journal_entry.void` on the original with the reason and the reversal's number; one `journal_entry.post` on the reversal; the actor is the caller | api |
| TC-JRN-004-06 | Closed period refuses | Period of the date closed | `POST` | `409 JRN_PERIOD_CLOSED` | Nothing changes: the entry stays `POSTED`, no reversal, no `RV` number taken | api |
| TC-JRN-004-07 | Reopen, then void | Closed period reopened (UC-PER-004) | `POST` | `200` | The reversal is dated like the original | api |
| TC-JRN-004-08 | Already voided | A voided entry | `POST` with the current version | `409 JRN_ENTRY_NOT_POSTED` | No second reversal | api |
| TC-JRN-004-09 | Two voids at the same moment | A posted entry | Two `POST`s with the same version at the same instant | One `200`, the other `409 JRN_ENTRY_NOT_POSTED` or `412 VERSION_CONFLICT` | Exactly one reversal exists | api |
| TC-JRN-004-10 | A reversal cannot be voided | A reversal | `POST` | `422 JRN_ENTRY_IS_REVERSAL` | Nothing changes | api |
| TC-JRN-004-11 | Reason required | A posted entry | No reason; `null`; `"   "`; 501 characters; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`; the entry unchanged | api |
| TC-JRN-004-12 | Stale version | Entry at version 2 | `If-Match: "1"` on a posted entry | `412 VERSION_CONFLICT` | `params.current` is 2 | api |
| TC-JRN-004-13 | Missing `If-Match` | A posted entry | No header | `428 VERSION_REQUIRED` | Entry unchanged | api |
| TC-JRN-004-14 | A void and a close at the same moment | Open period, a posted entry | A void and a close of the period sent together | Either the void succeeded and the period closed after it, or the void was `409 JRN_PERIOD_CLOSED` | Never a reversal in a period closed before it was posted | api |
| TC-JRN-004-15 | Unknown id | none | Random UUID; `abc` | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-JRN-004-16 | No permission | User with `journal.post` but not `journal.void` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `journal.void`; entry unchanged | api |
| TC-JRN-004-17 | Missing XSRF header | User with `journal.void` | No header | `403 CSRF_TOKEN_INVALID` | Entry unchanged | api |
| TC-JRN-004-18 | Tenant isolation | Entry of tenant A | `POST` as a user of B with `journal.void` | `404 RESOURCE_NOT_FOUND` | A's entry unchanged | api |
| TC-JRN-004-19 | A reversal keeps the dimensions | An entry with all four values on its lines; then each value made inactive and the account's "exigir" flags turned on | Void it | `200` | The reversal's lines carry exactly the original's values; the void is not refused by the inactive values | api |
| TC-JRN-004-20 | The database mirrors the dimensions | A posted entry with a cost centre on line 1 | As the owner role, a reversal whose line 1 carries another cost centre, then the void's update | The database refuses the update | `journal_entry_void_only` compares the four columns | api |
| TC-JRN-004-21 | A module's entry is voided from its document | A bank deposit's entry (UC-TRE-007) | `POST` its void with `journal.void` | `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `BANK_MOVEMENT` and `documentId` | The entry stays `POSTED`, no reversal, no `RV` number taken | api |
| TC-JRN-004-22 | The database keeps one live entry per document | A bank deposit's entry | As the owner role: a second `POSTED` entry for the same document and purpose; a module's entry with a document type and no id; a module's entry with no document; a change of a posted entry's document | The database refuses each | `journal_entry_document_uq`, `journal_entry_document_ck` and the immutability guard name the failure | api |
| TC-JRN-004-23 | Whoever posted it cannot void it (E11, BR-APR-007) | A manual entry posted by a person holding `journal.post` and `journal.void` | That person voids it; then another person with `journal.void` | `422 JRN_VOID_BY_AUTHOR` with `document` `JOURNAL_ENTRY`; then `200` | After the refusal the entry `POSTED` at version 1, no `RV` number taken, no `journal_entry.void` | api |
| TC-JRN-004-24 | The database refuses the void of a manual entry by whoever posted it (BR-APR-007) | A posted manual entry | As the owner role, the void as the application writes it (the `RV` number, the mirrored reversal, the original `VOIDED`) with `updated_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second passes (rolled back) | `journal_entry_void_only` | api |
| TC-JRN-004-25 | A later reversal date (A3, slice 12e) | A manual entry of March, March closed, April open | Void with `reversalDate` in April; another entry voided with `reversalDate` `null` | `200` both | The first reversal dated in April in April's period, the original still in March; the second on its entry's date; the audit holds the date | api |
| TC-JRN-004-26 | Reversal dates refused (E13, E14, E3, E6) | Manual entries | `reversalDate` the day before the entry; in 2027 (not opened); in a closed month; `"30/06/2026"` | `422 JRN_REVERSAL_DATE_BEFORE_ENTRY` with `params.date`; `409 JRN_PERIOD_MISSING`; `409 JRN_PERIOD_CLOSED`; `400 VALIDATION_FAILED` on `reversalDate` | The entry stays `POSTED`, no `RV` number taken | api |
| TC-JRN-004-27 | A reversal in a later year (slice 12e) | A manual entry of 2026, 2027 opened | Void with a date in 2027 | `200` | The reversal is `RV-2027-000001` | api |
| TC-JRN-004-28 | The D1 migration (slice 12e) | Two companies with reversals posted as `AJ` in 2025 and 2026, their lines and their `AJ` counters, on a database migrated to the version before | Migrate to `V20261207150100` | Every reversal is `RV` with its number's year and sequence, its lines' copied number too; the `RV` counters hold the old values | Row security is forced again on the three tables and the three triggers it disabled are enabled | api |
| TC-JRN-004-29 | The database's date rule for reversals (slice 12e) | A manual entry of March, March closed | As the owner role: a reversal dated before the entry; with another partner; dated in April in April's period, then the void's update | The first two refused; the third passes (rolled back) | `journal_entry_insert_guard`, `journal_entry_void_only` | api |
| TC-JRN-004-30 | The reversal carries the partner (slice 12e) | `partners` deployed; an entry naming a supplier; then its account set to require a customer | Void with a later `reversalDate` | `200` | The reversal and each of its lines name the supplier, on the chosen date | api |
| TC-JRN-004-31 | A document's reversal keeps its date (slice 12e, ADR-0021) | A bank movement's entry | As the owner role, its reversal dated the next day | Refused naming the mirrored reversal | `journal_entry_insert_guard` (a document's entry is reversed on its own date) | api |
| TC-JRN-004-32 | The void's own check holds past the insert guard (slice 12e stage 1b; db-reviewer 2026-12-07) | A manual entry with a supplier partner | As the owner role, the reversal's insert guard disabled within the attempt: a reversal dated before it, one of another partner, one with none, each named by the void; then one dated after with its partner | The first three refused ("must be this entry's reversal"), the fourth passes; each attempt rolls back and the guard is enabled again | Nothing written; `journal_entry_void_only` refuses on its own | api |
| TC-JRN-004-33 | The counterpart date is the database's (slice 12e stage 1b, `V20261207150300`) | A manual entry of 10/03 | Reverse it dated 12/03; then, on another entry, the owner updates `counterpart_date` (void-only guard disabled within the attempt) and the application role tries to | The voided entry carries 12/03 and the reversal 10/03; an entry with no counterpart keeps none, the owner's update included; the application role is refused (no grant) | The column is set by `journal_entry_counterpart_date_tg` alone | api |
| TC-JRN-004-34 | The migration gives each pair its counterpart's date (slice 12e stage 1b, `V20261207150300`; db-reviewer 2026-12-07) | A scratch database migrated to `V20261207150200`; two companies, each with a voided manual entry and its reversal (two days later in one, the same date in the other) and a plain entry | Migrate to `V20261207150300` | Each voided entry carries its reversal's date and each reversal its original's, in both companies; the plain entries none | FORCE back on `journal_entry`; `journal_entry_void_only_tg` enabled again; `journal_entry_counterpart_date_tg` in place | api |
| TC-JRN-004-35 | A document's void across a closed month (A4, slice 13b, BR-JRN-019) | March open | `Postings.voidFor` of a document with no entry; post and void one of 10/03 while March is open; post another, close March, `checkVoid` and `voidFor` it | Nothing voided; the reversal dated 10/03 in March; then dated 15/04 in April | Rolled back before the commit | api |
| TC-JRN-004-36 | The void across a closed month needs the current month (E3, slice 13b) | March and April closed after the posting | `checkVoid`, then `voidFor` | `JRN_PERIOD_CLOSED` for April both times | Nothing written | api |
| TC-JRN-004-38 | Every module's void across a closed month (BR-JRN-019) | Recorded on 26/11: a supplier invoice, a credit sale of goods, a cheque's return without and one from a statement line, a deposit's correction without and one from a line, November's statement closed; then 03/12 with November closed (`integrations`, `ClosedMonthDocumentsApiTest`) | Void each as another person | Each `200`, every entry `VOIDED`, keeping its November date, with a reversal dated 03/12; the sale's void `409 JRN_PERIOD_CLOSED` with `month` 11 (a-12: only by a credit note, UC-SAL-004 E7), the sale `CERTIFICADO` with its `MAIN` and `COST` entries `POSTED` | The two lines' claims `LIBERADA`, their matches kept by the closed statement; the reconciled documents: TC-TRE-013-18; a depreciation run TC-AST-009-02, an opening load TC-INV-022-07 | api |
| TC-JRN-004-37 | The database dates a document's reversal (BR-JRN-019, `V20261209000700`) | March open | As the application role: a reversal dated 15/04 of an entry of 10/03; then March closed in the same transaction, the reversal and the void naming it | `BR-JRN-019` refusal; then both accepted | `journal_entry_insert_guard`, `journal_entry_void_only` | api |

---

### UC-JRN-005: The closing of a year and its preview

**Goal:** A reader sees a year's closings and, when none is live, what a closing would post.

**Description:** Lists the closings of the year (newest first, each with its parts) and, when none is `PENDIENTE` or `CONTABILIZADO` and the caller also holds `report.read`, the preview: each result account's balance for the year by branch, cost centre, business line and project (the closing lines left out), the closing line that takes it to zero, the net that reaches the year result account, the number of entries it would take (at most 499 result lines each), the fingerprint and the year result account. At most 500 lines are shown (`lineCount` is the whole). Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens "Cierre del ejercicio" for a year |

**Preconditions:** Permission `period.read` (the preview also needs `report.read`).

**Postconditions (Success):** Nothing changes.

**Rules:** BR-JRN-020, BR-FIN-015, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page and picks the year (default: the previous year) |
| 2 | Web | Sends `GET /api/v1/year-closes?year=2025` |
| 3 | System | Runs the checks and reads the closings and the preview in one snapshot |
| 4 | System | Answers `200` with `{ year, items, preview }` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid `year`; unknown parameter** (at Step 3) `QUERY_PARAM_INVALID` (API_CONVENTIONS)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` |

#### Alternative Flows

**A1: A live closing** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The preview is `null`: the closing's page shows the entries instead (UC-JRN-007) |

#### API Endpoint

`GET /api/v1/year-closes?year=2025`: synchronous.

**Headers Required:** none.

**Sample Request**

```json
(none)
```

**Sample Response** `200`: `{ "year": 2025, "items": [ ... ], "preview": { "lines": [...], "lineCount": 2, "net": 60000, "parts": 1, "fingerprint": "...", "resultAccountId": "..." } }`

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-005-01 | The preview | The 2025 books | `GET` as a holder of `report.read` | `200` | Two lines (sales 100000 closing debit, salaries 40000 closing credit), net 60000, one part, the fingerprint the request later keeps; with a live closing the preview is null | api |
| TC-JRN-005-02 | The page shows the preview | A year with result lines | Open "Cierre del ejercicio" | The lines, the net and the button "Solicitar cierre" |  | e2e |

### UC-JRN-006: Void a year's closing

**Goal:** A third holder voids a posted closing, reversing every entry.

**Description:** Only while December is `OPEN` (BR-JRN-022) and by a holder who is neither the requester nor the approver (BR-APR-007 widened; `JRN_VOID_BY_AUTHOR` with `document` `YEAR_CLOSE`). Every part's entry is reversed on 31 December through `Postings.voidFor`; the reversals' lines are closing lines too, so every reader is as before the closing and the year's result accounts take postings again (BR-JRN-021). Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (a third holder) |
| Trigger | Clicks "Anular cierre" on a posted closing |

**Preconditions:** Permission `year_close.post`; the closing `CONTABILIZADO`; December `OPEN`.

**Postconditions (Success):** The closing `ANULADO` with `voidReason`, `voidedBy`, `voidedAt`; each part's entry `VOIDED` with its reversal `RV`; an `audit_event` `year_close.void` (`CRITICAL`).

**Rules:** BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-APR-007, BR-FIN-015, BR-AUD-002, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular cierre", writes the reason and confirms |
| 2 | Web | Sends `POST /api/v1/year-closes/{id}/void` with `{ "reason": "..." }`, `If-Match` and `X-XSRF-TOKEN` |
| 3 | System | Locks the closing and the year's periods, checks the status and the author, reverses every part's entry, updates the closing and writes the audit event |
| 4 | System | Answers `200` with the closing |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-APR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

**E3: Not posted** (at Step 3) `PER_YEAR_CLOSE_STATUS_INVALID` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E4: The requester or the approver voids** (at Step 3) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `YEAR_CLOSE` |

**E5: December is closed** (at Step 3) `PER_DECEMBER_CLOSED` (BR-JRN-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`; reopen December first |

#### Alternative Flows

#### API Endpoint

`POST /api/v1/year-closes/{id}/void`: synchronous. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Sample Request**

```json
{ "reason": "Faltaba un asiento de ajuste" }
```

**Sample Response** `200`, `ETag: "3"`: the closing with `"status": "ANULADO"`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `PER_YEAR_CLOSE_STATUS_INVALID` (409), `PER_DECEMBER_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-006-01 | Void | A posted closing | `POST void` by a third holder | `200` `ANULADO` | The `CI` entry `VOIDED`; one `RV` dated 2025-12-31 with closing lines; no drift; a result line posts again and a new closing can be requested | api |
| TC-JRN-006-02 | Neither the requester nor the approver | A posted closing | `void` by each | `422 JRN_VOID_BY_AUTHOR` | `document` `YEAR_CLOSE`; past the application the database refuses it too (TC-JRN-020-03) | api |
| TC-JRN-006-03 | The closing's guard past the application | A pending then posted closing | As the owner: the requester decides; a post without parts; a changed column; a delete; the requester or the approver voids | Each refused by `year_close_guard` | BR-JRN-020, BR-APR-002, BR-APR-007 | api |
| TC-JRN-006-04 | December open for the void | A posted closing; December closed | As the owner, void the closing; then through the API | `December is open`; `409` | BR-JRN-022 | api |

### UC-JRN-007: Get a year's closing

**Goal:** A reader opens one closing with its entries.

**Description:** The closing with its status, the people and times of its request, decision and void, its fingerprint and its parts (entry id, number, line count) so the web links the entries (UC-JRN-003). Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens a closing from the list |

**Preconditions:** Permission `period.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-JRN-020, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the closing |
| 2 | Web | Sends `GET /api/v1/year-closes/{id}` |
| 3 | System | Runs the checks and reads the closing |
| 4 | System | Answers `200` with the closing and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not found** (at Step 3) `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`, the same for another tenant's id |

#### Alternative Flows

#### API Endpoint

`GET /api/v1/year-closes/{id}`: synchronous.

**Headers Required:** none.

**Sample Request**

```json
(none)
```

**Sample Response** `200`, `ETag`: the closing as in UC-PER-010.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-007-01 | Get | A posted closing | `GET /{id}` | `200` with `parts` | `status`, `fingerprint`, each part's `entryNumber` and `lineCount` | api |
| TC-JRN-007-02 | No permission; another tenant | A closing of tenant A | Without `period.read`; as a holder of B | `403`; `404` |  | api |

## Implementation Status

| UC | Status |
|---|---|
| UC-JRN-001 | Implemented (backend and web); slice 12e (2026-12-07): the class (`DI`, `AJ`, `AP`) and the partner (E19 to E21) backend built (stage 1), web built (stage 2: the "Clase" select, the "Socio de la partida" picker with the account's partner kind checked before posting) |
| UC-JRN-002 | Implemented (backend and web); slice 12e: the partner filters and the classes `AP` and `RV` backend built (stage 1), web built (stage 2: the "Socio" filter, `?socio=KIND:id`, and the classes in the type filter) |
| UC-JRN-003 | Implemented (backend and web); slice 12e: the partner, named for `supplier.read` or `customer.read`, backend built (stage 1), web built (stage 2: the "Socio" fact on the entry page); a supplier payment's entry reads "Pago a proveedor" with a link to its page for `payment.read` (increment 6c-2, web 2026-11-23); a sale's entries "Venta" and "Costo de venta" with a link for `sale.read`, increment 7b-1: the document `SALE` (purposes `MAIN` and `COST`) backend built 2026-11-25 (TC-SAL-003-03), the label and the link web built 2026-11-25 (fix round of 7b-1); a receipt's entry "Cobro", document `RECEIPT`, designed with increment 7b-2 (2026-11-25; TC-SAL-009-02), backend built 2026-11-25, the label and the link (for `receipt.read`) web built 2026-11-25; a cash deposit's and a session close's entries (`CASH_DEPOSIT`, `CASH_SESSION`, "Depósito de caja", "Cierre de caja") designed with increment 7d (2026-11-26; TC-POS-004-10, TC-POS-005-11), backend built 2026-11-26 (migration `jrn_cash_types`), the labels translated; web 2026-11-26: the close's entry links to the session for `cash.read`; since the fix round of 2026-11-26 a deposit's entry links to its session too, through UC-POS-001's `depositId` (P14), and both for the session's own cashier with `cash.operate`; the document `CARD_SETTLEMENT` (10a stage 2, 2026-11-26) in `document.type`, labelled in the web; a card settlement's entry reads "Liquidación de tarjetas" with a link to its page for `bank.read` (increment 10a, web 2026-11-27); 10a-2 (web 2026-11-27): a cheque return's entry reads "Cheque devuelto" (`RECEIPT_RETURN`) with a link to its receipt for `receipt.read`, found through UC-SAL-007's `q` with the entry's reference (the REC number) and taken only when the receipt's `returns` name the entry's document; a deposit correction's entry reads "Corrección de depósito de caja" (`CASH_DEPOSIT_CORRECTION`), with no link at first (web f98a692) and, since the 10a-2 fix round (2026-11-27, 286a7a7), linked to its session through UC-POS-001's `correctionId` (TC-POS-001-09); N-21 c (T-PRICE, 2026-12-08, web only): "Agrupar por cuenta" on the entry's page sums the lines of one account, side and dimensions (the partner is the entry's, BR-JRN-017), on screen and in the print, the stored lines untouched (TC-JRN-003-10) |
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
