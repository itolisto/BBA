### UC-INT-004: Record a row as a supplier invoice

**Goal:** The accountant records a received DTE as the company's supplier invoice, with its lines, its accounts, and the order it bills when there is one, without typing what SAT already says.

**Description:** From a `LISTA` or `CON_OC` row, the web opens the invoice form of UC-PAY-003 prefilled from the row: the supplier its NIT names, the DTE's series, number and authorisation, the invoice date (the DTE's issue date), "Crédito fiscal IVA" as the supplier's regime and the type allow it, and, for a `CON_OC` row with one order, the order with its pending lines (UC-PAY-003 A1); with no order, one `GASTO` line of the total on the supplier's debit account, which the user may change, split or turn into inventory lines. Those fields are read-only on the form but the lines, the branch, the dimensions and the notes. The endpoint takes the body of UC-PAY-003 unchanged; under the row's lock the system analyses the row again (BR-INT-004), checks that the body is the row's DTE (the supplier, series, number, authorisation, date and total, BR-INT-005; slice 11a-1, designed and built 2026-11-28: also the DTE type, which the form prefills from the row read-only), records the invoice through `purchasing.api.SupplierInvoices.record` in the same transaction (UC-PAY-003's rules applied unchanged: its posting, its stock, its order, its duplicate and credit checks, its audit), and links the row to the invoice (`REGISTRADA`). At commit the database's agreement check ("Triggers and checks") proves the link again; since slice 11a-1 stage 2 (migration `int_dte_row_invoice_type`, the coordinator's call 2026-11-30) it also compares the invoice's DTE type and the NIT the invoice copied at recording with the row's. **Slice 12b** (designed 2026-12-02): the invoice is recorded by UC-PAY-003's own code, so its inventory lines post to their products' inventory accounts, fixed under the products' locks, with the items' business lines (UC-PAY-003, "Revision 12b"); nothing else of this use case changes.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar" on a row of the batch's page; checks the prefilled invoice form; "Contabilizar"; confirms |

**Preconditions:** Permissions `dte_import.read`, `dte_import.create`, `supplier_invoice.read` and `supplier_invoice.post`, and those of UC-PAY-003's pickers. The row is `LISTA` or `CON_OC` now.

**Postconditions (Success):** UC-PAY-003's postconditions (the invoice `CONTABILIZADA`, its entry, stock movements, the order's status, the supplier's balance, the `audit_event` `supplier_invoice.record` written by purchasing and the ledger's `journal_entry.post`); the row `REGISTRADA` with `invoice_id`, `recorded_at`, `recorded_by` and its `version` one higher; the batch's `version` one higher; an `audit_event` `dte_import_row.record` (INFO) with the batch, the row's position, the DTE's NIT, series and number, the invoice's number, `mode` `ONE`, and since the 10b fix round `vat` (the IVA the invoice posted), `fileVat` (the file's, or `null`) and `vatDiffers`.

**Revision 17-rest (designed 2026-12-10, web only; BR-INT-010):** for a row with lines (`lineCount` above 0), the form's lines are prefilled from UC-INT-011's answer in place of the one `GASTO` line: the resolved goods lines grouped by item and price per base unit, each an `INVENTARIO` line of that item in its base unit (`UNIDAD`, factor 1, BR-PUR-008) with the summed base quantity and that price; an unresolved goods line an empty `INVENTARIO` line with the supplier's description, quantity and total shown beside it, for the person to complete; and the service lines with every other unresolved total, when any, one `GASTO` line of their sum on the supplier's debit account (so the form's total is the row's whenever a line is not resolved). A `CON_OC` row keeps A1's order first; the lines are offered on "Usar el detalle del XML". The endpoint, its body, its checks and UC-PAY-003's record are unchanged: the person still checks the form and "Contabilizar" posts only what it shows; a one-cent difference the lines carry (BR-INT-009) is shown as the form's difference and corrected by the person (E4). Its e2e test case (TC-INT-004-20) is added with stage 4, which builds it.

**Revision 17-rest stage 5 (the user's decision 4 of 2026-12-10; BR-TAX-030 provisional on a-66, BR-INT-005 as revised):** a row with IDP is no longer an exception (`IDP_PRESENT` lifted): it is prefilled with its IDP (read-only, as the other DTE fields) and its one direct line is the total less the IDP; a row with lines leaves each line's IDP out of the expense line it groups (UC-INT-011's resolved price is the line's total less its IDP already). The body's `idp` (UC-PAY-003 as revised) must be the row's, 0 when the file gives none (E4, `field` `idp`, after `total`); the invoice then posts the IDP to the role `FUEL_IDP`, whose missing account is UC-PAY-003's E11 passed through. The database's row-invoice agreement (`dte_import_row_invoice_check`) compares the IDP too. The DTE above the form shows the IDP when above 0.

**Revision 19a stage 2 (text only):** the record goes through UC-PAY-003's own parser and record (`purchasing.api.SupplierInvoices`), so an `ACTIVO_FIJO` line typed on the form inherits its checks (whole units 1 to 100, an active class's asset account, BR-AST-007) and its posting creates the line's pending assets (BR-AST-005, UC-AST-004).

**Rules:** BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003, BR-APR-005, BR-TAX-030; and, through purchasing, every rule of UC-PAY-003's `**Rules:**` line, unchanged

**Revision, slice 14a (2026-12-10):** A row of a supplier BR-PAY-025 covers records through UC-PAY-003 with its `isr_mode` and `isr_base` (the code is purchasing's own); the ISR is withheld later, at the invoice's payment (UC-PAY-008). TC-INT-004-10.

**Prototype:** "Conciliar" (the modal of the order, classification and debit account) and "Contabilizar revisadas" of `VISTAS.partidasMasivasSAT` (L8121-8124, L8148-8149). Deliberate differences: rows of "Prototype parity".

**Lock order:** the batch → the row → UC-PAY-003's order ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Registrar" on a `LISTA` or `CON_OC` row; the page "Registrar DTE como factura" (`/integraciones/dte-recibidos/{id}/filas/{rowId}/registrar`) shows the invoice form prefilled from the row, with the row's DTE above it (NIT, issuer, type, series, number, date, total, IVA) and the form's total against the DTE's; the user picks the branch, checks or changes the lines, clicks "Contabilizar" and confirms |
| 2 | Web | Sends `POST /api/v1/dte-batches/{id}/rows/{rowId}/record` with UC-PAY-003's body, `If-Match` the row's version and an `Idempotency-Key` |
| 3 | System | Checks `supplier_invoice.post` (E1); validates the body as UC-PAY-003 does (`SupplierInvoices.parse`, its E2) and computes its total from its lines (BR-PAY-009) |
| 4 | System | In one transaction: locks the batch (E2: not found) and the row of that batch `FOR NO KEY UPDATE` (E2); checks the row's version (E5); analyses the row again (`ReceivedDteChecks.check`); it must be `LISTA` or `CON_OC` (E3) |
| 5 | System | Checks the body is the row's DTE (E4): `supplierId` the supplier its NIT names; `dteSeries` and `dteNumber` the row's ignoring case; `dteAuthorization` the row's (required when the row has one; refused when it has none); `invoiceDate` the row's `issue_date`; the total of the lines the row's `total`; slice 11a-1 (designed and built 2026-11-28): `dteType` the row's `dte_type` (`FACT`, `FCAM` or `FPEQ`; prefilled on the form, read-only; TC-REP-001-12); `vatCredit` false when the DTE is an `FPEQ` (a small taxpayer's invoice gives no IVA credit, BR-TAX-016, whatever the supplier's regime on record) and when SAT's file gives the IVA as 0 (the user's decision 2026-11-28; a file without the IVA, `vat` `null`, is never a reason). Any other difference between the IVA the invoice will compute and the file's is allowed, and recorded in the audit event (step 7) |
| 6 | System | Records the invoice through `SupplierInvoices.record` (UC-PAY-003 steps 4 to 12 in this transaction, with its own locks, checks and audit event; its refusals answer unchanged, E6) |
| 7 | System | Sets the row `REGISTRADA` with the invoice (a conditional update on its version), raises the batch's `version`; inserts the `audit_event` `dte_import_row.record`; answers `200` with the row's shape (its `invoice` the new one) and `ETag` the row's version |
| 8 | Web | Shows "Se contabilizó la factura {número} con la partida {partida}." and returns to the batch's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.create`: `403` with `params.permission` = `dte_import.create`; with it but without `supplier_invoice.post` (checked by the service, as UC-SAL-003 E17 checks `bank.read`, and again by `SupplierInvoices.record`): `403` with `params.permission` = `supplier_invoice.post` |
| 2 | Web | "Registrar" is shown only to a holder of both |

**E2: Batch or row not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch or the row does not exist, belongs to another tenant, is not a UUID, or the row is of another batch: `404` |

**E3: The row cannot be recorded now** (at Step 4) `INT_ROW_STATUS_INVALID` (BR-INT-004, BR-INT-005, BR-PAY-002, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row's analysis now is not `LISTA` or `CON_OC`: discarded, recorded with a live invoice, annulled in SAT, already recorded by hand (`DUPLICADA`), an exception, or its supplier blocked. Answers `409` with `params.status` and `params.issues` (their codes); nothing is saved. Also after step 6, with the supplier still locked, when another live invoice records the DTE: `DUPLICADA` with `DUPLICATE_INVOICE`; the transaction rolls back (stage 2). Since the fix round of 10b purchasing itself refuses another live invoice of the authorisation (`PAY_DUPLICATE_AUTHORIZATION`, E6, BR-PAY-002 as widened), so this second line is not reached by any known interleaving |
| 2 | Web | Says why with the state's text, and reloads the batch |

**E4: The invoice is not the row's DTE** (at Step 5) `INT_ROW_MISMATCH` (BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field of the body differs from the row: answers `422` with `params.field` (`supplierId`, `dteSeries`, `dteNumber`, `dteAuthorization`, `invoiceDate`, `total`, since slice 17-rest stage 5 (2026-12-10; BR-TAX-030, provisional on a-66) `idp`, since slice 11a-1 (built 2026-11-28) `dteType`, or `vatCredit`, the first in that order; `vatCredit` true on an `FPEQ` or when the file gives the IVA as 0) and `params.expected` (the row's value: an id, the text, a date or cents); nothing is saved and no number is taken. Also, after step 6 with the supplier still locked, when the supplier's NIT read under its lock is no longer the row's (it changed after the analysis): `supplierId` with `expected` the supplier the NIT names now, or `null`; the transaction rolls back (stage 2) |
| 2 | Web | The prefilled fields are read-only (since slice 17-rest stage 5 (2026-12-10; BR-TAX-030, provisional on a-66) the IDP too), so only the lines' total can differ: the form shows the difference against the DTE's total (the lines' and the IDP) before "Contabilizar" is enabled |

**E5: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` is not the row's version (it was recorded, discarded or found annulled since): `412 VERSION_CONFLICT`; missing: `428 VERSION_REQUIRED`; nothing is saved |
| 2 | Web | Reloads the batch and asks the user to review |

**E6: Purchasing refuses the invoice** (at Step 6) `VALIDATION_FAILED`, `PAY_SUPPLIER_NOT_ACTIVE`, `PAY_WITHHOLDING_NOT_AVAILABLE`, `PAY_VAT_CREDIT_NOT_ALLOWED`, `PAY_ORDER_NOT_OPEN`, `PAY_QUANTITY_ABOVE_PENDING`, `PAY_DUPLICATE_INVOICE`, `PAY_DUPLICATE_AUTHORIZATION`, `PAY_CREDIT_LIMIT_EXCEEDED`, `PAY_SYSTEM_ACCOUNT_MISSING`, `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE`, `INV_MOVEMENT_BEFORE_LAST` (BR-PAY-002, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-PAY-003's error flows E2 to E13, E16 and (since the 10b fix round) E17, unchanged, with their statuses and params (a supplier stopped since the analysis, read under its lock; the same DTE recorded by hand at the same moment, refused by BR-PAY-002's checks or indexes: by its series and number, or by its authorisation whatever the supplier, `PAY_DUPLICATE_AUTHORIZATION` without `params.invoice` when the index refused it at the insert). The whole transaction rolls back: no invoice, entry, movement or number, the row `PENDIENTE` Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the code's text as the invoice form does, keeping the form's values |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-003 E14: the same key and body answer the stored `200` again, with no second invoice, entry, movement or number |

**E8: Waited too long for a lock** (at Steps 4 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another writer of the batch (a bulk record, an import that annuls one of its rows), or of the order, the supplier, the counters or the period, holds its lock past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A `CON_OC` row** (at Step 1) (BR-PUR-004, BR-PUR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With one suggested order, the form comes with that order picked (UC-PAY-003 A1); with several, "Facturar una OC" offers them first; the user may also bill another open order of the supplier or none |
| 2 | System | Step 6 bills the order as UC-PAY-003 does; the row's link and audit are the same |

**A2: Recorded again after its invoice was voided** (at Step 4) (BR-PAY-002, BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `REGISTRADA` row whose invoice is `ANULADA` (UC-PAY-004) is analysed as pending; recording it links the new invoice in place of the voided one (the database allows it only then); the audit event names both numbers |

**A3: The supplier is unknown** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On an `EXCEPCION` row with `SUPPLIER_UNKNOWN`, a holder of `supplier.create` clicks "Crear proveedor": the suppliers' list opens searched by the NIT, from which "Nuevo proveedor" (UC-SUP-003) is reached; once the supplier is approved (UC-SUP-005, UC-SUP-006), the row is `LISTA` or `CON_OC` on the next read. The supplier is never created by the import or the record |

**A4: The invoice waits for an authorisation** (at Step 6) (BR-INT-005 as revised, BR-PAY-021; slice 12c stage 3, list approved by the user 2026-12-07, c-63 a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice bills an order and differs from it (UC-PAY-003 A5): it is recorded `PENDIENTE_AUTORIZACION`, and the row is `REGISTRADA`, linked to it, as with a posted invoice. A waiting invoice is live for the analysis (UC-INT-003: the row is `REGISTRADA`, it cannot be discarded, E4 of UC-INT-006) |
| 2 | System | Once the invoice is discarded (UC-PAY-015), the row is analysed as pending again, as after a void (A2), and recorded again in its place; once authorised (UC-PAY-012), nothing changes for the row |

#### API Endpoint

`POST /api/v1/dte-batches/{id}/rows/{rowId}/record`: synchronous. **`If-Match` required** (the row's version; the page sends it itself, `header: { 'If-Match': … }`, since the web's interceptor keys a version by the path's `id`, which here is the batch's, `web/CLAUDE.md`, "API client"). **`Idempotency-Key` required** (it posts an entry, moves stock and takes numbers). Body: exactly UC-PAY-003's (`UseCase-PAY.md`, UC-PAY-003, "API Endpoint"), validated by purchasing. Answer: `200` with the row's shape and `ETag`; the invoice is read at `GET /api/v1/supplier-invoices/{invoice.id}` (UC-PAY-002).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** (row 1 of UC-INT-003's sample)

```json
{ "supplierId": "0193c1a0-2b00-7a10-8c01-000000000s04", "dteSeries": "A1B2C3D4", "dteNumber": "1234567890",
  "dteAuthorization": "a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b", "invoiceDate": "2026-11-03",
  "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "vatCredit": true,
  "lines": [ { "kind": "GASTO", "description": "Servicio de limpieza de oficinas, noviembre",
               "accountId": "0193a5c2-8a00-7b10-9c01-0000000006e3", "quantity": 1000, "unitPrice": 112000 } ] }
```

**Sample Response** `200`, `ETag: "2"`: the row with `version` 2, `status` `REGISTRADA`, `bulkReady` false, `invoice` `{ "id": "…", "number": "CMP-2026-000031", "status": "CONTABILIZADA" }`, `recordedAt`, `recordedBy`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `INT_ROW_STATUS_INVALID` (409), `INT_ROW_MISMATCH` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), UC-PAY-003's codes (`PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_WITHHOLDING_NOT_AVAILABLE` (422), `PAY_VAT_CREDIT_NOT_ALLOWED` (422), `PAY_ORDER_NOT_OPEN` (409), `PAY_QUANTITY_ABOVE_PENDING` (422), `PAY_DUPLICATE_INVOICE` (409), `PAY_DUPLICATE_AUTHORIZATION` (409), `PAY_CREDIT_LIMIT_EXCEEDED` (422), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `INV_MOVEMENT_BEFORE_LAST` (409)), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

The tests of the change to `purchasing` (`purchasing.api.SupplierInvoices.parse` and `record`) are written here and under UC-INT-005, not under UC-PAY-003, whose built status does not change: UC-PAY-003's own test cases still cover its rules, and these prove the same rules hold when integrations records.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-004-01 | Record a row through the prefilled form on screen | The accountant; a batch the spec imports with a ready row of a seeded active `GENERAL_12` supplier with a debit account | "Registrar" on the row; the branch; "Contabilizar", confirm | The notice with the CMP and the entry's numbers; the batch's page with the row "Registrada" and its invoice's link | The form came with the supplier, series, number, authorisation and date read-only and one Gasto line of the total; in `finally` the invoice is voided as the finance manager and the row discarded | e2e |
| TC-INT-004-02 | The row is linked and the invoice is UC-PAY-003's | A `LISTA` row of a `GENERAL_12` supplier with 30 credit days | The sample request with `If-Match: "1"` | `200`, `ETag: "2"` | The row `REGISTRADA` naming the invoice; the invoice `CONTABILIZADA` with the row's series, number, authorisation and date, `dueDate` + 30, its `CO` entry (expense 100000, IVA 12000, payables 112000), `supplier_balance` raised; the batch's version raised; one `dte_import_row.record` INFO with `mode` `ONE` and the invoice's number, and purchasing's `supplier_invoice.record` and the ledger's `journal_entry.post` | api |
| TC-INT-004-03 | A `CON_OC` row bills its order | An approved order of one `GASTO` line pending 112 000; its supplier's row of total 112 000 | The body with `purchaseOrderId` and the `orderLineNo` at its pending quantity | `200` | The order `FACTURADA`; the row `REGISTRADA` (an order's inventory lines and their `COMPRA` movements are UC-PAY-003's own path through the same `record`, tested by TC-PAY-003-02, 06, 07) | api |
| TC-INT-004-04 | The body must be the row's DTE (BR-INT-005) | A `LISTA` row with an authorisation; an `FPEQ` row of a `GENERAL_12` supplier | Another active supplier; series `X`; number `1`; `dteAuthorization` absent; another authorisation; the date a day before; lines totalling 111 999; on the `FPEQ` row `vatCredit` true; the series and number in lower case | `422 INT_ROW_MISMATCH` with `field` and `expected` seven times (`vatCredit` with `expected` false); `200` for the last | Nothing saved and no number taken by the refusals (the next invoice takes the number they would have) | api |
| TC-INT-004-05 | Rows that cannot be recorded | Rows `DESCARTADA`, `REGISTRADA` (live invoice), `ANULADA_SAT`, `DUPLICADA`, `BLOQUEADA` (pending supplier), and a `LISTA` row with IDP 100 | Record each with a body of its DTE, the IDP row's without its IDP | `409 INT_ROW_STATUS_INVALID` with `status` and `issues` five times; the IDP row `422 INT_ROW_MISMATCH` with `field` `idp`, `expected` 100 (since slice 17-rest stage 5 (2026-12-10; BR-TAX-030, provisional on a-66); an `EXCEPCION` until then) | Nothing saved | api |
| TC-INT-004-06 | Purchasing's refusals pass through unchanged | `LISTA` rows; then, before recording: the supplier blocked; its credit limit below its balance plus the total; the period of the date closed, and since slice 13b the current month's too (refused for the current month); the line's account requiring a project; the same DTE recorded by hand (UC-PAY-003) with another authorisation | Record each | `409 INT_ROW_STATUS_INVALID` with `BLOQUEADA` for the blocked supplier (the analysis sees it first; a block between the analysis and purchasing's lock answers `422 PAY_SUPPLIER_NOT_ACTIVE`); `422 PAY_CREDIT_LIMIT_EXCEEDED`; `409 JRN_PERIOD_CLOSED`; `422 JRN_LINE_DIMENSION_REQUIRED`; `409 INT_ROW_STATUS_INVALID` with `DUPLICADA` | No invoice, entry or number for any; the rows `PENDIENTE`, versions unchanged | api |
| TC-INT-004-07 | Stale and missing version | A `LISTA` row read at version 1, then discarded by another user (version 2) | Record with `If-Match: "1"`; without `If-Match` | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Nothing saved | api |
| TC-INT-004-08 | Idempotent replay | A `LISTA` row | The same key and body twice; the same key with another body; no key | The stored `200` twice, one invoice; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One invoice, one entry, one `CMP` and one `CO` number, one `dte_import_row.record` | api |
| TC-INT-004-09 | Permissions | A holder of `dte_import.create` without `supplier_invoice.post`; the auditor | Record a row as each | `403 AUTH_FORBIDDEN` with `supplier_invoice.post`; `403` with `dte_import.create` | Nothing saved; `SupplierInvoices.record` called without `supplier_invoice.post` refuses on its own (checked in this test case's api test, calling `purchasing.api.SupplierInvoices` directly; no unit test in purchasing) | api |
| TC-INT-004-10 | Tenant isolation | A batch and a row of tenant A | As a user of B: record A's row; record B's row under A's batch id; B's row with A's supplier in the body | `404 RESOURCE_NOT_FOUND` twice; `422 INT_ROW_MISMATCH` with `field` `supplierId` (A's supplier is not B's, so purchasing would answer `REFERENCE_NOT_FOUND` after) | Nothing saved in either tenant | api |
| TC-INT-004-11 | Concurrency and no deadlock | Two `LISTA` rows of one batch, of suppliers S1 and S2; a direct invoice of S2 (UC-PAY-003) | The same row recorded twice at once (two keys); then one row recorded, a bulk of the batch's other ready rows (UC-INT-005) and the direct invoice at once, several times; the same DTE recorded by hand meanwhile, by its series and number, then by its authorisation with another series | One `200` and one `412` (or `409 INT_ROW_STATUS_INVALID`); all three succeed in some order or answer their codes; `409 PAY_DUPLICATE_INVOICE`, then (since the 10b fix round, purchasing's E17) `409 PAY_DUPLICATE_AUTHORIZATION` naming the hand invoice | Never a deadlock or a `500`; the rows and the invoices consistent | api |
| TC-INT-004-12 | Recorded again after its invoice was voided | A row recorded, its invoice voided (UC-PAY-004) | `GET` the batch; record it again | The row `LISTA` with the voided invoice in `invoice`; `200` | The row names the new invoice; the audit event names both numbers; as the owner role, relinking a row whose invoice is live is refused | api |
| TC-INT-004-13 | The database keeps the row and its invoice together | A recorded row | As the owner role: the row linked to an invoice of another supplier, series, number, date, total or authorisation; to a voided invoice; a second row naming the same invoice; the row `REGISTRADA` without `invoice_id` | The database refuses each at commit or at once | `dte_import_row_invoice_key` and the deferred agreement check name the failure | api |
| TC-INT-004-14 | What the commit-time check refuses is a code first (stage 2) | A row recorded, its invoice voided, then its supplier's NIT changed; then another supplier with the row's NIT | Record it again with the old supplier; then with the old supplier once another has the NIT; then with the new one | `409 INT_ROW_STATUS_INVALID` `EXCEPCION` with `SUPPLIER_UNKNOWN`; `422 INT_ROW_MISMATCH` with `supplierId` and `expected` the new supplier; `200` | Never a `500` from `dte_import_row_invoice_check`; the race of the NIT changed while the record waits for the supplier's lock is TC-INT-004-11 (`422 INT_ROW_MISMATCH`, `expected` `null`) | api |
| TC-INT-004-15 | A hand record and a DTE record of one authorisation at once (BR-PAY-002 as widened 2026-11-28) | Suppliers S1 (the row's) and S2; the year's `CMP` counter held while both records wait for it, then released, in either order; then both at once, several times | Record the row with authorisation X; record X by hand for S2 (UC-PAY-003) | The first `200` (or `201`), the other `409 PAY_DUPLICATE_AUTHORIZATION` without `params.invoice` (the index at the insert); the row `REGISTRADA`, or `PENDIENTE` when the hand record won | One invoice of X each time; never a `500`; `supplier_balance_drift()` empty | api |
| TC-INT-004-16 | No IVA credit the DTE gives as 0, and the IVA on record (the user's decision 2026-11-28) | `LISTA` rows of a `GENERAL_12` supplier with `vat` 0, `vat` `null` and `vat` 11 999 | Record the first with `vatCredit` true, then false; the second with `vatCredit` true; the third with `vatCredit` true | `422 INT_ROW_MISMATCH` with `field` `vatCredit` and `expected` false, no number taken; `200`; `200`; `200` | Each `dte_import_row.record` has `vat` (0, 12000, 12000), `fileVat` (0, `null`, 11999) and `vatDiffers` (false, false, true) | api |
| TC-INT-004-17 | The database compares the row's NIT with its supplier's and with the NIT its invoice copied (slice 11a-1 stage 2, BR-INT-005) | A `LISTA` row and an invoice of its DTE, the invoice's copied `supplier_nit` forged to another NIT as the owner role (its guard and check lifted for that one statement); a second row and its untouched invoice; a third row and its invoice, whose supplier's NIT then changes | As the owner role: link each row to its invoice | The first and the third refused at commit, each row still `PENDIENTE`; the second linked | The deferred agreement check names each failure: the first only by the copied-NIT clause (the supplier's NIT still matches), the third only by the supplier's-NIT clause (the copy still matches) | api |
| TC-INT-004-18 | A received DTE recorded with a product not for purchase (revision 12a-2, stage 2; UC-PAY-003 E19 through UC-INT-004) | A ready row recorded with an inventory line of a good turned off | Record it | `422 INV_PRODUCT_NOT_FOR_PURCHASE` | The row stays ready | api |
| TC-INT-004-19 | A row recorded as a waiting invoice, and freed by its discard (A4, slice 12c stage 3, list approved by the user 2026-12-07) | A DTE of Q1,232.00 of a supplier with an approved order of one expense line at Q1,120.00 | Record the row billing the order's line at the DTE's price; discard the row; discard the invoice (UC-PAY-015); record the row again as an expense | `200` `REGISTRADA` with the invoice `PENDIENTE_AUTORIZACION`; `409 INT_ROW_STATUS_INVALID`; `200`; `200` with a new invoice `CONTABILIZADA` | No entry for the waiting invoice; drift empty; the analysis says `REGISTRADA` while it waits, pending after the discard (its invoice `DESCARTADA`); the row names the new invoice; the order `APROBADA` | api |
| TC-INT-004-20 | The form prefilled from the XML's lines (revision 17-rest, BR-INT-010) | The accountant; an equivalence the spec saves for one goods line; an XML the spec imports with that line, an unmapped goods line and a service line | Open "Registrar" on the row | The mapped line an inventory line of its item; the unmapped one empty with the supplier's line beside it; one expense line of the unmapped and service totals | Nothing recorded; in `finally` the equivalence removed and the row discarded; not run (written for the orchestrator's e2e gate) | e2e |
| TC-INT-004-21 | A row with IDP is recorded with it, outside the expense line and the IVA (revision 17-rest stage 5, BR-TAX-030) | A `LISTA` row of Q450.00 with IVA 43.18 and IDP 47.00 | Record it with `idp` 4600 and the total kept; with `idp` 4700 while `FUEL_IDP` names no account; with the role named | `422 INT_ROW_MISMATCH` with `field` `idp`, `expected` 4700; `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `FUEL_IDP`; `200` | The invoice: total 45 000, `idp` 4700, IVA 4318; its entry expense 35 982, `FUEL_IDP`'s account 4700 (the tests' 612010128), IVA 4318, payables 45 000 | api |
