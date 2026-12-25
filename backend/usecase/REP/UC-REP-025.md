### UC-REP-025: The treasury tray ("Bandeja de Tesorería")

**Goal:** The treasurer sees every payment and collection of a range of dates in one list, each linking to its document.

**Description:** Read only (BR-TRE-025, G-07 c-89 a, slice 14g). The kinds and the code each needs: supplier payments (`SUPPLIER_PAYMENT`, an advance's payment among them) and payments to SAT (`SAT_PAYMENT`, withholdings and other taxes) with `payment.read`; advance refunds (`ADVANCE_REFUND`) with `advance.read`; receipts (`RECEIPT`) and returned cheques (`RECEIPT_RETURN`, numbered by their receipt) with `receipt.read`; cash deposits (`CASH_DEPOSIT`, numbered by their slip), since slice 14e their confirmations (`CASH_DEPOSIT_CONFIRMATION`, UC-POS-021, numbered by the deposit's slip, read as UC-POS-023 reads the deposits), their corrections (`CASH_DEPOSIT_CORRECTION`) and cashiers' shortage repayments (`CASH_SHORTAGE_REPAYMENT`) with `cash.read`; card settlements (`CARD_SETTLEMENT`) and bank movements (`BANK_MOVEMENT`) with `bank.read`; since V344 T-REF stage 2 the money a sale's credit note gave back (`SALE_NOTE_REFUND`: a note refunded `EFECTIVO` at the till or `BANCO`, numbered by the note; one that lowers the balance moves no money and is not listed) with `sale.read`, a code that adds its kind but does not open the tray by itself. A kind the session may not read is not listed (BR-REP-008's pattern). Each row: `kind`, `id`, `number`, `date`, `direction` (`ENTRADA`, `SALIDA`, or `TRASPASO` between the company's own cash and banks: a deposit, a correction to another account, a transfer), `amount` (cents: a supplier payment's amount to the bank, its ISR withheld apart; a settlement's net), `bankAccount` (`{ id, name }`, null for cash; a deposit in transit has none, since its cash goes to the transit account under 111, and names its intended bank as the destination the bank filter also matches; its confirmation is the bank's side: `ENTRADA` of the amount credited on the account credited, or, never credited (`NO_ACREDITADO`), `SALIDA` of the deposit's amount with no bank; it writes no bank movement, so nothing is listed twice; slice 14e), `party` (the supplier, the customer, "SAT", the card processor, or null), `status` (`PENDIENTE` for a payment awaiting approval, `CONTABILIZADO`, `RECHAZADO`, `ANULADO`), `documentStatus` (the document's own) and `linkId` (the page that shows it: the receipt of a returned cheque, the cash session of a deposit, its confirmation, its correction or a repayment, else the row's own id). A note's refund is a `SALIDA` on the note's date, its `party` the note's receiver, its bank account only for `BANCO`; its `status` is `PENDIENTE` while the note waits, `CONTABILIZADO` once authorised, `ANULADO` once cancelled and `RECHAZADO` when rejected or withdrawn (`documentStatus` says which).

| Field | Value |
|---|---|
| Primary Actor | Treasurer or accountant (a holder of `payment.read` or `bank.read`) |
| Trigger | Opens "Bandeja de Tesorería" |

**Preconditions:** `payment.read` or `bank.read` (the treasury and accounting codes, revision UX-22), and at least one of `payment.read`, `advance.read`, `receipt.read`, `cash.read`, `bank.read`, `sale.read`; the second condition is what each kind then needs.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-025, BR-REP-008, BR-APR-005

**Prototype:** V231 `opsView111` L26876 ("Movimientos emitidos"; its "+ Nuevo pago" not taken).

**Revision UX-22 (designed 2026-12-21; the user's decision UX-22, "limit it to treasury and accounting profiles"; BR-TRE-025 as revised; not built; provisional, Claude's recommendation, user pre-authorised 2026-12-21):** until now the tray opened for a holder of any one of the five read codes, so a cashier (who holds `receipt.read` and `cash.operate`) saw it and found only receipts. It now opens only for a holder of **`payment.read` or `bank.read`**: the codes of the treasury and accounting profiles (`TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR` and `ADMIN` hold one or both; `CAJERO`, `VENTAS_*`, `COMPRAS_*` and `LOG_GER` hold neither). No new permission code and no change of any profile (a new code would fail the registry test until built and gives the same people the tray); a custom profile that holds `payment.read` or `bank.read` gets the tray, as it can already read those documents. Each kind is still listed only for a holder of its own document's code (the second condition above), so a treasurer without `cash.read` sees no deposit. The web opens the menu entry "Bandeja de Tesorería" (area `treasury`, entry `treasury-tray`) only for `payment.read` or `bank.read`, and its address opens the no-access page without them. A cashier's receipts remain on the receipts page (`receipt.read`). The navigation track gates the menu entry on `payment.read`; the server gate here (`payment.read` or `bank.read`) is the same for every seeded profile (no profile holds `bank.read` without `payment.read`), and it is the control. The question of whether `AUDITOR` keeps the tray is answered yes (it holds both codes, read only): provisional.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tray; picks a range, kinds, a bank account, statuses |
| 2 | Web | Sends `GET /api/v1/reports/treasury-tray?from=2026-12-01&to=2026-12-31&kind=RECEIPT&page=1&size=50` |
| 3 | System | Keeps the kinds the session may read, reads each kind's range on its document's date in one `UNION ALL` (through the table's date index, but for `cash_deposit`, `cash_deposit_confirmation`, `cash_deposit_correction` and `receipt_return`, which have none on the date alone: slice 14e's `cash_deposit_status_date_idx` leads with the status, its plan for this read not yet measured), filters, sorts |
| 4 | System | Answers `200` with `items` and `page.hasNext` |

#### Alternative Flows

**A1: No range** the current month in `America/Guatemala`.

**A2: Kinds asked the session may not read** left out; none left answers an empty page.

#### Error Flows

**E1: Bad parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): an unknown parameter; `from` or `to` not `YYYY-MM-DD` or before 2026-01-01 (`params.param` names it); `from` after `to` or a range of more than 366 days (`from`); a `kind` or `status` outside its values; `bankAccountId` not a UUID. A bad `sort` answers `SORT_FIELD_INVALID`, a bad `size` `PAGE_SIZE_INVALID`.

**E2: Neither `payment.read` nor `bank.read`** [api] `AUTH_FORBIDDEN` (403) (BR-TRE-025): a holder of `receipt.read`, `cash.read`, `advance.read` or `sale.read` alone is refused too (revision UX-22); `params.permission` names `payment.read`. A row's `party` is the supplier's, customer's or employee's name (an employee's payment names the employee, not a code: the review's TREASURY-12, designed 2026-12-21, provisional). A holder of one of the two who may read none of the kinds the rest of the request names sees an empty page (A2).

#### API Endpoint

`GET /api/v1/reports/treasury-tray`: synchronous, offset paged (`size` up to 200, default 50; `hasNext`, no total). Filters `from`, `to` (inclusive, the document's own date), `kind` (repeatable), `bankAccountId` (a transfer's destination matches too), `status` (repeatable, the common status). Sort `-date` (default: date newest first, then kind, number and id descending) or `date`. Access `@AuthenticatedOnly`, the codes checked by the service (`payment.read` or `bank.read` to open it, then each kind by its own code).

**Counts:** none (`hasNext`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-025-01 | Every kind for who reads them all | A posted supplier payment, a payment to SAT pending, a receipt, a cash deposit, a bank movement | `GET` over the month | Each row with its kind, direction, amount, bank account and status | The order by date desc then kind; `PENDIENTE` for the pending payment | api |
| TC-REP-025-02 | The gate (revised UX-22: a holder of `receipt.read` alone is now refused; the built test changes with the build) | The same | A person with `payment.read` only; one with `bank.read` only; one with `receipt.read` alone; one with none of the codes | Only the supplier payments and the payments to SAT; only the card settlements and bank movements; `403`; `403` | `params.permission` is `payment.read` on both refusals | api |
| TC-REP-025-03 | Filters and bad parameters | | `kind=BANK_MOVEMENT`; `bankAccountId`; `status=ANULADO`; `from` after `to`; 400 days; `kind=X` | Each filter keeps its rows; `400 QUERY_PARAM_INVALID` naming each | | api |
| TC-REP-025-04 | The tray on screen | The demo's treasurer; a deposit of Q1,234.00 recorded through the API today, voided by the finance manager afterwards (BR-TRE-006) | "Bandeja de Tesorería" from the menu, then "Desde" 01/01/2026 | The deposit's row of kind `BANK_MOVEMENT` with its amount and its link to the movement's page | The filter in the URL (`desde=2026-01-01`), the row still shown | e2e |
| TC-REP-025-05 | A deposit in transit and its confirmation (slice 14e) | A deposit in transit of 40 000 never credited | The tray as `cash.read`; then `bankAccountId` of its intended bank | The deposit `TRASPASO` with no bank, its confirmation `SALIDA` 40 000; the bank filter lists the deposit alone (its destination) | | api |
| TC-REP-025-06 | A credited deposit's confirmation (slice 14e) | A deposit in transit of 25 000 credited in full from a statement line | `kind=CASH_DEPOSIT_CONFIRMATION`; `bankAccountId`; a holder of `bank.read` alone | `ENTRADA` 25 000 on the bank credited; under the bank, the deposit (its destination) and the confirmation; none for `bank.read` alone | | api |
| TC-REP-025-09 | The money credit notes give back (V344 T-REF) | A cash sale with a note refunded in cash and one to a bank account, pending; a note on a credit sale's balance | `kind=SALE_NOTE_REFUND` as `sale.read` and `receipt.read`; its bank; withdraw the pending one; `receipt.read` alone | The two refunds, `SALIDA`, `CONTABILIZADO` with no bank and `PENDIENTE` with it; the withdrawn one `RECHAZADO` / `RETIRADA`; none without `sale.read` | The balance's note not listed | api |
| TC-REP-025-07 | A cashier and a buyer (revision UX-22) | The seeded `CAJERO` and `COMPRAS_AUX` users | `GET` as each; the web menu of each | `403 AUTH_FORBIDDEN` twice | `params.permission` is `payment.read`; no "Bandeja de Tesorería" in either menu | api (designed UX-22, not built) |
| TC-REP-025-08 | The treasury and accounting profiles keep it (revision UX-22) | The seeded `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR` users | `GET` as each | `200` each | Each lists only the kinds its codes allow; `CONTADOR` has no receipts without `receipt.read` | api (designed UX-22, not built) |
| TC-REP-025-10 | A refund to a customer in the tray (V344 T-REF part 5b) | A pending refund | `GET` with and without `customer_refund.read` | A `CUSTOMER_REFUND` row for the first only | The kind is read by its own code | api |
