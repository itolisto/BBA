### UC-PAY-014: Compare a rejected invoice with its order again

**Goal:** Once Purchasing has revised the order (or decided not to), the accountant compares the rejected invoice, or a waiting one whose differences changed, with the order as it stands: it posts when nothing differs, or waits for a new authorisation.

**Widened by the user decision of 2026-12-07 (b):** a `PENDIENTE_AUTORIZACION` invoice whose differences, compared now, are not those its round was opened on (UC-PAY-012 E6, `differencesChanged` in UC-PAY-002; for example after an approved revision of its order) is compared again the same way, so nobody retypes it. Its open round is ended first with the engine's `WITHDRAW` step by the caller (ADR-0017, amendment 5 as extended), then it posts (its round left `WITHDRAWN`) or waits in a new round (A1). One whose differences are unchanged still waits for its authorisation (E2). The comparison does not ask why the differences changed (an approved revision, or another invoice of the line posted or voided).

**Description:** Compares a `DIFERENCIA_RECHAZADA` invoice with its order again (slice 12c stage 4, c-62 b; BR-PAY-023, BR-PUR-010), under the invoice's and the order's locks, as UC-PAY-003 step 5 compares one being recorded (BR-PUR-009, the invoice's own hold left out). The order must have no pending revision: the revision is decided first (UC-PUR-012..015). When the invoice no longer differs (the revision approved its price or quantity, UC-PUR-013), it posts as an invoice recorded without differences: UC-PAY-003 steps 4, 5 and 8 to 11 under their locks, on today's stock date (BR-INV-011), with no approval (there is no difference to authorise) and no authorised excess; its rejected round stays as it was. When it still differs, a new `SUPPLIER_INVOICE` round opens, submitted by the caller (ADR-0017, amendment 5: a new round each time it waits again), and the invoice is `PENDIENTE_AUTORIZACION` again with the new differences' fingerprint; its recorder stays barred from authorising it (BR-PAY-022, UC-PAY-012 E3). Nothing else changes.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Comparar con la orden" on a rejected invoice's page (stage 5), after the order's revision |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.post`; the invoice `DIFERENCIA_RECHAZADA`, or `PENDIENTE_AUTORIZACION` with its differences changed since its round opened (user decision 2026-12-07 (b)), billing an order with no pending revision.

**Postconditions (Success):** No difference: the invoice `CONTABILIZADA` with its entry, its stock date (today), `posted_at` and `posted_by` the caller, `version` one higher; the order's status and version as UC-PAY-003 step 10 sets them; the stock movements; the supplier's balance raised by the total. Differences: the invoice `PENDIENTE_AUTORIZACION` with a new open round (`SUBMIT` by the caller), `current_round_id` and `differences_fingerprint` the new ones, `version` one higher. Either way an `audit_event` `supplier_invoice.compare` (INFO) with the number, the status reached, the order and, posted, the entry's number and the order's new status, or, waiting, the number of differences.

**Revision 19a stage 2 (BR-AST-007, BR-AST-005):** when the invoice posts here, its `ACTIVO_FIJO` lines' accounts are checked again as an active class's asset account with BR-PAY-009's checks (`FixedAssetIntake.assetAccountsAmong`; refused as at recording, `REFERENCE_NOT_ALLOWED` on `lines[n].accountId`), and after the invoice turns `CONTABILIZADA` their `PENDIENTE` assets are created in the same transaction (`FixedAssetIntake.created`, UC-AST-004), dated the invoice date; none exists while the invoice waits.

**Rules:** BR-PAY-023, BR-PUR-010, BR-PUR-009, BR-PAY-022, BR-PUR-004, BR-INV-011, BR-PAY-001, BR-PAY-003, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-INV-017, BR-APR-002, BR-APR-005

**Prototype:** none (as UC-PAY-012; c-62 b).

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order → the supplier → (a waiting invoice, A2) its open round withdrawn → (posted; since slice 14c-1 stage b) the advance it names `FOR NO KEY UPDATE` → (posted) the dimensions `FOR SHARE` → the products (`fixInventory`) → the `CO` counter → `Postings.post` → the stock movements; (waiting) the new round. As UC-PAY-012, so the two never wait on each other in opposite orders; a revision's actions lock the revision, then the order, and read the invoice unlocked.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a `DIFERENCIA_RECHAZADA` invoice's page, "Comparar con la orden"; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/compare` with `If-Match` |
| 3 | System | In one transaction locks the invoice; checks it is `DIFERENCIA_RECHAZADA` or `PENDIENTE_AUTORIZACION`, then the version, and that it bills an order; locks the order; checks the order has no pending revision |
| 4 | System | Locks the supplier; compares the invoice's lines with the order's (UC-PAY-003 step 5, the invoice's own hold left out). A `PENDIENTE_AUTORIZACION` invoice: refused when the differences' fingerprint is still its round's (E2); else its open round is withdrawn by the caller (`Approvals.withdraw`) |
| 5 | System | No difference: runs UC-PAY-003's checks again (the supplier active, its IVA credit and DTE type; UC-PAY-012 E4) and posts it as UC-PAY-012 steps 6 to 9 do, without the round's approval or an excess (A1 for the other case) |
| 6 | System | Inserts the `audit_event`; answers `200` with the invoice and the new `ETag` |
| 7 | Web | Shows "Se contabilizó la factura {número} con la partida {partida}." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.post` |

**E2: Wrong status** (at Step 3) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice posted, was voided or discarded; or it is `PENDIENTE_AUTORIZACION` with the differences its round was opened on (it waits for their authorisation; checked after the order's lock and the comparison), or `PENDIENTE_AUTORIZACION` billing no order (a bulk-recorded DTE, whose difference never changes): `409` with `params.status` |

**E3: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E4: The order is under revision** (at Step 3) `PAY_ORDER_UNDER_REVISION` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A revision of the order waits for its approval, read under the order's lock: `409` with `params.revision` (its number); nothing changes |
| 2 | Web | (stage 5) Says the revision waits, naming it |

**E5: No order** (at Step 3) `PAY_INVOICE_WITHOUT_ORDER` (BR-PAY-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice bills no order: one recorded in bulk from a received DTE that waited because its supplier has open orders it bills none of (`OPEN_ORDER_NOT_BILLED`, UC-INT-005 A3) and whose difference was rejected. There is no order to compare it with: `422`; nothing changes. Its way out is the discard (UC-PAY-015), after which its DTE is recorded again |

**E6: A check of the recording fails now, or the posting is refused** (at Step 5) as UC-PAY-012 E4, E5, E8 and (since slice 14c-1 stage b, a named advance applied at the posting) E10 (BR-PAY-023 with the rules UC-PAY-003 cites)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same codes, read now; nothing changes, the invoice stays `DIFERENCIA_RECHAZADA` and may be compared again or discarded (UC-PAY-015) |

#### Alternative Flows

**A1: It still differs** (at Step 5) (BR-PAY-022, ADR-0017 amendment 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Opens a new `SUPPLIER_INVOICE` round (`Approvals.submit`, by the caller; one step); sets the invoice `PENDIENTE_AUTORIZACION` with the round and the new differences' fingerprint; the earlier rounds stay `REJECTED` (or `WITHDRAWN`, A2) |

**A2: A waiting invoice whose differences changed** (at Step 4) (BR-PAY-023, user decision 2026-12-07 (b))

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its open round is withdrawn by the caller (`WITHDRAW` step, the round `WITHDRAWN`); then it posts as step 5 (the guard admits `PENDIENTE_AUTORIZACION` → `CONTABILIZADA` on a round the poster withdrew, and `supplier_invoice_posting_agrees` proves at commit that nothing differs) or waits again as A1 (`PENDIENTE_AUTORIZACION` → `PENDIENTE_AUTORIZACION`, the old round withdrawn by the same person); `V20261207235500__pay_compare_waiting_invoice` (TC-PAY-014-05..07) |
| 2 | Web | "Comparar con la orden" shows on a waiting invoice whose `differencesChanged` is true |
| 2 | Web | Shows "La factura {número} aún difiere de la orden; espera la autorización de sus diferencias." |

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/compare`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the invoice, `CONTABILIZADA` with its `entry` and `stockDate`, its `rounds` `[{ "status": "REJECTED" }]`; or `PENDIENTE_AUTORIZACION` with its `differences` and `rounds` `[{ "status": "OPEN" }, { "status": "REJECTED" }]`.

**Error codes:** `PAY_INVOICE_STATUS_INVALID` (409), `PAY_ORDER_UNDER_REVISION` (409), `PAY_INVOICE_WITHOUT_ORDER` (422), those of UC-PAY-012 E4, E5, E8 and E10, `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-014-01 | Compared after the revision, it posts | A rejected invoice at Q11.00 of an order at Q10.00; a revision to Q11.00 proposed, then approved | Compare while the revision is pending; after its approval | `409 PAY_ORDER_UNDER_REVISION` with `params.revision`; `200` `CONTABILIZADA` | Its round still `REJECTED`; the order `FACTURADA_PARCIAL`; no drift of the supplier's balance | api |
| TC-PAY-014-02 | Still different, it waits again | A rejected invoice; a revision that keeps the order's price, approved | Compare | `200` `PENDIENTE_AUTORIZACION` | Two rounds, the new `OPEN` first and the old `REJECTED` | api |
| TC-PAY-014-04 | A rejected invoice that bills no order (E5) | A bulk-recorded invoice waiting with `OPEN_ORDER_NOT_BILLED`, rejected | Compare; discard | `422 PAY_INVOICE_WITHOUT_ORDER`; `200` `DESCARTADA` | Nothing posted (test in `integrations`, `DteWaitingInvoiceApiTest`) | api |
| TC-PAY-014-03 | Status, version, permission | A waiting invoice (differences unchanged); a rejected one | Compare the waiting one; the rejected one with `If-Match: "0"`; as the reader | `409 PAY_INVOICE_STATUS_INVALID`; `412`; `403` | Nothing changes | api |
| TC-PAY-014-05 | A waiting invoice whose differences the approved revision removed posts (A2, user decision 2026-12-07 (b)) | A rejected invoice at Q11.00 of an order at Q10.00; another waiting at Q11.00; a revision to Q11.00 approved | Authorise and reject the waiting one; compare it with `If-Match: "0"`; compare it | `409 PAY_DIFFERENCES_CHANGED` twice; `412`; `200` `CONTABILIZADA`, version 2 | UC-PAY-002 answered `differencesChanged` true and no differences; its one round `WITHDRAWN` with `SUBMIT`, `WITHDRAW`; no excess; one `supplier_invoice.compare`; the rejected one compared posts too; no drift | api |
| TC-PAY-014-06 | Still different after the revision, it waits in a new round (A1, A2) | A rejected invoice; another waiting at Q12.00; a revision to Q11.00 | Compare the waiting one before the revision's approval; after it, authorise; compare; compare again; authorise as the approver | `409 PAY_INVOICE_STATUS_INVALID` with `PENDIENTE_AUTORIZACION`; `409 PAY_DIFFERENCES_CHANGED`; `200` `PENDIENTE_AUTORIZACION`; `409 PAY_INVOICE_STATUS_INVALID`; `200` `CONTABILIZADA` | Rounds `OPEN`, `WITHDRAWN` (the ordered price now Q11.00, `differencesChanged` false), then `APPROVED`, `WITHDRAWN`; no drift | api |
| TC-PAY-014-07 | The database's guards (A2) | A waiting invoice, as the owner role | Withdraw its round and leave it waiting on it; withdraw it and post it by another person; withdraw it and wait again on the same round; withdraw it and wait again on a new round with the same differences; the posting's proof with the round withdrawn | Each refused | The invoice still waits | api |
| TC-PAY-014-08 | Compare on screen after the revision (slice 12c stage 5, with TC-PUR-011-01 and TC-PUR-013-01) | A rejected invoice; its order's revision proposed | The accountant opens it while the revision is pending; after its authorisation, "Comparar con la orden", confirms | The revision named and "Comparar con la orden" disabled; then "Se contabilizó la factura {número} con la partida {partida}."; "Contabilizada" | — | e2e |
| TC-PAY-014-09 | Compared again, it posts with one set of assets (revision 19a stage 2) | An approved order of two laptops; one billed and posted; a second invoice of two more, waiting for the excess | Compare it while the first lives; void the first; compare it; compare it again | `409 PAY_INVOICE_STATUS_INVALID` and no asset; the first's asset `ANULADO`; `200` `CONTABILIZADA` with exactly two assets; `409` and still two | Three `fixed_asset.create` events in all (assets' `InvoiceAssetsWaitingApiTest`) | api |
| TC-PAY-014-10 | Compared again, it waits in a new round; authorised, one set (revision 19a stage 2) | A rejected invoice of two laptops above the order's price | Compare it; authorise it | `200` `PENDIENTE_AUTORIZACION` and no asset; `200` `CONTABILIZADA` with two assets | Two `fixed_asset.create` events | api |
