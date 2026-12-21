### UC-COA-002: List the accounts of a family

**Goal:** The user browses the accounts of a drawer as a tree and finds one.

**Description:** Returns the accounts of one family, or of the whole chart, in code order. The web builds the tree from `parentId`, and expands, collapses and searches without further requests.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens the chart or picks a drawer |

**Preconditions:** Permission `account.read`. **2026-12-21 (BR-AUTH-017):** a holder of `account.lookup` alone (`CAJERO`, `SUPERVISOR_TIENDA`) gets `403 AUTH_FORBIDDEN` here with `params.permission` `account.read`, as on UC-COA-001, UC-COA-003 and UC-COA-006: the forms' account pickers read UC-COA-010.

**Postconditions (Success):** none; a read.

**Rules:** BR-COA-001, BR-COA-005, BR-APR-005

**Revised 2026-12-19 (V338:Q8, V338:Q14, T-ASOC S1; ADR-0030):** the `family` filter and the `family` of each item read the account's own `chart_family` when it names one (BR-COA-005); the codes, levels and order are as before. In an `OWN` company the tree has posting accounts at levels 2 to 5.

**Prototype:** `renderList41` L11534, `inDrawer42` L11478, level map `LV41` L11375, initial state `ST41` L11383. Deliberate differences: the balance on a row is on its family's side, as the prototype's (`sumAccount41` L11467), and only for a user with `report.read`; the search also ignores accents (the prototype only lower-cases); the "Auto" tag depends on the three "exigir" settings only, because per-account default dimensions are not in this slice.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the chart; the drawer Activo is selected |
| 2 | Web | Sends `GET /api/v1/accounts?family=ASSET&size=200` and, while `page.hasNext` is `true`, the next page |
| 3 | System | Selects the tenant's accounts whose code starts with the family's digit (BR-COA-005), ordered by `code` as text and then `id`. As text, a code sorts before every code it prefixes, so each parent comes before its sub-accounts |
| 4 | System | Answers `200` with the page. Each item is the full account, the same body as UC-COA-003, with the number of its journal lines (`lineCount`) |
| 5 | Web | Builds the tree from `parentId`, expands the path to the first posting account and selects it; its card opens beside the tree |
| 6 | Web | Shows each row with code and name, "Baja" when `status` is `INACTIVE`, "Propia" when `origin` is `COMPANY` (UC-COA-005), "N sub." on a grouping account, "Auto" on a posting account with any "exigir" setting on, and, for a user with `report.read`, the balance at the end of the current month when it is not zero: read once from the trial balance at level 6 (UC-FIN-001), added up the tree, on the family's side (debit for assets, costs and expenses, credit for the rest; negative on the other side). Voided entries and their reversals both count and cancel out (BR-FIN-001) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `account.read` |

**E2: Invalid list parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `family` value outside the six codes or an unknown parameter gives `QUERY_PARAM_INVALID`; a sort field other than `code` gives `SORT_FIELD_INVALID`; a `size` above 200 gives `PAGE_SIZE_INVALID`. All `400` |

#### Alternative Flows

**A1: Another drawer** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks Pasivo, Patrimonio, Ingresos, Costos or Gastos |
| 2 | Web | Repeats Steps 2 to 6 with that family |

**A2: "Catálogo"** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks "Catálogo" |
| 2 | Web | Sends the request without `family`. The V41 chart has 364 accounts and a page holds at most 200, so it follows `hasNext` to a second page |

**A3: Search** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types in the search box |
| 2 | Web | Filters the rows already loaded for the drawer: the text must appear in the code or the name, ignoring case and accents. It keeps the ancestors of each match and expands everything. No request is sent, which is why the endpoint has no `q` filter |

**A4: Expand and collapse** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Uses a row's arrow, "Desplegar todo" or "Contraer todo" |
| 2 | Web | Changes the tree locally |

#### API Endpoint

`GET /api/v1/accounts`: synchronous. Pagination mode **offset** (`page`, `size`; default 50, at most 200): a chart is bounded and browsed by a person. Filter whitelist: `family` (repeatable; omitted means the whole chart). No `q`. Default sort `code` ascending, with `id` as the last key; sortable fields: `code`.

**Counts:** none for the list (`hasNext`); the drawer totals come from UC-COA-001. `lineCount` of each item is a stored counter (`db/COUNTERS.md`, C-002): the account's rows of `account_period_balance.line_count`, summed. A page is a large share of the tenant's balance rows, so at volume the planner reads them in sequence (1 836 rows, 0.3 ms); `account_period_balance_account_idx` `(tenant_id, account_id, period_id)` serves one account or a page that is a small share. Rule 3 of `db/CLAUDE.md`, "Counters": counted from the lines, a page of 200 accounts has a p95 of 65 ms at three years of a busy tenant, more than the whole budget; from the stored counts 0.7 ms (`JournalIndexPlanTest`, 2026-11-20).

**Sample Response** `200`, shortened

```json
{
  "items": [
    { "id": "0193a5c2-8a00-7b10-9c01-000000000001", "code": "1", "name": "ACTIVO", "parentId": null,
      "level": 1, "family": "ASSET", "role": "GROUP", "status": "ACTIVE", "currency": "GTQ", "origin": "OFFICIAL",
      "budgetable": false, "requireCostCenter": false, "requireBusinessLine": false, "requireProject": false, "sourceNote": null,
      "lineCount": 0, "version": 1, "createdAt": "2026-11-12T15:00:00Z", "createdBy": null,
      "updatedAt": "2026-11-12T15:00:00Z", "updatedBy": null }
  ],
  "page": { "size": 200, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-002-01 | Tree of the default drawer | Seeded V41 chart | Open the chart | Activo tree, path open to `111010101` "Caja Tienda", its card shown | Six levels of indentation | e2e |
| TC-COA-002-02 | Family filter | Seeded chart | `family=ASSET&size=200` | `200`, 124 items | Every code starts with 1; `hasNext` false | api |
| TC-COA-002-03 | Default order puts parents first | Seeded chart | `family=ASSET` | Codes begin `1`, `11`, `111`, `11101`, `1110101`, `111010101` | Every item appears after its parent; the order is `code, id` (a tie on `code` cannot happen inside a tenant, the unique index forbids it) | api |
| TC-COA-002-04 | Whole chart in two pages | Seeded chart | `size=200`, then `page=2` | 200 items with `hasNext` true, then 164 with `hasNext` false | No account repeated or skipped | api |
| TC-COA-002-05 | Level and parent | Seeded chart | `family=ASSET` | `level` is 1, 2, 3, 4, 5, 6 for code lengths 1, 2, 3, 5, 7, 9 | `parentId` is the account whose code is the longest prefix that exists in the chart (`113020201` hangs from `11302`, because `1130202` does not exist); null only for the six roots | api |
| TC-COA-002-06 | Invalid sort field | none | `sort=name` | `400 SORT_FIELD_INVALID` | `params.allowed` is `["code"]` | api |
| TC-COA-002-07 | Invalid family | none | `family=OTHER` | `400 QUERY_PARAM_INVALID` | `params.param` is `family` | api |
| TC-COA-002-08 | Page size too large | none | `size=201` | `400 PAGE_SIZE_INVALID` | | api |
| TC-COA-002-09 | Search keeps ancestors | Activo loaded | Type "caja" | Matching accounts with their ancestors, all expanded | No request sent; "CAJA" and an accented spelling give the same rows | e2e |
| TC-COA-002-10 | Inactive account is marked | `4110103` is `INACTIVE` | Open Ingresos | Row shows "Baja" | | e2e |
| TC-COA-002-11 | No permission | User without `account.read` | `GET` | `403 AUTH_FORBIDDEN` | | api |
| TC-COA-002-12 | Tenant isolation | Tenants A and B, both with a chart | `GET` as a user of B | Only B's accounts | No id of A appears, with or without `family` | api |
| TC-COA-002-13 | A lookup-only holder does not read the chart (BR-AUTH-017, 2026-12-21) | The cashier (`account.lookup`, no `account.read`) | `GET /accounts`; `GET /accounts/{id}` of an account; `GET /system-accounts`; `GET /account-families` | `403 AUTH_FORBIDDEN` on each | `params.permission` is `account.read` each time; the same four answer `200` for a holder of `account.read`; `GET /account-lookup?systemRole=CASH` answers `200` to the cashier (UC-COA-010) | api |
