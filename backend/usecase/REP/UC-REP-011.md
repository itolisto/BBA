### UC-REP-011: See a budget version

**Goal:** Whoever reads the budget sees one version: its lines with their twelve months, the original beside it, and its approval rounds; prints it or downloads it.

**Description:** *Revised V270 (T-BUD B1): a line is a cell (account × cost centre × business line, BR-REP-014), of any family 1 to 6; its amounts may be negative.* The version's page (`/reportes/presupuestos/{id}`). The lines are embedded, unpaged: at most 2 000 cells per version (BR-REP-014). A line of the families 1 to 3 has the section `null`, and the page groups it under Activo, Pasivo or Capital by its account's family. Each line carries the account's section of the income statement (BR-FIN-004), by which the page groups them, and its own direction, `creditSide`, from the income statement's classifier (`reporting.fin.IncomeSection`): a section's totals on the page subtract a line whose direction differs from the section's (BR-REP-014, BR-REP-020: net sales less its contra accounts under 4110105 and 4110205, the financial items' income under 6130102 less their expenses under 6130101; the web takes the direction from the answer, never from the code; slice 18c fix, 2026-12-08). When the version is not the year's original, each line carries the original's amounts too (BR-REP-017). The rounds come from `approval.api.Approvals`. `closedMonths` lists the months of the year whose period is closed, so the page locks those cells of a modification (BR-REP-018).

| Field | Value |
|---|---|
| Primary Actor | Budget reader |
| Trigger | Opens a version from the year's list, or from a link |

**Preconditions:** Permission `budget.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-014, BR-REP-017, BR-REP-018, BR-APR-002, BR-APR-005

**Revision UX-11 (designed 2026-12-21; the user's decision UX-11, "the version page shows the changes against the previous version"; web only, no endpoint or rule change; provisional, Claude's recommendation, user pre-authorised 2026-12-21):** a version's page also shows what changed against the version it was copied from. The web reads this version and the one `basedOn` names (UC-REP-012) with two calls of this endpoint and compares the lines by account and dimensions (a line's id differs between versions): a card "Cambios respecto a la versión N" lists the lines added, removed and changed with each month's difference. The first version of a year has nothing to compare and shows no card.

**Prototype:** none (V231 has no version; parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/budget-versions/{id}` |
| 2 | System | In one read-only transaction reads the version, its lines with their accounts (code, name, status, budgetable flag, section, direction), the year's original and its lines when it is another version, its rounds, and the year's closed periods |
| 3 | System | Answers `200` with the version and its `ETag` |
| 4 | Web | Shows the header (year, number, status tag, "Basada en versión n", reason, who and when), the grid by section ("Cuenta" code · name, "Anual", "Ene" … "Dic", and "Original" when it differs), each section's totals, and the rounds as `bba-stepper`. A draft's creator with `budget.prepare` edits the grid (UC-REP-013); "Aprobar" and "Rechazar" show for `budget.approve` on a version in approval, disabled with the reason ("Usted envió esta versión") for its submitter (BR-APR-002) |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `budget.read`.

**E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404` for an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: CSV** (at Step 3) [api]: with `Accept: text/csv`, one row per line: "Sección", "Código", "Cuenta", "Centro de costo", "Línea de negocio" (empty for "Sin asignar"), "Anual", the twelve months, and "Original anual" when the version is not the original (`UseCase-FIN.md`, "Common to every report"); writes `report.export` with the version's id.

**A2: Print** (at Step 4): the books' print layout, "Presupuesto {año} · versión n" and its status, the original's column when it differs.

**A3: A line not yet saved** (at Step 4): a line added with "Agregar cuenta" (UC-REP-013) has no `creditSide` until the save answers, because the picker reads the chart of accounts (UC-COA-001), which carries no direction. The page shows the line in its section at once, by its code, but counts it in the section's totals only from the save's answer.

#### API Endpoint

`GET /api/v1/budget-versions/{id}`: synchronous, read-only; `ETag` with the version. Lines in a fixed order: the section's order of BR-FIN-004 (net sales, cost of sales, operating expenses, other income, financial items), then the account's code.

**Sample Response** `200`

```json
{ "id": "0193…", "year": 2026, "number": 2, "status": "APROBADA", "basedOn": { "id": "0193…", "number": 1 }, "reason": "Reasignación de gastos",
  "createdBy": { "id": "0193…", "name": "Contador Demo" }, "createdAt": "2026-02-20T15:00:00Z", "approvedAt": "2026-03-02T16:10:00Z",
  "original": { "id": "0193…", "number": 1 }, "closedMonths": [1, 2],
  "lines": [
    { "id": "0193…", "costCenter": { "id": "0193…", "code": "CC-01", "name": "Operaciones" }, "businessLine": null, "account": { "id": "0193…", "code": "411010101", "name": "Ventas locales", "status": "ACTIVE", "budgetable": true, "section": "NET_SALES", "creditSide": true },
      "annual": 12000000, "months": [1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000],
      "original": { "annual": 11000000, "months": [916666, …, 916674] } } ],
  "rounds": [ { "id": "0193…", "number": 1, "status": "APPROVED", "stepCount": 1, "submittedBy": "0193…", "closedBy": "0193…", "closedAt": "2026-03-02T16:10:00Z", "reason": null } ],
  "version": 4 }
```

A line is a cell: `costCenter` and `businessLine` are `null` for "Sin asignar"; lines come in the account's section order (families 1 to 3 after the five sections of BR-FIN-004, `section` `null`, by the account's family), then the account's code, then the cost centre's and the business line's codes ("Sin asignar" last). A line's `original` is `null` on the original itself, and `{ "annual": 0, "months": [0, …] }` for a cell the original did not carry. `account.creditSide` is `true` for a credit-side account (gross sales, other income, a financial income under 6130102) and `false` for a debit-side one (a contra account of net sales, a cost, an expense, a financial expense under 6130101); the sections `NET_SALES`, `OTHER_INCOME` and `FINANCIAL_ITEMS` are on the credit side, the other two on the debit side.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-011-01 | A version with its original | Versions 1 and 2 approved; 2 adds an account and changes another | `GET` version 2 | `200` | Lines by section, then code; each `original` as the first approved version that carried the cell has it (per cell, BR-REP-017: version 1's for the old cells, the new account's own amounts in version 2), zeros only for a cell no approved version carried; each line's `account.creditSide` (the sales `true`, the cost and the salaries `false`); the rounds; `closedMonths` the closed periods of the year | api |
| TC-REP-011-02 | The original itself; a rejected round | Version 1 in force; a draft rejected once and resubmitted | `GET` each | Version 1: every `original` `null`, `original` `null`; the draft: two rounds, the first `REJECTED` with its reason | | api |
| TC-REP-011-03 | CSV | Version 2 | `Accept: text/csv` | A file of the lines | Byte order mark; amounts as decimal text; one `report.export` audit event naming the version | api |
| TC-REP-011-05 | Cells, families 1 to 6 and negatives | A version with account A in three cells (one "Sin asignar"), a liability account and a month of −500 | `GET` | `200` | Three lines of A in code order, "Sin asignar" last; the liability line `section` `null` with its `creditSide` `true`; the negative month and `annual` as stored | api |
| TC-REP-011-06 | The original per cell (BR-REP-017, V270 T-BUD B2) | Version 1 with cell A; segment 1 approved raising A and adding cell B; segment 2 approved changing both | `GET` version 3; the year's list with `accountId` B | `200` | A's `original` is version 1's; B's is its own first approved amounts, never version 3's; the list's `account.original` is B's | api |
| TC-REP-011-04 | Tenant isolation and permission | A version in tenant A | `GET` A's id as a user of B; as a user of A without `budget.read` | `404`; `403` | | api |

---
