### UC-INV-004: Create a product

**Goal:** The logistics manager adds a product or a service to the catalogue with its prices.

**Description:** Creates the product with its volume price tiers. A product starts with no stock: stock arrives with movements (increment 6; the demo seeds write `APERTURA`). The code is fixed at creation; the kind changes later only while the product has no history (BR-INV-010, UC-INV-005 E7).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Nuevo producto" on the list, fills the dialog, "Crear" |

**Preconditions:** Permissions `product.read` and `product.create`.

**Postconditions (Success):** A product and its tiers; an `audit_event` `product.create` with the code, the name, the kind and the tiers.

**Rules:** BR-INV-003, BR-INV-004, BR-INV-006, BR-INV-010, BR-INV-014, BR-INV-015, BR-INV-017, BR-INV-018, BR-INV-024, BR-INV-025, BR-SUP-003, BR-APR-005

**Revision 12d (backend built 2026-12-07, stage 1):** a body that names `priceTiers` needs `sale_price.update` as well (E10); without them the product starts with the tier from 0 at 0 ("Sin precio"), whoever creates it. The creation writes the first row of the price history (BR-INV-025: no branch, nothing before, the tiers after, no reason, not below cost: a new product has no stock to check). The product dialog stops sending the tiers (stage 4); the prices are set on "Fijación de precios".

**Revision 12a (designed 2026-12-01; backend built 2026-12-01, stage 2a):** the body gains `classId` (a node of the company, active; any level), `inventoryAccountId`, `salesAccountId`, `costAccountId` and `businessLineId`, all optional. A body that names an account or a business line also needs `item_account.update` (E7); a SERVICIO names no inventory and no cost account (E6). A new product has no stock, so its inventory account is not yet fixed (BR-INV-015). The dialog adds a class picker (the catalogue's tree) and, for who holds `item_account.update`, the four fields, with the effective value as a placeholder. The new flows E5 to E7 follow E4.

**Revision 12a-2 (designed 2026-12-03; stage 1 built 2026-12-03: the origin, the main supplier, the coverage days and the generated code; stage 2 the flags):** the body gains `purchasable` (default true for a PRODUCTO, false for a SERVICIO), `sellable` (default true), `consumable` (default false), `origin` (`LOCAL` or `IMPORTADO`, required), `mainSupplierId` and `coverageDays` (0 to 999), the last two optional; a SERVICIO is neither for purchase nor for consumption (E2, BR-INV-017). `code` becomes optional for a product placed on a family or a subfamily: left out, the server generates it from the class and the family (A2, BR-INV-018); on a class alone or on no node it stays required. Naming a main supplier needs `supplier.read` (E9) and an `ACTIVO` supplier (E8). The dialog adds the three switches, "Origen" (Local by default), "Proveedor principal" (for a holder of `supplier.read`, the active suppliers) and "Cobertura deseada (días)"; with a family chosen the code may be left blank, with the hint "Se generará al crear: AB-BEB-NNNNN". The audit event names the new fields. The new flows E8 and E9 follow E7.

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-INV-016):** the body also takes `purchasePresentation` (default `UNIDAD`) and `unitsPerPresentation` (1 to 100 000; left out it is 1 for `UNIDAD`, and `REQUIRED` with another presentation). E2 gains: `NOT_ALLOWED_VALUE` on `purchasePresentation` outside the four, or other than `UNIDAD` on a SERVICIO; `NOT_ALLOWED_VALUE` on `unitsPerPresentation` other than 1 with `UNIDAD`; `OUT_OF_RANGE` below 1 or above 100 000. The database keeps the same (`product_presentation_unit_ck`, `product_presentation_service_ck`, `V20261207234100__inv_purchase_presentation`). The `audit_event` `product.create` carries both. The dialog adds, for a good, "Presentación de compra" (Unidad by default) and, for another presentation, "Unidades por presentación"; the product's page shows "Presentación de compra" ("Caja de 24 unidades"). Tested by TC-INV-004-17.

**Prototype:** none in V52: it has no way to create a product (`S.productos` was seed data); V136 has `INV60` (see the review of 2026-12-01). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo producto": a dialog with code, name, barcode, category, kind (Producto by default), unit (unidad by default), minimum and the price table (one row, desde 0, Q 0.00); fills it and clicks "Crear" |
| 2 | Web | Sends `POST /api/v1/products` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the tiers) |
| 4 | System | In one transaction: inserts the product and its tiers (a code or a barcode already used is refused by the unique indexes) and the `audit_event` `product.create` |
| 5 | System | Answers `201` with the product, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se creó el producto." and opens the product's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.create` |
| 2 | Web | A user without it sees no "Nuevo producto" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-003, BR-INV-004, BR-INV-006, BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`code`, `name`), `TOO_LONG`, `INVALID_FORMAT` (`code` not matching `^[A-Z0-9][A-Z0-9._-]*$`), `NOT_ALLOWED_VALUE` (`kind` outside the two; a `minimum` above 0 for a SERVICIO; `priceTiers` without the tier from 0; two tiers with the same `fromQuantity`), `OUT_OF_RANGE` (`minimum`, a `fromQuantity` or `unitPrice` below 0 or above the limits, more than 10 tiers), `UNKNOWN_FIELD` (`id`, `active`, `version` or an unknown field) |
| 2 | Web | Shows each error under its field |

From revision 12a-2 the same answer also carries: `REQUIRED` on `origin`, and on `code` when the product sits on no family or subfamily; `NOT_ALLOWED_VALUE` on `origin` outside the two and on `purchasable` or `consumable` true for a SERVICIO (BR-INV-017); `OUT_OF_RANGE` on `coverageDays` below 0 or above 999.

**E3: Code or barcode already used** (at Step 4) `VALIDATION_FAILED` (BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another product of the company has the same `code` (in any state, active or not) or the same `barcode`: field error `NOT_UNIQUE` on `code` or `barcode`. Two requests at once with one code: the unique index refuses the second the same way |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` header, or one that is not a UUID: `400 VALIDATION_FAILED` with the field error on `Idempotency-Key`. The same key with the same body answers the stored `201` again, with no second product; with another body `422 IDEMPOTENCY_KEY_REUSED`; while the first is running `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E5: Class not usable** (at Step 4) `VALIDATION_FAILED` (BR-INV-014) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `classId` is not a node of the company: `REFERENCE_NOT_FOUND`; the node is inactive: `REFERENCE_INACTIVE` (BR-INV-014); both on `classId` |

**E6: Account or business line not allowed** (at Step 4) `INV_ITEM_ACCOUNT_NOT_ALLOWED`, `VALIDATION_FAILED` (BR-INV-015) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account (or business line) of the company: `REFERENCE_NOT_FOUND`; an inactive one: `REFERENCE_INACTIVE`; on its field. An account BR-INV-015 does not allow answers `422 INV_ITEM_ACCOUNT_NOT_ALLOWED` with `params.field` and `params.reason`: `NOT_POSTING` (a grouping account), `NATURE` (an inventory account that is not an asset account (family 1), a sales account that is not an income account (family 4), a cost account that is not a cost account (family 5)), `OTHER_ROLE` (named by a system role other than its own kind's), `BANK_ACCOUNT` (a bank account's ledger account) or `SUBLEDGER_GROUP` (in the group of the account the role RECEIVABLES or SUPPLIERS names). An inventory or cost account on a SERVICIO: `NOT_ALLOWED_VALUE` on the field (BR-INV-003). Nothing is saved |

**E7: No permission to name accounts** (at Step 3) `AUTH_FORBIDDEN` (BR-INV-015) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names an account or a business line and the caller lacks `item_account.update`: `403` with `params.permission` = `item_account.update`; a body without them needs only `product.create` |

**E8: Main supplier not usable** (at Step 4) `VALIDATION_FAILED` (BR-SUP-003) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `mainSupplierId` is not a supplier of the company: `REFERENCE_NOT_FOUND`; a supplier that is not `ACTIVO`: `REFERENCE_INACTIVE`; on `mainSupplierId`. Read through `partners.api.Suppliers` |

**E9: No permission to name a supplier** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names a `mainSupplierId` and the caller lacks `supplier.read`: `403` with `params.permission` = `supplier.read` (who cannot see suppliers cannot probe their ids); `null` needs nothing more |

**E10: No permission to name the prices** (at Step 3) `AUTH_FORBIDDEN` (BR-INV-024) (revision 12d)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names `priceTiers` and the caller lacks `sale_price.update`: `403` with `params.permission` = `sale_price.update`; nothing saved |

#### Alternative Flows

**A1: A service** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With kind Servicio the dialog hides the minimum (sent as 0); a service never has stock (BR-INV-003); from revision 12a-2 it also turns "Disponible para compras" and "Consumo interno" off and hides them |

**A2: The code generated** (at Step 4) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body has no `code` and `classId` names a family or a subfamily (a subfamily's family is its parent): in the creating transaction the family's counter goes up by one (`item_code_counter`, its row locked by the upsert until the commit, so two creations in one family wait for each other) and the code is the class's code, `-`, the family's code, `-` and the number in five digits (`AB-BEB-00001`; a sixth digit from 100 000, BR-INV-018); a code another product already holds (typed by hand) is skipped and the counter goes on. A product that fails afterwards rolls its number back with it. A code typed by hand in another creation between the check and the insert still wins: the generated one answers `NOT_UNIQUE` on `code`, and the next attempt skips it (a rare race, accepted with the db-reviewer, 2026-12-03). The answer and the audit event carry the code |

#### API Endpoint

`POST /api/v1/products`: synchronous. **`Idempotency-Key` required** (a created row must not duplicate on a retry). Body: `code`, `name`, `barcode`?, `category`?, `kind` (default `PRODUCTO`), `unit` (default `unidad`), `minimum` (default 0, thousandths; 0 for a SERVICIO), `priceTiers` [{`fromQuantity`, `unitPrice`}] (default `[{0, 0}]`; must contain the tier from 0 and have distinct `fromQuantity`, at most 10). Limits: `code` 1 to 30, `name` 1 to 200, `barcode` 1 to 50, `category` 1 to 60, `unit` 1 to 20; `minimum` and `fromQuantity` 0 to 999 999 999 999; `unitPrice` 0 to 99 999 999 999 cents.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "code": "AB-013", "name": "Jabón líquido 500 ml", "barcode": "7401234500135", "category": "Limpieza", "kind": "PRODUCTO",
  "unit": "unidad", "minimum": 10000,
  "priceTiers": [ { "fromQuantity": 0, "unitPrice": 1850 }, { "fromQuantity": 12000, "unitPrice": 1700 } ] }
```

**Sample Response** `201`, `Location: /api/v1/products/{id}`, `ETag: "1"`: the product with its tiers (and `active` true).

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-004-01 | Create on screen | The logistics manager of the second demo company | "Nuevo producto", fill the data and two price rows, "Crear" | The notice; the product's page with its prices | The product shows in the list | e2e |
| TC-INV-004-02 | Created with defaults, audit | none | `{ "code": "X-1", "name": "Caja" }` | `201`, `Location`, `ETag: "1"` | Kind `PRODUCTO`, unit `unidad`, minimum 0, active, tiers `[{0, 0}]`, no stock; one `audit_event` `product.create` with code, name, kind and tiers in `after` | api |
| TC-INV-004-03 | Validation | A product `AB-001` with barcode `7401234500012` | Code `ab 1`, no name; duplicate code; duplicate barcode; tiers without the tier from 0; two tiers from 12 000; a SERVICIO with minimum 5 000; 11 tiers; `"active": false`; `"kind": "OTRO"` | `400 VALIDATION_FAILED` for each | `INVALID_FORMAT`, `REQUIRED`, `NOT_UNIQUE` on `code` and on `barcode`, `NOT_ALLOWED_VALUE` (no tier from 0, duplicate `fromQuantity`, service minimum, kind), `OUT_OF_RANGE`, `UNKNOWN_FIELD`; nothing saved | api |
| TC-INV-004-04 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one product; then `422 IDEMPOTENCY_KEY_REUSED` | One product | api |
| TC-INV-004-05 | No permission | A user with `product.read` only | `POST /products` | `403 AUTH_FORBIDDEN` | `params.permission` is `product.create` | api |
| TC-INV-004-06 | Created with a class and accounts, audit (revision 12a) | A class | A body with `classId`, an inventory and a cost account and a business line | `201` | `itemClass` and `effective` with `source` `PRODUCT`; one `audit_event` `product.create` naming them | api |
| TC-INV-004-07 | Class not usable (revision 12a) | An inactive class; another company's node | Each as `classId`; a random id | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE` or `REFERENCE_NOT_FOUND` on `classId` | api |
| TC-INV-004-08 | Accounts not allowed (revision 12a) | The chart and the roles | A sales account as inventory; an account beside the receivables role's (112010101) as inventory; a SERVICIO with an inventory and a cost account; a SERVICIO with a sales account | `422 INV_ITEM_ACCOUNT_NOT_ALLOWED` (`NATURE`, `SUBLEDGER_GROUP`); `400` `NOT_ALLOWED_VALUE` on both fields; `201` | The reasons of every kind are TC-INV-013-06 | api |
| TC-INV-004-09 | Naming accounts needs `item_account.update` (revision 12a) | A user with `product.create` only | A body with a sales account; one with a class only | `403 AUTH_FORBIDDEN` with `params.permission` `item_account.update`; `201` | Nothing saved on the refusal | api |
| TC-INV-004-10 | Create with a class on screen (revision 12a, stage 4b) | The administrator of the second demo company and its demo catalogue | "Nuevo producto", a code, a name, the class AB/BEB, a price; "Crear" | The notice; the product's page | Its data shows the class; "Cuentas que se aplican" shows the class's inventory account with "De la clase" (the seeded class names one); the empty picker's hint names the account that applies | e2e |
| TC-INV-004-11 | The card's fields, audit (revision 12a-2, stage 1) | A supplier `ACTIVO` | A good with `origin` `IMPORTADO`, the supplier and 45 coverage days; a service with `origin` `LOCAL` and nothing else | `201` twice | The good carries them; the service has no supplier and no coverage days; the audit event names `origin`, `mainSupplierId` and `coverageDays` | api |
| TC-INV-004-12 | Validation of the card (revision 12a-2) | A supplier `PENDIENTE_VALIDACION`; another company's supplier; a user with `product.create` without `supplier.read` | No `origin`; `origin` `OTRO`; `coverageDays` -1 and 1000; each supplier as `mainSupplierId`; a supplier named by that user | `400 VALIDATION_FAILED` with `REQUIRED`, `NOT_ALLOWED_VALUE`, `OUT_OF_RANGE` (two), `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`; `403` with `params.permission` `supplier.read` | Nothing saved | api |
| TC-INV-004-13 | The generated code (revision 12a-2, stage 1; BR-INV-018) | The class AB with the family BEB and its subfamily GAS; a product typed `AB-BEB-00002`; the class SO with no family chosen | No `code` on BEB, twice; no `code` on GAS; no `code` on SO; no `code` and no class; two creations at once on a new family | `AB-BEB-00001`, then `AB-BEB-00003` (the typed one skipped); `AB-BEB-00004`; `400 REQUIRED` on `code` twice; two distinct codes, `-00001` and `-00002` | A number taken in a transaction that rolls back is given back (an owner's increment rolled back); another company's family counts from `00001`; as the owner role a counter on a class, or one that jumps by two, is refused | api |
| TC-INV-004-15 | The flags' defaults and validation (revision 12a-2, stage 2; BR-INV-017) | none | A good with nothing more; a service with nothing more; a service with `purchasable` true, with `consumable` true; a good with `sellable` false | `201`, `201`, `400 NOT_ALLOWED_VALUE` twice, `201` | The good: for purchase and sale, not consumption; the service: for sale only; the audit names a flag sent | api |
| TC-INV-004-16 | The first prices need `sale_price.update`, the first history row (revision 12d, stage 1) | A user with `product.read` and `product.create` only | A body with `priceTiers`; the same body without them | `403 AUTH_FORBIDDEN` with `params.permission` `sale_price.update`; then `201` | The second product's base price is 0; its history has one row with no reason and nothing before | api |
| TC-INV-004-17 | The purchase presentation (slice 12c stage 2; BR-INV-016) | none | A good in `CAJA` of 24; a good with nothing; a good in `CAJA` without units; in `UNIDAD` with 12; a service in `DOCENA`; `PALET`; 0 and 100 001 units; then `GET` the first and the list | `201` with `CAJA`/24, `201` with `UNIDAD`/1; `400` with `REQUIRED`, `NOT_ALLOWED_VALUE` (twice), `NOT_ALLOWED_VALUE`, `OUT_OF_RANGE` twice; the answers carry `purchasePresentation` and `unitsPerPresentation` | The `audit_event` carries both; as the owner role, the database refuses `UNIDAD` with 12 and a SERVICIO in `CAJA` | api |
| TC-INV-004-14 | The card on screen (revision 12a-2, stage 4) | The administrator of the second demo company, a demo supplier | "Nuevo producto", the family AB/BEB, no code, "Importado", the supplier, 30 days, "Disponible para compras" off; "Crear" | The notice; the product's page | The code is `AB-BEB-` with five digits; the page shows Importado, the supplier, 30 days and "No disponible para compras" | e2e |
