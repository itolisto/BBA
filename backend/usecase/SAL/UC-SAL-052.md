### UC-SAL-052: See a store-credit batch

**Goal:** Whoever prepares, applies or audits a batch sees what was sent to RR.HH. per associate, what came back, how the return was allocated and, once applied, the receipts it produced.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-048). One batch with its header, the per-associate summary of the file (the "condensado", from the immutable lines, never from the live data), the loaded return with its allocation (oldest due first, the shortfall of each associate) and, once `APLICADA`, the receipts of the application. Before the application the allocation is computed (the same function the return, UC-SAL-055, and the application, UC-SAL-056, use) and shown in each line's `allocated`; after it, `allocated` is what the stored `store_credit_application` rows paid on the line. Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | Opens a batch from UC-SAL-051 or from "Descargar planilla emitida" |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-048, BR-SAL-049, BR-APR-005

**Prototype:** V270's condensed tab after "Generar planilla" and the return's reconciliation (L29207-29216). Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit-batches/{id}` |
| 2 | System | In one read-only transaction reads the batch, its lines, its return rows, the applications and the receipts that point at it (`receipt.store_credit_batch_id`, in number order) |
| 3 | System | Builds `associates` from the lines, in customer-code order (customer code, SAP code and name, `sentGroceries`, `sentSouvenirs`, the `lines` with `saleNumber`, `group`, `instalment` of `ofInstalments`, `dueMonth`, `scheduled`, `amount` and `allocated`) and, with a return, `returnedGroceries`, `returnedSouvenirs` and the `shortfall` (sent less returned, both groups added) per associate, and `returnTotal` for the batch; reads each line's sale and customer only for their number and names |
| 4 | System | Answers `200` with the batch and its `ETag` (the version) |
| 5 | Web | The header (month, status tag, emitted by and when, applied by and when), the table per associate with, beside what was sent, what was returned and the shortfall, the totals (`returnTotal` against `total`), the actions the batch's state allows (UC-SAL-054's download; UC-SAL-055's "Cargar devolución de RR. HH."; UC-SAL-056's "Aplicar pago" for `store_credit.post`) and, applied, the receipts with a link each |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`: `404` for an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: Before a return** (at Step 3): `returnTotal`, and every associate's `returnedGroceries`, `returnedSouvenirs` and `shortfall`, are `null`; each line's `allocated` is 0. An associate the return does not list has `returnedGroceries` and `returnedSouvenirs` null and, once a return is loaded, the whole of what was sent as `shortfall`. A return of zeros stores no row, so the batch reads as here until it is closed.

**A3: Closed without deductions** (at Step 3) (UC-SAL-056 A6): `status` `APLICADA` with `received` and `returnTotal` 0, every associate's `shortfall` what was sent, `receipts` empty and `reference`, `payDate` and `bankAccountId` `null`. The web shows it as "Cerrada sin descuentos", in the header and the history (UC-SAL-051).

**A2: After the apply** (at Step 3) (BR-SAL-048): the return stays as loaded, `receipts` lists one entry per receipt (`receiptId`, `number`, `customerId`, `amount`, `status`), `reference`, `payDate`, `bankAccountId`, `received`, `appliedBy` and `appliedAt` are set and each line's `allocated` is what the application paid; a receipt's `status` is the receipt's (a voided one shows `ANULADO`, UC-SAL-010 A4) and the batch stays `APLICADA`.

#### API Endpoint

`GET /api/v1/store-credit-batches/{id}`: synchronous, read-only; `ETag` with the version (each load of the return and the apply raise it by 1). Not a list: the associates and the return rows are embedded (a few hundred). No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200`, `ETag: "2"` (an invented associate, a return loaded and not applied)

```json
{ "id": "0193…", "month": "2027-01", "status": "EMITIDA", "total": 183334, "lineCount": 2, "associateCount": 1,
  "emittedBy": "0193…", "emittedAt": "2027-02-01T15:00:00Z",
  "reference": null, "payDate": null, "bankAccountId": null, "received": null, "appliedBy": null, "appliedAt": null,
  "version": 2, "returnTotal": 173334,
  "associates": [ { "customerId": "0193…", "customerCode": "CLI-000012", "employeeCode": "DEMO-0001", "legalName": "Asociado de Prueba Uno",
                    "sentGroceries": 150000, "sentSouvenirs": 33334, "returnedGroceries": 150000, "returnedSouvenirs": 23334, "shortfall": 10000,
                    "lines": [ { "lineNo": 1, "saleId": "0193…", "saleNumber": "VTA-2026-000117", "group": "AB", "instalment": 1, "ofInstalments": 1,
                                 "dueMonth": "2027-01", "scheduled": 150000, "amount": 150000, "allocated": 150000 },
                               { "lineNo": 2, "saleId": "0193…", "saleNumber": "VTA-2026-000117", "group": "SO", "instalment": 1, "ofInstalments": 3,
                                 "dueMonth": "2027-01", "scheduled": 33334, "amount": 33334, "allocated": 23334 } ] } ],
  "receipts": [] }
```

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-052-01 | The batch before and after the return (BR-SAL-048) | Two invented associates and an emitted batch; then a return listing `DEMO-T001` only, with 100000 and 5000 | `GET /api/v1/store-credit/batches/{id}` before and after `PUT` of the return | `200` | Before: `ETag` `"1"`, `status` `EMITIDA`, `returnTotal`, `reference` and every `returned*` and `shortfall` null, no receipt, two associates in customer-code order with `sentGroceries` 100000 and `sentSouvenirs` 10000 for the first and `allocated` 0 on each line; after: `ETag` `"2"`, `returnTotal` 105000, `returnedGroceries` 100000, `returnedSouvenirs` 5000 and `shortfall` 5000 for the first, its Abarrotes line allocated 100000 and its Souvenirs line 5000 (oldest due first), and the associate the return does not list has `returned*` null, `shortfall` 20000 and `allocated` 0 | api |
| TC-SAL-052-02 | An applied batch with its receipts, and a receipt voided afterwards (UC-SAL-056, UC-SAL-010 A4) | The same batch with the whole return loaded and applied by a user with `store_credit.post` and `bank.read`; then another person voids the first associate's receipt | `GET` the batch after the application and after the void | `200` | After: `ETag` `"3"`, `status` `APLICADA`, `reference`, `payDate`, `bankAccountId`, `received` 130000, `appliedBy` the applier, `appliedAt`, `returnTotal` 130000, the lines allocated in full, two receipts `CONTABILIZADO` of 110000 and 20000 named by number as in the database; after the void the batch stays `APLICADA`, that associate's receipt shows `ANULADO`, the other stays `CONTABILIZADO`, and the allocations of the lines do not change | api |
| TC-SAL-052-03 | The lines are the snapshot of the emission, not the live data (BR-SAL-048; with TC-SAL-053-02) | An emitted batch of the two associates | `GET` the batch; an ordinary receipt of 5000 on the second associate's sale; `GET` the preview and the batch again | `200` | `lineCount` 3; each line carries `lineNo` in order, `group`, `instalment`, `ofInstalments`, `scheduled`, `amount` and `dueMonth` (Abarrotes 1 of 1 for 100000, Souvenirs 1 of 4 for 10000) and the second associate's line the sale's number; the receipt holds the invoice in the preview (one associate left, one hold) and the batch's answer stays byte-identical to the first | api |
| TC-SAL-052-04 | Tenant isolation and not found | A batch emitted in one company | `GET` its id as another company; `GET` an unknown id | `404 RESOURCE_NOT_FOUND` ×2 | The owner's `GET` answers `200` with `status` `EMITIDA` | api |
| TC-SAL-052-05 | The batch's page needs `store_credit.read` (E1) | An emitted batch | `GET` as a user with `sale.read` only; with `store_credit.prepare` only; with no session; as an applier; the id `not-a-uuid` | `403 AUTH_FORBIDDEN`; `401 AUTH_UNAUTHENTICATED`; `200`; `404 RESOURCE_NOT_FOUND` | The `403` carries `params.permission` `store_credit.read`; a user with `store_credit.read` and `store_credit.post` reads it | api |

TC-SAL-052-01 to 03 and 05 cover the batch before and after the return, an applied batch, the snapshot and the permission. The batch's `GET` is read by the tests of UC-SAL-050 and UC-SAL-053.

---
