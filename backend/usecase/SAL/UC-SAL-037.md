### UC-SAL-037: Request a debit note on a sale

**Goal:** A seller or accountant asks to charge more on a certified sale (a price or a quantity understated, an adjustment); another person authorises it and it becomes a receivable of its own.

**Description:** Designed with slice 15d, built in stage 5 (2026-12-12; decided under the standing decision of 2026-12-11). The request is UC-SAL-036's with the type `NDV` (series `NDV`, DTE `NDEB`): the sale locked, then its customer `FOR SHARE`, the counter, the round. Its lines name sale lines **that carry a credit** (the sale's entry credited a sales account for them: base plus advance base above 0) and an amount each, IVA included, split at the sale's rate as a credit note's; **there is no cap against the sale's own amounts** (a debit note raises, BR-SAL-044 as revised: the credit notes' caps leave the debit notes out). It carries no refund form (`refundForm` is `NINGUNO`), no co-signature and a reason kind of its own, `ERROR` or `AJUSTE`. It is refused (E3) on the consumer final's sale (`FINAL_CONSUMER`), an advance, a sale that applied advances, an asset sale, and a sale that is not certified; any other sale, cash or credit, takes it, within BR-TAX-003's 60 days. Its due date is its date plus the customer's credit days, stored (`dueDate`). It posts nothing until it is authorised (UC-SAL-038 A1: entry `VE`, line 1 debits the total to the customer's own receivables account, else the RECEIVABLES role's; one credit per line copying the account and dimensions of the sale's credit line for that sale line; the IVA to the IVA debit account; no stock, no cost entry, no returns account). Once authorised and certified it is **collected by receipts** as a sale or a cargo is (`applications[].saleNoteId`, BR-SAL-017 as revised, BR-SAL-041), aged on its due date, shown in the customer's statement (kind `DEBIT_NOTE`, its cancellation `DEBIT_NOTE_VOID`), in the customer's balance and in the sales book (row `NDEB`, positive). BR-SAL-041 gives its rules. Opened with no sale, the web form finds it as UC-SAL-036 A4 does (V344 N-107): one search field, the customer optional, and an invoice that takes no debit note listed with its reason.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale_note.create` |
| Trigger | "Nueva nota de débito"; "Crear nota de débito" on a sale's page (disabled there with its reason when the sale takes none, UC-SAL-002 A6) |

**Preconditions:** Permission `sale_note.create`.

**Postconditions (Success):** A pending note `NDV-yyyy-nnnnnn`, its round open; nothing posted.

**Rules:** BR-SAL-002, BR-SAL-038, BR-SAL-041, BR-SAL-044

**Lock order:** request: the sale, the customer `FOR SHARE`, the `NDV` counter, the round. Authorise: the note, the sale, the customer, the round's decision, the accounts, `Postings.post`. A receipt takes the debit notes it collects `FOR NO KEY UPDATE` in id order **before** the sales, then the cargos, then the customer, so an authorisation (note first) never meets a receipt the other way round; a cheque return and the void of a receipt take them in the same order.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/sale-notes/debit` with the sale, the reason kind (`ERROR` or `AJUSTE`), the reason, the date and the lines (a sale line and an amount) |
| 2 | System | Validates the body (E1), locks the sale and the customer, refuses a sale that takes no debit note (E3), a date before the sale or past its window (E4), a line that carries no credit (E1) |
| 3 | System | Splits each amount, stores the note with its due date, its lines and its round, audits `sale_note.request`, answers `201` with the note |

#### Error Flows

**E1: Invalid body** [api] `VALIDATION_FAILED` (400): `reasonKind` not `ERROR` or `AJUSTE`, no reason, a date after today, 0 or more than 50 lines, an amount out of range, a repeated sale line, a line that is not the sale's or carries no credit, an unknown field. **E2: No permission** `AUTH_FORBIDDEN` (403). **E3: The sale takes no debit note** [api] `SAL_SALE_NOTE_NOT_ALLOWED` (409) with `params.reason`: `FINAL_CONSUMER`, `ADVANCE`, `ASSET_SALE`, `ANNULLED`, `REJECTED`, `NOT_CERTIFIED` (BR-SAL-041). **E4: Window** [api] `SAL_SALE_NOTE_WINDOW_CLOSED` (409) (BR-TAX-003).

#### API Endpoint

`POST /api/v1/sale-notes/debit`: `@RequiresPermission("sale_note.create")`, `Idempotency-Key`; body `SaleDebitNoteRequest`; answers `201` `SaleNoteResponse` with `ETag`.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `SAL_SALE_NOTE_NOT_ALLOWED` (409), `SAL_SALE_NOTE_WINDOW_CLOSED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-037-01 | A debit note requested | A certified credit sale | A body with one line | `201`, `PENDIENTE`, type `NDV`, `NINGUNO`, `dueDate` = date + the customer's credit days, split at the sale's rate | No entry, balance unchanged, audit `sale_note.request` | api |
| TC-SAL-037-02 | The body and the sale | Several sales | Bad reason kind, no reason, a future date, no lines, a zero amount, a repeated line, a form field, a line of another sale; the consumer final's sale; a voided sale; no permission | `400` field by field; `409 SAL_SALE_NOTE_NOT_ALLOWED` `FINAL_CONSUMER`, `ANNULLED`; `403` | No note created; a credit note refuses `AJUSTE` and `NINGUNO` | api |
| TC-SAL-037-03 | The sale with a debit note | An authorised debit note | The sale's void | `409 SAL_HAS_NOTES` | | api |
| TC-SAL-037-10 | The database keeps its shape | A pending debit note | Owner SQL, the guard off: a form other than `NINGUNO`, a credit note's reason, a due date before the note or none; an application on a note not authorised or above its total | Refused with `sale_note_debit_shape_ck` and `sale_note_holds`' texts | | api (database) |
| TC-SAL-037-11 | The database keeps the sale, the lines and the accounts | A pending debit note and an authorised credit note | Owner SQL: the sale's customer turned into the consumer final; an authorisation with another receivable account; a receipt applied to a credit note; a charged line with no credit | Each refused with `sale_note_insert_check`'s, `sale_note_guard`'s, `sale_note_holds`' and `sale_note_lines_agree`'s text | | api (database) |
| TC-SAL-037-20 | On screen: request and authorise | A credit sale | The sale's "Crear nota de débito"; no amount, then Q50.00; another person authorises | The form names the sale and has no refund form; refused with no amount; the note waits "Por autorizar", then "Certificada" with "Vence el" | The e2e ends with the note waiting and withdrawn or rejected, so the sale is voidable | e2e |
| TC-SAL-037-21 | On screen: the list's new debit note | A seller | The list filtered by type NDV, "Nueva nota de débito" | The form opens with no sale chosen | | e2e |
| TC-SAL-038-34 | A debit note is authorised only on a live, certified sale (E5) | A pending debit note on a sale voided meanwhile; a live sale's note | Authorise; owner SQL: the clause called, a sale made not certified, the trigger function's text naming the clause | `409 NOT_ALLOWED` `ANNULLED`, the note pending; the database's clause text on each | The note's status, the clause's text | api |
| TC-SAL-038-33 | The certifier's answers for a debit note | A credit sale | The certifier rejecting; down then up; refusing the cancellation | `ANULADA` / `RECHAZADO` with the entry voided and `stockKept` false; `CERTIFICADO` by the worker; the note standing after a refusal | The customer's balance as before; no drift | api |
| TC-SAL-012-20 | A cheque on a debit note is returned and the return voided | An authorised debit note and a cheque of part | The return; the return's void | The balance given back, then taken again; no drift; the note not cancellable while the receipt stands | | api |
