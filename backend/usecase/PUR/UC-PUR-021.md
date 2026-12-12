### UC-PUR-021: See an import file

**Goal:** Read a file with its lines, its costs by rubro, its DUCA, its advances and its documents.

**Description:** The file's page: header, the lines (product, quantity, amount in US dollars; the quetzal base, the allocation and the landed total stay null until slice 16d's close), one row per rubro (the merchandise and the seven costs) with how many live documents bill it and their amounts in dollars and in quetzales (each converted once, at the document's recording, a-49 a), whether a cost rubro was ticked reviewed with no document, the live DUCA and every DUCA ever recorded, the attached advances and the file's live documents. The control panel, the allocation preview and the technical cost sheet arrive with UC-PUR-027 (slice 16d).

| Field | Value |
|---|---|
| Primary Actor | Anyone with `import_file.read` |
| Trigger | A row of the list; a link from a supplier invoice of the file |

**Preconditions:** Permission `import_file.read`.

**Postconditions (Success):** None.

**Rules:** BR-PUR-015, BR-PUR-016, BR-PUR-017, BR-PUR-021

**Prototype:** V231's import file page.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/import-files/{id}` |
| 2 | System | Reads the file, its lines, its DUCAs, its advances and its invoices; answers `200` with `ETag` |

#### Error Flows

**E1: Not found** `RESOURCE_NOT_FOUND`, `404` (another company's id as well).

**E2: No permission** `AUTH_FORBIDDEN`, `403`.

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/import-files/{id}`: synchronous. The answer is the file with `lines`, `rubros`, `duca`, `ducas`, `advances`, `documents` and `ETag`.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-021-01 | The page of a file | A file with a DUCA and a cost invoice | The reader opens it | `200` with its lines, the eight rubros, the DUCA, the documents | The rate is the DUCA's; another company's id is `404` | api |
| TC-PUR-021-03 | The database's guards | A file with a DUCA | The owner role breaks each clause | Every statement is refused with its own message | The file's rate agrees with its live DUCA, the guard's columns, the lines frozen, a cited rate never voided, a DUCA's figures and void | database |
