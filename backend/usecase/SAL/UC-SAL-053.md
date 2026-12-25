### UC-SAL-053: Emit the month's batch for RR.HH.

**Goal:** The commercial manager freezes what is due for the month into one batch, so that the workbook sent to RR.HH. and the return that comes back can be checked against exactly what was asked.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-048, BR-SAL-047, BR-SAL-046; V270's "Generar planilla para RR. HH. (.xlsx)", L28875-28878, L28914-28928). In one transaction: inserts the batch `EMITIDA` for the month and snapshots what is due (UC-SAL-050's computation) into `store_credit_batch_line`, one row per schedule line, numbered in the order customer code, sale date, sale (id), group (AB first), instalment. The lines are inserted only with their batch and never change. **No file is stored** (provisional call "T-AR A2 calls", replacing the task list's `file_id`): the workbook is rebuilt from the lines every time, the same bytes while the associates' codes and names are unchanged (UC-SAL-054). Always on since slice A3 (2026-12-15): the switch `bba.sales.store-credit-batch.enabled` and its refusal `SAL_STORE_CREDIT_BATCH_OFF` are removed, and slice 20f's payroll plan, which left a sale out of the batch, no longer exists (UC-SAL-003 A17 retired). Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager (`store_credit.prepare`) |
| Trigger | "Generar planilla para RR. HH. (.xlsx)" on the tab "Condensado para RR. HH.", enabled by `canEmit` (UC-SAL-050) |

**Preconditions:** Permission `store_credit.prepare`. No batch is `EMITIDA`. The month is after the last emitted month and not after the current month in Guatemala. Something is due.

**Postconditions (Success):**

- A batch `EMITIDA` with `month` (the 1st), `emitted_by` and `emitted_at`, `version` 1, and its lines `(batch_id, line_no)` with `sale_id`, `customer_id`, `grp` (`AB` or `SO`), `instalment`, `of_instalments`, `due_month`, `scheduled` and `amount` (what was due of the line, above 0).
- The Souvenirs of the plans resolved at the emission are stamped, once (A1).
- An `audit_event` `store_credit_batch.emit` (INFO) with the month, the associates, the lines and the totals.

**Rules:** BR-SAL-048, BR-SAL-047, BR-SAL-046, BR-APR-005

**Prototype:** V270 `PlanillaBBA`: one export per month, one unapplied at a time, never empty (L28875-28878); one workbook, one row per associate (L28914-28928). Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

**Lock order:** the candidate sales `FOR SHARE` in id order, then the batch's insert (its partial unique index on `EMITIDA` serialises two emissions), then the plans' stamps (a conditional `UPDATE` on each plan's version, in the order of the associates' codes). A receipt, a note and a void take the sale `FOR NO KEY UPDATE` first, so none changes under the snapshot; a reconciliation (UC-SAL-057) locks only the plan, so a plan it changed between the read and the stamp ends in E9.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/store-credit-batches` with `{ "month": "2027-01" }` and an `Idempotency-Key` |
| 2 | System | Validates the body (`month` `YYYY-MM`; E6) |
| 3 | System | In one transaction: the unapplied batch, if any, refuses the emission (E2); the month is checked against the last emitted one and the current month (E3) |
| 4 | System | Locks the candidate sales as above and computes what is due as UC-SAL-050 does (BR-SAL-047, BR-SAL-048), resolving a pending Souvenirs plan when a version is in force (A1). Only an invoice this step locked is sent: one certified after the lock was taken waits for the next batch, so a void cannot pass between the figures and the lines (UC-SAL-004 E21). With nothing due the transaction ends in E4 |
| 5 | System | Inserts the batch `EMITIDA` (`total`, `lineCount`, `associateCount`; a month taken at once by another emission ends in E2), stamps the resolved plans, inserts the lines, inserts the `audit_event` `store_credit_batch.emit`, stores the answer for the `Idempotency-Key`. Commits |
| 6 | System | Answers `201` with the batch as UC-SAL-052 shows it (no return yet), `Location` and `ETag` `"1"` |
| 7 | Web | Shows "Se generó la planilla de {mes}." and offers "Descargar planilla (.xlsx)" (UC-SAL-054) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.prepare`.

**E2: A batch is waiting for its return** (at Step 3) `SAL_STORE_CREDIT_BATCH_PENDING` (BR-SAL-048): `409` with `params.month` (the `EMITIDA` batch's month, `YYYY-MM`). Two emissions at once leave one and refuse the other with this code.

**E3: The month does not follow** (at Step 3) `SAL_STORE_CREDIT_MONTH_INVALID` (BR-SAL-048): `422` with `params.last` (the last emitted month, `YYYY-MM`, absent when there is none) when `month` is not after it or is after the current month in Guatemala.

**E4: Nothing is due** (at Step 4) `SAL_STORE_CREDIT_NOTHING_DUE` (BR-SAL-048): `422`; nothing is saved, not even the batch row.

**E5: Retired** (slice A3, 2026-12-15; the id is never reused): the batch's switch is removed, so `SAL_STORE_CREDIT_BATCH_OFF` (retired, never reused) is never answered.

**E6: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-SAL-048): a `month` not `YYYY-MM`, before 2026-01 or a month that does not exist, a missing one, an unknown field: `400` with `fieldErrors`.

**E7: Missing, replayed or reused key** (at Step 1) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`.

**E8: Waited too long for a lock** (at Steps 3 and 4) [api] `SERVICE_UNAVAILABLE`.

**E9: A plan changed under the emission** (at Step 5) [api] `VERSION_CONFLICT`: `412`; a reconciliation (UC-SAL-057) raised the version of a plan to stamp between its read and its stamp; nothing is saved and the request is repeated.

#### Alternative Flows

**A1: Pending Souvenirs resolved at the emission** (at Step 4) (BR-SAL-046, BR-SAL-047): a plan whose Souvenirs wait with no version, while a version is in force now, takes the turn (1 plus the associate's other live plans whose Souvenirs are not fully applied, BR-SAL-048) and the instalments of the version's first range whose ceiling is not below the Souvenirs, and keeps that version for ever (set once, `sale_store_credit_guard`). A third purchase or an amount above the last ceiling stays pending, held (`THIRD_PURCHASE`, `OUT_OF_RANGE`) and out of the lines until UC-SAL-057; with no version in force at all it is held `NO_MATRIX`. The preview (UC-SAL-050) resolves the same way and stamps nothing.

**A2: The database keeps the batch** (at Step 5) [api]: whoever writes them, the partial unique index (one `EMITIDA` batch), the trigger keeping each month after every earlier one, the lines' insert only with their batch (no update, delete or later insert, and an `EMITIDA` batch at version 1 written by the same transaction), a line's `amount` above 0, the totals of the batch equal to its lines at the commit, refuse what the application would. TC-SAL-053-07 breaks each as the owner role.

**A3: Retired** (slice A3, 2026-12-15; the id is never reused): slice 20f's exclusion of a sale that had a payroll plan row or a live deduction is removed with slice 20f; the payroll run no longer recovers any sale, so a sale is recovered only by the batch (BR-CLI-019).

#### API Endpoint

`POST /api/v1/store-credit-batches`: synchronous. **`Idempotency-Key` required** (it creates the batch; a retry must not make a second one). No `If-Match`: it creates. The body is `{ "month": "YYYY-MM" }`. The answer is `201` with `Location: /api/v1/store-credit-batches/{id}` and `ETag: "1"`. The transaction is one for a few hundred lines (a company has a few hundred associates); measured in the build.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "month": "2027-01" }
```

**Sample Response** `201`: the batch as UC-SAL-052's sample, with `status` `EMITIDA`, `returnTotal` `null`, each line's `allocated` 0 and `version` 1.

**Error codes:** `SAL_STORE_CREDIT_BATCH_PENDING` (409), `SAL_STORE_CREDIT_MONTH_INVALID` (422), `SAL_STORE_CREDIT_NOTHING_DUE` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-053-01 | Emit and download on screen (UC-SAL-054) | The commercial manager of the first demo company; the seed `190_demo_store_credit_sale.sql` (one invented associate's credit sale in an earlier open month) | Opens "Descuentos por planilla", the tab "Condensado para RR. HH.", the month after the sale; "Generar planilla para RR. HH. (.xlsx)"; "Descargar planilla emitida" | The message "Se generó la planilla de {mes}."; the batch `EMITIDA` in the list; a `.xlsx` downloaded | The tiles equal the preview's; the file has the sheet `PLANILLA` with the associate's Código SAP in B10 and the amounts in H10 and I10; a second "Generar" is disabled | e2e |
| TC-SAL-053-02 | The snapshot (BR-SAL-048; with TC-SAL-050-01) | Two invented associates (`DEMO-T001`, `DEMO-T002`) with a credit sale each, a matrix version in force, the clock in the month after | `POST {"month":"<current>"}`, then `GET` the batch, `GET` the preview and the list | `201`; `200` | `status` `EMITIDA`, `total` 130000, `lineCount` 3, `associateCount` 2; the Souvenirs plan of the first associate stamped once with turn 1, 4 instalments and the matrix; the preview's `canEmit` false; the list's first item the batch | api |
| TC-SAL-053-03 | The batch is always on: no switch (E5 retired in slice A3, A3) | The two associates of TC-SAL-050-01; the application's configuration | `POST` the emission; `GET` the preview; `PUT` a return; `POST` the application | `201`; `200` | The property `bba.sales.store-credit-batch.enabled` does not exist; no answer carries `SAL_STORE_CREDIT_BATCH_OFF` (the code stays in the registry as retired); the batch is emitted, loaded and applied | api |
| TC-SAL-053-04 | A batch is waiting (E2) | A batch `EMITIDA` of the current month | `POST` for the same month | `409 SAL_STORE_CREDIT_BATCH_PENDING` | `params.month` is the pending batch's; one batch exists | api |
| TC-SAL-053-05 | The month does not follow (E3) | A batch applied for the current month | `POST` for the current month, the month before and the next one | `422 SAL_STORE_CREDIT_MONTH_INVALID` ×3 | `params.last` is the current month; the pending batch answers `BATCH_PENDING` before it (TC-SAL-053-04) | api |
| TC-SAL-053-06 | Nothing due (E4) | A company whose associates have nothing due in the month | `POST` for the month | `422 SAL_STORE_CREDIT_NOTHING_DUE` | No batch row remains (`store_credit_batch` empty) | api |
| TC-SAL-053-07 | The database keeps the batch (A2) | An emitted batch | As the owner role: a second `EMITIDA` batch of a later month; an update or delete of a line; a change or delete of the batch; a line inserted after the batch; a return row above what was sent | Each refused | The names of the guards in the refusal | api |
| TC-SAL-053-08 | The pending Souvenirs are resolved once (B3) | An associate's Souvenirs sale issued with no matrix in force (no turn, no instalments); then a matrix version is approved | The emission of the next month | `201` | The plan carries the matrix, the turn and the instalments of the version in force; the line is the first of them |  api |
| TC-SAL-053-09 | Every associate's credit sale is a candidate, with no other step (replaces the exclusion of a sale that slice 20f recovered, the retired A3) | Two associates with a credit sale each, issued by UC-SAL-003 (which creates no payroll plan since slice A3) | `GET` the preview | `200` | Both associates are in `associates` | api |
| TC-SAL-053-10 | Permission and body (E1, E6) | A batch emitted | `POST` with `month` `2026-13`; with a field `x`; as a user with `store_credit.post` only | `400`; `400`; `403 AUTH_FORBIDDEN` | Nothing saved | api |
| TC-SAL-053-11 | A plan counts as open for the next turn until its Souvenirs are applied (BR-SAL-042, BR-SAL-048) | A matrix with one instalment up to Q10,000.00 for the first and second purchase; an associate with a Souvenirs sale of 40000 (turn 1); the clock a month later | Emit; load the return of 40000; sell again; apply; sell again; a person other than the applier voids the batch's receipt; sell again | `201` | The first sale has `turn` 1; while it is sent and not applied the next sale is the second turn; once the batch is applied the next is the second turn again, never the third, and has its instalments; after the receipt is voided the plan is open again and the next sale has no turn (it is beyond the matrix) | api |
| TC-SAL-053-12 | Souvenirs that stay pending at the emission stay held and out of the batch (B3, BR-SAL-047) | The two associates of TC-SAL-050-01; a third with three Souvenirs purchases (the third has no instalments); a fourth with one Souvenirs sale above the matrix's last ceiling | `GET` the preview; emit; `GET` the batch and the preview | `200`; `201` | The third purchase is held `THIRD_PURCHASE` and the sale above the ceiling `OUT_OF_RANGE`, both with `part` `SOUVENIRS` and `liftable` true; the batch has `total` 160000, `lineCount` 5 and `associateCount` 3 and no line of either sale; both plans keep their version, `instalments` and `matrix_id` null (unstamped) and the preview still holds both | api |
| TC-SAL-053-13 | A sale certified while the emission waits is left for the next batch (BR-SAL-048, UC-SAL-004 E21) | A sale of an associate still `PENDIENTE`; another of the batch's sales held | Emit; while it waits the worker certifies the pending sale; release | `201` | No line names the sale certified meanwhile, and it is voided with `200` | api |

---
