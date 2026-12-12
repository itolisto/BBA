### UC-INV-021: Record an opening load

**Goal:** Put the stock a company already holds at one branch into the books when it starts on BBA CORE.

**Description:** Records a load of 1 to 499 lines for one branch and one cut date, typed or read by the browser from a CSV; saving posts it at once (c-23 a): the load takes its `INI` number, each product's inventory account is fixed, one AP entry posts (each line's value debited on its product's inventory account, the total credited on the counter account the load names) and each line enters the stock as an `APERTURA` (BR-INV-021). Slice 12f (c-70 b, a-29 c; the counter account equity only, provisional on a-59 b).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Carga inicial" › "Nueva carga" › "Registrar carga", confirmed |

**Preconditions:** Permission `stock_opening.create`. The company has an open period for the cut date.

**Postconditions (Success):** One `stock_opening` `CONTABILIZADA` with its lines, `version` 1; one entry AP, origin `INVENTORY`, document `STOCK_OPENING`; one `APERTURA` per line; each product's inventory account fixed; an `audit_event` `stock_opening.create` (INFO) with the number, branch, cut date, counter account, line count, total and source (the lines are the load's own record).

**Rules:** BR-INV-021, BR-INV-015, BR-INV-001, BR-INV-009, BR-JRN-010, BR-NUM-001, BR-NUM-002, BR-DIM-002, BR-APR-005

**Prototype:** V136 `INV60` `opening()` (L13417): one item at one branch, refused while the branch has movements of it or the item has no inventory account; an `AJUSTE_ENTRADA` and an entry against an equity account.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the branch, the cut date, the counter account and, with `dimension.read`, a cost centre; types the lines or imports a CSV (the browser reads it and shows unknown codes and repeated rows first); sees the entry's preview; "Registrar carga", confirms |
| 2 | Web | Sends `POST /api/v1/stock-openings` with an `Idempotency-Key` |
| 3 | System | Checks `stock_opening.create`; validates the body: 1 to 499 lines, each product once, quantities and values above zero, the cut date not after today (Guatemala) |
| 4 | System | In one transaction: locks the branch and the cost centre `FOR SHARE` (each active); reads the counter account (an active posting equity account, no system role, no bank account's) |
| 5 | System | Locks the products `FOR NO KEY UPDATE` in id order; each is the company's, active and a `PRODUCTO`; fixes each one's inventory account (BR-INV-015); a product for which none resolves is refused |
| 6 | System | Under those locks, checks that no product has a movement at the branch other than a voided load's pair, and that the cut date is not before such a pair's date |
| 7 | System | Takes the number `INI-YYYY-NNNNNN` (year of the cut date) and inserts the load and its lines |
| 8 | System | Posts the entry through `ledger.api.Postings` (type AP, dated the cut date, reference the load's number; line n debits line n's product's account with its value and its item's business line, the last line credits the counter account with the total; the branch and the cost centre on every line) |
| 9 | System | Inserts one `APERTURA` per line, in product id order, dated the cut date, at the line's quantity and value; writes the audit event |
| 10 | System | Answers `201` with the load (UC-INV-020's shape), its `ETag` and `Location` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_opening.create` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-021, BR-JRN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with every field error: `REQUIRED`; `INVALID_FORMAT`; `OUT_OF_RANGE` (`cutDate` after today, `lines` empty or above 499, a quantity or value not above zero or above its maximum); `NOT_ALLOWED_VALUE` (`source`); `NOT_UNIQUE` on `lines[n].productId` (the second occurrence); `UNKNOWN_FIELD` |

**E3: Branch or cost centre** (at Step 4) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: `REFERENCE_NOT_FOUND` or `REFERENCE_INACTIVE` on `branchId` or `costCenterId` |

**E4: Counter account not allowed** (at Step 4) `VALIDATION_FAILED` (BR-INV-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`, or `REFERENCE_NOT_ALLOWED` on `counterAccountId` (a group account, not of the equity family, named by a system role, or a bank account's ledger account) |

**E5: Product not allowed** (at Step 5) `VALIDATION_FAILED` (BR-INV-021, BR-INV-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: `REFERENCE_NOT_FOUND` (not the company's), `REFERENCE_INACTIVE` or `REFERENCE_NOT_ALLOWED` (a `SERVICIO`) on `lines[n].productId`, read under the product's lock |

**E6: The product has movements at the branch** (at Step 6) `INV_OPENING_HAS_MOVEMENTS` (BR-INV-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.line` (1-based, the first in line order) and `params.product` (code); nothing is written. Two loads that share a product and a branch serialise on the product, and the second gets this |

**E7: Before a voided load's exit** (at Step 6) `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.product` and `params.lastDate`: a voided load's exit at the branch is dated after the cut date (the void dates it on its own cut date, BR-INV-022); a reload is dated on or after it |

**E8: No inventory account** (at Step 5) `INV_INVENTORY_ACCOUNT_MISSING` (BR-INV-015, BR-INV-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product` (code): neither the item, nor a node above it, nor the `INVENTORY` role names an account |

**E9: The ledger refuses** (at Step 8) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_ACCOUNT_NOT_POSTING`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-*)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's own answer, unchanged (`params.line` 1-based in the entry: line n is the load's line n, the last line the counter account); nothing is written and no number is used Since slice 13b this document stays in its own month: a closed month still refuses it (strict `Postings.checkPeriod`, UC-JRN-001 A-late step 3). |

**E10: Repeated request** (at Step 2) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`; a lock wait `SERVICE_UNAVAILABLE` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body answers the stored `201`; with another body `422`; while the first runs `409`; a lock wait past the timeout `503` |

#### Alternative Flows

**A1: A product loaded again after a void** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product whose only movements at the branch are the `APERTURA` and `ANULACION_APERTURA` of voided loads is loaded as if it had none, dated on or after their date |

**A2: A product not for purchase** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Loaded: an opening is not a purchase, so `purchasable` (BR-INV-017) is not asked |

**A3: More than 499 rows in a CSV** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Says so and offers to split the rows into several loads of at most 499, recorded one after the other |

#### API Endpoint

`POST /api/v1/stock-openings`: synchronous. **`Idempotency-Key` required.** Body: `branchId`, `cutDate` (ISO), `counterAccountId`, `costCenterId` (optional, `null`), `source` (`MANUAL` or `CSV`, the audit's only; default `MANUAL`), `lines` (`[{ productId, quantity, value }]`: thousandths above 0; cents above 0, the line's total without IVA). The server receives JSON lines; no file is sent or stored.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "…", "cutDate": "2026-12-01", "counterAccountId": "…", "costCenterId": null, "source": "CSV",
  "lines": [ { "productId": "…", "quantity": 100000, "value": 1250000 } ] }
```

**Sample Response** `201`, `ETag: "1"`, `Location: /api/v1/stock-openings/{id}`: the load as UC-INV-020 answers it.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `INV_OPENING_HAS_MOVEMENTS` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `INV_INVENTORY_ACCOUNT_MISSING` (422), the ledger's codes of E9, `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-021-01 | Record a load of two lines | Two goods with no movement at the branch, one on a node naming an inventory account, one on the role; an equity account | The load | `201` | `INI-YYYY-000001`; entry AP origin `INVENTORY` dated the cut date: line 1 and 2 debit each product's account with its business line, line 3 credits the counter account the total; two `APERTURA` with the values; the products' accounts fixed; stock and average cost; audit event | api |
| TC-INV-021-02 | Field errors | none | No lines; 500 lines; quantity 0; value -1; a product twice; tomorrow; `source` `X`; an unknown field | `400` | Each field error | api |
| TC-INV-021-03 | References | An inactive branch; an inactive cost centre; a service; an inactive good; another company's product | Each | `400` | The field and its code | api |
| TC-INV-021-04 | Counter account not allowed | A group account; an asset account; an equity account a system role names; a bank account's ledger account; an inactive equity account | Each as `counterAccountId` | `400` | `REFERENCE_NOT_ALLOWED` or `REFERENCE_INACTIVE` on `counterAccountId` | api |
| TC-INV-021-05 | The product has movements | A good transferred into the branch (a purchase is `purchasing`'s, above `inventory`); another with a seeded opening | A load naming them | `409` `INV_OPENING_HAS_MOVEMENTS` | `line`, `product`; nothing written, no number used | api |
| TC-INV-021-06 | Reload after a void; before its exit | A voided load dated the 5th | A load of the same product dated the 3rd; then the 5th | `409` `INV_MOVEMENT_BEFORE_LAST`; `201` | `lastDate`; the second load's stock | api |
| TC-INV-021-07 | No inventory account | No node, no product account, no `INVENTORY` role | A load | `422` `INV_INVENTORY_ACCOUNT_MISSING` | `product` | api |
| TC-INV-021-08 | Closed month; required dimension | The cut date's month closed; a counter account requiring a project | Each | `409` `JRN_PERIOD_CLOSED`; `422` `JRN_LINE_DIMENSION_REQUIRED` with `line` the last | Nothing written | api |
| TC-INV-021-09 | Idempotency; no permission; another company's ids | none | The same key twice; another body; a user without `stock_opening.create`; another company's branch | `201` twice the same; `422`; `403`; `400` | One load | api |
| TC-INV-021-10 | The database refuses what the service would | Owner role | An `APERTURA` with no load by the application role; an `APERTURA` of a load at a product that moved; a load whose lines do not sum to its total; an entry naming the load with another date | Each refused | The trigger's refusal | api |
| TC-INV-021-11 | Two loads at once | Two loads sharing a product and a branch, in two transactions | Both | One `201`, the other `409` `INV_OPENING_HAS_MOVEMENTS` | One `APERTURA` | api |
| TC-INV-021-12 | Record a load on screen, typed and from a CSV (stage 4) | The demo's goods with no stock at a branch | "Nueva carga", two lines typed; then a CSV with an unknown code | The load's page; the unknown code shown before sending | | e2e |
