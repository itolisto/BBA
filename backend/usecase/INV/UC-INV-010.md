### UC-INV-010: Authorise a stock transfer

**Goal:** The logistics manager authorises a requested transfer, and the stock moves.

**Description:** Moves a transfer from `PENDIENTE` to `COMPLETADO` when the authoriser is neither its requester nor anyone who changed it (BR-APR-002; ADR-0017 as amended 2026-11-21: a transfer has one step, approval, straight after the submission). In one transaction the stock goes out of the origin at its average cost and comes into the destination at that value (BR-INV-001, BR-INV-005): a `TRASPASO_SALIDA` at the origin whose value the trigger computes, a `TRASPASO_ENTRADA` at the destination with that value, both dated the Guatemala business date of the authorisation and carrying the transfer's number. The stock is checked again (BR-INV-002); if it is no longer enough nothing changes. The product or a branch that became inactive since the request does not stop it: the request was valid (the simplest rule; BR-INV-010 only bars new requests).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Autorizar" on a pending row, confirms |

**Preconditions:** Permissions `stock_transfer.read` and `stock_transfer.approve`; the transfer is `PENDIENTE`.

**Postconditions (Success):** Transfer `COMPLETADO` with `value` and `completed_on`; the round `APPROVED` with the `APPROVE` step by the authoriser; two movements (`TRASPASO_SALIDA` at the origin, `TRASPASO_ENTRADA` at the destination) and both balances updated; `version` one higher; an `audit_event` `stock_transfer.approve` (WARNING, the prototype's ALERTA) with the number, the branches, the product, the quantity and the value.

**Rules:** BR-INV-001, BR-INV-002, BR-INV-003, BR-INV-005, BR-INV-009, BR-INV-043, BR-APR-002, BR-APR-005

**Revision UX-31 (designed 2026-12-21; BR-INV-043; built 2026-12-21, backend and web: migration `inv_transfer_lines`, the transfer form and page):** a transfer of several lines moves them all in the one transaction: step 5 locks the lines' products `FOR NO KEY UPDATE` **in product-id order** (one order for every writer, so two transfers never deadlock), then inserts for each line, in line order, the `TRASPASO_SALIDA` and the `TRASPASO_ENTRADA` with that line's value. A line short of stock (E4) rolls back the whole authorisation; `params.product` names the first short line. Each line's `value` is stored on it when the transfer completes and the transfer's `value` is their sum. The confirmation lists the lines. The audit event holds the lines (product, quantity, value) and the total. Nothing else changes.

**Prototype:** `transferApprove` L2701, `moverInventario` L846-868. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Autorizar"; a confirmation shows the product, the quantity and the branches; confirms |
| 2 | Web | Sends `POST /api/v1/stock-transfers/{id}/approve` with `If-Match` |
| 3 | System | Locks the transfer where the id and the version match; checks it is `PENDIENTE` |
| 4 | System | Adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002) |
| 5 | System | Locks the product `FOR NO KEY UPDATE`; inserts the `TRASPASO_SALIDA` at the origin (the trigger checks BR-INV-002 and BR-INV-003, computes `value_out` by BR-INV-001 and updates the balance) with `RETURNING value_out`; inserts the `TRASPASO_ENTRADA` at the destination with `value_in` = that value, both dated today in Guatemala (BR-INV-009) |
| 6 | System | Sets `COMPLETADO`, `value` and `completed_on`; inserts the `audit_event` |
| 7 | System | Answers `200` with the transfer and the new `ETag` |
| 8 | Web | Shows "Se autorizó el traslado." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_transfer.approve` |

**E2: Wrong status** (at Step 3) `INV_TRANSFER_STATUS_INVALID` (BR-INV-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The transfer is not `PENDIENTE` (already completed or rejected). Answers `409` with `params.status`; nothing changes |
| 2 | Web | Reloads the list |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The authoriser submitted the round (or edited the transfer during it; a transfer has no edit, so the role is `SUBMITTER`): `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes. The administrator who requested a transfer is refused too |
| 2 | Web | "Autorizar" was already disabled with the reason; the answer is shown if it was not |

**E4: Not enough stock** (at Step 5) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The origin's balance is now below the quantity (another movement took it since the request). Answers `422` with `params.product`, `params.branch`, `params.available`, `params.requested`; the transaction rolls back: no step, no movement, the transfer still `PENDIENTE` |
| 2 | Web | Says the stock is not enough; the logistics manager can reject the request (UC-INV-011) or wait for stock |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` for an unknown id, another tenant's, or not a UUID |
| 2 | Web | On `412` reloads the list and asks again |

**E6: Waited too long for a lock** (at Step 5) [api] `SERVICE_UNAVAILABLE` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another writer holds the product or a balance past the lock timeout: nothing is saved, `503` with `Retry-After: 1`. The lock order of "Entities" means two transfers never deadlock |

#### Alternative Flows

**A1: The database refuses a movement** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A movement that overdraws (BR-INV-002), is dated before the last one of its product and branch (BR-INV-009; the authorisation's date is today and no movement is dated later, so the application never causes it), or moves a service (BR-INV-003) is refused by the trigger whoever sends it, the application included; an `UPDATE` or `DELETE` of a movement and a direct write to `stock_balance` are refused by the grants and the trigger. TC-INV-010-06 breaks each one as the owner role |

**A2: Product or branch inactive since the request** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Carries on: the request was valid, and refusing now would leave a pending request that nobody can finish. The logistics manager may reject it instead |

#### API Endpoint

`POST /api/v1/stock-transfers/{id}/approve`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version: a second call finds the transfer `COMPLETADO` and answers `409 INV_TRANSFER_STATUS_INVALID`).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the transfer of UC-INV-008's shape with `status` `COMPLETADO`, `value` 1260 (cents; `null` without `stock_cost.read`), `decidedBy` the caller, `decidedAt`, `round` `{ "number": 1, "status": "APPROVED", "submittedBy": "<the requester>" }`.

**Error codes:** `INV_TRANSFER_STATUS_INVALID` (409), `INV_INSUFFICIENT_STOCK` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-010-01 | Authorise on screen | In the second demo company, a transfer the spec requests as the purchasing assistant | The logistics manager opens "Traslados", "Autorizar", confirms | The notice; the row "Completado" | The origin's stock fell and the destination's rose on "Existencias"; in `finally` a reverse transfer (requested by the assistant, authorised by the manager) puts the stock back | e2e |
| TC-INV-010-02 | Moves stock at average cost | A product with 60 000 at value 12 600 at the origin and 18 000 at value 3 780 at the destination; a pending transfer of 6 000 requested by A | B (`stock_transfer.approve`) approves | `200`, `COMPLETADO`, `version` +1 | A `TRASPASO_SALIDA` with `valueOut` 1 260 and a `TRASPASO_ENTRADA` with `valueIn` 1 260, dated today, carrying the number; balances 54 000 / 11 340 and 24 000 / 5 040; `value` 1 260; round `APPROVED` with SUBMIT by A and APPROVE by B; one `audit_event` `stock_transfer.approve` WARNING; a transfer of the whole stock takes the whole value (rounding remainder included) | api |
| TC-INV-010-03 | Requester cannot authorise | A transfer requested by the administrator; one requested by A | The administrator approves; A approves | `422 APR_SEGREGATION_OF_DUTIES` each, `params.step` `APPROVE`, `params.role` `SUBMITTER` | Nothing changed: still `PENDIENTE`, no movement, round `OPEN` | api |
| TC-INV-010-04 | Insufficient stock at authorisation | A pending transfer of 6 000; the origin's stock then reduced to 5 000 by a movement written as the owner role | B approves | `422 INV_INSUFFICIENT_STOCK` | `params.available` 5 000, `params.requested` 6 000; transfer still `PENDIENTE`, round `OPEN`, no step, no movement | api |
| TC-INV-010-05 | Wrong status, stale and missing version, not found, no permission | A completed transfer; a rejected one; a pending one at version 1 | Approve each of the first two; `If-Match: "0"`; no header; another tenant's id; as a user without `stock_transfer.approve` | `409 INV_TRANSFER_STATUS_INVALID` with `params.status` twice; `412` with `params.current`; `428`; `404`; `403` with `stock_transfer.approve` | Nothing changed | api |
| TC-INV-010-06 | The database keeps the stock | As the owner role | Insert a movement that overdraws; one dated before the last of its balance; one for a SERVICIO; `UPDATE` and `DELETE` a movement; write `stock_balance` directly as the application role; change a transfer's quantity; move a transfer to `COMPLETADO` with no `APPROVED` round | The database refuses each | BR-INV-001, BR-INV-002, BR-INV-003 and BR-INV-009 hold without the application; the balance of a valid movement matches the kardex | api |
| TC-INV-010-07 | Two opposite transfers at once | A product at two branches, a pending transfer each way | Both approved at the same time by B | Both `200` (or one waits and then completes); no deadlock | Both `COMPLETADO`; the balances equal the sum of the movements; each kardex has consecutive sequences | api |
| TC-INV-010-08 | The step count of ADR-0017 | As the owner role | An `APPROVE` step on a `SUPPLIER` round with no `VALIDATE`; a `VALIDATE` step on a `STOCK_TRANSFER` round; an `APPROVE` on a `STOCK_TRANSFER` round by its submitter | The database refuses each | A supplier round can never be one-step even after the amendment; a transfer round refuses `VALIDATE`; the submitter cannot approve (BR-APR-002) | api |
| TC-INV-010-09 | Several lines move together (revision UX-31) | A pending transfer of two lines, requested by A | B approves | `200`, `COMPLETADO` | Two `TRASPASO_SALIDA` and two `TRASPASO_ENTRADA` carrying the number; each line's value stored; the transfer's `value` their sum; one audit event with both lines | api (designed UX-31, not built) |
| TC-INV-010-10 | One short line stops all (revision UX-31) | The same, the second product's origin stock cut below its line | B approves | `422 INV_INSUFFICIENT_STOCK` | `params.product` the second; the first line's stock unchanged; still `PENDIENTE`, round `OPEN`, no movement at all | api (designed UX-31, not built) |
| TC-INV-010-11 | Opposite transfers with shared products (revision UX-31) | Two pending transfers between the same branches in opposite directions, both with products P1 and P2 listed in opposite order | Both approved at once | Both `200` (or one waits) | No deadlock: the products are locked in id order whatever the line order | api (designed UX-31, not built) |
| TC-INV-010-12 | A transfer approved twice moves its stock once (revision UX-31) | A pending transfer of two lines | Approve it, approve again with the same version and with the new one; three transfers each approved by two requests at once | `200` then `412 VERSION_CONFLICT` and `409 INV_TRANSFER_STATUS_INVALID`; at once one `200` and one `409` or `412`, never a `500` | Each line's stock moved once; four movements per transfer | api (built 2026-12-22) |
| TC-INV-010-13 | The database stops a second movement of a transfer line (revision UX-31) | A completed transfer | The owner inserts a second `TRASPASO_SALIDA` for the same transfer and product | `23505` on `stock_movement_transfer_uq` | The stock is as the approval left it | api (built 2026-12-22) |
