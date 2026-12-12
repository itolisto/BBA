### UC-PUR-020: List import files

**Goal:** See the company's import files and where each stands.

**Description:** A paged list of the import files (`IMP-YYYY-NNNNNN`) with their supplier from abroad, branch, shipment reference, rate (null until the DUCA), status, total in US dollars and how many live documents they hold. Filters: `supplierId`, `status` (several), `branchId`, `from` and `to` (the file's date) and `q` (the number, the shipment reference or the supplier's name). Default sort: file date descending, then number descending. Sortable: `fileDate`, `number`, `status`, `totalUsd`.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager, accountant, auditor |
| Trigger | "Importaciones" in the rail's Compras group |

**Preconditions:** Permission `import_file.read`.

**Postconditions (Success):** None; nothing is written.

**Rules:** BR-PUR-015

**Prototype:** V231's import module ("Expedientes de importación"), a listing with its status chips.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Importaciones", optionally filters |
| 2 | Web | Sends `GET /api/v1/import-files` with the filters and the page |
| 3 | System | Reads the page under the company's RLS, `size + 1` rows, and answers the items with `hasNext` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`, `403`.

**E2: Invalid sort, page size or filter value** `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`, `QUERY_PARAM_INVALID`, `400`.

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/import-files`: synchronous. Items: `id`, `number`, `supplierId`, `supplierCode`, `supplierName`, `branchId`, `branchCode`, `fileDate`, `eta`, `shipmentRef`, `rate` (decimal string or null), `status`, `totalUsd`, `lineCount`, `documentCount`, `version`.

**Error codes:** `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-020-01 | The list and its default order | Two files | The reader lists | Newest file date first, then newest number | `hasNext` false; an invalid sort is `400 SORT_FIELD_INVALID` | api |
