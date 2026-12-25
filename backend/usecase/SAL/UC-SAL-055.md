### UC-SAL-055: Load RR.HH.'s return

**Goal:** The commercial manager loads what RR.HH. says it deducted, associate by associate and group by group, and sees at once how it is allocated to the invoices and what stays in arrears, before anyone applies it.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-048, BR-SAL-047; V270's reconciliation of the return, L28845-L28863). The browser reads the returned workbook (`@bba/ui` `readXlsx`, widened to pick a sheet by name: sheet `PLANILLA`) and checks it with V270's messages (L28941-L28955 are the browser's, in Spanish); the rows it sends are checked again by the server, which trusts nothing the browser did. The return **replaces the previous one whole** while the batch is `EMITIDA` (the last one counts; provisional call C4 of the list). Nothing is posted: the receipts come with UC-SAL-056. Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager (`store_credit.prepare`) |
| Trigger | "Cargar devolución de RR. HH." on an emitted batch; chooses the returned `.xlsx` |

**Preconditions:** Permission `store_credit.prepare`. The batch is `EMITIDA`.

**Postconditions (Success):**

- The batch's `store_credit_return_row` rows are exactly the loaded ones (`(batch_id, customer_id)`, `groceries`, `souvenirs`, cents), the batch's `version` one higher.
- A row with 0 in both groups is accepted and stored as no row.
- An `audit_event` `store_credit_batch.return` (INFO) with the month, the number of rows stored and the total.

**Rules:** BR-SAL-048, BR-SAL-047, BR-APR-005

**Prototype:** V270 `PlanillaBBA`'s return: each associate once, each rubro at most what was sent, allocated oldest first, an invoice that changed since sending refuses it (L28845-L28863; the messages L28941-L28955). Its `localStorage` concurrency (L29113-L29116) becomes `If-Match` and locks. Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

**Lock order:** the batch `FOR NO KEY UPDATE`; the invoices of the batch are read, not locked (a change that commits after the read is the person's to reconcile before the application).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Reads the file in the browser: the sheet `PLANILLA`, `L7` against the open batch's id, `D5` against its month, then from row 10 each row's `B` (Código SAP), `H` (Abarrotes) and `I` (Souvenirs) until the first empty `B`; converts the quetzales to cents (a value with more than two decimals stops here); shows each failure with its row |
| 2 | Web | Sends `PUT /api/v1/store-credit-batches/{id}/return` with `If-Match` and `{ "batch", "period", "rows": [ { "sap", "groceries", "souvenirs" } ] }` (`batch` and `period` are `L7` and `D5` as read; optional, checked when present) |
| 3 | System | Validates `If-Match` (E7) and the body (`rows` an array of at most 5000, each `sap` text, `groceries` and `souvenirs` whole numbers, 0 when absent; unknown fields refused; E2) |
| 4 | System | In one transaction: locks the batch, checks it is `EMITIDA` (E5) and the version (E6), then `batch` and `period` when sent (E3) and each row against the batch (E3, in the order of the rows, the first failure answers); then, for every invoice that has a line in the batch, whether it is still a live, certified candidate and not held since the emission (BR-SAL-047), else E4 |
| 5 | System | Replaces the return rows, raises the version by 1, inserts the `audit_event`. Commits |
| 6 | System | Answers `200` with the batch as UC-SAL-052 shows it (`returnTotal`, each associate's `returned*` and `shortfall`, each line's `allocated`, computed: BR-SAL-048, per associate and group, oldest due first) and the new `ETag` |
| 7 | Web | Shows the per-associate table with what was sent, what was returned and the shortfall, and "Aplicar pago" for a holder of `store_credit.post` other than the emitter (UC-SAL-056) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.prepare`.

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-048): no `rows`, more than 5000, a row that is not an object or has no `sap`, an amount that is not a whole number (a value with cents fractions, a string), an unknown field, a body that is not JSON: `400` with `fieldErrors`.

**E3: The return does not fit the batch** (at Step 4) `SAL_STORE_CREDIT_RETURN_INVALID` (BR-SAL-048): `422` with `params.reason`, `params.row` (1-based, the position in `rows`; 0 for `BATCH` and `PERIOD`) and, per reason, `sap` and `group` (`AB` or `SO`):

- `BATCH`: `batch` is not this batch's id (`row` 0);
- `PERIOD`: `period` is not the batch's month (`row` 0);
- `UNKNOWN`: a `sap` that is none of the batch's associates' SAP codes (`row`, `sap`);
- `REPEATED`: an associate twice, compared by the trimmed code (`row` of the second, `sap`);
- `NOT_CENTS`: a negative amount (`row`, `sap`, `group`);
- `ABOVE_SENT`: a group above what the batch sent that associate in it (`row`, `sap`, `group`).

**E4: An invoice changed since sending** (at Step 4) `SAL_STORE_CREDIT_INVOICE_CHANGED` (BR-SAL-048, BR-SAL-047): `409` with `params.sale` (its number): an invoice with a line in the batch (whether or not the return allocates to it) is held again whole (an ordinary receipt, an advance, an abono, a credit or debit note since the emission). Nothing is replaced; the person reconciles it (UC-SAL-057) or asks RR.HH. for another file. The application (UC-SAL-056) reads the holds again. A return that deducts nothing (every row 0) is not refused: it applies nothing, stores no row and leaves the batch to be closed without deductions (UC-SAL-056 A6, V344:zero-return). An invoice of a sent batch is not voided meanwhile (UC-SAL-004 E21), so a voided or uncertified one, which this check would refuse too, is not reached through the endpoints.

**E5: The batch is not open** (at Step 4) `SAL_STORE_CREDIT_STATUS_INVALID` (BR-SAL-048): `409` with `params.status` when the batch is `APLICADA`; it answers before the version is compared.

**E6: Stale version** (at Step 4) `VERSION_CONFLICT` (BR-SAL-048): `412` with `params.current`; another person loaded a return meanwhile.

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`: `428`.

**E8: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND`: `404` for an unknown id (also one that is not a UUID) or another company's (ADR-0004).

**E9: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`.

#### Alternative Flows

**A1: A return that replaces another** (at Step 5) (BR-SAL-048): the earlier rows are deleted and the new ones inserted in the same transaction; the version rises by 1 at each return. An associate missing from the file has no row: it returned nothing, and all it was sent stays in arrears.

**A2: Retired** (slice A3, 2026-12-15; the id is never reused): the batch's switch is removed (`SAL_STORE_CREDIT_BATCH_OFF`, retired, never reused); the batch is always on.

**A3: Allocation** (at Step 5) (BR-SAL-048): within an associate's group the returned amount fills the lines in the order due month, then the lines' numbers (sale date, sale, instalment); a line is filled up to its `amount`, the last one filled may be partial, the rest get nothing. An example: an associate sent AB lines of 20000 (2026-12) and 150000 (2027-01) and returned 160000 of Abarrotes: the first line takes 20000, the second 140000, and 10000 of the second stays in arrears.

#### API Endpoint

`PUT /api/v1/store-credit-batches/{id}/return`: synchronous; the body replaces the return whole. **`If-Match` required** (the batch's version). `Idempotency-Key` not used: the version guards it (a repeat of the same file with the old version answers `412`). Body `{ batch, period, rows }` with `rows` at most 5000 `{ sap, groceries, souvenirs }` (cents); `batch` and `period` are the workbook's `L7` and `D5`, optional, so the server checks them again when present (provisional call "T-AR A2 calls").

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"` (invented associate)

```json
{ "batch": "0193…", "period": "2027-01",
  "rows": [ { "sap": "DEMO-0001", "groceries": 150000, "souvenirs": 23334 } ] }
```

**Sample Response** `200`, `ETag: "2"`: UC-SAL-052's sample, with `returnTotal` 173334, the associate's shortfall 10000 and each line's `allocated`.

**Sample error** `422`: `{ "code": "SAL_STORE_CREDIT_RETURN_INVALID", "params": { "reason": "ABOVE_SENT", "row": 1, "sap": "DEMO-0001", "group": "SO" } }`

**Error codes:** `SAL_STORE_CREDIT_RETURN_INVALID` (422), `SAL_STORE_CREDIT_INVOICE_CHANGED` (409), `SAL_STORE_CREDIT_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-055-01 | A return and its application (BR-SAL-048, A3; with TC-SAL-056-03) | A batch of two invented associates sent `DEMO-T001` AB 100000 and SO 10000, `DEMO-T002` AB 20000 | `PUT` `DEMO-T001` AB 100000 and SO 5000, `DEMO-T002` AB 20000 | `200`; the batch's version 2 | A second return and a second application on the applied batch answer `409 SAL_STORE_CREDIT_STATUS_INVALID` | api |
| TC-SAL-055-02 | A second return replaces the first, and each load is audited (A1, BR-SAL-048) | An emitted batch of the two associates | `PUT` the whole return; `PUT` another with `DEMO-T001` 5 and 0 and `DEMO-T002` 0 and 0; `PUT` `{"rows":[]}` | `200` each, `ETag` `"2"`, `"3"`, `"4"` | The rows stored are exactly the last file's (a row of 0 and 0 is stored as no row, an empty file stores none and `returnTotal` is null); the batch's version moves once per load; one `store_credit_batch.return` audit event per load on the `STORE_CREDIT_BATCH`, with `month`, `rows` (2, 1, 0) and `total` (130000, 5, 0) and none of the replaced rows | api |
| TC-SAL-055-03 | Every reason (E3) and versions, permission, replacement (E6, E1, A1) | The same emitted batch | A row above what was sent in AB and in SO; a `sap` `DEMO-9999`; the same `sap` twice; a negative amount; a `batch` of another batch; a `period` `2020-01`; `If-Match: "99"`; as a user with `store_credit.post` only; then two returns in turn | `422 SAL_STORE_CREDIT_RETURN_INVALID` with `ABOVE_SENT`, `ABOVE_SENT`, `UNKNOWN`, `REPEATED`, `NOT_CENTS`, `BATCH`, `PERIOD`; `412 VERSION_CONFLICT`; `403 AUTH_FORBIDDEN`; `200` ×2 | Only the last return's rows remain in `store_credit_return_row` | api |
| TC-SAL-055-04 | An invoice changed, or held again, since the batch was sent refuses the return (E4, BR-SAL-047) | An emitted batch; a credit note of Q50.00 authorised on a sale of it; in another company an ordinary receipt on a sale of the batch | `PUT` a return that lists only the other associate; in the first company reconcile the sale (UC-SAL-057), load and apply what was sent on it, then what it still owes | `409 SAL_STORE_CREDIT_INVOICE_CHANGED`; `200`; `422 SAL_RECEIPT_ABOVE_BALANCE`; `200` | `params.sale` is the number of the noted or held sale though the return does not allocate to it; the earlier return and the version stand; the preview holds the noted sale `CHANGED`, liftable | api |
| TC-SAL-055-05 | An applied batch takes no return, whatever the version (E5) | A batch applied | `PUT` a return with `If-Match` the current version and with 99 | `409 SAL_STORE_CREDIT_STATUS_INVALID` | `params.status` `APLICADA`; the state is checked before the version; the return, the version and the audit events stand | api |
| TC-SAL-055-06 | The batch's version guards the return (E6) | An emitted batch | `PUT` with `If-Match` 99; without it; with 1; again with 1 after another load | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED`; `200` | `params.current` 1, then 2; nothing is stored by a refused load; the accepted one answers `ETag` `"2"`; the answers never carry `SAL_STORE_CREDIT_BATCH_OFF` (no switch) | api |
| TC-SAL-055-07 | The body, the permission, the company and the audit of a return (E2, E1, A1) | An emitted batch; a second company | `PUT` bodies `{}`, `rows` not a list, a row not an object, no `sap`, an amount as text or with decimals, a field `x` in a row or in the body, 5001 rows; a body that is not JSON; as `store_credit.post` only; with no session; as the second company; of an unknown id and of `not-a-uuid` | `400 VALIDATION_FAILED`; `400 MALFORMED_REQUEST`; `403 AUTH_FORBIDDEN`; `401 AUTH_UNAUTHENTICATED`; `404 RESOURCE_NOT_FOUND` | Nothing is stored and no event written by a refusal; the `403` carries `params.permission` `store_credit.prepare`; one good load leaves version 2 and one `store_credit_batch.return` event by a `USER` with `rows` 1 and `total` 1, and none in the other company | api |
| TC-SAL-055-08 | Two returns at once leave one (R-36, BR-SAL-048) | An emitted batch; two people with `store_credit.prepare` holding the same version | Two `PUT` at once with different files, repeated in two companies | `200` and `412 VERSION_CONFLICT` | Exactly one succeeds and the return stored is the winner's whole file, never a mix; the version moves once and one audit event is written | api |

---
