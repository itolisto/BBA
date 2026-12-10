# UseCase-INT

## Module Overview

The integrations with SAT, the FEL certifier and Banguat. Written so far: the **import of the DTEs the company received** (increment 10b, designed 2026-11-27, built 2026-11-27/28, backend and web). The accountant downloads from SAT's portal the query "DTE recibidos" (the electronic invoices issued to the company's NIT) as a CSV file and imports it; the system keeps the file's rows as a batch, analyses each row against the company's data (the supplier by its NIT, whether the invoice is already recorded, the DTE's state in SAT and its type, currency and IDP, the supplier's open purchase orders), and the accountant records each row as a **regular supplier invoice** of `purchasing` (UC-PAY-003, unchanged): one at a time through the invoice form prefilled from the row, or the ready ones in bulk as one-line expense invoices. A row that is not the company's purchase is discarded with a reason. Backend module `integrations`, package `com.bbacore.integrations.dte`; web area `integrations` ("Integraciones"), routes under `/integraciones/dte-recibidos`.

Written 2026-11-27 (increment 10b, the user's approved list of that day: UC-INT-001..006, the module, the area and the route, the permissions, the row analysis and its states, "ready" for bulk, the re-analysis, the CSV read by header name). The design choices beyond that list are marked **Claude's choice** where they are made, and listed for the user's review in the report of the design.

**The path is purchasing's, not the prototype's.** The prototype's "Partidas Masivas · SAT/FEL" posted a raw journal entry of type PM per DTE, with no payable, no stock and no order billed, and identified a DTE by NIT and document text only (`Prototype parity`). Here every recorded row is a supplier invoice `CMP` with its entry `CO`, its payable, its IVA credit by the supplier's regime and, through the form, its order billed and its stock in (BR-INT-005). `integrations` may depend on `purchasing` (`backend/CLAUDE.md`, "Modules"); the reverse never: purchasing does not know a row exists.

**How the file travels** (the pattern of UC-TRE-009, which the user named for 10b). The browser reads the CSV file, finds its header row and its columns **by header name**, with aliases, never by position (below), converts each row (dates ISO, amounts as integer cents built from the decimal text, never through a floating-point number, the SAT state and the DTE type as codes), shows a preview of every row with its errors, and sends the rows as JSON. A request holds at most 2 000 rows, and the web refuses a file whose request would pass 960 000 bytes (a row at the field maximums with an accented name is about 650 bytes; a typical one about 250), with the advice to split the SAT query by dates. The server never parses the file and does not keep it: its name, its SHA-256 (computed by the browser, informational) and its counts go into the batch and the audit event. XLSX and the per-DTE XML are later (`Prototype parity`).

**The SAT export's column names are not known yet**: the user has no sample of the "DTE recibidos" export (backlog item B-004, `docs/backlog.md`: obtain a real export, redacted, and confirm the aliases below against it; the reader was built on them first, `DTE_HEADER_ALIASES`, "Implementation Status"). The reader is written so that only the alias table changes:

| Field | Header aliases (compared without accents, case or surrounding spaces) | Required |
|---|---|---|
| `issuerNit` | "NIT emisor", "NIT del emisor", "NIT proveedor", "NIT" | yes |
| `issuerName` | "Nombre emisor", "Nombre del emisor", "Razón social", "Proveedor" | yes |
| `dteType` | "Tipo de DTE", "Tipo DTE", "Tipo de documento", "Tipo" | yes |
| `series` | "Serie", "Serie DTE", "Serie del DTE" | yes |
| `number` | "Número DTE", "Número del DTE", "Número de documento", "Número", "No. DTE" | yes |
| `authorization` | "Número de autorización", "Autorización", "UUID" | no |
| `issueDate` | "Fecha emisión", "Fecha de emisión", "Fecha" | yes |
| `satStatus` | "Estado", "Vigencia", "Estado del DTE" | yes |
| `currency` | "Moneda" | no (absent: `GTQ`) |
| `total` | "Total", "Monto", "Gran total", "Total DTE" | yes |
| `vat` | "IVA", "Monto IVA" | no |
| `idp` | "IDP", "Petróleo", "Impuesto petróleo" | no |

The header row is the first row, among the first 30, that names an `issuerNit` alias and a `total` alias (the prototype looked for "nit"/"emisor" and "iva"/"moneda" in the first 30 rows). A column found twice, or a required one missing, stops the preview with the names it found. Values: the DTE type by its SAT code (`FACT`, any case) or its Spanish name ("Factura", "Factura cambiaria", "Factura pequeño contribuyente", "Nota de crédito", "Nota de débito", and since the 10b fix round "Factura especial" `FESP`, "Recibo por donación" `RDON`, "Recibo" `RECI`, "Nota de abono" `NABN`; the names to confirm against the real export, the backlog item); any other name kept as its letters without accents, upper-cased and cut at 10 ("Factura de exportación" → `FACTURADEE`), so the API stores it (`^[A-Z]{2,10}$`) and the analysis shows it as `TYPE_NOT_SUPPORTED`; a fallback that would equal one of those codes, or a text with fewer than two letters, is a row error instead; the state "Vigente" → `VIGENTE`, "Anulado"/"Anulada" → `ANULADO`, anything else a row error; dates `DD/MM/YYYY`, `YYYY-MM-DD` or a timestamp, of which the date part is kept; amounts with `.` as the decimal separator by default (`,` selectable in the dialog), thousands separators and a leading "Q" ignored. A row the reader cannot convert (no NIT, no total, a date it cannot read) is marked in the preview and left out; how many were left out is sent (`omittedRows`) and kept on the batch.

**Synchronous.** The import, the analysis and the records answer in the request, as the bank statement import does (UC-TRE-009, architecture §6.5 since 10a): a batch is bounded (2 000 rows) and a bulk record by 50 rows. As section 9 of `API_CONVENTIONS.md` and §3.4 and §6.5 of the architecture say since 10b (a bounded import answered in the request, not an async job).

Not written yet, with where each belongs:

- Credit and debit notes received (`NCRE`, `NDEB`): listed as not supported until the notes of increment 7c (BR-INT-004); a note's row is discarded or waits.
- Fuel invoices with IDP: an exception until the accountant answers a-13 (BR-TAX-024); IDP rates are not recorded.
- Foreign-currency DTEs: an exception until increment 10 (the exchange rate, BR-INT-003).
- The XLSX export and the per-DTE XML (with its lines): a later increment of UC-INT, once a real export is seen.
- Whether the receiver's NIT is the company's: the company profile (UC-ORG) is not written, so the company's NIT is not on record; the SAT query is the company's own, so every row is taken as received by it. To add with UC-ORG.
- The Libro de Compras is UC-REP-001 (slice 11a-1, built 2026-11-30); its comparison with the DTEs received: a later reporting slice (`UseCase-REP.md`, "Not written yet").

## Entities

| Table | Scope | Holds |
|---|---|---|
| `dte_import_batch` | tenant, RLS (owner `integrations`) | One import of a SAT file of received DTEs: `source` (`CSV`, by a check), `file_name` (1 to 200), `file_sha256` (null or 64 lower-case hex), `row_count` (the rows stored, 0 to 2 000), `skipped_count` (rows of the file already imported, in an earlier batch or earlier in the file, BR-INT-007), `omitted_count` (rows the web left out, 0 or more, informational), `annulled_count` (rows of earlier batches this import found annulled in SAT, BR-INT-007), `date_from`, `date_to` (the first and last `issue_date` of its stored rows; null when it stored none), `total` (cents, the sum of its rows' totals); standard columns. `version` is raised by every change of one of its rows (a record, a discard, a SAT annulment found by a later import), so an action on the batch sees its rows as the user saw them. Written once with its rows, then only its `version`, `updated_at` and `updated_by` change |
| `dte_import_row` | tenant, RLS (owner `integrations`) | One DTE of a batch, as the file gave it: `batch_id` (a composite foreign key to `dte_import_batch`), `position` (1 to 2 000, its order in the request), `issuer_nit` (normalised as BR-SUP-007: digits with an optional final `K`, without leading zeros), `issuer_name` (1 to 200), `dte_type` (2 to 10 of `[A-Z]`), `series`, `number` (each 1 to 20 of `[A-Za-z0-9-]`, as BR-PAY-009 asks of an invoice), `series_key`, `number_key` (stored generated columns, the two upper-cased, as `supplier_invoice`'s), `authorization` (nullable `uuid`), `issue_date` (2026-01-01 or later), `sat_status` (`VIGENTE`, `ANULADO`), `sat_status_changed_at` (set when a later import found it annulled), `currency` (3 upper-case letters), `total` (cents, 1 to 1 000 000 000 000), `vat`, `idp` (cents, null when the file has no such column, 0 to `total`), `status` (`PENDIENTE`, `REGISTRADA`, `DESCARTADA`: what was done with it; the state the screens show is the analysis', below), `invoice_id` (nullable, a composite foreign key to `supplier_invoice`), `recorded_at`, `recorded_by`, `discard_reason` (1 to 500), `discarded_at`, `discarded_by`; standard columns |

**The row's analysis is computed, never stored** (Claude's choice, for the user's approved "re-run when a batch is opened or before recording"): a read cannot write, and a stored state would be stale the moment a supplier is approved or an invoice recorded by hand. UC-INT-003 analyses the whole batch on each read (at most 2 000 rows, a handful of set queries, below), and UC-INT-004 and UC-INT-005 analyse their rows again under the row's lock before recording. What is stored is only what the user did: `REGISTRADA` with the invoice, `DESCARTADA` with the reason. A `REGISTRADA` row whose invoice was voided since (UC-PAY-004, which purchasing does without knowing the row) is analysed again as if it were pending, and can be recorded again (BR-PAY-002: a voided invoice frees its series and number).

What it reads and writes in other modules, through their `api` only (`backend/CLAUDE.md`, "Modules"; the module may depend on base, tax, ledger, purchasing and sales, so the suppliers, the orders, the accounts the posting uses and the dimensions all come through `purchasing.api`):

- `purchasing.api.ReceivedDteChecks` (new with 10b, built with stage 1; `UseCase-PAY.md`, "What increment 10b adds"): for a set of DTE candidates, the supplier each NIT names, the live supplier invoice each one duplicates, the supplier's open orders whose pending amount equals the total, and whether it could be recorded as a one-line expense invoice, with the reasons when not. A plain read, no lock.
- `purchasing.api.SupplierInvoices` (new): `parse` (UC-PAY-003's body, validated as there), `record` (UC-PAY-003 in the caller's transaction, its rules unchanged), `recordExpenses` (several one-line expense invoices in one transaction, the suppliers locked first in id order), `states` (an invoice's number and status, for a `REGISTRADA` row).
- `audit.api.AuditWriter`, `ActorDirectory` (the names of who recorded or discarded).

**The row analysis** (BR-INT-004). The first matching state, in this order, is the row's `status`; every finding is listed in `issues` (`[{ code, params }]`, codes below), and `bulkReady` says whether UC-INT-005 may record it.

| Order | State | When | Recordable |
|---|---|---|---|
| 1 | `DESCARTADA` ("Descartada") | Stored: discarded with a reason (UC-INT-006) | no |
| 2 | `REGISTRADA` ("Registrada") | Stored, and its invoice is `CONTABILIZADA` | no |
| 3 | `ANULADA_SAT` ("Anulada en SAT") | `sat_status` `ANULADO` (issue `SAT_ANNULLED`); when a live invoice matches it, `invoice` names it and `alert` is `ANULADA_SAT_REGISTRADA` | never (BR-INT-004) |
| 4 | `DUPLICADA` ("Ya registrada") | A live supplier invoice has its authorisation, or the supplier the NIT names has a live invoice with its series and number ignoring case (BR-PAY-002); `invoice` names it (issue `DUPLICATE_INVOICE`, `by` `AUTHORIZATION` or `SERIES_NUMBER`). Since the fix round of slice 11a-1 (the user, 2026-11-30, BR-INT-005): when that invoice says otherwise than the file, its DTE type not the row's or IVA credit claimed while the file gives the IVA as 0 or the type `FPEQ` (a file without the IVA is no reason), also the issue `DUPLICATE_DIFFERS` (`fields`: `dteType`, `vatCredit` or both, in that order) and `alert` `DUPLICADA_DIFIERE`; the invoice is never changed (the accountant voids it, UC-PAY-004, and records the row again, UC-INT-004 A2) | no |
| 5 | `EXCEPCION` ("Excepción") | Any of: no supplier of the company has the NIT (`SUPPLIER_UNKNOWN`; never created, the web links to the suppliers' list searched by the NIT for a holder of `supplier.create`); the type is `NCRE` or `NDEB` (`NOTE_NOT_SUPPORTED`, `type`, until 7c) or another than `FACT`, `FCAM`, `FPEQ` (`TYPE_NOT_SUPPORTED`, `type`); the currency is not `GTQ` (`CURRENCY_NOT_GTQ`, `currency`); the IDP is above 0 (`IDP_PRESENT`, `idp`; until a-13) | no |
| 6 | `BLOQUEADA` ("Proveedor bloqueado") | The supplier is not `ACTIVO` (`SUPPLIER_NOT_ACTIVE`, `status`; BR-SUP-003, BR-PAY-001), or its ISR must be withheld (`SUPPLIER_WITHHOLDING`, `mode`, `regime`; BR-PAY-010) | no |
| 7 | `CON_OC` ("Con OC sugerida") | One or more open orders of the supplier (`APROBADA` or `FACTURADA_PARCIAL`) have a pending amount (UC-PUR-010) equal to the total to the cent (`ORDER_MATCH`, `count`); `orders` names them | one by one, with the order (UC-INT-004) |
| 8 | `LISTA` ("Lista") | Otherwise | yes; in bulk only when `bulkReady` |

`bulkReady` is true for a `LISTA` row when every one holds (BR-INT-005; else the reason is an issue): the supplier names a debit account (`NO_DEBIT_ACCOUNT`) that an expense line may post to (BR-PAY-009, since slice 12a stage 3 with the accounts of catalogue nodes and products, BR-INV-015; `DEBIT_ACCOUNT_NOT_ALLOWED`, `account`); every dimension that account requires is given by the record (the supplier's suggested cost centre, active; no business line or project in bulk) (`DIMENSION_REQUIRED`, `dimension`; `COST_CENTER_INACTIVE`, `costCenter`, the centre's code); the accounts the posting would use resolve (the roles `SUPPLIERS` and, with IVA, `VAT_CREDIT`, or the supplier's own ones allowed by BR-SUP-010) (`SYSTEM_ACCOUNT_MISSING`, `role`; `SUPPLIER_ACCOUNT_NOT_ALLOWED`, `field`, `account`, the account's code) and are active (`ACCOUNT_INACTIVE`, `account`; **Claude's choice**, stage 2: the ledger refuses an inactive one, `JRN_ACCOUNT_INACTIVE`, which a bulk would answer as a refusal of the whole request; a role's account cannot be inactive while the role names it, BR-COA-007, so in practice it is a supplier's own payables account); and, when the file gives the IVA, the IVA the record would compute equals it to the cent (`VAT_DIFFERS`, `computed`, `file`; **Claude's choice**: the prototype asked for a "Validación fiscal" when SAT's IVA was 0 for a taxable supplier; a difference here, a rounding of a multi-line DTE or a regime that changed, keeps the row out of bulk so the accountant records it through the form). The record claims IVA credit when the supplier's IVA regime is `GENERAL_12` and the type is not `FPEQ` (a small taxpayer's invoice gives none, BR-TAX-016). A supplier with open orders none of which matches the total stays `bulkReady` (the user's approved "no OC suggested"); `issues` carries `OPEN_ORDERS` (`count`) so the screen says so.

Indexes (all start with `tenant_id`, ADR-0004), named by the query they serve:

- `dte_import_batch_created_idx (tenant_id, created_at, id)`: the list's default sort and the import date range; `dte_import_batch_date_idx (tenant_id, date_from, id)`: its other sort. `q` (the file name) scans the tenant's batches: a contains match, a few batches a month.
- `dte_import_row_batch_key (tenant_id, batch_id, position)` unique: a batch's rows, read whole by UC-INT-003, and its foreign key; the rows' sorts are done in memory on the analysed batch (at most 2 000 rows), so they need no index of their own.
- `dte_import_row_dte_uq (tenant_id, issuer_nit, series_key, number_key)` unique and `dte_import_row_authorization_uq (tenant_id, authorization) WHERE authorization IS NOT NULL` unique: a DTE is imported once per company (BR-INT-007), and the import's lookup of the file's DTEs among the earlier rows. Since the fix round of 10b (2026-11-28, the user's decision) both are partial on `status <> 'DESCARTADA'` (migration `int_dte_row_discard_frees`): a discarded row frees its DTE, and the lookup carries the same predicate literally.
- `dte_import_row_invoice_key (tenant_id, invoice_id) WHERE invoice_id IS NOT NULL` unique: one row per invoice, its foreign key, and a batch's recorded count.
- In `purchasing` (with its migration of 10b): `supplier_invoice_dte_authorization_idx (tenant_id, dte_authorization) WHERE dte_authorization IS NOT NULL`, the duplicate lookup by authorisation, replaced in the fix round of 10b by the partial unique `supplier_invoice_dte_authorization_uq (tenant_id, dte_authorization) WHERE status <> 'ANULADA' AND dte_authorization IS NOT NULL` (BR-PAY-002 as widened 2026-11-28: one live invoice per authorisation in a company); the series and number lookup uses `supplier_invoice_dte_uq`, and the supplier by NIT the unique `(tenant_id, nit)` of `supplier`.

**The analysis' queries** (`ReceivedDteChecks.check`, one call per read of a batch, set-based over the batch's candidates): the suppliers of the distinct NITs (`supplier (tenant_id, nit)`, `= ANY`); the live invoices of the authorisations (`supplier_invoice_dte_authorization_uq` since the 10b fix round) and of the matched suppliers' series and numbers (`supplier_invoice_dte_uq`, joined with the candidates), each with the invoice's `dte_type` and `vat_credit` since the fix round of slice 11a-1 (the same two statements, so the count stays flat); the open orders of the matched suppliers with their pending amounts (UC-PUR-010's query, for those suppliers at once); the debit accounts, the roles and the suppliers' cost centres (a few rows). The `REGISTRADA` rows' invoices are read by id (`SupplierInvoices.states`). EXPLAIN evidence with the migrations of 10b, and the figures since in `DteIndexPlanTest`'s header (migrations are never edited): since the fix round the test gives the company 5 050 suppliers and analyses `supplier`, so `Suppliers.byNits` is measured on `supplier_nit_uq`; a batch's rows come through `dte_import_row_batch_key` by an Index Scan in position order or, when other companies' rows lower `tenant_id`'s physical correlation, a bitmap scan of the same index and a sort of the batch's 2 000 rows (0.3 ms or 0.6 ms).

**The alerts of every batch** (slice 11a-2, designed and built 2026-11-30, stage 1; read by `reporting` since stage 2): `integrations.api.ReceivedDteAlerts.byBatch()` runs the same analysis once over the candidate rows of the batches imported in the last 90 days (user, 2026-11-30: on or after today less 90 days; the answer carries that day as `since`, and the screens link the import list, UC-INT-001, for older batches) (the rows `PENDIENTE`, those with `sat_status` `ANULADO`, and the `REGISTRADA` ones whose invoice was voided: a discarded row, and a recorded one whose invoice is live and whose DTE is valid, carry no `alert`), and answers each batch with its count of rows whose `alert` is set, equal to the batch's `counts.alert`. It serves the home page's "Por atender" and the control centre (UC-REP-004, UC-REP-006; the measurement and the partial index it may ask for: `UseCase-REP.md`, "Entities").

**Triggers and checks** (the database keeps the invariants; TC-INT-002-09, TC-INT-004-13 and, for the clauses of slice 11a-1, TC-REP-001-12 and TC-INT-004-17 break each one as the owner role). All in the migration `int_dte_import`:

- **The batch** is frozen after its insert but for `version`, `updated_at` and `updated_by`; no delete grant. Checks: the counts 0 or more, `row_count` 0 to 2 000, `date_from <= date_to`, both null exactly when `row_count` is 0.
- **The row's guard** on `dte_import_row`: an insert is `PENDIENTE`, with no invoice and no record or discard columns, into a batch inserted in the same transaction (`xmin`); the allowed changes are `PENDIENTE` to `REGISTRADA` (`invoice_id`, `recorded_at`, `recorded_by` set), `REGISTRADA` to `REGISTRADA` with another `invoice_id` only when the previous invoice is `ANULADA`, `PENDIENTE` to `DESCARTADA` and `REGISTRADA` to `DESCARTADA` when its invoice is `ANULADA` (`discard_reason`, `discarded_at`, `discarded_by` set), and `sat_status` from `VIGENTE` to `ANULADO` with `sat_status_changed_at` in any status; `DESCARTADA` is terminal; every other column is frozen. No delete grant.
- **The row and its invoice agree** (a deferred constraint trigger on `dte_import_row`, run when `invoice_id` changes): the invoice is `CONTABILIZADA` when linked, its supplier's NIT is the row's `issuer_nit`, its `dte_series_key` and `dte_number_key` are the row's keys, its `dte_authorization` is the row's (when the row has one), its `invoice_date` is the row's `issue_date` and its `total` the row's `total`. Since slice 11a-1 stage 2 (migration `int_dte_row_invoice_type`, `CREATE OR REPLACE` of the check, add-only; the coordinator's call 2026-11-30 on db-reviewer W2 of `pay_invoice_dte_type_supplier`) also: the NIT the invoice copied at recording (`supplier_nit`) is the row's `issuer_nit`, and the invoice's `dte_type` is the row's (TC-REP-001-12, TC-INT-004-17). So a row never names an invoice of another DTE.

**Lock order** (Claude's choice; the user's approved order was "a row `FOR UPDATE`, then purchasing's order", and the batch comes first because a bulk record locks it, below). Every writer locks the batch before its rows, and the rows in id order, then purchasing's order; purchasing never touches these tables, so no writer of purchasing waits for one of them:

- Record one row (UC-INT-004): the batch `FOR NO KEY UPDATE` → the row `FOR NO KEY UPDATE` → UC-PAY-003's order (the order when billing one → the supplier → the branch, cost centre, business line and project `FOR SHARE` → the `CMP` counter → `Postings.post` → the stock movements in product id order).
- Record in bulk (UC-INT-005): the batch → its rows in id order → `SupplierInvoices.recordExpenses`: every supplier of the request `FOR NO KEY UPDATE` in id order → the branch and the cost centres `FOR SHARE` → then, invoice by invoice in row order within each year of the DTEs' dates, the years ascending, the `CMP` counter → `Postings.post` (accounts and dimensions shared, the period shared, the `CO` counter). The counters are rows per type and year: two bulks spanning December and January in opposite row orders would each hold one year's counter and wait for the other's (stage 2, TC-INT-005-11; seen as a deadlock when the year order is removed). All the suppliers are locked before the first counter: a loop that locked each supplier after the previous invoice took the counters would hold `CMP` while waiting for a supplier that a UC-PAY-003 of that supplier holds while waiting for `CMP`. No order and no stock are locked: a bulk invoice bills no order and has no inventory line.
- Discard (UC-INT-006): the batch → the row.
- Import (UC-INT-002): a transaction-level advisory lock per company (key `dte_import`), so two imports of one company serialise and the skipped rows are exact (as card settlements, UC-TRE-015) → the batches of the earlier rows the file finds annulled, `FOR NO KEY UPDATE` in id order → those rows in id order → the new batch and its rows (inserted).
- A UC-PAY-003 or UC-PAY-004 of the same supplier waits for a record's supplier lock, or the record for theirs, never the two in opposite orders: both take the order (when any) before the supplier and the supplier before the counters.

## Actors

| Actor | Description |
|---|---|
| Accountant | Imports SAT's file of received DTEs, records its rows as supplier invoices, one at a time or the ready ones in bulk, and discards the rows that are not the company's purchases (`dte_import.create`, and `supplier_invoice.post` to record); profile `CONTADOR` (and `ADMIN`) |
| Reader | Sees the batches and their analysed rows (`dte_import.read`): `CONTADOR`, `AUDITOR`, `ADMIN`, and since slice T-SUP `TESORERIA` (the user 2026-12-08, for slice 14b's A4 picker); since slice T-SUP also one NIT's rows across batches (UC-INT-008), the supplier's tab "DTE SAT recibidos" |

The administrator holds every permission. `dte_import.read` assumes `supplier.read`, `supplier_invoice.read` and `purchase_order.read`, since a row shows the supplier, the invoice and the orders it matches: every profile that holds it holds them (`PERMISSIONS.md`, "INT"), but for `TESORERIA`, which since slice T-SUP holds it without `purchase_order.read`, so its rows carry no orders; a caller without one gets the fields of those facts omitted, the analysis itself unchanged ("Implementation Status", **Visibility**, widened in the fix round of 10b).

## Prototype parity

From the prototype inventory of 2026-11-27 (`prototype-scout`, increment 10b; line numbers from that inventory). The winner is `VISTAS.partidasMasivasSAT`, the view at L7873/L7919 ("Partidas Masivas · SAT/FEL", inserted in the menu by `ensureMenu25` L6637), with the v44 overrides L8091-8149 and the v47 wrappers L8318-8346; the earlier SAT25 screen (L6622-6635) is dead. **Its import never runs as delivered**: it reads the file with SheetJS, which the file does not include, so every import ends in "No está disponible el lector de Excel…". Its logic is real and is the reference below.

### Partidas Masivas · SAT/FEL

| Prototype (element and line) | Here | Status |
|---|---|---|
| Menu entry "Partidas Masivas · SAT/FEL" under Finanzas y Contabilidad (`ensureMenu25` L6637) | "DTE recibidos (SAT)" under Integraciones, `/integraciones/dte-recibidos` | deliberate: the user's approved area and route; the screen records invoices, not entries. Since ADR-0024 1g (2026-12-08) its menu entry is V231's "Base única SAT/FEL", first in Finanzas y Contabilidad (`ensureMenu25` V231 L14671), opening the same page; the scope of V231's central base is round 3's |
| File input `.xls`, `.xlsx`, `.csv` read with SheetJS (absent from the file: the import cannot run), no size limit | UC-INT-002 | deliberate: the CSV is read in the browser and sent as JSON rows (the pattern of UC-TRE-009); no library on the server, no file kept; the import page takes `.csv` or `.txt` (a CSV saved as text) of at most 5 MB, before the request's limits of 2 000 rows and 960 000 bytes |
| XLSX and XLS files | none | deferred: UC-INT (a later increment, once a real export is seen) |
| Header detection in the first 30 rows ("nit"/"emisor" with "iva"/"moneda") | UC-INT-002, "How the file travels" | same: the first of the first 30 rows that names a NIT and a total column |
| NIT, supplier name, document number and date found by header name | UC-INT-002 | same: by header name, with the aliases of the table above |
| Vigencia (column Q/16), moneda (R/17), total (S/18), IVA (T/19), IDP (W/22) by fixed column index | UC-INT-002 | deliberate: every column by its header name, never by position (the user's decision 2026-11-27); the names wait for a real export (backlog) |
| Rows without total, NIT or supplier dropped silently | UC-INT-002 (the preview, `omittedRows`) | deliberate: marked in the preview, left out, and counted on the batch |
| Rows lost on reload (kept in memory only) | UC-INT-001..003 | deliberate: the batch and its rows are stored |
| No DTE authorisation, series or document type read | UC-INT-002 (`authorization`, `series`, `dteType`) | deliberate: read and kept; the authorisation and the series and number identify the DTE (BR-INT-004, BR-INT-007) |
| Supplier found by the NIT's digits (`analyze` L7832-7845) | UC-INT-003, the analysis | same: the NIT normalised as BR-SUP-007 |
| Unknown NIT → EXCEPTION; the supplier is never created | UC-INT-003 (`EXCEPCION`, `SUPPLIER_UNKNOWN`) | same; for `supplier.create`, a link to the suppliers' list searched by the NIT (`/socios/proveedores?q=`; a prefilled "Nuevo proveedor" waits for the user's decision, "Implementation Status") |
| Duplicate by NIT and document text against the posted DTEs and the purchases → BLOCK (`duplicate` L7831) | UC-INT-003 (`DUPLICADA`), UC-INT-002 (BR-INT-007) | deliberate: by the authorisation, else the supplier and the series and number ignoring case, against live supplier invoices (BR-PAY-002); a DTE already imported is skipped at import, never stored twice |
| Vigencia other than "vigente" → BLOCK | UC-INT-003 (`ANULADA_SAT`) | deliberate: an annulled DTE is never recorded, and one recorded as a live invoice is flagged (`alert`); a later export that shows an earlier row annulled updates it (BR-INT-007) |
| Supplier not ACTIVO → BLOCK | UC-INT-003 (`BLOQUEADA`) | same (BR-SUP-003, BR-PAY-001); a supplier whose ISR must be withheld is blocked too (BR-PAY-010) |
| Credit and debit notes imported as positive invoices (no document type read) | UC-INT-003 (`EXCEPCION`, `NOTE_NOT_SUPPORTED`) | deliberate: listed as not supported, never recorded as a positive invoice, until the notes of increment 7c (BR-INT-004) |
| Currency stored and ignored | UC-INT-003 (`EXCEPCION`, `CURRENCY_NOT_GTQ`) | deliberate: quetzales only until increment 10 (BR-INT-003) |
| IDP forces a fuel expense; Dr IDP on an account found by a regex, with wrong fallbacks (6109 shown, 6115 posted) | UC-INT-003 (`EXCEPCION`, `IDP_PRESENT`) | deliberate: an exception until the accountant's answer a-13 (BR-TAX-024); no IDP line is posted |
| An order of the supplier, `APROBADA` or `FACTURADA_PARCIAL`, whose remaining amount is the total ±Q1: exactly one → READY_OC, several → REVIEW_OC | UC-INT-003 (`CON_OC`), UC-INT-004 | deliberate: equal to the cent, every matching order suggested; recorded one at a time with the order, which bills it (BR-PUR-004, BR-PUR-005) |
| No order → READY_PARAM | UC-INT-003 (`LISTA`, `bulkReady`) | deliberate: ready for bulk only under BR-INT-005 |
| Classification from the order's line or the supplier's default (GASTO) | UC-INT-005; UC-INT-004 | deliberate: bulk records one GASTO line on the supplier's debit account; anything else through the invoice form |
| Route to CXP when the supplier has credit days, else to CAJA (L7843) | UC-INT-004, UC-INT-005 | deliberate: every invoice is a payable (`UseCase-PAY.md`, "Every invoice is a payable") |
| "Conciliar" modal: the order, the classification, the debit account | UC-INT-004 (the invoice form prefilled) | deliberate: the invoice form of UC-PAY-003, with the order, the lines and the accounts |
| "Generar prepartidas" and "Revisar" (editable pre-entry lines, `build44` L8105-8116): Dr base (total − IVA − IDP) on the expense or order account, Dr IVA on the supplier's IVA account or IVA crédito, Cr the order's credit account, acreedores, the supplier's payables or caja chica | UC-INT-004, UC-INT-005 | deliberate: no pre-entry; the invoice's own entry `CO` (BR-PAY-012) |
| IVA recomputed 12/112 when SAT's IVA is 0 and the supplier is taxable → "Validación fiscal requerida" | UC-INT-003 (`VAT_DIFFERS`) | deliberate: the IVA the record would compute is compared with the file's; a difference keeps the row out of bulk |
| "Contabilizar revisadas": one entry per DTE, type and class PM, origin SAT_DTE_MASIVO, only from a reviewed pre-entry that balances (L8121-8124, L8148-8149) | UC-INT-004, UC-INT-005 | deliberate: a supplier invoice `CMP` with its entry `CO` through purchasing (BR-INT-005) |
| Pushes a purchase into `S.compras` (`RECIBIDA`, a balance when CXP) | UC-INT-004, UC-INT-005 | deliberate: the supplier invoice is the purchase and the payable |
| `S.satDTEContabilizados` {key, nit, doc, fecha, partida, oc, usuario, revisadoPor} | UC-INT-003 (the row's `invoice`, `recordedBy`, `recordedAt`) | deliberate: the row names its invoice and who recorded it, and when (on screen since the web stage of the 10b fix round, "Registrado por {nombre}, {fecha y hora}"); there is no reviewer (an invoice needs no approval, UC-PAY-003) |
| Filters: Todos, Listos, Prepartidas, Revisadas, Con OC, Excepciones, Contabilizadas | UC-INT-003 (`status`, `bulkReady`, `alert`) | deliberate: one filter per state of the analysis and "Listas para registro masivo"; no pre-entry stages |
| KPIs of the screen: six tiles, "DTE importados", "Listos para prepartida", "Prepartidas", "Revisadas", "Con OC", "Contabilizadas" (L7867-7868; "Excepciones" computed and never shown) | UC-INT-003 (`counts`) | deliberate: a tile per state of the analysis and "Listas para registro masivo", nine; the prototype's "DTE importados" is the header's "Filas"; "Prepartidas" and "Revisadas" have no stage here; "Excepciones" is a tile |
| Table columns: Estado, Fecha / DTE (the vigencia under the number), Proveedor / NIT, Total ("IVA Q …" and "IDP Q …" under it), Conciliación, Prepartida (L7871) | UC-INT-003 | deliberate: a pick box (UC-INT-005), Estado, Emisor with the NIT, Tipo, Serie-número, Fecha, Total, IVA, Observaciones (the issues, the invoice and who recorded it, the suggested orders); the vigencia is the state `ANULADA_SAT`, the IDP the issue `IDP_PRESENT`; no Conciliación or Prepartida column |
| Steps "Importar DTE → Conciliar → Generar prepartidas → Revisar y contabilizar" and the v47 guide box (L7873, L8341) | none | deliberate: no pre-entry stages, so no step bar; the import, the record and the discard are the row's actions |
| "Contabilizar revisadas" posts what it can and lists the rest as "No procesadas" (v44 L8148-8150) | UC-INT-005 (E4, E5) | deliberate: all or none per request of 50 (Claude's choice, UC-INT-005's description); a refused row is named, and the next try leaves it out |
| "Archivo cargado: N DTE. Conciliación por NIT y órdenes de compra ejecutada." (L7874) | UC-INT-002 ("Se importaron {n} DTE." and its variants with the DTE already imported and those found annulled) | same |
| "Sin documentos en este filtro." (L7871); "Importe el archivo de DTE recibidos" (L7869) | UC-INT-001, UC-INT-003 (the filtered empty state; "Todavía no se ha importado ningún archivo") | same |
| "Compra ocasional" in the "Conciliar" modal: an unknown NIT recorded as a cash purchase with no supplier (L7876, "Compra ocasional validada") | none: a supplier is required (UC-INT-003 `SUPPLIER_UNKNOWN`, UC-INT-004 A3) | deliberate: every invoice is a supplier's payable (`UseCase-PAY.md`, "Every invoice is a payable"); in the winning version the modal's button sits in the column the CSS at L8275 hides (the scout's reading) |
| No date or supplier filter | UC-INT-003 (`q`) | deliberate: a search on the NIT, the name, the series and the number |
| Permissions `sat.view`, `sat.import`, `sat.review`, `sat.post`, `sat.approve` listed and never checked | UC-INT-001..006 | deliberate: `dte_import.read` and `dte_import.create` checked on the server, recording also `supplier_invoice.post`; the prototype's `sat.*` codes stay registered and unused (`PERMISSIONS.md`; `sat.view` registered as `sat.read`) |
| No discard of a row | UC-INT-006 | deliberate: the user's approved discard with a reason |
| A checkbox per row (`bba41Select`, L7871) and one in the header for the visible rows (`bba42SelectVisible`, L7896); "Generar prepartidas" and "Contabilizar revisadas" act on the selected rows | UC-INT-005 (step 1) | same since the web stage of the 10b fix round (the user's decision 2026-11-28): a box on each row ready for bulk and one in the header for the shown page's; "Registrar listas" takes the picked rows still ready, or every ready row when none is picked |
| SAT25 screen (L6622-6635) | none | deliberate: dead code, not ported |
| "Centro de Integraciones" (three display-only cards, `integrations` L5322) and the outbound FEL queue "Pendiente integración" (`VISTAS.fel` L2718) | none | deferred: UC-INT (still to design, `docs/prototype-map.md`; the sales' own certification is UC-SAL-003, ADR-0018) |
| Demo seed (8 suppliers, 4 orders, accounts 6115, 6116, …) and its banner | none | deliberate: not ported; the e2e specs bring a CSV fixture against the seeded suppliers |

---

## Use Cases by Actor

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INT-002 | Import a SAT file of received DTEs | `POST /api/v1/dte-batches` | `dte_import.create` | BR-INT-007, BR-INT-004, BR-APR-005 |
| UC-INT-004 | Record a row as a supplier invoice | `POST /api/v1/dte-batches/{id}/rows/{rowId}/record` | `dte_import.create`, `supplier_invoice.post` | BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005 |
| UC-INT-005 | Record the ready rows in bulk as expense invoices | `POST /api/v1/dte-batches/{id}/record` | `dte_import.create`, `supplier_invoice.post` | BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005 |
| UC-INT-006 | Discard a row | `POST /api/v1/dte-batches/{id}/rows/{rowId}/discard` | `dte_import.create` | BR-INT-005, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INT-001 | List the batches of received DTEs | `GET /api/v1/dte-batches` | `dte_import.read` | BR-APR-005 |
| UC-INT-003 | See a batch and its analysed rows | `GET /api/v1/dte-batches/{id}` | `dte_import.read` | BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005 |
| UC-INT-008 | List the received DTEs of one NIT | `GET /api/v1/received-dtes` | `dte_import.read` | BR-INT-004, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**The batch's shape** (`DteBatchResponse`), in the list and on its page:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `source`, `fileName`, `fileSha256` | `CSV`; as sent |
| `rowCount`, `skippedCount`, `omittedCount`, `annulledCount` | As stored ("Entities") |
| `dateFrom`, `dateTo`, `total` | The rows' first and last issue date (or `null`) and the sum of their totals (cents) |
| `recordedCount`, `discardedCount` | Its rows `REGISTRADA` with a live invoice, and `DESCARTADA`, computed on each read (`**Counts:**` of UC-INT-001) |
| `importedBy` | `{ id, name }` |

**The row's shape** (`DteRowResponse`):

| Field | Holds |
|---|---|
| `id`, `version`, `position` | Standard; its order in the file's request |
| `issuer` | `{ nit, name }` as the file gave them (the NIT normalised) |
| `dteType`, `series`, `number`, `authorization`, `issueDate` | As stored |
| `satStatus`, `satStatusChangedAt` | `VIGENTE` or `ANULADO`; when a later import found it annulled |
| `currency`, `total`, `vat`, `idp` | As stored; `vat` and `idp` `null` when the file had no such column |
| `status`, `bulkReady`, `issues` | The analysis (above); `issues` `[{ code, params }]`; the params of the supplier's and the expense's issues only for `supplier.read`, of `DUPLICATE_INVOICE` (and, since the fix round of slice 11a-1, of `DUPLICATE_DIFFERS`) only for `supplier_invoice.read`, of `ORDER_MATCH` and `OPEN_ORDERS` only for `purchase_order.read` (else `{}`; since the 10b fix round) |
| `alert` | `ANULADA_SAT_REGISTRADA` when SAT shows it annulled and a live invoice records it; since the fix round of slice 11a-1, `DUPLICADA_DIFIERE` when a `DUPLICADA` row's live invoice has another DTE type or claims IVA credit the file does not give ("The row analysis", row 4); else `null`; `null` without `supplier_invoice.read` (since the 10b fix round). The batch's `counts.alert` and the filter `alert=true` take both kinds |
| `supplier` | `{ id, code, legalName, status }` of the supplier its NIT names, or `null`; `null` without `supplier.read` |
| `invoice` | `{ id, number, status }`: the linked invoice of a `REGISTRADA` row (or the voided one of a row analysed again), the live invoice a `DUPLICADA` or `ANULADA_SAT` row matches; else `null`; `null` without `supplier_invoice.read` |
| `orders` | `[{ id, number, pendingAmount }]` of a `CON_OC` row, oldest first; else `[]`; `[]` without `purchase_order.read` |
| `expense` | What UC-INT-005 would record for a `LISTA` row: `{ account: { id, code, name }, costCenter: { id, code, name } \| null, vatCredit, base, vat }`; `null` when the supplier names no debit account, and without `supplier.read` (since the 10b fix round) |
| `recordedAt`, `recordedBy`, `discardReason`, `discardedAt`, `discardedBy` | `recordedBy`, `discardedBy` `{ id, name }`; `null` unless set |

### UC-INT-001: List the batches of received DTEs

**Goal:** The user finds an import of SAT's received DTEs and sees how much of it is recorded.

**Description:** Returns the company's batches, the newest import first, with each one's rows, skipped and omitted counts, its date range and total, and how many of its rows are recorded or discarded. The screen "DTE recibidos (SAT)" (Integraciones) shows the table: Fecha de importación, Archivo, Período de los DTE (`dateFrom` to `dateTo`), Filas, Registradas, Descartadas, Pendientes (the rest), Total, Importado por; a row opens the batch (UC-INT-003); "Importar archivo de SAT" for a holder of `dte_import.create`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Integraciones, DTE recibidos (SAT) |

**Preconditions:** Permission `dte_import.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** none: the prototype kept no batch (rows in memory only).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "DTE recibidos (SAT)" |
| 2 | Web | Sends `GET /api/v1/dte-batches` |
| 3 | System | Validates the parameters; reads the batches under RLS with the filters, ordered, one page plus one row, and the count; reads the recorded and discarded counts of the page's batches in one aggregate |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table; an empty list says no file has been imported yet |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.read` |
| 2 | Web | A user without it sees no "Base única SAT/FEL", the page's menu entry (ADR-0024 1g), in the menu |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed date, `importedFrom` after `importedTo`: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `importedFrom`, `importedTo` (the import's business date, Guatemala), `q` (the file name, contains, ignoring case); kept in the URL |

#### API Endpoint

`GET /api/v1/dte-batches`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `importedFrom`, `importedTo` (dates, inclusive), `q` (1 to 100 characters). Sortable fields: `importedAt` (the batch's `createdAt`), `dateFrom`; default `-importedAt` (the newest import first), then the id. Served by `dte_import_batch_created_idx` and `dte_import_batch_date_idx`.

**Counts:** plain COUNT under the filters (justified: a company imports one or a few files a month, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). `recordedCount` and `discardedCount` are one bounded aggregate per page over `dte_import_row_batch_key` (the page's batches, at most 200 of at most 2 000 rows each, typically a few hundred) joined with the linked invoices' status; not stored, because purchasing voids an invoice without knowing its row ("Entities").

**Sample Response** `200`

```json
{ "items": [ { "id": "0194a1b0-1c00-7a10-8c01-000000000d01", "version": 3, "source": "CSV",
    "fileName": "DTE-recibidos-noviembre.csv", "fileSha256": "4be1…", "rowCount": 37, "skippedCount": 0,
    "omittedCount": 1, "annulledCount": 0, "dateFrom": "2026-11-01", "dateTo": "2026-11-26", "total": 18452300,
    "recordedCount": 30, "discardedCount": 2, "importedBy": { "id": "…", "name": "Ana López" },
    "createdAt": "2026-11-27T15:02:11Z", "createdBy": "…", "updatedAt": "2026-11-27T16:40:02Z", "updatedBy": "…" } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-001-01 | List on screen | The accountant of the first demo company; a batch the spec imports from its CSV fixture | Open "DTE recibidos (SAT)" | The row with the file's name, its rows and its period | A row opens the batch; "Importar archivo de SAT" is shown; the auditor sees the list without that button | e2e |
| TC-INT-001-02 | Default order, tie and filters | Three batches, two imported in the same second, one of another day | none; `importedFrom` and `importedTo` of that day; `q` part of a name in another case; `sort=dateFrom`; `size=1&page=2` | Newest import first, the tie by id; the matches of each filter | `total` counts the matches; no row repeated across pages | api |
| TC-INT-001-03 | Invalid parameters | none | `importedFrom=27/11/2026`; `sort=total`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `param`; `SORT_FIELD_INVALID` with `allowed` `["importedAt","dateFrom"]`; `PAGE_SIZE_INVALID` | api |
| TC-INT-001-04 | The counts follow the rows and the invoices | A batch of four rows: one recorded, one discarded, one recorded and its invoice voided since (UC-PAY-004), one pending | `GET` | `recordedCount` 1, `discardedCount` 1 | After the void of the first invoice, `recordedCount` 0, with no write to the batch | api |
| TC-INT-001-05 | Tenant isolation and no permission | Batches in tenants A and B; the treasurer (no `dte_import.read`) | `GET` as a user of B; as the treasurer | Only B's; `403 AUTH_FORBIDDEN` with `dte_import.read` | No id of A appears | api |

### UC-INT-002: Import a SAT file of received DTEs

**Goal:** The accountant brings the DTEs the company received, as SAT lists them, into the system once, to record them as supplier invoices.

**Description:** Creates a batch with the rows of a SAT "DTE recibidos" file that the browser read (above, "How the file travels"). A DTE already imported for the company, in an earlier batch or earlier in the same request, is skipped and named, never stored twice (BR-INT-007), whatever was done with it, but discarded: a discarded row frees its DTE, which a later import brings in again as a new pending row, the discarded row staying as it was (the user's decision 2026-11-28, fix round of 10b). A skipped DTE that SAT now shows annulled while its stored row is `VIGENTE` under the same NIT is updated (a file row that has a stored row's authorisation under another NIT is skipped and annuls nothing: Claude's choice 2026-11-28): the earlier row's `sat_status` becomes `ANULADO`, so an invoice recorded from it is flagged (BR-INT-007, BR-INT-004); this is how the system learns that a supplier annulled a DTE after the accountant recorded it. The import always creates its batch, even when every row was skipped (the batch records that the file was imported and what it found). The rows are not analysed by the import: the web opens the batch, which analyses them (UC-INT-003).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Importar archivo de SAT" on the batches' list; picks the CSV file; checks the preview; "Importar" |

**Preconditions:** Permissions `dte_import.read` and `dte_import.create`.

**Postconditions (Success):** A batch with its new rows `PENDIENTE`, its counts, date range and total; each earlier row found annulled with `sat_status` `ANULADO` and its batch's `version` one higher; an `audit_event` `dte_import_batch.import` (INFO) with the file's name and SHA-256, the rows imported, skipped and omitted, the earlier rows found annulled (their ids), the date range and the total; for each earlier row found annulled, a `dte_import_row.sat_annulled` (WARNING) with the batch, the DTE's NIT, series and number, and the number of its live invoice (or `null`).

**Rules:** BR-INT-007, BR-INT-004, BR-APR-005

**Prototype:** the file input of `VISTAS.partidasMasivasSAT` (L7919, the v47 wrappers L8318-8346), which reads the file with a library the prototype lacks. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Importar archivo de SAT" (`/integraciones/dte-recibidos/importar`): the file ("Archivo CSV de DTE recibidos"), the decimal separator (`.` by default). The page finds the header row and the columns by name and shows the columns it found and, for each row, the NIT, the issuer, the type, the series and number, the date, the state in SAT, the currency, the total, the IVA and the IDP; the rows it cannot convert marked with their reason; the count of rows and their total. The user clicks "Importar" |
| 2 | Web | Sends `POST /api/v1/dte-batches` with the rows it could convert, `omittedRows`, the file's name and SHA-256, and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, formats; unknown fields refused) and normalises each NIT (BR-SUP-007) |
| 4 | System | In one transaction: takes the company's import lock; finds, by the DTE's key (the NIT, the series and the number, upper-cased) and by its authorisation, the rows of the request already imported among the rows that are not `DESCARTADA`, and those that repeat an earlier row of the request (BR-INT-007); of the already imported, those the file shows `ANULADO` whose stored row is `VIGENTE` and has the file row's NIT: locks their batches and the rows in id order and sets `sat_status` `ANULADO` and `sat_status_changed_at`, raising each row's and batch's `version` |
| 5 | System | Inserts the batch with its counts, date range and total, and its new rows `PENDIENTE` numbered by their order in the request; inserts the `audit_event`s |
| 6 | System | Answers `201` with the batch's shape, `Location: /api/v1/dte-batches/{id}`, `ETag`, and `import: { imported, skipped: [positions], annulled: [{ position, rowId, batchId }] }` |
| 7 | Web | Shows "Se importaron {n} DTE. {m} ya estaban importados." (and, when some, "{k} DTE importados antes aparecen ahora anulados en SAT.") and opens the batch (UC-INT-003) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.create` |
| 2 | Web | A user without it sees no "Importar archivo de SAT" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INT-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`source`, `fileName`, `rows`; `rows[n].issuerNit`, `issuerName`, `dteType`, `series`, `number`, `issueDate`, `satStatus`, `total`), `INVALID_FORMAT` (a date; an amount that is not an integer; `fileSha256` not 64 hexadecimal characters; `authorization` not a UUID; `series` or `number` with a character outside letters, digits and dashes; `issuerNit` with no digit left once normalised; `dteType` outside 2 to 10 letters; `currency` not 3 letters; `issuerName` with a control character other than a tab; `fileName` with any control character, a tab included: a single line), `TOO_LONG` (`fileName` or `issuerName` over 200, `series` or `number` over 20, `issuerNit` over 20), `OUT_OF_RANGE` (`rows` empty or over 2 000; `issueDate` after today in Guatemala with `params.max`, or before 2026-01-01 with `params.min`, as an invoice's date, BR-PAY-009; `total` below 1 or above 1 000 000 000 000; `vat` or `idp` below 0 or above the total, or their sum above it; `omittedRows` below 0), `NOT_ALLOWED_VALUE` (`source` other than `CSV`; `satStatus` outside `VIGENTE`, `ANULADO`), `UNKNOWN_FIELD` (`status`, `position`, `invoiceId` or an unknown field) |
| 2 | Web | The preview marks the same rows before anything is sent |

**E3: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second batch; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E4: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another import of the company, or a record or discard of an earlier batch whose row the file finds annulled, holds its lock past the lock timeout: nothing is imported, `503` with `Retry-After: 1` |

**E5: Request too large** (at Step 2) [api] `PAYLOAD_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is over 1 MB: `413` before it is read (`API_CONVENTIONS.md`, section 12). The web refuses above 960 000 bytes first, with the advice to split SAT's query by dates |

#### Alternative Flows

**A1: Every DTE already imported** (at Step 4) (BR-INT-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch is created with `rowCount` 0, `skippedCount` the request's rows and `dateFrom`, `dateTo` `null`; the annulled ones are updated as in step 4 |
| 2 | Web | Says that every DTE of the file was already imported, and how many appear annulled now |

**A2: An overlapping export** (at Step 4) (BR-INT-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The DTEs of the 1st to the 15th were imported, then a file of the 1st to the 30th: those up to the 15th are skipped, the rest imported |

**A3: Annulled DTEs never imported before** (at Step 5) (BR-INT-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row the file shows `ANULADO` and not imported before is stored like any other; its analysis is `ANULADA_SAT` and it is never recorded |

#### API Endpoint

`POST /api/v1/dte-batches`: synchronous (a bounded import, `API_CONVENTIONS.md`, section 9). **`Idempotency-Key` required** (a create). No `If-Match` (it creates; the earlier rows it updates are locked, and their change is a fact of SAT's, not the user's edit). **Request limits:** at most 2 000 rows; the platform's 1 MB body limit (the web stops at 960 000 bytes). Body: `source` (`CSV`), `fileName` (1 to 200), `fileSha256` (optional), `omittedRows` (optional, 0 or more, default 0), `rows` (1 to 2 000, each `{ "issuerNit", "issuerName", "dteType", "series", "number", "authorization", "issueDate", "satStatus", "currency", "total", "vat", "idp" }`; `authorization`, `currency` (default `GTQ`), `vat` and `idp` optional; texts trimmed, `dteType`, `currency` and `satStatus` upper-cased).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "source": "CSV", "fileName": "DTE-recibidos-noviembre.csv",
  "fileSha256": "4be15c0d9a8e7f6c5b4a3e2d1c0b9a8f7e6d5c4b3a2f1e0d9c8b7a6f5e4d3c2b", "omittedRows": 1,
  "rows": [ { "issuerNit": "1234567-K", "issuerName": "Servicios de Limpieza, S.A.", "dteType": "FACT",
              "series": "A1B2C3D4", "number": "1234567890", "authorization": "a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b",
              "issueDate": "2026-11-03", "satStatus": "VIGENTE", "currency": "GTQ", "total": 112000, "vat": 12000, "idp": null },
            { "issuerNit": "7654321", "issuerName": "Combustibles del Sur", "dteType": "FACT",
              "series": "9F8E7D6C", "number": "55501", "authorization": null,
              "issueDate": "2026-11-05", "satStatus": "VIGENTE", "currency": "GTQ", "total": 45000, "vat": 3915, "idp": 4700 } ] }
```

**Sample Response** `201`, `Location: /api/v1/dte-batches/{id}`, `ETag: "1"`

```json
{ "id": "0194a1b0-1c00-7a10-8c01-000000000d01", "version": 1, "source": "CSV", "fileName": "DTE-recibidos-noviembre.csv",
  "fileSha256": "4be15c0d…", "rowCount": 2, "skippedCount": 0, "omittedCount": 1, "annulledCount": 0,
  "dateFrom": "2026-11-03", "dateTo": "2026-11-05", "total": 157000, "recordedCount": 0, "discardedCount": 0,
  "importedBy": { "id": "…", "name": "Ana López" }, "createdAt": "…", "createdBy": "…", "updatedAt": "…", "updatedBy": "…",
  "import": { "imported": 2, "skipped": [], "annulled": [] } }
```

**Error codes:** `VALIDATION_FAILED` (400), `PAYLOAD_TOO_LARGE` (413), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-002-01 | Import a CSV on screen | The accountant of the first demo company; a CSV fixture of six DTEs of seeded suppliers, with headers spelled as aliases ("NIT del emisor", "Número de documento", "Vigencia"), its columns in another order than the table, one row without a total | "Importar archivo de SAT", the file, "Importar" | The preview finds the columns by name and marks the row without a total; the notice; the batch's page with five rows | A second import of the same file says every DTE was already imported; in `finally` the spec discards the rows it imported (UC-INT-006) | e2e |
| TC-INT-002-02 | The batch, its rows and the audit | none | The sample request | `201`, `Location`, `ETag: "1"` | Two rows `PENDIENTE` at positions 1 and 2; `issuer.nit` `1234567K`; `rowCount` 2, `omittedCount` 1, `dateFrom`, `dateTo`, `total` 157000; one `audit_event` `dte_import_batch.import` INFO with the file's name, SHA-256, 2 imported, 0 skipped, 1 omitted, the dates and the total | api |
| TC-INT-002-03 | A DTE is imported once (BR-INT-007) | The sample imported | The same file again; a file of the first row with the series and number in lower case and the NIT `01234567k`; a file with the first row twice; a file with a new series and number but the first row's authorisation; a file with a discarded row of the first import | `201` each | `rowCount` 0 and `skipped` both positions; skipped (the key ignores case and leading zeros); one stored, the second position skipped; skipped (the authorisation); imported again as a new pending row beside the discarded one (revised 2026-11-28, the user's decision; it was "skipped" before); as the owner role a second row with the same key, or the same authorisation, is refused by `dte_import_row_dte_uq` and `dte_import_row_authorization_uq`, and so is a third row of the re-imported DTE | api |
| TC-INT-002-04 | A later export shows an earlier DTE annulled | Row 1 of the sample recorded as an invoice (UC-INT-004); row 2 pending | A file with both rows `ANULADO` | `201` with `rowCount` 0, `annulled` both | Both earlier rows `ANULADO` with `satStatusChangedAt`, their versions and their batch's raised; UC-INT-003 shows row 1 `REGISTRADA` with `alert` `ANULADA_SAT_REGISTRADA` and row 2 `ANULADA_SAT`; two `dte_import_row.sat_annulled` WARNING, the first naming the invoice; a third import of the file annuls nothing again | api |
| TC-INT-002-05 | Validation | none | Each missing field; `issueDate` tomorrow and 2025-12-31; `total` 0 and 12.5; `vat` above the total; `vat` and `idp` summing above it; `series` `A 1`; `number` of 21; `authorization` `abc`; `issuerNit` `---`; `satStatus` `PENDIENTE`; `source` `XLSX`; 2 001 rows; `"status": "REGISTRADA"`; a name with a control character | `400 VALIDATION_FAILED` each | Each field error on its path (`rows[n].issueDate` …) with `min` or `max` where it applies, every error in one answer; nothing saved | api |
| TC-INT-002-06 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one batch; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One `audit_event` | api |
| TC-INT-002-07 | Tenant isolation and no permission | A DTE imported in tenant A; the auditor (`dte_import.read` only) | The same DTE imported in tenant B; as the auditor | `201` in B with the row stored (the key is per company); `403 AUTH_FORBIDDEN` with `dte_import.create` | Nothing of A changed | api |
| TC-INT-002-08 | Two imports at once | none | Two imports of overlapping files at once, several times | Both `201` | Each DTE stored once; the second batch's `skipped` names exactly the rows the first stored; never a `500` | api |
| TC-INT-002-09 | The database keeps the batch and its rows | A batch with a row | As the owner role: a change of a batch's file name or counts; a row inserted into an earlier batch; a change of a row's total, NIT, series or date; `sat_status` from `ANULADO` to `VIGENTE`; a row `DESCARTADA` without a reason, or back to `PENDIENTE`; a delete of each | The database refuses each | The guards and the checks name the failure; no delete grant | api |
| TC-INT-002-10 | A discarded DTE frees its key and its authorisation (BR-INT-007, revised 2026-11-28) | A row with an authorisation, discarded | Import its file again; discard that row and import the authorisation under another series and number; import the first file once more | `201` each | Imported again (`rowCount` 1, nothing skipped); imported again; skipped (a live row holds the authorisation); the DTE's rows `DESCARTADA`, `DESCARTADA`, `PENDIENTE`; as the owner role a row beside discarded twins only is accepted, one with a live twin's authorisation refused by `dte_import_row_authorization_uq`, and a discarded row taken back to `PENDIENTE` refused by the row's guard (a discard is final) | api |
| TC-INT-002-11 | An annulment by authorisation reaches a stored row only under its own NIT (Claude's choice 2026-11-28) | A stored `VIGENTE` row with an authorisation | A file row of another NIT with that authorisation, `ANULADO`; then one of the same NIT with that authorisation under another series and number, `ANULADO` | `201` each | The first skipped, `annulledCount` 0, the stored row `VIGENTE` at its version, no `dte_import_row.sat_annulled`; the second skipped and the stored row `ANULADO` with one `sat_annulled` event | api |

### UC-INT-003: See a batch and its analysed rows

**Goal:** The accountant sees, for each DTE of a batch, whether it can be recorded now and why not, and picks what to do with it.

**Description:** Returns the batch with a count per state and its rows, analysed now (BR-INT-004, "Entities", "The row analysis"), filtered, sorted and paged. The analysis runs on every read over the whole batch (at most 2 000 rows), so a state follows what changed since: a supplier approved or created, an invoice recorded by hand or voided, an order approved. The page "Lote de DTE recibidos" (`/integraciones/dte-recibidos/{id}`) shows the batch's header (file, period, imported by and when), the counts as tiles ("Listas", "Listas para registro masivo", "Con OC sugerida", "Excepciones", "Proveedor bloqueado", "Ya registradas", "Anuladas en SAT", "Registradas", "Descartadas"), a banner when some row has `alert` ("DTE con una factura vigente por revisar ({n}): anulados en SAT, o registrados con otro tipo de DTE o con un crédito fiscal que el DTE no da. Anule la factura."; until the fix round of slice 11a-1 it named the annulled ones only), the alert's tag on the row by its kind ("Factura vigente" for `ANULADA_SAT_REGISTRADA`, "Factura distinta" for `DUPLICADA_DIFIERE`), the filters, and the table: a box to pick a row ready for bulk (UC-INT-005), Estado, Emisor with its NIT under the name, Tipo, Serie-número, Fecha, Total, IVA, and Observaciones (the issues of the row as short texts, with the invoice, who recorded it and the suggested orders); below 1 600 px the type and the date show under the DTE and the IVA is left out ("Implementation Status"); a row's actions by state: "Registrar" (`LISTA`, `CON_OC`: UC-INT-004), "Descartar" (any but `REGISTRADA` with a live invoice and `DESCARTADA`: UC-INT-006), "Crear proveedor" (`SUPPLIER_UNKNOWN`, for `supplier.create`, opening the suppliers' list searched by the NIT), the invoice's link (`invoice`), the orders' links (`orders`); and "Registrar listas" (UC-INT-005) for the rows `bulkReady`.

**Revision 12c (slice 12c stage 2, BR-PUR-008):** an open order's pending amount, which a DTE's total is matched against (`matchingOrders`), prices each line's pending base units per the line's presentation (`pending × price / (1000 × factor)`, half up once per line), as UC-PUR-010 does. Tested by TC-INT-003-14.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a batch from the list, or after an import; filters; or after an action on a row |

**Preconditions:** Permission `dte_import.read`.

**Postconditions (Success):** none; a read (nothing is stored by the analysis).

**Rules:** BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005

**Revision, slice 14a (2026-12-10):** A row whose supplier BR-PAY-025 covers (OPCIONAL_SIMPLIFICADO, not paying its ISR directly, in mode AUTO or MANUAL) is no longer `BLOQUEADA` for `PAY_WITHHOLDING_NOT_AVAILABLE`: `ReceivedDteChecks`' `withholdingRequired` follows BR-PAY-010 as narrowed, so only NO_RESIDENTE, mode NO_APLICA with that regime, and AUTO or MANUAL with another regime stay blocked. TC-INT-003-15.

**Prototype:** `analyze` L7832-7845, the filters and KPIs of `VISTAS.partidasMasivasSAT` (L7919). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the batch |
| 2 | Web | Sends `GET /api/v1/dte-batches/{id}` with the filters, sort and page of the URL |
| 3 | System | Validates the parameters; in a read-only transaction reads the batch (E2: not found) and all its rows; asks `ReceivedDteChecks.check` for the rows that are `PENDIENTE` or `REGISTRADA` (and `SupplierInvoices.states` for the linked invoices); computes each row's state, issues, `bulkReady`, `alert`, `orders` and `expense` (BR-INT-004, BR-INT-005); for a `DUPLICADA` row it compares the live invoice's DTE type and IVA credit with the file's type and IVA and raises `DUPLICATE_DIFFERS` with `alert` `DUPLICADA_DIFIERE` on a difference ("The row analysis", row 4), changing nothing |
| 4 | System | Counts the rows per state (and `bulkReady`, `alert`), applies the filters, sorts and cuts the page |
| 5 | System | Answers `200` with the batch's shape, `counts`, and `rows` in the list shape; `ETag` the batch's version |
| 6 | Web | Shows the page; each issue as its text (`integrations.dte.issue.<CODE>` with its params) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.read` |

**E2: Batch not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E3: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the eight states, `bulkReady` or `alert` not a boolean: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `status` (repeatable: `LISTA`, `CON_OC`, `EXCEPCION`, `BLOQUEADA`, `DUPLICADA`, `ANULADA_SAT`, `REGISTRADA`, `DESCARTADA`), `bulkReady=true`, `alert=true`, `q` (contains, ignoring case and accents: the NIT, the issuer's name, the series, the number); kept in the URL. The counts are of the whole batch, not of the filtered rows |

**A2: A state changed since the last read** (at Step 3) (BR-INT-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A supplier created for an unknown NIT, or approved, turns the row from `EXCEPCION` or `BLOQUEADA` to `LISTA` or `CON_OC`; an invoice recorded by hand for the DTE turns it `DUPLICADA`; the void of a recorded row's invoice turns it back to `LISTA` (or another state), with the voided invoice in `invoice`; an order approved, or billed by another invoice, adds or removes the suggestion |

#### API Endpoint

`GET /api/v1/dte-batches/{id}`: synchronous. **A difference from `API_CONVENTIONS.md`, sections 1 and 5** (Claude's choice): the batch is returned with its `counts` and its `rows` in the list shape (`{ items, page }`) inside it, because the counts and the rows come from one analysis of the whole batch; splitting them would analyse it twice. **Offset pagination of `rows`** (`page`, `size` up to 200). Filter whitelist: `status` (repeatable), `bulkReady`, `alert` (booleans), `q` (1 to 100 characters). Sortable fields: `issueDate`, `position`, `issuer` (the issuer's name), `total`; default `issueDate` ascending, then `position`, then the id. The rows are read whole through `dte_import_row_batch_key` and sorted in memory (at most 2 000), so the sortable fields need no index (the exception to `backend/CLAUDE.md`, "Lists always have a sort", is the bounded batch). `ETag: "<batch version>"`.

**Counts:** COUNT in memory over the analysed batch (justified: the analysis reads every row of the batch anyway; at most 2 000 rows, read when a person opens the page). `rows.page.total` is the filtered count.

**Sample Response** `200`, `ETag: "3"`

```json
{ "id": "0194a1b0-1c00-7a10-8c01-000000000d01", "version": 3, "fileName": "DTE-recibidos-noviembre.csv", "rowCount": 37,
  "…": "the batch's shape",
  "counts": { "LISTA": 14, "bulkReady": 11, "CON_OC": 2, "EXCEPCION": 4, "BLOQUEADA": 1, "DUPLICADA": 1,
              "ANULADA_SAT": 1, "REGISTRADA": 12, "DESCARTADA": 2, "alert": 0 },
  "rows": { "items": [
    { "id": "…r01", "version": 1, "position": 1, "issuer": { "nit": "1234567K", "name": "Servicios de Limpieza, S.A." },
      "dteType": "FACT", "series": "A1B2C3D4", "number": "1234567890", "authorization": "a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b",
      "issueDate": "2026-11-03", "satStatus": "VIGENTE", "satStatusChangedAt": null, "currency": "GTQ",
      "total": 112000, "vat": 12000, "idp": null, "status": "LISTA", "bulkReady": true, "issues": [], "alert": null,
      "supplier": { "id": "…", "code": "PRV-2026-000004", "legalName": "Servicios de Limpieza, S.A.", "status": "ACTIVO" },
      "invoice": null, "orders": [],
      "expense": { "account": { "id": "…", "code": "612010103", "name": "Servicios de limpieza" }, "costCenter": null,
                   "vatCredit": true, "base": 100000, "vat": 12000 },
      "recordedAt": null, "recordedBy": null, "discardReason": null, "discardedAt": null, "discardedBy": null },
    { "id": "…r02", "version": 1, "position": 2, "issuer": { "nit": "7654321", "name": "Combustibles del Sur" },
      "…": "…", "status": "EXCEPCION", "bulkReady": false,
      "issues": [ { "code": "IDP_PRESENT", "params": { "idp": 4700 } } ], "supplier": { "…": "…" }, "expense": null } ],
    "page": { "size": 50, "hasNext": false, "total": 37 } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-003-01 | See a batch on screen | A batch the spec imports from a fixture of its own (`dte-recibidos-analisis.csv`) covering a ready row, an unknown NIT, an IDP row, an annulled row and a row of a pending supplier | Open it; filter "Excepciones"; search a NIT | The tiles with each count; the table with each row's state and its issue texts; the filters in the URL | "Crear proveedor" on the unknown NIT only for a user with `supplier.create`; "Registrar listas" counts the ready rows | e2e |
| TC-INT-003-02 | Each state and issue of the analysis | Suppliers: active `GENERAL_12` with a debit account; `PENDIENTE_VALIDACION`; active with mode `AUTO`; a NIT no supplier has; a live invoice of one supplier with series `A1`, number `9`; another with authorisation U; an approved order of 112 000 pending | One batch with a row per case: ready; annulled; series `a1` number `9` (another case); authorisation U with other series; unknown NIT; `NCRE`; `RDON`; `USD`; IDP 4 700; the pending supplier; the withholding supplier; total 112 000 of the order's supplier; a discarded row | `200` | States `LISTA`, `ANULADA_SAT`, `DUPLICADA` (`by` `SERIES_NUMBER`), `DUPLICADA` (`by` `AUTHORIZATION`), `EXCEPCION` (`SUPPLIER_UNKNOWN`, `NOTE_NOT_SUPPORTED`, `TYPE_NOT_SUPPORTED`, `CURRENCY_NOT_GTQ`, `IDP_PRESENT`), `BLOQUEADA` (`SUPPLIER_NOT_ACTIVE` with `status`; `SUPPLIER_WITHHOLDING` with `mode`, `regime`), `CON_OC` with the order in `orders`, `DESCARTADA`; a row with two findings lists both and takes the first state of the order; `counts` match | api |
| TC-INT-003-03 | The analysis follows the company's data | The batch of TC-INT-003-02 | Approve the pending supplier; record by hand (UC-PAY-003) the ready row's DTE; void it (UC-PAY-004); create a supplier for the unknown NIT and approve it; record the `CON_OC` row's order fully by another invoice | `GET` after each | The pending supplier's row `LISTA`; the ready row `DUPLICADA` naming the invoice, then `LISTA` again; the unknown NIT's row `LISTA` or `CON_OC`; the order's row `LISTA` with `OPEN_ORDERS` gone | No write: the batch's and rows' versions unchanged by the reads | api |
| TC-INT-003-04 | The order suggestion is to the cent | A supplier with three approved orders pending 112 000, 112 000 and 112 001 | A row of total 112 000; one of 112 001; one of 99 900 | `200` | `CON_OC` with the first two orders, oldest first; `CON_OC` with the third; `LISTA` with `OPEN_ORDERS` `count` 3 and `bulkReady` true | api |
| TC-INT-003-05 | What keeps a ready row out of bulk (BR-INT-005) | Active `GENERAL_12` suppliers: without a debit account; with a debit account that is a grouping account; whose account requires a project; whose account requires a cost centre, with and without a suggested cost centre, and with an inactive one; with its own IVA account beside the role's; a `PEQUENO` supplier; `SUPPLIERS` role named for all; (stage 2) one with its own payables account beside the role's, then made inactive | Rows: totals 112 000 with `vat` 12 000 for each; one with `vat` 11 999; one `FPEQ` of the `GENERAL_12` supplier with `vat` 0; one of the `PEQUENO` supplier with `vat` 0 and one with `vat` 12 000 | `200` | `NO_DEBIT_ACCOUNT`; `DEBIT_ACCOUNT_NOT_ALLOWED`; `DIMENSION_REQUIRED` `PROJECT`; `bulkReady` with the cost centre, `DIMENSION_REQUIRED` `COST_CENTER` without it, `COST_CENTER_INACTIVE`; `SUPPLIER_ACCOUNT_NOT_ALLOWED`; `VAT_DIFFERS` with `computed` 12000 and `file` 11999; the `FPEQ` `bulkReady` with `vatCredit` false; the `PEQUENO` with `vat` 0 `bulkReady`, the other `VAT_DIFFERS`; the inactive own payables account `ACCOUNT_INACTIVE` with its code, and a bulk of its row `409 INT_ROW_NOT_READY` with that issue (not a refusal at posting) | api |
| TC-INT-003-06 | An annulled DTE recorded as a live invoice | A live invoice of a DTE; its row of a later batch `ANULADO`; a row `REGISTRADA` whose `sat_status` a later import set `ANULADO` | `GET`; `alert=true` | The first `ANULADA_SAT` with `invoice` and `alert`; the second `REGISTRADA` with `alert` | `counts.alert` 2; `alert=true` lists both | api |
| TC-INT-003-07 | Default order, tie, sort, filters and pages | A batch of five rows, two of the same date | none; `sort=-total`; `sort=issuer`; `status=LISTA&status=CON_OC`; `bulkReady=true`; `q` a series in lower case; `size=2&page=2` | Date ascending, the tie by position; the sorts; the filtered rows | `counts` of the whole batch whatever the filter; `rows.page.total` the filtered count; no row repeated across pages | api |
| TC-INT-003-08 | Invalid parameters | none | `status=OTRO`; `bulkReady=si`; `sort=vat`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `param`; `SORT_FIELD_INVALID` with `allowed` `["issueDate","position","issuer","total"]`; `PAGE_SIZE_INVALID` | api |
| TC-INT-003-09 | Tenant isolation and no permission | A batch of tenant A; a supplier of tenant B with the NIT of A's row | `GET` A's batch as a user of B; as the treasurer; A's batch as A | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `dte_import.read`; in A, the row's NIT matches no supplier of A (`SUPPLIER_UNKNOWN`) | No supplier, invoice or order of B appears in A's analysis | api |
| TC-INT-003-10 | The analysis of a full batch is bounded | A batch of 2 000 rows over 300 suppliers | `GET` | `200` | The number of statements the read runs does not grow with the rows (one per kind of lookup, "The analysis' queries"); its time recorded with the build | api |
| TC-INT-003-11 | What a reader without the assumed codes sees (Claude's choice 2026-11-28, the security review's L2) | A batch with a `LISTA` row with `OPEN_ORDERS` and its expense, a `CON_OC` row, the two `BLOQUEADA` issues, a `DUPLICADA` row, an `ANULADA_SAT` row with its alert, a `VAT_DIFFERS` row, an IDP row and a USD row; a custom profile with `dte_import.read` only, and one with `supplier.read` too | `GET` as the accountant, as each profile | `200` each | States, issue codes, `bulkReady` and the batch's `counts` (with `alert`) the same for all three; without the codes: `supplier`, `expense`, `invoice`, `alert` `null`, `orders` `[]`, and the params of `OPEN_ORDERS`, `ORDER_MATCH`, `SUPPLIER_NOT_ACTIVE`, `SUPPLIER_WITHHOLDING`, `DUPLICATE_INVOICE` and `VAT_DIFFERS` `{}`, those of `IDP_PRESENT` and `CURRENCY_NOT_GTQ` (the file's) kept; with `supplier.read` the supplier's facts and the expense, not the invoice's or the orders' | api |
| TC-INT-003-12 | A duplicate whose live invoice differs from the DTE (the user, 2026-11-30; the security review of slice 11a-1, L1) | A `GENERAL_12` supplier with invoices recorded by hand (UC-PAY-003): `FACT` with credit (three), `FCAM` with credit (one by series and number, one by authorisation U, one whose DTE SAT shows annulled), `FACT` without credit, `FACT` with credit | One batch whose rows are those DTEs: `FPEQ` with IVA 0; `FACT` with IVA 0; `FACT`; `FACT` with IVA 12 000 (the same); `FPEQ` with IVA 0 (against the invoice without credit); `FACT` without IVA; authorisation U as `FACT` with other series; the annulled one as `FACT`. `GET` as the accountant, `alert=true`, and as a profile with `dte_import.read` only and one with `supplier.read` too | `200` each | `DUPLICADA` with `DUPLICATE_INVOICE` and `DUPLICATE_DIFFERS` `fields` `["dteType","vatCredit"]`, `["vatCredit"]`, `["dteType"]`, none, `["dteType"]`, none, `["dteType"]` (`by` `AUTHORIZATION`), each flagged with `alert` `DUPLICADA_DIFIERE` and naming its invoice; the annulled row `ANULADA_SAT` with `ANULADA_SAT_REGISTRADA` and no `DUPLICATE_DIFFERS`; `counts.alert` 6 and `alert=true` lists those six; for both profiles the same codes, `DUPLICATE_DIFFERS`' params `{}`, `alert` `null`, `counts.alert` 6; the invoices' versions unchanged | api |
| TC-INT-003-13 | A debit account an item controls (BR-INT-005, slice 12a stage 3) | A product naming 511010101 as cost; suppliers whose debit account is 511010101 and 612010109 | `purchasing.api.ReceivedDteChecks.check` for a DTE of each | The first's expense findings `[DEBIT_ACCOUNT_NOT_ALLOWED]`; the second's none | The same test as the record's (TC-PAY-003-35), so a row called ready is recorded; tested in `purchasing` | api |
| TC-INT-003-14 | An order line in boxes matched by its pending amount (slice 12c stage 2; BR-PUR-008) | An approved order with 2 `CAJA` of 24 at Q240.00, 30 units invoiced | `ReceivedDteChecks.check` of a DTE of the supplier for Q180.00 | `matchingOrders` holds the order with `pendingAmount` 18000 | Checked in `PurchasePresentationApiTest` (purchasing) | api |
| TC-INT-003-15 | A supplier whose ISR is withheld at payment is not blocked (BR-PAY-010 as narrowed; slice 14a) | Suppliers OPCIONAL_SIMPLIFICADO in AUTO, in MANUAL, with NO_APLICA, and UTILIDADES in AUTO | Analyse a row of each | The first two `LISTA` (the first `bulkReady`); the others `BLOQUEADA` with `SUPPLIER_WITHHOLDING` | | api |

### UC-INT-004: Record a row as a supplier invoice

**Goal:** The accountant records a received DTE as the company's supplier invoice, with its lines, its accounts, and the order it bills when there is one, without typing what SAT already says.

**Description:** From a `LISTA` or `CON_OC` row, the web opens the invoice form of UC-PAY-003 prefilled from the row: the supplier its NIT names, the DTE's series, number and authorisation, the invoice date (the DTE's issue date), "Crédito fiscal IVA" as the supplier's regime and the type allow it, and, for a `CON_OC` row with one order, the order with its pending lines (UC-PAY-003 A1); with no order, one `GASTO` line of the total on the supplier's debit account, which the user may change, split or turn into inventory lines. Those fields are read-only on the form but the lines, the branch, the dimensions and the notes. The endpoint takes the body of UC-PAY-003 unchanged; under the row's lock the system analyses the row again (BR-INT-004), checks that the body is the row's DTE (the supplier, series, number, authorisation, date and total, BR-INT-005; slice 11a-1, designed and built 2026-11-28: also the DTE type, which the form prefills from the row read-only), records the invoice through `purchasing.api.SupplierInvoices.record` in the same transaction (UC-PAY-003's rules applied unchanged: its posting, its stock, its order, its duplicate and credit checks, its audit), and links the row to the invoice (`REGISTRADA`). At commit the database's agreement check ("Triggers and checks") proves the link again; since slice 11a-1 stage 2 (migration `int_dte_row_invoice_type`, the coordinator's call 2026-11-30) it also compares the invoice's DTE type and the NIT the invoice copied at recording with the row's. **Slice 12b** (designed 2026-12-02): the invoice is recorded by UC-PAY-003's own code, so its inventory lines post to their products' inventory accounts, fixed under the products' locks, with the items' business lines (UC-PAY-003, "Revision 12b"); nothing else of this use case changes.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar" on a row of the batch's page; checks the prefilled invoice form; "Contabilizar"; confirms |

**Preconditions:** Permissions `dte_import.read`, `dte_import.create`, `supplier_invoice.read` and `supplier_invoice.post`, and those of UC-PAY-003's pickers. The row is `LISTA` or `CON_OC` now.

**Postconditions (Success):** UC-PAY-003's postconditions (the invoice `CONTABILIZADA`, its entry, stock movements, the order's status, the supplier's balance, the `audit_event` `supplier_invoice.record` written by purchasing and the ledger's `journal_entry.post`); the row `REGISTRADA` with `invoice_id`, `recorded_at`, `recorded_by` and its `version` one higher; the batch's `version` one higher; an `audit_event` `dte_import_row.record` (INFO) with the batch, the row's position, the DTE's NIT, series and number, the invoice's number, `mode` `ONE`, and since the 10b fix round `vat` (the IVA the invoice posted), `fileVat` (the file's, or `null`) and `vatDiffers`.

**Revision 19a stage 2 (text only):** the record goes through UC-PAY-003's own parser and record (`purchasing.api.SupplierInvoices`), so an `ACTIVO_FIJO` line typed on the form inherits its checks (whole units 1 to 100, an active class's asset account, BR-AST-007) and its posting creates the line's pending assets (BR-AST-005, UC-AST-004).

**Rules:** BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005; and, through purchasing, every rule of UC-PAY-003's `**Rules:**` line, unchanged

**Revision, slice 14a (2026-12-10):** A row of a supplier BR-PAY-025 covers records through UC-PAY-003 with its `isr_mode` and `isr_base` (the code is purchasing's own); the ISR is withheld later, at the invoice's payment (UC-PAY-008). TC-INT-004-10.

**Prototype:** "Conciliar" (the modal of the order, classification and debit account) and "Contabilizar revisadas" of `VISTAS.partidasMasivasSAT` (L8121-8124, L8148-8149). Deliberate differences: rows of "Prototype parity".

**Lock order:** the batch → the row → UC-PAY-003's order ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Registrar" on a `LISTA` or `CON_OC` row; the page "Registrar DTE como factura" (`/integraciones/dte-recibidos/{id}/filas/{rowId}/registrar`) shows the invoice form prefilled from the row, with the row's DTE above it (NIT, issuer, type, series, number, date, total, IVA) and the form's total against the DTE's; the user picks the branch, checks or changes the lines, clicks "Contabilizar" and confirms |
| 2 | Web | Sends `POST /api/v1/dte-batches/{id}/rows/{rowId}/record` with UC-PAY-003's body, `If-Match` the row's version and an `Idempotency-Key` |
| 3 | System | Checks `supplier_invoice.post` (E1); validates the body as UC-PAY-003 does (`SupplierInvoices.parse`, its E2) and computes its total from its lines (BR-PAY-009) |
| 4 | System | In one transaction: locks the batch (E2: not found) and the row of that batch `FOR NO KEY UPDATE` (E2); checks the row's version (E5); analyses the row again (`ReceivedDteChecks.check`); it must be `LISTA` or `CON_OC` (E3) |
| 5 | System | Checks the body is the row's DTE (E4): `supplierId` the supplier its NIT names; `dteSeries` and `dteNumber` the row's ignoring case; `dteAuthorization` the row's (required when the row has one; refused when it has none); `invoiceDate` the row's `issue_date`; the total of the lines the row's `total`; slice 11a-1 (designed and built 2026-11-28): `dteType` the row's `dte_type` (`FACT`, `FCAM` or `FPEQ`; prefilled on the form, read-only; TC-REP-001-12); `vatCredit` false when the DTE is an `FPEQ` (a small taxpayer's invoice gives no IVA credit, BR-TAX-016, whatever the supplier's regime on record) and when SAT's file gives the IVA as 0 (the user's decision 2026-11-28; a file without the IVA, `vat` `null`, is never a reason). Any other difference between the IVA the invoice will compute and the file's is allowed, and recorded in the audit event (step 7) |
| 6 | System | Records the invoice through `SupplierInvoices.record` (UC-PAY-003 steps 4 to 12 in this transaction, with its own locks, checks and audit event; its refusals answer unchanged, E6) |
| 7 | System | Sets the row `REGISTRADA` with the invoice (a conditional update on its version), raises the batch's `version`; inserts the `audit_event` `dte_import_row.record`; answers `200` with the row's shape (its `invoice` the new one) and `ETag` the row's version |
| 8 | Web | Shows "Se contabilizó la factura {número} con la partida {partida}." and returns to the batch's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.create`: `403` with `params.permission` = `dte_import.create`; with it but without `supplier_invoice.post` (checked by the service, as UC-SAL-003 E17 checks `bank.read`, and again by `SupplierInvoices.record`): `403` with `params.permission` = `supplier_invoice.post` |
| 2 | Web | "Registrar" is shown only to a holder of both |

**E2: Batch or row not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch or the row does not exist, belongs to another tenant, is not a UUID, or the row is of another batch: `404` |

**E3: The row cannot be recorded now** (at Step 4) `INT_ROW_STATUS_INVALID` (BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row's analysis now is not `LISTA` or `CON_OC`: discarded, recorded with a live invoice, annulled in SAT, already recorded by hand (`DUPLICADA`), an exception, or its supplier blocked. Answers `409` with `params.status` and `params.issues` (their codes); nothing is saved. Also after step 6, with the supplier still locked, when another live invoice records the DTE: `DUPLICADA` with `DUPLICATE_INVOICE`; the transaction rolls back (stage 2). Since the fix round of 10b purchasing itself refuses another live invoice of the authorisation (`PAY_DUPLICATE_AUTHORIZATION`, E6, BR-PAY-002 as widened), so this second line is not reached by any known interleaving |
| 2 | Web | Says why with the state's text, and reloads the batch |

**E4: The invoice is not the row's DTE** (at Step 5) `INT_ROW_MISMATCH` (BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field of the body differs from the row: answers `422` with `params.field` (`supplierId`, `dteSeries`, `dteNumber`, `dteAuthorization`, `invoiceDate`, `total`, since slice 11a-1 (built 2026-11-28) `dteType`, or `vatCredit`, the first in that order; `vatCredit` true on an `FPEQ` or when the file gives the IVA as 0) and `params.expected` (the row's value: an id, the text, a date or cents); nothing is saved and no number is taken. Also, after step 6 with the supplier still locked, when the supplier's NIT read under its lock is no longer the row's (it changed after the analysis): `supplierId` with `expected` the supplier the NIT names now, or `null`; the transaction rolls back (stage 2) |
| 2 | Web | The prefilled fields are read-only, so only the lines' total can differ: the form shows the difference against the DTE's total before "Contabilizar" is enabled |

**E5: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` is not the row's version (it was recorded, discarded or found annulled since): `412 VERSION_CONFLICT`; missing: `428 VERSION_REQUIRED`; nothing is saved |
| 2 | Web | Reloads the batch and asks the user to review |

**E6: Purchasing refuses the invoice** (at Step 6) `VALIDATION_FAILED`, `PAY_SUPPLIER_NOT_ACTIVE`, `PAY_WITHHOLDING_NOT_AVAILABLE`, `PAY_VAT_CREDIT_NOT_ALLOWED`, `PAY_ORDER_NOT_OPEN`, `PAY_QUANTITY_ABOVE_PENDING`, `PAY_DUPLICATE_INVOICE`, `PAY_DUPLICATE_AUTHORIZATION`, `PAY_CREDIT_LIMIT_EXCEEDED`, `PAY_SYSTEM_ACCOUNT_MISSING`, `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE`, `INV_MOVEMENT_BEFORE_LAST` (BR-PAY-002, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-PAY-003's error flows E2 to E13, E16 and (since the 10b fix round) E17, unchanged, with their statuses and params (a supplier stopped since the analysis, read under its lock; the same DTE recorded by hand at the same moment, refused by BR-PAY-002's checks or indexes: by its series and number, or by its authorisation whatever the supplier, `PAY_DUPLICATE_AUTHORIZATION` without `params.invoice` when the index refused it at the insert). The whole transaction rolls back: no invoice, entry, movement or number, the row `PENDIENTE` Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the code's text as the invoice form does, keeping the form's values |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-003 E14: the same key and body answer the stored `200` again, with no second invoice, entry, movement or number |

**E8: Waited too long for a lock** (at Steps 4 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another writer of the batch (a bulk record, an import that annuls one of its rows), or of the order, the supplier, the counters or the period, holds its lock past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A `CON_OC` row** (at Step 1) (BR-PUR-004, BR-PUR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With one suggested order, the form comes with that order picked (UC-PAY-003 A1); with several, "Facturar una OC" offers them first; the user may also bill another open order of the supplier or none |
| 2 | System | Step 6 bills the order as UC-PAY-003 does; the row's link and audit are the same |

**A2: Recorded again after its invoice was voided** (at Step 4) (BR-PAY-002, BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `REGISTRADA` row whose invoice is `ANULADA` (UC-PAY-004) is analysed as pending; recording it links the new invoice in place of the voided one (the database allows it only then); the audit event names both numbers |

**A3: The supplier is unknown** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On an `EXCEPCION` row with `SUPPLIER_UNKNOWN`, a holder of `supplier.create` clicks "Crear proveedor": the suppliers' list opens searched by the NIT, from which "Nuevo proveedor" (UC-SUP-003) is reached; once the supplier is approved (UC-SUP-005, UC-SUP-006), the row is `LISTA` or `CON_OC` on the next read. The supplier is never created by the import or the record |

**A4: The invoice waits for an authorisation** (at Step 6) (BR-INT-005 as revised, BR-PAY-021; slice 12c stage 3, list approved by the user 2026-12-07, c-63 a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice bills an order and differs from it (UC-PAY-003 A5): it is recorded `PENDIENTE_AUTORIZACION`, and the row is `REGISTRADA`, linked to it, as with a posted invoice. A waiting invoice is live for the analysis (UC-INT-003: the row is `REGISTRADA`, it cannot be discarded, E4 of UC-INT-006) |
| 2 | System | Once the invoice is discarded (UC-PAY-015), the row is analysed as pending again, as after a void (A2), and recorded again in its place; once authorised (UC-PAY-012), nothing changes for the row |

#### API Endpoint

`POST /api/v1/dte-batches/{id}/rows/{rowId}/record`: synchronous. **`If-Match` required** (the row's version; the page sends it itself, `header: { 'If-Match': … }`, since the web's interceptor keys a version by the path's `id`, which here is the batch's, `web/CLAUDE.md`, "API client"). **`Idempotency-Key` required** (it posts an entry, moves stock and takes numbers). Body: exactly UC-PAY-003's (`UseCase-PAY.md`, UC-PAY-003, "API Endpoint"), validated by purchasing. Answer: `200` with the row's shape and `ETag`; the invoice is read at `GET /api/v1/supplier-invoices/{invoice.id}` (UC-PAY-002).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** (row 1 of UC-INT-003's sample)

```json
{ "supplierId": "0193c1a0-2b00-7a10-8c01-000000000s04", "dteSeries": "A1B2C3D4", "dteNumber": "1234567890",
  "dteAuthorization": "a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b", "invoiceDate": "2026-11-03",
  "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "vatCredit": true,
  "lines": [ { "kind": "GASTO", "description": "Servicio de limpieza de oficinas, noviembre",
               "accountId": "0193a5c2-8a00-7b10-9c01-0000000006e3", "quantity": 1000, "unitPrice": 112000 } ] }
```

**Sample Response** `200`, `ETag: "2"`: the row with `version` 2, `status` `REGISTRADA`, `bulkReady` false, `invoice` `{ "id": "…", "number": "CMP-2026-000031", "status": "CONTABILIZADA" }`, `recordedAt`, `recordedBy`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `INT_ROW_STATUS_INVALID` (409), `INT_ROW_MISMATCH` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), UC-PAY-003's codes (`PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_WITHHOLDING_NOT_AVAILABLE` (422), `PAY_VAT_CREDIT_NOT_ALLOWED` (422), `PAY_ORDER_NOT_OPEN` (409), `PAY_QUANTITY_ABOVE_PENDING` (422), `PAY_DUPLICATE_INVOICE` (409), `PAY_DUPLICATE_AUTHORIZATION` (409), `PAY_CREDIT_LIMIT_EXCEEDED` (422), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `INV_MOVEMENT_BEFORE_LAST` (409)), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The tests of the change to `purchasing` (`purchasing.api.SupplierInvoices.parse` and `record`) are written here and under UC-INT-005, not under UC-PAY-003, whose built status does not change: UC-PAY-003's own test cases still cover its rules, and these prove the same rules hold when integrations records.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-004-01 | Record a row through the prefilled form on screen | The accountant; a batch the spec imports with a ready row of a seeded active `GENERAL_12` supplier with a debit account | "Registrar" on the row; the branch; "Contabilizar", confirm | The notice with the CMP and the entry's numbers; the batch's page with the row "Registrada" and its invoice's link | The form came with the supplier, series, number, authorisation and date read-only and one Gasto line of the total; in `finally` the invoice is voided as the finance manager and the row discarded | e2e |
| TC-INT-004-02 | The row is linked and the invoice is UC-PAY-003's | A `LISTA` row of a `GENERAL_12` supplier with 30 credit days | The sample request with `If-Match: "1"` | `200`, `ETag: "2"` | The row `REGISTRADA` naming the invoice; the invoice `CONTABILIZADA` with the row's series, number, authorisation and date, `dueDate` + 30, its `CO` entry (expense 100000, IVA 12000, payables 112000), `supplier_balance` raised; the batch's version raised; one `dte_import_row.record` INFO with `mode` `ONE` and the invoice's number, and purchasing's `supplier_invoice.record` and the ledger's `journal_entry.post` | api |
| TC-INT-004-03 | A `CON_OC` row bills its order | An approved order of one `GASTO` line pending 112 000; its supplier's row of total 112 000 | The body with `purchaseOrderId` and the `orderLineNo` at its pending quantity | `200` | The order `FACTURADA`; the row `REGISTRADA` (an order's inventory lines and their `COMPRA` movements are UC-PAY-003's own path through the same `record`, tested by TC-PAY-003-02, 06, 07) | api |
| TC-INT-004-04 | The body must be the row's DTE (BR-INT-005) | A `LISTA` row with an authorisation; an `FPEQ` row of a `GENERAL_12` supplier | Another active supplier; series `X`; number `1`; `dteAuthorization` absent; another authorisation; the date a day before; lines totalling 111 999; on the `FPEQ` row `vatCredit` true; the series and number in lower case | `422 INT_ROW_MISMATCH` with `field` and `expected` seven times (`vatCredit` with `expected` false); `200` for the last | Nothing saved and no number taken by the refusals (the next invoice takes the number they would have) | api |
| TC-INT-004-05 | Rows that cannot be recorded | Rows `DESCARTADA`, `REGISTRADA` (live invoice), `ANULADA_SAT`, `DUPLICADA`, `EXCEPCION` (IDP), `BLOQUEADA` (pending supplier) | Record each with a body of its DTE | `409 INT_ROW_STATUS_INVALID` with `status` and `issues` six times | Nothing saved | api |
| TC-INT-004-06 | Purchasing's refusals pass through unchanged | `LISTA` rows; then, before recording: the supplier blocked; its credit limit below its balance plus the total; the period of the date closed, and since slice 13b the current month's too (refused for the current month); the line's account requiring a project; the same DTE recorded by hand (UC-PAY-003) with another authorisation | Record each | `409 INT_ROW_STATUS_INVALID` with `BLOQUEADA` for the blocked supplier (the analysis sees it first; a block between the analysis and purchasing's lock answers `422 PAY_SUPPLIER_NOT_ACTIVE`); `422 PAY_CREDIT_LIMIT_EXCEEDED`; `409 JRN_PERIOD_CLOSED`; `422 JRN_LINE_DIMENSION_REQUIRED`; `409 INT_ROW_STATUS_INVALID` with `DUPLICADA` | No invoice, entry or number for any; the rows `PENDIENTE`, versions unchanged | api |
| TC-INT-004-07 | Stale and missing version | A `LISTA` row read at version 1, then discarded by another user (version 2) | Record with `If-Match: "1"`; without `If-Match` | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Nothing saved | api |
| TC-INT-004-08 | Idempotent replay | A `LISTA` row | The same key and body twice; the same key with another body; no key | The stored `200` twice, one invoice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One invoice, one entry, one `CMP` and one `CO` number, one `dte_import_row.record` | api |
| TC-INT-004-09 | Permissions | A holder of `dte_import.create` without `supplier_invoice.post`; the auditor | Record a row as each | `403 AUTH_FORBIDDEN` with `supplier_invoice.post`; `403` with `dte_import.create` | Nothing saved; `SupplierInvoices.record` called without `supplier_invoice.post` refuses on its own (checked in this test case's api test, calling `purchasing.api.SupplierInvoices` directly; no unit test in purchasing) | api |
| TC-INT-004-10 | Tenant isolation | A batch and a row of tenant A | As a user of B: record A's row; record B's row under A's batch id; B's row with A's supplier in the body | `404 RESOURCE_NOT_FOUND` twice; `422 INT_ROW_MISMATCH` with `field` `supplierId` (A's supplier is not B's, so purchasing would answer `REFERENCE_NOT_FOUND` after) | Nothing saved in either tenant | api |
| TC-INT-004-11 | Concurrency and no deadlock | Two `LISTA` rows of one batch, of suppliers S1 and S2; a direct invoice of S2 (UC-PAY-003) | The same row recorded twice at once (two keys); then one row recorded, a bulk of the batch's other ready rows (UC-INT-005) and the direct invoice at once, several times; the same DTE recorded by hand meanwhile, by its series and number, then by its authorisation with another series | One `200` and one `412` (or `409 INT_ROW_STATUS_INVALID`); all three succeed in some order or answer their codes; `409 PAY_DUPLICATE_INVOICE`, then (since the 10b fix round, purchasing's E17) `409 PAY_DUPLICATE_AUTHORIZATION` naming the hand invoice | Never a deadlock or a `500`; the rows and the invoices consistent | api |
| TC-INT-004-12 | Recorded again after its invoice was voided | A row recorded, its invoice voided (UC-PAY-004) | `GET` the batch; record it again | The row `LISTA` with the voided invoice in `invoice`; `200` | The row names the new invoice; the audit event names both numbers; as the owner role, relinking a row whose invoice is live is refused | api |
| TC-INT-004-13 | The database keeps the row and its invoice together | A recorded row | As the owner role: the row linked to an invoice of another supplier, series, number, date, total or authorisation; to a voided invoice; a second row naming the same invoice; the row `REGISTRADA` without `invoice_id` | The database refuses each at commit or at once | `dte_import_row_invoice_key` and the deferred agreement check name the failure | api |
| TC-INT-004-14 | What the commit-time check refuses is a code first (stage 2) | A row recorded, its invoice voided, then its supplier's NIT changed; then another supplier with the row's NIT | Record it again with the old supplier; then with the old supplier once another has the NIT; then with the new one | `409 INT_ROW_STATUS_INVALID` `EXCEPCION` with `SUPPLIER_UNKNOWN`; `422 INT_ROW_MISMATCH` with `supplierId` and `expected` the new supplier; `200` | Never a `500` from `dte_import_row_invoice_check`; the race of the NIT changed while the record waits for the supplier's lock is TC-INT-004-11 (`422 INT_ROW_MISMATCH`, `expected` `null`) | api |
| TC-INT-004-15 | A hand record and a DTE record of one authorisation at once (BR-PAY-002 as widened 2026-11-28) | Suppliers S1 (the row's) and S2; the year's `CMP` counter held while both records wait for it, then released, in either order; then both at once, several times | Record the row with authorisation X; record X by hand for S2 (UC-PAY-003) | The first `200` (or `201`), the other `409 PAY_DUPLICATE_AUTHORIZATION` without `params.invoice` (the index at the insert); the row `REGISTRADA`, or `PENDIENTE` when the hand record won | One invoice of X each time; never a `500`; `supplier_balance_drift()` empty | api |
| TC-INT-004-16 | No IVA credit the DTE gives as 0, and the IVA on record (the user's decision 2026-11-28) | `LISTA` rows of a `GENERAL_12` supplier with `vat` 0, `vat` `null` and `vat` 11 999 | Record the first with `vatCredit` true, then false; the second with `vatCredit` true; the third with `vatCredit` true | `422 INT_ROW_MISMATCH` with `field` `vatCredit` and `expected` false, no number taken; `200`; `200`; `200` | Each `dte_import_row.record` has `vat` (0, 12000, 12000), `fileVat` (0, `null`, 11999) and `vatDiffers` (false, false, true) | api |
| TC-INT-004-17 | The database compares the row's NIT with its supplier's and with the NIT its invoice copied (slice 11a-1 stage 2, BR-INT-005) | A `LISTA` row and an invoice of its DTE, the invoice's copied `supplier_nit` forged to another NIT as the owner role (its guard and check lifted for that one statement); a second row and its untouched invoice; a third row and its invoice, whose supplier's NIT then changes | As the owner role: link each row to its invoice | The first and the third refused at commit, each row still `PENDIENTE`; the second linked | The deferred agreement check names each failure: the first only by the copied-NIT clause (the supplier's NIT still matches), the third only by the supplier's-NIT clause (the copy still matches) | api |
| TC-INT-004-18 | A received DTE recorded with a product not for purchase (revision 12a-2, stage 2; UC-PAY-003 E19 through UC-INT-004) | A ready row recorded with an inventory line of a good turned off | Record it | `422 INV_PRODUCT_NOT_FOR_PURCHASE` | The row stays ready | api |
| TC-INT-004-19 | A row recorded as a waiting invoice, and freed by its discard (A4, slice 12c stage 3, list approved by the user 2026-12-07) | A DTE of Q1,232.00 of a supplier with an approved order of one expense line at Q1,120.00 | Record the row billing the order's line at the DTE's price; discard the row; discard the invoice (UC-PAY-015); record the row again as an expense | `200` `REGISTRADA` with the invoice `PENDIENTE_AUTORIZACION`; `409 INT_ROW_STATUS_INVALID`; `200`; `200` with a new invoice `CONTABILIZADA` | No entry for the waiting invoice; drift empty; the analysis says `REGISTRADA` while it waits, pending after the discard (its invoice `DESCARTADA`); the row names the new invoice; the order `APROBADA` | api |



### UC-INT-005: Record the ready rows in bulk as expense invoices

**Goal:** The accountant records at once the received DTEs that need no decision (a service or expense of a known supplier, no order, the IVA as SAT shows it) as supplier invoices.

**Description:** Records up to 50 rows of one batch, each `LISTA` and `bulkReady` (BR-INT-005), as one supplier invoice each, all in one transaction through `purchasing.api.SupplierInvoices.recordExpenses`: one `GASTO` line of the DTE's total on the supplier's debit account (quantity 1, unit price the total, description "DTE {serie}-{número} {emisor}", its control and Unicode format characters (category Cf: the bidirectional controls, the zero-width ones) as spaces, cut at 200 characters, never inside one (Claude's choice 2026-11-28)), IVA credit when the supplier is `GENERAL_12` and the type is not `FPEQ` (BR-PAY-008, BR-TAX-016), since slice 11a-1 (designed and built 2026-11-28) the DTE type the row's (TC-REP-001-13), the invoice date the DTE's, the branch the request names, the supplier's suggested cost centre, no business line, project, order or notes. Every rule of UC-PAY-003 applies to each invoice. **All or nothing** (Claude's choice): the invoices' invariants are checked by deferred triggers at commit and the idempotent answer commits with the work, so a row cannot be refused alone inside the request; a row that is no longer ready, or that purchasing or the ledger refuses (a credit limit, a closed period, a supplier stopped since), refuses the whole request naming it, and the user records the others again without it. The analysis makes those refusals rare: it is the same test, run on the same data. The web sends the rows the user picked on the batch's page that are still ready, or every ready row of the batch when none is picked (the user's decision 2026-11-28, fix round of 10b), in requests of 50, one after the other, each with its own key and the batch's new version.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | On the batch's page, optionally picks rows ready for bulk (a box on each, one in the header for the shown page's); "Registrar elegidas ({n})", or "Registrar listas ({n})" with none picked; picks the branch; checks the summary (how many invoices, their total, base and IVA, by supplier and in all); "Registrar"; confirms |

**Preconditions:** Permissions `dte_import.read`, `dte_import.create`, `supplier_invoice.read` and `supplier_invoice.post`. The rows are `LISTA` and `bulkReady` now.

**Postconditions (Success):** One invoice `CONTABILIZADA` per row with its entry `CO`, each with UC-PAY-003's postconditions (purchasing's `supplier_invoice.record` and the ledger's `journal_entry.post` per invoice; no stock, no order); each row `REGISTRADA` with its invoice and its `version` one higher; the batch's `version` one higher; an `audit_event` `dte_import_row.record` (INFO) per row with `mode` `BULK`.

**Rules:** BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005; and, through purchasing, every rule of UC-PAY-003's `**Rules:**` line, unchanged

**Revision, slice 14a (2026-12-10):** The bulk record does the same through the same code: a ready row of such a supplier is recorded with its mode and base. TC-INT-005-17.

**Prototype:** "Generar prepartidas" and "Contabilizar revisadas" of `VISTAS.partidasMasivasSAT` (`build44` L8105-8116, L8121-8124). Deliberate differences: rows of "Prototype parity".

**Lock order:** the batch → its rows in id order → every supplier of the request in id order → the branch and the cost centres → per invoice the `CMP` counter and `Postings.post` ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks none, some or all of the rows `bulkReady` on the batch's page (the picks are kept across its pages and filters until recorded or cleared; the header's box picks or clears the shown page's ready rows) and clicks "Registrar elegidas ({n})", or "Registrar listas ({n})" when none is picked; the dialog reads the rows `bulkReady` now and takes the picked ones among them, or all of them with none picked, saying which (and how many picked rows are no longer ready, left out); it asks for the branch (Sucursal, required) and shows those rows with their supplier, account, cost centre, base, IVA and total, the sums by supplier and the grand sums; "Registrar"; the confirmation says each DTE becomes a posted invoice; confirms |
| 2 | Web | Sends `POST /api/v1/dte-batches/{id}/record` with the branch and the first 50 of those rows' ids, `If-Match` the batch's version and an `Idempotency-Key`; then the next 50 with the new version, until none is left or one is refused |
| 3 | System | Checks `supplier_invoice.post` (E1); validates the body (E2) |
| 4 | System | In one transaction: locks the batch (E3) and checks its version (E6); locks its rows named, in id order (E2 when one is not of the batch); analyses them again (`ReceivedDteChecks.check`); each must be `LISTA` and `bulkReady` (E4) |
| 5 | System | Builds each row's invoice (above) and records them through `SupplierInvoices.recordExpenses` (the suppliers locked first in id order, then each invoice as UC-PAY-003 steps 5 to 12 in row order); a refusal of any (E5) rolls the whole request back |
| 6 | System | Sets each row `REGISTRADA` with its invoice; raises the batch's `version`; inserts the `audit_event`s; answers `200` with the batch's shape (without `rows`), `ETag`, and `recorded: [{ rowId, position, invoice: { id, number } }]` |
| 7 | Web | After the last request shows "Se registraron {n} facturas." and reloads the batch |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.create`: `403` with `params.permission` = `dte_import.create`; without `supplier_invoice.post` (checked by the service and by `recordExpenses`): `403` with `params.permission` = `supplier_invoice.post` |
| 2 | Web | "Registrar listas" is shown only to a holder of both |

**E2: Invalid body** (at Steps 3 and 4) `VALIDATION_FAILED` (BR-INT-005, BR-PAY-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`branchId`, `rowIds`), `INVALID_FORMAT` (an id not a UUID), `OUT_OF_RANGE` (`rowIds` empty or over 50, `params.max` 50), `NOT_UNIQUE` (an id named twice, on the second), `REFERENCE_NOT_FOUND` (`rowIds[n]` not a row of the batch; `branchId` not a branch of the company), `REFERENCE_INACTIVE` (the branch inactive), `UNKNOWN_FIELD` (any other field: the lines, the accounts and the dates are not the request's) |
| 2 | Web | Sends only the rows it shows and the active branches |

**E3: Batch not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch does not exist, belongs to another tenant, or is not a UUID: `404` |

**E4: A row is no longer ready** (at Step 4) `INT_ROW_NOT_READY` (BR-INT-004, BR-INT-005, BR-SUP-003, BR-PAY-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A named row's analysis now is not `LISTA` with `bulkReady` (recorded or discarded since, duplicated by a hand-recorded invoice, its supplier stopped, an order approved that matches it, its account changed). Answers `409` with `params.row` (its position), `params.rowId`, `params.status` and `params.issues`; nothing is recorded. Also after step 5, with the suppliers still locked: another live invoice of the DTE (`DUPLICADA`, `DUPLICATE_INVOICE`; since the fix round of 10b purchasing refuses one of the authorisation itself, E5 with `reason` `PAY_DUPLICATE_AUTHORIZATION`), or the supplier's NIT changed (`EXCEPCION` with `SUPPLIER_UNKNOWN` when no supplier has it now, else `LISTA` with no issue: another supplier has it); the transaction rolls back (stage 2) |
| 2 | Web | Reloads the batch, says which row and why, and offers "Registrar listas" again with the rows ready now |

**E5: Purchasing or the ledger refuses one invoice** (at Step 5) `INT_BULK_ROW_REFUSED` (BR-INT-005, BR-PAY-002, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `recordExpenses` refused the invoice of one row with one of UC-PAY-003's codes (`PAY_SUPPLIER_NOT_ACTIVE`, `PAY_WITHHOLDING_NOT_AVAILABLE`, `PAY_DUPLICATE_INVOICE`, `PAY_DUPLICATE_AUTHORIZATION` (since the 10b fix round; `reasonParams` without `invoice` when the index refused it at the insert), `PAY_CREDIT_LIMIT_EXCEEDED` (the supplier's invoices of the request count one after the other against its limit), `PAY_SYSTEM_ACCOUNT_MISSING`, `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE`, `VALIDATION_FAILED` on a reference). Answers `422` with `params.row` (its position), `params.rowId`, `params.reason` (that code) and `params.reasonParams` (that code's params; for `VALIDATION_FAILED`, which has none, its `fieldErrors` as `[{ field, code, params }]`); the whole transaction rolls back: no invoice, entry or number for any row. A lock timeout stays `503` and a missing permission `403` |
| 2 | Web | Shows "La fila {row} no se pudo registrar:" and the reason's own text with its params; offers to record the others without it |

**E6: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` is not the batch's version (a row of it was recorded, discarded or found annulled since): `412 VERSION_CONFLICT`; missing: `428 VERSION_REQUIRED`; nothing is recorded |
| 2 | Web | Reloads the batch and shows the dialog again with the rows ready now |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-003 E14: the same key and body answer the stored `200` again, with no second invoice or number |

**E8: Waited too long for a lock** (at Steps 4 and 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another writer of the batch, of a supplier, of the counters or of a period holds its lock past the lock timeout: nothing is recorded, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: More than 50 ready rows** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends them in requests of 50 in row order; after a refusal (E4, E5) it stops, says how many were recorded, and reloads the batch. The cap keeps one request's hold on the `CMP` and `CO` counters short (other invoices of the company wait for it; the role's lock timeout is 5 s) |

**A2: Several rows of one supplier** (at Step 5) (BR-PAY-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is locked once; its credit limit is checked invoice after invoice with the balance the earlier ones raised |

**A3: A supplier with open orders** (at Step 5) (BR-INT-005 as revised, BR-PAY-021; slice 12c stage 3, list approved by the user 2026-12-07, the list's decision 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row whose supplier has an order open for invoicing (`OPEN_ORDERS`: none matched the DTE to the cent, else the row would be `CON_OC` and not in a bulk) is recorded as its one-line expense invoice, but `PENDIENTE_AUTORIZACION` with the difference `OPEN_ORDER_NOT_BILLED` (UC-PAY-003 A5, without an order): no entry, no credit used, its number taken, its round submitted by the accountant. The row is `REGISTRADA`, linked to it |
| 2 | User | The authoriser either confirms it is not for an order (UC-PAY-012: it posts as the expense it is) or rejects it, and the accountant discards it (UC-PAY-015) and records the row through the form, billing its order (UC-INT-004) |

#### API Endpoint

`POST /api/v1/dte-batches/{id}/record`: synchronous. **`If-Match` required** (the batch's version). **`Idempotency-Key` required** (it posts entries and takes numbers). Body: `branchId` (UUID), `rowIds` (1 to 50 row ids of the batch, distinct). **Request limit:** 50 rows. Answer `200`: the batch's shape without `rows`, with `recorded`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01",
  "rowIds": [ "0194a1b0-1c00-7a10-8c01-0000000000r1", "0194a1b0-1c00-7a10-8c01-0000000000r5" ] }
```

**Sample Response** `200`, `ETag: "4"`

```json
{ "id": "0194a1b0-1c00-7a10-8c01-000000000d01", "version": 4, "…": "the batch's shape",
  "recorded": [ { "rowId": "…r1", "position": 1, "invoice": { "id": "…", "number": "CMP-2026-000032" } },
                { "rowId": "…r5", "position": 5, "invoice": { "id": "…", "number": "CMP-2026-000033" } } ] }
```

A refusal (E5) `422`: `{ "code": "INT_BULK_ROW_REFUSED", "params": { "row": 5, "rowId": "…r5", "reason": "PAY_CREDIT_LIMIT_EXCEEDED", "reasonParams": { "limit": 1000000, "balance": 950000, "total": 112000 } }, "fieldErrors": [], "traceId": "…" }`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `INT_ROW_NOT_READY` (409), `INT_BULK_ROW_REFUSED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-005-01 | Record the ready rows on screen | The accountant; a batch the spec imports with three ready rows of seeded suppliers and one exception | "Registrar listas (3)", the branch, "Registrar", confirm | The notice "Se registraron 3 facturas."; the three rows "Registrada", the exception untouched | The dialog's sums matched the rows; in `finally` the invoices are voided as the finance manager and the rows discarded | e2e |
| TC-INT-005-02 | Each row becomes a one-line expense invoice | Three `bulkReady` rows: two of a `GENERAL_12` supplier with a suggested cost centre, one `FPEQ` of a `PEQUENO` supplier | Record the three | `200` with three `recorded` | Each invoice `CONTABILIZADA`, one `GASTO` line on the supplier's debit account of quantity 1000 and unit price the total, its description "DTE {serie}-{número} {emisor}", the branch sent, the supplier's cost centre, no order, no stock movement; IVA credit and an IVA line on the first two, none on the third; dated each DTE's date; numbers in row order; the batch's version raised once; three `dte_import_row.record` with `mode` `BULK` and three `supplier_invoice.record` | api |
| TC-INT-005-03 | A row no longer ready refuses the request | Three `bulkReady` rows; the second's DTE then recorded by hand (UC-PAY-003) | Record the three | `409 INT_ROW_NOT_READY` with `row` 2, `status` `DUPLICADA` | No invoice for rows 1 and 3, no number taken | api |
| TC-INT-005-04 | A refusal at posting refuses the request | `bulkReady` rows: two of a supplier whose credit limit leaves room for one; then, for another request on 1 December, a row of the open previous day and a row whose date's period is closed since the read, with the current month closed too (since slice 13b a closed month alone posts late, BR-JRN-018) | Record each set | `422 INT_BULK_ROW_REFUSED` with `row` the second of that supplier, `reason` `PAY_CREDIT_LIMIT_EXCEEDED` and its `reasonParams`; then with `reason` `JRN_PERIOD_CLOSED` for the current month | Nothing recorded by either: no invoice, entry, CMP or CO number; the rows `PENDIENTE` | api |
| TC-INT-005-05 | Validation | none | No `branchId`; `rowIds` empty; 51 ids; an id twice; an id of another batch; an inactive branch; a `lines` field | `400 VALIDATION_FAILED` each | `REQUIRED`, `OUT_OF_RANGE` with `max` 50, `NOT_UNIQUE`, `REFERENCE_NOT_FOUND` on `rowIds[n]`, `REFERENCE_INACTIVE` on `branchId`, `UNKNOWN_FIELD`; nothing recorded | api |
| TC-INT-005-06 | Stale and missing version | A batch at version 3; one of its rows discarded by another user (version 4) | Record with `If-Match: "3"`; without it | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Nothing recorded | api |
| TC-INT-005-07 | Idempotent replay | Two `bulkReady` rows | The same key and body twice; the same key with another body | The stored `200` twice; `422 IDEMPOTENCY_KEY_REUSED` | Two invoices, two `CMP` and two `CO` numbers in all | api |
| TC-INT-005-08 | Permissions and tenant isolation | A batch of tenant A; a holder of `dte_import.create` without `supplier_invoice.post` | As B, record A's batch; as that holder | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `supplier_invoice.post` | Nothing saved in either tenant; `recordExpenses` without the permission refuses on its own (checked in TC-INT-004-09's api test, calling `purchasing.api.SupplierInvoices` directly) | api |
| TC-INT-005-09 | No deadlock with the company's other invoices | A bulk of rows of suppliers S1, S2, S3; at the same time a direct invoice of S3 billing an order (UC-PAY-003), a void of an invoice of S1 (UC-PAY-004) and a record of another batch's row of S2 (UC-INT-004) | All at once, several times | Each `200`, or its code, or `503` with `Retry-After` | Never a deadlock or a `500`; the suppliers' balances equal their live invoices less their posted payments (`supplier_balance_drift()` empty) | api |
| TC-INT-005-10 | Ready rows of one supplier against its limit | A supplier with limit 300 000 and balance 0; three of its `bulkReady` rows of 100 000 each, then a fourth | Record the three; then the fourth | `200`; `422 INT_BULK_ROW_REFUSED` with `reason` `PAY_CREDIT_LIMIT_EXCEEDED` | The balance 300 000 after the first request | api |
| TC-INT-005-11 | A bulk across two years (stage 2) | The test clock on 2027-01-05; rows of two suppliers dated 2027-01-04 and 2026-12-30, alternating; then two batches of four suppliers, one January first and one December first, recorded at once several times | Record the four; then both batches at once | `200`; both `200` each time | `CMP-2027-000001`, `CMP-2026-000001`, `CMP-2027-000002`, `CMP-2026-000002` in row order, the 2026 invoices recorded first (purchasing's audit events in their order); never a `503` (a deadlock: 40P01 answers `503`) | api |
| TC-INT-005-12 | A bulk of 50 rows, timed (stage 2) | 50 `bulkReady` rows over ten suppliers | Record them | `200` | Under the role's 5 s lock timeout, the time printed with the build; 50 invoices; `supplier_balance_drift()` empty | api |
| TC-INT-005-13 | A hand record and a bulk of one authorisation at once (BR-PAY-002 as widened 2026-11-28) | A bulk of two rows, the first with authorisation X; a hand invoice of X for a third supplier; the year's `CMP` counter held while both wait for it, then released, in either order; then both at once, several times | The bulk; the hand record | The bulk first: `200`, the hand `409 PAY_DUPLICATE_AUTHORIZATION`; the hand first: `201`, the bulk `422 INT_BULK_ROW_REFUSED` with `row` 1, `reason` `PAY_DUPLICATE_AUTHORIZATION` and `reasonParams` without `invoice` (the index at the insert), nothing of the bulk recorded | One invoice of X each time; never a `500`; `supplier_balance_drift()` empty | api |
| TC-INT-005-14 | The line's description: format characters and the cut (Claude's choice 2026-11-28) | A `bulkReady` row whose issuer's name holds U+202E, U+200B and U+2066, and an emoji (a surrogate pair) as the description's 200th character | Record it | `200` | The line's and the journal line's description: each format character a space, the emoji whole at the end, 200 characters | api |
| TC-INT-005-16 | A bulk row of a supplier with open orders waits (A3, slice 12c stage 3, list approved by the user 2026-12-07, the list's decision 1) | Two `bulkReady` rows: one of a supplier with an approved order no DTE matches (`OPEN_ORDERS`), one of a supplier with none | Record both in bulk; authorise the first as the approver | `200`: the first invoice `PENDIENTE_AUTORIZACION` with the one difference `OPEN_ORDER_NOT_BILLED`, the second `CONTABILIZADA`, both rows `REGISTRADA`; the authorisation `200` `CONTABILIZADA` | One entry before the authorisation, two after; drift empty | api |
| TC-INT-005-17 | A row of a supplier whose ISR is withheld at payment (BR-PAY-025; slice 14a) | An OPCIONAL_SIMPLIFICADO supplier in AUTO; a ready row of Q11 200.00 with IVA | Record in bulk | `200`; the invoice stores `isr_mode` AUTO and `isr_base` 1 000 000 | | api |
| TC-INT-005-15 | Record the rows picked on screen (the user's decision 2026-11-28, fix round of 10b) | The accountant; a batch the spec imports with three ready rows of two seeded suppliers and one exception | The header's box (the page's three ready rows), one of them unticked, "Registrar elegidas (2)", the branch, "Registrar", confirm | Only the ready rows have a box and the header's shows mixed with two of three; the dialog says it records the two picked rows and shows them alone, with one sum per supplier; the notice "Se registraron 2 facturas." | The two picked rows "Registrada" with who recorded them, the unpicked one "Lista" and the pick cleared ("Registrar listas (1)"); in `finally` the invoices are voided as the finance manager and the rows discarded | e2e |

### UC-INT-006: Discard a row

**Goal:** The accountant takes out of the pending list a received DTE that the company will not record from the batch (not its purchase, a duplicate already in the books, a note until 7c, an annulled DTE).

**Description:** Sets the row `DESCARTADA` with a reason (1 to 500 characters). Allowed for a row in any state but `DESCARTADA` and `REGISTRADA` with a live invoice; a `REGISTRADA` row whose invoice was voided can be discarded. A discard is terminal and never undone; since the fix round of 10b (the user's decision 2026-11-28) it frees the DTE, so a later file that lists it brings it in again as a new pending row, which can be recorded, the discarded row staying as it was (BR-INT-007).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Descartar" on a row of the batch's page; types the reason; confirms |

**Preconditions:** Permissions `dte_import.read` and `dte_import.create`.

**Postconditions (Success):** The row `DESCARTADA` with `discard_reason`, `discarded_at`, `discarded_by` and its `version` one higher; the batch's `version` one higher; an `audit_event` `dte_import_row.discard` (INFO) with the batch, the position, the DTE's NIT, series and number, the state it had and the reason.

**Rules:** BR-INT-005, BR-APR-005

**Prototype:** none (the prototype has no discard).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Descartar"; the confirmation dialog shows the DTE and asks for the reason ("Motivo", required); "Descartar" |
| 2 | Web | Sends `POST /api/v1/dte-batches/{id}/rows/{rowId}/discard` with `reason` and `If-Match` the row's version |
| 3 | System | Validates the body (E2) |
| 4 | System | In one transaction: locks the batch (E3) and the row of that batch (E3); checks its version (E5); reads the linked invoice's status when `REGISTRADA`; the row must not be `DESCARTADA` nor linked to a live invoice (E4) |
| 5 | System | Sets the row `DESCARTADA`; raises the batch's `version`; inserts the `audit_event`; answers `200` with the row's shape and `ETag` |
| 6 | Web | Shows "Se descartó el DTE {serie}-{número}." and reloads the batch |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.create` |
| 2 | Web | A user without it sees no "Descartar" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`reason`, blank after trimming), `TOO_LONG` (over 500), `INVALID_FORMAT` (any control character, a tab or a line break included: a single line, as every reason of the schema), `UNKNOWN_FIELD` (any other field) |

**E3: Batch or row not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch or the row does not exist, belongs to another tenant, is not a UUID, or the row is of another batch: `404` |

**E4: The row cannot be discarded** (at Step 4) `INT_ROW_STATUS_INVALID` (BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row is already `DESCARTADA`, or `REGISTRADA` with its invoice `CONTABILIZADA` (the invoice is voided first, UC-PAY-004). Answers `409` with `params.status` and `params.issues` (empty); nothing is saved |
| 2 | Web | Offers "Descartar" only on the rows that allow it |

**E5: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` is not the row's version: `412 VERSION_CONFLICT`; missing: `428 VERSION_REQUIRED`; nothing is saved |
| 2 | Web | Reloads the batch and asks the user to review |

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A record of the batch (one row or a bulk) or an import that annuls one of its rows holds the batch past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A recorded row whose invoice was voided** (at Step 4) (BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row is `REGISTRADA` and its invoice `ANULADA`: it is discarded; the voided invoice stays linked (history) |

#### API Endpoint

`POST /api/v1/dte-batches/{id}/rows/{rowId}/discard`: synchronous. **`If-Match` required** (the row's version, sent by the page itself as for UC-INT-004). No `Idempotency-Key`: the endpoint does not read one and a sent one is ignored (a repeat answers `409 INT_ROW_STATUS_INVALID` and changes nothing). Body: `reason` (1 to 500, trimmed).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "reason": "Compra personal del gerente, no de la empresa" }
```

**Sample Response** `200`, `ETag: "2"`: the row with `version` 2, `status` `DESCARTADA`, `discardReason`, `discardedAt`, `discardedBy`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `INT_ROW_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-006-01 | Discard a row on screen | The accountant; a batch the spec imports | "Descartar" on a row, the reason, confirm | The notice; the row "Descartada" with its reason | The confirmation required the reason; "Descartar" no longer offered on it | e2e |
| TC-INT-006-02 | The discard and its audit | A `LISTA` row at version 1; an `ANULADA_SAT` row; an `EXCEPCION` row | Discard each with a reason | `200` each, `ETag: "2"` | `DESCARTADA` with the reason, who and when; the batch's version raised each time; one `dte_import_row.discard` INFO each with the state it had (`LISTA`, `ANULADA_SAT`, `EXCEPCION`) and the reason | api |
| TC-INT-006-03 | Rows that cannot be discarded, and one that can | A `DESCARTADA` row; a `REGISTRADA` row with a live invoice; a `REGISTRADA` row whose invoice was voided | Discard each | `409 INT_ROW_STATUS_INVALID` with `status` `DESCARTADA`; `409` with `REGISTRADA`; `200` | The voided invoice stays linked to the discarded row | api |
| TC-INT-006-04 | Validation | none | No reason; spaces only; 501 characters; a control character; a tab; a line break; another field | `400 VALIDATION_FAILED` each | `REQUIRED`, `REQUIRED`, `TOO_LONG`, `INVALID_FORMAT` (the control character, the tab and the line break), `UNKNOWN_FIELD` on their fields | api |
| TC-INT-006-05 | Stale and missing version | A row at version 1 recorded by another user since (version 2) | Discard with `If-Match: "1"`; without it | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Nothing saved | api |
| TC-INT-006-06 | Tenant isolation and no permission | A row of tenant A; the auditor | As B, discard A's row; as the auditor | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `dte_import.create` | Nothing saved | api |
| TC-INT-006-07 | A discarded DTE is imported again (revised 2026-11-28, the user's decision; it was "not imported again") | A discarded row of an active supplier's DTE | Import a file with its DTE | `201` with `rowCount` 1 and nothing `skipped` | The old row stays `DESCARTADA`; the new one is `LISTA` | api |

### UC-INT-008: List the received DTEs of one NIT

**Goal:** The user sees every DTE SAT says a supplier issued to the company, across batches, with its state and the invoice that records it.

**Description:** Slice T-SUP (designed 2026-12-08, the user's approved list; V231's tab "DTE SAT recibidos", `sat160`). Returns the received DTE rows of one issuer NIT whose issue date falls between two dates, from every batch, each analysed now as UC-INT-003 analyses a batch's rows (BR-INT-004, "Entities", "The row analysis"), newest first. The supplier's page shows it as its tab "DTE SAT recibidos" (UC-SUP-002 A5): `partners` cannot read `integrations`, so the web composes the tab from this endpoint. Slice 14b's A4 picker reuses it (`14-v231.md`). The visibility of a row's supplier, invoice and orders follows UC-INT-003 ("Implementation Status", **Visibility**).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | The tab "DTE SAT recibidos" of a LOCAL supplier's page |

**Preconditions:** Permission `dte_import.read`.

**Postconditions (Success):** none; a read (nothing is stored by the analysis).

**Rules:** BR-INT-004, BR-APR-005

**Prototype:** V231 `content` L27109 (`case 'sat160'`, rows from `dtesForNit160`). Deliberate differences: the parity rows of `UseCase-SUP.md`, "Prototype parity", V231.

**Counts:** `page.total` is a COUNT in memory over the analysed rows of the NIT in the range (justified: one supplier's DTEs of at most 366 days, tens to hundreds of rows, read through `dte_import_row_issuer_idx (tenant_id, issuer_nit, issue_date, id)`, new with slice T-SUP, when a person opens the tab).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/received-dtes?nit={nit}` with the range it shows |
| 2 | System | Checks `dte_import.read`; validates the parameters; normalises the NIT (BR-SUP-007) |
| 3 | System | Reads the tenant's rows of that issuer NIT in the range through `dte_import_row_issuer_idx`, with their batches; analyses them as UC-INT-003 does (`DteAnalysis`, a fixed number of set queries), filters by `status`, sorts and pages in memory |
| 4 | System | Answers `200` with `items` (the row's shape of UC-INT-003 plus `batch`) and `page` |
| 5 | Web | Shows Fecha, Serie / número DTE, Total, Estado, Vínculo contable, and the note "Las facturas vinculadas ya tienen un registro; no deben contabilizarse nuevamente. Para pagar saldos, use Tesorería." |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.read` |
| 2 | Web | The supplier's page offers no tab "DTE SAT recibidos" without it |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `nit` missing or not shaped like a NIT once normalised, a `from` or `to` not a date, `from` after `to`, a range over 366 days, a `status` outside the states, an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`; a sort outside the whitelist: `400 SORT_FIELD_INVALID`; `size` over 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: No DTE of the NIT** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with no items |
| 2 | Web | "No hay DTE recibidos de este proveedor en el período." |

**A2: A DTE discarded and imported again** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Both rows are listed, the old one `DESCARTADA` with its reason (UC-INT-006, TC-INT-006-07) |

#### API Endpoint

`GET /api/v1/received-dtes`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `nit` (required), `from`, `to` (issue dates; default the 365 days up to today in Guatemala; at most 366 days), `status` (repeatable, the states of "The row analysis"). Sortable fields: `issueDate`, `total`; default `issueDate` descending, then the id descending. The rows of the range are read whole and sorted in memory (the bounded range is the exception to `backend/CLAUDE.md`, "Lists always have a sort"). Each item is the row's shape of UC-INT-003 plus `batch`: `{ id, fileName, importedAt }`.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "…", "version": 2, "position": 14, "issuer": { "nit": "45871236", "name": "Distribuidora La Económica, S.A." },
    "dteType": "FACT", "series": "A1B2C3D4", "number": "1234567890", "issueDate": "2026-11-20", "satStatus": "VIGENTE",
    "currency": "GTQ", "total": 112000, "status": "REGISTRADA", "invoice": { "id": "…", "number": "CMP-2026-000041", "status": "CONTABILIZADA" },
    "batch": { "id": "…", "fileName": "dte-recibidos-noviembre.csv", "importedAt": "2026-11-28T15:00:00Z" }, "…": "the other fields of the row's shape" } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-008-01 | The rows of one NIT across batches | Two batches with rows of NIT A (one recorded, one discarded and imported again, one ready) and of NIT B | `nit` A written with a dash and a leading zero | `200` | Only A's rows, newest first, a tie by id; each with its batch; the recorded one with its invoice | api |
| TC-INT-008-02 | The analysis is UC-INT-003's | A row of NIT A `LISTA`; its supplier then blocked | `GET` before and after the block; `status=LISTA` | `LISTA`, then the blocked state; the filter keeps the matching rows | The state equals UC-INT-003's for the same row (BR-INT-004) | api |
| TC-INT-008-03 | The range | Rows of NIT A dated a year and a half ago and last month | No dates; `from` two years ago and `to` today; `from` after `to` | Last month's only; `400 QUERY_PARAM_INVALID` (over 366 days); `400` | | api |
| TC-INT-008-04 | Parameters, permission, isolation, visibility | Rows of NIT A in tenants A and B; a user without `dte_import.read`; a reader without `supplier_invoice.read` | No `nit`; `sort=issuer`; as that user; as a user of B; as that reader | `400 QUERY_PARAM_INVALID`; `400 SORT_FIELD_INVALID`; `403`; only B's rows; `invoice` `null` and `alert` `null` | | api |
| TC-INT-008-05 | The tab on screen | A seeded local supplier (La Económica); a batch the accountant imports | Open the supplier, the tab "DTE SAT recibidos" | `vista=dte-sat`; the note; the batch's rows of the supplier with their state (the linked invoice is TC-INT-008-01's) | The tab is absent for a user without `dte_import.read` (the purchasing assistant) and on an EXTERIOR supplier (the second company's administrator); the batch is cleaned in `finally` | e2e |

---

## Implementation Status

**Increment 10b**: designed 2026-11-27 (the user's approved list of that day). **Stage 1 built 2026-11-27** (backend; no posting): the migrations `pay_dte_authorization_idx` (purchasing's `supplier_invoice_dte_authorization_idx`) and `int_dte_import` (the two tables, their guards, the batch's commit-time check against its rows, the row-invoice agreement check, RLS, the grants of stage 1; db-reviewer), `purchasing.api.ReceivedDteChecks` and `purchasing.api.SupplierInvoices.states` (purchasing's first `api` package), `partners.api.Suppliers.byNits`, the set versions `partners.api.SupplierAccounts.allowedAmong` and `ledger.api.AccountHolds.heldAmong`, `ledger.api.AccountRef.requiredDimensions`, the permission codes (declared and seeded) and `INT_ROW_STATUS_INVALID`, and UC-INT-001, 002, 003 and 006 in `integrations.dte`. **Stage 2 built 2026-11-28** (backend; the posting part): `purchasing.api.SupplierInvoices.parse`, `record` and `recordExpenses` (UC-PAY-003's code moved, not copied: the parser is `purchasing.pay.SupplierInvoiceParser`, which UC-PAY-003's controller and `parse` both call; `SupplierInvoiceService.record` is the one method UC-PAY-003's controller and `SupplierInvoices.record` call, the controller then reading the invoice's answer; `recordExpenses` runs the same steps 5 to 12 per invoice after locking every supplier; the service checks `supplier_invoice.post` itself; every TC-PAY-003 test unchanged), UC-INT-004 and UC-INT-005 in `integrations.dte` (`DteRecordService`), their codes (`INT_ROW_MISMATCH`, `INT_ROW_NOT_READY`, `INT_BULK_ROW_REFUSED`, moved under "INT" in `ERROR_CODES.md`), the migration `int_dte_record` (only the grant on `invoice_id`, `recorded_at`, `recorded_by`; no function replaced; db-reviewer), the analysis' `ACCOUNT_INACTIVE`, and `ReceivedDteChecks`' `DteCheck.duplicates`. **Web stage built 2026-11-28**: the area `integrations` (menu "Integraciones", "DTE recibidos (SAT)"), the six screens and dialogs and their e2e specs (`web/e2e/int.received-dtes.spec.ts`), the invoice form of UC-PAY-003 moved into `@bba/widgets` since `integrations` may not import `purchasing`'s area (`web/CLAUDE.md`, "Workspace layout"). A real SAT export still has to confirm the header aliases (backlog): the reader was built on the table above (below).

What stage 1 decided where this file was silent or differs (for the user's review):

- **Visibility** (Claude's choice): a reader without a code `dte_import.read` assumes gets the field it guards omitted, never a `403`: `supplier` `null` without `supplier.read`, `invoice` `null` without `supplier_invoice.read`, `orders` `[]` without `purchase_order.read`; the state, the issues (their params included), `bulkReady` and `expense` are the analysis and are always answered. Widened in the fix round of 10b (below).
- The column `authorization` is `dte_authorization` (a reserved word of PostgreSQL), as on `supplier_invoice`; the API field keeps its name.
- `fileName` and a discard's `reason` are single lines: a tab or a line break is `INVALID_FORMAT`, as every other reason of the schema; the issuer's name keeps its tab (the design allowed a tab in the file name and a tab or a line break in the reason; E2 of UC-INT-002 and UC-INT-006 amended at the stage-1 commit).
- `issuerNit` is the supplier's form once normalised (BR-SUP-007: 2 to 13 characters, digits with an optional final K, no leading zero), else `INVALID_FORMAT`; over 20 characters as sent is `TOO_LONG`. `omittedRows` is at most 1 000 000.
- `recordedCount` reads the linked invoices' states through `purchasing.api.SupplierInvoices.states` (two statements per page), not by a join of `supplier_invoice` from this module's SQL.
- A `DESCARTADA` row shows in `invoice` the voided invoice it keeps (UC-INT-006 A1), as history.
- An earlier row found annulled is the one the request's row matches by key, else by authorisation (one per request row, so `annulledCount <= skippedCount`).
- The expense check also requires the dimensions the payables and IVA accounts of the posting require (the record's lines all carry the same dimensions), not only the debit account's.
- The analysis of a batch runs 23 statements whatever its size (TC-INT-003-10: 20 rows over 10 suppliers and 2 000 rows over 300 suppliers, 90 cost centres, ten debit accounts and 60 dates alike; 30 ms for the 2 000).

What stage 2 decided where this file was silent or differs (for the user's review):

- **Checked again after the record, the suppliers still locked** (Claude's choice): the analysis under the batch's and the rows' locks reads the supplier by NIT and the live invoices without a lock, and purchasing locks the supplier only inside the record, so two changes can slip between them: the supplier's NIT edited (the deferred `dte_import_row_invoice_check` would refuse the link at commit, a `500`) and an invoice recorded by hand with the row's authorisation and another series (purchasing refuses only the same series and number, BR-PAY-002 unchanged). After `record` / `recordExpenses` returns, the NIT read under the lock (`RecordedInvoice.supplierNit`) is compared with the row's and the DTE's live invoices are read again (`DteCheck.duplicates`, one more `ReceivedDteChecks.check` per request): `INT_ROW_MISMATCH` (`supplierId`) or `INT_ROW_STATUS_INVALID` (`DUPLICADA`) for one row, `INT_ROW_NOT_READY` in bulk (E3, E4 of UC-INT-004, E4 of UC-INT-005, amended). Every other condition of the deferred check (series, number, authorisation, date, total, the invoice `CONTABILIZADA`) holds by E4 or by construction, and the invoice was created in the same transaction.
- **A bulk takes the invoices year by year** (Claude's choice): `recordExpenses` records in row order within each year of the DTEs' dates, the years ascending (the `CMP` and `CO` counters are rows per year), so `recorded` is in row order but the numbers of a bulk spanning December and January are not one sequence in row order ("Lock order"; TC-INT-005-11). TC-INT-005-02's "numbers in row order" holds within a year.
- **`ACCOUNT_INACTIVE`** (Claude's choice, a new issue code): the gap of stage 1's analysis, an inactive payables or IVA account of the posting, keeps a `LISTA` row out of bulk ("The row analysis"); no new statement (the accounts were already read).
- **The bulk's line description** replaces the issuer's tab (allowed in a row's name, UC-INT-002) with a space: UC-PAY-003's descriptions are single lines. **`reasonParams`** of a `VALIDATION_FAILED` refusal carries its `fieldErrors` (E5).
- **The branch of a bulk** is checked by `recordExpenses` (integrations may not read `org`): not found or inactive is the request's `400 VALIDATION_FAILED` on `branchId`, after the rows' analysis (E2 at step 5, not step 4).
- **A re-record** (A2) takes a record time after the previous one (the row's guard asks for a new `recorded_at`), one microsecond later when the clock gives the same instant; its audit event has `previousInvoice` and, in `before`, the previous invoice's number.
- **Visibility**: `INT_ROW_STATUS_INVALID`'s and `INT_ROW_NOT_READY`'s `issues` are codes only (as `params.issues` of stage 1); the record decides on purchasing's checks, not on the fields a caller may see.
- **TC-INT-004-03** bills an approved order of one `GASTO` line (the fixture's), not two inventory lines: the stock of an order's invoice is UC-PAY-003's own path, unchanged and tested there (TC-PAY-003-02, 06, 07).
- **Timing**: a bulk of 50 rows over ten suppliers takes about 0.3 s in the test stack (TC-INT-005-12), the time the `CMP` and `CO` counters are held, against the role's `lock_timeout` of 5 s and `statement_timeout` of 30 s.
- **Lock order against the other writers**, checked against the lock statements of the code: a supplier payment (UC-PAY-008 prepare: the invoices in id order → the supplier → the bank account `FOR SHARE` → `PAG`; UC-PAY-009 approve: the payment → its round → its invoices → the supplier → the bank account → `Postings.post`; UC-PAY-010 void: the payment → its invoices → the supplier → `Postings.voidFor`) locks existing invoices and one supplier, then counters of other types; a bulk locks no existing invoice and every supplier before any counter, so no cycle. The supplier's stop (UC-SUP-008) locks one supplier and reads its holds. A UC-PAY-003 or UC-PAY-004 takes the order (or the invoice) before the supplier and the supplier before the counters; a bulk holds suppliers only, waiting for the next supplier, before its first counter. Period close takes the period, which the bulk only shares. No trigger of the bulk's writes locks at commit (the order billing check is for an invoice that bills an order; the payments' hold for a payment's lines). The one cycle found, two bulks across two years, is closed by the year order (TC-INT-005-11).

**Fix round of 10b (backend, 2026-11-28)**, from the security review and the parity check of that day; the user's decisions of 2026-11-28, and Claude's calls marked as such:

- **M1, the IVA given as 0** (the user; BR-INT-005): UC-INT-004 refuses `vatCredit` true when SAT's file gives the IVA as 0 (`INT_ROW_MISMATCH`, `vatCredit`, `expected` false), never when the file gives none; any other difference is allowed and the audit event `dte_import_row.record` carries `vat` (the IVA the invoice posted, through `purchasing.api.RecordedInvoice.vat`, new), `fileVat` and `vatDiffers`. The bulk's `VAT_DIFFERS` is unchanged (TC-INT-004-16). The web's prefill should send `vatCredit` false for such a row (web stage).
- **L1, a discard frees its DTE** (the user; BR-INT-007): the two unique indexes of the rows are partial on `status <> 'DESCARTADA'` (migration `int_dte_row_discard_frees`) and the import's lookup ignores discarded rows, so a later file brings the DTE in again as a new row; `DESCARTADA` stays final in the row's guard, so a row never comes back into the indexes (TC-INT-002-03, TC-INT-002-10, TC-INT-006-07 revised).
- **L1b, an annulment needs the NIT** (Claude's call): a file's `ANULADO` updates a stored row only when the NIT agrees too; a file row with a stored row's authorisation under another NIT is skipped (the authorisation index still holds it) and annuls nothing (TC-INT-002-11).
- **L3, one live invoice per authorisation** (the user; BR-PAY-002 widened): purchasing refuses a second live invoice of an authorisation of the company, any supplier, with `PAY_DUPLICATE_AUTHORIZATION` (UC-PAY-003 E17), by a check under the supplier's lock and the partial unique index `supplier_invoice_dte_authorization_uq`, whose refusal at the insert is answered with the same code; a record reaches it as E6, a bulk as E5 for that row, never a `500` (TC-INT-004-15, TC-INT-005-13). The by-authorisation halves of TC-INT-004-11 and TC-INT-005-03 now answer purchasing's code instead of `INT_ROW_STATUS_INVALID` / `INT_ROW_NOT_READY`; the check after the record stays as a second line.
- **L2, Visibility widened** (Claude's call): the analysis is computed whole and the record and the bulk decide on it; only the answer is cut, at its mapping (`DteAnalysis.visible`): without `supplier.read` also `expense` and the params of the supplier's and the expense's issues (an issue code the integrations module does not name is taken as the expense's, so a new one is hidden until named); without `supplier_invoice.read` also `alert` and `DUPLICATE_INVOICE`'s `by`; without `purchase_order.read` also the counts of `ORDER_MATCH` and `OPEN_ORDERS`. States, issue codes, `bulkReady`, the batch's `counts` (its `alert` count included) and the filters (`alert=true` included) are the same for every reader: a reader without `supplier_invoice.read` still learns how many rows have an alert and which, though not the invoice; left so for the user's review. `account.read` gates nothing here: UC-SUP-002 shows a `supplier.read` holder the same accounts and cost centre (TC-INT-003-11).
- **L4, the bulk's line description** (Claude's call): Unicode format characters become spaces as control characters do, and the cut at 200 counts characters (code points, as the columns' `char_length`), never splitting a surrogate pair (TC-INT-005-14).
- **P4, a type named in words** (checked, nothing changed in the backend; the web's table built in the web stage of this round, below): the API's body check of `dteType` (upper-cased, then `^[A-Z]{2,10}$`) is the column's check `dte_import_row_dte_type_ck` exactly, so an upper-cased code text such as `RDON` is accepted and stored as `TYPE_NOT_SUPPORTED`; a name of several words or with accents ("Factura especial", "Nota de crédito" past the five known ones) is refused by both, and the web's reader (`dteTypeOf`, `dte-csv.ts`) leaves it out first. The fix belongs to the web's name-to-code table (web stage).
- **C4** (endpoint unchanged): UC-INT-006's API Endpoint said `Idempotency-Key` was "accepted, not required", but the endpoint does not read it; a repeat answers `409 INT_ROW_STATUS_INVALID`. The API Endpoint says so since the docs stage of the round (2026-11-28).

What the web stage decided where this file was silent or differs (built 2026-11-28, for the user's review):

- **The reader was built before a real SAT export was seen** (the backlog item stays open): the alias table above is the contract, held in one constant (`DTE_HEADER_ALIASES`, `web/projects/areas/integrations/src/dte-csv.ts`), so confirming the export changes only it. An alias matches a whole header name (accents, case and surrounding spaces aside), never a part of one, so "NIT" and "Total" do not catch "NIT receptor" or "Total IVA". The reader checks every row as E2 of UC-INT-002 does (the NIT's form, the series and number, the authorisation as a UUID, the date from 2026-01-01 to today, the state, the currency, the total from Q0.01 to its maximum, the IVA and IDP from 0 to the total and their sum), so a row the API would refuse is marked and left out (`omittedRows`) instead of refusing the file. Over 2 000 rows or 960 000 bytes is refused with the advice to split SAT's query by dates; the file is never cut into several requests.
- **The CSV reader's generic part moved to `@bba/ui`** (`csv.ts`: the file's text from its bytes, its separator, RFC 4180 rows, an amount's cents from its decimal text, a request's size, the file's SHA-256), out of treasury's statement reader, which now imports it: integrations may not import treasury (`web/CLAUDE.md`). The statement reader's behaviour is unchanged.
- **The invoice form of UC-PAY-003 moved to `@bba/widgets`** (`bba-invoice-form`, with its draft logic and the purchasing pickers' loaders), a move, not a copy: purchasing's "Registrar factura" is the page header around it, its e2e specs unchanged. The widget's texts are a new `widgets` translation namespace, loaded at start like `core` and `ui`. A received DTE's fields (the supplier, the series, number and authorisation, the date and "Crédito fiscal IVA") are disabled on the form; for that, `bba-combobox`, `bba-date-input` and `bba-money-input` now show their control's disabled state, checked on each change detection (they did not: a disabled control kept an enabled box, and the date's calendar opened), which also shows the order-billed lines' product box disabled as UC-PAY-003 meant. The duplicate's link of `PAY_DUPLICATE_INVOICE` is offered only to a holder of `supplier_invoice.read`. Below 1 600 px the batch's table shows the type and the date under the DTE and leaves the IVA out (the sort by date is then on that column).
- **"Registrar DTE como factura"** reads the row from the batch's recordable rows (`status=LISTA&status=CON_OC`, page by page), since there is no endpoint for one row; a row no longer recordable shows "Este DTE ya no se puede registrar". Its direct line's description is the bulk's ("DTE {serie}-{número} {emisor}"). The answer names the invoice only, so the page reads the invoice (UC-PAY-002) for the entry's number of the notice; without it the notice names the invoice alone.
- **"Crear proveedor"** opens the suppliers' list searched by the row's NIT (`/socios/proveedores?q=`), for a holder of `supplier.create`: partners has no route that opens "Nuevo proveedor" prefilled with the NIT and the name (a small addition to partners, left for the user's decision).
- **"Registrar listas"** reads every row ready for bulk (`bulkReady=true`, every page), shows them with their supplier, account, cost centre, base, IVA and total and the sums, and sends them in requests of 50 in row order, each with its own key and the batch's version the previous answer gave. After a refusal it stops, says the row and why (E4, E5; a `VALIDATION_FAILED` reason by its first field error), reads the ready rows again and leaves a row purchasing refused out of the next try; a `412` reads them again. A discard is the confirmation dialog with its one-line reason (500 characters).
- **States and tones**: `LISTA` and `CON_OC` info, `EXCEPCION` warning, `BLOQUEADA` and `ANULADA_SAT` danger, `DUPLICADA` and `DESCARTADA` neutral, `REGISTRADA` success (components.md, tone table). The tiles filter by their state (a second click clears it); the counts stay the batch's. A `DESCARTADA` row shows who discarded it and why; the invoice of a row links to its page for a holder of `supplier_invoice.read`, the suggested orders to theirs.
- **Left out by the web**: several states at once (the API's repeatable `status`): the tiles and the "Estado" select pick one at a time; the alert filter is reached through the banner's "Ver cuáles". The XLSX export and the per-DTE XML stay later, as above.

**Fix round of 10b (web, 2026-11-28)**, the web side of the backend's round above and of the parity check of that day:

- **P1, the rows picked for "Registrar listas"** (the user's decision 2026-11-28; UC-INT-005 trigger and step 1, TC-INT-005-15): a box on each row ready for bulk (for a holder of `dte_import.create` and `supplier_invoice.post`) and one in the header that picks or clears **the shown page's** ready rows, as the prototype's "select visible" (`bba-checkbox` gained `indeterminate`, components.md); the picks are kept by row id across the batch's pages and filters (in memory, not in the URL) until a bulk records something, the user clears them ("Quitar la selección") or another batch opens; each read of the batch drops the picks of shown rows that are no longer ready (discarded, recorded or changed since), and all of them when the batch has no ready row left. The button reads "Registrar elegidas ({n})" with picks and "Registrar listas ({n})" without. The dialog reads the ready rows as before and takes the picked ones among them, in row order; with none picked it takes every ready row (TC-INT-005-01 unchanged). It says which ("Se registrarán los {n} DTE que eligió y siguen listos." / "No eligió DTE en el lote: se registrarán todos los listos ({n})."), and how many picked rows are no longer ready (recorded or discarded elsewhere), which it leaves out; picks that are all gone leave nothing to record, never the whole batch instead, and the dialog says so ("Ninguno de los DTE que eligió sigue listo…"). After a refusal it reads the ready rows again and keeps to the picked ones.
- **P3, the sums by supplier** that the trigger promises: a small table above the rows (supplier and NIT, invoices, base, IVA, total), grouped by the issuer's NIT.
- **P4, a type named in words** (the reader's table, `dteTypeOf`): "Factura especial", "Recibo por donación", "Recibo" and "Nota de abono" map to `FESP`, `RDON`, `RECI` and `NABN`; any other name falls back to its letters, upper-cased and cut at 10, so the row is stored and shown as `TYPE_NOT_SUPPORTED` instead of being left out (the use case's "How the file travels" as now written). The fallback never lands on a code the table gives (that text is marked "Tipo de DTE inválido").
- **M1, the IVA given as 0**: the prefill's decision is `vatCreditOf` in `dte-rules.ts` (`FPEQ` first, then a file IVA of 0; a file without the IVA is no reason), and the prefill carries why (`InvoicePrefill.vatCreditOff`), so the form's hint says "La SAT registra este DTE con IVA de Q 0.00: la factura no da crédito fiscal." instead of the small taxpayer's. Purchasing's own form passes no prefill and is unchanged.
- **L2, what a reader without the assumed codes sees**: an issue whose params the API left empty is said by a generic text of its code (`integrations.issueHidden.*`, chosen by `issueTextKey`), never with an empty placeholder; the bulk dialog shows "—" for a base and an IVA it cannot see (`expense` null) rather than the total and Q 0.00; "Registrar DTE como factura" says the reader cannot see the supplier (a recordable row without `supplier`) instead of "ya no se puede registrar". The batch page already guarded `invoice`, `alert` and `orders`. Not reachable with the seeded profiles (each holds the codes), so no e2e test; the unit specs cover the mapping.
- **`PAY_DUPLICATE_AUTHORIZATION`** (UC-PAY-003 E17, here E6 and E5): the invoice form (`bba-invoice-form`, purchasing's page and this one) says "Ya hay una factura vigente con esa autorización del DTE ({número})." with a link to it for `supplier_invoice.read` when `params.invoice` is given, and the generic text without a link in the race; the bulk's refusal names the invoice the same way when `reasonParams.invoice` is given.
- **I3, C1 characters**: the reader cleans U+0080 to U+009F from the issuer's name and the file's name as it cleans C0 (the API refuses both in `issuerName` and `fileName`), so such a file is no longer refused whole.
- **P7, who recorded a row**: a `REGISTRADA` row shows "Registrado por {nombre}, {fecha y hora}" under its invoice.
- **P2, the audit log**: the four events (`dte_import_batch.import`, `dte_import_row.record`, `dte_import_row.discard`, `dte_import_row.sat_annulled`) and the two kinds (`dte_import_batch`, `dte_import_row`) have their Spanish names and are in the "Evento" filter; the detail's fields (`batch`, `position`, `invoice`, `previousInvoice`, `mode`, `vat`, `fileVat`, `vatDiffers`, `fileName`, `fileSha256`, the counts) have their labels. In the list a row's events name it "DTE recibido {número}" and a batch's by its kind: the list's `summary` carries only `code`, `number`, `name`, `year`, `month`, `email` and `role` (UC-AUD-001), so the series, the issuer and the file's name are in the event's detail only (a backend change to name them in the list, left for the user; recorded as a known gap in `UseCase-AUD.md`, "Implementation Status", with a gap found beside it on 2026-11-28: the record texts of the cash deposits, their corrections, the bank movements, statements and matches and the card settlements read keys the summary never carries, so they too show their kind alone, pre-existing, not fixed here).
- The discard's confirmation no longer says the DTE "no se vuelve a importar" (BR-INT-007 as revised 2026-11-28): a later file brings it in again as a pending row.

**Fix round of slice 11a-1 (2026-11-30)**, from the security review of slice 11a-1:

- **L1, a duplicate whose live invoice differs from the DTE** (the user's decision 2026-11-30; BR-INT-005): a `DUPLICADA` row whose live invoice has another DTE type than the row's, or claims IVA credit while the file gives the IVA as 0 or the type `FPEQ`, carries `DUPLICATE_DIFFERS` (`fields`) and `alert` `DUPLICADA_DIFIERE`, counted in `counts.alert` and taken by `alert=true` ("The row analysis", row 4). An invoice recorded by hand declares its own type and credit (UC-PAY-003), so the import is where SAT's word meets it. Backend: `ReceivedDtes` reads `dte_type` and `vat_credit` in its two duplicate statements (23 statements still, TC-INT-003-10), `DteAnalysis` compares and names the code among the invoice's facts for "Visibility" (TC-INT-003-12). Claude's choices: the issue only on a `DUPLICADA` row (an `ANULADA_SAT` row's invoice is to be voided anyway, and keeps its own alert), the param a list of the fields so a full reader always gets the text with its details, the alert's value. Web: the issue's text names what differs; the row's alert tag says its kind ("Factura vigente", "Factura distinta") and, below the phone breakpoint, now shows beside the state above the issuer (until then a phone showed no alert tag, its column hidden); the banner covers both kinds.

| UC | Status |
|---|---|
| UC-INT-001 | Implemented (backend and web) (backend 2026-11-27, stage 1; web 2026-11-28, increment 10b web stage) |
| UC-INT-002 | Implemented (backend and web) (backend 2026-11-27, stage 1; web 2026-11-28, increment 10b web stage) |
| UC-INT-003 | Implemented (backend and web) (backend 2026-11-27, stage 1; web 2026-11-28, increment 10b web stage); a duplicate whose live invoice differs from the DTE, `DUPLICATE_DIFFERS` and `DUPLICADA_DIFIERE`, backend and web 2026-11-30 (fix round of slice 11a-1, TC-INT-003-12); slice 12a stage 3 (2026-12-02): the accounts of catalogue nodes and products controlled (BR-INV-015) through `ledger.api.ControlledAccounts`, answered by `inventory` (the expense check, TC-INT-003-13); revision 12c (the pending amount per presentation, BR-PUR-008) backend implemented 2026-12-07, slice 12c stage 2 (TC-INT-003-14) |
| UC-INT-004 | Implemented (backend and web) (backend 2026-11-28, stage 2; web 2026-11-28, increment 10b web stage); A4 (a waiting invoice, slice 12c): backend 2026-12-07, stage 3 (`DteStore.LIVE_STATUSES`, `V20261207234500__int_dte_row_waiting_invoice`) |
| UC-INT-005 | Implemented (backend and web) (backend 2026-11-28, stage 2; web 2026-11-28, increment 10b web stage); A3 (a supplier with open orders waits, slice 12c): backend 2026-12-07, stage 3 (`SupplierInvoiceService.recordExpenses`) |
| UC-INT-006 | Implemented (backend and web) (backend 2026-11-27, stage 1; web 2026-11-28, increment 10b web stage) |
| UC-INT-008 | Implemented (backend and web): backend with slice T-SUP stage 3 (2026-12-08: `ReceivedDtes.kt`, `V20261209000600__int_dte_row_issuer`; the row's shape gains `batch`, `null` in UC-INT-003's batch; `TESORERIA` seeded with `dte_import.read`), web with its stage 4 (the supplier page's tab "DTE SAT recibidos", `partners`' `supplier-dtes.ts`; TC-INT-008-05); UC-INT-007 stays slice 23c's |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_UNAUTHENTICATED` | 401 | UC-INT-001..006, UC-INT-008 |
| `AUTH_FORBIDDEN` | 403 | UC-INT-001..006, UC-INT-008 |
| `CSRF_TOKEN_INVALID` | 403 | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-006 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-INT-002, UC-INT-004, UC-INT-005 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-INT-002, UC-INT-004, UC-INT-005 |
| `INT_BULK_ROW_REFUSED` | 422 | UC-INT-005 |
| `INT_ROW_MISMATCH` | 422 | UC-INT-004 |
| `INT_ROW_NOT_READY` | 409 | UC-INT-005 |
| `INT_ROW_STATUS_INVALID` | 409 | UC-INT-004, UC-INT-006 |
| `INV_MOVEMENT_BEFORE_LAST` | 409 | UC-INT-004 (from purchasing) |
| `INV_PRODUCT_KIND_CHANGED` | 409 | UC-INT-004 (from purchasing, UC-PAY-003 E18, since slice 12a stage 2b) |
| `INV_PRODUCT_NOT_FOR_PURCHASE` | 422 | UC-INT-004 (from purchasing, UC-PAY-003 E19, revision 12a-2, built 2026-12-03) |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-INT-004 (from the ledger); inside `INT_BULK_ROW_REFUSED` for UC-INT-005 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-INT-004 (from the ledger) |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-INT-004 (from the ledger) |
| `JRN_PERIOD_CLOSED` | 409 | UC-INT-004 (from the ledger) |
| `JRN_PERIOD_MISSING` | 409 | UC-INT-004 (from the ledger) |
| `PAGE_SIZE_INVALID` | 400 | UC-INT-001, UC-INT-003, UC-INT-008 |
| `PAYLOAD_TOO_LARGE` | 413 | UC-INT-002 |
| `PAY_CREDIT_LIMIT_EXCEEDED` | 422 | UC-INT-004 (from purchasing) |
| `PAY_DUPLICATE_AUTHORIZATION` | 409 | UC-INT-004 (from purchasing, since the 10b fix round); inside `INT_BULK_ROW_REFUSED` for UC-INT-005 |
| `PAY_DUPLICATE_INVOICE` | 409 | UC-INT-004 (from purchasing) |
| `PAY_ORDER_NOT_OPEN` | 409 | UC-INT-004 (from purchasing) |
| `PAY_QUANTITY_ABOVE_PENDING` | 422 | UC-INT-004 (from purchasing) |
| `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` | 422 | UC-INT-004 (from purchasing) |
| `PAY_SUPPLIER_NOT_ACTIVE` | 422 | UC-INT-004 (from purchasing) |
| `PAY_SYSTEM_ACCOUNT_MISSING` | 422 | UC-INT-004 (from purchasing) |
| `PAY_VAT_CREDIT_NOT_ALLOWED` | 422 | UC-INT-004 (from purchasing) |
| `PAY_WITHHOLDING_NOT_AVAILABLE` | 422 | UC-INT-004 (from purchasing) |
| `QUERY_PARAM_INVALID` | 400 | UC-INT-001, UC-INT-003, UC-INT-008 |
| `RESOURCE_NOT_FOUND` | 404 | UC-INT-003, UC-INT-004, UC-INT-005, UC-INT-006 |
| `SERVICE_UNAVAILABLE` | 503 | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-006 |
| `SORT_FIELD_INVALID` | 400 | UC-INT-001, UC-INT-003, UC-INT-008 |
| `VALIDATION_FAILED` | 400 | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-006 |
| `VERSION_CONFLICT` | 412 | UC-INT-004, UC-INT-005, UC-INT-006 |
| `VERSION_REQUIRED` | 428 | UC-INT-004, UC-INT-005, UC-INT-006 |

The row's issue codes (`SAT_ANNULLED`, `DUPLICATE_INVOICE`, `SUPPLIER_UNKNOWN`, `NOTE_NOT_SUPPORTED`, `TYPE_NOT_SUPPORTED`, `CURRENCY_NOT_GTQ`, `IDP_PRESENT`, `SUPPLIER_NOT_ACTIVE`, `SUPPLIER_WITHHOLDING`, `ORDER_MATCH`, `OPEN_ORDERS`, `NO_DEBIT_ACCOUNT`, `DEBIT_ACCOUNT_NOT_ALLOWED`, `DIMENSION_REQUIRED`, `COST_CENTER_INACTIVE`, `SYSTEM_ACCOUNT_MISSING`, `SUPPLIER_ACCOUNT_NOT_ALLOWED`, `ACCOUNT_INACTIVE` (since stage 2), `VAT_DIFFERS`, `DUPLICATE_DIFFERS` (since the fix round of slice 11a-1)) are values of a success payload, not error codes: the web translates them in its own namespace (`integrations.dte.issue.<CODE>`), as it does the states.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `dte_import.read` | UC-INT-001, UC-INT-003, UC-INT-008 | `ADMIN`, `CONTADOR`, `AUDITOR`, `TESORERIA` (since slice T-SUP) |
| `dte_import.create` | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-006 | `ADMIN`, `CONTADOR` |
| `supplier_invoice.post` | also required by UC-INT-004 and UC-INT-005 (checked by the service and by `purchasing.api.SupplierInvoices`) | `ADMIN`, `CONTADOR` |

Audit actions written by this module: `dte_import_batch.import` (INFO), entity type `dte_import_batch`; `dte_import_row.record`, `dte_import_row.discard` (INFO) and `dte_import_row.sat_annulled` (WARNING), entity type `dte_import_row`. Purchasing writes `supplier_invoice.record` for each invoice, and the ledger `journal_entry.post` for its entry (UC-PAY-003, unchanged).
