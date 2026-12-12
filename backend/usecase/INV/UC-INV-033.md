### UC-INV-033: Approve a stock adjustment

**Goal:** Another person approves a requested adjustment; its stock moves and its entry posts.

**Description:** Moves an adjustment from `PENDIENTE` to `APLICADO` when the approver is not its requester (BR-APR-002; one step after the submission, ADR-0017 amendment 8, accepted 2026-12-08). Everything the request checked is checked again. In one transaction, on the approval's business date (Guatemala): each exit takes the branch's average cost (BR-INV-001) and never exceeds the stock (BR-INV-002); each entry takes its line's value, the one requested or the one the approver sends now; one entry `AJ` posts (BR-INV-031); each line moves the stock (`AJUSTE_ENTRADA`, `AJUSTE_SALIDA`) dated that day, so BR-INV-009 never fails it. An entry that is a product's first movement fixes its inventory account (BR-INV-015).

| Field | Value |
|---|---|
| Primary Actor | Approver (logistics manager, finance manager, purchasing reviewer, administrator) |
| Trigger | "Aprobar" on the adjustment, completes any missing entry value, confirms |

**Preconditions:** Permissions `stock_adjustment.read` and `stock_adjustment.approve`; the adjustment is `PENDIENTE`; the role `INVENTORY_ADJUSTMENT` names an account unless the reason is `CONSUMO_INTERNO` (BR-COA-007).

**Postconditions (Success):** The adjustment `APLICADO` with `applied_on`, `value_in`, `value_out` and `entry_id`, each line with its value; the round `APPROVED` with the `APPROVE` step by the approver; one entry `AJ` `POSTED` (origin `INVENTORY`, document `STOCK_ADJUSTMENT`); one movement per line and the balances updated; `version` one higher; an `audit_event` `stock_adjustment.approve` (WARNING) with the number, the entry's number and the values.

**Rules:** BR-INV-030, BR-INV-031, BR-INV-032, BR-INV-001, BR-INV-002, BR-INV-009, BR-INV-015, BR-APR-002, BR-NUM-001, BR-APR-005

**Prototype:** V231's approval of an adjustment. Deliberate differences: the requester never approves (V231's demo master approves its own, bucket 1); the stock is dated on the approval's date, not the request's (N-1.3 a); the difference posts to 612010160, not the item's cost of sales (R-11 a).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar"; a dialog shows the lines with their values (an entry with none asks for it) and the accounts the entry will post to; confirms |
| 2 | Web | Sends `POST /api/v1/stock-adjustments/{id}/approve` with `If-Match` and the missing values |
| 3 | System | Validates the body; locks the adjustment where the id and the version match; checks it is `PENDIENTE` |
| 4 | System | Adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002) |
| 5 | System | Checks again the branch, cost centre, consumption account and products (BR-INV-030, BR-INV-032), the role's account (`SystemAccounts`, unless `CONSUMO_INTERNO`); locks the products `FOR NO KEY UPDATE` in id order and fixes the inventory account of each product that has none (inventory's own `JdbcItemAccounts.fixLocked`, as an opening load's: an adjustment is not a purchase, so BR-INV-017's purchase flag is not asked; BR-INV-015) |
| 6 | System | Values each exit from the branch's balance under the product's lock (BR-INV-001; refused above the stock, BR-INV-002) and each entry from its line; posts the `AJ` entry (`Postings.post`, BR-INV-031) dated today in Guatemala |
| 7 | System | Inserts one movement per line dated today (the trigger values each exit as step 6 did, and the deferred agreement check proves the lines, the movements and the entry agree); sets `APLICADO` and the approval's columns; inserts the `audit_event` |
| 8 | System | Answers `200` with the adjustment and the new `ETag` |
| 9 | Web | Shows "Se aprobó el ajuste." and the entry's number |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.approve` |

**E2: Wrong status** (at Step 3) `INV_ADJUSTMENT_STATUS_INVALID` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The adjustment is not `PENDIENTE` (applied or rejected): `409` with `params.status`; nothing changes |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The approver requested it: `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes. The administrator is refused too |

**E4: Not enough stock** (at Step 6) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An exit is above the branch's balance now: `422` with its params; the transaction rolls back (no step, no entry, no movement) |

**E5: An entry's value is missing** (at Step 3) `INV_ADJUSTMENT_VALUE_REQUIRED` (BR-INV-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An entry line has no value and the body sends none for it: `422` with `params.line`; nothing changes |

**E6: A reference no longer usable** (at Step 5) `VALIDATION_FAILED`, `INV_PRODUCT_NOT_FOR_CONSUMPTION`, `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED`, `INV_INVENTORY_ACCOUNT_MISSING`, `INV_SYSTEM_ACCOUNT_MISSING` (BR-INV-030, BR-INV-032, BR-INV-015, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Since the request the branch, cost centre or a product became inactive (`REFERENCE_INACTIVE` on its field), a product left consumption, the consumption account no longer passes, no inventory account resolves for a product, or the role `INVENTORY_ADJUSTMENT` names no account (`params.role`): the matching refusal; nothing changes. The approver rejects the request instead (UC-INV-034), and the requester asks again |

**E7: The ledger refuses** (at Step 6) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_ACCOUNT_NOT_POSTING`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-004, BR-JRN-009, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of today is missing or closed, or an account or a dimension the entry needs fails the ledger's checks (an account that requires a dimension the adjustment did not carry, BR-INV-031): the ledger's code with its params; nothing changes |

**E8: Stale or missing version, not found; a lock wait** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`, `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404`; `503` with `Retry-After: 1`. The lock order of "The stock adjustments" means two approvals never deadlock |

#### Alternative Flows

**A1: The approver sets an entry's value** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The dialog asks for the value of each entry line with none, pre-filled with the product's average at the branch times the quantity when the approver may see values (all approvers may, on this document) |
| 2 | System | Takes `lines[i].value` for those lines only; a value sent for a line that has one, for an exit or for an unknown line is `NOT_ALLOWED_VALUE` (`VALIDATION_FAILED`) |

**A2: Entries and exits worth the same on a business line** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each business line's counterpart is its own net, so one whose lines are worth the same both ways has none: a `CAMBIO_PROVEEDOR` of equal sides on one business line posts only the inventory accounts' lines; on two business lines, one counterpart each (BR-INV-031, as worded at the posting stage) |
| 2 | System | An exit whose average rounds to nothing moves the stock and posts no line; an adjustment with no value above zero posts no entry and answers `entry` `null` |

#### API Endpoint

`POST /api/v1/stock-adjustments/{id}/approve`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (a second call finds the adjustment `APLICADO` and answers `409 INV_ADJUSTMENT_STATUS_INVALID`). Body (optional): `{ "lines": [{ "lineNo", "value" }] }`, the values of the entry lines that have none.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `{ "lines": [ { "lineNo": 2, "value": 4500 } ] }`

**Sample Response** `200`, `ETag: "2"`: UC-INV-031's shape with `status` `APLICADO`, `appliedOn`, `valueIn`, `valueOut`, `entry` `{ id, number: "AJ-2026-000001" }`, the round `APPROVED`.

**Error codes:** `INV_ADJUSTMENT_STATUS_INVALID` (409), `INV_ADJUSTMENT_VALUE_REQUIRED` (422), `INV_INSUFFICIENT_STOCK` (422), `INV_PRODUCT_NOT_FOR_CONSUMPTION` (422), `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` (422), `INV_INVENTORY_ACCOUNT_MISSING` (422), `INV_SYSTEM_ACCOUNT_MISSING` (422), `APR_SEGREGATION_OF_DUTIES` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_ACCOUNT_NOT_POSTING` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-033-01 | Approve on screen | In the second demo company, an exit the spec requests as the assistant | The logistics manager opens it, "Aprobar", confirms | The notice with the entry's number; "Aplicado" | The stock fell on "Existencias"; in `finally` an entry adjustment (requested by the assistant, approved by the manager) puts it back | e2e |
| TC-INV-033-02 | An exit at the average, its entry and audit | A product with 60 000 at value 12 600; a pending `PRODUCTO_DANADO` exit of 6 000 by A | B approves | `200`, `APLICADO`, `version` +1 | One `AJUSTE_SALIDA` of 6 000 at `valueOut` 1 260 dated today; balance 54 000 / 11 340; line `value` 1 260, `valueOut` 1 260; one entry `AJ` origin `INVENTORY` document `STOCK_ADJUSTMENT`: Dr the `INVENTORY_ADJUSTMENT` account 1 260 / Cr the product's inventory account 1 260, each line with the branch, the cost centre and the item's business line; round `APPROVED`; one `audit_event` `stock_adjustment.approve` WARNING | api |
| TC-INV-033-03 | Entries, a missing value, the first movement | A pending `REGALIA_PROVEEDOR` with one valued line and one without, the second's product never moved | B approves without a body; then with the value | `422 INV_ADJUSTMENT_VALUE_REQUIRED` with `params.line` 2; then `200` | Two `AJUSTE_ENTRADA` at their values; the second product's inventory account fixed; Dr the inventory accounts / Cr `INVENTORY_ADJUSTMENT` for the total | api |
| TC-INV-033-04 | Internal consumption and an exchange | A pending `CONSUMO_INTERNO`; a `CAMBIO_PROVEEDOR` whose two sides differ, and one whose sides are equal | B approves each | `200` each | The consumption: Dr the consumption account / Cr inventory; the exchange: the difference on `INVENTORY_ADJUSTMENT`; the equal exchange: no line on it (A2) | api |
| TC-INV-033-05 | The requester cannot approve | An adjustment requested by the administrator; one by B (who holds `.create` and `.approve`) | Each approved by its own requester | `422 APR_SEGREGATION_OF_DUTIES` each | Still `PENDIENTE`, round `OPEN`, no entry, no movement | api |
| TC-INV-033-06 | Checked again at the approval | Pending adjustments; then: the stock lowered below an exit; a product deactivated; a product taken out of consumption; the role's account removed; today's period closed | B approves each | `422 INV_INSUFFICIENT_STOCK`; `400` `REFERENCE_INACTIVE`; `422 INV_PRODUCT_NOT_FOR_CONSUMPTION`; `422 INV_SYSTEM_ACCOUNT_MISSING`; `409 JRN_PERIOD_CLOSED` | Each rolled back whole: no step, no entry, no movement | api |
| TC-INV-033-07 | Wrong status, bad values, stale version, not found, no permission | An applied adjustment; a rejected one; a pending one at version 1 | Approve each of the first two; a value for an exit and for a valued line; `If-Match: "0"`; no header; another tenant's id; as a user without `.approve` | `409 INV_ADJUSTMENT_STATUS_INVALID` twice; `400 NOT_ALLOWED_VALUE`; `412`; `428`; `404`; `403` | Nothing changed | api |
| TC-INV-033-08 | The database keeps it | As the owner role | An adjustment `APLICADO` with its round `OPEN`; a line's value changed after the approval; an `AJUSTE_SALIDA` of no adjustment; a movement whose quantity differs from its line; an entry `STOCK_ADJUSTMENT` naming no adjustment; a `VALIDATE` step on a `STOCK_ADJUSTMENT` round; an `APPROVE` by its submitter | The database refuses each | The guard, the deferred agreement check and the engine's step checks hold without the application | api |
| TC-INV-033-09 | Two approvals at once | Two pending exits of one product at one branch whose sum exceeds the stock | Both approved at the same time by B | One `200`, the other `422 INV_INSUFFICIENT_STOCK` (or both `200` when the stock suffices); no deadlock | The balance equals the sum of the movements | api |
| TC-INV-033-10 | An adjustment's movement is a movement | An opening load of a product, then an approved exit of it; a product whose first movement is an approved entry | The load's void by another person; a load of the second product at the branch | `409 INV_OPENING_MOVED`; `409 INV_OPENING_HAS_MOVEMENTS` (BR-INV-021, BR-INV-022) | The load stays live | api |
