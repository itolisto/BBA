### UC-REP-013: Change a draft's lines

**Goal:** The draft's creator writes the year's figures, account by account and month by month.

**Description:** *Revised V270 (T-BUD B1): a line is a cell, account × cost centre × business line (BR-REP-014), of any family 1 to 6, with months of any sign.* `PUT …/lines` replaces the draft's whole set of lines, so the grid is saved at once. A line sent with its annual amount only gets twelve parts, January to November the annual ÷ 12 truncated toward zero and December the rest (BR-REP-014). A line on a cell not in the draft before (a new line) is checked: a posting account, budgetable, active, of families 1 to 6, and its cost centre and business line, when named, active; a line the draft already had keeps its account and dimensions whatever their state since (a copy keeps its lines). In a modification, every month whose period is closed keeps the amount in force (BR-REP-018). A draft no longer wanted is discarded (UC-REP-023); a draft of a past year can only be discarded. *Revised V270 (T-BUD B4):* the body may also carry the draft's annual `goal` (BR-REP-037: cents, any sign, within ±3 000 000 000 000) and the `simulation` that produced its lines (BR-REP-035, UC-REP-045: the parameters, a JSON object of at most 64 KB, kept for the record and never recomputed). A field left out keeps what the draft has, `null` clears it, a value sets it (V270 L30434). The version's shape (UC-REP-011) gains `goal` and `simulation`. A segment saves no goal (UC-REP-035): the goal in force changes only through a whole draft.

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (the draft's creator) |
| Trigger | "Guardar" on the version's grid |

**Preconditions:** Permission `budget.prepare`; the version is `BORRADOR` and the caller created it.

**Postconditions (Success):** The draft's lines are the set sent; `version` one higher; an `audit_event` `budget_version.update` with the counts of lines added, changed and removed and, when the body sent them, the goal (`from`, `to`) and `simulation` `SET` or `CLEARED`; the draft's `goal` and `simulation` as sent.

**Rules:** BR-REP-014, BR-REP-015, BR-REP-016, BR-REP-018, BR-REP-037, BR-REP-035, BR-COA-004, BR-APR-005

**Prototype:** V231's "Cuenta presupuestable" and "Presupuesto anual" on the account card, saved there with no check (`a44SaveAccount` L20298); the form "Nueva línea presupuestaria" (`budgetAdd` L10675) not live (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Adds accounts ("Agregar cuenta", the picker filtered to the allowed accounts), types annual amounts, spreads them ("Repartir en partes iguales") or types months, clicks "Guardar" |
| 2 | Web | Sends `PUT /api/v1/budget-versions/{id}/lines` with `If-Match` and `{ lines: [{ accountId, costCenterId?, businessLineId?, annual?, months? }], goal?, simulation? }` |
| 3 | System | Validates the body: each cell (account, cost centre, business line) once, at most 2 000 lines, `annual` or `months` present (`annual` an integer, `months` twelve integers), each month within ±30 000 000 000 cents; `goal`, when present, `null` or an integer within ±3 000 000 000 000; `simulation`, when present, `null` or a JSON object of at most 64 KB (E11) |
| 4 | System | Locks the version `FOR NO KEY UPDATE` where the id and the version match; checks it is `BORRADOR`, the caller is its creator, and its year the current or the next one |
| 5 | System | Fills the months of a line sent without them (January to November the floor of annual ÷ 12, December the rest); checks each line's months add up to its annual; checks each new line's account (`ledger.api.Accounts`) and dimensions (`org.api.Dimensions`); for a modification of the current or a later year, reads the year's closed periods and the version in force's cells and checks each closed month (a past year loads freely, BR-REP-018) |
| 6 | System | In one transaction: deletes the lines not sent, updates the changed ones, inserts the new ones; sets or clears `goal` and `simulation` when sent; raises the version; inserts the `audit_event` |
| 7 | System | Answers `200` with the version (UC-REP-011's shape) and its new `ETag` |
| 8 | Web | Shows "Se guardó el presupuesto." |

#### Error Flows

**E1: Not the creator** (at Step 4) `REP_BUDGET_NOT_DRAFT_CREATOR` (BR-REP-016): `403`; nothing changes. Without `budget.prepare`: `403 AUTH_FORBIDDEN`.

**E2: Not a draft** (at Step 4) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: A past year's draft** (at Step 4) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`; the draft can only be discarded (UC-REP-023).

**E4: An account the budget may not carry** (at Step 5) `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` (BR-REP-014, BR-COA-004): a new line's account is a grouping account (`NOT_POSTING`), not budgetable (`NOT_BUDGETABLE`), inactive (`INACTIVE`) or (`NOT_POSTING`, `NOT_BUDGETABLE`, `INACTIVE`; the `FAMILY` reason is gone with families 1 to 6): `422` with `params.accountId` and `params.reason`, the first such line in the body's order. An `accountId` of no account of the company: `400 VALIDATION_FAILED` with `lines[n].accountId` `REFERENCE_NOT_FOUND`.

**E5: The months do not add up** (at Step 5) `REP_BUDGET_MONTHS_MISMATCH` (BR-REP-014): a line sent with both `annual` and `months` whose months do not add up to it: `422` with `params.accountId`, `params.annual` and `params.sum` (cents), the first such line.

**E6: Invalid amounts** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-014): a month beyond ±30 000 000 000, `months` not of twelve, neither `annual` nor `months`, a cell twice: `400` with the field codes (`lines[n].annual` or `lines[n].months[m]` `OUT_OF_RANGE`, `lines[n].months` `INVALID_FORMAT` (not twelve) or `REQUIRED`, `lines[n].accountId` `NOT_UNIQUE`); more than 2 000 lines: `422 REP_BUDGET_TOO_MANY_LINES` with `params.max`.

**E7: A closed month changed** (at Step 5) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): in a modification of the current or a later year, a cell's month whose period is closed differs from the amount in force (0 for a cell the version in force does not carry), or a line removed carried a month other than 0 there: `422` with `params.accountId` and `params.month`, the first such month.

**E8: A cell twice** (at Step 3) `REP_BUDGET_CELL_DUPLICATE` (BR-REP-014): two lines name the same account, cost centre and business line (an absent dimension equals another absent one): `422` with `params.accountId`, `params.costCenterId`, `params.businessLineId`.

**E9: A dimension the budget may not carry** (at Step 5) `REP_BUDGET_DIMENSION_INVALID` (BR-REP-014): a new line's cost centre or business line is of no value of the company (`NOT_FOUND`) or inactive (`INACTIVE`): `422` with `params.field` (`costCenterId` or `businessLineId`) and `params.reason`.

**E10: Too many cells** (at Step 3) `REP_BUDGET_TOO_MANY_LINES` (BR-REP-014): more than 2 000 lines: `422` with `params.max`.

**E11: An invalid goal or simulation** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-037, BR-REP-035): `goal` not an integer (`INVALID_FORMAT`) or beyond ±3 000 000 000 000 (`OUT_OF_RANGE` with `min`, `max`); `simulation` not a JSON object (`INVALID_FORMAT`) or over 64 KB (`TOO_LONG` with `max` 65 536): `400` with the field codes; nothing is saved.

**E8: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412` with `params.current`; `428`; `404`.

#### Alternative Flows

**A1: Equal parts** (at Step 5): a line sent with `annual` 1 200 001 cents and no `months` stores eleven months of 100 000 and December 100 001. The web's "Repartir en partes iguales" sends no `months` for that line.

**A3: Negative months** (at Step 5): a refund of an expense or a credit budget is a negative month; the annual amount is the sum and may be negative.

**A2: An empty set** (at Step 6): `lines: []` removes every line; the draft cannot be submitted until it has one (UC-REP-014 E5).

#### API Endpoint

`PUT /api/v1/budget-versions/{id}/lines`: synchronous. **`If-Match` required**; no `Idempotency-Key` (a replacement: repeating it gives the same set). Body `{ "lines": [ { "accountId": "0193…", "costCenterId": "0193…", "annual": 12000000 }, { "accountId": "0193…", "businessLineId": "0193…", "months": [50000, …] } ], "goal": 250000000, "simulation": { … } }`, at most 2 000 lines; `annual` or `months` (or both, agreeing); `goal` and `simulation` optional (absent keeps, `null` clears). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_NOT_DRAFT_CREATOR` (403), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` (422), `REP_BUDGET_MONTHS_MISMATCH` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `REP_BUDGET_CELL_DUPLICATE` (422), `REP_BUDGET_DIMENSION_INVALID` (422), `REP_BUDGET_TOO_MANY_LINES` (422), `VALIDATION_FAILED` (400, E6 and E11), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-013-01 | The months' sum refused on screen | `contador@`'s draft of the next year with one line | Types a month so the twelve no longer add up to the annual; "Guardar" | The grid marks the line and says the months sum Q… against the annual Q…; nothing is saved | The draft is discarded in `finally` | e2e |
| TC-REP-013-02 | Save the whole set | A draft with lines on A and B | `PUT` with B changed, C new (annual only), A left out | `200` | A gone, B changed, C with equal parts and December the rest; `version` +1; `audit_event` `budget_version.update` with 1 added, 1 changed, 1 removed | api |
| TC-REP-013-03 | Accounts refused | Accounts: a group, a posting account not budgetable, an inactive one, a budgetable asset account | A new line on each | `422 REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` with `NOT_POSTING`, `NOT_BUDGETABLE`, `INACTIVE`; the asset account saves (families 1 to 6, V270 R-26) | A copied line on an account made inactive since saves (BR-REP-014) | api |
| TC-REP-013-04 | Amounts | | Months adding to annual − 1 (both sent); a month of 30 000 000 001; eleven months; neither annual nor months | `422 REP_BUDGET_MONTHS_MISMATCH` with `annual`, `sum`; `400 VALIDATION_FAILED` ×3 with their field codes | A month of −500 and an annual of −500 save | api |
| TC-REP-013-09 | Cells, dimensions and the cap | An active and an inactive cost centre, an active business line | The same account in two cells and "Sin asignar"; the same cell twice; an inactive cost centre; an unknown business line; 2 001 lines; a liability account | `200` for the three cells; `422 REP_BUDGET_CELL_DUPLICATE`; `422 REP_BUDGET_DIMENSION_INVALID` `INACTIVE`, then `NOT_FOUND`; `422 REP_BUDGET_TOO_MANY_LINES`; `200` | A copy keeps a cell whose cost centre was inactivated since | api |
| TC-REP-013-10 | The migration keeps the stored lines | A scratch database at the version before `V20261214500000__rep_budget_cells` with two lines | The migration runs | Each line keeps its months, has an `id` and no cost centre or business line, and its annual equals the sum of its months | The first migration test of a rewrite of stored budget rows (db-reviewer 2026-12-14) | api |
| TC-REP-013-05 | Who changes, and when | A draft of U; a version in approval; a draft of a past year (created by a fixture) | `PUT` as V (`budget.prepare`); on the version in approval; on the past draft | `403 REP_BUDGET_NOT_DRAFT_CREATOR`; `409 REP_BUDGET_STATUS_INVALID`; `422 REP_BUDGET_YEAR_INVALID` | | api |
| TC-REP-013-06 | Closed months kept (BR-REP-018) | Version 1 in force; January and February closed; a modification | `PUT` changing B's March; changing B's February; adding D with 100 in January; removing E that carries January | `200`; `422 REP_BUDGET_PAST_MONTH_CHANGED` `month` 2; `month` 1; `month` 1 | | api |
| TC-REP-013-08 | Concurrency and tenant | | A stale `If-Match`; none; another company's id | `412`; `428`; `404` | | api |
| TC-REP-013-11 | The goal and the simulation saved with the lines | A draft with a lines set, no goal | `PUT` with `goal` 250 000 000 and a `simulation` object; `PUT` the lines alone; `PUT` with `goal` `null` and `simulation` `null`; `goal` 3 000 000 000 000 and −3 000 000 000 000; `goal` 3 000 000 000 001; `goal` 1.5; `simulation` of 65 537 bytes; `simulation` an array | `200` and the version shows both; `200` and both kept; `200` and both `null`; both limits accepted; `400 VALIDATION_FAILED` `goal` `OUT_OF_RANGE`; `goal` `INVALID_FORMAT`; `simulation` `TOO_LONG` with `max` 65 536; `simulation` `INVALID_FORMAT` | `audit_event` `budget_version.update` carries the goal `from` and `to` and `simulation` `SET` then `CLEARED`; a refused save changes nothing | api |
| TC-REP-013-07 | The database's guards as the owner role (no round needed) | Versions in each state | As `bba_owner`: a line inserted, updated or deleted on a version not `BORRADOR`; a line on a group account; the same cell twice, with a null dimension in both (`budget_line_cell_uq`); a month beyond ±30 000 000 000; an update of `annual`; a line whose cost centre belongs to another company; a version inserted other than `BORRADOR`; a change of its year, number, `based_on_id`, reason or creator; `DESCARTADA` by a user neither its creator nor a holder of `budget.approve`, or from a status other than `BORRADOR`; two drafts of one year; two versions in force; a reason missing on a copy | Each refused | Every write UC-REP-012, UC-REP-013 and UC-REP-023 make passes; a line on an asset account and a negative month pass | api |

---
