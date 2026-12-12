### UC-INV-012: List the item catalogue

**Goal:** Anyone who reads products sees the company's classes, families and subfamilies with the accounts each names and the accounts that apply.

**Description:** Lists the nodes of the catalogue, flat, in tree order, with the number of products that sit on each and the effective accounts after the inheritance of BR-INV-015. The screen builds the tree from `parentId`.

| Field | Value |
|---|---|
| Primary Actor | Any user with `product.read` |
| Trigger | Opens "Clases y familias" under the inventory menu, or a class picker |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** None; a read.

**Rules:** BR-INV-014, BR-INV-015, BR-APR-005

**Prototype:** `INV60.categories()` (`astra-inv60-js` L13424): a read-only modal of the fixed classes and their families. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Clases y familias" |
| 2 | Web | Sends `GET /api/v1/item-classes` (all pages, 200 at a time) |
| 3 | System | Validates the parameters |
| 4 | System | Reads the nodes under the filters in `path` order, with each node's own accounts and business line, the effective ones (its own, else its nearest ancestor's, else, for an account, the system role's) and the counts of children and products |
| 5 | System | Answers `200` with `items` and `page` |
| 6 | Web | Shows the tree with each node's code, name, state, effective accounts and product count |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `level` outside 1 to 3, a `parentId` or `active` that is not a UUID or a boolean, a `q` over 50 characters, an unknown sort field or a page size over 200: `400` with the code and the parameter |

#### Alternative Flows

**A1: A node's effective accounts** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `effective.inventoryAccount` (and the sales and cost accounts) is the node's own with `source` `NODE`, else its nearest ancestor's with `source` `ANCESTOR`, else the system role's with `source` `ROLE`; `null` when nothing names one. The business line has no role: `null` |

#### API Endpoint

`GET /api/v1/item-classes`: synchronous. **Offset pagination** (`page`, `size` up to 200; a catalogue has tens to a few hundred nodes and the screen loads all of them). Filter whitelist: `q` (at most 50 characters, on code or name, accents ignored), `level` (1 to 3, repeatable), `parentId` (a UUID: the children of that node), `active` (`true` or `false`). Sortable fields: `path`, `name`; default `path` ascending, the id last. `path` is served by the unique `(tenant_id, path)`.

Item (`ItemClassResponse`): `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`, `code`, `name`, `level`, `parentId`, `path`, `active`; `inventoryAccount`, `salesAccount`, `costAccount` (each `{ id, code, name }` or `null`, the node's own), `businessLine` (`{ id, code, name }` or `null`); `effective` (`inventoryAccount`, `salesAccount`, `costAccount` with their `source`, and `businessLine`); `childCount` (active children) and `productCount` (the products on the node itself).

**Counts:** plain COUNT per listed node, two correlated subqueries: `childCount` over `item_class (tenant_id, parent_id)` and `productCount` over `product (tenant_id, class_id)` (justified: a catalogue of tens to a few hundred nodes read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5; measured by the db-reviewer 2026-12-01: 2.0 ms for a page of 201 nodes among 322 nodes and 5,000 products, 3.9k buffer hits). `total` is always present.

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-2b00-7a10-8c01-000000000c01", "code": "BEB", "name": "Bebidas", "level": 2, "parentId": "0193c1a0-2b00-7a10-8c01-000000000c00",
      "path": "AB/BEB", "active": true, "inventoryAccount": null, "salesAccount": null, "costAccount": null, "businessLine": null,
      "effective": { "inventoryAccount": { "id": "…", "code": "113010201", "name": "Inventario de Abarrotes", "source": "ANCESTOR" },
                     "salesAccount": { "id": "…", "code": "411010101", "name": "Ventas", "source": "ROLE" },
                     "costAccount": { "id": "…", "code": "511010101", "name": "Costo de ventas", "source": "ROLE" }, "businessLine": null },
      "childCount": 0, "productCount": 12, "version": 1, "…": "the other fields" }
  ],
  "page": { "size": 200, "hasNext": false, "total": 9 }
}
```

**Revision T-PRICE stage 4 (built 2026-12-08; R-21 b, provisional; BR-INV-015 as revised):** each node also carries `branchSalesAccounts`, `[{ branch: { id, code, name }, salesAccount: { id, code, name } }]` by branch code (empty when it names none), read for the page in one statement by `item_class_branch_account`'s primary key. `effective.salesAccount` stays the node's own resolution without a branch; the branch accounts are shown beside it ("Cuentas de venta por sucursal").

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-012-01 | The tree on screen | The first demo company with the demo catalogue (only read there; since slice 12g its families also hold the subfamilies and goods of seed 140, so a family's count is a number of items, not a fixed one) | Open "Clases y familias" | The classes with their families, product counts and effective accounts | A family sits under its class and inherits its accounts ("Heredada"); an inactive node shows its state | e2e |
| TC-INV-012-02 | Shape and effective accounts | A class with an inventory account, a family under it with none, a subfamily with its own sales account | `GET /item-classes` | `200` | The family's effective inventory account is the class's with `source` `ANCESTOR`; the subfamily's sales account `NODE`; a cost account nobody names is the role's with `ROLE`; `productCount` and `childCount` are right | api |
| TC-INV-012-03 | Default order and a tie | Two classes whose names tie | No `sort` | `200` | `path` ascending, a class before its families; the tie broken by the id | api |
| TC-INV-012-04 | Invalid sort field and parameters | none | `sort=color`; `level=4`; `size=500`; `parentId=x` | `400 SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID` | Each names its parameter | api |
| TC-INV-012-05 | Filters | A catalogue with inactive nodes | `active=false`; `level=2`; `parentId`; `q=beb` | `200` | Each filter narrows as stated | api |
| TC-INV-012-06 | No permission, tenant isolation | A user without `product.read`; a node of another company | `GET /item-classes`; `?parentId=<another tenant's id>` | `403`; `200` with no items | `params.permission` is `product.read`; nothing of the other company is listed | api |
