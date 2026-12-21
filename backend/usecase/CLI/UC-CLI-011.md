### UC-CLI-011: List roster batches

**Goal:** The reviewer and the approver find the batches waiting for them.

**Description:** The company's batches, newest first, each with its members counted by status and how many wait at the batch's validation and approval (BR-CLI-014: a member in its first round, unchanged since the load, or since its validation). A row opens the batch (UC-CLI-016). One use case per operation: the list's UC-CLI-011/012 were split into UC-CLI-011, 016 (see one batch), 012 (validate), 017 (approve) and 018 (reject) (orchestrator, 2026-12-08).

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer, commercial manager |
| Trigger | The tab "Lotes" of "Aprobación de clientes" |

**Preconditions:** Permission `customer.read`.

**The tab "Lotes" (2026-12-21, UC-CLI-001 A5):** the web offers it as a tab of the tray, so it opens for `customer.review`, `customer.approve` or `customer.create`; the endpoint keeps `customer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-014, BR-APR-005

**Prototype:** V231 `ClientesAR` (the batch's state in the tray). Deliberate differences: the state is derived from the members, never stored.

**Counts:** a batch's counts are one grouped statement over the members of the page's batches (at most 500 each, through `customer_batch_member_idx`); the members themselves are read only by UC-CLI-016. The list's `total` is a COUNT of the company's batches (a few a month).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab "Lotes" |
| 2 | Web | Sends `GET /api/v1/customer-batches?page=1&size=200`, every page |
| 3 | System | Answers `200` with the page, default sort `-createdAt` (then the id) |
| 4 | Web | Lists Lote, Cargado, Cargado por, Filas, "Por revisar", "Por aprobar", Estado; a row opens the batch (UC-CLI-016); "Cargar padrón" (UC-CLI-010) for `customer.create` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/customer-batches`: synchronous, **offset pagination** (`page`, `size`; default 50, at most 200). Sortable: `createdAt` (default `-createdAt`, then the id in the same direction). No filter.

**Item:** `id`, `sourceLabel`, `rowCount`, `createdAt`, `createdBy`, `createdByName`, `counts` `{ pendingValidation, pendingApproval, active, rejected, other }` (other: INACTIVO or BLOQUEADO), `atValidation`, `atApproval`; never `members`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-011-01 | The list's order, a tie and the counts | Three batches; the second and third given one `created_at` (a tie, the guard lifted by the fixture for its one statement); one member of the first validated alone | `GET /customer-batches`; `sort=createdAt` | The newest first, the tie by id descending; ascending with the sort, the tie by id ascending; the first's `counts` and `atValidation`, `atApproval` follow its members | `total` 3; no `members` in the list | api |
| TC-CLI-011-02 | Sort and permission | | `sort=-rowCount`; as a user without `customer.read` | `400 SORT_FIELD_INVALID`; `403` | | api |
