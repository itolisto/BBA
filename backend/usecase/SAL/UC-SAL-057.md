### UC-SAL-057: Reconcile a held invoice

**Goal:** The commercial manager lifts the hold of an associate's invoice by saying, with a reason, how the money paid outside the batch is split between Abarrotes and Souvenirs, or in how many instalments a Souvenirs part that has no version in range is paid.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-047, BR-SAL-046; V270's "Conciliar su distribución" and "Requiere conciliación", L28787, L28807; the user's decision "T-AR holds", 2026-12-14: a person reconciles it with a reason). The invoice is held (BR-SAL-047) while an ordinary receipt, an advance, a customer note's abono or a credit or debit note touches it after the plan, or while its Souvenirs wait for want of a version, an amount in range or a first or second purchase. The reconciliation is stored as a row of `sale_store_credit_reconciliation` with a `fingerprint` of the outside movements at that moment, so a **later** outside movement holds the invoice again. It never changes a movement, the sale or its split. A mixed invoice (`other` above 0) has nothing to reconcile (`OTHER` is never liftable): it stays out of the batch and is collected by ordinary receipts (UC-SAL-009), the user's decision of the same date; a voided invoice is not a candidate at all. Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager (`store_credit.prepare`) |
| Trigger | "Conciliar" on a held invoice in the holds of "Condensado para RR. HH." (UC-SAL-050); chooses the kind, fills the amounts or the instalments and the reason; confirms |

**Preconditions:** Permission `store_credit.prepare`. The sale is a live certified `CREDITO` sale of a `SOCIO` with its plan, whose first month is not after the current one, held (whole for the two outside kinds, its Souvenirs for the other two) and with `other` 0.

**Postconditions (Success):**

- A `sale_store_credit_reconciliation` row (`sale_id`, `kind`, `groceries_outside`, `souvenirs_outside`, `instalments`, `fingerprint`, `reason`, who and when), never changed or deleted.
- For `OUT_OF_RANGE` and `THIRD_PURCHASE`, the plan's `instalments` set (once; the matrix and the turn stay `null`: the term is the person's, shown "Plazo anterior" in the ledger, BR-SAL-049).
- The plan's `version` one higher (by 1); an `audit_event` `sale_store_credit.reconcile` (INFO) with the sale's number, the kind, the amounts or instalments and the reason.

**Rules:** BR-SAL-047, BR-SAL-046, BR-APR-005

**Prototype:** V270 `PlanillaBBA`: "Requiere conciliación" when the programmed invoice changed (L28787) and "Conciliar su distribución" when a payment exists outside the batch (L28807). V270 has no reason, no fingerprint and no list of reconciliations. Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

**Lock order:** the plan row `FOR UPDATE` (the sale and the customer are not locked: no balance changes).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Conciliar" on a held invoice. The dialog shows the invoice, its Abarrotes and Souvenirs, the outside movements (each receipt, advance, note, with its date and amount) and asks for the kind the hold allows: the outside split (`groceriesOutside`, `souvenirsOutside`, adding to the outside total) or the instalments (1 to 120); and the reason (5 to 500 characters). Confirms |
| 2 | Web | Sends `POST /api/v1/sales/{id}/store-credit/reconcile` with `If-Match` (the plan's version) and the body |
| 3 | System | Validates `If-Match` (E4) and the body: `kind` one of `OUTSIDE_PAYMENT`, `CHANGED`, `OUT_OF_RANGE`, `THIRD_PURCHASE`; `groceriesOutside` and `souvenirsOutside`, when sent, whole cents from 0; `instalments`, when sent, a whole number from 1 to 120; `reason` 5 to 500 after trimming; no other field (E2) |
| 4 | System | In one transaction locks the plan row (an unknown sale, or one with no plan, is E5) and checks the version (E4); computes the sale as the preview does for today's month (UC-SAL-050: a voided, uncertified, payroll-recovered or not yet falling due sale is not there, E3 `NOT_HELD`) |
| 5 | System | For `OUTSIDE_PAYMENT` and `CHANGED`: the sale must have a whole-invoice hold and none of its reasons may be `OTHER` (E3 `NOT_HELD`, `NOT_LIFTABLE`); both amounts are required, each from 0 up to its part of the sale (`groceries`, `souvenirs` of the plan) and no `instalments` (E3 `AMOUNTS`), the two adding to the money collected outside the batches (E3 `OUTSIDE_TOTAL`; for `CHANGED`, at most that); the kind need not be the hold's own reason: either lifts every outside movement the sale has. For `OUT_OF_RANGE` and `THIRD_PURCHASE`: the sale must have no whole hold (E3 `WHOLE_HOLD`), its Souvenirs must be held (E3 `NOT_HELD`: an `instalments` already set leaves none) and `instalments` from 1 to 120 with no amounts (E3 `INSTALMENTS`); the Souvenirs reason need not be the kind's own (a `NO_MATRIX` hold is lifted by either). The reconciliation is stored with the `fingerprint` of the sale's outside movements and changes (their kinds, ids and amounts); the two instalment kinds also set the plan's `instalments` |
| 6 | System | Raises the plan's version by 1, inserts the `audit_event`. Commits |
| 7 | System | Answers `200` with `saleId`, `saleNumber`, `kind`, `planVersion`, `instalments`, `groceriesOutside` and `souvenirsOutside` and the `ETag` of the new version |
| 8 | Web | Shows "Se concilió la factura {VTA}." and the invoice leaves the holds, or stays with the reasons left |

#### Error Flows

**E1: No permission** (before Step 3) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.prepare`.

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-047): a `kind` missing or unknown, a `reason` missing, under 5 or over 500 characters, amounts negative or not whole, `instalments` outside 1 to 120, an unknown field: `400` with `fieldErrors`.

**E3: Nothing to reconcile, or it does not fit** (at Steps 4 and 5) `SAL_STORE_CREDIT_HOLD_INVALID` (BR-SAL-047): `422` with `params.reason`: `NOT_HELD` (the sale is not among the candidates, or has no hold of the kind's class, or its Souvenirs hold is already lifted), `NOT_LIFTABLE` (the whole hold includes `OTHER`), `WHOLE_HOLD` (an instalments kind on an invoice held whole), `AMOUNTS` (an outside kind with an amount missing, above its part of the sale, or with `instalments`), `OUTSIDE_TOTAL` (the two amounts do not add to the money collected outside the batches, for `OUTSIDE_PAYMENT`; above it, for `CHANGED`), `INSTALMENTS` (an instalments kind with no `instalments`, or with an amount).

**E4: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT` (`412` with `params.current`, the plan changed meanwhile: another reconciliation; a new movement does not change it), [api] `VERSION_REQUIRED` (`428`, before the body is read).

**E5: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND`: `404` for an unknown sale, one with no plan (a cash sale, another segment) or another company's (ADR-0004).

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`.

#### Alternative Flows

**A1: An outside payment split** (at Step 5) (BR-SAL-047, BR-SAL-048): an associate paid Q300.00 at the till for an invoice of Abarrotes Q1,500.00 and Souvenirs Q1,000.01 in 3 instalments: the manager states `groceriesOutside` 20000 and `souvenirsOutside` 10000. From then the batch collects Abarrotes 130000 and the Souvenirs lines less 10000 taken from the oldest one first (33334 becomes 23334): each group's outside money is taken from its lines oldest first, never changing the schedule. The amounts need not add up to the movements' total: the manager's split is the record, bounded by each group's part of the sale and, in the figures, by what the invoice still owes (UC-SAL-050).

**A2: A changed invoice** (at Step 5) (BR-SAL-047): a live sale note dated after the sale holds the invoice (`CHANGED`); the manager states the split of what was settled outside, possibly `0` and `0`, and the reconciliation's fingerprint covers the note.

**A3: The hold comes back** (at Step 5) (BR-SAL-047): the `fingerprint` is of the movements of that class; if another ordinary receipt, note or application is recorded or voided later, the current fingerprint differs from the latest reconciliation's and the invoice is held again; a new reconciliation is then needed. Earlier reconciliations stay as history.

**A4: Both classes held** (at Step 5): the fingerprint is of all the outside movements and changes of the invoice, so one reconciliation of either outside kind covers both at that moment.

**A5: The database keeps the reconciliation** (at Step 5) [api]: the row is inserted only for a live store-credit sale of the same customer, never changed or deleted, with its amounts at least 0, its instalments 1 to 120, its kind's fields only and a reason of 5 to 500 characters; the plan's instalments set once. TC-SAL-057-07 breaks the amounts, the instalments, the kind's fields, the reason, the plan's group, the plan's foreign key and the plans' instalments as the owner role (the database holds no same-customer check: the row names its plan by a foreign key), and TC-SAL-057-08 the update and the delete as the owner role.

#### API Endpoint

`POST /api/v1/sales/{id}/store-credit/reconcile`: synchronous. **`If-Match` required** (the plan's version, `sale_store_credit.version`, which UC-SAL-049 returns as each item's `version` and UC-SAL-050 as each hold's `planVersion`). `Idempotency-Key` not used: the version guards it (a repeat finds the plan at a higher version). Body `{ kind, groceriesOutside?, souvenirsOutside?, instalments?, reason }` (cents and months). The path is the sale's id; the plan's version is the `planVersion` of UC-SAL-050's hold.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "kind": "OUTSIDE_PAYMENT", "groceriesOutside": 20000, "souvenirsOutside": 10000, "reason": "Pagó Q300.00 en caja; se reparte según su recibo." }
```

**Sample Response** `200`, `ETag: "2"`

```json
{ "saleId": "0193…", "saleNumber": "VTA-2026-000117", "kind": "OUTSIDE_PAYMENT", "planVersion": 2,
  "instalments": null, "groceriesOutside": 20000, "souvenirsOutside": 10000 }
```

**Error codes:** `SAL_STORE_CREDIT_HOLD_INVALID` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-057-01 | A hold reconciled on screen | The commercial manager; the seed's sale of `DEMO-0001` (`190_demo_store_credit_sale.sql`) with an ordinary receipt of Q300.00 the spec records as the treasurer | Opens the holds of "Condensado para RR. HH.", the invoice with "Pago fuera de planilla"; "Conciliar": the split and the reason; confirms | "Se concilió la factura {VTA}."; the invoice leaves the holds and the associate's figures show what is left | The tiles change by what the outside money took; a second ordinary receipt on the invoice puts it back in the holds | e2e |
| TC-SAL-057-02 | An outside payment holds the invoice until it is reconciled (A1, BR-SAL-047, BR-SAL-048; with TC-SAL-057-05) | A sale of `DEMO-T001` (AB 100000, SO 40000 in 4 instalments) with an ordinary receipt of 30000 | `GET` the preview; `POST` `OUTSIDE_PAYMENT` 20000 and 10000 with the plan's version; `GET`; a second ordinary receipt of 5000; `GET` | `200`; `200` with `planVersion` 2; `200` | The hold `OUTSIDE_PAYMENT`, part `WHOLE`, and no associate; after the reconciliation no hold and the associate's `groceries` 80000, `souvenirs` 0; one reconciliation row; after the second receipt the hold again | api |
| TC-SAL-057-03 | A fiscal note after the sale holds the invoice as `CHANGED` until it is reconciled (A2, BR-SAL-047) | The two associates; an authorised credit note on the second associate's sale (a requester and an authoriser who differ); later an authorised debit note on the first associate's | `GET` the preview; `POST` `CHANGED` with 6000 outside; with 0 and 0; `GET`; the debit note; `GET`; `POST` `CHANGED` with 0 and 0; `GET`; a second debit note; `GET` | `200`; `422 SAL_STORE_CREDIT_HOLD_INVALID` | Each invoice is held `CHANGED` (`part` `WHOLE`, `liftable` true) and out of the figures; an outside amount above what the plan allows answers `params.reason` `OUTSIDE_TOTAL`; the reconciliation answers `kind` `CHANGED`, and the associate is sent what the invoice still owes (15000 after the credit note, 110000 after the debit note's reconciliation); a later note holds the invoice again, and two reconciliations are stored | api |
| TC-SAL-057-04 | Instalments by hand (`THIRD_PURCHASE`) | `DEMO-T003` with three credit sales of Souvenirs 40000 each | `GET` the preview; `POST` `THIRD_PURCHASE` with `instalments` 5; `GET`; the same again | `200`; `200`; `200`; `422 SAL_STORE_CREDIT_HOLD_INVALID` | The third sale held `THIRD_PURCHASE`, part `SOUVENIRS`, the first two's instalments in the figures (30000); after the reconciliation the plan's `instalments` 5 and the associate's `souvenirs` 38000, no hold | api |
| TC-SAL-057-05 | The hold comes back (A3, BR-SAL-047) | The sale of TC-SAL-057-02 reconciled | A second ordinary receipt | The preview holds it `OUTSIDE_PAYMENT` again | Covered by the last step of TC-SAL-057-02 | api |
| TC-SAL-057-06 | What cannot be reconciled (E3) | A sale that is not held | `POST` `OUTSIDE_PAYMENT` 0 and 0; after an ordinary receipt of 5000, `groceriesOutside` 6000 and then above the sale's Abarrotes | `422 SAL_STORE_CREDIT_HOLD_INVALID` `NOT_HELD`; `422` `OUTSIDE_TOTAL`; `422` `AMOUNTS` | Nothing saved | api |
| TC-SAL-057-07 | The database keeps the reconciliation (A5, BR-SAL-047) | The two associates' plans; one reconciliation made through the API | As the owner role: a kind outside the four; negative outside amounts; instalments 0 and 121; amounts with `THIRD_PURCHASE` or instalments with an outside kind; a missing amount; a reason of 4 or 501 characters or one with a leading blank; an outside amount above the plan's group; instalments for a plan with no Souvenirs; a sale with no plan; an update and a delete of a reconciliation; a change of a plan's instalments or split | Each statement is refused by the database | The refusals are `sale_store_credit_reconciliation_kind_ck`, `_groceries_ck`, `_souvenirs_ck`, `_instalments_ck`, `_shape_ck`, `_reason_ck`, `what was settled outside is at most the plan's group`, `instalments only for a plan with Souvenirs`, `sale_store_credit_reconciliation_plan_fk`, `a reconciliation is never changed or deleted`, `the Souvenirs plan is set once` and `the split, the customer and the first month never change` | api |
| TC-SAL-057-08 | Versions, permission, body, and the database (E1, E2, E4) | A held sale | `If-Match: "99"`; no header; a user with `store_credit.post` only; a `reason` of 3 characters; as the owner role an `UPDATE` and a `DELETE` of a reconciliation | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED`; `403 AUTH_FORBIDDEN`; `400`; refused | One reconciliation row after the good request | api |

---
