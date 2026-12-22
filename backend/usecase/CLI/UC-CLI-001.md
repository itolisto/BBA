### UC-CLI-001: List customers

**Goal:** The user finds a customer, or sees which ones wait for them.

**Description:** Returns the company's customers, the consumer final among them, by code by default, with a search, a status filter and (T-AR) a segment filter. The list screen "Clientes" shows five tiles (all, active, awaiting review, awaiting approval, stopped), each read as the `total` of the list with its status filter and `size=1`. The tray "Aprobación de clientes" is the same list with `status=PENDIENTE_VALIDACION` ("Por revisar") or `status=PENDIENTE_APROBACION` ("Por aprobar"). **T-AR** (BR-CLI-013): a second row of five tiles counts the customers by segment ("Empleado asociado", "Empleado no asociado", "Público general", "Institucional", "Pendiente de clasificar"), each the `total` of the list with its `segment` and `size=1`, pressed to filter; a column "Segmento" with the employee code below it; a segment select beside the status (A4). **7b-1** (designed with UC-SAL, built with it): each customer's receivables balance and the company's total, read through `partners.api.CustomerHolds` from `sales` and shown only to who may read the sales (A3); a column "Saldo" and the tile "Cartera abierta"; "Facturar" on an ACTIVO customer's row for `sale.create`. Tested under UC-SAL-003 (TC-SAL-003-21, TC-SAL-003-23).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Socios de negocio, Clientes, or the tray; searches or filters |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-001, BR-CLI-005, BR-CLI-013, BR-APR-005, BR-APR-008, BR-AUD-005

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Revision PARTNERS-09, UX-6 (designed 2026-12-21; the audit's accepted fix, UX-39, and BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional, Claude's recommendation, user pre-authorised 2026-12-21):** each item's `round` gives `submittedBy` and `validatedBy` as `{ id, name }` instead of bare ids, plus `submittedAt` (when the round was opened, an instant), and each item answers `waitingSince` (that instant, null when no round is open) so the queue shows "Enviado por" and "Esperando desde". The tab counts come from "Por atender" (`waiting`, UC-REP-004) and need no field here.

**Implementation Status:** UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): each item's `round` gives `submittedBy` and `validatedBy` as `{ id, name }` in place of ids, and `submittedAt`, and the item answers `waitingSince` (instants, not dates: the moment the open round was submitted; null when no round is open); TC-CLI-001-20.

**Prototype:** `VISTAS.clientes` L6982, `VISTAS.aprobacionClientes` L6996. Deliberate differences: rows of "Prototype parity".

**Counts:** `total` is a COUNT under the filters (justified as UC-SUP-001: one company's customers, hundreds, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). The status filter is served by `(tenant_id, status, code)`. The segment filter and its five tiles have no index (T-AR): one company's customers are hundreds, read in a sequential scan of the tenant's rows (the migration `cli_customer_segment`'s header); revisit with the roster batch (UC-CLI-010) if a company's customers reach the thousands. No counter of its own, so no row in `db/COUNTERS.md` for it. 7b-1: each `receivablesBalance` is the stored counter C-005 (`customer_balance`), read for the page's customers in one query through its primary key; `receivablesTotal` sums the tenant's C-005 rows (one per customer that ever bought on credit) when a person opens the list (rule 5, as `payablesTotal`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Clientes" |
| 2 | Web | Sends `GET /api/v1/customers` and the five tile counts |
| 3 | System | Validates the parameters; reads the tenant's customers under RLS with the filters, ordered, one page plus one row, and the count |
| 4 | System | Answers `200` with the page and `total` (7b-1: and `receivablesTotal`, A3) |
| 5 | Web | Shows the tiles and the table (Código, Cliente with the trade name below and the tag "Consumidor final" on that one, NIT, Contacto, Crédito, IVA, Estado; 7b-1: Saldo, and "Facturar" on an ACTIVO row for `sale.create`); a row opens the customer's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the six, a `segment` outside the five, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` |
| 2 | System | Keeps the customers whose code, legal name, trade name, NIT (or CUI) or (T-AR) employee code contain `q`, ignoring case and accents; a `q` that normalises to a NIT also matches the stored NIT with its punctuation removed (a CUI typed with spaces is found the same way, its digits without the leading zero being part of it) |

**A2: Status** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends one or more `status` (repeated); the "stopped" tile sends `INACTIVO` and `BLOQUEADO` |
| 2 | System | Keeps the customers in any of them |

**A3: Receivables balances** (at Step 3) (BR-CLI-005), 7b-1

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Asks `CustomerHolds.balances(ids of the page, session permissions)` and `total(...)`; `sales` answers from `customer_balance` only when the permissions hold `sale.read`, else `null`, so `partners` never names `sales`' codes. Each item carries `receivablesBalance`, and the answer `receivablesTotal` |
| 2 | Web | With a `receivablesTotal` (not `null`): the tile "Cartera abierta" (the total, not a filter) and the column "Saldo"; the "Crédito" cell adds "Disponible Q …" (the limit less the balance) for a credit customer. With `null`: neither, never `0` |
| 3 | System | The balance is C-005 (BR-CLI-005): slice 20f's subtraction of live payroll deductions was removed by V270 slice A3 (no payroll run deducts an associate's store credit, BR-SAL-048), so "Saldo" and "Disponible" move only with sales, receipts and notes |

**A4: Segment** (at Step 2) (BR-CLI-013), T-AR

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends one or more `segment` (repeated): a segment tile, or the segment select (`?segmento=` in the URL); with the status filter both apply |
| 2 | System | Keeps the customers in any of them; `ANTERIOR` lists the customers from before the segments, still to classify |

**A5: Who the tray is offered to** (at Step 1), 2026-12-21 (the user's decision; register GEN-8)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The menu entry "Aprobación de clientes" and its routes (the tabs "Por revisar", "Por aprobar" and "Lotes", `/socios/clientes/aprobaciones/...`) open for a session that holds `customer.review`, `customer.approve` or `customer.create` (any one of them). `customer.create` is there because the seller who loads a roster from "Lotes" (UC-CLI-010, UC-CLI-011) works from that tab. The list "Clientes" and a customer's page stay with `customer.read` |
| 2 | Web | A session with `customer.read` and none of the three (`AUDITOR`, `CAJERO`, `CONTADOR`, `OPE_JEF`, `RRHH`, `SUPERVISOR_TIENDA`, `TESORERIA`, checked against `db/seeds/020_demo_profiles.sql`) does not see the entry, and a direct link shows the no-access page |
| 3 | System | **Nothing changes on the server.** The tray reads `GET /api/v1/customers?status=PENDIENTE_VALIDACION` (or `PENDIENTE_APROBACION`), which `customer.read` already answers: the same rows are on "Clientes" with the status tile. The guard is a screen decision (the menu and the route), not a control of data, so a holder of `customer.read` may still read those customers through the list and the API. The batch's own page (`/socios/clientes/lotes/:id`, UC-CLI-016) keeps `customer.read` as the batches' endpoints do |

#### API Endpoint

`GET /api/v1/customers`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `q` (at most 50 characters), `status` (repeatable), `segment` (repeatable, T-AR). Sortable fields: `code`, `legalName`; default `code` ascending, the id last. `code` is served by the unique `(tenant_id, code)`; `legalName` has no index of its own, the recorded exception of UC-SUP-001 (hundreds of rows per tenant sorted in memory). `total` is always present. 7b-1: the answer adds `receivablesTotal` (cents or `null`, A3) beside `items` and `page`; `receivablesBalance` is not sortable (it is `sales`' figure, not a column of `customer`).

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-2b00-7a10-8c01-000000000c01", "code": "CLI-2026-000002", "status": "ACTIVO", "finalConsumer": false,
      "legalName": "Corporación Hotelera del Lago, S.A.", "tradeName": "Hotel del Lago", "nit": "56781234",
      "customerType": "EMPRESA", "creditEnabled": true, "creditLimit": 5000000, "creditDays": 30, "vatExempt": false,
      "round": { "number": 1, "status": "APPROVED", "submittedBy": "…", "validatedBy": "…" },
      "version": 3, "…": "the other fields of the customer's shape" }
  ],
  "page": { "size": 50, "hasNext": false, "total": 5 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-001-01 | List and tiles on screen | Seeded demo customers | Open "Clientes", search "lago" | The tiles count the seeded customers by status; the search leaves one row | The consumer final is listed with its tag; a row opens the customer's page | e2e |
| TC-CLI-001-02 | Body, default order and total | A new company: its consumer final (CLI-…-000001), then CLI-…-000003 and CLI-…-000002 | `GET /customers` | `200`, codes ascending, `total` 3 | Every field of the shape present; the consumer final `finalConsumer` true, `round` `null`; accounts `null` | api |
| TC-CLI-001-03 | Sort by name and an invalid sort | Two customers with the same legal name, one other | `sort=legalName`; `sort=-legalName`; `sort=nit` | Names ascending, then descending; `400 SORT_FIELD_INVALID` for `nit` | The tie keeps the id order | api |
| TC-CLI-001-04 | Search and status | Customers in four statuses, one with NIT `1234567-K` | `q=LAGO`; `q=1234567k`; `q=cf`; `status=INACTIVO&status=BLOQUEADO`; `status=ACTIVO&size=1` | The matching rows (the consumer final for `cf`); `total` counts them | `total` with `size=1` is the full count | api |
| TC-CLI-001-05 | Invalid parameters | none | `status=BORRADOR`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-CLI-001-06 | No permission | A user without `customer.read` | `GET /customers` | `403 AUTH_FORBIDDEN` | `params.permission` is `customer.read` | api |
| TC-CLI-001-07 | Tenant isolation | Customers in tenants A and B | `GET /customers` as a user of B | Only B's (its own consumer final among them) | A's codes do not show; `total` counts B's | api |
| TC-CLI-001-08 | Segment filter and the employee code in the search (T-AR) | A `SOCIO` with a code, an `EMPLEADO`, an `ANTERIOR`, an `INSTITUCIONAL`, the consumer final | `segment=SOCIO`; `segment=PUBLICO&segment=EMPLEADO`; `segment=ANTERIOR&size=1`; `q=<the code in lower case>`; `segment=ASOCIADO` | The matching rows; `total` 1 for `ANTERIOR`; the `SOCIO` by its code; `400 QUERY_PARAM_INVALID` with `params.param` `segment` | The consumer final is `PUBLICO` | api |
| TC-CLI-001-09 | Segment tiles on screen (T-AR) | Seeded demo customers | Open "Clientes"; press "Pendiente de clasificar", then again | The segment tiles count the seeded customers by segment; the list keeps the two `ANTERIOR` ones, then all again | `?segmento=ANTERIOR` in the URL; the column "Segmento" shows "Empleado asociado" with the code for the seeded associate | e2e |
| TC-CLI-001-10 | The tray is offered by who may work in it (A5, 2026-12-21) | The seeded cashier (`customer.read`, none of `customer.review`, `customer.approve`, `customer.create`); the sales assistant (`customer.create`), the reviewer (`customer.review`), the commercial manager (`customer.approve`) | Each signs in and reads `menuIds`; the cashier opens `/socios/clientes/aprobaciones` and `/socios/clientes/aprobaciones/lotes` | The three others have `customer-approvals`; the cashier has not, and both routes show the no-access page | The cashier's "Clientes" still lists the pending customers with the status filter (no server change); TC-AUTH-004-11 holds the cashier's whole menu | e2e |
| TC-CLI-001-11 | The people of the round and the marks of a customer queue | Customers whose rounds were submitted, validated and edited by different people | The list as the submitter, the editor, the validator, another reviewer and a reader; the refused actions | `round.submittedBy` and `validatedBy` as `{ id, name }`, `round.submittedAt`, `waitingSince`; `barred.role` `SUBMITTER`, `EDITOR`, `VALIDATOR`; `422 APR_SEGREGATION_OF_DUTIES` with `params.role` | No mark without the permission of the step | api |
| TC-CLI-001-20 | The round's people are named and the wait is dated (UX-6, BR-AUD-005) | One customer requested, one validated, one active | `GET /customers` | `200`; `round.submittedBy` `{ id, name }` (and `validatedBy` once validated, `null` before); `round.submittedAt`; `waitingSince` equals `submittedAt` for an open round | `waitingSince` is `null` for an approved customer | api |
