### UC-CLI-028: Change a draft's ranges

**Goal:** The draft's creator writes the matrix's ranges.

**Description:** `PUT …/ranges` replaces the draft's whole set of ranges, so the grid is saved at once: 1 to 30 ranges, stored as sent, rows numbered 1 to n in the order sent (BR-CLI-019). Once submitted the ranges never change (BR-CLI-020). A draft no longer wanted is discarded (UC-CLI-032), which the task list joins to this use case and which is split here one operation per use case (`scripts/contract-check.py`).

| Field | Value |
|---|---|
| Primary Actor | Matrix preparer (the draft's creator) |
| Trigger | "Guardar" on the matrix grid |

**Preconditions:** Permission `store_credit_matrix.prepare`; the version is `BORRADOR` and the caller created it.

**Postconditions (Success):** The draft's ranges are the set sent, `version` one higher, an `audit_event` `store_credit_matrix.update` with the counts of ranges added, changed and removed (by row position: rows beyond the old count are added, rows beyond the new count removed, the others changed when any of their three values differ).

**Rules:** BR-CLI-019, BR-CLI-020, BR-APR-005

**Prototype:** V270 "Agregar rango de importe", "Quitar último rango de importe", "Guardar matriz" (L29197) and `validarRangos` (L28756-28760: the limits positive and increasing, 1 to 120 monthly instalments per purchase). Parity table "V270 (`PlanillaBBA`, track T-AR slice A1)" in `UseCase-CLI.md`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Adds or removes ranges ("Agregar rango", "Quitar último rango"), types each "Hasta inclusive" ceiling (the column "Desde" follows from the previous ceiling), the instalments for the first and the second purchase, and clicks "Guardar" |
| 2 | Web | Sends `PUT /api/v1/store-credit-matrices/{id}/ranges` with `If-Match` and `{ "ranges": [{ "ceiling", "firstPurchase", "secondPurchase" }, …] }` (the web types quetzales and sends cents) |
| 3 | System | Validates the shape of the body (E4): `ranges` an array of at most 30, each with its three integers, no unknown field |
| 4 | System | Locks the version `FOR NO KEY UPDATE` where the id and the version match; checks it is `BORRADOR` and the caller is its creator |
| 5 | System | Checks the set (E3): not empty; for each row in order, the ceiling 1 to 10^12 cents and above the previous row's, then each instalment count 1 to 120 |
| 6 | System | In one transaction: deletes the draft's ranges, inserts the set with rows numbered 1 to n in the order sent (the database checks at commit that the ceilings strictly increase), raises the version, inserts the `audit_event` |
| 7 | System | Answers `200` with the version (UC-CLI-031's shape) and its new `ETag` |
| 8 | Web | Shows "Se guardó la matriz." |

#### Error Flows

**E1: Not the creator** (at Step 4) `CLI_MATRIX_NOT_DRAFT_CREATOR` (BR-CLI-020): `403`, a holder of `store_credit_matrix.prepare` who did not create the draft; nothing changes. Without `store_credit_matrix.prepare`: `403 AUTH_FORBIDDEN` with `params.permission` = `store_credit_matrix.prepare` (BR-APR-005).

**E2: Not a draft** (at Step 4) `CLI_MATRIX_STATUS_INVALID` (BR-CLI-020): `409` with `params.status`.

**E3: The ranges are not valid** (at Step 5) `CLI_MATRIX_RANGES_INVALID` (BR-CLI-019): `422` with `params.row` (1-based, the first such row in the body's order) and `params.reason`: `EMPTY` (an empty set, `row` 0), `CEILING` (a ceiling below 1 or above 10^12, or not above the previous row's) or `INSTALMENTS` (a first or a second purchase's count below 1 or above 120). Within a row the ceiling is checked before the instalments. Nothing is written.

**E4: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-CLI-019): `ranges` missing or not an array (`REQUIRED`, `INVALID_FORMAT`), more than 30 rows (`ranges` `TOO_LONG`), a row's field missing (`ranges[n].ceiling` `REQUIRED`) or not an integer (`INVALID_FORMAT`), an unknown field (`UNKNOWN_FIELD`): `400` with `fieldErrors`.

**E5: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412` with `params.current`; `428`; `404`.

#### Alternative Flows

**A1: The database keeps the draft's rules** (at Step 6) [api]: whoever writes it, `store_credit_matrix_guard` lets the ranges change only while the matrix is `BORRADOR`, and the checks of `store_credit_matrix_range` (ceiling 1 to 10^12, counts 1 to 120, `row_no` 1 to 30) and a deferred check (ceilings strictly increasing) hold at commit (TC-CLI-028-06).

#### API Endpoint

`PUT /api/v1/store-credit-matrices/{id}/ranges`: synchronous. **`If-Match` required**; no `Idempotency-Key` (a replacement: repeating it gives the same set). Body `{ "ranges": [ { "ceiling": 50000, "firstPurchase": 4, "secondPurchase": 2 }, { "ceiling": 100000, "firstPurchase": 6, "secondPurchase": 3 } ] }`, 1 to 30 rows, cents and months. `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `CLI_MATRIX_NOT_DRAFT_CREATOR` (403), `CLI_MATRIX_STATUS_INVALID` (409), `CLI_MATRIX_RANGES_INVALID` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-028-01 | Save the whole set | A draft of U with four ranges | `PUT` with three ranges: the first changed, the second as it was, the third with other values; the old fourth left out | `200` | Rows 1 to 3 as sent, in the order sent; `version` +1; `audit_event` `store_credit_matrix.update` with 0 ranges added, 2 changed, 1 removed (counted by row position) and the actor | api |
| TC-CLI-028-02 | Ranges refused | A draft of U | `PUT` with `ranges: []`; a ceiling 0; a ceiling 1 000 000 000 001; a ceiling equal to the previous; a ceiling below it; first purchase 0, 121; second purchase 0, 121; a row with both a bad ceiling and a bad count | `422 CLI_MATRIX_RANGES_INVALID` each: `EMPTY` with `row` 0; `CEILING` with the row ×4; `INSTALMENTS` with the row ×4; `CEILING` for the last | A boundary set (ceiling 1 and 10^12, counts 1 and 120, thirty rows) saves with `200`; nothing is written on a refusal | api |
| TC-CLI-028-03 | The body's shape | A draft of U | 31 rows; a ceiling as text or 1.5; a row without `ceiling`; `ranges` missing; an unknown field | `400 VALIDATION_FAILED` ×5 with `ranges` `TOO_LONG`, `ranges[n].ceiling` `INVALID_FORMAT`, `REQUIRED`, `ranges` `REQUIRED`, `UNKNOWN_FIELD` | | api |
| TC-CLI-028-04 | Who changes, and when | A draft of U; a version in approval; an approved one | `PUT` as V (`store_credit_matrix.prepare`); as U on each of the others | `403 CLI_MATRIX_NOT_DRAFT_CREATOR`; `409 CLI_MATRIX_STATUS_INVALID` with `status` ×2 | A user without `store_credit_matrix.prepare`: `403 AUTH_FORBIDDEN` | api |
| TC-CLI-028-05 | Concurrency and tenant | | A stale `If-Match`; none; another company's id | `412`; `428`; `404` | | api |
| TC-CLI-028-06 | The database's guards as the owner role (no round needed) | Versions in each state | As `bba_owner`: a range inserted, updated or deleted on a version not `BORRADOR`; a ceiling 0, above 10^12, a count 0 or 121, a `row_no` 0 or 31; ceilings equal or decreasing (refused at commit); a version inserted other than `BORRADOR`; a change of its number, `based_on_id` or creator; `DESCARTADA` by a user neither its creator nor a holder of `store_credit_matrix.approve`, or from a status other than `BORRADOR`; two drafts or a draft and a version in approval; two versions in force | Each refused | Every write UC-CLI-027, UC-CLI-028 and UC-CLI-032 make passes | api |

---
