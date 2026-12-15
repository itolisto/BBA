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

**A1: Before a return** (at Step 3): `returnTotal`, and every associate's `returnedGroceries`, `returnedSouvenirs` and `shortfall`, are `null`; each line's `allocated` is 0. An associate the return does not list has `returnedGroceries` and `returnedSouvenirs` null and, once a return is loaded, the whole of what was sent as `shortfall`.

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
| TC-SAL-052-04 | Tenant isolation and not found | A batch emitted in one company | `GET` its id as another company; `GET` an unknown id | `404 RESOURCE_NOT_FOUND` ×2 | The owner's `GET` answers `200` with `status` `EMITIDA` | api |

The other api test cases designed for this use case (the batch before and after the return, an applied batch, the snapshot, the permission) are the backlog item "A2 api test cases designed and not built". The batch's `GET` is read by the tests of UC-SAL-050 and UC-SAL-053.

---
