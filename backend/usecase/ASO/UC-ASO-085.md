### UC-ASO-085: The Board report: tiles, alerts first, every loan with its route and signatures, the log

**Goal:** Give the Junta Directiva the association's whole position on one page, as data the browser prints.

**Description:** `GET /api/v1/association/board-report`. The permission is `association_report.read` (new: BR-ASO-031; held by `ASO_JUNTA`, `ASO_GERENCIA`, the three seat profiles, `CONTADOR`, `AUDITOR` and `ADMIN`, provisionally). **The server renders no PDF** (ADR-0024; the list's `format=pdf` is the browser's print): no parameter is accepted and any, `format` included, is refused. The report is the **association's own, for the whole company**, not `reporting`'s Board dashboard and not a per-user count. The answer is `{association, generatedOn, tiles, alerts, alertsTruncated, loans, log, logTruncated}`, **alerts before loans before the log**:
- `tiles`: `requests` (loans `EN_APROBACION`, `APROBADO`, `EN_LIBERACION` and `AUTORIZADO`), `pendingApprovals` (`credits`: loans `EN_APROBACION`; `releases`: loans `EN_LIBERACION`; `exceptions`: `PENDIENTE`; `lotCancellations`: open lots with a cancellation waiting; `total` their sum), `outstandingCapital` (the sum of the balances of the `VIGENTE` loans, cents) and `alerts` (the count).
- `alerts`: the log's **flagged rows of the last 30 days** (BR-ASO-032), newest first, at most 200 (`alertsTruncated`); each is a log row as UC-ASO-087 shows it. **An "alert" is the builder's reading** (the list defines none: reported); the tile counts them all.
- `loans`: every requested loan (any status but `COTIZACION` and `DESCARTADO`), newest folio first then id: `id`, `folio`, `loanNumber`, `memberId` (the member's id, to open their file; final pass 2026-12-22), `memberNumber`, `memberName`, `product`, `amount`, `status`, `route` (the stored `approval_route`, else the Gerencia's limit in force while the credit is `EN_APROBACION`, else null), `approvedAt` and `signatures` (`seat`, `signerId`, `signedAt`, in the order given).
- `log`: the newest 2 000 rows (`logTruncated`; UC-ASO-087 pages the whole).

Nothing is written. Text is in codes; the web translates.

| Field | Value |
|---|---|
| Primary Actor | A holder of `association_report.read` |
| Trigger | The "Junta Directiva" screen and its print |

**Preconditions:** Permission `association_report.read`; the company is an association.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-031, BR-ASO-032, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** each log row of the report gives `actor` `{ id, name }` beside `actorId` (which stays, as built: the web compares it with the session's user) and, beside `subjectId`, the `subjectNumber` of the loan, member or lot it names (null when it has none); the Board report's page shows both and no id.

**Prototype:** V338's Board report (`ASOC338` L41162-41168 checked 2026-12-20: `board()` only). **Deliberate:** data for the browser's print; "alert" is defined from the log's flag; the log is capped in the report.

**Counts:** the tiles are `COUNT`/`SUM` (justified: one grouped read of `association_loan` by its tenant and status, and one count each of pending exceptions, open lots and flagged rows of 30 days, on tenant-first tables of a few thousand rows at most; no counter is kept). The lists have no total.

**Implementation Status:** Backend built (T-ASOC S6 stage 2, 2026-12-20): controller, service, api tests `TC-ASO-085-*`. Web pending. UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): each log row gives `actor` `{ id, name }` and `subjectNumber` (the loan's folio, the member's, the lot's, the payment's or the saving's number; null for another kind of subject), shared with UC-ASO-087 through `AsoLogReader`. `actorId` stays beside `actor` until the Board's page adopts the name: the web compares it.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/board-report` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | Reads the tiles, the flagged rows, the loans with their signatures (one ordered read for all) and the newest log rows |
| 4 | System | Answers `200` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_report.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: A parameter** (at Step 2) [api] `QUERY_PARAM_INVALID` (BR-ASO-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` for any query parameter (`format=pdf` included: the server renders no PDF) |

#### Alternative Flows

**A1: An association with no activity** (at Step 3) (BR-ASO-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with zero tiles and empty lists |

**A2: Many rows** (at Step 3) (BR-ASO-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `alertsTruncated` or `logTruncated` is true and the list holds the newest rows; the alert tile is still the whole count |

#### API Endpoint

`GET /api/v1/association/board-report`: synchronous. No body, no `If-Match`, no `Idempotency-Key`. Not a paged list: the three lists are bounded as above, each with an explicit order (alerts and log: time then id, newest first; loans: folio then id, newest first; signatures: time then id). Answers `200`.

**Sample Response** `200` (invented data)

```json
{ "association": "Asociación demo", "generatedOn": "2026-12-20",
  "tiles": { "requests": 3, "pendingApprovals": { "credits": 1, "releases": 1, "exceptions": 1, "lotCancellations": 0, "total": 3 }, "outstandingCapital": 5400000, "alerts": 2 },
  "alerts": [ { "id": "0193d0a0-6d00-7a10-8c01-000000000901", "at": "2026-12-19T15:00:00Z", "actorId": "0193d0a0-6d00-7a10-8c01-000000000011", "seat": null,
                "event": "association_loan.reject", "subjectType": "ASSOCIATION_LOAN", "subjectId": "0193d0a0-5a00-7a10-8c01-000000000502", "flagged": true, "detail": { "folio": "SC-2026-000002" } } ],
  "alertsTruncated": false,
  "loans": [ { "id": "0193d0a0-5a00-7a10-8c01-000000000501", "folio": "SC-2026-000001", "loanNumber": "PR-2026-000001", "memberId": "0193d0a0-5a00-7a10-8c01-000000000301", "memberNumber": "ASO-2026-000001", "memberName": "Asociado demo 1",
               "product": "EXTRAFINANCIAMIENTO", "amount": 1200000, "status": "VIGENTE", "route": "GERENCIA", "approvedAt": "2026-11-01T15:00:00Z",
               "signatures": [ { "seat": "PRESIDENCIA", "signerId": "0193d0a0-5a00-7a10-8c01-000000000021", "signedAt": "2026-11-05T15:00:00Z" } ] } ],
  "log": [], "logTruncated": false }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-085-01 | The tiles | Loans in each status, a pending exception, an open lot with a cancellation waiting | `GET` | `200` | `requests`, each `pendingApprovals` count and its total, `outstandingCapital` (the `VIGENTE` loans' balances) and the alert count are the company's, not the reader's | api |
| TC-ASO-085-02 | Alerts first | Flagged and unflagged rows, one flagged 31 days ago | `GET` | `200` | The JSON keys come `tiles`, `alerts`, `loans`, `log`; `alerts` holds only the flagged rows of the last 30 days, newest first, and its count equals the tile | api |
| TC-ASO-085-03 | Every loan, its route and signatures | A loan `VIGENTE` with two signatures; a loan `EN_APROBACION` above and one below the limit; a quote and a dropped quote | `GET` | `200` | The quote and the dropped one are absent; the stored route, else the limit's for the open credit; the two signatures in the order given with their seats and signers; newest folio first | api |
| TC-ASO-085-04 | The log's cap | 2 001 rows written as the owner | `GET` | `200` | `log` holds 2 000 rows newest first and `logTruncated` is true | api |
| TC-ASO-085-05 | An empty association | Settings only | `GET` | `200` | Zero tiles, empty lists, no truncation | api |
| TC-ASO-085-06 | No PDF, no parameter | None | `?format=pdf`; `?foo=1` | `400` | `QUERY_PARAM_INVALID` with `params.param` | api |
| TC-ASO-085-07 | Permission, gate and tenant | A user with `association_member.read` only; a company without settings; two companies | `GET` as each | `403`; `409`; each sees its own | `AUTH_FORBIDDEN` with `params.permission` `association_report.read`; `ASO_NOT_ENABLED`; no row of the other company | api |
| TC-ASO-085-20 | The report on screen and in print | A company with loans and flagged rows | Open "Junta Directiva", print | Screen | Alerts first, then the loans with their signatures, then the log (`aso.board.spec.ts`; web pending) | e2e |
| TC-ASO-085-21 | A reader sees the report and changes nothing | The auditor | Open "Junta Directiva" | Screen | The tiles are shown and no action button is offered (`aso.board.spec.ts`; web pending) | e2e |

---
