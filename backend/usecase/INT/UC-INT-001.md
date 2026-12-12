### UC-INT-001: List the batches of received DTEs

**Goal:** The user finds an import of SAT's received DTEs and sees how much of it is recorded.

**Description:** Returns the company's batches, the newest import first, with each one's rows, skipped and omitted counts, its date range and total, and how many of its rows are recorded or discarded. The screen "DTE recibidos (SAT)" (Integraciones) shows the table: Fecha de importación, Archivo, Período de los DTE (`dateFrom` to `dateTo`), Filas, Registradas, Descartadas, Pendientes (the rest), Total, Importado por; a row opens the batch (UC-INT-003); "Importar archivo de SAT" for a holder of `dte_import.create`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Integraciones, DTE recibidos (SAT) |

**Preconditions:** Permission `dte_import.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** none: the prototype kept no batch (rows in memory only).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "DTE recibidos (SAT)" |
| 2 | Web | Sends `GET /api/v1/dte-batches` |
| 3 | System | Validates the parameters; reads the batches under RLS with the filters, ordered, one page plus one row, and the count; reads the recorded and discarded counts of the page's batches in one aggregate |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table; an empty list says no file has been imported yet |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.read` |
| 2 | Web | A user without it sees no "Base única SAT/FEL", the page's menu entry (ADR-0024 1g), in the menu |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed date, `importedFrom` after `importedTo`: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `importedFrom`, `importedTo` (the import's business date, Guatemala), `q` (the file name, contains, ignoring case); kept in the URL |

#### API Endpoint

`GET /api/v1/dte-batches`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `importedFrom`, `importedTo` (dates, inclusive), `q` (1 to 100 characters). Sortable fields: `importedAt` (the batch's `createdAt`), `dateFrom`; default `-importedAt` (the newest import first), then the id. Served by `dte_import_batch_created_idx` and `dte_import_batch_date_idx`.

**Counts:** plain COUNT under the filters (justified: a company imports one or a few files a month, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). `recordedCount` and `discardedCount` are one bounded aggregate per page over `dte_import_row_batch_key` (the page's batches, at most 200 of at most 2 000 rows each, typically a few hundred) joined with the linked invoices' status; not stored, because purchasing voids an invoice without knowing its row ("Entities").

**Sample Response** `200`

```json
{ "items": [ { "id": "0194a1b0-1c00-7a10-8c01-000000000d01", "version": 3, "source": "CSV",
    "fileName": "DTE-recibidos-noviembre.csv", "fileSha256": "4be1…", "rowCount": 37, "skippedCount": 0,
    "omittedCount": 1, "annulledCount": 0, "dateFrom": "2026-11-01", "dateTo": "2026-11-26", "total": 18452300,
    "recordedCount": 30, "discardedCount": 2, "importedBy": { "id": "…", "name": "Ana López" },
    "createdAt": "2026-11-27T15:02:11Z", "createdBy": "…", "updatedAt": "2026-11-27T16:40:02Z", "updatedBy": "…" } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-001-01 | List on screen | The accountant of the first demo company; a batch the spec imports from its CSV fixture | Open "DTE recibidos (SAT)" | The row with the file's name, its rows and its period | A row opens the batch; "Importar archivo de SAT" is shown; the auditor sees the list without that button | e2e |
| TC-INT-001-02 | Default order, tie and filters | Three batches, two imported in the same second, one of another day | none; `importedFrom` and `importedTo` of that day; `q` part of a name in another case; `sort=dateFrom`; `size=1&page=2` | Newest import first, the tie by id; the matches of each filter | `total` counts the matches; no row repeated across pages | api |
| TC-INT-001-03 | Invalid parameters | none | `importedFrom=27/11/2026`; `sort=total`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `param`; `SORT_FIELD_INVALID` with `allowed` `["importedAt","dateFrom"]`; `PAGE_SIZE_INVALID` | api |
| TC-INT-001-04 | The counts follow the rows and the invoices | A batch of four rows: one recorded, one discarded, one recorded and its invoice voided since (UC-PAY-004), one pending | `GET` | `recordedCount` 1, `discardedCount` 1 | After the void of the first invoice, `recordedCount` 0, with no write to the batch | api |
| TC-INT-001-05 | Tenant isolation and no permission | Batches in tenants A and B; the treasurer (no `dte_import.read`) | `GET` as a user of B; as the treasurer | Only B's; `403 AUTH_FORBIDDEN` with `dte_import.read` | No id of A appears | api |
