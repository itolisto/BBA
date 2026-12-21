### UC-ASO-062: List the lots of discounts for HR

**Goal:** Find the association's lots by month and status, newest first.

**Description:** Offset paging with a total. Filters `month` (`YYYY-MM`) and `status` (repeatable: `EMITIDO`, `ENVIADO`, `APLICADO`, `ANULADO`). Default sort: month descending, then number descending, then id; sortable by `month`, `number`, `status`, `rowCount`, `expectedTotal`, `createdAt`. Each row (`LotSummary`): `id`, `number`, `month`, `status`, `rowCount`, `expectedTotal`, `sentReference`, `sentAt`, `cancelPending` (a cancellation request waits), `appliedAt`, `createdAt`, `createdBy`, `version`. The frozen rows, the returns and the events are in UC-ASO-075.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_lot.read` |
| Trigger | Opening "Descuentos para RR. HH." |

**Preconditions:** Permission `association_lot.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-024, BR-ASO-025, BR-ASO-026, BR-ASO-027

**Prototype:** V338's association layer (`ASOC338` L41620-41700, the month's lot and its file; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the lot's rows are frozen, the file is the company's file store).

**Counts:** COUNT (justified: filtered by month and status on `association_lot` through its tenant-first list and status indexes; a company has twelve lots a year plus a few cancelled; `page.total`).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-062-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/deduction-lots?month=&status=&page=&size=&sort=` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the query |
| 3 | System | Reads the page ordered, with the total |
| 4 | System | Answers `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid query** (at Step 2) `SORT_FIELD_INVALID, QUERY_PARAM_INVALID, PAGE_SIZE_INVALID` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: an unknown sort field (`SORT_FIELD_INVALID`, `params.field`), a malformed `month` or an unknown `status` or parameter (`QUERY_PARAM_INVALID`, `params.param`), a size over 200 (`PAGE_SIZE_INVALID`) |

#### Alternative Flows

**A1: An empty book** (at Step 3) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with no items and `page.total` 0 |


#### API Endpoint

`GET /api/v1/association/deduction-lots?month=&status=&page=&size=&sort=`: offset pagination (`page`, `size` up to 200, 50 by default); filter whitelist `month`, `status` (repeatable); sort whitelist `month`, `number`, `status`, `rowCount`, `expectedTotal`, `createdAt`, default `-month,-number`, then the lot's id. No `Idempotency-Key`, no `If-Match`.

**Sample Response** `200`

```json
{ "items": [ { "id": "0193d0a0-6b00-7a10-8c01-000000000601", "number": "RH-2026-000001", "month": "2026-12", "status": "ENVIADO", "rowCount": 120,
      "expectedTotal": 52340000, "sentReference": "RRHH-2026-117", "sentAt": "2026-12-21T14:00:00Z", "cancelPending": false, "appliedAt": null,
      "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 2 } ],
  "page": { "number": 1, "size": 50, "total": 1, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `SORT_FIELD_INVALID` (400), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-062-01 | The default order | Lots of 2026-10 (`APLICADO`), 2026-11 (`APLICADO`), 2026-12-001 (`ANULADO`) and 2026-12-002 (`EMITIDO`) | `GET` | `200` | 2026-12-002, 2026-12-001, 2026-11, 2026-10; `page.total` 4; `cancelPending` true only for a lot with a request waiting; no rows, returns or events on a list row | api |
| TC-ASO-062-02 | Filters | The four lots | `?month=2026-12`; `?status=APLICADO&status=ANULADO`; both | `200` | Only matching lots; repeated values are OR; the two filters AND | api |
| TC-ASO-062-03 | Sort, ties, invalid values | Two lots of one status | `?sort=status`; `?sort=-expectedTotal`; `?sort=name`; `?status=OTRO`; `?month=2026-13`; `?foo=1`; `?size=201`; `?page=2&size=2` | `200`; `200`; `400`; `400`; `400`; `400`; `400`; `200` | Ties break by id; `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID`; `hasNext` true on page 1 of 2 | api |
| TC-ASO-062-04 | Permission, gate and tenant | Two companies; a user without `association_lot.read`; a company without settings | `GET` as each | `403`; `409`; no foreign rows | `AUTH_FORBIDDEN` with `params.permission` `association_lot.read`; `ASO_NOT_ENABLED`; another company's lots absent | api |
| TC-ASO-062-20 | The lots on screen | Lots in three states | Open "Descuentos para RR. HH.", filter by status | Screen | Newest month first; each filter narrows the list; a cancellation waiting is marked (`aso.lots.spec.ts`) | e2e |

---
