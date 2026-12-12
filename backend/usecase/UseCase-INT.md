# UseCase-INT

## Module Overview

The integrations with SAT, the FEL certifier and Banguat. Written so far: the **import of the DTEs the company received** (increment 10b, designed 2026-11-27, built 2026-11-27/28, backend and web). The accountant downloads from SAT's portal the query "DTE recibidos" (the electronic invoices issued to the company's NIT) as a CSV file and imports it; the system keeps the file's rows as a batch, analyses each row against the company's data (the supplier by its NIT, whether the invoice is already recorded, the DTE's state in SAT and its type, currency and IDP, the supplier's open purchase orders), and the accountant records each row as a **regular supplier invoice** of `purchasing` (UC-PAY-003, unchanged): one at a time through the invoice form prefilled from the row, or the ready ones in bulk as one-line expense invoices. A row that is not the company's purchase is discarded with a reason. Backend module `integrations`, package `com.bbacore.integrations.dte`; web area `integrations` ("Integraciones"), routes under `/integraciones/dte-recibidos`.

Written 2026-11-27 (increment 10b, the user's approved list of that day: UC-INT-001..006, the module, the area and the route, the permissions, the row analysis and its states, "ready" for bulk, the re-analysis, the CSV read by header name). The design choices beyond that list are marked **Claude's choice** where they are made, and listed for the user's review in the report of the design.

**The path is purchasing's, not the prototype's.** The prototype's "Partidas Masivas · SAT/FEL" posted a raw journal entry of type PM per DTE, with no payable, no stock and no order billed, and identified a DTE by NIT and document text only (`Prototype parity`). Here every recorded row is a supplier invoice `CMP` with its entry `CO`, its payable, its IVA credit by the supplier's regime and, through the form, its order billed and its stock in (BR-INT-005). `integrations` may depend on `purchasing` (`backend/CLAUDE.md`, "Modules"); the reverse never: purchasing does not know a row exists.

**Slice 17-rest (designed 2026-12-10; the approved list `17-rest-v231.md` and the user's answers of that day: decision 1 build the item map, 2 port an XLSX reader, 7 the XML caps, 8 the edge `integrations -> org`).** Three more ways in and one more aid, no posting path changed: (1) the SAT report as **XLSX**, read in the browser by an in-house reader (sheet 1 and its shared strings, through `DecompressionStream`; no dependency) into the same header-by-name reader as the CSV; XLS (binary) is refused ("guarde como XLSX o CSV"); (2) the **per-DTE FEL XML**, several files at once, one DTE each, read in the browser (the tags V231 reads, `parseXml70` L22098: `NumeroAutorizacion` with `Serie` and `Numero`, `Emisor` `NITEmisor` and `NombreEmisor`, `Receptor` `IDReceptor`, `DatosGenerales` `FechaHoraEmision`, `Tipo`, `CodigoMoneda`, `GranTotal`, each `Item` with `BienOServicio`, `Cantidad`, `UnidadMedida`, `Descripcion`, `Total` and its `Impuesto`s by `NombreCorto` and `MontoImpuesto`; a `DOCTYPE` or `ENTITY` refused; amounts as decimal text to cents, never a float; 2 MB a file, at most 200 files and 2 000 lines a load), its rows carrying their **lines** and the **receiver's NIT** (BR-INT-009); (3) the receiver's NIT checked against the company's (`RECEIVER_NOT_COMPANY`, BR-INT-004), the company's NIT read through a new `org.api` read (the module edge `integrations -> org`, decision 8, in `backend/CLAUDE.md`'s table first); (4) the **item map** ("Equivalencias de proveedor", BR-INT-010): a goods line of a supplier's DTE mapped once to our item with a factor, so the record form (UC-INT-004) comes with that line as an inventory line. The server still never parses a file. Stage 5 (the IDP of fuel purchases posted, BR-TAX-024) is separate and waits for slice 14a.

**Slice 16a (designed and built 2026-12-11; the approved list `16-v231.md`, stage 16a, gap G-27; the user's standing decision of 2026-12-11 to take the list's recommended options).** The day's exchange rate: the company records Banguat's reference rate of a date, in quetzales per US dollar, once per date (UC-INT-010), typed from Banguat's official page (`BANGUAT`) or taken from another documented source (`MANUAL`, with its note, BR-INT-003), and every signed-in user reads the rates (UC-INT-009), since a foreign-currency document's form will need the rate of its date (slices 16b and 16c, through `ledger.api.ExchangeRates`). The table and the code are `ledger`'s, which owns the exchange-rate lookup (`backend/CLAUDE.md`, "Modules"; package `com.bbacore.ledger.fx`), the use cases, their tag and their codes INT's (the precedent of UC-INV-015, served by `purchasing` under its use case's tag); the web page "Tipo de cambio · Banguat" is the `ledger` area's (`/contabilidad/tipos-de-cambio`). Banguat's web service (V231's "Consultar Banguat") is slice 16e, with an ADR. A stored rate is corrected only by its void (UC-INT-018, slice 16b stage 1).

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
- Fuel invoices with IDP: an exception until slice 17-rest stage 5 (2026-12-10); since then a row's IDP is recorded with the invoice, outside its lines and its IVA base, on the role `FUEL_IDP` (BR-TAX-024, BR-TAX-030, provisional on a-66). IDP rates are not recorded: the amount is the DTE's.
- Foreign-currency DTEs: an exception until slice 16b (the rates are stored since slice 16a, BR-INT-003; a USD document's use of them is 16b's).
- ~~The XLSX export and the per-DTE XML (with its lines)~~: designed with slice 17-rest (2026-12-10, below, "Slice 17-rest"): the XLSX read like the CSV, the per-DTE XML with its lines, and the item map that prefills the record form (UC-INT-011..014). A real export still has to confirm the column names and the XML's tags (backlog B-004).
- ~~Whether the receiver's NIT is the company's~~: since slice 17-rest an XML's receiver is checked against the company's profile (UC-ORG-001), `RECEIVER_NOT_COMPANY`; a CSV or XLSX row carries no receiver and is still taken as received by the company.
- The Libro de Compras is UC-REP-001 (slice 11a-1, built 2026-11-30); its comparison with the DTEs received: a later reporting slice (`UseCase-REP.md`, "Not written yet").

## Entities

| Table | Scope | Holds |
|---|---|---|
| `dte_import_batch` | tenant, RLS (owner `integrations`) | One import of a SAT file of received DTEs: `source` (`CSV`, by a check; since slice 17-rest `CSV`, `XLSX` or `XML`, a load of up to 200 XML files being one batch whose `file_sha256` is null, BR-INT-009; and `line_count`, the lines the load stored on its new rows and attached to stored ones, 0 to 2 000, and `attached_count`, the stored rows that got lines, 0 or more and at most `skipped_count`), `file_name` (1 to 200), `file_sha256` (null or 64 lower-case hex), `row_count` (the rows stored, 0 to 2 000), `skipped_count` (rows of the file already imported, in an earlier batch or earlier in the file, BR-INT-007), `omitted_count` (rows the web left out, 0 or more, informational), `annulled_count` (rows of earlier batches this import found annulled in SAT, BR-INT-007), `date_from`, `date_to` (the first and last `issue_date` of its stored rows; null when it stored none), `total` (cents, the sum of its rows' totals); standard columns. `version` is raised by every change of one of its rows (a record, a discard, a SAT annulment found by a later import), so an action on the batch sees its rows as the user saw them. Written once with its rows, then only its `version`, `updated_at` and `updated_by` change |
| `dte_import_row` | tenant, RLS (owner `integrations`) | One DTE of a batch, as the file gave it: `batch_id` (a composite foreign key to `dte_import_batch`), `position` (1 to 2 000, its order in the request), `issuer_nit` (normalised as BR-SUP-007: digits with an optional final `K`, without leading zeros), `issuer_name` (1 to 200), `dte_type` (2 to 10 of `[A-Z]`), `series`, `number` (each 1 to 20 of `[A-Za-z0-9-]`, as BR-PAY-009 asks of an invoice), `series_key`, `number_key` (stored generated columns, the two upper-cased, as `supplier_invoice`'s), `authorization` (nullable `uuid`), `issue_date` (2026-01-01 or later), `sat_status` (`VIGENTE`, `ANULADO`), `sat_status_changed_at` (set when a later import found it annulled), `currency` (3 upper-case letters), `total` (cents, 1 to 1 000 000 000 000), `vat`, `idp` (cents, null when the file has no such column, 0 to `total`), `status` (`PENDIENTE`, `REGISTRADA`, `DESCARTADA`: what was done with it; the state the screens show is the analysis', below), `invoice_id` (nullable, a composite foreign key to `supplier_invoice`), `recorded_at`, `recorded_by`, `discard_reason` (1 to 500), `discarded_at`, `discarded_by`; standard columns. Since slice 17-rest: `line_count` (0 to 200, its XML's lines; set once, 0 to n, on a `PENDIENTE` row, BR-INT-009) and `receiver_nit` (null, or BR-SUP-007's form, from the XML only; set with the lines when it was null) |
| `dte_import_row_line` | tenant, RLS (owner `integrations`), slice 17-rest | One line of a row's XML (BR-INT-009): `row_id` (a composite foreign key to the row; no `batch_id`, built 2026-12-10: the row names its batch), `line_no` (1 to 200), `description` (1 to 500), `unit` (0 to 40), `kind` (`B` goods, `S` service), `quantity` (thousandths of the DTE's unit, 1 to 999 999 999 999), `total` (cents, IVA included, 0 to 1 000 000 000 000), `vat`, `idp`, `other_tax` (cents, 0 or more); `created_at`, `created_by` only (written once with its row's lines, never changed or deleted). Primary key `(tenant_id, row_id, line_no)` |
| `dte_item_map` | tenant, RLS (owner `integrations`), slice 17-rest | One equivalence (BR-INT-010): `issuer_nit` (BR-SUP-007's form), `description_key` (1 to 200), `unit_key` (0 to 40), `kind` (`B`), `product_id` (a composite foreign key to `product`), `factor` (1 to 100 000); standard columns. Unique `(tenant_id, issuer_nit, description_key, unit_key, kind)`; `dte_item_map_product_idx (tenant_id, product_id)` for the foreign key. A configuration row, not a document: replaced by a save and removed by a hard `DELETE` (granted, as `product_price_tier`'s), the audit event keeping the old values. A product's change never deletes one |
| `exchange_rate` | tenant, RLS (owner `ledger`), slice 16a | One exchange rate of one date (BR-INT-003): `currency` (`USD`, by a check, c-102 a), `rate_date` (2000-01-01 or later; no later than today, the application's check), `rate` (`numeric(18,6)`, above 0 and below 1 000, ADR-0005), `source` (`BANGUAT`, `MANUAL`), `source_note` (1 to 500, single line; required for `MANUAL`, null or a text for `BANGUAT`); standard columns. Unique `exchange_rate_date_uq (tenant_id, currency, rate_date)`, which serves the list's filters and order and the lookup of `ledger.api.ExchangeRates`. Written once: the application role has `SELECT` and `INSERT` only, so `version` stays 1 and `updated_*` equal `created_*` |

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
| 5 | `EXCEPCION` ("Excepción") | Any of: no supplier of the company has the NIT (`SUPPLIER_UNKNOWN`; never created, the web links to the suppliers' list searched by the NIT for a holder of `supplier.create`); the type is `NCRE` or `NDEB` (`NOTE_NOT_SUPPORTED`, `type`, until 7c) or another than `FACT`, `FCAM`, `FPEQ` (`TYPE_NOT_SUPPORTED`, `type`); the currency is not `GTQ` (`CURRENCY_NOT_GTQ`, `currency`); (until slice 17-rest stage 5, the IDP above 0, `IDP_PRESENT`; lifted by BR-TAX-030); since slice 17-rest, the receiver's NIT an XML gave is not the company's while the company's profile has a NIT (`RECEIVER_NOT_COMPANY`, `receiverNit`, the file's, always shown) | no |
| 6 | `BLOQUEADA` ("Proveedor bloqueado") | The supplier is not `ACTIVO` (`SUPPLIER_NOT_ACTIVE`, `status`; BR-SUP-003, BR-PAY-001), or its ISR must be withheld (`SUPPLIER_WITHHOLDING`, `mode`, `regime`; BR-PAY-010) | no |
| 7 | `CON_OC` ("Con OC sugerida") | One or more open orders of the supplier (`APROBADA` or `FACTURADA_PARCIAL`) have a pending amount (UC-PUR-010) equal to the total to the cent (`ORDER_MATCH`, `count`); `orders` names them | one by one, with the order (UC-INT-004) |
| 8 | `LISTA` ("Lista") | Otherwise | yes; in bulk only when `bulkReady` |

`bulkReady` is true for a `LISTA` row when every one holds (BR-INT-005; else the reason is an issue): the supplier names a debit account (`NO_DEBIT_ACCOUNT`) that an expense line may post to (BR-PAY-009, since slice 12a stage 3 with the accounts of catalogue nodes and products, BR-INV-015; `DEBIT_ACCOUNT_NOT_ALLOWED`, `account`); every dimension that account requires is given by the record (the supplier's suggested cost centre, active; no business line or project in bulk) (`DIMENSION_REQUIRED`, `dimension`; `COST_CENTER_INACTIVE`, `costCenter`, the centre's code); the accounts the posting would use resolve (the roles `SUPPLIERS` and, with IVA, `VAT_CREDIT`, or the supplier's own ones allowed by BR-SUP-010) (`SYSTEM_ACCOUNT_MISSING`, `role`; `SUPPLIER_ACCOUNT_NOT_ALLOWED`, `field`, `account`, the account's code) and are active (`ACCOUNT_INACTIVE`, `account`; **Claude's choice**, stage 2: the ledger refuses an inactive one, `JRN_ACCOUNT_INACTIVE`, which a bulk would answer as a refusal of the whole request; a role's account cannot be inactive while the role names it, BR-COA-007, so in practice it is a supplier's own payables account); and, when the file gives the IVA, the IVA the record would compute equals it to the cent (`VAT_DIFFERS`, `computed`, `file`; **Claude's choice**: the prototype asked for a "Validación fiscal" when SAT's IVA was 0 for a taxable supplier; a difference here, a rounding of a multi-line DTE or a regime that changed, keeps the row out of bulk so the accountant records it through the form). The record claims IVA credit when the supplier's IVA regime is `GENERAL_12` and the type is not `FPEQ` (a small taxpayer's invoice gives none, BR-TAX-016). Since slice 17-rest a row with lines from its XML is never `bulkReady` (`LINES_PRESENT`, `count`): it is recorded one by one, its lines prefilled through the item map (UC-INT-004 as revised, BR-INT-005 as revised). A supplier with open orders none of which matches the total stays `bulkReady` (the user's approved "no OC suggested"); `issues` carries `OPEN_ORDERS` (`count`) so the screen says so.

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

**Slice 17-rest's triggers and checks** (migration `int_dte_row_lines`, designed 2026-12-10; to be broken one by one as the owner role by the stage's tests):

- **The lines** are frozen: no update grant, no delete grant, `TRUNCATE` refused. An insert needs its row `PENDIENTE` and written in the same transaction (its `xmin`); a deferred check on the row (its insert with lines, or its `line_count` set) proves at commit that the row's `line_count` is the number of its lines and that their totals add to the row's `total` within one cent (BR-INT-009), and that a stored row given lines had its batch's version raised in the same transaction (an import's A4; db-reviewer 2026-12-10, W1). A check on each line is not needed: a line enters only a row the transaction wrote, within its `line_count`, one per number. The line carries no `batch_id` (built 2026-12-10): it names its row, whose batch is fixed, and a composite key on the batch would need an index no reader uses.
- **The row's guard** (`dte_import_row_guard`, replaced from its live text of `V20261207234500`, every clause kept) also allows `line_count` from 0 to 1..200 on a `PENDIENTE` row, once, and `receiver_nit` from null to a value in the same change; both frozen otherwise. A new row may be inserted with its `line_count` and `receiver_nit`.
- **The batch**: `source` restated `CSV`, `XLSX`, `XML`; `file_sha256` null for `XML`; `line_count` 0 to 2 000; `attached_count` 0 to `skipped_count`; frozen like its other counts.
- **The map** has a guard of its own: the key, the tenant and `created_*` frozen; `version` one up on each update; `kind` `B`.

**Lock order** (Claude's choice; the user's approved order was "a row `FOR UPDATE`, then purchasing's order", and the batch comes first because a bulk record locks it, below). Every writer locks the batch before its rows, and the rows in id order, then purchasing's order; purchasing never touches these tables, so no writer of purchasing waits for one of them:

- Record one row (UC-INT-004): the batch `FOR NO KEY UPDATE` → the row `FOR NO KEY UPDATE` → UC-PAY-003's order (the order when billing one → the supplier → the branch, cost centre, business line and project `FOR SHARE` → the `CMP` counter → `Postings.post` → the stock movements in product id order).
- Record in bulk (UC-INT-005): the batch → its rows in id order → `SupplierInvoices.recordExpenses`: every supplier of the request `FOR NO KEY UPDATE` in id order → the branch and the cost centres `FOR SHARE` → then, invoice by invoice in row order within each year of the DTEs' dates, the years ascending, the `CMP` counter → `Postings.post` (accounts and dimensions shared, the period shared, the `CO` counter). The counters are rows per type and year: two bulks spanning December and January in opposite row orders would each hold one year's counter and wait for the other's (stage 2, TC-INT-005-11; seen as a deadlock when the year order is removed). All the suppliers are locked before the first counter: a loop that locked each supplier after the previous invoice took the counters would hold `CMP` while waiting for a supplier that a UC-PAY-003 of that supplier holds while waiting for `CMP`. No order and no stock are locked: a bulk invoice bills no order and has no inventory line.
- Discard (UC-INT-006): the batch → the row.
- Import with lines (UC-INT-002 as revised, slice 17-rest): the same advisory lock → the batches of the earlier rows the file annuls **or attaches lines to**, `FOR NO KEY UPDATE` in id order → those rows in id order → the new batch and its rows → the lines (inserted). An earlier row that is both annulled and given lines is locked once.
- The item map (UC-INT-012, UC-INT-014): one row per key. A save locks the key's row `FOR NO KEY UPDATE` (or, for a new key, inserts under `ON CONFLICT DO NOTHING` on the unique key, a second first save then answering `412` with the real version), then reads the product `FOR SHARE` through `purchasing.api.PurchasableProducts`, so it cannot become unavailable between the check and the commit (built with stage 4; an equivalence to a product that becomes unavailable later stays and is not used, BR-INT-010); a removal locks the row `FOR UPDATE` and deletes it by id and version. No record reads the map under a lock (the map only prefills the form).
- Import (UC-INT-002): a transaction-level advisory lock per company (key `dte_import`), so two imports of one company serialise and the skipped rows are exact (as card settlements, UC-TRE-015) → the batches of the earlier rows the file finds annulled, `FOR NO KEY UPDATE` in id order → those rows in id order → the new batch and its rows (inserted).
- A UC-PAY-003 or UC-PAY-004 of the same supplier waits for a record's supplier lock, or the record for theirs, never the two in opposite orders: both take the order (when any) before the supplier and the supplier before the counters.

## Actors

| Actor | Description |
|---|---|
| Accountant | Imports SAT's file of received DTEs, records its rows as supplier invoices, one at a time or the ready ones in bulk, and discards the rows that are not the company's purchases (`dte_import.create`, and `supplier_invoice.post` to record); profile `CONTADOR` (and `ADMIN`) |
| Reader | Sees the batches and their analysed rows (`dte_import.read`): `CONTADOR`, `AUDITOR`, `ADMIN`, and since slice T-SUP `TESORERIA` (the user 2026-12-08, for slice 14b's A4 picker); since slice T-SUP also one NIT's rows across batches (UC-INT-008), the supplier's tab "DTE SAT recibidos" |
| Rate recorder | Records a day's exchange rate (`exchange_rate.create`, slice 16a): `CONTADOR`, `FIN_GER` and `ADMIN` |
| Signed-in user | Reads the stored exchange rates (UC-INT-009, slice 16a): any session, no permission |

The administrator holds every permission. `dte_import.read` assumes `supplier.read`, `supplier_invoice.read` and `purchase_order.read`, since a row shows the supplier, the invoice and the orders it matches: every profile that holds it holds them (`PERMISSIONS.md`, "INT"), but for `TESORERIA`, which since slice T-SUP holds it without `purchase_order.read`, so its rows carry no orders; a caller without one gets the fields of those facts omitted, the analysis itself unchanged ("Implementation Status", **Visibility**, widened in the fix round of 10b).

## Prototype parity

From the prototype inventory of 2026-11-27 (`prototype-scout`, increment 10b; line numbers from that inventory). The winner is `VISTAS.partidasMasivasSAT`, the view at L7873/L7919 ("Partidas Masivas · SAT/FEL", inserted in the menu by `ensureMenu25` L6637), with the v44 overrides L8091-8149 and the v47 wrappers L8318-8346; the earlier SAT25 screen (L6622-6635) is dead. **Its import never runs as delivered**: it reads the file with SheetJS, which the file does not include, so every import ends in "No está disponible el lector de Excel…". Its logic is real and is the reference below.

### Partidas Masivas · SAT/FEL

| Prototype (element and line) | Here | Status |
|---|---|---|
| Menu entry "Partidas Masivas · SAT/FEL" under Finanzas y Contabilidad (`ensureMenu25` L6637) | "DTE recibidos (SAT)" under Integraciones, `/integraciones/dte-recibidos` | deliberate: the user's approved area and route; the screen records invoices, not entries. Since ADR-0024 1g (2026-12-08) its menu entry is V231's "Base única SAT/FEL", first in Finanzas y Contabilidad (`ensureMenu25` V231 L14671), opening the same page; the scope of V231's central base is round 3's |
| File input `.xls`, `.xlsx`, `.csv` read with SheetJS (absent from the file: the import cannot run), no size limit | UC-INT-002 | deliberate: the CSV is read in the browser and sent as JSON rows (the pattern of UC-TRE-009); no library on the server, no file kept; the import page takes `.csv` or `.txt` (a CSV saved as text) of at most 5 MB, before the request's limits of 2 000 rows and 960 000 bytes |
| XLSX and XLS files | UC-INT-002 as revised (slice 17-rest) | XLSX read in the browser (sheet 1), the same header-by-name reader; XLS refused with "guarde como XLSX o CSV" (V231's own message, L22164) |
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
| IDP forces a fuel expense; Dr IDP on an account found by a regex, with wrong fallbacks (6109 shown, 6115 posted) | UC-INT-003, UC-INT-004, UC-PAY-003 | deliberate: an exception until slice 17-rest stage 5; since then the IDP is the invoice's, outside its lines and IVA base, on the one account the role `FUEL_IDP` names (BR-TAX-030, provisional on a-66), never a fuel expense forced nor a regex |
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

### Base única SAT/FEL: XML, XLSX and equivalences (V231 `upload70` L22164, `parseXml70` L22098, `xlsxRows70` L22101-22108, `ingest70` L22120, `aliasKey70` L22095, `resolved70` L22171, `mapping70` L22172, the table L22174, `startInbox70` L22183; slice 17-rest)

From the scout's inventory of 2026-12-10 (lines re-read: L22098, L22120, L22164).

| Prototype (element and line) | Here | Status |
|---|---|---|
| Input `.xlsx,.xls,.csv,.xml`, 12 MB a file (L22163-22164) | UC-INT-002 as revised | deliberate: `.csv`, `.txt`, `.xlsx` and `.xml` (several XML at once); 5 MB a CSV or XLSX, 2 MB an XML, at most 200 XML and 2 000 lines a load (decision 7); the request's 960 000 bytes stay the bound |
| `.xls` without SheetJS: "Formato XLS antiguo: guarde como XLSX o CSV." | UC-INT-002 as revised | same message |
| The XML refused with a `DOCTYPE` or `ENTITY` ("XML con declaraciones no admitidas."), root `GTDocumento` ("Archivo XML FEL inválido.") | UC-INT-002 as revised (the web's reader) | same |
| The tags read: `NumeroAutorizacion` (`Serie`, `Numero`), `Emisor` (`NITEmisor`, `NombreEmisor`), `Receptor` (`IDReceptor`), `DatosGenerales` (`FechaHoraEmision`, `Tipo`, `CodigoMoneda`), `GranTotal`, each `Item` (`BienOServicio`, `Cantidad`, `Total`, `Descripcion`, `UnidadMedida`, `Impuesto` `NombreCorto`/`MontoImpuesto`) | UC-INT-002 as revised | same, by local name; the IVA of the DTE the sum of its items' taxes named `IVA`, the IDP those named `IDP` (or `PETROLEO`), every other tax the line's `otherTax`; the names wait for a real XML (B-004); built 2026-12-10 (stage 3, `dte-xml.ts`): amounts rounded half up to the cent and quantities to the thousandth from their decimal text, no float; a receiver that is not a NIT (`CF`, a CUI, a foreign id) marks the file ("El receptor no es un NIT", Claude's choice: such a DTE was not issued to the company and the API checks only a NIT) |
| "Identificadores, NIT o total inconsistentes en XML.", "XML sin detalle de artículos.", "Cantidad o importe XML inválido." | UC-INT-002 as revised (the web's reader marks the file) | same |
| "Detalle XML no cuadra con gran total." past one centavo | UC-INT-002 E6 (`INT_DTE_LINES_MISMATCH`), the web first | same tolerance (BR-INT-009) |
| `xlsxRows70`: an in-house ZIP/OpenXML reader, DOCTYPE refused ("XML no admitido dentro de XLSX."), compression 0 or 8, size limits, the sheet chosen by its title | UC-INT-002 as revised (`@bba/ui`'s XLSX reader) | same approach (decision 2: no dependency); sheet 1 only, and the unzipped size capped |
| A repeated document with other data: "Documento repetido con datos distintos" (L22120); the same data updates the row in place | UC-INT-002 A5 (`conflicts`), A4 (`attached`) | deliberate: a stored `PENDIENTE` row with no lines only gets the lines; nothing else of a stored row changes (BR-INT-007, BR-INT-009) |
| A different receiver refused | UC-INT-003 (`RECEIVER_NOT_COMPANY`) | deliberate: stored and analysed as an exception, against the company's profile's NIT |
| The DEMO/"no fiscal" mix refused (L22114-22120) | none | deliberate: there is no demo document here |
| The equivalence's key `[NIT, description, unit, kind]` with the description and unit unaccented, lower-cased, punctuation as spaces (`aliasKey70`) | UC-INT-012 (BR-INT-010) | same, upper-cased, computed by the server |
| A line resolves when its item exists, `quantity × factor` is a positive whole, `total` divisible by it, B to PRODUCTO and S to SERVICIO (`resolved70`) | UC-INT-011 (BR-INT-010) | deliberate: a service line is never mapped (a service is never bought, BR-INV-017): it prefills a GASTO line; the item must be active and for purchase |
| "Seleccione un artículo y un factor entero válido…" and the confirm "¿Guardar equivalencia para este NIT, descripción y unidad en futuras compras?" (`mapping70`) | UC-INT-012 (E2, the web's confirmation) | same |
| "Detalle del XML y equivalencias": Descripción del proveedor, Cantidad / unidad, Importe, Artículo interno, Unidades por presentación, "Guardar equivalencia"/"Actualizar equivalencia" (L22174) | UC-INT-011 and UC-INT-012, the batch page's lines panel | same columns; the factor labelled "Unidades base por unidad del DTE" |
| Lines grouped by item; "Un mismo artículo tiene precios diferentes en XML; requiere revisión."; "Complete las equivalencias del XML…" refusing until every line is mapped (L22183) | UC-INT-004 as revised (the prefill) | deliberate: grouped by item and price (two prices give two lines, no refusal); an unresolved goods line stays an empty line the person completes, and a service line becomes a GASTO line; the form refuses to post until every line is complete |
| "Artículo XML no incluido en la orden" and the order's comparison (L22183) | UC-INT-004 A1 with UC-PAY-003 | deliberate: an invoice billing an order is compared by purchasing (BR-PUR-009), and waits instead of being refused (BR-PAY-021) |
| The alias saved silently, never listed or removed (`felAliases`) | UC-INT-012 (audited), UC-INT-013, UC-INT-014 ("Equivalencias de proveedor") | deliberate: a person saves, lists and removes them, each save and removal audited |
| `db().felBatches160` {at, by, files, added, updated, errors}; "N nuevas · N actualizadas · N observaciones" | UC-INT-002 as revised (the batch's counts and the audit event's files) | same in substance: imported, attached, skipped, conflicts |


### Tipo de Cambio · Banguat (V231 `VISTAS.tipoCambioBanguat` L15322, `bba-v32-fx-script` L15300-15331: `rateFor` L15312, `latest` L15313, `bba32FetchRate` L15319, `bba32ManualSave` L15320, `bba32OpenBanguat` L15321, `ensureMenu` L15323; slice 16a)

From the scout's inventory of 2026-12-11 (lines re-read: L15310-15323). V231's store is the browser's (`localStorage`), with no server, no audit and no permission check.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Menu "Tipo de Cambio · Banguat" in "Finanzas y Contabilidad", after "Partidas masivas" (`ensureMenu` L15323) | The rail's `fx-rates`, "Tipo de cambio · Banguat", in "Finanzas" after "DTE recibidos (SAT)", for every user who holds a permission | same |
| Hero: "Finanzas y Contabilidad · Moneda extranjera", "Tipo de Cambio · Banco de Guatemala" and its paragraph on quetzal accounting (L15322) | UC-INT-009: the page's header "Tipo de cambio · Banguat" and one line saying what a rate is for | deliberate: the design system's header; the explanation shortened |
| Tile "Referencia USD / GTQ": the rate of the hard-coded 2026-09-06 or the newest, 5 places, and its date | UC-INT-009: "Último tipo de cambio", the newest stored rate with its date and source | deliberate: no hard-coded date; six places as stored (ADR-0005), trailing zeros past the fifth left out |
| Tile "Fuente": "Banco de Guatemala" | UC-INT-009: the tile's source, "Banguat" or "Manual" | same |
| Tile "Estado": `VERIFICADO`, `WEB SERVICE`, `MANUAL VALIDADO`, green or amber | none: the source says it | deliberate: BR-INT-003, a stored rate is final and has no state; `MANUAL` carries its note |
| Card "Consulta / actualización": "Fecha de referencia", "Tipo de cambio manual (Q por US$1)" (L15322) | UC-INT-010: the dialog "Registrar tipo de cambio": Fecha, Tipo de cambio (Q por US$1), Fuente, Nota de la fuente | deliberate: a dialog (design system); the source chosen and a manual rate's note (BR-INT-003) |
| The form's defaults: the date 2026-09-06 or the newest, its rate | UC-INT-010: today, the rate empty, "Banguat" | deliberate: no hard-coded date |
| `bba32ManualSave`: a date and a number above 0, else `alert('Indique fecha y tipo de cambio válido.')`; a comma refused (NaN); no decimal limit | UC-INT-010 E2: each field's error on the form; above 0 and below 1 000, up to six places, a point or a comma as the decimal mark, the date not after today | deliberate: BR-INT-003, the design system (no `alert`); six places as V231's import field (L21900) |
| "Guardar validación manual": an upsert by date (`upsert` L15316) | UC-INT-010: "Registrar"; a date with a rate refused, `INT_RATE_EXISTS` | deliberate: BR-INT-003, a rate written once |
| Source text "Registro manual validado contra Banguat", `savedBy`, `savedAt` | UC-INT-010: `source` `MANUAL` with its note; `createdBy` and `createdAt`, and the audit event | same in substance |
| "Consultar Banguat": the SOAP call `TipoCambioRango` from the browser, "Consultando...", "Actualizado · Q …", "Consulta directa no disponible en este navegador…", "No se encontró tipo de cambio para la fecha.", "Respuesta HTTP …" (L15318-15319) | none | deferred: UC-INT (slice 16e: the call from the server, with an ADR) |
| "Abrir fuente oficial" (`https://www.banguat.gob.gt/tipo_cambio`, a new tab, L15321) | UC-INT-009: the link "Abrir fuente oficial", a new tab | same |
| Note "Arquitectura de producción: el servidor de BBA CORE consultará el Web Service … una vez al día …" | none | deliberate: a developer's note; the daily fetch is slice 16e's |
| Card "Lógica contable" (US$1,000.00 at Q7.62635 = Q7,626.35) | none | deliberate: an explanation; a USD document's conversion is slice 16b's |
| Table "Historial de tipos de cambio": Fecha, Q / US$1, Fuente, Estado; the first 30 rows | UC-INT-009: Fecha, Q por US$1, Fuente, Nota de la fuente, Registrado por; paged by 50, filtered by dates and source | deliberate: who recorded it and the note; paged instead of cut at 30 |
| Seeds 2026-09-05 and 2026-09-06 at 7.62635, merged on every load (L15310) | none | deliberate: no rate is seeded; the demo types its rates |
| `rateFor(date)` exact, else `latest()`, the newest whatever its date (the invoice's use, L15325-15326) | `ledger.api.ExchangeRates.on` (UC-INT-010's TC-INT-010-05): the date's rate, else the last of the 7 days before | deliberate: BR-INT-003 (never a later rate, never an old one) |
| The point of sale's currency (`posMoneda32` "Quetzales · GTQ", "Dólares · USD"), "TC usado: …", "No existe tipo de cambio para la fecha de la factura." (L15324-15329) | none | deliberate: c-102 a, USD only for foreign purchases and imports |

---

## Use Cases by Actor

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INT-002 | Import a SAT file of received DTEs | `POST /api/v1/dte-batches` | `dte_import.create` | BR-INT-007, BR-INT-004, BR-APR-005 |
| UC-INT-004 | Record a row as a supplier invoice | `POST /api/v1/dte-batches/{id}/rows/{rowId}/record` | `dte_import.create`, `supplier_invoice.post` | BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005 |
| UC-INT-005 | Record the ready rows in bulk as expense invoices | `POST /api/v1/dte-batches/{id}/record` | `dte_import.create`, `supplier_invoice.post` | BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005 |
| UC-INT-006 | Discard a row | `POST /api/v1/dte-batches/{id}/rows/{rowId}/discard` | `dte_import.create` | BR-INT-005, BR-APR-005 |
| UC-INT-012 | Save a line's equivalence (create or replace) | `PUT /api/v1/dte-item-map` | `dte_import.create` (with `product.read`) | BR-INT-010, BR-INV-017, BR-PUR-008, BR-APR-005 |
| UC-INT-014 | Remove an equivalence | `DELETE /api/v1/dte-item-map/{id}` | `dte_import.create` | BR-INT-010, BR-APR-005 |
| UC-INT-010 | Record a day's exchange rate, Banguat's or manual with its source | `POST /api/v1/exchange-rates` | `exchange_rate.create` | BR-INT-003 |
| UC-INT-018 | Void a stored exchange rate | `POST /api/v1/exchange-rates/{id}/void` | `exchange_rate.create` | BR-INT-014 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INT-001 | List the batches of received DTEs | `GET /api/v1/dte-batches` | `dte_import.read` | BR-APR-005 |
| UC-INT-003 | See a batch and its analysed rows | `GET /api/v1/dte-batches/{id}` | `dte_import.read` | BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005 |
| UC-INT-008 | List the received DTEs of one NIT | `GET /api/v1/received-dtes` | `dte_import.read` | BR-INT-004, BR-APR-005 |
| UC-INT-011 | See a row's lines with the map's answer for each | `GET /api/v1/dte-batches/{id}/rows/{rowId}/lines` | `dte_import.read` (with `product.read`) | BR-INT-009, BR-INT-010, BR-APR-005 |
| UC-INT-013 | List the equivalences | `GET /api/v1/dte-item-map` | `dte_import.read` (with `product.read`) | BR-INT-010, BR-APR-005 |
| UC-INT-016 | The FEL queue: sales waiting for the certifier or rejected | `GET /api/v1/integrations/fel-queue` | `sale.read` | BR-INT-011, BR-SAL-010 |

### Signed-in User Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INT-009 | List exchange rates | `GET /api/v1/exchange-rates` | signed in (`@AuthenticatedOnly`) | BR-INT-003 |
| UC-INT-015 | The state of each connection | `GET /api/v1/integrations/status` | signed in (`@AuthenticatedOnly`); each card only with its owner's read code | BR-INT-011, BR-REP-008 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**The batch's shape** (`DteBatchResponse`), in the list and on its page:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `source`, `fileName`, `fileSha256` | `CSV` (since slice 17-rest also `XLSX` or `XML`); as sent (`fileSha256` `null` for `XML`) |
| `lineCount`, `attachedCount` | Since slice 17-rest: the lines the import stored and the stored rows it gave lines to (BR-INT-009) |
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
| `lineCount`, `receiverNit` | Since slice 17-rest: its XML's lines (0 for a CSV or XLSX row) and the receiver's NIT the XML named, or `null` |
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

**Revision 17-rest (designed 2026-12-10; BR-INT-009, BR-INT-007 as revised):** the file may be an XLSX (read by the web into the same rows as a CSV, `source` `XLSX`) or one or more FEL XML files, one DTE each (`source` `XML`): each row of an XML load carries its `receiverNit` and its `lines` (`[{ description, unit, kind, quantity, total, vat, idp, otherTax }]`, 1 to 200, adding to the row's `total` within one cent), and the body names the files (`files`, 1 to 200, `{ name, sha256 }`, for the audit event; `fileName` is the first file's name followed by "+ N más", `fileSha256` absent). A load holds at most 2 000 lines. A request row whose DTE is already stored (skipped, BR-INT-007) and whose stored row is `PENDIENTE` with no lines **gets the lines** (and its receiver's NIT when it had none) when its issue date, total and issuer's NIT agree with the file's (A4); otherwise it is named in `conflicts` and nothing of it is stored (A5); a stored row with lines, or recorded, is skipped as before. The batch stores `line_count` (the lines stored, new rows' and attached) and `attached_count`. The answer's `import` gains `attached` and `conflicts`. Lock order: "Entities", "Lock order", "Import with lines". Its test cases (TC-INT-002-12..16: the lines, their checks, A4 and A5, the database's guards, and the XLSX and XML on screen) are added to the table with stage 3, which builds it.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Importar archivo de SAT" on the batches' list; picks the CSV, XLSX or XML file(s); checks the preview; "Importar" |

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

**E6: A DTE's lines do not add to its total** (at Step 3) `INT_DTE_LINES_MISMATCH` (BR-INT-009; revision 17-rest)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | After the body's validation (E2), a row whose lines' totals differ from its `total` by more than one cent: `422` with `params.row` (its position in the request, from 1), `params.expected` (the row's total) and `params.actual` (the lines' sum); nothing is imported |
| 2 | Web | The reader marks such a file first ("Detalle XML no cuadra con gran total") and leaves it out |

E2 since revision 17-rest also refuses: `source` outside `CSV`, `XLSX`, `XML` (`NOT_ALLOWED_VALUE`); `lines` or `receiverNit` on a row of a `CSV` or `XLSX` load, `fileSha256` with `XML`, `files` without `XML` (`NOT_ALLOWED_VALUE`); `files` missing with `XML` (`REQUIRED`), empty or over 200 (`OUT_OF_RANGE`), a file's `name` (1 to 200, a single line) or `sha256` (64 hexadecimal) malformed; on an `XML` load more than 200 rows (`OUT_OF_RANGE` on `rows`); `lines` empty or over 200, or the load's lines over 2 000 (`OUT_OF_RANGE`); a line's `description` (1 to 500, no control character but a tab), `unit` (0 to 40, a single line), `kind` (`B`, `S`), `quantity` (1 to 999 999 999 999), `total` (0 to 1 000 000 000 000), `vat`, `idp`, `otherTax` (0 or more, at most the line's total each); `receiverNit` not a NIT once normalised (BR-SUP-007; `INVALID_FORMAT`)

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

**A4: An XML of a DTE already imported from the report** (at Step 4) (BR-INT-009; revision 17-rest)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The stored row is `PENDIENTE` with no lines and its issue date, total and issuer's NIT are the file's: locks its batch and the row (in the import's order), sets `line_count` (and `receiver_nit` when null) and raises the row's and the batch's `version`, then inserts the lines; the row is counted in `skipped` and named in `import.attached` (`{ position, rowId, batchId }`) |
| 2 | Web | Says "{n} DTE ya importados recibieron su detalle del XML." |

**A5: An XML whose DTE is stored with other data** (at Step 4) (BR-INT-009; revision 17-rest)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The stored row, `PENDIENTE` with no lines, differs from the file in its issue date, total or issuer's NIT: nothing of the file's row is stored; it is counted in `skipped` and named in `import.conflicts` (`{ position, rowId, fields }`, `fields` among `issueDate`, `total`, `issuerNit`) |
| 2 | Web | Says "Documento repetido con datos distintos: {serie}-{número}." for each |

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
| TC-INT-002-05 | Validation | none | Each missing field; `issueDate` tomorrow and 2025-12-31; `total` 0 and 12.5; `vat` above the total; `vat` and `idp` summing above it; `series` `A 1`; `number` of 21; `authorization` `abc`; `issuerNit` `---`; `satStatus` `PENDIENTE`; `source` `XLS` (`XLSX` since slice 17-rest); 2 001 rows; `"status": "REGISTRADA"`; a name with a control character | `400 VALIDATION_FAILED` each | Each field error on its path (`rows[n].issueDate` …) with `min` or `max` where it applies, every error in one answer; nothing saved | api |
| TC-INT-002-06 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one batch; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One `audit_event` | api |
| TC-INT-002-07 | Tenant isolation and no permission | A DTE imported in tenant A; the auditor (`dte_import.read` only) | The same DTE imported in tenant B; as the auditor | `201` in B with the row stored (the key is per company); `403 AUTH_FORBIDDEN` with `dte_import.create` | Nothing of A changed | api |
| TC-INT-002-08 | Two imports at once | none | Two imports of overlapping files at once, several times | Both `201` | Each DTE stored once; the second batch's `skipped` names exactly the rows the first stored; never a `500` | api |
| TC-INT-002-09 | The database keeps the batch and its rows | A batch with a row | As the owner role: a change of a batch's file name or counts; a row inserted into an earlier batch; a change of a row's total, NIT, series or date; `sat_status` from `ANULADO` to `VIGENTE`; a row `DESCARTADA` without a reason, or back to `PENDIENTE`; a delete of each | The database refuses each | The guards and the checks name the failure; no delete grant | api |
| TC-INT-002-10 | A discarded DTE frees its key and its authorisation (BR-INT-007, revised 2026-11-28) | A row with an authorisation, discarded | Import its file again; discard that row and import the authorisation under another series and number; import the first file once more | `201` each | Imported again (`rowCount` 1, nothing skipped); imported again; skipped (a live row holds the authorisation); the DTE's rows `DESCARTADA`, `DESCARTADA`, `PENDIENTE`; as the owner role a row beside discarded twins only is accepted, one with a live twin's authorisation refused by `dte_import_row_authorization_uq`, and a discarded row taken back to `PENDIENTE` refused by the row's guard (a discard is final) | api |
| TC-INT-002-11 | An annulment by authorisation reaches a stored row only under its own NIT (Claude's choice 2026-11-28) | A stored `VIGENTE` row with an authorisation | A file row of another NIT with that authorisation, `ANULADO`; then one of the same NIT with that authorisation under another series and number, `ANULADO` | `201` each | The first skipped, `annulledCount` 0, the stored row `VIGENTE` at its version, no `dte_import_row.sat_annulled`; the second skipped and the stored row `ANULADO` with one `sat_annulled` event | api |
| TC-INT-002-12 | An XML load with lines (revision 17-rest, BR-INT-009) | none | Two XML rows (`source` `XML`, two `files`), one of three lines (B, B, S) adding to its total, one of one line one cent short, each with `receiverNit` | `201` | `lineCount` 3 and 1 on the rows; `line_count` 4 on the batch; `fileSha256` null; the audit event lists both files' names and SHA-256 and the line count | api |
| TC-INT-002-13 | The lines' checks (E2, E6) | none | Lines on a `CSV` load; `fileSha256` with `XML`; a line's kind `X`; 201 lines; 201 rows; a load of 2 001 lines; lines two cents short of the total | `400 VALIDATION_FAILED` on each path; `422 INT_DTE_LINES_MISMATCH` with `row`, `expected`, `actual` | Nothing saved | api |
| TC-INT-002-14 | Lines attached to a stored row (A4) and a conflict (A5) | A CSV import of DTEs D1, D2, D3; D3 then recorded | An XML load of D1 (same data), D2 with another total, D3 | `201` | D1 `attached` with its lines, its version and its batch's raised, `receiverNit` set; D2 in `conflicts` with `fields` `["total"]`, unchanged; D3 skipped, unchanged; a second XML load of D1 skips it (it has lines) | api |
| TC-INT-002-15 | The database keeps the lines (BR-INT-009) | A row with lines; a row without | As the owner role: a line inserted into the first in a later transaction; a line updated or deleted; `line_count` changed from 3 to 2, or set on a row no longer pending (discarded); a row whose lines add to its total less 2 cents; `receiver_nit` changed once set; a stored row given lines by no import (its batch's version not raised); a batch whose `line_count` is not its rows' lines; the lines truncated | The database refuses each | The guards and the deferred check name the failure | api |
| TC-INT-002-16 | An XLSX and an XML on screen | The accountant; an XLSX fixture built by the spec of six DTEs (the CSV fixture's), two XML fixtures | "Importar archivo de SAT" with each | The preview as for the CSV; the XML's lines counted; the batch's page | `finally` discards the rows | e2e |

### UC-INT-003: See a batch and its analysed rows

**Goal:** The accountant sees, for each DTE of a batch, whether it can be recorded now and why not, and picks what to do with it.

**Description:** Returns the batch with a count per state and its rows, analysed now (BR-INT-004, "Entities", "The row analysis"), filtered, sorted and paged. The analysis runs on every read over the whole batch (at most 2 000 rows), so a state follows what changed since: a supplier approved or created, an invoice recorded by hand or voided, an order approved. The page "Lote de DTE recibidos" (`/integraciones/dte-recibidos/{id}`) shows the batch's header (file, period, imported by and when), the counts as tiles ("Listas", "Listas para registro masivo", "Con OC sugerida", "Excepciones", "Proveedor bloqueado", "Ya registradas", "Anuladas en SAT", "Registradas", "Descartadas"), a banner when some row has `alert` ("DTE con una factura vigente por revisar ({n}): anulados en SAT, o registrados con otro tipo de DTE o con un crédito fiscal que el DTE no da. Anule la factura."; until the fix round of slice 11a-1 it named the annulled ones only), the alert's tag on the row by its kind ("Factura vigente" for `ANULADA_SAT_REGISTRADA`, "Factura distinta" for `DUPLICADA_DIFIERE`), the filters, and the table: a box to pick a row ready for bulk (UC-INT-005), Estado, Emisor with its NIT under the name, Tipo, Serie-número, Fecha, Total, IVA, and Observaciones (the issues of the row as short texts, with the invoice, who recorded it and the suggested orders); below 1 600 px the type and the date show under the DTE and the IVA is left out ("Implementation Status"); a row's actions by state: "Registrar" (`LISTA`, `CON_OC`: UC-INT-004), "Descartar" (any but `REGISTRADA` with a live invoice and `DESCARTADA`: UC-INT-006), "Crear proveedor" (`SUPPLIER_UNKNOWN`, for `supplier.create`, opening the suppliers' list searched by the NIT), the invoice's link (`invoice`), the orders' links (`orders`); and "Registrar listas" (UC-INT-005) for the rows `bulkReady`.

**Revision 12c (slice 12c stage 2, BR-PUR-008):** an open order's pending amount, which a DTE's total is matched against (`matchingOrders`), prices each line's pending base units per the line's presentation (`pending × price / (1000 × factor)`, half up once per line), as UC-PUR-010 does. Tested by TC-INT-003-14.

**Revision 17-rest (designed 2026-12-10; BR-INT-004 and BR-INT-005 as revised, BR-INT-009):** each row carries `lineCount` (its XML's lines, 0 for a CSV or XLSX row) and `receiverNit` (the file's, or `null`). The analysis reads the company's NIT once per read when one of its rows names a receiver (`org.api.CompanyProfile`, one statement; the edge `integrations -> org`, decision 8) and raises `RECEIVER_NOT_COMPANY` (`receiverNit`, always shown: the file's) on a `PENDIENTE` row whose `receiverNit` is set and is not the company's while the company has a NIT; state `EXCEPCION`. A row with lines is never `bulkReady` (`LINES_PRESENT`, `count`). The same analysis serves every caller (UC-INT-004, UC-INT-005, UC-INT-008 and `ReceivedDteAlerts`), so each sees the new issue; TC-INT-003-10's statement count grows by that one read only for rows of an XML (its CSV batch still runs 23; built 2026-12-10). Its test case (TC-INT-003-16) is added to the table with stage 3, which builds it.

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
      "…": "…", "total": 45000, "vat": 4318, "idp": 4700, "status": "LISTA", "bulkReady": true, "issues": [],
      "supplier": { "…": "…" }, "expense": { "…": "…", "base": 35982, "vat": 4318 } } ],
    "page": { "size": 50, "hasNext": false, "total": 37 } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-003-01 | See a batch on screen | A batch the spec imports from a fixture of its own (`dte-recibidos-analisis.csv`) covering a ready row, an unknown NIT, a row in USD (an IDP row until slice 17-rest stage 5), an annulled row and a row of a pending supplier | Open it; filter "Excepciones"; search a NIT | The tiles with each count; the table with each row's state and its issue texts; the filters in the URL | "Crear proveedor" on the unknown NIT only for a user with `supplier.create`; "Registrar listas" counts the ready rows | e2e |
| TC-INT-003-02 | Each state and issue of the analysis | Suppliers: active `GENERAL_12` with a debit account; `PENDIENTE_VALIDACION`; active with mode `AUTO`; a NIT no supplier has; a live invoice of one supplier with series `A1`, number `9`; another with authorisation U; an approved order of 112 000 pending | One batch with a row per case: ready; annulled; series `a1` number `9` (another case); authorisation U with other series; unknown NIT; `NCRE`; `RDON`; `USD`; IDP 4 700 with `FUEL_IDP` named (since slice 17-rest stage 5 (2026-12-10; BR-TAX-030, provisional on a-66)); the pending supplier; the withholding supplier; total 112 000 of the order's supplier; a discarded row | `200` | States `LISTA`, `ANULADA_SAT`, `DUPLICADA` (`by` `SERIES_NUMBER`), `DUPLICADA` (`by` `AUTHORIZATION`), `EXCEPCION` (`SUPPLIER_UNKNOWN`, `NOTE_NOT_SUPPORTED`, `TYPE_NOT_SUPPORTED`, `CURRENCY_NOT_GTQ`), the IDP row `LISTA` and ready, its expense the total less the IDP (base 35 982, IVA 4318), `BLOQUEADA` (`SUPPLIER_NOT_ACTIVE` with `status`; `SUPPLIER_WITHHOLDING` with `mode`, `regime`), `CON_OC` with the order in `orders`, `DESCARTADA`; a row with two findings lists both and takes the first state of the order; `counts` match | api |
| TC-INT-003-03 | The analysis follows the company's data | The batch of TC-INT-003-02 | Approve the pending supplier; record by hand (UC-PAY-003) the ready row's DTE; void it (UC-PAY-004); create a supplier for the unknown NIT and approve it; record the `CON_OC` row's order fully by another invoice | `GET` after each | The pending supplier's row `LISTA`; the ready row `DUPLICADA` naming the invoice, then `LISTA` again; the unknown NIT's row `LISTA` or `CON_OC`; the order's row `LISTA` with `OPEN_ORDERS` gone | No write: the batch's and rows' versions unchanged by the reads | api |
| TC-INT-003-04 | The order suggestion is to the cent | A supplier with three approved orders pending 112 000, 112 000 and 112 001 | A row of total 112 000; one of 112 001; one of 99 900 | `200` | `CON_OC` with the first two orders, oldest first; `CON_OC` with the third; `LISTA` with `OPEN_ORDERS` `count` 3 and `bulkReady` true | api |
| TC-INT-003-17 | An order bills the lines, the IDP apart (slice 17-rest stage 5, BR-TAX-030) | The same orders | A row of 116 700 with IDP 4700; one of 112 000 with IDP 4700 | `200` | `CON_OC` with the first two orders (116 700 less 4700); `LISTA` (107 300 matches none) | | api |
| TC-INT-003-05 | What keeps a ready row out of bulk (BR-INT-005) | Active `GENERAL_12` suppliers: without a debit account; with a debit account that is a grouping account; whose account requires a project; whose account requires a cost centre, with and without a suggested cost centre, and with an inactive one; with its own IVA account beside the role's; a `PEQUENO` supplier; `SUPPLIERS` role named for all; (stage 2) one with its own payables account beside the role's, then made inactive | Rows: totals 112 000 with `vat` 12 000 for each; one with `vat` 11 999; one `FPEQ` of the `GENERAL_12` supplier with `vat` 0; one of the `PEQUENO` supplier with `vat` 0 and one with `vat` 12 000 | `200` | `NO_DEBIT_ACCOUNT`; `DEBIT_ACCOUNT_NOT_ALLOWED`; `DIMENSION_REQUIRED` `PROJECT`; `bulkReady` with the cost centre, `DIMENSION_REQUIRED` `COST_CENTER` without it, `COST_CENTER_INACTIVE`; `SUPPLIER_ACCOUNT_NOT_ALLOWED`; `VAT_DIFFERS` with `computed` 12000 and `file` 11999; the `FPEQ` `bulkReady` with `vatCredit` false; the `PEQUENO` with `vat` 0 `bulkReady`, the other `VAT_DIFFERS`; the inactive own payables account `ACCOUNT_INACTIVE` with its code, and a bulk of its row `409 INT_ROW_NOT_READY` with that issue (not a refusal at posting) | api |
| TC-INT-003-06 | An annulled DTE recorded as a live invoice | A live invoice of a DTE; its row of a later batch `ANULADO`; a row `REGISTRADA` whose `sat_status` a later import set `ANULADO` | `GET`; `alert=true` | The first `ANULADA_SAT` with `invoice` and `alert`; the second `REGISTRADA` with `alert` | `counts.alert` 2; `alert=true` lists both | api |
| TC-INT-003-07 | Default order, tie, sort, filters and pages | A batch of five rows, two of the same date | none; `sort=-total`; `sort=issuer`; `status=LISTA&status=CON_OC`; `bulkReady=true`; `q` a series in lower case; `size=2&page=2` | Date ascending, the tie by position; the sorts; the filtered rows | `counts` of the whole batch whatever the filter; `rows.page.total` the filtered count; no row repeated across pages | api |
| TC-INT-003-08 | Invalid parameters | none | `status=OTRO`; `bulkReady=si`; `sort=vat`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `param`; `SORT_FIELD_INVALID` with `allowed` `["issueDate","position","issuer","total"]`; `PAGE_SIZE_INVALID` | api |
| TC-INT-003-09 | Tenant isolation and no permission | A batch of tenant A; a supplier of tenant B with the NIT of A's row | `GET` A's batch as a user of B; as the treasurer; A's batch as A | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `dte_import.read`; in A, the row's NIT matches no supplier of A (`SUPPLIER_UNKNOWN`) | No supplier, invoice or order of B appears in A's analysis | api |
| TC-INT-003-10 | The analysis of a full batch is bounded | A batch of 2 000 rows over 300 suppliers | `GET` | `200` | The number of statements the read runs does not grow with the rows (one per kind of lookup, "The analysis' queries"); its time recorded with the build | api |
| TC-INT-003-11 | What a reader without the assumed codes sees (Claude's choice 2026-11-28, the security review's L2) | A batch with a `LISTA` row with `OPEN_ORDERS` and its expense, a `CON_OC` row, the two `BLOQUEADA` issues, a `DUPLICADA` row, an `ANULADA_SAT` row with its alert, a `VAT_DIFFERS` row, an `RDON` row (an IDP row until slice 17-rest stage 5) and a USD row; a custom profile with `dte_import.read` only, and one with `supplier.read` too | `GET` as the accountant, as each profile | `200` each | States, issue codes, `bulkReady` and the batch's `counts` (with `alert`) the same for all three; without the codes: `supplier`, `expense`, `invoice`, `alert` `null`, `orders` `[]`, and the params of `OPEN_ORDERS`, `ORDER_MATCH`, `SUPPLIER_NOT_ACTIVE`, `SUPPLIER_WITHHOLDING`, `DUPLICATE_INVOICE` and `VAT_DIFFERS` `{}`, those of `TYPE_NOT_SUPPORTED` and `CURRENCY_NOT_GTQ` (the file's) kept; with `supplier.read` the supplier's facts and the expense, not the invoice's or the orders' | api |
| TC-INT-003-12 | A duplicate whose live invoice differs from the DTE (the user, 2026-11-30; the security review of slice 11a-1, L1) | A `GENERAL_12` supplier with invoices recorded by hand (UC-PAY-003): `FACT` with credit (three), `FCAM` with credit (one by series and number, one by authorisation U, one whose DTE SAT shows annulled), `FACT` without credit, `FACT` with credit | One batch whose rows are those DTEs: `FPEQ` with IVA 0; `FACT` with IVA 0; `FACT`; `FACT` with IVA 12 000 (the same); `FPEQ` with IVA 0 (against the invoice without credit); `FACT` without IVA; authorisation U as `FACT` with other series; the annulled one as `FACT`. `GET` as the accountant, `alert=true`, and as a profile with `dte_import.read` only and one with `supplier.read` too | `200` each | `DUPLICADA` with `DUPLICATE_INVOICE` and `DUPLICATE_DIFFERS` `fields` `["dteType","vatCredit"]`, `["vatCredit"]`, `["dteType"]`, none, `["dteType"]`, none, `["dteType"]` (`by` `AUTHORIZATION`), each flagged with `alert` `DUPLICADA_DIFIERE` and naming its invoice; the annulled row `ANULADA_SAT` with `ANULADA_SAT_REGISTRADA` and no `DUPLICATE_DIFFERS`; `counts.alert` 6 and `alert=true` lists those six; for both profiles the same codes, `DUPLICATE_DIFFERS`' params `{}`, `alert` `null`, `counts.alert` 6; the invoices' versions unchanged | api |
| TC-INT-003-13 | A debit account an item controls (BR-INT-005, slice 12a stage 3) | A product naming 511010101 as cost; suppliers whose debit account is 511010101 and 612010109 | `purchasing.api.ReceivedDteChecks.check` for a DTE of each | The first's expense findings `[DEBIT_ACCOUNT_NOT_ALLOWED]`; the second's none | The same test as the record's (TC-PAY-003-35), so a row called ready is recorded; tested in `purchasing` | api |
| TC-INT-003-14 | An order line in boxes matched by its pending amount (slice 12c stage 2; BR-PUR-008) | An approved order with 2 `CAJA` of 24 at Q240.00, 30 units invoiced | `ReceivedDteChecks.check` of a DTE of the supplier for Q180.00 | `matchingOrders` holds the order with `pendingAmount` 18000 | Checked in `PurchasePresentationApiTest` (purchasing) | api |
| TC-INT-003-15 | A supplier whose ISR is withheld at payment is not blocked (BR-PAY-010 as narrowed; slice 14a) | Suppliers OPCIONAL_SIMPLIFICADO in AUTO, in MANUAL, with NO_APLICA, and UTILIDADES in AUTO | Analyse a row of each | The first two `LISTA` (the first `bulkReady`); the others `BLOQUEADA` with `SUPPLIER_WITHHOLDING` | | api |
| TC-INT-003-16 | The receiver and the lines (revision 17-rest) | The company's profile with NIT N; an XML batch: a ready row received by N with lines, one received by another NIT, one with no receiver; then the profile's NIT removed | `GET`; a bulk (UC-INT-005) of the first; `GET` after the removal | `200`; `409 INT_ROW_NOT_READY` | The first `LISTA`, `bulkReady` false with `LINES_PRESENT` `count`; the second `EXCEPCION` with `RECEIVER_NOT_COMPANY` and its `receiverNit` (for a reader with `dte_import.read` only too); the third as before; with no company NIT the second is `LISTA`; `lineCount` and `receiverNit` on each | api |

### UC-INT-004: Record a row as a supplier invoice

**Goal:** The accountant records a received DTE as the company's supplier invoice, with its lines, its accounts, and the order it bills when there is one, without typing what SAT already says.

**Description:** From a `LISTA` or `CON_OC` row, the web opens the invoice form of UC-PAY-003 prefilled from the row: the supplier its NIT names, the DTE's series, number and authorisation, the invoice date (the DTE's issue date), "Crédito fiscal IVA" as the supplier's regime and the type allow it, and, for a `CON_OC` row with one order, the order with its pending lines (UC-PAY-003 A1); with no order, one `GASTO` line of the total on the supplier's debit account, which the user may change, split or turn into inventory lines. Those fields are read-only on the form but the lines, the branch, the dimensions and the notes. The endpoint takes the body of UC-PAY-003 unchanged; under the row's lock the system analyses the row again (BR-INT-004), checks that the body is the row's DTE (the supplier, series, number, authorisation, date and total, BR-INT-005; slice 11a-1, designed and built 2026-11-28: also the DTE type, which the form prefills from the row read-only), records the invoice through `purchasing.api.SupplierInvoices.record` in the same transaction (UC-PAY-003's rules applied unchanged: its posting, its stock, its order, its duplicate and credit checks, its audit), and links the row to the invoice (`REGISTRADA`). At commit the database's agreement check ("Triggers and checks") proves the link again; since slice 11a-1 stage 2 (migration `int_dte_row_invoice_type`, the coordinator's call 2026-11-30) it also compares the invoice's DTE type and the NIT the invoice copied at recording with the row's. **Slice 12b** (designed 2026-12-02): the invoice is recorded by UC-PAY-003's own code, so its inventory lines post to their products' inventory accounts, fixed under the products' locks, with the items' business lines (UC-PAY-003, "Revision 12b"); nothing else of this use case changes.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar" on a row of the batch's page; checks the prefilled invoice form; "Contabilizar"; confirms |

**Preconditions:** Permissions `dte_import.read`, `dte_import.create`, `supplier_invoice.read` and `supplier_invoice.post`, and those of UC-PAY-003's pickers. The row is `LISTA` or `CON_OC` now.

**Postconditions (Success):** UC-PAY-003's postconditions (the invoice `CONTABILIZADA`, its entry, stock movements, the order's status, the supplier's balance, the `audit_event` `supplier_invoice.record` written by purchasing and the ledger's `journal_entry.post`); the row `REGISTRADA` with `invoice_id`, `recorded_at`, `recorded_by` and its `version` one higher; the batch's `version` one higher; an `audit_event` `dte_import_row.record` (INFO) with the batch, the row's position, the DTE's NIT, series and number, the invoice's number, `mode` `ONE`, and since the 10b fix round `vat` (the IVA the invoice posted), `fileVat` (the file's, or `null`) and `vatDiffers`.

**Revision 17-rest (designed 2026-12-10, web only; BR-INT-010):** for a row with lines (`lineCount` above 0), the form's lines are prefilled from UC-INT-011's answer in place of the one `GASTO` line: the resolved goods lines grouped by item and price per base unit, each an `INVENTARIO` line of that item in its base unit (`UNIDAD`, factor 1, BR-PUR-008) with the summed base quantity and that price; an unresolved goods line an empty `INVENTARIO` line with the supplier's description, quantity and total shown beside it, for the person to complete; and the service lines with every other unresolved total, when any, one `GASTO` line of their sum on the supplier's debit account (so the form's total is the row's whenever a line is not resolved). A `CON_OC` row keeps A1's order first; the lines are offered on "Usar el detalle del XML". The endpoint, its body, its checks and UC-PAY-003's record are unchanged: the person still checks the form and "Contabilizar" posts only what it shows; a one-cent difference the lines carry (BR-INT-009) is shown as the form's difference and corrected by the person (E4). Its e2e test case (TC-INT-004-20) is added with stage 4, which builds it.

**Revision 17-rest stage 5 (the user's decision 4 of 2026-12-10; BR-TAX-030 provisional on a-66, BR-INT-005 as revised):** a row with IDP is no longer an exception (`IDP_PRESENT` lifted): it is prefilled with its IDP (read-only, as the other DTE fields) and its one direct line is the total less the IDP; a row with lines leaves each line's IDP out of the expense line it groups (UC-INT-011's resolved price is the line's total less its IDP already). The body's `idp` (UC-PAY-003 as revised) must be the row's, 0 when the file gives none (E4, `field` `idp`, after `total`); the invoice then posts the IDP to the role `FUEL_IDP`, whose missing account is UC-PAY-003's E11 passed through. The database's row-invoice agreement (`dte_import_row_invoice_check`) compares the IDP too. The DTE above the form shows the IDP when above 0.

**Revision 19a stage 2 (text only):** the record goes through UC-PAY-003's own parser and record (`purchasing.api.SupplierInvoices`), so an `ACTIVO_FIJO` line typed on the form inherits its checks (whole units 1 to 100, an active class's asset account, BR-AST-007) and its posting creates the line's pending assets (BR-AST-005, UC-AST-004).

**Rules:** BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005, BR-TAX-030; and, through purchasing, every rule of UC-PAY-003's `**Rules:**` line, unchanged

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
| 1 | System | A field of the body differs from the row: answers `422` with `params.field` (`supplierId`, `dteSeries`, `dteNumber`, `dteAuthorization`, `invoiceDate`, `total`, since slice 17-rest stage 5 (2026-12-10; BR-TAX-030, provisional on a-66) `idp`, since slice 11a-1 (built 2026-11-28) `dteType`, or `vatCredit`, the first in that order; `vatCredit` true on an `FPEQ` or when the file gives the IVA as 0) and `params.expected` (the row's value: an id, the text, a date or cents); nothing is saved and no number is taken. Also, after step 6 with the supplier still locked, when the supplier's NIT read under its lock is no longer the row's (it changed after the analysis): `supplierId` with `expected` the supplier the NIT names now, or `null`; the transaction rolls back (stage 2) |
| 2 | Web | The prefilled fields are read-only (since slice 17-rest stage 5 (2026-12-10; BR-TAX-030, provisional on a-66) the IDP too), so only the lines' total can differ: the form shows the difference against the DTE's total (the lines' and the IDP) before "Contabilizar" is enabled |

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
| TC-INT-004-05 | Rows that cannot be recorded | Rows `DESCARTADA`, `REGISTRADA` (live invoice), `ANULADA_SAT`, `DUPLICADA`, `BLOQUEADA` (pending supplier), and a `LISTA` row with IDP 100 | Record each with a body of its DTE, the IDP row's without its IDP | `409 INT_ROW_STATUS_INVALID` with `status` and `issues` five times; the IDP row `422 INT_ROW_MISMATCH` with `field` `idp`, `expected` 100 (since slice 17-rest stage 5 (2026-12-10; BR-TAX-030, provisional on a-66); an `EXCEPCION` until then) | Nothing saved | api |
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
| TC-INT-004-20 | The form prefilled from the XML's lines (revision 17-rest, BR-INT-010) | The accountant; an equivalence the spec saves for one goods line; an XML the spec imports with that line, an unmapped goods line and a service line | Open "Registrar" on the row | The mapped line an inventory line of its item; the unmapped one empty with the supplier's line beside it; one expense line of the unmapped and service totals | Nothing recorded; in `finally` the equivalence removed and the row discarded; not run (written for the orchestrator's e2e gate) | e2e |
| TC-INT-004-21 | A row with IDP is recorded with it, outside the expense line and the IVA (revision 17-rest stage 5, BR-TAX-030) | A `LISTA` row of Q450.00 with IVA 43.18 and IDP 47.00 | Record it with `idp` 4600 and the total kept; with `idp` 4700 while `FUEL_IDP` names no account; with the role named | `422 INT_ROW_MISMATCH` with `field` `idp`, `expected` 4700; `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `FUEL_IDP`; `200` | The invoice: total 45 000, `idp` 4700, IVA 4318; its entry expense 35 982, `FUEL_IDP`'s account 4700 (the tests' 612010128), IVA 4318, payables 45 000 | api |



### UC-INT-005: Record the ready rows in bulk as expense invoices

**Goal:** The accountant records at once the received DTEs that need no decision (a service or expense of a known supplier, no order, the IVA as SAT shows it) as supplier invoices.

**Description:** Records up to 50 rows of one batch, each `LISTA` and `bulkReady` (BR-INT-005), as one supplier invoice each, all in one transaction through `purchasing.api.SupplierInvoices.recordExpenses`: one `GASTO` line of the DTE's total on the supplier's debit account (quantity 1, unit price the total, description "DTE {serie}-{número} {emisor}", its control and Unicode format characters (category Cf: the bidirectional controls, the zero-width ones) as spaces, cut at 200 characters, never inside one (Claude's choice 2026-11-28)), IVA credit when the supplier is `GENERAL_12` and the type is not `FPEQ` (BR-PAY-008, BR-TAX-016), since slice 11a-1 (designed and built 2026-11-28) the DTE type the row's (TC-REP-001-13), the invoice date the DTE's, the branch the request names, the supplier's suggested cost centre, no business line, project, order or notes. Every rule of UC-PAY-003 applies to each invoice. **All or nothing** (Claude's choice): the invoices' invariants are checked by deferred triggers at commit and the idempotent answer commits with the work, so a row cannot be refused alone inside the request; a row that is no longer ready, or that purchasing or the ledger refuses (a credit limit, a closed period, a supplier stopped since), refuses the whole request naming it, and the user records the others again without it. The analysis makes those refusals rare: it is the same test, run on the same data. The web sends the rows the user picked on the batch's page that are still ready, or every ready row of the batch when none is picked (the user's decision 2026-11-28, fix round of 10b), in requests of 50, one after the other, each with its own key and the batch's new version.

**Revision 17-rest stage 5 (BR-TAX-030 provisional on a-66, BR-INT-005 as revised):** a row with IDP may be ready: its expense check is on the total less the IDP (the line's base and IVA), the role `FUEL_IDP` must name an active account (`SYSTEM_ACCOUNT_MISSING` with `role` `FUEL_IDP` otherwise, keeping it out of bulk), and the line must keep at least a cent; its invoice has one GASTO line of the total less the IDP, and the IDP its own. An order's pending amount is compared with the total less the IDP (UC-INT-003's `CON_OC`).

**Revision 17-rest (designed 2026-12-10; BR-INT-005 as revised):** a row with lines from its XML is never ready for bulk (`LINES_PRESENT`): a bulk naming it answers E3's `409 INT_ROW_NOT_READY` with that issue (TC-INT-003-16, added with stage 3).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | On the batch's page, optionally picks rows ready for bulk (a box on each, one in the header for the shown page's); "Registrar elegidas ({n})", or "Registrar listas ({n})" with none picked; picks the branch; checks the summary (how many invoices, their total, base and IVA, by supplier and in all); "Registrar"; confirms |

**Preconditions:** Permissions `dte_import.read`, `dte_import.create`, `supplier_invoice.read` and `supplier_invoice.post`. The rows are `LISTA` and `bulkReady` now.

**Postconditions (Success):** One invoice `CONTABILIZADA` per row with its entry `CO`, each with UC-PAY-003's postconditions (purchasing's `supplier_invoice.record` and the ledger's `journal_entry.post` per invoice; no stock, no order); each row `REGISTRADA` with its invoice and its `version` one higher; the batch's `version` one higher; an `audit_event` `dte_import_row.record` (INFO) per row with `mode` `BULK`.

**Rules:** BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005, BR-TAX-030; and, through purchasing, every rule of UC-PAY-003's `**Rules:**` line, unchanged

**Revision, slice 14a (2026-12-10):** The bulk record does the same through the same code: a ready row of such a supplier is recorded with its mode and base. TC-INT-005-17.

**Revision, slice 14c-1 stage b (2026-12-11; BR-PAY-032, N-13 a):** a row can neither name an advance nor say it is independent of its supplier's, so a row of a supplier with an open advance (`PROVEEDOR`, `PAGADO`, a balance above 0) is refused under the supplier's lock: E5 with `params.reason` `PAY_ADVANCE_CONFIRMATION_REQUIRED` and its `advances`; the row is recorded one by one through UC-INT-004 (the invoice form, which asks for the advance or the confirmation) instead. TC-INT-005-19.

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
| TC-INT-005-18 | A row with IDP is ready only while `FUEL_IDP` names an account, and records its IDP (revision 17-rest stage 5) | A row of Q450.00 with IVA 43.18 and IDP 47.00; no `FUEL_IDP` account | Read the batch; name the role; read it again; record in bulk | `LISTA`, not ready, the issue `SYSTEM_ACCOUNT_MISSING` with `role` `FUEL_IDP`; then ready; `200` | The invoice: total 45 000, `idp` 4700, its line 40 300 | api |
| TC-INT-005-19 | A ready row of a supplier with an open advance (slice 14c-1 stage b, BR-PAY-032) | A ready row; its supplier's paid advance with a balance (written as the owner) | Record in bulk | `422 INT_BULK_ROW_REFUSED` with `row` 1 and `reason` `PAY_ADVANCE_CONFIRMATION_REQUIRED` | No invoice | api |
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

### UC-INT-009: List exchange rates

**Goal:** Anyone who works with a foreign-currency document sees the rates the company has stored, the newest first, and who recorded each.

**Description:** Slice 16a (designed and built 2026-12-11; the approved list `16-v231.md`, gap G-27; BR-INT-003). Returns the company's stored exchange rates (`exchange_rate`, owned by `ledger`, "Entities"), filtered by currency, source and a range of dates, the newest date first. The page "Tipo de cambio · Banguat" (`/contabilidad/tipos-de-cambio`, the rail's `fx-rates` in "Finanzas") shows the newest rate as a tile ("Último tipo de cambio", its date and source) and the table; "Registrar tipo de cambio" (UC-INT-010) for a holder of `exchange_rate.create`, and "Abrir fuente oficial", Banguat's page of the reference rate (`https://www.banguat.gob.gt/tipo_cambio`) in a new tab. Any signed-in user may read the rates (the approved list): a foreign-currency document's form needs the rate of its date whatever its author's profile (slices 16b and 16c).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Tipo de cambio · Banguat" |

**Preconditions:** A session (`@AuthenticatedOnly`); no permission.

**Postconditions (Success):** none; a read.

**Rules:** BR-INT-003

**Prototype:** V231 `VISTAS.tipoCambioBanguat` L15322 (the tiles and "Historial de tipos de cambio"). Deliberate differences: rows of "Prototype parity", "Tipo de Cambio · Banguat".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page; may pick a range of dates and a source |
| 2 | Web | Sends `GET /api/v1/exchange-rates` with the filters and page of the URL; for the tile, the same with `size=1` |
| 3 | System | Validates the parameters (E1); reads one page plus one row, ordered |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the tile and the table: Fecha, Q por US$1 (the rate with its six places, trailing zeros past the fifth left out), Fuente ("Banguat", "Manual"), Nota de la fuente, Registrado por (name, date and time); empty: "Aún no hay tipos de cambio registrados." (filtered: "Ningún tipo de cambio coincide con los filtros.") |

#### Error Flows

**E1: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a repeated one, `currency` other than `USD`, `source` other than `BANGUAT` or `MANUAL`, `from` or `to` not a date, or `from` after `to`: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

**E2: No session** (at Step 3) [api] `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `401` |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/exchange-rates`: synchronous, tag `INT` (the use case's prefix; served by `ledger`, as UC-INV-015 is by `purchasing`). **Offset pagination** (`page`, `size` up to 200, default 50). Filters: `currency` (`USD`), `source` (`BANGUAT`, `MANUAL`), `from`, `to` (ISO dates, inclusive). Sortable fields: `rateDate`; default `-rateDate`, then the id descending. A currency has one rate per date, so two rows tie only across currencies, and the company has one currency (c-102 a); the id still closes the order. Item: `{ id, version, currency, rateDate, rate, source, sourceNote, createdAt, createdBy, createdByName }`, `rate` a decimal string of six places (`"7.626350"`, `API_CONVENTIONS.md` section 3), `sourceNote` `null` when none. Index: `exchange_rate_date_uq (tenant_id, currency, rate_date)`: with `currency` it serves the filters and the order (backward); without it, the default page is a top-N sort of the company's rows, which number about 260 to 365 a year (0.7 ms at ten years, measured 2026-12-11, the migration's closing comment); no other index.

**Counts:** none (hasNext).

**Sample Response** `200`

```json
{ "items": [ { "id": "0193d0a1-0000-7000-8000-000000000001", "version": 1, "currency": "USD", "rateDate": "2026-12-11",
    "rate": "7.626350", "source": "BANGUAT", "sourceNote": null, "createdAt": "2026-12-11T15:02:11Z",
    "createdBy": "0193a5c2-7d10-7001-8a00-0000000000c1", "createdByName": "Contador demo" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-009-01 | The list, its filters, order and pages (BR-INT-003) | Four rates on four dates, two `MANUAL`, recorded out of date order | none; `source=MANUAL`; `from` and `to` around two of them; `sort=rateDate`; `size=1&page=2` | The newest date first, then by the filters; ascending with the sort; the second row on page 2 with `hasNext` | `rate` as a string of six places; `sourceNote` and `createdByName` | api |
| TC-INT-009-02 | Invalid parameters | none | `currency=EUR`; `source=WEB`; `from=2026-13-01`; `from` after `to`; `sort=rate`; `size=201`; `foo=1`; `from` twice | `400` each with its code and `param` | | api |
| TC-INT-009-03 | Any session reads; tenants | Rates in tenant A; a user of A with no permission; a user of B; no session | `GET` as each | `200` with A's rates; `200` empty for B; `401` | Nothing of A in B's answer | api |
| TC-INT-009-04 | The page on screen | The accountant; a rate the spec records (TC-INT-010-07) | Open "Tipo de cambio · Banguat" from the rail | The tile and the row with its date, rate and source | Not run (written for the orchestrator's e2e gate) | e2e |

### UC-INT-010: Record a day's exchange rate

**Goal:** The accountant stores Banguat's reference rate of a date once, so every foreign-currency document of that date uses the same rate.

**Description:** Slice 16a (designed and built 2026-12-11; the approved list `16-v231.md`, gap G-27; BR-INT-003). Records the rate of one date and currency: `BANGUAT`, typed from Banguat's official page (its web service is slice 16e), or `MANUAL`, from another documented source, with its note. A date has one rate: a second one is refused (`INT_RATE_EXISTS`), whatever its source, and a stored rate is never changed or removed (the list names no correction; a document keeps the rate it used, c-47 b). The date is no later than today in Guatemala. "Registrar tipo de cambio" opens a dialog: Fecha (today by default), Tipo de cambio (Q por US$1) (a point or a comma as the decimal mark, up to six places), Fuente ("Banguat" by default, or "Manual"), Nota de la fuente (required for "Manual"); "Registrar" sends it; the answer adds the row and "Tipo de cambio registrado."

| Field | Value |
|---|---|
| Primary Actor | Accountant (`exchange_rate.create`: `CONTADOR`, `FIN_GER`, `ADMIN`) |
| Trigger | "Registrar tipo de cambio" on "Tipo de cambio · Banguat"; "Registrar" |

**Preconditions:** Permission `exchange_rate.create`; `Idempotency-Key`.

**Postconditions (Success):** the rate stored (version 1); an `audit_event` `exchange_rate.create` (INFO), entity type `exchange_rate`, with `currency`, `rateDate`, `rate`, `source` and `sourceNote`.

**Rules:** BR-INT-003

**Prototype:** V231 `bba32ManualSave` L15320 (upsert by date, status MANUAL VALIDADO). Deliberate differences: rows of "Prototype parity", "Tipo de Cambio · Banguat".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the date, the rate, the source and, for a manual rate, its note; clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/exchange-rates` with the body and an `Idempotency-Key` for this intention |
| 3 | System | Checks `exchange_rate.create` (E1); validates the body (E2) |
| 4 | System | In one transaction: inserts the rate unless the company has one for that currency and date (E3); writes the audit event |
| 5 | System | Answers `201` with the rate, `Location: /api/v1/exchange-rates/{id}` and `ETag: "1"` |
| 6 | Web | Shows "Tipo de cambio registrado." and reads the list again |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-INT-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `exchange_rate.create` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INT-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `currency` missing (`REQUIRED`) or not `USD` (`NOT_ALLOWED_VALUE`, `allowed`); `rateDate` missing or not a date (`REQUIRED`, `INVALID_FORMAT`), before 2000-01-01 or after today in Guatemala (`OUT_OF_RANGE`, `min`, `max`); `rate` missing (`REQUIRED`), not a string of digits with an optional point and at most six places, a JSON number included (`INVALID_FORMAT`), or not above 0 and below 1 000 (`OUT_OF_RANGE`, `min` `"0"`, `max` `"1000"`, both excluded); `source` missing or not `BANGUAT` or `MANUAL`; `sourceNote` missing for `MANUAL` (`REQUIRED`), over 500 characters after trimming (`TOO_LONG`) or with a line break or a control character (`INVALID_FORMAT`); an unknown field (`UNKNOWN_FIELD`). Every error in one answer; nothing stored |

**E3: The date has a rate** (at Step 4) `INT_RATE_EXISTS` (BR-INT-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The company has a rate of that currency and date, stored before or by a request committed while this one waited on the unique key: `409` with `params` `id`, `currency`, `rateDate`, `rate` and `source` of the stored rate; nothing stored |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`: `400 VALIDATION_FAILED` naming the header; the same key with the same body: the first answer again, nothing stored twice; with another body: `422 IDEMPOTENCY_KEY_REUSED`; while the first still runs: `409 IDEMPOTENCY_IN_PROGRESS` |

#### Alternative Flows

**A1: Banguat's rate with a note** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `BANGUAT` rate may carry a note too (where it was read); stored as sent, trimmed |

**A2: Banguat's rate fetched by the system** (slice 16e, BR-INT-015, ADR-0027; no endpoint, no session) [job]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | At 07:00 and 15:00 America/Guatemala and once when the application is ready (off unless `bba.fx.banguat.enabled`), one instance holding the pass's advisory lock calls Banguat's `TipoCambioDia` once, through the port `BanguatRates` |
| 2 | System | A failed call, a reply that does not read, a rate not above 0 and below 1 000, one of more than 6 places or one dated later than today or more than 7 days before it: nothing is written, the next run tries again |
| 3 | System | For every company with users, in the company's own transaction: the rate is stored as `BANGUAT` with no note, `created_by` null, audited as the system actor, unless the date already has a rate of the company, live or voided; a company that fails is logged and the others still store it |
| 4 | Person | A rate they do not accept is voided by any user (the system is its author, BR-INT-014) and the date's rate is typed with UC-INT-010 |

Tests: TC-INT-010-11 (stored per company, one call), TC-INT-010-12 (a typed rate stays), TC-INT-010-13 (a failed or unusable reply writes nothing), TC-INT-010-14 (Banguat's reply read; a doctype refused), TC-INT-010-15 (the stored rate serves a document).

#### API Endpoint

`POST /api/v1/exchange-rates`: synchronous, tag `INT`. **`Idempotency-Key` required** (a create, `API_CONVENTIONS.md` section 8). No `If-Match` (a create). Body: `currency` (`USD`), `rateDate` (ISO date), `rate` (decimal string, up to six places, above 0 and below 1 000), `source` (`BANGUAT`, `MANUAL`), `sourceNote` (0 to 500, single line; required for `MANUAL`). Answer: UC-INT-009's item. The rate is stored as sent, never rounded (`numeric(18,6)`, ADR-0005). The unique key `exchange_rate_date_uq` answers the race: the insert skips a conflicting row (`ON CONFLICT DO NOTHING`) and the stored rate is read back for E3, never a `500`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "currency": "USD", "rateDate": "2026-12-11", "rate": "7.62635", "source": "MANUAL",
  "sourceNote": "Tipo de cambio de referencia publicado en banguat.gob.gt el 11/12/2026" }
```

**Sample Response** `201`, `Location: /api/v1/exchange-rates/{id}`, `ETag: "1"`: UC-INT-009's item.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `INT_RATE_EXISTS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-010-01 | Record Banguat's and a manual rate (BR-INT-003) | none | A `BANGUAT` rate of today `"7.62635"` with no note; a `MANUAL` rate of yesterday `"7.8"` with its note padded by spaces | `201` each with `Location` and `ETag: "1"` | `rate` `"7.626350"` and `"7.800000"`; the note trimmed; one `exchange_rate.create` event each with the actor and the five fields | api |
| TC-INT-010-02 | The body's checks (E2) | none | `currency` `EUR`; `rate` `0`, `"1000"`, `"7.1234567"`, `"7,5"`, the number 7.5, `"-1"`; `rateDate` tomorrow in Guatemala, `1999-12-31`, `2026-02-30`; `source` `WEB`; `MANUAL` with no note, with a note of 501 characters, with a line break; an unknown field | `400 VALIDATION_FAILED` with the field and its code each | Nothing stored | api |
| TC-INT-010-03 | One rate per date (E3); tenants | A `BANGUAT` rate of a date in tenant A | A `MANUAL` rate of that date in A; two first rates of a new date at once; the date's rate in tenant B | `409 INT_RATE_EXISTS` with the stored rate's `id`, `rate` and `source`; one `201` and one `409`; `201` in B | A's rate unchanged; one row per date | api |
| TC-INT-010-04 | Permission and the key (E1, E4) | The treasurer (no `exchange_rate.create`); a holder | `POST` as the treasurer; as the holder with no key; the same key and body twice; the same key with another rate | `403` with `exchange_rate.create`; `400` naming the header; `201` twice with one id; `422 IDEMPOTENCY_KEY_REUSED` | One row stored | api |
| TC-INT-010-05 | The rate of a document's date (`ledger.api.ExchangeRates.on`, BR-INT-003) | Rates on a Friday and the Thursday before, none since | `on` that Friday; the Sunday after; the 7th day after the Friday; the 8th; the Wednesday before the Thursday | The Friday's rate; the Friday's rate with its date; the Friday's; none; none | The answer names the date of the rate used; a later rate is never taken | api |
| TC-INT-010-06 | The database keeps the rates (BR-INT-003) | none | As the owner: a rate of `EUR`; a rate of 0 and of 1 000; a `MANUAL` rate with no note and with an empty one; a note of 501; a date before 2000; a second rate of a date; as the application role an `UPDATE` and a `DELETE` | Each refused | The checks, the unique key and the grants | api |
| TC-INT-010-07 | Record a manual rate on screen | The accountant | "Registrar tipo de cambio"; a free date before today, "7,8" and "Manual" with a note; "Registrar" | "Tipo de cambio registrado."; the row "7.80000", "Manual" and the note | Rates cannot be removed, so the spec picks a date with no rate and may run again; not run (written for the orchestrator's e2e gate) | e2e |
| TC-INT-010-11 | The fetched rate is stored for each company (A2, BR-INT-015) | Two companies; a stub of the port answers today's `7.62635` | The pass | One call; a `BANGUAT` row in each, no note, `created_by` null, one audit event as the system | `rows`, `audit_event` | api |
| TC-INT-010-12 | A date that has a rate is left alone (A2) | A `MANUAL` rate of today | The pass twice | Nothing stored; the `MANUAL` rate stays | `rows` | api |
| TC-INT-010-13 | A failed fetch or an unusable reply writes nothing (A2) | A stub answering null; a rate of 0, 1 000, seven places, tomorrow, 8 days ago; no client bean | The pass | No row; the pass reports no rate | `rows` | api |
| TC-INT-010-14 | Banguat's reply is read (A2) | Banguat's documented SOAP reply; `<a/>`, text, a doctype with an entity, a rate `abc` | `HttpBanguatRates.parse` | The date and the rate; null for the others | the parsed value | api |
| TC-INT-010-15 | The stored rate serves a document (A2, BR-INT-003) | A fetched rate of today | `ExchangeRates.on(today)` | The rate, source `BANGUAT` | `source` | api |

### UC-INT-018: Void a stored exchange rate

**Goal:** The accountant corrects a mistyped rate: another person voids it, and the date takes the rate typed again.

**Description:** Slice 16b stage 1 (designed and built 2026-12-11; the "As built, 16a" note of the approved list `16-v231.md`, the standing decision of 2026-12-11; BR-INT-014). Voids one stored rate with a reason of 3 to 500 characters. The rate is locked `FOR UPDATE`, so a supplier invoice that cites it (`FOR SHARE`, UC-PAY-003) either committed before the void reads its holds or waits and finds the rate voided. The void is refused when the typist asks for it (`JRN_VOID_BY_AUTHOR`, BR-APR-007) and while a posted supplier invoice converted at the rate (`INT_RATE_IN_USE`; from slice 16c also an import file or a DUCA). A voided rate is no rate for `ledger.api.ExchangeRates`; its date takes a new one (UC-INT-010) and the voided row stays in the list with its status, who voided it, when and why. A document keeps the rate it cited.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`exchange_rate.create`: `CONTADOR`, `FIN_GER`, `ADMIN`), not the one who typed the rate |
| Trigger | "Anular" on a rate's row of "Tipo de cambio · Banguat" |

**Preconditions:** Permission `exchange_rate.create` (the void takes no code of its own: the standing decision of 2026-12-11); `If-Match` with the version read.

**Postconditions (Success):** the rate `VOIDED` (version up by one) with `voidedAt`, `voidedBy` and `voidReason`; an `audit_event` `exchange_rate.void` (INFO), entity type `exchange_rate`, with `currency`, `rateDate`, `rate` and `reason`.

**Rules:** BR-INT-014, BR-INT-003, BR-APR-007

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular" on a rate, types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/exchange-rates/{id}/void` with `If-Match` and `{ "reason" }` |
| 3 | System | Checks `exchange_rate.create` (E1), the version (E2) and the reason (E2) |
| 4 | System | Locks the rate `FOR UPDATE`; refuses it voided already (E3), typed by the caller (E4) or cited by a posted document (E5) |
| 5 | System | Marks it `VOIDED`; writes the audit event; answers `200` with the rate and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-INT-014): `403` with `params.permission` = `exchange_rate.create`.

**E2: Version or body** (at Step 3) `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `VALIDATION_FAILED` (`reason` missing, under 3 or over 500 characters, or with a control character).

**E3: Already voided** (at Step 4) `INT_RATE_VOIDED` (409, BR-INT-014).

**E4: Voided by its typist** (at Step 4) `JRN_VOID_BY_AUTHOR` (422, BR-APR-007) with `params.document` = `EXCHANGE_RATE`.

**E5: A document converted at it** (at Step 4) `INT_RATE_IN_USE` (409, BR-INT-014) with `params.document` (`SUPPLIER_INVOICE`). The invoice must be voided first.

**E6: Not found** (at Step 4) `RESOURCE_NOT_FOUND` (404): an unknown id or another company's.

#### Alternative Flows

**A1: Retyping** (after Step 5): the date is free: UC-INT-010 records the corrected rate.

#### API Endpoint

`POST /api/v1/exchange-rates/{id}/void`: synchronous, tag `INT`, `If-Match` required, no `Idempotency-Key` (a second call answers `INT_RATE_VOIDED`). Body `{ "reason": string }`. `200` with the rate (UC-INT-009's item with `status`, `voidedAt`, `voidedBy`, `voidedByName`, `voidReason`) and `ETag`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "reason": "Cotización mal digitada" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `JRN_VOID_BY_AUTHOR` (422), `INT_RATE_VOIDED` (409), `INT_RATE_IN_USE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-018-01 | A rate is voided by another person and typed again (E1..E5, A1) | A rate typed by the accountant | The typist voids it; another holder voids with a stale version, with a 2-character reason, then rightly; the same again; a user without the code; the date's rate typed again; the list | `422 JRN_VOID_BY_AUTHOR`; `412 VERSION_CONFLICT`; `400`; `200` with `status` `VOIDED` and `ETag: "2"`; `409 INT_RATE_VOIDED`; `403`; `201`; both rows listed | `voidedBy`, `voidedAt`, `voidReason`; the date's lookup finds the new rate; one `exchange_rate.void` event | api |
| TC-INT-018-02 | The database keeps the void (BR-INT-014) | A voided rate | As the owner: an `UPDATE` of a voided rate, of the rate's value, of a rate that is not voided with no reason or one of a character, a `DELETE`, a second active rate of the date | Each refused | `exchange_rate_guard`, `exchange_rate_void_ck`, `exchange_rate_void_reason_ck`, `exchange_rate_date_uq` | api |
| TC-INT-018-03 | A rate is voided on screen | A rate typed by the accountant | The finance manager clicks "Anular" on its row, types the reason | The row says "Anulado" and has no "Anular" | the toast | e2e |

### UC-INT-011: See a row's lines with the map's answer for each

**Goal:** The accountant sees what a received DTE bought, line by line, and which of the company's items each goods line is.

**Description:** Slice 17-rest (designed 2026-12-10; BR-INT-009, BR-INT-010). Returns a row's lines from its XML in their order, each with the equivalence its key finds (`map`: the item and the factor, or `null`) and, when the line resolves, its base quantity and price per base unit (`resolved`), else the reason it does not (`issue`): `SERVICE_LINE` (a service line, never mapped), `NO_MAP` (no equivalence for its key), `PRODUCT_NOT_AVAILABLE` (the equivalence's item is inactive, not a good or not for purchase now; `reason` as `INT_MAP_PRODUCT_NOT_ALLOWED`'s), `QUANTITY_OUT_OF_RANGE` (`quantity × factor` above 999 999 999 999 thousandths), `PRICE_NOT_EXACT` (the total, less the line's IDP since slice 17-rest stage 5, BR-TAX-030, does not divide into whole cents per base unit, or nothing is left of it). Shown on the batch's page as the row's panel "Detalle del XML y equivalencias" (V231's L22174), with "Guardar equivalencia" (UC-INT-012) on each goods line for a holder of `dte_import.create`; read by the record form's prefill (UC-INT-004 as revised). A row with no lines answers an empty list; a goods line whose key has no equivalence (`dte_item_map`, stage 4) answers `NO_MAP`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a row's detail on the batch's page, or "Registrar" on a row with lines |

**Preconditions:** Permissions `dte_import.read` and `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INT-009, BR-INT-010, BR-INV-017, BR-APR-005, BR-TAX-030

**Prototype:** V231 `resolved70` L22171, the table L22174. Deliberate differences: rows of "Prototype parity", "Base única SAT/FEL".

**Counts:** none: at most 200 lines, the whole list.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the row's detail |
| 2 | Web | Sends `GET /api/v1/dte-batches/{id}/rows/{rowId}/lines` |
| 3 | System | Checks `product.read` as well (E1); in a read-only transaction reads the row of that batch (E2) and its lines by `line_no`; computes each goods line's key (BR-INT-010) and reads the equivalences of those keys under the row's issuer NIT (one statement) and their items through `purchasing.api.PurchasableProducts` (one statement); resolves each line |
| 4 | System | Answers `200` with the row's id, version, issuer NIT and `lineCount`, and `items` |
| 5 | Web | Shows the table: Descripción del proveedor, Cantidad / unidad, Importe, Artículo interno, Unidades base por unidad del DTE, the line's state ("Resuelta", or the issue's text) and the line's action |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.read`: `403` with `params.permission` = `dte_import.read`; with it but without `product.read`: `403` with `product.read` |

**E2: Batch or row not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch or the row does not exist, belongs to another tenant, is not a UUID, or the row is of another batch: `404` |

#### Alternative Flows

**A1: An equivalence whose item is no longer available** (at Step 3) (BR-INT-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line carries its `map` and `issue` `PRODUCT_NOT_AVAILABLE` with its `reason`; `resolved` `null`. The equivalence stays until a person replaces or removes it |

#### API Endpoint

`GET /api/v1/dte-batches/{id}/rows/{rowId}/lines`: synchronous, tag `INT`. Not paged (at most 200 lines), in `line_no` order (unique within the row). No filter or sort parameter (`QUERY_PARAM_INVALID` for any). Item: `lineNo`, `description`, `unit`, `kind` (`B`, `S`), `quantity` (thousandths of the DTE's unit), `total`, `vat`, `idp`, `otherTax` (cents), `map` (`{ id, version, product: { id, code, name, unit }, factor }` or `null`), `resolved` (`{ productId, baseQuantity, unitPrice }`: thousandths of the base unit and cents per base unit, IVA included; or `null`), `issue` (`{ code, params }` or `null`).

**Sample Response** `200`

```json
{ "rowId": "…", "version": 2, "issuerNit": "1234567K", "lineCount": 2,
  "items": [
    { "lineNo": 1, "description": "ACEITE VEGETAL 1 LT", "unit": "CAJA", "kind": "B", "quantity": 2000, "total": 57600,
      "vat": 6171, "idp": 0, "otherTax": 0,
      "map": { "id": "…", "version": 1, "product": { "id": "…", "code": "AB-0102-0007", "name": "Aceite vegetal 1 L", "unit": "unidad" }, "factor": 12 },
      "resolved": { "productId": "…", "baseQuantity": 24000, "unitPrice": 2400 }, "issue": null },
    { "lineNo": 2, "description": "FLETE", "unit": "UNI", "kind": "S", "quantity": 1000, "total": 5600,
      "vat": 600, "idp": 0, "otherTax": 0, "map": null, "resolved": null, "issue": { "code": "SERVICE_LINE", "params": {} } } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-011-01 | A row's lines with their answers (BR-INT-010) | An XML row of seven lines: a goods line mapped with factor 12 whose total divides; one mapped whose total does not; one mapped to an item since turned not for purchase; one with no equivalence; a service line; one mapped whose `quantity × factor` overflows; one whose description differs from the saved key only in case, accents, ñ and punctuation | `GET` | `200` | `resolved` with `baseQuantity` 24000 and `unitPrice` 2400; `PRICE_NOT_EXACT`; `PRODUCT_NOT_AVAILABLE` with `reason` `NOT_PURCHASABLE`; `NO_MAP`; `SERVICE_LINE`; `QUANTITY_OUT_OF_RANGE`; the last found by its key; lines in `line_no` order | api |
| TC-INT-011-02 | A row with no lines, and a goods line with no equivalence | A CSV row; an XML row of a goods line | `GET` each | `200` | `items` empty; the goods line `NO_MAP` | api |
| TC-INT-011-03 | Permissions, parameters and tenants | A holder of `dte_import.read` without `product.read`; a row of tenant A; an equivalence of tenant B with A's key | `GET` as that user; `foo=1`; as a user of B; A's row as A | `403` with `product.read`; `400 QUERY_PARAM_INVALID`; `404`; `200` with `map` `null` | B's equivalence never seen | api |
| TC-INT-011-04 | A goods line's price leaves its IDP out (slice 17-rest stage 5, BR-TAX-030) | Equivalences of factor 1 for three items | An XML row: ten gallons of 45 000 with IDP 4700; three of 1001 with IDP 1; one unit of 500 with IDP 500 | `200` | The first resolved at 4030 a gallon, with `idp` 4700; the other two `PRICE_NOT_EXACT` (1000 over three; nothing left) | | api |

### UC-INT-012: Save a line's equivalence (create or replace)

**Goal:** The accountant tells the system once which of the company's items a supplier's DTE line is, and how many base units one DTE unit holds, so the next DTEs of that supplier come with the item.

**Description:** Slice 17-rest (designed 2026-12-10; BR-INT-010). Saves the equivalence of a key (the issuer's NIT, the line's description and unit, kind `B`) to an item and a factor: the server normalises the NIT (BR-SUP-007) and the description and unit into the key (one function, the same the lookup of UC-INT-011 uses), refuses an item that is not an active `PRODUCTO` for purchase, and creates the key's row or replaces its item and factor. Saved from the row's panel ("Guardar equivalencia" / "Actualizar equivalencia", with the confirmation "¿Guardar equivalencia para este NIT, descripción y unidad en futuras compras?") and from "Equivalencias de proveedor" (UC-INT-013). Nothing already recorded changes: an equivalence only prefills later forms (UC-INT-004).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Guardar equivalencia" on a goods line of a row's detail, or "Editar" on the equivalences' list; confirms |

**Preconditions:** Permissions `dte_import.create` and `product.read`. `If-Match` the key's equivalence's version, `"0"` when it has none.

**Postconditions (Success):** the key's row created (version 1) or its item and factor replaced (version one higher); an `audit_event` `dte_item_map.save` (INFO), entity type `dte_item_map`, with the NIT, the key, the item's code and the factor, and on a replacement the previous item's code and factor.

**Rules:** BR-INT-010, BR-INV-017, BR-PUR-008, BR-SUP-007, BR-APR-005

**Prototype:** V231 `mapping70` L22172 (the factor's check and the confirmation). Deliberate differences: rows of "Prototype parity", "Base única SAT/FEL".

**Lock order:** the key's row (`FOR NO KEY UPDATE`, or the insert's unique key), then the product read `FOR SHARE` (so it cannot become unavailable between the check and the commit) through `purchasing.api.PurchasableProducts` (new with stage 4: `integrations` may not depend on `inventory`, so purchasing, which may, answers whether a product is a good for purchase by `inventory.api.Products`, BR-INV-017, and names the products of ids).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the item (searched by code or name) and the factor ("Unidades base por unidad del DTE", 1 by default), clicks "Guardar equivalencia", confirms |
| 2 | Web | Sends `PUT /api/v1/dte-item-map` with the body and `If-Match` |
| 3 | System | Checks `product.read` as well (E1); validates the body (E2) and computes the key |
| 4 | System | In one transaction: locks the key's row, or finds none (E3 on the version); reads the product `FOR SHARE` and checks it (E4) |
| 5 | System | Inserts the row, or updates its item and factor with a conditional update on its version; writes the audit event |
| 6 | System | Answers `200` with the equivalence and `ETag` its version |
| 7 | Web | Shows "Equivalencia guardada." and reads the row's lines again |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.create`: `403` with `params.permission` = `dte_import.create`; with it but without `product.read`: `403` with `product.read` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INT-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `issuerNit` missing or not a NIT once normalised (`INVALID_FORMAT`); `description` missing, or its key empty or over 200 (`REQUIRED`, `TOO_LONG`); `unit`'s key over 40 (`TOO_LONG`); `kind` not `B` (`NOT_ALLOWED_VALUE`); `productId` missing or not a UUID; `factor` missing, not a whole number, or outside 1 to 100 000 (`OUT_OF_RANGE`); an unknown field (`UNKNOWN_FIELD`); a `productId` of no product of the company (`REFERENCE_NOT_FOUND`) |

**E3: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` not the key's version (`"0"` when another person saved it since): `412` with `params.current`; missing: `428`. Two first saves of one key at once: the second waits on the unique key, then answers `412` with the real version |

**E4: The item cannot be mapped** (at Step 4) `INT_MAP_PRODUCT_NOT_ALLOWED` (BR-INT-010, BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The product is inactive, a service, or not for purchase: `422` with `params.productId` and `params.reason` (`INACTIVE`, `NOT_A_GOOD`, `NOT_PURCHASABLE`, the first that applies in that order); nothing saved |

**E5: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1`; nothing saved |

#### Alternative Flows

**A1: Nothing changes** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The key already maps to that item with that factor: `200`, no write, no audit event, the version unchanged |

#### API Endpoint

`PUT /api/v1/dte-item-map`: synchronous, tag `INT`. **`If-Match` required** (`"0"` for a key with no equivalence; the pattern of UC-TRE-030). No `Idempotency-Key` (a PUT of the key's whole state). Body: `issuerNit`, `description` (1 to 500, as the DTE line gives it), `unit` (0 to 40, `""` when the line has none), `kind` (`B`), `productId`, `factor` (1 to 100 000). Answer: `{ id, version, issuerNit, descriptionKey, unitKey, kind, product: { id, code, name, unit, active, good, purchasable, unavailable }, factor, createdAt, createdBy, updatedAt, updatedBy }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "issuerNit": "1234567-k", "description": "Aceite vegetal 1 lt.", "unit": "caja", "kind": "B",
  "productId": "0193c1a0-2b00-7a10-8c01-000000000p07", "factor": 12 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `INT_MAP_PRODUCT_NOT_ALLOWED` (422), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-012-01 | Save and replace (BR-INT-010) | An active good for purchase P1 and P2; no equivalence | The sample with `If-Match: "0"`; the same key written "ACEITE VEGETAL 1 LT" and "CAJA" with P2 and factor 24 and `If-Match: "1"`; the same again with `If-Match: "2"` | `200` version 1; `200` version 2; `200` version 2 | The key `ACEITE VEGETAL 1 LT` / `CAJA` and the NIT `1234567K` stored; two `dte_item_map.save` events, the second with the previous item and factor; none for the third | api |
| TC-INT-012-02 | The body's checks (E2) | none | `kind` `S`; `factor` 0, 100 001, 1.5; a description of punctuation only; a unit of 41 letters; `issuerNit` `abc`; an unknown field; another tenant's product | `400 VALIDATION_FAILED` with the field and its code each | Nothing saved | api |
| TC-INT-012-03 | The item must be a good for purchase (E4) | An inactive good; a service; a good not for purchase | Save each | `422 INT_MAP_PRODUCT_NOT_ALLOWED` with `INACTIVE`, `NOT_A_GOOD`, `NOT_PURCHASABLE` | Nothing saved | api |
| TC-INT-012-04 | Versions and two first saves | An equivalence at version 2 | `If-Match: "1"`; none; two first saves of a new key at once | `412` with `current` 2; `428`; one `200` and one `412` with `current` 1 | One row per key | api |
| TC-INT-012-05 | Permissions and tenants | The auditor; a holder of `dte_import.create` without `product.read`; tenant B with the same key | Save as each; save in B | `403` with `dte_import.create`; `403` with `product.read`; `200` in B, A's row unchanged | | api |
| TC-INT-012-06 | Save from a row and see it resolve on screen | The accountant; an XML batch the spec imports with a goods line | Open the row's detail; "Guardar equivalencia" with an item and a factor; confirm | "Equivalencia guardada."; the line "Resuelta" | In `finally` the equivalence removed and the row discarded; not run (written for the orchestrator's e2e gate) | e2e |
| TC-INT-012-07 | The database keeps the map (BR-INT-010) | An equivalence | As the owner: insert at version 2; change the key; raise the version by 2 or not at all; a factor of 0 or 100 001; another tenant's product; insert a lower-case key, a doubled or surrounding space, an empty description key, a unit key of 41, kind `S`; `TRUNCATE`; then a well-formed insert and update | Each refused; the last two accepted | The guard, the checks, the composite foreign key and the no-truncate trigger | api |

### UC-INT-013: List the equivalences

**Goal:** The accountant sees what the company has mapped, by supplier, to correct or remove it.

**Description:** Slice 17-rest (designed 2026-12-10; BR-INT-010). Lists the company's equivalences with their item (and whether it is still usable), filtered by the issuer's NIT, by item and by the description, newest change first. The page "Equivalencias de proveedor" (`/integraciones/equivalencias`), in the menu beside "DTE recibidos", with "Editar" (UC-INT-012) and "Eliminar" (UC-INT-014) for a holder of `dte_import.create`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens "Equivalencias de proveedor" |

**Preconditions:** Permissions `dte_import.read` and `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INT-010, BR-APR-005

**Prototype:** none (V231 never lists its `felAliases`). Deliberate differences: rows of "Prototype parity", "Base única SAT/FEL".

**Counts:** none: `hasNext` only.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page; may type a NIT or a text |
| 2 | Web | Sends `GET /api/v1/dte-item-map` with the filters and page of the URL |
| 3 | System | Checks `product.read` as well (E1); validates the parameters (E2); reads one page plus one row, ordered |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table: NIT del proveedor, Descripción, Unidad, Artículo (code and name; "No disponible" when inactive, not a good or not for purchase), Factor, Modificado (date and by whom), the actions; empty: "Sin equivalencias guardadas." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.read`: `403` with `dte_import.read`; with it but without `product.read`: `403` with `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `nit` not a NIT once normalised, `productId` not a UUID, `q` empty or over 100: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/dte-item-map`: synchronous, tag `INT`. **Offset pagination** (`page`, `size` up to 200, default 50). Filters: `nit` (the issuer's NIT, normalised, exact), `productId`, `q` (contains, ignoring case and accents: the description's key; the items are another module's, read through `purchasing.api.PurchasableProducts` for the page's rows only, so they are filtered by id, never searched). Sortable fields: `updatedAt`, `issuerNit`; default `-updatedAt`, then the id. Item: UC-INT-012's answer. Index: `dte_item_map_key_uq` (the unique key, starting with `tenant_id, issuer_nit`) serves `nit`; the default order over the company's equivalences (hundreds to a few thousand) is a sort of the tenant's rows, stated, no index of its own.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-013-01 | The list, its filters and order | Three equivalences of two NITs, two saved in the same second; one whose item was since made inactive | none; `nit` in another format; `productId`; `q` a description in lower case without accents; `sort=issuerNit`; `size=1&page=2` | The newest first, the tie by id; filtered; sorted | The inactive item's `product.active` false | api |
| TC-INT-013-02 | Invalid parameters, permissions and tenants | Equivalences in tenant A; the treasurer | `nit=abc`; `sort=factor`; `size=201`; `foo=1`; as the treasurer; as a user of B | `400` each with its code; `403`; `200` empty | Nothing of A in B's answer | api |
| TC-INT-013-03 | The page on screen | The accountant; an equivalence the spec saves | Open "Equivalencias de proveedor"; search its NIT | The row with its item and factor | In `finally` the equivalence removed; not run | e2e |

### UC-INT-014: Remove an equivalence

**Goal:** The accountant removes a mapping that is wrong or no longer used.

**Description:** Slice 17-rest (designed 2026-12-10; BR-INT-010). Deletes one equivalence (a configuration row, not a document: the audit event keeps what it was). Lines of later reads answer `NO_MAP` for its key; nothing recorded changes. "Eliminar" on the equivalences' list, with the confirmation "¿Eliminar esta equivalencia? Las facturas ya registradas no cambian."

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Eliminar" on a row of "Equivalencias de proveedor"; confirms |

**Preconditions:** Permission `dte_import.create`; `If-Match` the equivalence's version.

**Postconditions (Success):** the row deleted; an `audit_event` `dte_item_map.remove` (INFO) with the NIT, the key, the item's code and the factor.

**Rules:** BR-INT-010, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Eliminar", confirms |
| 2 | Web | Sends `DELETE /api/v1/dte-item-map/{id}` with `If-Match` |
| 3 | System | In one transaction: deletes the row of that id and version (E2, E3); writes the audit event |
| 4 | System | Answers `204` |
| 5 | Web | Shows "Equivalencia eliminada." and reloads the list |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `dte_import.create` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist (removed since), belongs to another tenant, or is not a UUID: `404` |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; missing: `428`; nothing removed |

#### Alternative Flows

None.

#### API Endpoint

`DELETE /api/v1/dte-item-map/{id}`: synchronous, tag `INT`. **`If-Match` required.** Answer `204`. A configuration row's removal (as a price tier's), not a document's: `API_CONVENTIONS.md` section 4's "drafts only" is about documents.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-014-01 | Remove | An equivalence at version 2 and a row whose line it resolves | `DELETE` with `If-Match: "2"`; again | `204`; `404` | One `dte_item_map.remove` event with the key and the item; the line now `NO_MAP` | api |
| TC-INT-014-02 | Versions, permissions and tenants | An equivalence of tenant A at version 1; the auditor | `If-Match: "2"`; none; as the auditor; as a user of B | `412` with `current` 1; `428`; `403`; `404` | Still there after each | api |
| TC-INT-014-03 | Remove on screen | The accountant; an equivalence the spec saves | "Eliminar", confirm | "Equivalencia eliminada."; the row gone | Not run | e2e |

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
| UC-INT-002 | Implemented (backend and web) (backend 2026-11-27, stage 1; web 2026-11-28, increment 10b web stage); revision 17-rest (XLSX, XML with lines, A4, A5, E6) designed 2026-12-10 (stage 1), backend 2026-12-10 (stage 3: migration `int_dte_row_lines`, `DteImportService`, `DteXmlImportApiTest`, TC-INT-002-12..15); web 2026-12-10 (stage 3: `@bba/ui`'s `readXlsx` and `parseXmlDocument`, `dte-xml.ts`, the page taking one CSV or XLSX or up to 200 XML, `bba-file-upload`'s `multiple`; an XLSX's number cells follow the separator chosen, `sheetRows`; TC-INT-002-16 written, not run) |
| UC-INT-003 | Implemented (backend and web) (backend 2026-11-27, stage 1; web 2026-11-28, increment 10b web stage); a duplicate whose live invoice differs from the DTE, `DUPLICATE_DIFFERS` and `DUPLICADA_DIFIERE`, backend and web 2026-11-30 (fix round of slice 11a-1, TC-INT-003-12); slice 12a stage 3 (2026-12-02): the accounts of catalogue nodes and products controlled (BR-INV-015) through `ledger.api.ControlledAccounts`, answered by `inventory` (the expense check, TC-INT-003-13); revision 12c (the pending amount per presentation, BR-PUR-008) backend implemented 2026-12-07, slice 12c stage 2 (TC-INT-003-14); revision 17-rest (`lineCount`, `receiverNit`, `RECEIVER_NOT_COMPANY`, `LINES_PRESENT`) designed 2026-12-10 (stage 1); revision 17-rest (`lineCount`, `receiverNit`, `RECEIVER_NOT_COMPANY` through `org.api.CompanyProfile`, `LINES_PRESENT`) backend 2026-12-10 (stage 3, TC-INT-003-16); its web 2026-12-10 (stage 3: the batch's origin, its XML lines and attached count, a row's lines and receiver, and the two issues' texts) |
| UC-INT-004 | Implemented (backend and web) (backend 2026-11-28, stage 2; web 2026-11-28, increment 10b web stage); A4 (a waiting invoice, slice 12c): backend 2026-12-07, stage 3 (`DteStore.LIVE_STATUSES`, `V20261207234500__int_dte_row_waiting_invoice`); revision 17-rest (the form prefilled from the lines, web only) designed 2026-12-10 (stage 1); revision 17-rest (the form prefilled from the XML's lines, web only) 2026-12-10, stage 4 (`xmlPrefillLines`, `InvoiceFormComponent.useLines`; TC-INT-004-20 written, not run) |
| UC-INT-005 | Implemented (backend and web) (backend 2026-11-28, stage 2; web 2026-11-28, increment 10b web stage); A3 (a supplier with open orders waits, slice 12c): backend 2026-12-07, stage 3 (`SupplierInvoiceService.recordExpenses`); revision 17-rest (`LINES_PRESENT` out of bulk) designed 2026-12-10 (stage 1) |
| UC-INT-006 | Implemented (backend and web) (backend 2026-11-27, stage 1; web 2026-11-28, increment 10b web stage) |
| UC-INT-008 | Implemented (backend and web): backend with slice T-SUP stage 3 (2026-12-08: `ReceivedDtes.kt`, `V20261209000600__int_dte_row_issuer`; the row's shape gains `batch`, `null` in UC-INT-003's batch; `TESORERIA` seeded with `dte_import.read`), web with its stage 4 (the supplier page's tab "DTE SAT recibidos", `partners`' `supplier-dtes.ts`; TC-INT-008-05); UC-INT-007 stays slice 23c's |
| UC-INT-009 | Implemented (backend and web) (designed and built 2026-12-11, slice 16a: `ledger.fx.ExchangeRateController`, `ExchangeRateService`, migration `V20261211100000__int_exchange_rate`; TC-INT-009-01..03; web: the ledger area's "Tipo de cambio · Banguat", `/contabilidad/tipos-de-cambio`, the rail's entry for any user with a permission; e2e TC-INT-009-04 written, not run) |
| UC-INT-010 | Implemented (backend and web) (designed and built 2026-12-11, slice 16a: the same, `ledger.api.ExchangeRates` implemented by `ExchangeRateService`, `exchange_rate.create` seeded for `ADMIN`, `CONTADOR` and `FIN_GER`; TC-INT-010-01..06; web: "Registrar tipo de cambio"; e2e TC-INT-010-07 written, not run) |
| UC-INT-018 | Implemented (backend and web) (designed and built 2026-12-11, slice 16b stage 1: `ExchangeRateService.void`, `V20261212030000`, `V20261212030100`; TC-INT-018-01, 02; web: "Anular" on the rates page; e2e TC-INT-018-03 written, not run) |
| UC-INT-011 | Implemented (backend and web) (designed 2026-12-10, slice 17-rest stage 1; the endpoint 2026-12-10, stage 3; the lines resolved through the map and the web's panel "Detalle del XML y equivalencias" 2026-12-10, stage 4: `DteLineService`, `DteItemMapService.equivalences`, `purchasing.api.PurchasableProducts`, `map/lines-dialog.ts`; TC-INT-011-01..03) |
| UC-INT-012 | Implemented (backend and web) (designed 2026-12-10, slice 17-rest stage 1; built 2026-12-10, stage 4: `DteItemMapController`, `DteItemMapService`, `DteItemKeys`, migration `V20261210120000__int_dte_item_map`, the web's `map/map-dialog.ts` from a row's lines and from the list; TC-INT-012-01..05, 07; TC-INT-012-06 written, not run) |
| UC-INT-013 | Implemented (backend and web) (designed 2026-12-10, slice 17-rest stage 1; built 2026-12-10, stage 4: "Equivalencias de proveedor", `/integraciones/equivalencias`, `map/equivalences-page.ts`, guarded on `dte_import.read` and `product.read`; TC-INT-013-01, 02; TC-INT-013-03 written, not run) |
| UC-INT-014 | Implemented (backend and web) (designed 2026-12-10, slice 17-rest stage 1; built 2026-12-10, stage 4; TC-INT-014-01, 02; TC-INT-014-03 written, not run) |
| UC-INT-015 | Implemented (backend and web) (designed and built 2026-12-11, slice 23c; served by `reporting`, `IntegrationsCentre`; TC-INT-015-01, 02, 04 run; TC-INT-015-03 written, not run) |
| UC-INT-016 | Implemented (backend and web) (designed and built 2026-12-11, slice 23c; TC-INT-016-01, 02 run; TC-INT-016-03 written, not run) |

### UC-INT-015: The state of each connection

**Goal:** Whoever looks after the company's integrations sees, on one page, how each connection stands and where to act on it.

**Description:** Slice 23c (designed and built 2026-12-11; the approved list `ledger-platform-v231.md`, gap G-50, c-135 b; BR-INT-011). A read-only page, "Centro de integraciones" (`/integraciones/centro`, the rail's `integrations-centre`), with four cards, each linking to its own screen. It takes no action: the FEL worker retries on its own (ADR-0018). Each card is in the answer only for a holder of the code that reads its screen; a card the session may not read is `null`, never zero (BR-REP-008). The endpoint is `@AuthenticatedOnly` and is served by `reporting` (`reporting.rep.IntegrationsCentre`), which already reads every owner's `api`: **Claude's choice**, so that the module table gains no edge `integrations -> treasury` (the list's proposal) and `backend/CLAUDE.md` needs no change; each figure is still its owner's read (`sales.api.FelQueue`, `treasury.api.StatementStatus`, `integrations.api.ReceivedDteBatches` and `ReceivedDteAlerts`, `ledger.api.ExchangeRates`).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Centro de integraciones" |

**Preconditions:** A session; no permission for the Banguat card.

**Postconditions (Success):** none; a read, in one `REPEATABLE READ` snapshot.

**Rules:** BR-INT-011, BR-REP-008

**Prototype:** V231 `integrations()` L13310, an architecture view of the connections, with no figures. Deliberate difference: ours shows the real state.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page |
| 2 | Web | Sends `GET /api/v1/integrations/status` |
| 3 | System | Reads each card the session's codes allow |
| 4 | System | Answers `200` |
| 5 | Web | Shows the cards. **FEL** (`sale.read`): the connection ("Simulado", "Conectado" or "No conectado"), sales pending certification, cancellation pending, and rejected in the last 30 days, linking to the queue (UC-INT-016). **DTE recibidos** (`dte_import.read`): the latest five batches and the batches with alerts in the last 90 days, linking to the batches. **Extractos bancarios** (`bank.read`): per active bank account, its latest statement's month and state, or "Sin extractos". **Banguat** (any session): the latest rate with its date and source, and "No conectado" for the automatic fetch (slice 16e) |

#### Error Flows

**E1: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter: `400 QUERY_PARAM_INVALID` with `params.param` |

**E2: No session** (at Step 3) [api] `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `401` |

#### Alternative Flows

**A1: A card the session may not read.** Its field is `null` and the web leaves the card out. A session with no permission sees only the Banguat card.

**A2: No certifier.** `fel.connection` is `NONE` (BR-INT-006: production fails closed until a real certifier is configured): the web shows "No conectado". With the simulated certifier it is `SIMULATED`; with a real one `CONNECTED`.

#### API Endpoint

`GET /api/v1/integrations/status`: synchronous, tag `INT`. No parameters.

**Counts:** the FEL figures are `count(*)` over `sale` by `fel_status`, through `sale_fel_open_idx` (the two pending states) and `sale_date_idx` (the rejections of the window: the sale's date on or after today less 30 days, as "Por atender" counts them, BR-SAL-013, the state checked on the row); the other figures are bounded reads (five batches, one probe per active bank account, one rate).

**Sample Response** `200`

```json
{ "fel": { "connection": "SIMULATED", "pending": 1, "cancellationPending": 0, "rejected": 2, "rejectedDays": 30 },
  "dte": { "latestBatches": [ { "batchId": "0193d0a1-0000-7000-8000-0000000000a1", "importedAt": "2026-12-10T15:02:11Z", "source": "XLSX",
      "fileName": "dte-recibidos.xlsx", "rowCount": 120, "dateFrom": "2026-11-01", "dateTo": "2026-11-30" } ],
    "alertBatches": [], "alertBatchCount": 0, "alertWindowDays": 90 },
  "statements": { "accounts": [ { "bankAccountId": "0193d0a1-0000-7000-8000-0000000000b1", "name": "Cuenta operativa", "bankName": "Banco",
      "year": 2026, "month": 11, "status": "CERRADO", "importedAt": "2026-12-02T14:00:00Z" } ] },
  "banguat": { "latest": { "rateDate": "2026-12-10", "rate": "7.626350", "source": "BANGUAT" }, "lastFetch": null } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-015-01 | Each card for the codes that read it, tenants apart | A company with one waiting, one rejected and one cancelling sale; a second company | `GET` as a reader of sales; of statements and DTEs; of another company; with no permission; with no session | The FEL card with counts 1, 1, 1 and `SIMULATED` and no other card; the other two cards and no FEL; zeros for the other company; only Banguat; `401` | Nothing of one company in another's answer | api |
| TC-INT-015-02 | The Banguat card | A rate dated two days ago; later, twelve days after it | `GET` | The rate with six places; then no rate | The lookup's 7 days (BR-INT-003) | api |
| TC-INT-015-03 | The page on screen | The administrator | Open "Centro de integraciones" from the rail | The cards with their links | Not run (written for the orchestrator's e2e gate) | e2e |
| TC-INT-015-04 | The statements and DTE cards | Three bank accounts (one inactive), statements of two months, one discarded, two batches | `GET` as a reader of statements and DTEs; another company | The newest live statement of each active account by name and the batches newest first; nothing for the other company | BR-INT-011 | api |

### UC-INT-016: The FEL queue

**Goal:** The person who watches the sales sees which sales wait for the certifier, or were rejected by it, and how the worker is doing with each.

**Description:** Slice 23c (BR-INT-011, BR-SAL-010). A list of the sales in one of three states: `PENDIENTE` (issued, the certifier has not answered), `ANULACION_PENDIENTE` (a void asked, not answered) and `RECHAZADO` (the certifier rejected it and the system voided it) whose sale date is within the last 30 days, the window of "Por atender". Each row shows the sale, its receiver, its total, when it entered the state and, from its outbox row of the action, the attempts, the last error and the next attempt. Read only: the worker retries on its own.

| Field | Value |
|---|---|
| Primary Actor | Reader of sales |
| Trigger | Opens "Cola FEL" |

**Preconditions:** A session holding `sale.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INT-011, BR-SAL-010

**Prototype:** none (V231 has no FEL queue view).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cola FEL"; may pick a state, a sort and a page |
| 2 | Web | Sends `GET /api/v1/integrations/fel-queue` with the parameters of the URL |
| 3 | System | Validates the parameters (E1); reads one page plus one row |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows Venta (linking to the sale), Fecha, Estado, Receptor, Total, Intentos, Último error, Próximo intento and Desde; empty: "No hay ventas esperando al certificador." |

#### Error Flows

**E1: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown or repeated parameter, or a `state` outside the three: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside `date` and `attempts`: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

**E2: No session** (at Step 3) [api] `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `401` |

**E3: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A session without `sale.read`: `403` |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/integrations/fel-queue`: synchronous, tag `INT`, served by `reporting`. **Offset pagination** (`page`, `size` up to 200, default 50). Filter: `state` (`PENDIENTE`, `ANULACION_PENDIENTE`, `RECHAZADO`; none: the three). Sortable fields: `date` (the sale's date, then its number) and `attempts` (a sale with no outbox row last); default `date` ascending, oldest first, then the number and the id in the same direction. Item: `{ saleId, number, saleDate, state, receiverName, total, attempts, lastError, nextAttemptAt, rejectCode, since }`; `attempts`, `lastError` and `nextAttemptAt` come from the newest outbox row of the sale's action (`CERTIFY`, or `CANCEL` for `ANULACION_PENDIENTE`), `nextAttemptAt` only while that row is open, `lastError` one of `UNREACHABLE`, `TIMEOUT`, `CERTIFIER_ERROR`, `RECORD_FAILED`. Indexes: `sale_fel_open_idx` (the two pending states), `sale_fel_rejected_idx` (the rejections), `sale_fel_outbox_sale_idx` (the outbox lookup); the queue is small by nature, and each state is read in its own branch.

**Counts:** none (hasNext).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-016-01 | The three states with attempts and errors, the filter, sort and pages, invalid parameters | A sale waiting, one in cancellation, one rejected a day ago, one certified | `GET`; `state=RECHAZADO`; `sort=-attempts&size=1`; `state=OTRO`; `sort=total`; `size=201`; `foo=1` | The three sales and not the certified one; the waiting sale with one attempt and `UNREACHABLE`; the rejected with its code and no next attempt; `400` each with its code | The certified sale never listed | api |
| TC-INT-016-02 | The window, tenants and the code | A rejection; another company; a reader without `sale.read` | `GET` now, 31 days later; as another company; as `bank.read` only; no session | Listed, then gone (and not counted); empty; `403`; `401` | The count agrees with the list | api |
| TC-INT-016-03 | The page on screen | The accountant | Open "Cola FEL" from the rail | The table | Not run (written for the orchestrator's e2e gate) | e2e |


## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_UNAUTHENTICATED` | 401 | UC-INT-001..006, UC-INT-008..014 |
| `AUTH_FORBIDDEN` | 403 | UC-INT-001..006, UC-INT-008, UC-INT-010..014 |
| `CSRF_TOKEN_INVALID` | 403 | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-006, UC-INT-010, UC-INT-012, UC-INT-014 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-010 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-010 |
| `INT_BULK_ROW_REFUSED` | 422 | UC-INT-005 |
| `INT_DTE_LINES_MISMATCH` | 422 | UC-INT-002 (revision 17-rest, E6) |
| `INT_MAP_PRODUCT_NOT_ALLOWED` | 422 | UC-INT-012 (slice 17-rest; its `reason` also a line's `PRODUCT_NOT_AVAILABLE` in UC-INT-011) |
| `INT_RATE_EXISTS` | 409 | UC-INT-010 (slice 16a) |
| `INT_RATE_IN_USE` | 409 | UC-INT-018 (slice 16b) |
| `INT_RATE_VOIDED` | 409 | UC-INT-018 (slice 16b) |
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
| `PAGE_SIZE_INVALID` | 400 | UC-INT-001, UC-INT-003, UC-INT-008, UC-INT-009, UC-INT-013 |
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
| `QUERY_PARAM_INVALID` | 400 | UC-INT-001, UC-INT-003, UC-INT-008, UC-INT-009, UC-INT-011, UC-INT-013, UC-INT-015, UC-INT-016 |
| `RESOURCE_NOT_FOUND` | 404 | UC-INT-003, UC-INT-004, UC-INT-005, UC-INT-006, UC-INT-011, UC-INT-014 |
| `SERVICE_UNAVAILABLE` | 503 | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-006, UC-INT-012, UC-INT-014 |
| `SORT_FIELD_INVALID` | 400 | UC-INT-001, UC-INT-003, UC-INT-008, UC-INT-009, UC-INT-013, UC-INT-016 |
| `VALIDATION_FAILED` | 400 | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-006, UC-INT-010, UC-INT-012 |
| `VERSION_CONFLICT` | 412 | UC-INT-004, UC-INT-005, UC-INT-006, UC-INT-012, UC-INT-014 |
| `VERSION_REQUIRED` | 428 | UC-INT-004, UC-INT-005, UC-INT-006, UC-INT-012, UC-INT-014 |

The row's issue codes (`SAT_ANNULLED`, `DUPLICATE_INVOICE`, `SUPPLIER_UNKNOWN`, `NOTE_NOT_SUPPORTED`, `TYPE_NOT_SUPPORTED`, `CURRENCY_NOT_GTQ`, `SUPPLIER_NOT_ACTIVE`, `SUPPLIER_WITHHOLDING`, `ORDER_MATCH`, `OPEN_ORDERS`, `NO_DEBIT_ACCOUNT`, `DEBIT_ACCOUNT_NOT_ALLOWED`, `DIMENSION_REQUIRED`, `COST_CENTER_INACTIVE`, `SYSTEM_ACCOUNT_MISSING`, `SUPPLIER_ACCOUNT_NOT_ALLOWED`, `ACCOUNT_INACTIVE` (since stage 2), `VAT_DIFFERS`, `DUPLICATE_DIFFERS` (since the fix round of slice 11a-1), `RECEIVER_NOT_COMPANY` and `LINES_PRESENT` (since slice 17-rest)) and a line's issue codes of UC-INT-011 (`SERVICE_LINE`, `NO_MAP`, `PRODUCT_NOT_AVAILABLE`, `QUANTITY_OUT_OF_RANGE`, `PRICE_NOT_EXACT`, slice 17-rest; `integrations.dte.lineIssue.<CODE>`) are values of a success payload, not error codes: the web translates them in its own namespace (`integrations.dte.issue.<CODE>`), as it does the states.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `dte_import.read` | UC-INT-001, UC-INT-003, UC-INT-008; UC-INT-011 and UC-INT-013 with `product.read` (slice 17-rest) | `ADMIN`, `CONTADOR`, `AUDITOR`, `TESORERIA` (since slice T-SUP) |
| `dte_import.create` | UC-INT-002, UC-INT-004, UC-INT-005, UC-INT-006, UC-INT-014; UC-INT-012 with `product.read` (slice 17-rest) | `ADMIN`, `CONTADOR` |
| `exchange_rate.create` | UC-INT-010 (slice 16a; declared by `ledger`); UC-INT-009 needs no code (any session) | `ADMIN`, `CONTADOR`, `FIN_GER` |
| `supplier_invoice.post` | also required by UC-INT-004 and UC-INT-005 (checked by the service and by `purchasing.api.SupplierInvoices`) | `ADMIN`, `CONTADOR` |
| `product.read` | also required by UC-INT-011, UC-INT-012, UC-INT-013 (checked by the service; `inventory`'s code) | as in `PERMISSIONS.md` |
| `sale.read` | UC-INT-016; UC-INT-015's FEL card (slice 23c; `sales`' code) | as in `PERMISSIONS.md` |
| `bank.read` | UC-INT-015's statements card (slice 23c; `treasury`'s code) | as in `PERMISSIONS.md` |

Audit actions written by this module: `dte_import_batch.import` (INFO), entity type `dte_import_batch`; `dte_import_row.record`, `dte_import_row.discard` (INFO) and `dte_import_row.sat_annulled` (WARNING), entity type `dte_import_row`. Since slice 17-rest also `dte_item_map.save` and `dte_item_map.remove` (INFO), entity type `dte_item_map`, and the import's event lists an XML load's files and its line count. Purchasing writes `supplier_invoice.record` for each invoice, and the ledger `journal_entry.post` for its entry (UC-PAY-003, unchanged). Since slice 16a the ledger writes `exchange_rate.create` (INFO), entity type `exchange_rate`, for UC-INT-010, and since slice 16b `exchange_rate.void` (INFO) for UC-INT-018.
