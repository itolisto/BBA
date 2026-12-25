### UC-SAL-060: List the refunds to customers

**Goal:** Treasury and finance see the refunds prepared, posted, rejected, withdrawn and voided.

**Description:** The list under Ventas, "Reembolsos a clientes". A refund's bank account is shown only to a holder of `bank.read`; `barred` tells a session that could approve why it may not.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, finance manager, accountant, auditor |
| Trigger | Ventas > Reembolsos a clientes; "Ver los reembolsos de la factura" on a sale's page (`?venta=`) |

**Preconditions:** Permission `customer_refund.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-051, BR-APR-005

**Prototype:** V344 `reembolso` (one person records it, L27655-27656); ours takes two people (BR-APR-002), pays one sale (V344:Q3e) and never refunds withheld IVA.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | Web | Sends `GET /api/v1/customer-refunds` with the filters chosen |
| 3 | System | Answers `200` with a page of refunds, newest refund date first |
| 4 | Web | Shows number, date, customer, invoice, method, reference, amount and status; a row opens the refund (UC-SAL-061) |

#### Error Flows

**E1: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `customer_refund.read`, before any row is read |
| 2 | Web | Hides the menu entry and the button |

**E2: Bad parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter or a value that does not parse, or `from` after `to`: `400` with `params.param` |

**E3: Unknown sort field** (at Step 3) [api] `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `field` and `allowed` |

#### Alternative Flows

**A1: No refunds**

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows the empty state, with "Ver por reembolsar" for what is owed (UC-SAL-062) |

#### API Endpoint

`GET /api/v1/customer-refunds`: synchronous, offset paging (`page`, `size`), `hasNext`.

**Query parameters:** `status` (repeatable), `customerId`, `saleId`, `from`, `to` (refund date, inclusive), `q` (part of the RCL number or the reference). **Sort:** `refundDate` (default `-refundDate`, then number and id descending), `number`, `amount`.

**Counts:** none (hasNext).

**Volume evidence** (`SaleRefundPayablePlanTest`, 20 000 refunds, `EXPLAIN (ANALYZE, BUFFERS)`): the default page, a month and the pending ones 0.04 ms (`customer_refund_date_idx`, `customer_refund_pending_idx`); one sale 0.02 ms (`customer_refund_sale_idx`); one customer 0.26 ms; sorted by amount or searched by text, a scan of the company's refunds, 6.7 ms.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-060-01 | Order, filters and sort | Refunds of two dates | `GET` with each filter and a bad `sort` | Newest first; each filter narrows; `400 SORT_FIELD_INVALID` | Without `customer_refund.read`, `403` | api |
| TC-SAL-060-02 | The list and the tabs on screen | The path of TC-SAL-064-10 | Open the list | The refund's row with its status |  | e2e |
