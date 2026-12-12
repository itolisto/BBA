### UC-AST-007: Generate a month's depreciation

**Goal:** The accountant posts the month's depreciation of the company's assets in one entry.

**Description:** For an open month not after the current one (Guatemala), the assets waiting for it (`ACTIVO`, first month at or before it, no live depreciation for it, quota above 0; "Entities") each get their quota (BR-AST-002) and the run posts one entry: origin `ASSETS`, type `DEP` (decision 3; numbered `DEP-YYYY-NNNNNN`, BR-NUM-001), document type `DEPRECIATION_RUN`, dated the month's last day, concept "Depreciación de activos fijos MM/YYYY", reference `YYYY-MM`; one debit per class expense account and one credit per class accumulated account, each per branch, cost centre and business line (BR-AST-009), debits first, each group in account and dimension order. Each asset's amount is kept in the run (`depreciation_line`), with the accounts and dimensions it posted to. An earlier open month with assets waiting is generated first (`AST_EARLIER_MONTH_WAITING`); a closed month is never generated, and its quota is lost (decision 7 of the 19 list, which slice 13's close confirms), so a later month goes ahead once it is closed. A later generation of the same month (its complement) posts only the assets still waiting: an asset completed or loaded since, or one whose run was voided.

| Field | Value |
|---|---|
| Primary Actor | Depreciation generator |
| Trigger | "Generar depreciación" on the screen "Depreciación", choosing the month |

**Preconditions:** Permission `depreciation.post`; the month's period open.

**Postconditions (Success):** A run `CONTABILIZADA` with its lines and its entry `POSTED`; the assets' accumulated depreciation and book value move; an `audit_event` `depreciation_run.create` (INFO) with the month, the asset count, the total and the entry's number.

**Rules:** BR-AST-002, BR-AST-009, BR-NUM-001, BR-JRN-010, BR-JRN-013

**Prototype:** `controlRunDepreciation` (V136 L3527, unreachable): one entry per asset on 6117/1290 for every asset at once; here one aggregated entry per run on each class's accounts.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Depreciación", picks a month (the oldest waiting month by default) and chooses "Generar depreciación" |
| 2 | Web | Sends `POST /api/v1/depreciation-runs` with `{ "year": 2026, "month": 6 }` and an `Idempotency-Key` |
| 3 | System | Checks the permission and the body; the month not after the current one |
| 4 | System | Takes the company's depreciation lock; checks the month's period open, holding it shared (`Postings.checkPeriod`), and that no earlier open month has assets waiting |
| 5 | System | Selects the assets waiting for the month with their class's accounts and quota, locking them `FOR NO KEY UPDATE` in id order |
| 6 | System | Posts the entry through `Postings.post` (the ledger checks the accounts, the dimensions and the lines, and numbers it `DEP-YYYY-NNNNNN`) |
| 7 | System | Inserts the run and one line per asset; writes `depreciation_run.create`; at commit the database checks the run against its entry |
| 8 | System | Answers `201` with the run, `ETag: "1"` |
| 9 | Web | "Depreciación generada: {n} activos, {total}." and the run on top of the list |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `depreciation.post` |

**E2: Invalid body or a month after the current one** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `year` missing or outside 2000..2999, `month` missing or outside 1..12, another field: `400` with each field's code; a month after the current one: `OUT_OF_RANGE` on `month` with `params.max` the current month (`YYYY-MM`) |

**E3: The month's period is closed or missing** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-JRN-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.year` and `params.month`; nothing is written Since slice 13b this document stays in its own month: a closed month still refuses it (strict `Postings.checkPeriod`, UC-JRN-001 A-late step 3). |

**E4: An earlier month waits** (at Step 4) `AST_EARLIER_MONTH_WAITING` (BR-AST-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An open month before it has assets waiting: `409` with the oldest one's `year` and `month` |
| 2 | Web | Offers that month |

**E5: Nothing waits** (at Step 5) `AST_NOTHING_TO_DEPRECIATE` (BR-AST-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No asset waits for the month (all have their live depreciation, or none is depreciable in it): `409` |

**E6: The ledger refuses the entry** (at Step 6) `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `VALIDATION_FAILED` (BR-JRN-011, BR-JRN-013, BR-JRN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A class account made inactive, an asset's branch, cost centre or business line made inactive, a dimension a class's expense account came to require that an asset lacks, or more than 500 lines: the ledger's code and params; nothing is written. The accountant corrects the asset or the account and generates again |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`: `400`; the same key with another body: `422`; while the first is running: `409` |

**E8: Waited too long for a lock** (at Steps 4 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close or another generation holds what it needs past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A replay** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key and body: the first answer again (`201`, the same run); nothing new is posted |

**A2: The month's complement** (at Step 5) (BR-AST-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month already has a live run: only the assets still waiting are posted, in a new run and entry |

**A3: The last quota** (at Step 5) (BR-AST-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An asset's quota is capped at what remains; once fully depreciated it waits for no later month and its `firstMonth` becomes `null` |

#### API Endpoint

`POST /api/v1/depreciation-runs`: synchronous. **`Idempotency-Key` required.**

**Sample Request**

```json
{ "year": 2026, "month": 6 }
```

**Sample Response** `201`, `ETag: "1"`

```json
{ "id": "0193f…", "year": 2026, "month": 6, "status": "CONTABILIZADA", "assetCount": 2, "total": 41663,
  "entry": { "id": "0193f…", "number": "DEP-2026-000001", "status": "POSTED", "reversalNumber": null },
  "createdAt": "2026-06-15T18:00:00Z", "createdBy": "…", "createdByName": "Contador Demo",
  "voidReason": null, "voidedAt": null, "voidedBy": null, "voidedByName": null, "version": 1 }
```

**Error codes:** `VALIDATION_FAILED` (400), `AST_EARLIER_MONTH_WAITING` (409), `AST_NOTHING_TO_DEPRECIATE` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-007-01 | A month's run | 2026 open, today 2026-06-15; a COMP asset of Q12,000.00 and a MOB asset of Q5,000.00 in Xela with a business line, both starting June; one starting July, one fully depreciated, one whose quota rounds to 0 | Generate June | `201`, `ETag: "1"`, 2 assets, total 41 663, entry `DEP-2026-000001` `POSTED` | The entry `ASSETS`/`DEP` dated 2026-06-30 with four lines: the two expense debits and the two accumulated credits, Xela's with its business line; one `audit_event`; the asset's page and the book (TC-AST-003-06, TC-AST-010-08) | api |
| TC-AST-007-02 | The complement (A2, E5) | June generated | Generate June again; load another asset; generate June | `409 AST_NOTHING_TO_DEPRECIATE`; `201` with one asset, entry `DEP-2026-000002` | | api |
| TC-AST-007-03 | The last quota (A3) | An asset of Q1,000.00 with Q990.00 depreciated through May | Generate June | `201` with total Q10.00 | Book value 0, `firstMonth` `null` | api |
| TC-AST-007-04 | Refusals (E1 to E4, E7, A1) | An asset starting May | July; June; June of 2025 (no period); May after closing it; as a user without the permission; `month` 13 with another field; a replay | `400 OUT_OF_RANGE` on `month`; `409 AST_EARLIER_MONTH_WAITING` with May; `409 JRN_PERIOD_MISSING`; `409 JRN_PERIOD_CLOSED`, after which June goes ahead; `403`; `400`; the same run | | api |
| TC-AST-007-05 | The database (the guards and the agreement) | June generated | As the owner role: the run voided by its generator; the run voided without its entry; its total changed; its entry voided alone; a line into it from a later transaction; its lines turned off while it lives; the asset's cost changed; the asset voided | Each refused by the database | The guards' messages | api |
| TC-AST-007-06 | The line guard (BR-AST-002, BR-AST-009, BR-AST-011) | April, May and June generated for one asset | As the owner role: May's lines turned off while June's live; then June and May voided, a May line off its quota, on another class's accounts, a line before its first month, a May line after a June one in one transaction; a valid May line alone | Each refused with its message; the valid line passes the guard | | api |
| TC-AST-007-07 | Generate on screen | The seeded assets waiting for January 2026 | "Depreciación", "Generar" on the oldest month, "Generar" in the confirmation | "Depreciación generada: 3 activos, Q…" | The run on the list with its entry, no "Anular" for the accountant; the month no longer waiting; the finance manager voids it afterwards | e2e |
| TC-AST-007-08 | One live line per asset and month (BR-AST-002) | An asset depreciated for June; a voided complement run, whose reversal no run names | As the owner role, rolled back: a second run of June and a line of the asset at its quota | Refused by `depreciation_line_live_uq` (the line guard passes it) | Two generations of one month at once: the depreciation's advisory lock serialises them, and the index refuses a second live line whatever writes it | api |
| TC-AST-007-09 | An asset's whole life sums to its base (BR-AST-002) | 2026 to 2029 open; an invoice laptop of Q1,000.01 IVA included completed from June 2026; an opening computer of Q1,000.01 with Q500.00 depreciated through December 2025 | Every month from January 2026 to December 2029 generated in order (a month with nothing waiting answers `AST_NOTHING_TO_DEPRECIATE`) | Each asset's live months are consecutive from its first month, each the quota but the last, which takes what remains | The months sum to the cost less the opening amount, in cents; accumulated equals the cost, book value 0, no first month | api |
