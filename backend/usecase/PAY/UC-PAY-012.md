### UC-PAY-012: Authorise an invoice's differences

**Goal:** Someone other than the recorder accepts the differences of an invoice with its order, and the invoice posts now.

**Description:** Posts a `PENDIENTE_AUTORIZACION` invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PAY-022, BR-PUR-009): under the invoice's lock it compares the invoice with its order again under the order's lock and, when the differences are those its round was opened on, approves the round (`Approvals.approve`), writes each line's authorised excess (its base quantity above its order line's pending, BR-PUR-004), and runs UC-PAY-003 steps 4, 5 and 8 to 11 under their locks: the supplier active, its ISR, IVA credit, credit limit and own accounts; the dimensions, products (active, for purchase) and line accounts; the accounts of the posting; then the entry `CO`, dated the invoice date (BR-PAY-012), the order's status from its posted invoices (BR-PUR-004) and the stock in, dated **the authorisation's business date** (BR-INV-011 as revised by the user 2026-12-07). The `CMP` number is not taken again. A bulk-recorded DTE (`OPEN_ORDER_NOT_BILLED`, UC-INT-005 A3) is authorised the same way and posts as the expense it was recorded as. The recorder never authorises, whoever submitted the round (BR-PAY-022, `segregationOfDuties(APPROVE, SUBMITTER)`), and the engine bars the round's submitter (BR-APR-002). An order under revision is held (user decision 2026-12-07 (a), BR-PUR-010): while a revision of the invoice's order is pending, the invoice is not authorised (E9), as no invoice of that order is recorded (UC-PAY-003 E20) or compared again (UC-PAY-014 E4); the revision is decided first. Stage 4 had let the authorisation through; the decision replaces that, so nothing posts on the order while its revision waits, and the revision's floor at approval (UC-PUR-013 E6) is a second line the API no longer reaches. Rejecting the differences (UC-PAY-013) and the discard (UC-PAY-015) are not held.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager (`LOG_GER`) or the administrator |
| Trigger | "Autorizar" on a waiting invoice's page (stage 5), confirms |

**Preconditions:** Permissions `supplier_invoice.read` and `supplier_invoice.approve`; the invoice is `PENDIENTE_AUTORIZACION`; the caller did not record it; its order (when it bills one) has no pending revision (user decision 2026-12-07).

**Postconditions (Success):** The invoice `CONTABILIZADA` with its entry, its stock date (today), `posted_at` and `posted_by` the caller, `version` one higher; its round `APPROVED` with the `APPROVE` step; each line's `authorized_excess`; the order's status and version as UC-PAY-003 step 10 sets them; the stock movements; the supplier's balance raised by the total; an `audit_event` `supplier_invoice.authorize` (INFO) with the number, the entry's number, the order and its new status, and the number of differences authorised; the ledger's `journal_entry.post`.

**Revision 19a stage 2 (BR-AST-007, BR-AST-005):** when the invoice posts here, its `ACTIVO_FIJO` lines' accounts are checked again as an active class's asset account with BR-PAY-009's checks (`FixedAssetIntake.assetAccountsAmong`; refused as at recording, `REFERENCE_NOT_ALLOWED` on `lines[n].accountId`), and after the invoice turns `CONTABILIZADA` their `PENDIENTE` assets are created in the same transaction (`FixedAssetIntake.created`, UC-AST-004), dated the invoice date; none exists while the invoice waits.

**Revision 14c-1 stage b (2026-12-11; BR-PAY-032, BR-PAY-046):** a waiting invoice that names an advance applies it only now: after the supplier's lock the advance is locked `FOR NO KEY UPDATE` and checked again as UC-PAY-003 E25 (its balance read now, so another invoice may have consumed it meanwhile: E10), and the posting applies `min(total, balance)` with UC-PAY-003's lines and withholding; `advance_applied` and `advance_isr` are written with the posting. The audit event adds `advanceApplied` and `advanceIsr`. Tested by TC-PAY-012-13 and TC-PAY-012-14.

**Rules:** BR-PAY-022, BR-PUR-009, BR-PUR-004, BR-INV-011, BR-PAY-001, BR-PAY-003, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012, BR-INV-017, BR-APR-002, BR-APR-005, BR-PAY-032, BR-PAY-046

**Prototype:** none: V136 refuses an invoice that differs from its order ("Diferencia de precio: revise y autorice la orden antes de facturar.", L13572). Deliberate difference (D4, c-34 b).

**Lock order:** the invoice `FOR NO KEY UPDATE` → the order → the supplier → (since slice 14c-1 stage b) the advance it names `FOR NO KEY UPDATE` → the dimensions `FOR SHARE` → the products (`fixInventory`) → the `CO` counter → `Postings.post` → the stock movements (the 12c list, "Design"). The round is written after the order's lock and before the posting.

**The excess, two invoices on one line** (reading of the 12c list, to be confirmed by the user): a line's excess is its base quantity above its order line's pending **as the authoriser saw it**, which already leaves out what other waiting invoices hold. On a line of 12 where A waits holding 6 and B bills 13, B's excess is 7; A, authorised after, still finds 6 pending (12 + 7 − 13) and posts, the order billed 19 against 12 + 7 (TC-PAY-012-02). Were A discarded instead, its 6 become pending again with no new authorisation: B's authoriser accepted billing 13 while 6 were held. Authorising on an order already `FACTURADA` keeps it `FACTURADA`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the invoice's page, reads "Diferencias con la orden" and clicks "Autorizar"; confirms |
| 2 | Web | Sends `POST /api/v1/supplier-invoices/{id}/authorize` with `If-Match` and no body |
| 3 | System | In one transaction locks the invoice; checks it is `PENDIENTE_AUTORIZACION`, then the version; refuses its recorder (E3) |
| 4 | System | Locks the order (when it bills one) and checks it has no pending revision (E9); locks the supplier; runs UC-PAY-003 step 4's checks on the supplier |
| 5 | System | Compares the invoice with its order again (BR-PUR-009, its own held quantities left out) and checks the differences' fingerprint is its round's (E6) |
| 6 | System | Reads the invoice's dimension values `FOR SHARE` and checks them, its products and its line accounts as UC-PAY-003 step 5 (E5); approves the round (`Approvals.approve`, BR-APR-002); writes each line's authorised excess |
| 7 | System | UC-PAY-003 step 8's checks and accounts (credit limit, system and supplier accounts, the products' inventory accounts fixed); posts the entry dated the invoice date (UC-PAY-003 step 9) |
| 8 | System | Sets the invoice `CONTABILIZADA` with its entry, stock date, `posted_at` and `posted_by` (the balance trigger raises the supplier's balance); sets the order's status (BR-PUR-004); brings the stock in dated today (UC-PAY-003 step 11) |
| 9 | System | Inserts the `audit_event`; answers `200` with the invoice and its new `ETag` |
| 10 | Web | Shows "Se autorizó y contabilizó la factura {número} con la partida {partida}." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.approve` |
| 2 | Web | A user without it sees no "Autorizar" |

**E2: Wrong status** (at Step 3) `PAY_INVOICE_STATUS_INVALID` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The invoice is not `PENDIENTE_AUTORIZACION` (posted, voided, rejected or discarded). Answers `409` with `params.status`; nothing changes |

**E3: The recorder** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PAY-022, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller recorded the invoice: `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes. The invoice's guard refuses it too |
| 2 | Web | (stage 5) "Autorizar" is disabled with "Usted registró esta factura" |

**E4: A check of the recording fails now** (at Steps 4, 6 and 7) `PAY_SUPPLIER_NOT_ACTIVE`, `PAY_WITHHOLDING_NOT_AVAILABLE`, `PAY_VAT_CREDIT_NOT_ALLOWED`, `PAY_CREDIT_LIMIT_EXCEEDED`, `PAY_SYSTEM_ACCOUNT_MISSING`, `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED`, `INV_PRODUCT_NOT_FOR_PURCHASE`, `INV_PRODUCT_KIND_CHANGED`, `VALIDATION_FAILED` (BR-PAY-022 with the rules UC-PAY-003 cites)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | What UC-PAY-003 answers for the same fault (E3 to E6, E10, E11, E16, E18, E19), read now: a supplier no longer active, a credit limit the total no longer fits (TC-PAY-012-05), an inactive dimension, product or line account (`VALIDATION_FAILED` on the stored field, as `lines[n].accountId`). Nothing is saved: the invoice still waits and its round stays open |

**E5: The posting is refused** (at Step 7) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, as UC-PAY-003 E12. The invoice date's month is held open while the invoice waits (BR-PER-005, UC-PER-003 E7), so `JRN_PERIOD_CLOSED` comes only from a month closed by a path the hold does not cover (TC-PAY-012-05 closes it as the owner); until slice 13's late posting the month must be reopened. Nothing is saved Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E6: The differences changed** (at Step 5) `PAY_DIFFERENCES_CHANGED` (BR-PAY-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The differences compared now are not those its round was opened on (their fingerprint): another invoice posted or was voided on the order line, or the order changed. Answers `409`; nothing is saved |
| 2 | Web | Reloads the invoice, whose differences show as they stand now, with "Comparar con la orden" in place of "Autorizar" and "Rechazar diferencia" (UC-PAY-002 answers `differencesChanged`) |
| 3 | User | Such an invoice can be neither authorised nor rejected (UC-PAY-013 E5). Since the user decision of 2026-12-07 (b) it is compared again (UC-PAY-014, TC-PAY-014-05, TC-PAY-014-06), as a rejected invoice is: it posts when it now matches the order, or waits in a new round; nobody retypes it. The comparison does not ask why the differences changed: an approved revision of the order (the decision's case), or another invoice of the order line posted or voided (TC-PAY-012-04). The discard (UC-PAY-015) stays open |

**E7: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` (also another company's invoice) |

**E8: The stock refuses the date, or waited too long** (at Step 8) `INV_MOVEMENT_BEFORE_LAST`, `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-003 E13 and E15: nothing is saved |

**E9: The order is under revision** (at Step 4) `PAY_ORDER_UNDER_REVISION` (BR-PUR-010, user decision 2026-12-07)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A revision of the invoice's order waits for its approval (UC-PUR-011), read under the order's lock: `409` with `params.revision` (its number); nothing changes, the round stays open (TC-PAY-012-07) |
| 2 | Web | "Autorizar" is disabled with "La orden {orden} tiene la revisión {n} pendiente" (UC-PAY-002 answers `orderPendingRevision`) |
| 3 | User | Once the revision is decided, authorises it: a rejected or withdrawn revision leaves its differences as they were; an approved one that changed them sends it to the comparison (E6) |

**E10: The advance can no longer be applied** (at Step 4, under the advance's lock; since slice 14c-1 stage b) `PAY_ADVANCE_NOT_ALLOWED` (422), `PAY_ADVANCE_STATUS_INVALID` (409) (BR-PAY-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PAY-003 E25 (and E26, `PAY_SUPPLIER_FISCAL_NOT_VERIFIED`, when the supplier's fiscal profile lost its verification), read now: most often `BALANCE`, another invoice having consumed it since the recording; nothing changes, the round stays open. The invoice is discarded (UC-PAY-015) and recorded again |

#### Alternative Flows

**A1: An authorised excess** (at Step 6) (BR-PUR-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line billing more than its order line's pending writes the difference as its `authorized_excess`; the order line's pending grows by it, and the order is `FACTURADA` once every line's posted quantity reaches its quantity (TC-PAY-012-02). The excess commits only with the invoice `CONTABILIZADA` and its round `APPROVED` in the same transaction: a deferred check, `supplier_invoice_line_excess_tg` (`V20261207235010`, db-reviewer W4 of stage 3; TC-PAY-003-43 breaks it) |

#### API Endpoint

`POST /api/v1/supplier-invoices/{id}/authorize`: synchronous. **`If-Match` required**, no body. `Idempotency-Key` not used: the version guards it.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the invoice with `status` `CONTABILIZADA`, `entry` `{ "number": "CO-2026-000007", "status": "POSTED" }`, `stockDate` today, `postedBy` the caller, `differences` `null` and `rounds` `[{ "number": 1, "status": "APPROVED", "steps": [SUBMIT, APPROVE] }]`.

**Error codes:** `PAY_INVOICE_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_DIFFERENCES_CHANGED` (409), `PAY_ORDER_UNDER_REVISION` (409), `PAY_ADVANCE_NOT_ALLOWED` (422, slice 14c-1), `PAY_ADVANCE_STATUS_INVALID` (409, slice 14c-1), `PAY_SUPPLIER_NOT_ACTIVE` (422), `PAY_WITHHOLDING_NOT_AVAILABLE` (422), `PAY_VAT_CREDIT_NOT_ALLOWED` (422), `PAY_CREDIT_LIMIT_EXCEEDED` (422), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` (422), `INV_PRODUCT_NOT_FOR_PURCHASE` (422), `INV_PRODUCT_KIND_CHANGED` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-012-01 | The authorisation posts the invoice that day | A waiting invoice dated yesterday (a price difference) | Authorise as the approver | `200` `CONTABILIZADA`, version 2, `stockDate` today, `postedBy` the approver, the round `APPROVED`, no differences | The entry dated the invoice date; the movement dated today; the supplier's balance the total; drift empty; the order `FACTURADA_PARCIAL`; one `supplier_invoice.authorize`; voided afterwards as any invoice, the order `APROBADA` again | api |
| TC-PAY-012-02 | An authorised excess bills above the order line | An order of 12 units and an expense line | An invoice of 13 units, authorised; then the expense line at its price; then the first voided | `QUANTITY` with `pending` 12000; `authorizedExcess` 1000; `FACTURADA_PARCIAL`, then `FACTURADA`, then `FACTURADA_PARCIAL` | UC-PUR-002 answers `invoicedQuantity` 13000 and `authorizedExcess` 1000 | api |
| TC-PAY-012-03 | The recorder never authorises; the permission is approve | A user with `supplier_invoice.post` and `.approve` records it | Authorise as that user; as the accountant; as the approver | `422 APR_SEGREGATION_OF_DUTIES` with `step` `APPROVE` and `role` `SUBMITTER`; `403` with `supplier_invoice.approve`; `200` | Nothing changed by the refusals; the round open | api |
| TC-PAY-012-04 | The differences changed since the round opened (E6) | A posted invoice of 2 units; a waiting one of 11 against a pending of 10 | Void the first; authorise and reject the second; discard it | `409 PAY_DIFFERENCES_CHANGED` twice; the discard `200` | UC-PAY-002 answers an empty `differences`; nothing saved by the refusals; drift empty | api |
| TC-PAY-012-05 | The recording's checks run again | A waiting invoice of a supplier with a credit limit below its total; another waiting invoice whose month is closed as the owner | Authorise each | `422 PAY_CREDIT_LIMIT_EXCEEDED` with `limit`; `409 JRN_PERIOD_CLOSED` | Each still waits with its round open | api |
| TC-PAY-012-06 | Status, version, tenant and the void | A posted invoice; a waiting one | Authorise the posted one; the waiting one with `If-Match: "0"`, without it, a random id, as another company's approver; void the waiting one | `409 PAY_INVOICE_STATUS_INVALID` with `CONTABILIZADA`; `412`; `428`; `404` twice; the void `409 PAY_INVOICE_STATUS_INVALID` | | api |
| TC-PAY-012-07 | Held while the order's revision is pending (E9, user decision 2026-12-07) | A rejected invoice of an order; another waiting on line 1; a revision proposed | Authorise the waiting one; withdraw the revision; authorise it again | `409 PAY_ORDER_UNDER_REVISION` with `params.revision` 1; the withdrawal `200`; `200` `CONTABILIZADA` | UC-PAY-002 answered `orderPendingRevision` 1 and `differencesChanged` false meanwhile; the invoice still waited (test with TC-PUR-013-04) | api |
| TC-PAY-012-08 | Authorise on screen (slice 12c stage 5) | An invoice the accountant records above its order's price | The accountant opens it; the logistics manager "Autorizar", confirms | No "Autorizar" for the accountant; "Se autorizó y contabilizó la factura {número} con la partida {partida}."; "Contabilizada" | "Diferencias con la orden" gone | e2e |
| TC-PAY-012-09 | Its fixed assets when it posts (revision 19a stage 2, BR-AST-005) | An approved order with an `ACTIVO_FIJO` line of two units; an invoice billing it above the order's price on a class's asset account, waiting | Record it; authorise it | No asset asked while it waits; at the authorisation `purchasing.api.FixedAssetIntake.created` once, with its line of two units (UC-PAY-014's comparison again posts through the same step) | Purchasing's stub intake records the calls | api |
| TC-PAY-012-11 | Its month closed since it was recorded (slice 13b, BR-JRN-018) | An invoice dated the last day of last month, waiting; that month closed (by force: a person's close waits for it) | Authorise it | `200` `CONTABILIZADA` | Its entry dated today, its `document_date` and the invoice date the invoice's | api |
| TC-PAY-012-12 | A waiting invoice with IDP posts it when authorised (slice 17-rest stage 5, BR-TAX-030) | `FUEL_IDP` named (the tests' 612010128); an approved order of p1 at Q10.00 | Record six units at Q11.00 with `idp` 500; authorise it as another person | `201` `PENDIENTE_AUTORIZACION` with total 7100 and no balance; `200` `CONTABILIZADA` | Its entry: the line's base, 612010128 500, the IVA, payables 7100; the balance 7100, no drift | api |
| TC-PAY-012-10 | Its fixed assets with the real intake (revision 19a stage 2, BR-AST-005) | An approved order of a `GASTO` line and two laptops; an invoice billing the laptops above the order's price, as its line 2, waiting | Read its assets; authorise it; authorise it again | None while it waits; `200` `CONTABILIZADA` with two `PENDIENTE` assets of line 2, dated the invoice date, their costs summing to the line's base; `409 PAY_INVOICE_STATUS_INVALID` | Two `fixed_asset.create` events, no more (assets' `InvoiceAssetsWaitingApiTest`) | api |
| TC-PAY-012-13 | A waiting invoice applies its advance when it posts (revision 14c-1 stage b) | An approved order of a `GASTO` of 15 000; an advance of 10 000 | Record 20 000 billing it, naming the advance; authorise it | `201` waiting with `advance.applied` 0; `200` `CONTABILIZADA` | The advance's balance 10 000 while it waits, 0 after; `payable` 10 000; no drift | api |
| TC-PAY-012-14 | Its advance consumed meanwhile (E10) | That waiting invoice; another invoice applying the whole advance | Authorise it | `422 PAY_ADVANCE_NOT_ALLOWED` `BALANCE` | Still `PENDIENTE_AUTORIZACION` | api |
