### UC-INV-005: Change a product

**Goal:** The logistics manager corrects a product, changes its minimum, or takes it out of use.

**Description:** Changes any of the name, barcode, category, unit, minimum, price tiers and the active flag (and, since slice 12a, the kind, the class, the accounts and the business line: "Revision 12a" below). The code is refused as an unknown field: it never changes (BR-INV-010). A product is never deleted; deactivating it only blocks new transfers of it (and, in later increments, new documents), and it stays listed with its stock. `priceTiers`, when sent, replaces the whole table (the same rules as at creation).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Editar" on the product's page, changes, "Guardar"; or "Desactivar" / "Activar" |

**Preconditions:** Permissions `product.read` and `product.update`.

**Postconditions (Success):** The product changed, `version` one higher; an `audit_event` `product.update` with the code and the changed fields before and after (the tiers as a whole).

**Rules:** BR-INV-004, BR-INV-006, BR-INV-010, BR-INV-014, BR-INV-015, BR-INV-017, BR-INV-018, BR-INV-033, BR-SUP-003, BR-APR-005

**Revision 12a (designed 2026-12-01; backend built 2026-12-01 for the class, the accounts and the business line, stage 2a, and 2026-12-02 for the kind, stage 2b):** the change also takes `kind` (only while the product has no history, E7), `classId` (at any time, A4), `inventoryAccountId` (at any time in slice 12a; from slice 12b until the product has a stock movement, E9), `salesAccountId`, `costAccountId` and `businessLineId` (at any time, for the postings to come). The code stays refused as an unknown field. Accounts and the business line need `item_account.update` (E10). In the main flow's step 1 the dialog shows the kind as editable only while the product has no history.

**Revision 12d (backend built 2026-12-07, stage 1):** `priceTiers` leaves the body (`UNKNOWN_FIELD`, E3): the base and tier prices change only through UC-INV-025, by a holder of `sale_price.update` (BR-INV-024, c-64 a), with a reason and a history row (BR-INV-025). What the rest of this use case says of the tiers held until then.

**Revision 12a-2 (designed 2026-12-03; stage 1 built 2026-12-03 for the origin, the main supplier and the coverage days; stage 2 the flags):** the change also takes `purchasable`, `sellable`, `consumable` (at any time; a flag turned off refuses new lines from then on and changes no document already written, BR-INV-017), `origin` (`null` is refused: `REQUIRED`; a product from before 12a-2 keeps none until a change sets it), `mainSupplierId` (E8 and E9 of UC-INV-004 for a newly named supplier; a product keeps a supplier stopped after it was named; `null` clears it) and `coverageDays` (`null` clears it). The code still never changes, and a new class does not generate one (BR-INV-018). A change of kind to SERVICIO turns `purchasable` and `consumable` off in the same update (A5). The flag change takes the product's lock as every change does (`FOR UPDATE`), which waits for a document holding the product's lock to commit, so a document that checked the flag under its lock was right when it committed (BR-INV-017).

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-INV-016):** the change also takes `purchasePresentation` (`UNIDAD`, `DOCENA`, `CAJA`, `PAQUETE`) and `unitsPerPresentation` (1 to 100 000), at any time: a purchase line copies them when it is saved (BR-PUR-008), so no line already written changes. A presentation changed to `UNIDAD` takes 1 when the units are left out, and one changed to another presentation needs them (`REQUIRED` on `unitsPerPresentation`); `UNIDAD` with other units is `NOT_ALLOWED_VALUE` on `unitsPerPresentation`; a SERVICIO in another presentation is `NOT_ALLOWED_VALUE` on `purchasePresentation` (E2). A5 widened: a change of kind to SERVICIO also sets `UNIDAD`/1 (naming another presentation in the same change is the `NOT_ALLOWED_VALUE` above). Audited like the other fields (`purchasePresentation`, `unitsPerPresentation`). Tested by TC-INV-005-27.

**Revision 12g (slice 12g stage 1, designed and backend built 2026-12-08; BR-INV-033):** the change also takes `reviewNote` (1 to 500 characters of one line, trimmed; `null` or empty clears it), at any time (A6). Audited like the other fields. Tested by TC-INV-005-29.

**Prototype:** none: no product edit screen exists. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the product's data (the code shown, not editable; the kind editable only while the product has no history, A3); changes fields; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/products/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-INV-004 step 3 (`null` clears `barcode` and `category`; `name`, `unit`, `minimum`, `priceTiers` and `active` cannot be `null`) |
| 4 | System | In one transaction: locks the product where the id and the version match; updates it; replaces the tiers when sent; inserts the `audit_event` |
| 5 | System | Answers `200` with the product and the new `ETag` |
| 6 | Web | Shows "Se guardó el producto." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the product, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-INV-004, BR-INV-006, BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E2 and E3 for the fields that can change; `code` gives `UNKNOWN_FIELD` (BR-INV-010); `kind` `null` gives `REQUIRED` and a value other than `PRODUCTO` or `SERVICIO` `NOT_ALLOWED_VALUE`; a `minimum` above 0 on a SERVICIO (the kind after the change; the stored minimum when none is sent) gives `NOT_ALLOWED_VALUE`; a barcode used by another product gives `NOT_UNIQUE` |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: Class not usable** (at Step 4) `VALIDATION_FAILED` (BR-INV-014) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E5 on `classId`; a product keeps an inactive class it already has (only a new choice is refused) |

**E7: The kind of a product with history** (at Step 4) `INV_PRODUCT_HAS_HISTORY` (BR-INV-010) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the product's lock (`FOR UPDATE`, which also waits for a line or a movement being inserted with the product, through its foreign key's `KEY SHARE`), the product has a stock movement, a transfer, a stock adjustment line (since slice 17-adj, any state: `STOCK_ADJUSTMENT`), a purchase order line (or, since slice 12c stage 4, a line of an order's revision, whose new lines become order lines when it is approved: `PURCHASE_ORDER`), a supplier invoice line, a sale line or (since slice 21a, backlog B-008; BR-BIL-005: a contract line's item is a `SERVICIO`) a service contract's line, of any status: `409` with `params.history`, the sources that exist in this order (`STOCK_MOVEMENT`, `STOCK_TRANSFER`, `STOCK_ADJUSTMENT`, `PURCHASE_ORDER`, `SUPPLIER_INVOICE`, `SALE`, `CONTRACT_LINE`; the upper modules' through `inventory.api.ProductHistory`, and the contract lines through inventory's own `ContractLineProductHistory`, which asks `partners.api.CustomerContracts.namesProduct`, `partners` sitting below inventory); nothing is saved. The database refuses the same change for the owner too, each module for its own lines (`product_contract_line_tg` for the contract lines). A writer that read the kind before the change and locks the product after it answers `INV_PRODUCT_KIND_CHANGED` (UC-PAY-003 E18, UC-SAL-003 E19): a purchase order reads its products `FOR SHARE`, a sale its services `FOR SHARE`, and `StockEntries` checks the kind of the goods it moves under its `FOR NO KEY UPDATE` |

**E8: Account or business line not allowed** (at Step 4) `INV_ITEM_ACCOUNT_NOT_ALLOWED`, `VALIDATION_FAILED` (BR-INV-015) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E6; changing the kind to SERVICIO needs `minimum` 0 and no inventory or cost account in the same request (`NOT_ALLOWED_VALUE`) |

**E9: The inventory account is fixed** (at Step 4) `INV_INVENTORY_ACCOUNT_FIXED` (BR-INV-015) (from slice 12b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The product has a stock movement (its inventory account was fixed at the first one) and the body names another inventory account, or clears it: `409` with `params.accountId`, the fixed account; nothing is saved. Repeating the fixed account is not a change |

**E10: No permission to name accounts** (at Step 3) `AUTH_FORBIDDEN` (BR-INV-015) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E7, with `product.update` |

**E11: The card's fields** (at Step 3 and Step 4) `VALIDATION_FAILED`, `AUTH_FORBIDDEN` (BR-INV-017, BR-SUP-003) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E2, E8 and E9 for the fields of 12a-2; `origin` `null` gives `REQUIRED`; `purchasable` or `consumable` true on a SERVICIO (the kind after the change) gives `NOT_ALLOWED_VALUE`; `purchasable`, `sellable` or `consumable` `null` gives `REQUIRED`. Repeating the stored supplier (even stopped since) is no change and needs nothing |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values (the tiers compared as a set). Answers `200` with the product as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

**A2: Deactivate or reactivate** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Desactivar" or "Activar" sends `{ "active": false }` or `{ "active": true }`; an inactive product keeps its stock and stays in the lists with its state, and cannot be requested in a transfer (UC-INV-009 E3, BR-INV-010) |

**A3: Change of kind** (at Step 1) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | While the product has no history the kind can be switched; to SERVICIO the dialog also sets the minimum to 0 and clears the inventory and cost accounts, which the API requires in the same request (E3, E8: the API refuses, it never clears them itself); clearing an account needs `item_account.update` (E10), so a user without it changes the kind of a product that names neither |

**A4: Change of class** (at Step 1) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product's class changes at any time, with or without stock: its sales and cost accounts and its business line follow the new class's from the next posting; from slice 12b its inventory account does not change when it is fixed (BR-INV-015), so no stock moves between accounts |

**A5: The flags follow the kind** (at Step 4) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A change of kind to SERVICIO sets `purchasable` and `consumable` false in the same update (unlike the minimum and the accounts, A3: turning a flag off needs no other permission and loses nothing); one to PRODUCTO sets `purchasable` true unless the request sends it. The audit event names them |

**A6: The review note** (at Step 1) (revision 12g)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Reads the note the item import left (UC-INV-036), fixes what it says, and clears it (`"reviewNote": null`) or rewrites it (1 to 500 characters, one line, trimmed; `TOO_LONG`, `INVALID_FORMAT` otherwise) |
| 2 | System | Saves it as any other field, audited before and after (BR-INV-033) |

#### API Endpoint

`PATCH /api/v1/products/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "minimum": 15000, "category": "Granos" }
```

**Sample Response** `200`, `ETag: "3"`: the product with the new minimum and category.

**Error codes:** `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401); revision 12a: `INV_ITEM_ACCOUNT_NOT_ALLOWED` (422), `INV_PRODUCT_HAS_HISTORY` (409), from slice 12b `INV_INVENTORY_ACCOUNT_FIXED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-005-01 | Change on screen | A product of the second demo company | "Editar", change the name and a price, "Guardar" | The notice; the page shows the change | The list shows the new name | e2e |
| TC-INV-005-02 | Change the minimum and the category, audit; the tiers refused (revised 12d) | A product | `{ "minimum": 5000, "category": "Granos" }`; then `{ "category": null }`; then `{ "priceTiers": [...] }` | `200`, `version` +1; `200`; `400 VALIDATION_FAILED` | One `audit_event` `product.update` with before and after of `minimum` and `category`; the category cleared; `UNKNOWN_FIELD` on `priceTiers` | api |
| TC-INV-005-03 | Code refused, kind and name required (meaning changed by revision 12a) | A product | `{ "code": "Z-9" }`; `{ "kind": null }`; `{ "kind": "OTRO" }`; `{ "name": null }` | `400 VALIDATION_FAILED` | `UNKNOWN_FIELD` on `code`; `REQUIRED` on `kind`; `NOT_ALLOWED_VALUE` on `kind`; `REQUIRED` on `name`; the product unchanged | api |
| TC-INV-005-04 | Stale and missing `If-Match` | A product at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Product unchanged; no audit event | api |
| TC-INV-005-05 | Nothing changes | A product at version 1 | `{}`; the stored name again | `200`, `version` 1 | No audit event | api |
| TC-INV-005-07 | The kind changes only without history (revision 12a, stage 2b) | A good and a service with no history; a good with an opening movement; a good with stock and a pending transfer of it; a good another module reports history for (`inventory.api.ProductHistory`, a test bean answering `SALE` and `PURCHASE_ORDER`) | `{ "kind": "SERVICIO" }` on the first good; `{ "kind": "PRODUCTO" }` on the service; `{ "kind": "SERVICIO" }` on each of the others; the stored kind again | `200`, `200`; `409 INV_PRODUCT_HAS_HISTORY` with `history` `[STOCK_MOVEMENT]`, `[STOCK_MOVEMENT, STOCK_TRANSFER]`, `[PURCHASE_ORDER, SALE]`; `200` with `version` unchanged | The audit names `kind` before and after; nothing saved by a refusal; as the owner role the database refuses the kind change of the good with a movement and of the one with a transfer, and a change of the code, and lets the good without history change | api |
| TC-INV-005-06 | Deactivate and the product still lists | A product with stock | `{ "active": false }` | `200`, inactive | Still returned by `GET /products` and its page with its stock; a transfer of it is refused (UC-INV-009 E3); not found for another tenant, no permission `403` with `product.update` | api |
| TC-INV-005-08 | The class changes at any time (revision 12a) | Two classes naming different sales accounts; a product on the first, with stock | The second as `classId`; deactivate it and change the name; the first, deactivated, as `classId`; `null` | `200` with the new class and its sales account as `effective`; `200`; `400 REFERENCE_INACTIVE`; `200` with no class | A product keeps a class deactivated after it chose it; the audit names `classId`; the inventory account's freeze is TC-INV-005-09 (12b) | api |
| TC-INV-005-10 | Accounts on a change (revision 12a) | A good and a service | A sales account as cost; an unknown business line; a valid cost account, then `null`; an inventory account on the service | `422 INV_ITEM_ACCOUNT_NOT_ALLOWED`; `400`; `200` with `source` `PRODUCT`, then `ROLE`; `400 NOT_ALLOWED_VALUE` | | api |
| TC-INV-005-13 | A change to SERVICIO clears nothing itself (revision 12a, stage 2b) | A good with a minimum of 5 000; a good naming an inventory and a cost account; a user with `product.update` only | `{ "kind": "SERVICIO" }` on each; on the second with both accounts `null`, as that user, then as the administrator; on the first with `"minimum": 0` | `400 NOT_ALLOWED_VALUE` on `minimum`; `400 NOT_ALLOWED_VALUE` on `inventoryAccountId` and `costAccountId`; `403` with `params.permission` `item_account.update`; `200`; `200` | The service's effective inventory and cost accounts are empty (UC-INV-002) | api |
| TC-INV-005-14 | Writers check the kind under their lock (revision 12a, stage 2b; UC-PAY-003 E18, UC-SAL-003 E19) | A service, a good, each with no history | In a transaction of the company: `StockEntries.purchaseIn` and `StockEntries.saleOut` naming the service; `Products.shareServices` naming the good; `Products.shareServices` naming the service | `409 INV_PRODUCT_KIND_CHANGED` with `params.product` the service's code twice, then the good's; the last returns | No movement written; the same refusals through the API, with the kind change held while the document waits, are TC-PAY-003-34 and TC-SAL-003-30 | api |
| TC-INV-005-15 | Purchase lines are history (revision 12a, stage 2b; module `purchasing`) | A good on a purchase order line; a good on a supplier invoice line | `{ "kind": "SERVICIO" }` on each | `409 INV_PRODUCT_HAS_HISTORY` with `history` `[PURCHASE_ORDER]`, then `[STOCK_MOVEMENT, SUPPLIER_INVOICE]` | As the owner role the database refuses the kind change of the good on the order line (`product_purchase_history_tg`) | api |
| TC-INV-005-30 | Contract lines are history (slice 21a, backlog B-008; BR-BIL-005) | A service a contract's post names; a service no line names | `{ "kind": "PRODUCTO" }` on each | `409 INV_PRODUCT_HAS_HISTORY` with `history` `[CONTRACT_LINE]`; `200` | The product's `history` is `[CONTRACT_LINE]`; as the owner role the database refuses the kind change (`product_contract_line_tg`) | api |
| TC-INV-005-16 | Sale lines are history (revision 12a, stage 2b; tested in `integrations`, beside the simulated certifier a sale needs) | A service sold once | `{ "kind": "PRODUCTO" }` | `409 INV_PRODUCT_HAS_HISTORY` with `history` `[SALE]` | As the owner role the database refuses it (`product_sale_history_tg`); an unsold service changes | api |
| TC-INV-005-11 | Without `item_account.update` (revision 12a) | A user with `product.update` only | A sales account; a name and a class; the stored (empty) sales account again | `403` with `params.permission` `item_account.update`; `200`; `200` | Repeating a stored value is no change | api |
| TC-INV-005-12 | Change the class on screen (revision 12a, stage 4b) | A class naming 113010101 as inventory; a product with no class | "Editar", the class, "Guardar" | The notice; the page | The inventory account that applies becomes 113010101 "De la clase"; the class's account is emptied again after | e2e |
| TC-INV-005-17 | The kind on screen (revision 12a, stage 4b; A3, E7) | A good naming its own inventory account, with a minimum and no history; a product with stock | "Editar", the kind "Servicio", "Guardar"; then "Editar" on the product with stock | The notice; the product is a service; the second dialog shows the kind fixed, with why | The switch sends the minimum 0 and the inventory account emptied in the same request (the API refuses otherwise); the page shows no inventory account | e2e |
| TC-INV-005-19 | The fixed inventory account on screen (slice 12b) | The demo product E2E-001, with stock, its account fixed on 113010201 | Open its page; "Editar" | "Cuentas que se aplican" shows 113010201 tagged "Fijada"; the dialog's inventory account is disabled with the hint "Fijada por sus movimientos de inventario: ya no cambia.", the cost account still enabled | Read only: nothing is saved | e2e |
| TC-INV-005-09 | The first movement fixes the inventory account, which then does not change (slice 12b) | A class naming 113020101; a product in it, never moved | Name and clear its own account; insert its first movement; change it to another account and to null; send the same account with a cost account; change the class's account; as the owner, change it; a product never moved and one with nothing named, moved | `200` twice; the product's own account is 113020101, `inventoryAccountFixed` true, version up by one; `409 INV_INVENTORY_ACCOUNT_FIXED` with `params.accountId` twice; `200`; the product keeps 113020101; refused (`product_guard`); the first takes an account; the second is fixed on the role's 113010201 | The list carries no flag | api |
| TC-INV-005-18 | The migration fixes the products that already moved on the role's account (slice 12b) | A scratch database at the version before, three companies: the first with its role on 113010201, a moved product, a moved one naming its own 113020101, one never moved and a service; the second with its own role and a moved product; the third with no role and a moved product | Run the migration | The two moved products of the first on its role's account (the own one overwritten), version up by one; the second's on its role's; the rest unchanged; FORCE back on `product`, `stock_movement` and `system_account` | db/CLAUDE.md's backfill test pattern (`InventoryFixedMigrationTest`) | api |
| TC-INV-005-20 | The card's fields on a change (revision 12a-2, stage 1) | A product from before 12a-2 (no origin) naming no supplier; an `ACTIVO` supplier later blocked; a user with `product.update` without `supplier.read` | The supplier and 20 days; the name only after the block; `{ "origin": null }`; `{ "origin": "LOCAL" }` then `null`; the supplier as that user; the stored supplier again as that user; `{ "mainSupplierId": null }` | `200`; `200` keeping the blocked supplier and no origin; `400 REQUIRED`; `200` then `400 REQUIRED`; `403` with `params.permission` `supplier.read`; `200`, no change; `200` | The audit names each change | api |
| TC-INV-005-21 | The flags follow the kind (revision 12a-2, stage 2; A5) | A good with no history, for purchase, consumption on | `{ "kind": "SERVICIO", "minimum": 0 }`; then `{ "kind": "PRODUCTO" }`; a service with `{ "purchasable": true }` | `200` with `purchasable` and `consumable` false; `200` with `purchasable` true; `400 NOT_ALLOWED_VALUE` | As the owner role the database refuses a service made `purchasable` (`product_service_flags_ck`); a service inserted without the flags, or a good made a service, is neither for purchase nor for consumption (`product_service_flags_tg`) | api |
| TC-INV-005-22 | The flag change waits for a document holding the product (revision 12a-2, stage 2; BR-INV-017) | A good for purchase; a transaction of the company holding it `FOR NO KEY UPDATE`, as `ItemAccounts.fixInventory` and `StockEntries.saleOut` do | `{ "purchasable": false }` during the hold; release | The change waits for the lock, then `200` after the holder commits | A document that checked the flag under its lock was right when it committed; the refusals after are TC-PAY-003-38 and TC-SAL-003-33 | api |
| TC-INV-005-24 | Writers check the flags under their lock (revision 12a-2, stage 2; BR-INV-017) | A good with stock, not for sale nor for purchase; a service not for sale | In a transaction of the company: `StockEntries.saleOut` naming the good; `Products.shareServices` naming the service; `ItemAccounts.fixInventory` naming the good | `422 INV_PRODUCT_NOT_FOR_SALE` with `params.product` the good's code, then the service's; `422 INV_PRODUCT_NOT_FOR_PURCHASE` with the good's | No `lineNo` under a lock; no movement written | api |
| TC-INV-005-25 | The migration sets the flags of the products that exist (revision 12a-2, stage 2) | A scratch database at the version before: a good and a service in one company, a service in another | Run the migration | The good for purchase and for sale, version unchanged; both services for sale only, version up by one; FORCE back on `product` | db/CLAUDE.md's backfill test pattern (`InventoryFlagsMigrationTest`) | api |
| TC-INV-005-23 | A product not for sale on screen (revision 12a-2, stage 4) | The product E2E-001 of the second demo company | "Editar", "Disponible para ventas" off, "Guardar"; the sale's product picker ("Nueva factura", the one the counter shares) | The notice; the page no longer says "Ventas"; the picker offers no E2E-001 | Turned on again in `finally` | e2e |
| TC-INV-005-26 | The flags follow the kind on screen (revision 12a-2, stage 4; A5) | A good not for purchase with 30 coverage days; a service, both of the second demo company, with no history | "Editar" the good, the kind to Servicio and back, "Cancelar"; "Editar" the service, the kind to Producto, "Guardar" | The good's switch and days as stored; the service's "Disponible para compras" on; the notice | The page says "Compras, Ventas"; a change of kind sends the flags as shown | e2e |
| TC-INV-005-27 | The presentation changes (slice 12c stage 2; BR-INV-016, A5) | A good in `CAJA` of 24 | Change to `PAQUETE` of 6; to `UNIDAD` without units; to `DOCENA` without units; a good with no history in `CAJA` of 12 changed to SERVICIO with `CAJA`, then without | `200` `PAQUETE`/6; `200` `UNIDAD`/1; `400` `REQUIRED` on `unitsPerPresentation`; `400 NOT_ALLOWED_VALUE` on `purchasePresentation`, then `200` with `UNIDAD`/1 | Each change audited before and after; a line already written keeps its copy (TC-PUR-003-10) | api |
| TC-INV-005-29 | The review note (revision 12g, A6) | A product the import left with a note | `{ "reviewNote": "Unidad revisada" }`; then `{ "reviewNote": null }`; 501 characters; a line break | `200` with the new note; `200` with `null`; `400 TOO_LONG`; `400 INVALID_FORMAT` | The audit names the change before and after | api |
| TC-INV-005-28 | The purchase presentation on screen (slice 12c stage 2; BR-INV-016) | A new good of the second demo company | "Editar", "Presentación de compra" Caja, "Unidades por presentación" 24, "Guardar"; "Editar" again and the kind to Servicio, "Cancelar" | The notice; the page says "Caja de 24 unidades"; with Servicio the presentation's field is gone | "Unidades por presentación" shows only for a presentation other than Unidad | e2e |


**Designed test cases of revision 12a still to build** (they join the table above with their stage):
