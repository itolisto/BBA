### UC-REP-025: The treasury tray ("Bandeja de Tesorería")

**Goal:** The treasurer sees every payment and collection of a range of dates in one list, each linking to its document.

**Description:** Read only (BR-TRE-025, G-07 c-89 a, slice 14g). The kinds and the code each needs: supplier payments (`SUPPLIER_PAYMENT`, an advance's payment among them) and payments to SAT (`SAT_PAYMENT`, withholdings and other taxes) with `payment.read`; advance refunds (`ADVANCE_REFUND`) with `advance.read`; receipts (`RECEIPT`) and returned cheques (`RECEIPT_RETURN`, numbered by their receipt) with `receipt.read`; cash deposits (`CASH_DEPOSIT`, numbered by their slip), since slice 14e their confirmations (`CASH_DEPOSIT_CONFIRMATION`, UC-POS-021, numbered by the deposit's slip, read as UC-POS-023 reads the deposits), their corrections (`CASH_DEPOSIT_CORRECTION`) and cashiers' shortage repayments (`CASH_SHORTAGE_REPAYMENT`) with `cash.read`; card settlements (`CARD_SETTLEMENT`) and bank movements (`BANK_MOVEMENT`) with `bank.read`. A kind the session may not read is not listed (BR-REP-008's pattern). Each row: `kind`, `id`, `number`, `date`, `direction` (`ENTRADA`, `SALIDA`, or `TRASPASO` between the company's own cash and banks: a deposit, a correction to another account, a transfer), `amount` (cents: a supplier payment's amount to the bank, its ISR withheld apart; a settlement's net), `bankAccount` (`{ id, name }`, null for cash; a deposit in transit has none, since its cash goes to the transit account under 111, and names its intended bank as the destination the bank filter also matches; its confirmation is the bank's side: `ENTRADA` of the amount credited on the account credited, or, never credited (`NO_ACREDITADO`), `SALIDA` of the deposit's amount with no bank; it writes no bank movement, so nothing is listed twice; slice 14e), `party` (the supplier, the customer, "SAT", the card processor, or null), `status` (`PENDIENTE` for a payment awaiting approval, `CONTABILIZADO`, `RECHAZADO`, `ANULADO`), `documentStatus` (the document's own) and `linkId` (the page that shows it: the receipt of a returned cheque, the cash session of a deposit, its confirmation, its correction or a repayment, else the row's own id). The note refunds join with 15d.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (any of the codes above) |
| Trigger | Opens "Bandeja de Tesorería" |

**Preconditions:** At least one of `payment.read`, `advance.read`, `receipt.read`, `cash.read`, `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-025, BR-REP-008, BR-APR-005

**Prototype:** V231 `opsView111` L26876 ("Movimientos emitidos"; its "+ Nuevo pago" not taken).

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

**E2: None of the codes** [api] `AUTH_FORBIDDEN` (403) (BR-TRE-025).

#### API Endpoint

`GET /api/v1/reports/treasury-tray`: synchronous, offset paged (`size` up to 200, default 50; `hasNext`, no total). Filters `from`, `to` (inclusive, the document's own date), `kind` (repeatable), `bankAccountId` (a transfer's destination matches too), `status` (repeatable, the common status). Sort `-date` (default: date newest first, then kind, number and id descending) or `date`. Access `@AuthenticatedOnly`, the codes checked by the service.

**Counts:** none (`hasNext`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-025-01 | Every kind for who reads them all | A posted supplier payment, a payment to SAT pending, a receipt, a cash deposit, a bank movement | `GET` over the month | Each row with its kind, direction, amount, bank account and status | The order by date desc then kind; `PENDIENTE` for the pending payment | api |
| TC-REP-025-02 | The gate | The same | A person with `receipt.read` alone; one with none of the codes | Only the receipts; `403` | | api |
| TC-REP-025-03 | Filters and bad parameters | | `kind=BANK_MOVEMENT`; `bankAccountId`; `status=ANULADO`; `from` after `to`; 400 days; `kind=X` | Each filter keeps its rows; `400 QUERY_PARAM_INVALID` naming each | | api |
| TC-REP-025-04 | The tray on screen | The demo's treasurer; a deposit of Q1,234.00 recorded through the API today, voided by the finance manager afterwards (BR-TRE-006) | "Bandeja de Tesorería" from the menu, then "Desde" 01/01/2026 | The deposit's row of kind `BANK_MOVEMENT` with its amount and its link to the movement's page | The filter in the URL (`desde=2026-01-01`), the row still shown | e2e |
| TC-REP-025-05 | A deposit in transit and its confirmation (slice 14e) | A deposit in transit of 40 000 never credited | The tray as `cash.read`; then `bankAccountId` of its intended bank | The deposit `TRASPASO` with no bank, its confirmation `SALIDA` 40 000; the bank filter lists the deposit alone (its destination) | | api |
| TC-REP-025-06 | A credited deposit's confirmation (slice 14e) | A deposit in transit of 25 000 credited in full from a statement line | `kind=CASH_DEPOSIT_CONFIRMATION`; `bankAccountId`; a holder of `bank.read` alone | `ENTRADA` 25 000 on the bank credited; under the bank, the deposit (its destination) and the confirmation; none for `bank.read` alone | | api |
