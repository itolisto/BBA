### UC-INT-005: Record the ready rows in bulk as expense invoices

**Goal:** The accountant records at once the received DTEs that need no decision (a service or expense of a known supplier, no order, the IVA as SAT shows it) as supplier invoices.

**Description:** Records up to 50 rows of one batch, each `LISTA` and `bulkReady` (BR-INT-005), as one supplier invoice each, all in one transaction through `purchasing.api.SupplierInvoices.recordExpenses`: one `GASTO` line of the DTE's total on the supplier's debit account (quantity 1, unit price the total, description "DTE {serie}-{número} {emisor}", its control and Unicode format characters (category Cf: the bidirectional controls, the zero-width ones) as spaces, cut at 200 characters, never inside one (Claude's choice 2026-11-28)), IVA credit when the supplier is `GENERAL_12` and the type is not `FPEQ` (BR-PAY-008, BR-TAX-016), since slice 11a-1 (designed and built 2026-11-28) the DTE type the row's (TC-REP-001-13), the invoice date the DTE's, the branch the request names, the supplier's suggested cost centre, no business line, project, order or notes. Every rule of UC-PAY-003 applies to each invoice. **All or nothing** (Claude's choice): the invoices' invariants are checked by deferred triggers at commit and the idempotent answer commits with the work, so a row cannot be refused alone inside the request; a row that is no longer ready, or that purchasing or the ledger refuses (a credit limit, a closed period, a supplier stopped since), refuses the whole request naming it, and the user records the others again without it. The analysis makes those refusals rare: it is the same test, run on the same data. The web sends the rows the user picked on the batch's page that are still ready, or every ready row of the batch when none is picked (the user's decision 2026-11-28, fix round of 10b), in requests of 50, one after the other, each with its own key and the batch's new version.

**Revision 17-rest stage 5 (BR-TAX-030 provisional on a-66, BR-INT-005 as revised):** a row with IDP may be ready: its expense check is on the total less the IDP (the line's base and IVA), the role `FUEL_IDP` must name an active account (`SYSTEM_ACCOUNT_MISSING` with `role` `FUEL_IDP` otherwise, keeping it out of bulk), and the line must keep at least a cent; its invoice has one GASTO line of the total less the IDP, and the IDP its own. An order's pending amount is compared with the total less the IDP (UC-INT-003's `CON_OC`).

**Revision 17-rest (designed 2026-12-10; BR-INT-005 as revised):** a row with lines from its XML is never ready for bulk (`LINES_PRESENT`): a bulk naming it answers E3's `409 INT_ROW_NOT_READY` with that issue (TC-INT-003-16, added with stage 3).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | On the batch's page, optionally picks rows ready for bulk (a box on each, one in the header for the shown page's); "Registrar elegidas ({n})", or "Registrar listas ({n})" with none picked; picks the branch; checks the summary (how many invoices, their total, base and IVA, by supplier and in all); "Registrar"; confirms |

**Preconditions:** Permissions `dte_import.read`, `dte_import.create`, `supplier_invoice.read` and `supplier_invoice.post`. The rows are `LISTA` and `bulkReady` now.

**Postconditions (Success):** One invoice `CONTABILIZADA` per row with its entry `CO`, each with UC-PAY-003's postconditions (purchasing's `supplier_invoice.record` and the ledger's `journal_entry.post` per invoice; no stock, no order); each row `REGISTRADA` with its invoice and its `version` one higher; the batch's `version` one higher; an `audit_event` `dte_import_row.record` (INFO) per row with `mode` `BULK`.

**Rules:** BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005, BR-TAX-030; and, through purchasing, every rule of UC-PAY-003's `**Rules:**` line, unchanged

**Revision, slice 14a (2026-12-10):** The bulk record does the same through the same code: a ready row of such a supplier is recorded with its mode and base. TC-INT-005-17.

**Revision, slice 14c-1 stage b (2026-12-11; BR-PAY-032, N-13 a):** a row can neither name an advance nor say it is independent of its supplier's, so a row of a supplier with an open advance (`PROVEEDOR`, `PAGADO`, a balance above 0) is refused under the supplier's lock: E5 with `params.reason` `PAY_ADVANCE_CONFIRMATION_REQUIRED` and its `advances`; the row is recorded one by one through UC-INT-004 (the invoice form, which asks for the advance or the confirmation) instead. TC-INT-005-19.

**Prototype:** "Generar prepartidas" and "Contabilizar revisadas" of `VISTAS.partidasMasivasSAT` (`build44` L8105-8116, L8121-8124). Deliberate differences: rows of "Prototype parity".

**Lock order:** the batch → its rows in id order → every supplier of the request in id order → the branch and the cost centres → per invoice the `CMP` counter and `Postings.post` ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks none, some or all of the rows `bulkReady` on the batch's page (the picks are kept across its pages and filters until recorded or cleared; the header's box picks or clears the shown page's ready rows) and clicks "Registrar elegidas ({n})", or "Registrar listas ({n})" when none is picked; the dialog reads the rows `bulkReady` now and takes the picked ones among them, or all of them with none picked, saying which (and how many picked rows are no longer ready, left out); it asks for the branch (Sucursal, required) and shows those rows with their supplier, account, cost centre, base, IVA and total, the sums by supplier and the grand sums; "Registrar"; the confirmation says each DTE becomes a posted invoice; confirms |
| 2 | Web | Sends `POST /api/v1/dte-batches/{id}/record` with the branch and the first 50 of those rows' ids, `If-Match` the batch's version and an `Idempotency-Key`; then the next 50 with the new version, until none is left or one is refused |
| 3 | System | Checks `supplier_invoice.post` (E1); validates the body (E2) |
| 4 | System | In one transaction: locks the batch (E3) and checks its version (E6); locks its rows named, in id order (E2 when one is not of the batch); analyses them again (`ReceivedDteChecks.check`); each must be `LISTA` and `bulkReady` (E4) |
| 5 | System | Builds each row's invoice (above) and records them through `SupplierInvoices.recordExpenses` (the suppliers locked first in id order, then each invoice as UC-PAY-003 steps 5 to 12 in row order); a refusal of any (E5) rolls the whole request back |
| 6 | System | Sets each row `REGISTRADA` with its invoice; raises the batch's `version`; inserts the `audit_event`s; answers `200` with the batch's shape (without `rows`), `ETag`, and `recorded: [{ rowId, position, invoice: { id, number } }]` |
| 7 | Web | After the last request shows "Se registraron {n} facturas." and reloads the batch |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.create`: `403` with `params.permission` = `dte_import.create`; without `supplier_invoice.post` (checked by the service and by `recordExpenses`): `403` with `params.permission` = `supplier_invoice.post` |
| 2 | Web | "Registrar listas" is shown only to a holder of both |

**E2: Invalid body** (at Steps 3 and 4) `VALIDATION_FAILED` (BR-INT-005, BR-PAY-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`branchId`, `rowIds`), `INVALID_FORMAT` (an id not a UUID), `OUT_OF_RANGE` (`rowIds` empty or over 50, `params.max` 50), `NOT_UNIQUE` (an id named twice, on the second), `REFERENCE_NOT_FOUND` (`rowIds[n]` not a row of the batch; `branchId` not a branch of the company), `REFERENCE_INACTIVE` (the branch inactive), `UNKNOWN_FIELD` (any other field: the lines, the accounts and the dates are not the request's) |
| 2 | Web | Sends only the rows it shows and the active branches |

**E3: Batch not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch does not exist, belongs to another tenant, or is not a UUID: `404` |

**E4: A row is no longer ready** (at Step 4) `INT_ROW_NOT_READY` (BR-INT-004, BR-INT-005, BR-SUP-003, BR-PAY-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A named row's analysis now is not `LISTA` with `bulkReady` (recorded or discarded since, duplicated by a hand-recorded invoice, its supplier stopped, an order approved that matches it, its account changed). Answers `409` with `params.row` (its position), `params.rowId`, `params.status` and `params.issues`; nothing is recorded. Also after step 5, with the suppliers still locked: another live invoice of the DTE (`DUPLICADA`, `DUPLICATE_INVOICE`; since the fix round of 10b purchasing refuses one of the authorisation itself, E5 with `reason` `PAY_DUPLICATE_AUTHORIZATION`), or the supplier's NIT changed (`EXCEPCION` with `SUPPLIER_UNKNOWN` when no supplier has it now, else `LISTA` with no issue: another supplier has it); the transaction rolls back (stage 2) |
| 2 | Web | Reloads the batch, says which row and why, and offers "Registrar listas" again with the rows ready now |

**E5: Purchasing or the ledger refuses one invoice** (at Step 5) `INT_BULK_ROW_REFUSED` (BR-INT-005, BR-PAY-002, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `recordExpenses` refused the invoice of one row with one of UC-PAY-003's codes (`PAY_SUPPLIER_NOT_ACTIVE`, `PAY_WITHHOLDING_NOT_AVAILABLE`, `PAY_DUPLICATE_INVOICE`, `PAY_DUPLICATE_AUTHORIZATION` (since the 10b fix round; `reasonParams` without `invoice` when the index refused it at the insert), `PAY_CREDIT_LIMIT_EXCEEDED` (the supplier's invoices of the request count one after the other against its limit), `PAY_SYSTEM_ACCOUNT_MISSING`, `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE`, `VALIDATION_FAILED` on a reference). Answers `422` with `params.row` (its position), `params.rowId`, `params.reason` (that code) and `params.reasonParams` (that code's params; for `VALIDATION_FAILED`, which has none, its `fieldErrors` as `[{ field, code, params }]`); the whole transaction rolls back: no invoice, entry or number for any row. A lock timeout stays `503` and a missing permission `403` |
| 2 | Web | Shows "La fila {row} no se pudo registrar:" and the reason's own text with its params; offers to record the others without it |

**E6: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` is not the batch's version (a row of it was recorded, discarded or found annulled since): `412 VERSION_CONFLICT`; missing: `428 VERSION_REQUIRED`; nothing is recorded |
| 2 | Web | Reloads the batch and shows the dialog again with the rows ready now |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-003 E14: the same key and body answer the stored `200` again, with no second invoice or number |

**E8: Waited too long for a lock** (at Steps 4 and 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another writer of the batch, of a supplier, of the counters or of a period holds its lock past the lock timeout: nothing is recorded, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: More than 50 ready rows** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends them in requests of 50 in row order; after a refusal (E4, E5) it stops, says how many were recorded, and reloads the batch. The cap keeps one request's hold on the `CMP` and `CO` counters short (other invoices of the company wait for it; the role's lock timeout is 5 s) |

**A2: Several rows of one supplier** (at Step 5) (BR-PAY-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is locked once; its credit limit is checked invoice after invoice with the balance the earlier ones raised |

**A3: A supplier with open orders** (at Step 5) (BR-INT-005 as revised, BR-PAY-021; slice 12c stage 3, list approved by the user 2026-12-07, the list's decision 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row whose supplier has an order open for invoicing (`OPEN_ORDERS`: none matched the DTE to the cent, else the row would be `CON_OC` and not in a bulk) is recorded as its one-line expense invoice, but `PENDIENTE_AUTORIZACION` with the difference `OPEN_ORDER_NOT_BILLED` (UC-PAY-003 A5, without an order): no entry, no credit used, its number taken, its round submitted by the accountant. The row is `REGISTRADA`, linked to it |
| 2 | User | The authoriser either confirms it is not for an order (UC-PAY-012: it posts as the expense it is) or rejects it, and the accountant discards it (UC-PAY-015) and records the row through the form, billing its order (UC-INT-004) |

#### API Endpoint

`POST /api/v1/dte-batches/{id}/record`: synchronous. **`If-Match` required** (the batch's version). **`Idempotency-Key` required** (it posts entries and takes numbers). Body: `branchId` (UUID), `rowIds` (1 to 50 row ids of the batch, distinct). **Request limit:** 50 rows. Answer `200`: the batch's shape without `rows`, with `recorded`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01",
  "rowIds": [ "0194a1b0-1c00-7a10-8c01-0000000000r1", "0194a1b0-1c00-7a10-8c01-0000000000r5" ] }
```

**Sample Response** `200`, `ETag: "4"`

```json
{ "id": "0194a1b0-1c00-7a10-8c01-000000000d01", "version": 4, "…": "the batch's shape",
  "recorded": [ { "rowId": "…r1", "position": 1, "invoice": { "id": "…", "number": "CMP-2026-000032" } },
                { "rowId": "…r5", "position": 5, "invoice": { "id": "…", "number": "CMP-2026-000033" } } ] }
```

A refusal (E5) `422`: `{ "code": "INT_BULK_ROW_REFUSED", "params": { "row": 5, "rowId": "…r5", "reason": "PAY_CREDIT_LIMIT_EXCEEDED", "reasonParams": { "limit": 1000000, "balance": 950000, "total": 112000 } }, "fieldErrors": [], "traceId": "…" }`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `INT_ROW_NOT_READY` (409), `INT_BULK_ROW_REFUSED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-005-01 | Record the ready rows on screen | The accountant; a batch the spec imports with three ready rows of seeded suppliers and one exception | "Registrar listas (3)", the branch, "Registrar", confirm | The notice "Se registraron 3 facturas."; the three rows "Registrada", the exception untouched | The dialog's sums matched the rows; in `finally` the invoices are voided as the finance manager and the rows discarded | e2e |
| TC-INT-005-02 | Each row becomes a one-line expense invoice | Three `bulkReady` rows: two of a `GENERAL_12` supplier with a suggested cost centre, one `FPEQ` of a `PEQUENO` supplier | Record the three | `200` with three `recorded` | Each invoice `CONTABILIZADA`, one `GASTO` line on the supplier's debit account of quantity 1000 and unit price the total, its description "DTE {serie}-{número} {emisor}", the branch sent, the supplier's cost centre, no order, no stock movement; IVA credit and an IVA line on the first two, none on the third; dated each DTE's date; numbers in row order; the batch's version raised once; three `dte_import_row.record` with `mode` `BULK` and three `supplier_invoice.record` | api |
| TC-INT-005-03 | A row no longer ready refuses the request | Three `bulkReady` rows; the second's DTE then recorded by hand (UC-PAY-003) | Record the three | `409 INT_ROW_NOT_READY` with `row` 2, `status` `DUPLICADA` | No invoice for rows 1 and 3, no number taken | api |
| TC-INT-005-04 | A refusal at posting refuses the request | `bulkReady` rows: two of a supplier whose credit limit leaves room for one; then, for another request on 1 December, a row of the open previous day and a row whose date's period is closed since the read, with the current month closed too (since slice 13b a closed month alone posts late, BR-JRN-018) | Record each set | `422 INT_BULK_ROW_REFUSED` with `row` the second of that supplier, `reason` `PAY_CREDIT_LIMIT_EXCEEDED` and its `reasonParams`; then with `reason` `JRN_PERIOD_CLOSED` for the current month | Nothing recorded by either: no invoice, entry, CMP or CO number; the rows `PENDIENTE` | api |
| TC-INT-005-05 | Validation | none | No `branchId`; `rowIds` empty; 51 ids; an id twice; an id of another batch; an inactive branch; a `lines` field | `400 VALIDATION_FAILED` each | `REQUIRED`, `OUT_OF_RANGE` with `max` 50, `NOT_UNIQUE`, `REFERENCE_NOT_FOUND` on `rowIds[n]`, `REFERENCE_INACTIVE` on `branchId`, `UNKNOWN_FIELD`; nothing recorded | api |
| TC-INT-005-06 | Stale and missing version | A batch at version 3; one of its rows discarded by another user (version 4) | Record with `If-Match: "3"`; without it | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Nothing recorded | api |
| TC-INT-005-07 | Idempotent replay | Two `bulkReady` rows | The same key and body twice; the same key with another body | The stored `200` twice; `422 IDEMPOTENCY_KEY_REUSED` | Two invoices, two `CMP` and two `CO` numbers in all | api |
| TC-INT-005-08 | Permissions and tenant isolation | A batch of tenant A; a holder of `dte_import.create` without `supplier_invoice.post` | As B, record A's batch; as that holder | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `supplier_invoice.post` | Nothing saved in either tenant; `recordExpenses` without the permission refuses on its own (checked in TC-INT-004-09's api test, calling `purchasing.api.SupplierInvoices` directly) | api |
| TC-INT-005-09 | No deadlock with the company's other invoices | A bulk of rows of suppliers S1, S2, S3; at the same time a direct invoice of S3 billing an order (UC-PAY-003), a void of an invoice of S1 (UC-PAY-004) and a record of another batch's row of S2 (UC-INT-004) | All at once, several times | Each `200`, or its code, or `503` with `Retry-After` | Never a deadlock or a `500`; the suppliers' balances equal their live invoices less their posted payments (`supplier_balance_drift()` empty) | api |
| TC-INT-005-10 | Ready rows of one supplier against its limit | A supplier with limit 300 000 and balance 0; three of its `bulkReady` rows of 100 000 each, then a fourth | Record the three; then the fourth | `200`; `422 INT_BULK_ROW_REFUSED` with `reason` `PAY_CREDIT_LIMIT_EXCEEDED` | The balance 300 000 after the first request | api |
| TC-INT-005-11 | A bulk across two years (stage 2) | The test clock on 2027-01-05; rows of two suppliers dated 2027-01-04 and 2026-12-30, alternating; then two batches of four suppliers, one January first and one December first, recorded at once several times | Record the four; then both batches at once | `200`; both `200` each time | `CMP-2027-000001`, `CMP-2026-000001`, `CMP-2027-000002`, `CMP-2026-000002` in row order, the 2026 invoices recorded first (purchasing's audit events in their order); never a `503` (a deadlock: 40P01 answers `503`) | api |
| TC-INT-005-12 | A bulk of 50 rows, timed (stage 2) | 50 `bulkReady` rows over ten suppliers | Record them | `200` | Under the role's 5 s lock timeout, the time printed with the build; 50 invoices; `supplier_balance_drift()` empty | api |
| TC-INT-005-13 | A hand record and a bulk of one authorisation at once (BR-PAY-002 as widened 2026-11-28) | A bulk of two rows, the first with authorisation X; a hand invoice of X for a third supplier; the year's `CMP` counter held while both wait for it, then released, in either order; then both at once, several times | The bulk; the hand record | The bulk first: `200`, the hand `409 PAY_DUPLICATE_AUTHORIZATION`; the hand first: `201`, the bulk `422 INT_BULK_ROW_REFUSED` with `row` 1, `reason` `PAY_DUPLICATE_AUTHORIZATION` and `reasonParams` without `invoice` (the index at the insert), nothing of the bulk recorded | One invoice of X each time; never a `500`; `supplier_balance_drift()` empty | api |
| TC-INT-005-14 | The line's description: format characters and the cut (Claude's choice 2026-11-28) | A `bulkReady` row whose issuer's name holds U+202E, U+200B and U+2066, and an emoji (a surrogate pair) as the description's 200th character | Record it | `200` | The line's and the journal line's description: each format character a space, the emoji whole at the end, 200 characters | api |
| TC-INT-005-16 | A bulk row of a supplier with open orders waits (A3, slice 12c stage 3, list approved by the user 2026-12-07, the list's decision 1) | Two `bulkReady` rows: one of a supplier with an approved order no DTE matches (`OPEN_ORDERS`), one of a supplier with none | Record both in bulk; authorise the first as the approver | `200`: the first invoice `PENDIENTE_AUTORIZACION` with the one difference `OPEN_ORDER_NOT_BILLED`, the second `CONTABILIZADA`, both rows `REGISTRADA`; the authorisation `200` `CONTABILIZADA` | One entry before the authorisation, two after; drift empty | api |
| TC-INT-005-17 | A row of a supplier whose ISR is withheld at payment (BR-PAY-025; slice 14a) | An OPCIONAL_SIMPLIFICADO supplier in AUTO; a ready row of Q11 200.00 with IVA | Record in bulk | `200`; the invoice stores `isr_mode` AUTO and `isr_base` 1 000 000 | | api |
| TC-INT-005-18 | A row with IDP is ready only while `FUEL_IDP` names an account, and records its IDP (revision 17-rest stage 5) | A row of Q450.00 with IVA 43.18 and IDP 47.00; no `FUEL_IDP` account | Read the batch; name the role; read it again; record in bulk | `LISTA`, not ready, the issue `SYSTEM_ACCOUNT_MISSING` with `role` `FUEL_IDP`; then ready; `200` | The invoice: total 45 000, `idp` 4700, its line 40 300 | api |
| TC-INT-005-19 | A ready row of a supplier with an open advance (slice 14c-1 stage b, BR-PAY-032) | A ready row; its supplier's paid advance with a balance (written as the owner) | Record in bulk | `422 INT_BULK_ROW_REFUSED` with `row` 1 and `reason` `PAY_ADVANCE_CONFIRMATION_REQUIRED` | No invoice | api |
| TC-INT-005-15 | Record the rows picked on screen (the user's decision 2026-11-28, fix round of 10b) | The accountant; a batch the spec imports with three ready rows of two seeded suppliers and one exception | The header's box (the page's three ready rows), one of them unticked, "Registrar elegidas (2)", the branch, "Registrar", confirm | Only the ready rows have a box and the header's shows mixed with two of three; the dialog says it records the two picked rows and shows them alone, with one sum per supplier; the notice "Se registraron 2 facturas." | The two picked rows "Registrada" with who recorded them, the unpicked one "Lista" and the pick cleared ("Registrar listas (1)"); in `finally` the invoices are voided as the finance manager and the rows discarded | e2e |
