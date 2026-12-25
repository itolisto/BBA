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
| TC-SAL-005-07 | A sale voided in the following month (V344:R-76) | A certified sale of goods and a service on 20/10, voided on 12/11 with October open | October's and November's books | `200` each | October: one row, cancelled, every amount 0, counted as cancelled; November: no row and no reversal; then October's close checks all pass and it closes (the goods came back in November) | api (`reporting`) |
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
