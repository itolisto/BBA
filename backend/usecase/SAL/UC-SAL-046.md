### UC-SAL-046: See a contract's sales

**Goal:** A reader sees what has been billed on a service contract: each sale that names it, its period and its balance.

**Description:** Slice 21b (designed 2026-12-11, BR-BIL-012). The sales naming the contract (`sale.contract_id`), from batch billing or typed on "Nueva factura", each with the pre-invoice it came from (its period) when it did. Served by `sales` (only `sales` reads sales); the contract's reference and customer read through `partners.api.CustomerContracts`. Shown on the contract's card ("Facturado") on the customer's page.

| Field | Value |
|---|---|
| Primary Actor | Reader (`sale.read`) |
| Trigger | "Facturado" on a contract's card (UC-CLI-002) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-012, BR-APR-005, BR-SAL-050

**Prototype:** V231 `btBillingPanel` L16708 reads a free-text `contrato`; none lists a contract's sales.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-contracts/{id}/sales?from=&to=` |
| 2 | System | Finds the contract of the tenant (E2); validates the range (E3); reads the page of its sales in one read-only transaction |
| 3 | System | Answers `200` with `contract` `{ id, reference, customer }`, `items` (`id`, `number`, `saleDate`, `status`, `felStatus`, `total`, `balance`, `bill` `{ id, periodStart, periodEnd }` or `null`) and `page`, and `totals`: `billed` of the live sales of the range, `balance` of those and of a voided one that owes again (its `balance` above 0; BR-SAL-050) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not an id, or not a contract of the tenant: `404` |

**E3: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed date, `from` after `to`, an unknown parameter: `400` with `params.param`; an unknown sort; `size` above 200 |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `from` and `to`: every sale of the contract |

#### API Endpoint

`GET /api/v1/customer-contracts/{id}/sales`: synchronous. **Offset pagination** (`size` up to 200). Filters `from`, `to` (sale dates). Sortable: `saleDate`, `number`; default `saleDate` descending, then `number` descending and the id. Served by `(tenant_id, contract_id, sale_date)` where `contract_id` is set (a partial index).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-046-01 | A contract's sales | Two emitted pre-invoices' sales of a contract, one voided; a sale typed naming it; a sale of the customer naming no contract | See the contract's sales | `200` | Three sales by date descending; the two batch ones name their periods; the voided one `ANULADA`; `totals` of the live two; the sale with no contract absent | api |
| TC-SAL-046-02 | A sale naming a contract on "Nueva factura" (UC-SAL-003 A16) | The demo institutional customer's contract with a post at Q115.00 | "Contrato del servicio", the post's line, issue | The sale issued without asking the supervisor | The sale's page names the contract; the contract's "Facturado" lists it | e2e |
| TC-SAL-046-03 | UC-SAL-003 as revised (A16, E28) | A contract in force with a post at 11500; another customer's contract; an ended contract; a `SOCIO` customer | A line naming the post at 11500; at 12000; the other customer's contract; the ended one; a contract for the `SOCIO`; a `contractLineId` with no `contractId` | `201` with no co-signature; `422 SAL_PRICE_COSIGNATURE_REQUIRED` (E21); `422 SAL_CONTRACT_NOT_IN_FORCE` three times with `contract`; `400` `NOT_ALLOWED_VALUE` | The first's line carries the contract's project and the item's business line; nothing written for the refused | api |
| TC-SAL-046-04 | Tenancy, permission, parameters | Company B's contract | As company A; without `sale.read`; `from` after `to` | `404`; `403`; `400` | | api |
| TC-SAL-046-05 | A voided sale that owes again (BR-SAL-050) | A contract with two credit sales, one paid by a confirmed cheque | Void the paid one, refund part of it, return the cheque; see the contract's sales after each | `200` | Before: its `balance` 0, `totals.billed` both, `totals.balance` the open one. Voided, and after the refund: 0, the open one, the open one. Returned: its `balance` is what was refunded, `billed` unchanged, `totals.balance` includes it | api |
