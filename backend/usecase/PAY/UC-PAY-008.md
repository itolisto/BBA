### UC-PAY-008: Prepare a supplier payment

**Goal:** The treasurer prepares the payment of one or more of a supplier's invoices, for a finance manager to approve.

**Description:** Prepares a payment of an `ACTIVO` supplier (BR-PAY-014) from an active bank account of the company in GTQ, by a method (an electronic one only with the supplier's bank details verified, BR-PAY-015), with the reference the bank or the cheque gives (BR-PAY-006, BR-PAY-016), for 1 to 50 of the supplier's recorded invoices, each with an amount up to what is available on it: its balance less what other pending payments hold (BR-PAY-013). In one transaction it takes the next `PAG` number of the payment date's year (BR-NUM-002), saves the payment `PENDIENTE_APROBACION` with its lines, the bank account's ledger account and the fingerprint of the payee it is prepared for (BR-PAY-020), and opens its approval round with the treasurer as submitter (one step, ADR-0017). It posts nothing and changes no balance: the invoices' amounts are held until it is approved (UC-PAY-009) or rejected (UC-PAY-011). It cannot be changed or withdrawn (BR-PAY-017).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar pago" on the list, on a supplier's page (UC-SUP-002) or on a row of "Cuentas por pagar" (UC-PAY-005); fills the page; "Enviar a aprobación"; confirms |

**Preconditions:** Permissions `payment.read` and `payment.prepare`; for the pickers, `supplier.read`, `supplier_invoice.read` and `bank.read` (above). The supplier is `ACTIVO` with open invoices; the company has an active bank account.

**Postconditions (Success):** A payment `PENDIENTE_APROBACION` with its number (the next of `PAG` for the payment date's year), lines, total, bank account, `bank_ledger_account_id` and `payee_fingerprint`; its round 1 `OPEN`, `step_count` 1, with the `SUBMIT` step by the treasurer; no entry; the invoices' `pendingPayments` raised by the amounts, their balances and `supplier_balance` unchanged; an `audit_event` `supplier_payment.prepare` (INFO) with the number, the supplier's code, the bank account's name, the method, the reference, the payment date, the total and the invoices' numbers with their amounts (at most 50).

**Rules:** BR-PAY-006, BR-PAY-013, BR-PAY-014, BR-PAY-015, BR-PAY-016, BR-PAY-029, BR-TRE-018, BR-PAY-017, BR-PAY-020, BR-APR-001, BR-APR-005, BR-SUP-003, BR-TRE-002, BR-NUM-002, BR-PAY-045

**Prototype:** "Registrar pago" L5916 through `bba18PayOpen` L5834, the modal `bba18PayInvoice` L5835-5836 and `bba18PostPayment` L5837. Deliberate differences: rows of "Prototype parity", "Payments".

**Lock order:** the invoices `FOR NO KEY UPDATE` in id order → the supplier `FOR NO KEY UPDATE` → (since slice 14c-1) the advances `FOR NO KEY UPDATE` in id order → the bank account `FOR SHARE` → the `PAG` counter ("Entities", "The payments' lock order").

**Revision 14b-5** (2026-12-11; BR-PAY-042, BR-PAY-043, the 14-rest list's build stage 6, taken under the user's standing decision of 2026-12-11): the body may carry `adjustments`, at most 30 treasury adjustment lines, each `{ accountId, side: DEBITO|CREDITO, description (5 to 200, one line), amount (1 to 1 000 000 000 000 cents), branchId?, costCenterId?, businessLineId?, projectId? }`, besides the 1 to 50 `lines` (a `lines` item of kind `AJUSTE` is refused); a payment needs at least one invoice or advance line, and its `lineCount` (lines plus adjustments) is at most 100. The lines are stored and posted in the order invoices and advances, adjustment debits, adjustment credits; the bank is paid `bankAmount` = the total less the ISR plus the advances and the adjustment debits less the adjustment credits, which must be above 0 (E19); `total` stays what the invoice lines apply. The method `TRANSFERENCIA` is no longer accepted on a new payment (`VALIDATION_FAILED` on `method`, `NOT_ALLOWED_VALUE`; legacy payments keep it); an `ACH` needs the payee's bank code to differ from the paying account's, an `ELECTRONICO` payment the same code, and either bank with no code fits neither (E18). The adjustments' accounts are checked as an expense line's (BR-PAY-009: an active posting account that no system role, no subledger group, no bank account and no item names) and outside the groups of the payment settings (UC-PAY-038) (E17). The payee fingerprint carries the bank code since 2026-12-11 (security review of this revision): the destination check above runs on its own, again at the approval, and a change of the code between two banks that both pass it is a changed payee (E11).

**Revision 14c-1** (2026-12-11; BR-PAY-045, BR-PAY-006 as revised): a line has a `kind`, `APLICACION` (the default: an invoice, as before) or `ANTICIPO`: an advance of the payment's supplier (UC-PAY-029), of kind `PROVEEDOR` or `IMPORTACION`, `PENDIENTE_PAGO` and named by no other payment pending approval, paid whole (its `amount` equals the advance's); it names no invoice and no ISR. The payment's `total` stays what it applies to payables (the `APLICACION` lines, 0 for a payment of advances alone) and the bank pays `bankAmount` = total − ISR + the advances. Steps 4 and 5 lock the advances after the supplier; step 7 checks the payment date is not before any advance's date. Prepared, the advance stays `PENDIENTE_PAGO` until the approval (UC-PAY-009).

**Revision 14b stage 1** (2026-12-11; BR-PAY-006, BR-PAY-016 and BR-PAY-029 as revised, BR-TRE-018, the 14-rest list's decisions taken under the user's standing decision of 2026-12-11): the reference is optional for `ACH` and `ELECTRONICO` (A6: the bank answers its number after the payment is made, and it is completed by UC-PAY-025); a cheque and a legacy `TRANSFERENCIA` still require it. A reference given is claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) after the bank account is checked and before the counter (step 8): once per bank account and kind of voucher among the live documents of every module (E14). The lot is never given here (UC-PAY-025 only).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar pago" (`/compras/pagos/nuevo`): Proveedor (active suppliers) with its info line (NIT, bank, account number, payment method and a "Datos bancarios verificados" tag or "Sin verificar"), Cuenta bancaria (active bank accounts; default the one on the supplier's "PAGO · Cuenta bancaria" when active), Método (four options, default the supplier's payment method; TRANSFERENCIA, ACH and ELECTRONICO disabled with the reason when the bank details are not verified), "Referencia / número de cheque" (the label "Número de cheque" for a cheque, which takes digits only, with the hint "Solo dígitos, como está impreso en el cheque."), Fecha del pago (today), Beneficiario (read-only), Observaciones; the supplier's open invoices (Factura, Fecha, Vence, Total, Saldo, En pagos pendientes, Disponible, "Monto a pagar" empty, "Pagar saldo" filling the available amount); the total. Clicks "Enviar a aprobación"; the confirmation says the payment goes to a finance manager for approval and posts only then; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-payments` with the body (the invoices with an amount only) and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; 1 to 50 lines, each invoice once; the payment date not after today in Guatemala and not before 2026-01-01; the reference's characters, and for a `CHEQUE` 1 to 20 digits, BR-PAY-016) |
| 4 | System | In one transaction: locks the named invoices `FOR NO KEY UPDATE` in id order and checks each is the company's, of the supplier, and `CONTABILIZADA` |
| 5 | System | Locks the supplier `FOR NO KEY UPDATE` (`Suppliers.lock`) and checks it is the company's and `ACTIVO` (BR-PAY-014), and for TRANSFERENCIA, ACH or ELECTRONICO that its bank details are verified (BR-PAY-015) |
| 6 | System | Reads the bank account `FOR SHARE` (`BankAccounts.find`): the company's, active, in GTQ (BR-PAY-006, BR-TRE-002); keeps its ledger account |
| 7 | System | For each line, reads under the invoice's lock its posted and pending payments' amounts (`supplier_payment_line_invoice_idx`) and checks the amount is not above the balance less the pending amounts (BR-PAY-013); checks the payment date is not before the latest invoice date (BR-PAY-006) |
| 8 | System | For a CHEQUE, checks no payment of the bank account that is not `RECHAZADO` has the cheque number, compared without its leading zeros (BR-PAY-016) |
| 9 | System | Takes the next `PAG` number of the payment date's year (`NumberSequences.next`, BR-NUM-002); inserts the payment `PENDIENTE_APROBACION` with its round (`Approvals.submit`, subject `PAYMENT`, the caller as submitter; the database sets one step, ADR-0017, BR-APR-001, BR-PAY-017), the stored ledger account, the fingerprint of the supplier's payee as read under its lock in step 5 (BR-PAY-020) and its lines; inserts the `audit_event` `supplier_payment.prepare` |
| 10 | System | Answers `201` with the payment (and its `lines` and `payee`), `Location` and `ETag` |
| 11 | Web | Shows "Se envió a aprobación el pago {número}." and opens the payment's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.prepare` |
| 2 | Web | A user without it sees no "Registrar pago" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PAY-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`supplierId`, `bankAccountId`, `method`, `reference`, `paymentDate`, `lines`; `lines[n].invoiceId`, `lines[n].amount`), `INVALID_FORMAT` (a date, a UUID, `reference` with a character outside letters, digits, dashes, slashes and spaces; the `reference` of a `CHEQUE` that is not 1 to 20 digits, with `params.format` `chequeNumber`, BR-PAY-016), `TOO_LONG` (`reference` over 40, `notes` over 500), `OUT_OF_RANGE` (`paymentDate` after today with `params.max`, or before 2026-01-01 with `params.min`; `lines` empty or over 50; a `lines[n].amount` below 1 or above 1 000 000 000 000; the lines' total above 1 000 000 000 000 on `lines` with `params.maxTotal`, the largest journal line, BR-JRN-012), `NOT_ALLOWED_VALUE` (`method` outside the four; `currency` other than `GTQ`), `NOT_UNIQUE` (the second line naming an invoice already named), `UNKNOWN_FIELD` (`number`, `status`, `total`, `lineNo` or an unknown field) |
| 2 | Web | Shows each error under its field and line |

**E3: A reference cannot be used** (at Steps 4 to 7) `VALIDATION_FAILED` (BR-PAY-006, BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a supplier, invoice or bank account of the company: `REFERENCE_NOT_FOUND` on its field; an invoice of another supplier: `REFERENCE_NOT_ALLOWED` on `lines[n].invoiceId`; an inactive bank account: `REFERENCE_INACTIVE` on `bankAccountId`; a bank account not in GTQ (none until increment 10): `NOT_ALLOWED_VALUE` on `bankAccountId`; a payment date before the latest date of its invoices: `OUT_OF_RANGE` on `paymentDate` with `params.min` that date. Nothing is saved |
| 2 | Web | The pickers offer the supplier's open invoices and active bank accounts only; the date picker's minimum follows the chosen invoices |

**E4: An invoice is not recorded** (at Step 4) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An invoice named is `ANULADA` (voided since the page was opened), read under its lock. Answers `409` with `params.invoice` (its number) and `params.status`; nothing is saved |
| 2 | Web | Reloads the supplier's open invoices and keeps the other amounts |

**E5: An amount above what is available** (at Step 7) `PAY_AMOUNT_ABOVE_BALANCE` (BR-PAY-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line's amount is above its invoice's balance less the amounts of the other payments pending approval (also when another payment took it first). Answers `422` with `params.line` (1-based), `params.invoice` (its number), `params.balance`, `params.pending` and `params.amount` (cents); nothing is saved |
| 2 | Web | Marks the line and shows the balance and what pending payments hold, formatted |

**E6: Supplier not active** (at Step 5) `PAY_SUPPLIER_NOT_ACTIVE` (BR-PAY-014, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is not `ACTIVO` (back in approval after a sensitive change, BR-SUP-001, or rejected), read under its lock. Answers `422` with `params.supplier` (its code) and `params.status`; nothing is saved |
| 2 | Web | Says the supplier cannot be paid until it is approved again |

**E7: Bank details not verified** (at Step 5) `PAY_BANK_NOT_VERIFIED` (BR-PAY-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The method is TRANSFERENCIA, ACH or ELECTRONICO and the supplier's "datos bancarios verificados" is not set. Answers `422` with `params.method`; nothing is saved |
| 2 | Web | The three methods were already disabled with the reason; a cheque is still possible |

**E8: Cheque number already used** (at Step 8) `PAY_CHEQUE_DUPLICATE` (BR-PAY-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A payment of the bank account that is pending, posted or voided has the cheque number (compared without its leading zeros: `0123` is `123`). Answers `409` with `params.payment` (its number); nothing is saved. The partial unique index refuses it too (two preparations at once), answered with the same code |
| 2 | Web | Says which payment used the cheque number, with a link to it |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second payment or number, and with `payee` `null` (A5); another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E10: Waited too long for a lock** (at Steps 4 to 9) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds an invoice, the supplier, the bank account or the `PAG` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E14: Bank reference already used** (at Step 8, since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `ACH` or `ELECTRONICO` reference (compared upper-cased without spaces) is held on the bank account, as that kind, by another live document (a pending or posted payment, or one claimed by another module): `409` with `params.documentType` and `params.documentId`; nothing is saved and no number is taken. A cheque answers E8 first |

**E15: An advance that cannot be paid** (at Step 5, since slice 14c-1) `PAY_ADVANCE_NOT_ALLOWED` (422), `PAY_ADVANCE_STATUS_INVALID` (409) (BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the supplier's and the advances' locks: an advance of another supplier (`params.reason` `SUPPLIER`) or an employee's (`KIND`, slice 14c-2) answers `PAY_ADVANCE_NOT_ALLOWED`; one that is not `PENDIENTE_PAGO` (already paid, or cancelled) answers `PAY_ADVANCE_STATUS_INVALID` with `params.status` and `params.advance` (its number). An unknown advance is E3 (`REFERENCE_NOT_FOUND` on `lines[i].advanceId`); an amount other than the advance's whole is E2 (`OUT_OF_RANGE` with `min` and `max` the advance's amount) |

**E16: The advance is in another pending payment** (at Step 5, since slice 14c-1) `PAY_ADVANCE_IN_USE` (409) (BR-PAY-045)

**E17: An adjustment's account cannot take it** (at Step 5, since slice 14b-5) `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (422) with `params.line` (the adjustment's position in `adjustments`, from 1) and `params.reason` (`NOT_POSTING`, `INACTIVE`, `SYSTEM_ROLE`, `HELD`, `GROUP`); a dimension the account requires and the line lacks is `VALIDATION_FAILED` on `adjustments[i].costCenterId`, `businessLineId` or `projectId` (BR-PAY-043)

**E18: The banks do not fit the method** (at Step 5, since slice 14b-5) `PAY_DESTINATION_BANK` (422) with `params.method` and `params.reason` `UNKNOWN`, `SAME` or `DIFFERENT` (BR-PAY-042)

**E19: The bank would be paid nothing** (at Step 7, since slice 14b-5) `PAY_BANK_AMOUNT_NOT_POSITIVE` (422): the total less the ISR plus the advances and the adjustment debits less the adjustment credits is not above 0 (BR-PAY-018, BR-PAY-043)

**Revised by slice 14d-2 (BR-PAY-052):** the body takes `offsets[]` (up to 20, each exactly one of `regularisationId` and `creditNoteId`, with an `amount`, no source twice) and a `lines[]` entry may be `{ "kind": "REGULARIZACION", "regularisationId", "amount" }`, which pays an `ABONO` note (counted in `total`). An offset is a `COMPENSACION` line numbered after the adjustments, and the bank amount is lowered by each. The sources are locked (regularisation notes, then credit notes, in id order) before the invoices, the supplier and the advances. The line view carries `note` (`id`, `type` `REGULARISATION` or `CREDIT_NOTE`, `number`, `noteDate`, `amount`).

**E20: A source the payment cannot name** (at Step 5) `VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `offsets[i]` or `lines[i]` (`.regularisationId` or `.creditNoteId`: unknown, another supplier's, the wrong kind: `CARGO` for an offset, `ABONO` for an application, a credit note with no debit balance), `NOT_UNIQUE` for a source twice, `OUT_OF_RANGE` for more than 20 offsets (BR-PAY-052)

**E21: An offset above what is open** (at Step 7, under the notes' locks) `PAY_OFFSET_ABOVE_OPEN` (422) with `params.line`, `params.source`, `params.open` and `params.amount`: the note's amount less what the payments pending and posted hold (BR-PAY-052)

**E22: An offset or an ABONO application with no invoice line** (at Step 7) `PAY_OFFSET_REQUIRES_INVOICE` (422) (BR-PAY-052); the bank amount stays above 0 (E19)

**E23: A source not posted** (at Step 7, under the notes' locks) `PAY_REGULARISATION_STATUS_INVALID` or `PAY_CREDIT_NOTE_STATUS_INVALID` (409) with `params.status` (BR-PAY-051, BR-PAY-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another payment `PENDIENTE_APROBACION` has a line paying the advance: answers `409` with `params.advance` and `params.document` (that payment's number); nothing is saved and no number is taken. A rejected payment frees it |

#### Alternative Flows

**A1: From a supplier's page or a row of "Cuentas por pagar"** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Registrar pago" on the supplier's page (UC-SUP-002) or "Pagar" on its row of "Cuentas por pagar" (UC-PAY-005) |
| 2 | Web | Opens `/compras/pagos/nuevo?proveedor={id}` with the supplier chosen and its open invoices listed, oldest due date first; changing the supplier clears the lines |

**A2: A cheque** (at Step 1) (BR-PAY-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses CHEQUE: the reference is the cheque number; the bank details need not be verified |
| 2 | System | Step 8 applies |

**A3: A partial payment** (at Step 1) (BR-PAY-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types an amount below an invoice's available amount |
| 2 | System | The invoice keeps the rest as its balance once the payment is posted, and can be paid again by another payment |

**A4: No active bank account or no open invoice** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With no active bank account the page says one must be registered in Tesorería (UC-TRE-003) and offers nothing to send; a supplier with no open invoice shows "El proveedor no tiene facturas pendientes." |

**A5: A replay answers no payee** (at Step 10) [api] (security review of 6c-2, L3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The answer stored for the idempotent replay (`idempotency_key.response_body`, kept 24 hours) leaves out the payee: the supplier's bank details are not copied into a store that outlives the payment's pending state and the details themselves. The first answer carries `payee`; a replay of the same key and body answers the same payment with `payee` `null` |
| 2 | Web | The payment's page reads the payment again (UC-PAY-007), which answers the payee as it is now |

**A6: An ACH or electronic payment without its reference** (at Step 1, since slice 14b) (BR-PAY-006, BR-PAY-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses `ACH` or `ELECTRONICO` and leaves "Referencia" empty ("La referencia se completa cuando el banco la dé") |
| 2 | System | Prepares the payment with `reference` null and claims nothing; the entry's lines name the method alone; once posted, UC-PAY-025 completes it |

**A7: An advance's line** (at Step 1, since slice 14c-1) (BR-PAY-045)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Adds a line "Anticipo" on "Registrar pago": picks one of the supplier's advances `PENDIENTE_PAGO` (UC-PAY-027 `status=PENDIENTE_PAGO`), whose amount fills the line, read-only |
| 2 | Web | Sends the line as `{ "kind": "ANTICIPO", "advanceId": "…", "amount": 500000 }`; `invoiceId`, `isrAmount` and `isrReason` on such a line are `NOT_ALLOWED_VALUE`, and `advanceId` on an `APLICACION` line too; an advance named twice is `NOT_UNIQUE`; a `kind` other than the two is `NOT_ALLOWED_VALUE` alone |
| 3 | System | Answers `201` with the line's `kind`, its `advance` (`id`, `number`, `kind`, `advanceDate`, `amount`, `status`, `purpose`) and `invoice` null; `bankAmount` counts it, `total` does not |

#### API Endpoint

`POST /api/v1/supplier-payments`: synchronous. **`Idempotency-Key` required** (it takes a number and holds amounts: a retry must not prepare two payments; `API_CONVENTIONS.md`, section 8, names payments). Body: `supplierId`, `bankAccountId`, `method` (`CHEQUE`, `TRANSFERENCIA`, `ACH`, `ELECTRONICO`), `reference` (1 to 40 of `[A-Za-z0-9-/ ]`, trimmed; for `CHEQUE` the cheque number, 1 to 20 digits), `paymentDate`, `currency` (optional, `GTQ` only), `notes` (optional, up to 500), `lines` (1 to 50, each `{ invoiceId, amount }`). The lines are numbered by their order in the array.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "supplierId": "0193c1a0-2b00-7a10-8c01-000000000s01", "bankAccountId": "0193c3b0-2b00-7a10-8c01-0000000000b1",
  "method": "TRANSFERENCIA", "reference": "TRF-88412", "paymentDate": "2026-11-23",
  "lines": [ { "invoiceId": "0193d6a1-2b00-7a10-8c01-000000000f01", "amount": 649600 },
             { "invoiceId": "0193d6a1-2b00-7a10-8c01-000000000f04", "amount": 200000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/supplier-payments/{id}`, `ETag: "1"`: the payment with `number` `PAG-2026-000001`, `status` `PENDIENTE_APROBACION`, `total` 849600, `lineCount` 2, `round` `{ "number": 1, "status": "OPEN", "stepCount": 1, "submittedBy": "<the caller>" }`, `entry` `null`, its `lines` and `payee` (UC-PAY-007's sample; `null` on a replay, A5).

**Error codes:** `VALIDATION_FAILED` (400), `PAY_INVOICE_STATUS_INVALID` (409), `PAY_AMOUNT_ABOVE_BALANCE` (422), `PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_BANK_NOT_VERIFIED` (422), `PAY_CHEQUE_DUPLICATE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The test cases of the changes increment 6c-2 makes to built use cases are written under the payment use case that causes them, so those use cases kept their built status while 6c-2 was designed (the precedent of 6c-1, UC-PAY-003; 6c-2 is built since 2026-11-23): UC-SUP-002 (TC-PAY-008-01), UC-PAY-005's "Pagar" (TC-PAY-008-16), UC-PAY-004 E12 (TC-PAY-008-15); below, UC-PAY-001, UC-PAY-002, UC-TRE-002, UC-TRE-004 and UC-JRN (TC-PAY-009-02, 009-06, 009-11), UC-PAY-004 E4 and UC-PAY-005 (TC-PAY-010-03, 010-07, 010-08).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-008-01 | Prepare from the supplier's page on screen (UC-SUP-002) | The treasurer of the first demo company; an invoice the spec records as the accountant for a seeded active supplier with verified bank details; an active seeded bank account | The supplier's page: the section "Pagos" and "Registrar pago"; the invoice listed; "Pagar saldo"; a reference unique to the run; "Enviar a aprobación", confirm | The notice with the PAG number; the payment's page "Pendiente de aprobación" with the invoice and the amount | Back on the supplier's page, its section "Pagos" lists the payment; the invoice's page shows "En pagos pendientes" and the payment in "Pagos"; in `finally` the finance manager rejects it and the accountant's invoice is voided | e2e |
| TC-PAY-008-02 | A payment of two invoices is prepared | A supplier with invoices of 649 600 and 400 000; an active bank account on `111020101` | The sample request | `201`, `Location`, `ETag: "1"` | Number `PAG-<year>-000001` for a new company; `PENDIENTE_APROBACION`; `total` 849600; `bankLedgerAccount` `111020101`; round 1 `OPEN`, `stepCount` 1, `SUBMIT` by the caller; no entry, no `EG` number taken; `supplier_balance` unchanged; UC-PAY-001 answers the invoices with `balance` 649600 and 400000 and `pendingPayments` 649600 and 200000 | api |
| TC-PAY-008-03 | Pending payments hold their amounts | An invoice of 100 000; a pending payment of 60 000 on it | Prepare 40 001 on it; then 40 000; then 1 | `422 PAY_AMOUNT_ABOVE_BALANCE` with `line` 1, `invoice`, `balance` 100000, `pending` 60000, `amount` 40001; `201`; `422` with `pending` 100000 | The refused ones saved nothing and took no number | api |
| TC-PAY-008-04 | Invoices that cannot be paid | A voided invoice of the supplier; an invoice of another supplier; a random id; an invoice named twice | Prepare a payment naming each | `409 PAY_INVOICE_STATUS_INVALID` with `invoice` and `status` `ANULADA`; `400` with `REFERENCE_NOT_ALLOWED` on `lines[0].invoiceId`; `REFERENCE_NOT_FOUND`; `NOT_UNIQUE` on `lines[1].invoiceId` | Nothing saved | api |
| TC-PAY-008-05 | Supplier not active | A supplier with an open invoice, approved; then its bank account number changed (UC-SUP-004), so it is `PENDIENTE_VALIDACION` | Prepare a payment of its invoice | `422 PAY_SUPPLIER_NOT_ACTIVE` with `supplier` and `status` `PENDIENTE_VALIDACION` | Once the supplier is validated, with its bank details marked verified again (BR-SUP-009), and approved (UC-SUP-005, UC-SUP-006), a new request with the same body answers `201` | api |
| TC-PAY-008-06 | Electronic methods need verified bank details | A supplier with an open invoice and `bankVerified` false | `TRANSFERENCIA`; `ACH`; `ELECTRONICO`; `CHEQUE` | `422 PAY_BANK_NOT_VERIFIED` with `method` three times; `201` | | api |
| TC-PAY-008-07 | A cheque number once per bank account | Bank accounts A and B; a pending cheque payment `000123` from A | Cheques `123` and `0123` from A; a cheque `123` from B; transfers with references `000123` and `TRF 000123` from A; then the first rejected (UC-PAY-011) and the cheque `123` from A again; then that one approved and voided, and the cheque `0000123` from A; a cheque `0`, then `000` | `409 PAY_CHEQUE_DUPLICATE` with `payment` the first's number twice; `201`; `201` twice; `201`; `409 PAY_CHEQUE_DUPLICATE` (a voided cheque keeps its number); `201`, then `409` | As the owner role, a second live cheque row `0123` on A is refused by `supplier_payment_cheque_uq`, and a cheque reference `CHQ-9` by `supplier_payment_insert_check` (BR-PAY-016 as revised 2026-11-24) | api |
| TC-PAY-008-08 | Bank accounts that cannot be used | An inactive bank account; a bank account of tenant A; a random id | Prepare from each, as a user of tenant B for the second | `400 VALIDATION_FAILED` with `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `REFERENCE_NOT_FOUND` on `bankAccountId` | Nothing saved | api |
| TC-PAY-008-09 | Dates and numbers | The test clock moved to 2027-01-05; an invoice dated 2026-12-20 | Payment dates 2026-12-31; 2027-01-05; 2027-01-06; 2025-12-31; 2026-12-19 | `201` with `PAG-2026-…`; `201` with `PAG-2027-000001`; `400` with `OUT_OF_RANGE` on `paymentDate`: `max` 2027-01-05, `min` 2026-01-01, `min` 2026-12-20 | | api |
| TC-PAY-008-10 | Invalid body | none | No lines; 51 lines; `amount` 0; two lines totalling above 1 000 000 000 000; `method` `EFECTIVO`; `reference` with `#`; `reference` of 41; a `CHEQUE` with `reference` `12A`, `12 3`, 21 zeros or `123-4`; `notes` of 501; `currency` `USD`; `"status": "CONTABILIZADO"`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there (the four cheques: `INVALID_FORMAT` on `reference` with `params.format` `chequeNumber`); every error in one answer; nothing saved | api |
| TC-PAY-008-11 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one payment, the first with `payee`, the second with `payee` `null` (A5); `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One payment, one round, one `PAG` number taken; the stored `response_body` has `"payee":null` and no bank account number | api |
| TC-PAY-008-12 | Audit event | none | Prepare the sample | `201` | One `audit_event` `supplier_payment.prepare` INFO with `number`, `supplier`, `bankAccount`, `method`, `reference`, `paymentDate`, `total` and the invoices with their amounts in `after` | api |
| TC-PAY-008-13 | Tenant isolation and no permission | A supplier and an invoice of tenant A; the finance manager (no `payment.prepare`); the accountant (no `payment.prepare`) | As a user of B naming A's supplier and invoice; as each of the two | `400` with `REFERENCE_NOT_FOUND` on `supplierId` and `lines[0].invoiceId`; `403 AUTH_FORBIDDEN` with `payment.prepare` twice | Nothing saved in either tenant | api |
| TC-PAY-008-14 | Two preparations of one invoice at once | An invoice of 100 000 | Two payments of 100 000 on it at once | One `201` and one `422 PAY_AMOUNT_ABOVE_BALANCE` with `pending` 100000 | The invoice's pending amounts never exceed its total; no deadlock (the invoices are locked in id order) | api |
| TC-PAY-008-15 | A pending payment stops the invoice's void (UC-PAY-004 E12) | An invoice with a pending payment | The finance manager voids the invoice; then the payment is rejected and the invoice voided again; then, for another invoice, its void and a preparation on it at once | `409 PAY_INVOICE_PAYMENT_PENDING` with `payment` its number; `200` `ANULADA`; at once: either the void and then `409 PAY_INVOICE_STATUS_INVALID`, or the payment and then `409 PAY_INVOICE_PAYMENT_PENDING` | As the owner role, an invoice set to `ANULADA` while a pending payment names it is refused at commit | api |
| TC-PAY-008-16 | "Pagar" from "Cuentas por pagar" on screen (UC-PAY-005) | As TC-PAY-008-01 | The treasurer opens "Cuentas por pagar" and presses "Pagar" on the supplier's row | The payment's page with the supplier chosen and its open invoices | The auditor sees no "Pagar" | e2e |
| TC-PAY-008-17 | An absent amount is the suggestion at the payment date (BR-PAY-026, BR-TAX-009; slice 14a) | An invoice of Q11 200.00 with IVA of a supplier OPCIONAL_SIMPLIFICADO in AUTO; a second under Q2 500.00 of base | Prepare a payment of each, with no `isrAmount` | `201`; `isrTotal` 50 000, `bankAmount` 1 070 000, the line's `isrSuggested` and `isrAmount` 50 000; the small one 0 | `total` stays the gross | api |
| TC-PAY-008-18 | An amount below the suggestion needs its reason (E11) | The same invoice; a supplier in MANUAL mode | A lower amount with no reason; a higher one; a lower with its reason; MANUAL with no reason | `400` with `REQUIRED` on `lines[0].isrReason`; `OUT_OF_RANGE` on `lines[0].isrAmount` with `params.max`; `201` with `isrAdjusted`; `REQUIRED` | Nothing saved after each refusal | api |
| TC-PAY-008-19 | The fiscal profile (E12, BR-PAY-026) | A supplier whose "perfil fiscal verificado" is off, an invoice with a suggestion above 0 and one below | Prepare each | `422 PAY_SUPPLIER_FISCAL_NOT_VERIFIED`; the second `201` | No number taken on the refusal | api |
| TC-PAY-008-20 | The invoice is paid whole in one payment (E13, c-91 b); the role's account (BR-COA-007) | An invoice with a suggestion above 0; a company whose `ISR_WITHHELD` names no account | A part payment; a whole one, then another naming the invoice; a payment that withholds in the second company | `422 PAY_ISR_FULL_PAYMENT_REQUIRED`; `201`, then refused; `422 PAY_SYSTEM_ACCOUNT_MISSING` | Nothing saved after each refusal | api |
| TC-PAY-008-21 | The ISR on the payment form on screen | An invoice of the ISR supplier the spec records as the accountant (Q11,200.00 with IVA) | The treasurer opens "Registrar pago" for the supplier; "Pagar saldo"; types an ISR of Q400.00 without a reason, then with one; confirms | The amount is locked; "ISR sugerido" Q500.00; the totals "Aplicado" Q11,200.00, "ISR retenido" Q500.00 and "Neto al banco" Q10,700.00, then Q400.00 and Q10,800.00; the field "Motivo" appears; the confirmation states the net | The payment's page shows the line's ISR with "Ajustado", its reason and the net Q10,800.00; in `finally` the payment is rejected and the invoice voided | e2e |
| TC-PAY-008-22 | An ACH or electronic payment without its reference (A6, slice 14b) | A supplier with verified bank details and an open invoice | `ACH` with no `reference`; `ELECTRONICO` with none; `CHEQUE` with none; `TRANSFERENCIA` with none | `201` twice, `reference` null; `400` `REQUIRED` on `reference` twice | No registry row for the first two; the approval posts them with the line description "ACH" | api |
| TC-PAY-008-23 | A reference once per bank account and kind (E14, BR-TRE-018) | A pending `ACH` payment with `ACH-7781`; a bank movement of kind `TRANSFERENCIA` with `ach7781` on the same account | `ACH` `ach7781` from the same account; `ach -7781`; `ELECTRONICO` `ACH-7781`; `ACH` `ACH-7781` from another account | `201` (another key, the dash kept); `409 TRE_REFERENCE_DUPLICATE` with the first payment's type and id; `201` (another kind); `201` (another account) | No number taken on the refusal; the database's index refuses a second live row written as the owner role | api |
| TC-PAY-008-24 | An advance's line beside an invoice's (A7, slice 14c-1) | An invoice of 300 000; an advance of 500 000 `PENDIENTE_PAGO` | Prepare both; then a payment of an advance of 75 000 alone | `201` twice | `total` 300 000 and `bankAmount` 800 000; the kinds `APLICACION`, `ANTICIPO`; the second line's `advance` and `invoice` null; the invoice holds 300 000 pending; the advance stays `PENDIENTE_PAGO`; the alone payment's `total` 0 and `bankAmount` 75 000; C-004 without drift | api |
| TC-PAY-008-25 | An advance's line refused (E2, E3, E15, E16) | An advance of 500 000; one of another supplier | Amount 400 000; a random advance; `invoiceId` and `isrAmount` on the line; `kind` `FONDO`; the advance twice; the other supplier's; a second payment while one is pending; after its approval; one rejected | `OUT_OF_RANGE`; `REFERENCE_NOT_FOUND`; two `NOT_ALLOWED_VALUE`; `NOT_ALLOWED_VALUE` on `kind` alone; `NOT_UNIQUE`; `PAY_ADVANCE_NOT_ALLOWED` `SUPPLIER`; `PAY_ADVANCE_IN_USE`; `PAY_ADVANCE_STATUS_INVALID`; after a rejection `201` | | api |
| TC-PAY-008-26 | An advance paid whole from its page on screen (step 1 of the advance line; slice 14c-1 stage d) | An advance of 150 000 pending payment | The treasurer's "Pagar anticipo"; the bank and a reference; "Enviar a aprobación"; the finance manager approves | The payment is pending, then posted | The form opens with the advance checked, "Aplicado" Q 0.00, "Anticipos" and "Neto al banco" Q 1,500.00; the confirmation names the advances; the list's "Neto al banco" 1,500.00; the advance "Pagado" with its payment | e2e |
| TC-PAY-008-30 | Adjustment lines move the bank amount and post their own lines (A8, BR-PAY-043) | An invoice of 100 00; a debit adjustment of 20 00 and a credit of 5 00 | Prepare; read; approve; void | `201`; `200` | `bankAmount` 115 00; the adjustment lines `AJUSTE` after the invoices' with their side and account; the entry's lines in order (invoice debit, adjustment debit, adjustment credit, bank credit), totals equal; the void reverses it | api |
| TC-PAY-008-31 | An adjustment account that cannot take it (E17) | The bank account's ledger account of an inactive bank account, a system role's, a header, a posting account of a group the settings exclude | An adjustment on each | `422` | `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` with `params.reason` `HELD`, `SYSTEM_ROLE`, `NOT_POSTING`, `GROUP` and `params.line`; no payment written | api |
| TC-PAY-008-32 | The bank is paid more than nothing (E19) | An invoice of 100 00 | A credit adjustment of 100 00; of 99 99 | `422`; `201` | `PAY_BANK_AMOUNT_NOT_POSITIVE`; then the payment | api |
| TC-PAY-008-33 | The destination bank fits the method (E18, BR-PAY-042) | Suppliers of the paying bank, of another bank and with no bank code | ACH to the same bank; to another; electronic to another; to the same; ACH to no code; a cheque | `422` or `201` | `PAY_DESTINATION_BANK` with `reason` `SAME`, `DIFFERENT`, `UNKNOWN`; the cheque has no destination | api |
| TC-PAY-008-34 | A new payment is not by TRANSFERENCIA (BR-PAY-042) | | `method` `TRANSFERENCIA` | `400` | `NOT_ALLOWED_VALUE` on `method` | api |
| TC-PAY-008-40 | The adjustment's account proof (BR-PAY-043) | An expense account; a bank's; a system role's; a header; a dimension value inactive; an account inactive | The proof function for each | | True only for the first; false for the others | api |
| TC-PAY-008-41 | A required dimension the adjustment lacks (BR-PAY-043) | An expense account that requires a cost centre | The proof without and with it | | False, then true | api |
| TC-PAY-008-42 | An adjustment line on an account that cannot take it is refused at its insert (BR-PAY-043) | A pending payment | An `AJUSTE` line on a bank's account and on a system role's, as the owner | Refused | `supplier_payment_adjustment_line_check` with the text of its check | api |
| TC-PAY-008-43 | A new payment is not by TRANSFERENCIA, in the database (BR-PAY-042) | A pending payment | A copy by `TRANSFERENCIA` inserted as the owner | Refused | `supplier_payment_insert_check` with the text of its check | api |
| TC-PAY-008-44 | The payment's line numbers and the settings' checks (BR-PAY-043) | | The two checks' definitions; a prefix of letters; a second settings row; a delete; a version jump | Refused | Lines up to 100; `payment_setting`'s guards with their texts | api |
| TC-PAY-008-45 | The lines' agreement holds the adjustments (BR-PAY-043) | A pending payment's invoice | Hand-written payments: with 31 adjustments, with adjustments alone, a credit before a debit, a wrong bank amount, a wrong line count; two valid ones | Refused, or accepted | `supplier_payment_lines_agree` with the text of each check | api |
| TC-PAY-008-46 | The line checks (BR-PAY-043) | A pending payment's invoice | A line of kind `FONDO`; an adjustment with an invoice, with a description of 3, with no side; an invoice line with an account | Refused | `supplier_payment_line_kind_ck`, `supplier_payment_line_target_ck`, `supplier_payment_line_description_ck` | api |
