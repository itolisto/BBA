# UseCase-SAL

## Module Overview

The company's sale invoices. A sales assistant or the accountant issues an invoice (a FEL DTE of type FACT) to an approved customer or to the company's consumer final, on credit or for cash, and it is in the books, in the stock and, when on credit, in the customer's receivables at once. In the same transaction it posts its sale entry and its cost entry through `ledger.api.Postings` (ADR-0016), takes the stock of its product lines out through `inventory.api.StockEntries`, and raises the customer's balance when on credit. It then becomes a legal document only once a certifier authorises it (BR-INT-001). ADR-0018 sets that flow: the sale commits as pending certification (`PENDIENTE`) with an outbox row, the same request asks the certifier after the commit, and a worker retries what remains. A rejected sale is voided by the system at once (BR-SAL-013). A finance manager voids a certified sale within the DTE's cancellation window: the local checks run first, the DTE is cancelled through the certifier, and the entries and stock are reversed after it (BR-SAL-012). The sales book lists the month's certified documents (UC-SAL-005). Backend module `sales` (a new code module; its edges are in `backend/CLAUDE.md`, "Modules"), package `com.bbacore.sales.sal`. Web area `sales` ("Ventas"), routes `/ventas` ("Facturas de venta"), `/ventas/nueva`, `/ventas/{id}` and `/ventas/libro-de-ventas` ("Libro de ventas").

Written 2026-11-24 (roadmap increment 7b-1). The user approved the split and the list on 2026-11-24 and decided then: a cash sale debits the chosen bank account or the `CASH` role's account at issue, and only credit sales are receivables; there is no approval to issue; `sale.create` goes to `VENTAS_AUX`, `CONTADOR` and `ADMIN`; the new `sale.void` to `FIN_GER` and `ADMIN`; `sale.read` gains `CONTADOR`, `TESORERIA`, `FIN_GER` and `AUDITOR`. ADR-0018 (FEL certification) was accepted the same day, with the rejection handled by the system. Conflict #7 was answered the same day too, c-02 (a): the due date is the sale date plus the customer's credit days (BR-SAL-004 wins; BR-CLI-006 Superseded).

**Prices include IVA**, as the DTE shows them. A line's amount, less its share of the header discount, is split into base and IVA per line at the rate of the sale date (BR-SAL-005, BR-SAL-006, BR-TAX-001; the per-line split rests on the pending answer a-04, as for purchases). An exempt customer's sales carry no IVA (BR-SAL-007). Quetzales only (`GTQ`): the prototype's document currency and exchange rate (L7216-7221) wait for increment 10.

**Only credit sales are receivables.** A cash sale debits the cash or bank account at issue and leaves no balance. Its collection is the sale itself; point-of-sale sessions (UC-POS, 7d) will later wrap counter cash sales.

Not written yet, with where each belongs:

- Receivables aged by customer, collections and their void, and the customer's invoices and receipts on its page: increment 7b-2 (UC-SAL, numbers after 005). Until then a credit sale's balance is its total, and BR-SAL-009's refusal of a void with collections is designed (UC-SAL-004 E6) but never raised.
- Credit and debit notes, and the annulment by note once the cancellation window is over (BR-SAL-002, BR-SAL-003, conflicts #3 and #6; a-02, a-05, a-12): increment 7c.
- Point of sale and cash sessions (BR-POS, c-10): increment 7d (UC-POS). The user's default branch (BR-SAL-016) comes with it.
- Quotes (the prototype's `Cotizaciones` L2688, a sketch whose `quoteToSale` only flips a status): later, not planned.
- The real certifier, its graphic representation (the DTE's PDF), contingency (BR-INT-002) and the verification of the dated FEL parameters (BR-SAL-001, BR-SAL-008): when a certifier is chosen (a-11, ADR-0018), UC-INT.
- Exports (FEXP), exempt-sale proration (a-10), customer IVA or ISR withholding (a-09), other DTE types (FCAM, FPEQ, NCRE, NDEB): later increments, after the accountant's answers.
- A CUI or a foreign id as the receiver instead of a NIT (BR-TAX-004): with the certifier. Until then a sale of Q2,500.00 or more needs a customer with a NIT.
- Batch billing: UC-BIL (increment 9).

## Entities

| Table | Scope | Holds |
|---|---|---|
| `sale` | tenant, RLS (owner `sales`) | `number` (`VTA-YYYY-NNNNNN`, BR-NUM-002, the year of `sale_date`, unique per tenant, never changes), `customer_id` (a composite foreign key to `customer`), `receiver_nit`, `receiver_name` (the DTE's receiver as issued, frozen: the customer's NIT and legal name, or `CF` and "Consumidor Final"), `sale_date` (BR-SAL-008), `due_date` (`sale_date` plus the customer's credit days at issue on credit, `sale_date` for cash; frozen; BR-SAL-004), `stock_date` (the business date, Guatemala, of the issue; BR-INV-013), `branch_id`, `cost_center_id`, `business_line_id`, `project_id` (each nullable but the branch, each a composite foreign key to its dimension's table; BR-SAL-016), `condition` (`CONTADO`, `CREDITO`), `bank_account_id` (a cash sale received on a bank account; null otherwise; a composite foreign key to `bank_account`), `debit_account_id` (the account the sale entry debits: the receivables account, the `CASH` role's account or the bank account's ledger account, read at issue; BR-SAL-014), `vat_exempt`, `exemption_document` (the customer's, frozen at issue), `vat_rate_bp` (the rate on `sale_date`, stored whether or not exempt), `currency` (`GTQ`, by a check), `subtotal`, `discount`, `total`, `base_total`, `vat_total`, `goods_base`, `services_base` (cents; the bases of the `PRODUCTO` and `SERVICIO` lines, for the book), `line_count` (1 to 50), `notes` (null or 1 to 500), `status` (`EMITIDA`, `ANULADA`), `fel_status` (`PENDIENTE`, `CERTIFICADO`, `RECHAZADO`, `ANULACION_PENDIENTE`, `ANULADO`; BR-SAL-010), `fel_uuid`, `fel_series`, `fel_number`, `fel_certified_at` (the certifier's authorisation), `fel_reject_code` (the certifier's code of a rejection), `fel_cancel_refusal_code` (the certifier's code when it refused the last cancellation), `fel_cancelled_at`, `entry_id` (the sale entry, a composite foreign key to `journal_entry`, unique), `cost_entry_id` (the cost entry, nullable, unique), `void_reason`, `void_requested_at`, `void_requested_by`, `voided_at`, `voided_by`; standard columns |
| `sale_line` | tenant, RLS (owner `sales`) | `sale_id`, `line_no` (1 to 50), `product_id` (a composite foreign key to `product`), `product_kind` (`PRODUCTO` or `SERVICIO`, the product's at issue), `description` (null or 1 to 200: a text added to the product's name on the DTE), `quantity` (thousandths, 1 to 1 000 000 000), `list_price` (the product's tier price for the quantity at issue, BR-INV-006), `unit_price` (cents, IVA included, 1 to 1 000 000 000 000), `amount` (a generated column: quantity × unit price / 1000 rounded half up, in `numeric`), `discount` (the line's share of the header discount, BR-SAL-006), `base`, `vat` (cents), `cost` (cents, the value the stock exit took for a `PRODUCTO` line, BR-SAL-015; null for a `SERVICIO`); primary key `(tenant_id, sale_id, line_no)`. Written once with its sale, never updated or deleted (no grants) |
| `customer_balance` | tenant, RLS (owner `sales`); **stored counter C-005** | `customer_id`, `balance` (cents, 0 or more); primary key `(tenant_id, customer_id)`. The application role may only read it; a `SECURITY DEFINER` trigger on `sale` writes it (insert of a `CREDITO` sale: + total; a `CREDITO` sale to `ANULADA`: − total; the collections of 7b-2 later), creating the row on a customer's first credit sale. It is the customer's receivables balance for the credit limit (BR-SAL-004), the stop check (BR-CLI-009) and the customer screens (UC-CLI-001, UC-CLI-002); BR-CLI-005 |
| `sale_fel_outbox` | tenant, RLS (owner `sales`) | One pending request to the certifier per sale and action: `sale_id`, `action` (`CERTIFY`, `CANCEL`), `attempts`, `next_attempt_at`, `claimed_until`, `last_error` (a code: `UNREACHABLE`, `TIMEOUT`, `CERTIFIER_ERROR`, and, as built, `RECORD_FAILED`: the certifier answered but its answer could not be recorded), `created_at`, `done_at`; unique `(tenant_id, sale_id, action) WHERE done_at IS NULL`. A queue row (no `version` or `updated_*`, as `outgoing_email`), kept 90 days after `done_at`, then purged by `SaleFelWorker` itself (once a day, in each company's transaction; `auth`'s nightly purge cannot reach a `sales` table) |

What it reads and writes in other modules, through their `api` only (`backend/CLAUDE.md`, "Modules"). Each item is new with 7b-1 unless it says otherwise:

- **`ledger.api.Postings`** (ADR-0016): `post` the sale entry (type `VE`, origin `SALES`, document `SALE`, purpose `MAIN`) and the cost entry (type `VE`, document `SALE`, purpose `COST`, a new `PostingPurpose`: one live entry per document and purpose, so a sale has at most two); `voidFor(SALE, id)` reverses both. `states` gives the entries' numbers and states. The new `checkVoid(document)` checks, under the period's shared lock held to the end of the caller's transaction, what `voidFor` would refuse for the period (`JRN_PERIOD_CLOSED`) without writing, so a void's first transaction refuses a closed period before the certifier is asked (BR-SAL-012). The ledger's migration `jrn_sales_types` adds the origin `SALES` posting `VE` for `SALE` with purpose `MAIN` or `COST`, the type `VE` to the journal's checks and to `numbering`'s `SERIES_TYPES` (BR-NUM-001, the prototype's VENTAS and COSTO_VENTAS → VE, L2850), and `SALE` to the `ledger.api` enums.
- **`ledger.api.PeriodHolds`**: declared by `ledger` and implemented here, the pattern of `AccountHolds`. Before a period closes it asks whether a document of the module dated in the period is still waiting for an outside party. `sales` answers the number of its sales dated in the month whose `fel_status` is `PENDIENTE` or `ANULACION_PENDIENTE` (BR-PER-005).
- **`ledger.api.SystemAccounts`**: `accountFor` for `RECEIVABLES`, `CASH`, `SALES`, `VAT_DEBIT`, `COST_OF_SALES` and `INVENTORY`. Also `ledger.api.Accounts`.
- **`inventory.api.StockEntries`**:
  - `saleOut(document, branch, date, lines)` inserts a `VENTA` movement (an outflow, valued by the trigger at the average cost, BR-INV-001) per `PRODUCTO` line at the sale's branch, dated the stock date, and answers each line's value. It refuses with `INV_INSUFFICIENT_STOCK` (BR-INV-002) or `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009), writing nothing.
  - `saleReturn(document, date)` gives the stock back with an `ANULACION_VENTA` movement (an inflow) per `VENTA`, of its quantity and of the value it took, dated the void's business date (BR-INV-013).
  - Both lock the products `FOR NO KEY UPDATE` in id order first.
  - The inventory's migration `inv_sale_kinds` adds the two kinds and the document type `SALE`, with their direction and value checks. The trigger values an `ANULACION_VENTA` at the `VENTA` it mirrors; the application cannot choose it.
- **`inventory.api.Products`**: `find` (a product's kind and active flag). The new `tierPrices(quantities)` answers the unit price of the tier each quantity reaches (BR-INV-006), for the default price and `list_price`.
- **`partners.api`**:
  - `Customers` (new): `find(ids)` for the lists. `lock(id)` gives the customer with its terms (status, the consumer-final flag, NIT, legal name, credit enabled, limit and days, exemption with its document and validity, its own accounts, its default dimensions), with the row `FOR NO KEY UPDATE`. `share(id)` gives the same read `FOR SHARE`, for a cash sale.
  - `CustomerAccounts` (new, the check BR-CLI-012 published from `partners.common.RoleSiblingAccounts`, as `SupplierAccounts`): whether an account may be a customer's own `RECEIVABLES`, `SALES` or `VAT_DEBIT` account, asked again at the posting.
  - `CustomerHolds` (declared with 7a) is implemented here from `customer_balance`, and gains `balances(ids, permissions)` and `total(permissions)`, as `SupplierHolds` did. The implementation answers `null` unless the permissions hold `sale.read`.
- **`treasury.api.BankAccounts`** (as built for payments): `find` reads the bank account (active, currency, ledger account, `hasMovements`) plainly, then for a cash sale received on it:
  - when it has no movements yet, `markUsed(id, ledgerAccountId, actor)`, under `FOR NO KEY UPDATE`, sets `has_movements` only while the account is active and on that ledger account (BR-TRE-008 as revised);
  - when it already has movements, `find(ids, forShare = true)` reads it `FOR SHARE` again, and the sale checks it is active and on the same ledger account.
- **`tax.api`**:
  - `TaxRates.vatRateBp(date)` (built).
  - The new `SalesParameters`, dated lists in the module `tax` (ADR-0012), each value with its status:
    - `finalConsumerLimit(date)`: 250 000 cents from 2026-01-01 (BR-TAX-004, verified law).
    - `dteCancellationDeadline(saleDate)`: the cancellation deadline, standing for the due date of the sale month's IVA return (BR-SAL-001). Its value is a **placeholder, not law**: the last day of the month after the sale's month, Draft, until the accountant verifies it (`docs/domain/guatemala.md`, "Pending").
    - `dteEmissionBackDays(date)`: how many days before today a sale may be dated and still be certified (BR-SAL-008). Its value is a **placeholder, not law**: 5 days, Draft, until the certifier and the accountant verify it (ADR-0018; `docs/domain/guatemala.md`, "Pending").
- **`org.api.Dimensions`**: the branch, cost centre, business line and project, read `FOR SHARE`.
- **`numbering.api.NumberSequences`**: `next("VTA", year)`; the series `VTA` is already in `SERIES_TYPES`.
- **`audit.api.AuditWriter`**.
- **`sales.api.FelCertifier`** (ADR-0018), declared here and implemented in `integrations`:
  - `certify(document)` answers `CERTIFIED` with the UUID, series, number and date, or `REJECTED` with the certifier's code, or throws unreachable or timed out.
  - `cancel(document, reason)` answers `CANCELLED`, or `REFUSED` with a code, or throws as `certify`.
  - `find(reference)` answers `NONE`, `VALID` with the authorisation, or `CANCELLED`.
  - Every call carries the sale's id as the issuer's reference.
  - The simulated certifier lives in `integrations` under the development and test profiles only. A test can tell it to succeed, reject, be unreachable, or time out after succeeding (the DTE exists, no answer came), and it counts its calls.
  - With the setting `bba.fel.certifier` absent, no implementation is active and every issue and void refuses (BR-INT-006). The application does not start when the simulated certifier is set under the `prod` profile.

**The certification outbox and its worker** (ADR-0018):

- The issue's transaction writes a `CERTIFY` row, and a void's first transaction writes a `CANCEL` row.
- After the commit the same request claims its row (`claimed_until` = now + 60 s) and calls the certifier.
- A scheduled job, `SaleFelWorker` in `sales`, runs every minute. It reaches every tenant as the nightly purge does (`auth_housekeeping_tenants()`, then one tenant-bound transaction per company). In each company it claims the due rows (`next_attempt_at <= now`, unclaimed or past their claim, `FOR UPDATE SKIP LOCKED`, at most 50), oldest first.
- A row whose last attempt ended unknown (`TIMEOUT`, or a claim that expired) asks `find` before anything is sent again.
- Backoff: 1, 2, 5, 10, 30 minutes, then hourly. No attempt is ever given up: a row older than 24 h raises an ops alert, and the sale stays `PENDIENTE` (or `ANULACION_PENDIENTE`) until it is resolved.
- The worker's writes are each one short transaction that locks the sale first, as the request's do. Its audit events have the actor type `system`. The entries it reverses are recorded for the sale's issuer (`PostingCommand.actor`), so the journal names a person.

**Triggers and checks** (the database keeps the invariants; TC-SAL-003-24 breaks each one as the owner role). All are in the sales migration `sal_sale`.

- **Status guard** on `sale`:
  - An insert is `EMITIDA` and `PENDIENTE` at version 1, with its entry.
  - The allowed changes:
    - `PENDIENTE` → `CERTIFICADO`, with `fel_uuid`, `fel_series`, `fel_number` and `fel_certified_at`.
    - `PENDIENTE` → `RECHAZADO` together with `EMITIDA` → `ANULADA`, with `fel_reject_code`, `voided_at` and `voided_by` (null for the worker).
    - `CERTIFICADO` → `ANULACION_PENDIENTE`, with `void_reason`, `void_requested_at` and `void_requested_by`.
    - `ANULACION_PENDIENTE` → `CERTIFICADO`, when the certifier refused, with `fel_cancel_refusal_code`; the request fields are cleared.
    - `ANULACION_PENDIENTE` → `ANULADO` together with `EMITIDA` → `ANULADA`, with `fel_cancelled_at`, `voided_at` and `voided_by`.
  - `ANULADA` is terminal, and every other column is frozen. No delete grant.
  - Checks: `total = subtotal - discount = base_total + vat_total`; `vat_total = 0` when `vat_exempt`; `due_date >= sale_date`; `stock_date >= sale_date`; `bank_account_id` only on `CONTADO`; the FEL columns set exactly as the state says.
- **Lines and totals** (a deferred constraint trigger on both tables, checked at commit):
  - The sale has 1 to 50 lines numbered 1 to `line_count`, and its `subtotal`, `discount`, `base_total`, `vat_total`, `goods_base` and `services_base` are the sums of its lines'.
  - Each line has `0 <= discount <= amount` and `base + vat = amount - discount`. Without the exemption, `base` = round half up((`amount` − `discount`) × 10 000 / (10 000 + `vat_rate_bp`)); with it, `vat = 0`.
  - `cost` is set exactly on `PRODUCTO` lines.
- **The sale and its entries agree** (ADR-0016, `db/CLAUDE.md`):
  - There are two triggers, both calling one check: a deferred constraint trigger on `sale`, and a sales-owned one on `journal_entry` (`AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = 'SALE')`).
  - `entry_id` names the sale's `MAIN` entry, `POSTED` while `EMITIDA` and `VOIDED` once `ANULADA`. It is dated the sale date, of type `VE`, and its debit line is the total on `debit_account_id`.
  - `cost_entry_id` is set exactly when some line has a cost above 0. It names the `COST` entry, in the same state and dated the sale date, whose total is the sum of the line costs.
  - No entry names a sale that does not name it back. So neither entry can be voided from the journal alone (BR-JRN-014).
- **The sale and its stock agree**: a sales-owned deferred constraint trigger on `stock_movement` (`WHEN (NEW.document_type = 'SALE')`) and the sale's own check.
  - Each `PRODUCTO` line has exactly one `VENTA` movement with its product, the sale's branch, the stock date, its quantity, and its `cost` as the value taken.
  - An `ANULACION_VENTA` exists only for an `ANULADA` sale and mirrors each `VENTA`, with the same product, branch, quantity and value.
  - No other kind names a sale.
- **The customer's balance** (`customer_balance_write()`, `SECURITY DEFINER`, to be listed in `db/CLAUDE.md` with the build: an exact money and decision figure no application write may drift, the reason of `supplier_balance_write()`):
  - `AFTER INSERT` of a `CREDITO` sale adds its total, and `AFTER UPDATE OF status` of a `CREDITO` sale to `ANULADA` subtracts it.
  - It writes by delta on the customer's row, under the customer's lock that every credit writer takes first, and `balance >= 0` by a check.
  - It is reconciled by `customer_balance_drift()` (the bound tenant's customers whose stored balance differs from the sum of their live credit sales), register row C-005 in `db/COUNTERS.md`.
- **The outbox**: a `PENDIENTE` sale has an open `CERTIFY` row, and an `ANULACION_PENDIENTE` one an open `CANCEL` row (a deferred check on `sale`). A row is `done` only once its sale left that state.

**Lock order** (the same for every writer of a sale; the partners' rule below):

- Issue:
  1. The customer: `FOR NO KEY UPDATE` for a credit sale (`Customers.lock`), `FOR SHARE` for a cash sale (`Customers.share`, so a company's consumer-final and cash sales never queue on one row).
  2. The branch and the other dimensions, `FOR SHARE`.
  3. The bank account, for a cash sale received on one: `FOR NO KEY UPDATE` through `markUsed` on its first movement, else `FOR SHARE`.
  4. The `VTA` counter.
  5. `Postings.post(MAIN)`: the accounts and dimensions shared, the period shared, the `VE` counter.
  6. `StockEntries.saleOut`: the products in id order.
  7. `Postings.post(COST)`: the same accounts and period, already held.
  8. The inserts of the sale, its lines (the balance trigger writes `customer_balance` under the customer's lock) and its outbox row.
  - Products and the line accounts are validated earlier with a plain read; the stock trigger and the ledger check them again under their locks.
- Certification result: the sale `FOR NO KEY UPDATE` only.
- Rejection, and a void's reversal:
  1. The sale.
  2. The customer (`FOR NO KEY UPDATE`, credit only).
  3. `Postings.voidFor`: the period shared, the `AJ` counter, the entries.
  4. `StockEntries.saleReturn`: the products in id order.
- A void's first transaction: the sale, then `Postings.checkVoid` (the period shared).
- A stop of the customer (UC-CLI-008) locks the customer `FOR UPDATE`, which waits for every sale of the customer in flight, and every sale for it.
- A period close (UC-PER-003) updates the period row (the exclusive lock), which waits for every issue and void in flight there, then asks `PeriodHolds`.

**Partners' rows are locked before anything that references them** (7b-1; carry-over of 7a). A writer that will lock a customer or a supplier takes that lock before it inserts any row with a foreign key to it. Inserting the reference first takes `FOR KEY SHARE` on the partner, and upgrading that lock later would deadlock with a change of the partner waiting in between. The partner's own change takes `FOR UPDATE`, which an `UPDATE` of its NIT (a key column) takes anyway. Every document writer takes `FOR NO KEY UPDATE`, or `FOR SHARE` when it changes no figure of the partner.

- The sales follow this rule as written above.
- The suppliers follow it already, so 7b-1 changes nothing there. `partners.sup.SupplierService` keeps `FOR UPDATE`, and `Suppliers.lock` keeps `FOR NO KEY UPDATE`. Each invoice and payment writer takes `Suppliers.lock` before it inserts its row and before the balance trigger creates `supplier_balance` (`UseCase-SUP.md`, "Implementation Status", note of 7b-1).

**Indexes** (all start with `tenant_id`, ADR-0004), named by the query they serve. EXPLAIN evidence comes with the migration `sal_sale`.

- `sale_number_key (tenant_id, number)` unique: the `number` sort and the number search. `q` is a scan of the tenant's rows: a company issues a few thousand to tens of thousands of sales a year.
- `sale_date_idx (tenant_id, sale_date, number, id)`: the default sort and the date range.
- `sale_customer_idx (tenant_id, customer_id, sale_date, number, id)`: the customer filter, its foreign key and the customer page's latest sales.
- `sale_total_idx (tenant_id, total, id)` and `sale_due_idx (tenant_id, due_date, id)`: their sorts.
- `sale_branch_idx (tenant_id, branch_id, sale_date, number, id)`: the branch filter and its foreign key.
- `sale_fel_open_idx (tenant_id, sale_date) WHERE fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')`: the period hold (BR-PER-005) and the filter `felStatus=PENDIENTE`.
- `sale_book_idx (tenant_id, sale_date, fel_series, fel_number, id) WHERE fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO')`: the sales book.
- `sale_entry_key (tenant_id, entry_id)` unique, and `sale_cost_entry_key (tenant_id, cost_entry_id) WHERE cost_entry_id IS NOT NULL` unique.
- Partial indexes for the foreign keys of the cost centre, business line, project and bank account; as built also `sale_debit_account_idx (tenant_id, debit_account_id)` (its foreign key) and `sale_fel_uuid_key (tenant_id, fel_uuid) WHERE fel_uuid IS NOT NULL` unique (one sale per DTE).
- `sale_line`: its primary key, and `(tenant_id, product_id)` for its foreign key.
- `sale_fel_outbox`: `sale_fel_outbox_due_idx (tenant_id, next_attempt_at, id) WHERE done_at IS NULL`, the worker's claim; as built also `sale_fel_outbox_open_uq (tenant_id, sale_id, action) WHERE done_at IS NULL` (one open row, the request's lookup), `sale_fel_outbox_sale_idx (tenant_id, sale_id)` (the foreign key) and `sale_fel_outbox_done_idx (tenant_id, done_at) WHERE done_at IS NOT NULL` (the purge).

## Actors

| Actor | Description |
|---|---|
| Seller | Issues sales (`sale.create`): profile `VENTAS_AUX`, and the accountant `CONTADOR` (and `ADMIN`) |
| Finance manager | Voids a certified sale (`sale.void`, new); profile `FIN_GER` (and `ADMIN`) |
| Reader | Sees sales (`sale.read`): `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` |
| Books reader | Sees the sales book (`report.read`): `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` |
| Certifier (system) | The FEL certifier behind `sales.api.FelCertifier`, called after the commit by the request and by `SaleFelWorker`; no person |

The administrator holds every permission. Issuing and voiding are split by profile, as for supplier invoices: `VENTAS_AUX` and `CONTADOR` issue and cannot void; `FIN_GER` voids and cannot issue. An `ADMIN` may do both. `sale.review` and `sale.approve` keep their grants (`VENTAS_REV`, `COM_GER`) and gate nothing: a sale needs no approval (the user's decision, 2026-11-24).

## Prototype parity

The prototype inventories are `prototype-scout`'s of 2026-11-24: `inc7-inventory-sales.md`, `inc7-inventory-customers.md`, and the sales-flow inventory of the design of 7b-1. They cover:

- the list, `VISTAS.ventas`: the wrapper L11081 over L3378 → L3120 → `tablaVentas` L3377;
- the detail `verVenta` L3115;
- the counter point of sale `VISTAS.pos` L1421 with its wrappers L3874, L7002 and L7219, and `cobrar` L7221;
- the posting `registrarVenta29` L7006, bound at L7007;
- the price `precioAplicable` L902-909;
- the unreachable void `anularVenta` L1018 with `pedirAnular` L1772;
- the book `salesBook` L5289 with `salesBookRender` L5294 (rows L5298, columns L5301, footer L5303).

Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>`.

### Facturación y Ventas (list and detail)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Menu "Ventas", header "Ventas" / "Consulta documental y estatus fiscal", button "Nueva venta" (puede('pos')) rewritten to "Abrir facturación de tienda" → `pos38` (L3120, L11073-11075); the panel "Facturación Tienda / Abarrotería" (L11062-11071) | UC-SAL-001, UC-SAL-003 | deliberate: area "Ventas", list "Facturas de venta", button "Nueva factura" (only with `sale.create`) to the issue page; the store POS (`pos38`) and its panel deferred: UC-POS (7d) |
| Select "Registro": Todas, Emitidas, Anuladas con NCV, Anuladas históricas (L3377) | UC-SAL-001 | deliberate: filters `status` (Emitida, Anulada) and `felStatus` (Pendiente de certificar, Certificada, Rechazada, Anulación pendiente, Anulada), condition, customer, branch, dates and a search; "Anuladas con NCV" deferred: UC-SAL (notes, 7c) |
| Columns Número, Fecha, Cliente, Condición, Total, Saldo, Estado, "Ver"; sort date desc then id desc (L3377) | UC-SAL-001 | same columns; deliberate: "Estado" is the FEL state ("Pendiente de certificar", "Certificada", "Rechazada", "Anulación pendiente", "Anulada"), "DTE" (series-number) and "Vence" added; the row opens the sale's page (no "Ver" button); sort date desc then number desc then id |
| Empty state "Sin ventas" / "No hay documentos con ese estado." (L3377) | UC-SAL-001 | same idea, the design system's empty state |
| Detail modal "Venta {numero}": Número, Fecha, Cliente / socio de negocio, Estado fiscal; lines Producto, Cant., Precio, Importe; Base imponible, IVA 12%, Total (L3115) | UC-SAL-002 | deliberate: a page, not a modal, with the DTE's data (authorisation, series, number, certification date), the receiver, the branch and dimensions, the condition and due date, lines with Descuento, Base and IVA, the totals, the entries, and who issued and voided it |
| "Documento de anulación relacionado: {ncv}…" (L3115) | none | deferred: UC-SAL (notes, 7c) |
| Buttons "Ver asiento", "Crear nota relacionada", "Cerrar" (L3115) | UC-SAL-002 | "Ver asiento" same, a link to each entry for `journal.read`; "Crear nota relacionada" deferred: UC-SAL (notes, 7c); "Anular venta" added for `sale.void` (UC-SAL-004); no "Cerrar" (a page) |
| No log on the list or the detail | UC-SAL-001, UC-SAL-002 | same: reads are not audited |

### Nueva venta (counter `VISTAS.pos` and `registrarVenta29`)

| Prototype (element and line) | Here | Status |
|---|---|---|
| The counter POS as the only "new sale", reached from the menu "Punto de Venta" and the cashier's landing (L1363, L2978) | UC-SAL-003 | deliberate: an invoice page `/ventas/nueva` for the seller and the accountant; the counter, its cart, barcode search and cash session deferred: UC-POS (7d) |
| Header "Sucursal" select (empties the cart); `registrarVenta29` uses `sucId \|\| user.defaultBranch \|\| cliente.defaultBranch \|\| S.sucursal \|\| 1`, and `cobrar` sends no `sucId`, so the user's branch wins over the select (L7002, L7006, L1603-1610) | UC-SAL-003, BR-SAL-016 | deliberate: "Sucursal" required, proposed by the page from the user's default branch (none until UC-POS) or else the customer's; what the sale names wins; never a fallback to the first branch |
| "Buscar producto" (code, barcode or name), "Cantidad" default 1, "Vaciar"; cart Producto, Cant., Precio, Importe (L1421-1495) | UC-SAL-003 | deliberate: lines Producto (active products, searched by code or name), Descripción (optional), Cantidad (default 1), Precio unitario (IVA incluido; the tier price, editable), Importe, Descuento, Base, IVA; "Agregar línea" up to 50, "Quitar"; the barcode scan waits for UC-POS |
| "Fecha" (effective default `FINAL_TODAY` 2026-08-18, L3874, L3496) | UC-SAL-003, BR-SAL-008 | deliberate: today in Guatemala; not after today, not before 2026-01-01 nor before the certifier's tolerance (a Draft dated parameter); the period open |
| "Cliente": "Consumidor final" (default) and the ACTIVO customers but CF; choosing one sets the condition to Crédito when it has credit (L7002) | UC-SAL-003, BR-CLI-007 | same default and condition rule; the consumer final is the company's own customer (`finalConsumer`), so the sale always names a customer |
| "Condición" Contado / Crédito (L1421) | UC-SAL-003, BR-SAL-004 | same |
| "Forma de pago" Efectivo / Tarjeta / Transferencia: credit → the customer's CxC; Efectivo → CAJA; Tarjeta and Transferencia → BANCO (L1421, L7006) | UC-SAL-003, BR-SAL-014 | deliberate: "Recibido en" for a cash sale: "Caja" (the `CASH` role's account, the default) or one of the company's active bank accounts in GTQ (the user's decision, 2026-11-24); card sales to their own account (`CXC_CARD`) deferred: UC-POS (7d) |
| "Descuento (Q)" one header amount; "El descuento (Q) supera el subtotal (Q)."; `pintarTotales` caps the total at 0 while posting refuses (L7004, L7006) | UC-SAL-003 E2, BR-SAL-006 | same header amount and refusal (`OUT_OF_RANGE` on `discount` with `params.max`); deliberate: the page refuses as the API does, never a total of 0; the discount is shared among the lines before IVA (the DTE carries it per item) |
| Totals Subtotal, Descuento, Base imponible, "IVA 12%" or "IVA · Cliente exento", TOTAL (L7004) | UC-SAL-003 | same |
| Notice "Consumidor Final: únicamente para montos menores a Q2,500.00. En Q2,500.00 o más identifique al receptor." (L3874); `validateConsumerFinal` L3865 enforcing it only from the dead wrapper L3871 | UC-SAL-003 E9, BR-TAX-004 | same notice; deliberate: enforced by the server on every sale (`SAL_FINAL_CONSUMER_LIMIT`), the limit a dated legal parameter |
| "Moneda del documento" GTQ/USD and "Tipo de cambio de referencia"; "No existe tipo de cambio para la fecha de la factura." (L7216-7221) | none | deferred: increment 10 (foreign currency); `GTQ` only |
| Button "COBRAR" | UC-SAL-003 | deliberate: "Emitir factura", after a confirmation saying the invoice is sent to the certifier and posts at once |
| "La orden está vacía." / "La venta no tiene productos." | UC-SAL-003 E2 | same: `REQUIRED` on `lines` |
| "La fecha … está fuera del ejercicio …"; "El período '…' está cerrado y no admite movimientos." | UC-SAL-003 E12 | same: `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED` from the ledger |
| "El cliente … no está activo para facturación." / "El cliente debe estar ACTIVO para facturar." (L7006, L7000) | UC-SAL-003 E5, BR-CLI-001 | same: `SAL_CUSTOMER_NOT_ACTIVE` with its status, read under its lock |
| "Una venta al crédito requiere identificar al cliente."; "El cliente … no tiene crédito habilitado." | UC-SAL-003 E6, BR-SAL-004 | same: `SAL_CREDIT_NOT_ALLOWED` (the consumer final included) |
| "La venta de Q… supera el crédito disponible del cliente (Q…)." | UC-SAL-003 E7, BR-SAL-004 | same: `SAL_CREDIT_LIMIT_EXCEEDED` with the limit, the balance and the total; pending sales count (BR-SAL-011) |
| "La constancia de exención de IVA del cliente está vencida." (L7006, L7000) | UC-SAL-003 E8, BR-SAL-007 | same: `SAL_EXEMPTION_EXPIRED` with the validity, compared with the sale date |
| "No existe el producto …"; "La cantidad de … debe ser mayor que cero." | UC-SAL-003 E2, E3 | same: `REFERENCE_NOT_FOUND`, `OUT_OF_RANGE`; deliberate: an inactive product is refused (`REFERENCE_INACTIVE`, BR-INV-010) |
| "Existencia insuficiente de … Disponible: …, solicitado: …." (`moverInventario` L862-863) | UC-SAL-003 E13, BR-INV-002 | same: `INV_INSUFFICIENT_STOCK` with the product, branch, available and requested quantities |
| Every line moves stock, services too (no kind check, L7006) | UC-SAL-003, BR-INV-003 | deliberate: only `PRODUCTO` lines move stock; a `SERVICIO` line has no cost |
| Price recomputed at posting from `precioAplicable` (the last tier reached; below the first tier, the first tier's price; a branch table never written) (L902-909, L7006) | UC-SAL-003, BR-INV-006 | same tier rule (every product has the tier from 0, so a quantity always reaches one); deliberate: the page proposes the tier price and the seller may change it; the server uses the price sent, or the tier's when none is sent, and keeps the tier's beside it (`listPrice`); branch tables not ported |
| Due date `fecha + diasCredito \|\| 30`; cash → `fecha` (L7005) | UC-SAL-003, BR-SAL-004 | same; deliberate: no default of 30: a credit customer has its own days above 0 (BR-CLI-003) |
| Number `correlativo('VENTA','VTA')` VTA-000001 (L705-707) | UC-SAL-003, BR-NUM-002 | same prefix; deliberate: `VTA-YYYY-NNNNNN` of the sale date's year, gap-free |
| Entry 1: concept "Venta {numero}" (+ " · Cliente exento IVA"), class VE, origin VENTAS, reference the number, partner CLIENTE; debit total ("Cuenta por cobrar" / "Cobro"); credit base "Ingreso por venta" (`cuentaVentas \|\| CTA.VENTAS`); credit IVA "IVA débito fiscal" when above 0 (L7006) | UC-SAL-003, BR-SAL-014 | same type `VE`, reference, accounts and the exempt suffix; deliberate: origin `SALES`, document `SALE` (purpose `MAIN`), concept "Venta {VTA} · {razón social}"; one credit line per sale line (its base, the product's name), as the supplier invoices do, not one merged base; the customer is the document's, not a line partner; the customer's own accounts checked again (BR-CLI-012) |
| Entry 2 when cost > 0: "Costo de venta {numero}", origin COSTO_VENTAS; debit "Costo de mercadería vendida" (`cuentaCostoVentas \|\| CTA.COSTO_VENTAS`), credit "Salida de inventario" (`cuentaInventario \|\| CTA.INVENTARIO`) (L7006) | UC-SAL-003, BR-SAL-015 | same concept and the two roles; deliberate: purpose `COST`, type `VE`; one debit per product line with a cost, one credit of their sum; no customer accounts for cost or inventory (removed from the customer with 7a): always the roles' |
| `moverInventario` 'VENTA' at the average cost (L846-879) | UC-SAL-003, BR-INV-013, BR-INV-001 | same kind and valuation; deliberate: dated the issue's business date, not the sale date (BR-INV-009); through `inventory.api.StockEntries`, in the sale's transaction (no partial sale) |
| Success "Venta {numero} registrada por {Q}. Se generó la partida contable {partida} y el asiento de costo {…} automáticamente." with "Ver asiento" (L1613-1619) | UC-SAL-003 step 15 | deliberate: "Se emitió la factura {VTA}: {estado FEL}." and the sale's page opens, which shows the entries |
| `log('VENTA_REGISTRADA', …)` INFO (L7006) | UC-SAL-003 | deliberate: `audit_event` `sale.issue` INFO, then `sale.certify` or `sale.reject` (ADR-0010) |
| FEL: DEMO mode, "INFILE" label, `felEstado` `DEMO_SIN_CERTIFICACION`, no UUID; no retries, no contingency (L10980, L11455) | UC-SAL-003, BR-SAL-010, BR-INT-001 | deliberate: certification through `sales.api.FelCertifier` after the commit with an outbox and a worker (ADR-0018); a simulated certifier outside production; production refuses without a real one (BR-INT-006); contingency deferred: UC-INT (BR-INT-002) |
| `referencia` input of `registrarVenta29` (a free reference, never shown on the counter) (L7006) | UC-SAL-003 | deliberate: "Observaciones" (`notes`, up to 500); the VTA number is the entry's reference |
| Profiles CAJERO (pos), `sales.*` codes unchecked; no approval plan for sales (inventory "Roles") | every endpoint | deliberate: `sale.create`, `sale.read`, `sale.void` checked on the server (BR-APR-005); no approval to issue (the user's decision) |

### Other sales screens of the prototype

| Prototype (element and line) | Here | Status |
|---|---|---|
| FEL queue (L2718, a sketch) and "Centro de Integraciones" (L5322, a sketch) | UC-SAL-001 (`felStatus=PENDIENTE`) | deliberate: the sales pending certification are the list filtered by their FEL state; the certifier's connection and its monitoring deferred: UC-INT (a-11) |
| Fiscal request queue `ledgerFiscalView` (L3087, hidden) and the partner notes `notesView` (L3786-3788, conflict #6) | none | deferred: UC-SAL (notes, 7c) |
| Cotizaciones (L2688; `quoteToSale` L2690 only flips a status) | none | deferred: UC-SAL (quotes, not planned; "Not written yet") |
| Caja `VISTAS.caja` (L1976) and Facturación Tienda `POS38` (L10836, L11015, L11060, its own demo engine) | none | deferred: UC-POS (7d, c-10) |
| Facturación Masiva (L8562) | none | deferred: UC-BIL (increment 9) |

### Anular venta (`anularVenta` L1018, unreachable)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Reachable only from the dead `verVenta` L1726 (its "Anular" L1767 → `pedirAnular` L1772); the live annulment is a note | UC-SAL-004 | deliberate: "Anular venta" on the sale's page for `sale.void`, while the DTE may be cancelled (BR-SAL-001); after the window the route is a credit note (7c) |
| Modal "Anular venta": "Se revertirán las partidas contables y la mercadería regresará al inventario. Nada se borra…"; "Motivo"; "Cancelar" / "Anular" (L1772-1784) | UC-SAL-004 | same text, plus that the DTE is cancelled at SAT through the certifier and cannot be undone; the reason required, up to 500 characters |
| "Debe indicar el motivo de la anulación." (L1019) | UC-SAL-004 E8 | same: `REQUIRED` on `reason` |
| "La venta … ya está anulada." (L1021) | UC-SAL-004 E3 | same: `SAL_STATUS_INVALID` |
| "La venta … tiene cobros aplicados. Anúlelos primero." (credit with `pagado > 0`, L1023) | UC-SAL-004 E6, BR-SAL-009 | same: `SAL_HAS_COLLECTIONS`, raised from 7b-2 (collections) |
| No check of the DTE: the void cancels nothing at SAT | UC-SAL-004, BR-SAL-001, BR-SAL-012 | deliberate: the DTE is cancelled through the certifier after the local checks, and before the reversal |
| Stock: `DEVOLUCION_CLIENTE` per PRODUCTO line at `l.costo`, document `ANUL-{numero}` (L1025-1034) | UC-SAL-004, BR-INV-013 | same value and the services skipped; deliberate: kind `ANULACION_VENTA`, document `SALE` with the VTA number; `DEVOLUCION_CLIENTE` is a customer return (BR-INV-007, notes, 7c) |
| Entries: `anularPartida` on the sale and the cost entries (reversals "ANULACIÓN de …", origin ANULACION) (L1036-1037, L758-774) | UC-SAL-004, BR-JRN-014 | same: both reversed by `Postings.voidFor`, dated the sale's date (BR-JRN-005) |
| `estado = 'ANULADA'`, `saldo = 0` (L1039) | UC-SAL-004 | same |
| `log('VENTA_ANULADA', …, 'CRITICO')` (L1040) | UC-SAL-004, BR-AUD-002 | same severity: `audit_event` `sale.void` CRITICAL; `sale.void_request` WARNING when the cancellation is asked |

### Libro de Ventas (`salesBook` L5289)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Filters "Desde" / "Hasta" (default 2026-09-01 to 2026-09-30) (L5291) | UC-SAL-005, BR-REP-002 | deliberate: one month (`year`, `month`), the book's unit in law (a monthly summary closes each book); default the current month |
| Heading "REGISTRO DE VENTAS", "OPERACIÓN DEL MES · {from} AL {to}"; `reportHead` "Tipo Pol: TODOS LOS TIPOS", "Nivel: Detalle", "FOLIO: 0000001" (L5300, L5193) | UC-SAL-005 | same title and period line in the print layout; deliberate: no "Tipo Pol" or "Nivel" (they describe the journal, not this book); the folio is the printed page number, the authorised folios (SAT-7121) deferred: UC-REP |
| Columns Fecha, Tipo Doc. ("FACT" hard-coded), Serie ("—"), Num Doc. (the internal number), NIT (or "CF"), Cliente, Venta Bienes ("—"), Servicios (the base), Exportación ("—"), IVA, IDP ("—"), Total (L5298, L5301) | UC-SAL-005, BR-REP-002 | same columns but IDP; deliberate: Tipo Doc. `FACT` (the only DTE type of 7b-1), Serie and Número the DTE's from the certifier, the VTA number beside them; the receiver's NIT and name as issued; goods and services split by the product's kind; an "Exentas" column for exempt sales; Exportación 0 until exports exist; no IDP (a purchases-book column for fuel, BR-TAX-024) |
| Every sale dated in the range, voided ones counted in the totals; sorted date desc (L5296) | UC-SAL-005, BR-INT-001 | deliberate: only sales with a DTE (certified, cancellation pending, cancelled); a sale pending certification or rejected has no DTE and is left out (BR-SAL-011); a cancelled DTE is listed as "Anulada" with zero amounts and not summed; chronological (date ascending, then the DTE's series and number) |
| Footer "TOTALES · {n} VIGENTES · {m} ANULADAS" (L5303) | UC-SAL-005 | same counts and totals per column; deliberate: the month's summary (resumen) of every column |
| Empty "Sin ventas en el período." (L5302) | UC-SAL-005 | same text in Spanish (UI string) |
| "Imprimir / PDF"; "Excel / CSV" replaced by a print, "Exportación CSV deshabilitada en esta versión segura." (L5190, L5197, L6090) | UC-SAL-005 | "Imprimir" same through the books' print layout; deliberate: a CSV `libro-de-ventas-<año>-<mes>.csv`, as the other books (`UseCase-FIN.md`, "Common to every report") |
| No permission check, no log | UC-SAL-005 | deliberate: `report.read` like the other books (BR-APR-005); a CSV download writes `report.export` |

---

## Use Cases by Actor

### Seller Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-003 | Issue a sale invoice | `POST /api/v1/sales` | `sale.create` | BR-SAL-004, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-SAL-008, BR-SAL-010, BR-SAL-011, BR-SAL-013, BR-SAL-014, BR-SAL-015, BR-SAL-016, BR-INT-001, BR-INT-006, BR-TAX-001, BR-TAX-004, BR-CLI-001, BR-CLI-005, BR-CLI-007, BR-CLI-009, BR-CLI-012, BR-INV-002, BR-INV-003, BR-INV-006, BR-INV-009, BR-INV-010, BR-INV-013, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-NUM-002, BR-APR-005 |

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-004 | Void a sale | `POST /api/v1/sales/{id}/void` | `sale.void` | BR-SAL-001, BR-SAL-009, BR-SAL-010, BR-SAL-012, BR-INT-006, BR-INV-009, BR-INV-013, BR-JRN-005, BR-JRN-014, BR-PER-005, BR-AUD-002, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-001 | List sales | `GET /api/v1/sales` | `sale.read` | BR-SAL-010, BR-APR-005 |
| UC-SAL-002 | See a sale | `GET /api/v1/sales/{id}` | `sale.read` | BR-SAL-005, BR-SAL-010, BR-APR-005 |

### Books reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-005 | Sales book of a month | `GET /api/v1/reports/sales-book` | `report.read` | BR-REP-002, BR-INT-001, BR-SAL-011, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**Money and quantities** are integer cents and thousandths (ADR-0005), also on the wire. The figures, in order:

1. A line's `amount` is `quantity × unitPrice / 1000`, rounded half up.
2. The `subtotal` is the sum of the amounts, and the header `discount` is 0 to the subtotal.
3. A line's `discount` is round half up(`discount × amount / subtotal`). The difference between their sum and the header discount goes on the line with the largest amount (the first of equals); no line's discount goes above its amount (BR-SAL-006).
4. A line's net is `amount − discount`. Its `base` is round half up(`net × 10 000 / (10 000 + vatRate)`) and its `vat` the rest. For an exempt customer `base = net` and `vat = 0` (BR-SAL-005, BR-SAL-007).
5. `total = subtotal − discount`, the sum of the nets. `base`, `vat`, `goodsBase` (the `PRODUCTO` lines) and `servicesBase` (the `SERVICIO` lines) are sums.

**The balance of a sale** is its total less its collections. In 7b-1, before collections exist, a live `CREDITO` sale's balance is its total, and a `CONTADO` or `ANULADA` sale's is 0.

**FEL states** (BR-SAL-010), read by the web as:

| `status` / `felStatus` | Label | Meaning |
|---|---|---|
| `EMITIDA` / `PENDIENTE` | "Pendiente de certificar" | Committed, in the books, stock and balance; the certifier has not authorised it yet (BR-SAL-011) |
| `EMITIDA` / `CERTIFICADO` | "Certificada" | A DTE with its authorisation |
| `ANULADA` / `RECHAZADO` | "Rechazada" | The certifier refused it; the system reversed it at once (BR-SAL-013) |
| `EMITIDA` / `ANULACION_PENDIENTE` | "Anulación pendiente" | The void passed its local checks; the certifier has not cancelled the DTE yet (BR-SAL-012) |
| `ANULADA` / `ANULADO` | "Anulada" | The DTE cancelled and the sale reversed |

**The sale's shape** (`SaleResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `number` | `VTA-YYYY-NNNNNN` |
| `status`, `felStatus` | As above |
| `customer` | `{ id, code, legalName, nit, status, finalConsumer }` |
| `receiver` | `{ nit, name }`: the DTE's receiver as issued |
| `saleDate`, `dueDate`, `stockDate` | ISO dates |
| `branch`, `costCenter`, `businessLine`, `project` | `{ id, code, name, active }`; each but `branch` `null` when not set |
| `condition` | `CONTADO`, `CREDITO` |
| `receivedIn` | For a cash sale: `{ kind: "CASH" }` or `{ kind: "BANK_ACCOUNT", bankAccount: { id, name, bankName } }`; `null` on credit |
| `vatExempt`, `exemptionDocument`, `vatRate` | Boolean; text or `null`; basis points (1200) |
| `currency` | `GTQ` |
| `subtotal`, `discount`, `total`, `base`, `vat`, `goodsBase`, `servicesBase`, `balance` | Cents |
| `lineCount`, `notes` | 1 to 50; text or `null` |
| `fel` | `{ uuid, series, number, certifiedAt, rejectCode, cancelRefusalCode, cancelledAt }`: each `null` until the state sets it |
| `entry`, `costEntry` | `{ id, number, status }` (from `Postings.states`); `costEntry` `null` for a sale without cost |
| `reversal`, `costReversal` | `{ id, number }` once reversed, else `null` |
| `issuedBy` | `{ id, name }` |
| `voidReason`, `voidRequestedAt`, `voidRequestedBy`, `voidedAt`, `voidedBy` | `voidRequestedBy` and `voidedBy` `{ id, name }` (`voidedBy` `null` for a rejection by the worker); `null` until set |

The list's items carry this shape. The detail (UC-SAL-002) adds `lines`, `[{ lineNo, product: { id, code, name, unit, kind, active }, description, quantity, listPrice, unitPrice, amount, discount, base, vat, cost }]` in `lineNo` order. `cost` is `null` without `stock_cost.read` (as the stock's values, UC-INV-001) and for a `SERVICIO`.

**The choices of the issue page** come from the readers' own endpoints:

- customers from `GET /api/v1/customers?status=ACTIVO` (UC-CLI-001, `customer.read`);
- branches, cost centres, business lines and projects from UC-DIM-001 (`dimension.read`);
- products and their tiers from UC-INV-001 (`product.read`), their stock from UC-INV-002 (`stock.read`, only a hint);
- bank accounts from UC-TRE-001 (`bank.read`);
- the system accounts for the preview from UC-COA-006 (`account.read`).

`VENTAS_AUX` and `CONTADOR` hold `customer.read`, `dimension.read`, `account.read`, `product.read` and `stock.read` (`VENTAS_AUX` the last two since the user's decision of 2026-11-25, `PERMISSIONS.md`, "Seeded profiles"); neither holds `bank.read`. So their cash sales go to the cash account only: without `bank.read` "Recibido en" offers "Caja" only, and the server refuses a cash sale received on a bank account from a session without it (E17, the user's decision of 2026-11-25). Without `product.read` the page cannot pick products.

### UC-SAL-001: List sales

**Goal:** The user finds a sale, or the sales of a customer, or those waiting for the certifier.

**Description:** Returns the company's sales, newest sale date first, with filters by customer, status, FEL state, condition, branch, dates and a search. The screen "Facturas de venta" shows the table; the customer's page lists its latest ten (UC-CLI-002, 7b-1). The filter `felStatus=PENDIENTE` shows what still waits for the certifier.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Ventas, Facturas de venta; filters or searches; or "Ver todas las facturas" on a customer's page |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-010, BR-APR-005

**Prototype:** `VISTAS.ventas` (the wrapper L11081 over L3120), `tablaVentas` L3377. Deliberate differences: the parity table "Facturación y Ventas".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Facturas de venta" |
| 2 | Web | Sends `GET /api/v1/sales` |
| 3 | System | Validates the parameters; reads the tenant's sales with the filters under RLS, ordered, one page plus one row, with the customers' codes and names (`Customers.find`), the branches' and the entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table: Número, Fecha, Cliente (the receiver's name, NIT below), DTE (series-number, or "—"), Condición, Total, Saldo, Vence, Estado (the FEL label with its tag). A row opens the sale's page; "Nueva factura" shows for a user with `sale.create` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400 QUERY_PARAM_INVALID` with `params.param` for: an unknown parameter; a `status`, `felStatus` or `condition` outside its values; a `customerId` or `branchId` that is not a UUID; a `from` or `to` that is not a date, or `from` after `to`; `q` over 50 characters. A sort field outside the whitelist answers `400 SORT_FIELD_INVALID`, and a `size` above 200 `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `customerId`, `status`, `felStatus` (both repeatable), `condition`, `branchId`, `from` and `to` (the sale date, inclusive), `q`; they are kept in the URL |
| 2 | System | Keeps the sales matching all of them. `q` matches the VTA number, the DTE's number or the receiver's name anywhere, ignoring case and accents, and the receiver's NIT when `q` normalises to one. An id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/sales`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200).

- **Filter whitelist:** `customerId`, `status` (repeatable), `felStatus` (repeatable), `condition`, `branchId`, `from` and `to` (sale date; no default: all dates), `q` (at most 50 characters).
- **Sortable fields:** `saleDate`, `number`, `total`, `dueDate`; default `-saleDate` (sale date descending, then number descending, then `id`).
- **Indexes:** `saleDate` is served by `sale_date_idx`, `number` by `sale_number_key`, `total` by `sale_total_idx`, `dueDate` by `sale_due_idx`. The customer filter uses `sale_customer_idx`, the branch filter `sale_branch_idx`, and `felStatus=PENDIENTE` or `ANULACION_PENDIENTE` alone `sale_fel_open_idx`. `q` scans the tenant's rows (plans with the migration `sal_sale`).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193e1a0-2b00-7a10-8c01-000000005a01", "number": "VTA-2026-000001", "status": "EMITIDA", "felStatus": "CERTIFICADO",
               "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A.", "nit": "56781234", "status": "ACTIVO", "finalConsumer": false },
               "receiver": { "nit": "56781234", "name": "Corporación Hotelera del Lago, S.A." },
               "saleDate": "2026-11-24", "dueDate": "2026-12-24", "stockDate": "2026-11-24",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true }, "costCenter": null, "businessLine": null, "project": null,
               "condition": "CREDITO", "receivedIn": null, "vatExempt": false, "exemptionDocument": null, "vatRate": 1200, "currency": "GTQ",
               "subtotal": 1120000, "discount": 20000, "total": 1100000, "base": 982143, "vat": 117857, "goodsBase": 526148, "servicesBase": 455995,
               "balance": 1100000, "lineCount": 2, "notes": null,
               "fel": { "uuid": "5c1f…", "series": "SIM1A2B", "number": "1234567890", "certifiedAt": "2026-11-24T16:02:11Z", "rejectCode": null, "cancelRefusalCode": null, "cancelledAt": null },
               "entry": { "id": "…", "number": "VE-2026-000001", "status": "POSTED" }, "costEntry": { "id": "…", "number": "VE-2026-000002", "status": "POSTED" },
               "reversal": null, "costReversal": null, "issuedBy": { "id": "…", "name": "Vendedor Demo" },
               "voidReason": null, "voidRequestedAt": null, "voidRequestedBy": null, "voidedAt": null, "voidedBy": null, "version": 2, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-001-01 | List on screen | In the first demo company, a sale the spec issues as the seller (`ventas@example.test`, `VENTAS_AUX`), certified by the simulated certifier | Open "Facturas de venta"; search its number | The row with its number, customer, total and "Certificada" | A row opens the sale's page; the auditor sees the list and no "Nueva factura" | e2e |
| TC-SAL-001-02 | Body and default order | Three sales: two dated today (numbers 000002 and 000003), one yesterday | `GET /sales` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `entry` and `costEntry` with their numbers; `balance` equals `total` on credit and 0 for cash; `page.hasNext` false and no `total` | api |
| TC-SAL-001-03 | Sort and invalid sort | Sales with different totals and due dates, two with the same total | `sort=total`; `sort=-number`; `sort=dueDate`; `sort=customer` | Totals ascending with the id as tie break; numbers descending; due dates ascending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-SAL-001-04 | Filters | Sales of two customers and two branches, credit and cash, one pending (the simulated certifier unreachable), one rejected, one voided, on three dates | `customerId`; `status=ANULADA`; `felStatus=PENDIENTE`; `felStatus=RECHAZADO&felStatus=ANULADO`; `condition=CONTADO`; `branchId`; `from`/`to`; `q` with part of the receiver's name in lower case and without accents; `q` with the DTE number; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-SAL-001-05 | Invalid parameters | none | `status=PAGADA`; `felStatus=DEMO`; `condition=X`; `customerId=abc`; `from=2026-13-01`; `from` after `to`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-SAL-001-06 | Tenant isolation and no permission | Sales in tenants A and B; a user without `sale.read` | `GET` as a user of B; with A's customer as `customerId`; as the user without the permission | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `sale.read` | A's numbers do not show | api |

### UC-SAL-002: See a sale

**Goal:** The user reads a sale, its lines with the IVA split, its DTE, its entries and what happened to it.

**Description:** Returns the sale with its lines, totals, balance and due date, its FEL data, its entries (numbers and states) and, once reversed, the reversals, the reason and who voided it. The page shows the header, the receiver and the DTE (authorisation, series, number, certification date), and the lines: Producto, Descripción, Cantidad, Precio unitario, Importe, Descuento, Base, IVA, and Costo with `stock_cost.read`. Then the totals (Subtotal, Descuento, Base, IVA, Total; "Bienes" and "Servicios" under the base) and "Saldo" and "Vence" on credit. It links to each entry (with `journal.read`, UC-JRN-003) and to the customer (with `customer.read`, UC-CLI-002). "Anular venta" is offered for a user with `sale.void` while the sale is `CERTIFICADO` and today is within its cancellation window (UC-SAL-004).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a sale from the list, from a customer's page, from its entry (UC-JRN-003), from the kardex or from the book |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-005, BR-SAL-010, BR-APR-005

**Prototype:** `verVenta` L3115. Deliberate differences: the parity table "Facturación y Ventas".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a sale |
| 2 | Web | Sends `GET /api/v1/sales/{id}` |
| 3 | System | Reads the sale under RLS with its lines and their products, the customer, the bank account (when cash on one), the branch and dimensions, the entries' and reversals' numbers (`Postings.states`), the names of who issued, asked the void and voided it, and the cancellation deadline (`SalesParameters.dteCancellationDeadline`) |
| 4 | System | Answers `200` with the sale's shape plus `lines` and `voidableUntil` (ISO date, `null` unless `CERTIFICADO`), and `ETag` |
| 5 | Web | Shows the page; the state's tag and its note ("Pendiente de certificar: la factura se envió al certificador y se reintentará automáticamente."; "Anulación pendiente: …"); "Anular venta" follows the state, the window and the user's permissions (the API decides) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A rejected or voided sale** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Rechazada" with the certifier's code and the note that the system reversed it and a new invoice must be issued with the data corrected; or "Anulada" with the reason, who voided it, when, and the reversals' numbers as links. No action is offered |

**A2: A cancellation refused** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A `CERTIFICADO` sale with `fel.cancelRefusalCode` shows the certifier's code of the last refused cancellation |

#### API Endpoint

`GET /api/v1/sales/{id}`: synchronous. Answers the sale's shape plus `lines` and `voidableUntil`. `ETag` is the version.

**Sample Response** `200`, `ETag: "2"`, the lines only

```json
{ "lines": [ { "lineNo": 1, "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "kind": "PRODUCTO", "active": true },
               "description": null, "quantity": 120000, "listPrice": 5000, "unitPrice": 5000, "amount": 600000, "discount": 10714,
               "base": 526148, "vat": 63138, "cost": 312000 },
             { "lineNo": 2, "product": { "id": "…", "code": "S001", "name": "Servicio de seguridad", "unit": "mes", "kind": "SERVICIO", "active": true },
               "description": "Noviembre 2026, puesto 3", "quantity": 1000, "listPrice": 520000, "unitPrice": 520000, "amount": 520000, "discount": 9286,
               "base": 455995, "vat": 54719, "cost": null } ],
  "voidableUntil": "2026-12-31" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-002-01 | Sale page on screen | A sale the spec issues as the seller with a product line and a service line, certified | Open it from the list | The header, the DTE's authorisation, series and number, the lines with discount, base and IVA, the totals, "Saldo", "Vence", the two entries' numbers | The seller sees no "Anular venta"; the finance manager (`finanzas@example.test`) does | e2e |
| TC-SAL-002-02 | Body with lines and entries | A certified credit sale of two lines, one `PRODUCTO` | `GET /sales/{id}` as the accountant (`stock_cost.read`), then as a seller (no `stock_cost.read`) | `200`, `ETag` | Lines in order with `amount`, `discount`, `base`, `vat`, `listPrice`; `cost` set for the product line, then `null`; `entry` and `costEntry` `POSTED`; `voidableUntil` the last day of next month; `issuedBy` the issuer's name | api |
| TC-SAL-002-03 | A rejected and a voided sale | A sale rejected by the simulated certifier; a voided sale | `GET` each | `200` | `ANULADA`/`RECHAZADO` with `fel.rejectCode`, `balance` 0, both entries `VOIDED` with reversals, `voidedBy` `null`; `ANULADA`/`ANULADO` with `voidReason`, `voidedBy`, `fel.cancelledAt`; `voidableUntil` `null` | api |
| TC-SAL-002-04 | Not found, tenant isolation, no permission | A sale of tenant A; a user without `sale.read` | `GET` it as a user of B; a random id; `abc`; as the user without the permission | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `sale.read` | | api |

### UC-SAL-003: Issue a sale invoice

**Goal:** The seller issues an invoice to a customer. It is in the books, in the stock and, on credit, in the customer's receivables at once, and it becomes a DTE as soon as the certifier authorises it.

**Description:** Issues a sale to an `ACTIVO` customer, or to the company's consumer final (BR-CLI-001, BR-CLI-007), at a branch (BR-SAL-016), on credit or for cash, with 1 to 50 lines of products or services and an optional header discount. Everything the certifier would check that can be checked locally is checked first:

- credit enabled and the limit, with the stored balance (BR-SAL-004);
- the exemption's validity (BR-SAL-007);
- the consumer-final limit (BR-TAX-004);
- the stock (BR-INV-002).

Then, in one transaction (ADR-0018):

- takes the next `VTA` number of the sale date's year (BR-NUM-002);
- splits each line's net into base and IVA (BR-SAL-005, BR-SAL-006);
- posts the sale entry `VE` (BR-SAL-014);
- takes the stock of each `PRODUCTO` line out at its average cost, dated the issue's business date (BR-INV-013), and posts the cost entry `VE` (BR-SAL-015);
- on credit, raises the customer's balance;
- saves the sale `EMITIDA` and `PENDIENTE` (BR-SAL-010) with its outbox row.

After the commit the request asks the certifier. The sale becomes `CERTIFICADO`, or is voided by the system when the certifier rejects it (BR-SAL-013), or stays `PENDIENTE` for the worker when no answer comes. A sale needs no approval. **7b-1:** it also makes UC-CLI-008 E5 live (`sales` implements `partners.api.CustomerHolds`), and gives the customers their balance (UC-CLI-001, UC-CLI-002). The test cases of those changes are here: TC-SAL-003-21 and TC-SAL-003-22.

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Nueva factura" on the list, or "Facturar" on an `ACTIVO` customer's row or page (the page with the customer chosen); fills it; "Emitir factura"; confirms |

**Preconditions:**

- Permissions `sale.read` and `sale.create`, and for the pickers those named above; `bank.read` for a cash sale received on a bank account (E17).
- A certifier configured (BR-INT-006).
- An open accounting period for the sale date.
- The system roles the posting needs name an account: `SALES`; `RECEIVABLES` on credit or `CASH` for cash in "Caja"; `VAT_DEBIT` with IVA; `COST_OF_SALES` and `INVENTORY` with a product line.

**Postconditions (Success):**

- A sale `EMITIDA` with its number, lines, totals, due date and stock date. Its `felStatus` is `CERTIFICADO` once the certifier answered within the request, else `PENDIENTE` with an open `CERTIFY` outbox row, or `RECHAZADO` with the sale `ANULADA` (A2).
- Its sale entry `POSTED` (origin `SALES`, type `VE`, document `SALE`, purpose `MAIN`, the next `VE` number of the sale date's year, `reference` the VTA number), and with a product line of cost above 0 its cost entry (purpose `COST`).
- A `VENTA` stock movement per `PRODUCTO` line.
- On credit, `customer_balance` raised by the total.
- An `audit_event` `sale.issue` (INFO) with: the number; the customer's code; the receiver's NIT; the sale date; the condition; the total, discount, base and IVA; the number of lines; the branch's and the dimensions' codes; the bank account (or `CASH`); the entries' numbers. The lines are summarised, not copied.
- Then `sale.certify` (INFO, with the DTE's UUID, series and number) or `sale.reject` (WARNING, with the certifier's code), and the ledger's `journal_entry.post` for each entry.

**Rules:** BR-SAL-004, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-SAL-008, BR-SAL-010, BR-SAL-011, BR-SAL-013, BR-SAL-014, BR-SAL-015, BR-SAL-016, BR-INT-001, BR-INT-006, BR-TAX-001, BR-TAX-004, BR-CLI-001, BR-CLI-005, BR-CLI-007, BR-CLI-009, BR-CLI-012, BR-INV-002, BR-INV-003, BR-INV-006, BR-INV-009, BR-INV-010, BR-INV-013, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-NUM-002, BR-APR-005

**Prototype:** `VISTAS.pos` L1421 with its wrappers L3874, L7002, L7219, and `cobrar` L7221 → `registrarVenta29` L7006 (bound at L7007); `precioAplicable` L902-909. Deliberate differences: the parity table "Nueva venta".

**Lock order:** as "Entities", "Lock order", "Issue".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva factura" (`/ventas/nueva`). Fills: Cliente ("Consumidor Final" by default; the info line shows NIT, credit days, limit, balance and available, and "Exento de IVA" with its constancia), Fecha (today), Sucursal (proposed by BR-SAL-016), Condición (Crédito when the customer has credit, else Contado; Crédito disabled for a customer without credit), "Recibido en" for cash (Caja, or an active bank account), Centro de costo, Línea de negocio and Proyecto (the customer's defaults, editable), and lines (Producto, Descripción, Cantidad 1, Precio unitario with the tier price, Importe, Descuento, Base, IVA). Then Descuento (Q), Observaciones, the totals and the preview of the entries. The consumer final's notice of the Q2,500.00 limit is shown. Clicks "Emitir factura"; the confirmation says the invoice posts at once and is sent to the certifier; confirms |
| 2 | Web | Sends `POST /api/v1/sales` with the body and an `Idempotency-Key` |
| 3 | System | Checks a certifier is configured (E4); validates the body (types, limits, codes, unknown fields refused; the sale date not after today in Guatemala, not before 2026-01-01, not before today less `SalesParameters.dteEmissionBackDays`, BR-SAL-008; the discount at most the subtotal, BR-SAL-006) |
| 4 | System | In one transaction: locks the customer (`Customers.lock` on credit, `Customers.share` for cash) before inserting anything that references it. Checks it is the company's and `ACTIVO` (BR-CLI-001; the consumer final always is, BR-CLI-007). On credit: credit enabled (E6). With an exemption: its validity on or after the sale date (E8). Sets the receiver (the customer's NIT and legal name, or `CF` and "Consumidor Final") |
| 5 | System | Reads the branch, the cost centre, the business line and the project `FOR SHARE` (active values of the company). Checks each line's product is active (BR-INV-010). Takes the tier price of each line (`Products.tierPrices`, BR-INV-006) as its `listPrice`, and as its unit price when none was sent. Reads the IVA rate of the sale date (`TaxRates.vatRateBp`, BR-TAX-001) and computes each line's amount, discount, base and IVA and the totals (BR-SAL-005, BR-SAL-006) |
| 6 | System | For the consumer final, checks the total is below `SalesParameters.finalConsumerLimit(saleDate)` (E9, BR-TAX-004). On credit, checks the customer's stored balance (`customer_balance`, read under its lock; pending sales count, BR-SAL-011) plus the total is not above its credit limit (E7, BR-SAL-004), and sets the due date to the sale date plus its credit days. For cash the due date is the sale date |
| 7 | System | Resolves the accounts (BR-SAL-014, BR-SAL-015):<br>- the debit: on credit the customer's own receivables account or else the `RECEIVABLES` role's; for cash the bank account's ledger account (read, then locked as "Lock order" says, active and in GTQ, BR-TRE-008) or else the `CASH` role's;<br>- the sales credit: the customer's own sales account or else the `SALES` role's;<br>- the IVA credit: the customer's own IVA debit account (only the role's own, BR-CLI-012) or else the `VAT_DEBIT` role's, when the IVA is above 0;<br>- with a product line, the `COST_OF_SALES` and `INVENTORY` roles' (`SystemAccounts.accountFor`).<br>Tests the customer's own accounts the posting uses against BR-CLI-012 (`partners.api.CustomerAccounts`), the IVA debit one first (E11) |
| 8 | System | Sets the stock date (today's business date in Guatemala, BR-INV-013); takes the next `VTA` number of the sale date's year (`NumberSequences.next`) |
| 9 | System | Posts the sale entry through `Postings.post` with UC-JRN-001's checks: accounts posting and active; the dimensions each line requires and their state; the period of the sale date open, under a shared lock; the next `VE` number of the year (BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001). The entry:<br>- dated the sale date; `reference` the VTA number; `concept` "Venta {VTA} · {receiver's name}", plus " · Cliente exento IVA" when exempt, cut at 200 characters;<br>- line 1 the debit of the total;<br>- then the credits of each sale line's base, in line order (description: the product's name); a line whose base is 0 (its net taken whole by the discount) gives no credit line;<br>- then the IVA credit, when above 0;<br>- every line carries the sale's branch, cost centre, business line and project, and nothing is filled in by the server (BR-DIM-002) |
| 10 | System | With `PRODUCTO` lines, takes their stock out through `StockEntries.saleOut`: a `VENTA` movement per line in product id order, at the branch, dated the stock date, with the document `SALE`, the sale's id and number. Each line's value is the average cost the trigger computes (BR-INV-001), and is answered as the line's `cost` |
| 11 | System | When some cost is above 0, posts the cost entry through `Postings.post`, purpose `COST`, dated the sale date, `reference` the VTA number, `concept` "Costo de venta {VTA}". One debit to the `COST_OF_SALES` role's account per product line with a cost above 0, then one credit of their sum to the `INVENTORY` role's account, each with the sale's dimensions (BR-SAL-015) |
| 12 | System | Inserts the sale `EMITIDA` / `PENDIENTE` with its entries and lines (on credit the balance trigger raises `customer_balance`), and its `CERTIFY` outbox row. Inserts the `audit_event` `sale.issue`, and stores the answer for the `Idempotency-Key`. Commits |
| 13 | System | After the commit, claims the outbox row and calls `FelCertifier.certify` with the sale as the DTE: the issuer, the receiver, the date, the items with their quantities, prices, discounts and IVA, the totals, and the sale's id as the reference |
| 14 | System | The certifier answers `CERTIFIED`. In a short transaction: locks the sale, sets `CERTIFICADO` with the UUID, series, number and certification date, marks the outbox row done, and inserts the `audit_event` `sale.certify`. Answers `201` with the sale (and its `lines`) as it now stands, `Location` and `ETag` |
| 15 | Web | Shows "Se emitió la factura {VTA}: certificada." and opens the sale's page |

#### Error Flows

Every refusal of steps 3 to 11 saves nothing, takes no number and calls no certifier.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.create` |
| 2 | Web | A user without it sees no "Nueva factura" and no "Facturar" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-006, BR-SAL-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error comes in one answer:<br>- `REQUIRED`: `customerId`, `saleDate`, `branchId`, `condition`, `lines`; `lines[n].productId`, `lines[n].quantity`.<br>- `INVALID_FORMAT`: a date or a UUID.<br>- `TOO_LONG`: `notes` over 500, a description over 200.<br>- `OUT_OF_RANGE`: `saleDate` after today with `params.max`, or before 2026-01-01 or the certifier's tolerance with `params.min`; `lines` empty or over 50; a `quantity` below 1 or above its limit; a `unitPrice` below 1 or above its limit (also a tier price of 0 taken by A9, with `params.min` 1); a line whose amount rounds to 0; `discount` below 0, or above the subtotal with `params.max`; a line whose amount is above 1 000 000 000 000 cents; a total of 0 on `lines`.<br>- `NOT_ALLOWED_VALUE`: `condition` outside the two; `receivedIn` on a credit sale; `currency` other than `GTQ`.<br>- `UNKNOWN_FIELD`: `number`, `status`, `felStatus`, `total`, `base`, `vat`, `amount`, `dueDate`, `stockDate`, `lineNo`, `listPrice`, `cost`, or an unknown field |
| 2 | Web | Shows each error under its field and line; the page refuses a discount above the subtotal before sending |

**E3: A reference cannot be used** (at Steps 4, 5 and 7) `VALIDATION_FAILED` (BR-INV-010, BR-TRE-008, BR-SAL-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each answers on its field:<br>- `REFERENCE_NOT_FOUND`: an id that is not a customer, branch, cost centre, business line, project, product or bank account of the company.<br>- `REFERENCE_INACTIVE`: an inactive branch, cost centre, business line, project, product or bank account. A bank account found inactive or on another ledger account once locked answers `REFERENCE_INACTIVE` or `REFERENCE_NOT_ALLOWED` on `receivedIn.bankAccountId`.<br>- `REFERENCE_NOT_ALLOWED`: a bank account in another currency, on `receivedIn.bankAccountId` |
| 2 | Web | The pickers offer active values only |

**E4: No certifier** (at Step 3) `SAL_CERTIFIER_NOT_CONFIGURED` (BR-INT-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No certifier is configured (production until one is chosen, a-11), so no implementation of `FelCertifier` is active. Answers `503` with no `Retry-After`; nothing is saved. The simulated certifier is never used in its place |
| 2 | Web | Says invoices cannot be issued until the company's FEL certifier is configured |

**E5: Customer not active** (at Step 4) `SAL_CUSTOMER_NOT_ACTIVE` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is not `ACTIVO` (pending approval, rejected, inactive or blocked), read under its lock. Answers `422` with `params.customer` (its code) and `params.status` |
| 2 | Web | Says the customer cannot be invoiced now |

**E6: Credit not allowed** (at Step 4) `SAL_CREDIT_NOT_ALLOWED` (BR-SAL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `CREDITO` sale to a customer without credit enabled, the consumer final among them. Answers `422` with `params.customer` |
| 2 | Web | "Crédito" is disabled for such a customer |

**E7: Credit limit exceeded** (at Step 6) `SAL_CREDIT_LIMIT_EXCEEDED` (BR-SAL-004, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer's stored balance plus the total is above its credit limit. Answers `422` with `params.limit`, `params.balance` and `params.total` (cents) |
| 2 | Web | Shows the limit, the balance and the available amount, formatted |

**E8: Exemption ended** (at Step 4) `SAL_EXEMPTION_EXPIRED` (BR-SAL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is exempt and its exemption's validity is before the sale date. Answers `422` with `params.validUntil` (ISO date) |
| 2 | Web | Says the customer's exemption constancia ended and must be renewed on its page before invoicing (a sensitive change, BR-CLI-004) |

**E9: Consumer-final limit** (at Step 6) `SAL_FINAL_CONSUMER_LIMIT` (BR-TAX-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale to the consumer final whose total is at or above the limit in force on the sale date. Answers `422` with `params.limit` and `params.total` (cents) |
| 2 | Web | Says that from Q2,500.00 the receiver must be identified, and offers to pick or request the customer |

**E10: A system account is missing** (at Step 7) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-SAL-014, BR-SAL-015, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A role the posting needs names no account: `RECEIVABLES` on credit when the customer names none, `CASH` for cash in "Caja", `SALES` when the customer names none, `VAT_DEBIT` with IVA, `COST_OF_SALES` or `INVENTORY` with a product line. Answers `422` with `params.role`. A customer that names its own account while the role names none is E11 |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E11: The customer's own account cannot be posted** (at Step 7) `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` (BR-CLI-012), the carry-over of the security review of 7a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An own account of the customer that the posting would use fails BR-CLI-012. That is one of:<br>- its IVA debit account (with IVA above 0) is not the role's account itself;<br>- its receivables or sales account is not its role's account or one beside it;<br>- another system role names it;<br>- a bank account holds it;<br>- its role names no account.<br>A customer saved before a role moved may name such an account. Answers `422` with `params.field` (`receivablesAccountId`, `salesAccountId`, `vatDebitAccountId`) and `params.account` (its code) |
| 2 | Web | Says the customer's account must be corrected on the customer's page |

**E12: The posting is refused** (at Steps 9 and 11) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged:<br>- no period for the sale date (`409`);<br>- the period closed (`409`, `year` and `month`);<br>- an account inactive (`422`, its code);<br>- a line whose account requires a dimension the sale does not name (`422`, `line`), since no default is filled in (BR-DIM-002).<br>`line` is the entry's line: 1 for the debit, then the sales credits (the sale lines with a base above 0, in line order), then the IVA; for the cost entry its own lines |
| 2 | Web | Shows the ledger's message for the code and keeps the page's values |

**E13: Insufficient stock** (at Step 10) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product line asks more than the stock of the product at the branch, read under the product's lock (also when another sale took it first). `StockEntries` answers, never the trigger: `422` with `params.product`, `params.branch` (codes), `params.available` and `params.requested` (thousandths). Two lines of one product count together |
| 2 | Web | Marks the line and shows the available quantity |

**E14: The stock refuses the date** (at Step 10) [api] `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product has a movement at the branch dated after today (a data fix or a clock change). Answers `409` with `params.product` (code) and `params.lastDate` |

**E15: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`, or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body replay the stored `201`: no second sale, entry, stock movement, number or certifier call. The stored answer is the sale as committed at step 12 (`felStatus` `PENDIENTE`), not the state after the certifier's answer (A5). Another body: `422 IDEMPOTENCY_KEY_REUSED`. While the first runs: `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E16: Waited too long for a lock** (at Steps 4 to 12) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the customer, a bank account, a product, the `VTA` or `VE` counter, or the period (a close) past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E17: A bank account without `bank.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005; the user's decision of 2026-11-25)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A cash sale with `receivedIn` `BANK_ACCOUNT` from a session that holds `sale.create` but not `bank.read` (`VENTAS_AUX` and `CONTADOR` hold none): answers `403` with `params.permission` = `bank.read`, before any lock; nothing is saved and no number is taken. The same sale with "Caja" is issued |
| 2 | Web | "Recibido en" offers "Caja" only to a user without `bank.read` |

#### Alternative Flows

**A1: The certifier is unreachable or times out** (at Step 13) (BR-SAL-010, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The connection is refused, or no answer comes in time. The sale stays `PENDIENTE`; the outbox row keeps `last_error` (`UNREACHABLE` or `TIMEOUT`) and its next attempt. Answers `201` with the sale `PENDIENTE` |
| 2 | Web | "Se emitió la factura {VTA}. Pendiente de certificar: se reintentará automáticamente." The sale's page shows the state |
| 3 | System | `SaleFelWorker` claims the row later. After an unknown outcome (a `TIMEOUT`, a `CERTIFIER_ERROR`, a `RECORD_FAILED`, or a claim that expired with no outcome) it asks `find(reference)` first: `VALID` sets `CERTIFICADO` with the data found, and `certify` is not called again (A3). `NONE` calls `certify`. After `UNREACHABLE` (nothing was sent) it calls `certify` at once. A `REJECTED` answer is A2 |

**A2: The certifier rejects the sale** (at Step 13 or by the worker) (BR-SAL-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | In one transaction, voids the sale at once (lock order of a reversal):<br>- `Postings.voidFor(SALE, id, "Rechazo FEL {code}")` reverses both entries on the sale's date; the period is open, since a close waits for no `PENDIENTE` sale (BR-PER-005);<br>- `StockEntries.saleReturn` gives the stock back with `ANULACION_VENTA` movements dated today's business date (BR-INV-013);<br>- sets `RECHAZADO` / `ANULADA` with `fel_reject_code` (the balance trigger lowers `customer_balance` on credit);<br>- marks the outbox row done;<br>- inserts the `audit_event` `sale.reject` (WARNING, with the certifier's code; the actor is the issuer in the request, the system for the worker).<br>No `sale.void` and no person is needed: no DTE exists to cancel. The request answers `201` with the sale `ANULADA` / `RECHAZADO` |
| 2 | Web | "El certificador rechazó la factura ({código}). Se anuló automáticamente; corrija los datos y emita una nueva." The page keeps no form state: the seller starts again from the customer |

**A3: Timed out after the certifier succeeded** (at Step 13) (BR-SAL-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The certifier created the DTE but its answer did not arrive. The request answers `201` with `PENDIENTE` (A1). The worker's `find` then answers `VALID`, and the sale becomes `CERTIFICADO` with that authorisation; one DTE exists for the sale, never two |

**A4: A credit sale** (at Step 4) (BR-SAL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is locked `FOR NO KEY UPDATE`, E6 and E7 apply, the due date is the sale date plus its credit days, the debit is the receivables account, and `customer_balance` rises by the total. A pending sale already counts in the balance (BR-SAL-011) |

**A5: Idempotent replay after the certification** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A retry with the same key and body after the first request finished answers the stored `201` (`felStatus` `PENDIENTE`), and does not call the certifier |
| 2 | Web | Opens the sale's page, which reads the sale's current state (UC-SAL-002) |

**A6: A cash sale received on a bank account** (at Step 7) (BR-SAL-014, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The debit goes to the bank account's ledger account. On the account's first movement `markUsed` sets its `has_movements`, so its ledger account no longer changes (BR-TRE-002); otherwise the account is read `FOR SHARE`. The sale shows in the account's balance and general ledger, and is not a bank movement (BR-TRE-004) |

**A7: An exempt customer** (at Step 5) (BR-SAL-007, BR-SAL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each line's base is its net and its IVA 0; the entry has no IVA line; the concept says " · Cliente exento IVA"; the exemption's document is frozen on the sale |

**A8: Services only** (at Steps 10 and 11) (BR-INV-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No stock moves and no cost entry is posted (`costEntry` `null`); a product line whose stock value is 0 also gives no cost line |

**A9: No unit price sent** (at Step 5) (BR-INV-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line without `unitPrice` takes the tier price of its quantity; the page always sends the price it shows |

**A10: The customer names its own accounts** (at Step 7) (BR-CLI-012, BR-SAL-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A customer with its own receivables or sales account gets the debit or the sales credits on that account instead of the role's, when BR-CLI-012 allows it (else E11). A cost line always posts to the roles' accounts |

#### API Endpoint

`POST /api/v1/sales`: synchronous. The certification is attempted after the commit within the same request, with a timeout of 10 seconds (a setting); A1 covers the rest.

**`Idempotency-Key` required:** it posts entries, moves stock, takes numbers and asks for a DTE.

**Body:**

- `customerId`; `saleDate`; `branchId`; `costCenterId`, `businessLineId`, `projectId` (each optional).
- `condition` (`CONTADO`, `CREDITO`).
- `receivedIn` (cash only, optional; default `{ "kind": "CASH" }`): `{ "kind": "CASH" }` or `{ "kind": "BANK_ACCOUNT", "bankAccountId": "…" }`.
- `discount` (cents, optional, default 0); `currency` (optional, `GTQ` only); `notes` (optional, up to 500).
- `lines` (1 to 50): each `{ productId, description, quantity, unitPrice }`, as E2 says; `unitPrice` optional (A9). The lines are numbered by their order in the array.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "customerId": "0193c1a0-2b00-7a10-8c01-000000000c02", "saleDate": "2026-11-24",
  "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "condition": "CREDITO", "discount": 20000,
  "lines": [ { "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 120000, "unitPrice": 5000 },
             { "productId": "0193c1a0-2b00-7a10-8c01-000000000s01", "description": "Noviembre 2026, puesto 3", "quantity": 1000, "unitPrice": 520000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/sales/{id}`, `ETag: "2"`:

- the sale: `number` `VTA-2026-000001`, `status` `EMITIDA`, `felStatus` `CERTIFICADO` with its `fel`, `subtotal` 1120000, `discount` 20000, `total` 1100000, `base` 982143, `vat` 117857, `balance` 1100000, `dueDate` the sale date plus the customer's credit days, `stockDate` today;
- `entry` `{ "number": "VE-2026-000001", "status": "POSTED" }` and `costEntry` `{ "number": "VE-2026-000002" }`;
- its `lines` (discounts 10714 and 9286).

The sale entry: line 1 debits the receivables account 1100000, line 2 credits the sales account 526148, line 3 credits it 455995, line 4 credits the IVA debit account 117857. The cost entry debits `COST_OF_SALES` 312000 and credits `INVENTORY` 312000.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_CERTIFIER_NOT_CONFIGURED` (503), `SAL_CUSTOMER_NOT_ACTIVE` (422), `SAL_CREDIT_NOT_ALLOWED` (422), `SAL_CREDIT_LIMIT_EXCEEDED` (422), `SAL_EXEMPTION_EXPIRED` (422), `SAL_FINAL_CONSUMER_LIMIT` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `INV_INSUFFICIENT_STOCK` (422), `INV_MOVEMENT_BEFORE_LAST` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The test cases of the changes this increment makes to built use cases are written here, under the use case that causes them, so the changed use cases keep their built status while 7b-1 is designed (the precedent of UC-PAY-003):

- UC-CLI-001 and UC-CLI-002, the balances: TC-SAL-003-21 and TC-SAL-003-23, whose api tests live in `sales`, the module that implements `CustomerHolds`;
- UC-CLI-008 E5: TC-SAL-003-22;
- UC-PER-003 E7: TC-SAL-003-18, whose test lives in `sales`, the holder;
- UC-INV-003 and UC-INV-007: TC-SAL-003-07, TC-SAL-003-26 (the book's test in `reporting`) and TC-SAL-004-02;
- UC-JRN-003 and UC-JRN-004: TC-SAL-003-03 and TC-SAL-004-07.

The simulated certifier is told what to do per test: succeed (the default), reject, be unreachable, or time out after succeeding.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-003-01 | Issue a credit sale on screen | The seller of the first demo company; a seeded active customer with credit; a product with stock at the branch; an open period | "Nueva factura"; the customer, the branch, a product line and a service line, a discount; "Emitir factura", confirm | The notice "certificada"; the sale's page "Certificada" with the DTE's number, base, IVA and total | The preview showed the receivables, sales and IVA lines before posting; in `finally` the finance manager voids it | e2e |
| TC-SAL-003-02 | Issue a cash sale to the consumer final on screen | The accountant; the consumer final; a product with stock | "Nueva factura" with the default customer; a total below Q2,500.00; "Recibido en" Caja; then a second sale of Q2,500.00 | The first certified; the second refused with the limit's message, nothing issued | The notice of the limit shown on the page; "Crédito" disabled for the consumer final | e2e |
| TC-SAL-003-03 | A credit sale posts its two entries | A customer with credit (limit 5 000 000, 30 days), no own accounts; the system roles named; a product with stock 200 000 at a value of 520 000 | The sample request | `201`, `Location`, `ETag` | `VTA-<year>-000001` for a new company; `EMITIDA`/`CERTIFICADO` with `fel`; `dueDate` + 30; `stockDate` today. The sale entry `VE-<year>-…` `POSTED`, origin `SALES`, `document` `{ SALE, id, MAIN }`, `reference` the VTA number, dated the sale date: the debit 1100000 on `RECEIVABLES`' account, credits 526148 and 455995 on `SALES`', 117857 on `VAT_DEBIT`'s. The cost entry `{ SALE, id, COST }`: debit `COST_OF_SALES` 312000, credit `INVENTORY` 312000. Each line with the branch; `customer_balance` 1100000. UC-JRN-003 answers the entries' `document` `SALE`, and UC-JRN-004 refuses to void either with `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` (`documentType` `SALE`) | api |
| TC-SAL-003-04 | IVA split, discount sharing and rounding | A taxed customer; an exempt one (constancia valid) | Lines of amounts 100, 1 and 99 999 cents with a discount of 50; the same without discount; the same for the exempt customer | `201` each | Discounts shared 0, 0, 50 (round half up of each share, the remainder on the largest line); bases and IVA per the formula on each net; totals their sums; `vatRate` 1200; exempt: bases the nets, IVA 0, no IVA line, the concept's exempt suffix | api |
| TC-SAL-003-05 | Cash sales: Caja and a bank account | A bank account in GTQ with no movements; one in USD (as built: none can exist, `bank_account_currency_ck`; an unknown one instead); an inactive one | `CONTADO` with no `receivedIn`; with the GTQ account; with the USD account; with the inactive one | `201` twice; `400` with `REFERENCE_NOT_ALLOWED`, then `REFERENCE_INACTIVE` on `receivedIn.bankAccountId` | The first debits the `CASH` role's account, the second the bank account's ledger account, and its `has_movements` is now true (UC-TRE-004 then refuses a change of its ledger account, `TRE_BANK_ACCOUNT_HAS_MOVEMENTS`); neither changes `customer_balance`; `dueDate` the sale date; `balance` 0 | api |
| TC-SAL-003-06 | The customer's own accounts and the posting check (BR-CLI-012) | As the owner role: customers naming their own receivables account beside the role's, their own sales account, their IVA debit account the role's own; one naming as IVA debit an account beside the role's; one whose receivables account a bank account holds; one naming a receivables account while the role names none | A sale for each | `201` three times (the credits and the debit on the customer's accounts); `422 SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` with `field` and `account` three times | Nothing saved and no number taken by a refusal; the cost lines on the roles' accounts | api |
| TC-SAL-003-07 | Stock out, kardex and book (UC-INV-003) | A product with stock at the branch from an `APERTURA` dated last month; a sale dated yesterday with two lines of it and a service line | Issue it | `201` | Two `VENTA` movements dated today (not the sale date), of their quantities, valued at the average cost one after the other (BR-INV-001), `documentType` `SALE`, `documentNumber` the VTA number; the kardex (UC-INV-003) lists them with that kind and number; the lines' `cost` equal the movements' values; no movement for the service; the cost entry dated yesterday | api |
| TC-SAL-003-08 | Insufficient stock | A product with 5 000 at the branch | One line of 6 000; two lines of 3 000 each; at another branch with none | `422 INV_INSUFFICIENT_STOCK` with `product`, `branch`, `available` 5000 and `requested` 6000, three times (`available` 0 at the other branch) | Nothing saved: no sale, entry, movement or number | api |
| TC-SAL-003-09 | Credit checks | Customers: one cash (credit off); one with limit 1 000 000 and balance 900 000; the consumer final | `CREDITO` for the cash customer and for the consumer final; 100 000 and 100 001 for the second | `422 SAL_CREDIT_NOT_ALLOWED` twice; `201`; `422 SAL_CREDIT_LIMIT_EXCEEDED` with `limit` 1000000, `balance` 1000000, `total` 100001 | A pending sale counts: with the certifier unreachable, a sale of 100 000 stays `PENDIENTE` and the next of 1 is refused | api |
| TC-SAL-003-10 | Customer not active | Customers `PENDIENTE_VALIDACION`, `INACTIVO`, `BLOQUEADO`; a random id | A sale for each | `422 SAL_CUSTOMER_NOT_ACTIVE` with `customer` and `status` three times; `400` with `REFERENCE_NOT_FOUND` on `customerId` | Nothing saved | api |
| TC-SAL-003-11 | Exemption ended | An exempt customer whose validity is yesterday; one valid until the sale date | A sale dated today for each; a sale dated yesterday for the first | `422 SAL_EXEMPTION_EXPIRED` with `validUntil`; `201`; `201` (valid on its date) | | api |
| TC-SAL-003-12 | Consumer-final limit (BR-TAX-004) | The consumer final | Totals 249 999, 250 000 and 250 001 cents (after a discount, for the second) | `201`; `422 SAL_FINAL_CONSUMER_LIMIT` with `limit` 250000 and `total` twice | The same totals to a customer with a NIT: `201` | api |
| TC-SAL-003-13 | Invalid body and dates | The test clock at 2026-11-24; a product whose only tier is `{0, 0}` | No lines; 51 lines; a line without product or quantity; `quantity` 0; `unitPrice` 0; a line of that product without `unitPrice`; `discount` above the subtotal; `saleDate` tomorrow; `saleDate` 2025-12-31; `saleDate` the tolerance plus one day back; `receivedIn` on credit; `currency` `USD`; `"felStatus": "CERTIFICADO"`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there (`params.max` on `discount` the subtotal; `params.min` on `saleDate` the later of 2026-01-01 and today less the tolerance); every error in one answer; nothing saved | api |
| TC-SAL-003-14 | References | An inactive branch, product, cost centre; a random product id | A sale naming each | `400` with `REFERENCE_INACTIVE` on each field; `REFERENCE_NOT_FOUND` | Nothing saved | api |
| TC-SAL-003-15 | The posting is refused | A closed period; a month with no period; the `SALES` role without an account; `COST_OF_SALES` without one (with a product line); a service-only sale while `COST_OF_SALES` has none; a sales account that requires a project | A sale for each | `409 JRN_PERIOD_CLOSED`; `409 JRN_PERIOD_MISSING`; `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `SALES`, then `COST_OF_SALES`; `201` (a service needs no cost role); `422 JRN_LINE_DIMENSION_REQUIRED` with the line | No sale, entry, movement, number or certifier call by a refusal (the next sale takes the number the refused one would have) | api |
| TC-SAL-003-16 | Rejected: the system voids it (A2) | The simulated certifier set to reject with `"2.1.4"`; a credit sale with a product line | Issue it | `201` with `ANULADA`/`RECHAZADO`, `fel.rejectCode` `2.1.4` | Both entries `VOIDED` with `AJ` reversals dated the sale date; an `ANULACION_VENTA` per `VENTA`, dated today, of its quantity and value; the stock and its value as before; `customer_balance` back; `audit_event` `sale.reject` WARNING with the code, actor the issuer; no `sale.void` permission needed; the VTA number kept | api |
| TC-SAL-003-17 | Unreachable, then the worker certifies (A1) | The simulated certifier unreachable | Issue a sale; then set the certifier to succeed and run `SaleFelWorker` once | `201` with `PENDIENTE`; after the run `CERTIFICADO` | The outbox row `UNREACHABLE` with a next attempt, then done; `audit_event` `sale.certify` with actor type `system`; the worker reached the sale's tenant only through its own transaction; the list's `felStatus=PENDIENTE` empty after | api |
| TC-SAL-003-18 | A period with a pending sale cannot be closed (UC-PER-003 E7, BR-PER-005) | The certifier unreachable; a sale dated in October left `PENDIENTE` | Close October (UC-PER-003); certify it through the worker; close again | `409 PER_DOCUMENTS_PENDING` with `holder` `SALE` and `count` 1; then `200` | The period unchanged and no `period.close` event by the refusal; a sale rejected while pending was reversed in its own open period (TC-SAL-003-16 in October) | api |
| TC-SAL-003-19 | Timeout after success: resolved by `find` (A3) | The simulated certifier set to time out after succeeding | Issue a sale; run the worker | `201` with `PENDIENTE`; then `CERTIFICADO` with the DTE the certifier holds | The simulator counted one `certify` and one `find`; one DTE for the sale | api |
| TC-SAL-003-20 | Production fails closed (BR-INT-006) | A context with `bba.fel.certifier` unset; a second context with `simulated` under the `prod` profile | Issue a sale in the first; start the second | `503 SAL_CERTIFIER_NOT_CONFIGURED`, nothing saved, no number taken; the second refuses to start | The simulated certifier is never used in production | api |
| TC-SAL-003-21 | Customer balances on the list and the page (UC-CLI-001 A3, UC-CLI-002 A3) | Credit sales of Q 11,000.00 and Q 1,000.00 to customer C, one cash sale to C, one credit sale voided; a reader with `customer.read` and `sale.read`, and one with `customer.read` only | `GET /customers`; `GET /customers/{C}`; as the second reader | `200`; C's `receivablesBalance` 1200000, `receivablesTotal` the company's sum; then every `receivablesBalance` and `receivablesTotal` present and `null` | The figures equal `customer_balance`'s rows; another tenant's sales in no figure | api |
| TC-SAL-003-22 | A customer with a balance cannot be stopped (UC-CLI-008 E5) | A customer with one credit sale of 1 100 000 | The commercial manager deactivates it, then blocks it; the sale is voided; deactivates it again; then, for another customer, a credit sale and a deactivation at once | `409 CLI_HAS_BALANCE` with `params.balance` 1100000 twice; after the void `200` `INACTIVO`; at once: either the sale and then `409 CLI_HAS_BALANCE`, or the deactivation and then `422 SAL_CUSTOMER_NOT_ACTIVE` | No `audit_event` for the refusals; the answer comes through `partners.api.CustomerHolds`; no deadlock (the sale locks the customer before inserting the sale) | api |
| TC-SAL-003-23 | Customer balance and "Facturar" on screen (UC-CLI-001, UC-CLI-002) | Seeded demo customers and a credit sale the spec issues; the administrator | Open "Clientes"; open the customer; press "Facturar" | The tile "Cartera abierta" and the column "Saldo"; on the page "Saldo CxC", "Disponible" and its latest sales; the issue page with the customer chosen | "Facturar" not shown on an inactive customer or to the auditor | e2e |
| TC-SAL-003-24 | The database keeps the sale, its entries, its stock and its balance together | An issued credit sale with a product line, and one rejected | As the owner role, each of these is refused at commit or at once:<br>- a sale whose totals differ from its lines', a line breaking the IVA formula or with IVA on an exempt sale, a line discount above its amount;<br>- a sale whose entry does not exist, names another document, or is `VOIDED` while the sale is `EMITIDA`; a cost entry missing while a line has a cost; the entry voided alone by SQL; an entry inserted naming the sale;<br>- `PENDIENTE` → `ANULADO`; `CERTIFICADO` → `ANULADA` without `ANULADO`; any change of an `ANULADA` sale; a change of the total, the customer or a line; a delete;<br>- a `VENTA` of another quantity, date or value; a second one; an `ANULACION_VENTA` for a live sale or of another value;<br>- a `PENDIENTE` sale without an open `CERTIFY` row;<br>- an update of `customer_balance` by the application role | The database refuses each | The deferred checks (the sale's, the journal's, the stock's, the outbox's) and the guard name the failure; no update or delete grant on `sale_line` | api |
| TC-SAL-003-25 | Idempotent replay, audit, tenant isolation and no permission | A customer, a product and a bank account of tenant A; the auditor (`sale.read` only); the finance manager (no `sale.create`) | The same key and body twice; the same key with another body; no key. As a user of B naming A's customer, product and bank account. As each of the two. One sale's audit events | The stored `201` twice (the second `PENDIENTE` as committed, A5); `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key`; `400` with `REFERENCE_NOT_FOUND` on each field; `403 AUTH_FORBIDDEN` with `sale.create` twice | One sale, its entries, its movements and one `VTA` number; the simulator counted one `certify`; `sale.issue` INFO with the fields of the postconditions (no line array) and `sale.certify` with the DTE's data; nothing saved in either tenant by a refusal | api |
| TC-SAL-003-26 | The inventory book counts sales at their stock date (UC-INV-007) | A product with stock from an `APERTURA` last month; a sale dated yesterday, issued today; then voided | `GET /inventory-book` at yesterday and at today, before and after the void | `200` each | Before: at yesterday the old balance, at today the stock less the sale at its cost; after the void, at today the old balance again | api |
| TC-SAL-003-27 | The customer's counter matches its sales (C-005) | Three customers | Issue six credit sales across them (two at once on one customer), two cash sales, void two credit sales, let one be rejected | Each `201` or `200` | `customer_balance` of each equals the sum of its live credit sales after each step; `customer_balance_drift()` returns nothing; the two concurrent sales serialised on the customer's lock | api |
| TC-SAL-003-28 | A cash sale on a bank account needs `bank.read` (E17) | The seller (`sale.create`, no `bank.read`); a bank account in GTQ with no movements; the accountant of the test with `bank.read` | A cash sale "Caja" as the seller; the same with `receivedIn` the bank account as the seller; then as the accountant | `201`; `403 AUTH_FORBIDDEN` with `params.permission` `bank.read`; `201` | The refusal takes no `VTA` number and leaves the account's `has_movements` false | api |

### UC-SAL-004: Void a sale

**Goal:** A person other than the issuer annuls a certified sale while its DTE can still be cancelled. The DTE is cancelled at SAT and the sale is reversed, without erasing it.

**Description:** Voids a `CERTIFICADO` sale with a reason. It works in the order of BR-SAL-012 (ADR-0018) and never asks the certifier before the local checks pass:

1. In one transaction, the local checks: the sale's state and version; today within its cancellation window (BR-SAL-001); no collections applied (BR-SAL-009, from 7b-2); its period open (`Postings.checkVoid`, BR-JRN-005). Then the sale is marked `ANULACION_PENDIENTE` with the reason, with a `CANCEL` outbox row and the `audit_event` `sale.void_request`, and committed. From then on its period cannot be closed (BR-PER-005).
2. After that commit, `FelCertifier.cancel`.
3. On `CANCELLED`, in one transaction, the reversal:
   - both entries through `Postings.voidFor`, on the sale's date (BR-JRN-014);
   - the stock of its product lines given back at the value it took, dated the void's business date (BR-INV-013);
   - on credit, the customer's balance lowered;
   - the sale `ANULADA` / `ANULADO`, and the `audit_event` `sale.void` (CRITICAL, BR-AUD-002).

A refused cancellation returns the sale to `CERTIFICADO`. An unreachable certifier leaves it `ANULACION_PENDIENTE` for the worker, which completes the same steps. A sale still `PENDIENTE` is first resolved with `find` (A3). The sale stays listed as `ANULADA` with its number (BR-NUM-002). After the window the route is a credit note (7c).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular venta" on the sale's page, writes the reason and confirms |

**Preconditions:** Permissions `sale.read` and `sale.void`. A certifier configured. The sale `CERTIFICADO` within its window, with no collections, in an open period.

**Postconditions (Success):**

- The sale `ANULADA` / `ANULADO` with `void_reason`, `void_requested_*`, `fel_cancelled_at`, `voided_at` and `voided_by`; its `version` raised by each step.
- Both entries `VOIDED`, with reversals `AJ` (UC-JRN-004's postconditions).
- An `ANULACION_VENTA` movement per `VENTA`.
- On credit, `customer_balance` lowered by the total.
- `audit_event` `sale.void_request` (WARNING, with the number and the reason) and `sale.void` (CRITICAL, with the number, the reason, the reversals' numbers and the DTE's cancellation), and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-SAL-001, BR-SAL-009, BR-SAL-010, BR-SAL-012, BR-INT-006, BR-INV-009, BR-INV-013, BR-JRN-005, BR-JRN-014, BR-PER-005, BR-AUD-002, BR-APR-005

**Prototype:** `anularVenta` L1018 with `pedirAnular` L1772, unreachable from the live screen. Deliberate differences: the parity table "Anular venta".

**Lock order:** the first transaction: the sale `FOR NO KEY UPDATE`, then `Postings.checkVoid` (the period shared). The reversal: the sale, the customer (credit), `Postings.voidFor`, then `StockEntries.saleReturn` ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular venta". The dialog names the sale, its DTE and its entries, and says: the DTE is cancelled at SAT through the certifier, which cannot be undone; the entries are reversed and the stock returns; the sale stays visible as annulled; the deadline (`voidableUntil`). It asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/sales/{id}/void` with `{ "reason": "…" }`, `If-Match: "<version>"` and an `Idempotency-Key` |
| 3 | System | Checks a certifier is configured (E13); validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction, locks the sale `FOR NO KEY UPDATE` where the id matches and checks, in this order:<br>- it is `EMITIDA` / `CERTIFICADO` (E3, E4);<br>- the version (E9);<br>- today in Guatemala is on or before `SalesParameters.dteCancellationDeadline(saleDate)` (E5);<br>- no collection applies to it (E6, from 7b-2);<br>- `Postings.checkVoid(SALE, id)` finds its period open, holding the period shared (E7).<br>Then sets `ANULACION_PENDIENTE` with the reason, who and when, raising the version; inserts the `CANCEL` outbox row and the `audit_event` `sale.void_request`; stores the answer for the key. Commits |
| 5 | System | After the commit, claims the outbox row and calls `FelCertifier.cancel(sale, reason)` |
| 6 | System | The certifier answers `CANCELLED`. In one transaction:<br>- locks the sale (still `ANULACION_PENDIENTE`) and, on credit, the customer;<br>- reverses the entries through `Postings.voidFor(SALE, id, reason)`: the period shared and open, the next `AJ` numbers, each reversal on its entry's date (UC-JRN-004 step 5);<br>- gives the stock back through `StockEntries.saleReturn`: an `ANULACION_VENTA` per `VENTA`, in the reverse order of the exits, dated today's business date, each of its `VENTA`'s quantity and value;<br>- sets `ANULADA` / `ANULADO` with `fel_cancelled_at`, who and when, raising the version (on credit the balance trigger lowers `customer_balance`);<br>- marks the outbox row done and inserts the `audit_event` `sale.void` |
| 7 | System | Answers `200` with the sale and the new `ETag` |
| 8 | Web | Shows "Se anuló la factura {VTA} y se canceló su DTE." and the page in its new state |

#### Error Flows

Every refusal of steps 3 and 4 changes nothing and calls no certifier.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.void` |
| 2 | Web | A user without it sees no "Anular venta" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Not voidable in its state** (at Step 4) `SAL_STATUS_INVALID` (BR-SAL-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sale is `ANULADA` (rejected or voided), or `ANULACION_PENDIENTE` (a void already asked), also when two voids run at once and the other got there first. Answers `409` with `params.status` and `params.felStatus` |
| 2 | Web | Reloads the sale |

**E4: Certification still pending** (at Step 4) `SAL_FEL_PENDING` (BR-SAL-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sale is `PENDIENTE` and A3 could not resolve it (the certifier holds no DTE for it yet, or did not answer). Answers `409`; nothing changes. The worker keeps certifying it; once it is `CERTIFICADO` it can be voided, and a rejection voids it by itself (BR-SAL-013) |
| 2 | Web | Says the invoice is still waiting for the certifier and can be voided once certified |

**E5: Cancellation window over** (at Step 4) `SAL_VOID_WINDOW_CLOSED` (BR-SAL-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Today is after the sale's cancellation deadline. Answers `422` with `params.until` (ISO date) |
| 2 | Web | Says the DTE can no longer be cancelled and a credit note is the route (7c); "Anular venta" is not offered after `voidableUntil` |

**E6: Collections applied** (at Step 4) [api] `SAL_HAS_COLLECTIONS` (BR-SAL-009), designed with 7b-1, reachable from 7b-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A posted collection applies to the sale (its balance is below its total). Answers `409` with `params.balance` and `params.total`. In 7b-1 no collection exists, so it is never raised |
| 2 | Web | Says the collections must be voided first |

**E7: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the sale's date is closed (`Postings.checkVoid`). Answers `409` with `year` and `month`; nothing changes, the certifier is not asked |
| 2 | Web | Says the period is closed |

**E8: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason` answers `REQUIRED`; one over 500 `TOO_LONG`; any other field `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E9: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the sale is still `CERTIFICADO`. Answers `412` with `params.current` (the worker's certification raised it, for one) |
| 2 | Web | Reloads the sale |

**E10: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E11: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-003 E15. A replay answers the stored `200` of step 4 (`ANULACION_PENDIENTE`) and never calls `cancel` again: the outbox row carries it |

**E12: The certifier refuses the cancellation** (at Step 5) `SAL_FEL_CANCEL_REFUSED` (BR-SAL-001, BR-SAL-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The certifier answers `REFUSED` (SAT's window over, or a DTE already in a filing). In one transaction: the sale back to `CERTIFICADO` with `fel_cancel_refusal_code`, the request fields cleared, the outbox row done, and the `audit_event` `sale.void_refused` (WARNING, with the code). Answers `422` with `params.felCode`; nothing is reversed |
| 2 | Web | Says the certifier refused the cancellation, with its code; a credit note is the route (7c) |

**E13: No certifier** (at Step 3) `SAL_CERTIFIER_NOT_CONFIGURED` (BR-INT-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-003 E4: `503`, nothing changes |

**E14: Waited too long for a lock** (at Steps 4 and 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of the sale, the customer or a product, holds it past the lock timeout. At step 4: `503` with `Retry-After`, nothing changes. At step 6: the sale stays `ANULACION_PENDIENTE` with the DTE cancelled, and the worker completes the reversal (A2) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: The certifier is unreachable or times out** (at Step 5) (BR-SAL-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sale stays `ANULACION_PENDIENTE`, with the outbox row's `last_error`. Answers `200` with the sale `ANULACION_PENDIENTE` |
| 2 | Web | "La anulación quedó pendiente del certificador; se completará automáticamente." |
| 3 | System | `SaleFelWorker` claims the row; after a `TIMEOUT` it asks `find` first. `CANCELLED` runs step 6; `VALID` calls `cancel`; a `REFUSED` answer runs E12, with actor type `system` |

**A3: A pending sale is resolved first** (at Step 4) (BR-SAL-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sale is `PENDIENTE`. Before its transaction the request claims the sale's `CERTIFY` row and asks `find`. `VALID` records `CERTIFICADO` with the data found (`sale.certify`), and the void goes on from step 4 with the version just raised: the web's `If-Match` is accepted when it was the pending sale's. `NONE` or no answer releases the claim, and the void answers E4 |

**A4: A cash sale, or one without products** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A cash sale locks no customer and changes no balance; a sale without products moves no stock and has one entry to reverse |

#### API Endpoint

`POST /api/v1/sales/{id}/void`: synchronous; the cancellation is attempted after the first commit within the request, A2 covers the rest. **`If-Match` required.** **`Idempotency-Key` required** (an action with an external, irreversible effect, `API_CONVENTIONS.md`, section 8). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "Se facturó al cliente equivocado; se emite de nuevo." }
```

**Sample Response** `200`, `ETag: "4"`: the sale with `"status": "ANULADA"`, `"felStatus": "ANULADO"`, `balance` 0, `voidReason`, `voidRequestedBy`, `voidedAt`, `voidedBy`, `fel.cancelledAt`, both entries `VOIDED`, and `reversal` `{ "number": "AJ-2026-000011" }` and `costReversal` `{ "number": "AJ-2026-000012" }`.

**Error codes:** `SAL_STATUS_INVALID` (409), `SAL_FEL_PENDING` (409), `SAL_VOID_WINDOW_CLOSED` (422), `SAL_HAS_COLLECTIONS` (409, from 7b-2), `SAL_FEL_CANCEL_REFUSED` (422), `SAL_CERTIFIER_NOT_CONFIGURED` (503), `JRN_PERIOD_CLOSED` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

`INV_MOVEMENT_BEFORE_LAST` comes only from the reversal of step 6, when a product's last movement is dated after today: the sale then stays `ANULACION_PENDIENTE` for the worker and an ops alert. `saleReturn` is an inflow, so no stock check refuses it.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-004-01 | Void on screen | A credit sale the spec issues as the seller, certified; the finance manager | "Anular venta", a reason, confirm | The notice; the page reads "Anulada" with the reason and the reversals' numbers | The customer's balance is back; the product's stock is back; the seller sees no "Anular venta" | e2e |
| TC-SAL-004-02 | Void reverses everything (UC-INV-003) | A certified credit sale with two product lines of one product and a service line | Void it | `200` | Both entries `VOIDED` with `AJ` reversals dated the sale date mirroring them; two `ANULACION_VENTA` dated today, the last exit returned first, each of its `VENTA`'s quantity and value, shown in the kardex with the VTA number; the stock and value at the branch as before the sale; `customer_balance` down by the total; `ANULADA`/`ANULADO` with `fel.cancelledAt`; the simulator counted one `cancel` | api |
| TC-SAL-004-03 | The local checks come before the certifier | Sales: one rejected; one with a void already asked (the certifier unreachable); one dated in a closed period (closed after it was certified); one past its window (the test clock moved to two months later) | Void each | `409 SAL_STATUS_INVALID` with `status` and `felStatus` twice; `409 JRN_PERIOD_CLOSED`; `422 SAL_VOID_WINDOW_CLOSED` with `until` | The simulator counted no `cancel` for any; nothing changed; no `AJ` number taken | api |
| TC-SAL-004-04 | The certifier refuses (E12) | The simulated certifier set to refuse the cancellation with `"5.3"` | Void a certified sale | `422 SAL_FEL_CANCEL_REFUSED` with `felCode` `5.3` | The sale back to `CERTIFICADO` with `fel.cancelRefusalCode`; the entries `POSTED`; no stock movement; `audit_event` `sale.void_request` and `sale.void_refused` WARNING | api |
| TC-SAL-004-05 | Unreachable, then the worker completes it (A2) | The certifier unreachable at the void | Void a certified sale; set it to succeed; run the worker | `200` with `ANULACION_PENDIENTE`; after the run `ANULADA`/`ANULADO` | During the pending state, UC-PER-003 on the sale's period answers `409 PER_DOCUMENTS_PENDING`; the reversal on the sale's date in its open period; `sale.void` CRITICAL with actor type `system`; a second void during the pending state `409 SAL_STATUS_INVALID` | api |
| TC-SAL-004-06 | A pending sale: resolved by `find`, or refused (A3, E4) | Sale P1 `PENDIENTE` after a timeout-after-success; sale P2 `PENDIENTE` after an unreachable certifier, the certifier still holding nothing | Void P1 with the version read while pending; void P2 | `200` (P1 certified by `find`, then voided); `409 SAL_FEL_PENDING` for P2 | P1's `sale.certify` and `sale.void` events; P2 unchanged and still `PENDIENTE` with its outbox row | api |
| TC-SAL-004-07 | Body, versions, key, audit | A certified sale at version 2 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "1"`; no `If-Match`; no key; the same key and body twice | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428`; `400` naming `Idempotency-Key`; the stored answer replayed | One `cancel` and one set of reversals only; `sale.void_request` WARNING and `sale.void` CRITICAL with the number, the reason and the reversals' numbers; the ledger's `journal_entry.void` and `journal_entry.post`; UC-JRN-004 never voids the entries by itself | api |
| TC-SAL-004-08 | Tenant isolation and no permission | A sale of tenant A | `POST` as a user of B with `sale.void`; as the seller (`sale.create` only); as the accountant | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `sale.void` twice | Nothing changes | api |
| TC-SAL-004-09 | Two voids at once; a void and a stock movement at once | A certified sale; another with a product line, and a transfer of that product authorised at the same moment | Two voids of the first together; the void of the second and the transfer's authorisation together | One `200` (or `ANULACION_PENDIENTE`) and one `409 SAL_STATUS_INVALID` or `412`; the second pair both succeed in some order | One `cancel` only; no deadlock; the stock after both equals the stock before the sale less the transfer | api |

### UC-SAL-005: Sales book of a month

**Goal:** The accountant reads, prints or downloads the month's sales book: every DTE the company issued in the month with its base and IVA, and the month's summary.

**Description:** For one month, lists the sales that obtained a DTE (BR-INT-001): `CERTIFICADO`, `ANULACION_PENDIENTE` (still a valid DTE) and `ANULADO`. They come in chronological order: the sale date ascending, then the DTE's series and number, then `id`. Each row shows the receiver's NIT and name as issued, the DTE's type, series and number, and the internal number. Its columns are the taxed bases of goods and of services, the exempt amount, exports, the IVA and the total. A cancelled DTE stays as a row marked "Anulada" with zero amounts and is not summed. A sale `PENDIENTE` or `RECHAZADO` has no DTE and is left out (BR-SAL-011). A summary closes the month: the count of valid and cancelled documents and the total of each column (BR-REP-002). It is served by `reporting`, which reads the sales table directly, like the inventory book (UC-INV-007; `backend/CLAUDE.md`, "Modules"). `UseCase-FIN.md`, "Common to every report", applies: CSV, print, the common errors.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens Ventas, Libro de ventas, or changes the month |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-002, BR-INT-001, BR-SAL-011, BR-APR-005

**Prototype:** `salesBook` L5289 (mapped at L5372, wrapper L6091-6092), `salesBookRender` L5294 (rows L5298, columns L5301, footer L5303). Deliberate differences: the parity table "Libro de Ventas".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de ventas"; the current month is chosen |
| 2 | Web | Sends `GET /api/v1/reports/sales-book?year=2026&month=11` |
| 3 | System | Validates the parameters. Reads, in one read-only transaction (one snapshot), the tenant's sales of the month with a DTE through `sale_book_idx`, one page plus one row, and the month's summary aggregated in SQL over all of them |
| 4 | System | Answers `200` with the rows and `summary` |
| 5 | Web | Shows the heading "REGISTRO DE VENTAS", "OPERACIÓN DEL MES · {01/MM/AAAA} AL {fin}", then the table: Fecha, Tipo Doc., Serie, Número, Interno (VTA, a link to the sale for `sale.read`), NIT, Cliente, Bienes, Servicios, Exentas, Exportación, IVA, Total. A cancelled row reads "Anulada" with dashes. The footer reads "TOTALES · {n} VIGENTES · {m} ANULADAS" with the column totals. "Imprimir" and "Descargar CSV" |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md`:

**E1: Invalid month** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `year` or `month` missing or not an integer, `month` outside 1 to 12, a month before January 2026 or after the current one, or an unknown parameter. Answers `400` with `params.param`. A `size` above 200 answers `400 PAGE_SIZE_INVALID` |

**E2: CSV too large** (at Step 3) [api] `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, the month holds more rows than one download allows. Answers `422` with `params.max`, as UC-FIN-002 |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV" sends the same request with `Accept: text/csv` |
| 2 | System | Answers the whole month as `libro-de-ventas-<año>-<mes>.csv` in the common format, with the summary as its last rows, and writes `report.export` |

**A2: An empty month** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Sin ventas en el período." with the summary at 0 |

#### API Endpoint

`GET /api/v1/reports/sales-book`: synchronous, read-only.

- **Parameters:** `year`, `month` (both required). **Offset pagination** (`page`, `size`; default 50, at most 200). No sort parameter: the order is the book's (date, then the DTE's series and number, then `id`), served by `sale_book_idx`.
- **Row:** `{ saleId, saleDate, dteType: "FACT", dteSeries, dteNumber, number, receiverNit, receiverName, cancelled, goodsBase, servicesBase, exempt, exports, vat, total }`. `exempt` is the total of an exempt sale, whose bases are then 0; `exports` is always 0 in 7b-1; on a cancelled row every amount is 0.
- **`summary`:** `{ validCount, cancelledCount, goodsBase, servicesBase, exempt, exports, vat, total }` over the whole month, in every page.
- **Counts:** `summary` counts the month's documents with an aggregate (justified: one month of one company, bounded, read when a person opens the book; `db/CLAUDE.md`, "Counters", rule 5); the rows are `hasNext`.

**Sample Response** `200`, shortened to one row

```json
{ "items": [ { "saleId": "…", "saleDate": "2026-11-24", "dteType": "FACT", "dteSeries": "SIM1A2B", "dteNumber": "1234567890", "number": "VTA-2026-000001",
               "receiverNit": "56781234", "receiverName": "Corporación Hotelera del Lago, S.A.", "cancelled": false,
               "goodsBase": 526148, "servicesBase": 455995, "exempt": 0, "exports": 0, "vat": 117857, "total": 1100000 } ],
  "summary": { "validCount": 1, "cancelledCount": 0, "goodsBase": 526148, "servicesBase": 455995, "exempt": 0, "exports": 0, "vat": 117857, "total": 1100000 },
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422).

#### Test Cases

The api tests live in `reporting`, which serves the book.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-005-01 | Book on screen | Sales the spec issues and certifies this month, one of them voided | Open "Libro de ventas"; print | The rows with their DTE numbers, the voided one "Anulada"; the footer's counts and totals | The print layout shows the heading and the period; a row's internal number opens the sale | e2e |
| TC-SAL-005-02 | Which sales and their columns | This month: a certified taxed sale with goods and services; a certified exempt sale; a pending one (the certifier unreachable); a rejected one; a voided one; one with a void pending; last month's certified sale | `GET /reports/sales-book` for this month | `200` | Four rows: the taxed sale with `goodsBase` and `servicesBase` from its lines and its IVA; the exempt one with `exempt` = its total, bases 0; the voided one `cancelled` with amounts 0; the void-pending one as valid. Not the pending or the rejected one, nor last month's. Order by date then DTE number; `summary` the sums of the valid rows, `validCount` 3 (the void-pending counted), `cancelledCount` 1 | api |
| TC-SAL-005-03 | Paging, CSV and parameters | 120 certified sales this month | `size=50` pages 1 to 3; `Accept: text/csv`; no `month`; `month=13`; `year=2025&month=12`; next month; `sort=total` | Pages of 50, 50 and 20 with the same `summary` each; the CSV with 120 rows and the summary, `report.export` written; `400 QUERY_PARAM_INVALID` five times | The CSV's amounts as decimal text, a receiver's name starting with `=` prefixed (the common CSV rule) | api |
| TC-SAL-005-04 | Tenant isolation and no permission | Certified sales in tenants A and B; the seller (no `report.read`) | `GET` as a reader of B; as the seller | Only B's rows and summary; `403 AUTH_FORBIDDEN` with `report.read` | | api |

---

## Implementation Status

Designed 2026-11-24 (roadmap increment 7b-1; the list and choices approved by the user that day; ADR-0018 accepted the same day). **Backend implemented 2026-11-25** (not committed until the user's review), with the user's decisions of that day: the grants of `VENTAS_AUX` (`product.read`, `stock.read`), cash sales to the cash account only without `bank.read` (E17, TC-SAL-003-28), ADR-0018 amendment 1, BR-INV-012 widened (a voided sale no longer blocks a purchase's void, TC-PAY-004-12), the book's path `/api/v1/reports/sales-book`. Built:

- in `sales`: the package `sal` (`SaleController`, `SaleService`, `SaleReads`, `SaleMoney`, the FEL settlement `SaleFel` and `SaleFelRecorder`, the outbox `SaleFelOutbox`, `SaleFelWorker` with its schedule `bba.fel.worker.*`, `SalCodes`, the implementations of `ledger.api.PeriodHolds` and `partners.api.CustomerHolds`), `sales.api.FelCertifier` and `sales.api.FelOutboxJob` (the worker's run for one company and its purge, published for `integrations`), and the migration `V20261125100300__sal_sale`;
- in `integrations`: the simulated certifier (`integrations.fel.SimulatedFelCertifier`, with `bba.fel.certifier: simulated` under the `dev` or `test` profile only; it refuses to exist under `prod`), and its controls `integrations.api.SimulatedCertifier` for the tests above it;
- in `ledger`: `V20261125100000__jrn_sales_types`, `PostingOrigin.SALES`, `DocumentType.SALE`, `PostingPurpose.COST` (stored now: the purpose was always `MAIN`), `Postings.checkVoid`, `PeriodHolds` and the close's question (UC-PER-003 E7);
- in `inventory`: `V20261125100100__inv_void_undone_any_document` (BR-INV-012 widened), `V20261125100200__inv_sale_kinds`, `StockEntries.saleOut` and `saleReturn`, `Products.tierPrices`;
- in `partners`: `Customers`, `CustomerAccounts`, `CustomerHolds.balances` and `total`, `receivablesBalance` and `receivablesTotal` on the customer answers;
- in `tax`: `SalesParameters`; in `numbering`: the type `VE`; in `reporting`: the sales book (`SalesBook.kt`);
- the seeds' grants (`db/seeds/020_demo_profiles.sql`).

As built, beside the design:

- **The api tests of UC-SAL-001..004 live in `integrations`** (`integrations.sal`), not in `sales`: an issue needs a certifier (BR-INT-006), the simulated one is in `integrations`, and a module's tests cannot reach a module above it (`ModuleDependencyTest`). TC-SAL-003-18, TC-SAL-003-21 and TC-SAL-003-22, which the design placed in `sales`, are there too. The `sales` module's own test is the refusal with no certifier (TC-SAL-003-20, its first half; the second half, the refusal to start under `prod`, is in `integrations`). The book's tests and TC-SAL-003-26 are in `reporting`, as designed.
- **The outbox:** the issue's and the void's row is inserted already claimed by the request (`attempts` 1, `claimed_until` the claim's 60 s), so the worker never races the request's own attempt; `last_error` gains `RECORD_FAILED`; every attempt after an unknown outcome (`TIMEOUT`, `CERTIFIER_ERROR`, `RECORD_FAILED`, or a claim that expired) asks `find` first (ADR-0018, amendment 1).
- **A void completed by the worker** records its reversals for the person who asked the void (`void_requested_by`), who is also `voided_by`; a rejection settled by the worker records them for the issuer, `voided_by` `null`, as designed.
- **`voidableUntil`** is in every answer, `null` in the list's items; `lines` only on a single sale.
- **TC-SAL-003-05:** a bank account in another currency cannot exist (`bank_account_currency_ck` is `GTQ` only), so the `REFERENCE_NOT_ALLOWED` of E3 for a currency is coded and not testable; the test covers an unknown and an inactive account instead.

**Web implemented 2026-11-25** (not committed until the user's review):

- The area `sales` (`web/projects/areas/sales/`, menu group "Ventas", entry "Facturas de venta" with `sale.read`): the list `/ventas` (UC-SAL-001; the FEL state chips, the record, the condition, the customer, the branch, the dates and the search, all in the URL), the sale's page `/ventas/{id}` (UC-SAL-002, with "Anular venta", UC-SAL-004: a confirmation with the reason, `If-Match` and one `Idempotency-Key` per confirmation; the notice follows the answer's FEL state) and the issue page `/ventas/nueva` (UC-SAL-003, `?cliente=` from a customer's "Facturar"; the notice follows the answer's FEL state: certified, pending or rejected). The money rules the page shows before sending (the line amount, the discount's sharing, the IVA split, the tier price, the body and the sale entry's preview) are in `sale-rules.ts`, with its spec on the use case's figures.
- The sales book (UC-SAL-005) in the area `reporting` (`web/projects/areas/reporting/src/sales-book/`), `/reportes/libro-de-ventas`, menu entry "Libro de ventas" under "Reportes" with `report.read`, with the other books' CSV and print.
- The customer screens (area `partners`): UC-CLI-001 A3 and UC-CLI-002 A3 (below and `UseCase-CLI.md`).
- The FEL states have their rows in the design system's tone table; the icons `sell` and `library_books` were added to the subset.
- e2e: `web/e2e/sales.invoices.spec.ts` (TC-SAL-001-01, TC-SAL-002-01, TC-SAL-003-01, TC-SAL-003-02, TC-SAL-004-01), `web/e2e/partners.customers.spec.ts` (TC-SAL-003-23) and `web/e2e/reporting.sales-book.spec.ts` (TC-SAL-005-01). The e2e stack's simulated certifier certifies by default and has no HTTP control, so the pending, rejected and void-pending states are covered by the api tests only (TC-SAL-003-16, -17, -19, TC-SAL-004-04..06); the screens show them, checked by hand with intercepted answers.

Departures of the web, for the user:

- **The sales book's route and menu:** `/reportes/libro-de-ventas` under "Reportes", with the other books and served by `reporting`, instead of `/ventas/libro-de-ventas` under "Ventas" (Module Overview, UC-SAL-005 trigger). Open question for the user: keep it with the books, or move it to the sales area as the inventory book sits in `inventory`.
- **Dimensions the accounts require:** the demo's sales and cost-of-sales accounts require a cost centre and a business line (BR-JRN-013), and the server fills none in (BR-DIM-002). For who may read the chart (`account.read`), the page marks those pickers "Obligatorio" and refuses to send without them; it proposes only the customer's defaults, never the account's. Open question: whether the issue page should also propose the sales account's default dimensions, as the entry screen does (BR-DIM-002).
- **The preview** shows the sale entry only; the cost entry's value is the average cost the stock exit takes at posting, so a note says it is posted too.
- **The sale date** is limited on the page to 2026-01-01 to today; the certifier's tolerance (a Draft parameter, BR-SAL-008) is the server's, and its `OUT_OF_RANGE` is shown under the date with the date it names.
- **The list** adds a "Registro" filter (issued or annulled) beside the FEL chips; the DTE and the due date show from 1600 px, the DTE under the receiver below that.

| UC | Status |
|---|---|
| UC-SAL-001 | Implemented (backend and web, 2026-11-25, 7b-1) |
| UC-SAL-002 | Implemented (backend and web, 2026-11-25, 7b-1) |
| UC-SAL-003 | Implemented (backend and web, 2026-11-25, 7b-1); the user's default branch waits for UC-POS (BR-SAL-016) |
| UC-SAL-004 | Implemented (backend and web, 2026-11-25, 7b-1) |
| UC-SAL-005 | Implemented (backend and web, 2026-11-25, 7b-1); the screen at `/reportes/libro-de-ventas` (departure above) |

Increment 7b-1 also changes built use cases, each marked "7b-1" in its text, whose test cases live here (UC-SAL-003, "Test Cases"), backend built with it:

- UC-CLI-001 and UC-CLI-002: the receivables balance (`receivablesBalance`, `receivablesTotal`); the screens' "Cartera abierta", "Saldo", "Disponible", the customer's latest sales and "Facturar", built with the web of 7b-1 (TC-SAL-003-23).
- UC-CLI-008: E5 live.
- UC-PER-003: E7, the close refused while a sale of the period waits for the certifier.
- UC-INV-003 and UC-INV-007: the kinds `VENTA` and `ANULACION_VENTA`.
- UC-JRN-001 and UC-JRN-003: the origin `SALES`, the type `VE`, the document `SALE` with its two purposes and its link.
- UC-PAY-004: BR-INV-012 widened (TC-PAY-004-12, in `integrations`).
- UC-SUP (the note on the two locks, no behaviour change).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-SAL-001..005 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-SAL-001..005 |
| `CSRF_TOKEN_INVALID` | 403 | UC-SAL-003, UC-SAL-004 |
| `FIN_EXPORT_TOO_LARGE` | 422 | UC-SAL-005 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-SAL-003, UC-SAL-004 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-SAL-003, UC-SAL-004 |
| `INV_INSUFFICIENT_STOCK` | 422 | UC-SAL-003 |
| `INV_MOVEMENT_BEFORE_LAST` | 409 | UC-SAL-003, UC-SAL-004 |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-SAL-003 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-SAL-003 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-SAL-003 |
| `JRN_PERIOD_CLOSED` | 409 | UC-SAL-003, UC-SAL-004 |
| `JRN_PERIOD_MISSING` | 409 | UC-SAL-003 |
| `PAGE_SIZE_INVALID` | 400 | UC-SAL-001, UC-SAL-005 |
| `QUERY_PARAM_INVALID` | 400 | UC-SAL-001, UC-SAL-005 |
| `RESOURCE_NOT_FOUND` | 404 | UC-SAL-002, UC-SAL-004 |
| `SAL_CERTIFIER_NOT_CONFIGURED` | 503 | UC-SAL-003, UC-SAL-004 |
| `SAL_CREDIT_LIMIT_EXCEEDED` | 422 | UC-SAL-003 |
| `SAL_CREDIT_NOT_ALLOWED` | 422 | UC-SAL-003 |
| `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` | 422 | UC-SAL-003 |
| `SAL_CUSTOMER_NOT_ACTIVE` | 422 | UC-SAL-003 |
| `SAL_EXEMPTION_EXPIRED` | 422 | UC-SAL-003 |
| `SAL_FEL_CANCEL_REFUSED` | 422 | UC-SAL-004 |
| `SAL_FEL_PENDING` | 409 | UC-SAL-004 |
| `SAL_FINAL_CONSUMER_LIMIT` | 422 | UC-SAL-003 |
| `SAL_HAS_COLLECTIONS` | 409 | UC-SAL-004 (from 7b-2) |
| `SAL_STATUS_INVALID` | 409 | UC-SAL-004 |
| `SAL_SYSTEM_ACCOUNT_MISSING` | 422 | UC-SAL-003 |
| `SAL_VOID_WINDOW_CLOSED` | 422 | UC-SAL-004 |
| `SERVICE_UNAVAILABLE` | 503 | UC-SAL-003, UC-SAL-004 |
| `SORT_FIELD_INVALID` | 400 | UC-SAL-001 |
| `VALIDATION_FAILED` | 400 | UC-SAL-003, UC-SAL-004 |
| `VERSION_CONFLICT` | 412 | UC-SAL-004 |
| `VERSION_REQUIRED` | 428 | UC-SAL-004 |

`PER_DOCUMENTS_PENDING` (409) is raised by UC-PER-003 (E7, 7b-1), asked of this module.

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added: a bank account in another currency is `REFERENCE_NOT_ALLOWED` on `receivedIn.bankAccountId`, a discount above the subtotal `OUT_OF_RANGE` with `params.max`, a sale date beyond the certifier's tolerance `OUT_OF_RANGE` with `params.min`.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `sale.read` | UC-SAL-001, UC-SAL-002; the receivables balances on the customer screens (UC-CLI-001, UC-CLI-002, 7b-1) | `ADMIN`, `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `sale.create` | UC-SAL-003 | `ADMIN`, `VENTAS_AUX`, `CONTADOR` |
| `sale.void` | UC-SAL-004 (new with 7b-1) | `ADMIN`, `FIN_GER` |
| `report.read` | UC-SAL-005 | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |

`sale.review` and `sale.approve` are not used: a sale needs no approval (`PERMISSIONS.md`).

Audit actions written by this module, entity type `sale`:

- `sale.issue`, `sale.certify` (INFO);
- `sale.reject` (WARNING), `sale.void_request` (WARNING), `sale.void_refused` (WARNING);
- `sale.void` (CRITICAL, BR-AUD-002).

The lines are summarised (the totals and the number of lines), never copied whole. The worker writes with actor type `system`. The ledger writes `journal_entry.post` and `journal_entry.void` for the entries (UC-JRN).
