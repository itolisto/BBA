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
