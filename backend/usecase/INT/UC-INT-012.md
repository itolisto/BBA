### UC-INT-012: Save a line's equivalence (create or replace)

**Goal:** The accountant tells the system once which of the company's items a supplier's DTE line is, and how many base units one DTE unit holds, so the next DTEs of that supplier come with the item.

**Description:** Slice 17-rest (designed 2026-12-10; BR-INT-010). Saves the equivalence of a key (the issuer's NIT, the line's description and unit, kind `B`) to an item and a factor: the server normalises the NIT (BR-SUP-007) and the description and unit into the key (one function, the same the lookup of UC-INT-011 uses), refuses an item that is not an active `PRODUCTO` for purchase, and creates the key's row or replaces its item and factor. Saved from the row's panel ("Guardar equivalencia" / "Actualizar equivalencia", with the confirmation "¿Guardar equivalencia para este NIT, descripción y unidad en futuras compras?") and from "Equivalencias de proveedor" (UC-INT-013). Nothing already recorded changes: an equivalence only prefills later forms (UC-INT-004).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Guardar equivalencia" on a goods line of a row's detail, or "Editar" on the equivalences' list; confirms |

**Preconditions:** Permissions `dte_import.create` and `product.read`. `If-Match` the key's equivalence's version, `"0"` when it has none.

**Postconditions (Success):** the key's row created (version 1) or its item and factor replaced (version one higher); an `audit_event` `dte_item_map.save` (INFO), entity type `dte_item_map`, with the NIT, the key, the item's code and the factor, and on a replacement the previous item's code and factor.

**Rules:** BR-INT-010, BR-INV-017, BR-PUR-008, BR-SUP-007, BR-APR-005

**Prototype:** V231 `mapping70` L22172 (the factor's check and the confirmation). Deliberate differences: rows of "Prototype parity", "Base única SAT/FEL".

**Lock order:** the key's row (`FOR NO KEY UPDATE`, or the insert's unique key), then the product read `FOR SHARE` (so it cannot become unavailable between the check and the commit) through `purchasing.api.PurchasableProducts` (new with stage 4: `integrations` may not depend on `inventory`, so purchasing, which may, answers whether a product is a good for purchase by `inventory.api.Products`, BR-INV-017, and names the products of ids).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the item (searched by code or name) and the factor ("Unidades base por unidad del DTE", 1 by default), clicks "Guardar equivalencia", confirms |
| 2 | Web | Sends `PUT /api/v1/dte-item-map` with the body and `If-Match` |
| 3 | System | Checks `product.read` as well (E1); validates the body (E2) and computes the key |
| 4 | System | In one transaction: locks the key's row, or finds none (E3 on the version); reads the product `FOR SHARE` and checks it (E4) |
| 5 | System | Inserts the row, or updates its item and factor with a conditional update on its version; writes the audit event |
| 6 | System | Answers `200` with the equivalence and `ETag` its version |
| 7 | Web | Shows "Equivalencia guardada." and reads the row's lines again |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.create`: `403` with `params.permission` = `dte_import.create`; with it but without `product.read`: `403` with `product.read` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INT-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `issuerNit` missing or not a NIT once normalised (`INVALID_FORMAT`); `description` missing, or its key empty or over 200 (`REQUIRED`, `TOO_LONG`); `unit`'s key over 40 (`TOO_LONG`); `kind` not `B` (`NOT_ALLOWED_VALUE`); `productId` missing or not a UUID; `factor` missing, not a whole number, or outside 1 to 100 000 (`OUT_OF_RANGE`); an unknown field (`UNKNOWN_FIELD`); a `productId` of no product of the company (`REFERENCE_NOT_FOUND`) |

**E3: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` not the key's version (`"0"` when another person saved it since): `412` with `params.current`; missing: `428`. Two first saves of one key at once: the second waits on the unique key, then answers `412` with the real version |

**E4: The item cannot be mapped** (at Step 4) `INT_MAP_PRODUCT_NOT_ALLOWED` (BR-INT-010, BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The product is inactive, a service, or not for purchase: `422` with `params.productId` and `params.reason` (`INACTIVE`, `NOT_A_GOOD`, `NOT_PURCHASABLE`, the first that applies in that order); nothing saved |

**E5: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1`; nothing saved |

#### Alternative Flows

**A1: Nothing changes** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The key already maps to that item with that factor: `200`, no write, no audit event, the version unchanged |

#### API Endpoint

`PUT /api/v1/dte-item-map`: synchronous, tag `INT`. **`If-Match` required** (`"0"` for a key with no equivalence; the pattern of UC-TRE-030). No `Idempotency-Key` (a PUT of the key's whole state). Body: `issuerNit`, `description` (1 to 500, as the DTE line gives it), `unit` (0 to 40, `""` when the line has none), `kind` (`B`), `productId`, `factor` (1 to 100 000). Answer: `{ id, version, issuerNit, descriptionKey, unitKey, kind, product: { id, code, name, unit, active, good, purchasable, unavailable }, factor, createdAt, createdBy, updatedAt, updatedBy }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "issuerNit": "1234567-k", "description": "Aceite vegetal 1 lt.", "unit": "caja", "kind": "B",
  "productId": "0193c1a0-2b00-7a10-8c01-000000000p07", "factor": 12 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `INT_MAP_PRODUCT_NOT_ALLOWED` (422), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-012-01 | Save and replace (BR-INT-010) | An active good for purchase P1 and P2; no equivalence | The sample with `If-Match: "0"`; the same key written "ACEITE VEGETAL 1 LT" and "CAJA" with P2 and factor 24 and `If-Match: "1"`; the same again with `If-Match: "2"` | `200` version 1; `200` version 2; `200` version 2 | The key `ACEITE VEGETAL 1 LT` / `CAJA` and the NIT `1234567K` stored; two `dte_item_map.save` events, the second with the previous item and factor; none for the third | api |
| TC-INT-012-02 | The body's checks (E2) | none | `kind` `S`; `factor` 0, 100 001, 1.5; a description of punctuation only; a unit of 41 letters; `issuerNit` `abc`; an unknown field; another tenant's product | `400 VALIDATION_FAILED` with the field and its code each | Nothing saved | api |
| TC-INT-012-03 | The item must be a good for purchase (E4) | An inactive good; a service; a good not for purchase | Save each | `422 INT_MAP_PRODUCT_NOT_ALLOWED` with `INACTIVE`, `NOT_A_GOOD`, `NOT_PURCHASABLE` | Nothing saved | api |
| TC-INT-012-04 | Versions and two first saves | An equivalence at version 2 | `If-Match: "1"`; none; two first saves of a new key at once | `412` with `current` 2; `428`; one `200` and one `412` with `current` 1 | One row per key | api |
| TC-INT-012-05 | Permissions and tenants | The auditor; a holder of `dte_import.create` without `product.read`; tenant B with the same key | Save as each; save in B | `403` with `dte_import.create`; `403` with `product.read`; `200` in B, A's row unchanged | | api |
| TC-INT-012-06 | Save from a row and see it resolve on screen | The accountant; an XML batch the spec imports with a goods line | Open the row's detail; "Guardar equivalencia" with an item and a factor; confirm | "Equivalencia guardada."; the line "Resuelta" | In `finally` the equivalence removed and the row discarded; not run (written for the orchestrator's e2e gate) | e2e |
| TC-INT-012-07 | The database keeps the map (BR-INT-010) | An equivalence | As the owner: insert at version 2; change the key; raise the version by 2 or not at all; a factor of 0 or 100 001; another tenant's product; insert a lower-case key, a doubled or surrounding space, an empty description key, a unit key of 41, kind `S`; `TRUNCATE`; then a well-formed insert and update | Each refused; the last two accepted | The guard, the checks, the composite foreign key and the no-truncate trigger | api |
