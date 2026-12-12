### UC-INT-009: List exchange rates

**Goal:** Anyone who works with a foreign-currency document sees the rates the company has stored, the newest first, and who recorded each.

**Description:** Slice 16a (designed and built 2026-12-11; the approved list `16-v231.md`, gap G-27; BR-INT-003). Returns the company's stored exchange rates (`exchange_rate`, owned by `ledger`, "Entities"), filtered by currency, source and a range of dates, the newest date first. The page "Tipo de cambio · Banguat" (`/contabilidad/tipos-de-cambio`, the rail's `fx-rates` in "Finanzas") shows the newest rate as a tile ("Último tipo de cambio", its date and source) and the table; "Registrar tipo de cambio" (UC-INT-010) for a holder of `exchange_rate.create`, and "Abrir fuente oficial", Banguat's page of the reference rate (`https://www.banguat.gob.gt/tipo_cambio`) in a new tab. Any signed-in user may read the rates (the approved list): a foreign-currency document's form needs the rate of its date whatever its author's profile (slices 16b and 16c).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Tipo de cambio · Banguat" |

**Preconditions:** A session (`@AuthenticatedOnly`); no permission.

**Postconditions (Success):** none; a read.

**Rules:** BR-INT-003

**Prototype:** V231 `VISTAS.tipoCambioBanguat` L15322 (the tiles and "Historial de tipos de cambio"). Deliberate differences: rows of "Prototype parity", "Tipo de Cambio · Banguat".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page; may pick a range of dates and a source |
| 2 | Web | Sends `GET /api/v1/exchange-rates` with the filters and page of the URL; for the tile, the same with `size=1` |
| 3 | System | Validates the parameters (E1); reads one page plus one row, ordered |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the tile and the table: Fecha, Q por US$1 (the rate with its six places, trailing zeros past the fifth left out), Fuente ("Banguat", "Manual"), Nota de la fuente, Registrado por (name, date and time); empty: "Aún no hay tipos de cambio registrados." (filtered: "Ningún tipo de cambio coincide con los filtros.") |

#### Error Flows

**E1: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a repeated one, `currency` other than `USD`, `source` other than `BANGUAT` or `MANUAL`, `from` or `to` not a date, or `from` after `to`: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

**E2: No session** (at Step 3) [api] `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `401` |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/exchange-rates`: synchronous, tag `INT` (the use case's prefix; served by `ledger`, as UC-INV-015 is by `purchasing`). **Offset pagination** (`page`, `size` up to 200, default 50). Filters: `currency` (`USD`), `source` (`BANGUAT`, `MANUAL`), `from`, `to` (ISO dates, inclusive). Sortable fields: `rateDate`; default `-rateDate`, then the id descending. A currency has one rate per date, so two rows tie only across currencies, and the company has one currency (c-102 a); the id still closes the order. Item: `{ id, version, currency, rateDate, rate, source, sourceNote, createdAt, createdBy, createdByName }`, `rate` a decimal string of six places (`"7.626350"`, `API_CONVENTIONS.md` section 3), `sourceNote` `null` when none. Index: `exchange_rate_date_uq (tenant_id, currency, rate_date)`: with `currency` it serves the filters and the order (backward); without it, the default page is a top-N sort of the company's rows, which number about 260 to 365 a year (0.7 ms at ten years, measured 2026-12-11, the migration's closing comment); no other index.

**Counts:** none (hasNext).

**Sample Response** `200`

```json
{ "items": [ { "id": "0193d0a1-0000-7000-8000-000000000001", "version": 1, "currency": "USD", "rateDate": "2026-12-11",
    "rate": "7.626350", "source": "BANGUAT", "sourceNote": null, "createdAt": "2026-12-11T15:02:11Z",
    "createdBy": "0193a5c2-7d10-7001-8a00-0000000000c1", "createdByName": "Contador demo" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-009-01 | The list, its filters, order and pages (BR-INT-003) | Four rates on four dates, two `MANUAL`, recorded out of date order | none; `source=MANUAL`; `from` and `to` around two of them; `sort=rateDate`; `size=1&page=2` | The newest date first, then by the filters; ascending with the sort; the second row on page 2 with `hasNext` | `rate` as a string of six places; `sourceNote` and `createdByName` | api |
| TC-INT-009-02 | Invalid parameters | none | `currency=EUR`; `source=WEB`; `from=2026-13-01`; `from` after `to`; `sort=rate`; `size=201`; `foo=1`; `from` twice | `400` each with its code and `param` | | api |
| TC-INT-009-03 | Any session reads; tenants | Rates in tenant A; a user of A with no permission; a user of B; no session | `GET` as each | `200` with A's rates; `200` empty for B; `401` | Nothing of A in B's answer | api |
| TC-INT-009-04 | The page on screen | The accountant; a rate the spec records (TC-INT-010-07) | Open "Tipo de cambio · Banguat" from the rail | The tile and the row with its date, rate and source | Not run (written for the orchestrator's e2e gate) | e2e |
