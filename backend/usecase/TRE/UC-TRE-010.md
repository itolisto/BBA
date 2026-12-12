### UC-TRE-010: List bank statements

**Goal:** The user finds the statements of the company's bank accounts and sees which months are reconciled.

**Description:** Returns the statements, the latest month first, with filters by bank account, year and status. The screen "Conciliación bancaria" (Tesorería y Bancos) shows the table: Cuenta bancaria, Mes, Estado ("Abierto", "Conciliado"), Líneas, Pendientes, Saldo del banco (the closing one once closed, else the last line's running balance), Saldo según libros; a row opens the statement (UC-TRE-019). A discarded statement is listed only when asked for (`status=DESCARTADO`).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Conciliación bancaria; or a bank account's page |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-009, BR-APR-005

**Prototype:** the sketch's "Cuenta bancaria" and "Período" selects (`reconciliation` L5336), one fixed option each: designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Conciliación bancaria" |
| 2 | Web | Sends `GET /api/v1/bank-statements` |
| 3 | System | Validates the parameters; reads the statements under RLS with the filters, ordered, one page plus one row, the count, and each one's figures (the live ones computed as UC-TRE-019 does, the closed ones frozen) |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table; "Importar estado de cuenta" for a holder of `bank.reconcile` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed `bankAccountId`, a `year` that is not a number, a `status` outside its set: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `bankAccountId`, `year`, `status` (repeatable); kept in the URL. With no `status`, `ABIERTO` and `CERRADO` |

#### API Endpoint

`GET /api/v1/bank-statements`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `bankAccountId` (UUID), `year` (number), `status` (repeatable: `ABIERTO`, `CERRADO`, `DESCARTADO`). Sortable fields: `period` (year and month), `bankAccount` (its name); default `-period` (the latest month first), then the bank account's name, then the id. `period` is served by `bank_statement_period_idx (tenant_id, year, month, id)`, the account filter by `bank_statement_account_idx (tenant_id, bank_account_id, year, month)`.

**Counts:** plain COUNT under the filters (justified: a company has a handful of bank accounts and twelve statements a year each, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). The live figures of each row are read with one bounded aggregate per page over `bank_statement_line_statement_idx (tenant_id, statement_id, status)` and the ledger's balance; the page holds at most 200 statements, of which the open ones are a few.

**Sample Response** `200`: `{ "items": [ <the statement's shape, without `import`> ], "page": { "size": 50, "hasNext": false, "total": 3 } }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-010-01 | List on screen | A statement the spec imports for the seeded "BAC Monetaria quetzales" | Open "Conciliación bancaria", filter by the account | The row with "Abierto", its line and pending counts | A row opens the statement; the filter is in the URL | e2e |
| TC-TRE-010-02 | Default order, tie and filters | Two bank accounts with statements for October and November each; one `CERRADO`, one `DESCARTADO` | none; `bankAccountId`; `year`; `status=CERRADO`; `status=DESCARTADO`; `sort=bankAccount`; `size=1&page=2` | Month descending, then the account's name, then the id; the matches of each filter | The discarded one only with its filter; `total` counts the matches; no row repeated across pages | api |
| TC-TRE-010-03 | Invalid parameters | none | `bankAccountId=abc`; `status=OTRO`; `sort=closingBalance`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `param`; `SORT_FIELD_INVALID` with `allowed` `["period","bankAccount"]`; `PAGE_SIZE_INVALID` | api |
| TC-TRE-010-04 | Tenant isolation and no permission | Statements in tenants A and B | `GET` as a user of B, also with A's `bankAccountId`; as a user without `bank.read` | Only B's; nothing for A's account; `403 AUTH_FORBIDDEN` with `bank.read` | No id of A appears | api |
