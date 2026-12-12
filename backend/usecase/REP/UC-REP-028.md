### UC-REP-028: The flows behind a projected figure

**Goal:** The treasurer sees which documents and commitments make up a figure of the projection, to check it or move a date.

**Description:** BR-TRE-024 (slice 14g; split from UC-REP-027, one operation per use case). The flows UC-REP-027 places in one cell (a period, optionally a rubro, or `NONE` for "Sin clasificar", and a direction), in the same snapshot and by the same rules, by expected date, source, number and id, at most 500 (`truncated`). Each with its source, number, party, amount (before the scenario), due and expected dates, `movedVersion` (the moved date's version for a sale or an invoice, 0 when not moved, for "Mover fecha", UC-TRE-040; absent for the other sources) and `overdue`. Each is listed only with its source's read code (sales `sale.read`, invoices `supplier_invoice.read`, withholdings and payments to SAT `payment.read`, advances `advance.read`, commitments `cash_flow_plan.read`; BR-REP-008); `hidden` counts the others.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager (`cash_flow_plan.read`) |
| Trigger | Clicks a figure of the projection (UC-REP-027 A1) |

**Preconditions:** Permission `cash_flow_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-024, BR-REP-008

**Prototype:** V231 `flow113` L26999 (the drill-down of a cell).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks a figure of the chart or the table |
| 2 | Web | Sends `GET /api/v1/reports/cash-flow-projection/items?grain=WEEK&period=0&rubroId=<id>\|NONE&direction=ENTRADA` |
| 3 | System | Places the flows as UC-REP-027 does and keeps the cell's; lists those the session may read; answers `200` |

#### Alternative Flows

**A1: No rubro or direction**: every flow of the period.

#### Error Flows

**E1: Bad parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): an unknown or repeated parameter, `grain` outside its values, `period` missing or outside the grain's, `rubroId` neither a UUID nor `NONE`, `direction` outside its values.

#### API Endpoint

`GET /api/v1/reports/cash-flow-projection/items`: synchronous, no paging (at most 500, `truncated`).

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-028-01 | The flows behind a figure, gated | An open sale and an open invoice in one cell | As a person with `cash_flow_plan.read` and `sale.read` only | The sale listed, the invoice `hidden`; `rubroId=NONE` lists nothing when every flow is classified | | api |
| TC-REP-028-02 | Bad parameters | | `period=13`; `rubroId=x` | `400` each | | api |
| TC-REP-028-03 | On the page | The demo's treasurer | A figure of the table | Its flows listed, "Mover fecha" on a sale | | e2e |
