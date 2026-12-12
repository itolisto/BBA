### UC-CLI-013: See the clean-up proposal

**Goal:** The commercial manager sees which customers from before the segments are still active, and which of them can be stopped.

**Description:** The company's ACTIVO customers in segment `ANTERIOR`, never the consumer final (BR-CLI-015), each with what it owes (shown with `sale.read`, as UC-CLI-001) and whether it can be stopped now (`holdReason` `HAS_BALANCE` when it owes, whatever the session may read, as UC-CLI-008 E5).

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Depuración de clientes" on the customer list |

**Preconditions:** Permission `customer.block`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-015, BR-CLI-009, BR-APR-005

**Prototype:** V231 `ClientesAR` `depurar`. Deliberate differences: a proposal a person confirms (UC-CLI-014), never an automatic move at sign-in.

**Counts:** `total` is a COUNT of the proposal (one company's customers from before the segments, hundreds at most, read when a person opens the page; `db/CLAUDE.md`, "Counters", rule 5), through `customer_status_idx` `(tenant_id, status, code)`. The balances: C-005 by primary key for the page's customers, two reads (the one shown for `sale.read`, and `CustomerHolds.owed` for `holdReason`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Depuración de clientes" |
| 2 | Web | Sends `GET /api/v1/customers/cleanup-proposal?page=1&size=200`, every page |
| 3 | System | Answers `200` with the page, default sort `code` (then the id) |
| 4 | Web | Lists Código, Cliente, NIT, Crédito, Saldo (with `sale.read`) and a mark on the customers that cannot be stopped ("Tiene saldo"); each other row can be chosen |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.block` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### Alternative Flows

**A1: Nothing to clean** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "No hay clientes por depurar": every customer from before the segments was classified or stopped |

#### API Endpoint

`GET /api/v1/customers/cleanup-proposal`: synchronous, **offset pagination** (`page`, `size`; default 50, at most 200). Sortable: `code` (default), `legalName` (then the id). No filter.

**Item:** `id`, `code`, `legalName`, `nit`, `idKind`, `creditEnabled`, `creditLimit`, `balance` (cents; `null` without `sale.read`), `holdReason` (`HAS_BALANCE` or `null`). No `version`: UC-CLI-014 sends ids only and checks each customer again under its lock (E3), which is the control.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-013-01 | The proposal | A company of the test's own: two ACTIVO `ANTERIOR` customers, one `ANTERIOR` INACTIVO, one ACTIVO `INSTITUCIONAL`, the consumer final | `GET /customers/cleanup-proposal` | The two ACTIVO `ANTERIOR` only, by code | `total` 2; `holdReason` and `balance` `null` (no module holds receivables in `partners`' tests) | api |
| TC-CLI-013-02 | A balance holds a customer | Two ACTIVO `ANTERIOR` customers, one owing on a credit sale (C-005) | As the manager without `sale.read`; with it | `holdReason` `HAS_BALANCE` on the one that owes both times; `balance` `null`, then the amounts | `integrations`' `SaleCustomerApiTest` (a sale needs `sales`) | api |
| TC-CLI-013-03 | Sort and permission | Two `ANTERIOR` customers named "B…" and "A…" | `sort=legalName`, `-legalName`; `sort=nit`; `size=201`; as the reviewer | By name, both ways; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID`; `403` | | api |
