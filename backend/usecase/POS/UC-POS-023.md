### UC-POS-023: List the company's deposits

**Goal:** Treasury sees which cash deposits the bank has not confirmed yet, and for how long.

**Description:** Designed and built with slice 14e stage 1 (BR-POS-015). Lists the company's cash deposits of every session, `EN_TRANSITO` by default, each with its age in days (from its date to today, Guatemala; `null` once not in transit), its session (number, branch, cashier), its intended bank account, its entry and its live confirmation. The page "Depósitos en tránsito" and the reconciliation's "Confirmar depósito" read it.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, cash reader |
| Trigger | Opens "Depósitos en tránsito"; "Confirmar depósito" on a line |

**Preconditions:** `cash.read` or `bank.reconcile`.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-015, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/cash-deposits` with its filters |
| 2 | System | Reads a page sorted as asked, `size + 1` rows |
| 3 | System | Answers `200` with `items` and `page` (`hasNext`) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `cash.read` nor `bank.reconcile`: `403` |

**E2: Parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `status` not a deposit's state, a malformed id or date, `from` after `to`, `minAgeDays` below 0: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field not listed: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: Without the banks** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A reader with neither `bank.read` nor `bank.reconcile` gets each item without `bankAccount` and the confirmation without its bank, line and reconciliation |

#### API Endpoint

`GET /api/v1/cash-deposits`: offset pages (`page`, `size`), `hasNext`. Filters: `status` (repeatable: `EN_TRANSITO` default, `CONFIRMADO`, `PENDIENTE_CONCILIACION`, `ANULADO`), `branchId`, `bankAccountId` (the intended account), `from`, `to` (the deposit's date), `minAgeDays`. Sort: `depositDate` (default, ascending: oldest first) or `amount`, each then `id`.

**Counts:** none; a company has a handful of deposits in transit. Read through `cash_deposit_status_date_idx (tenant_id, status, deposit_date, id)`.

**Sample Response** `200`: `{ "items": [ { …as UC-POS-021's answer, "status": "EN_TRANSITO", "ageDays": 2, "confirmation": null } ], "page": { "page": 0, "size": 50, "hasNext": false } }`.

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-023-01 | Oldest first, filters, permissions | Deposits in transit of the 26th and 28th, one confirmed | The default; `-depositDate`; `minAgeDays=1`; `branchId`; `to`; two statuses; `size=1`; bad sort and parameters; `cash.read` alone; `bank.read` alone; another tenant | `200` in order with `ageDays` 2 and 0; each filter's rows; `hasNext`; `400`s; no `bankAccount`; `403`; empty | | api |
| TC-POS-023-02 | The page | The demo's deposits | "Depósitos en tránsito" | The deposit in transit with its age | | e2e |

---
