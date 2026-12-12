### UC-INV-036: Import a chunk of the item master

**Goal:** Bring the client's goods into the catalogue without typing them one by one.

**Description:** Imports a chunk of 1 to 499 rows whole or not at all (BR-INV-033): each new row becomes a good on its subfamily, for purchase and not for sale, with no price, stock or cost; a missing family or subfamily is created first; a row whose code exists is skipped and reported. Two imports of one company run one after the other. Slice 12g (V231 round 6, N-2; codes proposed by Claude, confirmed by the client).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Importar artículos" › "Importar", after every chunk checked; the page sends the chunks one after the other |

**Preconditions:** Permission `product.import`. The classes the file names exist, with their accounts set (UC-INV-013, UC-INV-014).

**Postconditions (Success):** One `item_class` per new family and subfamily (active, no account, `version` 1); one `product` per new row (`PRODUCTO` on its subfamily, the row's code, barcode, name, unit and review note, minimum 0, `purchasable` true, `sellable` and `consumable` false, `UNIDAD` of 1, no origin, active, `version` 1) with its tier from 0 at 0 and its creation's history row (BR-INV-025); one `audit_event` `product_import.chunk` (INFO, entity type `product_import`, no entity id) with the created products' codes, the skipped codes and the created nodes' paths.

**Rules:** BR-INV-033, BR-INV-014, BR-INV-018, BR-INV-025, BR-APR-005

**Prototype:** none (UC-INV-035).

**Volume (measured 2026-12-08, the db-reviewer's request):** six chunks of 499 synthetic rows into one company (2,994 products) on the test container, the probe's rows spread over 26 families and about 1,600 subfamilies (the real file has 124), so the first chunks each created hundreds of nodes one by one: a check 12-57 ms, an import 715, 656 and 536 ms for the chunks that created most nodes, 146-229 ms for the later ones (the representative figure for the real file). The three reads with a 499-element array: the codes on `product_code_uq` and the barcodes on `product_barcode_uq` (bitmap index scans, 0.5 ms each; the query names `barcode IS NOT NULL`, the partial index's predicate), the paths a sequential scan of `item_class` (499 of 1,640 rows wanted, 0.3 ms), which an index would not beat at that share. No new index.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Checks the counts of every chunk (UC-INV-035), "Importar", confirms |
| 2 | Web | Sends each chunk to `POST /api/v1/product-imports` with its own `Idempotency-Key`, one after the other |
| 3 | System | Checks `product.import`; validates the body: 1 to 499 rows; per row the code (`^[A-Z0-9][A-Z0-9._-]*$`, 1 to 30), the barcode (optional, `^[0-9A-Za-z-]+$`, 1 to 50), the name (1 to 200), the unit (1 to 20), the review note (optional, 1 to 500), the class, family and subfamily codes (`^[A-Z0-9]{1,6}$`) and the family and subfamily names (1 to 100), each text trimmed and of one line; a code or a barcode repeated in the chunk |
| 4 | System | In one transaction: takes the company's import lock (a transaction-level advisory lock); reads the products holding the chunk's codes and barcodes; the rows whose code exists are skipped |
| 5 | System | Reads the nodes on the new rows' paths `FOR SHARE`, in path order; checks each new row (E3..E6), the first refusal in row order answering |
| 6 | System | Creates each missing family under its class, then each missing subfamily under its family (the database sets the level and path) |
| 7 | System | Inserts the new products, their tiers from 0 at 0 and their creation's history rows, in row order; writes the audit event |
| 8 | System | Answers `200` with the created products (`row`, `id`, `code`), the skipped rows (`row`, `code`) and the created nodes (`id`, `path`, `level`, `name`) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.import` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with every field error, named `rows[n].<field>`: `REQUIRED` (the unit, the name, a code or a name of a node), `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE` (`rows` empty or above 499), `NOT_UNIQUE` (a code or a barcode the chunk repeats, on its second row), `UNKNOWN_FIELD` (a price, a cost or a column the import does not take) |

**E3: Unknown class** (at Step 5) `INV_IMPORT_CLASS_UNKNOWN` (BR-INV-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.row` (1-based) and `params.classCode`: the company has no class of that code; nothing is written |

**E4: A node named otherwise** (at Step 5) `INV_IMPORT_NODE_NAME_MISMATCH` (BR-INV-033, BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.row` and `params.path`: the family or subfamily exists under its parent, or an earlier row of the chunk creates it, with another name (names are compared exactly); nothing is written |

**E5: An inactive node** (at Step 5) `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` `REFERENCE_INACTIVE` on `rows[n].classCode`, `familyCode` or `subfamilyCode`: a product is not placed on, and a node is not created under, an inactive node |

**E6: The barcode is taken** (at Step 4) `INV_IMPORT_BARCODE_TAKEN` (BR-INV-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.row` and `params.product` (the code of the product that holds it); nothing is written |

**E7: Repeated request; a product or node created meanwhile** (at Steps 2, 7) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`; `VALIDATION_FAILED`; a lock wait `SERVICE_UNAVAILABLE` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body answers the stored `200`; with another body `422`; while the first runs `409`. A product or a node created by hand (UC-INV-004, UC-INV-013) between the reads and the insert, which the import lock does not hold off: `400` `NOT_UNIQUE` from the unique index, on `rows` with `params.field` (`code` or `barcode`) for a product, on the row's `familyCode` or `subfamilyCode` for a node; sent again, the chunk skips it or refuses it as above. A lock wait past the timeout `503` |

#### Alternative Flows

**A1: Every row exists** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Nothing is created; `200` with every row skipped and an audit event naming the skipped codes |

**A2: A chunk sent again after a failure** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends again only the chunks not yet imported; a chunk imported by an earlier attempt with another key comes back with its rows skipped |

#### API Endpoint

`POST /api/v1/product-imports`: synchronous, all or nothing. **`Idempotency-Key` required.** Body: `rows` (1 to 499): `[{ code, barcode, name, unit, reviewNote, classCode, familyCode, familyName, subfamilyCode, subfamilyName }]` (`barcode` and `reviewNote` may be `null` or absent). The server receives JSON rows; no file is sent or stored, and no price, cost, stock, kind, load status or short name is accepted (`UNKNOWN_FIELD`).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request:** as UC-INV-035.

**Sample Response** `200`

```json
{ "created": [ { "row": 1, "id": "…", "code": "70001" } ], "skipped": [],
  "newNodes": [ { "id": "…", "path": "AB/BEB/AGU", "level": 3, "name": "Aguas" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `INV_IMPORT_CLASS_UNKNOWN` (422), `INV_IMPORT_NODE_NAME_MISMATCH` (409), `INV_IMPORT_BARCODE_TAKEN` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-036-01 | Import a chunk | A class with a family; a product holding one of the codes | Three rows: one on a new family and subfamily with a review note, one on the existing family's new subfamily, one on the existing code | `200` | Two products as BR-INV-033 says (`PRODUCTO`, for purchase only, minimum 0, `UNIDAD`/1, no origin, the note), each with its tier 0 at 0 and a history row with no reason; the existing product unchanged and reported skipped; the family and two subfamilies created once; the product's `GET` shows `reviewNote`; audit event | api |
| TC-INV-036-02 | Field errors | none | No rows; 500 rows; no unit; a code `ab`; a node code of 7; a code twice; a barcode twice; `price`; a line break in a name | `400` | Each field error under `rows[n]` | api |
| TC-INV-036-03 | Refusals leave nothing | As TC-INV-035-01 | A chunk of a good row and, in turn, an unknown class, the family named otherwise, the same new family named twice otherwise, a taken barcode, an inactive subfamily | `422` `INV_IMPORT_CLASS_UNKNOWN`; `409` `INV_IMPORT_NODE_NAME_MISMATCH` twice; `409` `INV_IMPORT_BARCODE_TAKEN`; `400` `REFERENCE_INACTIVE` | `row`, `classCode`, `path`, `product`; no product, node or audit event written | api |
| TC-INV-036-04 | Idempotency; no permission; another company | none | The same key twice; another body; a user without `product.import`; company B importing the codes company A holds | `200` twice the same; `422`; `403`; `200` with B's products created | One import per key; A's products untouched | api |
| TC-INV-036-05 | 499 rows in one chunk | A class | 499 new rows on 5 new subfamilies | `200` within the request limits | 499 products, 499 history rows | api |
| TC-INV-036-06 | Two imports at once | Two chunks naming the same new family and one code | Both, in two transactions | Both `200` one after the other | The family created once; the shared code created by the first and skipped by the second | api |
| TC-INV-036-07 | Import a file on screen (stage 2), then clear the note | The second demo company's classes | "Importar artículos", a CSV of three rows (one blocked, one existing code, one new with a review note), check, "Importar"; on the new product's page "Marcar como revisado" | The counts, the blocked row not sent, the existing code reported skipped, the new product in the list with its note on its page; the note cleared (UC-INV-005 A6) | The existing product kept its name; in `finally` the new product is deactivated | e2e |
