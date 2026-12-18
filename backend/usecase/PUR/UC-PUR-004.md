### UC-PUR-004: Change a draft

**Goal:** The purchasing assistant corrects their draft before submitting it.

**Description:** Replaces the draft's header and lines as a whole with the body (`PUT`: the whole state is sent, as UC-COA-007 does). Only a `BORRADOR` order, and only by its creator (BR-PUR-002). The number never changes, so the order date stays within the number's year. The amounts, total and level are computed again.

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** as UC-PUR-003: each save copies the card's presentation again (a draft follows its card until it is submitted); A1 compares the stored lines with what the save would write, the card's presentation of now included, so a card changed since the last save is no A1.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Editar" on their draft's page (`/compras/ordenes/{id}/editar`, the new-order page filled in); changes; "Guardar borrador" or "Guardar y enviar a revisión" |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.create`; the order is `BORRADOR` and the caller created it.

**Postconditions (Success):** The draft holds the new header and lines, `version` one higher; an `audit_event` `purchase_order.update` with the number and, before and after, the changed header fields and the total, level and number of lines.

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-PUR-026, BR-PUR-027, BR-REP-034):** as UC-PUR-003: the body carries `businessLineId` and each `GASTO` or `ACTIVO_FIJO` line its `accountId`, checked the same way (E8, E9), and A1 compares the business line and the lines' accounts too, so a save that changes only them is no "nothing changes"; the audit event's changed fields include `businessLineId`.

**Rules:** BR-PUR-002, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003, BR-INV-017, BR-APR-005, BR-PUR-026, BR-PUR-027, BR-AST-007, BR-PAY-009, BR-DIM-001, BR-REP-034

**Revision 12a-2 (designed 2026-12-03; built 2026-12-03, stage 2):** an `INVENTARIO` line's product must be available for purchase (E7, BR-INV-017).

**Prototype:** none: a draft is a dead end in the prototype (L7312). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Editar", changes header fields or lines, clicks "Guardar borrador" |
| 2 | Web | Sends `PUT /api/v1/purchase-orders/{id}` with the whole body and `If-Match: "<version>"` |
| 3 | System | Validates the body as UC-PUR-003 step 3, the references included |
| 4 | System | In one transaction: locks the order where the id and the version match; checks it is `BORRADOR` and the caller is its creator; checks the order date's year is the number's; replaces the lines (delete and insert), updates the header, the total and the line count; inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se guardó el borrador." and the order's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.create` |

**E2: Invalid body or reference** (at Step 3) `VALIDATION_FAILED` (BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PUR-003 E2 and E3. A field left out is `REQUIRED` when the draft's body requires it (a `PUT` sends the whole state) |

**E3: Order date in another year** (at Step 4) `VALIDATION_FAILED` (BR-PUR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The new `orderDate` is outside the year of the order's number: `OUT_OF_RANGE` on `orderDate` with `params.min` and `params.max` the first and last day of that year (and `max` not after today). A draft for another year is cancelled (UC-PUR-009) and created again |

**E4: Not a draft** (at Step 4) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `BORRADOR`. Answers `409` with `params.status`; nothing changes |
| 2 | Web | Reloads the order's page |

**E5: Not the creator** (at Step 4) `PUR_NOT_DRAFT_CREATOR` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller did not create the draft (the administrator included). Answers `403`; nothing changes |
| 2 | Web | "Editar" is shown only to the creator |

**E6: Stale or missing version, not found** (at Step 4) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` for an unknown id, another tenant's, or not a UUID |
| 2 | Web | On `412` says someone changed the order, reloads it and keeps the page's values to apply again |

**E7: A product not for purchase** (at Step 3) `INV_PRODUCT_NOT_FOR_PURCHASE` (BR-INV-017) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `INVENTARIO` line names a product that is not available for purchase, read under the share lock the order takes on its products: `422` with `params.product` (its code) and `params.lineNo`, the first such line; nothing is saved. The form's picker offers only products for purchase (UC-INV-001's `purchasable=true`), so this answers a product turned off while the form was open. Submitting, reviewing and authorising the order check nothing more |

**E8: A line without its account** (at Step 3) `PUR_LINE_ACCOUNT_REQUIRED` (BR-PUR-026): as UC-PUR-003 E7: `422` with `params.lineNo`.

**E9: An account the line may not have** (at Step 3) `PUR_LINE_ACCOUNT_NOT_ALLOWED` (BR-PUR-026): as UC-PUR-003 E8: `422` with `params.lineNo` and `params.reason`.

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body repeats the stored header and lines. Answers `200` with the order as it is: same `version`, no `audit_event`. The `If-Match`, status and creator checks still apply |

**A2: Save and submit** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | As UC-PUR-003 A1, with the `ETag` of this answer |

**A3: The budget hint** (at Step 1) (BR-REP-034, ADR-0029; web, B3 stage 4): with `budget_availability.read` or `budget.read`, the web asks UC-PUR-033 for the cells of the draft's lines and UC-REP-040 for each cell with an account, with the order's date month and the line's base (IVA credited out); beside the line it shows "Disponible Q…" and the state, and a notice when the line would leave the cell below zero or at or above the year's threshold. Saving, submitting and approving go on exactly as without it: nothing is stored on the order and nothing is refused because of a budget (R-24).

#### API Endpoint

`PUT /api/v1/purchase-orders/{id}`: synchronous. **A difference from `API_CONVENTIONS.md`, section 4:** a draft's header and lines are replaced as a whole, so the edit is a `PUT` of the whole state (the draft's body), not a merge patch; it keeps the conventions of an edit: **`If-Match` required** (`412`, `428`), only while the state allows editing. `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`: the sample request of UC-PUR-003 with the second line's `unitPrice` 120000.

**Sample Response** `200`, `ETag: "2"`: the order with `total` 660000, `approvalLevel` 2 and its `lines`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_PURCHASE` (422, revision 12a-2, built), `PUR_ORDER_STATUS_INVALID` (409), `PUR_NOT_DRAFT_CREATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)., `PUR_LINE_ACCOUNT_REQUIRED` (422), `PUR_LINE_ACCOUNT_NOT_ALLOWED` (422)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-004-01 | Edit a draft on screen | The purchasing assistant's draft of two lines, created by the spec | "Editar"; remove a line, change a price; "Guardar borrador" | The notice; the page with one line and the new total | The level follows the total | e2e |
| TC-PUR-004-02 | Replaced as a whole | A draft of three lines at version 1 | `PUT` with two lines | `200`, `ETag: "2"` | Lines 1 and 2 only, the third gone; `total`, `lineCount`, `approvalLevel` recomputed; number unchanged; one `audit_event` `purchase_order.update` with the total and line count before and after | api |
| TC-PUR-004-03 | Not the creator | A draft created by A | B (with `purchase_order.create`) and the administrator `PUT` it | `403 PUR_NOT_DRAFT_CREATOR` each | Draft unchanged; no audit event | api |
| TC-PUR-004-04 | Not a draft | An order pending review; a cancelled one | `PUT` each as its creator | `409 PUR_ORDER_STATUS_INVALID` with `params.status` | Unchanged | api |
| TC-PUR-004-05 | Stale and missing `If-Match`, nothing changes | A draft at version 2 | `If-Match: "1"`; no header; the stored body with `If-Match: "2"` | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED`; `200` with `version` 2 | No audit event for any | api |
| TC-PUR-004-06 | Date in another year, invalid body | A draft numbered in the current year | `orderDate` 31 December of the year before; no `lines`; a `number` field | `400 VALIDATION_FAILED`: `OUT_OF_RANGE` on `orderDate` with `min` and `max`; `REQUIRED` on `lines`; `UNKNOWN_FIELD` on `number` | Unchanged | api |
| TC-PUR-004-07 | Tenant isolation and no permission | A draft of tenant A | `PUT` as a user of B with `purchase_order.create`; as a reviewer of A | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `purchase_order.create` | | api |
| TC-PUR-004-08 | A product not for purchase on a change (revision 12a-2, stage 2; E7) | A draft naming a good, turned off since | `PUT` the draft with its other line changed, the good kept (an unchanged body is A1); with that line removed | `422 INV_PRODUCT_NOT_FOR_PURCHASE`; `200` | | api |
| TC-PUR-004-09 | The business line and the lines' accounts are saved, compared and audited (B3; A1, E8, E9) | A draft | The same body; only the business line changed; only a line's account changed; a line without its account; an account on an inventory line; the business line cleared | `200` with the same version; `200` version 2; `200` version 3; `422` `PUR_LINE_ACCOUNT_REQUIRED`; `422` `PUR_LINE_ACCOUNT_NOT_ALLOWED`, version still 3; `200` | The audit events name `businessLineId` and `lineAccounts` when they change | api |
| TC-PUR-004-10 | A draft saved before B3, a GASTO line without an account (B3; E8) | A draft whose line has no account, as the owner | Save it again without the account; save it with it; submit another such draft | `422` `PUR_LINE_ACCOUNT_REQUIRED`; `200`; the submit is `200` (UC-PUR-005 does not re-check accounts) | | api |
