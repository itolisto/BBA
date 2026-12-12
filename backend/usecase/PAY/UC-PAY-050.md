### UC-PAY-050: Record a supplier's credit note

**Goal:** A supplier credits the company for goods returned or an amount lowered on a posted invoice: the credit lowers what is owed on that invoice, any rest is the supplier's debit balance, the returned goods leave the stock at the cost they came in at.

**Description:** Designed and built with slice 14d-1 (2026-12-11; gap G-22; BR-PAY-049, BR-INV-001 as refined, BR-NUM-002 as widened with `NCC`; conflicts #25 to #27 of the registry, decided under the standing decision of 2026-12-11). A note (`NCC-YYYY-NNNNNN`, the year of its date) cites one posted invoice of a local supplier and carries 1 to 50 lines, each citing a line of that invoice: a `DEVOLUCION` returns thousandths of an `INVENTARIO` line (the stock leaves at the value its purchase put in, the line's base; the IVA in proportion, the rest on the line's last return), an `IMPORTE` lowers a `GASTO` line by an amount with IVA included (a free account is not built, user decision pending). Its own DTE (type `NCRE`: series, number, optionally the authorisation) is kept; a live note of the supplier has a series and number once. The note's total is applied to the invoice up to what is still payable and held by no payment (`total - advance - credit notes - posted payments - pending payments`), the rest is the supplier's debit balance on the role `SUPPLIER_DEBIT_BALANCES` (provisional 112040112). One `CO` entry, dated the note's date: debit the payables account of the invoice's first credit line (what is applied), debit the debit balances, credit each line on its invoice's own entry line (the returned goods' inventory account with the item's business line, the expense account) and the IVA. The ISR withheld at a payment is not changed by a note.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar nota de crédito" on an invoice (the screens are not built with this stage) |

**Preconditions:** Permission `supplier_invoice.post`; a posted invoice (E3) of a local supplier; for a return, the stock of the product at the invoice's branch holds the quantity and a value that fits the purchase's cost.

**Postconditions (Success):** The note `CONTABILIZADA`; its lines; the entry `POSTED`; the stock's `DEVOLUCION_COMPRA` movements; the invoice's `credit_applied` up by what was applied (its version up by one); the supplier's stored balance down by it; one `audit_event` `supplier_credit_note.record` (CRITICAL).

**Rules:** BR-PAY-049, BR-INV-001, BR-INV-002, BR-INV-009, BR-PAY-002, BR-PAY-007, BR-PAY-012, BR-JRN-018, BR-NUM-002

**Prototype:** V231's "NCC Nota de Crédito Compra" and its NCRE type (V231 L26937, review 2026-12-08).

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-credit-notes` with `Idempotency-Key`. Body: `invoiceId`, `dteSeries`, `dteNumber`, `dteAuthorization` (optional), `noteDate`, `reason` (optional, 500), `lines` `[{ kind, invoiceLineNo, quantity | amount, description? }]`. Answers `201` with the note, `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the invoice, the lines and their quantities or amounts, types the note's DTE and date |
| 2 | Web | Sends the request |
| 3 | System | Validates the body (every fault in one answer, E2); locks the cited invoice `FOR NO KEY UPDATE` (E3), then its supplier; refuses an invoice not posted (E3) and a date before the invoice's or after today (E2); refuses a live note with the same series and number (E9) |
| 4 | System | Reads the invoice's lines with what the live notes took of each: a line of the wrong kind or not the invoice's is `VALIDATION_FAILED`; more than the line holds is E5 |
| 5 | System | Takes the `NCC` number; moves the stock of the returned lines out in product order at each purchase's cost (E6, E7, E8); sets each return line's base to its value and its IVA in proportion |
| 6 | System | Applies the note: `min(total, payable - posted payments - pending payments)` to the invoice, the rest as debit balance (E10) |
| 7 | System | Posts the entry (`Postings.post`: the period, the accounts, the dimensions copied from the invoice's entry) |
| 8 | System | Inserts the note and its lines, raises the invoice's `credit_applied`, inserts the `audit_event`; answers `201` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005).

**E2: Invalid body** [api] `VALIDATION_FAILED` (`invoiceId` unknown, `noteDate` out of range, a line of the wrong kind, `quantity` on an `IMPORTE` or `amount` on a `DEVOLUCION`, 1 to 50 lines).

**E3: The invoice is not posted, or not a local supplier's** `PAY_CITED_INVOICE_INVALID` (422) with `params.reason` `STATUS` (not posted) or `SUPPLIER` (a supplier from abroad's import document, slice 16b: no note on it) (BR-PAY-049).

**E5: A line above what its invoice line holds** `PAY_RETURN_ABOVE_LINE` (422) with `params.line` and `params.available` (BR-PAY-049).

**E6: Not enough stock** `INV_INSUFFICIENT_STOCK` (422) with `params.available` and `params.requested` (BR-INV-002).

**E7: The stock cannot give the return's value** `INV_RETURN_STOCK_VALUE` (422): the stock's value is below the cost the purchase came in at (sales took the stock at a lower average), or the return empties the stock and would leave value behind (BR-INV-001 as refined, provisional to the accountant).

**E8: A movement after the return's date** `INV_MOVEMENT_BEFORE_LAST` (409) (BR-INV-009).

**E9: The note's DTE is already live for the supplier** `PAY_DUPLICATE_INVOICE` (409) with `params.invoice` the note's number (BR-PAY-002).

**E10: The ledger refuses** `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`; `PAY_SYSTEM_ACCOUNT_MISSING` (422) with `params.role` `SUPPLIER_DEBIT_BALANCES` when a debit balance is left and the role names none.

#### Alternative Flows

**A1: The invoice is paid**: nothing to apply; the whole note is the debit balance (TC-PAY-050-04).

**A2: The invoice's payable is held by a pending payment**: the application is what no payment holds; the rest is the debit balance.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-050-01 | A partial return posts the entry and lowers the stock at its cost | A posted invoice with an inventory line of 10 units at 11.20 | A note returning 4 units | `201` | The `NCC` number; the entry `CO` balanced (payables debit, inventory and IVA credit); the stock 6 units at the purchase's cost; the invoice's payable lowered; the audit event CRITICAL; no drift | api |
| TC-PAY-050-02 | Returning a whole line | As above | A note returning all 10 units | `201` | The stock 0 units and value 0; the invoice's payable 0 | api |
| TC-PAY-050-03 | Refusals of the lines | As above | A return above the line; a wrong kind for the line; a line that is not the invoice's | `422 PAY_RETURN_ABOVE_LINE`; `400 VALIDATION_FAILED` | Nothing posted, the stock unchanged | api |
| TC-PAY-050-04 | The invoice paid in full leaves a debit balance | A posted invoice paid by a posted payment | A note | `201` | `appliedToInvoice` 0, `debitAmount` the whole total; the entry debits `SUPPLIER_DEBIT_BALANCES` | api |
| TC-PAY-050-05 | An amount lowered on an expense line | A posted invoice with a `GASTO` line | An `IMPORTE` line of 5 600 | `201` | The line's account credited with the base, the IVA credited, the payables debited | api |
| TC-PAY-050-06 | Three returns of one line share its cost to the cent | An inventory line of 3 units | Three returns of one unit each | `201` each | The values returned add to the purchase's value; the last takes the rest | api |
| TC-PAY-050-07 | Date and DTE | A posted invoice and a voided one | A note on the voided; dated before the invoice or after today; the same DTE twice | `422 PAY_CITED_INVOICE_INVALID`; `400 VALIDATION_FAILED`; `409 PAY_DUPLICATE_INVOICE` | Nothing posted | api |
| TC-PAY-050-08 | A payment waiting for approval holds its part (A2) | A posted invoice of 11 200 with a pending payment of 8 000 | A note of 4 480 | `201` | `appliedToInvoice` 3 200, `debitAmount` 1 280; no drift | api |
| TC-PAY-050-09 | The stock cannot give the return's value (E7) | Two purchases of a product; the stock's value half what the purchases put in (written as the owner) | A return of the first purchase's whole line | `422 INV_RETURN_STOCK_VALUE` | Nothing moved | api |
| TC-PAY-050-10 | The supplier's statement shows the note (UC-PAY-030) | A posted invoice and a note on it | The statement; the note's void; the statement | `200` | A `CREDIT_NOTE` credit of what the note applied, then a `CREDIT_NOTE_VOID` charge; the closing balance is the payables' | api |
| TC-PAY-050-11 | The aging and the statement read the note as of their date (UC-PAY-005, UC-PAY-030) | An invoice on day 0, a note on day 5, voided on day 9 | The aging and the statements as of day 2, 6, 8 and 10 | `200` | Before the note the invoice's total; from it, the total less what the note applied, in the opening balance too; a note voided later still counts on its day | api |
| TC-PAY-050-12 | On screen: record a note on a posted invoice (slice W1) | A posted expense invoice of Q1,120.00; the accountant | "Registrar nota de crédito" on the invoice's page: the line, an amount of Q560.00, the DTE | The note's page, `CONTABILIZADA` | The total, the part applied to the invoice, no debit balance, the entry's link, no void for the recorder | e2e |
| TC-PAY-050-20 | The database keeps the note, its stock, its entry and the invoice's payable | A note on an invoice | As the owner role: change or delete the note or its lines, a void by its recorder, a return above its purchase or not named by a note, a `credit_applied` the notes do not take | Each refused by its trigger or check | The note and its invoice still agree; no drift | api |
| TC-PAY-050-21 | A voided invoice's purchase is not returned | A voided invoice | As the owner role: a `DEVOLUCION_COMPRA` naming its `COMPRA` | Refused | The stock unchanged | api |
