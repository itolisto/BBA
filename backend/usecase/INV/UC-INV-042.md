### UC-INV-042: Publish a price batch

**Goal:** The price manager sets the prices of many products of one list at once, with one reason, all or none.

**Description:** Publishes the lines of a batch for one list (the base prices, or one branch), at most 500: each line a product, its version as previewed (UC-INV-041) and its price, typed or asked as a margin on a cost source (BR-INV-040), with one reason for the whole batch and one confirmation for its lines below cost (BR-INV-026, c-67 a). In one transaction it locks the products in id order, checks every line, takes the batch's number `MP-YYYY-NNNNNN` (BR-NUM-002), writes the batch, each price and one history row per line naming the batch (BR-INV-025), and one audit event. Any line refused refuses the batch, nothing written, and the answer names the first line refused (`INV_PRICE_BATCH_LINE_REFUSED`). A base line changes the base price only (tier 0); the higher tiers stay (UC-INV-025's margin). A batch never removes a price. One person's act, with no approval (c-64 a; V231 L24831). T-PRICE stage 2.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Modificar precios": after "Ver propuesta", the reason, the confirmation of the lines below cost, "Publicar precios" |

**Preconditions:** Permissions `sale_price.update` and `stock_cost.read`.

**Postconditions (Success):** One `price_batch` with its number, list, reason, line count and below-cost count; per line the branch price inserted or changed (version + 1), or for the base the product's tier 0 replaced and the product's version + 1; one `product_price_change` per line with the batch, the method, the margin, cost source and basis, the below-cost mark and the average cost at the branch (BR-INV-025); one `audit_event` `price_batch.publish` (INFO), entity type `price_batch`, entity id the batch's, with its number, list, reason, counts and each line's product code, price before and after.

**Rules:** BR-INV-040, BR-INV-024, BR-INV-025, BR-INV-026, BR-NUM-002, BR-APR-005

**Prototype:** V231 "Modificar precios", "Publicar" (L24831; its `MP-000001` without a year, L6959, is replaced by BR-NUM-002's format).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Reviews the proposal, writes the reason, confirms the lines below cost if any, "Publicar precios" |
| 2 | Web | Sends `POST /api/v1/price-batches` with an `Idempotency-Key` |
| 3 | System | Checks both permissions; validates the body |
| 4 | System | In one transaction: locks the products `FOR NO KEY UPDATE` in id order; reads the branch `FOR SHARE` (active, for a branch list); per line in the order sent: the product active and for sale, its version (the branch price's, 0 when none; the product's for the base), the price (typed, or BR-INV-040 on the cost of the chosen source now), the below-cost check at the branch (or at every branch the base applies to) |
| 5 | System | Takes the number `MP` of today's year; inserts the batch; per line inserts the history row and writes the price; writes the audit event |
| 6 | System | Answers `201` with the batch: its number, list, reason, counts, and per line the product, the price before and after, the new version and the below-cost mark |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` or `stock_cost.read` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-024, BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer, line fields as `lines[i].field`: `REQUIRED` (`reason`, `lines`; a line's `productId`, `version`; `unitPrice` with `TYPED`; `marginBp` and `costSource` with `MARGIN`), `NOT_ALLOWED_VALUE` (`unitPrice` with `MARGIN`; `marginBp`, `costSource` with `TYPED`; a product twice), `OUT_OF_RANGE` (`marginBp` outside 0 to 9 999; `unitPrice` outside 1 to 99 999 999 999; a negative version), `TOO_SHORT`/`TOO_LONG` (`reason` outside 5 to 200; `lines` empty or above 500), `INVALID_FORMAT`, `UNKNOWN_FIELD` |

**E3: A line refused** (at Step 4) `INV_PRICE_BATCH_LINE_REFUSED` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first line refused, nothing written, no number taken: `422` with `line` (its position, from 0), `productId`, `reason` and `reasonParams`: `RESOURCE_NOT_FOUND` (another company's or unknown product), `INV_PRODUCT_NOT_FOR_SALE` (inactive or not for sale), `VERSION_CONFLICT` (`current`: someone changed that price since the preview), `INV_MARGIN_COST_MISSING` (`costSource`), `VALIDATION_FAILED` (a margin's price above the highest price) |

**E4: Below cost, not confirmed** (at Step 4) `INV_PRICE_BELOW_COST` (BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Lines whose store-segment price net of IVA falls below the average cost, without `confirmBelowCost`: `409` with `params.lines`, each `{line, productId, branches: [{branch, unitPrice, averageCost, netPrice}]}`; nothing written |

**E5: The branch** (at Step 4) `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's or unknown branch: `404`; an inactive branch: `400` with `REFERENCE_INACTIVE` on `branchId` |

#### Alternative Flows

**A1: A replay** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` and body: the stored answer, nothing written again (API_CONVENTIONS.md, section 8) |

**A2: A line that changes nothing** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line at the price it already has is left out: it writes no history row and its version stays (BR-INV-025: a change that changes nothing writes no row); the batch counts only the lines it changes. When every line is at its price already the batch changes nothing: `400` `VALIDATION_FAILED` with `NOT_ALLOWED_VALUE` on `lines`, nothing written, no number taken |

#### API Endpoint

`POST /api/v1/price-batches`: synchronous, one transaction; **`Idempotency-Key` required**. Body: `branchId` (null or absent: the base list), `reason` (5 to 200, one line), `confirmBelowCost` (default false), `lines` (1 to 500): `productId`, `version`, `method` (`TYPED` default, or `MARGIN`), `unitPrice` (with `TYPED`), `marginBp` and `costSource` (with `MARGIN`).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "…", "reason": "Ajuste de márgenes de bebidas", "confirmBelowCost": false,
  "lines": [ { "productId": "…", "version": 0, "method": "MARGIN", "marginBp": 2500, "costSource": "AVERAGE" },
             { "productId": "…", "version": 3, "method": "TYPED", "unitPrice": 1500 } ] }
```

**Sample Response** `201`, `Location: /api/v1/price-changes?batchNumber=MP-2026-000001`

```json
{ "id": "…", "number": "MP-2026-000001", "branch": { "id": "…", "code": "0101", "name": "Central" },
  "reason": "Ajuste de márgenes de bebidas", "lineCount": 2, "belowCostCount": 0,
  "lines": [ { "product": { "id": "…", "code": "AB-001", "name": "Agua 600 ml", "kind": "PRODUCTO", "unit": "unidad" },
    "before": 1100, "after": 1195, "version": 1, "method": "MARGIN", "belowCost": false } ],
  "createdBy": { "id": "…", "name": "Ana López" }, "createdAt": "2026-12-08T15:04:05Z" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400; also a missing `Idempotency-Key`), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `INV_PRICE_BATCH_LINE_REFUSED` (422), `INV_PRICE_BELOW_COST` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-042-01 | A branch batch | Two goods, one with stock at 8.00 at the branch, the other with a branch price of 21.00 | A margin line (25 %, average) and a typed line (23.00), an `Idempotency-Key`; the same again; another batch | `201`, `MP-YYYY-000001`, `Location` to the history by number; 11.95 and 23.00, versions 1 and 2; two history rows with the batch's number and reason; the list shows the new prices; one audit event; the replay answers the same batch and writes nothing; the next batch takes `-000002` | BR-INV-040, BR-NUM-002, BR-INV-025 | api |
| TC-INV-042-02 | A base batch keeps the higher tiers | A good with tiers 15.00 and 13.00 (from 12), stock at 8.00 at one branch | A base margin line of 30 % | 12.80 (ceil of 800 × 11 200 / 7 000); the product's version + 1; tiers 12.80 and 13.00; the history row with the batch and the cost basis | BR-INV-040, BR-INV-024 | api |
| TC-INV-042-03 | A refused line, below cost, nothing to change | Goods with and without stock, an inactive one | A stale version on the second line; a margin with no cost; an inactive product; an unknown product; a line below cost, without and then with the confirmation; a batch at its prices; a batch with one line at its price | `422 INV_PRICE_BATCH_LINE_REFUSED` with `line`, `productId`, `reason` (`VERSION_CONFLICT` with `current`, `INV_MARGIN_COST_MISSING`, `INV_PRODUCT_NOT_FOR_SALE`, `RESOURCE_NOT_FOUND`), no batch and no `MP` counter; `409 INV_PRICE_BELOW_COST` with `lines`, then `201` with `belowCostCount` 1; `400` on `lines`; `201` with one line | BR-INV-040, BR-INV-026, BR-INV-025 | api |
| TC-INV-042-04 | A batch's faults | A good | Wrong fields on two lines; no lines; no `Idempotency-Key`; a user without `stock_cost.read`; an unknown branch; an inactive branch; a bad batch number in the history | `400` with every field error (`reason`, `lines[i].…`); `400`; `400`; `403`; `404`; `400 REFERENCE_INACTIVE`; `400 QUERY_PARAM_INVALID` | BR-INV-040, BR-APR-005 | api |
| TC-INV-042-05 | Tenant isolation | Two companies, a batch in the first | The second company names the first's product; reads the history by the first's number; publishes its own | `422` with `RESOURCE_NOT_FOUND`; no rows; its own batch takes the same number in its own series | ADR-0004, BR-NUM-002 | api |
| TC-INV-042-06 | The database proves a batch | A published batch | As the owner, change or delete the batch; as the application, a row into an earlier transaction's batch, a batch whose count or a row's reason does not match | Each refused naming BR-INV-040; a matching batch commits | BR-INV-040 | api |
| TC-INV-042-07 | 500 lines in one transaction | 500 goods with stock at a branch | The preview of the 500 and their publish; a 501st product | Both answered, timed and printed for the report; 500 history rows; the 501st selection `400 TOO_LONG` on `q` | BR-INV-040 | api |
| TC-INV-042-08 | A batch on screen | The administrator of the second demo company | "Modificar precios": a family, typed prices, "Ver propuesta", a reason, "Publicar precios" | The history opens on the batch's number with its rows | BR-INV-040 | e2e |
