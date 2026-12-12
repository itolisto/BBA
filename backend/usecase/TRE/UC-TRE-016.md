### UC-TRE-016: List card settlements

**Goal:** The user finds the card processors' payouts recorded and what they settled.

**Description:** Returns the settlements, the latest first, with filters by bank account, dates, processor and state. The screen "Liquidaciones de tarjetas" (Tesorería y Bancos) shows Fecha, Cuenta bancaria, Procesador, Referencia, Bruto, Comisión, Neto, Estado, Conciliada, Partida; above it, "Ventas con tarjeta por liquidar", the `CARD_RECEIVABLES` account's balance for a holder of `report.read` (read by the web from the trial balance, UC-FIN-001).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Liquidaciones de tarjetas |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-014, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Liquidaciones de tarjetas" |
| 2 | Web | Sends `GET /api/v1/card-settlements` |
| 3 | System | Validates the parameters; reads the settlements under RLS with the filters, ordered, one page plus one row, each with its bank account, its entry's number and its match |
| 4 | System | Answers `200` with the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-005 E2 for `bankAccountId`, `from`, `to`, `status`; `processor` over 80 characters: `QUERY_PARAM_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `bankAccountId`, `from`, `to`, `processor` (contains, ignoring case and accents), `status` (repeatable) |

#### API Endpoint

`GET /api/v1/card-settlements`: synchronous. **Offset pagination** (`page`, `size` up to 200; a `page` past the first 10 000 rows refused as UC-TRE-005). Filter whitelist: `bankAccountId`, `from`, `to`, `processor`, `status`. Sortable fields: `date`, `gross`; default `-date`, then `id` descending. Served by `card_settlement_date_idx (tenant_id, settlement_date, id)`, `card_settlement_gross_idx (tenant_id, gross, id)` and `card_settlement_account_idx (tenant_id, bank_account_id, settlement_date, id)`.

**Counts:** none (`hasNext`): the list grows with the company and its filters are free.

**Sample Response** `200`: `{ "items": [ <the settlement's shape> ], "page": { "size": 50, "hasNext": false } }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-016-01 | List on screen | The settlement of TC-TRE-015-01 | Open "Liquidaciones de tarjetas" | Its row with bruto, comisión and neto | A row opens its page | e2e |
| TC-TRE-016-02 | Default order, tie, filters | Four settlements on three dates (two on one), one voided, two processors | none; `size=2&page=2`; `bankAccountId`; `from`/`to`; `processor=visa`; `status=ANULADA`; `sort=gross`; `sort=-gross` | Date descending then id descending; the matches of each | No row repeated or skipped across pages | api |
| TC-TRE-016-03 | Invalid parameters, isolation, permission | Settlements in tenants A and B | `sort=net`; `status=OTRA`; `size=201`; `foo=1`; as B; as a user without `bank.read` | `400` each (`SORT_FIELD_INVALID` with `allowed` `["date","gross"]`); only B's; `403` with `bank.read` | | api |
