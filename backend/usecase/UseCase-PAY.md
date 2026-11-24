# UseCase-PAY

## Module Overview

The company's supplier invoices and what it owes its suppliers. The accountant records the invoice a supplier issued (its FEL DTE), directly or billing an approved purchase order, and it is in the books at once: its journal entry is posted in the same transaction through `ledger.api.Postings` (ADR-0016), its inventory lines bring their stock in through `inventory.api.StockEntries`, and the order it bills is marked FACTURADA_PARCIAL or FACTURADA (BR-PUR-004). A finance manager may void an invoice recorded by mistake while nothing is paid on it and its stock has not moved since (BR-PAY-011). The payables are aged by supplier at a date (BR-PAY-007). Backend module `purchasing`, package `com.bbacore.purchasing.pay` (the purchase orders are `purchasing.pur`, UC-PUR). Web area `purchasing` ("Compras"), routes `/compras/facturas/...` ("Facturas de proveedor") and `/compras/cuentas-por-pagar` ("Cuentas por pagar").

Written 2026-11-23 (roadmap increment 6c-1, approved by the user: "Approved, yes write c-16, continue"; c-16 answered (b) on the answer page: the stock of an invoice enters on the day it is recorded, BR-INV-011).

**Prices include IVA**, as the DTE shows them. A line's unit price is the price on the supplier's DTE, IVA included; its amount is split into base and IVA per line when the invoice claims IVA credit, and only a supplier in the `GENERAL_12` regime gives it (BR-PAY-008, which rests on the pending answers a-04 and c-14). Quetzales only (`GTQ`), as purchase orders: a supplier whose currency is USD is still invoiced in quetzales until increment 10.

**Every invoice is a payable.** The prototype's "Contado" condition (an invoice paid by the bank in its own entry) is not ported: a cash purchase is an invoice and then a payment (increment 6c-2).

Not written yet, with where each belongs:

- Supplier payments, their preparation and approval, the supplier's statement of account and the "Registrar pago" of the supplier page (BR-PAY-006): UC-PAY-006..010, designed with increment 6c-2 (see "Payments (increment 6c-2)" below). Until then an invoice's balance is its total, and `PAY_INVOICE_PAID` cannot happen.
- ISR withholding on suppliers, its records and its payment to SAT (BR-PAY-004, BR-PAY-005, BR-TAX-009): a later increment, after the answers a-01 and a-15..a-17. Until then an invoice of a supplier whose ISR must be withheld is refused (BR-PAY-010). When withholding posts to the supplier's own ISR withheld account (`isr_withheld_account_id`), that account needs the test of BR-SUP-010 beside the role `ISR_WITHHELD`, at save and at posting, as the payables and IVA credit accounts have now (`partners.api.SupplierAccounts` gains the kind).
- IVA withholding (a-09, BR-TAX-011) and IDP on fuel (a-13, a-14, BR-TAX-024): later; an invoice here has no IDP line.
- Expenses without a supplier invoice (the prototype's "Gastos", L1161) and the Libro de Compras (UC-REP): later increments.
- The fixed-asset record of an `ACTIVO_FIJO` line: UC-AST; until then the line posts its base to the account it names and no asset is created.
- Importing DTEs from SAT (UC-INT): it will create invoices through this module's record, so the order and duplicate checks apply to it.
- Opening stock, adjustments and counts: the inventory module's own use cases (increment 6); until then a void refused because the stock moved (UC-PAY-004 E5) has no correction but a supplier credit note.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `supplier_invoice` | tenant, RLS (owner `purchasing`) | `number` (`CMP-YYYY-NNNNNN`, BR-NUM-002, the year of `invoice_date`, unique per tenant, never changes), `supplier_id` (a composite foreign key to `supplier`), `dte_series`, `dte_number` (1 to 20 of `[A-Za-z0-9-]`, as typed), `dte_series_key`, `dte_number_key` (stored generated columns, the two upper-cased, for BR-PAY-002's index), `dte_authorization` (nullable `uuid`), `invoice_date` (not before 2026-01-01), `due_date` (`invoice_date` plus the supplier's credit days at recording, frozen; BR-PAY-007), `stock_date` (the business date, Guatemala, of the recording; BR-INV-011), `branch_id`, `cost_center_id`, `business_line_id`, `project_id` (each nullable but the branch, each a composite foreign key to its dimension's table; the business line and the project added by the user, 2026-11-23), `purchase_order_id` (nullable, a composite foreign key to `purchase_order`), `vat_credit` (boolean), `vat_rate_bp` (the IVA rate in basis points on `invoice_date`, stored whether or not credit is claimed), `currency` (`GTQ`, by a check), `total`, `base_total`, `vat_total` (cents), `line_count` (1 to 50), `notes` (null or 1 to 500), `status` (`CONTABILIZADA`, `ANULADA`), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by`; standard columns |
| `supplier_invoice_line` | tenant, RLS (owner `purchasing`) | `invoice_id`, `line_no` (1 to 50), `kind` (`INVENTARIO`, `ACTIVO_FIJO`, `GASTO`), `purchase_order_id` and `order_line_no` (both null on a direct invoice; on an order's invoice the header's order and one of its lines, a composite foreign key to `purchase_order_line`), `product_id` (an `INVENTARIO` line's only), `description` (null or 1 to 200; required unless `INVENTARIO`), `account_id` (an `ACTIVO_FIJO` or `GASTO` line's only; an `INVENTARIO` line posts to the `INVENTORY` role's account, which the entry keeps), `quantity` (thousandths, 1 to 1 000 000 000), `unit_price` (cents, IVA included, 1 to 1 000 000 000 000), `amount` (a generated column: quantity × unit price / 1000 rounded half up, in `numeric`; 1 to 1 000 000 000 000 by a check), `base`, `vat` (cents); primary key `(tenant_id, invoice_id, line_no)`. Written once with its invoice, never updated or deleted (no grants) |
| `supplier_balance` | tenant, RLS (owner `purchasing`); **stored counter C-004** | `supplier_id`, `balance` (cents, 0 or more); primary key `(tenant_id, supplier_id)`. The application role may only read it; a `SECURITY DEFINER` trigger on `supplier_invoice` writes it (insert: + total; `CONTABILIZADA` to `ANULADA`: − total; the payments of 6c-2 later), creating the row on a supplier's first invoice. The supplier's payables balance for the credit limit (BR-PAY-003) and the stop check (BR-SUP-002) |

What it reads and writes in other modules, through their `api` only (`backend/CLAUDE.md`, "Modules"):

- `ledger.api.Postings` (ADR-0016): `post` the invoice's entry (type `CO`, origin `PURCHASING`, document `SUPPLIER_INVOICE`, purpose `MAIN`), `voidFor` its reversal, `states` for the entry's number and state in the answers. The ledger's migration `jrn_purchase_types` adds the type `CO`, the origin `PURCHASING` and the document type `SUPPLIER_INVOICE` to the journal's checks and to the `ledger.api` enums.
- `ledger.api.SystemAccounts` (new): `accountFor(role)`, the account a system role names (BR-COA-007), for `INVENTORY`, `VAT_CREDIT` and `SUPPLIERS`; `ledger.api.Accounts` (an `ACTIVO_FIJO` or `GASTO` line's account, its state and the roles that name it) and `ledger.api.AccountHolds` (the bank accounts' ledger accounts, through `treasury`).
- `inventory.api.StockEntries` (new; `inventory` owns `stock_movement`): `purchaseIn(document, branch, date, lines)` inserts a `COMPRA` movement per `INVENTARIO` line at the invoice's branch, dated its stock date, of the line's quantity and base, with the document `SUPPLIER_INVOICE`, its id and its number; `purchaseVoid(document, date)` takes them out with `ANULACION_COMPRA` movements (BR-INV-012), or answers the products whose stock moved since (written nothing). Both lock the products `FOR NO KEY UPDATE` in id order first, and check under the lock what the trigger would refuse, answering codes: `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009) and the void's condition. The inventory's migration `inv_purchase_kinds` adds the kinds, the document type, the direction and value checks, and has the trigger value an `ANULACION_COMPRA` at the value of the `COMPRA` it mirrors (the application cannot send `value_out`, as for every outflow) and refuse it unless no movement of another document follows the invoice's first `COMPRA` of the product at the branch (the movements of a supplier invoice whose `COMPRA` movements there are all undone aside: `V20261123150000__inv_purchase_void_undone`, BR-INV-012 as revised on 2026-11-23) and the stock after it equals the stock before that `COMPRA` (Resolution 6); `stock_movement_document_uq` stays scoped to transfers.
- `partners.api.Suppliers`: the supplier with its status, regimes, withholding mode, credit limit and days, cost centre and accounts; `lock(id)` (new) takes the row `FOR NO KEY UPDATE`, so one supplier's invoices, voids and stops serialise. `partners.api.SupplierHolds` (new, declared by `partners`, implemented here from `supplier_balance`): the balance that refuses a stop (UC-SUP-008 E5, the pattern of `ledger.api.AccountHolds`).
- `inventory.api.Products` (a product's kind and active flag), `org.api.Dimensions` (the branch, the cost centre, the business line and the project, read `FOR SHARE`), `numbering.api.NumberSequences` (`next("CMP", year)`), `tax.api.TaxRates` (new: `vatRateBp(date)`, a dated list in the module `tax` whose first row is 1 200 from 2026-01-01; no table, so either answer of c-14 fits; BR-TAX-001), `audit.api.AuditWriter`.
- `purchasing.pur` (same module): the order and its lines, locked `FOR NO KEY UPDATE`; this use case sets the order's status (BR-PUR-004).

**Triggers and checks (the database keeps the invariants, and TC-PAY-003-23 breaks each one as the owner role).** All in the migration `pay_supplier_invoice`, but the order's supplier in the lines' check (`pay_invoice_order_supplier`, L1 of the review of 6c-1) and the undone purchase of the stock trigger (`inv_purchase_void_undone`), both of 2026-11-23.

- **Status guard** on `supplier_invoice`: an insert is `CONTABILIZADA` with its entry; the only change is `CONTABILIZADA` to `ANULADA` with `void_reason`, `voided_at`, `voided_by` and the standard columns; every other column is frozen; `ANULADA` is terminal. No delete grant. Checks: `total = base_total + vat_total`; `vat_total = 0` when not `vat_credit`; `due_date >= invoice_date`; `stock_date >= invoice_date`; the void columns set exactly when `ANULADA`.
- **Lines and totals** (a deferred constraint trigger on both tables, checked at commit): the invoice has 1 to 50 lines numbered 1 to `line_count`; its `total`, `base_total` and `vat_total` are the sums of the lines'; each line has `base + vat = amount`, and with `vat_credit` its `base` is round half up (`amount` × 10 000 / (10 000 + `vat_rate_bp`)), without it `vat = 0`; a line's shape by kind (`product_id` exactly on `INVENTARIO`, `account_id` exactly on the others, `description` unless `INVENTARIO`); a line's order and the header's agree, the order is the invoice's supplier's (BR-PUR-005), and an order's invoice has every line naming an order line, each at most once.
- **The invoice and its entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `supplier_invoice` and a purchasing-owned one on `journal_entry` (`AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = 'SUPPLIER_INVOICE')`), both calling one check: the entry names the invoice and the invoice names the entry, `CONTABILIZADA` with `POSTED` and `ANULADA` with `VOIDED`, the entry's date is the invoice date, and its credit lines sum the invoice's total. So the entry cannot be voided from the journal alone (BR-JRN-014) and no entry names an invoice that does not name it back.
- **The invoice and its stock agree**: a purchasing-owned deferred constraint trigger on `stock_movement` (`WHEN (NEW.document_type = 'SUPPLIER_INVOICE')`) and the invoice's own check: each `INVENTARIO` line of an invoice has exactly one `COMPRA` movement with its product, the invoice's branch, the stock date, its quantity and its base as the value; an `ANULACION_COMPRA` exists only for an `ANULADA` invoice and mirrors each of its `COMPRA` movements (same product, branch, quantity and value); no other kind names a supplier invoice.
- **The order follows its invoices** (the rewrite of `purchase_order_guard`, the purchasing migration): the status check gains `FACTURADA_PARCIAL` and `FACTURADA`; the guard allows `APROBADA` → `FACTURADA_PARCIAL` or `FACTURADA`, `FACTURADA_PARCIAL` → `FACTURADA` or `APROBADA`, `FACTURADA` → `FACTURADA_PARCIAL` or `APROBADA`, and `CANCELADA` only from `BORRADOR` or from `APROBADA` with no live invoice line naming the order (BR-PUR-002); a deferred constraint trigger on `purchase_order` and `supplier_invoice` checks at commit that the order's status agrees with the quantities its live invoice lines bill (none: `APROBADA`; all: `FACTURADA`; else `FACTURADA_PARCIAL`) and that no order line is billed above its quantity (BR-PUR-004). The invoiced quantity is not stored (Resolution 4): it is summed from the live lines. The same rewrite adds two checks found in the review of 6b: **L1**, the guard refuses `RECHAZADA` from `PENDIENTE_AUTORIZACION` when the round's `REJECT` step is by the round's validator (BR-PUR-002; the step row says who), and **L2**, it refuses `PENDIENTE_REVISION` when the total is above 500 000 cents and `quote_reference` is empty (BR-PUR-003).
- **The supplier's balance** (`supplier_balance_write()`, `SECURITY DEFINER`, listed in `db/CLAUDE.md`): `AFTER INSERT` of an invoice adds its total, `AFTER UPDATE OF status` to `ANULADA` subtracts it, by delta (`balance = balance + :delta`) on the supplier's row; `balance >= 0` by a check. Reconciled by `supplier_balance_drift()` (the bound tenant's suppliers whose stored balance differs from the sum of their live invoices), register row C-004 in `db/COUNTERS.md`.
- **Duplicates**: the partial unique index `supplier_invoice_dte_uq (tenant_id, supplier_id, dte_series_key, dte_number_key) WHERE status <> 'ANULADA'` (the two keys are stored generated columns, `upper()` of the series and the number, so the check's lookup is an index condition under RLS) (BR-PAY-002), behind the application's check.

**Lock order** (the same for every writer, so two invoices, a void and a stop of one supplier wait for each other and never deadlock). Record: the order (when billing one) `FOR NO KEY UPDATE` → the supplier `FOR NO KEY UPDATE` (`Suppliers.lock`; the balance row is then read plainly, since every writer of the balance holds the supplier) → the branch, the cost centre, the business line and the project `FOR SHARE` → the `CMP` counter → `Postings.post` (accounts and dimensions shared, the period shared, the `CO` counter) → the stock movements in product id order (`StockEntries` locks each product first). Products and line accounts are validated earlier with a plain read; the ledger and the stock trigger check them again under their locks. Void: the invoice `FOR NO KEY UPDATE` → the order (when it bills one) → the supplier → `Postings.voidFor` (the period shared, the `AJ` counter, the entry) → the stock exits in product id order. A stop of the supplier (UC-SUP-008) locks the supplier row too. Counter rows of different types never contend.

Indexes (all start with `tenant_id`, ADR-0004), named by the query they serve: `supplier_invoice_number_key (tenant_id, number)` unique, the `number` sort and the number search (`q` is a scan of the tenant's rows: a contains match is not indexable; a company records a few thousand invoices a year); `supplier_invoice_date_idx (tenant_id, invoice_date, number, id)` the default sort and the date range; `supplier_invoice_supplier_idx (tenant_id, supplier_id, invoice_date, number)` the supplier filter and its foreign key; `supplier_invoice_order_idx (tenant_id, purchase_order_id) WHERE purchase_order_id IS NOT NULL` the order filter, the order's invoices (UC-PUR-002) and the pending sums (UC-PUR-010); `supplier_invoice_open_idx (tenant_id, supplier_id) WHERE status = 'CONTABILIZADA'` a supplier's open invoices (the `open` filter with `supplierId`, the row of "Cuentas por pagar"); `supplier_invoice_total_idx (tenant_id, total, id)` and `supplier_invoice_due_idx (tenant_id, due_date, id)` their sorts; `supplier_invoice_entry_key (tenant_id, entry_id)` unique; `supplier_invoice_dte_uq` (above); `supplier_invoice_branch_idx (tenant_id, branch_id)` and partial indexes for the foreign keys of the cost centre, the business line and the project. `supplier_invoice_line` by its primary key, `(tenant_id, purchase_order_id, order_line_no) WHERE purchase_order_id IS NOT NULL` for its foreign key to the order line, and `(tenant_id, product_id) WHERE product_id IS NOT NULL`, `(tenant_id, account_id) WHERE account_id IS NOT NULL` for the others. EXPLAIN evidence: the migration `pay_supplier_invoice`.

Read by other modules, later, through `purchasing.api` (the fixed assets of UC-AST, the SAT import of UC-INT, the Libro de Compras of UC-REP).

## Actors

| Actor | Description |
|---|---|
| Accountant | Records supplier invoices, directly or billing an approved order (`supplier_invoice.post`); profile `CONTADOR` (and `ADMIN`) |
| Finance manager | Voids a supplier invoice (`supplier_invoice.void`); profile `FIN_GER` (and `ADMIN`) |
| Reader | Sees supplier invoices (`supplier_invoice.read`): `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` |
| Payables reader | Sees the payables aged by supplier (`payment.read`): `TESORERIA`, `FIN_GER`, `AUDITOR`, `CONTADOR`, `ADMIN` |

The administrator holds every permission. Segregation of duties between recording and voiding is by profile: `CONTADOR` records and cannot void, `FIN_GER` voids and cannot record (user decision 2026-11-23); an `ADMIN` may do both.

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
| Condición "Crédito · CxP" (default with credit days) or "Contado · Banco" (L6049, L6039) | none | deliberate: no contado; every invoice is a payable and a cash purchase is an invoice and a payment (deferred: UC-PAY, increment 6c-2) |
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
| CxP table: Proveedor (+ code), NIT, Saldo total, Corriente, 1-30, 31-60, 61-90, +90; a row for every supplier, zero included | UC-PAY-005 | same columns; deliberate: only suppliers with an open balance at `asOf`, a totals row added, a column "Facturas" (the count of open invoices, `invoiceCount`) added, sort by balance or name |
| CxP list: no filters; no payment action; "Ver proveedor" per row (wrapper L5843) | UC-PAY-005, UC-PAY-001 | deliberate: the date `asOf` and a supplier filter; a row opens the supplier's open invoices (UC-PAY-001 with `supplierId` and `open=true`); payments deferred: UC-PAY (increment 6c-2). The print button the screen gets from patch `bbafIr` (L4176-4180, L4295-4297): same, "Imprimir" with the print layout of the books (UC-PAY-005 A3) |
| `dueInfo` (L3791): due = fecha + (`diasCredito`, or 30 when 0), aged against the fixed `FINAL_TODAY` 2026-08-18 (L3763), buckets current (≤ 0), 1-30, 31-60, 61-90, +90 | UC-PAY-005, BR-PAY-007 | same buckets; deliberate: the due date stored at recording, 0 credit days due on the invoice date, aged at `asOf` (today by default) (inventory 11.12) |
| Supplier file (sup19 `detail` L5916): invoice table, "Registrar pago" (`bba18PayOpen` L5834, the newest open invoice), payment modal L5835-5837, Pagos, Estado de cuenta, PAGADA at balance 0 | UC-SUP-002, UC-PAY-001 | the invoice table, the balance, "Utilizado", "+ Factura proveedor" and "Ir a CxP" are UC-SUP-002's section "Facturas / cuentas por pagar" (built 2026-11-23; `UseCase-SUP.md`, "Prototype parity"), which lists the supplier's invoices through UC-PAY-001; the payments, "Registrar pago" and the statement of account deferred: UC-PAY (increment 6c-2); the stop guard with a balance is UC-SUP-008 E5 |
| `moverInventario` (L846-879): COMPRA among the inflows, kardex row with `costoUnitario = floor(valor*1000/cantidad)`; stock created by the invoice, never by the order; the stock moved before the document is saved, no rollback (inventory section 7) | UC-PAY-003, UC-INV-003 | same: only the invoice moves stock; deliberate: one transaction (the invoice, its entry and its stock commit or fail together); the kardex's unit cost is UC-INV-003's |
| No void of a purchase document; `anularPartida` L758-774 only for sales; the text "Documento contabilizado: No se borra; se reversa" (L5796) (inventory section 8) | UC-PAY-004, BR-PAY-011 | deliberate: a void added, with limits (unpaid, stock not moved since), reversing the entry and the stock |
| Retention status ANULADA filtered but never set (inventory section 8) | none | deferred: ISR withholding (later increment) |
| `can` fails open when `bba27Can` is missing; `payment.view`, `payment.prepare` for TESORERIA, unchecked (inventory section 9) | every endpoint | deliberate: every endpoint checks on the server and denies by default (BR-APR-005); `supplier_invoice.void` new; `supplier_invoice.review` and `.approve` stay unused (`PERMISSIONS.md`) |
| Logged events `FACTURA_PROVEEDOR_MULTILINEA`, `FACTURA_PROVEEDOR`, `COMPRA_REGISTRADA` (inventory section 10) | UC-PAY-003, UC-PAY-004 | deliberate: `supplier_invoice.record` and `supplier_invoice.void` |
| Logged `PAGO_PROVEEDOR`, `GASTO_REGISTRADO` | none | deferred: UC-PAY (payments 6c-2; expenses later) |
| Account codes outside the official chart: `ISR_HOLD` 2106, fallback 2118, supplier defaults 1202 and 6109, asset 120201 (inventory 11.10, 11.11) | UC-PAY-003, BR-PAY-012 | deliberate: accounts by system role or the supplier's own, all from the official chart (BR-COA-007); the legacy codes are not ported (conflict #1) |
| Payment bank select can be empty (11.14); expenses without IVA, supplier or CxP (11.15) | none | deferred: UC-PAY (payments 6c-2; expenses later) |
| Libro de Compras: every base under "Compras", "Servicios" always "—", Tipo Doc always FACT (11.16) | none | deferred: UC-REP |
| Receiving and three-way match only as text (11.17); "CxP" and "SAT" text that transmits nothing (11.18) | none | deliberate: no receiving in the prototype nor asked for; transmission to SAT deferred: UC-INT |
| Demo seeds with `COM-` numbering (11.21) | none | deliberate: no demo invoices are seeded (the e2e specs record theirs, with DTE numbers unique per run) |

---

## Use Cases by Actor

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-003 | Record a supplier invoice | `POST /api/v1/supplier-invoices` | `supplier_invoice.post` | BR-PAY-001, BR-PAY-002, BR-PAY-003, BR-PAY-007, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-PUR-004, BR-PUR-005, BR-SUP-003, BR-SUP-006, BR-SUP-010, BR-DIM-002, BR-INV-003, BR-INV-009, BR-INV-010, BR-INV-011, BR-TAX-001, BR-TAX-016, BR-COA-007, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-NUM-002, BR-APR-005 |

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-004 | Void a supplier invoice | `POST /api/v1/supplier-invoices/{id}/void` | `supplier_invoice.void` | BR-PAY-011, BR-PUR-004, BR-INV-009, BR-INV-012, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-001 | List supplier invoices | `GET /api/v1/supplier-invoices` | `supplier_invoice.read` | BR-APR-005 |
| UC-PAY-002 | See a supplier invoice | `GET /api/v1/supplier-invoices/{id}` | `supplier_invoice.read` | BR-PAY-008, BR-APR-005 |

### Payables reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PAY-005 | See the payables aged by supplier | `GET /api/v1/payables` | `payment.read` | BR-PAY-007, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**Money and quantities** are integer cents and thousandths (ADR-0005), also on the wire. A line's `amount` is `quantity × unitPrice / 1000` rounded half up (BR-PAY-009); with IVA credit its `base` is `amount × 10 000 / (10 000 + vatRate)` rounded half up and its `vat` the rest, without it `base = amount` and `vat = 0` (BR-PAY-008); the invoice's `base`, `vat` and `total` are the sums.

**The balance of an invoice** is its total minus its payments; there are no payments until increment 6c-2, so in 6c-1 the balance of a `CONTABILIZADA` invoice is its total and that of an `ANULADA` one is 0. "Con saldo" (`open`) means a balance above 0.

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
| `total`, `base`, `vat`, `balance` | Cents |
| `lineCount`, `notes` | 1 to 50; text or `null` |
| `entry`, `reversal` | `{ id, number, status }` of its entry (from `Postings.states`); `{ id, number }` of the reversal, `null` until voided |
| `recordedBy` | `{ id, name }` |
| `voidReason`, `voidedAt`, `voidedBy` | `voidedBy` `{ id, name }`; all `null` unless `ANULADA` |

The list's items carry this shape. The detail (UC-PAY-002) adds `lines` `[{ lineNo, kind, orderLineNo, product: { id, code, name, unit, active } | null, description, account: { id, code, name } | null, quantity, unitPrice, amount, base, vat }]` in `lineNo` order; an `INVENTARIO` line's `account` is the one its entry line debits (the `INVENTORY` role's at the time of posting).

**The choices of the record page** come from the readers' own endpoints, as for purchase orders: suppliers from `GET /api/v1/suppliers?status=ACTIVO` (UC-SUP-001, `supplier.read`), products from UC-INV-001 (`product.read`), branches from the stock answer (UC-INV-006, `stock.read`), cost centres, business lines and projects from UC-DIM-001 (`dimension.read`), accounts from UC-COA-002 (`account.read`), the system accounts for the preview from UC-COA-006 (`account.read`), and the supplier's open orders from UC-PUR-010. `CONTADOR` holds each of them. No new grant.

### UC-PAY-001: List supplier invoices

**Goal:** The user finds a supplier invoice, or the open invoices of a supplier.

**Description:** Returns the company's supplier invoices, newest invoice date first, with filters by supplier, status, dates, the order they bill, a number search and "con saldo". The screen "Facturas de proveedor" shows the table; a row of "Cuentas por pagar" opens it filtered by the supplier and `open=true`; an order's page lists its invoices (UC-PUR-002).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Compras, Facturas de proveedor; filters or searches; or a supplier's row of "Cuentas por pagar" |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** `invoicesView` L7731-7737, table "Documentos contabilizados" L7736. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Facturas de proveedor" |
| 2 | Web | Sends `GET /api/v1/supplier-invoices` |
| 3 | System | Validates the parameters; reads the tenant's invoices with the filters under RLS, ordered, one page plus one row, with the suppliers' names, the orders' numbers and the entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Número, Fecha, Proveedor, Factura (serie-número), OC (or "Directa"), Total, Saldo, Vence, Estado, Partida); a row opens the invoice's page; "Registrar factura" for a user with `supplier_invoice.post` |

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
| 2 | System | Keeps the invoices matching all of them; `q` matches the CMP number or the DTE number anywhere, ignoring case; `open=true` keeps those with a balance above 0 (in 6c-1 the `CONTABILIZADA` ones), `open=false` the others; an id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/supplier-invoices`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `supplierId`, `status` (repeatable), `from` and `to` (invoice date, no default: all dates), `purchaseOrderId`, `q` (at most 50 characters), `open` (`true` or `false`). Sortable fields: `invoiceDate`, `number`, `total`, `dueDate`; default `-invoiceDate` (invoice date descending, then number descending, then `id`). `invoiceDate` is served by `supplier_invoice_date_idx`, `number` by `supplier_invoice_number_key`, `total` by `supplier_invoice_total_idx`, `dueDate` by `supplier_invoice_due_idx`; the supplier filter by `supplier_invoice_supplier_idx`, the order filter by `supplier_invoice_order_idx`, `open=true` by `supplier_invoice_open_idx`. `q` scans the tenant's rows (a few thousand a year; plans in the migration `pay_supplier_invoice`).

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

### UC-PAY-002: See a supplier invoice

**Goal:** The user reads an invoice, its lines with the IVA split, its entry and the order it bills.

**Description:** Returns the invoice with its lines, its totals, its balance and due date, the entry it posted (number and state) and, once voided, the reversal's number, the reason and who voided it. The page shows the header, the lines (Tipo, Artículo or Descripción, Cuenta, Cantidad, Precio unitario, Importe, Base, IVA), the totals (Base, IVA, Total), "Saldo", "Vence", links to the entry (for a user with `journal.read`, UC-JRN-003) and to the order (with `purchase_order.read`, UC-PUR-002), and "Anular factura" for a user with `supplier_invoice.void` while it is `CONTABILIZADA` (UC-PAY-004).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens an invoice from the list, from an order's page or from its entry (UC-JRN-003) |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-PAY-008, BR-APR-005

**Prototype:** the row of "Documentos contabilizados" L7736 with its "Partida" button (the prototype has no invoice page). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens an invoice |
| 2 | Web | Sends `GET /api/v1/supplier-invoices/{id}` |
| 3 | System | Reads the invoice under RLS with its lines, their products and accounts, the supplier, the branch, the cost centre, the business line, the project, the order, the entry's and the reversal's numbers (`Postings.states`) and the names of who recorded and voided it |
| 4 | System | Answers `200` with the invoice's shape plus `lines`, and `ETag` |
| 5 | Web | Shows the page; "Anular factura" follows the status and the user's permissions (the API decides) |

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
| TC-PAY-002-03 | A voided invoice | A voided invoice | `GET` it | `200` | `status` `ANULADA`, `balance` 0, `entry.status` `VOIDED`, `reversal` with its `AJ` number, `voidReason`, `voidedBy` | api |
| TC-PAY-002-04 | Not found, tenant isolation, no permission | An invoice of tenant A; a user without `supplier_invoice.read` | `GET` it as a user of B; a random id; `abc`; as the user without the permission | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `supplier_invoice.read` | | api |

### UC-PAY-003: Record a supplier invoice

**Goal:** The accountant records the invoice a supplier issued, and it is in the books, in the stock and in the payables at once.

**Description:** Records a supplier invoice of an `ACTIVO` supplier (BR-PAY-001), directly or billing an `APROBADA` or `FACTURADA_PARCIAL` order of that supplier (BR-PUR-005), with 1 to 50 lines, and in the same transaction: takes the next `CMP` number of the invoice date's year (BR-NUM-002); splits each line's amount into base and IVA when the invoice claims IVA credit (BR-PAY-008); posts its entry `CO` through `ledger.api.Postings` (BR-PAY-012); brings each `INVENTARIO` line's stock in at its base, dated the recording's business date (BR-INV-011); marks the order `FACTURADA_PARCIAL` or `FACTURADA` (BR-PUR-004); and raises the supplier's balance by its total. It is refused for a supplier whose ISR must be withheld (BR-PAY-010), for a duplicate DTE (BR-PAY-002) and above the supplier's credit limit (BR-PAY-003). The invoice needs no approval: it posts at once, as in the prototype.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar factura" on the list, or on an `APROBADA` or `FACTURADA_PARCIAL` order's page (the record page prefilled with the order); fills the page; "Contabilizar"; confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.post`; for the pickers, `supplier.read`, `product.read`, `stock.read`, `account.read` and `dimension.read` (above). An open accounting period for the invoice date. The system roles `SUPPLIERS`, and as the lines need them `INVENTORY` and `VAT_CREDIT`, name an account; a supplier's own payables or IVA credit account stands beside its role's account, so it needs the role named too (BR-SUP-010).

**Postconditions (Success):** An invoice `CONTABILIZADA` with its number, lines, totals, due date and stock date; its entry `POSTED` with origin `PURCHASING`, type `CO`, the document `SUPPLIER_INVOICE` and purpose `MAIN`, the next number of `CO` for the invoice date's year and `reference` the CMP number; a `COMPRA` stock movement per `INVENTARIO` line; the order's status `FACTURADA_PARCIAL` or `FACTURADA` (its `version` one higher); the supplier's `supplier_balance` raised by the total; an `audit_event` `supplier_invoice.record` (INFO) with the number, the supplier's code, the DTE series and number, the invoice date, the total, base and IVA, the number of lines, the codes of the branch, the cost centre, the business line and the project (or `null`), the order's number and its new status (or `null`) and the entry's number (the lines summarised, not copied), and the ledger's `journal_entry.post`.

**Rules:** BR-PAY-001, BR-PAY-002, BR-PAY-003, BR-PAY-007, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-PUR-004, BR-PUR-005, BR-SUP-003, BR-SUP-006, BR-SUP-010, BR-DIM-002, BR-INV-003, BR-INV-009, BR-INV-010, BR-INV-011, BR-TAX-001, BR-TAX-016, BR-COA-007, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-NUM-002, BR-APR-005

**Prototype:** `invoiceWorkspace20` L6049 through `bba20NewSupplierInvoice` L7742-7750 and the guard L6268; `postInvoice20` L6053-6069 through `bba20PostInvoice` L6070 and its wrapper L7759-7766; `bba20ConvertPO` L7755. Deliberate differences: rows of "Prototype parity".

**Lock order:** the order (when billing one) → the supplier `FOR NO KEY UPDATE` → the branch, the cost centre, the business line and the project `FOR SHARE` → the `CMP` counter → `Postings.post` → the stock movements in product id order ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar factura" (`/compras/facturas/nueva`): Proveedor (active suppliers) with its info line (NIT, credit days, limit, IVA regime), Serie, Número and Número de autorización of the DTE, Fecha de la factura (today), Sucursal, Centro de costo (the supplier's suggested one), Línea de negocio and Proyecto (optional, no default), "Crédito fiscal IVA" (on for a `GENERAL_12` supplier, disabled otherwise), "Facturar una OC" (the supplier's open orders, UC-PUR-010), Observaciones, and one line (Tipo, Artículo or Descripción, Cuenta for an asset or an expense with the supplier's debit account as default, Cantidad, Precio unitario (IVA incluido), Importe, Base, IVA); the totals (Base, IVA, Total) and the preview of the entry; clicks "Contabilizar"; the confirmation says the invoice posts at once; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the line rules of BR-PAY-009; the invoice date not after today in Guatemala and not before 2026-01-01) |
| 4 | System | In one transaction: when billing an order, locks it `FOR NO KEY UPDATE`; locks the supplier `FOR NO KEY UPDATE` (`Suppliers.lock`) and checks it is the company's, `ACTIVO` (BR-PAY-001), needs no ISR withholding (BR-PAY-010), and that IVA credit is asked only of a `GENERAL_12` supplier (BR-PAY-008) |
| 5 | System | Reads the branch, the cost centre, the business line and the project `FOR SHARE` (active values of the company); checks each `INVENTARIO` line's product is an active `PRODUCTO` (BR-INV-003, BR-INV-010) and each `ACTIVO_FIJO` or `GASTO` line's account passes BR-PAY-009 (`Accounts`, the system roles, `AccountHolds`); reads the IVA rate of the invoice date (`TaxRates.vatRateBp`, BR-TAX-001) and computes each line's amount, base and IVA and the totals (BR-PAY-008) |
| 6 | System | Sets the due date (the invoice date plus the supplier's credit days, BR-PAY-007) and the stock date (today's business date in Guatemala, BR-INV-011) |
| 7 | System | Billing an order: checks the order is the supplier's, `APROBADA` or `FACTURADA_PARCIAL`, that each line names one of its lines once with the same kind and product (BR-PUR-005), and that each line's quantity is not above its order line's pending quantity, summed from the live invoice lines under the order's lock (BR-PUR-004) |
| 8 | System | Checks no live invoice of the supplier has the DTE series and number (BR-PAY-002); when the supplier's credit limit is above 0, checks its stored balance plus the total is not above it (BR-PAY-003); resolves the accounts of the posting: the `INVENTORY` role's for the inventory lines, the supplier's IVA credit account or else the `VAT_CREDIT` role's (when the IVA is above 0), the supplier's payables account or else the `SUPPLIERS` role's (`SystemAccounts.accountFor`, BR-PAY-012, BR-SUP-006); tests the supplier's own accounts the posting uses, the IVA credit one first, against BR-SUP-010 (`partners.api.SupplierAccounts`) |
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

**E3: A reference cannot be used** (at Steps 4, 5 and 7) `VALIDATION_FAILED` (BR-PAY-009, BR-INV-003, BR-INV-010, BR-PUR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a supplier, branch, cost centre, business line, project, product, account or purchase order of the company: `REFERENCE_NOT_FOUND` on its field; an inactive branch, cost centre, business line, project, product or account: `REFERENCE_INACTIVE`; a product of kind `SERVICIO` (BR-INV-003): `REFERENCE_NOT_ALLOWED` on `lines[n].productId`; an `ACTIVO_FIJO` or `GASTO` line's account that is a grouping account, named by a system role, in the group of the `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` role's account, or a bank account's ledger account: `REFERENCE_NOT_ALLOWED` on `lines[n].accountId`. Billing an order: an order of another supplier: `REFERENCE_NOT_ALLOWED` on `purchaseOrderId`; an `orderLineNo` the order does not have: `REFERENCE_NOT_FOUND` on `lines[n].orderLineNo`; one named twice: `NOT_UNIQUE` on the second; a line whose kind or product differs from its order line's: `NOT_ALLOWED_VALUE` on `lines[n].kind` or `lines[n].productId` with `params.allowed` the order line's |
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
| 1 | System | `vatCredit` is true and the supplier's IVA regime is not `GENERAL_12` (`PEQUENO`, `EXENTO`). Answers `422` with `params.vatRegime`; nothing is saved |
| 2 | Web | The switch is off and disabled for such a supplier |

**E7: Order not open** (at Step 7) `PAY_ORDER_NOT_OPEN` (BR-PUR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `APROBADA` or `FACTURADA_PARCIAL` (a draft, pending, rejected, cancelled or already `FACTURADA`), read under its lock. Answers `409` with `params.status`; nothing is saved |
| 2 | Web | Reloads the supplier's open orders |

**E8: Quantity above the pending** (at Step 7) `PAY_QUANTITY_ABOVE_PENDING` (BR-PUR-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line bills more than its order line's pending quantity (also when another invoice billed it first). Answers `422` with `params.line` (1-based) and `params.pending` (thousandths); nothing is saved |
| 2 | Web | Marks the line and shows the pending quantity |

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
| 1 | System | A role the posting needs (`INVENTORY` for an inventory line, `VAT_CREDIT` for IVA above 0 when the supplier names no IVA account, `SUPPLIERS` when it names no payables account) names no account. Answers `422` with `params.role`; nothing is saved. A supplier that names its own account while the role names none is E16 |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E12: The posting is refused** (at Step 9) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PAY-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for the invoice date (`409`), the period closed (`409`, `year` and `month`), a role's or the supplier's account inactive (`422`, its code), a line whose account requires a cost centre, a business line or a project the invoice does not name (no default is filled in, BR-DIM-002) (`422`, `line`: 1 to n the invoice lines, then the IVA line, then the payables line). Nothing is saved and no number is taken |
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
| 1 | System | The supplier's own IVA credit account (when the IVA is above 0) or payables account is not its role's account or beside it, is named by another system role or held by a bank account, or its role names no account: a supplier saved before BR-SUP-010 may name one. Answers `422` with `params.field` (`vatCreditAccountId` or `payablesAccountId`) and `params.account` (its code); nothing is saved and no number is taken |
| 2 | Web | Says the supplier's account must be corrected on the supplier's page |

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
| 1 | System | A supplier with its own payables or IVA credit account gets the credit, or the IVA debit, on that account instead of the role's, when the account stands beside the role's (BR-SUP-010, else E16); its debit account is only the page's default for an asset or expense line, still under BR-PAY-009. An inventory line always debits the `INVENTORY` role's account (the stock book is its subledger) |

**A4: Kind changed on a line** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Changing a line's kind clears its product, description and account (as the prototype) |

#### API Endpoint

`POST /api/v1/supplier-invoices`: synchronous. **`Idempotency-Key` required** (it posts an entry, moves stock and takes numbers: a retry must not do it twice). Body: `supplierId`, `dteSeries` (1 to 20 of `[A-Za-z0-9-]`, trimmed; compared upper-cased), `dteNumber` (the same), `dteAuthorization` (optional UUID), `invoiceDate`, `branchId`, `costCenterId`, `businessLineId`, `projectId` (each optional), `purchaseOrderId` (optional), `vatCredit` (boolean), `currency` (optional, `GTQ` only), `notes` (optional, up to 500), `lines` (1 to 50, each `{ kind, orderLineNo, productId, description, accountId, quantity, unitPrice }` as E2 says). The lines are numbered by their order in the array.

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

**Error codes:** `VALIDATION_FAILED` (400), `PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_WITHHOLDING_NOT_AVAILABLE` (422), `PAY_VAT_CREDIT_NOT_ALLOWED` (422), `PAY_ORDER_NOT_OPEN` (409), `PAY_QUANTITY_ABOVE_PENDING` (422), `PAY_DUPLICATE_INVOICE` (409), `PAY_CREDIT_LIMIT_EXCEEDED` (422), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `INV_MOVEMENT_BEFORE_LAST` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The test cases of the changes this increment makes to built use cases are written here, under the use case that causes them, so the changed use cases kept their built status while 6c-1 was designed (6c-1 is built since 2026-11-23): UC-PUR-001 and UC-PUR-002 (TC-PAY-003-07), UC-PUR-009 (TC-PAY-003-09), UC-SUP-008 E5 (TC-PAY-003-25, whose test lives in `purchasing`, the module that implements `SupplierHolds`), UC-INV-003 (TC-PAY-003-06, TC-PAY-004-02), UC-INV-007 (TC-PAY-003-27, whose test lives in `reporting`, which serves the book), and the order guard's L1 and L2 (TC-PAY-003-23).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-003-01 | Record a direct invoice with an expense line on screen | The accountant of the first demo company; a seeded active `GENERAL_12` supplier with no withholding; an open period | "Registrar factura"; the supplier, a DTE series and a number unique to the run, the branch; a Gasto line with a description, an expense account, quantity and price; "Contabilizar", confirm | The notice with the CMP number and the entry's number; the invoice's page "Contabilizada" with base, IVA and total | The preview showed the expense, the IVA and the payables lines before posting; the supplier's row in "Cuentas por pagar" shows the total; in `finally` it is voided as the finance manager | e2e |
| TC-PAY-003-02 | Bill part of an order, then the rest, on screen | An order of two lines the spec creates and has approved (UC-PUR-003..007) | From the order's page "Registrar factura": bill half of line 1; then from "Facturar una OC" bill the rest of both lines | The order's page shows "Facturada parcialmente" with the first invoice and the invoiced quantity, then "Facturada" with both | The second invoice's lines came with the pending quantities only; in `finally` both are voided and the order is "Aprobada" again | e2e |
| TC-PAY-003-03 | A direct invoice posts its entry | A `GENERAL_12` supplier with 30 credit days and no own accounts; the system roles named | The sample request | `201`, `Location`, `ETag: "1"` | Number `CMP-<year>-000001` for a new company; `CONTABILIZADA`; `dueDate` the invoice date + 30; `stockDate` today; the entry `CO-<year>-…` `POSTED`, origin `PURCHASING`, `document` `{ SUPPLIER_INVOICE, id, MAIN }`, `reference` the CMP number, dated the invoice date; four lines: 480000 to the `INVENTORY` role's, 100000 to the expense account, 69600 to the `VAT_CREDIT` role's, credit 649600 to the `SUPPLIERS` role's; each line with the branch; `supplier_balance` 649600 | api |
| TC-PAY-003-04 | IVA split per line and rounding | A `GENERAL_12` supplier | Lines of amounts 100, 1 and 99 999 cents with IVA credit; the same without IVA credit | `201` each | With credit: bases 89, 1, 89285 and IVA 11, 0, 10714, totals their sums, `vatRate` 1200; without: bases the amounts, IVA 0, no IVA line in the entry; the stock of an inventory line enters at the base | api |
| TC-PAY-003-05 | The supplier's own accounts | A supplier naming its own payables and IVA credit accounts and a debit account | An invoice with an inventory line and an expense line on another account | `201` | The credit on the supplier's payables account, the IVA on its IVA account; the inventory line on the `INVENTORY` role's account, the expense line on the account sent (the debit account is not forced) | api |
| TC-PAY-003-06 | Stock in, kardex and book | A product with stock at the branch from an `APERTURA` dated last month; an invoice dated yesterday with two lines, one of that product | Record it | `201` | One `COMPRA` movement per inventory line, dated today (not the invoice date), of the quantity and base, `documentType` `SUPPLIER_INVOICE`, `documentNumber` the CMP number; the kardex (UC-INV-003) lists it with that kind and number; the average cost follows BR-INV-001 | api |
| TC-PAY-003-07 | Billing an order changes it | An approved order (lines 12 000 and 1 000 thousandths) | Bill 6 000 of line 1; then 6 000 of line 1 and 1 000 of line 2 | `201` twice | The order `FACTURADA_PARCIAL` (version +1), then `FACTURADA`; UC-PUR-002 answers `invoices` with both and `invoicedQuantity` 12 000 and 1 000; UC-PUR-001 with `status=FACTURADA_PARCIAL` lists it between the two and `status=FACTURADA` after; the audit event names the order and its new status; no separate order event | api |
| TC-PAY-003-08 | Over-billing and lines that do not match | An approved order with line 1 of product P, 12 000 thousandths, 6 000 already invoiced | Bill 6 001 of line 1; line 3 (absent); line 1 twice; line 1 as `GASTO`; line 1 with product Q; a line without `orderLineNo` | `422 PAY_QUANTITY_ABOVE_PENDING` with `line` 1 and `pending` 6 000; `400 VALIDATION_FAILED` with `REFERENCE_NOT_FOUND`, `NOT_UNIQUE`, `NOT_ALLOWED_VALUE` on `kind` and on `productId`, `REQUIRED` | Nothing saved; the order unchanged | api |
| TC-PAY-003-09 | Orders that cannot be billed, and an invoiced order cannot be cancelled | A draft, a pending, a rejected, a cancelled and a `FACTURADA` order of the supplier; an approved order of another supplier; a `FACTURADA_PARCIAL` order | Bill each; then cancel the `FACTURADA_PARCIAL` order with `purchase_order.cancel` (UC-PUR-009) | `409 PAY_ORDER_NOT_OPEN` with `params.status` five times; `400` with `REFERENCE_NOT_ALLOWED` on `purchaseOrderId`; the cancel `409 PUR_ORDER_STATUS_INVALID` with `status` `FACTURADA_PARCIAL` | Nothing saved; the order keeps its status | api |
| TC-PAY-003-10 | Supplier not active | Suppliers `PENDIENTE_VALIDACION`, `INACTIVO`, `BLOQUEADO`; a random id | Record for each | `422 PAY_SUPPLIER_NOT_ACTIVE` with `params.supplier` and `params.status` three times; `400` with `REFERENCE_NOT_FOUND` on `supplierId` | Nothing saved, no number taken | api |
| TC-PAY-003-11 | Supplier whose ISR must be withheld | Suppliers with mode `AUTO`; mode `MANUAL`; mode `NO_APLICA` and regime `OPCIONAL_SIMPLIFICADO`; regime `NO_RESIDENTE`; mode `AUTO` with `isrPaidDirectly` true; regime `UTILIDADES` with `NO_APLICA` | Record for each | `422 PAY_WITHHOLDING_NOT_AVAILABLE` with `mode` and `regime` four times; `201` twice | Nothing saved for the refusals | api |
| TC-PAY-003-12 | IVA credit only for `GENERAL_12` | Suppliers `PEQUENO` and `EXENTO` | `vatCredit` true for each; then false | `422 PAY_VAT_CREDIT_NOT_ALLOWED` with `vatRegime`; then `201` with IVA 0 | | api |
| TC-PAY-003-13 | Duplicate DTE | A live invoice `A1B2-123` of supplier S; a voided invoice `X-9` of S; an invoice `A1B2-123` of another supplier | Record `a1b2` / `123` for S; `X-9` for S again; `A1B2-123` for a third supplier | `409 PAY_DUPLICATE_INVOICE` with `params.invoice`; `201`; `201` | As the owner role, a second live row with the same upper-cased series and number for S is refused by `supplier_invoice_dte_uq` | api |
| TC-PAY-003-14 | Credit limit | A supplier with limit 1 000 000 and balance 900 000; one with limit 0 | 100 000; 100 001; any amount for the second | `201`; `422 PAY_CREDIT_LIMIT_EXCEEDED` with `limit` 1000000, `balance` 1000000, `total` 100001; `201` | The refused one saved nothing | api |
| TC-PAY-003-15 | The posting is refused | A closed period; a month with no period; the `SUPPLIERS` role without an account; the `INVENTORY` role without an account; an expense account that requires a project; an inactive cost centre | An invoice for each | `409 JRN_PERIOD_CLOSED`; `409 JRN_PERIOD_MISSING`; `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `SUPPLIERS`, then `INVENTORY`; `422 JRN_LINE_DIMENSION_REQUIRED` with the line; `400` with `REFERENCE_INACTIVE` on `costCenterId` | No invoice, no entry, no movement, no number taken (the next invoice takes the number the refused one would have) | api |
| TC-PAY-003-16 | Invalid body | none | No lines; 51 lines; an `INVENTARIO` line without product or with an account; a `GASTO` line without description or account; `quantity` 0; `unitPrice` 1 000 000 000 001; `dteSeries` with a space; `dteNumber` of 21; `dteAuthorization` `abc`; `currency` `USD`; `"status": "ANULADA"`; `orderLineNo` on a direct invoice | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there; every error in one answer; nothing saved | api |
| TC-PAY-003-17 | References and the line account | An inactive branch, product and account; a `SERVICIO`; a grouping account; the accounts the system roles name (cash included); an account beside the suppliers' account; a bank account's ledger account (an inactive bank account's too); an ordinary expense account | A line or the header naming each | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE` for the inactive ones; `REFERENCE_NOT_ALLOWED` for the service, the grouping account, the roles' accounts, the sibling and the bank ledger accounts; `201` for the expense account | api |
| TC-PAY-003-18 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one invoice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One invoice, one entry, one stock movement per inventory line, one `CMP` and one `CO` number taken; the balance raised once | api |
| TC-PAY-003-19 | Audit event | none | Record an invoice billing an order | `201` | One `audit_event` `supplier_invoice.record` INFO with `number`, `supplier`, `dteSeries`, `dteNumber`, `invoiceDate`, `total`, `base`, `vat`, `lineCount`, `order` and its new status, `entry` in `after`; no line array; the ledger's `journal_entry.post` | api |
| TC-PAY-003-20 | Tenant isolation and no permission | A supplier, an order and an account of tenant A; the reviewer of purchases (`supplier_invoice.read` only); the finance manager (no `supplier_invoice.post`) | As a user of B naming A's supplier, A's order, A's account; as each of the two | `400` with `REFERENCE_NOT_FOUND` on each field; `403 AUTH_FORBIDDEN` with `supplier_invoice.post` twice | Nothing saved in either tenant | api |
| TC-PAY-003-21 | Concurrency on one supplier and one order | A supplier with limit 1 000 000 and balance 0; an approved order whose line 1 has 6 000 pending and whose line 2 stays pending (so the order stays open) | Two invoices of 600 000 of the supplier at once; two invoices billing the 6 000 of line 1 at once | One `201` and one `422 PAY_CREDIT_LIMIT_EXCEEDED`; one `201` and one `422 PAY_QUANTITY_ABOVE_PENDING` with `pending` 0 (the order is `FACTURADA_PARCIAL`, still open) | The balance 600 000; the order line billed 6 000, never more; no deadlock (the supplier and the order are locked in one order) | api |
| TC-PAY-003-22 | A movement dated in the future refuses today's entry | As the owner role, a movement of product P at the branch dated tomorrow | Record an invoice with an inventory line of P | `409 INV_MOVEMENT_BEFORE_LAST` with `params.product` and `params.lastDate` | Not `500`; nothing saved | api |
| TC-PAY-003-23 | The database keeps the invoice, its entry, its stock and its order together | A recorded invoice billing an order, with an inventory line | As the owner role: an invoice whose totals differ from its lines'; a line whose base breaks the formula with the stored rate, or with IVA on an invoice without credit; an invoice whose entry does not exist, names another document, or is `VOIDED` while the invoice is `CONTABILIZADA`; the entry voided alone by SQL; an entry inserted naming the invoice; a change of the total, the supplier or a line; a delete; a `COMPRA` movement of another quantity or date, a second one, an `ANULACION_COMPRA` for a live invoice; an `ANULACION_COMPRA` of its invoice after a movement of another document (the stock after it would differ from the stock before the purchase), and after a later live invoice of the product; an `ANULACION_COMPRA` of its invoice after a later invoice whose stock is all undone (the trigger lets it through and the stock check refuses it at commit, the invoice being live: BR-INV-012 as revised); an invoice naming the order of another supplier (L1 of the review of 6c-1, BR-PUR-005); the order set back to `APROBADA` while billed, or a line billed above its quantity; an order with an invoice set to `CANCELADA`; an order set to `RECHAZADA` at `PENDIENTE_AUTORIZACION` by the round's validator (L1); an order above 500 000 cents set to `PENDIENTE_REVISION` with no quote reference (L2) | The database refuses each at commit or at once | The deferred checks (the invoice's, the journal's, the stock's, the order's) and the guards name the failure; no update or delete grant for the application role on the invoice lines | api |
| TC-PAY-003-24 | The supplier's balance matches its invoices | Three suppliers | Record five invoices across them (two in one request burst), void two, record one more | Each `201` or `200` | `supplier_balance` of each equals the sum of its live invoices' totals after each step; `supplier_balance_drift()` returns nothing; the application role cannot update the row | api |
| TC-PAY-003-25 | A supplier with a balance cannot be stopped (UC-SUP-008 E5) | A supplier with one invoice of 649 600 | The logistics manager deactivates it, then blocks it; the invoice is voided; deactivates it again; then, for another supplier, an invoice and a deactivation at once | `409 SUP_HAS_BALANCE` with `params.balance` 649600 twice; after the void `200` `INACTIVO`; at once: either the invoice and then `409 SUP_HAS_BALANCE`, or the deactivation and then `422 PAY_SUPPLIER_NOT_ACTIVE` | No `audit_event` for the refusals; the answer comes through `partners.api.SupplierHolds` | api |
| TC-PAY-003-26 | Dates and numbers | The test clock moved to 2027-01-05; the periods of 2026 and 2027 open; a supplier with 0 credit days; one with 45 | An invoice dated 2026-12-31; dated today for each supplier; dated 2027-01-06; dated 2025-12-31 | `201` with `CMP-2026-…` and its entry in the 2026 `CO` series dated 2026-12-31, its stock dated 2027-01-05; `dueDate` the invoice date, then the date + 45; `400` with `OUT_OF_RANGE` on `invoiceDate` (`max` 2027-01-05, then `min` 2026-01-01) | The late invoice's entry is in December 2026, its stock in January 2027 (BR-INV-011); the 2027 invoices take `CMP-2027-000001` onwards | api |
| TC-PAY-003-27 | The inventory book counts purchases at their stock date (UC-INV-007) | A product with stock at the branch from an `APERTURA` dated last month; an invoice dated yesterday with an inventory line of it, recorded today; then voided | `GET /inventory-book` at yesterday and at today, before and after the void | `200` each | Before the void: at yesterday the old balance, at today the new one (quantity and value with the purchase's base); after the void, at today the old balance again; `totalValue` follows | api |
| TC-PAY-003-28 | The invoice's business line and project reach its entry | An expense account that requires a business line and a project (BR-JRN-013) | An invoice on it without either; with the business line only; with both | `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 and `dimension` `BUSINESS_LINE`, then `PROJECT`; `201` | Every entry line carries both, as the branch; the answer names them; the audit event's `after` has their codes | api |
| TC-PAY-003-29 | An inactive business line or project | An inactive business line and an inactive project | An invoice naming both | `400 VALIDATION_FAILED` with `REFERENCE_INACTIVE` on `businessLineId` and `projectId` | Nothing saved | api |
| TC-PAY-003-30 | Another tenant's business line or project | A business line and a project of tenant A | As a user of B naming A's project; A's business line; `businessLineId` `abc` | `400` with `REFERENCE_NOT_FOUND` on `projectId`, then on `businessLineId`; `INVALID_FORMAT` | Nothing saved in either tenant | api |
| TC-PAY-003-31 | The supplier's own accounts stand beside their role's (BR-SUP-010) | The company of UC-PAY (roles named); bank accounts on 112020106 (active) and 112020107 (closed), in the IVA credit group; as the owner role, suppliers with payables 612010109; with IVA 112020106; with IVA 112020104 named by the role `ISR_WITHHELD`; with IVA 112020106 for an invoice without IVA credit; with payables 211010104 while `SUPPLIERS` names nothing, then with it named | Request a supplier (UC-SUP-003) with IVA 112020106, then 112020107; record an invoice with an inventory line for each supplier | `400` with `REFERENCE_NOT_ALLOWED` on `vatCreditAccountId` twice; `422 PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` with `field` and `account` (`payablesAccountId` 612010109; `vatCreditAccountId` 112020106, the IVA tested first; `vatCreditAccountId` 112020104; `payablesAccountId` 211010104); `201` without IVA credit; `201` once the role is named | Nothing saved and no number taken by a refusal | api |

### UC-PAY-004: Void a supplier invoice

**Goal:** A person other than the one who records invoices cancels one recorded by mistake, without erasing it.

**Description:** Voids a `CONTABILIZADA` invoice with a reason, while nothing is paid on it and, for each of its inventory lines, no movement of another document followed its stock entry, a later supplier invoice whose stock there is all undone aside (BR-PAY-011, BR-INV-012). In one transaction: reverses its entry through `ledger.api.Postings.voidFor` (BR-JRN-014), dated like the entry, so a closed period refuses the void (BR-JRN-005); takes its stock out with `ANULACION_COMPRA` movements of exactly the quantity and value it put in, dated the void's business date (BR-INV-012, BR-INV-009); gives the order it bills its quantities back, so the order becomes `FACTURADA_PARCIAL` or `APROBADA` (BR-PUR-004); lowers the supplier's balance by its total. The invoice stays listed as `ANULADA` with its number (BR-NUM-002); its DTE can be recorded again (BR-PAY-002).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular factura" on the invoice's page, writes the reason and confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.void`. The invoice is `CONTABILIZADA`, unpaid, and its stock not moved since. The period of its date is open.

**Postconditions (Success):** The invoice `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `AJ` (UC-JRN-004's postconditions); an `ANULACION_COMPRA` movement per inventory line; the order's status back (its `version` one higher); `supplier_balance` lowered by the total; an `audit_event` `supplier_invoice.void` (INFO) with the number, the reason, the reversal's number and the order's new status, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-PAY-011, BR-PUR-004, BR-INV-009, BR-INV-012, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005

**Prototype:** none: the prototype voids no purchase document (inventory section 8). The sale's void (`anularVenta` L1018) is its one document that reverses its entries.

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order (when it bills one) → the supplier → `Postings.voidFor` → the stock exits in product id order ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular factura"; the dialog names the invoice and its entry, says the entry will be reversed, the stock taken out and the order's quantities given back, and that the invoice stays visible as annulled; asks for the reason (required, up to 500 characters). The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the invoice `FOR NO KEY UPDATE` where the id matches; checks it is `CONTABILIZADA`, then the version, then that its balance equals its total; when it bills an order, locks the order; locks the supplier (`Suppliers.lock`); reverses the entry through `Postings.voidFor(SUPPLIER_INVOICE, id, reason)` (the period shared and open, the next `AJ` number, the reversal on the entry's date, UC-JRN-004 step 5); takes the stock out through `StockEntries.purchaseVoid`, which locks the products in id order, checks for each product that no movement of another document follows the invoice's first `COMPRA` movement at the branch (a movement of a supplier invoice with as many `ANULACION_COMPRA` as `COMPRA` movements of the product at the branch does not count), and inserts, in the reverse order of the entries, an `ANULACION_COMPRA` per inventory line dated today's business date with the quantity and value of its `COMPRA`; sets the invoice `ANULADA` with the reason, who and when, raising its version (the balance trigger lowers `supplier_balance`); sets the order's status from the new sums (`FACTURADA_PARCIAL` when some quantity is still billed, else `APROBADA`); inserts the `audit_event` |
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
| 1 | System | The invoice is `ANULADA`, also when two voids run at once and the other got there first. Answers `409` with `params.status`; nothing changes |

**E4: Paid** (at Step 4) [api] `PAY_INVOICE_PAID` (BR-PAY-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its balance is below its total: a payment applies to it. Answers `409` with `params.balance` and `params.total`; nothing changes. Not reachable until payments exist (increment 6c-2, which adds its test case) |

**E5: Its stock has moved since** (at Step 4) `PAY_STOCK_MOVED` (BR-PAY-011, BR-INV-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | For an inventory line, a movement of another document (a transfer, a later purchase still recorded, an opening) follows the invoice's stock entry of that product at the branch. A later supplier invoice whose stock of the product at the branch is all taken out (voided first) does not count (BR-INV-012 as revised by the user on 2026-11-23). Answers `409` with `params.line` (1-based, the first such line) and `params.product` (code); nothing changes |
| 2 | Web | Says the product has moved since the invoice was recorded (a later purchase still recorded, a transfer or another movement), so the invoice cannot be voided; a later purchase can be voided first; otherwise a correction waits for the adjustments of increment 6 or a supplier credit note |

**E6: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005, BR-PAY-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the invoice's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken |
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

**Sample Response** `200`, `ETag: "2"`: the invoice with `"status": "ANULADA"`, `balance` 0, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED` and `reversal` `{ "number": "AJ-2026-000007" }`.

**Error codes:** `PAY_INVOICE_STATUS_INVALID` (409), `PAY_INVOICE_PAID` (409), `PAY_STOCK_MOVED` (409), `JRN_PERIOD_CLOSED` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-004-01 | Void on screen | An invoice the spec records as the accountant billing all of an approved order, with an inventory line; the finance manager | "Anular factura", a reason, confirm | The notice; the page reads "Anulada" with the reason and the reversal's number | The order's page reads "Aprobada" again; the product's stock is back; the accountant sees no "Anular factura" | e2e |
| TC-PAY-004-02 | Void reverses everything | An order of two lines billed by two invoices (the order `FACTURADA`), the second with an inventory line | Void the second, then the first | `200`, `ETag: "2"` each | The second's entry `VOIDED` with a reversal `AJ` on its date whose lines mirror it; an `ANULACION_COMPRA` dated today of the `COMPRA`'s quantity and value, shown in the kardex (UC-INV-003) with the CMP number (the book is TC-PAY-003-27); the stock and value at the branch as before the invoice; the order `FACTURADA_PARCIAL`, then `APROBADA`; `supplier_balance` down by each total; `invoicedQuantity` back to 0 (UC-PUR-002) | api |
| TC-PAY-004-03 | Two lines of one product | An invoice with two lines of product P at its branch (quantities 2 000 and 3 000 at different prices) | Void it | `200` | Two `ANULACION_COMPRA` movements, the line entered last taken out first, each of its own `COMPRA`'s quantity and value; P's stock and value as before the invoice | api |
| TC-PAY-004-04 | Its stock has moved since | An invoice with lines of P and Q; then a transfer of P out of the branch, authorised | Void it; then void another invoice of Q whose movement is still the last | `409 PAY_STOCK_MOVED` with `line` 1 and `product` P's code; `200` | Nothing changed by the refusal: entry `POSTED`, no movement, balance and order as they were | api |
| TC-PAY-004-05 | Closed period, already voided, two at once | An invoice in a closed period; a voided invoice; an invoice voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (no number taken); `409 PAY_INVOICE_STATUS_INVALID` with `status` `ANULADA`; one `200` and one `409 PAY_INVOICE_STATUS_INVALID` or `412` | One reversal and one set of stock exits only | api |
| TC-PAY-004-06 | Body and versions | An invoice at version 1 | No reason; `"   "`; 501 characters; an extra field; `If-Match: "2"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Invoice unchanged | api |
| TC-PAY-004-07 | Audit event | An invoice billing an order | Void it | `200` | One `audit_event` `supplier_invoice.void` INFO with `number`, the reason, the reversal's number and the order's new status; `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-PAY-004-08 | Tenant isolation and no permission | An invoice of tenant A | `POST` as a user of B with `supplier_invoice.void`; as the accountant (`supplier_invoice.post` only) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `supplier_invoice.void` | Nothing changes | api |
| TC-PAY-004-09 | A void and a transfer of its product at once | An invoice with an inventory line of P; a pending transfer of P out of the branch | The void and the transfer's authorisation together | Either the void and then the transfer (from the stock before the invoice, or `INV_INSUFFICIENT_STOCK`), or the transfer and then `409 PAY_STOCK_MOVED` | No deadlock; never both a stock exit of the invoice and a later transfer movement before it | api |
| TC-PAY-004-10 | A voided DTE is recorded again; an expense invoice | A direct invoice of one expense line, voided | Record its series and number again (UC-PAY-003) | `201` | The void moved no stock and changed no order (A2); the new invoice has a new number; the voided one keeps its own | api |
| TC-PAY-004-11 | A later purchase undone first no longer blocks | Invoices A (1 000 of P) and then B (2 000 of P) at one branch; later A2 (1 000 of P), B2 (2 000 of P) voided, then a transfer of 500 of P out of the branch, authorised; an invoice A3 of product Q followed by an opening of Q (owner) dated today | Void A while B is recorded; void B, then A; void A2; void A3 | `409 PAY_STOCK_MOVED` with `line` 1; `200` twice; `409 PAY_STOCK_MOVED`; `409 PAY_STOCK_MOVED` (an opening still blocks, never a `500`) | No exit written by a refusal; after both voids P's stock and value at the branch are 0 and A has its `COMPRA` and `ANULACION_COMPRA`; A2 stays `CONTABILIZADA` | api |

### UC-PAY-005: See the payables aged by supplier

**Goal:** The treasurer, the finance manager or the accountant sees what the company owes each supplier at a date and how overdue it is.

**Description:** For a date `asOf` (today in Guatemala by default, never after today), one row per supplier with an open balance: the total and its split by days past due (current, not yet due; 1-30; 31-60; 61-90; over 90) (BR-PAY-007), and a totals row. At `asOf`, an invoice counts when it is dated on or before `asOf` and not voided on or before `asOf` (the void's business date), with its balance at that date: its total minus the payments posted on or before it (none until 6c-2, so its total). The screen "Cuentas por pagar" shows the tiles of the buckets and the table; a supplier's row opens its open invoices (UC-PAY-001 with `supplierId` and `open=true`).

| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens Compras, Cuentas por pagar; changes the date or the supplier filter |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-PAY-007, BR-APR-005

**Prototype:** `apView` L3792-3795 with `dueInfo` L3791 (bound at L5843). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cuentas por pagar"; the date is today |
| 2 | Web | Sends `GET /api/v1/payables` |
| 3 | System | Validates the parameters; reads under RLS the invoices that count at `asOf`, ages each by `asOf − dueDate` in days (0 or less: current), sums by supplier and bucket, keeps the suppliers with a balance above 0, orders them, one page plus one row, the count and the totals of all rows |
| 4 | System | Answers `200` with the rows, `totals`, `asOf` and `page` |
| 5 | Web | Shows the tiles (Total por pagar, Corriente, 1–30, 31–60, 61–90, Más de 90) and the table (Proveedor with its code, NIT, Facturas, Saldo, Corriente, 1–30, 31–60, 61–90, Más de 90) with the totals row; an empty answer shows "Sin saldos por pagar"; "Imprimir" (A3) |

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

`GET /api/v1/payables`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `asOf` (default today in Guatemala, not after it), `supplierId`. Sortable fields: `total`, `name` (the supplier's legal name); default `-total` (balance descending, then the supplier's code, then its id). Item: `supplier` `{ id, code, legalName, nit, status }`, `invoiceCount`, `total`, `current`, `due1To30`, `due31To60`, `due61To90`, `dueOver90` (cents). `totals` carries the same sums over all rows (not only the page). The rows are aggregated from `supplier_invoice` by the supplier: the tenant's invoices are read (the clause "not voided on or before `asOf`" keeps the voided ones in play), 1.5 ms at 5 000 invoices a tenant (db-reviewer 2026-11-23); one supplier through `supplier_invoice_supplier_idx`. The supplier's stored `supplier_balance` is today's total, used by UC-PAY-003 and UC-SUP-008, not by this report, whose buckets follow `asOf`.

**Counts:** `page.total` is a COUNT of the suppliers with a balance in the same aggregate, and `totals` a SQL SUM over all of them (justified: hundreds of suppliers, a few thousand invoices a year, read when a person opens the screen; a stored figure per bucket cannot follow `asOf`). Plans in the migration `pay_supplier_invoice`.

**Sample Response** `200`

```json
{ "asOf": "2026-11-23",
  "items": [ { "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "invoiceCount": 3, "total": 1249600, "current": 649600, "due1To30": 600000, "due31To60": 0, "due61To90": 0, "dueOver90": 0 } ],
  "totals": { "invoiceCount": 3, "total": 1249600, "current": 649600, "due1To30": 600000, "due31To60": 0, "due61To90": 0, "dueOver90": 0 },
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-005-01 | Payables on screen | An invoice the spec records as the accountant for a supplier of the first demo company | The treasurer (`tesoreria@example.test`) opens "Cuentas por pagar" | The supplier's row with the invoice under "Corriente"; the tiles and the totals row | A row opens "Facturas de proveedor" filtered by the supplier and "Con saldo" | e2e |
| TC-PAY-005-02 | Buckets at their limits | One supplier with invoices whose due dates are `asOf`, and 1, 30, 31, 60, 61, 90 and 91 days before it; a supplier with 0 credit days invoiced today | `GET /payables?asOf=…` | Current: the one due on `asOf` and the 0-day one; 1-30: 1 and 30; 31-60: 31 and 60; 61-90: 61 and 90; over 90: 91 | `total` is the sum of the buckets; `invoiceCount` 8 for the first supplier | api |
| TC-PAY-005-03 | A past date | Invoices dated before and after a date D; one voided before D; one voided after D | `asOf=D` | Only those dated on or before D; the one voided after D counts, the one voided before does not | Aged against D | api |
| TC-PAY-005-04 | Order, sort and totals | Three suppliers with balances 300, 500 and 500 (codes 2 and 1 for the 500s); a supplier whose only invoice is voided | none; `sort=name`; `sort=-name`; `sort=nit`; `size=1` | 500 (code 1), 500 (code 2), 300; names ascending, descending; `400 SORT_FIELD_INVALID` with `allowed`; one row with `hasNext` true | The voided-only supplier is absent; `totals` over all three with `size=1`; `page.total` 3 | api |
| TC-PAY-005-05 | Invalid parameters | none | `asOf` tomorrow; `asOf=23/11/2026`; `supplierId=abc`; `size=201`; `foo=1` | `400 QUERY_PARAM_INVALID` four times with `params.param`, `400 PAGE_SIZE_INVALID` | | api |
| TC-PAY-005-06 | Tenant isolation and no permission | Invoices in tenants A and B; the reviewer of purchases (no `payment.read`) | `GET` as a user of B; with A's supplier as `supplierId`; as the reviewer | Only B's; none; `403 AUTH_FORBIDDEN` with `params.permission` `payment.read` | `totals` count B's only | api |
| TC-PAY-005-07 | Print | As TC-PAY-005-01 | The treasurer presses "Imprimir" | The print dialog is asked for, with the paper heading ("Cuentas por pagar", the date) and the rows on the print layout | The filters and the button are not printed | e2e |

---

## Payments (increment 6c-2)

Listed with the 6c list the user approved on 2026-11-23 (the proposal's 6c-2 part) and designed with increment 6c-2, not here: no section, no endpoint and no rule link until then, so the endpoints and permissions below are the proposal's, to be confirmed then. The fork decided: payments are prepared and then approved (`payment.prepare`, `payment.approve`).

| UC | What (from the proposal) |
|---|---|
| UC-PAY-006 | List payments (`payment.read`) |
| UC-PAY-007 | See a payment (`payment.read`) |
| UC-PAY-008 | Prepare a payment: one supplier, one or more open invoices with amounts (partial allowed), a bank account, the method and the reference (`payment.prepare`) |
| UC-PAY-009 | Approve a prepared payment, which posts it (series `EG`), or reject it (`payment.approve`) |
| UC-PAY-010 | Void a posted payment, which restores the balances (a new `payment.void`) |

They make `PAY_INVOICE_PAID` (UC-PAY-004 E4) reachable, lower `supplier_balance`, and give UC-PAY-005 the payments posted on or before `asOf`.

---

## Implementation Status

Designed 2026-11-23 (roadmap increment 6c-1, approved by the user: "Approved, yes write c-16, continue"); the business line and the project of the header added by the user the same day. Backend built 2026-11-23: in `purchasing` the package `pay` (`SupplierInvoiceController`, `SupplierInvoiceService`, `PayablesService`, `SupplierBalances` with `SupplierInvoiceHolds`, `PayCodes`) and the migration `V20261123140200__pay_supplier_invoice` (the three tables, the guard rewrite of `purchase_order` with L1 and L2, the deferred checks, the definer trigger of `supplier_balance` and `supplier_balance_drift()`); in `ledger` the migration `V20261123140000__jrn_purchase_types`, `ledger.api.SystemAccounts` and `Postings.lines`; in `inventory` the migration `V20261123140100__inv_purchase_kinds` and `inventory.api.StockEntries`; in `partners` `Suppliers.lock` and the interface `SupplierHolds`; in `tax` the first code, `tax.api.TaxRates`; in `numbering` the series `CO`; the grants of `PERMISSIONS.md` in `db/seeds/020_demo_profiles.sql`; the `api` tests `SupplierInvoiceRecordApiTest`, `SupplierInvoiceVoidApiTest`, `SupplierInvoiceReadApiTest`, `SupplierInvoiceDatabaseApiTest` (purchasing) and `PurchaseBookApiTest` (reporting, TC-PAY-003-27).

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
- L2 (the void's "nothing paid" placeholder) stays for 6c-2.

Parity round of 2026-11-23 (`parity-6c1`, the user's "all of it now"), web: a new direct line's quantity starts at 1 (P2, `newLine20` L6036); the record page's lines table fits the content column at 1280 px (its minimum width 60rem, the columns rebalanced, long headers wrapping) and scrolls inside its frame below it, and the IVA credit switch keeps its state word near its label (a 14rem cell); "Cuentas por pagar" prints (A3, TC-PAY-005-07) with a local print header (`purchasing/src/shared/print-header.ts`, the third copy of the reports' and the inventory's: the next screen that prints promotes it to `@bba/ui`), loading every row of the cut first; the supplier's page lists the supplier's invoices through UC-PAY-001 (UC-SUP-002, revised). P3, P4, P5, P7, P8 and P9 are recorded as deliberate in "Prototype parity".

| UC | Status |
|---|---|
| UC-PAY-001 | Implemented (backend and web) |
| UC-PAY-002 | Implemented (backend and web) |
| UC-PAY-003 | Implemented (backend and web); quantity 1 by default and the lines table's widths revised 2026-11-23 |
| UC-PAY-004 | Implemented (backend and web) |
| UC-PAY-005 | Implemented (backend and web); print (A3, TC-PAY-005-07) added 2026-11-23 |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-PAY-001..005 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-PAY-001..005 |
| `CSRF_TOKEN_INVALID` | 403 | UC-PAY-003, UC-PAY-004 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-PAY-003 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-PAY-003 |
| `INV_MOVEMENT_BEFORE_LAST` | 409 | UC-PAY-003, UC-PAY-004 |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-PAY-003 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-PAY-003 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-PAY-003 |
| `JRN_PERIOD_CLOSED` | 409 | UC-PAY-003, UC-PAY-004 |
| `JRN_PERIOD_MISSING` | 409 | UC-PAY-003 |
| `PAGE_SIZE_INVALID` | 400 | UC-PAY-001, UC-PAY-005 |
| `PAY_CREDIT_LIMIT_EXCEEDED` | 422 | UC-PAY-003 |
| `PAY_DUPLICATE_INVOICE` | 409 | UC-PAY-003 |
| `PAY_INVOICE_PAID` | 409 | UC-PAY-004 |
| `PAY_INVOICE_STATUS_INVALID` | 409 | UC-PAY-004 |
| `PAY_ORDER_NOT_OPEN` | 409 | UC-PAY-003 |
| `PAY_QUANTITY_ABOVE_PENDING` | 422 | UC-PAY-003 |
| `PAY_STOCK_MOVED` | 409 | UC-PAY-004 |
| `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` | 422 | UC-PAY-003 |
| `PAY_SUPPLIER_NOT_ACTIVE` | 422 | UC-PAY-003 |
| `PAY_SYSTEM_ACCOUNT_MISSING` | 422 | UC-PAY-003 |
| `PAY_VAT_CREDIT_NOT_ALLOWED` | 422 | UC-PAY-003 |
| `PAY_WITHHOLDING_NOT_AVAILABLE` | 422 | UC-PAY-003 |
| `QUERY_PARAM_INVALID` | 400 | UC-PAY-001, UC-PAY-005 |
| `RESOURCE_NOT_FOUND` | 404 | UC-PAY-002, UC-PAY-004 |
| `SERVICE_UNAVAILABLE` | 503 | UC-PAY-003, UC-PAY-004 |
| `SORT_FIELD_INVALID` | 400 | UC-PAY-001, UC-PAY-005 |
| `VALIDATION_FAILED` | 400 | UC-PAY-003, UC-PAY-004 |
| `VERSION_CONFLICT` | 412 | UC-PAY-004 |
| `VERSION_REQUIRED` | 428 | UC-PAY-004 |

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added: an order of another supplier is `REFERENCE_NOT_ALLOWED` on `purchaseOrderId`, an order line named twice `NOT_UNIQUE`, a line that does not match its order line `NOT_ALLOWED_VALUE`.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `supplier_invoice.read` | UC-PAY-001, UC-PAY-002 | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `supplier_invoice.post` | UC-PAY-003 (and UC-PUR-010) | `ADMIN`, `CONTADOR` |
| `supplier_invoice.void` | UC-PAY-004 | `ADMIN`, `FIN_GER` |
| `payment.read` | UC-PAY-005 | `ADMIN`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `CONTADOR` |

`supplier_invoice.review` and `supplier_invoice.approve` are not used: an invoice posts at once (`PERMISSIONS.md`).

Audit actions written by this module for invoices: `supplier_invoice.record`, `supplier_invoice.void` (INFO), entity type `supplier_invoice`. Lines are summarised (totals, number of lines), never copied whole; the order's change of status is part of the invoice's event. The ledger writes `journal_entry.post` and `journal_entry.void` for the entries (UC-JRN).
