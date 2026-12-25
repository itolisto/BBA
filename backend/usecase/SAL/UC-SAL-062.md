### UC-SAL-062: List what is owed to customers

**Goal:** See, sale by sale, what is owed back to customers and how much a new refund may pay.

**Description:** The "Por reembolsar" tab: every credit sale on which something is owed (BR-SAL-050), a voided one too (UC-SAL-004 A7), with what pending refunds reserve, what a new one may pay now, the cheques that wait for treasury, the credit notes that wait for the certifier, the earliest date a refund may carry and what the customer owes overall.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | The tab "Por reembolsar" |

**Preconditions:** Permission `customer_refund.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-050, BR-SAL-051, BR-SAL-053

**Prototype:** V344 `reembolso` (one person records it, L27655-27656); ours takes two people (BR-APR-002), pays one sale (V344:Q3e) and never refunds withheld IVA.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab |
| 2 | Web | Sends `GET /api/v1/customer-refund-payables` |
| 3 | System | Answers `200`: for each sale `owed`, `pending`, `available`, `waitingReceipts`, `pendingNotes`, `earliestRefundDate` and `customerBalance` |
| 4 | Web | Shows them; "Preparar reembolso" opens the form (UC-SAL-063) for a sale with something available |

#### Error Flows

**E1: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `customer_refund.read`, before any row is read |
| 2 | Web | Hides the menu entry and the button |

**E2: Bad parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-060 E2 |

**E3: Unknown sort field** (at Step 3) [api] `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `field` and `allowed` |

#### Alternative Flows

**A1: Nothing is owed**

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows the empty state |

#### API Endpoint

`GET /api/v1/customer-refund-payables`: synchronous, offset paging, `hasNext`.

**Query parameters:** `customerId`, `saleId`, `q` (part of the sale's number). **Sort:** `saleDate` (default, oldest first, then number and id), `number`, `owed`.

**Counts:** COUNT none; the sums are grouped over `customer_refund_movement` by sale (justified: rows only for sales with a credit note after payment; index `customer_refund_movement (tenant_id, sale_id)`).

**Volume evidence** (`SaleRefundPayablePlanTest`, 20 000 sales each with a refund, `EXPLAIN (ANALYZE, BUFFERS)`): one sale 0.03 ms, one customer 3.6 ms; the whole company 16.8 ms, a sequential read of every movement that grows with them (no stored counter yet). The holds of a sale 0.02 ms, the live refunds of a page 0.09 ms, the ceiling 0.07 ms.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-062-01 | What is owed and what may be paid | Two sales with something owed, one with a pending refund and one with an unconfirmed cheque | `GET` | `owed`, `pending`, `available`, `waitingReceipts`, `earliestRefundDate` | A sale refunded whole or with nothing owed is not listed; another tenant sees nothing | api |
