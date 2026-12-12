### UC-PAY-037: Mark a non-FEL invoice's support reviewed

**Goal:** Another person than the recorder checks the support of a non-FEL invoice and marks it reviewed, so that "Soporte por revisar" empties.

**Description:** Designed and built with slice 14b stage 2 (2026-12-11; BR-PAY-041, BR-APR-002). A `NOFEL` invoice carries no SAT authorisation, so its support is checked by a second person: the review is written once, by another person than the recorder, on an invoice that is neither voided nor discarded, and never undone. The database's guard backs each of these (`supplier_invoice_guard`, as restated by the migration `pay_invoice_support`). The review changes no amount, no entry and no balance.

| Field | Value |
|---|---|
| Primary Actor | Accountant, treasurer, purchasing assistant (`supplier_invoice.post`), not the recorder |
| Trigger | "Marcar soporte revisado" on the invoice's page |

**Preconditions:** Permissions `supplier_invoice.read` (the page) and `supplier_invoice.post`; the invoice has a support, is not `ANULADA` or `DESCARTADA`, and its support is not reviewed.

**Postconditions (Success):** `support_reviewed_at` and `support_reviewed_by` set, `version` one higher; an `audit_event` `supplier_invoice.support_review` (INFO) with the number.

**Rules:** BR-PAY-041, BR-APR-002

**Prototype:** none (V231 attaches the support; its review by a second person is the 14-rest list's design, decision under N-13 a).

**Lock order:** the invoice `FOR NO KEY UPDATE`.

**Counts:** "Soporte por revisar" on "Facturas de proveedor" loses the invoice.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the support ("Ver soporte"), then clicks "Marcar soporte revisado" and confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/support/review` with `If-Match` |
| 3 | System | Checks `supplier_invoice.post`; locks the invoice (E2); checks the version (E3), the status and that it is not reviewed (E4), and the person (E5); writes the review; the audit event |
| 4 | System | Answers `200` with the invoice (UC-PAY-002) and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005). **E2: Not found** (at Step 3) `RESOURCE_NOT_FOUND` (404): no such invoice, another company's, or an invoice without a support. **E3: Stale or missing version** [api] `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428). **E4: Not allowed** (at Step 3) `PAY_SUPPORT_NOT_ALLOWED` (422) with `params.reason` `STATUS` (voided or discarded) or `REVIEWED` (reviewed already) (BR-PAY-041). **E5: The recorder** (at Step 3) `PAY_SUPPORT_REVIEW_BY_RECORDER` (409): the person recorded the invoice, ADMIN included (BR-APR-002, BR-PAY-041); the web hides the button for the recorder.

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/support/review` (`reviewSupplierInvoiceSupport`): synchronous; no body. **`If-Match` required.**

**Sample Response** `200`, `ETag: "2"`: the invoice with `support { "contentType": "application/pdf", "size": 182044, "download": {…}, "reviewedBy": { "id": "…", "name": "…" }, "reviewedAt": "…" }`.

**Error codes:** `PAY_SUPPORT_NOT_ALLOWED` (422), `PAY_SUPPORT_REVIEW_BY_RECORDER` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-037-01 | Review | A `NOFEL` invoice recorded by A | B reviews it | `200` | `support.reviewedBy` B; one `supplier_invoice.support_review` event; `version` rises; the list's `supportPending=true` no longer has it | api |
| TC-PAY-037-02 | Refusals | The invoice; a `FACT` invoice; a voided `NOFEL` invoice | A reviews it; B twice; B on the `FACT`; B on the voided; `If-Match: "0"`; none | `409 PAY_SUPPORT_REVIEW_BY_RECORDER`; `200` then `422` `REVIEWED`; `404`; `422` `STATUS`; `412`; `428` | Nothing else changes | api |
| TC-PAY-037-03 | The database's guard | A recorded `NOFEL` invoice; a reviewed one | As the application role: write the review as the recorder; review again; change `support_file_id`; clear the review | Each refused by `supplier_invoice_guard` | | api |
| TC-PAY-037-04 | Review on screen | A `NOFEL` invoice recorded by another person | Filter "Soporte por revisar"; open it; "Ver soporte"; "Marcar soporte revisado" | The page shows who reviewed it | The filter no longer lists it | e2e |

---
