### UC-FIN-002: Journal book

**Goal:** The user reads every entry of a date range in order, with its lines.

**Description:** The entries from the oldest to the newest: by date and, inside a day, in the order they were posted, as in the prototype (`postings` L12103); each with its lines; voided entries and their reversals are both there (BR-FIN-001). A reversal comes after its original, on the original's date (or, for a manual entry's, on a later date chosen at its void, ADR-0021), whatever its number sorts as (user decision 2026-11-20, review P7). Pages follow a cursor.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Libro diario, or changes the range |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-001, BR-FIN-002, BR-APR-005

**Prototype:** `renderDI` L12239 with `journalRecords` L12238 (columns Fecha, Cuenta, Descripción, Concepto/Referencia, Débitos, Créditos; totals per folio and cumulative). Deliberate differences: pages by cursor instead of folios; the range is at most 366 days.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the journal book; the range is the current month |
| 2 | Web | Sends `GET /api/v1/reports/journal-book?from=2026-11-01&to=2026-11-30` |
| 3 | System | Reads one page of entries in date and posting order and their lines, and the totals of the whole range |
| 4 | System | Answers `200` with the page and `nextCursor` when more follow |
| 5 | Web | Shows each entry as a block (number, date, concept, reference, state) with its lines and a closing row "Sumas iguales" with the entry's `total` on both sides (as the prototype's "SUMAS IGUALES", L12256), and "Cargar más" while a next page exists. A reversal is named from `reversalOf` ("Reversión de" and the number in `reference`) |

#### Error Flows

**E1: Invalid range or cursor** [api] `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A date that does not parse, `from` after `to`, or a range over 366 days answers `400 QUERY_PARAM_INVALID`; a cursor this endpoint did not give, or gave for another range (for the general ledger: another account or range), answers `400 CURSOR_INVALID`; `size` outside 1 to 200 answers `400 PAGE_SIZE_INVALID` |

**E2: CSV too large** [api] `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, the range holds more than 50 000 lines: answers `422` with `params.max`; nothing is written |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv` answers every line of the range (one row per line, with its entry's number, date, concept, reference and state) and writes `report.export` |

#### API Endpoint

`GET /api/v1/reports/journal-book`: synchronous. Pagination mode **cursor** (`cursor`, `size`; default 50 entries, at most 200): the journal is an unbounded table (`db/CLAUDE.md`, "Queries"). A page also ends before the entry that would take it past 5 000 lines, so it may hold fewer entries than `size` and still have a next page. Parameters: `from`, `to` (dates, required, at most 366 days). Sort: date ascending, then the order entries were posted, fixed. The posting order is `journal_entry.posting_seq`, taken from one database sequence when the entry is inserted (one sequence for every company, where the plan of 2026-11-20 said one per company: only its order inside a company is used, no answer shows it, and a cursor names its entry by number, so the value tells a company nothing about another). When drafts exist (UC-APR) it must be taken when a draft is posted.

**Counts:** `totals` of the range: the whole months inside it from the stored balances (C-001), the days of a month cut by `from` or `to` summed from the entries (at most two partial months per request). No count of entries.

**Sample Response** `200`, shortened

```json
{
  "items": [
    { "id": "0193b2a4-5c00-7d20-8e02-000000000101", "number": "DI-2026-000001", "type": "DI", "date": "2026-11-12",
      "concept": "Pago en efectivo a proveedor local", "status": "POSTED", "reference": "FAC-4471", "reversalOf": null, "total": 12500,
      "lines": [
        { "lineNo": 1, "accountCode": "211010101", "accountName": "Proveedores Locales", "description": "Factura 4471", "debit": 12500, "credit": 0 },
        { "lineNo": 2, "accountCode": "111010101", "accountName": "Caja Tienda", "description": null, "debit": 0, "credit": 12500 }
      ] }
  ],
  "page": { "size": 50, "hasNext": false },
  "totals": { "debit": 12500, "credit": 12500 }
}
```

**Error codes:** `FIN_EXPORT_TOO_LARGE` (422), `QUERY_PARAM_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-002-01 | Journal book on screen | Entries this month, one voided, with a reference | Open the journal book | Entries oldest first, each with its lines and its sums | The voided entry and its reversal both show, the entry with its reference, the reversal after it; totals of the range | e2e |
| TC-FIN-002-02 | Order and lines | Entries on three dates, two on one date | `GET` the range | Date ascending, then posting order: a reversal after its original | Lines in `lineNo` order with account code and name; `totals`, also for a range cut inside a month; JSON unless `text/csv` is asked for, and then no audit event | api |
| TC-FIN-002-03 | Pages by cursor | Five entries | `size=2`, then each `nextCursor` | 2, 2, 1 entries | No entry repeated or skipped; `hasNext` false at the end; a cursor used with another range is `CURSOR_INVALID`; a page stops at its line limit (lowered for the test) | api |
| TC-FIN-002-04 | Invalid parameters | none | No `from`; range of 367 days; `cursor=abc`; `size=201` | `400` | `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID` | api |
| TC-FIN-002-05 | CSV | Entries with a concept that starts with `=` | `Accept: text/csv` | One row per line | The concept is prefixed with an apostrophe; `report.export` written | api |
| TC-FIN-002-06 | CSV too large | A range over the cap (the cap lowered for the test) | `Accept: text/csv` | `422 FIN_EXPORT_TOO_LARGE` | `params.max`; no audit event | api |
| TC-FIN-002-07 | No permission | User without `report.read` | `GET` | `403 AUTH_FORBIDDEN` | | api |
| TC-FIN-002-08 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B | Only B's entries | | api |
| TC-FIN-002-09 | Reference and reversal link | A manual entry with a reference; another voided | `GET` the range; then `Accept: text/csv` | `200` | The manual entry has its `reference` and no `reversalOf`; the reversal has `reversalOf` the voided entry's id and its number as `reference`; the CSV has a "Referencia" column after "Concepto" | api |
| TC-FIN-002-10 | Posting order inside a day | Three entries on one day, the second voided after the third was posted | `size=1` and each `nextCursor` | Four pages | The entries in the order they were posted, the reversal last; a cursor naming an entry the tenant does not have is `CURSOR_INVALID` | api |

---
