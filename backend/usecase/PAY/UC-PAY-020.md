### UC-PAY-020: Prepare a payment of a month's withholdings to SAT

**Goal:** The treasurer prepares the payment of one month's pending ISR withholdings to SAT through BancaSAT, for a finance manager to approve.

**Description:** Takes all the `PENDIENTE_SAT` withholdings of a month (`period_month`), all of them, so the body carries the total and the count the page showed and a different total is refused (BR-PAY-027). Pays them from an active bank account of the company in GTQ, by BANCASAT, with a payment date not after today, not before 2026-01-01 and not before the latest withholding's date. In one transaction it takes the next `PSA` number of the payment date's year (BR-NUM-002), saves the payment `PENDIENTE_APROBACION` with its lines, the bank account's ledger account, marks the withholdings `EN_PAGO_SAT` naming the payment, and opens its approval round with the preparer as submitter (one step, ADR-0017 amendment 11). It posts nothing. BancaSAT's reference is optional here and completed later (UC-PAY-024). A pending payment is neither changed nor withdrawn: a wrong one is rejected and prepared again.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Pagar a SAT" on a month of "Retenciones ISR", or "Nuevo pago a SAT" (`/compras/pagos-sat/nuevo?mes=`); confirms the total |

**Preconditions:** Permissions `payment.read` and `payment.prepare`; `bank.read` for the picker. The month has pending withholdings; the company has an active bank account in GTQ.

**Postconditions (Success):** A payment `PENDIENTE_APROBACION` with its `PSA` number, lines, `total`, `line_count`, bank account and `bank_ledger_account_id`; its round 1 `OPEN`, `step_count` 1 with the `SUBMIT` step; each of its withholdings `EN_PAGO_SAT`; no entry; an `audit_event` `sat_payment.prepare` (INFO) with the number, the month, the bank account's name, the payment date, the total and the withholdings' count and ids (at most 200 listed).

**Rules:** BR-PAY-027, BR-PAY-030, BR-TAX-026, BR-PAY-005, BR-APR-001, BR-NUM-002

**Prototype:** "Registrar pago SAT" (V136 `bba19PayRetentionSAT` L5935, L6368): pays every pending record at once with no approval. Deliberate differences: one month, prepared and approved (c-81 b), BancaSAT only (c-83 b). V231's other taxes (`taxOptions152` L26461): A1.

**Revision 14h** (2026-12-11, BR-PAY-030, BR-TAX-026; gap G-13): the body takes `kind` (`ISR_RETENCIONES`, the default when absent, or `IMPUESTO`); the kind `IMPUESTO` is A1. The audit event's `after` gains `kind`, and for `IMPUESTO` `taxType`, `account` (its code) and `accountChosen` (true when the preparer chose another tax role's account than the type's own).

**Lock order:** the month's `PENDIENTE_SAT` withholdings `FOR NO KEY UPDATE` in id order, the bank account `FOR SHARE`, the `PSA` counter.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Retenciones ISR" clicks "Pagar a SAT" for a month, or opens "Nuevo pago a SAT": Mes (months with pending withholdings), Cuenta bancaria (active, GTQ), Método ("BancaSAT", the only one), Referencia BancaSAT (optional), Fecha del pago (today), Observaciones; the list of the month's withholdings and the total. Clicks "Enviar a aprobación"; the confirmation states the total and that it posts only when approved; confirms |
| 2 | Web | Sends `POST /api/v1/sat-payments` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the payment date not after today and not before 2026-01-01; the reference's characters) |
| 4 | System | In one transaction locks the month's `PENDIENTE_SAT` withholdings in id order; none: E4; the sum or the count differs from the body's: E5 |
| 5 | System | Checks the latest withholding's date is not after the payment date (E3); reads the bank account `FOR SHARE`: the company's, active, in GTQ (E6) |
| 6 | System | Takes the `PSA` number of the payment date's year; inserts the payment, its lines, sets the withholdings `EN_PAGO_SAT` naming it, and opens its round (`Approvals.submit`, subject `SAT_PAYMENT`); writes the audit event |
| 7 | System | Answers `201` with the payment, `Location` and `ETag` |
| 8 | Web | Shows "El pago a SAT se envió a aprobación." and the payment's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (`payment.prepare`).

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`: `REQUIRED` on `month`, `bankAccountId`, `paymentDate`, `total`, `count`; `INVALID_FORMAT` on `month` and the reference; a `method` other than `BANCASAT`, `NOT_ALLOWED_VALUE`; a date after today or before 2026-01-01, `OUT_OF_RANGE`; any other field, `UNKNOWN_FIELD`.

**E3: Date before a withholding** (at Step 5) `VALIDATION_FAILED` with `OUT_OF_RANGE` on `paymentDate` and `params.min` (the latest withholding's date); a month of more than 10 000 withholdings, `OUT_OF_RANGE` on `count` (a payment to SAT has at most 10 000 lines). For `IMPUESTO` (A1, at Step 3): a `month` after the payment date's month, `OUT_OF_RANGE` on `month` with `params.max` (BR-PAY-030).

**E4: Nothing pending** (at Step 4) `PAY_SAT_NOTHING_PENDING` (BR-PAY-027): `422` with `params.month`.

**E5: The total changed** (at Step 4) `PAY_SAT_TOTAL_CHANGED` (BR-PAY-027): `409` with `params.total` and `params.count` (the current ones); the page reloads the month.

**E6: Bank account** (at Step 5) `VALIDATION_FAILED` (BR-TRE-002): an id that is not a bank account of the company, `REFERENCE_NOT_FOUND` on `bankAccountId`; an inactive one, `REFERENCE_INACTIVE`; one not in GTQ, `NOT_ALLOWED_VALUE` (a bank account's currency is GTQ by a database check today, so this answer cannot be reached yet). Nothing is saved.

**E7: Missing, replayed or reused key** [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`. **E8: Waited too long for a lock** [api] `SERVICE_UNAVAILABLE` (BR-NUM-002).

**E9: Reference already used** (at Step 6) `PAY_SAT_REFERENCE_DUPLICATE` (BR-PAY-027, BR-PAY-029, BR-TRE-018): `409`, with `params.payment` (the number of the payment that has it) when the check finds it, none when the registry's unique index refuses a second preparation at once. Since slice 14b the reference is claimed as `BANCASAT` in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018), once per bank account (no longer per company) among the live documents, compared upper-cased without spaces; a rejection, a void or a change frees it. Nothing is saved.

**E10: Tax type not in force** (A1, at Step 4) `PAY_SAT_TAX_TYPE_UNKNOWN` (BR-TAX-026): `422` with `params.taxType` and `params.date`; a code that is not one of BR-TAX-026's types on the payment date. Nothing is saved.

**E11: The type's role names no account** (A1, at Step 4) `PAY_SYSTEM_ACCOUNT_MISSING` (BR-COA-007, BR-PAY-030): `422` with `params.role` (the type's role, for example `ISO_PAYABLE`); only when no `accountId` is sent.

**E12: Account not allowed** (A1, at Step 4) `PAY_SAT_ACCOUNT_NOT_ALLOWED` (BR-PAY-030): `422` with `params.accountId`; an `accountId` that is not the account one of the six tax roles of BR-TAX-026 names now (`ISR_WITHHELD`'s, a bank's or any other refused). No status check is needed: an account a role names stays an active posting account (BR-COA-007, `account_system_role_guard`).

#### Alternative Flows

**A2: A DUCA (kind `DUCA`)** (since slice 16f; BR-PUR-017, BR-PAY-030, c-103 a, R-9; the accounts provisional on a-53). The user picks "DUCA de importación" on "Nuevo pago a SAT" (or "Pagar a SAT" on the DUCA's card of the import file, `?duca=`): the DUCA (UC-PAY-070's list), the bank account, the date (not before the DUCA's), the BancaSAT reference (optional) and notes. The body is `{ "kind": "DUCA", "ducaId": "…", "bankAccountId": "…", "paymentDate": "2026-12-12", "method": "BANCASAT", "reference": null, "notes": null }`; `month`, `total`, `count`, `amount` and `taxType` are not fields of this kind (`UNKNOWN_FIELD`): the amount is the DUCA's DAI plus IVA and the month is that of the DUCA's date. Step 4 locks the DUCA `FOR NO KEY UPDATE` (`RESOURCE` as `REFERENCE_NOT_FOUND` on `ducaId` when it is not the company's, `PUR_DUCA_STATUS_INVALID` 409 when annulled, `PUR_DUCA_PAID` 409 with the holder's number when another payment, pending or posted, holds it, `OUT_OF_RANGE` on `paymentDate` before the DUCA's date); Step 6 inserts the payment (`kind` `DUCA`, `total` the DUCA's, `line_count` 1) with its one line (`line_kind` `DUCA`, `duca_id`, `account_id` the DUCA's own stored payable account, the amount). One payment per DUCA, and a rejected or voided payment frees it. **Lock order:** the DUCA, the bank account `FOR SHARE`, the registry's row, the `PSA` counter. Approval, rejection and void are those of every kind (A1 of UC-PAY-021 and UC-PAY-023): the entry debits the DUCA's payable (the account its entry credited, `DUCA_PAYABLE`) and credits the bank, no dimension. The DUCA cannot be voided while the payment is pending or posted (UC-PUR-025 E9). Test cases: TC-PAY-020-10, TC-PAY-020-11.

**A1: Another tax (kind `IMPUESTO`)** (since slice 14h; BR-PAY-030, BR-TAX-026, N-9 b). The user picks "Otros impuestos" on "Nuevo pago a SAT": Tipo de impuesto (UC-PAY-026's types on the payment date), Mes del impuesto, Monto, Cuenta a debitar (the type's account by default, or another tax role's account, UC-PAY-026), Cuenta bancaria, Fecha del pago, Referencia BancaSAT (optional), Observaciones. The body is `{ "kind": "IMPUESTO", "taxType": "IVA", "month": "2026-11", "bankAccountId": "…", "paymentDate": "2026-12-11", "amount": 1250000, "accountId": null, "method": "BANCASAT", "reference": null, "notes": null }`: `taxType`, `month`, `bankAccountId`, `paymentDate` and `amount` (1 to 1 000 000 000 000 cents) required; `total` and `count` are not fields of this kind (`UNKNOWN_FIELD`), nor `taxType`, `amount` and `accountId` of the kind `ISR_RETENCIONES`. No withholding is read or locked: Step 4 checks the type on the payment date (E10) and resolves the account, the type's role's (E11) or the one sent (E12); Step 5 checks the bank account (E6); Step 6 claims the reference (E9), takes the `PSA` number, inserts the payment (`kind` `IMPUESTO`, `tax_type`, `total` the amount, `line_count` 1) with its one line (`line_kind` `IMPUESTO`, `account_id`, the amount) and opens the round. Nothing computes the amount (a-15, a-16). Two payments of one type and month are allowed (a complementary one). **Lock order:** the bank account `FOR SHARE`, the registry's row, the `PSA` counter.

#### API Endpoint

`POST /api/v1/sat-payments`: synchronous. **`Idempotency-Key` required.** Body `{ "month": "2026-12", "bankAccountId": "…", "paymentDate": "2027-01-12", "total": 25000, "count": 1, "method": "BANCASAT", "reference": null, "notes": null }` (`method`, `reference` and `notes` optional).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Response** `201`, `Location`, `ETag: "1"`: the payment as UC-PAY-019 shows it.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_SAT_NOTHING_PENDING` (422), `PAY_SAT_TOTAL_CHANGED` (409), `PAY_SAT_REFERENCE_DUPLICATE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-020-01 | Prepare on screen | A posted payment with a withheld invoice, by the spec | The treasurer clicks "Pagar a SAT" for the month, confirms | The notice; the payment is pending | The withholding shows "En pago a SAT"; in `finally` the payment is rejected | e2e |
| TC-PAY-020-02 | Prepared | Two pending withholdings of December, one of November | `POST` for December with their total and count | `201 PENDIENTE_APROBACION` with `PSA-<year>-000001` | The two withholdings `EN_PAGO_SAT` naming it, November's untouched; round `OPEN`, `step_count` 1, `SUBMIT`; `sat_payment.prepare` event; no entry; the bank account not marked | api |
| TC-PAY-020-03 | The total changed, nothing pending | A withholding posted after the page loaded; a month with none | `POST` with the old total; for the empty month | `409 PAY_SAT_TOTAL_CHANGED` with the current total and count; `422 PAY_SAT_NOTHING_PENDING` | No number taken (the series' last value unchanged) | api |
| TC-PAY-020-04 | Refusals | A payment date before a withholding's | `method` `TRANSFERENCIA`; a date in the future; before the latest withholding; a 41-character reference; an inactive bank account; no key; the same key and another body; a reference already used; as the finance manager only (no `payment.prepare`) | `400`/`403`/`409`/`422` with the codes (`PAY_SAT_REFERENCE_DUPLICATE`, `IDEMPOTENCY_KEY_REUSED`) | Nothing changes after each; the same key and body replays the answer | api |
| TC-PAY-020-06 | Another tax prepared (A1) | The five tax roles and `VAT_DEBIT` named | An IVA payment with no account; an ISO payment debiting the ISR payable's account | `201 PENDIENTE_APROBACION` each, `kind` `IMPUESTO`, one line | The line's account the type's role's, then 211020202 with `accountChosen` true in `sat_payment.prepare`; no withholding moved; no entry | api |
| TC-PAY-020-07 | Another tax refused (A1, E3, E10..E12) | `ISO_PAYABLE` names no account | `taxType` `IVA_X`; ISO with no account; `accountId` the account of `ISR_WITHHELD`, of a bank, of an expense; `total` with `IMPUESTO`; `amount` with `ISR_RETENCIONES`; a month after the payment's month; `amount` 0 | `422 PAY_SAT_TAX_TYPE_UNKNOWN`; `422 PAY_SYSTEM_ACCOUNT_MISSING` with `role` `ISO_PAYABLE`; `422 PAY_SAT_ACCOUNT_NOT_ALLOWED` three times; `400` with `UNKNOWN_FIELD` twice; `400` `OUT_OF_RANGE` on `month`; `400` | Nothing saved; no number taken | api |
| TC-PAY-020-08 | Another tax on screen (A1) | The demo's first company | The treasurer prepares "Otros impuestos", IVA of the previous month, Q100.00 | The notice; the page shows the type and the account; the finance manager opens it and sees no withholdings table | In `finally` the finance manager rejects it | e2e |

| TC-PAY-020-05 | Concurrent preparations and a void | Two preparations of one month at once; a supplier payment's void at the same time as a preparation | Both | One `201` and one `PAY_SAT_NOTHING_PENDING` or `PAY_SAT_TOTAL_CHANGED`; the void and the preparation serialise on the withholding with no deadlock | Each withholding is in at most one live payment | api |
| TC-PAY-020-10 | A DUCA is paid to SAT (UC-PAY-020 A2) | A file with its DUCA; a treasurer and a finance manager | Prepare, prepare again, void the DUCA, approve, void the DUCA, void the payment, reject a new one, void the DUCA | `201`; `409 PUR_DUCA_PAID` twice; the entry Dr the payable, Cr the bank; the DUCA is voidable only once no live payment holds it; then `409 PUR_DUCA_STATUS_INVALID` | `duca.payment` on the file | api |
| TC-PAY-020-11 | The database proves a DUCA payment and holds its DUCA | A pending DUCA payment | The owner breaks the line count, the shape, the amount, the account, the month, the date, a second live payment and the DUCA's void | Each refused with its own clause | `sat_payment_kind_duca_ck`, `sat_payment_line_shape_ck`, `sat_payment_lines_agree`, `sat_payment_duca_line_agrees`, `import_duca_guard` | database |

---
