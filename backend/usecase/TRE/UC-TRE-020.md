### UC-TRE-020: List a statement's lines

**Goal:** The user sees the bank's lines of a statement, the pending ones to reconcile first.

**Description:** Returns the statement's lines, and with `carried=true` also the lines of the account's earlier statements still pending (they can be matched here, BR-TRE-011), in the order the bank listed them by default (date, then batch and position), with filters by status and text. Each line names its match.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a statement's page or one of its tabs |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-009, BR-APR-005

**Prototype:** the sketch's "BANCO · {fecha}" rows with an amount and "Referencia" (`reconciliation` L5338, L5343): designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/bank-statements/{id}/lines` with the tab's filters |
| 2 | System | Validates the parameters; reads the lines under RLS, ordered, one page plus one row |
| 3 | System | Answers `200` with the page and `total` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters or not found** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside its set, `carried` not `true` or `false`, `q` over 50 characters: `QUERY_PARAM_INVALID`; a `page` whose rows lie past the first 10 000: `QUERY_PARAM_INVALID` on `page`, as UC-TRE-016 (fix round of 10a, security review LOW-5); a sort outside the whitelist; `size` above 200. The statement unknown or another tenant's: `404` |

#### Alternative Flows

**A1: Filters** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `status` (repeatable: `PENDIENTE`, `CONCILIADA`, `DESCARTADA`; with none, the live ones), `q` (in the description and the reference, ignoring case and accents), `carried` (`true`: the earlier statements' pending lines first) |

#### API Endpoint

`GET /api/v1/bank-statements/{id}/lines`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `status`, `q`, `carried`. Sortable fields: `date`, `amount`; default `date` ascending, then batch, position and id. Served by `bank_statement_line_order_idx (tenant_id, statement_id, line_date, batch_no, position, id)` and, for the carried lines, `bank_statement_line_pending_idx (tenant_id, bank_account_id, line_date, id) WHERE status = 'PENDIENTE'`.

**Counts:** COUNT bounded by the statement (as UC-TRE-019); `total` present.

**Sample Response** `200`: `{ "items": [ <the line's shape> ], "page": { "size": 50, "hasNext": false, "total": 2 } }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-020-01 | Default order, tie and filters | Two batches, two lines of one date in each, one matched, one discarded; October closed with a pending line | none; `status=PENDIENTE`; `status=DESCARTADA`; `q=comision`; `carried=true`; `sort=-amount`; `size=1&page=3` | Date, batch, position, id; the matches of each; the carried October line first with `carried` | `match` set on the matched line; `total` counts the matches | api |
| TC-TRE-020-02 | Invalid parameters, isolation, permission | A statement of tenant A | `sort=description`; `status=OTRO`; `size=201`; `foo=1`; as B; as a user without `bank.read` | `400` each (`SORT_FIELD_INVALID` with `allowed` `["date","amount"]`); `404`; `403`; a `page` past the first 10 000 rows `400 QUERY_PARAM_INVALID` on `page` (fix round of 10a) | | api |
