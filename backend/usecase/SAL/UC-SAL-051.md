### UC-SAL-051: List the store-credit batches

**Goal:** Whoever prepares or audits the store credit sees every monthly batch sent to RR.HH. with its state, its totals and, once applied, what was received.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-048). The batches of the company, one per month at most (`store_credit_batch.month`), `EMITIDA` until its return is applied and `APLICADA` after. A batch's page, with the associates, the return and the receipts, is UC-SAL-052. Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | Opens the tab "Condensado para RR. HH." (the last batches below the month's tiles) or a link to a batch |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-048, BR-APR-005

**Prototype:** V270 has no list of batches: its `localStorage` keeps the month's export and its return (L29113-29116); a company's history is ours. Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit-batches` with the filters, sort and page |
| 2 | System | Validates the parameters (E2) |
| 3 | System | In one read-only transaction reads the page, with each batch's stored `total`, `lineCount` and `associateCount`, who emitted it and when and, once applied, who applied it, when and `received` (the reference, pay date and bank account are UC-SAL-052's) |
| 4 | System | Answers `200` with `items` and `page` |
| 5 | Web | The table (Mes, Estado, Asociados, Instalaciones, Total, Emitida por, Aplicada por, Recibido), each row a link to UC-SAL-052 |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`: an unknown `status`, an unknown or repeated list parameter: `400` with `params.param`; an unknown sort field `400 SORT_FIELD_INVALID`; `size` above 200 `400 PAGE_SIZE_INVALID`.

#### API Endpoint

`GET /api/v1/store-credit-batches`: synchronous, read-only. **Offset pagination** (`size` up to 200). Filters: `status` (repeatable: `EMITIDA`, `APLICADA`). Sortable: `month`, `total`; default `-month` (the latest month first; the month is unique, so no tie). **Counts:** none: `page` is `{ size, hasNext }` (a company has at most twelve batches a year). Volume plan: the page is read through `store_credit_batch`'s unique key on `(tenant_id, month)`; the totals are stored on the batch, so no line is read. No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200` (an item; the user fields are ids, the web shows their names)

```json
{ "items": [ { "id": "0193…", "month": "2027-01", "status": "APLICADA", "total": 183334, "lineCount": 2, "associateCount": 1,
               "emittedBy": "0193…", "emittedAt": "2027-02-01T15:00:00Z",
               "appliedBy": "0193…", "appliedAt": "2027-02-05T16:20:00Z", "received": 183334, "version": 3 } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-051-01 | The list, its default order and the status filter | Two applied batches of consecutive months | `GET` the list; with `status=EMITIDA` and `status=APLICADA` | `200` | The newest month first; the filters answer what they say | api |
| TC-SAL-051-02 | An invalid sort, status or page size; the permission; the list of another company (TC-SAL-051-03) | A batch emitted | `sort=received`; `status=X`; `size=201`; a user without `store_credit.read` | `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `400 PAGE_SIZE_INVALID`; `403 AUTH_FORBIDDEN` | `sort=total` answers `200` | api |

The other api test cases designed for this use case (the page's links, a filter by month, the page links) are the backlog item "A2 api test cases designed and not built".

---
