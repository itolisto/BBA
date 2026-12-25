### UC-SAL-009: Record a receipt

**Goal:** The treasurer or the accountant records what a customer paid, applied to the customer's certified credit sales, and it is in the books and in the customer's balance at once.

**Description:** Records a receipt of a customer, in any status (BR-SAL-017: a customer sent back to approval still owes), received in cash (`EFECTIVO`, into the `CASH` role's account) or by `TRANSFERENCIA`, `DEPOSITO` or `CHEQUE` into an active bank account of the company in GTQ with its reference (BR-SAL-018; a bank form needs `bank.read`), dated today or earlier, for an amount applied in full to 1 to 50 of the customer's `CERTIFICADO` credit sales, each up to its balance (partial allowed; no overpayment, no advance; BR-SAL-017). The page proposes the oldest due date first; the user may change every amount. In one transaction it takes the next `REC` number of the receipt date's year (BR-NUM-002), posts its entry `IN` through `ledger.api.Postings` (BR-SAL-019): the debit of the amount on the cash or bank account, and a credit per sale on the receivables account that sale's entry debited, with that sale's dimensions; marks the bank account as having movements (BR-TRE-008); and lowers the customer's balance by the amount (C-005). It needs no approval. **7d** (built 2026-11-26, `UseCase-POS.md`; its test cases are UC-POS-003's, TC-POS-003-05 and TC-POS-003-09): an `EFECTIVO` receipt names the branch where the cash is received (`branchId`) and needs the recorder's open cash session there, which counts it (BR-POS-004, E12); the receipt is stored with the session and its entry is unchanged (BR-SAL-019). So from 7d the treasurer records cash receipts through its own open session (`TESORERIA` gains `cash.operate`, the user's decision 2026-11-26), as `CONTADOR`, `ADMIN` and the new `CAJERO` do. **Since slice 14f stage 1** (2026-12-11, BR-SAL-035, the 14f list taken under the user's standing decision of 2026-12-11; a-39 a, c-88 b, provisional): a customer marked an IVA withholding agent (BR-CLI-017) pays a sale less the IVA it withholds; each application may carry that withholding (`vatWithheld`: from 1 cent to the sale's IVA, with the certificate's number and date), the application's amount being what it settles of the sale's balance, withholding included, so the amount received plus the IVA withheld equals the applications' sum; at most one live receipt withholds a sale. **What it cannot record:** the ISR a customer withholds (question a-09) stays as the sale's balance.

**7b-2 changes to built use cases** (their test cases are here, so those use cases keep their built status while 7b-2 is designed, the precedent of UC-SAL-003 and UC-PAY-008):

- UC-SAL-001 and UC-SAL-002, the sale's balance, `open`, `receipts`, "Pagada": TC-SAL-009-01, TC-SAL-009-21;
- UC-SAL-004 E6 live: TC-SAL-009-16, TC-SAL-009-17;
- UC-CLI-002, the customer's receipts and "Registrar cobro" (`UseCase-CLI.md`): TC-SAL-009-01;
- UC-CLI-008, a customer collected in full can be stopped: TC-SAL-009-20;
- UC-JRN-003 and UC-JRN-004, the document `RECEIPT`: TC-SAL-009-02, TC-SAL-010-08;
- UC-TRE-004 E6, a receipt sets `hasMovements`: TC-SAL-009-03.

The api tests live in `integrations` (`integrations.sal`), beside the sales' own: a receipt needs certified sales, and only the simulated certifier there certifies one (UC-SAL, "Implementation Status", "As built").

| Field | Value |
|---|---|
| Primary Actor | Collector |
| Trigger | "Registrar cobro" on the receipts list, on a customer's page (UC-CLI-002) or on a sale's page (UC-SAL-002), or "Cobrar" on a row of "Cuentas por cobrar" (UC-SAL-006); fills the page; "Registrar cobro"; confirms |

**Preconditions:** Permissions `receipt.read` and `receipt.create`; for the pickers `customer.read` and `sale.read`, and `bank.read` for a bank form (above). The customer has a `CERTIFICADO` credit sale with a balance. An open accounting period for the receipt date. For a cash receipt, the `CASH` role names an account.

**Postconditions (Success):**

- A receipt `CONTABILIZADO` with its number (the next of `REC` for the receipt date's year), applications, amount, form, bank account, `debit_account_id` and reference; since slice 14f its `vat_withheld` and `vat_withheld_account_id`, and each application's withholding with its certificate.
- Its entry `POSTED`: type `IN`, origin `SALES`, document `RECEIPT`, purpose `MAIN`, the next number of `IN` for the receipt date's year, `reference` the REC number.
- Each sale's balance lower by its application; `customer_balance` lower by the applications' sum (the amount, plus since slice 14f the IVA withheld); for a bank form, the bank account's `has_movements` set.
- An `audit_event` `receipt.record` (INFO) with the number, the customer's code, the receipt date, the form, the bank account's name, the reference, the amount, since 14f `vatWithheld`, the entry's number and the sales' numbers with their amounts (at most 50; since 14f each with its `vatWithheld`, `certificateNumber` and `certificateDate` when it withholds); and the ledger's `journal_entry.post`.

**Rules:** BR-SAL-035, BR-CLI-017, BR-TRE-018, BR-SAL-011, BR-SAL-017, BR-SAL-018, BR-SAL-019, BR-CLI-005, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-JRN-016, BR-PER-004, BR-NUM-001, BR-NUM-002, BR-APR-005, BR-POS-004, BR-SAL-048

**Prototype:** `formCobro` L1904-1931 with `registrarCobro` L1049-1087, unreachable from the live screen. Deliberate differences: the parity table "Registrar cobro".

**Lock order:** the sales named `FOR NO KEY UPDATE` in id order → the customer (`Customers.lock`) → (7d, `EFECTIVO`) the recorder's open cash session at the branch `FOR SHARE` → the bank account (`markUsed` on its first movement, else `FOR SHARE`) → the `REC` counter → `Postings.post` ("Entities", "The receipts", "Lock order"). Slice 14f adds no lock: the agent mark is read under the customer's lock, the live withholdings of the sales under the sales' locks (every receipt writer and a return's void take them first), and the role `VAT_WITHHELD_RECEIVED`'s account with the other accounts.

**Revision 14f stage 1** (2026-12-11, BR-SAL-035): step 3 checks each withholding's shape and that the amount plus the IVA withheld equals the applications' sum (E2, E5); step 4, under the sales' and the customer's locks, that the customer is marked an agent (E14), that each withholding is at most the IVA agents' rate in force times its sale's IVA, half up (E16; the security review of 2026-12-11: 15 %, so the suggestion is also the most a person may type) and its certificate dated on or after its sale (E3), and that no other live receipt withholds the sale (E15); step 7 reads the role `VAT_WITHHELD_RECEIVED`'s account (E8); step 9 posts the withholding's line 2. The form suggests 15 % of a sale's IVA when its total is at least Q2,500.00 (BR-TAX-011's dated parameters) and shows the field only for an agent (slice 14f stage 4).

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): a receipt into a bank account by `TRANSFERENCIA` or `DEPOSITO` claims its reference in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) on that account as that kind, after the bank account is locked and before the counter (E13). A receipt by `CHEQUE` claims nothing: its number is the drawer bank's, and two customers' cheques may share one.

**Revision A2** (designed 2026-12-14, BR-SAL-048, BR-TRE-018; V270 build, track T-AR): the receipts of a store-credit batch (UC-SAL-056) are this use case's receipt and posting, written by the application of the batch and not by this endpoint: the same checks (steps 4 to 9), the same entry (BR-SAL-019, BR-JRN-016) and the same `REC` numbers. They differ in four ways: they are recorded by the person who applies the batch (so BR-APR-007 stops that person from voiding them, UC-SAL-010 E9) with `store_credit.post` and `bank.read`, not `receipt.create`; they are `TRANSFERENCIA` into the batch's bank account and **claim no reference** (the batch claims it once, after the receipts, so step 7's claim is skipped and `TRE_REFERENCE_DUPLICATE` is raised by the batch's own claim, not by them, A8); each has `receipt.store_credit_batch_id`; and the 50-invoice limit of step 3 holds per receipt (an associate with more is paid by several, UC-SAL-056 A3). The code's entry is `ReceiptService.recordForBatch`. This endpoint never sets `store_credit_batch_id` (the body refuses the field) and never produces such a receipt. The test cases of this revision are UC-SAL-056's, which writes these receipts (TC-SAL-056-03, TC-SAL-056-16), so this use case keeps its built status.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar cobro" (`/ventas/cobros/nuevo`). Fills: Cliente (with its info line: NIT, status and "Saldo CxC"), Fecha (today), Forma de cobro (Efectivo by default; Transferencia, Depósito and Cheque only for a user with `bank.read`), Cuenta bancaria (active bank accounts, for a bank form), Referencia (labelled "Número de transferencia", "Número de boleta de depósito" or "Número de cheque del cliente"; "Referencia (opcional)" for cash), Monto recibido, Observaciones. Below, the customer's open sales, oldest due date first (Factura: VTA and the DTE's serie-número; Fecha, Vence, Días vencida, Total, Saldo, "Monto a aplicar"); a sale pending certification or with its void pending is shown disabled with its state. Typing the amount fills "Monto a aplicar" oldest due first until the user types an amount on a line, after which a change of the amount received changes no line; opened from a sale (`&venta=`), a change of the amount goes to that sale, up to its balance; "Aplicar a las más antiguas" spreads oldest first again on demand (parity P1, 2026-11-25; `linesOnAmountChange` in `receipt-rules.ts`); the user may change each; the page shows "Aplicado" and "Por aplicar", which must be 0 to send. Clicks "Registrar cobro"; the confirmation names the customer, the amount, the form and the account, and says the receipt posts at once; confirms |
| 2 | Web | Sends `POST /api/v1/receipts` with the body (the sales with an amount only) and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; 1 to 50 applications, each sale once; the receipt date not after today in Guatemala and not before 2026-01-01; `bankAccountId` and `reference` as the form requires, the reference's characters); for a bank form checks the session holds `bank.read` (E4); checks the amount equals the sum of the applications (E5) |
| 4 | System | In one transaction: locks the named sales `FOR NO KEY UPDATE` in id order and checks each is the company's, of the customer and `CREDITO` (E3), and `EMITIDA` / `CERTIFICADO`, or voided and owing again (A9) (E6, BR-SAL-011); checks the receipt date is not before the latest of their sale dates, nor, for a voided sale, before the day of its void and of its returned cheques (E3) |
| 5 | System | Locks the customer (`Customers.lock`, `FOR NO KEY UPDATE`) and checks it is the company's; its status is not checked (A4). **7d:** for `EFECTIVO`, reads the branch (an active branch of the company, E3) and the recorder's open cash session there `FOR SHARE`, else E12 (BR-POS-004) |
| 6 | System | For each application, reads under the sale's lock the applications of its `CONTABILIZADO` receipts (`receipt_application_sale_idx`) and checks the amount is not above the sale's balance (E7, BR-SAL-017) |
| 7 | System | Resolves the debit account (BR-SAL-018): for `EFECTIVO` the `CASH` role's account (`SystemAccounts.accountFor`, E8); for a bank form the bank account (`BankAccounts.find`): the company's, active, in GTQ (E3); on its first movement `markUsed(id, ledgerAccountId)`, else read again `FOR SHARE` and checked active and on the same ledger account (BR-TRE-008); its ledger account is the debit account |
| 8 | System | Takes the next `REC` number of the receipt date's year (`NumberSequences.next`, BR-NUM-002) |
| 9 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks: accounts posting and active, the dimensions each line requires and their state, but the active and the required-dimension checks of the copied credit lines (BR-JRN-016); the period of the receipt date open under a shared lock; the next `IN` number of the year (BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001). The entry:<br>- dated the receipt date; `reference` the REC number; `concept` "Cobro {REC} · {razón social}", plus " · {forma} {referencia}" for a bank form, cut at 200 characters;<br>- line 1 the debit of the amount on the debit account, with no dimension (description "{forma} · {referencia}", or "Efectivo");<br>- since slice 14f, when the receipt withholds IVA, line 2 the debit of the sum withheld on the role `VAT_WITHHELD_RECEIVED`'s account, with no dimension (description "IVA retenido por el cliente"), and the credits below start at line 3;<br>- lines 2 to n + 1 (3 to n + 2 with a withholding) the credits of the applications in line order, each on the account and with the branch, cost centre, business line and project of line 1 of its sale's entry (`Postings.lines`: the receivables account the sale debited, the sale's `debit_account_id`) (description "Abono a factura {VTA}"); none filled in (BR-DIM-002) |
| 10 | System | Inserts the receipt `CONTABILIZADO` with its entry, debit account and applications (the balance trigger lowers `customer_balance`); inserts the `audit_event` `receipt.record`; stores the answer for the `Idempotency-Key`. Commits |
| 11 | System | Answers `201` with the receipt (and its `applications`), `Location` and `ETag` |
| 12 | Web | Shows "Se registró el cobro {REC} por {Q} con la partida {IN}." and opens the receipt's page |

#### Error Flows

Every refusal saves nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.create` |
| 2 | Web | A user without it sees no "Registrar cobro" and no "Cobrar" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-017, BR-SAL-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer:<br>- `REQUIRED`: `customerId`, `receiptDate`, `form`, `amount`, `applications`; `applications[n].saleId`, `applications[n].amount`; `bankAccountId` and `reference` for `TRANSFERENCIA`, `DEPOSITO` or `CHEQUE`.<br>- `INVALID_FORMAT`: a date, a UUID, `reference` with a character outside letters, digits, dashes, slashes and spaces.<br>- `TOO_LONG`: `reference` over 40, `notes` over 500.<br>- `OUT_OF_RANGE`: `receiptDate` after today with `params.max`, or before 2026-01-01 with `params.min`; `applications` empty or over 50; `amount` or an application's `amount` below 1 or above 1 000 000 000 000; the applications' total above 1 000 000 000 000 on `applications` with `params.maxTotal` (the largest journal line, BR-JRN-012).<br>- `NOT_ALLOWED_VALUE`: `form` outside the four; `bankAccountId` on an `EFECTIVO` receipt; `currency` other than `GTQ`; 7d: `branchId` on a bank form.
- 7d: `REQUIRED` on `branchId` for `EFECTIVO`.<br>- `NOT_UNIQUE`: the second application naming a sale already named.<br>- `UNKNOWN_FIELD`: `number`, `status`, `debitAccountId`, `lineNo` or an unknown field.<br>- Slice 14f, on `applications[n].vatWithheld.*`: `REQUIRED` on `amount`, `certificateNumber` and `certificateDate`; `TOO_LONG` on `certificateNumber` over 30 (trimmed, one line); `OUT_OF_RANGE` on `amount` below 1 or above the application's amount (`params.max`), or (at Step 6, after E7; V344 T-REF) above what the sale's credit notes, IVA withheld and abonos leave of its total (BR-SAL-050, `params.max`, which only happens once a refund was posted and the cheque it came from returned), on `certificateDate` after the receipt date or today (`params.max`); `UNKNOWN_FIELD` inside it |
| 2 | Web | Shows each error under its field and line |

**E3: A reference cannot be used** (at Steps 4, 5 and 7) `VALIDATION_FAILED` (BR-SAL-017, BR-SAL-018, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each answers on its field:<br>- `REFERENCE_NOT_FOUND`: an id that is not a customer, sale or bank account of the company.<br>- `REFERENCE_NOT_ALLOWED`: a sale of another customer, or a `CONTADO` sale, on `applications[n].saleId`; a bank account in another currency on `bankAccountId` (none can exist until increment 10).<br>- `REFERENCE_INACTIVE`: an inactive bank account, or one found inactive or on another ledger account once locked, on `bankAccountId`.
- 7d: `REFERENCE_NOT_FOUND` or `REFERENCE_INACTIVE` on `branchId` for a branch that is not the company's or is inactive (an `EFECTIVO` receipt).<br>- `OUT_OF_RANGE`: a receipt date before the latest sale date of its applications, on `receiptDate` with `params.min` that date; since slice 14f a withholding's certificate dated before its sale, on `applications[n].vatWithheld.certificateDate` with `params.min` the sale's date.<br>Nothing is saved |
| 2 | Web | The pickers offer the customer's open credit sales and active bank accounts only; the date picker's minimum follows the chosen sales |

**E4: A bank form without `bank.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-SAL-018, BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `TRANSFERENCIA`, `DEPOSITO` or `CHEQUE` receipt from a session that holds `receipt.create` but not `bank.read` (`CONTADOR`): answers `403` with `params.permission` = `bank.read`, before any lock; nothing is saved and no number is taken. The same receipt in cash is recorded (the stance of UC-SAL-003 E17) |
| 2 | Web | "Forma de cobro" offers "Efectivo" only to a user without `bank.read` |

**E5: The amount is not applied in full** (at Step 3) `SAL_RECEIPT_UNAPPLIED` (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body's `amount` plus the IVA its applications withhold (since slice 14f) differs from the sum of its applications: above it, the rest would be an advance; below it, more is applied than was received. Answers `422` with `params.amount`, `params.applied` and `params.vatWithheld` (cents); nothing is saved |
| 2 | Web | The page refuses to send while "Por aplicar" is not 0, so this is a defence; it says the received amount must be applied in full |

**E6: A sale cannot be collected** (at Step 4) `SAL_SALE_NOT_COLLECTABLE` (BR-SAL-011, BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale named is not `EMITIDA` / `CERTIFICADO`, read under its lock: pending certification (it may still be rejected), with its void pending (its DTE is being cancelled), or annulled and owing nothing (voided or rejected since the page was opened; a voided sale that owes again is A9). Answers `409` with `params.line` (1-based), `params.sale` (its number), `params.status` and `params.felStatus`; nothing is saved |
| 2 | Web | Reloads the customer's open sales and keeps the other amounts; a pending sale can be collected once certified |

**E7: An application above the sale's balance** (at Step 6) `SAL_RECEIPT_ABOVE_BALANCE` (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An application's amount is above its sale's balance (also when another receipt took it first). Answers `422` with `params.line` (1-based), `params.sale` (its number), `params.balance` and `params.amount` (cents); nothing is saved |
| 2 | Web | Marks the line and shows the balance now, formatted |

**E8: The cash account is missing** (at Step 7) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-SAL-018, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `EFECTIVO` receipt while the `CASH` role names no account; since slice 14f a receipt that withholds IVA while the role `VAT_WITHHELD_RECEIVED` names none. Answers `422` with `params.role` `CASH` or `VAT_WITHHELD_RECEIVED`; nothing is saved |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E9: The posting is refused** (at Step 9) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged:<br>- no period for the receipt date (`409`);<br>- the period closed (`409`, `year` and `month`);<br>- the cash or bank account inactive (`422`, its code);<br>- a dimension the cash or bank account requires (`422`, `line` 1, the debit, which carries none).<br>A receivables account or a dimension value of a credit line deactivated since the sale was issued is not refused, nor a dimension the receivables account requires now that the sale's line did not carry (BR-JRN-016, Draft: the user decides; if declined, these answer `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_INACTIVE` or `JRN_LINE_DIMENSION_REQUIRED` with `line` n + 1). Nothing changes and no number is taken Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the ledger's message for the code and keeps the page's values; for a closed period, that the receipt can be dated in an open period |

**E12: No open cash session** (at Step 5) `POS_SESSION_REQUIRED` (BR-POS-004), 7d (built 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `EFECTIVO` receipt from a person with no open cash session of their own at the branch named. Answers `409` with `params.branch` before any number is taken; nothing is saved. A bank form needs none. Since the fix round of 7d (2026-11-26, L1), the recorder must hold `cash.operate` now, checked before the session: else `403 AUTH_FORBIDDEN` with `params.permission` `cash.operate` (TC-POS-003-14) |
| 2 | Web | "Forma de cobro" offers "Efectivo" only to a user with `cash.operate`, with "Sucursal" proposed from the user's open session, and "Abrir caja" when there is none |

**E10: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`, or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second receipt, entry or number; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8: a receipt is money and a posting) |

**E11: Waited too long for a lock** (at Steps 4 to 10) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds a sale (a receipt, a void), the customer (a sale, a stop), the bank account, the `REC` or `IN` counter, or the period (a close) past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E13: Bank reference already used** (since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A transfer's or a deposit's reference is held on the bank account, as the same kind, by another live document of any module: `409` with `params.documentType` and `params.documentId`; nothing is saved and no number is taken |

**E14: Not an approved withholding agent** (at Step 4, since slice 14f) `SAL_VAT_WITHHOLDING_NOT_AGENT` (BR-SAL-035, BR-CLI-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A receipt withholds IVA while its customer, read under its lock, is not marked a withholding agent: `422` with no params; or is marked but not `ACTIVO` (the mark is a sensitive change waiting for its approval round, BR-CLI-004, or the customer is stopped or rejected; the security review of 2026-12-11): `422` with `params.status`. Nothing is saved and no number is taken; `receipt_insert_check` refuses the same at the insert |
| 2 | Web | The field shows only for an agent, so this is a defence; it says the customer must be marked an agent on its page |

**E15: The sale's IVA already withheld** (at Step 4, since slice 14f) `SAL_VAT_WITHHOLDING_TAKEN` (BR-SAL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another live (`CONTABILIZADO`) receipt withholds the IVA of a sale named with a withholding, read under the sale's lock: `409` with `params.line` (1-based), `params.sale` (its number), `params.receiptId` and `params.receipt` (its number); nothing is saved |
| 2 | Web | Names the receipt that withholds it; the person records the receipt without the withholding, or voids that receipt first |

**E16: Above the rate's share of the sale's IVA** (at Step 4, since slice 14f; the security review of 2026-12-11) `SAL_VAT_WITHHOLDING_ABOVE_RATE` (BR-SAL-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A withholding above the IVA agents' rate in force on the receipt's date (BR-TAX-011, 15 % from 2026-01-01, provisional) times its sale's IVA (`vat_total`), rounded half up (never above the IVA itself): `422` with `params.line`, `params.sale`, `params.vat` (cents), `params.rateBp` and `params.max` (cents); nothing is saved. The database's `sale_receipts_hold` refuses the same at commit, with the rate written in it |
| 2 | Web | Marks the line and shows the most it may withhold |

#### Alternative Flows

**A1: From a customer's page, a sale's page or a row of "Cuentas por cobrar"** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Registrar cobro" on the customer's page (UC-CLI-002) or on a sale's page (UC-SAL-002), or "Cobrar" on the customer's row of "Cuentas por cobrar" (UC-SAL-006) |
| 2 | Web | Opens `/ventas/cobros/nuevo?cliente={id}` with the customer chosen and its open sales listed, oldest due date first (from a sale's page `&venta={id}` also fills that sale's balance as its amount and as the amount received); changing the customer clears the lines |

**A2: A partial application** (at Step 1) (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types an amount below a sale's balance |
| 2 | System | The sale keeps the rest as its balance, stays in "Con saldo" and in the aging, and can be collected again by another receipt |

**A3: A bank form** (at Step 7) (BR-SAL-018, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The debit goes to the bank account's ledger account. On the account's first movement `markUsed` sets its `has_movements`, so its ledger account no longer changes (BR-TRE-002, UC-TRE-004 E6); otherwise the account is read `FOR SHARE`. The receipt shows in the account's balance and general ledger, and is not a bank movement (BR-TRE-004). A `CHEQUE`'s reference is the customer's cheque number, not checked for uniqueness (cheques of different banks may share one) |

**A4: A customer not active** (at Step 5) (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is `PENDIENTE_VALIDACION`, `PENDIENTE_APROBACION` or `RECHAZADO` (a sensitive change sent it back, BR-CLI-004) with sales still open: the receipt is recorded as for an `ACTIVO` one. (An `INACTIVO` or `BLOQUEADO` customer has no open sale, BR-CLI-009, unless a receipt was voided after the stop: BR-SAL-020; it is collected the same way) |

**A5: A sale collected in full** (at Step 10) (BR-SAL-017, BR-CLI-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale whose balance reaches 0 stays `EMITIDA` / `CERTIFICADO`; UC-SAL-001 leaves it out of `open=true` and UC-SAL-006 out of the aging. A customer whose sales are all collected has a balance of 0 and can be stopped (UC-CLI-008) |
| 2 | Web | Its page and the list show "Pagada" |

**A6: What the customer withheld** (at Step 1) (BR-SAL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A customer marked an IVA withholding agent (BR-CLI-017) paid the invoice less the IVA it withheld, and handed over its certificate |
| 2 | User | Since slice 14f: types the money received as the amount and, on the sale's line, "IVA retenido por el cliente" (the form suggests 15 % of the sale's IVA from a total of Q2,500.00) with the certificate's number and date; the line applies the money and the withholding together, so the sale is settled by both |
| 3 | System | Posts line 2, the debit of the IVA withheld on the role `VAT_WITHHELD_RECEIVED`'s account (BR-SAL-019); the receipt's void or its cheque's return frees the withholding for another receipt (BR-SAL-035). The ISR a customer withholds still cannot be recorded (a-09): the sale stays partly open by it |

**A7: The database keeps the receipt, its applications and its entry** (at Step 10) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Whoever writes them (the application or a data fix), the guards and deferred checks of "Entities" ("The receipts") refuse a status change other than the void, a total that is not the applications', an application to a sale that is not a live certified credit sale of the customer dated on or before the receipt (or a voided one that owes again, A9), applications above a sale's total, a sale voided while a receipt applies, an entry that does not agree with the receipt, a debit account other than the cash role's or the bank account's ledger account, and a bank account without movements. TC-SAL-009-18 breaks each one as the owner role |

**A8: A receipt of a store-credit batch claims no reference** (at Step 7, since slice A2; BR-SAL-048, BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A receipt with `store_credit_batch_id` (written by UC-SAL-056) shows the batch's reference but inserts no row in the bank reference registry; the batch's single claim (`STORE_CREDIT_BATCH`) holds that reference on the bank account, so an ordinary receipt by `TRANSFERENCIA` with the same reference on the same account is refused with `TRE_REFERENCE_DUPLICATE` naming the batch (E13) |
| 2 | System | A void of such a receipt (UC-SAL-010 A4) releases nothing; the receipt's recorder is the batch's applier |

**A9: A voided sale that owes again** (at Steps 4 and 6) (BR-SAL-050, V344:Q3g; T-REF stage 6, REF-C)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale voided with money on it (UC-SAL-004 A7) owes again when that money was refunded and the customer's cheque then bounced: its balance is above 0. Such a sale is collected by a money receipt only, in any amount up to its balance (E7). It takes no IVA withheld (its room is 0, `VALIDATION_FAILED` `OUT_OF_RANGE` on `vatWithheld.amount`), no abono and no note |
| 2 | System | The receipt is dated no earlier than the day of the void and the return day of the sale's returned cheques (E3, `receiptDate`): before those days it did not owe |
| 3 | System | An associate's sale is collected the same way, by hand: the payroll batch does not take it (UC-SAL-052) |
| 4 | System | The database refuses an application to a voided sale above what was refunded on it (`sale_takes_receipt`) |

#### API Endpoint

`POST /api/v1/receipts`: synchronous. **`Idempotency-Key` required** (it takes a number and posts an entry: a retry must not record a receipt twice; `API_CONVENTIONS.md`, section 8).

**Body:**

- `customerId`; `receiptDate`; `form` (`EFECTIVO`, `TRANSFERENCIA`, `DEPOSITO`, `CHEQUE`).
- 7d: `branchId` (required for `EFECTIVO`, refused for the three bank forms): the branch where the cash is received, whose open cash session of the recorder counts it.
- `bankAccountId` (required for the three bank forms, refused for `EFECTIVO`).
- `reference` (1 to 40 of `[A-Za-z0-9-/ ]`, trimmed; required for the three bank forms, optional for `EFECTIVO`).
- `amount` (cents, the amount received; must equal the applications' sum).
- `currency` (optional, `GTQ` only); `notes` (optional, up to 500).
- `applications` (1 to 50): each `{ saleId, amount }`, and since slice 14f an optional `vatWithheld` `{ amount, certificateNumber, certificateDate }` (the IVA the customer withheld from that sale, BR-SAL-035; `amount` must then equal the applications' sum less the withholdings). They are numbered by their order in the array.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "customerId": "0193c1a0-2b00-7a10-8c01-000000000c02", "receiptDate": "2026-11-25",
  "form": "TRANSFERENCIA", "bankAccountId": "0193c3b0-2b00-7a10-8c01-0000000000b1", "reference": "TRF-551203",
  "amount": 1400000,
  "applications": [ { "saleId": "0193e1a0-2b00-7a10-8c01-000000005a01", "amount": 1100000 },
                    { "saleId": "0193e1a0-2b00-7a10-8c01-000000005a07", "amount": 300000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/receipts/{id}`, `ETag: "1"`: the receipt with `number` `REC-2026-000001`, `status` `CONTABILIZADO`, `amount` 1400000, `applicationCount` 2, `debitAccount` `111020101`, `entry` `{ "number": "IN-2026-000004", "status": "POSTED" }`, and its `applications` (UC-SAL-008's sample). The entry: line 1 debits `111020101` 1400000; line 2 credits the receivables account `VTA-2026-000001`'s entry debited 1100000, line 3 that of `VTA-2026-000007` 300000, each with its sale's dimensions.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_RECEIPT_UNAPPLIED` (422), `SAL_SALE_NOT_COLLECTABLE` (409), `SAL_RECEIPT_ABOVE_BALANCE` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `SAL_VAT_WITHHOLDING_NOT_AGENT` (422, 14f), `SAL_VAT_WITHHOLDING_TAKEN` (409, 14f), `SAL_VAT_WITHHOLDING_ABOVE_RATE` (422, 14f), `TRE_REFERENCE_DUPLICATE` (409, 14b), `POS_SESSION_REQUIRED` (409, 7d), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

**7d** (built 2026-11-26): from the build of 7d, the cash receipts of TC-SAL-009-02, TC-SAL-009-04, TC-SAL-009-12 and TC-SAL-009-13 name a branch and are recorded with an open cash session of the recorder there; the new cases are UC-POS-003's.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-009-01 | Record from the customer's page on screen (UC-CLI-002, UC-SAL-001, UC-SAL-002) | The treasurer of the first demo company; two credit sales the spec issues as the seller to a seeded credit customer, certified, with different due dates; an active seeded bank account | The customer's page: the section "Ventas y cuentas por cobrar" and "Registrar cobro"; a transfer with a reference unique to the run, an amount below the two balances' sum; the page prefills the older first; confirm | The notice with the REC number; the receipt's page with the two applications, the second in part | Back on the customer's page, "Saldo CxC" lower and the receipt in its "Cobros"; the first sale's page reads "Pagada" with the receipt under "Cobros" and "Anular venta" disabled; the list "Facturas de venta" shows "Pagada" and the rest as "Saldo"; the seller sees the sale's balance and no "Cobros" section; in `finally` the finance manager voids the receipt and the sales | e2e |
| TC-SAL-009-02 | A cash receipt of two sales posts its entry (UC-JRN-003, UC-JRN-004) | A credit customer with no own accounts; two certified credit sales of 1 100 000 and 550 000 carrying the branch and a cost centre; the `CASH` role named | `EFECTIVO`, `amount` 1400000, 1 100 000 and 300 000 | `201`, `Location`, `ETag: "1"` | `REC-<year>-000001` for a new company; `CONTABILIZADO`; `debitAccount` the `CASH` role's account; the entry `IN-<year>-…` `POSTED`, origin `SALES`, `document` `{ RECEIPT, id, MAIN }`, `reference` the REC number, dated the receipt date: line 1 debit 1400000 on the cash account with no dimension; lines 2 and 3 credits 1100000 and 300000 on the `RECEIVABLES` role's account with each sale's branch and cost centre; the sales' `balance` 0 and 250000; `customer_balance` 1400000 lower; UC-JRN-003 answers the entry's `document` `RECEIPT`, and UC-JRN-004 refuses to void it with `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` (`documentType` `RECEIPT`) | api |
| TC-SAL-009-03 | Bank forms (UC-TRE-004 E6) | A bank account in GTQ with no movements; an inactive one; the treasurer | `TRANSFERENCIA`, `DEPOSITO` and `CHEQUE` to the first; `TRANSFERENCIA` to the inactive one; to a random id; `EFECTIVO` with `bankAccountId`; `DEPOSITO` without `bankAccountId`; `CHEQUE` without `reference` | `201` three times; `400` with `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE` on `bankAccountId`, `REQUIRED` on `bankAccountId`, `REQUIRED` on `reference` | The three debit the bank account's ledger account; after the first its `hasMovements` is true and UC-TRE-004 then refuses a change of its ledger account (`TRE_BANK_ACCOUNT_HAS_MOVEMENTS`); UC-TRE-005 lists no bank movement for them (BR-TRE-004); two cheques with the same number both `201` | api |
| TC-SAL-009-04 | A bank form needs `bank.read` (E4) | The accountant (`receipt.create`, no `bank.read`); a bank account | `EFECTIVO`; `TRANSFERENCIA` to the bank account | `201`; `403 AUTH_FORBIDDEN` with `params.permission` `bank.read` | The refusal takes no `REC` number and leaves the account's `has_movements` false | api |
| TC-SAL-009-05 | Each sale's own receivables account is credited (BR-SAL-019) | A customer with its own receivables account R1 (beside the role's) when sale 1 was issued; then R2 (a sensitive change, approved again) and sale 2 | One receipt of both | `201` | Line 2 credits R1 and line 3 R2, the accounts the sales' entries debited, not the role's and not the customer's current one for the first | api |
| TC-SAL-009-06 | The copied values are not refused (BR-JRN-016) | Certified credit sales: one whose cost centre was deactivated since; one whose receivables account was deactivated as the owner role; one whose receivables account was then set to require a project; then the cash account set to require a cost centre | A cash receipt of each of the first three; then a fourth | `201` three times, each credit on the sale's account and values; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 | The refused one saved nothing and took no number | api |
| TC-SAL-009-07 | Which sales can be collected (E3, E6, BR-SAL-011) | Sales of the customer: one pending certification (the certifier unreachable); one with its void pending; one rejected; one voided; a cash sale; a sale of another customer; a random id; a sale named twice | A receipt naming each | `409 SAL_SALE_NOT_COLLECTABLE` with `line`, `sale`, `status` and `felStatus` four times (`EMITIDA`/`PENDIENTE`, `EMITIDA`/`ANULACION_PENDIENTE`, `ANULADA`/`RECHAZADO`, `ANULADA`/`ANULADO`); `400` with `REFERENCE_NOT_ALLOWED` on `applications[0].saleId` twice, `REFERENCE_NOT_FOUND`, `NOT_UNIQUE` on `applications[1].saleId` | Nothing saved; once the pending sale is certified by the worker, the same receipt is `201` | api |
| TC-SAL-009-08 | Partial applications and the balance (E7, A2) | A certified credit sale of 100 000 | Receipts of 100 001; of 60 000; of 40 001; of 40 000 | `422 SAL_RECEIPT_ABOVE_BALANCE` with `line` 1, `sale`, `balance` 100000, `amount` 100001; `201`; `422` with `balance` 40000; `201` | UC-SAL-001: `balance` 40000 between, then 0 and not in `open=true`; UC-SAL-002 `receipts` lists both, newest first; the refused ones saved nothing and took no number | api |
| TC-SAL-009-09 | The amount is applied in full (E5) | A certified credit sale of 100 000 | `amount` 50000 with one application of 40000; `amount` 30000 with 40000 | `422 SAL_RECEIPT_UNAPPLIED` with `amount` 50000 and `applied` 40000; then `amount` 30000 and `applied` 40000 | Nothing saved | api |
| TC-SAL-009-10 | Dates, periods and numbers | The test clock at 2027-01-05; the periods of December 2026 and January 2027 open, November 2026 closed; a sale dated 2026-12-20; a second company whose year 2027 is not opened, with a certified sale of December 2026 | Receipt dates 2026-12-31; 2027-01-05; 2027-01-06; 2025-12-31; 2026-12-19; a sale of November collected on a November date; in the second company, a receipt dated 2027-01-05 | `201` with `REC-2026-…` and its entry in the 2026 `IN` series; `201` with `REC-2027-000001`; `400` with `OUT_OF_RANGE` on `receiptDate`: `max` 2027-01-05, `min` 2026-01-01, `min` 2026-12-20; since slice 13b `201` with `REC-2026-…` and its entry in the 2027 `IN` series, posted late (BR-JRN-018; before 13b `409 JRN_PERIOD_CLOSED`); `409 JRN_PERIOD_MISSING` | The refused ones took no `REC` or `IN` number; a November sale collected in December posts in December | api |
| TC-SAL-009-11 | Invalid body | none | No applications; 51 applications; an application without `saleId` or `amount`; `amount` 0; an application's `amount` 0; two applications totalling above 1 000 000 000 000; `form` `TARJETA`; `reference` with `#`; `reference` of 41; `notes` of 501; `currency` `USD`; `"status": "ANULADO"`; `debitAccountId`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there; every error in one answer; nothing saved | api |
| TC-SAL-009-12 | The cash account is missing (E8) | The `CASH` role without an account; a bank account | An `EFECTIVO` receipt; the same as a `DEPOSITO` to the bank account | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH`; `201` | Nothing saved by the refusal | api |
| TC-SAL-009-13 | A customer not active is collected (A4) | A customer with an open certified credit sale whose credit limit is then changed (UC-CLI-004), so it is `PENDIENTE_VALIDACION`; another rejected after such a change (`RECHAZADO`) | A receipt for each | `201` twice | `customer_balance` lower for both; no status check answered | api |
| TC-SAL-009-14 | Idempotent replay and audit | none | The same key and body twice; the same key with another body; no key; then read the audit events of the receipt | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One receipt, one entry, one `REC` and one `IN` number; one `audit_event` `receipt.record` INFO with `number`, `customer`, `receiptDate`, `form`, `bankAccount`, `reference`, `amount`, `entry` and the sales with their amounts in `after`; the ledger's `journal_entry.post` | api |
| TC-SAL-009-15 | Tenant isolation and no permission | A customer, a certified sale and a bank account of tenant A; the seller (`sale.read`, no `receipt.create`); the finance manager (no `receipt.create`) | As a user of B naming A's customer, sale and bank account; as each of the two | `400` with `REFERENCE_NOT_FOUND` on `customerId`, `applications[0].saleId` and `bankAccountId`; `403 AUTH_FORBIDDEN` with `receipt.create` twice | Nothing saved in either tenant | api |
| TC-SAL-009-16 | At once: two receipts of one sale; a receipt and the sale's void; a receipt and a credit sale or a stop of the customer | A certified credit sale of 100 000; another certified sale; a customer with an open sale | Two receipts of 100 000 on the first at once; a receipt of the second and its void (UC-SAL-004) at once; a receipt of the customer and a new credit sale to it at once; a receipt and a deactivation of the customer (UC-CLI-008) at once | One `201` and one `422 SAL_RECEIPT_ABOVE_BALANCE` with `balance` 0; either the receipt and then `409 SAL_HAS_COLLECTIONS`, or the void request and then `409 SAL_SALE_NOT_COLLECTABLE` (`ANULACION_PENDIENTE`); both `201`; either the receipt in full and then the stop `200`, or `409 CLI_HAS_BALANCE` and then the receipt `201` | No deadlock in any pair (the sales are locked before the customer, as a sale's reversal does); the sale's receipts never exceed its total | api |
| TC-SAL-009-17 | A sale with receipts cannot be voided (UC-SAL-004 E6) | A certified credit sale of 649 600 with a receipt of 300 000 | The finance manager voids the sale; voids the receipt (UC-SAL-010); voids the sale again | `409 SAL_HAS_COLLECTIONS` with `balance` 349600 and `total` 649600 (the certifier not asked: the simulator counted no `cancel`); `200`; `200` (the void goes on as UC-SAL-004) | As the owner role, setting the sale `ANULACION_PENDIENTE` while the receipt is posted is refused at commit | api |
| TC-SAL-009-18 | The database keeps the receipt, its applications and its entry | A posted and a voided receipt | As the owner role, each of these is refused at commit or at once:<br>- a receipt inserted `ANULADO`; an `ANULADO` receipt set back; its amount, customer, form, bank account, reference, date or an application changed; an application deleted; a delete;<br>- an amount that is not the applications' sum; an application to a sale of another customer, a cash sale, a sale dated after the receipt, a `PENDIENTE` or an `ANULACION_PENDIENTE` sale; applications above a sale's total;<br>- a sale set to `ANULACION_PENDIENTE` or `ANULADA` while a posted receipt applies;<br>- the receipt's entry voided alone by SQL; an entry inserted naming the receipt; a posted receipt whose entry debits another account, credits another account than its sale's debit, or carries other dimensions; a voided receipt whose entry is `POSTED`;<br>- a cash receipt whose debit account is not the `CASH` role's; a bank receipt whose debit account is not its bank account's ledger account, or whose bank account has `has_movements` false;<br>- BR-JRN-016's narrowness: a receipt's credit on an inactive account that is not its sale's debit account, and a manual entry's credit on that inactive account (a receipt written by hand as the application writes it passes first);<br>- an update of `customer_balance` by the application role | The database refuses each | The guards and the deferred checks name the failure; no update or delete grant on `receipt_application` | api |
| TC-SAL-009-19 | The customer's counter matches its sales and receipts (C-005) | Three customers with certified credit sales | Record receipts across them (two at once on one customer, one into a bank account), void one, issue one more credit sale, void a sale with no receipt | Each `201` or `200` | After each step `customer_balance` of each equals its live credit sales' totals less its posted receipts' amounts; `customer_balance_drift()` returns nothing; UC-SAL-006 at today totals each customer at its stored balance | api |
| TC-SAL-009-20 | A customer collected in full can be stopped (UC-CLI-008) | A customer with one certified credit sale of 1 100 000 | The commercial manager deactivates it; a receipt of 1 100 000; deactivates it again | `409 CLI_HAS_BALANCE` with `params.balance` 1100000; `201`; `200` `INACTIVO` | The answer comes through `partners.api.CustomerHolds` from C-005 | api |
| TC-SAL-009-21 | The sale's balance, `open` and `receipts` (UC-SAL-001, UC-SAL-002) | Three certified credit sales of one customer: one collected in full, one in part, one not; a cash sale; a voided receipt of the third; a reader with `receipt.read` (the treasurer) and one without (the seller) | `GET /sales?customerId=…`; `open=true`; `open=false`; `open=x`; `GET /sales/{id}` of the second as each reader | `200`; `400 QUERY_PARAM_INVALID` with `param` `open` | `balance` 0, the rest and the total; `open=true` the second and third, `open=false` the first and the cash sale; `receipts` of the second with its receipts, newest first, for the treasurer and `null` for the seller; the third's voided receipt listed with `ANULADO` and not subtracted; the sale's `version` unchanged by the receipts | api |
| TC-SAL-009-22 | A transfer's or deposit's reference once per bank account (E13, BR-TRE-018) | A live receipt by `TRANSFERENCIA` `T-88` into account A | A receipt by `TRANSFERENCIA` `t-8 8` into A (the same key); by `DEPOSITO` `T-88` into A; by `CHEQUE` `T-88` twice; void the first, then `TRANSFERENCIA` `T-88` into A | `409 TRE_REFERENCE_DUPLICATE`; `201`; `201` twice; `200`, `201` | No number taken on the refusal | api |
| TC-SAL-009-23 | A withholding agent's receipt (A6, BR-SAL-035; slice 14f) | A customer marked an agent; a certified credit sale of 300 000; the role `VAT_WITHHELD_RECEIVED` on 112020106 | Cash `amount` 296000, the sale's application of 300000 withholding 4000 with certificate ` CR-77 ` | `201` | `vatWithheld` 4000; the application's withholding with `CR-77` trimmed; the entry total 300000: line 1 Dr cash 296000, line 2 Dr 112020106 4000, line 3 Cr receivables 300000; the sale's balance 0; `customer_balance` 300000 lower, no drift; the statement of account credits 300000; a receipt without a withholding keeps one debit and one credit; the audit event names the withholding and its certificate | api |
| TC-SAL-009-24 | What a withholding refuses (E2, E3, E5, E8, E14, E16) | An agent's sale and a non-agent's; the role first naming no account | With no role; for the non-agent; for a customer whose mark was just set through the API (pending approval); above 15 % of the sale's IVA; `amount` not less the withholding; a certificate before the sale; after the receipt; a withholding above the application; no certificate number; an unknown field inside; then exactly the cap | `422 SAL_SYSTEM_ACCOUNT_MISSING` (`VAT_WITHHELD_RECEIVED`); `422 SAL_VAT_WITHHOLDING_NOT_AGENT`; `422 SAL_VAT_WITHHOLDING_NOT_AGENT` with `status` `PENDIENTE_VALIDACION`; `422 SAL_VAT_WITHHOLDING_ABOVE_RATE` with `vat`, `rateBp`, `max` (at the cap plus 1 and at the whole IVA); `422 SAL_RECEIPT_UNAPPLIED` with `vatWithheld`; `400 OUT_OF_RANGE` (`min`), `OUT_OF_RANGE`, `OUT_OF_RANGE`, `REQUIRED`, `UNKNOWN_FIELD` on `applications[0].vatWithheld.*`; `201` | Nothing saved by the refusals | api |
| TC-SAL-009-25 | One live withholding per sale (E15) | An agent's sale of 300 000 with a receipt of 100 000 withholding 4000 | A receipt of 200 000 withholding 1000; the same without it | `409 SAL_VAT_WITHHOLDING_TAKEN` with `line`, `receiptId` and `receipt`; `201` | The sale's balance 0; no drift | api |
| TC-SAL-009-26 | The database keeps the withholding (A7) | An agent's sales; a live withholding on one; the role named | As the owner role: a receipt with an account and no withholding; an application withholding with no certificate; above its amount; the withholding's account not the role's, or none; a non-agent's; an agent not `ACTIVO` (stopped); the amount plus the withholding not the sum; the receipt's withholding not the applications'; a certificate before its sale or after the receipt; a second live withholding of a sale; above 15 % of the sale's IVA, half up, and at the whole IVA (exactly the cap passes; the security review of 2026-12-11); line 2 on another account; the entry's total without the withholding (a receipt written as the application writes it passes first) | Each refused at once or at commit | The refusing check's own text (`receipt_vat_withheld_account_ck`, `receipt_application_vat_certificate_ck`, `receipt_application_vat_withheld_ck`, `receipt_insert_check`, `receipt_applications_agree`, `sale_receipts_hold`, `receipt_entry_agrees`); the application role cannot update the new columns | api |
| TC-SAL-009-27 | The IVA withheld by an agent customer on screen (A6, E2, E16; slice 14f stage 4) | A customer of the spec's own, requested through the API by the sales assistant as an institutional credit customer marked an agent, validated by the sales reviewer and approved by the commercial manager; a credit sale of Q3,000.00 to it, certified | The treasurer opens the receipt from the sale (`&venta=`); a transfer to the paying bank; a withholding 1 cent above the cap; back to the suggestion; "Registrar cobro" without the certificate; its number and date; "Registrar cobro", confirm | The agent's notice; the line's withholding suggested at 15 % of the sale's IVA, the amount received the balance less it and the line the whole balance; "Hasta Q …" above the cap; "Escriba el número de la constancia."; "Aplicado" the total, "IVA retenido" the withholding, "Por aplicar" 0; the receipt's page with its amount, "IVA retenido por el cliente", the line's withholding with its certificate and the sale's balance 0 | The finance manager, not the recorder, voids the receipt and the sale in `finally`; the customer stays (never deleted) | e2e |
| TC-SAL-009-40 | A withholding after a refund and a return (E7, BR-SAL-050; V344 T-REF) | An agent's sale of 100 000 paid by cheque, a credit note of 99 000, its refund posted, the cheque returned | Cash receipts: 100 001 applied; 100 000 withholding 1 001; withholding 1 000 | `422 SAL_RECEIPT_ABOVE_BALANCE` with `balance` 100000; `400 OUT_OF_RANGE` on `applications[0].vatWithheld.amount` with `max` 1000; `201` | The sale's balance 0; no drift | api |
| TC-SAL-009-41 | A receipt on a voided sale that owes again (A9) | A collected sale voided, refunded, its cheque then returned | A receipt for its balance; one for part | `201` | Balance 0; the customer's balance and aging; no drift | api |
| TC-SAL-009-42 | Refused on a voided sale (A9) | As above, and a voided sale that owes nothing | A receipt on the second; above the balance; with IVA withheld; dated before the void or the return; as the owner, an application above what was refunded | `409 SAL_SALE_NOT_COLLECTABLE`; `422 SAL_RECEIPT_ABOVE_BALANCE`; `400` twice; refused by the database | Nothing saved | api |
