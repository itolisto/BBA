### UC-INT-011: See a row's lines with the map's answer for each

**Goal:** The accountant sees what a received DTE bought, line by line, and which of the company's items each goods line is.

**Description:** Slice 17-rest (designed 2026-12-10; BR-INT-009, BR-INT-010). Returns a row's lines from its XML in their order, each with the equivalence its key finds (`map`: the item and the factor, or `null`) and, when the line resolves, its base quantity and price per base unit (`resolved`), else the reason it does not (`issue`): `SERVICE_LINE` (a service line, never mapped), `NO_MAP` (no equivalence for its key), `PRODUCT_NOT_AVAILABLE` (the equivalence's item is inactive, not a good or not for purchase now; `reason` as `INT_MAP_PRODUCT_NOT_ALLOWED`'s), `QUANTITY_OUT_OF_RANGE` (`quantity × factor` above 999 999 999 999 thousandths), `PRICE_NOT_EXACT` (the total, less the line's IDP since slice 17-rest stage 5, BR-TAX-030, does not divide into whole cents per base unit, or nothing is left of it). Shown on the batch's page as the row's panel "Detalle del XML y equivalencias" (V231's L22174), with "Guardar equivalencia" (UC-INT-012) on each goods line for a holder of `dte_import.create`; read by the record form's prefill (UC-INT-004 as revised). A row with no lines answers an empty list; a goods line whose key has no equivalence (`dte_item_map`, stage 4) answers `NO_MAP`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a row's detail on the batch's page, or "Registrar" on a row with lines |

**Preconditions:** Permissions `dte_import.read` and `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INT-009, BR-INT-010, BR-INV-017, BR-APR-005, BR-TAX-030

**Prototype:** V231 `resolved70` L22171, the table L22174. Deliberate differences: rows of "Prototype parity", "Base única SAT/FEL".

**Counts:** none: at most 200 lines, the whole list.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the row's detail |
| 2 | Web | Sends `GET /api/v1/dte-batches/{id}/rows/{rowId}/lines` |
| 3 | System | Checks `product.read` as well (E1); in a read-only transaction reads the row of that batch (E2) and its lines by `line_no`; computes each goods line's key (BR-INT-010) and reads the equivalences of those keys under the row's issuer NIT (one statement) and their items through `purchasing.api.PurchasableProducts` (one statement); resolves each line |
| 4 | System | Answers `200` with the row's id, version, issuer NIT and `lineCount`, and `items` |
| 5 | Web | Shows the table: Descripción del proveedor, Cantidad / unidad, Importe, Artículo interno, Unidades base por unidad del DTE, the line's state ("Resuelta", or the issue's text) and the line's action |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.read`: `403` with `params.permission` = `dte_import.read`; with it but without `product.read`: `403` with `product.read` |

**E2: Batch or row not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch or the row does not exist, belongs to another tenant, is not a UUID, or the row is of another batch: `404` |

#### Alternative Flows

**A1: An equivalence whose item is no longer available** (at Step 3) (BR-INT-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line carries its `map` and `issue` `PRODUCT_NOT_AVAILABLE` with its `reason`; `resolved` `null`. The equivalence stays until a person replaces or removes it |

#### API Endpoint

`GET /api/v1/dte-batches/{id}/rows/{rowId}/lines`: synchronous, tag `INT`. Not paged (at most 200 lines), in `line_no` order (unique within the row). No filter or sort parameter (`QUERY_PARAM_INVALID` for any). Item: `lineNo`, `description`, `unit`, `kind` (`B`, `S`), `quantity` (thousandths of the DTE's unit), `total`, `vat`, `idp`, `otherTax` (cents), `map` (`{ id, version, product: { id, code, name, unit }, factor }` or `null`), `resolved` (`{ productId, baseQuantity, unitPrice }`: thousandths of the base unit and cents per base unit, IVA included; or `null`), `issue` (`{ code, params }` or `null`).

**Sample Response** `200`

```json
{ "rowId": "…", "version": 2, "issuerNit": "1234567K", "lineCount": 2,
  "items": [
    { "lineNo": 1, "description": "ACEITE VEGETAL 1 LT", "unit": "CAJA", "kind": "B", "quantity": 2000, "total": 57600,
      "vat": 6171, "idp": 0, "otherTax": 0,
      "map": { "id": "…", "version": 1, "product": { "id": "…", "code": "AB-0102-0007", "name": "Aceite vegetal 1 L", "unit": "unidad" }, "factor": 12 },
      "resolved": { "productId": "…", "baseQuantity": 24000, "unitPrice": 2400 }, "issue": null },
    { "lineNo": 2, "description": "FLETE", "unit": "UNI", "kind": "S", "quantity": 1000, "total": 5600,
      "vat": 600, "idp": 0, "otherTax": 0, "map": null, "resolved": null, "issue": { "code": "SERVICE_LINE", "params": {} } } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-011-01 | A row's lines with their answers (BR-INT-010) | An XML row of seven lines: a goods line mapped with factor 12 whose total divides; one mapped whose total does not; one mapped to an item since turned not for purchase; one with no equivalence; a service line; one mapped whose `quantity × factor` overflows; one whose description differs from the saved key only in case, accents, ñ and punctuation | `GET` | `200` | `resolved` with `baseQuantity` 24000 and `unitPrice` 2400; `PRICE_NOT_EXACT`; `PRODUCT_NOT_AVAILABLE` with `reason` `NOT_PURCHASABLE`; `NO_MAP`; `SERVICE_LINE`; `QUANTITY_OUT_OF_RANGE`; the last found by its key; lines in `line_no` order | api |
| TC-INT-011-02 | A row with no lines, and a goods line with no equivalence | A CSV row; an XML row of a goods line | `GET` each | `200` | `items` empty; the goods line `NO_MAP` | api |
| TC-INT-011-03 | Permissions, parameters and tenants | A holder of `dte_import.read` without `product.read`; a row of tenant A; an equivalence of tenant B with A's key | `GET` as that user; `foo=1`; as a user of B; A's row as A | `403` with `product.read`; `400 QUERY_PARAM_INVALID`; `404`; `200` with `map` `null` | B's equivalence never seen | api |
| TC-INT-011-04 | A goods line's price leaves its IDP out (slice 17-rest stage 5, BR-TAX-030) | Equivalences of factor 1 for three items | An XML row: ten gallons of 45 000 with IDP 4700; three of 1001 with IDP 1; one unit of 500 with IDP 500 | `200` | The first resolved at 4030 a gallon, with `idp` 4700; the other two `PRICE_NOT_EXACT` (1000 over three; nothing left) | | api |
