### UC-PAY-035: Ask to upload a non-FEL document's support for a supplier

**Goal:** The person recording a non-FEL purchase (a `NOFEL` invoice: a document that is not a FEL DTE) sends its support, a PDF or an image, before the invoice is recorded.

**Description:** Designed and built with slice 14b stage 2 (2026-12-11; gap G-14 of the 14-rest list, BR-PAY-041, ADR-0019 as amended). An invoice posts at its insert (UC-PAY-003) and cannot take a file afterwards, so its support is uploaded first, owned by the supplier: the platform's file store (ADR-0019) prepares one part `file` of purpose `invoice-support` under the key `t/<tenant>/invoice-support/<supplierId>/<fileId>` and answers a presigned `PUT`. The file is not usable until UC-PAY-036 confirms it. The twin of a supplier's documents (UC-SUP-021, slice T-SUP).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, treasurer, accountant (`supplier_invoice.post`) |
| Trigger | "Adjuntar soporte" on the invoice form with "Documento no FEL" chosen (on "Registrar factura" or "Registrar factura y pagar"); picks the file |

**Preconditions:** Permission `supplier_invoice.post`; the supplier is the company's.

**Postconditions (Success):** A `stored_file` row `PENDING` of purpose `invoice-support`, part `file`, owner the supplier, `created_by` the person, expiring with the upload window; nothing else. No audit event (the confirm records it).

**Rules:** BR-PAY-041

**Prototype:** V231's manual capture of a non-FEL document (`chooseManual159`, N-13 a): the document typed with its support attached.

**Lock order:** none (no row of the company is changed).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the support's file on the invoice form |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/invoice-supports/uploads` with `{ "file": { "contentType", "size" } }` |
| 3 | System | Checks `supplier_invoice.post`; validates the body; checks the supplier exists (E2); checks the type and the size against the policy (E3); prepares the upload |
| 4 | System | Answers `201` with `uploadId`, `expiresAt` and `file { url, headers }` |
| 5 | Web | Sends the bytes to the link with exactly its headers, then confirms (UC-PAY-036) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005). **E2: Not found** (at Step 3) `RESOURCE_NOT_FOUND` (404): no such supplier, another company's, or a malformed id. **E3: A type or a size not allowed** (at Step 3) `FILE_TYPE_NOT_ALLOWED` (422, `allowed`: PDF, JPEG, PNG, WebP) or `FILE_TOO_LARGE` (422, `max` 10 000 000), the store's own (ADR-0019, BR-PAY-041). Nothing is prepared. **E4: The body** (at Step 3) [api] `VALIDATION_FAILED` (`REQUIRED`, `UNKNOWN_FIELD`).

#### Alternative Flows

**A1: The upload is never confirmed** (after Step 4): the store's nightly purge removes the pending row and its object once expired (ADR-0019).

#### API Endpoint

`POST /api/v1/suppliers/{id}/invoice-supports/uploads` (`askInvoiceSupportUpload`): synchronous. Body `{ "file": { "contentType": "application/pdf", "size": 182044 } }`.

**Sample Response** `201`: `{ "uploadId": "…", "expiresAt": "2026-12-11T16:15:00Z", "file": { "url": "https://…", "headers": { "Content-Type": "application/pdf" } } }`.

**Error codes:** `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-035-01 | Ask, send, confirm | An active supplier | Ask for a PDF; send the bytes; confirm (UC-PAY-036) | `201`, then `200` | The pending row's purpose `invoice-support`, owner the supplier, key under `invoice-support/<supplier>/`; after the confirm `ATTACHED` | api |
| TC-PAY-035-02 | Refusals | A supplier; another tenant's supplier | A `text/plain` file; 10 000 001 bytes; no `file`; another tenant's supplier; an unknown id; as a reader without `supplier_invoice.post` | `422 FILE_TYPE_NOT_ALLOWED`; `422 FILE_TOO_LARGE`; `400`; `404` twice; `403` | Nothing prepared | api |

---
