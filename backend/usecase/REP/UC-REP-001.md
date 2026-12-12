### UC-REP-001: Purchases book of a month

**Goal:** The accountant reads, prints or downloads the month's purchases book: every live supplier invoice of the month with its bases, its IVA and its total, and the month's summary.

**Description:** For one month, lists the supplier invoices that are `CONTABILIZADA` and dated in the month (BR-REP-004). A voided invoice (`ANULADA`) is left out (user, 2026-11-28). An invoice falls in the month of its invoice date, the DTE's date, not of its recording or its stock date (BR-INV-011). Since slice 13b (ADR-0023 amendment 3, accepted by the user 2026-12-08; provisional with Decision 3 until the accountant answers a-73) a closed month's book never changes: an invoice is booked in its entry's month, so one dated in a closed month and posted later (BR-JRN-018) is listed in the month it posts, showing its own date and the day booked; a void whose reversal falls after the invoice's book month (BR-JRN-019) leaves the invoice there as declared and adds a reversal row, every amount negated, in the month of the void. Rows come in chronological order: the day booked, then the invoice date, then the internal number (`CMP-YYYY-NNNNNN`), an invoice before its reversal, then `id`.

**Revision 14b stage 2 (BR-REP-004 as revised, BR-PAY-041; provisional until the accountant answers):** a `NOFEL` invoice (a non-FEL document typed with its support) is no row of the book, in any month, in the screen, the print and the CSV: it is not a DTE and gives no IVA credit, so it has no place in SAT's purchases book as today's format reads it.

Each row shows:
- the document: the DTE's type as the invoice stores it (D1; marked when the migration inferred it), series and number, and the internal number;
- the supplier: its NIT and legal name as the invoice copied them at recording (D3);
- the amounts: the bases of the goods lines (`INVENTARIO`), the services lines (`GASTO`) and the fixed-asset lines (`ACTIVO_FIJO`, a field of its own in the API and the CSV, shown under "Compras" on screen until a-24, D2), the IVA, the amount that gives no credit, the small taxpayer's amount, and the total.

The amounts as the invoice stores them (BR-PAY-008):

- **With IVA credit** (`vat_credit` true): each kind's base is the sum of its lines' `base`, `vat` is the invoice's `vat_total`, and `noCredit` and `smallTaxpayer` are 0.
- **Without IVA credit** (`vat_credit` false; D4): the IVA is part of the cost (BR-PAY-008), so the invoice's `total` goes in one place: `smallTaxpayer` when its type is `FPEQ`, else `noCredit`. The three bases and `vat` are 0, as the sales book's exempt sale has bases of 0 and its total in `exempt`.
- **The IDP** (since slice 17-rest stage 5; BR-TAX-024, BR-TAX-030): the invoice's `idp` in a column of its own, with or without IVA credit; without credit `noCredit` or `smallTaxpayer` is the total less the IDP. A reversal row negates it as the others.
- **Every row:** `goodsBase + servicesBase + fixedAssetsBase + vat + noCredit + smallTaxpayer + idp = total`.

A summary closes the month: the count of documents and the total of each column (BR-REP-002). The book is marked preliminary (`preliminary: true`, "PRELIMINAR" on the screen and in the print) until the accountant answers a-24, the book's format (user, 2026-11-28).

**What a later void does.** A void reverses the entry on the invoice's date, so it needs the invoice's period open (UC-PAY-004). An invoice voided while its month is still open leaves that month's book. While the month is closed, its book does not change; a reopened month (UC-PER-004) can lose a row again.

**Served by** `reporting`, which reads the purchasing tables directly, like the sales book (Module Overview); not `supplier` (D3).

**Decisions** (user, 2026-11-28, Claude's recommendations accepted; D2 the coordinator's call):

- **D1, the DTE type.** `supplier_invoice` stores a required `dte_type` (`FACT`, `FCAM`, `FPEQ`). UC-PAY-003 takes it in the body, UC-INT-004 prefills it from the row (read-only, checked against the row) and UC-INT-005 sets it from the row. An `FPEQ` never claims IVA credit (BR-PAY-008 as revised). The migration types the invoices recorded before: from their DTE row when one records them, else inferred and marked `dte_type_inferred`. The change, its migration and how the mark is shown: `UseCase-PAY.md`, "What slice 11a-1 adds".
- **D2, the fixed-asset lines:** their own field `fixedAssetsBase` in the API and the CSV, added into "Compras" on screen and in the print until a-24.
- **D3, the supplier's NIT and name:** copied onto the invoice at recording (`supplier_nit`, `supplier_name`), as a sale keeps its receiver; backfilled from the supplier's current values. The book shows the copy.
- **D4, an invoice without IVA credit:** its total in "No genera crédito", or in "Pequeño contribuyente" when `FPEQ`, with no base and no IVA (above).

This slice changes built use cases (UC-PAY-001..003, UC-INT-004, UC-INT-005), which keep their status; the test cases of those changes are TC-REP-001-07..14 below, as the changes of 6c-1 were written under UC-PAY-003.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens Reportes, Libro de compras, or changes the month |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-002, BR-REP-004, BR-PAY-008, BR-PAY-009, BR-INT-005, BR-TAX-006, BR-APR-005, BR-TAX-024, BR-TAX-030

**Prototype:** `purchaseBook` L5272, `purchaseBookRender` L5277 (rows L5279-5281, columns L5283, footer L5285; wrapper L6091-6092). Deliberate differences: the parity table "Libro de Compras".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de compras"; the current month is chosen |
| 2 | Web | Sends `GET /api/v1/reports/purchase-book?year=2026&month=11` |
| 3 | System | Validates the parameters. In one read-only transaction (one snapshot), reads the tenant's invoices booked in the month through `supplier_invoice_date_idx`, the late ones through `journal_entry_late_document_idx` and the reversal rows through `journal_entry_reversal_idx` (`PurchasesBookService.BOOK`), one page plus one row. Each comes with its lines' bases summed by kind, its DTE type and its supplier's copied NIT and name. Aggregates the month's summary in SQL over all of them |
| 4 | System | Answers `200` with the rows, `summary` and `preliminary: true` |
| 5 | Web | Shows "Libro de compras" with the tag "Preliminar", the pickers "Año" and "Mes" (`?anio=&mes=&pagina=`), and a strip with the month's count of documents, IVA and total (shown in the empty month too, A2). Then the table: Fecha, Tipo Doc., Serie, Número, Interno (CMP, a link to the invoice for `supplier_invoice.read`), NIT, Proveedor, No genera crédito, Peq. contrib., Compras (goods and fixed assets, D2), Servicios, IVA, IDP (since slice 17-rest stage 5), Total. An inferred type shows an asterisk, with the footnote "* Tipo de DTE inferido al migrar; verifíquelo contra el DTE" under the table. An amount of 0 shows as "—". The footer reads "TOTALES · {n} DOCUMENTOS" with the column totals. "Imprimir" and "Descargar CSV". The heading "REGISTRO DE COMPRAS", "OPERACIÓN DEL MES · {01/MM/AAAA} AL {fin}" and "PRELIMINAR" are the print layout's (A3), not the screen's |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report"):

**E1: Invalid month** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` when: `year` or `month` is missing or not an integer; `month` is outside 1 to 12; the month is before January 2026 (the first month an invoice can be dated, BR-PAY-009) or after the current one in `America/Guatemala`; or the request has an unknown parameter (`sort` included). A `size` outside 1 to 200 answers `400 PAGE_SIZE_INVALID` |

**E2: CSV too large** (at Step 3) [api] `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, the month holds more rows than one download allows (50 000, the books' cap). Answers `422` with `params.max`; writes no audit event |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV" sends the same request with `Accept: text/csv` |
| 2 | System | Answers the whole month as `libro-de-compras-<año>-<mes>.csv` in the common format (Spanish headers, amounts as decimal text, the formula guard on text cells; "Activos fijos" and "Tipo inferido" (Sí / No) as columns of their own), with a first row "PRELIMINAR" while `preliminary`, then the header (Fecha, Tipo Doc., Tipo inferido, Serie, Número, Interno, NIT, Proveedor, No genera crédito, Peq. contrib., Compras, Activos fijos, Servicios, IVA, IDP (since slice 17-rest stage 5), Total; "Compras" the goods only, the fixed assets in their own column), and the summary as one last row "Totales" with "{n} documentos" under Proveedor, and writes `report.export` |

**A2: An empty month** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Sin compras en el período." with the summary at 0 |

**A3: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir" |
| 2 | Web | A month of one page prints as shown. Otherwise the web reads every page of 200 from page 1, at most 5 000 rows (else "El rango es demasiado grande para imprimirlo desde la pantalla…" and no print). Each page is its own request and its own snapshot, so the web checks that the pages agree before printing: every page answered the same `summary`, no `invoiceId` repeats, and the rows number `summary.documentCount`. When they do not (an invoice recorded or voided while the pages were read shifts the offset pages, repeating or skipping a row), it reads again once from page 1; when they still do not, it says "Los documentos del mes cambiaron mientras se preparaba la impresión. Vuelva a intentarlo en un momento." and does not print (since the fix round of slice 11a-1, L2 of its security review; `readWholeMonth` and `pagesAgree` in `reporting`'s `shared/print-pages.ts`, unit spec) |
| 3 | Web | Prints the print layout with the heading "REGISTRO DE COMPRAS", "OPERACIÓN DEL MES · {01/MM/AAAA} AL {fin}" and "PRELIMINAR" and the month's summary |

#### API Endpoint

`GET /api/v1/reports/purchase-book`: synchronous, read-only.

- **Parameters:** `year`, `month` (both required). **Offset pagination** (`page`, `size`; default 50, at most 200). **Filter whitelist:** none beyond the month. **No sort parameter:** the order is the book's (invoice date, then the internal number, then `id`), served by `supplier_invoice_date_idx`. No `If-Match`, no `Idempotency-Key` (a read).
- **Row:** `{ invoiceId, invoiceDate, bookedOn, reversal, dteType, dteTypeInferred, dteSeries, dteNumber, number, supplierNit, supplierName, vatCredit, goodsBase, servicesBase, fixedAssetsBase, noCredit, smallTaxpayer, vat, idp, total }` (`idp` since slice 17-rest stage 5), amounts in cents; `supplierNit` and `supplierName` the invoice's copies; no supplier id (removed in the fix round of slice 11a-1, the user's decision on L3 of its security review, 2026-11-30: the screen never read it, and the sales book's row carries no customer id either). Each row satisfies `goodsBase + servicesBase + fixedAssetsBase + vat + noCredit + smallTaxpayer = total`. Since 13b `bookedOn` is the day the row is booked (the entry's date, the invoice date unless it posted late; a reversal row's void date) and `reversal` marks a reversal row, whose amounts are negated. The web shows under the date "Registrada el {fecha}" for a late invoice and "Anulada el {fecha}: reversión de un mes ya declarado" for a reversal row; the summary adds "Reversiones" when there are any; the CSV adds the columns "Registrada" and "Reversión" after "Interno".
- **`summary`:** `{ documentCount, reversalCount, goodsBase, servicesBase, fixedAssetsBase, noCredit, smallTaxpayer, vat, idp, total }` over the whole month, in every page; `documentCount` the invoices booked in the month, `reversalCount` the reversal rows, whose amounts are subtracted.
- **`preliminary`:** `true` until a-24 is answered.
- **Counts:** `summary` counts and sums the month's documents with an aggregate. It is justified: one month of one company, bounded (hundreds of rows), read when a person opens the book (`db/CLAUDE.md`, "Counters", rule 5). The rows are `hasNext`.

**Sample Response** `200`, shortened to one row

```json
{ "year": 2026, "month": 11, "preliminary": true,
  "items": [ { "invoiceId": "0193d0a1-…", "invoiceDate": "2026-11-12", "dteType": "FACT", "dteTypeInferred": false, "dteSeries": "A1B2C3D4", "dteNumber": "1234567890",
               "number": "CMP-2026-000041", "supplierNit": "12345678", "supplierName": "Distribuidora del Norte, S.A.",
               "vatCredit": true, "goodsBase": 100000, "servicesBase": 25000, "fixedAssetsBase": 0, "noCredit": 0, "smallTaxpayer": 0,
               "vat": 15000, "idp": 0, "total": 140000 } ],
  "summary": { "documentCount": 1, "goodsBase": 100000, "servicesBase": 25000, "fixedAssetsBase": 0, "noCredit": 0, "smallTaxpayer": 0, "vat": 15000, "idp": 0, "total": 140000 },
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422).

#### Test Cases

The api tests of TC-REP-001-01..06 live in `reporting`, which serves the book. They record invoices through purchasing's API, as the inventory book's do (TC-PAY-003-27). TC-REP-001-07..14 test this slice's changes to UC-PAY-003, UC-INT-004 and UC-INT-005 and the migration: they live in `purchasing` (07..11; 14, an e2e case, in `web/e2e/pay.supplier-invoices.spec.ts`) and `integrations` (12, 13), the modules that implement them; built 2026-11-28 (stage 1), the book's halves of 09 and 11 with the book.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-001-01 | Book on screen | Invoices the spec records this month: one with goods and services lines and IVA credit, one without credit | Open "Libro de compras"; print | The two rows; the footer's count and totals; the tag "Preliminar" | The print layout shows "REGISTRO DE COMPRAS", the period and "PRELIMINAR"; a row's internal number opens the invoice | e2e |
| TC-REP-001-02 | Which invoices and their columns | This month: an invoice with an `INVENTARIO` and a `GASTO` line and IVA credit; one without credit; an `FPEQ`; one with an `ACTIVO_FIJO` line; a voided one. One dated last month and recorded this month (its stock date is this month's, BR-INV-011) | `GET /reports/purchase-book` for this month | `200` | The live invoices dated this month only: not the voided one, not the one dated last month (it is in last month's book although its stock entered this month). The first row has `goodsBase` and `servicesBase` from its lines' bases and `vat` its IVA. The one without credit has `noCredit` = its total, its bases and `vat` 0; an `FPEQ` has `smallTaxpayer` = its total and `noCredit` 0; the `ACTIVO_FIJO` line is in `fixedAssetsBase`. On every row the columns sum to `total`. Order by date, then number, then `id` (two on one date). `summary` is the sums of the rows, `documentCount` the rows. `preliminary` true | api |
| TC-REP-001-03 | A later void leaves the month | An invoice dated last month, whose period is still open | The book of last month; void the invoice (UC-PAY-004); the book again | The row, then no row | The summary drops by the invoice's amounts | api |
| TC-REP-001-04 | Paging, CSV and parameters | 120 live invoices this month | `size=50` pages 1 to 3; `Accept: text/csv`; no `month`; `month=13`; `year=2025&month=12`; next month; `sort=total`; `size=201` | Pages of 50, 50 and 20 with the same `summary` on each. The CSV has 120 rows, the "PRELIMINAR" row and the summary, and `report.export` is written. `400 QUERY_PARAM_INVALID` five times; `400 PAGE_SIZE_INVALID` | The CSV's amounts as decimal text; a supplier name starting with `=` prefixed (the common CSV rule); JSON without `Accept: text/csv`, and then no audit event | api |
| TC-REP-001-05 | CSV too large | A month over the cap (the cap lowered for the test) | `Accept: text/csv` | `422 FIN_EXPORT_TOO_LARGE` | `params.max`; no audit event | api |
| TC-REP-001-06 | Tenant isolation and no permission | Invoices in tenants A and B; a purchasing user (`COMPRAS_AUX`, no `report.read`) | `GET` as a reader of B; as the purchasing user | Only B's rows and summary; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | A's invoice ids never appear | api |
| TC-REP-001-07 | The DTE type is required (UC-PAY-003 E2, BR-PAY-009) | A `GENERAL_12` supplier | The sample request of UC-PAY-003 without `dteType`; with `"dteType": "NCRE"`; with `FCAM` | `400 VALIDATION_FAILED` with `REQUIRED` on `dteType`; `NOT_ALLOWED_VALUE` with `params.allowed` `FACT`, `FCAM`, `FPEQ`; `201` | The answer and UC-PAY-002 give `dteType` `FCAM` and `dteTypeInferred` false; the audit event's `after` has `dteType`; nothing saved for the refusals | api |
| TC-REP-001-08 | An `FPEQ` claims no IVA credit, recorded by hand (UC-PAY-003 E6, BR-PAY-008, BR-TAX-006) | A `GENERAL_12` supplier | `dteType` `FPEQ` with `vatCredit` true; then false | `422 PAY_VAT_CREDIT_NOT_ALLOWED` with `params.dteType` `FPEQ`; then `201` with IVA 0 | As the owner role, an invoice `FPEQ` with `vat_credit` true is refused by the invoice's check | api |
| TC-REP-001-09 | The supplier's NIT and name are copied at recording (D3) | A supplier with NIT N1 and name A | Record an invoice; change the supplier's name to B and its NIT to N2 (UC-SUP-004, then its approval); read the invoice and the book | `201`; `200` | The invoice and the book's row keep N1 and A, and the row carries no `supplierId` (since the fix round of slice 11a-1); the supplier's page shows N2 and B; as the owner role, a change of `supplier_nit`, `supplier_name`, `dte_type` or `dte_type_inferred` is refused by the status guard | api |
| TC-REP-001-10 | The migration types the invoices recorded before (D1) | The database at the migration before, as the owner role: an invoice a `REGISTRADA` row of type `FCAM` records; one of a row `FPEQ`; a hand-recorded one with IVA credit from a supplier now `PEQUENO`; one without credit from a `PEQUENO` supplier; one without credit from a `GENERAL_12` supplier | Run the migration | Each typed | `FCAM` and `FPEQ` with `dte_type_inferred` false; `FACT` inferred (it claimed credit); `FPEQ` inferred; `FACT` inferred; every invoice's `supplier_nit` and `supplier_name` its supplier's current values; the four columns `NOT NULL` after it | api |
| TC-REP-001-11 | The inferred mark is shown | An invoice the migration typed as inferred | UC-PAY-002; the book; its CSV | `200` | `dteTypeInferred` true on the invoice and the row; the CSV's "Tipo inferido" "Sí" | api |
| TC-REP-001-12 | A row's record carries the row's type (UC-INT-004 E4, BR-INT-005) | A `LISTA` row of type `FCAM` | Record it with `dteType` `FACT`; then `FCAM` | `422 INT_ROW_MISMATCH` with `params.field` `dteType` and `params.expected` `FCAM`; then `200` | The invoice's `dteType` is `FCAM`, not inferred; nothing saved for the refusal. Its database half (stage 2, migration `int_dte_row_invoice_type`): as the owner role, the row linked to a `FACT` invoice of its DTE is refused at commit by the agreement check (`UseCase-INT.md`, "Triggers and checks") | api |
| TC-REP-001-13 | A bulk record sets each type from its row (UC-INT-005) | Two ready rows, `FACT` and `FPEQ` | Record both in bulk | `200` | The invoices' `dteType` `FACT` and `FPEQ`, not inferred; the `FPEQ` without IVA credit; each copies its supplier's NIT and name | api |
| TC-REP-001-15 | A closed month's book never changes (slice 13b, ADR-0023 amendment 3) | October with an invoice, one voided within October and one kept; October closed | Record an invoice dated in October (it posts on 17/11); void an October invoice (reversed on 17/11); October's and November's books | October's answer identical to the one before the close; November: the late invoice (its own date, `bookedOn` 17/11) and the reversal row (`reversal`, every amount negated) | `documentCount` 1, `reversalCount` 1, the summary the rows' sum; the invoice voided within October in neither | api |
| TC-REP-001-16 | The IDP of a fuel purchase in its own column (slice 17-rest stage 5, BR-TAX-024, BR-TAX-030) | `FUEL_IDP` named; in November an invoice with IVA credit and IDP 47.00, one without credit and IDP 10.00, an `FPEQ` with IDP 5.00, one without IDP; one of October with IDP 20.00, October closed, then voided | November's book and its CSV | `200` | `idp` 4700, 1000, 500 and 0; `noCredit` 10 000 and `smallTaxpayer` 5000 (the totals less the IDP); the reversal row's `idp` −2000; every row's columns add up to its total, the summary to the rows, its `idp` 4200; the CSV's header "IVA", "IDP", "Total" and the row's 47.00 before its total | api |
| TC-REP-001-17 | A non-FEL document is not in the book (revision 14b stage 2) | A month with a `FACT` invoice and a `NOFEL` one | Read the book; its CSV | One row | The summary's counts and totals leave the `NOFEL` out | api |
| TC-REP-001-14 | The form's type (UC-PAY-003 on screen) | A `PEQUENO` supplier and a `GENERAL_12` one | Open "Registrar factura" with each; with the second choose "Factura pequeño contribuyente" | "Tipo de DTE" preselected "Factura pequeño contribuyente", then "Factura"; choosing the small taxpayer's turns "Crédito fiscal IVA" off and disables it | The invoice's page shows the type | e2e |

---
