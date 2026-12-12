### UC-BIL-013: List pre-invoices

**Goal:** A reader finds the pre-invoices of a batch, a period, a status or a customer.

**Description:** The table of the tab "Pre-facturas", read in one statement over `billing_bill`. The reviewer's tray is this list filtered `status=BORRADOR`, and "Por atender" counts it (`BILLING_TO_REVIEW`, UC-REP-004 as revised by the payroll text).

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | The tab "Pre-facturas" |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-004, BR-APR-005

**Prototype:** V231's drafts table (`btBillingPanel` L16708).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/bills?batchId=&status=&customerId=&contractId=&from=&to=` |
| 2 | System | Validates the parameters (E2); reads the page |
| 3 | System | Answers `200` with `items` (the pre-invoice's shape without `lines` and `extras`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-BIL-002 E2; an unknown status |

#### Alternative Flows

**A1: For review** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Por revisar" sends `status=BORRADOR`; each row the current user generated or changed shows "Generada por usted" and no tick (the server decides, UC-BIL-009 E4) |

#### API Endpoint

`GET /api/v1/billing/bills`: synchronous. **Offset pagination** (`size` up to 200). Filters: `batchId`, `status` (repeatable), `customerId`, `contractId`, `from`, `to` (period ends). Sortable: `periodEnd`, `total`, `invoiceDate`; default `periodEnd` descending, then the contract's reference and the id. Served by `(tenant_id, period_end, id)` and `(tenant_id, batch_id)`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-013-01 | Filters and order | Pre-invoices of two batches and three statuses, two with one period end | By batch; `status=BORRADOR&status=REVISADA`; by customer; no filter | `200` each | The default order with its tie; an emitted one names its sale's number only for `sale.read` | api |
| TC-BIL-013-02 | Parameters, permission, tenancy | Company B's pre-invoices | `status=X`; `sort=customer`; without `billing.read`; as company A | `400`; `400`; `403`; none of B's | | api |
