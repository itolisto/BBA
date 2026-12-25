### UC-SAL-025: See a customer's statement of account

**Goal:** A reader sees what a customer owed at the start of a range, every movement of the range with the running balance, what it owes at its end and which sales are still open.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-032; the user's answer c-98 b and the approved list: read with `sale.read` and `receipt.read`). The opening and the closing are UC-SAL-006's own cuts of the customer (its aging's total at `from - 1` and at `to`, BR-SAL-021), so the statement and the aging never disagree; the movements between them are the documents that move the balance, each on BR-SAL-021's date; the open documents are the aging's own rows at `to`. Served by `sales` (`sales.rec`, beside the aging), the customer's code, name and NIT read through `partners.api.Customers`. Printed by the browser ("Imprimir"); a CSV on request.

| Field | Value |
|---|---|
| Primary Actor | Reader (holder of `sale.read` and `receipt.read`) |
| Trigger | "Estado de cuenta" on the customer's page (UC-CLI-002) or on an aging row (UC-SAL-006); `/ventas/estado-de-cuenta?cliente={id}` |

**Preconditions:** Permissions `sale.read` and `receipt.read`.

**Postconditions (Success):** Nothing changes (the CSV writes `report.export`, A2).

**Rules:** BR-SAL-032, BR-SAL-021, BR-SAL-050, BR-CLI-005, BR-APR-005

**Prototype:** none: V136 has a supplier's statement only (parity table in `UseCase-PAY.md`, UC-PAY-030).

**Revision 20f removed** (V270 slice A3, 2026-12-15): the movements of step 5 hold no payroll deduction (`PAYROLL_DEDUCTION`, `PAYROLL_DEDUCTION_RELEASE` no longer exist); the opening and closing are the aging's cuts, so the statement and the aging agree as before slice 20f.

**Counts:** none. The statement is not paged: the range is at most 366 days of one customer's documents.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customers/{id}/account-statement?from=&to=` |
| 2 | System | Checks `receipt.read` besides `sale.read` (E1), before looking the customer up; validates the range (E3); in one read-only transaction at repeatable read: |
| 3 | System | Finds the customer of the tenant (E2) |
| 4 | System | Reads the opening, the aging's total of the customer at `from - 1`, and the closing, its total at `to` (BR-SAL-021, as UC-SAL-006 A2 computes them) |
| 5 | System | Reads the movements dated `from`..`to` (BR-SAL-032): a credit sale (`SALE`, a charge of its total on its sale date) and its annulment (`SALE_VOID`, a credit on the Guatemala date of the void); a receipt (`RECEIPT`, a credit of its amount on its receipt date) and its void (`RECEIPT_VOID`, a charge); a cheque's return (`CHEQUE_RETURN`, a charge) and the return's void (`CHEQUE_RETURN_VOID`, a credit), on the days the receipt's returned state changes (BR-SAL-021's clause the day before and on each day a return of it is dated or voided: a return dated from a bank line inside an earlier return's days, UC-SAL-011 A1, moves nothing). A movement between a sale's balance and what is owed to the customer (`REFUND_TRANSFER`, BR-SAL-050, T-REF stage 4: a charge when it becomes owed, a credit when it stops being; the document is the sale, the reference the document that caused it). A rejected sale and a cash sale never appear. Ordered by date, then the time of the event, then the document's id and the kind; each with the running balance from the opening |
| 6 | System | Reads the open documents: the customer's credit sales with a balance at `to` (a voided one that owes again among them, BR-SAL-050), by due date, then number and id, each with its total, balance and the days past due at `to` (0 when not yet due) |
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
| TC-SAL-025-08 | The transfers on the statement and the aging (BR-SAL-050) | A paid sale credited, then its receipt voided two days later | The statement and the aging at both dates | `REFUND_TRANSFER` charge and credit; the closing is the aging's total | What is owed is never netted | api |
| TC-SAL-025-09 | A voided sale that owes again, in every figure (BR-SAL-050) | A sale collected by a confirmed cheque, voided, refunded, then the cheque returned | The sale's page, the list, the aging at each date, the statement, the refund; a new expected date and a commitment fulfilled by the sale | `200` | The same balance everywhere from the return's day, 0 before it; the sale an open document; UC-TRE-040 and UC-TRE-039 take it as live | api |
| TC-SAL-025-10 | A transfer a refund's void made names the refund | A refund approved, the cheque returned, the refund voided | The statement | `200` | The `REFUND_TRANSFER` credit's reference is the refund's `RCL` number | api |
