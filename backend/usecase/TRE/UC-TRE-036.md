### UC-TRE-036: List commitments

**Goal:** The treasurer sees the planned, fulfilled and cancelled commitments of cash flow.

**Description:** The company's commitments, filtered by `status`, `direction`, `rubroId` and a range of expected dates (`from`, `to`), sorted by expected date then id (`expectedDate` by default, or `-expectedDate`), offset pages with `hasNext`. Each with its changes.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.read`) |
| Trigger | Opens "Compromisos" in "Flujo de caja histórico y proyectado" |

**Preconditions:** Permission `cash_flow_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-021, BR-APR-005

**Prototype:** V231 `commitments111` L26923 (the planned items, projection only).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the commitments, filters |
| 2 | Web | Sends `GET /api/v1/cash-flow/commitments?status=PLANIFICADO&from=2026-12-01&to=2027-03-31&page=1&size=50` |
| 3 | System | Reads the page and its changes (one statement for the page's changes) |
| 4 | System | Answers `200` with `items` and `page.hasNext` |

#### Error Flows

**E1: Bad parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): an unknown parameter, a `status` or `direction` outside its values, `rubroId` not a UUID, a date not `YYYY-MM-DD`, `from` after `to`; `params.param` names it. A bad `sort` answers `SORT_FIELD_INVALID`, a bad `size` `PAGE_SIZE_INVALID`.

#### API Endpoint

`GET /api/v1/cash-flow/commitments`: synchronous, offset paged (`page`, `size` up to 200, default 50; `page.hasNext`, no total). Filters `status`, `direction`, `rubroId`, `from`, `to` (inclusive, on `expectedDate`). Sort `expectedDate` (default) or `-expectedDate`, then `id`. No `If-Match`.

**Counts:** none (`hasNext`, the page read one row beyond its size).

**Sample Response** `200`

```json
{
  "items": [
    { "id": "0193a5c2-7d10-7001-8a00-0000000d0001", "version": 2, "direction": "SALIDA",
      "rubro": { "id": "0193a5c2-7d10-7001-8a00-0000000c0007", "code": "NOMINA", "name": "Salarios y prestaciones", "activity": "OPERACION", "active": true },
      "description": "Aguinaldo diciembre", "counterparty": null, "amount": 4500000, "expectedDate": "2026-12-15", "status": "PLANIFICADO",
      "document": null, "cancelReason": null, "closedAt": null, "closedBy": null,
      "changes": [ { "version": 2, "oldAmount": 4000000, "newAmount": 4500000, "oldDate": "2026-12-15", "newDate": "2026-12-15",
        "reason": "Incluye bono", "changedAt": "2026-12-11T16:00:00Z", "changedBy": "0193a5c2-7d10-7001-8a00-000000000101" } ],
      "createdAt": "2026-12-11T15:00:00Z", "createdBy": "0193a5c2-7d10-7001-8a00-000000000101", "updatedAt": "2026-12-11T16:00:00Z",
      "updatedBy": "0193a5c2-7d10-7001-8a00-000000000101" }
  ],
  "page": { "size": 50, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-036-01 | The list, its filters and order | Three commitments, one cancelled, two on the same date | `GET`; `?status=PLANIFICADO`; `?direction=ENTRADA`; `?rubroId=`; `?from=&to=`; `?sort=-expectedDate` | Each filter keeps its rows; the tie by id | `hasNext` at `size=1`; a commitment's `changes` | api |
| TC-TRE-036-02 | Bad parameters | | `?status=X`, `?from=2026-13-01`, `?from` after `to`, `?q=a`, `?sort=amount` | `400 QUERY_PARAM_INVALID` naming each; `SORT_FIELD_INVALID` | | api |
| TC-TRE-036-03 | Permission, tenant | Tenant B's commitment | No `cash_flow_plan.read`; A's session | `403`; B's never listed | | api |
