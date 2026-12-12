### UC-PAY-015: Discard a waiting invoice

**Goal:** The accountant ends a waiting invoice that will not post, so its DTE can be recorded again as it should be.

**Description:** Moves a `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA` invoice to `DESCARTADA` with a reason of 1 to 500 characters (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-023, the list's decision 4: `supplier_invoice.post`, the recorder included, since nothing posted, BR-APR-007 does not apply). Nothing is posted or reversed. The invoice keeps its `CMP` number (BR-NUM-002), stops holding its order's quantities, frees its DTE for a new record (BR-PAY-002) and no longer holds its month's close (BR-PER-005). `DESCARTADA` is terminal. A `PENDIENTE_AUTORIZACION` invoice's round ends with it: the discarder withdraws it (`Approvals.withdraw`, the round `WITHDRAWN` with a `WITHDRAW` step; ADR-0017, amendment 5 as extended with slice 12c stage 4, db-reviewer W5 of stage 3), and the invoice's guard refuses the discard otherwise; a `DIFERENCIA_RECHAZADA` invoice's round is already `REJECTED`.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Descartar" on a waiting invoice's page (stage 5), writes the reason, confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.post`; the invoice is `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`.

**Postconditions (Success):** Status `DESCARTADA` with `discard_reason`, `discarded_at` and `discarded_by`; `version` one higher; a `PENDIENTE_AUTORIZACION` invoice's round `WITHDRAWN` with the discarder's `WITHDRAW` step; a received DTE row linked to it analysed as pending again (UC-INT-003 A2); an `audit_event` `supplier_invoice.discard` (WARNING) with the number, the status it had and the reason.

**Rules:** BR-PAY-023, BR-PAY-002, BR-PER-005, BR-APR-005

**Prototype:** none (as UC-PAY-012).

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order (so a discard and a record billing the order meet in one order).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Descartar"; a dialog says the invoice will not post and its DTE can be recorded again, and asks for "Motivo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/discard` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the invoice; checks it is `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, then the version; locks its order |
| 4 | System | Withdraws the open round of a `PENDIENTE_AUTORIZACION` invoice (`Approvals.withdraw`); sets `DESCARTADA` with the reason, the time and the caller; inserts the `audit_event`; answers `200` with the invoice and the new `ETag` |
| 5 | Web | Shows "Se descartó la factura {número}." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.post` |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PAY-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E3: Wrong status** (at Step 3) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice posted (`CONTABILIZADA`: it is voided instead, UC-PAY-004), was voided, or is already `DESCARTADA`. Answers `409` with `params.status` |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

**A1: A received DTE's invoice** (at Step 4) (BR-INT-005, UC-INT-004 A4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row recorded with the invoice stays `REGISTRADA` with its link, and UC-INT-003 analyses it as pending again, as after a void; it can be recorded again (TC-INT-004-19) |

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/discard`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the invoice with `status` `DESCARTADA`, `discardReason`, `discardedAt`, `discardedBy`, `entry` `null`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_INVOICE_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-015-01 | Discarded with a reason, its DTE freed | A waiting invoice of DTE D | Record D again; discard; record D again at the order's price; discard and authorise the discarded one | `409 PAY_DUPLICATE_INVOICE`; `200` `DESCARTADA` with the reason, who and its number; `201` `CONTABILIZADA`; `409 PAY_INVOICE_STATUS_INVALID` twice | `heldQuantity` 0 after the discard; one `supplier_invoice.discard` | api |
| TC-PAY-015-02 | A rejected invoice is discarded too | A `DIFERENCIA_RECHAZADA` invoice | Discard; cancel the order | `200` `DESCARTADA`; the cancel `200` | The order `APROBADA` before the cancel | api |
| TC-PAY-015-03 | What cannot be discarded | A posted invoice, then voided; a waiting one | Discard the posted and the voided ones; the waiting one with a blank and a 501-character reason, as the reader, with `If-Match: "0"`, without it; a random id | `409 PAY_INVOICE_STATUS_INVALID` twice; `400` twice; `403` with `supplier_invoice.post`; `412`; `428`; `404` | The waiting invoice unchanged | api |
| TC-PAY-015-04 | A discard frees the month's close | A waiting invoice dated today | Close today's period; discard; close again | `409 PER_DOCUMENTS_PENDING`; `200`; `200` | | api |
| TC-PAY-015-05 | A rejected, then discarded, invoice creates no asset (revision 19a stage 2, BR-AST-005) | An invoice of two laptops above its order's price, waiting | Reject it; discard it | `DIFERENCIA_RECHAZADA`, then `DESCARTADA`; no asset at either step | No `fixed_asset.create` event (assets' `InvoiceAssetsWaitingApiTest`) | api |

---
