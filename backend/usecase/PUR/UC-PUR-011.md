### UC-PUR-011: Propose a revision of an approved order

**Goal:** After the difference of one of its invoices is rejected, the purchasing assistant corrects the order through a revision that is approved again.

**Description:** Writes a revision of an `APROBADA`, `FACTURADA_PARCIAL` or `FACTURADA` order (BR-PUR-010), naming the invoice of the order whose difference was rejected (`DIFERENCIA_RECHAZADA`, UC-PAY-013), with a reason (1 to 500 characters). The body lists only the lines it touches: an existing line by its `lineNo` with its new `quantity` (thousandths of the line's own presentation) and `unitPrice` (cents per presentation), or a new line as in UC-PUR-003 (no `lineNo`; an `INVENTARIO` line copies its item's presentation unless `inBaseUnit`, BR-PUR-008). The lines not listed are kept. A revision never removes a line nor changes what a line buys, and a line whose quantity changes is not set below what its posted invoices bill on it (a line left alone may stay below, billed above by an authorised excess, BR-PUR-004). The revision stores every line of the order as proposed, numbered as the order's, each existing line with its base quantity and price at the proposal, its total and its approval level, and the quote reference (absent from the body: the order's; above Q5,000.00 one is required, BR-PUR-003). It is numbered after the order's last revision and submitted at once in its own `PURCHASE_ORDER_REVISION` round (ADR-0017, amendment 5), whose steps come from the revised total (R3). The proposer is the round's submitter, barred from every later step (BR-APR-002). One revision per order is pending at a time; while it is, the order takes no new invoice nor a comparison (UC-PAY-003 E20, UC-PAY-014 E4), is not listed open for invoicing (UC-PUR-010) and is not cancelled (UC-PUR-009 E6). The order itself does not change until the revision is approved (UC-PUR-012, UC-PUR-013).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant (any holder of `purchase_order.create`, decision 3 of the 12c list) |
| Trigger | "Proponer modificación" on the order's page, from the invoice whose difference was rejected |

**Preconditions:** Permission `purchase_order.create`; the order `APROBADA`, `FACTURADA_PARCIAL` or `FACTURADA` with no pending revision; an invoice of the order `DIFERENCIA_RECHAZADA`.

**Postconditions (Success):** A `purchase_order_revision` `PENDIENTE_REVISION` with its lines and its open round, submitted by the caller; the order unchanged (its `version` too); an `audit_event` `purchase_order.revision.propose` on the order with the revision's number, the invoice, the reason, the total before and after, the level and the step count.

**Revision B3 (V270, T-BUD B3, the list approved 2026-12-14; ADR-0029, BR-PUR-026, BR-PUR-027, BR-REP-034):** an existing line of the revision keeps the order line's account, which the body does not change; a line the revision adds names its `accountId` as UC-PUR-003 does (`GASTO` or `ACTIVO_FIJO`, absent on `INVENTARIO`). Each revision line answers its `account` and `cell`; approving the revision writes the lines' accounts onto the order's lines with the rest of their content (the database proves the two agree). A line of an order saved before B3 may still have no account.

**Rules:** BR-PUR-010, BR-PUR-001, BR-PUR-003, BR-PUR-004, BR-PUR-006, BR-PUR-008, BR-APR-002, BR-PUR-026, BR-PUR-027, BR-AST-007, BR-REP-034

**Prototype:** none: V136 refuses a different invoice instead ("revise y autorice la orden antes de facturar", L13572) and has no revision; c-62 b.

**Revision UX-18 (designed 2026-12-21; the user's decision UX-18, `docs/decisions/register.md`; not built):** the Spanish name of a proposed change to an approved order is "Modificación", no longer "Revisión", which stays the name of the approval step only (`glossary.md`, "Modificación de la orden"). The texts that change are the button "Proponer modificación", the section "Modificaciones" of the order's page, the notices "Se propuso la modificación {n}." and "Se autorizó la modificación {n}; la orden quedó corregida.", and the trays "Modificaciones por aprobar" (UC-PUR-001, UC-REP-004). Identifiers, statuses, endpoints and error codes keep `revision`; no flow changes.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the order's page, "Proponer modificación": the lines with their quantity and price, editable, and "Agregar línea"; the invoice whose difference was rejected; "Motivo"; "Referencia de cotización"; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions` with the body and `If-Match` (the order's version) |
| 3 | System | Validates the body; locks the order (`FOR NO KEY UPDATE`); checks the version, the status, that no revision is pending, and that the invoice is the order's and `DIFERENCIA_RECHAZADA` (read unlocked: an invoice's own writers lock it, then the order, so they wait for this transaction) |
| 4 | System | Builds the lines: the order's lines with the body's changes (their presentation and factor kept), then the new lines numbered after them, their products read shared and checked active, `PRODUCTO` and for purchase; checks each line's base quantity and amount, and each changed quantity against what posted invoices bill on the line (BR-PUR-004's posted quantity, under the order's lock); the total; the quote reference above Q5,000.00 |
| 5 | System | In one transaction: inserts the revision (number = the order's last + 1) and its lines; opens its round (`Approvals.submit`; purchasing's trigger sets the step count from the revision's level and refuses a revision not pending or already with a round); names the round on the revision; inserts the `audit_event` |
| 6 | System | Answers `201` with the order (its `revisions`, the new one first, and `pendingRevision`), `Location` `/api/v1/purchase-orders/{id}/revisions/{number}` and the order's `ETag` |
| 7 | Web | Shows "Se propuso la modificación {n}; espera su aprobación." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `purchase_order.create`: `403` |

**E2: Invalid body** (at Steps 3 and 4) `VALIDATION_FAILED` (BR-PUR-006, BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `invoiceId` or `reason` missing (`REQUIRED`); `reason` over 500 or `quoteReference` over 60 characters (`TOO_LONG`); `lines` empty or the order's lines plus the new ones over 50 (`OUT_OF_RANGE` on `lines`); a `lineNo` that is not the order's (`REFERENCE_NOT_FOUND`) or listed twice (`NOT_ALLOWED_VALUE`); an existing line with `kind`, `productId`, `description` or `inBaseUnit` (`NOT_ALLOWED_VALUE`: what a line buys never changes); a new line as UC-PUR-003 E2 and E3; a line whose base quantity or amount is out of bounds (`OUT_OF_RANGE` on the line); any other field `UNKNOWN_FIELD`. Every fault in one answer |

**E3: Wrong order status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `APROBADA`, `FACTURADA_PARCIAL` or `FACTURADA`: `409` with `params.status` |

**E4: A revision is pending** (at Step 3) `PUR_REVISION_PENDING` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.revision` (its number); the partial unique index refuses a second one too |

**E5: No rejected difference** (at Step 3) `PUR_REVISION_NOT_ALLOWED` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `invoiceId` is not an invoice of this order in `DIFERENCIA_RECHAZADA` (another order's, posted, waiting, discarded, unknown): `422` |

**E6: An item not for purchase** (at Step 4) `INV_PRODUCT_NOT_FOR_PURCHASE` (BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A new line's item is not for purchase: `422` as UC-PUR-003 E6 |

**E7: Below what is billed** (at Step 4) `PUR_REVISION_BELOW_BILLED` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line whose quantity changes is set below what its posted invoices bill: `422` with `params.line` and `params.posted` (base thousandths) |

**E8: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` (another company's order too) |

**E9: Quote reference** (at Step 4) `PUR_QUOTE_REFERENCE_REQUIRED` (BR-PUR-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A revised total above Q5,000.00 with no quote reference: `422` with `params.threshold` and `params.total` |

**E10: An added line without its account** (at Step 3) `PUR_LINE_ACCOUNT_REQUIRED` (BR-PUR-026): `422` with `params.lineNo` (the number the new line would take).

**E11: An account the added line may not have** (at Step 3) `PUR_LINE_ACCOUNT_NOT_ALLOWED` (BR-PUR-026, BR-AST-007): `422` with `params.lineNo` and `params.reason`, as UC-PUR-003 E8.

#### Alternative Flows

**A1: Only a quote reference or a price.** A revision may change prices alone, quantities alone, add lines alone, or keep every line (a new quote reference); it is approved the same way.

**A2: The budget hint** (at Step 1) (BR-REP-034, ADR-0029; web, B3 stage 4): as UC-PUR-003 A3, on each line of the revision whose amount rises: the line's amount is its whole revised base, the month the order's date's (no hint on a line that does not rise); the order's own reservations leave Comprometido and what the order's posted invoices already billed in the line's cell comes off the amount, so it is not counted twice (UC-REP-040 A6; user 2026-12-18).

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions`: synchronous. **`If-Match` required** (the order's version). `Idempotency-Key` not used: the version and the one pending revision guard a repeat. Body `{ "invoiceId", "reason", "quoteReference"?, "lines": [{ "lineNo", "quantity", "unitPrice" } | { "kind", "productId"?, "description"?, "quantity", "unitPrice", "inBaseUnit"? }] }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "4"`

```json
{
  "invoiceId": "0193a7c2-5e1f-7d40-9a51-3c2b7e8d9f10",
  "reason": "El proveedor subió el precio de la caja; se acepta el nuevo precio.",
  "lines": [{ "lineNo": 1, "quantity": 10000, "unitPrice": 13500 }]
}
```

**Sample Response** `201`, `Location: /api/v1/purchase-orders/{id}/revisions/1`, `ETag: "4"`: the order, unchanged, with `pendingRevision` 1 and `revisions[0]` `PENDIENTE_REVISION`, its lines with `baseQuantityBefore` and `unitPriceBefore`, its `round` open with `stepCount`, and its own `version` 2.

**Error codes:** `VALIDATION_FAILED` (400), `PUR_ORDER_STATUS_INVALID` (409), `PUR_REVISION_PENDING` (409), `PUR_REVISION_NOT_ALLOWED` (422), `PUR_REVISION_BELOW_BILLED` (422), `PUR_QUOTE_REFERENCE_REQUIRED` (422), `INV_PRODUCT_NOT_FOR_PURCHASE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)., `PUR_LINE_ACCOUNT_REQUIRED` (422), `PUR_LINE_ACCOUNT_NOT_ALLOWED` (422)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-011-01 | Propose on screen | An approved order, an invoice of it whose difference the spec rejects | "Proponer modificación", a new price, a reason, confirm | The notice; "Modificaciones" shows revision 1 "Pendiente de revisión" | The order's lines unchanged | e2e |
| TC-PUR-011-02 | Proposed | An approved level-1 order, an invoice of it rejected | A changes line 1's price and adds a GASTO line | `201`, `Location`; the revision `PENDIENTE_REVISION`, one step | Its lines: line 1 changed with its before-values, line 2 new with none; the order's `version` and lines unchanged; the round's `SUBMIT` by A; one `audit_event` | api |
| TC-PUR-011-03 | Level by the revised total | The same, the revised total above Q25,000.00 with a quote reference | propose | The round has two steps; `approvalLevel` 3 | — | api |
| TC-PUR-011-04 | Refusals | An order with no rejected invoice; a draft; an order with a pending revision | propose with an invoice of another order; on the draft; a second revision | `422 PUR_REVISION_NOT_ALLOWED`; `409 PUR_ORDER_STATUS_INVALID`; `409 PUR_REVISION_PENDING` with `params.revision` | Nothing written | api |
| TC-PUR-011-05 | Below billed | Line 1 of 10 units with 6 posted | set line 1 to 5; set line 2 (nothing posted) to 1 and keep line 1 | `422 PUR_REVISION_BELOW_BILLED` with `line` 1 and `posted` 6000; `201` | — | api |
| TC-PUR-011-06 | Body | — | an unknown `lineNo`, a `lineNo` twice, a `kind` on an existing line, an empty list, a total above Q5,000.00 with no quote reference | `400` with each field error; `422 PUR_QUOTE_REFERENCE_REQUIRED` | — | api |
| TC-PUR-011-07 | Version, tenant, permission | — | stale `If-Match`; none; another company's order; a reader | `412`, `428`, `404`, `403` | — | api |
| TC-PUR-011-08 | The database's guards | As the owner role | a revision on a draft order; a second pending one; a revision dropping a line; a revision line changing a line's item; a round opened twice; a pending revision with no round at commit; a `WITHDRAW` step by another user than the proposer; a `WITHDRAW` on a purchase order's round; the revision's round approved with the revision left pending; the revision `RETIRADA` with its round open; the kind of a product only a pending revision's new line names | Each refused by its guard or check | — | api |
| TC-PUR-011-09 | A line the revision adds names its account; the kept lines keep theirs (B3; E10, E11) | An approved order with an `INVENTARIO` and a `GASTO` line, an invoice with a rejected difference | Add a `GASTO` line without account; an `INVENTARIO` line with one; an `ACTIVO_FIJO` line on an expense account; a `GASTO` line on a group account; an existing line with an `accountId`; then a valid line, approved | `422` `PUR_LINE_ACCOUNT_REQUIRED` with `lineNo` 3; `422` `PUR_LINE_ACCOUNT_NOT_ALLOWED` with `NOT_FOR_INVENTORY`, `ASSET_ACCOUNT`, `EXPENSE_ACCOUNT`; `400` `NOT_ALLOWED_VALUE` on `lines[1].accountId`; the order's lines carry the accounts, the database agrees | The revision's lines answer `account` and `cell`; no revision was written by a refusal | api |
| TC-PUR-011-10 | The hint on a revision's line on screen (B3; A2) | An approved order with a `GASTO` line of 1 500.00 on a budgeted cell; the proposer holds `budget_availability.read` | In "Proponer modificación", raise that line's price past what the cell has left | The line shows "Disponible" and the overdraw warning; the stock line shows none; closing the dialog saves nothing | `data-warning` | e2e |
| TC-PUR-011-11 | An approved order from before B3, its GASTO line without an account, is revised and applied (B3; E10 only for added lines) | An approved order whose GASTO line has no account, as the owner; a rejected invoice | Propose a price revision of line 1; review it | `201`; `200`, the order keeps the line without an account | | api |
