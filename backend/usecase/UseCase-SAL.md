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
    - `dteCancellationDeadline(saleDate, finalConsumer)`: the cancellation deadline of a sale (BR-SAL-001, V344:R-76, R-76b): the last day of the following month, and for the consumer final of the sale's own month. A sale note has its own, the end of the note's month (BR-SAL-043). Its value is a **placeholder, not law**: Draft, until the accountant verifies it (`docs/domain/guatemala.md`, "Pending").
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
- **No void of a sale with receipts** (the sale's status guard of `sal_sale` replaced): a sale leaves `CERTIFICADO` for `ANULACION_PENDIENTE`, or becomes `ANULADA`, only while no `CONTABILIZADO` receipt applies to it (BR-SAL-009). The application refuses it first (UC-SAL-004 E6). (Since V344 T-REF stage 6 this refusal stands only for a rejection and for a receipt that withheld IVA: BR-SAL-009, `V20261225150000`.) With the gate above, a sale whose void is pending cannot take a receipt, so the reversal of a void needs no second look.
- **The receipt and its entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `receipt` and a sales-owned one on `journal_entry` (`journal_entry_receipt_tg`, `AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = 'RECEIPT')`), both calling one check (`receipt_entry_agrees`): a `CONTABILIZADO` receipt names a `POSTED` entry and an `ANULADO` one a `VOIDED` entry, each naming the receipt back; the entry is of type `IN`, dated the receipt date, of its amount, its reference the REC number, of `application_count` + 1 lines: line 1 the debit of the amount on `debit_account_id` with no dimension, and line n + 1 the credit of application n on the account and the four dimension values of line 1 of its sale's `MAIN` entry (the sale's `debit_account_id`, BR-SAL-014), compared with that entry line itself, as `supplier_payment_entry_agrees` compares with the invoice's credit line. So the entry cannot be voided from the journal alone (BR-JRN-014), and every credit the ledger exempts (BR-JRN-016) is proven a copy of the sale's debit.
- **The bank account** (BR-TRE-008): a receipt's bank account has `has_movements` and still names `debit_account_id` as its ledger account.
- **The customer's balance** (C-005): `customer_balance_write()` gains the receipt's branch: `AFTER INSERT` on `receipt` − amount, `AFTER UPDATE OF status` to `ANULADO` + amount, by delta under the customer's lock that every writer takes first. `customer_balance_drift()` is replaced to compare the stored balance with the live credit sales less the posted receipts. **Design note for the build:** no new `SECURITY DEFINER` function (the same `customer_balance_write()` follows one more table, as `supplier_balance_write()` did for the supplier payments); `db/CLAUDE.md`'s list of definers and `db/COUNTERS.md`'s row C-005 were updated with the migration (`V20261125120100__sal_receipt`).

**The cheque's confirmation** (V344 T-REF part 5a, BR-SAL-053; migration `sal_receipt_cheque_confirmation`): `receipt.funds_released_on`, `funds_confirmed_at`, `funds_confirmed_by`, all null or all set, only on a `CHEQUE`; `receipt_guard` lets a posted receipt go from unconfirmed to confirmed and back, and a voided return clears it. Index `receipt_cheque_waiting_idx` (UC-SAL-007 A2).

**Lock order** (the same for every writer of a receipt; it extends the sales' order above):

- Record (UC-SAL-009):
  1. The sales named, `FOR NO KEY UPDATE` in id order.
  2. The customer (`Customers.lock`, `FOR NO KEY UPDATE`), before anything that references it is inserted.
  - 2a. **7d** (built 2026-11-26): for `EFECTIVO`, the recorder's open cash session at the branch named, `FOR SHARE`.
  3. The bank account, for a bank form: `FOR NO KEY UPDATE` through `markUsed` on its first movement, else `FOR SHARE`.
  4. The `REC` counter.
  5. `Postings.post`: the accounts and dimensions shared, the period shared, the `IN` counter.
  6. The inserts of the receipt and its applications (the balance trigger writes `customer_balance` under the customer's lock).
- A cheque's confirmation and its removal (UC-SAL-068, UC-SAL-069, V344 T-REF part 5a): the receipt `FOR NO KEY UPDATE` → its sales in id order `FOR NO KEY UPDATE`. Nothing else: no entry, no balance, so no customer. Under a sale's lock the confirmed money of that sale cannot move (BR-SAL-053).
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

### A sale naming a contract (slice 21b) and the store-credit tables (slice 20f removed by V270 slice A3), designed 2026-12-11

| Table | Scope | Holds |
|---|---|---|
| `sale.contract_id`, `sale_line.contract_line_id` | the sale's columns (21b) | The customer's contract a sale names and the contract line each of its lines names (composite foreign keys to `customer_contract` and `customer_contract_line`, BR-BIL-012); frozen after the insert by `sale_guard`; `sale_lines_agree` keeps a line's contract line within the header's contract, and the header's contract the sale's customer's; `sale_cosignatures_agree` exempts a line naming its contract line at the rate in force on the sale's date. The batch billing's tables are `UseCase-BIL.md`'s |
| `sale_store_credit` | tenant, RLS (owner `sales`; V270 slice A1, built 2026-12-14); no delete or truncate | One row per `CREDITO` sale of a `SOCIO`, inserted with the sale (UC-SAL-003 A20, BR-SAL-046): `(tenant_id, sale_id)`, `customer_id`, `matrix_id` (the version stamped, null while the Souvenirs are pending or no version was in force), `groceries`, `souvenirs`, `other` (cents, adding to `sale.total`), `turn` (1, 2 or null), `instalments` (1 to 120, null while the Souvenirs are pending), `first_month` (the 1st of the month after the sale), `carried` (a column A1 built for a conversion that A3 does not do: A3 converts nothing and never sets it, it stays false), `version`. `sale_store_credit_guard`: the split and `first_month` never change; the matrix, the turn and the instalments are set once, while the Souvenirs are pending. Slice 20f's tables `sale_payroll_plan` and `sale_payroll_deduction` are dropped by V270 slice A3 (migration `V20261214570000__sal_drop_payroll_instalments`, which fails closed and deletes nothing: see "The drop of slice 20f" below); no 20f plan is created at a `SOCIO`'s credit sale any more |
| `store_credit_batch` | tenant, RLS (owner `sales`; V270 slice A2, designed 2026-12-14); no delete or truncate | One monthly batch to RR.HH. (BR-SAL-048): `month` (a 1st, unique per company), `status` `EMITIDA` then `APLICADA`, `emitted_by` and `emitted_at`, `total`, `line_count` and `associate_count` (what was sent, proved against the lines at commit), `reference` (the batch's one claim in the bank reference registry, BR-TRE-018, kind `TRANSFERENCIA`, document type `STORE_CREDIT_BATCH`), `pay_date`, `bank_account_id`, `received` (cents), `applied_by` and `applied_at`, `version`, the standard columns. `store_credit_batch_open_uq` (partial on `EMITIDA`: one unapplied batch a company); a trigger keeping each month after every earlier one; the check `applied_by <> emitted_by` (R-36); the guard lets `EMITIDA` become `APLICADA` once, with every application field set. No stored file: the workbook is rebuilt from the lines (UC-SAL-054) |
| `store_credit_batch_line` | tenant, RLS (owner `sales`; slice A2); insert-only with its batch | The snapshot sent: `(batch_id, line_no)`, `sale_id`, `customer_id`, `grp` (`AB` or `SO`), `instalment`, `of_instalments`, `due_month`, `scheduled`, `amount` (above 0: what was due of the line); no update, no delete, no insert after the batch. `line_no` follows the order customer code, sale date, sale id, group (AB first), instalment |
| `store_credit_return_row` | tenant, RLS (owner `sales`; slice A2) | `(batch_id, customer_id)`, `groceries` and `souvenirs` (cents, what RR.HH. returned for the associate, at least one above 0: an all-zero row is not stored), `created_by` and `created_at`; replaced whole while the batch is `EMITIDA`, frozen after (UC-SAL-055) |
| `store_credit_application` | tenant, RLS (owner `sales`; slice A2); written only at the application | `(batch_id, line_no, receipt_id)`, `amount` (cents): what each receipt collected of each line, kept as history if the receipt is voided (a line's applied amount counts only the applications of `CONTABILIZADO` receipts). A deferred agreement at commit: per receipt and sale the applications equal the receipt's `receipt_application`, and all of them add up to the batch's `received` |
| `receipt.store_credit_batch_id` | the receipt's column (slice A2) | Nullable foreign key to the batch; set only by the application (UC-SAL-056) on a `TRANSFERENCIA` receipt of an `APLICADA` batch; such a receipt claims no bank reference (UC-SAL-009 A8) |
| `sale_store_credit_reconciliation` | tenant, RLS (owner `sales`; slice A2); insert-only | A held invoice's reconciliation (UC-SAL-057, BR-SAL-047): `sale_id`, `kind` (`OUTSIDE_PAYMENT`, `CHANGED`, `OUT_OF_RANGE`, `THIRD_PURCHASE`), `groceries_outside`, `souvenirs_outside`, `instalments`, `fingerprint` (the outside movements of its class when it was made), `reason` (5 to 500), `created_by` and `created_at`; the latest one of the sale counts (its `fingerprint` covers the movements of both classes), the earlier ones are history |

What it adds to the modules around it: `sales` implements `payroll.api.AttendanceHolds` (`UseCase-BIL.md`) and its part of `partners.api.ContractReferences` (a sale or a pre-invoice naming a contract or a line, and a line's last billed period); it reads the contracts through `partners.api.CustomerContracts`. It no longer implements `payroll.api.StoreCreditDeductions`, which slice A3 removes together with slice 20f's deduction (BR-SAL-048: the associate's credit is collected by the monthly batch, not by the payroll run).

V270 slice A1: `sales` reads the company's matrix through `partners.api.StoreCreditMatrices` (`inForce()`, `byId(id)`; `partners.api.StoreCreditMatrices` is declared and implemented by `partners`, UC-CLI-026..030), without a lock: a version in force is never changed, only replaced, and a plan keeps the version stamped on it (BR-SAL-046, BR-CLI-020). A sale keeps its own lock order (the customer, then its rows) and takes no lock on the matrix.

V270 slice A2 (BR-SAL-047, BR-SAL-048, BR-SAL-049), as built after slice A3 (2026-12-15): **the batch is always on** (the switch `bba.sales.store-credit-batch.enabled` and its code `SAL_STORE_CREDIT_BATCH_OFF` are removed; the preview's `canEmit` follows only the preview's own conditions). No interim guard remains: a sale with no slice 20f row is a candidate of the batch's computation (`StoreCreditDue`) like any other, and payroll no longer recovers any sale (BR-SAL-048). **Lock order:** emission, the candidate sales `FOR SHARE` in id order, the batch's insert, then the plans' stamps (a conditional `UPDATE` by version); return, the batch `FOR NO KEY UPDATE` (the invoices are read, not locked); application, the batch `FOR NO KEY UPDATE`, then per associate in customer-code order the receipt's own order (UC-SAL-009's: the sales, the customer, the bank account, the `REC` counter, the posting), the reference's claim last; reconciliation, the plan row `FOR UPDATE`. **Audit events:** `store_credit_batch.emit`, `store_credit_batch.return`, `store_credit_batch.apply` and `sale_store_credit.reconcile`. `sales` offers no new `api` interface; the batch's reference claim names the document type `STORE_CREDIT_BATCH` of `ledger.api.DocumentType` (registered with the V270 registration) and goes through `treasury.api.BankReferences`.

**The drop of slice 20f** (V270 slice A3, designed 2026-12-15; BR-CLI-019, BR-SAL-046..049; the orchestrator's provisional calls are in `docs/decisions/register.md`, "T-AR A3 calls"): migration `V20261214570000__sal_drop_payroll_instalments` removes `sale_payroll_plan` and `sale_payroll_deduction` with their guards, triggers, functions and indexes (`payroll_receivable_copy`, `sale_payroll_deduction_agrees`, `sale_payroll_deduction_row_check`, the `sale_payroll_*_guard` and balance triggers), restates the functions that 20f's branch touched from their live text without it (`sale_receipts_hold`, `journal_entry_line_account_guard`, `customer_balance_write`, `customer_balance_drift`, `payroll_run_entry_agrees`) and `DESCUENTO_TIENDA` leaves payroll's concept check, `payroll_run_totals_agree` and `payroll_payment_agrees`. **It converts nothing and deletes nothing, and it fails closed:** it raises with the counts if `sale_payroll_plan` holds any row, if `sale_payroll_deduction` holds any row (live or released) or if any `payroll_run_line` has the concept `DESCUENTO_TIENDA`. Since every `SOCIO` credit sale got a default 20f plan (UC-SAL-003 A17, removed), a database that has `SOCIO` credit sales must be reset, or have those sales' plan rows handled by a person, before the migration can run; a database with none passes. A demo database that already holds the story's one plan row (`scripts/demo-data.py` wrote it before A3) is such a database: it is reset, then the rewritten story is loaded. There is no carry-over of 20f's instalments into Souvenirs instalments (`sale_store_credit.carried` is never set). After A3 payroll never deducts the store credit: RR.HH. receives the monthly batch (UC-SAL-053) and the return is applied as receipts (UC-SAL-056). Locks: a sale's void locks the sale then the customer as before and no longer reads deductions.

**Slice 15c (2026-12-12): the customer regularisation note** (owner `sales.rec`; BR-SAL-036, BR-SAL-037):

| Table | Scope | Holds |
|---|---|---|
| `customer_note` | tenant, RLS (owner `sales`) | `number` (`NRC-YYYY-NNNNNN`), `customer_id`, `kind` `CARGO`/`ABONO`, `note_date`, `due_date` (a cargo's, its own date), `branch_id` and the dimensions, `amount` (cents), `counter_account_id`, `receivable_account_id` (a posted cargo's), `reason`, `receipt_return_id` and `bank_movement_id` (the fee case, both or neither, one live cargo per return and per movement), `status` `PENDIENTE`, `CONTABILIZADA`, `RECHAZADA`, `RETIRADA`, `ANULADA`, `current_round_id`, `entry_id`, the void columns, `application_count`, the standard columns and `version`; no delete grant; `customer_note_guard` ties the status to the round and the entry |
| `customer_note_application` | tenant, RLS (owner `sales`) | An abono's 1 to 50 lines: `line_no`, `document_type` `SALE` or `CUSTOMER_NOTE`, the target sale or cargo, `amount` |
| `receipt_application` | the receipt's lines (reshaped) | `document_type`, `sale_id` or `customer_note_id` (exactly one), so a receipt collects a cargo as it collects a sale |

A document's open balance is its total less the live receipt applications and the posted abono applications; the customer's stored balance (`customer_balance_write`) moves with a receipt, a sale and a note.

**T-REF stage 4 (2026-12-24): what is owed back to a customer** (owner `sales.sal`; BR-SAL-050):

| Table | Scope | Holds |
|---|---|---|
| `customer_refund_movement` | tenant, RLS (owner `sales`); written once | One row per ledger effect on the payable: `sale_id`, `customer_id`, `kind` (`NOTA`, `NOTA_ANULADA`, `TRASLADO`, and from part 5b `REEMBOLSO`, `REEMBOLSO_ANULADO`), `amount` (signed cents), `account_id` (fixed by the sale's first row), the document that caused it, `entry_id`, `event_date` |

**T-REF part 5b (2026-12-25): the refund document** (owner `sales.sal`; BR-SAL-051, BR-SAL-052; `V20261225130000__sal_customer_refund`):

| Table | Scope | Holds |
|---|---|---|
| `customer_refund` | tenant, RLS (owner `sales`); no delete | `number` (`RCL-YYYY-NNNNNN`), `customer_id`, `sale_id`, `amount` (cents), `refund_date`, `method` `CHEQUE`/`TRANSFERENCIA`, `bank_account_id` and its ledger account, `reference` (claimed in the bank reference registry as `CUSTOMER_REFUND`), `payable_account_id`, `payee_name` as issued, `cheque_confirmers` (written by the database at the insert), `status` `PENDIENTE`, `CONTABILIZADO`, `RECHAZADO`, `RETIRADO`, `ANULADO`, `current_round_id`, the approval, `entry_id`, the reasons and void columns, the standard columns and `version` |

A live refund (`PENDIENTE` or `CONTABILIZADO`) reserves its amount and holds the sale's receipts, confirmations, abonos and credit notes (BR-SAL-052). Its entry is `EG`, `CUSTOMER_REFUND`, origin `SALES`. `customer_refund_guard`, `customer_refund_check` (deferred, with the entry, movement and bank claim) and `customer_refund_ceiling` keep it for every writer.

**Lock order (refunds):** prepare: the sale, the customer `FOR SHARE`, the bank account, the reference, the number. Approve: the refund, the sale, the customer `FOR SHARE`, the round, the bank account, the posting. Void: the refund, the sale, the customer, the posting. A refund never locks a receipt: every receipt writer takes the receipt first and the sale next and reads the refunds under the sale's lock.

`sale_note` gains `refund_payable_amount` and `refund_payable_account_id`, decided at the authorisation. A sale's balance is its total less its credit notes, money received, IVA withheld and abonos, plus what was moved to the payable.

**T-NOTE stage N3 (2026-12-25): what happened to the goods** (owner `sales.sal`; BR-SAL-039, `V20261225140000`): `sale_note` gains `goods_outcome` (`RECIBIDA`, `NO_SALIO`) and `goods_reference` (the warehouse's receipt, 3 to 80 characters), written with the note and never changed; both NULL when the note takes no units back, on a debit note and on a note from before.

**T-NOTE stage N4 (2026-12-25): the same of a sale's void** (owner `sales.sal`; BR-SAL-039, V344:N-103b, `V20261225160000`): `sale` gains `goods_outcome` and `goods_reference`, written by the void's request, cleared when the certifier refuses the cancellation and kept when it accepts.

**Lock order:** no new lock of its own. Each event keeps its order (a note: the note, the sale, the customer; a receipt, return or abono: its documents, the sales, the cargos, the customer); the transfer is then decided under the sale's lock, reads the role `CUSTOMER_REFUNDS_PAYABLE` through `SystemAccounts.accountForShare` when the sale has no movement yet, and posts. A movement that raises the balance is inserted before the write that lowers it, so `customer_balance` never dips below 0.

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
| Refund preparer | Prepares a refund to a customer of what is owed on a credit sale and withdraws it while pending (`customer_refund.prepare`, new with V344 T-REF part 5b; with `bank.read`): `TESORERIA` (and `ADMIN`); never approves or voids their own |
| Refund approver | Approves (which posts) or rejects a prepared refund (`customer_refund.approve`): `FIN_GER` (and `ADMIN`); not who prepared it, nor who confirmed a cheque counted in it |
| Refund voider | Voids a posted refund (`customer_refund.void`): `CONTADOR`, `FIN_GER` (and `ADMIN`); not who prepared or approved it |
| Cheque confirmer | Confirms by hand that the bank released a cheque's funds, and removes a confirmation (`receipt.confirm_cheque`, new with V344 T-REF part 5a; with `bank.read`): `TESORERIA` (and `ADMIN`) |
| Price-change reader | Sees the prices sold off the list and the manual discounts with who authorised them (`price_override.read`, new with slice 12d): `FIN_GER`, `AUDITOR`, `COM_GER`, `SUPERVISOR_TIENDA` (slice 15b), `ADMIN` |
| Supervisor | Co-signs, on the seller's screen, a line off its list price or a manual discount (`price_override.approve`, new with slice 12d; UC-AUTH-015): `FIN_GER`, `SUPERVISOR_TIENDA` "Supervisor de tienda" (slice 15b, D8, user 2026-12-10; `COM_GER` held it until then), `ADMIN`; never their own sale; `SUPERVISOR_TIENDA` also voids, with `sale.void_till`, a cash sale to the consumer final of an open cash session (V344:R-74a; UC-SAL-004 A6) |
| Certifier (system) | The FEL certifier behind `sales.api.FelCertifier`, called after the commit by the request and by `SaleFelWorker`; no person |
| Store-credit reader | Sees the plans, the month's preview, the batches and the ledger (`store_credit.read`, declared by `partners`): `COM_GER`, `FIN_GER`, `TESORERIA`, `CONTADOR`, `AUDITOR`, `RRHH`, `ADMIN` (UC-SAL-049..052, UC-SAL-054, UC-SAL-058, UC-SAL-059) |
| Store-credit preparer | Emits the month's batch, loads RR.HH.'s return and reconciles held invoices (`store_credit.prepare`, new with slice A2): `COM_GER`, `ADMIN` (UC-SAL-053, UC-SAL-055, UC-SAL-057) |
| Store-credit applier | Applies the return, which records the receipts (`store_credit.post`, new with slice A2): `TESORERIA`, `FIN_GER`, `ADMIN`; never the person who emitted the batch, an administrator included (UC-SAL-056, R-36) |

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
| An operation that is not available stays visible, disabled, with its reason (V344, ASTRA344 L42131-42160) | UC-SAL-002 A6 | same (N-110). Deliberate: an annulled sale shows none (its banner says why); after 60 days a note is still requested, dated within them (BR-TAX-003), with a warning |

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

### V270 (`PlanillaBBA`, track T-AR slice A1)

Designed from the lines the approved list cites (`docs/decisions/lists/v270/T-AR.md`); no `prototype-scout` pass was run for this slice. The matrix's own table is in `UseCase-CLI.md`.

| V270 (element and line) | Here | Status |
|---|---|---|
| A plan per credit invoice: the invoice, the associate, Abarrotes and Souvenirs, the turn, the instalments, the first month (L29201-29204) | UC-SAL-003 A20, UC-SAL-049 | same: written with the sale; read per invoice |
| Abarrotes whole the month after the sale; Souvenirs in n instalments, the remainder to the first ones (`calendario`, L28761-28770) | UC-SAL-049, BR-SAL-046 | same |
| The turn: the associate's open Souvenirs plans plus one; a third purchase waits (L28785, L28796-28797) | UC-SAL-003 A20 step 3 | same since slice A2: a plan is open until its Souvenirs are applied (BR-SAL-048); slice A1 counted every earlier live plan with Souvenirs |
| With no matrix a plan waits "Matriz pendiente de confirmar" (L28794) | UC-SAL-003 A20 | same: the Souvenirs stay pending; V270's emission and its holds are UC-SAL-053 and UC-SAL-057 (slice A2) |
| The tabs "Condensado para RR. HH." and "Cédula analítica" (L29184) | UC-SAL-050..059 | same: slice A2, the table below |
| The portfolios `prueba`, `ejemplo` and `muestra10` (L29185) | none | deliberate: they exist only in the prototype |

### V270 (`PlanillaBBA`, track T-AR slice A2)

Designed 2026-12-14 from the lines the approved list cites (`docs/decisions/lists/v270/T-AR.md`, slice A2); no `prototype-scout` pass was run. The use cases are numbered one operation each (`scripts/contract-check.py`): the task list's UC-SAL-050..054 are UC-SAL-050..057 and its ledger is UC-SAL-058 and UC-SAL-059.

| V270 (element and line) | Here | Status |
|---|---|---|
| The month, the tiles (Abarrotes, Souvenirs, total, associates) and the arrears note (L29207-L29209) | UC-SAL-050 | same |
| The holds in a `<details>` (L29210); the holds: other goods L28783, a changed invoice L28787 and L28782, an outside payment L28807, a voided sale L28809 | UC-SAL-050 `holds`, BR-SAL-047 | same; deliberate: a duplicate cannot happen (one plan per sale) and a voided sale is no candidate, so it is not listed (a voided sale of the unapplied batch refuses the return, UC-SAL-055 E4) |
| "Conciliar su distribución" and "Requiere conciliación" (L28787, L28807) | UC-SAL-057 | deliberate: a reason of 5 to 500 characters, a fingerprint so a later movement holds the invoice again, and no reconciliation of a mixed or voided invoice (the user's decision "T-AR holds") |
| "Generar planilla para RR. HH. (.xlsx)": one export a month, one unapplied, never empty (L28875-L28878) | UC-SAL-053 | same; deliberate: no stored file, the workbook is rebuilt from the lines; the month is not after the current one |
| The workbook: one row per associate (L28914-L28928) and its template (L28951-L28954) | UC-SAL-054 | same: our own template, sheet `PLANILLA`; V270's embedded workbook (L28899) is not copied |
| The return: each associate once, each rubro at most what was sent, allocated oldest first, a changed invoice refuses it (L28845-L28863); the file's messages (L28941-L28955) | UC-SAL-055 | same; the messages are the browser's, checked again by the server |
| `localStorage` concurrency (L29113-L29116) | `If-Match` and locks on every write | deliberate |
| "Aplicar pago": reference, pay date, bank account, received (L29214-L29216; checks L28882-L28888); `registrarCobro` (L8999-L9035) | UC-SAL-056, UC-SAL-009's posting | same; deliberate: the emitter cannot apply (R-36), the permission is `store_credit.post` and not V270's three (L29107), the reference is claimed once by the batch (BR-TRE-018) |
| A wrong application | UC-SAL-010 A4 | same: no undo; the receipts are voided one by one |
| "Cédula analítica": the employee picker, "Descargar cédula en Excel", "Imprimir / PDF" (L29165-L29179) | UC-SAL-058, UC-SAL-059, the web's print | same |
| The plans and the payments applied (L29204-L29205); the purchase's label (L28998) | UC-SAL-058, BR-SAL-049 | same |
| "Plazo anterior" carried from before (L29082-L29088) | slice A3 | not built: A3 converts nothing (the orchestrator's provisional call, `docs/decisions/register.md`, "T-AR A3 calls"), so no plan is carried and `sale_store_credit.carried` is never set; the label exists for a plan with no turn |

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
| Reachable only from the dead `verVenta` L1726 (its "Anular" L1767 → `pedirAnular` L1772); the live annulment is a note | UC-SAL-004 | deliberate: "Anular venta" on the sale's page for `sale.void`, until the end of the following month while the sale's month is open, a consumer-final sale until the end of its own (BR-SAL-001, V344:R-76, R-76b); after the window the route is a credit note, except for the consumer final, whose sale takes none (V344:R-74) |
| Modal "Anular venta": "Se revertirán las partidas contables y la mercadería regresará al inventario. Nada se borra…"; "Motivo"; "Cancelar" / "Anular" (L1772-1784) | UC-SAL-004 | same text, plus that the DTE is cancelled at SAT through the certifier and cannot be undone; the reason required, up to 500 characters |
| "Debe indicar el motivo de la anulación." (L1019) | UC-SAL-004 E8 | same: `REQUIRED` on `reason` |
| "La venta … ya está anulada." (L1021) | UC-SAL-004 E3 | same: `SAL_STATUS_INVALID` |
| "La venta … tiene cobros aplicados. Anúlelos primero." (credit with `pagado > 0`, L1023) | UC-SAL-004 E6, BR-SAL-009, UC-SAL-010 | deliberate since V344 T-REF stage 6 (V344:R-79, R-79a): a collected sale is voided and its money is owed to the customer; `SAL_HAS_COLLECTIONS` stays only for a receipt that withheld IVA or an abono, voided first (UC-SAL-010) |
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
| The sale stays `EMITIDA` with `saldo` 0, no PAGADA or PARCIAL state (L1065) | UC-SAL-001, UC-SAL-002 | same: no new status; the balance is computed, and the web shows "Pagada" on a live credit sale whose balance is 0 and whose collections cover the total (UC-SAL-002 A7) |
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

### V344: finding the invoice and returning it whole (T-NOTE stage N1)

| Prototype element | Use case | Status |
|---|---|---|
| One field for invoice, series, authorisation, NIT, code or name (ASTRA344 L42099, L42108) | UC-SAL-001 A1, UC-SAL-036 A4 | same but the customer's code (deliberate: the optional "Cliente" picker covers it) |
| An invoice that takes no note is listed with its reason (ASTRA344 L42146) | UC-SAL-036 A4 | same, in the finder and on the sale's page (N-110, UC-SAL-002 A6) |
| "Devolver todo", "Todas", "Limpiar cantidades" (ASTRA344 L42173-42200) | UC-SAL-036 A5 | same, for goods; a service's amount is typed |
| Live lines, units, credit and cost (ASTRA344 L42173-42200) | UC-SAL-036 A5 | same but the cost (deliberate: `stock_cost.read`) |
| "Quitar" on a line | UC-SAL-036 A5 | deliberate: an empty quantity does the same |
| Advice on a note past its void term (inferred; no written record) | UC-SAL-041 A1 | provisional (T-NOTE leftover) |

### V344: what a note leaves owed to a customer (T-REF stage 4)

Lines of V344's ASTRA payload (`ASTRA344`, `scripts/prototype-unpack.py`). Review: `docs/reviews/2026-12-24-prototype-v344.md`, N-102, R-78, R-81, R-83, R-93; `docs/decisions/register.md`, V344:Q3.

| Prototype element | Use case | Status |
|---|---|---|
| A credit note takes the open balance first and the rest goes to "Reembolsos por pagar a clientes" (ASTRA344 L41698-41708) | UC-SAL-036, UC-SAL-038; BR-SAL-050 | same |
| The user picks the liability account on the note, the customer advances' by default (ASTRA344 L41524, L41701, L41705) | UC-SAL-038, UC-COA-007 | deliberate: the system role `CUSTOMER_REFUNDS_PAYABLE`, a provisional account (BR-COA-007; R-81; `pending.md`) |
| A refund needs a customer of the master (ASTRA344 L41703-41704) | UC-SAL-036 E3, UC-SAL-038 E5 | same: the consumer final takes no credit note (V344:R-74) |
| The refund never exceeds what the invoice collected, IVA withheld included (ASTRA344 L41706, L28158) | UC-SAL-038 E8, BR-SAL-050 | deliberate: only money received; IVA withheld is never owed back (R-93; `pending.md`) |
| No debit note while a refund is pending (ASTRA344 L41702) | UC-SAL-037 | deliberate: a debit note is a receivable document of its own and leaves the sale's balance alone (BR-SAL-041; R-83) |
| What is owed is kept and shown per note (ASTRA344 L27751-27772, L42123) | UC-SAL-002 (`refundOwed`), UC-SAL-036 | deliberate: kept per sale, over its notes, receipts and returns (BR-SAL-050); on the sale's page since T-NOTE stage N1 |
| Treasury pays the refund by cheque or transfer, in parts, with its history (ASTRA344 L27751-27772, L28160-28170) | UC-SAL-060..067 | deliberate: one refund per sale (`RCL`, V344:Q3e), prepared and approved by different people (V344:Q3a, Q3b); the history is the list filtered by sale |
| Treasury's refund screen also returns customer advances (ASTRA344 L27772, `refundRows115`) | UC-SAL-036 (advances) | deliberate: an advance goes back by a credit note on it, as built (BR-SAL-040) |

### V344: a note's entry before it posts (T-NOTE stage N2)

| Prototype | Here | Verdict |
|---|---|---|
| The entry is seen before a note is confirmed, its lines grouped (V344 N-108, R-88) | UC-SAL-070, UC-SAL-035 `posting` | same; deliberate: the accounts need `journal.read` and the cost `stock_cost.read` (V344:N-108a); lines are answered one per posting line and grouped by the screen |

### V344: what happened to the goods (T-NOTE stage N3)

| Prototype | Here | Verdict |
|---|---|---|
| "¿Qué pasó con la mercadería?": received or never left, and the receipt or act number (ASTRA344 L42231, L42265-42268, L42343) | UC-SAL-036 E11, BR-SAL-039 | same; deliberate: the number is optional on a cash refund at the till (V344:N-103a) |
| "Quedan unidades con el cliente" blocks the total return (ASTRA344 L42231, L42265) | BR-SAL-044 | same: a choice of the screen only, which stops the form and advises a partial return (UC-SAL-036 A7) |
| "Never left" with "Devolución de toda la mercadería" asks to cancel the sale instead (ASTRA344 L42267) | UC-SAL-036 E11 | provisional: `NO_SALIO` is accepted on a return and on an annulment, whole or not (T-NOTE "Taken provisionally" 2 speaks of a partial return only) |
| A checkbox confirms the warehouse's word (ASTRA344 L42269, L42343) | none | not in the approved list; nothing stored |
| Voiding a sale asks the same two (user, V344:N-103b) | UC-SAL-004 E23 | built in stage N4, backend and web; on the void, "con el cliente" stops the dialog the same way |

## Use Cases by Actor

### Seller Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-022 | Create a quote | `POST /api/v1/quotes` | `sale.create` | BR-SAL-030, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-CLI-001, BR-INV-006, BR-INV-017, BR-TAX-001, BR-NUM-001, BR-NUM-002, BR-APR-005 |
| UC-SAL-023 | Change a quote | `PATCH /api/v1/quotes/{id}` | `sale.create` | BR-SAL-030, BR-SAL-031, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-CLI-001, BR-INV-006, BR-INV-017, BR-TAX-001, BR-NUM-002, BR-APR-005 |
| UC-SAL-024 | Cancel a quote | `POST /api/v1/quotes/{id}/cancel` | `sale.create` | BR-SAL-030, BR-SAL-031, BR-APR-005 |
| UC-SAL-003 | Issue a sale invoice | `POST /api/v1/sales` | `sale.create` | BR-SAL-031, BR-SAL-004, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-SAL-008, BR-SAL-010, BR-SAL-011, BR-SAL-013, BR-SAL-014, BR-SAL-015, BR-SAL-016, BR-POS-003, BR-POS-004, BR-POS-011, BR-POS-012, BR-INT-001, BR-INT-006, BR-TAX-001, BR-TAX-004, BR-CLI-001, BR-CLI-005, BR-CLI-007, BR-CLI-009, BR-CLI-012, BR-INV-002, BR-INV-003, BR-INV-006, BR-INV-009, BR-INV-010, BR-INV-013, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-NUM-002, BR-APR-005, BR-BIL-012, BR-SAL-046, BR-CLI-020. **V270 A2 revision designed 2026-12-14:** the turn counts a plan open until its Souvenirs are applied (A20 step 3), TC-SAL-053-11 |

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-004 | Void a sale | `POST /api/v1/sales/{id}/void` | `sale.void` (or `sale.void_till`, A6) | BR-SAL-001, BR-SAL-009, BR-SAL-010, BR-SAL-012, BR-SAL-039, BR-SAL-048, BR-INT-006, BR-INV-009, BR-INV-013, BR-JRN-005, BR-JRN-014, BR-PER-005, BR-AUD-002, BR-APR-005, BR-APR-007, BR-POS-005, BR-TRE-013, BR-AST-019, BR-BIL-011; V344 T-REF stage 6: a collected sale is voided and its money owed (A7, E6 revised, E22; TC-SAL-004-28, 004-30..39), 2026-12-25 |
| UC-SAL-010 | Void a receipt | `POST /api/v1/receipts/{id}/void` | `receipt.void` | BR-SAL-020, BR-SAL-022, BR-CLI-005, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-NUM-002, BR-APR-005, BR-APR-007, BR-POS-005, BR-TRE-013. **V270 A2 revision designed 2026-12-14:** the void of a batch receipt puts its lines back as arrears (A4), TC-SAL-056-17 and 18; V344 T-REF stage 6: a voided sale's receipt (A6; TC-SAL-010-32), 2026-12-25 |
| UC-SAL-012 | Void a returned cheque's record | `POST /api/v1/receipts/{id}/return/void` | `receipt.void` | BR-SAL-022, BR-SAL-017, BR-CLI-005, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-TRE-013, BR-TRE-016, BR-APR-005; V344 T-REF stage 6: a voided sale's return is not voided (TC-SAL-012-24), 2026-12-25 |

### Returns recorder Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-011 | Record a returned cheque | `POST /api/v1/receipts/{id}/return` | `receipt.return` (`bank.read` and `bank.reconcile` from a statement line) | BR-SAL-022, BR-SAL-017, BR-SAL-018, BR-SAL-020, BR-SAL-021, BR-CLI-005, BR-JRN-016, BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005; V344 T-REF stage 6: a voided sale's cheque (TC-SAL-011-43), 2026-12-25 |

### Collector Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-009 | Record a receipt | `POST /api/v1/receipts` | `receipt.create` | BR-SAL-011, BR-SAL-017, BR-SAL-018, BR-SAL-019, BR-CLI-005, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-JRN-016, BR-PER-004, BR-NUM-001, BR-NUM-002, BR-APR-005, BR-POS-004. **V270 A2 revision designed 2026-12-14:** a store-credit batch's receipt claims no reference (A8), TC-SAL-056-16; V344 T-REF stage 6: a voided sale that owes again takes a receipt (A9; TC-SAL-009-41, -42), backend and database 2026-12-25 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-001 | List sales | `GET /api/v1/sales` | `sale.read` | BR-SAL-010, BR-SAL-017, BR-APR-005 |
| UC-SAL-002 | See a sale | `GET /api/v1/sales/{id}` | `sale.read` | BR-SAL-001, BR-SAL-005, BR-SAL-010, BR-SAL-017, BR-SAL-023, BR-SAL-024, BR-APR-005, BR-APR-007 |
| UC-SAL-020 | List quotes | `GET /api/v1/quotes` | `sale.read` | BR-SAL-030, BR-SAL-031, BR-APR-005 |
| UC-SAL-021 | See a quote | `GET /api/v1/quotes/{id}` | `sale.read` | BR-SAL-030, BR-SAL-031, BR-APR-005 |
| UC-SAL-006 | See the receivables aged by customer | `GET /api/v1/receivables` | `sale.read` | BR-SAL-004, BR-SAL-021, BR-SAL-022, BR-CLI-005, BR-APR-005 |
| UC-SAL-025 | See a customer's statement of account | `GET /api/v1/customers/{id}/account-statement` | `sale.read` + `receipt.read` | BR-SAL-032, BR-SAL-021, BR-CLI-005, BR-APR-005 |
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
| UC-SAL-036 | Request a credit note on a sale (15d) | `POST /api/v1/sale-notes/credit` | `sale_note.create` | BR-SAL-002, BR-SAL-033, BR-SAL-038, BR-SAL-039, BR-SAL-040, BR-SAL-044, BR-TAX-003, BR-NUM-002, BR-TRE-018 |
| UC-SAL-037 | Request a debit note on a sale (15d stage 5, built) | `POST /api/v1/sale-notes/debit` | `sale_note.create` | BR-SAL-002, BR-SAL-038, BR-SAL-041 |
| UC-SAL-038 | Authorise a sale's note (15d) | `POST /api/v1/sale-notes/{id}/authorize` | `sale_note.authorize` | BR-SAL-002, BR-SAL-038, BR-SAL-040, BR-APR-002, BR-JRN-016, BR-TRE-018 |
| UC-SAL-039 | Reject a sale's note (15d) | `POST /api/v1/sale-notes/{id}/reject` | `sale_note.authorize` | BR-SAL-002, BR-APR-002, BR-TRE-018 |
| UC-SAL-040 | Withdraw a sale's note (15d) | `POST /api/v1/sale-notes/{id}/withdraw` | `sale_note.create` | BR-SAL-002, BR-TRE-018 |
| UC-SAL-041 | Cancel a sale's note within its month (15d) | `POST /api/v1/sale-notes/{id}/void` | `sale.void` | BR-SAL-043, BR-APR-007, BR-JRN-019, BR-TRE-018 |
| UC-SAL-070 | Preview a credit note (V344 T-NOTE stage N2) | `POST /api/v1/sale-notes/credit/preview` | `sale_note.create` | BR-SAL-038, BR-SAL-039, BR-SAL-040, BR-SAL-044, BR-SAL-050 |
| UC-SAL-046 | See a contract's sales (21b) | `GET /api/v1/customer-contracts/{id}/sales` | `sale.read` | BR-BIL-012, BR-APR-005 |
| UC-SAL-047 | Retired 2026-12-15 (V270 slice A3), id never reused (endpoint removed): was "See the payroll instalments" (20f); replaced by UC-SAL-049 and UC-SAL-058 | `GET /api/v1/payroll-instalments` | `sale.read` | BR-APR-005 |
| UC-SAL-049 | See the store-credit plans per invoice (V270 slice A1) | `GET /api/v1/store-credit/plans` | `store_credit.read` | BR-SAL-046, BR-APR-005 |
| UC-SAL-050 | The month's preview: what RR.HH. would be asked to deduct (V270 slice A2) | `GET /api/v1/store-credit-batches/preview` | `store_credit.read` | BR-SAL-047, BR-SAL-048, BR-APR-005 |
| UC-SAL-051 | List the store-credit batches (V270 slice A2) | `GET /api/v1/store-credit-batches` | `store_credit.read` | BR-SAL-048, BR-APR-005 |
| UC-SAL-052 | See a store-credit batch (V270 slice A2) | `GET /api/v1/store-credit-batches/{id}` | `store_credit.read` | BR-SAL-048, BR-SAL-049, BR-APR-005 |
| UC-SAL-054 | Download the batch's workbook (V270 slice A2) | `GET /api/v1/store-credit-batches/{id}/file` | `store_credit.read` | BR-SAL-048, BR-APR-005 |
| UC-SAL-058 | The ledger per associate, "Cédula analítica" (V270 slice A2) | `GET /api/v1/store-credit/ledger` | `store_credit.read` | BR-SAL-049, BR-SAL-046, BR-APR-005 |
| UC-SAL-059 | The ledger per associate as an Excel workbook (V270 slice A2) | `GET /api/v1/store-credit/ledger.xlsx` | `store_credit.read` | BR-SAL-049, BR-APR-005 |

### Commercial manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-048 | Retired 2026-12-15 (V270 slice A3), id never reused (endpoint removed): was "Set a sale's payroll instalment plan" (20f); replaced by BR-SAL-048 (UC-SAL-053..056) and BR-CLI-019 | `PUT /api/v1/sales/{id}/payroll-plan` | `customer.approve` | BR-APR-005 |

### Store-credit preparer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-053 | Emit the month's batch for RR.HH. (V270 slice A2) | `POST /api/v1/store-credit-batches` | `store_credit.prepare` | BR-SAL-048, BR-SAL-047, BR-SAL-046, BR-APR-005 |
| UC-SAL-055 | Load RR.HH.'s return (V270 slice A2) | `PUT /api/v1/store-credit-batches/{id}/return` | `store_credit.prepare` | BR-SAL-048, BR-SAL-047, BR-APR-005 |
| UC-SAL-057 | Reconcile a held invoice (V270 slice A2) | `POST /api/v1/sales/{id}/store-credit/reconcile` | `store_credit.prepare` | BR-SAL-047, BR-SAL-046, BR-APR-005 |

### Store-credit applier Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-056 | Apply RR.HH.'s return: one receipt per associate (V270 slice A2) | `POST /api/v1/store-credit-batches/{id}/apply` | `store_credit.post` | BR-SAL-048, BR-SAL-017, BR-SAL-018, BR-SAL-019, BR-JRN-016, BR-TRE-018, BR-APR-007, BR-APR-005 |

### Receipts reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-007 | List receipts | `GET /api/v1/receipts` | `receipt.read` | BR-SAL-022, BR-SAL-053, BR-APR-005 |
| UC-SAL-008 | See a receipt | `GET /api/v1/receipts/{id}` | `receipt.read` | BR-SAL-017, BR-SAL-022, BR-SAL-053, BR-APR-005 |

### Refund preparer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-060 | List the refunds to customers | `GET /api/v1/customer-refunds` | `customer_refund.read` | BR-SAL-051, BR-APR-005 |
| UC-SAL-061 | See a refund to a customer | `GET /api/v1/customer-refunds/{id}` | `customer_refund.read` | BR-SAL-051, BR-APR-002, BR-APR-005 |
| UC-SAL-062 | List what is owed to customers | `GET /api/v1/customer-refund-payables` | `customer_refund.read` | BR-SAL-050, BR-SAL-051, BR-SAL-053 |
| UC-SAL-063 | Prepare a refund to a customer | `POST /api/v1/customer-refunds` | `customer_refund.prepare` | BR-SAL-050, BR-SAL-051, BR-SAL-053, BR-TRE-018, BR-NUM-002 |
| UC-SAL-066 | Withdraw a pending refund | `POST /api/v1/customer-refunds/{id}/withdraw` | `customer_refund.prepare` | BR-SAL-051, BR-APR-001 |

### Refund approver and voider Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-064 | Approve a refund to a customer | `POST /api/v1/customer-refunds/{id}/approve` | `customer_refund.approve` | BR-SAL-051, BR-SAL-053, BR-APR-002, BR-APR-007, BR-JRN-004 |
| UC-SAL-065 | Reject a refund to a customer | `POST /api/v1/customer-refunds/{id}/reject` | `customer_refund.approve` | BR-SAL-051, BR-APR-002 |
| UC-SAL-067 | Void a posted refund | `POST /api/v1/customer-refunds/{id}/void` | `customer_refund.void` | BR-SAL-051, BR-APR-007, BR-TRE-018 |

### Cheque confirmer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-068 | Confirm a receipt's cheque | `POST /api/v1/receipts/{id}/confirm-cheque` | `receipt.confirm_cheque` | BR-SAL-053, BR-SAL-020, BR-SAL-022, BR-APR-005 |
| UC-SAL-069 | Remove a cheque's confirmation | `POST /api/v1/receipts/{id}/unconfirm-cheque` | `receipt.confirm_cheque` | BR-SAL-053, BR-SAL-020, BR-APR-005 |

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

**The balance of a sale** is its total less its collections. In 7b-1, before collections exist, a live `CREDITO` sale's balance is its total, and a `CONTADO` or `ANULADA` sale's is 0. **7b-2** (designed and built 2026-11-25): a live `CREDITO` sale's balance is its total less the applications of its `CONTABILIZADO` receipts, computed on each read and never stored (BR-SAL-017; "Entities", "The receipts"); a `CONTADO` or `ANULADA` sale's stays 0. A live credit sale whose balance is 0 reads "Pagada" in the web, beside its FEL state, unless a credit note or an abono brought it there; there is no new status (the prototype has none). "Con saldo" (`open`, UC-SAL-001) means a live credit sale with a balance above 0.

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

- [UC-SAL-001: List sales](SAL/UC-SAL-001.md)

- [UC-SAL-002: See a sale](SAL/UC-SAL-002.md)

- [UC-SAL-003: Issue a sale invoice](SAL/UC-SAL-003.md)


- [UC-SAL-004: Void a sale](SAL/UC-SAL-004.md)

- [UC-SAL-005: Sales book of a month](SAL/UC-SAL-005.md)

- [UC-SAL-006: See the receivables aged by customer](SAL/UC-SAL-006.md)

- [UC-SAL-007: List receipts](SAL/UC-SAL-007.md)

- [UC-SAL-008: See a receipt](SAL/UC-SAL-008.md)

- [UC-SAL-009: Record a receipt](SAL/UC-SAL-009.md)

- [UC-SAL-010: Void a receipt](SAL/UC-SAL-010.md)

- [UC-SAL-011: Record a returned cheque](SAL/UC-SAL-011.md)

- [UC-SAL-012: Void a returned cheque's record](SAL/UC-SAL-012.md)

- [UC-SAL-013: List the price changes at sale](SAL/UC-SAL-013.md)

- [UC-SAL-020: List quotes](SAL/UC-SAL-020.md)

- [UC-SAL-021: See a quote](SAL/UC-SAL-021.md)

- [UC-SAL-022: Create a quote](SAL/UC-SAL-022.md)

- [UC-SAL-023: Change a quote](SAL/UC-SAL-023.md)

- [UC-SAL-024: Cancel a quote](SAL/UC-SAL-024.md)

- [UC-SAL-025: See a customer's statement of account](SAL/UC-SAL-025.md)

- [UC-SAL-026: List customer advances](SAL/UC-SAL-026.md)

- [UC-SAL-046: See a contract's sales](SAL/UC-SAL-046.md)

- [UC-SAL-047: Retired: See the payroll instalments](SAL/UC-SAL-047.md)

- [UC-SAL-048: Retired: Set a sale's payroll instalment plan](SAL/UC-SAL-048.md)

- [UC-SAL-049: See the store-credit plans per invoice](SAL/UC-SAL-049.md)

- [UC-SAL-050: The month's preview: what RR.HH. would be asked to deduct](SAL/UC-SAL-050.md)

- [UC-SAL-051: List the store-credit batches](SAL/UC-SAL-051.md)

- [UC-SAL-052: See a store-credit batch](SAL/UC-SAL-052.md)

- [UC-SAL-053: Emit the month's batch for RR.HH.](SAL/UC-SAL-053.md)

- [UC-SAL-054: Download the batch's workbook](SAL/UC-SAL-054.md)

- [UC-SAL-055: Load RR.HH.'s return](SAL/UC-SAL-055.md)

- [UC-SAL-056: Apply RR.HH.'s return: one receipt per associate](SAL/UC-SAL-056.md)

- [UC-SAL-057: Reconcile a held invoice](SAL/UC-SAL-057.md)

- [UC-SAL-058: The ledger per associate ("Cédula analítica")](SAL/UC-SAL-058.md)

- [UC-SAL-059: The ledger per associate as an Excel workbook](SAL/UC-SAL-059.md)
- [UC-SAL-070: Preview a credit note](SAL/UC-SAL-070.md)

- [UC-SAL-027: List customer notes](SAL/UC-SAL-027.md)

- [UC-SAL-028: See a customer note](SAL/UC-SAL-028.md)

- [UC-SAL-029: Request a customer note](SAL/UC-SAL-029.md)

- [UC-SAL-030: Approve a customer note](SAL/UC-SAL-030.md)

- [UC-SAL-031: Reject a customer note](SAL/UC-SAL-031.md)

- [UC-SAL-032: Withdraw a customer note](SAL/UC-SAL-032.md)

- [UC-SAL-033: Void a customer note](SAL/UC-SAL-033.md)

- [UC-SAL-060: List the refunds to customers](SAL/UC-SAL-060.md)

- [UC-SAL-061: See a refund to a customer](SAL/UC-SAL-061.md)

- [UC-SAL-062: List what is owed to customers](SAL/UC-SAL-062.md)

- [UC-SAL-063: Prepare a refund to a customer](SAL/UC-SAL-063.md)

- [UC-SAL-064: Approve a refund to a customer](SAL/UC-SAL-064.md)

- [UC-SAL-065: Reject a refund to a customer](SAL/UC-SAL-065.md)

- [UC-SAL-066: Withdraw a pending refund](SAL/UC-SAL-066.md)

- [UC-SAL-067: Void a posted refund](SAL/UC-SAL-067.md)

- [UC-SAL-068: Confirm a receipt's cheque](SAL/UC-SAL-068.md)

- [UC-SAL-069: Remove a cheque's confirmation](SAL/UC-SAL-069.md)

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
| UC-SAL-001 | Implemented (backend and web, 2026-11-25, 7b-1); `cashSession`, `receivedIn` `CARD`, `cashTendered`, `change`: 7d implemented (backend and web, 2026-11-26); V344 T-NOTE stage N4 (web 2026-12-25): "Pagada" only when collections cover the total |
| UC-SAL-002 | Implemented (backend and web, 2026-11-25, 7b-1); `cashSession`, `receivedIn` `CARD`, `cashTendered`, `change` (TC-POS-002-07): 7d implemented (backend and web, 2026-11-26); 10a-2 (backend and web 2026-11-27): the sale's receipts list "Devuelto" and the balance comes back, tested under UC-SAL-011 |; 12d (web 2026-12-07, stage 4): each line's "Autorizado por {supervisor} el {fecha}: {motivo}" under its list price, the discount's kind ("Descuento de asociado (5 %)") and its authorisation; slice 15b stage 6 (2026-12-11): "Imprimir ticket", A3 (web only, D9; TC-SAL-002-07 written, its e2e not run by the track); T-TILL stage 3 (web 2026-12-24): A5, a sale to the consumer final (TC-SAL-002-20, 21); V344 T-REF stage 3 (2026-12-24): `voidableUntil` follows the new deadline (TC-SAL-004-26); V344 T-NOTE stage N4 (web 2026-12-25): A6 and A7, why an action is not available and what lowered the balance (TC-SAL-002-30); A8, a voided or voiding sale's goods outcome and receipt (web 2026-12-25; TC-SAL-004-47).
| UC-SAL-003 | Implemented (backend and web, 2026-11-25, 7b-1); the user's default branch not ported (7d: the branch of the user's open cash session is proposed, BR-SAL-016); the session (E18), the card form (A11) and `cashTendered` 7d implemented (backend and web, 2026-11-26), with the counter "Punto de venta" (A11, `UseCase-POS.md`); revision 12b built 2026-12-03 (each line on its item's accounts and business line, one cost pair per line, the check `sale_line_inventory_tg`, the page's preview and required dimensions per line; TC-SAL-003-31, TC-SAL-003-32; the counter keeps its role-based pre-check and maps the ledger's refusal to the field); revision 12a-2 (a product not for purchase or for sale, BR-INV-017) backend implemented 2026-12-03, stage 2, the pickers filtered |; revision 12d backend implemented 2026-12-07 (stage 3) and web 2026-12-07 (stage 4): the list price at the branch (UC-INV-023), "requiere autorización del supervisor" under a price off it, the modal "Autorización del supervisor" (UC-AUTH-015) for each such line and a manual discount before the confirmation, a proof kept for its values for 4.5 of its 5 minutes, E21..E23 answered by taking the server's list price; the associate discount in place of "Descuento" for a sale counted in a session; the counter's "Cambiar precio" (the modal asks the price too) and "Ahorro asociado" (TC-SAL-003-40, TC-SAL-003-41, e2e, not run); revision 15a (`quoteId`, E24, E25, A13; BR-SAL-031) backend implemented 2026-12-07 (slice 15a stage 1), the page's prefill from `?cotizacion=` with stage 3 (the quote's customer when active, its branch, discount, notes and lines at their quoted prices while the sale's date is within the validity; a prospect's quote names the prospect with "Solicitar cliente", which opens UC-CLI-003 with its name and NIT; the sale's page links its quote); with slice 12d at 15a's rebase (2026-12-07): a converted line whose quoted price differs from its list price at the branch, and the quote's discount, ask the supervisor as any sale (A13 steps 4 and 5; TC-SAL-003-48..51; e2e TC-SAL-003-52 written, not run), and "Nueva cotización" proposes the list price at the quote's branch; T-PRICE stage 4 (2026-12-08): a line's credit account at the sale's branch, the item's before the customer's own (D3 narrowed, R-21 b; TC-SAL-003-31 as revised, TC-SAL-003-57); the page's preview follows the same order but shows a node's own sales account where a node's account for the branch applies (the product's detail does not carry the branch's; the posting answers it); slice 15b stage 2 built 2026-12-10 (the payment reference of a card or bank sale, BR-POS-011, `receivedIn.reference` and `paymentReference`; TC-SAL-003-70; web: the counter, "Nueva factura" and "Factura de activos fijos"); slice 15b stage 3 built 2026-12-10 (the mixed payment, A15, E27, BR-POS-012; TC-SAL-003-71..75; web: "Mixto" at the counter and on "Nueva factura"); V270 slice A1 (designed 2026-12-14): A20, the plan of a `SOCIO`'s credit sale written with the sale (BR-SAL-046), TC-SAL-003-87..92, Designed; revision A20 built 2026-12-14 (V270 A1: the store-credit plan written with a `SOCIO` credit sale, `sale_store_credit`; TC-SAL-003-87..94); V270 slice A3 (built 2026-12-15) removes slice 20f's text and the batch's switch (the code and its tests follow); the counter reads its accounts by system role and by id (UC-COA-010) and its dimensions through UC-DIM-005, so a cashier needs no `account.read` or `dimension.read`; the sale form too; web 2026-12-21, e2e TC-SAL-003-95 (`sales.counter.spec.ts`) |
| UC-SAL-004 | Implemented (backend and web, 2026-11-25, 7b-1); E15, the issuer cannot void it (BR-APR-007), built in the 7b-2 fix round (committed 41155f2); the void of a counted sale (its session `FOR SHARE`, BR-POS-005): 7d implemented (backend and web, 2026-11-26); E16, a sale matched in a closed bank reconciliation (BR-TRE-013), and `Postings.checkVoid` locking the entries, designed with increment 10a (2026-11-26), backend built 2026-11-26 (10a stage 1), tested under UC-TRE-013 (TC-TRE-013-10); E16's refusal (`TRE_ENTRY_RECONCILED`) links to the month's reconciliation for `bank.read` (web, 2026-11-27); revision 12b: the void mirrors the item's accounts (TC-SAL-004-12, 2026-12-03); V270 slice A3 (built 2026-12-15) removes slice 20f's text and the batch's switch (the code and its tests follow); V344 T-REF stage 1 (backend 2026-12-24): A6, the store supervisor's void by `sale.void_till` (V344:R-74a), `cashSession.status` in the sale's answer; TC-SAL-004-20..23; the web's button: T-TILL stage 3 (2026-12-24, TC-SAL-002-21); V344 T-REF stage 3 (backend 2026-12-24): the void's deadline is the end of the following month, of the sale's own for the consumer final (V344:R-76, R-76b); TC-SAL-004-16, 17 revised, 24..27, TC-SAL-005-07; V344 T-REF stage 3 (backend 2026-12-24): E21, no void of a sale in a store-credit batch still `EMITIDA` (TC-SAL-004-28, TC-SAL-004-29); V344 T-NOTE stage N4 (backend 2026-12-25): E23, what happened to the goods (`goodsOutcome`, `goodsReference`, `voidReturnsGoods`; TC-SAL-004-40..46); web 2026-12-25: E23 in the dialog on the sale's page (TC-SAL-004-47) |
| UC-SAL-005 | Implemented (backend and web, 2026-11-25, 7b-1); the screen at `/reportes/libro-de-ventas` (departure above); since slice 11a-1 stage 3 (2026-11-30) it prints on letter landscape (13 columns, `_print.scss`); since the fix round of slice 11a-1 (2026-11-30) the print checks that the pages it read agree before printing (A3; the security review of slice 11a-1, L2) |
| UC-SAL-006 | Implemented (backend and web, 2026-11-25, increment 7b-2); slice 11b (designed 2026-12-01, web built 2026-12-01, stage 2): the chart "Antigüedad" of the buckets from `totals` (step 5), a `bba-card` under the tiles and outside their `.no-print` row, so it prints with the report; drawn only when the answer has rows; the title "Antigüedad de {cliente}" with a customer filter; the series built by `agingSeries` (`receipt-rules.ts`); e2e TC-SAL-006-10 in `web/e2e/sales.receipts.spec.ts`, with a departure: no sale more than 30 days overdue can be issued on a fresh stack (the sale date stays within the certifier's tolerance, BR-SAL-008), so the second customer's sale is current too and the chart is compared with the API's `totals`, equal to a page of one row's; 10a-2 (backend and web 2026-11-27): a receipt returned on or before `asOf` does not count, tested under UC-SAL-011; V270 slice A3 (built 2026-12-15) removes slice 20f's text and the batch's switch (the code and its tests follow) |
| UC-SAL-007 | Implemented (backend and web, 2026-11-25, increment 7b-2); `cashSession`: 7d implemented (backend and web, 2026-11-26); 10a-2 (backend and web 2026-11-27): the status `DEVUELTO` and the "Devuelto" filter, tested under UC-SAL-011 |
| UC-SAL-008 | Implemented (backend and web, 2026-11-25, increment 7b-2); `cashSession` (TC-POS-002-07): 7d implemented (backend and web, 2026-11-26); 10a-2 (web 2026-11-27): "Devuelto", the live return, the returns' history, "Registrar cheque devuelto", "Anular devolución", "Anular cobro" disabled while returned and "Bloquear cliente" (tested under UC-SAL-011 and UC-SAL-012) |
| UC-SAL-009 | Implemented (backend and web, 2026-11-25, increment 7b-2); `branchId` and the session (E12): 7d implemented (backend and web, 2026-11-26) |
| UC-SAL-010 | Implemented (backend and web, 2026-11-25, increment 7b-2); E9, the recorder cannot void it (BR-APR-007), built in the 7b-2 fix round (committed 41155f2); the void of a counted receipt (BR-POS-005): 7d implemented (backend and web, 2026-11-26); E10, a receipt matched in a closed bank reconciliation (BR-TRE-013), designed with increment 10a (2026-11-26), backend built 2026-11-26 (10a stage 1), tested under UC-TRE-013 (TC-TRE-013-09); E10's refusal (`TRE_ENTRY_RECONCILED`) links to the month's reconciliation for `bank.read` (web, 2026-11-27); 10a-2 (backend and web 2026-11-27): E3 with `DEVUELTO`, tested under UC-SAL-011 |
| UC-SAL-011 | Implemented (backend and web, 2026-11-27, increment 10a-2; backend stage 2, web below); A1 from a statement line on the reconciliation screen; its departures in "Web of 10a-2" |
| UC-SAL-012 | Implemented (backend and web, 2026-11-27, increment 10a-2; backend stage 2, web below) |
| UC-SAL-013 | Implemented (backend 2026-12-07, slice 12d stage 3; web 2026-12-07, stage 4): "Ventas › Cambios de precio" `/ventas/cambios-de-precio`, menu for `price_override.read` at the end of Ventas (V136 has no slot), filtered by branch, kind and sale date, sorted by date and number, all in the URL (`?sucursal=&tipo=&desde=&hasta=&orden=&pagina=`); no seller filter on screen (the API has `sellerId`); TC-SAL-013-02 (e2e, not run) |
| UC-SAL-020 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-021 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-022 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run); the quote form's dimension gate is "lookup or read" (UC-DIM-005), 2026-12-21 (BR-AUTH-017) |
| UC-SAL-023 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-024 | Implemented (backend and web) 2026-12-07 (slice 15a stages 1 and 3; the e2e spec `sales.quotes.spec.ts` written, not run) |
| UC-SAL-025 | Implemented (backend and web) 2026-12-07 (slice 15a stages 2 and 3; the e2e spec `sales.statement.spec.ts` written, not run); V270 slice A3 (built 2026-12-15) removes slice 20f's text and the batch's switch (the code and its tests follow) |
| UC-SAL-026 | Backend implemented 2026-12-11 (slice 14f stage 3); read by "Nueva factura"'s "Aplicar anticipo" since stage 4 (2026-12-11, TC-SAL-003-83, e2e written, not yet run) |
| UC-SAL-046 | Backend implemented 2026-12-12 (slice 21b): api tests TC-SAL-046-01, 03 (without the `SOCIO` contract case: a contract of another segment cannot be written, BR-CLI-016) and 04; the contract card's "Facturado" and "Nueva factura"'s "Contrato del servicio" selector (UC-SAL-003 A16) are not built on the web; the sale's page shows its contract |
| UC-SAL-047 | Retired 2026-12-15 (V270 slice A3): the endpoint, its page "Cuotas de nómina" and its test cases TC-SAL-047-01..06 are removed (TC-SAL-047-90 tests the drop migration, `PayrollInstalmentsDropMigrationTest`); the use case file keeps the id. Built until then in slice 20f (2026-12-12) |
| UC-SAL-049 | Implemented 2026-12-14 (V270 A1; backend and web): `GET /api/v1/store-credit/plans`, TC-SAL-049-01..05 |
| UC-SAL-050 | Implemented 2026-12-14 (V270 A2; backend and web): `GET /api/v1/store-credit-batches/preview`, TC-SAL-050-01..07 api (03..06 written 2026-12-18, B-030); V270 slice A3 (built 2026-12-15) removes slice 20f's text and the batch's switch (the code and its tests follow) |
| UC-SAL-051 | Implemented 2026-12-14 (V270 A2; backend and web): `GET /api/v1/store-credit-batches`, TC-SAL-051-01..02 api |
| UC-SAL-052 | Implemented 2026-12-14 (V270 A2; backend and web): `GET /api/v1/store-credit-batches/{id}`, TC-SAL-052-01..05 api (01..03 and 05 written 2026-12-18, B-030) |
| UC-SAL-053 | Implemented 2026-12-14 (V270 A2; backend and web): `POST /api/v1/store-credit-batches`, TC-SAL-053-02..12 api (03, 11 and 12 written 2026-12-18, B-030), TC-SAL-053-01 e2e (V270 A3, 2026-12-15: the switch is removed, the batch is always on); V344 T-REF (2026-12-24): only the invoices the emission locked are sent (TC-SAL-053-13) |
| UC-SAL-054 | Implemented 2026-12-14 (V270 A2; backend and web): `GET /api/v1/store-credit-batches/{id}/file`, TC-SAL-054-01..04 api (01, 03 and 04 written 2026-12-18, B-030) |
| UC-SAL-055 | Implemented 2026-12-14 (V270 A2; backend and web): `PUT /api/v1/store-credit-batches/{id}/return`, TC-SAL-055-01..08 api (02 and 04..08 written 2026-12-18, B-030; a body that is not JSON answers the platform's `400 MALFORMED_REQUEST`); V270 slice A3 (built 2026-12-15) removes slice 20f's text and the batch's switch (the code and its tests follow) |
| UC-SAL-056 | Implemented 2026-12-14 (V270 A2; backend and web): `POST /api/v1/store-credit-batches/{id}/apply`, TC-SAL-056-03..18 api (04, 08, 09 and 11..15 written 2026-12-18, B-030; read in `StoreCreditBatchService.apply`, the audit event's `receipts` is the number of associates paid, not of receipts, and no test asserts it), TC-SAL-056-01 and 02 e2e (seed `190_demo_store_credit_sale.sql`); always on since V270 A3 (the switch is removed); V270 slice A3 (built 2026-12-15) removes slice 20f's text and the batch's switch (the code and its tests follow); 2026-12-25 (V344:zero-return): A6, a batch whose return deducts nothing is closed at zero (`received` 0 with `closeWithoutDeductions`, `V20261225120000`; web "Cerrar sin descuentos" and "Cerrada sin descuentos"; a return of zeros is no longer refused for a changed invoice, UC-SAL-055 E4), TC-SAL-056-19..24 api and 25 e2e (the confirmed close is not run through the browser by a committed spec) |
| UC-SAL-057 | Implemented 2026-12-14 (V270 A2; backend and web): `POST /api/v1/sales/{id}/store-credit/reconcile`, TC-SAL-057-02..08 api (03 and 07 written 2026-12-18, B-030), TC-SAL-057-01 e2e |
| UC-SAL-058 | Implemented 2026-12-14 (V270 A2; backend and web): `GET /api/v1/store-credit/ledger`, TC-SAL-058-01..05 api (02..05 written 2026-12-18, B-030) |
| UC-SAL-059 | Implemented 2026-12-14 (V270 A2; backend and web): `GET /api/v1/store-credit/ledger.xlsx`, TC-SAL-059-01..03 api (02 and 03 written 2026-12-18, B-030) |
| UC-SAL-060..067 | Implemented 2026-12-25 (V344 T-REF part 5b; backend and web): the refund document `RCL` (`/api/v1/customer-refunds` with approve, reject, withdraw, void, and `/api/v1/customer-refund-payables`), `sales.sal.CustomerRefund*`, approval subject `CUSTOMER_REFUND`, tray kind `CUSTOMER_REFUND`, exports, `V20261225130000`; TC-SAL-060-01..067-03 api, TC-SAL-067-20..24 database, TC-SAL-038-44 (random), TC-REP-025-10, e2e TC-SAL-064-10 and 060-02. Revised: UC-SAL-010, UC-SAL-033, UC-SAL-069 answer `SAL_HAS_REFUNDS` (TC-SAL-010-30, 010-31, 033-20, 069-20); UC-SAL-029 stops an abono at what the notes leave of a sale's total (TC-SAL-029-40), and UC-SAL-009 a withholding (TC-SAL-009-40, BR-SAL-050). UC-SAL-041 asks the hold in the note's service too (`SAL_HAS_REFUNDS`, TC-SAL-041-30) |
| UC-SAL-068..069 | Implemented 2026-12-25 (V344 T-REF part 5a; backend and web): `POST /api/v1/receipts/{id}/confirm-cheque` and `/unconfirm-cheque`, TC-SAL-068-02..09 and TC-SAL-069-01..03 api, TC-SAL-068-01 e2e; UC-SAL-007 (the filter `awaitingConfirmation`, TC-SAL-007-08, 007-09), UC-SAL-008, UC-SAL-010 (TC-SAL-010-16), UC-SAL-011 (TC-SAL-011-23) and UC-SAL-012 (TC-SAL-012-15) revised. The refund side of BR-SAL-053, and UC-SAL-069's refusal under a live refund, are built with part 5b (UC-SAL-060..067) |
| UC-SAL-027..033 | Implemented (backend and web) 2026-12-12 (slice 15c, stages 1 to 4; lane A of the parity sprint): the web built in slice 15d stage 3 (commit 1c8dd2bd): the list and the request forms of "Notas de cargo y abono", a note's page with approve, reject, withdraw and void, its print, and the returned cheque's "Cargar comisión al cliente" dialog on the receipt's page; e2e spec `sales.customer-notes.spec.ts` written by TC id. Not built: the receipt form listing cargos as documents to collect, the receivables aging and the customer's page showing them (B-013) (UC-SAL-027 only:) Revision UX-19 (`barred` on each queue item, BR-APR-008): backend built 2026-12-21 (track `api-queues`, TC-SAL-027-05), web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): UC-SAL-027: web adopts `barred` (a reason line under the status). |
| UC-SAL-034..041 | Implemented (backend and web) 2026-12-12 (slice 15d, stages 2 to 6; lane A3 of the parity sprint): credit notes (`NCV`) with their certification (NCRE) in the simulator and their row in the sales book; the refund forms `SALDO`, `EFECTIVO` (the till's co-signature, BR-SAL-042) and `BANCO` (V20261213920100); the return of goods to stock at the sale's cost (V20261213600000); the credit note on a customer's advance (V20261213960100); the debit note (`NDV`, UC-SAL-037, `POST /api/v1/sale-notes/debit`, V20261213960000, authorised only on a live, certified sale, V20261213970100). The web (slice 15d stage 3, commit 1c8dd2bd, and stage 5): the lists, the credit and debit request forms, a note's page with authorise, reject, withdraw and void, its print and the sale page's notes; e2e specs `sales.sale-notes.spec.ts`, `sales.sale-note-refunds.spec.ts`, `sales.sale-debit-notes.spec.ts` and `sales.advance-notes.spec.ts` written by TC id. Not built: the receipt form's pick of a debit note, the receipt page's `debitApplications`, an NDV in the cash-flow projection and the aging index on its `due_date` (B-020); the names and links the web waits for in the notes' responses (B-013) (UC-SAL-034 only:) Revision UX-19 (`barred` on each queue item, BR-APR-008): backend built 2026-12-21 (track `api-queues`, TC-SAL-034-03), web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): UC-SAL-034: web adopts `barred` (a reason line under the status). V344 T-REF stage 1 (backend 2026-12-24): no credit note to the consumer final at the request (UC-SAL-036 E3), at the authorisation (UC-SAL-038 E5) and in the database (`V20261224100000`, V344:R-74); TC-SAL-036-19, 20, TC-SAL-038-23, 24; T-TILL stage 3 (web 2026-12-24): no note is offered on such a sale, and the form opened on one shows why; the form also offers a customer's cash sales and opens from the counter (UC-SAL-036 A4; TC-SAL-036-50, 51). V344 T-REF stage 2 (2026-12-24): a `BANCO` note's reference is claimed as `TRANSFERENCIA` at the request and freed by its rejection, withdrawal, cancellation and the certifier's rejection (BR-TRE-018; TC-SAL-036-21, TC-SAL-041-09). V344 T-NOTE stage N3 (2026-12-25, backend and web): what happened to the goods on UC-SAL-036 (E11, A7) and in every answer of a note (TC-SAL-036-62, -63). |
| UC-SAL-048 | Retired 2026-12-15 (V270 slice A3): the endpoint, its dialog and its test cases are removed; the use case file keeps the id. Built until then in slice 20f (2026-12-12) |
| UC-SAL-070 | Implemented (backend and web) 2026-12-25 (V344 T-NOTE stage N2): `POST /api/v1/sale-notes/credit/preview`, TC-SAL-070-01..03 api; the form's review step and the pending note's block (`bba-note-posting`), TC-SAL-036-64..68, TC-SAL-035-03, TC-SAL-038-51 e2e; since stage N3 it checks the goods fields (TC-SAL-036-62) |

**Slice 21b** (designed 2026-12-11 with the text of slices 20 and 21) changed built use cases of this file, each marked in its text: UC-SAL-003 (21b: A16, E28, a sale naming a contract, tested by TC-SAL-046-02, TC-SAL-046-03 and TC-BIL-010-02) and UC-SAL-004 (21b: A5, the pre-invoice `ANULADA`, TC-BIL-010-05, TC-BIL-010-06). Slice 20f's changes to UC-SAL-003 (A17), UC-SAL-004 (E18), UC-SAL-006 and UC-SAL-025 were removed by V270 slice A3. The batch billing is `UseCase-BIL.md`.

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

- [UC-SAL-034: List the sales' fiscal notes](SAL/UC-SAL-034.md)

- [UC-SAL-035: See a sale's fiscal note](SAL/UC-SAL-035.md)

- [UC-SAL-036: Request a credit note on a sale](SAL/UC-SAL-036.md)

- [UC-SAL-037: Request a debit note on a sale](SAL/UC-SAL-037.md)

- [UC-SAL-038: Authorise a sale's note](SAL/UC-SAL-038.md)

- [UC-SAL-039: Reject a sale's note](SAL/UC-SAL-039.md)

- [UC-SAL-040: Withdraw a sale's note](SAL/UC-SAL-040.md)

- [UC-SAL-041: Cancel a sale's note within its month](SAL/UC-SAL-041.md)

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

**T-TILL stage 1** (built 2026-12-24, web only; `docs/decisions/lists/v344/T-TILL.md` 4.1): UC-SAL-003 A11 steps 6 and 7, leaving the counter with an open ticket. `PageLeave` (`@bba/core`) holds the state of the page on show (free, open, busy) and the browser's prompt; `leaveGuard` (`@bba/ui/leave-guard`) is on the counter's route; the shell's sign-out and company switch read the same state; the router restores the history after a refused Back (`canceledNavigationResolution: 'computed'`, app-wide). No other form uses it yet. Specs: `page-leave.spec.ts`, `leave-guard.spec.ts`; e2e TC-SAL-003-97..99.

**T-TILL stage 2** (built 2026-12-24, web only; `docs/decisions/lists/v344/T-TILL.md` 4.2 and the credit text of 4.3): UC-SAL-003 A4, A11 step 8 and E9, the counter's payment panel: the receiver, the subtotal before a discount, the consumer final's one notice (`finalConsumerNotice` in `sale-rules.ts`: the warning from Q2,500.00 with "Emitir factura" disabled, the hint below it at payment), "Identificar al cliente" (`bba-combobox` `focus()` now selects its text) and, for `customer.create`, the request link; the associate's credit text. The hint states V344:R-74 and R-74a, whose server side is track T-REF's. Unit: `sale-rules.spec.ts`; e2e TC-SAL-003-55 (changed), -100, -101. Also: room above the password field of "Cambiar empresa" (stage 1's warning line touched its label).

**T-REF stage 4** (built 2026-12-24, backend and the note's page; `docs/decisions/lists/v344/T-REF.md`, REF-B): BR-SAL-050. UC-SAL-036 and UC-SAL-038 take a paid or part-paid credit sale (TC-SAL-036-41, TC-SAL-038-35..45), UC-SAL-041, UC-SAL-010, UC-SAL-011, UC-SAL-012 and UC-SAL-033 settle what is owed (TC-SAL-041-10..12, TC-SAL-010-13..15, TC-SAL-011-21, -22, TC-SAL-012-21..23, TC-SAL-033-10), UC-SAL-002 answers `refundOwed` and `creditNoteAvailable` and UC-SAL-001 takes `creditable` (TC-SAL-002-09, -10), UC-SAL-025 shows `REFUND_TRANSFER` (TC-SAL-025-08), UC-CLI-002 `refundsOwed` (TC-CLI-002-07), UC-COA-007 the role `CUSTOMER_REFUNDS_PAYABLE`. In `sales`: `sal.SaleRefundPayables` (the only writer of `customer_refund_movement`), `SaleCollections` (`settled`, `refundFigures`, `noteTaken`); database `V20261224120000`; the demo's account 211020114; plans in `SaleRefundPayablePlanTest` (volume). **Not built:** the refund document and the cheque's confirmation (stage 5), the void of a collected sale (stage 6); the web's note form and sale page follow in T-NOTE stage N1.

**T-NOTE stage N2, backend** (built 2026-12-25; `docs/decisions/lists/v344/T-NOTE.md`, N-108): UC-SAL-070 (`POST /api/v1/sale-notes/credit/preview`) and `posting` on a pending note's `GET` (UC-SAL-035, UC-SAL-038), one code for preview, request and authorisation (`SaleNotePosting`) and one database function for a return's cost (`V20261225110000`). api tests TC-SAL-070-01..03, TC-SAL-035-02, TC-SAL-038-50.

**T-NOTE stage N2, screens** (built 2026-12-25, web): one block (`bba-note-posting`) on the credit note's review step (UC-SAL-070 A1, UC-SAL-036 A6) and on a pending note's page (UC-SAL-035, UC-SAL-038); the refund of a credit sale named by the split; "Todas" reachable at 375 px. TC-SAL-036-64..68, TC-SAL-035-03, TC-SAL-038-51. The debit note's form has no review (its entry is seen on the pending note).

**T-NOTE stage N3, backend** (built 2026-12-25; `docs/decisions/lists/v344/T-NOTE.md`, N-103): `sale_note.goods_outcome` and `goods_reference` (`V20261225140000`), required when a credit note takes units back and refused otherwise, by the request, the preview and the database (UC-SAL-036 E11, UC-SAL-070, UC-SAL-035, BR-SAL-039); api tests TC-SAL-036-62, TC-SAL-036-63.

**T-NOTE stage N3, screens** (built 2026-12-25, web): the credit note's form asks "¿Qué pasó con la mercadería?" and the receipt's number while units come back, "Quedan unidades con el cliente" stops it (UC-SAL-036 A7); the review (UC-SAL-070 A1) and the note's page and print (UC-SAL-035) show both. TC-SAL-036-69..73, TC-SAL-035-04. The counter has no note request of its own: its cash refund is this form (UC-SAL-036 A4).

**T-NOTE stage N4, backend** (built 2026-12-25; `docs/decisions/lists/v344/T-NOTE.md`, V344:N-103b): the void of a sale with goods says what happened to them, by the request and the database (UC-SAL-004 E23, `V20261225160000`, BR-SAL-039); `GET /sales` and `GET /sales/{id}` answer `voidReturnsGoods`, `goodsOutcome`, `goodsReference`; api tests TC-SAL-004-40..46. The web (`VoidSaleDialogComponent` on the sale's page, the only screen that voids a sale, `sale.void_till` included; `bba-goods-question` shared with the credit note form; e2e TC-SAL-004-47): built 2026-12-25.

**T-TILL stage 3** (built 2026-12-24, web only; `docs/decisions/lists/v344/T-TILL.md` 4.3 to 4.5): the sale to the consumer final takes no note (`creditNoteOffered`, `cashNoteOffered`; the sale's page, UC-SAL-002 A5; the note form), the store supervisor's "Anular venta" (`voidOffer` and `coveredByTill` in `sale-rules.ts`, UC-SAL-004 A6), "Devoluciones y notas" at the counter and the picker's cash sales (UC-SAL-036 A4), the menu's search word. The texts of `SAL_VOID_WINDOW_CLOSED` and `SAL_FEL_CANCEL_REFUSED` no longer advise a credit note: they cannot know the customer. Unit: `sale-rules.spec.ts`, `sale-note-rules.spec.ts`; e2e TC-SAL-002-20, 21 (`sales.invoices.spec.ts`), TC-SAL-036-50, 51 (`sales.sale-note-refunds.spec.ts`), `menu.rail.spec.ts`.

**T-NOTE stage N1** (built 2026-12-25, web and the list's search; `docs/decisions/lists/v344/T-NOTE.md`): V344 N-107 (UC-SAL-001 `q` takes the DTE's series, "series-number" and authorisation, TC-SAL-001-07; UC-SAL-036 A4 and UC-SAL-037 find the sale by search, the customer optional, TC-SAL-036-60), N-109 (UC-SAL-036 A5, TC-SAL-036-61), the web of BR-SAL-050 (a paid credit sale takes a note from the screens, the split before sending, "Por devolver al cliente" on the sale's page) and the advice past a note's term (UC-SAL-041 A1, TC-SAL-041-20). **Not built** by N1: what happened to the goods (N-103), why an action is unavailable on the sale's page (N-110).

**V344 T-NOTE stage N4** (built 2026-12-25, web only; N-110): the sale's page keeps a note button or "Anular venta" that is not available, disabled with its reason, and "Saldo" says what lowered it, "Pagada" only when collections cover the total (UC-SAL-002 A6, A7; `pageNoteOf`, `voidOffer`, `balanceCuts`). "Facturas de venta" reads "Pagada" the same way (`paidByCollections`). Unit: `sale-rules.spec.ts`, `sale-note-rules.spec.ts`; e2e TC-SAL-002-30 (`sales.sale-notes.spec.ts`).

**T-REF stage 6, readers and web** (built 2026-12-25; `docs/decisions/pending.md`, "V344: the void of a collected credit sale"): a sale's total counts as 0 once voided in its balance (UC-SAL-001, UC-SAL-002), the aging and statement (UC-SAL-006, UC-SAL-025), a contract's sales (UC-SAL-046), the refunds (UC-SAL-062) and the cash-flow readers (UC-REP-027, UC-TRE-039, UC-TRE-040), so a voided sale shows again only when it owes (BR-SAL-050); the statement's transfer names the refund that caused it. Web: "Anular venta" follows `voidBlockedBy` and its confirmation says `voidWouldOwe`; the voided sale that owes (banner, "Registrar cobro" without IVA withheld, "Anulada, con saldo"), no balance-after on a voided sale's returned cheque, no abono on it: only a money receipt settles it (V344:R-79b), and an associate's is collected by hand, never by the payroll batch (V344:R-79c). TC-SAL-002-22, TC-SAL-006-11, TC-SAL-025-09, TC-SAL-025-10 and TC-SAL-064-12.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-SAL-001..013 (UC-SAL-011 also with `bank.read` and `bank.reconcile`), UC-SAL-020..026 (UC-SAL-025 also with `receipt.read`), UC-SAL-046..049, UC-SAL-050..059, UC-SAL-060..067 (UC-SAL-063 also with `bank.read`), UC-SAL-068, UC-SAL-069 (both with `bank.read`) |
| `AUTH_UNAUTHENTICATED` | 401 | UC-SAL-001..013, UC-SAL-020..026, UC-SAL-046..048, UC-SAL-050..059, UC-SAL-060..069 |
| `CSRF_TOKEN_INVALID` | 403 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-053, UC-SAL-055, UC-SAL-056, UC-SAL-057, UC-SAL-068, UC-SAL-069, UC-SAL-063..067 |
| `FIN_EXPORT_TOO_LARGE` | 422 | UC-SAL-005 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-011, UC-SAL-053, UC-SAL-056; UC-SAL-063 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-011, UC-SAL-053, UC-SAL-056; UC-SAL-063 |
| `SAL_CHEQUE_ALREADY_CONFIRMED` | 409 | UC-SAL-068 |
| `SAL_CHEQUE_NOT_CONFIRMED` | 409 | UC-SAL-069 |
| `SAL_RECEIPT_NOT_CHEQUE` | 422 | UC-SAL-068, UC-SAL-069 |
| `SAL_HAS_REFUNDS` | 409 | UC-SAL-010, UC-SAL-033, UC-SAL-041, UC-SAL-069 |
| `SAL_REFUND_ABOVE_PAYABLE` | 422 | UC-SAL-063, UC-SAL-064 |
| `SAL_REFUND_CHEQUE_UNCONFIRMED` | 409 | UC-SAL-063, UC-SAL-064 |
| `SAL_REFUND_NOTE_PENDING` | 409 | UC-SAL-063, UC-SAL-064 |
| `SAL_REFUND_STATUS_INVALID` | 409 | UC-SAL-064..067 |
| `INV_INSUFFICIENT_STOCK` | 422 | UC-SAL-003 |
| `INV_MOVEMENT_BEFORE_LAST` | 409 | UC-SAL-003, UC-SAL-004 |
| `INV_PRODUCT_KIND_CHANGED` | 409 | UC-SAL-003 (E19, since slice 12a stage 2b) |
| `INV_PRODUCT_NOT_FOR_SALE` | 422 | UC-SAL-003 (E20, revision 12a-2, built 2026-12-03) |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-SAL-003, UC-SAL-009, UC-SAL-011, UC-SAL-056 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-SAL-003 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-SAL-003, UC-SAL-009, UC-SAL-011, UC-SAL-056 |
| `JRN_PERIOD_CLOSED` | 409 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-056 |
| `JRN_PERIOD_MISSING` | 409 | UC-SAL-003, UC-SAL-009, UC-SAL-011, UC-SAL-056 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-SAL-004, UC-SAL-010 (BR-APR-007); UC-SAL-012 (`RECEIPT_RETURN`, 10a-2), UC-SAL-010 (A4, a batch receipt's applier); UC-SAL-067 (`CUSTOMER_REFUND`: preparer and approver) |
| `SAL_STORE_CREDIT_BATCH_PENDING` | 409 | UC-SAL-053 (E2) |
| `SAL_STORE_CREDIT_EMITTER_NOT_APPLY` | 403 | UC-SAL-056 (E3) |
| `SAL_STORE_CREDIT_HOLD_INVALID` | 422 | UC-SAL-057 (E3) |
| `SAL_STORE_CREDIT_INVOICE_CHANGED` | 409 | UC-SAL-055 (E4), UC-SAL-056 (E8) |
| `SAL_STORE_CREDIT_MONTH_INVALID` | 422 | UC-SAL-053 (E3) |
| `SAL_STORE_CREDIT_NOTHING_DUE` | 422 | UC-SAL-053 (E4) |
| `SAL_STORE_CREDIT_PAY_DATE_INVALID` | 422 | UC-SAL-056 (E5) |
| `SAL_STORE_CREDIT_RETURN_INVALID` | 422 | UC-SAL-055 (E3) |
| `SAL_STORE_CREDIT_STATUS_INVALID` | 409 | UC-SAL-055 (E5), UC-SAL-056 (E2) |
| `SAL_STORE_CREDIT_TOTAL_MISMATCH` | 422 | UC-SAL-056 (E4) |
| `TRE_ENTRY_RECONCILED` | 409 | UC-SAL-004, UC-SAL-010 (BR-TRE-013, raised by treasury through `ledger.api.EntryVoidHolds`; built with 10a); UC-SAL-012 (10a-2) |
| `TRE_LINE_AMOUNT_MISMATCH` | 422 | UC-SAL-011 (10a-2, raised by treasury) |
| `TRE_LINE_STATUS_INVALID` | 409 | UC-SAL-011 (10a-2, raised by treasury) |
| `TRE_REFERENCE_DUPLICATE` | 409 | UC-SAL-009 (E13); UC-SAL-056 (E9); UC-SAL-063 (E6) |
| `TRE_STATEMENT_PREVIOUS_OPEN` | 409 | UC-SAL-011 (10a-2) |
| `TRE_STATEMENT_STATUS_INVALID` | 409 | UC-SAL-011 (10a-2) |
| `PAGE_SIZE_INVALID` | 400 | UC-SAL-001, UC-SAL-005, UC-SAL-006, UC-SAL-007, UC-SAL-013, UC-SAL-046, UC-SAL-049, UC-SAL-051 |
| `POS_SESSION_REQUIRED` | 409 | UC-SAL-003, UC-SAL-009 (7d, built; BR-POS-004) |
| `QUERY_PARAM_INVALID` | 400 | UC-SAL-001, UC-SAL-005, UC-SAL-006, UC-SAL-007, UC-SAL-013, UC-SAL-020, UC-SAL-025, UC-SAL-026, UC-SAL-046, UC-SAL-049, UC-SAL-050, UC-SAL-051, UC-SAL-058, UC-SAL-059; UC-SAL-060, UC-SAL-062 |
| `RESOURCE_NOT_FOUND` | 404 | UC-SAL-002, UC-SAL-004, UC-SAL-008, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-021, UC-SAL-023, UC-SAL-024, UC-SAL-025, UC-SAL-046, UC-SAL-052, UC-SAL-054, UC-SAL-055, UC-SAL-056, UC-SAL-057, UC-SAL-058, UC-SAL-059, UC-SAL-068, UC-SAL-069, UC-SAL-061, UC-SAL-064..067 |
| `SAL_ADVANCE_ABOVE_BALANCE` | 422 | UC-SAL-003 (E29, 14f) |
| `SAL_ADVANCE_APPLIED` | 409 | UC-SAL-004 (E19, 14f) |
| `SAL_ADVANCE_NOT_APPLICABLE` | 422 | UC-SAL-003 (E30, 14f) |
| `SAL_CERTIFIER_NOT_CONFIGURED` | 503 | UC-SAL-003, UC-SAL-004 |
| `SAL_FEL_ISSUER_INCOMPLETE` | 409 | UC-SAL-003 (E31, 23e) |
| `SAL_CONTRACT_NOT_IN_FORCE` | 422 | UC-SAL-003 (E28, 21b, designed) |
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
| `SAL_IN_STORE_CREDIT_BATCH` | 409 | UC-SAL-004 (E21, V344 T-REF) |
| `SAL_LIST_PRICE_CHANGED` | 409 | UC-SAL-003 (E23, 12d) |
| `SAL_PRICE_COSIGNATURE_REQUIRED` | 422 | UC-SAL-003 (E21, 12d) |
| `SAL_RECEIPT_ABOVE_BALANCE` | 422 | UC-SAL-009; UC-SAL-012 (10a-2) |
| `SAL_RECEIPT_STATUS_INVALID` | 409 | UC-SAL-010; UC-SAL-011, UC-SAL-012 (10a-2, `DEVUELTO`, `CONTABILIZADO`), UC-SAL-068, UC-SAL-069 |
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
| `SAL_STATUS_INVALID` | 409 | UC-SAL-004 |
| `SAL_SYSTEM_ACCOUNT_MISSING` | 422 | UC-SAL-003, UC-SAL-009 (`CASH`) |
| `SAL_VOID_WINDOW_CLOSED` | 422 | UC-SAL-004 |
| `SERVICE_UNAVAILABLE` | 503 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-053, UC-SAL-055, UC-SAL-056, UC-SAL-057, UC-SAL-068, UC-SAL-069, UC-SAL-063..067 |
| `SORT_FIELD_INVALID` | 400 | UC-SAL-001, UC-SAL-006, UC-SAL-007, UC-SAL-013, UC-SAL-020, UC-SAL-026, UC-SAL-046, UC-SAL-049, UC-SAL-051; UC-SAL-060, UC-SAL-062 |
| `VALIDATION_FAILED` | 400 | UC-SAL-003, UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-022, UC-SAL-023, UC-SAL-024, UC-SAL-053, UC-SAL-055, UC-SAL-056, UC-SAL-057, UC-SAL-068, UC-SAL-069, UC-SAL-063..065, UC-SAL-067 |
| `VERSION_CONFLICT` | 412 | UC-SAL-004, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-023, UC-SAL-024, UC-SAL-055, UC-SAL-056, UC-SAL-057, UC-SAL-068, UC-SAL-069, UC-SAL-064..067 |
| `VERSION_REQUIRED` | 428 | UC-SAL-004, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-023, UC-SAL-024, UC-SAL-055, UC-SAL-056, UC-SAL-057, UC-SAL-068, UC-SAL-069, UC-SAL-064..067 |

`PER_DOCUMENTS_PENDING` (409) is raised by UC-PER-003 (E7, 7b-1), asked of this module. `CLI_HAS_BALANCE` (409) is raised by UC-CLI-008 (E5), asked of this module's `CustomerHolds`; `JRN_ENTRY_BELONGS_TO_DOCUMENT` (409) by UC-JRN-004 for a sale's, a receipt's or (10a-2) a return's entry (TC-SAL-011-15).

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE` (7b-2: a sale named twice in a receipt), `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added: a bank account in another currency is `REFERENCE_NOT_ALLOWED` on `receivedIn.bankAccountId`, a discount above the subtotal `OUT_OF_RANGE` with `params.max`, a sale date beyond the certifier's tolerance `OUT_OF_RANGE` with `params.min`.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `sale.read` | UC-SAL-001, UC-SAL-002, UC-SAL-006 (7b-2), UC-SAL-020, UC-SAL-021 (15a), UC-SAL-025 (15a, with `receipt.read`), UC-SAL-026 (14f), UC-SAL-046 (21b); the receivables balances on the customer screens (UC-CLI-001, UC-CLI-002, 7b-1) | `ADMIN`, `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`; from 7d `CAJERO` |
| `store_credit.read` | UC-SAL-049 (V270 slice A1, `GET /api/v1/store-credit/plans`), UC-SAL-050, UC-SAL-051, UC-SAL-052, UC-SAL-054, UC-SAL-058, UC-SAL-059 (slice A2); declared by `partners` (UC-CLI-026), used here | `ADMIN`, `COM_GER`, `FIN_GER`, `TESORERIA`, `CONTADOR`, `AUDITOR`, `RRHH` |
| `store_credit.prepare` | UC-SAL-053, UC-SAL-055, UC-SAL-057 (V270 slice A2, new, declared by `sales`) | `ADMIN`, `COM_GER` |
| `store_credit.post` | UC-SAL-056 (V270 slice A2, new, declared by `sales`; with `bank.read`, not asked by the close without deductions, A6); never the person who emitted the batch | `ADMIN`, `TESORERIA`, `FIN_GER` |
| `sale.create` | UC-SAL-003, UC-SAL-022, UC-SAL-023, UC-SAL-024 (15a: quotes, the approved list) | `ADMIN`, `VENTAS_AUX`, `CONTADOR`; from 7d `CAJERO`; a cash sale in Caja, by card or mixed also needs an open cash session (`cash.operate`, BR-POS-004) |
| `sale.void` | UC-SAL-004 (new with 7b-1) | `ADMIN`, `FIN_GER` |
| `sale.void_till` | UC-SAL-004 A6 (V344:R-74a, new with V344 T-REF stage 1; with `sale.read`): only a cash sale to the consumer final counted in an open cash session | `SUPERVISOR_TIENDA`; `ADMIN` through "every code" |
| `report.read` | UC-SAL-005 | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `receipt.read` | UC-SAL-007, UC-SAL-008 (new with 7b-2); UC-SAL-025 (15a, with `sale.read`); a sale's `receipts` (UC-SAL-002) and the customer's receipts (UC-CLI-002) | `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR`; from 7d `CAJERO` |
| `receipt.create` | UC-SAL-009 (new with 7b-2); a bank form needs `bank.read` too; from 7d a cash receipt needs an open cash session (`cash.operate`, BR-POS-004; `TESORERIA` holds it, the user's decision 2026-11-26) | `ADMIN`, `TESORERIA`, `CONTADOR`; from 7d `CAJERO` |
| `receipt.void` | UC-SAL-010 (new with 7b-2); UC-SAL-012 (10a-2, never the return's author) | `ADMIN`, `FIN_GER` |
| `receipt.confirm_cheque` | UC-SAL-068, UC-SAL-069 (new with V344 T-REF part 5a; with `bank.read`) | `ADMIN`, `TESORERIA` |
| `customer_refund.read` | UC-SAL-060, UC-SAL-061, UC-SAL-062 (new with V344 T-REF part 5b); the tray's `CUSTOMER_REFUND` kind (UC-REP-025) | `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `customer_refund.prepare` | UC-SAL-063 (with `bank.read`), UC-SAL-066 | `ADMIN`, `TESORERIA` |
| `customer_refund.approve` | UC-SAL-064, UC-SAL-065 | `ADMIN`, `FIN_GER` |
| `customer_refund.void` | UC-SAL-067 | `ADMIN`, `FIN_GER`, `CONTADOR` |
| `price_override.approve` | UC-AUTH-015's purposes `PRICE_OVERRIDE` and `SALE_DISCOUNT` (the co-signer's code, new with slice 12d); consumed by UC-SAL-003 | `ADMIN`, `FIN_GER`, `SUPERVISOR_TIENDA` (since slice 15b, D8; `COM_GER` until then) |
| `price_override.read` | UC-SAL-013 (new with slice 12d) | `ADMIN`, `FIN_GER`, `AUDITOR`, `COM_GER`, `SUPERVISOR_TIENDA` (slice 15b) |
| `receipt.return` | UC-SAL-011 (new with 10a-2, declared and seeded with its backend, 2026-11-27); from a statement line also `bank.read` and `bank.reconcile` | `ADMIN`, `TESORERIA`, `FIN_GER` |
| `customer_note.create` | UC-SAL-029, UC-SAL-032 (15c) | `ADMIN`, `CONTADOR`, `TESORERIA` |
| `customer_note.approve` | UC-SAL-030, UC-SAL-031, UC-SAL-033 (15c) | `ADMIN`, `CONTADOR`, `FIN_GER` |

`sale.review` and `sale.approve` are not used: a sale needs no approval (`PERMISSIONS.md`).

Since slice 15c, entity type `customer_note`: `customer_note.request` (INFO), `customer_note.approve` (CRITICAL), `customer_note.reject` (WARNING), `customer_note.withdraw` (INFO), `customer_note.void` (CRITICAL); the receipts' and returns' entries list the cargos they apply to.

Audit actions written by this module, entity type `sale`:

- `sale.issue`, `sale.certify` (INFO);
- `sale.reject` (WARNING), `sale.void_request` (WARNING), `sale.void_refused` (WARNING);
- `sale.void` (CRITICAL, BR-AUD-002);
- since 21b `sale.issue` carries `contractId` and, for a pre-invoice's sale, `billBillId`.

Since slice 12d, `sale.issue` carries `discountKind`, `associateRate` and `cosignedLines`; the co-signatures themselves are audited by `auth` (`auth.cosign`, `auth.cosign_failed`, `auth.cosign_alert`, UC-AUTH-015).

From 7b-2, entity type `receipt`: `receipt.record` and `receipt.void` (INFO, as the supplier payment's `supplier_payment.void`; BR-AUD-002 names no receipt event); since 10a-2 (built 2026-11-27), `receipt.return` and `receipt.return_void` (INFO, entity type `receipt`, the return's id in `after`), and treasury's `bank_match.create` for a return recorded from a line; and `report.export` (entity type `report`) for the aging's CSV (UC-SAL-006 A4).

The lines are summarised (the totals and the number of lines), never copied whole. The worker writes with actor type `system`. The ledger writes `journal_entry.post` and `journal_entry.void` for the entries (UC-JRN).

**V338, C-BIL-1 (T-UI U5, web only, 2026-12-19).** The sale's page returns to the list or cash session it was opened from, links its entries with a way back that returns the focus to the link, and gives the focus back to "Imprimir ticket" after the print dialog (UC-SAL-002 A4, TC-SAL-002-08).
