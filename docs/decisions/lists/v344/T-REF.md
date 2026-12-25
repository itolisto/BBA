# T-REF use-case lists (approved by the user, 2026-12-24)

**What T-REF delivers** (`track/ref-v344`, slice 1 of 0.344.0):
- no credit note on a consumer-final (CF) sale;
- a sale voided until the end of the following month;
- a refund document for credit sales already collected ("reembolso a cliente", `RCL`);
- the void of a collected credit sale.

**Register:** V344:Q3, Q3a to Q3g, R-74, R-74a, R-76, R-76b, R-79, R-86, R-91. **Conflicts:** #36, #65, #66, #67, #68.

**With the accountant** (`pending.md`, "V344"): the payable's account, refunding withheld IVA, the CF void term, SAT's term for a void in the following month.

Paths: `S` = `backend/modules/sales/src/main/kotlin/com/bbacore/sales`; migrations are cited by version.

## Ids

| Kind | Taken |
|---|---|
| Use cases | UC-SAL-060 to 069 (059 is the highest today; the gaps stay unused) |
| Rules | BR-SAL-050 to 053 (049 is the highest today) |
| Permissions | `customer_refund.read`, `.prepare`, `.approve`, `.void`; `receipt.confirm_cheque`; `sale.void_till` |
| Error codes | `SAL_HAS_REFUNDS`, `SAL_REFUND_STATUS_INVALID`, `SAL_REFUND_ABOVE_PAYABLE`, `SAL_REFUND_NOTE_PENDING`, `SAL_REFUND_CHEQUE_UNCONFIRMED` |
| Audit events | `customer_refund.prepare`, `.approve`, `.reject`, `.withdraw`, `.void`; `customer_refund_payable.transfer`; `receipt.confirm_cheque`, `receipt.unconfirm_cheque` |
| Approval subject | `CUSTOMER_REFUND`, one step, withdrawable (ADR-0017 amendment 28) |
| Numbering | `RCL` in `SERIES_TYPES` (`numbering/NumCodes.kt`) |
| System role | `CUSTOMER_REFUNDS_PAYABLE` |
| Ledger documents | `CUSTOMER_REFUND` (`EG`), `CUSTOMER_REFUND_TRANSFER` (`AJ`), origin `SALES` |
| Bank reference | `CUSTOMER_REFUND`: `CHEQUE`, `TRANSFERENCIA`; `SALE_NOTE`: `TRANSFERENCIA` |

---

## REF-A: The CF refusal, the void's deadline, the notes' bank reference

### Use cases

| UC | Change | Endpoint | Rules |
|---|---|---|---|
| UC-SAL-036 | E3 gains reason `FINAL_CONSUMER`; A3 needs no CF text (below) | `POST /sale-notes/credit` | BR-SAL-002, BR-CLI-007 |
| UC-SAL-038 | E5 gains the same reason, for notes pending at deploy | `POST /sale-notes/{id}/authorize` | BR-SAL-002 |
| UC-SAL-004 | E5: the new deadline; E7: a closed month refuses, unchanged | `POST /sales/{id}/void` | BR-SAL-001, BR-JRN-019 |
| UC-SAL-004 | The store supervisor voids with `sale.void_till`: only a cash sale to CF counted in a session still `ABIERTA`, checked again under the lock; any other answers `403` naming `sale.void` (V344:R-74a). A sale paid by card, in part or whole, or received at a bank stays with `sale.void` (provisional) | `POST /sales/{id}/void` | BR-APR-007, BR-POS-005 |
| UC-SAL-002 | `voidableUntil` follows the new deadline | `GET /sales/{id}` | BR-SAL-001 |
| UC-SAL-036, 038 to 041 | A `BANCO` refund claims its reference | as built | BR-TRE-018 |
| UC-REP-025 | The tray lists note refunds | as built | BR-TRE-025 |

### The CF refusal
- **Predicate.** `customer.finalConsumer` on the server and in the database, as the debit note does (`S/sal/SaleNoteService.kt:551`, V20261213960000:227). The web reads `receiver.idKind === 'CF'`. Both agree, because a CF sale's receiver is derived from that flag (`S/sal/SaleService.kt:338-341`).
- **Checks.** At the request, again at the authorisation, and in `sale_note_insert_check` (new notes only).
- **Existing notes.** A pending CF note can only be rejected or withdrawn. An authorised one stands, is certified and can be cancelled in its month.
- **Till refunds.** Cash refunds with a co-signature (BR-SAL-042) remain for identified customers only.
- **Advances.** An advance is never issued to CF (BR-SAL-033, `SaleService.kt:315`), so A3 loses no case.
- **Regularisation and debit notes** already refuse CF.
- **Web.** The till track owns every screen and text of the refusal (T-TILL, 4.4). T-REF does the server, the database and their tests. Until T-TILL's stage 3 merges, the screens still offer the note and show the server's refusal.
- **Tests.** The fixture `SalesCompany.cash()` sells to the CF by default (`SaleFixture.kt:355`). `SaleNoteRefundApiTest` is built on it, so TC-SAL-036-15 to 17, TC-SAL-038-21, 22 and TC-SAL-041-08 move to an identified customer; TC-SAL-036-03 (`SaleNoteApiTest.kt:80`) too. New cases: the CF refused at request, at authorisation and by the database.
- **No change:** the e2e specs (TC-SAL-036-18 sells to a named customer), `scripts/demo-data.py` (its note is on a credit sale) and the seeds.

### The deadline
- `SalesParameters.dteCancellationDeadline(saleDate, finalConsumer)`: the last day of the following month; for CF, of the sale's own month. Its KDoc is stale today ("month after") and is corrected.
- **A sale note does not share it:** `SaleNoteService.kt:1039` and `:1601` compute the note's own month end, which stays.
- **Callers:** `SaleService.kt:1060`, `SaleReads.kt:252`. Two conditions apply: the date, and the month of the entries open (`postings.checkVoid(keepDate = true)`, already built).
- **Books.** The entries reverse on the sale's date. The sales book shows the sale at 0 in its own month (`SalesBook.kt:206`), even if that book was already printed.
- **Stock.** Goods return on the day of the void (BR-INV-013) while the cost entry reverses in the sale's month, so stock and ledger differ at that month's end. For the accountant.
- **Aging.** An aging at a past date treats a voided sale as open until the day of the void (`ReceivablesService.kt:225-330`). At the sale's month end it will now show a sale the ledger has reversed. The dashboards' receivables at a past date use the same figure. Kept, as receipts already behave so; the accountant is told.
- **Month close.** Its weekly balance check compares the ledger with itself, never stock or receivables, so neither difference blocks a close.
- **Forced close.** A cancellation already pending is still reversed today (BR-SAL-013).
- **Asset sales.** E17 (a later depreciation run) becomes reachable in the following month.
- **Tests to move:** `SalesParametersTest`, `SaleVoidApiTest:89`, `SaleReadApiTest:201`, `ReconciliationDocumentsApiTest:434`, `ClosedMonthDocumentsApiTest:210`, `StoreCreditReturnApiTest:72`, `AssetSaleInvoiceApiTest:445`; TC-SAL-004-03, 16, 17.

### Own gaps
- **Bank reference.** A `BANCO` note claims its reference as `TRANSFERENCIA` at the request, after its own locks and before the number. It is released on rejection, withdrawal, void or the certifier's rejection.
- **Tray.** `TreasuryTray.kt` gains `SALE_NOTE_REFUND` (`EFECTIVO` and `BANCO`, read with `sale.read`).
- **Wording.** BR-CLI-005 names the notes and, from REF-B, the refund payable.

---

## REF-B: The refund owed and the refund document

### Entities (owner `sales`; `tenant_id`, RLS and an `ExportPart` on each)

**`sale_note`** gains `refund_payable_amount` (cents, 0 by default) and `refund_payable_account_id`, set at authorisation.

**`customer_refund_movement`** (append-only): what is owed on each sale.
- **Columns:** sale, customer, `kind`, signed `amount`, `account_id`, source document, `entry_id`, `event_date` (the day the receivables reports show it).
- **Kinds:** `NOTA`, `NOTA_ANULADA`, `TRASLADO`, `REEMBOLSO`, `REEMBOLSO_ANULADO`.
- The first movement fixes the account for that sale. Later movements and refunds use it, even if the role changes.

**`customer_refund`:**
- **Columns:** number, customer, sale, amount, `refund_date`, method `CHEQUE` or `TRANSFERENCIA`, bank account, reference, payable account, payee name as issued, round, entry, reasons, who and when, `version`.
- **Status:** `PENDIENTE` → `CONTABILIZADO`, `RECHAZADO` or `RETIRADO`; `CONTABILIZADO` → `ANULADO`.

### Use cases

| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-060 | List refunds | `GET /customer-refunds` | `customer_refund.read` | BR-SAL-051 |
| UC-SAL-061 | See a refund | `GET /customer-refunds/{id}` | `customer_refund.read` | BR-SAL-051 |
| UC-SAL-062 | List what is owed to customers | `GET /customer-refund-payables` | `customer_refund.read` | BR-SAL-050 |
| UC-SAL-063 | Prepare a refund | `POST /customer-refunds` | `.prepare`, `bank.read` | BR-SAL-050, 051, BR-TRE-018, BR-NUM-002 |
| UC-SAL-064 | Approve it | `POST /customer-refunds/{id}/approve` | `.approve` | BR-SAL-051, BR-APR-002, BR-JRN-004 |
| UC-SAL-065 | Reject it | `POST /customer-refunds/{id}/reject` | `.approve` | BR-APR-002 |
| UC-SAL-066 | Withdraw it | `POST /customer-refunds/{id}/withdraw` | `.prepare`, its preparer | BR-SAL-051 |
| UC-SAL-067 | Void it | `POST /customer-refunds/{id}/void` | `.void` | BR-SAL-051, BR-APR-007 |
| UC-SAL-068 | Confirm a receipt's cheque | `POST /receipts/{id}/confirm-cheque` | `receipt.confirm_cheque`, `bank.read` | BR-SAL-053 |
| UC-SAL-069 | Remove the confirmation | `POST /receipts/{id}/unconfirm-cheque` | the same | BR-SAL-053 |

**Revised:**

| UC | Change |
|---|---|
| UC-SAL-036, 038 | A paid or part-paid credit sale takes a note; the answer shows the split |
| UC-SAL-041 | Refused while a live refund stands on the sale |
| UC-SAL-010, 033 | `SAL_HAS_REFUNDS` with the refunds' numbers (033: the void of an abono applied to the sale) |
| UC-SAL-008 | Shows whether the cheque is confirmed, when and by whom |
| UC-SAL-011 | Never refused for a refund (V344:Q3g); its answer shows what the customer owes again |
| UC-SAL-009 | A receipt may apply to a voided sale that owes again, up to that balance |
| UC-SAL-012 | Puts back what the return took |
| UC-SAL-002, UC-SAL-025 (statement), UC-CLI-002 | Show the amount owed |
| UC-COA-007 | The new role |
| UC-REP-025 | Tray kind `CUSTOMER_REFUND` |

**Main error flows of UC-SAL-063:**
- `SAL_REFUND_ABOVE_PAYABLE`, with what is available;
- `SAL_REFUND_NOTE_PENDING`: a note of the sale waits for the certifier, whose answer could remove the payable;
- `SAL_REFUND_CHEQUE_UNCONFIRMED`, with the receipts whose cheque waits, when the amount depends on them;
- `TRE_REFERENCE_DUPLICATE`;
- an inactive or non-GTQ bank account.

UC-SAL-064 checks the amount, the cheques, the bank and the period again.

### Rules

| Rule | Says |
|---|---|
| **BR-SAL-050** (Draft) | What a credit note or a void takes from a credit sale lowers its open balance first; the rest is owed to the customer on `CUSTOMER_REFUNDS_PAYABLE`. Only money received is owed, never IVA withheld (provisional). If a receipt then falls, the amount owed falls first and the rest reopens the balance |
| **BR-SAL-051** (Draft) | A refund pays one sale's payable, whole or in part, by cheque or transfer from an active GTQ bank account. One person prepares it, another approves and posts it, and neither voids it. A pending refund reserves its amount. A void restores the payable |
| **BR-SAL-052** (Draft) | While a live refund (pending or posted) stands on a sale, no receipt applied to it is voided, no confirmation of its cheques removed, no abono on it voided and no note on it cancelled. A cheque's return, a fact of the bank, is always recorded |
| **BR-SAL-053** (Draft; V344:Q3f, Q3g) | A refund never counts money from a `CHEQUE` receipt until treasury confirms that the bank released its funds, with the date (from the receipt's date to today). The refund is dated on or after it. A match with the statement does not confirm it |

**Revised:**
- Sales and customers (all Draft): BR-SAL-001, 002, 009, 012, 020, 021, 022, 032, 038, 040, 042, 043, 044, BR-CLI-005.
- Others (Draft): BR-JRN-019, BR-TRE-018, 025, BR-COA-007, BR-APR-001, 007.
- BR-NUM-002 is Confirmed: it gains `RCL` under conflict #67, already decided.

### Design

**Amounts per sale.** T total (0 once voided), N credit notes, M money received, W IVA withheld, B abonos.
- Moved to the payable P = max(N + M + W + B − T, refunds posted). Still owed = P − refunds posted. Sale balance = T − N − M − W − B + P, never below 0.
- Refundable = max(N + confirmed M + W + B − T, 0) − live refunds, where confirmed M leaves out the cheques not yet confirmed.
- Cap on a note: N + W + B ≤ T. Beyond it: `SAL_SALE_NOTE_REFUND_NOT_ALLOWED`, `ABOVE_BALANCE`, with what is available. So the amount owed never exceeds the money received.

**Entries:**

| Event | Entry |
|---|---|
| Note authorised | Its own `VE`: debits as today; credits the receivable up to the open balance and the payable with the rest (either line absent at 0) |
| Receipt or abono voided, or cheque returned, with no live refund | Its own entry, plus a transfer `AJ`: payable to receivable, for what is no longer owed |
| Return voided, sale still live | The transfer back |
| Note cancelled, or rejected by the certifier | Its reversal, plus a transfer if the split changed since |
| Refund approved | `EG`: payable to the bank's ledger account |
| Refund voided | Its reversal (`Postings.voidFor`) |

Each transfer copies the receivable line's account and dimensions from the sale's entry. It is dated like the event's entry, with the same fallback to today when that month is closed.

**Example.** Sale of Q1,000, fully collected; note of Q300: Q300 owed. The cheque bounces before the refund: Q300 is no longer owed and the sale's balance is Q700.

**A bounce after the refund.** The same sale, the Q300 refunded, then the cheque bounces: P stays Q300, nothing is owed and the sale's balance is Q1,000. The return's own entry is enough, no transfer. A refund still pending stays pending but cannot be approved, only rejected or withdrawn. Voiding a posted refund afterwards moves what is no longer owed back to the receivable.

**The same on a voided sale.** Sale of Q1,000 collected, voided and refunded whole, then the cheque bounces: the voided sale owes Q1,000. A receipt may apply to it up to that balance. These read or accept only a sale `EMITIDA` today and must take it in (stage 6): `SaleCollections.kt:87`; `S/rec/ReceivablesService.kt:278`; `S/rec/CustomerStatementService.kt:179-184`; `S/rec/SaleCashFlowItems.kt:40` and `:97`; `S/rec/ReceiptService.kt:149` and `:347`; `reporting/rep/CashFlowProjection.kt:502`; and in the database `customer_balance_write`, `customer_balance_drift` (V20261214570000:235), `sale_receipts_hold`, `sale_guard`.

**Month end.** The note or void is dated as always and its payable stands at the close. The confirmation posts nothing. The refund, or the cheque's return and its transfer, is dated in the later month, so a closed month never changes.

**Balances.** Every reader keeps its form and adds one term, the sale's non-refund movements as a charge. The balance then never goes below 0. Readers:
- `S/sal/SaleCollections.kt:38` and `:95`, which feed `SaleService`, `SaleReads`, `ReceiptService`, `ReceiptReturns`, `CustomerNoteService`, `StoreCreditDue`, `StoreCreditPlanService` and `ContractSalesController`;
- `S/rec/SaleCashFlowItems.kt:82`, `S/rec/ReceivablesService.kt:271`, `reporting/rep/CashFlowProjection.kt:499`;
- `S/rec/CustomerStatementService.kt` (new kind `REFUND_TRANSFER`).

**Order of writes.** `customer_balance` refuses a negative, so a movement that raises it goes before the note's or sale's update, and one that lowers it goes after the receipt's.

**Locks.** The refund, the sale, the customer, the bank account, the reference, the number, then the posting.

**Cheques.** The user types the cheque number (1 to 20 digits), as in a supplier payment. No cheque register or cheque printing exists to reuse (`UseCase-PAY.md:16`), so neither is built. `sales` uses `treasury.api.BankAccounts` and `BankReferences`. A voided cheque keeps its number; a voided transfer frees its reference.

**Batch receipts (UC-SAL-010 A4).** Each receipt follows the same rule on its own; the batch stays `APLICADA`.

**Other places that list document types:** `S/sal/SaleReconciliation.kt` (`SalesBookItems`), `ledger/jrn/JournalModels.kt:34`, `ledger/api/Postings.kt`, `approval/api/Approvals.kt`, a new `ApprovalPlans`; in the web, the ledger's `detail-page.ts`, `plan-texts.ts`, the dashboards' `links.ts`, `statement-rules.ts` and the `es.json` labels.

**Cash flow.** Group 2110201 has no rubro in the demo map, so refunds show under "Sin clasificar" until the accountant maps the account.

**Screens.** "Reembolsos a clientes" under Ventas: a list, a "Por reembolsar" tab, the form and the page with its print. The sale page shows "Por devolver al cliente".

**Permissions (provisional):**

| Code | Profiles |
|---|---|
| `customer_refund.read` | ADMIN, TESORERIA, CONTADOR, FIN_GER, AUDITOR |
| `customer_refund.prepare` | ADMIN, TESORERIA |
| `customer_refund.approve` | ADMIN, FIN_GER |
| `customer_refund.void` | ADMIN, FIN_GER, CONTADOR (V344:Q3d) |
| `receipt.confirm_cheque` | ADMIN, TESORERIA (V344:Q3f) |
| `sale.void_till` | SUPERVISOR_TIENDA (V344:R-74a); ADMIN through "every code", which adds nothing to its `sale.void` |

---

## REF-C: The void of a collected credit sale

**UC-SAL-004 revised (BR-SAL-009, 012, 050):**
- **Allowed** when only money receipts apply. `SAL_HAS_COLLECTIONS` stays for a sale with an abono applied or a live receipt that withheld its IVA, with `reason` `ABONO` or `VAT_WITHHELD`: those are voided first. BR-SAL-001 already bars cancelling a DTE used in a withholding certificate.
- **Notes.** A sale with live notes is still refused (`SAL_HAS_NOTES`).
- **Order (BR-SAL-012).** The checks, including that the role has an account, come before the certifier. The payable is computed when the cancellation is accepted, under the sale's lock. If the certifier refuses, nothing was posted and the sale is certified again.
- **Entries.** The sale's entries reverse on the sale's date. Each live receipt gets a transfer, receivable to payable, on the later of the sale's and the receipt's dates, so the payable never precedes the money.
- **Receipts** stay posted and applied. Voiding one afterwards lowers the payable (refused once a refund is live); a cheque's return is always recorded. A cheque's return on a voided sale still cannot be voided (UC-SAL-012 E8, as built). No new receipt applies to a sale being voided, nor to a voided one unless it owes again after a bounce.
- **Customer balance and aging:** only the uncollected part leaves the balance. The statement shows the void's credit and the transfer's charge on the same day.
- **Associates' store credit** follows the same rule: the money is owed to the associate even if payroll paid it.
- **Cash (`CONTADO`) sales** void as today.
- **Web.** The confirmation says "Q {monto} cobrados quedarán por devolver al cliente."

---

## Database restatements

One registration migration, `reg_v344_codes`, restates the closed lists of V20261219000000 (`system_account_role_ck`, `journal_entry_origin_type_ck`, `journal_entry_document_ck`, `approval_round_subject_type_ck`, `approval_round_step_count_ck`, `approval_round_withdrawn_ck`, `bank_reference_document_kind_ck`, `approval_subject_steps`). It merges with stage 2 and registers every V344 code at once, those of stages 4 to 6 included: a merged migration is never amended.

| Function | Current text | Change | Stage |
|---|---|---|---|
| `sale_note_insert_check` | V20261213960000:206 | No credit note on a CF sale | 1 |
| `approval_step_guard`, `approval_round_withdrawn_check` | V20261219060700:710, :780 | The new subject | 5 |
| `journal_entry_line_account_guard` | V20261214570000:263 | The copied lines of the transfer and the refund | 4 |
| `customer_balance_write`, `customer_balance_drift` | V20261214570000:108, :224 | The movements | 4 |
| `sale_receipts_hold` | V20261214570000:55 | Net of the movements. Its status clause lets a voided sale hold receipts up to what was moved to the payable (stage 6) | 4, 6 |
| `sale_note_caps`, `sale_note_guard` | V20261213960100:13, :90 | The new cap; the split's columns | 4 |
| `sale_note_entry_agrees` | V20261213960000:365 | One or two credit lines | 4 |
| `receipt_guard`, `customer_note_guard` | V20261127140100:365, V20261213010000:119 | Refuse the void while a live refund stands, never a cheque's return; the confirmation's columns | 5 |
| `sale_guard` | V20261209001100:42 | Its receipt clause bars only a receipt that withheld IVA | 6 |
| `sale_note_applications_check` | V20261213010100:568 | Stops calling `sale_receipts_hold`. Void asked: no abono, note or withheld IVA applies. Void done: receipts equal the amount owed | 6 |

**New:** the guards of the two tables; a deferred check that the movements equal P and that posted refunds do not exceed it; the entry checks of the two new documents.

**Read and unchanged:** `receipt_check` and `receipt_applications_agree` (V20261213960000:808, :755), `receipt_return_guard` and `receipt_return_state_agrees` (V20261127140100:148, :199), `sale_note_holds` (debit notes only, V20261213960000:115), `sale_entry_agrees` (V20261212035600:226), `receipt_entry_agrees` (V20261213960000:855), `receipt_return_agrees` (V20261212035200:273), `cash_session_totals` (V20261213920100:476).

**Existing data.** No backfill: a `SALDO` note never exceeded the open balance, so nothing is owed on any sale today. Recorded sales and notes keep their entries. At deploy, a certified sale of last month becomes voidable if its month is open.

**Seeds.** `070_demo_system_accounts.sql` adds 211020114 "Reembolsos a clientes por pagar (provisional)" under 2110201 and names it for the role. The association's chart gets none.

## Stages

Each ends green on `scripts/verify.sh`.

| Stage | Content | Extra gate |
|---|---|---|
| 1 | CF refusal: server, database, tests, BR-CLI-005's wording; the supervisor's void at the till | db-reviewer, advisor |
| 2 | `reg_v344_codes`; `BANCO` notes claim their reference; tray lists note refunds | db-reviewer |
| 3 | The void's new deadline and its KDoc | advisor |
| 4 | Glossary terms ("reembolso a cliente", "por devolver al cliente"), role and account, payable, note on a paid credit sale, effects of receipts and returns, balance readers | db-reviewer, advisor |
| 5 | The cheque's confirmation; the refund document, its holds, screens, tray, demo step | db-reviewer, advisor, `--e2e` |
| 6 | Void of a collected credit sale, statement, screens, demo step | db-reviewer, advisor, `--e2e` |

Stages 4 and 5 are released together: stage 4 alone creates payables nobody can pay.

## Touches the serial core and other tracks
- **Serial:** the journal's constraints and line guard, `DocumentType`, system roles, approval checks, bank reference kinds, numbering. One track at a time holds `reg_v344_codes`.
- **The till track (parallel):** shares the note form, the CF text and `SaleFixture`. It owns the CF screens; T-REF its server refusal.
- **The notes slice (N-103, N-107 to N-110)** rebases on `SaleNoteService.requestCredit` and `decide`, `sale_note_insert_check`, `sale_note_caps`, `sale_note_entry_agrees`, and the sale page and note form. Its preview (N-108) must show the split; its annulment change (N-103) must respect the new cap.

## Conflicts
- **Settled by this track:** #36, #65, #66, #67 and the note half of #68. No new conflict found.
- **Left open:** the CF void term (#68).
- BR-JRN-019 says a sale "after its month" is undone only by a credit note; its text changes with #65.

## Reversed answers
- a-12 a, for the void of a sale (V344:R-76).
- Conflict #36 as accepted on 2026-12-12 (V344:Q3).
- 7b-2: a collected sale is not voided (V344:R-79).

## Cases left with no path
1. **A customer's cheque recorded as a `DEPOSITO`.** The system does not know it is a cheque: the refund does not wait for it and its return cannot be recorded (UC-SAL-011 takes only `CHEQUE`), as built.
2. **A CF return, error or discount after the sale's month.** No document corrects it.
3. **A partial CF return.** The whole sale is voided and invoiced again at today's date.
4. **A CF return at the till.** The supervisor voids it while its cash session is open (V344:R-74a); after that only `sale.void` (FIN_GER, ADMIN).
5. **A CF cash sale counted in a closed session.** The void does not change that session, and cash handed back today is in no session's figures (BR-POS-005).
6. **The part of a credit sale equal to IVA withheld.** No note can credit it while the withholding receipt stands.
7. **A collected sale with a live note from an earlier month.** The note can no longer be cancelled, so the sale cannot be voided; another note can still credit the rest.
8. **A CF sale received at a bank and matched in a closed reconciliation.** Its void is refused even within its month (UC-SAL-004 E16).
9. **A cheque's return recorded by mistake on a sale voided since.** The return cannot be voided (UC-SAL-012 E8).

## Taken provisionally
1. Withheld IVA is not refunded (accountant). A sale with withheld IVA or an abono applied is not voided until that receipt or abono is: this narrows R-79, which speaks of money collected.
2. If a receipt falls, the amount owed falls first.
3. A live refund also blocks cancelling a note, or voiding an abono, on the same sale.
4. No refund while a note of the sale waits for the certifier.
5. The void's transfer: one per receipt, on the later of the two dates.
6. The payable is not netted against the customer's other invoices; the form shows what they owe.
7. The refund does not depend on the customer's status.
8. `refund_date` is today or earlier, never before the payable.
9. The preparer may withdraw a pending refund.
10. `BANCO` notes recorded before are not entered in the reference registry.
11. The account 211020114 and the profiles above.
12. The person who authorised the note or voided the sale may prepare or approve its refund.
13. Whoever confirmed the cheque may prepare its refund, never approve it.
14. Cheques recorded before 0.344.0 start unconfirmed; they matter only when a refund depends on them.
15. A confirmation is removed only while no live refund depends on it.
16. `sale.void_till` covers only cash paid whole in cash; card, mixed and bank-received sales stay with finance.
17. A sale in a store-credit batch sent to RR.HH. is not voided until the batch's return is applied (stage 3's wider window reached it; UC-SAL-004 E21).
18. `sale.read` alone does not open the treasury tray: the note refunds show to whoever already opens it.

## What the user decided (2026-12-24)

- **Who voids a refund (V344:Q3d):** a third person, neither preparer nor approver; FIN_GER, ADMIN and CONTADOR hold `customer_refund.void`.
- **One sale per refund (V344:Q3e).**
- **CF voids at the store (V344:R-74a):** a new narrow permission for SUPERVISOR_TIENDA, only for a cash sale to CF counted in a cash session still open, never one they issued. It joins stage 1.

- **A sale with withheld IVA or an abono:** that receipt or abono is voided first (V344:R-79a; provisional 1 confirmed).
- **Who approves (V344:Q3h):** never the preparer or whoever confirmed the cheque; the note's authoriser and the sale's voider may (provisionals 12 and 13 confirmed).
- **The refund waits for the cheque (V344:Q3f)**, confirmed by treasury by hand.
- **A confirmed cheque that still bounces is recorded (V344:Q3g)** and the customer owes again.

## V344 parity notes
- V344 tracks payments per note; we track them per sale, and the sale page lists its notes and refunds.
- V344 lets one person record the refund (L27655-27656); ours needs two (BR-APR-002).
- V344 counts withheld IVA as collected (L28158); ours does not refund it.
- V344's refund screen also returns customer advances. Ours returns them by a credit note on the advance, as built.
- V344 dates the void's entry on the day of the void; ours on the sale's date (R-86).
