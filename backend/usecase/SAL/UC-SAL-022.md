### UC-SAL-022: Create a quote

**Goal:** A seller offers prices to a customer or a prospect, with lines, a discount and a validity, before any sale.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030; the user's answer c-96 b and the approved list). The quote is priced as a sale is (the list price at the quote's branch by default, the branch's price or else the tier, BR-INV-024, as `Products.salePrices` answers since slice 12d; the header discount shared, the IVA split at the date's rate, the customer's exemption if valid on the quote date) and numbered `COT-YYYY-NNNNNN` (BR-NUM-002 widened). It moves no stock, credit or ledger account, and checks no credit limit or stock.

**Slice 19c** (built 2026-12-09): a quote has product and service lines only; an asset is sold on a sale invoice with its own authorisation (UC-SAL-003 A14) and never through a quote: a line with `fixedAssetId` is refused as an unknown field (`VALIDATION_FAILED`, `UNKNOWN_FIELD`).

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Nueva cotización" on the list |

**Preconditions:** Permission `sale.create`. The page reads customers (`customer.read`), branches and products (`product.read`), as the issue page does; the branch picker reads UC-DIM-005 (`dimension.lookup` or `dimension.read`, BR-AUTH-017, 2026-12-21).

**Postconditions (Success):** A `quote` `ABIERTA` at version 1 with its lines; the `COT` counter one higher; an `audit_event` `quote.create` (INFO) with the number, the party, the date, the validity, the discount, the total and the line count.

**Rules:** BR-SAL-030, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-CLI-001, BR-INV-006, BR-INV-017, BR-TAX-001, BR-NUM-001, BR-NUM-002, BR-APR-005

**Prototype:** `quoteAdd` V136 L3081 (a free-text client, a description and an estimated total; parity table "Cotizaciones").

**Lock order:** the customer (`Customers.share`) → the branch `FOR SHARE` → the products read → the `COT` counter → the inserts. Nothing locks a quote before its customer in the other order (migration `sal_quote`, header).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks a customer, or writes a prospect (name, optional NIT, optional contact); the date (today by default), the branch, the validity (15 days), the lines (product, quantity, price: the list price at the quote's branch proposed, BR-INV-024; proposed again when the branch changes, unless typed) and a discount; saves |
| 2 | Web | Sends `POST /api/v1/quotes` with an `Idempotency-Key` |
| 3 | System | Validates the body (E3): exactly one party, the date not after today nor before 2026-01-01, the validity 1 to 365, 1 to 50 lines, the prices and quantities within their limits, the discount below the subtotal, unknown fields refused |
| 4 | System | In one transaction: shares the customer and checks it is `ACTIVO` (E4); shares the branch, active; reads the products, each active and for sale (E5); prices the lines at their list price at the quote's branch when no price is sent (`Products.salePrices`, BR-INV-024; `listPrice` keeps it either way); splits the figures; takes the next `COT` number of the quote date's year; inserts the quote and its lines; inserts the `audit_event` |
| 5 | System | Answers `201` with the quote, `Location` and `ETag: "1"` |
| 6 | Web | Opens the quote's page |

#### Error Flows

Every refusal changes nothing and takes no number.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.create` |

**E3: Body invalid** (at Step 3) [api] `VALIDATION_FAILED` (BR-SAL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither party: `customerId` `REQUIRED`; both: `prospect` `NOT_ALLOWED_VALUE`; a prospect's NIT that is not one: `prospect.nit` `INVALID_FORMAT`; the date: `OUT_OF_RANGE` with `max` (today) or `min` (2026-01-01); `validityDays` `OUT_OF_RANGE`; `lines` `OUT_OF_RANGE` (0 or more than 50); the discount above the subtotal: `discount` `OUT_OF_RANGE` with `max`; an unknown customer, branch or product: `REFERENCE_NOT_FOUND`; an inactive branch or product: `REFERENCE_INACTIVE`. Every error of the body at once |

**E4: A customer that is not ACTIVO** (at Step 4) `SAL_CUSTOMER_NOT_ACTIVE` (BR-SAL-030, BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.customer` and `params.status`; the web offers to quote it as a prospect |

**E5: A product not for sale** (at Step 4) `INV_PRODUCT_NOT_FOR_SALE` (BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.product` and `params.lineNo` (the first such line) |

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A stop of the customer or the `COT` counter held past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A replay** (at Step 2) (`API_CONVENTIONS.md`, `Idempotency-Key`)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key and body answer the stored `201`; no second quote |

**A2: An exempt customer** (at Step 4) (BR-SAL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer's exemption valid on the quote date: `vatExempt` true, no IVA. An ended exemption is not refused: the quote is taxed (a sale would be refused, UC-SAL-003 E8) |

#### API Endpoint

`POST /api/v1/quotes`: synchronous. `@RequiresPermission("sale.create")`. **`Idempotency-Key` required.** Body: `quoteDate`, `validityDays` (default 15), `customerId` or `prospect` (`{ name, nit, contact }`), `branchId`, `discount` (default 0), `currency` (`GTQ`), `notes`, `lines` (`[{ productId, description, quantity, unitPrice }]`, `unitPrice` default the tier price).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "quoteDate": "2026-12-07", "validityDays": 15, "prospect": { "name": "Constructora Peñón", "nit": "4455667", "contact": "Ana, 5555-1234" }, "branchId": "…", "discount": 1000, "lines": [ { "productId": "…", "quantity": 2000 }, { "productId": "…", "quantity": 1000, "unitPrice": 600000, "description": "Instalación" } ] }
```

**Sample Response** `201`, `Location: /api/v1/quotes/{id}`, `ETag: "1"`: the quote `ABIERTA`, `COT-2026-000001`, its lines and `sales: []`.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_CUSTOMER_NOT_ACTIVE` (422), `INV_PRODUCT_NOT_FOR_SALE` (422), `IDEMPOTENCY_KEY_REQUIRED` (400), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-022-01 | A customer's quote | A credit customer; a good at 5 000 and a service | Two units of the good at its list price (the tier: no branch price), the service at 600 000, discount 1 000 | `201`, `ETag: "1"`, `Location` | `COT-YYYY-000001`, `ABIERTA`, `validUntil` today plus 15; the list prices kept; totals and split; `quote.create` audited; no balance moved | api |
| TC-SAL-022-02 | A prospect | None | A prospect with a NIT written `0123456-k` and a contact | `201` | The NIT `123456K`; the name trimmed; `vatExempt` false; `customer` null | api |
| TC-SAL-022-03 | The body (E3) | None | No party and no lines; both parties, a bad NIT, tomorrow, validity 0, an unknown field; a date in 2025 | `400` with every field error | No quote | api |
| TC-SAL-022-04 | A customer not ACTIVO (E4) | A blocked customer | A quote for it; an unknown customer | `422 SAL_CUSTOMER_NOT_ACTIVE` with `status` `BLOQUEADO`; `400` | Nothing saved | api |
| TC-SAL-022-05 | A product not for sale or inactive (E5, E3) | A good turned off for sale; an inactive good | A quote naming each | `422 INV_PRODUCT_NOT_FOR_SALE`; `400` `lines[0].productId` `REFERENCE_INACTIVE` | Nothing saved | api |
| TC-SAL-022-06 | Exemption (A2) | A customer exempt until today; one until yesterday | A quote for each | `201` each | The first with no IVA; the second taxed | api |
| TC-SAL-022-07 | Replay (A1) | None | The same key twice | `201` twice, the same id | One quote | api |
| TC-SAL-022-08 | Permissions (E1) | A reader with `sale.read` only; a person with neither | Create; read; cancel | `403` each | Nothing saved | api |
| TC-SAL-022-09 | The database's rules, as the owner role | A quote | Insert one `ANULADA`; change the number; skip the version; update a line; add or delete a line without the totals; delete the quote; a prospect beside the customer; a change and a line's delete in a `REPEATABLE READ` transaction; a sale inserted naming another customer's quote; a cancel that changes the notes; reopen a cancelled one; a sale inserted naming the cancelled one; change a sale's `quote_id` | Each refused, with the message of the guard that refuses it (`quote_guard`, `quote_line_guard`, `quote_lines_agree`, `quote_party_ck`, the `READ COMMITTED` assertion, `sale_quote_check_tg`, `sale_guard`); the plain cancel accepted | The application role cannot delete a quote nor update a line (`42501`) | api |
| TC-SAL-022-10 | A converted quote is frozen in the database | A quote converted | As the owner: change it, delete its lines, cancel it; clear the sale's `quote_id` | Each refused by its guard; `sale_quote_live_key` is the partial unique index on `(tenant_id, quote_id)` of the `EMITIDA` sales (its definition read: a copy of the sale collides on its entry first) | One sale names it | api |
| TC-SAL-022-11 | Tenant isolation | A quote of company B | As A: read it, cancel it, convert it | `404`; `404`; `400` `quoteId` `REFERENCE_NOT_FOUND` | Nothing changes | api |
| TC-SAL-022-12 | On screen | A customer and a product (the spec creates them) | "Nueva cotización", a prospect, two lines, a discount, save | The quote's page | Its number and totals | e2e |
| TC-SAL-022-13 | At once (UC-SAL-003 A13, UC-SAL-024) | Two quotes; repeated 3 times | Two conversions of one quote by two people at once; a conversion and a cancel of the other at once | One `201` and one `409 SAL_QUOTE_STATUS_INVALID`; one passes and the other answers `409` (the quote ends `CONVERTIDA` or `ANULADA`) | No `500`: the quote is locked by a statement of its own and read by the next, so the waiter sees the sale committed meanwhile | api |
| TC-SAL-022-14 | The list price at the quote's branch (slice 12d, BR-INV-024) | The good's own price Q48.00 at the first branch (UC-INV-024); its tier 5 000 | A quote of 2 units without a price at the first branch; the same at the second; a sale from the first at 4 800 | `201` twice; `201` | The first quote's `unitPrice` and `listPrice` 4800, the second's `listPrice` 5000; the sale needs no co-signature (at its list price) | api |
