### UC-DIM-005: Look up dimension values for a form's pickers

**Goal:** A form offers the branches, cost centres, business lines and projects to a user who holds the lookup code and not the dimension screen.

**Description:** Designed 2026-12-21 (BR-AUTH-017; the user's decision of that day, register GEN-8). The cashier and the store supervisor held `dimension.read` only so the session-open dialog, the counter, the close, the adjustment form and the quote form could load their pickers, and that code also opened "Organización, Dimensiones". This use case is the narrow read those forms use instead, for everyone. It answers **active values only**, three fields each, of four kinds: `branches`, `cost-centers`, `business-lines` and `projects`. `regions` is not a lookup kind (no form picks one; the dimension screen keeps them under `dimension.read`). It replaces, in the forms, `GET /dimensions/{kind}` (UC-DIM-001), which keeps its code, its screen and its usage counts.

Unlike the account lookup (UC-COA-010) this one is **not strict**: a company holds a handful of values of each kind and a picker needs the whole active list, so a holder of `dimension.lookup` alone may list a kind whole. What it does not give is what UC-DIM-001 adds: the inactive values, the region and the department, the owner and the legacy code, the establishment, the usage counts and the versions.

| Field | Value |
|---|---|
| Primary Actor | Any user whose form has a dimension picker or a branch filter |
| Trigger | A form that offers a branch, cost centre, business line or project opens |

**Preconditions:** Permission `dimension.lookup` or `dimension.read` (the service accepts either; the endpoint is `@AuthenticatedOnly`, as UC-POS-012's and UC-COA-010's).

**Postconditions (Success):** none; a read. No `audit_event`.

**Rules:** BR-AUTH-017, BR-DIM-002, BR-ORG-001, BR-APR-005

**Prototype:** none (V338's pickers read the company's lists with no permission check). The deviation is the user's of 2026-12-21 (register GEN-8).

**Counts:** none (`hasNext`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A form that needs values of a kind sends `GET /api/v1/dimension-lookup/{kind}` (the dimension options of the forms ask the four kinds, following `hasNext`) |
| 2 | System | Checks the session holds `dimension.lookup` or `dimension.read` (E1) |
| 3 | System | Checks `{kind}` (E3) and validates the parameters (E2) |
| 4 | System | Reads the kind's active values under RLS, by `code`, then `id`, `size + 1` rows |
| 5 | System | Answers `200` with the page of `{ id, code, name }` |
| 6 | Web | Offers each value as `code name`; the account's default value (UC-COA-010) is proposed only when it is among them |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-AUTH-017, BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds neither `dimension.lookup` nor `dimension.read`: `403` with `params.permission` = `dimension.lookup` |
| 2 | Web | The pickers stay empty and the form says the values cannot be read |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter (`active` is not one: the lookup is always active only), `q` over 50 characters, `id` not a UUID or more than 100 of them: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field other than `code`: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID`. There is no untargeted-question refusal here: a kind may be listed whole by a holder of `dimension.lookup` (BR-AUTH-017) |

**E3: Unknown kind** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `{kind}` is none of the four (`regions` and `agencies` included): `404`, as a path that does not exist (UC-DIM-001 E3) |

#### Alternative Flows

**A1: Search and ids** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` (code or name, anywhere, ignoring case and accents) or `id` (repeatable, at most 100: the values a document names) |
| 2 | System | Keeps the active values that match; an id of another company, an inactive value or an unknown one is absent from the answer, never a 404 |

**A2: A holder of `dimension.read`** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The same request: the entry screen's, the account card's and every document's pickers read this lookup, so there is one path |
| 2 | System | Accepts the session on `dimension.read` and answers the same fields |

**A3: An empty page** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A kind with no active value, or no match: `200` with `items: []` and `hasNext` false |

#### API Endpoint

`GET /api/v1/dimension-lookup/{kind}`: synchronous. Access: `@AuthenticatedOnly`, decided by the service (`dimension.lookup` or `dimension.read`). **Offset pagination** (`page`, `size`; default 50, at most 200), `hasNext`, no total. Filter whitelist: `q` (at most 50 characters), `id` (repeatable, at most 100); a repeated parameter is an OR, different parameters an AND. No `If-Match`, no `Idempotency-Key`, no async job.

- **Default sort:** `code` ascending, then `id`. **Sortable fields:** `code`, served by the unique `(tenant_id, code)` of each kind's table (`name` is not offered: UC-DIM-001 sorts it in memory for the screen only).
- **Module and class:** `org.dim`, beside UC-DIM-001's, with the table name taken from the enum of kinds (`backend/CLAUDE.md`, "Persistence"). The lookup lists the values of the kind's own table; it reads no ledger table.

**Response item** (`DimensionLookupResponse`): `id`, `code`, `name`. No `active` (always true), no `version`, no timestamps.

**Sample Response** `200` for `cost-centers`

```json
{
  "items": [
    { "id": "0193c1a0-1b00-7a10-8c01-000000000c01", "code": "01", "name": "Administración" },
    { "id": "0193c1a0-1b00-7a10-8c01-000000000c02", "code": "02", "name": "Ventas" }
  ],
  "page": { "size": 50, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-DIM-005-01 | Fields, rows and default order | Cost centres 02, 01 and an inactive 03; branches with a region and a department; the cashier (`dimension.lookup`) | `GET /cost-centers`; `GET /branches` | `200`, codes 01, 02 | Only `id`, `code` and `name` in each item; the inactive 03 absent; the branches carry no region, department or establishment; two values with the same name keep the id order | api |
| TC-DIM-005-02 | Filters, empty page and invalid parameters | Four cost centres | `?q=ven`; `?id=<two ids>`; `?id=<another company's>`; `?q=zzz`; `?active=false`; `?q=` of 51 characters; 101 ids; `?sort=name`; `?size=201` | The matching value; the two; `200` with `items: []` twice; `400 QUERY_PARAM_INVALID` with `params.param` `active`, `q`, `id`; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID` | `-code` sorts descending | api |
| TC-DIM-005-03 | No permission and an unknown kind | A user with neither code; the cashier | `GET /branches` as the first; `GET /regions`, `GET /agencies` as the cashier | `403 AUTH_FORBIDDEN` with `params.permission` `dimension.lookup`; `404 RESOURCE_NOT_FOUND` twice | `regions` is refused although UC-DIM-001 serves it | api |
| TC-DIM-005-04 | A holder of `dimension.read` is accepted; a lookup-only holder lists a kind whole | The accountant (`dimension.read`); the cashier; 120 active projects | `GET /projects?size=50` as each, then `page=2` and `page=3` | `200` for both, the same items; the cashier reads all 120 with no filter | `hasNext` true, true, false; no repeat or gap | api |
| TC-DIM-005-05 | Tenant isolation | Tenants A and B with their own values; the cashier of B | `GET` each kind; `?id=<A's value>` | Only B's values; `200` with `items: []` for A's id | No code or id of A appears; never a 404 for an id | api |

---
