### UC-SUP-020: List a supplier's documents

**Goal:** The user sees the files kept on a supplier's page and opens one.

**Description:** Slice T-SUP (designed 2026-12-08, the user's approved list; V231's tab "Documentos", `#bp137`). The tab "Documentos" of the supplier's page lists every document of the supplier, the removed ones included (marked "Retirado", with who removed it, when and why, and no link), newest first. Each live document carries a presigned download link of 15 minutes (ADR-0019); a PDF's link downloads the file instead of opening it in the app's origin (ADR-0019 as amended 2026-12-08), an image's opens it. A document neither sets nor clears the supplier's marks (BR-SUP-020).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | The tab "Documentos" on a supplier's page |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-020, BR-APR-005

**Prototype:** V231 `docsPanel` L27137, `loadDocs` L27138, `openDoc` L27140. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none (at most 30 live documents and the removed ones of one supplier, read through `supplier_document_supplier_idx`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab "Documentos" |
| 2 | Web | Sends `GET /api/v1/suppliers/{id}/documents` |
| 3 | System | Checks `supplier.read`; finds the supplier; reads its documents in the sort asked; signs a link for each live one (`FileStorage.downloadLinks`, one statement) |
| 4 | System | Answers `200` with `items` |
| 5 | Web | Shows Nombre, Tipo, Tamaño, Fecha, Adjuntado por, Estado and "Abrir"; a removed one shows "Retirado" with its reason |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E3: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter: `400 QUERY_PARAM_INVALID`; a sort outside the whitelist: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: No documents** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Este proveedor aún no tiene documentos." and, for `supplier.update`, "Agregar documento" |

#### API Endpoint

`GET /api/v1/suppliers/{id}/documents`: synchronous, **not paged** (at most 30 live documents and the removed ones of one supplier). Default sort `-createdAt` (then `id`); sortable `createdAt`, `name`. No filters.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "name": "RTU actualizado", "contentType": "application/pdf", "size": 182344, "status": "VIGENTE",
    "download": { "url": "https://…", "expiresAt": "2026-12-08T16:15:00Z" }, "createdAt": "…", "createdBy": { "id": "…", "name": "Ana Pérez" },
    "removedAt": null, "removedBy": null, "removedReason": null, "version": 1 } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-020-01 | The list and its links | A supplier with a PDF, a PNG and a removed JPEG, two attached at the same instant | `GET …/documents` | `200` | Newest first, a tie by id; the live ones carry `download`, the PDF's link signs `response-content-disposition=attachment`, the PNG's does not; the removed one has `status` `RETIRADO`, its reason and who, and `download` null | api |
| TC-SUP-020-02 | Sort, permission, not found, tenant isolation | A supplier of tenant A | `sort=name`; `sort=size`; a user without `supplier.read`; a user of B; `abc` | `200` by name; `400 SORT_FIELD_INVALID`; `403`; `404` twice | | api |
