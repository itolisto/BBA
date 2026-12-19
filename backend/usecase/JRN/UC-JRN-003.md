### UC-JRN-003: Get one journal entry

**Goal:** The user reads an entry with its lines.

**Description:** Returns one entry with all its lines, in line order, each with its account's code and name and its dimension values (code and name, read through `org`). **Revision 12f** (designed 2026-12-08): an entry of an opening load of stock (origin `INVENTORY`, type `AP`, `documentType` `STOCK_OPENING`) names its load, and the entry's page links the load's page (UC-INV-020) for `stock_cost.read`, as it links the other documents (ADR-0016, amendment 4).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens a row of the register, or follows a link to an entry |

**Preconditions:** Permission `journal.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-JRN-017, BR-JRN-023, BR-APR-005

**Prototype:** `verPartida` L2196-2220 (number, date, concept, origin, status, reversal notes, lines, totals; only "Cerrar"). Deliberate differences: a link for the voided or reversal counterpart; the void action is offered here (UC-JRN-004).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/journal-entries/{id}` |
| 2 | System | Reads the entry and its lines under RLS, lines ordered by `line_no`; since slice 12e, for an entry naming a partner, asks `ledger.api.PartnerDirectory` for its code and name only when the caller holds `supplier.read` (a supplier) or `customer.read` (a customer); otherwise the partner is its kind and id (BR-JRN-017; the register's items likewise) |
| 3 | System | Answers `200` with the entry and `ETag: "<version>"`; `createdByName` is the recorder's current name, asked of `audit.api.ActorDirectory` (null when `createdBy` is null or names no user of the company; V338, BR-JRN-023) |
| 4 | Web | Shows number, date, concept, type, state, the lines with account code and name and the dimension values each carries (branch, cost centre, business line and project as code and name; a kind the line does not carry is left out), the total, and for a voided entry its reason and a link to the reversal; for a reversal a link to the original. An entry with a document reads its origin ("Movimiento bancario") with a link to the document's page (UC-TRE-006); designed with increment 6c-2, a supplier payment's entry reads "Pago a proveedor" with a link to the payment's page (UC-PAY-007) for a user with `payment.read`; since increment 7b-1 (web 2026-11-25), a sale's entry reads "Venta" and its cost entry (purpose `COST`) "Costo de venta", each with a link to the sale's page (UC-SAL-002) for a user with `sale.read`; designed with increment 7b-2, a receipt's entry reads "Cobro" with a link to the receipt's page (UC-SAL-008) for a user with `receipt.read`; built with increment 7d, a cash deposit's entry reads "Depósito de caja" and a session's close "Cierre de caja", each with a link to the session's page (UC-POS-002) for a user with `cash.read`, or with `cash.operate` for one's own session; built with increment 10a (web 2026-11-27), a card settlement's entry reads "Liquidación de tarjetas" with a link to its page for `bank.read`; built with increment 10a-2 (2026-11-27), a cheque return's entry reads "Cheque devuelto" with a link to its receipt for `receipt.read`, and a deposit correction's "Corrección de depósito de caja"; a deposit's entry names the deposit (`document.id`), so the page asks UC-POS-001 for the session holding it (`GET /cash-sessions?depositId=…`, which finds only one's own session without `cash.read`) and links to it when it answers one (the fix round of 7d, 2026-11-26, P14: no change to the ledger's answer). A deposit correction's entry (`CASH_DEPOSIT_CORRECTION`) links to its session the same way, through `GET /cash-sessions?correctionId=…` (the 10a-2 fix round, 2026-11-27). "Anular partida" is offered to a user with `journal.void` on a posted entry that is not a reversal and has no document (BR-JRN-014), disabled for whoever posted it with "Usted registró esta partida: debe anularla otra persona." (BR-APR-007, UC-JRN-004 E11) |

#### Error Flows

**E1: Entry not found** (at Step 2) `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant or is not a UUID. Answers `404`, the same in the three cases |

**E2: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`, whether or not the id exists |

#### Alternative Flows

**A1: Print the voucher** (at Step 4) (V338, C-JRN1; BR-JRN-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Imprimir" on the entry's page (or arrives through `?imprimir=1` from the posting banner, UC-JRN-001) |
| 2 | Web | Prints the "Comprobante contable" from the answer already loaded, in letter landscape: the company's legal name and NIT, number, status ("ANULADA" when voided), "Fecha contable", "Referencia", "Sucursal / Agencia" ("Varias" when the lines differ), "Origen", "Concepto", the partner when the answer names it, the void reason and the reversal's number or the original's, the lines (account, description, cost centre, business line and project, debit, credit), "Totales de la partida", "Registrada por" (`createdByName`, "—" when null), "Fecha de registro" (`createdAt` in `America/Guatemala`, 24 h) and "Diferencia" (debits less credits, always Q 0.00). The page itself is not printed |

**A2: Opened from another page** (at Step 4) (V338, C-BIL-1; web only)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | An address with `?volver=<path>`, where the path is inside the app (checked as `safeReturnUrl`: it starts with a single `/`, has no backslash and is not the sign-in), changes the back button to "Regresar al comprobante" and its target to that path. Any other value is ignored: the button is "Volver a las partidas" and goes to the register. The parameter follows the person to a reversal opened from this page |

#### API Endpoint

`GET /api/v1/journal-entries/{id}`: synchronous, nothing beyond `API_CONVENTIONS.md`.

**Sample Response** `200`, `ETag: "1"`: the entry of UC-JRN-001 with its `lines` and `createdByName` (a string or `null`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-003-01 | Detail on screen | A posted entry | Open it from the register | Number, lines with account code and name, totals | A voided entry shows its reason and a link to its reversal | e2e |
| TC-JRN-003-02 | Body and ETag | A posted entry | `GET` | `200` | `ETag` equals `version`; lines ordered by `lineNo`; every field present, `null` when empty | api |
| TC-JRN-003-03 | Unknown id | none | Random UUID | `404 RESOURCE_NOT_FOUND` | | api |
| TC-JRN-003-04 | Tenant isolation | Entry of tenant A | `GET` as a user of B | `404 RESOURCE_NOT_FOUND` | Same body as TC-JRN-003-03 | api |
| TC-JRN-003-05 | Id is not a UUID | none | `/journal-entries/abc` | `404 RESOURCE_NOT_FOUND` | | api |
| TC-JRN-003-06 | No permission | User without `journal.read` | Existing id | `403 AUTH_FORBIDDEN` | Same answer for a random id | api |
| TC-JRN-003-07 | A module's entry | A bank deposit's entry, then its void | `GET` the entry and its reversal | The entry has `document` and `origin` `TREASURY`; the reversal has `document` null, `origin` `REVERSAL` and `reference` the entry's number | The lines are the movement's (line 1 the bank account) | api |
| TC-JRN-003-08 | A module's entry on screen | A bank deposit the spec records as the finance manager (voided in `finally` by the administrator, BR-APR-007; the movement's page shows "Anular movimiento" disabled with the reason to its recorder) | Open its entry from the movement's page | The entry reads "Movimiento bancario" with a link back to the movement; no "Anular partida" | The link opens the movement | e2e |
| TC-JRN-003-09 | The partner's name for who may read it (slice 12e) | `partners` deployed; an entry naming a supplier | `GET` as a reader with `supplier.read`, then as one without | `200` both | The first has the partner's `code` and `name`; the second its `kind` and `id` with `code` and `name` null | api |
| TC-JRN-003-10 | The lines grouped by account (N-21 c, T-PRICE, web only) | An entry of three lines: 211010101 debit 100.00 and debit 25.00, 111010101 credit 125.00 | "Agrupar por cuenta" on the entry's page, then off again | Two rows: 211010101 debit 125.00 "2 líneas agrupadas", 111010101 credit 125.00; off, the three lines; the totals 125.00 throughout | The entry keeps its three lines; voided in `finally` | e2e |
| TC-JRN-003-11 | The recorder's name (V338, BR-JRN-023) | An entry the caller posted; a module's entry; an entry whose `created_by` names no user of the company | `GET` each | `200` | `createdByName` is the poster's name for the first two, `null` for the third; never another tenant's user | api |
| TC-JRN-003-12 | The voucher of a voided entry (V338, C-JRN1) | A manual entry with a branch and a business line, voided | "Imprimir" on its page | The print layout shows "ANULADA", the reason, the reversal's number, the lines with their dimensions, "Registrada por" with the user's name and "Diferencia Q 0.00" | The company's legal name and NIT head it; the page is not in the print | e2e |
| TC-JRN-003-13 | The way back follows `?volver=` only inside the app (V338, C-BIL-1) | An entry | Opens it with `volver` a path of the app; with `https://evil.example/`; with `//evil.example/`; presses the back button each time | The button reads "Regresar al comprobante" and goes to the path; for the two foreign addresses it reads "Volver a las partidas" and goes to the register | | e2e |
