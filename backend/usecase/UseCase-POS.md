# UseCase-POS

## Module Overview

The point of sale's cash sessions (sesiones de caja). A cashier opens a session at a branch with a float (fondo inicial), Q0 by default (UC-POS-003). From then on every cash sale the cashier issues there in Caja or by card, and every cash receipt the cashier records there, is counted in that session (BR-POS-004); the expected cash is the float plus the live cash sales and cash receipts less the deposits (BR-POS-001). During the session the cashier deposits cash into one of the company's bank accounts against a deposit slip (UC-POS-004), which posts at once and lowers the expected cash (BR-POS-002); a deposit recorded by mistake is voided, while the session is open, by another person who reads every session (UC-POS-006). From 7d cash reaches a bank only through a session's deposit: a bank movement may no longer post against the cash account (BR-TRE-005 as revised by the user, 2026-11-26). At the end the cashier counts the cash (arqueo) and closes the session (UC-POS-005): the difference, counted less expected, is frozen with the session's figures, and a shortage (faltante) or an overage (sobrante) posts at once against the new system account "Diferencias de caja", so the ledger's cash moves as the drawer did (BR-POS-006). Sessions are listed and read by who handles or audits the money (`cash.read`, UC-POS-001, UC-POS-002), and each cashier reads their own (`cash.operate`).

Backend module `sales` (`backend/CLAUDE.md`, "Modules": the prefix POS is a sub-package of `sales`), package `com.bbacore.sales.pos`; no new module edge (`sales` already depends on `ledger`, `org`, `numbering`, `treasury` and `partners`). Web area `sales`: "Caja" `/ventas/caja` (the sessions), `/ventas/caja/{id}` (a session's page, with "Registrar depósito" and "Cerrar caja / arqueo"), and the counter "Punto de venta" `/ventas/punto-de-venta` (below).

Written 2026-11-26 (roadmap increment 7d). The user approved the list and decided on 2026-11-26: module `sales`, package `sales.pos`, web area `sales`, prefix UC-POS; one engine (c-10 (a), 2026-11-25): a configurable float, Q0 by default, deposits subtracted; one open session per cashier and branch; the deposit posts at once (Dr the bank account's ledger account, Cr the cash account) and treasury reconciles it later (increment 10); a non-zero difference posts to a new system role "Diferencias de caja", refused while the company names no account for it; all cash a customer hands over in Caja goes through a session; the counter is a fast screen over UC-SAL-003 with the forms EFECTIVO, TARJETA (to the card receivable system role's account) and TRANSFERENCIA; the new codes `cash.read` and `cash.operate` and the new seeded profile `CAJERO`. The user's answers of 2026-11-26 ("all recommended"): `TESORERIA` gains `cash.operate`; a deposit is voided while its session is open (UC-POS-006); a bank movement may no longer use the cash account (BR-TRE-005); the accountant's question is a-32.

**The counter, "Punto de venta"** (`/ventas/punto-de-venta`, menu "Ventas" for `sale.create` with `cash.operate`). A screen over UC-SAL-003, with no endpoint of its own (UC-SAL-003 A11):

- The header shows the cashier's open session at the branch (its number, the branch, "Efectivo esperado") with a link to its page; with none, "Abrir caja" (UC-POS-003) and nothing else. With open sessions at several branches, "Sucursal" chooses among them; the sale's branch is always the session's.
- The customer: "Consumidor Final" by default; "Buscar cliente" by code, NIT or name among the `ACTIVO` customers (UC-CLI-001). The condition is always Contado: credit sales are issued on "Nueva factura" (UC-SAL-003), and employee credit at the counter is not written yet.
- The ticket: "Buscar producto" by code or name among the active products (UC-INV-001), "Agregar"; a product added again adds to its line's quantity, re-priced at the tier of the summed quantity (BR-INV-006, the prototype's `addIndex38`); the lines show Producto, Cant., Precio, Importe and "Quitar"; "Limpiar ticket"; the total (IVA incluido) and the number of products.
- "Cobrar" opens the payment: "Efectivo" (the default), "Tarjeta", and "Transferencia" only for a user with `bank.read`. For Efectivo, "Efectivo recibido" and "Vuelto" (the change, never below 0); the page refuses to send while the cash received is below the total. Then "Emitir factura", which sends UC-SAL-003 with the branch, the dimensions proposed as on "Nueva factura" (the customer's defaults, else the sales account's), `receivedIn` and `cashTendered`.
- After the answer: "Se emitió la factura {VTA}: {estado FEL}." with the change to give, and a new empty ticket. A rejected or pending sale shows UC-SAL-003's notice (A1, A2). A refusal shows its code's message and keeps the ticket.
- A barcode reader types the product's code and Enter into "Buscar producto"; products have no barcode field yet (not written yet, below).

**Not written yet**, with where each belongs:

- Voiding a deposit after its session is closed: not offered; it waits for the bank reconciliation (increment 10). While the session is open it is UC-POS-006 (the user's decision, 2026-11-26).
- Card settlement (the card processor paying the card receivable into a bank account, its commission) and the reconciliation of the deposits (`PENDIENTE_CONCILIACION` to reconciled): increment 10, with the bank reconciliation.
- Sales in US dollars at the counter: increment 10 (foreign currency).
- A receipt printer's ticket and the session's printed close (the prototype has none); the DTE's PDF comes with the real certifier (UC-INT).
- Employee credit at the counter (the prototype's "Crédito empleado", L10947-10954, its fingerprint "Huella" L10874): not planned; employee credit waits for payroll (UC-PRL).
- Biometrics (the prototype's fingerprint, a demo text): not planned.
- A product's barcode as its own field: a later change of the product master (inventory), not planned yet; until then the counter searches by code.
- Card receipts (a customer paying an invoice by card): not in 7d; a receipt is cash or a bank form (BR-SAL-018).
- A supervisor's close of a session whose cashier can no longer sign in: only the cashier closes (BR-POS-001); a later use case if a company needs it.
- Per-branch cash accounts: every session posts to the `CASH` role's one account (BR-COA-007).
- Petty cash (caja chica): not planned.

**Open question for the accountant, a-32** (on the answer page, published by the user): a shortage at the close posts as a loss on the "Diferencias de caja" account (BR-POS-006). Should a shortage instead be a receivable from the cashier responsible (an employee receivable, deducted later from their pay), and an overage stay as other income? And which account of the V41 chart should the company name for "Diferencias de caja" (the chart has none; it would be a company sub-account, UC-COA-005), under which group?

## Entities

| Table | Scope | Holds |
|---|---|---|
| `cash_session` | tenant, RLS (owner `sales`) | `number` (`CAJ-YYYY-NNNNNN`, BR-NUM-002, the year of `opening_date`, unique per tenant, never changes), `branch_id` (a composite foreign key to the branch), `cashier_id` (the user who opened it, equal to `created_by` by a check), `opening_date` (the business date, Guatemala, of the opening), `opened_at` (from the application's clock), `opening_float` (cents, 0 to 100 000 000), `status` (`ABIERTA`, `CERRADA`), and, set exactly at the close: `cash_sales`, `cash_receipts`, `card_sales`, `deposits` (cents, the session's totals then), `expected_cash` (`opening_float + cash_sales + cash_receipts - deposits`, by a check; may be below 0, BR-POS-005), `counted_cash` (cents, 0 to 100 000 000 000), `difference` (`counted_cash - expected_cash`, by a check), `close_notes` (1 to 500; required when `difference <> 0`), `closed_at`, `closed_by` (equal to `cashier_id`), `close_date` (the business date of the close), `close_cost_center_id`, `close_business_line_id`, `close_project_id` (nullable, the dimensions the close named for its entry), `close_entry_id` (a composite foreign key to `journal_entry`, unique; set exactly when `difference <> 0`); standard columns |
| `cash_deposit` | tenant, RLS (owner `sales`) | `cash_session_id` (a composite foreign key to `cash_session`), `bank_account_id` (a composite foreign key to `bank_account`), `debit_account_id` (the bank account's ledger account) and `credit_account_id` (the `CASH` role's account), both read at the deposit (composite foreign keys to `account`), `deposit_date` (the business date of the deposit), `amount` (cents, 1 to 1 000 000 000 000), `slip_reference` (1 to 30 of `[A-Za-z0-9-/ ]`, trimmed), `status` (`PENDIENTE_CONCILIACION`, `ANULADO`; the reconciliation's status comes with increment 10), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by` (set exactly when `ANULADO`; UC-POS-006); standard columns. No delete grant; the only update is its void |

Columns this increment adds to the sales' own tables (`sales`, so no other module writes them):

- `sale.received_in` (`CASH`, `CARD`, `BANK_ACCOUNT`; set exactly on `CONTADO`; the migration fills it on the sales already issued: `BANK_ACCOUNT` where `bank_account_id` is set, else `CASH`), `sale.cash_session_id` (a composite foreign key to `cash_session`; nullable), `sale.cash_tendered` (cents, nullable; only with `CASH`, at least `total`).
- `receipt.cash_session_id` (a composite foreign key to `cash_session`; nullable).

What it reads and writes in other modules, through their `api` only:

- **`ledger.api.Postings`** (ADR-0016): `post` the deposit's entry (type `IN`, origin `SALES`, document `CASH_DEPOSIT`, purpose `MAIN`) and the close's (type `IN` for an overage or `EG` for a shortage, origin `SALES`, document `CASH_SESSION`, purpose `MAIN`); `voidFor(CASH_DEPOSIT, id)` the deposit's reversal (UC-POS-006; the close's entry is never voided); `states` for the numbers and states in the answers; `refuseVoidByAuthor` (BR-APR-007). The ledger's migration `jrn_cash_types` widens `journal_entry_origin_type_ck` (origin `SALES` posts `VE`, `IN` or `EG`) and `journal_entry_document_ck` (`SALES` with `IN` names a `RECEIPT`, a `CASH_DEPOSIT` or a `CASH_SESSION`; with `EG` only a `CASH_SESSION`), and adds `CASH_DEPOSIT` and `CASH_SESSION` to the `ledger.api` enums. **Why these types:** BR-NUM-001 gives an entry the type of what the money did, and treasury's precedent (BR-TRE-006) posts a deposit into a bank account as `IN` and money out as `EG`, one document type posting two types (`BANK_MOVEMENT`); the prototype's catalogue (`LEDGER_DOCS` L2773-2792) has `AJ` "Ajuste", which here is the reversal (BR-NUM-001), and `CI` "Cierre", the fiscal year's close, neither a cash count. So no new type and no new series. **Why origin `SALES`:** the origin names the module that posts (`PURCHASING` posts `CO` and `EG`). Neither document copies another entry's lines: the exemptions of BR-JRN-015 and BR-JRN-016 stay the supplier payment's and the receipt's only, and every line of these entries passes every check of UC-JRN-001.
- **`ledger.api.SystemAccounts`**: `accountFor(CASH)` for a deposit and a close with a difference, `accountFor(CASH_DIFFERENCE)` for a close with a difference; for a counter sale by card, UC-SAL-003 reads `accountFor(CARD_RECEIVABLES)`. The two roles are new (BR-COA-007, UC-COA-006): the ledger's migration `coa_cash_roles` widens `system_account_role_ck`, and `SystemRole` gains them after `COST_OF_SALES`, before `ISR_WITHHELD`.
- **`treasury.api.BankAccounts`**: `find` for the server's list of bank accounts a deposit may name (active, GTQ) and for the deposit's account; on its first movement `markUsed(id, ledgerAccountId, actor)` under `FOR NO KEY UPDATE` sets `has_movements` only while the account is active and on that ledger account, else `find(ids, forShare = true)` and the check that it is still active and on the same ledger account (BR-TRE-008, as a receipt does).
- **`org.api.Dimensions`**: the branch at the opening, `FOR SHARE`, active; the close's cost centre, business line and project, active.
- **`numbering.api.NumberSequences`**: `next("CAJ", year)`; `CAJ` is already in `SERIES_TYPES` (BR-NUM-002; the prototype's `correlativo('CAJA', 'CAJ')`, L1194).
- **`audit.api.AuditWriter`** and `ActorDirectory` (the cashier's and the closer's names).

**The expected cash** (BR-POS-001) of an open session is computed, never stored: the float, plus the totals of its sales with `received_in = 'CASH'` and `status = 'EMITIDA'` (any FEL state), plus the amounts of its receipts `CONTABILIZADO`, minus the amounts of its deposits not `ANULADO`; the card total is its sales with `received_in = 'CARD'` and `status = 'EMITIDA'`. It is read under the session's lock, which every writer of a counted document takes (below), through the partial indexes below. **Why not a stored counter** (`db/CLAUDE.md`, "Counters"): it is an exact figure the deposit, its void and the close decide on, and it is exact under the lock; a counter on the session row would make each sale of the cashier write that row and so serialise the cashier's sales with each other and with every void, for a sum of at most a few hundred rows of one shift. It is the stance of a sale's balance (BR-SAL-017, computed under the sale's lock). The close freezes it.

**Triggers and checks** (the database keeps the invariants; TC-POS-005-12 and TC-POS-004-09 break each one as the owner role). All in the sales migration `pos_cash_session`, but the ledger's.

- **Status guard** on `cash_session`: an insert is `ABIERTA` at version 1 with none of the close's columns, `cashier_id = created_by`; the only change is `ABIERTA` → `CERRADA`, with every close column set as the statement says, `closed_by = cashier_id`, and the standard columns; `CERRADA` is terminal; every other column is frozen. No delete grant. Unique `(tenant_id, cashier_id, branch_id) WHERE status = 'ABIERTA'` (one open session per cashier and branch, BR-POS-001).
- **The close agrees with its documents** (`BEFORE UPDATE` to `CERRADA`): `cash_sales`, `cash_receipts`, `card_sales` and `deposits` equal the sums of the session's live documents and deposits at that moment (`cash_session_totals(id)`), so the close cannot freeze figures of its own choosing.
- **The session and its close entry agree** (ADR-0016, `db/CLAUDE.md`): a deferred constraint trigger on `cash_session` and a sales-owned one on `journal_entry` (`journal_entry_cash_session_tg`, `AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = 'CASH_SESSION')`), both calling `cash_session_entry_agrees`: `close_entry_id` is set exactly when `difference <> 0` and names a `POSTED` entry that names the session back, of type `EG` when the difference is below 0 and `IN` above, dated `close_date`, of two lines of the difference's absolute value: line 1 on the `CASH` role's account then (credit for `EG`, debit for `IN`), line 2 on the `CASH_DIFFERENCE` role's account, both with the session's branch and the close's three dimensions. No entry names a session that does not name it back; so the entry cannot be voided from the journal (BR-JRN-014).
- **The deposit's status guard** (UC-POS-006): an insert is `PENDIENTE_CONCILIACION` at version 1; the only change is to `ANULADO`, with `void_reason`, `voided_at` and `voided_by`, only while its session is `ABIERTA`, `voided_by` never `created_by` (BR-APR-007); `ANULADO` is terminal; every other column frozen.
- **The deposit and its entry agree**: a deferred constraint trigger on `cash_deposit` and a sales-owned one on `journal_entry` (`journal_entry_cash_deposit_tg`, `WHEN (NEW.document_type = 'CASH_DEPOSIT')`), both calling `cash_deposit_entry_agrees`: a `PENDIENTE_CONCILIACION` deposit names a `POSTED` entry and an `ANULADO` one a `VOIDED` entry of type `IN` naming it back, dated `deposit_date`, of the amount, its reference the slip reference, line 1 the debit on `debit_account_id` (the bank account's ledger account) and line 2 the credit on `credit_account_id`, both with the session's branch and no other dimension; its bank account has `has_movements` and still names `debit_account_id` (BR-TRE-008).
- **A deposit fits the drawer** (`BEFORE INSERT` on `cash_deposit`, locking the session `FOR NO KEY UPDATE`): the session is `ABIERTA`, the deposit's `created_by` is its cashier, and the amount is not above `cash_session_totals(id)`'s expected cash (BR-POS-002). `credit_account_id` is the account the `CASH` role names at that moment.
- **A counted document belongs to an open session of its author** (`BEFORE INSERT` on `sale` and on `receipt`, replacing `receipt_insert_check` with the session's clause added): a sale with `received_in` `CASH` or `CARD` has `cash_session_id`, and only such a sale has one; a receipt has one exactly when its form is `EFECTIVO`; the session is `ABIERTA`, read `FOR SHARE`, its cashier is the document's `created_by`, and for a sale its branch is the sale's (BR-POS-004). Checked on insert only: the sales and receipts issued before 7d have none. A card sale's `debit_account_id` is the account the `CARD_RECEIVABLES` role names at that moment (the clause beside the cash one, BR-POS-003).
- `db/CLAUDE.md` lists the two new halves of the document pattern on `journal_entry` (the tenth and the eleventh triggers on a lower module's table), with the build.

**Lock order** (the same for every writer; it extends the sales' and the receipts' orders, `UseCase-SAL.md`, "Entities"):

- Open (UC-POS-003): the branch `FOR SHARE` → the `CAJ` counter → the insert (the unique open index refuses a second open of the same cashier and branch, also when two run at once).
- Deposit (UC-POS-004): the session `FOR NO KEY UPDATE` → its expected cash read → the bank account (`markUsed`, `FOR NO KEY UPDATE`, on its first movement, else `FOR SHARE`) → `Postings.post` (the accounts and the branch shared, the period shared, the `IN` counter) → the insert.
- A deposit's void (UC-POS-006): the session `FOR NO KEY UPDATE` → the deposit `FOR NO KEY UPDATE` → `Postings.voidFor` (the period shared, the `AJ` counter, the entry).
- Close (UC-POS-005): the session `FOR NO KEY UPDATE` → its documents read (statuses, totals, the count pending certification) → with a difference, `Postings.post` (the accounts and dimensions shared, the period shared, the `IN` or `EG` counter) → the update.
- A counted sale's issue (UC-SAL-003): the customer `FOR SHARE` → the branch and dimensions `FOR SHARE` → **the issuer's open session at the branch `FOR SHARE`** → the `VTA` counter → `Postings.post` → `StockEntries.saleOut` → the inserts.
- A counted sale's reversal (its void's step 6, or a rejection, by the request or the worker): the sale → **its session `FOR SHARE`** → `Postings.voidFor` → `StockEntries.saleReturn` (a counted sale is `CONTADO`, so no customer is locked).
- A cash receipt (UC-SAL-009): the sales named → the customer → **the recorder's open session at the branch `FOR SHARE`** → the `REC` counter → `Postings.post`.
- A cash receipt's void (UC-SAL-010): the receipt → its sales → the customer → **its session `FOR SHARE`** → `Postings.voidFor`.
- **Why there is no cycle:** the only writers that take the session `FOR NO KEY UPDATE` (the deposit, its void and the close) take nothing a `FOR SHARE` holder took before the session: no sale, receipt, customer or product, and the accounts, dimensions and period only `FOR SHARE`, which never wait for each other. Every holder of the session takes the counters and the bank account after it, and no writer holding a counter or a bank account waits for a session. Two `FOR SHARE` holders never wait for each other, so a cashier's sales in two tabs do not queue. **Why the session `FOR SHARE` by the documents:** a close or a deposit then waits for every counted document in flight and sees each one committed or not, so its figures are exact; and a document finds the session still `ABIERTA` or refuses (E18 of UC-SAL-003). A void's first transaction (UC-SAL-004 step 4) changes nothing counted and takes no session lock.
- **Why the session after the customer and the dimensions** in an issue: the partners' rule (`UseCase-SAL.md`, "Entities") keeps the customer first, and the session is checked before any number is taken, so a refusal takes none.

**Indexes** (all start with `tenant_id`, ADR-0004), named by the query they serve; EXPLAIN evidence with the migration `pos_cash_session`:

- `cash_session_number_key (tenant_id, number)` unique: the `number` sort.
- `cash_session_opened_idx (tenant_id, opened_at, id)`: the default sort and the date range.
- `cash_session_cashier_idx (tenant_id, cashier_id, opened_at, id)`: a cashier's own sessions (UC-POS-001 for `cash.operate`, `mine`) and the filter.
- `cash_session_branch_idx (tenant_id, branch_id, opened_at, id)`: the branch filter and its foreign key.
- `cash_session_open_key (tenant_id, cashier_id, branch_id) WHERE status = 'ABIERTA'` unique: BR-POS-001, and the lookup of the issuer's open session by UC-SAL-003 and UC-SAL-009.
- `cash_session_close_entry_key (tenant_id, close_entry_id) WHERE close_entry_id IS NOT NULL` unique; partial indexes for the foreign keys of the close's three dimensions.
- `cash_session_opening_date_idx (tenant_id, opening_date, id)` (added with the build, db-reviewer 2026-11-26: `from` and `to` filter the opening date, which `cash_session_opened_idx` does not hold).
- On `sale`: `sale_cash_session_idx (tenant_id, cash_session_id, created_at, id) WHERE cash_session_id IS NOT NULL INCLUDE (received_in, status, fel_status, total)`: the session's figures and its list of sales (UC-POS-002) and the foreign key.
- On `receipt`: `receipt_cash_session_idx (tenant_id, cash_session_id, created_at, id) WHERE cash_session_id IS NOT NULL INCLUDE (status, amount)`: the same for its receipts.
- `cash_deposit_session_idx (tenant_id, cash_session_id, created_at, id) INCLUDE (amount, status)`: the session's deposits and the foreign key; `cash_deposit_entry_key (tenant_id, entry_id)` unique; `cash_deposit_bank_account_idx (tenant_id, bank_account_id)` and the indexes of the two account foreign keys.

## Actors

| Actor | Description |
|---|---|
| Cashier | Opens, deposits from and closes their own sessions, and sells at the counter (`cash.operate` with `sale.create`): the new profile `CAJERO`, and `VENTAS_AUX`, `CONTADOR` and `ADMIN` (they take cash today), and `TESORERIA` (the user's decision 2026-11-26: its cash receipts through its own session); `CAJERO`, `CONTADOR`, `TESORERIA` and `ADMIN` record cash receipts (`receipt.create`) |
| Cash supervisor | Voids a deposit of another person's open session (UC-POS-006): `cash.read` with `cash.operate`, that is `TESORERIA`, `CONTADOR`, `ADMIN` |
| Cash reader | Reads every session (`cash.read`): `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR`, `ADMIN`. A cashier without `cash.read` reads their own sessions with `cash.operate` |

Only the cashier of a session deposits from it and closes it (BR-POS-001); a deposit is voided by someone else (UC-POS-006, BR-APR-007): the count is the cashier's own declaration, as in both prototype engines. Voids of what a session counted are UC-SAL-004 and UC-SAL-010, by a finance manager, never by the document's author (BR-APR-007).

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
| "Efectivo contado", "Cerrar caja y arqueo", help "Cuente el efectivo físico. El sistema comparará contra lo esperado y registrará cualquier diferencia en la bitácora." (L1976-2013) | UC-POS-005 | same field and button ("Cerrar caja / arqueo"); deliberate: the help says the difference is posted to "Diferencias de caja" and logged |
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
| Customer strip "CLIENTE · EMPLEADO / NIT / NOMBRE", "Buscar", "Ver lista", "Consumidor final"; modal "Buscar y seleccionar cliente" (L10866-10936) | the counter | same: Consumidor Final by default, a search among the `ACTIVO` customers (UC-CLI-001) |
| "Escanear código de barras o buscar producto", "Agregar ↵", up to 9 matches; "Limpiar ticket"; "N producto(s) · M referencia(s)"; "Listo para escanear" (L10882-10897) | the counter | same search, add and clear; deliberate: by code or name (a barcode reader types the code); a barcode field of the product not written yet ("Not written yet") |
| A product added again adds to its line (`addIndex38` L10885-10889) | the counter, BR-INV-006 | same, re-priced at the summed quantity's tier |
| "PRODUCTOS EN TICKET", "TOTAL A PAGAR (IVA INCLUIDO)", "EMITIR FACTURA →" (L10871) | the counter | same |
| Checkout "Finalizar venta · Facturación Tienda": "1. Condición de la venta" Contado / "Crédito empleado"; "2. Medio de pago" (L10947-10954) | the counter, BR-POS-003 | same payment step; deliberate: Contado only; "Crédito empleado" and its "Huella" deferred: UC-PRL (not planned in 7d) |
| "¿Cómo paga el cliente?" Efectivo / Tarjeta / Transferencia (L10874-10881) | UC-SAL-003 A11, BR-POS-003 | same three; deliberate: Transferencia only for `bank.read` (UC-SAL-003 E17) |
| "Efectivo recibido (Q)", "VUELTO" = max(0, recibido − total) (`change38` L10898) | UC-SAL-003 A11, BR-POS-003 | same; deliberate: the cash tendered is stored on the sale (`cashTendered`), the change computed (`change`), never stored |
| "Ingrese el efectivo recibido; no puede ser menor que el total." (L10952, L10960) | UC-SAL-003 E2 | same: `OUT_OF_RANGE` on `cashTendered` with `params.min` the total |
| "Abra su caja antes de facturar." / "Debe tener un turno activo. Abra caja para continuar." (L10948, L10960) | UC-SAL-003 E18, BR-POS-004 | same: `POS_SESSION_REQUIRED` |
| "Escanee al menos un producto."; "No hay existencias suficientes de …"; "Producto inexistente: …" (L10958-10989) | UC-SAL-003 E2, E13, E3 | same |
| "El crédito requiere un empleado autorizado." (L10960) | none | deferred: UC-PRL (employee credit) |
| TARJETA: the debit rewritten to `112010103` "Tarjetas por liquidar - POS", "Cobro tarjeta pendiente de liquidación"; "No se encontró la cuenta de cobro para conciliar tarjeta." (L10972-10975) | UC-SAL-003 A11, E10, BR-POS-003 | same account through the new role `CARD_RECEIVABLES` (the prototype's `CXC_CARD`, `MAP41` L11377; 112010103 in the demo seeds); same refusal: `SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CARD_RECEIVABLES`; the settlement deferred: increment 10 |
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
| Warning "Los depósitos declarados quedan pendientes de conciliación bancaria por Tesorería. Esta demostración no crea un asiento bancario automático por el depósito." (L10991) | UC-POS-004 | deliberate: the deposit posts at once (the user's decision, 2026-11-26); the note keeps "pendiente de conciliación bancaria" (increment 10) |
| Modal "Registrar depósito declarado": "Disponible en caja (declarado)", "Monto del depósito (Q)", "Banco / referencia" ("Boleta o referencia de depósito"), "Guardar depósito", "Cancelar" (L10993) | UC-POS-004 | same amount and expected; deliberate: "Cuenta bancaria" (a list the server limits) and "Número de boleta" as two fields |
| "No hay caja abierta." (`deposit38` L10993, `closeCash38` L10994) | UC-POS-004 E5, UC-POS-005 E7 | same: `POS_SESSION_NOT_OPEN`; the page offers neither action on a closed session |
| "Monto incorrecto o superior al efectivo disponible."; "Indique referencia de boleta o depósito." (L10993) | UC-POS-004 E2, E3 | same: `OUT_OF_RANGE` on `amount`, `POS_DEPOSIT_ABOVE_EXPECTED`, `REQUIRED` on `slipReference` |
| Deposit `{id: 'DEP-…', sessionId, amount, ref, datetime, status: 'PENDIENTE_CONCILIACION'}`, no entry, no log; "Depósito de Q… registrado, pendiente de conciliación." (L10993) | UC-POS-004, BR-POS-002 | same status and notice; deliberate: posts `IN` at once and writes `cash_deposit.record` |
| A declared deposit cannot be undone (L10993) | UC-POS-006 | deliberate (the user's decision, 2026-11-26): voided by another person while the session is open |
| Modal "Cierre / arqueo de caja": "Efectivo esperado", "Conteo físico de efectivo (Q)", "Tarjetas: · Crédito: · Depósitos:", "Cerrar caja"; "Ingrese el efectivo contado." (L10994) | UC-POS-005, E2 | same; deliberate: "Observaciones" required with a difference; the expected the screen showed is sent and checked (E3) |
| Close: counted, difference = real − expected, `CERRADA`, `closedAt`; "Caja cerrada. Diferencia: Q…. Arqueo cuadrado." / "… Requiere revisión." (L10994) | UC-POS-005, BR-POS-006 | same figures; deliberate: the session's totals frozen; the difference posted and logged; "faltante" or "sobrante" named |
| No log for the open, the deposit or the close (L10990-10994) | UC-POS-003..005 | deliberate: `cash_session.open`, `cash_deposit.record`, `cash_session.close` (ADR-0010, BR-AUD-002) |

### Ventas del día (POS38 `renderSales38Html` L10995)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Sales table (max 80, the branch's): "Operación", "Cliente", "Condición", "Medio", "Importe", "Contabilidad", "INFILE" ("Sin certificar (demo)"); empty "Todavía no hay ventas creadas en este módulo." (L10995) | UC-POS-002 | deliberate: the session's sales on its page (Número, Hora, Cliente, Forma, Total, Estado FEL), all of them; the day's other sales are "Facturas de venta" (UC-SAL-001) |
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

## Use Cases by Actor

### Cashier Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-POS-003 | Open a cash session | `POST /api/v1/cash-sessions` | `cash.operate` | BR-POS-001, BR-POS-004, BR-NUM-002, BR-APR-005 |
| UC-POS-004 | Deposit cash to a bank account | `POST /api/v1/cash-sessions/{id}/deposits` | `cash.operate` | BR-POS-001, BR-POS-002, BR-TRE-002, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005 |
| UC-POS-005 | Close a cash session | `POST /api/v1/cash-sessions/{id}/close` | `cash.operate` | BR-POS-001, BR-POS-005, BR-POS-006, BR-SAL-011, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-AUD-002, BR-APR-005 |

### Cash supervisor Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-POS-006 | Void a deposit | `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/void` | `cash.operate` (with `cash.read` for another person's session) | BR-POS-001, BR-POS-002, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005 |

### Cash reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-POS-001 | List cash sessions | `GET /api/v1/cash-sessions` | `cash.read` (own sessions with `cash.operate`) | BR-POS-001, BR-APR-005 |
| UC-POS-002 | See a cash session | `GET /api/v1/cash-sessions/{id}` | `cash.read` (own sessions with `cash.operate`) | BR-POS-001, BR-POS-002, BR-POS-004, BR-POS-005, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**Who sees a session.** UC-POS-001 and UC-POS-002 carry `@AuthenticatedOnly`, and the service decides, as for the actions of `PERMISSIONS.md`, "Naming", whose permission depends on the record: a session holding `cash.read` reads every session; one holding `cash.operate` and not `cash.read` reads only the sessions it opened (a list restricted to them; any other session's id answers `404`, as another tenant's); one holding neither answers `403 AUTH_FORBIDDEN` with `params.permission` `cash.read`. UC-POS-003..006 carry `@RequiresPermission("cash.operate")`; UC-POS-004 and UC-POS-005 act only on the caller's own session (E4), and UC-POS-006 on another person's deposit, needing `cash.read` too for another person's session (its E2, E4).

**Money** is integer cents (ADR-0005), on the wire too.

**The session's shape** (`CashSessionResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3; `version` changes only at the close |
| `number` | `CAJ-YYYY-NNNNNN` |
| `status` | `ABIERTA`, `CERRADA` |
| `branch` | `{ id, code, name, active }` |
| `cashier` | `{ id, name }` |
| `openedAt`, `openingDate` | RFC 3339 UTC; ISO date (Guatemala) |
| `openingFloat` | Cents |
| `cashSales`, `cashReceipts`, `cardSales`, `deposits`, `expectedCash` | Cents: computed now while `ABIERTA`, as frozen once `CERRADA`; `expectedCash` may be below 0 (BR-POS-005) |
| `pendingCertification` | While `ABIERTA`, the number of its counted sales still `PENDIENTE` (which hold the close, UC-POS-005 E5); `0` once closed |
| `countedCash`, `difference`, `closeNotes`, `closedAt`, `closeDate` | `null` while `ABIERTA` |
| `closedBy` | `{ id, name }`, `null` while `ABIERTA` |
| `closeCostCenter`, `closeBusinessLine`, `closeProject` | `{ id, code, name, active }` or `null` |
| `closeEntry` | `{ id, number, status }` (from `Postings.states`) once a close with a difference posted it, else `null` |

The list's items carry this shape. The detail (UC-POS-002) adds `sales`, `receipts`, `deposits` and `depositAccounts`.

### UC-POS-001: List cash sessions

**Goal:** The treasurer, the accountant or the auditor finds the company's sessions and their differences; a cashier finds their own.

**Description:** Returns the sessions, newest opening first, with filters by branch, cashier, status and opening date, each with its float, expected cash, count and difference (BR-POS-001). The screen "Caja" (`/ventas/caja`) shows the table and "Abrir caja" for a user with `cash.operate`. A user with `cash.operate` and no `cash.read` sees their own sessions only (A2). The counter reads the user's open sessions with `mine=true&status=ABIERTA`.

| Field | Value |
|---|---|
| Primary Actor | Cash reader |
| Trigger | Opens Ventas › Caja; filters; or the counter reads the user's open sessions |

**Preconditions:** Permission `cash.read`, or `cash.operate` for one's own sessions.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-001, BR-APR-005

**Prototype:** POS38 "Turnos recientes" (`renderSales38Html` L10995). Deliberate differences: the parity table "Ventas del día".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Caja" |
| 2 | Web | Sends `GET /api/v1/cash-sessions` |
| 3 | System | Checks the session holds `cash.read` or `cash.operate` (E1); validates the parameters; reads the tenant's sessions under RLS with the filters (only the caller's own without `cash.read`, A2), ordered, one page plus one row, with the branches and the cashiers' names; for each open session of the page its figures computed now, for each closed one its frozen figures, and the close entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table: Número, Sucursal, Cajero, Apertura, Estado ("Abierta", "Cerrada"), Fondo, Esperado, Contado, Diferencia (a shortage in the error tone, an overage in the warning tone, "Cuadra" at 0), Cierre. A row opens the session's page; "Abrir caja" shows for `cash.operate` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds neither `cash.read` nor `cash.operate`. Answers `403` with `params.permission` = `cash.read` |
| 2 | Web | The menu entry is hidden for a user with neither |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400 QUERY_PARAM_INVALID` with `params.param` for: an unknown parameter; a `status` outside its values; a `branchId` or `cashierId` that is not a UUID; a `from` or `to` that is not a date, or `from` after `to`; `mine` that is not `true` or `false`. A sort field outside the whitelist answers `400 SORT_FIELD_INVALID`, a `size` above 200 `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `branchId`, `cashierId`, `status` (repeatable), `from` and `to` (the opening date, inclusive), `mine` (`true`: the caller's own); they are kept in the URL |
| 2 | System | Keeps the sessions matching all of them; an id of another tenant matches nothing |

**A2: A cashier without `cash.read`** (at Step 3) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds `cash.operate` and not `cash.read`: the list holds only the sessions the caller opened, whatever the filters say (`cashierId` of another person matches nothing) |
| 2 | Web | The page reads "Mis sesiones de caja" and hides the "Cajero" filter |

#### API Endpoint

`GET /api/v1/cash-sessions`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Access: `@AuthenticatedOnly`, decided by the service ("Who sees a session").

- **Filter whitelist:** `branchId`, `cashierId`, `status` (repeatable: `ABIERTA`, `CERRADA`), `from` and `to` (opening date; no default), `mine` (`true` or `false`).
- **Sortable fields:** `openedAt`, `number`; default `-openedAt` (opened at descending, then number descending, then `id`).
- **Indexes:** `openedAt` and the date range by `cash_session_opened_idx`, `number` by `cash_session_number_key`, `cashierId` and `mine` (and A2) by `cash_session_cashier_idx`, `branchId` by `cash_session_branch_idx`. An open row's figures come from `sale_cash_session_idx`, `receipt_cash_session_idx` and `cash_deposit_session_idx` (a page holds a few open sessions, each of one shift).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193f0a0-2b00-7a10-8c01-00000000ca01", "number": "CAJ-2026-000014", "status": "CERRADA",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "cashier": { "id": "…", "name": "Cajera Demo" },
               "openedAt": "2026-11-26T14:02:00Z", "openingDate": "2026-11-26", "openingFloat": 50000,
               "cashSales": 1250000, "cashReceipts": 300000, "cardSales": 420000, "deposits": 1000000, "expectedCash": 600000,
               "pendingCertification": 0, "countedCash": 595000, "difference": -5000, "closeNotes": "Billete de Q50 faltante",
               "closedAt": "2026-11-27T01:10:00Z", "closeDate": "2026-11-26", "closedBy": { "id": "…", "name": "Cajera Demo" },
               "closeCostCenter": null, "closeBusinessLine": null, "closeProject": null,
               "closeEntry": { "id": "…", "number": "EG-2026-000031", "status": "POSTED" },
               "version": 2, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-001-01 | List on screen | In the first demo company, a session the spec opens and closes as the seeded cashier (`CAJERO`) | The treasurer opens "Caja" | The row with its number, branch, cashier, float, expected, counted and difference | A row opens the session's page; the auditor sees the list and no "Abrir caja" | e2e |
| TC-POS-001-02 | Body and default order | Three sessions: two opened at the same instant (numbers 000002 and 000003), one earlier; one of them open with a cash sale | `GET /cash-sessions` as the treasurer | `200`; 000003, 000002, then the earlier one | Every field of the shape; the open one's `expectedCash` computed now and its `countedCash` `null`; a closed one's frozen figures and `closeEntry`; `page.hasNext` false and no `total` | api |
| TC-POS-001-03 | Sort and invalid sort | Sessions of different numbers and times | `sort=number`; `sort=-number`; `sort=openedAt`; `sort=difference` | Numbers ascending, descending; times ascending with the id as tie break; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-POS-001-04 | Filters | Sessions of two branches and two cashiers, open and closed, on three dates | `branchId`; `cashierId`; `status=ABIERTA`; `status=ABIERTA&status=CERRADA`; `from`/`to`; `mine=true`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-POS-001-05 | Invalid parameters | none | `status=X`; `branchId=abc`; `from=2026-13-01`; `from` after `to`; `mine=si`; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-POS-001-06 | A cashier sees their own (A2) | Sessions of cashiers C1 and C2 (`CAJERO`, no `cash.read`) | `GET` as C1; with `cashierId` of C2; as the accountant (`cash.read` and `cash.operate`) | C1's sessions only; none; every session | C2's numbers never in C1's answers | api |
| TC-POS-001-07 | Tenant isolation and no permission | Sessions in tenants A and B; a user with neither code (`COM_GER`) | `GET` as a treasurer of B; with A's branch as `branchId`; as the user with neither | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `cash.read` | A's numbers do not show | api |

### UC-POS-002: See a cash session

**Goal:** The cashier, or who reads the money, sees everything a session counted, what it deposited and how it closed.

**Description:** Returns the session with its cash sales, card sales, cash receipts and deposits, its expected cash (computed now while open, frozen once closed) and its close. The page (`/ventas/caja/{id}`) shows the header (Número, Sucursal, Cajero, Apertura, Estado, and the close's time and who), the figures (Fondo inicial, Ventas en efectivo, Cobros en efectivo, Depósitos (−), Efectivo esperado; Ventas con tarjeta apart, "no forman parte del efectivo"; once closed Efectivo contado, Diferencia with "Faltante" or "Sobrante", Observaciones and the entry's number as a link for `journal.read`), and the tables: Ventas (Número, Hora, Cliente, Forma "Efectivo" or "Tarjeta", Total, Efectivo recibido, Estado FEL; each a link to UC-SAL-002), Cobros en efectivo (Número, Hora, Cliente, Monto, Estado; each a link to UC-SAL-008), Depósitos (Fecha, Cuenta bancaria, Boleta, Monto, Estado "Pendiente de conciliación", Partida). On each deposit of an open session, "Anular depósito" (UC-POS-006) for a user holding `cash.read` and `cash.operate`, disabled for its author. For the session's cashier while it is open: "Registrar depósito" (UC-POS-004) and "Cerrar caja / arqueo" (UC-POS-005), the latter disabled with "Hay {n} venta(s) pendientes de certificar." while `pendingCertification` is above 0.

| Field | Value |
|---|---|
| Primary Actor | Cash reader |
| Trigger | Opens a session from "Caja", from the counter's header, or from its entries (UC-JRN-003) |

**Preconditions:** Permission `cash.read`, or `cash.operate` for one's own session.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-001, BR-POS-002, BR-POS-004, BR-POS-005, BR-APR-005

**Prototype:** POS38 "Liquidación de caja" (`renderCash38Html` L10991) and the classic tiles (L1976-2013). Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a session |
| 2 | Web | Sends `GET /api/v1/cash-sessions/{id}` |
| 3 | System | Checks the session holds `cash.read`, or `cash.operate` and the session is its own (E1, E2); reads the session under RLS with its branch, the names of its cashier and closer, its sales through `sale_cash_session_idx` (with their receivers' names), its receipts through `receipt_cash_session_idx` (with their customers), its deposits with their bank accounts, the entries' numbers (`Postings.states`), and while open its figures computed now; for the session's own cashier while open, the bank accounts a deposit may name (`BankAccounts.find`: active, GTQ) |
| 4 | System | Answers `200` with the session's shape plus `sales`, `receipts`, `deposits`, `depositAccounts`, and `ETag` |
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
| 1 | System | Each listed document carries `voidedAfterClose`: true when it was annulled after the session's `closedAt` |
| 2 | Web | It shows "Anulada después del cierre"; the frozen figures still count it, and the note says its refund was paid outside the drawer |

**A4: The bank account of a deposit** (at Step 3) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit names its bank account (`bankAccount`) for a session holding `bank.read` and for the session's own cashier, who chose it; to anyone else the key is absent and the web shows "Banco", as a sale's `receivedIn.bankAccount` (TC-SAL-002-05) |

#### API Endpoint

`GET /api/v1/cash-sessions/{id}`: synchronous. Access: `@AuthenticatedOnly`, decided by the service. Answers the session's shape plus:

- `sales`: `[{ id, number, createdAt, receiverName, receivedIn (CASH, CARD), total, cashTendered, status, felStatus, voidedAt, voidedAfterClose }]`, every sale the session counts, in `createdAt` order (a shift holds a few hundred at most).
- `receipts`: `[{ id, number, createdAt, customer: { id, code, legalName }, amount, status, voidedAt, voidedAfterClose }]` in `createdAt` order; `null` when the caller does not hold `receipt.read` (the pattern of UC-SAL-002's `receipts`), `[]` when there are none. The figure `cashReceipts` is in every answer.
- `deposits`: `[{ id, version, depositDate, bankAccount: { id, name, bankName }, amount, slipReference, status, entry: { id, number, status }, reversal: { id, number } or null, voidReason, voidedAt, voidedBy, createdAt, createdBy }]` in `createdAt` order, a voided one included (`ANULADO`, not counted); `bankAccount` per A4; `version` is the `If-Match` of UC-POS-006.
- `depositAccounts`: `[{ id, name, bankName }]`, the company's active bank accounts in GTQ in name order, only when the caller is the session's cashier and it is `ABIERTA` (the list UC-POS-004 accepts); `null` otherwise. No account number, ledger account or balance.

`ETag` is the version (a sale, a receipt or a deposit does not change it; the close does).

**Sample Response** `200`, `ETag: "1"`, the lists only

```json
{ "sales": [ { "id": "…", "number": "VTA-2026-000210", "createdAt": "2026-11-26T15:10:00Z", "receiverName": "Consumidor Final",
               "receivedIn": "CASH", "total": 8500, "cashTendered": 10000, "status": "EMITIDA", "felStatus": "CERTIFICADO",
               "voidedAt": null, "voidedAfterClose": false } ],
  "receipts": [ { "id": "…", "number": "REC-2026-000041", "createdAt": "2026-11-26T16:00:00Z",
                  "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A." },
                  "amount": 300000, "status": "CONTABILIZADO", "voidedAt": null, "voidedAfterClose": false } ],
  "deposits": [ { "id": "…", "depositDate": "2026-11-26", "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial" },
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
| TC-POS-002-04 | Bank accounts and receipts by permission (A4) | A session with a deposit and a cash receipt; its cashier (`CAJERO`: `receipt.read`, no `bank.read`), the treasurer (`bank.read`, `receipt.read`), the accountant (`cash.read`, `receipt.read`, no `bank.read`) | `GET` as each | `200` each | The cashier and the treasurer get `deposits[0].bankAccount`; the accountant's has no `bankAccount` key; `receipts` listed for the three; a `VENTAS_AUX` cashier's own session answers `receipts` `null` and `cashReceipts` a figure | api |
| TC-POS-002-05 | Voided documents (A1, A3) | An open session with two cash sales; one voided by the finance manager while it is open; then the session closed; then the other voided | `GET` after each step | `200` | While open the first is `ANULADA` and out of `cashSales`; after the close the frozen `cashSales` is the second's total; after its void it is still frozen and the second has `voidedAfterClose` true | api |
| TC-POS-002-06 | Not found, tenant isolation, no permission | A session of tenant A; a user with neither code | `GET` it as a treasurer of B; a random id; `abc`; as the user with neither | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `cash.read` | | api |
| TC-POS-002-07 | The sale and the receipt name their session (UC-SAL-002, UC-SAL-008) | A cash sale and a cash receipt counted in a session; a sale on a bank account | `GET /sales/{id}` and `GET /receipts/{id}` of each | `200` | The counted ones carry `cashSession` `{ id, number }`; the bank sale `cashSession` `null`; a card sale `receivedIn` `{ kind: "CARD" }`; a cash sale with `cashTendered` 10000 answers `change` 1500 for a total of 8500 | api |

### UC-POS-003: Open a cash session

**Goal:** The cashier starts selling and collecting cash at a branch, with the float in the drawer.

**Description:** Opens a session at an active branch of the company with an opening float of 0 or more, 0 by default (c-10 (a)), numbered with the next `CAJ` of the year (BR-NUM-002). A person has at most one open session per branch (BR-POS-001); a second branch may have its own. Opening posts nothing: the float is cash the company already holds on the cash account (BR-POS-001). From then on the person's cash sales in Caja and card sales at that branch, and their cash receipts there, need and use this session (BR-POS-004; UC-SAL-003 E18, UC-SAL-009 E12).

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

**Preconditions:** Permission `cash.operate`; `dimension.read` for the branch picker. No open session of the person at that branch.

**Postconditions (Success):** A session `ABIERTA` with its number, branch, cashier, opening date and time, and float. An `audit_event` `cash_session.open` (INFO) with the number, the branch's code and the float.

**Rules:** BR-POS-001, BR-POS-004, BR-NUM-002, BR-APR-005

**Prototype:** POS38 `cashOpen38` L10990; classic `abrirCaja` L1191-1200 with its screen L1976-2018. Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Lock order:** the branch `FOR SHARE` → the `CAJ` counter → the insert ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Abrir caja". The dialog "Apertura de caja" shows Sucursal (active branches; the branches where the user already has an open session are left out; proposed: the branch of the user's last session) and "Fondo inicial de efectivo (Q)" (0.00), and says that the float must be in the drawer and that the sales and cash receipts of the user at that branch will count in the session. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions` with `{ branchId, openingFloat }` and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, unknown fields refused) |
| 4 | System | In one transaction: reads the branch `FOR SHARE` (an active branch of the company, E4); checks the user has no open session at the branch (E3); takes the next `CAJ` number of today's year in Guatemala; inserts the session `ABIERTA` with the opening date (today in Guatemala) and time (the clock); inserts the `audit_event` `cash_session.open`; stores the answer for the key. Commits |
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
| 1 | System | Every field error in one answer: `REQUIRED` on `branchId`; `INVALID_FORMAT` on a UUID or a non-integer float; `OUT_OF_RANGE` on `openingFloat` below 0 (`params.min` 0) or above 100 000 000 (`params.max`); `UNKNOWN_FIELD` on `number`, `status`, `cashierId`, `openedAt` or an unknown field. A missing `openingFloat` is 0 |
| 2 | Web | "El fondo no puede ser negativo." under the field |

**E3: Already open** (at Step 4) `POS_SESSION_ALREADY_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user has an open session at the branch, also when two openings run at once (the unique open index refuses the second). Answers `409` with `params.session` (its number) and `params.sessionId`; nothing is saved and no number is kept |
| 2 | Web | "Ya tiene la caja {CAJ} abierta en esta sucursal." with a link to it |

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
| 1 | System | A change of the branch or the `CAJ` counter held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: Another branch** (at Step 4) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user has an open session at another branch: the new one opens; each counts what the user does at its own branch |

**A2: Another cashier at the same branch** (at Step 4) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another person has an open session at the branch: the new one opens; each person's documents go to their own session (a drawer per cashier) |

#### API Endpoint

`POST /api/v1/cash-sessions`: synchronous. **`Idempotency-Key` required** (a create that takes a number). Body: `branchId`; `openingFloat` (cents, optional, default 0).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "openingFloat": 50000 }
```

**Sample Response** `201`, `Location: /api/v1/cash-sessions/{id}`, `ETag: "1"`: the session `CAJ-2026-000015`, `ABIERTA`, `openingFloat` 50000, every figure 0 but `expectedCash` 50000, the close's fields `null`, `sales`, `receipts` and `deposits` `[]` (`receipts` `null` without `receipt.read`), `depositAccounts` the active GTQ bank accounts.

**Error codes:** `VALIDATION_FAILED` (400), `POS_SESSION_ALREADY_OPEN` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-003-01 | Open on screen | The seeded cashier of the first demo company, no open session | "Punto de venta"; "Abrir caja"; a branch, float 500.00; confirm | The notice with the CAJ number; the counter's header shows the session and "Efectivo esperado Q500.00" | In `finally` the cashier closes it with the count 500.00 (no difference) | e2e |
| TC-POS-003-02 | Open, number and audit | A new company; the cashier | `{ branchId, openingFloat: 50000 }`; then, with no float, at a second branch | `201` twice, `Location`, `ETag: "1"` | `CAJ-<year>-000001` and `-000002`; `ABIERTA`; `openingFloat` 50000, then 0; `cashier` the caller; `openingDate` today in Guatemala; one `audit_event` `cash_session.open` INFO each with `number`, `branch` and `openingFloat` in `after`; no journal entry | api |
| TC-POS-003-03 | One open per cashier and branch (E3, A1, A2) | Cashier C1 with an open session at branch B1; cashier C2 | C1 opens at B1; C1 at B2; C2 at B1; two openings of C2 at B2 at once | `409 POS_SESSION_ALREADY_OPEN` with `session` and `sessionId`; `201`; `201`; one `201` and one `409` | The refused ones keep no `CAJ` number (the next opening takes the following one) | api |
| TC-POS-003-04 | Invalid body and branch | An inactive branch | No `branchId`; `openingFloat` −1; 100 000 001; `"abc"`; `"status": "CERRADA"`; an unknown field; a random branch id; the inactive branch | `400 VALIDATION_FAILED` for each | `REQUIRED`, `OUT_OF_RANGE` (`min` 0, `max`), `INVALID_FORMAT`, `UNKNOWN_FIELD` twice, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`; nothing saved | api |
| TC-POS-003-05 | Cash in Caja needs the author's open session (UC-SAL-003 E18, UC-SAL-009 E12, BR-POS-004) | The accountant (`sale.create`, `receipt.create`, `cash.operate`) with no session; a certified credit sale of a customer; a cashier's open session at branch B1 | As the accountant: a cash sale "Caja" at B1; a card sale at B1; a cash sale on a bank account (with `bank.read` granted by the test); a credit sale; a cash receipt at B1; a receipt by transfer. Then the accountant opens at B2 and sells cash at B1; opens at B1, sells cash, closes, sells cash again | `409 POS_SESSION_REQUIRED` with `params.branch` twice; `201` twice; `409 POS_SESSION_REQUIRED`; `201`; `409 POS_SESSION_REQUIRED` at B1 (the B2 session does not count, nor the cashier's); then `201`, then `409 POS_SESSION_REQUIRED` after the close | Each refusal saves nothing and takes no `VTA`, `REC` or entry number; the accepted cash sale names the accountant's session; as the owner role, a cash sale inserted with no session, with another cashier's session, with a session of another branch or with a closed one is refused | api |
| TC-POS-003-06 | A card sale (UC-SAL-003 A11, BR-POS-003) | An open session; the `CARD_RECEIVABLES` role on `112010103` | A `CONTADO` sale with `receivedIn` `{ kind: "CARD" }` | `201` | The sale entry's debit on `112010103`; `receivedIn.kind` `CARD`; `cashSession` set; the session's `cardSales` raised and `expectedCash` unchanged; `customer_balance` unchanged | api |
| TC-POS-003-07 | The card role is missing (UC-SAL-003 E10) | An open session; the `CARD_RECEIVABLES` role with no account | A card sale | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CARD_RECEIVABLES` | Nothing saved, no number taken | api |
| TC-POS-003-08 | Cash tendered and change (UC-SAL-003 E2) | An open session | A cash sale of 8 500 with `cashTendered` 10000; with 8500; with 8499; `cashTendered` on a card sale; on a credit sale | `201` twice (`change` 1500, then 0); `400` with `OUT_OF_RANGE` on `cashTendered` and `params.min` 8500; `NOT_ALLOWED_VALUE` on `cashTendered` twice | The tendered amount stored; the entry's debit is the total, not the tendered amount | api |
| TC-POS-003-09 | A cash receipt names its branch (UC-SAL-009) | The accountant with an open session at B1; a certified credit sale | `EFECTIVO` without `branchId`; with B1; `TRANSFERENCIA` with `branchId`; `EFECTIVO` with an inactive branch | `400 REQUIRED` on `branchId`; `201`; `400 NOT_ALLOWED_VALUE` on `branchId`; `400 REFERENCE_INACTIVE` | The `201` names the session (`cashSession`) and raises its `cashReceipts`; the receipt's entry unchanged (line 1 the cash account with no dimension, BR-SAL-019) | api |
| TC-POS-003-10 | A counter sale on screen | The seeded cashier with an open session; a product with stock | "Punto de venta"; add the product twice (one line, quantity 2); "Cobrar"; "Efectivo", 100.00 received; "Emitir factura"; then a second ticket paid by "Tarjeta" | The notice with the VTA number and the change; the header's "Efectivo esperado" raised by the first sale only | "Transferencia" not offered to the cashier (no `bank.read`); in `finally` the finance manager voids both and the session is closed | e2e |
| TC-POS-003-11 | The counter refuses without a session and below the total | The seeded cashier with no open session; then with one | Open "Punto de venta"; then a ticket with "Efectivo recibido" below the total | "Abrir caja" and no ticket; then "Emitir factura" disabled with the message of the cash received | | e2e |
| TC-POS-003-12 | The two new system roles (UC-COA-006, UC-COA-007) | A new company; the administrator | `GET /system-accounts`; `PUT CASH_DIFFERENCE` a company sub-account (UC-COA-005); `PUT CARD_RECEIVABLES` `112010103` | `200` with thirteen roles in the catalogue's order (`CASH_DIFFERENCE` and `CARD_RECEIVABLES` after `COST_OF_SALES`, before `ISR_WITHHELD`), both `account` `null`; `200` twice | `system_account.update` events; `PUT CASH_DIFFERENCE` with a bank account's ledger account is `422 COA_ACCOUNT_HELD` (BR-TRE-007) | api |
| TC-POS-003-13 | Idempotent replay, tenant isolation, no permission | A branch of tenant A; the auditor (`cash.read` only) | The same key and body twice; the same key with another body; no key; as a user of B naming A's branch; as the auditor | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key`; `400 REFERENCE_NOT_FOUND` on `branchId`; `403 AUTH_FORBIDDEN` with `cash.operate` | One session and one number | api |

### UC-POS-004: Deposit cash to a bank account

**Goal:** The cashier takes cash out of the drawer to the bank, and the books show it in the bank at once.

**Description:** Records a deposit from the cashier's open session into one of the company's active bank accounts in GTQ, from the list the server gives the session's cashier (BR-POS-002), for 1 cent up to the session's expected cash, with the deposit slip's reference. In one transaction it posts its entry `IN` through `ledger.api.Postings` (debit the bank account's ledger account, credit the `CASH` role's account, both with the session's branch), marks the bank account as having movements (BR-TRE-008), and lowers the session's expected cash. The deposit stays `PENDIENTE_CONCILIACION` until the bank reconciliation (increment 10). It is not a bank movement (BR-TRE-004): it is not listed among them, and shows in the bank account's balance and general ledger.

**Why no `bank.read`** (the user asked to decide): of the profiles holding `cash.operate`, only `ADMIN` holds `bank.read` (`CAJERO`, `VENTAS_AUX` and `CONTADOR` do not), so requiring it would leave every cashier unable to deposit. Instead the server limits the choice: `depositAccounts` (UC-POS-002) lists the active GTQ bank accounts by name and bank only, to the session's own cashier while it is open, and the deposit accepts only one of them. The decisions of 2026-11-25 stand: a cash sale or a receipt naming a bank account still needs `bank.read` (UC-SAL-003 E17, UC-SAL-009 E4), and every answer names a bank account only to `bank.read` (TC-SAL-002-05, M1) or, for a deposit, to the cashier who chose it (UC-POS-002 A4).

**A mistaken deposit** (the user's decision, 2026-11-26): while the session is open another person who reads every session voids it (UC-POS-006) and the cashier records it again; after the close it waits for the bank reconciliation (increment 10). Its entry is never voided from the journal (BR-JRN-014, UC-JRN-004 E10). **The only route for cash to the bank** (the user's decision, 2026-11-26): a bank movement may no longer post against the cash account (BR-TRE-005 as revised; UC-TRE-007 E4, TC-POS-004-11); cash left in the safe after a close is deposited from the next session, whose expected cash holds it as part of the float.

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

**Rules:** BR-POS-001, BR-POS-002, BR-TRE-002, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005

**Prototype:** POS38 `deposit38` L10993. Deliberate differences: the parity table "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → the bank account (`markUsed` on its first movement, else `FOR SHARE`) → `Postings.post` (the `IN` counter) ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Registrar depósito". The dialog shows "Efectivo esperado en caja" and asks Cuenta bancaria (`depositAccounts`), Monto del depósito (Q), Número de boleta; it says the deposit posts at once to the bank account and stays pending bank reconciliation. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits` with `{ bankAccountId, amount, slipReference }` and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, the reference's characters, unknown fields refused) |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` by its id; checks it is the caller's (E4) and `ABIERTA` (E5); computes its expected cash and checks the amount is not above it (E3) |
| 5 | System | Reads the bank account (`BankAccounts.find`): the company's, active, in GTQ (E6); on its first movement `markUsed(id, ledgerAccountId)`, else read again `FOR SHARE` and checked active and on the same ledger account (BR-TRE-008). Reads the `CASH` role's account (E7) |
| 6 | System | Posts the entry through `Postings.post` with UC-JRN-001's checks (BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001): dated today in Guatemala; `reference` the slip reference; `concept` "Depósito de caja {CAJ} · {nombre de la cuenta bancaria}", cut at 200; line 1 the debit of the amount on the bank account's ledger account (description "Boleta {referencia}"), line 2 the credit on the cash account (description "Efectivo de caja {CAJ}"), both with the session's branch and no other dimension (BR-DIM-002) |
| 7 | System | Inserts the deposit with its entry and accounts; inserts the `audit_event` `cash_deposit.record`; stores the answer for the key. Commits |
| 8 | System | Answers `201` with the session (UC-POS-002's shape, its `deposits` holding the new one), `Location: /api/v1/cash-sessions/{id}` and `ETag` |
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

**E3: Above the expected cash** (at Step 4) `POS_DEPOSIT_ABOVE_EXPECTED` (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The amount is above the session's expected cash computed under its lock (also when a void lowered it since the page was read). Answers `422` with `params.expected` and `params.amount` (cents) |
| 2 | Web | Shows the expected cash now, formatted, and keeps the dialog |

**E4: Not the cashier's session** (at Step 4) `POS_SESSION_NOT_OWN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session was opened by another person. For a caller holding `cash.read`, who can see it, answers `403` with `params.cashier` (the cashier's name); for a caller without `cash.read`, `404 RESOURCE_NOT_FOUND`, as UC-POS-002 E2 |
| 2 | Web | The page shows no "Registrar depósito" to anyone but its cashier |

**E5: The session is closed** (at Step 4) `POS_SESSION_NOT_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `CERRADA` (also when the cashier closed it in another tab). Answers `409` with `params.status`; nothing changes |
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
| 1 | System | The ledger's answer, unchanged: no period for today (`409`); the period closed (`409`, `year`, `month`); the bank's ledger account or the cash account inactive (`422`, its code); an account that requires a cost centre, business line or project the deposit does not carry (`422`, `line` 1 the bank account, 2 the cash account) |
| 2 | Web | Shows the ledger's message for the code |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5. A replay answers the stored `201`: no second deposit, entry or number |

**E10: Waited too long for a lock** (at Steps 4 to 7) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale, receipt or void of the session, a writer of the bank account, the `IN` counter or a close of the period held past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: The whole expected cash** (at Step 4) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An amount equal to the expected cash leaves it at 0; a later sale raises it again |

**A2: A bank account with movements already** (at Step 5) (BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The account is read `FOR SHARE` and checked active and on the same ledger account; `has_movements` stays set |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits`: synchronous. **`Idempotency-Key` required** (it posts to a bank account: `API_CONVENTIONS.md`, section 8). **No `If-Match`:** it creates a deposit and writes nothing of the session; its check runs under the session's lock, as a receipt's does under its sales'. Body: `bankAccountId`, `amount` (cents), `slipReference` (1 to 30). Answers `201` with the session and `Location` the session's URL (a deposit has no page of its own).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "bankAccountId": "0193c3b0-2b00-7a10-8c01-0000000000b1", "amount": 1000000, "slipReference": "BOL-778812" }
```

**Sample Response** `201`, `Location: /api/v1/cash-sessions/{id}`, `ETag: "1"`: the session with `deposits` 1000000 more and `expectedCash` 1000000 less, its `deposits` list holding the new one with `entry` `{ "number": "IN-2026-000052", "status": "POSTED" }`. The entry: line 1 debits `111020101` 1000000, line 2 credits `111010101` 1000000, both with the session's branch.

**Error codes:** `VALIDATION_FAILED` (400), `POS_DEPOSIT_ABOVE_EXPECTED` (422), `POS_SESSION_NOT_OWN` (403), `POS_SESSION_NOT_OPEN` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-004-01 | Deposit on screen | The seeded cashier with an open session holding a cash sale; a seeded active bank account | "Registrar depósito"; the account, an amount below the expected cash, a slip number unique to the run; confirm | The notice with the IN number; the deposit listed "Pendiente de conciliación"; "Efectivo esperado" lower | In `finally` the session is closed with the count of the rest | e2e |
| TC-POS-004-02 | The deposit posts and marks the bank account (UC-TRE-004 E6) | An open session with expected 500 000; a bank account in GTQ with no movements | `amount` 300000 | `201` | The entry `IN-<year>-…` `POSTED`, origin `SALES`, `document` `{ CASH_DEPOSIT, id, MAIN }`, `reference` the slip, dated today: line 1 debit 300000 on the bank's ledger account, line 2 credit on the `CASH` role's account, both with the branch; `expectedCash` 200000; the bank account's `hasMovements` true and UC-TRE-004 then refuses a change of its ledger account; UC-TRE-005 lists no bank movement for it; `audit_event` `cash_deposit.record` INFO with the fields of the postconditions | api |
| TC-POS-004-03 | Above the expected cash (E3, A1) | An open session with expected 100 000 | 100 001; 100 000; then 1; two deposits of 60 000 at once on a new session of expected 100 000 | `422 POS_DEPOSIT_ABOVE_EXPECTED` with `expected` 100000 and `amount` 100001; `201` (expected 0); `422` with `expected` 0; one `201` and one `422` with `expected` 40000 | The refused ones saved nothing and took no `IN` number | api |
| TC-POS-004-04 | Not the cashier's, closed (E4, E5) | Cashier C1's open session; C2 (`CAJERO`); the accountant (`cash.read`, `cash.operate`); a closed session of C1 | A deposit on C1's session as C2; as the accountant; on the closed one as C1 | `404 RESOURCE_NOT_FOUND`; `403 POS_SESSION_NOT_OWN` with `cashier`; `409 POS_SESSION_NOT_OPEN` with `status` `CERRADA` | Nothing saved | api |
| TC-POS-004-05 | Body and bank account (E2, E6) | An inactive bank account | No `bankAccountId`, `amount` or `slipReference`; `amount` 0; `slipReference` with `#`; of 31; `"depositDate": …`; a random bank account; the inactive one | `400 VALIDATION_FAILED` for each | The field codes of E2 and E6 on their fields; every error of a body in one answer | api |
| TC-POS-004-06 | The posting is refused (E7, E8) | The `CASH` role with no account; then named; today's period closed; then open; the bank's ledger account set to require a cost centre | A deposit each time | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH`; `409 JRN_PERIOD_CLOSED`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 1 | No deposit, number or `hasMovements` by a refusal | api |
| TC-POS-004-07 | Idempotent replay and audit | An open session | The same key and body twice; the same key with another body; no key | The stored `201` twice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One deposit, one entry, one `IN` number, one `cash_deposit.record` | api |
| TC-POS-004-08 | Tenant isolation and no permission | A session and a bank account of tenant A; the treasurer (`cash.read`, no `cash.operate`) | A deposit on A's session as a cashier of B; on B's own session naming A's bank account; as the treasurer on a session of A | `404 RESOURCE_NOT_FOUND`; `400` with `REFERENCE_NOT_FOUND` on `bankAccountId`; `403 AUTH_FORBIDDEN` with `cash.operate` | Nothing saved in either tenant | api |
| TC-POS-004-09 | The database keeps the deposit and its entry | A deposit of a session | As the owner role, each refused at commit or at once: a deposit above the expected cash; on a closed session; by another user than the cashier; its amount, account or reference changed; a delete; an entry whose debit is another account, whose credit is not the cash role's account, or of another amount, type or date; the entry voided alone by SQL; an entry inserted naming the deposit; a deposit whose bank account has `has_movements` false | The database refuses each | The guards and the deferred checks name the failure | api |
| TC-POS-004-11 | A bank movement may not use the cash account (UC-TRE-007 E4, BR-TRE-005 as revised 2026-11-26) | The `CASH` role on `111010101`; an active bank account; the treasurer | A `DEPOSITO` against `111010101`; a `NOTA_DEBITO_BANCARIA` against it; a `DEPOSITO` against "Depósitos en tránsito" | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` twice; `201` | Nothing saved by the refusals; as the owner role the movement's counterpart check refuses the cash account too; the session's deposit (TC-POS-004-02) is the route | api |
| TC-POS-004-10 | The journal does not void it (UC-JRN-003, UC-JRN-004) | A deposit's entry | `GET /journal-entries/{its entry}`; `POST /journal-entries/{it}/void` with `journal.void` | `200` with `document` `{ CASH_DEPOSIT, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `CASH_DEPOSIT` | The entry and the deposit unchanged | api |

### UC-POS-005: Close a cash session

**Goal:** The cashier counts the drawer and closes the session; any shortage or overage is in the books at once.

**Description:** The cashier of an open session sends the cash counted (arqueo) and the expected cash the screen showed (BR-POS-006). In one transaction, under the session's lock: the expected cash is computed and must equal what the screen showed (E3); no counted sale may still be pending certification (E5); the session's float, cash sales, cash receipts, card sales, deposits, expected cash, count and difference (counted − expected) are frozen; a non-zero difference needs a note and posts one entry through `ledger.api.Postings`: a shortage (faltante) `EG`, crediting the `CASH` role's account and debiting the `CASH_DIFFERENCE` role's; an overage (sobrante) `IN`, debiting cash and crediting the difference account, both lines with the session's branch and the dimensions the close names. So the ledger's cash moves as the drawer did. After the close the session's figures never change: a counted document voided later is reversed outside it (BR-POS-005).

**Why the hold while a sale is pending certification:** a counted cash sale still `PENDIENTE` may be rejected (BR-SAL-011, BR-SAL-013). Rejected after the close, its reversal would lower the ledger's cash while the cash stays in the counted drawer, and the corrected invoice issued in the next session would count the same cash again as a false shortage. Rejected before the close, it drops out of the expected cash and the drawer still holds the money for the corrected sale. Held, as a period's close is held by such sales (BR-PER-005). The certifier usually answers within the request; the worker settles the rest.

**Open question for the accountant:** see "Module Overview".

| Field | Value |
|---|---|
| Primary Actor | Cashier |
| Trigger | "Cerrar caja / arqueo" on the session's page or the counter; counts; confirms |

**Preconditions:** Permission `cash.operate`. The caller's own open session, with no counted sale pending certification. For a non-zero difference: the `CASH` and `CASH_DIFFERENCE` roles name accounts, and an open period for today.

**Postconditions (Success):**

- The session `CERRADA` with its frozen figures, `counted_cash`, `difference`, `close_notes`, `closed_at`, `closed_by`, `close_date`, the close's dimensions, and `version` one higher.
- With a difference: its entry `POSTED` (type `EG` or `IN`, origin `SALES`, document `CASH_SESSION`, purpose `MAIN`, the next number of its type for the year, `reference` the CAJ number, dated today).
- An `audit_event` `cash_session.close`, CRITICAL with a difference and INFO without (BR-AUD-002), with the number, the float, the four totals, the expected and counted cash, the difference, the notes and the entry's number; the ledger's `journal_entry.post`.
- No more document can be counted in the session (BR-POS-004).

**Rules:** BR-POS-001, BR-POS-005, BR-POS-006, BR-SAL-011, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-AUD-002, BR-APR-005

**Prototype:** POS38 `closeCash38` L10994; classic `cerrarCaja` L1218-1228 with `hacerCerrarCaja` L2019-2030. Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → its documents read → with a difference, `Postings.post` (the `EG` or `IN` counter) ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cerrar caja / arqueo". The dialog shows "Efectivo esperado", "Tarjetas · Depósitos" for reference, and asks "Conteo físico de efectivo (Q)"; as the user types it shows the difference ("Cuadra", "Faltante de Q…", "Sobrante de Q…") and, with a difference, "Observaciones" (required) and Centro de costo, Línea de negocio and Proyecto (each proposed from the `CASH_DIFFERENCE` account's default, UC-COA-004, for who may read the chart, and required where that account requires it). It says a difference posts at once to "Diferencias de caja" and is logged as critical, and the session cannot be reopened. Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/close` with `{ countedCash, expectedCash, notes, costCenterId, businessLineId, projectId }`, `If-Match: "<version>"` and an `Idempotency-Key` |
| 3 | System | Validates the body |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` by its id; checks it is the caller's (E4) and `ABIERTA` (E7), then the version (E8); reads its documents (every writer of a counted document holds the session `FOR SHARE`, so they are all committed or not); checks no counted sale is `PENDIENTE` (E5); computes its totals and expected cash and checks the expected cash equals the body's (E3); computes the difference; with a difference checks the notes (E2) |
| 5 | System | With a difference: reads the `CASH` and `CASH_DIFFERENCE` roles' accounts (E6) and the close's dimensions (active values of the company, E9); posts the entry through `Postings.post` with UC-JRN-001's checks: dated today in Guatemala; `reference` the CAJ number; `concept` "Faltante de caja {CAJ} · {cajero}" or "Sobrante de caja {CAJ} · {cajero}", cut at 200; line 1 the cash account (a credit for a shortage, a debit for an overage), line 2 the difference account on the other side, both for the absolute difference, with the session's branch and the close's dimensions, nothing filled in (BR-DIM-002) |
| 6 | System | Updates the session to `CERRADA` with the frozen figures, the count, the difference, the notes, who and when, the dimensions and the entry, raising its version; inserts the `audit_event` `cash_session.close`; stores the answer for the key. Commits |
| 7 | System | Answers `200` with the session (UC-POS-002's shape) and the new `ETag` |
| 8 | Web | Shows "Caja {CAJ} cerrada: cuadra." or "Caja {CAJ} cerrada con un faltante (sobrante) de Q…; se registró la partida {número}." and the session's page |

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
| 1 | System | As UC-POS-004 E4: `403` with `params.cashier` for a caller with `cash.read`, else `404` |

**E5: Sales pending certification** (at Step 4) `POS_SALES_PENDING_CERTIFICATION` (BR-POS-006, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale the session counts is still `PENDIENTE`. Answers `409` with `params.count` |
| 2 | Web | "Hay {n} venta(s) pendientes de certificar: la caja se podrá cerrar cuando el certificador responda." with the sales listed on the page |

**E6: A system account is missing** (at Step 5) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-POS-006, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With a difference, the `CASH` or the `CASH_DIFFERENCE` role names no account. Answers `422` with `params.role`. A close without a difference needs neither |
| 2 | Web | Says the system account "Diferencias de caja" (or "Caja") is missing and, for `account.update`, points to "Cuentas del sistema" (UC-COA-007); the cashier keeps the count and tries again once it is named |

**E7: Already closed** (at Step 4) `POS_SESSION_NOT_OPEN` (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session is `CERRADA`, also when two closes run at once and the other got there first. Answers `409` with `params.status` |

**E8: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the session's version while it is still `ABIERTA`: `412` with `params.current`. No `If-Match`: `428` |

**E9: The posting is refused** (at Step 5) `VALIDATION_FAILED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-DIM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close dimension that is not a value of the company (`400`, `REFERENCE_NOT_FOUND`) or is inactive (`REFERENCE_INACTIVE`); the ledger's answer, unchanged: no period for today (`409`); the period closed (`409`); an account inactive (`422`); an account that requires a dimension the close does not name (`422`, `line` 1 the cash account, 2 the difference account) |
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
| 1 | System | The count is above the expected cash: the entry is `IN`, debiting the cash account and crediting the difference account |

**A3: The expected cash is below zero** (at Step 4) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A counted document was voided after its cash was deposited: the expected cash is negative and the close runs the same way; the difference is the count less it (a refund paid from outside the drawer shows as an overage, and the note says so) |

**A4: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/close`: synchronous. **`If-Match` required** (an action). **`Idempotency-Key` required** (it may post an entry). Body: `countedCash` (cents), `expectedCash` (cents, what the screen showed), `notes` (optional, up to 500; required with a difference), `costCenterId`, `businessLineId`, `projectId` (optional; used only with a difference).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "countedCash": 595000, "expectedCash": 600000, "notes": "Billete de Q50 faltante" }
```

**Sample Response** `200`, `ETag: "2"`: the session `CERRADA` with `expectedCash` 600000, `countedCash` 595000, `difference` -5000, `closeNotes`, `closedAt`, `closedBy`, `closeEntry` `{ "number": "EG-2026-000031", "status": "POSTED" }`. The entry: line 1 credits `111010101` 5000, line 2 debits the `CASH_DIFFERENCE` account 5000, both with the session's branch.

**Error codes:** `VALIDATION_FAILED` (400), `POS_EXPECTED_CHANGED` (409), `POS_SALES_PENDING_CERTIFICATION` (409), `POS_SESSION_NOT_OWN` (403), `POS_SESSION_NOT_OPEN` (409), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-005-01 | Close with a shortage on screen | The seeded cashier's open session with a cash sale; the demo's `CASH_DIFFERENCE` named | "Cerrar caja / arqueo"; a count Q1.00 below the expected; "Observaciones"; confirm | The notice with the shortage and the entry's number; the page "Cerrada" with "Faltante de Q1.00" | No action on the closed session; the sale is voided in `finally` by the finance manager | e2e |
| TC-POS-005-02 | A balanced close (A1) | An open session: float 50 000, a cash sale 20 000, a deposit 30 000 | `countedCash` 40000, `expectedCash` 40000, no notes | `200`, `ETag: "2"` | `CERRADA`; the frozen `openingFloat`, `cashSales` 20000, `deposits` 30000, `expectedCash` 40000, `difference` 0; `closeEntry` `null`; `audit_event` `cash_session.close` INFO with the figures; no system account read (the `CASH_DIFFERENCE` role unnamed in this company) | api |
| TC-POS-005-03 | A shortage and an overage post (A2, BR-AUD-002) | Two open sessions of expected 40 000; the roles named | Counts 35000 with notes; 41000 with notes | `200` twice | The first: entry `EG-<year>-…` `{ CASH_SESSION, id, MAIN }`, `reference` the CAJ number: line 1 credit 5000 on the cash account, line 2 debit 5000 on the difference account, with the branch; the second `IN`, line 1 debit 1000 cash, line 2 credit 1000; `difference` −5000 and 1000; both `cash_session.close` CRITICAL | api |
| TC-POS-005-04 | The expected cash changed (E3) | An open session of expected 40 000 read by the page | A cash sale of 1 000 issued in another tab; then close with `expectedCash` 40000; then with 41000 | `409 POS_EXPECTED_CHANGED` with `expected` 41000; `200` | Nothing changed by the refusal | api |
| TC-POS-005-05 | Held while a sale is pending (E5) | An open session; the simulated certifier unreachable; a cash sale left `PENDIENTE` | Close; set the certifier to succeed and run the worker; close again | `409 POS_SALES_PENDING_CERTIFICATION` with `count` 1; then `200` | UC-POS-002 showed `pendingCertification` 1 between; a sale rejected while pending dropped out of the expected cash before the close (TC-POS-005-08) | api |
| TC-POS-005-06 | The difference account is missing; its dimensions (E6, E9) | An open session of expected 40 000; the `CASH_DIFFERENCE` role with no account; then named on an account that requires a cost centre | Close at 39000 with notes; then at 39000 without a cost centre; then with an inactive cost centre; then with an active one; and a session closed at its expected cash while the role is unnamed | `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `CASH_DIFFERENCE`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2; `400 REFERENCE_INACTIVE` on `costCenterId`; `200`; `200` | Both entry lines carry the branch and the cost centre; the refusals changed nothing and took no number | api |
| TC-POS-005-07 | Body, notes, versions, key | An open session at version 1 | No `countedCash`; −1; a difference without `notes`; `notes` of 501; `"difference": 0`; `If-Match: "0"`; no `If-Match`; no key; the same key and body twice | `400` (`REQUIRED`, `OUT_OF_RANGE`, `REQUIRED` on `notes`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428`; `400` naming `Idempotency-Key`; the stored `200` replayed | One close, one entry | api |
| TC-POS-005-08 | A counted document voided while open (BR-POS-005, UC-SAL-004, UC-SAL-010) | An open session: float 0; certified cash sales of 10 000 and 20 000; a cash receipt of 5 000; a deposit of 30 000; a cash sale rejected by the simulated certifier at issue | The finance manager voids the 10 000 sale (UC-SAL-004) and the receipt (UC-SAL-010); then the session is closed | `200` each | After the rejection the expected cash did not count the rejected sale (35 000 before the deposit); after the voids `expectedCash` is −10000 (20 000 − 30 000), accepted; the close with count 0 and notes posts an overage of 10 000 (A3) | api |
| TC-POS-005-09 | A counted document voided after the close (BR-POS-005) | A closed session with a certified cash sale of 10 000 counted | The finance manager voids the sale | `200` | The session's frozen figures, version and entry unchanged; the sale's reversal credits the cash account on the sale's date; UC-POS-002 lists it with `voidedAfterClose` true; the cashier (its issuer) voiding it is still `422 JRN_VOID_BY_AUTHOR` (BR-APR-007) | api |
| TC-POS-005-10 | Not the cashier's, closed, tenant isolation, no permission | C1's open session; C2 (`CAJERO`); the accountant; a closed session; a session of tenant A; the auditor | Close C1's as C2; as the accountant; close the closed one; A's as a cashier of B; as the auditor; two closes of one session at once | `404`; `403 POS_SESSION_NOT_OWN`; `409 POS_SESSION_NOT_OPEN`; `404`; `403 AUTH_FORBIDDEN` with `cash.operate`; one `200` and one `409 POS_SESSION_NOT_OPEN` or `412` | One entry only | api |
| TC-POS-005-11 | The journal does not void the close's entry (UC-JRN-003, UC-JRN-004) | A close with a shortage | `GET` its entry; `POST /journal-entries/{it}/void` | `200` with `document` `{ CASH_SESSION, … }`; `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `CASH_SESSION` | Unchanged | api |
| TC-POS-005-12 | The database keeps the session | An open and a closed session | As the owner role, each refused at once or at commit: a second open session of the cashier at the branch; a session inserted `CERRADA`; a close with frozen totals other than its documents', an `expected_cash` or a `difference` that breaks its formula, a difference without notes or without an entry, an entry without a difference, `closed_by` another than the cashier; a closed session changed or reopened; a delete; the close entry voided alone by SQL, of the wrong type for its sign, or on other accounts; a sale or a receipt inserted into the closed session | The database refuses each | The guards and the deferred checks name the failure | api |
| TC-POS-005-13 | At once: sales, receipts, voids, a deposit and the close | An open session with sales; the certifier succeeding | Rounds of: a cash sale and the close at once; a sale's void reversal and a deposit of the whole expected cash at once; a cash receipt and the close at once; two cash sales of the cashier in two tabs | Each pair serialises: either the document and then the close's `409 POS_SALES_PENDING_CERTIFICATION` (the sale still pending when the close gets the lock) or `409 POS_EXPECTED_CHANGED` (once certified, or a receipt: the page's figure), or the close and then the document's `409 POS_SESSION_REQUIRED`; either the reversal and then the deposit's `422`, or the deposit and then the reversal (expected below 0); both sales `201` without waiting for each other | No deadlock in any round; after each the frozen or computed figures equal the sums of the live documents | api |

### UC-POS-006: Void a deposit

**Goal:** A person other than the cashier cancels a deposit recorded by mistake (the wrong amount or bank account), while its session is still open, without erasing it.

**Description:** Voids a `PENDIENTE_CONCILIACION` deposit of an `ABIERTA` session with a reason (BR-POS-002, the user's decision 2026-11-26). In one transaction it reverses the deposit's entry through `ledger.api.Postings.voidFor`, dated like the entry, so a closed period refuses it (BR-JRN-005); the deposit becomes `ANULADO`, stays listed with its entry and reversal, and its amount returns to the session's expected cash. The bank account keeps its `has_movements` (BR-TRE-008). The cashier who recorded the deposit cannot void it (BR-APR-007); after the close a deposit is not voided: it waits for the bank reconciliation (increment 10).

**Who voids a deposit of another person's session** (the user asked to decide): a person holding both `cash.read` and `cash.operate` (`TESORERIA`, `CONTADOR`, `ADMIN`), other than the deposit's author. Reasons: voiding needs a second person (BR-APR-007), and that person must be one who reads every session (`cash.read`); a cashier with `cash.operate` alone (`CAJERO`, `VENTAS_AUX`) cannot see another person's session (UC-POS-002 E2), so for them it answers `404`, as every other action on someone else's session. This keeps BR-POS-001: only the cashier deposits from and closes their session, and the void is a correction by someone else, as every void of a document is (`receipt.void`, `sale.void`); no profile reaches a branch of its own choosing, since cash sessions carry no branch assignment.

| Field | Value |
|---|---|
| Primary Actor | Cash supervisor |
| Trigger | "Anular depósito" on a deposit of an open session's page; writes the reason and confirms |

**Preconditions:** Permissions `cash.read` and `cash.operate`. The caller did not record the deposit (BR-APR-007). The session is `ABIERTA`; the deposit `PENDIENTE_CONCILIACION`; the period of its date open.

**Postconditions (Success):** The deposit `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `AJ` (UC-JRN-004's postconditions); the session's expected cash higher by the amount; an `audit_event` `cash_deposit.void` (INFO) with the session's number, the amount, the slip reference, the reason and the reversal's number; the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-POS-001, BR-POS-002, BR-APR-007, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005

**Prototype:** none: the prototype's declared deposit cannot be undone (`deposit38` L10993). The parity table "Caja y cierre".

**Lock order:** the session `FOR NO KEY UPDATE` → the deposit `FOR NO KEY UPDATE` → `Postings.voidFor` (the period shared, the `AJ` counter, the entry) ("Entities", "Lock order": the same layer as a deposit and a close, so no cycle).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the session's page, clicks "Anular depósito" on a deposit (shown to who holds `cash.read` and `cash.operate`, while the session is open, disabled for its author). The dialog names the deposit, its bank account and its entry, says the entry is reversed and the amount returns to the expected cash, and asks for the reason (required, up to 500 characters). Confirms |
| 2 | Web | Sends `POST /api/v1/cash-sessions/{id}/deposits/{depositId}/void` with `{ "reason": "…" }` and `If-Match: "<the deposit's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the session `FOR NO KEY UPDATE` and checks the caller may see it (E2) and it is `ABIERTA` (E5); locks the deposit `FOR NO KEY UPDATE` (of that session, E2); checks the caller did not record it (E4, `ledger.api.refuseVoidByAuthor`), that it is `PENDIENTE_CONCILIACION` (E6), then its version (E7); reverses the entry through `Postings.voidFor(CASH_DEPOSIT, depositId, reason)` (the period shared and open, the next `AJ` number, the reversal on the entry's date, UC-JRN-004 step 5); sets the deposit `ANULADO` with the reason, who and when, raising its version; inserts the `audit_event` `cash_deposit.void` |
| 5 | System | Answers `200` with the session (UC-POS-002's shape; the deposit in its `deposits` at its new version with its `reversal`) and the session's `ETag` |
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
| 1 | System | The session is `CERRADA`: its figures are frozen and the deposit waits for the bank reconciliation (increment 10). Answers `409` with `params.status` |
| 2 | Web | A closed session's page offers no "Anular depósito" |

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
| 1 | System | The period of the deposit's date is closed (a session open across a month's close). Answers `409` with `year` and `month` |

**E9: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale, receipt or void of the session, its close, another deposit, the `AJ` counter or a close of the period held past the lock timeout: `503` with `Retry-After: 1`; nothing changes |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: Recorded again** (after Step 6) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The cashier records the deposit again with the right amount or bank account (UC-POS-004); the voided one stays listed as "Anulado" with its reversal |

#### API Endpoint

`POST /api/v1/cash-sessions/{id}/deposits/{depositId}/void`: synchronous. `@RequiresPermission("cash.operate")`, and the service requires `cash.read` for another person's session (E2). **`If-Match` required** (the deposit's version, which UC-POS-002 gives with each deposit). `Idempotency-Key` not used: the version guards it (a repeat finds the deposit `ANULADO` and answers `409 POS_DEPOSIT_STATUS_INVALID`), as a receipt's void (UC-SAL-010). Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se registró en la cuenta bancaria equivocada; se registra de nuevo." }
```

**Sample Response** `200`, `ETag: "1"` (the session's): the session with `deposits` and `expectedCash` back by the amount, and in its `deposits` the voided one `{ "status": "ANULADO", "version": 2, "voidReason": "…", "voidedAt": "…", "voidedBy": { … }, "entry": { "status": "VOIDED" }, "reversal": { "number": "AJ-2026-000020" } }`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `POS_SESSION_NOT_OPEN` (409), `POS_DEPOSIT_STATUS_INVALID` (409), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-006-01 | Void on screen | A deposit the spec records as the seeded cashier in an open session | The treasurer opens the session; "Anular depósito", a reason, confirm | The notice; the deposit "Anulado" with its reversal's number; "Efectivo esperado" back | The cashier sees "Anular depósito" disabled with the reason; in `finally` the session is closed | e2e |
| TC-POS-006-02 | The void reverses the entry and restores the expected cash | An open session of expected 200 000 after a deposit of 300 000 | The accountant voids the deposit | `200` | The entry `VOIDED` with an `AJ` reversal on its date mirroring it; the deposit `ANULADO` with `voidReason`, `voidedBy`, `version` 2; `expectedCash` 500000; the bank account keeps `hasMovements`; one `audit_event` `cash_deposit.void` INFO with the fields of the postconditions, `before` and `after` status; the ledger's `journal_entry.void` and `journal_entry.post`; a close afterwards freezes `deposits` without it | api |
| TC-POS-006-03 | The author cannot void it (E4, BR-APR-007) | A deposit recorded by a cashier who also holds `cash.read` (an administrator acting as cashier) | The author voids it; then the treasurer | `422 JRN_VOID_BY_AUTHOR` with `document` `CASH_DEPOSIT`; then `200` | After the refusal the deposit, its entry and the expected cash unchanged, no `AJ` number taken; as the owner role the guard refuses `voided_by` equal to `created_by` | api |
| TC-POS-006-04 | Who may void another person's deposit | A deposit of cashier C1's open session; cashier C2 (`CAJERO`); a `VENTAS_AUX` user; the auditor (`cash.read` only); the treasurer (`cash.read`, `cash.operate`) | A void as each | `404 RESOURCE_NOT_FOUND` twice; `403 AUTH_FORBIDDEN` with `cash.operate`; `200` | Nothing changed by the refusals | api |
| TC-POS-006-05 | Closed session, already voided, two at once (E5, E6) | A deposit of a closed session; a voided deposit; a deposit voided by two requests at once | A void of each | `409 POS_SESSION_NOT_OPEN` with `status` `CERRADA`; `409 POS_DEPOSIT_STATUS_INVALID` with `status` `ANULADO`; one `200` and one `409 POS_DEPOSIT_STATUS_INVALID` or `412` | One reversal only | api |
| TC-POS-006-06 | Body, versions and period (E3, E7, E8) | A deposit at version 1; another dated in a month closed since (the session open across the close) | No reason; `"   "`; 501 characters; an extra field; `If-Match: "0"`; no `If-Match`; the second deposit | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428`; `409 JRN_PERIOD_CLOSED` with `year` and `month` | Unchanged; no number taken | api |
| TC-POS-006-07 | Tenant isolation | A deposit of tenant A | A void as a treasurer of B; with B's session id and A's deposit id | `404 RESOURCE_NOT_FOUND` twice | Nothing changes in either tenant | api |
| TC-POS-006-08 | The database keeps the void | A deposit of an open session and one of a closed session | As the owner role: the deposit set `ANULADO` without a reason; with `voided_by` its author; on the closed session; an `ANULADO` deposit set back; its entry left `POSTED` while `ANULADO`; the entry voided alone by SQL | The database refuses each | The deposit's guard and its entry agreement check name the failure | api |
| TC-POS-006-09 | At once: a void, a deposit and the close | An open session of expected 100 000 with a deposit of 50 000 | The void and the close at once; the void and a new deposit of 100 000 at once | Either the void and then the close's `409 POS_EXPECTED_CHANGED`, or the close and then the void's `409 POS_SESSION_NOT_OPEN`; either the void and then the deposit `201`, or the deposit's `422 POS_DEPOSIT_ABOVE_EXPECTED` and then the void | No deadlock; the figures equal the live documents after each | api |

---

## Implementation Status

Designed 2026-11-26 (roadmap increment 7d; the list and its choices approved by the user that day). **Backend implemented 2026-11-26** (uncommitted, for the user's review): package `sales.pos` (`CashSessionController`, `CashSessionService`, `CashSessions`, `PosCodes`), the migrations `V20261126100000__coa_cash_roles`, `V20261126100100__jrn_cash_types`, `V20261126100200__pos_cash_session` and `V20261126100300__tre_movement_no_role_counterpart`, the seeds (`CAJERO`, a cashier per demo company, `CARD_RECEIVABLES` on `112010103`), and the api tests in `integrations` (`integrations.pos`: `CashSessionReadApiTest`, `CashSessionOpenApiTest`, `CashDepositApiTest`, `CashCloseApiTest`). The screens: "Web implemented", below the table.

| UC | Status |
|---|---|
| UC-POS-001 | Implemented (backend and web, 2026-11-26); the list is "Sesiones de caja" `/ventas/caja/sesiones` (departure below) |
| UC-POS-002 | Implemented (backend and web, 2026-11-26) |
| UC-POS-003 | Implemented (backend and web, 2026-11-26); the counter "Punto de venta" (UC-SAL-003 A11) with it |
| UC-POS-004 | Implemented (backend and web, 2026-11-26) |
| UC-POS-005 | Implemented (backend and web, 2026-11-26) |
| UC-POS-006 | Implemented (backend and web, 2026-11-26) |

**Web implemented 2026-11-26** (uncommitted, for the user's review), area `sales`:

- "Caja" `/ventas/caja` (menu "Ventas" for `cash.operate`): the cashier's own open session with UC-POS-002's page and its actions; with none, "Abrir caja"; with sessions at several branches, "Sucursal" (`?sucursal=`). "Sesiones de caja" `/ventas/caja/sesiones` (UC-POS-001; menu for `cash.read`; "Mis sesiones de caja" without the cashier filter for `cash.operate` alone, reached from "Caja"), the filters in the URL (`?sucursal=&cajero=&estado=&desde=&hasta=&orden=&pagina=`). The session's page `/ventas/caja/{id}` (UC-POS-002), for `cash.read` or `cash.operate` (the API decides; another person's answers the not-found state with a link to "Caja"). The dialogs "Apertura de caja" (UC-POS-003, shared by "Caja", the list and the counter), "Registrar depósito" (UC-POS-004), "Cerrar caja / arqueo" (UC-POS-005: the difference live, the notes and the difference's dimensions with a difference; E3 reads the session again and keeps the count) and the confirmation "Anular depósito" (UC-POS-006, the deposit's own `version` as `If-Match`).
- The counter "Punto de venta" `/ventas/punto-de-venta` (menu for `sale.create` with `cash.operate`), over UC-SAL-003.
- The changes of 7d to built screens: "Nueva factura" ("Caja" and "Tarjeta" only for `cash.operate`, the branch of the user's open session proposed, a warning with "Ir a Caja" when the branch has none, "Efectivo recibido" and "Vuelto" for "Caja", `POS_SESSION_REQUIRED` with the link), "Registrar cobro" ("Efectivo" only for `cash.operate`, "Sucursal (caja)" from the recorder's open sessions, the same warning and refusal), the sale's and the receipt's pages ("Caja" with a link to the session for `cash.read` or their own cashier; the cash tendered and the change), the journal entry's page (below), the audit log's `cash_session.*` and `cash_deposit.*` with their records, the system accounts' two roles (translated with the backend), treasury's hint of a deposit's other side and its E6 text naming the cash deposits.
- The rules the pages show before sending are in `cash-rules.ts` with its spec; the session, deposit and difference tones are in the design system's tone table; the icons `point_of_sale`, `shopping_basket` and `work_history` were added to the subset.
- e2e: `web/e2e/sales.cash.spec.ts` (TC-POS-001-01, TC-POS-002-01, TC-POS-004-01, TC-POS-005-01, TC-POS-006-01) and `web/e2e/sales.counter.spec.ts` (TC-POS-003-01, TC-POS-003-10, TC-POS-003-11), as the seeded cashier, closing what each opens (its deposits go to "BI Monetaria principal", which has movements for good). TC-POS-005-01 names `CASH_DIFFERENCE` through the API on a company sub-account it creates (`613010108` under `6130101`, UC-COA-005, kept on later runs) and names no account again afterwards; the seeds are unchanged.

Departures of the web, for the user:

- **Two screens instead of one list at `/ventas/caja`** (the brief of the web stage): "Caja" is the cashier's own open session and its actions; the list is "Sesiones de caja" at `/ventas/caja/sesiones`. The session's page stays `/ventas/caja/{id}`.
- **The journal entry of a deposit has no link.** UC-JRN-003 asks for a link to the session's page from both documents; a deposit's entry names the deposit (`document.id` is the deposit's), which has no page and no lookup by id, so it reads "Depósito de caja" without a link (its concept names the session). A close's entry (`CASH_SESSION`) links to the session for `cash.read`. Closing it needs the backend to name the session (a question for the user).
- **"Anular depósito" shows to its author too**, disabled with "Usted registró este depósito: debe anularlo otra persona." (TC-POS-006-01 asks the cashier to see it; UC-POS-002 offers it to `cash.read` with `cash.operate`, which `CAJERO` lacks). Another person without `cash.read` sees nothing.
- **The cashier filter of the list needs `user.read`** (the people come from UC-AUTH-005): of the readers of every session only `ADMIN` holds it; the others see the cashier as a column and can still filter by `?cajero=` in the URL. The status filter is one value (the API accepts several).
- **The counter adds a product as it is chosen** (or as a barcode reader's code and Enter choose it), with "Cantidad" (1 by default): no separate "Agregar" button. A line's quantity is changed by adding again or removing it. "Cobrar" opens the payment on the page; "Emitir factura" issues without a further confirmation (the payment step is the confirmation). When an account of the sale requires a dimension that neither the customer nor the sales account proposes, the counter does not ask for it: it says so and points to "Nueva factura".
- **"Registrar cobro" offers as "Sucursal (caja)" only the branches of the recorder's open sessions** (a cash receipt anywhere else is refused, E12); with none it warns and links to "Caja".
- **The close's dimensions** show only for `dimension.read`, and are proposed from the "Diferencias de caja" account's defaults and required where it requires them only for `account.read` (`CAJERO` holds both).

**Departures of the build from the design** (small, recorded here for the user's review):

- **The detail's deposits list is `cashDeposits`.** The design named both the shape's figure (cents) and the detail's list `deposits`, which one JSON object cannot hold. The figure keeps `deposits` (as `cashSales`, `cashReceipts`, the frozen column); the list is `cashDeposits` (the glossary's `cashDeposit`). Read `deposits[0]…` in TC-POS-002-04 and TC-POS-002-02 as `cashDeposits[0]…`.
- **One more index:** `cash_session_opening_date_idx` for the date range (the design named `cash_session_opened_idx`, which holds the time, not the business date).
- **The database holds more than the design listed** (db-reviewer 2026-11-26): the annulment of a counted sale or receipt takes its session `FOR SHARE` in a trigger too (`cash_session_document_lock`, a no-op for the application, which takes it first), so "every writer" holds for the owner role as well; the session's guard refuses a close while a counted sale is pending (E5); the close entry's check refuses unnamed `CASH` or `CASH_DIFFERENCE` roles and the two on one account; a credit sale can name no session nor cash tendered.
- **Indexes cover a little more:** `sale_cash_session_idx` includes `fel_status` beside `received_in`, `status` and `total` (for `pendingCertification`), and `cash_deposit_session_idx` includes `status` beside `amount` (the live deposits' total).
- **The sale's insert check is a new function** (`sale_insert_check`): the sale had no insert check naming the `CASH` role (the design's "beside the cash one" is the receipt's `receipt_insert_check`); it holds the session clause and the card clause only.
- **Treasury's database check is new:** the database kept no part of BR-TRE-005 before 7d; `bank_movement_guard`'s INSERT branch now refuses an other side any system role names (the revised rule's role clause, the cash account included); the other clauses stay the application's. Pre-7d movements against cash are not judged again (insert only).
- **`treasury.api.BankAccounts.active(currency)`** is new: `depositAccounts` and the deposit need the list of the active bank accounts in GTQ, which `find(ids)` cannot give.
- **The opening's race:** the second of two openings at once waits on the unique open index (`INSERT … ON CONFLICT … DO NOTHING`) and answers `POS_SESSION_ALREADY_OPEN` with the first's number and id, as E3 asks.

Increment 7d also changes built use cases, each marked "7d" in its text, whose test cases live here (UC-POS-003, "Description"): UC-SAL-001, UC-SAL-002, UC-SAL-003, UC-SAL-004, UC-SAL-007, UC-SAL-008, UC-SAL-009, UC-SAL-010 (`UseCase-SAL.md`), UC-COA-006 and UC-COA-007 (`UseCase-COA.md`), UC-JRN-001, UC-JRN-003, UC-JRN-004 (`UseCase-JRN.md`), UC-TRE-004 and UC-TRE-007 (`UseCase-TRE.md`; the cash account refused as a bank movement's other side, TC-POS-004-11).

For the build:

- Treasury: the refusal of the cash account as a bank movement's other side, in `BankMovementService`'s counterpart check and in the `bank_movement` guard's counterpart check (a treasury migration), and the tests TC-TRE-007-01, TC-TRE-007-02 and TC-TRE-007-06, which deposit against cash today, moved to another counterpart ("Depósitos en tránsito").
- Migrations: the ledger's `coa_cash_roles` (the two roles) and `jrn_cash_types` (the origin, type and document checks); the sales' `pos_cash_session` (the two tables, the columns on `sale` and `receipt` with the backfill of `received_in`, the guards, the deferred checks, `journal_entry_cash_session_tg` and `journal_entry_cash_deposit_tg`, the insert checks of `sale` and `receipt`, `cash_session_totals(id)`), reviewed by `db-reviewer`.
- `PERMISSIONS.md`, "POS": the codes get their enum in `sales.pos` (`PosPermission`, with its `PermissionCatalog`) and the error codes `PosErrorCode`, so the registry tests start comparing the heading; `db/seeds/020_demo_profiles.sql` gains `CAJERO` and the grants, `030_demo_users.sql` a cashier per demo company, `070_demo_system_accounts.sql` `CARD_RECEIVABLES` on `112010103` and `CASH_DIFFERENCE` on a demo company sub-account (pending the accountant's answer on which account).
- The web: the screens of the area `sales` ("Caja", the session's page, the counter), the labels of the two roles on "Cuentas del sistema" (area `ledger`), the entry's document labels "Depósito de caja" and "Cierre de caja" on the journal entry's page (UC-JRN-003), the audit log's `cash_session.*` and `cash_deposit.*`; the e2e specs that sell for cash in Caja open a session first (`UseCase-SAL.md`, UC-SAL-003 and UC-SAL-009 "Test Cases"). Built 2026-11-26 ("Web implemented" above).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-POS-001..006 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-POS-001..006 |
| `CSRF_TOKEN_INVALID` | 403 | UC-POS-003..006 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-POS-003, UC-POS-004, UC-POS-005 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-POS-003, UC-POS-004, UC-POS-005 |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-POS-004, UC-POS-005 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-POS-005 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-POS-004, UC-POS-005 |
| `JRN_PERIOD_CLOSED` | 409 | UC-POS-004, UC-POS-005, UC-POS-006 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-POS-006 (`document` `CASH_DEPOSIT`) |
| `JRN_PERIOD_MISSING` | 409 | UC-POS-004, UC-POS-005 |
| `PAGE_SIZE_INVALID` | 400 | UC-POS-001 |
| `POS_DEPOSIT_ABOVE_EXPECTED` | 422 | UC-POS-004 |
| `POS_DEPOSIT_STATUS_INVALID` | 409 | UC-POS-006 |
| `POS_EXPECTED_CHANGED` | 409 | UC-POS-005 |
| `POS_SALES_PENDING_CERTIFICATION` | 409 | UC-POS-005 |
| `POS_SESSION_ALREADY_OPEN` | 409 | UC-POS-003 |
| `POS_SESSION_NOT_OPEN` | 409 | UC-POS-004, UC-POS-005, UC-POS-006 |
| `POS_SESSION_NOT_OWN` | 403 | UC-POS-004, UC-POS-005 |
| `POS_SESSION_REQUIRED` | 409 | UC-SAL-003 (E18), UC-SAL-009 (E12); tested under UC-POS-003 |
| `QUERY_PARAM_INVALID` | 400 | UC-POS-001 |
| `RESOURCE_NOT_FOUND` | 404 | UC-POS-002, UC-POS-004, UC-POS-005, UC-POS-006 |
| `SAL_SYSTEM_ACCOUNT_MISSING` | 422 | UC-POS-004 (`CASH`), UC-POS-005 (`CASH`, `CASH_DIFFERENCE`) |
| `SERVICE_UNAVAILABLE` | 503 | UC-POS-003..006 |
| `SORT_FIELD_INVALID` | 400 | UC-POS-001 |
| `VALIDATION_FAILED` | 400 | UC-POS-003..006 |
| `VERSION_CONFLICT` | 412 | UC-POS-005, UC-POS-006 |
| `VERSION_REQUIRED` | 428 | UC-POS-005, UC-POS-006 |

`JRN_ENTRY_BELONGS_TO_DOCUMENT` (409) is raised by UC-JRN-004 for a deposit's or a close's entry. UC-TRE-007 answers `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` for the cash account from 7d (TC-POS-004-11); no new code. **Why `SAL_SYSTEM_ACCOUNT_MISSING` and not a POS code:** one code of the `sales` module for "a system role this module's posting needs names no account", so the web has one translation that names the role; its `params.role` gains `CASH_DIFFERENCE` and `CARD_RECEIVABLES`.

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `cash.read` | UC-POS-001, UC-POS-002 (every session); with `cash.operate`, UC-POS-006 on another person's session | `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `cash.operate` | UC-POS-003, UC-POS-004, UC-POS-005, UC-POS-006; UC-POS-001 and UC-POS-002 for one's own sessions; the counter (with `sale.create`) | `ADMIN`, `CAJERO`, `VENTAS_AUX`, `CONTADOR`, `TESORERIA` (the user's decision 2026-11-26) |

Audit actions written by this module, entity type `cash_session`: `cash_session.open` (INFO), `cash_session.close` (CRITICAL with a difference, INFO without; BR-AUD-002); entity type `cash_deposit`: `cash_deposit.record` and `cash_deposit.void` (INFO, as a receipt's void). The ledger writes `journal_entry.post` for the entries (UC-JRN).
