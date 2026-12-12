### UC-SUP-024: List authorised third parties

**Goal:** The user finds the third parties authorised to collect suppliers' cheques, or those waiting for approval.

**Description:** Slice T-SUP (designed 2026-12-08; V231's master `#te141`). **A real case is still to be confirmed with the client** (N-8): without one this use case and UC-SUP-025..031 are dropped with slice 14b's payment side. The page "Terceros autorizados" (menu "Cuentas por pagar" once T-UI's group exists, until then "Socios de negocio") lists them with a search, a status filter and a supplier filter; the tray "Por aprobar" is the list with `status=PENDIENTE_APROBACION`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | The page "Terceros autorizados", or the supplier page's link to its third parties |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-021, BR-APR-005

**Prototype:** V231 `render` L27176, `row` L27175. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** `total` is a COUNT under the filters (justified: a company's third parties are tens; `db/CLAUDE.md`, "Counters", rule 5).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/third-parties` with its filters |
| 2 | System | Checks `supplier.read`; reads the page and the total |
| 3 | System | Answers `200` with `items`, `page` |
| 4 | Web | Shows Número, Nombre, DPI, Proveedor, Estado, Solicitado por; a row opens its page |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with the code |

#### Alternative Flows

**A1: Search, status, supplier** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `q` matches the number, the name (accents and case ignored) or the DPI; `status` is repeatable; `supplierId` keeps one supplier's |

#### API Endpoint

`GET /api/v1/third-parties`: synchronous, offset paging (`page`, `size` up to 200). Filters `q` (up to 50), `status` (repeatable), `supplierId`. Default sort `-number` (then `id`); sortable `number`, `name`. Answers the third party's shape (UC-SUP-025) without `proof.download` and `rounds`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-024-01 | The list and its filters | Three parties of two suppliers, one pending | No filter; `status=PENDIENTE_APROBACION`; `supplierId`; `q` a DPI and a name without accents | `200` each | Newest number first; each filter keeps its rows; `total` matches | api |
| TC-SUP-024-02 | Sort, parameters, permission, isolation | Parties of tenant A | `sort=name`; `sort=dpi`; `foo=1`; a user without `supplier.read`; a user of B | `200` by name, a tie by id; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403`; `200` with no rows | | api |
