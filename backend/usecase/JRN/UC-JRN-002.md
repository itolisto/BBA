### UC-JRN-002: List journal entries

**Goal:** The user finds entries by date, number, state or account.

**Description:** Returns the entries of the tenant, newest first, in pages. Each item is a summary without its lines (UC-JRN-003 gives them). Voided entries and their reversals are both listed (BR-FIN-001).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Contabilidad, Partidas, or changes a filter |

**Preconditions:** Permission `journal.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-FIN-001, BR-JRN-017, BR-JRN-024, BR-APR-005

**Prototype:** `VISTAS.partidas` L2157-2175 and `tablaPartidas` L2177-2194 (filter by origin only; columns Número, Fecha, Concepto, Origen, Importe, Estado; newest first; no search, no pages). Deliberate differences: date range, state, type and account filters, a text search, pages, and the sort the use case documents; the number of lines instead of a "Manual or Automática" origin column (a module's entry reads its origin beside its type, increment 6a).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the register; the range is the current year |
| 2 | Web | Sends `GET /api/v1/journal-entries?from=2026-01-01&to=2026-12-31` |
| 3 | System | Selects the tenant's entries with `entry_date` in the range and the other filters, ordered by the sort, and takes `size + 1` rows |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows number, date, concept ("—" when empty), type, state as a tag ("Contabilizada" or "Anulada"; a reversal also reads "Reversión de ..."), the total and the number of lines. A row opens the detail (UC-JRN-003). An entry with a document carries it (`document`), which the detail links to |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `journal.read` |

**E2: Invalid list parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a date that does not parse, `from` after `to`, a `status` or `type` outside its set, a malformed `accountId`, a `partnerKind` outside `CUSTOMER`, `SUPPLIER` and `EMPLOYEE`, a malformed `partnerId` or one sent without `partnerKind` (reported on `partnerKind`) or a `q` over 100 characters, or one of more than 8 tokens, gives `QUERY_PARAM_INVALID` (`params.param` `q`), and so does a `q` sent with a range longer than 366 days (no index can serve a contains-search under RLS, so a search reads at most a year), and a `page` whose rows lie past the first 10 000 (`page` × `size` over 10 000: a narrower date range finds them); a sort field outside the whitelist gives `SORT_FIELD_INVALID`; `size` above 200 or below 1 gives `PAGE_SIZE_INVALID`. All `400` |

#### Alternative Flows

**A1: Search by text** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types in the search box |
| 2 | Web | Sends `q`, after the box has been idle for 300 ms. Since V338 ("Consultar partidas", C-JRN2, BR-JRN-024) the text splits into at most 8 tokens and every token must match somewhere in the entry: the number, the reference, the concept, a line's account code or name, a line's branch, cost centre, business line or project (code or name), the recorder's name, the partner's code or name (only for a kind the caller may read, BR-JRN-017), an amount the token reads as (the total or a line's debit or credit, to the cent; `1,250.00` and `1250` read alike, a `q` before digits is dropped) and a date it reads as (`DD/MM/YYYY`). Case and the Spanish accents are ignored. A line's description is not searched (no index serves it: measured over a year of a busy tenant it read all the tenant's lines, 297 ms against the 150 ms budget). The range stays at most 366 days |
| 3 | System | Resolves each token to the ids of the accounts, dimension values, partners and users it names before the statement, so the statement holds only bound parameters; a partner kind the caller may not read adds nothing |

**A2: "Consultar partidas"** (at Step 1) (web only)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Presses "Consultar partidas" on the entry screen or on the journal book (a holder of `journal.read`) |
| 2 | Web | Opens the register with the search box focused |

#### API Endpoint

`GET /api/v1/journal-entries`: synchronous. Pagination mode **offset** (`page`, `size`; default 50, at most 200): a register is bounded by the date range and browsed by a person. Filter whitelist: `from` and `to` (dates, default 1 January and 31 December of the current year in `America/Guatemala`), `status` (repeatable, `POSTED` or `VOIDED`), `type` (repeatable, `DI`, `AJ`, `IN`, `EG` or `TB`; `CO` with increment 6c-1; since slice 12e `AP` and `RV`, and `AJ` names manual adjustments only), `accountId` (entries with a line on that account), `partnerKind` and `partnerId` (since slice 12e: the entries naming a partner of that kind, or that partner; `partnerId` needs `partnerKind`), `q` (the wide search of A1: at most 100 characters and 8 tokens). Default sort `-date` (date descending, then number descending, then `id`); sortable fields: `date`, `number`.

**Counts:** none (`hasNext`). The screen never shows a total it does not have.

**Sample Response** `200`, shortened

```json
{
  "items": [
    { "id": "0193b2a4-5c00-7d20-8e02-000000000101", "number": "DI-2026-000001", "type": "DI", "origin": "MANUAL",
      "date": "2026-11-12", "periodId": "0193b1d0-3a00-7a10-8c01-00000000000b", "concept": "Pago en efectivo a proveedor local",
      "status": "POSTED", "currency": "GTQ", "total": 12500, "lineCount": 2,
      "reference": null, "reversalOf": null, "reversedBy": null, "voidReason": null, "document": null,
      "version": 1, "createdAt": "2026-11-12T16:20:00Z", "createdBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11",
      "updatedAt": "2026-11-12T16:20:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11" },
    { "id": "0193b2a4-5c00-7d20-8e02-000000000102", "number": "IN-2026-000001", "type": "IN", "origin": "TREASURY",
      "date": "2026-11-12", "concept": "Depósito de efectivo", "status": "POSTED", "total": 500000, "lineCount": 2,
      "reference": "BOL-778812", "document": { "type": "BANK_MOVEMENT", "id": "0193d0b1-2c00-7a10-8c01-000000000m01", "purpose": "MAIN" },
      "…": "the other fields as above" }
  ],
  "page": { "size": 50, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-002-01 | Register on screen | Entries of this year, one voided with its reversal | Open the register | Rows newest first; the voided entry reads "Anulada" and its reversal "Reversión de ..." | A row opens its detail | e2e |
| TC-JRN-002-02 | Default range and order | Entries in this year and last year | `GET` | Only this year's entries | Ordered by date descending, then number descending | api |
| TC-JRN-002-03 | Order with a tie | Three entries on one date | `GET` | Ordered by number descending inside the date | No entry repeated or skipped between pages of size 2 | api |
| TC-JRN-002-04 | Sort by number | Entries | `sort=number`, `sort=-number` | Ascending, then descending | The last key is `id` | api |
| TC-JRN-002-05 | Date range | Entries on several dates | `from` and `to` inside the data | Only the entries in range, both ends included | `from` alone keeps the default `to` of its own year | api |
| TC-JRN-002-06 | Filters | Posted and voided entries, two accounts | `status=VOIDED`; `type=RV`; `accountId` of an account used by one entry | Only matching entries | Two filters together narrow the result | api |
| TC-JRN-002-07 | Text search | Entries with different concepts | `q=papeler`; `q=DI-2026-000003` | Entries whose concept or number contains it | Case-insensitive | api |
| TC-JRN-002-08 | A voided entry and its reversal both appear | A voided entry | `GET` | Both rows | The original has `status` `VOIDED` and `reversedBy`; the reversal has `reversalOf`, `reference` and type `RV` | api |
| TC-JRN-002-09 | Items have no lines | Entries | `GET` | `lineCount` is present | No `lines` field | api |
| TC-JRN-002-10 | Pages | 120 entries | `size=50`, then `page=2`, `page=3` | 50 with `hasNext` true, 50 true, 20 false | `size=201` gives `400 PAGE_SIZE_INVALID` | api |
| TC-JRN-002-11 | Invalid parameters | none | `from=2026-13-01`; `from` after `to`; `status=OTHER`; `sort=concept`; an unknown parameter; `q` of 101 characters | `400` for each | `QUERY_PARAM_INVALID` with `params.param`, `SORT_FIELD_INVALID` with `params.allowed` `["date","number"]` | api |
| TC-JRN-002-12 | No permission | User without `journal.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `journal.read` | api |
| TC-JRN-002-13 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B, also with `accountId` of A's account | Only B's entries, none for A's account | No id of A appears | api |
| TC-JRN-002-15 | A module's entry in the register | A bank deposit (UC-TRE-007) | `GET`; `type=IN` | The deposit's entry with `origin` `TREASURY`, `type` `IN`, `reference` the bank's reference and `document` `{ type: BANK_MOVEMENT, id, purpose: MAIN }`; a manual entry has `document` null | `type=TB` gives only transfers | api |
| TC-JRN-002-16 | The partner filters are checked (slice 12e) | none | `partnerKind=TERCERO` (not a kind); `partnerId` without `partnerKind`; `partnerId=x` with a kind; `partnerKind=CUSTOMER` | `400 QUERY_PARAM_INVALID` three times, then `200` | `params.param` is `partnerKind`, `partnerKind`, `partnerId` | api |
| TC-JRN-002-17 | The register by partner at volume (slice 12e) | The projected 12-month volume, one supplier of 100 on every twentieth manual entry | `partnerKind=SUPPLIER&partnerId=…` over the year, first page | Within the register's budget | The plan uses `journal_entry_partner_idx` (`JournalIndexPlanTest`, volume tag) | api |
| TC-JRN-002-18 | The register by partner (slice 12e) | `partners` deployed; an entry naming a supplier, one naming a customer, one with none | `partnerKind` and `partnerId` of the supplier; `partnerKind=CUSTOMER`; the customer kind with the supplier's id; no filter | The supplier's entry; the customer's; none; the three | | api |
| TC-JRN-002-14 | Filters and sort on screen | A voided entry of today and its reversal | Choose type "Reversión" ("Ajuste" until slice 12e stage 2), then an account, then click the Número header twice | Only reversals; the account narrows the list; the header reads ascending, then descending | Type, account and sort are in the URL | e2e |
| TC-JRN-002-19 | A token per field (V338, BR-JRN-024) | Entries with a reference, a cost centre, a business line, a project and a branch; one posted by a named user | `q` of the reference; an account code; an account name; a cost centre's name; a business line's code; a project's name; a branch's code; the author's name; `1,250.00` and `1250`; `15/03/2026`; two tokens together | `200` each | Each finds its entry; a line's description finds nothing; two tokens are ANDed; accents and case do not matter | api |
| TC-JRN-002-20 | The partner's name for who may read it (BR-JRN-017, BR-JRN-024) | `partners` deployed; an entry naming a supplier, one naming an employee | `q` of the supplier's name as a reader with `supplier.read`, then without; the employee's name with and without `employee.read` | `200` | The entry is found only by who may read the kind | api (in `partners`) |
| TC-JRN-002-21 | Limits and isolation of the search | Two tenants | 9 tokens; `%` and `_` in `q`; another tenant's account name or user name | `400 QUERY_PARAM_INVALID` for the first; `200` | `%` and `_` are text; another tenant's names find nothing | api |
| TC-JRN-002-22 | The wide search at volume | The projected volume of a busy tenant, one year | One rare token; 8 rare tokens | Each answers within `SEARCH_BUDGET_MS` | Recorded in `JournalIndexPlanTest` | api (volume) |
| TC-JRN-002-23 | "Consultar partidas" on screen | An entry with a known account | "Consultar partidas" on the entry screen; search the account's name | The register opens with the box focused and finds the entry | The search is in the URL | e2e |
