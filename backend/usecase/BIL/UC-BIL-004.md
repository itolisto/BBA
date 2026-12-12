### UC-BIL-004: Generate a period's pre-invoices

**Goal:** The preparer turns a billing period's verified hours into one pre-invoice per contract, in one batch.

**Description:** For a month, and for a quincena when the contracts bill by quincena, every due contract (or the ones named) gets its pre-invoice (BR-BIL-008), the batch numbered `FM-YYYY-NNNNNN` (BR-BIL-013). No posting: nothing leaves `sales` until emission (UC-BIL-010). A contract is due when its frequency matches, it is in force over part of the period, its customer is `INSTITUCIONAL` and it has no live pre-invoice of the period. Generations of one company are serialised by a transaction-level advisory lock.

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Generar pre-facturas" on the tab "Pre-facturas" |

**Preconditions:** Permission `billing.prepare`; payroll's periods of the billing period validated (UC-PRL-015).

**Postconditions (Success):** One `billing_batch` and one `billing_bill` `BORRADOR` per billed contract with its lines; the period's `PENDIENTE` extras of each billed post `FACTURADO` with the pre-invoice's id; an `audit_event` `billing_batch.generate`.

**Rules:** BR-BIL-001, BR-BIL-003, BR-BIL-004, BR-BIL-005, BR-BIL-007, BR-BIL-008, BR-BIL-013, BR-SAL-005, BR-PRL-023, BR-NUM-002, BR-APR-005

**Prototype:** V231 `buildDraft49` L16685 (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the month and, for quincena contracts, the half (`Q1`, `Q2`), or "Mes" for monthly ones; optionally ticks some contracts; confirms |
| 2 | Web | Sends `POST /api/v1/billing/batches` with `{ month, half, contractIds }` and an `Idempotency-Key` |
| 3 | System | Validates the body (E2); takes the company's billing lock (a transaction-level advisory lock, `sales.billing-generation:` and the tenant); reads the due contracts, their lines and their rates in force at the period's end through `partners.api.CustomerContracts`, without a lock (the candidates) |
| 4 | System | Reads through `payroll.api.VerifiedHours`, holding payroll's periods `FOR SHARE`, the state of every day of the period (E3) and the verified hours per post and day, by kind, in one statement; never after a customer is locked. Then locks the due contracts' customers `FOR SHARE` in id order (`CustomerContracts.shareContracts`), reads the contracts, lines and rates again and checks each again; a post due now that the hours' read did not cover answers `503 SERVICE_UNAVAILABLE` (E6). Then locks the period's `PENDIENTE` extras of the due posts `FOR UPDATE` in id order. Lock order, built in 21a: billing lock, payroll's periods, customers, extras, the `FM` counter, the writes |
| 5 | System | For each contract: a `PUESTO` line's contracted hours (the monthly hours, half for a quincena), verified hours (`TURNO` and `RELEVO`), billable hours (the lesser, BR-BIL-001) and amount (round half up(billable × rate), BR-BIL-008); a `RENTA` line's quantity and amount; an `ADICIONAL` line per post with `PENDIENTE` extras in the period, billable min(extras, verified − contracted, never below 0) (BR-BIL-007); each line's base and IVA by BR-SAL-005; the invoice date the period's end (BR-BIL-003); the description "Servicios de seguridad {period} · {contract}" |
| 6 | System | Takes the batch's number (`NumberSequences.next("FM", year)`, the year of the generation's business date in Guatemala); inserts the batch, the pre-invoices `BORRADOR` with `generated_by`, their lines; marks the extras billed; writes the audit event |
| 7 | System | Answers `201` with the batch (UC-BIL-005's shape), its pre-invoices and `skipped` (each skipped contract with its reason, A1) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `month` `REQUIRED`, `INVALID_FORMAT` (`YYYY-MM`), `OUT_OF_RANGE` (before 2026-01 or a period that has not ended in Guatemala); `half` `NOT_ALLOWED_VALUE` (`Q1`, `Q2` or `null`); `contractIds` `TOO_LONG` (over 200), `TOO_SHORT` (an empty list; built in 21a: `null` asks for every due contract), `contractIds[n]` `INVALID_FORMAT`, `NOT_UNIQUE`, `REFERENCE_NOT_FOUND`; an unknown field `UNKNOWN_FIELD` |

**E3: Hours not validated** (at Step 4) `BIL_HOURS_NOT_VALIDATED` (BR-BIL-008, BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.from` and `to`, the first and last day of the period not `VALIDADO`; nothing is written |

**E4: A named contract cannot be billed** (at Step 3) `BIL_CONTRACT_NOT_BILLABLE` (BR-BIL-005, BR-BIL-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for a contract in `contractIds`: `422` with `params.reason` `NO_FREQUENCY` (none, or not the period's), `NOT_IN_FORCE`, `NO_LINES` (no line in force), `NO_RATE` (a line with no rate at the period's end), `CUSTOMER_NOT_ACTIVE` (the customer not `ACTIVO` or not `INSTITUCIONAL`) and `params.contract`; nothing is written. Without `contractIds` such contracts are skipped (A1) |

**E5: A named contract is billed already** (at Step 3) `BIL_BILL_EXISTS` (BR-BIL-004, BR-BIL-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for a contract in `contractIds`: `409` with `params.bill`, its live pre-invoice of the period |

**E6: Key and lock** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`, `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-BIL-001 E5; a lock not taken within the lock timeout `503`; a post due after the customers' lock that the hours' read did not cover (a contract line added meanwhile) `503`, to be sent again |

#### Alternative Flows

**A1: Every due contract** (at Step 3) (BR-BIL-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `contractIds`: each contract of the period's frequency is billed or listed in `skipped` with `reason` `BILLED` (a live pre-invoice of the period), `NOT_IN_FORCE`, `NO_LINES`, `NO_RATE` or `CUSTOMER_NOT_ACTIVE` |

**A2: A period billed again** (at Step 3) (BR-BIL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A contract whose pre-invoice of the period is `DESCARTADA` or `ANULADA` is due again; the new one is in the new batch |

**A3: Nothing to bill** (at Step 6) (BR-BIL-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | When every contract is skipped: `200` with `batch` `null` and `skipped`; no number is taken, nothing is written but the audit event |

**A4: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The dialog names the period's dates and the invoice date; the answer opens the tab "Pre-facturas" filtered by the batch and lists the skipped contracts with their reasons in Spanish |

#### API Endpoint

`POST /api/v1/billing/batches` with `{ "month": "2026-11", "half": "Q1", "contractIds": null }`: synchronous (200 contracts and 600 posts in the volume plan; `VerifiedHours` over a month in one statement). **`Idempotency-Key` required.**

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Response** `201`

```json
{ "batch": { "id": "…", "number": "FM-2026-000004", "frequency": "QUINCENAL", "periodStart": "2026-11-01", "periodEnd": "2026-11-15", "bills": 1, "total": 1846200 }, "bills": [ { "id": "…", "contract": { "id": "…", "reference": "CT-DEMO-01", "unit": "Sede central" }, "status": "BORRADOR", "invoiceDate": "2026-11-15", "total": 1846200 } ], "skipped": [ { "contract": { "id": "…", "reference": "CT-DEMO-02" }, "reason": "NO_RATE" } ] }
```

**Error codes:** `VALIDATION_FAILED` (400), `BIL_HOURS_NOT_VALIDATED` (409), `BIL_BILL_EXISTS` (409), `BIL_CONTRACT_NOT_BILLABLE` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-004-01 | Generated on screen | The demo contract CT-HOTEL-01 (MENSUAL; two posts, one rental), its month September 2026 validated (seed 180) | "Generar pre-facturas" for September 2026, the whole month | The batch and its pre-invoice "Borrador" | The total equals the API's | e2e |
| TC-BIL-004-02 | The computation (BR-BIL-001, BR-BIL-003, BR-BIL-008) | Post A 360 h a month, 190 h verified in Q1 (a relief included); post B 360 h, 150 h verified; a rental of 2 units | Generate Q1 | `201` | A bills 180 h, B 150 h; amounts round half up; the rental 2 units; base and IVA per line add up to the total (BR-SAL-005); the invoice date the 15th; the second quincena's invoice date the month's last day | api |
| TC-BIL-004-03 | Extras (BR-BIL-007) | Post A as above with 12 h of extras in Q1; post B with 8 h | Generate Q1 | `201` | A's extras line 10 h (190 − 180), B's none (verified below contracted); both extras `FACTURADO` with the pre-invoice | api |
| TC-BIL-004-04 | Every contract, skipped and again (A1, A2, A3) | Three contracts: one billed, one with no rate, one due | Generate; again; discard the first's pre-invoice, generate again | `201` with one bill and two skipped; `200` `batch` `null`; `201` with the discarded contract | Numbers `FM-2026-000001` and `000002`, no gap | api |
| TC-BIL-004-05 | Refusals (E3, E4, E5) | One day of Q1 not validated; a named contract with no frequency; a named one billed | Generate each | `409 BIL_HOURS_NOT_VALIDATED` with `from`, `to`; `422` `NO_FREQUENCY`; `409 BIL_BILL_EXISTS` | Nothing written | api |
| TC-BIL-004-06 | Two generations at once; a reopening at once | A validated quincena | Two generations of it together; a generation and UC-PRL-016's reopening together | One `201`, the other `200` with the contract `BILLED`; the reopening refused `PRL_NOVELTIES_IN_USE` `BILL` or the generation `BIL_HOURS_NOT_VALIDATED` | One live pre-invoice per contract (`billing_bill_live_uq`) | api |
| TC-BIL-004-07 | Body, key, permission, tenancy | | A month not ended; `half` `Q3`; a contract twice; another company's contract; no key; as `VENTAS_REV` | `400` each; `400`; `403` | | api |
| TC-BIL-004-09 | One live pre-invoice per day (BR-BIL-004) | A contract's second fortnight billed live; the contract then made monthly | Generate the month, named and not; as the owner insert a monthly pre-invoice over the fortnight and a fortnight's pre-invoice of the now monthly contract | `409 BIL_BILL_EXISTS`; `200` with the contract `BILLED`; each refused by the database | The live check is by overlap, not by period start | api |
| TC-BIL-004-08 | The plan at volume | 200 contracts, 600 posts, 9 000 attendance rows a quincena | Generate a quincena | Under 2 s | `VerifiedHours` in one statement through `(tenant_id, contract_line_id, work_date)` | api (volume) |
