### UC-AST-013: Approve an asset's movement

**Goal:** Another holder of `fixed_asset.move` authorises a movement, so the asset moves or, since stage 2, leaves the register.

**Description:** A `PENDIENTE` movement's round is approved (the engine bars the requester, BR-APR-002); the movement becomes `APROBADO` with the approver, the time and the business date (`effectiveDate`). A transfer moves the asset that day: its branch and cost centre become the destination's and its custodian the movement's when it names one (BR-AST-014); the asset's `last_movement_id` names the movement, which the database requires of an approved movement at commit. A transfer posts nothing. Since stage 2 a write-off (BR-AST-015) is approved only when no open month through the current one waits for the asset's depreciation (BR-AST-018; the depreciation's advisory lock taken before the asset's, as a run's generation does); it posts its entry `BAJ` dated today (the class's accumulated account debited for the accumulated depreciation, the account of the role `ASSET_WRITE_OFF` for the book value, the asset's account credited for its cost, each line with the asset's branch, cost centre and business line; a line of 0 left out, so a fully depreciated asset needs no role), keeps the cost, accumulated depreciation, book value and entry on the movement, and sets the asset `BAJA` with `disposed_on` today. The destination is checked active again: one inactivated since the request refuses the approval, and the movement is rejected instead. Since slice 19c stage 1 a sale authorisation (BR-AST-017) is approved with no effect on the asset: the movement becomes `APROBADO` with today's business date as `effectiveDate` and `authorizedUntil` the last day of the month after it, nothing is posted and the asset stays `ACTIVO`, depreciating, with the authorisation counted as a movement waiting while it is in force; the event is at WARNING. A sale invoice applies it (`FixedAssetSales.sold`, below), which no endpoint of this module does.

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Aprobar" on a row of "Por autorizar" |

**Preconditions:** Permission `fixed_asset.move`; the movement `PENDIENTE`; the approver is not its requester.

**Postconditions (Success):** The movement `APROBADO`, `version` + 1, with `decidedBy`, `decidedAt`, `effectiveDate`; its round `APPROVED`; the asset at the destination (`version` + 1, `last_movement_id` the movement); an `audit_event` `fixed_asset_movement.approve` (INFO) with the location before and after. Since stage 2 a write-off: its amounts and its entry `BAJ` `POSTED`; the asset `BAJA` with `disposed_on`; the event at WARNING with the amounts and the entry's number.

**Rules:** BR-AST-006, BR-AST-014, BR-AST-015, BR-AST-016, BR-AST-017, BR-AST-018, BR-COA-007, BR-NUM-001, BR-APR-001, BR-APR-002

**Prototype:** V231 L21623 ("autorización"); V231 L14829 (the plan's approval).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Aprobar" on the row: the confirmation "Aprobar el traslado de {activo} a {sucursal} · {centro de costo}."; "Aprobar" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements/{id}/approve` with `If-Match` |
| 3 | System | Checks the permission; reads the movement's asset and locks it `FOR NO KEY UPDATE`, then the movement `FOR UPDATE`; checks the version and that it is `PENDIENTE` |
| 4 | System | Approves the round (`Approvals.approve`) |
| 5 | System | Reads the destination's values `FOR SHARE`, both active |
| 6 | System | Sets the movement `APROBADO` with today's business date; moves the asset (branch, cost centre, custodian when named, `last_movement_id`); writes `fixed_asset_movement.approve` |
| 7 | System | Answers `200` with the movement, `ETag: "2"` |
| 8 | Web | "Traslado aprobado."; the row leaves the tray |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown movement, another company's, or a path id that is not a UUID: `404` |

**E3: Stale or missing version** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Already decided** (at Step 3) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`APROBADO`, `RECHAZADO`) |

**E5: The requester decides it** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`, administrator included; the database refuses it too (the step's guard, and the movement's guard: never decided by its requester) |

**E6: The destination was inactivated since the request** (at Step 5) [api] `VALIDATION_FAILED` (BR-AST-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `REFERENCE_INACTIVE` on `toBranchId` or `toCostCenterId`; nothing changes; the movement is rejected instead (UC-AST-014) |

**E7: Waited too long for a lock** (at Steps 3 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

**E8: A write-off's asset waits for its depreciation** (at Step 5, stage 2) `AST_DEPRECIATION_INCOMPLETE` (BR-AST-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An open month up to the current one waits for the asset (`DepreciationQueue`, the one definition; a current month still `FUTURE`, not opened yet by the nightly job, counts as open, since the write-off's own posting would open it): `409` with `params.year` and `params.month` of the first; nothing changes. The month's run is generated first (UC-AST-007). A closed month does not hold it (its quota is lost) |

**E9: No account for the loss** (at Step 5, stage 2) `AST_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The book value is above 0 and the role `ASSET_WRITE_OFF` names no account: `422` with `params.role`; nothing changes (UC-COA-007 names it) |

**E10: The ledger refuses the entry** (at Step 6, stage 2) [api] `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's codes of the posting (`line` 1 the accumulated account when there is one, then the loss, then the asset's account); nothing changes |

**The sale's use of an authorisation** (slice 19c stage 1, BR-AST-017; no endpoint of its own: `sales.api.FixedAssetSales`, called by UC-SAL-003 and UC-SAL-004 in the sale invoice's transaction, implemented by `AssetSales`). `prepare(lines, saleDate)` answers each asset's facts (code, description, branch, cost centre, business line) and refuses what a sale of it would refuse; `sold(sale, actor)` repeats the checks under the locks, posts each disposal `BAJ` dated the sale's date (BR-JRN-018; the sale's number as reference), applies the authorisation (`APLICADO`, the sale's id, line, number and date, the amounts, the entry) and sets the asset `VENDIDO`; `checkVoid(saleId, keepDate)` is the ledger's void check of each disposal entry; `voided(saleId, reason, actor)` reverses each disposal (BR-JRN-019), sets the authorisation `ANULADO` and the asset `ACTIVO`. Refusals, each before anything is written and in this order for an asset: `VALIDATION_FAILED` (`REFERENCE_NOT_FOUND` for an asset of no company, `NOT_UNIQUE` for one named twice, on `lines[i].fixedAssetId`); `AST_ASSET_STATUS_INVALID`; `AST_MOVEMENT_PENDING` (a waiting movement); `AST_SALE_NOT_AUTHORIZED` (`reason` `NONE`: none approved and unused is in force on the sale's date; `PRICE`: the unit price is below the authorised `minimum`); `AST_DEPRECIATION_INCOMPLETE` (BR-AST-018, through the sale's month); `AST_ASSET_DEPRECIATED` (a live depreciation of a later month: the sale is dated after it, or its run is voided first); `AST_SYSTEM_ACCOUNT_MISSING` (`ASSET_SALE_COST`, a book value above 0); and the ledger's codes of E10. Tests: TC-AST-013-14 to TC-AST-013-22.

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/fixed-asset-movements/{id}/approve`: synchronous. **`If-Match` required.** No body. Lock order: for a write-off first the depreciation's advisory lock (BR-AST-018), then the movement's asset (read unlocked first) `FOR NO KEY UPDATE`, then the movement `FOR UPDATE`, the round, then the destination's values `FOR SHARE`: the asset before the movement always, so an approval and a new request of the same asset never wait on each other in a cycle.

**Sample Response** `200`, `ETag: "2"`: the movement as UC-AST-011, `status` `APROBADO`, `decidedBy`, `decidedByName`, `decidedAt`, `effectiveDate`; a write-off's `writeOff` with `cost`, `accumulated`, `bookValue` and `entry` `{ "id", "number": "BAJ-2026-000001", "status": "POSTED", "reversalNumber": null }`, `mayVoid` for another holder.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AST_MOVEMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400), `AST_DEPRECIATION_INCOMPLETE` (409), `AST_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (422), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-013-01 | A transfer approved moves the asset | An asset at 0101 / 01 with a business line and a custodian; its transfer to 0201 / 03 with a new custodian | Approve it as another holder; then a transfer back with no custodian, approved | `200`, `ETag: "2"`, `APROBADO`, `effectiveDate` today, `decidedBy` the approver; then the asset back at 0101 | The asset at 0201 / 03 with the new custodian and its business line, `last_movement_id` the movement, `version` 2; one `audit_event` `fixed_asset_movement.approve` with the custodian before and after; the second keeps the custodian | api |
| TC-AST-013-02 | The requester does not decide (E5, E1) | A waiting transfer | Approve and reject it as its requester; approve as a reader | `422 APR_SEGREGATION_OF_DUTIES` with `SUBMITTER` twice; `403` | Still `PENDIENTE` | api |
| TC-AST-013-03 | Versions (E3) | A waiting transfer | `If-Match: "7"`; none | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | | api |
| TC-AST-013-04 | A decided movement (E4) | An approved transfer | Approve it again; reject it | `409 AST_MOVEMENT_STATUS_INVALID` with `APROBADO` both | | api |
| TC-AST-013-05 | A destination inactivated since (E6) | A waiting transfer to 0201, then 0201 inactivated | Approve it; reject it | `400` with `REFERENCE_INACTIVE` on `toBranchId`; `200` | Still `PENDIENTE` after the first | api |
| TC-AST-013-06 | The database moves an asset only by its approved transfer, whoever writes it | An asset | As the owner role: move it with no movement; name a waiting movement; approve the movement with its round open; after its approval move it elsewhere; name an earlier approved movement again in a later transaction; approve a third through its round without moving the asset; apply the third, which names no custodian, changing the custodian | Each refused (`fixed_asset_guard`, `fixed_asset_movement_guard`, the deferred `fixed_asset_movement_applied_tg`) | Every attempt rolled back; the asset where its last approved transfer put it | api |
| TC-AST-013-07 | Tenant isolation | Company A's waiting transfer | Approve and reject it as company B's holder; a path id that is not a UUID | `404` each | A's movement unchanged | api |
| TC-AST-013-09 | A write-off approved (stage 2) | A COMP asset of cost Q12,000.00 with Q5,000.00 opening through May, a business line; June generated | Request its write-off; approve it as another holder | `200` `APROBADO` today; `writeOff` 1 200 000 / 533 330 / 666 670, entry `BAJ-2026-000001` `POSTED`, `mayVoid` true | The entry's lines 121010187 debit 533 330, 613010106 debit 666 670, 121010103 credit 1 200 000, each with the asset's branch, cost centre and business line; origin `ASSETS`, reference the movement's code, document `FIXED_ASSET_MOVEMENT`; the asset `BAJA` with `disposedOn`, listed by `status=BAJA`, its page's movement with the entry; `approve` at WARNING; its change `409 AST_ASSET_STATUS_INVALID` with `BAJA`; another write-off `409` | api |
| TC-AST-013-10 | A fully depreciated asset's write-off | An asset with its whole cost accumulated through March; no `ASSET_WRITE_OFF` role | Request and approve its write-off | `200` | Two lines: the accumulated account debited and the asset's credited for the cost; the asset `BAJA` | api |
| TC-AST-013-11 | A write-off's refusals (E5, E8, E9) | An asset whose June waits; another company with May closed undepreciated; a company without the role | Approve the first; approve as its requester; approve in the second after June's run; approve in the third after June's run | `409 AST_DEPRECIATION_INCOMPLETE` 2026 / 6; `422 APR_SEGREGATION_OF_DUTIES`; `200`; `422 AST_SYSTEM_ACCOUNT_MISSING` with `ASSET_WRITE_OFF` | The third's asset `ACTIVO` and no `BAJ` entry | api |
| TC-AST-013-12 | The database keeps a write-off, its asset and its entry in step, whoever writes | An approved write-off; another `ACTIVO` asset | As the owner role, every deferred check made immediate: the other asset set `BAJA`; the written-off asset changed, or set `ACTIVO` alone; the write-off voided by its requester, voided with other amounts, voided without its entry's void; its entry voided alone; its run's line turned off; a destination given to it; with the movement's guard lifted, approved another business day than its date, its run's line moved to a later month, a void reason alone | Each refused (`fixed_asset_guard`, `fixed_asset_movement_guard`, `fixed_asset_movement_write_off_tg` and `fixed_asset_write_off_agrees`, the ledger's guard, `depreciation_line_disposed_tg`) | Every attempt rolled back | api |
| TC-AST-013-13 | The current month not yet opened (E8) | An asset waiting for June; June and later `FUTURE` (slice 13a) | Approve its write-off; generate June; approve again | `409 AST_DEPRECIATION_INCOMPLETE` 2026 / 6; `201`; `200` | | api |
| TC-AST-013-14 | An approved authorisation moves nothing and counts as a movement waiting (slice 19c) | An `ACTIVO` asset; a waiting `VENTA` at 700 000 on 15 June | Approve as its requester; as another holder; request a movement of the asset; the asset's page; on 1 August ask `prepare` for a sale on 1 August and request again | `422 APR_SEGREGATION_OF_DUTIES`; `200` `APROBADO`, `effectiveDate` 2026-06-15, `sale.authorizedUntil` 2026-07-31; `409 AST_MOVEMENT_PENDING` for a `VENTA` and for a `BAJA`; the page shows it as the waiting movement; `409 AST_SALE_NOT_AUTHORIZED` `NONE`, then `201` | The asset `ACTIVO` with no `last_movement_id`; no `BAJ` entry; the approval's event at WARNING | api |
| TC-AST-013-15 | A rejected authorisation authorises nothing | A waiting `VENTA` | Reject it; ask `prepare` | `200` `RECHAZADO`; `AST_SALE_NOT_AUTHORIZED` `NONE` | | api |
| TC-AST-013-16 | A sale applies the authorisation (`FixedAssetSales.sold`) | A COMP asset of cost Q12,000.00 with Q5,000.00 opening through May, a business line; June generated; an approved authorisation at Q7,000.00 | `prepare` at 800 000; `sold` at 700 000 on 15 June as sale `VTA-2026-000001` | The line's facts; then the movement `APLICADO` with the sale's id, line, number and date and 1 200 000 / 533 330 / 666 670; entry `BAJ-2026-000001` | Lines 121010187 debit 533 330, 511020801 debit 666 670, 121010103 credit 1 200 000, each with the asset's branch, cost centre and business line; reference the sale's number; the asset `VENDIDO` with `disposedOn` and the movement as its last; the page, the register and the history say it; the asset is not changed, requested again or approved again | api |
| TC-AST-013-17 | A sale's accounts | A fully depreciated asset; an asset with no depreciation and no role `ASSET_SALE_COST` | `sold` each | Two lines for the first; `422 AST_SYSTEM_ACCOUNT_MISSING` with `ASSET_SALE_COST` for the second, nothing kept, and `sold` again once the role names an account | | api |
| TC-AST-013-18 | A sale's refusals | An asset with no authorisation; a waiting one; an approved one at 700 000; July begun | `prepare` with none; with the waiting one; at 699 999; the day before the approval; a random asset and an asset twice; on 5 July before July's run; on 20 June after July's run | `AST_SALE_NOT_AUTHORIZED` `NONE`; `AST_MOVEMENT_PENDING`; `AST_SALE_NOT_AUTHORIZED` `PRICE` with `minimum` 700 000; `NONE`; `400` `REFERENCE_NOT_FOUND` and `NOT_UNIQUE` on `lines[i].fixedAssetId`; `AST_DEPRECIATION_INCOMPLETE` 2026 / 7; `AST_ASSET_DEPRECIATED`; a sold asset is `AST_ASSET_STATUS_INVALID` with `VENDIDO` | Nothing written by a refusal | api |
| TC-AST-013-19 | A sale's void | A sold asset | The run's void; `checkVoid` and `voided` of the sale; a sale with no asset line | `409 AST_ASSET_DISPOSED` for the run; the movement `ANULADO` with the reason, who and when, its entry `VOIDED` with `RV-2026-000001`, the asset `ACTIVO`; nothing for the other | The used authorisation authorises no more; the run then voids and the asset is authorised and sold again | api |
| TC-AST-013-20 | Two assets in one sale | Two authorised assets | `sold` with the second's price short; then both | `AST_SALE_NOT_AUTHORIZED` naming the second and nothing of the first kept; both `APLICADO` on lines 1 and 2; both `ACTIVO` after the sale's void | | api |
| TC-AST-013-21 | The book and the runs after a sale | A sold asset and another | The book the day before and on the sale's date; July's run | The sold asset in the first, not the second; no July line for it | | api |
| TC-AST-013-22 | The database keeps a sale, its asset and its entry in step, whoever writes | An applied sale; another authorised asset | As the owner role, every deferred check made immediate: the other asset set `VENDIDO`; the sold asset changed or set `ACTIVO` alone; the sale voided with another price, without its entry's void; its entry voided alone; its run's line turned off; amounts that are not the entry's; a live depreciation of a later month; an authorisation's price or last day changed; one applied with no sale fields | Each refused (`fixed_asset_guard`, `fixed_asset_movement_guard`, `fixed_asset_sale_agrees`, `depreciation_line_disposed_guard`, the checks) | Every attempt rolled back | api |
| TC-AST-013-23 | The database refuses a movement beside an authorisation in force, and an approval or an application out of its days | An approved authorisation in force through 31 July; a waiting one | As the owner role: a transfer requested on 16 June and on 31 July, and on 1 August; the waiting one approved with a last day of 31 December and with 31 July; an authorisation applied on 1 August | The first two refused (`fixed_asset_movement_guard`), the third accepted; the wrong last day refused, the right one accepted; the application refused | Every attempt rolled back | api |
| TC-AST-013-08 | A transfer approved on screen | A transfer requested by the accountant | As the finance manager: "Aprobar" on the row, "Aprobar" | "Traslado aprobado." | The asset's page shows its new location and the movement in "Movimientos" | e2e |
