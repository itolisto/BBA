### UC-TRE-005: List bank movements

**Goal:** The user finds the movements recorded on the company's bank accounts.

**Description:** Returns the bank movements, newest first, in pages, with filters by bank account, dates, kind and state. A transfer is listed under both of its bank accounts when the list is filtered by one. A voided movement is listed with its state. The screen "Movimientos bancarios" (Tesorería y Bancos) shows the table; a bank account's page shows the same list filtered by it (UC-TRE-002).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Movimientos bancarios, or a bank account's page; changes a filter |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-004, BR-TRE-006, BR-APR-005

**Prototype:** none: the prototype has no bank movement (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Movimientos bancarios" |
| 2 | Web | Sends `GET /api/v1/bank-movements` |
| 3 | System | Validates the parameters; reads the tenant's movements under RLS with the filters, ordered, one page plus one row, each with its bank accounts, its other account and its entry's number |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Cuenta bancaria, Tipo, Referencia, Concepto, Entrada, Salida, Estado, Partida); the amount goes under "Entrada" or "Salida" as the movement brings money into or takes it out of the account shown (a transfer is "Salida" on its sending account and "Entrada" on its receiving one); a row opens the movement's page (UC-TRE-006) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed `bankAccountId`, a date that does not parse, `from` after `to`, a `kind` or `status` outside its set: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID`. A `page` whose rows lie past the first 10 000: `400 QUERY_PARAM_INVALID` (a narrower range finds them) |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `bankAccountId`, `from`, `to`, `kind`, `status`; they are kept in the URL |
| 2 | System | `bankAccountId` keeps the movements recorded on that account and the transfers paid into it; `from` and `to` bound the date, both ends included; `kind` and `status` are repeatable |

#### API Endpoint

`GET /api/v1/bank-movements`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `bankAccountId` (UUID), `from` and `to` (dates; no default: all dates), `kind` (repeatable), `status` (repeatable). Sortable fields: `date`, `amount`; default `-date` (date descending, then `id` descending, so the latest recorded comes first inside a day). `date` is served by `bank_movement_date_idx (tenant_id, movement_date, id)`, the account filter by `bank_movement_account_idx (tenant_id, bank_account_id, movement_date, id)` and `bank_movement_destination_idx (tenant_id, destination_bank_account_id, movement_date, id) WHERE destination_bank_account_id IS NOT NULL` (one `OR` of the two, a bitmap of both); `amount` by `bank_movement_amount_idx (tenant_id, amount, id)`.

**Counts:** none (`hasNext`): the list grows with the company and its filters are free, so no total is kept (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d0b1-2c00-7a10-8c01-000000000m01", "kind": "DEPOSITO",
               "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "active": true },
               "destinationBankAccount": null,
               "counterpartAccount": { "id": "…", "code": "111010101", "name": "Caja General" },
               "date": "2026-11-12", "amount": 500000, "bankReference": "BOL-778812", "concept": "Depósito de efectivo",
               "branch": null, "costCenter": null, "businessLine": null, "project": null, "status": "REGISTRADO",
               "entry": { "id": "…", "number": "IN-2026-000001", "status": "POSTED" }, "reversal": null,
               "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-005-01 | List on screen | A deposit the spec records on the first demo bank account (voided in `finally`) | Open "Movimientos bancarios", filter by the bank account | The deposit's row under "Entrada" with its entry's number | The filter is in the URL; a row opens the movement's page | e2e |
| TC-TRE-005-02 | Default order, tie and pages | Five movements on two dates, two on one date | none; `size=2` and `page=2`, `page=3` | Date descending, then id descending | No movement repeated or skipped across pages; `hasNext` true, true, false | api |
| TC-TRE-005-03 | Filters | A deposit and a debit note on account A, a transfer from A to B, a voided deposit on B | `bankAccountId=B`; `kind=TRANSFERENCIA`; `status=ANULADO`; `from` and `to` around one date; `sort=amount` and `sort=-amount` | B's list holds the transfer and the voided deposit; the other filters keep their matches | Two filters narrow together; `amount` ascending and descending with the id as tie break | api |
| TC-TRE-005-04 | Invalid parameters | none | `bankAccountId=abc`; `from=2026-13-01`; `from` after `to`; `kind=RETIRO`; `status=OTHER`; `sort=concept`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `params.param`; `SORT_FIELD_INVALID` with `allowed` `["date","amount"]`; `PAGE_SIZE_INVALID` | api |
| TC-TRE-005-05 | Tenant isolation | Movements in tenants A and B | `GET` as a user of B, also with `bankAccountId` of A's account | Only B's; nothing for A's account | No id of A appears | api |
| TC-TRE-005-06 | No permission | A user without `bank.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank.read` | api |
