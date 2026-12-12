### UC-FIN-012: The cash movements behind a figure

**Goal:** The user opens a figure of the cash-flow statement and sees the entries that make it up.

**Description:** The entries of one month whose cash lines net to something and whose counterpart lines fall in one bucket of the statement: an activity, "Sin clasificar" or "Saldos de apertura", optionally one rubro and one direction. Each entry shows its date, number, concept, its cash amount and its counterpart lines with their rubro, and the amount it contributes to the figure. The totals are the figure itself.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks a figure of the statement; opens "Sin clasificar" from the map's warning |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-013, BR-FIN-014, BR-FIN-012, BR-TRE-017, BR-APR-005

**Prototype:** none: the prototype's statement shows no entries behind a figure.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks a figure |
| 2 | Web | Sends `GET /api/v1/reports/cash-flow/lines?year=2026&month=11&bucket=OPERACION&rubroId=...&direction=IN` |
| 3 | System | Finds the accounts of the bucket (and rubro) through the map, and the month's entries with cash whose lines on those accounts qualify |
| 4 | System | Answers a page of entries in date and posting order, with the figure's totals |
| 5 | Web | Shows them in a side panel, with a link to each entry |

#### Error Flows

**E1: Invalid parameters** [api] `QUERY_PARAM_INVALID` (BR-FIN-013): an unknown or repeated parameter, a missing `year`, `month` or `bucket`, a `bucket` outside `OPERACION`, `INVERSION`, `FINANCIAMIENTO`, `SIN_CLASIFICAR`, `SALDOS_APERTURA`, a `rubroId` that is not a UUID or is given with `SIN_CLASIFICAR` or `SALDOS_APERTURA`, a `direction` outside `IN`, `OUT`; a `size` over 200 answers `PAGE_SIZE_INVALID`; a cursor not from this query `CURSOR_INVALID`.

**E2: Too large for a CSV** `FIN_EXPORT_TOO_LARGE` (422) with `params.max` (50 000 lines): as the books.

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per counterpart line of every entry (`Fecha, Partida, Concepto, Monto de caja, Código, Cuenta, Rubro, Entrada, Salida`); writes `report.export`.

#### API Endpoint

`GET /api/v1/reports/cash-flow/lines`: synchronous. **Pagination: cursor**, default `size` 50, at most 200; sorted by entry date, posting order and entry id (a fixed order, no sort parameter). Filters: `bucket` (required), `rubroId`, `direction` (`IN` an inflow, `OUT` an outflow). Parameters `year` and `month` required.

**Counts:** none (`hasNext`); the totals are the figure's own aggregate.

**Sample Response** `200`

```json
{
  "year": 2026, "month": 11, "bucket": "OPERACION", "rubroId": null, "direction": null,
  "totals": { "entries": 1, "inflow": 100000, "outflow": 0, "net": 100000 },
  "items": [
    { "entryId": "0193a5c2-7d10-7001-8a00-0000000e0001", "number": "IN-2026-000012", "type": "IN", "date": "2026-11-03",
      "concept": "Cobro de factura", "status": "POSTED", "cashAmount": 100000, "amount": 100000,
      "counterparts": [ { "lineNo": 2, "accountId": "0193a5c2-7d10-7001-8a00-0000000a0201", "code": "112010107",
                          "name": "Clientes locales (provisional)", "rubro": { "id": "0193a5c2-7d10-7001-8a00-0000000c0011",
                          "code": "COBROS", "name": "Cobros previstos" }, "inflow": 100000, "outflow": 0, "inBucket": true } ] }
  ],
  "page": { "size": 50, "hasNext": false, "nextCursor": null }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `CURSOR_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-012-01 | The entries behind a figure | A month with receipts and payments under two rubros | A rubro of an activity, then `direction` | The entries with a counterpart line of that rubro; each counterpart's `inBucket` | `totals` equal the statement's figure for the rubro and direction to the cent | api |
| TC-FIN-012-02 | The opening bucket | An AP entry and its later void | `bucket=SALDOS_APERTURA` | Both entries, each in its own month | The reversal follows its original | api |
| TC-FIN-012-03 | Sin clasificar | One counterpart with no rubro | `bucket=SIN_CLASIFICAR` | The entry, its unmapped line `inBucket`, its rubro null | The statement's `unclassified` | api |
| TC-FIN-012-04 | Pages and order | More entries than a page, two on one date | `size=2` and the cursor | Date, posting order; no entry repeated or skipped | A cursor of another query: `CURSOR_INVALID`; the default order has a tie | api |
| TC-FIN-012-05 | Invalid parameters | none | A bucket `OTRO`; `rubroId` with `SIN_CLASIFICAR`; `direction=X`; `size=500`; a month 0 | `QUERY_PARAM_INVALID`; `PAGE_SIZE_INVALID` | | api |
| TC-FIN-012-06 | CSV and its size | Entries in the month | `Accept: text/csv`; a limit forced low | The rows of A1; `FIN_EXPORT_TOO_LARGE` | `report.export` written | api |
| TC-FIN-012-07 | Permission and tenant | Tenant B has cash | No `report.read`; B's session | `403`; B's entries only | | api |

---
