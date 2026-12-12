### UC-PAY-025: Complete an electronic supplier payment's bank reference

**Goal:** The treasurer or the accountant gives, once an ACH or electronic payment is posted, the number and the lot the bank answered, or corrects them until the bank reconciliation takes the payment.

**Description:** Designed and built with slice 14b stage 1 (2026-12-11; gap G-05 of the 14-rest list, BR-PAY-029, BR-TRE-018). Sets or changes the bank reference (1 to 40 letters, digits, dashes, slashes and spaces) and the bank's lot (optional, the same format; null clears it) of a `CONTABILIZADO` supplier payment by `ACH` or `ELECTRONICO`. The bank answers them after the payment is made, so UC-PAY-008 lets such a payment be prepared without them (A6). The reference is claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018): once per bank account and kind of voucher among the live documents of every module; the old one is released. It records who set it and when, audits the old and the new values, and freezes from the first match of the payment's entry in a bank reconciliation, open or closed (BR-PAY-029). The entry keeps what it posted; the reconciliation's book item shows the new reference and the lot (UC-TRE-021). A cheque's number and a legacy transfer's reference never change. It is not a decision on the payment, so its preparer may complete it. UC-PAY-024's twin for the supplier payments.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant |
| Trigger | "Completar referencia bancaria" (or "Cambiar referencia") on a posted ACH or electronic payment's page; types the reference and the lot; confirms |

**Preconditions:** Permissions `payment.read` and `payment_reference.update`; the payment is `CONTABILIZADO` and by `ACH` or `ELECTRONICO`.

**Postconditions (Success):** `reference`, `reference_key`, `bank_lot`, `reference_set_at` and `reference_set_by` set, `version` one higher; the registry's row of the old reference released and one of the new claimed; an `audit_event` `supplier_payment.reference` (INFO) with the number and the old and the new reference and lot.

**Rules:** BR-PAY-029, BR-PAY-016, BR-TRE-018

**Prototype:** none (V231 keeps the bank reference typed at payment; the late reference is the user's R-23 c, widened to the supplier payments by the 14-rest list, gap G-05).

**Lock order:** the payment `FOR NO KEY UPDATE`, then its entry `FOR NO KEY UPDATE` (`Postings.lockEntry`: a match takes the entry `FOR SHARE`, so a match and a change serialise), then the reconciliation read of the entry, then the registry's rows (the old one's release, the new one's insert under its unique index).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Completar referencia bancaria"; types "Referencia" and, optionally, "Lote"; confirms |
| 2 | Web | Sends `PATCH /api/v1/supplier-payments/{id}/bank-reference` with `{ "reference": "…", "lot": "…" }` and `If-Match` |
| 3 | System | Checks `payment.read`; validates the body; in one transaction locks the payment; checks it is `CONTABILIZADO` (E3), by `ACH` or `ELECTRONICO` (E7), then the version (E4) |
| 4 | System | Locks the payment's entry; asks `BankReconciliations` whether it is matched (E5) |
| 5 | System | Claims the reference on the payment's bank account as the method's kind, releasing the old one (E6); writes the reference, its key, the lot, `reference_set_at` (the clock) and `reference_set_by`; the audit event |
| 6 | System | Answers `200` with the payment (UC-PAY-007) and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment_reference.update`, then `payment.read`). **E2: Invalid body** `VALIDATION_FAILED`: `REQUIRED` (`reference`), `INVALID_FORMAT` (characters), `TOO_LONG` (over 40), `UNKNOWN_FIELD`. **E3: Wrong status** `PAY_PAYMENT_STATUS_INVALID` (409) with `params.status`: the payment is not posted. **E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`. **E5: Frozen** `PAY_REFERENCE_FROZEN` (BR-PAY-029): `409`; the entry was matched in a bank reconciliation, open or closed. **E6: Duplicate** `TRE_REFERENCE_DUPLICATE` (BR-TRE-018): `409` with `params.documentType` and `params.documentId` of the live document that holds it; the registry's partial unique index backs it. **E7: Not an electronic payment** `PAY_REFERENCE_METHOD` (BR-PAY-029): `422` with `params.method`; a cheque's number and a transfer's reference never change. Nothing changes after any of them.

#### Alternative Flows

**A1: The same reference again** (at Step 5): the payment already holds the key, so the registry keeps its row; only the lot and `reference_set_*` change (and the audit event records it).

#### API Endpoint

`PATCH /api/v1/supplier-payments/{id}/bank-reference` (`updateSupplierPaymentBankReference`): synchronous. **`If-Match` required.** Body `{ "reference": "ACH-20270112-0041", "lot": "L-118" }`.

**Sample Response** `200`, `ETag: "4"`: the payment as UC-PAY-007 shows it, with `reference`, `bankLot`, `referenceSetAt` and `referenceSetBy`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_PAYMENT_STATUS_INVALID` (409), `PAY_REFERENCE_FROZEN` (409), `TRE_REFERENCE_DUPLICATE` (409), `PAY_REFERENCE_METHOD` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-025-01 | Complete on screen | A posted `ACH` payment with no reference | The treasurer completes the reference and the lot on the payment's page | The page shows them | The dialog then offers "Cambiar referencia" | e2e |
| TC-PAY-025-02 | Set and change | A posted `ACH` payment with none | Set R1 with lot L1; change to R2 with no lot | `200` each | `reference_set_by` and `reference_set_at`; one `supplier_payment.reference` event each with the old and the new values; `version` rises; R1's registry row released, R2's live; `bankLot` null after the second | api |
| TC-PAY-025-03 | Unique per bank account and kind | A live bank movement or payment holding `ACH` R on the payment's bank account | Set R; set R on a payment of another bank account | `409 TRE_REFERENCE_DUPLICATE` with the holder's type and id; `200` | Nothing changes on the refusal | api |
| TC-PAY-025-04 | Frozen once matched | A posted `ELECTRONICO` payment whose entry a reconciliation matches | Change the reference | `409 PAY_REFERENCE_FROZEN` | Unchanged | api |
| TC-PAY-025-05 | Refusals | A pending `ACH` payment; a voided one; a posted cheque; a posted `TRANSFERENCIA` | Set on each; no `reference`; 41 characters; a bad character in the lot; `status` in the body; as the finance manager (no `payment_reference.update`); `If-Match: "0"`; none; another tenant's id | `409` twice; `422 PAY_REFERENCE_METHOD` twice; `400`s; `403`; `412`; `428`; `404` | Nothing changes after each | api |
| TC-PAY-025-06 | The reconciliation's book item | A posted `ACH` payment with no reference, a bank statement of its month | `GET /bank-statements/{id}/book-items` before and after the reference and lot are given | `bankReference` and `lot` null, then the new ones | The entry's own reference unchanged (the payment's number) | api |
| TC-PAY-025-07 | The database's guard | A posted `ACH` payment; a posted cheque | As the application role: change the cheque's reference; the `ACH` payment's reference with `reference_set_at` null; its lot on a pending payment | Each refused by `supplier_payment_guard` or `supplier_payment_reference_set_ck` | | api |

---
