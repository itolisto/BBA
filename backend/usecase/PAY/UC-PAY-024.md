### UC-PAY-024: Complete a payment to SAT's BancaSAT reference

**Goal:** The treasurer or the accountant gives, once the payment is posted, the number BancaSAT answered, or corrects it until the bank reconciliation takes the payment.

**Description:** Sets or changes the BancaSAT reference (1 to 40 letters, digits, dashes, slashes and spaces) of a `CONTABILIZADO` payment to SAT. The reference is optional when the payment is prepared (UC-PAY-020): BancaSAT gives its number when the payment is made at the bank, after the approval (R-23 c). It is unique per bank account among the live documents' `BANCASAT` references, claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) since slice 14b (until then per company among the payments not `RECHAZADO`); the old one is released. It records who set it and when, audits the old and the new values, and freezes from the first match of the payment's entry in a bank reconciliation (BR-PAY-029): a closed or open reconciliation that holds the entry asks `treasury.api.BankReconciliations`. It is not a decision on the payment, so its preparer may complete it.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant |
| Trigger | "Completar referencia bancaria" on a posted payment to SAT's page; types the reference; confirms |

**Preconditions:** Permissions `payment.read` and `payment_reference.update`; the payment is `CONTABILIZADO`.

**Postconditions (Success):** `reference`, `reference_set_at` and `reference_set_by` set, `version` one higher; an `audit_event` `sat_payment.reference` (INFO) with the number and the old and the new reference.

**Rules:** BR-PAY-029, BR-PAY-027

**Prototype:** none (V231 keeps the bank reference typed at payment; the late reference is the user's R-23 c).

**Revision 14h** (2026-12-11): served for every kind of payment to SAT (BR-PAY-030's too); nothing in it reads the kind.

**Lock order:** the payment `FOR NO KEY UPDATE`, then (since slice 14b) its entry `FOR NO KEY UPDATE` (`Postings.lockEntry`), so a match, which takes the entry `FOR SHARE`, waits or is seen, then the reconciliation read of the entry, then the registry's row.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Completar referencia bancaria" (or "Cambiar referencia"); types the reference; confirms |
| 2 | Web | Sends `PATCH /api/v1/sat-payments/{id}/bank-reference` with `{ "reference": "…" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the payment; checks it is `CONTABILIZADO`, then the version |
| 4 | System | Locks the payment's entry; asks `BankReconciliations` whether it is matched (E5); claims the reference in the registry, releasing the old one (E6) |
| 5 | System | Writes the reference, `reference_set_at` (the clock) and `reference_set_by`; the audit event |
| 6 | System | Answers `200` with the payment and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment_reference.update`). **E2: Invalid body** `VALIDATION_FAILED`: `REQUIRED`, `INVALID_FORMAT` (characters), `TOO_LONG` (over 40), `UNKNOWN_FIELD`. **E3: Wrong status** `PAY_SAT_PAYMENT_STATUS_INVALID` (409): the payment is not posted. **E4: Stale or missing version, not found** [api]. **E5: Frozen** `PAY_REFERENCE_FROZEN` (BR-PAY-029): `409`; the entry was matched in a bank reconciliation. **E6: Duplicate** `PAY_SAT_REFERENCE_DUPLICATE` (BR-PAY-027): `409` with `params.payment` (the other payment's number); the registry's partial unique index backs it (BR-TRE-018).

#### Alternative Flows

none.

#### API Endpoint

`PATCH /api/v1/sat-payments/{id}/bank-reference`: synchronous. **`If-Match` required.** Body `{ "reference": "BSAT-20270112-8841" }`.

**Sample Response** `200`, `ETag: "4"`: the payment as UC-PAY-019 shows it, with `reference`, `referenceSetAt` and `referenceSetBy`.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_SAT_PAYMENT_STATUS_INVALID` (409), `PAY_REFERENCE_FROZEN` (409), `PAY_SAT_REFERENCE_DUPLICATE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-024-01 | Complete on screen | A posted payment to SAT with no reference | The treasurer completes the reference | The page shows it | The change dialog offers "Cambiar referencia" | e2e |
| TC-PAY-024-02 | Set and change | A posted payment with none | Set; change | `200` each | `reference_set_by` and `reference_set_at`; one `sat_payment.reference` event each with the old and the new values; `version` rises | api |
| TC-PAY-024-03 | Unique per bank account, and freed by a rejection | A live payment with reference R; a rejected one with R2 (both on bank account A) | Set R on another posted payment of A; set R2; set R on a posted payment of bank account B | `409 PAY_SAT_REFERENCE_DUPLICATE` with the other number; `200`; `200` | The registry's index refuses a second live row written as the owner role (since slice 14b; `sat_payment_reference_uq` dropped) | api |
| TC-PAY-024-04 | Frozen once matched | A posted payment whose entry a reconciliation matches | Change the reference | `409 PAY_REFERENCE_FROZEN` | Unchanged | api |
| TC-PAY-024-06 | The reconciliation's book item | A posted payment to SAT, a bank statement of its month | `GET /bank-statements/{id}/book-items` before and after the reference is given | The item's document type `SAT_PAYMENT`, `party` `SAT`, `bankReference` null, then BancaSAT's reference | The amount is the payment's total, negative | api |
| TC-PAY-024-05 | Refusals | A pending payment; a voided one | Set on each; no body field; 41 characters; a bad character; `status` in the body; as the finance manager (no `payment_reference.update`); `If-Match: "0"`; none; another tenant's id | `409` twice; `400`s; `403`; `412`; `428`; `404` | Nothing changes after each | api |

---
