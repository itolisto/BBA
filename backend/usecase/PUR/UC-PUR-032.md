### UC-PUR-032: The proposed price of items for a supplier's order lines

**Goal:** The buyer sees, as each inventory line is added, what the item last cost, in the line's presentation and with the IVA the supplier's regime adds, and may keep it or type another price.

**Description:** For a supplier, an order date and 1 to 50 products, answers each product's proposal (BR-PUR-023): its last net purchase per base unit (BR-INV-028), the presentation and units its line would copy (BR-PUR-008), and the proposed price per presentation (the last net purchase times the units, plus IVA at the order date's rate when the supplier's regime is `GENERAL_12`, half up to the cent). A product never bought has `lastNetCost`, `lastPurchaseDate` and `proposedPrice` null. A read: nothing is stored, audited or approved, and the order's body is unchanged (UC-PUR-003, UC-PUR-004, UC-PUR-011 take the price the person typed or kept). The average cost is never answered.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | Picks a product on an order line, or changes the order's supplier |

**Preconditions:** Permissions `purchase_order.create` and `supplier_invoice.read` (the cost is an invoice's own price, BR-INV-028 as revised).

**Postconditions (Success):** none.

**Rules:** BR-PUR-023, BR-INV-028

**Prototype:** V231 `costoReferencia` L25946, `sugerirCosto` L21661, the line form L21661-21671 and its label "Costo de referencia sin IVA" L21649.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an inventory product on a line of the order form |
| 2 | Web | Sends `GET /api/v1/purchase-orders/cost-proposals?supplierId=...&date=2026-12-12&productId=...` |
| 3 | System | Reads the supplier's terms and the products, the last purchases of all of them in one statement, and the IVA rate of the date |
| 4 | System | Answers `200` with a proposal per product, in the order asked |
| 5 | Web | Fills the line's price with the proposal in grey until the person types over it, and labels the line "Costo de referencia sin IVA: Q..." with the last net cost of a unit; a product with none leaves the price empty |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: without `purchase_order.create` or without `supplier_invoice.read`, `403` (`params.permission` names the missing one in the second case).

**E2: Not found** `RESOURCE_NOT_FOUND`: the supplier, or a product, does not exist, belongs to another company or is a service: `404`, the same in all cases (ADR-0004).

**E3: Invalid parameters** `QUERY_PARAM_INVALID`: `supplierId` missing, repeated or not an id; no `productId`, more than 50, or one that is not an id; `date` repeated or not a date; any other parameter: `400`, `params.param` naming it.

#### Alternative Flows

**A1: A supplier that is not `GENERAL_12`** (at Step 3): `PEQUENO` or `EXENTO` (or `NO_APLICA`) adds no IVA: `vatAdded` is false and the proposal is the net price per presentation.

#### API Endpoint

`GET /api/v1/purchase-orders/cost-proposals`: synchronous, no paging. Parameters: `supplierId` (required), `productId` (required, repeated, at most 50), `date` (optional, the order's date; today when absent).

**Sample Response** `200`

```json
{
  "supplierId": "0193a5c2-8a00-7b10-9c01-0000000000b1",
  "date": "2026-12-12",
  "items": [
    { "productId": "0193a5c2-8a00-7b10-9c01-0000000000c1", "presentation": "DOCENA", "factor": 12,
      "lastNetCost": 1000, "lastPurchaseDate": "2026-12-11", "proposedPrice": 13440, "vatAdded": true },
    { "productId": "0193a5c2-8a00-7b10-9c01-0000000000c2", "presentation": "UNIDAD", "factor": 1,
      "lastNetCost": null, "lastPurchaseDate": null, "proposedPrice": null, "vatAdded": true }
  ]
}
```

**Counts:** the last purchases are one statement through `supplier_invoice_line_product_idx` for all the products asked (UC-INV-023's, at most 500 products a read).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-032-01 | IVA by regime | Two purchases of an item, last base 2 000 per unit | A `GENERAL_12` supplier, then a `PEQUENO` and an `EXENTO` | 2 240 with `vatAdded`; 2 000 without | `lastNetCost` 2 000 and the date of the later purchase | api |
| TC-PUR-032-02 | A presentation of 12 | An item with a presentation of 12 and a base of 1 000 per unit | `GET` for a `GENERAL_12` supplier | 13 440 | `presentation`, `factor` 12, `lastNetCost` per base unit | api |
| TC-PUR-032-03 | Never bought | One item bought, one never | `GET` both | The second has `proposedPrice`, `lastNetCost` and `lastPurchaseDate` null | Answered in the order asked | api |
| TC-PUR-032-04 | Not found | Another company's product and supplier; a service | `GET` | `404 RESOURCE_NOT_FOUND` for each | Same body | api |
| TC-PUR-032-05 | Permissions | A user with only `purchase_order.create`; one with only `supplier_invoice.read` | `GET` | `403 AUTH_FORBIDDEN` for both | | api |
| TC-PUR-032-06 | Invalid parameters | none | No `supplierId`; no `productId`; a bad id; a bad date; 51 products; an unknown parameter | `400 QUERY_PARAM_INVALID` | `params.param` | api |
| TC-PUR-032-07 | The line proposes its price | An item bought at 1 000 net a unit, a `GENERAL_12` supplier | New order: pick the supplier and the item; type another price | The price field holds the proposal in grey and "Costo de referencia sin IVA" shows; once typed, the typed price stays when the supplier changes | The saved order's line has the typed price | e2e |
