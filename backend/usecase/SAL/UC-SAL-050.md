### UC-SAL-050: The month's preview: what RR.HH. would be asked to deduct

**Goal:** Whoever prepares the store credit sees, before emitting, what the month's batch would hold: per associate the Abarrotes and the Souvenirs due, the arrears, and the invoices left out and why.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-047, BR-SAL-048; V270's tab "Condensado para RR. HH.", L29207-29210). A live computation over the plans of UC-SAL-049, never stored: for the month, each associate's schedule lines due on or before it, less what the live batch receipts and the reconciliations have already applied (BR-SAL-048), cut to what each invoice still owes, the invoices held out (BR-SAL-047) and the flag `canEmit`. Until slice A3 an invoice that has a slice 20f payroll plan row (`sale_payroll_plan`: every `SOCIO` credit sale gets one by default, UC-SAL-003 A17) or a live payroll deduction is not in the computation at all, neither in the figures nor in the holds, so the batch is switched off by default (`bba.sales.store-credit-batch.enabled`). The month's batch, once emitted, is UC-SAL-052's snapshot; this preview goes on being computed from the live data. Served by `sales`. One operation per use case (`scripts/contract-check.py`): the task list's UC-SAL-050 ("the month, the batches") is UC-SAL-050, UC-SAL-051 and UC-SAL-052.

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
| 3 | System | In one read-only transaction reads the plans of live `CREDITO` sales of `SOCIO` customers that are `EMITIDA` and `CERTIFICADO` (BR-SAL-011), with a `first_month` on or before `month` and with no slice 20f plan row or live deduction, and computes, per plan, the held reasons (BR-SAL-047) and the schedule lines due on or before `month` less the applications and outside amounts (BR-SAL-048), cut to the invoice's outstanding receivable (the newest instalments first); an invoice with nothing outstanding is settled: no line and no hold; reads the batch of that month (`id`, `status`) or none, the last emitted month and the unapplied batch |
| 4 | System | Groups the sendable lines per associate in customer-code order: Abarrotes, Souvenirs and their total, the arrears (the part due before the month) and `lineCount`, the number of instalments; a Souvenirs part waiting (BR-SAL-047) has no schedule line, so it is left out of its associate's figures and listed in `holds` with the part `SOUVENIRS`, a held invoice whole with `WHOLE` |
| 5 | System | Answers `200` with `month`, `batch` (`{ id, status }` or `null`), `canEmit`, `associates`, `totals` and `holds` |
| 6 | Web | The tiles (Abarrotes, Souvenirs, total, associates) and the arrears note, the table per associate (Código SAP, Asociado, Abarrotes, Souvenirs, Total, Mora, Facturas), the holds in a `<details>` with their reasons and "Conciliar" (UC-SAL-057) for a holder of `store_credit.prepare` when `liftable` is true, and "Generar planilla para RR. HH. (.xlsx)" (UC-SAL-053) enabled by `canEmit`; with a batch "Descargar planilla emitida" (UC-SAL-054) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`: a `month` not `YYYY-MM`, before 2026-01 or repeated: `400` with `params.param` = `month`. Other parameters are ignored.

#### Alternative Flows

**A1: `canEmit`** (at Step 3) (BR-SAL-048): `true` only when the switch `bba.sales.store-credit-batch.enabled` is on, the month has no batch, no batch is `EMITIDA`, `month` is after the last emitted month, `month` is not after the current month in Guatemala and there is at least one associate with something due. A false `canEmit` is no error: the page shows why from the other fields (`batch`, the totals). The refusals UC-SAL-053 gives are the same checks.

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
| TC-SAL-050-01 | The month's figures per associate, then the emission keeps them (BR-SAL-048; with TC-SAL-053-02) | Two invented associates (`DEMO-T001`, `DEMO-T002`) with a credit sale each, issued in the month before the current one; a matrix version in force; slice 20f's plan removed from both sales; the clock in the month after | `GET ?month=` the current month; then UC-SAL-053's emission, the batch's `GET` and the preview again | `200` | `canEmit` true; `DEMO-T001` first: `groceries` 100000, `souvenirs` 10000 (the first of 4 instalments); `DEMO-T002` `total` 20000; `totals.total` 130000; after the emission the batch has `status` `EMITIDA`, `total` 130000, `lineCount` 3 and `associateCount` 2, its pending Souvenirs stamped (turn 1, 4 instalments, the matrix), the preview's `canEmit` false and the list's first item the batch | api |
| TC-SAL-050-02 | The holds: an ordinary receipt after the batch was sent (BR-SAL-047; with TC-SAL-056-10) | The same associates, a batch emitted and a return loaded; then an ordinary receipt of 5000 on the second associate's sale | Loading the return again (UC-SAL-055); `GET ?month=` | `409 SAL_STORE_CREDIT_INVOICE_CHANGED`; `200` | The preview's `holds` carries the sale with `OUTSIDE_PAYMENT` | api |
| TC-SAL-050-07 | The batch works from the outstanding receivable, and a settled invoice is neither sent nor held (BR-SAL-048; the plan's backfill) | One associate's invoice of 20000 with 18000 collected by an ordinary receipt; a split of 0 (refused, `OUTSIDE_TOTAL`) and then of 18000; then the receipt of the last 2000 | `GET ?month=` before and after the last receipt | `200` | The first preview sends 2000 for the invoice (the due instalments are cut, the newest first); the second sends nothing for it and holds nothing | api |

---
