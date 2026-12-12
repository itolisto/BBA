### UC-REP-013: Change a draft's lines

**Goal:** The draft's creator writes the year's figures, account by account and month by month.

**Description:** `PUT …/lines` replaces the draft's whole set of lines, so the grid is saved at once. A line sent with its annual amount only gets twelve equal parts (BR-REP-014). A line on an account not in the draft before (a new line) is checked: a posting account, budgetable, active, of families 4, 5 or 6; a line the draft already had keeps its account whatever its state since (a copy keeps its lines). In a modification, every month whose period is closed keeps the amount in force (BR-REP-018). A draft no longer wanted is discarded (UC-REP-023); a draft of a past year can only be discarded.

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (the draft's creator) |
| Trigger | "Guardar" on the version's grid |

**Preconditions:** Permission `budget.prepare`; the version is `BORRADOR` and the caller created it.

**Postconditions (Success):** The draft's lines are the set sent; `version` one higher; an `audit_event` `budget_version.update` with the counts of lines added, changed and removed.

**Rules:** BR-REP-014, BR-REP-015, BR-REP-016, BR-REP-018, BR-COA-004, BR-APR-005

**Prototype:** V231's "Cuenta presupuestable" and "Presupuesto anual" on the account card, saved there with no check (`a44SaveAccount` L20298); the form "Nueva línea presupuestaria" (`budgetAdd` L10675) not live (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Adds accounts ("Agregar cuenta", the picker filtered to the allowed accounts), types annual amounts, spreads them ("Repartir en partes iguales") or types months, clicks "Guardar" |
| 2 | Web | Sends `PUT /api/v1/budget-versions/{id}/lines` with `If-Match` and `{ lines: [{ accountId, annual, months? }] }` |
| 3 | System | Validates the body: each `accountId` once, `annual` an integer above 0, `months` absent or twelve integers of 0 or more |
| 4 | System | Locks the version `FOR NO KEY UPDATE` where the id and the version match; checks it is `BORRADOR`, the caller is its creator, and its year the current or the next one |
| 5 | System | Fills the months of a line sent without them (January to November the floor of annual ÷ 12, December the rest); checks each line's months add up to its annual; checks each new line's account (`ledger.api.Accounts`); for a modification, reads the year's closed periods and the version in force's lines and checks each closed month |
| 6 | System | In one transaction: deletes the lines not sent, updates the changed ones, inserts the new ones; raises the version; inserts the `audit_event` |
| 7 | System | Answers `200` with the version (UC-REP-011's shape) and its new `ETag` |
| 8 | Web | Shows "Se guardó el presupuesto." |

#### Error Flows

**E1: Not the creator** (at Step 4) `REP_BUDGET_NOT_DRAFT_CREATOR` (BR-REP-016): `403`; nothing changes. Without `budget.prepare`: `403 AUTH_FORBIDDEN`.

**E2: Not a draft** (at Step 4) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: A past year's draft** (at Step 4) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`; the draft can only be discarded (UC-REP-023).

**E4: An account the budget may not carry** (at Step 5) `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` (BR-REP-014, BR-COA-004): a new line's account is a grouping account (`NOT_POSTING`), not budgetable (`NOT_BUDGETABLE`), inactive (`INACTIVE`) or outside families 4, 5 and 6 (`FAMILY`): `422` with `params.accountId` and `params.reason`, the first such line in the body's order. An `accountId` of no account of the company: `400 VALIDATION_FAILED` with `lines[n].accountId` `REFERENCE_NOT_FOUND`.

**E5: The months do not add up** (at Step 5) `REP_BUDGET_MONTHS_MISMATCH` (BR-REP-014): `422` with `params.accountId`, `params.annual` and `params.sum` (cents), the first such line.

**E6: Invalid amounts** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-014): an annual of 0 or less, a month below 0, `months` not of twelve, an account twice: `400` with the field codes (`lines[n].annual` `OUT_OF_RANGE`, `lines[n].months` `INVALID_FORMAT` (not twelve) or `lines[n].months[m]` `OUT_OF_RANGE`, `lines[n].accountId` `NOT_UNIQUE`); more than 1 000 lines, `lines` `OUT_OF_RANGE`.

**E7: A closed month changed** (at Step 5) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): in a modification, a line's month whose period is closed differs from the amount in force (0 for an account the version in force does not carry), or a line removed carried a month above 0 there: `422` with `params.accountId` and `params.month`, the first such month.

**E8: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412` with `params.current`; `428`; `404`.

#### Alternative Flows

**A1: Equal parts** (at Step 5): a line sent with `annual` 1 200 001 cents and no `months` stores eleven months of 100 000 and December 100 001. The web's "Repartir en partes iguales" sends no `months` for that line.

**A2: An empty set** (at Step 6): `lines: []` removes every line; the draft cannot be submitted until it has one (UC-REP-014 E5).

#### API Endpoint

`PUT /api/v1/budget-versions/{id}/lines`: synchronous. **`If-Match` required**; no `Idempotency-Key` (a replacement: repeating it gives the same set). Body `{ "lines": [ { "accountId": "0193…", "annual": 12000000 }, { "accountId": "0193…", "annual": 600000, "months": [50000, …] } ] }`, at most 1 000 lines. `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_NOT_DRAFT_CREATOR` (403), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` (422), `REP_BUDGET_MONTHS_MISMATCH` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-013-01 | The months' sum refused on screen | `contador@`'s draft of the next year with one line | Types a month so the twelve no longer add up to the annual; "Guardar" | The grid marks the line and says the months sum Q… against the annual Q…; nothing is saved | The draft is discarded in `finally` | e2e |
| TC-REP-013-02 | Save the whole set | A draft with lines on A and B | `PUT` with B changed, C new (annual only), A left out | `200` | A gone, B changed, C with equal parts and December the rest; `version` +1; `audit_event` `budget_version.update` with 1 added, 1 changed, 1 removed | api |
| TC-REP-013-03 | Accounts refused | Accounts: a group, a posting account not budgetable, an inactive one, a budgetable asset account | A new line on each | `422 REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` with `NOT_POSTING`, `NOT_BUDGETABLE`, `INACTIVE`, `FAMILY` | A copied line on an account made inactive since saves (BR-REP-014) | api |
| TC-REP-013-04 | Amounts | | Months adding to annual − 1; annual 0; a month −1; eleven months; an account twice | `422 REP_BUDGET_MONTHS_MISMATCH` with `annual`, `sum`; `400 VALIDATION_FAILED` ×4 with their field codes | | api |
| TC-REP-013-05 | Who changes, and when | A draft of U; a version in approval; a draft of a past year (created by a fixture) | `PUT` as V (`budget.prepare`); on the version in approval; on the past draft | `403 REP_BUDGET_NOT_DRAFT_CREATOR`; `409 REP_BUDGET_STATUS_INVALID`; `422 REP_BUDGET_YEAR_INVALID` | | api |
| TC-REP-013-06 | Closed months kept (BR-REP-018) | Version 1 in force; January and February closed; a modification | `PUT` changing B's March; changing B's February; adding D with 100 in January; removing E that carries January | `200`; `422 REP_BUDGET_PAST_MONTH_CHANGED` `month` 2; `month` 1; `month` 1 | | api |
| TC-REP-013-08 | Concurrency and tenant | | A stale `If-Match`; none; another company's id | `412`; `428`; `404` | | api |
| TC-REP-013-07 | The database's guards as the owner role (no round needed) | Versions in each state | As `bba_owner`: a line inserted, updated or deleted on a version not `BORRADOR`; a line on a group, on an asset account; months not adding up; an annual of 0; a version inserted other than `BORRADOR`; a change of its year, number, `based_on_id`, reason or creator; `DESCARTADA` by a user neither its creator nor a holder of `budget.approve`, or from a status other than `BORRADOR`; two drafts of one year; two versions in force; a reason missing on a copy | Each refused | Every write UC-REP-012, UC-REP-013 and UC-REP-023 make passes | api |

---
