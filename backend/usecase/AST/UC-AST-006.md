### UC-AST-006: Load existing assets

**Goal:** The accountant loads the assets the company owned before it starts on the system, with the depreciation already counted, so the register and the book start complete.

**Description:** From 1 to 200 assets in one request, all or none, without an entry (c-120 a: the ledger gets its opening balances from the go-live's opening-balances import, and the book compares them, BR-AST-012). **How the file travels** (the statement import's pattern, UC-TRE-009): the browser reads a CSV file with a header row, by column name (`clase`, `descripcion`, `serie`, `custodio`, `codigo_anterior`, `referencia`, `fecha_adquisicion` `DD/MM/YYYY`, `costo`, `depreciacion_acumulada`, `depreciado_hasta` `MM/YYYY`, `mes_inicio` `MM/YYYY`, `tasa` (percent, optional), `sucursal`, `centro_costo`, `linea_negocio`; the amounts in quetzales with a point for decimals, turned into cents from the decimal text, never through a floating-point number), shows a preview of every row with its errors, and sends the rows as JSON with codes, not ids: the server resolves the class, branch, cost centre and business line codes. The file is not kept: its name, its SHA-256 (computed by the browser) and the row count go into the audit events. Each asset gets its code `AF-YYYY-NNNNNN` from the counter of the business date's year (BR-NUM-002), in the request's order, origin `CARGA_INICIAL`, status `ACTIVO`, on its class's asset account (BR-AST-006), at its own rate or its class's (BR-AST-002: never above it, provisional a-76: whether an opening asset keeps a rate other than its class's is the accountant's card a-76, built as recommended until it is answered). Its first month is not in a closed period (BR-AST-008); a fully depreciated asset and an asset whose first month is after the current month hold no period. A second load of the same file is not detected (no key on the previous code, a choice of the 19 list): an asset loaded twice is voided (UC-AST-005, A2).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Carga inicial" on the master: picks the CSV file, checks the preview, "Cargar" |

**Preconditions:** Permissions `fixed_asset.read` and `fixed_asset.import`; the classes exist (BR-AST-001).

**Postconditions (Success):** The assets `ACTIVO` with their codes; one `audit_event` `fixed_asset.load` per asset with its fields, the file's name and SHA-256 and the row's index.

**Rules:** BR-AST-002, BR-AST-006, BR-AST-008

**Prototype:** none (V136 has no opening load; the demo seed `seedAssets` L4037 is inactive).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Carga inicial", downloads the template if needed ("Descargar plantilla"), picks the file |
| 2 | Web | Reads the file by its header names, checks each row against the class list (UC-AST-001) and the formats, and shows the preview: each row's class, description, acquisition date, cost, accumulated depreciation, book value, months, rate, location, and its errors; the count and the totals |
| 3 | User | "Cargar" (only with no row marked) |
| 4 | Web | Sends `POST /api/v1/fixed-assets/opening-load` with the rows and an `Idempotency-Key` |
| 5 | System | Validates the body (types, limits, formats, each row's own consistency; unknown fields refused) |
| 6 | System | Reads the classes (active, by code; not locked, as in UC-AST-005), the branches, cost centres and business lines (active, by code, `FOR SHARE`) and the expense accounts' required dimensions; checks each row's rate against its class and its dimensions against its class's expense account; for each distinct first month at or before the current month (Guatemala) of an asset with value remaining, holds its period through `ledger.api.Postings.checkPeriod` on its last day |
| 7 | System | Takes each asset's code from `numbering` (AF, the business date's year) and inserts it; writes one `audit_event` per asset |
| 8 | System | Answers `201` with the count and each row's asset id and code |
| 9 | Web | "Se cargaron {n} activos." and opens the master |

#### Error Flows

**E1: No permission** (at Step 5) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.import` |
| 2 | Web | A user without it sees no "Carga inicial" |

**E2: Invalid body** (at Step 5) `VALIDATION_FAILED` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer, on its path (`rows[3].cost`): `REQUIRED` (`rows`; a row's `classCode`, `description`, `acquisitionDate`, `cost`, `openingAccumulated`, `startMonth`, `branchCode`, `costCenterCode`; `depreciatedThrough` when `openingAccumulated` is above 0), `INVALID_FORMAT` (a date, a month not `YYYY-MM`, an amount not an integer, `fileSha256` not 64 hexadecimal characters, a control character), `TOO_LONG` (`rows` over 200; `description` 200, `serial` 60, `custodian` 100, `previousCode` 40, `reference` 100, `fileName` 200, a code 20), `OUT_OF_RANGE` (`rows` empty; `cost` 0 or above 100 000 000 000 000 cents; `openingAccumulated` below 0 or above the cost; `rateBp` 0 or above 10 000; `acquisitionDate` after today; `startMonth` before the acquisition month; `depreciatedThrough` before `startMonth`), `NOT_ALLOWED_VALUE` (`depreciatedThrough` with `openingAccumulated` 0), `UNKNOWN_FIELD` |
| 2 | Web | The preview marks the same rows before anything is sent |

**E3: Unknown or inactive codes** (at Step 6) `VALIDATION_FAILED` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row's `classCode`, `branchCode`, `costCenterCode` or `businessLineCode` names no value of the company (`REFERENCE_NOT_FOUND`) or an inactive one (`REFERENCE_INACTIVE`), on the row's path; every such error in one answer; nothing is loaded |

**E4: A rate above the class's** (at Step 6) `VALIDATION_FAILED` (BR-AST-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `rows[n].rateBp` above its class's rate: `OUT_OF_RANGE` with `max` the class's rate |

**E5: A dimension the class's expense account requires** (at Step 6) `AST_DIMENSION_REQUIRED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first row (in order) whose class's expense account requires a business line it lacks, or a project: `422` with `params.index` and `params.dimension`; nothing is loaded |

**E6: A first month in a closed or missing period** (at Step 6) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first month of a row with value remaining is at or before the current month and its period is closed or not opened: `409` with `params.year` and `month` (the earliest such month); nothing is loaded |
| 2 | Web | Says that month is closed: the asset's depreciation through it must be in the loaded amount, or the month reopened |

**E7: Missing, replayed or reused key** (at Step 4) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-009 E9: the same key and body answer the stored `201` again, with no asset loaded twice |

**E8: Waited too long for a lock** (at Step 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close holds a period, or another load the AF counter, past the lock timeout: `503` with `Retry-After: 1`; nothing is loaded |

#### Alternative Flows

**A1: An asset without depreciation yet** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `openingAccumulated` 0 and no `depreciatedThrough`: its first month is its start month, which may be after the current month (not checked) |

**A2: A fully depreciated asset** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `openingAccumulated` equals the cost: loaded with book value 0, no period held (nothing to depreciate) |

#### API Endpoint

`POST /api/v1/fixed-assets/opening-load`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match`. Body: `fileName` (optional), `fileSha256` (optional), `rows` (1 to 200, each `{ "classCode", "description", "serial", "custodian", "previousCode", "reference", "acquisitionDate", "cost", "openingAccumulated", "depreciatedThrough", "startMonth", "rateBp", "branchCode", "costCenterCode", "businessLineCode" }`; `serial`, `custodian`, `previousCode`, `reference`, `depreciatedThrough`, `rateBp` and `businessLineCode` optional; texts trimmed).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "fileName": "activos-iniciales.csv", "fileSha256": "9f2c1b0d4e8a7c6b5a4f3e2d1c0b9a8f7e6d5c4b3a2f1e0d9c8b7a6f5e4d3c2b",
  "rows": [ { "classCode": "COMP", "description": "Laptop Lenovo T14", "serial": "PF3XYZ", "custodian": "Contabilidad",
              "previousCode": "EQ-114", "reference": "FAC 4471", "acquisitionDate": "2025-02-10", "cost": 1250000,
              "openingAccumulated": 381909, "depreciatedThrough": "2025-12", "startMonth": "2025-02", "rateBp": 3333,
              "branchCode": "0101", "costCenterCode": "01", "businessLineCode": null } ] }
```

**Sample Response** `201`

```json
{ "count": 1, "items": [ { "index": 0, "id": "0193e2a0-…", "code": "AF-2026-000004" } ] }
```

**Error codes:** `VALIDATION_FAILED` (400), `AST_DIMENSION_REQUIRED` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-006-01 | Load a CSV on screen | The second demo company's administrator (whose register the specs may change); a CSV fixture of two rows | "Carga inicial", the file, the preview, "Cargar"; in `finally` the two assets voided by the external accountant, administrator of that company (UC-AST-005 A2, E13: never the loader) | The preview shows two rows and the totals; "Se cargaron 2 activos."; the master lists them | A row with an unknown class is marked in the preview and "Cargar" stays disabled | e2e |
| TC-AST-006-02 | Load and audit | Classes, dimensions, 2026 open | The sample with two rows (one without opening amount, one with) | `201`, `count` 2, codes `AF-YYYY-000001` and `000002` of the business date's year in the rows' order | Each asset `ACTIVO`, `CARGA_INICIAL`, on its class's asset account, `rateBp` the row's or the class's; two `audit_event` `fixed_asset.load` with the file name, SHA-256 and index; UC-AST-003 shows `createdByName` the loader's; the loader's void answers `422 JRN_VOID_BY_AUTHOR` (`FIXED_ASSET`), another holder of `fixed_asset.update` voids it (UC-AST-005 A2, E13) | api |
| TC-AST-006-03 | Validation (E2) | none | `rows` empty; 201 rows; a row missing each required field; `cost` 0; `openingAccumulated` above the cost; `depreciatedThrough` with no amount; an amount with no `depreciatedThrough`; `startMonth` before the acquisition; `depreciatedThrough` before `startMonth`; `acquisitionDate` tomorrow; `startMonth` `2026-13`; `cost` 12.5; an unknown field | `400 VALIDATION_FAILED` each, every error on its row's path in one answer | Nothing loaded | api |
| TC-AST-006-04 | Codes and rate (E3, E4) | An inactive branch (owner role) | Unknown class, branch, cost centre and business line codes in one request; the inactive branch; `rateBp` 4000 for COMP | `400` with `REFERENCE_NOT_FOUND` on the four paths; `REFERENCE_INACTIVE`; `OUT_OF_RANGE` with `max` 3333 | Nothing loaded | api |
| TC-AST-006-05 | Dimension required (E5) | MOB's expense account requiring a business line (owner role) | Two rows, the second MOB without a business line | `422 AST_DIMENSION_REQUIRED` with `index` 1 and `dimension` `BUSINESS_LINE` | Nothing loaded | api |
| TC-AST-006-06 | Periods (E6, A1, A2) | 2026 open with January closed; no 2025 periods | A row depreciated through 2025-12; a row depreciated through 2025-10; a fully depreciated row through 2025-06; a row starting in a month after the current one | `409 JRN_PERIOD_CLOSED` (2026, 1); `409 JRN_PERIOD_MISSING` (2025, 11); `201`; `201` | | api |
| TC-AST-006-07 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, the assets once; `422 IDEMPOTENCY_KEY_REUSED` | One set of audit events | api |
| TC-AST-006-08 | No permission and tenant isolation | Tenants A and B | As a reader (`fixed_asset.read` only); as B, a row with A's class code where B has none | `403 AUTH_FORBIDDEN` with `fixed_asset.import`; `400` `REFERENCE_NOT_FOUND` on `classCode` | Nothing loaded in A | api |
