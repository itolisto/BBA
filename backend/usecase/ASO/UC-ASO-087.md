### UC-ASO-087: The association's log, by subject, flagged rows marked

**Goal:** Read the association's append-only log ("bitácora") by the thing it is about.

**Description:** `GET /api/v1/association/log`. The permission is `association_report.read`. A paged list, newest first. **Filters (a whitelist):** `subjectType` (one code, `^[A-Z_]{2,40}$`: `ASSOCIATION_LOAN`, `ASSOCIATION_LOT`, `ASSOCIATION_MEMBER`, `ASSOCIATION_PAYMENT`, `ASSOCIATION_SAVING`, `ASSOCIATION_RATE`, `ASSOCIATION_SETTINGS`, ...), `subjectId` (a UUID) and `flagged` (`true` or `false`). **Sort:** `at`, the only sortable field (the table's one index is `(tenant_id, at DESC, id DESC)`); default `-at`, then the row's id in the same direction. **Pagination:** offset (`page`, `size` up to 200, 50 by default) with **`hasNext` and no total** (the log only grows). Each row (`LogRow`): `id`, `at`, `actorId`, `seat`, `event`, `subjectType`, `subjectId`, `flagged` and `detail` (codes, numbers and dates, never text meant for a person and never a whole account number: BR-ASO-032, BR-ASO-004). **The subject filters are not indexed** (an unindexed filter over the tenant-first index: the log of a company holds tens of thousands of rows at most, so a filtered page scans the tenant's range; a new index would be a migration and is not justified yet). The log is **append-only for every role** (BR-ASO-032): the table's trigger refuses an update, a delete and a truncate even to its owner, and the application role has no grant to; this use case only reads. Nothing is written.

| Field | Value |
|---|---|
| Primary Actor | A holder of `association_report.read` |
| Trigger | The log tab of "Junta Directiva" |

**Preconditions:** Permission `association_report.read`; the company is an association.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-032, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** each `LogRow` gives `actor` `{ id, name }` beside `actorId` (which stays, as built: the web compares it with the session's user) and `subjectNumber` beside `subjectId` (null when the subject has none); the filter by subject keeps taking the id.

**Prototype:** V338's "bitácora" (`ASOC338` L41159-41161 `logtable()` and L41168 "Bitácora completa", checked 2026-12-20). **Deliberate:** a paged API instead of V338's whole array, flagged rows marked, no free-text search.

**Counts:** none (hasNext): the log has no counter and a total would scan the tenant's range on every page.

**Implementation Status:** Backend built (T-ASOC S6 stage 2, 2026-12-20): controller, service, api tests `TC-ASO-087-*`; the owner-role append-only test is `TC-ASO-049-11` (`AssociationReleaseDatabaseTest`). Web pending. S6 also sets the flag on the Board rate agreement's row (`association_rate.create`), which BR-ASO-032 lists and S1's service did not. UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): each log row gives `actor` `{ id, name }` and `subjectNumber` (the loan's folio, the member's, the lot's, the payment's or the saving's number; null for another kind of subject); `actorId` stays beside `actor` until the log's page adopts the name (the web compares it with the session's user); TC-ASO-087-07.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/log?subjectType=&subjectId=&flagged=&page=&size=&sort=` |
| 2 | System | System runs the checks of "Every authenticated request" and reads the list parameters |
| 3 | System | Reads `size + 1` rows by `at` then id |
| 4 | System | Answers `200` with the rows and `page.hasNext` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_report.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: A bad list parameter** (at Step 2) [api] `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID` (BR-ASO-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a sort field other than `at` (`SORT_FIELD_INVALID`, `params.field`); a malformed or repeated filter, a `subjectId` that is no UUID, a `flagged` that is not `true` or `false`, an unknown parameter (`QUERY_PARAM_INVALID`, `params.param`); a size over 200 (`PAGE_SIZE_INVALID`) |

#### Alternative Flows

**A1: A subject with no rows** (at Step 3) (BR-ASO-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with no items |

**A2: An attempt to change the log** (not a request of this endpoint) [api] (BR-ASO-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Database | An `UPDATE`, `DELETE` or `TRUNCATE` of a row of the log is refused whoever runs it, the owner role included (`TC-ASO-049-11`) |

#### API Endpoint

`GET /api/v1/association/log?subjectType=&subjectId=&flagged=&page=&size=&sort=`: synchronous. Offset pagination (`page`, `size` up to 200, 50 by default), `hasNext` and no `total`; filter whitelist `subjectType`, `subjectId`, `flagged`; sort whitelist `at`, default `-at`, then the id in the same direction. No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200` (invented data)

```json
{ "items": [ { "id": "0193d0a0-6d00-7a10-8c01-000000000901", "at": "2026-12-19T15:00:00Z", "actorId": "0193d0a0-6d00-7a10-8c01-000000000011", "seat": null,
               "event": "association_loan.reject", "subjectType": "ASSOCIATION_LOAN", "subjectId": "0193d0a0-5a00-7a10-8c01-000000000502", "flagged": true, "detail": { "folio": "SC-2026-000002" } } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `SORT_FIELD_INVALID` (400), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-087-01 | The log by subject | Rows of two loans and a lot | `GET ?subjectType=ASSOCIATION_LOAN&subjectId=` | `200` | Only that loan's rows, each with its event, actor, `detail` and `flagged` | api |
| TC-ASO-087-02 | Flagged rows | Flagged and unflagged rows | `GET ?flagged=true`; `?flagged=false` | `200` | Only the flagged rows; only the others; a Board rate agreement's row is flagged | api |
| TC-ASO-087-03 | Default order, a tie and paging | Three rows with the same `at` (written as the owner) and more rows than a page | `GET`; `?sort=at`; `?size=2&page=2` | `200` | Newest first then id descending; oldest first then id ascending; no row repeated or skipped across pages; `hasNext` and no `total` | api |
| TC-ASO-087-04 | Invalid values | None | `?sort=event`; `?flagged=maybe`; `?subjectId=x`; `?subjectType=loan`; `?foo=1`; `?size=201` | `400` | `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID` | api |
| TC-ASO-087-05 | Permission, gate and tenant | A user with `association_lot.read` only; a company without settings; two companies | `GET` as each | `403`; `409`; each sees its own | `AUTH_FORBIDDEN` with `params.permission` `association_report.read`; `ASO_NOT_ENABLED`; no row of the other company | api |
| TC-ASO-087-06 | Every association write adds one row | One write of each kind the services make (member, saving, loan, payment, rate, limit) | `GET` | `200` | Each write left its one row with its event code | api |
| TC-ASO-087-07 | Each row names its actor and numbers its subject (UX-6, BR-AUD-005) | A payment recorded on a loan and a savings movement | `GET` | `200`; `actor` `{ id, name }` whenever `actorId` is set, `null` otherwise; a loan row's `subjectNumber` starts `SC-`, a saving's `AH-` | A subject of another kind has `subjectNumber` `null` | api |
| TC-ASO-087-08 | An actor of another company is never named (BR-AUD-005) | A row whose `actor` is a user of another company | `GET` | `200`; `actor.id` is the id, `actor.name` is `null` | Nothing of the other company shows | api |
| TC-ASO-087-10 | Append-only for every role | A row in the log | `UPDATE`, `DELETE` and `TRUNCATE` as the owner and as the application role | Refused | `TC-ASO-049-11` (owner: "never changed or removed"; application: no privilege) | db |
| TC-ASO-087-20 | The log on screen | Flagged rows | Open the log tab, filter by subject and flagged | Screen | The rows with flagged ones marked (`aso.board.spec.ts`; web pending) | e2e |

---
