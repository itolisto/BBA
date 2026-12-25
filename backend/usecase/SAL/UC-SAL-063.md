### UC-SAL-063: Prepare a refund to a customer

**Goal:** Pay back, by cheque or transfer, money a customer is owed on one credit sale, for another person to approve.

**Description:** A refund (`RCL-YYYY-NNNNNN`) pays one sale's payable, whole or in part (BR-SAL-051). Preparing it reserves its amount and claims the cheque number or transfer reference; it posts nothing until approved (UC-SAL-064).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Preparar reembolso" from "Por reembolsar", or from the sale's page while it owes (UC-SAL-002) |

**Preconditions:** Permissions `customer_refund.prepare` and `bank.read`. Something is owed and available on the sale.

**Postconditions (Success):** A `customer_refund` `PENDIENTE` with its approval round (`CUSTOMER_REFUND`, one step), the bank reference claimed, the payee the customer's legal name then; `audit_event` `customer_refund.prepare` (WARNING). No entry, no balance changes.

**Rules:** BR-SAL-050, BR-SAL-051, BR-SAL-053, BR-TRE-018, BR-NUM-002, BR-APR-001, BR-APR-002

**Prototype:** V344 `reembolso` (one person records it, L27655-27656); ours takes two people (BR-APR-002), pays one sale (V344:Q3e) and never refunds withheld IVA.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the sale, the amount, the date, `CHEQUE` or `TRANSFERENCIA`, the bank account and the cheque number or reference |
| 2 | Web | Sends `POST /api/v1/customer-refunds` with an `Idempotency-Key`; it shows what the customer owes on other invoices, which is not netted |
| 3 | System | Requires `bank.read` and validates the body |
| 4 | System | In one transaction locks the sale and shares the customer; checks there is no credit note waiting, the amount, the date and the bank account; claims the reference; takes the number; submits the round; inserts the refund and the audit event |
| 5 | Web | Shows the refund: it waits for another person's approval |

#### Error Flows

**E1: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `customer_refund.prepare`, before any row is read |
| 2 | Web | Hides the menu entry and the button |

**E2: A bad field** (at Step 4) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `saleId` `REFERENCE_NOT_FOUND` or `REFERENCE_NOT_ALLOWED` (not a credit sale); `bankAccountId` `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE` or `REFERENCE_NOT_ALLOWED` (not in quetzales); `amount` of at least 1; `reference` `INVALID_FORMAT` (a cheque takes 1 to 20 digits); `refundDate` `OUT_OF_RANGE` with `max` today or `min`: the day the counted cheques were released, never before the payable, by its date and by the date its entry takes (BR-SAL-051, BR-SAL-053) |
| 2 | Web | Shows each message under its field |

**E3: A credit note waits** (at Step 4) [api] `SAL_REFUND_NOTE_PENDING`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A note of the sale is with the certifier (being authorised or cancelled): `409` with `notes` (BR-SAL-051) |

**E4: Above what may be paid** (at Step 4) [api] `SAL_REFUND_ABOVE_PAYABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The amount is above `max(N + confirmed M + W + B - T, 0)` less the live refunds (T is 0 once the sale is voided): `422` with `available` (BR-SAL-051) |

**E5: A cheque not confirmed** (at Step 4) [api] `SAL_REFUND_CHEQUE_UNCONFIRMED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The amount would be available once treasury confirms a cheque's funds: `409` with `receipts` and `available` (BR-SAL-053) |
| 2 | Web | Links to the receipts to confirm (UC-SAL-068) |

**E6: Reference already used** (at Step 4) [api] `TRE_REFERENCE_DUPLICATE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another live document holds the reference on the account as the same kind of voucher: `409` (BR-TRE-018) |

#### Alternative Flows

**A1: Part of what is owed**

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Enters less than `available`; the rest stays owed |

**A2: A repeated request**

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` and body answer the same refund; another body answers `422 IDEMPOTENCY_KEY_REUSED` |

#### API Endpoint

`POST /api/v1/customer-refunds`: synchronous; **`Idempotency-Key` required**. Answers `201`, `Location` and `ETag`.

```json
{ "saleId": "0195…", "amount": 30000, "refundDate": "2026-11-27", "method": "CHEQUE", "bankAccountId": "0195…", "reference": "1045" }
```

**Lock order:** the sale `FOR NO KEY UPDATE`, the customer `FOR SHARE`, the bank account, the reference, the number.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-063-01 | A prepared refund | 30 000 owed on a paid sale | `POST` | `201`, `PENDIENTE`, `RCL-...` | No entry; the amount is reserved; one audit event | api |
| TC-SAL-063-02 | Never above what is owed (E4) | A pending refund of part | A second above the rest | `422` with `available` |  | api |
| TC-SAL-063-03 | Every fault (E2, E4) | A cash sale, a sale with nothing owed | `POST` with bad fields | All field errors at once; `422` for nothing owed | Nothing written | api |
| TC-SAL-063-04 | Reference and replay (E6, A2) | A claimed reference | `POST` again; the same key | `409 TRE_REFERENCE_DUPLICATE`; the same refund | One refund | api |
| TC-SAL-063-05 | Permissions and tenant (E1) |  | Without each permission; another tenant's sale | `403`; `400 REFERENCE_NOT_FOUND` |  | api |
| TC-SAL-063-06 | Two at once | 30 000 owed | Two refunds of 20 000 at once | One `201`, one `422` | Never above | api |
| TC-SAL-067-21 | The database refuses a hand-made refund |  | Above the amount; without its reference; before the money | Refused |  | api |
