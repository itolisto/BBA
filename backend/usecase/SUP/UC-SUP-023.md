### UC-SUP-023: Remove a supplier's document

**Goal:** A document attached by mistake, or no longer valid, leaves the supplier's live documents; the record of it stays.

**Description:** Removing a document is a stated exception to "one code per action": it needs both `supplier.update` and `supplier.block` (as V231, and as `purchase_order.approve_unlimited` adds to `purchase_order.approve`), so the person who attaches documents cannot remove one alone. The row stays with who, when and why; its file is released (ADR-0019 "Release") and its `file_id` cleared, so the nightly clean-up deletes the object. Slice T-SUP.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Retirar" on a live document of the tab "Documentos" |

**Preconditions:** Permissions `supplier.update` and `supplier.block`; the document is `VIGENTE`.

**Postconditions (Success):** The document `RETIRADO` with `removedAt`, `removedBy`, `removedReason`, no file; the file `RELEASED`; the supplier's `version` + 1; an `audit_event` `supplier_document.remove` (WARNING) with the supplier's code, the document's name and the reason.

**Rules:** BR-SUP-020, BR-APR-005

**Prototype:** V231 `removeDoc` L27141, its log `PROVEEDOR_DOCUMENTO_ELIMINADO`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Retirar" on a document: a dialog with "Motivo" (required); confirms "Retirar documento" |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/documents/{docId}/remove` with `{ "reason" }` and the supplier's `If-Match` |
| 3 | System | Checks `supplier.update` (the annotation) and `supplier.block` (the service); validates the body; locks the supplier `FOR NO KEY UPDATE` and checks its version; locks the document |
| 4 | System | Checks it is `VIGENTE` (E3); releases its file; sets it `RETIRADO`; bumps the supplier's version; writes the audit event |
| 5 | System | Answers `200` with `{ "supplier": { "id", "version" }, "document": … }` and the supplier's `ETag` |
| 6 | Web | Shows the row "Retirado"; "Documento retirado." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier.update`: `403` with `params.permission` `supplier.update`; with it but without `supplier.block`: `403` with `params.permission` `supplier.block`. Nothing is locked |
| 2 | Web | "Retirar" shows only to who holds both |

**E2: Invalid body, stale or missing version, not found** (at Step 3) [api] `VALIDATION_FAILED`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or blank: `REQUIRED`; over 500: `TOO_LONG`. `412`; `428`; the supplier or the document not found, or the document another supplier's: `404` |

**E3: Already removed** (at Step 4) `SUP_DOCUMENT_STATUS_INVALID` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` `RETIRADO`; nothing changes |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/documents/{docId}/remove`: synchronous. **`If-Match` required** (the supplier's version). Body `{ "reason": "…" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_DOCUMENT_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-023-01 | Removed | A live document | `{ reason }` by a holder of both codes | `200` | `RETIRADO`, who, when, why, `file_id` null; the file `RELEASED`; the supplier's version + 1; one `audit_event` `supplier_document.remove` WARNING with the code, name and reason | api |
| TC-SUP-023-02 | Both permissions | A live document | As a holder of `supplier.update` only; of `supplier.block` only | `403` `supplier.block`; `403` `supplier.update` | Nothing changes | api |
| TC-SUP-023-03 | Twice, stale, another supplier's, isolation | A removed document; a document of supplier B | Remove it again; `If-Match: "0"`; through supplier A's path; as a user of another tenant | `409 SUP_DOCUMENT_STATUS_INVALID`; `412`; `404`; `404` | | api |
| TC-SUP-023-04 | The database keeps the record | As the owner role | Delete a document; clear a removed one's `removed_at`; change a live one's name; remove one without a reason, or with a reason not trimmed; insert a second document naming a live one's file | Refused each (a file is one document's) | BR-SUP-020 holds without the application | api |
| TC-SUP-023-05 | A document removed on screen (with TC-SUP-022-05) | The document of TC-SUP-022-05; the second company's administrator (both permissions) | "Retirar", the reason "Vencida", "Retirar documento" | "Documento retirado."; the row "Retirado" with the reason, without "Abrir" | A document left live by a failure is removed in `finally` | e2e |
