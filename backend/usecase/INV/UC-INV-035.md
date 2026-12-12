### UC-INV-035: Check a chunk of the item import

**Goal:** See, before anything is written, what a chunk of the item master would do: which rows are new, which already exist and which would be refused, and which families and subfamilies would be created.

**Description:** The browser reads the client's item master (a CSV), drops the blocked rows and the columns that are never sent (BR-INV-033), and sends it in chunks of 1 to 499 rows. This call answers each row's outcome (`NEW`, `EXISTS` or `REFUSED` with its problems) and the catalogue nodes the chunk would create; it writes nothing. The import itself is UC-INV-036. Slice 12g (V231 round 6, N-2).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Clases y familias" › "Importar artículos", a file picked; the page checks each chunk |

**Preconditions:** Permission `product.import`.

**Postconditions (Success):** Nothing changes; no audit event (a read).

**Rules:** BR-INV-033, BR-INV-014, BR-APR-005

**Prototype:** none: V231 has no file importer (`CatalogStorage177` L7092 merges its embedded master at run time, `ensureCatalog177` L21466; prototype parity, "Importación de artículos").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the file; the page reads it, shows the counts by load status and the rows it will not send, and splits the rest into chunks of at most 499 |
| 2 | Web | Sends each chunk to `POST /api/v1/product-imports/check` |
| 3 | System | Checks `product.import`; validates the body as UC-INV-036 step 3 does |
| 4 | System | Reads, in one read-only transaction and a fixed number of statements: the company's products holding the chunk's codes and barcodes, and the catalogue nodes on the chunk's paths |
| 5 | System | Gives each row its outcome: `EXISTS` when its code is a product of the company (nothing else is checked for it); otherwise `NEW`, or `REFUSED` with every problem UC-INV-036 would refuse it for (E3..E6 there) |
| 6 | System | Answers `200` with the rows in request order, the counts and the nodes the `NEW` rows would create |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.import` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with every field error, as UC-INV-036 E2: the body's faults are not a row's outcome |

#### The file (web, slice 12g stage 2)

A CSV the browser reads ("Importar artículos", `/inventario/articulos/importar`, `product.import`; nothing is uploaded until "Comprobar"). Its separator is taken from the header line; its columns are found by header name, folded (lower case, no accents, spaces as `_`, a joining "de" dropped, so `Código de barras` is `codigo_barras`):

| Column | Required | Sent as | Notes |
|---|---|---|---|
| `codigo` | yes | `code` | upper-cased; the API's format |
| `nombre` | yes | `name` | |
| `clase` | yes | `classCode` | an existing class |
| `familia_codigo`, `familia` | yes | `familyCode`, `familyName` | |
| `subfamilia_codigo`, `subfamilia` | yes | `subfamilyCode`, `subfamilyName` | |
| `codigo_barras` | no | `barcode` | |
| `unidad` | no | `unit` | blank: `unidad` |
| `nota_revision` | no | `reviewNote` | |
| `estado_carga` | no | never | "REVISAR ANTES DE CARGAR" and "NO ACTIVAR" block the row; counted by status |
| `tipo` | no | never | when present, a blank kind or one other than `PRODUCTO` blocks the row |

Any other column (a price, a cost, a stock, an account) is never read. A blocked row and a row with a bad cell (a missing or malformed value, a code or barcode repeated in the file, named on its later row) are listed with their reason and never sent; the rest are sent in parts of at most 499, each checked (UC-INV-035) and then imported one after the other (UC-INV-036), each part with its own `Idempotency-Key`, kept on a retry. "Importar" needs every part checked with no row refused; a refused part stops the import there (the parts before it stay imported) and "Importar" goes on from it. "Descargar plantilla" gives the header and a synthetic row.

#### Alternative Flows

**A1: Every row exists** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every row `EXISTS`, no node; the page says there is nothing to import in that chunk |

#### API Endpoint

`POST /api/v1/product-imports/check`: synchronous, writes nothing (no `Idempotency-Key`). Body as UC-INV-036. Each row's `problems` holds `{ field, code, params }`: `code` is `INV_IMPORT_CLASS_UNKNOWN` (`classCode`), `INV_IMPORT_NODE_NAME_MISMATCH` (`familyName` or `subfamilyName`, with `params.path`), `INV_IMPORT_BARCODE_TAKEN` (`barcode`, with `params.product`) or `REFERENCE_INACTIVE` (`classCode`, `familyCode` or `subfamilyCode`). `newNodes` lists each family and subfamily to create once, parents first, by path.

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "rows": [ { "code": "70001", "barcode": "7400000000017", "name": "Agua pura 600 ml", "unit": "unidad", "reviewNote": null,
              "classCode": "AB", "familyCode": "BEB", "familyName": "Bebidas", "subfamilyCode": "AGU", "subfamilyName": "Aguas" } ] }
```

**Sample Response** `200`

```json
{ "rows": [ { "row": 1, "code": "70001", "outcome": "NEW", "problems": [] } ],
  "counts": { "new": 1, "exists": 0, "refused": 0 },
  "newNodes": [ { "path": "AB/BEB/AGU", "level": 3, "name": "Aguas" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-035-01 | Each outcome | A class with a family; a product holding a code and another a barcode; an inactive subfamily; a family named otherwise | A chunk of a new row on a new subfamily, one on an existing code, one per refusal (unknown class, the other name, the taken barcode, the inactive subfamily) | `200` | Each row's outcome and problems with their params; the counts; `newNodes` once by path, the family before its subfamily; nothing written | api |
| TC-INV-035-02 | Faults; no permission; another company's nodes | A class of company B only | A row with no unit; a user without `product.import`; a chunk naming B's class as company A | `400` `REQUIRED` on `rows[0].unit`; `403`; `200` with `INV_IMPORT_CLASS_UNKNOWN` | | api |
