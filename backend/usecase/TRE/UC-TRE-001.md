### UC-TRE-001: List bank accounts

**Goal:** The user finds a bank account of the company.

**Description:** Returns the company's bank accounts by name by default, with a search and a state filter. An inactive account is listed like any other, with its state (BR-TRE-003). The screen "Cuentas bancarias" shows the table; a row opens the account's page. For a user with `report.read` the table also shows each account's balance, read by the web from the trial balance at level 6 for the current year (UC-FIN-001), as the chart does (review P1); this endpoint carries no balance.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Cuentas bancarias; searches or filters |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-003, BR-APR-005

**Prototype:** none: the prototype has no bank-account master (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cuentas bancarias" |
| 2 | Web | Sends `GET /api/v1/bank-accounts` |
| 3 | System | Validates the parameters; reads the tenant's bank accounts under RLS with the filters, ordered, one page plus one row, the count, and each one's ledger account |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table (Nombre, Banco, Tipo, Número, Cuenta contable, Estado) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `active` that is not `true` or `false`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search and state** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` and `active` |
| 2 | System | Keeps the accounts whose name, bank or number contain `q`, ignoring case and accents, and the active or inactive ones (BR-TRE-003: an inactive account is listed unless `active=true`) |

#### API Endpoint

`GET /api/v1/bank-accounts`: synchronous. **Offset pagination** (`page`, `size` up to 200; a company has a handful). Filter whitelist: `q` (at most 50 characters), `active` (`true` or `false`). Sortable fields: `name`, `bankName`; default `name` ascending, the id last. Both are served by the indexes of "Entities".

**Counts:** plain COUNT under the filters (justified: a handful of rows per company, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). `total` is always present.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193c1a0-2b00-7a10-8c01-000000000k01", "name": "BI Monetaria principal", "bankName": "Banco Industrial",
               "accountType": "MONETARIA", "accountNumber": "000-123456-7", "currency": "GTQ",
               "ledgerAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A.", "status": "ACTIVE" },
               "active": true, "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 2 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-001-01 | List on screen | The two seeded bank accounts of the first company | Open "Cuentas bancarias", search "BAC" | The table lists both; the search leaves one | A row opens the account's page | e2e |
| TC-TRE-001-02 | Filters, default order and sort | Three accounts, one inactive, two with the same name at different banks | none; `q` by name, bank and number (with accents); `active=false`; `sort=bankName`; `sort=-name`; `sort=accountNumber`; `size=201`; `foo=1` | Name ascending by default with the id as tie break; the matching rows; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID`; `400 QUERY_PARAM_INVALID` | `total` counts the matches; the inactive account is listed by default; the ledger account's code and status present | api |
| TC-TRE-001-03 | Tenant isolation | Bank accounts in tenants A and B | `GET /bank-accounts` as a user of B | Only B's | A's names do not show; `total` counts B's | api |
| TC-TRE-001-04 | No permission | A user without `bank.read` | `GET /bank-accounts` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank.read` | api |
