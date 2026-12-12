# UseCase-POS

## Module Overview

The point of sale's cash sessions (sesiones de caja). A cashier opens a session at a branch with a float (fondo inicial), Q0 by default (UC-POS-003). From then on every cash sale the cashier issues there in Caja, by card or (since slice 15b stage 3) mixed, and every cash receipt the cashier records there, is counted in that session (BR-POS-004); the expected cash is the float plus the live cash sales and cash receipts less the deposits (BR-POS-001). During the session the cashier deposits cash into one of the company's bank accounts against a deposit slip (UC-POS-004), which posts at once and lowers the expected cash (BR-POS-002); a deposit recorded by mistake is voided, while the session is open, by another person who reads every session (UC-POS-006). From 7d cash reaches a bank only through a session's deposit: a bank movement may no longer post against the cash account (BR-TRE-005 as revised by the user, 2026-11-26). At the end the cashier, or a supervisor for an orphaned session (BR-POS-008), counts the cash (arqueo) and closes the session (UC-POS-005): the difference, counted less expected, is frozen with the session's figures, and a shortage (faltante) or an overage (sobrante) posts at once against the new system account "Diferencias de caja", so the ledger's cash moves as the drawer did (BR-POS-006). Sessions are listed and read by who handles or audits the money (`cash.read`, UC-POS-001, UC-POS-002), and each cashier reads their own (`cash.operate`).

**Fix round of 2026-11-26** (the security review and the parity check of 7d; the user's decisions M1, M2, the orphaned sessions and the demo, and the user's calls L2..L6, P14, P15):

- **The float is not deposited** (M1 (a), BR-POS-002): a deposit takes at most the session's document cash, its live cash sales and cash receipts less its deposits; the float stays in the drawer (UC-POS-004 E3).
- **A large difference is reviewed** (M1 (b), BR-POS-007): each company has a cash-difference limit, Q100.00 until it sets one (UC-POS-008, UC-POS-009, `cash.configure`, `ADMIN` only). A close whose difference's absolute value is above it posts nothing: the session becomes `EN_REVISION` ("Pendiente de revisión") with its count frozen, and a second person holding `cash.read` and `cash.operate`, neither its cashier nor who counted it, confirms it (the difference posts, dated the count's date) or rejects it (the session reopens and is counted again) with a reason (UC-POS-007). A difference within the limit posts at once, as before.
- **An orphaned session** (BR-POS-008): a supervisor (`cash.read` and `cash.operate`) closes a session whose cashier is no longer an active user or no longer holds `cash.operate`, with the count, as the cashier would (UC-POS-005 A5); a large difference then needs a third person to review it.
- **The counted document's author holds `cash.operate`** (L1, BR-POS-004): UC-SAL-003 E18 and UC-SAL-009 E12 check it again on the server.
- **A pending cancellation holds the close** (L3, BR-POS-006): as a period's close is held (ADR-0018, amendment 1 (b)).
- **One system role per account** (M2, BR-COA-007, UC-COA-007 E7): so the two lines of a close's entry can never be one account.
- **The demo names "Diferencias de caja"**: a provisional company sub-account `613010108` "Diferencias de caja (provisional)" under `6130101` in both demo companies, pending a-32 (`db/seeds/README.md`).
- The deposit's entry links to its session (P14: UC-POS-001's filter `depositId`, read by UC-JRN-003's page); the list names the cashiers of the sessions for the cashier filter (P15: `cashiers`); a session's sales only for `sale.read` (L5, as its receipts for `receipt.read`); a cash sale's insert check names the `CASH` role's account (L6).

**Increment 10a-2** (designed 2026-11-27, the user's approved list; built 2026-11-27: backend 8f9ff40, web f98a692, security fixes 286a7a7): a deposit of a closed session that the bank credited to another of the company's bank accounts, with another amount or not at all, is corrected, never voided (UC-POS-010, BR-POS-009): `OTRA_CUENTA` moves it to the right bank account (`TB`), `FALTANTE` and `SOBRANTE` post the difference against "Diferencias de caja" (`EG`, `IN`), dated the correction day, optionally from the bank's statement line and matched with it at once (BR-TRE-015, BR-TRE-016); by a holder of `cash.read` and `cash.operate`, never the session's cashier. A correction is voided by another person (UC-POS-011, BR-APR-007). The session's close never changes. The session's page shows each deposit's corrections and what it still credits its bank account (UC-POS-002). Before 10a-2 such a deposit was corrected by a manual entry matched with it (UC-TRE-011 A3, now replaced).

**Slice 15b stage 1** (2026-12-10, answers c-42 and c-93 a, the user's D1 and D8 of 2026-12-10; BR-POS-010): a branch has cash terminals (cajas, UC-POS-012..014, managed with `cash.configure`); "Abrir caja" names a free active terminal of the branch (UC-POS-003), and a terminal holds at most one open session. A session whose close waits for review frees its terminal and its cashier's branch (D1), so with the client's Q0 limit a cashier's next shift is not stopped by the review; a rejection that would reopen it beside another open session on its terminal, or beside its cashier's other open session at the branch, is refused (UC-POS-007 E10). Sessions opened before have no terminal.

**Slice 14e** (2026-12-11, gap G-06; A3, a-46 a, c-85 a, c-86 a, c-87 c; BR-POS-015, BR-POS-016; the 14e list's "What the user decides" taken on its recommendation under the user's standing decision of 2026-12-11): a session's deposit made from 14e on debits "Depósitos en tránsito" (the role `CASH_IN_TRANSIT`, provisional 111020115) and waits `EN_TRANSITO` until treasury confirms it with the bank's own figures (UC-POS-021): from an unmatched credit line of a statement, matched in the same act, with any difference posted at once on 15b's roles and a shortage put on the cashier or borne by the company, or as never credited. Its void (UC-POS-022) puts it back in transit. "Depósitos en tránsito" lists them with their age (UC-POS-023), and the period close warns of them (BR-PER-008). Deposits made before keep their reconciliation and corrections (UC-POS-010, UC-POS-011); the transit account is closed to bank movements by its role (conflict #19, BR-TRE-005).

**When the certifier is down** (L2: the operational way out of a close held by a pending certification, no new use case): the close is refused while a counted sale is `PENDIENTE` or `ANULACION_PENDIENTE` (UC-POS-005 E5), so the cashier keeps the session open, keeps selling in it (the expected cash keeps counting the pending sales) and closes when the certification worker settles them. The worker retries on its schedule and raises the operations alert of ADR-0018 for a sale pending more than 24 hours; operations (who handles that alert) then restores the certifier or, for a rejection, the system voids the sale and it drops out of the expected cash (BR-POS-005). A cashier whose shift ends hands the drawer to nobody: the session stays open overnight under its own count, and the cashier closes it the next day once the sale is settled (the close's date is then the next day's). Nobody forces a close past a pending sale: the reasons are UC-POS-005's ("Why the hold").

Backend module `sales` (`backend/CLAUDE.md`, "Modules": the prefix POS is a sub-package of `sales`), package `com.bbacore.sales.pos`; no new module edge (`sales` already depends on `ledger`, `org`, `numbering`, `treasury` and `partners`). Web area `sales`: "Caja" `/ventas/caja` (the cashier's own open session and its actions), "Sesiones de caja" `/ventas/caja/sesiones` (the list), `/ventas/caja/{id}` (a session's page, with "Registrar depósito" and "Cerrar caja / arqueo"), and the counter "Punto de venta" `/ventas/punto-de-venta` (below).

Written 2026-11-26 (roadmap increment 7d). The user approved the list and decided on 2026-11-26: module `sales`, package `sales.pos`, web area `sales`, prefix UC-POS; one engine (c-10 (a), 2026-11-25): a configurable float, Q0 by default, deposits subtracted; one open session per cashier and branch; the deposit posts at once (Dr the bank account's ledger account, Cr the cash account) and treasury reconciles it later (UC-TRE-011, built with increment 10a); a non-zero difference posts to a new system role "Diferencias de caja", refused while the company names no account for it; all cash a customer hands over in Caja goes through a session; the counter is a fast screen over UC-SAL-003 with the forms EFECTIVO, TARJETA (to the card receivable system role's account) and TRANSFERENCIA; the new codes `cash.read` and `cash.operate` and the new seeded profile `CAJERO`. The user's answers of 2026-11-26 ("all recommended"): `TESORERIA` gains `cash.operate`; a deposit is voided while its session is open (UC-POS-006); a bank movement may no longer use the cash account (BR-TRE-005); the accountant's question is a-32.

**The counter, "Punto de venta"** (`/ventas/punto-de-venta`, menu "Ventas" for `sale.create` with `cash.operate`). A screen over UC-SAL-003, with no endpoint of its own (UC-SAL-003 A11):

- The header shows the cashier's open session at the branch (its number, the branch, "Efectivo esperado") with a link to its page; with none, "Abrir caja" (UC-POS-003) and nothing else. With open sessions at several branches, "Sucursal" chooses among them; the sale's branch is always the session's.
- The customer: "Consumidor Final" by default; "Buscar cliente" by code, NIT or name among the `ACTIVO` customers (UC-CLI-001). The condition is always Contado: credit sales are issued on "Nueva factura" (UC-SAL-003), and employee credit at the counter is not written yet.
- The ticket: "Buscar producto" by code or name among the active products (UC-INV-001), with "Cantidad" (1 by default); a product is added as it is chosen (no separate "Agregar"), and Enter adds the product whose code is exactly the text typed (a barcode reader's code), else the only match, else says "Hay varios productos…" and keeps the list; a product added again adds to its line's quantity, re-priced at the tier of the summed quantity (BR-INV-006, the prototype's `addIndex38`); the lines show Producto, Cant., Precio, Importe and "Quitar"; "Limpiar ticket"; the total (IVA incluido) and the number of products.
- "Cobrar" opens the payment: "Efectivo" (the default), "Tarjeta", "Mixto" (since slice 15b stage 3: "Efectivo (Q)" typed, the card part shown as the rest, UC-SAL-003 A15) and "Transferencia" only for a user with `bank.read`; "Tarjeta", "Mixto" and "Transferencia" ask the payment's reference (BR-POS-011). For Efectivo, "Efectivo recibido" and "Vuelto" (the change, never below 0); the page refuses to send while the cash received is below the total. Then "Emitir factura", which sends UC-SAL-003 with the branch, the dimensions proposed as on "Nueva factura" (the customer's defaults, else the sales account's), `receivedIn` and `cashTendered`.
- After the answer: "Se emitió la factura {VTA}: {estado FEL}." with the change to give, and a new empty ticket. A rejected or pending sale shows UC-SAL-003's notice (A1, A2). A refusal shows its code's message and keeps the ticket.
- A barcode reader types the product's code and Enter into "Buscar producto"; products have no barcode field yet (not written yet, below).

**Not written yet**, with where each belongs:

- Voiding a deposit counted in its session's close: not offered; it is corrected (UC-POS-010, built with increment 10a-2). A deposit made after the close is voidable while it has no live correction (UC-POS-006 A3, E11). While the session is open it is UC-POS-006 (the user's decision, 2026-11-26).
- A review of a correction above the company's cash-difference limit (BR-POS-007): not planned (the user's decision of 2026-11-27): the correction is already a second person's act, audited CRITICAL and voidable by a third.
- Card settlement (the card processor paying the card receivable into a bank account, its commission) and the reconciliation of the deposits: built with increment 10a (`UseCase-TRE.md`, UC-TRE-011, UC-TRE-015). A deposit's stored state stays `PENDIENTE_CONCILIACION`; whether the reconciliation matched it is read through `treasury.api.BankReconciliations` and shown beside it on the session's page (BR-POS-002 as revised; UC-POS-002's web, built with 10a on 2026-11-27).
- Sales in US dollars at the counter: increment 10 (foreign currency).
- A receipt printer's ticket and the session's printed close (the prototype has none); the DTE's PDF comes with the real certifier (UC-INT).
- Employee credit at the counter (the prototype's "Crédito empleado", L10947-10954, its fingerprint "Huella" L10874): not planned; employee credit waits for payroll (UC-PRL).
- Biometrics (the prototype's fingerprint, a demo text): not planned.
- A product's barcode as its own field: a later change of the product master (inventory), not planned yet; until then the counter searches by code.
- Card receipts (a customer paying an invoice by card): not in 7d; a receipt is cash or a bank form (BR-SAL-018).
- A supervisor's deposit from an orphaned session: not offered (BR-POS-008); the supervisor counts the cash at the close.
- Per-branch cash accounts: every session posts to the `CASH` role's one account (BR-COA-007).
- Petty cash (caja chica): not planned.

**Open question for the accountant, a-32** (on the answer page, published by the user): a shortage at the close posts as a loss on the "Diferencias de caja" account (BR-POS-006). Should a shortage instead be a receivable from the cashier responsible (an employee receivable, deducted later from their pay), and an overage stay as other income? And which account of the V41 chart should the company name for "Diferencias de caja" (the chart has none; it would be a company sub-account, UC-COA-005), under which group?

## Entities

| Table | Scope | Holds |
|---|---|---|
| `cash_session` | tenant, RLS (owner `sales`) | `number` (`CAJ-YYYY-NNNNNN`, BR-NUM-002, the year of `opening_date`, unique per tenant, never changes), `branch_id` (a composite foreign key to the branch), `cashier_id` (the user who opened it, equal to `created_by` by a check), `opening_date` (the business date, Guatemala, of the opening), `opened_at` (from the application's clock), `opening_float` (cents, 0 to 100 000 000), `status` (`ABIERTA`, `EN_REVISION`, `CERRADA`; `EN_REVISION` since the fix round, BR-POS-007), and, set exactly at the close (the count, kept while `EN_REVISION`): `cash_sales`, `cash_receipts`, `card_sales`, `deposits` (cents, the session's totals then), `expected_cash` (`opening_float + cash_sales + cash_receipts - deposits`, by a check; may be below 0, BR-POS-005), `counted_cash` (cents, 0 to 100 000 000 000), `difference` (`counted_cash - expected_cash`, by a check), `close_notes` (1 to 500; required when `difference <> 0`), `closed_at` (the count's time), `closed_by` (who counted: the cashier, or a supervisor while the cashier is orphaned, BR-POS-008; the guard checks it), `close_date` (the business date of the count), `close_cost_center_id`, `close_business_line_id`, `close_project_id` (nullable, the dimensions the close named for its entry), `close_entry_id` (a composite foreign key to `journal_entry`, unique; set exactly when `CERRADA` with `difference <> 0`), `reviewed_by`, `reviewed_at`, `review_reason` (1 to 500; set exactly when a review confirmed the close, UC-POS-007; the reviewer is neither `cashier_id` nor `closed_by`); standard columns |
| `cash_deposit` | tenant, RLS (owner `sales`) | `cash_session_id` (a composite foreign key to `cash_session`), `bank_account_id` (a composite foreign key to `bank_account`), `debit_account_id` (the bank account's ledger account) and `credit_account_id` (the `CASH` role's account), both read at the deposit (composite foreign keys to `account`), `deposit_date` (the business date of the deposit), `amount` (cents, 1 to 1 000 000 000 000), `slip_reference` (1 to 30 of `[A-Za-z0-9-/ ]`, trimmed), `status` (`PENDIENTE_CONCILIACION`, `ANULADO`; the reconciliation's state is read through `treasury.api.BankReconciliations` since 10a, not stored), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by` (set exactly when `ANULADO`; UC-POS-006); standard columns. No delete grant; the only update is its void |
| `cash_setting` | tenant, RLS (owner `sales`); fix round 2026-11-26 | One row per company at most, created by its first change (UC-POS-009): `difference_limit` (cents, 0 to 100 000 000 000; the absolute difference above which a close waits for review, BR-POS-007); standard columns. No row means the limit Q100.00 (10 000 cents) and `version` 0, for every company, also one created after the seeds (the precedent of `system_account`, UC-COA-006). No delete grant |

Columns this increment adds to the sales' own tables (`sales`, so no other module writes them):

- `sale.received_in` (`CASH`, `CARD`, `BANK_ACCOUNT`; set exactly on `CONTADO`; the migration fills it on the sales already issued: `BANK_ACCOUNT` where `bank_account_id` is set, else `CASH`), `sale.cash_session_id` (a composite foreign key to `cash_session`; nullable), `sale.cash_tendered` (cents, nullable; only with `CASH`, at least `total`).
- `receipt.cash_session_id` (a composite foreign key to `cash_session`; nullable).

What it reads and writes in other modules, through their `api` only:

- **`ledger.api.Postings`** (ADR-0016): `post` the deposit's entry (type `IN`, origin `SALES`, document `CASH_DEPOSIT`, purpose `MAIN`) and the close's (type `IN` for an overage or `EG` for a shortage, origin `SALES`, document `CASH_SESSION`, purpose `MAIN`); `voidFor(CASH_DEPOSIT, id)` the deposit's reversal (UC-POS-006; the close's entry is never voided); `states` for the numbers and states in the answers; `refuseVoidByAuthor` (BR-APR-007). The ledger's migration `jrn_cash_types` widens `journal_entry_origin_type_ck` (origin `SALES` posts `VE`, `IN` or `EG`) and `journal_entry_document_ck` (`SALES` with `IN` names a `RECEIPT`, a `CASH_DEPOSIT` or a `CASH_SESSION`; with `EG` only a `CASH_SESSION`), and adds `CASH_DEPOSIT` and `CASH_SESSION` to the `ledger.api` enums. **Why these types:** BR-NUM-001 gives an entry the type of what the money did, and treasury's precedent (BR-TRE-006) posts a deposit into a bank account as `IN` and money out as `EG`, one document type posting two types (`BANK_MOVEMENT`); the prototype's catalogue (`LEDGER_DOCS` L2773-2792) has `AJ` "Ajuste", which here was the reversal until slice 12e and is now a manual adjustment, the reversal being `RV` (BR-NUM-001), and `CI` "Cierre", the fiscal year's close, neither a cash count. So no new type and no new series. **Why origin `SALES`:** the origin names the module that posts (`PURCHASING` posts `CO` and `EG`). Neither document copies another entry's lines: the exemptions of BR-JRN-015 and BR-JRN-016 stay the supplier payment's and the receipt's only, and every line of these entries passes every check of UC-JRN-001.
- **`ledger.api.SystemAccounts`**: `accountFor(CASH)` for a deposit and a close with a difference, `accountFor(CASH_DIFFERENCE)` for a close with a difference; for a counter sale by card, UC-SAL-003 reads `accountFor(CARD_RECEIVABLES)`. The two roles are new (BR-COA-007, UC-COA-006): the ledger's migration `coa_cash_roles` widens `system_account_role_ck`, and `SystemRole` gains them after `COST_OF_SALES`, before `ISR_WITHHELD`.
- **`treasury.api.BankAccounts`**: `find` for the server's list of bank accounts a deposit may name (active, GTQ) and for the deposit's account; on its first movement `markUsed(id, ledgerAccountId, actor)` under `FOR NO KEY UPDATE` sets `has_movements` only while the account is active and on that ledger account, else `find(ids, forShare = true)` and the check that it is still active and on the same ledger account (BR-TRE-008, as a receipt does).
- **`org.api.Dimensions`**: the branch at the opening, `FOR SHARE`, active; the close's cost centre, business line and project, active.
- **`numbering.api.NumberSequences`**: `next("CAJ", year)`; `CAJ` is already in `SERIES_TYPES` (BR-NUM-002; the prototype's `correlativo('CAJA', 'CAJ')`, L1194).
- **`audit.api.AuditWriter`** and `ActorDirectory` (the cashier's and the closer's names).

**The expected cash** (BR-POS-001) of an open session is computed, never stored: the float, plus the totals of its sales with `received_in = 'CASH'` and `status = 'EMITIDA'` (any FEL state) and, since slice 15b stage 3, the cash parts (`cash_amount`) of its `MIXED` ones, plus the amounts of its receipts `CONTABILIZADO`, minus the amounts of its deposits not `ANULADO`; the card total is its sales with `received_in = 'CARD'` and `status = 'EMITIDA'` plus the card parts (`card_amount`) of its `MIXED` ones (BR-POS-012). It is read under the session's lock, which every writer of a counted document takes (below), through the partial indexes below. **Why not a stored counter** (`db/CLAUDE.md`, "Counters"): it is an exact figure the deposit, its void and the close decide on, and it is exact under the lock; a counter on the session row would make each sale of the cashier write that row and so serialise the cashier's sales with each other and with every void, for a sum of at most a few hundred rows of one shift. It is the stance of a sale's balance (BR-SAL-017, computed under the sale's lock). The close freezes it.

**Triggers and checks** (the database keeps the invariants; TC-POS-005-12 and TC-POS-004-09 break each one as the owner role). All in the sales migration `pos_cash_session`, but the ledger's.

- **Status guard** on `cash_session`: an insert is `ABIERTA` at version 1 with none of the close's columns, `cashier_id = created_by`; the changes are `ABIERTA` → `CERRADA` (a close within the limit) and `ABIERTA` → `EN_REVISION` (a close above it), with every close column set as the statement says and `closed_by` the cashier unless the cashier is orphaned (BR-POS-008: an inactive user or one whose profile lacks `cash.operate`, read from `app_user` and `profile_permission`), `EN_REVISION` → `CERRADA` (a confirmation: only the entry and the review's columns), `EN_REVISION` → `ABIERTA` (a rejection: every close column back to `NULL`), and the standard columns; the limit (the company's `cash_setting`, 10 000 without a row) is compared with the absolute difference on leaving `ABIERTA`; a close is written by who counted (`updated_by = closed_by`) and a review by neither the cashier nor who counted, a confirmation naming its writer as reviewer (db-reviewer 2026-11-26, W1 and I1); `CERRADA` is terminal; every other column is frozen. No delete grant. Unique `(tenant_id, cashier_id, branch_id) WHERE status = 'ABIERTA'` (one open session per cashier and branch, BR-POS-001; widened to `EN_REVISION` in the fix round and back to `ABIERTA` alone with slice 15b, D1). Since slice 15b an insert names an active terminal of its branch ("Cash terminals" below).
- **The close agrees with its documents** (`BEFORE UPDATE` leaving `ABIERTA`, to `CERRADA` or to `EN_REVISION`; a confirmation keeps the frozen figures): `cash_sales`, `cash_receipts`, `card_sales` and `deposits` equal the sums of the session's live documents and deposits at that moment (`cash_session_totals(id)`), so the close cannot freeze figures of its own choosing.
- **The session and its close entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `cash_session` and a sales-owned one on `journal_entry` (`journal_entry_cash_session_tg`, `AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = 'CASH_SESSION')`), both calling `cash_session_entry_agrees`: `close_entry_id` is set exactly when `difference <> 0` and names a `POSTED` entry that names the session back, of type `EG` when the difference is below 0 and `IN` above, dated `close_date`, of two lines of the difference's absolute value: line 1 on the `CASH` role's account then (credit for `EG`, debit for `IN`), line 2 on the `CASH_DIFFERENCE` role's account, both with the session's branch and the close's three dimensions. No entry names a session that does not name it back; so the entry cannot be voided from the journal (BR-JRN-014).
- **The deposit's status guard** (UC-POS-006): an insert is `PENDIENTE_CONCILIACION` at version 1; the only change is to `ANULADO`, with `void_reason`, `voided_at` and `voided_by`, only while its session is `ABIERTA`, `voided_by` never `created_by` (BR-APR-007); `ANULADO` is terminal; every other column frozen.
- **The deposit and its entry agree**: a deferred constraint trigger on `cash_deposit` and a sales-owned one on `journal_entry` (`journal_entry_cash_deposit_tg`, `WHEN (NEW.document_type = 'CASH_DEPOSIT')`), both calling `cash_deposit_entry_agrees`: a `PENDIENTE_CONCILIACION` deposit names a `POSTED` entry and an `ANULADO` one a `VOIDED` entry of type `IN` naming it back, dated `deposit_date`, of the amount, its reference the slip reference, line 1 the debit on `debit_account_id` (the bank account's ledger account) and line 2 the credit on `credit_account_id`, both with the session's branch and no other dimension; its bank account has `has_movements` and still names `debit_account_id` (BR-TRE-008).
- **A deposit fits the drawer** (`BEFORE INSERT` on `cash_deposit`, locking the session `FOR NO KEY UPDATE`): the session is `ABIERTA`, the deposit's `created_by` is its cashier, and the amount is not above the session's document cash, `cash_session_totals(id)`'s cash sales and cash receipts less its deposits, without the float (BR-POS-002, fix round 2026-11-26). `credit_account_id` is the account the `CASH` role names at that moment.
- **A counted document belongs to an open session of its author** (`BEFORE INSERT` on `sale` and on `receipt`, replacing `receipt_insert_check` with the session's clause added): a sale with `received_in` `CASH` or `CARD` has `cash_session_id`, and only such a sale has one; a receipt has one exactly when its form is `EFECTIVO`; the session is `ABIERTA`, read `FOR SHARE`, its cashier is the document's `created_by`, and for a sale its branch is the sale's (BR-POS-004). Checked on insert only: the sales and receipts issued before 7d have none. A card sale's `debit_account_id` is the account the `CARD_RECEIVABLES` role names at that moment (the clause beside the cash one, BR-POS-003), and, since the fix round (L6), a cash sale's the account the `CASH` role names.
- `db/CLAUDE.md` lists the two new halves of the document pattern on `journal_entry` (the tenth and the eleventh triggers on a lower module's table), with the build.
- **The reviewer** (fix round, BR-POS-007): a check keeps `reviewed_by` apart from `cashier_id` and from `closed_by`.
- **The limit** on `cash_setting`: a status-free guard (insert at version 1, the version one higher on each change, `tenant_id` and `id` frozen); one row per company (unique `tenant_id`).

**Lock order** (the same for every writer; it extends the sales' and the receipts' orders, `UseCase-SAL.md`, "Entities"):
- Since slice 15d stage 4 a credit note refunded in cash (UC-SAL-036 A1) takes, after the sale and the customer `FOR NO KEY UPDATE` (the customer before the session, as a sale issued in Caja does), the requester's open session `FOR SHARE`; its void by the certifier's answer takes the session `FOR NO KEY UPDATE` after the customer, so a close counting the refund waits for it. The expected cash is `openingFloat + cashSales + cashReceipts + shortageRepayments - noteRefunds - deposits` (`cash_session_totals.note_refunds`, the live cash notes `AUTORIZADA` of the session; frozen at the close like the repayments, BR-POS-001).

- Open (UC-POS-003): the branch `FOR SHARE` → the `CAJ` counter → the insert (the unique open index refuses a second open of the same cashier and branch, also when two run at once). Since slice 15b the terminal and an advisory lock come between the branch and the counter ("Cash terminals", "Lock order").
- Deposit (UC-POS-004): the session `FOR NO KEY UPDATE` → its expected cash read → the bank account (`markUsed`, `FOR NO KEY UPDATE`, on its first movement, else `FOR SHARE`) → `Postings.post` (the accounts and the branch shared, the period shared, the `IN` counter) → the insert.
- A deposit's void (UC-POS-006): the session `FOR NO KEY UPDATE` → the deposit `FOR NO KEY UPDATE` → `Postings.voidFor` (the period shared, the `RV` counter, the entry).
- Close (UC-POS-005): the session `FOR NO KEY UPDATE` → its documents read (statuses, totals, the count pending certification or cancellation) → the company's `cash_setting` row `FOR SHARE` (when it has one) → with a difference within the limit, `Postings.post` (the accounts and dimensions shared, the period shared, the `IN` or `EG` counter); above it, `Postings.checkPeriod` (the period of today shared: a period close waits, then sees the session in review) → the update.
- A review (UC-POS-007): the session `FOR NO KEY UPDATE` → a confirmation's `Postings.post` (as a close's) → the update.
- The limit's change (UC-POS-009): the company's `cash_setting` row `FOR UPDATE` (or its insert) and nothing else.
- A period's close (UC-PER-003): the period `FOR UPDATE` → `PeriodHolds` (the sales module's sessions in review read plainly): a close to `EN_REVISION` holds the period shared, so one of them waits for the other.
- A counted sale's issue (UC-SAL-003): the customer `FOR SHARE` → the branch and dimensions `FOR SHARE` → **the issuer's open session at the branch `FOR SHARE`** → the `VTA` counter → `Postings.post` → `StockEntries.saleOut` → the inserts.
- A counted sale's reversal (its void's step 6, or a rejection, by the request or the worker): the sale → **its session `FOR SHARE`** → `Postings.voidFor` → `StockEntries.saleReturn` (a counted sale is `CONTADO`, so no customer is locked).
- A cash receipt (UC-SAL-009): the sales named → the customer → **the recorder's open session at the branch `FOR SHARE`** → the `REC` counter → `Postings.post`.
- A cash receipt's void (UC-SAL-010): the receipt → its sales → the customer → **its session `FOR SHARE`** → `Postings.voidFor`.
- **Why there is no cycle:** the only writers that take the session `FOR NO KEY UPDATE` (the deposit, its void and the close) take nothing a `FOR SHARE` holder took before the session: no sale, receipt, customer or product, and the accounts, dimensions and period only `FOR SHARE`, which never wait for each other. Every holder of the session takes the counters and the bank account after it, and no writer holding a counter or a bank account waits for a session. Two `FOR SHARE` holders never wait for each other, so a cashier's sales in two tabs do not queue. **Why the session `FOR SHARE` by the documents:** a close or a deposit then waits for every counted document in flight and sees each one committed or not, so its figures are exact; and a document finds the session still `ABIERTA` or refuses (E18 of UC-SAL-003). A void's first transaction (UC-SAL-004 step 4, the cancellation request: `CERTIFICADO` → `ANULACION_PENDIENTE`) takes no session lock: since L3 a close reads it as a hold, and one committed after the close's read is a void requested after the close, with the same outcome as one requested a moment later (BR-POS-005).
- **Why the session after the customer and the dimensions** in an issue: the partners' rule (`UseCase-SAL.md`, "Entities") keeps the customer first, and the session is checked before any number is taken, so a refusal takes none.

**Indexes** (all start with `tenant_id`, ADR-0004), named by the query they serve; EXPLAIN evidence with the migration `pos_cash_session`:

- `cash_session_number_key (tenant_id, number)` unique: the `number` sort.
- `cash_session_opened_idx (tenant_id, opened_at, id)`: the default sort and the date range.
- `cash_session_cashier_idx (tenant_id, cashier_id, opened_at, id)`: a cashier's own sessions (UC-POS-001 for `cash.operate`, `mine`) and the filter.
- `cash_session_branch_idx (tenant_id, branch_id, opened_at, id)`: the branch filter and its foreign key.
- `cash_session_open_key (tenant_id, cashier_id, branch_id) WHERE status = 'ABIERTA'` unique (widened to `EN_REVISION` in the fix round, back to `ABIERTA` alone with slice 15b, D1): BR-POS-001, and the lookup of the issuer's open session by UC-SAL-003 and UC-SAL-009.
- `cash_session_review_idx (tenant_id, close_date) WHERE status = 'EN_REVISION'` (fix round): the period close's hold (`CashSessionPeriodHolds`; 0.02 ms, index only). **Counts:** the hold's count is computed, not stored (`db/CLAUDE.md`, "Counters" rule 1 would store a decision figure): it counts a handful of rows of a partial index under the period's lock, as the sales' hold does, and a stored counter would make every close and review write a counter row.
- `cash_setting_tenant_key (tenant_id)` unique: the company's one row (UC-POS-008, UC-POS-009, the close).
- `cash_session_close_entry_key (tenant_id, close_entry_id) WHERE close_entry_id IS NOT NULL` unique; partial indexes for the foreign keys of the close's three dimensions.
- `cash_session_opening_date_idx (tenant_id, opening_date, id)` (added with the build, db-reviewer 2026-11-26: `from` and `to` filter the opening date, which `cash_session_opened_idx` does not hold).
- On `sale`: `sale_cash_session_idx (tenant_id, cash_session_id, created_at, id) WHERE cash_session_id IS NOT NULL INCLUDE (received_in, status, fel_status, total)`: the session's figures and its list of sales (UC-POS-002) and the foreign key.
- On `sale`, since slice 15b stage 3: `sale_mixed_session_idx (tenant_id, cash_session_id) INCLUDE (status, cash_amount, card_amount) WHERE received_in = 'MIXED'`: a session's mixed parts in its figures (`cash_session_totals`, BR-POS-012), so its other sums stay index-only on `sale_cash_session_idx`.
- On `receipt`: `receipt_cash_session_idx (tenant_id, cash_session_id, created_at, id) WHERE cash_session_id IS NOT NULL INCLUDE (status, amount)`: the same for its receipts.
- `cash_deposit_session_idx (tenant_id, cash_session_id, created_at, id) INCLUDE (amount, status)`: the session's deposits and the foreign key; `cash_deposit_entry_key (tenant_id, entry_id)` unique; `cash_deposit_bank_account_idx (tenant_id, bank_account_id)` and the indexes of the two account foreign keys.

### Deposit corrections (increment 10a-2, designed and built 2026-11-27)

| Table | Scope | Holds |
|---|---|---|
| `cash_deposit_correction` | tenant, RLS (owner `sales`, package `sales.pos`) | `cash_deposit_id` (a composite foreign key to `cash_deposit`), `cash_session_id` (the deposit's, by the guard), `kind` (`OTRA_CUENTA`, `FALTANTE`, `SOBRANTE`), `amount` (cents, 1 to 1 000 000 000 000), `target_bank_account_id` (a composite foreign key to `bank_account`; set exactly for `OTRA_CUENTA`, never the deposit's), `debit_account_id` and `credit_account_id` (composite foreign keys to `account`, read at the record: for `OTRA_CUENTA` the other bank account's ledger account and the deposit's `debit_account_id`; for `FALTANTE` the `CASH_DIFFERENCE` role's account and the deposit's `debit_account_id`; for `SOBRANTE` the reverse), `correction_date` (today in Guatemala, or a date in the window of its line), `reason` (1 to 500), `cost_center_id`, `business_line_id`, `project_id` (nullable, the dimensions it names), `statement_line_id` (nullable, a composite foreign key to `bank_statement_line`: the line it was recorded from, frozen), `status` (`REGISTRADA`, `ANULADA`), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by`; standard columns. No delete grant; the only update is its void |

What the corrections read and write in other modules, through their `api` only (no new module edge):

- **`ledger.api.Postings`**: `post` the correction's entry (type `TB`, `EG` or `IN` by the kind, origin `SALES`, document `CASH_DEPOSIT_CORRECTION`, purpose `MAIN`); `voidFor(CASH_DEPOSIT_CORRECTION, id)` its reversal; `states`; `refuseVoidByAuthor`. The ledger's migration `V20261127120200__jrn_deposit_correction_type` adds `CASH_DEPOSIT_CORRECTION` to `DocumentType` and to `journal_entry_document_ck`, and lets origin `SALES` post `TB` (`journal_entry_origin_type_ck`; `TB` is already a type and a series, treasury's). The correction copies no other entry's lines, so no exemption comes with it.
- **`ledger.api.SystemAccounts`**: `accountFor(CASH_DIFFERENCE)` for a shortage or an overage.
- **`treasury.api.BankAccounts`**: the deposit's bank account `FOR SHARE`; the other bank account of an `OTRA_CUENTA` through `find` and `markUsed` on its first movement, else `FOR SHARE` (BR-TRE-008).
- **`treasury.api.StatementPostings`** (new with 10a-2, `UseCase-TRE.md`, "What 10a-2 asks of treasury"): `lockLine` and `claimAndMatch` for a correction recorded from a line, `release` at its void; `treasury.api.BankReconciliations.matches` for each correction's `reconciliation`; `sales` answers `treasury.api.BookItemDetails` for the document `CASH_DEPOSIT_CORRECTION` (the deposit's slip reference, no party).
- **`audit.api.AuditWriter`**.

**What a deposit still credits** (`credited`, BR-POS-009): its amount, less the amounts of its `REGISTRADA` corrections of kind `OTRA_CUENTA` and `FALTANTE`, plus those of kind `SOBRANTE`; computed under the deposit's lock, never stored (a deposit has a handful of corrections at most, read through `cash_deposit_correction_deposit_idx`); the deposit's row is never written by a correction.

**Triggers and checks** (in the sales migration `V20261127120300__pos_deposit_correction`, built 2026-11-27; db-reviewer PASS):

- **Status guard** on `cash_deposit_correction`: an insert is `REGISTRADA` at version 1, of a `PENDIENTE_CONCILIACION` deposit of a `CERRADA` session (both read under the deposit's lock, which the guard takes `FOR NO KEY UPDATE` when the application has not), its `created_by` not the session's cashier, `cash_session_id` the deposit's, `credit_account_id` or `debit_account_id` the deposit's `debit_account_id` as the kind says, the `CASH_DIFFERENCE` role's account then for a shortage or an overage, and `target_bank_account_id` not the deposit's; the bound of BR-POS-009 (the deposit's `credited` not below zero, its overages not above its amount) on insert and on a void; the only change is `REGISTRADA` → `ANULADA` with the void's columns, `voided_by` neither `created_by` nor the session's cashier (BR-APR-007, BR-POS-009); every other column frozen.
- **The correction and its entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `cash_deposit_correction` and a sales-owned one on `journal_entry` (`WHEN (NEW.document_type = 'CASH_DEPOSIT_CORRECTION')`), both calling `cash_deposit_correction_agrees`: a `REGISTRADA` correction names a `POSTED` entry and an `ANULADA` one a `VOIDED` entry naming it back, of the kind's type, dated `correction_date`, of two lines of the amount: line 1 the bank account whose statement shows it (`debit_account_id` for `OTRA_CUENTA` and `SOBRANTE`, `credit_account_id` for `FALTANTE`) on its side, line 2 the other, both with the session's branch and the correction's dimensions; the other bank account has `has_movements` and still names `debit_account_id` (BR-TRE-008). The fourteenth trigger on a lower module's table; `db/CLAUDE.md` lists it.
- **A deposit with a live correction is not voided**: the deposit's guard (UC-POS-006) refuses `ANULADO` while a `REGISTRADA` correction names it.
- **The line's claim** (BR-TRE-016, one claim per line, built 2026-11-27): a correction with `statement_line_id` holds that line's live claim while `REGISTRADA` and its released claim once `ANULADA`, and one without a line holds none (`cash_deposit_correction_agrees`); the claim's side for this type is sales' `bank_statement_line_claim_correction_tg` (`UseCase-TRE.md`, "Entities", `bank_statement_line_claim`).

**Lock order** (it extends the order above; the same for every writer of a correction):

- Correction (UC-POS-010): the session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` → the bank accounts in id order (the deposit's `FOR SHARE`; an `OTRA_CUENTA`'s through `markUsed` `FOR NO KEY UPDATE` on its first movement, else `FOR SHARE`) → from a line, treasury's `StatementPostings.lockLine`: the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE`, the deposit's entry `FOR SHARE` when it is matched too (treasury's order, `UseCase-TRE.md`, "Lock order of 10a", steps 2 to 4) → `Postings.post` (the accounts and dimensions shared, the period shared, the `TB`, `EG` or `IN` counter) → `claimAndMatch` (the match, the claim) → the insert.
- A correction's void (UC-POS-011): the session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` → the correction `FOR NO KEY UPDATE` → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds` read) → `StatementPostings.release` (the claim row `FOR UPDATE`, never the line).
- A deposit's void (UC-POS-006, a deposit made after the close) keeps its order (the session `FOR NO KEY UPDATE` → the deposit `FOR NO KEY UPDATE`) and reads the deposit's live corrections under the deposit's lock (E11).
- **Why there is no cycle:** every writer takes the session before the deposit and the deposit before its corrections; a correction's `FOR SHARE` on the session waits for, or holds off, a deposit after the close and its void, which take it `FOR NO KEY UPDATE`, so a correction and a void of one deposit serialise on the session and then on the deposit (TC-POS-010-14). No treasury writer locks a session, a deposit or a correction, and a correction takes the statement, the line and the entries after the deposit and before any counter, in treasury's order, so a match, a close or a reopening of the statement meets it on the statement first. A void releases its claim without the line's lock, so a correction recorded from the same line never waits for the void: the application reads the live claim under the line's lock and answers `POSTED` until the void commits (a writer that skips that read waits on the claim's unique index for the void), and never the other way round. The two counters of a correction and its void (`TB`/`EG`/`IN` and `RV`) are each taken last.

**Indexes** (all start with `tenant_id`), as built (and `cash_deposit_correction_session_idx` for the session's foreign key): `cash_deposit_correction_deposit_idx (tenant_id, cash_deposit_id, created_at, id) INCLUDE (kind, amount, status)` (a deposit's corrections and `credited`, the session's page, the deposit's void check; the foreign key); `cash_deposit_correction_entry_key (tenant_id, entry_id)` unique; partial indexes for the foreign keys of `target_bank_account_id`, `statement_line_id` and the three dimensions; plain ones for `debit_account_id` and `credit_account_id`. **Counts:** none (a deposit's corrections are listed whole).

### Cash terminals (slice 15b stage 1, built 2026-12-10)

The till's drawers (cajas), answer c-42 and c-93 a and the user's D1 of 2026-12-10 (BR-POS-010): a branch has terminals, a session is opened on one, and a terminal holds at most one open session. V231 has none (its POS38 keeps one session per cashier and branch); they come from the client's answers.

| Table | Scope | Holds |
|---|---|---|
| `cash_terminal` | tenant, RLS (owner `sales`, package `sales.pos`) | `branch_id` (a composite foreign key to the branch; frozen), `code` (1 to 20 of `A-Z`, `0-9` and `-`, unique per branch, `cash_terminal_branch_code_uq`; frozen), `name` (1 to 60, trimmed, no control character), `status` (`ACTIVA`, `INACTIVA`); standard columns. No delete grant, `TRUNCATE` refused |

`cash_session.terminal_id` (a composite foreign key to `cash_terminal`, `cash_session_terminal_fk`): nullable for the sessions opened before 15b, which keep none and close as before; required on every insert by the session's guard; frozen (not among the guard's own columns).

**Triggers and checks** (the sales migration `V20261211110000__pos_cash_terminal`; TC-POS-012-05 and TC-POS-003-16 break each one as the owner role):

- **The terminal's guard** (`cash_terminal_guard`): an insert is `ACTIVA` at version 1; its id, tenant, branch, code and creation never change; the version goes up by one on every update; a change to `INACTIVA` is refused while a session `ABIERTA` or `EN_REVISION` names it (an `EN_REVISION` one would reopen on it if its review were rejected, BR-POS-010). Its read of the sessions is a plain one: the application's opening locks the terminal first, and the session's guard reads the terminal `FOR SHARE`, so a deactivation and an opening serialise on the terminal's row.
- **The session's guard** (`cash_session_guard`, `CREATE OR REPLACE` from its live text, `V20261126110100__pos_cash_review`, its trigger and grants kept): its insert branch also requires `terminal_id` and reads the terminal `FOR SHARE`: active and of the session's branch. Every other clause is unchanged (the migration's header carries the diff).
- **One open session per terminal**: unique `cash_session_terminal_open_key (tenant_id, terminal_id) WHERE status = 'ABIERTA'`.
- **One open session per cashier and branch** (BR-POS-001 as revised, D1): `cash_session_open_key` back to `(tenant_id, cashier_id, branch_id) WHERE status = 'ABIERTA'` (it was widened to `EN_REVISION` in the 7d fix round), so a session in review frees its cashier's branch.

**Lock order** (it extends the order above):

- Open (UC-POS-003): the branch `FOR SHARE` → the terminal `FOR NO KEY UPDATE` (two openings on one terminal queue here) → a transaction-level advisory lock on (tenant, cashier, branch) (two openings of one cashier at one branch on two terminals queue here) → the cashier's open session at the branch read (E3) → the terminal's open session read (E8) → the `CAJ` counter → the insert (the two unique indexes are the backstop; the guard reads the terminal `FOR SHARE`, held already).
- A review's rejection (UC-POS-007): the session `FOR NO KEY UPDATE` → its terminal `FOR NO KEY UPDATE` → another open session on it read (E10) → the advisory lock on (tenant, cashier, branch) → the cashier's other open session at the branch read (E10) → the update. A confirmation takes neither.
- A terminal's change (UC-POS-014): the terminal `FOR NO KEY UPDATE` → its sessions `ABIERTA` or `EN_REVISION` read → the update. Its creation (UC-POS-013): the branch `FOR SHARE` → the insert (`ON CONFLICT` on the code's key).
- **Why there is no cycle:** a terminal is locked only after the branch (an opening, a creation) or after its own session (a rejection, whose session is `EN_REVISION`, so no opening holds it); an opening holds no session row before the terminal. The advisory lock is taken by the opening and the rejection only, each after the terminal, and nothing waits for a terminal while holding it.

**Indexes** (all start with `tenant_id`): `cash_terminal_branch_code_uq (tenant_id, branch_id, code)` (the code per branch; the branch filter and the foreign key); `cash_terminal_code_idx (tenant_id, code, id)` (UC-POS-012's default sort); `cash_session_terminal_idx (tenant_id, terminal_id, opened_at, id) WHERE terminal_id IS NOT NULL` (UC-POS-001's `terminalId` filter, a terminal's sessions in review at its deactivation, the foreign key); `cash_session_terminal_open_key` (above: the open session each terminal shows, UC-POS-012's `busy`). **Counts:** none (a company has a handful of terminals per branch; the list is paged with `hasNext`).

## Actors

| Actor | Description |
|---|---|
| Cashier | Opens, deposits from and closes their own sessions, and sells at the counter (`cash.operate` with `sale.create`): the new profile `CAJERO`, and `VENTAS_AUX`, `CONTADOR` and `ADMIN` (they take cash today), and `TESORERIA` (the user's decision 2026-11-26: its cash receipts through its own session); `CAJERO`, `CONTADOR`, `TESORERIA` and `ADMIN` record cash receipts (`receipt.create`) |
| Cash supervisor | Voids a deposit of another person's open session (UC-POS-006), reviews a close above the limit (UC-POS-007), closes an orphaned session (UC-POS-005 A5) and, since increment 10a-2, corrects a closed session's deposit and voids a correction (UC-POS-010, UC-POS-011; another bank account needs `bank.read`, a statement line `bank.reconcile` too, so `CONTADOR` records shortages and overages without a line): `cash.read` with `cash.operate`, that is `TESORERIA`, `CONTADOR`, `ADMIN` and, since slice 15b (D8, the user's decision 2026-12-10), the seeded "Supervisor de tienda" `SUPERVISOR_TIENDA`, company-wide; never the session's cashier |
| Cash administrator | Sets the company's cash-difference limit (UC-POS-009) and, since slice 15b, manages the cash terminals (UC-POS-013, UC-POS-014; D8): `cash.configure`, `ADMIN` only |
| Cash reader | Reads every session (`cash.read`): `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR`, `ADMIN`. A cashier without `cash.read` reads their own sessions with `cash.operate`. The terminals (UC-POS-012) are read with any of `cash.configure`, `cash.read`, `cash.operate` |

Only the cashier of a session deposits from it and closes it (BR-POS-001), but a supervisor closes an orphaned one (BR-POS-008); a close above the limit is confirmed or rejected by someone who neither opened nor counted it (BR-POS-007); a deposit is voided by someone else (UC-POS-006, BR-APR-007): the count is the cashier's own declaration, as in both prototype engines. Voids of what a session counted are UC-SAL-004 and UC-SAL-010, by a finance manager, never by the document's author (BR-APR-007).

## Prototype parity

From `prototype-scout`'s inventory of 2026-11-26 (`docs/prototype/…V52…html`, the lines named below; L1194, L1985, L10795, L10974, L10990, L10993 and L10994 read again for this table). Two engines: the classic `S.caja` (`abrirCaja` L1191-1200, `estadoCaja` L1202-1216, `cerrarCaja` L1218-1228, the screen `VISTAS.caja` L1976-2013 with `hacerAbrirCaja` L2015 and `hacerCerrarCaja` L2019) and POS38 (`<script id="bba-v38-pos-script">` L10757-11020, reached through `openPOS39` L11055, the effective `VISTAS.pos38` L11060). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>`.

### Caja (classic `VISTAS.caja` L1976-2013)

| Prototype (element and line) | Here | Status |
|---|---|---|
| One global session, no branch or cashier, `S.caja` present or null (L1191-1200) | UC-POS-003, BR-POS-001 | deliberate: a session per cashier and branch, one engine (c-10 (a)) |
| Number `correlativo('CAJA','CAJ')` CAJ-000001 (L1194) | UC-POS-003, BR-NUM-002 | same prefix; deliberate: `CAJ-YYYY-NNNNNN` of the opening date's year |
| "Fondo inicial" default `500.00` (L1985); `abrirCaja` refuses "La caja ya está abierta. Ciérrela antes de abrir otra." | UC-POS-003, E3 | deliberate: the float defaults to Q0 (c-10 (a), POS38's default); same refusal per cashier and branch (`POS_SESSION_ALREADY_OPEN`) |
| Tiles "Fondo inicial", "Ventas en efectivo", "Entradas / Salidas", "Debe haber en caja"; header "Sesión {n} · abierta por {nombre}" (L1976-2013) | UC-POS-002 | same figures; deliberate: "Cobros en efectivo", "Ventas con tarjeta" and "Depósitos" instead of "Entradas / Salidas", "Efectivo esperado" for "Debe haber en caja" |
| Expected = fondo + cash sales (`EMITIDA`, `CONTADO`, `EFECTIVO`) + ENTRADA − SALIDA; `movimientos` never written (L1204-1214) | BR-POS-001 | same idea; deliberate: + cash receipts − deposits; no free in/out movements (dead in the prototype) |
| "Efectivo contado", "Cerrar caja y arquear", help "Cuente el efectivo físico. El sistema comparará contra lo esperado y registrará cualquier diferencia en la bitácora." (L1976-2013) | UC-POS-005 | same field; the button is "Cerrar caja / arqueo" (POS38's L10992 label; the classic L2006-2007 says "Cerrar caja y arquear"); deliberate: the help says the difference is posted to "Diferencias de caja" and logged |
| Close alerts "La caja cuadra exactamente." / "FALTANTE:" / "SOBRANTE:" / "La diferencia quedó registrada en la bitácora como evento crítico." (L2022-2027) | UC-POS-005 step 8 | same words: "Caja {CAJ} cerrada: cuadra.", "… faltante de Q…" or "… sobrante de Q…", with the entry's number |
| "No hay una sesión de caja abierta." (`cerrarCaja` L1220) | UC-POS-005 E7 | same: `POS_SESSION_NOT_OPEN` |
| No difference entry; the difference only in the log (L1218-1228) | UC-POS-005, BR-POS-006 | deliberate: a non-zero difference posts against "Diferencias de caja" (the user's decision, 2026-11-26) |
| No check of an empty count (`cent` of an empty value) (L1218) | UC-POS-005 E2 | deliberate: `REQUIRED` on `countedCash` |
| `log('CAJA_ABIERTA')` INFO (L1198); `log('CAJA_CERRADA')` CRITICO with a difference, else INFO (L1223-1225) | UC-POS-003, UC-POS-005, BR-AUD-002 | same severities: `cash_session.open` INFO, `cash_session.close` CRITICAL with a difference, INFO without |
| No permission on the screen; menu gate `puede('caja')` (L3892), later menus ungated (MENU22 L6374, "Caja y Bancos") | every endpoint | deliberate: `cash.read` and `cash.operate` on the server (BR-APR-005); menu "Ventas" › "Caja" |

### Facturación Tienda (POS38 counter, L10836-10989)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Entry `▣ Facturación Tienda · POS` under Ventas (L11013, L11100-11108); panel "Facturación Tienda / Abarrotería", "ABRIR FACTURACIÓN TIENDA →", steps "1 · Caja", "2 · Productos", "3 · Contabilización" (L11049-11075) | the counter (Module Overview) | deliberate: menu "Ventas" › "Punto de venta" for `sale.create` with `cash.operate`; no panel |
| Demo cashier login "Abrir facturación de tienda · DEMO" (L10997-11011) | none | deliberate: not ported (a demo device); the seeded `CAJERO` users sign in as anyone |
| `openPOS38` creates a session of float 0 by itself when none is open (`autoDemo`, L10847) | the counter, UC-POS-003 | deliberate: the counter offers "Abrir caja"; nothing opens by itself |
| Top bar "Facturar", "Ventas del día", "Caja y cierre", "Turno activo" / "Sin turno", "Cerrar sesión" / "Volver al ERP", badge "INFILE · SIN CONEXIÓN (DEMO)" (L10852-10858) | the counter, UC-POS-001, UC-POS-002 | deliberate: the counter's header shows the session; "Caja" lists the sessions; the FEL state is the sale's (ADR-0018), no demo badge |
| Customer strip "CLIENTE · EMPLEADO / NIT / NOMBRE", "Buscar", "Ver lista", "Consumidor final"; modal "Buscar y seleccionar cliente" (L10866-10936) | the counter | same: Consumidor Final by default, a search among the `ACTIVO` customers (UC-CLI-001); a box emptied by typing falls back to Consumidor Final when it loses the focus, and "Emitir factura" is disabled with "Elija el cliente." while none is chosen (P4 of the parity check: never a silent click) |
| The cart's price is the product's (`precio`, L10886), never changed at the till (V136 L11464); no segment discount | the counter (UC-SAL-003 A11, A12, slice 12d) | deliberate (c-41 c, c-66 a, c-65 c): each line at its list price at the session's branch (BR-INV-024); "Cambiar precio" on a line opens "Autorización del supervisor", where the supervisor types the new price, their email, password and a reason (BR-SAL-023); for a SOCIO or an EMPLEADO paying in Efectivo or Tarjeta and for a SOCIO on credit, "Ahorro socio ({rate} %)" or "Ahorro empleado ({rate} %)" under the total, computed by the server (BR-SAL-024; T-PRICE stage 5). A SOCIO's credit sale is counted in the cashier's open session (BR-POS-004 as revised, 2026-12-08): it moves none of the session's figures, and, with no cash or card to receive, a credit sale waiting for the certifier does not hold the session's close |
| "Escanear código de barras o buscar producto", "Agregar ↵", up to 9 matches; "Limpiar ticket"; "N producto(s) · M referencia(s)"; "Listo para escanear" (L10882-10897) | the counter | same search, add (Enter prefers the exact code, then the only match, and refuses an ambiguous text with "Hay varios productos. Seleccione el correcto en la lista.", as `scan38` L10883) and clear ("Limpiar ticket" confirms, as L10955); deliberate: by code or name (a barcode reader types the code), a choice adds with "Cantidad" and there is no "Agregar" button nor +/− buttons; the count reads "{lines} producto(s) · {units} unidad(es)" where the prototype says "{units} producto(s) · {lines} referencia(s)" (P10: a line is a product); no F2 or Escape shortcut, services sold too, the cash text shown as soon as the payment opens, no checkout summary of customer and NIT (P11: the counter keeps the customer in the ticket card); a barcode field of the product not written yet ("Not written yet") |
| A product added again adds to its line (`addIndex38` L10885-10889) | the counter, BR-INV-006 | same, re-priced at the summed quantity's tier |
| "PRODUCTOS EN TICKET", "TOTAL A PAGAR (IVA INCLUIDO)", "EMITIR FACTURA →" (L10871) | the counter | same |
| Checkout "Finalizar venta · Facturación Tienda": "1. Condición de la venta" Contado / "Crédito empleado"; "2. Medio de pago" (L10947-10954) | the counter, BR-POS-003 | same payment step; deliberate: Contado only; "Crédito empleado" and its "Huella" deferred: UC-PRL (not planned in 7d) |
| "¿Cómo paga el cliente?" Efectivo / Tarjeta / Transferencia (L10874-10881) | UC-SAL-003 A11, BR-POS-003 | same three; deliberate: Transferencia only for `bank.read` (UC-SAL-003 E17) |
| "Efectivo recibido (Q)", "VUELTO" = max(0, recibido − total) (`change38` L10898) | UC-SAL-003 A11, BR-POS-003 | same; deliberate: the cash tendered is stored on the sale (`cashTendered`), the change computed (`change`), never stored |
| "Ingrese el efectivo recibido; no puede ser menor que el total." (L10963; L10952 "Ingrese un monto en efectivo igual o superior al total."; the checkout's "Primero agregue productos al ticket." L10949) | UC-SAL-003 E2 | same: `OUT_OF_RANGE` on `cashTendered` with `params.min` the total |
| "Abra su caja antes de facturar." / "Debe tener un turno activo. Abra caja para continuar." (L10948, L10960) | UC-SAL-003 E18, BR-POS-004 | same: `POS_SESSION_REQUIRED` |
| "Escanee al menos un producto."; "No hay existencias suficientes de …"; "Producto inexistente: …" (L10958-10989); the suggestions' "{n} disponibles" and the refusal at add "No hay existencia suficiente de X. Disponible: N." (L10884, L10886, L10890) | UC-SAL-003 E2, E13, E3 | same at issue; same at add since the fix round (P2): a ticket line shows the product's stock at the session's branch (for `stock.read`, which `CAJERO` holds) and the add refuses a quantity above it; the server still decides (`INV_INSUFFICIENT_STOCK`); a field the server refuses is named by its label (P6: "Cliente", "Producto", "Cantidad", "Sucursal", "Cuenta bancaria"), never by its wire path |
| "El crédito requiere un empleado autorizado." (L10962) | none | deferred: UC-PRL (employee credit) |
| TARJETA: the debit rewritten to `112010103` "Tarjetas por liquidar - POS", "Cobro tarjeta pendiente de liquidación"; "No se encontró la cuenta de cobro para conciliar tarjeta." (L10972-10975) | UC-SAL-003 A11, E10, BR-POS-003 | same account through the new role `CARD_RECEIVABLES` (the prototype's `CXC_CARD`, `MAP41` L11377; 112010103 in the demo seeds); same refusal: `SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CARD_RECEIVABLES`; the settlement built with increment 10a (UC-TRE-015). The debit line carried no description at first (P9 of parity-7d, deliberate then); since the fix round of 10a (2026-11-27, parity-10a P8) a card sale's debit line says "Cobro tarjeta pendiente de liquidación", as the prototype writes it (L10974); the settlement reads the card receivables as the role account's balance (BR-TRE-014) |
| Posting through `registrarVenta29` with the legacy `CTA` codes (CAJA `1101`, BANCO `1102`; L612, L10977) and `lineaNegocio 'LN-05'`, centres CC-02 and CC-03 hard-coded (L10977-10980) | UC-SAL-003 | deliberate: the sale's own posting (BR-SAL-014) on the V41 system accounts; the dimensions proposed by the page, never hard-coded (BR-DIM-002) |
| No consumer-final check in POS38 (BR-POS-003's note) | UC-SAL-003 E9 | deliberate: the counter is UC-SAL-003, BR-TAX-004 applies |
| FEL `DEMO_SIN_CERTIFICACION`, "Registrar venta (DEMO)", "SIMULACIÓN: … No certifica …", receipt modal "Operación de demostración" (L10947-10989) | UC-SAL-003 | deliberate: certified through the certifier (ADR-0018), the notice of its state |
| Success "Venta {num} registrada en modo DEMO. Partida: … Costo: …" (L10958-10989) | the counter | deliberate: "Se emitió la factura {VTA}: {estado FEL}." with the change to give |
| `log('VENTA_REGISTRADA')` through `registrarVenta29` (L7006) | UC-SAL-003 | same as any sale: `sale.issue` |
| The sale's session record `{sessionId, method, …}` in `ENT.pos38.sales` (L10982) | UC-SAL-003 (`cash_session_id`, `received_in`) | same: the sale names its session and its form |

### Caja y cierre (POS38 `renderCash38Html` L10991, `cashOpen38` L10990, `deposit38` L10993, `closeCash38` L10994)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Closed: "Apertura de caja", "La caja de esta sucursal está cerrada.", "+ Abrir caja" (L10991) | the counter, UC-POS-003 | same |
| Modal "Apertura de caja · ASTRA": "Sucursal … · Facturador …", "Fondo inicial de efectivo (Q)" `0.00`, "Cancelar", "Abrir caja"; "El fondo no puede ser negativo."; "La caja ya está abierta."; "Caja abierta. Ya puede registrar productos y ventas." (L10990) | UC-POS-003, E2, E3 | same fields, default and messages; deliberate: the branch is chosen in the dialog (the user's open sessions' branches excluded) |
| Session `{id: 'TURNO-'+Date.now(), cashier, branch, openedAt, float, status: 'ABIERTA'}` (L10990); active = `ABIERTA` of this branch and this cashier (L10795) | `cash_session`, BR-POS-001 | same fields; deliberate: the CAJ number, the id a UUID |
| Tiles "Ventas en efectivo", "Tarjetas", "Crédito empleados", "Depósitos declarados" (L10991) | UC-POS-002 | same but "Crédito empleados" (deferred: UC-PRL); "Cobros en efectivo" added |
| "Liquidación de caja · {id} Abierta": "Fondo inicial", "Ventas efectivo", "Depósitos retirados de caja" (−), "Efectivo esperado", "Transferencias", "Venta bruta turno" (L10991, `summary38` L10797-10803) | UC-POS-002 | same lines but "Transferencias" and "Venta bruta turno": a transfer or a credit sale is not counted in a session (BR-POS-004); "Cobros en efectivo" added; expected = float + cash sales + cash receipts − deposits (POS38: float + cash − declared) |
| "Registrar depósito", "Cerrar caja / arqueo" (L10991) | UC-POS-004, UC-POS-005 | same, for the session's cashier while open |
| Warning "Los depósitos declarados quedan pendientes de conciliación bancaria por Tesorería. Esta demostración no crea un asiento bancario automático por el depósito." (L10991) | UC-POS-004 | deliberate: the deposit posts at once (the user's decision, 2026-11-26); the note keeps "pendiente de conciliación bancaria" (reconciled through UC-TRE-011, built with increment 10a) |
| Modal "Registrar depósito declarado": "Disponible en caja (declarado)", "Monto del depósito (Q)", "Banco / referencia" ("Boleta o referencia de depósito"), "Guardar depósito", "Cancelar" (L10993) | UC-POS-004 | same amount; deliberate: "Disponible para depositar" is the document cash without the float (the user's decision M1 (a), 2026-11-26; POS38's available is float + cash − declared), "Cuenta bancaria" (a list the server limits) and "Número de boleta" as two fields |
| "No hay caja abierta." (`deposit38` L10993, `closeCash38` L10994) | UC-POS-004 E5, UC-POS-005 E7 | same: `POS_SESSION_NOT_OPEN`; the page offers neither action on a closed session |
| "Monto incorrecto o superior al efectivo disponible."; "Indique referencia de boleta o depósito." (L10993) | UC-POS-004 E2, E3 | same: `OUT_OF_RANGE` on `amount`, `POS_DEPOSIT_ABOVE_EXPECTED`, `REQUIRED` on `slipReference` shown as "Indique el número de boleta." (P5 of the parity check, the client's and the server's `REQUIRED` alike) |
| Deposit `{id: 'DEP-…', sessionId, amount, ref, datetime, status: 'PENDIENTE_CONCILIACION'}`, no entry, no log; "Depósito de Q… registrado, pendiente de conciliación." (L10993) | UC-POS-004, BR-POS-002 | same status and notice; deliberate: posts `IN` at once and writes `cash_deposit.record` |
| A declared deposit cannot be undone (L10993) | UC-POS-006, UC-POS-010 | deliberate (the user's decision, 2026-11-26): voided by another person while the session is open; after the close it is corrected (UC-POS-010), never voided |
| A closed session is never reopened or adjusted, and a declared deposit stays pending reconciliation forever (`closeCash38` L10994, `deposit38` L10993; prototype-scout 2026-11-27) | UC-POS-010, UC-POS-011, BR-POS-009 | deliberate: not in the prototype, built with 10a-2 (the user's approved 10a-2 list; backend 8f9ff40, web f98a692): a closed session's deposit the bank credited otherwise is corrected, its close unchanged |
| The deposits' table has no column of what the bank credited (L10991, L10993) | UC-POS-002 (`credited`) | deliberate: not in the prototype (the user's approved 10a-2 list, BR-POS-009): a column "Acreditado en su cuenta", the deposit's amount less its live corrections to another account or of a shortage, plus its overages |
| No corrections of a deposit (L10993) | UC-POS-002 (`corrections`), UC-POS-010 | deliberate: not in the prototype (the user's approved 10a-2 list, BR-POS-009): under the deposits' table a block per deposit lists its corrections: Fecha; Tipo ("Acreditado en otra cuenta", "Faltante", "Sobrante"); Cuenta (the other bank account, for `bank.read`); Monto; Motivo; Estado; Partida and its reversal; its reconciliation's month; the statement line (for `bank.read`) |
| No action on a closed session's deposit (L10994) | UC-POS-010 | deliberate: not in the prototype (the user's approved 10a-2 list, BR-POS-009): "Corregir depósito" for `cash.read` with `cash.operate`, disabled with its reason for the session's cashier and for the deposit's author (fix round of 2026-11-27); its dialog asks "¿Qué hizo el banco?" ("Se acreditó en otra cuenta" for `bank.read`, "Se acreditó menos o nada", "Se acreditó más"), "Monto", "Motivo" and, for a shortage or an overage, the dimensions |
| No void of a correction (L10994) | UC-POS-011 | deliberate: not in the prototype (the user's approved 10a-2 list, BR-POS-009, BR-APR-007): "Anular corrección" with a reason, disabled with its reason for the correction's author and for the session's cashier |
| No correction statuses (L10993) | UC-POS-010, UC-POS-011 | deliberate: not in the prototype (the user's approved 10a-2 list): a correction is `REGISTRADA` ("Registrada") or `ANULADA` ("Anulada") |
| No log of a deposit's correction (L10993-10994) | UC-POS-010, UC-POS-011, BR-AUD-002 | deliberate: not in the prototype (the user's approved 10a-2 list): `cash_deposit_correction.record` and `cash_deposit_correction.void`, CRITICAL for `FALTANTE` and `SOBRANTE`, INFO for `OTRA_CUENTA` |
| Modal "Cierre / arqueo de caja": "Efectivo esperado", "Conteo físico de efectivo (Q)", "Tarjetas: · Crédito: · Depósitos:", "Cerrar caja"; "Ingrese el efectivo contado." (L10994) | UC-POS-005, E2 | same, with "Ingrese el efectivo contado." and "Explique la diferencia." for the count and the notes (P5); deliberate: "Observaciones" required with a difference; the expected the screen showed is sent and checked (E3) |
| Close: counted, difference = real − expected, `CERRADA`, `closedAt`; "Caja cerrada. Diferencia: Q…. Arqueo cuadrado." / "… Requiere revisión." (L10994) | UC-POS-005, BR-POS-006 | same figures; deliberate: the session's totals frozen; the difference posted and logged; "faltante" or "sobrante" named; "Requiere revisión" is real since the fix round: a difference above the company's limit waits for a second person's review (UC-POS-007, BR-POS-007) |
| No log for the open, the deposit or the close (L10990-10994) | UC-POS-003..005, UC-POS-010, UC-POS-011 | deliberate: `cash_session.open`, `cash_deposit.record`, `cash_session.close` (ADR-0010, BR-AUD-002); since 10a-2 `cash_deposit_correction.record` / `.void` (CRITICAL for a shortage or an overage, INFO for another account) |

### Ventas del día (POS38 `renderSales38Html` L10995)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Sales table (max 80, the branch's): "Operación", "Cliente", "Condición", "Medio", "Importe", "Contabilidad", "INFILE" ("Sin certificar (demo)"); empty "Todavía no hay ventas creadas en este módulo." (L10995) | UC-POS-002 | deliberate: the session's sales on its page (Número, Hora, Cliente, Forma "Efectivo", "Tarjeta" or "Mixto" (with its two parts), Total, Estado FEL), all of them, for `sale.read`; the day's other sales are "Facturas de venta" (UC-SAL-001); a voided receipt reads "Anulado el …" (P7, P8 of the parity check) |
| "Turnos recientes" (max 5): "Turno", "Facturador", "Apertura", "Estado", "Fondo", "Diferencia al cierre" (L10995) | UC-POS-001 | same columns ("Número", "Cajero", "Apertura", "Estado", "Fondo", "Diferencia") plus "Sucursal", "Esperado", "Contado" and "Cierre"; paged and filtered |
| No list of deposits (they only feed `summary38`) | UC-POS-002 | deliberate: the session's page lists its deposits with their entries |

### Roles and menu

| Prototype (element and line) | Here | Status |
|---|---|---|
| ROLES CAJERO `['pos','ver','caja']`, CONTADOR with `pos` and `caja` (L623-631) | `PERMISSIONS.md`, profile `CAJERO` | deliberate: the profile `CAJERO` (the user's decision, 2026-11-26) with `cash.operate`, `sale.create`, `sale.read`, `customer.read`, `product.read`, `stock.read`, `account.read`, `dimension.read`, `receipt.create`, `receipt.read`; `cash.operate` for `VENTAS_AUX`, `CONTADOR`, `TESORERIA`, `ADMIN` |
| Menu "Punto de Venta" (`puede('pos')`) and "Caja y Bancos" (`puede('caja')`) of `finalMenu` (L3890, L3892), overridden by later ungated menus (MENU22 L6368-6389 keeps "Caja y Bancos", L6374, and no "Punto de Venta"; inferred by the scout); the cashier's landing on `pos` (L1349, L2973-2982), overridden by the later wrappers that land everyone on `bbaHome` (L5392-5394, L5673; inferred) | the counter, UC-POS-001 | deliberate: "Punto de venta" and "Caja" under "Ventas", each behind its permission; the landing stays the home for everyone |
| `puede('caja')` gates "Cobrar" on the receivables (L1898) | UC-SAL-009 | deliberate: `receipt.create`, which `CAJERO` holds, with its cash receipts in its session (BR-POS-004) |
| The cashier's branch `pos38BranchId` (demo, L11001) and the user form's "Sucursal / agencia predeterminada" (L7011, read by L7002 and L7006) | UC-POS-003, BR-SAL-016 | deliberate: the branch is the session's; the counter and "Nueva factura" propose the branch of the user's open session; a user's default branch is not ported (`UseCase-DIM.md`, "Not written yet") |

---

### Shortage repayments (slice 15b stage 5, built 2026-12-11)

A cashier's shortage repayment (reintegro de faltante de caja, BR-POS-014; the user's D5 and the list's "Raised" 1 to 4).

| Table | Scope | Holds |
|---|---|---|
| `cash_shortage_repayment` | tenant, RLS (owner `sales`), no delete grant, delete and truncate refused by triggers | `number` (`RF-YYYY-NNNNNN`, the year of its date, unique per tenant), `debtor_id` (the cashier who owes; the wire's `cashier`), `cash_session_id` (the recorder's `ABIERTA` session it is counted in, composite FK; its branch is the repayment's), `repayment_date` (the business date), `amount` (cents, 1 to 1 000 000 000 000), `reason` (0 to 500), `cost_center_id`, `business_line_id`, `project_id`, `debit_account_id` (the `CASH` role's) and `credit_account_id` (the `CASH_SHORTAGE_RECEIVABLE` role's), both read at the record, `entry_id` (unique), `status` `REGISTRADO` or `ANULADO`, `void_reason`, `voided_by`, `voided_at` (a check: all three set exactly when `ANULADO`), standard columns, `version`; `created_by <> debtor_id` by a check |
| `cash_session` (again) | as above | `shortage_repayments` (cents, 0 while the session is open by a check; the close freezes its live repayments as it freezes its cash receipts, BR-POS-006; a review's rejection puts it back to 0) |

**Guard and agreement.** `cash_shortage_repayment_guard` (BEFORE): an insert is `REGISTRADO` at version 1, in an `ABIERTA` session whose cashier is `created_by` (BR-POS-004), its author not the debtor, the two accounts the roles' now, and the amount not above `cash_shortage_owed(tenant, debtor)` read under the transaction-level advisory lock on (tenant, cashier) the guard takes too; the only change is `REGISTRADO` → `ANULADO` with its own columns, recorded for its updater with the version up by one, never by its author or its debtor (BR-APR-007). `cash_shortage_repayment_agrees` (deferred constraint triggers on the table and, owned by `sales`, on `journal_entry` `WHEN (document_type = 'CASH_SHORTAGE_REPAYMENT')`, ADR-0016's document pattern): a `REGISTRADO` repayment names its own `POSTED` entry `IN` of two lines of the amount (line 1 Dr `debit_account_id`, line 2 Cr `credit_account_id`, both at the session's branch with the repayment's dimensions), an `ANULADO` one a `VOIDED` entry. `cash_session_totals` (dropped and created again, an OUT column appended) and `cash_session_guard` (restated from stage 4's text) count and freeze `shortage_repayments`; `cash_deposit_insert_check` (restated) lets a deposit take the repaid cash. The ledger's `journal_entry_document_ck` is restated whole from main's latest (`V20261210100300`) with `SALES`/`IN`/`CASH_SHORTAGE_REPAYMENT`/`MAIN` (`V20261211110500__jrn_cash_shortage_repayment_type`); the rest is `V20261211110600__pos_cash_shortage_repayment`.

**What a cashier owes** (`cash_shortage_owed`, invoker): the absolute differences of the cashier's `CERRADA` sessions whose `shortage_bearer` is `CASHIER`, less the cashier's `REGISTRADO` repayments, never below zero; computed from the documents, never stored and never read from the receivable account's balance.

**Lock order:** a record: the session `FOR SHARE` → the advisory lock on (tenant, cashier) → what is owed → `SystemAccounts` → the `RF` counter → `Postings.post` → the insert. A void: the session `FOR SHARE` → the repayment `FOR NO KEY UPDATE` → `Postings.voidFor` → the update. The design said the session `FOR NO KEY UPDATE`; the build holds it `FOR SHARE`, as a counted sale or receipt does, since the close and the deposit take it `FOR NO KEY UPDATE` and so serialise with it, while two repayments into one session need not wait on each other (the advisory lock orders those of one cashier).

**Indexes** (all start with `tenant_id`): `cash_shortage_repayment_debtor_idx (tenant_id, debtor_id, status) INCLUDE (amount)` (what is owed; a cashier's list), `cash_shortage_repayment_session_idx (tenant_id, cash_session_id) INCLUDE (status, amount)` (the session's totals; the FK), `cash_shortage_repayment_date_idx (tenant_id, repayment_date DESC, number DESC, id DESC)` (the list's default order), `cash_shortage_repayment_amount_idx (tenant_id, amount, id)` (the list's sort by amount), the unique `(tenant_id, number)` and `(tenant_id, entry_id)`, one per account FK, partial ones for the dimensions' FKs, and on `cash_session` the partial `cash_session_cashier_shortage_idx (tenant_id, cashier_id) INCLUDE (difference) WHERE shortage_bearer = 'CASHIER'`. **Counts:** none.

## Use Cases by Actor

### Cashier Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-POS-003 | Open a cash session | `POST /api/v1/cash-sessions` | `cash.operate` | BR-POS-001, BR-POS-004, BR-POS-007, BR-POS-010, BR-NUM-002, BR-APR-005 |
| UC-POS-004 | Deposit cash to a bank account | `POST /api/v1/cash-sessions/{id}/deposits` | `cash.operate` | BR-POS-001, BR-POS-002, BR-POS-007, BR-TRE-002, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005 |
| UC-POS-005 | Close a cash session | `POST /api/v1/cash-sessions/{id}/close` | `cash.operate` (with `cash.read` for an orphaned session) | BR-POS-001, BR-POS-005, BR-POS-006, BR-POS-007, BR-POS-008, BR-POS-013, BR-SAL-011, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-AUD-002, BR-APR-005 |

### Cash supervisor Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-POS-006 | Void a deposit | `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/void` | `cash.operate` (with `cash.read` for another person's session) | BR-POS-001, BR-POS-002, BR-POS-007, BR-POS-009, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-TRE-013 |
| UC-POS-007 | Review a close | `POST /api/v1/cash-sessions/{id}/review` | `cash.operate` with `cash.read` | BR-POS-006, BR-POS-007, BR-POS-008, BR-POS-010, BR-POS-013, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-AUD-002, BR-APR-005 |
| UC-POS-010 | Correct a deposit of a closed session | `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections` | `cash.operate` with `cash.read` (`bank.read` for another bank account; `bank.reconcile` too from a statement line) | BR-POS-009, BR-POS-001, BR-POS-002, BR-TRE-008, BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-AUD-002, BR-APR-005 |
| UC-POS-017 | Record a cashier's shortage repayment | `POST /api/v1/cash-shortage-repayments` | `cash.operate` with `cash.read`, never the debtor | BR-POS-014, BR-POS-004, BR-POS-002, BR-NUM-001, BR-NUM-002, BR-COA-007, BR-JRN-018, BR-AUD-002 |
| UC-POS-019 | Void a shortage repayment | `POST /api/v1/cash-shortage-repayments/{id}/void` | `cash.operate` with `cash.read`, neither its author nor its debtor | BR-POS-014, BR-POS-005, BR-APR-007, BR-JRN-014, BR-JRN-019, BR-AUD-002 |
| UC-POS-011 | Void a deposit correction | `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections/{correctionId}/void` | `cash.operate` with `cash.read` | BR-POS-009, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-TRE-013, BR-TRE-016, BR-AUD-002, BR-APR-005 |

### Cash administrator Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-POS-009 | Change the cash settings | `PUT /api/v1/cash-settings` | `cash.configure` | BR-POS-007, BR-APR-005 |
| UC-POS-013 | Create a cash terminal | `POST /api/v1/cash-terminals` | `cash.configure` | BR-POS-010, BR-APR-005 |
| UC-POS-014 | Change a cash terminal | `PATCH /api/v1/cash-terminals/{id}` | `cash.configure` | BR-POS-010, BR-APR-005 |

### Cash reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-POS-001 | List cash sessions | `GET /api/v1/cash-sessions` | `cash.read` (own sessions with `cash.operate`) | BR-POS-001, BR-POS-013, BR-APR-005 |
| UC-POS-002 | See a cash session | `GET /api/v1/cash-sessions/{id}` | `cash.read` (own sessions with `cash.operate`) | BR-POS-001, BR-POS-002, BR-POS-004, BR-POS-005, BR-POS-007, BR-POS-008, BR-POS-009, BR-POS-013, BR-APR-005 |
| UC-POS-008 | See the cash settings | `GET /api/v1/cash-settings` | `cash.read`, `cash.operate` or `cash.configure` | BR-POS-007, BR-APR-005 |
| UC-POS-012 | List the cash terminals | `GET /api/v1/cash-terminals` | `cash.configure`, `cash.read` or `cash.operate` | BR-POS-010, BR-APR-005 |
| UC-POS-018 | List the shortage repayments | `GET /api/v1/cash-shortage-repayments` | `cash.read` (one's own with `cash.operate`) | BR-POS-014, BR-APR-005 |
| UC-POS-021 | Confirm a deposit in transit | `POST /api/v1/cash-deposits/{id}/confirmations` | `bank.reconcile`, never the deposit's author or the session's cashier | BR-POS-015, BR-POS-016, BR-TRE-015, BR-TRE-016, BR-APR-002 |
| UC-POS-022 | Void a deposit's confirmation | `POST /api/v1/cash-deposit-confirmations/{id}/void` | `bank.reconcile`, never its author or the session's cashier | BR-POS-015, BR-APR-007, BR-TRE-013 |
| UC-POS-023 | List the company's deposits | `GET /api/v1/cash-deposits` | `cash.read` or `bank.reconcile` | BR-POS-015, BR-APR-005 |
| UC-POS-020 | What each cashier owes | `GET /api/v1/cash-shortages` | `cash.read` (one's own row with `cash.operate`) | BR-POS-014, BR-POS-013, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**Who sees a session.** UC-POS-001 and UC-POS-002 carry `@AuthenticatedOnly`, and the service decides, as for the actions of `PERMISSIONS.md`, "Naming", whose permission depends on the record: a session holding `cash.read` reads every session; one holding `cash.operate` and not `cash.read` reads only the sessions it opened (a list restricted to them; any other session's id answers `404`, as another tenant's); one holding neither answers `403 AUTH_FORBIDDEN` with `params.permission` `cash.read`. UC-POS-003..007 carry `@RequiresPermission("cash.operate")`; UC-POS-004 and UC-POS-005 act only on the caller's own session (E4), but UC-POS-005 closes an orphaned session for a caller holding `cash.read` too (A5); UC-POS-006 acts on another person's deposit and UC-POS-007 on another person's close, each needing `cash.read` too for another person's session (their E2). UC-POS-008 carries `@AuthenticatedOnly` (any of `cash.read`, `cash.operate`, `cash.configure`) and UC-POS-009 `@RequiresPermission("cash.configure")`.

**Money** is integer cents (ADR-0005), on the wire too.

**The session's shape** (`CashSessionResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3; `version` changes only at the close and at a review |
| `number` | `CAJ-YYYY-NNNNNN` |
| `status` | `ABIERTA`, `EN_REVISION` (the close waits for review, BR-POS-007), `CERRADA` |
| `branch` | `{ id, code, name, active }` |
| `terminal` | `{ id, code, name }` of the terminal it was opened on (slice 15b, BR-POS-010); `null` for a session opened before |
| `cashier` | `{ id, name }` |
| `openedAt`, `openingDate` | RFC 3339 UTC; ISO date (Guatemala) |
| `openingFloat` | Cents |
| `cashSales`, `cashReceipts`, `shortageRepayments`, `noteRefunds`, `cardSales`, `deposits`, `expectedCash` | Cents: computed now while `ABIERTA`, as the count froze them once `EN_REVISION` or `CERRADA`; `expectedCash` may be below 0 (BR-POS-005); `shortageRepayments`, since slice 15b stage 5, the live shortage repayments counted in the session (UC-POS-017, BR-POS-014), in the expected cash and the document cash |
| `pendingCertification` | While `ABIERTA`, the number of its counted sales still `PENDIENTE` or, since the fix round (L3), `ANULACION_PENDIENTE` (which hold the close, UC-POS-005 E5); `0` once counted |
| `countedCash`, `difference`, `closeNotes`, `closedAt`, `closeDate` | `null` while `ABIERTA`; the count's while `EN_REVISION` |
| `closedBy` | `{ id, name }` of who counted (the cashier, or a supervisor, BR-POS-008), `null` while `ABIERTA` |
| `closeCostCenter`, `closeBusinessLine`, `closeProject` | `{ id, code, name, active }` or `null` |
| `closeEntry` | `{ id, number, status }` (from `Postings.states`) once a close (or a review's confirmation) with a difference posted it, else `null` |
| `reviewedBy`, `reviewedAt`, `reviewReason` | `{ id, name }`, RFC 3339 and the reason of the confirmation that closed a session in review (UC-POS-007); `null` otherwise (a rejection reopens the session and leaves them `null`; its reason is in the audit log) |
| `toDeposit` | Cents, once `CERRADA`: what remains to deposit ("Por depositar", UC-POS-004 A3): the counted cash less the opening float less the deposits made after the close and not voided, never below 0; `null` while `ABIERTA` or `EN_REVISION` |
| `cashierOrphaned` | In UC-POS-002's answer to a caller holding `cash.read`: `true` when the cashier is no longer an active user of the company or no longer holds `cash.operate` (BR-POS-008: a supervisor may close it), else `false`; `null` in a list and for other callers |

The list's items carry this shape. The detail (UC-POS-002) adds `sales`, `receipts`, `cashDeposits` and `depositAccounts` (the list of deposits is `cashDeposits`: `deposits` is the shape's figure).

### UC-POS-001: List cash sessions

**Goal:** The treasurer, the accountant or the auditor finds the company's sessions and their differences; a cashier finds their own.

**Description:** Returns the sessions, newest opening first, with filters by branch, cashier, status, opening date and a deposit (the session that holds it: how the journal entry of a deposit links to its session, UC-JRN-003, P14 of the fix round), each with its float, expected cash, count and difference (BR-POS-001). The screen "Sesiones de caja" (`/ventas/caja/sesiones`, reached from the menu for `cash.read` and from "Caja") shows the table and "Abrir caja" for a user with `cash.operate`. A user with `cash.operate` and no `cash.read` sees their own sessions only (A2). The counter reads the user's open sessions with `mine=true&status=ABIERTA`. For a holder of `cash.read` the answer also names the cashiers of every session of the company (`cashiers`), the options of the "Cajero" filter (P15 of the fix round: the readers of every session need not hold `user.read`).

| Field | Value |
|---|---|
| Primary Actor | Cash reader |
| Trigger | Opens Ventas › Sesiones de caja (or "Mis sesiones de caja" from Caja); filters; or the counter and "Caja" read the user's open sessions |

**Preconditions:** Permission `cash.read`, or `cash.operate` for one's own sessions.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-001, BR-POS-013, BR-APR-005

**Prototype:** POS38 "Turnos recientes" (`renderSales38Html` L10995). Deliberate differences: the parity table "Ventas del día".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Sesiones de caja" |
| 2 | Web | Sends `GET /api/v1/cash-sessions` |
| 3 | System | Checks the session holds `cash.read` or `cash.operate` (E1); validates the parameters; reads the tenant's sessions under RLS with the filters (only the caller's own without `cash.read`, A2), ordered, one page plus one row, with the branches and the cashiers' names; for each open session of the page its figures computed now, for each closed one its frozen figures, and the close entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page and, for `cash.read`, `cashiers`: every person who opened a session of the company, by name then id, whatever the filters say (a pass over the company's sessions: 6 ms at 40 000 sessions, db-reviewer 2026-11-26; well under the list's budget) |
| 5 | Web | Shows the table: Número, Sucursal, Cajero, Apertura, Estado ("Abierta", "Pendiente de revisión", "Cerrada"), Fondo, Esperado, Contado, Diferencia (a shortage in the error tone, an overage in the warning tone, "Cuadra" at 0), Cierre. A row opens the session's page; "Abrir caja" shows for `cash.operate` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds neither `cash.read` nor `cash.operate`. Answers `403` with `params.permission` = `cash.read` |
| 2 | Web | The menu entry is hidden for a user with neither |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400 QUERY_PARAM_INVALID` with `params.param` for: an unknown parameter; a `status` outside its values; a `branchId`, `cashierId`, `terminalId`, `depositId` or `correctionId` that is not a UUID; a `shortageBearer` other than `CASHIER` or `COMPANY` (slice 15b stage 4); a `from` or `to` that is not a date, or `from` after `to`; `mine` that is not `true` or `false`. A sort field outside the whitelist answers `400 SORT_FIELD_INVALID`, a `size` above 200 `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `branchId`, `cashierId`, `status` (repeatable), `from` and `to` (the opening date, inclusive), `mine` (`true`: the caller's own), `depositId` (the session that holds that deposit: one row or none), `correctionId` (the session that holds that deposit correction: one row or none; the 10a-2 fix round), `terminalId` (the sessions opened on that terminal; slice 15b), `shortageBearer` (`CASHIER` or `COMPANY`: the closed sessions whose shortage that party bears, BR-POS-013; slice 15b stage 4, "Faltante a cargo de", the URL's `cargo`); they are kept in the URL (but `depositId` and `correctionId`, which only the journal entry's page sends) |
| 2 | System | Keeps the sessions matching all of them; an id of another tenant matches nothing |

**A2: A cashier without `cash.read`** (at Step 3) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds `cash.operate` and not `cash.read`: the list holds only the sessions the caller opened, whatever the filters say (`cashierId` of another person matches nothing) |
| 2 | Web | The page reads "Mis sesiones de caja" and hides the "Cajero" filter; the answer's `cashiers` is `null` |

#### API Endpoint

`GET /api/v1/cash-sessions`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Access: `@AuthenticatedOnly`, decided by the service ("Who sees a session").

- **Filter whitelist:** `branchId`, `cashierId`, `status` (repeatable: `ABIERTA`, `EN_REVISION`, `CERRADA`), `from` and `to` (opening date; no default), `mine` (`true` or `false`), `depositId` (fix round: the session holding the deposit, through `cash_deposit`'s primary key), `correctionId` (the 10a-2 fix round, 2026-11-27: the session holding the deposit correction, through `cash_deposit_correction`'s primary key, so the journal entry of a `CASH_DEPOSIT_CORRECTION` links to its session as a deposit's does), `terminalId` (slice 15b: the sessions opened on a terminal, through `cash_session_terminal_idx`; TC-POS-003-16), `shortageBearer` (slice 15b stage 4, BR-POS-013: `CASHIER` or `COMPANY`, the column `shortage_bearer`, read among the rows the other conditions select, no index of its own; stage 5's partial index on the cashier's borne shortages serves `CASHIER`; TC-POS-007-11).
- **Answer:** the list shape plus `cashiers` (`[{ id, name }]`, by name then id; `null` without `cash.read`), as the supplier list adds its total (UC-SUP-001).
- **Sortable fields:** `openedAt`, `number`; default `-openedAt` (opened at descending, then number descending, then `id`).
- **Indexes:** `openedAt` and the date range by `cash_session_opened_idx`, `number` by `cash_session_number_key`, `cashierId` and `mine` (and A2) by `cash_session_cashier_idx`, `branchId` by `cash_session_branch_idx`. An open row's figures come from `sale_cash_session_idx`, `receipt_cash_session_idx` and `cash_deposit_session_idx` (a page holds a few open sessions, each of one shift).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193f0a0-2b00-7a10-8c01-00000000ca01", "number": "CAJ-2026-000014", "status": "CERRADA",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "cashier": { "id": "…", "name": "Cajera Demo" },
               "openedAt": "2026-11-26T14:02:00Z", "openingDate": "2026-11-26", "openingFloat": 50000,
               "cashSales": 1250000, "cashReceipts": 300000, "shortageRepayments": 0, "noteRefunds": 0, "cardSales": 420000, "deposits": 1000000, "expectedCash": 600000,
               "pendingCertification": 0, "countedCash": 595000, "difference": -5000, "closeNotes": "Billete de Q50 faltante",
               "closedAt": "2026-11-27T01:10:00Z", "closeDate": "2026-11-26", "closedBy": { "id": "…", "name": "Cajera Demo" },
               "closeCostCenter": null, "closeBusinessLine": null, "closeProject": null,
               "closeEntry": { "id": "…", "number": "EG-2026-000031", "status": "POSTED" },
               "version": 2, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false },
  "cashiers": [ { "id": "…", "name": "Cajera Demo" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-001-01 | List on screen | In the first demo company, a session the spec opens and closes as the seeded cashier (`CAJERO`) | The treasurer opens "Sesiones de caja" | The row with its number, branch, cashier, float, expected, counted and difference | A row opens the session's page; the auditor sees the list and no "Abrir caja" | e2e |
| TC-POS-001-02 | Body and default order | Three sessions: two opened at the same instant (numbers 000002 and 000003), one earlier; one of them open with a cash sale | `GET /cash-sessions` as the treasurer | `200`; 000003, 000002, then the earlier one | Every field of the shape; the open one's `expectedCash` computed now and its `countedCash` `null`; a closed one's frozen figures and `closeEntry`; `page.hasNext` false and no `total` | api |
| TC-POS-001-03 | Sort and invalid sort | Sessions of different numbers and times | `sort=number`; `sort=-number`; `sort=openedAt`; `sort=difference` | Numbers ascending, descending; times ascending with the id as tie break; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-POS-001-04 | Filters | Sessions of two branches and two cashiers, open and closed, on three dates | `branchId`; `cashierId`; `status=ABIERTA`; `status=ABIERTA&status=CERRADA`; `from`/`to`; `mine=true`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-POS-001-05 | Invalid parameters | none | `status=X`; `branchId=abc`; `from=2026-13-01`; `from` after `to`; `mine=si`; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-POS-001-06 | A cashier sees their own (A2) | Sessions of cashiers C1 and C2 (`CAJERO`, no `cash.read`) | `GET` as C1; with `cashierId` of C2; as the accountant (`cash.read` and `cash.operate`) | C1's sessions only; none; every session | C2's numbers never in C1's answers | api |
| TC-POS-001-07 | Tenant isolation and no permission | Sessions in tenants A and B; a user with neither code (`COM_GER`) | `GET` as a treasurer of B; with A's branch as `branchId`; as the user with neither | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `cash.read` | A's numbers do not show | api |
| TC-POS-001-08 | A deposit's session and the cashiers (P14, P15; fix round) | Sessions of cashiers C1 and C2 in tenant A, one of C1's with a deposit; a session of tenant B with a deposit | As the accountant: `depositId` of C1's deposit; a random `depositId`; B's deposit; `depositId=abc`; then the answer's `cashiers`; as C1 (`CAJERO`) with `depositId` of C2's session's deposit and plain | One row, C1's session; none; none; `400 QUERY_PARAM_INVALID` with `depositId`; `cashiers` C1 and C2 by name, also with a filter that keeps only C2's rows; as C1 none and `cashiers` `null` | No row of B, no name of another tenant's user | api |
| TC-POS-001-09 | A deposit correction's session (the 10a-2 fix round) | A closed session of tenant A with a deposit and a correction of it; the same in tenant B | As the accountant: `correctionId` of A's correction; a random one; B's correction; `correctionId=abc`; as a second cashier (`cash.operate` without `cash.read`) with A's correction | One row, the session; none; none; `400 QUERY_PARAM_INVALID` with `correctionId`; none | No row of B (`CashCorrectionApiTest`) | api |

### UC-POS-002: See a cash session

**Goal:** The cashier, or who reads the money, sees everything a session counted, what it deposited and how it closed.

**Description:** Returns the session with its cash sales, card sales, cash receipts and deposits, its expected cash (computed now while open, frozen once closed) and its close. The page (`/ventas/caja/{id}`) shows the header (Número, Sucursal, Cajero, Apertura, Estado, and the close's time and who, and since slice 15b stage 4 "Faltante a cargo de", "Cajero" or "Empresa", for a closed shortage, `shortageBearer`, BR-POS-013, with, since stage 5, "Ver faltantes de cajeros" when the cashier bears it), the figures (Fondo inicial, Ventas en efectivo, Cobros en efectivo, since slice 15b stage 5 "Reintegros de faltantes" when above 0, Depósitos (−), Efectivo esperado; Ventas con tarjeta apart, "no forman parte del efectivo"; once counted Efectivo contado, Diferencia with "Faltante" or "Sobrante", Observaciones, who counted and the entry's number as a link for `journal.read`; once reviewed who confirmed it and why), and the tables: Ventas (Número, Hora, Cliente, Forma "Efectivo", "Tarjeta" or "Mixto" (with its two parts), Total, Efectivo recibido, Estado FEL; each a link to UC-SAL-002), Cobros en efectivo (Número, Hora, Cliente, Monto, Estado; each a link to UC-SAL-008), Depósitos (Fecha, Cuenta bancaria, Boleta, Monto, Estado "Pendiente de conciliación", Partida). On each deposit of an open session, "Anular depósito" (UC-POS-006) for a user holding `cash.read` and `cash.operate`, disabled for its author. For the session's cashier while it is open: "Registrar depósito" (UC-POS-004) and "Cerrar caja / arqueo" (UC-POS-005), the latter disabled with "Hay {n} venta(s) pendientes de certificar o de anular." while `pendingCertification` is above 0. For a holder of `cash.read` and `cash.operate` who is not its cashier: "Cerrar caja / arqueo" when the session is open and `cashierOrphaned` (UC-POS-005 A5), and "Revisar cierre" (UC-POS-007) when it is `EN_REVISION` and the caller neither opened nor counted it (disabled with the reason otherwise). While `EN_REVISION` the page says the close waits for review and no deposit can be recorded or voided. **10a-2** (designed and built 2026-11-27, backend and web; its test cases are UC-POS-010's, TC-POS-010-18): each deposit shows "Acreditado en su cuenta" (`credited`) and its corrections (Fecha, Tipo "Acreditado en otra cuenta", "Faltante" or "Sobrante", Cuenta for `bank.read`, Monto, Motivo, Estado, Partida, its reconciliation's month), and on a closed session's live deposit "Corregir depósito" (UC-POS-010) for a holder of `cash.read` and `cash.operate`, disabled for the session's cashier, and "Anular corrección" on each live correction (UC-POS-011), disabled for its author and the cashier. **Slice 14e** (BR-POS-015): each deposit also carries `inTransit`, its `status` `EN_TRANSITO` or `CONFIRMADO` for a deposit made from 14e on, `ageDays` while in transit and its `confirmations` (live and voided, UC-POS-021, UC-POS-022) in place of the reconciliation's state, which only an older deposit shows. On the page (stage 2) such a deposit's Estado reads "En tránsito" with "En tránsito hace {n} día(s)", or "Confirmado" with its live confirmation ("Acreditado por el banco" or "Sin acreditar", its date and its entry).

| Field | Value |
|---|---|
| Primary Actor | Cash reader |
| Trigger | Opens a session from "Caja", from the counter's header, or from its entries (UC-JRN-003) |

**Preconditions:** Permission `cash.read`, or `cash.operate` for one's own session.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-001, BR-POS-002, BR-POS-004, BR-POS-005, BR-POS-007, BR-POS-008, BR-POS-009, BR-POS-013, BR-APR-005

**Prototype:** POS38 "Liquidación de caja" (`renderCash38Html` L10991) and the classic tiles (L1976-2013). Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a session |
| 2 | Web | Sends `GET /api/v1/cash-sessions/{id}` |
| 3 | System | Checks the session holds `cash.read`, or `cash.operate` and the session is its own (E1, E2); reads the session under RLS with its branch, the names of its cashier, closer and reviewer, for `cash.read` whether its cashier is orphaned (`auth.api.UserGrants`), its sales through `sale_cash_session_idx` (with their receivers' names; only for `sale.read`, L5), its receipts through `receipt_cash_session_idx` (with their customers), its deposits with their bank accounts, the entries' numbers (`Postings.states`), and while open its figures computed now; for the session's own cashier while open, the bank accounts a deposit may name (`BankAccounts.find`: active, GTQ) |
| 4 | System | Answers `200` with the session's shape plus `sales`, `receipts`, `cashDeposits`, `depositAccounts`, and `ETag` |
| 5 | Web | Shows the page; the actions follow the status, the caller and `pendingCertification` (the API decides) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds neither `cash.read` nor `cash.operate`. Answers `403` with `params.permission` = `cash.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004, BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, is not a UUID, or, for a caller with `cash.operate` and not `cash.read`, is another person's session. Answers `404` |
| 2 | Web | Shows the not-found state with a link to "Caja" |

#### Alternative Flows

**A1: A document voided while the session was open** (at Step 5) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The sale or receipt shows "Anulada" (or "Anulado") with its void's time; it is not in the figures; the page says its money was handed back from the drawer |

**A2: A closed session** (at Step 5) (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The figures as the close froze them, the count, the difference ("Cuadra", "Faltante de Q…", "Sobrante de Q…"), the notes and the entry; no action |

**A3: A document voided after the close** (at Step 5) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each listed document carries `voidedAfterClose`: true when it was annulled after the session's `closedAt` (the count's time, also while `EN_REVISION`) |
| 2 | Web | It shows "Anulada después del cierre"; the frozen figures still count it, and the note says its refund was paid outside the drawer |

**A4: The bank account of a deposit** (at Step 3) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit names its bank account (`bankAccount`) for a session holding `bank.read` and for the session's own cashier, who chose it; to anyone else the key is absent and the web shows "Banco", as a sale's `receivedIn.bankAccount` (TC-SAL-002-05) |

#### API Endpoint

`GET /api/v1/cash-sessions/{id}`: synchronous. Access: `@AuthenticatedOnly`, decided by the service. Answers the session's shape plus:

- `sales`: `[{ id, number, createdAt, receiverName, receivedIn (CASH, CARD, since slice 15b stage 3 MIXED with its `cashAmount` and `cardAmount`, BR-POS-012, and since T-PRICE stage 5 CREDIT: a SOCIO's credit sale, which adds to none of the session's figures), total, cashTendered, cashAmount, cardAmount, status, felStatus, voidedAt, voidedAfterClose }]`, every sale the session counts, in `createdAt` order (a shift holds a few hundred at most); `null` when the caller does not hold `sale.read` (L5 of the fix round, as `receipts`). The figures `cashSales` and `cardSales` are in every answer.
- `receipts`: `[{ id, number, createdAt, customer: { id, code, legalName }, amount, status, voidedAt, voidedAfterClose }]` in `createdAt` order; `null` when the caller does not hold `receipt.read` (the pattern of UC-SAL-002's `receipts`), `[]` when there are none. The figure `cashReceipts` is in every answer.
- `cashDeposits`: `[{ id, version, depositDate, bankAccount: { id, name, bankName }, amount, slipReference, status, afterClose (made after the session's close, UC-POS-004 A3), entry: { id, number, status }, reversal: { id, number } or null, voidReason, voidedAt, voidedBy, createdAt, createdBy, reconciliation }]` in `createdAt` order, a voided one included (`ANULADO`, not counted); `bankAccount` per A4; `version` is the `If-Match` of UC-POS-006. `reconciliation` (designed and built with 10a stage 2, 2026-11-26, the user's decision; BR-POS-002 as revised): `{ year, month, statementStatus }` of the bank statement whose live match holds the deposit's entry (`ABIERTO` while that month's reconciliation is open, `CERRADO` once closed), read through `treasury.api.BankReconciliations`, else `null`; in every answer that lists the deposit, whoever reads it (it names no bank account, only the month) (accepted with the fix round of 10a, 2026-11-27, security review INFO-3: the month and its state, no bank detail, so not gated on `bank.read` as the bank account's name is), so the page shows "Conciliado {mes}" or "Pendiente de conciliación" (the web's change comes with 10a's screens). **10a-2** (designed and built 2026-11-27, backend and web): each deposit also carries `credited` (cents, what it still credits its own bank account, BR-POS-009) and `corrections` (UC-POS-010's correction shape, newest first, `[]` when none).
- `depositAccounts`: `[{ id, name, bankName }]`, the company's active bank accounts in GTQ in name order, only when the caller may deposit now: the session's cashier while it is `ABIERTA`, or, once `CERRADA` with `toDeposit` above 0, its cashier or a holder of `cash.read` and `cash.operate` (the list UC-POS-004 accepts); `null` otherwise. No account number, ledger account or balance.

`ETag` is the version (a sale, a receipt or a deposit does not change it; the close does).

**Sample Response** `200`, `ETag: "1"`, the lists only

```json
{ "sales": [ { "id": "…", "number": "VTA-2026-000210", "createdAt": "2026-11-26T15:10:00Z", "receiverName": "Consumidor Final",
               "receivedIn": "CASH", "total": 8500, "cashTendered": 10000, "status": "EMITIDA", "felStatus": "CERTIFICADO",
               "voidedAt": null, "voidedAfterClose": false } ],
  "receipts": [ { "id": "…", "number": "REC-2026-000041", "createdAt": "2026-11-26T16:00:00Z",
                  "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A." },
                  "amount": 300000, "status": "CONTABILIZADO", "voidedAt": null, "voidedAfterClose": false } ],
  "cashDeposits": [ { "id": "…", "depositDate": "2026-11-26", "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial" },
                  "amount": 1000000, "slipReference": "BOL-778812", "status": "PENDIENTE_CONCILIACION",
                  "entry": { "id": "…", "number": "IN-2026-000052", "status": "POSTED" }, "createdAt": "2026-11-26T18:30:00Z" } ],
  "depositAccounts": [ { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-002-01 | Session page on screen | A session the spec opens as the seeded cashier with a float, a cash sale and a card sale at the counter, and a deposit | The cashier opens it from the counter's header | The figures (float, cash sales, deposits, expected; card sales apart), the two sales and the deposit with its entry's number | "Registrar depósito" and "Cerrar caja / arqueo" shown to the cashier; the treasurer sees the page without them; in `finally` the session is closed and the sales voided by the finance manager | e2e |
| TC-POS-002-02 | Body with documents and expected cash | An open session: float 50 000; cash sales 8 500 and 12 000; a card sale 30 000; a cash receipt 300 000; a deposit 100 000 | `GET /cash-sessions/{id}` as its cashier | `200`, `ETag` | `cashSales` 20500, `cardSales` 30000, `cashReceipts` 300000, `deposits` 100000, `expectedCash` 270500; the lists in order with their fields; `depositAccounts` the active GTQ bank accounts in name order and no number or ledger account; `pendingCertification` 0 | api |
| TC-POS-002-03 | Who sees it | Sessions of cashiers C1 and C2 (`CAJERO`); the accountant (`cash.read`) | `GET` C2's session as C1; as the accountant; C1's own as C1 | `404 RESOURCE_NOT_FOUND`; `200`; `200` | The accountant's answer has `depositAccounts` `null` (not its cashier) | api |
| TC-POS-002-04 | Bank accounts and receipts by permission (A4) | A session with a deposit and a cash receipt; its cashier (`CAJERO`: `receipt.read`, no `bank.read`), the treasurer (`bank.read`, `receipt.read`), the accountant (`cash.read`, `receipt.read`, no `bank.read`) | `GET` as each | `200` each | The cashier and the treasurer get `cashDeposits[0].bankAccount`; the accountant's has no `bankAccount` key; `receipts` listed for the three; a `VENTAS_AUX` cashier's own session answers `receipts` `null` and `cashReceipts` a figure | api |
| TC-POS-002-05 | Voided documents (A1, A3) | An open session with two cash sales; one voided by the finance manager while it is open; then the session closed; then the other voided | `GET` after each step | `200` | While open the first is `ANULADA` and out of `cashSales`; after the close the frozen `cashSales` is the second's total; after its void it is still frozen and the second has `voidedAfterClose` true | api |
| TC-POS-002-06 | Not found, tenant isolation, no permission | A session of tenant A; a user with neither code | `GET` it as a treasurer of B; a random id; `abc`; as the user with neither | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `cash.read` | | api |
| TC-POS-002-07 | The sale and the receipt name their session (UC-SAL-002, UC-SAL-008) | A cash sale and a cash receipt counted in a session; a sale on a bank account | `GET /sales/{id}` and `GET /receipts/{id}` of each | `200` | The counted ones carry `cashSession` `{ id, number }`; the bank sale `cashSession` `null`; a card sale `receivedIn` `{ kind: "CARD" }`; a cash sale with `cashTendered` 10000 answers `change` 1500 for a total of 8500 | api |
| TC-POS-002-09 | A deposit's reconciliation (10a stage 2) | A session with two deposits; a statement with a line for each | `GET` before any match; after the first deposit is matched; after the month's close; as the auditor, the accountant (no `bank.read`) and the cashier | `200` each | `reconciliation` `null` for both before; then `{ 2026, 11, ABIERTO }` for the first and `null` for the second, for each reader; after the close `CERRADO` | api |
| TC-POS-002-08 | Sales by permission and the orphaned cashier (L5, BR-POS-008; fix round) | A session of cashier C1 with a cash sale; a user with `cash.read` and no `sale.read` (a test profile); the accountant | `GET` as each; then C1 set inactive; then active again with a profile without `cash.operate` | The first `sales` `null` with `cashSales` a figure; the accountant's `sales` listed and `cashierOrphaned` `false`, then `true` twice | C1's own answer has `cashierOrphaned` `null` | api |

### UC-POS-003: Open a cash session

**Goal:** The cashier starts selling and collecting cash at a branch, with the float in the drawer.

**Description:** Opens a session at an active branch of the company with an opening float of 0 or more, 0 by default (c-10 (a)), numbered with the next `CAJ` of the year (BR-NUM-002). A person has at most one open session per branch (BR-POS-001); a second branch may have its own. Since slice 15b (BR-POS-010) the session is opened on a free active terminal of its branch (`terminalId`), and a session whose close waits for review no longer keeps its cashier from opening another at the branch (D1). Opening posts nothing: the float is cash the company already holds on the cash account (BR-POS-001). From then on the person's cash sales in Caja and card sales at that branch, and their cash receipts there, need and use this session (BR-POS-004; UC-SAL-003 E18, UC-SAL-009 E12).

**7d changes to built use cases** (their test cases are here, so those use cases keep their built status while 7d is designed, the precedent of UC-SAL-009):

- UC-SAL-003: the session (E18), the card form (A11, `CARD_RECEIVABLES`), `cashTendered` and `change`: TC-POS-003-05 to TC-POS-003-08, TC-POS-003-10, TC-POS-003-11.
- UC-SAL-009: a cash receipt's `branchId` and session (E12): TC-POS-003-05, TC-POS-003-09.
- UC-SAL-001, UC-SAL-002, UC-SAL-007, UC-SAL-008: `cashSession`, `receivedIn` `CARD`, `cashTendered`, `change`: TC-POS-002-07.
- UC-COA-006 and UC-COA-007: the two new roles: TC-POS-003-12.
- UC-SAL-004 and UC-SAL-010, the void of a counted document: TC-POS-005-08, TC-POS-005-09; UC-TRE-004 E6, a deposit sets `hasMovements`: TC-POS-004-02; UC-JRN-003 and UC-JRN-004, the documents `CASH_DEPOSIT` and `CASH_SESSION`: TC-POS-004-10, TC-POS-005-11.

The api tests that need certified sales live in `integrations` (`integrations.pos`), beside the sales' own, as UC-SAL's do (the simulated certifier is there).

| Field | Value |
|---|---|
| Primary Actor | Cashier |
| Trigger | "Abrir caja" on the counter or on "Caja"; picks the branch and the float; confirms |

**Preconditions:** Permission `cash.operate`; `dimension.read` for the branch picker. No open session of the person at that branch; a free active terminal at the branch.

**Postconditions (Success):** A session `ABIERTA` with its number, branch, terminal, cashier, opening date and time, and float. An `audit_event` `cash_session.open` (INFO) with the number, the branch's code, the terminal's code and the float.

**Rules:** BR-POS-001, BR-POS-004, BR-POS-007, BR-POS-010, BR-NUM-002, BR-APR-005

**Prototype:** POS38 `cashOpen38` L10990; classic `abrirCaja` L1191-1200 with its screen L1976-2018. Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Lock order:** the branch `FOR SHARE` → the terminal `FOR NO KEY UPDATE` → the advisory lock on (tenant, cashier, branch) → the `CAJ` counter → the insert ("Entities", "Cash terminals", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Abrir caja". The dialog "Apertura de caja" shows Sucursal (active branches; the branches where the user already has an open session are left out; proposed: the branch of the user's last session), "Caja" (the branch's free active terminals, UC-POS-012 A1; since slice 15b) and "Fondo inicial de efectivo (Q)" (0.00), and says that the float must be in the drawer and that the sales and cash receipts of the user at that branch will count in the session. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions` with `{ branchId, terminalId, openingFloat }` and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, unknown fields refused) |
| 4 | System | In one transaction: reads the branch `FOR SHARE` (an active branch of the company, E4); locks the terminal `FOR NO KEY UPDATE` (E7); takes the advisory lock on (tenant, user, branch); checks the user has no open session at the branch (E3) and no open session holds the terminal (E8); takes the next `CAJ` number of today's year in Guatemala; inserts the session `ABIERTA` with the opening date (today in Guatemala) and time (the clock); inserts the `audit_event` `cash_session.open`; stores the answer for the key. Commits |
| 5 | System | Answers `201` with the session (the detail's shape, UC-POS-002), `Location` and `ETag` |
| 6 | Web | Shows "Caja {CAJ} abierta. Ya puede registrar ventas y cobros." and the counter (or the session's page from "Caja") |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `cash.operate` |
| 2 | Web | A user without it sees no "Abrir caja" and no "Punto de venta" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on `branchId` and (slice 15b) `terminalId`; `INVALID_FORMAT` on a UUID or a non-integer float; `OUT_OF_RANGE` on `openingFloat` below 0 (`params.min` 0) or above 100 000 000 (`params.max`); `UNKNOWN_FIELD` on `number`, `status`, `cashierId`, `openedAt` or an unknown field. A missing `openingFloat` is 0 |
| 2 | Web | "El fondo no puede ser negativo." under the field |

**E3: Already open** (at Step 4) `POS_SESSION_ALREADY_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user has an open session at the branch, also when two openings run at once on two terminals (the advisory lock queues them; the unique open index is the backstop). Answers `409` with `params.session` (its number), `params.sessionId` and `params.status` (`ABIERTA`); nothing is saved and no number is kept. A session of the user whose close waits for review no longer refuses it (D1, slice 15b: before, `params.status` `EN_REVISION`) |
| 2 | Web | "Ya tiene la caja {CAJ} abierta en esta sucursal.", with a link to it |

**E4: The branch cannot be used** (at Step 4) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REFERENCE_NOT_FOUND` on `branchId` for an id that is not a branch of the company; `REFERENCE_INACTIVE` for an inactive branch. Answers `400` |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`, or not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body replay the stored `201`; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8: a create) |

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A change of the branch, the terminal or the `CAJ` counter held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E7: The terminal cannot be used** (at Step 4) `VALIDATION_FAILED`, `POS_TERMINAL_UNAVAILABLE` (BR-POS-010; slice 15b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a terminal of the company: `400 VALIDATION_FAILED` with `REFERENCE_NOT_FOUND` on `terminalId` (checked after the branch). An inactive terminal, or one of another branch: `422 POS_TERMINAL_UNAVAILABLE` with `params.reason` `INACTIVE` or `OTHER_BRANCH`. The database refuses both too (the session's guard) |
| 2 | Web | "La caja elegida está inactiva." or "La caja elegida es de otra sucursal.", and the terminals read again |

**E8: The terminal is taken** (at Step 4) `POS_TERMINAL_BUSY` (BR-POS-010; slice 15b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another `ABIERTA` session holds the terminal, also when two openings on it run at once (the second waits on the terminal's lock, then sees the first). Answers `409` with `params.terminal` (its code) and `params.session` (the number holding it); nothing saved, no number kept. The unique index `cash_session_terminal_open_key` is the backstop |
| 2 | Web | "La caja {código} está ocupada por la sesión {CAJ}. Elija otra." and the terminals read again |

#### Alternative Flows

**A1: Another branch** (at Step 4) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user has an open session at another branch: the new one opens; each counts what the user does at its own branch |

**A2: Another cashier at the same branch** (at Step 4) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another person has an open session at the branch: the new one opens on another terminal; each person's documents go to their own session (a drawer per cashier) |

**A3: A session of the user in review** (at Step 4) (BR-POS-001, BR-POS-010; D1, slice 15b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user's session at the branch waits for the review of its close: it frees its terminal and the branch, so the new session opens (on that terminal or another); the documents the user counts go to the new one |

#### API Endpoint

`POST /api/v1/cash-sessions`: synchronous. **`Idempotency-Key` required** (a create that takes a number). Body: `branchId`; `terminalId` (required since slice 15b); `openingFloat` (cents, optional, default 0).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "terminalId": "0193c1a0-2b00-7a10-8c01-0000000007e1", "openingFloat": 50000 }
```

**Sample Response** `201`, `Location: /api/v1/cash-sessions/{id}`, `ETag: "1"`: the session `CAJ-2026-000015`, `ABIERTA`, `openingFloat` 50000, every figure 0 but `expectedCash` 50000, the close's fields `null`, `sales`, `receipts` and `cashDeposits` `[]` (`receipts` `null` without `receipt.read`), `depositAccounts` the active GTQ bank accounts.

**Error codes:** `VALIDATION_FAILED` (400), `POS_SESSION_ALREADY_OPEN` (409), `POS_TERMINAL_UNAVAILABLE` (422), `POS_TERMINAL_BUSY` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-003-01 | Open on screen | The seeded cashier of the first demo company, no open session | "Punto de venta"; "Abrir caja"; a branch, a free terminal (since slice 15b), float 500.00; confirm | The notice with the CAJ number; the counter's header shows the session and "Efectivo esperado Q500.00" | In `finally` the cashier closes it with the count 500.00 (no difference) | e2e |
| TC-POS-003-02 | Open, number and audit | A new company; the cashier | `{ branchId, openingFloat: 50000 }`; then, with no float, at a second branch | `201` twice, `Location`, `ETag: "1"` | `CAJ-<year>-000001` and `-000002`; `ABIERTA`; `openingFloat` 50000, then 0; `cashier` the caller; `openingDate` today in Guatemala; one `audit_event` `cash_session.open` INFO each with `number`, `branch` and `openingFloat` in `after`; no journal entry | api |
| TC-POS-003-03 | One open per cashier and branch (E3, A1, A2; `params.status` since the fix round) | Cashier C1 with an open session at branch B1; cashier C2 | C1 opens at B1; C1 at B2; C2 at B1; two openings of C2 at B2 at once | `409 POS_SESSION_ALREADY_OPEN` with `session` and `sessionId`; `201`; `201`; one `201` and one `409` | The refused ones keep no `CAJ` number (the next opening takes the following one) | api |
| TC-POS-003-04 | Invalid body and branch | An inactive branch | No `branchId` (nor `terminalId`, since slice 15b); a `terminalId` `abc`; `openingFloat` −1; 100 000 001; `"abc"`; `"status": "CERRADA"`; an unknown field; a random branch id; the inactive branch | `400 VALIDATION_FAILED` for each | `REQUIRED` (twice), `INVALID_FORMAT`, `OUT_OF_RANGE` (`min` 0, `max`), `INVALID_FORMAT`, `UNKNOWN_FIELD` twice, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`; nothing saved | api |
| TC-POS-003-05 | Cash in Caja needs the author's open session (UC-SAL-003 E18, UC-SAL-009 E12, BR-POS-004) | The accountant (`sale.create`, `receipt.create`, `cash.operate`) with no session; a certified credit sale of a customer; a cashier's open session at branch B1 | As the accountant: a cash sale "Caja" at B1; a card sale at B1; a cash sale on a bank account (with `bank.read` granted by the test); a credit sale; a cash receipt at B1; a receipt by transfer. Then the accountant opens at B2 and sells cash at B1; opens at B1, sells cash, closes, sells cash again | `409 POS_SESSION_REQUIRED` with `params.branch` twice; `201` twice; `409 POS_SESSION_REQUIRED`; `201`; `409 POS_SESSION_REQUIRED` at B1 (the B2 session does not count, nor the cashier's); then `201`, then `409 POS_SESSION_REQUIRED` after the close | Each refusal saves nothing and takes no `VTA`, `REC` or entry number; the accepted cash sale names the accountant's session; as the owner role, a cash sale inserted with no session, with another cashier's session, with a session of another branch or with a closed one is refused, and (L6, fix round) one whose debit is not the `CASH` role's account | api |
| TC-POS-003-06 | A card sale (UC-SAL-003 A11, BR-POS-003) | An open session; the `CARD_RECEIVABLES` role on `112010103` | A `CONTADO` sale with `receivedIn` `{ kind: "CARD" }` | `201` | The sale entry's debit on `112010103`; `receivedIn.kind` `CARD`; `cashSession` set; the session's `cardSales` raised and `expectedCash` unchanged; `customer_balance` unchanged | api |
| TC-POS-003-07 | The card role is missing (UC-SAL-003 E10) | An open session; the `CARD_RECEIVABLES` role with no account | A card sale | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CARD_RECEIVABLES` | Nothing saved, no number taken | api |
| TC-POS-003-08 | Cash tendered and change (UC-SAL-003 E2) | An open session | A cash sale of 8 500 with `cashTendered` 10000; with 8500; with 8499; `cashTendered` on a card sale; on a credit sale | `201` twice (`change` 1500, then 0); `400` with `OUT_OF_RANGE` on `cashTendered` and `params.min` 8500; `NOT_ALLOWED_VALUE` on `cashTendered` twice | The tendered amount stored; the entry's debit is the total, not the tendered amount | api |
| TC-POS-003-09 | A cash receipt names its branch (UC-SAL-009) | The accountant with an open session at B1; a certified credit sale | `EFECTIVO` without `branchId`; with B1; `TRANSFERENCIA` with `branchId`; `EFECTIVO` with an inactive branch | `400 REQUIRED` on `branchId`; `201`; `400 NOT_ALLOWED_VALUE` on `branchId`; `400 REFERENCE_INACTIVE` | The `201` names the session (`cashSession`) and raises its `cashReceipts`; the receipt's entry unchanged (line 1 the cash account with no dimension, BR-SAL-019) | api |
| TC-POS-003-10 | A counter sale on screen | The seeded cashier with an open session; a product with stock | "Punto de venta"; add the product twice (one line, quantity 2); "Cobrar"; "Efectivo", 100.00 received; "Emitir factura"; then a second ticket paid by "Tarjeta" | The notice with the VTA number and the change; the header's "Efectivo esperado" raised by the first sale only | "Transferencia" not offered to the cashier (no `bank.read`); in `finally` the finance manager voids both and the session is closed | e2e |
| TC-POS-003-11 | The counter refuses without a session and below the total | The seeded cashier with no open session; then with one | Open "Punto de venta"; then a ticket with "Efectivo recibido" below the total | "Abrir caja" and no ticket; then "Emitir factura" disabled with the message of the cash received | | e2e |
| TC-POS-003-12 | The two new system roles (UC-COA-006, UC-COA-007) | A new company; the administrator | `GET /system-accounts`; `PUT CASH_DIFFERENCE` a company sub-account (UC-COA-005); `PUT CARD_RECEIVABLES` `112010103` | `200` with thirteen roles in the catalogue's order (sixteen since slice 19b stage 2, seventeen since slice 17-adj, the test counting today's) (`CASH_DIFFERENCE` and `CARD_RECEIVABLES` after `COST_OF_SALES`, before `ISR_WITHHELD`), both `account` `null`; `200` twice | `system_account.update` events; `PUT CASH_DIFFERENCE` with a bank account's ledger account is `422 COA_ACCOUNT_HELD` (BR-TRE-007) | api |
| TC-POS-003-13 | Idempotent replay, tenant isolation, no permission | A branch of tenant A; the auditor (`cash.read` only) | The same key and body twice; the same key with another body; no key; as a user of B naming A's branch; as the auditor | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key`; `400 REFERENCE_NOT_FOUND` on `branchId`; `403 AUTH_FORBIDDEN` with `cash.operate` | One session and one number | api |
| TC-POS-003-14 | The counted document's author holds `cash.operate` (L1, BR-POS-004; fix round) | Cashier C1 with an open session at B1 and a certified credit sale of a customer; then C1's profile changed to one without `cash.operate` (with `sale.create` and `receipt.create`) | As C1: a cash sale at B1; a card sale; a cash receipt at B1; a cash sale on a bank account and a credit sale | `403 AUTH_FORBIDDEN` with `params.permission` `cash.operate` three times; the last two not refused for it | Nothing saved, no number taken by the refusals | api |
| TC-POS-003-15 | Enter at the counter (P1 of the parity check) | The seeded cashier with an open session; two products whose codes one text contains (one exactly) | Type the exact code and Enter; then a text two products contain and no code equals, and Enter | The exact product added to the ticket; then "Hay varios productos…" and nothing added | The list stays open for the choice | e2e |
| TC-POS-003-16 | On a terminal (E7, E8; slice 15b) | Terminals `CAJA-01` at B1 and at B2, `CAJA-09` at B1 deactivated; cashiers C1 and C2 and the accountant | C1 names a random terminal; `CAJA-09`; B2's terminal; then B1's `CAJA-01`; `GET /cash-sessions?terminalId=` B1's, B2's and `x`; C2 on B1's `CAJA-01`; C2 and the accountant at once on a new `CAJA-02`; then, as the owner role, a session with no terminal, on the inactive one, on another branch's, a second on the taken one, and a session's terminal changed | `400` with `REFERENCE_NOT_FOUND` on `terminalId`; `422 POS_TERMINAL_UNAVAILABLE` with `reason` `INACTIVE`, then `OTHER_BRANCH`; `201` with `terminal` `{ id, code, name }`; C1's session, none, `400 QUERY_PARAM_INVALID`; `409 POS_TERMINAL_BUSY` with `terminal` and `session`; one `201` and one `409 POS_TERMINAL_BUSY`; the database refuses each (`BR-POS-010`, `cash_session_terminal_open_key`, `BR-POS-001`) | The refusals keep no `CAJ` number; `cash_session.open` names the terminal's code | api |
| TC-POS-003-17 | A session in review frees its terminal and its cashier's branch (A3; D1) | C1's session on `CAJA-01` at B1 counted 15 000 short, above the limit | C1 opens at B1 on `CAJA-01` again; then sells cash | `201`; the sale counted in the new session | The session in review stays `EN_REVISION` | api |

### UC-POS-004: Deposit cash to a bank account

**Goal:** The cashier takes cash out of the drawer to the bank, and the books show it in the bank at once.

**Description:** Records a deposit from the cashier's open session into one of the company's active bank accounts in GTQ, from the list the server gives the session's cashier (BR-POS-002), for 1 cent up to the session's document cash (its live cash sales and cash receipts less its deposits: the expected cash without the float, which stays in the drawer; M1 (a) of the fix round), with the deposit slip's reference. In one transaction it posts its entry `IN` through `ledger.api.Postings` (debit the bank account's ledger account, credit the `CASH` role's account, both with the session's branch), marks the bank account as having movements (BR-TRE-008), and lowers the session's expected cash. The deposit stays `PENDIENTE_CONCILIACION`; the bank reconciliation (UC-TRE-011, built with increment 10a) matches it, and UC-POS-002 shows that state beside it. It is not a bank movement (BR-TRE-004): it is not listed among them, and shows in the bank account's balance and general ledger. **Slice 14e** (BR-POS-015): the entry's line 1 debits the account the role `CASH_IN_TRANSIT` names, not the bank's (`SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_IN_TRANSIT` when unnamed); the bank account is still named, held `FOR SHARE` and checked active, but no longer marked used (its confirmation marks the account the bank credited, BR-TRE-008); the deposit is `EN_TRANSITO` until UC-POS-021 confirms it.

**Why no `bank.read`** (the user asked to decide): of the profiles holding `cash.operate`, only `ADMIN` holds `bank.read` (`CAJERO`, `VENTAS_AUX` and `CONTADOR` do not), so requiring it would leave every cashier unable to deposit. Instead the server limits the choice: `depositAccounts` (UC-POS-002) lists the active GTQ bank accounts by name and bank only, to the session's own cashier while it is open, and the deposit accepts only one of them. The decisions of 2026-11-25 stand: a cash sale or a receipt naming a bank account still needs `bank.read` (UC-SAL-003 E17, UC-SAL-009 E4), and every answer names a bank account only to `bank.read` (TC-SAL-002-05, M1) or, for a deposit, to the cashier who chose it (UC-POS-002 A4).

**A mistaken deposit** (the user's decision, 2026-11-26): while the session is open another person who reads every session voids it (UC-POS-006) and the cashier records it again; after the close, one the bank credited otherwise is corrected (UC-POS-010, built with increment 10a-2). Its entry is never voided from the journal (BR-JRN-014, UC-JRN-004 E10). **The only route for cash to the bank** (the user's decision, 2026-11-26): a bank movement may no longer post against the cash account (BR-TRE-005 as revised; UC-TRE-007 E4, TC-POS-004-11); since the fix round (M1 (a)) the float is not depositable, so the cashier deposits a session's document cash before its close; cash left in the safe after a close (undeposited document cash, an overage) is deposited from the closed session itself (A3, the user's decision 2026-11-26, "Deposit from a closed session").

| Field | Value |
|---|---|
| Primary Actor | Cashier |
| Trigger | "Registrar depósito" on the session's page; fills it; confirms |

**Preconditions:** Permission `cash.operate`. The caller's own open session. The `CASH` role names an account. An open period for today.

**Postconditions (Success):**

- A deposit `PENDIENTE_CONCILIACION` of the session, with its bank account, debit and credit accounts, date, amount and slip reference.
- Its entry `POSTED`: type `IN`, origin `SALES`, document `CASH_DEPOSIT`, purpose `MAIN`, the next `IN` number of the year, `reference` the slip reference, dated today.
- The session's expected cash lower by the amount; the bank account's `has_movements` set.
- An `audit_event` `cash_deposit.record` (INFO) with the session's number, the bank account's name, the amount, the slip reference and the entry's number; the ledger's `journal_entry.post`.

**Rules:** BR-TRE-018, BR-POS-001, BR-POS-002, BR-POS-007, BR-TRE-002, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005

**Prototype:** POS38 `deposit38` L10993. Deliberate differences: the parity table "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → the bank account (`markUsed` on its first movement, else `FOR SHARE`) → `Postings.post` (the `IN` counter) ("Entities", "Lock order").

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the deposit's slip is claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) on its bank account as `DEPOSITO`, after the bank account is locked and before the entry (E11).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Registrar depósito". The dialog shows "Efectivo esperado en caja" and "Disponible para depositar" (the document cash: the expected cash less the float) and asks Cuenta bancaria (`depositAccounts`), Monto del depósito (Q), Número de boleta; it says the deposit posts at once to the bank account and stays pending bank reconciliation. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits` with `{ bankAccountId, amount, slipReference }` and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, the reference's characters, unknown fields refused) |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` by its id; checks it is the caller's (E4) and `ABIERTA` (E5); computes its document cash (cash sales and cash receipts less deposits) and checks the amount is not above it (E3) |
| 5 | System | Reads the bank account (`BankAccounts.find`): the company's, active, in GTQ (E6); on its first movement `markUsed(id, ledgerAccountId)`, else read again `FOR SHARE` and checked active and on the same ledger account (BR-TRE-008). Reads the `CASH` role's account (E7) |
| 6 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks (BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001): dated today in Guatemala; `reference` the slip reference; `concept` "Depósito de caja {CAJ} · {nombre de la cuenta bancaria}", cut at 200; line 1 the debit of the amount on the bank account's ledger account (description "Boleta {referencia}"), line 2 the credit on the cash account (description "Efectivo de caja {CAJ}"), both with the session's branch and no other dimension (BR-DIM-002) |
| 7 | System | Inserts the deposit with its entry and accounts; inserts the `audit_event` `cash_deposit.record`; stores the answer for the key. Commits |
| 8 | System | Answers `201` with the session (UC-POS-002's shape, its `cashDeposits` holding the new one), `Location: /api/v1/cash-sessions/{id}` and `ETag` |
| 9 | Web | Shows "Depósito de Q… registrado con la partida {IN}, pendiente de conciliación bancaria." and the page |

#### Error Flows

Every refusal saves nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `cash.operate` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on `bankAccountId`, `amount`, `slipReference`; `INVALID_FORMAT` on a UUID, a non-integer amount, or `slipReference` with a character outside letters, digits, dashes, slashes and spaces; `TOO_LONG` on `slipReference` over 30; `OUT_OF_RANGE` on `amount` below 1 or above 1 000 000 000 000; `UNKNOWN_FIELD` on `depositDate`, `status`, `entryId` or an unknown field |
| 2 | Web | "Indique el número de boleta." under the field |

**E3: Above the document cash** (at Step 4) `POS_DEPOSIT_ABOVE_EXPECTED` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The amount is above the session's document cash computed under its lock (its cash sales and cash receipts less its deposits, without the float; also when a void lowered it since the page was read). Answers `422` with `params.available` (the document cash, cents, since the fix round; it replaces `expected`) and `params.amount` |
| 2 | Web | "El depósito no puede pasar del efectivo de las ventas y cobros de la caja (Q…); el fondo inicial queda en la caja." and keeps the dialog |

**E4: Not the cashier's session** (at Step 4) `POS_SESSION_NOT_OWN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session was opened by another person and is open (a closed one takes the deposit of a holder of `cash.read`, A3). For a caller holding `cash.read`, who can see it, answers `403` with `params.cashier` (the cashier's name); for a caller without `cash.read`, `404 RESOURCE_NOT_FOUND`, as UC-POS-002 E2 |
| 2 | Web | The page shows no "Registrar depósito" to anyone but its cashier |

**E5: The session is closed** (at Step 4) `POS_SESSION_NOT_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session's close waits for review, `EN_REVISION` (BR-POS-007). Answers `409` with `params.status`; nothing changes. A `CERRADA` session takes a deposit up to what remains to deposit (A3; E3 above it) |
| 2 | Web | Reloads the session |

**E6: The bank account cannot be used** (at Step 5) `VALIDATION_FAILED` (BR-POS-002, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `bankAccountId`: `REFERENCE_NOT_FOUND` for an id that is not a bank account of the company; `REFERENCE_INACTIVE` for an inactive one, or one found inactive or on another ledger account once locked; `REFERENCE_NOT_ALLOWED` for one in another currency (none can exist until increment 10). Answers `400` |

**E7: The cash account is missing** (at Step 5) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The `CASH` role names no account. Answers `422` with `params.role` `CASH` |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E8: The posting is refused** (at Step 6) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for today (`409`); the period closed (`409`, `year`, `month`); the bank's ledger account or the cash account inactive (`422`, its code); an account that requires a cost centre, business line or project the deposit does not carry (`422`, `line` 1 the bank account, 2 the cash account) Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the ledger's message for the code |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5. A replay answers the stored `201`: no second deposit, entry or number |

**E10: Waited too long for a lock** (at Steps 4 to 7) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale, receipt or void of the session, a writer of the bank account, the `IN` counter or a close of the period held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E11: Slip already used** (since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The slip is held on the bank account as a `DEPOSITO` by another live document (a deposit of any session, a bank movement, a receipt by deposit): `409` with `params.documentType` and `params.documentId`; nothing is saved |

#### Alternative Flows

**A1: The whole document cash** (at Step 4) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An amount equal to the document cash leaves the expected cash at the float; a later sale raises it again |

**A2: A bank account with movements already** (at Step 5) (BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account is read `FOR SHARE` and checked active and on the same ledger account; `has_movements` stays set |

**A3: A deposit from a closed session** (at Steps 1 to 7) (BR-POS-002; the user's decision 2026-11-26, "Deposit from a closed session")

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a `CERRADA` session whose "Por depositar" (`toDeposit`) is above 0, its cashier or a holder of `cash.read` and `cash.operate` clicks "Registrar depósito"; the dialog shows "Por depositar" as the most it takes |
| 2 | System | Step 4 runs on the closed session: the caller is its cashier, or holds `cash.read` (E4 otherwise); under the session's lock it reads what remains to deposit (`cash_session_to_deposit`: the counted cash less the opening float, less the deposits made after the close and not voided; so the documents' cash, plus an overage or less a shortage, never the float) and refuses above it with E3 (`params.available` that remainder). Steps 5 to 7 as for an open session: the same entry (`IN`, debit the bank account's ledger account, credit the `CASH` role's account, the session's branch), dated today; the deposit is marked `afterClose`. The session's frozen figures, `deposits` included, never change: its `toDeposit` falls by the amount |
| 3 | System | A session `EN_REVISION` takes no deposit (E5): its count is not settled yet |

**Why the count above the float** (Claude's choice; the user asked for "document cash plus an overage, less its live deposits, never the float"): the remainder is the cash the count found above the float, `counted_cash - opening_float`, which equals the documents' cash less the deposits before the close, plus the difference; so an overage is added as asked and a shortage is taken away, since that cash is not in the safe and depositing it would credit the cash account for money that is not there.

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits`: synchronous. **`Idempotency-Key` required** (it posts to a bank account: `API_CONVENTIONS.md`, section 8). **No `If-Match`:** it creates a deposit and writes nothing of the session; its check runs under the session's lock, as a receipt's does under its sales'. Body: `bankAccountId`, `amount` (cents), `slipReference` (1 to 30). Answers `201` with the session and `Location` the session's URL (a deposit has no page of its own).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "bankAccountId": "0193c3b0-2b00-7a10-8c01-0000000000b1", "amount": 1000000, "slipReference": "BOL-778812" }
```

**Sample Response** `201`, `Location: /api/v1/cash-sessions/{id}`, `ETag: "1"`: the session with `deposits` 1000000 more and `expectedCash` 1000000 less, its `cashDeposits` list holding the new one with `entry` `{ "number": "IN-2026-000052", "status": "POSTED" }`. The entry: line 1 debits `111020101` 1000000, line 2 credits `111010101` 1000000, both with the session's branch.

**Error codes:** `VALIDATION_FAILED` (400), `POS_DEPOSIT_ABOVE_EXPECTED` (422), `POS_SESSION_NOT_OWN` (403), `POS_SESSION_NOT_OPEN` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-004-01 | Deposit on screen | The seeded cashier with an open session holding a cash sale; a seeded active bank account | "Registrar depósito"; the account, an amount below the expected cash, a slip number unique to the run; confirm | The notice with the IN number; the deposit listed "Pendiente de conciliación"; "Efectivo esperado" lower | In `finally` the session is closed with the count of the rest | e2e |
| TC-POS-004-02 | The deposit posts and marks the bank account (UC-TRE-004 E6) | An open session with expected 500 000; a bank account in GTQ with no movements | `amount` 300000 | `201` | The entry `IN-<year>-…` `POSTED`, origin `SALES`, `document` `{ CASH_DEPOSIT, id, MAIN }`, `reference` the slip, dated today: line 1 debit 300000 on the bank's ledger account, line 2 credit on the `CASH` role's account, both with the branch; `expectedCash` 200000; the bank account's `hasMovements` true and UC-TRE-004 then refuses a change of its ledger account; UC-TRE-005 lists no bank movement for it; `audit_event` `cash_deposit.record` INFO with the fields of the postconditions | api |
| TC-POS-004-03 | Above the document cash (E3, A1) | An open session of float 0 with cash sales of 100 000 | 100 001; 100 000; then 1; two deposits of 60 000 at once on a new such session | `422 POS_DEPOSIT_ABOVE_EXPECTED` with `available` 100000 and `amount` 100001; `201` (expected 0); `422` with `available` 0; one `201` and one `422` with `available` 40000 | The refused ones saved nothing and took no `IN` number | api |
| TC-POS-004-04 | Not the cashier's, closed (E4, E5) | Cashier C1's open session; C2 (`CAJERO`); the accountant (`cash.read`, `cash.operate`); a closed session of C1 | A deposit on C1's session as C2; as the accountant; on the closed one as C1 | `404 RESOURCE_NOT_FOUND`; `403 POS_SESSION_NOT_OWN` with `cashier`; `422 POS_DEPOSIT_ABOVE_EXPECTED` with `available` 0 (a closed session takes only what remains to deposit, A3, 2026-11-26) | Nothing saved | api |
| TC-POS-004-05 | Body and bank account (E2, E6) | An inactive bank account | No `bankAccountId`, `amount` or `slipReference`; `amount` 0; `slipReference` with `#`; of 31; `"depositDate": …`; a random bank account; the inactive one | `400 VALIDATION_FAILED` for each | The field codes of E2 and E6 on their fields; every error of a body in one answer | api |
| TC-POS-004-06 | The posting is refused (E7, E8) | The `CASH` role with no account; then named; today's period closed; then open; the bank's ledger account set to require a cost centre | A deposit each time | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH`; `409 JRN_PERIOD_CLOSED`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 | No deposit, number or `hasMovements` by a refusal | api |
| TC-POS-004-07 | Idempotent replay and audit | An open session | The same key and body twice; the same key with another body; no key | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One deposit, one entry, one `IN` number, one `cash_deposit.record` | api |
| TC-POS-004-08 | Tenant isolation and no permission | A session and a bank account of tenant A; the treasurer (`cash.read`, no `cash.operate`) | A deposit on A's session as a cashier of B; on B's own session naming A's bank account; as the treasurer on a session of A | `404 RESOURCE_NOT_FOUND`; `400` with `REFERENCE_NOT_FOUND` on `bankAccountId`; `403 AUTH_FORBIDDEN` with `cash.operate` | Nothing saved in either tenant | api |
| TC-POS-004-09 | The database keeps the deposit and its entry | A deposit of a session | As the owner role, each refused at commit or at once: a deposit above the expected cash; on a closed session; by another user than the cashier; its amount, account or reference changed; a delete; an entry whose debit is another account, whose credit is not the cash role's account, or of another amount, type or date; the entry voided alone by SQL; an entry inserted naming the deposit; a deposit whose bank account has `has_movements` false | The database refuses each | The guards and the deferred checks name the failure | api |
| TC-POS-004-11 | A bank movement may not use the cash account (UC-TRE-007 E4, BR-TRE-005 as revised 2026-11-26) | The `CASH` role on `111010101`; an active bank account; the treasurer | A `DEPOSITO` against `111010101`; a `NOTA_DEBITO_BANCARIA` against it; a `DEPOSITO` against "Depósitos en tránsito" | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` twice; `201` | Nothing saved by the refusals; as the owner role the movement's counterpart check refuses the cash account too; the session's deposit (TC-POS-004-02) is the route | api |
| TC-POS-004-12 | The float is not deposited (M1 (a), BR-POS-002; fix round) | An open session of float 50 000 with a cash sale of 20 000 and a cash receipt of 10 000 | 30 001; 30 000; then 1; as the owner role, a deposit of 1 inserted into a session with only its float | `422` with `available` 30000; `201` (`expectedCash` 50000, the float); `422` with `available` 0; the database refuses it | Nothing saved by the refusals (a deposit on a session in review: TC-POS-005-14) | api |
| TC-POS-004-13 | A deposit from a closed session (A3, BR-POS-002; 2026-11-26) | The `CASH_OVERAGE` role named (slice 15b stage 4); sessions of float 10 000 with a cash sale of 50 000: one closed balanced, one closed 2 000 short (within the limit), one 3 000 over; one in review | On the balanced one: its cashier 50 001, then 30 000; the treasurer 20 000, then 1; another `CAJERO`; the auditor; the short one 48 001; the over one 53 001; the one in review; as the owner role a deposit above the remainder | `422 POS_DEPOSIT_ABOVE_EXPECTED` with `available` 50000; `201`; `201`; `422` with `available` 0; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; `422` with `available` 48000 (the shortage taken away); `422` with 53000; `409 POS_SESSION_NOT_OPEN` with `EN_REVISION`; the database refuses it | `toDeposit` 50000, 20000, then 0; each entry `IN`, debit the bank, credit cash; the frozen `deposits` and `expectedCash` unchanged; each deposit `afterClose` true | api |
| TC-POS-004-14 | A deposit from a closed session on screen (A3) | The seeded cashier's session with a cash sale, closed balanced by the spec | The cashier opens the closed session; "Registrar depósito" of all of "Por depositar"; confirm | The notice with the IN number; "Por depositar" Q0.00 and no "Registrar depósito" | | e2e |
| TC-POS-004-10 | The journal does not void it (UC-JRN-003, UC-JRN-004) | A deposit's entry | `GET /journal-entries/{its entry}`; `POST /journal-entries/{it}/void` with `journal.void` | `200` with `document` `{ CASH_DEPOSIT, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `CASH_DEPOSIT` | The entry and the deposit unchanged | api |
| TC-POS-004-15 | A slip once per bank account (E11, BR-TRE-018) | A live deposit with slip `B-1` to account A | Another deposit `b-1` to A; void the first, then `B-1` to A | `409 TRE_REFERENCE_DUPLICATE` with the first deposit's type and id; `200`, `201` | One deposit after the refusal | api |

### UC-POS-005: Close a cash session

**Goal:** The cashier counts the drawer and closes the session; any shortage or overage is in the books at once.

**Description:** The cashier of an open session, or a supervisor for an orphaned one (A5, BR-POS-008), sends the cash counted (arqueo) and the expected cash the screen showed (BR-POS-006). In one transaction, under the session's lock: the expected cash is computed and must equal what the screen showed (E3); no counted sale may still be pending certification or cancellation (E5); the session's float, cash sales, cash receipts, shortage repayments (since slice 15b stage 5, BR-POS-014), card sales, deposits, expected cash, count and difference (counted − expected) are frozen; a non-zero difference needs a note and posts one entry through `ledger.api.Postings`: a shortage (faltante) `EG`, crediting the `CASH` role's account and debiting the `CASH_DIFFERENCE` role's (since slice 15b stage 4 the shortage is the company's, `shortageBearer` `COMPANY`, BR-POS-013); an overage (sobrante) `IN`, debiting cash and crediting the `CASH_OVERAGE` role's account (since slice 15b stage 4; `CASH_DIFFERENCE` before), both lines with the session's branch and the dimensions the close names. So the ledger's cash moves as the drawer did. A difference whose absolute value is above the company's limit (UC-POS-008; Q100.00 by default) posts nothing: the session becomes `EN_REVISION` with the count frozen, and a second person confirms or rejects it (A6, UC-POS-007, BR-POS-007). After the count the session's figures never change (but a rejection's, which discards the count): a counted document voided later is reversed outside it (BR-POS-005).

**Why the hold while a sale is pending certification:** a counted cash sale still `PENDIENTE` may be rejected (BR-SAL-011, BR-SAL-013). Rejected after the close, its reversal would lower the ledger's cash while the cash stays in the counted drawer, and the corrected invoice issued in the next session would count the same cash again as a false shortage. Rejected before the close, it drops out of the expected cash and the drawer still holds the money for the corrected sale. Held, as a period's close is held by such sales (BR-PER-005). The certifier usually answers within the request; the worker settles the rest. **A pending cancellation holds it too** (L3 of the fix round, the user's call): a counted sale `ANULACION_PENDIENTE` is cancelled or kept by the certifier; cancelled before the close, it drops out of the expected cash (the refund leaves the drawer), after the close it is reversed outside the drawer, so the close waits for the answer as the period's close does (ADR-0018, amendment 1 (b)). What operations do when the certifier is down: "Module Overview", "When the certifier is down".

**Open question for the accountant:** see "Module Overview".

| Field | Value |
|---|---|
| Primary Actor | Cashier |
| Trigger | "Cerrar caja / arqueo" on the session's page or the counter; counts; confirms |

**Preconditions:** Permission `cash.operate`. The caller's own open session (or, with `cash.read`, an orphaned one: A5), with no counted sale pending certification or cancellation. For a non-zero difference within the limit: the `CASH` role and the difference's role (`CASH_DIFFERENCE` for a shortage, `CASH_OVERAGE` for an overage, BR-POS-013) name accounts, and an open period for today; above it, an open period for today (A6).

**Postconditions (Success):**

- The session `CERRADA` (or `EN_REVISION` above the limit, A6) with its frozen figures, `counted_cash`, `difference`, `close_notes`, `closed_at`, `closed_by`, `close_date`, the close's dimensions, and `version` one higher; a shortage closed `CERRADA` has `shortage_bearer` `COMPANY` (BR-POS-013, slice 15b stage 4).
- With a difference within the limit: its entry `POSTED` (type `EG` or `IN`, origin `SALES`, document `CASH_SESSION`, purpose `MAIN`, the next number of its type for the year, `reference` the CAJ number, dated today).
- An `audit_event` `cash_session.close`, CRITICAL with a difference and INFO without (BR-AUD-002), with the number, the status it leaves (`CERRADA` or `EN_REVISION`), the float, the four totals, the expected and counted cash, the difference, the limit, the notes, the shortage's bearer (`COMPANY` for a shortage closed `CERRADA`, else `null`; slice 15b stage 4) and the entry's number (`null` in review); the ledger's `journal_entry.post`.
- No more document can be counted in the session (BR-POS-004).

**Rules:** BR-POS-001, BR-POS-005, BR-POS-006, BR-POS-007, BR-POS-008, BR-POS-013, BR-SAL-011, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** POS38 `closeCash38` L10994; classic `cerrarCaja` L1218-1228 with `hacerCerrarCaja` L2019-2030. Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → its documents read → with a difference, `Postings.post` (the `EG` or `IN` counter) ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cerrar caja / arqueo". The dialog shows "Efectivo esperado", "Tarjetas · Depósitos" for reference, and asks "Conteo físico de efectivo (Q)"; as the user types it shows the difference ("Cuadra", "Faltante de Q…", "Sobrante de Q…") and, with a difference, "Observaciones" (required) and Centro de costo, Línea de negocio and Proyecto (each proposed from the default of the account the difference posts to, UC-COA-004: `CASH_DIFFERENCE` for a shortage, `CASH_OVERAGE` for an overage since slice 15b stage 4, a picker the user has not changed following the sign as the count is typed; for who may read the chart, and required where that account requires it). It says a difference within the limit posts at once, a shortage to "Diferencias de caja" borne by the company and an overage to "Sobrantes de caja", and is logged as critical, and the session cannot be reopened. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/close` with `{ countedCash, expectedCash, notes, costCenterId, businessLineId, projectId }`, `If-Match: "<version>"` and an `Idempotency-Key` |
| 3 | System | Validates the body |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` by its id; checks it is the caller's, or an orphaned one closed by a holder of `cash.read` (E4, A5), and `ABIERTA` (E7), then the version (E8); reads its documents (every writer of a counted document holds the session `FOR SHARE`, so they are all committed or not); checks no counted sale is `PENDIENTE` or `ANULACION_PENDIENTE` (E5); computes its totals and expected cash and checks the expected cash equals the body's (E3); computes the difference; with a difference checks the notes (E2); reads the company's limit (its `cash_setting` row `FOR SHARE`, 10 000 cents without one): above it, A6 |
| 5 | System | With a difference: reads the `CASH` role's account and the difference's role's (BR-POS-013: `CASH_DIFFERENCE` for a shortage, which the company bears, `CASH_OVERAGE` for an overage; only that role, E6) and the close's dimensions (active values of the company, E9); posts the entry through `Postings.post` with UC-JRN-001's checks: dated today in Guatemala; `reference` the CAJ number; `concept` "Faltante de caja {CAJ} · {cajero}" or "Sobrante de caja {CAJ} · {cajero}", cut at 200; line 1 the cash account (a credit for a shortage, a debit for an overage), line 2 the role's account on the other side, both for the absolute difference, with the session's branch and the close's dimensions, nothing filled in (BR-DIM-002) |
| 6 | System | Updates the session to `CERRADA` with the frozen figures, the count, the difference, the notes, who and when, the dimensions and the entry, and for a shortage `shortage_bearer` `COMPANY` (BR-POS-013), raising its version; inserts the `audit_event` `cash_session.close`; stores the answer for the key. Commits |
| 7 | System | Answers `200` with the session (UC-POS-002's shape) and the new `ETag` |
| 8 | Web | Shows "Caja {CAJ} cerrada: cuadra." or "Caja {CAJ} cerrada con un faltante (sobrante) de Q…; se registró la partida {número}." (or, A6, "El cierre de la caja {CAJ} quedó pendiente de revisión: la diferencia de Q… supera el límite de Q….") and the session's page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `cash.operate` |

**E2: Invalid body** (at Steps 3 and 4) `VALIDATION_FAILED` (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on `countedCash` and `expectedCash`; `INVALID_FORMAT` on a non-integer amount or a UUID; `OUT_OF_RANGE` on `countedCash` below 0 or above 100 000 000 000; `TOO_LONG` on `notes` over 500; `UNKNOWN_FIELD` on `difference`, `status` or an unknown field. At step 4, with a difference, `REQUIRED` on a missing or blank `notes` |
| 2 | Web | "Ingrese el efectivo contado."; "Explique la diferencia." |

**E3: The expected cash changed** (at Step 4) `POS_EXPECTED_CHANGED` (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The expected cash computed under the lock differs from the body's (a sale, receipt or void since the screen was read, perhaps from another tab). Answers `409` with `params.expected` (cents, now) |
| 2 | Web | Shows the new expected cash and asks the cashier to count again before closing |

**E4: Not the cashier's session** (at Step 4) `POS_SESSION_NOT_OWN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-004 E4: `403` with `params.cashier` for a caller with `cash.read` while the cashier can still close it (an active user holding `cash.operate`; else A5), else `404` |

**E5: Sales pending certification or cancellation** (at Step 4) `POS_SALES_PENDING_CERTIFICATION` (BR-POS-006, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale the session counts is still `PENDIENTE` or, since the fix round (L3), `ANULACION_PENDIENTE`. Answers `409` with `params.count` |
| 2 | Web | "Hay {n} venta(s) pendientes de certificar o de anular: la caja se podrá cerrar cuando el certificador responda." with the sales listed on the page |

**E6: A system account is missing** (at Step 5) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-POS-006, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With a difference, the `CASH` role or the difference's role (`CASH_DIFFERENCE` for a shortage, `CASH_OVERAGE` for an overage since slice 15b stage 4, BR-POS-013) names no account. Answers `422` with `params.role`. A close without a difference needs none, and a close names no role it does not post to |
| 2 | Web | Says the system account "Diferencias de caja", "Sobrantes de caja" (or "Caja") is missing and, for `account.update`, points to "Cuentas del sistema" (UC-COA-007); the cashier keeps the count and tries again once it is named |

**E7: Already closed** (at Step 4) `POS_SESSION_NOT_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `CERRADA` or `EN_REVISION`, also when two closes run at once and the other got there first. Answers `409` with `params.status` |

**E8: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the session's version while it is still `ABIERTA`: `412` with `params.current`. No `If-Match`: `428` |

**E9: The posting is refused** (at Step 5) `VALIDATION_FAILED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-DIM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close dimension that is not a value of the company (`400`, `REFERENCE_NOT_FOUND`) or is inactive (`REFERENCE_INACTIVE`); the ledger's answer, unchanged: no period for today (`409`); the period closed (`409`); an account inactive (`422`); an account that requires a dimension the close does not name (`422`, `line` 1 the cash account, 2 the difference account) Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Marks the dimension the account requires and keeps the count |

**E10: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5. A replay answers the stored `200`: no second entry |

**E11: Waited too long for a lock** (at Steps 4 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale, receipt, void or deposit of the session, the counter or a close of the period held past the lock timeout: nothing changes, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: The drawer balances** (at Step 4) (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The difference is 0: no entry, no notes needed (they are kept if sent), no system account read; the event `cash_session.close` is INFO |

**A2: An overage** (at Step 5) (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The count is above the expected cash: the entry is `IN`, debiting the cash account and crediting the `CASH_OVERAGE` role's account (since slice 15b stage 4, BR-POS-013; the `CASH_DIFFERENCE` account before); the session has no bearer |

**A3: The expected cash is below zero** (at Step 4) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A counted document was voided after its cash was deposited: the expected cash is negative and the close runs the same way; the difference is the count less it (a refund paid from outside the drawer shows as an overage, and the note says so) |

**A4: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A5: A supervisor closes an orphaned session** (at Step 4) (BR-POS-008, fix round 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A holder of `cash.read` and `cash.operate` opens a session whose page says its cashier is orphaned (`cashierOrphaned`), counts the drawer and closes it with "Cerrar caja / arqueo" |
| 2 | System | The cashier is no longer an active user of the company or no longer holds `cash.operate` (`auth.api.UserGrants`, read under the session's lock): the close runs as the cashier's would, `closed_by` the supervisor; the same limit applies, and a close above it waits for a third person (UC-POS-007 E4). While the cashier can still close it, E4 |

**A6: The difference is above the limit** (at Steps 4 to 6) (BR-POS-007, fix round 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The difference's absolute value is above the company's limit: no system account is read and nothing posts; the close's dimensions are checked (E9's field codes) and the period of today is checked and held shared (`Postings.checkPeriod`: E9's `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`), so the period cannot close while the session waits (BR-PER-005); the session becomes `EN_REVISION` with the frozen figures, the count, the notes, who and when, the close date and the dimensions; `cash_session.close` CRITICAL with `status` `EN_REVISION` and the limit. The answer is `200` with the session |
| 2 | Web | "El cierre de la caja {CAJ} quedó pendiente de revisión: la diferencia de Q… supera el límite de Q…."; the page shows "Pendiente de revisión" |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/close`: synchronous. `@RequiresPermission("cash.operate")`; the service requires `cash.read` too for an orphaned session of another person (A5). **`If-Match` required** (an action). **`Idempotency-Key` required** (it may post an entry). Body: `countedCash` (cents), `expectedCash` (cents, what the screen showed), `notes` (optional, up to 500; required with a difference), `costCenterId`, `businessLineId`, `projectId` (optional; used only with a difference).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "countedCash": 595000, "expectedCash": 600000, "notes": "Billete de Q50 faltante" }
```

**Sample Response** `200`, `ETag: "2"`: the session `CERRADA` with `expectedCash` 600000, `countedCash` 595000, `difference` -5000, `closeNotes`, `closedAt`, `closedBy`, `closeEntry` `{ "number": "EG-2026-000031", "status": "POSTED" }`, `shortageBearer` `COMPANY`. The entry: line 1 credits `111010101` 5000, line 2 debits the `CASH_DIFFERENCE` account 5000, both with the session's branch.

**Error codes:** `VALIDATION_FAILED` (400), `POS_EXPECTED_CHANGED` (409), `POS_SALES_PENDING_CERTIFICATION` (409), `POS_SESSION_NOT_OWN` (403), `POS_SESSION_NOT_OPEN` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-005-01 | Close with a shortage on screen | The seeded cashier's open session with a cash sale; the demo's `CASH_DIFFERENCE` named | "Cerrar caja / arqueo"; a count Q1.00 below the expected; "Observaciones"; confirm | The notice with the shortage and the entry's number; the page "Cerrada" with "Faltante de Q1.00" | No close on the closed session; "Por depositar" shows the count above the float and "Registrar depósito" is offered (UC-POS-004 A3); the sale is voided in `finally` by the finance manager | e2e |
| TC-POS-005-02 | A balanced close (A1) | An open session: float 50 000, a cash sale 20 000, a deposit 10 000 | `countedCash` 60000, `expectedCash` 60000, no notes | `200`, `ETag: "2"` | `CERRADA`; the frozen `openingFloat`, `cashSales` 20000, `deposits` 10000, `expectedCash` 60000, `difference` 0; `closeEntry` `null`; `audit_event` `cash_session.close` INFO with the figures; no system account read (the `CASH_DIFFERENCE` role unnamed in this company) | api |
| TC-POS-005-03 | A shortage and an overage post (A2, BR-AUD-002, BR-POS-013) | Two open sessions of expected 40 000; `CASH` and `CASH_DIFFERENCE` named, `CASH_OVERAGE` not | Counts 35000 with notes; 41000 with notes; `CASH_OVERAGE` named; 41000 again | `200`; `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_OVERAGE`; `200` | The first: entry `EG-<year>-…` `{ CASH_SESSION, id, MAIN }`, `reference` the CAJ number: line 1 credit 5000 on the cash account, line 2 debit 5000 on the `CASH_DIFFERENCE` account, with the branch; `shortageBearer` `COMPANY` (and in the audit); the shortage read no `CASH_OVERAGE`; the second `IN`, line 1 debit 1000 cash, line 2 credit 1000 on the `CASH_OVERAGE` account, no bearer; `difference` −5000 and 1000; both `cash_session.close` CRITICAL | api |
| TC-POS-005-04 | The expected cash changed (E3) | An open session of expected 40 000 read by the page | A cash sale of 1 000 issued in another tab; then close with `expectedCash` 40000; then with 41000 | `409 POS_EXPECTED_CHANGED` with `expected` 41000; `200` | Nothing changed by the refusal | api |
| TC-POS-005-05 | Held while a sale is pending (E5) | An open session; the simulated certifier unreachable; a cash sale left `PENDIENTE` | Close; set the certifier to succeed and run the worker; close again | `409 POS_SALES_PENDING_CERTIFICATION` with `count` 1; then `200` | UC-POS-002 showed `pendingCertification` 1 between; a sale rejected while pending dropped out of the expected cash before the close (TC-POS-005-08) | api |
| TC-POS-005-06 | The difference account is missing; its dimensions (E6, E9) | An open session of expected 40 000; the `CASH_DIFFERENCE` role with no account; then named on an account that requires a cost centre | Close at 39000 with notes; then at 39000 without a cost centre; then with an inactive cost centre; then with an active one; and a session closed at its expected cash while the role is unnamed | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_DIFFERENCE`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2; `400 REFERENCE_INACTIVE` on `costCenterId`; `200`; `200` | Both entry lines carry the branch and the cost centre; the refusals changed nothing and took no number | api |
| TC-POS-005-07 | Body, notes, versions, key | An open session at version 1 | No `countedCash`; −1; a difference without `notes`; `notes` of 501; `"difference": 0`; `If-Match: "0"`; no `If-Match`; no key; the same key and body twice | `400` (`REQUIRED`, `OUT_OF_RANGE`, `REQUIRED` on `notes`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428`; `400` naming `Idempotency-Key`; the stored `200` replayed | One close, one entry | api |
| TC-POS-005-08 | A counted document voided while open (BR-POS-005, UC-SAL-004, UC-SAL-010) | The `CASH_OVERAGE` role named (slice 15b stage 4); an open session: float 0; certified cash sales of 10 000 and 20 000; a cash receipt of 5 000; a deposit of 30 000; a cash sale rejected by the simulated certifier at issue | The finance manager voids the 10 000 sale (UC-SAL-004) and the receipt (UC-SAL-010); then the session is closed | `200` each | After the rejection the expected cash did not count the rejected sale (35 000 before the deposit); after the voids `expectedCash` is −10000 (20 000 − 30 000), accepted; the close with count 0 and notes posts an overage of 10 000 (A3) | api |
| TC-POS-005-09 | A counted document voided after the close (BR-POS-005) | A closed session with a certified cash sale of 10 000 counted | The finance manager voids the sale | `200` | The session's frozen figures, version and entry unchanged; the sale's reversal credits the cash account on the sale's date; UC-POS-002 lists it with `voidedAfterClose` true; the cashier (its issuer) voiding it is still `422 JRN_VOID_BY_AUTHOR` (BR-APR-007) | api |
| TC-POS-005-10 | Not the cashier's, closed, tenant isolation, no permission | C1's open session; C2 (`CAJERO`); the accountant; a closed session; a session of tenant A; the auditor | Close C1's as C2; as the accountant; close the closed one; A's as a cashier of B; as the auditor; two closes of one session at once | `404`; `403 POS_SESSION_NOT_OWN`; `409 POS_SESSION_NOT_OPEN`; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; one `200` and one `409 POS_SESSION_NOT_OPEN` or `412` | One entry only | api |
| TC-POS-005-11 | The journal does not void the close's entry (UC-JRN-003, UC-JRN-004) | A close with a shortage | `GET` its entry; `POST /journal-entries/{it}/void` | `200` with `document` `{ CASH_SESSION, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `CASH_SESSION` | Unchanged | api |
| TC-POS-005-12 | The database keeps the session | An open and a closed session | As the owner role, each refused at once or at commit: a second open session of the cashier at the branch; a session inserted `CERRADA`; a close with frozen totals other than its documents', an `expected_cash` or a `difference` that breaks its formula, a difference without notes or without an entry, an entry without a difference, `closed_by` another than the cashier; a closed session changed or reopened; a delete; the close entry voided alone by SQL, of the wrong type for its sign, or on other accounts (since slice 15b stage 4 the message names the role's account on line 2, `CASH_DIFFERENCE` for the company's shortage); a sale or a receipt inserted into the closed session | The database refuses each | The guards and the deferred checks name the failure | api |
| TC-POS-005-13 | At once: sales, receipts, voids, a deposit and the close | An open session with sales; the certifier succeeding | Rounds of: a cash sale and the close at once; a sale's void reversal and a deposit of the whole document cash at once; a cash receipt and the close at once; two cash sales of the cashier in two tabs | Each pair serialises: either the document and then the close's `409 POS_SALES_PENDING_CERTIFICATION` (the sale still pending when the close gets the lock) or `409 POS_EXPECTED_CHANGED` (once certified, or a receipt: the page's figure), or the close and then the document's `409 POS_SESSION_REQUIRED`; either the reversal and then the deposit's `422`, or the deposit and then the reversal (expected below 0); both sales `201` without waiting for each other | No deadlock in any round; after each the frozen or computed figures equal the sums of the live documents | api |
| TC-POS-005-14 | Above the limit (A6, BR-POS-007; fix round) | Sessions of expected 40 000; the company's limit unset (Q100.00), then set to 5 000 | Count 30 000 (−10 000, at the limit) with notes; another 29 999 (−10 001) with notes; then with the limit 5 000 a count of 45 001; on the session in review: a deposit, a cash sale, a cash receipt, a deposit's void, a close, a new opening of the cashier at the branch, the period's close (UC-PER-003) | `200` `CERRADA` with its `EG` entry; `200` `EN_REVISION` with `closeEntry` `null`; `200` `EN_REVISION`; `409 POS_SESSION_NOT_OPEN` with `status` `EN_REVISION` for the deposit, the void and the close; `409 POS_SESSION_REQUIRED` for the sale and the receipt; `409 POS_SESSION_ALREADY_OPEN` with `status` `EN_REVISION`; `409 PER_DOCUMENTS_PENDING` with `holder` `CASH_SESSION`; then, with today's period closed, a close above the limit `409 JRN_PERIOD_CLOSED` and the session still `ABIERTA` (A6's `Postings.checkPeriod`) | No entry, no system account read for the two in review; `cash_session.close` CRITICAL with `status` `EN_REVISION`, the difference and the limit; the frozen figures and the count kept | api |
| TC-POS-005-15 | A pending cancellation holds the close (L3; fix round) | An open session with a certified cash sale; its void requested by the finance manager with the certifier slow, so it is `ANULACION_PENDIENTE` | Close; then the certifier answers and the worker settles the cancellation; close again with the new expected cash | `409 POS_SALES_PENDING_CERTIFICATION` with `count` 1; then `200` | UC-POS-002 showed `pendingCertification` 1 between; the cancelled sale is out of the frozen `cashSales`; as the owner role the guard refuses the close while the sale is `ANULACION_PENDIENTE` | api |
| TC-POS-005-16 | A supervisor closes an orphaned session (A5, BR-POS-008; fix round) | Cashier C1's open session of expected 40 000; the treasurer (`cash.read`, `cash.operate`); cashier C2 (`CAJERO`) | The treasurer closes it while C1 is active with `cash.operate`; C1 set inactive: C2 closes it; the treasurer closes it at 39 000 with notes; another orphaned session (C1's profile without `cash.operate`) closed by the treasurer at 20 000; that one reviewed by the treasurer, then by the accountant | `403 POS_SESSION_NOT_OWN`; `404`; `200` `CERRADA` with its `EG` entry and `closedBy` the treasurer; `200` `EN_REVISION`; `422 POS_REVIEW_SAME_PERSON` with `role` `COUNTER`; `200` `CERRADA` | As the owner role, a close with `closed_by` another than the cashier is refused while the cashier is an active user holding `cash.operate` | api |
| TC-POS-005-17 | A close above the limit on screen (A6; fix round) | The seeded cashier's open session with a cash sale | "Cerrar caja / arqueo"; a count Q150.00 below the expected; notes; confirm | The dialog warned the close waits for review; the notice; the page "Pendiente de revisión" with no deposit or close action | In `finally` the treasurer confirms it (UC-POS-007) and the finance manager voids the sale | e2e |
| TC-POS-005-18 | The database keeps the shortage's bearer and the difference's account (BR-POS-013; slice 15b stage 4) | Two open sessions of float 10 000; the three roles named | As the owner role, closes written by hand with their entries: a shortage within the limit borne by the cashier, or by no one; an overage or a balanced close with a bearer; an overage with line 2 on `CASH_DIFFERENCE`; the company's shortage with line 2 on `CASH_SHORTAGE_RECEIVABLE`; an overage with `CASH_OVERAGE` unnamed; then each close as the application writes it; a closed session's bearer changed | Each refused at once or at commit, naming the guard (`borne by the company`), `cash_session_shortage_bearer_ck`, or the agreement (the role's account on line 2, the roles needed); the two controls commit | The bearer never changes after the close (`BR-POS-001`) | api |
| TC-POS-005-19 | The bearer of the shortages closed before (BR-POS-013; slice 15b stage 4) | A scratch database migrated to the version before `V20261211110400`, holding two companies' sessions: closed with a shortage, an overage and none, in review, open | Migrate | The closed shortages of both companies `COMPANY`, every other session none, versions untouched; FORCE and the two triggers the backfill disabled restored | `cash_session_shortage_bearer_ck` refuses a bearer on an overage, a balanced close, a session in review or open, none on a closed shortage, and another value | api |
| TC-POS-005-20 | A session closes holding a cash refund of a credit note (slice 15d stage 4) | A cash sale, a cash credit note of 4 000 at the till from a session with a float of 10 000 | Deposit 6 001 (refused), close with 6 000 counted, then void the note | Expected cash 6 000; `noteRefunds` 4 000 frozen (the database refuses to rewrite it); the later void reverses to the cash account outside the session and the closed session is as counted; no drift | BR-POS-001, BR-POS-005 | api |

### UC-POS-006: Void a deposit

**Goal:** A person other than the cashier cancels a deposit recorded by mistake (the wrong amount or bank account), while its session is still open, without erasing it.

**Description:** Voids a `PENDIENTE_CONCILIACION` deposit of an `ABIERTA` session with a reason (BR-POS-002, the user's decision 2026-11-26). In one transaction it reverses the deposit's entry through `ledger.api.Postings.voidFor`, dated like the entry, so a closed period refuses it (BR-JRN-005); the deposit becomes `ANULADO`, stays listed with its entry and reversal, and its amount returns to the session's expected cash. The bank account keeps its `has_movements` (BR-TRE-008). The cashier who recorded the deposit cannot void it (BR-APR-007); after the close a deposit counted in the close is not voided: it is corrected (UC-POS-010, built with increment 10a-2). **Slice 14e** (BR-POS-015): a deposit in transit is voided as an older one was; a `CONFIRMADO` one is refused with `409 POS_DEPOSIT_CONFIRMED` until its confirmation is voided (UC-POS-022).

**Who voids a deposit of another person's session** (the user asked to decide): a person holding both `cash.read` and `cash.operate` (`TESORERIA`, `CONTADOR`, `ADMIN`), other than the deposit's author. Reasons: voiding needs a second person (BR-APR-007), and that person must be one who reads every session (`cash.read`); a cashier with `cash.operate` alone (`CAJERO`, `VENTAS_AUX`) cannot see another person's session (UC-POS-002 E2), so for them it answers `404`, as every other action on someone else's session. This keeps BR-POS-001: only the cashier deposits from and closes their session, and the void is a correction by someone else, as every void of a document is (`receipt.void`, `sale.void`); no profile reaches a branch of its own choosing, since cash sessions carry no branch assignment.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Anular depósito" on a deposit of an open session's page; writes the reason and confirms |

**Preconditions:** Permissions `cash.read` and `cash.operate`. The caller did not record the deposit (BR-APR-007). The session is `ABIERTA`; the deposit `PENDIENTE_CONCILIACION`; the period of its date open.

**Postconditions (Success):** The deposit `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); the session's expected cash higher by the amount; an `audit_event` `cash_deposit.void` (INFO) with the session's number, the amount, the slip reference, the reason and the reversal's number; the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-POS-001, BR-POS-002, BR-POS-007, BR-POS-009, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-TRE-013

**Prototype:** none: the prototype's declared deposit cannot be undone (`deposit38` L10993). The parity table "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → the deposit `FOR NO KEY UPDATE` → `Postings.voidFor` (the period shared, the `RV` counter, the entry) ("Entities", "Lock order": the same layer as a deposit and a close, so no cycle).

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the void releases the deposit's slip in the bank reference registry.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the session's page, clicks "Anular depósito" on a deposit (shown to who holds `cash.read` and `cash.operate`, while the session is open, disabled for its author). The dialog names the deposit, its bank account and its entry, says the entry is reversed and the amount returns to the expected cash, and asks for the reason (required, up to 500 characters). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/void` with `{ "reason": "…" }` and `If-Match: "<the deposit's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` and checks the caller may see it (E2) and it is `ABIERTA` (E5); locks the deposit `FOR NO KEY UPDATE` (of that session, E2); checks the caller did not record it (E4, `ledger.api.refuseVoidByAuthor`), that it is `PENDIENTE_CONCILIACION` (E6), then its version (E7); reverses the entry through `Postings.voidFor(CASH_DEPOSIT, depositId, reason)` (the period shared and open, the next `RV` number, the reversal on the entry's date, UC-JRN-004 step 5); sets the deposit `ANULADO` with the reason, who and when, raising its version; inserts the `audit_event` `cash_deposit.void` |
| 5 | System | Answers `200` with the session (UC-POS-002's shape; the deposit in its `cashDeposits` at its new version with its `reversal`) and the session's `ETag` |
| 6 | Web | Shows "Se anuló el depósito de Q…; el efectivo esperado volvió a Q…." and the page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `cash.operate` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004, BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session or the deposit does not exist, belongs to another tenant, the deposit is not of that session, an id is not a UUID, or the caller holds `cash.operate` without `cash.read` and the session is not their own. Answers `404` |

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E4: The author voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded the deposit (`created_by`; the session's cashier, administrator included). Answers `422` with `params.document` `CASH_DEPOSIT`. The database refuses it too (the deposit's guard: `voided_by` equal to `created_by`) |
| 2 | Web | "Anular depósito" disabled for its author with "Usted registró este depósito: debe anularlo otra persona." |

**E5: The session is closed** (at Step 4) `POS_SESSION_NOT_OPEN` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `EN_REVISION` (its figures are frozen by the count, BR-POS-007), or `CERRADA` and the deposit was made before the close: the deposit waits for the review's rejection, which reopens the session; a deposit the bank credited to another account, with another amount or not at all is corrected (UC-POS-010, built with increment 10a-2; before it, a manual entry matched with it, UC-TRE-011 A3). Answers `409` with `params.status`. A deposit made after the close is voided (A3) |
| 2 | Web | A closed or in-review session's page offers no "Anular depósito" |

**E6: Already voided** (at Step 4) `POS_DEPOSIT_STATUS_INVALID` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The deposit is `ANULADO`, also when two voids run at once and the other got there first. Answers `409` with `params.status` |
| 2 | Web | Reloads the session |

**E7: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the deposit's version while it is still `PENDIENTE_CONCILIACION`: `412` with `params.current`. No `If-Match`: `428` |

**E8: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the deposit's date is closed (a session open across a month's close). Answers `409` with `year` and `month` Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E9: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale, receipt or void of the session, its close, another deposit, the `RV` counter or a close of the period held past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

**E10: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit that can be voided (of an open session, also one open across a month whose reconciliation closed, or made after its session's close, A3) whose bank line is matched in a `CERRADO` bank reconciliation: `Postings.voidFor` asks treasury's `ledger.api.EntryVoidHolds` after locking the entry. Tested under UC-TRE-013 (TC-TRE-013-09). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). A match in an `ABIERTO` reconciliation does not stop the void (the match then names a voided entry, UC-TRE-011 A2). Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) it refuses only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month (TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024, by a holder of `bank.approve`) |

**E11: A deposit with live corrections** (at Step 4) `POS_DEPOSIT_HAS_CORRECTIONS` (BR-POS-002, BR-POS-009), designed and built with increment 10a-2 (2026-11-27, backend and web), tested under UC-POS-010 (TC-POS-010-07)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit made after the close (A3) with a `REGISTRADA` correction (UC-POS-010), read under the deposit's lock: `409` with `params.count`; nothing changes. Its corrections are voided first (UC-POS-011). The database refuses it too (the deposit's guard) |
| 2 | Web | "Anular depósito" disabled with "Este depósito tiene correcciones vigentes: anúlelas primero." |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: Recorded again** (after Step 6) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The cashier records the deposit again with the right amount or bank account (UC-POS-004); the voided one stays listed as "Anulado" with its reversal |

**A3: A deposit made after the close** (at Step 4) (BR-POS-002, BR-APR-007; 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `CERRADA` and the deposit was made after its close (`afterClose`): it is voided as on an open session, by a holder of `cash.read` and `cash.operate` other than its author; its amount returns to the session's `toDeposit`. A deposit made before the close stays unvoidable (E5) |

**Why a deposit after the close can be voided** (the user asked to decide): it is not in the close's frozen figures, so its void changes nothing the close froze, and a wrong bank account or amount needs the same correction a deposit of an open session has; the cash is still in the safe to be deposited again. A deposit before the close is part of what the count was compared with, so it is corrected instead (UC-POS-010, built with increment 10a-2), and so is one made after the close once the bank has acted on it (UC-POS-010 A3; while it has a live correction it is not voided, E11).

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits/{depositId}/void`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read` for another person's session (E2). **`If-Match` required** (the deposit's version, which UC-POS-002 gives with each deposit). `Idempotency-Key` not used: the version guards it (a repeat finds the deposit `ANULADO` and answers `409 POS_DEPOSIT_STATUS_INVALID`), as a receipt's void (UC-SAL-010). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se registró en la cuenta bancaria equivocada; se registra de nuevo." }
```

**Sample Response** `200`, `ETag: "1"` (the session's): the session with `deposits` and `expectedCash` back by the amount, and in its `cashDeposits` the voided one `{ "status": "ANULADO", "version": 2, "voidReason": "…", "voidedAt": "…", "voidedBy": { … }, "entry": { "status": "VOIDED" }, "reversal": { "number": "RV-2026-000020" } }`.

**Error codes:** `TRE_ENTRY_RECONCILED` (409, 10a), `POS_DEPOSIT_HAS_CORRECTIONS` (409, 10a-2), `JRN_VOID_BY_AUTHOR` (422), `POS_SESSION_NOT_OPEN` (409), `POS_DEPOSIT_STATUS_INVALID` (409), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-006-01 | Void on screen | A deposit the spec records as the seeded cashier in an open session | The treasurer opens the session; "Anular depósito", a reason, confirm | The notice; the deposit "Anulado" with its reversal's number; "Efectivo esperado" back | The cashier sees "Anular depósito" disabled with the reason; in `finally` the session is closed | e2e |
| TC-POS-006-02 | The void reverses the entry and restores the expected cash | An open session of expected 200 000 after a deposit of 300 000 | The accountant voids the deposit | `200` | The entry `VOIDED` with an `RV` reversal on its date mirroring it; the deposit `ANULADO` with `voidReason`, `voidedBy`, `version` 2; `expectedCash` 500000; the bank account keeps `hasMovements`; one `audit_event` `cash_deposit.void` INFO with the fields of the postconditions, `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post`; a close afterwards freezes `deposits` without it | api |
| TC-POS-006-03 | The author cannot void it (E4, BR-APR-007) | A deposit recorded by a cashier who also holds `cash.read` (an administrator acting as cashier) | The author voids it; then the treasurer | `422 JRN_VOID_BY_AUTHOR` with `document` `CASH_DEPOSIT`; then `200` | After the refusal the deposit, its entry and the expected cash unchanged, no `RV` number taken; as the owner role the guard refuses `voided_by` equal to `created_by` | api |
| TC-POS-006-04 | Who may void another person's deposit | A deposit of cashier C1's open session; cashier C2 (`CAJERO`); a `VENTAS_AUX` user; the auditor (`cash.read` only); the treasurer (`cash.read`, `cash.operate`) | A void as each | `404 RESOURCE_NOT_FOUND` twice; `403 AUTH_FORBIDDEN` with `cash.operate`; `200` | Nothing changed by the refusals | api |
| TC-POS-006-05 | Closed session, already voided, two at once (E5, E6) | A deposit of a closed session; a voided deposit; a deposit voided by two requests at once | A void of each | `409 POS_SESSION_NOT_OPEN` with `status` `CERRADA`; `409 POS_DEPOSIT_STATUS_INVALID` with `status` `ANULADO`; one `200` and one `409 POS_DEPOSIT_STATUS_INVALID` or `412` | One reversal only | api |
| TC-POS-006-06 | Body, versions and period (E3, E7, E8) | A deposit at version 1; another dated in a month closed since (the session open across the close) | No reason; `"   "`; 501 characters; an extra field; `If-Match: "0"`; no `If-Match`; the second deposit | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428`; `409 JRN_PERIOD_CLOSED` with `year` and `month` | Unchanged; no number taken | api |
| TC-POS-006-07 | Tenant isolation | A deposit of tenant A | A void as a treasurer of B; with B's session id and A's deposit id | `404 RESOURCE_NOT_FOUND` twice | Nothing changes in either tenant | api |
| TC-POS-006-08 | The database keeps the void | A deposit of an open session and one of a closed session | As the owner role: the deposit set `ANULADO` without a reason; with `voided_by` its author; on the closed session; an `ANULADO` deposit set back; its entry left `POSTED` while `ANULADO`; the entry voided alone by SQL | The database refuses each | The deposit's guard and its entry agreement check name the failure | api |
| TC-POS-006-09 | At once: a void, a deposit and the close | An open session of expected 100 000 with a deposit of 50 000 | The void and the close at once; the void and a new deposit of 100 000 at once | Either the void and then the close's `409 POS_EXPECTED_CHANGED`, or the close and then the void's `409 POS_SESSION_NOT_OPEN`; either the void and then the deposit `201`, or the deposit's `422 POS_DEPOSIT_ABOVE_EXPECTED` and then the void | No deadlock; the figures equal the live documents after each | api |
| TC-POS-006-10 | A deposit made after the close (A3, BR-APR-007; 2026-11-26) | A closed session with a deposit before its close and one after it | The treasurer voids the one before; the after one by its author (the cashier); by the treasurer; as the owner role the before one set `ANULADO` | `409 POS_SESSION_NOT_OPEN` with `CERRADA`; `422 JRN_VOID_BY_AUTHOR`; `200`; the database refuses it | After the void `toDeposit` back by the amount; the entry `VOIDED` with its reversal; the close's frozen figures unchanged | api |


### UC-POS-007: Review a close

**Goal:** A second person decides on a close whose difference is above the company's limit: it posts, or the drawer is counted again.

**Description:** Written in the fix round of 7d (2026-11-26, the user's decision M1 (b), BR-POS-007). A session `EN_REVISION` holds a count whose difference's absolute value is above the company's limit (UC-POS-005 A6). A person holding `cash.read` and `cash.operate` who is neither its cashier nor who counted it (`closed_by`) confirms or rejects it with a reason. **Confirm:** the difference posts as a close's does (UC-POS-005 step 5: `EG` for a shortage, `IN` for an overage, the `CASH` role's account and the difference's role's, the session's branch and the count's dimensions); since slice 15b stage 4 the reviewer who confirms a shortage names who bears it (BR-POS-013, c-94 b): `CASHIER`, posted to the `CASH_SHORTAGE_RECEIVABLE` role's account (a receivable from the cashier), or `COMPANY`, posted to the `CASH_DIFFERENCE` role's (a loss); an overage names no bearer and posts to `CASH_OVERAGE`, **dated the count's business date** (`close_date`), whose period the count held open (BR-PER-005); the session becomes `CERRADA` with the reviewer, the time and the reason. **Reject:** the count is discarded (every close column back to empty) and the session returns to `ABIERTA`: its cashier, or a supervisor for an orphaned one, counts it again (UC-POS-005), which may come back to review. **Why a rejection reopens it** (the user asked to decide): the reviewer cannot count the drawer, and the usual cause of a large gap is a miscount (a bundle counted twice, a note in the wrong slot), so the fix is a new count by who holds the drawer; the discarded count stays in the audit log. **Why the count's date:** the difference belongs to the day the drawer was counted, and the period close waits for the review (UC-PER-003 E7), so the entry fits its own month.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Revisar cierre" on a session's page that reads "Pendiente de revisión"; chooses "Confirmar" or "Rechazar", writes the reason and confirms |

**Preconditions:** Permissions `cash.read` and `cash.operate`. The session `EN_REVISION`; the caller is neither its cashier nor who counted it. To confirm: the `CASH` role and the difference's role (`CASH_SHORTAGE_RECEIVABLE` or `CASH_DIFFERENCE` for a shortage by its bearer, `CASH_OVERAGE` for an overage; BR-POS-013) name accounts and the period of the count's date is open.

**Postconditions (Success):**

- Confirmed: the session `CERRADA` with `close_entry_id`, `reviewed_by`, `reviewed_at`, `review_reason`, for a shortage `shortage_bearer` (slice 15b stage 4), `version` one higher; the entry `POSTED` (type `EG` or `IN`, origin `SALES`, document `CASH_SESSION`, purpose `MAIN`, the next number of its type for the year of the close date, `reference` the CAJ number, dated `close_date`); the ledger's `journal_entry.post`.
- Rejected: the session `ABIERTA` with none of the close's columns, `version` one higher, on its own terminal (slice 15b); it counts documents and takes deposits again.
- Either way an `audit_event` `cash_session.review` CRITICAL (BR-AUD-002: a cash-session difference) with the number, the decision, the reason, the count, the expected cash, the difference, the shortage's bearer (a confirmed shortage; else `null`) and the entry's number (confirmed) or `null`.

**Rules:** BR-POS-006, BR-POS-007, BR-POS-008, BR-POS-010, BR-POS-013, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** none: neither engine has a limit or a review (the classic close logs the difference as CRITICO, L1223-1225; POS38 says "Requiere revisión." and nothing reviews it, L10994). The parity table "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → a confirmation's `Postings.post` (the accounts and dimensions shared, the period shared, the `IN` or `EG` counter), or a rejection's terminal `FOR NO KEY UPDATE` and advisory lock (E10, slice 15b) → the update ("Entities", "Lock order"; the layer of a close).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the session's page, clicks "Revisar cierre" (shown to who holds `cash.read` and `cash.operate` while the session is `EN_REVISION`, disabled for its cashier and for who counted it with the reason). The dialog shows the count, the expected cash, the difference ("Faltante" or "Sobrante"), the limit, the notes and who counted; asks "Confirmar" (the difference posts dated the count's date and the session closes: an overage to "Sobrantes de caja"; a shortage by who bears it) or "Rechazar" (the count is discarded and the session reopens to be counted again), the reason (required, up to 500) and, for a shortage, "¿Quién asume el faltante?" (since slice 15b stage 4, BR-POS-013: "Cajero", kept as owed by the cashier in "Faltantes de caja por cobrar a cajeros", or "Empresa", a loss in "Diferencias de caja"; required to confirm, "Elija quién asume el faltante." while unchosen). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/review` with `{ decision, reason, bearer }` (`bearer` only to confirm a shortage), `If-Match: "<version>"` and an `Idempotency-Key` |
| 3 | System | Validates the body (`decision` `CONFIRM` or `REJECT`; `reason` 1 to 500 after trimming; `bearer` `CASHIER` or `COMPANY`, never with `REJECT`; unknown fields refused) |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` by its id; checks the caller may see it (E2: `cash.read`, or its own cashier) and it is `EN_REVISION` (E3); checks the caller is neither its cashier nor who counted it (E4), then the version (E5) |
| 5 | System | Confirm: checks the bearer against the count's sign (E8: required for a shortage, refused for an overage); reads the `CASH` role's account and the difference's role's (E6: `CASH_SHORTAGE_RECEIVABLE` for a shortage the cashier bears, `CASH_DIFFERENCE` for one the company bears, `CASH_OVERAGE` for an overage; only that role) and posts the entry through `Postings.post` with UC-JRN-001's checks (E7): dated `close_date`; `reference` the CAJ number; `concept` "Faltante de caja {CAJ} · {cajero}" or "Sobrante de caja {CAJ} · {cajero}", cut at 200; line 1 the cash account, line 2 the role's account, both for the absolute difference, with the session's branch and the count's dimensions; updates the session to `CERRADA` with the entry, the reviewer, the time, the reason and, for a shortage, its bearer. Reject: checks it may reopen (E10), then updates the session to `ABIERTA`, every close column `NULL`. Either way raises its version; inserts the `audit_event` `cash_session.review`; stores the answer for the key. Commits |
| 6 | System | Answers `200` with the session (UC-POS-002's shape) and the new `ETag` |
| 7 | Web | "Cierre de la caja {CAJ} confirmado; se registró la partida {número}." or "Cierre de la caja {CAJ} rechazado: la caja quedó abierta para contarla de nuevo." and the page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate`: `403` with `params.permission` `cash.operate` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, is not a UUID, or the caller holds `cash.operate` without `cash.read` and the session is not their own. Answers `404` |

**E3: Not in review** (at Step 4) `POS_SESSION_NOT_IN_REVIEW` (BR-POS-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `ABIERTA` or `CERRADA`, also when two reviews run at once and the other got there first. Answers `409` with `params.status` |
| 2 | Web | Reloads the session |

**E4: The cashier or who counted reviews it** (at Step 4) `POS_REVIEW_SAME_PERSON` (BR-POS-007, BR-POS-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller opened the session (`params.role` `CASHIER`) or counted it (`COUNTER`: a supervisor's close, BR-POS-008), the administrator included. Answers `422`. The database refuses it too (the session's guard: a review written by neither the cashier nor who counted; `cash_session_reviewer_ck` behind it) |
| 2 | Web | "Revisar cierre" disabled with "Usted abrió esta caja: debe revisarla otra persona." or "Usted contó esta caja: debe revisarla otra persona." |

**E5: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the session's version while it is still `EN_REVISION`: `412` with `params.current`. No `If-Match`: `428` |

**E6: A system account is missing** (at Step 5) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Confirm only: the `CASH` role or the difference's role (`CASH_SHORTAGE_RECEIVABLE` or `CASH_DIFFERENCE` by the shortage's bearer, `CASH_OVERAGE` for an overage; slice 15b stage 4, BR-POS-013) names no account. Answers `422` with `params.role`; the session stays `EN_REVISION`. A rejection reads none |

**E7: The posting is refused** (at Step 5) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: the period of the close date missing or closed (only if it was reopened and closed again by hand: the count held it, UC-PER-003 E7), an account inactive, or an account that requires a dimension the count did not name (`line` 1 the cash account, 2 the difference account). The session stays `EN_REVISION`; the reviewer may reject it so the drawer is counted again with the dimension Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E8: Invalid body, missing or reused key** (at Steps 2, 3 and 5) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS` (BR-POS-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on a missing `decision` or a missing, `null` or blank `reason`; `NOT_ALLOWED_VALUE` on a `decision` other than `CONFIRM` or `REJECT`; `TOO_LONG` on a reason over 500; `UNKNOWN_FIELD` on any other field: `400`. Since slice 15b stage 4 (BR-POS-013): `NOT_ALLOWED_VALUE` on a `bearer` other than `CASHIER` or `COMPANY` (with `allowed`) and on any `bearer` with `REJECT` (`allowed` empty); at step 5, under the lock, `REQUIRED` on `bearer` to confirm a shortage and `NOT_ALLOWED_VALUE` (`allowed` empty) on a `bearer` to confirm an overage. A missing key: `400` naming `Idempotency-Key`; as UC-POS-003 E5 otherwise; a replay answers the stored `200` |

**E9: Waited too long for a lock** (at Steps 4 and 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void of a counted document, another review, the counter or a close of the period held past the lock timeout: nothing changes, `503` with `Retry-After: 1` |

**E10: The rejection cannot reopen the session** (at Step 5) `POS_TERMINAL_BUSY`, `POS_SESSION_ALREADY_OPEN` (BR-POS-001, BR-POS-010; D1, slice 15b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Reject only: the session would reopen on its terminal at its branch. Another `ABIERTA` session holds the terminal: `409 POS_TERMINAL_BUSY` with `params.terminal` and `params.session`; or its cashier has another `ABIERTA` session at the branch: `409 POS_SESSION_ALREADY_OPEN` with `params.session`, `params.sessionId` and `params.status`. The session stays `EN_REVISION`; the reviewer waits for that shift to close (or confirms). A session opened before slice 15b has no terminal and meets only the second. A confirmation is never refused for either |
| 2 | Web | "La caja {código} está ocupada por la sesión {CAJ}: espere a que se cierre para rechazar." or "El cajero tiene abierta la caja {CAJ} en esta sucursal: espere a que se cierre para rechazar." |

#### Alternative Flows

**A1: A document voided while in review** (before Step 1) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A counted sale or receipt voided by the finance manager while the session is `EN_REVISION` is a void after the count: the frozen figures keep it and its refund is paid outside the drawer (`voidedAfterClose` true). A confirmation keeps those figures; a rejection makes the figures live again, so the void drops out of the expected cash the next count sees |

**A2: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/review`: synchronous. `@RequiresPermission("cash.operate")`; the service requires `cash.read` for another person's session (E2). **`If-Match` required** (the session's version). **`Idempotency-Key` required** (a confirmation posts an entry, as a close may). Body: `decision` (`CONFIRM`, `REJECT`), `reason` (1 to 500), `bearer` (`CASHIER`, `COMPANY`: required to confirm a shortage, refused otherwise; slice 15b stage 4, BR-POS-013).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "decision": "CONFIRM", "reason": "Recontado con el cajero: faltan Q150.00 de un billete entregado de más como cambio.", "bearer": "CASHIER" }
```

**Sample Response** `200`, `ETag: "3"`: the session `CERRADA` with `difference` -15000, `closeEntry` `{ "number": "EG-2026-000044", "status": "POSTED" }`, `reviewedBy` `{ "id": "…", "name": "Tesorería Demo" }`, `reviewedAt`, `reviewReason`, `shortageBearer` `CASHIER`: line 2 debits the `CASH_SHORTAGE_RECEIVABLE` account 15000.

**Error codes:** `POS_SESSION_NOT_IN_REVIEW` (409), `POS_REVIEW_SAME_PERSON` (422), `POS_TERMINAL_BUSY` (409), `POS_SESSION_ALREADY_OPEN` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-007-01 | Review on screen | The seeded cashier's session closed above the limit by the spec (a count Q150.00 short) | The treasurer opens it; "Revisar cierre", a reason; confirm without a bearer; "Cajero"; confirm | "Elija quién asume el faltante." and nothing sent; then the notice with the entry's number; the page "Cerrada" with "Faltante de Q150.00", who reviewed it and "Faltante a cargo de" "Cajero"; the sessions list with "Faltante a cargo de" "Cajero" shows it (since slice 15b stage 4) | The cashier sees "Revisar cierre" disabled with the reason; in `finally` the sale is voided by the finance manager | e2e |
| TC-POS-007-02 | Confirm posts on the count's date | A session counted 15 000 short above the limit at version 2, the clock then moved one day | The treasurer confirms | `200`, `ETag: "3"` | `CERRADA`; the frozen figures unchanged; the entry `EG-<year>-…` `{ CASH_SESSION, id, MAIN }` dated the count's `closeDate`, not today: line 1 credit 15000 cash, line 2 debit the difference account (since slice 15b stage 4 the bearer's: `COMPANY`, `CASH_DIFFERENCE`), with the branch and the count's dimensions; `reviewedBy`, `reviewedAt`, `reviewReason`; one `cash_session.review` CRITICAL with `decision` `CONFIRM`, the reason and the entry's number; an overage confirmed with no bearer posts `IN`, line 2 on the `CASH_OVERAGE` account (slice 15b stage 4) | api |
| TC-POS-007-03 | Reject reopens it | A session counted above the limit | The accountant rejects it; then the cashier sells cash, closes it again within the limit | `200` `ABIERTA`; `201`; `200` `CERRADA` | After the rejection every close field `null`, `version` one higher, no entry; `cash_session.review` CRITICAL with `decision` `REJECT`, the discarded count and difference; the second close counts the new sale | api |
| TC-POS-007-04 | Who may review (E2, E4) | C1's session counted above the limit by C1; cashier C2 (`CAJERO`); the auditor (`cash.read` only); an administrator who opened and counted their own session | Review C1's as C1; as C2; as the auditor; the administrator's own; then the treasurer | `422 POS_REVIEW_SAME_PERSON` with `role` `CASHIER`; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; `422` with `CASHIER`; `200` | Nothing changed by the refusals | api |
| TC-POS-007-05 | Body, status, versions, key, tenant | A session in review at version 2; an open one; a closed one; a session of tenant A | No `decision`; `"decision": "MAYBE"`; no reason; 501 characters; an extra field; `If-Match: "1"`; no `If-Match`; no key; the same key and body twice; the open and the closed ones; A's as a treasurer of B | `400` (`REQUIRED`, `NOT_ALLOWED_VALUE`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 2; `428`; `400` naming `Idempotency-Key`; the stored `200` replayed (one entry); `409 POS_SESSION_NOT_IN_REVIEW` with `status` `ABIERTA`, then `CERRADA`; `404` | No number taken by a refusal | api |
| TC-POS-007-06 | The confirmation's posting is refused (E6, E7) | A session in review; the `CASH_DIFFERENCE` role unnamed; then named on an account that requires a cost centre the count did not name; then a new count naming a cost centre deactivated before the review | Confirm; confirm; reject; count again and confirm | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_DIFFERENCE`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2; `200` `ABIERTA`; `422 JRN_LINE_DIMENSION_INACTIVE` (the ledger's code, not a field error) | The session stays `EN_REVISION` after each refusal, no number taken | api |
| TC-POS-007-07 | A void while in review (A1) | A session with two certified cash sales counted above the limit | The finance manager voids one; then the session is confirmed; another such session: a void, then a rejection | `200` each | Confirmed: the frozen `cashSales` keeps the voided sale and it shows `voidedAfterClose` true; rejected: `cashSales` live again without it | api |
| TC-POS-007-08 | The database keeps the review | A session in review and one closed within the limit | As the owner role: a close to `CERRADA` above the limit; to `EN_REVISION` within it; a confirmation by the cashier or by who counted; one that changes a frozen figure or the count; one without an entry or a reason; a rejection that keeps a close column; a direct close with a reviewer; `EN_REVISION` to `ABIERTA` of a closed session; a session of the cashier at the branch with no terminal while one is in review (slice 15b: no longer refused for the review, D1, but for the terminal) | The database refuses each | The guard and the checks name the failure | api |
| TC-POS-007-09 | At once | A session in review | Two reviews at once (a confirmation and a rejection); a review and a void of a counted sale at once | One `200` and one `409 POS_SESSION_NOT_IN_REVIEW` or `412`; both `200` in either order | One entry at most; no deadlock | api |
| TC-POS-007-10 | A rejection that cannot reopen (E10; slice 15b) | C1's session on `CAJA-01` at B1 in review; a spare `CAJA-02` | C2 opens on `CAJA-01`; reject; C2 closes; C1 opens on `CAJA-02`; reject; C1 closes; reject | `409 POS_TERMINAL_BUSY` with `terminal` and `session`; `409 POS_SESSION_ALREADY_OPEN` with `sessionId`; then `200` `ABIERTA` on `CAJA-01` | The session stays `EN_REVISION` after each refusal | api |
| TC-POS-007-11 | The shortage's bearer (E6, E8, BR-POS-013; slice 15b stage 4) | A session counted 15 000 short in review; `CASH_SHORTAGE_RECEIVABLE` unnamed; a second shortage in review; an overage in review | Confirm without `bearer`; with `"bearer": "SUPERVISOR"`; reject with `"bearer": "COMPANY"`; confirm `CASHIER`; name the role and confirm `CASHIER`; the second `COMPANY`; the overage with `COMPANY`, then without; list `shortageBearer` `CASHIER`, `COMPANY`, `SUPERVISOR` | `400` `REQUIRED` on `bearer`; `400` `NOT_ALLOWED_VALUE`; `400` `NOT_ALLOWED_VALUE`; `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_SHORTAGE_RECEIVABLE`; `200` `shortageBearer` `CASHIER`; `200` `COMPANY`; `400` `NOT_ALLOWED_VALUE`, then `200` with none; the first session alone, the second alone, `400 QUERY_PARAM_INVALID` | The cashier's entry: line 1 credit 15000 cash, line 2 debit 15000 the `CASH_SHORTAGE_RECEIVABLE` account; the company's line 2 on `CASH_DIFFERENCE`; `cash_session.review` CRITICAL with `shortageBearer` | api |
| TC-POS-007-12 | The database keeps a confirmed shortage's bearer (BR-POS-013; slice 15b stage 4) | A session counted 15 000 short in review; an open one with a sale | As the owner role, confirmations written by hand with their entries: no bearer; `CASHIER` with line 2 on `CASH_DIFFERENCE`; `COMPANY` with line 2 on `CASH_SHORTAGE_RECEIVABLE`; `CASHIER` with that role unnamed; a count to `EN_REVISION` with a bearer; then `CASHIER` on its own account; the bearer changed after | Each refused at once or at commit (`cash_session_shortage_bearer_ck`, the agreement naming the role's account on line 2 or the roles needed, `BR-POS-001`); the control commits | | api |

### UC-POS-008: See the cash settings

**Goal:** Who handles cash knows the difference above which a close waits for review.

**Description:** Written in the fix round of 7d (2026-11-26, BR-POS-007). Returns the company's cash-difference limit: the absolute difference above which a close waits for a second person's review. A company that never set it has Q100.00 (`differenceLimit` 10000, `version` 0). The close dialog reads it to warn the cashier before sending (UC-POS-005 step 1); "Sesiones de caja" shows it to a holder of `cash.configure` with "Cambiar" (UC-POS-009).

| Field | Value |
|---|---|
| Primary Actor | Cash reader |
| Trigger | Opens the close dialog, or "Límite de diferencias" on "Sesiones de caja" |

**Preconditions:** Any of `cash.read`, `cash.operate`, `cash.configure`.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-007, BR-APR-005

**Prototype:** none (no limit in either engine).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the close dialog or the settings |
| 2 | Web | Sends `GET /api/v1/cash-settings` |
| 3 | System | Checks the session holds `cash.read`, `cash.operate` or `cash.configure` (E1); reads the company's `cash_setting` row under RLS |
| 4 | System | Answers `200` with `{ differenceLimit, version, updatedAt, updatedBy }` (10000, 0, `null`, `null` without a row) and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | None of the three codes: `403` with `params.permission` `cash.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter: `400` with `params.param` |

#### Alternative Flows

**A1: Never set** (at Step 3) (BR-POS-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row: the default, `version` 0, which UC-POS-009 takes as `If-Match: "0"` |

#### API Endpoint

`GET /api/v1/cash-settings`: synchronous. Access: `@AuthenticatedOnly`, decided by the service (any of the three codes). One resource per company: no id in the path, no list.

**Sample Response** `200`, `ETag: "0"`

```json
{ "differenceLimit": 10000, "version": 0, "updatedAt": null, "updatedBy": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-008-01 | The limit, who reads it, tenant | A new company; then the limit set to 5000 in tenant A only; a cashier (`cash.operate`), the auditor (`cash.read`), an administrator, a user with none (`COM_GER`) | `GET` as each in A; as a user of B; `GET ?x=1` | `200` `{ 10000, version 0 }` before; after, `5000`, `version` 1 for the three in A; `403 AUTH_FORBIDDEN` with `cash.read`; B's `10000`, `version` 0; `400 QUERY_PARAM_INVALID` | `ETag` the version | api |

### UC-POS-009: Change the cash settings

**Goal:** The administrator sets the difference above which a close waits for review.

**Description:** Written in the fix round of 7d (2026-11-26, BR-POS-007). Sets the company's cash-difference limit, 0 or more cents up to Q1,000,000,000.00 (the count's own maximum); 0 sends every non-zero difference to review. The first change creates the company's row. The limit applies to the closes that run after it commits; a session already in review stays there. **Why a code of its own** (`cash.configure`, `ADMIN` only; the user asked which and why): the limit is a control over the cashiers' differences, not a setting of the chart, so `account.update` (which edits the chart and the system accounts) would let whoever keeps the chart loosen the till's control; no other code is about cash settings; and `ADMIN`, which holds every code, is the only profile that gets it, so no other profile changes.

| Field | Value |
|---|---|
| Primary Actor | Cash administrator |
| Trigger | "Límite de diferencias" on "Sesiones de caja", "Cambiar"; types the amount and saves |

**Preconditions:** Permission `cash.configure`.

**Postconditions (Success):** The company's limit set, `version` one higher (1 on the first change); an `audit_event` `cash_setting.update` (INFO) with `differenceLimit` before and after.

**Rules:** BR-POS-007, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | In the dialog "Límite de diferencias de caja", types the amount (Q) and saves; the dialog says a close whose difference is above it waits for review by another person |
| 2 | Web | Sends `PUT /api/v1/cash-settings` with `{ differenceLimit }` and `If-Match: "<version>"` (`"0"` when never set) |
| 3 | System | Validates the body (an integer 0 to 100 000 000 000; required; unknown fields refused) |
| 4 | System | In one transaction: locks the company's row (`FOR UPDATE`) or, with none, inserts it (`ON CONFLICT DO NOTHING`, as a system role's first change); checks the version (E2); with the same limit answers as it is (A1); else updates it raising the version; inserts the `audit_event`. Commits |
| 5 | System | Answers `200` with UC-POS-008's shape and the new `ETag` |
| 6 | Web | "Se guardó el límite de diferencias: Q…." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.configure`: `403` with `params.permission` `cash.configure` |
| 2 | Web | "Cambiar" shows only for `cash.configure` |

**E2: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the row's version (0 without one), also when two first changes run at once: `412` with `params.current`. No `If-Match`: `428` |
| 2 | Web | Reloads the limit and asks to review it |

**E3: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on a missing or `null` `differenceLimit`; `INVALID_FORMAT` on a non-integer; `OUT_OF_RANGE` below 0 (`params.min` 0) or above 100 000 000 000 (`params.max`); `UNKNOWN_FIELD` on `version` or any other field: `400` |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same limit as stored (or the default without a row): `200` as it is, same version, no audit event; the version check still applies |

#### API Endpoint

`PUT /api/v1/cash-settings`: synchronous. `@RequiresPermission("cash.configure")`. **`If-Match` required** (`"0"` when never set). `Idempotency-Key` not used (the version guards it). The whole resource is sent, hence `PUT`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "0"`

```json
{ "differenceLimit": 5000 }
```

**Sample Response** `200`, `ETag: "1"`: `{ "differenceLimit": 5000, "version": 1, "updatedAt": "…", "updatedBy": "…" }`.

**Error codes:** `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-009-01 | Change on screen | The seeded administrator | "Sesiones de caja", "Límite de diferencias", "Cambiar", Q50.00, save; then Q100.00 back | The notice; the limit shown Q50.00, then Q100.00 | The treasurer sees the limit and no "Cambiar" | e2e |
| TC-POS-009-02 | Set, change, audit, versions, body, permission, tenant | A new company; the administrator; the treasurer | `PUT` 5000 with `"0"`; 0 with `"1"`; 0 again with `"2"`; `"0"` again; no `If-Match`; −1; 100 000 000 001; `"abc"`; `{}`; an extra field; as the treasurer; as a user of B | `200` (version 1), `200` (2), `200` (still 2, A1); `412` with `current` 2; `428`; `400` (`OUT_OF_RANGE` twice with `min`/`max`, `INVALID_FORMAT`, `REQUIRED`, `UNKNOWN_FIELD`); `403 AUTH_FORBIDDEN` with `cash.configure`; B's own row, A's unchanged | Two `cash_setting.update` events with `before` and `after`; two first changes at once: one `200`, one `412` | api |
| TC-POS-009-03 | The database keeps the setting | A company's row | As the owner role: a negative limit; a second row of the company; a change without raising the version; its tenant or id changed | The database refuses each | | api |

### UC-POS-010: Correct a deposit of a closed session

**Goal:** A person other than the cashier and the deposit's author puts right, in the books, a deposit of a closed session that the bank credited to another of the company's accounts, with another amount or not at all, without touching the session's close.

**Description:** Designed and built with increment 10a-2 (2026-11-27, the user's approved list; BR-POS-009). A deposit `PENDIENTE_CONCILIACION` of a `CERRADA` session, made before its close (frozen in its figures) or after it (UC-POS-004 A3), is never voided once the bank has acted on it: it is corrected. Three kinds: **`OTRA_CUENTA`** ("Se acreditó en otra cuenta"), the bank credited another active bank account of the company in GTQ: the entry `TB` debits that account's ledger account and credits the deposit's bank's; **`FALTANTE`** ("Se acreditó menos o nada"), the bank credited less, or nothing: the entry `EG` debits the account the role `CASH_DIFFERENCE` names and credits the deposit's bank's; **`SOBRANTE`** ("Se acreditó más"): the entry `IN` debits the deposit's bank's and credits the `CASH_DIFFERENCE` account. Each entry is of origin `SALES`, document `CASH_DEPOSIT_CORRECTION`, purpose `MAIN`, posted in the same transaction through `ledger.api.Postings` (ADR-0016), with a reason. It is dated the correction day, today in Guatemala; recorded from a bank statement line (A1) it is matched with that line at once, as UC-TRE-012 does for a bank movement, and dated in the line's window instead (BR-TRE-015: never after today, as revised 2026-11-27). The session's frozen figures, its `toDeposit` and the deposit's row never change; the deposit's page shows its corrections and what it still credits its own bank account (`credited`). A deposit takes several corrections, bounded so that `credited` (its amount, less its live `OTRA_CUENTA` and `FALTANTE` corrections, plus its live `SOBRANTE` ones) never falls below zero and its live overages add up to at most its amount (BR-POS-009). The session's cashier never corrects their own session's deposits, and whoever recorded the deposit (`cash_deposit.created_by`: its cashier, or after the close a supervisor, UC-POS-004 A3) never corrects it (E5; the user's decision of 2026-11-27 on the security review's H1). **Slice 14e** (BR-POS-009 as revised): only a deposit made before 14e is corrected; a deposit in transit answers `409 POS_DEPOSIT_IN_TRANSIT` (E7) and is confirmed instead (UC-POS-021).

**Why these entry types** (Claude's choice for the user): the money of an `OTRA_CUENTA` correction moves between two of the company's bank accounts, which treasury posts as `TB` (BR-NUM-001); a shortage and an overage are posted as a close's difference is, `EG` and `IN` against "Diferencias de caja" (BR-POS-006). No new type and no new series: a correction is known by its entry's number, as a bank movement is. **Why deposits made after the close too** (the user's decision of 2026-11-27, accepting the design's proposal): the user's list of races includes a correction against a deposit's void, which only a deposit made after the close can meet; and an amount the bank did not credit cannot be put right by voiding such a deposit and depositing again (the safe's remainder, `toDeposit`, would keep cash that is not there). A deposit made after the close is still voided by UC-POS-006 A3 while it has no live correction. **The user's decisions of 2026-11-27** (answers to the design) also fix: the session's cashier voids no correction either (UC-POS-011 E5); from a statement line the date is the line's window (BR-TRE-015), not today; an overage is capped at the deposit's amount (E8); an amount correction from a line is only the deposit's first live correction (E11); and **no review** above the company's cash-difference limit (BR-POS-007): a correction of any size posts at once, because it is already a second person's act (never the cashier's nor the deposit's author's), audited CRITICAL, and voidable by a third person (UC-POS-011). **The user's decision of 2026-11-27 on the security review** (H1, recommended): the deposit's author does not record a correction of it either, so one person cannot record an after-close deposit, write it off as a shortage and match the two away (UC-TRE-011 A5); only the record is in scope, since the void already bars the correction's author and the session's cashier (UC-POS-011 E4, E5).

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Corregir depósito" on a deposit of a closed session's page; or "Corregir depósito de caja" on a pending line of a bank statement's page (A1) |

**Preconditions:** Permissions `cash.read` and `cash.operate`; `bank.read` to name another bank account (`OTRA_CUENTA`); `bank.read` and `bank.reconcile` to record from a statement line. The caller is not the session's cashier nor the deposit's author. The session `CERRADA`; the deposit `PENDIENTE_CONCILIACION`. For `FALTANTE` and `SOBRANTE`, the `CASH_DIFFERENCE` role names an account. An open period for the date.

**Postconditions (Success):**

- A correction `REGISTRADA` of the deposit with its kind, amount, accounts, date, reason and, for `OTRA_CUENTA`, the other bank account (marked as having movements, BR-TRE-008); from a line, the line it was recorded from.
- Its entry `POSTED`: type `TB`, `EG` or `IN` by the kind, origin `SALES`, document `CASH_DEPOSIT_CORRECTION`, purpose `MAIN`, the next number of its type for the date's year, `reference` the deposit's slip reference.
- The deposit's `credited` lower (`OTRA_CUENTA`, `FALTANTE`) or higher (`SOBRANTE`) by the amount; the session's figures, `toDeposit` and the deposit's row unchanged.
- From a line: a match `ACTIVA` of the line with the correction's line 1 (and, for an amount, with the deposit's line 1), the line `CONCILIADA` and claimed by the correction (BR-TRE-016), the statement's version one higher, and the `audit_event` `bank_match.create`.
- An `audit_event` `cash_deposit_correction.record`, CRITICAL for `FALTANTE` and `SOBRANTE` (a cash difference, BR-AUD-002) and INFO for `OTRA_CUENTA`, with the session's number, the deposit's slip reference and amount, the kind, the amount, the other bank account's name, the reason and the entry's number; the ledger's `journal_entry.post`.

**Rules:** BR-POS-009, BR-POS-001, BR-POS-002, BR-TRE-008, BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** none: the prototype's declared deposit stays `PENDIENTE_CONCILIACION` forever and nothing adjusts a closed session (`deposit38` L10993, `closeCash38` L10994; prototype-scout 2026-11-27). Built with 10a-2, not in the prototype: the parity table "Caja y cierre".

**Period and holds:** the correction's date (today, or the line's window) must be in an open period, checked by `Postings.post` (E13). It adds no `ledger.api.PeriodHolds`: it posts at once and nothing waits for an outside party; a session `EN_REVISION`, which holds its period (BR-POS-007), takes no correction (E6); its void reverses on the entry's date, so a period closed since refuses it (UC-POS-011 E9).

**Lock order:** the session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` (its corrections read under it) → the bank accounts in id order (the deposit's `FOR SHARE`; for `OTRA_CUENTA` the other one, through `markUsed` `FOR NO KEY UPDATE` on its first movement, else `FOR SHARE`) → from a line, `treasury.api.StatementPostings.lockLine` (the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE`, then the deposit's entry `FOR SHARE` when it is matched too) → `Postings.post` (the accounts and dimensions shared, the period shared, the `TB`, `EG` or `IN` counter) → `StatementPostings.claimAndMatch` → the insert ("Entities", "Deposit corrections", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a closed session's page, clicks "Corregir depósito" on a deposit (shown to who holds `cash.read` and `cash.operate`, disabled with the reason for the session's cashier and for the deposit's author). The dialog names the deposit (Fecha, Cuenta bancaria for `bank.read`, Boleta, Monto) and its "Acreditado en su cuenta" (`credited`), and asks "¿Qué hizo el banco?": "Se acreditó en otra cuenta" (only for `bank.read`: "Cuenta donde se acreditó", the company's other active bank accounts), "Se acreditó menos o nada" or "Se acreditó más"; "Monto"; "Motivo" (required, up to 500); for a shortage or an overage the cost centre, business line and project of "Diferencias de caja" as the close proposes them. It says the entry posts today and that the session's close does not change. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections` with `{ kind, amount, targetBankAccountId?, reason, costCenterId?, businessLineId?, projectId? }` and an `Idempotency-Key` |
| 3 | System | Validates the body (E3); for `OTRA_CUENTA` checks the session holds `bank.read`, and with `statementLineId` `bank.read` and `bank.reconcile` (E4) |
| 4 | System | In one transaction: locks the session `FOR SHARE` by its id; checks the caller may see it (E2: `cash.read`), is not its cashier (E5, `CASHIER`) and that it is `CERRADA` (E6); locks the deposit `FOR NO KEY UPDATE` (of that session, E2), checks the caller did not record it (E5, `DEPOSIT_AUTHOR`) and that it is `PENDIENTE_CONCILIACION` (E7); reads its live corrections and computes `credited` and its live overages; checks the amount (E8) |
| 5 | System | Reads the deposit's bank account `FOR SHARE` (its ledger account is the deposit's `debit_account_id`, frozen since its first movement, BR-TRE-002); for `OTRA_CUENTA` the other bank account (`BankAccounts.find`): the company's, active, in GTQ, not the deposit's (E9); on its first movement `markUsed(id, ledgerAccountId)`, else read `FOR SHARE` and checked active and on the same ledger account (BR-TRE-008); both in id order |
| 6 | System | For `FALTANTE` and `SOBRANTE` reads the `CASH_DIFFERENCE` role's account (E10) |
| 7 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks (E13): dated today in Guatemala; `reference` the deposit's slip reference; `concept` "Corrección del depósito {boleta} de la caja {CAJ} · {acreditado en otra cuenta, faltante o sobrante}", cut at 200; `OTRA_CUENTA` (`TB`): line 1 the debit on the other bank account's ledger account, line 2 the credit on the deposit's bank's; `FALTANTE` (`EG`): line 1 the credit on the deposit's bank's, line 2 the debit on the `CASH_DIFFERENCE` account; `SOBRANTE` (`IN`): line 1 the debit on the deposit's bank's, line 2 the credit on the `CASH_DIFFERENCE` account; both lines for the amount, with the session's branch and the dimensions the body names (BR-DIM-002: none filled in); each line's description "Corrección boleta {boleta}"; line 1 is always the bank account whose statement shows the correction |
| 8 | System | Inserts the correction `REGISTRADA` with its entry, accounts and date; inserts the `audit_event` `cash_deposit_correction.record`; stores the answer for the key. Commits |
| 9 | System | Answers `201` with the session (UC-POS-002's shape; the deposit in its `cashDeposits` with the new correction and its `credited`), `Location: /api/v1/cash-sessions/{id}` and `ETag` |
| 10 | Web | Shows "Se registró la corrección del depósito con la partida {número}; acreditado en su cuenta: Q…." and the page |

#### Error Flows

Every refusal saves nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate`: `403` with `params.permission` = `cash.operate`; with it and without `cash.read`, another person's session answers E2 and the caller's own E5 |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004, BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session or the deposit does not exist, belongs to another tenant, the deposit is not of that session, an id is not a UUID, or the caller holds `cash.operate` without `cash.read` and the session is not their own. Answers `404` |

**E3: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on `kind`, on a missing, `null` or blank `reason`, on `amount` without `statementLineId`, and on `targetBankAccountId` for `OTRA_CUENTA` without `statementLineId`; `NOT_ALLOWED_VALUE` on a `kind` outside the three, on `targetBankAccountId` for another kind or with `statementLineId` (the line's bank account is the other account), on `amount` with `statementLineId` (the line gives it), and on `date` without `statementLineId` (a correction is dated today); the dimensions are accepted for every kind; `INVALID_FORMAT` on a UUID, a date or a non-integer amount; `OUT_OF_RANGE` on `amount` below 1 or above 1 000 000 000 000; `TOO_LONG` on `reason` over 500; `INVALID_FORMAT` on a `reason` with a line break or another control character (one line, as the database keeps it); `UNKNOWN_FIELD` on `status`, `entryId`, `bankAccountId` or an unknown field. Answers `400` |
| 2 | Web | Shows each error under its field; the dialog keeps the confirm button disabled until there is a kind, an amount and a reason |

**E4: Bank detail without its permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005; the user's standing rule "bank detail only with `bank.read`")

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `OTRA_CUENTA` correction, or any recorded from a statement line, from a session without `bank.read`: `403` with `params.permission` `bank.read`; from a line without `bank.reconcile`: `403` with `bank.reconcile` (as UC-TRE-012 E1). Before any lock; nothing is saved. The accountant (`CONTADOR`, no `bank.read`) records a shortage or an overage without a line |
| 2 | Web | "Se acreditó en otra cuenta" is offered only for `bank.read`; "Corregir depósito de caja" on a statement line only for `bank.reconcile` |

**E5: The session's cashier or the deposit's author corrects it** (at Step 4) `POS_CORRECTION_SAME_PERSON` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller opened the session (its `cashier_id`), the administrator included, also when a supervisor closed it (BR-POS-008): `422` with `params.role` `CASHIER`, checked on the session before its state (E6). Or the caller recorded the deposit (its `created_by`: a supervisor's after-close deposit, UC-POS-004 A3; the user's decision of 2026-11-27, security review H1), from a statement line too (A1): `422` with `params.role` `DEPOSIT_AUTHOR`, checked once the deposit is locked, before its state (E7). The database refuses both (`cash_deposit_correction_guard`, the author's clause since `V20261127160000__pos_correction_deposit_author`) |
| 2 | Web | "Corregir depósito" disabled with the reason: for the cashier "Usted es el cajero de esta caja: debe corregir sus depósitos otra persona.", for the deposit's author "Usted registró este depósito: debe corregirlo otra persona."; a refusal from the server shows the text of its `role` |

**E6: The session is not closed** (at Step 4) `POS_SESSION_NOT_CLOSED` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `ABIERTA` (its deposits are voided, UC-POS-006, and recorded again) or `EN_REVISION` (its count is not settled: a rejection reopens it). Answers `409` with `params.status` |
| 2 | Web | The page offers "Corregir depósito" only on a closed session |

**E7: The deposit is voided** (at Step 4) `POS_DEPOSIT_STATUS_INVALID` (BR-POS-002, BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The deposit is `ANULADO` (a deposit made after the close and voided, UC-POS-006 A3, also when the void ran at once with this correction). Answers `409` with `params.status` |

**E8: Above what the deposit still credits** (at Step 4, or Step 3 of A1) `POS_CORRECTION_ABOVE_DEPOSIT` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `OTRA_CUENTA` or `FALTANTE` amount above `credited` computed under the deposit's lock (also when another correction took it first), or a `SOBRANTE` that would make the deposit's live overages exceed its amount. Answers `422` with `params.available` (the deposit's `credited`, or for an overage its amount less its live overages), `params.amount` and `params.kind` |
| 2 | Web | "El banco solo tiene acreditados Q… de este depósito en su cuenta." or "Un sobrante no puede pasar del monto del depósito (Q…): regístrelo como movimiento bancario." |

**E9: The other bank account cannot be used** (at Step 5) `VALIDATION_FAILED` (BR-POS-009, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `targetBankAccountId`: `REFERENCE_NOT_FOUND` for an id that is not a bank account of the company; `REFERENCE_INACTIVE` for an inactive one, or one found inactive or on another ledger account once locked; `REFERENCE_NOT_ALLOWED` for the deposit's own bank account or one in another currency. Answers `400` |

**E10: The cash difference account is missing** (at Step 6) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `FALTANTE` or `SOBRANTE` while the `CASH_DIFFERENCE` role names no account. Answers `422` with `params.role` `CASH_DIFFERENCE` |
| 2 | Web | Says the system account is missing and, for `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E11: The statement line cannot be used** (at Step 3 of A1) `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN`, `TRE_LINE_STATUS_INVALID`, `TRE_LINE_AMOUNT_MISMATCH`, `TRE_MATCH_ITEM_INVALID`, `POS_DEPOSIT_HAS_CORRECTIONS` (BR-TRE-011, BR-TRE-015, BR-TRE-016, BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `statementLineId` names no line of the company: `400` with `REFERENCE_NOT_FOUND` on it. The statement takes no match (as UC-TRE-011 E3). The line is matched, discarded, the opening line, of a later statement (UC-TRE-011 E4), not of the bank account the kind needs (`OTHER_ACCOUNT`: the other account's line for `OTRA_CUENTA`, the deposit's for an amount), or a live bank movement, card settlement, deposit correction or cheque's return was recorded from it (`POSTED` with `documentType` and `documentId`, BR-TRE-016, also after that document's match was removed): `409 TRE_LINE_STATUS_INVALID`. The line is not above zero, or for an amount it equals the deposit's (nothing to correct: match them, UC-TRE-011) or does not fit the kind (below the deposit for `SOBRANTE`, above it for `FALTANTE`): `422 TRE_LINE_AMOUNT_MISMATCH` with `lineAmount`, `amount` (the deposit's) and `kind`. For an amount, the deposit's own book item is in a live match or dated after the statement's month end: `422 TRE_MATCH_ITEM_INVALID` (`MATCHED`, `AFTER_MONTH`); or the deposit has a live correction already: `409 POS_DEPOSIT_HAS_CORRECTIONS` with `params.count` (a second correction of an amount is recorded without the line and matched in the reconciliation, UC-TRE-011). Nothing is recorded or matched |

**E12: A date outside the line's window** (at Step 3 of A1) `VALIDATION_FAILED` (BR-TRE-015, BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` before the later of the line's date, the statement's month's first day and the deposit's date, or after the earlier of the month's end and today (BR-TRE-015 as revised 2026-11-27: the business date of the application's clock, in the application only; the database checks the month): `OUT_OF_RANGE` on `date` with `params.min` and `params.max`. A line dated after today has an empty window (`params.min` after `params.max`), its default date refused too. The database refuses a correction dated before its deposit too (the guard, since `V20261127160000__pos_correction_deposit_author`; a correction without a line is dated today, never before) |

**E13: The posting is refused** (at Step 7) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period or a closed one for the date (`409`); an account inactive (`422`, its code); a dimension an account requires that the correction does not name, or an inactive one (`422`, `line` 1 the bank account the statement shows, 2 the other side). No line of a correction copies another entry's, so no exemption applies Since slice 13b: recorded from a bank statement line, the document stays in its month and a closed month refuses it (UC-JRN-001 A-late step 3); otherwise its entry posts today in the current month, the document keeping its date (BR-JRN-018). |

**E14: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5. A replay answers the stored `201`: no second correction, entry, number or match |

**E15: Waited too long for a lock** (at Steps 4 to 8) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another correction or its void, a deposit after the close or its void, a writer of a bank account, the statement or the line, the counter or a close of the period held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: Recorded from a bank statement line, matched at once** (at Steps 1 to 8) (BR-TRE-011, BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a statement's page (UC-TRE-019), a pending line above zero, "Corregir depósito de caja" (for `bank.reconcile`, `cash.read` and `cash.operate`); picks the deposit among the closed sessions' live deposits; the dialog proposes the kind: on another bank account's statement `OTRA_CUENTA` for the line's amount; on the deposit's own account a `FALTANTE` or `SOBRANTE` of the difference between the deposit and the line; the date the window's first day (the later of the line's date, the month's first day and the deposit's date), changeable up to the month end or today, whichever comes first |
| 2 | Web | Sends the body with `statementLineId` and `date`, without `amount` (and without `targetBankAccountId`: the line's bank account is the other one) |
| 3 | System | After Step 4's session and deposit, in treasury's order (`StatementPostings.lockLine`): the line's statement's previous `FOR SHARE` (`CERRADO` or none), the statement `FOR NO KEY UPDATE` (`ABIERTO`), the line `FOR UPDATE` (E11); for `OTRA_CUENTA` the other bank account is the line's, the amount the line's (E8 against `credited`); for an amount the deposit's entry line 1 is held `FOR SHARE` with it, the amount is the difference (E11), and the date is checked (E12) |
| 4 | System | After Step 7, `StatementPostings.claimAndMatch` inserts the match, claims the line for the correction (BR-TRE-016), sets it `CONCILIADA`, raises the statement's version and writes `bank_match.create`: for `OTRA_CUENTA` the line with the correction's line 1 (one to one); for an amount the line with the deposit's line 1 and the correction's line 1 (one line to two items: Q1,000.00 less Q100.00 is the Q900.00 the bank shows) |
| 5 | System | The correction stores `statement_line_id`; the session page names the line's month and statement only for `bank.read` |

**A2: Credited to another account and with another amount** (at Step 1) (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A deposit of Q1,000.00 to "BI Monetaria" that the bank credited as Q900.00 to "Banrural": an `OTRA_CUENTA` of Q900.00 to Banrural, then a `FALTANTE` of Q100.00; the deposit's `credited` is then 0, Banrural's book shows the Q900.00 its statement shows, and "Diferencias de caja" the Q100.00 |

**A3: A deposit made after the close** (at Step 4) (BR-POS-002, BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit with `afterClose` true is corrected the same way; while it has a live correction its void is refused (UC-POS-006 E11), and once its corrections are voided (UC-POS-011) it is voided again as UC-POS-006 A3 says. Its `toDeposit` never changes with a correction: the cash is no longer in the safe |

**A4: The deposit's entry is already matched in a closed month** (at Step 7) (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not a refusal: the correction is a separate book item of the bank's ledger account, dated today, and the deposit's entry is not voided, so the closed reconciliation is not touched. The correction waits as an outstanding item of the month it is dated in until it is matched with the bank's line (UC-TRE-011, or A1) |

**A5: The bank credited nothing** (at Step 1) (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A `FALTANTE` of the whole deposit, without a line (there is none). The deposit's item (a debit) and the correction's (a credit of the same amount) add up to zero: the treasurer matches them together with no line (UC-TRE-011 A5, the user's decision of 2026-11-27, built with 10a-2), so neither stays outstanding; until then both are listed under "Depósitos en tránsito" and "Cheques y pagos en circulación", cancelling out. The same for a deposit moved whole to another account: its item and the `OTRA_CUENTA`'s credit line on its account |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections`: synchronous. `@RequiresPermission("cash.operate")`; the service requires `cash.read` (E2), and `bank.read` and `bank.reconcile` as E4 says. **`Idempotency-Key` required** (it posts to a bank account and takes a number: `API_CONVENTIONS.md`, section 8). **No `If-Match`:** it creates a correction and writes nothing of the session or the deposit; its bound is checked under the deposit's lock, as a deposit's under its session's (UC-POS-004), so there is no stale version to refuse. Accepted with the security review (L2, the user's call of 2026-11-27): two people on stale screens may each post the same correction with their own keys; both are bounded by `credited` under the deposit's lock, and either is voided by a third person (UC-POS-011). Body: `kind` (`OTRA_CUENTA`, `FALTANTE`, `SOBRANTE`), `amount` (cents; without a line only), `targetBankAccountId` (`OTRA_CUENTA` without a line only), `reason` (1 to 500), `statementLineId` (optional), `date` (with a line only; by default the window's first day), `costCenterId`, `businessLineId`, `projectId` (optional). Answers `201` with the session and `Location` the session's URL (a correction has no page of its own).

**The correction's shape**, in the deposit's `corrections` (UC-POS-002), newest first: `{ id, version, kind, amount, correctionDate, reason, status (REGISTRADA, ANULADA), targetBankAccount: { id, name, bankName } (OTRA_CUENTA, only for bank.read), entry: { id, number, status }, reversal: { id, number } or null, statementLine: { statementId, year, month } or null (only for bank.read), reconciliation: { year, month, statementStatus } or null (the live match of its entry's line 1, through treasury.api.BankReconciliations, for every reader, as a deposit's), createdAt, createdBy: { id, name }, voidReason, voidedAt, voidedBy }`. The deposit gains `credited` (cents: what it still credits its own bank account) and `corrections` (`[]` when none).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "kind": "FALTANTE", "amount": 10000, "reason": "El banco acreditó Q900.00 de la boleta BOL-778812: un billete de Q100.00 rechazado por falso." }
```

**Sample Response** `201`, `Location: /api/v1/cash-sessions/{id}`, `ETag: "3"` (the session's, unchanged by a correction), the deposit only:

```json
{ "cashDeposits": [ { "id": "…", "slipReference": "BOL-778812", "amount": 100000, "status": "PENDIENTE_CONCILIACION", "credited": 90000,
                      "corrections": [ { "id": "…", "version": 1, "kind": "FALTANTE", "amount": 10000, "correctionDate": "2026-12-02",
                                         "reason": "El banco acreditó Q900.00 …", "status": "REGISTRADA",
                                         "entry": { "id": "…", "number": "EG-2026-000061", "status": "POSTED" }, "reversal": null,
                                         "statementLine": null, "reconciliation": null,
                                         "createdBy": { "id": "…", "name": "Tesorería Demo" } } ] } ] }
```

The entry: line 1 credits `111020101` 10000, line 2 debits the `CASH_DIFFERENCE` account 10000, both with the session's branch.

**Error codes:** `POS_CORRECTION_ABOVE_DEPOSIT` (422), `POS_CORRECTION_SAME_PERSON` (422), `POS_SESSION_NOT_CLOSED` (409), `POS_DEPOSIT_STATUS_INVALID` (409), `POS_DEPOSIT_HAS_CORRECTIONS` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_LINE_AMOUNT_MISMATCH` (422), `TRE_MATCH_ITEM_INVALID` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The changes of 10a-2 to the built UC-POS-002 and UC-POS-006, and to treasury's UC-TRE-012, UC-TRE-014, UC-TRE-015 and UC-TRE-021, are tested here (TC-POS-010-07, TC-POS-010-11, TC-POS-010-16, TC-POS-010-18), so those use cases keep their built status; UC-TRE-011 A5 is tested under its own use case (TC-TRE-011-11 to TC-TRE-011-13, moved there from TC-POS-010-19 to TC-POS-010-21 with the build, ids never reused), its case with a deposit and its correction in TC-POS-010-16. The api tests live in `integrations` (`integrations.pos`: `CashCorrectionApiTest`, `CashCorrectionVoidApiTest`), as the cash sessions' do.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-010-01 | Correction on screen | A session of the seeded cashier with a cash sale and a deposit, closed balanced by the spec | The treasurer opens the session; "Corregir depósito", "Se acreditó menos o nada", Q1.00, a reason; confirm | The notice with the EG number; the deposit shows the correction and "Acreditado en su cuenta" one quetzal lower | The cashier sees "Corregir depósito" disabled with the reason; the auditor sees the correction and no action; in `finally` the correction is voided by the accountant (UC-POS-011) | e2e |
| TC-POS-010-02 | A shortage posts and freezes nothing | A closed session with a deposit of 100 000 on a bank account, `CASH_DIFFERENCE` named; the clock moved a day after the close | The treasurer: `FALTANTE` 10000 | `201` | The entry `EG-<year>-…` `POSTED`, origin `SALES`, `document` `{ CASH_DEPOSIT_CORRECTION, id, MAIN }`, `reference` the slip, dated today (not the deposit's date): line 1 credit 10000 on the deposit's bank's ledger account, line 2 debit on the `CASH_DIFFERENCE` account, both with the session's branch; the deposit's `credited` 90000, its `status` and `version` unchanged; the session's frozen figures, `toDeposit` and `version` unchanged; one `audit_event` `cash_deposit_correction.record` CRITICAL with the fields of the postconditions; the ledger's `journal_entry.post` | api |
| TC-POS-010-03 | Another bank account (`OTRA_CUENTA`, E4, E9) | A closed session's deposit of 100 000 on account A; account B active in GTQ with no movements; an inactive account C; the accountant (`cash.read`, `cash.operate`, no `bank.read`) | The treasurer: `OTRA_CUENTA` 100000 to B; to A; to C; to a random id; without `targetBankAccountId`; the accountant `OTRA_CUENTA` to B | `201`; `400` with `REFERENCE_NOT_ALLOWED`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `REQUIRED` on `targetBankAccountId`; `403 AUTH_FORBIDDEN` with `bank.read` | The entry `TB`: line 1 debit on B's ledger account, line 2 credit on A's; B's `hasMovements` true (UC-TRE-004 then refuses a change of its ledger account); `credited` 0; `audit_event` INFO; the accountant's answer of UC-POS-002 shows the correction without `targetBankAccount` | api |
| TC-POS-010-04 | An overage and its bound | A closed session's deposit of 50 000 | `SOBRANTE` 30000; `SOBRANTE` 20001; `SOBRANTE` 20000 | `201`; `422 POS_CORRECTION_ABOVE_DEPOSIT` with `available` 20000, `amount` 20001, `kind` `SOBRANTE`; `201` | The first entry `IN`: line 1 debit on the bank's account, line 2 credit on `CASH_DIFFERENCE`; `credited` 80000, then 100000 | api |
| TC-POS-010-05 | `credited` never below zero (E8, A2) | A deposit of 100 000 | `OTRA_CUENTA` 90000 to B; `FALTANTE` 10001; `FALTANTE` 10000; `OTRA_CUENTA` 1 | `201`; `422 POS_CORRECTION_ABOVE_DEPOSIT` with `available` 10000; `201`; `422` with `available` 0 | `credited` 10000, then 0; the refused ones took no number | api |
| TC-POS-010-06 | Who may correct (E1, E2, E5) | C1's session closed by C1, with a deposit; cashier C2 (`CAJERO`); the auditor (`cash.read` only); an administrator who opened and closed their own session with a deposit; another administrator; a session of a cashier D left orphaned (D's profile without `cash.operate`) and closed by a supervisor, then D given a profile with `cash.read` and `cash.operate` again | As C1 on their own; as C2; as the auditor; the first administrator on their own; the second administrator on it; the supervisor's closed session as D and as the supervisor | `422 POS_CORRECTION_SAME_PERSON` with `CASHIER`; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; `422` with `CASHIER`; `201`; `422` with `CASHIER` for D (a cashier also when a supervisor closed the session), `201` for the supervisor | Nothing saved by the refusals; as the owner role the guard refuses a correction whose `created_by` is the session's cashier | api |
| TC-POS-010-07 | States of the session and the deposit (E6, E7, A3; UC-POS-006 E11) | An open session with a deposit; a session in review with one; a closed session with a voided after-close deposit and a live after-close deposit | A correction of each; then UC-POS-006 on the live after-close deposit; then UC-POS-011 voids its correction and UC-POS-006 again | `409 POS_SESSION_NOT_CLOSED` with `ABIERTA`, then `EN_REVISION`; `409 POS_DEPOSIT_STATUS_INVALID` with `ANULADO`; `201` for the live after-close deposit; UC-POS-006 `409 POS_DEPOSIT_HAS_CORRECTIONS` with `count` 1; `200`; `200` | `toDeposit` unchanged by the correction and back by the deposit's amount after its void | api |
| TC-POS-010-08 | Invalid body (E3) | A closed session's deposit | No `kind`; `kind` `OTRO`; no reason; `"   "`; 501 characters; `FALTANTE` without `amount`; `amount` 0; `targetBankAccountId` on a `FALTANTE`; `date` without a line; `"status": "ANULADA"`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E3 on their fields; every error of a body in one answer | api |
| TC-POS-010-09 | The posting is refused (E10, E13) | `CASH_DIFFERENCE` unnamed; then named on an account that requires a cost centre; today's period closed | `FALTANTE`; `FALTANTE` without a cost centre; with it; with today's period closed | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `CASH_DIFFERENCE`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2; `201`; `409 JRN_PERIOD_CLOSED` | No correction, number or match by a refusal | api |
| TC-POS-010-10 | From a statement line (A1, E11, E12) | A deposit of 100 000 on A dated the 28th; A's statement of the month with a line +90 000 on the 29th and a line +100 000; B's statement with a line +100 000; the treasurer; a user with `cash.read`, `cash.operate`, `bank.read` and not `bank.reconcile` | From A's +90 000: `FALTANTE`; then a second correction from A's +100 000; from B's line `OTRA_CUENTA` on another deposit; a `SOBRANTE` from the +90 000 line; a line equal to the deposit; `date` the 27th; `date` after the month end; as the user without `bank.reconcile`; on a statement whose previous is open; (the clock on the deposits' day, the 26th, a line of that day and one of the 28th) `date` the day after today, the later line with no date, then `date` today | `201` (amount 10000, a match of the line with the deposit's line 1 and the correction's line 1); `409 POS_DEPOSIT_HAS_CORRECTIONS`; `201` (a match of B's line with the correction's line 1); `422 TRE_LINE_AMOUNT_MISMATCH` with `kind` `SOBRANTE`; `422 TRE_LINE_AMOUNT_MISMATCH`; `400` with `OUT_OF_RANGE` on `date` (`min` the 29th) twice; `403 AUTH_FORBIDDEN` with `bank.reconcile`; `409 TRE_STATEMENT_PREVIOUS_OPEN`; `400` with `OUT_OF_RANGE` on `date` (`max` today) twice, then `201` dated today | The lines `CONCILIADA`; the matches' `total` 90000 and 100000; the statement's version +1 each; `bank_match.create` written; the correction dated the 29th by default; a deposit whose own item is in a live match answers `422 TRE_MATCH_ITEM_INVALID` with `MATCHED`; nothing recorded by the refusals after today (BR-TRE-015 as revised 2026-11-27) | api |
| TC-POS-010-11 | One posting per line, both ways (BR-TRE-016; UC-TRE-012 E9, UC-TRE-015 E8) | A line from which a bank movement was recorded (UC-TRE-012), its match removed; a line from which a correction was recorded, its match removed | A correction from the first; a bank movement, a card settlement and a returned cheque (UC-SAL-011) from the second; a match of the second with its correction (UC-TRE-011) | `409 TRE_LINE_STATUS_INVALID` `POSTED` with `documentType` `BANK_MOVEMENT`; three times `409 TRE_LINE_STATUS_INVALID` `POSTED` with `documentType` `CASH_DEPOSIT_CORRECTION` and its id; `201` | Nothing else written; as the owner role a second live claim of a line is refused by `bank_statement_line_claim_line_uq` | api |
| TC-POS-010-12 | Idempotent replay and audit | A closed session's deposit | The same key and body twice; the same key with another body; no key | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One correction, one entry, one number, one `cash_deposit_correction.record` | api |
| TC-POS-010-13 | Tenant isolation | A closed session's deposit and a bank account of tenant A | A correction as a treasurer of B on A's session; with B's session and A's deposit; on B's deposit naming A's bank account; from A's statement line on B's deposit | `404 RESOURCE_NOT_FOUND` twice; `400` with `REFERENCE_NOT_FOUND` on `targetBankAccountId`; `400` with `REFERENCE_NOT_FOUND` on `statementLineId` | Nothing saved in either tenant | api |
| TC-POS-010-14 | At once (the races) | A deposit of 100 000; an after-close deposit of 50 000 | Two `FALTANTE` of 60000 on the first at once (two people); a correction of the after-close deposit and its void (UC-POS-006) at once; a correction and a void of an earlier correction of the same deposit (UC-POS-011) at once | One `201` and one `422 POS_CORRECTION_ABOVE_DEPOSIT` with `available` 40000; either the correction `201` and then the void `409 POS_DEPOSIT_HAS_CORRECTIONS`, or the void `200` and then the correction `409 POS_DEPOSIT_STATUS_INVALID`; both `200`/`201` in either order with `credited` exact | No deadlock in any pair; `credited` never below 0 | api |
| TC-POS-010-15 | The database keeps the correction | A recorded correction | As the owner role, each refused at commit or at once: a correction above `credited`; an overage above the deposit's amount; on an open session; on a voided deposit; by the session's cashier; `OTRA_CUENTA` to the deposit's own account; its amount, kind, accounts or date changed; a delete; its entry voided alone by SQL; an entry naming it that it does not name; an entry whose lines are not the kind's (another account, side, amount or type); a void of an after-close deposit with a live correction | The database refuses each | The guards and the deferred checks name the failure; no delete grant | api |
| TC-POS-010-16 | The reconciliation (A4; UC-TRE-014, UC-TRE-021) | A deposit whose entry is matched in a closed reconciliation of November; a `FALTANTE` recorded in December without a line | `GET` December's book items (UC-TRE-021); the report of December (UC-TRE-014); the session (UC-POS-002) | `201` for the correction (not refused by the closed month); `200` each | The item's `document` `{ CASH_DEPOSIT_CORRECTION, id }`, `bankReference` the slip (through `BookItemDetails`); the report lists it under `CHEQUES_EN_CIRCULACION` until matched; the deposit's `reconciliation` still November `CERRADO`, the correction's `null`, then `{ 2026, 12, ABIERTO }` once matched; (UC-TRE-011 A5, moved from TC-POS-010-19) a deposit the bank never credited and its `FALTANTE` of the whole deposit matched together with no line: the match's `total` 0, both `reconciliation` this month, and once the month is closed the correction's void `409 TRE_ENTRY_RECONCILED` | api |
| TC-POS-010-17 | The journal does not void it (UC-JRN-003, UC-JRN-004) | A correction's entry | `GET /journal-entries/{its entry}`; `POST /journal-entries/{it}/void` with `journal.void` | `200` with `document` `{ CASH_DEPOSIT_CORRECTION, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `CASH_DEPOSIT_CORRECTION` | The entry and the correction unchanged | api |
| TC-POS-010-18 | What the session's page shows (UC-POS-002) | A deposit with an `OTRA_CUENTA` recorded from a line and a voided `FALTANTE`; its cashier (`CAJERO`), the accountant (no `bank.read`), the treasurer | `GET /cash-sessions/{id}` as each | `200` each | Each sees `credited` and both corrections, newest first, with `reconciliation`; only the treasurer's carry `targetBankAccount` and `statementLine`; the voided one with `reversal`, `voidReason`, `voidedBy`. Fix round (security review L1): a session with deposits on two accounts and an `OTRA_CUENTA` of the first to the second's account: the correction's `targetBankAccount` only for the treasurer (`bank.read`), never for the cashier, who still sees the second deposit's `bankAccount` | api |
| TC-POS-010-22 | A correction from a line and the statement's writers at once (the lock order, built 2026-11-27) | A closed session's deposits; the deposit's account's statement with a line for a shortage, a line and a book item to match, a live match; another account's statement; a third account's statement | At once, three times: a correction from a line and a match of another line of the statement; a correction from another account's line and the removal of a match of the first statement; a correction from a line and the close of its statement; a correction's void (its line's match removed) and a bank movement from its line | `201` and `201`; `201` and `200`; the correction `201` and the close `412`, or the close `200` and the correction `409`; the void `200` and the movement `201` or `409 TRE_LINE_STATUS_INVALID` `POSTED` | No deadlock (no `503`); the line's live claim, when any, the movement's | api |
| TC-POS-010-23 | The deposit's author does not correct it (E5; the user's decision of 2026-11-27, security review H1) | A session of the cashier closed with Q500.00 left in the safe; a TESORERIA-like user (`cash.read`, `cash.operate`, not the cashier) records an after-close deposit of it (UC-POS-004 A3); a second such session and a user with `bank.read` and `bank.reconcile` too who records its after-close deposit; that account's statement with a line of Q400.00 | The first user: `FALTANTE` of the whole deposit; the second from the line (A1); then the accountant on the first deposit; as the owner role a correction whose `created_by` recorded the deposit, and one dated the day before its deposit | `422 POS_CORRECTION_SAME_PERSON` with `role` `DEPOSIT_AUTHOR` twice; `201` for the accountant; the database refuses both forges | Nothing saved by the refusals: no correction, no entry, the line `PENDIENTE`; the guard names the author's and the date's failure; the same forge by another person on the deposit's day passes | api |
| TC-POS-010-24 | A correction from a statement line on screen (A1; added with the web stage of 10b, the 10a-2 carry-over) | A closed session of the seeded cashier with a deposit of Q10.00 on "BI Monetaria principal"; the treasurer; a statement of "BAC Monetaria quetzales" the spec imports with a line of +10.00 | On the statement's page, "Corregir depósito de caja" on the line; the session, the deposit, a reason; "Registrar corrección" | The notice with the slip and the entry's number; the line under "Conciliadas"; the session's page shows the correction "Acreditado en otra cuenta" and the deposit crediting Q0.00 in its own account | The dialog proposed `OTRA_CUENTA` for the whole deposit; in `finally` the statement is discarded whole (its match removed), the correction voided by the accountant and the sales voided after the close | e2e |

### UC-POS-011: Void a deposit correction

**Goal:** A person other than its author and the session's cashier cancels a deposit correction recorded by mistake, without erasing it.

**Description:** Designed and built with increment 10a-2 (2026-11-27, BR-POS-009). Voids a `REGISTRADA` correction with a reason: in one transaction it reverses its entry through `ledger.api.Postings.voidFor(CASH_DEPOSIT_CORRECTION, id)`, dated like the entry, so a closed period refuses it (BR-JRN-005); the correction becomes `ANULADA` and stays listed with its entry and reversal; the deposit's `credited` returns. Refused for the correction's author (BR-APR-007) and for the session's cashier, while the entry is matched in a closed reconciliation month (BR-TRE-013), and for an overage whose void would leave the deposit crediting less than zero (an `OTRA_CUENTA` or `FALTANTE` recorded since used it). A correction recorded from a statement line frees the line (BR-TRE-016); its match, if the statement is still open, stays and names the voided entry, and that month does not close until the match is removed (UC-TRE-011 A2, UC-TRE-023), as for a bank movement's void.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Anular corrección" on a correction of a deposit on the session's page; writes the reason and confirms |

**Preconditions:** Permissions `cash.read` and `cash.operate`. The caller recorded neither the correction nor opened the session. The correction `REGISTRADA`; the period of its date open.

**Postconditions (Success):** The correction `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV`; the deposit's `credited` back; a claimed line released; an `audit_event` `cash_deposit_correction.void` (CRITICAL for `FALTANTE` and `SOBRANTE`, INFO for `OTRA_CUENTA`) with the session's number, the slip reference, the kind, the amount, the reason and the reversal's number; the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-POS-009, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-TRE-013, BR-TRE-016, BR-AUD-002, BR-APR-005

**Prototype:** none (UC-POS-010).

**Lock order:** the session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` → the correction `FOR NO KEY UPDATE` → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds` read) → `StatementPostings.release` (the claim `FOR UPDATE`; the line itself is not locked) → the update ("Entities", "Deposit corrections", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the session's page, clicks "Anular corrección" on a live correction (shown to who holds `cash.read` and `cash.operate`, disabled with the reason for its author and for the session's cashier). The dialog names the correction, its kind, amount and entry, says the entry is reversed and the deposit's "Acreditado en su cuenta" returns, and asks for the reason (required, up to 500). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections/{correctionId}/void` with `{ "reason": "…" }` and `If-Match: "<the correction's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the session `FOR SHARE` and checks the caller may see it (E2) and is not its cashier (E5); locks the deposit `FOR NO KEY UPDATE` (of that session) and the correction `FOR NO KEY UPDATE` (of that deposit, E2); checks the caller did not record the correction (E4, `ledger.api.refuseVoidByAuthor`), that it is `REGISTRADA` (E6), then its version (E10); for a `SOBRANTE`, that the deposit's `credited` less its amount is not below zero (E7); reverses the entry through `Postings.voidFor(CASH_DEPOSIT_CORRECTION, correctionId, reason)` (the period shared and open, E9; the next `RV` number; `EntryVoidHolds`, E8); releases the line's claim (`StatementPostings.release`) when it has one; sets the correction `ANULADA` with the reason, who and when, raising its version; inserts the `audit_event` |
| 5 | System | Answers `200` with the session (UC-POS-002's shape; the correction at its new version with its `reversal`) and the session's `ETag` |
| 6 | Web | Shows "Se anuló la corrección; acreditado en su cuenta: Q…." and the page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate`: `403` with `params.permission` `cash.operate` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session, the deposit or the correction does not exist, belongs to another tenant, is not of the one before it in the path, an id is not a UUID, or the caller holds `cash.operate` without `cash.read` and the session is not their own. Answers `404` |

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; a line break or another control character: `INVALID_FORMAT` (one line); any other field: `UNKNOWN_FIELD`. Answers `400` |

**E4: Its author voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded the correction (`created_by`), the administrator included. Answers `422` with `params.document` `CASH_DEPOSIT_CORRECTION`. The database refuses it too (the correction's guard) |
| 2 | Web | "Anular corrección" disabled with "Usted registró esta corrección: debe anularla otra persona." |

**E5: The session's cashier voids it** (at Step 4) `POS_CORRECTION_SAME_PERSON` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller opened the session. Answers `422` with `params.role` `CASHIER`. The database refuses it too |

**E6: Already voided** (at Step 4) `POS_CORRECTION_STATUS_INVALID` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The correction is `ANULADA`, also when two voids run at once and the other got there first. Answers `409` with `params.status` |

**E7: An overage another correction relies on** (at Step 4) `POS_CORRECTION_ABOVE_DEPOSIT` (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `SOBRANTE` whose void would leave the deposit's `credited` below zero (an `OTRA_CUENTA` or `FALTANTE` recorded since moved the overage). Answers `422` with `params.available` (the `credited` now), `params.amount` and `params.kind` `SOBRANTE`; the later correction is voided first |

**E8: Matched in a closed bank reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The correction's entry has a line in a live match of a `CERRADO` statement: `Postings.voidFor` asks treasury's `EntryVoidHolds` after locking the entry. Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for `bank.read`. The database refuses it too. Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the line's claim released (TC-JRN-004-38) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024) |

**E9: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the correction's date is closed. Answers `409` with `year` and `month` Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E10: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the correction's version while it is still `REGISTRADA`: `412` with `params.current`. No `If-Match`: `428` |

**E11: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another correction of the deposit or its void, the `RV` counter, a close of the period or of the reconciliation held past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

#### Alternative Flows

**A1: A correction matched in an open statement** (at Step 4) (BR-TRE-013, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The void goes on; the match stays and shows the item `VOIDED`, so that month does not close until the treasurer removes it (UC-TRE-023); the line is no longer claimed, so once unmatched it takes a new posting |

**A2: Recorded again** (after Step 6) (BR-POS-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The right correction is recorded (UC-POS-010); the voided one stays listed with its reversal |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits/{depositId}/corrections/{correctionId}/void`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read` (E2). **`If-Match` required** (the correction's version, which UC-POS-002 gives with each correction). `Idempotency-Key` not used: the version guards it (a repeat finds the correction `ANULADA` and answers `409 POS_CORRECTION_STATUS_INVALID`), as a deposit's void (UC-POS-006). Body `{ "reason": "…" }` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "El banco reversó su nota: acreditó el depósito completo." }
```

**Sample Response** `200`, `ETag: "3"` (the session's): the deposit with `credited` back, and the correction `{ "status": "ANULADA", "version": 2, "voidReason": "…", "voidedAt": "…", "voidedBy": { … }, "entry": { "status": "VOIDED" }, "reversal": { "number": "RV-2026-000031" } }`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `POS_CORRECTION_SAME_PERSON` (422), `POS_CORRECTION_STATUS_INVALID` (409), `POS_CORRECTION_ABOVE_DEPOSIT` (422), `TRE_ENTRY_RECONCILED` (409), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-011-01 | Void on screen | A correction the spec records as the treasurer on the seeded cashier's closed session | The accountant: "Anular corrección", a reason, confirm | The notice; the correction "Anulada" with its reversal's number; "Acreditado en su cuenta" back | The treasurer sees "Anular corrección" disabled with the reason | e2e |
| TC-POS-011-02 | The void reverses the entry | A `FALTANTE` of 10 000 on a deposit of 100 000, `credited` 90 000 | The accountant voids it | `200` | The entry `VOIDED` with an `RV` reversal on its date mirroring it; the correction `ANULADA` with `voidReason`, `voidedBy`, `version` 2; `credited` 100000; one `audit_event` `cash_deposit_correction.void` CRITICAL with the fields of the postconditions; the ledger's `journal_entry.void` and `journal_entry.post` | api |
| TC-POS-011-03 | Its author and the cashier cannot void it (E4, E5) | A correction recorded by an administrator; a session whose cashier is a second administrator, with a correction by the treasurer | The first administrator voids theirs; the second administrator voids the treasurer's; then the accountant both | `422 JRN_VOID_BY_AUTHOR` with `document` `CASH_DEPOSIT_CORRECTION`; `422 POS_CORRECTION_SAME_PERSON` with `CASHIER`; `200` twice | After the refusals nothing changed and no `RV` number was taken; as the owner role the guard refuses `voided_by` equal to `created_by` or to the cashier | api |
| TC-POS-011-04 | Who may void (E1, E2) | A correction of C1's session; cashier C2 (`CAJERO`); the auditor | A void as each | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `cash.operate` | Nothing changed | api |
| TC-POS-011-05 | Already voided, two at once (E6) | A voided correction; a live one voided by two requests at once | A void of each | `409 POS_CORRECTION_STATUS_INVALID` with `ANULADA`; one `200` and one `409` or `412` | One reversal only | api |
| TC-POS-011-06 | The void frees the line (BR-TRE-016, A1) | An `OTRA_CUENTA` recorded from a line of B's open statement | Void it; a bank movement from the line (UC-TRE-012); remove the match (UC-TRE-023); a bank movement from the line again | `200`; `409 TRE_LINE_STATUS_INVALID` `MATCHED`; `200`; `201` | Before the removal B's statement does not close (`409 TRE_RECONCILIATION_MATCH_VOIDED`); the claim released at the void | api |
| TC-POS-011-07 | An overage relied on (E7) | A deposit of 50 000 with a `SOBRANTE` of 10 000, then an `OTRA_CUENTA` of 60 000 | Void the `SOBRANTE`; void the `OTRA_CUENTA`; void the `SOBRANTE` | `422 POS_CORRECTION_ABOVE_DEPOSIT` with `available` 0, `amount` 10000; `200`; `200` | `credited` 0, 60000, 50000 | api |
| TC-POS-011-08 | Reconciled, period closed (E8, E9) | A correction matched in a closed reconciliation; another dated in a month closed since | A void of each | `409 TRE_ENTRY_RECONCILED` with `year` and `month` (and `bankAccountId`, `statementId` for the treasurer, not for the accountant); `409 JRN_PERIOD_CLOSED` | No number taken | api |
| TC-POS-011-09 | Body and versions (E3, E10) | A correction at version 1 | No reason; 501 characters; an extra field; `If-Match: "0"`; no `If-Match` | `400` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Unchanged | api |
| TC-POS-011-10 | Tenant isolation | A correction of tenant A | A void as a treasurer of B; with B's session and deposit ids and A's correction id | `404 RESOURCE_NOT_FOUND` twice | Nothing changes in either tenant | api |
| TC-POS-011-11 | The database keeps the void | A live and a voided correction | As the owner role: `ANULADA` without a reason; an `ANULADA` one set back; its entry left `POSTED` while `ANULADA`; a void of a `SOBRANTE` that leaves `credited` below zero; its claim left `ACTIVA` while `ANULADA` | The database refuses each | The guard and the deferred checks name the failure | api |

---

### UC-POS-012: List the cash terminals

**Goal:** The administrator sees the company's terminals; a cashier picks a free one at "Abrir caja".

**Description:** Written with slice 15b stage 1 (2026-12-10, c-42, c-93 a, BR-POS-010). Returns the company's cash terminals by code, with their branch, state and whether an open session holds them (`busy`). The session holding a terminal (`openSession`: its number and cashier) is named for a holder of `cash.read` or `cash.configure`; a cashier with `cash.operate` alone sees only that the terminal is taken. "Abrir caja" (UC-POS-003) reads the active terminals of the chosen branch with `free=true`; "Cajas" (`/ventas/caja/terminales`, for `cash.configure`) lists them all.

| Field | Value |
|---|---|
| Primary Actor | Cash reader (and the cashier at "Abrir caja") |
| Trigger | Opens "Cajas"; or picks a branch in "Abrir caja" |

**Preconditions:** Any of `cash.configure`, `cash.read`, `cash.operate`.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-010, BR-APR-005

**Prototype:** none (V231 has no terminals; the answers c-42 and c-93 a).

**Counts:** none (paged, `hasNext`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cajas", or picks a branch in "Abrir caja" |
| 2 | Web | Sends `GET /api/v1/cash-terminals` with any of `branchId`, `status` (repeatable), `free`, `sort`, `page`, `size` |
| 3 | System | Checks the session holds one of the three codes (E1); validates the parameters (E2) |
| 4 | System | Reads the company's terminals with the open session of each (through `cash_session_terminal_open_key`), filtered and sorted, `size + 1` rows |
| 5 | System | Answers `200` with `items` (the terminal's shape below) and `page` |

The terminal's shape (`CashTerminalResponse`): `id`; `branch` `{ id, code, name, active }`; `code`; `name`; `status` (`ACTIVA`, `INACTIVA`); `busy` (an `ABIERTA` session holds it); `openSession` `{ id, number, cashier { id, name } }` or `null` (for `cash.read` or `cash.configure` only); `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`.

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | None of the three codes: `403` with `params.permission` `cash.configure` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `branchId` that is not a UUID, a `status` outside its values, `free` other than `true` or `false`, `branchId` or `free` repeated: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`; a `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A cashier picks a terminal** (at Step 1) (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Abrir caja" sends `branchId`, `status=ACTIVA` and `free=true`; with none it says "Esta sucursal no tiene cajas libres." and does not send UC-POS-003 |

#### API Endpoint

`GET /api/v1/cash-terminals`: synchronous. Access: `@AuthenticatedOnly`, decided by the service (any of the three codes). Offset pagination (`page`, `size` up to 200, 50 by default), `hasNext`, no total.

- **Default sort:** `code` ascending, then `id` (the tie break follows the first key's direction).
- **Sortable:** `code`, `name` (`-` for descending).
- **Filter whitelist:** `branchId`, `status` (repeatable: `ACTIVA`, `INACTIVA`), `free` (`true`: no `ABIERTA` session holds it; `false`: one does).

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "branch": { "id": "…", "code": "0101", "name": "Central", "active": true }, "code": "CAJA-01", "name": "Caja 1", "status": "ACTIVA", "busy": true, "openSession": { "id": "…", "number": "CAJ-2026-000015", "cashier": { "id": "…", "name": "Cajero Demo" } }, "version": 1, "createdAt": "…", "createdBy": "…", "updatedAt": "…", "updatedBy": "…" } ], "page": { "page": 1, "size": 50, "hasNext": false } }
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-012-01 | Order, filters, who sees the open session, tenant | Terminals `A` at B1 and at B2, `B` at B1 deactivated; a cashier's session open on B1's `A`; a user with none of the codes; a second company | `GET` as the administrator; `sort=-code`; `sort=branch`; `free=maybe`; `branchId=B1`; `status=INACTIVA`; `free=false`; `free=true&branchId=B1`; as a second cashier (`CAJERO`) with `free=false`; as the user with none; as the second company's administrator | The two `A` by id, then `B`; `B` then the two `A` by id descending; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; B1's two; `B`; B1's `A`; `B`; `busy` with `openSession` `null`; `403 AUTH_FORBIDDEN` with `cash.configure`; none | The administrator's `openSession` names the session and its cashier | api |
| TC-POS-012-05 | The database keeps the terminal | A terminal `DB-1`; then a session open on it | As the owner role: an insert `INACTIVA`; a code `db 2`; the code `DB-1` again at the branch; the code changed; the branch changed; a change without raising the version; a delete; a truncate; the deactivation while the session is open | The database refuses each | `BR-POS-010`, `cash_terminal_code_ck`, `cash_terminal_branch_code_uq` named; the terminal still `ACTIVA` | api |

### UC-POS-013: Create a cash terminal

**Goal:** The administrator adds a till (caja) to a branch.

**Description:** Written with slice 15b stage 1 (2026-12-10, c-42, c-93 a, D8, BR-POS-010). Creates an active terminal at an active branch of the company with a code unique at that branch and a name. Terminals are managed with `cash.configure` (`ADMIN` only, D8: no new code). The demo seeds give each branch of the first demo company and of the practice company two terminals (`CAJA-01`, `CAJA-02`: the cashier's and the supervisor's, list 15b "Raised" 3).

| Field | Value |
|---|---|
| Primary Actor | Cash administrator |
| Trigger | "Nueva caja" on "Cajas"; picks the branch, types the code and the name; saves |

**Preconditions:** Permission `cash.configure`; `dimension.read` for the branch picker.

**Postconditions (Success):** A terminal `ACTIVA` at version 1; an `audit_event` `cash_terminal.create` (INFO) with the branch's code, the code, the name and the status.

**Rules:** BR-POS-010, BR-APR-005

**Prototype:** none (answers c-42, c-93 a).

**Lock order:** the branch `FOR SHARE` → the insert ("Entities", "Cash terminals").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | In "Nueva caja", picks "Sucursal" (active branches), types "Código" (upper case, digits and dashes) and "Nombre"; saves |
| 2 | Web | Sends `POST /api/v1/cash-terminals` with `{ branchId, code, name }` and an `Idempotency-Key` |
| 3 | System | Validates the body (E3) |
| 4 | System | In one transaction: reads the branch `FOR SHARE` (E4); inserts the terminal `ACTIVA` unless the code is taken at the branch (E5); inserts the `audit_event`; stores the answer for the key. Commits |
| 5 | System | Answers `201` with the terminal (UC-POS-012's shape), `Location` and `ETag: "1"` |
| 6 | Web | "Se creó la caja {código} en {sucursal}." and the list |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.configure`: `403` with `params.permission` `cash.configure` |
| 2 | Web | "Cajas" and "Nueva caja" show only for `cash.configure` |

**E3: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on a missing `branchId`, `code` or `name`; `INVALID_FORMAT` on a `branchId` that is not a UUID, a `code` outside `^[A-Z0-9-]{1,20}$` or a name with a control character; `TOO_LONG` on a code over 20 or a name over 60; `UNKNOWN_FIELD` on `status` or any other field: `400` |

**E4: The branch cannot be used** (at Step 4) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REFERENCE_NOT_FOUND` on `branchId` for an id that is not a branch of the company; `REFERENCE_INACTIVE` for an inactive branch: `400` |

**E5: The code is taken** (at Step 4) `POS_TERMINAL_CODE_TAKEN` (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another terminal of the branch has the code, also when two creations run at once (the second waits on the unique key and inserts nothing): `409` with `params.code` and `params.branch` (the branch's code) |
| 2 | Web | "La sucursal {sucursal} ya tiene una caja {código}." under "Código" |

**E6: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5 |

#### Alternative Flows

**A1: The same code at another branch** (at Step 4) (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A code is unique per branch: `CAJA-01` at two branches are two terminals |

#### API Endpoint

`POST /api/v1/cash-terminals`: synchronous. `@RequiresPermission("cash.configure")`. **`Idempotency-Key` required** (a create). Body: `branchId`, `code`, `name`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "code": "CAJA-03", "name": "Caja 3" }
```

**Sample Response** `201`, `Location: /api/v1/cash-terminals/{id}`, `ETag: "1"`: the terminal `ACTIVA`, `busy` false, `openSession` `null`.

**Error codes:** `VALIDATION_FAILED` (400), `POS_TERMINAL_CODE_TAKEN` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-013-01 | Create, audit, replay, code taken, body, branch, permission | A new company; the administrator; an inactive branch; a user with `cash.read` and `cash.operate` | `CAJA-01` at B1 with a key; the same key and body; the same key with another code; `CAJA-01` at B1 again; at B2; `{}`; a code `caja 1`; 21 characters; a name of 61; `status`; the inactive branch; a random branch; as the other user | `201` with `ETag: "1"` and `Location`; the stored `201`; `422 IDEMPOTENCY_KEY_REUSED`; `409 POS_TERMINAL_CODE_TAKEN` with `code` and `branch`; `201`; `400` with `REQUIRED` three times, `INVALID_FORMAT`, `TOO_LONG` twice, `UNKNOWN_FIELD`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `cash.configure` | One `cash_terminal.create` INFO with the branch, code and status; two terminals in all | api |
| TC-POS-013-02 | Terminals on screen | The seeded administrator of the first demo company | "Cajas"; "Nueva caja" at the first branch with a code the run makes; then rename it; "Desactivar"; "Activar" | The notice; the row with its branch and "Activa"; the new name; "Inactiva"; "Activa" | The treasurer (no `cash.configure`) does not find "Cajas" in the menu | e2e |

### UC-POS-014: Change a cash terminal

**Goal:** The administrator renames a till, or takes one out of service and back.

**Description:** Written with slice 15b stage 1 (2026-12-10, BR-POS-010). Changes a terminal's name or state (`ACTIVA`, `INACTIVA`), a merge patch under `If-Match`. Its code and branch never change. A terminal is not deactivated while a session `ABIERTA` or `EN_REVISION` holds it (an `EN_REVISION` one reopens on it if its review is rejected, UC-POS-007 E10); an inactive terminal takes no new session (UC-POS-003 E7) and stays on the sessions it held.

| Field | Value |
|---|---|
| Primary Actor | Cash administrator |
| Trigger | "Cambiar nombre", "Desactivar" or "Activar" on a row of "Cajas" |

**Preconditions:** Permission `cash.configure`.

**Postconditions (Success):** The terminal changed, `version` one higher; an `audit_event` `cash_terminal.update` (INFO) with the code, name and status before and after.

**Rules:** BR-POS-010, BR-APR-005

**Prototype:** none.

**Lock order:** the terminal `FOR NO KEY UPDATE` → its sessions read → the update ("Entities", "Cash terminals").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Renames the terminal in its dialog, or chooses "Desactivar" (confirmed) or "Activar" |
| 2 | Web | Sends `PATCH /api/v1/cash-terminals/{id}` with `{ name }` or `{ status }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (E4) and the header (E3) |
| 4 | System | In one transaction: locks the terminal `FOR NO KEY UPDATE` (E2); checks the version (E3); with nothing changed answers as it is (A1); for a deactivation reads its sessions `ABIERTA` or `EN_REVISION` (E5); updates it, raising the version; inserts the `audit_event`. Commits |
| 5 | System | Answers `200` with the terminal and the new `ETag` |
| 6 | Web | "Se actualizó la caja {código}." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.configure`: `403` with `params.permission` `cash.configure` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant or is not a UUID: `404` |

**E3: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the terminal's version: `412` with `params.current`. No `If-Match`: `428` |
| 2 | Web | Reloads the list |

**E4: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `null` or blank `name`, `TOO_LONG` over 60; `INVALID_FORMAT` on a `status` other than `ACTIVA` or `INACTIVA`; `UNKNOWN_FIELD` on `code`, `branchId` or any other field: `400` |

**E5: A session holds it** (at Step 4) `POS_TERMINAL_IN_USE` (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deactivation while a session `ABIERTA` or `EN_REVISION` names the terminal: `409` with `params.session` (its number) and `params.sessionId`. The database refuses it too (the terminal's guard) |
| 2 | Web | "La caja {código} tiene la sesión {CAJ} abierta o en revisión: ciérrela antes de desactivarla." |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same name and status as stored: `200` as it is, same version, no audit event; the version check still applies |

#### API Endpoint

`PATCH /api/v1/cash-terminals/{id}`: synchronous. `@RequiresPermission("cash.configure")`. **`If-Match` required.** `Idempotency-Key` not used (the version guards it). A merge patch: `name`, `status`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "status": "INACTIVA" }
```

**Sample Response** `200`, `ETag: "2"`: the terminal `INACTIVA`.

**Error codes:** `VALIDATION_FAILED` (400), `POS_TERMINAL_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-014-01 | Rename, deactivate in use, versions, body, permission | A terminal at version 1; the administrator; a cashier; a user with `cash.read` and `cash.operate` | The same name; a new name; a stale version; `code`, `branchId` and `status: CERRADA`; a random id; the deactivation while the cashier's session is open, then while it is in review; the review confirmed, then the deactivation and the activation; as the other user | `200` with `ETag: "1"` and no event; `200` version 2; `412`; `400` with `UNKNOWN_FIELD` twice and `INVALID_FORMAT`; `404`; `409 POS_TERMINAL_IN_USE` with `sessionId` twice; `200` `INACTIVA`, `200` `ACTIVA`; `403 AUTH_FORBIDDEN` | One `cash_terminal.update` with the name before and after | api |

---

### UC-POS-017: Record a cashier's shortage repayment

**Goal:** A supervisor, the treasurer or the accountant takes at the till the cash a cashier hands over for a shortage the reviewer put on that cashier, so the debt goes down and the cash joins a session that deposits it.

**Description:** Designed and built with slice 15b stage 5 (2026-12-11; the user's D5, the list's "Raised" 1 to 4 on their recommendations by the user's word of 2026-12-11). What a cashier owes is the shortages put on them (BR-POS-013, `shortage_bearer` `CASHIER`) less their live repayments (BR-POS-014). The recorder holds `cash.read` and `cash.operate`, is not the debtor and has their own open session at a branch: the repayment is counted there as a cash receipt is (BR-POS-004), so the repaid cash raises that session's expected cash and the document cash a deposit may take (BR-POS-002), and the close freezes it (`shortageRepayments`, BR-POS-006). It posts at once one entry `IN` (origin `SALES`, document `CASH_SHORTAGE_REPAYMENT`): debit `CASH`, credit `CASH_SHORTAGE_RECEIVABLE`, both with the session's branch. No approval round (BR-POS-009's precedent); its void is UC-POS-019.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor (`ADMIN`, `TESORERIA`, `CONTADOR`, `SUPERVISOR_TIENDA`) |
| Trigger | "Registrar reintegro" on "Faltantes de cajeros" (`/ventas/caja/faltantes`) |

**Preconditions:** Permissions `cash.read` and `cash.operate`. The caller's own `ABIERTA` session (the seeds give each branch a spare terminal, `CAJA-03`, for it). The cashier owes something. The roles `CASH` and `CASH_SHORTAGE_RECEIVABLE` name accounts; the period of today open (or the document's date posts today, BR-JRN-018).

**Postconditions (Success):** A `cash_shortage_repayment` `REGISTRADO`, version 1, numbered `RF-YYYY-NNNNNN` (BR-NUM-002), dated the business date; its entry `IN` `POSTED` (line 1 Dr the `CASH` role's account, line 2 Cr the `CASH_SHORTAGE_RECEIVABLE` role's, the amount, the session's branch and the dimensions named); the session's expected cash raised by the amount; what the cashier owes lowered by it; an `audit_event` `cash_shortage_repayment.record` CRITICAL with the number, the cashier, the session's number, the amount and `owedBefore` (BR-AUD-002).

**Rules:** BR-POS-014, BR-POS-004, BR-POS-002, BR-POS-013, BR-NUM-001, BR-NUM-002, BR-COA-007, BR-JRN-013, BR-JRN-018, BR-AUD-002, BR-APR-005

**Prototype:** V231's cashier debts (the user's D5, against the recommendation); no screen ported as is.

**Lock order:** the session `FOR SHARE` (as every counted document's writer holds it; a close takes it `FOR NO KEY UPDATE`, so the two serialise there) → `pg_advisory_xact_lock` on (tenant, cashier) → what is owed read (`cash_shortage_owed`) → `SystemAccounts` (`CASH`, `CASH_SHORTAGE_RECEIVABLE`) → the `RF` counter → `Postings.post` (accounts and dimensions shared, the period shared, the `IN` counter) → the insert (the guard takes the same advisory lock, a no-op in the same transaction). A review that makes a cashier owe more takes no advisory lock: it only raises the bound.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Faltantes de cajeros" clicks "Registrar reintegro". The dialog lists the cashiers who owe (never the user), shows "Debe Q…" for the one chosen, the user's own open sessions ("Sesión de caja" with its number and branch; with none, "Necesita una sesión de caja abierta propia para recibir el efectivo." and "Ir a Caja"), "Monto" (up to what is owed), "Motivo (opcional)" (up to 500) and "Dimensiones de la partida". Clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/cash-shortage-repayments` with `{ cashierId, sessionId, amount, reason?, costCenterId?, businessLineId?, projectId? }` and one `Idempotency-Key` per intention |
| 3 | System | Validates the body (E2) and the permission pair (E1); the debtor is not the caller (E4) and is a user of the company (E2) |
| 4 | System | In one transaction: locks the session `FOR SHARE`; it must be the caller's and `ABIERTA` (E3); checks the dimensions (E2); takes the cashier's advisory lock and reads what the cashier owes (E5); reads the two roles' accounts (E7); takes the `RF` number; posts the entry (E8); inserts the repayment; writes the audit event |
| 5 | System | Answers `201` with the repayment (UC-POS-018's item) and its `ETag` |
| 6 | Web | Shows "Reintegro RF-… de Q … registrado." and reloads the balances and the list |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate` (the endpoint) or without `cash.read` (the service): `403` with `params.permission` |

**E2: Invalid body** (at Steps 3 and 4) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `cashierId`, `sessionId` missing (`REQUIRED`) or not a UUID (`INVALID_FORMAT`); an unknown cashier or session, or another company's (`REFERENCE_NOT_FOUND`); `amount` outside 1 to 1 000 000 000 000 (`OUT_OF_RANGE`); `reason` over 500 (`TOO_LONG`) or with a line break (`INVALID_FORMAT`); a dimension unknown, inactive or not allowed (the generic codes); any other field `UNKNOWN_FIELD`. Answers `400` with every field error at once |

**E3: Not the caller's open session** (at Step 4) `POS_SESSION_REQUIRED` (BR-POS-004, BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is another person's, `EN_REVISION` or `CERRADA`. Answers `409` with `params.branch` (the session's branch code). The database refuses it too |
| 2 | Web | The dialog offers only the user's open sessions; with none it says "Necesita una sesión de caja abierta propia para recibir el efectivo." with "Ir a Caja" |

**E4: The debtor records it** (at Step 3) `POS_REPAYMENT_SAME_PERSON` (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `cashierId` is the caller. Answers `422` with `params.role` `DEBTOR`. The database refuses it too |

**E5: Above what is owed** (at Step 4) `POS_REPAYMENT_ABOVE_OWED` (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The amount is above what the cashier owes now (0 included: a shortage the company bears, or one closed within the limit, is owed by no one), read under the cashier's lock, so of two repayments at once whose sum passes the debt one is refused. Answers `422` with `params.owed` and `params.amount`. The database refuses it too |
| 2 | Web | "El reintegro supera lo que el cajero debe (Q….)." with the figure refreshed |

**E6: Idempotency** (at Step 2) [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body answers the first answer again; with another body `422`; while the first runs `409` |

**E7: A role names no account** (at Step 4) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `CASH` or `CASH_SHORTAGE_RECEIVABLE` names no account. Answers `422` with `params.role` |

**E8: The posting refuses** (at Step 4) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, `line` 1 the cash account, 2 the receivable |

**E9: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the session, another repayment of the cashier or the counters held past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A partial repayment** (at Step 1) (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Records less than what is owed; the rest stays on the cashier's balance for a later repayment (or, from slice 20, a payroll deduction) |

**A2: The repaid cash deposited** (after Step 6) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Deposits from the session (UC-POS-004): the repaid cash is part of its document cash, and its close counts it |

#### API Endpoint

`POST /api/v1/cash-shortage-repayments`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read` (E1). **`Idempotency-Key` required.**

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "cashierId": "0193…", "sessionId": "0193…", "amount": 1000, "reason": "Primer abono" }
```

**Sample Response** `201`, `ETag: "1"`:

```json
{ "id": "0193…", "number": "RF-2026-000001", "status": "REGISTRADO", "cashier": { "id": "0193…", "name": "…" },
  "session": { "id": "0193…", "number": "CAJ-2026-000042", "branch": { "id": "0193…", "code": "0101", "name": "…" } },
  "repaymentDate": "2026-12-11", "amount": 1000, "reason": "Primer abono", "costCenterId": null, "businessLineId": null,
  "projectId": null, "entry": { "id": "0193…", "number": "IN-2026-000120", "status": "POSTED" }, "reversal": null,
  "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1, "createdAt": "…", "createdBy": { "id": "0193…", "name": "…" } }
```

**Error codes:** `POS_SESSION_REQUIRED` (409), `POS_REPAYMENT_SAME_PERSON` (422), `POS_REPAYMENT_ABOVE_OWED` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), the ledger's posting codes, `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-017-01 | The repayment posts and is counted | A shortage of 15 000 on the cashier; the accountant's open session with a float of 5 000 | Repay 6 000 with a reason; then deposits of 6 001 and 6 000 | `201` `RF-2026-…`, `REGISTRADO`; `422 POS_DEPOSIT_ABOVE_EXPECTED`; `201` | The entry `IN` `POSTED` `SALES` of 6 000: Dr cash, Cr the receivable, both at the session's branch; owed 9 000; the session's `shortageRepayments` 6 000, `expectedCash` 11 000; one `cash_shortage_repayment.record` CRITICAL with `owedBefore` 15 000 | api |
| TC-POS-017-02 | Not above what is owed (E5) | Nothing owed; then a shortage the company bears and one within the limit; then one of 12 000 on the cashier | Repay 1; 1 for each; 12 001; 12 000 | `422 POS_REPAYMENT_ABOVE_OWED` with `owed` 0, `amount` 1; the same twice; with `owed` 12 000; `201` | Owed 0; the `RF` counter at 1 | api |
| TC-POS-017-03 | A second person with `cash.read` (E1, E4) | The accountant bears a shortage | The accountant repays their own; a cashier and the auditor repay it; the treasurer repays it | `422 POS_REPAYMENT_SAME_PERSON` `DEBTOR`; `403` with `cash.read`; `403`; `201` | | api |
| TC-POS-017-04 | The recorder's own open session (E2, E3) | Another person's open session; the recorder's closed one and one in review | A repayment into each; unknown cashier and session; a bad body; the recorder's open session at the other branch | `409 POS_SESSION_REQUIRED` with `branch` three times; `400` `cashierId` `REFERENCE_NOT_FOUND`, then `sessionId`; `400` with `INVALID_FORMAT`, `REQUIRED`, `OUT_OF_RANGE`, `TOO_LONG`, `UNKNOWN_FIELD`; `201` | | api |
| TC-POS-017-05 | The role is named (E7) | `CASH_SHORTAGE_RECEIVABLE` cleared | A repayment | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` | No `RF` taken | api |
| TC-POS-017-06 | Two at once (E5, E9) | 15 000 owed; two recorders' sessions | 10 000 each at once | One `201`, one `422` | Owed 5 000 | api |
| TC-POS-017-07 | A replayed key (E6) | 15 000 owed | 2 000 twice with one key; 3 000 with it | The same id twice; `422 IDEMPOTENCY_KEY_REUSED` | One `RF`; owed 13 000 | api |
| TC-POS-017-08 | The database keeps BR-POS-014 | A registered repayment of 4 000 (11 000 owed) | As the owner role: insert 11 001; as the debtor (into another's session, then into the debtor's own open one); into another's session; into the recorder's own closed session; on the wrong account; with a sale's entry; change its amount; a void that changes the amount; a void by the debtor or its author; a void leaving its entry posted; a delete; a truncate; an open session's `shortage_repayments` set | Each refused, the guard or the deferred check naming the failure | | api |
| TC-POS-017-09 | Repayment on screen | A shortage of Q25.00 the treasurer puts on the seeded cashier (`cajero@`) | The treasurer opens "Faltantes de cajeros", "Registrar reintegro", the cashier, Q10.00, a reason, confirms | The notice "Reintegro RF-… de Q 10.00 registrado."; the row "Registrado" with "Anular" disabled for its author; the treasurer's session shows "Reintegros de faltantes" Q 10.00 | The administrator voids it in `finally` | e2e |
| TC-POS-017-10 | A session holding a repayment through review (BR-POS-006, BR-POS-007) | 15 000 owed; the treasurer's session takes all of it | Close 11 000 short; the accountant rejects; as the owner role close it freezing 0 repayments; close short again; the accountant confirms on the company | `EN_REVISION` with `shortageRepayments` 15 000 frozen; `ABIERTA`, the column back to 0 and the live figure 15 000; refused ("freezes the totals", BR-POS-014); `EN_REVISION`; `CERRADA` with 15 000 and a difference of −11 000 | Owed 0 | api |

---

### UC-POS-018: List the shortage repayments

**Goal:** See the repayments recorded, by cashier, session, state and date.

**Description:** Designed and built with slice 15b stage 5 (BR-POS-014). `cash.read` reads every repayment; `cash.operate` alone reads those the caller owes or recorded (UC-POS-001's pattern; `@AuthenticatedOnly`, decided by the record).

| Field | Value |
|---|---|
| Primary Actor | Cash reader; a cashier for their own |
| Trigger | "Faltantes de cajeros", the table "Reintegros" |

**Preconditions:** `cash.read`, or `cash.operate` for one's own.

**Postconditions (Success):** None (read only).

**Rules:** BR-POS-014, BR-APR-005

**Prototype:** none.

**Counts:** none (`hasNext`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/cash-shortage-repayments` with the filters and sort |
| 2 | System | Reads the rows under RLS, scoped by the permission (A1), sorted, `size + 1` |
| 3 | System | Answers `200` with the list shape (UC-POS-017's item) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `cash.read` nor `cash.operate`: `403` |

**E2: Invalid query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown status, a bad UUID or date, `from` after `to` (`params.param` `from`); a sort outside the whitelist; a bad size: `400` |

#### Alternative Flows

**A1: A cashier reads their own** (at Step 2) (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `cash.operate` and no `cash.read`, only the repayments whose debtor or recorder is the caller |

#### API Endpoint

`GET /api/v1/cash-shortage-repayments`: synchronous, `@AuthenticatedOnly`. Filters: `cashierId`, `sessionId`, `status` (`REGISTRADO`, `ANULADO`, repeatable), `from`, `to` (the repayment's date). Sort: default `-repaymentDate,-number` (then `id`); sortable `repaymentDate`, `number`, `amount`. Offset pagination with `hasNext`.

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-018-01 | Order, filters, who sees | Three repayments of one date for two cashiers | The default; `sort=amount`; `cashierId`; `sessionId` with `status`; `from` tomorrow; `sort=cashier`; `status=PAGADO`; `from` after `to`; each cashier; a user with neither code | Date then number descending (a tie on the date); by amount; the cashier's two; all three; none; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` twice (`from`); each cashier's own; `403` | | api |

---

### UC-POS-019: Void a shortage repayment

**Goal:** A third person cancels a repayment recorded by mistake, without erasing it; the cashier owes the amount again.

**Description:** Designed and built with slice 15b stage 5 (BR-POS-014, BR-APR-007). Voids a `REGISTRADO` repayment with a reason: its entry is reversed through `Postings.voidFor(CASH_SHORTAGE_REPAYMENT, id)` on its date while that month is open, else today (BR-JRN-019); the repayment becomes `ANULADO` and stays listed with its reversal. Voided while its session is open, it leaves the session's expected cash; after the session's close the frozen figures stay (BR-POS-005).

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Anular" on a repayment of "Faltantes de cajeros"; writes the reason and confirms |

**Preconditions:** `cash.read` and `cash.operate`. The caller neither recorded the repayment nor owes it. The repayment `REGISTRADO`.

**Postconditions (Success):** The repayment `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV`; what the cashier owes raised by the amount; an `audit_event` `cash_shortage_repayment.void` CRITICAL with the number, the cashier, the amount and the reason.

**Rules:** BR-POS-014, BR-POS-005, BR-APR-007, BR-JRN-004, BR-JRN-014, BR-JRN-019, BR-TRE-013, BR-AUD-002, BR-APR-005

**Prototype:** none.

**Lock order:** the session `FOR SHARE` → the repayment `FOR NO KEY UPDATE` → `refuseVoidByAuthor`, the debtor, the status, the version → `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds`) → the conditional update.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular" on a live repayment (disabled with the reason for its author and for its debtor); the dialog names the repayment and its amount, says its entry is reversed and the cashier owes it again, and asks for the reason (required, up to 500). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-shortage-repayments/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body; in one transaction takes the locks, checks E3 to E5, reverses the entry, updates the row and writes the audit event |
| 4 | System | Answers `200` with the repayment and its `ETag` |
| 5 | Web | Shows "Reintegro RF-… anulado." and reloads |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.operate` or `cash.read`: `403` |

**E2: Not found, no reason** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown repayment or another company's: `404`. A missing or blank `reason` (`REQUIRED`), over 500 (`TOO_LONG`), a line break (`INVALID_FORMAT`), another field (`UNKNOWN_FIELD`): `400` |

**E3: Its author or its debtor voids it** (at Step 3) `JRN_VOID_BY_AUTHOR`, `POS_REPAYMENT_SAME_PERSON` (BR-APR-007, BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded it: `422 JRN_VOID_BY_AUTHOR` with `params.document` `CASH_SHORTAGE_REPAYMENT`. The caller owes it: `422 POS_REPAYMENT_SAME_PERSON` with `role` `DEBTOR`. The database refuses both |
| 2 | Web | "Anular" disabled with "Usted registró este reintegro: debe anularlo otra persona." or "Este reintegro es suyo: debe anularlo otra persona." |

**E4: Already voided** (at Step 3) `POS_REPAYMENT_STATUS_INVALID` (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The repayment is `ANULADO`, also when two voids run at once. Answers `409` with `params.status` |

**E5: Stale or missing version** (at Steps 2 and 3) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs while the repayment is still `REGISTRADO`: `412` with `params.current`. None: `428` |

**E6: The reversal refuses** (at Step 3) `JRN_PERIOD_CLOSED`, `TRE_ENTRY_RECONCILED`, [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The current month closed too (`409`); the entry matched in a closed bank reconciliation (`409`, BR-TRE-013); a lock held past the timeout (`503`) |

#### Alternative Flows

**A1: Across a closed month** (at Step 3) (BR-JRN-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The repayment's month is closed: the reversal is dated today in the current month |

**A2: Its session closed** (at Step 3) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session's frozen `shortageRepayments` and expected cash stay; the cash it counted was deposited or is a difference already decided |

#### API Endpoint

`POST /api/v1/cash-shortage-repayments/{id}/void`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read`. **`If-Match` required.** `Idempotency-Key` not used: the version guards it.

**Sample Request** `If-Match: "1"`: `{ "reason": "Registrado al cajero equivocado." }`. **Sample Response** `200`, `ETag: "2"`: the repayment with `status` `ANULADO`, `voidReason`, `voidedAt`, `voidedBy`, `reversal: { "number": "RV-2026-000040" }` and `entry.status` `VOIDED`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `POS_REPAYMENT_SAME_PERSON` (422), `POS_REPAYMENT_STATUS_INVALID` (409), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-019-01 | The void reverses, owed again (E3 author, E4, E5) | A repayment of 5 000 by the accountant into their open session | Its author voids it; the cashier; a stale version; no reason; the treasurer; again | `422 JRN_VOID_BY_AUTHOR` `CASH_SHORTAGE_REPAYMENT`; `403`; `412`; `400` `REQUIRED`; `200` `ANULADO` version 2; `409 POS_REPAYMENT_STATUS_INVALID` `ANULADO` | The entry `VOIDED`, its reversal on its date; owed 15 000 again; the session's expected cash back to 0; one `.void` CRITICAL | api |
| TC-POS-019-02 | The debtor, a closed session (E3 debtor, A2) | The accountant owes; the treasurer records 4 000 into their session | The accountant voids it; the treasurer closes the session; a third person voids it | `422 POS_REPAYMENT_SAME_PERSON` `DEBTOR`; the close `CERRADA` with `shortageRepayments` 4 000 frozen; `200` | Owed again; the closed session's `shortageRepayments` and expected cash stay 4 000 | api |
| TC-POS-019-03 | Across a closed month (A1) | A repayment of 2026-11-26; ten days later November closed | A third person voids it | `200` | The reversal dated 2026-12-06; the entry's date kept | api |

---

### UC-POS-020: What each cashier owes

**Goal:** See, per cashier, the shortages put on them, what they repaid and what they still owe.

**Description:** Designed and built with slice 15b stage 5 (BR-POS-014). One row per cashier who ever bore a shortage: the count and sum of the `CERRADA` sessions whose `shortage_bearer` is `CASHIER`, the sum of their `REGISTRADO` repayments, and the balance. Computed from the documents on each read; never the receivable account's balance (a manual entry on it is no cashier's debt). **Slice 14e** (BR-POS-014 as revised): what a cashier owes also counts the live deposit confirmations' shortages put on that cashier (BR-POS-016).

| Field | Value |
|---|---|
| Primary Actor | Cash reader; a cashier for their own row |
| Trigger | "Faltantes de cajeros" (`/ventas/caja/faltantes`, menu "Ventas"), and the link "Ver faltantes de cajeros" on a session whose shortage the cashier bears |

**Preconditions:** `cash.read`, or `cash.operate` for one's own row.

**Postconditions (Success):** None (read only).

**Rules:** BR-POS-014, BR-POS-013, BR-APR-005

**Prototype:** none.

**Counts:** none: not paged, one row per cashier who ever bore a shortage (a company's cashiers, a few dozen). What a cashier owes is a money figure a decision reads (UC-POS-017's bound), yet it is summed from the documents under the cashier's advisory lock rather than stored (`db/CLAUDE.md`, "Counters", rule 1), as a session's expected cash is by `cash_session_totals`: a stored balance would need every review, repayment and void to write one more row under one more lock, and the sums read few rows through covering indexes; the partial index `cash_session_cashier_shortage_idx` on the borne sessions and the repayments' `(tenant_id, debtor_id, status) INCLUDE (amount)` serve it.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/cash-shortages` (by default `owing=true`) |
| 2 | System | Sums the borne shortages and the live repayments per cashier under RLS, scoped by the permission (A1), and sorts |
| 3 | System | Answers `200` with `{ "items": [ { "cashier": { "id", "name" }, "shortageCount", "shortages", "repayments", "balance" } ] }` |
| 4 | Web | Shows the table "Saldo por cajero" with "Solo con saldo" on, and "Registrar reintegro" for `cash.read` with `cash.operate` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `cash.read` nor `cash.operate`: `403` |

**E2: Invalid query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `owing` not `true` or `false`, a bad `cashierId`; a sort outside the whitelist: `400` |

#### Alternative Flows

**A1: A cashier reads their own row** (at Step 2) (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `cash.operate` and no `cash.read`, only the caller's row; another cashier asked for (or another company's) answers an empty list |

**A2: Everyone who ever owed** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Turns "Solo con saldo" off: `owing=false` adds the cashiers who repaid everything |

#### API Endpoint

`GET /api/v1/cash-shortages`: synchronous, `@AuthenticatedOnly`. Filters: `cashierId`, `owing` (default `true`). Sort: default `-balance` then the cashier's name and id; sortable `balance`, `cashierName`. Not paginated.

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-020-01 | The balances | 15 000 borne by cashier 1 with 5 000 repaid; 20 000 by cashier 2; 11 000 of cashier 1 borne by the company | The default; after repaying cashier 1's rest; `owing=false`; after voiding the first repayment; `sort=cashierName`; `sort=shortages`; `owing=yes`; as cashier 2, alone and asking for cashier 1; as another company | Cashier 2 (20 000) then cashier 1 (10 000); cashier 2 alone; both; cashier 1 owes 5 000; both; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; cashier 2's row only, then none; none | The company-borne shortage counts for no one | api |

### UC-POS-021: Confirm a deposit in transit

**Goal:** Treasury confirms with the bank's own figures a cash deposit sent from a session, so the transit account empties and the bank holds what the bank credited.

**Description:** Designed and built with slice 14e stage 1 (2026-12-11; gap G-06; A3, a-46 a, c-85 a, c-86 a; BR-POS-015, BR-POS-016). From 14e a session's deposit debits the transit account (`CASH_IN_TRANSIT`, UC-POS-004 as revised) and stays `EN_TRANSITO` until this use case confirms it, once: `ACREDITADO` from an unmatched credit line of an imported statement of any active GTQ bank account of the company (the deposit's intended one by default on the web, another when the bank credited elsewhere), dated in the line's window and matched with the line in the same act; or `NO_ACREDITADO`, the bank never credited it, with no line, dated today. The credited amount is the line's; a difference posts in the same act with its reason, a shortage with its bearer (BR-POS-016). The confirmation is a sales document recorded through `treasury.api.StatementPostings`, as UC-POS-010's correction is (`treasury` cannot see `sales`). A deposit made before 14e (`PENDIENTE_CONCILIACION`, posted straight to its bank) is never confirmed: it keeps its reconciliation and its corrections (UC-POS-010).

| Field | Value |
|---|---|
| Primary Actor | Treasurer (bank reconciler) |
| Trigger | "Confirmar" or "Sin acreditar" on "Depósitos en tránsito"; or "Confirmar depósito" on a credit line of the bank reconciliation |

**Preconditions:** `bank.reconcile`. The caller neither recorded the deposit nor is its session's cashier. The deposit `EN_TRANSITO`, its session `ABIERTA` or `CERRADA`.

**Postconditions (Success):** A `cash_deposit_confirmation` `REGISTRADA` with its entry (`TB` credited, `EG` not; origin `SALES`, document `CASH_DEPOSIT_CONFIRMATION`); from a line, the line matched with the entry's line 1 and its claim held (BR-TRE-016), and the bank account marked used (BR-TRE-008); the deposit `CONFIRMADO`; a shortage put on the cashier owed (BR-POS-014); an `audit_event` `cash_deposit.confirm` on the deposit, `CRITICAL` when not credited or with a difference, else `INFO`.

**Rules:** BR-POS-015, BR-POS-016, BR-POS-014, BR-TRE-008, BR-TRE-015, BR-TRE-016, BR-APR-002, BR-JRN-018, BR-COA-007, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** none (V231's `deposit38` L19658 posts nothing and nothing confirms it; the reconciliation's text L26348-26377).

**Lock order:** the deposit's session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` (the order of the deposit's own writers) → from a line, its bank account (`markUsed`, or `FOR SHARE` once marked) → `StatementPostings.lockLine` → the dimensions `FOR SHARE` → `SystemAccounts` → for a shortage on the cashier, the advisory lock on (tenant, cashier) of 15b → `Postings.post` → `claimAndMatch` → the insert → the deposit's conditional update.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Depósitos en tránsito", clicks "Confirmar" on a deposit; the dialog names the deposit (slip, session, amount, intended bank) and lists the unmatched credit lines of the open statements of the active GTQ bank accounts, the intended account first, nearest amount first |
| 2 | User | Picks a line; the dialog shows the credited amount and the difference; for a difference asks the reason, for a shortage "¿Quién asume el faltante?" (the cashier or the company); the date defaults to the first day of the line's window not before the deposit |
| 3 | Web | Sends `POST /api/v1/cash-deposits/{id}/confirmations` with `Idempotency-Key` and `{ "kind": "ACREDITADO", "statementLineId": "…", "date"?, "shortageBearer"?, "reason"?, "costCenterId"?, "businessLineId"?, "projectId"? }` |
| 4 | System | In one transaction takes the locks, checks E1 to E11, posts the entry (Dr the line's bank's ledger account the credited amount, Dr or Cr the difference's account, Cr the transit account the deposit's amount; every line with the session's branch and the dimensions sent), matches and claims the line, inserts the confirmation, sets the deposit `CONFIRMADO` and writes the audit event |
| 5 | System | Answers `201` with the deposit as UC-POS-023 lists it, its `confirmation` included, `ETag` the deposit's version and `Location` `/api/v1/cash-deposits?status=CONFIRMADO` |
| 6 | Web | Shows "Depósito confirmado con la partida TB-…." and reloads the list |

#### Error Flows

**E1: No permission** (at Step 4) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `bank.reconcile`: `403` with `params.permission` `bank.reconcile`, before anything is read |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown deposit, another company's or a malformed id: `404` |

**E3: The body** (at Step 4) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `kind` missing (`REQUIRED`) or not `ACREDITADO`/`NO_ACREDITADO` (`NOT_ALLOWED_VALUE`); `ACREDITADO` without `statementLineId` (`REQUIRED`); `NO_ACREDITADO` with a line or a date (`NOT_ALLOWED_VALUE`); `shortageBearer` not `CASHIER`/`COMPANY` (`NOT_ALLOWED_VALUE`); a reason over 500 (`TOO_LONG`) or with a line break; another field (`UNKNOWN_FIELD`); then, against the line's amount: a shortage without `shortageBearer` (`REQUIRED`), a bearer without a shortage (`NOT_ALLOWED_VALUE`), a difference without `reason` (`REQUIRED`); a line not found (`REFERENCE_NOT_FOUND`); a dimension value not the company's or inactive (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`). Every fault of one kind in one answer |

**E4: The depositor or the cashier confirms it** (at Step 4) `POS_CONFIRMATION_SAME_PERSON` (BR-POS-015, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller is the session's cashier: `422` with `params.role` `CASHIER`; the caller recorded the deposit (an after-close deposit by a supervisor): `role` `DEPOSITOR`. The database refuses both |

**E5: Not in transit** (at Step 4) `POS_DEPOSIT_NOT_IN_TRANSIT` (BR-POS-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The deposit is `CONFIRMADO`, `ANULADO` or a deposit made before 14e (`PENDIENTE_CONCILIACION`): `409` with `params.status`. Two confirmations at once: the second waits on the deposit's lock and answers this |

**E6: The session in review** (at Step 4) `POS_SESSION_NOT_CLOSED` (BR-POS-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session's close waits for review: `409` with `params.status` `EN_REVISION`; the review decides first |

**E7: The line's bank account** (at Step 4) [api] `VALIDATION_FAILED` (BR-POS-015, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line's statement is of a bank account not in GTQ (`statementLineId` `REFERENCE_NOT_ALLOWED`) or inactive, or no longer on the ledger account read (`REFERENCE_INACTIVE`) |

**E8: The line taken** (at Step 4) `TRE_LINE_STATUS_INVALID`, `TRE_LINE_AMOUNT_MISMATCH` (BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line is matched, claimed by another document or of a statement no longer open: `409 TRE_LINE_STATUS_INVALID` (treasury's `params`). A debit line (amount 0 or below): `422 TRE_LINE_AMOUNT_MISMATCH`. Any other amount is the confirmation's difference, never this error |

**E9: The date** (at Step 4) [api] `VALIDATION_FAILED` (BR-TRE-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `date` outside the line's window or before the deposit: `OUT_OF_RANGE` with `params.min` and `params.max` |

**E10: A role with no account** (at Step 4) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The difference's role (`CASH_OVERAGE`, `CASH_SHORTAGE_RECEIVABLE`, `CASH_DIFFERENCE`) names no account: `422` with `params.role` |

**E11: The period** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_FUTURE` (BR-TRE-015, BR-JRN-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | From a line, the date's month is not open: `409`; a line is matched in its own month, so the entry is never posted later. `NO_ACREDITADO` is dated today |

#### Alternative Flows

**A1: Never credited** (at Step 1) [web]

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Sin acreditar"; the dialog says the whole amount is a shortage and asks the bearer and the reason |
| 2 | Web | Sends `{ "kind": "NO_ACREDITADO", "shortageBearer": "…", "reason": "…" }` |
| 3 | System | Posts `EG` dated today: Dr the bearer's account (`CASH_SHORTAGE_RECEIVABLE` or `CASH_DIFFERENCE`) the amount, Cr the transit account; no line, no claim, no bank marked |

**A2: From the reconciliation** (at Step 1) [web]

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On an unmatched credit line of an open statement, "Confirmar depósito" lists the deposits in transit (UC-POS-023), the statement's bank account's first and nearest amount first; picks one |
| 2 | Web | Continues at Step 2 with that line |

**A3: Two deposits credited as one line** (at Step 2) [web] (BR-POS-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Ticks "Acreditado junto con otro depósito" and names the other deposit in transit |
| 2 | Web | Confirms the first from the line (the second's amount an overage, with both slips in the reason), then the second `NO_ACREDITADO` with the bearer `COMPANY` and the same reason; the two difference lines net to zero |

**A4: Replay** (at Step 3) [api] (ADR-0009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` and body answers the stored `201`; another body under the key `422 IDEMPOTENCY_KEY_REUSED` |

#### API Endpoint

`POST /api/v1/cash-deposits/{id}/confirmations`, `Idempotency-Key` required.

**Request**

```json
{ "kind": "ACREDITADO", "statementLineId": "0193b1d0-…", "date": "2026-11-26", "shortageBearer": "CASHIER", "reason": "Faltó un billete de Q100",
  "costCenterId": null, "businessLineId": null, "projectId": null }
```

**Sample Response** `201`, `ETag: "2"`, `Location: /api/v1/cash-deposits?status=CONFIRMADO`

```json
{ "id": "…", "version": 2, "session": { "id": "…", "number": "CAJ-2026-000014", "branch": { "id": "…", "code": "B1", "name": "Central" }, "cashier": { "id": "…", "name": "…" } },
  "depositDate": "2026-11-25", "ageDays": null, "amount": 100000, "slipReference": "BOL-100", "status": "CONFIRMADO", "inTransit": true,
  "bankAccount": { "id": "…", "name": "BI Monetaria" }, "entry": { "id": "…", "number": "IN-2026-000031" },
  "confirmation": { "id": "…", "version": 1, "kind": "ACREDITADO", "confirmationDate": "2026-11-26", "creditedAmount": 90000, "difference": -10000,
    "shortageBearer": "CASHIER", "reason": "Faltó un billete de Q100", "status": "REGISTRADA", "bankAccount": { "id": "…", "name": "BI Monetaria" },
    "statementLine": { "id": "…", "statementId": "…", "year": 2026, "month": 11 }, "entry": { "id": "…", "number": "TB-2026-000004", "status": "POSTED" },
    "reversal": null, "reconciliation": { "matchId": "…", "statementStatus": "ABIERTO" }, "createdAt": "…", "createdBy": { "id": "…", "name": "…" } } }
```

`bankAccount`, `statementLine` and `reconciliation` are shown only with `bank.read` or `bank.reconcile`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `POS_CONFIRMATION_SAME_PERSON` (422), `POS_DEPOSIT_NOT_IN_TRANSIT` (409), `POS_SESSION_NOT_CLOSED` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_LINE_AMOUNT_MISMATCH` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_FUTURE` (409), `IDEMPOTENCY_KEY_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-021-01 | Credited in full from a line | A closed session's deposit of 100 000 in transit into BI; a statement line of 100 000 on the 26th | Confirm `ACREDITADO` from the line | `201`, `ETag "2"` | `CONFIRMADO`; one `TB` of origin `SALES`: Dr the bank, Cr transit, with the session's branch, the slip as its reference; the line matched and claimed `CASH_DEPOSIT_CONFIRMATION`; the audit `INFO`; the session's page shows the confirmation; the default list empty | api |
| TC-POS-021-02 | A shortage on the cashier, an overage, never credited | Three deposits of 100 000; lines of 90 000 and 105 000 | Confirm with `CASHIER`; confirm the overage; `NO_ACREDITADO` with `COMPANY` | `201` each | The lines Dr bank 90 000, Dr `CASH_SHORTAGE_RECEIVABLE` 10 000, Cr transit; Cr `CASH_OVERAGE` 5 000; `EG` Dr `CASH_DIFFERENCE` 100 000 with no claim; the cashier owes 10 000; three `CRITICAL` events | api |
| TC-POS-021-03 | Who confirms (E1, E2, E4) | A deposit in transit | The treasurer without `bank.reconcile`; a cashier holding it on their own session; the author of an after-close deposit; another tenant; a random id | `403`; `422` `CASHIER`; `422` `DEPOSITOR`; `404`; `404` | Nothing written | api |
| TC-POS-021-04 | The body (E3, E9) | A deposit; lines of 90 000 and 100 000 | Each fault of E3 and E9 | `400` with the field codes | Still `EN_TRANSITO`; no `TB` number taken | api |
| TC-POS-021-05 | What is confirmed, from which line (E5, E8, E10) | A debit line; a confirmed deposit; a matched line; a deposit made before 14e; `CASH_DIFFERENCE` unnamed; an in-transit deposit asked a correction | Each | `422 TRE_LINE_AMOUNT_MISMATCH`; `409 POS_DEPOSIT_NOT_IN_TRANSIT` `CONFIRMADO`; `409 TRE_LINE_STATUS_INVALID`; `409` `PENDIENTE_CONCILIACION`; `422 SAL_SYSTEM_ACCOUNT_MISSING`; `409 POS_DEPOSIT_IN_TRANSIT` | | api |
| TC-POS-021-06 | In review, replay (E6, A4) | A session in review with a deposit; another deposit | Confirm each; the second twice with one key, then another body | `409 POS_SESSION_NOT_CLOSED`; `201` twice with one id; `422 IDEMPOTENCY_KEY_REUSED` | One audit event | api |
| TC-POS-021-07 | The period close's warning (BR-PER-008) | Deposits in transit of the 26th and the 28th | UC-PER-006 for November with `cash.read`; without | `200` | `POS_DEPOSITS_IN_TRANSIT` `WARNING`, count 2, `oldestDays` 4; without the code `null` | api |
| TC-POS-021-08 | The database keeps a confirmation's rules | A live confirmation, a pending deposit | As the owner: each clause of `cash_deposit_confirmation_guard` (status, deposit in transit, cashier, people, difference, date, accounts, bank, review, void's columns, updater, people, delete) and of `cash_deposit_confirmation_agrees` (its entry, lines, bank marked, the deposit `CONFIRMADO` both ways, the match, the claim both ways, an entry naming a confirmation not its own) broken one by one | Each refused with its own text | The confirmation still `REGISTRADA` | api |
| TC-POS-021-09 | Confirm on screen | The demo's deposit in transit | "Depósitos en tránsito", "Confirmar", a line, confirm | The notice; the deposit "Confirmado" | The reconciliation shows the line matched | e2e |

---

### UC-POS-022: Void a deposit's confirmation

**Goal:** A confirmation made with the wrong line or the wrong difference is undone, and the deposit waits in transit again.

**Description:** Designed and built with slice 14e stage 1 (BR-POS-015, BR-APR-007). Voids a `REGISTRADA` confirmation with a reason: its entry is reversed through `Postings.voidFor(CASH_DEPOSIT_CONFIRMATION, id)` on its date while that month is open, else today (BR-JRN-019); the line's claim is released (`StatementPostings.release`, BR-TRE-016), so the line takes another posting once its match is removed: the match stays and shows the voided entry until a reconciler removes it (UC-TRE-011 A2, UC-TRE-023), as for any voided document; the deposit is `EN_TRANSITO` again and may be confirmed anew.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (bank reconciler), another than the confirmer |
| Trigger | "Anular confirmación" on a confirmed deposit |

**Preconditions:** `bank.reconcile`. The caller is neither the confirmation's author nor the session's cashier. The confirmation `REGISTRADA`.

**Postconditions (Success):** The confirmation `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV`; the line's claim released; the deposit `EN_TRANSITO`; a shortage put on the cashier no longer owed; an `audit_event` `cash_deposit.confirm_void` on the deposit.

**Rules:** BR-POS-015, BR-POS-014, BR-APR-007, BR-TRE-013, BR-TRE-016, BR-JRN-014, BR-JRN-019, BR-AUD-002, BR-APR-005

**Prototype:** none.

**Lock order:** the session `FOR SHARE` → the deposit `FOR NO KEY UPDATE` → the confirmation → `refuseVoidByAuthor`, the cashier, the status, the version → for a shortage on the cashier, the cashier's advisory lock and what the cashier owes → `Postings.voidFor` (`EntryVoidHolds`) → `StatementPostings.release` → the updates.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular confirmación" (disabled with its reason for its author and the cashier); the dialog says the entry is reversed, the line's match must then be removed in the reconciliation, and the deposit is in transit again, and asks the reason (required, up to 500) |
| 2 | Web | Sends `POST /api/v1/cash-deposit-confirmations/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` (the confirmation's) |
| 3 | System | Validates, takes the locks, checks E1 to E8, reverses the entry, releases the claim, updates the confirmation and the deposit, writes the audit event |
| 4 | System | Answers `200` with the deposit as UC-POS-023 lists it (`confirmation` null) and its `ETag` |
| 5 | Web | Shows "Confirmación anulada: el depósito vuelve a estar en tránsito." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `bank.reconcile`: `403` |

**E2: Not found, the body** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown confirmation or another company's: `404`. `reason` missing or blank (`REQUIRED`), over 500 (`TOO_LONG`), a line break (`INVALID_FORMAT`), another field (`UNKNOWN_FIELD`): `400` |

**E4: Its author or the cashier voids it** (at Step 3) `JRN_VOID_BY_AUTHOR`, `POS_CONFIRMATION_SAME_PERSON` (BR-APR-007, BR-POS-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its author: `422 JRN_VOID_BY_AUTHOR` with `params.document` `CASH_DEPOSIT_CONFIRMATION`; the session's cashier: `422 POS_CONFIRMATION_SAME_PERSON` with `role` `CASHIER`. The database refuses both |

**E5: Already voided** (at Step 3) `POS_CONFIRMATION_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` `ANULADA` |

**E6: The cashier repaid the shortage** (at Step 3) `POS_CONFIRMATION_SHORTAGE_REPAID` (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A shortage put on the cashier whose void would leave the cashier owing below zero (repaid since, UC-POS-017): `409` with `params.owed` and `params.shortage`; a repayment's void comes first. The database refuses it too |

**E7: Matched in a closed reconciliation** (at Step 3) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry's line is in a live match of a `CERRADO` statement whose month the reversal would fall in: `409` with treasury's `params` |

**E8: Versions** (at Step 2) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A stale `If-Match`: `412` with `current`; none: `428` |

#### API Endpoint

`POST /api/v1/cash-deposit-confirmations/{id}/void`, `If-Match` required. Request `{ "reason": "Confirmada con la línea equivocada" }`.

**Sample Response** `200`, `ETag: "3"` (the deposit's): the deposit with `"status": "EN_TRANSITO"`, `"ageDays": 1` and `"confirmation": null`. Its voided confirmations are listed on the session's page (UC-POS-002, `confirmations`), with `"status": "ANULADA"`, `voidReason`, `voidedAt`, `voidedBy` and `reversal` `{ "number": "RV-2026-000012" }`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `JRN_VOID_BY_AUTHOR` (422), `POS_CONFIRMATION_SAME_PERSON` (422), `POS_CONFIRMATION_STATUS_INVALID` (409), `POS_CONFIRMATION_SHORTAGE_REPAID` (409), `TRE_ENTRY_RECONCILED` (409), `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-022-01 | The void undoes it | A deposit confirmed from a line | A second reconciler voids it; confirms it again `NO_ACREDITADO`; a confirmed deposit of an open session voided (UC-POS-006) | `200`; `201`; `409 POS_DEPOSIT_CONFIRMED` | `EN_TRANSITO`, the confirmation `ANULADA`, its entry `VOIDED`, the claim released; the audit names the reversal | api |
| TC-POS-022-02 | Who voids, and what holds it (E1, E4..E8) | A shortage on the cashier; a cashier's own confirmation; a closed reconciliation | Without `bank.reconcile`; its author; the cashier; `If-Match "0"`; after a repayment; matched in a closed month; twice | `403`; `422 JRN_VOID_BY_AUTHOR`; `422` `CASHIER`; `412`; `409 POS_CONFIRMATION_SHORTAGE_REPAID`; `409 TRE_ENTRY_RECONCILED`; `409 POS_CONFIRMATION_STATUS_INVALID` | | api |
| TC-POS-022-03 | The database keeps a repaid shortage | A `NO_ACREDITADO` on the cashier, repaid | As the owner, its void | Refused | "would leave the cashier owing" | api |
| TC-POS-022-04 | Void on screen | A confirmation of the demo | Another user: "Anular confirmación", a reason | The notice; the deposit "En tránsito" | | e2e |

---

### UC-POS-023: List the company's deposits

**Goal:** Treasury sees which cash deposits the bank has not confirmed yet, and for how long.

**Description:** Designed and built with slice 14e stage 1 (BR-POS-015). Lists the company's cash deposits of every session, `EN_TRANSITO` by default, each with its age in days (from its date to today, Guatemala; `null` once not in transit), its session (number, branch, cashier), its intended bank account, its entry and its live confirmation. The page "Depósitos en tránsito" and the reconciliation's "Confirmar depósito" read it.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, cash reader |
| Trigger | Opens "Depósitos en tránsito"; "Confirmar depósito" on a line |

**Preconditions:** `cash.read` or `bank.reconcile`.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-015, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/cash-deposits` with its filters |
| 2 | System | Reads a page sorted as asked, `size + 1` rows |
| 3 | System | Answers `200` with `items` and `page` (`hasNext`) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `cash.read` nor `bank.reconcile`: `403` |

**E2: Parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `status` not a deposit's state, a malformed id or date, `from` after `to`, `minAgeDays` below 0: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field not listed: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: Without the banks** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A reader with neither `bank.read` nor `bank.reconcile` gets each item without `bankAccount` and the confirmation without its bank, line and reconciliation |

#### API Endpoint

`GET /api/v1/cash-deposits`: offset pages (`page`, `size`), `hasNext`. Filters: `status` (repeatable: `EN_TRANSITO` default, `CONFIRMADO`, `PENDIENTE_CONCILIACION`, `ANULADO`), `branchId`, `bankAccountId` (the intended account), `from`, `to` (the deposit's date), `minAgeDays`. Sort: `depositDate` (default, ascending: oldest first) or `amount`, each then `id`.

**Counts:** none; a company has a handful of deposits in transit. Read through `cash_deposit_status_date_idx (tenant_id, status, deposit_date, id)`.

**Sample Response** `200`: `{ "items": [ { …as UC-POS-021's answer, "status": "EN_TRANSITO", "ageDays": 2, "confirmation": null } ], "page": { "page": 0, "size": 50, "hasNext": false } }`.

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-023-01 | Oldest first, filters, permissions | Deposits in transit of the 26th and 28th, one confirmed | The default; `-depositDate`; `minAgeDays=1`; `branchId`; `to`; two statuses; `size=1`; bad sort and parameters; `cash.read` alone; `bank.read` alone; another tenant | `200` in order with `ageDays` 2 and 0; each filter's rows; `hasNext`; `400`s; no `bankAccount`; `403`; empty | | api |
| TC-POS-023-02 | The page | The demo's deposits | "Depósitos en tránsito" | The deposit in transit with its age | | e2e |

---

## Implementation Status

Designed 2026-11-26 (roadmap increment 7d; the list and its choices approved by the user that day). **Backend implemented 2026-11-26** (committed a528811): package `sales.pos` (`CashSessionController`, `CashSessionService`, `CashSessions`, `PosCodes`), the migrations `V20261126100000__coa_cash_roles`, `V20261126100100__jrn_cash_types`, `V20261126100200__pos_cash_session` and `V20261126100300__tre_movement_no_role_counterpart`, the seeds (`CAJERO`, a cashier per demo company, `CARD_RECEIVABLES` on `112010103`), and the api tests in `integrations` (`integrations.pos`: `CashSessionReadApiTest`, `CashSessionOpenApiTest`, `CashDepositApiTest`, `CashCloseApiTest`). The screens: "Web implemented", below the table. Since 10a stage 2 (2026-11-26): UC-POS-002's deposits carry `reconciliation` (TC-POS-002-09, in `integrations`' `ReconciliationDocumentsApiTest`, which has the statements).

| UC | Status |
|---|---|
| UC-POS-001 | Implemented (backend and web, 2026-11-26); the list is "Sesiones de caja" `/ventas/caja/sesiones` (departure below); the `correctionId` filter, the 10a-2 fix round (2026-11-27, TC-POS-001-09), read by the journal entry's page; slice 15b stage 4 (2026-12-11): the filter "Faltante a cargo de" (`shortageBearer`, the URL's `cargo`; TC-POS-007-01, TC-POS-007-11) |
| UC-POS-002 | Implemented (backend and web, 2026-11-26); 10a-2 (web 2026-11-27): each deposit's "Acreditado en su cuenta" and its corrections, with "Corregir depósito" and "Anular corrección" (tested under UC-POS-010 and UC-POS-011, TC-POS-010-01, TC-POS-011-01); each deposit's `reconciliation` shown on the session's page ("Conciliado en {mes}", in the success tone once that month is closed, "Conciliado en {mes}, mes abierto" while it is open, else "Pendiente de conciliación"), web 2026-11-27 (10a); slice 15b stage 4 (2026-12-11): "Faltante a cargo de" on a closed shortage (BR-POS-013) |
| UC-POS-003 | Implemented (backend and web, 2026-11-26); the counter "Punto de venta" (UC-SAL-003 A11) with it |
| UC-POS-004 | Implemented (backend and web, 2026-11-26); A3, a closed session's deposit, the same day (backend and web) |
| UC-POS-005 | Implemented (backend and web, 2026-11-26); slice 15b stage 4 (2026-12-11): a shortage within the limit borne by the company, an overage on `CASH_OVERAGE`, the dialog's dimensions by the sign (BR-POS-013; TC-POS-005-03, TC-POS-005-18, TC-POS-005-19) |
| UC-POS-006 | Implemented (backend and web, 2026-11-26); A3, a deposit made after the close, the same day; E10, a deposit matched in a closed bank reconciliation (BR-TRE-013), built with increment 10a: backend 2026-11-26 (10a stage 1), tested under UC-TRE-013 (TC-TRE-013-09); E10's refusal links to the month's reconciliation for `bank.read` (web, 2026-11-27) |
| UC-POS-007 | Implemented (backend and web, fix round 2026-11-26); slice 15b stage 4 (2026-12-11): the reviewer names who bears a shortage, "¿Quién asume el faltante?" (BR-POS-013; TC-POS-007-01, TC-POS-007-11, TC-POS-007-12) |
| UC-POS-008 | Implemented (backend and web, fix round 2026-11-26) |
| UC-POS-009 | Implemented (backend and web, fix round 2026-11-26) |
| UC-POS-010 | Implemented (backend and web, 2026-11-27, increment 10a-2; backend stage 1, web below); A1 from a statement line on the reconciliation screen; its departures in "Web of 10a-2"; fix round of 2026-11-27 (the security review, the user's decisions): the deposit's author barred (E5 `DEPOSIT_AUTHOR`, `V20261127160000__pos_correction_deposit_author`, which also refuses a date before the deposit; TC-POS-010-23), a correction's other bank account named only for `bank.read` (L1, TC-POS-010-18) |
| UC-POS-011 | Implemented (backend and web, 2026-11-27, increment 10a-2; backend stage 1, web below) |
| UC-POS-012 | Implemented (backend and web, 2026-12-10, slice 15b stage 1) |
| UC-POS-013 | Implemented (backend and web, 2026-12-10, slice 15b stage 1) |
| UC-POS-014 | Implemented (backend and web, 2026-12-10, slice 15b stage 1) |
| UC-POS-017 | Implemented (backend and web, 2026-12-11, slice 15b stage 5; TC-POS-017-09 written, its e2e not run by the track) |
| UC-POS-018 | Implemented (backend and web, 2026-12-11, slice 15b stage 5) |
| UC-POS-019 | Implemented (backend and web, 2026-12-11, slice 15b stage 5) |
| UC-POS-020 | Implemented (backend and web, 2026-12-11, slice 15b stage 5); slice 14e: the confirmations' shortages counted (backend, 2026-12-11, stage 1; the web's count column reads "Casos", stage 2) |
| UC-POS-021 | Implemented (backend 2026-12-11, slice 14e stage 1; web 2026-12-11, stage 2: "Confirmar" and "Sin acreditar" on "Depósitos en tránsito" and "Confirmar depósito" on a reconciliation's credit line, with A3 (two deposits as one line)) |
| UC-POS-022 | Implemented (backend 2026-12-11, slice 14e stage 1; web 2026-12-11, stage 2: "Anular confirmación" on "Depósitos en tránsito") |
| UC-POS-023 | Implemented (backend 2026-12-11, slice 14e stage 1; web 2026-12-11, stage 2: "Depósitos en tránsito", `/tesoreria/depositos-en-transito`, menu "Tesorería") |

**Slice 14e stage 1** (2026-12-11, backend and db; BR-POS-015, BR-POS-016): UC-POS-021..023; UC-POS-002, UC-POS-004, UC-POS-006, UC-POS-010 and UC-POS-020 revised. Migrations `V20261211230000__coa_cash_in_transit_role` (`system_account_role_ck` from `V20261211160000`, 29 roles), `V20261211230100__pos_cash_deposit_confirmation` (`cash_deposit.in_transit` and its states, `cash_deposit_confirmation` with its guard, its agreement and its triggers on its own table, on `journal_entry` and on `bank_statement_line_claim`; `cash_deposit_guard`, `cash_deposit_insert_check`, `cash_deposit_entry_agrees` and `cash_shortage_owed` restated from their newest text), `V20261211230200__tre_claim_confirmation_type` and `V20261211230300__jrn_deposit_confirmation_type`. Code: `sales.pos.CashDepositConfirmations.kt` (`CashDepositConfirmationService`, `DepositConfirmations`, `CashDepositConfirmationController`), `CashSessionService` (the deposit in transit), `CashDepositCorrections` (E7), `CashSessionPeriodChecks` (the warning, with `ledger.api.CloseCheck.oldestDays`), `SaleReconciliation` (the confirmation's book item, heading under its deposit's chain). Seed: `070` names 111020115 for `CASH_IN_TRANSIT`. Tests: `integrations.pos.CashDepositConfirmationApiTest`; the deposit and session tests revised; the correction and reconciliation tests make their deposits as before 14e (`PosDesk.legacy`), and the tests' transit account is 111020106 (111020115 is their bank movements' other side). Choices: the lock order session then deposit (the deposit's own writers' order, against the list's deposit first); the void refused for the cashier as well as the author; no confirmation while the session is in review; a void refused once its shortage is repaid; the warning counts the deposits still in transit dated on or before the month's end; the confirmation claims no bank reference (the deposit's slip stays claimed, 14b-1); sort `depositDate` or `amount`, then `id` (a deposit has no number).

**Slice 15b stage 6** (2026-12-11, web, docs and the demo story; D9): the sale's ticket printed from its page (UC-SAL-002 A3, `sales/sale-ticket.ts`, TC-SAL-002-07 written and not run by the track); `scripts/demo-data.py` adds a counter session at a free terminal of 0101 with one mixed sale (cash and card with its voucher, the parts sized from the total the server answers to a probe, UC-SAL-003 E27), closed balanced, and the repayment of stage 5; the demo manual (§1.3, §12.1 to §12.3, English and Spanish) and the architecture document v1.41 (§3.4, §3.6, §6.5) written from the code, the story not run again. No migration, no endpoint.

**Slice 14e stage 2** (2026-12-11, web, demo story and docs): treasury's "Depósitos en tránsito" (`deposits/deposits-page.ts`, menu entry `deposits-in-transit` behind `bank.reconcile` or `cash.read`), the confirmation's dialog (`deposits/confirm-deposit-dialog.ts`: from a deposit, the bank account then one of its open statements' pending credit lines, nearest amount first; from a line, the deposits in transit, the line's account first; never credited; A3's pair, offered only when the line is exactly both deposits, sent as two requests), "Confirmar depósito" on a reconciliation's credit line, the session's page with a deposit's age in transit and its live confirmation, and the period checks' dialog with the oldest's age (UC-PER-006 A2). e2e: TC-POS-021-09, TC-POS-022-04, TC-POS-023-02 (`treasury.deposits.spec.ts`); TC-POS-010-01, TC-POS-010-24 and TC-POS-011-01 are skipped on the e2e stack, which cannot make a deposit from before 14e (their api tests stay). Demo story: §11d of `scripts/demo-data.py`, a deposit confirmed Q5.00 short with the cashier bearing it; §4's deposit stays in transit for the live CSV import.

**Slice 15b stage 5** (2026-12-11, a cashier's shortage repayment, BR-POS-014; the user's D5 and the list's "Raised" 1 to 4 on their recommendations): UC-POS-017..020; UC-POS-001, UC-POS-002 and UC-POS-005 revised (`shortageRepayments`, live while open, frozen at the close; the bearer's link to "Faltantes de cajeros"). Package `sales.pos`, `CashShortageRepayments.kt` (`CashShortageRepaymentService`, `CashShortageRepaymentController`); the ledger's `DocumentType.CASH_SHORTAGE_REPAYMENT`; the series `RF` (`NumCodes.kt`, 32 types); the seeds' third terminal per branch, `CAJA-03`, the spare a recorder opens (Raised 3). Web: "Faltantes de cajeros" (`/ventas/caja/faltantes`, menu entry `cash-shortages` behind `cash.read`; `cash/shortages-page.ts`, `cash/repayment-dialog.ts`, `repayment-rules.ts`), the session's tile "Reintegros de faltantes" and the bearer's link. Departure: the record holds the session `FOR SHARE` ("Shortage repayments", "Lock order"). The page lists the latest 50 repayments (no paging control); a cashier asked for by `cashierId` who is not the caller, or another company's, answers an empty list on UC-POS-020 rather than `404`.

**Slice 15b stage 1** (2026-12-10, the cash terminals, BR-POS-010; the user's D1 and D8): UC-POS-012..014; UC-POS-003 revised (`terminalId`, E3 without `EN_REVISION`, E7, E8, A3), UC-POS-007 (E10), UC-POS-001 and UC-POS-002 (`terminal` and the `terminalId` filter). Migration `V20261211110000__pos_cash_terminal` (`cash_terminal`, `cash_session.terminal_id`, `cash_session_guard` restated from `V20261126110100`, the open indexes); `sales.pos.CashTerminals.kt` (`CashTerminalService`, `CashTerminalController`); `CashSessionService` (the terminal at the opening and at a rejection, the advisory lock per cashier and branch). Seeds: two terminals per branch of the first demo company and the practice company (`db/seeds/160_demo_cash.sql`). Tests: `integrations.pos.CashTerminalApiTest`, and every fixture that opens a session names a terminal (`SaleFixture.terminalOf`, `PosDesk.open`). Web: "Cajas" `/ventas/caja/terminales` (menu "Ventas" for `cash.configure`), the terminal picker in "Apertura de caja", the session's terminal on its page and in the list; e2e `web/e2e/sales.terminals.spec.ts` (TC-POS-013-02), and the e2e helper that opens a session picks a free terminal through the API.

**Increment 10a-2** (designed 2026-11-27, the user's approved list, committed 56d700b; built 2026-11-27: backend of stage 1 committed 8f9ff40, web f98a692, security fixes 286a7a7, below): UC-POS-010 and UC-POS-011, with changes to the built UC-POS-002 (a deposit's `credited` and `corrections`, the two actions) and UC-POS-006 (E11), tested under UC-POS-010 so those keep their built status. Built with it: the table `cash_deposit_correction` and its checks ("Entities", "Deposit corrections"), the ledger's migration (`CASH_DEPOSIT_CORRECTION`, `SALES` posting `TB`), `treasury.api.StatementPostings` and the line's claim (BR-TRE-016, `UseCase-TRE.md`), `PosErrorCode`'s five codes (moved from "POS (planned)" in `ERROR_CODES.md`), the deposit's guard refusing the void of a deposit with a live correction, `BookItemDetails` for the new document, the web's dialogs "Corregir depósito" and "Anular corrección" on the session's page and "Corregir depósito de caja" on a statement's line. **The user's decisions of 2026-11-27** (answers to the design): the six departures from the approved list accepted (deposits made after the close correctable, with UC-POS-006 E11; the cashier barred from a correction's void; a line's date window; the overage capped at the deposit's amount; an amount correction from a line only as the first; `customer.block` for a customer's stop, `UseCase-SAL.md`); no review of a correction above the cash-difference limit (BR-POS-009); a match of book items alone whose total is zero (UC-TRE-011 A5, BR-TRE-011, tested under UC-TRE-011, TC-TRE-011-11 to TC-TRE-011-17, moved from TC-POS-010-19..21; since the security fixes free only within one document chain, else `bank.approve`); one claim per statement line, Claude's choice, built with stage 1 (`bank_statement_line_claim`, BR-TRE-016, db-reviewer PASS; the rule stays Draft for the user to confirm).

**Backend of 10a-2 stage 1, built 2026-11-27** (committed 8f9ff40): package `sales.pos`, `CashDepositCorrections.kt` (`CashDepositCorrectionService`, `CashDepositCorrectionController`), `CashSessionService` (UC-POS-002's `credited` and `corrections`, UC-POS-006 E11), `PosErrorCode`'s five codes, `SalesBookItems` for `CASH_DEPOSIT_CORRECTION`; the ledger's `DocumentType.CASH_DEPOSIT_CORRECTION`; treasury's `StatementPostings` and the claim per line (`UseCase-TRE.md`, "Entities"). Migrations: `V20261127120000__tre_match_book_items_alone` (UC-TRE-011 A5), `V20261127120100__tre_statement_line_claim`, `V20261127120200__jrn_deposit_correction_type`, `V20261127120300__pos_deposit_correction`, `V20261127120400__tre_claim_correction_type` (db-reviewer PASS 2026-11-27, after one round: B1, an ambiguous `credit` in the agreement; W1, E11 held by the database too; W2, W3, I1 to I4 applied). Tests: `integrations.pos` (`CashCorrectionApiTest`, `CashCorrectionVoidApiTest`, `CorrectionIndexPlanTest`).

Departures of the build from the design, for the user:

- **The lock order of a correction from a line** is the design's, with treasury's step 1 inside `lockLine`: the line's bank account `FOR SHARE` again (held already, in id order with the deposit's) before the statements; the line is read once without a lock first, so the other bank account of an `OTRA_CUENTA` (the line's) is locked in id order with the deposit's before any statement. Written down from the code in `UseCase-TRE.md`, "Lock order of 10a", "The order as built"; proved by TC-POS-010-14, TC-POS-010-22 and TC-TRE-012-08.
- **E11 in the database too** (db-reviewer W1): the correction's guard refuses an amount (`FALTANTE`, `SOBRANTE`) from a statement line unless it is the deposit's first live correction, as the application does.
- **E9 for a line's bank account** names `statementLineId` (the field the body has) rather than `targetBankAccountId`.
- **The dimension values** a correction names are checked to be the company's (`REFERENCE_NOT_FOUND`, E3); their state is the posting's answer (E13), as the design says.
- **`credited`** is computed by `cash_deposit_credited` (a function the guard and the plans share, invoker) under the deposit's lock in the database, and from the listed corrections in the application.
- **Plans** (`CorrectionIndexPlanTest`, `-PvolumeTests`: 4 000 sessions, 12 000 deposits, 6 000 corrections of one tenant, analysed): a session's deposits' corrections (UC-POS-002) 0.041 ms on `cash_deposit_correction_deposit_idx`; a deposit's live corrections (UC-POS-006 E11, the deposit's guard) 0.024 ms, index only; `cash_deposit_credited` 0.23 ms through the function, its statement 0.049 ms on the deposit's key and the index only; a page's corrections with their deposits' slips (`BookItemDetails`) 0.10 ms by key.

**Web of 10a-2, built 2026-11-27** (committed f98a692), areas `sales` and `treasury`:

- The session's page (UC-POS-002): the deposits' table gains "Acreditado en su cuenta" (under the amount below 960 px) and, under the table, a block per deposit with corrections ("Correcciones del depósito {boleta} · acreditado en su cuenta: Q…") listing them newest first (Fecha, Tipo "Acreditado en otra cuenta", "Faltante" or "Sobrante", the other bank account for `bank.read`, Monto, Estado, Partida and its reversal as links for `journal.read`, the reason and who recorded it, its reconciliation's month or "Pendiente de conciliación", the statement it was recorded from for `bank.read`, and a void's who, when and why). "Corregir depósito" on a closed session's live deposit; "Anular corrección" on each live correction.
- "Corregir depósito" (UC-POS-010 step 1, `cash/correction-dialog.ts`): the deposit's facts and "Acreditado en su cuenta"; "¿Qué hizo el banco?" as a radio group (the new `bba-radio-group`) with "Se acreditó en otra cuenta" only for `bank.read` (its "Cuenta donde se acreditó" from UC-TRE-001's active GTQ accounts but the deposit's own), "Se acreditó menos o nada", "Se acreditó más"; "Monto" bounded on the page as E8 says (another account and a shortage by `credited`, an overage by the amount less the live overages; an `OTRA_CUENTA` starts from `credited`, A2), "Acreditado en su cuenta" after it as typed; "Motivo" on one line (an input; the page turns a pasted control character into a space, and `INVALID_FORMAT` on it reads "El motivo debe ser una sola línea."); for a shortage or an overage the dimensions of "Diferencias de caja" as the close proposes them. The notice is step 10's. E6 and E7 close the dialog and the page reads the session again; E8, E5, E10 (with "Cuentas del sistema" for `account.update`), E13 are said in the dialog.
- "Anular corrección" (UC-POS-011 step 1): `ConfirmDialogService` with the reason on one line (its new `reason.singleLine`), the correction's own version as `If-Match`; E8 links to the month's reconciliation for `bank.read`; a closed period is said under the header afterwards.
- "Corregir depósito de caja" on a pending statement line above zero (A1, `treasury`'s `reconciliation/line-correction-dialog.ts`, for `bank.reconcile`, `cash.read` and `cash.operate`): the closed session, then its live deposit (below), the kind proposed from the line and the deposit (`lineCorrection` in `reconciliation-rules.ts`, with its spec: another account's statement gives `OTRA_CUENTA` of the line's amount; the deposit's own a shortage or an overage of the difference; a line equal to the deposit, a deposit already corrected or already matched, or a line above what the deposit credits are said before sending, E11, E8), the date from the window's first day (the later of the line's date, the month's first day and the deposit's date) to the month end or today, whichever is earlier (BR-TRE-015 as revised 2026-11-27), the reason on one line and the dimensions. The notice names the slip and the entry; the statement is read again.
- The journal entry's page names a correction's entry "Corrección de depósito de caja" (with no link at first; linked to its session since the fix round, below); the audit log names `cash_deposit_correction.record` and `.void` and the correction as "Corrección del depósito de la caja {CAJ}, boleta {slip}"; the statement's book items name the document.
- e2e: `web/e2e/sales.cash.spec.ts` (TC-POS-010-01, TC-POS-011-01, and TC-POS-010-24, A1 from a statement line, added with the web stage of 10b), the seeded cashier's session closed balanced by the spec, the correction voided by the accountant in `finally`.

Departures of the web of 10a-2, for the user:

- **The cashier sees "Corregir depósito" disabled with the reason** although `CAJERO` holds no `cash.read`: TC-POS-010-01 asks it, as TC-POS-006-01 asked the deposit's author to see its void (the 7d precedent). "Anular corrección" shows only to who holds `cash.read` and `cash.operate`, disabled for its author and for the session's cashier.
- **From a statement line the deposit is picked in two steps**, a closed session (the latest 50 opened on or before the line's date, searchable by number) and then its live deposits, because no read lists deposits (UC-POS-001 answers `cashDeposits` only on one session). Recommendation: enough for a company's monthly volume; if it is not, a deposit filter on UC-POS-001 (by amount or slip) is a backend change for a later increment.
- **The kind from a line is proposed, not chosen**: it follows from the line's account and amount and the deposit (A1 step 1); a line that cannot give one says why instead of sending (E8, E11).
- **A correction's journal entry links to its session** since the fix round of 2026-11-27: UC-POS-001's `correctionId` filter, as P14 added `depositId`.
- **The corrections are listed under the deposits' table**, a block per deposit, not as rows of it, so they wrap at any width. On a phone the table itself still scrolls inside its frame when a deposit carries its actions ("Corregir depósito", "Anular depósito"), as before 10a-2; a disabled action's reason wraps under its button.
- **A refusal that closes a dialog says so on the page**: E6 and E7 of UC-POS-010 (and a change of state or a `412` of a cheque's return or its void) close the dialog, read the record again and leave a notice under the header asking to review it.
- **Covered by e2e since the web stage of 10b (2026-11-28):** A1 (from a statement line), TC-POS-010-24; before, only the unit specs of `reconciliation-rules.ts` and a look on the e2e stack (both themes, 375 to 1600 px).

**Web implemented 2026-11-26** (committed 1e2e533), area `sales`:

- "Caja" `/ventas/caja` (menu "Ventas" for `cash.operate`): the cashier's own open session with UC-POS-002's page and its actions; with none, "Abrir caja"; with sessions at several branches, "Sucursal" (`?sucursal=`). "Sesiones de caja" `/ventas/caja/sesiones` (UC-POS-001; menu for `cash.read`; "Mis sesiones de caja" without the cashier filter for `cash.operate` alone, reached from "Caja"), the filters in the URL (`?sucursal=&cajero=&estado=&desde=&hasta=&orden=&pagina=`). The session's page `/ventas/caja/{id}` (UC-POS-002), for `cash.read` or `cash.operate` (the API decides; another person's answers the not-found state with a link to "Caja"). The dialogs "Apertura de caja" (UC-POS-003, shared by "Caja", the list and the counter), "Registrar depósito" (UC-POS-004), "Cerrar caja / arqueo" (UC-POS-005: the difference live, the notes and the difference's dimensions with a difference; E3 reads the session again and keeps the count) and the confirmation "Anular depósito" (UC-POS-006, the deposit's own `version` as `If-Match`).
- The counter "Punto de venta" `/ventas/punto-de-venta` (menu for `sale.create` with `cash.operate`), over UC-SAL-003.
- The changes of 7d to built screens: "Nueva factura" ("Caja" and "Tarjeta" only for `cash.operate`, the branch of the user's open session proposed, a warning with "Ir a Caja" when the branch has none, "Efectivo recibido" and "Vuelto" for "Caja", `POS_SESSION_REQUIRED` with the link), "Registrar cobro" ("Efectivo" only for `cash.operate`, "Sucursal (caja)" from the recorder's open sessions, the same warning and refusal), the sale's and the receipt's pages ("Caja" with a link to the session for `cash.read` or their own cashier; the cash tendered and the change), the journal entry's page (below), the audit log's `cash_session.*` and `cash_deposit.*` with their records, the system accounts' two roles (translated with the backend), treasury's hint of a deposit's other side and its E6 text naming the cash deposits.
- The rules the pages show before sending are in `cash-rules.ts` with its spec; the session, deposit and difference tones are in the design system's tone table; the icons `point_of_sale`, `shopping_basket` and `work_history` were added to the subset.
- e2e: `web/e2e/sales.cash.spec.ts` (TC-POS-001-01, TC-POS-002-01, TC-POS-004-01, TC-POS-005-01, TC-POS-006-01) and `web/e2e/sales.counter.spec.ts` (TC-POS-003-01, TC-POS-003-10, TC-POS-003-11), as the seeded cashier, closing what each opens (its deposits go to "BI Monetaria principal", which has movements for good). TC-POS-005-01 names `CASH_DIFFERENCE` through the API on a company sub-account it creates (`613010108` under `6130101`, UC-COA-005, kept on later runs) and names no account again afterwards; the seeds are unchanged.

Departures of the web, for the user:

- **Two screens instead of one list at `/ventas/caja`** (the brief of the web stage): "Caja" is the cashier's own open session and its actions; the list is "Sesiones de caja" at `/ventas/caja/sesiones`. The session's page stays `/ventas/caja/{id}`.
- **The journal entry of a deposit links to its session** since the fix round (P14, the user's call): the entry's page asks UC-POS-001 for the session holding the deposit (`depositId`) when the user holds `cash.read` or `cash.operate` (a cashier finds only their own), and links to it; the ledger names no session. A close's entry (`CASH_SESSION`) links to the session for `cash.read` or its own cashier.
- **"Anular depósito" shows to its author too**, disabled with "Usted registró este depósito: debe anularlo otra persona." (TC-POS-006-01 asks the cashier to see it; UC-POS-002 offers it to `cash.read` with `cash.operate`, which `CAJERO` lacks). Another person without `cash.read` sees nothing.
- **The cashier filter of the list** takes its options from the answer's `cashiers` since the fix round (P15): every reader of every session can filter, without `user.read`. The status filter is one value (the API accepts several).
- **The counter adds a product as it is chosen** (or as a barcode reader's code and Enter choose it: the exact code first, then the only match, else "Hay varios productos…", P1 of the fix round), with "Cantidad" (1 by default): no separate "Agregar" button; "Limpiar ticket" asks first (P3). A line's quantity is changed by adding again or removing it. "Cobrar" opens the payment on the page; "Emitir factura" issues without a further confirmation (the payment step is the confirmation). When an account of the sale requires a dimension that neither the customer nor the sales account proposes, the counter does not ask for it: it says so and points to "Nueva factura".
- **"Registrar cobro" offers as "Sucursal (caja)" only the branches of the recorder's open sessions** (a cash receipt anywhere else is refused, E12); with none it warns and links to "Caja".
- **The close's dimensions** show only for `dimension.read`, and are proposed from the "Diferencias de caja" account's defaults and required where it requires them only for `account.read` (`CAJERO` holds both).

**Departures of the build from the design** (small, recorded here for the user's review):

- **One more index:** `cash_session_opening_date_idx` for the date range (the design named `cash_session_opened_idx`, which holds the time, not the business date).
- **The database holds more than the design listed** (db-reviewer 2026-11-26): the annulment of a counted sale or receipt takes its session `FOR SHARE` in a trigger too (`cash_session_document_lock`, a no-op for the application, which takes it first), so "every writer" holds for the owner role as well; the session's guard refuses a close while a counted sale is pending (E5); the close entry's check refuses unnamed `CASH` or `CASH_DIFFERENCE` roles and the two on one account; a credit sale can name no session nor cash tendered.
- **Indexes cover a little more:** `sale_cash_session_idx` includes `fel_status` beside `received_in`, `status` and `total` (for `pendingCertification`), and `cash_deposit_session_idx` includes `status` beside `amount` (the live deposits' total).
- **The sale's insert check is a new function** (`sale_insert_check`): the sale had no insert check naming the `CASH` role (the design's "beside the cash one" is the receipt's `receipt_insert_check`); it holds the session clause and the card clause only.
- **Treasury's database check is new:** the database kept no part of BR-TRE-005 before 7d; `bank_movement_guard`'s INSERT branch now refuses an other side any system role names (the revised rule's role clause, the cash account included); the other clauses stay the application's. Pre-7d movements against cash are not judged again (insert only).
- **`treasury.api.BankAccounts.active(currency)`** is new: `depositAccounts` and the deposit need the list of the active bank accounts in GTQ, which `find(ids)` cannot give.
- **The opening's race:** the second of two openings at once waits on the unique open index (`INSERT … ON CONFLICT … DO NOTHING`) and answers `POS_SESSION_ALREADY_OPEN` with the first's number and id, as E3 asks.

**Fix round of 2026-11-26** (built the same day, uncommitted for the user's review): the decisions and calls in "Module Overview"; the use cases UC-POS-007..009; the changes to UC-POS-001..006 marked "fix round" in their text; UC-COA-007 E7 (`UseCase-COA.md`), UC-SAL-003 E18 and UC-SAL-009 E12 (`cash.operate`, `UseCase-SAL.md`), UC-JRN-003 (a deposit's entry links to its session, `UseCase-JRN.md`), UC-PER-003 E7 (`holder` `CASH_SESSION`, `UseCase-PER.md`). Migrations `V20261126110000__coa_system_account_one_role`, `V20261126110100__pos_cash_review` and, for a closed session's deposit (UC-POS-004 A3, UC-POS-006 A3, the user's decision the same day), `V20261126120000__pos_deposit_after_close`; `ledger.api.Postings.checkPeriod`, `auth.api.UserGrants`, `sales.pos.CashSessionPeriodHolds`; the seeds name `CASH_DIFFERENCE` on the provisional `613010108` and grant `cash.configure` to `ADMIN`. Parity check items: P1 (Enter prefers the exact code), P2 (stock at the counter), P3 ("Limpiar ticket" confirms), P4 (no silent "Emitir factura"), P5 (the use cases' required texts), P6 (field labels), P7, P8, P10 (labels) built in the web; P9 deliberate (the parity table); P11 recorded in the parity table; P12 the demo's sub-account; P13 and D13 belong to the demo's session (not here); P14, P15 built.

Increment 7d also changes built use cases, each marked "7d" in its text, whose test cases live here (UC-POS-003, "Description"): UC-SAL-001, UC-SAL-002, UC-SAL-003, UC-SAL-004, UC-SAL-007, UC-SAL-008, UC-SAL-009, UC-SAL-010 (`UseCase-SAL.md`), UC-COA-006 and UC-COA-007 (`UseCase-COA.md`), UC-JRN-001, UC-JRN-003, UC-JRN-004 (`UseCase-JRN.md`), UC-TRE-004 and UC-TRE-007 (`UseCase-TRE.md`; the cash account refused as a bank movement's other side, TC-POS-004-11).

For the build:

- Treasury: the refusal of the cash account as a bank movement's other side, in `BankMovementService`'s counterpart check and in the `bank_movement` guard's counterpart check (a treasury migration), and the tests TC-TRE-007-01, TC-TRE-007-02 and TC-TRE-007-06, which deposit against cash today, moved to another counterpart ("Depósitos en tránsito").
- Migrations: the ledger's `coa_cash_roles` (the two roles) and `jrn_cash_types` (the origin, type and document checks); the sales' `pos_cash_session` (the two tables, the columns on `sale` and `receipt` with the backfill of `received_in`, the guards, the deferred checks, `journal_entry_cash_session_tg` and `journal_entry_cash_deposit_tg`, the insert checks of `sale` and `receipt`, `cash_session_totals(id)`), reviewed by `db-reviewer`.
- `PERMISSIONS.md`, "POS": the codes get their enum in `sales.pos` (`PosPermission`, with its `PermissionCatalog`) and the error codes `PosErrorCode`, so the registry tests start comparing the heading; `db/seeds/020_demo_profiles.sql` gains `CAJERO` and the grants, `030_demo_users.sql` a cashier per demo company, `070_demo_system_accounts.sql` `CARD_RECEIVABLES` on `112010103`; `CASH_DIFFERENCE` stayed unnamed in the build of 7d and is named in the fix round of 2026-11-26 on the provisional company sub-account `613010108` (pending the accountant's answer, a-32).
- The web: the screens of the area `sales` ("Caja", the session's page, the counter), the labels of the two roles on "Cuentas del sistema" (area `ledger`), the entry's document labels "Depósito de caja" and "Cierre de caja" on the journal entry's page (UC-JRN-003), the audit log's `cash_session.*` and `cash_deposit.*`; the e2e specs that sell for cash in Caja open a session first (`UseCase-SAL.md`, UC-SAL-003 and UC-SAL-009 "Test Cases"). Built 2026-11-26 ("Web implemented" above).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-POS-001..014, UC-POS-017..023 (UC-POS-010 also with `bank.read` and `bank.reconcile`; UC-POS-021, UC-POS-022 with `bank.reconcile`) |
| `AUTH_UNAUTHENTICATED` | 401 | UC-POS-001..014, UC-POS-017..023 |
| `CSRF_TOKEN_INVALID` | 403 | UC-POS-003..007, UC-POS-009..011, UC-POS-013, UC-POS-014, UC-POS-017, UC-POS-019; UC-POS-021, UC-POS-022 (slice 14e) |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-POS-003, UC-POS-004, UC-POS-005, UC-POS-007, UC-POS-010, UC-POS-013, UC-POS-017; UC-POS-021 (slice 14e) |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-POS-003, UC-POS-004, UC-POS-005, UC-POS-007, UC-POS-010, UC-POS-013, UC-POS-017; UC-POS-021 (slice 14e) |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-POS-004, UC-POS-005, UC-POS-007, UC-POS-010, UC-POS-017 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-POS-005, UC-POS-007, UC-POS-010, UC-POS-017 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-POS-004, UC-POS-005, UC-POS-007, UC-POS-010, UC-POS-017 |
| `JRN_PERIOD_CLOSED` | 409 | UC-POS-004, UC-POS-005, UC-POS-006, UC-POS-007, UC-POS-010, UC-POS-011, UC-POS-017, UC-POS-019; UC-POS-021, UC-POS-022 (slice 14e) |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-POS-006 (`document` `CASH_DEPOSIT`); UC-POS-011 (`CASH_DEPOSIT_CORRECTION`, 10a-2); UC-POS-019 (`CASH_SHORTAGE_REPAYMENT`, slice 15b stage 5); UC-POS-022 (`CASH_DEPOSIT_CONFIRMATION`, slice 14e) |
| `TRE_ENTRY_RECONCILED` | 409 | UC-POS-006 (BR-TRE-013, raised by treasury; built with 10a); UC-POS-011 (10a-2); UC-POS-019 (slice 15b stage 5); UC-POS-022 (slice 14e) |
| `TRE_LINE_AMOUNT_MISMATCH` | 422 | UC-POS-010 (10a-2, raised by treasury); UC-POS-021 (a debit line, slice 14e) |
| `TRE_LINE_STATUS_INVALID` | 409 | UC-POS-010 (10a-2, raised by treasury); UC-POS-021 (slice 14e) |
| `TRE_MATCH_ITEM_INVALID` | 422 | UC-POS-010 (10a-2, the deposit's own item) |
| `TRE_STATEMENT_PREVIOUS_OPEN` | 409 | UC-POS-010 (10a-2) |
| `TRE_STATEMENT_STATUS_INVALID` | 409 | UC-POS-010 (10a-2) |
| `JRN_PERIOD_MISSING` | 409 | UC-POS-004, UC-POS-005, UC-POS-007, UC-POS-010, UC-POS-017 |
| `PAGE_SIZE_INVALID` | 400 | UC-POS-001, UC-POS-012, UC-POS-018; UC-POS-023 (slice 14e) |
| `POS_DEPOSIT_ABOVE_EXPECTED` | 422 | UC-POS-004 (`available` since the fix round) |
| `POS_CONFIRMATION_SAME_PERSON` | 422 | UC-POS-021, UC-POS-022 (slice 14e) |
| `POS_CONFIRMATION_SHORTAGE_REPAID` | 409 | UC-POS-022 (slice 14e) |
| `POS_CONFIRMATION_STATUS_INVALID` | 409 | UC-POS-022 (slice 14e) |
| `POS_DEPOSIT_CONFIRMED` | 409 | UC-POS-006 (slice 14e) |
| `POS_DEPOSIT_IN_TRANSIT` | 409 | UC-POS-010 (E7, slice 14e) |
| `POS_DEPOSIT_NOT_IN_TRANSIT` | 409 | UC-POS-021 (E5, slice 14e) |
| `POS_CORRECTION_ABOVE_DEPOSIT` | 422 | UC-POS-010, UC-POS-011 (10a-2) |
| `POS_CORRECTION_SAME_PERSON` | 422 | UC-POS-010, UC-POS-011 (10a-2) |
| `POS_CORRECTION_STATUS_INVALID` | 409 | UC-POS-011 (10a-2) |
| `POS_DEPOSIT_HAS_CORRECTIONS` | 409 | UC-POS-006 (E11), UC-POS-010 (10a-2) |
| `POS_DEPOSIT_STATUS_INVALID` | 409 | UC-POS-006; UC-POS-010 (10a-2); not raised for a confirmation (slice 14e: `POS_DEPOSIT_NOT_IN_TRANSIT`) |
| `POS_EXPECTED_CHANGED` | 409 | UC-POS-005 |
| `POS_REPAYMENT_ABOVE_OWED` | 422 | UC-POS-017 (slice 15b stage 5) |
| `POS_REPAYMENT_SAME_PERSON` | 422 | UC-POS-017, UC-POS-019 (slice 15b stage 5) |
| `POS_REPAYMENT_STATUS_INVALID` | 409 | UC-POS-019 (slice 15b stage 5) |
| `POS_REVIEW_SAME_PERSON` | 422 | UC-POS-007 |
| `POS_SALES_PENDING_CERTIFICATION` | 409 | UC-POS-005 |
| `POS_SESSION_ALREADY_OPEN` | 409 | UC-POS-003; UC-POS-007 (E10, slice 15b) |
| `POS_SESSION_NOT_CLOSED` | 409 | UC-POS-010 (10a-2); UC-POS-021 (E6, `EN_REVISION`, slice 14e) |
| `POS_SESSION_NOT_IN_REVIEW` | 409 | UC-POS-007 |
| `POS_SESSION_NOT_OPEN` | 409 | UC-POS-004, UC-POS-005, UC-POS-006 (`status` `CERRADA` or, since the fix round, `EN_REVISION`) |
| `POS_SESSION_NOT_OWN` | 403 | UC-POS-004, UC-POS-005 |
| `POS_SESSION_REQUIRED` | 409 | UC-SAL-003 (E18), UC-SAL-009 (E12); tested under UC-POS-003; UC-POS-017 (E3, slice 15b stage 5) |
| `POS_TERMINAL_BUSY` | 409 | UC-POS-003 (E8), UC-POS-007 (E10) (slice 15b) |
| `POS_TERMINAL_CODE_TAKEN` | 409 | UC-POS-013 (slice 15b) |
| `POS_TERMINAL_IN_USE` | 409 | UC-POS-014 (slice 15b) |
| `POS_TERMINAL_UNAVAILABLE` | 422 | UC-POS-003 (E7, slice 15b) |
| `QUERY_PARAM_INVALID` | 400 | UC-POS-001, UC-POS-008, UC-POS-012, UC-POS-018, UC-POS-020; UC-POS-023 (slice 14e) |
| `RESOURCE_NOT_FOUND` | 404 | UC-POS-002, UC-POS-004, UC-POS-005, UC-POS-006, UC-POS-007, UC-POS-010, UC-POS-011, UC-POS-014, UC-POS-019; UC-POS-021, UC-POS-022 (slice 14e) |
| `SAL_SYSTEM_ACCOUNT_MISSING` | 422 | UC-POS-004 (`CASH`), UC-POS-005 and UC-POS-007 (`CASH`, `CASH_DIFFERENCE`), UC-POS-010 (`CASH_DIFFERENCE`), UC-POS-017 (`CASH`, `CASH_SHORTAGE_RECEIVABLE`); UC-POS-004 (`CASH_IN_TRANSIT`, slice 14e), UC-POS-021 (the difference's role) |
| `SERVICE_UNAVAILABLE` | 503 | UC-POS-003..007, UC-POS-010, UC-POS-011, UC-POS-013, UC-POS-014, UC-POS-017, UC-POS-019; UC-POS-021, UC-POS-022 (slice 14e) |
| `SORT_FIELD_INVALID` | 400 | UC-POS-001, UC-POS-012, UC-POS-018, UC-POS-020; UC-POS-023 (slice 14e) |
| `VALIDATION_FAILED` | 400 | UC-POS-003..007, UC-POS-009..011, UC-POS-013, UC-POS-014, UC-POS-017, UC-POS-019; UC-POS-021, UC-POS-022 (slice 14e) |
| `VERSION_CONFLICT` | 412 | UC-POS-005, UC-POS-006, UC-POS-007, UC-POS-009, UC-POS-011, UC-POS-014, UC-POS-019; UC-POS-022 (slice 14e) |
| `VERSION_REQUIRED` | 428 | UC-POS-005, UC-POS-006, UC-POS-007, UC-POS-009, UC-POS-011, UC-POS-014, UC-POS-019; UC-POS-022 (slice 14e) |

`JRN_ENTRY_BELONGS_TO_DOCUMENT` (409) is raised by UC-JRN-004 for a deposit's, a close's or (10a-2) a correction's entry (TC-POS-010-17). The five `POS_` codes new with 10a-2 are declared by `PosErrorCode` and listed under "POS" in `ERROR_CODES.md` since the build (2026-11-27). `PER_DOCUMENTS_PENDING` (409) with `holder` `CASH_SESSION` is raised by UC-PER-003 for a session in review (fix round). `COA_ACCOUNT_ROLE_TAKEN` (422) is UC-COA-007's (one role per account). UC-TRE-007 answers `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` for the cash account from 7d (TC-POS-004-11); no new code. **Why `SAL_SYSTEM_ACCOUNT_MISSING` and not a POS code:** one code of the `sales` module for "a system role this module's posting needs names no account", so the web has one translation that names the role; its `params.role` gains `CASH_DIFFERENCE` and `CARD_RECEIVABLES`.

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `cash.read` | UC-POS-001, UC-POS-002 (every session), UC-POS-008; with `cash.operate`, UC-POS-006 on another person's session, UC-POS-007, UC-POS-005 A5, UC-POS-010 and UC-POS-011 (10a-2), UC-POS-017 and UC-POS-019 (slice 15b stage 5); every cashier's balance and repayment, UC-POS-018 and UC-POS-020; UC-POS-023 (or `bank.reconcile`, slice 14e) | `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `cash.operate` | UC-POS-003..007, UC-POS-010, UC-POS-011 (with `cash.read`, never the session's cashier; 10a-2); UC-POS-017 and UC-POS-019 (with `cash.read`, never the debtor nor, the void, its author; slice 15b stage 5); one's own balance and repayments, UC-POS-018 and UC-POS-020; UC-POS-001 and UC-POS-002 for one's own sessions; UC-POS-008; the counter (with `sale.create`); a counted sale or receipt (UC-SAL-003 E18, UC-SAL-009 E12, rechecked since the fix round) | `ADMIN`, `CAJERO`, `VENTAS_AUX`, `CONTADOR`, `TESORERIA` (the user's decision 2026-11-26) |
| `cash.configure` | UC-POS-009; UC-POS-008; since slice 15b UC-POS-013, UC-POS-014 (the terminals, D8) and UC-POS-012 | `ADMIN` (fix round 2026-11-26: a code of its own, UC-POS-009 "Description") |

Audit actions written by this module, entity type `cash_session`: `cash_session.open` (INFO), `cash_session.close` (CRITICAL with a difference, INFO without; BR-AUD-002), `cash_session.review` (CRITICAL, fix round); entity type `cash_setting`: `cash_setting.update` (INFO, fix round); entity type `cash_deposit`: `cash_deposit.record` and `cash_deposit.void` (INFO, as a receipt's void); since 10a-2 (built 2026-11-27), entity type `cash_deposit_correction`: `cash_deposit_correction.record` and `cash_deposit_correction.void` (CRITICAL for `FALTANTE` and `SOBRANTE`, INFO for `OTRA_CUENTA`; BR-AUD-002), and treasury's `bank_match.create` for one recorded from a line; since slice 15b, entity type `cash_terminal`: `cash_terminal.create` and `cash_terminal.update` (INFO), and `cash_session.open` names the terminal's code; since its stage 5, entity type `cash_shortage_repayment`: `cash_shortage_repayment.record` (with `owedBefore`) and `cash_shortage_repayment.void` (CRITICAL, BR-AUD-002), and `cash_session.close` names `shortageRepayments`; since slice 14e, on entity type `cash_deposit`: `cash_deposit.confirm` and `cash_deposit.confirm_void` (CRITICAL when not credited or with a difference, else INFO; BR-AUD-002), and treasury's `bank_match.create` for one confirmed from a line. `bank.read` and `bank.reconcile` (treasury's) gate UC-POS-010's other bank account and statement line (E4), and `bank.reconcile` UC-POS-021 and UC-POS-022 (slice 14e). The ledger writes `journal_entry.post` for the entries (UC-JRN).
