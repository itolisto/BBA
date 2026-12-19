### UC-COA-001: List account families with their counts

**Goal:** The user sees the drawers of the chart and how many accounts each holds.

**Description:** Returns the six families with the number of accounts and of posting accounts in each. The web shows one drawer per family plus "Catálogo", which is the whole chart.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Contabilidad, Plan de cuentas |

**Preconditions:** Permission `account.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-COA-005, BR-APR-005

**Revised 2026-12-19 (V338:Q8, V338:Q14, T-ASOC S1; ADR-0030):** the family counted is the account's `family`, which is its own `chart_family` when it names one (a company in the `OWN` chart scheme, BR-COA-005) and the first digit's otherwise; the counts of a `V41` company do not move.

**Prototype:** `renderSide41` L11520 ("N cuentas · M movimiento(s)"), `ROOT_PREFIX42` L11476. Deliberate differences: the counts are shown (V52 hides them with CSS, L12544); the header figures are computed (the prototype hard-codes "364 / 113 / 251"); the chart needs a permission (the prototype checks none).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the chart of accounts |
| 2 | Web | Sends `GET /api/v1/account-families` |
| 3 | System | Counts the tenant's accounts by the first digit of the code (BR-COA-005): all accounts, and those with role `POSTING`. Inactive accounts are counted, as in the prototype |
| 4 | System | Answers `200` with six items in digit order, including a family that has no accounts (counts 0) |
| 5 | Web | Shows seven drawers: "Catálogo" with the sums, then Activo, Pasivo, Patrimonio, Ingresos, Costos, Gastos, each with "N cuentas · M de movimiento". Opens Activo (UC-COA-002) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `account.read` |
| 2 | Web | The menu does not offer the screen to this user; on a direct link it shows the no-access page |

**E2: Unknown query parameter or sort field** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` |

#### API Endpoint

`GET /api/v1/account-families`: synchronous. List shape with a fixed set of six items: **not paginated** (`page` and `size` are not accepted, `page.hasNext` is always `false`). No filters. Default sort `digit` ascending; sortable fields: `digit`.

**Counts:** COUNT (justified: about 364 rows per tenant, read through the `(tenant_id, code)` index; rule 5 of `db/CLAUDE.md`, "Counters"). Decided again on 2026-11-20 for UC-COA-005, which creates accounts: they are created by hand, a few a month, and a tenant's chart stays in the hundreds of rows, so it stays a COUNT. No row in `db/COUNTERS.md`.

**Sample Response** `200`, shortened to two items; the figures are the V41 seed's

```json
{
  "items": [
    { "family": "ASSET", "digit": "1", "accountCount": 124, "postingAccountCount": 86 },
    { "family": "LIABILITY", "digit": "2", "accountCount": 56, "postingAccountCount": 35 }
  ],
  "page": { "size": 6, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-001-01 | Drawers with counts | Seeded V41 chart | Open the chart | Seven drawers with visible counts | "Catálogo" shows 364 cuentas and 251 de movimiento | e2e |
| TC-COA-001-02 | Counts match the seed | Seeded V41 chart | `GET` | `200`, six items | `accountCount` is 124, 56, 20, 57, 27, 80 and `postingAccountCount` is 86, 35, 7, 41, 11, 71 for digits 1 to 6; each equals a recount of `account` | api |
| TC-COA-001-03 | Inactive accounts are counted | Account `4110103` is `INACTIVE` | `GET` | `200` | Family 4 still counts 57 | api |
| TC-COA-001-04 | Default order | Seeded chart | `GET` | Digits 1 to 6 in order | `sort=-digit` reverses it | api |
| TC-COA-001-05 | Invalid sort field | none | `sort=name` | `400 SORT_FIELD_INVALID` | `params.allowed` is `["digit"]` | api |
| TC-COA-001-06 | Empty chart | Tenant with no accounts | `GET` | Six items with zero counts | | api |
| TC-COA-001-07 | No permission | User without `account.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `account.read` | api |
| TC-COA-001-08 | Tenant isolation | Tenants A (364 accounts) and B (10 accounts) | `GET` as a user of B | Counts add up to 10 | No account of A is counted | api |
