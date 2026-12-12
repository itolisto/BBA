### UC-SAL-020: List quotes

**Goal:** A reader finds the company's quotes by state, customer, date or text.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030). The quotes of the company, paged, each with its state as read on today's date in Guatemala: `ABIERTA`, `VENCIDA` (open, not converted, `validUntil` before today), `CONVERTIDA` (a live sale names it, BR-SAL-031) or `ANULADA`. The items carry the quote's shape (UC-SAL-021) without `lines` and `sales`.

| Field | Value |
|---|---|
| Primary Actor | Reader (any holder of `sale.read`) |
| Trigger | Opens "Cotizaciones" (`/ventas/cotizaciones`) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-030, BR-SAL-031, BR-APR-005

**Prototype:** `VISTAS.cotizaciones` V136 L3080 (parity table "Cotizaciones").

**Counts:** none: the list answers `hasNext`, no total (a derived state is not a fixed dimension).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/quotes` with the filters in the URL |
| 2 | System | Validates the query (E2); reads the page of the tenant's quotes, the state derived in SQL from the stored status, the live sale (`sale_quote_live_key`) and `valid_until` against today |
| 3 | System | Answers `200` with `items` and `page` (`size`, `hasNext`) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read` |

**E2: A bad sort or filter** (at Step 2) [api] `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sort outside the whitelist: `400 SORT_FIELD_INVALID`. A state outside the four, a malformed id or date, `from` after `to`, a `q` over 50 characters or with a control character: `400 QUERY_PARAM_INVALID` with `params.param` |

#### Alternative Flows

**A1: By state** (at Step 2) (BR-SAL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` may repeat; the quotes whose state as read is one of them. `VENCIDA` has no index of its own: the tenant's quotes are read in `quote_date_idx` order and the state computed per row (a company's quotes are a few thousand a year). Not measured: no plan of this list or of the `VENCIDA` filter was taken at volume with slice 15a; to be measured before the volume grows. The sort by `total` has no index either (unlike `sale_total_idx`): a sort of the tenant's quotes, left unindexed at a quote's volume (db-reviewer, 2026-12-07, WARN); an index `(tenant_id, total, id)` is the remedy if a plan needs it |

**A2: By text** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `q` matches part of the `COT` number, or of the prospect's name ignoring case and accents, or the prospect's NIT when the text normalises to one. A customer's quotes are found by `customerId` (the picker), not by its name |

#### API Endpoint

`GET /api/v1/quotes`: synchronous. `@RequiresPermission("sale.read")`. Offset paging (`page`, `size` up to 200, default 50). Filters: `status` (`ABIERTA`, `VENCIDA`, `CONVERTIDA`, `ANULADA`, repeatable), `customerId`, `from` and `to` (the quote date, inclusive), `q`. Sort whitelist `quoteDate`, `number`, `total`; **default `-quoteDate`**, then the number and the id in the same direction.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "number": "COT-2026-000002", "status": "ABIERTA", "quoteDate": "2026-12-07", "validityDays": 15, "validUntil": "2026-12-22", "customer": null, "prospect": { "name": "Constructora Peñón", "nit": "4455667", "contact": "Ana, 5555-1234" }, "total": 609000, "sale": null, "version": 1 } ], "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `SORT_FIELD_INVALID` (400), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-020-01 | Default order and the states | A quote 20 days old (`VENCIDA`), two open today, one cancelled, one converted | `GET /quotes`; `status=VENCIDA`; `status=CONVERTIDA`; `status=ANULADA&status=VENCIDA`; `sort=number&size=2` | `200` each | Newest date first, then the number descending (a tie on the date); the states as read; no `lines`; each filter keeps its quotes; `hasNext` true on a page of 2 | api |
| TC-SAL-020-02 | Filters and refusals (E2, A2) | Quotes of two customers and a prospect "Constructora Peñón" | `customerId`; `q=penon`; `q=445566`; `q=-000001`; `to` yesterday; `sort=customer`; `status=CERRADA`; `from=2026-13-01` | The matching quotes; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` twice | Accents and case ignored | api |
| TC-SAL-020-03 | The list on screen | Quotes in each state (the spec creates them) | Opens "Cotizaciones", picks the chip "Vencidas" | The table with number, date, party, total, valid until and state | The chip in the URL | e2e |
