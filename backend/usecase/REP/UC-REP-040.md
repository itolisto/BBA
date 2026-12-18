### UC-REP-040: The available budget of cells in a month, for a document's lines

**Goal:** A person who writes a purchase order, a supplier invoice, an expense report or a petty-cash voucher sees, beside a line, what is left of the cell the line posts to, and a warning when the line would take it too far. Nothing blocks.

**Description:** *V270, R-24 and ADR-0029 (T-BUD B3).* For a fiscal year, a month and 1 to 50 cells (account, cost centre, business line, each dimension optional, and optionally the amount of the document's line in cents), answers each cell's figures in that month as the execution report does (UC-REP-016, BR-REP-028): Autorizado (the amount in force), Real (the books' movement in its direction, `reporting.fin.DimensionActuals`), Comprometido (BR-REP-033), Disponible, the percentage used and the state. With an amount it answers the same figures once the amount is added (`availableAfter`, `usedAfterBp`, `stateAfter`) and the `warning`: `OVERDRAWN` when Disponible would go below zero, else `THRESHOLD` when the use would be at or above the year's threshold (BR-REP-029), else none (BR-REP-034). With `documentType` and `documentId`, the reservations that name that document leave Comprometido, and when it is already posted and not voided no amount is added (`counted` is 0): the document never counts twice. For an order not yet fully invoiced, what its posted invoices billed in a cell comes off the amount asked for it (A6). A read: nothing is stored, audited or approved, and no document changes because of it. A year with no version in force answers every cell as not budgeted.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, accountant, treasurer (`budget_availability.read`) or budget reader (`budget.read`) |
| Trigger | The `budget-hint` beside a line of an order, a revision, an invoice, an expense report or a voucher, when the line, the date or the amount changes |

**Preconditions:** Permission `budget_availability.read` or `budget.read`.

**Postconditions (Success):** none.

**Rules:** BR-REP-028, BR-REP-029, BR-REP-033, BR-REP-034, BR-REP-008, BR-APR-005

**Prototype:** V270 `usage` L30217-30222 (the figures) and `checkSpending` L30216 (its closed mode, which refuses, is not ported, R-24).

**Counts:** none; one read of the year's version in force, one statement of the actual for the months and cells asked (BR-FIN-018), and the reservations of the year (`budget_reservation_year_idx`), all in the request.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types or changes a line of a document (its account, amount, dimensions or the document's date) |
| 2 | Web | Sends `GET /api/v1/budget-availability?year=2026&month=12&cell=<accountId>:<costCenterId>:<businessLineId>:<amount>` with one `cell` per line (an empty part is "Sin asignar"; the amount is optional) |
| 3 | System | Validates the parameters; reads the year's version in force and the threshold; the actual of the cells for the month; the reservations of the cells for the month and the state of each document they name (`purchasing.api.BudgetDocuments`) |
| 4 | System | Answers `200` with the figures of each cell in the order asked |
| 5 | Web | Shows "Disponible Q…" and the state beside the line and, with a `warning`, the notice "Superaría el disponible" or "Alcanzaría el umbral"; the document saves and posts as ever |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): without `budget_availability.read` and without `budget.read`: `403` with `params.permission` `budget_availability.read`.

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-034): `year` or `month` missing, repeated or out of range (the year from the current fiscal year −3 to +5, the month 1 to 12), no `cell` or more than 50, a `cell` whose parts are not `uuid:uuid-or-empty:uuid-or-empty:integer-or-empty` (an amount from 0 to 3 000 000 000 000), `documentType` not one of `SUPPLIER_INVOICE`, `EXPENSE_REPORT`, `PETTY_CASH_VOUCHER`, `PURCHASE_ORDER`, one of `documentType` and `documentId` without the other, any other parameter: `400`, `params.param` naming it.

**E3: Not found** `RESOURCE_NOT_FOUND` (ADR-0004): an account, cost centre, business line or document that does not exist or belongs to another company: `404`, the same in every case.

#### Alternative Flows

**A1: The document is posted** (at Step 3) (BR-REP-033, BR-REP-034): `documentType` and `documentId` name a document posted and not voided: its reservations leave Comprometido and `counted` is 0 whatever the amount asked, since the Real already holds it. A voided one counts its amount again and its reservations stay.

**A2: A year with no version in force** (at Step 3): `versionNumber` is null and every item has `accountBudgeted` false and no figure; the web shows no hint.

**A3: An account with no row** (at Step 3): `accountBudgeted` is false when no cell of the version in force names the account, and the web shows no hint; when another cell of the account does, the asked cell is "Sin presupuesto" or "Sin asignación" (BR-REP-028) and the warning follows its figures.

**A4: A reader with `budget_availability.read` alone** (at Step 3) (BR-REP-034): a caller who holds neither `budget.read` nor `report.read` is answered only for the cells they could reserve: a debit-side account the version in force carries, a budgeted asset account included (the cells UC-REP-042 accepts). For any other account (credit side, or one no cell of the version carries) the item has no figure and `accountBudgeted` false, as A2, and the actual of those accounts is not read, so the narrow code never shows an actual the caller could not read otherwise. A holder of `budget.read` or `report.read` is answered whole. *Provisional (security review, 2026-12-15): the scope is the account, not the exact cell, so a new cost centre or business line of a budgeted account still shows its overdraft.*

**A5: A credit-direction cell** (at Step 3): the account budgets credits (BR-REP-014): the figures are answered, `state`, `stateAfter` and `warning` are null (BR-REP-028).

**A6: A partly invoiced order** (at Step 3) (BR-REP-033, BR-REP-034; user 2026-12-18): with `documentType` `PURCHASE_ORDER` and an order that is not `FACTURADA`, what its posted, not voided invoices already billed in a cell sits in the Real, so it comes off the amounts asked for that cell: `counted` is the amount less that base, never below 0, and the base is shared once by the asks naming one cell, in the order asked (the rule of BR-REP-033 for an order's reservation, ignoring the month). `amount` stays as asked, and the figures of the cell and `availableAfter` follow `counted`. A voided invoice stops taking anything off. The web therefore asks an order line's whole (revised) base, and not the increase (UC-PUR-011 A2). Any other document, or none, is not netted.

#### API Endpoint

`GET /api/v1/budget-availability`: synchronous, no paging, `200`. Parameters: `year`, `month` (required), `cell` (required, repeated, 1 to 50: `accountId:costCenterId:businessLineId:amount`), `documentType` and `documentId` (optional, both or neither). Money is integer cents.

**Sample Response** `200`

```json
{
  "year": 2026, "month": 12, "versionNumber": 3, "thresholdPercent": 80,
  "items": [
    { "cell": { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a1", "costCenterId": "0193a5c2-8a00-7b10-9c01-0000000000d1", "businessLineId": null },
      "accountBudgeted": true, "authorized": 1000000, "actual": 400000, "committed": 150000, "available": 450000, "usedBp": 5500, "state": "DISPONIBLE",
      "amount": 600000, "counted": 600000, "availableAfter": -150000, "usedAfterBp": 11500, "stateAfter": "SOBREGIRADO", "warning": "OVERDRAWN" }
  ]
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-040-01 | The figures and the warning | A version in force with a cell of 10 000.00 in a month, 4 000.00 posted and 1 500.00 reserved | `GET` the cell with no amount; with an amount of 6 000.00; with 3 000.00 | Disponible 4 500.00; `OVERDRAWN` and `SOBREGIRADO` after 6 000.00; `THRESHOLD` after 3 000.00 with an 80 % year | `authorized`, `actual`, `committed`, `available`, `usedBp`, `state`, `availableAfter`, `warning` | api |
| TC-REP-040-02 | A document's own reservation | A reservation of 1 500.00 naming an invoice not yet posted | `GET` with that `documentType` and `documentId`; then without | Comprometido 0 with the document, 1 500.00 without | `committed` | api |
| TC-REP-040-03 | A posted document adds nothing | The invoice posted, the reservation settled | `GET` with the document and an amount | `counted` 0, no second count; after its void the reservation counts again and `counted` is the amount | `counted`, `committed` | api |
| TC-REP-040-04 | No version, no row, credit side | A year with no version; an account with no row; an income account | `GET` each | `versionNumber` null; `accountBudgeted` false; `state` null | | api |
| TC-REP-040-05 | Permissions | A user with `budget_availability.read` only; one with `budget.read` only; one with neither | `GET` | `200`; `200`; `403 AUTH_FORBIDDEN` with `params.permission` `budget_availability.read` | | api |
| TC-REP-040-06 | Invalid parameters and tenant isolation | Another company's account and document | No `cell`; 51 cells; a cell with a bad id; a month 13; `documentType` alone; another company's account; an unknown parameter | `400 QUERY_PARAM_INVALID` with `params.param`; `404 RESOURCE_NOT_FOUND` | Same body for a missing and a foreign id | api |
| TC-REP-040-07 | The hint on an order line | A budgeted expense cell nearly spent; an assistant with `budget_availability.read` | On a new order, a `GASTO` line on that account for more than is left | "Disponible" and the warning show beside the line; "Guardar borrador" works | The saved order has no trace of the warning | e2e |
| TC-REP-040-08 | A narrow reader outside their cells | A version carrying an expense and an income account; a user with `budget_availability.read` only | `GET` the expense cell, an income account, an asset account and an account the version does not carry; the same as `budget.read` and as `report.read` | The expense cell and a budgeted asset account with their figures; the others (income, not carried) with `accountBudgeted` false and no figure; the wider readers get the figures | | api |
| TC-REP-040-09 | An order's invoices come off the amount asked (A6) | An approved order of two units, one invoice of it posted (base 10 000.00 in the cell) | `GET` 20 000.00 with the order named; 4 000.00; two asks of 15 000.00 in one cell; 20 000.00 with no document; then void the invoice and `GET` 20 000.00 | `counted` 10 000.00; 0; 5 000.00 and 15 000.00; 20 000.00; 20 000.00 | `counted`, `availableAfter`, never below 0, the base shared once | api |

---
