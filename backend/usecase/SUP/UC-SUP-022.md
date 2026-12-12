### UC-SUP-022: Attach a supplier's document

**Goal:** The file just sent becomes one of the supplier's documents, with its name.

**Description:** The second call of an upload (ADR-0019). The server reads the file back from the store, its size and its first bytes, and checks them against what was declared and BR-SUP-020 (a PDF begins `%PDF-`, ADR-0019 as amended 2026-12-08); then, under the supplier's lock, it checks that the supplier keeps at most 30 live documents and records the document. The supplier's `version` goes up, so a screen showing the documents learns of the change. Slice T-SUP.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | The browser has sent the file (UC-SUP-021, step 6) |

**Preconditions:** Permission `supplier.update`; an `uploadId` from UC-SUP-021 for this supplier, asked by this person and not expired.

**Postconditions (Success):** A `supplier_document` row `VIGENTE` naming the file; the file `ATTACHED`; the supplier's `version` + 1; an `audit_event` `supplier_document.attach` with the supplier's code, the document's name, type and size.

**Rules:** BR-SUP-020, BR-APR-005

**Prototype:** V231 `upload` L27139, its log `PROVEEDOR_DOCUMENTO_ADJUNTADO`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** the live documents are counted under the supplier's lock (`supplier_document_supplier_idx`, at most 30 rows): no counter.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/suppliers/{id}/documents` with `{ "uploadId", "name" }` and the supplier's `If-Match` |
| 2 | System | Checks `supplier.update`; validates the body; locks the supplier `FOR NO KEY UPDATE` and checks the version |
| 3 | System | Counts the supplier's live documents: fewer than 30 (E4) |
| 4 | System | Through `FileStorage.attach`: locks the upload's row and checks it (this tenant's, this supplier's, the purpose, the asker, `PENDING`, not expired), reads the object back (size, first bytes) and marks it `ATTACHED` |
| 5 | System | Inserts the document, bumps the supplier's version, writes the audit event |
| 6 | System | Answers `201` with `{ "supplier": { "id", "version" }, "document": … }` and the supplier's `ETag` |
| 7 | Web | Adds the row; "Documento guardado." |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.update` |

**E2: Invalid body, stale or missing version, not found** (at Step 2) [api] `VALIDATION_FAILED`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `name` missing or blank (`REQUIRED`), over 100 (`TOO_LONG`), with a control character (`INVALID_FORMAT`); `uploadId` missing or not a UUID: `400`. `412` with `params.current`; `428`; `404` |

**E3: The upload cannot be attached** (at Step 4) `FILE_UPLOAD_NOT_FOUND`, `FILE_NOT_UPLOADED`, `FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not this supplier's, another purpose's, another person's, expired or already attached: `422 FILE_UPLOAD_NOT_FOUND`; the object is missing: `422 FILE_NOT_UPLOADED`; larger than declared: `422 FILE_TOO_LARGE`; its first bytes are not the declared type's signature: `422 FILE_TYPE_NOT_ALLOWED`. The object is deleted at once; nothing on the supplier changes |
| 2 | Web | Says it under the file and offers to pick it again |

**E4: Thirty live documents** (at Step 3) `SUP_DOCUMENT_LIMIT` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier already keeps 30 live documents: `422 SUP_DOCUMENT_LIMIT` with `params.max` 30; the upload stays `PENDING` for the clean-up |
| 2 | Web | "El proveedor ya tiene 30 documentos vigentes. Retire uno antes de agregar otro." |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/documents`: synchronous. **`If-Match` required** (the supplier's version). No `Idempotency-Key`: a replay finds the upload attached and answers `FILE_UPLOAD_NOT_FOUND`, with no second document.

**Sample Request** `If-Match: "4"`: `{ "uploadId": "…", "name": "RTU actualizado" }`

**Sample Response** `201`, `ETag: "5"`: `{ "supplier": { "id": "…", "version": 5 }, "document": { … UC-SUP-020's item … } }`

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TOO_LARGE` (422), `FILE_TYPE_NOT_ALLOWED` (422), `SUP_DOCUMENT_LIMIT` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-022-01 | A PDF attached | A supplier; a PDF sent through UC-SUP-021 | `{ uploadId, name }` with the supplier's version | `201` | The document `VIGENTE` with the name, type and size; the file `ATTACHED`; the supplier's version + 1; one `audit_event` `supplier_document.attach` with the code, name, type and size; the supplier's status and marks unchanged | api |
| TC-SUP-022-02 | The bytes are checked | Uploads whose object is missing, an HTML file declared PDF, a PDF declared PNG | Attach each | `422 FILE_NOT_UPLOADED`; `422 FILE_TYPE_NOT_ALLOWED` twice | No document; the upload not attached (the refused objects' deletion is `FileStorage`'s, proved by UC-INV-017's tests) | api |
| TC-SUP-022-03 | The limit of 30 | A supplier with 30 live documents and one removed | Attach a 31st | `422 SUP_DOCUMENT_LIMIT` `max` 30 | After a removal, the 31st is attached | api |
| TC-SUP-022-04 | Another supplier's or person's upload, a replay, stale version | An upload for supplier A asked by user U | Attach it to supplier B; as user V; twice; with `If-Match: "0"` | `422 FILE_UPLOAD_NOT_FOUND` three times; `412` | | api |
| TC-SUP-022-05 | A document attached on screen (with TC-SUP-023-05) | A new supplier of the second demo company; its purchasing assistant (`supplier.update`, not `supplier.block`) | The tab "Documentos": the empty state, "Agregar documento", a name and a PDF, "Guardar" | "Documento guardado."; the row "Vigente", PDF, attached by the assistant, with "Abrir" and without "Retirar" | The row's link is the store's presigned one | e2e |
