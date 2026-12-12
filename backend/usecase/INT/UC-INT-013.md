### UC-INT-013: List the equivalences

**Goal:** The accountant sees what the company has mapped, by supplier, to correct or remove it.

**Description:** Slice 17-rest (designed 2026-12-10; BR-INT-010). Lists the company's equivalences with their item (and whether it is still usable), filtered by the issuer's NIT, by item and by the description, newest change first. The page "Equivalencias de proveedor" (`/integraciones/equivalencias`), in the menu beside "DTE recibidos", with "Editar" (UC-INT-012) and "Eliminar" (UC-INT-014) for a holder of `dte_import.create`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens "Equivalencias de proveedor" |

**Preconditions:** Permissions `dte_import.read` and `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INT-010, BR-APR-005

**Prototype:** none (V231 never lists its `felAliases`). Deliberate differences: rows of "Prototype parity", "Base única SAT/FEL".

**Counts:** none: `hasNext` only.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page; may type a NIT or a text |
| 2 | Web | Sends `GET /api/v1/dte-item-map` with the filters and page of the URL |
| 3 | System | Checks `product.read` as well (E1); validates the parameters (E2); reads one page plus one row, ordered |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table: NIT del proveedor, Descripción, Unidad, Artículo (code and name; "No disponible" when inactive, not a good or not for purchase), Factor, Modificado (date and by whom), the actions; empty: "Sin equivalencias guardadas." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `dte_import.read`: `403` with `dte_import.read`; with it but without `product.read`: `403` with `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `nit` not a NIT once normalised, `productId` not a UUID, `q` empty or over 100: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/dte-item-map`: synchronous, tag `INT`. **Offset pagination** (`page`, `size` up to 200, default 50). Filters: `nit` (the issuer's NIT, normalised, exact), `productId`, `q` (contains, ignoring case and accents: the description's key; the items are another module's, read through `purchasing.api.PurchasableProducts` for the page's rows only, so they are filtered by id, never searched). Sortable fields: `updatedAt`, `issuerNit`; default `-updatedAt`, then the id. Item: UC-INT-012's answer. Index: `dte_item_map_key_uq` (the unique key, starting with `tenant_id, issuer_nit`) serves `nit`; the default order over the company's equivalences (hundreds to a few thousand) is a sort of the tenant's rows, stated, no index of its own.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-013-01 | The list, its filters and order | Three equivalences of two NITs, two saved in the same second; one whose item was since made inactive | none; `nit` in another format; `productId`; `q` a description in lower case without accents; `sort=issuerNit`; `size=1&page=2` | The newest first, the tie by id; filtered; sorted | The inactive item's `product.active` false | api |
| TC-INT-013-02 | Invalid parameters, permissions and tenants | Equivalences in tenant A; the treasurer | `nit=abc`; `sort=factor`; `size=201`; `foo=1`; as the treasurer; as a user of B | `400` each with its code; `403`; `200` empty | Nothing of A in B's answer | api |
| TC-INT-013-03 | The page on screen | The accountant; an equivalence the spec saves | Open "Equivalencias de proveedor"; search its NIT | The row with its item and factor | In `finally` the equivalence removed; not run | e2e |
