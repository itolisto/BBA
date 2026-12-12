### UC-PAY-021: Approve a payment to SAT

**Goal:** A finance manager who did not prepare the payment approves it, which posts it.

**Description:** Approves a `PENDIENTE_APROBACION` payment to SAT (`Approvals.approve`; the preparer cannot, BR-APR-002) and, in the same transaction, posts one entry of type EG, origin PURCHASING, document `SAT_PAYMENT`, dated the payment date (today in the current month when that month is closed, BR-JRN-018): one debit line per account the payment's withholdings credited (normally the role `ISR_WITHHELD`'s, each with the sum of its withholdings, no dimension) and one credit line of the total on the bank account's ledger account, which must be the one read when the payment was prepared. It marks the bank account as having movements (BR-TRE-008) and the withholdings `PAGADA_SAT`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" on a pending payment's page; confirms |

**Preconditions:** Permissions `payment.read` and `payment.approve`; the payment is `PENDIENTE_APROBACION`.

**Postconditions (Success):** Status `CONTABILIZADO`, `entry_id` set; the round `APPROVED`; the withholdings `PAGADA_SAT`; the bank account's `has_movements` set; an `audit_event` `sat_payment.approve` (INFO) with the number, the total and the entry; the ledger's `journal_entry.post`.

**Rules:** BR-PAY-027, BR-PAY-030, BR-APR-002, BR-TRE-008, BR-JRN-004, BR-JRN-018

**Prototype:** none (V136 posts at once, against legacy 2106).

**Revision 14h** (2026-12-11): A1, the approval of a payment of the kind `IMPUESTO`.

**Lock order:** the payment, its round, the withholdings in id order, the bank account (`BankAccounts.markUsed`), then `Postings.post`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the payment, clicks "Aprobar", confirms the total |
| 2 | Web | Sends `POST /api/v1/sat-payments/{id}/approve` with `If-Match` |
| 3 | System | Locks the payment by its id; checks it is `PENDIENTE_APROBACION`, then the version |
| 4 | System | `Approvals.approve` (BR-APR-002, closes the round `APPROVED`); locks the payment's withholdings and checks each is `EN_PAGO_SAT` naming this payment |
| 5 | System | Reads the account of the role `ISR_WITHHELD` for the withholdings' accounts: each must be active |
| 6 | System | `BankAccounts.markUsed` on the bank account and its ledger account (E6, E7) |
| 7 | System | `Postings.post` the entry (E8); sets `CONTABILIZADO` and the entry; sets the withholdings `PAGADA_SAT`; audit event |
| 8 | System | Answers `200` with the payment and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.approve`). **E2: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; "Aprobar" is disabled with "Usted preparó este pago". **E3: Wrong status** (at Step 3) `PAY_SAT_PAYMENT_STATUS_INVALID`: `409` with `params.status`. **E4: A withholding is not as prepared** (at Step 4) `PAY_WITHHOLDING_STATUS_INVALID`: `409`. **E5: Role account missing or inactive** (at Step 5) `PAY_SYSTEM_ACCOUNT_MISSING` with `params.role` `ISR_WITHHELD` (the role names no account); an account of the role that is inactive is refused by the ledger's posting (`JRN_ACCOUNT_INACTIVE`, E8). **E6: Bank account inactive** `PAY_BANK_ACCOUNT_INACTIVE`. **E7: Its ledger account changed** `PAY_BANK_ACCOUNT_CHANGED`. **E8: The posting is refused** `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED` (the current month closed too), `JRN_ACCOUNT_*`: the payment stays pending. **E9: Stale or missing version, not found** [api]. **E10: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE`.

#### Alternative Flows

**A1: Another tax (kind `IMPUESTO`)** (since slice 14h; BR-PAY-030). Steps 4 and 5 read no withholding and no role: the entry debits the account the line names, fixed at the preparation (a role changed since neither moves nor blocks it; an account made inactive since is refused by the posting, E8), for the amount, "{tax type} {YYYY-MM} · PSA-…", and credits the bank for it, no dimension on either line; its concept "Pago a SAT PSA-… · {tax type} {YYYY-MM} · BANCASAT". Lock order: the payment, its round, the bank account (`markUsed`), the posting.

#### API Endpoint

`POST /api/v1/sat-payments/{id}/approve`: synchronous. **`If-Match` required.** No body.

**Sample Response** `200`, `ETag: "3"`: the payment `CONTABILIZADO` with its `entry`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PAY_SAT_PAYMENT_STATUS_INVALID` (409), `PAY_WITHHOLDING_STATUS_INVALID` (409), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `PAY_BANK_ACCOUNT_INACTIVE` (422), `PAY_BANK_ACCOUNT_CHANGED` (409), `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-021-01 | Approve on screen | A pending payment to SAT from the spec | The finance manager approves | "Contabilizado" with the entry | The withholding shows "Pagada a SAT"; in `finally` the payment is voided | e2e |
| TC-PAY-021-02 | Approved and posted | A pending payment of two withholdings | B approves | `200 CONTABILIZADO` | Entry EG dated the payment date, document `SAT_PAYMENT`: one debit on 211020204 for the total, one credit on the bank ledger account; withholdings `PAGADA_SAT`; round `APPROVED`; `sat_payment.approve` and `journal_entry.post` events | api |
| TC-PAY-021-03 | The preparer cannot | A payment prepared by A | A approves (also the administrator preparer) | `422 APR_SEGREGATION_OF_DUTIES` | Nothing changes | api |
| TC-PAY-021-04 | Wrong status, version, tenant | A posted payment; a rejected one | Approve each; `If-Match: "0"`; none; another tenant's id; as the treasurer | `409`; `412`; `428`; `404`; `403` | | api |
| TC-PAY-021-05 | The posting refused keeps it pending | The payment's month closed and the current month closed | Approve | `409 JRN_PERIOD_CLOSED`; with only its month closed, the entry is dated today (BR-JRN-018) | The payment pending, its withholdings `EN_PAGO_SAT` | api |
| TC-PAY-021-06 | The bank account | A payment whose bank account was deactivated or changed its ledger account | Approve | `422 PAY_BANK_ACCOUNT_INACTIVE`; `409 PAY_BANK_ACCOUNT_CHANGED` | `has_movements` is set by a posted payment (BR-TRE-008) | api |
| TC-PAY-021-07 | The role account | The role names no account | Approve | `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `ISR_WITHHELD` | Pending | api |
| TC-PAY-021-08 | A concurrent void and approval | The same payment | Approve and reject at once | One `200`, the other `409 PAY_SAT_PAYMENT_STATUS_INVALID` or `VERSION_CONFLICT` | | api |
| TC-PAY-021-10 | Another tax approved and posted (A1) | A pending ISO payment of 75 000 debiting 211020209 | B approves | `200 CONTABILIZADO` | Entry EG dated the payment date, document `SAT_PAYMENT`: line 1 debits 211020209 75 000, line 2 credits the bank's ledger account; the bank account marked; no withholding touched | api |
| TC-PAY-021-11 | A role changed after the preparation (A1) | A pending IVA payment on 211020201; then `VAT_DEBIT` cleared | Approve; void | `200` each | The entry debits 211020201; the reversal too | api |
| TC-PAY-021-12 | The database keeps a tax payment's shape (BR-PAY-030) | A posted ISO payment | As the owner role: a second line on an `IMPUESTO` payment; an `IMPUESTO` line on a payment of withholdings; a line with both a withholding and an account; an `IMPUESTO` payment whose line debits an expense account no tax role names; an `IMPUESTO` payment with no tax type, a withholdings' payment with one, a tax type outside the six; then, with the journal's line guards off, the posted payment's debit on another account | Each refused at the statement or at commit | `sat_payment_kind_tax_ck`, `sat_payment_line_shape_ck`, `sat_payment_lines_agree`, `sat_payment_tax_line_agrees`, `sat_payment_tax_type_ck`, `sat_payment_entry_agrees` name the failure | api |
| TC-PAY-021-09 | The database keeps the order | A pending payment to SAT, then a posted one | As the owner role: a `SAT_PAYMENT` round with `step_count` 2; a `VALIDATE` step; the payment `CONTABILIZADO` with its round `OPEN`; a changed total or bank account; a line changed or deleted; the payment deleted; a withholding paid or freed on its own; a line of another month's withholding; the posted payment annulled with its entry posted; a voided payment's author trail or version changed; then, on a posted payment with the journal's line guards off, a debit on another account, a debit of one cent more and a debit with a branch, a missing debit line, a missing bank line, the bank's credit a cent off and another bank account, each refused by `sat_payment_entry_agrees`; a reference changed on a rejected, voided or pending payment, and any same-status update of one, refused by `sat_payment_guard` | Each refused at the statement or at commit | The application role cannot update the lines or the total (`42501`) | api |

---
