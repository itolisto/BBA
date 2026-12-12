# UseCase-PAY

## Module Overview

The company's supplier invoices and what it owes its suppliers. The accountant records the invoice a supplier issued (its FEL DTE), directly or billing an approved purchase order, and it is in the books at once: its journal entry is posted in the same transaction through `ledger.api.Postings` (ADR-0016), its inventory lines bring their stock in through `inventory.api.StockEntries`, and the order it bills is marked FACTURADA_PARCIAL or FACTURADA (BR-PUR-004). A finance manager may void an invoice recorded by mistake while nothing is paid on it and its stock has not moved since (BR-PAY-011). The payables are aged by supplier at a date (BR-PAY-007). From increment 6c-2 the treasurer prepares a supplier payment of one or more of a supplier's invoices from one of the company's bank accounts, and a finance manager approves it, which posts it, or rejects it; a posted payment can be voided (BR-PAY-006, BR-PAY-017..019). Backend module `purchasing`, package `com.bbacore.purchasing.pay` (the purchase orders are `purchasing.pur`, UC-PUR). Web area `purchasing` ("Compras"), routes `/compras/facturas/...` ("Facturas de proveedor"), `/compras/cuentas-por-pagar` ("Cuentas por pagar") and, with 6c-2, `/compras/pagos/...` ("Pagos a proveedores").

Written 2026-11-23 (roadmap increment 6c-1, approved by the user: "Approved, yes write c-16, continue"; c-16 answered (b) on the answer page: the stock of an invoice enters on the day it is recorded, BR-INV-011). UC-PAY-006..011 written 2026-11-23 (increment 6c-2; the list approved with the 6c list, the fork answered "prepare, then approve", the reference answered "At prepare"). UC-PAY-011 (reject) is the one id added to the approved list: a use case has one endpoint, and approving and rejecting are two (as UC-SUP-006 and UC-SUP-007, UC-INV-010 and UC-INV-011, UC-PUR-007 and UC-PUR-008).

**Prices include IVA**, as the DTE shows them. A line's unit price is the price on the supplier's DTE, IVA included; its amount is split into base and IVA per line when the invoice claims IVA credit, and only a supplier in the `GENERAL_12` regime gives it (BR-PAY-008, which rests on the pending answers a-04 and c-14). Quetzales only (`GTQ`), as purchase orders: a supplier whose currency is USD is still invoiced in quetzales until increment 10.

**Every invoice is a payable.** The prototype's "Contado" condition (an invoice paid by the bank in its own entry) is not ported: a cash purchase is an invoice and then a payment (UC-PAY-008, increment 6c-2).

Not written yet, with where each belongs:

- The supplier's statement of account (the prototype's "Estado de cuenta" of the supplier file, V136 L6158): designed and built with slice 15a (2026-12-07; UC-PAY-030, BR-PAY-040), over a range with its opening, its movements, its closing and the open invoices, printed by the browser and as a CSV; the supplier's page lists its invoices and payments (UC-SUP-002) and links to it.
- Not in increment 6c-2 (designed and built 2026-11-23): ISR withholding at payment and its payment to SAT (below); a cheque register and cheque printing; bank reconciliation (built with increment 10a, the treasury module, UC-TRE-009..025); payments in dollars (increment 10); changing or withdrawing a pending payment (a wrong one is rejected and prepared again, BR-PAY-017); scheduled or batch payments.
- ISR withholding on suppliers, its records and its payment to SAT (BR-PAY-004, BR-PAY-005, BR-TAX-009): a later increment, after the answers a-01 and a-15..a-17. Until then an invoice of a supplier whose ISR must be withheld is refused (BR-PAY-010). When withholding posts to the supplier's own ISR withheld account (`isr_withheld_account_id`), that account needs the test of BR-SUP-010 beside the role `ISR_WITHHELD`, at save and at posting, as the payables and IVA credit accounts have now (`partners.api.SupplierAccounts` gains the kind).
- IVA withholding (a-09, BR-TAX-011): later. IDP on fuel (a-13, a-14, BR-TAX-024): since slice 17-rest stage 5 (2026-12-10) an invoice may carry the DTE's IDP, outside its lines and its IVA base, debited to the role `FUEL_IDP` (BR-TAX-030, provisional on a-66; UC-PAY-003's revision "17-rest stage 5").
- Expenses without a supplier invoice (the prototype's "Gastos", L1161): a later increment. The Libro de Compras is UC-REP-001 (designed 2026-11-28, built 2026-11-30, slice 11a-1), served by `reporting`, which reads this module's tables directly.
- The fixed-asset record of an `ACTIVO_FIJO` line: since slice 19a stage 2 (2026-12-08) posting such a line creates its pending assets through `purchasing.api.FixedAssetIntake`, implemented by `assets` (UC-AST-004; the revisions "19a stage 2" of UC-PAY-003, UC-PAY-004, UC-PAY-012 and UC-PAY-014 below).
- Importing DTEs from SAT: designed with increment 10b (2026-11-27, `UseCase-INT.md`, UC-INT-001..006), the import and the analysis built with its stage 1 (UC-INT-001..003, UC-INT-006), the record with stage 2 (UC-INT-004, UC-INT-005, built 2026-11-28), the web 2026-11-28; it records invoices through this module's record, unchanged, by the `purchasing.api` described in "What increment 10b adds" below, so every check of UC-PAY-003 applies to it.
- Opening stock, adjustments and counts: the inventory module's own use cases (increment 6); until then a void refused because the stock moved (UC-PAY-004 E5) has no correction but a supplier credit note.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `supplier_invoice` | tenant, RLS (owner `purchasing`) | `number` (`CMP-YYYY-NNNNNN`, BR-NUM-002, the year of `invoice_date`, unique per tenant, never changes), `supplier_id` (a composite foreign key to `supplier`), `dte_series`, `dte_number` (1 to 20 of `[A-Za-z0-9-]`, as typed), `dte_series_key`, `dte_number_key` (stored generated columns, the two upper-cased, for BR-PAY-002's index), `dte_authorization` (nullable `uuid`), `invoice_date` (not before 2026-01-01), `due_date` (`invoice_date` plus the supplier's credit days at recording, frozen; BR-PAY-007), `stock_date` (the business date, Guatemala, of the recording; BR-INV-011), `branch_id`, `cost_center_id`, `business_line_id`, `project_id` (each nullable but the branch, each a composite foreign key to its dimension's table; the business line and the project added by the user, 2026-11-23), `purchase_order_id` (nullable, a composite foreign key to `purchase_order`), `vat_credit` (boolean), `vat_rate_bp` (the IVA rate in basis points on `invoice_date`, stored whether or not credit is claimed), `currency` (`GTQ`, by a check), `total`, `base_total`, `vat_total` (cents; since slice 17-rest stage 5 with `idp`, cents 0 or more, default 0, BR-TAX-030: `total = base_total + vat_total + idp`), `line_count` (1 to 50), `notes` (null or 1 to 500), `status` (`CONTABILIZADA`, `ANULADA`), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by`; standard columns. Slice 11a-1 (designed and built 2026-11-28) adds `dte_type`, `dte_type_inferred`, `supplier_nit` and `supplier_name` ("What slice 11a-1 adds") |
| `supplier_invoice_line` | tenant, RLS (owner `purchasing`) | `invoice_id`, `line_no` (1 to 50), `kind` (`INVENTARIO`, `ACTIVO_FIJO`, `GASTO`), `purchase_order_id` and `order_line_no` (both null on a direct invoice; on an order's invoice the header's order and one of its lines, a composite foreign key to `purchase_order_line`), `product_id` (an `INVENTARIO` line's only), `description` (null or 1 to 200; required unless `INVENTARIO`), `account_id` (an `ACTIVO_FIJO` or `GASTO` line's only; an `INVENTARIO` line posts to the `INVENTORY` role's account, which the entry keeps), `quantity` (thousandths, 1 to 1 000 000 000), `unit_price` (cents, IVA included, 1 to 1 000 000 000 000), `amount` (a generated column: quantity × unit price / 1000 rounded half up, in `numeric`; 1 to 1 000 000 000 000 by a check), `base`, `vat` (cents); primary key `(tenant_id, invoice_id, line_no)`. Written once with its invoice, never updated or deleted (no grants) |
| `supplier_credit_note` | tenant, RLS (owner `purchasing`) | A supplier's credit note (slice 14d-1, BR-PAY-049): `number` (`NCC-YYYY-NNNNNN`), `supplier_id`, `cited_invoice_id`, `branch_id`, its own DTE (`dte_series`, `dte_number`, optional `dte_authorization`), `note_date`, `stock_date`, the IVA facts copied, `total`, `base_total`, `vat_total`, `line_count`, `applied_to_invoice` and `debit_amount` (cents), the three accounts the entry used, `reason`, `status` (`CONTABILIZADA`, `ANULADA`), `entry_id`, the void's reason, time and person (not the recorder). Never deleted; changes only by its void |
| `supplier_credit_note_line` | tenant, RLS (owner `purchasing`) | `note_id`, `line_no` (1 to 50), `kind` (`DEVOLUCION`, `IMPORTE`), the cited invoice's `line_no`, `quantity` (thousandths) for a return, `base`, `vat` and `amount` (cents), `product_id`, `description`. Never changed or deleted. `supplier_invoice` also gains `cited_invoice_id` (a debit note's) and `credit_applied` (what live notes took off its payable) |
| `supplier_balance` | tenant, RLS (owner `purchasing`); **stored counter C-004** | `supplier_id`, `balance` (cents, 0 or more); primary key `(tenant_id, supplier_id)`. The application role may only read it; a `SECURITY DEFINER` trigger on `supplier_invoice` writes it (insert: + total; `CONTABILIZADA` to `ANULADA`: − total), and from increment 6c-2 the same function on `supplier_payment` (`PENDIENTE_APROBACION` to `CONTABILIZADO`: − total; `CONTABILIZADO` to `ANULADO`: + total), creating the row on a supplier's first invoice. The supplier's payables balance for the credit limit (BR-PAY-003) and the stop check (BR-SUP-002) |
| `supplier_payment` | tenant, RLS (owner `purchasing`); built with increment 6c-2 | `number` (`PAG-YYYY-NNNNNN`, BR-NUM-002, the year of `payment_date`, taken at preparation, unique per tenant, never changes, kept by a rejected or voided payment), `supplier_id` (a composite foreign key to `supplier`), `bank_account_id` (a composite foreign key to `bank_account`), `bank_ledger_account_id` (a composite foreign key to `account`: the bank account's ledger account read at preparation, the account the entry credits; BR-PAY-018), `method` (`CHEQUE`, `TRANSFERENCIA`, `ACH`, `ELECTRONICO`), `reference` (1 to 40 of `[A-Za-z0-9-/ ]`, trimmed; for a `CHEQUE` its number, 1 to 20 digits, since 2026-11-24), `reference_key` (a stored generated column for BR-PAY-016's index: a cheque number's digits without leading zeros, `0` when all are zeros; any other reference upper-cased with its spaces removed, as are cheque references written before 2026-11-24), `payee_fingerprint` (BR-PAY-020, since 2026-11-24: the SHA-256 in lower-case hex of the payee as UC-PAY-007 shows it at preparation; null on a payment prepared before), `payment_date` (not before 2026-01-01), `currency` (`GTQ`, by a check), `total` (cents, the sum of the lines), `line_count` (1 to 50), `notes` (null or 1 to 500), `status` (`PENDIENTE_APROBACION`, `CONTABILIZADO`, `RECHAZADO`, `ANULADO`), `current_round_id` (a composite foreign key to `approval_round`, set at the insert), `entry_id` (a composite foreign key to `journal_entry`, unique, set at the approval), `void_reason`, `voided_at`, `voided_by`; standard columns. Who approved or rejected it, when and why are its round's (as for purchase orders) |
| `supplier_payment_line` | tenant, RLS (owner `purchasing`); built with increment 6c-2 | `payment_id`, `line_no` (1 to 50), `invoice_id` (a composite foreign key to `supplier_invoice`, once per payment), `amount` (cents, 1 to 1 000 000 000 000); primary key `(tenant_id, payment_id, line_no)`. An "aplicación": the part of a payment applied to one invoice. Written once with its payment, never updated or deleted (no grants) |

What it reads and writes in other modules, through their `api` only (`backend/CLAUDE.md`, "Modules"):

- `ledger.api.Postings` (ADR-0016): `post` the invoice's entry (type `CO`, origin `PURCHASING`, document `SUPPLIER_INVOICE`, purpose `MAIN`), `voidFor` its reversal, `states` for the entry's number and state in the answers. The ledger's migration `jrn_purchase_types` adds the type `CO`, the origin `PURCHASING` and the document type `SUPPLIER_INVOICE` to the journal's checks and to the `ledger.api` enums.
- `ledger.api.SystemAccounts` (new): `accountFor(role)`, the account a system role names (BR-COA-007), for `INVENTORY`, `VAT_CREDIT` and `SUPPLIERS`; `ledger.api.Accounts` (an `ACTIVO_FIJO` or `GASTO` line's account, its state and the roles that name it) and `ledger.api.AccountHolds` (the bank accounts' ledger accounts, through `treasury`).
- `inventory.api.StockEntries` (new; `inventory` owns `stock_movement`): `purchaseIn(document, branch, date, lines)` inserts a `COMPRA` movement per `INVENTARIO` line at the invoice's branch, dated its stock date, of the line's quantity and base, with the document `SUPPLIER_INVOICE`, its id and its number; `purchaseVoid(document, date)` takes them out with `ANULACION_COMPRA` movements (BR-INV-012), or answers the products whose stock moved since (written nothing). Both lock the products `FOR NO KEY UPDATE` in id order first, and check under the lock what the trigger would refuse, answering codes: `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009) and the void's condition. The inventory's migration `inv_purchase_kinds` adds the kinds, the document type, the direction and value checks, and has the trigger value an `ANULACION_COMPRA` at the value of the `COMPRA` it mirrors (the application cannot send `value_out`, as for every outflow) and refuse it unless no movement of another document follows the invoice's first `COMPRA` of the product at the branch (the movements of a supplier invoice whose `COMPRA` movements there are all undone aside: `V20261123150000__inv_purchase_void_undone`, BR-INV-012 as revised on 2026-11-23; since 2026-11-25 the movements of any document whose movements there are all undone, a voided sale too: `V20261125100100__inv_void_undone_any_document`, BR-INV-012 as widened) and the stock after it equals the stock before that `COMPRA` (Resolution 6); `stock_movement_document_uq` stays scoped to transfers.
- `partners.api.Suppliers`: the supplier with its status, regimes, withholding mode, credit limit and days, cost centre and accounts; `lock(id)` (new) takes the row `FOR NO KEY UPDATE`, so one supplier's invoices, voids and stops serialise. `partners.api.SupplierHolds` (new, declared by `partners`, implemented here from `supplier_balance`): the balance that refuses a stop (UC-SUP-008 E5, the pattern of `ledger.api.AccountHolds`).
- `inventory.api.Products` (a product's kind and active flag), `org.api.Dimensions` (the branch, the cost centre, the business line and the project, read `FOR SHARE`), `numbering.api.NumberSequences` (`next("CMP", year)`), `tax.api.TaxRates` (new: `vatRateBp(date)`, a dated list in the module `tax` whose first row is 1 200 from 2026-01-01; no table, so either answer of c-14 fits; BR-TAX-001), `audit.api.AuditWriter`.
- `purchasing.pur` (same module): the order and its lines, locked `FOR NO KEY UPDATE`; this use case sets the order's status (BR-PUR-004).

What the payments (increment 6c-2, built) add:

- `treasury.api.BankAccounts` (new; `purchasing` → `treasury` is an edge the module table allows, declared `implementation` with 6c-2): `find(ids, forShare)` reads bank accounts, `FOR SHARE` at the preparation (its ledger account, active flag, currency, name, bank and number); `markUsed(id, ledgerAccountId, actor)` at the approval takes the row `FOR NO KEY UPDATE`, answers the same read model, and sets `has_movements` (when not set) only when the account is active and still names that ledger account; otherwise it writes nothing and the approval answers E6 or E7 (treasury writes its own table; BR-TRE-008). The checks come before the write because a closed account with no movements frees its ledger account (BR-TRE-002): setting the flag on one whose ledger account another account took since would break `bank_account_ledger_account_uq` instead of answering a code. The approval makes that one call, not `find` and then an update: two first approvals on one bank account would each hold the shared lock and wait for the other's update.
- `ledger.api.Postings`: `post` the payment's entry (type `EG`, origin `PURCHASING`, document `SUPPLIER_PAYMENT`, purpose `MAIN`), `voidFor` its reversal, `states` for the numbers and states in the answers, and `lines` of each paid invoice's entry (its credit line: the payables account and its dimensions). The ledger's migration `jrn_payment_types` widens the journal's check (origin `PURCHASING` posts `CO` or `EG`) and adds the document type `SUPPLIER_PAYMENT` to the checks and to the `ledger.api` enums.
- `approval.api.Approvals`: rounds of the new subject type `PAYMENT`, one step (approve or reject straight after the submission), the preparer as submitter. The approval migration `apr_payment_subject` adds `PAYMENT` with the count {1} to the closed list and to `approval_round_step_count_ck` (ADR-0017, amendment 3).
- `partners.api.Suppliers.lock` answers also the supplier's bank details (bank, account type and number, beneficiary), its payment method and `bankVerified` (BR-PAY-015), and its payment account (the web's default bank account); `Suppliers.terms` answers the same without a lock, for the payee of UC-PAY-007 (a read-only transaction).
- `numbering.api.NumberSequences` (`next("PAG", year)`), `audit.api.AuditWriter`.

**Triggers and checks (the database keeps the invariants, and TC-PAY-003-23 breaks each one as the owner role).** All in the migration `pay_supplier_invoice`, but the order's supplier in the lines' check (`pay_invoice_order_supplier`, L1 of the review of 6c-1) and the undone purchase of the stock trigger (`inv_purchase_void_undone`), both of 2026-11-23.

- **Status guard** on `supplier_invoice`: an insert is `CONTABILIZADA` with its entry; the only change is `CONTABILIZADA` to `ANULADA` with `void_reason`, `voided_at`, `voided_by` and the standard columns; every other column is frozen; `ANULADA` is terminal. No delete grant. Checks: `total = base_total + vat_total`; `vat_total = 0` when not `vat_credit`; `due_date >= invoice_date`; `stock_date >= invoice_date`; the void columns set exactly when `ANULADA`.
- **Lines and totals** (a deferred constraint trigger on both tables, checked at commit): the invoice has 1 to 50 lines numbered 1 to `line_count`; its `total`, `base_total` and `vat_total` are the sums of the lines'; each line has `base + vat = amount`, and with `vat_credit` its `base` is round half up (`amount` × 10 000 / (10 000 + `vat_rate_bp`)), without it `vat = 0`; a line's shape by kind (`product_id` exactly on `INVENTARIO`, `account_id` exactly on the others, `description` unless `INVENTARIO`); a line's order and the header's agree, the order is the invoice's supplier's (BR-PUR-005), and an order's invoice has every line naming an order line, each at most once.
- **The invoice and its entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `supplier_invoice` and a purchasing-owned one on `journal_entry` (`AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = 'SUPPLIER_INVOICE')`), both calling one check: the entry names the invoice and the invoice names the entry, `CONTABILIZADA` with `POSTED` and `ANULADA` with `VOIDED`, the entry's date is the invoice date, and its credit lines sum the invoice's total. So the entry cannot be voided from the journal alone (BR-JRN-014) and no entry names an invoice that does not name it back.
- **The invoice and its stock agree**: a purchasing-owned deferred constraint trigger on `stock_movement` (`WHEN (NEW.document_type = 'SUPPLIER_INVOICE')`) and the invoice's own check: each `INVENTARIO` line of an invoice has exactly one `COMPRA` movement with its product, the invoice's branch, the stock date, its quantity and its base as the value; an `ANULACION_COMPRA` exists only for an `ANULADA` invoice and mirrors each of its `COMPRA` movements (same product, branch, quantity and value); no other kind names a supplier invoice.
- **The order follows its invoices** (the rewrite of `purchase_order_guard`, the purchasing migration): the status check gains `FACTURADA_PARCIAL` and `FACTURADA`; the guard allows `APROBADA` → `FACTURADA_PARCIAL` or `FACTURADA`, `FACTURADA_PARCIAL` → `FACTURADA` or `APROBADA`, `FACTURADA` → `FACTURADA_PARCIAL` or `APROBADA`, and `CANCELADA` only from `BORRADOR` or from `APROBADA` with no live invoice line naming the order (BR-PUR-002); a deferred constraint trigger on `purchase_order` and `supplier_invoice` checks at commit that the order's status agrees with the quantities its live invoice lines bill (none: `APROBADA`; all: `FACTURADA`; else `FACTURADA_PARCIAL`) and that no order line is billed above its quantity (BR-PUR-004). The invoiced quantity is not stored (Resolution 4): it is summed from the live lines. The same rewrite adds two checks found in the review of 6b: **L1**, the guard refuses `RECHAZADA` from `PENDIENTE_AUTORIZACION` when the round's `REJECT` step is by the round's validator (BR-PUR-002; the step row says who), and **L2**, it refuses `PENDIENTE_REVISION` when the total is above 500 000 cents and `quote_reference` is empty (BR-PUR-003).
- **The supplier's balance** (`supplier_balance_write()`, `SECURITY DEFINER`, listed in `db/CLAUDE.md`): `AFTER INSERT` of an invoice adds its total, `AFTER UPDATE OF status` to `ANULADA` subtracts it, by delta (`balance = balance + :delta`) on the supplier's row; `balance >= 0` by a check. Reconciled by `supplier_balance_drift()` (the bound tenant's suppliers whose stored balance differs from the sum of their live invoices), register row C-004 in `db/COUNTERS.md`.
- **Duplicates**: the partial unique index `supplier_invoice_dte_uq (tenant_id, supplier_id, dte_series_key, dte_number_key) WHERE status <> 'ANULADA'` (the two keys are stored generated columns, `upper()` of the series and the number, so the check's lookup is an index condition under RLS) (BR-PAY-002), behind the application's check; since the fix round of 10b (2026-11-28, the user's decision) also `supplier_invoice_dte_authorization_uq (tenant_id, dte_authorization) WHERE status <> 'ANULADA' AND dte_authorization IS NOT NULL` (migration `pay_dte_authorization_uq`; the authorisation is a `uuid`, so one canonical form), behind the check of E17: no two live invoices of a company, of any suppliers, share a DTE authorisation (BR-PAY-002 as widened).

**Lock order** (the same for every writer, so two invoices, a void and a stop of one supplier wait for each other and never deadlock). Record: the order (when billing one) `FOR NO KEY UPDATE` → the supplier `FOR NO KEY UPDATE` (`Suppliers.lock`; the balance row is then read plainly, since every writer of the balance holds the supplier) → the branch, the cost centre, the business line and the project `FOR SHARE` → (since slice 12b) the products of the inventory lines `FOR NO KEY UPDATE` in id order (`ItemAccounts.fixInventory`, which fixes each one's inventory account; their nodes and the role are read plainly) → the `CMP` counter → `Postings.post` (accounts and dimensions shared, the period shared, the `CO` counter) → the stock movements in product id order (`StockEntries` locks each product first: already held since 12b). Products and line accounts are validated earlier with a plain read; the ledger and the stock trigger check them again under their locks. Void: the invoice `FOR NO KEY UPDATE` → the order (when it bills one) → the supplier → `Postings.voidFor` (the period shared, the `RV` counter, the entry) → the stock exits in product id order. A stop of the supplier (UC-SUP-008) locks the supplier row too. Counter rows of different types never contend. Since slice 12b a record takes the products before `Postings.post` while a void (and a sale) takes the ledger's rows before the products: a record and a void of invoices sharing a product and its inventory account's period balance can meet in a deadlock, which PostgreSQL breaks by refusing one; it answers `503 SERVICE_UNAVAILABLE` with `Retry-After` and saves nothing (`WAITING_SQLSTATES`, E15), as a sale and a purchase of one product could before 12b.

Indexes (all start with `tenant_id`, ADR-0004), named by the query they serve: `supplier_invoice_number_key (tenant_id, number)` unique, the `number` sort and the number search (`q` is a scan of the tenant's rows: a contains match is not indexable; a company records a few thousand invoices a year); `supplier_invoice_date_idx (tenant_id, invoice_date, number, id)` the default sort and the date range; `supplier_invoice_supplier_idx (tenant_id, supplier_id, invoice_date, number)` the supplier filter and its foreign key; `supplier_invoice_order_idx (tenant_id, purchase_order_id) WHERE purchase_order_id IS NOT NULL` the order filter, the order's invoices (UC-PUR-002) and the pending sums (UC-PUR-010); `supplier_invoice_open_idx (tenant_id, supplier_id) WHERE status = 'CONTABILIZADA'` a supplier's open invoices (the `open` filter with `supplierId`, the row of "Cuentas por pagar"); `supplier_invoice_total_idx (tenant_id, total, id)` and `supplier_invoice_due_idx (tenant_id, due_date, id)` their sorts; `supplier_invoice_entry_key (tenant_id, entry_id)` unique; `supplier_invoice_dte_uq` and, since the 10b fix round, `supplier_invoice_dte_authorization_uq` (above; the latter also serves E17's lookup of the live invoice of one authorisation and the received DTEs' lookup by authorisation); `supplier_invoice_branch_idx (tenant_id, branch_id)` and partial indexes for the foreign keys of the cost centre, the business line and the project. `supplier_invoice_line` by its primary key, `(tenant_id, purchase_order_id, order_line_no) WHERE purchase_order_id IS NOT NULL` for its foreign key to the order line, and `(tenant_id, product_id) WHERE product_id IS NOT NULL`, `(tenant_id, account_id) WHERE account_id IS NOT NULL` for the others. EXPLAIN evidence: the migration `pay_supplier_invoice`. Since slice 12c stage 3, `supplier_invoice_waiting_idx (tenant_id, invoice_date, id) WHERE status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')` serves the month's waiting invoices (`WaitingSupplierInvoices.inMonth`, the period close's hold), the count of invoices to authorise (`toAuthorize`) and UC-PAY-001's chip "Por autorizar", whose query adds the index's predicate literally (a bound list of statuses never matches a partial index in a generic plan); EXPLAIN evidence (db-reviewer W2 of stage 3): `SupplierInvoiceWaitingPlanTest` (`-PvolumeTests`), 40 000 invoices of a year and 60 waiting, each read an Index Scan of it in its custom and its generic plan, 0.03 to 0.04 ms (2026-12-07).

**The payments' triggers and checks** (increment 6c-2, all in the purchasing migration `V20261123160200__pay_supplier_payment`, but the exemption of the ledger's line guard, `V20261123160300__jrn_payment_line_exemption` and `V20261124100100__jrn_payment_required_dimension`, and the cheque number's digits and the payee's fingerprint, `V20261124100000__pay_cheque_number_payee`; TC-PAY-009-09 breaks each one as the owner role):

- **Status guard** on `supplier_payment` (the pattern of `stock_transfer` and `purchase_order`, ADR-0017): an insert is `PENDIENTE_APROBACION` at version 1, with no entry, naming its own first round (subject `PAYMENT`, this id), `OPEN` and just submitted by the payment's creator, and an active bank account whose ledger account is `bank_ledger_account_id`; the allowed changes are `PENDIENTE_APROBACION` to `CONTABILIZADO` (the current round `APPROVED`, `entry_id` set) or to `RECHAZADO` (the current round `REJECTED`), and `CONTABILIZADO` to `ANULADO` (with `void_reason`, `voided_at`, `voided_by`); `RECHAZADO` and `ANULADO` are terminal; every other column is frozen. No delete grant. Checks: the void columns set exactly when `ANULADO`; `entry_id` set exactly when `CONTABILIZADO` or `ANULADO`; `payment_date >= '2026-01-01'`.
- **Lines and totals** (a deferred constraint trigger on both tables, checked at commit): 1 to 50 lines numbered 1 to `line_count`; `total` the sum of the lines; each line's invoice is of the payment's supplier and dated on or before the payment date.
- **The amounts hold** (BR-PAY-013; `supplier_invoice_payments_hold`, run at commit for each line inserted and for each invoice of a payment that becomes or stays one that holds, locking the invoice `FOR NO KEY UPDATE`): for each invoice a line names, the amounts of its `PENDIENTE_APROBACION` and `CONTABILIZADO` payments do not exceed its total, and the invoice is `CONTABILIZADA`. The invoice's own check of 6c-1 is extended (`supplier_invoice_check`, replaced): an invoice set to `ANULADA` has no pending or posted payment (BR-PAY-011), checked first among the void's checks. A rejection or a void only frees what was held, so its check locks no invoice.
- **The payment and its entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `supplier_payment` and a purchasing-owned one on `journal_entry` (`journal_entry_supplier_payment_tg`, `AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = 'SUPPLIER_PAYMENT')`), both calling one check (`supplier_payment_entry_agrees`): a `CONTABILIZADO` payment names a `POSTED` entry and an `ANULADO` one a `VOIDED` entry, each naming the payment back; a pending or rejected payment has none; the entry is of type `EG`, dated the payment date, of its total, its reference the PAG number, of `line_count` + 1 lines: line n the debit of the payment's line n on the account and the four dimension values of a credit line of the entry of the invoice it pays, for its amount, and the last line the credit of the total on `bank_ledger_account_id` with no dimension.
- **The copied lines** (BR-JRN-015, user decision 2026-11-23): the ledger's line guard (`journal_entry_line_account_guard`, replaced by `V20261123160300__jrn_payment_line_exemption`) does not refuse an inactive account or dimension value on a debit line of an entry of origin `PURCHASING`, type `EG` and document `SUPPLIER_PAYMENT`, and only there (the posting role is still checked; since 2026-11-24, `V20261124100100__jrn_payment_required_dimension`, neither is a dimension the account requires now that the copied line does not carry; the bank's credit line keeps every test); the check above proves at commit that each such line is its invoice's credit line, so a debit on any other inactive account or value is refused. The journal's document check ties `SUPPLIER_PAYMENT` to `EG` and `SUPPLIER_INVOICE` to `CO`.
- **The bank account** (BR-TRE-008): a `CONTABILIZADO` or `ANULADO` payment's bank account has `has_movements` and still names `bank_ledger_account_id` as its ledger account (treasury's guard keeps it once `has_movements` is set, BR-TRE-002).
- **Cheque numbers** (BR-PAY-016): the partial unique index `supplier_payment_cheque_uq (tenant_id, bank_account_id, reference_key) WHERE method = 'CHEQUE' AND status <> 'RECHAZADO'`, behind the application's check; since `V20261124100000__pay_cheque_number_payee`, the key of a cheque is its digits without leading zeros, and `supplier_payment_insert_check` (`BEFORE INSERT`) refuses a cheque reference that is not 1 to 20 digits. The digits are checked on insert only, not by a `CHECK`: a check is evaluated again on every update, so a row written before (a cheque reference with letters) could no longer be approved, rejected or voided; the reference is frozen after the insert by the status guard.
- **The payee** (BR-PAY-020, `V20261124100000__pay_cheque_number_payee`): `supplier_payment_insert_check` refuses a new payment without `payee_fingerprint`, a check keeps its shape (64 lower-case hex digits), and the status guard freezes it; the application compares it at approval (UC-PAY-009 E11).
- **The supplier's balance** (C-004): `supplier_balance_write()` gains the payment's branch (`AFTER UPDATE OF status` on `supplier_payment`: to `CONTABILIZADO` − total, to `ANULADO` + total, by delta under the supplier's lock that every writer takes first); `supplier_balance_drift()` is replaced to compare the stored balance with the live invoices less the posted payments (`db/COUNTERS.md`).

**The payments' lock order** (built with 6c-2; the global order of 6c-1, invoice → order → supplier, kept): preparation: the invoices `FOR NO KEY UPDATE` in id order → the supplier (`Suppliers.lock`) → the bank account `FOR SHARE` (`BankAccounts.find`) → the `PAG` counter. Approval: the payment → its round (`Approvals.approve`) → its invoices in id order → the supplier → the bank account `FOR NO KEY UPDATE` (`BankAccounts.markUsed`, which checks before it writes) → `Postings.post` (accounts and dimensions shared, the period shared, the `EG` counter) → the payment's status. Rejection: the payment → its round. Void: the payment → its invoices in id order → the supplier → `Postings.voidFor` (the period shared, the `RV` counter, the entry). Since slice 14c-1 the advances a payment's `ANTICIPO` lines pay are locked `FOR NO KEY UPDATE` in id order right after the supplier, at the preparation, the approval and the void alike: the supplier always comes before any of its advances (the 14-rest list placed the advance before the supplier at the approval; that order would wait in a cycle with an invoice applying an advance, order → supplier → advance, slice 14c-1's later stage, so the supplier comes first everywhere; migration `pay_advance`'s header). Since stage b an invoice that applies an advance (UC-PAY-003, UC-PAY-012, UC-PAY-014) and its void (UC-PAY-004) lock it `FOR NO KEY UPDATE` right after the supplier too, before the counters, the posting and (a void) its withholding; a comparison withdraws its invoice's own round before it, and no writer of an advance waits on an invoice's round, so no cycle (migration `pay_invoice_advance`'s header). Since stage c an advance's refund (UC-PAY-033) locks the advance `FOR NO KEY UPDATE` first and takes no supplier lock, then the bank account (`BankAccounts.markUsed` on its first movement, else `FOR SHARE`), from a line the statement line (`StatementPostings.lockLine`), the advance's account and branch `FOR SHARE`, the deposit reference's claim (`BankReferences.claim`), the `RAN` counter and `Postings.post`; its void (UC-PAY-034) locks the refund, then the advance, then `Postings.voidFor`; a payment's void takes the supplier, then the advance, and reads its live refunds under the advance's lock, so a refund and the void of the payment that paid its advance serialise on the advance (migration `pay_advance_refund`'s header). A payment's rejection takes no supplier lock: its advances are locked at commit by the payment's deferred check (`advance_agrees`), after the payment and its round, and no writer of an advance waits on a round, so no cycle; a late reference (UC-PAY-025) locks none. The invoice's void (UC-PAY-004) locks the invoice first and reads its payments' lines under that lock; every writer that adds or posts an amount on an invoice locks it first, so they serialise. A bank movement (UC-TRE-007) reads its bank account shared before posting and marks it after, so a payment's approval on the same account waits for the movement's transaction (or the movement for the approval's), never the two in opposite orders.

**The payments' indexes** (all start with `tenant_id`; EXPLAIN evidence with the migration `pay_supplier_payment`): `supplier_payment_number_key (tenant_id, number)` unique, the `number` sort; `supplier_payment_date_idx (tenant_id, payment_date, number, id)` the default sort and the date range; `supplier_payment_total_idx (tenant_id, total, id)` its sort; `supplier_payment_supplier_idx (tenant_id, supplier_id, payment_date, number)` the supplier filter, its foreign key and the supplier page's latest payments; `supplier_payment_bank_account_idx (tenant_id, bank_account_id, payment_date, number)` the bank account filter and its foreign key; `supplier_payment_pending_idx (tenant_id, payment_date, number, id) WHERE status = 'PENDIENTE_APROBACION'` the approver's tray (`status=PENDIENTE_APROBACION`; the other statuses read the date index, a few thousand payments a year); `supplier_payment_entry_key (tenant_id, entry_id) WHERE entry_id IS NOT NULL` unique; `supplier_payment_cheque_uq` (above); and plain indexes for the foreign keys of `bank_ledger_account_id` and `current_round_id`. `supplier_payment_line` by its primary key, the unique `(tenant_id, payment_id, invoice_id)`, and `supplier_payment_line_invoice_idx (tenant_id, invoice_id) INCLUDE (payment_id, amount)`: an invoice's balance and pending amounts (UC-PAY-001, UC-PAY-002, UC-PAY-005, the checks of preparation, approval and the invoice's void) and its foreign key. `q` scans the tenant's payments (a contains match).

Read by other modules, later, through `purchasing.api` (the fixed assets of UC-AST); the first `purchasing.api` is the SAT import's, below. The Libro de Compras (UC-REP-001, slice 11a-1) is not a caller: `reporting` reads `supplier_invoice` and its lines directly, as it reads the sales for the sales book (UC-SAL-005) and the stock for the inventory book (UC-INV-007).

**What increment 10b adds** (designed 2026-11-27 with `UseCase-INT.md`; stage 1 built 2026-11-27: `ReceivedDteChecks`, `SupplierInvoices.states`, `Suppliers.byNits` and the index below, in `purchasing.pay.ReceivedDtes`; stage 2 built 2026-11-28: `parse`, `record` and `recordExpenses` in `purchasing.pay.SupplierInvoicesApi`, with `states` moved there; web 2026-11-28: UC-PAY-003's form moved to `@bba/widgets` (UC-PAY-003's status row); a change to this module, not to its use cases: **UC-PAY-003's rules, steps, codes and audit apply unchanged**, and no use case of this file changes its status). The module's first `api` package, `com.bbacore.purchasing.api`, used by `integrations` (the edge `integrations` → `purchasing` is in the module table; `purchasing` never learns that a row exists):

- `SupplierInvoices` (implemented in `purchasing.pay`):
  - `parse(body: JsonNode): SupplierInvoiceCommand`: UC-PAY-003's body read and validated exactly as `POST /api/v1/supplier-invoices` does (its E2, every field error in one answer), with the total of its lines (BR-PAY-009); no lock, no write. The controller of UC-PAY-003 uses the same parser (`purchasing.pay.SupplierInvoiceParser`, moved out of the controller with stage 2), so the two bodies cannot drift. The command exposes its header and `total`; its lines stay purchasing's.
  - `record(command, session): RecordedInvoice` (`{ id, number, status, entry: { id, number }, total, supplierId, supplierNit }`, the NIT as read under the supplier's lock, which the caller holds until it commits): UC-PAY-003 steps 4 to 12 in the caller's transaction (`Propagation.MANDATORY`), with its lock order, its checks and refusals (E3 to E13, E16, unchanged codes and params) and its own `audit_event` `supplier_invoice.record`: `SupplierInvoiceService.record`, the very method UC-PAY-003's controller calls (which then reads the invoice's answer). The method checks itself that the session holds `supplier_invoice.post` (`403 AUTH_FORBIDDEN`), so a caller cannot record without it.
  - `recordExpenses(commands, session): List<RecordedInvoice>`: 1 to 50 one-line `GASTO` invoices in the caller's transaction, all or none; **locks every supplier of the commands `FOR NO KEY UPDATE` in id order first** (the byte order of the database's `uuid`), then the branch and the cost centres `FOR SHARE` (a branch not found or inactive is the request's `VALIDATION_FAILED` on `branchId`), then records each as `record` does from step 4's checks of the locked supplier on (the `CMP` counter, `Postings.post`, the balance; the credit limit of a supplier checked invoice after invoice), **in the given order within each year of the invoices' dates, the years ascending** (stage 2: the `CMP` and `CO` counters are rows per year, so two calls spanning December and January in opposite orders would deadlock). Locking all the suppliers before the first counter keeps the order "supplier before counters" of every other writer: a loop over `record` would hold `CMP` while waiting for the next supplier. A refusal throws a `BulkInvoiceRefused` carrying the command's index and the original `ApiException` (code, params, field errors), which the caller turns into its own code (`INT_BULK_ROW_REFUSED`); a lock timeout (`503`) and a missing permission (`403`) are not wrapped. Same permission check as `record`. Answers in the order of the commands.
  - `states(ids)`: each invoice's number and status (`CONTABILIZADA`, `ANULADA`), a plain read.
- `ReceivedDteChecks.check` answers, since stage 2, every live invoice of a candidate (`DteCheck.duplicates`, by authorisation then by series and number, each once; `duplicate` is its first), and the expense check's `ACCOUNT_INACTIVE` (an inactive payables or IVA account of the posting, UseCase-INT.md, "The row analysis"); the record of a received DTE asks it again after `record` returns, with the supplier locked.
- `ReceivedDteChecks` (implemented in `purchasing.pay`): `check(candidates)`, for DTE candidates `{ key, issuerNit, series, number, authorization, issueDate, dteType, total, vat }`, answers per candidate: the supplier the NIT names (`{ id, code, legalName, status, vatRegime, withholdingRequired }`, BR-PAY-010's test; through `partners.api.Suppliers.byNits`, below), the live invoice it duplicates (`{ id, number, by }`, and since the fix round of slice 11a-1 its `dteType` and `vatCredit`, read by the same two statements, for UC-INT-003's `DUPLICATE_DIFFERS`: by authorisation through `supplier_invoice_dte_authorization_idx` (since the 10b fix round `supplier_invoice_dte_authorization_uq`, which replaced it), else by the supplier's series and number through `supplier_invoice_dte_uq`, BR-PAY-002), the supplier's open orders whose pending amount equals the total (UC-PUR-010's sums) and the count of its other open orders, and the expense check of BR-INT-005 (the supplier's debit account against BR-PAY-009 through `ledger.api.Accounts` and the roles, its required dimensions against the supplier's cost centre and its state, the posting's accounts against BR-PAY-012 and BR-SUP-010, the IVA the record would compute at the date's rate, BR-PAY-008, with `vatCredit` only for `GENERAL_12` and a type other than `FPEQ`), with the findings as codes. A plain read, set-based over the candidates (one statement per kind of lookup), no lock: the record checks everything again under its locks.
- `partners.api.Suppliers.byNits(nits)` (new in `partners`, no use case of UC-SUP changes): the suppliers of the company with those normalised NITs (BR-SUP-007), with the terms `terms(id)` answers, read without a lock through the unique `(tenant_id, nit)`.
- The migration of 10b in `purchasing`: `supplier_invoice_dte_authorization_idx (tenant_id, dte_authorization) WHERE dte_authorization IS NOT NULL`, the lookup by authorisation (not unique: BR-PAY-002 was unchanged then; a received DTE's authorisation is checked by the analysis, BR-INT-004). **Fix round of 10b (2026-11-28, the user's decision, L3 of the security review):** BR-PAY-002 is widened to the authorisation among every live invoice of the company; `pay_dte_authorization_uq` replaces the index by the partial unique `supplier_invoice_dte_authorization_uq` (its readers all filter live invoices), UC-PAY-003 gains E17 (`PAY_DUPLICATE_AUTHORIZATION`), and `RecordedInvoice` carries the invoice's `vat` (the IVA it posted), so UC-INT-004 records it against the DTE's (BR-INT-005).
- **Who audits what:** each invoice writes purchasing's `supplier_invoice.record` (unchanged) and the ledger's `journal_entry.post`; `integrations` writes `dte_import_row.record` per row, naming the invoice. The tests of this change are TC-INT-004-* and TC-INT-005-* (`UseCase-INT.md`), in `integrations`, the module above `purchasing`.

**What slice 11a-1 adds** (designed 2026-11-28 with `UseCase-REP.md`, the user's decisions D1 and D3 of that day; **built 2026-11-28**, stage 1 of the slice: the migration, UC-PAY-001..003, `purchasing.api.SupplierInvoices`, UC-INT-004 and UC-INT-005, the form and the invoice's page; the purchases book itself is stage 2). The purchases book (UC-REP-001) needs each invoice's DTE type and the supplier's NIT and name as the DTE carried them, which the invoice did not store. UC-PAY-001..004 keep their built status; the test cases of this change are TC-REP-001-07..14, written under UC-REP-001 (the use case that causes them), whose tests live in `purchasing` and `integrations`, the modules that implement them, as TC-PAY-003-25's lives in `purchasing`.

- **Four columns on `supplier_invoice`** (migration `pay_invoice_dte_type_supplier`):
  - `dte_type`, `NOT NULL`, one of `FACT`, `FCAM`, `FPEQ` (the glossary's codes, those the import records, BR-INT-004), by a check.
  - `dte_type_inferred` (boolean, `NOT NULL`, default `false`): `true` only on an invoice the migration typed without its DTE.
  - `supplier_nit` and `supplier_name` (`NOT NULL`): the supplier's NIT and legal name read under the supplier's lock at recording (step 4), copied as a sale keeps its receiver as issued (UC-SAL-003). A later change of the supplier's NIT or name does not reach them.

  The status guard freezes all four. The invoice's own check gains: `dte_type = 'FPEQ'` implies `NOT vat_credit` (BR-PAY-008 as revised).
- **The migration, in three steps:**
  1. It adds the columns nullable.
  2. It backfills them, each invoice by the first rule that applies (built as one `UPDATE` with the rules in order, not one statement per rule: a second update of a row the migration has already updated re-checks its foreign keys; found by TC-REP-001-10):
     - An invoice that a received DTE row records (`dte_import_row.invoice_id`, the row `REGISTRADA`) takes the row's `dte_type`, with `dte_type_inferred` `false`. Only `FACT`, `FCAM` and `FPEQ` rows are ever recorded, BR-INT-004.
     - Any other invoice is typed from what is on record, with `dte_type_inferred` `true`. One that claims IVA credit is `FACT`, since its supplier was `GENERAL_12` at recording (E6); an FPEQ never gives credit. One without credit whose supplier's IVA regime is `PEQUENO` now is `FPEQ`. Every other is `FACT`.
     - Every invoice takes `supplier_nit` and `supplier_name` from its supplier's current row, the only source there is. The migration's header records how many invoices each rule typed.
  3. It sets the four columns `NOT NULL` and adds the checks.

  Reading `dte_import_row`, `integrations`' table, from a `purchasing` migration is a one-time read under the owner role, never a dependency of the code; the db-reviewer accepted it (2026-11-28: the alternative, an `integrations` migration typing the invoices, would have `integrations` write `purchasing`'s table). No new index: the book reads the columns with the invoice row. Read as designed, a `DESCARTADA` row still linking its voided invoice (UC-INT-006 A1) does not type it; that voided invoice is inferred. The copies' checks are bounds only (1 to 20 characters for the NIT, trimmed; 1 to 250 for the name), not the supplier's format, so a later change of the supplier's own checks never refuses a record (db-reviewer W1). The row-invoice agreement check of `integrations` (`dte_import_row_invoice_check`) does not compare the type: the application does (UC-INT-004 E4); extending the check is not designed (db-reviewer W2, for the user). Dev database at the migration (2026-11-28): 83 invoices, none recorded from a DTE row, all 83 with IVA credit (`FACT`, inferred).
- **The inferred mark** is stored as `dte_type_inferred`. It is answered as `dteTypeInferred` on the invoice (UC-PAY-001, UC-PAY-002) and on each row of the purchases book (UC-REP-001). The web shows it as the tag "Tipo inferido" beside the type on the invoice's page, and as an asterisk on the book's row with the footnote "* Tipo de DTE inferido al migrar; verifíquelo contra el DTE". The CSV has a column "Tipo inferido" (Sí / No). Nothing clears the mark, since the type is frozen (see "Decisions for the user" of the 11a-1 report: a correction is not designed).
- **UC-PAY-003:**
  - **The body.** It gains `dteType`, required, one of `FACT`, `FCAM`, `FPEQ` (E2: `REQUIRED`, `NOT_ALLOWED_VALUE` with `params.allowed`).
  - **E6 widens.** `vatCredit` true on an `FPEQ` is refused with `PAY_VAT_CREDIT_NOT_ALLOWED` and `params.dteType` `FPEQ`, whatever the supplier's regime (BR-PAY-008, BR-TAX-006, BR-TAX-016). The regime's refusal keeps `params.vatRegime`.
  - **Step 4** copies the supplier's NIT and legal name read under its lock.
  - **Step 12's audit event** gains `dteType` in `after`.
  - **The form** gets "Tipo de DTE" ("Factura", "Factura cambiaria", "Factura pequeño contribuyente"), preselected from the supplier's IVA regime (`PEQUENO`: "Factura pequeño contribuyente"; else "Factura"; Claude's choice) and changeable. "Factura pequeño contribuyente" turns "Crédito fiscal IVA" off and disables it.
  - The invoice's answer (UC-PAY-001, UC-PAY-002) gains `dteType`, `dteTypeInferred`, `supplierNit` and `supplierName`, and the invoice's page shows the type.
- **`purchasing.api.SupplierInvoices`:**
  - `parse` reads `dteType` as UC-PAY-003 does (one parser).
  - Each command of `recordExpenses` carries its `dteType`, which UC-INT-005 sets from the row.
  - `record` and `recordExpenses` copy the supplier's NIT and name as step 4 does.
  - UC-INT-004 checks that the body's `dteType` is the row's (BR-INT-005, `INT_ROW_MISMATCH` with `field` `dteType`).
- **Claude's choices, by the coordinator's call (2026-11-28), for the user's review:**
  - No correction of an inferred type is designed: no production data exists yet, so the backfill reaches development and demo data only.
  - The backfilled NIT and name carry no mark, for the same reason.
  - A `PEQUENO` supplier's `FACT` or `FCAM` invoice is not refused: no rule says so; a question for the accountant.
  - When a `PEQUENO` supplier's invoice claims credit as an `FPEQ`, E6 answers the regime's refusal (`params.vatRegime`) first, as before the slice.
- **Built (2026-11-28):** migration `V20261128140000__pay_invoice_dte_type_supplier`; `com.bbacore.purchasing.api.InvoiceDteType` and the field `dteType` of `SupplierInvoiceCommand` and `ExpenseInvoiceCommand`; the tests TC-REP-001-07..11 in `purchasing` (`SupplierInvoiceDteTypeApiTest`; TC-REP-001-10 migrates a scratch database of the shared container up to the version before, writes the earlier rows, then runs the migration; the book's halves of TC-REP-001-09 and TC-REP-001-11 are in `reporting`'s `rep.PurchasesBookApiTest`, built with stage 2, 2026-11-30), TC-REP-001-12..13 in `integrations` (`DteInvoiceTypeApiTest`) and TC-REP-001-14 in `web/e2e/pay.supplier-invoices.spec.ts`. The web: "Tipo de DTE" on `bba-invoice-form` (read-only from the row on the DTE's record; a change between "Factura" and "Factura cambiaria" keeps the credit as the user left it, only a change to or from "Factura pequeño contribuyente" sets it again; Claude's choice; `PAY_VAT_CREDIT_NOT_ALLOWED` with `params.dteType` says the small taxpayer's reason), the type with "Tipo inferido" and the supplier's NIT and name as copied on the invoice's page (`bba-key-value` gained a status tag beside a value).

## Actors

| Actor | Description |
|---|---|
| Accountant | Records supplier invoices, directly or billing an approved order (`supplier_invoice.post`); profile `CONTADOR` (and `ADMIN`) |
| Treasurer | Prepares supplier payments (`payment.prepare`, increment 6c-2); profile `TESORERIA` (and `ADMIN`) |
| Finance manager | Voids a supplier invoice (`supplier_invoice.void`); from increment 6c-2 approves or rejects a prepared payment (`payment.approve`) and voids a posted one (`payment.void`); profile `FIN_GER` (and `ADMIN`) |
| Reader | Sees supplier invoices (`supplier_invoice.read`): `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` |
| Payables reader | Sees the payables aged by supplier and, from increment 6c-2, the supplier payments (`payment.read`): `TESORERIA`, `FIN_GER`, `AUDITOR`, `CONTADOR`, `ADMIN` |

The administrator holds every permission. Segregation of duties between recording and voiding is by profile: `CONTADOR` records and cannot void, `FIN_GER` voids and cannot record (user decision 2026-11-23); an `ADMIN` may do both. A payment's preparer and its approver are two people by the approval engine, whatever their profiles (BR-APR-002): an `ADMIN` holds `payment.prepare` and `payment.approve` and still cannot approve or reject a payment it prepared.

## Prototype parity

From the prototype inventory of 2026-11-23 (`prototype-scout`, increment 6b, sections 2, 3 (the list), 7, 8, 9, 10 and 11, with the corrections of section 14): list `invoicesView` L7731-7737 (bound at L7738), the record page `invoiceWorkspace20` L6049 through the wrappers L7742-7756 (`bba20NewSupplierInvoice`, `bba40UsePO`, `bba20ConvertPO` L7755) and the entry guard L6268, posting `postInvoice20` L6053-6069 through `bba20PostInvoice` L6070 and its wrapper L7759-7766, the stock call `moverInventario` L846-879, the payables list `apView` L3792-3795 with `dueInfo` L3791 (bound at L5843). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

| Prototype (element and line) | Here | Status |
|---|---|---|
| Menu group "Compras" with "Facturas de proveedor" and "Cuentas por Pagar" (L6372) | UC-PAY-001, UC-PAY-005 | same entries, "Compras" › "Facturas de proveedor" and "Cuentas por pagar"; the group's "Retenciones ISR" and "Gastos" deferred: UC-PAY (ISR withholding and expenses, later increments) |
| List table "Órdenes de compra disponibles para convertir": OC, Fecha, NIT, Proveedor ("Match NIT confirmado"), Ordenado, Ya facturado, Pendiente, Estado, "Convertir a factura" / "Facturar saldo"; empty "No existen órdenes aprobadas pendientes de facturar." with "Ver órdenes" (L7735) | UC-PUR-010, UC-PAY-003, UC-PUR-002 | deliberate: the open orders are picked on the record page for the chosen supplier ("Facturar una OC", UC-PUR-010) and from an order's own page ("Registrar factura", UC-PUR-002); they are not a second table on the invoice list; the match is by supplier id, not NIT (BR-PUR-005) |
| Table "Documentos contabilizados": Fecha, Proveedor, Factura (documento), OC origen or "Directa", Líneas, Total, Saldo, Partida (button); empty "Sin facturas registradas." (L7736) | UC-PAY-001 | same columns, "Factura" the DTE's serie-número and the entry's number a link; deliberate: "Número" (CMP) and "Estado" added, "Líneas" on the invoice's page; the design system's empty state |
| KPIs Facturas registradas, Saldo CxP, OC por facturar, OC parciales (L7733-7734) | UC-PAY-001, UC-PAY-005, UC-PUR-001 | deliberate: the list keeps no counts (`**Counts:**`); the balance and its buckets are "Cuentas por pagar" (UC-PAY-005); orders to invoice are the order list filtered by `APROBADA` and `FACTURADA_PARCIAL` |
| Buttons "+ Factura directa" (L7734), "Ver órdenes" (L7735) and "Cuentas por Pagar" (L7736) | UC-PAY-003 | same idea: "Registrar factura" (only with `supplier_invoice.post`) opens one page for a direct invoice or one billing an order; deliberate: no "Ver órdenes" or "Cuentas por pagar" on the list, the menu "Compras" reaches both one step away, and the supplier's page links its payables (UC-SUP-002) |
| No filters, no search, no pagination (L7731-7737) | UC-PAY-001 | deliberate: filters supplier, status, dates, order, "con saldo" and a number search; pages of 50 |
| Pending per line `max(0, ordered - billed)`, billed matched by `poLineId` or key (L7719-7720); pending amount `round(pendingQty * unit * 100)` in floating point (L7721); `openOrdersForSupplier` by normalised NIT (L7724) | UC-PUR-010, UC-PAY-003, BR-PUR-004, BR-PUR-005 | same pending idea; deliberate: integer thousandths and cents summed from live invoice lines under the order's lock, never stored; by supplier id; the prototype's mix of units is not ported (it subtracts billed thousandths, `qty20` L5997, from the order line's plain quantity, so any partial invoice leaves 0 pending and `isComplete` L7723 marks the order FACTURADA) |
| Page "Nueva factura de proveedor", "Captura hasta 50 líneas en una sola factura" (`invoiceWorkspace20` L6049); 50 lines refused with "La captura directa admite hasta 50 líneas por factura." | UC-PAY-003 E2, BR-PAY-009 | same, `/compras/facturas/nueva`, up to 50 lines (`OUT_OF_RANGE` on `lines`) |
| Billing an order (`bba20NewSupplierInvoice(pre, orderId)` L7742-7750, `bba40UsePO` L7754, selector L7756) loads only each line's pending quantity | UC-PAY-003 A1, UC-PUR-010 | same: picking an order fills the lines with their pending quantities and prices, editable down |
| `bba20ConvertPO` guards "La OC debe estar APROBADA o FACTURADA PARCIALMENTE." and "La orden ya está facturada completamente." (L7755) | UC-PAY-003 E7 | same: `PAY_ORDER_NOT_OPEN` with `params.status` (a FACTURADA order is not open) |
| Fecha (default today; period checked at post) | UC-PAY-003, BR-PAY-009 | same default; deliberate: not after today, not before 2026-01-01 (the IVA rate on record), its year names the number |
| Proveedor (active suppliers; a change re-syncs the condition, the IVA flag and the line accounts, L6039) | UC-PAY-003 | same options and re-sync of the IVA flag and the default account; deliberate: no default supplier |
| "Factura proveedor *" one text "Serie / número DTE"; "Ingrese la serie / número de factura del proveedor." | UC-PAY-003 E2, BR-PAY-002 | deliberate: two required fields "Serie" and "Número" and the optional "Número de autorización" (UUID), as FEL identifies a DTE; `REQUIRED` on each |
| No notes field on the invoice modal (L6049) | UC-PAY-003 | deliberate: "Observaciones" (`notes`, up to 500, optional) added, as on the purchase order, for the accountant's remark on the document |
| Condición "Crédito · CxP" (default with credit days) or "Contado · Banco" (L6049, L6039) | UC-PAY-008 | deliberate: no contado; every invoice is a payable and a cash purchase is an invoice and a payment (UC-PAY-008, built with increment 6c-2) |
| "Crédito fiscal IVA" Sí / No, default Sí for `GENERAL_12` (L6039) | UC-PAY-003 E6, BR-PAY-008 | same default; deliberate: Sí refused for a supplier not `GENERAL_12` (`PAY_VAT_CREDIT_NOT_ALLOWED`; the switch is disabled for one) |
| Sucursal / almacén; Centro de costo, default the supplier's `centroCostoDefault` | UC-PAY-003, BR-PAY-009 | same; deliberate: the branch is required, active, no default; the cost centre active, default the supplier's suggested one; added: an optional business line and project, active, carried to every entry line like the branch and the cost centre, so an account that requires one can be used (the prototype asks only for sucursal and centro de costo; added by the user, 2026-11-23) |
| Line Tipo Inventario / Activo fijo / Gasto-servicio; a change resets product, concept and account (L6043) | UC-PAY-003 | same kinds (`INVENTARIO`, `ACTIVO_FIJO`, `GASTO`) and reset |
| Artículo (products of kind PRODUCTO) or Concepto / "Descripción del activo" (L6040) | UC-PAY-003 E2, E3 | same; deliberate: active products only (BR-INV-010) |
| Cantidad (default 1, thousandths) and "Precio unit. Q IVA incluido" (default empty) (`newLine20` L6036) | UC-PAY-003 | same: a new direct line starts at 1 (fixed 2026-11-23, parity check of 6c-1); a line from an order starts at its pending quantity (A1) |
| "Cuenta contable destino" with defaults by kind: the supplier's `ctaDebeDefault`, else the first imputable account whose name matches "invent", or the first asset that is not a bank, cash, receivables, IVA or inventory account, or the first expense or cost account (L6035, L6012) | UC-PAY-003 E3, BR-PAY-009, BR-PAY-012 | deliberate: an `INVENTARIO` line has no account (it posts to the `INVENTORY` role's); an `ACTIVO_FIJO` or `GASTO` line's account is checked by BR-PAY-009, its default the supplier's debit account; no account is picked by its name |
| Line total `lineGross20` = round(cents(unit) × mil(qty) / 1000) | UC-PAY-003, BR-PAY-009 | same, integers, rounded half up once per line |
| Add 1 line / add 5 lines / remove a line (L6036); five blank Inventario lines to start (`ensureLines20` L6037); a line with no amount skipped silently (`validateLine20` L6052) | UC-PAY-003 | deliberate: "Agregar línea" up to 50 and "Quitar" while more than one (as purchase orders); the page opens with one line, and an incomplete line is refused under its fields, never dropped (a skipped line would post less than the DTE says; the journal's review made the same choice for entries) |
| Preview (L6047): debit groups per account, IVA crédito, HABER CxP or bank, the retention line and the `calcISR20` text | UC-PAY-003 step 1, BR-PAY-012 | same preview before posting; deliberate: one line per invoice line, no bank line, no retention (BR-PAY-010) |
| Totals per line split by the IVA flag (`splitTax20` L6005 via `desglosar` L694, L6046) | UC-PAY-003, BR-PAY-008 | same per-line split; deliberate: the rate from `tax.api` at the invoice date (a-04 and c-14 pending), integer half up |
| "Seleccione un proveedor activo." (L6055); the entry guard "Proveedor no autorizado. Debe completar Revisión y aprobación del Gerente de Logística antes de registrar facturas." (L6268) | UC-PAY-003 E3, E4, BR-PAY-001 | same refusal, under the supplier's lock: `REFERENCE_NOT_FOUND` for an unknown supplier, `PAY_SUPPLIER_NOT_ACTIVE` with its status |
| "Esta factura ya fue registrada para el proveedor." (same supplier and document, ignoring case, L6055) | UC-PAY-003 E9, BR-PAY-002 | same idea; deliberate: by serie and número, among live invoices; a voided invoice's DTE can be recorded again |
| "La fecha está fuera del ejercicio." / "El período <name> está cerrado." (L6056) | UC-PAY-003 E12 | same: `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED` from the ledger |
| "Ingrese al menos una línea con cantidad y valor." | UC-PAY-003 E2 | same: `REQUIRED` on `lines` |
| "La factura excede el límite de crédito del proveedor (Q…)." (credit invoices with a limit above 0, L6059) | UC-PAY-003 E10, BR-PAY-003 | same: `PAY_CREDIT_LIMIT_EXCEEDED` with the limit, the balance and the total |
| Per line "cantidad inválida", "seleccione un artículo", "ingrese descripción", "seleccione una cuenta contable válida", "producto no encontrado" (`validateLine20` L6052, L6058) | UC-PAY-003 E2, E3 | same: `OUT_OF_RANGE`, `REQUIRED`, `REFERENCE_NOT_ALLOWED` or `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND` on the line's field |
| Over-billing check reading the screen's rows by index: "Línea N: está intentando facturar X, pero la OC solo tiene Y pendiente." (L7759-7762) | UC-PAY-003 E8, BR-PUR-004 | same check; deliberate: by the server under the order's lock, never from the screen (inventory 11.19) |
| Price may differ from the order's; no variance check (inventory 11.20) | UC-PAY-003, BR-PUR-005 | same |
| Success "Factura <doc> contabilizada. <n> líneas · Total Q… Partida: <numero>", then back to the list (L6068, L7764); any error `alert(e.message)` (L6070) | UC-PAY-003 step 13 | deliberate: the notice says the CMP number and the entry's number ("Se contabilizó la factura {number} con la partida {entry}."), not the DTE, the line count or the total, and the invoice's own page opens instead of the list: that page shows the DTE, the lines and the total; errors are codes the web translates |
| After posting, the order's `invoices[]`, `factura`, `compraId`, status FACTURADA or FACTURADA_PARCIAL, audit FACTURADA_COMPLETA / FACTURADA_PARCIAL on the order (L7764) | UC-PAY-003 step 10, UC-PUR-002, BR-PUR-004 | same statuses; deliberate: the order's invoices are read from the invoices, and the order's change is part of the invoice's audit event |
| Entry class FC, type EGR, origin COMPRAS, reference the CMP number, cost centre dimension, partner PROVEEDOR (L6060-6066) | UC-PAY-003 step 9, BR-PAY-012, BR-NUM-001 | deliberate: type `CO` (the modal's class CO, L5828, and the origin map's COMPRAS → CO, L2850), origin `PURCHASING`, document `SUPPLIER_INVOICE`, reference the CMP number, the branch, cost centre, business line and project on every line; the supplier is the document's, not a line partner |
| DEBE per account, the bases summed by account | UC-PAY-003, BR-PAY-012 | deliberate: one journal line per invoice line, not merged (the audit trail line by line) |
| DEBE IVA crédito fiscal to `p.ctaIVA` or `CTA.IVA_CREDITO` (112020101 after `MAP41`); HABER `p.ctaCXP` or `CTA.PROVEEDORES` = total | UC-PAY-003, BR-PAY-012, BR-SUP-006 | same: the supplier's own account when set, else the role's (`VAT_CREDIT`, `SUPPLIERS`) |
| CONTADO: HABER bank (`p.ctaBancoDefault` or `CTA.BANCO`) = total less the retention | none | deliberate: no contado (above) |
| ISR retention: a RETISR / AJ entry (Dr CxP, Cr `p.ctaRetISR` or `2118`), balance reduced, `S.retencionesProveedores` PENDIENTE_SAT (L6065); the CONTADO path not setting `retencionISR` (11.9) | UC-PAY-003 E5, BR-PAY-010 | deferred: ISR withholding (BR-PAY-004, BR-PAY-005, a later increment); until then a supplier whose ISR must be withheld is refused (`PAY_WITHHOLDING_NOT_AVAILABLE`) |
| Stock: each INVENTARIO line `moverInventario` COMPRA, quantity in thousandths, `valorEntrada` the line base, `documento` the CMP number, dated the invoice date (L6063) | UC-PAY-003 step 11, BR-INV-011, UC-INV-003 | same kind, quantity, value and document number; deliberate: dated the recording's business date (c-16 b), through `inventory.api.StockEntries` |
| ACTIVO lines push an asset `AF-00000N` with the base as value, category, rate and life (L6063) | none | deferred: UC-AST (the line posts its base to its account; the asset record waits) |
| GASTO lines move no stock and create nothing | UC-PAY-003 | same |
| Purchase record: id count + 1, `numero` CMP-000001 (correlativo COMPRA/CMP), fecha, sucursal, proveedor, documento, condición, subtotal, total, base, iva, saldo, estado RECIBIDA, partida, clasificación (or MIXTA), centro de costo, `ordenCompraId`, `ordenCompraNumero`, lines with `poLineId` (L6064) | UC-PAY-002, BR-NUM-002 | same content; deliberate: `CMP-YYYY-NNNNNN` from the series of the invoice date's year; status `CONTABILIZADA`; no condition; the due date and the stock date stored; the classification not stored (the lines' kinds say it); order lines by `orderLineNo` |
| Log `FACTURA_PROVEEDOR_MULTILINEA` "<num> · <name> · <doc> · <n> líneas · <total>" (L6067), INFO | UC-PAY-003 | deliberate: `audit_event` `supplier_invoice.record` (INFO) with the same facts (ADR-0010) |
| No permission checked in `postInvoice20`; `invoice.post` in `PROFILES27` for CONTADOR only (L6768-6775, inventory section 9) | UC-PAY-003 E1 | deliberate: `supplier_invoice.post` checked on the server (BR-APR-005) |
| The parallel modal "Factura de proveedor · integración contable" (`bba18NewInvoice` L5810-5813, wrapper L5938; post L5817-5832, wrapper L5939): one line, type, condition, IVA, branch, cost centre, its messages, status CONTABILIZADA, log `FACTURA_PROVEEDOR` | none | deliberate: one invoice path, the page of the bba20 chain; the modal is not ported (inventory 11.7), nor its swallowed retention errors (11.8) |
| Legacy `registrarCompra` L1091-1158 with `purchaseAdd` L2696 and `comprasUI` L2695 (not in the newest "Compras" group) | none | deliberate: legacy, superseded by the invoice page; not ported |
| SAT DTE mass import creating purchases `SAT-…` with the order not updated and no pending check (`bba41PostSelected` L8147-8150, inventory 14.4) | none | deferred: UC-INT (the import will record invoices through UC-PAY-003, so the order, duplicate and credit checks apply) |
| CxP list `apView` (L3792-3795): KPI cards Total por pagar, Corriente, 1–30, 31–60, 61–90, +90 | UC-PAY-005 | same tiles, at the date `asOf` |
| The buckets as cards only: six in `apView` L3792, five in `detailView` L5786; no chart | UC-PAY-005 | deliberate: since slice 11b (designed 2026-12-01, the user's approval), a column chart of the five buckets from `totals`, under the tiles (`UseCase-REP.md`, parity "Charts (slice 11b)") |
| CxP table: Proveedor (+ code), NIT, Saldo total, Corriente, 1-30, 31-60, 61-90, +90; a row for every supplier, zero included | UC-PAY-005 | same columns; deliberate: only suppliers with an open balance at `asOf`, a totals row added, a column "Facturas" (the count of open invoices, `invoiceCount`) added, sort by balance or name |
| CxP list: no filters; no payment action; "Ver proveedor" per row (wrapper L5843) | UC-PAY-005, UC-PAY-001, UC-PAY-008 | deliberate: the date `asOf` and a supplier filter; a row opens the supplier's open invoices (UC-PAY-001 with `supplierId` and `open=true`); "Pagar" per row for `payment.prepare` opens the payment's page with the supplier chosen (UC-PAY-008 A1, built with increment 6c-2). The print button the screen gets from patch `bbafIr` (L4176-4180, L4295-4297): same, "Imprimir" with the print layout of the books (UC-PAY-005 A3) |
| `dueInfo` (L3791): due = fecha + (`diasCredito`, or 30 when 0), aged against the fixed `FINAL_TODAY` 2026-08-18 (L3763), buckets current (≤ 0), 1-30, 31-60, 61-90, +90 | UC-PAY-005, BR-PAY-007 | same buckets; deliberate: the due date stored at recording, 0 credit days due on the invoice date, aged at `asOf` (today by default) (inventory 11.12) |
| Supplier file (sup19 `detail` L5916): invoice table, "Registrar pago" (`bba18PayOpen` L5834, the newest open invoice), payment modal L5835-5837, Pagos, Estado de cuenta, PAGADA at balance 0 | UC-SUP-002, UC-PAY-001 | the invoice table, the balance, "Utilizado", "+ Factura proveedor" and "Ir a CxP" are UC-SUP-002's section "Facturas / cuentas por pagar" (built 2026-11-23; `UseCase-SUP.md`, "Prototype parity"), which lists the supplier's invoices through UC-PAY-001; the section "Pagos" and "Registrar pago" are UC-SUP-002's, revised with increment 6c-2 (built: the latest payments through UC-PAY-006, "Registrar pago" to UC-PAY-008); PAGADA at balance 0 is the web's "Pagada" from the computed balance (no stored status, BR-PAY-013); the statement of account built with slice 15a as UC-PAY-030 (the parity table "Estado de cuenta del proveedor" below); the stop guard with a balance is UC-SUP-008 E5 |
| `moverInventario` (L846-879): COMPRA among the inflows, kardex row with `costoUnitario = floor(valor*1000/cantidad)`; stock created by the invoice, never by the order; the stock moved before the document is saved, no rollback (inventory section 7) | UC-PAY-003, UC-INV-003 | same: only the invoice moves stock; deliberate: one transaction (the invoice, its entry and its stock commit or fail together); the kardex's unit cost is UC-INV-003's |
| No void of a purchase document; `anularPartida` L758-774 only for sales; the text "Documento contabilizado: No se borra; se reversa" (L5796) (inventory section 8) | UC-PAY-004, BR-PAY-011 | deliberate: a void added, with limits (unpaid, stock not moved since), reversing the entry and the stock |
| Retention status ANULADA filtered but never set (inventory section 8) | none | deferred: ISR withholding (later increment) |
| `can` fails open when `bba27Can` is missing; `payment.view`, `payment.prepare` for TESORERIA, unchecked (inventory section 9) | every endpoint | deliberate: every endpoint checks on the server and denies by default (BR-APR-005); `supplier_invoice.void` new; `supplier_invoice.review` and `.approve` stay unused (`PERMISSIONS.md`) |
| Logged events `FACTURA_PROVEEDOR_MULTILINEA`, `FACTURA_PROVEEDOR`, `COMPRA_REGISTRADA` (inventory section 10) | UC-PAY-003, UC-PAY-004 | deliberate: `supplier_invoice.record` and `supplier_invoice.void` |
| V136 (slice 12b): the local invoice's item line debits the item's inventory account (`plan()` L13633), refusing an item without one (`acc` L13499, "Cuenta no válida o sin configurar"); the line's business line is the item's, else the account rule's, else LN-CORP (L13633, `ledgerNormalizeDims` L3238); a class change resets the item's accounts (L13412) | UC-PAY-003 revision 12b | same for the item's account and business line; deliberate: the INVENTORY role is the fallback where neither the item nor its class names one (D3 fallback, 2026-12-01), no business line is guessed from an account rule or LN-CORP (BR-DIM-002), a class change resets nothing (12a), and an account that requires a dimension refuses the posting (BR-JRN-013; V136 never refuses) |
| Logged `PAGO_PROVEEDOR`, `GASTO_REGISTRADO` | UC-PAY-008..011 | deliberate: `PAGO_PROVEEDOR` is `supplier_payment.prepare`, `.approve`, `.reject`, `.void` (built with increment 6c-2, "Payments" below); `GASTO_REGISTRADO` deferred: UC-PAY (expenses, a later increment) |
| Account codes outside the official chart: `ISR_HOLD` 2106, fallback 2118, supplier defaults 1202 and 6109, asset 120201 (inventory 11.10, 11.11) | UC-PAY-003, BR-PAY-012 | deliberate: accounts by system role or the supplier's own, all from the official chart (BR-COA-007); the legacy codes are not ported (conflict #1) |
| Payment bank select can be empty (11.14); expenses without IVA, supplier or CxP (11.15) | UC-PAY-008 | deliberate: the payment picks an active bank account of the treasury master, and the page says so when there is none ("Payments" below, built with increment 6c-2); expenses deferred: UC-PAY (a later increment) |
| Libro de Compras: every base under "Compras", "Servicios" always "—", Tipo Doc always FACT (11.16) | UC-REP-001 | deliberate: goods are the bases of the `INVENTARIO` lines, services those of the `GASTO` lines (BR-REP-004, user 2026-11-28); deliberate (decided 2026-11-28, built 2026-11-30): "Tipo Doc." is the invoice's stored `dte_type`, and an `FPEQ`'s total is in "Peq. contrib." (`UseCase-REP.md`, parity) |
| Receiving and three-way match only as text (11.17); "CxP" and "SAT" text that transmits nothing (11.18) | none | deliberate: no receiving in the prototype nor asked for; transmission to SAT deferred: UC-INT |
| V136 (slice 12c): an invoice billing an order at another price or above its pending waits for the authorisation of its differences (c-62) | UC-PAY-002, UC-PAY-012..015 | same since slice 12c stage 5: the invoice's page shows "Diferencias con la orden" (per line the price per unit ordered and invoiced, the pending and the invoiced units) with "Autorizar" and "Rechazar diferencia" (`supplier_invoice.approve`, not for its recorder), "Comparar con la orden" after the revision or once the differences changed (user decision 2026-12-07 (b)), and "Descartar"; the list's chips "Por autorizar" and "Diferencia rechazada" |
| Demo seeds with `COM-` numbering (11.21) | none | deliberate: no demo invoices are seeded (the e2e specs record theirs, with DTE numbers unique per run) |

**Payments** (built with increment 6c-2). From the prototype inventory of 2026-11-23 (`prototype-scout`, increment 6c-2): one live way to pay, "Registrar pago" on the supplier file L5916 through `bba18PayOpen` L5834, the modal `bba18PayInvoice` L5835-5836 and the posting `bba18PostPayment` L5837; one invoice per payment, posted at once, no approval, no void, no payments list, no bank movement, no cheque register; several payment screens are dead code.

| Prototype (element and line) | Here | Status |
|---|---|---|
| "Registrar pago" on the supplier file, card "Crédito y pagos", disabled without open invoices (L5916) → `bba18PayOpen` L5834: the first invoice with a balance, newest first; "El proveedor no tiene facturas pendientes." | UC-SUP-002, UC-PAY-008 | same entry point; deliberate: shown for `payment.prepare` on an `ACTIVO` supplier with a balance above 0 (hidden otherwise, as the page's other actions); the page lists every open invoice of the supplier and the treasurer picks which and how much (BR-PAY-006), instead of paying the newest one only |
| Dead `sup18` `detailView` L5786 ("Registrar pago" L5790, "Pagar" per invoice L5793, tab "Pagos" L5792); no "Pagos" screen or menu entry (Tesorería menu L6374) | UC-PAY-006, UC-PAY-007 | deliberate: a list "Pagos a proveedores" under "Compras" and a payment's page, which the approval needs (a tray of pending payments, approve, reject, void); the dead code is not ported. Not strictly dead: after a payment the prototype reopens the supplier file (`bba18PostPayment` wrapper L5940), where the `sup18` panel "Historial de pagos" (L5794) can flash before the winning file replaces it |
| Modal "Pago a proveedor": method tiles CHEQUE / TRANSFERENCIA (the default, always reset, ignoring the supplier's `metodoPago`) / ACH / ELECTRONICO (L5835-5836) | UC-PAY-008, BR-PAY-006, BR-PAY-015 | same four methods; deliberate: the default is the supplier's payment method; TRANSFERENCIA, ACH and ELECTRONICO only while the supplier's bank details are verified (the qualification requires it, L6825, L6194-6201; the modal did not check) |
| Fecha, default today | UC-PAY-008, BR-PAY-006 | same default; deliberate: not after today, not before 2026-01-01, not before the latest date of its invoices; its year names the PAG number |
| Monto, default the balance; partial payments `0 < amount <= saldo` | UC-PAY-008, BR-PAY-013 | same partial payments; deliberate: one amount per invoice, empty until the treasurer types it or presses "Pagar saldo" (the available amount: the balance less what pending payments hold); several invoices in one payment |
| Cuenta bancaria from `bankOptions` L5833 (posting asset accounts whose name matches `/banco/i`); the select can be empty (11.14) | UC-PAY-008, BR-PAY-006, UC-TRE-001 | deliberate: an active bank account of the treasury master in GTQ, credited on its ledger account; the default is the active bank account on the supplier's "PAGO · Cuenta bancaria", or on the `BANK` system role's account when the supplier names none (the effective account its page shows, UC-SUP-002); with no active bank account the page says so and sends nothing |
| "Referencia / número de cheque" required; "Ingrese la referencia bancaria o número de cheque." | UC-PAY-008 E2, BR-PAY-006, BR-PAY-016 | same required field (`REQUIRED` on `reference`), entered at preparation (the user's answer, "At prepare"); deliberate: 1 to 40 letters, digits, dashes, slashes and spaces; a cheque number once per bank account (`PAY_CHEQUE_DUPLICATE`) |
| Beneficiario, read-only, the supplier's name | UC-PAY-008, UC-PAY-007 | same, read-only; deliberate: the supplier's beneficiary, or its legal name when it has none, with its bank details on the payment's page for the approver (`payee`, while pending); not stored with the payment |
| Observación, optional | UC-PAY-008 | same: `notes`, up to 500 characters |
| Buttons "Cancelar" / "Aplicar pago y contabilizar" | UC-PAY-008, UC-PAY-009 | deliberate: "Enviar a aprobación"; the finance manager's "Aprobar" posts it (the fork answered by the user: prepare, then approve). After it the prototype closes the modal and reopens the supplier file (L5940); here a toast "Se envió a aprobación el pago {número}." and the payment's page. The modal's note "El pago disminuye CxP y acredita la cuenta bancaria seleccionada. La conciliación bancaria relacionará después este movimiento con el estado de cuenta." (L5835) is not shown: the confirmation says the payment goes to approval and posts only then; the reconciliation waits for a later treasury increment |
| "La factura no tiene saldo pendiente."; "El monto debe ser mayor que cero y no puede exceder el saldo." | UC-PAY-008 E2, E5 | same: `OUT_OF_RANGE` on `lines[n].amount` below 1 cent; `PAY_AMOUNT_ABOVE_BALANCE` with the balance and what pending payments hold |
| "Factura o proveedor no encontrado." | UC-PAY-008 E3 | same: `REFERENCE_NOT_FOUND` on the field |
| "El período del pago no está abierto." (checked when the modal posts) | UC-PAY-009 E8 | same refusal, at the approval, which posts (`JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`); deliberate: the payment stays pending, to be rejected and prepared again or approved once the period opens; the preparation posts nothing and checks no period |
| Not checked: the date against the invoice's, a repeated reference, the bank's balance, the supplier's bank verification, the supplier's status | UC-PAY-008, UC-PAY-009, BR-PAY-006, BR-PAY-014, BR-PAY-015, BR-PAY-016 | deliberate: the date, a repeated cheque number, the verification and the supplier's status (`ACTIVO` at preparation and at approval, BR-PAY-014) are checked; the bank's balance is not (an overdraft is the bank's to refuse, and the ledger may lag the bank): same as the prototype |
| Number `correlativo('PAGO_PROVEEDOR', 'PAG')` (L705-708) | UC-PAY-008, BR-NUM-002 | same prefix; deliberate: `PAG-YYYY-NNNNNN` of the payment date's year, taken at preparation; a rejected or voided payment keeps it |
| Entry type EG, origin PAGOS_PROVEEDORES, `referencia` the PAG number, concept "Pago proveedor <nombre> · <factura> · <METHOD>" (`crearPartida` L2848) | UC-PAY-009, BR-PAY-018 | same type and reference; deliberate: origin `PURCHASING`, document `SUPPLIER_PAYMENT`; concept "Pago <PAG> · <razón social> · <método> <referencia>" (the invoices are its lines); no partner on the entry (the prototype's `partner: {type: 'PROVEEDOR'}`): the entry names its document, the payment, which names the supplier |
| Lines: Debe `CTA.PROVEEDORES` "Aplicación factura X"; Haber the chosen bank "<METHOD> · <ref>"; no ISR or IVA lines | UC-PAY-009, BR-PAY-018 | same shape; deliberate: one debit per invoice on the payables account its own entry credited (the supplier's own or the role's at the time), with that line's dimensions, description "Aplicación factura <CMP>" (the invoice's own number, not its DTE `documento` as in the prototype: the DTE is on the invoice's page); the credit "<método> · <referencia>" on the bank account's ledger account, with no dimension |
| Effect: the invoice's `saldo` minus the amount, floored at 0; no PAGADA status | UC-PAY-001, UC-PAY-002, BR-PAY-013 | same, no status; deliberate: the balance is computed from the posted payments and never floored (an amount never exceeds it); the web shows "Pagada" at 0 |
| Record `S.pagosProveedores` `{numero, fecha, proveedorId, compraId, factura, monto, metodo, referencia, nota, banco, partida, status: 'APLICADO'}` | UC-PAY-007, BR-PAY-017 | deliberate: statuses `PENDIENTE_APROBACION`, `CONTABILIZADO`, `RECHAZADO`, `ANULADO`; the invoices as lines of the payment |
| No approval in code; role matrix TESORERIA `payment.view` and `payment.prepare` (L6774), FIN_GER `payment.view` and `payment.approve` (L6775), AUDITOR `payment.view` (L6776); plan 'PAY' "Tesorería prepara / Gerencia Financiera autoriza / Tesorería ejecuta", "Quien prepara no debe ser quien autoriza" (L6791) | UC-PAY-008, UC-PAY-009, UC-PAY-011, BR-PAY-017, BR-APR-002 | deliberate: enforced, as a one-step round of the approval engine (ADR-0017): the preparer cannot approve or reject; "Tesorería ejecuta" (the release at the bank) is outside the system, its reference entered at preparation. The plan's second sentence, "Cambios bancarios del proveedor requieren nueva aprobación.", is the supplier's: a change of its bank details restarts its approval (BR-SUP-001), and a supplier out of `ACTIVO` is not paid (BR-PAY-014) |
| No void (the generic `anularPartida` L758-774 is not wired to payments) | UC-PAY-010, BR-PAY-019 | deliberate: a void with a reason by the finance manager (`payment.void`), reversing the entry and restoring the balances |
| Supplier stop refused while its balance is open (L5927) | UC-SUP-008 E5 | same (increment 6c-1); a posted payment lowers the balance, so a supplier paid in full can be stopped |
| No payments list; the supplier page computes `pays()` and never renders it; the dead "Historial de pagos" (L5794): Fecha, Pago, Factura, Método, Referencia/cheque, Monto, Partida; empty "Aún no hay pagos registrados." | UC-PAY-006, UC-SUP-002 | same columns on the list (Fecha, Número, Proveedor, Método, Referencia, Total, Estado, Partida) and on the supplier's section "Pagos"; deliberate: the list adds "Cuenta bancaria" (a company pays from several, and the list filters by it); "Factura" on the payment's page (a payment pays several); the design system's empty state |
| Payables `apView` L3792 sums the invoices with `saldo > 0` | UC-PAY-005 | same, with the payments posted on or before `asOf` subtracted (BR-PAY-007) |
| Bank side: no bank movement, no reconciliation link, no cheque register, no balance check; `bbaConciliacion` L5328-5345 static ("PAGO PROVEEDOR … relacionar pago existente; no duplicar partida") | UC-PAY-009, BR-TRE-008, BR-TRE-004 | same, no bank movement: a payment is not one (BR-TRE-004) and shows in the bank account's balance and general ledger; deliberate: it counts as a movement for the freeze of the bank account's ledger account (BR-TRE-008); the cheque register, cheque printing and the reconciliation wait for later treasury increments ("Not written yet") |
| Log `PAGO_PROVEEDOR` "<PAG> · <proveedor> · <monto> · <método>", INFO (L5837) | UC-PAY-008..011 | deliberate: `audit_event` `supplier_payment.prepare`, `.approve` (INFO), `.reject` (WARNING), `.void` (INFO) |
| ISR: `calcISR20` L6006, ISR taken at invoice time (L5939, L6065); SAT remittance `bba19PayRetentionSAT` L5934-5935 (EG, RETENCIONES_ISR) | none | deferred: UC-PAY (ISR withholding, a later increment); a payment withholds nothing (BR-PAY-006) |
| Cash purchase V20 L6061 credits the bank directly (dropped with 6c-1) | UC-PAY-003, UC-PAY-008 | deliberate: an invoice, then a payment |

### Estado de cuenta del proveedor (`supplierAccountRows` V136 L6158, tab L6185/L6188, CSV L6271), slice 15a

From prototype-scout, 2026-12-07. The last definition wins: the statement is dead code in V136. `detailView` (L6179), which holds the tab, is reached only from its own tab handler (L6193-6228): `bba18OpenSupplier` is redefined at L6369 to open `detail` (sup19, L6349), the winning supplier page, which has no tab bar, no statement and no CSV; the winning list `VISTAS.proveedores` (L8095) has no entry to it either (inferred from the call graph, not run in a browser).

| Prototype (element and line) | Here | Status |
|---|---|---|
| Tab "Estado de cuenta" beside "Facturas y CxP", "Pagos", "Control / auditoría"; panel "Estado de cuenta del proveedor" (L6185, L6188; unreachable) | UC-PAY-030 | deliberate (c-98 b): a page of its own, `/compras/estado-de-cuenta`, linked from the supplier's page and from each payables aging row, for `supplier_invoice.read` with `payment.read` |
| Rows: each invoice (FACTURA, `documento` or `numero`, "clasificación · número", credit = total) and each payment (PAGO, "método · referencia", debit = monto), by date, every document of the supplier with no state filter (L6151, L6152, L6158, L6341) | UC-PAY-030, BR-PAY-040 | deliberate: a range (1 January to today by default, at most 366 days); an opening balance (the aging at the day before); the invoices on their date, the posted payments on theirs, and each void as a movement of its own on its date; a payment rejected or still waiting for approval never appears |
| Columns Fecha, Tipo, Documento, Descripción, Débito / Pago, Crédito / Factura, Saldo; running balance = credit − debit (L6188) | UC-PAY-030 A4 | same columns in substance (Fecha, Tipo, Documento, Referencia, Vence, Cargo, Abono, Saldo), the document linking to the invoice or the payment; the closing is the aging's total at the range's end, so the statement and the aging never disagree |
| No totals, no opening, no open documents | UC-PAY-030 | deliberate: the tiles Saldo inicial, Cargos, Abonos, Saldo final, and the open invoices at the end with their DTE, balance and days past due |
| "PDF / Imprimir" (`window.print()`) (L6188) | UC-PAY-030 A3 | same: the browser's print layout |
| "Excel / CSV" alerts "Exportación CSV deshabilitada en esta versión segura." (L6271; stubs L5589, L6519) | UC-PAY-030 A2 | deliberate: a working CSV of the same request (`Accept: text/csv`), `estado-de-cuenta-proveedor-{from}-{to}.csv`, its text cells neutralised, audited as `report.export` |
| No customer statement | UC-SAL-025 | deliberate (c-98 b): the customer's twin, `/ventas/estado-de-cuenta` |

---

## Use Cases by Actor

### Treasurer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-008 | Prepare a supplier payment | `POST /api/v1/supplier-payments` | `payment.prepare` | BR-PAY-006, BR-PAY-013, BR-PAY-014, BR-PAY-015, BR-PAY-016, BR-PAY-017, BR-APR-001, BR-APR-005, BR-SUP-003, BR-TRE-002, BR-NUM-002, BR-PAY-045 |
| UC-PAY-020 | Prepare a payment to SAT: a month's withholdings, or since slice 14h another tax | `POST /api/v1/sat-payments` | `payment.prepare` | BR-PAY-027, BR-PAY-030, BR-PAY-005, BR-APR-001, BR-NUM-002; A1, another tax (`IMPUESTO`), built with slice 14h, 2026-12-11 (TC-PAY-020-06, TC-PAY-020-07, `SatTaxPaymentApiTest`) |
| UC-PAY-038 | Read the payment settings | `GET /api/v1/payment-settings` | `payment.read` | BR-PAY-043 |
| UC-PAY-039 | Change the payment settings | `PUT /api/v1/payment-settings` | `payment_setting.update` | BR-PAY-043 |

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-014 | Compare a rejected invoice with its order again | `POST /api/v1/supplier-invoices/{id}/compare` | `supplier_invoice.post` | BR-PAY-023, BR-PUR-010, BR-PUR-009, BR-PAY-022, BR-APR-005 |
| UC-PAY-015 | Discard a waiting invoice | `POST /api/v1/supplier-invoices/{id}/discard` | `supplier_invoice.post` | BR-PAY-023, BR-PAY-002, BR-PER-005, BR-APR-005 |
| UC-PAY-035 | Ask to upload a non-FEL document's support for a supplier | `POST /api/v1/suppliers/{id}/invoice-supports/uploads` | `supplier_invoice.post` | BR-PAY-041 |
| UC-PAY-036 | Confirm the uploaded support | `PUT /api/v1/invoice-supports/{uploadId}/confirm` | `supplier_invoice.post` | BR-PAY-041 |
| UC-PAY-037 | Mark an invoice's support reviewed | `POST /api/v1/supplier-invoices/{id}/support/review` | `supplier_invoice.post` | BR-PAY-041, BR-APR-002 |
| UC-PAY-017 | Record a withholding's SAT certificate | `PATCH /api/v1/isr-withholdings/{id}` | `isr_withholding.update` | BR-PAY-005 |
| UC-PAY-003 | Record a supplier invoice | `POST /api/v1/supplier-invoices` | `supplier_invoice.post` | BR-PAY-001, BR-PAY-002, BR-PAY-003, BR-PAY-007, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-PUR-004, BR-PUR-005, BR-SUP-003, BR-SUP-006, BR-SUP-010, BR-DIM-002, BR-INV-003, BR-INV-009, BR-INV-010, BR-INV-011, BR-TAX-001, BR-TAX-016, BR-COA-007, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-NUM-002, BR-INV-015, BR-APR-005 |

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-004 | Void a supplier invoice | `POST /api/v1/supplier-invoices/{id}/void` | `supplier_invoice.void` | BR-PAY-011, BR-PUR-004, BR-INV-009, BR-INV-012, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-APR-007 |
| UC-PAY-009 | Approve a supplier payment, which posts it | `POST /api/v1/supplier-payments/{id}/approve` | `payment.approve` | BR-PAY-006, BR-PAY-013, BR-PAY-014, BR-PAY-015, BR-PAY-017, BR-PAY-018, BR-TRE-008, BR-APR-001, BR-APR-002, BR-APR-005, BR-SUP-003, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-DIM-002, BR-PAY-045 |
| UC-PAY-010 | Void a supplier payment | `POST /api/v1/supplier-payments/{id}/void` | `payment.void` | BR-PAY-019, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-NUM-002, BR-APR-005, BR-APR-007, BR-TRE-013, BR-PAY-045 |
| UC-PAY-011 | Reject a supplier payment | `POST /api/v1/supplier-payments/{id}/reject` | `payment.approve` | BR-PAY-017, BR-APR-002, BR-APR-005, BR-NUM-002 |
| UC-PAY-021 | Approve a payment to SAT, which posts it | `POST /api/v1/sat-payments/{id}/approve` | `payment.approve` | BR-PAY-027, BR-APR-002, BR-TRE-008; A1 built with slice 14h (TC-PAY-021-10..12) |
| UC-PAY-022 | Reject a payment to SAT | `POST /api/v1/sat-payments/{id}/reject` | `payment.approve` | BR-PAY-027, BR-APR-002; revision 14h (TC-PAY-022-04) |
| UC-PAY-023 | Void a payment to SAT | `POST /api/v1/sat-payments/{id}/void` | `payment.void` | BR-PAY-027, BR-APR-007; A1 built with slice 14h (TC-PAY-023-07) |
| UC-PAY-050 | Record a supplier's credit note | `POST /api/v1/supplier-credit-notes` | `supplier_invoice.post` | BR-PAY-049, BR-INV-001, BR-NUM-002 |
| UC-PAY-051 | List the suppliers' credit notes | `GET /api/v1/supplier-credit-notes` | `supplier_invoice.read` | BR-PAY-049 |
| UC-PAY-052 | See a supplier's credit note | `GET /api/v1/supplier-credit-notes/{id}` | `supplier_invoice.read` | BR-PAY-049 |
| UC-PAY-053 | Void a supplier's credit note | `POST /api/v1/supplier-credit-notes/{id}/void` | `supplier_invoice.void` | BR-PAY-049, BR-APR-007, BR-JRN-019 |
| UC-PAY-054 | Request a supplier's regularisation note | `POST /api/v1/supplier-regularisations` | `supplier_regularisation.request` | BR-PAY-051, BR-PAY-043, BR-NUM-002 |
| UC-PAY-055 | Approve a supplier's regularisation note, which posts it | `POST /api/v1/supplier-regularisations/{id}/approve` | `supplier_regularisation.approve` | BR-PAY-051, BR-APR-002, BR-JRN-014 |
| UC-PAY-056 | Reject a supplier's regularisation note | `POST /api/v1/supplier-regularisations/{id}/reject` | `supplier_regularisation.approve` | BR-PAY-051, BR-APR-002 |
| UC-PAY-057 | List the supplier's regularisation notes | `GET /api/v1/supplier-regularisations` | `supplier_invoice.read` | BR-PAY-051, BR-PAY-052 |
| UC-PAY-058 | See a supplier's regularisation note | `GET /api/v1/supplier-regularisations/{id}` | `supplier_invoice.read` | BR-PAY-051 |
| UC-PAY-059 | Void a supplier's regularisation note | `POST /api/v1/supplier-regularisations/{id}/void` | `supplier_regularisation.void` | BR-PAY-051, BR-PAY-052, BR-APR-007, BR-JRN-019 |
| UC-PAY-041 | List the expense reports of employee advances | `GET /api/v1/expense-reports` | `advance.read` | BR-PAY-047 |
| UC-PAY-042 | See an expense report | `GET /api/v1/expense-reports/{id}` | `advance.read` | BR-PAY-047 |
| UC-PAY-043 | Submit an expense report of an employee advance | `POST /api/v1/expense-reports` | `expense_report.create` | BR-PAY-047, BR-PAY-043, BR-NUM-002 |
| UC-PAY-044 | Approve an expense report, which posts it and settles the advance | `POST /api/v1/expense-reports/{id}/approve` | `expense_report.approve` | BR-PAY-047, BR-APR-002, BR-JRN-018 |
| UC-PAY-045 | Reject an expense report | `POST /api/v1/expense-reports/{id}/reject` | `expense_report.approve` | BR-PAY-047, BR-APR-002 |
| UC-PAY-046 | Void a posted expense report | `POST /api/v1/expense-reports/{id}/void` | `expense_report.void` | BR-PAY-047, BR-APR-007, BR-JRN-019 |
| UC-PAY-047 | Record an advance to an employee | `POST /api/v1/employee-advances` | `advance.create` | BR-PAY-044, BR-PAY-045, BR-NUM-002 |
| UC-PAY-048 | See an advance to an employee | `GET /api/v1/employee-advances/{id}` | `advance.read` | BR-PAY-045 |
| UC-PAY-060 | Prepare a payment of employee advances | `POST /api/v1/employee-payments` | `payment.prepare` | BR-PAY-044, BR-PAY-045, BR-PAY-020, BR-PAY-042 |
| UC-PAY-061 | See a payment to an employee | `GET /api/v1/employee-payments/{id}` | `payment.read` | BR-PAY-044 |
| UC-PAY-062 | Approve a payment to an employee, which posts it | `POST /api/v1/employee-payments/{id}/approve` | `payment.approve` | BR-PAY-044, BR-APR-002 |
| UC-PAY-063 | Reject a payment to an employee | `POST /api/v1/employee-payments/{id}/reject` | `payment.approve` | BR-PAY-044, BR-APR-002 |
| UC-PAY-064 | Void a payment to an employee | `POST /api/v1/employee-payments/{id}/void` | `payment.void` | BR-PAY-044, BR-APR-007 |
| UC-PAY-049 | List the vouchers of the petty-cash funds | `GET /api/v1/petty-cash-vouchers` | `petty_cash.read` | BR-PAY-048 |
| UC-PAY-065 | Record a voucher of a petty-cash fund | `POST /api/v1/petty-cash-vouchers` | `petty_cash.operate` | BR-PAY-048, BR-PAY-043 |
| UC-PAY-066 | Discard an open voucher | `POST /api/v1/petty-cash-vouchers/{id}/discard` | `petty_cash.operate` | BR-PAY-048 |
| UC-PAY-067 | See a voucher of a petty-cash fund | `GET /api/v1/petty-cash-vouchers/{id}` | `petty_cash.read` | BR-PAY-048 |
| UC-PAY-068 | List the advances to employees | `GET /api/v1/employee-advances` | `advance.read` | BR-PAY-044 |
| UC-PAY-069 | List the payments to employees | `GET /api/v1/employee-payments` | `payment.read` | BR-PAY-044 |
| UC-PAY-034 | Void an advance's refund | `POST /api/v1/advance-refunds/{id}/void` | `advance_refund.void` | BR-PAY-031, BR-APR-007, BR-JRN-019, BR-TRE-013, BR-TRE-016, BR-TRE-018, BR-APR-005 |

### Treasurer or accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-024 | Complete a payment to SAT's BancaSAT reference | `PATCH /api/v1/sat-payments/{id}/bank-reference` | `payment_reference.update` | BR-PAY-029, BR-PAY-027 |
| UC-PAY-025 | Complete an electronic supplier payment's bank reference | `PATCH /api/v1/supplier-payments/{id}/bank-reference` | `payment_reference.update` | BR-PAY-029, BR-PAY-016, BR-TRE-018 |
| UC-PAY-033 | Record an advance's refund, by hand or from a statement line | `POST /api/v1/advance-refunds` | `advance_refund.create` | BR-PAY-031, BR-PAY-045, BR-PAY-046, BR-TRE-008, BR-TRE-015, BR-TRE-016, BR-TRE-018, BR-NUM-002, BR-JRN-013, BR-JRN-014, BR-JRN-018, BR-APR-005 |

### Logistics manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-012 | Authorise an invoice's differences, which posts it | `POST /api/v1/supplier-invoices/{id}/authorize` | `supplier_invoice.approve` | BR-PAY-022, BR-PUR-009, BR-PUR-004, BR-INV-011, BR-PAY-001, BR-PAY-003, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-INV-017, BR-APR-002, BR-APR-005 |
| UC-PAY-013 | Reject an invoice's differences | `POST /api/v1/supplier-invoices/{id}/reject-difference` | `supplier_invoice.approve` | BR-PAY-022, BR-PUR-009, BR-APR-002, BR-APR-005 |

### Advances Use Cases (slice 14c-1)

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-027 | List advances | `GET /api/v1/advances` | `advance.read` | BR-PAY-045, BR-APR-005 |
| UC-PAY-028 | See an advance | `GET /api/v1/advances/{id}` | `advance.read` | BR-PAY-045, BR-APR-005 |
| UC-PAY-031 | List the advances' refunds | `GET /api/v1/advance-refunds` | `advance.read` | BR-PAY-031, BR-APR-005 |
| UC-PAY-032 | See an advance's refund | `GET /api/v1/advance-refunds/{id}` | `advance.read` | BR-PAY-031, BR-APR-005 |
| UC-PAY-029 | Record an advance to a supplier or for an import | `POST /api/v1/advances` | `advance.create` | BR-PAY-045, BR-PAY-014, BR-NUM-002, BR-APR-005 |
| UC-PAY-040 | Cancel an advance not yet paid | `POST /api/v1/advances/{id}/cancel` | `advance.cancel` | BR-PAY-045, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-001 | List supplier invoices | `GET /api/v1/supplier-invoices` | `supplier_invoice.read` | BR-PAY-013, BR-APR-005 |
| UC-PAY-002 | See a supplier invoice | `GET /api/v1/supplier-invoices/{id}` | `supplier_invoice.read` | BR-PAY-008, BR-PAY-013, BR-APR-005 |

### Payables reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-005 | See the payables aged by supplier | `GET /api/v1/payables` | `payment.read` | BR-PAY-007, BR-APR-005 |
| UC-PAY-006 | List supplier payments | `GET /api/v1/supplier-payments` | `payment.read` | BR-APR-005 |
| UC-PAY-007 | See a supplier payment | `GET /api/v1/supplier-payments/{id}` | `payment.read` | BR-APR-002, BR-APR-005 |
| UC-PAY-016 | List the ISR withholdings | `GET /api/v1/isr-withholdings` | `payment.read` | BR-PAY-005, BR-TAX-025 |
| UC-PAY-018 | List payments to SAT | `GET /api/v1/sat-payments` | `payment.read` | BR-PAY-027; revision 14h (2026-12-11): the `taxType` answer and filter (TC-PAY-018-05) |
| UC-PAY-019 | See a payment to SAT | `GET /api/v1/sat-payments/{id}` | `payment.read` | BR-PAY-027; revision 14h: the line's kind and account (TC-PAY-019-04) |
| UC-PAY-026 | List the kinds of payment to SAT and the tax types with their accounts on a date | `GET /api/v1/sat-payment-types` | `payment.read` | BR-TAX-026, BR-PAY-030 |
| UC-PAY-070 | List the DUCAs a payment to SAT may still pay | `GET /api/v1/sat-payment-ducas` | `payment.read` | BR-PUR-017, BR-PAY-030 |
| UC-PAY-030 | See a supplier's statement of account | `GET /api/v1/suppliers/{id}/account-statement` | `supplier_invoice.read` + `payment.read` | BR-PAY-040, BR-PAY-007, BR-APR-005, BR-PAY-045 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**Money and quantities** are integer cents and thousandths (ADR-0005), also on the wire. A line's `amount` is `quantity × unitPrice / 1000` rounded half up (BR-PAY-009); with IVA credit its `base` is `amount × 10 000 / (10 000 + vatRate)` rounded half up and its `vat` the rest, without it `base = amount` and `vat = 0` (BR-PAY-008); the invoice's `base`, `vat` and `total` are the sums.

**The balance of an invoice** is its total minus its payments; in 6c-1, before payments existed, the balance of a `CONTABILIZADA` invoice was its total and that of an `ANULADA` one 0. "Con saldo" (`open`) means a balance above 0. **Since 6c-2 (built):** the balance is the total less the amounts of the invoice's posted (`CONTABILIZADO`) payments, computed on each read from `supplier_payment_line` and never stored (BR-PAY-013); what pending payments hold is answered beside it (`pendingPayments`); a `CONTABILIZADA` invoice with balance 0 reads "Pagada" in the web (no stored status).

**The invoice's shape** (`SupplierInvoiceResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `number` | `CMP-YYYY-NNNNNN` |
| `status` | `CONTABILIZADA`, `ANULADA` |
| `supplier` | `{ id, code, legalName, nit, status }` |
| `dteSeries`, `dteNumber`, `dteAuthorization` | As recorded; `dteAuthorization` `null` when not given |
| `invoiceDate`, `dueDate`, `stockDate` | ISO dates |
| `branch`, `costCenter`, `businessLine`, `project` | `{ id, code, name, active }`; each but `branch` `null` when not set |
| `purchaseOrder` | `{ id, number, status }`, `null` for a direct invoice |
| `vatCredit`, `vatRate` | Boolean; basis points (1200) |
| `currency` | `GTQ` |
| `total`, `base`, `vat`, `balance` | Cents; `balance` as above (6c-2: less its posted payments) |
| `idp` | Cents: the IDP of a fuel purchase, outside the lines and the IVA base, 0 when none (since slice 17-rest stage 5, BR-TAX-030); `total` = `base` + `vat` + `idp` |
| `pendingPayments` | Cents (6c-2): the amounts of the invoice's payments pending approval, which hold what can still be paid (BR-PAY-013); `0` when none |
| `lineCount`, `notes` | 1 to 50; text or `null` |
| `entry`, `reversal` | `{ id, number, status }` of its entry (from `Postings.states`); `{ id, number }` of the reversal, `null` until voided |
| `recordedBy` | `{ id, name }` |
| `voidReason`, `voidedAt`, `voidedBy` | `voidedBy` `{ id, name }`; all `null` unless `ANULADA` |

The list's items carry this shape. The detail (UC-PAY-002) adds `payments` (6c-2: below) and `lines` `[{ lineNo, kind, orderLineNo, product: { id, code, name, unit, active } | null, description, account: { id, code, name } | null, quantity, unitPrice, amount, base, vat }]` in `lineNo` order; an `INVENTARIO` line's `account` is the one its entry line debits (the `INVENTORY` role's at the time of posting). `payments` (6c-2) is `[{ id, number, status, paymentDate, method, reference, amount }]`, the payments applied to the invoice in any status, newest payment date first (then number), `amount` the part applied to this invoice; `null` when the session does not hold `payment.read` (the invoice's readers of purchasing do not), the pattern of `payablesBalance` in UC-SUP.

**The choices of the record page** come from the readers' own endpoints, as for purchase orders: suppliers from `GET /api/v1/suppliers?status=ACTIVO` (UC-SUP-001, `supplier.read`), products from UC-INV-001 (`product.read`), branches from the stock answer (UC-INV-006, `stock.read`), cost centres, business lines and projects from UC-DIM-001 (`dimension.read`), accounts from UC-COA-002 (`account.read`), the system accounts for the preview from UC-COA-006 (`account.read`), and the supplier's open orders from UC-PUR-010. `CONTADOR` holds each of them. No new grant.

### UC-PAY-001: List supplier invoices

**Goal:** The user finds a supplier invoice, or the open invoices of a supplier.

**Description:** Returns the company's supplier invoices, newest invoice date first, with filters by supplier, status, dates, the order they bill, a number search and "con saldo". The screen "Facturas de proveedor" shows the table; a row of "Cuentas por pagar" opens it filtered by the supplier and `open=true`; an order's page lists its invoices (UC-PUR-002). **6c-2 (built):** each item's `balance` subtracts its posted payments and `pendingPayments` says what pending payments hold (BR-PAY-013); the payment's page (UC-PAY-008) lists a supplier's invoices with `supplierId` and `open=true`; tested under UC-PAY-009 (TC-PAY-009-02) and UC-PAY-010 (TC-PAY-010-02).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Compras, Facturas de proveedor; filters or searches; or a supplier's row of "Cuentas por pagar" |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** none; a read.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-021, BR-PAY-023):** `status` filters and answers five values: `CONTABILIZADA`, `ANULADA`, `PENDIENTE_AUTORIZACION` (it waits for the authorisation of its differences), `DIFERENCIA_RECHAZADA` (its differences were rejected; it waits for its order's revision) and `DESCARTADA` (discarded, terminal). A waiting or discarded invoice has no entry (`entry` `null`), `balance` 0 and is never `open`. Web (stage 5): the chips "Por autorizar" and "Diferencia rechazada". Tested by TC-PAY-003-40.

**Revision 14b stage 2 (BR-PAY-041):** each item also answers `support` (`{ contentType, size, download, reviewedBy, reviewedAt }`, null on a DTE), and the filter `supportPending` (`true`: the live `NOFEL` invoices whose support waits for its review, the chip "Soporte por revisar"; `false`: the others; through `supplier_invoice_support_pending_idx`).

**Revision 16b (slice 16b stage 2, 2026-12-11; the approved list `16-v231.md`, gap G-28; BR-PUR-016, BR-PUR-022, BR-PAY-009 and BR-PAY-010 as revised, BR-INT-003, BR-INT-014; provisional on the import cost account, a-52 a):** an invoice of a supplier from abroad (`EXTERIOR`) is accepted, as an import document in US dollars: the body takes `"currency": "USD"`, every line has `kind` `IMPORTACION` with its `rubro` (`MERCADERIA`, naming its `productId`, or `FLETE_INTERNACIONAL`, `SEGURO`, `DAI`, `AGENTE_ADUANERO`, `TRANSPORTE_LOCAL`, `IMPUESTOS_NO_RECUPERABLES`, `OTROS_COSTOS`, naming none and no account), `quantity` in thousandths and `unitPrice` in dollar cents (E2: `rubro` required for `IMPORTACION` and refused on any other kind, `productId` required for `MERCADERIA` and refused for a cost, a local supplier's `currency` `USD` is `NOT_ALLOWED_VALUE`, an `IMPORTACION` line in a `GTQ` document is `NOT_ALLOWED_VALUE` on `lines` (a local supplier's import costs come with slice 16c), and a supplier from abroad's `dteType` other than `NOFEL`, which cites its support as BR-PAY-041 says). E21 is lifted for such a document only: any other document of a supplier from abroad, and one in `GTQ`, is still `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE`; E5 is lifted for it (a-41 a: no withholding on foreign goods). Step 5 reads the stored rate of the invoice date, or of the last of the 7 days before it, `FOR SHARE` (`ledger.api.ExchangeRates.share`), and refuses the document without one: **E27** `PAY_RATE_MISSING` (422, `params.date`). Each line's quetzal amount is its dollar amount (quantity x unit price / 1000, to the cent) times the rate, rounded half up once per line (the generated `amount`, a-49 a), with no IVA; the line keeps `currency`, `rate` and `amountForeign`, and the invoice its `currency`, `rate` and `rateDate`; the total is the sum in quetzales, the balance is owed and paid in quetzales. Step 9's entry debits each import line's base to the account the role `ADVANCES` names (a-52 a; E11 when it names none) and credits the supplier from abroad's payables (`SUPPLIERS_FOREIGN`); no stock moves (the goods enter at the import's close, slice 16d). The supplier's NIT column holds its tax id abroad. An import line applies no advance (`PAY_ADVANCE_NOT_ALLOWED`, `reason` `IMPORT`; the liquidation is slice 16c's) and a purchase order has no import line. The void is as any invoice's; the rate it cited cannot be voided while it is posted (UC-INT-018 E5). The file, its DUCA and the rate fixed by the DUCA's date are slice 16c's. Tests TC-PAY-003-80..83.

**Revision 16c (slice 16c, 2026-12-11; BR-PUR-015, BR-PUR-017, BR-PUR-022 as revised; the approved list `16-v231.md`):** the body of an import document takes an optional `importFileId`: the supplier's own `ABIERTO` import file in US dollars (a foreign supplier's document is otherwise a free-standing one, as in 16b). Under the supplier's lock and the rate's `FOR SHARE`, Step 4 locks the file `FOR SHARE`: another supplier's file or a file for a `GTQ` document is `REFERENCE_NOT_ALLOWED` on `importFileId`, an unknown one `REFERENCE_NOT_FOUND`, a file not `ABIERTO` `PUR_IMPORT_STATUS_INVALID` (409). A `MERCADERIA` line of a file's document needs the file's DUCA recorded first, which fixes its rate (a-64 a): `PUR_IMPORT_RATE_MISSING` (422, `params.file`); its product must be one of the file's lines (`REFERENCE_NOT_ALLOWED` on `lines[n].productId`). A cost rubro of the file's document is recorded at any time. The invoice still converts at its own date's stored rate (a-49 a); the file's rate is the allocation's base at the close (slice 16d). The invoice's answer carries `importFileId`, and the database proves it again at commit (`supplier_invoice_import_agrees`). The invoice's void is as any invoice's; the advance of the file is not applied by it yet (16d). Tests TC-PAY-003-90, TC-PAY-003-91.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-013):** each row carries `payable` (the total less what an advance pays) and its `advance` `{ id, number, applied, isr }` or null; `balance` and the open filter count the payable part, so an invoice an advance pays whole is never open (TC-PAY-003-59).

**Rules:** BR-PAY-013, BR-PAY-021, BR-PAY-041, BR-APR-005

**Prototype:** `invoicesView` L7731-7737, table "Documentos contabilizados" L7736. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Facturas de proveedor" |
| 2 | Web | Sends `GET /api/v1/supplier-invoices` |
| 3 | System | Validates the parameters; reads the tenant's invoices with the filters under RLS, ordered, one page plus one row, with the suppliers' names, the orders' numbers and the entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Número, Fecha, Proveedor, Factura (serie-número), OC (or "Directa"), Total, Saldo, Vence, Estado, Partida); a row opens the invoice's page; "Registrar factura" for a user with `supplier_invoice.post`. 6c-2: "Saldo" is the balance less the posted payments, and a `CONTABILIZADA` invoice with balance 0 shows the tag "Pagada" beside its status |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the two, a `supplierId` or `purchaseOrderId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `open` that is not `true` or `false`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `supplierId`, `status` (repeated), `from` and `to` (the invoice date, inclusive), `purchaseOrderId`, `q`, `open`; they are kept in the URL |
| 2 | System | Keeps the invoices matching all of them; `q` matches the CMP number or the DTE number anywhere, ignoring case; `open=true` keeps those with a balance above 0 (in 6c-1 the `CONTABILIZADA` ones; from 6c-2 the `CONTABILIZADA` ones not paid in full), `open=false` the others; an id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/supplier-invoices`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `supplierId`, `status` (repeatable), `from` and `to` (invoice date, no default: all dates), `purchaseOrderId`, `q` (at most 50 characters), `open` (`true` or `false`). Sortable fields: `invoiceDate`, `number`, `total`, `dueDate`; default `-invoiceDate` (invoice date descending, then number descending, then `id`). `invoiceDate` is served by `supplier_invoice_date_idx`, `number` by `supplier_invoice_number_key`, `total` by `supplier_invoice_total_idx`, `dueDate` by `supplier_invoice_due_idx`; the supplier filter by `supplier_invoice_supplier_idx`, the order filter by `supplier_invoice_order_idx`, `open=true` by `supplier_invoice_open_idx`. `q` scans the tenant's rows (a few thousand a year; plans in the migration `pay_supplier_invoice`). 6c-2: `balance` and `pendingPayments` are summed for the page's rows in one grouped read of `supplier_payment_line_invoice_idx` joined to the payments by their primary key; `open=true` keeps the candidates of `supplier_invoice_open_idx` (the `CONTABILIZADA` invoices, of the supplier when `supplierId` is given) whose posted amounts, read through the same index, are below their total (plans with the migration `pay_supplier_payment`).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free, so no total is kept (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d6a1-2b00-7a10-8c01-000000000f01", "number": "CMP-2026-000001", "status": "CONTABILIZADA",
               "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "dteSeries": "A1B2C3D4", "dteNumber": "1234567890", "dteAuthorization": "a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b",
               "invoiceDate": "2026-11-23", "dueDate": "2026-12-23", "stockDate": "2026-11-23",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true }, "costCenter": null, "businessLine": null, "project": null,
               "purchaseOrder": null, "vatCredit": true, "vatRate": 1200, "currency": "GTQ",
               "total": 649600, "base": 580000, "vat": 69600, "balance": 649600, "lineCount": 2, "notes": null,
               "entry": { "id": "…", "number": "CO-2026-000001", "status": "POSTED" }, "reversal": null,
               "recordedBy": { "id": "…", "name": "Contador Demo" },
               "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-001-01 | List on screen | In the first demo company, an invoice the spec records as the accountant (`contador@example.test`) with a DTE number unique to the run | Open "Facturas de proveedor"; search its DTE number | The row with its number, supplier, total, "Contabilizada" and the entry's number | A row opens the invoice's page; the auditor sees the list and no "Registrar factura" | e2e |
| TC-PAY-001-02 | Body and default order | Three invoices: two dated today (numbers 000002 and 000003), one yesterday | `GET /supplier-invoices` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `entry` with its number and state; `balance` equals `total`; `page.hasNext` false and no `total` | api |
| TC-PAY-001-03 | Sort and invalid sort | Invoices with different totals and due dates, two with the same total | `sort=total`; `sort=-number`; `sort=dueDate`; `sort=supplier` | Totals ascending with the id as tie break; numbers descending; due dates ascending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-PAY-001-04 | Filters | Invoices of two suppliers, one voided, one billing an order, on three dates | `supplierId`; `status=ANULADA`; `from`/`to`; `purchaseOrderId`; `q` with part of a DTE number in lower case; `q=000002`; `open=true`; `open=false`; `size=1` | The matching rows each time | The voided one only with `open=false` or `status=ANULADA`; `hasNext` true with `size=1` and more rows | api |
| TC-PAY-001-05 | Invalid parameters | none | `status=PAGADA`; `supplierId=abc`; `from=2026-13-01`; `from` after `to`; `open=maybe`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-PAY-001-06 | Tenant isolation and no permission | Invoices in tenants A and B; a user without `supplier_invoice.read` | `GET` as a user of B; with A's supplier as `supplierId`; as the user without the permission | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `supplier_invoice.read` | A's numbers do not show | api |
| TC-PAY-001-07 | "Soporte por revisar" (revision 14b stage 2) | Two `NOFEL` invoices, one reviewed; a voided `NOFEL` one; a `FACT` | `supportPending=true`; `false`; `supportPending=yes` | The unreviewed live one; the others; `400` | Each item's `support` null on the `FACT` | api |

### UC-PAY-002: See a supplier invoice

**Goal:** The user reads an invoice, its lines with the IVA split, its entry and the order it bills.

**Description:** Returns the invoice with its lines, its totals, its balance and due date, the entry it posted (number and state) and, once voided, the reversal's number, the reason and who voided it. The page shows the header, the lines (Tipo, Artículo or Descripción, Cuenta, Cantidad, Precio unitario, Importe, Base, IVA), the totals (Base, IVA, Total), "Saldo", "Vence", links to the entry (for a user with `journal.read`, UC-JRN-003) and to the order (with `purchase_order.read`, UC-PUR-002), and "Anular factura" for a user with `supplier_invoice.void` while it is `CONTABILIZADA` (UC-PAY-004). **6c-2 (built):** the balance subtracts the posted payments, and for a user with `payment.read` the page has a section "Pagos" (Fecha, Número, Método, Referencia, Monto aplicado, Estado, each row a link to the payment, UC-PAY-007; "Sin pagos." when none); "Anular factura" is offered only while the balance equals the total and no payment is pending (UC-PAY-004 E4, E12). Tested under UC-PAY-009 (TC-PAY-009-02).

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** each line also answers `presentation`, `factor`, `quantity` in presentations and `baseQuantity`; `unitPrice` is per presentation.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens an invoice from the list, from an order's page or from its entry (UC-JRN-003) |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** none; a read.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-009, BR-PAY-021..023):** the invoice also answers `postedAt` and `postedBy` (`null` while it waits; for an invoice recorded before 12c, its recording), `discardReason`, `discardedAt` and `discardedBy` (once discarded), `stockDate` and `entry` `null` until it posts, each line's `authorizedExcess` (thousandths of the base unit its authorisation let it bill above its order line's pending, BR-PUR-004), `rounds` (its authorisation's rounds, newest first, each with its steps: kind, actor, time and a rejection's reason) and, while it is `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, `differences`: its differences with its order **as they stand now**, compared again under no lock (`kind` `PRICE` with the order line's and the invoice line's price and units per presentation, `QUANTITY` with the order line's pending and what the line bills, both in thousandths of the base unit, or `OPEN_ORDER_NOT_BILLED` for a bulk-recorded DTE, UC-INT-005 A3); an empty list means the differences its round was opened on are gone, and its authorisation answers `PAY_DIFFERENCES_CHANGED` (UC-PAY-012 E6). Since the user decisions of 2026-12-07 it also answers, while it waits, `differencesChanged` (`PENDIENTE_AUTORIZACION` only: true when the differences as they stand are not those its round was opened on, so it is compared again, UC-PAY-014 A2; `null` otherwise) and `orderPendingRevision` (the number of its order's pending revision, during which nothing is authorised or compared, UC-PAY-012 E9, UC-PAY-014 E4; `null` when none). Web (stage 5): the section "Diferencias con la orden" and the actions "Autorizar", "Rechazar diferencia", "Comparar con la orden" and "Descartar". Tested by TC-PAY-003-40, TC-PAY-012-01, TC-PAY-012-07, TC-PAY-013-01, TC-PAY-014-05, TC-PAY-015-01.

**Revision 14b stage 2 (BR-PAY-041):** the invoice answers `support` as UC-PAY-001; the page shows "Documento no FEL", the support with "Ver soporte" (a PDF downloads, an image opens, ADR-0019) and "Soporte revisado por {name} el {date}", or "Marcar soporte revisado" (UC-PAY-037) to a holder of `supplier_invoice.post` who did not record it.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-046):** the answer adds `payable`, `advance` `{ id, number, applied, isr }` or null and `independentOfAdvance` (true when the supplier had open advances and the invoice applied none, else null); `balance` is the payable part less what is paid; the ISR withheld at the application is in `isr.withheld`, and `isr.suggested` is 0 then (TC-PAY-003-61).

**Rules:** BR-PAY-008, BR-PAY-013, BR-PAY-021, BR-PUR-009, BR-PAY-041, BR-APR-005

**Prototype:** the row of "Documentos contabilizados" L7736 with its "Partida" button (the prototype has no invoice page). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens an invoice |
| 2 | Web | Sends `GET /api/v1/supplier-invoices/{id}` |
| 3 | System | Reads the invoice under RLS with its lines, their products and accounts, the supplier, the branch, the cost centre, the business line, the project, the order, the entry's and the reversal's numbers (`Postings.states`) and the names of who recorded and voided it; 6c-2: its payments' lines through `supplier_payment_line_invoice_idx` (the balance, `pendingPayments`, and `payments` with `payment.read`) |
| 4 | System | Answers `200` with the invoice's shape plus `lines`, and `ETag` |
| 5 | Web | Shows the page; "Anular factura" follows the status and the user's permissions (the API decides), disabled with the reason for its recorder (BR-APR-007, UC-PAY-004 E13) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A voided invoice** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows "Anulada" with the reason, who voided it and when, and the reversal's number as a link; no action is offered |

#### API Endpoint

`GET /api/v1/supplier-invoices/{id}`: synchronous. Answers the invoice's shape plus `lines`. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`, the lines only

```json
{ "lines": [ { "lineNo": 1, "kind": "INVENTARIO", "orderLineNo": null,
               "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "active": true },
               "description": null, "account": { "id": "…", "code": "113010201", "name": "…" },
               "quantity": 12000, "unitPrice": 44800, "amount": 537600, "base": 480000, "vat": 57600 },
             { "lineNo": 2, "kind": "GASTO", "orderLineNo": null, "product": null, "description": "Servicio de fumigación de bodega",
               "account": { "id": "…", "code": "…", "name": "…" },
               "quantity": 1000, "unitPrice": 112000, "amount": 112000, "base": 100000, "vat": 12000 } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-002-01 | Invoice page on screen | An invoice the spec records as the accountant, billing part of an order | Open it from the list | The header, the lines with base and IVA, the totals, "Saldo", "Vence", the entry's number and the order's number as links | The accountant sees no "Anular factura"; the finance manager (`finanzas@example.test`) does | e2e |
| TC-PAY-002-02 | Body with lines and entry | A recorded invoice of two lines, one `INVENTARIO` | `GET /supplier-invoices/{id}` | `200`, `ETag` | Lines in order with `amount`, `base`, `vat`; the `INVENTARIO` line's `account` is the `INVENTORY` role's; `entry` `POSTED`; `reversal` null; `recordedBy` the caller's name | api |
| TC-PAY-002-03 | A voided invoice | A voided invoice | `GET` it | `200` | `status` `ANULADA`, `balance` 0, `entry.status` `VOIDED`, `reversal` with its `RV` number, `voidReason`, `voidedBy` | api |
| TC-PAY-002-04 | Not found, tenant isolation, no permission | An invoice of tenant A; a user without `supplier_invoice.read` | `GET` it as a user of B; a random id; `abc`; as the user without the permission | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `supplier_invoice.read` | | api |
| TC-PAY-002-05 | The support on the page (revision 14b stage 2) | A `NOFEL` invoice with a PDF support | Read it; open it on screen | `support.download` a link that saves the file | The page shows the type "Documento no FEL", "Ver soporte" and, to another person, "Marcar soporte revisado" | api, e2e |

### UC-PAY-003: Record a supplier invoice

**Goal:** The accountant records the invoice a supplier issued, and it is in the books, in the stock and in the payables at once.

**Description:** Records a supplier invoice of an `ACTIVO` supplier (BR-PAY-001), directly or billing an `APROBADA` or `FACTURADA_PARCIAL` order of that supplier (BR-PUR-005), with 1 to 50 lines, and in the same transaction: takes the next `CMP` number of the invoice date's year (BR-NUM-002); splits each line's amount into base and IVA when the invoice claims IVA credit (BR-PAY-008); posts its entry `CO` through `ledger.api.Postings` (BR-PAY-012); brings each `INVENTARIO` line's stock in at its base, dated the recording's business date (BR-INV-011); marks the order `FACTURADA_PARCIAL` or `FACTURADA` (BR-PUR-004); and raises the supplier's balance by its total. It is refused for a supplier whose ISR must be withheld (BR-PAY-010), for a duplicate DTE (BR-PAY-002) and above the supplier's credit limit (BR-PAY-003). The invoice needs no approval: it posts at once, as in the prototype. **Slice 11a-1** (designed and built 2026-11-28): the body gains the required `dteType`, an `FPEQ` claims no IVA credit (E6), and the invoice copies the supplier's NIT and name at recording ("What slice 11a-1 adds").

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** a line's `quantity` is in its presentation and `unitPrice` per presentation; an INVENTARIO line copies its product's purchase presentation unless the body says `"inBaseUnit": true`, and stores the base quantity, which the order's pending (step 7, E8), the order's status and the stock entry count. E2 also refuses a base quantity above 1 000 000 000 thousandths. The amount, base and VAT are unchanged in form (presentations × price). Web (`bba-invoice-form`): as the order's form, the presentation under the quantity and the switch "En unidades"; an order's line fills in its card's presentation when its pending is a whole number of them, else in units (`inBaseUnit`), at the order's price per that presentation rounded half up to the cent (`fromPending`). Tested by TC-PAY-003-39.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-009, BR-PAY-021, BR-INV-011 as revised by the user 2026-12-07, BR-PER-005 as widened by D4):** billing an order, step 7 no longer refuses a quantity above the pending (E8 is gone): it compares each line with its order line under the order's lock (BR-PUR-009): the price per base unit (`unitPrice × orderFactor` against `orderPrice × factor`, exact) and the base quantity against the pending (quantity + the authorised excess of posted lines − what posted invoices bill − what other waiting invoices hold). With no difference the invoice posts as before. With any, A5: the whole invoice waits. The answer is still `201`, with `status` `PENDIENTE_AUTORIZACION` and its `differences`. Received DTEs recorded in bulk wait the same way (UC-INT-005 A3, `OPEN_ORDER_NOT_BILLED`). The `created_by` of an invoice stays its recorder; the new `posted_at` and `posted_by` say when and by whom it posted (at recording, or at its authorisation, UC-PAY-012). Tested by TC-PAY-003-08 and TC-PAY-003-21 (rewritten: the over-billing waits) and TC-PAY-003-40..43.

**Revision 19a stage 2 (the 19 list approved by the user 2026-12-07, with decision 2 answered no; BR-PAY-009 as narrowed by BR-AST-007, BR-AST-005):** an `ACTIVO_FIJO` line is in whole units, 1 to 100 (`quantity` a multiple of 1000 up to 100 000: E2), and its account is also an active fixed-asset class's asset account, asked of `assets` at step 5 in one statement (`purchasing.api.FixedAssetIntake.assetAccountsAmong`; else `REFERENCE_NOT_ALLOWED` on `lines[n].accountId`, E3) besides BR-PAY-009's checks, which keep serving it as a `GASTO` line's (the class accounts are not controlled: decision 2 no); each of its units costs at least a cent (a base below its units: `OUT_OF_RANGE` on `lines[n]` with `min` the units, E2). Step 10, after the invoice and its lines are inserted, creates the line's `PENDIENTE` assets in the same transaction (`FixedAssetIntake.created`, BR-AST-005: one per unit, the base divided by the units, the last taking the remaining cents, dated the invoice date, on the line's account and its class; UC-AST-004); an invoice that waits for the authorisation of its differences creates none until it posts (UC-PAY-012, UC-PAY-014). The application always wires `assets`; without an implementation an asset line is refused with `500` (fail closed), which only a module's own tests could meet (purchasing's wire a stub).

**Revision 12b (designed 2026-12-02, review 4j; BR-PAY-012, BR-INV-015 and BR-DIM-002 as revised):** an `INVENTARIO` line debits its product's inventory account: the account fixed on the product, else its effective one (its own, else its nearest node's, else the `INVENTORY` role's, BR-INV-015), which step 8 fixes on the product before the entry posts, under the product's lock (`inventory.api.ItemAccounts.fixInventory`), so the ledger and the product always name the same account. Its entry line carries the product's effective business line (its own, else its nearest node's) when it has an active one (BR-DIM-002), else the invoice's; its branch, cost centre and project are the invoice's. The `ACTIVO_FIJO` and `GASTO` lines, the IVA and the payables keep their accounts and the invoice's dimensions. The products of the inventory lines are locked at step 8 instead of step 11, and their kind is checked there (E18). At commit the database proves that each `INVENTARIO` line's entry line (the line of the same number) debits its product's fixed account (`supplier_invoice_entry_agrees`, through inventory's `product_inventory_account`). E11 names `INVENTORY` only for a product with no fixed account whose nodes name none. A void (UC-PAY-004) mirrors the entry, so it is unchanged.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar factura" on the list, or on an `APROBADA` or `FACTURADA_PARCIAL` order's page (the record page prefilled with the order); fills the page; "Contabilizar"; confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.post`; for the pickers, `supplier.read`, `product.read`, `stock.read`, `account.read` and `dimension.read` (above). An open accounting period for the invoice date. The system roles `SUPPLIERS`, and as the lines need them `INVENTORY` and `VAT_CREDIT`, name an account; a supplier's own payables or IVA credit account stands beside its role's account, so it needs the role named too (BR-SUP-010).

**Postconditions (Success):** An invoice `CONTABILIZADA` with its number, lines, totals, due date and stock date; its entry `POSTED` with origin `PURCHASING`, type `CO`, the document `SUPPLIER_INVOICE` and purpose `MAIN`, the next number of `CO` for the invoice date's year and `reference` the CMP number; a `COMPRA` stock movement per `INVENTARIO` line; the order's status `FACTURADA_PARCIAL` or `FACTURADA` (its `version` one higher); the supplier's `supplier_balance` raised by the total; an `audit_event` `supplier_invoice.record` (INFO) with the number, the supplier's code, the DTE series and number, the invoice date, the total, base and IVA, the number of lines, the codes of the branch, the cost centre, the business line and the project (or `null`), the order's number and its new status (or `null`) and the entry's number (the lines summarised, not copied), and the ledger's `journal_entry.post`.

**Revision 12a-2 (designed 2026-12-03, review 4k; built 2026-12-03, stage 2):** an `INVENTARIO` line's product must be available for purchase (BR-INV-017), whether or not the line bills an order approved before the flag was turned off: checked at step 5 and again at step 8 under the products' lock (`ItemAccounts.fixInventory`), E19. UC-INT-004 records through this flow and gets the same answer.

**Revision 17-rest stage 5 (the user's decision 4 of 2026-12-10, against the recommendation to wait for a-66; BR-TAX-030 provisional, BR-TAX-024):** the body takes an optional `idp` (cents, 0 to 1 000 000 000 000, default 0; a negative, a decimal or a text is E2): the IDP the DTE states for a fuel purchase, outside the lines and the IVA base. The invoice's `total` is its lines' amounts plus the IDP (`base + vat + idp`); `base` and `vat` stay the lines' (step 6), and so do the ISR base of a withholding (BR-PAY-025) and the order's billing. At step 8, when the IDP is above 0, the role `FUEL_IDP` must name an account (E11 with `params.role` `FUEL_IDP`); at step 9 the entry debits the IDP to it after the lines' debits and before the IVA's, with the invoice's branch and dimensions and no description, and credits the payables with the whole total. A waiting invoice (A5) keeps its IDP and posts it when authorised. The database checks it: `supplier_invoice_totals_ck` (total = base + IVA + IDP), `supplier_invoice_lines_agree` (the lines' amounts are the total less the IDP) and, at the posting only, `supplier_invoice_posting_agrees` (the entry debits exactly the IDP, and nothing else, to the role's account), so a later change of the role never blocks a void (UC-PAY-004 unchanged). The answer carries `idp`; the audit event adds it when above 0. The account is provisional: a-66 is unanswered, and the demo seed adds and names 612010161 "IDP sobre combustibles (provisional)" under `6120101` (`db/seeds/070_demo_system_accounts.sql`; the user, 2026-12-10). The web's form has "IDP (combustibles)", fixed from a received DTE (UC-INT-004), and shows the lines' total, the IDP and the invoice's total.

**Revision 16e-a (slice 16e-a, 2026-12-12; BR-PUR-024, the approved list `16-v231.md` a-65 b, provisional to the accountant):** a document of a `CERRADO` file is recorded when it is a cost only (no `MERCADERIA` line; merchandise on a closed file is still `409 PUR_IMPORT_STATUS_INVALID`), of the file's own supplier, in US dollars, at the file's branch (`branchId` of another branch is `400 VALIDATION_FAILED` `REFERENCE_NOT_ALLOWED` on `branchId`). The invoice is stored with `late_cost` true and posts its own entry (type CO): the cost is allocated over the file's lines by their GTQ base (BR-PUR-020) and each share split half up by the stock on hand at the file's branch against the quantity the close brought; the products' locks are taken in id order before the posting. Each product's stock part is a debit to its inventory account with a value-only `COSTO_POSTERIOR` movement (the stock value rises, the quantity not), the sold parts one debit to the role `COST_OF_SALES` (`422 PAY_SYSTEM_ACCOUNT_MISSING` when a role is missing), and the credit the payables, as every foreign invoice. The split is stored per file line in `import_late_cost`. A cost whose entry would pass 500 lines is `400 VALIDATION_FAILED` `OUT_OF_RANGE` on `importFileId`. The close is not changed (its version, entry and figures stand), and the file's rubro totals and the control count only the close's documents. A cost in quetzales or of a local supplier is not built.

**Revision 14b stage 2 (the 14-rest list, gap G-14, N-13 a; BR-PAY-041, BR-PAY-009 and BR-PAY-008 as widened, provisional):** `dteType` also takes `NOFEL`, a non-FEL document typed by hand (V231 `chooseManual159`: a local FEL is never typed on that path, it is picked from SAT's received DTEs). A `NOFEL` invoice has no `dteAuthorization` (E2, `NOT_ALLOWED_VALUE`), claims no IVA credit (E6 with `params.dteType`, as an FPEQ) and cites its support: `supportFileId`, a file confirmed by UC-PAY-036 for that supplier by the person recording, which no other invoice cites (E22, E23); any other type with `supportFileId` is E2's `NOT_ALLOWED_VALUE`. The support is checked at step 4 under the supplier's lock and stored on the invoice (`support_file_id`), proved again by the deferred check `supplier_invoice_support_check` at commit; from then on it is frozen with the invoice and its review waits for another person (UC-PAY-037). A supplier taxed by withholding at payment (BR-PAY-025) has its ISR base the whole total on a `NOFEL` (no IVA to take out; provisional, to the accountant). A `NOFEL` invoice is no row of the purchases book (UC-REP-001 revision 14b). **A6** ("Registrar factura y pagar", the list's A4) records through this endpoint, then pays through UC-PAY-008.

**Revision 16f-b (slice 16f-b, 2026-12-12; BR-PUR-025, BR-PUR-016, BR-PUR-018; the approved list `16-v231.md`, follow-up of G-29 and G-30):** a local supplier's document in `GTQ` may carry `IMPORTACION` lines (E2's refusal of an `IMPORTACION` line in a `GTQ` document is lifted only when the body names an `importFileId` and every line is an import cost: a rubro other than `MERCADERIA`, a merchandise line in quetzales stays `NOT_ALLOWED_VALUE` on `lines`). Step 4's file check reads the other way for it: the file is another supplier's and open (`REFERENCE_NOT_ALLOWED` on `importFileId` for the file's own supplier, `409 PUR_IMPORT_STATUS_INVALID` for a file not `ABIERTO`: a quetzal cost after the close is not built). The document is an ordinary quetzal invoice otherwise (IVA credit, the supplier's payables, FEL or any type): each import line's base is debited to the role `ADVANCES`'s account, the IVA credited apart. It applies no advance (`PAY_ADVANCE_NOT_ALLOWED` `IMPORT`). The file's rubro totals and the control count the lines' base, the close spreads it with the dollar costs, and the cost account nets to zero. The database: `supplier_invoice_import_file_ck` and `supplier_invoice_import_agrees` (restated), and `import_file_close_agrees` reading the costs from the lines' base, migration `pur_import_local_cost`. Tested by TC-PAY-003-104..106. The FEL link of a local supplier's document (control check 3) waits for the DTE link of slice 16d's second part.

**Revision 16f-a (slice 16f-a, 2026-12-12; BR-PAY-032 and BR-PUR-021 as revised; the approved list `16-v231.md`, N-11 a, R-4 b):** a US dollar document of an import file (`importFileId`) may name an import advance (`advanceId`, kind `IMPORTACION`) attached, live, to that `ABIERTO` file: the file is taken `FOR SHARE` before the advance (the order the close, the attach and the detach follow), and E25 refuses with `PAY_ADVANCE_NOT_ALLOWED` `reason` `IMPORT` an advance not attached to the file, detached, of another kind, a document of a closed file (a cost after the close, BR-PUR-024) or one in quetzales, and with `KIND` an import advance named by an invoice that belongs to no file. The application is as 14c-1's (`min(total, balance)`, the payable part left, the entry's first credit the payables) and the entry credits the advance's account ("Aplicación anticipo ANT-…") with the import lines' base debited to that same account, so the cost account nets its own application; a foreign invoice has no ISR, so no withholding. The invoice's void gives the application back, even when the leftover was detached since. The file's page shows what each advance applied (`advances[].applied`) and each document's (`documents[].advanceApplied`), and the control counts it (`control.advancesApplied`; the fingerprint holds it; the check "anticipos abiertos" reads the advance's balance, which the application lowers). The database: `supplier_invoice_foreign_ck` (restated), `advance_agrees` (an import advance is named only by invoices of a file it was attached to, any other advance only by invoices of no file), `supplier_invoice_entry_agrees` and `supplier_invoice_posting_agrees` (restated; the one credit to the role's account is the application and the advance is attached live at the posting), migration `pay_import_advance_application`. Tested by TC-PAY-003-100..103 and TC-PAY-004-92.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-046, BR-PAY-045; provisional under a-45 a and a-61 a):** the body takes an optional `advanceId` (an advance of the supplier) and an optional `independentOfAdvance` (boolean); both together are E2's `NOT_ALLOWED_VALUE` on `independentOfAdvance`, a text for either E2's `INVALID_FORMAT`, an unknown advance or another company's E3's `REFERENCE_NOT_FOUND` on `advanceId`. At step 4, under the supplier's lock: with no `advanceId`, when the supplier has open advances (`PROVEEDOR`, `PAGADO`, a balance above 0) the invoice must say `"independentOfAdvance": true` (E24), stored true and audited; with none open it is stored null whatever the body says. With an `advanceId`, the advance is locked `FOR NO KEY UPDATE` after the supplier and before the counters and checked (E25): the supplier's, a `PROVEEDOR` advance (an import's waits for its file, slice 16; an employee's for 14c-2), `PAGADO`, of the invoice's branch, of the invoice's order when it has one (c-27 a), dated on or before the invoice, with a balance above 0. At step 8 the advance's account (fixed at its payment) must still be an active posting account with no required dimension that no line of the invoice debits (E25 `ACCOUNT`). The invoice applies `min(total, balance)` (R-4 b): the payables are credited `total − applied` (no payables line when 0; it stays the entry's first credit, which a payment copies, BR-JRN-015), then the advance's account is credited the applied part ("Aplicación anticipo ANT-…") with the invoice's branch and no other dimension. When the supplier's ISR is withheld (BR-PAY-025), the whole invoice's ISR (BR-TAX-009 on its ISR base at the invoice date, the suggestion taken even in `MANUAL` mode) is withheld at the application: the advance's account is debited it ("ISR por recuperar", it stays on the advance's balance) and `ISR_WITHHELD` credited it (no dimension), and one `isr_withholding` of source `SUPPLIER_INVOICE`, line 1, dated the invoice date and due on its month's deadline, is recorded `PENDIENTE_SAT` (UC-PAY-016 lists it), only for a supplier whose "perfil fiscal verificado" is set, as a payment's withholding (E26, BR-PAY-026); the invoice's later payment suggests ISR 0 and the database refuses ISR on it. The entry's total is the invoice's total plus that ISR. C-004 grows by the payable part only, and the credit limit (E10) counts it. A received DTE recorded in bulk (UC-INT-005) of a supplier with an open advance is refused with E24 (it can name no advance). A waiting invoice (A5) names its advance and applies nothing until it posts (UC-PAY-012, UC-PAY-014). The answer adds `payable` (the part the payments settle), `advance` `{ id, number, applied, isr }` or null, and `independentOfAdvance`; `balance` is the payable part less what is paid. The audit event adds `advance` (its number), `advanceApplied`, `advanceIsr` and `independentOfAdvance`. The database checks it: `supplier_invoice_advance_ck`, `advance_agrees` (the invoices naming an advance are of its supplier, branch and order, dated on or after it, and its balance never below 0), `supplier_invoice_advance_applies` at the posting (applied = min(total, the balance before)) and `supplier_invoice_entry_agrees` as restated (migration `pay_invoice_advance`). Tested by TC-PAY-003-59..63.

**Rules:** BR-PAY-001, BR-PAY-002, BR-PAY-003, BR-PAY-007, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-PAY-021, BR-PUR-009, BR-PER-005, BR-INV-017, BR-PUR-004, BR-PUR-005, BR-SUP-003, BR-SUP-006, BR-SUP-010, BR-DIM-002, BR-INV-003, BR-INV-009, BR-INV-010, BR-INV-011, BR-TAX-001, BR-TAX-016, BR-COA-007, BR-INV-015, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-NUM-002, BR-PUR-010, BR-SUP-022, BR-APR-005, BR-TAX-024, BR-TAX-030, BR-PAY-041, BR-PAY-032, BR-PAY-045, BR-PAY-046, BR-PAY-026

**Prototype:** `invoiceWorkspace20` L6049 through `bba20NewSupplierInvoice` L7742-7750 and the guard L6268; `postInvoice20` L6053-6069 through `bba20PostInvoice` L6070 and its wrapper L7759-7766; `bba20ConvertPO` L7755. Deliberate differences: rows of "Prototype parity".

**Lock order:** the order (when billing one) → the supplier `FOR NO KEY UPDATE` → (14c-1) the advance it names `FOR NO KEY UPDATE` → the branch, the cost centre, the business line and the project `FOR SHARE` → (12b) the products of the inventory lines `FOR NO KEY UPDATE` in id order, their inventory account fixed → the `CMP` counter → `Postings.post` → the stock movements in product id order ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar factura" (`/compras/facturas/nueva`): Proveedor (active suppliers) with its info line (NIT, credit days, limit, IVA regime), Serie, Número and Número de autorización of the DTE, Fecha de la factura (today), Sucursal, Centro de costo (the supplier's suggested one), Línea de negocio and Proyecto (optional, no default), "Crédito fiscal IVA" (on for a `GENERAL_12` supplier, disabled otherwise), "Facturar una OC" (the supplier's open orders, UC-PUR-010), Observaciones, and one line (Tipo, Artículo or Descripción, Cuenta for an asset or an expense with the supplier's debit account as default, Cantidad, Precio unitario (IVA incluido), Importe, Base, IVA); the totals (Base, IVA, Total) and the preview of the entry; clicks "Contabilizar"; the confirmation says the invoice posts at once; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the line rules of BR-PAY-009; the invoice date not after today in Guatemala and not before 2026-01-01) |
| 4 | System | In one transaction: when billing an order, locks it `FOR NO KEY UPDATE`; locks the supplier `FOR NO KEY UPDATE` (`Suppliers.lock`) and checks it is the company's, `ACTIVO` (BR-PAY-001), needs no ISR withholding (BR-PAY-010), and that IVA credit is asked only of a `GENERAL_12` supplier (BR-PAY-008); since slice T-SUP, that it is `LOCAL` (E21, BR-SUP-022) |
| 5 | System | Reads the branch, the cost centre, the business line and the project `FOR SHARE` (active values of the company); checks each `INVENTARIO` line's product is an active `PRODUCTO` (BR-INV-003, BR-INV-010) and each `ACTIVO_FIJO` or `GASTO` line's account passes BR-PAY-009 (`Accounts`, the system roles, `AccountHolds`); reads the IVA rate of the invoice date (`TaxRates.vatRateBp`, BR-TAX-001) and computes each line's amount, base and IVA and the totals (BR-PAY-008) |
| 6 | System | Sets the due date (the invoice date plus the supplier's credit days, BR-PAY-007) and the stock date (today's business date in Guatemala, BR-INV-011) |
| 7 | System | Billing an order: checks the order is the supplier's, `APROBADA` or `FACTURADA_PARCIAL`, that each line names one of its lines once with the same kind and product (BR-PUR-005), and (since 12c) compares each line with its order line under the order's lock: its price per base unit and its base quantity against the pending, summed from the posted invoice lines and their authorised excess and the other waiting invoices' lines (BR-PUR-004, BR-PUR-009); a difference makes the invoice wait (A5) |
| 8 | System | Checks no live invoice of the supplier has the DTE series and number (BR-PAY-002); when the supplier's credit limit is above 0, checks its stored balance plus the total is not above it (BR-PAY-003); resolves the accounts of the posting: for the inventory lines the `INVENTORY` role's (from slice 12b: each product's inventory account, locked and fixed through `inventory.api.ItemAccounts.fixInventory`, and its effective business line, BR-INV-015), the supplier's IVA credit account or else the `VAT_CREDIT` role's (when the IVA is above 0), the supplier's payables account or else the `SUPPLIERS` role's (`SystemAccounts.accountFor`, BR-PAY-012, BR-SUP-006; since slice T-SUP the role by the supplier's origin, `SUPPLIERS_FOREIGN` for an EXTERIOR one, which E21 keeps from posting until slice 16); tests the supplier's own accounts the posting uses, the IVA credit one first, against BR-SUP-010 (`partners.api.SupplierAccounts`) |
| 9 | System | Takes the next `CMP` number of the invoice date's year (`NumberSequences.next`); posts the entry through `Postings.post` (UC-JRN-001's checks: accounts posting and active, the dimensions each line requires and their state, the period of the invoice date open under a shared lock, the next `CO` number of the year; BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001): dated the invoice date, `reference` the CMP number, `concept` the DTE's series and number and the supplier's legal name (cut at 200 characters), lines 1 to n the invoice lines' debits of their base in line order (description: the line's, or the product's name), then the IVA debit, then the credit of the total; every line carries the invoice's branch, cost centre, business line and project (none is filled in by the server, BR-DIM-002) |
| 10 | System | Inserts the invoice `CONTABILIZADA` with its entry and its lines (the balance trigger raises `supplier_balance`); billing an order, sets its status from the new sums: `FACTURADA` when no line has a pending quantity left, else `FACTURADA_PARCIAL` (BR-PUR-004) |
| 11 | System | Brings the stock in through `StockEntries.purchaseIn`: for each `INVENTARIO` line in product id order, a `COMPRA` movement at the branch, dated the stock date, of the line's quantity and base, with the document `SUPPLIER_INVOICE`, the invoice's id and number (BR-INV-011) |
| 12 | System | Inserts the `audit_event` `supplier_invoice.record`; answers `201` with the invoice (and its `lines`), `Location` and `ETag` |
| 13 | Web | Shows "Se contabilizó la factura {número} con la partida {partida}." and opens the invoice's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.post` |
| 2 | Web | A user without it sees no "Registrar factura" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PAY-009, BR-TAX-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`supplierId`, `dteSeries`, `dteNumber`, `invoiceDate`, `branchId`, `vatCredit`, `lines`; `lines[n].kind`, `lines[n].quantity`, `lines[n].unitPrice`; `lines[n].productId` on an `INVENTARIO` line; `lines[n].description` and `lines[n].accountId` on an `ACTIVO_FIJO` or `GASTO` line; `lines[n].orderLineNo` on an order's invoice), `INVALID_FORMAT` (a date, a UUID, `dteAuthorization` not a UUID, `dteSeries` or `dteNumber` with a character outside letters, digits and dashes), `TOO_LONG` (`dteSeries` or `dteNumber` over 20, `notes` over 500, a description over 200), `OUT_OF_RANGE` (`invoiceDate` after today with `params.max`, or before 2026-01-01 with `params.min` (no IVA rate on record before it); `lines` empty or over 50; a `quantity` or `unitPrice` below 1 or above its limit; on `lines[n]` a line whose amount rounds to 0 or is above 1 000 000 000 000 cents), `NOT_ALLOWED_VALUE` (`kind` outside the three; `currency` other than `GTQ`; `productId` on a line that is not `INVENTARIO`; `accountId` on an `INVENTARIO` line), `UNKNOWN_FIELD` (`lines[n].orderLineNo` on a direct invoice; `number`, `status`, `total`, `base`, `vat`, `amount`, `dueDate`, `stockDate`, `lineNo` or an unknown field) |
| 2 | Web | Shows each error under its field and line |

**E3: A reference cannot be used** (at Steps 4, 5 and 7) `VALIDATION_FAILED` (BR-PAY-009, BR-INV-003, BR-INV-010, BR-INV-015, BR-PUR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a supplier, branch, cost centre, business line, project, product, account or purchase order of the company: `REFERENCE_NOT_FOUND` on its field; an inactive branch, cost centre, business line, project, product or account: `REFERENCE_INACTIVE`; a product of kind `SERVICIO` (BR-INV-003): `REFERENCE_NOT_ALLOWED` on `lines[n].productId`; an `ACTIVO_FIJO` or `GASTO` line's account that is a grouping account, named by a system role, in the group of the `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` role's account, or a bank account's ledger account (and, since slice 12a stage 3, built 2026-12-02, an account a catalogue node or a product names as inventory, sales or cost, or one in the group of an inventory account one names, the node or product active or not, BR-INV-015, through `ledger.api.ControlledAccounts`): `REFERENCE_NOT_ALLOWED` on `lines[n].accountId`. Billing an order: an order of another supplier: `REFERENCE_NOT_ALLOWED` on `purchaseOrderId`; an `orderLineNo` the order does not have: `REFERENCE_NOT_FOUND` on `lines[n].orderLineNo`; one named twice: `NOT_UNIQUE` on the second; a line whose kind or product differs from its order line's: `NOT_ALLOWED_VALUE` on `lines[n].kind` or `lines[n].productId` with `params.allowed` the order line's |
| 2 | Web | The pickers offer active values only; the account picker leaves out the system roles' and the bank accounts' accounts |

**E4: Supplier not active** (at Step 4) `PAY_SUPPLIER_NOT_ACTIVE` (BR-PAY-001, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is not `ACTIVO` (pending approval, rejected, inactive or blocked), read under its lock. Answers `422` with `params.supplier` (its code) and `params.status`; nothing is saved |
| 2 | Web | Says the supplier cannot be invoiced now |

**E5: The supplier's ISR must be withheld** (at Step 4) `PAY_WITHHOLDING_NOT_AVAILABLE` (BR-PAY-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier does not pay its ISR directly and its withholding mode is `AUTO` or `MANUAL`, or its ISR regime is `OPCIONAL_SIMPLIFICADO` or `NO_RESIDENTE`. Answers `422` with `params.mode` and `params.regime`; nothing is saved |
| 2 | Web | Says the system cannot yet record invoices of suppliers subject to ISR withholding |

**E6: IVA credit not allowed** (at Step 4) `PAY_VAT_CREDIT_NOT_ALLOWED` (BR-PAY-008, BR-TAX-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `vatCredit` is true and the supplier's IVA regime is not `GENERAL_12` (`PEQUENO`, `EXENTO`). Answers `422` with `params.vatRegime`; nothing is saved. Slice 11a-1 (built 2026-11-28): also when `dteType` is `FPEQ`, whatever the regime, with `params.dteType` `FPEQ` (TC-REP-001-08) |
| 2 | Web | The switch is off and disabled for such a supplier |

**E7: Order not open** (at Step 7) `PAY_ORDER_NOT_OPEN` (BR-PUR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `APROBADA` or `FACTURADA_PARCIAL` (a draft, pending, rejected, cancelled or already `FACTURADA`), read under its lock. Answers `409` with `params.status`; nothing is saved |
| 2 | Web | Reloads the supplier's open orders |

**E8: Quantity above the pending** (at Step 7) `PAY_QUANTITY_ABOVE_PENDING` (BR-PUR-004): **gone since slice 12c stage 3** (BR-PUR-009): a line above its pending makes the invoice wait (A5) instead. The code stays in the registry, never reused, and is no longer raised.

**E9: Duplicate invoice** (at Step 8) `PAY_DUPLICATE_INVOICE` (BR-PAY-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live invoice of the supplier has the DTE series and number, ignoring case. Answers `409` with `params.invoice` (its number); nothing is saved. The partial unique index refuses it too |
| 2 | Web | Says the invoice was already recorded, with a link to it |

**E10: Credit limit exceeded** (at Step 8) `PAY_CREDIT_LIMIT_EXCEEDED` (BR-PAY-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier's credit limit is above 0 and its balance plus the total is above it. Answers `422` with `params.limit`, `params.balance` and `params.total` (cents); nothing is saved |
| 2 | Web | Shows the limit and the balance, formatted |

**E11: A system account is missing** (at Step 8) `PAY_SYSTEM_ACCOUNT_MISSING` (BR-PAY-012, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A role the posting needs (`INVENTORY` for an inventory line, since slice 12b only for a product with no fixed inventory account whose nodes name none, `VAT_CREDIT` for IVA above 0 when the supplier names no IVA account, `SUPPLIERS` when it names no payables account, since slice 17-rest stage 5 `FUEL_IDP` for an IDP above 0, BR-TAX-030) names no account. Answers `422` with `params.role`; nothing is saved. A supplier that names its own account while the role names none is E16 |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E12: The posting is refused** (at Step 9) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PAY-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for the invoice date (`409`), the period closed (`409`, `year` and `month`), a role's or the supplier's account inactive (`422`, its code), a line whose account requires a cost centre, a business line or a project the invoice does not name (no default is filled in, BR-DIM-002) (`422`, `line`: 1 to n the invoice lines, then the IVA line, then the payables line). Nothing is saved and no number is taken Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the ledger's message for the code and keeps the page's values |

**E13: The stock refuses the date** (at Step 11) `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009, BR-INV-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product of an inventory line has a movement at the branch dated after today (a data fix or a clock change), so today's entry would break the sequence. `StockEntries` answers under the product's lock, never the trigger: `409` with `params.product` (code) and `params.lastDate`; nothing is saved |

**E14: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second invoice, entry, stock movement or number; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E15: Waited too long for a lock** (at Steps 4 to 11) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the order, the supplier, the `CMP` or `CO` counter or the period (a close) past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E16: The supplier's own account cannot be posted** (at Step 8) `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` (BR-SUP-010, BR-PAY-012), added with the security review of 6c-1 (M1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier's own IVA credit account (when the IVA is above 0) is not its role's account itself (one beside it is refused since 2026-11-24, BR-SUP-010 as narrowed by the user), or its payables account is not its role's account or beside it; either is named by another system role or held by a bank account, or its role names no account: a supplier saved before BR-SUP-010 may name one. Answers `422` with `params.field` (`vatCreditAccountId` or `payablesAccountId`) and `params.account` (its code); nothing is saved and no number is taken |
| 2 | Web | Says the supplier's account must be corrected on the supplier's page |

**E17: The DTE's authorisation is already recorded** (at Steps 8 and 10) `PAY_DUPLICATE_AUTHORIZATION` (BR-PAY-002), the user's decision 2026-11-28 (fix round of 10b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body has a `dteAuthorization` that a live invoice of the company carries, of any supplier, whatever its series and number. Checked at step 8 after E9, under the supplier's lock: answers `409` with `params.invoice` (that invoice's number); nothing is saved and no number is taken |
| 2 | System | Two suppliers' invoices of one authorisation recorded at the same moment do not wait for each other's supplier, so both may pass step 8; the second's insert at step 10 then waits for the first to commit and is refused by `supplier_invoice_dte_authorization_uq`, which the service catches at the insert and answers with the same `409` **without** `params.invoice` (the failed insert aborts the transaction, so the other invoice cannot be read, as `PAY_CHEQUE_DUPLICATE`'s race); never a `500`. The whole transaction rolls back: no invoice, entry, movement or number. Through `purchasing.api.SupplierInvoices` the same refusal reaches UC-INT-004 (E6) and, as the refused row's `reason`, UC-INT-005 (E5). One rare cycle remains: two records of one authorisation dated in different years, of which one is a bulk that already holds the other year's counter, wait for each other; PostgreSQL ends it as a deadlock, answered `503` with `Retry-After` (E15), nothing saved (db-reviewer 2026-11-28; a received DTE's date is its own, so only a hand-typed date can cross the years) |
| 3 | Web | Says the DTE's authorisation is already on a live invoice, naming it with a link to it (for `supplier_invoice.read`) when `params.invoice` is given, else without a number (built in the web stage of the fix round, 2026-11-28) |

**E18: A product's kind changed while the invoice was being recorded** (at Step 11; since slice 12b at Step 8, where the products are locked) [api] `INV_PRODUCT_KIND_CHANGED` (BR-INV-003, BR-INV-010), slice 12a stage 2b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product of an inventory line, read as a `PRODUCTO` at step 5, changed its kind (UC-INV-005 A3: it had no history) before `inventory.api.StockEntries.purchaseIn` locked it, and is a `SERVICIO` under the lock. Answers `409` with `params.product` (its code), never the movement trigger's `500`; nothing is saved. Recording again refuses the line as E3 does. The same answer reaches UC-INT-004, which records through this flow (UC-INT-005's invoices have no inventory line) |

**E19: A product not for purchase** (at Step 5, and Step 8 under the lock) `INV_PRODUCT_NOT_FOR_PURCHASE` (BR-INV-017) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `INVENTARIO` line names a product that is not available for purchase, at step 5 or, turned off between the read and the lock, under `fixInventory`'s lock at step 8: `422` with `params.product` (its code) and, at step 5, `params.lineNo` (the first such line; under the lock the first in product id order, without a line); nothing is saved. Billing an order approved earlier is no exception (user, 2026-12-03); turning the flag on again lets it be recorded |

**E20: The order is under revision** (at Step 5, under the order's lock) `PAY_ORDER_UNDER_REVISION` (BR-PUR-010) (slice 12c stage 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice names an order with a pending revision (UC-PUR-011): `409` with `params.revision` (its number); nothing is saved. The revision is decided first (UC-PUR-012..015) |

**E21: A supplier from abroad** (at Step 4, under the supplier's lock) `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` (BR-SUP-022) (slice T-SUP)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is `EXTERIOR`: `422`; nothing is saved. Its invoices wait for slice 16 (dollars, the foreign document and the purchases book's treatment; the user 2026-12-08, list T-SUP decision 2). The same check refuses it in UC-INT-004 and UC-INT-005, which record through this method (a SAT DTE names a Guatemalan NIT, so none matches an EXTERIOR supplier anyway) |
| 2 | Web | The record page offers only LOCAL suppliers; the refusal says "Las facturas de proveedores del exterior se registrarán con el módulo de importaciones." |

**E22: A non-FEL document without its support** (at Step 4, under the supplier's lock) `PAY_SUPPORT_REQUIRED` (BR-PAY-041) (slice 14b stage 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `dteType` `NOFEL` with no `supportFileId`: `422`; nothing is saved |
| 2 | Web | The form asks for the support before it sends: "Adjunte el soporte del documento no FEL." |

**E23: A support the invoice may not cite** (at Step 4, under the supplier's lock) `PAY_SUPPORT_NOT_ALLOWED` (BR-PAY-041) (slice 14b stage 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `supportFileId` names no support (E3's `REFERENCE_NOT_FOUND` on `supportFileId`: unknown, another company's, or a file of another purpose); else `422` with `params.reason`: `SUPPLIER` (confirmed for another supplier), `STATUS` (not confirmed, released by the clean-up, or cited by another invoice), `OWNER` (uploaded by another person). Nothing is saved |
| 2 | Web | "El soporte no corresponde a este proveedor", "El soporte ya no está disponible; adjúntelo de nuevo" or "El soporte lo subió otra persona" |

**E24: The supplier has an open advance** (at Step 4, under the supplier's lock) `PAY_ADVANCE_CONFIRMATION_REQUIRED` (BR-PAY-032) (slice 14c-1 stage b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `advanceId` and no `"independentOfAdvance": true` while the supplier has open advances: `422` with `params.advances` (their numbers, by number); nothing is saved. A bulk record of received DTEs refuses the row the same way (UC-INT-005) |
| 2 | Web | Stage d's form offers the open advances or the confirmation "Esta factura es independiente de los anticipos del proveedor" |

**E26: ISR to withhold at the application without the verified fiscal profile** (at Step 8, under the supplier's lock) `PAY_SUPPLIER_FISCAL_NOT_VERIFIED` (BR-PAY-026, BR-PAY-046) (slice 14c-1 stage b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice applies an advance and its supplier's ISR is withheld with a suggestion above 0, but the supplier's "perfil fiscal verificado" is not set: `422` with `params.supplier` (its code); nothing is saved. Its fiscal profile is verified first, on the supplier's card |

**E28: The cited invoice of a debit note** (at Step 4, under the supplier's lock) `PAY_CITED_INVOICE_INVALID` (422) with `params.reason` `SUPPLIER`, `STATUS`, `DATE`, `LINES` or `ORDER` (BR-PAY-050) (slice 14d-1). A debit note is an invoice of `dteType` `NDEB` that sends `citedInvoiceId`, a posted invoice of the same supplier dated on or before it; it has expense (`GASTO`) lines only and no purchase order; it posts, ages and is paid as any invoice (BR-PAY-012). `citedInvoiceId` on any other type is `VALIDATION_FAILED`, and its absence on an `NDEB` too. The database proves it again (`supplier_invoice_cited_ck`, `supplier_invoice_debit_note_agrees`).

**E25: The advance cannot be applied** (at Step 4 under the advance's lock; `ACCOUNT` at Step 8) `PAY_ADVANCE_NOT_ALLOWED` (422), `PAY_ADVANCE_STATUS_INVALID` (409) (BR-PAY-032, BR-PAY-045) (slice 14c-1 stage b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `PAY_ADVANCE_NOT_ALLOWED` with `params.advance` and `params.reason`: `SUPPLIER` (another supplier's), `KIND` (an employee's, or an import's on an invoice of no file), `IMPORT` (an import advance not attached, live, to the open file the document names, a supplier's advance on a file's document, a local or closed-file document; slice 16f-a), `BRANCH` (another branch's), `ORDER` (an order's advance on an invoice of no order or another one), `DATE` (dated after the invoice), `BALANCE` (nothing left), `ACCOUNT` (its account inactive, not a posting account, requiring a dimension, or debited by a line of the invoice; with `params.account`); `PAY_ADVANCE_STATUS_INVALID` with `params.status` when it is not `PAGADO`. Nothing is saved |

#### Alternative Flows

**A1: Billing an order** (at Step 1) (BR-PUR-005, BR-PUR-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an order in "Facturar una OC" (or comes from the order's "Registrar factura"); the page fills one line per order line with a pending quantity: its kind, product or description, the pending quantity and the order's price, each line editable down (quantity) or across (price) and removable |
| 2 | Web | Sends `purchaseOrderId` and each line's `orderLineNo` |
| 3 | System | Step 7 applies; at step 10 the order becomes `FACTURADA` when nothing is left pending, else `FACTURADA_PARCIAL`; the order's change is in the invoice's audit event |

**A2: No IVA credit** (at Step 1) (BR-PAY-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Turns "Crédito fiscal IVA" off (or the supplier is not `GENERAL_12`) |
| 2 | System | Each line's base is its whole amount and its IVA 0; the entry has no IVA line; the stock enters at the whole amount |

**A3: The supplier names its own accounts** (at Step 8) (BR-PAY-012, BR-SUP-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A supplier with its own payables or IVA credit account gets the credit, or the IVA debit, on that account instead of the role's, when the account is allowed (BR-SUP-010: the payables account the role's or beside it, the IVA credit account the role's itself; else E16); its debit account is only the page's default for an asset or expense line, still under BR-PAY-009. An inventory line always debits the `INVENTORY` role's account (the stock book is its subledger) |

**A4: Kind changed on a line** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Changing a line's kind clears its product, description and account (as the prototype) |

**A5: The invoice differs from its order and waits** (at Step 7) (BR-PUR-009, BR-PAY-021, BR-PER-005; slice 12c stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line's price per base unit is not its order line's, or its base quantity is above its order line's pending: the whole invoice waits. Steps 4 to 7 ran (E3 to E7 still refuse), and E9 and E17 still refuse a duplicate DTE (a waiting invoice is live for them, BR-PAY-002) |
| 2 | System | Takes the next `CMP` number of the invoice date's year; checks the invoice date's period is open, held shared without writing (`Postings.checkPeriod`; E12's `JRN_PERIOD_MISSING` or `JRN_PERIOD_CLOSED`); opens a `SUPPLIER_INVOICE` round of one step submitted by the recorder (`Approvals.submit`, ADR-0017 amendment 5); stores the fingerprint of the differences (a SHA-256 of them in line order) |
| 3 | System | Inserts the invoice `PENDIENTE_AUTORIZACION` with its lines, its round and no entry, stock date, `posted_at` or `posted_by`. No credit limit (E10), no accounts (E11, E16), no entry, no stock movement and no product's account fixed: those wait for the posting (UC-PAY-012). The order's status and version do not change; its lines hold the invoice's base quantities (`heldQuantity`, UC-PUR-002). The supplier's balance does not change |
| 4 | System | The `audit_event` `supplier_invoice.record` names the status and the number of differences; answers `201` with the invoice, its `differences` and its round |
| 5 | Web | (stage 5) Shows "Factura registrada; espera autorización de {n} diferencias." and opens the invoice's page |

**A6: "Registrar factura y pagar"** (the 14-rest list's A4; slice 14b stage 2, gap G-14, N-13 a; BR-INT-005, BR-PAY-041, BR-PAY-017) (web only)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Pagos a proveedores", "Registrar factura y pagar" (shown to a holder of both `supplier_invoice.post` and `payment.prepare`): picks the supplier, the bank account, the method and the payment date |
| 2 | Web | Lists the supplier's received DTEs (UC-INT-008 filtered to its NIT and `LISTA`, under `dte_import.read`); a row is shown excluded with "Registrar en Compras" when the supplier has an order open for invoicing (`APROBADA` or `FACTURADA_PARCIAL`), when a line of the DTE is for a fixed asset (c-54 a), or when the DTE is dated after the payment date ("Emisión posterior a la fecha del pago") |
| 3 | User | Picks one DTE (its type, series, number, authorisation, date and total prefilled, its lines as UC-INT-004 prefills them) or chooses "Documento no FEL" (typed with its support, UC-PAY-035, UC-PAY-036); completes the lines; confirms |
| 4 | Web | Sends this endpoint's body, then UC-PAY-008 for the invoice's balance on the chosen bank account (two requests, each with its own `Idempotency-Key`) |
| 5 | Web | When the payment is refused, the invoice stays recorded as a payable: "Factura {number} registrada; el pago no se preparó: {reason}." with "Reintentar pago" (UC-PAY-008 alone) and a link to the invoice. When both pass, the payment's page opens; the payment keeps its approval (BR-PAY-017) |
| 6 | System | The received DTE's import row is not marked recorded by this path (it stays `LISTA` until UC-INT-005/UC-INT-004 records it or it is discarded); a second record of the same DTE is still refused by E9 and E17 (BR-PAY-002) |

#### API Endpoint

`POST /api/v1/supplier-invoices`: synchronous. **`Idempotency-Key` required** (it posts an entry, moves stock and takes numbers: a retry must not do it twice). Body: `supplierId`, `dteSeries` (1 to 20 of `[A-Za-z0-9-]`, trimmed; compared upper-cased), `dteNumber` (the same), `dteAuthorization` (optional UUID), `invoiceDate`, `branchId`, `costCenterId`, `businessLineId`, `projectId` (each optional), `purchaseOrderId` (optional), `vatCredit` (boolean), `currency` (optional, `GTQ` only), `notes` (optional, up to 500), `idp` (optional, cents, 0 to 1 000 000 000 000, default 0; since slice 17-rest stage 5, BR-TAX-030), `lines` (1 to 50, each `{ kind, orderLineNo, productId, description, accountId, quantity, unitPrice }` as E2 says). The lines are numbered by their order in the array.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "supplierId": "0193c1a0-2b00-7a10-8c01-000000000s01", "dteSeries": "A1B2C3D4", "dteNumber": "1234567890",
  "dteAuthorization": "a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b", "invoiceDate": "2026-11-23",
  "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "vatCredit": true,
  "lines": [ { "kind": "INVENTARIO", "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 12000, "unitPrice": 44800 },
             { "kind": "GASTO", "description": "Servicio de fumigación de bodega", "accountId": "0193a5c2-8a00-7b10-9c01-0000000006e1",
               "quantity": 1000, "unitPrice": 112000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/supplier-invoices/{id}`, `ETag: "1"`: the invoice with `number` `CMP-2026-000001`, `status` `CONTABILIZADA`, `total` 649600, `base` 580000, `vat` 69600, `balance` 649600, `dueDate` the invoice date plus the supplier's credit days, `stockDate` today, `entry` `{ "number": "CO-2026-000001", "status": "POSTED" }`, and its `lines` (amounts 537600 and 112000, bases 480000 and 100000, IVA 57600 and 12000). The entry: line 1 debits the `INVENTORY` role's account 480000, line 2 debits the expense account 100000, line 3 debits the IVA credit account 69600, line 4 credits the payables account 649600.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_WITHHOLDING_NOT_AVAILABLE` (422), `PAY_VAT_CREDIT_NOT_ALLOWED` (422), `PAY_ORDER_NOT_OPEN` (409), `PAY_DUPLICATE_INVOICE` (409), `PAY_DUPLICATE_AUTHORIZATION` (409), `PAY_CREDIT_LIMIT_EXCEEDED` (422), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `INV_MOVEMENT_BEFORE_LAST` (409), `INV_PRODUCT_KIND_CHANGED` (409, slice 12a stage 2b), `INV_PRODUCT_NOT_FOR_PURCHASE` (422, revision 12a-2, built), `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` (422, slice T-SUP), `PAY_SUPPORT_REQUIRED` (422, slice 14b), `PAY_SUPPORT_NOT_ALLOWED` (422, slice 14b), `PAY_ADVANCE_CONFIRMATION_REQUIRED` (422, slice 14c-1), `PAY_ADVANCE_NOT_ALLOWED` (422, slice 14c-1), `PAY_ADVANCE_STATUS_INVALID` (409, slice 14c-1), `PAY_SUPPLIER_FISCAL_NOT_VERIFIED` (422, slice 14c-1), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The test cases of the changes this increment makes to built use cases are written here, under the use case that causes them, so the changed use cases kept their built status while 6c-1 was designed (6c-1 is built since 2026-11-23): UC-PUR-001 and UC-PUR-002 (TC-PAY-003-07), UC-PUR-009 (TC-PAY-003-09), UC-SUP-008 E5 (TC-PAY-003-25, whose test lives in `purchasing`, the module that implements `SupplierHolds`), UC-INV-003 (TC-PAY-003-06, TC-PAY-004-02), UC-INV-007 (TC-PAY-003-90, whose test lives in `reporting`, which serves the book), and the order guard's L1 and L2 (TC-PAY-003-23).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-003-01 | Record a direct invoice with an expense line on screen | The accountant of the first demo company; a seeded active `GENERAL_12` supplier with no withholding; an open period | "Registrar factura"; the supplier, a DTE series and a number unique to the run, the branch; a Gasto line with a description, an expense account, quantity and price; "Contabilizar", confirm | The notice with the CMP number and the entry's number; the invoice's page "Contabilizada" with base, IVA and total | The preview showed the expense, the IVA and the payables lines before posting; the supplier's row in "Cuentas por pagar" shows the total; in `finally` it is voided as the finance manager | e2e |
| TC-PAY-003-02 | Bill part of an order, then the rest, on screen | An order of two lines the spec creates and has approved (UC-PUR-003..007) | From the order's page "Registrar factura": bill half of line 1; then from "Facturar una OC" bill the rest of both lines | The order's page shows "Facturada parcialmente" with the first invoice and the invoiced quantity, then "Facturada" with both | The second invoice's lines came with the pending quantities only; in `finally` both are voided and the order is "Aprobada" again | e2e |
| TC-PAY-003-03 | A direct invoice posts its entry | A `GENERAL_12` supplier with 30 credit days and no own accounts; the system roles named | The sample request | `201`, `Location`, `ETag: "1"` | Number `CMP-<year>-000001` for a new company; `CONTABILIZADA`; `dueDate` the invoice date + 30; `stockDate` today; the entry `CO-<year>-…` `POSTED`, origin `PURCHASING`, `document` `{ SUPPLIER_INVOICE, id, MAIN }`, `reference` the CMP number, dated the invoice date; four lines: 480000 to the `INVENTORY` role's, 100000 to the expense account, 69600 to the `VAT_CREDIT` role's, credit 649600 to the `SUPPLIERS` role's; each line with the branch; `supplier_balance` 649600 | api |
| TC-PAY-003-04 | IVA split per line and rounding | A `GENERAL_12` supplier | Lines of amounts 100, 1 and 99 999 cents with IVA credit; the same without IVA credit | `201` each | With credit: bases 89, 1, 89285 and IVA 11, 0, 10714, totals their sums, `vatRate` 1200; without: bases the amounts, IVA 0, no IVA line in the entry; the stock of an inventory line enters at the base | api |
| TC-PAY-003-05 | The supplier's own accounts | A supplier naming its own payables account (beside the role's), its own IVA credit account (the role's own, the only one allowed since 2026-11-24) and a debit account | An invoice with an inventory line and an expense line on another account | `201` | The credit on the supplier's payables account, the IVA on its IVA account; the inventory line on the `INVENTORY` role's account, the expense line on the account sent (the debit account is not forced) | api |
| TC-PAY-003-06 | Stock in, kardex and book | A product with stock at the branch from an `APERTURA` dated last month; an invoice dated yesterday with two lines, one of that product | Record it | `201` | One `COMPRA` movement per inventory line, dated today (not the invoice date), of the quantity and base, `documentType` `SUPPLIER_INVOICE`, `documentNumber` the CMP number; the kardex (UC-INV-003) lists it with that kind and number; the average cost follows BR-INV-001 | api |
| TC-PAY-003-07 | Billing an order changes it | An approved order (lines 12 000 and 1 000 thousandths) | Bill 6 000 of line 1; then 6 000 of line 1 and 1 000 of line 2 | `201` twice | The order `FACTURADA_PARCIAL` (version +1), then `FACTURADA`; UC-PUR-002 answers `invoices` with both and `invoicedQuantity` 12 000 and 1 000; UC-PUR-001 with `status=FACTURADA_PARCIAL` lists it between the two and `status=FACTURADA` after; the audit event names the order and its new status; no separate order event | api |
| TC-PAY-003-08 | Over-billing and lines that do not match | An approved order with line 1 of product P, 12 000 thousandths, 6 000 already invoiced | Bill 6 001 of line 1; line 3 (absent); line 1 twice; line 1 as `GASTO`; line 1 with product Q; a line without `orderLineNo` | Since 12c: `201` `PENDIENTE_AUTORIZACION` with the difference `QUANTITY` (`lineNo` 1, `pending` 6 000, `invoiced` 6 001); `400 VALIDATION_FAILED` with `REFERENCE_NOT_FOUND`, `NOT_UNIQUE`, `NOT_ALLOWED_VALUE` on `kind` and on `productId`, `REQUIRED` | Nothing saved by a refusal; the order unchanged (status and version) | api |
| TC-PAY-003-09 | Orders that cannot be billed, and an invoiced order cannot be cancelled | A draft, a pending, a rejected, a cancelled and a `FACTURADA` order of the supplier; an approved order of another supplier; a `FACTURADA_PARCIAL` order | Bill each; then cancel the `FACTURADA_PARCIAL` order with `purchase_order.cancel` (UC-PUR-009) | `409 PAY_ORDER_NOT_OPEN` with `params.status` five times; `400` with `REFERENCE_NOT_ALLOWED` on `purchaseOrderId`; the cancel `409 PUR_ORDER_STATUS_INVALID` with `status` `FACTURADA_PARCIAL` | Nothing saved; the order keeps its status | api |
| TC-PAY-003-10 | Supplier not active | Suppliers `PENDIENTE_VALIDACION`, `INACTIVO`, `BLOQUEADO`; a random id | Record for each | `422 PAY_SUPPLIER_NOT_ACTIVE` with `params.supplier` and `params.status` three times; `400` with `REFERENCE_NOT_FOUND` on `supplierId` | Nothing saved, no number taken | api |
| TC-PAY-003-11 | Supplier whose ISR must be withheld | Suppliers with mode `AUTO`; mode `MANUAL`; mode `NO_APLICA` and regime `OPCIONAL_SIMPLIFICADO`; regime `NO_RESIDENTE`; mode `AUTO` with `isrPaidDirectly` true; regime `UTILIDADES` with `NO_APLICA` | Record for each | `422 PAY_WITHHOLDING_NOT_AVAILABLE` with `mode` and `regime` four times; `201` twice | Nothing saved for the refusals | api |
| TC-PAY-003-12 | IVA credit only for `GENERAL_12` | Suppliers `PEQUENO` and `EXENTO` | `vatCredit` true for each; then false | `422 PAY_VAT_CREDIT_NOT_ALLOWED` with `vatRegime`; then `201` with IVA 0 | | api |
| TC-PAY-003-13 | Duplicate DTE | A live invoice `A1B2-123` of supplier S; a voided invoice `X-9` of S; an invoice `A1B2-123` of another supplier | Record `a1b2` / `123` for S; `X-9` for S again; `A1B2-123` for a third supplier | `409 PAY_DUPLICATE_INVOICE` with `params.invoice`; `201`; `201` | As the owner role, a second live row with the same upper-cased series and number for S is refused by `supplier_invoice_dte_uq` | api |
| TC-PAY-003-14 | Credit limit | A supplier with limit 1 000 000 and balance 900 000; one with limit 0 | 100 000; 100 001; any amount for the second | `201`; `422 PAY_CREDIT_LIMIT_EXCEEDED` with `limit` 1000000, `balance` 1000000, `total` 100001; `201` | The refused one saved nothing | api |
| TC-PAY-003-15 | The posting is refused | The previous month closed (since slice 13b: posted today, `document_date` the invoice's, an inventory line's stock entering today, ADR-0023 amendment 1 point 6; then refused with the current month closed too, for it); a month with no period; the `SUPPLIERS` role without an account; the `INVENTORY` role without an account; an expense account that requires a project; an inactive cost centre | An invoice for each | `409 JRN_PERIOD_CLOSED`; `409 JRN_PERIOD_MISSING`; `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `SUPPLIERS`, then `INVENTORY`; `422 JRN_LINE_DIMENSION_REQUIRED` with the line; `400` with `REFERENCE_INACTIVE` on `costCenterId` | No invoice, no entry, no movement, no number taken (the next invoice takes the number the refused one would have) | api |
| TC-PAY-003-16 | Invalid body | none | No lines; 51 lines; an `INVENTARIO` line without product or with an account; a `GASTO` line without description or account; `quantity` 0; `unitPrice` 1 000 000 000 001; `dteSeries` with a space; `dteNumber` of 21; `dteAuthorization` `abc`; `currency` `USD`; `"status": "ANULADA"`; `orderLineNo` on a direct invoice | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there; every error in one answer; nothing saved | api |
| TC-PAY-003-17 | References and the line account | An inactive branch, product and account; a `SERVICIO`; a grouping account; the accounts the system roles name (cash included); an account beside the suppliers' account; a bank account's ledger account (an inactive bank account's too); an ordinary expense account | A line or the header naming each | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE` for the inactive ones; `REFERENCE_NOT_ALLOWED` for the service, the grouping account, the roles' accounts, the sibling and the bank ledger accounts; `201` for the expense account | api |
| TC-PAY-003-18 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one invoice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One invoice, one entry, one stock movement per inventory line, one `CMP` and one `CO` number taken; the balance raised once | api |
| TC-PAY-003-19 | Audit event | none | Record an invoice billing an order | `201` | One `audit_event` `supplier_invoice.record` INFO with `number`, `supplier`, `dteSeries`, `dteNumber`, `invoiceDate`, `total`, `base`, `vat`, `lineCount`, `order` and its new status, `entry` in `after`; no line array; the ledger's `journal_entry.post` | api |
| TC-PAY-003-20 | Tenant isolation and no permission | A supplier, an order and an account of tenant A; the reviewer of purchases (`supplier_invoice.read` only); the finance manager (no `supplier_invoice.post`) | As a user of B naming A's supplier, A's order, A's account; as each of the two | `400` with `REFERENCE_NOT_FOUND` on each field; `403 AUTH_FORBIDDEN` with `supplier_invoice.post` twice | Nothing saved in either tenant | api |
| TC-PAY-003-21 | Concurrency on one supplier and one order | A supplier with limit 1 000 000 and balance 0; an approved order whose line 1 has 6 000 pending and whose line 2 stays pending (so the order stays open) | Two invoices of 600 000 of the supplier at once; two invoices billing the 6 000 of line 1 at once | One `201` and one `422 PAY_CREDIT_LIMIT_EXCEEDED`; since 12c two `201`: one `CONTABILIZADA` and one `PENDIENTE_AUTORIZACION` with the difference `QUANTITY` and `pending` 0 (the order is `FACTURADA_PARCIAL`, still open) | The balance 600 000; the order line posted 6 000, never more; no deadlock (the supplier and the order are locked in one order) | api |
| TC-PAY-003-22 | A movement dated in the future refuses today's entry | As the owner role, a movement of product P at the branch dated tomorrow | Record an invoice with an inventory line of P | `409 INV_MOVEMENT_BEFORE_LAST` with `params.product` and `params.lastDate` | Not `500`; nothing saved | api |
| TC-PAY-003-23 | The database keeps the invoice, its entry, its stock and its order together | A recorded invoice billing an order, with an inventory line | As the owner role: an invoice whose totals differ from its lines'; a line whose base breaks the formula with the stored rate, or with IVA on an invoice without credit; an invoice whose entry does not exist, names another document, or is `VOIDED` while the invoice is `CONTABILIZADA`; the entry voided alone by SQL; an entry inserted naming the invoice; a change of the total, the supplier or a line; a delete; a `COMPRA` movement of another quantity or date, a second one, an `ANULACION_COMPRA` for a live invoice; an `ANULACION_COMPRA` of its invoice after a movement of another document (the stock after it would differ from the stock before the purchase), and after a later live invoice of the product; an `ANULACION_COMPRA` of its invoice after a later invoice whose stock is all undone (the trigger lets it through and the stock check refuses it at commit, the invoice being live: BR-INV-012 as revised); an invoice naming the order of another supplier (L1 of the review of 6c-1, BR-PUR-005); the order set back to `APROBADA` while billed, or a line billed above its quantity; an order with an invoice set to `CANCELADA`; an order set to `RECHAZADA` at `PENDIENTE_AUTORIZACION` by the round's validator (L1); an order above 500 000 cents set to `PENDIENTE_REVISION` with no quote reference (L2) | The database refuses each at commit or at once | The deferred checks (the invoice's, the journal's, the stock's, the order's) and the guards name the failure; no update or delete grant for the application role on the invoice lines | api |
| TC-PAY-003-24 | The supplier's balance matches its invoices | Three suppliers | Record five invoices across them (two in one request burst), void two, record one more | Each `201` or `200` | `supplier_balance` of each equals the sum of its live invoices' totals after each step; `supplier_balance_drift()` returns nothing; the application role cannot update the row | api |
| TC-PAY-003-25 | A supplier with a balance cannot be stopped (UC-SUP-008 E5) | A supplier with one invoice of 649 600 | The logistics manager deactivates it, then blocks it; the invoice is voided; deactivates it again; then, for another supplier, an invoice and a deactivation at once | `409 SUP_HAS_BALANCE` with `params.balance` 649600 twice; after the void `200` `INACTIVO`; at once: either the invoice and then `409 SUP_HAS_BALANCE`, or the deactivation and then `422 PAY_SUPPLIER_NOT_ACTIVE` | No `audit_event` for the refusals; the answer comes through `partners.api.SupplierHolds` | api |
| TC-PAY-003-26 | Dates and numbers | The test clock moved to 2027-01-05; the periods of 2026 and 2027 open; a supplier with 0 credit days; one with 45 | An invoice dated 2026-12-31; dated today for each supplier; dated 2027-01-06; dated 2025-12-31 | `201` with `CMP-2026-…` and its entry in the 2026 `CO` series dated 2026-12-31, its stock dated 2027-01-05; `dueDate` the invoice date, then the date + 45; `400` with `OUT_OF_RANGE` on `invoiceDate` (`max` 2027-01-05, then `min` 2026-01-01) | The late invoice's entry is in December 2026, its stock in January 2027 (BR-INV-011); the 2027 invoices take `CMP-2027-000001` onwards | api |
| TC-PAY-003-27 | The inventory book counts purchases at their stock date (UC-INV-007) | A product with stock at the branch from an `APERTURA` dated last month; an invoice dated yesterday with an inventory line of it, recorded today; then voided | `GET /inventory-book` at yesterday and at today, before and after the void | `200` each | Before the void: at yesterday the old balance, at today the new one (quantity and value with the purchase's base); after the void, at today the old balance again; `totalValue` follows | api |
| TC-PAY-003-28 | The invoice's business line and project reach its entry | An expense account that requires a business line and a project (BR-JRN-013) | An invoice on it without either; with the business line only; with both | `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 and `dimension` `BUSINESS_LINE`, then `PROJECT`; `201` | Every entry line carries both, as the branch; the answer names them; the audit event's `after` has their codes | api |
| TC-PAY-003-29 | An inactive business line or project | An inactive business line and an inactive project | An invoice naming both | `400 VALIDATION_FAILED` with `REFERENCE_INACTIVE` on `businessLineId` and `projectId` | Nothing saved | api |
| TC-PAY-003-30 | Another tenant's business line or project | A business line and a project of tenant A | As a user of B naming A's project; A's business line; `businessLineId` `abc` | `400` with `REFERENCE_NOT_FOUND` on `projectId`, then on `businessLineId`; `INVALID_FORMAT` | Nothing saved in either tenant | api |
| TC-PAY-003-31 | The supplier's own accounts stand beside their role's (BR-SUP-010) | The company of UC-PAY (roles named); bank accounts on 112020106 (active) and 112020107 (closed), in the IVA credit group; as the owner role, suppliers with payables 612010109; with IVA 112020106; with IVA 112020104 named by the role `ISR_WITHHELD`; with IVA 112020105 beside the role's (refused since 2026-11-24); with IVA 112020106 for an invoice without IVA credit; with payables 211010104 while `SUPPLIERS` names nothing, then with it named | Request a supplier (UC-SUP-003) with IVA 112020106, then 112020107; record an invoice with an inventory line for each supplier | `400` with `REFERENCE_NOT_ALLOWED` on `vatCreditAccountId` twice; `422 PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` with `field` and `account` (`payablesAccountId` 612010109; `vatCreditAccountId` 112020106, the IVA tested first; `vatCreditAccountId` 112020104; `vatCreditAccountId` 112020105; `payablesAccountId` 211010104); `201` without IVA credit; `201` once the role is named | Nothing saved and no number taken by a refusal; since 2026-11-24 the bank accounts at save are refused as not the role's account too, and the bank clause is tested on the customers' sales account (`CustomerBankLedgerApiTest`) | api |
| TC-PAY-003-32 | A DTE authorisation once among the company's live invoices (E17, BR-PAY-002 as widened 2026-11-28) | A live invoice of supplier S with authorisation X; another supplier T; tenant B | Record X for T with another series; X for S with another number; void the first, then X for T again; X in tenant B | `409 PAY_DUPLICATE_AUTHORIZATION` with `params.invoice` the first's number twice; `201`; `201` | No number taken by the refusals; as the owner role a second live row with X is refused by `supplier_invoice_dte_authorization_uq` | api |
| TC-PAY-003-33 | Two records of one authorisation at once never answer a `500` (E17 step 2) | Suppliers S and T; the year's `CMP` counter held by another transaction while both records wait for it, then released; then both at once, several times | Record X for S and X for T | One `201`, one `409 PAY_DUPLICATE_AUTHORIZATION` without `params.invoice` (refused by the index at the insert); then one `201` and one `409` each time | One invoice of X; `supplier_balance_drift()` empty; never a `500` | api |
| TC-PAY-003-34 | A good becomes a service while the invoice is recorded (E18, slice 12a stage 2b) | A good without history; as the owner role, its change to `SERVICIO` held uncommitted | Record an invoice with an inventory line of it; commit the change once the record waits for the product | `409 INV_PRODUCT_KIND_CHANGED` with `params.product` its code; recorded again, `400 VALIDATION_FAILED` (E3) | Not `500`; nothing saved | api |
| TC-PAY-003-35 | An expense line's account an item controls (E3, slice 12a stage 3) | A product naming 511010101 as cost and another 112040104 as inventory | A `GASTO` line on 511010101; on 112040102 (beside the inventory account); on 612010109 | `400` with `REFERENCE_NOT_ALLOWED` on `lines[0].accountId` twice; `201` | Nothing saved by a refusal | api |
| TC-PAY-003-36 | An inventory line posts on its item's account, fixed before the entry, with the item's business line (revision 12b) | A class naming 113020101 and business line BL1; p1 on a family under it naming nothing, p2 in none, neither fixed; the role `INVENTORY` on 113010201 | Record p1, p2 and an expense line with the invoice's business line BL2; change the class's account to 113020401 and record p1 again; take the role's account away and record a new product with no class, then the same product in a class naming 113020401 | Entry lines 113020101 (BL1), 113010201, the expense, the IVA and the payables (BL2); p1 fixed on 113020101, p2 on 113010201, the invoice's line shows 113020101; the second invoice still debits 113020101; `422 PAY_SYSTEM_ACCOUNT_MISSING` with nothing fixed; `201` fixed on 113020401 | The posting never resolves the order itself (`inventory.api.ItemAccounts.fixInventory`) | api |
| TC-PAY-003-37 | The database proves an inventory line's debit on its product's fixed account (revision 12b) | A recorded invoice with an expense line and an inventory line | `supplier_invoice_line_inventory_agrees` on line 2; as the owner, the product's account changed with its guard disabled, then the check; the check on line 1 | Passes; refused naming BR-PAY-012 (rolled back); passes (an expense line is not checked) | The check runs at commit for every line inserted from 12b on (`supplier_invoice_line_inventory_tg`) | api |
| TC-PAY-003-38 | A product not for purchase (revision 12a-2, stage 2; E19) | An approved order of a good, the good turned off afterwards; another good turned off; a third for purchase | Record the order's invoice; an invoice without order naming the second on line 2; the same turned off between the read and the lock (the change held, as TC-PAY-003-34 holds the kind); turn the first on again and record | `422 INV_PRODUCT_NOT_FOR_PURCHASE` with `params.product` and `params.lineNo`; the same with `lineNo` 2; the same from step 8; `201` | Nothing saved by a refusal: no number, no movement, no entry | api |
| TC-PAY-003-39 | Presentation and factor on an invoice (slice 12c stage 2; BR-PUR-008) | A good in `CAJA` of 24 on an approved order line of 2 boxes | An invoice of 1 box of its line at Q240.00; another of 30 units `inBaseUnit` of the same line | `201`: the line `CAJA`/24, `quantity` 1000, `baseQuantity` 24000, `amount` 24000; then (since stage 3) `201` `PENDIENTE_AUTORIZACION` with the one difference `QUANTITY`, `pending` 24000 and `invoiced` 30000 (the price per unit is the order's), discarded (UC-PAY-015) | The stock entered 24 units at the line's base; the order `FACTURADA_PARCIAL` | api |
| TC-PAY-003-40 | An invoice that differs from its order waits (A5) | An approved order: line 1, 12 units of p1 at Q10.00; line 2, an expense of Q150.00 | Bill 6 units of line 1 at Q11.00; then the other 6 at Q10.00; list `status=PENDIENTE_AUTORIZACION&status=DIFERENCIA_RECHAZADA` | `201` `PENDIENTE_AUTORIZACION`, `CMP-<year>-000001`, `entry`, `stockDate` and `postedAt` `null`, the difference `PRICE` (1000 against 1100), one `OPEN` round of one step `SUBMIT`; then `201` `CONTABILIZADA`; the list names the first only | No entry, movement or supplier balance; `supplier_balance_drift()` empty; the order `APROBADA` at its version until the second; UC-PUR-002 answers `heldQuantity` 6000 and `invoicedQuantity` 0; the aging's total 0; the audit event names the status | api |
| TC-PAY-003-41 | The migration fills `posted_at` and `posted_by` of the invoices recorded before | A scratch database migrated to the version before `V20261207234400`; posted and voided invoices of two companies inserted as the owner | Migrate | Each invoice's `posted_at` is its `created_at`, `posted_by` its `created_by` | The statuses kept; the migration stops at `pay_waiting_invoice`, so a later one cannot change what it checks | api |
| TC-PAY-003-42 | A month does not close while an invoice dated in it waits (BR-PER-005 widened by D4) | A waiting invoice dated today | Close today's period (UC-PER-003) | `409 PER_DOCUMENTS_PENDING` with `holder` `SUPPLIER_INVOICE` and `count` 1 | Through `ledger.api.PeriodHolds`, implemented by `purchasing` (`WaitingInvoices`) | api |
| TC-PAY-003-43 | The database keeps a waiting invoice from posting alone | A posted invoice and two waiting ones (a price difference, a quantity above the pending) | As the owner role: set a waiting invoice `CONTABILIZADA` with an entry but no approved round; change its notes; set a posted invoice back to `PENDIENTE_AUTORIZACION`; insert a waiting invoice naming another's round; insert a posted invoice whose `posted_by` is not its recorder; write a posted line's `authorized_excess`; run `supplier_invoice_posting_agrees` on each | Each refused naming the rule (the guard, the line guard; the proof refuses the price and the quantity and passes the posted one) | `supplier_balance_drift()` empty with waiting invoices present | api |
| TC-PAY-003-44 | Not while the order's revision is pending (E20, slice 12c stage 4) | An approved order with a pending revision | Record an invoice of it | `409 PAY_ORDER_UNDER_REVISION` with `params.revision` | Nothing saved; UC-PUR-010 does not list the order | api |
| TC-PAY-003-45 | An asset line (revision 19a stage 2, BR-AST-007, BR-AST-005) | A fixed-asset class on 121010103 (owner role; purchasing's stub intake reads the classes) | An `ACTIVO_FIJO` line on an expense account; 1.5 units; 101 units; 100 units at a cent each; a `GASTO` line on 121010103; 100 units on 121010103; the class made inactive, one unit | `400` `REFERENCE_NOT_ALLOWED` on `lines[0].accountId`; `NOT_ALLOWED_VALUE` on `lines[0].quantity`; `OUT_OF_RANGE` on it; `OUT_OF_RANGE` on `lines[0]`; `201`; `201`; `REFERENCE_NOT_ALLOWED` | The assets themselves: TC-AST-004-02 (assets' tests, the real intake) | api |
| TC-PAY-003-46 | A supplier from abroad (E21, BR-SUP-022; slice T-SUP) | An active EXTERIOR supplier | Record an invoice of it | `422 PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` | No number taken, nothing posted | api |
| TC-PAY-003-47 | A supplier whose ISR is withheld at payment (BR-PAY-025; slice 14a) | An OPCIONAL_SIMPLIFICADO supplier in AUTO, one in MANUAL | Record an invoice of Q11 200.00 with IVA; read it with and without `isrDate` | `201`; `isr` has the mode, the base 1 000 000, the suggestion 50 000 and `withheld` 0; the base under Q2 500.00 suggests 0 | `isrDate` not a date answers `400` | api |
| TC-PAY-003-48 | The base is the amount without IVA (BR-PAY-025, a-75) | Three suppliers: with IVA credit, without it (GENERAL_12), without it (PEQUENO) | Record Q11 200.00 to each | The bases 1 000 000, 1 000 000 and 1 120 000 | | api |
| TC-PAY-003-49 | What BR-PAY-010 still refuses (E5) | NO_RESIDENTE; OPCIONAL_SIMPLIFICADO with NO_APLICA; UTILIDADES with AUTO; OPCIONAL_SIMPLIFICADO in AUTO paying its ISR directly | Record an invoice of each | The first three `422 PAY_WITHHOLDING_NOT_AVAILABLE`; the last `201` with no `isr` | No number taken on a refusal | api |
| TC-PAY-003-50 | The database keeps the mode and the base together and frozen | A recorded invoice with a mode | As the owner role, clear the mode, change the base, change the mode, set a base of 0 | Each refused | | api |
| TC-PAY-003-51 | An invoice with IDP posts it to the role `FUEL_IDP`, outside the IVA base (revision 17-rest stage 5, BR-TAX-030) | `FUEL_IDP` on the tests' 612010128 (V41; the demo's 612010161 is not in the chart the tests load) | A GASTO line of 40 300 on 612010129 with `idp` 4700; one of 10 000 without IVA credit with `idp` 1000; one with `idp` null; then the role moved to another account and both voided | `201` each; `200` | The first: total 45 000, base 35 982, IVA 4318, `idp` 4700, entry lines expense 35 982, 612010128 4700, IVA 4318, payables credit 45 000, the IDP line on the invoice's branch; the second: total 11 000, base 10 000, IVA 0; the third `idp` 0; the voids pass after the role moved | api |
| TC-PAY-003-52 | The IDP's refusals (E11, E2, E3) | No `FUEL_IDP` account | An invoice with `idp` 4700; one with `idp` 0; `idp` -1, 47.5 and "4700"; with the role on the tests' 612010128, an expense line on it | `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `FUEL_IDP`; `201`; `400` with `idp` `OUT_OF_RANGE`, `INVALID_FORMAT`, `INVALID_FORMAT`; `400` with `lines[0].accountId` `REFERENCE_NOT_ALLOWED` | A role's account is never an expense line's (BR-PAY-009) | api |
| TC-PAY-003-53 | The database keeps the IDP out of the lines and on the role's account | A recorded invoice with `idp` 4700 | As the owner role: its void with the IDP changed; a copy whose IDP breaks the total; a copy whose lines carry the IDP; the role moved to another account, then naming none, each with `supplier_invoice_posting_agrees` called | Each refused (the guard; `supplier_invoice_totals_ck`; the lines' sums; BR-TAX-030 twice); the function agrees as it stands | | api |
| TC-PAY-003-54 | An invoice with IDP on screen, and its column in the purchases book (slice 17-rest stage 5, BR-TAX-030) | The accountant of the first demo company; `FUEL_IDP` on the demo's provisional 612010161 (seed 070, a-66) | "Nueva factura": a GASTO line of Q1,120.00 with IVA credit, "IDP (combustibles)" 47.00; post; open "Libro de compras" | The form: lines Q1,120.00, base Q1,000.00, the IDP row Q47.00 and the invoice's total Q1,167.00; the preview's four lines, 612010161 debit 47.00 and the payables credit 1,167.00; the page: "Contabilizada", the IDP and the total with it; the book's row of the month with 47.00 under IDP and the summary's IDP | The invoice voided by the finance manager in `finally` | e2e |
| TC-PAY-003-55 | A non-FEL document with its support (revision 14b stage 2, BR-PAY-041) | An active GENERAL_12 supplier; a support confirmed for it by the recorder | Record `NOFEL` with `supportFileId`, no authorisation, `vatCredit` false | `201` | The invoice's `support` with its type, size and link, `reviewedBy` null; no IVA line in the entry; `support_file_id` stored; the audit event names the support | api |
| TC-PAY-003-56 | The non-FEL document's refusals (E2, E6, E22, E23) | Supports: of another supplier, of another person, released, cited by another invoice | `NOFEL` without `supportFileId`; with `vatCredit` true; with a `dteAuthorization`; with each support; a `FACT` with a `supportFileId`; an unknown `supportFileId` | `422 PAY_SUPPORT_REQUIRED`; `422 PAY_VAT_CREDIT_NOT_ALLOWED` with `dteType`; `400`; `422 PAY_SUPPORT_NOT_ALLOWED` with `SUPPLIER`, `OWNER`, `STATUS`, `STATUS`; `400` twice | Nothing saved | api |
| TC-PAY-003-57 | The database keeps the support with the invoice (BR-PAY-041) | A support of supplier S by A | As the application role: insert a `NOFEL` invoice without a support; with `vat_credit`; citing a file of another supplier, purpose or person; a `FACT` with a support; then change a recorded invoice's `support_file_id` | Each refused (`supplier_invoice_support_ck`, `supplier_invoice_nofel_ck`, `supplier_invoice_support_check`, the guard) | | api |
| TC-PAY-003-58 | "Registrar factura y pagar" (A6) | The seeded supplier; the treasurer (TESORERIA) | The treasurer chooses the supplier, the bank, the method and the reference; "Documento no FEL": the authorisation not offered, nor the order picker; a line with no IVA; posts without a support (refused on the page), then with a PDF; confirms | The invoice recorded and the payment prepared, pending approval, for the invoice's total | The payment's page opens; the invoice shows its support "por revisar" and "Marcar soporte revisado" disabled for its recorder. Which received DTEs are offered or shown excluded (an order open for invoicing, an asset supplier, a date after the payment's) and their prefill: the unit specs of `dteExclusion` and `dtePrefill` (`payment-rules.spec.ts`) | e2e |
| TC-PAY-003-59 | An invoice applies an advance, the least of its total and the balance (revision 14c-1 stage b, BR-PAY-032) | An advance of 500 000 paid | An invoice of 300 000 naming it; another of 400 000; a payment of 200 001, then 200 000, of the second; `GET` the advance | `201` each; `422 PAY_AMOUNT_ABOVE_BALANCE`; `201` | The first: `payable` 0, no payables line, the advance credited 300 000 on the branch; the second: payables 200 000 first, advance 200 000; C-004 grows by 200 000 only; only the second is open; the advance's `applied` 500 000, balance 0, both invoices listed; the audit's `advanceApplied`; no drift | api |
| TC-PAY-003-60 | The open advance's confirmation and the advance's refusals (E2, E3, E24, E25) | A paid advance; others of another supplier, branch, order, unpaid, consumed | No advance; `independentOfAdvance` false, then true; both fields; a random advance; each refused advance; an invoice dated before the advance | `422 PAY_ADVANCE_CONFIRMATION_REQUIRED` with the advances; again; `201` with `independentOfAdvance` true; `400` `NOT_ALLOWED_VALUE`; `400` `REFERENCE_NOT_FOUND`; reasons `SUPPLIER`, `BRANCH`, `ORDER`, `DATE`, `BALANCE`; `409 PAY_ADVANCE_STATUS_INVALID` `PENDIENTE_PAGO` | Nothing saved on a refusal | api |
| TC-PAY-003-61 | The ISR withheld whole at the application (BR-PAY-046) | A supplier withheld `AUTO`; its advance of 500 000 | An invoice of 1 120 000 with IVA naming it; the withholdings' list; a payment of the rest | `201`; `200`; `201` | `payable` 620 000, `advance.isr` 50 000, `isr.suggested` 0, `isr.withheld` 50 000; entry: expense, IVA, payables 620 000, advance Cr 500 000, advance Dr 50 000, `ISR_WITHHELD` Cr 50 000, total 1 170 000; one withholding `SUPPLIER_INVOICE` `PENDIENTE_SAT` dated the invoice's; the advance's balance and `isrToRecover` 50 000; the list's `sourceType` and no payment; an ISR typed on the payment's line refused (`400` `OUT_OF_RANGE` on `lines[0].isrAmount`, the suggestion being 0); the payment's ISR 0 | api |
| TC-PAY-003-64 | A supplier in mode `MANUAL` (BR-PAY-046) | A supplier withheld `MANUAL`, verified; its advance of 500 000 | An invoice of 1 120 000 with IVA naming it; a payment of the rest | `201`; `201` | `advance.isr` 50 000 (the suggestion, whatever the mode), `isr.suggested` 0; the withholding's amount and suggestion 50 000; the payment's ISR 0; no drift | api |
| TC-PAY-003-65 | The advance panel applies an open advance on screen (E24, BR-PAY-032; slice 14c-1 stage d) | An advance of 150 000 to the seeded supplier, paid | The accountant picks the supplier on "Nueva factura", one expense line of 112 000, "Aplicar anticipo" | The invoice posts applying 112 000 | The panel names the advance with nothing chosen; "Se aplican Q 1,120.00"; the preview has no payables line; the confirmation names the advance; the advance's page shows 112 000 applied, 38 000 of balance and the invoice | e2e |
| TC-PAY-003-66 | Independent of the open advance on screen (E24, N-13 a; slice 14c-1 stage d) | An advance of 150 000 to the seeded supplier, paid | The accountant's invoice of 56 000 posted with nothing chosen; then "Independiente del anticipo" | The form refuses before confirming; then the invoice posts whole to the payables | "Elija si la factura aplica un anticipo..."; no confirmation; the preview credits 211010101; the invoice's page "Independiente del anticipo del proveedor", balance Q 560.00; the advance keeps 1,500.00 and names no invoice | e2e |
| TC-PAY-003-90 | A file's document: merchandise waits for the DUCA (slice 16c) | A file, a stored rate | A cost, then merchandise, then merchandise of a product outside the file | The cost `201`; `422 PUR_IMPORT_RATE_MISSING`; after the DUCA `201`; `400` on `lines[0].productId` | The invoice carries `importFileId`; the DUCA is not voided (`PUR_DUCA_IN_USE`) | api |
| TC-PAY-003-91 | A file of another supplier or not open (slice 16c) | A file of another supplier from abroad; a cancelled file | Record an import document of each | `400` `REFERENCE_NOT_ALLOWED` on `importFileId`; `409 PUR_IMPORT_STATUS_INVALID` | — | api |
| TC-PAY-003-92 | A cost after the close, all the stock on hand (slice 16e-a, BR-PUR-024) | A `CERRADO` file of one line (10 units, its stock on hand), the role `COST_OF_SALES` | A freight cost of US$ 25 | `201`; the split row has the whole share in stock; the entry debits the inventory account and credits the payables; one `COSTO_POSTERIOR` movement of the share, no quantity | The average cost rises; the close's version, entry and figures are unchanged; the rubro totals do not count it | api |
| TC-PAY-003-93 | A cost after the close, part of the stock sold (slice 16e-a) | The same, with 4 of the 10 units transferred out | The same cost | `201`; the stock part is the share times 6/10 half up, the rest is the sold part; one debit to the inventory account, one to `COST_OF_SALES`, the credit | The movement carries the stock part only | api |
| TC-PAY-003-94 | A cost after the close, no stock left (slice 16e-a) | The same, all 10 units transferred out | The same cost | `201`; the whole share is the sold part, one debit to `COST_OF_SALES`; no movement; its void reverses the entry alone | The ledger and the payables agree | api |
| TC-PAY-003-100 | An import advance applied by the invoices of its file; the file closes and the cost account nets to zero (slice 16f-a) | A file with its DUCA, a paid import advance of 500000 attached | A freight document (19125) and the merchandise (765000) each naming the advance; the close | `201` each, applied 19125 then 480875, payable 0 then 284125; the control counts 500000; the close is approved | The cost account's posted lines net to 0; the advance's balance 0 | api |
| TC-PAY-003-104 | A local supplier's quetzal cost on a file: counted, spread at the close, the account nets to zero (slice 16f-b) | A file with its DUCA, a dollar merchandise document, a local customs agent's document of Q1,120.00 with IVA | Record the agent's document; request and approve the close | `201`; Dr import cost account 100000, Dr IVA credit 12000, Cr payables 112000; the rubro bills 100000 and the control's costs are 150000 with the DAI; the line's landed total is 915000; the account nets to 0; a later quetzal document is `409 PUR_IMPORT_STATUS_INVALID` | No drift | api |
| TC-PAY-003-105 | A quetzal document of a file is a local supplier's cost only (slice 16f-b) | An open file | An import line with no file; merchandise in quetzales; one naming an advance; the file's own supplier's quetzal document | `400 VALIDATION_FAILED`; `400`; `422 PAY_ADVANCE_NOT_ALLOWED`; `422 PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` | Nothing recorded | api |
| TC-PAY-003-106 | The database keeps a quetzal document of a file a local supplier's cost (slice 16f-b) | A recorded quetzal document | Owner SQL: it turned a late cost, of the file's own supplier, a line turned merchandise; a line's base changed after the close | `supplier_invoice_import_file_ck`; `supplier_invoice_import_agrees` (both clauses); `import_file_close_agrees` | — | db |
| TC-PAY-003-101 | An advance not attached, not an import's, or on a closed file is not applied (slice 16f-a) | A file, a paid import advance, a paid supplier advance | A document naming the unattached advance, the supplier's advance, a detached one; an invoice of no file naming the import advance | `422 PAY_ADVANCE_NOT_ALLOWED` each | The advance keeps its balance | api |
| TC-PAY-003-102 | A role pointed elsewhere since the advance was paid refuses the application (slice 16f-a) | A paid, attached import advance; the role `ADVANCES` moved to another account | A file document naming the advance | `422 PAY_ADVANCE_NOT_ALLOWED` `reason` `ACCOUNT` | The advance keeps its balance | api |
| TC-PAY-003-103 | The database keeps an import advance's application (slice 16f-a) | An applied advance | Owner SQL: a file invoice losing its file or turning late, the attachment deleted or the advance turned PROVEEDOR, an import line's base changed, an application changed, a detached advance | `supplier_invoice_foreign_ck`; `advance_agrees`; `supplier_invoice_entry_agrees`; `supplier_invoice_posting_agrees` | — | db |
| TC-PAY-003-96 | A closed file refuses merchandise and another branch (slice 16e-a) | A `CERRADO` file | A document with a `MERCADERIA` line; a cost at another branch | `409 PUR_IMPORT_STATUS_INVALID`; `400 VALIDATION_FAILED` `REFERENCE_NOT_ALLOWED` on `branchId` | Nothing recorded | api |
| TC-PUR-024-90 | The database proves a cost after the close again (BR-PUR-024) | A late cost with part of its stock sold | As the owner: change, delete or add rows of the split, a movement that is not one of its split, a late cost with no stock on hand, a movement with a quantity or no value, an undo after the stock moved | Each refused by its own text | The split, the entry and the movements agree | api |
| TC-PAY-003-97 | A cost after the close of two lines spreads by base and splits half up (slice 16e-a) | A `CERRADO` file of two products with unequal bases; part of each product's stock moved out | A cost of US$ 25 | `201`; each share is the BR-PUR-020 allocation (as `ImportControlPanel.allocate`), each stock part the half-up of the share by the lesser of the stock and the quantity brought over that quantity; the entry's debits and credit equal the cost | The database's recomputation agrees; the void reverses it | api |
| TC-PAY-003-98 | The cost of sales line carries the invoice's dimensions (slice 16e-a) | `COST_OF_SALES` requires a cost centre and a business line; part of the stock sold | The cost without them; then with them | `422 JRN_LINE_DIMENSION_REQUIRED`; `201`, the line carrying both | — | api |
| TC-PUR-024-91 | The database refuses a split row that is not its file's, a late flag changed and an undo with nothing to undo (BR-PUR-024) | A late cost | As the owner: a row written again with another on-hand, product or file; the flag changed or its file cleared; a row missing; a voided document with no undo; another branch; an undo of a document with no late cost | Each refused by its own text | — | api |
| TC-PAY-003-80 | A supplier from abroad's import document posts in quetzales at the stored rate (revision 16b, BR-PUR-016, BR-PUR-022) | An `EXTERIOR` supplier with its foreign tax id; a NOFEL support; the rate 7.65 of the invoice date, and in another case of 3 days before | A USD document of a goods line and a freight line, then another dated 3 days after the rate | `201`; the second one at the earlier rate | each line's amount = round(USD cents x rate), the total their sum, `rate`, `rateDate`, `amountForeign` kept; the entry debits the role `ADVANCES` and credits `SUPPLIERS_FOREIGN`; no stock movement; `supplierNit` is the tax id abroad | api |
| TC-PAY-003-81 | The refusals of a foreign document (E2, E5 lifted, E21, E27) | A local supplier; a foreign one; no rate stored | `USD` for a local supplier; an import line in a GTQ document; `FACT` for a foreign one; a GTQ document for a foreign one; a goods line of a cost rubro with a product; a document with no stored rate within 7 days; an advance on an import line | `400 VALIDATION_FAILED` with field errors; `422 PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE`; `422 PAY_RATE_MISSING` with `date`; `422 PAY_ADVANCE_NOT_ALLOWED` | nothing stored, no number taken | api |
| TC-PAY-003-82 | The rate is voided only while no posted invoice converted at it (UC-INT-018 E5) | A posted USD invoice at a rate | Another person voids the rate; the invoice is voided; the rate is voided again | `409 INT_RATE_IN_USE` with `document`; then `200` | the invoice keeps its rate after the void | api |
| TC-PAY-003-83 | The database keeps a foreign invoice (BR-PUR-022) | A posted USD invoice | As the owner: a USD invoice with no rate, with an IVA credit, a GTQ line on it, a line with a rate that is not the invoice's, an import line with a product on a cost rubro, a void of the rate it cites | Each refused | `supplier_invoice_foreign_ck`, `supplier_invoice_line_import_ck`, `supplier_invoice_lines_agree`, `exchange_rate_foreign_invoice_tg` | api |
| TC-PAY-003-95 | A debit note cites a posted invoice of the supplier (E28, slice 14d-1) | A posted invoice with an expense line | An `NDEB` with the invoice cited; without `citedInvoiceId`; citing another supplier's, a voided invoice, an inventory line, an order; `citedInvoiceId` on a `FACT` | `201`; `400 VALIDATION_FAILED`; `422 PAY_CITED_INVOICE_INVALID` | The debit note posts and is paid as any invoice; the cited invoice cannot be voided while it lives | api |
| TC-PAY-003-63 | No ISR withheld at the application without the verified fiscal profile (E26) | A supplier withheld `AUTO`, its fiscal profile not verified; its paid advance | An invoice of 1 120 000 with IVA naming it | `422 PAY_SUPPLIER_FISCAL_NOT_VERIFIED` | No invoice; the advance's balance unchanged | api |
| TC-PAY-003-62 | The database keeps the application | Two posted invoices applying one advance of 500 000 (300 000 whole, 200 000 of 400 000); an ISR supplier's invoice withholding at the application | As the owner role: change the applied part (guard on); with the BEFORE guards off, each at a time: an ISR on an invoice with no mode; the applied part off the payables line; the advance's branch; its kind; an application that takes it below 0; the withholding's line; the withholding annulled while its invoice is posted; the 400 000 invoice posted again after the other gave back 100 000; the advance's account moved; the advance unpaid with its payment's line moved away; an ISR suggested on the line of a payment of an applied invoice | Refused by `supplier_invoice_guard`, `supplier_invoice_advance_ck`, `supplier_invoice_entry_agrees` (the first credit), `advance_agrees` (branch, kind, balance), `isr_withholding_invoice_source_ck`, `supplier_invoice_entry_agrees` (the withholding), each with its own text: `supplier_invoice_advance_applies` ("it applies 200000 of an advance that held 300000"), `supplier_invoice_entry_agrees` (the advance's and the ISR's lines), `advance_agrees` ("so it stays paid"), `supplier_invoice_payments_hold` (W3: "its payment withholds none") | Nothing changed; no drift | api |


### UC-PAY-004: Void a supplier invoice

**Revised by slice 14d-1 (E19):** an invoice a live credit note (UC-PAY-050) or a live debit note (UC-PAY-003 `NDEB`) cites is not voided: `409` `PAY_CREDIT_NOTE_IN_USE` with `params.note` the first note's number, read after the supplier's lock; the note is voided first. Its payable part is `total - advance - credit notes` (BR-PAY-049) wherever the payables, the aging, the statements and the cash-flow projection read it.

**Goal:** A person other than the one who records invoices cancels one recorded by mistake, without erasing it.

**Description:** Voids a `CONTABILIZADA` invoice with a reason, while nothing is paid on it and, for each of its inventory lines, no movement of another document followed its stock entry, a later supplier invoice whose stock there is all undone aside, and since 2026-11-25 a later voided sale too (BR-PAY-011, BR-INV-012 as widened). In one transaction: reverses its entry through `ledger.api.Postings.voidFor` (BR-JRN-014), dated like the entry, so a closed period refuses the void (BR-JRN-005); takes its stock out with `ANULACION_COMPRA` movements of exactly the quantity and value it put in, dated the void's business date (BR-INV-012, BR-INV-009); gives the order it bills its quantities back, so the order becomes `FACTURADA_PARCIAL` or `APROBADA` (BR-PUR-004); lowers the supplier's balance by its total. The invoice stays listed as `ANULADA` with its number (BR-NUM-002); its DTE can be recorded again (BR-PAY-002). **6c-2 (built; finding L2 of the security review of 6c-1):** "nothing is paid" becomes real: an invoice with a posted payment answers `PAY_INVOICE_PAID` (E4) and one with a payment pending approval `PAY_INVOICE_PAYMENT_PENDING` (E12), both read under the invoice's lock, which every payment writer takes first, and refused again by the database at commit; a payment voided first frees it (UC-PAY-010). Tested under UC-PAY-008 (TC-PAY-008-15) and UC-PAY-010 (TC-PAY-010-03).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular factura" on the invoice's page, writes the reason and confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.void`. The user did not record the invoice (BR-APR-007). The invoice is `CONTABILIZADA`, unpaid (6c-2: no posted and no pending payment applies to it), and its stock not moved since. The period of its date is open.

**Postconditions (Success):** The invoice `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); an `ANULACION_COMPRA` movement per inventory line; the order's status back (its `version` one higher); `supplier_balance` lowered by the total; an `audit_event` `supplier_invoice.void` (INFO) with the number, the reason, the reversal's number and the order's new status, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Revision 12c (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-004 as revised):** the order a voided invoice bills takes its status from what its posted invoices still bill: `APROBADA` when none, `FACTURADA` when every line's posted quantity reaches its quantity (an authorised excess elsewhere may cover it), else `FACTURADA_PARCIAL` (TC-PAY-012-01, TC-PAY-012-02). The stock exit and the entry's reversal are unchanged; an invoice posted at its authorisation is voided as any other.

**Revision 19a stage 2 (the 19 list approved by the user 2026-12-07; BR-AST-013, widening BR-PAY-011):** after the supplier's lock, the invoice's live assets are locked `FOR NO KEY UPDATE` in id order (`purchasing.api.FixedAssetIntake.checkVoid`), and after the entry's void they are set `ANULADO` with the invoice's reason, the voider and the time, one `audit_event` `fixed_asset.void` (WARNING) each (`FixedAssetIntake.voided`), pending and completed alike (UC-AST-004's TC-AST-004-04). Since stage 4 (built 2026-12-08) `checkVoid` refuses while one of them has a live depreciation (`409 AST_ASSET_DEPRECIATED`, E14); its runs are voided first (UC-AST-009). Since slice 19b stage 1 (built 2026-12-08) it also refuses while a movement of one of them waits (`409 AST_MOVEMENT_PENDING`, E16); the movement is decided first (UC-AST-013, UC-AST-014). An invoice without asset lines voids as before.

**Revision 16e-a (2026-12-12; BR-PUR-024, provisional on a-65):** the void of a cost after an import file's close (an invoice with `late_cost`) is allowed on the closed file: after the entry's void, each `COSTO_POSTERIOR` movement of the document is undone by an `ANULACION_COSTO_POSTERIOR` at its own value on the void's date, only while the stock stands as that movement left it and no other document moved the product at the branch since (else `409 PAY_STOCK_MOVED`, E4, with `line` 1 and the product's code, nothing written). A cost with no part in stock has no movement and voids with its entry alone. Tested by TC-PAY-004-90, TC-PAY-004-91.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-046, BR-PAY-028's stance):** an invoice applying an advance gives the application back with its void: after the supplier's lock the advance is locked `FOR NO KEY UPDATE`, and when giving its application back would leave the advance below 0 (the ISR to recover it added already applied by a later invoice) the void is refused (E18); then the invoice's withholding (source `SUPPLIER_INVOICE`) `FOR NO KEY UPDATE`; while a payment to SAT holds it (`EN_PAGO_SAT` or `PAGADA_SAT`) the void is refused (E15), else it turns `ANULADA`. The entry's reversal mirrors the advance's lines, the advance's balance comes back by the applied part less the ISR, and C-004 falls by the payable part only (E4 counts the payments of that part). The audit event adds `advanceReleased` (the applied part, when above 0). Tested by TC-PAY-004-23..25.

**Rules:** BR-PAY-011, BR-PUR-004, BR-INV-009, BR-INV-012, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-APR-007, BR-AST-013, BR-PAY-032, BR-PAY-046, BR-PAY-028

**Prototype:** none: the prototype voids no purchase document (inventory section 8). The sale's void (`anularVenta` L1018) is its one document that reverses its entries.

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order (when it bills one) → the supplier → (14c-1) the advance it applies → the invoice's assets in id order (since slice 19a stage 2) → (14c-1) its withholding → `Postings.voidFor` → the stock exits in product id order ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular factura"; the dialog names the invoice and its entry, says the entry will be reversed, the stock taken out and the order's quantities given back, and that the invoice stays visible as annulled; asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the invoice `FOR NO KEY UPDATE` where the id matches; checks the user did not record it (E13), that it is `CONTABILIZADA`, then the version, then that its balance equals its total (6c-2: no posted payment applies to it, E4) and that no payment pending approval applies to it (E12), reading `supplier_payment_line` under the invoice's lock; when it bills an order, locks the order; locks the supplier (`Suppliers.lock`); reverses the entry through `Postings.voidFor(SUPPLIER_INVOICE, id, reason)` (the period shared and open, the next `RV` number, the reversal on the entry's date, UC-JRN-004 step 5); takes the stock out through `StockEntries.purchaseVoid`, which locks the products in id order, checks for each product that no movement of another document follows the invoice's first `COMPRA` movement at the branch (a movement of a supplier invoice with as many `ANULACION_COMPRA` as `COMPRA` movements of the product at the branch does not count), and inserts, in the reverse order of the entries, an `ANULACION_COMPRA` per inventory line dated today's business date with the quantity and value of its `COMPRA`; sets the invoice `ANULADA` with the reason, who and when, raising its version (the balance trigger lowers `supplier_balance`); sets the order's status from the new sums (`FACTURADA_PARCIAL` when some quantity is still billed, else `APROBADA`); inserts the `audit_event` |
| 5 | System | Answers `200` with the invoice and the new `ETag` |
| 6 | Web | Shows "Se anuló la factura." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.void` |
| 2 | Web | A user without it sees no "Anular factura" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Already voided** (at Step 4) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice is `ANULADA`, also when two voids run at once and the other got there first. Answers `409` with `params.status`; nothing changes. Since slice 12c stage 3 (BR-PAY-011 as revised) also for an invoice that never posted: `PENDIENTE_AUTORIZACION`, `DIFERENCIA_RECHAZADA` or `DESCARTADA` (a waiting invoice is discarded, UC-PAY-015; TC-PAY-012-06) |

**E4: Paid** (at Step 4) [api] `PAY_INVOICE_PAID` (BR-PAY-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its balance is below its total: a posted payment applies to it. Answers `409` with `params.balance` and `params.total`; nothing changes. Reachable since increment 6c-2, tested by TC-PAY-010-03 |
| 2 | Web | Says the invoice has payments applied, which must be voided first (UC-PAY-010); "Anular factura" is not offered while the balance is below the total |

**E5: Its stock has moved since** (at Step 4) `PAY_STOCK_MOVED` (BR-PAY-011, BR-INV-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | For an inventory line, a movement of another document (a transfer, a later purchase still recorded, a live sale, an opening, or, designed with slice 17-adj, a stock adjustment's) follows the invoice's stock entry of that product at the branch. A later supplier invoice whose stock of the product at the branch is all taken out (voided first) does not count (BR-INV-012 as revised by the user on 2026-11-23), nor, since 2026-11-25, a later sale whose stock there is all returned (voided or rejected: BR-INV-012 as widened by the user; TC-PAY-004-12). As the trigger does, the exits must also meet the stock exactly as each `COMPRA` left it: a sale fully returned whose `VENTA` came before the `COMPRA` and its `ANULACION_VENTA` after leaves the stock above that, so it blocks too, with this code and never a `500` (security review 2026-11-25, L1; TC-PAY-004-13). Answers `409` with `params.line` (1-based, the first such line) and `params.product` (code); nothing changes |
| 2 | Web | Says the product has moved since the invoice was recorded (a later purchase still recorded, a transfer or another movement), so the invoice cannot be voided; a later purchase can be voided first; otherwise a correction waits for the adjustments of increment 6 or a supplier credit note |

**E6: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005, BR-PAY-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the invoice's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Says the period is closed |

**E7: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E8: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the invoice is still `CONTABILIZADA`. Answers `412` with `params.current` |
| 2 | Web | Reloads the invoice |

**E9: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E10: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of the order, the supplier or a product, holds it past the lock timeout: `503` with `Retry-After`; nothing changes |

**E11: The stock refuses the date** (at Step 4) [api] `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009), decided with the build of 6c-1

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No other document moved the product, but its last movement at the branch is dated after today (a data fix or a clock moved back), so today's exit would break the sequence. `StockEntries` answers under the product's lock, never the trigger: `409` with `params.product` (code) and `params.lastDate`; nothing changes |

**E12: A payment pending approval applies to it** (at Step 4) [api] `PAY_INVOICE_PAYMENT_PENDING` (BR-PAY-011), built with increment 6c-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A payment `PENDIENTE_APROBACION` names the invoice (it holds part of its balance, BR-PAY-013). Answers `409` with `params.payment` (the payment's number); nothing changes. The payment is rejected first (UC-PAY-011), then the invoice can be voided. Tested by TC-PAY-008-15 |
| 2 | Web | Says which payment is pending, with a link to it for a user with `payment.read` |

**E13: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded the invoice (`created_by`), administrator included. Answers `422` with `params.document` `SUPPLIER_INVOICE`; nothing changes. The database refuses it too (`supplier_invoice_guard: `voided_by` equal to `created_by``) |
| 2 | Web | For its recorder, the invoice's page shows "Anular factura" disabled with "Usted registró esta factura: debe anularla otra persona." (UC-PAY-002) |

**E14: An asset of the invoice has a live depreciation** (at Step 4, under the assets' locks) `AST_ASSET_DEPRECIATED` (BR-AST-013; slice 19a stage 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One of the invoice's live assets has a live depreciation: `409` with `params.code` the first such asset's code; nothing changes. The runs that depreciated it are voided first (UC-AST-009), latest month first |

**E16: A movement of one of the invoice's assets waits** (at Step 4, under the assets' locks, after E14) `AST_MOVEMENT_PENDING` (BR-AST-013; slice 19b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One of the invoice's live assets has a `PENDIENTE` movement (UC-AST-011), or (slice 19c) an approved authorisation of its sale in force today: `409` with `params.movementId` and `params.code` (the first by code); nothing changes. The movement is approved or rejected first (an authorisation is cancelled, UC-AST-016, or lapses). The database refuses the assets' void too (`fixed_asset_guard`; one in force on the void's date since `V20261210100000`) |

**E17: One of the invoice's assets is written off** (at Step 4, under the assets' locks, after E16) `AST_ASSET_DISPOSED` (BR-AST-013; slice 19b stage 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One of the invoice's assets is `BAJA` (UC-AST-013): `409` with `params.code` (the first by code); nothing changes. Its write-off is voided first (UC-AST-015). The database refuses the assets' void too (`fixed_asset_guard`) |

**E15: Its withholding is in a payment to SAT** (after the advance's lock) `PAY_ISR_WITHHELD_PAID` (BR-PAY-046, BR-PAY-028) (slice 14c-1 stage b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ISR withheld at the application is `EN_PAGO_SAT` or `PAGADA_SAT`: `409` with `params.satPayment` (its number) and `params.status`; nothing changes. The payment to SAT is rejected or voided first (UC-PAY-022, UC-PAY-023) |

**E18: Its ISR to recover is already applied or refunded** (under the advance's lock, before E15) `PAY_ADVANCE_IN_USE` (BR-PAY-032, BR-PAY-045, BR-PAY-031) (slice 14c-1 stages b and c)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The advance's balance less the ISR the invoice withheld plus what it applied is below 0 (a later invoice applies the ISR to recover this one left on it, or since stage c a refund returned it, UC-PAY-033): `409` with `params.advance` and `params.document` (a live refund of the advance, its `RAN` number, the first by number; else another posted invoice applying it, the first by number); nothing changes. That refund (UC-PAY-034, TC-PAY-033-03) or invoice is voided first; the database refuses the advance below 0 too (`advance_agrees`) |

**E19: A live credit note or debit note cites the invoice** (after the supplier's lock, slice 14d-1) `PAY_CREDIT_NOTE_IN_USE` (409) with `params.note` (the first note's number) (BR-PAY-049, BR-PAY-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A credit note (UC-PAY-050) `CONTABILIZADA` or a debit note (UC-PAY-003 `NDEB`) not voided cites the invoice, read under the supplier's lock: `409`; nothing changes. The note is voided first (UC-PAY-053); the database refuses the void too (`supplier_invoice_notes_hold`, TC-PAY-004-30) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: A direct invoice of expenses** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With no order and no inventory line, only the entry, the balance and the invoice change |

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version makes a repeat harmless. Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se registró con la serie equivocada; se vuelve a registrar." }
```

**Sample Response** `200`, `ETag: "2"`: the invoice with `"status": "ANULADA"`, `balance` 0, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED` and `reversal` `{ "number": "RV-2026-000007" }`.

**Error codes:** `PAY_INVOICE_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `AST_ASSET_DEPRECIATED` (409, slice 19a stage 4), `AST_MOVEMENT_PENDING` (409, slice 19b), `AST_ASSET_DISPOSED` (409, slice 19b stage 2), `PAY_ISR_WITHHELD_PAID` (409, slice 14c-1), `PAY_ADVANCE_IN_USE` (409, slice 14c-1), `PAY_INVOICE_PAID` (409), `PAY_INVOICE_PAYMENT_PENDING` (409, 6c-2), `PAY_STOCK_MOVED` (409), `JRN_PERIOD_CLOSED` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-004-01 | Void on screen | An invoice the spec records as the accountant billing all of an approved order, with an inventory line; the finance manager | "Anular factura", a reason, confirm | The notice; the page reads "Anulada" with the reason and the reversal's number | The order's page reads "Aprobada" again; the product's stock is back; the accountant sees no "Anular factura" | e2e |
| TC-PAY-004-02 | Void reverses everything | An order of two lines billed by two invoices (the order `FACTURADA`), the second with an inventory line | Void the second, then the first | `200`, `ETag: "2"` each | The second's entry `VOIDED` with a reversal `RV` on its date whose lines mirror it; an `ANULACION_COMPRA` dated today of the `COMPRA`'s quantity and value, shown in the kardex (UC-INV-003) with the CMP number (the book is TC-PAY-003-90); the stock and value at the branch as before the invoice; the order `FACTURADA_PARCIAL`, then `APROBADA`; `supplier_balance` down by each total; `invoicedQuantity` back to 0 (UC-PUR-002) | api |
| TC-PAY-004-03 | Two lines of one product | An invoice with two lines of product P at its branch (quantities 2 000 and 3 000 at different prices) | Void it | `200` | Two `ANULACION_COMPRA` movements, the line entered last taken out first, each of its own `COMPRA`'s quantity and value; P's stock and value as before the invoice | api |
| TC-PAY-004-04 | Its stock has moved since | An invoice with lines of P and Q; then a transfer of P out of the branch, authorised | Void it; then void another invoice of Q whose movement is still the last | `409 PAY_STOCK_MOVED` with `line` 1 and `product` P's code; `200` | Nothing changed by the refusal: entry `POSTED`, no movement, balance and order as they were | api |
| TC-PAY-004-05 | Closed period, already voided, two at once | An invoice in a closed period; a voided invoice; an invoice voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (no number taken); `409 PAY_INVOICE_STATUS_INVALID` with `status` `ANULADA`; one `200` and one `409 PAY_INVOICE_STATUS_INVALID` or `412` | One reversal and one set of stock exits only | api |
| TC-PAY-004-06 | Body and versions | An invoice at version 1 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "2"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Invoice unchanged | api |
| TC-PAY-004-07 | Audit event | An invoice billing an order | Void it | `200` | One `audit_event` `supplier_invoice.void` INFO with `number`, the reason, the reversal's number and the order's new status; `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-PAY-004-08 | Tenant isolation and no permission | An invoice of tenant A | `POST` as a user of B with `supplier_invoice.void`; as the accountant (`supplier_invoice.post` only) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `supplier_invoice.void` | Nothing changes | api |
| TC-PAY-004-09 | A void and a transfer of its product at once | An invoice with an inventory line of P; a pending transfer of P out of the branch | The void and the transfer's authorisation together | Either the void and then the transfer (from the stock before the invoice, or `INV_INSUFFICIENT_STOCK`), or the transfer and then `409 PAY_STOCK_MOVED` | No deadlock; never both a stock exit of the invoice and a later transfer movement before it | api |
| TC-PAY-004-10 | A voided DTE is recorded again; an expense invoice | A direct invoice of one expense line, voided | Record its series and number again (UC-PAY-003) | `201` | The void moved no stock and changed no order (A2); the new invoice has a new number; the voided one keeps its own | api |
| TC-PAY-004-11 | A later purchase undone first no longer blocks | Invoices A (1 000 of P) and then B (2 000 of P) at one branch; later A2 (1 000 of P), B2 (2 000 of P) voided, then a transfer of 500 of P out of the branch, authorised; an invoice A3 of product Q followed by an opening of Q (owner) dated today | Void A while B is recorded; void B, then A; void A2; void A3 | `409 PAY_STOCK_MOVED` with `line` 1; `200` twice; `409 PAY_STOCK_MOVED`; `409 PAY_STOCK_MOVED` (an opening still blocks, never a `500`) | No exit written by a refusal; after both voids P's stock and value at the branch are 0 and A has its `COMPRA` and `ANULACION_COMPRA`; A2 stays `CONTABILIZADA` | api |
| TC-PAY-004-12 | A voided sale after the purchase does not block its void, a live sale does (BR-INV-012 as widened 2026-11-25) | Invoice A (2 000 of P) at a branch with opening stock; a sale of 1 000 of P after it, voided (UC-SAL-004); then invoice B (2 000 of P) and a live sale of 1 000 of P after it | Void A; void B | `200`; `409 PAY_STOCK_MOVED` | After A's void the stock and its value are as before A; the sale's `VENTA` and `ANULACION_VENTA` stay in the kardex. The test lives in `integrations`, which can issue and void a sale (a `purchasing` test cannot) | api |
| TC-PAY-004-14 | The recorder cannot void it (E13, BR-APR-007) | An invoice recorded by a person holding `supplier_invoice.post` and `supplier_invoice.void` | The recorder voids it; then the finance manager | `422 JRN_VOID_BY_AUTHOR` with `document` `SUPPLIER_INVOICE`; then `200` | After the refusal the invoice `CONTABILIZADA` at version 1, `supplier_balance` unchanged, no reversal, no `supplier_invoice.void` | api |
| TC-PAY-004-15 | The database refuses the recorder's void (BR-APR-007) | A recorded invoice | As the owner role, the void's `UPDATE` (`ANULADA`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `supplier_invoice_guard` | api |
| TC-PAY-004-13 | A voided sale that straddles the purchase blocks its void with the code (2026-11-25) | Opening stock of P at a branch; a sale of 1 000 of P; then invoice A (2 000 of P); then the sale voided (UC-SAL-004), its `ANULACION_VENTA` after A's `COMPRA` | Void A | `409 PAY_STOCK_MOVED` with `line` 1, never a `500` (the trigger's balance check, repeated by the application) | No exit written; A stays `CONTABILIZADA`; the stock as before the void. In `integrations` with TC-PAY-004-12 | api |
| TC-PAY-004-16 | A void mirrors the item's accounts and business line (revision 12b) | An invoice whose inventory line posted on its class's 113020101 with BL1; then the class names neither | Void it | `200`; the reversal's first line credits 113020101 with BL1, the amount debited | The product stays fixed on 113020101 | api |
| TC-PAY-004-17 | The invoice's assets (revision 19a stage 2, BR-AST-013) | An invoice with an asset line of two units, one asset completed | Void it as the finance user | `200`; both assets `ANULADO` with the invoice's reason | Covered by TC-AST-004-04 (assets' tests, the real intake) | api |
| TC-PAY-004-18 | An asset with a live depreciation (E14, slice 19a stage 4) | An invoice whose asset was completed and depreciated for June | Void it; void June's run (another person); void it again | `409 AST_ASSET_DEPRECIATED` with the asset's code; `200`; `200`, the asset `ANULADO` | Covered by TC-AST-004-07 (assets' tests, the real intake) | api |
| TC-PAY-004-19 | An asset with a movement waiting (E16, slice 19b) | An invoice whose asset was completed and its transfer requested | Void it; reject the transfer (another person); void it again | `409 AST_MOVEMENT_PENDING` with the movement's id and code; `200`; `200`, the asset `ANULADO` | Covered by TC-AST-004-10 (assets' tests, the real intake) | api |
| TC-PAY-004-20 | An asset written off (E17, slice 19b stage 2) | An invoice whose asset was completed from July and written off | Void it | `409 AST_ASSET_DISPOSED` with the asset's code | The invoice `CONTABILIZADA`; tested in `assets` (`AssetWriteOffApiTest`) | api |
| TC-PAY-004-21 | An asset with an authorisation of its sale in force (E16, slice 19c) | An invoice whose asset was completed from July and has an approved sale authorisation in force | Void the invoice | `409 AST_MOVEMENT_PENDING` with the authorisation's id | Nothing changes | api |
| TC-PAY-004-22 | An asset sold (E17, slice 19c) | The same asset sold on a sale (`FixedAssetSales.sold`) | Void the invoice; void the sale (`voided`), then the invoice | `409 AST_ASSET_DISPOSED` with the asset's code; then `200` | | api |
| TC-PAY-004-23 | The void gives the application back (revision 14c-1 stage b) | An invoice of 1 120 000 applying an advance of 500 000 with ISR 50 000 | Void it; a new invoice of 100 000 naming the advance | `200`; `201` applying 100 000 | The advance's balance 500 000 again; C-004 down by 620 000; the withholding `ANULADA`; the audit's `advanceReleased`; no drift | api |
| TC-PAY-004-24 | No void while its withholding is in a payment to SAT (E15) | That invoice; a payment to SAT of the month prepared | Void it | `409 PAY_ISR_WITHHELD_PAID` with the payment's number and `EN_PAGO_SAT` | Still `CONTABILIZADA`; the advance's balance 50 000 | api |
| TC-PAY-004-25 | No void that would leave the advance below 0 (E18) | An advance of 10 000; invoice A of 1 120 000 applying it and withholding 50 000; invoice B of 56 000 applying those 50 000 | Void A; void B, then A | `409 PAY_ADVANCE_IN_USE` naming B; `200`, `200` | A still posted while refused; the advance back to 10 000; no drift | api |

### UC-PAY-005: See the payables aged by supplier

**Revised by slice 14d-2 (BR-PAY-051):** an approved `ABONO` regularisation note, live at the date, is an open document of its supplier (aged from its own date, its balance its amount less the `REGULARIZACION` lines of payments posted by then), so the aging at today equals C-004; a `CARGO` note is a debit balance and is outside it.

**Goal:** The treasurer, the finance manager or the accountant sees what the company owes each supplier at a date and how overdue it is.

**Description:** For a date `asOf` (today in Guatemala by default, never after today), one row per supplier with an open balance: the total and its split by days past due (current, not yet due; 1-30; 31-60; 61-90; 91-120; over 120, since T-AR) (BR-PAY-007), and a totals row. At `asOf`, an invoice counts when it is dated on or before `asOf` and not voided on or before `asOf` (the void's business date), with its balance at that date: its total minus the payments posted on or before it. **6c-2 (built):** the payments subtracted are those applied to the invoice, dated on or before `asOf` and `CONTABILIZADO`, or `ANULADO` with a void business date after `asOf` (BR-PAY-007, mirroring the invoice's clause); a pending or rejected payment never counts, so at today the total equals the stored balances (C-004). An invoice paid in full at `asOf` is left out, and `invoiceCount` counts the invoices with a balance above 0. For a user with `payment.prepare`, each row has "Pagar" (UC-PAY-008 A1). Tested under UC-PAY-010 (TC-PAY-010-07, TC-PAY-010-08). The screen "Cuentas por pagar" shows the tiles of the buckets and the table; a supplier's row opens its open invoices (UC-PAY-001 with `supplierId` and `open=true`).

**Its total for the home page** (slice 11a-2, designed and built 2026-11-30, stage 1): `purchasing.api.PayablesTotal.at(asOf)` answers this use case's total at a date, the sum of the stored balances (C-004) at today, for the home page's "Cuentas por pagar" (UC-REP-003, `UseCase-REP.md`, "Entities"). It is one home for the figure: `reporting` does not copy this statement.

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens Compras, Cuentas por pagar; changes the date or the supplier filter |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Revision 12c (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-007 as revised by the user 2026-12-07 after the merges, BR-PAY-021):** an invoice counts at `asOf` when it is dated on or before `asOf` and **posted now** (`posted_at` set), read in its current state as a payment is: a waiting or discarded invoice never counts, and one recorded or authorised after its date counts from its invoice date, the date of its entry, so the aging at a past date ties to the ledger (TC-PAY-005-03). Slice 12c first counted an invoice from the business date of its `posted_at`; the user replaced that on 2026-12-07, when the demo's statement of account showed a payment dated before its invoice's recording leaving a cut that did not add up. Today's cut (the stored balances, C-004) counts posted invoices only, as before.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-007):** an invoice ages by its payable part (the total less what an advance pays); one an advance pays whole owes nothing and is no row.

**Rules:** BR-PAY-007, BR-PAY-021, BR-APR-005

**Prototype:** `apView` L3792-3795 with `dueInfo` L3791 (bound at L5843). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cuentas por pagar"; the date is today |
| 2 | Web | Sends `GET /api/v1/payables` |
| 3 | System | Validates the parameters; reads under RLS the invoices that count at `asOf` with their balance at `asOf` (6c-2: less the payments that count at `asOf`), ages each by `asOf − dueDate` in days (0 or less: current), sums by supplier and bucket, keeps the suppliers with a balance above 0, orders them, one page plus one row, the count and the totals of all rows |
| 4 | System | Answers `200` with the rows, `totals`, `asOf` and `page` |
| 5 | Web | Shows the tiles (Total por pagar, Corriente, 1–30, 31–60, 61–90, 91–120, Más de 120) and the table (Proveedor with its code, NIT, Facturas, Saldo, Corriente, 1–30, 31–60, 61–90, 91–120, Más de 120) with the totals row, an empty bucket as "—" in the rows and the totals row (since 2026-11-25, as "Cuentas por cobrar", UC-SAL-006); an empty answer shows "Sin saldos por pagar"; "Imprimir" (A3); 6c-2: "Pagar" on each row for a user with `payment.prepare`, opening `/compras/pagos/nuevo?proveedor={id}` (UC-PAY-008 A1). Since slice 11b (designed 2026-12-01; `UseCase-REP.md`, "Web of slice 11b"), under the tiles the chart "Antigüedad": `bba-column-chart`, one column per bucket in order (Corriente, 1–30, 31–60, 61–90, Más de 90) from the answer's `totals` (every supplier, not the page; the supplier's alone with A2, the title naming it), one hue in steps from the newest bucket to the oldest, with "Ver tabla" (Antigüedad, Saldo, "Total" equal to the tile "Total por pagar"); no chart when the answer is empty; it prints with the report (A3) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `asOf` not a date or after today (Guatemala), `supplierId` not a UUID, an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A past date** (at Step 1) (BR-PAY-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an earlier date |
| 2 | System | An invoice dated after it is left out; one voided after it counts as open at it; the due dates are aged against it |

**A2: One supplier** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `supplierId` |
| 2 | System | One row (or none) and the totals of that supplier |

**A3: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Imprimir" |
| 2 | Web | Reads every page of the report with the same date, supplier and sort (the screen pages by 50), then opens the browser's print dialog on the print layout the books use (`design-system`, `patterns.md`, "Print"): a heading only paper shows (the company, "Cuentas por pagar", the date and the supplier when filtered), the table with every row and the totals, no filters, tiles or buttons |

#### API Endpoint

`GET /api/v1/payables`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `asOf` (default today in Guatemala, not after it), `supplierId`. Sortable fields: `total`, `name` (the supplier's legal name); default `-total` (balance descending, then the supplier's code, then its id). Item: `supplier` `{ id, code, legalName, nit, status }`, `invoiceCount`, `total`, `current`, `due1To30`, `due31To60`, `due61To90`, `dueOver90` (cents). `totals` carries the same sums over all rows (not only the page). The rows are aggregated from `supplier_invoice` by the supplier: the tenant's invoices are read (the clause "not voided on or before `asOf`" keeps the voided ones in play), 1.5 ms at 5 000 invoices a tenant (db-reviewer 2026-11-23); one supplier through `supplier_invoice_supplier_idx`. 6c-2: the payments that count are summed per invoice through `supplier_payment_line_invoice_idx` joined to their payments by primary key (plans with the migration `pay_supplier_payment`). The supplier's stored `supplier_balance` is today's total, used by UC-PAY-003 and UC-SUP-008, not by this report, whose buckets follow `asOf`.

**Counts:** `page.total` is a COUNT of the suppliers with a balance in the same aggregate, and `totals` a SQL SUM over all of them (justified: hundreds of suppliers, a few thousand invoices a year, read when a person opens the screen; a stored figure per bucket cannot follow `asOf`). Plans in the migration `pay_supplier_invoice`.

**Sample Response** `200`

```json
{ "asOf": "2026-11-23",
  "items": [ { "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "invoiceCount": 3, "total": 1249600, "current": 649600, "due1To30": 600000, "due31To60": 0, "due61To90": 0, "due91To120": 0, "dueOver120": 0 } ],
  "totals": { "invoiceCount": 3, "total": 1249600, "current": 649600, "due1To30": 600000, "due31To60": 0, "due61To90": 0, "due91To120": 0, "dueOver120": 0 },
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-005-01 | Payables on screen | An invoice the spec records as the accountant for a supplier of the first demo company | The treasurer (`tesoreria@example.test`) opens "Cuentas por pagar" | The supplier's row with the invoice under "Corriente"; the tiles and the totals row | A row opens "Facturas de proveedor" filtered by the supplier and "Con saldo" | e2e |
| TC-PAY-005-02 | Buckets at their limits | One supplier with invoices whose due dates are `asOf`, and 1, 30, 31, 60, 61, 90, 91, 120 and 121 days before it; a supplier with 0 credit days invoiced today | `GET /payables?asOf=…` | Current: the one due on `asOf` and the 0-day one; 1-30: 1 and 30; 31-60: 31 and 60; 61-90: 61 and 90; 91-120: 91 and 120; over 120: 121 (T-AR); no `dueOver90` | `total` is the sum of the buckets; `invoiceCount` 10 for the first supplier | api |
| TC-PAY-005-03 | A past date | Invoices dated and recorded before and after a date D (each recorded on its date); one voided before D; one voided after D; since slice 12c one dated before D but recorded today | `asOf=D`; then today | Those dated on or before D and posted now, the one recorded today included (BR-PAY-007 as revised by the user 2026-12-07); the one voided after D counts, the one voided before does not | Aged against D | api |
| TC-PAY-005-04 | Order, sort and totals | Three suppliers with balances 300, 500 and 500 (codes 2 and 1 for the 500s); a supplier whose only invoice is voided | none; `sort=name`; `sort=-name`; `sort=nit`; `size=1` | 500 (code 1), 500 (code 2), 300; names ascending, descending; `400 SORT_FIELD_INVALID` with `allowed`; one row with `hasNext` true | The voided-only supplier is absent; `totals` over all three with `size=1`; `page.total` 3 | api |
| TC-PAY-005-05 | Invalid parameters | none | `asOf` tomorrow; `asOf=23/11/2026`; `supplierId=abc`; `size=201`; `foo=1` | `400 QUERY_PARAM_INVALID` four times with `params.param`, `400 PAGE_SIZE_INVALID` | | api |
| TC-PAY-005-06 | Tenant isolation and no permission | Invoices in tenants A and B; the reviewer of purchases (no `payment.read`) | `GET` as a user of B; with A's supplier as `supplierId`; as the reviewer | Only B's; none; `403 AUTH_FORBIDDEN` with `params.permission` `payment.read` | `totals` count B's only | api |
| TC-PAY-005-07 | Print | As TC-PAY-005-01 | The treasurer presses "Imprimir" | The print dialog is asked for, with the paper heading ("Cuentas por pagar", the date) and the rows on the print layout | The filters and the button are not printed | e2e |
| TC-PAY-005-08 | The chart of the buckets (slice 11b) | As TC-PAY-005-01, with a second supplier whose invoice is more than 30 days overdue | The treasurer opens "Cuentas por pagar"; moves along the columns with the keyboard; "Ver tabla"; filters one supplier | The chart "Antigüedad" with five columns in the order Corriente, 1–30, 31–60, 61–90, Más de 90; each focused column's tooltip gives its bucket and amount; the table view's amounts equal the tiles, its "Total" the tile "Total por pagar"; filtered, the chart is that supplier's | The chart draws `totals`, not the page's rows; the spec voids the invoices it recorded in `finally` | e2e |

**Supplier payments (increment 6c-2).** Designed and built 2026-11-23. A payment pays one supplier: one or more of its recorded invoices, an amount for each (partial allowed), from one of the company's bank accounts, by one method with its reference (BR-PAY-006). The treasurer prepares it (UC-PAY-008), which takes its `PAG` number and holds its amounts (BR-PAY-013); a finance manager who did not prepare it approves it, which posts its entry `EG` (UC-PAY-009, BR-PAY-018), or rejects it (UC-PAY-011); a posted payment is voided by a finance manager (UC-PAY-010, BR-PAY-019). Statuses: `PENDIENTE_APROBACION` → `CONTABILIZADO` or `RECHAZADO`; `CONTABILIZADO` → `ANULADO` (BR-PAY-017). The round is the approval engine's, subject type `PAYMENT`, one step (ADR-0017). Web routes: `/compras/pagos` ("Pagos a proveedores", menu "Compras", for `payment.read`), `/compras/pagos/nuevo` (for `payment.prepare`; `?proveedor=` chooses the supplier) and `/compras/pagos/:id`.

**The payment's shape** (`SupplierPaymentResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `number` | `PAG-YYYY-NNNNNN` |
| `status` | `PENDIENTE_APROBACION`, `CONTABILIZADO`, `RECHAZADO`, `ANULADO` |
| `supplier` | `{ id, code, legalName, nit, status }` |
| `bankAccount` | `{ id, name, bankName, accountNumber, active }` |
| `bankLedgerAccount` | `{ id, code, name }`: the account the entry credits, read at preparation |
| `method`, `reference` | `CHEQUE`, `TRANSFERENCIA`, `ACH`, `ELECTRONICO`; the cheque number or the bank's reference |
| `paymentDate`, `currency`, `total`, `lineCount`, `notes` | ISO date; `GTQ`; cents; 1 to 50; text or `null` |
| `round` | `{ number, status, stepCount, submittedBy, closedBy, rejectionReason }` (user ids; `stepCount` 1; `null` while not done), so the screen can say who may act |
| `preparedBy`, `decidedBy`, `decidedAt` | `{ id, name }` of the preparer; of who approved or rejected it and when, `null` while pending |
| `entry`, `reversal` | `{ id, number, status }` of its entry, `null` until approved; `{ id, number }` of the reversal, `null` until voided |
| `voidReason`, `voidedAt`, `voidedBy` | `voidedBy` `{ id, name }`; all `null` unless `ANULADO` |

The detail (UC-PAY-007) adds `lines` `[{ lineNo, invoice: { id, number, dteSeries, dteNumber, invoiceDate, dueDate, total, balance, status }, amount }]` in `lineNo` order, and `payee` `{ beneficiary, bankName, bankAccountType, bankAccountNumber, bankVerified, paymentMethod }`: the supplier's bank details as they are now (read from `partners.api.Suppliers`, not stored with the payment), answered while the payment is `PENDIENTE_APROBACION` so the approver sees where the money goes, and only to a session holding `payment.prepare` or `payment.approve` (user decision 2026-11-23: `CONTADOR` and `AUDITOR`, who hold `payment.read` only, get `null`); `null` otherwise. `beneficiary` is the supplier's, or its legal name when it has none.

**The choices of the payment page** come from the readers' own endpoints: suppliers from `GET /api/v1/suppliers?status=ACTIVO` (UC-SUP-001, `supplier.read`), the supplier's open invoices from UC-PAY-001 (`supplierId`, `open=true`, `supplier_invoice.read`), bank accounts from UC-TRE-001 (`active=true`, `bank.read`). `TESORERIA` holds each; no new grant. The approver's page reads only UC-PAY-007: `FIN_GER` holds `payment.read` and not `supplier.read`, so the payee's bank details come with the payment.

### UC-PAY-006: List supplier payments

**Goal:** The user finds a payment, the payments of a supplier or of a bank account, or the payments waiting for approval.

**Description:** Returns the company's supplier payments, newest payment date first, with filters by supplier, status, bank account, dates and a search of the number or the reference. The screen "Pagos a proveedores" shows the table with a status selector whose first option for a user with `payment.approve` is "Por aprobar" (`status=PENDIENTE_APROBACION`); a supplier's page lists its latest payments (UC-SUP-002, revised with 6c-2); a bank account's page links its payments (UC-TRE-002, revised with 6c-2).

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens Compras, Pagos a proveedores; filters or searches; or "Ver todos los pagos" on a supplier's page, "Ver pagos a proveedores" on a bank account's page |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** none: the prototype has no payments list (the dead "Historial de pagos" L5794). Deliberate differences: rows of "Prototype parity", "Payments".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Pagos a proveedores" |
| 2 | Web | Sends `GET /api/v1/supplier-payments` (with `status=PENDIENTE_APROBACION` for a user with `payment.approve`, who lands on "Por aprobar") |
| 3 | System | Validates the parameters; reads the tenant's payments with the filters under RLS, ordered, one page plus one row, with the suppliers' and bank accounts' names, the rounds' summaries and the entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Número, Proveedor, Cuenta bancaria, Método, Referencia, Total, Estado, Partida); a row opens the payment's page; "Registrar pago" for a user with `payment.prepare` (UC-PAY-008); the empty state "Aún no hay pagos registrados." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the four, a `supplierId` or `bankAccountId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `supplierId`, `status` (repeated), `bankAccountId`, `from` and `to` (the payment date, inclusive), `q`; they are kept in the URL |
| 2 | System | Keeps the payments matching all of them; `q` matches the PAG number or the reference anywhere, ignoring case; an id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/supplier-payments`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `supplierId`, `status` (repeatable), `bankAccountId`, `from` and `to` (payment date, no default: all dates), `q` (at most 50 characters). Sortable fields: `paymentDate`, `number`, `total`; default `-paymentDate` (payment date descending, then number descending, then `id`). `paymentDate` is served by `supplier_payment_date_idx`, `number` by `supplier_payment_number_key`, `total` by `supplier_payment_total_idx`; the supplier filter by `supplier_payment_supplier_idx`, the bank account filter by `supplier_payment_bank_account_idx`, `status=PENDIENTE_APROBACION` by `supplier_payment_pending_idx`; another status and `q` read the tenant's payments (a few thousand a year; plans with the migration `pay_supplier_payment`).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts"). The approver's tray has no badge yet; a count of pending payments would be a counter (`db/COUNTERS.md`, the prototype's candidate "pending approvals per profile").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d7b2-3c00-7a10-8c01-000000000a01", "number": "PAG-2026-000001", "status": "PENDIENTE_APROBACION",
               "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "accountNumber": "000-123456-7", "active": true },
               "bankLedgerAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A." },
               "method": "TRANSFERENCIA", "reference": "TRF-88412", "paymentDate": "2026-11-23", "currency": "GTQ",
               "total": 849600, "lineCount": 2, "notes": null,
               "round": { "number": 1, "status": "OPEN", "stepCount": 1, "submittedBy": "…", "closedBy": null, "rejectionReason": null },
               "preparedBy": { "id": "…", "name": "Tesorería Demo" }, "decidedBy": null, "decidedAt": null,
               "entry": null, "reversal": null, "voidReason": null, "voidedAt": null, "voidedBy": null,
               "version": 1, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-006-01 | List on screen | In the first demo company, a payment the spec prepares as the treasurer (`tesoreria@example.test`) with a reference unique to the run | The finance manager (`finanzas@example.test`) opens "Pagos a proveedores"; then searches the reference | The page opens on "Por aprobar" with the row; the search finds it with its number, supplier, total and "Pendiente de aprobación" | A row opens the payment's page; the auditor sees the list and no "Registrar pago"; in `finally` the payment is rejected | e2e |
| TC-PAY-006-02 | Body and default order | Three payments: two dated today (numbers 000002 and 000003), one yesterday | `GET /supplier-payments` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `round` with `stepCount` 1; `entry` null while pending; `page.hasNext` false and no `total` | api |
| TC-PAY-006-03 | Sort and invalid sort | Payments with different totals, two with the same total | `sort=total`; `sort=-number`; `sort=supplier` | Totals ascending with the id as tie break; numbers descending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-PAY-006-04 | Filters | Payments of two suppliers from two bank accounts, one pending, one posted, one rejected, one voided, on three dates | `supplierId`; `status=PENDIENTE_APROBACION`; `status=CONTABILIZADO&status=ANULADO`; `bankAccountId`; `from`/`to`; `q` with part of a reference in lower case; `q=000002`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-PAY-006-05 | Invalid parameters | none | `status=APLICADO`; `supplierId=abc`; `bankAccountId=abc`; `from=2026-13-01`; `from` after `to`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-PAY-006-06 | Tenant isolation and no permission | Payments in tenants A and B; the reviewer of purchases (no `payment.read`) | `GET` as a user of B; with A's supplier as `supplierId`; as the reviewer | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `payment.read` | A's numbers do not show | api |

### UC-PAY-007: See a supplier payment

**Goal:** The user reads a payment, the invoices it pays, its approval and its entry; the approver sees where the money goes.

**Description:** Returns the payment with its lines (each invoice with its balance now), its round, its entry and reversal, and, while it is pending and for who holds `payment.prepare` or `payment.approve`, the supplier's bank details (`payee`; user decision 2026-11-23). The page shows the header (Número, Proveedor, Cuenta bancaria and its ledger account, Método, Referencia, Fecha, Beneficiario, Observaciones, Total, Estado), the lines (Factura (CMP and serie-número, a link for a user with `supplier_invoice.read`), Fecha, Vence, Total, Saldo, Monto aplicado), the timeline (Preparado por, Aprobado or Rechazado por, with when and a rejection's reason), the entry's and the reversal's numbers as links (for a user with `journal.read`), a void's reason, who and when, and the actions the user may take in the payment's status: "Aprobar" and "Rechazar" (pending, `payment.approve`; UC-PAY-009, UC-PAY-011), "Anular pago" (posted, `payment.void`; UC-PAY-010). For the preparer, "Aprobar" and "Rechazar" are shown disabled with "Usted preparó este pago" (BR-APR-002), and "Anular pago" disabled with "Usted preparó este pago: debe anularlo otra persona." (BR-APR-007, UC-PAY-010 E9). While pending, the payee's bank details are shown, to the treasurer and the approver, with a "Datos bancarios verificados" tag or a warning when they are not verified; a reader with `payment.read` only (`CONTADOR`, `AUDITOR`) sees the payment without them.


**Revision 14b-5** (2026-12-11; BR-PAY-043): a line of kind `AJUSTE` carries `adjustment` (`account`, `side`, `description` and the dimensions) and no invoice and no advance; `payee` carries `bankCode` and `bankAccount` too, and `lineCount` counts the adjustments.
| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens a payment from the list, from a supplier's or an invoice's page, or from its entry (UC-JRN-003) |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-002, BR-APR-005, BR-PAY-045

**Prototype:** none: the prototype has no payment page. Deliberate differences: rows of "Prototype parity", "Payments".

**Counts:** none.

**Revision 14b stage 1** (2026-12-11, BR-PAY-029): the answer adds `bankLot`, `referenceSetAt` and `referenceSetBy` (`{ id, name }`), all null until an ACH or electronic payment's reference is completed after posting (UC-PAY-025); `reference` is null for such a payment prepared without one. The page shows "Lote" beside the reference and offers "Completar referencia bancaria" (or "Cambiar referencia") on a posted ACH or electronic payment to a holder of `payment_reference.update`.

**Revision 14c-1** (2026-12-11, BR-PAY-045): each line carries `kind` (`APLICACION` or `ANTICIPO`); an `APLICACION` line names its `invoice` as before and `advance` null, an `ANTICIPO` line names its `advance` (`{ id, number, kind, advanceDate, amount, status, purpose }`) and `invoice` null, with ISR 0. The payment adds `bankAmount` (what leaves the bank: `total` less the ISR plus its advances); `total` stays the sum of the `APLICACION` lines, so a payment of advances alone has `total` 0. The page shows an advance's line as "Anticipo {number}" with its purpose, date and amount (TC-PAY-008-24 reads the answer).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a payment |
| 2 | Web | Sends `GET /api/v1/supplier-payments/{id}` |
| 3 | System | Reads the payment under RLS with its lines and their invoices (each invoice's balance through `supplier_payment_line_invoice_idx`), the supplier, the bank account and its stored ledger account, the round (`Approvals.history`), the entry's and the reversal's numbers (`Postings.states`), the names of who prepared, decided and voided it, and, while it is pending and the session holds `payment.prepare` or `payment.approve`, the supplier's bank details (`Suppliers.terms`, a read without a lock) |
| 4 | System | Answers `200` with the payment's shape plus `lines` and `payee`, and `ETag` |
| 5 | Web | Shows the page; the actions follow the status, the user's permissions and the round (`round.submittedBy` compared with the signed-in user; the API decides) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A rejected or voided payment** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows "Rechazado" with the reason, who and when (from the round), or "Anulado" with the reason, who and when and the reversal's number; no action is offered; `payee` is `null` |

**A2: The bank details are not verified** (at Step 5) (BR-PAY-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A pending electronic payment whose `payee.bankVerified` is false shows a warning that the approval will be refused until the supplier's bank details are verified (UC-PAY-009 E5) |

#### API Endpoint

`GET /api/v1/supplier-payments/{id}`: synchronous. Answers the payment's shape plus `lines` and `payee`. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`, the lines and the payee only

```json
{ "lines": [ { "lineNo": 1, "invoice": { "id": "…", "number": "CMP-2026-000001", "dteSeries": "A1B2C3D4", "dteNumber": "1234567890",
                                         "invoiceDate": "2026-11-02", "dueDate": "2026-12-02", "total": 649600, "balance": 649600, "status": "CONTABILIZADA" },
               "amount": 649600 },
             { "lineNo": 2, "invoice": { "id": "…", "number": "CMP-2026-000004", "dteSeries": "A1B2C3D4", "dteNumber": "1234567911",
                                         "invoiceDate": "2026-11-10", "dueDate": "2026-12-10", "total": 400000, "balance": 400000, "status": "CONTABILIZADA" },
               "amount": 200000 } ],
  "payee": { "beneficiary": "Distribuidora La Económica, S.A.", "bankName": "Banco Industrial", "bankAccountType": "MONETARIA",
             "bankAccountNumber": "000-654321-0", "bankVerified": true, "paymentMethod": "TRANSFERENCIA" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-007-01 | Payment page on screen | A payment of two invoices the spec prepares as the treasurer | The treasurer opens it; then the finance manager | The header, the two lines with their balances, the payee's bank details with "Datos bancarios verificados", the timeline "Preparado por Tesorería Demo" | The treasurer sees "Aprobar" and "Rechazar" absent (no `payment.approve`); the finance manager sees both enabled; in `finally` it is rejected | e2e |
| TC-PAY-007-02 | Body with lines, round and entry | A payment of two invoices prepared by A and approved by B | `GET /supplier-payments/{id}` | `200`, `ETag` | Lines in order with each invoice's `balance` after the payment; `round` `APPROVED`, `stepCount` 1, `submittedBy` A, `closedBy` B; `decidedBy` B's name; `entry` `{ number: EG-…, status: POSTED }`; `payee` null (not pending) | api |
| TC-PAY-007-03 | The payee while pending | A pending payment of a supplier with bank details; then the supplier's beneficiary emptied as the owner role | `GET` it as the treasurer and as the finance manager; then again | `200` | `payee` with the supplier's bank details and `bankVerified` for both; then `beneficiary` the supplier's legal name | api |
| TC-PAY-007-04 | Not found, tenant isolation, no permission | A payment of tenant A; the reviewer of purchases (no `payment.read`) | `GET` it as a user of B; a random id; `abc`; as the reviewer | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `payment.read` | | api |
| TC-PAY-007-05 | The payee only for who prepares or approves payments (user decision 2026-11-23) | A pending electronic payment; a reader with `payment.read` only (as `CONTADOR` and `AUDITOR`) | `GET` it as that reader; as the treasurer; as the finance manager | `200` each | `payee` `null` for the reader, with its lines and everything else; present for the other two | api |

### UC-PAY-008: Prepare a supplier payment

**Goal:** The treasurer prepares the payment of one or more of a supplier's invoices, for a finance manager to approve.

**Description:** Prepares a payment of an `ACTIVO` supplier (BR-PAY-014) from an active bank account of the company in GTQ, by a method (an electronic one only with the supplier's bank details verified, BR-PAY-015), with the reference the bank or the cheque gives (BR-PAY-006, BR-PAY-016), for 1 to 50 of the supplier's recorded invoices, each with an amount up to what is available on it: its balance less what other pending payments hold (BR-PAY-013). In one transaction it takes the next `PAG` number of the payment date's year (BR-NUM-002), saves the payment `PENDIENTE_APROBACION` with its lines, the bank account's ledger account and the fingerprint of the payee it is prepared for (BR-PAY-020), and opens its approval round with the treasurer as submitter (one step, ADR-0017). It posts nothing and changes no balance: the invoices' amounts are held until it is approved (UC-PAY-009) or rejected (UC-PAY-011). It cannot be changed or withdrawn (BR-PAY-017).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar pago" on the list, on a supplier's page (UC-SUP-002) or on a row of "Cuentas por pagar" (UC-PAY-005); fills the page; "Enviar a aprobación"; confirms |

**Preconditions:** Permissions `payment.read` and `payment.prepare`; for the pickers, `supplier.read`, `supplier_invoice.read` and `bank.read` (above). The supplier is `ACTIVO` with open invoices; the company has an active bank account.

**Postconditions (Success):** A payment `PENDIENTE_APROBACION` with its number (the next of `PAG` for the payment date's year), lines, total, bank account, `bank_ledger_account_id` and `payee_fingerprint`; its round 1 `OPEN`, `step_count` 1, with the `SUBMIT` step by the treasurer; no entry; the invoices' `pendingPayments` raised by the amounts, their balances and `supplier_balance` unchanged; an `audit_event` `supplier_payment.prepare` (INFO) with the number, the supplier's code, the bank account's name, the method, the reference, the payment date, the total and the invoices' numbers with their amounts (at most 50).

**Rules:** BR-PAY-006, BR-PAY-013, BR-PAY-014, BR-PAY-015, BR-PAY-016, BR-PAY-029, BR-TRE-018, BR-PAY-017, BR-PAY-020, BR-APR-001, BR-APR-005, BR-SUP-003, BR-TRE-002, BR-NUM-002, BR-PAY-045

**Prototype:** "Registrar pago" L5916 through `bba18PayOpen` L5834, the modal `bba18PayInvoice` L5835-5836 and `bba18PostPayment` L5837. Deliberate differences: rows of "Prototype parity", "Payments".

**Lock order:** the invoices `FOR NO KEY UPDATE` in id order → the supplier `FOR NO KEY UPDATE` → (since slice 14c-1) the advances `FOR NO KEY UPDATE` in id order → the bank account `FOR SHARE` → the `PAG` counter ("Entities", "The payments' lock order").

**Revision 14b-5** (2026-12-11; BR-PAY-042, BR-PAY-043, the 14-rest list's build stage 6, taken under the user's standing decision of 2026-12-11): the body may carry `adjustments`, at most 30 treasury adjustment lines, each `{ accountId, side: DEBITO|CREDITO, description (5 to 200, one line), amount (1 to 1 000 000 000 000 cents), branchId?, costCenterId?, businessLineId?, projectId? }`, besides the 1 to 50 `lines` (a `lines` item of kind `AJUSTE` is refused); a payment needs at least one invoice or advance line, and its `lineCount` (lines plus adjustments) is at most 100. The lines are stored and posted in the order invoices and advances, adjustment debits, adjustment credits; the bank is paid `bankAmount` = the total less the ISR plus the advances and the adjustment debits less the adjustment credits, which must be above 0 (E19); `total` stays what the invoice lines apply. The method `TRANSFERENCIA` is no longer accepted on a new payment (`VALIDATION_FAILED` on `method`, `NOT_ALLOWED_VALUE`; legacy payments keep it); an `ACH` needs the payee's bank code to differ from the paying account's, an `ELECTRONICO` payment the same code, and either bank with no code fits neither (E18). The adjustments' accounts are checked as an expense line's (BR-PAY-009: an active posting account that no system role, no subledger group, no bank account and no item names) and outside the groups of the payment settings (UC-PAY-038) (E17). The payee fingerprint carries the bank code since 2026-12-11 (security review of this revision): the destination check above runs on its own, again at the approval, and a change of the code between two banks that both pass it is a changed payee (E11).

**Revision 14c-1** (2026-12-11; BR-PAY-045, BR-PAY-006 as revised): a line has a `kind`, `APLICACION` (the default: an invoice, as before) or `ANTICIPO`: an advance of the payment's supplier (UC-PAY-029), of kind `PROVEEDOR` or `IMPORTACION`, `PENDIENTE_PAGO` and named by no other payment pending approval, paid whole (its `amount` equals the advance's); it names no invoice and no ISR. The payment's `total` stays what it applies to payables (the `APLICACION` lines, 0 for a payment of advances alone) and the bank pays `bankAmount` = total − ISR + the advances. Steps 4 and 5 lock the advances after the supplier; step 7 checks the payment date is not before any advance's date. Prepared, the advance stays `PENDIENTE_PAGO` until the approval (UC-PAY-009).

**Revision 14b stage 1** (2026-12-11; BR-PAY-006, BR-PAY-016 and BR-PAY-029 as revised, BR-TRE-018, the 14-rest list's decisions taken under the user's standing decision of 2026-12-11): the reference is optional for `ACH` and `ELECTRONICO` (A6: the bank answers its number after the payment is made, and it is completed by UC-PAY-025); a cheque and a legacy `TRANSFERENCIA` still require it. A reference given is claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) after the bank account is checked and before the counter (step 8): once per bank account and kind of voucher among the live documents of every module (E14). The lot is never given here (UC-PAY-025 only).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar pago" (`/compras/pagos/nuevo`): Proveedor (active suppliers) with its info line (NIT, bank, account number, payment method and a "Datos bancarios verificados" tag or "Sin verificar"), Cuenta bancaria (active bank accounts; default the one on the supplier's "PAGO · Cuenta bancaria" when active), Método (four options, default the supplier's payment method; TRANSFERENCIA, ACH and ELECTRONICO disabled with the reason when the bank details are not verified), "Referencia / número de cheque" (the label "Número de cheque" for a cheque, which takes digits only, with the hint "Solo dígitos, como está impreso en el cheque."), Fecha del pago (today), Beneficiario (read-only), Observaciones; the supplier's open invoices (Factura, Fecha, Vence, Total, Saldo, En pagos pendientes, Disponible, "Monto a pagar" empty, "Pagar saldo" filling the available amount); the total. Clicks "Enviar a aprobación"; the confirmation says the payment goes to a finance manager for approval and posts only then; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-payments` with the body (the invoices with an amount only) and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; 1 to 50 lines, each invoice once; the payment date not after today in Guatemala and not before 2026-01-01; the reference's characters, and for a `CHEQUE` 1 to 20 digits, BR-PAY-016) |
| 4 | System | In one transaction: locks the named invoices `FOR NO KEY UPDATE` in id order and checks each is the company's, of the supplier, and `CONTABILIZADA` |
| 5 | System | Locks the supplier `FOR NO KEY UPDATE` (`Suppliers.lock`) and checks it is the company's and `ACTIVO` (BR-PAY-014), and for TRANSFERENCIA, ACH or ELECTRONICO that its bank details are verified (BR-PAY-015) |
| 6 | System | Reads the bank account `FOR SHARE` (`BankAccounts.find`): the company's, active, in GTQ (BR-PAY-006, BR-TRE-002); keeps its ledger account |
| 7 | System | For each line, reads under the invoice's lock its posted and pending payments' amounts (`supplier_payment_line_invoice_idx`) and checks the amount is not above the balance less the pending amounts (BR-PAY-013); checks the payment date is not before the latest invoice date (BR-PAY-006) |
| 8 | System | For a CHEQUE, checks no payment of the bank account that is not `RECHAZADO` has the cheque number, compared without its leading zeros (BR-PAY-016) |
| 9 | System | Takes the next `PAG` number of the payment date's year (`NumberSequences.next`, BR-NUM-002); inserts the payment `PENDIENTE_APROBACION` with its round (`Approvals.submit`, subject `PAYMENT`, the caller as submitter; the database sets one step, ADR-0017, BR-APR-001, BR-PAY-017), the stored ledger account, the fingerprint of the supplier's payee as read under its lock in step 5 (BR-PAY-020) and its lines; inserts the `audit_event` `supplier_payment.prepare` |
| 10 | System | Answers `201` with the payment (and its `lines` and `payee`), `Location` and `ETag` |
| 11 | Web | Shows "Se envió a aprobación el pago {número}." and opens the payment's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.prepare` |
| 2 | Web | A user without it sees no "Registrar pago" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PAY-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`supplierId`, `bankAccountId`, `method`, `reference`, `paymentDate`, `lines`; `lines[n].invoiceId`, `lines[n].amount`), `INVALID_FORMAT` (a date, a UUID, `reference` with a character outside letters, digits, dashes, slashes and spaces; the `reference` of a `CHEQUE` that is not 1 to 20 digits, with `params.format` `chequeNumber`, BR-PAY-016), `TOO_LONG` (`reference` over 40, `notes` over 500), `OUT_OF_RANGE` (`paymentDate` after today with `params.max`, or before 2026-01-01 with `params.min`; `lines` empty or over 50; a `lines[n].amount` below 1 or above 1 000 000 000 000; the lines' total above 1 000 000 000 000 on `lines` with `params.maxTotal`, the largest journal line, BR-JRN-012), `NOT_ALLOWED_VALUE` (`method` outside the four; `currency` other than `GTQ`), `NOT_UNIQUE` (the second line naming an invoice already named), `UNKNOWN_FIELD` (`number`, `status`, `total`, `lineNo` or an unknown field) |
| 2 | Web | Shows each error under its field and line |

**E3: A reference cannot be used** (at Steps 4 to 7) `VALIDATION_FAILED` (BR-PAY-006, BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a supplier, invoice or bank account of the company: `REFERENCE_NOT_FOUND` on its field; an invoice of another supplier: `REFERENCE_NOT_ALLOWED` on `lines[n].invoiceId`; an inactive bank account: `REFERENCE_INACTIVE` on `bankAccountId`; a bank account not in GTQ (none until increment 10): `NOT_ALLOWED_VALUE` on `bankAccountId`; a payment date before the latest date of its invoices: `OUT_OF_RANGE` on `paymentDate` with `params.min` that date. Nothing is saved |
| 2 | Web | The pickers offer the supplier's open invoices and active bank accounts only; the date picker's minimum follows the chosen invoices |

**E4: An invoice is not recorded** (at Step 4) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An invoice named is `ANULADA` (voided since the page was opened), read under its lock. Answers `409` with `params.invoice` (its number) and `params.status`; nothing is saved |
| 2 | Web | Reloads the supplier's open invoices and keeps the other amounts |

**E5: An amount above what is available** (at Step 7) `PAY_AMOUNT_ABOVE_BALANCE` (BR-PAY-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line's amount is above its invoice's balance less the amounts of the other payments pending approval (also when another payment took it first). Answers `422` with `params.line` (1-based), `params.invoice` (its number), `params.balance`, `params.pending` and `params.amount` (cents); nothing is saved |
| 2 | Web | Marks the line and shows the balance and what pending payments hold, formatted |

**E6: Supplier not active** (at Step 5) `PAY_SUPPLIER_NOT_ACTIVE` (BR-PAY-014, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is not `ACTIVO` (back in approval after a sensitive change, BR-SUP-001, or rejected), read under its lock. Answers `422` with `params.supplier` (its code) and `params.status`; nothing is saved |
| 2 | Web | Says the supplier cannot be paid until it is approved again |

**E7: Bank details not verified** (at Step 5) `PAY_BANK_NOT_VERIFIED` (BR-PAY-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The method is TRANSFERENCIA, ACH or ELECTRONICO and the supplier's "datos bancarios verificados" is not set. Answers `422` with `params.method`; nothing is saved |
| 2 | Web | The three methods were already disabled with the reason; a cheque is still possible |

**E8: Cheque number already used** (at Step 8) `PAY_CHEQUE_DUPLICATE` (BR-PAY-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A payment of the bank account that is pending, posted or voided has the cheque number (compared without its leading zeros: `0123` is `123`). Answers `409` with `params.payment` (its number); nothing is saved. The partial unique index refuses it too (two preparations at once), answered with the same code |
| 2 | Web | Says which payment used the cheque number, with a link to it |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second payment or number, and with `payee` `null` (A5); another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E10: Waited too long for a lock** (at Steps 4 to 9) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds an invoice, the supplier, the bank account or the `PAG` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E14: Bank reference already used** (at Step 8, since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `ACH` or `ELECTRONICO` reference (compared upper-cased without spaces) is held on the bank account, as that kind, by another live document (a pending or posted payment, or one claimed by another module): `409` with `params.documentType` and `params.documentId`; nothing is saved and no number is taken. A cheque answers E8 first |

**E15: An advance that cannot be paid** (at Step 5, since slice 14c-1) `PAY_ADVANCE_NOT_ALLOWED` (422), `PAY_ADVANCE_STATUS_INVALID` (409) (BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the supplier's and the advances' locks: an advance of another supplier (`params.reason` `SUPPLIER`) or an employee's (`KIND`, slice 14c-2) answers `PAY_ADVANCE_NOT_ALLOWED`; one that is not `PENDIENTE_PAGO` (already paid, or cancelled) answers `PAY_ADVANCE_STATUS_INVALID` with `params.status` and `params.advance` (its number). An unknown advance is E3 (`REFERENCE_NOT_FOUND` on `lines[i].advanceId`); an amount other than the advance's whole is E2 (`OUT_OF_RANGE` with `min` and `max` the advance's amount) |

**E16: The advance is in another pending payment** (at Step 5, since slice 14c-1) `PAY_ADVANCE_IN_USE` (409) (BR-PAY-045)

**E17: An adjustment's account cannot take it** (at Step 5, since slice 14b-5) `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (422) with `params.line` (the adjustment's position in `adjustments`, from 1) and `params.reason` (`NOT_POSTING`, `INACTIVE`, `SYSTEM_ROLE`, `HELD`, `GROUP`); a dimension the account requires and the line lacks is `VALIDATION_FAILED` on `adjustments[i].costCenterId`, `businessLineId` or `projectId` (BR-PAY-043)

**E18: The banks do not fit the method** (at Step 5, since slice 14b-5) `PAY_DESTINATION_BANK` (422) with `params.method` and `params.reason` `UNKNOWN`, `SAME` or `DIFFERENT` (BR-PAY-042)

**E19: The bank would be paid nothing** (at Step 7, since slice 14b-5) `PAY_BANK_AMOUNT_NOT_POSITIVE` (422): the total less the ISR plus the advances and the adjustment debits less the adjustment credits is not above 0 (BR-PAY-018, BR-PAY-043)

**Revised by slice 14d-2 (BR-PAY-052):** the body takes `offsets[]` (up to 20, each exactly one of `regularisationId` and `creditNoteId`, with an `amount`, no source twice) and a `lines[]` entry may be `{ "kind": "REGULARIZACION", "regularisationId", "amount" }`, which pays an `ABONO` note (counted in `total`). An offset is a `COMPENSACION` line numbered after the adjustments, and the bank amount is lowered by each. The sources are locked (regularisation notes, then credit notes, in id order) before the invoices, the supplier and the advances. The line view carries `note` (`id`, `type` `REGULARISATION` or `CREDIT_NOTE`, `number`, `noteDate`, `amount`).

**E20: A source the payment cannot name** (at Step 5) `VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `offsets[i]` or `lines[i]` (`.regularisationId` or `.creditNoteId`: unknown, another supplier's, the wrong kind: `CARGO` for an offset, `ABONO` for an application, a credit note with no debit balance), `NOT_UNIQUE` for a source twice, `OUT_OF_RANGE` for more than 20 offsets (BR-PAY-052)

**E21: An offset above what is open** (at Step 7, under the notes' locks) `PAY_OFFSET_ABOVE_OPEN` (422) with `params.line`, `params.source`, `params.open` and `params.amount`: the note's amount less what the payments pending and posted hold (BR-PAY-052)

**E22: An offset or an ABONO application with no invoice line** (at Step 7) `PAY_OFFSET_REQUIRES_INVOICE` (422) (BR-PAY-052); the bank amount stays above 0 (E19)

**E23: A source not posted** (at Step 7, under the notes' locks) `PAY_REGULARISATION_STATUS_INVALID` or `PAY_CREDIT_NOTE_STATUS_INVALID` (409) with `params.status` (BR-PAY-051, BR-PAY-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another payment `PENDIENTE_APROBACION` has a line paying the advance: answers `409` with `params.advance` and `params.document` (that payment's number); nothing is saved and no number is taken. A rejected payment frees it |

#### Alternative Flows

**A1: From a supplier's page or a row of "Cuentas por pagar"** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Registrar pago" on the supplier's page (UC-SUP-002) or "Pagar" on its row of "Cuentas por pagar" (UC-PAY-005) |
| 2 | Web | Opens `/compras/pagos/nuevo?proveedor={id}` with the supplier chosen and its open invoices listed, oldest due date first; changing the supplier clears the lines |

**A2: A cheque** (at Step 1) (BR-PAY-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses CHEQUE: the reference is the cheque number; the bank details need not be verified |
| 2 | System | Step 8 applies |

**A3: A partial payment** (at Step 1) (BR-PAY-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types an amount below an invoice's available amount |
| 2 | System | The invoice keeps the rest as its balance once the payment is posted, and can be paid again by another payment |

**A4: No active bank account or no open invoice** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With no active bank account the page says one must be registered in Tesorería (UC-TRE-003) and offers nothing to send; a supplier with no open invoice shows "El proveedor no tiene facturas pendientes." |

**A5: A replay answers no payee** (at Step 10) [api] (security review of 6c-2, L3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The answer stored for the idempotent replay (`idempotency_key.response_body`, kept 24 hours) leaves out the payee: the supplier's bank details are not copied into a store that outlives the payment's pending state and the details themselves. The first answer carries `payee`; a replay of the same key and body answers the same payment with `payee` `null` |
| 2 | Web | The payment's page reads the payment again (UC-PAY-007), which answers the payee as it is now |

**A6: An ACH or electronic payment without its reference** (at Step 1, since slice 14b) (BR-PAY-006, BR-PAY-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses `ACH` or `ELECTRONICO` and leaves "Referencia" empty ("La referencia se completa cuando el banco la dé") |
| 2 | System | Prepares the payment with `reference` null and claims nothing; the entry's lines name the method alone; once posted, UC-PAY-025 completes it |

**A7: An advance's line** (at Step 1, since slice 14c-1) (BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Adds a line "Anticipo" on "Registrar pago": picks one of the supplier's advances `PENDIENTE_PAGO` (UC-PAY-027 `status=PENDIENTE_PAGO`), whose amount fills the line, read-only |
| 2 | Web | Sends the line as `{ "kind": "ANTICIPO", "advanceId": "…", "amount": 500000 }`; `invoiceId`, `isrAmount` and `isrReason` on such a line are `NOT_ALLOWED_VALUE`, and `advanceId` on an `APLICACION` line too; an advance named twice is `NOT_UNIQUE`; a `kind` other than the two is `NOT_ALLOWED_VALUE` alone |
| 3 | System | Answers `201` with the line's `kind`, its `advance` (`id`, `number`, `kind`, `advanceDate`, `amount`, `status`, `purpose`) and `invoice` null; `bankAmount` counts it, `total` does not |

#### API Endpoint

`POST /api/v1/supplier-payments`: synchronous. **`Idempotency-Key` required** (it takes a number and holds amounts: a retry must not prepare two payments; `API_CONVENTIONS.md`, section 8, names payments). Body: `supplierId`, `bankAccountId`, `method` (`CHEQUE`, `TRANSFERENCIA`, `ACH`, `ELECTRONICO`), `reference` (1 to 40 of `[A-Za-z0-9-/ ]`, trimmed; for `CHEQUE` the cheque number, 1 to 20 digits), `paymentDate`, `currency` (optional, `GTQ` only), `notes` (optional, up to 500), `lines` (1 to 50, each `{ invoiceId, amount }`). The lines are numbered by their order in the array.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "supplierId": "0193c1a0-2b00-7a10-8c01-000000000s01", "bankAccountId": "0193c3b0-2b00-7a10-8c01-0000000000b1",
  "method": "TRANSFERENCIA", "reference": "TRF-88412", "paymentDate": "2026-11-23",
  "lines": [ { "invoiceId": "0193d6a1-2b00-7a10-8c01-000000000f01", "amount": 649600 },
             { "invoiceId": "0193d6a1-2b00-7a10-8c01-000000000f04", "amount": 200000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/supplier-payments/{id}`, `ETag: "1"`: the payment with `number` `PAG-2026-000001`, `status` `PENDIENTE_APROBACION`, `total` 849600, `lineCount` 2, `round` `{ "number": 1, "status": "OPEN", "stepCount": 1, "submittedBy": "<the caller>" }`, `entry` `null`, its `lines` and `payee` (UC-PAY-007's sample; `null` on a replay, A5).

**Error codes:** `VALIDATION_FAILED` (400), `PAY_INVOICE_STATUS_INVALID` (409), `PAY_AMOUNT_ABOVE_BALANCE` (422), `PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_BANK_NOT_VERIFIED` (422), `PAY_CHEQUE_DUPLICATE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The test cases of the changes increment 6c-2 makes to built use cases are written under the payment use case that causes them, so those use cases kept their built status while 6c-2 was designed (the precedent of 6c-1, UC-PAY-003; 6c-2 is built since 2026-11-23): UC-SUP-002 (TC-PAY-008-01), UC-PAY-005's "Pagar" (TC-PAY-008-16), UC-PAY-004 E12 (TC-PAY-008-15); below, UC-PAY-001, UC-PAY-002, UC-TRE-002, UC-TRE-004 and UC-JRN (TC-PAY-009-02, 009-06, 009-11), UC-PAY-004 E4 and UC-PAY-005 (TC-PAY-010-03, 010-07, 010-08).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-008-01 | Prepare from the supplier's page on screen (UC-SUP-002) | The treasurer of the first demo company; an invoice the spec records as the accountant for a seeded active supplier with verified bank details; an active seeded bank account | The supplier's page: the section "Pagos" and "Registrar pago"; the invoice listed; "Pagar saldo"; a reference unique to the run; "Enviar a aprobación", confirm | The notice with the PAG number; the payment's page "Pendiente de aprobación" with the invoice and the amount | Back on the supplier's page, its section "Pagos" lists the payment; the invoice's page shows "En pagos pendientes" and the payment in "Pagos"; in `finally` the finance manager rejects it and the accountant's invoice is voided | e2e |
| TC-PAY-008-02 | A payment of two invoices is prepared | A supplier with invoices of 649 600 and 400 000; an active bank account on `111020101` | The sample request | `201`, `Location`, `ETag: "1"` | Number `PAG-<year>-000001` for a new company; `PENDIENTE_APROBACION`; `total` 849600; `bankLedgerAccount` `111020101`; round 1 `OPEN`, `stepCount` 1, `SUBMIT` by the caller; no entry, no `EG` number taken; `supplier_balance` unchanged; UC-PAY-001 answers the invoices with `balance` 649600 and 400000 and `pendingPayments` 649600 and 200000 | api |
| TC-PAY-008-03 | Pending payments hold their amounts | An invoice of 100 000; a pending payment of 60 000 on it | Prepare 40 001 on it; then 40 000; then 1 | `422 PAY_AMOUNT_ABOVE_BALANCE` with `line` 1, `invoice`, `balance` 100000, `pending` 60000, `amount` 40001; `201`; `422` with `pending` 100000 | The refused ones saved nothing and took no number | api |
| TC-PAY-008-04 | Invoices that cannot be paid | A voided invoice of the supplier; an invoice of another supplier; a random id; an invoice named twice | Prepare a payment naming each | `409 PAY_INVOICE_STATUS_INVALID` with `invoice` and `status` `ANULADA`; `400` with `REFERENCE_NOT_ALLOWED` on `lines[0].invoiceId`; `REFERENCE_NOT_FOUND`; `NOT_UNIQUE` on `lines[1].invoiceId` | Nothing saved | api |
| TC-PAY-008-05 | Supplier not active | A supplier with an open invoice, approved; then its bank account number changed (UC-SUP-004), so it is `PENDIENTE_VALIDACION` | Prepare a payment of its invoice | `422 PAY_SUPPLIER_NOT_ACTIVE` with `supplier` and `status` `PENDIENTE_VALIDACION` | Once the supplier is validated, with its bank details marked verified again (BR-SUP-009), and approved (UC-SUP-005, UC-SUP-006), a new request with the same body answers `201` | api |
| TC-PAY-008-06 | Electronic methods need verified bank details | A supplier with an open invoice and `bankVerified` false | `TRANSFERENCIA`; `ACH`; `ELECTRONICO`; `CHEQUE` | `422 PAY_BANK_NOT_VERIFIED` with `method` three times; `201` | | api |
| TC-PAY-008-07 | A cheque number once per bank account | Bank accounts A and B; a pending cheque payment `000123` from A | Cheques `123` and `0123` from A; a cheque `123` from B; transfers with references `000123` and `TRF 000123` from A; then the first rejected (UC-PAY-011) and the cheque `123` from A again; then that one approved and voided, and the cheque `0000123` from A; a cheque `0`, then `000` | `409 PAY_CHEQUE_DUPLICATE` with `payment` the first's number twice; `201`; `201` twice; `201`; `409 PAY_CHEQUE_DUPLICATE` (a voided cheque keeps its number); `201`, then `409` | As the owner role, a second live cheque row `0123` on A is refused by `supplier_payment_cheque_uq`, and a cheque reference `CHQ-9` by `supplier_payment_insert_check` (BR-PAY-016 as revised 2026-11-24) | api |
| TC-PAY-008-08 | Bank accounts that cannot be used | An inactive bank account; a bank account of tenant A; a random id | Prepare from each, as a user of tenant B for the second | `400 VALIDATION_FAILED` with `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `REFERENCE_NOT_FOUND` on `bankAccountId` | Nothing saved | api |
| TC-PAY-008-09 | Dates and numbers | The test clock moved to 2027-01-05; an invoice dated 2026-12-20 | Payment dates 2026-12-31; 2027-01-05; 2027-01-06; 2025-12-31; 2026-12-19 | `201` with `PAG-2026-…`; `201` with `PAG-2027-000001`; `400` with `OUT_OF_RANGE` on `paymentDate`: `max` 2027-01-05, `min` 2026-01-01, `min` 2026-12-20 | | api |
| TC-PAY-008-10 | Invalid body | none | No lines; 51 lines; `amount` 0; two lines totalling above 1 000 000 000 000; `method` `EFECTIVO`; `reference` with `#`; `reference` of 41; a `CHEQUE` with `reference` `12A`, `12 3`, 21 zeros or `123-4`; `notes` of 501; `currency` `USD`; `"status": "CONTABILIZADO"`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there (the four cheques: `INVALID_FORMAT` on `reference` with `params.format` `chequeNumber`); every error in one answer; nothing saved | api |
| TC-PAY-008-11 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one payment, the first with `payee`, the second with `payee` `null` (A5); `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One payment, one round, one `PAG` number taken; the stored `response_body` has `"payee":null` and no bank account number | api |
| TC-PAY-008-12 | Audit event | none | Prepare the sample | `201` | One `audit_event` `supplier_payment.prepare` INFO with `number`, `supplier`, `bankAccount`, `method`, `reference`, `paymentDate`, `total` and the invoices with their amounts in `after` | api |
| TC-PAY-008-13 | Tenant isolation and no permission | A supplier and an invoice of tenant A; the finance manager (no `payment.prepare`); the accountant (no `payment.prepare`) | As a user of B naming A's supplier and invoice; as each of the two | `400` with `REFERENCE_NOT_FOUND` on `supplierId` and `lines[0].invoiceId`; `403 AUTH_FORBIDDEN` with `payment.prepare` twice | Nothing saved in either tenant | api |
| TC-PAY-008-14 | Two preparations of one invoice at once | An invoice of 100 000 | Two payments of 100 000 on it at once | One `201` and one `422 PAY_AMOUNT_ABOVE_BALANCE` with `pending` 100000 | The invoice's pending amounts never exceed its total; no deadlock (the invoices are locked in id order) | api |
| TC-PAY-008-15 | A pending payment stops the invoice's void (UC-PAY-004 E12) | An invoice with a pending payment | The finance manager voids the invoice; then the payment is rejected and the invoice voided again; then, for another invoice, its void and a preparation on it at once | `409 PAY_INVOICE_PAYMENT_PENDING` with `payment` its number; `200` `ANULADA`; at once: either the void and then `409 PAY_INVOICE_STATUS_INVALID`, or the payment and then `409 PAY_INVOICE_PAYMENT_PENDING` | As the owner role, an invoice set to `ANULADA` while a pending payment names it is refused at commit | api |
| TC-PAY-008-16 | "Pagar" from "Cuentas por pagar" on screen (UC-PAY-005) | As TC-PAY-008-01 | The treasurer opens "Cuentas por pagar" and presses "Pagar" on the supplier's row | The payment's page with the supplier chosen and its open invoices | The auditor sees no "Pagar" | e2e |
| TC-PAY-008-17 | An absent amount is the suggestion at the payment date (BR-PAY-026, BR-TAX-009; slice 14a) | An invoice of Q11 200.00 with IVA of a supplier OPCIONAL_SIMPLIFICADO in AUTO; a second under Q2 500.00 of base | Prepare a payment of each, with no `isrAmount` | `201`; `isrTotal` 50 000, `bankAmount` 1 070 000, the line's `isrSuggested` and `isrAmount` 50 000; the small one 0 | `total` stays the gross | api |
| TC-PAY-008-18 | An amount below the suggestion needs its reason (E11) | The same invoice; a supplier in MANUAL mode | A lower amount with no reason; a higher one; a lower with its reason; MANUAL with no reason | `400` with `REQUIRED` on `lines[0].isrReason`; `OUT_OF_RANGE` on `lines[0].isrAmount` with `params.max`; `201` with `isrAdjusted`; `REQUIRED` | Nothing saved after each refusal | api |
| TC-PAY-008-19 | The fiscal profile (E12, BR-PAY-026) | A supplier whose "perfil fiscal verificado" is off, an invoice with a suggestion above 0 and one below | Prepare each | `422 PAY_SUPPLIER_FISCAL_NOT_VERIFIED`; the second `201` | No number taken on the refusal | api |
| TC-PAY-008-20 | The invoice is paid whole in one payment (E13, c-91 b); the role's account (BR-COA-007) | An invoice with a suggestion above 0; a company whose `ISR_WITHHELD` names no account | A part payment; a whole one, then another naming the invoice; a payment that withholds in the second company | `422 PAY_ISR_FULL_PAYMENT_REQUIRED`; `201`, then refused; `422 PAY_SYSTEM_ACCOUNT_MISSING` | Nothing saved after each refusal | api |
| TC-PAY-008-21 | The ISR on the payment form on screen | An invoice of the ISR supplier the spec records as the accountant (Q11,200.00 with IVA) | The treasurer opens "Registrar pago" for the supplier; "Pagar saldo"; types an ISR of Q400.00 without a reason, then with one; confirms | The amount is locked; "ISR sugerido" Q500.00; the totals "Aplicado" Q11,200.00, "ISR retenido" Q500.00 and "Neto al banco" Q10,700.00, then Q400.00 and Q10,800.00; the field "Motivo" appears; the confirmation states the net | The payment's page shows the line's ISR with "Ajustado", its reason and the net Q10,800.00; in `finally` the payment is rejected and the invoice voided | e2e |
| TC-PAY-008-22 | An ACH or electronic payment without its reference (A6, slice 14b) | A supplier with verified bank details and an open invoice | `ACH` with no `reference`; `ELECTRONICO` with none; `CHEQUE` with none; `TRANSFERENCIA` with none | `201` twice, `reference` null; `400` `REQUIRED` on `reference` twice | No registry row for the first two; the approval posts them with the line description "ACH" | api |
| TC-PAY-008-23 | A reference once per bank account and kind (E14, BR-TRE-018) | A pending `ACH` payment with `ACH-7781`; a bank movement of kind `TRANSFERENCIA` with `ach7781` on the same account | `ACH` `ach7781` from the same account; `ach -7781`; `ELECTRONICO` `ACH-7781`; `ACH` `ACH-7781` from another account | `201` (another key, the dash kept); `409 TRE_REFERENCE_DUPLICATE` with the first payment's type and id; `201` (another kind); `201` (another account) | No number taken on the refusal; the database's index refuses a second live row written as the owner role | api |
| TC-PAY-008-24 | An advance's line beside an invoice's (A7, slice 14c-1) | An invoice of 300 000; an advance of 500 000 `PENDIENTE_PAGO` | Prepare both; then a payment of an advance of 75 000 alone | `201` twice | `total` 300 000 and `bankAmount` 800 000; the kinds `APLICACION`, `ANTICIPO`; the second line's `advance` and `invoice` null; the invoice holds 300 000 pending; the advance stays `PENDIENTE_PAGO`; the alone payment's `total` 0 and `bankAmount` 75 000; C-004 without drift | api |
| TC-PAY-008-25 | An advance's line refused (E2, E3, E15, E16) | An advance of 500 000; one of another supplier | Amount 400 000; a random advance; `invoiceId` and `isrAmount` on the line; `kind` `FONDO`; the advance twice; the other supplier's; a second payment while one is pending; after its approval; one rejected | `OUT_OF_RANGE`; `REFERENCE_NOT_FOUND`; two `NOT_ALLOWED_VALUE`; `NOT_ALLOWED_VALUE` on `kind` alone; `NOT_UNIQUE`; `PAY_ADVANCE_NOT_ALLOWED` `SUPPLIER`; `PAY_ADVANCE_IN_USE`; `PAY_ADVANCE_STATUS_INVALID`; after a rejection `201` | | api |
| TC-PAY-008-26 | An advance paid whole from its page on screen (step 1 of the advance line; slice 14c-1 stage d) | An advance of 150 000 pending payment | The treasurer's "Pagar anticipo"; the bank and a reference; "Enviar a aprobación"; the finance manager approves | The payment is pending, then posted | The form opens with the advance checked, "Aplicado" Q 0.00, "Anticipos" and "Neto al banco" Q 1,500.00; the confirmation names the advances; the list's "Neto al banco" 1,500.00; the advance "Pagado" with its payment | e2e |
| TC-PAY-008-30 | Adjustment lines move the bank amount and post their own lines (A8, BR-PAY-043) | An invoice of 100 00; a debit adjustment of 20 00 and a credit of 5 00 | Prepare; read; approve; void | `201`; `200` | `bankAmount` 115 00; the adjustment lines `AJUSTE` after the invoices' with their side and account; the entry's lines in order (invoice debit, adjustment debit, adjustment credit, bank credit), totals equal; the void reverses it | api |
| TC-PAY-008-31 | An adjustment account that cannot take it (E17) | The bank account's ledger account of an inactive bank account, a system role's, a header, a posting account of a group the settings exclude | An adjustment on each | `422` | `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` with `params.reason` `HELD`, `SYSTEM_ROLE`, `NOT_POSTING`, `GROUP` and `params.line`; no payment written | api |
| TC-PAY-008-32 | The bank is paid more than nothing (E19) | An invoice of 100 00 | A credit adjustment of 100 00; of 99 99 | `422`; `201` | `PAY_BANK_AMOUNT_NOT_POSITIVE`; then the payment | api |
| TC-PAY-008-33 | The destination bank fits the method (E18, BR-PAY-042) | Suppliers of the paying bank, of another bank and with no bank code | ACH to the same bank; to another; electronic to another; to the same; ACH to no code; a cheque | `422` or `201` | `PAY_DESTINATION_BANK` with `reason` `SAME`, `DIFFERENT`, `UNKNOWN`; the cheque has no destination | api |
| TC-PAY-008-34 | A new payment is not by TRANSFERENCIA (BR-PAY-042) | | `method` `TRANSFERENCIA` | `400` | `NOT_ALLOWED_VALUE` on `method` | api |
| TC-PAY-008-40 | The adjustment's account proof (BR-PAY-043) | An expense account; a bank's; a system role's; a header; a dimension value inactive; an account inactive | The proof function for each | | True only for the first; false for the others | api |
| TC-PAY-008-41 | A required dimension the adjustment lacks (BR-PAY-043) | An expense account that requires a cost centre | The proof without and with it | | False, then true | api |
| TC-PAY-008-42 | An adjustment line on an account that cannot take it is refused at its insert (BR-PAY-043) | A pending payment | An `AJUSTE` line on a bank's account and on a system role's, as the owner | Refused | `supplier_payment_adjustment_line_check` with the text of its check | api |
| TC-PAY-008-43 | A new payment is not by TRANSFERENCIA, in the database (BR-PAY-042) | A pending payment | A copy by `TRANSFERENCIA` inserted as the owner | Refused | `supplier_payment_insert_check` with the text of its check | api |
| TC-PAY-008-44 | The payment's line numbers and the settings' checks (BR-PAY-043) | | The two checks' definitions; a prefix of letters; a second settings row; a delete; a version jump | Refused | Lines up to 100; `payment_setting`'s guards with their texts | api |
| TC-PAY-008-45 | The lines' agreement holds the adjustments (BR-PAY-043) | A pending payment's invoice | Hand-written payments: with 31 adjustments, with adjustments alone, a credit before a debit, a wrong bank amount, a wrong line count; two valid ones | Refused, or accepted | `supplier_payment_lines_agree` with the text of each check | api |
| TC-PAY-008-46 | The line checks (BR-PAY-043) | A pending payment's invoice | A line of kind `FONDO`; an adjustment with an invoice, with a description of 3, with no side; an invoice line with an account | Refused | `supplier_payment_line_kind_ck`, `supplier_payment_line_target_ck`, `supplier_payment_line_description_ck` | api |

### UC-PAY-009: Approve a supplier payment

**Goal:** A finance manager who did not prepare the payment approves it, and it is in the books at once.

**Description:** Moves a `PENDIENTE_APROBACION` payment to `CONTABILIZADO` with the round's single `APPROVE` step (`Approvals.approve`; the preparer cannot approve, BR-APR-002), when the supplier is still `ACTIVO` (BR-PAY-014) with its bank details verified for an electronic method (BR-PAY-015) and its payee still the one the payment was prepared for (BR-PAY-020), the bank account still active (BR-PAY-006) and still on the ledger account read at preparation (BR-PAY-018), and each amount still within its invoice's balance less the other pending payments (BR-PAY-013). In the same transaction it posts the entry `EG` through `ledger.api.Postings`, dated the payment date (BR-PAY-018): one debit per invoice on the payables account that invoice's entry credited, with that line's dimensions (copied values, not refused for being inactive now, nor for a dimension the account requires now: BR-JRN-015), and the credit of the total on the bank account's ledger account; marks the bank account as having movements (BR-TRE-008); and lowers the supplier's balance by the total (C-004). A closed period refuses it and the payment stays pending.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" on a pending payment's page (from "Por aprobar"), confirms |

**Preconditions:** Permissions `payment.read` and `payment.approve`; the payment is `PENDIENTE_APROBACION`; an open accounting period for the payment date.

**Postconditions (Success):** Status `CONTABILIZADO` with `entry_id`; the round `APPROVED` with the `APPROVE` step by the approver; `version` one higher; its entry `POSTED` with type `EG`, origin `PURCHASING`, document `SUPPLIER_PAYMENT` and purpose `MAIN`, the next number of `EG` for the payment date's year, `reference` the PAG number; each invoice's balance lower by its amount; `supplier_balance` lower by the total; the bank account's `has_movements` set; an `audit_event` `supplier_payment.approve` (INFO) with the number, the total, the entry's number and the payee paid (`beneficiary`, `bankName`, and `bankAccountNumber` masked to its last four characters, BR-PAY-020), and the ledger's `journal_entry.post`.

**Rules:** BR-PAY-006, BR-PAY-013, BR-PAY-014, BR-PAY-015, BR-PAY-017, BR-PAY-018, BR-PAY-020, BR-TRE-008, BR-APR-001, BR-APR-002, BR-APR-005, BR-SUP-003, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-JRN-015, BR-PER-004, BR-NUM-001, BR-DIM-002, BR-PAY-045

**Prototype:** the posting `bba18PostPayment` L5837 (there at once, from the modal); the plan 'PAY' L6791. Deliberate differences: rows of "Prototype parity", "Payments".

**Lock order:** the payment → its round → its invoices in id order → the supplier → (since slice 14c-1) its advances in id order → the bank account `FOR NO KEY UPDATE` → `Postings.post` → the payment's status → the advances' status ("Entities", "The payments' lock order").

**Revision 14c-1** (2026-12-11; BR-PAY-045, BR-PAY-018 as revised): step 5 also locks the advances the payment's `ANTICIPO` lines pay and checks each again as UC-PAY-008 E15 and E16 do (another pending payment aside from this one); step 7 posts, for each `ANTICIPO` line in line order, a debit of its amount on the account the advance lives on, described "Anticipo {ANT}", with the advance's branch and no other dimension: at its first payment the account the role `ADVANCES` names (BR-COA-007; 112040105 "Cuentas por liquidar" in the demo, provisional a-52 a), written on the advance and kept from then on, so a later change of the role never moves an advance already paid. The bank credit is `bankAmount`. After the entry the advances turn `PAGADO`. The supplier's stored balance (C-004) falls by the `total` alone: an advance is no payable.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar"; the confirmation shows the supplier, the payee's bank details, the bank account, the method and reference and the total, and says the payment posts now; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-payments/{id}/approve` with `If-Match` |
| 3 | System | In one transaction: locks the payment `FOR NO KEY UPDATE` by its id; checks it is `PENDIENTE_APROBACION`, then the version |
| 4 | System | Adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002 and closes the one-step round `APPROVED`; BR-APR-001, BR-PAY-017) |
| 5 | System | Locks its invoices `FOR NO KEY UPDATE` in id order; locks the supplier (`Suppliers.lock`) and checks it is `ACTIVO` (BR-PAY-014) and, for an electronic method, that its bank details are verified (BR-PAY-015); computes the fingerprint of the supplier's payee as it is now and checks it is the payment's (BR-PAY-020; a payment prepared before 2026-11-24 has none and is refused too, E11) |
| 6 | System | Locks the bank account `FOR NO KEY UPDATE` through `BankAccounts.markUsed(id, bank_ledger_account_id)`, which answers its state and, only when it is active (BR-PAY-006) and still names the payment's `bank_ledger_account_id` (BR-PAY-018), sets `has_movements` when not set (BR-TRE-008); otherwise nothing is written and E6 or E7 answers; checks under the invoices' locks that each amount is still within the invoice's balance less the other pending payments (BR-PAY-013; it holds while pending amounts hold, and the database checks it at commit) |
| 7 | System | Reads each invoice's entry's credit line (`Postings.lines`: its payables account and dimensions); posts the entry through `Postings.post` (UC-JRN-001's checks: accounts posting and active, the dimensions each line requires and their state, but the active and the required-dimension checks of the copied debit lines, BR-JRN-015, the period of the payment date open under a shared lock, the next `EG` number of the year; BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001): dated the payment date, `reference` the PAG number, `concept` "Pago {PAG} · {razón social} · {método} {referencia}" (cut at 200 characters), lines 1 to n the debits of the payment's lines in line order on each invoice's payables account with that account's line's branch, cost centre, business line and project (description "Aplicación factura {CMP}"; none filled in, BR-DIM-002), line n + 1 the credit of the total on the stored ledger account with no dimension (description "{método} · {referencia}") |
| 8 | System | Sets `CONTABILIZADO` with the entry, raising the version (the balance trigger lowers `supplier_balance`); inserts the `audit_event` `supplier_payment.approve` |
| 9 | System | Answers `200` with the payment and the new `ETag` |
| 10 | Web | Shows "Se aprobó y contabilizó el pago {número} con la partida {partida}." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.approve` |
| 2 | Web | A user without it sees no "Aprobar" |

**E2: Wrong status** (at Step 3) `PAY_PAYMENT_STATUS_INVALID` (BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment is not `PENDIENTE_APROBACION` (approved, rejected or voided, also when two approvals run at once and the other got there first). Answers `409` with `params.status`; nothing changes |
| 2 | Web | Reloads the payment |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The approver prepared the payment (the administrator included; a payment has no edit, so the role is `SUBMITTER`). Answers `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes |
| 2 | Web | "Aprobar" was already disabled with "Usted preparó este pago" |

**E4: Supplier not active** (at Step 5) `PAY_SUPPLIER_NOT_ACTIVE` (BR-PAY-014, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier left `ACTIVO` since the preparation (a sensitive change sent it back to approval, BR-SUP-001). Answers `422` with `params.supplier` and `params.status`; nothing changes: the payment stays pending, to be approved once the supplier is approved again, or rejected |
| 2 | Web | Says the supplier must be approved again before it is paid |

**E5: Bank details not verified** (at Step 5) `PAY_BANK_NOT_VERIFIED` (BR-PAY-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An electronic payment whose supplier's "datos bancarios verificados" is no longer set. Answers `422` with `params.method`; nothing changes |

**E6: Bank account inactive** (at Step 6) `PAY_BANK_ACCOUNT_INACTIVE` (BR-PAY-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account was deactivated since the preparation (UC-TRE-004). Answers `422`; nothing changes |
| 2 | Web | Says the payment must be rejected and prepared again from an active bank account |

**E7: The bank account's ledger account changed** (at Step 6) `PAY_BANK_ACCOUNT_CHANGED` (BR-PAY-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account had no movements and its ledger account was changed since the preparation (UC-TRE-004), so the account the payment would credit is not the one it was prepared with. Answers `409`; nothing changes |
| 2 | Web | Says the payment must be rejected and prepared again |

**E8: The posting is refused** (at Step 7) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-015, BR-PAY-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for the payment date (`409`), the period closed (`409`, `year` and `month`), the bank's ledger account inactive (`422`, its code), a dimension the bank's ledger account requires (`422`, `line` n + 1, the bank line, which carries none). A payables account or a dimension value of a debit line deactivated since the invoice was recorded is not refused (BR-JRN-015, user decision 2026-11-23), nor a dimension the payables account requires now that the invoice's line did not carry (user decision 2026-11-24): the payment clears the payable where it was booked. Nothing changes and no number is taken: the payment stays pending Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the ledger's message for the code; for a closed period, that the payment can be approved once the period is open, or rejected and prepared again with another date |

**E9: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the payment is still pending: `412` with `params.current`; no `If-Match`: `428`; an unknown id, another tenant's, or not a UUID: `404` |
| 2 | Web | On `412` reloads the payment |

**E10: Waited too long for a lock** (at Steps 3 to 8) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds an invoice, the supplier, the bank account, the `EG` counter or the period (a close) past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E11: The payee changed since the preparation** (at Step 5) `PAY_PAYEE_CHANGED` (BR-PAY-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is `ACTIVO` but its beneficiary (or legal name standing in for it), bank, account type or account number differ from those the payment was prepared for (changed, verified and approved again since, BR-SUP-001): the money would go to a payee neither the preparer nor the approver chose. A payment prepared before 2026-11-24 has no stored payee and answers the same (the check fails closed). Answers `409`; nothing changes: the payment stays pending, to be rejected and prepared again |
| 2 | Web | Says the supplier's bank details changed since the payment was prepared, and that it must be rejected and prepared again |

**E14: An advance that can no longer be paid** (at Step 5, since slice 14c-1) `PAY_ADVANCE_NOT_ALLOWED`, `PAY_ADVANCE_STATUS_INVALID`, `PAY_ADVANCE_IN_USE` (BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-PAY-008 E15 and E16 read again under the locks; the payment stays pending |

**E15: No account for the advances** (at Step 7, since slice 14c-1) `PAY_SYSTEM_ACCOUNT_MISSING` (422) (BR-COA-007, BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An advance paid for the first time and the role `ADVANCES` names no account: answers `422` with `params.role` `ADVANCES`; nothing changes |

**E16: The advance's account cannot take its debit** (at Step 7, since slice 14c-1) `PAY_ADVANCE_NOT_ALLOWED` (422) with `params.reason` `ACCOUNT` (BR-PAY-018, BR-JRN-015)

**E17: An adjustment's account cannot take it now** (at Step 7, since slice 14b-5) `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (422), as UC-PAY-008 E17: the accounts read shared until the posting; the ledger exempts a payment's debits from the active and required-dimension checks (BR-JRN-015) and an adjustment copies nothing, so the database proves its debit's account itself at the approval (`supplier_payment_adjustment_guard`) (BR-PAY-043)

**E18: The banks do not fit the method now** (at Step 6, since slice 14b-5) `PAY_DESTINATION_BANK` (422), as UC-PAY-008 E18, against the bank codes now (a supplier's bank changed after the preparation restarts its approval, BR-SUP-001) (BR-PAY-042)

**Revised by slice 14d-2 (BR-PAY-052):** the sources the lines name are locked before the invoices and read again; the entry's debits follow UC-PAY-008's order (a `REGULARIZACION` debit copies the note's credit line, the offsets credit the note's supplier-side account with the note's branch, after the credit adjustments and before the bank line).

**E19: A source no longer open** (under the locks) `PAY_OFFSET_ABOVE_OPEN` (422), as UC-PAY-008 E21 against what the other payments hold now; the payment stays pending (BR-PAY-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account the advance lives on (or the role's, at its first payment), read `FOR SHARE`, is not an active posting account or requires a dimension (the debit carries the advance's branch alone): answers `422` with `params.advance` and `params.account`; nothing changes. The ledger exempts a payment's debits because they copy their invoices' credit lines (BR-JRN-015); an advance's debit copies nothing, so the payment checks it itself |

#### Alternative Flows

**A1: The database keeps the payment, its lines, its round and its entry** (at Step 8) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Whoever writes them (the application or a data fix), the guards and deferred checks of "Entities" ("The payments' triggers and checks") refuse a status the round does not allow, a total that is not the lines', amounts above an invoice's total, an entry that does not agree with the payment, a posted payment whose bank account has no movements or another ledger account, and a second live cheque number. TC-PAY-009-09 breaks each one as the owner role |

**A2: An invoice paid in full** (at Step 8) (BR-PAY-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An invoice whose balance reaches 0 stays `CONTABILIZADA`; UC-PAY-001 leaves it out of `open=true` and UC-PAY-005 out of the aging |
| 2 | Web | Its page and the list show "Pagada" |

#### API Endpoint

`POST /api/v1/supplier-payments/{id}/approve`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used: the version guards it (a second call finds the payment `CONTABILIZADO` and answers `409 PAY_PAYMENT_STATUS_INVALID`), as for every action on a document here.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the payment with `status` `CONTABILIZADO`, `round` `{ "status": "APPROVED", "closedBy": "<the caller>" }`, `decidedBy` the caller, `entry` `{ "number": "EG-2026-000012", "status": "POSTED" }`, `payee` `null`, and its `lines` with each invoice's `balance` after the payment (0 and 200000 for the sample of UC-PAY-008). The entry: line 1 debits the payables account of `CMP-2026-000001`'s entry 649600, line 2 that of `CMP-2026-000004` 200000, line 3 credits `111020101` 849600.

**Error codes:** `PAY_PAYMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_BANK_NOT_VERIFIED` (422), `PAY_PAYEE_CHANGED` (409), `PAY_BANK_ACCOUNT_INACTIVE` (422), `PAY_BANK_ACCOUNT_CHANGED` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-009-01 | Approve on screen | A payment of one invoice the spec prepares as the treasurer | The finance manager opens "Por aprobar", the payment, "Aprobar", confirms | The notice with the entry's number; the page "Contabilizado" with the entry as a link | The invoice's page shows its balance lower and the payment under "Pagos"; the bank account's page (UC-TRE-002) shows the balance lower; in `finally` the payment is voided (UC-PAY-010) and the invoice voided | e2e |
| TC-PAY-009-02 | Approval posts the entry and lowers the balances (UC-PAY-001, UC-PAY-002, UC-TRE-002) | The payment of TC-PAY-008-02, prepared by A; invoices with the branch and a cost centre | B approves | `200`, `ETag: "2"` | `CONTABILIZADO`; the entry `EG-<year>-…` `POSTED`, origin `PURCHASING`, `document` `{ SUPPLIER_PAYMENT, id, MAIN }`, `reference` the PAG number, dated the payment date; three lines: 649600 and 200000 debited to the `SUPPLIERS` role's account with each invoice's branch and cost centre, 849600 credited to `111020101` with none; UC-PAY-001: `balance` 0 and 200000, `pendingPayments` 0, the first not in `open=true`; UC-PAY-002 `payments` with the PAG number and the amount (and `null` for a reader without `payment.read`); `supplier_balance` 849600 lower; the bank account's `hasMovements` true (UC-TRE-002); round `APPROVED`, `closedBy` B | api |
| TC-PAY-009-03 | The payables account the invoice credited | A supplier with its own payables account P1 when an invoice was recorded; then P2 (a sensitive change, approved again) | Prepare and approve a payment of that invoice | `200` | The debit line is on P1, the account the invoice's entry credited, not P2 nor the role's | api |
| TC-PAY-009-04 | The preparer cannot approve | A payment prepared by the administrator; one prepared by A, A given `payment.approve` | The administrator approves the first; A approves the second | `422 APR_SEGREGATION_OF_DUTIES` with `params.step` `APPROVE` and `params.role` `SUBMITTER` twice | Nothing changed: still pending, round `OPEN`, no entry, no number taken | api |
| TC-PAY-009-05 | The supplier or its bank details changed since | A pending electronic payment whose supplier then changed its beneficiary (back to `PENDIENTE_VALIDACION`); another whose supplier's "datos bancarios verificados" was unset (UC-SUP-004) | B approves each | `422 PAY_SUPPLIER_NOT_ACTIVE` with `status` `PENDIENTE_VALIDACION`; `422 PAY_BANK_NOT_VERIFIED` with `method` | Both still pending; no entry | api |
| TC-PAY-009-06 | The bank account changed since, and its ledger account frozen after (UC-TRE-004) | A pending payment from bank account K (no movements) whose ledger account was then changed; another from K2, then deactivated; another from K4 (no movements), then deactivated, and a new bank account created on K4's ledger account; a fourth from K3, approved | B approves the first three; then K3's ledger account is changed (UC-TRE-004) | `409 PAY_BANK_ACCOUNT_CHANGED`; `422 PAY_BANK_ACCOUNT_INACTIVE` twice (never a `500` from the ledger account's unique index); the change `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS` | The first three still pending, K, K2 and K4 still without `hasMovements`; K3 `hasMovements` true after the approval; no bank movement exists for any (UC-TRE-005 lists none: BR-TRE-004) | api |
| TC-PAY-009-07 | The posting is refused, and the copied values are not (BR-JRN-015) | A pending payment dated in a closed period (since slice 13b it posts late in the current month, January 2027, a year not opened: `409 JRN_PERIOD_MISSING` for 2027); one dated in a month with no period; one whose invoice's cost centre was deactivated; one whose supplier's own payables account (the invoice's credit) was deactivated as the owner role; one from a bank account whose ledger account was deactivated as the owner role | B approves each | `409 JRN_PERIOD_CLOSED`; `409 JRN_PERIOD_MISSING`; `200` twice, the debit on the deactivated cost centre and payables account; `422 JRN_ACCOUNT_INACTIVE` with the bank's code | The refused ones still pending, round `OPEN`, no entry, no `EG` number taken; `supplier_balance` lower only by the two posted | api |
| TC-PAY-009-08 | Wrong status, stale and missing version, not found, no permission | An approved payment; a rejected one; a voided one; a pending one at version 1 | B approves each of the first three; `If-Match: "0"`; no header; another tenant's id; as the treasurer (no `payment.approve`) | `409 PAY_PAYMENT_STATUS_INVALID` with `params.status` three times; `412` with `params.current`; `428`; `404`; `403` with `payment.approve` | Nothing changed | api |
| TC-PAY-009-09 | The database keeps the payment, its lines, its round and its entry | A pending, a posted and a voided payment | As the owner role: a payment inserted `CONTABILIZADO`, or with another payment's round; set to `CONTABILIZADO` while its round is `OPEN`, to `RECHAZADO` while it is `APPROVED`; an `ANULADO` payment set back; the total, the supplier, the bank account, the reference or a line changed; a line deleted; a `total` that is not the lines' sum; a line of another supplier's invoice; lines whose pending and posted amounts exceed the invoice's total; an invoice set to `ANULADA` with a posted payment; the payment's entry voided alone by SQL; an entry inserted naming the payment; a posted payment whose entry credits another account, or whose bank account has `has_movements` false; a `PAYMENT` round inserted with `step_count` 2, or a second round of a payment; a `VALIDATE` step on a `PAYMENT` round; BR-JRN-015's narrowness: a payment's entry whose debit line is on an inactive account, or carries an inactive cost centre, that is not its invoice's credit line's, one whose bank credit is on an inactive account, one naming no payment, and a manual entry's debit on the inactive account (an approval written by hand as the application writes it passes first); since 2026-11-24: with the payables account and another account set to require a cost centre, a payment's debit on the other account (not a copy), and a manual entry's line on it without one, then the copy with no cost centre written by hand (it passes); a payment inserted without `payee_fingerprint`, and the fingerprint changed | The database refuses each at commit or at once | The guards and the deferred checks name the failure; no update or delete grant for the application role on the payment lines (ADR-0017, BR-PAY-013, BR-PAY-017, BR-PAY-018, BR-TRE-008) | api |
| TC-PAY-009-10 | Dates of the entry and the number | The test clock moved to 2027-01-05; the periods of December 2026 and January 2027 open; a payment dated 2026-12-31 prepared on 2027-01-05 | B approves it | `200` | `PAG-2026-…`; the entry in the 2026 `EG` series dated 2026-12-31; UC-PAY-005 at 2026-12-31 counts it | api |
| TC-PAY-009-11 | The payment's entry in the journal (UC-JRN-002, UC-JRN-003, UC-JRN-004) | A posted payment | `GET /journal-entries?type=EG`; `GET` its entry; `POST /journal-entries/{id}/void` with `journal.void` | The entry listed with `origin` `PURCHASING`; `document` `{ type: SUPPLIER_PAYMENT, id, purpose: MAIN }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `SUPPLIER_PAYMENT` and `documentId` | The entry stays `POSTED` | api |
| TC-PAY-009-12 | Concurrency on one bank account and one supplier | Two pending payments of two suppliers from bank account K, which has no movements yet; a pending payment and a change of K2's ledger account (UC-TRE-004); two pending payments of one supplier | Both approved at once; the approval and the change at once; both approved at once | Both `200`, no deadlock; either the approval and then `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (or `412 VERSION_CONFLICT`: marking the account raises its version, which the change checks first), or the change and then `409 PAY_BANK_ACCOUNT_CHANGED`; both `200` | `supplier_balance` lower by both totals; `has_movements` set once and never unset | api |
| TC-PAY-009-13 | Audit events | none | Approve a payment; approve a transfer to a supplier with bank details | `200` twice | One `audit_event` `supplier_payment.approve` INFO with `number`, `total` and `entry` in `after`, `before` and `after` status; the ledger's `journal_entry.post`; the transfer's event names `payee` with `beneficiary` (the legal name, no beneficiary set), `bankName` and `bankAccountNumber` `****` and its last four characters, never the whole number (BR-PAY-020) | api |
| TC-PAY-009-14 | The payee changed since the preparation (BR-PAY-020) | Two pending transfers of two suppliers with verified bank details | The first supplier's account number changed with `bankVerified` true, validated and approved again (UC-SUP-004..006); the second's credit days changed and approved again; B approves each; then the first rejected and prepared again, and approved; then a pending payment whose stored payee is removed by the owner (a payment from before 2026-11-24) | `409 PAY_PAYEE_CHANGED`; `200`; the new one `200`; the one without a payee `409 PAY_PAYEE_CHANGED` | The first still pending, round `OPEN`, no entry | api |
| TC-PAY-009-15 | A payables account that requires a dimension now (BR-JRN-015) | A pending payment of an invoice with no cost centre; another from bank account `111020102` | The `SUPPLIERS` role's account set to require a cost centre (owner); B approves the first; `111020102` set to require one; B approves the second | `200`, the debit on the role's account with no cost centre; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2 | The second still pending | api |
| TC-PAY-009-16 | Approval posts the ISR and creates the withholding (BR-PAY-005, BR-PAY-025; slice 14a) | A prepared payment of one invoice of Q11 200.00 with IVA, supplier OPCIONAL_SIMPLIFICADO in AUTO | Approve it | `200`; an entry of three lines: the debit, the ISR credit on `ISR_WITHHELD` with no dimension (Q500.00), the bank credit of Q10 700.00 last; a withholding `PENDIENTE_SAT` with its base, month and due date | The invoice's balance falls by the gross amount; its `isr.withheld` is the withholding | api |
| TC-PAY-009-17 | A withholding of 0 | The same with `isrAmount` 0 and a reason | Approve it | The entry has the debit and the bank credit of the whole total; no withholding row | `isr_total` 0 | api |
| TC-PAY-009-18 | Two invoices with ISR | Two invoices of one supplier, Q11 200.00 and Q22 400.00 | Approve one payment of both | Five lines: two debits, the two ISR credits in line order, the bank credit last; two withholdings numbered by line | The entry balances | api |
| TC-PAY-009-19 | The fiscal profile is read again at approval (E12, BR-PAY-026) | A prepared payment; the supplier's profile then marked not verified | Approve it | `422 PAY_SUPPLIER_FISCAL_NOT_VERIFIED` | The payment stays pending; no withholding | api |
| TC-PAY-009-20 | The database freezes the withholding (BR-PAY-005) | A posted payment with its withholding | As the owner role, change its amount or month, delete it, jump its state, change its line's ISR | Each refused | The certificate columns alone accept an update | api |
| TC-PAY-009-21 | The approval debits the advance's account with its branch and pays it (slice 14c-1) | An invoice of 300 000; an advance of 500 000 at branch 2; the role `ADVANCES` on 112040105 | Prepare and approve one payment of both | `200` | The entry of 800 000: the payables debit of 300 000, the debit of 500 000 on 112040105 with branch 2, the bank credit of 800 000; the advance `PAGADO` on 112040105; the supplier's balance down by 300 000 only; C-004 without drift | api |
| TC-PAY-009-24 | An advance's line first, then an invoice with ISR | A posted payment whose line 1 pays an advance and line 2 an invoice of a supplier whose ISR is withheld | Read its entry; void it | The advance's debit, the invoice's debit, the ISR credit and the bank's credit of total - ISR + advance, in that order; the withholding on line 2; after the void the advance `PENDIENTE_PAGO`, the withholding `ANULADA` and the invoice's balance back | The C-004 drift empty | api |
| TC-PAY-009-23 | The advance's account requires a dimension or is inactive (E16) | A prepared payment of an advance; the role's account set to require a cost centre | Approve it; then the requirement lifted | `422 PAY_ADVANCE_NOT_ALLOWED` with `reason` `ACCOUNT`; then `200` | The advance `PENDIENTE_PAGO` after the refusal | api |
| TC-PAY-009-22 | No account for the advances (E15) | The role `ADVANCES` names no account; a prepared payment of an advance | Approve it | `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `ADVANCES` | The advance `PENDIENTE_PAGO` | api |
| TC-PAY-009-30 | The destination bank is checked again at the approval (E18, BR-PAY-042) | An ACH payment to a supplier of another bank, pending | The paying account's bank code is changed to the supplier's; the approval | `422` | `PAY_DESTINATION_BANK` with `params.reason` `SAME`; the payment stays pending | api |
| TC-PAY-009-31 | An adjustment's account closed after the preparation (E17, BR-PAY-043) | A payment with a debit adjustment, pending | The adjustment's account is deactivated; the approval | `422` | `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` with `params.reason` `INACTIVE` | api |
| TC-PAY-009-32 | The payee's bank code is part of the fingerprint (E11, BR-PAY-020; security review of 14b-5) | An ACH payment to a supplier of bank BAC, pending | The supplier's bank code is changed to GYT and the supplier approved again; the approval | `409` | `PAY_PAYEE_CHANGED`; the payment stays pending, it is rejected and prepared again | api |
| TC-PAY-009-33 | A payment prepared under the earlier four-field fingerprint is refused (E11) | A payment pending with the hash that had no bank code, and a control one written with it | The approvals | `409` | The earlier one answers `PAY_PAYEE_CHANGED` (never a 500) and stays pending; the control one is approved | api |
| TC-PAY-009-40 | The database proves the adjustments at the approval (BR-PAY-043) | A payment with a debit adjustment, pending | The adjustment's account is deactivated; the status set to `CONTABILIZADO` as the owner | Refused | `supplier_payment_adjustment_guard` with the text of its check | api |
| TC-PAY-009-41 | The entry's agreement holds the adjustment (BR-PAY-043) | A hand-written payment with one debit adjustment | Entries written by hand: the adjustment on another account, on another cost centre, with another total; the entry as the application writes it | Refused; accepted | `supplier_payment_entry_agrees` with the text of each check | api |

### UC-PAY-010: Void a supplier payment

**Goal:** A finance manager cancels a posted payment made by mistake, without erasing it.

**Description:** Voids a `CONTABILIZADO` payment with a reason (BR-PAY-019). In one transaction: reverses its entry through `ledger.api.Postings.voidFor` (BR-JRN-014), dated like the entry, so a closed period refuses the void (BR-JRN-005); raises its invoices' balances and the supplier's balance back by its amounts. The payment stays listed as `ANULADO` with its number (BR-NUM-002) and its cheque number (BR-PAY-016); the bank account keeps its movements. Later payments of the same invoices do not limit it. A pending payment is rejected instead (UC-PAY-011).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular pago" on a posted payment's page, writes the reason and confirms |

**Preconditions:** Permissions `payment.read` and `payment.void`. The user did not prepare the payment (BR-APR-007; its approver may void it). The payment is `CONTABILIZADO`. The period of its date is open.

**Postconditions (Success):** The payment `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); each invoice's balance higher by its amount; `supplier_balance` higher by the total; an `audit_event` `supplier_payment.void` (INFO) with the number, the reason and the reversal's number, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-PAY-019, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-NUM-002, BR-APR-005, BR-APR-007, BR-TRE-013, BR-PAY-045

**Prototype:** none: the prototype voids no payment (`anularPartida` L758-774 is not wired to payments).

**Lock order:** the payment `FOR NO KEY UPDATE` → its invoices in id order → the supplier → (since slice 14c-1) its advances in id order → `Postings.voidFor` ("Entities", "The payments' lock order").

**Revision 14c-1** (2026-12-11; BR-PAY-045, BR-PAY-019 as revised): the void puts each advance its `ANTICIPO` lines paid back to `PENDIENTE_PAGO`, keeping the account it lives on, so a new payment of it debits the same account. Each must still be `PAGADO` (E12). Since stage b the void is refused while a posted invoice applies an advance it paid (E13, `PAY_ADVANCE_IN_USE`); stage c adds a live refund.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018, c-82 c): the void releases an `ACH` or `ELECTRONICO` payment's reference in the bank reference registry, so another document may use it; a voided cheque keeps its number (BR-PAY-016).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular pago"; the dialog names the payment and its entry, says the entry will be reversed and the invoices' balances restored, and that the payment stays visible as annulled; asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/supplier-payments/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the payment `FOR NO KEY UPDATE` by its id; checks the user did not prepare it (E9), that it is `CONTABILIZADO`, then the version; locks its invoices in id order and the supplier (`Suppliers.lock`); reverses the entry through `Postings.voidFor(SUPPLIER_PAYMENT, id, reason)` (the period shared and open, the next `RV` number, the reversal on the entry's date, UC-JRN-004 step 5); sets the payment `ANULADO` with the reason, who and when, raising its version (the balance trigger raises `supplier_balance`); inserts the `audit_event` |
| 5 | System | Answers `200` with the payment and the new `ETag` |
| 6 | Web | Shows "Se anuló el pago." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.void` |
| 2 | Web | A user without it sees no "Anular pago" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Not posted** (at Step 4) `PAY_PAYMENT_STATUS_INVALID` (BR-PAY-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment is pending (it is rejected instead), rejected or already voided, also when two voids run at once and the other got there first. Answers `409` with `params.status`; nothing changes |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005, BR-PAY-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the payment's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Says the period is closed |

**E5: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the payment is still `CONTABILIZADO`. Answers `412` with `params.current` |
| 2 | Web | Reloads the payment |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E8: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period, or another writer of an invoice or the supplier, holds it past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

**E9: The preparer voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user prepared the payment (`created_by`, the round's submitter); its approver, who posted its entry, may void it, administrator included. Answers `422` with `params.document` `SUPPLIER_PAYMENT`; nothing changes. The database refuses it too (`supplier_payment_guard: `voided_by` equal to `created_by``) |
| 2 | Web | For its preparer, the payment's page shows "Anular pago" disabled with "Usted preparó este pago: debe anularlo otra persona." (UC-PAY-007) |

**E10: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment's bank line is matched in a `CERRADO` bank reconciliation: `Postings.voidFor` asks treasury's `ledger.api.EntryVoidHolds` after locking the entry, and treasury refuses. Tested under UC-TRE-013 (TC-TRE-013-09). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). A match in an `ABIERTO` reconciliation does not stop the void (the match then names a voided entry, UC-TRE-011 A2). Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) it refuses only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month (TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024, by a holder of `bank.approve`) |

**E12: An advance no longer paid by it** (at Step 4, since slice 14c-1) `PAY_ADVANCE_STATUS_INVALID` (409) (BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An advance the payment paid is not `PAGADO` under its lock (a state the database's checks keep from arising): answers `409` with `params.status` and `params.advance`; nothing changes |

**E13: An invoice applies the advance, or a refund returns part of it** (at Step 4, after E12, since slice 14c-1 stages b and c) `PAY_ADVANCE_IN_USE` (409) (BR-PAY-045, BR-PAY-032, BR-PAY-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A posted invoice applies an advance the payment paid, read under the advance's lock: `409` with `params.advance` and `params.document` (the invoice's number, the first by number); nothing changes. The invoice is voided (UC-PAY-004) first. Since stage c, with no such invoice, a live refund of the advance (`CONTABILIZADO`) holds it the same way, `params.document` its `RAN` number, the first by number; the refund is voided (UC-PAY-034) first, and the database refuses the payment's void while a live refund names it (`advance_agrees`). A waiting invoice that names it holds nothing (it applies at its posting, which then answers UC-PAY-012 E10 `PAY_ADVANCE_STATUS_INVALID`); the database refuses the advance's way back to `PENDIENTE_PAGO` while a posted invoice applies it (`advance_agrees`) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: An invoice paid again since** (at Step 4) (BR-PAY-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A later payment of the same invoice does not stop the void: the invoice's balance rises by this payment's amount and stays at most its total, since the posted and pending amounts never exceeded it (BR-PAY-013) |

#### API Endpoint

`POST /api/v1/supplier-payments/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it (a repeat finds the payment `ANULADO`). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "Se pagó desde la cuenta bancaria equivocada; se prepara de nuevo." }
```

**Sample Response** `200`, `ETag: "3"`: the payment with `"status": "ANULADO"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED`, `reversal` `{ "number": "RV-2026-000009" }`, and its `lines` with each invoice's `balance` raised back.

**Error codes:** `TRE_ENTRY_RECONCILED` (409, 10a), `PAY_PAYMENT_STATUS_INVALID` (409), `PAY_ADVANCE_STATUS_INVALID` (409, slice 14c-1), `PAY_ADVANCE_IN_USE` (409, slice 14c-1 stage b), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-010-01 | Void on screen | A payment the spec prepares as the treasurer and approves as the administrator | The finance manager: "Anular pago", a reason, confirm | The notice; the page reads "Anulado" with the reason and the reversal's number | The invoice's balance is back to its total on its page; the treasurer sees no "Anular pago"; in `finally` the invoice is voided | e2e |
| TC-PAY-010-02 | Void reverses everything (UC-PAY-001) | A posted payment of two invoices (849 600) | Void it | `200`, `ETag: "3"` | The entry `VOIDED` with a reversal `RV` on its date whose lines mirror it; `ANULADO`, `voidReason`, `voidedBy`; UC-PAY-001: both invoices back to their balances before, the first in `open=true` again; `supplier_balance` 849600 higher; the bank account keeps `hasMovements` | api |
| TC-PAY-010-03 | A posted payment stops the invoice's void, a voided one does not (UC-PAY-004 E4) | An invoice of 649 600 with a posted payment of 300 000 | The finance manager voids the invoice; voids the payment; voids the invoice again | `409 PAY_INVOICE_PAID` with `balance` 349600 and `total` 649600; `200`; `200` `ANULADA` | As the owner role, setting the invoice `ANULADA` while the payment is posted is refused at commit | api |
| TC-PAY-010-04 | Closed period, not posted, two at once | A posted payment in a closed period, with the current month closed too (since slice 13b: refused for the current month, then `200` once it reopens, the reversal dated today, BR-JRN-019); a pending one; a rejected one; a voided one; a posted one voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (no number taken); `409 PAY_PAYMENT_STATUS_INVALID` with `status` `PENDIENTE_APROBACION`, `RECHAZADO`, `ANULADO`; one `200` and one `409 PAY_PAYMENT_STATUS_INVALID` or `412` | One reversal only; `supplier_balance` raised once | api |
| TC-PAY-010-05 | Body and versions | A posted payment at version 2 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "1"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428` | Payment unchanged | api |
| TC-PAY-010-06 | Tenant isolation and no permission | A posted payment of tenant A | `POST` as a user of B with `payment.void`; as the treasurer (no `payment.void`) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `payment.void` | Nothing changes | api |
| TC-PAY-010-07 | The supplier's balance matches its invoices and payments (C-004, UC-PAY-005) | Three suppliers with invoices | Prepare payments across them; approve two (one in a burst with an invoice of the same supplier); reject one; void one; record one more invoice | Each `201` or `200` | After each step `supplier_balance` of each equals its live invoices' totals less its posted payments' totals; `supplier_balance_drift()` returns nothing; UC-PAY-005 at today totals each supplier at its stored balance; the application role cannot update the row | api |
| TC-PAY-010-08 | The aging at a past date subtracts the payments that counted then (UC-PAY-005, BR-PAY-007) | The test clock at D + 20; an invoice of 100 000 due on D; a payment of 40 000 dated D + 5, posted; one of 10 000 dated D + 10, posted and voided on D + 20; one of 20 000 dated D + 3, pending; a second invoice of the supplier paid in full on D + 2 | `GET /payables?asOf=` D + 4, D + 5, D + 12, D + 20 | Balances 100 000, 60 000, 50 000, 60 000 | The pending payment never counts; the voided one counts at D + 12 (voided after it), not at D + 20; the paid invoice is not counted in `invoiceCount` from D + 2 | api |
| TC-PAY-010-09 | Audit event | A posted payment | Void it | `200` | One `audit_event` `supplier_payment.void` INFO with `number`, the reason and the reversal's number; `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-PAY-010-10 | The preparer cannot void it, the approver can (E9, BR-APR-007) | A payment prepared by a person holding `payment.prepare` and `payment.void`, approved by the finance manager | The preparer voids it; then the finance manager | `422 JRN_VOID_BY_AUTHOR` with `document` `SUPPLIER_PAYMENT`; then `200` | After the refusal the payment `CONTABILIZADO`, its entry `POSTED`, the invoice's balance 0, no `supplier_payment.void`; after the void the balance back | api |
| TC-PAY-010-11 | The database refuses the preparer's void (BR-APR-007) | A posted payment | As the owner role, the void's `UPDATE` (`ANULADO`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `supplier_payment_guard` | api |
| TC-PAY-010-12 | The void turns the withholding `ANULADA` (BR-PAY-005; slice 14a) | A posted payment with an ISR line | Void it; pay the invoice again | `200`; the withholding `ANULADA`, the invoice's balance whole again | The second payment withholds anew: the invoice's rows read `ANULADA`, `PENDIENTE_SAT` | api |
| TC-PAY-010-13 | The void is refused while a withholding is in a payment to SAT (E11, BR-PAY-028) | A posted payment with an ISR line whose withholding is in a pending, then in a posted payment to SAT | Void the supplier payment each time | `409 PAY_ISR_WITHHELD_PAID` with `params.satPayment` (the `PSA` number) and `params.status` (`EN_PAGO_SAT`, then `PAGADA_SAT`) | The payment stays `CONTABILIZADO`, the withholding unchanged | api |
| TC-PAY-010-14 | The void goes through once the payment to SAT is rejected | The same, the payment to SAT rejected | Void the supplier payment | `200`; the withholding `ANULADA` | | api |
| TC-PAY-010-15 | The void frees an electronic reference, not a cheque's number (slice 14b) | A posted `ACH` payment `ACH-55` and a posted cheque `901` from one bank account | Void both; prepare `ACH` `ACH-55` and a cheque `901` from the account | `200` twice; `201`; `409 PAY_CHEQUE_DUPLICATE` | The first payment's registry row released with `released_by` | api |
| TC-PAY-010-16 | The void gives the advance back, its account kept (slice 14c-1) | A posted payment of an advance; then the role `ADVANCES` moved to another account | Void it; pay the advance again | `200`, `201`, `200` | The advance `PENDIENTE_PAGO` with balance 0 and its account 112040105; the second entry debits 112040105, not the role's new account; the advance `PAGADO`; C-004 without drift | api |
| TC-PAY-010-17 | The database keeps a payment's advance lines and amounts (BR-PAY-045) | A prepared payment of an advance | As the owner role: change its `bank_amount`; insert an `ANTICIPO` line with ISR; one naming an invoice and an advance | Each refused | `bank_amount` unchanged | api |
| TC-PAY-010-18 | No void of an advance's payment while an invoice applies it (E13) | An advance paid; an invoice applying 100 000 of it | Void the payment; void the invoice, then the payment | `409 PAY_ADVANCE_IN_USE` with the advance and the invoice's numbers; `200`, `200` | The payment stays `CONTABILIZADO` while refused; the advance `PENDIENTE_PAGO` at the end; no drift | api |
| TC-PAY-010-19 | No void of the payment that paid an advance a live refund returns (E13, revision 14c-1 stage c, BR-PAY-031) | A refund of 30 000 | Void the payment; void the refund; void the payment | `409 PAY_ADVANCE_IN_USE` naming the refund; `200`; `200` | The advance `PENDIENTE_PAGO` again | api |

### UC-PAY-011: Reject a supplier payment

**Goal:** A finance manager who did not prepare the payment turns it down with the reason, freeing what it held.

**Description:** Moves a `PENDIENTE_APROBACION` payment to `RECHAZADO` with a reason (1 to 500 characters), closing the round `REJECTED` (`Approvals.reject`; the preparer cannot reject, BR-APR-002). Nothing is posted; the amounts it held on its invoices and its cheque number are free again (BR-PAY-013, BR-PAY-016); it keeps its `PAG` number, so the series has no gap (BR-NUM-002). A rejected payment is terminal: the treasurer prepares a new one (BR-PAY-017).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" on a pending payment's page, writes the reason, confirms |

**Preconditions:** Permissions `payment.read` and `payment.approve`; the payment is `PENDIENTE_APROBACION`.

**Postconditions (Success):** Status `RECHAZADO`; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; the invoices' `pendingPayments` lower by its amounts; an `audit_event` `supplier_payment.reject` (WARNING) with the number and the reason.

**Rules:** BR-PAY-017, BR-APR-002, BR-APR-005, BR-NUM-002

**Prototype:** none: the prototype has no approval of payments (the plan 'PAY' L6791 is text). Deliberate differences: rows of "Prototype parity", "Payments".

**Lock order:** the payment `FOR NO KEY UPDATE` → its round. The invoices are not locked: a rejection only lowers what is held, and every writer that raises it locks the invoice.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the rejection releases the payment's reference in the bank reference registry, a cheque's number too (BR-PAY-016).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; a dialog asks for "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/supplier-payments/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the payment by its id; checks it is `PENDIENTE_APROBACION`, then the version |
| 4 | System | Adds the `REJECT` step with the reason (`Approvals.reject`, which applies BR-APR-002 and closes the round `REJECTED`); sets `RECHAZADO`; inserts the `audit_event` |
| 5 | System | Answers `200` with the payment and the new `ETag` |
| 6 | Web | Shows "Se rechazó el pago."; the page shows the reason |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.approve` |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person prepared the payment: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes |
| 2 | Web | "Rechazar" was already disabled with "Usted preparó este pago" |

**E4: Wrong status** (at Step 3) `PAY_PAYMENT_STATUS_INVALID` (BR-PAY-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The payment is not pending. Answers `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/supplier-payments/{id}/reject`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it. Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "El cheque se emitirá desde la cuenta de proveedores; preparar de nuevo." }
```

**Sample Response** `200`, `ETag: "2"`: the payment with `status` `RECHAZADO`, `round` `{ "status": "REJECTED", "closedBy": "<the caller>", "rejectionReason": "…" }`, `decidedBy` the caller, `entry` `null`, `payee` `null`.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_PAYMENT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-011-01 | Reject on screen | A payment the spec prepares as the treasurer | The finance manager opens it, "Rechazar", writes a reason, confirms | The notice; "Rechazado" with the reason | No action is left on the page; the treasurer's view shows the reason; the invoice is open again with nothing pending | e2e |
| TC-PAY-011-02 | Rejected with a reason, amounts and number freed | A pending cheque payment `000777` of 60 000 on an invoice of 100 000, prepared by A | B rejects with a reason; then a payment of 100 000 on the invoice and a cheque `000777` from the same bank account | `200`, `RECHAZADO`; then `201` | Round `REJECTED` with the reason on its `REJECT` step; one `audit_event` `supplier_payment.reject` WARNING with the reason; no entry; the `PAG` series' last value unchanged by the rejection (the payment keeps its number) | api |
| TC-PAY-011-03 | The preparer cannot, reason required, wrong status, tenant | A payment prepared by A at version 1; a posted payment; a payment of tenant B | A rejects; B rejects with `{}`, `{ "reason": "  " }` and 501 characters; B rejects the posted one; `If-Match: "0"`; no header; B's id as a user of A; as the treasurer | `422 APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `SUBMITTER`; `400` with `REQUIRED` twice and `TOO_LONG`; `409 PAY_PAYMENT_STATUS_INVALID`; `412`; `428`; `404`; `403` with `payment.approve` | The pending payment unchanged after each refusal | api |
| TC-PAY-011-04 | The rejection frees the reference (slice 14b) | A pending `ELECTRONICO` payment `E-1` | Reject it; prepare another `ELECTRONICO` `E-1` from the account | `200`; `201` | The registry's row released | api |

### UC-PAY-012: Authorise an invoice's differences

**Goal:** Someone other than the recorder accepts the differences of an invoice with its order, and the invoice posts now.

**Description:** Posts a `PENDIENTE_AUTORIZACION` invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-022, BR-PUR-009): under the invoice's lock it compares the invoice with its order again under the order's lock and, when the differences are those its round was opened on, approves the round (`Approvals.approve`), writes each line's authorised excess (its base quantity above its order line's pending, BR-PUR-004), and runs UC-PAY-003 steps 4, 5 and 8 to 11 under their locks: the supplier active, its ISR, IVA credit, credit limit and own accounts; the dimensions, products (active, for purchase) and line accounts; the accounts of the posting; then the entry `CO`, dated the invoice date (BR-PAY-012), the order's status from its posted invoices (BR-PUR-004) and the stock in, dated **the authorisation's business date** (BR-INV-011 as revised by the user 2026-12-07). The `CMP` number is not taken again. A bulk-recorded DTE (`OPEN_ORDER_NOT_BILLED`, UC-INT-005 A3) is authorised the same way and posts as the expense it was recorded as. The recorder never authorises, whoever submitted the round (BR-PAY-022, `segregationOfDuties(APPROVE, SUBMITTER)`), and the engine bars the round's submitter (BR-APR-002). An order under revision is held (user decision 2026-12-07 (a), BR-PUR-010): while a revision of the invoice's order is pending, the invoice is not authorised (E9), as no invoice of that order is recorded (UC-PAY-003 E20) or compared again (UC-PAY-014 E4); the revision is decided first. Stage 4 had let the authorisation through; the decision replaces that, so nothing posts on the order while its revision waits, and the revision's floor at approval (UC-PUR-013 E6) is a second line the API no longer reaches. Rejecting the differences (UC-PAY-013) and the discard (UC-PAY-015) are not held.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager (`LOG_GER`) or the administrator |
| Trigger | "Autorizar" on a waiting invoice's page (stage 5), confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.approve`; the invoice is `PENDIENTE_AUTORIZACION`; the caller did not record it; its order (when it bills one) has no pending revision (user decision 2026-12-07).

**Postconditions (Success):** The invoice `CONTABILIZADA` with its entry, its stock date (today), `posted_at` and `posted_by` the caller, `version` one higher; its round `APPROVED` with the `APPROVE` step; each line's `authorized_excess`; the order's status and version as UC-PAY-003 step 10 sets them; the stock movements; the supplier's balance raised by the total; an `audit_event` `supplier_invoice.authorize` (INFO) with the number, the entry's number, the order and its new status, and the number of differences authorised; the ledger's `journal_entry.post`.

**Revision 19a stage 2 (BR-AST-007, BR-AST-005):** when the invoice posts here, its `ACTIVO_FIJO` lines' accounts are checked again as an active class's asset account with BR-PAY-009's checks (`FixedAssetIntake.assetAccountsAmong`; refused as at recording, `REFERENCE_NOT_ALLOWED` on `lines[n].accountId`), and after the invoice turns `CONTABILIZADA` their `PENDIENTE` assets are created in the same transaction (`FixedAssetIntake.created`, UC-AST-004), dated the invoice date; none exists while the invoice waits.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-046):** a waiting invoice that names an advance applies it only now: after the supplier's lock the advance is locked `FOR NO KEY UPDATE` and checked again as UC-PAY-003 E25 (its balance read now, so another invoice may have consumed it meanwhile: E10), and the posting applies `min(total, balance)` with UC-PAY-003's lines and withholding; `advance_applied` and `advance_isr` are written with the posting. The audit event adds `advanceApplied` and `advanceIsr`. Tested by TC-PAY-012-13 and TC-PAY-012-14.

**Rules:** BR-PAY-022, BR-PUR-009, BR-PUR-004, BR-INV-011, BR-PAY-001, BR-PAY-003, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-INV-017, BR-APR-002, BR-APR-005, BR-PAY-032, BR-PAY-046

**Prototype:** none: V136 refuses an invoice that differs from its order ("Diferencia de precio: revise y autorice la orden antes de facturar.", L13572). Deliberate difference (D4, c-34 b).

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order → the supplier → (since slice 14c-1 stage b) the advance it names `FOR NO KEY UPDATE` → the dimensions `FOR SHARE` → the products (`fixInventory`) → the `CO` counter → `Postings.post` → the stock movements (the 12c list, "Design"). The round is written after the order's lock and before the posting.

**The excess, two invoices on one line** (reading of the 12c list, to be confirmed by the user): a line's excess is its base quantity above its order line's pending **as the authoriser saw it**, which already leaves out what other waiting invoices hold. On a line of 12 where A waits holding 6 and B bills 13, B's excess is 7; A, authorised after, still finds 6 pending (12 + 7 − 13) and posts, the order billed 19 against 12 + 7 (TC-PAY-012-02). Were A discarded instead, its 6 become pending again with no new authorisation: B's authoriser accepted billing 13 while 6 were held. Authorising on an order already `FACTURADA` keeps it `FACTURADA`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the invoice's page, reads "Diferencias con la orden" and clicks "Autorizar"; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/authorize` with `If-Match` and no body |
| 3 | System | In one transaction locks the invoice; checks it is `PENDIENTE_AUTORIZACION`, then the version; refuses its recorder (E3) |
| 4 | System | Locks the order (when it bills one) and checks it has no pending revision (E9); locks the supplier; runs UC-PAY-003 step 4's checks on the supplier |
| 5 | System | Compares the invoice with its order again (BR-PUR-009, its own held quantities left out) and checks the differences' fingerprint is its round's (E6) |
| 6 | System | Reads the invoice's dimension values `FOR SHARE` and checks them, its products and its line accounts as UC-PAY-003 step 5 (E5); approves the round (`Approvals.approve`, BR-APR-002); writes each line's authorised excess |
| 7 | System | UC-PAY-003 step 8's checks and accounts (credit limit, system and supplier accounts, the products' inventory accounts fixed); posts the entry dated the invoice date (UC-PAY-003 step 9) |
| 8 | System | Sets the invoice `CONTABILIZADA` with its entry, stock date, `posted_at` and `posted_by` (the balance trigger raises the supplier's balance); sets the order's status (BR-PUR-004); brings the stock in dated today (UC-PAY-003 step 11) |
| 9 | System | Inserts the `audit_event`; answers `200` with the invoice and its new `ETag` |
| 10 | Web | Shows "Se autorizó y contabilizó la factura {número} con la partida {partida}." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.approve` |
| 2 | Web | A user without it sees no "Autorizar" |

**E2: Wrong status** (at Step 3) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice is not `PENDIENTE_AUTORIZACION` (posted, voided, rejected or discarded). Answers `409` with `params.status`; nothing changes |

**E3: The recorder** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PAY-022, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded the invoice: `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes. The invoice's guard refuses it too |
| 2 | Web | (stage 5) "Autorizar" is disabled with "Usted registró esta factura" |

**E4: A check of the recording fails now** (at Steps 4, 6 and 7) `PAY_SUPPLIER_NOT_ACTIVE`, `PAY_WITHHOLDING_NOT_AVAILABLE`, `PAY_VAT_CREDIT_NOT_ALLOWED`, `PAY_CREDIT_LIMIT_EXCEEDED`, `PAY_SYSTEM_ACCOUNT_MISSING`, `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED`, `INV_PRODUCT_NOT_FOR_PURCHASE`, `INV_PRODUCT_KIND_CHANGED`, `VALIDATION_FAILED` (BR-PAY-022 with the rules UC-PAY-003 cites)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | What UC-PAY-003 answers for the same fault (E3 to E6, E10, E11, E16, E18, E19), read now: a supplier no longer active, a credit limit the total no longer fits (TC-PAY-012-05), an inactive dimension, product or line account (`VALIDATION_FAILED` on the stored field, as `lines[n].accountId`). Nothing is saved: the invoice still waits and its round stays open |

**E5: The posting is refused** (at Step 7) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, as UC-PAY-003 E12. The invoice date's month is held open while the invoice waits (BR-PER-005, UC-PER-003 E7), so `JRN_PERIOD_CLOSED` comes only from a month closed by a path the hold does not cover (TC-PAY-012-05 closes it as the owner); until slice 13's late posting the month must be reopened. Nothing is saved Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E6: The differences changed** (at Step 5) `PAY_DIFFERENCES_CHANGED` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The differences compared now are not those its round was opened on (their fingerprint): another invoice posted or was voided on the order line, or the order changed. Answers `409`; nothing is saved |
| 2 | Web | Reloads the invoice, whose differences show as they stand now, with "Comparar con la orden" in place of "Autorizar" and "Rechazar diferencia" (UC-PAY-002 answers `differencesChanged`) |
| 3 | User | Such an invoice can be neither authorised nor rejected (UC-PAY-013 E5). Since the user decision of 2026-12-07 (b) it is compared again (UC-PAY-014, TC-PAY-014-05, TC-PAY-014-06), as a rejected invoice is: it posts when it now matches the order, or waits in a new round; nobody retypes it. The comparison does not ask why the differences changed: an approved revision of the order (the decision's case), or another invoice of the order line posted or voided (TC-PAY-012-04). The discard (UC-PAY-015) stays open |

**E7: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` (also another company's invoice) |

**E8: The stock refuses the date, or waited too long** (at Step 8) `INV_MOVEMENT_BEFORE_LAST`, `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-003 E13 and E15: nothing is saved |

**E9: The order is under revision** (at Step 4) `PAY_ORDER_UNDER_REVISION` (BR-PUR-010, user decision 2026-12-07)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A revision of the invoice's order waits for its approval (UC-PUR-011), read under the order's lock: `409` with `params.revision` (its number); nothing changes, the round stays open (TC-PAY-012-07) |
| 2 | Web | "Autorizar" is disabled with "La orden {orden} tiene la revisión {n} pendiente" (UC-PAY-002 answers `orderPendingRevision`) |
| 3 | User | Once the revision is decided, authorises it: a rejected or withdrawn revision leaves its differences as they were; an approved one that changed them sends it to the comparison (E6) |

**E10: The advance can no longer be applied** (at Step 4, under the advance's lock; since slice 14c-1 stage b) `PAY_ADVANCE_NOT_ALLOWED` (422), `PAY_ADVANCE_STATUS_INVALID` (409) (BR-PAY-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-003 E25 (and E26, `PAY_SUPPLIER_FISCAL_NOT_VERIFIED`, when the supplier's fiscal profile lost its verification), read now: most often `BALANCE`, another invoice having consumed it since the recording; nothing changes, the round stays open. The invoice is discarded (UC-PAY-015) and recorded again |

#### Alternative Flows

**A1: An authorised excess** (at Step 6) (BR-PUR-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line billing more than its order line's pending writes the difference as its `authorized_excess`; the order line's pending grows by it, and the order is `FACTURADA` once every line's posted quantity reaches its quantity (TC-PAY-012-02). The excess commits only with the invoice `CONTABILIZADA` and its round `APPROVED` in the same transaction: a deferred check, `supplier_invoice_line_excess_tg` (`V20261207235010`, db-reviewer W4 of stage 3; TC-PAY-003-43 breaks it) |

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/authorize`: synchronous. **`If-Match` required**, no body. `Idempotency-Key` not used: the version guards it.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the invoice with `status` `CONTABILIZADA`, `entry` `{ "number": "CO-2026-000007", "status": "POSTED" }`, `stockDate` today, `postedBy` the caller, `differences` `null` and `rounds` `[{ "number": 1, "status": "APPROVED", "steps": [SUBMIT, APPROVE] }]`.

**Error codes:** `PAY_INVOICE_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_DIFFERENCES_CHANGED` (409), `PAY_ORDER_UNDER_REVISION` (409), `PAY_ADVANCE_NOT_ALLOWED` (422, slice 14c-1), `PAY_ADVANCE_STATUS_INVALID` (409, slice 14c-1), `PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_WITHHOLDING_NOT_AVAILABLE` (422), `PAY_VAT_CREDIT_NOT_ALLOWED` (422), `PAY_CREDIT_LIMIT_EXCEEDED` (422), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` (422), `INV_PRODUCT_NOT_FOR_PURCHASE` (422), `INV_PRODUCT_KIND_CHANGED` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-012-01 | The authorisation posts the invoice that day | A waiting invoice dated yesterday (a price difference) | Authorise as the approver | `200` `CONTABILIZADA`, version 2, `stockDate` today, `postedBy` the approver, the round `APPROVED`, no differences | The entry dated the invoice date; the movement dated today; the supplier's balance the total; drift empty; the order `FACTURADA_PARCIAL`; one `supplier_invoice.authorize`; voided afterwards as any invoice, the order `APROBADA` again | api |
| TC-PAY-012-02 | An authorised excess bills above the order line | An order of 12 units and an expense line | An invoice of 13 units, authorised; then the expense line at its price; then the first voided | `QUANTITY` with `pending` 12000; `authorizedExcess` 1000; `FACTURADA_PARCIAL`, then `FACTURADA`, then `FACTURADA_PARCIAL` | UC-PUR-002 answers `invoicedQuantity` 13000 and `authorizedExcess` 1000 | api |
| TC-PAY-012-03 | The recorder never authorises; the permission is approve | A user with `supplier_invoice.post` and `.approve` records it | Authorise as that user; as the accountant; as the approver | `422 APR_SEGREGATION_OF_DUTIES` with `step` `APPROVE` and `role` `SUBMITTER`; `403` with `supplier_invoice.approve`; `200` | Nothing changed by the refusals; the round open | api |
| TC-PAY-012-04 | The differences changed since the round opened (E6) | A posted invoice of 2 units; a waiting one of 11 against a pending of 10 | Void the first; authorise and reject the second; discard it | `409 PAY_DIFFERENCES_CHANGED` twice; the discard `200` | UC-PAY-002 answers an empty `differences`; nothing saved by the refusals; drift empty | api |
| TC-PAY-012-05 | The recording's checks run again | A waiting invoice of a supplier with a credit limit below its total; another waiting invoice whose month is closed as the owner | Authorise each | `422 PAY_CREDIT_LIMIT_EXCEEDED` with `limit`; `409 JRN_PERIOD_CLOSED` | Each still waits with its round open | api |
| TC-PAY-012-06 | Status, version, tenant and the void | A posted invoice; a waiting one | Authorise the posted one; the waiting one with `If-Match: "0"`, without it, a random id, as another company's approver; void the waiting one | `409 PAY_INVOICE_STATUS_INVALID` with `CONTABILIZADA`; `412`; `428`; `404` twice; the void `409 PAY_INVOICE_STATUS_INVALID` | | api |
| TC-PAY-012-07 | Held while the order's revision is pending (E9, user decision 2026-12-07) | A rejected invoice of an order; another waiting on line 1; a revision proposed | Authorise the waiting one; withdraw the revision; authorise it again | `409 PAY_ORDER_UNDER_REVISION` with `params.revision` 1; the withdrawal `200`; `200` `CONTABILIZADA` | UC-PAY-002 answered `orderPendingRevision` 1 and `differencesChanged` false meanwhile; the invoice still waited (test with TC-PUR-013-04) | api |
| TC-PAY-012-08 | Authorise on screen (slice 12c stage 5) | An invoice the accountant records above its order's price | The accountant opens it; the logistics manager "Autorizar", confirms | No "Autorizar" for the accountant; "Se autorizó y contabilizó la factura {número} con la partida {partida}."; "Contabilizada" | "Diferencias con la orden" gone | e2e |
| TC-PAY-012-09 | Its fixed assets when it posts (revision 19a stage 2, BR-AST-005) | An approved order with an `ACTIVO_FIJO` line of two units; an invoice billing it above the order's price on a class's asset account, waiting | Record it; authorise it | No asset asked while it waits; at the authorisation `purchasing.api.FixedAssetIntake.created` once, with its line of two units (UC-PAY-014's comparison again posts through the same step) | Purchasing's stub intake records the calls | api |
| TC-PAY-012-11 | Its month closed since it was recorded (slice 13b, BR-JRN-018) | An invoice dated the last day of last month, waiting; that month closed (by force: a person's close waits for it) | Authorise it | `200` `CONTABILIZADA` | Its entry dated today, its `document_date` and the invoice date the invoice's | api |
| TC-PAY-012-12 | A waiting invoice with IDP posts it when authorised (slice 17-rest stage 5, BR-TAX-030) | `FUEL_IDP` named (the tests' 612010128); an approved order of p1 at Q10.00 | Record six units at Q11.00 with `idp` 500; authorise it as another person | `201` `PENDIENTE_AUTORIZACION` with total 7100 and no balance; `200` `CONTABILIZADA` | Its entry: the line's base, 612010128 500, the IVA, payables 7100; the balance 7100, no drift | api |
| TC-PAY-012-10 | Its fixed assets with the real intake (revision 19a stage 2, BR-AST-005) | An approved order of a `GASTO` line and two laptops; an invoice billing the laptops above the order's price, as its line 2, waiting | Read its assets; authorise it; authorise it again | None while it waits; `200` `CONTABILIZADA` with two `PENDIENTE` assets of line 2, dated the invoice date, their costs summing to the line's base; `409 PAY_INVOICE_STATUS_INVALID` | Two `fixed_asset.create` events, no more (assets' `InvoiceAssetsWaitingApiTest`) | api |
| TC-PAY-012-13 | A waiting invoice applies its advance when it posts (revision 14c-1 stage b) | An approved order of a `GASTO` of 15 000; an advance of 10 000 | Record 20 000 billing it, naming the advance; authorise it | `201` waiting with `advance.applied` 0; `200` `CONTABILIZADA` | The advance's balance 10 000 while it waits, 0 after; `payable` 10 000; no drift | api |
| TC-PAY-012-14 | Its advance consumed meanwhile (E10) | That waiting invoice; another invoice applying the whole advance | Authorise it | `422 PAY_ADVANCE_NOT_ALLOWED` `BALANCE` | Still `PENDIENTE_AUTORIZACION` | api |

### UC-PAY-013: Reject an invoice's differences

**Goal:** Someone other than the recorder turns the differences down, with the reason, so Purchasing revises the order.

**Description:** Moves a `PENDIENTE_AUTORIZACION` invoice to `DIFERENCIA_RECHAZADA` with a reason of 1 to 500 characters (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-022): under the invoice's and the order's locks it compares the invoice again and, when the differences are those its round was opened on, rejects the round (`Approvals.reject`, BR-APR-002). Nothing is posted. The invoice keeps its number, its DTE and what it holds of the order; it waits for the order's revision (UC-PUR-011, stage 4) and the comparison again (UC-PAY-014), or is discarded (UC-PAY-015). A pending revision of the order does not hold the rejection back: the user decision of 2026-12-07 (a) holds what posts or compares (UC-PAY-003 E20, UC-PAY-012 E9, UC-PAY-014 E4), and a rejection posts nothing.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager (`LOG_GER`) or the administrator |
| Trigger | "Rechazar diferencia" on a waiting invoice's page (stage 5), writes the reason, confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.approve`; the invoice is `PENDIENTE_AUTORIZACION`; the caller did not record it.

**Postconditions (Success):** Status `DIFERENCIA_RECHAZADA`; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `supplier_invoice.reject_difference` (WARNING) with the number and the reason.

**Rules:** BR-PAY-022, BR-PUR-009, BR-APR-002, BR-APR-005

**Prototype:** none (as UC-PAY-012).

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order → its round.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar diferencia"; a dialog asks for "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/reject-difference` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the invoice; checks it is `PENDIENTE_AUTORIZACION`, then the version; refuses its recorder |
| 4 | System | Locks the order, compares again and checks the fingerprint (as UC-PAY-012 step 5) |
| 5 | System | Adds the `REJECT` step with the reason (`Approvals.reject`, which closes the round `REJECTED`); sets `DIFERENCIA_RECHAZADA`; inserts the `audit_event`; answers `200` with the invoice and the new `ETag` |
| 6 | Web | Shows "Se rechazó la diferencia. Compras debe revisar la orden." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.approve` |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E3: The recorder** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PAY-022, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes |

**E4: Wrong status** (at Step 3) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice is not `PENDIENTE_AUTORIZACION`. Answers `409` with `params.status` |

**E5: The differences changed** (at Step 4) `PAY_DIFFERENCES_CHANGED` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-012 E6: `409`, nothing saved; the invoice is compared again (UC-PAY-014, user decision 2026-12-07 (b)) or discarded |

**E6: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/reject-difference`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the invoice with `status` `DIFERENCIA_RECHAZADA`, `entry` `null`, its `differences` as they stand and `rounds` `[{ "status": "REJECTED", "steps": [SUBMIT, REJECT with its reason] }]`.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_INVOICE_STATUS_INVALID` (409), `PAY_DIFFERENCES_CHANGED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-013-01 | A rejected difference waits for the order's revision | A waiting invoice with a price difference | Reject with a reason; then authorise it | `200` `DIFERENCIA_RECHAZADA`, the round `REJECTED` with the reason on its `REJECT` step, the differences still shown; then `409 PAY_INVOICE_STATUS_INVALID` | It still holds its quantity (`heldQuantity`); one `supplier_invoice.reject_difference` | api |
| TC-PAY-013-02 | The recorder never rejects; a reason is required | A user with `.post` and `.approve` records it | Reject as that user; as the accountant; as the approver with a blank reason, `{}`, 501 characters, an unknown field | `422 APR_SEGREGATION_OF_DUTIES` with `REJECT`/`SUBMITTER`; `403` with `supplier_invoice.approve`; `400` four times | The invoice still waits, its round open | api |
| TC-PAY-013-03 | Status, version, tenant and the differences changed | A posted invoice; a waiting one of 12 against a pending of 11 | Reject the posted one; the waiting one with `If-Match: "0"`, without it, as another company's approver; void the posted one and reject | `409 PAY_INVOICE_STATUS_INVALID`; `412`; `428`; `404`; `409 PAY_DIFFERENCES_CHANGED` | Nothing saved by a refusal | api |
| TC-PAY-013-04 | Reject on screen, then discard (slice 12c stage 5, with UC-PAY-015) | An invoice the accountant records at Q454.50 against Q450.00 | The logistics manager reads "Diferencias con la orden", "Rechazar diferencia" with a reason; the accountant "Descartar" with a reason | The price row Q450.00 ordered, Q454.50 invoiced; "Se rechazó la diferencia. Compras debe revisar la orden."; "Diferencia rechazada", "Comparar con la orden" offered; "Se descartó la factura {número}."; "Descartada" with the reason | — | e2e |

### UC-PAY-014: Compare a rejected invoice with its order again

**Goal:** Once Purchasing has revised the order (or decided not to), the accountant compares the rejected invoice, or a waiting one whose differences changed, with the order as it stands: it posts when nothing differs, or waits for a new authorisation.

**Widened by the user decision of 2026-12-07 (b):** a `PENDIENTE_AUTORIZACION` invoice whose differences, compared now, are not those its round was opened on (UC-PAY-012 E6, `differencesChanged` in UC-PAY-002; for example after an approved revision of its order) is compared again the same way, so nobody retypes it. Its open round is ended first with the engine's `WITHDRAW` step by the caller (ADR-0017, amendment 5 as extended), then it posts (its round left `WITHDRAWN`) or waits in a new round (A1). One whose differences are unchanged still waits for its authorisation (E2). The comparison does not ask why the differences changed (an approved revision, or another invoice of the line posted or voided).

**Description:** Compares a `DIFERENCIA_RECHAZADA` invoice with its order again (slice 12c stage 4, c-62 b; BR-PAY-023, BR-PUR-010), under the invoice's and the order's locks, as UC-PAY-003 step 5 compares one being recorded (BR-PUR-009, the invoice's own hold left out). The order must have no pending revision: the revision is decided first (UC-PUR-012..015). When the invoice no longer differs (the revision approved its price or quantity, UC-PUR-013), it posts as an invoice recorded without differences: UC-PAY-003 steps 4, 5 and 8 to 11 under their locks, on today's stock date (BR-INV-011), with no approval (there is no difference to authorise) and no authorised excess; its rejected round stays as it was. When it still differs, a new `SUPPLIER_INVOICE` round opens, submitted by the caller (ADR-0017, amendment 5: a new round each time it waits again), and the invoice is `PENDIENTE_AUTORIZACION` again with the new differences' fingerprint; its recorder stays barred from authorising it (BR-PAY-022, UC-PAY-012 E3). Nothing else changes.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Comparar con la orden" on a rejected invoice's page (stage 5), after the order's revision |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.post`; the invoice `DIFERENCIA_RECHAZADA`, or `PENDIENTE_AUTORIZACION` with its differences changed since its round opened (user decision 2026-12-07 (b)), billing an order with no pending revision.

**Postconditions (Success):** No difference: the invoice `CONTABILIZADA` with its entry, its stock date (today), `posted_at` and `posted_by` the caller, `version` one higher; the order's status and version as UC-PAY-003 step 10 sets them; the stock movements; the supplier's balance raised by the total. Differences: the invoice `PENDIENTE_AUTORIZACION` with a new open round (`SUBMIT` by the caller), `current_round_id` and `differences_fingerprint` the new ones, `version` one higher. Either way an `audit_event` `supplier_invoice.compare` (INFO) with the number, the status reached, the order and, posted, the entry's number and the order's new status, or, waiting, the number of differences.

**Revision 19a stage 2 (BR-AST-007, BR-AST-005):** when the invoice posts here, its `ACTIVO_FIJO` lines' accounts are checked again as an active class's asset account with BR-PAY-009's checks (`FixedAssetIntake.assetAccountsAmong`; refused as at recording, `REFERENCE_NOT_ALLOWED` on `lines[n].accountId`), and after the invoice turns `CONTABILIZADA` their `PENDIENTE` assets are created in the same transaction (`FixedAssetIntake.created`, UC-AST-004), dated the invoice date; none exists while the invoice waits.

**Rules:** BR-PAY-023, BR-PUR-010, BR-PUR-009, BR-PAY-022, BR-PUR-004, BR-INV-011, BR-PAY-001, BR-PAY-003, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-INV-017, BR-APR-002, BR-APR-005

**Prototype:** none (as UC-PAY-012; c-62 b).

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order → the supplier → (a waiting invoice, A2) its open round withdrawn → (posted; since slice 14c-1 stage b) the advance it names `FOR NO KEY UPDATE` → (posted) the dimensions `FOR SHARE` → the products (`fixInventory`) → the `CO` counter → `Postings.post` → the stock movements; (waiting) the new round. As UC-PAY-012, so the two never wait on each other in opposite orders; a revision's actions lock the revision, then the order, and read the invoice unlocked.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a `DIFERENCIA_RECHAZADA` invoice's page, "Comparar con la orden"; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/compare` with `If-Match` |
| 3 | System | In one transaction locks the invoice; checks it is `DIFERENCIA_RECHAZADA` or `PENDIENTE_AUTORIZACION`, then the version, and that it bills an order; locks the order; checks the order has no pending revision |
| 4 | System | Locks the supplier; compares the invoice's lines with the order's (UC-PAY-003 step 5, the invoice's own hold left out). A `PENDIENTE_AUTORIZACION` invoice: refused when the differences' fingerprint is still its round's (E2); else its open round is withdrawn by the caller (`Approvals.withdraw`) |
| 5 | System | No difference: runs UC-PAY-003's checks again (the supplier active, its IVA credit and DTE type; UC-PAY-012 E4) and posts it as UC-PAY-012 steps 6 to 9 do, without the round's approval or an excess (A1 for the other case) |
| 6 | System | Inserts the `audit_event`; answers `200` with the invoice and the new `ETag` |
| 7 | Web | Shows "Se contabilizó la factura {número} con la partida {partida}." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.post` |

**E2: Wrong status** (at Step 3) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice posted, was voided or discarded; or it is `PENDIENTE_AUTORIZACION` with the differences its round was opened on (it waits for their authorisation; checked after the order's lock and the comparison), or `PENDIENTE_AUTORIZACION` billing no order (a bulk-recorded DTE, whose difference never changes): `409` with `params.status` |

**E3: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E4: The order is under revision** (at Step 3) `PAY_ORDER_UNDER_REVISION` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A revision of the order waits for its approval, read under the order's lock: `409` with `params.revision` (its number); nothing changes |
| 2 | Web | (stage 5) Says the revision waits, naming it |

**E5: No order** (at Step 3) `PAY_INVOICE_WITHOUT_ORDER` (BR-PAY-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice bills no order: one recorded in bulk from a received DTE that waited because its supplier has open orders it bills none of (`OPEN_ORDER_NOT_BILLED`, UC-INT-005 A3) and whose difference was rejected. There is no order to compare it with: `422`; nothing changes. Its way out is the discard (UC-PAY-015), after which its DTE is recorded again |

**E6: A check of the recording fails now, or the posting is refused** (at Step 5) as UC-PAY-012 E4, E5, E8 and (since slice 14c-1 stage b, a named advance applied at the posting) E10 (BR-PAY-023 with the rules UC-PAY-003 cites)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same codes, read now; nothing changes, the invoice stays `DIFERENCIA_RECHAZADA` and may be compared again or discarded (UC-PAY-015) |

#### Alternative Flows

**A1: It still differs** (at Step 5) (BR-PAY-022, ADR-0017 amendment 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Opens a new `SUPPLIER_INVOICE` round (`Approvals.submit`, by the caller; one step); sets the invoice `PENDIENTE_AUTORIZACION` with the round and the new differences' fingerprint; the earlier rounds stay `REJECTED` (or `WITHDRAWN`, A2) |

**A2: A waiting invoice whose differences changed** (at Step 4) (BR-PAY-023, user decision 2026-12-07 (b))

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its open round is withdrawn by the caller (`WITHDRAW` step, the round `WITHDRAWN`); then it posts as step 5 (the guard admits `PENDIENTE_AUTORIZACION` → `CONTABILIZADA` on a round the poster withdrew, and `supplier_invoice_posting_agrees` proves at commit that nothing differs) or waits again as A1 (`PENDIENTE_AUTORIZACION` → `PENDIENTE_AUTORIZACION`, the old round withdrawn by the same person); `V20261207235500__pay_compare_waiting_invoice` (TC-PAY-014-05..07) |
| 2 | Web | "Comparar con la orden" shows on a waiting invoice whose `differencesChanged` is true |
| 2 | Web | Shows "La factura {número} aún difiere de la orden; espera la autorización de sus diferencias." |

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/compare`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the invoice, `CONTABILIZADA` with its `entry` and `stockDate`, its `rounds` `[{ "status": "REJECTED" }]`; or `PENDIENTE_AUTORIZACION` with its `differences` and `rounds` `[{ "status": "OPEN" }, { "status": "REJECTED" }]`.

**Error codes:** `PAY_INVOICE_STATUS_INVALID` (409), `PAY_ORDER_UNDER_REVISION` (409), `PAY_INVOICE_WITHOUT_ORDER` (422), those of UC-PAY-012 E4, E5, E8 and E10, `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-014-01 | Compared after the revision, it posts | A rejected invoice at Q11.00 of an order at Q10.00; a revision to Q11.00 proposed, then approved | Compare while the revision is pending; after its approval | `409 PAY_ORDER_UNDER_REVISION` with `params.revision`; `200` `CONTABILIZADA` | Its round still `REJECTED`; the order `FACTURADA_PARCIAL`; no drift of the supplier's balance | api |
| TC-PAY-014-02 | Still different, it waits again | A rejected invoice; a revision that keeps the order's price, approved | Compare | `200` `PENDIENTE_AUTORIZACION` | Two rounds, the new `OPEN` first and the old `REJECTED` | api |
| TC-PAY-014-04 | A rejected invoice that bills no order (E5) | A bulk-recorded invoice waiting with `OPEN_ORDER_NOT_BILLED`, rejected | Compare; discard | `422 PAY_INVOICE_WITHOUT_ORDER`; `200` `DESCARTADA` | Nothing posted (test in `integrations`, `DteWaitingInvoiceApiTest`) | api |
| TC-PAY-014-03 | Status, version, permission | A waiting invoice (differences unchanged); a rejected one | Compare the waiting one; the rejected one with `If-Match: "0"`; as the reader | `409 PAY_INVOICE_STATUS_INVALID`; `412`; `403` | Nothing changes | api |
| TC-PAY-014-05 | A waiting invoice whose differences the approved revision removed posts (A2, user decision 2026-12-07 (b)) | A rejected invoice at Q11.00 of an order at Q10.00; another waiting at Q11.00; a revision to Q11.00 approved | Authorise and reject the waiting one; compare it with `If-Match: "0"`; compare it | `409 PAY_DIFFERENCES_CHANGED` twice; `412`; `200` `CONTABILIZADA`, version 2 | UC-PAY-002 answered `differencesChanged` true and no differences; its one round `WITHDRAWN` with `SUBMIT`, `WITHDRAW`; no excess; one `supplier_invoice.compare`; the rejected one compared posts too; no drift | api |
| TC-PAY-014-06 | Still different after the revision, it waits in a new round (A1, A2) | A rejected invoice; another waiting at Q12.00; a revision to Q11.00 | Compare the waiting one before the revision's approval; after it, authorise; compare; compare again; authorise as the approver | `409 PAY_INVOICE_STATUS_INVALID` with `PENDIENTE_AUTORIZACION`; `409 PAY_DIFFERENCES_CHANGED`; `200` `PENDIENTE_AUTORIZACION`; `409 PAY_INVOICE_STATUS_INVALID`; `200` `CONTABILIZADA` | Rounds `OPEN`, `WITHDRAWN` (the ordered price now Q11.00, `differencesChanged` false), then `APPROVED`, `WITHDRAWN`; no drift | api |
| TC-PAY-014-07 | The database's guards (A2) | A waiting invoice, as the owner role | Withdraw its round and leave it waiting on it; withdraw it and post it by another person; withdraw it and wait again on the same round; withdraw it and wait again on a new round with the same differences; the posting's proof with the round withdrawn | Each refused | The invoice still waits | api |
| TC-PAY-014-08 | Compare on screen after the revision (slice 12c stage 5, with TC-PUR-011-01 and TC-PUR-013-01) | A rejected invoice; its order's revision proposed | The accountant opens it while the revision is pending; after its authorisation, "Comparar con la orden", confirms | The revision named and "Comparar con la orden" disabled; then "Se contabilizó la factura {número} con la partida {partida}."; "Contabilizada" | — | e2e |
| TC-PAY-014-09 | Compared again, it posts with one set of assets (revision 19a stage 2) | An approved order of two laptops; one billed and posted; a second invoice of two more, waiting for the excess | Compare it while the first lives; void the first; compare it; compare it again | `409 PAY_INVOICE_STATUS_INVALID` and no asset; the first's asset `ANULADO`; `200` `CONTABILIZADA` with exactly two assets; `409` and still two | Three `fixed_asset.create` events in all (assets' `InvoiceAssetsWaitingApiTest`) | api |
| TC-PAY-014-10 | Compared again, it waits in a new round; authorised, one set (revision 19a stage 2) | A rejected invoice of two laptops above the order's price | Compare it; authorise it | `200` `PENDIENTE_AUTORIZACION` and no asset; `200` `CONTABILIZADA` with two assets | Two `fixed_asset.create` events | api |

### UC-PAY-015: Discard a waiting invoice

**Goal:** The accountant ends a waiting invoice that will not post, so its DTE can be recorded again as it should be.

**Description:** Moves a `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA` invoice to `DESCARTADA` with a reason of 1 to 500 characters (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-023, the list's decision 4: `supplier_invoice.post`, the recorder included, since nothing posted, BR-APR-007 does not apply). Nothing is posted or reversed. The invoice keeps its `CMP` number (BR-NUM-002), stops holding its order's quantities, frees its DTE for a new record (BR-PAY-002) and no longer holds its month's close (BR-PER-005). `DESCARTADA` is terminal. A `PENDIENTE_AUTORIZACION` invoice's round ends with it: the discarder withdraws it (`Approvals.withdraw`, the round `WITHDRAWN` with a `WITHDRAW` step; ADR-0017, amendment 5 as extended with slice 12c stage 4, db-reviewer W5 of stage 3), and the invoice's guard refuses the discard otherwise; a `DIFERENCIA_RECHAZADA` invoice's round is already `REJECTED`.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Descartar" on a waiting invoice's page (stage 5), writes the reason, confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.post`; the invoice is `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`.

**Postconditions (Success):** Status `DESCARTADA` with `discard_reason`, `discarded_at` and `discarded_by`; `version` one higher; a `PENDIENTE_AUTORIZACION` invoice's round `WITHDRAWN` with the discarder's `WITHDRAW` step; a received DTE row linked to it analysed as pending again (UC-INT-003 A2); an `audit_event` `supplier_invoice.discard` (WARNING) with the number, the status it had and the reason.

**Rules:** BR-PAY-023, BR-PAY-002, BR-PER-005, BR-APR-005

**Prototype:** none (as UC-PAY-012).

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order (so a discard and a record billing the order meet in one order).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Descartar"; a dialog says the invoice will not post and its DTE can be recorded again, and asks for "Motivo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/discard` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the invoice; checks it is `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, then the version; locks its order |
| 4 | System | Withdraws the open round of a `PENDIENTE_AUTORIZACION` invoice (`Approvals.withdraw`); sets `DESCARTADA` with the reason, the time and the caller; inserts the `audit_event`; answers `200` with the invoice and the new `ETag` |
| 5 | Web | Shows "Se descartó la factura {número}." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.post` |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PAY-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E3: Wrong status** (at Step 3) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice posted (`CONTABILIZADA`: it is voided instead, UC-PAY-004), was voided, or is already `DESCARTADA`. Answers `409` with `params.status` |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

**A1: A received DTE's invoice** (at Step 4) (BR-INT-005, UC-INT-004 A4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row recorded with the invoice stays `REGISTRADA` with its link, and UC-INT-003 analyses it as pending again, as after a void; it can be recorded again (TC-INT-004-19) |

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/discard`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the invoice with `status` `DESCARTADA`, `discardReason`, `discardedAt`, `discardedBy`, `entry` `null`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_INVOICE_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-015-01 | Discarded with a reason, its DTE freed | A waiting invoice of DTE D | Record D again; discard; record D again at the order's price; discard and authorise the discarded one | `409 PAY_DUPLICATE_INVOICE`; `200` `DESCARTADA` with the reason, who and its number; `201` `CONTABILIZADA`; `409 PAY_INVOICE_STATUS_INVALID` twice | `heldQuantity` 0 after the discard; one `supplier_invoice.discard` | api |
| TC-PAY-015-02 | A rejected invoice is discarded too | A `DIFERENCIA_RECHAZADA` invoice | Discard; cancel the order | `200` `DESCARTADA`; the cancel `200` | The order `APROBADA` before the cancel | api |
| TC-PAY-015-03 | What cannot be discarded | A posted invoice, then voided; a waiting one | Discard the posted and the voided ones; the waiting one with a blank and a 501-character reason, as the reader, with `If-Match: "0"`, without it; a random id | `409 PAY_INVOICE_STATUS_INVALID` twice; `400` twice; `403` with `supplier_invoice.post`; `412`; `428`; `404` | The waiting invoice unchanged | api |
| TC-PAY-015-04 | A discard frees the month's close | A waiting invoice dated today | Close today's period; discard; close again | `409 PER_DOCUMENTS_PENDING`; `200`; `200` | | api |
| TC-PAY-015-05 | A rejected, then discarded, invoice creates no asset (revision 19a stage 2, BR-AST-005) | An invoice of two laptops above its order's price, waiting | Reject it; discard it | `DIFERENCIA_RECHAZADA`, then `DESCARTADA`; no asset at either step | No `fixed_asset.create` event (assets' `InvoiceAssetsWaitingApiTest`) | api |

---

### Slice 14a: the ISR withheld at payment, the withholdings and the payment to SAT (designed 2026-12-10)

Built from the 14a list approved by the user on 2026-12-07 (decisions 1 to 8 with their recommendations; decisions 2 and 8 provisional until the accountant answers a-74 and a-75; decision 3 widens BR-NUM-002 with `PSA`), as revised by the list `14-v231` of 2026-12-08 (R-23 c: the BancaSAT reference completed after posting, UC-PAY-024, designed with stage 3). The rates are provisional (c-48 a, BR-TAX-009) and the due date rests on a-62 (BR-TAX-025). ADR-0017 amendment 11 (Proposed) adds the approval subject `SAT_PAYMENT`.

**Entities** (`purchasing` owns every table; the migrations are `pay_isr_withholding`, stage 2, and the stage 3 set):

- `supplier_invoice` gains `isr_mode` (null, `AUTO` or `MANUAL`) and `isr_base` (cents, set only with a mode), written at recording from the supplier read under its lock and frozen by the status guard (BR-PAY-025). The backfill is null.
- `supplier_payment` gains `isr_total` (the sum of its lines' ISR) and `bank_amount` (generated: `total - isr_total`). `total` and each line's `amount` stay the gross applied, so `supplier_balance` (C-004), BR-PAY-013's holds, the aging and UC-PAY-005 do not change.
- `supplier_payment_line` gains `isr_suggested`, `isr_amount` (a check `0 <= isr_amount <= isr_suggested`) and `isr_reason` (null or 1 to 500 characters). The line stays write-once.
- `isr_withholding` (new, tenant, RLS): one row per posted payment line whose `isr_amount` is above 0 (`source_type` `SUPPLIER_PAYMENT`, `source_id`, `line_no`; `supplier_id`, `invoice_id`; `base`, `suggested`, `amount`, `account_id`; `withholding_date`, `period_month`, `due_date`; `certificate_number`, `certificate_date`; `status`, `sat_payment_id`; the standard columns). Its guard freezes everything but the certificate and allows only the transitions of BR-PAY-005.
- `sat_payment` and `sat_payment_line` (new, tenant, RLS; stage 3): the payment to SAT, written to serve 16's DUCA payment as another `kind` (`number` `PSA-YYYY-NNNNNN`, `kind` `ISR_RETENCIONES`, `period_month`, `bank_account_id`, `bank_ledger_account_id`, `method` `BANCASAT`, `reference` nullable with `reference_set_at` and `reference_set_by`, `payment_date`, `total`, `line_count`, `notes`, `status` `PENDIENTE_APROBACION`/`CONTABILIZADO`/`RECHAZADO`/`ANULADO`, `current_round_id`, `entry_id`, the void columns and the standard ones; the line `(payment_id, line_no, withholding_id, amount)`, write-once).
- **Database guards.**
  - `supplier_payment_entry_agrees` is replaced (from its live text, `V20261209000700__jrn_posting_date`): the entry has the n copied debits, then one credit per line with ISR on the `ISR_WITHHELD` account with no dimension, then the bank credit of `bank_amount` last; a posted payment has exactly its withholdings, `PENDIENTE_SAT` or later, a voided one has them `ANULADA`.
  - `supplier_invoice_payments_hold` is extended (c-91 b): a line on an invoice with a mode whose `isr_suggested` is above 0 pays the invoice's whole total, and no other pending or posted payment names that invoice.
  - `sat_payment_guard` follows `supplier_payment_guard` (a round of subject `SAT_PAYMENT`, the status tied to the round, the void by another person than the preparer); `sat_payment_entry_agrees` is a deferred check on both tables (debit: one line per account the withholdings credited, no dimension; credit: the total on `bank_ledger_account_id`; the lines are the payment's withholdings, all of `period_month`); `sat_payment_reference_uq` is a partial unique index on `(tenant_id, reference_key) WHERE reference IS NOT NULL AND status <> 'RECHAZADO'`.
- **Other modules, each its own migration.** `ledger`: the document type `SAT_PAYMENT` (type `EG`, origin `PURCHASING`) in the journal's checks and the `ledger.api` enum. `approval`: the subject `SAT_PAYMENT` {1}. `numbering`: the series type `PSA`. `tax`: `WithholdingParameters` and `LegalCalendar` (built, with unit tests TC-TAX-009-01..06 and TC-TAX-025-01..04). `partners.api.SupplierTerms` gains `fiscalVerified` (BR-PAY-026). Seeds: `ISR_WITHHELD` names V41's 211020204 (a-01 c), a demo supplier OPCIONAL_SIMPLIFICADO in mode AUTO with its fiscal profile verified, `isr_withholding.update` in `020_demo_profiles.sql`.
- **Lock orders** (extending "The payments' lock order"). Supplier payment's approval: as before, then the withholdings inserted after `Postings.post`. Its void: the payment, the invoices, the supplier, the withholdings `FOR NO KEY UPDATE` in id order, then `Postings.voidFor`. SAT payment's preparation: the month's `PENDIENTE_SAT` withholdings in id order, the bank account `FOR SHARE`, the `PSA` counter. Its approval: the payment, the round, the withholdings, `BankAccounts.markUsed`, `Postings.post`. Its void: the payment, the withholdings, `Postings.voidFor`. The SAT paths never lock a supplier payment, its invoices or its supplier, so a supplier payment's void and a SAT preparation meet only on the withholding row and serialise there without a cycle; a withholding inserted by an approval after a SAT preparation read its month is left for a complementary payment (BR-PAY-027).
- **Codes** (PAY): `PAY_ISR_FULL_PAYMENT_REQUIRED` (422: `line`, `invoice`, `total`, `isr`), `PAY_ISR_WITHHELD_PAID` (409: `satPayment`, `status`), `PAY_SAT_NOTHING_PENDING` (422: `month`), `PAY_SAT_TOTAL_CHANGED` (409: `total`, `count`), `PAY_SAT_REFERENCE_DUPLICATE` (409: `payment`; raised at UC-PAY-024), `PAY_SAT_PAYMENT_STATUS_INVALID` (409: `status`), `PAY_WITHHOLDING_STATUS_INVALID` (409: `status`), `PAY_SUPPLIER_FISCAL_NOT_VERIFIED` (422: `supplier`), `PAY_REFERENCE_FROZEN` (409; UC-PAY-024); `PAY_SYSTEM_ACCOUNT_MISSING` gains the role `ISR_WITHHELD`; field codes `OUT_OF_RANGE` on `lines[n].isrAmount` with `max`, `REQUIRED` on `lines[n].isrReason`. Permissions: `isr_withholding.update` (new; CONTADOR and ADMIN) and, with stage 3, `payment_reference.update` (new; TESORERIA, CONTADOR, ADMIN); the rest reuses `payment.*`.

**Revisions of existing use cases** (the text of each flow is amended where the row says so; nothing else changes):

| UC | Revision |
|---|---|
| UC-PAY-003 | Step 4 (under the supplier's lock) reads the supplier's ISR regime, mode and `isrPaidDirectly`: when BR-PAY-025 applies the invoice stores `isr_mode` and `isr_base` (the base: `base_total` with IVA credit, else the split of BR-PAY-008 at the stored rate for a FACT or FCAM of a GENERAL_12 supplier, else the total). E5 (`PAY_WITHHOLDING_NOT_AVAILABLE`) is raised only for the profiles BR-PAY-010 still refuses. The invoice's `after` in the audit event gains `isrMode` and `isrBase`. TC-PAY-003-47 (an OPCIONAL_SIMPLIFICADO supplier in AUTO is recorded with its mode and base), TC-PAY-003-48 (the three bases), TC-PAY-003-49 (what is still refused: NO_RESIDENTE, NO_APLICA, AUTO with another regime; paid directly records with no mode), TC-PAY-003-50 (the database breaks: a base without a mode, a changed mode). The same for UC-PAY-012 and UC-PAY-014 (the checks of recording are run again) |
| UC-PAY-001, UC-PAY-002 | The invoice answers `isr: { mode, base, suggested, withheld }`, null without a mode; `suggested` is BR-TAX-009 on the base at the date `isrDate` (default today in Guatemala, which the payment page sends as its payment date) and `withheld` the ISR of the invoice's posted payments. The invoice's page shows the tag "Retención ISR · base Q…" |
| UC-PAY-006, UC-PAY-007 | A payment answers `isrTotal` and `bankAmount`; each line `isrSuggested`, `isrAmount`, `isrReason`, `isrAdjusted` (true when the amount differs from the suggestion) and `withholding` (`{ id, status, dueDate }`, null until the payment posts) |
| UC-PAY-008 | Each line takes optional `isrAmount` (cents) and `isrReason`; an absent amount is the suggestion at the payment date. New refusals: E11 `VALIDATION_FAILED` with `OUT_OF_RANGE` on `lines[n].isrAmount` (above the suggestion, `params.max`) and `REQUIRED` on `lines[n].isrReason` (BR-PAY-026); E12 `PAY_SUPPLIER_FISCAL_NOT_VERIFIED` (the supplier's "perfil fiscal verificado" read under its lock, when a line's suggestion is above 0); E13 `PAY_ISR_FULL_PAYMENT_REQUIRED` (a line on an invoice whose suggestion is above 0 that is not its whole total, or an invoice with another pending or posted payment). The payment stores the lines' ISR and `isr_total`; the audit event gains each line's suggested, withheld and reason. Missing system role: `PAY_SYSTEM_ACCOUNT_MISSING` with `ISR_WITHHELD` when a line carries ISR. TC-PAY-008-17..20 |
| UC-PAY-009 | Step 7 posts the n debits, one ISR credit per line with ISR (`ISR_WITHHELD`, no dimension, "Retención ISR factura {CMP}") and the bank credit of `bank_amount`; then inserts the withholdings (`PENDIENTE_SAT`, their due date from `WithholdingParameters.isrDueDate`) and, in the same transaction, re-checks the fiscal profile, the whole-payment condition and the role's account (E12, E13 of UC-PAY-008 with the same codes). The audit event gains each line's ISR. TC-PAY-009-16..20 |
| UC-PAY-010 | The void turns the payment's withholdings `ANULADA` (step 6) and is refused while one is `EN_PAGO_SAT` or `PAGADA_SAT`: E11 `PAY_ISR_WITHHELD_PAID` with `params.satPayment` and `params.status` (BR-PAY-028). TC-PAY-010-12..14 |
| UC-SUP-003, UC-SUP-004 | `isrWithheldAccountId` is refused with `REFERENCE_NOT_ALLOWED` unless it is the account the role `ISR_WITHHELD` names (BR-SUP-010). TC-SUP-003-16 |
| UC-INT-003..005 | A received row whose supplier BR-PAY-025 covers is no longer `BLOQUEADA` (`ReceivedDteChecks`' `withholdingRequired` follows BR-PAY-010 as narrowed) and is recorded through UC-PAY-003 with its mode and base. TC-INT-003-15, TC-INT-005-17 |
| UC-TRE-021, UC-TRE-022 | A payment to SAT's book item shows its BancaSAT reference and the party "SAT" (`BookItemDetails`, purchasing); a supplier payment's book item amount is its `bank_amount` (the bank credit), not its total |
| UC-REP-004 | "Por atender" gains the line `SAT_PAYMENT_APPROVAL`, "Pagos a SAT por aprobar", for `payment.approve` (stage 3) |

---

### UC-PAY-016: List the ISR withholdings

**Goal:** The accountant sees what the company has withheld from suppliers, what it still owes SAT and what is overdue.

**Description:** Returns the company's ISR withholdings with filters by month, supplier, status and overdue, and a `summary` of what is pending to be paid to SAT (`PENDIENTE_SAT`), in total, overdue and per month with its due date. The screen "Retenciones ISR" (`/compras/retenciones-isr`) shows the KPIs "Pendiente por enterar" and "Vencidas" from the summary, the table, and "Pagar a SAT" per pending month (UC-PAY-020).

| Field | Value |
|---|---|
| Primary Actor | Accountant, treasurer, auditor |
| Trigger | Opens Compras, Retenciones ISR; filters |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-046):** a withholding is of source `SUPPLIER_PAYMENT` (one per payment line with ISR) or `SUPPLIER_INVOICE` (the ISR withheld when an invoice applies an advance, line 1); each row adds `sourceType`, and `paymentId` and `paymentNumber` are null for an invoice's. Both kinds go into a month's payment to SAT alike (TC-PAY-003-61, TC-PAY-004-24).

**Rules:** BR-PAY-005, BR-TAX-025, BR-APR-005

**Prototype:** "Retenciones ISR" (`VISTAS.retencionesProveedores` L5936, V136 L6367). Deliberate differences: the certificate and the due date of BR-TAX-025; "Registrar pago SAT" is UC-PAY-020, prepared and approved.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Retenciones ISR" |
| 2 | Web | Sends `GET /api/v1/isr-withholdings` with the filters in the URL |
| 3 | System | Validates the parameters; reads the withholdings under RLS, ordered, one page plus one row, with the suppliers' and invoices' data and each payment to SAT's number and status; computes the `summary` over all the company's `PENDIENTE_SAT` withholdings in one grouped statement (not narrowed by the filters), the overdue ones being those whose `dueDate` is before today in Guatemala |
| 4 | System | Answers `200` with `items`, `page` and `summary` |
| 5 | Web | Shows the KPIs and the table (Fecha, Pago, Proveedor, NIT, Factura, Base, Retención, Vence, Constancia, Estado, Pago SAT); a row opens the certificate dialog for `isr_withholding.update` (UC-PAY-017); the empty state "Aún no hay retenciones de ISR." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `payment.read`.

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`: an unknown parameter, a `month` that is not `YYYY-MM`, a `supplierId` that is not a UUID, a `status` outside the four, an `overdue` that is not `true` or `false`: `400 QUERY_PARAM_INVALID` with `params.param`.

#### Alternative Flows

**A1: Filters** (at Step 2): `month` (the withholding's month), `supplierId`, `status` (repeatable), `overdue=true` (pending and past due), `q` (the payment's number, the invoice's number or the certificate's number, at most 50 characters); an id of another tenant matches nothing.

#### API Endpoint

`GET /api/v1/isr-withholdings`: synchronous. **Offset pagination** (default 50, at most 200). Sortable fields: `withholdingDate`, `dueDate`, `amount`; default `-withholdingDate` (then `id` descending). Indexes: `isr_withholding_date_idx (tenant_id, withholding_date, id)`, `isr_withholding_pending_idx (tenant_id, period_month, id) WHERE status = 'PENDIENTE_SAT'` (the summary and the SAT preparation), `isr_withholding_supplier_idx (tenant_id, supplier_id, id)`; plans with the migration. **Counts:** none but the summary's, aggregated over the partial index (a company withholds a few hundred a year; measured with the migration).

**Sample Response** `200`, shortened:

```json
{ "items": [ { "id": "…", "paymentId": "…", "paymentNumber": "PAG-2026-000012", "lineNo": 1,
               "supplier": { "id": "…", "code": "PRV-2026-000007", "legalName": "Servicios Gómez, S.A.", "nit": "1234567" },
               "invoice": { "id": "…", "number": "CMP-2026-000031", "dteSeries": "A", "dteNumber": "1042" },
               "base": 1000000, "suggested": 50000, "amount": 25000, "adjusted": true,
               "withholdingDate": "2026-12-04", "periodMonth": "2026-12-01", "dueDate": "2027-01-15", "overdue": false,
               "certificateNumber": null, "certificateDate": null, "status": "PENDIENTE_SAT", "satPayment": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false },
  "summary": { "pendingCount": 1, "pendingTotal": 25000, "overdueCount": 0, "overdueTotal": 0,
               "months": [ { "month": "2026-12-01", "count": 1, "total": 25000, "dueDate": "2027-01-15", "overdue": false } ] } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-016-01 | Withholdings and KPIs on screen | A payment with a withheld invoice, posted by the spec | The accountant opens "Retenciones ISR" | The KPI "Pendiente por enterar" and the row with its due date and "Pendiente por enterar" | The accountant has "Registrar constancia" but no "Pagar a SAT" (it holds no `payment.prepare`); the treasurer has "Pagar a SAT" on the month; the auditor sees the table with no button | e2e |
| TC-PAY-016-02 | Body, order and summary | Three posted withholdings in two months, one overdue (a past due date by direct SQL) | `GET /isr-withholdings` | `200`, the newest first | `summary.pendingTotal` the sum, `overdueCount` 1, `months` ordered with `dueDate`; no `total` in `page` | api |
| TC-PAY-016-03 | Filters and sort | Withholdings of two suppliers, one `ANULADA`, one in a payment to SAT | `month`; `supplierId`; `status=ANULADA`; `overdue=true`; `q` the invoice's number; `sort=amount`; `sort=-dueDate`; `sort=supplier` | The matching rows; `400 SORT_FIELD_INVALID` | The summary is not narrowed by the filters; the id breaks a tie | api |
| TC-PAY-016-04 | Invalid parameters | none | `month=2026-13`; `status=X`; `overdue=1`; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` | api |
| TC-PAY-016-05 | Tenant isolation and permission | Withholdings in tenants A and B; a user without `payment.read` | `GET` as B; as the user | Only B's; `403` | A's rows do not show | api |

---

### UC-PAY-017: Record a withholding's SAT certificate

**Goal:** The accountant keeps the number and the date of the certificate SAT issued for a withholding.

**Description:** Sets or clears the certificate number (1 to 40 letters, digits, dashes, slashes and spaces) and its date of a withholding that is not `ANULADA`. The certificate is issued in SAT's portal; the company only keeps its number (a-38 c). Paying SAT does not wait for it. Both are given, or both are cleared; the date is not after today in Guatemala and not before the withholding's date.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar constancia" on a row of "Retenciones ISR"; fills the dialog; confirms |

**Preconditions:** Permissions `payment.read` and `isr_withholding.update`.

**Postconditions (Success):** The withholding's certificate fields changed, `version` one higher; an `audit_event` `isr_withholding.update` (INFO) with the old and the new values and the withholding's payment and invoice.

**Rules:** BR-PAY-005

**Prototype:** none: the prototype issues no certificate (BR-TAX-009's note).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar constancia"; types the number and the date; confirms |
| 2 | Web | Sends `PATCH /api/v1/isr-withholdings/{id}` with `{ "certificateNumber": "…", "certificateDate": "2026-12-10" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the withholding `FOR NO KEY UPDATE`; checks it is not `ANULADA`, then the version |
| 4 | System | Writes the two fields (the database's guard allows nothing else to change) and the audit event |
| 5 | System | Answers `200` with the withholding and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN`: `403` with `params.permission` = `isr_withholding.update`.

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`: a field other than the two, `UNKNOWN_FIELD`; only one of them given, `REQUIRED` on the other; the number blank or outside 1 to 40 characters or its characters, `INVALID_FORMAT`/`TOO_LONG`; the date not a date, after today or before the withholding's date, `OUT_OF_RANGE`.

**E3: Annulled** (at Step 3) `PAY_WITHHOLDING_STATUS_INVALID` (BR-PAY-005): `409` with `params.status` `ANULADA`.

**E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

**A1: Clear** (at Step 2): both fields `null` clear the certificate.

#### API Endpoint

`PATCH /api/v1/isr-withholdings/{id}`: synchronous, a merge patch. **`If-Match` required.** Body `{ "certificateNumber": "…" | null, "certificateDate": "YYYY-MM-DD" | null }`.

**Sample Response** `200`, `ETag: "2"`: the withholding as UC-PAY-016 shows it.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_WITHHOLDING_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-017-01 | Register on screen | A pending withholding | The accountant opens "Registrar constancia", types a number and a date | The row shows the number | The certificate shows in the list | e2e |
| TC-PAY-017-02 | Set, change and clear | A pending withholding and one `PAGADA_SAT` | Set; change; clear; set on the paid one | `200` each; the paid one accepts it | One `isr_withholding.update` event each with the old and new values; `version` rises; the status is unchanged | api |
| TC-PAY-017-03 | Refusals | An `ANULADA` withholding | Patch it; only the number; a date in the future; a date before the withholding's; a 41-character number; `status` in the body; as the treasurer (no `isr_withholding.update`); without `If-Match`; `If-Match: "0"`; another tenant's id | `409 PAY_WITHHOLDING_STATUS_INVALID`; `400`s; `403`; `428`; `412`; `404` | Nothing changed after each | api |
| TC-PAY-017-04 | The database freezes the rest | A posted withholding | As the owner role, update its amount, its month and its status to `ANULADA` after `EN_PAGO_SAT` | Each refused | The certificate columns alone accept an update | api |

---

### UC-PAY-018: List payments to SAT

**Goal:** The user finds the payments to SAT, of a month, of a kind or waiting for approval.

**Description:** Returns the company's payments to SAT, newest payment date first, with filters by status, kind, month, dates and a search of the number or the reference. The screen "Pagos a SAT" (`/compras/pagos-sat`) is shaped as "Pagos a proveedores" (UC-PAY-006): its first option for a user with `payment.approve` is "Por aprobar".

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens Compras, Pagos a SAT |

**Preconditions:** Permission `payment.read`.

**Rules:** BR-PAY-027, BR-PAY-030, BR-APR-005

**Prototype:** none (V136's "Registrar pago SAT" L6368 has no list).

**Revision 14h** (2026-12-11, BR-PAY-030): every kind is listed; a row answers `taxType` (null for `ISR_RETENCIONES`); a new filter `taxType` (one of BR-TAX-026's codes, E2 otherwise); the screen's column "Retenciones" reads "Concepto", "Retenciones ISR: n" or the tax type's name for an `IMPUESTO` row; the screen adds no kind filter in this slice (the API's `kind` and `taxType` serve one later).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Pagos a SAT" |
| 2 | Web | Sends `GET /api/v1/sat-payments` (with `status=PENDIENTE_APROBACION` for a user with `payment.approve`) |
| 3 | System | Validates the parameters; reads the payments under RLS, ordered, one page plus one row, with the bank accounts' names, the rounds' summaries and the entries' numbers (`Postings.states`, one call) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Número, Mes, Cuenta bancaria, Referencia BancaSAT, Total, Retenciones, Estado, Partida); a row opens the payment (UC-PAY-019); "Nuevo pago a SAT" for `payment.prepare`; the empty state "Aún no hay pagos a SAT." |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` with `params.permission` `payment.read`. **E2: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`: a `status` outside the four, a `kind` outside the list, a `month` that is not `YYYY-MM`, a `bankAccountId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `q` over 50 characters.

#### Alternative Flows

**A1: Filters:** `status` (repeatable), `kind`, `taxType` (since slice 14h), `month`, `bankAccountId`, `from` and `to` (the payment date, inclusive), `q` (the PSA number or the reference, ignoring case).

#### API Endpoint

`GET /api/v1/sat-payments`: synchronous. **Offset pagination** (default 50, at most 200). Sortable fields: `paymentDate`, `number`, `total`; default `-paymentDate` (then number descending, then `id`). Indexes `sat_payment_date_idx (tenant_id, payment_date, number, id)`, `sat_payment_number_key (tenant_id, number)`, `sat_payment_total_idx (tenant_id, total, id)`, `sat_payment_month_idx (tenant_id, period_month, id)`. **Counts:** none (`hasNext`).

**Sample Response** `200`, shortened:

```json
{ "items": [ { "id": "…", "number": "PSA-2026-000001", "kind": "ISR_RETENCIONES", "status": "PENDIENTE_APROBACION",
               "periodMonth": "2026-12-01", "bankAccount": { "id": "…", "name": "BI Monetaria principal" },
               "bankLedgerAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A." },
               "method": "BANCASAT", "reference": null, "referenceSetAt": null, "paymentDate": "2027-01-12",
               "total": 25000, "lineCount": 1, "notes": null,
               "round": { "number": 1, "status": "OPEN", "stepCount": 1, "submittedBy": "…", "closedBy": null, "rejectionReason": null },
               "preparedBy": { "id": "…", "name": "Tesorería Demo" }, "entry": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-018-01 | List on screen | A payment to SAT the spec prepares as the treasurer | The finance manager opens "Pagos a SAT" | The page opens on "Por aprobar" with the row | The row opens the page; the auditor sees no "Nuevo pago a SAT"; in `finally` the payment is rejected | e2e |
| TC-PAY-018-02 | Body and default order | Three payments to SAT (two dated alike) | `GET /sat-payments` | `200`, newest date then number first | Every field of the shape; `entry` null while pending; no `total` in `page` | api |
| TC-PAY-018-03 | Sort, filters, invalid parameters | Payments in the four states, two months | `sort=total`; `sort=supplier`; `status`; `month`; `q`; `status=X`; `size=201`; `foo=1` | The matching rows; `400` with the codes of E2 | `params.param` names the parameter | api |
| TC-PAY-018-04 | Tenant isolation and permission | Payments in tenants A and B; a user without `payment.read` | `GET` as B; as the user | Only B's; `403` | | api |
| TC-PAY-018-05 | The kind and the tax type (revision 14h) | A payment of withholdings, an IVA payment and an ISO payment | `kind=IMPUESTO`; `taxType=ISO`; `kind=ISR_RETENCIONES`; `taxType=IVA_X` | The two tax payments; the ISO one; the withholdings' one; `400 QUERY_PARAM_INVALID` | `taxType` null on the withholdings' row | api |

---

### UC-PAY-019: See a payment to SAT

**Goal:** The user reads a payment to SAT with the withholdings it pays, its approval and its entry.

**Description:** Returns one payment to SAT with its lines (each withholding: the supplier, the invoice, the base, the amount and the payment that withheld it), its round, its entry and its void data. For a pending payment and a user with `payment.approve` the page offers "Aprobar" and "Rechazar" (disabled with "Usted preparó este pago" for the preparer); for a posted one "Anular" for `payment.void` (disabled for its preparer) and "Completar referencia bancaria" for `payment_reference.update` (UC-PAY-024).

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens a row of "Pagos a SAT" |

**Preconditions:** Permission `payment.read`.

**Rules:** BR-PAY-027, BR-PAY-029, BR-PAY-030, BR-APR-005

**Prototype:** none.

**Revision 14h** (2026-12-11, BR-PAY-030): each line answers `lineKind` (`RETENCION` or `IMPUESTO`); a `RETENCION` line its `withholding` with `account` null, an `IMPUESTO` line its `account` (`{ id, code, name }`, the account its payment debits) with `withholding` null; the payment answers `taxType`. The page shows, for an `IMPUESTO` payment, the tax type, the month and the account instead of the withholdings table.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sat-payments/{id}` |
| 2 | System | Reads the payment, its lines with their withholdings, the round's summary, the entry's number and state and the reversal's; answers `200` with the `ETag` |
| 3 | Web | Shows the header, the withholdings table and the actions the status and the permissions allow |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.read`). **E2: Not found** [api] `RESOURCE_NOT_FOUND` (an id of another tenant too).

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/sat-payments/{id}`: synchronous; answers `ETag`.

**Sample Response** `200`: the item of UC-PAY-018 plus `lines` (`[ { "lineNo": 1, "amount": 25000, "withholding": { "id": "…", "supplier": { … }, "invoice": { … }, "base": 1000000, "withholdingDate": "2026-12-04", "paymentNumber": "PAG-2026-000012", "certificateNumber": null } } ]`), `entry` (`{ "id": "…", "number": "EG-2027-000004", "status": "POSTED" }`), `reversal`, `voidReason`, `voidedAt`, `voidedBy`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-019-01 | The page on screen | A pending payment to SAT | The finance manager opens it | The withholdings table and "Aprobar" and "Rechazar" | The preparer sees them disabled with the reason | e2e |
| TC-PAY-019-02 | Body | A pending, a posted and a voided payment | `GET` each | `200` with the lines, the round, the entry and the reversal | `ETag` equals `version`; the withholding data of each line | api |
| TC-PAY-019-03 | Not found, permission | Another tenant's payment; a user without `payment.read` | `GET` | `404`; `403` | | api |
| TC-PAY-019-04 | A tax payment's body (revision 14h) | A pending IVA payment | `GET` | `200` with `kind` `IMPUESTO`, `taxType` `IVA`, one line `IMPUESTO` with its `account` and `withholding` null | | api |

---

### UC-PAY-020: Prepare a payment of a month's withholdings to SAT

**Goal:** The treasurer prepares the payment of one month's pending ISR withholdings to SAT through BancaSAT, for a finance manager to approve.

**Description:** Takes all the `PENDIENTE_SAT` withholdings of a month (`period_month`), all of them, so the body carries the total and the count the page showed and a different total is refused (BR-PAY-027). Pays them from an active bank account of the company in GTQ, by BANCASAT, with a payment date not after today, not before 2026-01-01 and not before the latest withholding's date. In one transaction it takes the next `PSA` number of the payment date's year (BR-NUM-002), saves the payment `PENDIENTE_APROBACION` with its lines, the bank account's ledger account, marks the withholdings `EN_PAGO_SAT` naming the payment, and opens its approval round with the preparer as submitter (one step, ADR-0017 amendment 11). It posts nothing. BancaSAT's reference is optional here and completed later (UC-PAY-024). A pending payment is neither changed nor withdrawn: a wrong one is rejected and prepared again.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Pagar a SAT" on a month of "Retenciones ISR", or "Nuevo pago a SAT" (`/compras/pagos-sat/nuevo?mes=`); confirms the total |

**Preconditions:** Permissions `payment.read` and `payment.prepare`; `bank.read` for the picker. The month has pending withholdings; the company has an active bank account in GTQ.

**Postconditions (Success):** A payment `PENDIENTE_APROBACION` with its `PSA` number, lines, `total`, `line_count`, bank account and `bank_ledger_account_id`; its round 1 `OPEN`, `step_count` 1 with the `SUBMIT` step; each of its withholdings `EN_PAGO_SAT`; no entry; an `audit_event` `sat_payment.prepare` (INFO) with the number, the month, the bank account's name, the payment date, the total and the withholdings' count and ids (at most 200 listed).

**Rules:** BR-PAY-027, BR-PAY-030, BR-TAX-026, BR-PAY-005, BR-APR-001, BR-NUM-002

**Prototype:** "Registrar pago SAT" (V136 `bba19PayRetentionSAT` L5935, L6368): pays every pending record at once with no approval. Deliberate differences: one month, prepared and approved (c-81 b), BancaSAT only (c-83 b). V231's other taxes (`taxOptions152` L26461): A1.

**Revision 14h** (2026-12-11, BR-PAY-030, BR-TAX-026; gap G-13): the body takes `kind` (`ISR_RETENCIONES`, the default when absent, or `IMPUESTO`); the kind `IMPUESTO` is A1. The audit event's `after` gains `kind`, and for `IMPUESTO` `taxType`, `account` (its code) and `accountChosen` (true when the preparer chose another tax role's account than the type's own).

**Lock order:** the month's `PENDIENTE_SAT` withholdings `FOR NO KEY UPDATE` in id order, the bank account `FOR SHARE`, the `PSA` counter.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Retenciones ISR" clicks "Pagar a SAT" for a month, or opens "Nuevo pago a SAT": Mes (months with pending withholdings), Cuenta bancaria (active, GTQ), Método ("BancaSAT", the only one), Referencia BancaSAT (optional), Fecha del pago (today), Observaciones; the list of the month's withholdings and the total. Clicks "Enviar a aprobación"; the confirmation states the total and that it posts only when approved; confirms |
| 2 | Web | Sends `POST /api/v1/sat-payments` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the payment date not after today and not before 2026-01-01; the reference's characters) |
| 4 | System | In one transaction locks the month's `PENDIENTE_SAT` withholdings in id order; none: E4; the sum or the count differs from the body's: E5 |
| 5 | System | Checks the latest withholding's date is not after the payment date (E3); reads the bank account `FOR SHARE`: the company's, active, in GTQ (E6) |
| 6 | System | Takes the `PSA` number of the payment date's year; inserts the payment, its lines, sets the withholdings `EN_PAGO_SAT` naming it, and opens its round (`Approvals.submit`, subject `SAT_PAYMENT`); writes the audit event |
| 7 | System | Answers `201` with the payment, `Location` and `ETag` |
| 8 | Web | Shows "El pago a SAT se envió a aprobación." and the payment's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (`payment.prepare`).

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`: `REQUIRED` on `month`, `bankAccountId`, `paymentDate`, `total`, `count`; `INVALID_FORMAT` on `month` and the reference; a `method` other than `BANCASAT`, `NOT_ALLOWED_VALUE`; a date after today or before 2026-01-01, `OUT_OF_RANGE`; any other field, `UNKNOWN_FIELD`.

**E3: Date before a withholding** (at Step 5) `VALIDATION_FAILED` with `OUT_OF_RANGE` on `paymentDate` and `params.min` (the latest withholding's date); a month of more than 10 000 withholdings, `OUT_OF_RANGE` on `count` (a payment to SAT has at most 10 000 lines). For `IMPUESTO` (A1, at Step 3): a `month` after the payment date's month, `OUT_OF_RANGE` on `month` with `params.max` (BR-PAY-030).

**E4: Nothing pending** (at Step 4) `PAY_SAT_NOTHING_PENDING` (BR-PAY-027): `422` with `params.month`.

**E5: The total changed** (at Step 4) `PAY_SAT_TOTAL_CHANGED` (BR-PAY-027): `409` with `params.total` and `params.count` (the current ones); the page reloads the month.

**E6: Bank account** (at Step 5) `VALIDATION_FAILED` (BR-TRE-002): an id that is not a bank account of the company, `REFERENCE_NOT_FOUND` on `bankAccountId`; an inactive one, `REFERENCE_INACTIVE`; one not in GTQ, `NOT_ALLOWED_VALUE` (a bank account's currency is GTQ by a database check today, so this answer cannot be reached yet). Nothing is saved.

**E7: Missing, replayed or reused key** [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`. **E8: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE` (BR-NUM-002).

**E9: Reference already used** (at Step 6) `PAY_SAT_REFERENCE_DUPLICATE` (BR-PAY-027, BR-PAY-029, BR-TRE-018): `409`, with `params.payment` (the number of the payment that has it) when the check finds it, none when the registry's unique index refuses a second preparation at once. Since slice 14b the reference is claimed as `BANCASAT` in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018), once per bank account (no longer per company) among the live documents, compared upper-cased without spaces; a rejection, a void or a change frees it. Nothing is saved.

**E10: Tax type not in force** (A1, at Step 4) `PAY_SAT_TAX_TYPE_UNKNOWN` (BR-TAX-026): `422` with `params.taxType` and `params.date`; a code that is not one of BR-TAX-026's types on the payment date. Nothing is saved.

**E11: The type's role names no account** (A1, at Step 4) `PAY_SYSTEM_ACCOUNT_MISSING` (BR-COA-007, BR-PAY-030): `422` with `params.role` (the type's role, for example `ISO_PAYABLE`); only when no `accountId` is sent.

**E12: Account not allowed** (A1, at Step 4) `PAY_SAT_ACCOUNT_NOT_ALLOWED` (BR-PAY-030): `422` with `params.accountId`; an `accountId` that is not the account one of the six tax roles of BR-TAX-026 names now (`ISR_WITHHELD`'s, a bank's or any other refused). No status check is needed: an account a role names stays an active posting account (BR-COA-007, `account_system_role_guard`).

#### Alternative Flows

**A2: A DUCA (kind `DUCA`)** (since slice 16f; BR-PUR-017, BR-PAY-030, c-103 a, R-9; the accounts provisional on a-53). The user picks "DUCA de importación" on "Nuevo pago a SAT" (or "Pagar a SAT" on the DUCA's card of the import file, `?duca=`): the DUCA (UC-PAY-070's list), the bank account, the date (not before the DUCA's), the BancaSAT reference (optional) and notes. The body is `{ "kind": "DUCA", "ducaId": "…", "bankAccountId": "…", "paymentDate": "2026-12-12", "method": "BANCASAT", "reference": null, "notes": null }`; `month`, `total`, `count`, `amount` and `taxType` are not fields of this kind (`UNKNOWN_FIELD`): the amount is the DUCA's DAI plus IVA and the month is that of the DUCA's date. Step 4 locks the DUCA `FOR NO KEY UPDATE` (`RESOURCE` as `REFERENCE_NOT_FOUND` on `ducaId` when it is not the company's, `PUR_DUCA_STATUS_INVALID` 409 when annulled, `PUR_DUCA_PAID` 409 with the holder's number when another payment, pending or posted, holds it, `OUT_OF_RANGE` on `paymentDate` before the DUCA's date); Step 6 inserts the payment (`kind` `DUCA`, `total` the DUCA's, `line_count` 1) with its one line (`line_kind` `DUCA`, `duca_id`, `account_id` the DUCA's own stored payable account, the amount). One payment per DUCA, and a rejected or voided payment frees it. **Lock order:** the DUCA, the bank account `FOR SHARE`, the registry's row, the `PSA` counter. Approval, rejection and void are those of every kind (A1 of UC-PAY-021 and UC-PAY-023): the entry debits the DUCA's payable (the account its entry credited, `DUCA_PAYABLE`) and credits the bank, no dimension. The DUCA cannot be voided while the payment is pending or posted (UC-PUR-025 E9). Test cases: TC-PAY-020-10, TC-PAY-020-11.

**A1: Another tax (kind `IMPUESTO`)** (since slice 14h; BR-PAY-030, BR-TAX-026, N-9 b). The user picks "Otros impuestos" on "Nuevo pago a SAT": Tipo de impuesto (UC-PAY-026's types on the payment date), Mes del impuesto, Monto, Cuenta a debitar (the type's account by default, or another tax role's account, UC-PAY-026), Cuenta bancaria, Fecha del pago, Referencia BancaSAT (optional), Observaciones. The body is `{ "kind": "IMPUESTO", "taxType": "IVA", "month": "2026-11", "bankAccountId": "…", "paymentDate": "2026-12-11", "amount": 1250000, "accountId": null, "method": "BANCASAT", "reference": null, "notes": null }`: `taxType`, `month`, `bankAccountId`, `paymentDate` and `amount` (1 to 1 000 000 000 000 cents) required; `total` and `count` are not fields of this kind (`UNKNOWN_FIELD`), nor `taxType`, `amount` and `accountId` of the kind `ISR_RETENCIONES`. No withholding is read or locked: Step 4 checks the type on the payment date (E10) and resolves the account, the type's role's (E11) or the one sent (E12); Step 5 checks the bank account (E6); Step 6 claims the reference (E9), takes the `PSA` number, inserts the payment (`kind` `IMPUESTO`, `tax_type`, `total` the amount, `line_count` 1) with its one line (`line_kind` `IMPUESTO`, `account_id`, the amount) and opens the round. Nothing computes the amount (a-15, a-16). Two payments of one type and month are allowed (a complementary one). **Lock order:** the bank account `FOR SHARE`, the registry's row, the `PSA` counter.

#### API Endpoint

`POST /api/v1/sat-payments`: synchronous. **`Idempotency-Key` required.** Body `{ "month": "2026-12", "bankAccountId": "…", "paymentDate": "2027-01-12", "total": 25000, "count": 1, "method": "BANCASAT", "reference": null, "notes": null }` (`method`, `reference` and `notes` optional).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Response** `201`, `Location`, `ETag: "1"`: the payment as UC-PAY-019 shows it.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_SAT_NOTHING_PENDING` (422), `PAY_SAT_TOTAL_CHANGED` (409), `PAY_SAT_REFERENCE_DUPLICATE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-020-01 | Prepare on screen | A posted payment with a withheld invoice, by the spec | The treasurer clicks "Pagar a SAT" for the month, confirms | The notice; the payment is pending | The withholding shows "En pago a SAT"; in `finally` the payment is rejected | e2e |
| TC-PAY-020-02 | Prepared | Two pending withholdings of December, one of November | `POST` for December with their total and count | `201 PENDIENTE_APROBACION` with `PSA-<year>-000001` | The two withholdings `EN_PAGO_SAT` naming it, November's untouched; round `OPEN`, `step_count` 1, `SUBMIT`; `sat_payment.prepare` event; no entry; the bank account not marked | api |
| TC-PAY-020-03 | The total changed, nothing pending | A withholding posted after the page loaded; a month with none | `POST` with the old total; for the empty month | `409 PAY_SAT_TOTAL_CHANGED` with the current total and count; `422 PAY_SAT_NOTHING_PENDING` | No number taken (the series' last value unchanged) | api |
| TC-PAY-020-04 | Refusals | A payment date before a withholding's | `method` `TRANSFERENCIA`; a date in the future; before the latest withholding; a 41-character reference; an inactive bank account; no key; the same key and another body; a reference already used; as the finance manager only (no `payment.prepare`) | `400`/`403`/`409`/`422` with the codes (`PAY_SAT_REFERENCE_DUPLICATE`, `IDEMPOTENCY_KEY_REUSED`) | Nothing changes after each; the same key and body replays the answer | api |
| TC-PAY-020-06 | Another tax prepared (A1) | The five tax roles and `VAT_DEBIT` named | An IVA payment with no account; an ISO payment debiting the ISR payable's account | `201 PENDIENTE_APROBACION` each, `kind` `IMPUESTO`, one line | The line's account the type's role's, then 211020202 with `accountChosen` true in `sat_payment.prepare`; no withholding moved; no entry | api |
| TC-PAY-020-07 | Another tax refused (A1, E3, E10..E12) | `ISO_PAYABLE` names no account | `taxType` `IVA_X`; ISO with no account; `accountId` the account of `ISR_WITHHELD`, of a bank, of an expense; `total` with `IMPUESTO`; `amount` with `ISR_RETENCIONES`; a month after the payment's month; `amount` 0 | `422 PAY_SAT_TAX_TYPE_UNKNOWN`; `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `ISO_PAYABLE`; `422 PAY_SAT_ACCOUNT_NOT_ALLOWED` three times; `400` with `UNKNOWN_FIELD` twice; `400` `OUT_OF_RANGE` on `month`; `400` | Nothing saved; no number taken | api |
| TC-PAY-020-08 | Another tax on screen (A1) | The demo's first company | The treasurer prepares "Otros impuestos", IVA of the previous month, Q100.00 | The notice; the page shows the type and the account; the finance manager opens it and sees no withholdings table | In `finally` the finance manager rejects it | e2e |

| TC-PAY-020-05 | Concurrent preparations and a void | Two preparations of one month at once; a supplier payment's void at the same time as a preparation | Both | One `201` and one `PAY_SAT_NOTHING_PENDING` or `PAY_SAT_TOTAL_CHANGED`; the void and the preparation serialise on the withholding with no deadlock | Each withholding is in at most one live payment | api |
| TC-PAY-020-10 | A DUCA is paid to SAT (UC-PAY-020 A2) | A file with its DUCA; a treasurer and a finance manager | Prepare, prepare again, void the DUCA, approve, void the DUCA, void the payment, reject a new one, void the DUCA | `201`; `409 PUR_DUCA_PAID` twice; the entry Dr the payable, Cr the bank; the DUCA is voidable only once no live payment holds it; then `409 PUR_DUCA_STATUS_INVALID` | `duca.payment` on the file | api |
| TC-PAY-020-11 | The database proves a DUCA payment and holds its DUCA | A pending DUCA payment | The owner breaks the line count, the shape, the amount, the account, the month, the date, a second live payment and the DUCA's void | Each refused with its own clause | `sat_payment_kind_duca_ck`, `sat_payment_line_shape_ck`, `sat_payment_lines_agree`, `sat_payment_duca_line_agrees`, `import_duca_guard` | database |

---

### UC-PAY-021: Approve a payment to SAT

**Goal:** A finance manager who did not prepare the payment approves it, which posts it.

**Description:** Approves a `PENDIENTE_APROBACION` payment to SAT (`Approvals.approve`; the preparer cannot, BR-APR-002) and, in the same transaction, posts one entry of type EG, origin PURCHASING, document `SAT_PAYMENT`, dated the payment date (today in the current month when that month is closed, BR-JRN-018): one debit line per account the payment's withholdings credited (normally the role `ISR_WITHHELD`'s, each with the sum of its withholdings, no dimension) and one credit line of the total on the bank account's ledger account, which must be the one read when the payment was prepared. It marks the bank account as having movements (BR-TRE-008) and the withholdings `PAGADA_SAT`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" on a pending payment's page; confirms |

**Preconditions:** Permissions `payment.read` and `payment.approve`; the payment is `PENDIENTE_APROBACION`.

**Postconditions (Success):** Status `CONTABILIZADO`, `entry_id` set; the round `APPROVED`; the withholdings `PAGADA_SAT`; the bank account's `has_movements` set; an `audit_event` `sat_payment.approve` (INFO) with the number, the total and the entry; the ledger's `journal_entry.post`.

**Rules:** BR-PAY-027, BR-PAY-030, BR-APR-002, BR-TRE-008, BR-JRN-004, BR-JRN-018

**Prototype:** none (V136 posts at once, against legacy 2106).

**Revision 14h** (2026-12-11): A1, the approval of a payment of the kind `IMPUESTO`.

**Lock order:** the payment, its round, the withholdings in id order, the bank account (`BankAccounts.markUsed`), then `Postings.post`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the payment, clicks "Aprobar", confirms the total |
| 2 | Web | Sends `POST /api/v1/sat-payments/{id}/approve` with `If-Match` |
| 3 | System | Locks the payment by its id; checks it is `PENDIENTE_APROBACION`, then the version |
| 4 | System | `Approvals.approve` (BR-APR-002, closes the round `APPROVED`); locks the payment's withholdings and checks each is `EN_PAGO_SAT` naming this payment |
| 5 | System | Reads the account of the role `ISR_WITHHELD` for the withholdings' accounts: each must be active |
| 6 | System | `BankAccounts.markUsed` on the bank account and its ledger account (E6, E7) |
| 7 | System | `Postings.post` the entry (E8); sets `CONTABILIZADO` and the entry; sets the withholdings `PAGADA_SAT`; audit event |
| 8 | System | Answers `200` with the payment and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.approve`). **E2: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; "Aprobar" is disabled with "Usted preparó este pago". **E3: Wrong status** (at Step 3) `PAY_SAT_PAYMENT_STATUS_INVALID`: `409` with `params.status`. **E4: A withholding is not as prepared** (at Step 4) `PAY_WITHHOLDING_STATUS_INVALID`: `409`. **E5: Role account missing or inactive** (at Step 5) `PAY_SYSTEM_ACCOUNT_MISSING` with `params.role` `ISR_WITHHELD` (the role names no account); an account of the role that is inactive is refused by the ledger's posting (`JRN_ACCOUNT_INACTIVE`, E8). **E6: Bank account inactive** `PAY_BANK_ACCOUNT_INACTIVE`. **E7: Its ledger account changed** `PAY_BANK_ACCOUNT_CHANGED`. **E8: The posting is refused** `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED` (the current month closed too), `JRN_ACCOUNT_*`: the payment stays pending. **E9: Stale or missing version, not found** [api]. **E10: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE`.

#### Alternative Flows

**A1: Another tax (kind `IMPUESTO`)** (since slice 14h; BR-PAY-030). Steps 4 and 5 read no withholding and no role: the entry debits the account the line names, fixed at the preparation (a role changed since neither moves nor blocks it; an account made inactive since is refused by the posting, E8), for the amount, "{tax type} {YYYY-MM} · PSA-…", and credits the bank for it, no dimension on either line; its concept "Pago a SAT PSA-… · {tax type} {YYYY-MM} · BANCASAT". Lock order: the payment, its round, the bank account (`markUsed`), the posting.

#### API Endpoint

`POST /api/v1/sat-payments/{id}/approve`: synchronous. **`If-Match` required.** No body.

**Sample Response** `200`, `ETag: "3"`: the payment `CONTABILIZADO` with its `entry`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PAY_SAT_PAYMENT_STATUS_INVALID` (409), `PAY_WITHHOLDING_STATUS_INVALID` (409), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `PAY_BANK_ACCOUNT_INACTIVE` (422), `PAY_BANK_ACCOUNT_CHANGED` (409), `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-021-01 | Approve on screen | A pending payment to SAT from the spec | The finance manager approves | "Contabilizado" with the entry | The withholding shows "Pagada a SAT"; in `finally` the payment is voided | e2e |
| TC-PAY-021-02 | Approved and posted | A pending payment of two withholdings | B approves | `200 CONTABILIZADO` | Entry EG dated the payment date, document `SAT_PAYMENT`: one debit on 211020204 for the total, one credit on the bank ledger account; withholdings `PAGADA_SAT`; round `APPROVED`; `sat_payment.approve` and `journal_entry.post` events | api |
| TC-PAY-021-03 | The preparer cannot | A payment prepared by A | A approves (also the administrator preparer) | `422 APR_SEGREGATION_OF_DUTIES` | Nothing changes | api |
| TC-PAY-021-04 | Wrong status, version, tenant | A posted payment; a rejected one | Approve each; `If-Match: "0"`; none; another tenant's id; as the treasurer | `409`; `412`; `428`; `404`; `403` | | api |
| TC-PAY-021-05 | The posting refused keeps it pending | The payment's month closed and the current month closed | Approve | `409 JRN_PERIOD_CLOSED`; with only its month closed, the entry is dated today (BR-JRN-018) | The payment pending, its withholdings `EN_PAGO_SAT` | api |
| TC-PAY-021-06 | The bank account | A payment whose bank account was deactivated or changed its ledger account | Approve | `422 PAY_BANK_ACCOUNT_INACTIVE`; `409 PAY_BANK_ACCOUNT_CHANGED` | `has_movements` is set by a posted payment (BR-TRE-008) | api |
| TC-PAY-021-07 | The role account | The role names no account | Approve | `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `ISR_WITHHELD` | Pending | api |
| TC-PAY-021-08 | A concurrent void and approval | The same payment | Approve and reject at once | One `200`, the other `409 PAY_SAT_PAYMENT_STATUS_INVALID` or `VERSION_CONFLICT` | | api |
| TC-PAY-021-10 | Another tax approved and posted (A1) | A pending ISO payment of 75 000 debiting 211020209 | B approves | `200 CONTABILIZADO` | Entry EG dated the payment date, document `SAT_PAYMENT`: line 1 debits 211020209 75 000, line 2 credits the bank's ledger account; the bank account marked; no withholding touched | api |
| TC-PAY-021-11 | A role changed after the preparation (A1) | A pending IVA payment on 211020201; then `VAT_DEBIT` cleared | Approve; void | `200` each | The entry debits 211020201; the reversal too | api |
| TC-PAY-021-12 | The database keeps a tax payment's shape (BR-PAY-030) | A posted ISO payment | As the owner role: a second line on an `IMPUESTO` payment; an `IMPUESTO` line on a payment of withholdings; a line with both a withholding and an account; an `IMPUESTO` payment whose line debits an expense account no tax role names; an `IMPUESTO` payment with no tax type, a withholdings' payment with one, a tax type outside the six; then, with the journal's line guards off, the posted payment's debit on another account | Each refused at the statement or at commit | `sat_payment_kind_tax_ck`, `sat_payment_line_shape_ck`, `sat_payment_lines_agree`, `sat_payment_tax_line_agrees`, `sat_payment_tax_type_ck`, `sat_payment_entry_agrees` name the failure | api |
| TC-PAY-021-09 | The database keeps the order | A pending payment to SAT, then a posted one | As the owner role: a `SAT_PAYMENT` round with `step_count` 2; a `VALIDATE` step; the payment `CONTABILIZADO` with its round `OPEN`; a changed total or bank account; a line changed or deleted; the payment deleted; a withholding paid or freed on its own; a line of another month's withholding; the posted payment annulled with its entry posted; a voided payment's author trail or version changed; then, on a posted payment with the journal's line guards off, a debit on another account, a debit of one cent more and a debit with a branch, a missing debit line, a missing bank line, the bank's credit a cent off and another bank account, each refused by `sat_payment_entry_agrees`; a reference changed on a rejected, voided or pending payment, and any same-status update of one, refused by `sat_payment_guard` | Each refused at the statement or at commit | The application role cannot update the lines or the total (`42501`) | api |

---

### UC-PAY-022: Reject a payment to SAT

**Goal:** A finance manager who did not prepare the payment turns it down with the reason, returning its withholdings to pending.

**Description:** Moves a `PENDIENTE_APROBACION` payment to `RECHAZADO` with a reason (1 to 500 characters), closing the round `REJECTED` (the preparer cannot reject, BR-APR-002). Nothing is posted; its withholdings return to `PENDIENTE_SAT`; it keeps its `PSA` number (BR-NUM-002). Terminal: the treasurer prepares a new one.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" on a pending payment's page, writes the reason, confirms |

**Preconditions:** Permissions `payment.read` and `payment.approve`; the payment is `PENDIENTE_APROBACION`.

**Postconditions (Success):** `RECHAZADO`; round `REJECTED` with the `REJECT` step and its reason; the withholdings `PENDIENTE_SAT` with no payment named; an `audit_event` `sat_payment.reject` (WARNING).

**Rules:** BR-PAY-027, BR-APR-002, BR-NUM-002

**Prototype:** none.

**Lock order:** the payment, its round, the withholdings in id order.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the rejection releases the payment's BancaSAT reference, if it has one, in the bank reference registry.

**Revision 14h** (2026-12-11, BR-PAY-030): a payment of the kind `IMPUESTO` names no withholding, so its rejection moves none (lock order: the payment, its round).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; writes "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/sat-payments/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the payment; checks it is `PENDIENTE_APROBACION`, then the version |
| 4 | System | `Approvals.reject`; sets `RECHAZADO`; returns the withholdings to `PENDIENTE_SAT`; audit event |
| 5 | System | Answers `200` with the payment and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.approve`). **E2: No reason** `VALIDATION_FAILED` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`). **E3: Segregation of duties** `APR_SEGREGATION_OF_DUTIES` (`step` `REJECT`, `role` `SUBMITTER`). **E4: Wrong status** `PAY_SAT_PAYMENT_STATUS_INVALID` (409). **E5: Stale or missing version, not found** [api].

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/sat-payments/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`.

**Sample Response** `200`, `ETag: "2"`: the payment `RECHAZADO` with its round and the reason.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_SAT_PAYMENT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-022-01 | Reject on screen | A pending payment to SAT | The finance manager rejects with a reason | "Rechazado" with the reason | The withholdings show "Pendiente por enterar" again | e2e |
| TC-PAY-022-02 | Rejected, withholdings freed, number kept | A pending payment of two withholdings | B rejects; then a new payment of the month | `200 RECHAZADO`; `201` | Withholdings `PENDIENTE_SAT` with no payment named; round `REJECTED` with the reason; `sat_payment.reject` WARNING; no entry; the `PSA` series' value unchanged by the rejection; the new payment takes the next number and the reference of the rejected one can be used again | api |
| TC-PAY-022-04 | Another tax rejected (revision 14h) | A pending IVA payment | B rejects | `200 RECHAZADO` | No entry, no withholding touched; `sat_payment.reject` | api |
| TC-PAY-022-03 | Refusals | A payment prepared by A; a posted payment | A rejects; `{}`, a blank reason and 501 characters; the posted one; `If-Match: "0"`; none; another tenant's id; as the treasurer | `422 APR_SEGREGATION_OF_DUTIES`; `400` twice; `409`; `412`; `428`; `404`; `403` | Nothing changes after each | api |

---

### UC-PAY-023: Void a payment to SAT

**Goal:** A holder of `payment.void` other than its preparer undoes a posted payment to SAT, returning its withholdings to pending.

**Description:** Voids a `CONTABILIZADO` payment to SAT with a reason (1 to 500 characters): its entry is reversed on the entry's date, or today in the current month once that month is closed (BR-JRN-019); its withholdings return to `PENDIENTE_SAT`; it stays `ANULADO`, terminal, keeping its number and its reference. The preparer cannot void it (BR-APR-007). A bank reconciliation that matched the entry in a closed month does not stop it (conflict #14); an open one does (`TRE_ENTRY_RECONCILED`).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular" on a posted payment's page; writes the reason; confirms |

**Preconditions:** Permissions `payment.read` and `payment.void`; the payment is `CONTABILIZADO`.

**Postconditions (Success):** `ANULADO` with `void_reason`, `voided_at`, `voided_by`; the entry `VOIDED` with its reversal; the withholdings `PENDIENTE_SAT`; an `audit_event` `sat_payment.void` (INFO) and the ledger's `journal_entry.void`.

**Rules:** BR-PAY-027, BR-APR-007, BR-JRN-005, BR-JRN-019

**Prototype:** none.

**Lock order:** the payment, the withholdings in id order, then `Postings.voidFor`.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018, decision 14 of the 14-rest list): the void releases the payment's BancaSAT reference in the bank reference registry (until then a voided payment kept it).

**Revision 14h** (2026-12-11, BR-PAY-030): A1.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular"; writes the reason; confirms |
| 2 | Web | Sends `POST /api/v1/sat-payments/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the payment; checks it is `CONTABILIZADO`, then the version |
| 4 | System | Checks the voider is not the preparer (E5); locks the withholdings |
| 5 | System | `Postings.voidFor` (the reversal's date by BR-JRN-019; the reconciliation holds, E6); sets `ANULADO`; sets the withholdings `PENDIENTE_SAT`; audit event |
| 6 | System | Answers `200` with the payment and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.void`). **E2: No reason** `VALIDATION_FAILED`. **E3: Wrong status** `PAY_SAT_PAYMENT_STATUS_INVALID` (409). **E4: Period** `JRN_PERIOD_CLOSED` (the current month closed too, BR-JRN-019). **E5: The preparer voids it** `JRN_VOID_BY_AUTHOR` (BR-APR-007; `params.document` `SAT_PAYMENT`). **E6: Matched in an open bank reconciliation** `TRE_ENTRY_RECONCILED` (BR-TRE-013). **E7: Stale or missing version, not found** [api]. **E8: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE`.

#### Alternative Flows

**A1: Another tax (kind `IMPUESTO`)** (since slice 14h; BR-PAY-030): no withholding is locked or returned; the entry is reversed and the reference released as for every kind. Lock order: the payment, then `Postings.voidFor`.

#### API Endpoint

`POST /api/v1/sat-payments/{id}/void`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`.

**Sample Response** `200`, `ETag: "4"`: the payment `ANULADO` with `reversal`, `voidReason`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_SAT_PAYMENT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-023-01 | Void on screen | A posted payment to SAT by the spec | Another person voids it with a reason | "Anulado" | The withholdings show "Pendiente por enterar" | e2e |
| TC-PAY-023-02 | Voided, withholdings back | A posted payment of two withholdings | B voids | `200 ANULADO` | Reversal entry; withholdings `PENDIENTE_SAT` with no payment named; `sat_payment.void` event; a new payment can take them | api |
| TC-PAY-023-03 | The supplier payment is voided after | A supplier payment whose withholding is `PAGADA_SAT` | Void the supplier payment (`PAY_ISR_WITHHELD_PAID`); void the SAT payment; void the supplier payment | `409`; `200`; `200` | The withholding is `ANULADA` at the end (BR-PAY-028) | api |
| TC-PAY-023-04 | A closed month | The entry's month closed, the current month open | Void | `200`; the reversal dated today | | api |
| TC-PAY-023-05 | The preparer cannot | A posted payment prepared by A (an administrator) | A voids | `422 JRN_VOID_BY_AUTHOR` with `document` `SAT_PAYMENT` | The guard refuses it as the owner role too | api |
| TC-PAY-023-07 | Another tax voided (A1) | A posted IVA payment prepared by A | B voids; A voids another | `200 ANULADO` with the reversal; `422 JRN_VOID_BY_AUTHOR` | No withholding touched | api |
| TC-PAY-023-06 | Refusals | A pending payment; a voided one | Void each; no reason; as the treasurer; `If-Match: "0"` | `409`; `400`; `403`; `412` | Nothing changes after each | api |

---

### UC-PAY-024: Complete a payment to SAT's BancaSAT reference

**Goal:** The treasurer or the accountant gives, once the payment is posted, the number BancaSAT answered, or corrects it until the bank reconciliation takes the payment.

**Description:** Sets or changes the BancaSAT reference (1 to 40 letters, digits, dashes, slashes and spaces) of a `CONTABILIZADO` payment to SAT. The reference is optional when the payment is prepared (UC-PAY-020): BancaSAT gives its number when the payment is made at the bank, after the approval (R-23 c). It is unique per bank account among the live documents' `BANCASAT` references, claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) since slice 14b (until then per company among the payments not `RECHAZADO`); the old one is released. It records who set it and when, audits the old and the new values, and freezes from the first match of the payment's entry in a bank reconciliation (BR-PAY-029): a closed or open reconciliation that holds the entry asks `treasury.api.BankReconciliations`. It is not a decision on the payment, so its preparer may complete it.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant |
| Trigger | "Completar referencia bancaria" on a posted payment to SAT's page; types the reference; confirms |

**Preconditions:** Permissions `payment.read` and `payment_reference.update`; the payment is `CONTABILIZADO`.

**Postconditions (Success):** `reference`, `reference_set_at` and `reference_set_by` set, `version` one higher; an `audit_event` `sat_payment.reference` (INFO) with the number and the old and the new reference.

**Rules:** BR-PAY-029, BR-PAY-027

**Prototype:** none (V231 keeps the bank reference typed at payment; the late reference is the user's R-23 c).

**Revision 14h** (2026-12-11): served for every kind of payment to SAT (BR-PAY-030's too); nothing in it reads the kind.

**Lock order:** the payment `FOR NO KEY UPDATE`, then (since slice 14b) its entry `FOR NO KEY UPDATE` (`Postings.lockEntry`), so a match, which takes the entry `FOR SHARE`, waits or is seen, then the reconciliation read of the entry, then the registry's row.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Completar referencia bancaria" (or "Cambiar referencia"); types the reference; confirms |
| 2 | Web | Sends `PATCH /api/v1/sat-payments/{id}/bank-reference` with `{ "reference": "…" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the payment; checks it is `CONTABILIZADO`, then the version |
| 4 | System | Locks the payment's entry; asks `BankReconciliations` whether it is matched (E5); claims the reference in the registry, releasing the old one (E6) |
| 5 | System | Writes the reference, `reference_set_at` (the clock) and `reference_set_by`; the audit event |
| 6 | System | Answers `200` with the payment and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment_reference.update`). **E2: Invalid body** `VALIDATION_FAILED`: `REQUIRED`, `INVALID_FORMAT` (characters), `TOO_LONG` (over 40), `UNKNOWN_FIELD`. **E3: Wrong status** `PAY_SAT_PAYMENT_STATUS_INVALID` (409): the payment is not posted. **E4: Stale or missing version, not found** [api]. **E5: Frozen** `PAY_REFERENCE_FROZEN` (BR-PAY-029): `409`; the entry was matched in a bank reconciliation. **E6: Duplicate** `PAY_SAT_REFERENCE_DUPLICATE` (BR-PAY-027): `409` with `params.payment` (the other payment's number); the registry's partial unique index backs it (BR-TRE-018).

#### Alternative Flows

none.

#### API Endpoint

`PATCH /api/v1/sat-payments/{id}/bank-reference`: synchronous. **`If-Match` required.** Body `{ "reference": "BSAT-20270112-8841" }`.

**Sample Response** `200`, `ETag: "4"`: the payment as UC-PAY-019 shows it, with `reference`, `referenceSetAt` and `referenceSetBy`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_SAT_PAYMENT_STATUS_INVALID` (409), `PAY_REFERENCE_FROZEN` (409), `PAY_SAT_REFERENCE_DUPLICATE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-024-01 | Complete on screen | A posted payment to SAT with no reference | The treasurer completes the reference | The page shows it | The change dialog offers "Cambiar referencia" | e2e |
| TC-PAY-024-02 | Set and change | A posted payment with none | Set; change | `200` each | `reference_set_by` and `reference_set_at`; one `sat_payment.reference` event each with the old and the new values; `version` rises | api |
| TC-PAY-024-03 | Unique per bank account, and freed by a rejection | A live payment with reference R; a rejected one with R2 (both on bank account A) | Set R on another posted payment of A; set R2; set R on a posted payment of bank account B | `409 PAY_SAT_REFERENCE_DUPLICATE` with the other number; `200`; `200` | The registry's index refuses a second live row written as the owner role (since slice 14b; `sat_payment_reference_uq` dropped) | api |
| TC-PAY-024-04 | Frozen once matched | A posted payment whose entry a reconciliation matches | Change the reference | `409 PAY_REFERENCE_FROZEN` | Unchanged | api |
| TC-PAY-024-06 | The reconciliation's book item | A posted payment to SAT, a bank statement of its month | `GET /bank-statements/{id}/book-items` before and after the reference is given | The item's document type `SAT_PAYMENT`, `party` `SAT`, `bankReference` null, then BancaSAT's reference | The amount is the payment's total, negative | api |
| TC-PAY-024-05 | Refusals | A pending payment; a voided one | Set on each; no body field; 41 characters; a bad character; `status` in the body; as the finance manager (no `payment_reference.update`); `If-Match: "0"`; none; another tenant's id | `409` twice; `400`s; `403`; `412`; `428`; `404` | Nothing changes after each | api |

---

### UC-PAY-025: Complete an electronic supplier payment's bank reference

**Goal:** The treasurer or the accountant gives, once an ACH or electronic payment is posted, the number and the lot the bank answered, or corrects them until the bank reconciliation takes the payment.

**Description:** Designed and built with slice 14b stage 1 (2026-12-11; gap G-05 of the 14-rest list, BR-PAY-029, BR-TRE-018). Sets or changes the bank reference (1 to 40 letters, digits, dashes, slashes and spaces) and the bank's lot (optional, the same format; null clears it) of a `CONTABILIZADO` supplier payment by `ACH` or `ELECTRONICO`. The bank answers them after the payment is made, so UC-PAY-008 lets such a payment be prepared without them (A6). The reference is claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018): once per bank account and kind of voucher among the live documents of every module; the old one is released. It records who set it and when, audits the old and the new values, and freezes from the first match of the payment's entry in a bank reconciliation, open or closed (BR-PAY-029). The entry keeps what it posted; the reconciliation's book item shows the new reference and the lot (UC-TRE-021). A cheque's number and a legacy transfer's reference never change. It is not a decision on the payment, so its preparer may complete it. UC-PAY-024's twin for the supplier payments.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant |
| Trigger | "Completar referencia bancaria" (or "Cambiar referencia") on a posted ACH or electronic payment's page; types the reference and the lot; confirms |

**Preconditions:** Permissions `payment.read` and `payment_reference.update`; the payment is `CONTABILIZADO` and by `ACH` or `ELECTRONICO`.

**Postconditions (Success):** `reference`, `reference_key`, `bank_lot`, `reference_set_at` and `reference_set_by` set, `version` one higher; the registry's row of the old reference released and one of the new claimed; an `audit_event` `supplier_payment.reference` (INFO) with the number and the old and the new reference and lot.

**Rules:** BR-PAY-029, BR-PAY-016, BR-TRE-018

**Prototype:** none (V231 keeps the bank reference typed at payment; the late reference is the user's R-23 c, widened to the supplier payments by the 14-rest list, gap G-05).

**Lock order:** the payment `FOR NO KEY UPDATE`, then its entry `FOR NO KEY UPDATE` (`Postings.lockEntry`: a match takes the entry `FOR SHARE`, so a match and a change serialise), then the reconciliation read of the entry, then the registry's rows (the old one's release, the new one's insert under its unique index).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Completar referencia bancaria"; types "Referencia" and, optionally, "Lote"; confirms |
| 2 | Web | Sends `PATCH /api/v1/supplier-payments/{id}/bank-reference` with `{ "reference": "…", "lot": "…" }` and `If-Match` |
| 3 | System | Checks `payment.read`; validates the body; in one transaction locks the payment; checks it is `CONTABILIZADO` (E3), by `ACH` or `ELECTRONICO` (E7), then the version (E4) |
| 4 | System | Locks the payment's entry; asks `BankReconciliations` whether it is matched (E5) |
| 5 | System | Claims the reference on the payment's bank account as the method's kind, releasing the old one (E6); writes the reference, its key, the lot, `reference_set_at` (the clock) and `reference_set_by`; the audit event |
| 6 | System | Answers `200` with the payment (UC-PAY-007) and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment_reference.update`, then `payment.read`). **E2: Invalid body** `VALIDATION_FAILED`: `REQUIRED` (`reference`), `INVALID_FORMAT` (characters), `TOO_LONG` (over 40), `UNKNOWN_FIELD`. **E3: Wrong status** `PAY_PAYMENT_STATUS_INVALID` (409) with `params.status`: the payment is not posted. **E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`. **E5: Frozen** `PAY_REFERENCE_FROZEN` (BR-PAY-029): `409`; the entry was matched in a bank reconciliation, open or closed. **E6: Duplicate** `TRE_REFERENCE_DUPLICATE` (BR-TRE-018): `409` with `params.documentType` and `params.documentId` of the live document that holds it; the registry's partial unique index backs it. **E7: Not an electronic payment** `PAY_REFERENCE_METHOD` (BR-PAY-029): `422` with `params.method`; a cheque's number and a transfer's reference never change. Nothing changes after any of them.

#### Alternative Flows

**A1: The same reference again** (at Step 5): the payment already holds the key, so the registry keeps its row; only the lot and `reference_set_*` change (and the audit event records it).

#### API Endpoint

`PATCH /api/v1/supplier-payments/{id}/bank-reference` (`updateSupplierPaymentBankReference`): synchronous. **`If-Match` required.** Body `{ "reference": "ACH-20270112-0041", "lot": "L-118" }`.

**Sample Response** `200`, `ETag: "4"`: the payment as UC-PAY-007 shows it, with `reference`, `bankLot`, `referenceSetAt` and `referenceSetBy`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_PAYMENT_STATUS_INVALID` (409), `PAY_REFERENCE_FROZEN` (409), `TRE_REFERENCE_DUPLICATE` (409), `PAY_REFERENCE_METHOD` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-025-01 | Complete on screen | A posted `ACH` payment with no reference | The treasurer completes the reference and the lot on the payment's page | The page shows them | The dialog then offers "Cambiar referencia" | e2e |
| TC-PAY-025-02 | Set and change | A posted `ACH` payment with none | Set R1 with lot L1; change to R2 with no lot | `200` each | `reference_set_by` and `reference_set_at`; one `supplier_payment.reference` event each with the old and the new values; `version` rises; R1's registry row released, R2's live; `bankLot` null after the second | api |
| TC-PAY-025-03 | Unique per bank account and kind | A live bank movement or payment holding `ACH` R on the payment's bank account | Set R; set R on a payment of another bank account | `409 TRE_REFERENCE_DUPLICATE` with the holder's type and id; `200` | Nothing changes on the refusal | api |
| TC-PAY-025-04 | Frozen once matched | A posted `ELECTRONICO` payment whose entry a reconciliation matches | Change the reference | `409 PAY_REFERENCE_FROZEN` | Unchanged | api |
| TC-PAY-025-05 | Refusals | A pending `ACH` payment; a voided one; a posted cheque; a posted `TRANSFERENCIA` | Set on each; no `reference`; 41 characters; a bad character in the lot; `status` in the body; as the finance manager (no `payment_reference.update`); `If-Match: "0"`; none; another tenant's id | `409` twice; `422 PAY_REFERENCE_METHOD` twice; `400`s; `403`; `412`; `428`; `404` | Nothing changes after each | api |
| TC-PAY-025-06 | The reconciliation's book item | A posted `ACH` payment with no reference, a bank statement of its month | `GET /bank-statements/{id}/book-items` before and after the reference and lot are given | `bankReference` and `lot` null, then the new ones | The entry's own reference unchanged (the payment's number) | api |
| TC-PAY-025-07 | The database's guard | A posted `ACH` payment; a posted cheque | As the application role: change the cheque's reference; the `ACH` payment's reference with `reference_set_at` null; its lot on a pending payment | Each refused by `supplier_payment_guard` or `supplier_payment_reference_set_ck` | | api |

---

### UC-PAY-026: List the kinds of payment to SAT and the tax types with their accounts on a date

**Goal:** The treasurer preparing a payment to SAT sees what can be paid on the payment date: the month's ISR withholdings and each other tax, with the account each would debit.

**Description:** Designed and built with slice 14h (2026-12-11; gap G-13, N-9 b, BR-TAX-026, BR-PAY-030). Answers, for a date (today in Guatemala when none is given), the kind `ISR_RETENCIONES` with the role `ISR_WITHHELD`, then each tax type of BR-TAX-026 in force on that date with its role, and for each the account the role names now (null when it names none). "Nuevo pago a SAT" reads it to offer "Tipo de impuesto" and "Cuenta a debitar" (the type's account by default, or another tax role's account, UC-PAY-020 A1). A fixed catalogue: no paging, filter or sort.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (and every reader of payments) |
| Trigger | "Nuevo pago a SAT" opens, or its payment date changes |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-TAX-026, BR-PAY-030

**Prototype:** V231's `taxOptions152` (L26461), the six taxes with their accounts in the payment form.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sat-payment-types?date=2026-12-11` |
| 2 | System | Reads `tax.api.TaxPaymentTypes` on the date, then the account each role names (`ledger.api.SystemAccounts`) with its code and name |
| 3 | System | Answers `200` with `{ "items": [...], "page": {...} }`, the withholdings' kind first, then the types in the list's order |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.read`).

**E2: Invalid parameter** `QUERY_PARAM_INVALID` with `params.param`: a `date` that is not `YYYY-MM-DD` or not a calendar date, a repeated `date`, or any other parameter.

#### Alternative Flows

**A1: A date before the first type** (2026-01-01): only the withholdings' kind.


#### API Endpoint

`GET /api/v1/sat-payment-types` (`listSatPaymentTypes`): synchronous.

**Sample Response** `200`:

```json
{
  "items": [
    { "kind": "ISR_RETENCIONES", "taxType": null, "role": "ISR_WITHHELD", "account": { "id": "…", "code": "211020204", "name": "ISR retenido por pagar" } },
    { "kind": "IMPUESTO", "taxType": "IVA", "role": "VAT_DEBIT", "account": { "id": "…", "code": "211020201", "name": "IVA por pagar" } },
    { "kind": "IMPUESTO", "taxType": "ISO", "role": "ISO_PAYABLE", "account": null }
  ],
  "page": { "size": 7, "hasNext": false }
}
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-026-01 | The kinds and the types of a date | The five tax roles and `VAT_DEBIT` named, then `ISO_PAYABLE` cleared | `GET ?date=` today; `GET` with no date | `200`, seven items each time | The order, the roles, `ISR_WITHHELD`'s and `VAT_DEBIT`'s accounts, `account` null for ISO | api |
| TC-PAY-026-02 | Before the first type, invalid parameters | | `date=2025-12-31`; `date=2026-02-30`, `date=11/12/2026`, `sort`, `page`, two dates | The withholdings' kind alone; `400 QUERY_PARAM_INVALID` naming each | | api |
| TC-PAY-026-03 | Permission | A user without `payment.read` | `GET` | `403` | | api |
| TC-PAY-026-04 | The list and the database agree | | `GET`; the definitions of `sat_payment_tax_type_ck`, `sat_payment_tax_line_agrees` and `system_account_role_ck` | The check lists the types, the function the types' roles, and every role is one the ledger accepts | A new type or role changes the three together | api |

---

### UC-PAY-070: List the DUCAs a payment to SAT may still pay

**Goal:** The treasurer preparing a payment to SAT of kind `DUCA` (UC-PAY-020 A2) chooses among the DUCAs of import files that no pending or posted payment holds.

**Description:** Designed and built with slice 16f (2026-12-12; gap G-30, BR-PUR-017, BR-PAY-030). Answers the live DUCAs (`CONTABILIZADA`) of the company that no payment to SAT, pending or posted, holds, newest first, at most 200 (no more are signalled; provisional): id, number, date, total (DAI plus IVA), the import file's id and number and the payable account the payment would debit.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (and every reader of payments) |
| Trigger | "Nuevo pago a SAT" with the kind "DUCA de importación", or "Pagar a SAT" on a DUCA's card |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PUR-017, BR-PAY-030

**Prototype:** none (V231 has no DUCA payment).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sat-payment-ducas` |
| 2 | System | Reads the company's live DUCAs not named by a pending or posted `sat_payment_line`, with their file and payable account |
| 3 | System | Answers `200` with `{ "items": [...], "page": {...} }` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.read`).

**E2: Any parameter** `QUERY_PARAM_INVALID` with `params.param`.

#### Alternative Flows

**A1: None to pay:** `items` is empty; the form says so.

#### API Endpoint

`GET /api/v1/sat-payment-ducas` (`listSatPayableDucas`): synchronous.

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-070-01 | The DUCAs to pay | A file with its DUCA, then a payment of it, then its rejection | `GET /api/v1/sat-payment-ducas` each time | The DUCA listed, not listed while the payment is pending, listed again once rejected; `400 QUERY_PARAM_INVALID` for any parameter | `items[*].id`, `total` | api |

### UC-PAY-035: Ask to upload a non-FEL document's support for a supplier

**Goal:** The person recording a non-FEL purchase (a `NOFEL` invoice: a document that is not a FEL DTE) sends its support, a PDF or an image, before the invoice is recorded.

**Description:** Designed and built with slice 14b stage 2 (2026-12-11; gap G-14 of the 14-rest list, BR-PAY-041, ADR-0019 as amended). An invoice posts at its insert (UC-PAY-003) and cannot take a file afterwards, so its support is uploaded first, owned by the supplier: the platform's file store (ADR-0019) prepares one part `file` of purpose `invoice-support` under the key `t/<tenant>/invoice-support/<supplierId>/<fileId>` and answers a presigned `PUT`. The file is not usable until UC-PAY-036 confirms it. The twin of a supplier's documents (UC-SUP-021, slice T-SUP).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, treasurer, accountant (`supplier_invoice.post`) |
| Trigger | "Adjuntar soporte" on the invoice form with "Documento no FEL" chosen (on "Registrar factura" or "Registrar factura y pagar"); picks the file |

**Preconditions:** Permission `supplier_invoice.post`; the supplier is the company's.

**Postconditions (Success):** A `stored_file` row `PENDING` of purpose `invoice-support`, part `file`, owner the supplier, `created_by` the person, expiring with the upload window; nothing else. No audit event (the confirm records it).

**Rules:** BR-PAY-041

**Prototype:** V231's manual capture of a non-FEL document (`chooseManual159`, N-13 a): the document typed with its support attached.

**Lock order:** none (no row of the company is changed).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the support's file on the invoice form |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/invoice-supports/uploads` with `{ "file": { "contentType", "size" } }` |
| 3 | System | Checks `supplier_invoice.post`; validates the body; checks the supplier exists (E2); checks the type and the size against the policy (E3); prepares the upload |
| 4 | System | Answers `201` with `uploadId`, `expiresAt` and `file { url, headers }` |
| 5 | Web | Sends the bytes to the link with exactly its headers, then confirms (UC-PAY-036) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005). **E2: Not found** (at Step 3) `RESOURCE_NOT_FOUND` (404): no such supplier, another company's, or a malformed id. **E3: A type or a size not allowed** (at Step 3) `FILE_TYPE_NOT_ALLOWED` (422, `allowed`: PDF, JPEG, PNG, WebP) or `FILE_TOO_LARGE` (422, `max` 10 000 000), the store's own (ADR-0019, BR-PAY-041). Nothing is prepared. **E4: The body** (at Step 3) [api] `VALIDATION_FAILED` (`REQUIRED`, `UNKNOWN_FIELD`).

#### Alternative Flows

**A1: The upload is never confirmed** (after Step 4): the store's nightly purge removes the pending row and its object once expired (ADR-0019).

#### API Endpoint

`POST /api/v1/suppliers/{id}/invoice-supports/uploads` (`askInvoiceSupportUpload`): synchronous. Body `{ "file": { "contentType": "application/pdf", "size": 182044 } }`.

**Sample Response** `201`: `{ "uploadId": "…", "expiresAt": "2026-12-11T16:15:00Z", "file": { "url": "https://…", "headers": { "Content-Type": "application/pdf" } } }`.

**Error codes:** `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-035-01 | Ask, send, confirm | An active supplier | Ask for a PDF; send the bytes; confirm (UC-PAY-036) | `201`, then `200` | The pending row's purpose `invoice-support`, owner the supplier, key under `invoice-support/<supplier>/`; after the confirm `ATTACHED` | api |
| TC-PAY-035-02 | Refusals | A supplier; another tenant's supplier | A `text/plain` file; 10 000 001 bytes; no `file`; another tenant's supplier; an unknown id; as a reader without `supplier_invoice.post` | `422 FILE_TYPE_NOT_ALLOWED`; `422 FILE_TOO_LARGE`; `400`; `404` twice; `403` | Nothing prepared | api |

---

### UC-PAY-036: Confirm a non-FEL document's support

**Goal:** Once the file is sent, the store reads it back and the support becomes one an invoice may cite.

**Description:** Designed and built with slice 14b stage 2 (2026-12-11; BR-PAY-041, ADR-0019 as amended). The store reads the object back, checks its signature is the declared type (a PDF's `%PDF-`, an image's own) and its size, and marks the row `ATTACHED`. The answer's `id` is the file's id, which UC-PAY-003 cites as `supportFileId`. Only the person who asked for the upload confirms it. A confirmed support no invoice cites is released by the nightly clean-up a day after its confirm (A1).

| Field | Value |
|---|---|
| Primary Actor | The person who asked for the upload (UC-PAY-035) |
| Trigger | The web, once the bytes are sent |

**Preconditions:** Permission `supplier_invoice.post`; an upload of purpose `invoice-support` asked by the person, pending and unexpired.

**Postconditions (Success):** The `stored_file` row `ATTACHED`; an `audit_event` `invoice_support.confirm` (INFO) with the supplier, the type and the size.

**Rules:** BR-PAY-041

**Prototype:** as UC-PAY-035.

**Lock order:** the store's own (the upload's row).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `PUT /api/v1/invoice-supports/{uploadId}/confirm` |
| 2 | System | Checks `supplier_invoice.post`; reads the upload's supplier among the person's uploads of the purpose (E2); the store reads the object back and checks it (E3); marks it `ATTACHED`; the audit event |
| 3 | System | Answers `200` with `{ id, supplierId, contentType, size, download }` |
| 4 | Web | Shows the support's name and size on the form, with "Ver" and "Quitar" (quitar only forgets it on the form; the clean-up releases it) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005). **E2: No such upload** (at Step 2) `FILE_UPLOAD_NOT_FOUND` (422): unknown, another person's, of another purpose, expired or confirmed already (ADR-0019). **E3: The file is not what was declared** (at Step 2) `FILE_NOT_UPLOADED`, `FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED` (422), the store's own: never sent, over the size, or its bytes not the declared type (BR-PAY-041).

#### Alternative Flows

**A1: Never cited** (after Step 3): the purchasing nightly job (03:40 Guatemala; `bba.invoice-support.cleanup.enabled`, on unless configured off) releases each confirmed support no invoice cites, confirmed more than 24 hours before, under its supplier's lock (the lock UC-PAY-003 holds while it checks and inserts), cited-or-not read again under it; the store's purge then deletes the object (ADR-0019 as amended; provisional).

#### API Endpoint

`PUT /api/v1/invoice-supports/{uploadId}/confirm` (`confirmInvoiceSupport`): synchronous; no body. The path names the upload: the file's id is not known before the confirm (the list's `{fileId}`, renamed).

**Sample Response** `200`: `{ "id": "…", "supplierId": "…", "contentType": "application/pdf", "size": 182044, "download": { "url": "https://…", "expiresAt": "…" } }`.

**Error codes:** `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TOO_LARGE` (422), `FILE_TYPE_NOT_ALLOWED` (422), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-036-01 | Confirm | An upload sent | Confirm | `200` | `ATTACHED`; one `invoice_support.confirm` event; the answer's `id` the file's | api |
| TC-PAY-036-02 | Refusals | An upload of another person; one whose bytes are a text declared as PDF; one confirmed already | Confirm each | `422 FILE_UPLOAD_NOT_FOUND`; `422 FILE_TYPE_NOT_ALLOWED`; `422 FILE_UPLOAD_NOT_FOUND` | Nothing attached | api |
| TC-PAY-036-03 | The clean-up | Three confirmed supports: one cited by an invoice, one uncited confirmed 25 hours ago, one uncited confirmed an hour ago | Run the clean-up | Only the second released | The first frozen with its invoice; the third still citable | api |

---

### UC-PAY-037: Mark a non-FEL invoice's support reviewed

**Goal:** Another person than the recorder checks the support of a non-FEL invoice and marks it reviewed, so that "Soporte por revisar" empties.

**Description:** Designed and built with slice 14b stage 2 (2026-12-11; BR-PAY-041, BR-APR-002). A `NOFEL` invoice carries no SAT authorisation, so its support is checked by a second person: the review is written once, by another person than the recorder, on an invoice that is neither voided nor discarded, and never undone. The database's guard backs each of these (`supplier_invoice_guard`, as restated by the migration `pay_invoice_support`). The review changes no amount, no entry and no balance.

| Field | Value |
|---|---|
| Primary Actor | Accountant, treasurer, purchasing assistant (`supplier_invoice.post`), not the recorder |
| Trigger | "Marcar soporte revisado" on the invoice's page |

**Preconditions:** Permissions `supplier_invoice.read` (the page) and `supplier_invoice.post`; the invoice has a support, is not `ANULADA` or `DESCARTADA`, and its support is not reviewed.

**Postconditions (Success):** `support_reviewed_at` and `support_reviewed_by` set, `version` one higher; an `audit_event` `supplier_invoice.support_review` (INFO) with the number.

**Rules:** BR-PAY-041, BR-APR-002

**Prototype:** none (V231 attaches the support; its review by a second person is the 14-rest list's design, decision under N-13 a).

**Lock order:** the invoice `FOR NO KEY UPDATE`.

**Counts:** "Soporte por revisar" on "Facturas de proveedor" loses the invoice.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the support ("Ver soporte"), then clicks "Marcar soporte revisado" and confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/support/review` with `If-Match` |
| 3 | System | Checks `supplier_invoice.post`; locks the invoice (E2); checks the version (E3), the status and that it is not reviewed (E4), and the person (E5); writes the review; the audit event |
| 4 | System | Answers `200` with the invoice (UC-PAY-002) and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005). **E2: Not found** (at Step 3) `RESOURCE_NOT_FOUND` (404): no such invoice, another company's, or an invoice without a support. **E3: Stale or missing version** [api] `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428). **E4: Not allowed** (at Step 3) `PAY_SUPPORT_NOT_ALLOWED` (422) with `params.reason` `STATUS` (voided or discarded) or `REVIEWED` (reviewed already) (BR-PAY-041). **E5: The recorder** (at Step 3) `PAY_SUPPORT_REVIEW_BY_RECORDER` (409): the person recorded the invoice, ADMIN included (BR-APR-002, BR-PAY-041); the web hides the button for the recorder.

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/support/review` (`reviewSupplierInvoiceSupport`): synchronous; no body. **`If-Match` required.**

**Sample Response** `200`, `ETag: "2"`: the invoice with `support { "contentType": "application/pdf", "size": 182044, "download": {…}, "reviewedBy": { "id": "…", "name": "…" }, "reviewedAt": "…" }`.

**Error codes:** `PAY_SUPPORT_NOT_ALLOWED` (422), `PAY_SUPPORT_REVIEW_BY_RECORDER` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-037-01 | Review | A `NOFEL` invoice recorded by A | B reviews it | `200` | `support.reviewedBy` B; one `supplier_invoice.support_review` event; `version` rises; the list's `supportPending=true` no longer has it | api |
| TC-PAY-037-02 | Refusals | The invoice; a `FACT` invoice; a voided `NOFEL` invoice | A reviews it; B twice; B on the `FACT`; B on the voided; `If-Match: "0"`; none | `409 PAY_SUPPORT_REVIEW_BY_RECORDER`; `200` then `422` `REVIEWED`; `404`; `422` `STATUS`; `412`; `428` | Nothing else changes | api |
| TC-PAY-037-03 | The database's guard | A recorded `NOFEL` invoice; a reviewed one | As the application role: write the review as the recorder; review again; change `support_file_id`; clear the review | Each refused by `supplier_invoice_guard` | | api |
| TC-PAY-037-04 | Review on screen | A `NOFEL` invoice recorded by another person | Filter "Soporte por revisar"; open it; "Ver soporte"; "Marcar soporte revisado" | The page shows who reviewed it | The filter no longer lists it | e2e |

---

### Slice 14c-1: supplier and import advances (designed 2026-12-11)

Built from the 14-rest list's build stage 5 (gaps G-19 and G-20; decisions c-25 a, c-27 a, R-4 b, a-45 a, 14-v231 decision 2 RAN), every open point taken with its recommendation under the user's standing decision of 2026-12-11 and reported. Stage a (this text): the advance, its record and cancel, and its payment by a supplier payment's `ANTICIPO` line. Stage b adds its application to an invoice with the ISR to recover (UC-PAY-003, UC-PAY-012, UC-PAY-014 as revised); stage c the refund RAN (UC-PAY-031..034, below UC-PAY-040). Quetzales only: an advance in dollars waits for slice 16b. An employee's advance (`EMPLEADO`) is slice 14c-2's.

**Entities** (`purchasing` owns them; migrations `coa_advances_role` and `pay_advance`):

- `advance` (tenant, RLS): `number` (`ANT-YYYY-NNNNNN`, BR-NUM-002, the year of `advance_date`), `kind` (`PROVEEDOR`, `IMPORTACION`; `EMPLEADO` for 14c-2), `supplier_id` (or, for 14c-2, `employee_id`: exactly one), `branch_id`, `advance_date` (2026-01-01 or later, not after today), `currency` (`GTQ` only), `amount` (cents, 1 to 1 000 000 000 000), `purpose` (1 to 500 characters, one line), `purchase_order_id` (optional, `PROVEEDOR` only, an order of the same supplier, c-27 a), `status` (`PENDIENTE_PAGO`, `PAGADO`, `LIQUIDADO` for 14c-2, `CANCELADO`), `account_id` (the account it lives on: null until its first payment's approval writes the role `ADVANCES`'s, kept from then on), `cancel_reason`, `cancelled_at`, `cancelled_by`, and the standard columns. Its guard (`advance_guard`) inserts it `PENDIENTE_PAGO` at version 1 with no account and no cancel, changes only the status, the account (from null, once) and the cancel columns with the version one up, admits only `PENDIENTE_PAGO` → `PAGADO`, `PAGADO` → `PENDIENTE_PAGO` and `PENDIENTE_PAGO` → `CANCELADO`, and refuses delete and truncate. Its balance is computed, never stored (`advance_balance`: the amount once `PAGADO`; stages b and c subtract what is applied and refunded and add the ISR to recover). A deferred check (`advance_agrees`, run by the advance's own trigger and by the payment's check) proves at commit: at most one live (pending or posted) payment line names it, of its supplier, for its whole amount; `PAGADO` exactly while a posted payment pays it; `CANCELADO` with no live line; the balance never below 0.
- `supplier_payment_line` gains `kind` (`APLICACION`, every line before, by the column's default; `ANTICIPO`) and `advance_id`; `invoice_id` is required exactly on `APLICACION` and `advance_id` exactly on `ANTICIPO`, whose ISR is 0 (`supplier_payment_line_target_ck`); an advance is named once per payment (`supplier_payment_line_advance_uq`, keyed by payment and advance); that one live payment at a time pays it is `advance_agrees`' deferred check, so a payment rejected or voided frees it for another.
- `supplier_payment.bank_amount` is stored (it was generated): `total` − `isr_total` + Σ `ANTICIPO`, proved by `supplier_payment_lines_agree`; `total` stays Σ `APLICACION`, 0 for a payment of advances alone, which C-004, BR-PAY-013's holds, the aging and the statement read as before. `supplier_balance_write` writes nothing for a payment of total 0.
- The ledger: the role `ADVANCES` (BR-COA-007, provisional a-52 a: V41's 112040105 "Cuentas por liquidar" in the demo). The document type `ADVANCE_REFUND` and the type `IN` for origin `PURCHASING` come with stage c's refund, admitted after the migration that installs its agreement (db-reviewer 2026-12-11, W4).

**Lock order:** the supplier always before its advances ("The payments' lock order"). An advance's record: the order `FOR SHARE` → the supplier `FOR SHARE` → the branch `FOR SHARE` → the `ANT` counter. Its cancel: the advance `FOR NO KEY UPDATE` alone; a payment's preparation takes the advance's lock after the supplier's and checks its status under it, so a cancel and a preparation of one advance serialise on the advance.

**Revisions of built use cases** (each in its own section): UC-PAY-008 (A7, E15, E16), UC-PAY-009 (E14, E15), UC-PAY-010 (E12), UC-PAY-007 (a line's `kind` and `advance`), UC-PAY-030 (a payment of advances alone is no movement).

**Audit:** `advance.create` (INFO) and `advance.cancel` (WARNING), entity type `advance`; a payment's `supplier_payment.prepare` and `supplier_payment.approve` events name the advances they pay.

---

### UC-PAY-027: List advances

**Goal:** Purchasing, treasury and accounting see the advances given to suppliers and for imports, with what each still holds.

**Description:** Designed and built with slice 14c-1 (2026-12-11; BR-PAY-045). A paged list of the company's advances, filtered by supplier, kind, status, branch, order, an open balance and a range of dates, or a text in the number or the purpose. Its rows answer as UC-PAY-028 without `payments`.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, accountant, treasurer, managers, auditor |
| Trigger | "Anticipos" under "Cuentas por pagar"; the payment form's advance picker |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-045, BR-APR-005

**Prototype:** V231's supplier advances (the 14-rest list, G-19).

**Counts:** none: a paged list with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/advances` with the filters and a sort |
| 2 | System | Validates the parameters; reads the company's advances with their balance (`advance_balance`), supplier, branch, order and account; `open=true` keeps those `PAGADO` with a balance above 0 |
| 3 | System | Answers `200` with `{ "items": [...], "page": {...} }` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance.read`).

**E2: Invalid parameter** `QUERY_PARAM_INVALID` with `params.param`, `SORT_FIELD_INVALID`: a `kind` or `status` outside its values, `open` other than `true` or `false`, a date that is not `YYYY-MM-DD`, an id that is not a UUID, `q` above 50 characters; a sort other than `advanceDate`, `number`, `amount`.

#### Alternative Flows

**A1: Default order** `-advanceDate` (then the number, then the id, newest first).

**A2: Another company's advances** are never listed (ADR-0004).

#### API Endpoint

`GET /api/v1/advances` (`listAdvances`): synchronous. Filters `supplierId`, `kind` (repeatable), `status` (repeatable), `branchId`, `purchaseOrderId`, `open`, `from`, `to` (the advance date), `q`. Sort `advanceDate`, `number`, `amount` (default `-advanceDate`).

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-027-01 | The list, its default order and its filters | Four advances, one dated two days back, one an import's, one paid; a second company | The default; `sort=amount`; `kind`, `open`, `status`, `q`, `to`, `supplierId`; as the second company | `200` each | The default by date then number newest first; by amount; each filter; the paid one's balance; the second company sees none and gets `404` on one | api |
| TC-PAY-027-02 | Invalid parameters and permission | | `sort=purpose`; an unknown `kind` or `status`; `open=yes`; `from=2026-02-30`; `supplierId=1`; a user without `advance.read` | `400` each with its code; `403` | | api |

---

### UC-PAY-028: See an advance

**Goal:** See one advance with its balance, the account it lives on and the payments that paid it.

**Description:** Designed and built with slice 14c-1 (2026-12-11; BR-PAY-045). Since stage b (BR-PAY-032, BR-PAY-046) the answer adds `applied` (what posted invoices apply), `isrToRecover` (the ISR withheld at those applications, which stays on the balance) and `invoices`, the live and voided invoices that name it (`id`, `number`, `status`, `invoiceDate`, `total`, `applied`, `isr`; by number), tested by TC-PAY-003-59 and TC-PAY-003-61; since stage c (BR-PAY-031) `refunded` (what its live refunds returned, which the balance subtracts) and `refunds`, its refunds in any status (`id`, `number`, `status`, `refundDate`, `amount`; newest first), tested by TC-PAY-033-01 and TC-PAY-034-01.

| Field | Value |
|---|---|
| Primary Actor | As UC-PAY-027 |
| Trigger | A row of "Anticipos" |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-045, BR-APR-005

**Prototype:** As UC-PAY-027.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/advances/{id}` |
| 2 | System | Reads the advance with its balance, supplier, branch, order, account, who recorded and who cancelled it, and the supplier payments whose lines name it (any status, by payment number) |
| 3 | System | Answers `200` with the advance and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not found** `RESOURCE_NOT_FOUND` (404): an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: Paid, then its payment voided**: `PENDIENTE_PAGO` again with its `account` kept, both payments listed.

#### API Endpoint

`GET /api/v1/advances/{id}` (`getAdvance`): synchronous.

**Sample Response** `200`:

```json
{
  "id": "…", "number": "ANT-2026-000001", "kind": "PROVEEDOR",
  "supplier": { "id": "…", "code": "PRV-2026-000004", "name": "Repuestos, S.A.", "nit": "1234567" },
  "branch": { "id": "…", "code": "01", "name": "Central" },
  "advanceDate": "2026-12-11", "currency": "GTQ", "amount": 500000, "balance": 500000,
  "purpose": "Anticipo de compra de repuestos", "purchaseOrder": { "id": "…", "number": "OC-2026-000012" },
  "status": "PAGADO", "account": { "id": "…", "code": "112040105", "name": "Cuentas por Liquidar" },
  "cancelReason": null, "cancelledAt": null, "cancelledBy": null, "version": 2,
  "createdAt": "…", "createdBy": "…", "recordedBy": { "id": "…", "name": "…" }, "updatedAt": "…", "updatedBy": "…",
  "payments": [ { "id": "…", "number": "PAG-2026-000031", "status": "CONTABILIZADO", "paymentDate": "2026-12-11", "amount": 500000 } ]
}
```

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-028-01 | An advance with its payment, balance and account | An advance paid by a posted payment | `GET`; a random id; a user without `advance.read` | `200`; `404`; `403` | `PAGADO`, balance 500 000, account 112040105, the payment listed `CONTABILIZADO` | api |

---

### UC-PAY-029: Record an advance to a supplier or for an import

**Goal:** Purchasing records money the company will give a supplier ahead of its invoice, so treasury can pay it and accounting can apply it later.

**Description:** Designed and built with slice 14c-1 (2026-12-11; BR-PAY-045, c-25 a: "Compras registra"; c-27 a: an order's advance). The advance is recorded `PENDIENTE_PAGO` and posts nothing: it is paid by a supplier payment's `ANTICIPO` line (UC-PAY-008, UC-PAY-009), which debits the role `ADVANCES`. An advance for an import (`IMPORTACION`) names no order; slice 16 links it to its import file.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant (or the accountant) |
| Trigger | "Nuevo anticipo" on "Anticipos" |

**Preconditions:** Permission `advance.create`. The supplier is `ACTIVO`.

**Postconditions (Success):** One advance `PENDIENTE_PAGO` with its `ANT` number; one `audit_event` `advance.create`.

**Rules:** BR-PAY-045, BR-PAY-014, BR-NUM-002, BR-APR-005

**Prototype:** As UC-PAY-027.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo anticipo": Tipo (Proveedor, Importación), Proveedor (active suppliers), Sucursal, Fecha (today), Monto (Q), Orden de compra (optional, the supplier's open orders, Proveedor only), Propósito; clicks "Registrar anticipo" |
| 2 | Web | Sends `POST /api/v1/advances` with an `Idempotency-Key` |
| 3 | System | Validates the body: `kind` `PROVEEDOR` or `IMPORTACION`; `supplierId`, `branchId` UUIDs; `advanceDate` from 2026-01-01 to today (Guatemala); `currency` `GTQ` when given; `amount` 1 to 1 000 000 000 000; `purpose` 1 to 500 characters on one line; `purchaseOrderId` only for `PROVEEDOR`; unknown fields refused |
| 4 | System | In one transaction: reads the order `FOR SHARE` when given (the company's, E3) |
| 5 | System | Reads the supplier and the branch `FOR SHARE` (the company's, the branch active; the order the supplier's, E3); checks the supplier `ACTIVO` (E4) and the order `APROBADA` or `FACTURADA_PARCIAL` (E5) |
| 6 | System | Takes the next `ANT` number of the advance date's year (`NumberSequences.next`, BR-NUM-002); inserts the advance; inserts the `audit_event` `advance.create` |
| 7 | System | Answers `201` with the advance, `Location` and `ETag: "1"` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance.create`).

**E2: Invalid body** `VALIDATION_FAILED` (BR-PAY-045): each fault of step 3 at once, with its field and code (`kind` `EMPLEADO` is `NOT_ALLOWED_VALUE` until slice 14c-2, `currency` other than `GTQ` until slice 16b).

**E3: A reference cannot be used** `VALIDATION_FAILED`: `REFERENCE_NOT_FOUND` on `supplierId`, `branchId` or `purchaseOrderId`; `REFERENCE_INACTIVE` on `branchId`; `REFERENCE_NOT_ALLOWED` on `purchaseOrderId` of another supplier (c-27 a); no number is taken.

**E4: Supplier not active** `PAY_SUPPLIER_NOT_ACTIVE` (422) (BR-PAY-014).

**E5: Order not open** `PAY_ORDER_NOT_OPEN` (409) with `params.status`.

**E6: Missing, replayed or reused key** [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`.

#### Alternative Flows

**A1: An import's advance** (`IMPORTACION`): no order; otherwise the same.

**A2: A replay** of the same key and body answers the stored `201`.

#### API Endpoint

`POST /api/v1/advances` (`createAdvance`): synchronous, `Idempotency-Key` required.

**Sample Request:**

```json
{ "kind": "PROVEEDOR", "supplierId": "…", "branchId": "…", "advanceDate": "2026-12-11", "amount": 500000,
  "purpose": "Anticipo de compra de repuestos", "purchaseOrderId": "…" }
```

**Sample Response** `201`: as UC-PAY-028, `status` `PENDIENTE_PAGO`, `balance` 0, `account` null, `payments` empty.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `PAY_ORDER_NOT_OPEN` (409), `PAY_SUPPLIER_NOT_ACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-029-01 | Record an advance, numbered ANT of its year, pending payment | An approved order of the supplier | The sample with the order; an import's advance | `201`, `ETag: "1"`, `Location` | `ANT-YYYY-NNNNNN`; `PENDIENTE_PAGO`; balance 0; the order; account null; `recordedBy`; no payments; the counter at 1; the audit event `advance.create`; the import's kind | api |
| TC-PAY-029-02 | The body's faults | Another supplier's approved order | `EMPLEADO`; `USD`; an import with an order; tomorrow; amount 0; a blank purpose; unknown supplier and branch; the other supplier's order | `400 VALIDATION_FAILED` each, with its field and code | No number taken | api |
| TC-PAY-029-03 | A supplier not active, an order not open, permission | A blocked supplier; a draft order | Each; a user without `advance.create` | `422 PAY_SUPPLIER_NOT_ACTIVE`; `409 PAY_ORDER_NOT_OPEN`; `403` | | api |
| TC-PAY-029-04 | The database guards the advance | An advance `PENDIENTE_PAGO` | As the owner role: change its amount; set it `LIQUIDADO`; set it `PAGADO` with an account and no payment; delete it | Each refused | Still `PENDIENTE_PAGO` | api |
| TC-PAY-029-05 | Record on screen (slice 14c-1 stage d) | | The accountant's "Nuevo anticipo" from the rail's "Anticipos": supplier, branch, Q1,500.00, a purpose | The advance's page | The toast names the ANT number; "Pendiente de pago" with its note; amount 1,500.00, balance 0.00, no payment; the list shows it | e2e |

---

### UC-PAY-040: Cancel an advance not yet paid

**Goal:** An advance that will not be paid is closed with its reason, so it is offered to no payment.

**Description:** Designed and built with slice 14c-1 (2026-12-11; BR-PAY-045). Only a `PENDIENTE_PAGO` advance is cancelled, and not while a pending payment names it; a paid one is refunded instead (stage c, UC-PAY-033). `CANCELADO` is terminal.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager or finance manager |
| Trigger | "Cancelar anticipo" on the advance's page |

**Preconditions:** Permission `advance.cancel`.

**Postconditions (Success):** The advance `CANCELADO` with its reason, who and when; one `audit_event` `advance.cancel` (WARNING).

**Rules:** BR-PAY-045, BR-APR-005

**Prototype:** As UC-PAY-027.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cancelar anticipo", types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/advances/{id}/cancel` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body (`reason` 1 to 500 characters, one line) |
| 4 | System | Locks the advance `FOR NO KEY UPDATE`; checks it is `PENDIENTE_PAGO` (E3), at the version sent (E5), and named by no payment `PENDIENTE_APROBACION` (E4) |
| 5 | System | Sets it `CANCELADO` with the reason, who and when, the version one up; inserts the `audit_event` `advance.cancel` (WARNING) |
| 6 | System | Answers `200` with the advance and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance.cancel`).

**E2: Invalid body** [api] `VALIDATION_FAILED`: no reason, a blank one, one above 500 characters, an unknown field.

**E3: Not pending payment** `PAY_ADVANCE_STATUS_INVALID` (409) with `params.status` and `params.advance` (BR-PAY-045): already paid or cancelled.

**E4: A pending payment pays it** `PAY_ADVANCE_IN_USE` (409) with `params.advance` and `params.document` (the payment's number) (BR-PAY-045): the payment is rejected first (UC-PAY-011).

**E5: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

**A1: The user cancels the dialog**: nothing is sent.

#### API Endpoint

`POST /api/v1/advances/{id}/cancel` (`cancelAdvance`): synchronous, `If-Match` required.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PAY_ADVANCE_STATUS_INVALID` (409), `PAY_ADVANCE_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-040-01 | Cancel an advance not yet paid, with its reason | An advance `PENDIENTE_PAGO` | A stale version; then the current one; again; a payment of it | `412`; `200`, `ETag: "2"`; `409 PAY_ADVANCE_STATUS_INVALID`; `409 PAY_ADVANCE_STATUS_INVALID` | `CANCELADO`, the reason, `cancelledBy`; the audit event `advance.cancel` | api |
| TC-PAY-040-02 | No cancel while a payment holds it or once paid, permission | A pending payment of the advance | Cancel; approve the payment, cancel; a user without `advance.cancel`; an empty reason | `409 PAY_ADVANCE_IN_USE` naming the payment; `409 PAY_ADVANCE_STATUS_INVALID`; `403`; `400` | | api |
| TC-PAY-040-03 | Cancel on screen (slice 14c-1 stage d) | An advance pending payment, recorded by the accountant | The finance manager's "Cancelar anticipo" with a reason | "Cancelado" | No "Pagar anticipo" nor "Registrar reintegro" for this profile; the note shows the reason; the action is gone | e2e |

---

### Slice 14c-1 stage c: an advance's refund (designed and built 2026-12-11)

A supplier gives back money of an advance it was paid (BR-PAY-031; 14-v231 decision 2 RAN; the 14-rest list, build stage 5, part c). The refund is recorded into a bank account of the company and posts at once, as a cashier's repayment does; it needs no approval (the 14-v231 list: "refunds need no approval"), and another person than its recorder voids it (BR-APR-007). It consumes the advance's open balance (BR-PAY-045), the ISR to recover included (BR-PAY-046: the ISR an invoice withheld at the application stays on the advance until applied or refunded). Every open point taken with its recommendation under the user's standing decision of 2026-12-11 and reported.

**Entities** (`purchasing` owns it; migration `pay_advance_refund`; treasury's `tre_advance_refund_types` and the ledger's `jrn_advance_refund_type` admit its type after it):

- `advance_refund` (tenant, RLS): `number` (`RAN-YYYY-NNNNNN`, BR-NUM-002, the year of `refund_date`), `advance_id`, `payment_id` (the posted supplier payment that paid the advance when the refund was recorded, frozen; not a document chain: a refund and its payment are matched as book items alone only with `bank.approve`, UC-TRE-011 A5, security review of stage c, TC-PAY-033-07), `bank_account_id`, `bank_ledger_account_id` and `credit_account_id` (the accounts its entry debits and credits), `refund_date` (2026-01-01 or later), `amount` (cents, 1 to 1 000 000 000 000), `reference` (the bank's deposit reference, 1 to 40 characters), `statement_line_id` (optional), `status` (`CONTABILIZADO`, `ANULADO`), `entry_id`, `void_reason`, `voided_at`, `voided_by`, and the standard columns. Its guard (`advance_refund_guard`) inserts it `CONTABILIZADO` at version 1 with no void, changes it only `CONTABILIZADO` → `ANULADO` on its own void columns with the version one up, the voider its updater and never its recorder (`advance_refund_void_ck` behind it), and refuses delete and truncate. A deferred check (`advance_refund_agrees`, run by the refund's own trigger, by `journal_entry_advance_refund_tg` on the journal and by `bank_statement_line_claim_advance_refund_tg` on the line's claim) proves at commit: a `PROVEEDOR` or `IMPORTACION` advance, credited on the account it lives on, dated on or after it; at the record, the payment posted, paying the advance, dated on or before the refund, and the bank account in GTQ, marked as having movements, on the ledger account the entry debits; its entry its own (`PURCHASING`, `IN`, `ADVANCE_REFUND`, `MAIN`, of its date, amount and number, `POSTED` while it is `CONTABILIZADO` and `VOIDED` once `ANULADO`), of two lines: the bank's ledger account debited with no dimension, the advance's account credited with the advance's branch; recorded from a line, matched with it in the same transaction (BR-TRE-015) and holding its claim, `ACTIVA` while posted and `LIBERADA` once voided (BR-TRE-016); then `advance_agrees`.
- `advance_balance` subtracts the live refunds' amounts; `advance_agrees` adds: a live refund keeps the advance `PAGADO` by the posted payment the refund names (so that payment is not voided while it lives).
- The ledger: the document type `ADVANCE_REFUND` (origin `PURCHASING`, type `IN`); treasury: the claim's and the bank reference's type `ADVANCE_REFUND` (a `DEPOSITO`).

**Lock order:** "The payments' lock order" (stage c).

**Audit:** `advance_refund.record` and `advance_refund.void` (CRITICAL, as a cashier's repayment, which also moves money outside an approval round), entity type `advance_refund`.

---

### UC-PAY-031: List the advances' refunds

**Goal:** Treasury and accounting see the money suppliers gave back of their advances.

**Description:** Designed and built with slice 14c-1 stage c (2026-12-11; BR-PAY-031). A paged list of the company's refunds, filtered by advance, supplier, bank account, status and a range of dates, or a text in the `RAN` number, the advance's `ANT` number or the deposit reference. Its rows answer as UC-PAY-032.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, managers, auditor |
| Trigger | The refunds of an advance's page; a future "Reintegros de anticipos" (stage d) |

**Preconditions:** Permission `advance.read` (the 14-rest list; 14-v231's `payment.read` superseded).

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-031, BR-APR-005

**Prototype:** V231's supplier advances (the 14-rest list, G-19).

**Counts:** none: a paged list with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/advance-refunds` with the filters and a sort |
| 2 | System | Validates the parameters; reads the company's refunds with their advance (and its balance), supplier, payment, bank account and entry |
| 3 | System | Answers `200` with `{ "items": [...], "page": {...} }` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance.read`).

**E2: Invalid parameter** `QUERY_PARAM_INVALID` with `params.param`, `SORT_FIELD_INVALID`: a `status` outside its values, a date that is not `YYYY-MM-DD` or `from` after `to`, an id that is not a UUID, `q` above 50 characters; a sort other than `refundDate`, `number`, `amount`.

#### Alternative Flows

**A1: Default order** `-refundDate` (then the number, then the id, newest first; index `advance_refund_date_idx`); by `amount`, `advance_refund_amount_idx`; one advance's, `advance_refund_advance_idx`.

**A2: Another company's refunds** are never listed (ADR-0004).

#### API Endpoint

`GET /api/v1/advance-refunds` (`listAdvanceRefunds`): synchronous. Filters `advanceId`, `supplierId`, `bankAccountId`, `status` (repeatable), `from`, `to` (the refund date), `q`. Sort `refundDate`, `number`, `amount` (default `-refundDate`).

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-031-01 | The list, its default order and its filters | Three refunds of one date on two advances, one voided; a second company | The default; `advanceId` with `sort=amount`; `status=ANULADO`; `q` (a number, lower case); `sort=reference`; `status=VIVO`; as the second company; without `advance.read` | `200`; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `404`; `403` | The default by number newest first on a tie of dates; each filter | api |

---

### UC-PAY-032: See an advance's refund

**Goal:** See one refund with its advance, the bank account it entered, its reference and its entry.

**Description:** Designed and built with slice 14c-1 stage c (2026-12-11; BR-PAY-031).

| Field | Value |
|---|---|
| Primary Actor | As UC-PAY-031 |
| Trigger | A refund on an advance's page |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-031, BR-APR-005

**Prototype:** As UC-PAY-031.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/advance-refunds/{id}` |
| 2 | System | Reads the refund with its advance (number, kind, its balance now), supplier, the payment that paid the advance, bank account, entry and reversal, who recorded and who voided it |
| 3 | System | Answers `200` with the refund and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not found** `RESOURCE_NOT_FOUND` (404): an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: Voided**: `ANULADO` with its reason, who and when, its entry `VOIDED` and the reversal's number.

#### API Endpoint

`GET /api/v1/advance-refunds/{id}` (`getAdvanceRefund`): synchronous.

**Sample Response** `200`:

```json
{
  "id": "…", "number": "RAN-2026-000001", "status": "CONTABILIZADO",
  "advance": { "id": "…", "number": "ANT-2026-000004", "kind": "PROVEEDOR", "balance": 300000 },
  "supplier": { "id": "…", "code": "PRV-2026-000004", "legalName": "Repuestos, S.A.", "nit": "1234567", "status": "ACTIVO" },
  "payment": { "id": "…", "number": "PAG-2026-000031" },
  "bankAccount": { "id": "…", "name": "BI Monetaria", "bankName": "Banco Industrial", "accountNumber": "…", "active": true },
  "refundDate": "2026-12-11", "currency": "GTQ", "amount": 200000, "reference": "DEP-77", "statementLineId": null,
  "entry": { "id": "…", "number": "IN-2026-000012", "status": "POSTED" }, "reversal": null,
  "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1,
  "createdAt": "…", "createdBy": "…", "recordedBy": { "id": "…", "name": "…" }, "updatedAt": "…", "updatedBy": "…"
}
```

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-032-01 | A refund with its advance, payment, bank account and entry | A refund of 25 000 with `DEP-32` | `GET`; a random id; a user without `advance.read` | `200`, `ETag: "1"`; `404`; `403` | The advance's number, kind and balance 75 000; the payment; the bank account; GTQ; the amount and reference; `recordedBy` | api |

---

### UC-PAY-033: Record an advance's refund

**Goal:** Treasury records money a supplier gave back of an advance, so the advance's balance falls and the bank's books show the deposit.

**Description:** Designed and built with slice 14c-1 stage c (2026-12-11; BR-PAY-031, BR-PAY-045, BR-TRE-016, BR-TRE-018). The refund posts at once an `IN` entry: Dr the bank account's ledger account, Cr the account the advance lives on with the advance's branch. Its amount is at most the advance's open balance, the ISR to recover included (BR-PAY-046). It may be recorded from a bank statement line that credits the amount, and is then matched with it (BR-TRE-015). No approval (the 14-v231 list).

| Field | Value |
|---|---|
| Primary Actor | Treasurer (or the accountant) |
| Trigger | "Registrar reintegro" on a paid advance's page (stage d); a statement line's "Registrar desde la línea" (stage d) |

**Preconditions:** Permission `advance_refund.create`; from a line also `bank.read` and `bank.reconcile`. The advance is `PAGADO`.

**Postconditions (Success):** One refund `CONTABILIZADO` with its `RAN` number and its `IN` entry; the deposit reference claimed on the bank account; from a line, the line matched and claimed; one `audit_event` `advance_refund.record` (CRITICAL).

**Rules:** BR-PAY-031, BR-PAY-045, BR-PAY-046, BR-TRE-008, BR-TRE-015, BR-TRE-016, BR-TRE-018, BR-NUM-002, BR-JRN-013, BR-JRN-014, BR-JRN-018, BR-APR-005

**Prototype:** As UC-PAY-031.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a paid advance's page, opens "Registrar reintegro": Cuenta bancaria (active, GTQ), Fecha (today), Monto (up to the balance), Referencia del depósito; clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/advance-refunds` with an `Idempotency-Key` |
| 3 | System | Validates the body: `advanceId`, `bankAccountId` UUIDs; `refundDate` `YYYY-MM-DD` when given; `amount` 1 to 1 000 000 000 000; `reference` 1 to 40 characters on one line; `statementLineId` a UUID when given; unknown fields refused. With a line, the session holds `bank.read`, then `bank.reconcile` (E7) |
| 4 | System | In one transaction: locks the advance `FOR NO KEY UPDATE` (the company's, E3); checks its kind `PROVEEDOR` or `IMPORTACION` (E4) and its status `PAGADO` (E5); reads the posted payment that paid it |
| 5 | System | Reads the bank account (the company's, active, GTQ, E3, E11) and holds it: `BankAccounts.markUsed` on its first movement, else `FOR SHARE` (BR-TRE-008) |
| 6 | System | The date: `refundDate`, else today; from the payment's date (and the advance's) to today (E9) |
| 7 | System | Reads the advance's open balance under its lock (`advance_balance`); the amount at most that (E6); reads the advance's account and branch `FOR SHARE`, the account an active posting account with no required dimension and the branch active (E4) |
| 8 | System | Claims the deposit reference on the bank account as `DEPOSITO` (`BankReferences.claim`, E10); takes the next `RAN` number of the date's year; posts the `IN` entry (`Postings.post`, reference the `RAN` number: line 1 Dr the bank's ledger account, line 2 Cr the advance's account with its branch; a closed month posts today, BR-JRN-018); inserts the refund; inserts the `audit_event` `advance_refund.record` (CRITICAL) |
| 9 | System | Answers `201` with the refund (UC-PAY-032), `Location` and `ETag: "1"` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance_refund.create`).

**E2: Invalid body** `VALIDATION_FAILED`: each fault of step 3 at once, with its field and code.

**E3: A reference cannot be used** `VALIDATION_FAILED`: `REFERENCE_NOT_FOUND` on `advanceId`, `bankAccountId` or `statementLineId` (another company's too); `REFERENCE_INACTIVE` on `bankAccountId`; `NOT_ALLOWED_VALUE` on `bankAccountId` in another currency. No number is taken.

**E4: The advance cannot be refunded here** `PAY_ADVANCE_NOT_ALLOWED` (422) (BR-PAY-031, BR-JRN-013) with `params.reason`: `KIND` (an employee's advance, slice 14c-2's), `ACCOUNT` (the account it lives on is no longer an active posting account or requires a dimension, with `params.account`), `BRANCH_INACTIVE` (its branch is inactive, with `params.branch`); and `params.advance`.

**E5: Not paid** `PAY_ADVANCE_STATUS_INVALID` (409) with `params.status` and `params.advance` (BR-PAY-045): pending payment or cancelled.

**E6: Above the balance** `PAY_REFUND_ABOVE_BALANCE` (422) with `params.available` (cents) (BR-PAY-031); the database refuses the advance below 0 too (`advance_agrees`).

**E7: A statement line without the reconciliation's permissions** `AUTH_FORBIDDEN` with `params.permission` (`bank.read`, then `bank.reconcile`), before any lock.

**E8: The line does not fit** (A1) `TRE_LINE_AMOUNT_MISMATCH` (422) with `params.lineAmount`, `params.amount`, `params.kind` `ADVANCE_REFUND`; `TRE_LINE_STATUS_INVALID` (409) with `params.reason` `OTHER_ACCOUNT` (a line of another bank account) or the line's state (`MATCHED`, `POSTED` with the claim's document, ...); the statement's refusals (`TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN`) (BR-TRE-015, BR-TRE-016).

**E9: The date out of range** `VALIDATION_FAILED` with `OUT_OF_RANGE` on `refundDate` (`params.min`, `params.max`): before the payment that paid the advance, after today, or out of the line's window (A1).

**E10: The deposit reference is taken** `TRE_REFERENCE_DUPLICATE` (409) with `params.documentType` and `params.documentId` (BR-TRE-018): another live document holds it on the bank account.

**E11: The bank account changed meanwhile** `PAY_BANK_ACCOUNT_INACTIVE` (422): deactivated or moved to another ledger account between the read and the hold.

**E12: The period refuses the date** `JRN_PERIOD_MISSING`, `JRN_PERIOD_FUTURE`; from a line, `JRN_PERIOD_CLOSED` (a refund matched with a line keeps the line's month, BR-TRE-015).

**E13: Missing, replayed or reused key** [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`.

#### Alternative Flows

**A1: From a bank statement line** (`statementLineId`): the line, read first to tell another account's (E8), is held by treasury (`StatementPostings.lockLine`), credits exactly the amount (E8), and gives the date: absent, the first day of its window not before the payment; given, within its window (E9). The period is checked open (`Postings.checkPeriod`). After the entry posts, the line is matched with line 1 of the entry and claimed for the refund (`StatementPostings.claimAndMatch`, BR-TRE-016).

**A2: The ISR to recover refunded** (BR-PAY-046): the balance includes the ISR an invoice withheld at the application; a refund may return it, and that invoice's void then waits for the refund's (UC-PAY-004 E18).

**A3: A replay** of the same key and body answers the stored `201`.

#### API Endpoint

`POST /api/v1/advance-refunds` (`createAdvanceRefund`): synchronous, `Idempotency-Key` required.

**Sample Request:**

```json
{ "advanceId": "…", "bankAccountId": "…", "refundDate": "2026-12-11", "amount": 200000, "reference": "DEP-77",
  "statementLineId": null }
```

**Sample Response** `201`: as UC-PAY-032.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `PAY_ADVANCE_STATUS_INVALID` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_REFERENCE_DUPLICATE` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `PAY_ADVANCE_NOT_ALLOWED` (422), `PAY_REFUND_ABOVE_BALANCE` (422), `PAY_BANK_ACCOUNT_INACTIVE` (422), `TRE_LINE_AMOUNT_MISMATCH` (422), `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_FUTURE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-033-01 | A refund posts and lowers the balance | An advance of 500 000 paid | 200 000 with `DEP-77`; then the remaining 300 000; then 1 | `201`; `201`; `422 PAY_REFUND_ABOVE_BALANCE` with `available` 0 | `RAN` of the year, `CONTABILIZADO`, today, the payment and supplier; the entry `IN`, Dr the bank's account with no dimension, Cr 112040105 with the branch; UC-PAY-028's `refunded` and `refunds`; the reference claimed as `DEPOSITO`; the audit event CRITICAL; no drift | api |
| TC-PAY-033-02 | Refusals | An advance of 100 000 paid; one pending; another company's | An empty body; above the balance; the pending one; unknown advance and bank account; the inactive bank; yesterday and tomorrow; a reference taken (any case); a reader; a line without `bank.read`; the other company's advance; the branch inactive; the account inactive | `400` with the fields; `422 PAY_REFUND_ABOVE_BALANCE` (`available`); `409 PAY_ADVANCE_STATUS_INVALID`; `400` per field; `409 TRE_REFERENCE_DUPLICATE`; `403`; `403` naming `bank.read`; `400`; `422 PAY_ADVANCE_NOT_ALLOWED` `BRANCH_INACTIVE` and `ACCOUNT` | One refund only until the last | api |
| TC-PAY-033-03 | The ISR to recover refunded holds its invoice's void | A supplier withholding ISR; an advance of 10 000; an invoice that applies it and leaves 50 000 to recover | Refund 50 000; void the invoice; void the refund; void the invoice | `201`; `409 PAY_ADVANCE_IN_USE` naming the refund; `200`; `200` | The balance 0, then 10 000; no drift | api |
| TC-PAY-033-04 | From a statement line, matched; book items | A statement of the month with a line of 120 000 | A mismatching amount; the other bank account; the line; the line again; the book items; the void by the recorder, by another | `422 TRE_LINE_AMOUNT_MISMATCH`; `409 TRE_LINE_STATUS_INVALID` (`OTHER_ACCOUNT`); `201`; `409`; `200`; `422 JRN_VOID_BY_AUTHOR`; `200` | The line `CONCILIADA` and claimed `ACTIVA`; the item's reference and supplier, no chain for it nor for the payment; the claim `LIBERADA` after the void, the match kept | api |
| TC-PAY-033-06 | A refund dated in a closed month | An advance and its payment of last month; last month's statement with a line of 30 000; last month closed | By hand, dated last month; from the line | `201`; `409 JRN_PERIOD_CLOSED` | The entry dated today with its document date kept (BR-JRN-018); the balance 80 000 | api |
| TC-PAY-033-07 | A payment and its advance's refund are not one chain (UC-TRE-011 A5; security review of stage c) | An advance of 100 000 refunded whole by hand; a statement of the month | Match the payment's bank line and the refund's line 1 as book items alone, as a treasurer without `bank.approve`; then as one with it | `403 AUTH_FORBIDDEN` (`bank.approve`); `201` | No match, then one of two live items | api |
| TC-PAY-033-05 | The database keeps the refund | A refund of 40 000 | As the owner role: change its amount; void it with another column; void it as its recorder; void it for another person than its updater; void it as its recorder with the guard off (`advance_refund_void_ck`); delete it; truncate it; date it before the advance; its amount alone; its bank ledger account; a claim without a line; delete and insert it again naming another advance's payment, an inactive unmarked bank account, a line it is not matched with, at version 2; another payment named while the advance is checked first; its amount above the balance; void its entry alone; move its entry to another document; its entry of type `EG` (`journal_entry_document_ck`); its reference a cheque (`bank_reference_document_kind_ck`); a refund from a line with its claim released alone | Each refused with its own text | The refund still `CONTABILIZADO`; the balance unchanged | api |
| TC-PAY-033-08 | A refund by hand on screen (slice 14c-1 stage d) | An advance of 150 000 paid | The treasurer's "Registrar reintegro": the bank, 40 000, a reference | The refund posts | The dialog proposes the balance; the toast names the RAN number; refunded 400.00, balance 1,100.00; "Reintegros" finds it by its reference; its page "Contabilizado" without "Anular reintegro" for its recorder | e2e |
| TC-PAY-033-09 | From a statement line on screen (A1; slice 14c-1 stage d) | An advance of 150 000 paid; a line of 60 000 on BAC's statement of the month | The treasurer's "Registrar reintegro de anticipo" on the line; the advance; "Registrar reintegro" | The refund posts, matched with the line | The dialog says Q 600.00 of a balance of Q 1,500.00 and proposes the line's reference; the toast names the refund and its IN entry; the line is under "Conciliadas"; the balance 90 000 | e2e |

---

### UC-PAY-050: Record a supplier's credit note

**Goal:** A supplier credits the company for goods returned or an amount lowered on a posted invoice: the credit lowers what is owed on that invoice, any rest is the supplier's debit balance, the returned goods leave the stock at the cost they came in at.

**Description:** Designed and built with slice 14d-1 (2026-12-11; gap G-22; BR-PAY-049, BR-INV-001 as refined, BR-NUM-002 as widened with `NCC`; conflicts #25 to #27 of the registry, decided under the standing decision of 2026-12-11). A note (`NCC-YYYY-NNNNNN`, the year of its date) cites one posted invoice of a local supplier and carries 1 to 50 lines, each citing a line of that invoice: a `DEVOLUCION` returns thousandths of an `INVENTARIO` line (the stock leaves at the value its purchase put in, the line's base; the IVA in proportion, the rest on the line's last return), an `IMPORTE` lowers a `GASTO` line by an amount with IVA included (a free account is not built, user decision pending). Its own DTE (type `NCRE`: series, number, optionally the authorisation) is kept; a live note of the supplier has a series and number once. The note's total is applied to the invoice up to what is still payable and held by no payment (`total - advance - credit notes - posted payments - pending payments`), the rest is the supplier's debit balance on the role `SUPPLIER_DEBIT_BALANCES` (provisional 112040112). One `CO` entry, dated the note's date: debit the payables account of the invoice's first credit line (what is applied), debit the debit balances, credit each line on its invoice's own entry line (the returned goods' inventory account with the item's business line, the expense account) and the IVA. The ISR withheld at a payment is not changed by a note.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar nota de crédito" on an invoice (the screens are not built with this stage) |

**Preconditions:** Permission `supplier_invoice.post`; a posted invoice (E3) of a local supplier; for a return, the stock of the product at the invoice's branch holds the quantity and a value that fits the purchase's cost.

**Postconditions (Success):** The note `CONTABILIZADA`; its lines; the entry `POSTED`; the stock's `DEVOLUCION_COMPRA` movements; the invoice's `credit_applied` up by what was applied (its version up by one); the supplier's stored balance down by it; one `audit_event` `supplier_credit_note.record` (CRITICAL).

**Rules:** BR-PAY-049, BR-INV-001, BR-INV-002, BR-INV-009, BR-PAY-002, BR-PAY-007, BR-PAY-012, BR-JRN-018, BR-NUM-002

**Prototype:** V231's "NCC Nota de Crédito Compra" and its NCRE type (V231 L26937, review 2026-12-08).

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-credit-notes` with `Idempotency-Key`. Body: `invoiceId`, `dteSeries`, `dteNumber`, `dteAuthorization` (optional), `noteDate`, `reason` (optional, 500), `lines` `[{ kind, invoiceLineNo, quantity | amount, description? }]`. Answers `201` with the note, `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the invoice, the lines and their quantities or amounts, types the note's DTE and date |
| 2 | Web | Sends the request |
| 3 | System | Validates the body (every fault in one answer, E2); locks the cited invoice `FOR NO KEY UPDATE` (E3), then its supplier; refuses an invoice not posted (E3) and a date before the invoice's or after today (E2); refuses a live note with the same series and number (E9) |
| 4 | System | Reads the invoice's lines with what the live notes took of each: a line of the wrong kind or not the invoice's is `VALIDATION_FAILED`; more than the line holds is E5 |
| 5 | System | Takes the `NCC` number; moves the stock of the returned lines out in product order at each purchase's cost (E6, E7, E8); sets each return line's base to its value and its IVA in proportion |
| 6 | System | Applies the note: `min(total, payable - posted payments - pending payments)` to the invoice, the rest as debit balance (E10) |
| 7 | System | Posts the entry (`Postings.post`: the period, the accounts, the dimensions copied from the invoice's entry) |
| 8 | System | Inserts the note and its lines, raises the invoice's `credit_applied`, inserts the `audit_event`; answers `201` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005).

**E2: Invalid body** [api] `VALIDATION_FAILED` (`invoiceId` unknown, `noteDate` out of range, a line of the wrong kind, `quantity` on an `IMPORTE` or `amount` on a `DEVOLUCION`, 1 to 50 lines).

**E3: The invoice is not posted, or not a local supplier's** `PAY_CITED_INVOICE_INVALID` (422) with `params.reason` `STATUS` (not posted) or `SUPPLIER` (a supplier from abroad's import document, slice 16b: no note on it) (BR-PAY-049).

**E5: A line above what its invoice line holds** `PAY_RETURN_ABOVE_LINE` (422) with `params.line` and `params.available` (BR-PAY-049).

**E6: Not enough stock** `INV_INSUFFICIENT_STOCK` (422) with `params.available` and `params.requested` (BR-INV-002).

**E7: The stock cannot give the return's value** `INV_RETURN_STOCK_VALUE` (422): the stock's value is below the cost the purchase came in at (sales took the stock at a lower average), or the return empties the stock and would leave value behind (BR-INV-001 as refined, provisional to the accountant).

**E8: A movement after the return's date** `INV_MOVEMENT_BEFORE_LAST` (409) (BR-INV-009).

**E9: The note's DTE is already live for the supplier** `PAY_DUPLICATE_INVOICE` (409) with `params.invoice` the note's number (BR-PAY-002).

**E10: The ledger refuses** `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`; `PAY_SYSTEM_ACCOUNT_MISSING` (422) with `params.role` `SUPPLIER_DEBIT_BALANCES` when a debit balance is left and the role names none.

#### Alternative Flows

**A1: The invoice is paid**: nothing to apply; the whole note is the debit balance (TC-PAY-050-04).

**A2: The invoice's payable is held by a pending payment**: the application is what no payment holds; the rest is the debit balance.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-050-01 | A partial return posts the entry and lowers the stock at its cost | A posted invoice with an inventory line of 10 units at 11.20 | A note returning 4 units | `201` | The `NCC` number; the entry `CO` balanced (payables debit, inventory and IVA credit); the stock 6 units at the purchase's cost; the invoice's payable lowered; the audit event CRITICAL; no drift | api |
| TC-PAY-050-02 | Returning a whole line | As above | A note returning all 10 units | `201` | The stock 0 units and value 0; the invoice's payable 0 | api |
| TC-PAY-050-03 | Refusals of the lines | As above | A return above the line; a wrong kind for the line; a line that is not the invoice's | `422 PAY_RETURN_ABOVE_LINE`; `400 VALIDATION_FAILED` | Nothing posted, the stock unchanged | api |
| TC-PAY-050-04 | The invoice paid in full leaves a debit balance | A posted invoice paid by a posted payment | A note | `201` | `appliedToInvoice` 0, `debitAmount` the whole total; the entry debits `SUPPLIER_DEBIT_BALANCES` | api |
| TC-PAY-050-05 | An amount lowered on an expense line | A posted invoice with a `GASTO` line | An `IMPORTE` line of 5 600 | `201` | The line's account credited with the base, the IVA credited, the payables debited | api |
| TC-PAY-050-06 | Three returns of one line share its cost to the cent | An inventory line of 3 units | Three returns of one unit each | `201` each | The values returned add to the purchase's value; the last takes the rest | api |
| TC-PAY-050-07 | Date and DTE | A posted invoice and a voided one | A note on the voided; dated before the invoice or after today; the same DTE twice | `422 PAY_CITED_INVOICE_INVALID`; `400 VALIDATION_FAILED`; `409 PAY_DUPLICATE_INVOICE` | Nothing posted | api |
| TC-PAY-050-08 | A payment waiting for approval holds its part (A2) | A posted invoice of 11 200 with a pending payment of 8 000 | A note of 4 480 | `201` | `appliedToInvoice` 3 200, `debitAmount` 1 280; no drift | api |
| TC-PAY-050-09 | The stock cannot give the return's value (E7) | Two purchases of a product; the stock's value half what the purchases put in (written as the owner) | A return of the first purchase's whole line | `422 INV_RETURN_STOCK_VALUE` | Nothing moved | api |
| TC-PAY-050-10 | The supplier's statement shows the note (UC-PAY-030) | A posted invoice and a note on it | The statement; the note's void; the statement | `200` | A `CREDIT_NOTE` credit of what the note applied, then a `CREDIT_NOTE_VOID` charge; the closing balance is the payables' | api |
| TC-PAY-050-11 | The aging and the statement read the note as of their date (UC-PAY-005, UC-PAY-030) | An invoice on day 0, a note on day 5, voided on day 9 | The aging and the statements as of day 2, 6, 8 and 10 | `200` | Before the note the invoice's total; from it, the total less what the note applied, in the opening balance too; a note voided later still counts on its day | api |
| TC-PAY-050-12 | On screen: record a note on a posted invoice (slice W1) | A posted expense invoice of Q1,120.00; the accountant | "Registrar nota de crédito" on the invoice's page: the line, an amount of Q560.00, the DTE | The note's page, `CONTABILIZADA` | The total, the part applied to the invoice, no debit balance, the entry's link, no void for the recorder | e2e |
| TC-PAY-050-20 | The database keeps the note, its stock, its entry and the invoice's payable | A note on an invoice | As the owner role: change or delete the note or its lines, a void by its recorder, a return above its purchase or not named by a note, a `credit_applied` the notes do not take | Each refused by its trigger or check | The note and its invoice still agree; no drift | api |
| TC-PAY-050-21 | A voided invoice's purchase is not returned | A voided invoice | As the owner role: a `DEVOLUCION_COMPRA` naming its `COMPRA` | Refused | The stock unchanged | api |

### UC-PAY-051: List the suppliers' credit notes

**Goal:** Find a supplier's or an invoice's credit notes.

**Description:** Slice 14d-1. Offset paging, default `-noteDate` (then number and id, descending); sortable `noteDate`, `number`, `total`; filters `supplierId`, `invoiceId`, `status` (`CONTABILIZADA`, `ANULADA`), `from`, `to` (the note's date), `q` (the NCC number, the note's DTE number or the invoice's number).

| Field | Value |
|---|---|
| Primary Actor | Accountant, auditor |
| Trigger | A supplier's or an invoice's page (the screens are not built with this stage) |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-049

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-credit-notes`; answers `200` with the list shape. An unknown sort field is `SORT_FIELD_INVALID`, a bad filter `QUERY_PARAM_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-051-01 | The list and the page | Notes of two suppliers | The list, by supplier and by invoice; the page; a stranger's id; the default order | `200`; `404` | Each note with its lines, figures and entry; newest first | api |
| TC-PAY-051-03 | On screen: the list's filters (slice W1) | A note on an invoice | The menu entry; `?factura=` and `?estado=ANULADA` | The note's row, then none | The row's status | e2e |

### UC-PAY-052: See a supplier's credit note

**Goal:** The note with its lines, its figures (what was applied and the debit balance), its entry and, once voided, its reversal.

**Description:** Slice 14d-1. Permission `supplier_invoice.read`; `404` for another company's id.

**Rules:** BR-PAY-049

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-credit-notes/{id}`; answers `200` with the note and `ETag`.

**Test cases:** TC-PAY-051-01 (UC-PAY-051).

### UC-PAY-053: Void a supplier's credit note

**Goal:** A note recorded by mistake is undone: its entry reversed, its returns put back in the stock at the value they left at, the invoice's payable given back.

**Description:** Slice 14d-1 (BR-PAY-049, BR-APR-007, BR-JRN-019, BR-INV-009). Another person than its recorder voids it; the reversal is dated on the entry's date while its month is open, else today (BR-JRN-019); the stock goes back today (`ANULACION_DEVOLUCION_COMPRA` for each return, valued by its mirror).

| Field | Value |
|---|---|
| Primary Actor | Finance manager or accountant |
| Trigger | "Anular nota" on the note (the screens are not built with this stage) |

**Preconditions:** Permission `supplier_invoice.void`; not the note's recorder.

**Postconditions (Success):** The note `ANULADA` with its reason, who and when; its entry `VOIDED` with its reversal; the returns undone; the invoice's `credit_applied` down by what the note applied; one `audit_event` `supplier_credit_note.void` (CRITICAL).

**Rules:** BR-PAY-049, BR-APR-007, BR-JRN-019, BR-INV-009

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-credit-notes/{id}/void` with `{ "reason": "..." }` and `If-Match`; answers `200` with the note and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular nota", types the reason, confirms |
| 2 | Web | Sends the request |
| 3 | System | Validates the body; locks the note `FOR NO KEY UPDATE` (E2); refuses its recorder (E4); checks it `CONTABILIZADA` (E3) at the version sent (E5) |
| 4 | System | Locks the invoice, then its supplier; reverses the entry (`Postings.voidFor`, E6); puts the returns back in the stock (E7) |
| 5 | System | Sets the note `ANULADA`; lowers the invoice's `credit_applied` by what the note applied; inserts the `audit_event`; answers `200` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not found** `RESOURCE_NOT_FOUND` (404); an invalid body [api] `VALIDATION_FAILED`.

**E3: Already voided** `PAY_CREDIT_NOTE_STATUS_INVALID` (409) with `params.status`.

**E4: The recorder voids it** `JRN_VOID_BY_AUTHOR` (422) with `params.document` `SUPPLIER_CREDIT_NOTE` (BR-APR-007); the database refuses it too (`supplier_credit_note_guard`).

**E5: Stale or missing version** [api] `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**E6: The ledger or the reconciliation refuses** `JRN_PERIOD_CLOSED`, `TRE_ENTRY_RECONCILED` (409, BR-TRE-013).

**E7: The stock moved before today's date** `INV_MOVEMENT_BEFORE_LAST` (409) (BR-INV-009).

**E8 (slice 14d-2): A payment offsets its debit balance** (under the note's lock) `PAY_NOTE_HELD` (409) with `params.note` and `params.payment`: a pending or posted payment holds the note by a `COMPENSACION` line (BR-PAY-052); the payment is voided or rejected first.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-053-01 | Another person voids it, once | A note with a return, recorded by a person holding both permissions | That person voids their own; another voids it; again | `422 JRN_VOID_BY_AUTHOR`; `200`; `409 PAY_CREDIT_NOTE_STATUS_INVALID` | `ANULADA`, entry `VOIDED` with its reversal, the stock back at the value it left at, the invoice's payable back; the audit event CRITICAL | api |
| TC-PAY-053-03 | On screen: void a note (slice W1) | A posted note recorded by the accountant | The finance manager voids it with a reason | `ANULADA` with its reversal | The banner's reason, the reversal's link, no void left | e2e |
| TC-PAY-004-30 | An invoice with a live note is not voided until the note is | A posted invoice with a live note | Void the invoice; void the note; void the invoice | `409 PAY_CREDIT_NOTE_IN_USE`; `200`; `200` | Nothing changed by the refusal | api |
| TC-PAY-004-90 | The void of a cost after the close (slice 16e-a, BR-PUR-024) | A late cost with stock on hand; a second one after which the stock moved | Another person voids the first; voids the second | `200`, the entry reversed and an `ANULACION_COSTO_POSTERIOR` movement at the late cost's value, the stock value back; then `409 PAY_STOCK_MOVED` | Nothing written by the refusal | api |
| TC-PAY-004-91 | A purchase before a late cost is not voided under it (slice 16e-a) | A purchase of the file's product, then a late cost | Void the purchase; void the late cost; void the purchase | `409 PAY_STOCK_MOVED`; `200`; `200` | The late cost's movement is not an undone kind | api |
| TC-PAY-004-92 | The void of an invoice that applied an import advance gives it back, though the leftover was detached (slice 16f-a) | An applied advance, its leftover detached | Void the invoice | `200`; the advance's balance is whole again | Nothing drifts | api |

### UC-PAY-034: Void an advance's refund

**Goal:** A refund recorded by mistake is undone: its entry reversed, the advance's balance given back, its reference and its line freed.

**Description:** Designed and built with slice 14c-1 stage c (2026-12-11; BR-PAY-031, BR-APR-007, BR-JRN-019, BR-TRE-013, BR-TRE-016, BR-TRE-018). Another person than its recorder voids it; the reversal is dated on the entry's date while its month is open, else today (BR-JRN-019). A refund matched in a closed reconciliation is refused (`TRE_ENTRY_RECONCILED`). `ANULADO` is terminal.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or accountant |
| Trigger | "Anular reintegro" on the refund (stage d) |

**Preconditions:** Permission `advance_refund.void`; not the refund's recorder.

**Postconditions (Success):** The refund `ANULADO` with its reason, who and when; its entry `VOIDED` with its reversal; the line's claim released (the match stays, UC-TRE-011 A2); the deposit reference released; one `audit_event` `advance_refund.void` (CRITICAL).

**Rules:** BR-PAY-031, BR-APR-007, BR-JRN-019, BR-TRE-013, BR-TRE-016, BR-TRE-018, BR-APR-005

**Prototype:** As UC-PAY-031.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular reintegro", types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/advance-refunds/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body (`reason` 1 to 500 characters, one line); locks the refund `FOR NO KEY UPDATE` (E2); refuses its recorder (E4); checks it `CONTABILIZADO` (E3) at the version sent (E5) |
| 4 | System | Locks the advance `FOR NO KEY UPDATE`; reverses the entry (`Postings.voidFor`, E6); releases the line's claim when it was recorded from one (`StatementPostings.release`); releases the deposit reference (`BankReferences.release`) |
| 5 | System | Sets the refund `ANULADO` with the reason, who and when, the version one up; inserts the `audit_event` `advance_refund.void` (CRITICAL); answers `200` with the refund and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance_refund.void`).

**E2: Not found** `RESOURCE_NOT_FOUND` (404); an invalid body [api] `VALIDATION_FAILED`.

**E3: Already voided** `PAY_REFUND_STATUS_INVALID` (409) with `params.status` (BR-PAY-031).

**E4: The recorder voids it** `JRN_VOID_BY_AUTHOR` (422) with `params.document` `ADVANCE_REFUND` (BR-APR-007); the database refuses it too (`advance_refund_guard`).

**E5: Stale or missing version** [api] `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**E6: The ledger or the reconciliation refuses** `JRN_PERIOD_CLOSED` (the period of the reversal's date), `TRE_ENTRY_RECONCILED` (409; its entry matched in a closed reconciliation, BR-TRE-013).

#### Alternative Flows

**A1: The user cancels the dialog**: nothing is sent.

#### API Endpoint

`POST /api/v1/advance-refunds/{id}/void` (`voidAdvanceRefund`): synchronous, `If-Match` required.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PAY_REFUND_STATUS_INVALID` (409), `TRE_ENTRY_RECONCILED` (409), `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `JRN_VOID_BY_AUTHOR` (422), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-034-02 | No void of a refund matched in a closed reconciliation (E6) | A refund from a line; the statement closed | The void | `409 TRE_ENTRY_RECONCILED` | Still `CONTABILIZADO`; the balance unchanged | api |
| TC-PAY-034-01 | Another person voids it; its reference freed | A refund of 40 000 with `DEP-9`; one recorded by a person holding both permissions | That person voids their own; without `advance_refund.void`; a stale version; the void; again; a new refund with `DEP-9` | `422 JRN_VOID_BY_AUTHOR`; `403`; `412`; `200`; `409 PAY_REFUND_STATUS_INVALID`; `201` | `ANULADO`, entry `VOIDED` with its reversal, the reason and voider; the balance back; `refunded` 0; the audit event CRITICAL; no drift | api |
| TC-PAY-034-03 | Void on screen by another person (slice 14c-1 stage d) | A refund of 50 000 recorded by the treasurer | The finance manager's "Anular reintegro" with a reason on "Comprobante de reintegro" | "Anulado" | The note shows the reason; the action is gone; the advance's balance 150 000 again | e2e |

---

### Slice 14b-5: the payment settings (designed and built 2026-12-11)

The account groups an adjustment line of a supplier payment may not use (BR-PAY-043), kept per company in one row of `payment_setting` (`excluded_prefixes`, a list of account code prefixes; no row means the default 111, 112, 113, 211, 221 and 231, version 0, as `cash_setting` does). `purchasing` owns it; migration `pay_payment_adjustments`. It is read by `payment.read` and changed by `payment_setting.update` (`CONTADOR`, `ADMIN`; provisional).

### UC-PAY-038: See the payment settings

**Goal:** The accountant sees which account groups a payment's adjustment lines may not use.

**Description:** Designed and built with slice 14b-5 (BR-PAY-043). Answers the company's row, or the default with version 0 when none was ever saved.

| Field | Value |
|---|---|
| Primary Actor | Accountant, treasurer or finance manager |
| Trigger | The dialog "Ajustes de pago" on the payments list, and the payment form's adjustment lines |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** None; nothing is written.

**Rules:** BR-PAY-043

**Prototype:** V231 has no such setting; its adjustment lines refuse the bank's own accounts only (`institution115`, the payment modal).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Ajustes de pago" (a dialog on the payments list) |
| 2 | Web | Sends `GET /api/v1/payment-settings` |
| 3 | System | Reads the company's row; answers `200` with `excludedPrefixes`, `version` (0 without a row), `updatedAt`, `updatedBy` and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`payment.read`).

**E2: A query parameter** [api] `QUERY_PARAM_INVALID`.

#### Alternative Flows

**A1: No row yet**: the default prefixes, version 0, no `updatedAt`.

#### API Endpoint

`GET /api/v1/payment-settings` (`getPaymentSettings`): synchronous, no pagination.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-038-01 | The default and the saved row | A company that never saved; then one that did | `GET` | `200` with the six default prefixes and `ETag: "0"`; after UC-PAY-039, the saved ones and `ETag: "1"` | `version`, `updatedBy` | api |
| TC-PAY-038-02 | Permission and parameters | A user without `payment.read`; a query parameter | `GET` | `403`; `400 QUERY_PARAM_INVALID` | | api |

---

### UC-PAY-039: Change the payment settings

**Goal:** The accountant changes the account groups an adjustment line may not use.

**Description:** Designed and built with slice 14b-5 (BR-PAY-043). Replaces the whole list; a list equal to the current one changes nothing and writes no audit event. Nothing already prepared changes: a pending payment is checked against the settings at its approval.

| Field | Value |
|---|---|
| Primary Actor | Accountant or administrator |
| Trigger | "Guardar" on "Ajustes de pago" |

**Preconditions:** Permission `payment_setting.update`.

**Postconditions (Success):** The row written or its version one up; one `audit_event` `payment_setting.update` (WARNING) with the lists before and after.

**Rules:** BR-PAY-043

**Prototype:** None.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Edits the prefixes and saves |
| 2 | Web | Sends `PUT /api/v1/payment-settings` with `{ "excludedPrefixes": ["111", …] }` and `If-Match` (`"0"` when never saved) |
| 3 | System | Validates the body (E3: at most 20 prefixes of 1 to 9 digits, each once) and the version (E2) |
| 4 | System | Locks the row `FOR UPDATE` (a first save inserts it); writes with a conditional update; inserts the audit event |
| 5 | System | Answers `200` with the settings and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`payment_setting.update`).

**E2: Stale or missing version** [api] `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**E3: Invalid body** [api] `VALIDATION_FAILED`: no list, more than 20 prefixes, a prefix that is not 1 to 9 digits, a repeated prefix, an unknown field.

#### Alternative Flows

**A1: The same list**: answers `200` with the current settings and writes nothing.

#### API Endpoint

`PUT /api/v1/payment-settings` (`setPaymentSettings`): synchronous, `If-Match` required.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-039-01 | Save, change, the same list | A company that never saved | A stale version; the list with `"0"`; the same list; another with `"1"` | `412`; `200`, `ETag: "1"`; `200` unchanged; `200`, `ETag: "2"` | one audit event per change, none for the same list | api |
| TC-PAY-039-02 | Invalid bodies and permission | | No list; 21 prefixes; `"12a"`; a repeat; a user without the code | `400` with each field error; `403` | | api |
| TC-PAY-039-03 | The settings dialog | The accountant | Adds the prefix `612` and saves; then types `11a` | The saved list and its version; the second text is refused in the dialog | Nothing saved by the second; an adjustment on a `612` account is refused through the API (TC-PAY-038-01) | e2e |

---

### UC-PAY-030: See a supplier's statement of account

**Revised by slice 14d-2 (BR-PAY-051):** two more movement kinds, `REGULARISATION` (an `ABONO` note, a charge on its date, document type `SUPPLIER_REGULARISATION`) and `REGULARISATION_VOID` (a credit on the date of the void), and the note among the open documents until payments pay it; a payment's credit already includes its `REGULARIZACION` lines. A `CARGO` note shows in none of the figures.

**Revised by slice 14d-1 (BR-PAY-049):** two more movement kinds, `CREDIT_NOTE` (the part of a supplier's credit note that lowered an invoice's payable, a credit on the note's date, shown under the cited invoice with the note's number; a note applying nothing does not appear) and `CREDIT_NOTE_VOID` (a charge on the date of the void), so the movements' running balance ends at the payables' closing balance (TC-PAY-050-10). A debit note (`NDEB`) is an invoice and appears as one.

**Goal:** A reader sees what the company owed a supplier at the start of a range, every invoice and payment of the range with the running balance, what it owes at its end and which invoices are still open.

**Description:** Designed and built with slice 15a (2026-12-07, BR-PAY-040; the user's answer c-98 b and the approved list: read with `supplier_invoice.read` and `payment.read`; the id reserved in plan §5e). The customer's statement's twin (UC-SAL-025): the opening and the closing are UC-PAY-005's cuts of the supplier (its aging's total at `from - 1` and at `to`, BR-PAY-007); the movements between them are its invoices and posted payments and their voids, each on BR-PAY-007's date; the open documents are the aging's own rows at `to`. Served by `purchasing` (`purchasing.pay`, beside the aging), the supplier's code, name and NIT read through `partners.api.Suppliers`. Printed by the browser; a CSV on request.

| Field | Value |
|---|---|
| Primary Actor | Reader (holder of `supplier_invoice.read` and `payment.read`) |
| Trigger | "Estado de cuenta" on the supplier's page (UC-SUP-002) or on an aging row (UC-PAY-005); `/compras/estado-de-cuenta?proveedor={id}` |

**Preconditions:** Permissions `supplier_invoice.read` and `payment.read`.

**Postconditions (Success):** Nothing changes (the CSV writes `report.export`, A2).

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-040):** an invoice that applies an advance is charged its total, and a movement `ADVANCE_APPLICATION` ("Aplicación de anticipo", `reference` the advance's number) credits the part the advance pays right after it, on the same date and time; its void credits the total (`INVOICE_VOID`) and gives the application back by a charge (`ADVANCE_APPLICATION_VOID`, "Anulación de aplicación de anticipo") right after it. An invoice an advance pays whole so shows with its application and moves the balance by nothing; the openings and closings, read from BR-PAY-007's payable part, agree with the movements, and the closing at today still equals C-004. The web lists the two kinds with their labels; the CSV names them so. Tested by TC-PAY-030-06.

**Rules:** BR-PAY-040, BR-PAY-007, BR-APR-005, BR-PAY-045, BR-PAY-032

**Prototype:** `supplierAccountRows` V136 L6158, the tab "Estado de cuenta" L6185/L6188, its CSV L6271 (parity table "Estado de cuenta del proveedor").

**Counts:** none. Not paged: the range is at most 366 days of one supplier's documents.

**Revision 14c-1** (2026-12-11; BR-PAY-045): a payment's credit is its `total`, what it applies to the supplier's invoices; an advance it pays is no payable, so a payment of advances alone (total 0) is no movement of the statement. Applying an advance to an invoice comes with the stage's later part.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/suppliers/{id}/account-statement?from=&to=` |
| 2 | System | Checks `payment.read` besides `supplier_invoice.read` (E1), before looking the supplier up; validates the range (E3); in one read-only transaction at repeatable read: |
| 3 | System | Finds the supplier of the tenant (E2) |
| 4 | System | Reads the opening, the payables aging's total of the supplier at `from - 1`, and the closing, its total at `to` (BR-PAY-007) |
| 5 | System | Reads the movements dated `from`..`to` (BR-PAY-040): an invoice once posted (`INVOICE`, a charge of its total on its invoice date, even when recorded or authorised later, its DTE as the reference; since slice 12c one that waits or was discarded, never posted, never appears) and its void (`INVOICE_VOID`, a credit on the Guatemala date of the void); a posted payment (`PAYMENT`, a credit of its total on its payment date) and its void (`PAYMENT_VOID`, a charge); since slice 14c-1 stage b an invoice's advance application (`ADVANCE_APPLICATION`, a credit of the part the advance pays, right after the invoice's charge, the advance's number as the reference) and its return by the invoice's void (`ADVANCE_APPLICATION_VOID`, a charge, right after the void's credit). A payment pending approval or rejected never appears; one approved later shows on its payment date. Ordered by date, then the time of the event, then the document's id, the invoice's own movement before its application, and the kind; each with the running balance from the opening |
| 6 | System | Reads the open documents: the supplier's invoices with a balance at `to`, by due date, then number and id, each with its DTE, total, balance and the days past due at `to` |
| 7 | System | Answers `200` with the supplier, `from`, `to`, `openingBalance`, `movements`, `totals`, `closingBalance` and `openDocuments` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier_invoice.read`: `403` with `params.permission` = `supplier_invoice.read`. With it but without `payment.read`: `403` with `payment.read`, whether the id names a supplier or not |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a supplier of the tenant (another company's included) or not an id: `404` |

**E3: A bad range** (at Step 2) [api] `QUERY_PARAM_INVALID` (BR-PAY-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-025 E3: a malformed or repeated date, `to` after today, `from` before 2026-01-01, `from` after `to`, more than 366 days, or another parameter: `400` with `params.param` |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `to` defaults to today in Guatemala, `from` to the 1st of January of `to`'s year |

**A2: As a CSV** (at Step 7) (`UseCase-FIN.md`, `report.export`)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`: `estado-de-cuenta-proveedor-{from}-{to}.csv`, laid out as UC-SAL-025 A2 with the invoices' DTE among the open documents; writes `report.export` (INFO, `report` = `SUPPLIER_ACCOUNT_STATEMENT`, the supplier, `from` and `to`) |

**A3: Print** (at Step 7)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Imprimir" prints the page with the browser's print layout |

**A4: The page** (Web; slice 15a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `/compras/estado-de-cuenta?proveedor=&desde=&hasta=` (`purchasing`, `payables/statement-page.ts`), behind `supplier_invoice.read` and `payment.read`; reached from "Estado de cuenta" on a payables aging row (up to the aging's date) and on the supplier's page, each shown only with both permissions; the supplier chosen in a combobox with `supplier.read`, else read from the URL; laid out as UC-SAL-025 A4, the documents linking to the supplier invoice or payment, the open invoices with their DTE |

#### API Endpoint

`GET /api/v1/suppliers/{id}/account-statement`: synchronous. `@RequiresPermission("supplier_invoice.read")` and `payment.read` checked by the controller. Query `from`, `to` (dates, optional). `Accept: application/json` (default) or `text/csv` (A2, left out of the OpenAPI document). Read at repeatable read; not paged. Meant to read `supplier_invoice_supplier_idx` and `supplier_payment_supplier_idx`. Not measured: no plan of this read was taken at volume with slice 15a (`AccountStatementPlanTest` measures the customer's statement only); to be measured.

**Sample Response** `200`

```json
{ "supplier": { "id": "…", "code": "PRV-000003", "legalName": "Uniformes del Sur, S.A.", "nit": "7654321", "status": "ACTIVO" }, "from": "2026-01-01", "to": "2026-12-07", "openingBalance": 0, "movements": [ { "date": "2026-11-02", "kind": "INVOICE", "documentType": "SUPPLIER_INVOICE", "documentId": "…", "number": "CMP-2026-000041", "reference": "A1-88120", "dueDate": "2026-12-02", "charge": 100000, "credit": 0, "balance": 100000 } ], "totals": { "charges": 100000, "credits": 0 }, "closingBalance": 100000, "openDocuments": [ { "id": "…", "number": "CMP-2026-000041", "dte": "A1-88120", "date": "2026-11-02", "dueDate": "2026-12-02", "total": 100000, "balance": 100000, "daysPastDue": 5 } ] }
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-030-01 | The invariants (BR-PAY-040) | Over a month: two invoices, a posted payment, a payment approved days after its date, a rejected one, a third invoice voided, the first payment voided, a fourth invoice; then a pending payment | The statement since before the first invoice; three ranges | `200` each | Opening + charges - credits = closing; the running balance; the open documents add up to it; the closing at today equals C-004 and the aging, the drift empty; each range's opening and closing are the aging's; the kinds in date order; the late approval on its payment date; the rejected and the pending payment absent | api |
| TC-PAY-030-02 | Permissions, tenancy, the range and the CSV (E1, E2, E3, A2) | Company A with an invoice; company B | `supplier_invoice.read` alone; `payment.read` alone; an unknown id; A's supplier as B; `to` tomorrow; `from` after `to`; the CSV | `403` `payment.read`; `403` `supplier_invoice.read`; `404`; `404`; `400` `to`; `400`; the file | The invoice's line; one `report.export` with the supplier | api |
| TC-PAY-030-03 | On screen (A2, A4) | An expense invoice from the seeded supplier, a partial payment of it approved and posted | "Estado de cuenta" on the supplier's payables aging row; "Descargar CSV" | The statement of the supplier | The four tiles and the closing row equal the API's answer; the invoice a charge of its total, the payment a credit; the invoice open for the rest with its DTE; the file `estado-de-cuenta-proveedor-{from}-{to}.csv` | e2e |
| TC-PAY-030-04 | A waiting invoice and a late record (slice 12c; BR-PAY-007 as revised by the user 2026-12-07) | An order; two invoices above its price, waiting; one authorised the next day, one discarded; an expense invoice; an invoice recorded three days after its date and paid with a payment dated before its recording | The statement over the days, and cuts of a day and of four | The authorised one and the late one charged on their invoice dates, the payment on its date, the discarded one never; every cut's opening and closing the aging's, the movements adding up to them | api |
| TC-PAY-030-05 | A payment of advances alone is no movement (slice 14c-1) | An invoice of 300 000; a posted payment of an advance alone; a posted payment of 100 000 of the invoice and an advance of 1 000 | The statement of today | `200` | The second payment a credit of 100 000; the first absent | api |
| TC-PAY-030-06 | An advance's applications on the statement (revision 14c-1 stage b, BR-PAY-032) | A paid advance of 500 000; an invoice of 300 000 it pays whole and one of 400 000 it pays 200 000 of; the first voided | The statement of today | `200` | The first's charge 300 000, its application 300 000, its void's credit 300 000 and its application's return 300 000; the second's charge 400 000 then its application 200 000; the closing 200 000 = C-004; the open documents the second alone | api |

### UC-PAY-054: Request a supplier's regularisation note

**Goal:** A balance owed to or by a supplier that no invoice carries is put right by a note that another person approves.

**Description:** Slice 14d-2 (BR-PAY-051, BR-NUM-002 as widened, conflict #31). The note is `CARGO` (the supplier owes the company) or `ABONO` (the company owes the supplier), for a local supplier, with a branch, an account (as an adjustment line's, BR-PAY-043), the dimensions the account requires, an amount and a reason; it takes its number `REG-YYYY-NNNNNN` and one approval round (`SUPPLIER_REGULARISATION`, one step) and posts nothing until approved.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Nueva regularización" (the screens are built in the web stage) |

**Preconditions:** Permission `supplier_regularisation.request`; the supplier is local.

**Postconditions (Success):** A note `PENDIENTE_APROBACION` at version 1 with its round; one `audit_event` `supplier_regularisation.request`.

**Rules:** BR-PAY-051, BR-PAY-043, BR-NUM-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-regularisations` with `Idempotency-Key`; answers `201` with the note and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills supplier, kind, date, branch, account, amount and reason |
| 2 | System | Validates the body (E2); locks the supplier; refuses one from abroad (E3); checks the date (E4) and the account (E5) |
| 3 | System | Takes the number, submits the round, inserts the note, writes the audit event, answers `201` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`.

**E2: Invalid body** `VALIDATION_FAILED` (kind, supplier, branch, account, amount, reason, date).

**E3: A supplier from abroad** `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` (422).

**E4: A date out of range** `VALIDATION_FAILED` `noteDate` `OUT_OF_RANGE` (before 2026-01-01 or after today).

**E5: An account that cannot take it** `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (422) with `params.reason` (NOT_POSTING, INACTIVE, SYSTEM_ROLE, HELD, GROUP); a dimension the account requires `VALIDATION_FAILED` `REQUIRED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-054-01 | Requested, approved by another, posted | Company with the roles | Request, approve by the requester (refused), by an approver | `201`, `422 APR_SEGREGATION_OF_DUTIES`, `200` | status, entry lines, C-004, drift | api |
| TC-PAY-054-02 | A CARGO posts a debit balance | As above | Request and approve a CARGO | Entry Dr 112040110 Cr account; C-004 unchanged | lines, balance | api |
| TC-PAY-054-03 | Validation and the account | As above | Bad bodies | `400` / `422` | field errors, codes | api |
| TC-PAY-054-04 | On screen: request a note (slice W1) | The accountant; the seeded supplier, branch and an expense account | "Nueva regularización" on "Regularizaciones": a CARGO of Q250.00 with its reason | The note's page, pending approval | The number `REG-`, the status, the amount, no entry; the list's row | e2e |

### UC-PAY-055: Approve a supplier's regularisation note, which posts it

**Goal:** The second person approves and the note posts.

**Description:** Slice 14d-2 (BR-PAY-051). Approval closes the round, posts the entry (type `AJ`, origin PURCHASING) and sets the note `CONTABILIZADA`: `CARGO` debits the role `SUPPLIER_DEBIT_BALANCES`'s account and credits the note's account; `ABONO` debits the note's account and credits the supplier's payables account, else the role `SUPPLIERS`'s, and adds to the supplier's payables (C-004).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" on the note |

**Preconditions:** Permission `supplier_regularisation.approve`; not the requester.

**Postconditions (Success):** The note `CONTABILIZADA` with its entry and supplier-side account; the round approved; one `audit_event` `supplier_regularisation.approve` (CRITICAL).

**Rules:** BR-PAY-051, BR-APR-002, BR-JRN-014, BR-JRN-018

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-regularisations/{id}/approve` with `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Approves |
| 2 | System | Locks the note, checks the status and version (E3, E4), approves the round (E2), locks the supplier and the accounts, posts, sets the status, audits |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`.

**E2: The requester approves** `APR_SEGREGATION_OF_DUTIES` (422).

**E3: Not pending** `PAY_REGULARISATION_STATUS_INVALID` (409) with `params.status`.

**E4: Stale or missing version** `VERSION_CONFLICT`, `VERSION_REQUIRED`.

**E5: The ledger refuses** `JRN_PERIOD_CLOSED` and the account codes of UC-PAY-054 E5 (the account is checked again).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-055-01 | Approve twice, with a stale version | A posted note | Approve again; approve a pending note at a stale version | `409 PAY_REGULARISATION_STATUS_INVALID`, `412 VERSION_CONFLICT` | status | api |
| TC-PAY-055-02 | On screen: approve a note (slice W1) | A pending CARGO requested by the accountant | The finance manager approves on the note's page | `CONTABILIZADA` with its entry | The entry's link, open Q300.00, held Q0.00 | e2e |

### UC-PAY-056: Reject a supplier's regularisation note

**Goal:** A note that does not proceed is closed with a reason.

**Description:** Slice 14d-2 (BR-PAY-051). The approver rejects; the note is `RECHAZADA`, final, with no entry.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" |

**Preconditions:** Permission `supplier_regularisation.approve`; not the requester.

**Postconditions (Success):** The note `RECHAZADA`; one `audit_event` `supplier_regularisation.reject`.

**Rules:** BR-PAY-051, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-regularisations/{id}/reject` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Rejects with a reason |
| 2 | System | Locks the note, checks status and version, rejects the round, sets the status, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `APR_SEGREGATION_OF_DUTIES`. **E3** `PAY_REGULARISATION_STATUS_INVALID`. **E4** `VALIDATION_FAILED` (reason). **E5** `VERSION_CONFLICT`, `VERSION_REQUIRED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-056-01 | A rejected note posts nothing | A pending note | Reject, then approve | `200`, then `409` | status, no entry, balance | api |
| TC-PAY-056-02 | The requester cannot reject its own note; another supplier's note is outside the aging | Two suppliers | Reject by the requester; the aging and the statement of the first | `422`, one note only | totals, open documents | api |
| TC-PAY-056-03 | On screen: reject a note with a reason (slice W1) | A pending ABONO | The finance manager rejects with a reason | `RECHAZADA` | The reason in the banner, no actions left | e2e |

### UC-PAY-057: List the supplier's regularisation notes

**Goal:** Find the notes, those a payment may still name included.

**Description:** Slice 14d-2 (BR-PAY-051). Filters `supplierId`, `kind`, `status` (repeatable), `from`, `to` (the note's date), `offsettable` (posted and with an open amount) and `q` (number or reason). Sort `noteDate`, `number`, `amount`; default `-noteDate`, then id.

| Field | Value |
|---|---|
| Primary Actor | Accountant or treasurer |
| Trigger | "Regularizaciones" |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-051, BR-PAY-052

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-regularisations`; the list shape of `API_CONVENTIONS.md`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | System | Answers the page with each note's `held` and `open` |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (a kind or status outside the values), `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-057-01 | Filters | Three notes | Kind, status, offsettable, bad kind, bad sort | `200` / `400` | ids | api |
| TC-PAY-057-02 | The default order and a tie | Three notes of one date | The list, sorted by number | Newest number first, then by number | ids | api |
| TC-PAY-057-03 | On screen: the list's filters (slice W1) | A pending CARGO and a pending ABONO | `?tipo=CARGO`, `?estado=PENDIENTE_APROBACION&tipo=ABONO`, `?estado=CONTABILIZADA&tipo=ABONO` | Only the notes that match | The rows | e2e |

### UC-PAY-058: See a supplier's regularisation note

**Goal:** Read one note with its round, entry and what holds it.

**Description:** Slice 14d-2 (BR-PAY-051). The note's figures, `held` by pending and posted payments and `open` (its amount less what they hold, 0 until posted), its supplier-side account, entry and reversal.

| Field | Value |
|---|---|
| Primary Actor | Accountant or treasurer |
| Trigger | The note's page |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-051

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-regularisations/{id}`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Reads the note and its holds; answers |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another company's id too).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-058-01 | The page of a note, its open amount and another company's id | A posted note | Get it; get an unknown id | `200` with `open`, `404` | open, held | api |

### UC-PAY-059: Void a supplier's regularisation note

**Goal:** A posted note recorded by mistake is undone by another person.

**Description:** Slice 14d-2 (BR-PAY-051, BR-APR-007, BR-JRN-019). The entry is reversed (dated as every void, BR-JRN-019), an `ABONO` leaves the supplier's payables, the note is `ANULADA` with its reason. Refused while a pending or posted payment holds it (BR-PAY-052); the payment's void or rejection frees it.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular" |

**Preconditions:** Permission `supplier_regularisation.void`; not the requester.

**Postconditions (Success):** The note `ANULADA`; its entry `VOIDED`; one `audit_event` `supplier_regularisation.void` (CRITICAL).

**Rules:** BR-PAY-051, BR-PAY-052, BR-APR-007, BR-JRN-019

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-regularisations/{id}/void` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Voids with a reason |
| 2 | System | Locks the note, refuses its requester (E2), checks the status (E3) and the holds (E4), locks the supplier, reverses the entry (E5), sets the status, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `JRN_VOID_BY_AUTHOR` (422, `params.document` `SUPPLIER_REGULARISATION`). **E3** `PAY_REGULARISATION_STATUS_INVALID`. **E4** `PAY_NOTE_HELD` (409, `params.note`, `params.payment`). **E5** `JRN_PERIOD_CLOSED`, `TRE_ENTRY_RECONCILED`. **E6** `VERSION_CONFLICT`, `VERSION_REQUIRED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-059-01 | A void by another person | A posted note | Void by the requester, by an approver, again | `422`, `200`, `409` | status, entry, balance | api |
| TC-PAY-059-02 | On screen: void a posted note (slice W1) | A posted CARGO requested by the accountant | The finance manager voids it with a reason; the accountant opens another posted note | `ANULADA` with its reversal; no void offered to the requester | The banner's reason, the reversal's link; no button for the accountant | e2e |
| TC-PAY-008-50 | A payment holds the note | A posted ABONO | Void while a payment is pending, posted, then voided | `409 PAY_NOTE_HELD`, then `200` | open, balance | api |
| TC-PAY-008-51 | A payment offsets a CARGO note | A posted CARGO | A payment with an offset | The bank amount is lowered; Cr 112040110 | lines, balance | api |
| TC-PAY-008-52 | What an offset needs | Notes and an invoice | Offsets with no invoice, above the open, of the wrong kind, bringing the bank to nothing | `422`, `400` | codes, field errors | api |
| TC-PAY-008-53 | A payment offsets a credit note's debit balance | A credit note on a paid invoice | A payment with a `creditNoteId` offset | The note is held, then free | lines, drift | api |
| TC-PAY-008-54 | On screen: the payment form offers a posted note (slice W1) | A posted CARGO of the seeded supplier | "Nuevo pago a proveedor", the supplier picked, the note ticked | The panel "Regularizaciones y notas de crédito" with the note, its amount at the open Q70.00 | The panel and the amount | e2e |
| TC-PAY-030-10 | The statement shows an ABONO note and its void | A posted note | The statement of the day | `REGULARISATION`, `REGULARISATION_VOID`, closing on C-004 | movements | api |
| TC-PAY-054-20 | The database's guards | | Owner SQL breaks | refused with the guard's text | messages | api |

## Implementation Status

Designed 2026-11-23 (roadmap increment 6c-1, approved by the user: "Approved, yes write c-16, continue"); the business line and the project of the header added by the user the same day. Backend built 2026-11-23: in `purchasing` the package `pay` (`SupplierInvoiceController`, `SupplierInvoiceService`, `PayablesService`, `SupplierBalances` with `SupplierInvoiceHolds`, `PayCodes`) and the migration `V20261123140200__pay_supplier_invoice` (the three tables, the guard rewrite of `purchase_order` with L1 and L2, the deferred checks, the definer trigger of `supplier_balance` and `supplier_balance_drift()`); in `ledger` the migration `V20261123140000__jrn_purchase_types`, `ledger.api.SystemAccounts` and `Postings.lines`; in `inventory` the migration `V20261123140100__inv_purchase_kinds` and `inventory.api.StockEntries`; in `partners` `Suppliers.lock` and the interface `SupplierHolds`; in `tax` the first code, `tax.api.TaxRates`; in `numbering` the series `CO`; the grants of `PERMISSIONS.md` in `db/seeds/020_demo_profiles.sql`; the `api` tests `SupplierInvoiceRecordApiTest`, `SupplierInvoiceVoidApiTest`, `SupplierInvoiceReadApiTest`, `SupplierInvoiceDatabaseApiTest` (purchasing) and `PurchaseBookApiTest` (reporting, TC-PAY-003-90).

Built differently from the text above, on purpose:

- The `ANULACION_COMPRA`'s value is computed by the stock trigger from the `COMPRA` it mirrors, not sent by `StockEntries` (the notes' Resolution 6 said "takes the given value_out"): the application keeps no `INSERT` grant on `value_out`, as for every outflow, and the value cannot differ from the purchase's.
- A void whose stock exit would be dated before the last movement of the product (a clock moved back) answers `INV_MOVEMENT_BEFORE_LAST` from `StockEntries`, as the record does (E13), never a `500`: UC-PAY-004 listed no code for it, so E11 was added with the build.
- An order billed again keeps its status but its `version` goes up by one on every invoice that bills it and every void that gives it quantities back (the order changed: its invoiced quantities).
- The line account is asked of `ledger.api.AccountHolds` with the role `CASH` (a role outside the three subledger roles), so the holders answer for the account itself (a bank account's ledger account, active or not); the accounts beside the subledger accounts are refused by `Accounts`' `subledgerGroup`, and every account a system role names (cash included) by its `systemRoles`.

Web built 2026-11-23: in the area `purchasing` (`web/projects/areas/purchasing`), the list `/compras/facturas` (UC-PAY-001), the record page `/compras/facturas/nueva` (UC-PAY-003, also opened from an order's "Registrar factura" with `?proveedor=&oc=`), the invoice's page `/compras/facturas/:id` with "Anular factura" (UC-PAY-002, UC-PAY-004) and `/compras/cuentas-por-pagar` (UC-PAY-005), each behind its permission and with its menu entry under "Compras"; the pure rules (list and payables queries, the IVA split, the body, the line account picker, the entry's preview) in `invoice-rules.ts` with their unit spec; the order's page changes of UC-PUR-002; the kardex labels (UC-INV-003); the journal entry's link to its invoice (UC-JRN-003); the `SUP_HAS_BALANCE` text with the balance (UC-SUP-008 E5); the audit log's labels for `supplier_invoice.record` and `.void`; in `ui`, `ConfirmDialogService` translates a refusal with its `params` (the line and product of `PAY_STOCK_MOVED`), `bba-kpi-tile` no longer overflows its cell and a `.form-error` icon keeps its size beside a long message. The e2e specs are `web/e2e/pay.supplier-invoices.spec.ts` (TC-PAY-001-01, 002-01, 003-01, 003-02, 004-01, 005-01). What the web does differently or leaves out:

- **The IVA rate of the page is a copy.** `tax.api.TaxRates` has no endpoint, so the record page keeps the same dated list (`VAT_RATES` in `invoice-rules.ts`, 1 200 from 2026-01-01) to show each line's base and IVA and the preview; the server computes and stores the figures, and a rate change needs both lists changed until an endpoint exists (a-04, c-14).
- **The line account picker** leaves out grouping and inactive accounts, every account a system role names, and the accounts beside the receivables, payables and inventory roles' (same parent); it leaves out the bank accounts' ledger accounts only for who holds `bank.read`. `CONTADOR` does not, so for the accountant a bank's ledger account is refused by the API (`REFERENCE_NOT_ALLOWED` under the line's account).
- **The default account** of an asset or expense line is the supplier's debit account only when the picker offers it; the seeded suppliers name none, so the accountant picks one, also on an order's lines (`OpenOrderLineView` carries no account).
- **Billing an order** fills one line per order line with a pending quantity, at its pending quantity and the order's price; the kind and the product of those lines are fixed and "Agregar línea" is off (each line must name an order line); picking an order takes its branch. Changing the supplier drops the order and its lines. The pending quantity is said under each line; a quantity above it is refused by the API (E8), which the page marks on the line with the pending quantity formatted.
- **"Contabilizar" asks first** (the invoice posts at once), then sends; a refusal keeps the page's values. `PAY_DUPLICATE_INVOICE` links to the list searched by the registered invoice's number (the API names its number, not its id); `PAY_SYSTEM_ACCOUNT_MISSING` names the role in words and links to "Cuentas del sistema" for who holds `account.update`; `PAY_CREDIT_LIMIT_EXCEEDED` shows the limit, the balance and the total; `PAY_ORDER_NOT_OPEN` reloads the supplier's open orders and drops the order when it is gone.
- **The IVA credit switch** is off and disabled until a supplier is chosen, and stays disabled for a supplier that is not `GENERAL_12` (E6).
- **The list** shows the DTE under the supplier, and the order and the due date only from the xl width (1600 px); the order filter (`?oc=`) has no picker, only a note and "Limpiar filtros". "Con saldo" is a select (Todas, Con saldo, Sin saldo).
- **"Cuentas por pagar"** shows the tiles three a row beside the menu (six from xl, one on a phone); a supplier's name opens its open invoices for who holds `supplier_invoice.read` (every `payment.read` profile does).

The e2e specs void several invoices newest first (a later purchase still recorded blocks an earlier one's void, BR-INV-012) and keep their inventory lines on a product and branch no inventory spec reads (AB-004 at 0101); voided invoices, their kardex rows and cancelled orders still remain in the demo data, as every spec's documents do.

Fix round of 2026-11-23 (security review of 6c-1 and the user's decisions of that day), backend and web:

- **M1, the supplier's own accounts** (BR-SUP-010, new): `partners.api.SupplierAccounts`, implemented in `partners.sup` over `ledger.api` (`Accounts` now answers each account's parent, `SystemAccounts`, `AccountHolds` asked with `CASH`), is asked at the supplier's save (UC-SUP-003 E4) and at the posting (E16, `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED`) for the accounts the posting uses. A supplier naming its own account while its role names none was posted before; it is now E16.
- **M2, sensitive tax fields** (BR-SUP-001 revised by the user): the regimes, the withholding mode, "ISR pagado directamente" and the two accounts restart a supplier's approval (UseCase-SUP, "Implementation Status").
- **The void rule** (BR-INV-012 revised by the user): a later purchase whose stock is all undone no longer blocks the void of an earlier one, in the trigger (`V20261123150000__inv_purchase_void_undone`) and in `StockEntries.purchaseVoid` with the same definition (TC-PAY-004-11, TC-PAY-003-23). As built before it, only the newest purchase of a product at a branch could be voided, even when the later one was voided too. `PAY_STOCK_MOVED`'s text says a later purchase still recorded, a transfer or another movement blocks.
- **L1** (BR-PUR-005): the commit-time check of an invoice refuses one that names another supplier's order (`V20261123150100__pay_invoice_order_supplier`, TC-PAY-003-23).
- L2 (the void's "nothing paid" placeholder) was resolved by increment 6c-2: UC-PAY-004 E4 and E12 (built 2026-11-23).

Parity round of 2026-11-23 (`parity-6c1`, the user's "all of it now"), web: a new direct line's quantity starts at 1 (P2, `newLine20` L6036); the record page's lines table fits the content column at 1280 px (its minimum width 60rem, the columns rebalanced, long headers wrapping) and scrolls inside its frame below it, and the IVA credit switch keeps its state word near its label (a 14rem cell); "Cuentas por pagar" prints (A3, TC-PAY-005-07) with a local print header (`purchasing/src/shared/print-header.ts`, the third copy of the reports' and the inventory's: the next screen that prints promotes it to `@bba/ui`), loading every row of the cut first; the supplier's page lists the supplier's invoices through UC-PAY-001 (UC-SUP-002, revised). P3, P4, P5, P7, P8 and P9 are recorded as deliberate in "Prototype parity".

| UC | Status |
|---|---|
| UC-PAY-001 | Implemented (backend and web); the 6c-2 changes (`balance` less posted payments, `pendingPayments`, `open`, the tag "Pagada") built 2026-11-23, backend and web |
| UC-PAY-002 | Implemented (backend and web); the 6c-2 changes (`payments`, `pendingPayments`, the section "Pagos", "En pagos pendientes", "Pagada") built 2026-11-23, backend and web; revision 12c (BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2 |
| UC-PAY-003 | Implemented (backend and web); since slice 16b (2026-12-11, backend: foreign USD import documents, TC-PAY-003-80..83; the foreign document's form is not built, the web shows the lines' rubro and dollar amount); since slice T-SUP stage 2 (2026-12-08) E21 refuses a supplier from abroad (TC-PAY-003-46); quantity 1 by default and the lines table's widths revised 2026-11-23; since 10b (2026-11-28): the backend's parser and record are shared with `purchasing.api.SupplierInvoices` (`SupplierInvoiceParser`, `SupplierInvoiceService.record`; every TC-PAY-003 unchanged), the web form is `bba-invoice-form` of `@bba/widgets`, moved, not copied (purchasing's page is its header around it, its e2e specs unchanged), the order-billed lines' product box now shows disabled, and the duplicate's link of `PAY_DUPLICATE_INVOICE` shows only for `supplier_invoice.read`; E17 (a DTE authorisation once among the live invoices, BR-PAY-002 as widened by the user) backend 2026-11-28, fix round of 10b (TC-PAY-003-32, TC-PAY-003-33; every earlier TC-PAY-003 unchanged), web 2026-11-28 (the shared form `bba-invoice-form` names the invoice and links to it for `supplier_invoice.read` when `params.invoice` is given; no e2e test, the race and a second hand record are api tests); slice 12a stage 3 (2026-12-02): the accounts of catalogue nodes and products controlled (BR-INV-015) through `ledger.api.ControlledAccounts`, answered by `inventory` (E3, TC-PAY-003-35); revision 12b built 2026-12-03 (an inventory line on its product's fixed account and business line, `inventory.api.ItemAccounts.fixInventory`, the check `supplier_invoice_line_inventory_tg`; TC-PAY-003-36, TC-PAY-003-37); revision 12a-2 (a product not for purchase or for sale, BR-INV-017) backend implemented 2026-12-03, stage 2, the pickers filtered; revision 12c (presentation and factor, BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2; the advance panel of `bba-invoice-form` ("Aplicar anticipo" or "Independiente del anticipo", E24, E25), on purchasing's form, "Registrar factura y pagar" (no payment when the advance pays the whole invoice) and integrations' DTE record, web 2026-12-11 (slice 14c-1 stage d; e2e TC-PAY-003-65, TC-PAY-003-66; the invoice's page shows the advance applied or "Independiente") |
| UC-PAY-004 | Implemented (backend and web); E4 and E12 built 2026-11-23 (increment 6c-2; the web offers "Anular factura" only while nothing is paid or pending); BR-INV-012 widened by the user 2026-11-25 (a voided sale after the purchase no longer blocks its void, `V20261125100100__inv_void_undone_any_document`; TC-PAY-004-12, in `integrations`); E13, whoever recorded it cannot void it (BR-APR-007, `JRN_VOID_BY_AUTHOR`, application and database), built 2026-11-25, committed 41155f2; revision 12b: the void mirrors the item's accounts (TC-PAY-004-16, 2026-12-03) |
| UC-PAY-005 | Implemented (backend and web); slice 11b (designed 2026-12-01, web built 2026-12-01, stage 2): the chart "Antigüedad" of the buckets from `totals` (step 5), a `bba-card` under the tiles and outside their `.no-print` row, so it prints with the report; drawn only when the answer has rows; the title "Antigüedad de {proveedor}" with a supplier filter; the series built by `agingSeries` (`invoice-rules.ts`); e2e TC-PAY-005-08 in `web/e2e/pay.supplier-invoices.spec.ts` (the second seeded supplier's invoice dated 75 days back, 45 days overdue); print (A3, TC-PAY-005-07) added 2026-11-23; the payments' clause and "Pagar" built 2026-11-23 (increment 6c-2) |
| UC-PAY-006 | Implemented (backend and web) 2026-11-23 (increment 6c-2) |
| UC-PAY-007 | Implemented (backend and web) 2026-11-23 (increment 6c-2; the payee only for `payment.prepare` and `payment.approve`, user decision 2026-11-23) |
| UC-PAY-008 | Implemented (backend and web) 2026-11-23 (increment 6c-2); cheque numbers as digits and the replay without payee (A5) 2026-11-24; the ISR on the form ("ISR sugerido", "ISR a retener", "Motivo", "Aplicado", "ISR retenido", "Neto al banco"; an invoice with ISR paid whole by "Pagar saldo" only) web implemented 2026-12-10 (slice 14a stage 4; e2e TC-PAY-008-21 written, not run); the `ANTICIPO` line (A7, E15, E16), backend 2026-12-11 (slice 14c-1 stage a; TC-PAY-008-24, TC-PAY-008-25); the advance lines ("Anticipos por pagar", "Anticipos" and "Neto al banco"; a payment of advances alone) and the list's "Neto al banco", web 2026-12-11 (slice 14c-1 stage d; e2e TC-PAY-008-26); the panel of regularisation notes and credit notes to spend (offsets and `REGULARIZACION` lines, BR-PAY-052) implemented (web) 2026-12-12, slice 14d-2 web (e2e TC-PAY-008-54) |
| UC-PAY-009 | Implemented (backend and web) 2026-11-23 (increment 6c-2; BR-JRN-015, user decision 2026-11-23); the payee's fingerprint (E11) and the required-dimension exemption 2026-11-24; the advance's debit and its payment (E14..E16), backend 2026-12-11 (slice 14c-1 stage a; TC-PAY-009-21..24) |
| UC-PAY-010 | Implemented (backend and web) 2026-11-23 (increment 6c-2); E9, whoever recorded it cannot void it (BR-APR-007, `JRN_VOID_BY_AUTHOR`, application and database), built 2026-11-25, committed 41155f2 ; E10, a payment matched in a closed bank reconciliation (BR-TRE-013, `TRE_ENTRY_RECONCILED`), designed with increment 10a (2026-11-26), backend built 2026-11-26 (10a stage 1, through `ledger.api.EntryVoidHolds`), tested under UC-TRE-013 (TC-TRE-013-09); E10's refusal (`TRE_ENTRY_RECONCILED`) links to the month's reconciliation for `bank.read` (web, 2026-11-27); the advance given back (E12), backend 2026-12-11 (slice 14c-1 stage a; TC-PAY-010-16, TC-PAY-010-17) |
| UC-PAY-011 | Implemented (backend and web) 2026-11-23 (increment 6c-2; the reject action, its own id as every action here) |
| UC-PAY-012 | Backend implemented 2026-12-07 (slice 12c stage 3); the user decisions of 2026-12-07 (a: authorise held by a pending revision; b: a waiting invoice compared again) in the backend, commit ea6b3a9; web implemented 2026-12-07 (slice 12c stage 5: "Diferencias con la orden", `invoice-differences.ts`; e2e TC-PAY-012-08, TC-PAY-013-04, TC-PAY-014-08 written, not run) |
| UC-PAY-013 | Backend implemented 2026-12-07 (slice 12c stage 3); the user decisions of 2026-12-07 (a: authorise held by a pending revision; b: a waiting invoice compared again) in the backend, commit ea6b3a9; web implemented 2026-12-07 (slice 12c stage 5: "Diferencias con la orden", `invoice-differences.ts`; e2e TC-PAY-012-08, TC-PAY-013-04, TC-PAY-014-08 written, not run) |
| UC-PAY-014 | Written and backend implemented 2026-12-07 (slice 12c stage 4; `SupplierInvoiceService.compareAgain`, tests `PurchaseOrderRevisionApiTest`); the user decisions of 2026-12-07 (a: authorise held by a pending revision; b: a waiting invoice compared again) in the backend, commit ea6b3a9; web implemented 2026-12-07 (slice 12c stage 5: "Diferencias con la orden", `invoice-differences.ts`; e2e TC-PAY-012-08, TC-PAY-013-04, TC-PAY-014-08 written, not run) |
| UC-PAY-015 | Backend implemented 2026-12-07 (slice 12c stage 3); the user decisions of 2026-12-07 (a: authorise held by a pending revision; b: a waiting invoice compared again) in the backend, commit ea6b3a9; web implemented 2026-12-07 (slice 12c stage 5: "Diferencias con la orden", `invoice-differences.ts`; e2e TC-PAY-012-08, TC-PAY-013-04, TC-PAY-014-08 written, not run) |
| UC-PAY-035 | Implemented (backend and web) 2026-12-11 (slice 14b stage 2; `InvoiceSupportApiTest`, TC-PAY-035-01, TC-PAY-035-02; the support's picker in the invoice form) |
| UC-PAY-036 | Implemented (backend and web) 2026-12-11 (slice 14b stage 2; TC-PAY-036-01..03; the nightly release `InvoiceSupportCleanup`, off in tests) |
| UC-PAY-037 | Implemented (backend and web) 2026-12-11 (slice 14b stage 2; TC-PAY-037-01..03, e2e TC-PAY-037-04 in `web/e2e/pay.invoice-support.spec.ts`) |
| UC-PAY-038 | Backend and web implemented 2026-12-12 (slice 14b-5; TC-PAY-038-01, the settings dialog on the payments list) |
| UC-PAY-039 | Backend and web implemented 2026-12-12 (slice 14b-5; TC-PAY-039-01, TC-PAY-039-02, e2e TC-PAY-039-03 in `web/e2e/pay.payment-settings.spec.ts`, written, not run) |
| UC-PAY-030 | Implemented (backend and web) 2026-12-07 (slice 15a stages 2 and 3; the e2e spec `pay.supplier-statement.spec.ts` written, not run); a payment of advances alone left out, 2026-12-11 (slice 14c-1 stage a; TC-PAY-030-05) |
| UC-PAY-016 | Backend implemented 2026-12-10 (slice 14a stage 2); the list with its summary of what is pending to SAT (TC-PAY-016-02..05); web implemented 2026-12-10 (slice 14a stage 4: "Retenciones ISR", `isr-withholdings-page.ts`; e2e TC-PAY-016-01 written, not run) |
| UC-PAY-017 | Backend implemented 2026-12-10 (slice 14a stage 2); `@RequiresPermission` is `isr_withholding.update` (checked again in the service), the controller adds `payment.read` (TC-PAY-017-02..04; tested with a withholding in a payment to SAT too, stage 3); web implemented 2026-12-10 (slice 14a stage 4: the dialog "Registrar constancia", `certificate-dialog.ts`; e2e TC-PAY-017-01 written, not run) |
| UC-PAY-018 | Backend implemented 2026-12-10 (slice 14a stage 3); the list of the payments to SAT (TC-PAY-018-02..04); web implemented 2026-12-10 (slice 14a stage 4: "Pagos a SAT", `sat-payments-page.ts`; e2e TC-PAY-018-01 written, not run) |
| UC-PAY-019 | Backend implemented 2026-12-10 (slice 14a stage 3); a payment with its lines, round, entry and reversal (TC-PAY-019-02, TC-PAY-019-03); web implemented 2026-12-10 (slice 14a stage 4: `sat-payment-page.ts`; e2e TC-PAY-019-01 written, not run) |
| UC-PAY-020 | Backend implemented 2026-12-10 (slice 14a stage 3); also refuses a BancaSAT reference already used by a payment not rejected (`PAY_SAT_REFERENCE_DUPLICATE`, E9) and a month of more than 10 000 withholdings (`OUT_OF_RANGE` on `count`); TC-PAY-020-02..05; web implemented 2026-12-10 (slice 14a stage 4: "Nuevo pago a SAT", `sat-payment-form-page.ts`, and "Pagar a SAT" on a month of "Retenciones ISR"; e2e TC-PAY-020-01 written, not run) |
| UC-PAY-021 | Backend implemented 2026-12-10 (slice 14a stage 3); approval posts one entry EG against the ISR account and the bank's ledger account (TC-PAY-021-02..09); web implemented 2026-12-10 (slice 14a stage 4; e2e TC-PAY-021-01 written, not run) |
| UC-PAY-022 | Backend implemented 2026-12-10 (slice 14a stage 3); the rejection frees the withholdings and keeps the lines as history (TC-PAY-022-02, TC-PAY-022-03); web implemented 2026-12-10 (slice 14a stage 4; e2e TC-PAY-022-01 written, not run) |
| UC-PAY-023 | Backend implemented 2026-12-10 (slice 14a stage 3); the void reverses the entry and frees the withholdings (TC-PAY-023-02..06); web implemented 2026-12-10 (slice 14a stage 4; e2e TC-PAY-023-01 written, not run) |
| UC-PAY-024 | Backend implemented 2026-12-10 (slice 14a stage 3); `@RequiresPermission` is `payment_reference.update`, the controller adds `payment.read` (TC-PAY-024-02..06); web implemented 2026-12-10 (slice 14a stage 4: "Completar referencia bancaria" and "Cambiar referencia" on the payment's page; e2e TC-PAY-024-01 written, not run) |
| UC-PAY-025 | Implemented (backend and web) 2026-12-11 (slice 14b stage 1); `@RequiresPermission` is `payment_reference.update`, the controller adds `payment.read` (TC-PAY-025-02..07, `SupplierPaymentReferenceApiTest`); the page's dialog "Completar referencia bancaria" (e2e TC-PAY-025-01) |
| UC-PAY-026 | Backend implemented 2026-12-11 (slice 14h; TC-PAY-026-01..04, `SatTaxPaymentApiTest`); read by "Nuevo pago a SAT" |
| UC-PAY-070 | Built 2026-12-12 (slice 16f); read by "Nuevo pago a SAT" |
| UC-PAY-027 | Backend implemented 2026-12-11 (slice 14c-1 stage a; `AdvanceApiTest`, TC-PAY-027-01, TC-PAY-027-02); web implemented 2026-12-11 (slice 14c-1 stage d: "Anticipos", `/compras/anticipos`, for `advance.read`, rail entry `advances` in "Cuentas por pagar"; e2e TC-PAY-029-05 in `web/e2e/pay.advances.spec.ts`) |
| UC-PAY-028 | Backend implemented 2026-12-11 (slice 14c-1 stage a; TC-PAY-028-01); the applications and the ISR to recover with stage b; `refunded` and `refunds` with stage c (TC-PAY-033-01, TC-PAY-034-01); web implemented 2026-12-11 (slice 14c-1 stage d: the advance's page, `/compras/anticipos/:id`, with its payments, invoices, refunds, "Pagar anticipo" and "Registrar reintegro"; e2e TC-PAY-008-26) |
| UC-PAY-029 | Backend implemented 2026-12-11 (slice 14c-1 stage a; TC-PAY-029-01..04); GTQ only until slice 16b; an employee's advance (`EMPLEADO`) by `POST /api/v1/employee-advances` since slice 14c-2; web implemented 2026-12-11 (slice 14c-1 stage d: "Nuevo anticipo"; e2e TC-PAY-029-05) |
| UC-PAY-040 | Backend implemented 2026-12-11 (slice 14c-1 stage a; TC-PAY-040-01, TC-PAY-040-02); web implemented 2026-12-11 (slice 14c-1 stage d: "Cancelar anticipo" on the advance's page; e2e TC-PAY-040-03) |
| UC-PAY-031 | Backend implemented 2026-12-11 (slice 14c-1 stage c; `AdvanceRefundApiTest`, TC-PAY-031-01); web implemented 2026-12-11 (slice 14c-1 stage d: the tab "Reintegros" of "Anticipos", `?vista=reintegros`; e2e TC-PAY-033-08) |
| UC-PAY-032 | Backend implemented 2026-12-11 (slice 14c-1 stage c; TC-PAY-032-01); web implemented 2026-12-11 (slice 14c-1 stage d: "Comprobante de reintegro", `/compras/anticipos/reintegros/:id`, printable; e2e TC-PAY-034-03) |
| UC-PAY-033 | Backend implemented 2026-12-11 (slice 14c-1 stage c; TC-PAY-033-01..07); web implemented 2026-12-11 (slice 14c-1 stage d: "Registrar reintegro" on the advance's page and "Registrar reintegro de anticipo" on a statement line above zero in treasury; e2e TC-PAY-033-08, TC-PAY-033-09); `EMPLEADO` refused until slice 14c-2 |
| UC-PAY-050 | Backend implemented 2026-12-11 (slice 14d-1; TC-PAY-050-01..11, TC-PAY-050-20, TC-PAY-050-21); web implemented 2026-12-12 (slice 14d-1 web, lane W1: "Notas de crédito", the form from the invoice's page; e2e TC-PAY-050-12); no free-account `IMPORTE`, no `ACTIVO_FIJO` line |
| UC-PAY-051 | Backend implemented 2026-12-11 (slice 14d-1; TC-PAY-051-01); web implemented 2026-12-12 (slice 14d-1 web, lane W1: "Notas de crédito", the form from the invoice's page; e2e TC-PAY-051-03) |
| UC-PAY-052 | Backend implemented 2026-12-11 (slice 14d-1; TC-PAY-051-01); web implemented 2026-12-12 (slice 14d-1 web, lane W1: "Notas de crédito", the form from the invoice's page; e2e TC-PAY-051-03) |
| UC-PAY-053 | Backend implemented 2026-12-11 (slice 14d-1; TC-PAY-053-01, TC-PAY-004-30); web implemented 2026-12-12 (slice 14d-1 web, lane W1: "Notas de crédito", the form from the invoice's page; e2e TC-PAY-053-03) |
| UC-PAY-054 | Backend implemented 2026-12-12 (slice 14d-2; TC-PAY-054-01..03, TC-PAY-056-01, TC-PAY-057-01, TC-PAY-059-01, TC-PAY-008-50..53, TC-PAY-030-10, TC-PAY-054-20); web implemented 2026-12-12 (slice 14d-2 web, lane W1: "Regularizaciones", the note's dialog and page, the payment form's offsets and `REGULARIZACION` lines; e2e TC-PAY-054-04) |
| UC-PAY-055 | Backend implemented 2026-12-12 (slice 14d-2; TC-PAY-054-01..03, TC-PAY-056-01, TC-PAY-057-01, TC-PAY-059-01, TC-PAY-008-50..53, TC-PAY-030-10, TC-PAY-054-20); web implemented 2026-12-12 (slice 14d-2 web, lane W1: "Regularizaciones", the note's dialog and page, the payment form's offsets and `REGULARIZACION` lines; e2e TC-PAY-055-02) |
| UC-PAY-056 | Backend implemented 2026-12-12 (slice 14d-2; TC-PAY-054-01..03, TC-PAY-056-01, TC-PAY-057-01, TC-PAY-059-01, TC-PAY-008-50..53, TC-PAY-030-10, TC-PAY-054-20); web implemented 2026-12-12 (slice 14d-2 web, lane W1: "Regularizaciones", the note's dialog and page, the payment form's offsets and `REGULARIZACION` lines; e2e TC-PAY-056-03) |
| UC-PAY-057 | Backend implemented 2026-12-12 (slice 14d-2; TC-PAY-054-01..03, TC-PAY-056-01, TC-PAY-057-01, TC-PAY-059-01, TC-PAY-008-50..53, TC-PAY-030-10, TC-PAY-054-20); web implemented 2026-12-12 (slice 14d-2 web, lane W1: "Regularizaciones", the note's dialog and page, the payment form's offsets and `REGULARIZACION` lines; e2e TC-PAY-057-03) |
| UC-PAY-058 | Backend implemented 2026-12-12 (slice 14d-2; TC-PAY-054-01..03, TC-PAY-056-01, TC-PAY-057-01, TC-PAY-059-01, TC-PAY-008-50..53, TC-PAY-030-10, TC-PAY-054-20); web implemented 2026-12-12 (slice 14d-2 web, lane W1: "Regularizaciones", the note's dialog and page, the payment form's offsets and `REGULARIZACION` lines; e2e TC-PAY-057-03) |
| UC-PAY-059 | Backend implemented 2026-12-12 (slice 14d-2; TC-PAY-054-01..03, TC-PAY-056-01, TC-PAY-057-01, TC-PAY-059-01, TC-PAY-008-50..53, TC-PAY-030-10, TC-PAY-054-20); web implemented 2026-12-12 (slice 14d-2 web, lane W1: "Regularizaciones", the note's dialog and page, the payment form's offsets and `REGULARIZACION` lines; e2e TC-PAY-059-02) |
| UC-PAY-041 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-041-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-045-02) |
| UC-PAY-042 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-041-01 reads the page); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-043-03) |
| UC-PAY-043 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-043-01, TC-PAY-043-02); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-043-03) |
| UC-PAY-044 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-044-01, TC-PAY-044-02); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-043-03) |
| UC-PAY-045 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-045-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-045-02) |
| UC-PAY-046 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-046-01, TC-PAY-046-02, TC-PAY-046-03); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-043-03) |
| UC-PAY-049 | Backend implemented 2026-12-12 (slice 14c-3; TC-PAY-049-01); web implemented 2026-12-12 (slice 14c-3 web, lane W2: "Comprobantes de caja chica"; e2e TC-PAY-049-02) |
| UC-PAY-065 | Backend implemented 2026-12-12 (slice 14c-3; TC-PAY-065-01); web implemented 2026-12-12 (slice 14c-3 web, lane W2: the voucher's form; e2e TC-PAY-065-04) |
| UC-PAY-066 | Backend implemented 2026-12-12 (slice 14c-3; TC-PAY-066-01); web implemented 2026-12-12 (slice 14c-3 web, lane W2: "Descartar" on the voucher's page; e2e TC-PAY-066-02) |
| UC-PAY-067 | Backend implemented 2026-12-12 (slice 14c-3; TC-PAY-067-01); web implemented 2026-12-12 (slice 14c-3 web, lane W2: the voucher's page; e2e TC-PAY-067-02) |
| UC-PAY-068 | Backend implemented 2026-12-12 (slice 14c-3 web, lane W2; TC-PAY-068-01); web implemented 2026-12-12 (lane W2: "Anticipos a empleados") |
| UC-PAY-069 | Backend implemented 2026-12-12 (slice 14c-3 web, lane W2; TC-PAY-069-01); web implemented 2026-12-12 (lane W2: "Pagos a empleados") |
| UC-PAY-047 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-047-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-047-02) |
| UC-PAY-048 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-048-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-047-02) |
| UC-PAY-060 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-060-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-060-02) |
| UC-PAY-061 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-061-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-060-02) |
| UC-PAY-062 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-062-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-060-02) |
| UC-PAY-063 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-063-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; e2e TC-PAY-063-02) |
| UC-PAY-064 | Backend implemented 2026-12-12 (slice 14c-2; TC-PAY-064-01); web implemented 2026-12-12 (slice 14c-2 web, lane W1: "Anticipos a empleados", "Liquidaciones de gastos", the payment's form and page; its void is a button of the same page as TC-PAY-060-02) |
| UC-PAY-034 | Backend implemented 2026-12-11 (slice 14c-1 stage c; TC-PAY-034-01, TC-PAY-034-02; the payment's hold TC-PAY-010-19); web implemented 2026-12-11 (slice 14c-1 stage d: "Anular reintegro" on the refund's page, barred for its recorder; e2e TC-PAY-034-03) |

Backend of increment 6c-2 built 2026-11-23 (the design committed the same day; the user's decisions after it: the copied values of a payment's debit lines are not refused for being inactive, BR-JRN-015; the payee only for `payment.prepare` and `payment.approve`; ADR-0017's note accepted as amendment 3): in `purchasing` the package `pay` (`SupplierPaymentController`, `SupplierPaymentService`, `SupplierPaymentModels`, `InvoicePayments`, and the changes to `SupplierInvoiceService`, `PayablesService` and `PayCodes`) and the migration `V20261123160200__pay_supplier_payment` (the two tables, the guards, the deferred checks, the journal-side trigger, the cheque index, `supplier_balance_write()` and `supplier_balance_drift()` replaced, the invoice's check extended); in `ledger` the migrations `V20261123160000__jrn_payment_types` (the origin `PURCHASING` posts `EG` for `SUPPLIER_PAYMENT`) and `V20261123160300__jrn_payment_line_exemption` (the line guard's exemption of BR-JRN-015), `DocumentType.SUPPLIER_PAYMENT` and `Postings.lines` with the dimension values; in `approval` the migration `V20261123160100__apr_payment_subject` and `SubjectType.PAYMENT`; in `treasury` the first `api`, `treasury.api.BankAccounts` (`JdbcBankAccounts`); in `partners` `Suppliers.lock` with the bank details and `Suppliers.terms` (the same read without a lock); `purchasing` depends on `treasury` as `implementation`; `payment.void` seeded for `FIN_GER` and `ADMIN`. The `api` tests `SupplierPaymentPrepareApiTest`, `SupplierPaymentApproveApiTest`, `SupplierPaymentVoidApiTest`, `SupplierPaymentReadApiTest` (UC-PAY-006, 007, 011) and `SupplierPaymentDatabaseApiTest` (TC-PAY-009-09), with `PaymentFixture`.

Built differently from the text above, on purpose (6c-2):

- `treasury.api.BankAccounts.markUsed` takes the actor as a third argument (`markUsed(id, ledgerAccountId, actor)`): the bank account's guard asks the version to go up with every change, and the change records who made it, as a bank movement's mark does. `find` takes a list of ids (the list's answers name several bank accounts).
- Marking the bank account raises its version, so a change of the account (UC-TRE-004) sent with the version read before an approval answers `412 VERSION_CONFLICT` rather than `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (TC-PAY-009-12 accepts either).
- Two preparations of one cheque number at once: the second is refused by `supplier_payment_cheque_uq` with `PAY_CHEQUE_DUPLICATE` without `params.payment` (the failed insert aborts the transaction, so the other payment cannot be read).
- The debit lines of a payment are not refused for a dimension value or payables account deactivated since the invoice (BR-JRN-015, decided after the design): E8 lost those two cases and TC-PAY-009-07 was rewritten; `JRN_LINE_DIMENSION_INACTIVE` is no longer answered by UC-PAY-009. A dimension the payables account requires now but the invoice's credit line does not carry was still refused (`JRN_LINE_DIMENSION_REQUIRED`) until the fix round of 2026-11-24, which exempts it too (below).
- `Postings.post` decides the exemption itself from the document type (`DocumentType.copiesDebits`), not from a flag the caller sends.
- The database also checks, at a payment's insert, that its bank account is active and names `bank_ledger_account_id` (beside the design's checks); a `PAYMENT` subject has one round only (`approval_round_payment_one_ck`, db-reviewer W1: a second round would supersede the first and strand the payment); and a payment's total is at most 1 000 000 000 000 cents (the entry's bank line, BR-JRN-012), which the body's check answers as `OUT_OF_RANGE` on `lines` with `params.maxTotal` (E2).
- The ledger's exemption of the copied lines is its own migration, `V20261123160300__jrn_payment_line_exemption`, applied after the purchasing migration that proves it (db-reviewer B1), not part of `jrn_payment_types`.
- The aging (UC-PAY-005) reads the payments of the one supplier asked for, when `supplierId` is given (db-reviewer W4).

Web of increment 6c-2 built 2026-11-23, in the area `purchasing`: the list `/compras/pagos` "Pagos a proveedores" (UC-PAY-006, its menu entry under "Compras" for `payment.read`), the payment's page `/compras/pagos/:id` with "Aprobar", "Rechazar" and "Anular pago" (UC-PAY-007, 009, 010, 011) and the prepare page `/compras/pagos/nuevo` (UC-PAY-008, `?proveedor=` from a supplier's page or a row of "Cuentas por pagar"); the pure rules (the list's query and its landing, what is available on an invoice, the defaults of the prepare page, the body and its sent-line map, the actions, the timeline) in `payment-rules.ts` with their unit spec; on the invoices, "Pagada", the section "Pagos", "En pagos pendientes" and the void offered only while nothing is paid or pending (UC-PAY-001, 002, 004); "Pagar" on "Cuentas por pagar" (UC-PAY-005); outside the area, the supplier's section "Pagos" (UC-SUP-002 A4), "Ver pagos a proveedores" on a bank account's page (UC-TRE-002), the journal entry's link to its payment (UC-JRN-003) and the audit log's labels for `supplier_payment.*`; in `ui`, `bba-select` options may be disabled (components.md) and `bba-money-input` is checked again when its value is set from outside, so its label floats. The e2e specs are `web/e2e/pay.supplier-payments.spec.ts` (TC-PAY-006-01, 007-01, 008-01, 008-16, 009-01, 010-01, 011-01). What the web does differently or leaves out:

- **The list's landing.** Who holds `payment.approve` lands on "Por aprobar" only when the URL names no status, supplier, bank account, search or dates (a supplier's "Ver todos los pagos" or a bank account's "Ver pagos a proveedores" shows every status); choosing no chip, or "Limpiar filtros", writes `estado=todos` so the landing does not come back. The status selector is the chips of the other lists (several at once), not a single select. The bank account filter is shown only to who holds `bank.read` (`CONTADOR` and `AUDITOR` see the supplier and the search).
- **The prepare page** sends only the invoices with an amount, numbered in the table's order; the API's `lines[n]` and `params.line` are mapped back to the rows. The default bank account is the active one on the supplier's "PAGO · Cuenta bancaria" or, when it names none, on the `BANK` system role's account (as the supplier's page shows its effective account), for who holds `account.read`. The default method is the supplier's payment method, or CHEQUE when that method is electronic and the supplier's bank details are not verified (BR-PAY-015: the electronic ones are disabled then). A new `Idempotency-Key` is taken whenever the body differs from the one last sent (a retry of the same body reuses it). With no active bank account (or without `bank.read`) the page says so and shows no form. The date's minimum follows the invoices with an amount; a date before them is refused on the page before sending.
- **Refusals of an approval** are said in the confirmation with their figures formatted; for a supplier back in approval, unverified bank details and a closed or missing period, the page also says what to do once the confirmation is closed (UC-PAY-009 E4, E5, E8).
- **"Beneficiario" on the payment's page** (UC-PAY-007's header) is not a header field: the beneficiary is shown in the card "Beneficiario y datos bancarios" with the bank, account type, account number and method, only while `payee` is answered (pending, for `payment.prepare` or `payment.approve`); the payment stores no beneficiary, so a reader, or anyone once it is decided, sees none.
- **The payment's timeline** is fed from `preparedBy`, `createdAt`, `decidedBy`, `decidedAt` and the round's status and reason: the round answers no steps.
- **An invoice's void refused for a pending payment** (UC-PAY-004 E12) is said by the confirmation's text with the payment's number, without a link (the confirmation holds no link); the page offers no "Anular factura" in that state anyway, and its section "Pagos" links the payment.
- **A cheque number used by a payment prepared at the same moment** (`PAY_CHEQUE_DUPLICATE` without `params.payment`) is said without a link.
- **The journal's link** to a payment (`SUPPLIER_PAYMENT`, for `payment.read`) reads the document type of `EntryDocumentResponse.type`, whose enum in `backend/openapi.json` lists `BANK_MOVEMENT`, `SUPPLIER_INVOICE` and `SUPPLIER_PAYMENT`.
- Not built: "Pagar" on an invoice's page and `?factura=` on the prepare page (the use cases do not ask for them).

Fix round of 2026-11-24 (the user's decisions on the security review of 6c-2), backend, database and web:

- **Cheque numbers** (BR-PAY-016 revised, L2): a `CHEQUE`'s reference is 1 to 20 digits (`INVALID_FORMAT` with `params.format` `chequeNumber`, checked with the body's other faults in the controller, E2) and is compared without leading zeros (`SupplierPaymentService.keyOf(method, reference)`, and the generated `reference_key` of the new migration `V20261124100000__pay_cheque_number_payee`; TC-PAY-008-07, TC-PAY-008-10). The digits are checked on insert by `supplier_payment_insert_check`, not by a `CHECK`, so a row written before stays approvable. The prepare page's field takes digits only for a cheque, with a hint.
- **The payee** (BR-PAY-020, new; L1): the payment stores at preparation the fingerprint of the payee as UC-PAY-007 shows it (`payee_fingerprint`), and the approval answers `409 PAY_PAYEE_CHANGED` when the supplier's payee differs now (E11, TC-PAY-009-14); the approval's audit event names the payee, the account number masked (TC-PAY-009-13). The fingerprint is a SHA-256 of the beneficiary (or the legal name the page shows in its place), the bank, the bank's code (since 2026-12-11; a payment pending then fails E11 and is prepared again, TC-PAY-009-32, TC-PAY-009-33), the account type and the account number, not the supplier's version (which changes for every edit). A payment prepared before has none and is refused too (fails closed).
- **The replay** (L3): the answer stored for an idempotent replay of UC-PAY-008 leaves out `payee`; the first answer carries it (A5, TC-PAY-008-11).
- **The required dimension** (BR-JRN-015 widened by the user): a payment's copied debit lines skip the "required dimension" check too, in `JournalService` and in the ledger's line guard (`V20261124100100__jrn_payment_required_dimension`); the bank's credit keeps it (E8; TC-PAY-009-15, TC-PAY-009-09).
- **Web** (parity `parity-6c2`): the prepare page's reference is labelled "Referencia / número de cheque" as step 1 says (P2), "Número de cheque" for a cheque, which takes digits only (at most 20, a numeric keyboard, the hint "Solo dígitos, como está impreso en el cheque.", `referenceFault` in `payment-rules.ts`); each invoice's amount field shows "Monto" and is named "Monto a pagar de {CMP}" for assistive technology (`bba-money-input`'s new `ariaLabel`), a label short enough for the column (the cut text of the parity report's screenshot, taken before the commit of 6c-2, was the longer label; the page was not looked at again in this round). The supplier dialog warns when a verification mark is switched on (UseCase-SUP). `PAY_PAYEE_CHANGED` is said in the approval's confirmation with what to do (reject and prepare again).

Slice 12c stage 3 (2026-12-07, the waiting invoice; backend, the web's types only): in `approval` the subject `SUPPLIER_INVOICE` of one step (`V20261207234300__apr_supplier_invoice_subject`, ADR-0017 amendment 5); in `purchasing` the migration `V20261207234400__pay_waiting_invoice` (the statuses, `posted_at` and `posted_by` with their backfill, the round and the fingerprint, the discard's columns, each line's `authorized_excess`; the guards, checks, balance trigger, DTE indexes and the order's billing check rewritten; `supplier_invoice_posting_agrees`), the comparison (`SupplierInvoiceService.compare`, `LineBilling`), the endpoints of UC-PAY-012, 013 and 015, `purchasing.api.WaitingSupplierInvoices` and its implementation `WaitingInvoices`, which also implements `ledger.api.PeriodHolds` (holder `SUPPLIER_INVOICE`), and the aging by `posted_at`; in `integrations` the migration `V20261207234500__int_dte_row_waiting_invoice` and the live statuses of a row's invoice (`DteStore.LIVE_STATUSES`). Tests: `SupplierInvoiceWaitingApiTest`, `SupplierInvoicePostedBackfillTest`, `DteWaitingInvoiceApiTest`, and the earlier tests whose over-billing now waits (TC-PAY-003-08, 003-21, 003-39) or whose past-date aging records on the date (TC-PAY-005-03, TC-REP-003-07, the payments' fixtures). Built as follows, on purpose:

- **The round of a discarded invoice** is withdrawn by the discarder since stage 4 (`V20261207235000`, `V20261207235010`; before, it stayed `OPEN`); every reader of waiting work goes by the invoice's status, and `WaitingSupplierInvoices.toAuthorize(actor)` counts the `PENDIENTE_AUTORIZACION` invoices one person may authorise, for UC-REP-004's line `SUPPLIER_INVOICE_AUTHORIZATION` (built 2026-12-07: from the engine's open rounds, so the person who compared it again is barred too, and not while its order's revision is pending).
- **An invoice whose differences changed** can be neither authorised nor rejected (`PAY_DIFFERENCES_CHANGED`): since the user decision of 2026-12-07 (b) it is compared again (UC-PAY-014 A2), or discarded.
- **The database's proof at the authorisation** (db-reviewer, W3): with the round `APPROVED`, `supplier_invoice_posting_agrees` does not prove the price and the quantity again, nor recompute the fingerprint; the freshness of the decision rests on the service's comparison under the order's lock (E6) and the order's bound, posted ≤ quantity + the authorised excess (`purchase_order_billing_agrees`).
- **A remainder filled in units at the order's price per box** (UC-PAY-003's form, stage 2) rounds to the cent, so it differs under the exact test of BR-PUR-009 and waits.

Increment 6c-2 (designed and built 2026-11-23) also changed four built use cases, each marked "6c-2" in its text, whose test cases live under the payments' use cases: UC-PAY-001 (`balance` less posted payments, `pendingPayments`, `open`), UC-PAY-002 (`payments`, the section "Pagos"), UC-PAY-004 (E4 reachable, E12 new: finding L2 of the security review of 6c-1) and UC-PAY-005 (the payments that count at `asOf`, "Pagar"). Outside this file: UC-SUP-002 (the section "Pagos" and "Registrar pago"), UC-TRE-002 and UC-TRE-004 (a posted payment counts as a movement of its bank account, BR-TRE-008), UC-JRN (the origin `PURCHASING` posts `EG`, the document `SUPPLIER_PAYMENT`).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-PAY-009, UC-PAY-011, UC-PAY-012, UC-PAY-013 |
| `AST_ASSET_DEPRECIATED` | 409 | UC-PAY-004 (E14, slice 19a stage 4; raised by `assets` through `FixedAssetIntake.checkVoid`) |
| `AST_MOVEMENT_PENDING` | 409 | UC-PAY-004 (E16, slice 19b; raised by `assets` through `FixedAssetIntake.checkVoid`) |
| `AUTH_FORBIDDEN` | 403 | UC-PAY-001..011, UC-PAY-030 (also with `payment.read`) |
| `AUTH_UNAUTHENTICATED` | 401 | UC-PAY-001..011, UC-PAY-030 |
| `PAY_ADVANCE_IN_USE` | 409 | UC-PAY-008 (E16), UC-PAY-009 (E14), UC-PAY-040 (E4), UC-PAY-004 (E18), UC-PAY-010 (E13) (slice 14c-1) |
| `PAY_ADVANCE_NOT_ALLOWED` | 422 | UC-PAY-008 (E15), UC-PAY-009 (E14, E16), UC-PAY-033 (E4) (slice 14c-1) |
| `PAY_ADVANCE_STATUS_INVALID` | 409 | UC-PAY-008 (E15), UC-PAY-009 (E14), UC-PAY-010 (E12), UC-PAY-033 (E5), UC-PAY-040 (E3) (slice 14c-1) |
| `PAY_CITED_INVOICE_INVALID` | 422 | UC-PAY-050 (E3), UC-PAY-003 (E28) (slice 14d-1) |
| `PAY_CREDIT_NOTE_IN_USE` | 409 | UC-PAY-004 (E19) (slice 14d-1) |
| `PAY_CREDIT_NOTE_STATUS_INVALID` | 409 | UC-PAY-053 (E3) (slice 14d-1) |
| `PAY_REGULARISATION_STATUS_INVALID` | 409 | UC-PAY-055 (E3), UC-PAY-056 (E3), UC-PAY-059 (E3) (slice 14d-2) |
| `PAY_NOTE_HELD` | 409 | UC-PAY-059 (E4), UC-PAY-053 (slice 14d-2) |
| `PAY_OFFSET_ABOVE_OPEN` | 422 | UC-PAY-008, UC-PAY-009 (offset lines, slice 14d-2) |
| `PAY_OFFSET_REQUIRES_INVOICE` | 422 | UC-PAY-008 (offset lines, slice 14d-2) |
| `PAY_RETURN_ABOVE_LINE` | 422 | UC-PAY-050 (E5) (slice 14d-1) |
| `PAY_REFUND_ABOVE_BALANCE` | 422 | UC-PAY-033 (E6) (slice 14c-1 stage c) |
| `PAY_REFUND_STATUS_INVALID` | 409 | UC-PAY-034 (E3) (slice 14c-1 stage c) |
| `CSRF_TOKEN_INVALID` | 403 | UC-PAY-003, UC-PAY-004, UC-PAY-008..011 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-PAY-003, UC-PAY-008 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-PAY-003, UC-PAY-008 |
| `INV_MOVEMENT_BEFORE_LAST` | 409 | UC-PAY-003, UC-PAY-004 |
| `INV_PRODUCT_KIND_CHANGED` | 409 | UC-PAY-003 (E18, since slice 12a stage 2b) |
| `INV_PRODUCT_NOT_FOR_PURCHASE` | 422 | UC-PAY-003 (E19, revision 12a-2, built 2026-12-03) |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-PAY-003, UC-PAY-009 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-PAY-003 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-PAY-003, UC-PAY-009 |
| `JRN_PERIOD_CLOSED` | 409 | UC-PAY-003, UC-PAY-004, UC-PAY-009, UC-PAY-010, UC-PAY-012 |
| `JRN_PERIOD_MISSING` | 409 | UC-PAY-003, UC-PAY-009 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-PAY-004, UC-PAY-010 (BR-APR-007) |
| `TRE_ENTRY_RECONCILED` | 409 | UC-PAY-010 (BR-TRE-013, raised by treasury through `ledger.api.EntryVoidHolds`; built with 10a) |
| `PAGE_SIZE_INVALID` | 400 | UC-PAY-001, UC-PAY-005, UC-PAY-006 |
| `PAY_AMOUNT_ABOVE_BALANCE` | 422 | UC-PAY-008 |
| `PAY_BANK_ACCOUNT_CHANGED` | 409 | UC-PAY-009 |
| `PAY_BANK_ACCOUNT_INACTIVE` | 422 | UC-PAY-009, UC-PAY-033 (E11) |
| `PAY_BANK_NOT_VERIFIED` | 422 | UC-PAY-008, UC-PAY-009 |
| `PAY_CHEQUE_DUPLICATE` | 409 | UC-PAY-008 |
| `PAY_CREDIT_LIMIT_EXCEEDED` | 422 | UC-PAY-003, UC-PAY-012 |
| `PAY_DIFFERENCES_CHANGED` | 409 | UC-PAY-012, UC-PAY-013 (slice 12c) |
| `PAY_DUPLICATE_AUTHORIZATION` | 409 | UC-PAY-003 (E17, since the 10b fix round) |
| `PAY_DUPLICATE_INVOICE` | 409 | UC-PAY-003 |
| `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` | 422 | UC-PAY-003 (E21, slice T-SUP) |
| `PAY_INVOICE_PAID` | 409 | UC-PAY-004 |
| `PAY_INVOICE_PAYMENT_PENDING` | 409 | UC-PAY-004 |
| `PAY_INVOICE_STATUS_INVALID` | 409 | UC-PAY-004, UC-PAY-008, UC-PAY-012..015 |
| `PAY_INVOICE_WITHOUT_ORDER` | 422 | UC-PAY-014 (slice 12c stage 4) |
| `PAY_ORDER_NOT_OPEN` | 409 | UC-PAY-003 |
| `PAY_ORDER_UNDER_REVISION` | 409 | UC-PAY-003 (E20), UC-PAY-014 (slice 12c stage 4), UC-PAY-012 (E9, user decision 2026-12-07) |
| `PAY_PAYEE_CHANGED` | 409 | UC-PAY-009 |
| `PAY_PAYMENT_STATUS_INVALID` | 409 | UC-PAY-009, UC-PAY-010, UC-PAY-011 |
| `PAY_QUANTITY_ABOVE_PENDING` | 422 | none since slice 12c stage 3 (UC-PAY-003 E8 is gone: the invoice waits); kept registered, never reused |
| `PAY_STOCK_MOVED` | 409 | UC-PAY-004 |
| `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` | 422 | UC-PAY-003 |
| `PAY_SUPPLIER_NOT_ACTIVE` | 422 | UC-PAY-003, UC-PAY-008, UC-PAY-009 |
| `PAY_SYSTEM_ACCOUNT_MISSING` | 422 | UC-PAY-003 |
| `PAY_VAT_CREDIT_NOT_ALLOWED` | 422 | UC-PAY-003 |
| `PAY_WITHHOLDING_NOT_AVAILABLE` | 422 | UC-PAY-003 |
| `QUERY_PARAM_INVALID` | 400 | UC-PAY-001, UC-PAY-005, UC-PAY-006, UC-PAY-030 |
| `RESOURCE_NOT_FOUND` | 404 | UC-PAY-002, UC-PAY-004, UC-PAY-007, UC-PAY-009..011, UC-PAY-030 |
| `SERVICE_UNAVAILABLE` | 503 | UC-PAY-003, UC-PAY-004, UC-PAY-008..010 |
| `SORT_FIELD_INVALID` | 400 | UC-PAY-001, UC-PAY-005, UC-PAY-006 |
| `VALIDATION_FAILED` | 400 | UC-PAY-003, UC-PAY-004, UC-PAY-008, UC-PAY-010, UC-PAY-011 |
| `VERSION_CONFLICT` | 412 | UC-PAY-004, UC-PAY-009..015 |
| `VERSION_REQUIRED` | 428 | UC-PAY-004, UC-PAY-009..015 |

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added: an order of another supplier is `REFERENCE_NOT_ALLOWED` on `purchaseOrderId`, an order line named twice `NOT_UNIQUE`, a line that does not match its order line `NOT_ALLOWED_VALUE`; for payments (6c-2) an invoice of another supplier `REFERENCE_NOT_ALLOWED` on `lines[n].invoiceId`, an invoice named twice `NOT_UNIQUE`, an inactive bank account `REFERENCE_INACTIVE` on `bankAccountId`, a payment date before an invoice's `OUT_OF_RANGE`. The bodyless approval answers the bank account's state with its own codes (`PAY_BANK_ACCOUNT_INACTIVE`, `PAY_BANK_ACCOUNT_CHANGED`), the precedent of `PUR_REFERENCE_INACTIVE`.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `supplier_invoice.read` | UC-PAY-001, UC-PAY-002; UC-PAY-030 (15a, with `payment.read`) | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `supplier_invoice.post` | UC-PAY-003, UC-PAY-014, UC-PAY-015 (and UC-PUR-010) | `ADMIN`, `CONTADOR` |
| `supplier_invoice.approve` | UC-PAY-012, UC-PAY-013 (since slice 12c) | `ADMIN`, `LOG_GER` |
| `supplier_invoice.void` | UC-PAY-004 | `ADMIN`, `FIN_GER` |
| `payment.read` | UC-PAY-005, UC-PAY-006, UC-PAY-007, UC-PAY-016, UC-PAY-018, UC-PAY-019 (slice 14a); UC-PAY-026 (slice 14h); UC-PAY-070 (slice 16f); UC-PAY-030 (15a, with `supplier_invoice.read`) | `ADMIN`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `CONTADOR` |
| `payment.prepare` | UC-PAY-008, UC-PAY-020 | `ADMIN`, `TESORERIA` |
| `payment.approve` | UC-PAY-009, UC-PAY-011, UC-PAY-021, UC-PAY-022 | `ADMIN`, `FIN_GER` |
| `payment.void` | UC-PAY-010 (new with increment 6c-2), UC-PAY-023 | `ADMIN`, `FIN_GER` |
| `isr_withholding.update` | UC-PAY-017 (new with slice 14a) | `ADMIN`, `CONTADOR` |
| `payment_reference.update` | UC-PAY-024 (new with slice 14a) | `ADMIN`, `TESORERIA`, `CONTADOR` |
| `advance.read` | UC-PAY-027, UC-PAY-028, UC-PAY-031, UC-PAY-032 (new with slice 14c-1) | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `advance.create` | UC-PAY-029 (new with slice 14c-1) | `ADMIN`, `COMPRAS_AUX`, `CONTADOR` |
| `advance.cancel` | UC-PAY-040 (new with slice 14c-1) | `ADMIN`, `LOG_GER`, `FIN_GER` |
| `advance_refund.create` | UC-PAY-033 (slice 14c-1 stage c; from a statement line with `bank.read` and `bank.reconcile`) | as `PERMISSIONS.md` |
| `advance_refund.void` | UC-PAY-034 (slice 14c-1 stage c) | as `PERMISSIONS.md` |

Since slice 14d-1 UC-PAY-050 and UC-PAY-051..053 use `supplier_invoice.post`, `supplier_invoice.read` and `supplier_invoice.void`; no code is new.

Since slice 14d-2: `supplier_regularisation.request` (UC-PAY-054; `ADMIN`, `CONTADOR`), `supplier_regularisation.approve` (UC-PAY-055, UC-PAY-056; `ADMIN`, `FIN_GER`) and `supplier_regularisation.void` (UC-PAY-059; `ADMIN`, `FIN_GER`); UC-PAY-057 and UC-PAY-058 use `supplier_invoice.read`.


`supplier_invoice.review` is not used. `supplier_invoice.approve` is used since slice 12c: an invoice that differs from its order waits for it (`PERMISSIONS.md`).

Audit actions written by this module for invoices: `supplier_invoice.record`, `supplier_invoice.void` (INFO), entity type `supplier_invoice`; since slice 12c `supplier_invoice.authorize` (INFO), `supplier_invoice.reject_difference` and `supplier_invoice.discard` (WARNING); since stage 4 `supplier_invoice.compare` (INFO). For payments (6c-2): `supplier_payment.prepare`, `supplier_payment.approve`, `supplier_payment.void` (INFO) and `supplier_payment.reject` (WARNING), entity type `supplier_payment`; the lines are summarised (the invoices' numbers and amounts, at most 50). Lines are summarised (totals, number of lines), never copied whole; the order's change of status is part of the invoice's event. The ledger writes `journal_entry.post` and `journal_entry.void` for the entries (UC-JRN).

## Slice 14c-2: employee advances and the expense report

Built from the 14-rest list's build stage 7 (gap G-21; R-5 B). **Lock order** (the payments' lock order above, extended): an employee advance (UC-PAY-029 as revised) shares the employee and the branch, then the `ANT` counter. A payment to an employee (BR-PAY-044; `POST /api/v1/employee-payments`, `GET`, `/approve`, `/reject`, `/void`, the answers of UC-PAY-006..011 with the employee as payee and `ANTICIPO` lines only) locks the employee (`Employees.lock`) where a supplier payment locks the supplier, then the advances in id order. An expense report's submission locks the advance, shares the accounts and dimensions, then takes the `GAS` counter; its approval and rejection lock the report, its round, the advance, then the posting; its void the report, the advance, then `Postings.voidFor`; the deferred `expense_report_agrees` reads the report, then takes the advance `FOR NO KEY UPDATE` through `advance_agrees`. An invoice that applies an employee advance locks the supplier, then the advance. Employee advances are served by `POST /api/v1/employee-advances` (`advance.create`, body `employeeId`, `branchId`, `advanceDate`, `amount`, `purpose`) and `GET /api/v1/employee-advances/{id}` (`advance.read`); the supplier advances' list and pages never show them. **Not built in this slice:** an employee advance's cancellation and list, its refund (UC-PAY-031..034 for an `EMPLEADO` advance), the application of an employee advance by a supplier invoice (the database accepts it, the invoice form does not offer it yet), the adjustment lines of an employee payment, the fund replenishment (14c-3) and the screens.

### UC-PAY-041: List the expense reports of employee advances

**Goal:** See the reports, newest first.

**Description:** Slice 14c-2 (BR-PAY-047). Offset paging; default sort `-reportDate` (then number and id, descending); sortable `reportDate`, `number`, `total`; filters `advanceId`, `status` (repeatable), `from`, `to` (the report date), `q` (part of the `GAS` number).

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager |
| Trigger | The page "Liquidaciones" |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-047

**Counts:** none.

**API Endpoint:** `GET /api/v1/expense-reports` answers `200` with a list.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | System | Reads the page and its advances, employees, accounts and rounds in one call per kind |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-041-01 | The reports, their default order and an invalid sort | Two reports | The list, `sort=bogus` | `200`, `400` | order, tie, code | api |

### UC-PAY-042: See an expense report

**Goal:** See a report with its receipts, its advance and what else settles it.

**Description:** Slice 14c-2 (BR-PAY-047). The answer carries the advance (number, status, amount, balance, employee), the receipts, the posted invoices that apply the advance, what was refunded, the round, the entry and its reversal.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager |
| Trigger | A report's page |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-047

**Counts:** none.

**API Endpoint:** `GET /api/v1/expense-reports/{id}` answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a report |
| 2 | System | Reads it without a lock |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another tenant's id too).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-042-01 | The page of a report with its receipts, advance and employee | A pending report | The page | `200` | lines, employee | api |

### UC-PAY-043: Submit an expense report of an employee advance

**Goal:** Account for what the employee spent with receipts that have no FEL document, for another person to approve.

**Description:** Slice 14c-2 (BR-PAY-047, BR-PAY-043, R-5 B). Body `{ advanceId, reportDate, lines: [{ description, documentRef, documentDate, issuerName?, accountId, branchId, costCenterId?, businessLineId?, projectId?, amount }] }`, 0 to 100 lines. Posts nothing: it takes a `GAS-YYYY-NNNNNN` number (BR-NUM-002) and starts `PENDIENTE_APROBACION` with its round.

| Field | Value |
|---|---|
| Primary Actor | Treasurer or accountant |
| Trigger | "Nueva liquidación" |

**Preconditions:** Permission `expense_report.create`.

**Postconditions (Success):** The report, its receipts and its round; one `audit_event` `expense_report.submit`.

**Rules:** BR-PAY-047, BR-PAY-043, BR-NUM-002, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/expense-reports` with `Idempotency-Key`; answers `201` with `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body (all faults in one answer) |
| 3 | System | Locks the advance |
| 4 | System | Checks the date and each receipt's dimension values and account, shared |
| 5 | System | Checks the receipts' total against the advance's balance |
| 6 | System | Takes the number, submits the round, writes the report and its receipts, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (fields). **E3** `VALIDATION_FAILED`, `REFERENCE_NOT_FOUND` (the advance). **E4** `PAY_ADVANCE_NOT_ALLOWED` (`KIND`: not an employee's). **E5** `PAY_ADVANCE_STATUS_INVALID` (not paid). **E6** `PAY_REPORT_ADVANCE_HAS_REPORT`. **E7** `VALIDATION_FAILED` (the date outside the advance's date and today; a receipt dated after the report). **E8** `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (a receipt's account). **E9** `VALIDATION_FAILED` (a dimension). **E10** `PAY_REPORT_ABOVE_BALANCE`. **E11** `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-043-01 | A report that spends the whole advance posts its entry and settles it | A paid employee advance | Two receipts, then the approval | `201`, `200` | number GAS, entry CO, advance `LIQUIDADO`, balance 0 | api |
| TC-PAY-043-02 | Receipts above the balance, a second live report, an unpaid advance | Paid and unpaid advances | The submissions | `422`, `409`, `409` | codes | api |
| TC-PAY-043-03 | On screen: settle an advance, approve and void the report (slice W1) | A paid employee advance of Q200.00 | "Liquidar" on the advance's page, a receipt of Q200.00; the finance manager approves, then voids | `CONTABILIZADA`, the advance `LIQUIDADO`, then `ANULADA` | The form's balance left, the entry's link, the advance's status, the void's reason | e2e |
| TC-PAY-044-03 | The custodian does not approve the report that replenishes the fund | A pending petty-cash report | The custodian's approval | `422` | `PAY_FUND_CUSTODIAN_APPROVAL`, the vouchers still `EN_REPOSICION`; another person then approves | api |
| TC-PAY-043-05 | A petty-cash report is submitted, approved, rejected and voided; its vouchers follow | A funded fund with vouchers | The calls | `201`, `200` | kind `CAJA_CHICA`, voucher states, the entry's lines, the fund's balance | api |
| TC-PAY-043-06 | A report above the box's balance, an unknown fund, an advance with a fund | A fund never restored | The submissions | `422`, `400` | codes | api |
| TC-PAY-043-07 | On screen: the replenishment page of a fund (slice W2) | A fund with an open voucher and nothing in its box; the treasurer | "Reponer" on the fund's page | The open vouchers picked, the total, and the refusal of a box that cannot cover them; nothing to send with none picked | The rows, the totals, the banner, the disabled button | e2e |

### UC-PAY-044: Approve an expense report, which posts it and settles the advance

**Goal:** Another person signs the settlement.

**Description:** Slice 14c-2 (BR-PAY-047). The engine applies BR-APR-002 and closes the one-step round. The advance must still be paid and hold exactly the receipts' total. One entry of type `CO` dated the report date (BR-JRN-018): a debit for each receipt on its account with its dimensions, and a credit of the total on the advance's account with the advance's branch; none for a report with no receipts. The report becomes `CONTABILIZADO` and the advance `LIQUIDADO`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" |

**Preconditions:** Permission `expense_report.approve`; not the submitter.

**Postconditions (Success):** The report `CONTABILIZADO`, its entry, the advance `LIQUIDADO`; one `audit_event` `expense_report.approve`.

**Rules:** BR-PAY-047, BR-APR-002, BR-JRN-018, BR-JRN-014

**Counts:** none.

**API Endpoint:** `POST /api/v1/expense-reports/{id}/approve` with `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Approves |
| 2 | System | Locks the report; checks status and version |
| 3 | System | Applies the round's approval |
| 4 | System | Locks the advance |
| 5 | System | Checks it is paid and holds exactly the total |
| 6 | System | Posts the entry, sets the statuses, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`, `PAY_REPORT_STATUS_INVALID`. **E3** `VERSION_CONFLICT`, `VERSION_REQUIRED`. **E4** `APR_SEGREGATION_OF_DUTIES`. **E5** `PAY_ADVANCE_STATUS_INVALID`. **E6** `PAY_REPORT_BALANCE_OPEN` (money beyond the receipts is left: invoices and a refund come first), `PAY_REPORT_ABOVE_BALANCE` (less than the receipts is left). **E7** the ledger's refusals of a posting (a closed period, an inactive account).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-044-01 | The approval needs the whole balance spent and another person | A report of 300,000 of 500,000 | Approve by the submitter, by another | `4xx`, `409` | statuses, advance still paid | api |
| TC-PAY-044-02 | An invoice applies the whole advance; a report with no receipts posts nothing and settles it | A paid employee advance | A supplier invoice naming it, the empty report, its approval and void | `201`, `201`, `200`, `200` | no entry, `LIQUIDADO`, then `PAGADO` | api |

### UC-PAY-045: Reject an expense report

**Goal:** A report that does not proceed is closed with a reason and the advance is free for another.

**Description:** Slice 14c-2 (BR-PAY-047). The approver rejects; the report is `RECHAZADO`, final, with no entry; the advance stays paid.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" |

**Preconditions:** Permission `expense_report.approve`; not the submitter.

**Postconditions (Success):** The report `RECHAZADO`; one `audit_event` `expense_report.reject`.

**Rules:** BR-PAY-047, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/expense-reports/{id}/reject` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Rejects with a reason |
| 2 | System | Locks the report, checks status and version, rejects the round, sets the status, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`. **E3** `APR_SEGREGATION_OF_DUTIES`. **E4** `PAY_REPORT_STATUS_INVALID`. **E5** `VALIDATION_FAILED` (reason). **E6** `VERSION_CONFLICT`, `VERSION_REQUIRED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-045-01 | A rejected report frees the advance for a new report | A pending report | Reject, submit again | `200`, `201` | status | api |
| TC-PAY-045-02 | On screen: reject a pending report (slice W1) | A pending report | The finance manager lands on the pending reports and rejects with a reason | `RECHAZADA` | The row in the list, the reason in the banner | e2e |

### UC-PAY-046: Void a posted expense report

**Goal:** Undo a settlement entered by mistake; the advance is open again.

**Description:** Slice 14c-2 (BR-PAY-047, BR-APR-007). A person with `expense_report.void` other than the submitter voids a posted report with a reason: the entry is reversed on its date, or today once its month is closed (BR-JRN-019), the report becomes `ANULADO` and the advance `PAGADO`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular" |

**Preconditions:** Permission `expense_report.void`; not the submitter.

**Postconditions (Success):** The report `ANULADO`, the reversal, the advance `PAGADO`; one `audit_event` `expense_report.void`.

**Rules:** BR-PAY-047, BR-APR-007, BR-JRN-019

**Counts:** none.

**API Endpoint:** `POST /api/v1/expense-reports/{id}/void` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Voids with a reason |
| 2 | System | Locks the report, refuses its submitter, checks status and version |
| 3 | System | Locks the advance |
| 4 | System | Reverses the entry (none for a report with no receipts) |
| 5 | System | Sets the statuses, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `JRN_VOID_BY_AUTHOR`. **E3** `PAY_REPORT_STATUS_INVALID`. **E4** the ledger's refusals of a void (a period, a bank match). **E5** `VALIDATION_FAILED` (reason). **E6** `VERSION_CONFLICT`, `VERSION_REQUIRED`. **E7** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-046-01 | The void reopens the advance; its payment cannot be voided under a live report | A posted report | Void; submit again; void the advance's payment | `200`, `201`, `409` | reversal, advance `PAGADO`, `PAY_ADVANCE_IN_USE` | api |
| TC-PAY-046-02 | The database keeps an employee's payment, an advance and a report together | A posted report | Each break as the owner | every one refused | no drift | api |
| TC-PAY-046-03 | The database keeps an employee's payment to its own advances and its own employee | A paid employee advance | A forged payment of a supplier, of another employee's advance, with an invoice line, by ACH with unverified details, for an inactive employee, and an advance settled with no report, as the owner | every one refused; the same forgery within its rules commits | no drift | api |
| TC-PAY-046-05 | A petty-cash report of a closed fund is not voided | A fund emptied by the report and closed | The void | `409` | `PAY_FUND_NOT_ACTIVE` | api |
| TC-PAY-046-04 | A petty-cash report is not voided when the box would then exceed its amount | A fund restored after the report | The void | `422` | `PAY_FUND_RESTORE_ABOVE`, the voucher still `REPUESTO` | api |

### UC-PAY-047: Record an advance to an employee

**Goal:** Money given to an employee ahead of its spending is recorded, waiting for its payment.

**Description:** Slice 14c-2 (BR-PAY-045, BR-PAY-044). Body `{ employeeId, branchId, advanceDate, amount, purpose }`. The employee must be `ACTIVO`; the advance takes an `ANT-YYYY-NNNNNN` number and starts `PENDIENTE_PAGO`, posting nothing. Served apart from the supplier advances (UC-PAY-029).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Nuevo anticipo a empleado" |

**Preconditions:** Permission `advance.create`.

**Postconditions (Success):** The advance of kind `EMPLEADO`; one `audit_event` `advance.create`.

**Rules:** BR-PAY-045, BR-PAY-044, BR-NUM-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-advances` with `Idempotency-Key`; answers `201` with `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body, shares the employee and the branch |
| 3 | System | Takes the number, writes the advance, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED`. **E3** `PAY_EMPLOYEE_NOT_ACTIVE`. **E4** `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-047-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |
| TC-PAY-047-02 | On screen: record an advance (slice W1) | The administrator; an active employee | "Nuevo anticipo a empleado" on "Anticipos a empleados" | The advance's page, waiting for payment | The status, the amount, "Registrar pago" and no "Liquidar" | e2e |

### UC-PAY-048: See an advance to an employee

**Goal:** See the advance with its balance.

**Description:** Slice 14c-2 (BR-PAY-045). Answers the advance, its employee, status and open balance.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | An advance's page |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-045

**Counts:** none.

**API Endpoint:** `GET /api/v1/employee-advances/{id}` answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the advance |
| 2 | System | Reads it with its balance |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-048-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |

### UC-PAY-060: Prepare a payment of employee advances

**Goal:** Pay one or more advances to an employee, for another person to approve.

**Description:** Slice 14c-2 (BR-PAY-044). Body `{ employeeId, bankAccountId, method (CHEQUE, ACH, ELECTRONICO), reference?, paymentDate, advanceIds (1 to 20), notes? }`. Each advance is paid whole. Lock order: the employee, then the advances in id order.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Preparar pago" |

**Preconditions:** Permission `payment.prepare`.

**Postconditions (Success):** The payment of payee kind employee and its round; one `audit_event` `supplier_payment.prepare`.

**Rules:** BR-PAY-044, BR-PAY-045, BR-PAY-020, BR-PAY-042

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-payments` with `Idempotency-Key`; answers `201`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body, locks the employee and the advances |
| 3 | System | Checks the employee, the advances, the bank and the destination |
| 4 | System | Takes the number, submits the round, writes the payment and its lines, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED`. **E3** `PAY_EMPLOYEE_NOT_ACTIVE`. **E4** `PAY_BANK_NOT_VERIFIED`. **E5** `PAY_ADVANCE_NOT_ALLOWED`, `PAY_ADVANCE_STATUS_INVALID`, `PAY_ADVANCE_IN_USE`. **E6** `PAY_DESTINATION_BANK`. **E7** `PAY_CHEQUE_DUPLICATE`. **E8** `PAY_SYSTEM_ACCOUNT_MISSING`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-060-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |
| TC-PAY-060-02 | On screen: prepare the payment and have it approved (slice W1) | A waiting advance of Q250.00 | "Registrar pago" on the advance's page; the finance manager approves on the payment's page | `PENDIENTE_APROBACION`, then `CONTABILIZADO`, the advance `PAGADO` | The status, the entry's link, "Liquidar" offered | e2e |
| TC-PAY-062-02 | The custodian does not approve the payment that restores the fund | A pending restoring payment | The custodian's approval | `422` | `PAY_FUND_CUSTODIAN_APPROVAL`; another person then approves | api |
| TC-PAY-065-03 | The database refuses a report approved by its custodian | A pending petty-cash report | Owner SQL | refused | message | api |
| TC-PAY-065-04 | On screen: the custodian records a voucher (slice W2) | A fund of Q3,000.00 the treasurer keeps | "Nuevo comprobante" on the fund's page | The voucher's page, open, with its amount and description | The status, the amount, the room the form showed | e2e |
| TC-PAY-065-05 | On screen: a user who keeps no fund records none (slice W2) | The administrator, who holds the code but keeps no fund | The form | The notice that no fund is kept, and no button | The notice | e2e |
| TC-PAY-060-03 | A payment restores a fund to its custodian, posts Dr the fund and Cr the bank, and is voided by another person; the payee, the limit and a spent box are refused | A fund and its custodian as an employee | The calls | `201`, `200`, `422` | bank amount, the entry's lines, the fund's balance, codes | api |
| TC-PAY-060-04 | On screen: the restoring payment's page (slice W2) | A fund of Q2,500.00 with nothing in its box; the treasurer | "Restituir" on the fund's page | What the fund lacks, and either the form or the notice that no employee is linked to the custodian | The amount, the form or the notice | e2e |

### UC-PAY-061: See a payment to an employee

**Goal:** See the payment with its advances.

**Description:** Slice 14c-2 (BR-PAY-044).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | A payment's page |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-044

**Counts:** none.

**API Endpoint:** `GET /api/v1/employee-payments/{id}` answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the payment |
| 2 | System | Reads it |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-061-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |

### UC-PAY-062: Approve a payment to an employee, which posts it

**Goal:** Another person releases the payment.

**Description:** Slice 14c-2 (BR-PAY-044). The engine applies BR-APR-002; the employee is still active and its bank details unchanged since the preparation (`PAY_PAYEE_CHANGED`); one entry debits each advance's account and credits the bank; each advance becomes `PAGADO`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" |

**Preconditions:** Permission `payment.approve`; not the preparer.

**Postconditions (Success):** The payment `CONTABILIZADO`, its entry, the advances `PAGADO`; one `audit_event` `supplier_payment.approve`.

**Rules:** BR-PAY-044, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-payments/{id}/approve` with `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Approves |
| 2 | System | Locks the payment, applies the round, locks the employee and the advances, re-checks them |
| 3 | System | Posts the entry, sets the statuses, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`, `PAY_PAYMENT_STATUS_INVALID`. **E3** `VERSION_CONFLICT`. **E4** `APR_SEGREGATION_OF_DUTIES`. **E5** `PAY_EMPLOYEE_NOT_ACTIVE`, `PAY_PAYEE_CHANGED`. **E6** `PAY_ADVANCE_STATUS_INVALID`. **E7** `PAY_BANK_ACCOUNT_INACTIVE`, `PAY_BANK_ACCOUNT_CHANGED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-062-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |

### UC-PAY-063: Reject a payment to an employee

**Goal:** A payment that does not proceed is closed with a reason.

**Description:** Slice 14c-2 (BR-PAY-044). The payment is `RECHAZADO`; its reference is freed.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" |

**Preconditions:** Permission `payment.approve`; not the preparer.

**Postconditions (Success):** The payment `RECHAZADO`; one `audit_event` `supplier_payment.reject`.

**Rules:** BR-PAY-044, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-payments/{id}/reject` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Rejects with a reason |
| 2 | System | Locks the payment, rejects the round, sets the status, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`, `PAY_PAYMENT_STATUS_INVALID`. **E3** `APR_SEGREGATION_OF_DUTIES`. **E4** `VALIDATION_FAILED`. **E5** `VERSION_CONFLICT`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-063-01 | The call answers as the use case says | A paid or waiting employee advance as the call needs | The call | its success | status, entry | api |
| TC-PAY-063-02 | On screen: reject a pending payment (slice W1) | A pending payment | The finance manager rejects with a reason | `RECHAZADO` | The status, no actions left | e2e |

### UC-PAY-064: Void a payment to an employee

**Goal:** Undo a payment entered by mistake; its advances wait for payment again.

**Description:** Slice 14c-2 (BR-PAY-044, BR-APR-007). Not the preparer; refused while an invoice applies an advance, a refund returns part of it or an expense report holds it (`PAY_ADVANCE_IN_USE`).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular" |

**Preconditions:** Permission `payment.void`; not the preparer.

**Postconditions (Success):** The payment `ANULADO`, the reversal, the advances `PENDIENTE_PAGO`; one `audit_event` `supplier_payment.void`.

**Rules:** BR-PAY-044, BR-APR-007

**Counts:** none.

**API Endpoint:** `POST /api/v1/employee-payments/{id}/void` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Voids with a reason |
| 2 | System | Locks the payment, the employee and the advances |
| 3 | System | Reverses the entry, frees the reference, sets the statuses, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `JRN_VOID_BY_AUTHOR`. **E3** `PAY_PAYMENT_STATUS_INVALID`. **E4** `PAY_ADVANCE_IN_USE`. **E5** `VERSION_CONFLICT`. **E6** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-064-01 | The payment of an advance is voided by another person and cannot be voided under a live report | A posted payment | Void it, then submit a report and void again | `200`, `409` | `PAY_ADVANCE_IN_USE` | api |

## Slice 14c-3: petty cash

The petty-cash fund (BR-TRE-019, treasury's UC-TRE-032..035) is kept by a custodian, who records what is spent as vouchers (UC-PAY-065), and is replenished by the expense report of kind `CAJA_CHICA` (UC-PAY-043..046 as revised) and restored by a `FONDO` line of a payment to the custodian (UC-PAY-060..064 as revised). The list's UC-PAY-047 and UC-PAY-048 for the vouchers collided with 14c-2's employee advances, so the vouchers take UC-PAY-049, UC-PAY-065 and UC-PAY-066 (the numbers are free; the ids are stable); one voucher is UC-PAY-067.

**Segregation of duties (2026-12-12).** UC-PAY-044 (the approval of a fund's report) and UC-PAY-062 (the approval of a payment with a `FONDO` line) also answer **E9** `PAY_FUND_CUSTODIAN_APPROVAL` when the approver is the fund's custodian; UC-PAY-046 answers **E9** `PAY_FUND_NOT_ACTIVE` for the void of a report of a closed fund. The cases: TC-PAY-044-03, TC-PAY-062-02, TC-PAY-065-03, TC-PAY-046-05.

**Revisions (slice 14c-3, BR-PAY-048).** UC-PAY-043: the body is an advance's (`advanceId`, `lines`) or a fund's (`fundId`, `voucherIds`, 1 to 100, none twice, no `lines`, no `advanceId`); a fund's report posts nothing when submitted, copies the vouchers as its lines, puts them `EN_REPOSICION` and takes the date from the latest voucher to today; added errors: **E8** `PAY_FUND_NOT_ACTIVE`, **E9** `PAY_FUND_BALANCE_BELOW` (the total above the fund's ledger balance), **E11** `PAY_VOUCHER_NOT_OPEN` (a voucher not open or not the fund's). UC-PAY-044: a fund's report debits each voucher's account and credits the fund's account with the fund's branch, puts the vouchers `REPUESTO` and settles no advance; **E8** `PAY_FUND_BALANCE_BELOW` again at the approval. UC-PAY-045: the vouchers go back `ABIERTO`. UC-PAY-046: the same, and the fund must not exceed its amount nor its open vouchers (**E7** `PAY_FUND_RESTORE_ABOVE`, **E8** `PAY_FUND_OVER_AMOUNT`). UC-PAY-041/042: the list filters by `fundId`, the report carries `fund` (and `advance` is null for it) and each line its `voucher`. UC-PAY-060 (prepare): the body gains `funds: [{ fundId, amount }]` beside `advanceIds` (0 to 20 each, 1 line at least in all); a restoring line is a `FONDO` line, the bank amount the sum of both; added errors: **E21** `PAY_FUND_NOT_ACTIVE`, **E22** `PAY_FUND_PAYEE` (the payee is not the employee linked to the fund's custodian user), **E23** `PAY_FUND_RESTORE_ABOVE` (above what the fund lacks); UC-PAY-062 (approve): Dr the fund's account with its branch for each `FONDO` line, rechecked; UC-PAY-064 (void): refused while the fund holds less than the payment restored, **E12** `PAY_FUND_BALANCE_BELOW`; UC-PAY-061: the answer lists `funds`. The cases: TC-PAY-043-05, TC-PAY-043-06, TC-PAY-060-03, TC-PAY-065-02.

### UC-PAY-049: List the vouchers of the petty-cash funds

**Goal:** See what each custodian spent and what is waiting to be replenished.

**Description:** Slice 14c-3 (BR-PAY-048). Offset paging, default sort `-voucherDate` (then number and id), sortable `voucherDate` and `amount`; filters `fundId`, `status` (several) and `q` (part of the document reference or description). One voucher is UC-PAY-067.

| Field | Value |
|---|---|
| Primary Actor | Custodian, treasurer, accountant, auditor |
| Trigger | The vouchers of a fund |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-048

**Counts:** none.

**API Endpoint:** `GET /api/v1/petty-cash-vouchers`; answers `200` with the list envelope.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the vouchers |
| 2 | System | Checks the permission and the filters |
| 3 | System | Reads the page with each voucher's fund, account, dimensions and holding report |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-049-01 | The list by fund and status, an invalid sort | Two vouchers | `GET` | `200`, `400` | two rows, `SORT_FIELD_INVALID` | api |
| TC-PAY-049-02 | On screen: the vouchers' list (slice W2) | A fund with an open voucher; the treasurer | "Comprobantes de caja chica", filtered by the fund; the voucher discarded | The open voucher by default; after the discard, under "Descartado" | The row, its status, its amount | e2e |

### UC-PAY-065: Record a voucher of a petty-cash fund

**Goal:** Account, as it happens, for what the custodian spent from the box.

**Description:** Slice 14c-3 (BR-PAY-048, BR-PAY-043). Body `{ fundId, voucherDate, description, documentKind, documentRef, issuerNit?, issuerName?, accountId, branchId, costCenterId?, businessLineId?, projectId?, amount }`. Only the fund's custodian; posts nothing; the voucher takes the next number of the fund and starts `ABIERTO`.

| Field | Value |
|---|---|
| Primary Actor | The fund's custodian |
| Trigger | "Nuevo comprobante" |

**Preconditions:** Permission `petty_cash.operate`, and the caller is the custodian of the fund.

**Postconditions (Success):** The voucher; one `audit_event` `petty_cash_voucher.record`.

**Rules:** BR-PAY-048, BR-PAY-043

**Counts:** none.

**API Endpoint:** `POST /api/v1/petty-cash-vouchers` with `Idempotency-Key`; answers `201` with `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body (all faults in one answer) |
| 3 | System | Locks the fund; checks the caller is its custodian and that it is active |
| 4 | System | Checks the date and the dimension values and account, shared |
| 5 | System | Checks the open vouchers plus this one against the fund's amount |
| 6 | System | Takes the next number under the fund's lock, writes the voucher and audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (fields; an unknown one). **E3** `PAY_FUND_NOT_CUSTODIAN`. **E4** `PAY_FUND_NOT_ACTIVE`. **E5** `VALIDATION_FAILED` (the date after today; a dimension; `REFERENCE_NOT_FOUND` for the fund). **E6** `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (the account: a system role, a bank account, a fund, an item or an excluded group). **E7** `PAY_FUND_OVER_AMOUNT`. **E8** `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-065-01 | The custodian records within the amount; another person and an excess are refused | A fund of Q5,000 | The vouchers | `201`, `403`, `422` | number 1, status `ABIERTO`, codes | api |
| TC-PAY-065-02 | The database keeps a fund, its vouchers, its report and its payment together | A funded fund | Owner SQL | refused | messages (the fund's account and close, the voucher's custodian, cap and transitions, the report's lines, the restoring line, the custodian replaced) | api |

### UC-PAY-066: Discard an open voucher

**Goal:** Retire a voucher recorded by mistake or duplicated.

**Description:** Slice 14c-3 (BR-PAY-048). Body `{ reason }` with `If-Match`. Only the custodian and only an `ABIERTO` voucher; `DESCARTADO` is terminal and frees the fund's cap.

| Field | Value |
|---|---|
| Primary Actor | The fund's custodian |
| Trigger | "Descartar" |

**Preconditions:** Permission `petty_cash.operate`, and the caller is the custodian.

**Postconditions (Success):** The voucher `DESCARTADO`; one `audit_event` `petty_cash_voucher.discard` (severity `WARNING`).

**Rules:** BR-PAY-048

**Counts:** none.

**API Endpoint:** `POST /api/v1/petty-cash-vouchers/{id}/discard` with `If-Match`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Gives the reason |
| 2 | System | Locks the fund, then the voucher; checks the caller is the custodian |
| 3 | System | Checks the voucher is open and at the version |
| 4 | System | Marks it discarded with the reason, who and when, and audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (the reason). **E3** `PAY_FUND_NOT_CUSTODIAN`. **E4** `PAY_VOUCHER_STATUS_INVALID`. **E5** `VERSION_CONFLICT`, `PRECONDITION_REQUIRED`. **E6** `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-066-01 | An open voucher is discarded by its custodian only, once | An open voucher | The discards | `200`, `403`, `409` | status `DESCARTADO`, the cap free again | api |
| TC-PAY-066-02 | On screen: discard an open voucher with a reason (slice W2) | An open voucher; its custodian | "Descartar" on the voucher's page | The voucher discarded, its reason said, no action left | The status, the note | e2e |

### UC-PAY-067: See a voucher of a petty-cash fund

**Goal:** See one voucher with the report that holds it.

**Description:** Slice 14c-3 (BR-PAY-048). The same row as the list (UC-PAY-049), with `ETag` for UC-PAY-066.

| Field | Value |
|---|---|
| Primary Actor | Custodian, treasurer, accountant, auditor |
| Trigger | A voucher's page |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-048

**Counts:** none.

**API Endpoint:** `GET /api/v1/petty-cash-vouchers/{id}`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the voucher |
| 2 | System | Reads the voucher with its fund, account, dimensions and holding report |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another company's id too).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-067-01 | A voucher's page | A voucher | `GET` | `200` | status `ABIERTO`, number 1 | api |
| TC-PAY-067-02 | On screen: the voucher's page (slice W2) | An open voucher; its custodian | The voucher's page | Its document, its amount, the account it is charged to and "Descartar" | The status, the data | e2e |

## Slice 14c-3 web (lane W2): the lists the screens needed

The employee advances and the payments to employees had no list: "Anticipos a empleados" and "Pagos a empleados" were pages reached only through a link. Two read-only endpoints close the gap; they are alternative views of UC-PAY-048 and UC-PAY-061, and the payment's answer now names who prepared and who decided it so the screen can bar the author's own approval (BR-APR-002, BR-APR-007).

### UC-PAY-068: List the advances to employees

**Goal:** Find an employee's advance, and see which wait for payment.

**Description:** Slice 14c-3 web (BR-PAY-044). Offset paging, default sort `-advanceDate` (then number and id, descending), sortable `advanceDate`, `number` and `amount`; filters `employeeId`, `status` (several), `from` and `to` (the advance date, inclusive) and `q` (part of the ANT number, of the purpose or of the employee's code or name). The rows are UC-PAY-048's answer. The suppliers' list (UC-PAY-027) leaves the employees' advances out.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager, auditor |
| Trigger | "Anticipos a empleados" |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-044

**Counts:** none.

**API Endpoint:** `GET /api/v1/employee-advances`; answers `200` with the list envelope.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | System | Checks the permission and the filters |
| 3 | System | Reads the page with each advance's employee and balance |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-068-01 | The list by status, employee and text; an invalid sort and a reader without the permission | Three advances, one paid | `GET` | `200`, `400`, `403` | counts, the default order, `SORT_FIELD_INVALID` | api |
| TC-PAY-068-02 | On screen: the employee advances' list (slice W2) | The administrator | "Anticipos a empleados"; a search that matches nothing | The list with its status chips; the filtered empty state | The chips, the message | e2e |

### UC-PAY-069: List the payments to employees

**Goal:** Find a payment to an employee and see who prepared and who decided it.

**Description:** Slice 14c-3 web (BR-PAY-044). Offset paging, default sort `-paymentDate` (then number and id, descending), sortable `paymentDate`, `number` and `bankAmount`; filters `employeeId`, `status` (several), `from` and `to` (the payment date, inclusive) and `q` (part of the PAG number, of the reference or of the employee's code or name). The rows are UC-PAY-061's answer, which since this change also carries `round`, `preparedBy`, `decidedBy` and `decidedAt` (as UC-PAY-042's report does). The suppliers' list (UC-PAY-006) leaves the employees' payments out.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager, auditor |
| Trigger | "Pagos a empleados" |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-044

**Counts:** none.

**API Endpoint:** `GET /api/v1/employee-payments`; answers `200` with the list envelope.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | System | Checks the permission and the filters |
| 3 | System | Reads the page with each payment's employee, advances, funds, entry and approval round |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-069-01 | The list by status and text, with who prepared and who decided; an invalid sort and a reader without the permission | A payment prepared, then approved | `GET` | `200`, `400`, `403` | `preparedBy`, `decidedBy`, `SORT_FIELD_INVALID` | api |
| TC-PAY-069-02 | On screen: the employee payments' list (slice W2) | The administrator | "Pagos a empleados"; a search that matches nothing | The list with its status chips; the filtered empty state | The chips, the message | e2e |
