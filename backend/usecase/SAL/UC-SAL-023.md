### UC-SAL-023: Change a quote

**Goal:** A seller corrects an open quote before it is converted.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030). A merge patch of UC-SAL-022's body: a field not sent keeps its value; `customerId` or `prospect` replaces the party (the other is cleared); `lines`, when sent, replace the lines whole, priced again (the tier when no price is sent); lines not sent keep their prices and list prices. The figures are computed again on every change (the rate and the exemption of the date), and the customer, when the quote names one, must be `ACTIVO` again. Only while the quote is `ABIERTA` (or `VENCIDA`) and no live sale names it.

**Slice 19c** (built 2026-12-09): a quote never becomes a sale of fixed assets (UC-SAL-003 A14 allows no `quoteId`).

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Editar" on the quote's page |

**Preconditions:** Permission `sale.create`. The quote `ABIERTA`, not converted.

**Postconditions (Success):** The quote at its version plus one with its new content and lines; an `audit_event` `quote.update` (INFO) with the summary before and after.

**Rules:** BR-SAL-030, BR-SAL-031, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-CLI-001, BR-INV-006, BR-INV-017, BR-TAX-001, BR-NUM-002, BR-APR-005

**Prototype:** none.

**Lock order:** the quote `FOR NO KEY UPDATE` → the customer (`Customers.share`) → the branch `FOR SHARE` → the products read → the update, the lines deleted and inserted.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes the quote on the edit page (the same form as UC-SAL-022) and saves |
| 2 | Web | Sends `PATCH /api/v1/quotes/{id}` with `If-Match` |
| 3 | System | Validates the body as UC-SAL-022's, each field only when sent (a field sent as `null` that cannot be empty is `REQUIRED`; `notes` `null` clears it) |
| 4 | System | In one transaction: locks the quote (E2), checks its version (E5) and its state (E4); merges the patch; a date in another year than the number's is refused (E3); shares the customer, `ACTIVO` (E6); checks a new branch and the products of new lines (E7); prices, splits and updates the quote; replaces its lines; inserts the `audit_event` |
| 5 | System | Answers `200` with the quote and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.create` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

**E3: Body invalid** (at Steps 3 and 4) [api] `VALIDATION_FAILED` (BR-SAL-030, BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-022 E3; also a `quoteDate` in another year than the quote's: `OUT_OF_RANGE` with `min` and `max` the year's first and last day (the number keeps its year) |

**E4: Not open** (at Step 4) `SAL_QUOTE_STATUS_INVALID` (BR-SAL-030, BR-SAL-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The quote is `ANULADA`, or a live sale names it: `409` with `params.status` (`ANULADA`, `CONVERTIDA`) and, when converted, `params.sale` (the sale's number). The database refuses it too (`quote_guard`, `quote_line_guard`) |

**E5: Stale version** (at Step 4) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match`: `428` |

**E6: A customer that is not ACTIVO** (at Step 4) `SAL_CUSTOMER_NOT_ACTIVE` (BR-SAL-030, BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.customer` and `params.status` |

**E7: A product not for sale** (at Step 4) `INV_PRODUCT_NOT_FOR_SALE` (BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only when `lines` are sent: `422` with `params.product` and `params.lineNo` |

#### Alternative Flows

**A1: The header only** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `lines` the stored lines are kept with their prices (a product turned off since is not checked); the figures follow the new date, discount and party |

#### API Endpoint

`PATCH /api/v1/quotes/{id}`: synchronous. `@RequiresPermission("sale.create")`. **`If-Match` required.** Body: any part of UC-SAL-022's (`QuotePatchRequest`).

**Sample Request** `If-Match: "1"`

```json
{ "validityDays": 30, "discount": 500, "lines": [ { "productId": "…", "quantity": 4000 } ] }
```

**Sample Response** `200`, `ETag: "2"`: the quote with its new lines and figures.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_QUOTE_STATUS_INVALID` (409), `SAL_CUSTOMER_NOT_ACTIVE` (422), `INV_PRODUCT_NOT_FOR_SALE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-023-01 | A change | An open quote at version 1 | New validity, discount, notes and two lines; then a prospect and `notes: null` | `200`, `ETag: "2"`; `200` | `validUntil`, totals and lines changed; the party replaced and the notes cleared, the lines kept; two `quote.update` | api |
| TC-SAL-023-02 | Versions and body (E3, E5) | An open quote | `If-Match: "7"`; none; `discount: null` | `412`; `428`; `400` | Unchanged | api |
| TC-SAL-023-03 | Not open (E4) | A converted quote; a cancelled one | A change of each | `409 SAL_QUOTE_STATUS_INVALID` with `CONVERTIDA` and the sale's number; `409` | Unchanged | api |
| TC-SAL-023-05 | The number's year (E3) | The clock at 2027-01-05; a quote dated that day | `quoteDate` 2026-12-30; then 2027-01-04 | `400 VALIDATION_FAILED` `quoteDate` `OUT_OF_RANGE` with `min` 2027-01-01; `200` | The number keeps 2027 | api |
| TC-SAL-023-04 | On screen | An open quote (the spec creates it) | "Editar", a new line, save | The page | The new total | e2e |
