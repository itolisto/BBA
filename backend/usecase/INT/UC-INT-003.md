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
