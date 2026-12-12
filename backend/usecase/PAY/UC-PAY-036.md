### UC-PAY-036: Confirm a non-FEL document's support

**Goal:** Once the file is sent, the store reads it back and the support becomes one an invoice may cite.

**Description:** Designed and built with slice 14b stage 2 (2026-12-11; BR-PAY-041, ADR-0019 as amended). The store reads the object back, checks its signature is the declared type (a PDF's `%PDF-`, an image's own) and its size, and marks the row `ATTACHED`. The answer's `id` is the file's id, which UC-PAY-003 cites as `supportFileId`. Only the person who asked for the upload confirms it. A confirmed support no invoice cites is released by the nightly clean-up a day after its confirm (A1).

| Field | Value |
|---|---|
| Primary Actor | The person who asked for the upload (UC-PAY-035) |
| Trigger | The web, once the bytes are sent |

**Preconditions:** Permission `supplier_invoice.post`; an upload of purpose `invoice-support` asked by the person, pending and unexpired.

**Postconditions (Success):** The `stored_file` row `ATTACHED`; an `audit_event` `invoice_support.confirm` (INFO) with the supplier, the type and the size.

**Rules:** BR-PAY-041

**Prototype:** as UC-PAY-035.

**Lock order:** the store's own (the upload's row).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `PUT /api/v1/invoice-supports/{uploadId}/confirm` |
| 2 | System | Checks `supplier_invoice.post`; reads the upload's supplier among the person's uploads of the purpose (E2); the store reads the object back and checks it (E3); marks it `ATTACHED`; the audit event |
| 3 | System | Answers `200` with `{ id, supplierId, contentType, size, download }` |
| 4 | Web | Shows the support's name and size on the form, with "Ver" and "Quitar" (quitar only forgets it on the form; the clean-up releases it) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005). **E2: No such upload** (at Step 2) `FILE_UPLOAD_NOT_FOUND` (422): unknown, another person's, of another purpose, expired or confirmed already (ADR-0019). **E3: The file is not what was declared** (at Step 2) `FILE_NOT_UPLOADED`, `FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED` (422), the store's own: never sent, over the size, or its bytes not the declared type (BR-PAY-041).

#### Alternative Flows

**A1: Never cited** (after Step 3): the purchasing nightly job (03:40 Guatemala; `bba.invoice-support.cleanup.enabled`, on unless configured off) releases each confirmed support no invoice cites, confirmed more than 24 hours before, under its supplier's lock (the lock UC-PAY-003 holds while it checks and inserts), cited-or-not read again under it; the store's purge then deletes the object (ADR-0019 as amended; provisional).

#### API Endpoint

`PUT /api/v1/invoice-supports/{uploadId}/confirm` (`confirmInvoiceSupport`): synchronous; no body. The path names the upload: the file's id is not known before the confirm (the list's `{fileId}`, renamed).

**Sample Response** `200`: `{ "id": "…", "supplierId": "…", "contentType": "application/pdf", "size": 182044, "download": { "url": "https://…", "expiresAt": "…" } }`.

**Error codes:** `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TOO_LARGE` (422), `FILE_TYPE_NOT_ALLOWED` (422), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-036-01 | Confirm | An upload sent | Confirm | `200` | `ATTACHED`; one `invoice_support.confirm` event; the answer's `id` the file's | api |
| TC-PAY-036-02 | Refusals | An upload of another person; one whose bytes are a text declared as PDF; one confirmed already | Confirm each | `422 FILE_UPLOAD_NOT_FOUND`; `422 FILE_TYPE_NOT_ALLOWED`; `422 FILE_UPLOAD_NOT_FOUND` | Nothing attached | api |
| TC-PAY-036-03 | The clean-up | Three confirmed supports: one cited by an invoice, one uncited confirmed 25 hours ago, one uncited confirmed an hour ago | Run the clean-up | Only the second released | The first frozen with its invoice; the third still citable | api |

---
