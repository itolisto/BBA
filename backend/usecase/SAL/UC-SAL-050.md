### UC-SAL-050: The month's preview: what RR.HH. would be asked to deduct

**Goal:** Whoever prepares the store credit sees, before emitting, what the month's batch would hold: per associate the Abarrotes and the Souvenirs due, the arrears, and the invoices left out and why.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-047, BR-SAL-048; V270's tab "Condensado para RR. HH.", L29207-29210). A live computation over the plans of UC-SAL-049, never stored: for the month, each associate's schedule lines due on or before it, less what the live batch receipts and the reconciliations have already applied (BR-SAL-048), cut to what each invoice still owes, the invoices held out (BR-SAL-047) and the flag `canEmit`. Since slice A3 removed slice 20f there is no other recovery of the associate's credit and no switch: every live certified `CREDITO` sale of a `SOCIO` with a plan row is in the computation. The month's batch, once emitted, is UC-SAL-052's snapshot; this preview goes on being computed from the live data. Served by `sales`. One operation per use case (`scripts/contract-check.py`): the task list's UC-SAL-050 ("the month, the batches") is UC-SAL-050, UC-SAL-051 and UC-SAL-052.

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | Opens the tab "Condensado para RR. HH." of "Descuentos por planilla" or changes its month |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-047, BR-SAL-048, BR-APR-005

**Prototype:** V270 `PlanillaBBA`'s condensed tab: the month, the tiles and the arrears note (L29207-29209), the holds in a `<details>` (L29210). Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)" in `UseCase-SAL.md`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit-batches/preview?month=` |
| 2 | System | Validates `month` (`YYYY-MM`, not before 2026-01, once; default the current month in Guatemala; E2) |
| 3 | System | In one read-only transaction reads the plans of live `CREDITO` sales of `SOCIO` customers that are `EMITIDA` and `CERTIFICADO` (BR-SAL-011), with a `first_month` on or before `month` and computes, per plan, the held reasons (BR-SAL-047) and the schedule lines due on or before `month` less the applications and outside amounts (BR-SAL-048), cut to the invoice's outstanding receivable (the newest instalments first); an invoice with nothing outstanding is settled: no line and no hold; reads the batch of that month (`id`, `status`) or none, the last emitted month and the unapplied batch |
| 4 | System | Groups the sendable lines per associate in customer-code order: Abarrotes, Souvenirs and their total, the arrears (the part due before the month) and `lineCount`, the number of instalments; a Souvenirs part waiting (BR-SAL-047) has no schedule line, so it is left out of its associate's figures and listed in `holds` with the part `SOUVENIRS`, a held invoice whole with `WHOLE` |
| 5 | System | Answers `200` with `month`, `batch` (`{ id, status }` or `null`), `canEmit`, `associates`, `totals` and `holds` |
| 6 | Web | The tiles (Abarrotes, Souvenirs, total, associates) and the arrears note, the table per associate (Código SAP, Asociado, Abarrotes, Souvenirs, Total, Mora, Facturas), the holds in a `<details>` with their reasons and "Conciliar" (UC-SAL-057) for a holder of `store_credit.prepare` when `liftable` is true, and "Generar planilla para RR. HH. (.xlsx)" (UC-SAL-053) enabled by `canEmit`; with a batch "Descargar planilla emitida" (UC-SAL-054) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`: a `month` not `YYYY-MM`, before 2026-01 or repeated: `400` with `params.param` = `month`. Other parameters are ignored.

#### Alternative Flows

**A1: `canEmit`** (at Step 3) (BR-SAL-048): `true` only when the month has no batch, no batch is `EMITIDA`, `month` is after the last emitted month, `month` is not after the current month in Guatemala and there is at least one associate with something due. A false `canEmit` is no error: the page shows why from the other fields (`batch`, the totals). The refusals UC-SAL-053 gives are the same checks.

**A2: Pending Souvenirs** (at Step 3) (BR-SAL-047): a plan whose Souvenirs have no version yet is resolved in the figures with the version in force now, as the emission would stamp it (B3, BR-SAL-048: the preview stamps nothing), so its Souvenirs are held `NO_MATRIX` only while no version is in force; a third purchase or an amount above the last ceiling is held (`THIRD_PURCHASE`, `OUT_OF_RANGE`) until UC-SAL-057. The whole-invoice reasons are `OTHER` (its `other` is not 0; never liftable), `OUTSIDE_PAYMENT` (a live ordinary receipt, an advance or a customer note's abono applies to it) and `CHANGED` (a live sale note dated after the sale), each unless the last reconciliation's fingerprint covers the same movements; a voided sale is not a candidate and is not listed.

**A3: A month before the last emitted one** (at Step 3): the preview is still answered, from the live data, with `canEmit` false; it is what is due now for that month, not what was sent. With a batch, `batch` is `{ id, status }`.

#### API Endpoint

`GET /api/v1/store-credit-batches/preview`: synchronous, read-only. Not a list: the associates are one row each and a company has a few hundred, so there is no paging, no sort parameter (the order is the customer code, then the id) and no filter other than `month`. **Counts:** none (the totals are computed from the rows in memory). Volume plan: the plans are read through `sale_store_credit_month_idx` and `sale_store_credit_customer_idx`, the applications through `receipt_application_sale_idx` and `store_credit_application`'s key (all start with `tenant_id`); measured in the build. No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200` (invented associates)

```json
{ "month": "2027-01", "batch": null, "canEmit": true,
  "associates": [
    { "customerId": "0193…", "customerCode": "CLI-000012", "employeeCode": "DEMO-0001", "legalName": "Asociado de Prueba Uno",
      "groceries": 150000, "souvenirs": 33334, "total": 183334, "arrears": 0, "lineCount": 2 } ],
  "totals": { "groceries": 150000, "souvenirs": 33334, "total": 183334, "associates": 1 },
  "holds": [
    { "saleId": "0193…", "saleNumber": "VTA-2026-000117", "customerId": "0193…", "customerCode": "CLI-000013",
      "reasons": ["OTHER"], "part": "WHOLE", "planVersion": 1, "liftable": false },
    { "saleId": "0193…", "saleNumber": "VTA-2026-000121", "customerId": "0193…", "customerCode": "CLI-000012",
      "reasons": ["THIRD_PURCHASE"], "part": "SOUVENIRS", "planVersion": 1, "liftable": true } ] }
```

`planVersion` is the plan's version, the `If-Match` of UC-SAL-057; `liftable` is whether UC-SAL-057 can lift every reason of the hold.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-050-01 | The month's figures per associate, then the emission keeps them (BR-SAL-048; with TC-SAL-053-02) | Two invented associates (`DEMO-T001`, `DEMO-T002`) with a credit sale each, issued in the month before the current one; a matrix version in force; the clock in the month after | `GET ?month=` the current month; then UC-SAL-053's emission, the batch's `GET` and the preview again | `200` | `canEmit` true; `DEMO-T001` first: `groceries` 100000, `souvenirs` 10000 (the first of 4 instalments); `DEMO-T002` `total` 20000; `totals.total` 130000; after the emission the batch has `status` `EMITIDA`, `total` 130000, `lineCount` 3 and `associateCount` 2, its pending Souvenirs stamped (turn 1, 4 instalments, the matrix), the preview's `canEmit` false and the list's first item the batch | api |
| TC-SAL-050-02 | The holds: an ordinary receipt after the batch was sent (BR-SAL-047; with TC-SAL-056-10) | The same associates, a batch emitted and a return loaded; then an ordinary receipt of 5000 on the second associate's sale | Loading the return again (UC-SAL-055); `GET ?month=` | `409 SAL_STORE_CREDIT_INVOICE_CHANGED`; `200` | The preview's `holds` carries the sale with `OUTSIDE_PAYMENT` | api |
| TC-SAL-050-03 | A reconciliation lifts a hold, and a new receipt holds the invoice again (A2, BR-SAL-047; with TC-SAL-057-05) | The two associates of TC-SAL-050-01 and a third whose invoice mixes Souvenirs with a product of neither group (`other` above 0) | `GET ?month=`; an ordinary receipt of 30000 on the first associate's sale; `POST` the reconciliation of the mixed invoice (UC-SAL-057); `POST` `OUTSIDE_PAYMENT` 20000 and 10000 on the first; `GET`; another ordinary receipt of 5000 on it; `GET` | `200`; `422 SAL_STORE_CREDIT_HOLD_INVALID` for the mixed invoice | The mixed invoice is held whole as `OTHER` with `liftable` false, and its reconciliation answers `params.reason` `NOT_LIFTABLE`; after the first receipt the first associate's invoice is held `OUTSIDE_PAYMENT`, `part` `WHOLE`, `liftable` true, with its `planVersion` 1 and `customerCode`, and only `DEMO-T002` is sent (`totals.total` 20000); after the reconciliation the associate is sent what is left (Abarrotes 80000, Souvenirs 0) and the plan's version is 2; after the second receipt the invoice is held `OUTSIDE_PAYMENT` again at `planVersion` 2 and the associate leaves the figures | api |
| TC-SAL-050-04 | `canEmit` over the batches' states and the months (E2, E3, A3 of UC-SAL-053) | The two associates of TC-SAL-050-01, the clock in the month after their sales; a company with nothing due | `GET ?month=` the month before the sales, the current month and the next one; emit the batch; `GET`; apply it; `GET`; the clock a month later; `GET` the current and the earlier month; emit again | `200` | The month before the sales has no associate and `canEmit` false; the next month is figured but `canEmit` is false; the current month `canEmit` true with `batch` null; while a batch waits (`EMITIDA`) and after it is applied (`APLICADA`) `canEmit` is false and `batch` names it; a month later the second instalment makes `canEmit` true with one associate; the earlier month is still answered from the live data with its own batch and `canEmit` false; after the second emission each month names its own batch; a company with nothing due answers no associate, no hold, `totals.total` 0 and `canEmit` false | api |
| TC-SAL-050-05 | The default month by Guatemala's date, the parameters and the permission (E1, E2) | The two associates of TC-SAL-050-01; the clock at 02:00 UTC of the first day of the next month (20:00 of the month's last day in Guatemala) | `GET` with no `month` and with `month=` empty; `month=2027-01&other=x`; `month` of `2026-13`, `2025-12`, `abc`, `2027-1`, `2027-01-01`, `2026-00`; `month` twice; as a user with `sale.read` only; as an applier; with no session | `200`; `400 QUERY_PARAM_INVALID`; `403 AUTH_FORBIDDEN`; `401 AUTH_UNAUTHENTICATED` | The default is the month of Guatemala's date, not UTC's; an unknown parameter is ignored; each bad or repeated `month` answers `params.param` `month`; the `403` carries `params.permission` `store_credit.read`; a user with `store_credit.read` and `store_credit.post` reads it | api |
| TC-SAL-050-06 | The preview is the company's own (BR-SAL-048; ADR-0004) | One company with a batch emitted for the month; a second with no sales; a third with the same invented codes `DEMO-T001` and `DEMO-T002` | `GET ?month=` in the second company; in the third; emit in the third; `GET` in the third and in the first | `200` | The second company sees no batch, no associate, no hold and `canEmit` false; the third sees its own two associates with `totals.total` 130000 and no batch, then its own batch after its emission, never the first company's; the first still names its batch and 130000 | api |
| TC-SAL-050-07 | The batch works from the outstanding receivable, and a settled invoice is neither sent nor held (BR-SAL-048; the plan's backfill) | One associate's invoice of 20000 with 18000 collected by an ordinary receipt; a split of 0 (refused, `OUTSIDE_TOTAL`) and then of 18000; then the receipt of the last 2000 | `GET ?month=` before and after the last receipt | `200` | The first preview sends 2000 for the invoice (the due instalments are cut, the newest first); the second sends nothing for it and holds nothing | api |

---
