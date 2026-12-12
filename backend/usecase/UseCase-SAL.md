# UseCase-SAL

## Module Overview

The company's sale invoices. A sales assistant or the accountant issues an invoice (a FEL DTE of type FACT) to an approved customer or to the company's consumer final, on credit or for cash, and it is in the books, in the stock and, when on credit, in the customer's receivables at once. In the same transaction it posts its sale entry and its cost entry through `ledger.api.Postings` (ADR-0016), takes the stock of its product lines out through `inventory.api.StockEntries`, and raises the customer's balance when on credit. It then becomes a legal document only once a certifier authorises it (BR-INT-001). ADR-0018 sets that flow: the sale commits as pending certification (`PENDIENTE`) with an outbox row, the same request asks the certifier after the commit, and a worker retries what remains. A rejected sale is voided by the system at once (BR-SAL-013). A finance manager voids a certified sale within the DTE's cancellation window: the local checks run first, the DTE is cancelled through the certifier, and the entries and stock are reversed after it (BR-SAL-012). The sales book lists the month's certified documents (UC-SAL-005). Backend module `sales` (a new code module; its edges are in `backend/CLAUDE.md`, "Modules"), package `com.bbacore.sales.sal`. Web area `sales` ("Ventas"), routes `/ventas` ("Facturas de venta"), `/ventas/nueva` and `/ventas/{id}`; the sales book is `/reportes/libro-de-ventas` ("Libro de ventas") in the area `reporting`, under "Reportes" beside the other books, as the prototype's Reportería (L6378).

Written 2026-11-24 (roadmap increment 7b-1). The user approved the split and the list on 2026-11-24 and decided then: a cash sale debits the chosen bank account or the `CASH` role's account at issue, and only credit sales are receivables; there is no approval to issue; `sale.create` goes to `VENTAS_AUX`, `CONTADOR` and `ADMIN`; the new `sale.void` to `FIN_GER` and `ADMIN`; `sale.read` gains `CONTADOR`, `TESORERIA`, `FIN_GER` and `AUDITOR`. ADR-0018 (FEL certification) was accepted the same day, with the rejection handled by the system. Conflict #7 was answered the same day too, c-02 (a): the due date is the sale date plus the customer's credit days (BR-SAL-004 wins; BR-CLI-006 Superseded).

**Prices include IVA**, as the DTE shows them. A line's amount, less its share of the header discount, is split into base and IVA per line at the rate of the sale date (BR-SAL-005, BR-SAL-006, BR-TAX-001; the per-line split rests on the pending answer a-04, as for purchases). An exempt customer's sales carry no IVA (BR-SAL-007). Quetzales only (`GTQ`): the prototype's document currency and exchange rate (L7216-7221) wait for increment 10.

**Only credit sales are receivables.** A cash sale debits the cash or bank account at issue and leaves no balance. Its collection is the sale itself. **7d** (built 2026-11-26, `UseCase-POS.md`): a cash sale received in Caja or by card (TARJETA, to the `CARD_RECEIVABLES` role's account) needs its issuer's open cash session at the sale's branch and is counted in it (BR-POS-003, BR-POS-004), and so does a cash receipt; the counter "Punto de venta" is a fast screen over UC-SAL-003 (A11).

**Receivables and receipts (increment 7b-2, designed and built 2026-11-25).** The receivables are aged by customer at a date from each sale's due date (UC-SAL-006, BR-SAL-021). A treasurer or the accountant records a receipt (cobro) of what a customer paid: in cash, or by transfer, deposit or cheque into one of the company's bank accounts, applied to the customer's certified credit sales the person picks, each in full or in part, never above a balance and never leaving anything unapplied (UC-SAL-009, BR-SAL-017, BR-SAL-018). It needs no approval: money comes in. In the same transaction it posts its entry `IN` through `ledger.api.Postings` (BR-SAL-019) and lowers the customer's balance (C-005). A finance manager voids a receipt recorded by mistake, which reverses its entry and restores the sales' balances (UC-SAL-010, BR-SAL-020). Receipts are listed and read by who handles the money (UC-SAL-007, UC-SAL-008, `receipt.read`); the sales profiles see each sale's balance (`sale.read`) and not the receipts. The user approved the list on 2026-11-25. Package `com.bbacore.sales.rec` (built 2026-11-25; the sales stay `sales.sal`). Web routes `/ventas/cuentas-por-cobrar` ("Cuentas por cobrar"), `/ventas/cobros` ("Cobros"), `/ventas/cobros/nuevo` (`?cliente=` chooses the customer) and `/ventas/cobros/{id}`. With it the sale's balance becomes its total less its receipts (UC-SAL-001, UC-SAL-002), a void is refused while a receipt applies to the sale (UC-SAL-004 E6, live), and the customer's page lists its receipts (UC-CLI-002); each change is marked "7b-2" in its text.

**Returned cheques (increment 10a-2, designed 2026-11-27, the user's approved list; built 2026-11-27: backend 078ce6e, web f98a692).** A cheque receipt the bank returned unpaid is marked returned (`DEVUELTO`) rather than voided (UC-SAL-011, BR-SAL-022): a return entry `EG` mirrors the receipt's (credit the bank, debit each sale's own receivables account with its dimensions), dated the return day, optionally from the bank's debit line and matched with it at once; the receipt keeps its number and its entry, so a receipt already reconciled in a closed month is returned too; the sales' balances and the customer's come back, each sale with its due date. `receipt.return` is new (`TESORERIA`, `FIN_GER`, `ADMIN`). The return is voided by another person with `receipt.void` (UC-SAL-012), refused once a sale it reopened was collected again or voided. A returned receipt is not voided (UC-SAL-010 E3) until its return is. The customer is not stopped by it (the receipt's page links to "Bloquear cliente", UC-CLI-008); the fee charged to the customer waits for a-36 and 7c, the bank's fee is a bank movement (UC-TRE-012), and a cheque presented again is a new receipt.

**Prices at sale (slice 12d, the user's approved list of 2026-12-07; stage 3, the sales side, backend built 2026-12-07).** A line's list price is the price at the sale's branch: the product's branch price there, else its tier (BR-INV-024, `inventory.api.Products.salePrices`). A line sold at another price, up or down, a good or a service, and a manual header discount each need a supervisor's co-signature (BR-SAL-023): on the seller's screen a holder of `price_override.approve` types their email, password and a reason, `auth` checks them (UC-AUTH-015, purposes `PRICE_OVERRIDE` and `SALE_DISCOUNT`, which `sales` declares) and answers a proof the sale names; the issue consumes it, bound to the values it was given (BR-AUTH-011). A sale takes the discount of its customer's segment (BR-SAL-024, T-PRICE stage 5, which replaced the associate discount): a SOCIO's or an EMPLEADO's counted in a cash session, a SOCIO's credit sale (counted in its issuer's open session, BR-POS-004) and an INSTITUCIONAL's on any sale, computed by the server at the segment's rate in force and stored with the segment and the rate, and no manual discount on top. The sale's page shows who authorised each price and the discount (UC-SAL-002), and "Cambios de precio" lists them for `price_override.read` (UC-SAL-013). The postings are unchanged: the segment discount is BR-SAL-006's header discount. Each change is marked "12d" in its text.

**What a receipt cannot record yet.** A customer that is an agente de retención (a large taxpayer, a state entity) pays the invoice less the IVA and ISR it withholds, and hands over a withholding certificate. Recording that withheld part (question a-09 for the accountant; BR-TAX-011; the accounts 112020104 and 112020106 of the V41 chart are unused) is not built: a receipt records only the money received, so such a sale **stays partly open** by the withheld amount, and appears in the aging, until customer withholdings are designed.

Not written yet, with where each belongs:

- Customer IVA and ISR withholdings on a receipt (a-09, above): after the accountant's answer.
- Card receipts and the card processor's settlement of the card receivable (the `CXC_CARD` account of the prototype's POS, the role `CARD_RECEIVABLES` from 7d): the settlement built with the bank reconciliation (increment 10a, UC-TRE-015); card receipts not planned. Card sales at the counter and cash receipts inside a cash session are built with increment 7d (UC-SAL-003 A11, UC-SAL-009 E12, `UseCase-POS.md`).
- Advances and overpayments (a customer paying before its invoice, or above it), and applying a credit balance later: not planned; a receipt is always applied in full.
- A customer's statement of account (not in the prototype, which has only the supplier's, V136 L6158): designed and built with slice 15a (2026-12-07; UC-SAL-025, BR-SAL-032), over a range with its opening, its movements, its closing and the open sales, printed by the browser and as a CSV; the supplier's twin is UC-PAY-030.
- A received cheque returned by the bank: designed with increment 10a-2 (UC-SAL-011, UC-SAL-012), backend and web built 2026-11-27 (stage 2). A cheque's clearing date (when the bank credits it) is the bank reconciliation's match, not a state of the receipt.
- Charging the customer the returned cheque's fee (a debit note): after the accountant's answer a-36, with the notes of increment 7c.
- Credit and debit notes, and the annulment by note once the cancellation window is over (BR-SAL-002, BR-SAL-003, conflicts #3 and #6; a-02, a-05, a-12): increment 7c.
- The user's default branch (BR-SAL-016) is not ported: the issue page and the counter propose the branch of the user's open cash session instead.
- Quotes (the prototype's `Cotizaciones` V136 L3080-3082, a sketch whose `quoteToSale` only flips a status): designed and built with slice 15a (2026-12-07; UC-SAL-020..024, BR-SAL-030, BR-SAL-031), a customer's or a prospect's, with lines, a discount and a validity, printed by the browser, converted into a sale by UC-SAL-003 (revision 15a). A supervisor's check of a quoted price that differs from the item's price at conversion waits for slice 12d's price authorisation.
- The real certifier, its graphic representation (the DTE's PDF), contingency (BR-INT-002) and the verification of the dated FEL parameters (BR-SAL-001, BR-SAL-008): when a certifier is chosen (a-11, ADR-0018), UC-INT.
- Exports (FEXP), exempt-sale proration (a-10), customer IVA or ISR withholding (a-09), other DTE types (FCAM, FPEQ, NCRE, NDEB): later increments, after the accountant's answers.
- A foreign id as the receiver instead of a NIT (BR-TAX-004): with the certifier. A person's CUI is the receiver since T-AR stage 2 (2026-12-08, `receiver_id_kind`, BR-CLI-002 as revised; provisional for the accountant, N-22).
- Batch billing: UC-BIL, designed with slice 21 (2026-12-11, `UseCase-BIL.md`); its sale side here (UC-SAL-003 A16, E28; UC-SAL-004 A5; UC-SAL-046).

## Entities

| Table | Scope | Holds |
|---|---|---|
| `sale` | tenant, RLS (owner `sales`) | `number` (`VTA-YYYY-NNNNNN`, BR-NUM-002, the year of `sale_date`, unique per tenant, never changes), `customer_id` (a composite foreign key to `customer`), `receiver_nit`, `receiver_id_kind`, `receiver_name` (the DTE's receiver as issued, frozen: the customer's NIT or, for a person identified so, CUI (kind `NIT` or `CUI`, copied from the customer's `id_kind`; T-AR stage 2, `V20261209001600__sal_sale_receiver_id_kind`) and legal name, or `CF` (kind `CF`) and "Consumidor Final"; `sale_receiver_nit_ck` pairs each kind with its shape, a CUI 13 digits), `sale_date` (BR-SAL-008), `due_date` (`sale_date` plus the customer's credit days at issue on credit, `sale_date` for cash; frozen; BR-SAL-004), `stock_date` (the business date, Guatemala, of the issue; BR-INV-013), `branch_id`, `cost_center_id`, `business_line_id`, `project_id` (each nullable but the branch, each a composite foreign key to its dimension's table; BR-SAL-016), `condition` (`CONTADO`, `CREDITO`), `bank_account_id` (a cash sale received on a bank account; null otherwise; a composite foreign key to `bank_account`), from 7d `received_in` (`CASH`, `CARD`, `BANK_ACCOUNT`, set exactly on `CONTADO`), `cash_session_id` (the session that counts a `CASH` or `CARD` sale) and `cash_tendered` (cents, only with `CASH`; `UseCase-POS.md`, "Entities"), `debit_account_id` (the account the sale entry debits: the receivables account, the `CASH` role's account or the bank account's ledger account, read at issue; BR-SAL-014), `vat_exempt`, `exemption_document` (the customer's, frozen at issue), `vat_rate_bp` (the rate on `sale_date`, stored whether or not exempt), `currency` (`GTQ`, by a check), `subtotal`, `discount`, `total`, `base_total`, `vat_total`, `goods_base`, `services_base` (cents; the bases of the `PRODUCTO` and `SERVICIO` lines, for the book), `line_count` (1 to 50), `notes` (null or 1 to 500), `status` (`EMITIDA`, `ANULADA`), `fel_status` (`PENDIENTE`, `CERTIFICADO`, `RECHAZADO`, `ANULACION_PENDIENTE`, `ANULADO`; BR-SAL-010), `fel_uuid`, `fel_series`, `fel_number`, `fel_certified_at` (the certifier's authorisation), `book_date` (since slice 13b: the day the DTE is booked in the sales book, written once at the certification and set exactly when the sale has a DTE, `sale_book_date_ck`; UC-SAL-005), `fel_reject_code` (the certifier's code of a rejection), `fel_cancel_refusal_code` (the certifier's code when it refused the last cancellation), `fel_cancelled_at`, `entry_id` (the sale entry, a composite foreign key to `journal_entry`, unique), `cost_entry_id` (the cost entry, nullable, unique), `void_reason`, `void_requested_at`, `void_requested_by`, `voided_at`, `voided_by`; **12d** `discount_kind` (`NONE`, `MANUAL`, `ASSOCIATE`; null on the sales issued before, read as `MANUAL` with a discount above 0, else `NONE`), `associate_rate_bp` (the rate of an `ASSOCIATE` sale, 0 to 5 000), `discount_cosignature_id` (a `MANUAL` discount's co-signature, a composite foreign key to `auth`'s `co_signature`, unique); standard columns |
| `sale_line` | tenant, RLS (owner `sales`) | `sale_id`, `line_no` (1 to 50), `product_id` (a composite foreign key to `product`), `product_kind` (`PRODUCTO` or `SERVICIO`, the product's at issue), `description` (null or 1 to 200: a text added to the product's name on the DTE), `quantity` (thousandths, 1 to 1 000 000 000), `list_price` (the product's tier price for the quantity at issue, BR-INV-006; since slice 12d its price at the sale's branch, BR-INV-024), **12d** `price_cosignature_id` (the co-signature of a line whose unit price differs from its list price, else null; a composite foreign key to `co_signature`, unique), `unit_price` (cents, IVA included, 1 to 1 000 000 000 000), `amount` (a generated column: quantity × unit price / 1000 rounded half up, in `numeric`), `discount` (the line's share of the header discount, BR-SAL-006), `base`, `vat` (cents), `cost` (cents, the value the stock exit took for a `PRODUCTO` line, BR-SAL-015; null for a `SERVICIO`); primary key `(tenant_id, sale_id, line_no)`. Written once with its sale, never updated or deleted (no grants) |
| `customer_balance` | tenant, RLS (owner `sales`); **stored counter C-005** | `customer_id`, `balance` (cents, 0 or more); primary key `(tenant_id, customer_id)`. The application role may only read it; a `SECURITY DEFINER` trigger on `sale` writes it (insert of a `CREDITO` sale: + total; a `CREDITO` sale to `ANULADA`: − total; 7b-2, designed: the same function on `receipt`, its insert − amount, its void + amount), creating the row on a customer's first credit sale. It is the customer's receivables balance for the credit limit (BR-SAL-004), the stop check (BR-CLI-009) and the customer screens (UC-CLI-001, UC-CLI-002); BR-CLI-005 |
| `sale_fel_outbox` | tenant, RLS (owner `sales`) | One pending request to the certifier per sale and action: `sale_id`, `action` (`CERTIFY`, `CANCEL`), `attempts`, `next_attempt_at`, `claimed_until`, `last_error` (a code: `UNREACHABLE`, `TIMEOUT`, `CERTIFIER_ERROR`, and, as built, `RECORD_FAILED`: the certifier answered but its answer could not be recorded), `created_at`, `done_at`; unique `(tenant_id, sale_id, action) WHERE done_at IS NULL`. A queue row (no `version` or `updated_*`, as `outgoing_email`), kept 90 days after `done_at`, then purged by `SaleFelWorker` itself (once a day, in each company's transaction; `auth`'s nightly purge cannot reach a `sales` table) |
| `receipt` | tenant, RLS (owner `sales`); designed and built with increment 7b-2 (2026-11-25) | `number` (`REC-YYYY-NNNNNN`, BR-NUM-002, the year of `receipt_date`, unique per tenant, never changes, kept by a voided receipt), `customer_id` (a composite foreign key to `customer`), `receipt_date` (not before 2026-01-01), `form` (`EFECTIVO`, `TRANSFERENCIA`, `DEPOSITO`, `CHEQUE`; BR-SAL-018), `bank_account_id` (a composite foreign key to `bank_account`; set exactly when `form` is not `EFECTIVO`), `debit_account_id` (a composite foreign key to `account`: the account the entry debits, read at recording: the `CASH` role's account, or the bank account's ledger account; BR-SAL-019), `reference` (null or 1 to 40 of `[A-Za-z0-9-/ ]`, trimmed; required unless `EFECTIVO`), `currency` (`GTQ`, by a check), `amount` (cents, the sum of the applications, 1 to 1 000 000 000 000), `application_count` (1 to 50), `notes` (null or 1 to 500), `status` (`CONTABILIZADO`, `ANULADO`; since 10a-2 (built 2026-11-27) `DEVUELTO`, a cheque the bank returned, set exactly while a `REGISTRADA` return names it, BR-SAL-022), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by`, from 7d `cash_session_id` (set exactly on an `EFECTIVO` receipt; `UseCase-POS.md`); standard columns |
| `receipt_application` | tenant, RLS (owner `sales`); designed and built with increment 7b-2 (2026-11-25) | `receipt_id`, `line_no` (1 to 50), `sale_id` (a composite foreign key to `sale`, once per receipt), `amount` (cents, 1 to 1 000 000 000 000); primary key `(tenant_id, receipt_id, line_no)`. An "aplicación": the part of a receipt applied to one sale. Written once with its receipt, never updated or deleted (no grants), as `supplier_payment_line` |

What it reads and writes in other modules, through their `api` only (`backend/CLAUDE.md`, "Modules"). Each item is new with 7b-1 unless it says otherwise:

- **`ledger.api.Postings`** (ADR-0016): `post` the sale entry (type `VE`, origin `SALES`, document `SALE`, purpose `MAIN`) and the cost entry (type `VE`, document `SALE`, purpose `COST`, a new `PostingPurpose`: one live entry per document and purpose, so a sale has at most two); `voidFor(SALE, id)` reverses both. `states` gives the entries' numbers and states. The new `checkVoid(document)` checks, under the period's shared lock held to the end of the caller's transaction, what `voidFor` would refuse for the period (`JRN_PERIOD_CLOSED`) without writing, so a void's first transaction refuses a closed period before the certifier is asked (BR-SAL-012). The ledger's migration `jrn_sales_types` adds the origin `SALES` posting `VE` for `SALE` with purpose `MAIN` or `COST`, the type `VE` to the journal's checks and to `numbering`'s `SERIES_TYPES` (BR-NUM-001, the prototype's VENTAS and COSTO_VENTAS → VE, L2850), and `SALE` to the `ledger.api` enums.
- **`ledger.api.PeriodHolds`**: declared by `ledger` and implemented here, the pattern of `AccountHolds`. Before a period closes it asks whether a document of the module dated in the period is still waiting for an outside party. `sales` answers the number of its sales dated in the month whose `fel_status` is `PENDIENTE` or `ANULACION_PENDIENTE` (BR-PER-005).
- **`ledger.api.SystemAccounts`**: `accountFor` for `RECEIVABLES`, `CASH`, `SALES`, `VAT_DEBIT`, `COST_OF_SALES` and `INVENTORY`. Also `ledger.api.Accounts`.
- **`inventory.api.StockEntries`**:
  - `saleOut(document, branch, date, lines)` inserts a `VENTA` movement (an outflow, valued by the trigger at the average cost, BR-INV-001) per `PRODUCTO` line at the sale's branch, dated the stock date, and answers each line's value. It refuses with `INV_INSUFFICIENT_STOCK` (BR-INV-002) or `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009), writing nothing.
  - `saleReturn(document, date)` gives the stock back with an `ANULACION_VENTA` movement (an inflow) per `VENTA`, of its quantity and of the value it took, dated the void's business date (BR-INV-013).
  - Both lock the products `FOR NO KEY UPDATE` in id order first.
  - The inventory's migration `inv_sale_kinds` adds the two kinds and the document type `SALE`, with their direction and value checks. The trigger values an `ANULACION_VENTA` at the `VENTA` it mirrors; the application cannot choose it.
- **`inventory.api.Products`**: `find` (a product's kind and active flag). The new `tierPrices(quantities)` answered the unit price of the tier each quantity reaches (BR-INV-006), for the default price and `list_price`; since slice 12d `salePrices(branch, quantities)` answers the list price at the branch (the branch's price, else the tier, BR-INV-024) and the company's associate rate (BR-SAL-024).
- **`auth.api`** (12d): `CoSignPurpose`, implemented here twice (`SalePriceOverride`, `PRICE_OVERRIDE`; `SaleDiscountCoSign`, `SALE_DISCOUNT`): the requester's code `sale.create`, the subject's fields and its check, the bound values and the co-signer's code `price_override.approve`; `CoSignatures.consume` uses a proof in the issue's transaction, and `find` reads who authorised the sale's proofs (UC-SAL-002, UC-SAL-013).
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
    - `dteCancellationDeadline(saleDate)`: the cancellation deadline, a-12 (slice 15d): the last day of the sale's own month, so a note (BR-SAL-043) shares it (BR-SAL-001). Its value is a **placeholder, not law**: Draft, until the accountant verifies it (`docs/domain/guatemala.md`, "Pending").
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
- A scheduled job, `SaleFelWorker` in `sales`, runs every minute. It reaches every tenant as the nightly purge does (`auth_housekeeping_tenants()`, then one tenant-bound transaction per company). In each company it claims the due rows (`next_attempt_at <= now`, unclaimed or past their claim, `FOR UPDATE SKIP LOCKED`, at most 50 a run), oldest first, one row per claim, each right before its attempt; every call to the certifier is made only while that claim still holds the row with room for the call (as built 2026-11-25, security review M1: a batch claimed at once reached its last rows after their claim had run out).
- A row whose last attempt ended unknown (`TIMEOUT`, or a claim that expired) asks `find` before anything is sent again.
- Backoff: 1, 2, 5, 10, 30 minutes, then hourly. No attempt is ever given up: a row older than 24 h raises an ops alert, and the sale stays `PENDIENTE` (or `ANULACION_PENDIENTE`) until it is resolved.
- The worker's writes are each one short transaction that locks the sale first, as the request's do. Its audit events have the actor type `system`. The entries it reverses are recorded for the sale's issuer (`PostingCommand.actor`), so the journal names a person.

**Triggers and checks** (the database keeps the invariants; TC-SAL-003-24 breaks each one as the owner role). All are in the sales migration `sal_sale`.

- **Status guard** on `sale`:
  - An insert is `EMITIDA` and `PENDIENTE` at version 1, with its entry.
  - The allowed changes:
    - `PENDIENTE` → `CERTIFICADO`, with `fel_uuid`, `fel_series`, `fel_number` and `fel_certified_at`, and since slice 13b `book_date`, the day the DTE is booked in the sales book, written once (UC-SAL-005; ADR-0023 amendment 3, accepted by the user 2026-12-08).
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
- **The customer's balance** (`customer_balance_write()`, `SECURITY DEFINER`, listed in `db/CLAUDE.md`: an exact money and decision figure no application write may drift, the reason of `supplier_balance_write()`):
  - `AFTER INSERT` of a `CREDITO` sale adds its total, and `AFTER UPDATE OF status` of a `CREDITO` sale to `ANULADA` subtracts it.
  - It writes by delta on the customer's row, under the customer's lock that every credit writer takes first, and `balance >= 0` by a check.
  - It is reconciled by `customer_balance_drift()` (the bound tenant's customers whose stored balance differs from the sum of their live credit sales), register row C-005 in `db/COUNTERS.md`.
- **12d, the co-signatures** (`V20261207140200__sal_price_cosignature`): `sale_discount_shape_ck` keeps the kind, the rate and the proof together (a `MANUAL` discount above 0 with its proof; an `ASSOCIATE` one, issued before T-PRICE stage 5, with its rate, on a sale counted in a cash session, of round half up(subtotal × rate / 10 000); since stage 5 a `SEGMENT` one with its segment and rate, the same formula, and for a SOCIO or an EMPLEADO a cash session, `V20261209003000`); `sale_line_price_cosignature_ck` refuses a proof on a line at its list price; the deferred `sale_cosignature_tg` (`AFTER INSERT` on `sale`, so the sales issued before are never re-checked) proves through `auth`'s `co_signature_use` that each line off its list price and a manual discount name a proof of the right purpose, used by this sale for that line (0 for the discount), asked by the sale's author, signed by someone else and bound to the sale's own values; each proof is named once (two unique partial indexes).
- **The outbox**: a `PENDIENTE` sale has an open `CERTIFY` row, and an `ANULACION_PENDIENTE` one an open `CANCEL` row (a deferred check on `sale`). A row is `done` only once its sale left that state.

**Lock order** (the same for every writer of a sale; the partners' rule below):

- Issue:
  - 0. **Slice 15a** (2026-12-07): for a conversion (`quoteId`), the quote `FOR NO KEY UPDATE` by a statement of its own, then read again by the next one ("The quotes", "Lock order").
  - 0b. **Slice 14f stage 3** (BR-SAL-034): the advances the sale applies, `FOR NO KEY UPDATE` in id order (`SaleAdvances.lock`, with their live applications read by the next statement), before the customer: a void locks its sale and then its customer, so an advance, itself a sale, keeps that order (the 14f list put them after the customer). The database's deferred `sale_advance_holds` takes the same lock at commit, and an advance's void reads the live applications under its own lock.
  1. The customer: `FOR NO KEY UPDATE` for a credit sale (`Customers.lock`), `FOR SHARE` for a cash sale (`Customers.share`, so a company's consumer-final and cash sales never queue on one row).
  2. The branch and the other dimensions, `FOR SHARE`.
  - 2b. **Slice 12a stage 2b** (2026-12-02): the service products the sale names, `FOR SHARE` in id order (`inventory.api.Products.shareServices`), right after their plain read, so a service's kind cannot change before the commit (BR-INV-010); the goods are not shared first but locked at step 6, since two sales sharing a good would each wait to upgrade the share. A kind change (UC-INV-005) locks one product `FOR UPDATE` and nothing else, so no cycle.
  - 2a. **7d** (built 2026-11-26): for a cash sale in Caja, by card or (since slice 15b stage 3) mixed, the issuer's open cash session at the branch, `FOR SHARE` (`UseCase-POS.md`, "Lock order": why no cycle).
  3. The bank account, for a cash sale received on one: `FOR NO KEY UPDATE` through `markUsed` on its first movement, else `FOR SHARE`.
  - 3a. **12d**: the co-signatures the sale names, the discount's then the lines' in line order, each `FOR UPDATE` by `CoSignatures.consume`, which marks it used. Nothing else locks a proof but its own creation, so no cycle.
  4. The `VTA` counter.
  5. `Postings.post(MAIN)`: the accounts and dimensions shared, the period shared, the `VE` counter.
  6. `StockEntries.saleOut`: the products in id order.
  7. `Postings.post(COST)`: the same accounts and period, already held.
  8. The inserts of the sale, its lines (the balance trigger writes `customer_balance` under the customer's lock) and its outbox row.
  - Products and the line accounts are validated earlier with a plain read; the stock trigger and the ledger check them again under their locks (since slice 12a stage 2b `StockEntries.saleOut` checks each good's kind under its lock and answers `INV_PRODUCT_KIND_CHANGED`, E19).
- Certification result: the sale `FOR NO KEY UPDATE` only.
- Rejection, and a void's reversal:
  1. The sale.
  2. The customer (`FOR NO KEY UPDATE`, credit only).
  - 2a. **7d** (built 2026-11-26): a sale counted in a cash session, its session `FOR SHARE` (BR-POS-005).
  3. `Postings.voidFor`: the period shared, the `RV` counter, the entries.
  4. `StockEntries.saleReturn`: the products in id order.
- A void's first transaction: the sale, then `Postings.checkVoid` (the period shared).
- A stop of the customer (UC-CLI-008) locks the customer `FOR UPDATE`, which waits for every sale of the customer in flight, and every sale for it.
- A period close (UC-PER-003) updates the period row (the exclusive lock), which waits for every issue and void in flight there, then asks `PeriodHolds`.

**Partners' rows are locked before anything that references them** (7b-1; carry-over of 7a). A writer that will lock a customer or a supplier takes that lock before it inserts any row with a foreign key to it. Inserting the reference first takes `FOR KEY SHARE` on the partner, and upgrading that lock later would deadlock with a change of the partner waiting in between. The partner's own change takes `FOR UPDATE`, which an `UPDATE` of its NIT (a key column) takes anyway. Every document writer takes `FOR NO KEY UPDATE`, or `FOR SHARE` when it changes no figure of the partner.

- The sales follow this rule as written above.
- The suppliers follow it already, so 7b-1 changes nothing there. `partners.sup.SupplierService` keeps `FOR UPDATE`, and `Suppliers.lock` keeps `FOR NO KEY UPDATE`. Each invoice and payment writer takes `Suppliers.lock` before it inserts its row and before the balance trigger creates `supplier_balance` (`UseCase-SUP.md`, "Implementation Status", note of 7b-1).

**Indexes** (all start with `tenant_id`, ADR-0004), named by the query they serve. EXPLAIN evidence is in the migration `V20261125100300__sal_sale`.

- `sale_number_key (tenant_id, number)` unique: the `number` sort and the number search. `q` is a scan of the tenant's rows: a company issues a few thousand to tens of thousands of sales a year.
- `sale_date_idx (tenant_id, sale_date, number, id)`: the default sort and the date range.
- `sale_customer_idx (tenant_id, customer_id, sale_date, number, id)`: the customer filter, its foreign key and the customer page's latest sales.
- `sale_total_idx (tenant_id, total, id)` and `sale_due_idx (tenant_id, due_date, id)`: their sorts.
- `sale_branch_idx (tenant_id, branch_id, sale_date, number, id)`: the branch filter and its foreign key.
- `sale_fel_open_idx (tenant_id, sale_date) WHERE fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')`: the period hold (BR-PER-005) and the filter `felStatus=PENDIENTE`.
- `sale_book_idx (tenant_id, sale_date, fel_series, fel_number, id) WHERE fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO')`: the sales book until slice 13b; dropped 2026-12-10 (`V20261210100100`): no other reader, every range of `sale_date` is served by `sale_date_idx` and its siblings (the volume plan tests pass without it).
- `sale_book_date_idx (tenant_id, book_date, fel_series, fel_number, id) WHERE book_date IS NOT NULL` (slice 13b stage 4, `V20261209001100__sal_sale_book_date`; approved by the user 2026-12-08 with ADR-0023 amendment 3): the sales book's DTEs of a month by the day booked. Measured by ReportPlanTest's dashboards volume (2026-12-08, a month of 28 310 DTEs, on a loaded machine): the first page 0.12 ms (the booked branch read in the index's order up to the page's end, `:window`), the month's summary 49.5 ms (every DTE of the month aggregated, under the 60 ms budget; recorded for when a tenant's month grows).
- `sale_entry_key (tenant_id, entry_id)` unique, and `sale_cost_entry_key (tenant_id, cost_entry_id) WHERE cost_entry_id IS NOT NULL` unique.
- Partial indexes for the foreign keys of the cost centre, business line, project and bank account; as built also `sale_debit_account_idx (tenant_id, debit_account_id)` (its foreign key) and `sale_fel_uuid_key (tenant_id, fel_uuid) WHERE fel_uuid IS NOT NULL` unique (one sale per DTE).
- `sale_line`: its primary key, and `(tenant_id, product_id)` for its foreign key.
- `sale_fel_outbox`: `sale_fel_outbox_due_idx (tenant_id, next_attempt_at, id) WHERE done_at IS NULL`, the worker's claim; as built also `sale_fel_outbox_open_uq (tenant_id, sale_id, action) WHERE done_at IS NULL` (one open row, the request's lookup), `sale_fel_outbox_sale_idx (tenant_id, sale_id)` (the foreign key) and `sale_fel_outbox_done_idx (tenant_id, done_at) WHERE done_at IS NOT NULL` (the purge).

### The receipts (increment 7b-2, designed and built 2026-11-25)

What they read and write in other modules, through their `api` only. Nothing here is a new edge of the module table (`backend/CLAUDE.md`, "Modules"): `sales` already depends on `ledger`, `partners`, `treasury` and `numbering`.

- **`ledger.api.Postings`** (ADR-0016): `post` the receipt's entry (type `IN`, origin `SALES`, document `RECEIPT`, purpose `MAIN`), `voidFor(RECEIPT, id)` its reversal, `states` for the numbers and states in the answers, and `lines` of each collected sale's `MAIN` entry (its line 1, the debit of the receivables account, with its four dimension values), as the supplier payment reads its invoices' credit lines. The ledger's migration `jrn_receipt_types` widens `journal_entry_origin_type_ck` (origin `SALES` posts `VE` or `IN`) and `journal_entry_document_ck` (`SALES` with `IN` names a `RECEIPT` with purpose `MAIN`), and adds `RECEIPT` to the `ledger.api` enums. `IN` is already a type and a series (`numbering`'s `SERIES_TYPES`), shared with treasury's deposits and bank credit notes (BR-NUM-001: one series per type and year, whichever module posts). **Why origin `SALES` and not a new one:** the origin names the module that posts, as `PURCHASING` posts both the supplier invoices' `CO` and the supplier payments' `EG`; the document type (`RECEIPT`) is what tells a receipt from a sale, and the register already reads it ("Cobro", with a link to the receipt for `receipt.read`; UC-JRN-003). **Why `IN`:** the prototype's origin map gives COBROS → IN (L2850), and `IN` is the journal's type for money in. `RECEIPT` is a `DocumentType` that copies its credits (BR-JRN-016, Draft): the ledger's line guard (`journal_entry_line_account_guard`) is replaced by the migration `jrn_receipt_line_exemption`, applied after the sales migration that proves the copies, to exempt from the active and the required-dimension checks the credit lines of an entry of origin `SALES`, type `IN` and document `RECEIPT`, and only those.
- **`ledger.api.SystemAccounts`**: `accountFor(CASH)` for a cash receipt.
- **`partners.api.Customers`**: `lock(id)`, the customer `FOR NO KEY UPDATE`, taken before the receipt is inserted (the partners' rule above). Its status is read, not checked (BR-SAL-017).
- **`treasury.api.BankAccounts`** (as a cash sale does, UC-SAL-003 A6): `find` reads the bank account (active, currency, ledger account, `hasMovements`) plainly; on its first movement `markUsed(id, ledgerAccountId, actor)` sets `has_movements` under `FOR NO KEY UPDATE` only while active and on that ledger account (BR-TRE-008); otherwise `find(ids, forShare = true)` reads it again `FOR SHARE` and the receipt checks it is active and on the same ledger account.
- **`numbering.api.NumberSequences`**: `next("REC", year)`; `REC` is already in `SERIES_TYPES` (BR-NUM-002).
- **`audit.api.AuditWriter`**.

**The balance of a sale** is computed, never stored: its total less the amounts of the applications of its `CONTABILIZADO` receipts, read through `receipt_application_sale_idx` joined to their receipts by primary key (BR-SAL-017, the stance of a supplier invoice's balance, BR-PAY-013; a receipt has no pending state, so nothing is held).

**Triggers and checks** (all in the sales migration `sal_receipt`, but the ledger's exemption above; TC-SAL-009-18 breaks each one as the owner role):

- **Status guard** on `receipt`: an insert is `CONTABILIZADO` at version 1 with its entry; the only change is `CONTABILIZADO` → `ANULADO` with `void_reason`, `voided_at`, `voided_by` and the standard columns; `ANULADO` is terminal; every other column is frozen. No delete grant. Checks: `receipt_date >= '2026-01-01'`; `bank_account_id` set exactly when `form <> 'EFECTIVO'`; `reference` set when `form <> 'EFECTIVO'`; the void columns set exactly when `ANULADO`.
- **The debit account at the insert** (`receipt_insert_check`, `BEFORE INSERT`): a cash receipt's `debit_account_id` is the account the `CASH` role names at that moment, and a bank form's is its bank account's ledger account, the account active and in GTQ. The check runs on insert only (a role may name another account later; the receipt keeps the one it posted to).
- **Applications and totals** (a deferred constraint trigger on both tables, checked at commit): 1 to 50 applications numbered 1 to `application_count`; `amount` the sum of theirs; each application's sale is of the receipt's customer, `CREDITO`, and dated on or before the receipt date; a sale once per receipt (the unique `(tenant_id, receipt_id, sale_id)`).
- **The amounts hold** (`sale_receipts_hold`, run at commit for each application inserted, locking the sale `FOR NO KEY UPDATE`): the sale is `EMITIDA` / `CERTIFICADO`, and the applications of its `CONTABILIZADO` receipts do not exceed its total (BR-SAL-017). A void only frees, so its check locks no sale.
- **No void of a sale with receipts** (the sale's status guard of `sal_sale` replaced): a sale leaves `CERTIFICADO` for `ANULACION_PENDIENTE`, or becomes `ANULADA`, only while no `CONTABILIZADO` receipt applies to it (BR-SAL-009). The application refuses it first (UC-SAL-004 E6). With the gate above, a sale whose void is pending cannot take a receipt, so the reversal of a void needs no second look.
- **The receipt and its entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `receipt` and a sales-owned one on `journal_entry` (`journal_entry_receipt_tg`, `AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = 'RECEIPT')`), both calling one check (`receipt_entry_agrees`): a `CONTABILIZADO` receipt names a `POSTED` entry and an `ANULADO` one a `VOIDED` entry, each naming the receipt back; the entry is of type `IN`, dated the receipt date, of its amount, its reference the REC number, of `application_count` + 1 lines: line 1 the debit of the amount on `debit_account_id` with no dimension, and line n + 1 the credit of application n on the account and the four dimension values of line 1 of its sale's `MAIN` entry (the sale's `debit_account_id`, BR-SAL-014), compared with that entry line itself, as `supplier_payment_entry_agrees` compares with the invoice's credit line. So the entry cannot be voided from the journal alone (BR-JRN-014), and every credit the ledger exempts (BR-JRN-016) is proven a copy of the sale's debit.
- **The bank account** (BR-TRE-008): a receipt's bank account has `has_movements` and still names `debit_account_id` as its ledger account.
- **The customer's balance** (C-005): `customer_balance_write()` gains the receipt's branch: `AFTER INSERT` on `receipt` − amount, `AFTER UPDATE OF status` to `ANULADO` + amount, by delta under the customer's lock that every writer takes first. `customer_balance_drift()` is replaced to compare the stored balance with the live credit sales less the posted receipts. **Design note for the build:** no new `SECURITY DEFINER` function (the same `customer_balance_write()` follows one more table, as `supplier_balance_write()` did for the supplier payments); `db/CLAUDE.md`'s list of definers and `db/COUNTERS.md`'s row C-005 were updated with the migration (`V20261125120100__sal_receipt`).

**Lock order** (the same for every writer of a receipt; it extends the sales' order above):

- Record (UC-SAL-009):
  1. The sales named, `FOR NO KEY UPDATE` in id order.
  2. The customer (`Customers.lock`, `FOR NO KEY UPDATE`), before anything that references it is inserted.
  - 2a. **7d** (built 2026-11-26): for `EFECTIVO`, the recorder's open cash session at the branch named, `FOR SHARE`.
  3. The bank account, for a bank form: `FOR NO KEY UPDATE` through `markUsed` on its first movement, else `FOR SHARE`.
  4. The `REC` counter.
  5. `Postings.post`: the accounts and dimensions shared, the period shared, the `IN` counter.
  6. The inserts of the receipt and its applications (the balance trigger writes `customer_balance` under the customer's lock).
- Void (UC-SAL-010): the receipt `FOR NO KEY UPDATE` → its sales in id order → the customer → (7d, an `EFECTIVO` receipt) its cash session `FOR SHARE` → `Postings.voidFor` (the period shared, the `RV` counter, the entry).
- **Why the sales come before the customer** (not the customer first): a sale's reversal (its void after the certifier's cancellation, or a rejection) already locks the sale and then the customer. A receipt that locked the customer first and then a sale whose reversal was running would deadlock with it. Sales first, then the customer, is that order, and the supplier payments' (invoices, then the supplier). It keeps the partners' rule: the customer is locked before the receipt, which references it, is inserted; locking a sale row inserts nothing that references the customer.
- A sale's void, first transaction (UC-SAL-004 step 4), reads the sale's receipts under the sale's lock, which every receipt writer takes first, so a receipt and a void of one sale serialise. An issue locks the customer only (it locks no other sale), and a stop of the customer (UC-CLI-008) locks the customer `FOR UPDATE`; neither waits on a sale a receipt holds, so no cycle.

**Indexes** (all start with `tenant_id`, ADR-0004), named by the query they serve; EXPLAIN evidence with the migration `sal_receipt`:

- `receipt_number_key (tenant_id, number)` unique: the `number` sort.
- `receipt_date_idx (tenant_id, receipt_date, number, id)`: the default sort and the date range.
- `receipt_amount_idx (tenant_id, amount, id)`: its sort.
- `receipt_customer_idx (tenant_id, customer_id, receipt_date, number, id)` (as built, the id added, db-reviewer 2026-11-25): the customer filter, its foreign key and the customer page's latest receipts (UC-CLI-002).
- `receipt_bank_account_idx (tenant_id, bank_account_id, receipt_date, number, id) WHERE bank_account_id IS NOT NULL` (the id added as built): the bank account filter and its foreign key.
- `receipt_entry_key (tenant_id, entry_id)` unique; `receipt_debit_account_idx (tenant_id, debit_account_id)`: its foreign key.
- `receipt_application`: its primary key; the unique `(tenant_id, receipt_id, sale_id)`; `receipt_application_sale_idx (tenant_id, sale_id) INCLUDE (receipt_id, amount)`: a sale's balance and receipts (UC-SAL-001, UC-SAL-002, UC-SAL-006, the checks of the record and of a sale's void) and its foreign key.
- `q` and the other status and form filters read the tenant's receipts (a few thousand a year).
- On `sale` (the sales migration `sal_receipt` adds it): `sale_credit_customer_idx (tenant_id, customer_id, due_date, id) WHERE condition = 'CREDITO'`: as measured (db-reviewer 2026-11-25), the `open` filter with `customerId` and `sort=dueDate` only (UC-SAL-001, the receipt page's read, UC-SAL-009), 0.24 ms against 0.83 ms for the busiest customer; the aging plans the same with or without it.

### The returned cheques (increment 10a-2, designed and built 2026-11-27)

| Table | Scope | Holds |
|---|---|---|
| `receipt_return` | tenant, RLS (owner `sales`, package `sales.rec`) | `receipt_id` (a composite foreign key to `receipt`; at most one `REGISTRADA` per receipt), `return_date` (today in Guatemala, or a date in its line's window; not before the receipt date), `amount` (cents, the receipt's, by the guard), `credit_account_id` (a composite foreign key to `account`: the receipt's `debit_account_id`), `reason` (1 to 500), `statement_line_id` (nullable, a composite foreign key to `bank_statement_line`, frozen), `status` (`REGISTRADA`, `ANULADA`), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by`; standard columns. No delete grant; the only update is its void. A return voided keeps its row, so a receipt may hold several returns, one live at most |

What the returns read and write in other modules, through their `api` only (no new module edge):

- **`ledger.api.Postings`**: `lines(entryId)` of the receipt's entry (what the return mirrors); `post` the return's entry (type `EG`, origin `SALES`, document `RECEIPT_RETURN`, purpose `MAIN`); `voidFor(RECEIPT_RETURN, id)` its reversal; `states`; `refuseVoidByAuthor`. The ledger's migrations `V20261127140000__jrn_receipt_return_type` and `V20261127140200__jrn_receipt_return_line_exemption` add `RECEIPT_RETURN` to `DocumentType` (copying its debits, BR-JRN-016 as widened) and to `journal_entry_document_ck` (`SALES` with `EG` names a `CASH_SESSION`, a `CASH_DEPOSIT_CORRECTION` or a `RECEIPT_RETURN`), and widens the line guard's exemption to the debit lines of a `RECEIPT_RETURN` entry, applied after the sales migration that proves them.
- **`partners.api.Customers`**: `lock(id)` before the return or its void writes the customer's balance.
- **`treasury.api.BankAccounts`**: the receipt's bank account `FOR SHARE` (it has movements since the receipt).
- **`treasury.api.StatementPostings`** (new with 10a-2, `UseCase-TRE.md`): `lockLine`, `claimAndMatch` for a return recorded from the bank's debit line, `release` at its void; `BankReconciliations.matches` for the return's `reconciliation`; `sales` answers `BookItemDetails` for `RECEIPT_RETURN` (the cheque number and the customer).
- **`audit.api.AuditWriter`**.

**Triggers and checks** (in the sales migration `V20261127140100__sal_receipt_return`, built 2026-11-27; db-reviewer PASS after two rounds, commit 078ce6e):

- **The return's guard**: an insert is `REGISTRADA` at version 1, of a `CONTABILIZADO` `CHEQUE` receipt (locked by the guard `FOR NO KEY UPDATE` when the application has not), with the receipt's amount and `credit_account_id` its `debit_account_id`, `return_date` not before the receipt date; the only change is `REGISTRADA` → `ANULADA` with the void's columns, `voided_by` not `created_by` (BR-APR-007); every other column frozen.
- **The receipt's status guard** (replaced): besides `CONTABILIZADO` → `ANULADO`, `CONTABILIZADO` → `DEVUELTO` and `DEVUELTO` → `CONTABILIZADO`, each in the transaction of its return's insert or void (a deferred check: `DEVUELTO` exactly while a `REGISTRADA` return names it); `ANULADO` only from `CONTABILIZADO`.
- **The return and its entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `receipt_return` and a sales-owned one on `journal_entry` (`WHEN (NEW.document_type = 'RECEIPT_RETURN')`), both calling `receipt_return_agrees`: a `REGISTRADA` return names a `POSTED` entry and an `ANULADA` one a `VOIDED` entry naming it back, of type `EG`, dated `return_date`, its reference the REC number, of `application_count` + 1 lines: line 1 the credit of the amount on `credit_account_id` with no dimension, line n + 1 the debit of application n on the account and the four dimension values of the receipt's entry line n + 1, compared with that line itself; so every debit the ledger exempts (BR-JRN-016) is proven a copy. The fifteenth trigger on a lower module's table; `db/CLAUDE.md` lists it with the build.
- **The customer's balance** (C-005): `customer_balance_write()` gains the receipt's status change: `CONTABILIZADO` → `DEVUELTO` + amount, `DEVUELTO` → `CONTABILIZADO` − amount (no new definer function); `customer_balance_drift()` counts `CONTABILIZADO` receipts only, as today.
- **The amounts hold** (`sale_receipts_hold`): run also for a receipt going back to `CONTABILIZADO`, locking each sale: the sale is `EMITIDA` / `CERTIFICADO` and its `CONTABILIZADO` receipts do not exceed its total (UC-SAL-012 E7, E8 behind the application). The sale's guard keeps refusing its void only while a `CONTABILIZADO` receipt applies (a `DEVUELTO` one does not, UC-SAL-011 A4).
- **The line's claim** (BR-TRE-016, one claim per line, built): a return with `statement_line_id` holds the line's live claim while `REGISTRADA` and none once `ANULADA`.

**Lock order** (it extends the receipts' order above):

- Return (UC-SAL-011): the receipt `FOR NO KEY UPDATE` → its sales in id order `FOR NO KEY UPDATE` → the customer (`Customers.lock`) → the receipt's bank account `FOR SHARE` → from a line, `StatementPostings.lockLine` (the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE`) → `Postings.post` (the accounts and dimensions shared, the period shared, the `EG` counter) → `claimAndMatch` → the insert of the return and the receipt's update (the balance trigger under the customer's lock).
- A return's void (UC-SAL-012): the receipt `FOR NO KEY UPDATE` → its live return `FOR NO KEY UPDATE` → its sales in id order → the customer → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds` read) → `StatementPostings.release` (the claim row, never the line) → the updates.
- **Why there is no cycle:** both take the receipt first, as its void does (UC-SAL-010: the receipt, its sales, the customer), so a return, its void and the receipt's void of one receipt serialise on the receipt (TC-SAL-011-13). A new receipt of one of its sales (UC-SAL-009) and a sale's void (UC-SAL-004) take the sale and never a receipt row, so they meet a return on the sale, after the return took the receipt and before it takes anything else: the one second sees the other's balance or state under the sale's lock (TC-SAL-011-13, TC-SAL-012-11). The statement, the line and the counters come after every row of `sales`, in treasury's order; no treasury writer locks a receipt, a return or a sale.

**Indexes** (as built): `receipt_return_receipt_idx (tenant_id, receipt_id, created_at, id)` (a receipt's returns, newest first; the foreign key); the unique `receipt_return_live_key (tenant_id, receipt_id) WHERE status = 'REGISTRADA'` (one live return); `receipt_return_entry_key (tenant_id, entry_id)` unique; partial indexes for `statement_line_id` and a plain one for `credit_account_id`; and for the aging at a date (UC-SAL-006) the returns read by a hash anti join over the company's returns (as built; revisit at about 10 000 returns). **Counts:** none.

**As built (backend, 2026-11-27, increment 10a-2 stage 2, committed 078ce6e).** Package `sales.rec`: `ReceiptReturnService` (UC-SAL-011, UC-SAL-012) and `ReceiptReturnReads` (the receipt's `return` and `returns`) in `ReceiptReturns.kt`, the two endpoints in `ReceiptController`; `ReceiptStatus.DEVUELTO`; the aging's returns clause in `ReceivablesService`; `SalesBookItems` answers `RECEIPT_RETURN` (the receipt's cheque number and the customer's legal name). `ledger.api.DocumentType.RECEIPT_RETURN` copies its debits (BR-JRN-016 as widened). Migrations, in this order: `V20261127140000__jrn_receipt_return_type` (ledger: `journal_entry_document_ck` gains `SALES`, `EG`, `RECEIPT_RETURN`, `MAIN`), `V20261127140100__sal_receipt_return` (the table, its guard, `receipt_return_agrees` with `receipt_return_check_tg`, `journal_entry_receipt_return_tg` and `bank_statement_line_claim_return_tg`, `receipt_return_state_agrees`; `receipt_status_ck` widened; `receipt_guard`, `receipt_entry_agrees`, `receipt_check` and `customer_balance_write()` replaced, each only adding a branch, the diffs in its header), `V20261127140200__jrn_receipt_return_line_exemption` (the ledger's line guard exempts the return's debit lines, after the migration that proves them) and `V20261127140300__tre_claim_return_type` (the claim admits `RECEIPT_RETURN`, after its check exists). As built, beside the design:

- **The two triggers on lower modules' tables** are the sixteenth and the seventeenth (`journal_entry_receipt_return_tg`, `bank_statement_line_claim_return_tg`; stage 1 took the fourteenth and fifteenth); the claim-side trigger's `WHEN` is `RECEIPT_RETURN` only, so treasury's (`BANK_MOVEMENT`, `CARD_SETTLEMENT`), the correction's (`CASH_DEPOSIT_CORRECTION`) and this one cover every type the claim admits, each once.
- **The state check runs twice:** `receipt_guard` refuses at once a receipt turning `DEVUELTO` without a live return or `CONTABILIZADO` with one (the return is inserted before the receipt turns, and voided before it turns back), and `receipt_return_state_agrees` checks the same at commit from both tables' deferred checks. The receipt going back to `CONTABILIZADO` runs `sale_receipts_hold` per application in sale-id order at commit (`receipt_check`). `sale_guard`, `sale_receipts_hold`, `customer_balance_drift()` and `receipt_insert_check` are unchanged: they count `CONTABILIZADO` receipts only, which a `DEVUELTO` one is not.
- **The aging** (UC-SAL-006): a receipt counts at `asOf` when `CONTABILIZADO` or `DEVUELTO` (or voided after `asOf`) and no return of it is dated on or before `asOf` while `REGISTRADA` or voided after `asOf` (its business date). Measured (`ReceiptReturnIndexPlanTest`, 6 000 credit sales and cheque receipts, 600 returns): 5.2 ms per aggregate at a past date, 5.6 ms at today (a hash anti join over `receipt_return`), 0.78 ms for one customer (A2, through `sale_customer_idx` and `receipt_customer_idx`), against 12 ms of rule 3; revisit the anti join's scan of `receipt_return` at about 10 000 returns of one company.
- **The date from a line is capped at today** (db-reviewer 2026-11-27, W1): the window ends at the month's end or today, whichever is earlier, so a return is never dated after the day it is recorded and the aging at today keeps equal to the stored balances (C-005). TC-SAL-011-06 asks a date after today.
- **A line's amount** of the wrong kind answers `TRE_LINE_AMOUNT_MISMATCH` with `lineAmount` (the line's, signed), `amount` (the receipt's, positive) and `kind` `RECEIPT_RETURN`.
- **The audit events** carry, besides the use case's fields, `before` with the receipt's number and status and `after.return` with the return's id; `receipt.return_void`'s `before` names the voided entry.

**The lock order as built** (read from the code; it agrees with the design above and with treasury's, `UseCase-TRE.md`, "The order as built"):

- A return (UC-SAL-011, `ReceiptReturnService.record`): with `statementLineId`, `bank.read` and `bank.reconcile` checked before any lock; the receipt `FOR NO KEY UPDATE`; its sales in id order `FOR NO KEY UPDATE`; the customer (`Customers.lock`, `FOR NO KEY UPDATE`); the receipt's bank account `FOR SHARE` (`BankAccounts.find`); from a line, the line read without a lock (`StatementPostings.lines`, to tell another account's line before any lock of treasury's), then `StatementPostings.lockLine` (the line's bank account `FOR SHARE` again, held; the statement's previous `FOR SHARE`; the statement `FOR NO KEY UPDATE`; the line `FOR UPDATE`, its live claim read); `Postings.post` (the accounts and the dimension values shared, the period shared, the `EG` counter); `claimAndMatch` (the statement and the line again, held; the match and the claim); the insert of the return (its guard takes the receipt again, held); the receipt's update (the balance trigger writes `customer_balance` under the customer's lock).
- A return's void (UC-SAL-012, `ReceiptReturnService.void`): the receipt `FOR NO KEY UPDATE`; its live return `FOR NO KEY UPDATE`; its sales in id order `FOR NO KEY UPDATE` (their state and balance read under it, E7, E8); the customer; `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds` read); `StatementPostings.release` (the claim's row, never the line); the return's update; the receipt's update; at commit `sale_receipts_hold` per sale in id order (held).
- Every writer that meets them: a receipt's void (UC-SAL-010) takes the receipt, then its sales, then the customer; a new receipt (UC-SAL-009) and a sale's void (UC-SAL-004) take sales and the customer, never a receipt; treasury's writers take the bank account, the statement and its lines, never a row of `sales`. So a return and a receipt's void meet on the receipt, a return or its void and a new receipt or a sale's void meet on the sale (each sees the other's committed balance or state under the sale's lock), and a return from a line and a match, a match's removal or a close meet on the statement, which the return takes after every row of `sales`.
- Proven, with no deadlock and no `503` (each pair answered as one of its two orders; three rounds each but TC-SAL-012-08's one): TC-SAL-011-13 (a return and a new receipt of its sale; a return and the receipt's void; two returns of one receipt; a return from a line and a match, a match's removal and a close of its statement), TC-SAL-012-06 (a return's void, its claim released, and a new posting from its line), TC-SAL-012-08 (two voids of one return) and TC-SAL-012-11 (a return's void and a new receipt of a reopened sale; a return's void and the sale's void).

### The quotes (slice 15a, designed and built 2026-12-07)

| Table | Scope | Holds |
|---|---|---|
| `quote` | tenant, RLS (owner `sales`, package `sales.quote`) | `number` (`COT-YYYY-NNNNNN`, BR-NUM-002, the year of `quote_date`, unique per tenant, never changes, kept by a cancelled quote), `quote_date` (not before 2026-01-01; not after today, the application's), `validity_days` (1 to 365), `valid_until` (generated: `quote_date + validity_days`), the party (exactly one: `customer_id`, a composite foreign key to `customer`, or `prospect_name` 1 to 200 with `prospect_nit`, normalised, and `prospect_contact` 1 to 200), `branch_id`, `notes` (null or 1 to 500), `currency` `GTQ`, `vat_rate_bp`, `vat_exempt` (never for a prospect), `subtotal`, `discount`, `total`, `base_total`, `vat_total` (cents, the sale's arithmetic), `line_count` (1 to 50), `status` (`ABIERTA`, `ANULADA`), `cancel_reason`, `cancelled_at`, `cancelled_by`, the standard columns |
| `quote_line` | tenant, RLS (owner `sales`) | `quote_id`, `line_no` (1 to 50), `product_id`, `product_kind`, `description`, `quantity` (thousandths), `list_price` (the list price at the quote's branch when written: the branch's price, else the tier, BR-INV-024; shown only), `unit_price` (IVA included), `amount` (generated as `sale_line`'s), `discount`, `base`, `vat`; primary key `(tenant_id, quote_id, line_no)`. Replaced whole by a change (deleted and inserted), never updated |
| `sale.quote_id` | the sale's column (migration `sal_quote`) | The quote a sale converts: a composite foreign key, indexed (`sale_quote_idx`), at most one `EMITIDA` sale per quote (`sale_quote_live_key`), frozen after the insert by `sale_guard` |

The state as read (BR-SAL-030): `CONVERTIDA` while an `EMITIDA` sale names the quote (a sale pending certification included), `VENCIDA` while `ABIERTA`, unconverted and `valid_until` before today in Guatemala, else the stored status; derived on each read, never stored, so a rejected or voided sale frees the quote without a write.

The database keeps the rules for every writer (migration `V20261207233000__sal_quote`): `quote_guard` (inserted `ABIERTA` at version 1; `ANULADA` terminal; the number and its creator frozen; nothing changes while a live sale names it; a cancel changes only its own columns), `quote_line_guard` (a line inserted or deleted only while its quote may change, under the quote's lock; never updated), `quote_check` (deferred: the totals are the lines' sums, each line's split at the stored rate), `sale_quote_check_tg` on `sale` (the quote `FOR SHARE`, `ABIERTA`, for the sale's customer when it names one). Both quote guards require READ COMMITTED (their read of the live sale must see one committed while they waited for the lock), which every writer of the module uses.

**Lock order:** a conversion (UC-SAL-003 with `quoteId`) locks the quote `FOR NO KEY UPDATE` before UC-SAL-003's own locks; a change or a cancel locks the quote, then shares the customer and the branch, then reads the products; a creation shares the customer first. The quote always before its customer. The lock is taken by a statement of its own and the quote read (its stored state and its live sale) by the next one: in `READ COMMITTED` a statement keeps the snapshot it started with, so only a later statement sees a conversion committed while the lock was awaited (TC-SAL-022-13).

### A sale naming a contract (slice 21b) and the payroll instalments (slice 20f), designed 2026-12-11

| Table | Scope | Holds |
|---|---|---|
| `sale.contract_id`, `sale_line.contract_line_id` | the sale's columns (21b) | The customer's contract a sale names and the contract line each of its lines names (composite foreign keys to `customer_contract` and `customer_contract_line`, BR-BIL-012); frozen after the insert by `sale_guard`; `sale_lines_agree` keeps a line's contract line within the header's contract, and the header's contract the sale's customer's; `sale_cosignatures_agree` exempts a line naming its contract line at the rate in force on the sale's date. The batch billing's tables are `UseCase-BIL.md`'s |
| `sale_payroll_plan` | tenant, RLS (owner `sales`; 20f) | `sale_id` (unique), `instalments` (5 to 24, BR-PRL-014, BR-PRL-034), `first_period_end` (a pay period's end after the sale date), `set_by`, the standard columns; inserted with a `SOCIO`'s credit sale (UC-SAL-003 A17), changed by UC-SAL-048 |
| `sale_payroll_deduction` | tenant, RLS (owner `sales`; 20f); append-only but for its release | `sale_id`, `payroll_run_id`, `period_end`, `amount` (cents, above 0), `applied_at`, `released_at` (set by the run's void); written only through `payroll.api.StoreCreditDeductions` (`apply` at the run's approval under the sales' locks in id order, `release` at its void); a live one lowers the sale's open balance as a receipt application does, so C-005 (`customer_balance_write()`), the aging (UC-SAL-006), the statement (UC-SAL-025) and `receipt_application`'s bound read the balance less it; the sale-void guard refuses a sale with a live one (UC-SAL-004 E18) |

What it adds to the modules around it: `sales` implements `payroll.api.StoreCreditDeductions` (`due(employeeCodes, periodEnd)`, `apply`, `release`) and `payroll.api.AttendanceHolds` (`UseCase-BIL.md`), and its part of `partners.api.ContractReferences` (a sale or a pre-invoice naming a contract or a line, and a line's last billed period); it reads the `ACTIVO` labour files by employee code through `payroll.api.EmployeeFiles` (`activeByCodes`: the code, the file and its pay frequency) for UC-SAL-047, and the contracts through `partners.api.CustomerContracts`.

**Lock order (20f):** a payroll run's approval locks the run, then (in `apply` and `release`) the sales `FOR NO KEY UPDATE` in id order, then their customers in id order, then the customers' balance rows through the trigger (the receipts, the cheque returns and a sale's void take the sale and then the customer: the same order); UC-SAL-048 locks the sale `FOR NO KEY UPDATE`, then its plan; UC-SAL-004 locks the sale first, then reads its live deductions.

**Slice 15c (2026-12-12): the customer regularisation note** (owner `sales.rec`; BR-SAL-036, BR-SAL-037):

| Table | Scope | Holds |
|---|---|---|
| `customer_note` | tenant, RLS (owner `sales`) | `number` (`NRC-YYYY-NNNNNN`), `customer_id`, `kind` `CARGO`/`ABONO`, `note_date`, `due_date` (a cargo's, its own date), `branch_id` and the dimensions, `amount` (cents), `counter_account_id`, `receivable_account_id` (a posted cargo's), `reason`, `receipt_return_id` and `bank_movement_id` (the fee case, both or neither, one live cargo per return and per movement), `status` `PENDIENTE`, `CONTABILIZADA`, `RECHAZADA`, `RETIRADA`, `ANULADA`, `current_round_id`, `entry_id`, the void columns, `application_count`, the standard columns and `version`; no delete grant; `customer_note_guard` ties the status to the round and the entry |
| `customer_note_application` | tenant, RLS (owner `sales`) | An abono's 1 to 50 lines: `line_no`, `document_type` `SALE` or `CUSTOMER_NOTE`, the target sale or cargo, `amount` |
| `receipt_application` | the receipt's lines (reshaped) | `document_type`, `sale_id` or `customer_note_id` (exactly one), so a receipt collects a cargo as it collects a sale |

A document's open balance is its total less the live receipt applications and the posted abono applications; the customer's stored balance (`customer_balance_write`) moves with a receipt, a sale and a note.

## Actors

| Actor | Description |
|---|---|
| Seller | Issues sales (`sale.create`): profile `VENTAS_AUX`, and the accountant `CONTADOR` (and `ADMIN`) |
| Finance manager | Voids a certified sale (`sale.void`, new); profile `FIN_GER` (and `ADMIN`); from increment 7b-2 voids a receipt (`receipt.void`, new); since 10a-2 (built 2026-11-27), voids a returned cheque's record (`receipt.void`, UC-SAL-012) |
| Reader | Sees sales (`sale.read`): `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN`; from increment 7b-2 also the receivables aged by customer (UC-SAL-006) |
| Books reader | Sees the sales book (`report.read`): `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` |
| Returns recorder | Records that the bank returned a cheque (`receipt.return`, new with increment 10a-2, built 2026-11-27): `TESORERIA`, `FIN_GER` (and `ADMIN`); from the bank's statement line also `bank.read` and `bank.reconcile` (`TESORERIA`, `ADMIN`) |
| Collector | Records receipts (`receipt.create`, new with increment 7b-2): profiles `TESORERIA` and `CONTADOR` (and `ADMIN`); a bank form needs `bank.read` too, which `CONTADOR` does not hold, so the accountant records cash receipts only (UC-SAL-009 E4) |
| Receipts reader | Sees receipts (`receipt.read`, new with increment 7b-2): `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR`, `ADMIN`; not the sales profiles, which see each sale's balance only |
| Price-change reader | Sees the prices sold off the list and the manual discounts with who authorised them (`price_override.read`, new with slice 12d): `FIN_GER`, `AUDITOR`, `COM_GER`, `SUPERVISOR_TIENDA` (slice 15b), `ADMIN` |
| Supervisor | Co-signs, on the seller's screen, a line off its list price or a manual discount (`price_override.approve`, new with slice 12d; UC-AUTH-015): `FIN_GER`, `SUPERVISOR_TIENDA` "Supervisor de tienda" (slice 15b, D8, user 2026-12-10; `COM_GER` held it until then), `ADMIN`; never their own sale |
| Certifier (system) | The FEL certifier behind `sales.api.FelCertifier`, called after the commit by the request and by `SaleFelWorker`; no person |
| Commercial manager | Lengthens or postpones an associate's payroll instalment plan (`customer.approve`, UC-SAL-048, slice 20f): `COM_GER`, `ADMIN` |

The administrator holds every permission. Issuing and voiding are split by profile, as for supplier invoices: `VENTAS_AUX` and `CONTADOR` issue and cannot void; `FIN_GER` voids and cannot issue. An `ADMIN` may do both. `sale.review` and `sale.approve` keep their grants (`VENTAS_REV`, `COM_GER`) and gate nothing: a sale needs no approval (the user's decision, 2026-11-24). Receipts are split the same way (the user's decision, 2026-11-25): `TESORERIA` and `CONTADOR` record and cannot void; `FIN_GER` voids and cannot record; an `ADMIN` may do both. A receipt needs no approval.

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

- The sale of a fixed asset (slice 19c): the prototype has none (V231 L21623, "Proceso pendiente de configuración"). Here: UC-SAL-003 A14, the page "Factura de activos fijos" (`/ventas/activos-fijos`, from "Nueva factura"'s neighbour on the list), a back-office invoice with asset lines only, exempt from the segment rules and the cash sessions (the user's decisions, 2026-12-09); status `deliberate: no prototype to match`.

### Facturación y Ventas (list and detail)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Menu "Ventas", header "Ventas" / "Consulta documental y estatus fiscal", button "Nueva venta" (puede('pos')) rewritten to "Abrir facturación de tienda" → `pos38` (L3120, L11073-11075); the panel "Facturación Tienda / Abarrotería" (L11062-11071) | UC-SAL-001, UC-SAL-003 | deliberate: area "Ventas", list "Facturas de venta", button "Nueva factura" (only with `sale.create`) to the issue page; the store POS (`pos38`) is the counter "Punto de venta", built with 7d (UC-SAL-003 A11, `UseCase-POS.md`); its panel not ported |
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
| The counter POS as the only "new sale", reached from the menu "Punto de Venta" and the cashier's landing (L1363, L2978) | UC-SAL-003 | deliberate: an invoice page `/ventas/nueva` for the seller and the accountant; the counter, its cart and its cash session built with 7d (A11, UC-POS-003); a barcode field not written yet (`UseCase-POS.md`) |
| Header "Sucursal" select (empties the cart); `registrarVenta29` uses `sucId \|\| user.defaultBranch \|\| cliente.defaultBranch \|\| S.sucursal \|\| 1`, and `cobrar` sends no `sucId`, so the user's branch wins over the select (L7002, L7006, L1603-1610) | UC-SAL-003, BR-SAL-016 | deliberate: "Sucursal" required, proposed by the page from the user's open cash session (7d; a user's default branch is not ported) or else the customer's; what the sale names wins; never a fallback to the first branch |
| "Buscar producto" (code, barcode or name), "Cantidad" default 1, "Vaciar"; cart Producto, Cant., Precio, Importe (L1421-1495) | UC-SAL-003 | deliberate: lines Producto (active products, searched by code or name), Descripción (optional), Cantidad (default 1), Precio unitario (IVA incluido; the tier price, editable), Importe, Descuento, Base, IVA; "Agregar línea" up to 50, "Quitar"; the counter (7d, A11) searches by code, a barcode field not written yet. A product chosen again is a second line, each priced at its own quantity's tier; the counter merges it into its line, re-priced at the summed quantity's tier (`agregar` L1545-1551): an invoice may repeat a product, with different descriptions (parity P10, 2026-11-25) |
| V136's till cannot change a line's price (L11464); no associate discount (inventory "Roles"); `precioAplicable` is the tier price (L902-909). V231: the till prices a line at the list tier of its quantity (`productUnitPrice38` L19034, `precioAplicable` L8858, the branch's own tiers first, `preciosSucursal` L7048), takes the customer segment's rate (`member57` L19019, `priceList57().discount` L19027) and has no supervisor override (`registrarVenta` L8889 takes the caller's price) | UC-SAL-003, BR-SAL-023, BR-SAL-024, BR-INV-024 (slice 12d) | deliberate (c-41 c, c-66 a, c-65 c, D5): the list price is the branch's own price, else the tier; "Nueva factura" and the counter may sell at another price, or give a manual discount, only with a supervisor's email, password and reason typed in "Autorización del supervisor" on the seller's screen; an associate's sale counted in a cash session takes the associate discount ("Ahorro asociado" at the counter), never with a manual one |
| "Fecha" (effective default `FINAL_TODAY` 2026-08-18, L3874, L3496) | UC-SAL-003, BR-SAL-008 | deliberate: today in Guatemala; not after today, not before 2026-01-01 nor before the certifier's tolerance (a Draft dated parameter); the period open |
| "Cliente": "Consumidor final" (default) and the ACTIVO customers but CF; choosing one sets the condition to Crédito when it has credit (L7002) | UC-SAL-003, BR-CLI-007 | same default and condition rule; the consumer final is the company's own customer (`finalConsumer`), so the sale always names a customer. deliberate: the picker shows the customer's code and legal name (the prototype "nombre · NIT · EXENTO"), and the line under it the NIT, the credit days and limit, the balance and available credit, and the exemption with its document and validity (the prototype "IVA 12 % / IVA EXENTO", "Profit Center") (parity P11) |
| Dimensions filled by the posting, never asked: `profitCenter = cliente.centroBeneficio \|\| 'PC-EMPRESA'`, `businessLine: cliente.lineaNegocio \|\| 'LN-CORP'`, the cost entry with the customer's cost centre (L7006, `dimBase`, `dimCost`) | UC-SAL-003 step 1, BR-DIM-002, BR-JRN-013 | deliberate (the user's decision 2026-11-25, parity P3): the page proposes the cost centre, business line and project, each the customer's default, else the sales account's default (the customer's own sales account or the `SALES` role's, UC-COA-004), as the journal entry screen does; still required when an account the postings use requires it and neither gives one; the server fills none in and never a company-wide value |
| "Condición" Contado / Crédito (L1421) | UC-SAL-003, BR-SAL-004 | same |
| "Forma de pago" Efectivo / Tarjeta / Transferencia: credit → the customer's CxC; Efectivo → CAJA; Tarjeta and Transferencia → BANCO (L1421, L7006) | UC-SAL-003, BR-SAL-014 | deliberate: "Recibido en" for a cash sale: "Caja" (the `CASH` role's account, the default) or one of the company's active bank accounts in GTQ (the user's decision, 2026-11-24); card sales to their own account (`CXC_CARD`, the role `CARD_RECEIVABLES`) built with 7d (A11, BR-POS-003) |
| "Descuento (Q)" one header amount; "El descuento (Q) supera el subtotal (Q)."; `pintarTotales` caps the total at 0 while posting refuses (L7004, L7006) | UC-SAL-003 E2, BR-SAL-006 | same header amount and refusal (`OUT_OF_RANGE` on `discount` with `params.max`); deliberate: the page refuses as the API does, never a total of 0; the discount is shared among the lines before IVA (the DTE carries it per item) |
| Totals Subtotal, Descuento, Base imponible, "IVA 12%" or "IVA · Cliente exento", TOTAL (L7004) | UC-SAL-003 | same lines; deliberate (parity P8): "Bienes" and "Servicios" added under "Base imponible" (the book's split), on the form and the sale's page; the base and IVA are split per line (BR-SAL-005, a-04), so they may differ by a cent from the prototype's one split of the total (`desglosar(total)`, L1590) |
| Notice "Consumidor Final: únicamente para montos menores a Q2,500.00. En Q2,500.00 o más identifique al receptor." (L3874); `validateConsumerFinal` L3865 enforcing it only from the dead wrapper L3871 | UC-SAL-003 E9, BR-TAX-004 | same notice; deliberate: enforced by the server on every sale (`SAL_FINAL_CONSUMER_LIMIT`), the limit a dated legal parameter |
| "Moneda del documento" GTQ/USD and "Tipo de cambio de referencia"; "No existe tipo de cambio para la fecha de la factura." (L7216-7221) | none | deferred: increment 10 (foreign currency); `GTQ` only |
| Button "COBRAR" | UC-SAL-003 | deliberate: "Emitir factura", after a confirmation saying the invoice is sent to the certifier and posts at once |
| "La orden está vacía." / "La venta no tiene productos." | UC-SAL-003 E2 | same: `REQUIRED` on `lines` |
| "La fecha … está fuera del ejercicio …"; "El período '…' está cerrado y no admite movimientos." | UC-SAL-003 E12 | same: `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED` from the ledger |
| "El cliente … no está activo para facturación." / "El cliente debe estar ACTIVO para facturar." (L7006, L7000) | UC-SAL-003 E5, BR-CLI-001 | same: `SAL_CUSTOMER_NOT_ACTIVE` with its status, read under its lock |
| "Una venta al crédito requiere identificar al cliente."; "El cliente … no tiene crédito habilitado." | UC-SAL-003 E6, BR-SAL-004 | same: `SAL_CREDIT_NOT_ALLOWED` (the consumer final included) |
| "La venta de Q… supera el crédito disponible del cliente (Q…)." | UC-SAL-003 E7, BR-SAL-004 | same: `SAL_CREDIT_LIMIT_EXCEEDED` with the limit, the balance and the total; pending sales count (BR-SAL-011) |
| "La constancia de exención de IVA del cliente está vencida." (L7006, L7000) | UC-SAL-003 E8, BR-SAL-007 | same: `SAL_EXEMPTION_EXPIRED` with the validity, compared with the sale date; deliberate (parity P5): the prototype refuses at "Facturar" before the counter opens (compared with today, L7000); here the issue page opens and warns while the chosen customer's exemption ended before the sale's date, and the server refuses at "Emitir factura" |
| "No existe el producto …"; "La cantidad de … debe ser mayor que cero." | UC-SAL-003 E2, E3 | same: `REFERENCE_NOT_FOUND`, `OUT_OF_RANGE`; deliberate: an inactive product is refused (`REFERENCE_INACTIVE`, BR-INV-010) |
| "Existencia insuficiente de … Disponible: …, solicitado: …." (`moverInventario` L862-863) | UC-SAL-003 E13, BR-INV-002 | same: `INV_INSUFFICIENT_STOCK` with the product, branch, available and requested quantities in its `params`; deliberate (parity P13): its text names the product and the branch, and the quantity field shows "Disponible: …" under each product line |
| Every line goes through `moverInventario`, which skips a service itself (`if (p.tipo === 'SERVICIO') return …`, L848) | UC-SAL-003, BR-INV-003 | same: only `PRODUCTO` lines move stock; a `SERVICIO` line has no cost |
| Price recomputed at posting from `precioAplicable` (the last tier reached; below the first tier, the first tier's price; a branch table never written) (L902-909, L7006); V231 reads the branch's tiers first (`precioAplicable` L8858, `tramosPrecioProducto` L8842) | UC-SAL-003, BR-INV-006 | same tier rule (every product has the tier from 0, so a quantity always reaches one); deliberate: the page proposes the tier price and the seller may change it; the server uses the price sent, or the tier's when none is sent, and keeps the tier's beside it (`listPrice`); branch tables not ported |
| V231's re-check before charging: the ticket's signature, a reload and "El maestro actualizó el precio. Revise el nuevo total antes de cobrar." (`postSale38` L19585, L19588-19599, `refreshCartPrices38` L19035-19039) | UC-SAL-003 A11 | same since T-PRICE (N-18 a): the server refuses a line whose list price moved (`SAL_LIST_PRICE_CHANGED`); the counter reads the whole ticket again, shows the old and the new totals and asks before charging the new one; a line with a supervisor's co-signature keeps its price |
| Due date `fecha + diasCredito \|\| 30`; cash → `fecha` (L7005) | UC-SAL-003, BR-SAL-004 | same; deliberate: no default of 30: a credit customer has its own days above 0 (BR-CLI-003) |
| Number `correlativo('VENTA','VTA')` VTA-000001 (L705-707) | UC-SAL-003, BR-NUM-002 | same prefix; deliberate: `VTA-YYYY-NNNNNN` of the sale date's year, gap-free |
| Entry 1: concept "Venta {numero}" (+ " · Cliente exento IVA"), class VE, origin VENTAS, reference the number, partner CLIENTE; debit total ("Cuenta por cobrar" / "Cobro"); credit base "Ingreso por venta" (`cuentaVentas \|\| CTA.VENTAS`); credit IVA "IVA débito fiscal" when above 0 (L7006) | UC-SAL-003, BR-SAL-014 | same type `VE`, reference, accounts and the exempt suffix; deliberate: origin `SALES`, document `SALE` (purpose `MAIN`), concept "Venta {VTA} · {razón social}"; one credit line per sale line (its base, the product's name), as the supplier invoices do, not one merged base; the customer is the document's, not a line partner; the customer's own accounts checked again (BR-CLI-012). Line descriptions as the supplier invoice's entry (parity P4): a sales line carries the product's name, the debit and the IVA lines none (the prototype's "Cuenta por cobrar" / "Cobro", "Ingreso por venta", "IVA débito fiscal" are not posted), and the page's preview shows only what the posted lines carry |
| Entry 2 when cost > 0: "Costo de venta {numero}", origin COSTO_VENTAS; debit "Costo de mercadería vendida" (`cuentaCostoVentas \|\| CTA.COSTO_VENTAS`), credit "Salida de inventario" (`cuentaInventario \|\| CTA.INVENTARIO`) (L7006) | UC-SAL-003, BR-SAL-015 | same concept and the two roles; deliberate: purpose `COST`, type `VE`; one debit per product line with a cost, one credit of their sum; no customer accounts for cost or inventory (removed from the customer with 7a): always the roles'; each cost line carries the product's name and the inventory credit none (the prototype's "Costo de mercadería vendida", "Salida de inventario" are not posted, parity P4) |
| `moverInventario` 'VENTA' at the average cost (L846-879) | UC-SAL-003, BR-INV-013, BR-INV-001 | same kind and valuation; deliberate: dated the issue's business date, not the sale date (BR-INV-009); through `inventory.api.StockEntries`, in the sale's transaction (no partial sale) |
| Success "Venta {numero} registrada por {Q}. Se generó la partida contable {partida} y el asiento de costo {…} automáticamente." with "Ver asiento" (L1613-1619) | UC-SAL-003 step 15 | deliberate: "Se emitió la factura {VTA}: {estado FEL}." and the sale's page opens, which shows the entries |
| `log('VENTA_REGISTRADA', …)` INFO (L7006) | UC-SAL-003 | deliberate: `audit_event` `sale.issue` INFO, then `sale.certify` or `sale.reject` (ADR-0010) |
| FEL: DEMO mode, "INFILE" label, `felEstado` `DEMO_SIN_CERTIFICACION`, no UUID; no retries, no contingency (L10980, L11455) | UC-SAL-003, BR-SAL-010, BR-INT-001 | deliberate: certification through `sales.api.FelCertifier` after the commit with an outbox and a worker (ADR-0018); a simulated certifier outside production; production refuses without a real one (BR-INT-006); contingency deferred: UC-INT (BR-INT-002) |
| `referencia` input of `registrarVenta29` (a free reference, never shown on the counter) (L7006) | UC-SAL-003 | deliberate: "Observaciones" (`notes`, up to 500); the VTA number is the entry's reference |
| Profiles CAJERO (pos), `sales.*` codes unchecked; no approval plan for sales (inventory "Roles") | every endpoint | deliberate: `sale.create`, `sale.read`, `sale.void` checked on the server (BR-APR-005); no approval to issue (the user's decision); the profile `CAJERO` built with 7d (`PERMISSIONS.md`, `UseCase-POS.md`) |

### Other sales screens of the prototype

| Prototype (element and line) | Here | Status |
|---|---|---|
| FEL queue (L2718, a sketch) and "Centro de Integraciones" (L5322, a sketch) | UC-SAL-001 (`felStatus=PENDIENTE`) | deliberate: the sales pending certification are the list filtered by their FEL state; the certifier's connection and its monitoring deferred: UC-INT (a-11) |
| Fiscal request queue `ledgerFiscalView` (L3087, hidden) and the partner notes `notesView` (L3786-3788, conflict #6) | none | deferred: UC-SAL (notes, 7c) |
| Cotizaciones (V52 L2688; V136 L3080-3082; `quoteToSale` only flips a status) | UC-SAL-020..024, UC-SAL-003 A13 | built with slice 15a (2026-12-07): the parity table "Cotizaciones" below |
| Caja `VISTAS.caja` (L1976) and Facturación Tienda `POS38` (L10836, L11015, L11060, its own demo engine) | UC-POS-001..006, UC-SAL-003 A11 | built with 7d (c-10 (a), `UseCase-POS.md`, "Prototype parity") |
| Facturación Masiva (L8562) | UC-BIL-001..013 (`UseCase-BIL.md`, designed with slice 21, 2026-12-11) | designed: its parity table there |
| V136 (slice 12b): `registrarVenta29` L7453: revenue on the item's sales account, else the customer's, else CTA.VENTAS; the cost entry one debit and one inventory credit per item; the item's business line on its lines, else the customer's (L7453) | UC-SAL-003 revision 12b | same for the cost pairs and the item's business line on its lines; deliberate: the customer's own sales account comes before the item's (D3, the user 2026-12-01; since T-PRICE stage 4 only before the role's, the item's first, as V136 had it: D3 narrowed by R-21 b), the sale's business line (not only the customer's) on the other lines, and an account that requires a dimension refuses the posting (BR-JRN-013) |

### Anular venta (`anularVenta` L1018, unreachable)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Reachable only from the dead `verVenta` L1726 (its "Anular" L1767 → `pedirAnular` L1772); the live annulment is a note | UC-SAL-004 | deliberate: "Anular venta" on the sale's page for `sale.void`, while the DTE may be cancelled (BR-SAL-001); after the window the route is a credit note (7c) |
| Modal "Anular venta": "Se revertirán las partidas contables y la mercadería regresará al inventario. Nada se borra…"; "Motivo"; "Cancelar" / "Anular" (L1772-1784) | UC-SAL-004 | same text, plus that the DTE is cancelled at SAT through the certifier and cannot be undone; the reason required, up to 500 characters |
| "Debe indicar el motivo de la anulación." (L1019) | UC-SAL-004 E8 | same: `REQUIRED` on `reason` |
| "La venta … ya está anulada." (L1021) | UC-SAL-004 E3 | same: `SAL_STATUS_INVALID` |
| "La venta … tiene cobros aplicados. Anúlelos primero." (credit with `pagado > 0`, L1023) | UC-SAL-004 E6, BR-SAL-009, UC-SAL-010 | same: `SAL_HAS_COLLECTIONS`, live with 7b-2 (a posted receipt applies to the sale); deliberate: the receipts can be voided (UC-SAL-010), which the prototype cannot do, so its deadlock is gone |
| No check of the DTE: the void cancels nothing at SAT | UC-SAL-004, BR-SAL-001, BR-SAL-012 | deliberate: the DTE is cancelled through the certifier after the local checks, and before the reversal |
| Stock: `DEVOLUCION_CLIENTE` per PRODUCTO line at `l.costo`, document `ANUL-{numero}` (L1025-1034) | UC-SAL-004, BR-INV-013 | same value and the services skipped; deliberate: kind `ANULACION_VENTA`, document `SALE` with the VTA number; dated the void's business date, not the sale's (`fecha: v.fecha`, L1029; BR-INV-009); `DEVOLUCION_CLIENTE` is a customer return (BR-INV-007, notes, 7c) |
| Entries: `anularPartida` on the sale and the cost entries (reversals "ANULACIÓN de …", origin ANULACION) (L1036-1037, L758-774) | UC-SAL-004, BR-JRN-014 | same in substance: both reversed by `Postings.voidFor`, dated the sale's date (BR-JRN-005); deliberate: the ledger's common reversal of every module's void (UC-JRN-002), with no concept of its own and the reason kept on the original, not "ANULACIÓN de {número}: {motivo}" with "Reversión: …" lines |
| `estado = 'ANULADA'`, `saldo = 0` (L1039) | UC-SAL-004 | same |
| `log('VENTA_ANULADA', …, 'CRITICO')` (L1040) | UC-SAL-004, BR-AUD-002 | same severity: `audit_event` `sale.void` CRITICAL; `sale.void_request` WARNING when the cancellation is asked |

### Libro de Ventas (`salesBook` L5289)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Filters "Desde" / "Hasta" (default 2026-09-01 to 2026-09-30) (L5291) | UC-SAL-005, BR-REP-002 | deliberate: one month (`year`, `month`), the book's unit in law (a monthly summary closes each book); default the current month |
| Heading "REGISTRO DE VENTAS", "OPERACIÓN DEL MES · {from} AL {to}"; `reportHead` "Tipo Pol: TODOS LOS TIPOS", "Nivel: Detalle", "FOLIO: 0000001" (L5300, L5193) | UC-SAL-005 | same title and period line in the print layout; deliberate: no "Tipo Pol" or "Nivel" (they describe the journal, not this book); the folio is the printed page number, the authorised folios (SAT-7121) deferred: the law on authorised folios (BR-REP-001, BR-REP-002; a later reporting slice) |
| Columns Fecha, Tipo Doc. ("FACT" hard-coded), Serie ("—"), Num Doc. (the internal number), NIT (or "CF"), Cliente, Venta Bienes ("—"), Servicios (the base), Exportación ("—"), IVA, IDP ("—"), Total (L5298, L5301) | UC-SAL-005, BR-REP-002 | same columns but IDP, under shorter labels (parity P12): "Bienes" for "Venta Bienes", "Número" for "Num Doc.", with "Interno" (the VTA number) and "Exentas" added; deliberate: Tipo Doc. `FACT` (the only DTE type of 7b-1), Serie and Número the DTE's from the certifier, the VTA number beside them; the receiver's NIT and name as issued; goods and services split by the product's kind; an "Exentas" column for exempt sales; Exportación 0 until exports exist; no IDP (a purchases-book column for fuel, BR-TAX-024) |
| Every sale dated in the range, voided ones counted in the totals; sorted date desc (L5296) | UC-SAL-005, BR-INT-001 | deliberate: only sales with a DTE (certified, cancellation pending, cancelled); a sale pending certification or rejected has no DTE and is left out (BR-SAL-011); a cancelled DTE is listed as "Anulada" with zero amounts and not summed; chronological (date ascending, then the DTE's series and number) |
| Footer "TOTALES · {n} VIGENTES · {m} ANULADAS" (L5303) | UC-SAL-005 | same counts and totals per column; deliberate: the month's summary (resumen) of every column |
| Empty "Sin ventas en el período." (L5302) | UC-SAL-005 | same text in Spanish (UI string) |
| "Imprimir / PDF"; "Excel / CSV" replaced by a print, "Exportación CSV deshabilitada en esta versión segura." (L5190, L5197, L6090) | UC-SAL-005 | "Imprimir" same through the books' print layout; deliberate: a CSV `libro-de-ventas-<año>-<mes>.csv`, as the other books (`UseCase-FIN.md`, "Common to every report"); on screen the book is paged by 50 rows with the whole month's footer on every page, where the prototype shows one table, and the print loads every page (parity P12) |
| Menu "Libro de Ventas" under Reportería, beside Libro Diario, Mayor General and Libro de Compras (`MENU22` L6378) | UC-SAL-005 | same: "Libro de ventas" under "Reportes", `/reportes/libro-de-ventas` in the area `reporting` (parity P9, 2026-11-25) |
| No permission check, no log | UC-SAL-005 | deliberate: `report.read` like the other books (BR-APR-005); a CSV download writes `report.export` |

### Cuentas por cobrar (`VISTAS.cartera` L1933-1973), increment 7b-2

From `prototype-scout`'s inventory of 2026-11-25 (`inc7b2-inventory.md`), the lines read again for this table.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Header "Cuentas por cobrar" / "Antigüedad de saldos" (L1955); its menu entry, gated by no receivables permission (the inventory's open point 11) | UC-SAL-006 | same title; the subtitle "Antigüedad de saldos" is the print heading's ("Cuentas por cobrar · Antigüedad de saldos · Al <date>"), the screen's reads "Saldos por cliente y antigüedad al <date>" (parity P4, documented 2026-11-25); deliberate: menu "Ventas" › "Cuentas por cobrar" for `sale.read` (BR-APR-005) |
| Population: `EMITIDA` + `CREDITO` + `saldo > 0` (L1936) | UC-SAL-006, BR-SAL-021 | same idea; deliberate: at a date `asOf` (today by default): the credit sales dated on or before it and not annulled on or before it, pending certification included (BR-CLI-005), never a rejected one, each with its balance at that date (the receipts dated on or before it and not voided by then); since 10a-2 a receipt whose cheque was returned on or before `asOf`, by a return not voided by then, does not count (BR-SAL-021, BR-SAL-022) |
| Aging `HOY − fecha − 30` days against the constant `HOY` (L1934, L1938) | UC-SAL-006, BR-SAL-021, BR-SAL-004 | deliberate: from each sale's due date (c-02 (a), conflict #7; BR-CLI-006 superseded), against `asOf`, never a constant |
| Buckets: `dias <= 0` corriente, `<= 30`, `<= 60`, `<= 90`, else +90 (L1947-1948) | UC-SAL-006 | same limits to 90; since T-AR (N-19 b, V231's aging) 91-120 and over 120 |
| Rows grouped by the customer's name string (L1949) | UC-SAL-006 | deliberate: by the customer (its id), with its code, NIT and status; two customers of one name stay two rows |
| Columns Cliente, Corriente, 1–30, 31–60, 61–90, +90, Total; an empty bucket blank; 61–90 in the warning colour and +90 in the error colour (L1957-1967) | UC-SAL-006 | same columns and colours (the design system's tones); deliberate: "Facturas" (the count of open sales) and the customer's code and NIT added; an empty bucket shows "—" in the rows and the totals row (built 2026-11-25, parity P3, in "Cuentas por pagar" too, UC-PAY-005; the CSV keeps 0); the prototype's last column "Total" is "Saldo", second, before the buckets (step 5's order; parity P4); "Cobrar" on each row for `receipt.create` (UC-SAL-009 A1) |
| Footer "Totales" per bucket and total (L1968-1970) | UC-SAL-006 | same figures, over every row (not only the page); the label reads "Total ({n} clientes)" on the screen, "Totales" in the CSV (parity P4), and the tiles of the buckets above the table as "Cuentas por pagar" (UC-PAY-005) |
| "Imprimir" (`window.print()`, L1956) | UC-SAL-006 A3 | same through the print layout the books use; deliberate: a CSV download added (the user's approved list, 2026-11-25), which writes `report.export` |
| Empty "Sin saldos pendientes" / "No hay ventas al crédito por cobrar." (L1972) | UC-SAL-006 | same texts, the design system's empty state |
| No filter, no date, no sort, no log (L1933-1973) | UC-SAL-006 | deliberate: `asOf` and a customer filter, sorts by total and name, pages of 50; reads are not audited |
| No chart (L1933-1973; the prototype draws no chart of the receivables) | UC-SAL-006 | deliberate: since slice 11b (designed 2026-12-01, the user's approval), a column chart of the five buckets from `totals`, under the tiles (`UseCase-REP.md`, parity "Charts (slice 11b)") |

### Registrar cobro (`formCobro` L1904-1931, `registrarCobro` L1049-1087), increment 7b-2

The modal is unreachable in the final UI: the customer list's row actions are "Ver ficha" and "Facturar" (L6982), and the "Cobrar" button that opened it is overridden (the inventory's open points 1 and 11).

| Prototype (element and line) | Here | Status |
|---|---|---|
| Modal "Registrar cobro" from a customer, unreachable (L1904, L6982) | UC-SAL-009 | deliberate: a page `/ventas/cobros/nuevo`, from "Registrar cobro" on the receipts list, from the customer's page (UC-CLI-002) and from "Cobrar" on a row of "Cuentas por cobrar" (A1), for `receipt.create` |
| "Cliente {nombre} · Saldo pendiente Q…" (L1909) | UC-SAL-009 | same: the customer's info line with its NIT and "Saldo CxC" |
| "El abono se aplica a las facturas más antiguas primero." and the automatic application by sale date (L1910, L1056-1068) | UC-SAL-009, BR-SAL-017 | deliberate: the user picks the sales and the amount of each (the user's decision, 2026-11-25); the page prefills the oldest due date first (the list's order: due date, then the sale's id, which settles ties, the inventory's open point 14), and the user may change it |
| "Fecha" (L1912-1913; the winning `formCobro` is the wrapper of L3875, which sets it to `FINAL_TODAY`, 2026-08-18, L3496, over the constant `HOY`) | UC-SAL-009 | same field; deliberate: today in Guatemala by default, not after today, not before 2026-01-01 nor before its sales' dates; its period open |
| "Monto" (L1914-1915) | UC-SAL-009 E5 | same: "Monto recibido"; deliberate: the receipt's amount must equal the sum of what is applied (no advance, BR-SAL-017) |
| "Forma de pago": Efectivo, Transferencia (L1916-1918) | UC-SAL-009, BR-SAL-018 | deliberate: "Forma de cobro" Efectivo, Transferencia, Depósito, Cheque (the user's decision, 2026-11-25); a bank form names one of the company's bank accounts and a reference, and needs `bank.read`; card receipts not in 7d (not planned) |
| Buttons "Cancelar", "Registrar cobro" (L1919-1920) | UC-SAL-009 | same, "Registrar cobro" after a confirmation saying the receipt posts at once |
| "El monto del cobro debe ser mayor que cero." (L1051) | UC-SAL-009 E2 | same: `OUT_OF_RANGE` on `amount` and on each application's `amount` |
| "El cobro de Q… supera la deuda del cliente (Q…)." (L1053-1054) | UC-SAL-009 E7, BR-SAL-017 | deliberate: per sale, `SAL_RECEIPT_ABOVE_BALANCE` with the sale, its balance and the amount; nothing can exceed the debt since each application is within its sale's balance |
| Population: the customer's `EMITIDA` sales with `saldo > 0`, any condition, any FEL state (L1057) | UC-SAL-009 E6, BR-SAL-011 | deliberate: only `CERTIFICADO` credit sales (ADR-0018); a sale pending certification or with its void pending is refused (`SAL_SALE_NOT_COLLECTABLE`), a cash sale or another customer's `REFERENCE_NOT_ALLOWED` |
| The balances mutated before the entry is posted, so a closed period leaves them reduced (L1065, L1071) | UC-SAL-009 | deliberate: one transaction; a refused posting saves nothing (E9) |
| Number `correlativo('COBRO', 'REC')` (L1070; the seeds use RCB) | UC-SAL-009, BR-NUM-002 | same prefix; deliberate: `REC-YYYY-NNNNNN` of the receipt date's year, gap-free; `RCB` not ported |
| Entry: concept "Cobro {numero} a cliente", `tipo: 'ING'`, origin COBROS, reference the number; Debe CAJA (efectivo) or BANCO "Cobro", Haber `CTA.CXC` "Abono a cuenta por cobrar" (L1071-1078) | UC-SAL-009, BR-SAL-019, BR-JRN-016 | same debit and reference; deliberate: type `IN` (the origin map's COBROS → IN, L2850; `ING` is not a type), origin `SALES`, document `RECEIPT`; concept "Cobro {REC} · {razón social}"; the bank form on its bank account's ledger account; one credit per sale on the account its sale entry debited (the customer's own receivables account as issued), not the role's (the inventory's open point 6), with the sale's dimensions. The line texts differ (parity P5, documented 2026-11-25): the concept adds " · {FORMA} {ref}" for a bank form, the debit reads "Efectivo" or "{FORMA} · {ref}", each credit "Abono a factura {VTA}", where `{FORMA}` is the form's code (`DEPOSITO`, `TRANSFERENCIA`, `CHEQUE`), as the supplier payments write their method's |
| The receipt record `{numero, fecha, clienteId, monto, formaPago, aplicado, partida}` (L1080-1085) | UC-SAL-008 | same data, plus the bank account, the reference, the applications as rows, who recorded it, and its void; since 10a-2 its cheque's returns (UC-SAL-011) |
| Success "Cobro {n} por Q… registrado. Aplicado a: … Nuevo saldo: … Partida contable … generada." (L1925-1928) | UC-SAL-009 step 12 | deliberate: "Se registró el cobro {REC} por {Q} con la partida {IN}." and the receipt's page opens, which shows the applications and the customer's balance is on its page |
| `log('COBRO_REGISTRADO', …)` (L1086) | UC-SAL-009, UC-SAL-011, UC-SAL-012 | deliberate: `audit_event` `receipt.record` INFO (ADR-0010); since 10a-2 `receipt.return` and `receipt.return_void` |
| No status, withholding, credit or permission check; the legacy `caja` permission (CAJERO, CONTADOR) on the overridden button (L1049, inventory point 11) | UC-SAL-009 | deliberate: `receipt.create` on the server (TESORERIA, CONTADOR, ADMIN; the user's decision, 2026-11-25); the customer's status not checked (BR-SAL-017); withholdings deferred (a-09, "Not written yet") |
| Cash receipts do not enter the cash session (`estadoCaja` L1202) | UC-SAL-009 E12, BR-POS-004 | deliberate (7d, built 2026-11-26): a cash receipt names its branch and is counted in the recorder's open session |
| No receipt list, page or void anywhere; a sale with collections cannot be voided (L1023) | UC-SAL-007, UC-SAL-008, UC-SAL-010, UC-SAL-011, UC-SAL-012 | deliberate: a list "Cobros", a receipt's page and its void by a finance manager (the user's decision, 2026-11-25); since 10a-2 a cheque receipt's return and its void (the user's approved 10a-2 list) |
| The sale stays `EMITIDA` with `saldo` 0, no PAGADA or PARCIAL state (L1065) | UC-SAL-001, UC-SAL-002 | same: no new status; the balance is computed, and the web shows "Pagada" on a live credit sale whose balance is 0 |
| Credit notes reduce `saldo` without a check of what is paid (inventory) | none | deferred: UC-SAL (notes, 7c) |
| No cheque form and no returned cheque: a receipt is Efectivo or Transferencia only (`formCobro` L1916-1918, `registrarCobro` L1049; prototype-scout 2026-11-27) | UC-SAL-011, UC-SAL-012, BR-SAL-022 | deliberate: not in the prototype, built with 10a-2 (the user's approved 10a-2 list; backend 078ce6e, web f98a692): a `CHEQUE` receipt the bank returns is marked `DEVUELTO` with a return entry, and the return is voided by another person |
| No receipt status but the record itself (L1080-1085) | UC-SAL-007, UC-SAL-008, UC-SAL-011, BR-SAL-022 | deliberate: not in the prototype (the user's approved 10a-2 list): the status `DEVUELTO` ("Devuelto", the warning tone) beside `CONTABILIZADO` and `ANULADO`, back to `CONTABILIZADO` when the return is voided |
| No receipt list (`formCobro` L1904-1931, `registrarCobro` L1049-1087) | UC-SAL-007 | deliberate: not in the prototype (the user's approved 10a-2 list): "Cobros" filters "Devuelto" |
| No receipt page (`formCobro` L1904-1931, `registrarCobro` L1049-1087) | UC-SAL-008, UC-SAL-011 | deliberate: not in the prototype (the user's approved 10a-2 list): a returned receipt's page shows a banner with its live return (date, entry, who, reason, its reconciliation's month), "Devoluciones del cheque" (every return, newest first) and, for `customer.block`, "Bloquear cliente", a link to the customer's page (UC-CLI-008) |
| No action on a cheque the bank returned (L1049-1087) | UC-SAL-011, UC-SAL-012, UC-SAL-010 | deliberate: not in the prototype (the user's approved 10a-2 list, BR-SAL-022, BR-APR-007): "Registrar cheque devuelto" on a `CONTABILIZADO` `CHEQUE` receipt for `receipt.return`; "Anular devolución" for `receipt.void`, disabled for the return's author with its reason; "Anular cobro" disabled while the receipt is returned ("El cheque fue devuelto: anule primero la devolución.") |
| The sale's `saldo` only falls (L1065) | UC-SAL-002, UC-SAL-011, BR-SAL-021 | deliberate: not in the prototype (the user's approved 10a-2 list): the sale's page lists a returned receipt "Devuelto" and its balance is back by the amount it applied |
| No log of a returned cheque (L1086) | UC-SAL-011, UC-SAL-012, BR-AUD-002 | deliberate: not in the prototype (the user's approved 10a-2 list): `receipt.return` and `receipt.return_void` |

### Cotizaciones (`VISTAS.cotizaciones` V136 L3080, `quoteAdd` L3081, `quoteToSale` L3082), slice 15a

From prototype-scout, 2026-12-07 (V136; the last definition wins: `quoteAdd` is wrapped at L4269 to default the date to today, `quoteToSale` and the view are not redefined, and none of the menu wrappers L6060-L12369 changes the entry).

| Prototype (element and line) | Here | Status |
|---|---|---|
| Menu "Ventas y Clientes" (renamed "Ventas y Facturación", L11684-11700): Facturación y Ventas, **Cotizaciones**, Clientes, … (`MENU22` L6808); the menu checks no permission (`buildMenu22` L6820; the legacy `'ver'` tag L5505 is superseded) | UC-SAL-020; menu entry `quotes` in Ventas, right after the sale invoices | same place; deliberate: read with `sale.read`, written with `sale.create` (the approved list, decision 1) |
| Title "Cotizaciones", subtitle "Propuestas comerciales previas a la facturación", "Nueva cotización" (L3080) | UC-SAL-020 | same title and button; subtitle "Precios ofrecidos a clientes y prospectos antes de facturar" |
| Columns Número, Fecha, Cliente, Total, Estado and an action column; newest first; "Aún no hay cotizaciones." (L3080) | UC-SAL-020 | same columns plus "Válida hasta"; newest quote date first, sortable by number, date and total; chips by state, a customer filter, dates and a search; paged |
| Form "Nueva cotización": Fecha (today), Cliente (free text, required), Descripción (optional, never shown), Total estimado (required); "Cliente y total son obligatorios." (L3081, L4269) | UC-SAL-022 | deliberate (c-96 b, the approved list): an `ACTIVO` customer or a prospect (name, optional NIT, one contact text); lines with product, description, quantity and the tier price; a header discount; a validity in days (15); the totals and the IVA as a sale computes them |
| Number `COT-` + 6 digits from the count of quotes (L3081) | UC-SAL-022, BR-NUM-002 | deliberate: `COT-YYYY-NNNNNN` from the company's counter by year, never reused (BR-NUM-002 widened, approved) |
| States `ABIERTA` and `CONVERTIDA`, both the same blue pill (L3081, L3082, seeds L4599-4602) | UC-SAL-020, BR-SAL-030 | deliberate: `ABIERTA`, `VENCIDA` (read from the validity), `CONVERTIDA` (a live sale names it, BR-SAL-031) and `ANULADA`, each with its tone (`components.md`) |
| "Convertir a venta" on every row, converted ones included; it only flips the state and alerts "…En producción se copiarán automáticamente sus líneas a la orden/venta." (L3082) | UC-SAL-021, UC-SAL-003 A13 | deliberate (c-97 a): on the quote's page while it is open; it opens "Nueva factura" with the quote's customer, branch, discount and lines at the quoted prices; the sale names the quote and freezes it; a rejected or voided sale frees it. No sales order (BBA has none) and no partial invoicing (c-97 c not chosen) |
| No change and no cancel | UC-SAL-023, UC-SAL-024 | deliberate: "Editar" while open; "Anular" with a reason, terminal, the number kept |
| No print or PDF | UC-SAL-021 A1 | deliberate (the approved list, decision 4): "Imprimir" prints the quote with the browser's print layout, which saves it as a PDF |
| No quote page; no log | UC-SAL-021; `quote.create`, `quote.update`, `quote.cancel` | deliberate: a page with the party, lines, totals, validity and the sales that named it; every write audited (ADR-0010) |
| — | UC-SAL-003 A13 steps 4 and 5 | deliberate (the 15a list's decision 3, with slice 12d's c-41 c and c-66 a): a quoted price that differs from the item's list price at the sale's branch on the sale date, and the quote's discount, ask for the supervisor at conversion as on any sale (BR-SAL-023); a quote carries no authorisation (TC-SAL-003-48..52) |

---

## Use Cases by Actor

### Seller Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-022 | Create a quote | `POST /api/v1/quotes` | `sale.create` | BR-SAL-030, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-CLI-001, BR-INV-006, BR-INV-017, BR-TAX-001, BR-NUM-001, BR-NUM-002, BR-APR-005 |
| UC-SAL-023 | Change a quote | `PATCH /api/v1/quotes/{id}` | `sale.create` | BR-SAL-030, BR-SAL-031, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-CLI-001, BR-INV-006, BR-INV-017, BR-TAX-001, BR-NUM-002, BR-APR-005 |
| UC-SAL-024 | Cancel a quote | `POST /api/v1/quotes/{id}/cancel` | `sale.create` | BR-SAL-030, BR-SAL-031, BR-APR-005 |
| UC-SAL-003 | Issue a sale invoice | `POST /api/v1/sales` | `sale.create` | BR-SAL-031, BR-SAL-004, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-SAL-008, BR-SAL-010, BR-SAL-011, BR-SAL-013, BR-SAL-014, BR-SAL-015, BR-SAL-016, BR-POS-003, BR-POS-004, BR-POS-011, BR-POS-012, BR-INT-001, BR-INT-006, BR-TAX-001, BR-TAX-004, BR-CLI-001, BR-CLI-005, BR-CLI-007, BR-CLI-009, BR-CLI-012, BR-INV-002, BR-INV-003, BR-INV-006, BR-INV-009, BR-INV-010, BR-INV-013, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-NUM-002, BR-APR-005, BR-BIL-012, BR-PRL-034 |

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-004 | Void a sale | `POST /api/v1/sales/{id}/void` | `sale.void` | BR-SAL-001, BR-SAL-009, BR-SAL-010, BR-SAL-012, BR-INT-006, BR-INV-009, BR-INV-013, BR-JRN-005, BR-JRN-014, BR-PER-005, BR-AUD-002, BR-APR-005, BR-APR-007, BR-POS-005, BR-TRE-013, BR-AST-019, BR-BIL-011, BR-PRL-034 |
| UC-SAL-010 | Void a receipt | `POST /api/v1/receipts/{id}/void` | `receipt.void` | BR-SAL-020, BR-SAL-022, BR-CLI-005, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-NUM-002, BR-APR-005, BR-APR-007, BR-POS-005, BR-TRE-013 |
| UC-SAL-012 | Void a returned cheque's record | `POST /api/v1/receipts/{id}/return/void` | `receipt.void` | BR-SAL-022, BR-SAL-017, BR-CLI-005, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-TRE-013, BR-TRE-016, BR-APR-005 |

### Returns recorder Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-011 | Record a returned cheque | `POST /api/v1/receipts/{id}/return` | `receipt.return` (`bank.read` and `bank.reconcile` from a statement line) | BR-SAL-022, BR-SAL-017, BR-SAL-018, BR-SAL-020, BR-SAL-021, BR-CLI-005, BR-JRN-016, BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005 |

### Collector Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-009 | Record a receipt | `POST /api/v1/receipts` | `receipt.create` | BR-SAL-011, BR-SAL-017, BR-SAL-018, BR-SAL-019, BR-CLI-005, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-JRN-016, BR-PER-004, BR-NUM-001, BR-NUM-002, BR-APR-005, BR-POS-004 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-001 | List sales | `GET /api/v1/sales` | `sale.read` | BR-SAL-010, BR-SAL-017, BR-APR-005 |
| UC-SAL-002 | See a sale | `GET /api/v1/sales/{id}` | `sale.read` | BR-SAL-005, BR-SAL-010, BR-SAL-017, BR-SAL-023, BR-SAL-024, BR-APR-005 |
| UC-SAL-020 | List quotes | `GET /api/v1/quotes` | `sale.read` | BR-SAL-030, BR-SAL-031, BR-APR-005 |
| UC-SAL-021 | See a quote | `GET /api/v1/quotes/{id}` | `sale.read` | BR-SAL-030, BR-SAL-031, BR-APR-005 |
| UC-SAL-006 | See the receivables aged by customer | `GET /api/v1/receivables` | `sale.read` | BR-SAL-004, BR-SAL-021, BR-SAL-022, BR-CLI-005, BR-PRL-034, BR-APR-005 |
| UC-SAL-025 | See a customer's statement of account | `GET /api/v1/customers/{id}/account-statement` | `sale.read` + `receipt.read` | BR-SAL-032, BR-SAL-021, BR-CLI-005, BR-PRL-034, BR-APR-005 |
| UC-SAL-026 | List customer advances | `GET /api/v1/customer-advances` | `sale.read` | BR-SAL-033, BR-SAL-034, BR-APR-005 |
| UC-SAL-027 | List customer notes (15c) | `GET /api/v1/customer-notes` | `receipt.read` | BR-SAL-036, BR-APR-005 |
| UC-SAL-028 | See a customer note (15c) | `GET /api/v1/customer-notes/{id}` | `receipt.read` | BR-SAL-036, BR-SAL-037, BR-APR-005 |
| UC-SAL-029 | Request a customer note, or a returned cheque's fee (15c) | `POST /api/v1/customer-notes` | `customer_note.create` | BR-SAL-036, BR-SAL-037, BR-NUM-002, BR-CLI-007 |
| UC-SAL-030 | Approve a customer note (15c) | `POST /api/v1/customer-notes/{id}/approve` | `customer_note.approve` | BR-SAL-036, BR-APR-002, BR-JRN-016 |
| UC-SAL-031 | Reject a customer note (15c) | `POST /api/v1/customer-notes/{id}/reject` | `customer_note.approve` | BR-SAL-036, BR-APR-002 |
| UC-SAL-032 | Withdraw a customer note (15c) | `POST /api/v1/customer-notes/{id}/withdraw` | `customer_note.create` | BR-SAL-036 |
| UC-SAL-033 | Void a customer note (15c) | `POST /api/v1/customer-notes/{id}/void` | `customer_note.approve` | BR-SAL-036, BR-APR-007, BR-JRN-019 |
| UC-SAL-034 | List the sales' fiscal notes (15d) | `GET /api/v1/sale-notes` | `sale.read` | BR-SAL-038, BR-APR-005 |
| UC-SAL-035 | See a sale's fiscal note (15d) | `GET /api/v1/sale-notes/{id}` | `sale.read` | BR-SAL-038, BR-APR-005 |
| UC-SAL-036 | Request a credit note on a sale (15d) | `POST /api/v1/sale-notes/credit` | `sale_note.create` | BR-SAL-002, BR-SAL-033, BR-SAL-038, BR-SAL-040, BR-SAL-044, BR-TAX-003, BR-NUM-002 |
| UC-SAL-037 | Request a debit note on a sale (15d stage 5, built) | `POST /api/v1/sale-notes/debit` | `sale_note.create` | BR-SAL-002, BR-SAL-038, BR-SAL-041 |
| UC-SAL-038 | Authorise a sale's note (15d) | `POST /api/v1/sale-notes/{id}/authorize` | `sale_note.authorize` | BR-SAL-002, BR-SAL-038, BR-SAL-040, BR-APR-002, BR-JRN-016 |
| UC-SAL-039 | Reject a sale's note (15d) | `POST /api/v1/sale-notes/{id}/reject` | `sale_note.authorize` | BR-SAL-002, BR-APR-002 |
| UC-SAL-040 | Withdraw a sale's note (15d) | `POST /api/v1/sale-notes/{id}/withdraw` | `sale_note.create` | BR-SAL-002 |
| UC-SAL-041 | Cancel a sale's note within its month (15d) | `POST /api/v1/sale-notes/{id}/void` | `sale.void` | BR-SAL-043, BR-APR-007, BR-JRN-019 |
| UC-SAL-046 | See a contract's sales (21b) | `GET /api/v1/customer-contracts/{id}/sales` | `sale.read` | BR-BIL-012, BR-APR-005 |
| UC-SAL-047 | See the payroll instalments (20f) | `GET /api/v1/payroll-instalments` | `sale.read` | BR-PRL-034, BR-CLI-005, BR-APR-005 |

### Commercial manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-048 | Set a sale's payroll instalment plan (20f) | `PUT /api/v1/sales/{id}/payroll-plan` | `customer.approve` | BR-PRL-034, BR-PRL-014, BR-APR-005 |

### Receipts reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-007 | List receipts | `GET /api/v1/receipts` | `receipt.read` | BR-SAL-022, BR-APR-005 |
| UC-SAL-008 | See a receipt | `GET /api/v1/receipts/{id}` | `receipt.read` | BR-SAL-017, BR-SAL-022, BR-APR-005 |

### Books reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-005 | Sales book of a month | `GET /api/v1/reports/sales-book` | `report.read` | BR-REP-002, BR-INT-001, BR-SAL-011, BR-APR-005 |

### Price-change reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-013 | List the price changes at sale (12d) | `GET /api/v1/sale-price-changes` | `price_override.read` | BR-SAL-023, BR-AUTH-011, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**Money and quantities** are integer cents and thousandths (ADR-0005), also on the wire. The figures, in order:

1. A line's `amount` is `quantity × unitPrice / 1000`, rounded half up.
2. The `subtotal` is the sum of the amounts, and the header `discount` is 0 to the subtotal.
3. A line's `discount` is round half up(`discount × amount / subtotal`). The difference between their sum and the header discount goes on the line with the largest amount (the first of equals); no line's discount goes above its amount (BR-SAL-006).
4. A line's net is `amount − discount`. Its `base` is round half up(`net × 10 000 / (10 000 + vatRate)`) and its `vat` the rest. For an exempt customer `base = net` and `vat = 0` (BR-SAL-005, BR-SAL-007).
5. `total = subtotal − discount`, the sum of the nets. `base`, `vat`, `goodsBase` (the `PRODUCTO` lines) and `servicesBase` (the `SERVICIO` lines) are sums.
6. **Slice 14f stage 3** (BR-SAL-034): a sale applying advances shares `advanceApplied` (the applications' sum, IVA included) over the lines' nets after the discount as step 3 shares the discount (each line's `advanceShare`), and the applied base (the applications' bases) over those shares the same way (`advance_base`, stored); a line's net is then `amount − discount − advanceShare` and `total = subtotal − discount − advanceApplied`. An application's base is round half up(`amount × the advance's base / its total`), kept between `amount −` the advance's IVA still unapplied and the advance's base still unapplied, so the last application takes what is left; its IVA is the rest. An advance's one line (`ANTICIPO`) is `amount`, quantity 1, its price the amount, and counts in `servicesBase` (provisional, a-63).

**The balance of a sale** is its total less its collections. In 7b-1, before collections exist, a live `CREDITO` sale's balance is its total, and a `CONTADO` or `ANULADA` sale's is 0. **7b-2** (designed and built 2026-11-25): a live `CREDITO` sale's balance is its total less the applications of its `CONTABILIZADO` receipts, computed on each read and never stored (BR-SAL-017; "Entities", "The receipts"); a `CONTADO` or `ANULADA` sale's stays 0. A live credit sale whose balance is 0 reads "Pagada" in the web, beside its FEL state; there is no new status (the prototype has none). "Con saldo" (`open`, UC-SAL-001) means a live credit sale with a balance above 0.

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
| `receiver` | `{ nit, name, idKind }`: the DTE's receiver as issued; `idKind` `NIT`, `CUI` (T-AR stage 2) or `CF`. The list and the page show "CUI" before a CUI |
| `saleDate`, `dueDate`, `stockDate` | ISO dates |
| `branch`, `costCenter`, `businessLine`, `project` | `{ id, code, name, active }`; each but `branch` `null` when not set |
| `condition` | `CONTADO`, `CREDITO` |
| `receivedIn` | For a cash sale: `{ kind: "CASH" }`, from 7d `{ kind: "CARD" }`, or `{ kind: "BANK_ACCOUNT", bankAccount: { id, name, bankName } }`, since slice 15b stage 3 `{ kind: "MIXED", cashAmount, cardAmount }` (BR-POS-012); `null` on credit. `bankAccount` only for a session holding `bank.read` (the user's decision 2026-11-25): without it a bank sale answers `{ kind: "BANK_ACCOUNT" }` and the web shows "Banco" without the account (TC-SAL-002-05) |
| `paymentReference` | Since slice 15b stage 2 (BR-POS-011): the card voucher's authorisation or the transfer's reference of a `CARD`, `BANK_ACCOUNT` or (stage 3) `MIXED` sale; `null` for the others and for the sales issued before |
| `vatExempt`, `exemptionDocument`, `vatRate` | Boolean; text or `null`; basis points (1200) |
| `currency` | `GTQ` |
| `subtotal`, `discount`, `total`, `base`, `vat`, `goodsBase`, `servicesBase`, `balance` | Cents |
| `lineCount`, `notes` | 1 to 50; text or `null` |
| `fel` | `{ uuid, series, number, certifiedAt, rejectCode, cancelRefusalCode, cancelledAt }`: each `null` until the state sets it |
| `entry`, `costEntry` | `{ id, number, status }` (from `Postings.states`); `costEntry` `null` for a sale without cost |
| `reversal`, `costReversal` | `{ id, number }` once reversed, else `null` |
| `issuedBy` | `{ id, name }` |
| `cashSession`, `cashTendered`, `change` | 7d: `{ id, number }` of the session that counts a `CASH` or `CARD` sale, else `null`; the cash tendered (cents) or `null`; `cashTendered − total` or `null` (computed, never stored; BR-POS-003). Tested under UC-POS-002 (TC-POS-002-07) |
| `quote` | Revision 15a: `{ id, number }` of the quote the sale converts (BR-SAL-031), else `null`; the sale's page links to it (tested in TC-SAL-003-42) |
| `kind`, `advanceApplied`, `advanceBalance`, `advanceApplications` | Slice 14f stage 3 (BR-SAL-033, BR-SAL-034): `VENTA` or `ANTICIPO`; the applied sum (cents, 0 when none); an advance's balance (its total less its live applications, 0 once voided; absent on a `VENTA`); the detail's applications: on a sale the advances it applies `[{ saleId, number, saleDate, status, amount, base, vat }]`, on an advance the sales that applied it (live and voided, each with its status). Each line of the detail also carries `advanceShare` |
| `voidReason`, `voidRequestedAt`, `voidRequestedBy`, `voidedAt`, `voidedBy` | `voidRequestedBy` and `voidedBy` `{ id, name }` (`voidedBy` `null` for a rejection by the worker); `null` until set |

The list's items carry this shape. The detail (UC-SAL-002) adds `lines`, `[{ lineNo, product: { id, code, name, unit, kind, active }, description, quantity, listPrice, unitPrice, amount, discount, base, vat, cost }]` in `lineNo` order. `cost` is `null` without `stock_cost.read` (as the stock's values, UC-INV-001) and for a `SERVICIO`. **7b-2:** the detail also adds `receipts`, `[{ id, number, status, receiptDate, form, reference, amount }]`: the receipts applied to the sale in any status, newest receipt date first (then number), `amount` the part applied to this sale; `null` when the session does not hold `receipt.read` (the sales profiles see the balance, not the receipts; the pattern of UC-PAY-002's `payments`), `[]` when there are none.

**The choices of the issue page** come from the readers' own endpoints:

- customers from `GET /api/v1/customers?status=ACTIVO` (UC-CLI-001, `customer.read`);
- branches, cost centres, business lines and projects from UC-DIM-001 (`dimension.read`);
- products and their tiers from UC-INV-001 (`product.read`), their stock from UC-INV-002 (`stock.read`, only a hint);
- bank accounts from UC-TRE-001 (`bank.read`);
- the system accounts for the preview from UC-COA-006 (`account.read`).

`VENTAS_AUX` and `CONTADOR` hold `customer.read`, `dimension.read`, `account.read`, `product.read` and `stock.read` (`VENTAS_AUX` the last two since the user's decision of 2026-11-25, `PERMISSIONS.md`, "Seeded profiles"); neither holds `bank.read`. So their cash sales go to the cash account only: without `bank.read` "Recibido en" offers "Caja" only, and the server refuses a cash sale received on a bank account from a session without it (E17, the user's decision of 2026-11-25). Without `product.read` the page cannot pick products.

### UC-SAL-001: List sales

**Goal:** The user finds a sale, or the sales of a customer, or those waiting for the certifier.

**Description:** Returns the company's sales, newest sale date first, with filters by customer, status, FEL state, condition, branch, dates and a search. The screen "Facturas de venta" shows the table; the customer's page lists its latest ten (UC-CLI-002, 7b-1). The filter `felStatus=PENDIENTE` shows what still waits for the certifier. **7b-2** (designed and built 2026-11-25): each item's `balance` is its total less its receipts (BR-SAL-017), and a filter `open` ("Con saldo") keeps the live credit sales with a balance above 0; the receipt page reads a customer's open sales with it (`customerId`, `open=true`, `sort=dueDate`; UC-SAL-009), and a row of "Cuentas por cobrar" opens the list so filtered (UC-SAL-006). The table shows "Pagada" on a live credit sale whose balance is 0. Its test cases are UC-SAL-009's (TC-SAL-009-21).

**Slice 19c** (built 2026-12-09): a sale of fixed assets (`assetSale`) is listed like any other, with the flag in the row; its lines name assets, not products, so a filter by product (`productId`) never finds it.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Ventas, Facturas de venta; filters or searches; or "Ver todas las facturas" on a customer's page |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-010, BR-SAL-017, BR-SAL-031, BR-APR-005

**Prototype:** `VISTAS.ventas` (the wrapper L11081 over L3120), `tablaVentas` L3377. Deliberate differences: the parity table "Facturación y Ventas".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Facturas de venta" |
| 2 | Web | Sends `GET /api/v1/sales` |
| 3 | System | Validates the parameters; reads the tenant's sales with the filters under RLS, ordered, one page plus one row, with the customers' codes and names (`Customers.find`), the branches' and the entries' numbers (`Postings.states`, one call for the page), and a cash sale's bank account only for `bank.read` |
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
| 1 | System | Answers `400 QUERY_PARAM_INVALID` with `params.param` for: an unknown parameter; a `status`, `felStatus` or `condition` outside its values; a `customerId` or `branchId` that is not a UUID; a `from` or `to` that is not a date, or `from` after `to`; `q` over 50 characters; 7b-2: `open` that is not `true` or `false`. A sort field outside the whitelist answers `400 SORT_FIELD_INVALID`, and a `size` above 200 `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `customerId`, `status`, `felStatus` (both repeatable), `condition`, `branchId`, `from` and `to` (the sale date, inclusive), `q`; they are kept in the URL |
| 2 | System | Keeps the sales matching all of them. `q` matches the VTA number, the DTE's number or the receiver's name anywhere, ignoring case and accents, and the receiver's NIT when `q` normalises to one. An id of another tenant matches nothing |

**A2: Con saldo** (at Step 2) (BR-SAL-017), 7b-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `open=true` (the chip "Con saldo"), alone or with the other filters |
| 2 | System | Keeps the `EMITIDA` `CREDITO` sales whose balance is above 0, in any FEL state (a sale pending certification has a balance but cannot be collected yet: the receipt page shows it disabled with its state); `open=false` keeps the others |

#### API Endpoint

`GET /api/v1/sales`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200).

- **Filter whitelist:** `customerId`, `status` (repeatable), `felStatus` (repeatable), `condition`, `branchId`, `from` and `to` (sale date; no default: all dates), `q` (at most 50 characters); 7b-2: `open` (`true` or `false`); revision 15a: `quoteId` (the sales that name a quote, any status; tested in TC-SAL-003-42).
- **7b-2:** `balance` is computed per row of the page through `receipt_application_sale_idx`; `open` with `customerId` and `sort=dueDate` reads `sale_credit_customer_idx` (with the default sort, `sale_customer_idx`), alone a scan of the tenant's sales by date (plans with the migration `sal_receipt`).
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

**Description:** Returns the sale with its lines, totals, balance and due date, its FEL data, its entries (numbers and states) and, once reversed, the reversals, the reason and who voided it. The page shows the header, the receiver and the DTE (authorisation, series, number, certification date), and the lines: Producto, Descripción, Cantidad, Precio unitario, Importe, Descuento, Base, IVA, and Costo with `stock_cost.read`. Then the totals (Subtotal, Descuento, Base, IVA, Total; "Bienes" and "Servicios" under the base) and "Saldo" and "Vence" on credit. It links to each entry (with `journal.read`, UC-JRN-003) and to the customer (with `customer.read`, UC-CLI-002). "Anular venta" is offered for a user with `sale.void` while the sale is `CERTIFICADO` and today is within its cancellation window (UC-SAL-004). **7b-2** (designed and built 2026-11-25): "Saldo" is the total less the sale's receipts (BR-SAL-017), "Pagada" when it is 0; for a user with `receipt.read`, a section "Cobros" lists the receipts applied to the sale (Número, Fecha, Forma, Referencia, Monto aplicado, Estado; each a link to UC-SAL-008; "Sin cobros." when none), and "Registrar cobro" opens `/ventas/cobros/nuevo?cliente={customerId}&venta={id}` with this sale's balance prefilled for a user with `receipt.create` while it is `CERTIFICADO` with a balance; "Anular venta" is disabled with "Tiene cobros aplicados: anúlelos primero." while a posted receipt applies (UC-SAL-004 E6). Its test cases are UC-SAL-009's (TC-SAL-009-01, TC-SAL-009-21). **12d** (built 2026-12-07, stage 3): a line sold off its list price shows its list price beside the unit price and "Autorizado por {supervisor}" with the reason and the time (`priceAuthorization`), and a discount its kind ("Descuento de asociado" with the rate, or "Descuento autorizado por {supervisor}" with the reason, `discountAuthorization`); the supervisor's name is read through `auth.api.CoSignatures.find` and `ActorDirectory`.

**Slice 19c** (built 2026-12-09): the page of a sale of fixed assets (`assetSale` true) shows, for each line, the asset (`fixedAsset`: `id`, `code`, `description`) where a product would be, `product` absent; quantity 1, list price equal to the price, no discount, no cost. Its summary says so: "Venta de activos fijos", with the disposal entry's number among the entries of the asset's movement (UC-AST-013). The sale's void shows the asset back (UC-SAL-004).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a sale from the list, from a customer's page, from its entries (UC-JRN-003, for `sale.read`) or from the book; 7b-2: from a receipt's page (UC-SAL-008) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-005, BR-SAL-010, BR-SAL-017, BR-SAL-023, BR-SAL-024, BR-SAL-031, BR-SAL-033, BR-SAL-034, BR-APR-005

**Prototype:** `verVenta` L3115. Deliberate differences: the parity table "Facturación y Ventas".

**Counts:** none.

**Slice 14f stage 3** (2026-12-11, BR-SAL-033, BR-SAL-034): the page shows the sale's `kind`; a sale applying advances "Anticipos aplicados" (each advance's number, date, amount, base and IVA) and its lines' advance share; an advance its balance and the sales that applied it, each with its status. Tested by TC-SAL-003-77 and TC-SAL-003-78.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a sale |
| 2 | Web | Sends `GET /api/v1/sales/{id}` |
| 3 | System | Reads the sale under RLS with its lines and their products, the customer, the bank account (when cash on one, and only for `bank.read`), the branch and dimensions, the entries' and reversals' numbers (`Postings.states`), the names of who issued, asked the void and voided it, and the cancellation deadline (`SalesParameters.dteCancellationDeadline`); 7b-2: its receipts' applications through `receipt_application_sale_idx` (the balance, and `receipts` with `receipt.read`) |
| 4 | System | Answers `200` with the sale's shape plus `lines` and `voidableUntil` (ISO date, `null` unless `CERTIFICADO`), and `ETag` |
| 5 | Web | Shows the page; the state's tag and its note ("Pendiente de certificar: la factura se envió al certificador y se reintentará automáticamente."; "Anulación pendiente: …"); "Anular venta" follows the state, the window and the user's permissions (the API decides), disabled with the reason for its issuer (BR-APR-007, UC-SAL-004 E15) and while a posted receipt applies (E6) |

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

**A3: The ticket** (at Step 5) (slice 15b stage 6, D9; V231's `FacturaTienda`)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Imprimir ticket" |
| 2 | Web | Reads the company's legal name and NIT once (UC-ORG-001; a refusal keeps the company's name in the system), puts the ticket in the page and opens the browser's print: on paper only the ticket (the screen is `.no-print`, the ticket `.print-only`), letter portrait as every print (patterns.md, "Print"): the company, its NIT and the branch; "Factura electrónica" with the DTE's series, number, authorisation and certification (or "Pendiente de certificación"), "ANULADA" for a voided sale (`status` `ANULADA`, a rejected one too, whose DTE line reads "Rechazada por el certificador"); the sale's number and date, the cash session, who attended and the receiver; the lines (quantity, description with the unit price, amount); subtotal, discount, IVA and total; "Forma de pago" (Caja with the cash received and the change, card or bank with the reference, a mixed sale's two parts, or "Crédito, vence el …"). From the sale's own answer: no request of its own besides the company's profile. The ticket leaves the page when the print dialog closes (`afterprint`), so the browser's own print shows the page again |

#### API Endpoint

`GET /api/v1/sales/{id}`: synchronous. Answers the sale's shape plus `lines` and `voidableUntil`, and from 7b-2 `receipts` (`null` without `receipt.read`); 12d: `discountKind`, `associateRate`, (stage 5) `discountSegment`, `segmentRate`, `discountAuthorization` and each line's `priceAuthorization` (`{ cosigner { id, name }, reason, authorizedAt }` or `null`; the list, UC-SAL-001, carries `discountKind`, `associateRate`, `discountSegment` and `segmentRate`, its authorisations `null`). `ETag` is the version (a receipt does not change the sale's version: the sale's row is not written).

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
| TC-SAL-002-05 | The bank account only for `bank.read` (2026-11-25) | A cash sale received on a bank account; the accountant (`bank.read`) and the auditor (`sale.read` only) | `GET /sales/{id}` and `GET /sales` as each | `200` each | The accountant's answers name `receivedIn.bankAccount` (id and name), the auditor's carry `receivedIn.kind` `BANK_ACCOUNT` and no `bankAccount` key, on the page and in the list | api |
| TC-SAL-002-06 | Who authorised the prices and the discount (12d; with TC-SAL-003-35, in `integrations`) | A sale with two lines off their list prices and a manual discount, each co-signed | `GET /sales/{id}` | `200` | Each line's and the discount's authorisation with the supervisor (not the seller), the reason and the time | api |
| TC-SAL-002-07 | The ticket (A3) | A card sale the seeded cashier issues at the counter in an open session | On its page "Imprimir ticket" (the browser's print replaced) | The print runs once; in the print media the ticket alone, with the DTE's series and number, the receiver, the total, "Tarjeta" and the voucher's reference | No ticket in the page before the click | e2e |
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

**7d** (built 2026-11-26, `UseCase-POS.md`; its test cases are UC-POS-003's, TC-POS-003-05 to TC-POS-003-11): a cash sale received in Caja (`CASH`) or by card (`CARD`, new) needs the issuer's open cash session at the sale's branch and is stored with it and counted in it (BR-POS-004, E18); a card sale debits the `CARD_RECEIVABLES` role's account (BR-POS-003, A11); a cash sale in Caja may carry the cash tendered (`cashTendered`, at least the total; the answer gives the `change`). The counter "Punto de venta" issues through this use case (A11).

**Slice 19c, a sale of fixed assets** (stage 2 built 2026-12-09, the user's decisions of 2026-12-09; BR-AST-017, A14): a back-office invoice whose lines name assets (`fixedAssetId` and `unitPrice`, one unit each), at the price an approved `VENTA` authorisation allows or above it (UC-AST-011, UC-AST-013). It is exempt from the segment rules (BR-SAL-024) and from the cash sessions (BR-POS-004): never a discount, INSTITUCIONAL included, never bound to a session, a SOCIO on credit included; no quote, no co-signature, never by cash or by card. The sale and the disposal commit in one transaction (`sales.api.FixedAssetSales`: `prepare` before the number, `sold` after the lines) and the asset becomes `VENDIDO`.

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Nueva factura" on the list, or "Facturar" on an `ACTIVO` customer's row or page (the page with the customer chosen); fills it; "Emitir factura"; confirms |

**Preconditions:**

- Permissions `sale.read` and `sale.create`, and for the pickers those named above; `bank.read` for a cash sale received on a bank account (E17).
- 7d: for a cash sale in Caja, by card or (since slice 15b stage 3) mixed, the issuer's open cash session at the branch (UC-POS-003).
- A certifier configured (BR-INT-006).
- An open accounting period for the sale date.
- The system roles the posting needs name an account: `SALES`; `RECEIVABLES` on credit, `CASH` for cash in "Caja" or (7d) `CARD_RECEIVABLES` by card; `VAT_DEBIT` with IVA; `COST_OF_SALES` and `INVENTORY` with a product line.

**Postconditions (Success):**

- A sale `EMITIDA` with its number, lines, totals, due date and stock date. Its `felStatus` is `CERTIFICADO` once the certifier answered within the request, else `PENDIENTE` with an open `CERTIFY` outbox row, or `RECHAZADO` with the sale `ANULADA` (A2).
- Its sale entry `POSTED` (origin `SALES`, type `VE`, document `SALE`, purpose `MAIN`, the next `VE` number of the sale date's year, `reference` the VTA number), and with a product line of cost above 0 its cost entry (purpose `COST`).
- A `VENTA` stock movement per `PRODUCTO` line.
- On credit, `customer_balance` raised by the total.
- An `audit_event` `sale.issue` (INFO) with: the number; the customer's code; the receiver's NIT (or CUI) and its kind (`receiverIdKind`, T-AR); the sale date; the condition; the total, discount, base and IVA; the number of lines; the branch's and the dimensions' codes; the bank account (or `CASH`); the entries' numbers. The lines are summarised, not copied.
- Then `sale.certify` (INFO, with the DTE's UUID, series and number) or `sale.reject` (WARNING, with the certifier's code), and the ledger's `journal_entry.post` for each entry.

**Rules:** BR-SAL-031, BR-SAL-033, BR-SAL-034, BR-SAL-004, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-SAL-008, BR-SAL-010, BR-SAL-011, BR-SAL-013, BR-SAL-014, BR-INV-017, BR-SAL-015, BR-SAL-016, BR-POS-003, BR-POS-004, BR-POS-011, BR-POS-012, BR-INT-001, BR-INT-006, BR-TAX-001, BR-TAX-004, BR-CLI-001, BR-CLI-005, BR-CLI-007, BR-CLI-009, BR-CLI-012, BR-INV-002, BR-INV-003, BR-INV-006, BR-INV-009, BR-INV-010, BR-INV-013, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-NUM-002, BR-APR-005, BR-BIL-012, BR-PRL-034

**Prototype:** `VISTAS.pos` L1421 with its wrappers L3874, L7002, L7219, and `cobrar` L7221 → `registrarVenta29` L7006 (bound at L7007); `precioAplicable` L902-909. Deliberate differences: the parity table "Nueva venta".

**Revision 12b (designed 2026-12-02, review 4j; BR-SAL-014, BR-SAL-015, BR-INV-015 and BR-DIM-002 as revised):** each line's credit goes to the customer's own sales account, else its item's effective sales account (its own, else its nearest node's), else the `SALES` role's (D3; since T-PRICE stage 4 the item's first, with a node's account for the sale's branch before the node's own, then the customer's, then the role's: D3 narrowed by R-21 b, step 7); the cost entry has, for each product line with a cost above 0, a debit to its item's effective cost account and a credit of the same value to the inventory account fixed on its product (the account its stock was posted to), one pair per line instead of one summed credit. The lines that name an item (its credit, its cost debit, its inventory credit) carry the item's effective business line (its own, else its nearest node's) when it has an active one (BR-DIM-002), else the sale's; the debit of the total and the IVA keep the sale's dimensions. The item accounts are read at step 7 through `inventory.api.ItemAccounts.posting` (sales, cost and business line follow the item at each posting, so they are read plainly); the inventory account is read after step 10, under the products' locks `StockEntries.saleOut` takes, from the product (fixed by the movement when it was not). At commit the database proves that each credit of the cost entry is on its product's fixed account (`sale_entry_agrees`, through inventory's `product_inventory_account`). E10 names `SALES` only when neither the customer nor the item names a sales account, and `COST_OF_SALES` or `INVENTORY` only for a product line whose item names none. A void (UC-SAL-004) mirrors both entries, so it is unchanged. The page's required-dimension check (step 1) counts the accounts the items name (UC-SAL-003 web, slice 12b).

**Volume plan (T-PRICE stage 4, measured 2026-12-08):** step 7's read of the items' accounts (`ItemAccounts.posting`, `JdbcItemAccounts`) gained three left joins on `item_class_branch_account` (one per level of the node, each by its whole primary key `(tenant_id, node_id, branch_id)`), with no new index. `EXPLAIN (ANALYZE, BUFFERS)` as `bba_app` under RLS, on a seeded e2e database (PostgreSQL 18.6; the demo company: 2,575 products, 164 nodes), for a sale of 20 products (10 under the Souvenirs class, whose branch row applies through the grandparent, 10 under Abarrotes) at branch 0201: before the first `ANALYZE` (9 branch rows for the company) 0.9 ms, 296 buffers, each branch join a primary-key scan on `(tenant_id, branch_id)` with the node as a join filter; after it 1.9 ms warm, 98 buffers (product by its primary key, each branch join one scan materialised for the 20 rows); with every node naming an account at every branch the class names (1,476 rows, inserted and rolled back) 3.4 ms, 272 buffers, each branch join a primary-key lookup of 20 loops. Each shape follows the statistics and each is bounded by the nodes one branch names (at most one row per node); planning took 1.4 to 20 ms (80 ms once, cold) against 1 to 3.4 ms of execution, once per sale. No index was added: the primary key serves the three joins. The read without a branch (a purchase's `fixInventory`, an opening's `fixOpening`) matches no branch row. Reviewed by the db-reviewer.

**Revision 12a-2 (designed 2026-12-03, review 4k; built 2026-12-03, stage 2):** each line's product must be available for sale (BR-INV-017), at the counter too: checked at step 5 and again under the lock the sale takes on it, a service's at step 4 (`Products.shareServices`) and a good's at step 10 (`StockEntries.saleOut`), E20. The issue page and the counter offer only products for sale (UC-INV-001's `sellable=true`).

**Revision 12d (the user's approved list of 2026-12-07; built 2026-12-07, stage 3; BR-SAL-023, BR-SAL-024, BR-SAL-006 as revised, BR-AUTH-011):** each line's list price is its price at the sale's branch (`Products.salePrices`, BR-INV-024), and its unit price when none is sent (A9). A line whose unit price differs from it names a supervisor's co-signature (`lines[n].priceCosignatureId`), and a manual discount above 0 names one for the sale (`discountCosignatureId`), each asked by the seller through UC-AUTH-015 just before; without one E21, and a proof not usable E22 or E23. The proofs are consumed at step 8, before the number is taken, and come back unused if the transaction rolls back. A sale counted in a cash session whose customer is an associate takes the associate discount at the company's rate (A12; since T-PRICE stage 5 the segment's, see below). `discountKind` (`NONE`, `MANUAL`, `ASSOCIATE`) and `associateRate` are stored and answered; the audit `sale.issue` gains `discountKind`, `associateRate` and `cosignedLines`.

**Revision T-PRICE stage 5 (the user's answers of 2026-12-08; BR-SAL-024, BR-SAL-006, BR-POS-004 as revised):** the associate discount becomes the discount of the customer's segment (A12). `discountKind` gains `SEGMENT`, answered with `discountSegment` (`SOCIO`, `EMPLEADO` or `INSTITUCIONAL`) and `segmentRate`; `ASSOCIATE` stays on the sales issued before, with its `associateRate`; the audit `sale.issue` gains `discountSegment` and `segmentRate`. A credit sale to a SOCIO is counted in its issuer's open cash session whatever its discount (E18 as revised; `cash.operate` is checked after E6). The decision is one function of the server, `segmentDiscountOf` (`SegmentDiscount.kt`): the customer's segment, whether the sale is counted in a session, and the rate in force (UC-INV-027); a rate of 0 takes none (Claude's choice, BR-SAL-024). No posting changes. The below-cost warning is not a sale's (BR-INV-026: only when a price is set).

**Slice 14f stage 3** (2026-12-11, BR-SAL-033, BR-SAL-034, BR-SAL-005 as widened, conflict #20; a-63 a provisional): a customer's advance is a sale of kind `ANTICIPO` with its own invoice (A18), and a later sale of the customer may apply its balance, its invoice being for what is left (A19, E29, E30). Tested by TC-SAL-003-77..81.

**Lock order:** as "Entities", "Lock order", "Issue".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva factura" (`/ventas/nueva`). Fills: Cliente ("Consumidor Final" by default; the info line shows NIT, credit days, limit, balance and available, and "Exento de IVA" with its constancia), Fecha (today), Sucursal (proposed by BR-SAL-016), Condición (Crédito when the customer has credit, else Contado; Crédito disabled for a customer without credit), "Recibido en" for cash (Caja, or an active bank account; 7d: also "Tarjeta", and "Caja" and "Tarjeta" only for a user with `cash.operate`, with the branch of the user's open session proposed and "Abrir caja" when there is none, E18), Centro de costo, Línea de negocio and Proyecto (each the customer's default, else the sales account's default, the customer's own sales account or the `SALES` role's, UC-COA-004, for who may read the chart; editable; still required when an account of the postings requires it and neither gives one; the user's decision 2026-11-25), and lines (Producto, Descripción, Cantidad 1, Precio unitario with the tier price, Importe, Descuento, Base, IVA). Then Descuento (Q), Observaciones, the totals and the preview of the entries. The consumer final's notice of the Q2,500.00 limit is shown; for an exempt customer whose exemption ended before the sale's date, a warning that the issue will be refused (E8). Clicks "Emitir factura"; the confirmation says the invoice posts at once and is sent to the certifier; confirms |
| 2 | Web | Sends `POST /api/v1/sales` with the body and an `Idempotency-Key` |
| 3 | System | Checks a certifier is configured (E4); validates the body (types, limits, codes, unknown fields refused; the sale date not after today in Guatemala, not before 2026-01-01, not before today less `SalesParameters.dteEmissionBackDays`, BR-SAL-008; the discount at most the subtotal, BR-SAL-006) |
| 4 | System | In one transaction: (revision 15a) with `quoteId`, first locks the quote `FOR NO KEY UPDATE` and checks it (E24, E25, BR-SAL-031; A13); then locks the customer (`Customers.lock` on credit, `Customers.share` for cash) before inserting anything that references it. Checks it is the company's and `ACTIVO` (BR-CLI-001; the consumer final always is, BR-CLI-007). On credit: credit enabled (E6). With an exemption: its validity on or after the sale date (E8). Sets the receiver (the customer's NIT and legal name, or `CF` and "Consumidor Final") |
| 5 | System | Reads the branch, the cost centre, the business line and the project `FOR SHARE` (active values of the company). Checks each line's product is active (BR-INV-010). Takes the tier price of each line (`Products.tierPrices`, BR-INV-006) as its `listPrice`, and as its unit price when none was sent (12d: the price at the branch, `Products.salePrices`, BR-INV-024; then each line off its list price needs its co-signature and a manual discount its own, E21; a sale to a customer whose segment has a discount, A12). Reads the IVA rate of the sale date (`TaxRates.vatRateBp`, BR-TAX-001) and computes each line's amount, discount, base and IVA and the totals (BR-SAL-005, BR-SAL-006). **7d:** for a cash sale in Caja or by card (and, since T-PRICE stage 5, a credit sale to a SOCIO), reads the issuer's open cash session at the branch `FOR SHARE` (`cash_session_open_key`), else E18 (BR-POS-004); with `cashTendered`, checks it is at least the total (E2) |
| 6 | System | For the consumer final, checks the total is below `SalesParameters.finalConsumerLimit(saleDate)` (E9, BR-TAX-004). On credit, checks the customer's stored balance (`customer_balance`, read under its lock; pending sales count, BR-SAL-011) plus the total is not above its credit limit (E7, BR-SAL-004), and sets the due date to the sale date plus its credit days. For cash the due date is the sale date |
| 7 | System | Resolves the accounts (BR-SAL-014, BR-SAL-015):<br>- the debit: on credit the customer's own receivables account or else the `RECEIVABLES` role's; for cash the bank account's ledger account (read, then locked as "Lock order" says, active and in GTQ, BR-TRE-008), (7d) by card the `CARD_RECEIVABLES` role's (BR-POS-003), or else the `CASH` role's;<br>- the sales credit: the customer's own sales account or else the `SALES` role's (from slice 12b: else the line's item's, before the role's; since T-PRICE stage 4, R-21 b, the item's first: its own, else, walking up from its nearest node, the node's account for the sale's branch, else the node's own; then the customer's own; then the role's);<br>- the IVA credit: the customer's own IVA debit account (only the role's own, BR-CLI-012) or else the `VAT_DEBIT` role's, when the IVA is above 0;<br>- with a product line, the `COST_OF_SALES` and `INVENTORY` roles' (`SystemAccounts.accountFor`).<br>Tests the customer's own accounts the posting uses against BR-CLI-012 (`partners.api.CustomerAccounts`), the IVA debit one first (E11) |
| 8 | System | **12d:** consumes the co-signatures the sale names (`CoSignatures.consume`, the discount's as line 0, then each line's): each locked, checked unused, unexpired, asked by this user, of its purpose and bound to the sale's values (E22, E23), and marked used by the sale. Sets the stock date (today's business date in Guatemala, BR-INV-013); takes the next `VTA` number of the sale date's year (`NumberSequences.next`) |
| 9 | System | Posts the sale entry through `Postings.post` with UC-JRN-001's checks: accounts posting and active; the dimensions each line requires and their state; the period of the sale date open, under a shared lock; the next `VE` number of the year (BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001). The entry:<br>- dated the sale date; `reference` the VTA number; `concept` "Venta {VTA} · {receiver's name}", plus " · Cliente exento IVA" when exempt, cut at 200 characters;<br>- line 1 the debit of the total (for a card sale described "Cobro tarjeta pendiente de liquidación", as the prototype, since the fix round of 10a, 2026-11-27; no description for the other forms);<br>- then the credits of each sale line's base, in line order (description: the product's name); a line whose base is 0 (its net taken whole by the discount) gives no credit line;<br>- then the IVA credit, when above 0;<br>- every line carries the sale's branch, cost centre, business line and project, and nothing is filled in by the server (BR-DIM-002) |
| 10 | System | With `PRODUCTO` lines, takes their stock out through `StockEntries.saleOut`: a `VENTA` movement per line in product id order, at the branch, dated the stock date, with the document `SALE`, the sale's id and number. Each line's value is the average cost the trigger computes (BR-INV-001), and is answered as the line's `cost` |
| 11 | System | When some cost is above 0, posts the cost entry through `Postings.post`, purpose `COST`, dated the sale date, `reference` the VTA number, `concept` "Costo de venta {VTA}". One debit to the `COST_OF_SALES` role's account per product line with a cost above 0, then one credit of their sum to the `INVENTORY` role's account, each with the sale's dimensions (BR-SAL-015). From slice 12b: per product line with a cost above 0, in line order, a debit to its item's cost account and a credit to its product's fixed inventory account, with the item's business line when it has one |
| 12 | System | Inserts the sale `EMITIDA` / `PENDIENTE` with its entries and lines (on credit the balance trigger raises `customer_balance`; 7d: with `received_in`, its cash session and the cash tendered), and its `CERTIFY` outbox row. Inserts the `audit_event` `sale.issue`, and stores the answer for the `Idempotency-Key`. Commits |
| 13 | System | After the commit, claims the outbox row and calls `FelCertifier.certify` with the sale as the DTE: the issuer, the receiver, the date, the items with their quantities, prices, discounts and IVA, the totals, and the sale's id as the reference |
| 14 | System | The certifier answers `CERTIFIED`. In a short transaction: locks the sale, sets `CERTIFICADO` with the UUID, series, number and certification date and (since slice 13b) the day its DTE is booked, `book_date`: the entry's date while the entry's month is open, else today, by the posting's rule with the periods held shared (`Postings.postingDate`, BR-JRN-018), so a close waits for it and a certification after a forced close books the DTE in the current month (UC-SAL-005; the sale's guard checks it against the entry's period), marks the outbox row done, and inserts the `audit_event` `sale.certify`. Answers `201` with the sale (and its `lines`) as it now stands, `Location` and `ETag` |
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
| 1 | System | Every field error comes in one answer:<br>- `REQUIRED`: `customerId`, `saleDate`, `branchId`, `condition`, `lines`; `lines[n].productId`, `lines[n].quantity`.<br>- `INVALID_FORMAT`: a date or a UUID.<br>- `TOO_LONG`: `notes` over 500, a description over 200.<br>- `OUT_OF_RANGE`: `saleDate` after today with `params.max`, or before 2026-01-01 or the certifier's tolerance with `params.min`; `lines` empty or over 50; a `quantity` below 1 or above its limit; a `unitPrice` below 1 or above its limit (also a tier price of 0 taken by A9, with `params.min` 1); a line whose amount rounds to 0; `discount` below 0, or above the subtotal with `params.max`; a line whose amount is above 1 000 000 000 000 cents; a total of 0 on `lines`.<br>- Slice 15b stage 2 (BR-POS-011): `receivedIn.reference` `REQUIRED` for `CARD` and `BANK_ACCOUNT` (also blank), `TOO_LONG` over 30 with `params.max`, `INVALID_FORMAT` outside letters, digits, dashes, slashes and spaces, `NOT_ALLOWED_VALUE` with `CASH`.<br>- Slice 15b stage 3 (BR-POS-012): `receivedIn.cashAmount` and `receivedIn.cardAmount` `REQUIRED` for `MIXED`, `OUT_OF_RANGE` below 1 or above the amount limit, `INVALID_FORMAT` when not a whole number, `NOT_ALLOWED_VALUE` with another form; `receivedIn.bankAccountId` and `cashTendered` `NOT_ALLOWED_VALUE` with `MIXED`; `receivedIn.reference` `REQUIRED` for `MIXED` too.<br>- `NOT_ALLOWED_VALUE`: `condition` outside the two; `receivedIn` on a credit sale; `currency` other than `GTQ`; 7d: `receivedIn.kind` outside `CASH`, `CARD`, `BANK_ACCOUNT`; `cashTendered` on a credit sale or with a kind other than `CASH`; 12d: `discountCosignatureId` without a discount, `lines[n].priceCosignatureId` without a `unitPrice` or on a line at its list price (step 5); on an associate sale at the till (A12), `discount` above 0 or `discountCosignatureId` (BR-SAL-024).
- 7d: `OUT_OF_RANGE` on `cashTendered` below the total (`params.min` the total) or above 1 000 000 000 000.<br>- `UNKNOWN_FIELD`: `number`, `status`, `felStatus`, `total`, `base`, `vat`, `amount`, `dueDate`, `stockDate`, `lineNo`, `listPrice`, `cost`, or an unknown field |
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
| 1 | System | A `CREDITO` sale to a customer without credit enabled, the consumer final among them. Answers `422` with `params.customer` and (T-AR) `params.reason`: `SEGMENT` when the customer's segment buys on cash only (`EMPLEADO`, `PUBLICO`, the consumer final's; BR-CLI-013), else `NO_CREDIT` (credit off, or a limit not yet approved: a customer whose change waits is not `ACTIVO`, E5) |
| 2 | Web | "Crédito" is disabled for such a customer; the message names the segment when that is the reason |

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
| 1 | System | A role the posting needs names no account: `RECEIVABLES` on credit when the customer names none, `CASH` for cash in "Caja", (7d) `CARD_RECEIVABLES` by card, `SALES` when the customer names none (from slice 12b: and the line's item names none), `VAT_DEBIT` with IVA, `COST_OF_SALES` or `INVENTORY` with a product line (from slice 12b: one whose item names none). Answers `422` with `params.role`. A customer that names its own account while the role names none is E11 |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E11: The customer's own account cannot be posted** (at Step 7) `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` (BR-CLI-012), the carry-over of the security review of 7a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An own account of the customer that the posting would use fails BR-CLI-012. That is one of:<br>- its IVA debit account (with IVA above 0) is not the role's account itself;<br>- its receivables or sales account is not its role's account or one beside it;<br>- another system role names it;<br>- a bank account holds it;<br>- its role names no account.<br>A customer saved before a role moved may name such an account. Answers `422` with `params.field` (`receivablesAccountId`, `salesAccountId`, `vatDebitAccountId`) and `params.account` (its code) |
| 2 | Web | Says the customer's account must be corrected on the customer's page |

**E12: The posting is refused** (at Steps 9 and 11) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged:<br>- no period for the sale date (`409`);<br>- the period closed (`409`, `year` and `month`);<br>- an account inactive (`422`, its code);<br>- a line whose account requires a dimension the sale does not name (`422`, `line`), since no default is filled in (BR-DIM-002).<br>`line` is the entry's line: 1 for the debit, then the sales credits (the sale lines with a base above 0, in line order), then the IVA; for the cost entry its own lines Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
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

**E18: No open cash session** (at Step 5) `POS_SESSION_REQUIRED` (BR-POS-004), 7d (built 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A cash sale in Caja, by card or mixed (A15) from a person with no open cash session of their own at the sale's branch (none, closed or in review, at another branch, or another person's). Answers `409` with `params.branch` (its code) before any number is taken; nothing is saved. A credit sale to a customer who is not a SOCIO, and a cash sale on a bank account, need none; a credit sale to a SOCIO needs one since T-PRICE stage 5 (the user's answer of 2026-12-08, BR-POS-004), which the database also checks. Since the fix round of 7d (2026-11-26, L1), the issuer must hold `cash.operate` now, checked before the session: else `403 AUTH_FORBIDDEN` with `params.permission` `cash.operate` (a person whose permission was removed with a session still open; TC-POS-003-14) |
| 2 | Web | "Nueva factura" and the counter offer "Abrir caja" (UC-POS-003); a user without `cash.operate` cannot hold a session, so "Recibido en" offers no "Caja" nor "Tarjeta" to them |

**E19: A product's kind changed while the sale was being issued** (at Steps 4 and 10) [api] `INV_PRODUCT_KIND_CHANGED` (BR-INV-003, BR-INV-010), slice 12a stage 2b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product without history changed its kind (UC-INV-005 A3) between the sale's read and its lock: a service, shared from step 4 (`inventory.api.Products.shareServices`), is a good under the lock, or a good, locked by `StockEntries.saleOut` at step 10, is a service. Answers `409` with `params.product` (its code); nothing is saved and no number is taken by a refusal at step 4 (at step 10 the transaction rolls back, the number with it). Issuing again reads the new kind |

**E20: A product not for sale** (at Step 5, and Steps 4 and 10 under the lock) `INV_PRODUCT_NOT_FOR_SALE` (BR-INV-017) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line names a product that is not available for sale, at step 5 or, turned off between the read and the lock, under `Products.shareServices` (a service, step 4) or `StockEntries.saleOut` (a good, step 10): `422` with `params.product` (its code) and, at step 5, `params.lineNo` (the first such line; under a lock the first in product id order, without a line); nothing is saved (at step 10 the transaction rolls back, the number with it). A void or a rejection of a sale already issued returns its stock whatever the flag (UC-SAL-004) |

**E21: A price off the list or a manual discount without a co-signature** (at Step 5) `SAL_PRICE_COSIGNATURE_REQUIRED` (BR-SAL-023), 12d

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first line whose unit price differs from its list price and names no co-signature: `422` with `params.lineNo` and `params.listPrice` (the price at the branch); else a manual discount above 0 without one: `422` with `params.field` `discount`. Nothing saved |
| 2 | Web | The page asks for the supervisor's authorisation before sending (the modal "Autorización del supervisor", UC-AUTH-015), so this answer means the list price changed under it or the page was bypassed |

**E22: A co-signature that cannot be used** (at Step 8) `SAL_COSIGNATURE_INVALID` (BR-SAL-023, BR-AUTH-011), 12d

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A proof already used (`USED`), older than 5 minutes (`EXPIRED`), or given for another purpose or other values (`MISMATCH`: another product, quantity, price, customer, branch, subtotal or discount): `422` with `params.reason` and `params.lineNo` (or `params.field` `discount`). A proof of another user, of another company or none at all answers `400 VALIDATION_FAILED` with `REFERENCE_NOT_FOUND` on `lines[n].priceCosignatureId` or `discountCosignatureId` instead (BR-AUTH-011: never tells it exists). The transaction rolls back, so a proof consumed earlier in it is unused again |
| 2 | Web | "La autorización del supervisor ya no es válida": the line's authorisation is cleared and the modal opens again |

**E23: The list price moved since the co-signature** (at Step 8) `SAL_LIST_PRICE_CHANGED` (BR-SAL-023, BR-INV-024), 12d

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line's proof matches the line in everything but the list price, which a holder of `sale_price.update` changed at the branch since: `409` with `params.lineNo` and `params.listPrice` (the price now). Rolls back |
| 2 | Web | Shows the new list price on the line and asks the supervisor again |

**E24: The quote is not open** (at Step 4) `SAL_QUOTE_STATUS_INVALID` (BR-SAL-031) (revision 15a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The quote named by `quoteId` is `ANULADA`, or a live sale names it already: `409` with `params.status` (`ANULADA`, `CONVERTIDA`) and, when converted, `params.sale` (that sale's number). A `quoteId` that is not a quote of the company: `400 VALIDATION_FAILED`, `quoteId` `REFERENCE_NOT_FOUND`. The database refuses it too (`sale_quote_check_tg`, `sale_quote_live_key`) |

**E25: The quote is for another customer** (at Step 4) `SAL_QUOTE_CUSTOMER_MISMATCH` (BR-SAL-031) (revision 15a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The quote names a customer and the sale is for another: `422` with `params.customer` (the quote's customer code). The database refuses it too |

**E26: An asset the sale cannot use** (at Step 5, asset lines) `AST_SALE_NOT_AUTHORIZED`, `AST_ASSET_STATUS_INVALID`, `AST_ASSET_DEPRECIATED`, `AST_DEPRECIATION_INCOMPLETE`, `AST_SYSTEM_ACCOUNT_MISSING` (BR-AST-017, BR-AST-018, BR-AST-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `FixedAssetSales.prepare` (the depreciation's advisory lock, the assets in id order `FOR NO KEY UPDATE`, the authorisations `FOR UPDATE`) answers `409 AST_SALE_NOT_AUTHORIZED` with `params.assetId`, `params.code` and `params.reason` (`NONE`: no approved authorisation unused, in force on the sale's date and today, or the asset has one waiting; `PRICE`: the unit price is below it, with `params.minimum`), `409 AST_ASSET_STATUS_INVALID` for an asset that is not `ACTIVO` (sold, written off, pending, void), `409 AST_ASSET_DEPRECIATED` for a sale dated before a later live depreciation run, `409 AST_DEPRECIATION_INCOMPLETE` while a month waits for its depreciation, and `422 AST_SYSTEM_ACCOUNT_MISSING` for the role `ASSET_SALE_REVENUE` or `ASSET_SALE_COST`. An unknown asset, or one named twice, is a field error of its line (`REFERENCE_NOT_FOUND`, `NOT_UNIQUE`). Nothing is written, the number is not taken. Tested by TC-SAL-003-66, TC-SAL-003-67 |

**E27: A mixed sale's parts do not add up to its total** (at Step 5) `SAL_MIXED_SUM_MISMATCH` (BR-POS-012) (slice 15b stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `MIXED` sale whose `cashAmount` plus `cardAmount` is not exactly the total the server computed (the segment discount taken, BR-SAL-024), after the session is shared: `422` with `params.total`, `params.cashAmount`, `params.cardAmount` (cents); no number is taken. The database refuses it too (`sale_mixed_payment_ck`) |
| 2 | Web | The counter and "Nueva factura" compute the card part as the total less the cash typed, so they send none off unless the server's total differs from theirs (a segment rate changed since the page read it); when refused, they show "La suma de efectivo (Q {cashAmount}) y tarjeta (Q {cardAmount}) debe ser igual al total (Q {total})." with the server's figures and keep the sale as typed ("Nueva factura" also marks the cash field); the total is read again when the page is opened again |

**E28: The contract is not in force or not the customer's** (at Step 4) `SAL_CONTRACT_NOT_IN_FORCE` (BR-BIL-012) (revision 21b, designed 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `contractId` that is not a contract of the sale's customer, a customer not `INSTITUCIONAL`, a contract not in force on the sale's date, or a line's `contractLineId` that is not a line of that contract in force on that date (or with no rate on it): `422` with `params.contract` (its reference) and, for a line, `params.line` (1-based); nothing is written, the number is not taken. A `contractLineId` with no `contractId` is `400` `lines[n].contractLineId` `NOT_ALLOWED_VALUE` (E2). Tested by TC-SAL-046-03 |

**E29: Above an advance's balance** (at Step 4) `SAL_ADVANCE_ABOVE_BALANCE` (BR-SAL-034) (slice 14f stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the advances' lock, an application above its advance's balance (its total less its live applications): `422` with `params.line` (the application, 1-based), `params.advance` (its number) and `params.available` (cents); no number is taken. The database's `sale_advance_holds` refuses it too (TC-SAL-003-81) |
| 2 | Web | "Aplicar anticipo" offers each advance with its balance as the most it takes; when refused, says what is available and reads the advances again |

**E30: The advance cannot be applied** (at Step 4) `SAL_ADVANCE_NOT_APPLICABLE` (BR-SAL-033, BR-SAL-034) (slice 14f stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason`: `ADVANCE_SALE` (an advance applying advances, checked first), else, under the advances' lock, with `params.line` and `params.advance`: `OTHER_CUSTOMER` (another customer's advance), `NOT_CERTIFIED` (not `EMITIDA` and `CERTIFICADO`: pending, in cancellation or voided) or `LATER_DATE` (dated after the sale). An id that is not an advance of the company answers E3 (`REFERENCE_NOT_FOUND` on `advanceApplications[n].advanceSaleId`) |
| 2 | Web | Offers only the customer's open, certified advances dated on or before the sale (UC-SAL-026) |

**E31: The issuer of the DTE is incomplete** (before Step 4, with a real certifier configured) `SAL_FEL_ISSUER_INCOMPLETE` (BR-INT-013, BR-ORG-003) (slice 23e)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With a real certifier configured (`FelCertifier.real`; the simulated one is not), the company has no profile (`ISSUER` in `params.missing`) or the sale's branch has no active establishment (`ESTABLISHMENT`): `409`, nothing is saved, no number is taken. With the simulated certifier the sale is issued and records whatever it finds. At the issue the sale records the company's NIT, legal name, trade name, fiscal address and DTE email and the branch's establishment code, name and address (all or none of each group), so the DTE built again on each attempt is the one first recorded |
| 2 | Web | Says the DTE cannot be issued until the company's profile and the branch's establishment are complete, and where to complete them ("Perfil de la empresa", "Dimensiones") |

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
| 2 | Web | (T-AR) Besides "Nueva factura", the counter offers "Crédito" for an active associate (`SOCIO`) with credit enabled (V231's till): the body's `condition` `CREDITO` with no `receivedIn`, so the sale is counted in the cashier's open session (T-PRICE stage 5, BR-POS-004: the option needs one, `POS_SESSION_REQUIRED` otherwise), takes the SOCIO's discount (A12) and is collected by receipt (UC-SAL-009); it adds nothing to the session's cash or card figures. The counter offers no `INSTITUCIONAL` customer (a web filter, BR-CLI-013), who is invoiced on "Nueva factura" |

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

**A11: At the counter, "Punto de venta"; by card** (at Steps 1, 5 and 7) (BR-POS-003, BR-POS-004), 7d (built 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sells at the counter (`UseCase-POS.md`, "Module Overview"): the branch is the open session's, the condition Contado, the payment "Efectivo" with "Efectivo recibido" and "Vuelto", "Tarjeta", or "Transferencia" for `bank.read`; (T-AR) "Crédito" for an associate with credit, a credit sale (A4) |
| 2 | Web | Sends this use case's body with `receivedIn` `{ "kind": "CASH" }` and `cashTendered`, `{ "kind": "CARD", "reference" }`, or `{ "kind": "BANK_ACCOUNT", …, "reference" }`; since slice 15b stage 2 the card voucher's authorisation ("Autorización del voucher") or the transfer's reference ("Referencia de la transferencia") is asked for (BR-POS-011) |
| 3 | System | A `CASH` or `CARD` sale is stored with the session (step 5). A `CARD` sale debits the `CARD_RECEIVABLES` role's account, pending its settlement by the card processor (UC-TRE-015, built with increment 10a); it is counted in the session's card total, not in its expected cash. The answer carries `cashSession`, `cashTendered` and `change` |
| 4 | Web | N-18 (T-PRICE, 2026-12-08, web only): when the issue is refused with `SAL_PRICE_COSIGNATURE_REQUIRED` or `SAL_LIST_PRICE_CHANGED` (E21, E23), the counter reads every ticket line again at the branch's list price now (a line still carrying its supervisor's proof keeps it, the refused one loses it), shows "El precio de lista cambió. Revise el nuevo total antes de cobrar." with the old and the new total, and asks "¿Cobrar el nuevo total?" at the next "Emitir factura"; the server's check is unchanged (TC-SAL-003-56) |
| 5 | Web | G-43 (2026-12-11, web only, V231's "Revisar para publicar"): for a holder of `sale_price.update` and `stock_cost.read`, a ticket line's "Revisar precio" opens "Fijación de precios" (UC-INV-023) in a new tab for the session's branch and the line's product (`/inventario/precios?sucursal=<id>&q=<code>&producto=<id>`), its "Fijar precio" (UC-INV-024) open once the list shows the product; the ticket stays as it is. The sale keeps its own rules: a line off the list price still needs the supervisor's co-signature (BR-SAL-023, c-66 a), and a price published meanwhile is met by step 4's refusal at the issue |

**A12: The discount of the customer's segment** (at Step 5) (BR-SAL-024, BR-SAL-006), 12d, revised by T-PRICE stage 5

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sells to a customer of a segment with a discount: a SOCIO or an EMPLEADO in Caja, by card or mixed (the counter shows "Ahorro socio" or "Ahorro empleado" with the rate), a SOCIO on credit, an INSTITUCIONAL on any sale |
| 2 | System | Decides it from the customer's segment, whether the sale is counted in the issuer's cash session (a sale in Caja, by card or mixed, and a SOCIO's credit sale) and the rate in force (`Products.salePrices`, UC-INV-027); with a rate above 0 the header discount is round half up(subtotal × rate / 10 000), stored with the segment and the rate (`discountKind` `SEGMENT`, `discountSegment`, `segmentRate`), shared among the lines as any discount (BR-SAL-006), with no co-signature. A `discount` or `discountCosignatureId` in the body is refused (E2). A cash sale received on a bank account to a SOCIO or an EMPLEADO, a customer of PUBLICO or ANTERIOR, or a segment with a rate of 0 gets none (`discountKind` `NONE`, or `MANUAL` with its co-signature) |

**A13: From a quote** (at Steps 1, 4 and 5) (BR-SAL-031, BR-SAL-023) (revision 15a, backend built 2026-12-07; with slice 12d's price authorisation at the rebase on 12d, 2026-12-07)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Convertir a venta" on a quote (UC-SAL-021) opens `/ventas/nueva?cotizacion={id}`: the customer (a prospect's quote asks for an `ACTIVO` customer or the consumer final, with "Crear cliente" opening UC-CLI-003 with the prospect's name and NIT), the branch, the discount and the lines, each at its quoted price while the sale date is not after the quote's `validUntil`, else at the day's list price at the sale's branch (BR-INV-024). Each line keeps its list price at the sale's branch beside it, so a quoted price other than it reads "Precio de lista Q …: requiere autorización del supervisor" as a typed one does. The seller may change anything before issuing |
| 2 | Web | Sends `quoteId` with the sale |
| 3 | System | Step 4 locks the quote first (E24, E25); the sale keeps every check of its own and is not compared with the quote's lines, prices or discount; stores `quote_id`; the audit's `sale.issue` carries `quoteId` and the quote's number. An `ABIERTA` quote whose validity ended converts. A sale the certifier rejects (A2) or a voided sale frees the quote |
| 4 | Web | "Emitir factura" asks the supervisor (the modal "Autorización del supervisor", UC-AUTH-015) for each line whose quoted price differs from its list price, and for the quote's discount when it is above 0 (a manual discount, BR-SAL-006), exactly as for a price or a discount typed on the page (12d, E21) |
| 5 | System | Step 5 prices the sale as any other: a line whose price differs from its list price at the sale's branch on the sale date (BR-INV-024), the quoted price included, and a manual discount above 0, the quote's included, each need their co-signature (BR-SAL-023, E21..E23). A quote carries no authorisation: a quote priced at the list price of its own day asks the supervisor once the list price has moved since (the 15a list's decision 3, approved by the user) |

**A14: A sale of fixed assets** (at Steps 1 to 8) (BR-AST-017, BR-AST-018, BR-SAL-024, BR-POS-004) (slice 19c, backend built 2026-12-09)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Nueva factura de activos fijos": the customer and the branch; each line picks an `ACTIVO` asset with an authorisation in force (its price is the minimum) and asks its price (IVA included); no quantity, no discount, no quote; the condition is credit, or cash received on a bank account |
| 2 | System | The body: every line has `fixedAssetId` and `unitPrice` (`REQUIRED`) and none has `productId`, `quantity` or `priceCosignatureId` (`NOT_ALLOWED_VALUE`); an asset sale has no `discount`, no `discountCosignatureId`, no `quoteId` (`NOT_ALLOWED_VALUE`), and a `CONTADO` one names `receivedIn` `BANK_ACCOUNT` (`REQUIRED` absent, `NOT_ALLOWED_VALUE` for `CASH` or `CARD`); a product line among assets is `lines[i].fixedAssetId` `REQUIRED`. Tested by TC-SAL-003-64 |
| 3 | System | No segment discount and no cash session whatever the customer's segment (TC-SAL-003-63); the list price is the price asked; the customer's own accounts do not apply: the revenue credits `ASSET_SALE_REVENUE` with the asset's branch, cost centre and business line |
| 4 | System | Takes the sale's number, posts the sale entry `VE` (the receivable or the bank account debited, the revenue and the IVA credited), inserts the sale (`asset_sale` true) and its lines (`product_kind` `ACTIVO_FIJO`, `fixed_asset_id`, `asset_code`, no product, no stock, no cost), then `FixedAssetSales.sold` posts the disposal entry `BAJ` dated the sale's date, applies the authorisation (`APLICADO`) and sets the asset `VENDIDO`. Tested by TC-SAL-003-62, TC-SAL-003-65 |
| 5 | System | The database proves the sale and the movement agree at commit (`sale_asset_sale_ck`, `sale_line_asset_ck`, `fixed_asset_movement_sale_fk`, `fixed_asset_sale_lines_agree`); the certification goes on as in the main flow, and a rejection voids the sale and gives the asset back (UC-SAL-004). Tested by TC-SAL-003-68, TC-SAL-004-14 |

**A15: Mixed payment, part in Caja and part by card** (at Steps 1, 5 and 7) (BR-POS-012, BR-POS-003, BR-POS-004, BR-POS-011, BR-SAL-014) (slice 15b stage 3, built 2026-12-10)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | At the counter or on "Nueva factura" chooses "Mixto" for a cash sale: types the cash part ("Efectivo (Q)"); the card part ("Tarjeta (Q)") is the total less it, shown and never typed; both must be above 0; and the card voucher's authorisation. No cash tendered and no change |
| 2 | Web | Sends `receivedIn` `{ "kind": "MIXED", "cashAmount", "cardAmount", "reference" }` |
| 3 | System | Checks the body (E2) and the sum against the total it computed, its segment discount taken (E27); the sale is counted in the issuer's open session as one in Caja or by card (E18, step 5; a SOCIO's or an EMPLEADO's takes its segment discount, A12) |
| 4 | System | Step 9: the entry debits the cash part on line 1 to the `CASH` role's account and the card part on line 2 to `CARD_RECEIVABLES`'s ("Cobro tarjeta pendiente de liquidación"), then the credits as any sale (E10 names `CARD_RECEIVABLES` when it is missing); the sale stores `cash_amount`, `card_amount` and the reference |
| 5 | System | The session's cash sales and expected cash take the cash part, its card sales the card part (`cash_session_totals`); its sales list shows both. A void takes both out of an open session's figures; a closed session keeps what its close froze. An asset sale is never mixed (A14). Tested by TC-SAL-003-71..74 |

**A16: A sale naming a contract** (at Steps 1, 4 and 5) (BR-BIL-012, BR-SAL-023 as revised) (revision 21b, designed 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | On "Nueva factura", for an `INSTITUCIONAL` customer, "Contrato del servicio" offers the customer's contracts in force on the sale's date, or "Servicio sin contrato" (V231 `selectorContrato` L28550); with a contract each line may pick one of its posts or rentals ("Línea del contrato"), which fills the item, the quantity (a rental's quantity per period) and the rate in force as the unit price. Not at the counter |
| 2 | Web | Sends `contractId` and, per line, `contractLineId` |
| 3 | System | Step 4 reads the contract and its lines through `partners.api.CustomerContracts` `FOR SHARE` after the customer's lock (E28); stores `sale.contract_id` and `sale_line.contract_line_id` |
| 4 | System | Step 5: a line naming a contract line sells that line's item (`productId` must be it, else `lines[n].productId` `NOT_ALLOWED_VALUE`) at the rate in force on the sale's date as its list price, so its unit price equal to the rate needs no co-signature; a unit price other than the rate, a line naming no contract line and a manual discount take their co-signatures as any sale (BR-SAL-023). Each line's project is the contract's, before the customer's default project; its business line the item's |
| 5 | System | The answer and the sale's page carry `contract` (`{ id, reference }` or `null`) and each line's `contractLine` (`{ id, number }` or `null`); `sale.issue` carries `contractId`; a pre-invoice's emission (UC-BIL-010) sends both and its `billBillId`. The database keeps a line's contract line within the header's contract and customer (`sale_lines_agree` as restated) and exempts such a line at its rate from the co-signature guard (`sale_cosignatures_agree` as restated). Tested by TC-SAL-046-02, TC-BIL-010-02 |

**A17: An associate's credit sale gets its payroll plan** (at Step 12) (BR-PRL-034, BR-PRL-014, BR-SAL-004 as revised) (revision 20f, designed 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `CREDITO` sale to a `SOCIO` customer inserts its default instalment plan (`sale_payroll_plan`: 5 instalments, the first period the first pay period that ends after the sale date) in the sale's transaction; whether the employee code matches an `ACTIVO` labour file is read when deductions are due (UC-SAL-047), not here. A later plan is UC-SAL-048's |
| 2 | System | E7's credit check reads the customer's balance less the live payroll deductions of its sales (BR-CLI-005 as revised), the same figure C-005 now holds. Tested by TC-SAL-047-02, TC-SAL-047-03 |

**A18: A customer's advance** (at Steps 1 to 9) (BR-SAL-033, BR-SAL-014, BR-POS-004) (slice 14f stage 3, backend built 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Nueva factura" chooses "Anticipo": a customer other than the consumer final, a description and an amount (IVA included), paid in cash (Caja, card, mixed or a bank account) |
| 2 | Web | Sends `kind: "ANTICIPO"`, `condition: "CONTADO"` and one line `{ description, amount }` |
| 3 | System | E2 refuses `kind` off `VENTA`/`ANTICIPO`, and for an advance: `CREDITO` on `condition`, a `discount`, `discountCosignatureId`, `quoteId` or `advanceApplications` (each `NOT_ALLOWED_VALUE`), more than one line (`lines` `OUT_OF_RANGE`), a line's `productId`, `fixedAssetId`, `quantity`, `unitPrice` or `priceCosignatureId` (`NOT_ALLOWED_VALUE`), its `description` or `amount` missing (`REQUIRED`, the amount 1 to the sale's maximum); the consumer final's advance (`kind` `NOT_ALLOWED_VALUE`, BR-SAL-033). A non-advance line with `amount` is `NOT_ALLOWED_VALUE` |
| 4 | System | Prices the one line at its amount with no discount, the segment's none either; its base counts as a service. The entry debits the money as any cash sale and credits its base to the `CUSTOMER_ADVANCES` role's account (E10 names the role when it has none) and its IVA to `VAT_DEBIT`'s; concept "Anticipo VTA-…". No stock, no cost entry, no receivable; it is certified as any sale and counted in the issuer's session when received in Caja, by card or mixed |

**A19: A sale applies the customer's advances** (at Steps 4 to 9) (BR-SAL-034, BR-SAL-005, BR-SAL-006, BR-SAL-014) (slice 14f stage 3, backend built 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Nueva factura", for a customer with an open advance, "Aplicar anticipo": picks advances and the amount of each (at most its balance) |
| 2 | Web | Sends `advanceApplications: [{ advanceSaleId, amount }]` (1 to 10, each advance once) |
| 3 | System | E2: an empty list or more than 10 (`OUT_OF_RANGE`), an advance twice (`NOT_UNIQUE`), an amount off 1 to the maximum, on an asset sale (`NOT_ALLOWED_VALUE`). Locks the advances ("Lock order", 0b); an id that is not an advance of the company is E3; E30, E29 |
| 4 | System | Splits each application in its advance's proportion, shares the sum and its base over the lines ("Money and quantities", 6); the applied sum must leave a balance of at least 1 cent (`advanceApplications` `OUT_OF_RANGE` with `max`); `total` is the balance, the credit limit and the consumer-final limit counting it |
| 5 | System | The entry: the money's lines (the balance), then the applied base debited to `CUSTOMER_ADVANCES`'s account ("Anticipos aplicados"), each line's sales account credited its base plus its applied base, `VAT_DEBIT` the balance's IVA; the entry's total is the balance plus the applied base. The applications are written with the sale; its DTE discounts each item by its discount and advance shares |
| 6 | System | Its void or rejection (UC-SAL-004) gives the applications back; the advance's balance is read at once (UC-SAL-002, UC-SAL-026) |

#### API Endpoint

`POST /api/v1/sales`: synchronous. The certification is attempted after the commit within the same request, with a timeout of 10 seconds (a setting); A1 covers the rest.

**`Idempotency-Key` required:** it posts entries, moves stock, takes numbers and asks for a DTE.

**Revision 15a:** the body takes an optional `quoteId` (A13; `SaleRequest.quoteId`), and the answer carries `quote` (`{ id, number }` or `null`).

**Revision 21b** (designed 2026-12-11): the body takes an optional `contractId` and each line an optional `contractLineId` (A16, E28); the answer carries `contract` and each line's `contractLine`. **Revision 20f** (designed 2026-12-11): a `SOCIO`'s credit sale answers `payrollPlan` (`{ instalments, firstPeriodEnd }`, A17); `balance` is net of live payroll deductions.

**Body:**

- `customerId`; `saleDate`; `branchId`; `costCenterId`, `businessLineId`, `projectId` (each optional).
- `condition` (`CONTADO`, `CREDITO`).
- `receivedIn` (cash only, optional; default `{ "kind": "CASH" }`): `{ "kind": "CASH" }`, from 7d `{ "kind": "CARD" }`, or `{ "kind": "BANK_ACCOUNT", "bankAccountId": "…" }`; since slice 15b stage 3 also `{ "kind": "MIXED", "cashAmount", "cardAmount", "reference" }` (A15, BR-POS-012); since slice 15b stage 2 `CARD` and `BANK_ACCOUNT` also take `reference` (required, 1 to 30, BR-POS-011), answered as the sale's `paymentReference`.
- 7d: `cashTendered` (cents, optional, only with `CASH`; at least the total).
- `discount` (cents, optional, default 0); `currency` (optional, `GTQ` only); `notes` (optional, up to 500).
- `lines` (1 to 50): each `{ productId, description, quantity, unitPrice }`, as E2 says; `unitPrice` optional (A9). The lines are numbered by their order in the array.
- 12d: `discountCosignatureId` (the manual discount's proof) and `lines[n].priceCosignatureId` (a line off its list price), each from UC-AUTH-015.
- 12d, the answer: `discountKind`, `associateRate` (null unless `ASSOCIATE`) and `discountAuthorization` (`{ cosigner { id, name }, reason, authorizedAt }`, or null); each line's `priceAuthorization` likewise.
- Slice 14f stage 3: `kind` (optional, `VENTA` by default, or `ANTICIPO`, A18; an advance's one line is `{ description, amount }`) and `advanceApplications` (optional, A19: 1 to 10 `{ advanceSaleId, amount }`); the answer carries `kind`, `advanceApplied`, `advanceBalance` and `advanceApplications`.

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

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_SALE` (422, revision 12a-2, built), `SAL_CERTIFIER_NOT_CONFIGURED` (503), `SAL_FEL_ISSUER_INCOMPLETE` (409, 23e), `SAL_CUSTOMER_NOT_ACTIVE` (422), `SAL_CREDIT_NOT_ALLOWED` (422), `SAL_CREDIT_LIMIT_EXCEEDED` (422), `SAL_EXEMPTION_EXPIRED` (422), `SAL_FINAL_CONSUMER_LIMIT` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `INV_INSUFFICIENT_STOCK` (422), `INV_MOVEMENT_BEFORE_LAST` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401); 7d: `POS_SESSION_REQUIRED` (409); slice 12a stage 2b: `INV_PRODUCT_KIND_CHANGED` (409); 12d: `SAL_PRICE_COSIGNATURE_REQUIRED` (422), `SAL_COSIGNATURE_INVALID` (422), `SAL_LIST_PRICE_CHANGED` (409), `SAL_ADVANCE_ABOVE_BALANCE` (422, slice 14f), `SAL_ADVANCE_NOT_APPLICABLE` (422, slice 14f).

#### Test Cases

**7d** (built 2026-11-26): from the build of 7d, the cash sales in Caja of TC-SAL-003-02 (e2e: the spec opens a session for the accountant first), TC-SAL-003-05, TC-SAL-003-25 and TC-SAL-003-28 are issued with an open cash session of the issuer at the branch, and the e2e specs that sell for cash in Caja do the same; the new cases are UC-POS-003's.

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
| TC-SAL-003-09 | Credit checks | Customers: one cash (credit off); one with limit 1 000 000 and balance 900 000; the consumer final | `CREDITO` for the cash customer and for the consumer final; (T-AR) also for an `EMPLEADO` and for an associate (`SOCIO`) on cash; 100 000 and 100 001 for the second | `422 SAL_CREDIT_NOT_ALLOWED` twice; `201`; `422 SAL_CREDIT_LIMIT_EXCEEDED` with `limit` 1000000, `balance` 1000000, `total` 100001 | A pending sale counts: with the certifier unreachable, a sale of 100 000 stays `PENDIENTE` and the next of 1 is refused | api |
| TC-SAL-003-10 | Customer not active | Customers `PENDIENTE_VALIDACION`, `INACTIVO`, `BLOQUEADO`; a random id | A sale for each | `422 SAL_CUSTOMER_NOT_ACTIVE` with `customer` and `status` three times; `400` with `REFERENCE_NOT_FOUND` on `customerId` | Nothing saved | api |
| TC-SAL-003-11 | Exemption ended | An exempt customer whose validity is yesterday; one valid until the sale date | A sale dated today for each; a sale dated yesterday for the first | `422 SAL_EXEMPTION_EXPIRED` with `validUntil`; `201`; `201` (valid on its date) | | api |
| TC-SAL-003-12 | Consumer-final limit (BR-TAX-004) | The consumer final | Totals 249 999, 250 000 and 250 001 cents (after a discount, for the second) | `201`; `422 SAL_FINAL_CONSUMER_LIMIT` with `limit` 250000 and `total` twice | The same totals to a customer with a NIT: `201` | api |
| TC-SAL-003-13 | Invalid body and dates | The test clock at 2026-11-24; a product whose only tier is `{0, 0}` | No lines; 51 lines; a line without product or quantity; `quantity` 0; `unitPrice` 0; a line of that product without `unitPrice`; `discount` above the subtotal; `saleDate` tomorrow; `saleDate` 2025-12-31; `saleDate` the tolerance plus one day back; `receivedIn` on credit; `currency` `USD`; `"felStatus": "CERTIFICADO"`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there (`params.max` on `discount` the subtotal; `params.min` on `saleDate` the later of 2026-01-01 and today less the tolerance); every error in one answer; nothing saved | api |
| TC-SAL-003-14 | References | An inactive branch, product, cost centre; a random product id | A sale naming each | `400` with `REFERENCE_INACTIVE` on each field; `REFERENCE_NOT_FOUND` | Nothing saved | api |
| TC-SAL-003-15 | The posting is refused | A closed period; a month with no period; the `SALES` role without an account; `COST_OF_SALES` without one (with a product line); a service-only sale while `COST_OF_SALES` has none; a sales account that requires a project | A sale for each | `409 JRN_PERIOD_CLOSED`; `409 JRN_PERIOD_MISSING`; `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `SALES`, then `COST_OF_SALES`; `201` (a service needs no cost role); `422 JRN_LINE_DIMENSION_REQUIRED` with the line | No sale, entry, movement, number or certifier call by a refusal (the next sale takes the number the refused one would have) | api |
| TC-SAL-003-16 | Rejected: the system voids it (A2) | The simulated certifier set to reject with `"2.1.4"`; a credit sale with a product line | Issue it | `201` with `ANULADA`/`RECHAZADO`, `fel.rejectCode` `2.1.4` | Both entries `VOIDED` with `RV` reversals dated the sale date; an `ANULACION_VENTA` per `VENTA`, dated today, of its quantity and value; the stock and its value as before; `customer_balance` back; `audit_event` `sale.reject` WARNING with the code, actor the issuer; no `sale.void` permission needed; the VTA number kept | api |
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
| TC-SAL-003-29 | The page proposes the sales account's dimensions (2026-11-25) | The demo's consumer final, with no dimensions of its own; the `SALES` role's account `411010101` with default cost centre 02 Ventas and business line 05 Abarrotes (seeds); the accountant (`account.read`) | Open "Nueva factura" | The consumer final chosen; "Centro de costo" Ventas and "Línea de negocio" Abarrotes proposed | A customer's own default wins over the account's, and an inactive or unoffered value is not proposed (`sale-rules.spec.ts`, `proposedDimensions`) | e2e |
| TC-SAL-003-30 | A service becomes a good while the sale is issued (E19, slice 12a stage 2b) | A service without history; as the owner role, its change to `PRODUCTO` held uncommitted | Issue a credit sale with a line of it; commit the change once the sale waits for the product (`Products.shareServices`) | `409 INV_PRODUCT_KIND_CHANGED` with `params.product` its code; issued again, `422 INV_INSUFFICIENT_STOCK` (now a good with no stock) | Not `500` (without the share the sale's line would reach `sale_lines_agree` at commit); nothing saved | api |
| TC-SAL-003-31 | A sale posts each line on its item's accounts, with the item's business line (revision 12b) | A class naming sales 411010101, cost 511010201 and BL1; A on a family under it naming nothing (fixed on the role's 113010201 by its opening), B with its own 113020101 (fixed so), the service S in it | A credit sale of A, B and S with the business line BL2; a sale of A and S to a customer naming 411010202; the class's business line deactivated, a sale of A with BL2; the `COST_OF_SALES` role's account taken away, a sale of B, then of A | Credits 411010101 (BL1), 411010201 (BL2), 411010101 (BL1); the cost entry 511010201 / 113010201 (BL1), then 511010101 / 113020101 (BL2), one pair per line; the customer's 411010202 on both lines; every line of both entries with BL2 (only an active default is carried, BR-DIM-002); `422 SAL_SYSTEM_ACCOUNT_MISSING`; `201` | The debit of the total and the IVA carry BL2 | api |
| TC-SAL-003-32 | The database proves each cost credit on its product's fixed inventory account (revision 12b) | An issued sale of a service and a good | `sale_line_inventory_agrees` on line 2; as the owner, the good's account changed with its guard disabled, then the check; the check on line 1 | Passes; refused naming BR-SAL-015 (rolled back); passes (a service line is not checked) | The check runs at commit for every line inserted from 12b on (`sale_line_inventory_tg`) | api |
| TC-SAL-003-33 | A product not for sale (revision 12a-2, stage 2; E20; in `integrations`) | A good and a service each turned off; a good for sale | A sale naming the good for sale on line 1 and the good turned off on line 2; one naming the service; the good turned off between the read and `saleOut`'s lock; a counter sale naming it | `422 INV_PRODUCT_NOT_FOR_SALE` with `params.lineNo` 2; the same for the service; the same from step 10; the same at the counter | Nothing saved, no number kept, no stock out | api |
| TC-SAL-003-34 | A price off the list or a manual discount needs a co-signature (12d, E21, E2; in `integrations`) | Goods at 5 000, a service at 520 000; the supervisor holds `price_override.approve` | A line at 4 000 after one at list; a service at 530 000; a discount of 100; then a proof on a line at list, on a line with no `unitPrice`, and on a sale with no discount | `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `lineNo` 2 and `listPrice` 5000; with the service's list price; with `field` `discount`; `400` with `NOT_ALLOWED_VALUE` on `lines[0].priceCosignatureId` twice and on `discountCosignatureId` | Nothing saved; the proof still unused | api |
| TC-SAL-003-35 | Lines off the list and a discount, each co-signed (12d; with TC-SAL-002-06 and TC-SAL-013-01) | Proofs for a good at 6 000 (up), the service at 500 000 (down) and a discount of 2 000 | Issue the sale; read it; list the price changes | `201` with `discountKind` `MANUAL`; the page's two `priceAuthorization` and the `discountAuthorization` with the supervisor, the reason and the time | Each proof used by this sale for its line (0 the discount); `sale.issue` with `discountKind` and `cosignedLines` 2 | api |
| TC-SAL-003-36 | A proof used, for other values, of another user, after the list price moved, rolled back, expired (12d, E22, E23) | A proof for 1 unit at 6 000 to the credit customer | Use it twice; for 2 units; for another customer; a discount's proof on a line; the seller's own proof and a random id; the tier changed to 5 500; a sale refused for stock after using its proof, then issued with it; a proof 5 minutes old | `422 SAL_COSIGNATURE_INVALID` `USED`; `MISMATCH` twice; refused; `400 REFERENCE_NOT_FOUND` twice; `409 SAL_LIST_PRICE_CHANGED` with `listPrice` 5500; `422 INV_INSUFFICIENT_STOCK` then `201`; `EXPIRED` | Only the two good sales saved | api |
| TC-SAL-003-37 | The sale's purposes (12d; UC-AUTH-015 with `PRICE_OVERRIDE` and `SALE_DISCOUNT`) | The supervisor; a clerk with `sale.read` only | A price at list; unknown branch, customer, product; a discount equal to the subtotal; asked by the finance manager (no `sale.create`); co-signed by the clerk | `201` with the bound `listPrice`; `400` with `NOT_ALLOWED_VALUE` on `subject.unitPrice` (`listPrice`), `REFERENCE_NOT_FOUND` thrice, `OUT_OF_RANGE` on `subject.discount`; `403`; `422 AUTH_COSIGN_REFUSED` | One proof only | api |
| TC-SAL-003-38 | The segment discount at the till (12d, A12; T-PRICE stage 5) | A SOCIO; the issuer's open cash session | A cash sale of 10 010 in Caja; the rate set to 1 000; a manual discount on it; a cash sale to the consumer final | `SEGMENT` for `SOCIO` at 500 with discount 501 and total 9 509, no authorisation; at 1 000 discount 1 001; `400` with `NOT_ALLOWED_VALUE` on `discount`; `NONE` | The kind, segment and rate stored; `sale.issue` with `discountKind`, `discountSegment` | api |
| TC-SAL-003-39 | The database keeps each price and discount with its co-signature (12d) | A sale with a co-signed service line; as the owner, copies of it with the header's and the lines' checks off | A copy without the proof; with the same proof; with an unused one; kind `MANUAL` without a proof; `ASSOCIATE` without a session; a null kind with a rate; a proof on a line at list; the application role resetting a proof | Each refused: the guard names the co-signature, the unique index, the check | `sale_cosignature_tg`, `sale_discount_shape_ck`, `sale_line_price_cosignature_ck` | api |
| TC-SAL-003-40 | A price off the list with the supervisor on screen (12d) | The seller; AB-010 with its own price Q38.00 at 0101 (seeds); the commercial manager as supervisor | "Nueva factura" on credit at 0101: AB-010 proposes Q38.00; the price typed Q36.00; "Emitir factura" | "Precio de lista Q 38.00: requiere autorización del supervisor" under the line; the modal "Autorización del supervisor" with the line's summary; once signed, the confirmation and `201`; the sale's page shows the list price and "Autorizado por" with the reason | The password field is empty once sent; voided in `finally` | e2e |
| TC-SAL-003-41 | The counter: the associate discount and a price with the supervisor (12d, A11, A12) | The seeded cashier's open session at 0101; the associate Distribuidora El Quetzal; AB-010 at Q38.00 | Add AB-010 for the associate: "Ahorro socio (5 %)" − Q1.90, total Q36.10; "Cambiar precio" with the supervisor to Q35.00; pay by card | The line at Q35.00 with "Autorizado por"; `201` with `discountKind` `SEGMENT` and `discount` 175 | Voided in `finally`; the session closed balanced | e2e |
| TC-SAL-003-42 | From a quote (A13) | An open quote of the credit customer | A sale with `quoteId`; `GET /sales?quoteId=` | `201` | The sale's `quote` with the quote's id and number; the quote `CONVERTIDA`; `sale.issue` audited with `quoteId`; the filter answers the sale | api |
| TC-SAL-003-43 | Converted twice (E24) | A quote converted | A second sale with the same `quoteId` | `409 SAL_QUOTE_STATUS_INVALID` with the first sale's number | One sale | api |
| TC-SAL-003-44 | Another customer (E25) | A customer's quote; a prospect's | A sale for another customer from each | `422 SAL_QUOTE_CUSTOMER_MISMATCH`; `201` | The prospect's quote converted | api |
| TC-SAL-003-45 | A rejection frees the quote (A13) | An open quote; the certifier rejecting | A sale from it | `201`, `ANULADA` / `RECHAZADO` | The quote `ABIERTA` | api |
| TC-SAL-003-46 | Cancelled or unknown (E24) | A cancelled quote | A sale from it; one with an unknown `quoteId` | `409 SAL_QUOTE_STATUS_INVALID`; `400` `quoteId` `REFERENCE_NOT_FOUND` | No sale, no number | api |
| TC-SAL-003-47 | An expired quote converts (A13) | A quote dated 20 days ago, valid 15 | A sale from it | `201` | The quote `VENCIDA` before, `CONVERTIDA` after | api |
| TC-SAL-003-48 | A conversion at the list price (A13, BR-SAL-023) | A quote of 2 units of the good at its list price 5 000, no discount | A sale from it at 5 000, no discount, no proof | `201` with `quote` and `discountKind` `NONE` | No `priceAuthorization`; no co-signature exists; the quote `CONVERTIDA` | api |
| TC-SAL-003-49 | A quoted price off the list (A13, E21) | A quote of 2 units of the good at 4 500 (list 5 000) | A sale from it at 4 500 without a proof; then with the supervisor's proof for that line | `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `lineNo` 1 and `listPrice` 5000; then `201` naming the quote | No sale and the quote `ABIERTA` after the refusal; the proof used by the sale for line 1; the line's `listPrice` 5000, `unitPrice` 4500 and its `priceAuthorization`; the quote `CONVERTIDA` | api |
| TC-SAL-003-50 | The list price moved since the quote (A13, E21) | A quote of the good at its list price 5 000; the tier then raised to 5 500 | A sale from it at the quoted 5 000 without a proof; then with one | `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `listPrice` 5500; `201` | The quote keeps 5 000 as its line's list price; the proof used for line 1 | api |
| TC-SAL-003-51 | The quote's discount (A13, E21) | A quote with a discount of 1 000 on a subtotal of 10 000 | A sale from it with the discount without a proof; then with the supervisor's `SALE_DISCOUNT` proof | `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `field` `discount`; `201` with `discountKind` `MANUAL` | The proof used for line 0 | api |
| TC-SAL-003-52 | A converted line off the list on screen (A13, 12d) | The seller; a quote the spec creates at 0101 for the seeded credit customer with AB-010 at Q36.00 (its list price Q38.00 at 0101, seeds); the commercial manager as supervisor | "Convertir a venta" on the quote; "Emitir factura" | The line at Q36.00 with "Precio de lista Q 38.00: requiere autorización del supervisor"; the modal "Autorización del supervisor" with the line's summary; once signed, the confirmation and `201`; the sale's page links the quote and shows "Autorizado por" | The sale voided and the quote cancelled in `finally` | e2e |
| TC-SAL-003-53 | The receiver's identification kind (T-AR stage 2, BR-CLI-002) | A credit customer of type `PERSONA` identified by the CUI `0101234567890`; a credit company on a NIT; the consumer final | A credit sale to each of the first two; a cash sale to the consumer final | `201` three times | `receiver` `{ nit: "0101234567890", idKind: "CUI" }`, `idKind` `NIT`, and `CF` with `nit` `CF`; the certifier got the kind and the identification; the list's item carries it; `sale.issue` names `receiverIdKind` | api |
| TC-SAL-003-54 | The backfill of the receiver's kind (`V20261209001600__sal_sale_receiver_id_kind`) | A scratch database migrated to the version before, with a consumer final's sale and a sale on a NIT in one company and a consumer final's sale in another | The migration; then inserts of a CUI starting with 0, a NIT, a CUI as a NIT, a CUI of 9 digits, CF as a NIT, a NIT as CF, another kind, no kind | `CF` and `NIT`, versions untouched; FORCE, `sale_guard_tg` and `sale_check_tg` restored; the first two inserted, the next five `23514` on `sale_receiver_nit_ck`, the last `23502`; another company's consumer final's sale `CF` too | | api |
| TC-SAL-003-55 | The counter: an associate buys on credit (T-AR, A4) | The cashier with an open session; the seeded associate *Lucía Morales Ejemplo* on credit (seed 110) | "Punto de venta": with the consumer final, open "¿Cómo paga el cliente?"; then pick the associate, "Crédito", "Emitir factura" | `201` | No "Crédito" for the consumer final; for the associate the note and "Ahorro socio"; the sale `CREDITO`, counted in the cashier's session (no cash or card figure moves), with the SOCIO's discount, its balance its total less the discount | e2e |
| TC-SAL-003-56 | The list price moved while the ticket was open (A11 step 4, N-18) | The seeded cashier with a session at 0101; AB-002 twice in the ticket at its tier price Q5.00 (total Q10.00); then the finance manager sets AB-002's price at 0101 to Q6.00 | "Emitir factura" in cash; then "Emitir factura" again and "Cobrar nuevo total" | The refusal (`422 SAL_PRICE_COSIGNATURE_REQUIRED`) shows "El precio de lista cambió. Revise el nuevo total antes de cobrar." with Q 10.00 and Q 12.00, the total Q 12.00; the second click asks "¿Cobrar el nuevo total?"; once confirmed, `201` | The sale voided, the branch price removed and the session closed in `finally` | e2e |
| TC-SAL-003-57 | A line credits its node's sales account for the sale's branch (T-PRICE stage 4, R-21 b) | A class naming 411010101 and, for the sale's branch, 411010206; a service on a family under it naming nothing; a customer with its own sales account | A sale of the service to that customer; then the family names 411010101 and the service is sold again | The credit on 411010206 (before the class's own and the customer's own); then on 411010101 (the nearest node first) | BR-SAL-014, BR-INV-015 | api |
| TC-SAL-003-58 | A SOCIO's credit sale is counted in the cashier's session and takes the discount (T-PRICE stage 5) | A SOCIO on credit; the issuer's open session | A credit sale of 10 010; the SOCIO's rate set to 0 and another sale; a certified one voided by another person | `SEGMENT` with discount 501 and total 9 509; the sale names the session, `received_in` null, the customer's balance 9 509; the session's `cashSales` and `cardSales` 0 and its sale listed as `CREDIT`; `NONE` at rate 0, still in the session; the void `200` | The customer's balance agrees with its sales | api |
| TC-SAL-003-59 | A SOCIO's credit sale without its issuer's open session (T-PRICE stage 5) | A SOCIO on credit; no open session; a user without `cash.operate` | The credit sale; the same by the user without `cash.operate`; a credit sale to an institutional customer | `409` with `POS_SESSION_REQUIRED`, nothing saved; `403` `AUTH_FORBIDDEN` with `cash.operate`; `201` | None | api |
| TC-SAL-003-60 | The EMPLEADO's and the INSTITUCIONAL's discounts (T-PRICE stage 5) | Rates 5 %, 15 % and 20 %; an EMPLEADO; an institutional customer | A cash sale of 10 000 to the employee; the same on a bank account; credit, Caja and a manual discount for the institutional customer | `SEGMENT` for `EMPLEADO` at 1 500 with discount 1 500; `NONE` on the bank account; `SEGMENT` for `INSTITUCIONAL` at 2 000 with discount 2 000 on credit with no session and in Caja; `400` `NOT_ALLOWED_VALUE` on `discount` | None | api |
| TC-SAL-003-61 | A rate of 0 and the database's check of the segment discount (T-PRICE stage 5) | All rates 0; a certified sale to an institutional customer; copies of it as the owner | The sale at rate 0; copies with another customer's segment, without the rate, with a wrong discount, with `NONE` and a segment, with a rate above 5 000 | `NONE`; each copy refused by the trigger or `sale_discount_shape_ck` or `sale_segment_rate_ck` | The co-signature check still passes | api |
| TC-SAL-003-62 | A sale of an asset posts its revenue and its disposal (slice 19c, A14) | An asset authorised at Q7,000.00, depreciated for June | A credit sale at Q8,000.00 | `201` `assetSale` true, base 714286, IVA 85714, goods; the line has `fixedAsset` and no `product`; entry `VE` debits the receivable and credits `ASSET_SALE_REVENUE` with the asset's dimensions and the IVA | The asset `VENDIDO`, its movement `APLICADO` with the sale's id, line and number; no stock movement; `sale.issue` with `assetSale` | api |
| TC-SAL-003-63 | An asset sale is exempt from the segment rules (A14) | Segment rates 5 % and 8 %; a SOCIO and an INSTITUCIONAL customer; a seller with no cash session | A credit sale of an asset to each | `201`, `discountKind` `NONE`, discount 0, no cash session, total as asked | No `cash_session` row; both sales `asset_sale` | api |
| TC-SAL-003-64 | The body of an asset sale (A14, step 2) | An asset | Each fault of step 2, alone | `400 VALIDATION_FAILED` with the field's code | No sale written | api |
| TC-SAL-003-65 | An asset sale received on a bank account (A14) | A bank account | `CONTADO` with `receivedIn` `BANK_ACCOUNT` | `201`; the entry debits the bank account's ledger account | `cash_session_id` null | api |
| TC-SAL-003-66 | An asset the sale cannot use (E26) | An asset with no authorisation, one at Q7,000.00, a sold one | The sale at Q9,000.00, at Q6,999.99, with an unknown and a repeated asset, again after it sold | `409 AST_SALE_NOT_AUTHORIZED` (`NONE`, then `PRICE` with the minimum); `400` `REFERENCE_NOT_FOUND`, `NOT_UNIQUE`; `409 AST_ASSET_STATUS_INVALID` | No sale, no number used, the authorisation still `APROBADO` | api |
| TC-SAL-003-67 | The sale's date against the authorisation (E26) | An authorisation approved on 15/06/2026 | A sale dated 14/06, 16/06, and, on 03/08, dated 31/07 | `409 AST_SALE_NOT_AUTHORIZED`; `400 OUT_OF_RANGE` on `saleDate`; `409 AST_SALE_NOT_AUTHORIZED` (a lapsed authorisation is not used back-dated) | No sale | api |
| TC-SAL-003-68 | The database keeps the asset sale exempt and in step with its movement, whoever writes | A certified asset sale; the owner role with a guard disabled | Each change of the sale's discount, cash, quote, received-in; of the line's quantity, list price, cost, product, code; of the movement's price, the sale's stock date; a second movement | Each refused by its constraint or agreement check | `sale_asset_sale_ck`, `sale_line_asset_ck`, `sale_line_asset_code_ck`, `fixed_asset_sale_agrees`, `fixed_asset_sale_lines_agree` | api |
| TC-SAL-003-70 | The payment reference (BR-POS-011; slice 15b stage 2) | The accountant with an open session and `bank.read` | A card sale with no reference, `null`, blank, 31 characters, `VOU_1`, a line break, a number; a bank sale with none; a Caja sale with one; then a card sale with " VOU 4471/88 ", a bank sale with `TRF-2026-11-001`, a Caja sale; as the owner role a card sale copied with no reference, a Caja sale with one, a reference with `_`, a reference changed | `400` on `receivedIn.reference`: `REQUIRED` three times, `TOO_LONG` (`max` 30), `INVALID_FORMAT` three times, `REQUIRED`, `NOT_ALLOWED_VALUE`; `201` with `paymentReference` `VOU 4471/88`, `TRF-2026-11-001`, `null`; the database refuses each (`BR-POS-011`, `sale_payment_reference_ck`, `sale_guard`) | The refusals take no `VTA` number; `sale.issue`'s event carries the reference | api |
| TC-SAL-003-71 | A mixed sale: its entry and the session's figures (BR-POS-012, A15) | The accountant with an open session; `CARD_RECEIVABLES` set | A cash sale of Q100.00 with `MIXED` 60.00 and 40.00 and a reference; then its void; another of 25.00 and 75.00, the session closed, then its void | `201`: `receivedIn` `MIXED` with both parts, `paymentReference`, the session; line 1 debits 60.00 on `CASH`'s account, line 2 40.00 on `CARD_RECEIVABLES`'s with "Cobro tarjeta pendiente de liquidación"; the session's cash sales and expected cash 60.00, card sales 40.00, its sales list both parts; after the void 0 and 0; the closed session keeps 25.00 and 75.00 and marks the late void | `sale.issue`'s event carries `MIXED` and the parts | api |
| TC-SAL-003-72 | A mixed sale's refusals (BR-POS-012, E2, E27, E10, E18) | As above | A part of 0 each way; no parts; a part as text; no reference; a zero part with no reference; a bank account; parts with `CASH` and `CARD`; `cashTendered`; parts off by a cent each way; the card role cleared; a seller without `cash.operate` | `400` with each field error (both at once where two); `422 SAL_MIXED_SUM_MISMATCH` with `total`, `cashAmount`, `cardAmount`; `422 SAL_SYSTEM_ACCOUNT_MISSING` (`CARD_RECEIVABLES`); `403` (`cash.operate`) | No `VTA` number is taken | api |
| TC-SAL-003-73 | A SOCIO's mixed sale takes its segment discount (BR-POS-012, BR-SAL-024) | A SOCIO at 5 % | Q100.10 with parts adding up to the list total, then to the discounted total | `422 SAL_MIXED_SUM_MISMATCH` with `total` 9 509; then `201` with discount 501, total 9 509, in the session | | api |
| TC-SAL-003-74 | The database keeps a mixed sale's shape, whoever writes (BR-POS-012) | A mixed and a Caja sale | As the owner role: a mixed sale copied with parts off the total, with a part of 0, a Caja sale with parts, a mixed sale with no reference, a mixed sale on the Caja sale's entry, a copy of the mixed sale with an entry of its own whose lines 1 and 2 swap the cash and card debits, the parts changed | Each refused (`sale_mixed_payment_ck`, `BR-POS-011`, the card part's role at the insert, `sale_entry_agrees` at the commit, `sale_guard`); the same copy with its entry's debits as posted is accepted | | api |
| TC-SAL-003-75 | "Mixto" at the counter (BR-POS-012, A15; slice 15b stage 3) | The seeded cashier with a session at 0101 | Twice AB-002 (Q10.00), "Mixto", the reference, issue with no cash; then Q6.00 in cash | Refused on the page ("Escriba un monto en efectivo mayor que cero y menor que el total; la tarjeta cubre el resto."); then "Tarjeta" Q 4.00 shown, issued, the expected cash Q 6.00; the sale `MIXED` 600 and 400 with its reference, the session's cash sales 600 and card sales 400; the sale's page shows both parts | Voided afterwards; the session closed balanced | e2e |
| TC-SAL-003-76 | "Revisar precio" from the counter (A11 step 5, G-43) | The administrator (every code) with a session at 0101; the seeded cashier with one too | AB-002 in the ticket; "Revisar precio"; then the cashier's counter | A new tab on "Fijación de precios" at 0101, filtered by AB-002, with "Fijar precio" of AB-002 open; the ticket unchanged; the cashier (no `sale_price.update`) sees no "Revisar precio" | Both sessions closed balanced; nothing is saved | e2e |
| TC-SAL-003-77 | An advance with its own invoice (A18, BR-SAL-033) | `CUSTOMER_ADVANCES` set; a credit customer; a SOCIO at 5 % | An advance of Q112.00 in Caja; one to the SOCIO | `201`, certified | `kind` `ANTICIPO`, base Q100.00 as a service, IVA Q12.00, `advanceBalance` Q112.00; the entry Dr cash, Cr the role's account Q100.00, Cr IVA; no stock, no cost entry, no receivable; the audit's `kind`; the SOCIO's at face, no discount | api |
| TC-SAL-003-78 | A sale applies an advance (A19, BR-SAL-034, UC-SAL-004 E19) | An advance of Q112.00 | A credit sale of Q224.00 applying Q112.00; the advance's void; the sale's void; the advance's void again | `201`; `409 SAL_ADVANCE_APPLIED`; `200`; `200` | The sale's total Q112.00, base Q100.00, line `advanceShare` Q112.00; the entry Dr receivables Q112.00, Dr the role Q100.00, Cr sales Q200.00, Cr IVA Q12.00, total Q212.00; the receivable Q112.00; the advance's balance 0 then Q112.00 again; `params.sales` the sale's number; no drift | api |
| TC-SAL-003-79 | Partial applications (A19, E29) | An advance of Q112.00 | Q50.00 applied; Q62.01; Q62.00; then a two-line sale applying a second advance whole | `201`; `422 SAL_ADVANCE_ABOVE_BALANCE`; `201`; `201` | Bases Q44.64 and Q55.36 (the last takes what is left), IVA Q5.36 and Q6.64; `available` Q62.00 with `line` 1; the shares Q74.67 and Q37.33 | api |
| TC-SAL-003-80 | The refusals (E2, E3, E10, E30) | An advance; another customer; a pending advance | Each wrong body of A18 and A19; a sale or an unknown id applied; the full total applied; an advance applying one; another customer's; an earlier sale; a pending advance; the role cleared | `400` with the field codes; `422` with `reason` `ADVANCE_SALE`, `OTHER_CUSTOMER`, `LATER_DATE`, `NOT_CERTIFIED`; `422 SAL_SYSTEM_ACCOUNT_MISSING` | Only three sales issued; the balance unchanged | api |
| TC-SAL-003-81 | The database keeps an advance, its applications and their entries (BR-SAL-033, BR-SAL-034) | An advance, a sale applying part of it, a mixed sale applying part of it, a plain sale, another customer's advance, a quote | As the owner role, copies of the advance and the sales breaking each check and raise of `V20261212035600` (the kinds, amounts, split, totals, lines, the advance's asset, discount and quote arms, the role's line, the entry's applied base both ways and total and a mixed sale's line 3, the application's checks, guard and truncate, the applications' numbering, sums and customer, a pending cancellation and a void of an applied advance, two copies above its total); the arms other checks reach first are named in the test | Each refused, naming its check | An exact copy passes to its deferred checks; the advance unchanged; the application role cannot update or delete an application | api |
| TC-SAL-003-82 | A mixed sale applies an advance (A15, A19; BR-SAL-034) | An advance; the roles of the cash, the card and the advances | A cash sale of the advance's customer paid part in cash and part by card, applying the whole advance | `201` | Lines 1 and 2 the cash and the card, line 3 the advances' base, then the sales and the balance's IVA; the advance used up; no drift | api |
| TC-SAL-003-85 | The issuer of the DTE (slice 23e; E31, BR-INT-013) | A company with a profile and a branch with an active establishment, a branch with none, a company with no profile; the simulated certifier, and a stand-in with `real` true | Issue a sale at each branch under each certifier | With the real stand-in: `409 SAL_FEL_ISSUER_INCOMPLETE` with `missing` `ESTABLISHMENT` or `ISSUER` and nothing saved; with the simulated one `201` in both; a complete issuer: `201` and the document the certifier gets names the company's NIT, legal name and address and the establishment's code, as recorded | The sale's snapshot columns equal the profile's and the establishment's at the issue; a later change of the profile does not change the document built for the retry; as the owner, the snapshot groups all or none (`sale_issuer_snapshot_ck`, `sale_establishment_snapshot_ck`) and no change of a recorded column passes `sale_guard` | api |
| TC-SAL-003-86 | A real certifier that is not built (slice 23e) | `bba.fel.certifier=infile`, any profile | Start the application context | It refuses to start with a message naming the missing mapping (a-11); the table `fel_certifier_setting` exists, empty, readable and not writable by the application role | Only a reference to the secret store is ever kept, never the credentials | api |
| TC-SAL-003-69 | An authorisation requested, approved and invoiced on screen (slice 19c, A14; with TC-AST-011-16) | An asset of the spec's own; the accountant and the finance manager | Request at Q4,500.00; the page "Factura de activos fijos" with no authorisation in force; approve; the customer, the branch, the asset (the price starts at Q4,500.00), Q4,000.00 then Q5,000.00; "Emitir factura de activos", confirm | "No hay activos con una autorización de venta vigente"; "El precio no puede ser menor que el autorizado"; the sale's page shows the asset's code and no discount; the asset's page "Vendido" | The movement `APLICADO`; the finance manager voids the sale in `finally` | e2e |
| TC-SAL-003-83 | An advance issued and applied on screen (A18, A19; UC-SAL-002; slice 14f stage 4) | The seeded credit customer; the accountant's open cash session at 0101 (through the API) | "Anticipo": the consumer final first, then the customer, the branch and dimensions, a description and Q112.00, "Emitir factura"; a credit sale of 10 SV-001 to the customer, "Aplicar anticipo" on the advance, "Emitir factura"; the advance's page | The consumer final's notice, then "Contado" held, no lines nor discount, total Q112.00, base Q100.00, the preview's base and IVA; the advance's page tagged "Anticipo" with its balance Q112.00 and no sale; the panel offers the advance with balance 112.00 and proposes 112.00, "Anticipos aplicados" − Q112.00, total Q138.00; the sale's page with the applied advance, the line's share 112.00 and total Q138.00; the advance's balance Q0.00 and the sale listed | The finance manager voids the sale, then the advance, in `finally` | e2e |


### UC-SAL-004: Void a sale

**Goal:** A person other than the issuer annuls a certified sale while its DTE can still be cancelled. The DTE is cancelled at SAT and the sale is reversed, without erasing it.

**Description:** Voids a `CERTIFICADO` sale with a reason. It works in the order of BR-SAL-012 (ADR-0018) and never asks the certifier before the local checks pass:

1. In one transaction, the local checks: the person is not the sale's issuer (BR-APR-007, the user's decision 2026-11-25; checked before A3's `find` as well, so the issuer's attempt asks no certifier); the sale's state and version; today within its cancellation window (BR-SAL-001); no collections applied (BR-SAL-009; 7b-2: no posted receipt applies to it, read under the sale's lock); its period open (`Postings.checkVoid`, BR-JRN-005). Then the sale is marked `ANULACION_PENDIENTE` with the reason, with a `CANCEL` outbox row and the `audit_event` `sale.void_request`, and committed. From then on its period cannot be closed (BR-PER-005).
2. After that commit, `FelCertifier.cancel`.
3. On `CANCELLED`, in one transaction, the reversal:
   - both entries through `Postings.voidFor`, on the sale's date (BR-JRN-014);
   - the stock of its product lines given back at the value it took, dated the void's business date (BR-INV-013);
   - on credit, the customer's balance lowered;
   - the sale `ANULADA` / `ANULADO`, and the `audit_event` `sale.void` (CRITICAL, BR-AUD-002).

A refused cancellation returns the sale to `CERTIFICADO`. An unreachable certifier leaves it `ANULACION_PENDIENTE` for the worker, which completes the same steps. A sale still `PENDIENTE` is first resolved with `find` (A3). The sale stays listed as `ANULADA` with its number (BR-NUM-002). After the window the route is a credit note (7c).

**Slice 19c** (built 2026-12-09): the void of a sale of fixed assets, by a person (this use case) or by the system when the certifier rejects the DTE (BR-SAL-013), also reverses the asset's disposal entry `BAJ` (BR-JRN-019), sets the authorisation `ANULADO` with the void's reason and the asset `ACTIVO` again, in the same transaction as the sale's reversal (`FixedAssetSales.voided`); a closed month of the sale refuses the void as for any sale (`JRN_PERIOD_CLOSED`, E7), and nothing of the asset changes. BR-AST-017.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular venta" on the sale's page, writes the reason and confirms |

**Preconditions:** Permissions `sale.read` and `sale.void`. The user did not issue the sale (BR-APR-007). A certifier configured. The sale `CERTIFICADO` within its window, with no collections (7b-2: no posted receipt; a receipt is voided first, UC-SAL-010), in an open period.

**Postconditions (Success):**

- The sale `ANULADA` / `ANULADO` with `void_reason`, `void_requested_*`, `fel_cancelled_at`, `voided_at` and `voided_by`; its `version` raised by each step.
- Both entries `VOIDED`, with reversals `RV` (UC-JRN-004's postconditions).
- An `ANULACION_VENTA` movement per `VENTA`.
- On credit, `customer_balance` lowered by the total.
- `audit_event` `sale.void_request` (WARNING, with the number and the reason) and `sale.void` (CRITICAL, with the number, the reason, the reversals' numbers and the DTE's cancellation), and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-SAL-001, BR-SAL-033, BR-SAL-034, BR-SAL-009, BR-SAL-010, BR-SAL-012, BR-INT-006, BR-INV-009, BR-INV-013, BR-JRN-005, BR-JRN-014, BR-PER-005, BR-AUD-002, BR-APR-005, BR-APR-007, BR-POS-005, BR-TRE-013, BR-AST-019, BR-BIL-011, BR-PRL-034

**Prototype:** `anularVenta` L1018 with `pedirAnular` L1772, unreachable from the live screen. Deliberate differences: the parity table "Anular venta".

**Lock order:** the first transaction: the sale `FOR NO KEY UPDATE`, (slice 19c, an asset sale) the depreciation's advisory lock, its assets and their movements, then `Postings.checkVoid` (the period shared; **10a**, built: then the sale's live entries `FOR NO KEY UPDATE` and treasury's `EntryVoidHolds`, read without a lock). The reversal: the sale, the customer (credit), (7d) the session of a sale it counted `FOR SHARE`, `Postings.voidFor`, then `StockEntries.saleReturn` ("Entities", "Lock order").

**7d** (built 2026-11-26, BR-POS-005; tested under UC-POS-005, TC-POS-005-08, TC-POS-005-09): a cash sale counted in an open cash session drops out of its expected cash once `ANULADA` (its money is handed back from the drawer); one counted in a closed session leaves the session's frozen figures as they are, and its reversal credits the cash account outside any session. The issuer, the session's cashier, still cannot void it (E15). The same holds for the system's void of a rejected sale (UC-SAL-003 A2).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular venta". The dialog names the sale, its DTE and its entries, and says: the DTE is cancelled at SAT through the certifier, which cannot be undone; the entries are reversed and the stock returns; the sale stays visible as annulled; the deadline (`voidableUntil`). It asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/sales/{id}/void` with `{ "reason": "…" }`, `If-Match: "<version>"` and an `Idempotency-Key` |
| 3 | System | Checks a certifier is configured (E13); validates the body (`reason` 1 to 500 after trimming); reads the sale and refuses its issuer (E15) before A3 asks the certifier anything |
| 4 | System | In one transaction, locks the sale `FOR NO KEY UPDATE` where the id matches and checks, in this order:<br>- the user is not its issuer (E15, again under the lock);<br>- it is `EMITIDA` / `CERTIFICADO` (E3, E4);<br>- the version (E9);<br>- today in Guatemala is on or before `SalesParameters.dteCancellationDeadline(saleDate)` (E5);<br>- no collection applies to it (E6; 7b-2: the sale's `CONTABILIZADO` receipts read through `receipt_application_sale_idx` under the sale's lock, which every receipt writer takes first);<br>- an asset sale only (slice 19c): `FixedAssetSales.checkVoid`, under the depreciation's advisory lock and its assets' locks, refuses a later open month's run that skipped one of them (E17) and checks the disposal entries' period;<br>- `Postings.checkVoid(SALE, id)` finds its period open, holding the period shared (E7).<br>Then sets `ANULACION_PENDIENTE` with the reason, who and when, raising the version; inserts the `CANCEL` outbox row and the `audit_event` `sale.void_request`; stores the answer for the key. Commits |
| 5 | System | After the commit, claims the outbox row and calls `FelCertifier.cancel(sale, reason)` |
| 6 | System | The certifier answers `CANCELLED`. In one transaction:<br>- locks the sale (still `ANULACION_PENDIENTE`) and, on credit, the customer;<br>- reverses the entries through `Postings.voidFor(SALE, id, reason)`: the period shared and open, the next `RV` numbers, each reversal on its entry's date (UC-JRN-004 step 5);<br>- gives the stock back through `StockEntries.saleReturn`: an `ANULACION_VENTA` per `VENTA`, in the reverse order of the exits, dated today's business date, each of its `VENTA`'s quantity and value;<br>- sets `ANULADA` / `ANULADO` with `fel_cancelled_at`, who and when, raising the version (on credit the balance trigger lowers `customer_balance`);<br>- marks the outbox row done and inserts the `audit_event` `sale.void` |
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
| 1 | System | Today is after the sale's cancellation deadline, **the last day of the sale's own month** (a-12, slice 15d stage 1, 2026-12-12; before it, the month after). Answers `422` with `params.until` (ISO date) |
| 2 | Web | Says the DTE can no longer be cancelled and a credit note is the route (UC-SAL-036, slice 15d); "Anular venta" is not offered after `voidableUntil` |

**E6: Collections applied** (at Step 4) [api] `SAL_HAS_COLLECTIONS` (BR-SAL-009), designed with 7b-1, live with 7b-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A posted collection applies to the sale (its balance is below its total). Answers `409` with `params.balance` and `params.total`. In 7b-1 no collection existed, so it was never raised (until 7b-2 `SaleService.requestVoid` carried only a comment at this check, and a sale's balance was its total). **7b-2** (designed and built 2026-11-25): a `CONTABILIZADO` receipt applies to the sale; the check runs as written, nothing changes and the certifier is not asked; the database refuses the sale's `ANULACION_PENDIENTE` (and `ANULADA`) while one does ("Entities", "The receipts"). A voided receipt does not count. Tested under UC-SAL-009 (TC-SAL-009-16, TC-SAL-009-17) |
| 2 | Web | Says the collections must be voided first; 7b-2: the sale's page disables "Anular venta" with the reason and lists its receipts for a user with `receipt.read` (UC-SAL-002) |

**E7: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the sale's date is closed (`Postings.checkVoid`). Answers `409` with `year` and `month`; nothing changes, the certifier is not asked. Since slice 13b the month checked is that of the sale's entries (a sale posted late is in the month it posted, BR-JRN-018), and it stays strict for a sale (`Postings.checkVoid` with `keepDate`): a sale after its closed month is undone only by a credit note (BR-JRN-019, a-12; TC-JRN-004-38, TC-TRE-013-18). Only a cancellation already pending when a forced close shuts its month is reversed today, when the certifier confirms it (BR-SAL-013; ADR-0023 amendment 2, accepted 2026-12-08; TC-PER-003-26). |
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

**E15: The issuer voids it** (at Steps 3 and 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user issued the sale (`created_by`), administrator included. Answers `422` with `params.document` `SALE`; nothing changes, no certifier is asked (not even A3's `find` for a pending sale) and no outbox row is written. The database refuses the void request too (`sale_guard`: `void_requested_by` equal to `created_by`). The system's void of a rejected sale (BR-SAL-013) is not a person's void and is not barred |
| 2 | Web | For the issuer, the sale's page shows "Anular venta" disabled with "Usted emitió esta factura: debe anularla otra persona." under the header (UC-SAL-002) |

**E14: Waited too long for a lock** (at Steps 4 and 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of the sale, the customer or a product, holds it past the lock timeout. At step 4: `503` with `Retry-After`, nothing changes. At step 6: the sale stays `ANULACION_PENDIENTE` with the DTE cancelled, and the worker completes the reversal (A2) |

**E16: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale received on a bank account whose bank line is matched in a `CERRADO` bank reconciliation: `Postings.checkVoid` locks the sale's live entries `FOR NO KEY UPDATE` and asks treasury's `ledger.api.EntryVoidHolds`, among the local checks of step 4, so the certifier is never asked to cancel the DTE. A reconciliation cannot close while the sale is `ANULACION_PENDIENTE` (UC-TRE-013 E8), so the reversal of step 6 is never refused by it. Tested under UC-TRE-013 (TC-TRE-013-10; the close's hold, TC-TRE-013-04). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). A match in an `ABIERTO` reconciliation does not stop the void (the match then names a voided entry, UC-TRE-011 A2). Since slice 13b unchanged for a sale: its void keeps its entries' month, a closed one refusing first (E7, BR-JRN-019, a-12), so its reversal never falls after a closed statement's month (BR-TRE-013 as revised by conflict #14; TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024, by a holder of `bank.approve`) |

**E17: A later month's depreciation run skipped a sold asset** (at Step 4) `AST_LATER_RUN_SKIPPED` (BR-AST-019), since 2026-12-10

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An asset sale only (slice 19c), in `FixedAssetSales.checkVoid` before the sale's own period check (E7; the depreciation's advisory lock comes before the period's row, as at the issue): under that lock and the assets' locks, a live run of a month that starts after the sale's date and is still `OPEN` skipped one of its assets that would depreciate in it once `ACTIVO` (a month closed since does not hold it, BR-AST-018). `409` with `params.year` and `params.month` of the latest such month and `params.movement` (the asset's disposal movement); nothing changes and the certifier is not asked. The certifier's rejection, and a certified sale's cancellation once requested, are not refused: the asset returns `ACTIVO` and the close's depreciation check shows the month it missed (user, 2026-12-10). Tested by TC-SAL-004-16 |
| 2 | Web | Says that month's depreciation is voided first (UC-AST-009) |

**E18: A payroll deduction applies to it** (at Step 4) `SAL_SALE_HAS_PAYROLL_DEDUCTION` (BR-PRL-034) (revision 20f, designed 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Checked beside E6, under the sale's lock: a live `sale_payroll_deduction` (an approved payroll run's, not released) applies to the sale, so `409`; nothing changes and the certifier is not asked. The run's void (UC-PRL-025) releases it first. The database's sale-void guard refuses it too, as it refuses a sale with a receipt applied. Tested by TC-SAL-048-04 |
| 2 | Web | Says the sale has payroll deductions ("Cuotas de nómina") and names the run |

**E19: A live sale applies the advance** (at Step 4) `SAL_ADVANCE_APPLIED` (BR-SAL-033, BR-SAL-034) (slice 14f stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Beside E6, under the sale's lock (an applying sale locks its advances first): an advance some `EMITIDA` sale applies: `409` with `params.sales` (their numbers); nothing changes and the certifier is not asked. The applying sale's void frees it; the database's `sale_advance_holds` refuses a void request on an applied advance too (TC-SAL-003-81). Tested by TC-SAL-003-78 |
| 2 | Web | Says which invoices apply the advance |

**E20: A note stands on the sale** (at Step 4, since slice 15d) `SAL_HAS_NOTES` (BR-SAL-043)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Beside E6, under the sale's lock: a note of the sale `AUTORIZADA`, or `ANULADA` with `stock_kept` (its returned goods stay in stock, so the sale's own exit cannot be returned): `409` with `params.notes` (their numbers); nothing changes and the certifier is not asked. A note's void frees it (a kept one never does: a correcting amount-only note is the path) |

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

**A5: A pre-invoice's sale** (at Step 6, and in UC-SAL-003 A2's rejection) (BR-BIL-011) (revision 21b, designed 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | When the sale is an `EMITIDA` pre-invoice's (`billing_bill.sale_id`), the transaction that sets it `ANULADA` also locks that pre-invoice `FOR UPDATE` (after the sale and the customer), sets it `ANULADA` and gives its extra services back (`PENDIENTE`), raising its version; the contract's period may then be generated again (UC-BIL-004 A2). The same holds for the system's void of a rejected sale. Tested by TC-BIL-010-05, TC-BIL-010-06 |

#### API Endpoint

`POST /api/v1/sales/{id}/void`: synchronous; the cancellation is attempted after the first commit within the request, A2 covers the rest. **`If-Match` required.** **`Idempotency-Key` required** (an action with an external, irreversible effect, `API_CONVENTIONS.md`, section 8). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "Se facturó al cliente equivocado; se emite de nuevo." }
```

**Sample Response** `200`, `ETag: "4"`: the sale with `"status": "ANULADA"`, `"felStatus": "ANULADO"`, `balance` 0, `voidReason`, `voidRequestedBy`, `voidedAt`, `voidedBy`, `fel.cancelledAt`, both entries `VOIDED`, and `reversal` `{ "number": "RV-2026-000011" }` and `costReversal` `{ "number": "RV-2026-000012" }`.

**Error codes:** `SAL_SALE_HAS_PAYROLL_DEDUCTION` (409, 20f, designed), `AST_LATER_RUN_SKIPPED` (409, slice 19c, an asset sale), `TRE_ENTRY_RECONCILED` (409, 10a), `JRN_VOID_BY_AUTHOR` (422), `SAL_STATUS_INVALID` (409), `SAL_FEL_PENDING` (409), `SAL_VOID_WINDOW_CLOSED` (422), `SAL_HAS_COLLECTIONS` (409, live with 7b-2), `SAL_FEL_CANCEL_REFUSED` (422), `SAL_CERTIFIER_NOT_CONFIGURED` (503), `JRN_PERIOD_CLOSED` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

`INV_MOVEMENT_BEFORE_LAST` comes only from the reversal of step 6, when a product's last movement is dated after today: the sale then stays `ANULACION_PENDIENTE` for the worker and an ops alert. `saleReturn` is an inflow, so no stock check refuses it.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-004-01 | Void on screen | A credit sale the spec issues as the seller, certified; the finance manager | "Anular venta", a reason, confirm | The notice; the page reads "Anulada" with the reason and the reversals' numbers | The customer's balance is back; the product's stock is back; the seller sees no "Anular venta" | e2e |
| TC-SAL-004-02 | Void reverses everything (UC-INV-003) | A certified credit sale with two product lines of one product and a service line | Void it | `200` | Both entries `VOIDED` with `RV` reversals dated the sale date mirroring them; two `ANULACION_VENTA` dated today, the last exit returned first, each of its `VENTA`'s quantity and value, shown in the kardex with the VTA number; the stock and value at the branch as before the sale; `customer_balance` down by the total; `ANULADA`/`ANULADO` with `fel.cancelledAt`; the simulator counted one `cancel` | api |
| TC-SAL-004-03 | The local checks come before the certifier | Sales: one rejected; one with a void already asked (the certifier unreachable); one dated in a closed period (closed after it was certified); one past its window (the test clock moved to two months later) | Void each | `409 SAL_STATUS_INVALID` with `status` and `felStatus` twice; `409 JRN_PERIOD_CLOSED`; `422 SAL_VOID_WINDOW_CLOSED` with `until` | The simulator counted no `cancel` for any; nothing changed; no `RV` number taken | api |
| TC-SAL-004-04 | The certifier refuses (E12) | The simulated certifier set to refuse the cancellation with `"5.3"` | Void a certified sale | `422 SAL_FEL_CANCEL_REFUSED` with `felCode` `5.3` | The sale back to `CERTIFICADO` with `fel.cancelRefusalCode`; the entries `POSTED`; no stock movement; `audit_event` `sale.void_request` and `sale.void_refused` WARNING | api |
| TC-SAL-004-05 | Unreachable, then the worker completes it (A2) | The certifier unreachable at the void | Void a certified sale; set it to succeed; run the worker | `200` with `ANULACION_PENDIENTE`; after the run `ANULADA`/`ANULADO` | During the pending state, UC-PER-003 on the sale's period answers `409 PER_DOCUMENTS_PENDING`; the reversal on the sale's date in its open period; `sale.void` CRITICAL with actor type `system`; a second void during the pending state `409 SAL_STATUS_INVALID` | api |
| TC-SAL-004-06 | A pending sale: resolved by `find`, or refused (A3, E4) | Sale P1 `PENDIENTE` after a timeout-after-success; sale P2 `PENDIENTE` after an unreachable certifier, the certifier still holding nothing | Void P1 with the version read while pending; void P2 | `200` (P1 certified by `find`, then voided); `409 SAL_FEL_PENDING` for P2 | P1's `sale.certify` and `sale.void` events; P2 unchanged and still `PENDIENTE` with its outbox row | api |
| TC-SAL-004-07 | Body, versions, key, audit | A certified sale at version 2 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "1"`; no `If-Match`; no key; the same key and body twice | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428`; `400` naming `Idempotency-Key`; the stored answer replayed | One `cancel` and one set of reversals only; `sale.void_request` WARNING and `sale.void` CRITICAL with the number, the reason and the reversals' numbers; the ledger's `journal_entry.void` and `journal_entry.post`; UC-JRN-004 never voids the entries by itself | api |
| TC-SAL-004-08 | Tenant isolation and no permission | A sale of tenant A | `POST` as a user of B with `sale.void`; as the seller (`sale.create` only); as the accountant | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `sale.void` twice | Nothing changes | api |
| TC-SAL-004-10 | The issuer cannot void it (E15, BR-APR-007) | A certified sale issued by a person holding `sale.create` and `sale.void`; a pending sale they issued (the certifier unreachable) | The issuer voids each; then the finance manager voids the certified one | `422 JRN_VOID_BY_AUTHOR` with `document` `SALE` twice; then `200` | The simulator counted no `find` and no `cancel` for the issuer's attempts; the sales unchanged (version, `fel_status`, no `CANCEL` outbox row, no `sale.void_request`); the finance manager's void completes | api |
| TC-SAL-004-11 | The database refuses the issuer's void request (BR-APR-007) | A certified sale | As the owner role: the request's `UPDATE` (`ANULACION_PENDIENTE` with reason, time, version + 1) with `void_requested_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second accepted (rolled back) | `sale_guard` | api |
| TC-SAL-004-09 | Two voids at once; a void and a stock movement at once | A certified sale; another with a product line, and a transfer of that product authorised at the same moment | Two voids of the first together; the void of the second and the transfer's authorisation together | One `200` (or `ANULACION_PENDIENTE`) and one `409 SAL_STATUS_INVALID` or `412`; the second pair both succeed in some order | One `cancel` only; no deadlock; the stock after both equals the stock before the sale less the transfer | api |
| TC-SAL-004-12 | A void mirrors the item's accounts and business lines (revision 12b) | A sale of an item whose class named its sales and cost accounts and BL1; then the class names none | Void it | `200`; each reversal mirrors its entry line by line, accounts and business lines included | The product stays fixed on 113010201 | api |
| TC-SAL-004-13 | A void returns the stock of a product no longer for sale (revision 12a-2, stage 2; BR-INV-017; in `integrations`) | A sale of a good, then the good turned off | Void the sale | `200` | The stock returns (`ANULACION_VENTA`) | api |
| TC-SAL-004-14 | A rejected asset sale is voided by the system and gives the asset back (slice 19c) | A certifier that rejects; an authorised asset | Issue the sale | `201`, the sale `ANULADA` / `RECHAZADO`; the asset `ACTIVO`, its movement `ANULADO` with the reason `Rechazo FEL …` | Both entries `VOIDED`; a new authorisation and sale go through | api |
| TC-SAL-004-15 | An asset sale whose month is closed is not voided (slice 19c, E7) | A certified asset sale in June; June closed | Void it | `409 JRN_PERIOD_CLOSED` | The asset `VENDIDO`, the movement `APLICADO`, the sale `EMITIDA` | api |
| TC-SAL-004-16 | An asset sale is not voided after its month, by a later run or by anything (slice 19c E17, a-12; in `assets`) | A certified asset sale in June; another asset depreciated in July's run | In July, void the sale | `422 SAL_VOID_WINDOW_CLOSED`: the window ended with June, so E17 is reached only inside the sale's own month | The asset `VENDIDO` and the sale `EMITIDA` after the refusal | api |
| TC-SAL-004-17 | The deadline is the end of the sale's own month (a-12, slice 15d stage 1; in `tax`, a unit test) | Sale dates on the first and the last day of a month, in December and in a leap February | `dteCancellationDeadline` of each | The last day of that same month (28 or 29 February); `voidableUntil` of UC-SAL-002 the same; a void the day after answers `422 SAL_VOID_WINDOW_CLOSED` (TC-SAL-004-03) | `SalesParametersTest` |

### UC-SAL-005: Sales book of a month

**Goal:** The accountant reads, prints or downloads the month's sales book: every DTE the company issued in the month with its base and IVA, and the month's summary.

**Description:** For one month, lists the sales that obtained a DTE (BR-INT-001): `CERTIFICADO`, `ANULACION_PENDIENTE` (still a valid DTE) and `ANULADO`. Since slice 13b (ADR-0023 amendment 3, accepted by the user 2026-12-08; provisional until the accountant answers a-73) a closed month's book never changes: a DTE is booked on `sale.book_date`, written once at its certification: its entry's date while the entry's month is open (a sale posted after its month closed, BR-JRN-018, so in the month it posts), else the day it is certified (a sale pending at a forced close); stored, so a later reopening of a month moves no DTE between books; a cancellation whose reversal falls after the DTE's book month (ADR-0023 amendment 2) leaves the DTE there as declared and adds a reversal row, every amount negated, in the month of the cancellation. A rejected sale has no DTE and no row. They come in chronological order: the sale date ascending, then the DTE's series and number, then `id`. Each row shows the receiver's NIT and name as issued, the DTE's type, series and number, and the internal number. Its columns are the taxed bases of goods and of services, the exempt amount, exports, the IVA and the total. A cancelled DTE stays as a row marked "Anulada" with zero amounts and is not summed. A sale `PENDIENTE` or `RECHAZADO` has no DTE and is left out (BR-SAL-011). A summary closes the month: the count of valid and cancelled documents and the total of each column (BR-REP-002). It is served by `reporting`, which reads the sales table directly, like the inventory book (UC-INV-007; `backend/CLAUDE.md`, "Modules"). `UseCase-FIN.md`, "Common to every report", applies: CSV, print, the common errors.

**Slice 19c** (built 2026-12-09): a sale of fixed assets is a goods sale in the book: its line is counted in the goods' base and IVA, with no product.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens Reportes, Libro de ventas, or changes the month |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-002, BR-INT-001, BR-SAL-011, BR-SAL-033, BR-APR-005

**Prototype:** `salesBook` L5289 (mapped at L5372, wrapper L6091-6092), `salesBookRender` L5294 (rows L5298, columns L5301, footer L5303). Deliberate differences: the parity table "Libro de Ventas".

**Slice 14f stage 3** (2026-12-11, BR-SAL-033): an advance is a row of the book as any certified sale, its base among the services; a sale applying advances is a row of its own DTE's amounts, the balance only (the advance's IVA was booked on the advance's own row).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de ventas"; the current month is chosen |
| 2 | Web | Sends `GET /api/v1/reports/sales-book?year=2026&month=11` |
| 3 | System | Validates the parameters. Reads, in one read-only transaction (one snapshot), the tenant's DTEs booked in the month through `sale_book_date_idx` (since slice 13b; before, by `sale_date` through `sale_book_idx`) and the reversal rows of the month through `journal_entry_reversal_idx` (`SalesBookService.BOOK`), one page plus one row, and the month's summary aggregated in SQL over all of them |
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

**A3: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir" |
| 2 | Web | A month of one page prints as shown. Otherwise the web reads every page of 200 from page 1, at most 5 000 rows (else "El rango es demasiado grande para imprimirlo desde la pantalla…" and no print). Each page is its own request and its own snapshot, so the web checks that the pages agree before printing: every page answered the same `summary`, no `saleId` repeats, and the rows number `summary.validCount` plus `summary.cancelledCount`. When they do not (a sale recorded or voided while the pages were read shifts the offset pages, repeating or skipping a row), it reads again once from page 1; when they still do not, it says "Los documentos del mes cambiaron mientras se preparaba la impresión. Vuelva a intentarlo en un momento." and does not print (since the fix round of slice 11a-1, L2 of its security review; `readWholeMonth` and `pagesAgree` in `reporting`'s `shared/print-pages.ts`, unit spec) |
| 3 | Web | Prints the print layout with the heading "REGISTRO DE VENTAS", "OPERACIÓN DEL MES · {01/MM/AAAA} AL {fin}" and the month's summary |

#### API Endpoint

`GET /api/v1/reports/sales-book`: synchronous, read-only.

- **Parameters:** `year`, `month` (both required). **Offset pagination** (`page`, `size`; default 50, at most 200). No sort parameter: the order is the book's (date, then the DTE's series and number, then `id`), served by `sale_book_date_idx` (by the booked date since slice 13b; `sale_book_idx` dropped 2026-12-10).
- **Row:** `{ saleId, saleDate, bookedOn, reversal, dteType: "FACT", dteSeries, dteNumber, number, receiverNit, receiverIdKind, receiverName, cancelled, goodsBase, servicesBase, exempt, exports, vat, total }`. `exempt` is the total of an exempt sale, whose bases are then 0; `exports` is always 0 in 7b-1; on a cancelled row every amount is 0. Since 13b `bookedOn` is the day the row is booked and `reversal` marks a reversal row, whose amounts are negated (`cancelled` false on it); the order is the day booked, then the DTE's series and number, then `id` (`sale_book_date_idx`'s; a DTE and its reversal row are never in one month). The web shows "Registrada el {fecha}" or "Anulada el {fecha}: reversión de un mes ya declarado" under the date, and "Reversiones" in the summary when there are any; the CSV adds "Registrada" and "Reversión" after "Interno". `receiverIdKind` (T-AR stage 2) is `NIT`, `CUI` or `CF`: the CSV has it as the column "Documento" before "NIT o CUI", and the screen shows "CUI" before a CUI. How a CUI appears in the legal book is for the accountant (N-22).
- **`summary`:** `{ validCount, cancelledCount, reversalCount, goodsBase, servicesBase, exempt, exports, vat, total }` over the whole month, in every page.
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
| TC-SAL-005-02 | Which sales and their columns | This month: a certified taxed sale with goods and services; a certified exempt sale; a pending one (the certifier unreachable); a rejected one; a voided one; one with a void pending; last month's certified sale; (T-AR) a certified sale to a person identified by a CUI | `GET /reports/sales-book` for this month | `200` | Five rows (the person's with `receiverIdKind` `CUI` and its CUI, the taxed sale's `NIT`): the taxed sale with `goodsBase` and `servicesBase` from its lines and its IVA; the exempt one with `exempt` = its total, bases 0; the voided one `cancelled` with amounts 0; the void-pending one as valid. Not the pending or the rejected one, nor last month's. Order by date then DTE number; `summary` the sums of the valid rows, `validCount` 4 (the void-pending counted), `cancelledCount` 1 | api |
| TC-SAL-005-03 | Paging, CSV and parameters | 120 certified sales this month | `size=50` pages 1 to 3; `Accept: text/csv`; no `month`; `month=13`; `year=2025&month=12`; next month; `sort=total` | Pages of 50, 50 and 20 with the same `summary` each; the CSV with 120 rows and the summary, `report.export` written; `400 QUERY_PARAM_INVALID` five times | The CSV's amounts as decimal text, a receiver's name starting with `=` prefixed (the common CSV rule); (T-AR) the columns "Documento" (`NIT`, `CUI` or `CF`) and "NIT o CUI" | api |
| TC-SAL-005-05 | A closed month's book never changes (slice 13b, ADR-0023 amendment 3) | On 20/10: a certified sale, one cancelled within October, one whose cancellation waits, one waiting for its certification; another company's sale waiting; October closed by force on 01/12 | The certifier answers on 01/12 (the cancellation done, the waiting sale certified; the other's rejected); October's, November's and December's books | October's answer identical to the one before the close, in both companies; December: the late certified sale (`bookedOn` 01/12) and the cancellation's reversal row (every amount negated) | `validCount` 1, `reversalCount` 1, total their sum; November empty; the rejected sale in no book | api |
| TC-SAL-005-06 | A credit note is a negative NCRE row of its month (slice 15d) | A certified sale with its certified credit note NCV, a cancelled note, and an exempt sale's note | The month's sales book | The note's row with `dteType` NCRE and every amount negated; the cancelled note at zero and marked cancelled; the exempt sale's note negative in the exempt column | | api |
| TC-SAL-005-04 | Tenant isolation and no permission | Certified sales in tenants A and B; the seller (no `report.read`) | `GET` as a reader of B; as the seller | Only B's rows and summary; `403 AUTH_FORBIDDEN` with `report.read` | | api |

**Receivables and receipts (increment 7b-2).** Designed 2026-11-25; the list approved by the user that day. A receipt collects money a customer paid and applies it to the customer's certified credit sales (BR-SAL-017); it is received in cash or into a bank account (BR-SAL-018), posts its entry `IN` at once (BR-SAL-019) and is voided by a finance manager (BR-SAL-020). Statuses: `CONTABILIZADO` → `ANULADO` (the supplier payment's posted statuses; a receipt has no pending state). Web routes: `/ventas/cuentas-por-cobrar` ("Cuentas por cobrar", menu "Ventas", for `sale.read`), `/ventas/cobros` ("Cobros", menu "Ventas", for `receipt.read`), `/ventas/cobros/nuevo` (for `receipt.create`; `?cliente=` chooses the customer, `&venta=` prefills one sale) and `/ventas/cobros/{id}`.

**The receipt's shape** (`ReceiptResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `number` | `REC-YYYY-NNNNNN` |
| `status` | `CONTABILIZADO`, `ANULADO`; since 10a-2 (built 2026-11-27) `DEVUELTO` (its cheque was returned, UC-SAL-011) |
| `customer` | `{ id, code, legalName, nit, status }` |
| `receiptDate`, `currency` | ISO date; `GTQ` |
| `form` | `EFECTIVO`, `TRANSFERENCIA`, `DEPOSITO`, `CHEQUE` |
| `bankAccount` | `{ id, name, bankName, accountNumber, active }` for a bank form; `null` for `EFECTIVO`. Named only for a session holding `bank.read` (the user's decision 2026-11-25, as the sale's `receivedIn.bankAccount`): without it a bank form's answer keeps its `form` and has no `bankAccount` key, and the web shows the form without the account (TC-SAL-008-05) |
| `debitAccount` | `{ id, code, name }`: the account the entry debits, read at recording (the `CASH` role's, or the bank account's ledger account). A bank form's is named only for `bank.read`, as `bankAccount` (security review M1, 2026-11-25): without it the key is absent, since the bank's ledger account names the bank, and the web shows "Banco"; a cash receipt always names it (TC-SAL-008-05) |
| `reference` | The bank's reference, the deposit slip's number or the customer's cheque number; for `EFECTIVO` text or `null` |
| `amount`, `applicationCount`, `notes` | Cents; 1 to 50; text or `null` |
| `entry`, `reversal` | `{ id, number, status }` of its entry (from `Postings.states`); `{ id, number }` of the reversal, `null` until voided |
| `recordedBy` | `{ id, name }` |
| `cashSession` | 7d: `{ id, number, branch: { id, code, name } }` of the session that counts an `EFECTIVO` receipt, else `null` (TC-POS-002-07) |
| `voidReason`, `voidedAt`, `voidedBy` | `voidedBy` `{ id, name }`; all `null` unless `ANULADO` |
| `return` | Since 10a-2 (built 2026-11-27): the live return of a `DEVUELTO` receipt (UC-SAL-011's shape), else `null` |

The detail (UC-SAL-008) adds `applications` `[{ lineNo, sale: { id, number, dteSeries, dteNumber, saleDate, dueDate, total, balance, status, felStatus }, amount }]` in `lineNo` order, `balance` each sale's balance now; since 10a-2 (built 2026-11-27) also `returns`, every return of the receipt, newest first (UC-SAL-011).

**The choices of the receipt page** come from the readers' own endpoints: customers from `GET /api/v1/customers` (UC-CLI-001, `customer.read`, any status: BR-SAL-017), the customer's open sales from UC-SAL-001 (`customerId`, `open=true`, `sort=dueDate`, `sale.read`), bank accounts from UC-TRE-001 (`active=true`, `bank.read`). `TESORERIA` holds each; `CONTADOR` holds `customer.read` and `sale.read` but not `bank.read`, so its page offers "Efectivo" only and the server refuses a bank form from it (UC-SAL-009 E4, the stance of UC-SAL-003 E17).

### UC-SAL-006: See the receivables aged by customer

**Goal:** The treasurer, the finance manager, the accountant or a sales manager sees what each customer owes at a date and how overdue it is.

**Description:** For a date `asOf` (today in Guatemala by default, never after today), one row per customer with an open balance: the total and its split by days past each sale's due date (current, not yet due; 1-30; 31-60; 61-90; 91-120; over 120, since T-AR) (BR-SAL-004, BR-SAL-021), and a totals row. At `asOf`, a credit sale counts when it is dated on or before `asOf`, was never rejected by the certifier, and is not annulled on or before `asOf` (the business date of its annulment), with its balance at that date: its total less the applications of its receipts dated on or before `asOf` that are `CONTABILIZADO`, or `ANULADO` with a void business date after `asOf`; **10a-2** (designed and built 2026-11-27, BR-SAL-021 as revised; tested under UC-SAL-011, TC-SAL-011-09): a receipt whose cheque was returned on or before `asOf` by a return not voided on or before `asOf` does not count, and one returned after `asOf` still does (a `DEVUELTO` receipt counts up to its return's date). A sale pending certification or with its cancellation pending counts (it is in the customer's balance, BR-CLI-005), so at today the total equals the stored balances (C-005). A sale collected in full at `asOf` is left out, and `saleCount` counts the sales with a balance above 0. The screen "Cuentas por cobrar" shows the tiles of the buckets and the table; a customer's row opens its open sales (UC-SAL-001 with `customerId` and `open=true`), and for a user with `receipt.create` "Cobrar" opens the receipt page with the customer chosen (UC-SAL-009 A1). Print and CSV as the books. Served by `sales` (as the payables aging is served by `purchasing`), with the CSV writer of `platform`.

**Its total for the home page** (slice 11a-2, designed and built 2026-11-30, stage 1): `sales.api.ReceivablesTotal.at(asOf)` answers this use case's total at a date, the sum of the stored balances (C-005) at today, for the home page's "Cuentas por cobrar" (UC-REP-003, `UseCase-REP.md`, "Entities"). It is one home for the figure: `reporting` does not copy this statement.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Ventas, Cuentas por cobrar; changes the date or the customer filter |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-SAL-004, BR-SAL-021, BR-SAL-022, BR-CLI-005, BR-PRL-034, BR-APR-005

**Prototype:** `VISTAS.cartera` L1933-1973. Deliberate differences: the parity table "Cuentas por cobrar".

**Revision 20f** (designed 2026-12-11, BR-PRL-034, BR-CLI-005 as revised): a sale's balance at `asOf` is also less its payroll deductions that count at `asOf` (a deduction counts from the day its run was approved until the day the run's void released it), as a receipt application counts; so the aging at today still equals C-005. The answer's shape does not change. Tested by TC-SAL-047-03.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cuentas por cobrar"; the date is today |
| 2 | Web | Sends `GET /api/v1/receivables` |
| 3 | System | Validates the parameters; reads under RLS, in one read-only transaction (one snapshot), the credit sales that count at `asOf` with their balance at `asOf` (less the receipts that count at `asOf`), ages each by `asOf − dueDate` in days (0 or less: current), sums by customer and bucket, keeps the customers with a balance above 0, orders them, one page plus one row, the count and the totals of all rows |
| 4 | System | Answers `200` with the rows, `totals`, `asOf` and `page` |
| 5 | Web | Shows the tiles (Total por cobrar, Corriente, 1–30, 31–60, 61–90, 91–120, Más de 120) and the table (Cliente with its code, NIT, Facturas, Saldo, Corriente, 1–30, 31–60, 61–90, 91–120, +120; 61–90 in the warning tone and 91–120 and +120 in the error tone) with the totals row, an empty bucket as "—"; the customer's legal name opens "Facturas de venta" filtered by the customer and "Con saldo" (the row itself is not a link, parity P7); "Cobrar" on each row for a user with `receipt.create`; "Imprimir" (A3) and "Descargar CSV" (A4); an empty answer shows "Sin saldos pendientes" / "No hay ventas al crédito por cobrar.". Since slice 11b (designed 2026-12-01; `UseCase-REP.md`, "Web of slice 11b"), under the tiles the chart "Antigüedad": `bba-column-chart`, one column per bucket in order (Corriente, 1–30, 31–60, 61–90, Más de 90) from the answer's `totals` (every customer, not the page; the customer's alone with A2, the title naming it), one hue in steps from the newest bucket to the oldest, with "Ver tabla" (Antigüedad, Saldo, "Total" equal to the tile "Total por cobrar"); no chart when the answer is empty; it prints with the report (A3) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `asOf` not a date, after today (Guatemala) or before 2026-01-01; `customerId` not a UUID; an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A past date** (at Step 1) (BR-SAL-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an earlier date |
| 2 | System | A sale dated after it is left out; one annulled after it counts as open at it; a receipt dated after it does not lower a balance, and one voided after it does; a receipt returned after it does too, and one returned on or before it does not, unless its return was voided by then (10a-2); the due dates are aged against it |

**A2: One customer** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `customerId` (the customer picker, or the link "Antigüedad" on the customer's page) |
| 2 | System | One row (or none) and the totals of that customer |

**A3: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Imprimir" |
| 2 | Web | Reads every page of the report with the same date, customer and sort (the screen pages by 50), then opens the browser's print dialog on the print layout the books use (`design-system`, `patterns.md`, "Print"): a heading only paper shows (the company, "Cuentas por cobrar · Antigüedad de saldos", the date and the customer when filtered), the table with every row and the totals, no filters, tiles or buttons |

**A4: CSV** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV" sends the same request with `Accept: text/csv` |
| 2 | System | Answers every row (not only the page) and the totals as its last row, as `antiguedad-cuentas-por-cobrar-<asOf>.csv` in the common format of `UseCase-FIN.md`, "Common to every report" (Spanish headers, amounts as decimal text, the formula prefix), and writes the `audit_event` `report.export` (entity type `report`; `after` holds the report's name `RECEIVABLES_AGING` and its parameters). One row per customer with a balance, so no size limit applies (a company has hundreds of customers) |

#### API Endpoint

`GET /api/v1/receivables`: synchronous, read-only. **Offset pagination** (`page`, `size`; default 50, at most 200).

- **Filter whitelist:** `asOf` (default today in Guatemala, not after it, not before 2026-01-01), `customerId`.
- **Sortable fields:** `total`, `name` (the customer's legal name); default `-total` (balance descending, then the customer's code, then its id).
- **Item:** `customer` `{ id, code, legalName, nit, status }`, `saleCount`, `total`, `current`, `due1To30`, `due31To60`, `due61To90`, `due91To120`, `dueOver120` (cents; T-AR: `dueOver90` split in two, N-19 b). `totals` carries the same sums over all rows (not only the page).
- **Reads:** the tenant's credit sales (the clause "not annulled on or before `asOf`" keeps the annulled ones in play; as measured a scan of the tenant's sales, `sale_customer_idx` for one customer), each with the applications that count through `receipt_application_sale_idx` joined to their receipts by primary key; one customer through the same index. The customer's stored `customer_balance` is today's total, used by UC-SAL-003 and UC-CLI-008, not by this report, whose buckets follow `asOf`. Plans with the migration `sal_receipt`.
- `Accept: text/csv` answers the file of A4.

**Counts:** `page.total` is a COUNT of the customers with a balance in the same aggregate, and `totals` a SQL SUM over all of them (justified: rule 2 of `db/CLAUDE.md`, "Counters": the `asOf` filter is free, and a stored figure per bucket cannot follow it; measured 9 ms per aggregate with 6 500 live credit sales of one company, two aggregates per request, below rule 3's 12 ms; revisit at about 9 000 live credit sales of one company; db-reviewer 2026-11-25), as UC-PAY-005.

**Sample Response** `200`

```json
{ "asOf": "2026-11-25",
  "items": [ { "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A.", "nit": "56781234", "status": "ACTIVO" },
               "saleCount": 3, "total": 1650000, "current": 1100000, "due1To30": 550000, "due31To60": 0, "due61To90": 0, "due91To120": 0, "dueOver120": 0 } ],
  "totals": { "saleCount": 3, "total": 1650000, "current": 1100000, "due1To30": 550000, "due31To60": 0, "due61To90": 0, "due91To120": 0, "dueOver120": 0 },
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-006-01 | Receivables on screen | A credit sale the spec issues as the seller (`ventas@example.test`) to a seeded credit customer of the first demo company, certified | The treasurer (`tesoreria@example.test`) opens "Cuentas por cobrar" | The customer's row with the sale under "Corriente"; the tiles and the totals row | A row opens "Facturas de venta" filtered by the customer and "Con saldo"; "Cobrar" opens the receipt page with the customer chosen; the auditor sees the report and no "Cobrar"; in `finally` the finance manager voids the sale | e2e |
| TC-SAL-006-02 | Buckets at their limits | One customer with credit sales due on `asOf`, and 1, 30, 31, 60, 61, 90, 91, 120 and 121 days before it; one due after `asOf` | `GET /receivables?asOf=…` | Current: the one due on `asOf` and the one due after; 1-30: 1 and 30; 31-60: 31 and 60; 61-90: 61 and 90; 91-120: 91 and 120; over 120: 121 (T-AR); no `dueOver90` | `total` is the sum of the buckets; `saleCount` 11 | api |
| TC-SAL-006-03 | A past date (BR-SAL-021) | The test clock at D + 20; credit sales: S1 dated D − 10 (100 000); S2 dated D + 2; S3 dated D − 5, voided on D + 10; S4 dated D − 5, voided on D − 1; S5 rejected by the certifier; S6 pending certification (the certifier unreachable) dated D − 1; receipts on S1: 40 000 dated D − 2; 10 000 dated D − 1 and voided on D + 15; 20 000 dated D + 1 | `asOf` = D, D + 16, D + 20 | At D: S1 with 50 000 (100 000 − 40 000 − 10 000), S3 whole, S6 whole; not S2, S4 or S5. At D + 16: S1 with 40 000 (the second receipt voided by then, the third dated after D counts), S2 whole, S6; not S3 or S4. At D + 20: the same | Each aged against its `asOf`; a cash sale never appears; the rejected sale at no date | api |
| TC-SAL-006-04 | Order, sort and totals | Three customers with balances 300, 500 and 500 (codes 2 and 1 for the 500s); a customer whose only sale is collected in full; one whose only sale is voided | none; `sort=name`; `sort=-name`; `sort=nit`; `size=1` | 500 (code 1), 500 (code 2), 300; names ascending, descending; `400 SORT_FIELD_INVALID` with `allowed`; one row with `hasNext` true | The collected and the voided customers are absent; `totals` over all three with `size=1`; `page.total` 3 | api |
| TC-SAL-006-05 | Invalid parameters | none | `asOf` tomorrow; `asOf=2025-12-31`; `asOf=25/11/2026`; `customerId=abc`; `size=201`; `foo=1` | `400 QUERY_PARAM_INVALID` five times with `params.param`, `400 PAGE_SIZE_INVALID` | | api |
| TC-SAL-006-06 | Tenant isolation and no permission | Credit sales in tenants A and B; the reviewer of purchases (no `sale.read`) | `GET` as a user of B; with A's customer as `customerId`; as the reviewer | Only B's; none; `403 AUTH_FORBIDDEN` with `params.permission` `sale.read` | `totals` count B's only | api |
| TC-SAL-006-07 | Print | As TC-SAL-006-01 | The treasurer presses "Imprimir" | The print dialog is asked for, with the paper heading ("Cuentas por cobrar", the date) and the rows on the print layout | The filters, the tiles and the buttons are not printed | e2e |
| TC-SAL-006-08 | CSV | 60 customers with balances, one whose legal name starts with `=` | `Accept: text/csv` | `200`, `Content-Disposition` `antiguedad-cuentas-por-cobrar-<asOf>.csv` | 60 rows and the totals row (not paged); amounts as decimal text; the name prefixed with an apostrophe; one `audit_event` `report.export` with the report's name and `asOf` | api |
| TC-SAL-006-09 | The aging at today equals the stored balances (C-005) | Three customers with credit sales, receipts, a voided receipt, a voided sale, a sale pending certification | `GET /receivables` at today | `200` | Each row's `total` equals the customer's `customer_balance`; `totals.total` their sum | api |
| TC-SAL-006-10 | The chart of the buckets (slice 11b) | As TC-SAL-006-01, with a second customer whose sale is more than 30 days overdue | The treasurer opens "Cuentas por cobrar"; moves along the columns with the keyboard; "Ver tabla"; filters one customer | The chart "Antigüedad" with five columns in the order Corriente, 1–30, 31–60, 61–90, Más de 90; each focused column's tooltip gives its bucket and amount; the table view's amounts equal the tiles, its "Total" the tile "Total por cobrar"; filtered, the chart is that customer's | The chart draws `totals`, not the page's rows (with `size` smaller than the rows, the same five amounts); in `finally` the finance manager voids the sales the spec issued | e2e |

### UC-SAL-007: List receipts

**Goal:** The user finds a receipt, the receipts of a customer or of a bank account, or those of a day.

**Description:** Returns the company's receipts, newest receipt date first, with filters by customer, status, form, bank account, dates and a search of the number or the reference. **10a-2** (designed and built 2026-11-27; tested under UC-SAL-011, TC-SAL-011-10): the status `DEVUELTO` ("Devuelto") is listed and filtered as the others. The screen "Cobros" shows the table; a customer's page lists its latest ten (UC-CLI-002, 7b-2).

| Field | Value |
|---|---|
| Primary Actor | Receipts reader |
| Trigger | Opens Ventas, Cobros; filters or searches; or "Ver todos los cobros" on a customer's page |

**Preconditions:** Permission `receipt.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-022, BR-APR-005

**Prototype:** none: the prototype has no receipts list (the parity table "Registrar cobro").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cobros" |
| 2 | Web | Sends `GET /api/v1/receipts` |
| 3 | System | Validates the parameters; reads the tenant's receipts with the filters under RLS, ordered, one page plus one row, with the customers' codes and names (`Customers.find`), the bank accounts' names (`BankAccounts.find`, only for a session holding `bank.read`) and the entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Número, Cliente, Forma, Cuenta (Caja, the bank account's name, or "Banco" without `bank.read`), Referencia, Monto, Estado, Partida); the number opens the receipt's page (the row itself is not a link, as the sales list, parity P7); "Registrar cobro" for a user with `receipt.create` (UC-SAL-009); the empty state "Aún no hay cobros registrados." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` or `form` outside its values (`status` `CONTABILIZADO`, `ANULADO`, and `DEVUELTO` since 10a-2), a `customerId` or `bankAccountId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

**E3: The bank account filter without `bank.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005; security review M1, 2026-11-25)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `bankAccountId` (a valid UUID) from a session without `bank.read` would tell which receipts went into that account, which the answers name only for `bank.read`: `403` with `params.permission` = `bank.read`, the convention of UC-SAL-009 E4 (a bank form needs it at recording) |
| 2 | Web | Offers the bank account filter only for `bank.read`, and leaves a `cuenta=` of an old link out of the query for a session without it |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `customerId`, `status` (repeated), `form` (repeated), `bankAccountId`, `from` and `to` (the receipt date, inclusive), `q`; they are kept in the URL |
| 2 | System | Keeps the receipts matching all of them; `q` matches the REC number or the reference anywhere, ignoring case; an id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/receipts`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200).

- **Filter whitelist:** `customerId`, `status` (repeatable), `form` (repeatable), `bankAccountId` (with `bank.read` only, E3), `from` and `to` (receipt date, no default: all dates), `q` (at most 50 characters).
- **Sortable fields:** `receiptDate`, `number`, `amount`; default `-receiptDate` (receipt date descending, then number descending, then `id`).
- **Indexes:** `receiptDate` is served by `receipt_date_idx`, `number` by `receipt_number_key`, `amount` by `receipt_amount_idx`; the customer filter by `receipt_customer_idx`, the bank account filter by `receipt_bank_account_idx`; the status and form filters and `q` read the tenant's receipts (a few thousand a year; plans with the migration `sal_receipt`).
- Items carry the receipt's shape (no `applications`); `bankAccount` only for `bank.read` (the shape, above).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193e7c4-3c00-7a10-8c01-000000000r01", "number": "REC-2026-000001", "status": "CONTABILIZADO",
               "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A.", "nit": "56781234", "status": "ACTIVO" },
               "receiptDate": "2026-11-25", "currency": "GTQ", "form": "TRANSFERENCIA",
               "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "accountNumber": "000-123456-7", "active": true },
               "debitAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A." },
               "reference": "TRF-551203", "amount": 1400000, "applicationCount": 2, "notes": null,
               "entry": { "id": "…", "number": "IN-2026-000004", "status": "POSTED" }, "reversal": null,
               "recordedBy": { "id": "…", "name": "Tesorería Demo" }, "voidReason": null, "voidedAt": null, "voidedBy": null,
               "version": 1, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-007-01 | List on screen | In the first demo company, a receipt the spec records as the treasurer with a reference unique to the run, of a credit sale the spec issues as the seller | The accountant (`contador@example.test`) opens "Cobros"; searches the reference | The row with its number, customer, form, amount and "Contabilizado" | A row opens the receipt's page; the auditor sees the list and no "Registrar cobro"; the seller has no "Cobros" in the menu; in `finally` the finance manager voids the receipt and the sale | e2e |
| TC-SAL-007-02 | Body and default order | Three receipts: two dated today (numbers 000002 and 000003), one yesterday | `GET /receipts` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `entry` with its `IN` number; a cash receipt's `bankAccount` `null` and `debitAccount` the `CASH` role's account; `page.hasNext` false and no `total` | api |
| TC-SAL-007-03 | Sort and invalid sort | Receipts with different amounts, two with the same amount | `sort=amount`; `sort=-number`; `sort=customer` | Amounts ascending with the id as tie break; numbers descending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-SAL-007-04 | Filters | Receipts of two customers, cash and into two bank accounts, one voided, on three dates | `customerId`; `status=ANULADO`; `form=EFECTIVO`; `form=TRANSFERENCIA&form=CHEQUE`; `bankAccountId`; `from`/`to`; `q` with part of a reference in lower case; `q=000002`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-SAL-007-05 | Invalid parameters | none | `status=APLICADO`; `form=TARJETA`; `customerId=abc`; `bankAccountId=abc`; `from=2026-13-01`; `from` after `to`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-SAL-007-06 | Tenant isolation and no permission | Receipts in tenants A and B; the seller (`sale.read`, no `receipt.read`) | `GET` as a user of B; with A's customer as `customerId`; as the seller | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `receipt.read` | A's numbers do not show | api |
| TC-SAL-007-07 | The bank account filter only for `bank.read` (E3, M1) | A deposit into a bank account; the accountant (`receipt.read` without `bank.read`) and the treasurer | `GET /receipts?bankAccountId=` as each | `403 AUTH_FORBIDDEN` with `params.permission` `bank.read`; `200` with the deposit | The refusal changes nothing | api |

### UC-SAL-008: See a receipt

**Goal:** The user reads a receipt, the sales it collected and its entry.

**Description:** Returns the receipt with its applications (each sale with its balance now), its entry and reversal, who recorded it and, once voided, the reason, who and when. The page shows the header (Número, Cliente, Fecha, Forma, Cuenta (Caja or the bank account with its ledger account), Referencia, Monto, Estado, Observaciones), the applications (Factura (VTA and the DTE's serie-número, a link to UC-SAL-002), Fecha, Vence, Total, Saldo, Monto aplicado), the entry's and the reversal's numbers as links (for a user with `journal.read`, UC-JRN-003), a void's reason, who and when, and "Anular cobro" for a user with `receipt.void` while it is `CONTABILIZADO` (UC-SAL-010). **10a-2** (designed and built 2026-11-27; tested under UC-SAL-011, TC-SAL-011-10 and TC-SAL-011-16): a `DEVUELTO` receipt shows "Devuelto" with its return (Fecha, Motivo, Partida, who recorded it, its reconciliation's month, and the statement line for `bank.read`) and the history of voided returns; "Registrar cheque devuelto" (UC-SAL-011) for `receipt.return` on a `CONTABILIZADO` `CHEQUE` receipt; "Anular devolución" (UC-SAL-012) for `receipt.void` on a `DEVUELTO` one, disabled for the return's author; "Anular cobro" disabled while `DEVUELTO` with "El cheque fue devuelto: anule primero la devolución."; and, while `DEVUELTO`, a link "Bloquear cliente" to the customer's stop (UC-CLI-008) for `customer.block` (no stop happens by itself).

| Field | Value |
|---|---|
| Primary Actor | Receipts reader |
| Trigger | Opens a receipt from the list, from a customer's or a sale's page, or from its entry (UC-JRN-003) |

**Preconditions:** Permission `receipt.read`.

**Postconditions (Success):** none; a read.

**Revision 14f stage 1** (2026-12-11, BR-SAL-035): the receipt carries `vatWithheld` (cents, 0 when none) beside `amount`, and each application its `vatWithheld` `{ amount, certificateNumber, certificateDate }` or `null`; the page shows "IVA retenido" on the header and on each line that withholds (slice 14f stage 4).

**Rules:** BR-SAL-017, BR-SAL-022, BR-SAL-035, BR-APR-005

**Prototype:** none: the prototype keeps the receipt (`S.cobros`, L1080-1085) and shows it nowhere. Deliberate differences: the parity table "Registrar cobro".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a receipt |
| 2 | Web | Sends `GET /api/v1/receipts/{id}` |
| 3 | System | Reads the receipt under RLS with its applications and their sales (each sale's balance through `receipt_application_sale_idx`), the customer, the bank account (only for `bank.read`), the debit account, the entry's and the reversal's numbers (`Postings.states`), and the names of who recorded and voided it |
| 4 | System | Answers `200` with the receipt's shape plus `applications`, and `ETag` |
| 5 | Web | Shows the page; "Anular cobro" follows the status and the user's permissions (the API decides), disabled with the reason for its recorder (BR-APR-007, UC-SAL-010 E9) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A voided receipt** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows "Anulado" with the reason, who and when, and the reversal's number as a link; no action is offered; each sale's "Saldo" is its balance now, which no longer counts this receipt |

#### API Endpoint

`GET /api/v1/receipts/{id}`: synchronous. Answers the receipt's shape plus `applications`; `bankAccount` only for `bank.read` (the shape, above). `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`, the applications only

```json
{ "applications": [ { "lineNo": 1, "sale": { "id": "…", "number": "VTA-2026-000001", "dteSeries": "SIM1A2B", "dteNumber": "1234567890",
                                              "saleDate": "2026-10-20", "dueDate": "2026-11-19", "total": 1100000, "balance": 0,
                                              "status": "EMITIDA", "felStatus": "CERTIFICADO" },
                      "amount": 1100000 },
                    { "lineNo": 2, "sale": { "id": "…", "number": "VTA-2026-000007", "dteSeries": "SIM1A2B", "dteNumber": "1234567931",
                                              "saleDate": "2026-11-10", "dueDate": "2026-12-10", "total": 550000, "balance": 250000,
                                              "status": "EMITIDA", "felStatus": "CERTIFICADO" },
                      "amount": 300000 } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-008-01 | Receipt page on screen | A receipt of two sales the spec records as the treasurer | The finance manager opens it from the list | The header, the two applications with their balances, the entry's number | The finance manager sees "Anular cobro"; the treasurer does not; a sale's link opens its page; in `finally` the receipt and the sales are voided | e2e |
| TC-SAL-008-02 | Body with applications and entry | A cash receipt of two sales, the second in part | `GET /receipts/{id}` | `200`, `ETag` | Applications in order with each sale's `balance` after the receipt (0 and the rest); `entry` `{ number: IN-…, status: POSTED }`; `bankAccount` `null`; `recordedBy` the recorder's name | api |
| TC-SAL-008-03 | A voided receipt | A receipt voided by the finance manager | `GET` it | `200` | `ANULADO` with `voidReason`, `voidedAt`, `voidedBy`; `entry.status` `VOIDED`; `reversal` with its `RV` number; each sale's `balance` back | api |
| TC-SAL-008-04 | Not found, tenant isolation, no permission | A receipt of tenant A; the seller (no `receipt.read`) | `GET` it as a user of B; a random id; `abc`; as the seller | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `receipt.read` | | api |
| TC-SAL-008-05 | The bank account only for `bank.read` (2026-11-25) | A receipt by transfer into a bank account and a cash receipt; the treasurer (`bank.read`) and the accountant (`receipt.read` without `bank.read`) | `GET /receipts/{id}` and `GET /receipts` as each | `200` each | The treasurer's answers name `bankAccount` (id and name), the accountant's keep `form` `TRANSFERENCIA` and carry no `bankAccount` key, and since 2026-11-25 (M1) no `debitAccount` key, on the page and in the list; the treasurer's name `debitAccount` (the bank's ledger account); the cash receipt answers `bankAccount` `null` and its `debitAccount` (the cash account) to the accountant | api |

### UC-SAL-009: Record a receipt

**Goal:** The treasurer or the accountant records what a customer paid, applied to the customer's certified credit sales, and it is in the books and in the customer's balance at once.

**Description:** Records a receipt of a customer, in any status (BR-SAL-017: a customer sent back to approval still owes), received in cash (`EFECTIVO`, into the `CASH` role's account) or by `TRANSFERENCIA`, `DEPOSITO` or `CHEQUE` into an active bank account of the company in GTQ with its reference (BR-SAL-018; a bank form needs `bank.read`), dated today or earlier, for an amount applied in full to 1 to 50 of the customer's `CERTIFICADO` credit sales, each up to its balance (partial allowed; no overpayment, no advance; BR-SAL-017). The page proposes the oldest due date first; the user may change every amount. In one transaction it takes the next `REC` number of the receipt date's year (BR-NUM-002), posts its entry `IN` through `ledger.api.Postings` (BR-SAL-019): the debit of the amount on the cash or bank account, and a credit per sale on the receivables account that sale's entry debited, with that sale's dimensions; marks the bank account as having movements (BR-TRE-008); and lowers the customer's balance by the amount (C-005). It needs no approval. **7d** (built 2026-11-26, `UseCase-POS.md`; its test cases are UC-POS-003's, TC-POS-003-05 and TC-POS-003-09): an `EFECTIVO` receipt names the branch where the cash is received (`branchId`) and needs the recorder's open cash session there, which counts it (BR-POS-004, E12); the receipt is stored with the session and its entry is unchanged (BR-SAL-019). So from 7d the treasurer records cash receipts through its own open session (`TESORERIA` gains `cash.operate`, the user's decision 2026-11-26), as `CONTADOR`, `ADMIN` and the new `CAJERO` do. **Since slice 14f stage 1** (2026-12-11, BR-SAL-035, the 14f list taken under the user's standing decision of 2026-12-11; a-39 a, c-88 b, provisional): a customer marked an IVA withholding agent (BR-CLI-017) pays a sale less the IVA it withholds; each application may carry that withholding (`vatWithheld`: from 1 cent to the sale's IVA, with the certificate's number and date), the application's amount being what it settles of the sale's balance, withholding included, so the amount received plus the IVA withheld equals the applications' sum; at most one live receipt withholds a sale. **What it cannot record:** the ISR a customer withholds (question a-09) stays as the sale's balance.

**7b-2 changes to built use cases** (their test cases are here, so those use cases keep their built status while 7b-2 is designed, the precedent of UC-SAL-003 and UC-PAY-008):

- UC-SAL-001 and UC-SAL-002, the sale's balance, `open`, `receipts`, "Pagada": TC-SAL-009-01, TC-SAL-009-21;
- UC-SAL-004 E6 live: TC-SAL-009-16, TC-SAL-009-17;
- UC-CLI-002, the customer's receipts and "Registrar cobro" (`UseCase-CLI.md`): TC-SAL-009-01;
- UC-CLI-008, a customer collected in full can be stopped: TC-SAL-009-20;
- UC-JRN-003 and UC-JRN-004, the document `RECEIPT`: TC-SAL-009-02, TC-SAL-010-08;
- UC-TRE-004 E6, a receipt sets `hasMovements`: TC-SAL-009-03.

The api tests live in `integrations` (`integrations.sal`), beside the sales' own: a receipt needs certified sales, and only the simulated certifier there certifies one (UC-SAL, "Implementation Status", "As built").

| Field | Value |
|---|---|
| Primary Actor | Collector |
| Trigger | "Registrar cobro" on the receipts list, on a customer's page (UC-CLI-002) or on a sale's page (UC-SAL-002), or "Cobrar" on a row of "Cuentas por cobrar" (UC-SAL-006); fills the page; "Registrar cobro"; confirms |

**Preconditions:** Permissions `receipt.read` and `receipt.create`; for the pickers `customer.read` and `sale.read`, and `bank.read` for a bank form (above). The customer has a `CERTIFICADO` credit sale with a balance. An open accounting period for the receipt date. For a cash receipt, the `CASH` role names an account.

**Postconditions (Success):**

- A receipt `CONTABILIZADO` with its number (the next of `REC` for the receipt date's year), applications, amount, form, bank account, `debit_account_id` and reference; since slice 14f its `vat_withheld` and `vat_withheld_account_id`, and each application's withholding with its certificate.
- Its entry `POSTED`: type `IN`, origin `SALES`, document `RECEIPT`, purpose `MAIN`, the next number of `IN` for the receipt date's year, `reference` the REC number.
- Each sale's balance lower by its application; `customer_balance` lower by the applications' sum (the amount, plus since slice 14f the IVA withheld); for a bank form, the bank account's `has_movements` set.
- An `audit_event` `receipt.record` (INFO) with the number, the customer's code, the receipt date, the form, the bank account's name, the reference, the amount, since 14f `vatWithheld`, the entry's number and the sales' numbers with their amounts (at most 50; since 14f each with its `vatWithheld`, `certificateNumber` and `certificateDate` when it withholds); and the ledger's `journal_entry.post`.

**Rules:** BR-SAL-035, BR-CLI-017, BR-TRE-018, BR-SAL-011, BR-SAL-017, BR-SAL-018, BR-SAL-019, BR-CLI-005, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-JRN-016, BR-PER-004, BR-NUM-001, BR-NUM-002, BR-APR-005, BR-POS-004

**Prototype:** `formCobro` L1904-1931 with `registrarCobro` L1049-1087, unreachable from the live screen. Deliberate differences: the parity table "Registrar cobro".

**Lock order:** the sales named `FOR NO KEY UPDATE` in id order → the customer (`Customers.lock`) → (7d, `EFECTIVO`) the recorder's open cash session at the branch `FOR SHARE` → the bank account (`markUsed` on its first movement, else `FOR SHARE`) → the `REC` counter → `Postings.post` ("Entities", "The receipts", "Lock order"). Slice 14f adds no lock: the agent mark is read under the customer's lock, the live withholdings of the sales under the sales' locks (every receipt writer and a return's void take them first), and the role `VAT_WITHHELD_RECEIVED`'s account with the other accounts.

**Revision 14f stage 1** (2026-12-11, BR-SAL-035): step 3 checks each withholding's shape and that the amount plus the IVA withheld equals the applications' sum (E2, E5); step 4, under the sales' and the customer's locks, that the customer is marked an agent (E14), that each withholding is at most the IVA agents' rate in force times its sale's IVA, half up (E16; the security review of 2026-12-11: 15 %, so the suggestion is also the most a person may type) and its certificate dated on or after its sale (E3), and that no other live receipt withholds the sale (E15); step 7 reads the role `VAT_WITHHELD_RECEIVED`'s account (E8); step 9 posts the withholding's line 2. The form suggests 15 % of a sale's IVA when its total is at least Q2,500.00 (BR-TAX-011's dated parameters) and shows the field only for an agent (slice 14f stage 4).

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): a receipt into a bank account by `TRANSFERENCIA` or `DEPOSITO` claims its reference in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) on that account as that kind, after the bank account is locked and before the counter (E13). A receipt by `CHEQUE` claims nothing: its number is the drawer bank's, and two customers' cheques may share one.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar cobro" (`/ventas/cobros/nuevo`). Fills: Cliente (with its info line: NIT, status and "Saldo CxC"), Fecha (today), Forma de cobro (Efectivo by default; Transferencia, Depósito and Cheque only for a user with `bank.read`), Cuenta bancaria (active bank accounts, for a bank form), Referencia (labelled "Número de transferencia", "Número de boleta de depósito" or "Número de cheque del cliente"; "Referencia (opcional)" for cash), Monto recibido, Observaciones. Below, the customer's open sales, oldest due date first (Factura: VTA and the DTE's serie-número; Fecha, Vence, Días vencida, Total, Saldo, "Monto a aplicar"); a sale pending certification or with its void pending is shown disabled with its state. Typing the amount fills "Monto a aplicar" oldest due first until the user types an amount on a line, after which a change of the amount received changes no line; opened from a sale (`&venta=`), a change of the amount goes to that sale, up to its balance; "Aplicar a las más antiguas" spreads oldest first again on demand (parity P1, 2026-11-25; `linesOnAmountChange` in `receipt-rules.ts`); the user may change each; the page shows "Aplicado" and "Por aplicar", which must be 0 to send. Clicks "Registrar cobro"; the confirmation names the customer, the amount, the form and the account, and says the receipt posts at once; confirms |
| 2 | Web | Sends `POST /api/v1/receipts` with the body (the sales with an amount only) and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; 1 to 50 applications, each sale once; the receipt date not after today in Guatemala and not before 2026-01-01; `bankAccountId` and `reference` as the form requires, the reference's characters); for a bank form checks the session holds `bank.read` (E4); checks the amount equals the sum of the applications (E5) |
| 4 | System | In one transaction: locks the named sales `FOR NO KEY UPDATE` in id order and checks each is the company's, of the customer and `CREDITO` (E3), and `EMITIDA` / `CERTIFICADO` (E6, BR-SAL-011); checks the receipt date is not before the latest of their sale dates (E3) |
| 5 | System | Locks the customer (`Customers.lock`, `FOR NO KEY UPDATE`) and checks it is the company's; its status is not checked (A4). **7d:** for `EFECTIVO`, reads the branch (an active branch of the company, E3) and the recorder's open cash session there `FOR SHARE`, else E12 (BR-POS-004) |
| 6 | System | For each application, reads under the sale's lock the applications of its `CONTABILIZADO` receipts (`receipt_application_sale_idx`) and checks the amount is not above the sale's balance (E7, BR-SAL-017) |
| 7 | System | Resolves the debit account (BR-SAL-018): for `EFECTIVO` the `CASH` role's account (`SystemAccounts.accountFor`, E8); for a bank form the bank account (`BankAccounts.find`): the company's, active, in GTQ (E3); on its first movement `markUsed(id, ledgerAccountId)`, else read again `FOR SHARE` and checked active and on the same ledger account (BR-TRE-008); its ledger account is the debit account |
| 8 | System | Takes the next `REC` number of the receipt date's year (`NumberSequences.next`, BR-NUM-002) |
| 9 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks: accounts posting and active, the dimensions each line requires and their state, but the active and the required-dimension checks of the copied credit lines (BR-JRN-016); the period of the receipt date open under a shared lock; the next `IN` number of the year (BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001). The entry:<br>- dated the receipt date; `reference` the REC number; `concept` "Cobro {REC} · {razón social}", plus " · {forma} {referencia}" for a bank form, cut at 200 characters;<br>- line 1 the debit of the amount on the debit account, with no dimension (description "{forma} · {referencia}", or "Efectivo");<br>- since slice 14f, when the receipt withholds IVA, line 2 the debit of the sum withheld on the role `VAT_WITHHELD_RECEIVED`'s account, with no dimension (description "IVA retenido por el cliente"), and the credits below start at line 3;<br>- lines 2 to n + 1 (3 to n + 2 with a withholding) the credits of the applications in line order, each on the account and with the branch, cost centre, business line and project of line 1 of its sale's entry (`Postings.lines`: the receivables account the sale debited, the sale's `debit_account_id`) (description "Abono a factura {VTA}"); none filled in (BR-DIM-002) |
| 10 | System | Inserts the receipt `CONTABILIZADO` with its entry, debit account and applications (the balance trigger lowers `customer_balance`); inserts the `audit_event` `receipt.record`; stores the answer for the `Idempotency-Key`. Commits |
| 11 | System | Answers `201` with the receipt (and its `applications`), `Location` and `ETag` |
| 12 | Web | Shows "Se registró el cobro {REC} por {Q} con la partida {IN}." and opens the receipt's page |

#### Error Flows

Every refusal saves nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.create` |
| 2 | Web | A user without it sees no "Registrar cobro" and no "Cobrar" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-017, BR-SAL-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer:<br>- `REQUIRED`: `customerId`, `receiptDate`, `form`, `amount`, `applications`; `applications[n].saleId`, `applications[n].amount`; `bankAccountId` and `reference` for `TRANSFERENCIA`, `DEPOSITO` or `CHEQUE`.<br>- `INVALID_FORMAT`: a date, a UUID, `reference` with a character outside letters, digits, dashes, slashes and spaces.<br>- `TOO_LONG`: `reference` over 40, `notes` over 500.<br>- `OUT_OF_RANGE`: `receiptDate` after today with `params.max`, or before 2026-01-01 with `params.min`; `applications` empty or over 50; `amount` or an application's `amount` below 1 or above 1 000 000 000 000; the applications' total above 1 000 000 000 000 on `applications` with `params.maxTotal` (the largest journal line, BR-JRN-012).<br>- `NOT_ALLOWED_VALUE`: `form` outside the four; `bankAccountId` on an `EFECTIVO` receipt; `currency` other than `GTQ`; 7d: `branchId` on a bank form.
- 7d: `REQUIRED` on `branchId` for `EFECTIVO`.<br>- `NOT_UNIQUE`: the second application naming a sale already named.<br>- `UNKNOWN_FIELD`: `number`, `status`, `debitAccountId`, `lineNo` or an unknown field.<br>- Slice 14f, on `applications[n].vatWithheld.*`: `REQUIRED` on `amount`, `certificateNumber` and `certificateDate`; `TOO_LONG` on `certificateNumber` over 30 (trimmed, one line); `OUT_OF_RANGE` on `amount` below 1 or above the application's amount (`params.max`), on `certificateDate` after the receipt date or today (`params.max`); `UNKNOWN_FIELD` inside it |
| 2 | Web | Shows each error under its field and line |

**E3: A reference cannot be used** (at Steps 4, 5 and 7) `VALIDATION_FAILED` (BR-SAL-017, BR-SAL-018, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each answers on its field:<br>- `REFERENCE_NOT_FOUND`: an id that is not a customer, sale or bank account of the company.<br>- `REFERENCE_NOT_ALLOWED`: a sale of another customer, or a `CONTADO` sale, on `applications[n].saleId`; a bank account in another currency on `bankAccountId` (none can exist until increment 10).<br>- `REFERENCE_INACTIVE`: an inactive bank account, or one found inactive or on another ledger account once locked, on `bankAccountId`.
- 7d: `REFERENCE_NOT_FOUND` or `REFERENCE_INACTIVE` on `branchId` for a branch that is not the company's or is inactive (an `EFECTIVO` receipt).<br>- `OUT_OF_RANGE`: a receipt date before the latest sale date of its applications, on `receiptDate` with `params.min` that date; since slice 14f a withholding's certificate dated before its sale, on `applications[n].vatWithheld.certificateDate` with `params.min` the sale's date.<br>Nothing is saved |
| 2 | Web | The pickers offer the customer's open credit sales and active bank accounts only; the date picker's minimum follows the chosen sales |

**E4: A bank form without `bank.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-SAL-018, BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `TRANSFERENCIA`, `DEPOSITO` or `CHEQUE` receipt from a session that holds `receipt.create` but not `bank.read` (`CONTADOR`): answers `403` with `params.permission` = `bank.read`, before any lock; nothing is saved and no number is taken. The same receipt in cash is recorded (the stance of UC-SAL-003 E17) |
| 2 | Web | "Forma de cobro" offers "Efectivo" only to a user without `bank.read` |

**E5: The amount is not applied in full** (at Step 3) `SAL_RECEIPT_UNAPPLIED` (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body's `amount` plus the IVA its applications withhold (since slice 14f) differs from the sum of its applications: above it, the rest would be an advance; below it, more is applied than was received. Answers `422` with `params.amount`, `params.applied` and `params.vatWithheld` (cents); nothing is saved |
| 2 | Web | The page refuses to send while "Por aplicar" is not 0, so this is a defence; it says the received amount must be applied in full |

**E6: A sale cannot be collected** (at Step 4) `SAL_SALE_NOT_COLLECTABLE` (BR-SAL-011, BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale named is not `EMITIDA` / `CERTIFICADO`, read under its lock: pending certification (it may still be rejected), with its void pending (its DTE is being cancelled), or annulled (voided or rejected since the page was opened). Answers `409` with `params.line` (1-based), `params.sale` (its number), `params.status` and `params.felStatus`; nothing is saved |
| 2 | Web | Reloads the customer's open sales and keeps the other amounts; a pending sale can be collected once certified |

**E7: An application above the sale's balance** (at Step 6) `SAL_RECEIPT_ABOVE_BALANCE` (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An application's amount is above its sale's balance (also when another receipt took it first). Answers `422` with `params.line` (1-based), `params.sale` (its number), `params.balance` and `params.amount` (cents); nothing is saved |
| 2 | Web | Marks the line and shows the balance now, formatted |

**E8: The cash account is missing** (at Step 7) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-SAL-018, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `EFECTIVO` receipt while the `CASH` role names no account; since slice 14f a receipt that withholds IVA while the role `VAT_WITHHELD_RECEIVED` names none. Answers `422` with `params.role` `CASH` or `VAT_WITHHELD_RECEIVED`; nothing is saved |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E9: The posting is refused** (at Step 9) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged:<br>- no period for the receipt date (`409`);<br>- the period closed (`409`, `year` and `month`);<br>- the cash or bank account inactive (`422`, its code);<br>- a dimension the cash or bank account requires (`422`, `line` 1, the debit, which carries none).<br>A receivables account or a dimension value of a credit line deactivated since the sale was issued is not refused, nor a dimension the receivables account requires now that the sale's line did not carry (BR-JRN-016, Draft: the user decides; if declined, these answer `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_INACTIVE` or `JRN_LINE_DIMENSION_REQUIRED` with `line` n + 1). Nothing changes and no number is taken Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the ledger's message for the code and keeps the page's values; for a closed period, that the receipt can be dated in an open period |

**E12: No open cash session** (at Step 5) `POS_SESSION_REQUIRED` (BR-POS-004), 7d (built 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `EFECTIVO` receipt from a person with no open cash session of their own at the branch named. Answers `409` with `params.branch` before any number is taken; nothing is saved. A bank form needs none. Since the fix round of 7d (2026-11-26, L1), the recorder must hold `cash.operate` now, checked before the session: else `403 AUTH_FORBIDDEN` with `params.permission` `cash.operate` (TC-POS-003-14) |
| 2 | Web | "Forma de cobro" offers "Efectivo" only to a user with `cash.operate`, with "Sucursal" proposed from the user's open session, and "Abrir caja" when there is none |

**E10: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`, or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second receipt, entry or number; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8: a receipt is money and a posting) |

**E11: Waited too long for a lock** (at Steps 4 to 10) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds a sale (a receipt, a void), the customer (a sale, a stop), the bank account, the `REC` or `IN` counter, or the period (a close) past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E13: Bank reference already used** (since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A transfer's or a deposit's reference is held on the bank account, as the same kind, by another live document of any module: `409` with `params.documentType` and `params.documentId`; nothing is saved and no number is taken |

**E14: Not an approved withholding agent** (at Step 4, since slice 14f) `SAL_VAT_WITHHOLDING_NOT_AGENT` (BR-SAL-035, BR-CLI-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A receipt withholds IVA while its customer, read under its lock, is not marked a withholding agent: `422` with no params; or is marked but not `ACTIVO` (the mark is a sensitive change waiting for its approval round, BR-CLI-004, or the customer is stopped or rejected; the security review of 2026-12-11): `422` with `params.status`. Nothing is saved and no number is taken; `receipt_insert_check` refuses the same at the insert |
| 2 | Web | The field shows only for an agent, so this is a defence; it says the customer must be marked an agent on its page |

**E15: The sale's IVA already withheld** (at Step 4, since slice 14f) `SAL_VAT_WITHHOLDING_TAKEN` (BR-SAL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another live (`CONTABILIZADO`) receipt withholds the IVA of a sale named with a withholding, read under the sale's lock: `409` with `params.line` (1-based), `params.sale` (its number), `params.receiptId` and `params.receipt` (its number); nothing is saved |
| 2 | Web | Names the receipt that withholds it; the person records the receipt without the withholding, or voids that receipt first |

**E16: Above the rate's share of the sale's IVA** (at Step 4, since slice 14f; the security review of 2026-12-11) `SAL_VAT_WITHHOLDING_ABOVE_RATE` (BR-SAL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A withholding above the IVA agents' rate in force on the receipt's date (BR-TAX-011, 15 % from 2026-01-01, provisional) times its sale's IVA (`vat_total`), rounded half up (never above the IVA itself): `422` with `params.line`, `params.sale`, `params.vat` (cents), `params.rateBp` and `params.max` (cents); nothing is saved. The database's `sale_receipts_hold` refuses the same at commit, with the rate written in it |
| 2 | Web | Marks the line and shows the most it may withhold |

#### Alternative Flows

**A1: From a customer's page, a sale's page or a row of "Cuentas por cobrar"** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Registrar cobro" on the customer's page (UC-CLI-002) or on a sale's page (UC-SAL-002), or "Cobrar" on the customer's row of "Cuentas por cobrar" (UC-SAL-006) |
| 2 | Web | Opens `/ventas/cobros/nuevo?cliente={id}` with the customer chosen and its open sales listed, oldest due date first (from a sale's page `&venta={id}` also fills that sale's balance as its amount and as the amount received); changing the customer clears the lines |

**A2: A partial application** (at Step 1) (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types an amount below a sale's balance |
| 2 | System | The sale keeps the rest as its balance, stays in "Con saldo" and in the aging, and can be collected again by another receipt |

**A3: A bank form** (at Step 7) (BR-SAL-018, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The debit goes to the bank account's ledger account. On the account's first movement `markUsed` sets its `has_movements`, so its ledger account no longer changes (BR-TRE-002, UC-TRE-004 E6); otherwise the account is read `FOR SHARE`. The receipt shows in the account's balance and general ledger, and is not a bank movement (BR-TRE-004). A `CHEQUE`'s reference is the customer's cheque number, not checked for uniqueness (cheques of different banks may share one) |

**A4: A customer not active** (at Step 5) (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is `PENDIENTE_VALIDACION`, `PENDIENTE_APROBACION` or `RECHAZADO` (a sensitive change sent it back, BR-CLI-004) with sales still open: the receipt is recorded as for an `ACTIVO` one. (An `INACTIVO` or `BLOQUEADO` customer has no open sale, BR-CLI-009, unless a receipt was voided after the stop: BR-SAL-020; it is collected the same way) |

**A5: A sale collected in full** (at Step 10) (BR-SAL-017, BR-CLI-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale whose balance reaches 0 stays `EMITIDA` / `CERTIFICADO`; UC-SAL-001 leaves it out of `open=true` and UC-SAL-006 out of the aging. A customer whose sales are all collected has a balance of 0 and can be stopped (UC-CLI-008) |
| 2 | Web | Its page and the list show "Pagada" |

**A6: What the customer withheld** (at Step 1) (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A customer marked an IVA withholding agent (BR-CLI-017) paid the invoice less the IVA it withheld, and handed over its certificate |
| 2 | User | Since slice 14f: types the money received as the amount and, on the sale's line, "IVA retenido por el cliente" (the form suggests 15 % of the sale's IVA from a total of Q2,500.00) with the certificate's number and date; the line applies the money and the withholding together, so the sale is settled by both |
| 3 | System | Posts line 2, the debit of the IVA withheld on the role `VAT_WITHHELD_RECEIVED`'s account (BR-SAL-019); the receipt's void or its cheque's return frees the withholding for another receipt (BR-SAL-035). The ISR a customer withholds still cannot be recorded (a-09): the sale stays partly open by it |

**A7: The database keeps the receipt, its applications and its entry** (at Step 10) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Whoever writes them (the application or a data fix), the guards and deferred checks of "Entities" ("The receipts") refuse a status change other than the void, a total that is not the applications', an application to a sale that is not a live certified credit sale of the customer dated on or before the receipt, applications above a sale's total, a sale voided while a receipt applies, an entry that does not agree with the receipt, a debit account other than the cash role's or the bank account's ledger account, and a bank account without movements. TC-SAL-009-18 breaks each one as the owner role |

#### API Endpoint

`POST /api/v1/receipts`: synchronous. **`Idempotency-Key` required** (it takes a number and posts an entry: a retry must not record a receipt twice; `API_CONVENTIONS.md`, section 8).

**Body:**

- `customerId`; `receiptDate`; `form` (`EFECTIVO`, `TRANSFERENCIA`, `DEPOSITO`, `CHEQUE`).
- 7d: `branchId` (required for `EFECTIVO`, refused for the three bank forms): the branch where the cash is received, whose open cash session of the recorder counts it.
- `bankAccountId` (required for the three bank forms, refused for `EFECTIVO`).
- `reference` (1 to 40 of `[A-Za-z0-9-/ ]`, trimmed; required for the three bank forms, optional for `EFECTIVO`).
- `amount` (cents, the amount received; must equal the applications' sum).
- `currency` (optional, `GTQ` only); `notes` (optional, up to 500).
- `applications` (1 to 50): each `{ saleId, amount }`, and since slice 14f an optional `vatWithheld` `{ amount, certificateNumber, certificateDate }` (the IVA the customer withheld from that sale, BR-SAL-035; `amount` must then equal the applications' sum less the withholdings). They are numbered by their order in the array.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "customerId": "0193c1a0-2b00-7a10-8c01-000000000c02", "receiptDate": "2026-11-25",
  "form": "TRANSFERENCIA", "bankAccountId": "0193c3b0-2b00-7a10-8c01-0000000000b1", "reference": "TRF-551203",
  "amount": 1400000,
  "applications": [ { "saleId": "0193e1a0-2b00-7a10-8c01-000000005a01", "amount": 1100000 },
                    { "saleId": "0193e1a0-2b00-7a10-8c01-000000005a07", "amount": 300000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/receipts/{id}`, `ETag: "1"`: the receipt with `number` `REC-2026-000001`, `status` `CONTABILIZADO`, `amount` 1400000, `applicationCount` 2, `debitAccount` `111020101`, `entry` `{ "number": "IN-2026-000004", "status": "POSTED" }`, and its `applications` (UC-SAL-008's sample). The entry: line 1 debits `111020101` 1400000; line 2 credits the receivables account `VTA-2026-000001`'s entry debited 1100000, line 3 that of `VTA-2026-000007` 300000, each with its sale's dimensions.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_RECEIPT_UNAPPLIED` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `SAL_RECEIPT_ABOVE_BALANCE` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `SAL_VAT_WITHHOLDING_NOT_AGENT` (422, 14f), `SAL_VAT_WITHHOLDING_TAKEN` (409, 14f), `SAL_VAT_WITHHOLDING_ABOVE_RATE` (422, 14f), `TRE_REFERENCE_DUPLICATE` (409, 14b), `POS_SESSION_REQUIRED` (409, 7d), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

**7d** (built 2026-11-26): from the build of 7d, the cash receipts of TC-SAL-009-02, TC-SAL-009-04, TC-SAL-009-12 and TC-SAL-009-13 name a branch and are recorded with an open cash session of the recorder there; the new cases are UC-POS-003's.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-009-01 | Record from the customer's page on screen (UC-CLI-002, UC-SAL-001, UC-SAL-002) | The treasurer of the first demo company; two credit sales the spec issues as the seller to a seeded credit customer, certified, with different due dates; an active seeded bank account | The customer's page: the section "Ventas y cuentas por cobrar" and "Registrar cobro"; a transfer with a reference unique to the run, an amount below the two balances' sum; the page prefills the older first; confirm | The notice with the REC number; the receipt's page with the two applications, the second in part | Back on the customer's page, "Saldo CxC" lower and the receipt in its "Cobros"; the first sale's page reads "Pagada" with the receipt under "Cobros" and "Anular venta" disabled; the list "Facturas de venta" shows "Pagada" and the rest as "Saldo"; the seller sees the sale's balance and no "Cobros" section; in `finally` the finance manager voids the receipt and the sales | e2e |
| TC-SAL-009-02 | A cash receipt of two sales posts its entry (UC-JRN-003, UC-JRN-004) | A credit customer with no own accounts; two certified credit sales of 1 100 000 and 550 000 carrying the branch and a cost centre; the `CASH` role named | `EFECTIVO`, `amount` 1400000, 1 100 000 and 300 000 | `201`, `Location`, `ETag: "1"` | `REC-<year>-000001` for a new company; `CONTABILIZADO`; `debitAccount` the `CASH` role's account; the entry `IN-<year>-…` `POSTED`, origin `SALES`, `document` `{ RECEIPT, id, MAIN }`, `reference` the REC number, dated the receipt date: line 1 debit 1400000 on the cash account with no dimension; lines 2 and 3 credits 1100000 and 300000 on the `RECEIVABLES` role's account with each sale's branch and cost centre; the sales' `balance` 0 and 250000; `customer_balance` 1400000 lower; UC-JRN-003 answers the entry's `document` `RECEIPT`, and UC-JRN-004 refuses to void it with `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` (`documentType` `RECEIPT`) | api |
| TC-SAL-009-03 | Bank forms (UC-TRE-004 E6) | A bank account in GTQ with no movements; an inactive one; the treasurer | `TRANSFERENCIA`, `DEPOSITO` and `CHEQUE` to the first; `TRANSFERENCIA` to the inactive one; to a random id; `EFECTIVO` with `bankAccountId`; `DEPOSITO` without `bankAccountId`; `CHEQUE` without `reference` | `201` three times; `400` with `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE` on `bankAccountId`, `REQUIRED` on `bankAccountId`, `REQUIRED` on `reference` | The three debit the bank account's ledger account; after the first its `hasMovements` is true and UC-TRE-004 then refuses a change of its ledger account (`TRE_BANK_ACCOUNT_HAS_MOVEMENTS`); UC-TRE-005 lists no bank movement for them (BR-TRE-004); two cheques with the same number both `201` | api |
| TC-SAL-009-04 | A bank form needs `bank.read` (E4) | The accountant (`receipt.create`, no `bank.read`); a bank account | `EFECTIVO`; `TRANSFERENCIA` to the bank account | `201`; `403 AUTH_FORBIDDEN` with `params.permission` `bank.read` | The refusal takes no `REC` number and leaves the account's `has_movements` false | api |
| TC-SAL-009-05 | Each sale's own receivables account is credited (BR-SAL-019) | A customer with its own receivables account R1 (beside the role's) when sale 1 was issued; then R2 (a sensitive change, approved again) and sale 2 | One receipt of both | `201` | Line 2 credits R1 and line 3 R2, the accounts the sales' entries debited, not the role's and not the customer's current one for the first | api |
| TC-SAL-009-06 | The copied values are not refused (BR-JRN-016) | Certified credit sales: one whose cost centre was deactivated since; one whose receivables account was deactivated as the owner role; one whose receivables account was then set to require a project; then the cash account set to require a cost centre | A cash receipt of each of the first three; then a fourth | `201` three times, each credit on the sale's account and values; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 | The refused one saved nothing and took no number | api |
| TC-SAL-009-07 | Which sales can be collected (E3, E6, BR-SAL-011) | Sales of the customer: one pending certification (the certifier unreachable); one with its void pending; one rejected; one voided; a cash sale; a sale of another customer; a random id; a sale named twice | A receipt naming each | `409 SAL_SALE_NOT_COLLECTABLE` with `line`, `sale`, `status` and `felStatus` four times (`EMITIDA`/`PENDIENTE`, `EMITIDA`/`ANULACION_PENDIENTE`, `ANULADA`/`RECHAZADO`, `ANULADA`/`ANULADO`); `400` with `REFERENCE_NOT_ALLOWED` on `applications[0].saleId` twice, `REFERENCE_NOT_FOUND`, `NOT_UNIQUE` on `applications[1].saleId` | Nothing saved; once the pending sale is certified by the worker, the same receipt is `201` | api |
| TC-SAL-009-08 | Partial applications and the balance (E7, A2) | A certified credit sale of 100 000 | Receipts of 100 001; of 60 000; of 40 001; of 40 000 | `422 SAL_RECEIPT_ABOVE_BALANCE` with `line` 1, `sale`, `balance` 100000, `amount` 100001; `201`; `422` with `balance` 40000; `201` | UC-SAL-001: `balance` 40000 between, then 0 and not in `open=true`; UC-SAL-002 `receipts` lists both, newest first; the refused ones saved nothing and took no number | api |
| TC-SAL-009-09 | The amount is applied in full (E5) | A certified credit sale of 100 000 | `amount` 50000 with one application of 40000; `amount` 30000 with 40000 | `422 SAL_RECEIPT_UNAPPLIED` with `amount` 50000 and `applied` 40000; then `amount` 30000 and `applied` 40000 | Nothing saved | api |
| TC-SAL-009-10 | Dates, periods and numbers | The test clock at 2027-01-05; the periods of December 2026 and January 2027 open, November 2026 closed; a sale dated 2026-12-20; a second company whose year 2027 is not opened, with a certified sale of December 2026 | Receipt dates 2026-12-31; 2027-01-05; 2027-01-06; 2025-12-31; 2026-12-19; a sale of November collected on a November date; in the second company, a receipt dated 2027-01-05 | `201` with `REC-2026-…` and its entry in the 2026 `IN` series; `201` with `REC-2027-000001`; `400` with `OUT_OF_RANGE` on `receiptDate`: `max` 2027-01-05, `min` 2026-01-01, `min` 2026-12-20; since slice 13b `201` with `REC-2026-…` and its entry in the 2027 `IN` series, posted late (BR-JRN-018; before 13b `409 JRN_PERIOD_CLOSED`); `409 JRN_PERIOD_MISSING` | The refused ones took no `REC` or `IN` number; a November sale collected in December posts in December | api |
| TC-SAL-009-11 | Invalid body | none | No applications; 51 applications; an application without `saleId` or `amount`; `amount` 0; an application's `amount` 0; two applications totalling above 1 000 000 000 000; `form` `TARJETA`; `reference` with `#`; `reference` of 41; `notes` of 501; `currency` `USD`; `"status": "ANULADO"`; `debitAccountId`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there; every error in one answer; nothing saved | api |
| TC-SAL-009-12 | The cash account is missing (E8) | The `CASH` role without an account; a bank account | An `EFECTIVO` receipt; the same as a `DEPOSITO` to the bank account | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH`; `201` | Nothing saved by the refusal | api |
| TC-SAL-009-13 | A customer not active is collected (A4) | A customer with an open certified credit sale whose credit limit is then changed (UC-CLI-004), so it is `PENDIENTE_VALIDACION`; another rejected after such a change (`RECHAZADO`) | A receipt for each | `201` twice | `customer_balance` lower for both; no status check answered | api |
| TC-SAL-009-14 | Idempotent replay and audit | none | The same key and body twice; the same key with another body; no key; then read the audit events of the receipt | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One receipt, one entry, one `REC` and one `IN` number; one `audit_event` `receipt.record` INFO with `number`, `customer`, `receiptDate`, `form`, `bankAccount`, `reference`, `amount`, `entry` and the sales with their amounts in `after`; the ledger's `journal_entry.post` | api |
| TC-SAL-009-15 | Tenant isolation and no permission | A customer, a certified sale and a bank account of tenant A; the seller (`sale.read`, no `receipt.create`); the finance manager (no `receipt.create`) | As a user of B naming A's customer, sale and bank account; as each of the two | `400` with `REFERENCE_NOT_FOUND` on `customerId`, `applications[0].saleId` and `bankAccountId`; `403 AUTH_FORBIDDEN` with `receipt.create` twice | Nothing saved in either tenant | api |
| TC-SAL-009-16 | At once: two receipts of one sale; a receipt and the sale's void; a receipt and a credit sale or a stop of the customer | A certified credit sale of 100 000; another certified sale; a customer with an open sale | Two receipts of 100 000 on the first at once; a receipt of the second and its void (UC-SAL-004) at once; a receipt of the customer and a new credit sale to it at once; a receipt and a deactivation of the customer (UC-CLI-008) at once | One `201` and one `422 SAL_RECEIPT_ABOVE_BALANCE` with `balance` 0; either the receipt and then `409 SAL_HAS_COLLECTIONS`, or the void request and then `409 SAL_SALE_NOT_COLLECTABLE` (`ANULACION_PENDIENTE`); both `201`; either the receipt in full and then the stop `200`, or `409 CLI_HAS_BALANCE` and then the receipt `201` | No deadlock in any pair (the sales are locked before the customer, as a sale's reversal does); the sale's receipts never exceed its total | api |
| TC-SAL-009-17 | A sale with receipts cannot be voided (UC-SAL-004 E6) | A certified credit sale of 649 600 with a receipt of 300 000 | The finance manager voids the sale; voids the receipt (UC-SAL-010); voids the sale again | `409 SAL_HAS_COLLECTIONS` with `balance` 349600 and `total` 649600 (the certifier not asked: the simulator counted no `cancel`); `200`; `200` (the void goes on as UC-SAL-004) | As the owner role, setting the sale `ANULACION_PENDIENTE` while the receipt is posted is refused at commit | api |
| TC-SAL-009-18 | The database keeps the receipt, its applications and its entry | A posted and a voided receipt | As the owner role, each of these is refused at commit or at once:<br>- a receipt inserted `ANULADO`; an `ANULADO` receipt set back; its amount, customer, form, bank account, reference, date or an application changed; an application deleted; a delete;<br>- an amount that is not the applications' sum; an application to a sale of another customer, a cash sale, a sale dated after the receipt, a `PENDIENTE` or an `ANULACION_PENDIENTE` sale; applications above a sale's total;<br>- a sale set to `ANULACION_PENDIENTE` or `ANULADA` while a posted receipt applies;<br>- the receipt's entry voided alone by SQL; an entry inserted naming the receipt; a posted receipt whose entry debits another account, credits another account than its sale's debit, or carries other dimensions; a voided receipt whose entry is `POSTED`;<br>- a cash receipt whose debit account is not the `CASH` role's; a bank receipt whose debit account is not its bank account's ledger account, or whose bank account has `has_movements` false;<br>- BR-JRN-016's narrowness: a receipt's credit on an inactive account that is not its sale's debit account, and a manual entry's credit on that inactive account (a receipt written by hand as the application writes it passes first);<br>- an update of `customer_balance` by the application role | The database refuses each | The guards and the deferred checks name the failure; no update or delete grant on `receipt_application` | api |
| TC-SAL-009-19 | The customer's counter matches its sales and receipts (C-005) | Three customers with certified credit sales | Record receipts across them (two at once on one customer, one into a bank account), void one, issue one more credit sale, void a sale with no receipt | Each `201` or `200` | After each step `customer_balance` of each equals its live credit sales' totals less its posted receipts' amounts; `customer_balance_drift()` returns nothing; UC-SAL-006 at today totals each customer at its stored balance | api |
| TC-SAL-009-20 | A customer collected in full can be stopped (UC-CLI-008) | A customer with one certified credit sale of 1 100 000 | The commercial manager deactivates it; a receipt of 1 100 000; deactivates it again | `409 CLI_HAS_BALANCE` with `params.balance` 1100000; `201`; `200` `INACTIVO` | The answer comes through `partners.api.CustomerHolds` from C-005 | api |
| TC-SAL-009-21 | The sale's balance, `open` and `receipts` (UC-SAL-001, UC-SAL-002) | Three certified credit sales of one customer: one collected in full, one in part, one not; a cash sale; a voided receipt of the third; a reader with `receipt.read` (the treasurer) and one without (the seller) | `GET /sales?customerId=…`; `open=true`; `open=false`; `open=x`; `GET /sales/{id}` of the second as each reader | `200`; `400 QUERY_PARAM_INVALID` with `param` `open` | `balance` 0, the rest and the total; `open=true` the second and third, `open=false` the first and the cash sale; `receipts` of the second with its receipts, newest first, for the treasurer and `null` for the seller; the third's voided receipt listed with `ANULADO` and not subtracted; the sale's `version` unchanged by the receipts | api |
| TC-SAL-009-22 | A transfer's or deposit's reference once per bank account (E13, BR-TRE-018) | A live receipt by `TRANSFERENCIA` `T-88` into account A | A receipt by `TRANSFERENCIA` `t-8 8` into A (the same key); by `DEPOSITO` `T-88` into A; by `CHEQUE` `T-88` twice; void the first, then `TRANSFERENCIA` `T-88` into A | `409 TRE_REFERENCE_DUPLICATE`; `201`; `201` twice; `200`, `201` | No number taken on the refusal | api |
| TC-SAL-009-23 | A withholding agent's receipt (A6, BR-SAL-035; slice 14f) | A customer marked an agent; a certified credit sale of 300 000; the role `VAT_WITHHELD_RECEIVED` on 112020106 | Cash `amount` 296000, the sale's application of 300000 withholding 4000 with certificate ` CR-77 ` | `201` | `vatWithheld` 4000; the application's withholding with `CR-77` trimmed; the entry total 300000: line 1 Dr cash 296000, line 2 Dr 112020106 4000, line 3 Cr receivables 300000; the sale's balance 0; `customer_balance` 300000 lower, no drift; the statement of account credits 300000; a receipt without a withholding keeps one debit and one credit; the audit event names the withholding and its certificate | api |
| TC-SAL-009-24 | What a withholding refuses (E2, E3, E5, E8, E14, E16) | An agent's sale and a non-agent's; the role first naming no account | With no role; for the non-agent; for a customer whose mark was just set through the API (pending approval); above 15 % of the sale's IVA; `amount` not less the withholding; a certificate before the sale; after the receipt; a withholding above the application; no certificate number; an unknown field inside; then exactly the cap | `422 SAL_SYSTEM_ACCOUNT_MISSING` (`VAT_WITHHELD_RECEIVED`); `422 SAL_VAT_WITHHOLDING_NOT_AGENT`; `422 SAL_VAT_WITHHOLDING_NOT_AGENT` with `status` `PENDIENTE_VALIDACION`; `422 SAL_VAT_WITHHOLDING_ABOVE_RATE` with `vat`, `rateBp`, `max` (at the cap plus 1 and at the whole IVA); `422 SAL_RECEIPT_UNAPPLIED` with `vatWithheld`; `400 OUT_OF_RANGE` (`min`), `OUT_OF_RANGE`, `OUT_OF_RANGE`, `REQUIRED`, `UNKNOWN_FIELD` on `applications[0].vatWithheld.*`; `201` | Nothing saved by the refusals | api |
| TC-SAL-009-25 | One live withholding per sale (E15) | An agent's sale of 300 000 with a receipt of 100 000 withholding 4000 | A receipt of 200 000 withholding 1000; the same without it | `409 SAL_VAT_WITHHOLDING_TAKEN` with `line`, `receiptId` and `receipt`; `201` | The sale's balance 0; no drift | api |
| TC-SAL-009-26 | The database keeps the withholding (A7) | An agent's sales; a live withholding on one; the role named | As the owner role: a receipt with an account and no withholding; an application withholding with no certificate; above its amount; the withholding's account not the role's, or none; a non-agent's; an agent not `ACTIVO` (stopped); the amount plus the withholding not the sum; the receipt's withholding not the applications'; a certificate before its sale or after the receipt; a second live withholding of a sale; above 15 % of the sale's IVA, half up, and at the whole IVA (exactly the cap passes; the security review of 2026-12-11); line 2 on another account; the entry's total without the withholding (a receipt written as the application writes it passes first) | Each refused at once or at commit | The refusing check's own text (`receipt_vat_withheld_account_ck`, `receipt_application_vat_certificate_ck`, `receipt_application_vat_withheld_ck`, `receipt_insert_check`, `receipt_applications_agree`, `sale_receipts_hold`, `receipt_entry_agrees`); the application role cannot update the new columns | api |
| TC-SAL-009-27 | The IVA withheld by an agent customer on screen (A6, E2, E16; slice 14f stage 4) | A customer of the spec's own, requested through the API by the sales assistant as an institutional credit customer marked an agent, validated by the sales reviewer and approved by the commercial manager; a credit sale of Q3,000.00 to it, certified | The treasurer opens the receipt from the sale (`&venta=`); a transfer to the paying bank; a withholding 1 cent above the cap; back to the suggestion; "Registrar cobro" without the certificate; its number and date; "Registrar cobro", confirm | The agent's notice; the line's withholding suggested at 15 % of the sale's IVA, the amount received the balance less it and the line the whole balance; "Hasta Q …" above the cap; "Escriba el número de la constancia."; "Aplicado" the total, "IVA retenido" the withholding, "Por aplicar" 0; the receipt's page with its amount, "IVA retenido por el cliente", the line's withholding with its certificate and the sale's balance 0 | The finance manager, not the recorder, voids the receipt and the sale in `finally`; the customer stays (never deleted) | e2e |

### UC-SAL-010: Void a receipt

**Goal:** A finance manager cancels a receipt recorded by mistake (the wrong customer, sale, amount or account), without erasing it. A cheque the bank returned is not voided: it is returned (UC-SAL-011, designed with increment 10a-2, backend and web built 2026-11-27).

**Description:** Voids a `CONTABILIZADO` receipt with a reason (BR-SAL-020). In one transaction: reverses its entry through `ledger.api.Postings.voidFor` (BR-JRN-014), dated like the entry, so a closed period refuses the void (BR-JRN-005); raises its sales' balances and the customer's balance back by its amounts (C-005). The receipt stays listed as `ANULADO` with its number (BR-NUM-002); a bank account keeps its movements. Later receipts of the same sales do not limit it, and neither does the customer's status. A sale whose receipts are all voided can be voided (UC-SAL-004).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular cobro" on a posted receipt's page, writes the reason and confirms |

**Preconditions:** Permissions `receipt.read` and `receipt.void`. The user did not record the receipt (BR-APR-007). The receipt is `CONTABILIZADO`. The period of its date is open.

**Postconditions (Success):** The receipt `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); each sale's balance higher by its application; `customer_balance` higher by the amount; an `audit_event` `receipt.void` (INFO) with the number, the reason and the reversal's number, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-SAL-020, BR-SAL-022, BR-CLI-005, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-NUM-002, BR-APR-005, BR-APR-007, BR-POS-005, BR-TRE-013

**Prototype:** none: the prototype voids no receipt (the parity table "Registrar cobro").

**Lock order:** the receipt `FOR NO KEY UPDATE` → its sales in id order → the customer (`Customers.lock`) → (7d) the cash session of an `EFECTIVO` receipt `FOR SHARE` → `Postings.voidFor` ("Entities", "The receipts", "Lock order").

**7d** (built 2026-11-26, BR-POS-005; TC-POS-005-08): a cash receipt counted in an open session drops out of its expected cash once `ANULADO`; one counted in a closed session leaves the session's figures as frozen.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the void releases the receipt's reference in the bank reference registry.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular cobro"; the dialog names the receipt, its customer and its entry, says the entry will be reversed and the sales' balances restored, and that the receipt stays visible as annulled; asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/receipts/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the receipt `FOR NO KEY UPDATE` by its id; checks the user did not record it (E9), that it is `CONTABILIZADO`, then the version; locks its sales in id order and the customer (`Customers.lock`); reverses the entry through `Postings.voidFor(RECEIPT, id, reason)` (the period shared and open, the next `RV` number, the reversal on the entry's date, UC-JRN-004 step 5); sets the receipt `ANULADO` with the reason, who and when, raising its version (the balance trigger raises `customer_balance`); inserts the `audit_event` `receipt.void` |
| 5 | System | Answers `200` with the receipt and the new `ETag` |
| 6 | Web | Shows "Se anuló el cobro {REC}." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.void` |
| 2 | Web | A user without it sees no "Anular cobro" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Already voided** (at Step 4) `SAL_RECEIPT_STATUS_INVALID` (BR-SAL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt is `ANULADO`, also when two voids run at once and the other got there first; or, since 10a-2 (built 2026-11-27, tested under UC-SAL-011, TC-SAL-011-08), `DEVUELTO`: its return is voided first (UC-SAL-012). Answers `409` with `params.status`; nothing changes |
| 2 | Web | Reloads the receipt |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005, BR-SAL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the receipt's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Says the period is closed |

**E5: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the receipt is still `CONTABILIZADO`. Answers `412` with `params.current` |
| 2 | Web | Reloads the receipt |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E8: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of a sale or the customer, holds it past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

**E9: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded the receipt (`created_by`), administrator included. Answers `422` with `params.document` `RECEIPT`; nothing changes. The database refuses it too (`receipt_guard`: `voided_by` equal to `created_by`) |
| 2 | Web | For its recorder, the receipt's page shows "Anular cobro" disabled with "Usted registró este cobro: debe anularlo otra persona." (UC-SAL-008) |

**E10: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A receipt into a bank account whose bank line is matched in a `CERRADO` bank reconciliation: `Postings.voidFor` asks treasury's `ledger.api.EntryVoidHolds` after locking the entry. Tested under UC-TRE-013 (TC-TRE-013-09). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). A match in an `ABIERTO` reconciliation does not stop the void (the match then names a voided entry, UC-TRE-011 A2). Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) it refuses only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month (TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024, by a holder of `bank.approve`) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: A sale collected again since** (at Step 4) (BR-SAL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A later receipt of the same sale does not stop the void: the sale's balance rises by this receipt's amount and stays at most its total, since the posted receipts never exceeded it (BR-SAL-017) |

**A3: The customer was stopped since** (at Step 4) (BR-SAL-020, BR-CLI-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer was made `INACTIVO` or `BLOQUEADO` once its balance reached 0. The void goes on: the receipt was a mistake, so the customer owes again (a returned cheque is UC-SAL-011, A3 there). Its balance is above 0 while stopped; an `INACTIVO` customer is reactivated at once to sell to it again (UC-CLI-009), and it can be collected in any status (UC-SAL-009 A4) |
| 2 | Web | The dialog adds that the customer is stopped and will show a balance again |

#### API Endpoint

`POST /api/v1/receipts/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it (a repeat finds the receipt `ANULADO` and answers `409 SAL_RECEIPT_STATUS_INVALID`), as the supplier payment's void (UC-PAY-010). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se aplicó al cliente equivocado; se registra de nuevo." }
```

**Sample Response** `200`, `ETag: "2"`: the receipt with `"status": "ANULADO"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED`, `reversal` `{ "number": "RV-2026-000014" }`, and its `applications` with each sale's `balance` raised back.

**Error codes:** `TRE_ENTRY_RECONCILED` (409, 10a), `SAL_RECEIPT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-010-01 | Void on screen | A receipt the spec records as the treasurer of a credit sale the spec issues as the seller | The finance manager: "Anular cobro", a reason, confirm | The notice; the page reads "Anulado" with the reason and the reversal's number | The sale's balance is back to its total on its page and "Anular venta" enabled again; the treasurer sees no "Anular cobro"; in `finally` the sale is voided | e2e |
| TC-SAL-010-02 | Void reverses everything (UC-SAL-001) | A posted bank receipt of two sales (1 400 000) | Void it | `200`, `ETag: "2"` | The entry `VOIDED` with a reversal `RV` on its date whose lines mirror it; `ANULADO`, `voidReason`, `voidedBy`; UC-SAL-001: both sales back to their balances before, in `open=true` again; `customer_balance` 1400000 higher; the bank account keeps `hasMovements` | api |
| TC-SAL-010-03 | Closed period, already voided, two at once | A posted receipt in a closed period; a voided one; a posted one voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (no number taken); `409 SAL_RECEIPT_STATUS_INVALID` with `status` `ANULADO`; one `200` and one `409 SAL_RECEIPT_STATUS_INVALID` or `412` | One reversal only; `customer_balance` raised once | api |
| TC-SAL-010-04 | Body and versions | A posted receipt at version 1 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "0"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Receipt unchanged | api |
| TC-SAL-010-05 | Tenant isolation and no permission | A posted receipt of tenant A | `POST` as a user of B with `receipt.void`; as the treasurer and as the accountant (no `receipt.void`) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `receipt.void` twice | Nothing changes | api |
| TC-SAL-010-06 | A sale collected again since; a customer stopped since (A2, A3) | A sale of 100 000 with receipt R1 of 60 000 and R2 of 40 000; another customer with its one sale collected by R3, then deactivated | Void R1; void R3 | `200` twice | The first sale's balance 60 000 (R2 still applies); the stopped customer's `customer_balance` back to the sale's total while `INACTIVO`; reactivated (UC-CLI-009) it can be collected again | api |
| TC-SAL-010-07 | Audit event | A posted receipt | Void it | `200` | One `audit_event` `receipt.void` INFO with `number`, the reason and the reversal's number; `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-SAL-010-09 | The recorder cannot void it (E9, BR-APR-007) | A posted receipt recorded by a person holding `receipt.create` and `receipt.void` | The recorder voids it; then the finance manager | `422 JRN_VOID_BY_AUTHOR` with `document` `RECEIPT`; then `200` | After the refusal the receipt, its entry, the sales' balances and `customer_balance` unchanged, no `RV` number taken | api |
| TC-SAL-010-10 | The database refuses the recorder's void (BR-APR-007) | A posted receipt | As the owner role, the void's `UPDATE` (`ANULADO`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `receipt_guard` | api |
| TC-SAL-010-08 | The journal does not void it alone (UC-JRN-004) | A posted receipt | `POST /journal-entries/{its entry}/void` with `journal.void` | `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `RECEIPT` and `documentId` | The entry and the receipt unchanged | api |
| TC-SAL-010-12 | A void frees the withholding (BR-SAL-035; slice 14f) | An agent's receipt of 100 000 withholding 4000 | Void it; then a receipt of 300 000 withholding 3000 | `200`; `201` | `customer_balance` 100000 higher (the applications' sum); the reversal mirrors the three lines; no drift | api |
| TC-SAL-010-11 | At once: the last balance, a receipt's void and a new receipt, a receipt and the sale's void (security review, 2026-11-25) | Three rounds of: a sale of 100 000 collected 60 000; a sale of 80 000 collected in full by R1; a certified sale of 50 000 | Two receipts of 40 000 on the first at once (two people); R1's void and a new receipt of 80 000 at once; a receipt of the third and its void (UC-SAL-004) at once | One `201` and one `422 SAL_RECEIPT_ABOVE_BALANCE` with `balance` 0; the void `200` always and the new receipt `201` or `422 SAL_RECEIPT_ABOVE_BALANCE`; exactly one of the receipt `201` and the void `200` | After each pair: no sale's posted receipts above its total, no posted receipt on a sale that is not `EMITIDA`/`CERTIFICADO`, `customer_balance_drift()` empty | api |

### UC-SAL-011: Record a returned cheque

**Goal:** The treasurer records that the bank returned a customer's cheque unpaid, so the sales it paid are owed again, while the receipt and its entry stay in the books as they happened.

**Description:** Designed and built with increment 10a-2 (2026-11-27, the user's approved list; BR-SAL-022). On a `CONTABILIZADO` receipt of form `CHEQUE`, a holder of `receipt.return` records the return with a reason. In one transaction it posts the return's entry `EG` through `ledger.api.Postings` (origin `SALES`, document `RECEIPT_RETURN`, purpose `MAIN`), the receipt's entry mirrored: line 1 the credit of the receipt's amount on the account the receipt debited (its bank account's ledger account), with no dimension; then one debit per application, in line order, on the account and with the dimension values of the receipt's credit line for it (each sale's own receivables account as issued and its dimensions; exempt from the active and the required-dimension checks as copies, BR-JRN-016 as widened). The receipt becomes `DEVUELTO`, keeps its number and its entry (which is not voided, so a receipt matched in a closed reconciliation month is returned too), and its applications stop counting: each sale's open balance rises back with its original due date, and the customer's stored balance rises by the amount (C-005, BR-CLI-005). The return is dated the return day, today in Guatemala; recorded from the bank's debit line of the statement (A1) it is matched with that line at once and dated in the line's window (BR-TRE-015: never after today, as revised 2026-11-27). A returned receipt is not voided (UC-SAL-010 E3) until its return is voided (UC-SAL-012).

**Why a table of its own and a document type of its own** (Claude's choice for the user): `Postings.voidFor` voids every live entry of a document (BR-JRN-014), so a return posted as a second entry of the receipt would be reversed by the receipt's void, and a return voided (the bank's error) could not be told from a return recorded again later. A `receipt_return` row per return, with its own entry, keeps that history and lets UC-SAL-012 reverse the return alone. **Why `EG`:** the money leaves the bank (BR-NUM-001; the receipt was `IN`). No new series: the return is known by its entry's number and its receipt's.

**Not part of it** (the user's approved list): the customer is not stopped by a return (the receipt's page links to "Bloquear cliente", UC-CLI-008, `customer.block`, for who holds it); charging the customer a fee for the returned cheque waits for the accountant's question a-36 and the notes of increment 7c (a debit note); the bank's own fee on the return is a bank movement, recorded from its statement line (UC-TRE-012); a cheque presented again is a new receipt (UC-SAL-009).

| Field | Value |
|---|---|
| Primary Actor | Returns recorder |
| Trigger | "Registrar cheque devuelto" on a cheque receipt's page; or "Registrar cheque devuelto" on the bank's debit line of a statement (A1) |

**Preconditions:** Permissions `receipt.read` and `receipt.return` (with `bank.read` and `bank.reconcile` to record from a statement line). The receipt `CONTABILIZADO`, of form `CHEQUE`. An open period for the date.

**Postconditions (Success):**

- A return `REGISTRADA` of the receipt with its date, reason, credit account and, from a line, the line it was recorded from; the receipt `DEVUELTO`, its `version` one higher.
- Its entry `POSTED`: type `EG`, origin `SALES`, document `RECEIPT_RETURN`, purpose `MAIN`, the next `EG` number of the date's year, `reference` the REC number; the receipt's own entry still `POSTED`.
- Each sale's balance higher by its application; `customer_balance` higher by the amount.
- From a line: a match `ACTIVA` of the line with the return's line 1, the line `CONCILIADA` and claimed by the return (BR-TRE-016), and `bank_match.create`.
- An `audit_event` `receipt.return` (INFO) with the receipt's number, the customer's code, the cheque number, the amount, the date, the reason, the entry's number and the sales' numbers with their amounts; the ledger's `journal_entry.post`.

**Rules:** BR-SAL-022, BR-SAL-017, BR-SAL-018, BR-SAL-020, BR-SAL-021, BR-CLI-005, BR-JRN-016, BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005

**Prototype:** none: receipts take only Efectivo or Transferencia and nothing returns a cheque (`formCobro` L1916-1918, `registrarCobro` L1049; prototype-scout 2026-11-27). Built with 10a-2, not in the prototype: the parity table "Registrar cobro".

**Period and holds:** the return's date (today, or the line's window) must be in an open period, checked by `Postings.post` (E9); the receipt's own period may be closed (its entry is not touched). It adds no `ledger.api.PeriodHolds`: it posts at once and nothing waits; its void reverses on the entry's date, so a period closed since refuses it (UC-SAL-012 E9).

**Lock order:** the receipt `FOR NO KEY UPDATE` → its sales in id order `FOR NO KEY UPDATE` → the customer (`Customers.lock`) → the receipt's bank account `FOR SHARE` → from a line, `treasury.api.StatementPostings.lockLine` (the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE`) → `Postings.post` (the accounts and dimensions shared, the period shared, the `EG` counter) → `claimAndMatch` → the insert and the update ("Entities", "The returned cheques", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a receipt's page (`CONTABILIZADO`, `CHEQUE`), clicks "Registrar cheque devuelto" (for `receipt.return`). The dialog names the receipt, the customer, the cheque number, the amount and, for `bank.read`, the bank account; lists the sales it reopens with their balance after the return and their due dates; says the return posts today, that the customer will owe it again, and links to "Bloquear cliente" for who holds `customer.block`; asks for the reason (required, up to 500). Confirms |
| 2 | Web | Sends `POST /api/v1/receipts/{id}/return` with `{ "reason": "…" }`, `If-Match: "<the receipt's version>"` and an `Idempotency-Key` |
| 3 | System | Validates the body (E3); with `statementLineId` checks the session holds `bank.read` and `bank.reconcile` (E7) |
| 4 | System | In one transaction: locks the receipt `FOR NO KEY UPDATE` by its id; checks it is of form `CHEQUE` (E4) and `CONTABILIZADO` (E5), then its version (E6); locks its sales in id order and the customer (`Customers.lock`); reads its bank account `FOR SHARE` |
| 5 | System | Reads the receipt's entry lines (`Postings.lines(entryId)`): line 1 the debit on the bank's ledger account, lines 2 to n + 1 the credits of its applications |
| 6 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks, but the active and the required-dimension checks of the copied debit lines (BR-JRN-016) (E9): dated today in Guatemala (not before the receipt date); `reference` the REC number; `concept` "Cheque devuelto {REC} · {razón social} · cheque {número}", cut at 200; line 1 the credit of the amount on the receipt's `debit_account_id`, with no dimension (description "Cheque {número} devuelto"); lines 2 to n + 1 the debits of the applications in line order, each on the account and with the four dimension values of the receipt's credit line n + 1 (description "Cheque devuelto, factura {VTA}") |
| 7 | System | Inserts the return `REGISTRADA` with its entry and accounts; sets the receipt `DEVUELTO`, raising its version (the balance trigger raises `customer_balance`); inserts the `audit_event` `receipt.return`; stores the answer for the key. Commits |
| 8 | System | Answers `200` with the receipt (UC-SAL-008's shape, its `return` set) and the new `ETag` |
| 9 | Web | Shows "Se registró el cheque devuelto del cobro {REC} con la partida {EG}; las facturas quedaron pendientes de cobro." and the page in its new state |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.return` |
| 2 | Web | A user without it sees no "Registrar cheque devuelto" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

**E3: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on a missing, `null` or blank `reason`; `TOO_LONG` over 500; `INVALID_FORMAT` on `statementLineId` or `date`; `NOT_ALLOWED_VALUE` on `date` without `statementLineId` (a return is dated today); `UNKNOWN_FIELD` on `amount`, `status` or an unknown field. Answers `400` |

**E4: Not a cheque** (at Step 4) `SAL_RETURN_NOT_CHEQUE` (BR-SAL-018, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt's form is `EFECTIVO`, `TRANSFERENCIA` or `DEPOSITO`. Answers `422` with `params.form`; a mistaken receipt of another form is voided (UC-SAL-010) |
| 2 | Web | The page offers "Registrar cheque devuelto" only on a cheque receipt |

**E5: Not posted** (at Step 4) `SAL_RECEIPT_STATUS_INVALID` (BR-SAL-020, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt is `ANULADO`, or `DEVUELTO` already (also when two returns, or a return and a void, run at once and the other got there first). Answers `409` with `params.status` |
| 2 | Web | Reloads the receipt |

**E6: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the receipt's version while it is still `CONTABILIZADO`: `412` with `params.current`. No `If-Match`: `428` |

**E7: A statement line without its permissions** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `statementLineId` from a session without `bank.read`, then without `bank.reconcile`: `403` with that `params.permission` (as UC-TRE-012 E1). The finance manager (`FIN_GER`, no `bank.reconcile`) records the return without the line; the treasurer matches it in the reconciliation (UC-TRE-011) |

**E8: The statement line cannot be used** (at Step 3 of A1) `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN`, `TRE_LINE_STATUS_INVALID`, `TRE_LINE_AMOUNT_MISMATCH`, `VALIDATION_FAILED` (BR-TRE-011, BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `statementLineId` names no line of the company: `400` with `REFERENCE_NOT_FOUND` on it. The statement takes no match (UC-TRE-011 E3). The line is matched, discarded, the opening line, of a later statement, not of the receipt's bank account (`OTHER_ACCOUNT`), or a live document was recorded from it (`POSTED` with `documentType` and `documentId`, BR-TRE-016): `409 TRE_LINE_STATUS_INVALID`. Its amount is not the receipt's amount below zero: `422 TRE_LINE_AMOUNT_MISMATCH` with `lineAmount`, `amount` and `kind` `RECEIPT_RETURN`. `date` before the later of the line's date, the statement's month's first day and the receipt date, or after the month's end or today, whichever is earlier (BR-TRE-015 as revised 2026-11-27: treasury's window ends at today on every path, the business date of the application's clock; the database checks the month only): `400` with `OUT_OF_RANGE` on `date` with `params.min` and `params.max`. A line dated after today has an empty window, its default date refused too. Nothing is recorded |

**E9: The posting is refused** (at Step 6) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period or a closed one for the date (`409`); the bank's ledger account inactive (`422`), or requiring a dimension (`422`, `line` 1, which carries none). A receivables account or a dimension value of a copied debit line deactivated since, or a dimension the receivables account requires now that the receipt's line did not carry, is not refused (BR-JRN-016, Draft) Since slice 13b: recorded from a bank statement line, the document stays in its month and a closed month refuses it (UC-JRN-001 A-late step 3); otherwise its entry posts today in the current month, the document keeping its date (BR-JRN-018). |

**E10: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`, or one that is not a UUID: `400` naming the header. The same key and body answer the stored `200` again, with no second return, entry or number; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` |

**E11: Waited too long for a lock** (at Steps 4 to 7) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void or another return of the receipt, a receipt or a void of one of its sales, a writer of the customer, the statement or the line, the `EG` counter or a close of the period held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: Recorded from the bank's debit line, matched at once** (at Steps 1 to 7) (BR-TRE-011, BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the receipt's bank account's statement (UC-TRE-019), a pending line below zero ("CHEQUE DEVUELTO …"), "Registrar cheque devuelto" (for `receipt.return`, `bank.read` and `bank.reconcile`); picks the receipt among the account's live cheque receipts of that amount; the date the window's first day (the later of the line's date, the month's first day and the receipt date), changeable up to the month end or today, whichever is earlier (db-reviewer 2026-11-27; BR-TRE-015 as revised the same day); the reason |
| 2 | Web | Sends the body with `statementLineId` and `date` |
| 3 | System | After the customer, in treasury's order (`StatementPostings.lockLine`): the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE` (E8); after the posting, `claimAndMatch` matches the line with the return's line 1 (one to one), claims the line for the return (BR-TRE-016), sets it `CONCILIADA`, raises the statement's version and writes `bank_match.create` |

**A2: The receipt is already reconciled** (at Step 6) (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt's entry matched with the bank's credit of the cheque in a closed reconciliation month is not refused: the return is a separate book item dated today, and the receipt's entry is not voided. In the month the return is dated in, the bank's debit line and the return's item are matched (A1, or UC-TRE-011); until then the return is an outstanding item of that month ("Cheques y pagos en circulación" in the report, UC-TRE-014) |

**A3: The customer was stopped since** (at Step 7) (BR-CLI-009, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer was made `INACTIVO` or `BLOQUEADO` once its balance reached 0: the return goes on, and it owes again while stopped, as after a receipt's void (UC-SAL-010 A3) |
| 2 | Web | The dialog says the customer is stopped and will show a balance again |

**A4: A sale it reopened can be voided** (after Step 7) (BR-SAL-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale whose only receipts are returned or voided has no posted receipt, so UC-SAL-004 no longer answers `SAL_HAS_COLLECTIONS` (within its cancellation window); the return's void is then refused for that sale (UC-SAL-012 E8) |

**A5: The bank's fee and a cheque presented again** (after Step 9)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The bank's charge for the returned cheque is recorded from its own statement line as a bank debit note (UC-TRE-012); the customer's new cheque or transfer is a new receipt of the reopened sales (UC-SAL-009). Charging the customer that fee waits for a-36 and increment 7c |

#### API Endpoint

`POST /api/v1/receipts/{id}/return`: synchronous. `@RequiresPermission("receipt.return")`; the service requires `bank.read` and `bank.reconcile` with `statementLineId` (E7). **`If-Match` required** (the receipt's version; the action changes its status). **`Idempotency-Key` required** (it posts an entry and takes a number, as a close's review, UC-POS-007). Body: `reason` (1 to 500), `statementLineId` (optional), `date` (with a line only; by default the window's first day).

**The receipt's shape gains** (UC-SAL-008, "The receipt's shape"): `status` `DEVUELTO`; `return`, the live return or `null`: `{ id, returnDate, reason, status (REGISTRADA), entry: { id, number, status }, statementLine: { statementId, year, month } or null (only for bank.read), reconciliation: { year, month, statementStatus } or null, recordedBy: { id, name }, createdAt }`; the detail adds `returns`, every return of the receipt newest first, with `reversal`, `voidReason`, `voidedAt`, `voidedBy` once `ANULADA`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Banco Industrial devolvió el cheque 004512 por fondos insuficientes (nota de débito ND-88123)." }
```

**Sample Response** `200`, `ETag: "2"`: the receipt with `"status": "DEVUELTO"`, its `entry` still `POSTED`, `"return": { "returnDate": "2026-12-04", "status": "REGISTRADA", "entry": { "number": "EG-2026-000072", "status": "POSTED" }, "recordedBy": { "name": "Tesorería Demo" } }`, and its `applications` with each sale's `balance` raised back. The entry: line 1 credits `111020101` 1400000; line 2 debits the receivables account `VTA-2026-000001`'s entry debited 1100000, line 3 that of `VTA-2026-000007` 300000, each with its sale's dimensions.

**Error codes:** `SAL_RETURN_NOT_CHEQUE` (422), `SAL_RECEIPT_STATUS_INVALID` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_LINE_AMOUNT_MISMATCH` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The changes of 10a-2 to the built UC-SAL-001, UC-SAL-002, UC-SAL-004, UC-SAL-006, UC-SAL-007, UC-SAL-008, UC-SAL-010 and UC-CLI-002, and to treasury's UC-TRE-012, UC-TRE-014 and UC-TRE-015, are tested here (TC-SAL-011-07 to TC-SAL-011-10, TC-SAL-011-16), so those use cases keep their built status. The api tests live in `integrations`, beside the receipts' own (a receipt needs certified sales).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-011-01 | Return on screen | A cheque receipt the spec records as the treasurer of a credit sale the spec issues as the seller, certified | The treasurer opens the receipt; "Registrar cheque devuelto", a reason; confirm | The notice with the EG number; the receipt "Devuelto" with the return; the sale's page shows its balance back and the receipt "Devuelto" | The finance manager sees "Anular devolución"; "Anular cobro" is disabled with the reason; in `finally` the finance manager voids the return, the receipt and the sale | e2e |
| TC-SAL-011-02 | The return posts and reopens the sales | A cheque receipt of 1 400 000 into a bank account, of two certified credit sales (1 100 000 in full and 300 000 of 550 000), carrying a branch and a cost centre; the clock moved two days | The treasurer returns it | `200`, `ETag: "2"` | The entry `EG-<year>-…` `POSTED`, origin `SALES`, `document` `{ RECEIPT_RETURN, id, MAIN }`, `reference` the REC number, dated today: line 1 credit 1400000 on the receipt's `debitAccount`, no dimension; lines 2 and 3 debits 1100000 and 300000 on the accounts and with the dimensions of the receipt's lines 2 and 3; the receipt `DEVUELTO`, its entry still `POSTED`; the sales' `balance` 1100000 and 550000 with their `dueDate` unchanged; `customer_balance` 1400000 higher; one `audit_event` `receipt.return` INFO with the fields of the postconditions; the ledger's `journal_entry.post` | api |
| TC-SAL-011-03 | Only a posted cheque (E4, E5) | Receipts by `EFECTIVO`, `TRANSFERENCIA` and `DEPOSITO`; a voided cheque receipt; a returned one | A return of each | `422 SAL_RETURN_NOT_CHEQUE` with `form` three times; `409 SAL_RECEIPT_STATUS_INVALID` with `ANULADO`, then `DEVUELTO` | Nothing saved, no number taken | api |
| TC-SAL-011-04 | Dates and periods (E3, E9) | A cheque receipt dated in November, whose period is closed since; today's period open; then today's period closed | A return; `date` without a line; a return with today's period closed | `200` dated today (November's closed period does not matter); `400` with `NOT_ALLOWED_VALUE` on `date`; `409 JRN_PERIOD_CLOSED` | The refused ones took no `EG` number | api |
| TC-SAL-011-05 | The copied lines are not refused (BR-JRN-016) | Cheque receipts of sales whose cost centre was deactivated since; whose receivables account was deactivated as the owner role; whose receivables account then requires a project; then the bank's ledger account set to require a cost centre | A return of each of the first three; then a fourth | `200` three times, each debit on its receipt's line's account and values; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 | The refused one saved nothing | api |
| TC-SAL-011-06 | From the bank's debit line (A1, E7, E8) | The receipt's bank account's open statement with a line −1 400 000 and one −1 399 999; another account's line −1 400 000; the finance manager (no `bank.reconcile`) | A return from the first line; from the second; from the other account's; from the first with `date` before the line; from the first with `date` the day after today; as the finance manager with the line; as the finance manager without it; (another company) a line dated after today with no date, then a line's return dated today | `200` (a match of the line with the return's line 1; the line `CONCILIADA`; dated the line's date); `422 TRE_LINE_AMOUNT_MISMATCH` with `kind` `RECEIPT_RETURN`; `409 TRE_LINE_STATUS_INVALID` with `OTHER_ACCOUNT`; `400` `OUT_OF_RANGE` on `date` (`max` today) twice; `403 AUTH_FORBIDDEN` with `bank.reconcile`; `200`; `400` `OUT_OF_RANGE` on `date`, then `200` dated today | `bank_match.create` written; the statement's version +1; nothing recorded by the refusals (BR-TRE-015 as revised 2026-11-27) | api |
| TC-SAL-011-07 | One posting per line, both ways (BR-TRE-016; UC-TRE-012 E9, UC-TRE-015 E8) | A line a bank movement was recorded from, its match removed; a line a return was recorded from, its match removed | A return from the first; a bank movement, a card settlement and a deposit correction (UC-POS-010) from the second; a match of the second with its return (UC-TRE-011) | `409 TRE_LINE_STATUS_INVALID` `POSTED` with `BANK_MOVEMENT`; three times `POSTED` with `documentType` `RECEIPT_RETURN` and its id; `201` | Nothing else written | api |
| TC-SAL-011-08 | A reconciled receipt is returned; a returned one is not voided (A2; UC-SAL-010 E3, UC-TRE-014) | A cheque receipt matched in a closed reconciliation of November; December open | A return in December; a void of the receipt (UC-SAL-010); December's report | `200`; `409 SAL_RECEIPT_STATUS_INVALID` with `DEVUELTO`; `200` | November's frozen figures and the receipt's entry unchanged; December's report lists the return under `CHEQUES_EN_CIRCULACION` until it is matched | api |
| TC-SAL-011-09 | The aging at a date (UC-SAL-006, BR-SAL-021) | The clock at D + 10; a certified credit sale of 100 000; a cheque receipt of it dated D − 5; its return dated D + 2; the return voided on D + 8 | `GET /receivables` at `asOf` D, D + 3 and D + 10 | At D the sale has 0 (not listed); at D + 3 100 000; at D + 10 0 again | Each aged from the sale's original due date | api |
| TC-SAL-011-10 | Lists, pages and the counter (UC-SAL-001, UC-SAL-002, UC-SAL-007, UC-SAL-008, UC-CLI-002, C-005) | A returned receipt of two sales; a posted one; a voided one | `GET /receipts?status=DEVUELTO`; `GET /receipts/{id}`; `GET /sales?customerId=…&open=true`; `GET /sales/{id}`; the customer's page | `200` each | The list holds the returned one only; the page's `return` and `returns`; both sales in `open=true`; the sale's `receipts` lists the receipt `DEVUELTO` and its `balance` does not subtract it; `customer_balance` equals its live credit sales less its posted receipts and `customer_balance_drift()` returns nothing | api |
| TC-SAL-011-11 | Versions and keys (E6, E10) | A cheque receipt at version 1 | `If-Match: "0"`; no `If-Match`; no key; the same key and body twice; the same key with another body | `412` with `current` 1; `428`; `400` naming `Idempotency-Key`; the stored `200` twice (one return, one entry, one number); `422 IDEMPOTENCY_KEY_REUSED` | | api |
| TC-SAL-011-12 | Tenant isolation and no permission | A cheque receipt of tenant A; the accountant (no `receipt.return`); the seller | A return as a treasurer of B; as the accountant; as the seller | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `receipt.return` twice | Nothing changes in either tenant | api |
| TC-SAL-011-13 | At once (the races) | A certified credit sale of 100 000 collected 60 000 by a cheque receipt R; another sale collected by a cheque receipt S | R's return and a new receipt of 40 000 on the same sale at once; S's return and S's void (UC-SAL-010) at once; two returns of S at once | Both `200`/`201` in either order, the sale's balance 60 000 at the end (100 000 then 60 000, or 0 then 60 000); exactly one of the return `200` and the void `200`, the other `409 SAL_RECEIPT_STATUS_INVALID` or `412`; one `200` and one `409` or `412` | No deadlock in any pair; no sale's posted receipts above its total; `customer_balance_drift()` empty after each pair | api |
| TC-SAL-011-14 | The database keeps the return | A returned receipt | As the owner role, each refused at commit or at once: a return of a receipt that is not `CHEQUE` or not `CONTABILIZADO`; a second live return; the receipt set `DEVUELTO` without a live return, or `CONTABILIZADO` while one lives; an `ANULADO` set on a `DEVUELTO` receipt; the return's amount, date or accounts changed; a delete; its entry voided alone; an entry whose debit lines are not copies of the receipt's credit lines (another account or other dimensions), or whose credit is not the receipt's `debit_account_id`; an update of `customer_balance` by the application role | The database refuses each | The guards and the deferred checks name the failure; no delete grant | api |
| TC-SAL-011-15 | The journal does not void it (UC-JRN-003, UC-JRN-004) | A return's entry | `GET /journal-entries/{its entry}`; `POST /journal-entries/{it}/void` with `journal.void` | `200` with `document` `{ RECEIPT_RETURN, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `RECEIPT_RETURN` | The entry and the return unchanged | api |
| TC-SAL-011-16 | What each reader sees (UC-SAL-008, UC-TRE-021) | A return recorded from a line; the treasurer, the accountant (`receipt.read` without `bank.read`) | `GET /receipts/{id}` as each; the statement's book items (UC-TRE-021) as the treasurer | `200` each | The treasurer's `return` carries `statementLine`, the accountant's no `statementLine` key and no `bankAccount` (the receipt's rule); both see `reconciliation`; the book item's `document` `{ RECEIPT_RETURN, id }`, `bankReference` the cheque number and `party` the customer (through `BookItemDetails`) | api |
| TC-SAL-011-19 | A return mirrors the withholding (BR-SAL-022, BR-SAL-035; slice 14f) | An agent's cheque receipt of 296 000 applying 300 000 with 4000 withheld | The return; then a cash receipt of 300 000 withholding 3000 | `200`; `201` | The return's amount 296000; its entry total 300000: line 1 Cr bank 296000, line 2 Cr 112020106 4000, line 3 Dr receivables 300000; `customer_balance` 300000 higher; no drift | api |
| TC-SAL-011-20 | The database keeps a return's withholding (slice 14f) | An agent's cheque receipt withholding 4000 | As the owner role, a return whose line 2 credits another account; one without line 2; then one as the application writes it | Refused twice; passes | `receipt_return_agrees`' texts; the balance 100000 higher; no drift | api |
| TC-SAL-011-17 | A stopped customer owes again (A3) | A customer whose one sale is collected by a cheque receipt, then deactivated (UC-CLI-008) | The return | `200` | `customer_balance` back to the sale's total while `INACTIVO`; reactivated (UC-CLI-009) it is collected again (UC-SAL-009) | api |
| TC-SAL-011-18 | A return from the bank's debit line on screen (A1; added with the web stage of 10b, the 10a-2 carry-over) | A certified credit sale the spec issues as the seller; a cheque receipt of it the spec records as the treasurer into "BAC Monetaria quetzales"; a statement of that account with a line of the receipt's amount below zero | On the statement's page, "Cheque devuelto" on the line; the receipt proposed; a reason; "Registrar cheque devuelto" | The notice with the receipt's and the entry's numbers; the line under "Conciliadas"; the receipt "Devuelto" with its return; the sale owes its total again | In `finally` the statement is discarded whole (its match removed), then the finance manager voids the return, the receipt and the sale | e2e |

### UC-SAL-012: Void a returned cheque's record

**Goal:** A finance manager undoes a cheque's return recorded by mistake (the bank's error, or the wrong receipt), so the receipt pays its sales again.

**Description:** Designed and built with increment 10a-2 (2026-11-27, BR-SAL-022). On a `DEVUELTO` receipt, a holder of `receipt.void` other than the return's author voids its live return with a reason: in one transaction it reverses the return's entry through `ledger.api.Postings.voidFor(RECEIPT_RETURN, returnId)`, dated like the entry, so a closed period refuses it (BR-JRN-005); the return becomes `ANULADA` and stays in the receipt's `returns`; the receipt is `CONTABILIZADO` again, so its applications count again: each sale's balance and the customer's stored balance fall back by them. It is refused while a sale the receipt applies to is no longer `EMITIDA` / `CERTIFICADO` (it was voided, or its void is pending, since the return: A4 of UC-SAL-011) or its open balance is below what the receipt applies to it (it was collected again since): the receipt's applications are checked as a new receipt's are (UC-SAL-009 E6, E7), under the sales' locks. Refused also while the return's entry is matched in a closed reconciliation month (BR-TRE-013). A return recorded from a statement line frees the line (BR-TRE-016); its match, if the statement is open, stays and names the voided entry, as a bank movement's void.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular devolución" on a returned receipt's page; writes the reason and confirms |

**Preconditions:** Permissions `receipt.read` and `receipt.void`. The caller did not record the return (BR-APR-007). The receipt `DEVUELTO`; each of its sales `EMITIDA` / `CERTIFICADO` with a balance not below its application; the period of the return's date open.

**Postconditions (Success):** The return `ANULADA` with `void_reason`, `voided_at`, `voided_by`; its entry `VOIDED` with a reversal `RV`; the receipt `CONTABILIZADO`, its `version` one higher; each sale's balance lower by its application; `customer_balance` lower by the amount; a claimed line released; an `audit_event` `receipt.return_void` (INFO) with the receipt's number, the reason and the reversal's number; the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-SAL-022, BR-SAL-037, BR-SAL-017, BR-CLI-005, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-TRE-013, BR-TRE-016, BR-APR-005

**Prototype:** none (UC-SAL-011).

**Lock order:** the receipt `FOR NO KEY UPDATE` → its live return `FOR NO KEY UPDATE` → its sales in id order `FOR NO KEY UPDATE` → the customer (`Customers.lock`) → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds` read) → `StatementPostings.release` (the claim, never the line) → the updates ("Entities", "The returned cheques", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a returned receipt's page, clicks "Anular devolución" (for `receipt.void`, disabled for the return's author with the reason). The dialog names the return, its entry and the sales it pays again with their balances after the void, and asks for the reason (required, up to 500). Confirms |
| 2 | Web | Sends `POST /api/v1/receipts/{id}/return/void` with `{ "reason": "…" }` and `If-Match: "<the receipt's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the receipt `FOR NO KEY UPDATE`; checks it is `DEVUELTO` (E4), then its version (E5); locks its live return `FOR NO KEY UPDATE` and checks the caller did not record it (E6, `ledger.api.refuseVoidByAuthor`); locks its sales in id order and checks each is `EMITIDA` / `CERTIFICADO` (E8) with a balance, read under its lock, not below its application (E7); locks the customer |
| 5 | System | Reverses the return's entry through `Postings.voidFor(RECEIPT_RETURN, returnId, reason)` (the period shared and open, E9; the next `RV` number; `EntryVoidHolds`, E10); releases the line's claim when it has one; sets the return `ANULADA` with the reason, who and when, and the receipt `CONTABILIZADO`, raising its version (the balance trigger lowers `customer_balance`; the sales' receipts hold checks the applications at commit); inserts the `audit_event` `receipt.return_void` |
| 6 | System | Answers `200` with the receipt and the new `ETag` |
| 7 | Web | Shows "Se anuló la devolución del cobro {REC}; el cobro vuelve a aplicarse a sus facturas." and the page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.void` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |

**E4: No live return** (at Step 4) `SAL_RECEIPT_STATUS_INVALID` (BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The receipt is `CONTABILIZADO` (no return, or its return already voided, also when two voids run at once) or `ANULADO`. Answers `409` with `params.status` |

**E5: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the receipt's version while it is still `DEVUELTO`: `412` with `params.current`. No `If-Match`: `428` |

**E6: The return's author voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded the return (`created_by`), the administrator included. Answers `422` with `params.document` `RECEIPT_RETURN`. The database refuses it too (the return's guard) |
| 2 | Web | "Anular devolución" disabled with "Usted registró esta devolución: debe anularla otra persona." |

**E7: A sale collected again since** (at Step 4) `SAL_RECEIPT_ABOVE_BALANCE` (BR-SAL-017, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale's balance, read under its lock, is below the receipt's application to it (another receipt collected it after the return). Answers `422` with `params.line` (the application's, 1-based), `params.sale`, `params.balance` and `params.amount`. The database refuses it too (the sale's receipts hold at commit). The later receipt is voided first, or the return stays |

**E8: A sale no longer collectable** (at Step 4) `SAL_SALE_NOT_COLLECTABLE` (BR-SAL-011, BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale the receipt applies to was voided since the return, or its void is pending (UC-SAL-011 A4). Answers `409` with `params.line`, `params.sale`, `params.status` and `params.felStatus`. The return stays |

**E9: Period closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the return's date is closed. Answers `409` with `year` and `month` Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E10: Matched in a closed bank reconciliation** (at Step 5) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The return's entry has a line in a live match of a `CERRADO` statement: `Postings.voidFor` asks treasury's `EntryVoidHolds` after locking the entry. Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for `bank.read`. The database refuses it too. Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the line's claim released (TC-JRN-004-38) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024) |

**E12: The sale's IVA withheld again since** (at Step 4, since slice 14f) `SAL_VAT_WITHHOLDING_TAKEN` (BR-SAL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The returned receipt withheld a sale's IVA and another live receipt withholds it now (read under the sale's lock, after E8 and E7): `409` with `params.line`, `params.sale`, `params.receiptId` and `params.receipt`; nothing changes |
| 2 | Web | Names the receipt; that receipt's void comes first |

**E13: A fee note names the return** (at Step 4, since slice 15c) `SAL_CUSTOMER_NOTE_FEE_HELD` (BR-SAL-037)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live customer note (the returned cheque's fee, `PENDIENTE` or `CONTABILIZADA`) names the return, read under the return's lock: `409` with `params.note` and `params.status`; nothing changes. The database refuses it too (`receipt_return_fee_hold_tg`). The choice is to refuse, not to withdraw the note's round: the person withdraws or voids the note first |
| 2 | Web | Names the note, with a link to it |

**E11: Waited too long for a lock** (at Steps 4 and 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A receipt or a void of one of the sales, a writer of the customer, the `RV` counter or a close of the period held past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

#### Alternative Flows

**A1: A return matched in an open statement** (at Step 5) (BR-TRE-013, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The void goes on; the match stays and shows the item `VOIDED`, so that month does not close until the treasurer removes it (UC-TRE-023); the line is no longer claimed |

**A2: The cheque is returned again later** (after Step 7) (BR-SAL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A new return is recorded (UC-SAL-011); the receipt's `returns` keeps the voided one with its reversal |

#### API Endpoint

`POST /api/v1/receipts/{id}/return/void`: synchronous. `@RequiresPermission("receipt.void")`. **`If-Match` required** (the receipt's version). `Idempotency-Key` not used: the version guards it (a repeat finds the receipt `CONTABILIZADO` and answers `409 SAL_RECEIPT_STATUS_INVALID`), as a receipt's void (UC-SAL-010). Body `{ "reason": "…" }` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "El banco reversó la devolución: el cheque 004512 sí tenía fondos (nota de crédito NC-90211)." }
```

**Sample Response** `200`, `ETag: "3"`: the receipt `CONTABILIZADO`, `return` `null`, and in `returns` the voided one `{ "status": "ANULADA", "voidReason": "…", "voidedBy": { … }, "entry": { "status": "VOIDED" }, "reversal": { "number": "RV-2026-000044" } }`; its `applications` with each sale's `balance` lowered again.

**Error codes:** `SAL_RECEIPT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `SAL_RECEIPT_ABOVE_BALANCE` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `SAL_CUSTOMER_NOTE_FEE_HELD` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-012-01 | Void on screen | A cheque receipt the spec records and returns as the treasurer | The finance manager: "Anular devolución", a reason, confirm | The notice; the receipt "Contabilizado" again, the voided return listed with its reversal | The sale's balance back to what the receipt left; in `finally` the finance manager voids the receipt and the sale | e2e |
| TC-SAL-012-02 | The void undoes the return | A returned receipt of two sales (TC-SAL-011-02) | The finance manager voids the return | `200`, `ETag: "3"` | The return's entry `VOIDED` with an `RV` reversal on its date mirroring it; the receipt `CONTABILIZADO`, `return` `null`, `returns` one `ANULADA`; the receipt's own entry `POSTED` throughout; the sales' balances 0 and 250000 again; `customer_balance` 1400000 lower; one `audit_event` `receipt.return_void` INFO with the fields of the postconditions | api |
| TC-SAL-012-03 | The return's author cannot void it (E1, E6) | A return recorded by an administrator; the treasurer (no `receipt.void`) | The administrator voids it; the treasurer; then the finance manager | `422 JRN_VOID_BY_AUTHOR` with `document` `RECEIPT_RETURN`; `403 AUTH_FORBIDDEN` with `receipt.void`; `200` | Nothing changed by the refusals; as the owner role the guard refuses `voided_by` equal to `created_by` | api |
| TC-SAL-012-04 | A sale collected again since (E7) | A sale of 100 000 collected in full by a cheque receipt R, R returned, then a transfer receipt T of 100 000 on the sale | Void R's return; void T (UC-SAL-010); void R's return again | `422 SAL_RECEIPT_ABOVE_BALANCE` with `line` 1, `balance` 0, `amount` 100000; `200`; `200` | The sale's balance 0 at the end; no posted receipts above its total | api |
| TC-SAL-012-05 | A sale voided since (E8, UC-SAL-011 A4) | A returned receipt of a certified sale within its cancellation window; another whose sale's void is pending (the certifier unreachable) | The finance manager voids the first sale (UC-SAL-004: no `SAL_HAS_COLLECTIONS`); then the return's void; the second return's void | `200`; `409 SAL_SALE_NOT_COLLECTABLE` with `ANULADA` / `ANULADO`; `409` with `EMITIDA` / `ANULACION_PENDIENTE` | The returns stay `REGISTRADA` | api |
| TC-SAL-012-06 | The void frees the line (BR-TRE-016, A1) | A return recorded from a line of an open statement | Void it; remove the match (UC-TRE-023); a bank movement from the line (UC-TRE-012) | `200`; `200`; `201` | Before the removal the month does not close (`409 TRE_RECONCILIATION_MATCH_VOIDED`); the claim released at the void | api |
| TC-SAL-012-07 | Reconciled, period closed (E9, E10) | A return matched in a closed reconciliation; another dated in a month closed since | A void of each | `409 TRE_ENTRY_RECONCILED` with `year` and `month`; `409 JRN_PERIOD_CLOSED` | No number taken | api |
| TC-SAL-012-08 | States, two at once (E4) | A posted receipt never returned; a voided one; a returned one voided by two requests at once | A void of each | `409 SAL_RECEIPT_STATUS_INVALID` with `CONTABILIZADO`, then `ANULADO`; one `200` and one `409` or `412` | One reversal only; `customer_balance` lowered once | api |
| TC-SAL-012-09 | Body and versions (E3, E5) | A returned receipt at version 2 | No reason; 501 characters; an extra field; `If-Match: "1"`; no `If-Match` | `400` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428` | Unchanged | api |
| TC-SAL-012-10 | Tenant isolation | A returned receipt of tenant A | A void as a finance manager of B | `404 RESOURCE_NOT_FOUND` | Nothing changes in either tenant | api |
| TC-SAL-012-11 | At once (the races) | A returned receipt R of a sale of 100 000; another returned receipt S of a certified sale within its window | R's return void and a new receipt of 100 000 on the sale at once; S's return void and S's sale's void (UC-SAL-004) at once | Exactly one of the void `200` and the receipt `201`, the other `422 SAL_RECEIPT_ABOVE_BALANCE`; either the void `200` and then the sale's void `409 SAL_HAS_COLLECTIONS`, or the sale's void request and then the return's void `409 SAL_SALE_NOT_COLLECTABLE` | No deadlock; no sale's posted receipts above its total; `customer_balance_drift()` empty | api |
| TC-SAL-012-13 | A newer withholding refuses the return's void (E12; slice 14f) | An agent's sale of 600 000; a cheque receipt applying 300 000 withholding 4000, returned; a cash receipt of 100 000 withholding 3000 | Void the return; void the cash receipt; void the return | `409 SAL_VAT_WITHHOLDING_TAKEN` with `receiptId` the cash receipt; `200`; `200` | The receipt `DEVUELTO` after the refusal, `CONTABILIZADO` at the end; no drift | api |
| TC-SAL-012-14 | A fee note names the return (E13; slice 15c) | A returned receipt whose return a pending fee note names; then the note posted; then voided | The return's void each time; as the owner role, its `UPDATE` to `ANULADA` | `409 SAL_CUSTOMER_NOTE_FEE_HELD` twice, then `200`; refused at commit with "a live customer note" | The return `REGISTRADA` until the note is voided | api |
| TC-SAL-012-12 | Returned again (A2) | A return voided | A second return (UC-SAL-011); `GET /receipts/{id}` | `200`; `200` | `returns` two, newest first, the first `ANULADA` with its reversal; one live return at a time (as the owner role a second live one is refused) | api |

### UC-SAL-013: List the price changes at sale

**Goal:** A manager or the auditor sees every price sold off the list and every manual discount, who sold it, who authorised it and why.

**Description:** Slice 12d (the user's approved list of 2026-12-07; backend built 2026-12-07, stage 3). "Ventas › Cambios de precio": one row per sale line sold at a price other than its list price (`LINE_PRICE`) and per manual discount (`DISCOUNT`), each co-signed (BR-SAL-023), whatever the sale's state now. Columns: Fecha, Factura (a link to UC-SAL-002), Sucursal, Cliente, Vendedor, Autorizó, Motivo, and for a line Producto, Cantidad, Precio de lista, Precio vendido and the difference; for a discount Subtotal and Descuento. Filters: dates, branch, seller, kind. The associate discount is not listed: it is no one's decision (BR-SAL-024).

| Field | Value |
|---|---|
| Primary Actor | Price-change reader |
| Trigger | Opens "Cambios de precio" under Ventas |

**Preconditions:** Permission `price_override.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-023, BR-AUTH-011, BR-APR-005

**Prototype:** none (V136 records no authorisation of a price). Deliberate: the list's c-66 a.

**Counts:** none. Paged with `hasNext`, no total.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cambios de precio"; sets the filters |
| 2 | Web | Sends `GET /api/v1/sale-price-changes` with the filters, `page`, `size` and `sort` |
| 3 | System | Reads, under RLS, the company's sale lines and sales that name a co-signature (served by `sale_line_price_cosignature_uq` and `sale_discount_cosignature_uq`, which hold only those), filtered and sorted, one page plus one row; then who co-signed each, why and when (`auth.api.CoSignatures.find`), the customers, branches, products and people's names in one read each |
| 4 | System | Answers `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `price_override.read` |
| 2 | Web | The menu shows no "Cambios de precio" |

**E2: Invalid query** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A date not ISO, `from` after `to`, a `branchId` or `sellerId` not a UUID, a `kind` outside the two: `400 QUERY_PARAM_INVALID` with `params.param`; a sort outside `saleDate`, `number`: `400 SORT_FIELD_INVALID`; a size outside 1 to 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Nothing found** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "No hay cambios de precio en el período." |

#### API Endpoint

`GET /api/v1/sale-price-changes`: synchronous, offset paging (`page`, `size` up to 200, default 50).

**Filters:** `from`, `to` (the sale date, inclusive), `branchId`, `sellerId` (who issued the sale), `kind` (`LINE_PRICE`, `DISCOUNT`).

**Sort:** `saleDate` (default, descending, then the number), `number`; then the line ascending (the discount, line 0, first) and the sale's id, so the order is stable.

**Sample Response** `200`

```json
{ "items": [ { "kind": "LINE_PRICE", "sale": { "id": "…", "number": "VTA-2026-000014", "status": "EMITIDA", "saleDate": "2026-12-07" },
               "branch": { "id": "…", "code": "01", "name": "Central", "active": true },
               "customer": { "id": "…", "code": "CLI-0004", "legalName": "Comercial La Ceiba", "nit": "1234567", "status": "ACTIVO", "finalConsumer": false },
               "seller": { "id": "…", "name": "Ana López" }, "cosigner": { "id": "…", "name": "Luis Pérez" },
               "reason": "Cliente frecuente, precio de temporada", "authorizedAt": "2026-12-07T15:02:11Z", "lineNo": 1,
               "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "kind": "PRODUCTO", "active": true },
               "quantity": 2000, "listPrice": 5000, "unitPrice": 4500, "subtotal": null, "discount": null } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-013-01 | The list, its filters and order (with TC-SAL-003-35, in `integrations`) | A sale with two co-signed lines and a co-signed discount; a reader with `price_override.read`; the seller without it; another company | `GET` with no filter; by kind; by seller; by another branch; from tomorrow; sorted by `total`; `kind=OTRO`; as the seller; as the other company's reader | `200` with the discount (line 0) then lines 1 and 2; 1, 2, 3, 0 and 0 rows; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403`; `200` empty | List and unit prices, subtotal and discount, the seller and the reason on each row | api |
| TC-SAL-013-02 | "Cambios de precio" on screen | The demo's finance manager; a sale the spec issues with a line co-signed by the commercial manager | Open "Ventas › Cambios de precio" | The row with the seller, the supervisor, the reason, the list and sold prices | Not in the menu for the seller (`sale.create` only) | e2e |

### UC-SAL-020: List quotes

**Goal:** A reader finds the company's quotes by state, customer, date or text.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030). The quotes of the company, paged, each with its state as read on today's date in Guatemala: `ABIERTA`, `VENCIDA` (open, not converted, `validUntil` before today), `CONVERTIDA` (a live sale names it, BR-SAL-031) or `ANULADA`. The items carry the quote's shape (UC-SAL-021) without `lines` and `sales`.

| Field | Value |
|---|---|
| Primary Actor | Reader (any holder of `sale.read`) |
| Trigger | Opens "Cotizaciones" (`/ventas/cotizaciones`) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-030, BR-SAL-031, BR-APR-005

**Prototype:** `VISTAS.cotizaciones` V136 L3080 (parity table "Cotizaciones").

**Counts:** none: the list answers `hasNext`, no total (a derived state is not a fixed dimension).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/quotes` with the filters in the URL |
| 2 | System | Validates the query (E2); reads the page of the tenant's quotes, the state derived in SQL from the stored status, the live sale (`sale_quote_live_key`) and `valid_until` against today |
| 3 | System | Answers `200` with `items` and `page` (`size`, `hasNext`) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read` |

**E2: A bad sort or filter** (at Step 2) [api] `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sort outside the whitelist: `400 SORT_FIELD_INVALID`. A state outside the four, a malformed id or date, `from` after `to`, a `q` over 50 characters or with a control character: `400 QUERY_PARAM_INVALID` with `params.param` |

#### Alternative Flows

**A1: By state** (at Step 2) (BR-SAL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` may repeat; the quotes whose state as read is one of them. `VENCIDA` has no index of its own: the tenant's quotes are read in `quote_date_idx` order and the state computed per row (a company's quotes are a few thousand a year). Not measured: no plan of this list or of the `VENCIDA` filter was taken at volume with slice 15a; to be measured before the volume grows. The sort by `total` has no index either (unlike `sale_total_idx`): a sort of the tenant's quotes, left unindexed at a quote's volume (db-reviewer, 2026-12-07, WARN); an index `(tenant_id, total, id)` is the remedy if a plan needs it |

**A2: By text** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `q` matches part of the `COT` number, or of the prospect's name ignoring case and accents, or the prospect's NIT when the text normalises to one. A customer's quotes are found by `customerId` (the picker), not by its name |

#### API Endpoint

`GET /api/v1/quotes`: synchronous. `@RequiresPermission("sale.read")`. Offset paging (`page`, `size` up to 200, default 50). Filters: `status` (`ABIERTA`, `VENCIDA`, `CONVERTIDA`, `ANULADA`, repeatable), `customerId`, `from` and `to` (the quote date, inclusive), `q`. Sort whitelist `quoteDate`, `number`, `total`; **default `-quoteDate`**, then the number and the id in the same direction.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "number": "COT-2026-000002", "status": "ABIERTA", "quoteDate": "2026-12-07", "validityDays": 15, "validUntil": "2026-12-22", "customer": null, "prospect": { "name": "Constructora Peñón", "nit": "4455667", "contact": "Ana, 5555-1234" }, "total": 609000, "sale": null, "version": 1 } ], "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `SORT_FIELD_INVALID` (400), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-020-01 | Default order and the states | A quote 20 days old (`VENCIDA`), two open today, one cancelled, one converted | `GET /quotes`; `status=VENCIDA`; `status=CONVERTIDA`; `status=ANULADA&status=VENCIDA`; `sort=number&size=2` | `200` each | Newest date first, then the number descending (a tie on the date); the states as read; no `lines`; each filter keeps its quotes; `hasNext` true on a page of 2 | api |
| TC-SAL-020-02 | Filters and refusals (E2, A2) | Quotes of two customers and a prospect "Constructora Peñón" | `customerId`; `q=penon`; `q=445566`; `q=-000001`; `to` yesterday; `sort=customer`; `status=CERRADA`; `from=2026-13-01` | The matching quotes; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` twice | Accents and case ignored | api |
| TC-SAL-020-03 | The list on screen | Quotes in each state (the spec creates them) | Opens "Cotizaciones", picks the chip "Vencidas" | The table with number, date, party, total, valid until and state | The chip in the URL | e2e |

### UC-SAL-021: See a quote

**Goal:** A reader sees a quote with its lines, its state and the sales that named it.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030, BR-SAL-031). The quote's shape with `lines` in order and `sales`: every sale that names the quote, newest first, a rejected or voided one included; `sale` is the live one. The page offers "Imprimir / PDF" (the browser's print layout, the approved list), "Editar" and "Anular" while the quote may change (`sale.create`), and "Convertir a venta" while it is `ABIERTA` or `VENCIDA` (`sale.create`, UC-SAL-003 A13).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a quote from the list, from a sale's page or by its link |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-030, BR-SAL-031, BR-APR-005

**Prototype:** none (the prototype's quote has no page; parity table "Cotizaciones").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/quotes/{id}` |
| 2 | System | Reads the quote of the tenant (E2), its lines, its products as they are now (`active`, `forSale`), its sales and its party |
| 3 | System | Answers `200` with the quote and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

#### Alternative Flows

**A1: Printed** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Imprimir / PDF" prints the quote on letter portrait: the company, the number, the dates, the party, the lines, the totals and the validity; the browser saves it as a PDF. Spanish only (`backend/CLAUDE.md`, "Errors are codes") |

#### API Endpoint

`GET /api/v1/quotes/{id}`: synchronous. `@RequiresPermission("sale.read")`.

**The quote's shape** (`QuoteResponse`): `id`, `number`, `status` (as read), `quoteDate`, `validityDays`, `validUntil`, `customer` (`{ id, code, legalName, nit, status, finalConsumer }` or `null`), `prospect` (`{ name, nit, contact }` or `null`), `branch` (`{ id, code, name, active }`), `notes`, `currency`, `vatRate`, `vatExempt`, `subtotal`, `discount`, `total`, `base`, `vat`, `lineCount`, `sale` (`{ id, number, status, felStatus, saleDate, total }` of the live sale, or `null`), `quotedBy` and `cancelledBy` (`{ id, name }`), `cancelReason`, `cancelledAt`, the standard columns; on a single quote `lines` (`[{ lineNo, product: { id, code, name, unit, kind, active, forSale }, description, quantity, listPrice, unitPrice, amount, discount, base, vat }]`) and `sales` (the same refs as `sale`, newest first).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-021-01 | Lines and sales | A quote of a service with a description and a good; a conversion the certifier rejected, then a live one | `GET /quotes/{id}`; an unknown id | `200`; `404 RESOURCE_NOT_FOUND` | Lines in order with the product's kind; `CONVERTIDA`; `sale` the live one; `sales` both | api |
| TC-SAL-021-02 | The page and its print | A prospect's quote (the spec creates it) | Opens it; "Imprimir / PDF" | The party, lines, totals and validity; the buttons by permission and state | The print layout shows the quote without the rail | e2e |

### UC-SAL-022: Create a quote

**Goal:** A seller offers prices to a customer or a prospect, with lines, a discount and a validity, before any sale.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030; the user's answer c-96 b and the approved list). The quote is priced as a sale is (the list price at the quote's branch by default, the branch's price or else the tier, BR-INV-024, as `Products.salePrices` answers since slice 12d; the header discount shared, the IVA split at the date's rate, the customer's exemption if valid on the quote date) and numbered `COT-YYYY-NNNNNN` (BR-NUM-002 widened). It moves no stock, credit or ledger account, and checks no credit limit or stock.

**Slice 19c** (built 2026-12-09): a quote has product and service lines only; an asset is sold on a sale invoice with its own authorisation (UC-SAL-003 A14) and never through a quote: a line with `fixedAssetId` is refused as an unknown field (`VALIDATION_FAILED`, `UNKNOWN_FIELD`).

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Nueva cotización" on the list |

**Preconditions:** Permission `sale.create`. The page reads customers (`customer.read`), branches (`dimension.read`) and products (`product.read`), as the issue page does.

**Postconditions (Success):** A `quote` `ABIERTA` at version 1 with its lines; the `COT` counter one higher; an `audit_event` `quote.create` (INFO) with the number, the party, the date, the validity, the discount, the total and the line count.

**Rules:** BR-SAL-030, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-CLI-001, BR-INV-006, BR-INV-017, BR-TAX-001, BR-NUM-001, BR-NUM-002, BR-APR-005

**Prototype:** `quoteAdd` V136 L3081 (a free-text client, a description and an estimated total; parity table "Cotizaciones").

**Lock order:** the customer (`Customers.share`) → the branch `FOR SHARE` → the products read → the `COT` counter → the inserts. Nothing locks a quote before its customer in the other order (migration `sal_quote`, header).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks a customer, or writes a prospect (name, optional NIT, optional contact); the date (today by default), the branch, the validity (15 days), the lines (product, quantity, price: the list price at the quote's branch proposed, BR-INV-024; proposed again when the branch changes, unless typed) and a discount; saves |
| 2 | Web | Sends `POST /api/v1/quotes` with an `Idempotency-Key` |
| 3 | System | Validates the body (E3): exactly one party, the date not after today nor before 2026-01-01, the validity 1 to 365, 1 to 50 lines, the prices and quantities within their limits, the discount below the subtotal, unknown fields refused |
| 4 | System | In one transaction: shares the customer and checks it is `ACTIVO` (E4); shares the branch, active; reads the products, each active and for sale (E5); prices the lines at their list price at the quote's branch when no price is sent (`Products.salePrices`, BR-INV-024; `listPrice` keeps it either way); splits the figures; takes the next `COT` number of the quote date's year; inserts the quote and its lines; inserts the `audit_event` |
| 5 | System | Answers `201` with the quote, `Location` and `ETag: "1"` |
| 6 | Web | Opens the quote's page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.create` |

**E3: Body invalid** (at Step 3) [api] `VALIDATION_FAILED` (BR-SAL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither party: `customerId` `REQUIRED`; both: `prospect` `NOT_ALLOWED_VALUE`; a prospect's NIT that is not one: `prospect.nit` `INVALID_FORMAT`; the date: `OUT_OF_RANGE` with `max` (today) or `min` (2026-01-01); `validityDays` `OUT_OF_RANGE`; `lines` `OUT_OF_RANGE` (0 or more than 50); the discount above the subtotal: `discount` `OUT_OF_RANGE` with `max`; an unknown customer, branch or product: `REFERENCE_NOT_FOUND`; an inactive branch or product: `REFERENCE_INACTIVE`. Every error of the body at once |

**E4: A customer that is not ACTIVO** (at Step 4) `SAL_CUSTOMER_NOT_ACTIVE` (BR-SAL-030, BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.customer` and `params.status`; the web offers to quote it as a prospect |

**E5: A product not for sale** (at Step 4) `INV_PRODUCT_NOT_FOR_SALE` (BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.product` and `params.lineNo` (the first such line) |

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A stop of the customer or the `COT` counter held past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A replay** (at Step 2) (`API_CONVENTIONS.md`, `Idempotency-Key`)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key and body answer the stored `201`; no second quote |

**A2: An exempt customer** (at Step 4) (BR-SAL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer's exemption valid on the quote date: `vatExempt` true, no IVA. An ended exemption is not refused: the quote is taxed (a sale would be refused, UC-SAL-003 E8) |

#### API Endpoint

`POST /api/v1/quotes`: synchronous. `@RequiresPermission("sale.create")`. **`Idempotency-Key` required.** Body: `quoteDate`, `validityDays` (default 15), `customerId` or `prospect` (`{ name, nit, contact }`), `branchId`, `discount` (default 0), `currency` (`GTQ`), `notes`, `lines` (`[{ productId, description, quantity, unitPrice }]`, `unitPrice` default the tier price).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "quoteDate": "2026-12-07", "validityDays": 15, "prospect": { "name": "Constructora Peñón", "nit": "4455667", "contact": "Ana, 5555-1234" }, "branchId": "…", "discount": 1000, "lines": [ { "productId": "…", "quantity": 2000 }, { "productId": "…", "quantity": 1000, "unitPrice": 600000, "description": "Instalación" } ] }
```

**Sample Response** `201`, `Location: /api/v1/quotes/{id}`, `ETag: "1"`: the quote `ABIERTA`, `COT-2026-000001`, its lines and `sales: []`.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_CUSTOMER_NOT_ACTIVE` (422), `INV_PRODUCT_NOT_FOR_SALE` (422), `IDEMPOTENCY_KEY_REQUIRED` (400), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-022-01 | A customer's quote | A credit customer; a good at 5 000 and a service | Two units of the good at its list price (the tier: no branch price), the service at 600 000, discount 1 000 | `201`, `ETag: "1"`, `Location` | `COT-YYYY-000001`, `ABIERTA`, `validUntil` today plus 15; the list prices kept; totals and split; `quote.create` audited; no balance moved | api |
| TC-SAL-022-02 | A prospect | None | A prospect with a NIT written `0123456-k` and a contact | `201` | The NIT `123456K`; the name trimmed; `vatExempt` false; `customer` null | api |
| TC-SAL-022-03 | The body (E3) | None | No party and no lines; both parties, a bad NIT, tomorrow, validity 0, an unknown field; a date in 2025 | `400` with every field error | No quote | api |
| TC-SAL-022-04 | A customer not ACTIVO (E4) | A blocked customer | A quote for it; an unknown customer | `422 SAL_CUSTOMER_NOT_ACTIVE` with `status` `BLOQUEADO`; `400` | Nothing saved | api |
| TC-SAL-022-05 | A product not for sale or inactive (E5, E3) | A good turned off for sale; an inactive good | A quote naming each | `422 INV_PRODUCT_NOT_FOR_SALE`; `400` `lines[0].productId` `REFERENCE_INACTIVE` | Nothing saved | api |
| TC-SAL-022-06 | Exemption (A2) | A customer exempt until today; one until yesterday | A quote for each | `201` each | The first with no IVA; the second taxed | api |
| TC-SAL-022-07 | Replay (A1) | None | The same key twice | `201` twice, the same id | One quote | api |
| TC-SAL-022-08 | Permissions (E1) | A reader with `sale.read` only; a person with neither | Create; read; cancel | `403` each | Nothing saved | api |
| TC-SAL-022-09 | The database's rules, as the owner role | A quote | Insert one `ANULADA`; change the number; skip the version; update a line; add or delete a line without the totals; delete the quote; a prospect beside the customer; a change and a line's delete in a `REPEATABLE READ` transaction; a sale inserted naming another customer's quote; a cancel that changes the notes; reopen a cancelled one; a sale inserted naming the cancelled one; change a sale's `quote_id` | Each refused, with the message of the guard that refuses it (`quote_guard`, `quote_line_guard`, `quote_lines_agree`, `quote_party_ck`, the `READ COMMITTED` assertion, `sale_quote_check_tg`, `sale_guard`); the plain cancel accepted | The application role cannot delete a quote nor update a line (`42501`) | api |
| TC-SAL-022-10 | A converted quote is frozen in the database | A quote converted | As the owner: change it, delete its lines, cancel it; clear the sale's `quote_id` | Each refused by its guard; `sale_quote_live_key` is the partial unique index on `(tenant_id, quote_id)` of the `EMITIDA` sales (its definition read: a copy of the sale collides on its entry first) | One sale names it | api |
| TC-SAL-022-11 | Tenant isolation | A quote of company B | As A: read it, cancel it, convert it | `404`; `404`; `400` `quoteId` `REFERENCE_NOT_FOUND` | Nothing changes | api |
| TC-SAL-022-12 | On screen | A customer and a product (the spec creates them) | "Nueva cotización", a prospect, two lines, a discount, save | The quote's page | Its number and totals | e2e |
| TC-SAL-022-13 | At once (UC-SAL-003 A13, UC-SAL-024) | Two quotes; repeated 3 times | Two conversions of one quote by two people at once; a conversion and a cancel of the other at once | One `201` and one `409 SAL_QUOTE_STATUS_INVALID`; one passes and the other answers `409` (the quote ends `CONVERTIDA` or `ANULADA`) | No `500`: the quote is locked by a statement of its own and read by the next, so the waiter sees the sale committed meanwhile | api |
| TC-SAL-022-14 | The list price at the quote's branch (slice 12d, BR-INV-024) | The good's own price Q48.00 at the first branch (UC-INV-024); its tier 5 000 | A quote of 2 units without a price at the first branch; the same at the second; a sale from the first at 4 800 | `201` twice; `201` | The first quote's `unitPrice` and `listPrice` 4800, the second's `listPrice` 5000; the sale needs no co-signature (at its list price) | api |

### UC-SAL-023: Change a quote

**Goal:** A seller corrects an open quote before it is converted.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030). A merge patch of UC-SAL-022's body: a field not sent keeps its value; `customerId` or `prospect` replaces the party (the other is cleared); `lines`, when sent, replace the lines whole, priced again (the tier when no price is sent); lines not sent keep their prices and list prices. The figures are computed again on every change (the rate and the exemption of the date), and the customer, when the quote names one, must be `ACTIVO` again. Only while the quote is `ABIERTA` (or `VENCIDA`) and no live sale names it.

**Slice 19c** (built 2026-12-09): a quote never becomes a sale of fixed assets (UC-SAL-003 A14 allows no `quoteId`).

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Editar" on the quote's page |

**Preconditions:** Permission `sale.create`. The quote `ABIERTA`, not converted.

**Postconditions (Success):** The quote at its version plus one with its new content and lines; an `audit_event` `quote.update` (INFO) with the summary before and after.

**Rules:** BR-SAL-030, BR-SAL-031, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-CLI-001, BR-INV-006, BR-INV-017, BR-TAX-001, BR-NUM-002, BR-APR-005

**Prototype:** none.

**Lock order:** the quote `FOR NO KEY UPDATE` → the customer (`Customers.share`) → the branch `FOR SHARE` → the products read → the update, the lines deleted and inserted.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes the quote on the edit page (the same form as UC-SAL-022) and saves |
| 2 | Web | Sends `PATCH /api/v1/quotes/{id}` with `If-Match` |
| 3 | System | Validates the body as UC-SAL-022's, each field only when sent (a field sent as `null` that cannot be empty is `REQUIRED`; `notes` `null` clears it) |
| 4 | System | In one transaction: locks the quote (E2), checks its version (E5) and its state (E4); merges the patch; a date in another year than the number's is refused (E3); shares the customer, `ACTIVO` (E6); checks a new branch and the products of new lines (E7); prices, splits and updates the quote; replaces its lines; inserts the `audit_event` |
| 5 | System | Answers `200` with the quote and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.create` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

**E3: Body invalid** (at Steps 3 and 4) [api] `VALIDATION_FAILED` (BR-SAL-030, BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-022 E3; also a `quoteDate` in another year than the quote's: `OUT_OF_RANGE` with `min` and `max` the year's first and last day (the number keeps its year) |

**E4: Not open** (at Step 4) `SAL_QUOTE_STATUS_INVALID` (BR-SAL-030, BR-SAL-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The quote is `ANULADA`, or a live sale names it: `409` with `params.status` (`ANULADA`, `CONVERTIDA`) and, when converted, `params.sale` (the sale's number). The database refuses it too (`quote_guard`, `quote_line_guard`) |

**E5: Stale version** (at Step 4) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match`: `428` |

**E6: A customer that is not ACTIVO** (at Step 4) `SAL_CUSTOMER_NOT_ACTIVE` (BR-SAL-030, BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.customer` and `params.status` |

**E7: A product not for sale** (at Step 4) `INV_PRODUCT_NOT_FOR_SALE` (BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only when `lines` are sent: `422` with `params.product` and `params.lineNo` |

#### Alternative Flows

**A1: The header only** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `lines` the stored lines are kept with their prices (a product turned off since is not checked); the figures follow the new date, discount and party |

#### API Endpoint

`PATCH /api/v1/quotes/{id}`: synchronous. `@RequiresPermission("sale.create")`. **`If-Match` required.** Body: any part of UC-SAL-022's (`QuotePatchRequest`).

**Sample Request** `If-Match: "1"`

```json
{ "validityDays": 30, "discount": 500, "lines": [ { "productId": "…", "quantity": 4000 } ] }
```

**Sample Response** `200`, `ETag: "2"`: the quote with its new lines and figures.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_QUOTE_STATUS_INVALID` (409), `SAL_CUSTOMER_NOT_ACTIVE` (422), `INV_PRODUCT_NOT_FOR_SALE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-023-01 | A change | An open quote at version 1 | New validity, discount, notes and two lines; then a prospect and `notes: null` | `200`, `ETag: "2"`; `200` | `validUntil`, totals and lines changed; the party replaced and the notes cleared, the lines kept; two `quote.update` | api |
| TC-SAL-023-02 | Versions and body (E3, E5) | An open quote | `If-Match: "7"`; none; `discount: null` | `412`; `428`; `400` | Unchanged | api |
| TC-SAL-023-03 | Not open (E4) | A converted quote; a cancelled one | A change of each | `409 SAL_QUOTE_STATUS_INVALID` with `CONVERTIDA` and the sale's number; `409` | Unchanged | api |
| TC-SAL-023-05 | The number's year (E3) | The clock at 2027-01-05; a quote dated that day | `quoteDate` 2026-12-30; then 2027-01-04 | `400 VALIDATION_FAILED` `quoteDate` `OUT_OF_RANGE` with `min` 2027-01-01; `200` | The number keeps 2027 | api |
| TC-SAL-023-04 | On screen | An open quote (the spec creates it) | "Editar", a new line, save | The page | The new total | e2e |

### UC-SAL-024: Cancel a quote

**Goal:** A seller cancels a quote the customer will not take, keeping its number and the reason.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030). An `ABIERTA` (or `VENCIDA`) quote that no live sale names becomes `ANULADA` with a reason; it is terminal and keeps its number. A quote whose sale was rejected or voided may be cancelled (the sale freed it, BR-SAL-031).

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Anular" on the quote's page; writes the reason and confirms |

**Preconditions:** Permission `sale.create`. The quote `ABIERTA`, not converted.

**Postconditions (Success):** The quote `ANULADA` with `cancel_reason`, `cancelled_at`, `cancelled_by`, its version one higher; an `audit_event` `quote.cancel` (INFO) with the number and the reason.

**Rules:** BR-SAL-030, BR-SAL-031, BR-APR-005

**Prototype:** none (the prototype's quotes are never cancelled).

**Lock order:** the quote `FOR NO KEY UPDATE`, then the update.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular", the reason (required, up to 500), confirms |
| 2 | Web | Sends `POST /api/v1/quotes/{id}/cancel` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the quote (E2); checks its version (E4) and its state (E3); sets it `ANULADA`; inserts the `audit_event` |
| 4 | System | Answers `200` with the quote and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.create` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

**E3: Not open** (at Step 3) `SAL_QUOTE_STATUS_INVALID` (BR-SAL-030, BR-SAL-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Already `ANULADA`, or a live sale names it: `409` with `params.status` and, when converted, `params.sale`. The database refuses it too |

**E4: Stale version or no reason** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` without `If-Match`; `400` without a reason or with one over 500 |

#### Alternative Flows

**A1: A quote freed by its sale's void** (at Step 3) (BR-SAL-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its sale was voided (UC-SAL-004) or rejected (BR-SAL-013): the quote reads `ABIERTA` again and is cancelled as any other |

#### API Endpoint

`POST /api/v1/quotes/{id}/cancel`: synchronous. `@RequiresPermission("sale.create")`. **`If-Match` required.** `Idempotency-Key` not used: the version guards it. Body `{ "reason": "…" }` (1 to 500).

**Sample Request** `If-Match: "1"`

```json
{ "reason": "El cliente eligió otro proveedor." }
```

**Sample Response** `200`, `ETag: "2"`: the quote `ANULADA` with `cancelReason`, `cancelledAt` and `cancelledBy`.

**Error codes:** `SAL_QUOTE_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-024-01 | A cancel | An open quote | Cancel with a reason; again; an empty body | `200`; `409 SAL_QUOTE_STATUS_INVALID`; `400` | `ANULADA` with the reason, who and when; `quote.cancel` with the reason | api |
| TC-SAL-024-02 | Converted, then freed (E3, A1) | A converted quote | Cancel; void its sale (UC-SAL-004); cancel | `409`; `200`; `200` | The quote `ABIERTA` after the void | api |
| TC-SAL-024-03 | On screen | An open quote (the spec creates it) | "Anular", a reason, confirm | The page "Anulada" | The reason shown | e2e |

---

### UC-SAL-025: See a customer's statement of account

**Goal:** A reader sees what a customer owed at the start of a range, every movement of the range with the running balance, what it owes at its end and which sales are still open.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-032; the user's answer c-98 b and the approved list: read with `sale.read` and `receipt.read`). The opening and the closing are UC-SAL-006's own cuts of the customer (its aging's total at `from - 1` and at `to`, BR-SAL-021), so the statement and the aging never disagree; the movements between them are the documents that move the balance, each on BR-SAL-021's date; the open documents are the aging's own rows at `to`. Served by `sales` (`sales.rec`, beside the aging), the customer's code, name and NIT read through `partners.api.Customers`. Printed by the browser ("Imprimir"); a CSV on request.

| Field | Value |
|---|---|
| Primary Actor | Reader (holder of `sale.read` and `receipt.read`) |
| Trigger | "Estado de cuenta" on the customer's page (UC-CLI-002) or on an aging row (UC-SAL-006); `/ventas/estado-de-cuenta?cliente={id}` |

**Preconditions:** Permissions `sale.read` and `receipt.read`.

**Postconditions (Success):** Nothing changes (the CSV writes `report.export`, A2).

**Rules:** BR-SAL-032, BR-SAL-021, BR-CLI-005, BR-PRL-034, BR-APR-005

**Prototype:** none: V136 has a supplier's statement only (parity table in `UseCase-PAY.md`, UC-PAY-030).

**Revision 20f** (designed 2026-12-11, BR-PRL-034): the movements of step 5 also hold each payroll deduction (`PAYROLL_DEDUCTION`, a credit of its amount on the Guatemala date its run was approved, `number` the run's `NOM-…` and `reference` the pay period, e.g. "Q2 2026-11") and its release (`PAYROLL_DEDUCTION_RELEASE`, a charge on the date the run was voided); the opening and closing are UC-SAL-006's revised cuts, so the statement and the aging still agree. Tested by TC-SAL-047-04.

**Counts:** none. The statement is not paged: the range is at most 366 days of one customer's documents.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customers/{id}/account-statement?from=&to=` |
| 2 | System | Checks `receipt.read` besides `sale.read` (E1), before looking the customer up; validates the range (E3); in one read-only transaction at repeatable read: |
| 3 | System | Finds the customer of the tenant (E2) |
| 4 | System | Reads the opening, the aging's total of the customer at `from - 1`, and the closing, its total at `to` (BR-SAL-021, as UC-SAL-006 A2 computes them) |
| 5 | System | Reads the movements dated `from`..`to` (BR-SAL-032): a credit sale (`SALE`, a charge of its total on its sale date) and its annulment (`SALE_VOID`, a credit on the Guatemala date of the void); a receipt (`RECEIPT`, a credit of its amount on its receipt date) and its void (`RECEIPT_VOID`, a charge); a cheque's return (`CHEQUE_RETURN`, a charge) and the return's void (`CHEQUE_RETURN_VOID`, a credit), on the days the receipt's returned state changes (BR-SAL-021's clause the day before and on each day a return of it is dated or voided: a return dated from a bank line inside an earlier return's days, UC-SAL-011 A1, moves nothing). A rejected sale and a cash sale never appear. Ordered by date, then the time of the event, then the document's id and the kind; each with the running balance from the opening |
| 6 | System | Reads the open documents: the customer's credit sales with a balance at `to`, by due date, then number and id, each with its total, balance and the days past due at `to` (0 when not yet due) |
| 7 | System | Answers `200` with the customer, `from`, `to`, `openingBalance`, `movements`, `totals` (`charges`, `credits`), `closingBalance` and `openDocuments` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `sale.read`: `403` with `params.permission` = `sale.read`. With it but without `receipt.read`: `403` with `params.permission` = `receipt.read`, whether the id names a customer or not |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a customer of the tenant (another company's included) or not an id: `404` |

**E3: A bad range** (at Step 2) [api] `QUERY_PARAM_INVALID` (BR-SAL-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed or repeated date, `to` after today in Guatemala, `from` before 2026-01-01, `from` after `to`, more than 366 days from `from` to `to` (inclusive), or another query parameter: `400` with `params.param` naming it (as the books' ranges, UC-FIN-002) |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `to` defaults to today in Guatemala, `from` to the 1st of January of `to`'s year |

**A2: As a CSV** (at Step 7) (`UseCase-FIN.md`, `report.export`)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the same request with `Accept: text/csv` ("Descargar CSV") |
| 2 | System | Answers the statement as `estado-de-cuenta-cliente-{from}-{to}.csv` (Spanish headings, amounts in quetzales with two decimals, a cell starting a formula neutralised): the customer, the range, the opening, each movement, the totals with the closing, then "Documentos abiertos"; and writes `report.export` (INFO, `report` = `CUSTOMER_ACCOUNT_STATEMENT`, the customer, `from` and `to`) in the transaction that read it |

**A3: Print** (at Step 7)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Imprimir" prints the page with the browser's print layout (the user's answer: "PDF" is the browser's print); nothing is sent |

**A4: The page** (Web; slice 15a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `/ventas/estado-de-cuenta?cliente=&desde=&hasta=` (`sales`, `receivables/statement-page.ts`), behind `sale.read` and `receipt.read`; reached from "Estado de cuenta" on an aging row (up to the aging's date) and on the customer's page, each shown only with both permissions. The customer is chosen in a combobox with `customer.read`, else read from the URL; with none the page asks for one and sends nothing. A range E3 would refuse is named in a banner and not sent |
| 2 | Web | The tiles "Saldo inicial", "Cargos", "Abonos", "Saldo final"; the movements (Fecha, Tipo, Documento linking to the sale or the receipt, Referencia, Vence, Cargo, Abono, Saldo) between the opening row and the totals row; then "Documentos abiertos" (Factura, Fecha, Vence, Total, Saldo, Días vencidos: 61 to 90 in the warning tone, more than 90 in the danger tone, as UC-SAL-006). The printed heading names the customer and the range |

#### API Endpoint

`GET /api/v1/customers/{id}/account-statement`: synchronous. `@RequiresPermission("sale.read")` and `receipt.read` checked by the controller. Query `from`, `to` (dates, optional). `Accept: application/json` (default) or `text/csv` (A2, left out of the OpenAPI document). Read at repeatable read; not paged. Plans (AccountStatementPlanTest, a volume test: 6 000 credit sales and receipts of 40 customers, 600 returns): the movements over a year of a customer with 150 sales and receipts, every receipt returned (a third of the returns voided), 2.1 ms through `sale_credit_customer_idx` and `receipt_customer_idx`, each receipt's returns through `receipt_return_receipt_idx` (the change-day probes run); its 150 open documents 0.6 ms through `sale_credit_customer_idx`; the opening and closing are UC-SAL-006 A2's measured aggregate.

**Sample Response** `200`

```json
{ "customer": { "id": "…", "code": "CLI-000012", "legalName": "Seguridad Integral, S.A.", "nit": "1234567", "status": "ACTIVO" }, "from": "2026-01-01", "to": "2026-12-07", "openingBalance": 0, "movements": [ { "date": "2026-11-02", "kind": "SALE", "documentType": "SALE", "documentId": "…", "number": "VTA-2026-000041", "reference": null, "dueDate": "2026-12-02", "charge": 100000, "credit": 0, "balance": 100000 }, { "date": "2026-11-10", "kind": "RECEIPT", "documentType": "RECEIPT", "documentId": "…", "number": "REC-2026-000017", "reference": "CHQ-55102", "dueDate": null, "charge": 0, "credit": 40000, "balance": 60000 } ], "totals": { "charges": 100000, "credits": 40000 }, "closingBalance": 60000, "openDocuments": [ { "id": "…", "number": "VTA-2026-000041", "date": "2026-11-02", "dueDate": "2026-12-02", "total": 100000, "balance": 60000, "daysPastDue": 5 } ] }
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-025-01 | The invariants (BR-SAL-032) | Over a month: three credit sales, a cheque receipt, a sale's void, a transfer receipt, a rejected sale, a cash sale, the cheque's return and the return's void, the transfer's void, a fourth sale, each on its own day | The statement since before the first sale; three ranges in the middle | `200` each | Opening + charges - credits = closing; the running balance ends at it; the open documents add up to it; the closing at today equals C-005 and the aging, the drift empty; each range's opening is the aging the day before and its closing the aging at its end; the kinds in date order; the rejected and the cash sale absent; the return a charge on its receipt | api |
| TC-SAL-025-02 | Permissions, tenancy and defaults (E1, E2, A1) | Company A with a sale; company B | `sale.read` alone (an id and an unknown one); `receipt.read` alone; an unknown id; not an id; A's customer as B, JSON and CSV; B's customer without documents; no range | `403` `receipt.read` either way; `403` `sale.read`; `404`; `404`; `404`; zero balances and no movements; the range from the 1st of January to today | | api |
| TC-SAL-025-03 | The range (E3) | The clock at 2027-03-01 | `to` tomorrow; `from` after `to`; 367 days; `from` 2025-12-31; `from` 2026-02-30; `asOf`; 366 days | `400 QUERY_PARAM_INVALID` with `to`, `from`, `to`, `from`, `from`, `asOf`; `200` | | api |
| TC-SAL-025-04 | The CSV (A2) | A customer named `=SUMA(A1)` with a sale | `Accept: text/csv` | The file named by the range | The name neutralised, the sale's line, "Totales" and "Documentos abiertos"; one `report.export` with the customer; `403` without `receipt.read` | api |
| TC-SAL-025-06 | A second return inside the first one's days (BR-SAL-032) | A cheque receipt of the 20th returned the 21st, the return voided the 24th, then returned again from a bank line dated the 23rd | The statement to each day from the 20th to the 26th; from the 22nd | `200` each | Each closing equals the aging; the movements `SALE`, `RECEIPT`, one `CHEQUE_RETURN` the 21st; from the 22nd no movement | api |
| TC-SAL-025-05 | The plans at volume | 6 000 credit sales and receipts of 40 customers, 600 returns | The movements over a year; the open documents | Under 12 ms each | `sale_credit_customer_idx` and `receipt_customer_idx` | api (volume) |
| TC-SAL-025-07 | On screen (A2, A4) | A fresh credit sale to the seeded credit customer, part of it collected by transfer | "Estado de cuenta" on the customer's aging row; "Descargar CSV" | The statement of the customer | The four tiles and the closing row equal the API's answer; the sale a charge of its total, the receipt a credit with its running balance; the sale open for the rest with 0 days past due; the receipt's number opens its page; the file `estado-de-cuenta-cliente-{from}-{to}.csv` | e2e |

### UC-SAL-026: List customer advances

**Goal:** A reader sees a customer's advances with what each still holds, to apply one on a sale or follow them.

**Description:** Designed and built with slice 14f stage 3 (2026-12-11, BR-SAL-033, BR-SAL-034). The advances (sales of kind `ANTICIPO`, UC-SAL-003 A18) of the company, each with what its live applications took (those of a sale still `EMITIDA`), what its authorised credit notes returned (UC-SAL-036 A3) and its balance (the total less both). "Nueva factura" reads it for its customer when it offers "Aplicar anticipo" (UC-SAL-003 A19).

| Field | Value |
|---|---|
| Primary Actor | Reader (holder of `sale.read`) |
| Trigger | "Aplicar anticipo" on "Nueva factura" (UC-SAL-003 A19) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-033, BR-SAL-034, BR-APR-005

**Prototype:** V231's advances are receipts of a kind of their own (the 14f list, decision 1: not taken).

**Counts:** none: an offset list with `hasNext`; the open advances of one customer are few, the company's at most its advances of a range.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-advances?customerId=&open=&from=&to=&sort=&page=&size=` |
| 2 | System | Validates the query (E2) and, in one read-only transaction, reads the company's advances: by default the open ones (`open=true`: `EMITIDA` with a balance above 0), with `open=false` all of them, of the customer named, dated `from`..`to`; each with its live applications and its authorised credit notes summed (slice 15d stage 5, UC-SAL-036 A3) |
| 3 | System | Answers `200` with `items` `[{ id, number, saleDate, customer { id, code, legalName }, description, status, felStatus, total, applied, credited, balance }]` sorted by `saleDate` (default ascending), or `number`, then the id, and `hasNext` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `sale.read`: `403` |

**E2: A bad query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `customerId` that is not an id, `open` not `true` or `false`, a malformed date, or an unknown parameter: `400 QUERY_PARAM_INVALID` naming it; a sort field off `saleDate` and `number`: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: Another company's customer** (at Step 2) (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `customerId` of another company, or of none, finds nothing: `200` with no items |

#### API Endpoint

`GET /api/v1/customer-advances` (`listCustomerAdvances`): `@RequiresPermission("sale.read")`. Query `customerId`, `open` (default `true`), `from`, `to`, `sort` (`saleDate`, `number`; default `saleDate`), `page`, `size`.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "number": "VTA-2026-000041", "saleDate": "2026-12-11", "customer": { "id": "…", "code": "CLI-2026-000012", "legalName": "Seguridad Integral, S.A." }, "description": "Anticipo contrato 2027", "status": "EMITIDA", "felStatus": "CERTIFICADO", "total": 11200, "applied": 1000, "balance": 10200 } ], "hasNext": false }
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-026-01 | The list (BR-SAL-033, BR-SAL-034; E1, E2) | Three advances of two customers, one used up and one partly applied | The default; `open=false`; `customerId`; `sort=-number`; a range; `sort=total`; `open=maybe`; without `sale.read`; the partial sale voided | `200` each; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403` | The open ones by date, then number; `applied` and `balance`; the used-up one only with `open=false`; the balance back after the void | api |

### UC-SAL-046: See a contract's sales

**Goal:** A reader sees what has been billed on a service contract: each sale that names it, its period and its balance.

**Description:** Slice 21b (designed 2026-12-11, BR-BIL-012). The sales naming the contract (`sale.contract_id`), from batch billing or typed on "Nueva factura", each with the pre-invoice it came from (its period) when it did. Served by `sales` (only `sales` reads sales); the contract's reference and customer read through `partners.api.CustomerContracts`. Shown on the contract's card ("Facturado") on the customer's page.

| Field | Value |
|---|---|
| Primary Actor | Reader (`sale.read`) |
| Trigger | "Facturado" on a contract's card (UC-CLI-002) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-012, BR-APR-005

**Prototype:** V231 `btBillingPanel` L16708 reads a free-text `contrato`; none lists a contract's sales.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-contracts/{id}/sales?from=&to=` |
| 2 | System | Finds the contract of the tenant (E2); validates the range (E3); reads the page of its sales in one read-only transaction |
| 3 | System | Answers `200` with `contract` `{ id, reference, customer }`, `items` (`id`, `number`, `saleDate`, `status`, `felStatus`, `total`, `balance`, `bill` `{ id, periodStart, periodEnd }` or `null`) and `page`, and `totals` (`billed`, `balance`) of the live sales of the range |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not an id, or not a contract of the tenant: `404` |

**E3: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed date, `from` after `to`, an unknown parameter: `400` with `params.param`; an unknown sort; `size` above 200 |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `from` and `to`: every sale of the contract |

#### API Endpoint

`GET /api/v1/customer-contracts/{id}/sales`: synchronous. **Offset pagination** (`size` up to 200). Filters `from`, `to` (sale dates). Sortable: `saleDate`, `number`; default `saleDate` descending, then `number` descending and the id. Served by `(tenant_id, contract_id, sale_date)` where `contract_id` is set (a partial index).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-046-01 | A contract's sales | Two emitted pre-invoices' sales of a contract, one voided; a sale typed naming it; a sale of the customer naming no contract | See the contract's sales | `200` | Three sales by date descending; the two batch ones name their periods; the voided one `ANULADA`; `totals` of the live two; the sale with no contract absent | api |
| TC-SAL-046-02 | A sale naming a contract on "Nueva factura" (UC-SAL-003 A16) | The demo institutional customer's contract with a post at Q115.00 | "Contrato del servicio", the post's line, issue | The sale issued without asking the supervisor | The sale's page names the contract; the contract's "Facturado" lists it | e2e |
| TC-SAL-046-03 | UC-SAL-003 as revised (A16, E28) | A contract in force with a post at 11500; another customer's contract; an ended contract; a `SOCIO` customer | A line naming the post at 11500; at 12000; the other customer's contract; the ended one; a contract for the `SOCIO`; a `contractLineId` with no `contractId` | `201` with no co-signature; `422 SAL_PRICE_COSIGNATURE_REQUIRED` (E21); `422 SAL_CONTRACT_NOT_IN_FORCE` three times with `contract`; `400` `NOT_ALLOWED_VALUE` | The first's line carries the contract's project and the item's business line; nothing written for the refused | api |
| TC-SAL-046-04 | Tenancy, permission, parameters | Company B's contract | As company A; without `sale.read`; `from` after `to` | `404`; `403`; `400` | | api |

### UC-SAL-047: See the payroll instalments

**Goal:** A reader sees each associate's credit sale recovered by payroll deduction: its plan, what has been deducted and what the next pay period will deduct; human resources sees the month's total.

**Description:** Slice 20f (designed 2026-12-11, BR-PRL-034; V231's "Cuotas de nómina"). Every `CREDITO` sale of a `SOCIO` customer with an open balance or a deduction in the month: its plan (UC-SAL-048), the deductions so far, the balance less them (BR-CLI-005 as revised), the instalments left and the next instalment (the pay period's end and amount: the balance divided by the instalments left, the last taking the remainder), and whether the customer's employee code matches an `ACTIVO` labour file (`payroll.api.EmployeeFiles`): an unmatched one is listed `SIN_EXPEDIENTE` and not deducted. The summary gives, per pay period ending in the month, the number of sales and the amount due, the figure the payroll run will deduct (`StoreCreditDeductions.due`). Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Reader (`sale.read`) |
| Trigger | "Cuotas de nómina" (`payroll-instalments`) in the rail's receivables group |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-034, BR-CLI-005, BR-APR-005

**Prototype:** V231 "Cuotas de nómina" (L28406-28505; counts only, no person's data): instalments typed per sale, "Conciliar abono" by hand. Deliberate: at least five periods (R-19 a), deducted by the approved run, a receipt lowering the instalments left on its own.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/payroll-instalments?month=&state=&customerId=` |
| 2 | System | Validates the parameters (E2); reads in one read-only transaction the sales with their plans, live deductions and balances, and the labour files of their employee codes (one call) |
| 3 | System | Computes each sale's state (`DEDUCIENDO`, `SIN_EXPEDIENTE`, `SALDADA` once its balance is 0 in the month) and next instalment, and the month's summary |
| 4 | System | Answers `200` with `month`, `items` (`sale` `{ id, number, saleDate, total }`, `customer` `{ id, code, legalName, employeeCode }`, `plan` `{ instalments, firstPeriodEnd }`, `deducted`, `balance`, `instalmentsLeft`, `next` `{ periodEnd, amount }` or `null`, `state`, `version` of the sale), `summary` (`[{ periodEnd, sales, amount }]`, `unmatched` `{ sales, balance }`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `month` not `YYYY-MM` or before 2026-01; an unknown `state`; a malformed `customerId`; an unknown parameter: `400` with `params.param`; an unknown sort; `size` above 200 |

#### Alternative Flows

**A1: The default month** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `month`: the current month in Guatemala |

**A2: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The tiles "Por descontar este mes", "Ventas en cuotas", "Sin expediente"; the table (Socio with the employee code, Factura, Fecha, Total, Descontado, Saldo, Cuotas pendientes, Próxima cuota, Estado); "Cambiar plan" on a row for `customer.approve` (UC-SAL-048); "Imprimir" and "Descargar CSV" (`report.export`, as UC-SAL-025 A2) for human resources |

#### API Endpoint

`GET /api/v1/payroll-instalments`: synchronous. **Offset pagination** (`size` up to 200); the summary covers every row. Filters: `month`, `state` (repeatable), `customerId`. Sortable: `saleDate`, `balance`, `customer`; default the customer's legal name, then the sale date and the id. Volume plan: 2 000 open `SOCIO` sales, read through `sale_credit_customer_idx` and `(tenant_id, sale_id)` on `sale_payroll_deduction`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-047-01 | Plans and next instalments (BR-PRL-034) | Invented associates only: a Q1,000.00 credit sale with 5 instalments and one deducted; a sale whose customer's employee code matches no file; a sale paid off this month by a receipt | The month | `200` | The first `DEDUCIENDO`, 4 left, next 20000; the second `SIN_EXPEDIENTE` and in `unmatched`; the third `SALDADA`; the summary equals `StoreCreditDeductions.due` for the period | api |
| TC-SAL-047-02 | The default plan (UC-SAL-003 A17) | A `SOCIO` customer with credit; a `PUBLICO` cash sale | A credit sale on the 20th; the cash sale | `201` each | The first's plan 5 instalments from the first pay period ending after the 20th; the cash sale none | api |
| TC-SAL-047-03 | A deduction lowers every balance (BR-CLI-005, UC-SAL-006, UC-CLI-001 A3, UC-SAL-003 A17) | A `SOCIO` with limit Q1,000.00 owing Q900.00 | Approve a run deducting Q200.00; read the customer, the aging and C-005; issue a credit sale of Q250.00; void the run; issue it again | The balances Q700.00 everywhere; `201`; balances back to Q900.00; `422 SAL_CREDIT_LIMIT_EXCEEDED` | The drift check empty; a receipt's bound is the balance less the deduction | api |
| TC-SAL-047-04 | The statement shows deductions (UC-SAL-025) | As above | The statement over the run's approval and its void | `200` | `PAYROLL_DEDUCTION` a credit with the run's number and the period; `PAYROLL_DEDUCTION_RELEASE` a charge; the closing equals the aging | api |
| TC-SAL-047-05 | Parameters, permission, tenancy | Company B's associate sales | `month=2026-13`; `state=X`; without `sale.read`; as company A | `400`; `400`; `403`; none of B's | | api |
| TC-SAL-047-06 | On screen | The demo associate's credit sale (an invented person) | Open "Cuotas de nómina" | The row with its plan | "Próxima cuota" and the tile "Por descontar este mes" | e2e |

### UC-SAL-048: Set a sale's payroll instalment plan

**Goal:** The commercial manager lengthens an associate's instalment plan or makes it start later.

**Description:** Slice 20f (designed 2026-12-11, BR-PRL-034, BR-PRL-014). A plan has 5 to 24 instalments and never fewer than 5 (R-19 a); it is never shortened below the instalments already deducted plus one while a balance remains, and its first period moves only while nothing has been deducted, never before the first pay period ending after the sale. The next run's deduction follows it (`StoreCreditDeductions.due`). A plan never changes the sale's total, entry or DTE.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Cambiar plan" on a row of "Cuotas de nómina" or on the sale's page |

**Preconditions:** Permission `customer.approve`; the sale a `SOCIO`'s `CREDITO` sale with a plan, not `ANULADA`.

**Postconditions (Success):** The plan changed, `set_by` the person; the sale's version one higher; an `audit_event` `sale.payroll_plan` (INFO, the plan before and after).

**Rules:** BR-PRL-034, BR-PRL-014, BR-APR-005

**Prototype:** V231 "Cuotas de nómina" (L28406-28505): any number of instalments typed, no check.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the number of instalments and, while nothing is deducted, the first pay period; saves |
| 2 | Web | Sends `PUT /api/v1/sales/{id}/payroll-plan` with `{ instalments, firstPeriodEnd }` and `If-Match` the plan's version (the `version` of UC-SAL-047's item) |
| 3 | System | Validates the body (E2); locks the sale `FOR NO KEY UPDATE`; checks it has a plan and may change (E4), then compares the plan's version (E5) |
| 4 | System | Checks the plan's bounds against the deductions so far (E3); writes the plan, its version one up (the sale row itself never changes, its guard allows only status and FEL transitions) and the audit event |
| 5 | System | Answers `200` with UC-SAL-047's item for the sale and the plan's new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `customer.approve` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `instalments` `REQUIRED`, `INVALID_FORMAT` (not an integer); `firstPeriodEnd` `INVALID_FORMAT`; an unknown field `UNKNOWN_FIELD` |

**E3: A plan outside its bounds** (at Step 4) `SAL_PAYROLL_PLAN_INVALID` (BR-PRL-034, BR-PRL-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.min` and `params.max`: fewer than 5 or more than 24 instalments, fewer than those deducted plus one while a balance remains, a first period changed after a deduction, or one that is not a pay period's end after the sale date |

**E4: Not a plan's sale** (at Step 3) `SAL_STATUS_INVALID` (BR-PRL-034)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`: an `ANULADA` sale (or one whose void is pending), or a sale with no plan (not a `SOCIO`'s credit sale) |

**E5: Version or not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

**A1: A sale paid off** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale with no balance left keeps its plan as it is: any change is `SAL_PAYROLL_PLAN_INVALID` (nothing is due) |

#### API Endpoint

`PUT /api/v1/sales/{id}/payroll-plan` with `{ "instalments": 8, "firstPeriodEnd": "2026-12-31" }`: synchronous. **`If-Match` required:** the plan's version (the item's `version`; the plan carries its own, the sale's row cannot change).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_PAYROLL_PLAN_INVALID` (422), `SAL_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-048-01 | Lengthened and postponed | A plan of 5, nothing deducted | 8 instalments from the next period; then 6 | `200` each | The next instalment the balance over 8, then 6; two `sale.payroll_plan` events | api |
| TC-SAL-048-02 | Bounds (E3) | A plan of 6 with 3 deducted | 4; 25; 3; the first period moved; a date that is no period's end | `422 SAL_PAYROLL_PLAN_INVALID` each, `min` 5 and `max` 24 | Nothing changed | api |
| TC-SAL-048-03 | Status, version, permission, tenancy | A voided sale; a cash sale; a plan edited once since it was read | Each; `If-Match: "2"`; none; as `VENTAS_AUX`; company B's sale | `409` twice; `412`; `428`; `403`; `404` | | api |
| TC-SAL-048-04 | A sale with a deduction is not voided (UC-SAL-004 E18) | A credit sale deducted by an approved run | Void the sale (another person); void the run; void the sale | `409 SAL_SALE_HAS_PAYROLL_DEDUCTION`; `200`; `200` | The certifier not asked the first time; the database refuses the void request as the owner role while the deduction is live | api |
| TC-SAL-048-05 | On screen | The demo associate's sale | The commercial manager "Cambiar plan" to 8 | The row's "Cuotas pendientes" 8 | | e2e |

### UC-SAL-027: List customer notes

**Goal:** A treasurer or accountant sees the customers' regularisation notes (cargos and abonos) with their state, to follow what waits for approval and what was posted.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036). The company's notes, newest first, with the filters `status` (repeatable), `kind`, `customerId`, `from` and `to` (the note's date) and `q` (part of the NRC number). Each row carries the customer, the amount, the counter account, the round's state and, once posted, the entry; the applications are only in UC-SAL-028.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager (holder of `receipt.read`) |
| Trigger | "Notas de cargo y abono" under Cuentas por cobrar (web stage, not built in this slice) |

**Preconditions:** Permission `receipt.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-036, BR-APR-005

**Prototype:** V231's partner memos (`ledgerNewPartnerMemo` L10908) have no list of their own (the 15c list).

**Counts:** none: an offset list with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-notes?status=&kind=&customerId=&from=&to=&q=&sort=&page=&size=` |
| 2 | System | Validates the query (E2) and, in one read-only transaction, reads the notes of the filter, sorted by `noteDate` (default descending), `number` or `amount`, then by number and id, descending |
| 3 | System | Answers `200` with `items` (the note's fields of UC-SAL-028 with `applications` null and `balance` null) and `hasNext` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.read` |

**E2: A bad query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown `status` or `kind`, a `customerId` that is not a UUID, a date that is not ISO or `from` after `to`, a `q` over 40 characters, a page or size out of range: `400 QUERY_PARAM_INVALID` with `params.field`; an unknown sort field: `400 SORT_FIELD_INVALID` |

#### API Endpoint

`GET /api/v1/customer-notes`: synchronous. `@RequiresPermission("receipt.read")`. Default sort `-noteDate`, whitelist `noteDate`, `number`, `amount`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-027-01 | The list and its filters | Three notes of two customers, a cargo posted, an abono pending, a cargo rejected | No filter; `status=PENDIENTE`; `kind=ABONO`; `customerId`; `from`/`to`; `q` | `200` | Newest first, ties by number; each filter alone and together; `hasNext` false | api |
| TC-SAL-027-02 | Sort and bad query (E2) | As above | `sort=amount`, `sort=-number`, `sort=foo`, `status=X`, `from` after `to` | `200`, `200`, `400 SORT_FIELD_INVALID`, `400 QUERY_PARAM_INVALID` twice | The order follows the sort, the id breaking ties | api |
| TC-SAL-027-03 | Permission and tenancy (E1) | A note of company A | A reader without `receipt.read`; company B's reader | `403 AUTH_FORBIDDEN`; an empty list | `params.permission` `receipt.read`; no row of A in B | api |
| TC-SAL-027-04 | On screen | The demo's notes | The accountant opens the list | The rows with their state tags | | e2e (web stage) |

### UC-SAL-028: See a customer note

**Goal:** A reader sees one note whole: its customer, accounts, applications, approval round and entry.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036). An abono lists its applications (the documents it lowers, with their balances now); a cargo shows its open `balance` (its amount less what posted receipts and abonos applied) and the fee case's return and bank movement. A posted note shows its entry and, once voided, the reversal, the reason, the date and the person.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager (holder of `receipt.read`) |
| Trigger | A row of UC-SAL-027, or the link of a message |

**Preconditions:** Permission `receipt.read`.

**Postconditions (Success):** Nothing changes. `ETag` is the note's `version`.

**Rules:** BR-SAL-036, BR-SAL-037, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-notes/{id}` |
| 2 | System | Reads the note and, in the same read-only transaction, its applications, its round (who requested, who decided, a rejection's reason) and its entries |
| 3 | System | Answers `200` with the note, `applications` and `balance` filled, and the `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `receipt.read`.

**E2: Not found** [api] `RESOURCE_NOT_FOUND` (ADR-0004): an unknown id, another company's or not a UUID: `404`.

#### API Endpoint

`GET /api/v1/customer-notes/{id}`: synchronous. `@RequiresPermission("receipt.read")`.

**Sample Response** `200`, `ETag: "2"`:

```json
{ "id": "…", "number": "NRC-2026-000004", "status": "CONTABILIZADA", "kind": "ABONO", "customer": { "id": "…", "code": "CLI-2026-000012", "legalName": "…" },
  "noteDate": "2026-12-10", "dueDate": null, "amount": 50000, "branch": { "id": "…", "code": "0101", "name": "…" },
  "counterAccount": { "id": "…", "code": "612010199", "name": "…" }, "reason": "Descuento pactado con el cliente",
  "round": { "id": "…", "requestedBy": { "id": "…", "name": "…" }, "decidedBy": { "id": "…", "name": "…" } },
  "entry": { "id": "…", "number": "AJ-2026-000007", "status": "POSTED" },
  "applications": [ { "lineNo": 1, "documentType": "SALE", "documentId": "…", "number": "VTA-2026-000031", "total": 120000, "balance": 70000, "amount": 50000 } ],
  "version": 2 }
```

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-028-01 | An abono and a cargo | A posted abono of two sales; a posted cargo collected in part | `GET` each | `200` with `ETag` | The abono's applications with their balances; the cargo's `balance` and `applications` empty; the entry's number | api |
| TC-SAL-028-02 | The fee case | A fee cargo | `GET` it | `200` | `fee` with the return, its receipt number and the movement | api |
| TC-SAL-028-03 | Not found, permission, tenancy (E1, E2) | A note of company A | An unknown id; a reader without `receipt.read`; company B's reader | `404`, `403`, `404` | `params.permission` `receipt.read` | api |

### UC-SAL-029: Request a customer note

**Goal:** A treasurer or accountant asks to charge a customer something (a cargo) or to lower what it owes (an abono), with no fiscal document, so that another person approves it.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036, BR-SAL-037). The request validates the note, takes its `NRC` number and opens its approval round (subject `CUSTOMER_NOTE`, one step, ADR-0017 amendment 13); nothing posts. A **cargo** names the customer, the date, the branch, the amount, the counter account that its entry will credit and a reason. An **abono** names the same and 1 to 50 documents of the customer to lower (credit sales and posted cargos), each for an amount up to its open balance, adding up to the abono's amount. The alternative flow A1 is the returned cheque's fee. Nothing is posted, no balance moves, until UC-SAL-030.

| Field | Value |
|---|---|
| Primary Actor | Treasurer or accountant (holder of `customer_note.create`) |
| Trigger | "Nueva nota" in "Notas de cargo y abono"; "Cargar comisión al cliente" on a returned cheque's page (web stage, not built in this slice) |

**Preconditions:** Permission `customer_note.create`. For an abono, `receipt.read` is not needed; the targets are read by the system. The date's month is not closed in a way that stops the later posting (checked at approval, UC-SAL-030).

**Postconditions (Success):** A `customer_note` `PENDIENTE` with its `NRC-YYYY-NNNNNN` number (the year of its date) and its open round; its applications (an abono); audit `customer_note.request`. No entry, no balance change.

**Rules:** BR-SAL-036, BR-SAL-037, BR-NUM-002, BR-CLI-007, BR-APR-002

**Prototype:** V231's `ledgerNewPartnerMemo` (L10908): CARGO or ABONO with a contra account, no second person. Ours adds the approval, the named targets and the fee case.

**Lock order:** the targets (sales in id order, then cargos in id order, `FOR NO KEY UPDATE`; the receipts' order) → the customer shared (`Customers.share`) → the return and the bank movement `FOR SHARE` (A1) → the dimensions and the counter account shared → the `NRC` counter → the round. A receipt locks its sales, its cargos, then the customer, so the two never wait for each other in a cycle.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the kind, the customer, the date, the branch (and cost centre, business line, project if the counter account asks for them), the amount, the counter account and the reason; for an abono picks the documents and the amount of each |
| 2 | Web | Sends `POST /api/v1/customer-notes` with `Idempotency-Key` |
| 3 | System | Validates the body (E3) and runs under the idempotency key |
| 4 | System | Locks the targets, shares the customer, reads the dimensions and the counter account, and checks them (E2, E4, E5, E6, E7) |
| 5 | System | Takes the `NRC` number, inserts the note and its applications `PENDIENTE`, submits its round and sets `current_round_id`, writes the audit `customer_note.request` |
| 6 | System | Answers `201` with the note (UC-SAL-028's shape) and `ETag: "1"` |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `customer_note.create`.

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND`: a customer, branch, dimension, counter account, document, return or bank movement that does not exist or is another company's: `404`.

**E3: Bad body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing required field (`REQUIRED`), `kind` not `CARGO`/`ABONO`, a date in the future or not ISO (`INVALID`, `OUT_OF_RANGE`), an amount below 1 or above 10^12 (`OUT_OF_RANGE`), a reason that is blank or over 500 characters (`REQUIRED`, `TOO_LONG`), a cargo with applications (`NOT_ALLOWED_VALUE`), an abono with none (`REQUIRED`) or with more than 50 (`OUT_OF_RANGE`), an application naming both or neither of `saleId` and `customerNoteId` or a document twice (`NOT_UNIQUE`), applications that do not add up to the amount (`OUT_OF_RANGE` on `amount`), any other field (`UNKNOWN_FIELD`). In the fee case a `customerId`, `amount` or `counterAccountId` is `UNKNOWN_FIELD`. Answers `400` with every field error |

**E4: The consumer final** (at Step 4) `SAL_CUSTOMER_NOTE_FINAL_CONSUMER` (BR-CLI-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is the consumer final: a cargo to an unnamed buyer could never be collected. Answers `422` |

**E5: The customer or a document is not usable** (at Step 4) `CLI_CUSTOMER_STATUS_INVALID`, `SAL_CUSTOMER_NOTE_STATUS_INVALID`, `SAL_SALE_NOT_COLLECTABLE` (BR-SAL-036, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is not `ACTIVO` (`CLI_CUSTOMER_STATUS_INVALID`, `409`); a target that is not the customer's, a sale not on credit or a document that is not a cargo is `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `applications[n].saleId` or `.customerNoteId`, one dated after the note `OUT_OF_RANGE`; a target sale not `EMITIDA` and `CERTIFICADO` is `409 SAL_SALE_NOT_COLLECTABLE` (`params.line`, `sale`, `status`, `felStatus`); a target cargo not `CONTABILIZADA` is `409 SAL_CUSTOMER_NOTE_STATUS_INVALID` (`params.line`, `note`, `status`) |

**E6: Above a balance** (at Step 4) `SAL_CUSTOMER_NOTE_ABOVE_BALANCE` (BR-SAL-036)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An application is above its target's open balance, read under the lock (its total less the posted receipts' and abonos' applications). Answers `422` with `params.line` (1-based), `params.document`, `params.balance` and `params.amount` |

**E7: The counter account is not allowed** (at Step 4) `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` (BR-SAL-036)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not a posting account (`NOT_POSTING`), inactive (`INACTIVE`), named by a system role (`SYSTEM_ROLE`), a bank account's ledger account (`BANK`), in the receivables' group (`SUBLEDGER`), controlled by an item or a node (`ITEM`) or missing a dimension it requires (`REQUIRED_DIMENSION` with `params.dimension`). Answers `422` |

**E8: The fee's bank movement is not usable** (at Step 4, A1) `SAL_FEE_MOVEMENT_INVALID` (BR-SAL-037)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The movement is of another bank account than the return's (`OTHER_BANK`), not a bank debit note (`NOT_DEBIT`), voided (`VOIDED`) or already taken by a live cargo (`TAKEN`, also when two requests race and the unique index refuses the second). Answers `422` with `params.reason` |

**E9: The return is not live** (at Step 4, A1) `VALIDATION_FAILED`: the receipt's return is voided: `400` with `REFERENCE_NOT_ALLOWED` on `receiptReturnId`; an unknown return or movement is `REFERENCE_NOT_FOUND` on its field.

**E10: Idempotency** [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_KEY_REQUIRED` (API_CONVENTIONS).

**E11: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`: `503` with `Retry-After: 1`; nothing changes.

#### Alternative Flows

**A1: A returned cheque's fee** (at Step 1) (BR-SAL-037)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a returned cheque's page chooses "Cargar comisión al cliente" and picks the bank's debit movement of that account |
| 2 | Web | Sends `receiptReturnId`, `bankMovementId`, the date, the branch and the reason, with no customer, amount or counter account |
| 3 | System | Takes the customer from the receipt, the amount from the movement and the counter account from the movement's counterpart account; the note is a `CARGO`; the return is shared, then the movement; the rest as the main flow |

#### API Endpoint

`POST /api/v1/customer-notes`: synchronous. `@RequiresPermission("customer_note.create")`. `Idempotency-Key` required.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** (an abono)

```json
{ "kind": "ABONO", "customerId": "…", "noteDate": "2026-12-10", "branchId": "…", "amount": 50000, "counterAccountId": "…",
  "reason": "Descuento pactado con el cliente", "applications": [ { "saleId": "…", "amount": 50000 } ] }
```

**Sample Request** (the fee case): `{ "receiptReturnId": "…", "bankMovementId": "…", "noteDate": "2026-12-10", "branchId": "…", "reason": "Comisión del banco por el cheque devuelto" }`

**Sample Response** `201`, `ETag: "1"`, `Location`: the note `PENDIENTE` (UC-SAL-028).

**Error codes:** `SAL_CUSTOMER_NOTE_FINAL_CONSUMER` (422), `SAL_CUSTOMER_NOTE_ABOVE_BALANCE` (422), `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` (422), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `SAL_FEE_MOVEMENT_INVALID` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `CLI_CUSTOMER_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `IDEMPOTENCY_KEY_REUSED` (422), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-029-01 | A cargo and an abono requested | A customer with a credit sale of 100 000 | A cargo of 30 000; an abono of 50 000 to the sale | `201` each, `ETag: "1"` | `PENDIENTE`, numbers `NRC-` of the year; an open round; no entry; the customer's balance and the sale's balance unchanged; audit `customer_note.request` | api |
| TC-SAL-029-02 | Body (E3) | None | No reason; 501 characters; a future date; amount 0; a cargo with applications; an abono with none; sums that differ; a document twice; both `saleId` and `customerNoteId`; an extra field | `400` each | The field and code of each | api |
| TC-SAL-029-03 | The consumer final, status (E4, E5) | The consumer final; a stopped customer; a sale of another customer | A cargo to each; an abono to the other's sale | `422 SAL_CUSTOMER_NOTE_FINAL_CONSUMER`; `409 CLI_CUSTOMER_STATUS_INVALID`; `400 VALIDATION_FAILED` (`REFERENCE_NOT_ALLOWED`) | Nothing created, no number taken | api |
| TC-SAL-029-04 | Above a balance (E6) | A sale of 100 000 with a posted receipt of 40 000; a posted cargo of 20 000 | An abono of 70 000 to the sale; of 30 000 to the cargo | `422 SAL_CUSTOMER_NOTE_ABOVE_BALANCE` twice | `line`, `balance`, `amount` | api |
| TC-SAL-029-05 | The counter account (E7) | A bank account's ledger account; a role's account; an inactive one; a receivables-group one; an item's; one requiring a business line | A cargo naming each | `422 SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` with the six `reason`s and `dimension` | Nothing created | api |
| TC-SAL-029-06 | The fee case (A1, E8, E9) | A returned cheque and a bank debit note of its bank account; a note of another bank account; a voided one; a credit; a cargo already taking the first | The request from the return and each movement | `201`; `422` with `OTHER_BANK`, `VOIDED`, `NOT_DEBIT`, `TAKEN`; a voided return `409` | The cargo's customer, amount and counter account are the receipt's and the movement's; a second request at once: one `201`, one `TAKEN` | api |
| TC-SAL-029-07 | Permission, tenancy, idempotency (E1, E10) | None | A reader without `customer_note.create`; company B's customer; the same key twice; the same key with another body | `403`; `404`; the same `201` answer; `422 IDEMPOTENCY_KEY_REUSED` | One note | api |
| TC-SAL-029-08 | On screen | The demo's customer | "Nueva nota", a cargo | The note pending in the list | | e2e (web stage) |

### UC-SAL-030: Approve a customer note

**Goal:** A finance manager or accountant, another person than the requester, approves a note so that it posts and moves the customer's balance.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036, ADR-0017 amendment 13). The approval takes the round's one step (`Approvals.approve`, which refuses the requester, BR-APR-002) and, in the same transaction, posts the note's entry through `Postings.post` (type `AJ`, origin `SALES`, document `CUSTOMER_NOTE`, purpose `MAIN`, dated as every document, BR-JRN-018, the document date kept as the note's). A cargo: line 1 debit the customer's receivables account (its own, else the role `RECEIVABLES`'s), line 2 credit the counter account, both with the note's branch and dimensions. An abono: line 1 debit the counter account, then one credit per application copying its target's own receivable line (account, branch and dimensions as issued; BR-JRN-016 as widened). The customer's stored balance moves by the amount, up for a cargo, down for an abono, in the same transaction.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or accountant (holder of `customer_note.approve`, not the requester) |
| Trigger | "Aprobar" on a pending note |

**Preconditions:** Permission `customer_note.approve`. The note is `PENDIENTE` at the version of `If-Match`. The caller did not request it. The note's period is open (a closed month posts today, BR-JRN-018).

**Postconditions (Success):** The note `CONTABILIZADA`, its round `APPROVED`, `entry_id` set, `version` one higher; its entry `POSTED`; the customer's balance moved; an abono's targets with a lower open balance; audit `customer_note.approve` (CRITICAL).

**Rules:** BR-SAL-036, BR-SAL-037, BR-APR-002, BR-JRN-016, BR-JRN-018, BR-CLI-005

**Prototype:** V231's `ledgerApproveMemo` (L10910) approves with no check of who requested.

**Lock order:** the note `FOR NO KEY UPDATE` → its target sales in id order → its target cargos in id order → the customer (`Customers.lock`) → the round's step → the system account and the customer's account shared → `Postings.post` (the period, the AJ counter) → `customer_balance`. The note is first so that approving and a receipt's record never wait for each other in a cycle (the receipt locks sales, cargos, the customer).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a pending note and chooses "Aprobar" |
| 2 | Web | Sends `POST /api/v1/customer-notes/{id}/approve` with `If-Match: "<version>"` |
| 3 | System | Locks the note and checks its status (E4) and version (E5), then the targets and the customer |
| 4 | System | Re-reads each target's open balance (E6), approves the round (E3 the requester), posts the entry (E7, E8) and sets the note `CONTABILIZADA` with its entry; moves the customer's balance; writes the audit |
| 5 | System | Answers `200` with the note and the new `ETag` |

#### Error Flows

Every refusal changes nothing.

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `customer_note.approve`.

**E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404`.

**E3: The requester approves** `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): `422`, the administrator included. The database refuses it too (`customer_note_guard`).

**E4: Not pending** `SAL_CUSTOMER_NOTE_STATUS_INVALID` (BR-SAL-036): `409` with `params.status`.

**E5: Stale or missing version** `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`: `412` with `params.current`, `428`.

**E6: A target changed since the request** `SAL_CUSTOMER_NOTE_ABOVE_BALANCE`, `SAL_SALE_NOT_COLLECTABLE`, `SAL_CUSTOMER_NOTE_STATUS_INVALID`: another receipt or abono collected a target, or a sale was voided: `422` or `409` as UC-SAL-029 E5 and E6, with the line. The note stays pending and may be rejected or withdrawn.

**E7: Period** `JRN_PERIOD_CLOSED`, `JRN_NO_PERIOD` (BR-JRN-004): the month of today is closed or missing. Answers `409`.

**E8: A system role or the counter account unusable** `JRN_ACCOUNT_INVALID`, `SAL_ACCOUNT_ROLE_MISSING` and the like (BR-JRN-013, BR-COA-007), and `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` when the counter account was deactivated or named by a role since the request (a cargo's credit is not copied from another entry, so it is checked again). Answers `422`.

**E9: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE`: `503` with `Retry-After: 1`.

**E10: The fee's return or movement changed since the request** `SAL_FEE_MOVEMENT_INVALID` (BR-SAL-037): a fee note's returned cheque and bank movement are locked `FOR SHARE` (after the note and before the customer) and read again: the return is no longer registered (`params.reason` `RETURN_VOIDED`), the movement is no longer registered (`VOIDED`) or its amount or counter account is not the note's (`CHANGED`). `422`; the note stays `PENDIENTE`; no entry. Both voids refuse while the note is live (UC-SAL-012 E13, UC-TRE-008 E10), so this is the second line.

#### API Endpoint

`POST /api/v1/customer-notes/{id}/approve`: synchronous. `@RequiresPermission("customer_note.approve")`. **`If-Match` required** (the note's version). `Idempotency-Key` not used: the version guards it.

**Sample Response** `200`, `ETag: "2"`: the note `CONTABILIZADA` with its `entry`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `SAL_CUSTOMER_NOTE_ABOVE_BALANCE` (422), `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` (422), `SAL_FEE_MOVEMENT_INVALID` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-030-01 | A cargo posts | A pending cargo of 30 000 | Another person approves | `200`, `ETag: "2"` | `CONTABILIZADA`; the `AJ` entry: Dr the customer's receivables account, Cr the counter account, 30 000, the branch on both lines; the customer's balance up by 30 000 and equal to the sum of its open documents (`customer_balance_drift` empty); the cargo is an open document of 30 000 | api |
| TC-SAL-030-02 | The requester cannot approve (E3) | A pending note; an administrator who requested it | The administrator approves; another person | `422 APR_SEGREGATION_OF_DUTIES`; `200` | The note unchanged after the first | api |
| TC-SAL-030-03 | An abono posts and lowers its targets | A credit sale of 100 000 and a posted cargo of 20 000, both open | An abono of 50 000 (30 000 to the sale, 20 000 to the cargo) approved | `200` | Entry: Dr the counter account 50 000, Cr 30 000 and Cr 20 000 on each target's receivable account with its branch; the sale's balance 70 000, the cargo's 0; the customer's balance down by 50 000; the aging shows the new balances | api |
| TC-SAL-030-04 | A target changed since (E6) | A pending abono of 60 000 on a sale of 100 000; then a receipt of 70 000 posted on the sale | Approve | `422 SAL_CUSTOMER_NOTE_ABOVE_BALANCE` | The note still `PENDIENTE`; no entry | api |
| TC-SAL-030-05 | State and version (E4, E5) | A posted note; a rejected one; a pending one at version 1 | Approve each; `If-Match: "0"`; none | `409` twice; `412` with `current`; `428` | Unchanged | api |
| TC-SAL-030-06 | The counter account turned unusable (E8), the month closed (E7) | A pending cargo whose counter account is deactivated, then named by a role; a note dated in a month closed since | Approve | `422 SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED`; the entry dated today (BR-JRN-018) | No number taken on the first | api |
| TC-SAL-030-07 | Two at once | A pending cargo | Two approvals at once, by two people | One `200`, one `409` or `412` | One entry | api |
| TC-SAL-030-08 | A receipt at once (the lock order) | A posted cargo; a pending abono on it | The abono's approval and a receipt of the cargo at once, many times | Both end; the balances agree | No deadlock, no balance below zero | api |
| TC-SAL-030-09 | The database keeps the note and its decision (owner role) | A pending note, a posted one, an abono with an application | As the owner role: a column other than the decision's changed; the version not raised by one; `CONTABILIZADA` without its round approved by the updater; `RETIRADA` without its round withdrawn by the requester; a status outside the transitions; a void by the requester; an application deleted or changed | Each refused | The texts of `customer_note_guard` ("only the status and the decision's columns change", "version goes up by one", "CONTABILIZADA only with its round approved by the updater", "RETIRADA only with its round withdrawn by its requester", "is not a change of BR-SAL-036", "voided by a person who neither requested nor approved it", "an application is written once with its note") | api |
| TC-SAL-030-10 | Permission, tenancy (E1, E2) | A note of company A | A holder without the code; company B | `403`; `404` | | api |
| TC-SAL-030-11 | A sale with a posted abono is not voided | A posted abono on a credit sale | The sale's void; as the owner role, its cancellation asked | `409 SAL_HAS_COLLECTIONS`; refused at commit | `sale_note_applications_tg` over `sale_receipts_hold`: "has a posted receipt or abono" | api |
| TC-SAL-030-12 | The ledger's line guard keeps its debit side | A pending note; a posted cargo | As the owner role: its entry copied onto the pending note with the receivables account inactive; the same over a counter account deactivated since | Refused at commit | "a manual entry uses active posting accounts"; "a cargo credits an active posting account no system role names and no bank account uses" | api |
| TC-SAL-030-13 | The stored balance and a collected cargo | A posted cargo with a receipt of 5 000 | As the owner role: the customer's stored balance moved by one; the cargo annulled | The drift shows; the annulment refused | `customer_balance_drift`; "a receipt or an abono applied" | api |
| TC-SAL-030-14 | The note's entry agrees with it | Two posted cargos; a pending note | As the owner role: another receivables account; the other cargo's entry; an entry naming a pending note | Refused at commit | "its entry debits and credits as a cargo or an abono does"; "its entry must be its own, of its date and amount"; "an entry of a customer note is that note's entry" | api |
| TC-SAL-030-16 | The fee's return or movement changed since the request (E10) | A pending fee note; as the owner role with the triggers off (`session_replication_role = replica`), the movement voided; the return voided; the movement's amount changed | Approve each time | `422 SAL_FEE_MOVEMENT_INVALID` with `reason` `VOIDED`, `RETURN_VOIDED`, `CHANGED` | The note `PENDIENTE`; no entry | api |
| TC-SAL-030-15 | The new note's round, counter account and fee | A returned cheque and its fee movement | As the owner role: a note written whole, then with its status posted, a role's account, a bank account, a fee not the movement's | The first accepted; the rest refused | "a new note is PENDIENTE at version 1"; "the counter account is an active posting account no system role names and no bank account uses"; "a fee cargo is for exactly the live debit movement" | api |

### UC-SAL-031: Reject a customer note

**Goal:** An approver turns down a pending note with a reason; the requester asks again with a new note if it applies.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036). The note becomes `RECHAZADA`, its round `REJECTED` with the reason; it keeps its number; nothing posts.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or accountant (holder of `customer_note.approve`, not the requester) |
| Trigger | "Rechazar" on a pending note |

**Preconditions:** Permission `customer_note.approve`; the note `PENDIENTE`; the caller did not request it.

**Postconditions (Success):** The note `RECHAZADA`, its round `REJECTED` with the reason, `version` one higher; audit `customer_note.reject` (WARNING).

**Rules:** BR-SAL-036, BR-APR-002

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/customer-notes/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 2 | System | Validates the reason (E3), locks the note, checks its status (E4) and version (E5), rejects the round (E6), sets the note `RECHAZADA`, writes the audit |
| 3 | System | Answers `200` with the note and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: `403` with `params.permission` = `customer_note.approve`. **E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404`.

**E3: No reason** [api] `VALIDATION_FAILED`: missing, blank, over 500: `REQUIRED`, `TOO_LONG`; another field `UNKNOWN_FIELD`: `400`.

**E4: Not pending** `SAL_CUSTOMER_NOTE_STATUS_INVALID`: `409` with `params.status`. **E5: Version** `VERSION_CONFLICT` (`412`), [api] `VERSION_REQUIRED` (`428`).

**E6: The requester rejects** `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): `422`; the requester withdraws instead (UC-SAL-032).

#### API Endpoint

`POST /api/v1/customer-notes/{id}/reject`: synchronous. `@RequiresPermission("customer_note.approve")`. **`If-Match` required.**

**Sample Request** `{ "reason": "El cliente no aceptó el cargo" }`

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-031-01 | Rejected with a reason | A pending note | Another person rejects | `200`, `ETag: "2"` | `RECHAZADA`; the round `REJECTED` with the reason; no entry; no balance moved; the number kept; audit `customer_note.reject` | api |
| TC-SAL-031-02 | The requester, state, version (E4..E6) | A pending note; a posted one | The requester rejects; reject a posted note; `If-Match: "0"`; none | `422`; `409`; `412`; `428` | Unchanged | api |
| TC-SAL-031-03 | The reason (E3) | A pending note | None; blank; 501 characters; an extra field | `400` each | The field and code | api |
| TC-SAL-031-04 | Permission, tenancy | A note of company A | A holder without the code; company B | `403`; `404` | | api |

### UC-SAL-032: Withdraw a customer note

**Goal:** The requester takes back their own pending note.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036, ADR-0017 amendment 13). The round is `WITHDRAWN` (`Approvals.withdraw`, amendment 5), the note `RETIRADA`; only its requester may. The note keeps its number.

| Field | Value |
|---|---|
| Primary Actor | Treasurer or accountant (holder of `customer_note.create`, the requester) |
| Trigger | "Retirar" on one's own pending note |

**Preconditions:** Permission `customer_note.create`; the note `PENDIENTE`; the caller requested it.

**Postconditions (Success):** The note `RETIRADA`, its round `WITHDRAWN`, `version` one higher; audit `customer_note.withdraw`.

**Rules:** BR-SAL-036

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/customer-notes/{id}/withdraw` with `If-Match` |
| 2 | System | Locks the note, checks its status (E4) and version (E5) and that the caller requested it (E3), withdraws the round, sets the note `RETIRADA`, writes the audit |
| 3 | System | Answers `200` with the note and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: `403` with `params.permission` = `customer_note.create`. **E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404`.

**E3: Not the requester** `AUTH_FORBIDDEN` with `params.reason` `NOT_REQUESTER`: `403`, the administrator included.

**E4: Not pending** `SAL_CUSTOMER_NOTE_STATUS_INVALID`: `409` with `params.status`. **E5: Version** `VERSION_CONFLICT` (`412`), [api] `VERSION_REQUIRED` (`428`).

#### API Endpoint

`POST /api/v1/customer-notes/{id}/withdraw`: synchronous. `@RequiresPermission("customer_note.create")`. **`If-Match` required.**

**Error codes:** `AUTH_FORBIDDEN` (403), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-032-01 | The requester withdraws | A pending note | Its requester withdraws | `200`, `ETag: "2"` | `RETIRADA`; the round `WITHDRAWN`; no entry; audit `customer_note.withdraw` | api |
| TC-SAL-032-02 | Not the requester, state, version (E3..E5) | A pending note; a posted one | Another holder; withdraw the posted note; `If-Match: "0"`; none | `403` with `reason` `NOT_REQUESTER`; `409`; `412`; `428` | Unchanged | api |
| TC-SAL-032-03 | Permission, tenancy | A note of company A | A holder without the code; company B | `403`; `404` | | api |
| TC-SAL-032-04 | The database (owner role) | None | A note `RETIRADA` whose round is `OPEN`; a round `WITHDRAWN` of another subject type | Refused at commit | `customer_note_guard`; `approval_round_withdrawn_ck` lists the subject | api |

### UC-SAL-033: Void a customer note

**Goal:** A finance manager undoes a posted note: the customer's balance and the targets' balances go back to what they were.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036, BR-APR-007). A holder of `customer_note.approve` who is neither the note's requester nor its approver voids it with a reason: its entry is reversed through `Postings.voidFor` (on its date while that month is open, else today, BR-JRN-019), the note becomes `ANULADA`, the customer's stored balance goes back and the abono's targets are open again by their applications. A cargo that a posted receipt or abono applies to is not voided: those are voided first.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (holder of `customer_note.approve`, not the requester nor the approver) |
| Trigger | "Anular" on a posted note |

**Preconditions:** Permission `customer_note.approve`; the note `CONTABILIZADA` at the version of `If-Match`; the caller neither requested nor approved it.

**Postconditions (Success):** The note `ANULADA` with `void_reason`, `voided_at`, `voided_by`; its entry `VOIDED` with a reversal `RV`; the customer's balance restored; audit `customer_note.void` (CRITICAL).

**Rules:** BR-SAL-036, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-JRN-019, BR-CLI-005

**Prototype:** none.

**Lock order:** the note `FOR NO KEY UPDATE` → its target sales → its target cargos (id order) → the customer (`Customers.lock`) → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/customer-notes/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 2 | System | Validates the reason (E3); locks the note, checks its status (E4) and version (E5), that the caller is neither requester nor approver (E6) |
| 3 | System | Locks the targets and the customer; for a cargo, refuses while a posted receipt or abono applies to it (E7); for an abono, checks each target is still a document the abono can lower back (a target voided since stays voided) |
| 4 | System | Reverses the entry (E8, E9), sets the note `ANULADA`, moves the customer's balance back, writes the audit |
| 5 | System | Answers `200` with the note, its reversal and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: `403` with `params.permission` = `customer_note.approve`. **E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404`.

**E3: No reason** [api] `VALIDATION_FAILED` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`): `400`.

**E4: Not posted** `SAL_CUSTOMER_NOTE_STATUS_INVALID`: `409` with `params.status`. **E5: Version** `VERSION_CONFLICT` (`412`), [api] `VERSION_REQUIRED` (`428`).

**E6: The requester or the approver voids** `JRN_VOID_BY_AUTHOR` (BR-APR-007): `422` with `params.document` `CUSTOMER_NOTE`, the administrator included. The database refuses it too.

**E7: A cargo already collected or lowered** `SAL_CUSTOMER_NOTE_APPLIED` (BR-SAL-036): a posted receipt or abono applies to the cargo. Answers `409` with `params.collected` and `params.amount`; void those first.

**E8: Period closed** `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-019): only when the current month is closed too. Answers `409`.

**E10: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE`: `503` with `Retry-After: 1`.

#### API Endpoint

`POST /api/v1/customer-notes/{id}/void`: synchronous. `@RequiresPermission("customer_note.approve")`. **`If-Match` required.**

**Sample Request** `{ "reason": "Se aplicó al cliente equivocado" }`

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `SAL_CUSTOMER_NOTE_STATUS_INVALID` (409), `SAL_CUSTOMER_NOTE_APPLIED` (409), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-033-01 | A cargo's void | A posted cargo of 30 000, uncollected | A third person voids it | `200`, `ETag: "3"` | `ANULADA`; the entry `VOIDED` with an `RV` mirroring it; the customer's balance back; drift empty | api |
| TC-SAL-033-02 | An abono's void | A posted abono of 50 000 on a sale | A third person voids it | `200` | The sale's balance back up by 50 000; the customer's balance up | api |
| TC-SAL-033-03 | The requester or approver (E6) | A posted note | The requester (an administrator); the approver; a third holder | `422 JRN_VOID_BY_AUTHOR` twice; `200` | `params.document` `CUSTOMER_NOTE` | api |
| TC-SAL-033-04 | A collected cargo (E7) | A posted cargo with a posted receipt of 10 000 on it; another with a posted abono | Void each; void the receipt; void again | `409 SAL_CUSTOMER_NOTE_APPLIED` twice; `200`; `200` | `collected` 10 000; the second void passes | api |
| TC-SAL-033-05 | A closed month (E8) | A note dated in a month closed since | Void | `200` | The reversal dated today (BR-JRN-019) | api |
| TC-SAL-033-07 | State, version, body (E3..E5) | A pending note; a voided one | Void each; no reason; 501 characters; `If-Match: "0"`; none | `409` twice; `400`; `412`; `428` | Unchanged | api |
| TC-SAL-033-08 | Permission, tenancy | A note of company A | A holder without the code; company B | `403`; `404` | | api |
| TC-SAL-033-09 | The database refuses (owner role) | None | A note `ANULADA` with its entry live; a voided cargo with a live application | Refused at commit | `customer_note_check`, `customer_note_holds` | api |

## Implementation Status

Designed 2026-11-24 (roadmap increment 7b-1; the list and choices approved by the user that day; ADR-0018 accepted the same day). **Backend implemented 2026-11-25** (committed 6b33311), with the user's decisions of that day: the grants of `VENTAS_AUX` (`product.read`, `stock.read`), cash sales to the cash account only without `bank.read` (E17, TC-SAL-003-28), ADR-0018 amendment 1, BR-INV-012 widened (a voided sale no longer blocks a purchase's void, TC-PAY-004-12), the book's path `/api/v1/reports/sales-book`. Built:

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

**Web implemented 2026-11-25** (committed 67dfd92):

- The area `sales` (`web/projects/areas/sales/`, menu group "Ventas", entry "Facturas de venta" with `sale.read`): the list `/ventas` (UC-SAL-001; the FEL state chips, the record, the condition, the customer, the branch, the dates and the search, all in the URL), the sale's page `/ventas/{id}` (UC-SAL-002, with "Anular venta", UC-SAL-004: a confirmation with the reason, `If-Match` and one `Idempotency-Key` per confirmation; the notice follows the answer's FEL state) and the issue page `/ventas/nueva` (UC-SAL-003, `?cliente=` from a customer's "Facturar"; the notice follows the answer's FEL state: certified, pending or rejected). The money rules the page shows before sending (the line amount, the discount's sharing, the IVA split, the tier price, the body and the sale entry's preview) are in `sale-rules.ts`, with its spec on the use case's figures.
- The sales book (UC-SAL-005) in the area `reporting` (`web/projects/areas/reporting/src/sales-book/`), `/reportes/libro-de-ventas`, menu entry "Libro de ventas" under "Reportes" with `report.read`, with the other books' CSV and print.
- The customer screens (area `partners`): UC-CLI-001 A3 and UC-CLI-002 A3 (below and `UseCase-CLI.md`).
- The FEL states have their rows in the design system's tone table; the icons `sell` and `library_books` were added to the subset.
- e2e: `web/e2e/sales.invoices.spec.ts` (TC-SAL-001-01, TC-SAL-002-01, TC-SAL-003-01, TC-SAL-003-02, TC-SAL-003-29 since the fix round, TC-SAL-004-01), `web/e2e/partners.customers.spec.ts` (TC-SAL-003-23) and `web/e2e/reporting.sales-book.spec.ts` (TC-SAL-005-01). The e2e stack's simulated certifier certifies by default and has no HTTP control, so the pending, rejected and void-pending states are covered by the api tests only (TC-SAL-003-16, -17, -19, TC-SAL-004-04..06); the screens show them, checked by hand with intercepted answers.

Departures of the web, for the user:

- **The sales book's route and menu:** `/reportes/libro-de-ventas` under "Reportes", with the other books and served by `reporting`, instead of the design's `/ventas/libro-de-ventas` under "Ventas". Closed 2026-11-25: it stays with the books, the prototype's own place (Libro de Ventas under Reportería with Libro Diario, Mayor General and Libro de Compras, `MENU22` L6378; parity P9); the Module Overview and UC-SAL-005's trigger say so.
- **Dimensions the accounts require:** the demo's sales and cost-of-sales accounts require a cost centre and a business line (BR-JRN-013), and the server fills none in (BR-DIM-002). For who may read the chart (`account.read`), the page marks those pickers "Obligatorio" and refuses to send without them. Closed 2026-11-25 by the user ("Customer, then account defaults"): the page proposes each dimension from the customer's default, else from the sales account's (UC-SAL-003 step 1, `proposedDimensions` in `sale-rules.ts`); the demo's `411010101` and `511010101` carry defaults since `db/seeds/060_demo_dimensions.sql`. Without `account.read` nothing is proposed from the account.
- **The preview** shows the sale entry only; the cost entry's value is the average cost the stock exit takes at posting, so a note says it is posted too. Its descriptions are those the posted lines carry (a product's name on a sales line, none on the debit and the IVA), since 2026-11-25 (parity P4).
- **The sale date** is limited on the page to 2026-01-01 to today; the certifier's tolerance (a Draft parameter, BR-SAL-008) is the server's, and its `OUT_OF_RANGE` is shown under the date with the date it names.
- **The list** adds a "Registro" filter (issued or annulled) beside the FEL chips; the DTE and the due date show from 1600 px, the DTE under the receiver below that.

**Fix round 2026-11-25** (security review and parity check of 7b-1, `parity-7b1.md`; committed b74be80, "7b-1 close"):

- **The worker claims one row at a time** (`SaleFelOutbox.claimNext`, up to 50 a run, oldest first, a row at most once a run), each right before its attempt, and every certifier call (`find`, `certify`, `cancel`, on the request's path too) is fenced: it is made only while the attempt's claim still holds the row with at least 15 s left (`SaleFelOutbox.holds`, `CALL`); a claim lost or run out calls nothing and writes nothing. One company's failure no longer stops the others' run or purge. Tests in `SaleFelApiTest` (a claim taken by another, a claim run out, two rows each slower than a claim).
- **A certifier value outside the stored formats** (series and number `^[A-Za-z0-9-]{1,40}$`, codes `^[A-Za-z0-9._-]{1,40}$`) is not recorded: an ops alert names the sale and the field, and the row is left open as `CERTIFIER_ERROR`, so the sale stays pending; mapping the certifier's values is the adapter's duty (`FelCertifier`). Test in `SaleFelApiTest`.
- **The bank account of a cash sale** only for `bank.read` (UC-SAL-001, UC-SAL-002, TC-SAL-002-05; the user's decision 2026-11-25); the sale's page shows "Banco" without it.
- **The web:** the journal entry's page links a sale's entries to the sale for `sale.read` and names the cost entry "Costo de venta" (UC-JRN-003 step 4); the audit log names the `sale.*` and `customer.*` events, the sale ("Factura de venta VTA-…") and the customer ("Cliente CLI-…"); the issue page proposes the account's dimensions (above) and warns of an ended exemption (parity P5); the void's confirmation says the goods come back whenever the sale has a `PRODUCTO` line, with or without a cost entry (parity P6).

| UC | Status |
|---|---|
| UC-SAL-001 | Implemented (backend and web, 2026-11-25, 7b-1); `cashSession`, `receivedIn` `CARD`, `cashTendered`, `change`: 7d implemented (backend and web, 2026-11-26) |
| UC-SAL-002 | Implemented (backend and web, 2026-11-25, 7b-1); `cashSession`, `receivedIn` `CARD`, `cashTendered`, `change` (TC-POS-002-07): 7d implemented (backend and web, 2026-11-26); 10a-2 (backend and web 2026-11-27): the sale's receipts list "Devuelto" and the balance comes back, tested under UC-SAL-011 |; 12d (web 2026-12-07, stage 4): each line's "Autorizado por {supervisor} el {fecha}: {motivo}" under its list price, the discount's kind ("Descuento de asociado (5 %)") and its authorisation; slice 15b stage 6 (2026-12-11): "Imprimir ticket", A3 (web only, D9; TC-SAL-002-07 written, its e2e not run by the track)
| UC-SAL-003 | Implemented (backend and web, 2026-11-25, 7b-1); the user's default branch not ported (7d: the branch of the user's open cash session is proposed, BR-SAL-016); the session (E18), the card form (A11) and `cashTendered` 7d implemented (backend and web, 2026-11-26), with the counter "Punto de venta" (A11, `UseCase-POS.md`); revision 12b built 2026-12-03 (each line on its item's accounts and business line, one cost pair per line, the check `sale_line_inventory_tg`, the page's preview and required dimensions per line; TC-SAL-003-31, TC-SAL-003-32; the counter keeps its role-based pre-check and maps the ledger's refusal to the field); revision 12a-2 (a product not for purchase or for sale, BR-INV-017) backend implemented 2026-12-03, stage 2, the pickers filtered |; revision 12d backend implemented 2026-12-07 (stage 3) and web 2026-12-07 (stage 4): the list price at the branch (UC-INV-023), "requiere autorización del supervisor" under a price off it, the modal "Autorización del supervisor" (UC-AUTH-015) for each such line and a manual discount before the confirmation, a proof kept for its values for 4.5 of its 5 minutes, E21..E23 answered by taking the server's list price; the associate discount in place of "Descuento" for a sale counted in a session; the counter's "Cambiar precio" (the modal asks the price too) and "Ahorro asociado" (TC-SAL-003-40, TC-SAL-003-41, e2e, not run); revision 15a (`quoteId`, E24, E25, A13; BR-SAL-031) backend implemented 2026-12-07 (slice 15a stage 1), the page's prefill from `?cotizacion=` with stage 3 (the quote's customer when active, its branch, discount, notes and lines at their quoted prices while the sale's date is within the validity; a prospect's quote names the prospect with "Solicitar cliente", which opens UC-CLI-003 with its name and NIT; the sale's page links its quote); with slice 12d at 15a's rebase (2026-12-07): a converted line whose quoted price differs from its list price at the branch, and the quote's discount, ask the supervisor as any sale (A13 steps 4 and 5; TC-SAL-003-48..51; e2e TC-SAL-003-52 written, not run), and "Nueva cotización" proposes the list price at the quote's branch; T-PRICE stage 4 (2026-12-08): a line's credit account at the sale's branch, the item's before the customer's own (D3 narrowed, R-21 b; TC-SAL-003-31 as revised, TC-SAL-003-57); the page's preview follows the same order but shows a node's own sales account where a node's account for the branch applies (the product's detail does not carry the branch's; the posting answers it); slice 15b stage 2 built 2026-12-10 (the payment reference of a card or bank sale, BR-POS-011, `receivedIn.reference` and `paymentReference`; TC-SAL-003-70; web: the counter, "Nueva factura" and "Factura de activos fijos"); slice 15b stage 3 built 2026-12-10 (the mixed payment, A15, E27, BR-POS-012; TC-SAL-003-71..75; web: "Mixto" at the counter and on "Nueva factura") |
| UC-SAL-004 | Implemented (backend and web, 2026-11-25, 7b-1); E15, the issuer cannot void it (BR-APR-007), built in the 7b-2 fix round (committed 41155f2); the void of a counted sale (its session `FOR SHARE`, BR-POS-005): 7d implemented (backend and web, 2026-11-26); E16, a sale matched in a closed bank reconciliation (BR-TRE-013), and `Postings.checkVoid` locking the entries, designed with increment 10a (2026-11-26), backend built 2026-11-26 (10a stage 1), tested under UC-TRE-013 (TC-TRE-013-10); E16's refusal (`TRE_ENTRY_RECONCILED`) links to the month's reconciliation for `bank.read` (web, 2026-11-27); revision 12b: the void mirrors the item's accounts (TC-SAL-004-12, 2026-12-03) |
| UC-SAL-005 | Implemented (backend and web, 2026-11-25, 7b-1); the screen at `/reportes/libro-de-ventas` (departure above); since slice 11a-1 stage 3 (2026-11-30) it prints on letter landscape (13 columns, `_print.scss`); since the fix round of slice 11a-1 (2026-11-30) the print checks that the pages it read agree before printing (A3; the security review of slice 11a-1, L2) |
| UC-SAL-006 | Implemented (backend and web, 2026-11-25, increment 7b-2); slice 11b (designed 2026-12-01, web built 2026-12-01, stage 2): the chart "Antigüedad" of the buckets from `totals` (step 5), a `bba-card` under the tiles and outside their `.no-print` row, so it prints with the report; drawn only when the answer has rows; the title "Antigüedad de {cliente}" with a customer filter; the series built by `agingSeries` (`receipt-rules.ts`); e2e TC-SAL-006-10 in `web/e2e/sales.receipts.spec.ts`, with a departure: no sale more than 30 days overdue can be issued on a fresh stack (the sale date stays within the certifier's tolerance, BR-SAL-008), so the second customer's sale is current too and the chart is compared with the API's `totals`, equal to a page of one row's; 10a-2 (backend and web 2026-11-27): a receipt returned on or before `asOf` does not count, tested under UC-SAL-011 |
| UC-SAL-007 | Implemented (backend and web, 2026-11-25, increment 7b-2); `cashSession`: 7d implemented (backend and web, 2026-11-26); 10a-2 (backend and web 2026-11-27): the status `DEVUELTO` and the "Devuelto" filter, tested under UC-SAL-011 |
| UC-SAL-008 | Implemented (backend and web, 2026-11-25, increment 7b-2); `cashSession` (TC-POS-002-07): 7d implemented (backend and web, 2026-11-26); 10a-2 (web 2026-11-27): "Devuelto", the live return, the returns' history, "Registrar cheque devuelto", "Anular devolución", "Anular cobro" disabled while returned and "Bloquear cliente" (tested under UC-SAL-011 and UC-SAL-012) |
| UC-SAL-009 | Implemented (backend and web, 2026-11-25, increment 7b-2); `branchId` and the session (E12): 7d implemented (backend and web, 2026-11-26) |
| UC-SAL-010 | Implemented (backend and web, 2026-11-25, increment 7b-2); E9, the recorder cannot void it (BR-APR-007), built in the 7b-2 fix round (committed 41155f2); the void of a counted receipt (BR-POS-005): 7d implemented (backend and web, 2026-11-26); E10, a receipt matched in a closed bank reconciliation (BR-TRE-013), designed with increment 10a (2026-11-26), backend built 2026-11-26 (10a stage 1), tested under UC-TRE-013 (TC-TRE-013-09); E10's refusal (`TRE_ENTRY_RECONCILED`) links to the month's reconciliation for `bank.read` (web, 2026-11-27); 10a-2 (backend and web 2026-11-27): E3 with `DEVUELTO`, tested under UC-SAL-011 |
| UC-SAL-011 | Implemented (backend and web, 2026-11-27, increment 10a-2; backend stage 2, web below); A1 from a statement line on the reconciliation screen; its departures in "Web of 10a-2" |
| UC-SAL-012 | Implemented (backend and web, 2026-11-27, increment 10a-2; backend stage 2, web below) |
| UC-SAL-013 | Implemented (backend 2026-12-07, slice 12d stage 3; web 2026-12-07, stage 4): "Ventas › Cambios de precio" `/ventas/cambios-de-precio`, menu for `price_override.read` at the end of Ventas (V136 has no slot), filtered by branch, kind and sale date, sorted by date and number, all in the URL (`?sucursal=&tipo=&desde=&hasta=&orden=&pagina=`); no seller filter on screen (the API has `sellerId`); TC-SAL-013-02 (e2e, not run) |
| UC-SAL-020 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-021 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-022 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-023 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-024 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-025 | Implemented (backend and web) 2026-12-07 (slice 15a stages 2 and 3; the e2e spec `sales.statement.spec.ts` written, not run) |
| UC-SAL-026 | Backend implemented 2026-12-11 (slice 14f stage 3); read by "Nueva factura"'s "Aplicar anticipo" since stage 4 (2026-12-11, TC-SAL-003-83, e2e written, not yet run) |
| UC-SAL-046 | Backend implemented 2026-12-12 (slice 21b): api tests TC-SAL-046-01, 03 (without the `SOCIO` contract case: a contract of another segment cannot be written, BR-CLI-016) and 04; the contract card's "Facturado" and "Nueva factura"'s "Contrato del servicio" selector (UC-SAL-003 A16) are not built on the web; the sale's page shows its contract |
| UC-SAL-047 | Backend implemented 2026-12-12 (slice 20f, lane D5 of the parity sprint): api tests TC-SAL-047-01..05, TC-DB-20F; the page "Cuotas de nómina" built (slice 20f), with TC-SAL-047-06 written as e2e, not run; "Imprimir", "Descargar CSV" and the state and customer filters are not built |
| UC-SAL-027..033 | Backend implemented 2026-12-12 (slice 15c, stages 1 to 3; lane A of the parity sprint); the web (stage 4: "Notas de cargo y abono", the returned cheque's "Cargar comisión al cliente", the receipt form listing cargos) not built |
| UC-SAL-034..041 | Backend implemented 2026-12-12 (slice 15d, stage 2; lane A3 of the parity sprint): credit notes (`NCV`) refunded to the balance of a credit sale, any reason but a goods return, with their certification (NCRE) in the simulator and their row in the sales book; UC-SAL-037 (the debit note) refuses with `DEBIT_NOT_BUILT`; the refund forms `EFECTIVO` and `BANCO`, the till's co-signature (A1), the advance (A3) and the goods return come in later stages; the web not built |
| UC-SAL-048 | Backend implemented 2026-12-12 (slice 20f, lane D5): api tests TC-SAL-048-01..04 (TC-SAL-048-02 by the arithmetic unit test and the plan's first period over HTTP; the `If-Match` is the plan's own version); the plan dialog ("Cambiar plan") built (slice 20f), with TC-SAL-048-05 written as e2e, not run |

**Slices 21b and 20f** (designed 2026-12-11 with the text of slices 20 and 21, the 20-21 list taken under the user's standing decision of 2026-12-11) change built use cases of this file, each marked in its text, their status above unchanged until built, with their test cases under the new ones: UC-SAL-003 (21b: A16, E28, a sale naming a contract, tested by TC-SAL-046-02, TC-SAL-046-03 and TC-BIL-010-02; 20f: A17, the default plan and the credit limit on the balance less deductions, TC-SAL-047-02, TC-SAL-047-03), UC-SAL-004 (21b: A5, the pre-invoice `ANULADA`, TC-BIL-010-05, TC-BIL-010-06; 20f: E18, TC-SAL-048-04), UC-SAL-006 and UC-SAL-025 (20f: the balance less deductions, the deductions as movements; TC-SAL-047-03, TC-SAL-047-04). The batch billing is `UseCase-BIL.md`.

**Web of 10a-2, built 2026-11-27** (committed f98a692), areas `sales` and `treasury`:

- The receipt's page (UC-SAL-008): "Registrar cheque devuelto" on a `CONTABILIZADO` `CHEQUE` receipt for `receipt.return`; a `DEVUELTO` one shows "Devuelto", a banner with its live return (date, entry, who, reason, its reconciliation's month or "Pendiente de conciliación bancaria") and, for `customer.block`, "Bloquear cliente", a link to the customer's page where the stop is (UC-CLI-008; "El cliente está {estado}: ver el cliente" when it is stopped already); "Anular devolución" for `receipt.void`, disabled for the return's author with "Usted registró esta devolución: debe anularla otra persona."; "Anular cobro" disabled with "El cheque fue devuelto: anule primero la devolución."; and "Devoluciones del cheque", every return newest first (Fecha, Estado, Partida and reversal, the reason and who, a void's who, when and why, the statement it was recorded from for `bank.read`).
- One dialog for both (`receipts/return-dialog.ts`): the receipt, the customer, the cheque's number, the amount and, for `bank.read`, the bank account; the sales it reopens (record) or pays again (void) with their due date and their balance after; the record's note (it posts today, the customer owes again, A3's sentence for a stopped customer, the link to stop it); the reason. The record sends the version on screen and one `Idempotency-Key` per body; the void the version. E5 and a `412` close the dialog and the page reads the receipt again; UC-SAL-012 E7, E8, E10 (with the month's link for `bank.read`) and a closed period are said in the dialog. The notices are step 9's of UC-SAL-011 and step 7's of UC-SAL-012.
- "Cobros" (UC-SAL-007) filters "Devuelto"; the sale's page lists the receipt "Devuelto" and its balance back.
- "Cheque devuelto" on a pending statement line below zero (A1, `treasury`'s `reconciliation/line-return-dialog.ts`, for `bank.reconcile`, `receipt.read` and `receipt.return`): the account's posted cheque receipts of the line's amount (below), proposed when only one; the date from the window's first day (the later of the line's date, the month's first day and the receipt's date) to the month end or today; the reason.
- The journal entry's page: "Cheque devuelto" with a link to the receipt (`UseCase-JRN.md`, UC-JRN-003); the audit log names `receipt.return` and `receipt.return_void`.
- e2e: `web/e2e/sales.receipts.spec.ts` (TC-SAL-011-01, TC-SAL-012-01, and TC-SAL-011-18, A1 from the bank's debit line, added with the web stage of 10b), with `returnCheque` and `voidReturns` in `web/e2e/support/receipts.ts`; `finally` voids the return, then the receipt, then the sale, as the finance manager.

Departures of the web of 10a-2, for the user:

- **From a statement line the receipt is found among the account's latest 200 posted cheque receipts** and filtered by the line's amount on the page, because UC-SAL-007 has no amount filter; with more, the dialog says so and the return is recorded from the receipt's page and matched in the reconciliation. Recommendation: an `amount` filter on UC-SAL-007 if a company's volume needs it (backend, a later increment).
- **The return's reason may hold line breaks** (a text area): the server keeps it as written (UC-SAL-011 E3 names no `INVALID_FORMAT` for it), unlike a deposit correction's.
- **"Bloquear cliente" is a link to the customer's page**, where "Bloquear" already is (UC-CLI-008), not a stop from the receipt.
- **The statement line's action reads "Cheque devuelto"**, not "Registrar cheque devuelto" as the Trigger and A1 step 1 say: it sits beside the line's other actions, "Movimiento", "Liquidación" and "Corregir depósito de caja" (`web/projects/areas/treasury/i18n/es.json`, `returnCheque`), and its accessible name, "Registrar un cheque devuelto desde la línea del {fecha} de Q {monto}" (`returnChequeOf`), says the rest. The receipt's page keeps "Registrar cheque devuelto". Recorded, not changed (the parity check of 10a-2, C1).
- **Covered by e2e since the web stage of 10b (2026-11-28):** A1 (from a statement line), TC-SAL-011-18; before, only the unit specs of `reconciliation-rules.ts` and a look on the e2e stack.

**Increment 10a-2** (designed 2026-11-27, the user's approved list, committed 56d700b; **backend implemented 2026-11-27 with stage 2**, committed 078ce6e, "The returned cheques", "As built"; the web built the same day, committed f98a692, above; security fixes 286a7a7): UC-SAL-011 and UC-SAL-012, with changes to the built UC-SAL-006 (a returned receipt at `asOf`), UC-SAL-007 (the status `DEVUELTO`), UC-SAL-008 (the return, its actions and the link to stop the customer) and UC-SAL-010 (E3 with `DEVUELTO`), and through the balance to UC-SAL-001, UC-SAL-002, UC-SAL-004 (a sale whose receipts are all returned or voided can be voided) and UC-CLI-002, all tested under UC-SAL-011 and UC-SAL-012 so those keep their built status. Built with it: the table `receipt_return`, the receipt's `DEVUELTO` and its checks ("Entities", "The returned cheques"), the ledger's migration (`RECEIPT_RETURN` copying its debits, BR-JRN-016 as widened), `treasury.api.StatementPostings` and the line's claim (BR-TRE-016), `SAL_RETURN_NOT_CHEQUE` and `receipt.return` moved from their "SAL (planned)" headings into the module's enums, the seeds' grants (`TESORERIA`, `FIN_GER`), `BookItemDetails` for `RECEIPT_RETURN`, and the web's "Registrar cheque devuelto" and "Anular devolución" on the receipt's page and on a statement's debit line. **The user's decisions of 2026-11-27** (answers to the design): the receipt's own recorder may record its return (a return raises what the customer owes), while the return's void stays barred to the return's author (BR-APR-007); the customer is stopped by hand with `customer.block` (UC-CLI-008; the list's "customer.stop" is that code). **Claude's choices to confirm** (the user's defaults): only `CHEQUE` receipts are returned (a payment by a customer's cheque is recorded as `CHEQUE`, the form names how the customer paid, rather than `DEPOSITO`); one claim per statement line (BR-TRE-016), built with stage 1 (`bank_statement_line_claim`, db-reviewer PASS) and widened to `RECEIPT_RETURN` with stage 2 (`V20261127140300__tre_claim_return_type`).

Increment 7b-1 also changes built use cases, each marked "7b-1" in its text, whose test cases live here (UC-SAL-003, "Test Cases"), backend built with it:

- UC-CLI-001 and UC-CLI-002: the receivables balance (`receivablesBalance`, `receivablesTotal`); the screens' "Cartera abierta", "Saldo", "Disponible", the customer's latest sales and "Facturar", built with the web of 7b-1 (TC-SAL-003-23).
- UC-CLI-008: E5 live.
- UC-PER-003: E7, the close refused while a sale of the period waits for the certifier.
- UC-INV-003 and UC-INV-007: the kinds `VENTA` and `ANULACION_VENTA`.
- UC-JRN-001 and UC-JRN-003: the origin `SALES`, the type `VE`, the document `SALE` with its two purposes and its link.
- UC-PAY-004: BR-INV-012 widened (TC-PAY-004-12, in `integrations`).
- UC-SUP (the note on the two locks, no behaviour change).

**Increment 7b-2** (receivables and receipts, UC-SAL-006..010): designed 2026-11-25, the list approved by the user that day. **Backend implemented 2026-11-25**, **web implemented 2026-11-25** (below). It also changes built use cases, each marked "7b-2" in its text, whose test cases live under UC-SAL-009 and UC-SAL-010 (UC-SAL-009, "Description"), backend built with it:

- UC-SAL-001 (`balance` less the receipts, the filter `open`, "Pagada") and UC-SAL-002 (`receipts`, "Cobros", "Registrar cobro", "Anular venta" disabled with receipts).
- UC-SAL-004: E6 (`SAL_HAS_COLLECTIONS`) live: `SaleService.requestVoid` reads the sale's posted receipts under its lock.
- UC-CLI-002 (the customer's receipts and "Registrar cobro") and UC-CLI-008 (C-005 lowered by receipts), in `UseCase-CLI.md`.
- UC-JRN-001 and UC-JRN-003: the origin `SALES` posting `IN` for the document `RECEIPT` (`UseCase-JRN.md`).
- UC-TRE-002 and UC-TRE-004: a receipt into a bank account is in its balance and sets `hasMovements` (BR-TRE-008, `UseCase-TRE.md`).

Built:

- in `sales`: the package `rec` (`ReceiptController`, `ReceiptService`, `ReceivablesService` with the aging's CSV, `ReceiptModels`); in `sal`, `SaleCollections` (a sale's collected amount and its receipts, never stored), the balance of `SaleReads`, the filter `open`, `receipts` on the detail, and E6 of `requestVoid`; the codes stay in `SalCodes` (one enum per module, as the registry tests read it);
- in `ledger`: `DocumentType.RECEIPT` with `copiesCredits` (BR-JRN-016), its credit lines exempt in `JournalService.postEntry` as `copiesDebits` exempts a supplier payment's debit lines;
- the migrations `V20261125120000__jrn_receipt_types` (ledger: `SALES` posts `VE` or `IN`, `IN` only for `RECEIPT`/`MAIN`), `V20261125120100__sal_receipt` (sales: the two tables, their guards, the deferred checks, `journal_entry_receipt_tg`, `sale_guard`, `customer_balance_write()` and `customer_balance_drift()` replaced, `sale_credit_customer_idx`) and `V20261125120200__jrn_receipt_line_exemption` (ledger: the line guard's exemption of the copied credit lines);
- the seeds' grants (`db/seeds/020_demo_profiles.sql`).

As built, beside the design:

- **The api tests** live in `integrations` (`integrations.sal`: `ReceiptRecordApiTest`, `ReceiptSaleApiTest`, `ReceiptDatabaseApiTest`, `ReceiptVoidApiTest`, `ReceiptReadApiTest`, `ReceivablesApiTest`), as designed.
- **E3 in one answer:** an unknown customer, sale or bank account are each named on their field in one `400`: the bank account is read plainly before the first refusal (and locked afterwards, in the lock order), so TC-SAL-009-15 gets the three at once. A sale that is not the customer's or is for cash answers `REFERENCE_NOT_ALLOWED` before E6 (its state), and the receipt date's minimum (E3) after E6.
- **E5 before the locks:** the amount against the applications' sum is checked at step 3, after E4, so an unapplied receipt takes no lock.
- **The receipt's bank account** is named only for `bank.read` (the user's decision 2026-11-25, applied to receipts as to the sale's `receivedIn.bankAccount`, TC-SAL-002-05): without it the `form` stays and the `bankAccount` key is absent, in the list, the page and the writes' answers (TC-SAL-008-05). Since the fix round below (security review M1), `debitAccount` of a bank form is withheld the same way, and the list's `bankAccountId` filter needs `bank.read` (UC-SAL-007 E3).
- **`receipts`** on the sale is in every answer, `null` in the list's items, as `voidableUntil`.
- **The aging** reads one snapshot (repeatable read) for its page, count and totals; its CSV sorts as the screen and lists every row; the `report.export` event's `after` holds `report` (`RECEIVABLES_AGING`), `format`, `asOf` and `customerId`.
- **The deferred checks fire in event order:** a receipt written by hand runs the journal's side (`journal_entry_receipt_tg`, queued by the entry's insert) before the receipt's own; both call `receipt_entry_agrees`. TC-SAL-009-18 sets the receipt's two check triggers `IMMEDIATE` before its commit, so each break names its own cause.

**Web implemented 2026-11-25** (committed 3e76694; the backend b53b35b):

- In the area `sales`: "Cuentas por cobrar" `/ventas/cuentas-por-cobrar` (UC-SAL-006; menu "Ventas" for `sale.read`; the tiles, the table with the totals row, 61–90 in the warning tone and 91–120 and +120 in the error tone (six buckets since T-AR), the date and the customer in the URL, "Imprimir" on the print layout with the heading "Cuentas por cobrar · Antigüedad de saldos · Al <date>", "Descargar CSV"); "Cobros" `/ventas/cobros` (UC-SAL-007; menu "Ventas" for `receipt.read`; the customer, status, form, bank account (for `bank.read`), dates and the search in the URL); a receipt's page `/ventas/cobros/{id}` (UC-SAL-008, with "Anular cobro", UC-SAL-010: a confirmation in the warn tone with the reason and `If-Match`; A3's sentence for a stopped customer); "Registrar cobro" `/ventas/cobros/nuevo` (UC-SAL-009, `?cliente=` and `&venta=`). The rules the page applies before sending (the oldest-first spread, "Aplicado" and "Por aplicar", the body, the date's minimum, the reference's characters, the list and aging queries) are in `receipt-rules.ts`, with its spec on the use case's figures.
- The sale screens (UC-SAL-001, UC-SAL-002): the balance net of the receipts, "Pagada" beside the FEL state, the filter "Saldo" (`saldo=si|no`, the API's `open`); on a sale's page "Cobros" for `receipt.read`, "Registrar cobro" for `receipt.create` on a certified credit sale with a balance, and "Anular venta" disabled with "Tiene cobros aplicados: anúlelos primero." under the header while a posted receipt applies (read from the balance, so it holds for a user without `receipt.read`).
- The customer's page (UC-CLI-002 A3, area `partners`), the journal entry's page (UC-JRN-003: "Cobro" and its link for `receipt.read`) and the audit log (`receipt.record`, `receipt.void`, "Cobro REC-…").
- The design system: the receipt's two statuses and the sale's "Pagada" in the tone table; `bba-print-header` promoted to `@bba/ui` from the purchasing area's copy (the payables aging uses it too); `bba-sidenav` lights one entry, the longest route the path is under (`/ventas/cobros` lit "Facturas de venta" as well, as `/socios/clientes/aprobaciones` lit "Clientes").
- e2e: `web/e2e/sales.receipts.spec.ts` (TC-SAL-006-01, TC-SAL-006-07, TC-SAL-006-10 since slice 11b, TC-SAL-007-01, TC-SAL-008-01, TC-SAL-009-01, TC-SAL-010-01), with `web/e2e/support/receipts.ts`.

Departures of the web, for the user:

- **The aging's customer:** its legal name opens "Facturas de venta" filtered by the customer and "Con saldo", as step 5 and TC-SAL-006-01 say; the customer's page is a separate "Ficha" link on the row for `customer.read`.
- **Where a bank receipt went without `bank.read`:** the list's "Cuenta" and the page's "Cuenta" read "Banco" (the form says it was a bank form, the API names no account); since the fix round below the page's "Cuenta contable" reads "Banco" too, as the API withholds the bank's ledger account (M1; closed, it was open for the user as parity P6).
- **The amount received and the lines** (closed 2026-11-25, parity P1): typing "Monto recibido" fills "Monto a aplicar" oldest first only until the user types an amount on a line; after that a change of the amount received changes no line and "Por aplicar" says the difference. Opened from a sale (`&venta=`), a change of the amount goes to that sale, up to its balance, never to the oldest. "Aplicar a las más antiguas" spreads oldest first again on demand and from then on (`nextSpreadMode` and `linesOnAmountChange` in `receipt-rules.ts`, with their spec). The page refuses to send while "Por aplicar" is not 0 and says by how much.
- **E6 and E8 on the page:** a sale that cannot be collected any more reloads the open sales and keeps the other amounts (each capped at its balance now); a missing cash account links to "Cuentas del sistema" for `account.update`.
- **The receipt date's server refusal** (E2, E3, reached only by a race past the page's own checks): `OUT_OF_RANGE` with `min` shows "La fecha no puede ser anterior al {date}, la de la factura más reciente que se cobra." and with `max` "La fecha no puede ser posterior a hoy." under the date (parity P8, 2026-11-25).

**Fix round 2026-11-25 (7b-2)** (security review and parity check of 7b-2, `parity-7b2.md`, and the user's decision "Refuse for every void"; committed 41155f2):

- **Whoever recorded a document cannot void it** (BR-APR-007, Draft, the user's decision 2026-11-25, widened the same day to bank movements and manual journal entries): UC-SAL-004 E15 (the issuer; checked before A3's `find`, so no certifier is asked, and again under the sale's lock), UC-SAL-010 E9 (the recorder), with UC-PAY-004 E13, UC-PAY-010 E9, UC-TRE-008 E8 and UC-JRN-004 E11. One code, `JRN_VOID_BY_AUTHOR` (422, `params.document`), declared in `ledger` with the helper `ledger.api.refuseVoidByAuthor`, since `ledger` is the lowest module all six voids share (`treasury` may not depend on `approval`). The database refuses the same in each guard (migrations `V20261125140000__jrn_manual_void_by_author`, `V20261125140100__tre_movement_void_by_author`, `V20261125140200__pay_void_by_author`, `V20261125140300__sal_void_by_author`; the sale's on the void request only: the system's void of a rejected sale stays allowed). The pages show each void disabled for its author with the reason. Tests TC-SAL-004-10/11, TC-SAL-010-09/10 and their peers in UC-PAY, UC-TRE and UC-JRN.
- **M1, the bank's ledger account** without `bank.read`: a bank form's `debitAccount` is absent (UC-SAL-008, TC-SAL-008-05), the list's `bankAccountId` filter answers `403 AUTH_FORBIDDEN` with `params.permission` `bank.read` (UC-SAL-007 E3, TC-SAL-007-07). The sale's answer was checked: it names no debit account (its `receivedIn.bankAccount` is already withheld, TC-SAL-002-05, and its `receipts` carry no account), so nothing changed there.
- **Races owed by 7b-2:** TC-SAL-010-11 (two receipts for a sale's last balance, a receipt's void against a new receipt of the same sale, a receipt against the sale's void, three rounds each), beside TC-SAL-009-16.
- **Parity:** P1 (above), P3 (an empty bucket "—" in both agings), P8 (above); P4, P5 and P7 documented in the parity tables and steps; the stale texts D1-D11.

**Increment 7d** (point of sale and cash sessions, `UseCase-POS.md`): designed 2026-11-26, the list approved by the user that day, and built the same day (committed 0360216, a528811, 1e2e533). It changes built use cases of this file, each marked "7d" in its text, whose test cases live under UC-POS-002, UC-POS-003 and UC-POS-005 (UC-POS-003, "Description"): UC-SAL-001 and UC-SAL-002 (`receivedIn` `CARD`, `cashSession`, `cashTendered`, `change`), UC-SAL-003 (E18, A11, the card form, `cashTendered`), UC-SAL-004 and UC-SAL-010 (the void of a counted document, BR-POS-005), UC-SAL-007 and UC-SAL-008 (`cashSession`), UC-SAL-009 (`branchId`, E12). The backend and the web of 7d are built (2026-11-26, `UseCase-POS.md`, "Implementation Status", with the web's departures): "Nueva factura" offers "Caja" and "Tarjeta" only for `cash.operate`, proposes the branch of the user's open session, warns with "Ir a Caja" when the branch has none and shows "Efectivo recibido" and "Vuelto" for "Caja"; "Registrar cobro" offers "Efectivo" only for `cash.operate` with "Sucursal (caja)" from the recorder's open sessions; the sale's and the receipt's pages name their session (a link for `cash.read` or their own cashier), the sale's also the cash tendered and the change.

**Slice 12d, stage 3** (built 2026-12-07; the user's approved list of 2026-12-07): `SaleCoSignPurposes.kt` (`SalePriceOverride`, `SaleDiscountCoSign`, the bound values `SaleCoSignBounds`), `SalePriceChanges.kt` (UC-SAL-013), `SaleService` (the list price at the branch, E21..E23, A12, the proofs consumed at step 8), `SaleReads` (the authorisations), `SaleMoney.associateDiscount`; `partners`' `customer.associate`. Migrations `V20261207140000__cli_customer_associate`, `V20261207140100__auth_co_signature_use` (auth's invoker function `co_signature_use`, the one way sales' SQL reads a proof) and `V20261207140200__sal_price_cosignature`; api tests `SalePriceCoSignApiTest` (in `integrations`, TC-SAL-003-34..39, TC-SAL-002-06, TC-SAL-013-01). The fixtures sell at the list price (a service per price), since a sale off it now needs a supervisor. As built, beside the design: a proof of another user or none answers `400 REFERENCE_NOT_FOUND` on its field (the design said "as not found"); a sale issued before 12d keeps a null `discount_kind`, read as `MANUAL` or `NONE`. The web, the seeds and the e2e specs are stage 4.

### UC-SAL-034: List the sales' fiscal notes

**Goal:** A seller or accountant follows the credit notes of the sales, with their state and the DTE's.

**Description:** Designed and built with slice 15d stage 2 (2026-12-12, BR-SAL-038). The company's notes, newest first, with the filters `type`, `status` (repeatable), `saleId`, `customerId`, `branchId`, `from` and `to` (the note's date). Each row carries the sale, the customer, the totals, the DTE's state and, once authorised, the entry's number.

| Field | Value |
|---|---|
| Primary Actor | Seller, accountant, finance manager (holder of `sale.read`) |
| Trigger | "Notas de crédito y débito" (web stage, not built in this slice) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-038, BR-APR-005

**Counts:** none: an offset list with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sale-notes?type=&status=&saleId=&customerId=&branchId=&from=&to=&sort=&page=&size=` |
| 2 | System | Validates the query (E2) and, in one read-only transaction, reads the notes, sorted by `noteDate` (default descending), `number` or `total`, then by number and id, descending |
| 3 | System | Answers `200` with `items` and `hasNext` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `sale.read`.

**E2: A bad query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`: an unknown `type` or `status`, a value that is not a UUID or an ISO date, `from` after `to`, a page or size out of range: `400 QUERY_PARAM_INVALID`; an unknown sort field: `400 SORT_FIELD_INVALID`.

#### API Endpoint

`GET /api/v1/sale-notes`: synchronous. `@RequiresPermission("sale.read")`. Default sort `-noteDate`, whitelist `noteDate`, `number`, `total`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-034-01 | The list, its filters and sorts, the bad query and the permission | Two notes on one sale, one authorised | No filter; `status`; `saleId` and `type`; `sort=total`; `sort=color`; `status=X`; a reader without `sale.read` | `200`; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403` | The default order; each filter; another company's note answers `404` | api |
| TC-SAL-034-02 | On screen | The demo's notes | The accountant opens the list | The rows with their state tags | | e2e (web stage) |

### UC-SAL-035: See a sale's fiscal note

**Goal:** A reader sees one note whole: its sale, lines, DTE, round and entry.

**Description:** Designed and built with slice 15d stage 2. Answers the note's fields: `number`, `type`, `status`, the sale (`saleId`, `saleNumber`), the customer and the receiver copied from the sale, `reasonKind` and `reason`, `noteDate`, `base`, `vat`, `total`, `refundForm`, the `lines` (`saleLineNo`, `quantityReturned`, `amount`, `base`, `vat`), `fel` (`status`, `series`, `number`, `uuid`, `certifiedAt`, `bookDate`, `rejectCode`, `cancelRefusalCode`), who requested, authorised, rejected and cancelled it and when, `entryId` and `entryNumber`, `voidableUntil` (the last day of the note's month while it is cancellable) and `version`.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale.read` |
| Trigger | A row of UC-SAL-034, or the link of a message |

**Preconditions:** Permission `sale.read`; the note is the company's (another company's answers `404`, ADR-0004).

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-038, BR-APR-005

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sale-notes/{id}` |
| 2 | System | Reads the note, its lines and its entry |
| 3 | System | Answers `200` with the note and `ETag` its version |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403, BR-APR-005). **E2: Unknown or another company's** `RESOURCE_NOT_FOUND` (404).

#### API Endpoint

`GET /api/v1/sale-notes/{id}`: synchronous. `@RequiresPermission("sale.read")`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-035-01 | The page of an authorised note, and of another company's | An authorised note | `GET` as a reader; as company B | `200`; `404` | The sale, the entry number, the DTE (in TC-SAL-034-01) | api |

### UC-SAL-036: Request a credit note on a sale

**Goal:** A seller or accountant asks to credit part or all of a certified credit sale (a discount, a billing error, a total annulment), to be authorised by another person.

**Description:** Designed with slice 15d, built in stage 2 (2026-12-12) for the refund form `SALDO` (the credit lowers what the sale owes, so only a credit sale, and at most its open balance, BR-SAL-040). The note takes the sale's customer, receiver, branch and dimensions, is dated today or up to 60 days after the sale and never before it (BR-TAX-003: the window is the sale's date plus 60 days), and credits lines of the sale for an amount each, IVA included, at most what the line carries after the earlier live notes (BR-SAL-044); the base and IVA are split at the sale's rate (BR-SAL-005). The reason kinds are `DESCUENTO`, `DEVOLUCION` and `ANULACION` (the whole open total, no lines). `DEVOLUCION` of goods, the sale of an asset, an advance and the refund forms `EFECTIVO` and `BANCO` come in later stages and answer their own refusals.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.create` |
| Trigger | "Nueva nota de crédito" on a sale's page (web stage) |

**Preconditions:** Permission `sale_note.create`; the sale is `EMITIDA` and `CERTIFICADO`; an open period holds the note's date (checked at authorisation).

**Postconditions (Success):** A `PENDIENTE` note with its number `NCV-<year>-<n>` and its approval round submitted by the requester; nothing posted, no balance changed; an audit event `sale_note.request`.

**Rules:** BR-SAL-002, BR-SAL-033, BR-SAL-038, BR-SAL-040, BR-SAL-044, BR-TAX-003, BR-NUM-002

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/credit` with `Idempotency-Key` and `{saleId, reasonKind, reason, noteDate, refundForm, lines[{saleLineNo, amount?, quantityReturned?}]}` (no `lines` for `ANULACION`). Since stage 3 a goods line under `DEVOLUCION` sends `quantityReturned` (thousandths) and no amount: the credit is that quantity's share of the line's net, half up, or the line's rest when the quantity is every unit left (an `amount` sent with it is not read); any other line (a service, a discount, an error) sends its `amount` and no quantity. Under `ANULACION` the server takes every line's rest, money and units |
| 2 | System | Validates the body (E1), locks the sale then reads what its live notes already carry and its open balance (E3 to E7) |
| 3 | System | Takes the next `NCV` number, splits each line at the sale's rate, writes the note with its lines and submits its round |
| 4 | System | Answers `201` with the note and its `ETag` (`"1"`, pending; a cash note at the till is already `AUTORIZADA`, A1) |

#### Error Flows

**E1: A bad body** (at Step 1) `VALIDATION_FAILED` (400): `reason` required and at most 500, `noteDate` not in the future nor before the sale's, `reasonKind` or `refundForm` not allowed, `lines` required (or forbidden for `ANULACION`), a line's `amount` above zero and `saleLineNo` once, an unknown field.

**E2: No permission** `AUTH_FORBIDDEN` (403). A sale unknown or of another company: `400 VALIDATION_FAILED` on `saleId`.

**E3: The sale takes no note** [api] `SAL_SALE_NOTE_NOT_ALLOWED` (409) with `params.reason`: `ANNULLED`, `NOT_CERTIFIED`, `ASSET_SALE`, `ADVANCE` (a sale that applied advances, or a debit note on an advance; an advance takes a credit note, A3), `FINAL_CONSUMER` (a debit note, UC-SAL-037) (UC-SAL-037). (`STOCK_RETURN_NOT_BUILT`, a goods line's refusal of stage 2, is gone: stage 3 returns the stock.)

**E4: The refund form** [api] `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` (422, BR-SAL-040) with `params.reason`: `NOT_CREDIT` (`SALDO` on a cash sale), `NOT_PAID` (`EFECTIVO` or `BANCO` on a credit sale: a credit sale refunds to its balance), `ABOVE_BALANCE` (with `params.available`, the open balance less the pending notes), `NOT_CASH_SALE` (`EFECTIVO` on a sale that took no cash in), `CASH_NEEDS_COSIGN` (`EFECTIVO` with no `coSignatureId`), `ABOVE_CASH` (with `params.available`: the cash the sale brought in, or the cash part of a mixed sale, less the earlier cash refunds), `FORM_FIELDS` (the fields of another form), `CASH_AT_THE_TILL` (a cash note authorised from a queue).

**A1: A cash refund at the till** (at Step 1, UC-SAL-036 A1, BR-SAL-040, BR-SAL-042; slice 15d stage 4) `refundForm` `EFECTIVO` needs `cash.operate`, `coSignatureId` (purpose `CREDIT_NOTE`, `POST /auth/co-signatures` with `{saleId, refundForm, total}`, the co-signer holding `sale_note.authorize`) and the requester's open cash session at the sale's branch (`POS_SESSION_REQUIRED` otherwise, shared so a close waits). In the same transaction the proof is consumed, the co-signer approves the note's round and authorises it: `201` with the note `AUTORIZADA`, `cashSessionId` set, its entry credited to the CASH role's account, the session's expected cash lowered by the refund (`cash_session_totals.note_refunds`, frozen at the close). A proof is used once and is for that sale, form and total (`SAL_COSIGNATURE_INVALID`). **A2: A refund to a bank account** `refundForm` `BANCO` needs `bank.read`, `bankAccountId` (active, GTQ) and `reference` (1 to 30 characters, `[A-Za-z0-9/ -]`); the note waits for another person's authorisation (UC-SAL-038) and credits the bank account's ledger account; the bank account is marked used (BR-TRE-008).

**A3: A customer's advance** (at Step 1, UC-SAL-036 A3, BR-SAL-033 as revised; slice 15d stage 5, 2026-12-12, decided under the standing decision of 2026-12-11) a sale of kind `ANTICIPO` (UC-SAL-003 A18) takes a credit note that returns its unused balance, refunded in cash at the till (A1) or to a bank account (A2), never to a customer's balance (an advance is a cash sale: `SALDO` answers `NOT_CREDIT`). Its reason kind is `ERROR` or `DESCUENTO` (an advance has no goods to return, and an unapplied advance is voided whole, UC-SAL-004): `DEVOLUCION` and `ANULACION` answer `400` on `reasonKind`. The note's amount is capped by what the advance still holds: its total less its live applications and its authorised credit notes, the pending ones taken into the lines' room (`SAL_SALE_NOTE_ABOVE_SALE`, E6, `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` `ABOVE_BALANCE` once the applications leave less than the lines' room). Its entry (UC-SAL-038) debits the base to the account the role `CUSTOMER_ADVANCES` names, the IVA to `VAT_DEBIT`'s and credits the cash or the bank, in place of the returns account. A sale that applied advances stays refused (`ADVANCE`, E3, as before); a debit note is refused on an advance (UC-SAL-037 E3). Once a note is authorised on the advance the balance, the list (UC-SAL-026's `credited`) and the sale's `advanceBalance` count it, a later application is cut to what remains (`SAL_ADVANCE_ABOVE_BALANCE`), and the advance's void is refused while a note stands (`SAL_HAS_NOTES`, UC-SAL-004 E20).

**E5: The window** [api] `SAL_SALE_NOTE_WINDOW_CLOSED` (409, BR-TAX-003) with `params.deadline`.

**E6: Above the sale** [api] `SAL_SALE_NOTE_ABOVE_SALE` (422, BR-SAL-044) with `params.available` and `params.line`: a line, or the whole sale, carries less than asked after the live notes (pending and authorised).

**E7: A total annulment** [api] `SAL_SALE_NOTE_ANNULMENT_TOTAL` (422, BR-SAL-044): the annulment is for the sale's whole open total; when the sale has a receipt applied the refusal is E4 `ABOVE_BALANCE`; and a goods line with money left but no units (or units but no money) is refused the same way, since the annulment takes both whole.

**E9: Above what the line sold** [api] `SAL_SALE_NOTE_RETURN_ABOVE_SOLD` (422, BR-SAL-039) with `params.line`, `params.available` (thousandths the line may still take back, less the live notes') and `params.index`: a returned quantity above it. A goods line under `DEVOLUCION` without `quantityReturned`, or any other line with one, is `400 VALIDATION_FAILED` on `lines[i].quantityReturned` (`REQUIRED`, `NOT_ALLOWED_VALUE`).

#### API Endpoint

`POST /api/v1/sale-notes/credit`: synchronous, idempotent. `@RequiresPermission("sale_note.create")`.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `SAL_SALE_NOTE_NOT_ALLOWED` (409), `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` (422), `SAL_SALE_NOTE_WINDOW_CLOSED` (409), `SAL_SALE_NOTE_ABOVE_SALE` (422), `SAL_SALE_NOTE_ANNULMENT_TOTAL` (422), `SAL_SALE_NOTE_RETURN_ABOVE_SOLD` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-036-01 | A note requested on a credit sale | A certified credit sale of Q1,000.00 | A discount of Q500.00 on line 1 | `201`, `PENDIENTE`, `NCV-<year>-`, `ETag` `"1"` | The split 44,643 + 5,357; no entry; the balance unchanged; one audit event | api |
| TC-SAL-036-02 | The body (E1) | As above | Each bad body | `400 VALIDATION_FAILED` with the field | No note, no number consumed | api |
| TC-SAL-036-03 | The sale it may be made on (E3, E4) | A cash sale, a voided sale | A note on each; `EFECTIVO`; the debit endpoint | `409`/`422` with their reasons | Nothing written | api |
| TC-SAL-036-04 | The window, the lines and the balance (E4 to E6) | A sale 70 days old; a sale with a note of Q700; a sale part collected | Each | `409 WINDOW_CLOSED` with the deadline; `422 ABOVE_SALE` with `available`; `422 REFUND_NOT_ALLOWED` `ABOVE_BALANCE` | The available amounts | api |
| TC-SAL-036-15 | A cash refund at the till (A1) | A cash sale; the cashier's open session with a float of Q100.00 | `EFECTIVO` of Q40.00 with a supervisor's proof | `201` `AUTORIZADA`, `authorisedBy` the co-signer, its `cashSessionId`; expected cash Q60.00 | The entry's credit is the whole note; no drift | api |
| TC-SAL-036-16 | The till's refusals (E4) | A cash sale, a credit sale, a mixed sale of Q100.00 with Q40.00 in cash | No session; no proof; a proof of another total; a credit sale; no `cash.operate`; Q50.00 of the mixed sale's cash; a proof twice | `POS_SESSION_REQUIRED`; `CASH_NEEDS_COSIGN`; `SAL_COSIGNATURE_INVALID`; `NOT_PAID`; `403`; `ABOVE_CASH` with `available` 4000; `SAL_COSIGNATURE_INVALID` | | api |
| TC-SAL-036-17 | A refund to a bank account (A2) | A cash sale | `BANCO` with no account or reference; an inactive account; then the right body, authorised by another person, then cancelled | `400` with each field; `PENDIENTE`; `AUTORIZADA` with the bank's ledger account credited; `ANULADA` | No drift | api |
| TC-SAL-036-18 | On screen: a cash sale offers a note with a refund choice (A1, A2) | A cash sale issued by the seller | The sale's page, "Crear nota de crédito"; a note request `EFECTIVO` with no co-signature | The form shows the refund select, not the balance's; `422` `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` `CASH_NEEDS_COSIGN` | BR-SAL-040, BR-SAL-042 | e2e |
| TC-SAL-036-05 | A total annulment (E3, E4, E6) | A sale; a goods sale; a part-collected sale | `ANULACION` | `201` for the whole total; `ABOVE_SALE` for the second; the goods sale `201` with every unit of its line; `REFUND_NOT_ALLOWED` | The total is the sale's open total | api |
| TC-SAL-036-10 | The database keeps the lines | A pending note | Owner SQL: change or delete a line, add a stray one | Each refused with the check's text | | api (database) |
| TC-SAL-036-11 | On screen | A certified credit sale | The seller requests a note | The note pending | | e2e (web stage) |
| TC-SAL-036-12 | A note copies its sale, and its DTE is booked as the sale's is (slice 15d) | A requested note on a sale | Owner SQL: a whole note written as the application writes it, with its number and round, but for another customer than its sale's | Refused at commit with the check's text ("a note copies its sale's customer") | | api (database) |
| TC-SAL-036-13 | The quantity of a return (E9) | The same sale with a service line | 3 001 units; 2 000 pending then 1 001; a goods line with an amount only; a quantity on a discount or a service; neither | `422 SAL_SALE_NOTE_RETURN_ABOVE_SOLD` with `available` 3 000 then 1 000; the others `400 VALIDATION_FAILED`; the amount sent with a quantity is not read | No note for a refused body | api |
| TC-SAL-036-14 | The database: the lines and the caps | Pending and authorised notes | Owner SQL, the line guard off for the transaction: a goods line with none, a service with some, above what was sold, an annulment short of a unit | Each refused by `sale_note_lines_agree` or `sale_note_caps` with its text | | api (database) |
| TC-SAL-036-30 | A credit note on a customer's advance (A3) | An advance of 11 200 (base 10 000, IVA 1 200); a requester with `bank.read` | Request a `DEVOLUCION` (400), a `SALDO` (422 `NOT_CREDIT`), 11 201 (422 `SAL_SALE_NOTE_ABOVE_SALE`), then 4 480 `DESCUENTO` to a bank account, authorised by another; an application of 6 721 and of 6 720; one more cent | The entry debits `CUSTOMER_ADVANCES` 4 000 and the IVA debit account 480 and credits the bank 4 480; the advance's balance, on its page and the list, 6 720 then 0; `SAL_ADVANCE_ABOVE_BALANCE` for 6 721; a further note `ABOVE_BALANCE`; the advance's void `SAL_HAS_NOTES`; no drift | The sale's own entry and stock untouched | api |
| TC-SAL-036-31 | A debit note is refused on an advance (UC-SAL-037 E3) | The same advance | `POST /sale-notes/debit` | `409 SAL_SALE_NOTE_NOT_ALLOWED`, `params.reason` `ADVANCE` | No note | api |
| TC-SAL-036-32 | The database: the advance's debit account and balance (A3) | An advance with an authorised note of 4 480, a pending one, and an application of 6 720 | Owner SQL: the pending note authorised with the returns account; the application raised by 2 000, then `sale_advance_holds` and `sale_note_caps` | The guard's text for the account; `sale_advance_holds` and `sale_note_caps` each refuse by their own text | Nothing changed | api |
| TC-SAL-036-33 | A cash refund of an advance at the till (A3, A1) | An advance of 11 200 received in cash; a cashier with an open session of 10 000 and a supervisor's proof for 4 480 | `POST /sale-notes/credit` `EFECTIVO`, `ERROR` | `201` `AUTORIZADA` at once; the session's expected cash 5 520; the entry debits `CUSTOMER_ADVANCES` 4 000 and the IVA 480 and credits the cash 4 480; the advance's balance 6 720 | No drift | api |
| TC-SAL-036-40 | On screen: an advance's credit note (A3) | The seller issues an advance of Q 112.00; its page | "Crear nota de crédito"; the form | Offers two reasons, an error and a discount, and an open balance of Q 112.00 | The advance voided in `finally` | e2e |

### UC-SAL-037: Request a debit note on a sale

**Goal:** A seller or accountant asks to charge more on a certified sale (a price or a quantity understated, an adjustment); another person authorises it and it becomes a receivable of its own.

**Description:** Designed with slice 15d, built in stage 5 (2026-12-12; decided under the standing decision of 2026-12-11). The request is UC-SAL-036's with the type `NDV` (series `NDV`, DTE `NDEB`): the sale locked, then its customer `FOR SHARE`, the counter, the round. Its lines name sale lines **that carry a credit** (the sale's entry credited a sales account for them: base plus advance base above 0) and an amount each, IVA included, split at the sale's rate as a credit note's; **there is no cap against the sale's own amounts** (a debit note raises, BR-SAL-044 as revised: the credit notes' caps leave the debit notes out). It carries no refund form (`refundForm` is `NINGUNO`), no co-signature and a reason kind of its own, `ERROR` or `AJUSTE`. It is refused (E3) on the consumer final's sale (`FINAL_CONSUMER`), an advance, a sale that applied advances, an asset sale, and a sale that is not certified; any other sale, cash or credit, takes it, within BR-TAX-003's 60 days. Its due date is its date plus the customer's credit days, stored (`dueDate`). It posts nothing until it is authorised (UC-SAL-038 A1: entry `VE`, line 1 debits the total to the customer's own receivables account, else the RECEIVABLES role's; one credit per line copying the account and dimensions of the sale's credit line for that sale line; the IVA to the IVA debit account; no stock, no cost entry, no returns account). Once authorised and certified it is **collected by receipts** as a sale or a cargo is (`applications[].saleNoteId`, BR-SAL-017 as revised, BR-SAL-041), aged on its due date, shown in the customer's statement (kind `DEBIT_NOTE`, its cancellation `DEBIT_NOTE_VOID`), in the customer's balance and in the sales book (row `NDEB`, positive). BR-SAL-041 gives its rules.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.create` |
| Trigger | "Nueva nota de débito" |

**Preconditions:** Permission `sale_note.create`.

**Postconditions (Success):** A pending note `NDV-yyyy-nnnnnn`, its round open; nothing posted.

**Rules:** BR-SAL-002, BR-SAL-038, BR-SAL-041, BR-SAL-044

**Lock order:** request: the sale, the customer `FOR SHARE`, the `NDV` counter, the round. Authorise: the note, the sale, the customer, the round's decision, the accounts, `Postings.post`. A receipt takes the debit notes it collects `FOR NO KEY UPDATE` in id order **before** the sales, then the cargos, then the customer, so an authorisation (note first) never meets a receipt the other way round; a cheque return and the void of a receipt take them in the same order.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/debit` with the sale, the reason kind (`ERROR` or `AJUSTE`), the reason, the date and the lines (a sale line and an amount) |
| 2 | System | Validates the body (E1), locks the sale and the customer, refuses a sale that takes no debit note (E3), a date before the sale or past its window (E4), a line that carries no credit (E1) |
| 3 | System | Splits each amount, stores the note with its due date, its lines and its round, audits `sale_note.request`, answers `201` with the note |

#### Error Flows

**E1: Invalid body** [api] `VALIDATION_FAILED` (400): `reasonKind` not `ERROR` or `AJUSTE`, no reason, a date after today, 0 or more than 50 lines, an amount out of range, a repeated sale line, a line that is not the sale's or carries no credit, an unknown field. **E2: No permission** `AUTH_FORBIDDEN` (403). **E3: The sale takes no debit note** [api] `SAL_SALE_NOTE_NOT_ALLOWED` (409) with `params.reason`: `FINAL_CONSUMER`, `ADVANCE`, `ASSET_SALE`, `ANNULLED`, `REJECTED`, `NOT_CERTIFIED` (BR-SAL-041). **E4: Window** [api] `SAL_SALE_NOTE_WINDOW_CLOSED` (409) (BR-TAX-003).

#### API Endpoint

`POST /api/v1/sale-notes/debit`: `@RequiresPermission("sale_note.create")`, `Idempotency-Key`; body `SaleDebitNoteRequest`; answers `201` `SaleNoteResponse` with `ETag`.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `SAL_SALE_NOTE_NOT_ALLOWED` (409), `SAL_SALE_NOTE_WINDOW_CLOSED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-037-01 | A debit note requested | A certified credit sale | A body with one line | `201`, `PENDIENTE`, type `NDV`, `NINGUNO`, `dueDate` = date + the customer's credit days, split at the sale's rate | No entry, balance unchanged, audit `sale_note.request` | api |
| TC-SAL-037-02 | The body and the sale | Several sales | Bad reason kind, no reason, a future date, no lines, a zero amount, a repeated line, a form field, a line of another sale; the consumer final's sale; a voided sale; no permission | `400` field by field; `409 SAL_SALE_NOTE_NOT_ALLOWED` `FINAL_CONSUMER`, `ANNULLED`; `403` | No note created; a credit note refuses `AJUSTE` and `NINGUNO` | api |
| TC-SAL-037-03 | The sale with a debit note | An authorised debit note | The sale's void | `409 SAL_HAS_NOTES` | | api |
| TC-SAL-037-10 | The database keeps its shape | A pending debit note | Owner SQL, the guard off: a form other than `NINGUNO`, a credit note's reason, a due date before the note or none; an application on a note not authorised or above its total | Refused with `sale_note_debit_shape_ck` and `sale_note_holds`' texts | | api (database) |
| TC-SAL-037-11 | The database keeps the sale, the lines and the accounts | A pending debit note and an authorised credit note | Owner SQL: the sale's customer turned into the consumer final; an authorisation with another receivable account; a receipt applied to a credit note; a charged line with no credit | Each refused with `sale_note_insert_check`'s, `sale_note_guard`'s, `sale_note_holds`' and `sale_note_lines_agree`'s text | | api (database) |
| TC-SAL-037-20 | On screen: request and authorise | A credit sale | The sale's "Crear nota de débito"; no amount, then Q50.00; another person authorises | The form names the sale and has no refund form; refused with no amount; the note waits "Por autorizar", then "Certificada" with "Vence el" | The e2e ends with the note waiting and withdrawn or rejected, so the sale is voidable | e2e |
| TC-SAL-037-21 | On screen: the list's new debit note | A seller | The list filtered by type NDV, "Nueva nota de débito" | The form opens with no sale chosen | | e2e |
| TC-SAL-038-34 | A debit note is authorised only on a live, certified sale (E5) | A pending debit note on a sale voided meanwhile; a live sale's note | Authorise; owner SQL: the clause called, a sale made not certified, the trigger function's text naming the clause | `409 NOT_ALLOWED` `ANNULLED`, the note pending; the database's clause text on each | The note's status, the clause's text | api |
| TC-SAL-038-33 | The certifier's answers for a debit note | A credit sale | The certifier rejecting; down then up; refusing the cancellation | `ANULADA` / `RECHAZADO` with the entry voided and `stockKept` false; `CERTIFICADO` by the worker; the note standing after a refusal | The customer's balance as before; no drift | api |
| TC-SAL-012-20 | A cheque on a debit note is returned and the return voided | An authorised debit note and a cheque of part | The return; the return's void | The balance given back, then taken again; no drift; the note not cancellable while the receipt stands | | api |

### UC-SAL-038: Authorise a sale's note

**Goal:** A second person (never the requester) authorises a pending note: the note posts, the sale's balance falls and the note is certified.

**Description:** Designed with slice 15d, built in stage 2. In one transaction the system locks the sale then the customer, reads again what the sale and its collections left (E4, E5), posts the note's entry type `VE` dated by BR-JRN-018 (the base debited to `SALES_RETURNS`, the IVA to `VAT_DEBIT`, the total credited to the sale's receivable account, BR-SAL-038) and approves its one-step round. After the commit it asks the certifier for the NCRE once (the note row is its own queue, retried by the certification worker); an answer certifies it and sets its `bookDate` (ADR-0023); a rejection cancels it by the system and reverses its entry (BR-SAL-043); no answer leaves the DTE pending and holds the month (BR-PER-005).

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.authorize` (not the requester) |
| Trigger | The note's page |

**Preconditions:** Permission `sale_note.authorize`; the note `PENDIENTE` at the version of `If-Match`; an open period holds its date.

**Postconditions (Success):** The note `AUTORIZADA` with its entry; the sale's balance and the customer's lowered by the total; `fel.status` `CERTIFICADO` (or `PENDIENTE`); audit `sale_note.authorize` (critical) and `sale_note.certify`.

**Rules:** BR-SAL-002, BR-SAL-038, BR-SAL-040, BR-APR-002, BR-JRN-016

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/{id}/authorize` with `If-Match` |
| 2 | System | Locks the sale and the customer, rereads the sale, its notes and balance; since stage 3 puts the goods of each returned line back into the branch's stock (`StockEntries.saleNoteReturn`, the products locked in id order, one `DEVOLUCION_VENTA` per line at the cost its sale line's own exit left with, dated the business day of the authorisation); posts the entry and, when the returns have value, the COST entry (the inventory accounts debited and the cost accounts credited, as the sale's own cost entry named them); approves the round and writes the decision |
| 3 | System | After the commit, asks the certifier; a certification is recorded in its own transaction |
| 4 | System | Answers `200` with the note (its `ETag` the version after the DTE's answer) |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403). **E2: Stale version** `VERSION_CONFLICT` (412). **E3: The requester** `APR_SEGREGATION_OF_DUTIES` (422, BR-APR-002; a holder of both codes included).

**E4: The note is decided** [api] `SAL_SALE_NOTE_STATUS_INVALID` (409) with `params.status`.

**E5: What the sale left** [api] the sale was voided meanwhile: `SAL_SALE_NOTE_NOT_ALLOWED` (409); a receipt took the balance: `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` `ABOVE_BALANCE` (422, `available`). A debit note's sale is also proved live and certified by the database at the authorisation (`sale_note_debit_sale_live`, TC-SAL-038-34).

**E6: The certifier rejects**: the note is cancelled by the system with `fel.status` `RECHAZADO`, its entries reversed, the returned goods out of stock again and the balance given back (still `200`); when the goods were sold meanwhile the stock refuses (`INV_INSUFFICIENT_STOCK`, `INV_RETURN_STOCK_VALUE` or `INV_MOVEMENT_BEFORE_LAST`) and the worker ends the note in a new transaction as `ANULADA` / `RECHAZADO` with `stockKept` true: its main entry reversed and the balance given back, the returned stock and its cost entry left standing, the returned quantities still counted against the sale's lines (BR-SAL-043 terminal outcome, provisional; a cancellation asked by a person is refused first with `fel.cancelRefusalCode` `STOCK_SOLD`).

**E7: The stock refuses the return** [api] `INV_MOVEMENT_BEFORE_LAST` (409) when the product's last movement at the branch is later than the day of the authorisation (the clock of the authorisation never is, so only a movement dated later by hand).

**A1: A debit note** (slice 15d stage 5, UC-SAL-037, BR-SAL-041) [api] The authorisation of an `NDV` posts its `VE` entry: line 1 debits the total to the customer's own receivables account, else the RECEIVABLES role's, with the note's dimensions; one credit per note line copies the account and the four dimensions of the sale's credit line for that sale line (the sale's debit lines first, then one credit per line with a base, in line order); the IVA is credited to `VAT_DEBIT`. No goods move, no cost entry and no returns account. The customer's balance rises by the total (a receivable document of its own: the sale's own balance is unchanged). The certifier receives an `NDEB`; a rejection or a cancellation cancels the note, reverses its entry and gives the balance back; **its cancellation is refused while a posted receipt applies to it** (`SAL_HAS_COLLECTIONS` 409). The database proves the entry (`sale_note_debit_agrees`) and the note's receipts (`sale_note_holds`).

#### API Endpoint

`POST /api/v1/sale-notes/{id}/authorize`: synchronous; `@RequiresPermission("sale_note.authorize")`; `If-Match`.

**Error codes:** `AUTH_FORBIDDEN` (403), `VERSION_CONFLICT` (412), `APR_SEGREGATION_OF_DUTIES` (422), `SAL_SALE_NOTE_STATUS_INVALID` (409), `SAL_SALE_NOTE_NOT_ALLOWED` (409), `SAL_SALE_NOTE_REFUND_NOT_ALLOWED` (422), `INV_MOVEMENT_BEFORE_LAST` (409), `INV_PRODUCT_KIND_CHANGED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-038-01 | Authorising posts, lowers the balance and certifies | A pending note of Q500.00 | The authoriser | `200`, `AUTORIZADA`, `CERTIFICADO` | The entry's three lines; the sale's and the customer's balance down by Q500.00; no drift; the `bookDate`; `voidableUntil` the end of the month | api |
| TC-SAL-038-02 | Who and in which state (E1 to E4) | A pending note | The requester; version 0; no code; twice; the requester an administrator | `403`; `412`; `403`; `409 STATUS_INVALID`; `422 APR_SEGREGATION_OF_DUTIES` | | api |
| TC-SAL-038-03 | What the sale left (E5) | A note, then a receipt; a sale voided | Authorise | `422 ABOVE_BALANCE`; `409 NOT_ALLOWED` | The note stays pending | api |
| TC-SAL-038-04 | The certifier's answers (E6) | The certifier down; then up; then rejecting | Authorise | `PENDIENTE` then `CERTIFICADO` by the worker; `ANULADA` `RECHAZADO` | The entry voided, the balance given back | api |
| TC-SAL-038-05 | A waiting note holds its month | The certifier down | Authorise | The note counted by the month's close check | | api |
| TC-SAL-038-10 | The database keeps the decision | Owner SQL | An authorisation without its round, a retirement, a cancellation by the requester or the authoriser, a changed reason | Each refused with the check's text | | api (database) |
| TC-SAL-038-11 | The database keeps the entry and the balance | An authorised note | Owner SQL: an entry copied under another note; a sale's void while a note holds it | Each refused | | api (database) |
| TC-SAL-038-12 | On screen | A pending note | The authoriser authorises | The tag `Certificada` | | e2e (web stage) |
| TC-SAL-038-13 | A return puts the goods back at the cost they left at (stage 3, BR-SAL-039) | A credit sale of 3 units of a product; 200 units on hand | Three `DEVOLUCION` notes of 1 unit each, authorised one after the other | Each credit a share of the line's net, the last the line's rest; each note one `DEVOLUCION_VENTA` of the unit's value, dated the day of the authorisation; a COST entry of two lines (the inventory account debited, the cost account credited, the sale's own accounts) | The stock back to what it was; the balance lowered by each credit; no drift | api |
| TC-SAL-038-14 | Each line returns against its own exit; the annulment takes every unit | A sale with the same product on lines 1 and 3 and another product on line 2 | A return of line 3; then a total annulment | The return's source is the second exit of the product; the annulment's lines are the rest of lines 1 and 2; four cost lines | The stock of both products back; nothing left to credit | api |
| TC-SAL-038-15 | A note on services only | A service sale | A discount note, authorised | No stock movement, no COST entry | | api |
| TC-SAL-038-16 | The certifier's rejection | The simulated certifier rejecting | The authorisation of a return | The note `ANULADA` / `RECHAZADO` in the same transaction, the goods out again, both entries reversed | The stock as before | api |
| TC-SAL-038-30 | A debit note's authorisation (A1) | A pending debit note of Q100.00 on a Q1,000 credit sale | The authoriser; the requester | `200`, `AUTORIZADA`, `CERTIFICADO`; `403` | The entry's three lines (receivable debit, sales credit copied from the sale's, IVA credit), no cost entry, no stock movement, the customer's balance up by Q100.00, the sale's unchanged, no drift | api |
| TC-SAL-038-31 | A debit note is collected, aged and shown | An authorised debit note | A receipt on `saleNoteId` of part; above the balance; before it is authorised; the note's cancellation with the receipt standing, then after its void | Applied with its balance; `422 SAL_RECEIPT_ABOVE_BALANCE`; `409 SAL_SALE_NOT_COLLECTABLE`; `409 SAL_HAS_COLLECTIONS`, then `200` | The statement shows `DEBIT_NOTE` and its open document; no drift | api |
| TC-SAL-038-32 | The database keeps the debit note's entry | An authorised debit note | Owner SQL, the guard and the line guards off: a cost entry, an entry total changed, a sales credit moved to another account, an amount changed | Each refused by `sale_note_entry_agrees` with its text | | api (database) |
| TC-SAL-038-19 | A rejection after the goods were resold keeps the stock | A return authorised while the certifier is down; the shelf emptied; the certifier then rejecting | The worker runs | `ANULADA` / `RECHAZADO`, `stockKept` true; main entry voided, cost entry posted, balance restored, no month hold | The returned quantity still counted (a second return above the sold quantity refused `SAL_SALE_NOTE_RETURN_ABOVE_SOLD`); an amount-only note accepted | api |
| TC-SAL-041-08 | A cash refund's void puts the cash back | A cash refund at the till, certified | The note's void, then the worker | `ANULADA`, its entry `VOIDED`; the session's expected cash back to the float | | api |
| TC-SAL-041-07 | A cancellation after the goods were resold is refused first | An authorised and certified return; the shelf emptied | A void asked while the certifier is down, then the worker | The note stays `AUTORIZADA` / `CERTIFICADO` with `fel.cancelRefusalCode` `STOCK_SOLD` | No retry loop | api |
| TC-SAL-038-20 | The database: the flag is for a cancelled note | Owner SQL | `stock_kept` set on an authorised note; cleared on a cancelled one (guard); the flag off on a kept note with its returns standing | Each refused with the check's own text (`is not a change of BR-SAL-002`, `its returns are undone exactly when it is cancelled`); not broken apart: the flag on a note with no returns and `sale_note_stock_kept_ck` (shadowed by earlier checks) and the kept note's cost entry staying posted (a void needs its whole reversal, `journal_entry_void_ck`) | | api (database) |
| TC-SAL-038-17 | The database: a return is of its own exit | A goods sale with a return | Owner SQL: a return naming no exit or another kind, above the exit, of a voided sale; an undo of another quantity; the sale's `ANULACION_VENTA` while the return stands | Each refused with the check's text | | api (database) |
| TC-SAL-038-21 | The database keeps each refund form as it was proved | A cash refund | Owner SQL: the session, the bank, the form or the reference changed; `note_refunds` set on an open session | Each refused (`sale_note_refund_shape_ck`, `sale_note_refund_form_ck`, `sale_note_reference_ck`, the session's guard) | `cash_session_totals` counts the refund | api (database) |
| TC-SAL-038-22 | The authorisation proves a bank refund's account | A `BANCO` note pending; its bank account deactivated afterwards by the owner | Authorise | 400 `VALIDATION_FAILED`, `bankAccountId` `REFERENCE_INACTIVE`; the note stays `PENDIENTE`, no drift | BR-SAL-040 | api |
| TC-SAL-038-18 | The database: the returns agree with the note | An authorised return | Owner SQL: a line's quantity or the authorisation's day changed, an undo of an authorised note, the cost entry removed or its line's account changed, a cost entry on a valueless note, a movement of a pending note or of no note | Each refused by `sale_note_entry_agrees` or the movement's trigger with its text | | api (database) |

### UC-SAL-039: Reject a sale's note

**Goal:** The authoriser declines a pending note with a reason.

**Description:** Designed with slice 15d, built in stage 2. Rejects the note's round (one step) and sets the note `RECHAZADA` with the reason; nothing posts and the credit it held is free again.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.authorize` (not the requester) |
| Trigger | The note's page |

**Preconditions:** Permission `sale_note.authorize`; the note `PENDIENTE`.

**Postconditions (Success):** `RECHAZADA` with `rejectionReason`; audit `sale_note.reject`.

**Rules:** BR-SAL-002, BR-APR-002

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Rejects the round, writes the decision, answers `200` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403). **E2: A missing reason** `VALIDATION_FAILED` (400). **E3: The requester** `APR_SEGREGATION_OF_DUTIES` (422). **E4: Decided** `SAL_SALE_NOTE_STATUS_INVALID` (409). **E5: Stale** `VERSION_CONFLICT` (412).

#### API Endpoint

`POST /api/v1/sale-notes/{id}/reject`: `@RequiresPermission("sale_note.authorize")`; `If-Match`.

**Error codes:** `AUTH_FORBIDDEN` (403), `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `SAL_SALE_NOTE_STATUS_INVALID` (409), `VERSION_CONFLICT` (412).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-039-01 | A note rejected | A pending note | The requester; an administrator who requested; an empty reason; the authoriser | `403`; `422`; `400`; `200` `RECHAZADA` | No entry | api |

### UC-SAL-040: Withdraw a sale's note

**Goal:** The requester takes back a note nobody has decided.

**Description:** Designed with slice 15d, built in stage 2. Withdraws the round (ADR-0017 amendment 5, extended to `SALE_NOTE` by amendment 16) and sets the note `RETIRADA`.

| Field | Value |
|---|---|
| Primary Actor | The requester, holder of `sale_note.create` |
| Trigger | The note's page |

**Preconditions:** The note `PENDIENTE`; the actor requested it.

**Postconditions (Success):** `RETIRADA`; audit `sale_note.withdraw`.

**Rules:** BR-SAL-002

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/{id}/withdraw` with `If-Match` |
| 2 | System | Withdraws the round, writes the decision, answers `200` |

#### Error Flows

**E1: Not its requester, or no permission** `AUTH_FORBIDDEN` (403). **E2: Decided** `SAL_SALE_NOTE_STATUS_INVALID` (409). **E3: Stale** `VERSION_CONFLICT` (412).

#### API Endpoint

`POST /api/v1/sale-notes/{id}/withdraw`: `@RequiresPermission("sale_note.create")`; `If-Match`.

**Error codes:** `AUTH_FORBIDDEN` (403), `SAL_SALE_NOTE_STATUS_INVALID` (409), `VERSION_CONFLICT` (412).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-040-01 | The requester withdraws | A pending note | An authoriser; an administrator who did not request it; the requester; then authorise | `403`; `403`; `200` `RETIRADA`; `409` | The credit is free again | api |

### UC-SAL-041: Cancel a sale's note within its month

**Goal:** Someone other than the note's requester and authoriser cancels an authorised note by the end of its own month (a-12), the certifier cancelling the DTE and the entry reversed.

**Description:** Designed with slice 15d, built in stage 2. The cancellation is asked in one transaction (`fel.status` `ANULACION_PENDIENTE`, the reason kept) and answered by the certifier after the commit: cancelled, the note is `ANULADA` and its entry reversed (dated by BR-JRN-019) and the sale's balance given back; refused, the note stands with the certifier's code. A note whose DTE is still pending is cancelled by the certifier's rejection, not here.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale.void` who neither requested nor authorised the note |
| Trigger | The note's page |

**Preconditions:** Permission `sale.void`; the note `AUTORIZADA` and `CERTIFICADO`, within its month (E4).

**Postconditions (Success):** The note `ANULADA`, `fel.status` `ANULADO`, its entry voided; audit `sale_note.void_request` and `sale_note.void`.

**Rules:** BR-SAL-043, BR-APR-007, BR-JRN-019

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Takes the sale's lock, checks the goods the note returned can go out again (`StockEntries.saleNoteReturnVoidable`, the products locked first: `INV_INSUFFICIENT_STOCK` when they were sold since, `INV_RETURN_STOCK_VALUE`), marks the cancellation requested, answers after asking the certifier |
| 3 | System | On the certifier's answer takes the returned goods out of stock again (`ANULACION_DEVOLUCION_VENTA`, at the return's value, dated today), reverses the note's entries (the credit and the cost) and writes `ANULADA` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403). **E2: Stale** `VERSION_CONFLICT` (412). **E3: The requester or the authoriser** `JRN_VOID_BY_AUTHOR` (422, BR-APR-007). **E4: After its month** [api] `SAL_VOID_WINDOW_CLOSED` (422, `params.until`). **E5: Not authorised, or already cancelled** `SAL_SALE_NOTE_STATUS_INVALID` (409). **E6: The certifier refuses**: the note stands (`200`, `fel.cancelRefusalCode`). **E7: The returned goods were sold since** (BR-SAL-043 terminal outcome): refused before the certifier is asked, the note stands (`200`, `fel.cancelRefusalCode` `STOCK_SOLD`); when the certifier's own cancellation arrives after that, the worker ends the note `ANULADA` / `ANULADO` with `stockKept` true, as UC-SAL-038 E6 does for a rejection. **E8: A debit note a receipt applies to** (slice 15d stage 5, BR-SAL-041) [api] `SAL_HAS_COLLECTIONS` (409, `params.balance`, `params.total`): an `NDV` with a posted receipt applied is not cancelled until the receipt is voided; the certifier is not asked.

#### API Endpoint

`POST /api/v1/sale-notes/{id}/void`: `@RequiresPermission("sale.void")`; `If-Match`.

**Error codes:** `AUTH_FORBIDDEN` (403), `VERSION_CONFLICT` (412), `JRN_VOID_BY_AUTHOR` (422), `SAL_VOID_WINDOW_CLOSED` (422), `SAL_SALE_NOTE_STATUS_INVALID` (409), `INV_INSUFFICIENT_STOCK` (422), `INV_RETURN_STOCK_VALUE` (422), `INV_MOVEMENT_BEFORE_LAST` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-041-01 | Cancelled within its month | An authorised note | A third person | `200` `ANULADA` `ANULADO` | The entry voided, the balance given back, no drift; a second cancellation `409`; the credit free again | api |
| TC-SAL-041-02 | The certifier refuses; the author's bar (E3, E6) | An authorised note | The requester; the authoriser; the certifier refusing | `422`; `403`; `200` with the code, the note standing | The entry still posted; cancelled once the certifier answers | api |
| TC-SAL-041-03 | After its month (E4) | An authorised note, the clock 40 days on | The cancellation | `422 SAL_VOID_WINDOW_CLOSED` | The note stands | api |
| TC-SAL-041-04 | A cancelled note takes its goods out again (stage 3, BR-SAL-043) | An authorised return, certified | The cancellation by another person | `ANULACION_DEVOLUCION_VENTA` at the return's value; both entries reversed | The stock as before the return; its quantity free for a new note | api |
| TC-SAL-041-05 | Goods sold since stay (E: `INV_INSUFFICIENT_STOCK`) | The same, then the shelf emptied by another sale | The cancellation | `422 INV_INSUFFICIENT_STOCK`, checked at the request | The note, its entries and its movements as they were | api |
| TC-SAL-041-06 | A note's returned goods and a purchase's void (BR-INV-012) | A purchase of a product, a sale after it, a return of the sale's goods by a note | The purchase's void; then the note cancelled, the sale voided and the purchase's void again | `409 PAY_STOCK_MOVED` while the return stands; `200` once every movement after the purchase is undone | The stock as before the purchase | api |
| TC-SAL-004-18 | A sale with a live note is not voided | An authorised note | The sale's void; the note cancelled; the sale's void | `409 SAL_HAS_COLLECTIONS`; `200`; `200` | | api |
| TC-SAL-004-19 | A note that kept its goods holds the sale (E20) | A credit sale, a return authorised, the goods sold again, the certifier rejecting the note | The sale's void | `409 SAL_HAS_NOTES` with `params.notes` | The sale stays `CERTIFICADO`; the certifier is not asked | api |

### Revision, slice 15c (2026-12-12): a receipt applies to receivable documents

A customer's receivable documents are its credit sales and, since slice 15c, its posted cargos (UC-SAL-029, BR-SAL-036). What changes in the existing use cases, behaviour of a receipt on a sale unchanged:

- **UC-SAL-009** (record a receipt): an application names `saleId` or `customerNoteId`, exactly one (`VALIDATION_FAILED`, `REQUIRED` or `NOT_UNIQUE` on the line), each document once; a cargo must be `CONTABILIZADA`, the customer's and dated on or before the receipt (`SAL_CUSTOMER_NOTE_STATUS_INVALID` with `line` and `note`); its balance is read under its lock (`SAL_RECEIPT_ABOVE_BALANCE` with `note`); an IVA withholding is refused on a cargo (`VALIDATION_FAILED`, `OUT_OF_RANGE`). The credit line copies the cargo's receivable line (its account and dimensions). Lock order: the sales in id order, then the cargos in id order, then the customer.
- **UC-SAL-010** and **UC-SAL-012** (voids): the same locks; the void of a return re-checks a cargo as collectable with its balance.
- **UC-SAL-011** (record a returned cheque): the return's lines describe the cargo ("Cheque devuelto, nota NRC-…"); "Cargar comisión al cliente" (UC-SAL-029 A1) is the web's action on a returned receipt.
- **UC-SAL-006** (the aging) and **UC-SAL-025** (the statement of account): a posted cargo is a document with its due date and the days past it; the six buckets, the totals and the customer's balance count it; the aging's `saleCount` counts documents; the statement's movements add the cargo (`NOTE_CARGO`), an abono (`NOTE_ABONO`) and their voids, and an open document's `documentType` is `SALE` or `CUSTOMER_NOTE`.
- **UC-CLI-002**, **UC-CLI-008**: the customer's balance, the stop's refusal while it owes and the customer's page count a cargo (BR-CLI-005, BR-CLI-009).
- **Sale void** (UC-SAL-004): refused with `SAL_HAS_COLLECTIONS` while a posted abono applies to the sale, as for a receipt; the database backs it (`sale_note_applications_tg`).
- **The cash-flow plan's expected collections** (the projection) subtract a posted abono from a sale's expected collection; a cargo is not part of the projection (a later slice).
- **UC-REP-004** ("Por atender"): the line "Notas de cliente por aprobar" is not built with the backend (it waits for the note's screens).

### Revision, slice 15d stage 5 (2026-12-12): a receipt applies to a debit note

A sale's debit note (`NDV`, UC-SAL-037, BR-SAL-041) is a receivable document of its own, like a cargo (decided under the standing decision of 2026-12-11 and by the user on 2026-12-12, conflict #38). What changes in the existing use cases, behaviour of a receipt on a sale or a cargo unchanged:

- **UC-SAL-009** (record a receipt): an application names `saleId`, `customerNoteId` or `saleNoteId`, exactly one (`VALIDATION_FAILED`, `REQUIRED` or `NOT_UNIQUE` on the line), each document once; a debit note must be `AUTORIZADA` and `CERTIFICADO`, the customer's and dated on or before the receipt (`SAL_SALE_NOT_COLLECTABLE` with `line`), and its balance is read under its lock (`SAL_RECEIPT_ABOVE_BALANCE`); an IVA withholding is refused on it (`VALIDATION_FAILED`, `OUT_OF_RANGE`). The answer's `debitApplications` carry the note (`id`, `number`, `balance`) and the amount. The credit line copies line 1 (the receivable debit) of the note's entry. Lock order: the debit notes in id order, then the sales in id order, then the cargos in id order, then the customer (an authorisation locks the note before its sale, never the other way).
- **UC-SAL-010**, **UC-SAL-011** and **UC-SAL-012** (voids and the cheque return): the same locks; the return's void re-checks a debit note as collectable with its balance.
- **UC-SAL-006** (the aging) and **UC-SAL-025** (the statement of account): an authorised debit note is a document with its due date (its date plus the customer's credit days) and the days past it, in the six buckets, the totals and the customer's balance; the statement adds its charge (`DEBIT_NOTE`, on its date) and its cancellation (`DEBIT_NOTE_VOID`), and an open document's `documentType` is also `DEBIT_NOTE`.
- **UC-SAL-004** (a sale's void): refused with `SAL_HAS_NOTES` while an authorised debit note stands (as for a credit note).
- **The sales book** (UC-REP-001's sibling, UC-FIN sales book): a debit note is a row of DTE type `NDEB`, its sign positive; a credit note's is `NCRE`, negative.
- **Margins** (UC-REP-020, UC-REP-021): a debit note's base counts as a negative credit, raising the sales base of its lines.
- **Not built**: the cash-flow plan's expected collections do not include a debit note's receivable (treasury's api enum would change).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-SAL-001..013 (UC-SAL-011 also with `bank.read` and `bank.reconcile`), UC-SAL-020..026 (UC-SAL-025 also with `receipt.read`), UC-SAL-046..048 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-SAL-001..013, UC-SAL-020..026, UC-SAL-046..048 |
| `CSRF_TOKEN_INVALID` | 403 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-048 |
| `FIN_EXPORT_TOO_LARGE` | 422 | UC-SAL-005 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-011 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-011 |
| `INV_INSUFFICIENT_STOCK` | 422 | UC-SAL-003 |
| `INV_MOVEMENT_BEFORE_LAST` | 409 | UC-SAL-003, UC-SAL-004 |
| `INV_PRODUCT_KIND_CHANGED` | 409 | UC-SAL-003 (E19, since slice 12a stage 2b) |
| `INV_PRODUCT_NOT_FOR_SALE` | 422 | UC-SAL-003 (E20, revision 12a-2, built 2026-12-03) |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-SAL-003, UC-SAL-009, UC-SAL-011 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-SAL-003 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-SAL-003, UC-SAL-009, UC-SAL-011 |
| `JRN_PERIOD_CLOSED` | 409 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011, UC-SAL-012 |
| `JRN_PERIOD_MISSING` | 409 | UC-SAL-003, UC-SAL-009, UC-SAL-011 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-SAL-004, UC-SAL-010 (BR-APR-007); UC-SAL-012 (`RECEIPT_RETURN`, 10a-2) |
| `TRE_ENTRY_RECONCILED` | 409 | UC-SAL-004, UC-SAL-010 (BR-TRE-013, raised by treasury through `ledger.api.EntryVoidHolds`; built with 10a); UC-SAL-012 (10a-2) |
| `TRE_LINE_AMOUNT_MISMATCH` | 422 | UC-SAL-011 (10a-2, raised by treasury) |
| `TRE_LINE_STATUS_INVALID` | 409 | UC-SAL-011 (10a-2, raised by treasury) |
| `TRE_STATEMENT_PREVIOUS_OPEN` | 409 | UC-SAL-011 (10a-2) |
| `TRE_STATEMENT_STATUS_INVALID` | 409 | UC-SAL-011 (10a-2) |
| `PAGE_SIZE_INVALID` | 400 | UC-SAL-001, UC-SAL-005, UC-SAL-006, UC-SAL-007, UC-SAL-013, UC-SAL-046, UC-SAL-047 |
| `POS_SESSION_REQUIRED` | 409 | UC-SAL-003, UC-SAL-009 (7d, built; BR-POS-004) |
| `QUERY_PARAM_INVALID` | 400 | UC-SAL-001, UC-SAL-005, UC-SAL-006, UC-SAL-007, UC-SAL-013, UC-SAL-020, UC-SAL-025, UC-SAL-026, UC-SAL-046, UC-SAL-047 |
| `RESOURCE_NOT_FOUND` | 404 | UC-SAL-002, UC-SAL-004, UC-SAL-008, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-021, UC-SAL-023, UC-SAL-024, UC-SAL-025, UC-SAL-046, UC-SAL-048 |
| `SAL_ADVANCE_ABOVE_BALANCE` | 422 | UC-SAL-003 (E29, 14f) |
| `SAL_ADVANCE_APPLIED` | 409 | UC-SAL-004 (E19, 14f) |
| `SAL_ADVANCE_NOT_APPLICABLE` | 422 | UC-SAL-003 (E30, 14f) |
| `SAL_CERTIFIER_NOT_CONFIGURED` | 503 | UC-SAL-003, UC-SAL-004 |
| `SAL_FEL_ISSUER_INCOMPLETE` | 409 | UC-SAL-003 (E31, 23e) |
| `SAL_CONTRACT_NOT_IN_FORCE` | 422 | UC-SAL-003 (E28, 21b, designed) |
| `SAL_PAYROLL_PLAN_INVALID` | 422 | UC-SAL-048 (20f, designed) |
| `SAL_SALE_HAS_PAYROLL_DEDUCTION` | 409 | UC-SAL-004 (E18, 20f, designed) |
| `SAL_COSIGNATURE_INVALID` | 422 | UC-SAL-003 (E22, 12d) |
| `SAL_CREDIT_LIMIT_EXCEEDED` | 422 | UC-SAL-003 |
| `SAL_CREDIT_NOT_ALLOWED` | 422 | UC-SAL-003 |
| `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` | 422 | UC-SAL-003 |
| `SAL_CUSTOMER_NOT_ACTIVE` | 422 | UC-SAL-003 |
| `SAL_EXEMPTION_EXPIRED` | 422 | UC-SAL-003 |
| `SAL_FEL_CANCEL_REFUSED` | 422 | UC-SAL-004 |
| `SAL_FEL_PENDING` | 409 | UC-SAL-004 |
| `SAL_FINAL_CONSUMER_LIMIT` | 422 | UC-SAL-003 |
| `SAL_HAS_COLLECTIONS` | 409 | UC-SAL-004 (live with 7b-2) |
| `SAL_LIST_PRICE_CHANGED` | 409 | UC-SAL-003 (E23, 12d) |
| `SAL_PRICE_COSIGNATURE_REQUIRED` | 422 | UC-SAL-003 (E21, 12d) |
| `SAL_RECEIPT_ABOVE_BALANCE` | 422 | UC-SAL-009; UC-SAL-012 (10a-2) |
| `SAL_RECEIPT_STATUS_INVALID` | 409 | UC-SAL-010; UC-SAL-011, UC-SAL-012 (10a-2, `DEVUELTO`, `CONTABILIZADO`) |
| `SAL_QUOTE_CUSTOMER_MISMATCH` | 422 | UC-SAL-003 (revision 15a) |
| `SAL_QUOTE_STATUS_INVALID` | 409 | UC-SAL-003 (revision 15a), UC-SAL-023, UC-SAL-024 |
| `SAL_RECEIPT_UNAPPLIED` | 422 | UC-SAL-009 |
| `SAL_RETURN_NOT_CHEQUE` | 422 | UC-SAL-011 (10a-2, backend built 2026-11-27) |
| `SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED` | 422 | UC-SAL-029, UC-SAL-030 (15c) |
| `SAL_CUSTOMER_NOTE_ABOVE_BALANCE` | 422 | UC-SAL-029, UC-SAL-030 (15c) |
| `SAL_CUSTOMER_NOTE_APPLIED` | 409 | UC-SAL-033 (15c) |
| `SAL_CUSTOMER_NOTE_FEE_HELD` | 409 | UC-SAL-012 (E13), UC-TRE-008 (E10) (15c) |
| `SAL_CUSTOMER_NOTE_FINAL_CONSUMER` | 422 | UC-SAL-029 (15c) |
| `SAL_CUSTOMER_NOTE_STATUS_INVALID` | 409 | UC-SAL-029..033, UC-SAL-009, UC-SAL-012 (15c) |
| `SAL_FEE_MOVEMENT_INVALID` | 422 | UC-SAL-029 (15c) |
| `SAL_SALE_NOT_COLLECTABLE` | 409 | UC-SAL-009; UC-SAL-012 (10a-2) |
| `SAL_STATUS_INVALID` | 409 | UC-SAL-004, UC-SAL-048 (20f) |
| `SAL_SYSTEM_ACCOUNT_MISSING` | 422 | UC-SAL-003, UC-SAL-009 (`CASH`) |
| `SAL_VOID_WINDOW_CLOSED` | 422 | UC-SAL-004 |
| `SERVICE_UNAVAILABLE` | 503 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011, UC-SAL-012 |
| `SORT_FIELD_INVALID` | 400 | UC-SAL-001, UC-SAL-006, UC-SAL-007, UC-SAL-013, UC-SAL-020, UC-SAL-026, UC-SAL-046, UC-SAL-047 |
| `VALIDATION_FAILED` | 400 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-022, UC-SAL-023, UC-SAL-024, UC-SAL-048 |
| `VERSION_CONFLICT` | 412 | UC-SAL-004, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-023, UC-SAL-024, UC-SAL-048 |
| `VERSION_REQUIRED` | 428 | UC-SAL-004, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-023, UC-SAL-024, UC-SAL-048 |

`PER_DOCUMENTS_PENDING` (409) is raised by UC-PER-003 (E7, 7b-1), asked of this module. `CLI_HAS_BALANCE` (409) is raised by UC-CLI-008 (E5), asked of this module's `CustomerHolds`; `JRN_ENTRY_BELONGS_TO_DOCUMENT` (409) by UC-JRN-004 for a sale's, a receipt's or (10a-2) a return's entry (TC-SAL-011-15).

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE` (7b-2: a sale named twice in a receipt), `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added: a bank account in another currency is `REFERENCE_NOT_ALLOWED` on `receivedIn.bankAccountId`, a discount above the subtotal `OUT_OF_RANGE` with `params.max`, a sale date beyond the certifier's tolerance `OUT_OF_RANGE` with `params.min`.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `sale.read` | UC-SAL-001, UC-SAL-002, UC-SAL-006 (7b-2), UC-SAL-020, UC-SAL-021 (15a), UC-SAL-025 (15a, with `receipt.read`), UC-SAL-026 (14f), UC-SAL-046 (21b), UC-SAL-047 (20f); the receivables balances on the customer screens (UC-CLI-001, UC-CLI-002, 7b-1) | `ADMIN`, `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`; from 7d `CAJERO` |
| `sale.create` | UC-SAL-003, UC-SAL-022, UC-SAL-023, UC-SAL-024 (15a: quotes, the approved list) | `ADMIN`, `VENTAS_AUX`, `CONTADOR`; from 7d `CAJERO`; a cash sale in Caja, by card or mixed also needs an open cash session (`cash.operate`, BR-POS-004) |
| `sale.void` | UC-SAL-004 (new with 7b-1) | `ADMIN`, `FIN_GER` |
| `report.read` | UC-SAL-005 | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `receipt.read` | UC-SAL-007, UC-SAL-008 (new with 7b-2); UC-SAL-025 (15a, with `sale.read`); a sale's `receipts` (UC-SAL-002) and the customer's receipts (UC-CLI-002) | `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR`; from 7d `CAJERO` |
| `receipt.create` | UC-SAL-009 (new with 7b-2); a bank form needs `bank.read` too; from 7d a cash receipt needs an open cash session (`cash.operate`, BR-POS-004; `TESORERIA` holds it, the user's decision 2026-11-26) | `ADMIN`, `TESORERIA`, `CONTADOR`; from 7d `CAJERO` |
| `receipt.void` | UC-SAL-010 (new with 7b-2); UC-SAL-012 (10a-2, never the return's author) | `ADMIN`, `FIN_GER` |
| `price_override.approve` | UC-AUTH-015's purposes `PRICE_OVERRIDE` and `SALE_DISCOUNT` (the co-signer's code, new with slice 12d); consumed by UC-SAL-003 | `ADMIN`, `FIN_GER`, `SUPERVISOR_TIENDA` (since slice 15b, D8; `COM_GER` until then) |
| `price_override.read` | UC-SAL-013 (new with slice 12d) | `ADMIN`, `FIN_GER`, `AUDITOR`, `COM_GER`, `SUPERVISOR_TIENDA` (slice 15b) |
| `receipt.return` | UC-SAL-011 (new with 10a-2, declared and seeded with its backend, 2026-11-27); from a statement line also `bank.read` and `bank.reconcile` | `ADMIN`, `TESORERIA`, `FIN_GER` |
| `customer.approve` | UC-SAL-048 (20f, designed): an associate's instalment plan | `ADMIN`, `COM_GER` |
| `customer_note.create` | UC-SAL-029, UC-SAL-032 (15c) | `ADMIN`, `CONTADOR`, `TESORERIA` |
| `customer_note.approve` | UC-SAL-030, UC-SAL-031, UC-SAL-033 (15c) | `ADMIN`, `CONTADOR`, `FIN_GER` |

`sale.review` and `sale.approve` are not used: a sale needs no approval (`PERMISSIONS.md`).

Since slice 15c, entity type `customer_note`: `customer_note.request` (INFO), `customer_note.approve` (CRITICAL), `customer_note.reject` (WARNING), `customer_note.withdraw` (INFO), `customer_note.void` (CRITICAL); the receipts' and returns' entries list the cargos they apply to.

Audit actions written by this module, entity type `sale`:

- `sale.issue`, `sale.certify` (INFO);
- `sale.reject` (WARNING), `sale.void_request` (WARNING), `sale.void_refused` (WARNING);
- `sale.void` (CRITICAL, BR-AUD-002);
- since 20f (designed) `sale.payroll_plan` (INFO, the plan before and after, UC-SAL-048); since 21b `sale.issue` carries `contractId` and, for a pre-invoice's sale, `billBillId`.

Since slice 12d, `sale.issue` carries `discountKind`, `associateRate` and `cosignedLines`; the co-signatures themselves are audited by `auth` (`auth.cosign`, `auth.cosign_failed`, `auth.cosign_alert`, UC-AUTH-015).

From 7b-2, entity type `receipt`: `receipt.record` and `receipt.void` (INFO, as the supplier payment's `supplier_payment.void`; BR-AUD-002 names no receipt event); since 10a-2 (built 2026-11-27), `receipt.return` and `receipt.return_void` (INFO, entity type `receipt`, the return's id in `after`), and treasury's `bank_match.create` for a return recorded from a line; and `report.export` (entity type `report`) for the aging's CSV (UC-SAL-006 A4).

The lines are summarised (the totals and the number of lines), never copied whole. The worker writes with actor type `system`. The ledger writes `journal_entry.post` and `journal_entry.void` for the entries (UC-JRN).
