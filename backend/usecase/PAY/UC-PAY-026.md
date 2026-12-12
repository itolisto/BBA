### UC-PAY-026: List the kinds of payment to SAT and the tax types with their accounts on a date

**Goal:** The treasurer preparing a payment to SAT sees what can be paid on the payment date: the month's ISR withholdings and each other tax, with the account each would debit.

**Description:** Designed and built with slice 14h (2026-12-11; gap G-13, N-9 b, BR-TAX-026, BR-PAY-030). Answers, for a date (today in Guatemala when none is given), the kind `ISR_RETENCIONES` with the role `ISR_WITHHELD`, then each tax type of BR-TAX-026 in force on that date with its role, and for each the account the role names now (null when it names none). "Nuevo pago a SAT" reads it to offer "Tipo de impuesto" and "Cuenta a debitar" (the type's account by default, or another tax role's account, UC-PAY-020 A1). A fixed catalogue: no paging, filter or sort.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (and every reader of payments) |
| Trigger | "Nuevo pago a SAT" opens, or its payment date changes |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-TAX-026, BR-PAY-030

**Prototype:** V231's `taxOptions152` (L26461), the six taxes with their accounts in the payment form.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sat-payment-types?date=2026-12-11` |
| 2 | System | Reads `tax.api.TaxPaymentTypes` on the date, then the account each role names (`ledger.api.SystemAccounts`) with its code and name |
| 3 | System | Answers `200` with `{ "items": [...], "page": {...} }`, the withholdings' kind first, then the types in the list's order |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.read`).

**E2: Invalid parameter** `QUERY_PARAM_INVALID` with `params.param`: a `date` that is not `YYYY-MM-DD` or not a calendar date, a repeated `date`, or any other parameter.

#### Alternative Flows

**A1: A date before the first type** (2026-01-01): only the withholdings' kind.


#### API Endpoint

`GET /api/v1/sat-payment-types` (`listSatPaymentTypes`): synchronous.

**Sample Response** `200`:

```json
{
  "items": [
    { "kind": "ISR_RETENCIONES", "taxType": null, "role": "ISR_WITHHELD", "account": { "id": "…", "code": "211020204", "name": "ISR retenido por pagar" } },
    { "kind": "IMPUESTO", "taxType": "IVA", "role": "VAT_DEBIT", "account": { "id": "…", "code": "211020201", "name": "IVA por pagar" } },
    { "kind": "IMPUESTO", "taxType": "ISO", "role": "ISO_PAYABLE", "account": null }
  ],
  "page": { "size": 7, "hasNext": false }
}
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-026-01 | The kinds and the types of a date | The five tax roles and `VAT_DEBIT` named, then `ISO_PAYABLE` cleared | `GET ?date=` today; `GET` with no date | `200`, seven items each time | The order, the roles, `ISR_WITHHELD`'s and `VAT_DEBIT`'s accounts, `account` null for ISO | api |
| TC-PAY-026-02 | Before the first type, invalid parameters | | `date=2025-12-31`; `date=2026-02-30`, `date=11/12/2026`, `sort`, `page`, two dates | The withholdings' kind alone; `400 QUERY_PARAM_INVALID` naming each | | api |
| TC-PAY-026-03 | Permission | A user without `payment.read` | `GET` | `403` | | api |
| TC-PAY-026-04 | The list and the database agree | | `GET`; the definitions of `sat_payment_tax_type_ck`, `sat_payment_tax_line_agrees` and `system_account_role_ck` | The check lists the types, the function the types' roles, and every role is one the ledger accepts | A new type or role changes the three together | api |

---
