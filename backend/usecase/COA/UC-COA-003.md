### UC-COA-003: Get one account

**Goal:** The user sees the card of an account with its current version.

**Description:** Returns one account. The web uses it for a direct link to an account and to reload the card after a version conflict; while browsing, the card is filled from the list.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens a link to an account, or the card is reloaded |

**Preconditions:** Permission `account.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-COA-001, BR-APR-005, BR-REP-017 (A1)

**Revised 2026-12-19 (V338:Q8, V338:Q14, T-ASOC S1; ADR-0030):** `family` is the account's own `chart_family` when it names one (BR-COA-005).

**Prototype:** `renderDetail41` L11656 ("MANTENIMIENTO DE CUENTA"). Deliberate differences: no "Naturaleza" on the card (BR-COA-003 is a draft); "Partidas registradas" is labelled "Movimientos registrados", because it counts lines; the balance and the report links only with `report.read`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/accounts/{id}` |
| 2 | System | Reads the account under the tenant's RLS |
| 3 | System | Answers `200` with the account and `ETag: "<version>"` |
| 4 | Web | Shows the card: name, code, Activa or Inactiva, family, "Recibe movimientos" or "Cuenta de agrupación", GTQ, "Cuenta propia" when the company created it (`origin` `COMPANY`, UC-COA-005), "Nueva subcuenta" on an active grouping account for a user with `account.create` (UC-COA-005), the number of its journal lines in any state ("Movimientos registrados"; on a grouping account the total of its sub-accounts, added up by the web from the drawer's rows), the catalogue's note when there is one, for a user with `report.read` the balance at the end of the current month with its side in words ("deudor", "acreedor") and the buttons "Ver libro mayor" (posting accounts: the general ledger of the account, UC-FIN-003), "Libro diario" (UC-FIN-002) and "Balanza de comprobación" (UC-FIN-001), and the control settings with the default cost centre, business line and project (code and name; a default that became inactive is marked). The settings are editable only on a posting account and only with `account.update` |

#### Error Flows

**E1: Account not found** (at Step 2) `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404`, the same in the three cases |
| 2 | Web | Shows the not-found state inside the chart screen |

**E2: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`, whether or not the id exists |

#### Alternative Flows

**A1: The annual budget on the card** (at Step 4, web only; slice 18c, designed 2026-12-08, decision 2 of the 18c list) [e2e]

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | For a posting account (any family, V270 R-26) and a user with `budget.read`, also sends `GET /api/v1/budget-versions?accountId={id}` (UC-REP-010, the current fiscal year) through `@bba/api`; this endpoint is unchanged |
| 2 | Web | Shows "Presupuesto anual {año}: Q… (versión n)" (the sum of the account's cells in force, V270 T-BUD B1) with "1 celda" or "N celdas", "Original: Q…" when the original differs, and "Ver en Presupuestos" (the version in force, `/reportes/presupuestos/{id}`; `/reportes/presupuestos?anio=` when the year has none); "Sin presupuesto aprobado" when the year has none, "Sin presupuesto para esta cuenta en la versión n" when the version in force carries no line for it. Read only (BR-REP-017). Hidden without `budget.read` |

#### API Endpoint

`GET /api/v1/accounts/{id}`: synchronous, nothing beyond `API_CONVENTIONS.md`.

**Sample Response** `200`, `ETag: "3"`

```json
{
  "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda",
  "parentId": "0193a5c2-8a00-7b10-9c01-0000000000a6",
  "level": 6, "family": "ASSET", "role": "POSTING", "status": "ACTIVE", "currency": "GTQ", "origin": "OFFICIAL",
  "budgetable": false, "requireCostCenter": true, "requireBusinessLine": false, "requireProject": false,
  "defaultCostCenter": { "id": "0193c1a0-1b00-7a10-8c01-000000000c01", "code": "01", "name": "Administración", "active": true },
  "defaultBusinessLine": { "id": "0193c1a0-1b00-7a10-8c01-000000000b05", "code": "05", "name": "Abarrotes", "active": true },
  "defaultProject": null, "sourceNote": null,
  "lineCount": 57, "version": 3, "createdAt": "2026-11-12T15:00:00Z", "createdBy": null,
  "updatedAt": "2026-11-12T16:20:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11"
}
```

`createdBy` is `null` for accounts loaded by the seed. A default is the value's id, code, name and state, read through `org` (`org.api.Dimensions`); a user without `dimension.read` still sees it here. `origin` is `OFFICIAL` for the catalogue's accounts and `COMPANY` for those added with UC-COA-005; the card marks the latter "Cuenta propia".

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-003-01 | Card from a direct link | Seeded chart | Open the link of `111010101` | Card of "Caja Tienda", its drawer and path open | | e2e |
| TC-COA-003-02 | Body and ETag | Seeded chart | `GET` | `200` | `ETag` equals `version`; every field present, `null` when empty | api |
| TC-COA-003-03 | Unknown id | none | Random UUID | `404 RESOURCE_NOT_FOUND` | | api |
| TC-COA-003-04 | Tenant isolation | Account of tenant A | `GET` as a user of B | `404 RESOURCE_NOT_FOUND` | Same body as TC-COA-003-03 | api |
| TC-COA-003-05 | Id is not a UUID | none | `/accounts/abc` | `404 RESOURCE_NOT_FOUND` | | api |
| TC-COA-003-06 | No permission | User without `account.read` | Existing id | `403 AUTH_FORBIDDEN` | Same answer for a random id | api |
| TC-COA-003-07 | The catalogue's note | Seeded chart | `GET` the account `113020201` | `200` with its `sourceNote` | `111010101` has none (TC-COA-003-02) | api |
| TC-COA-003-08 | Balance, note and reports on the card | An entry on `111010101` this month; user with `report.read` | Open its card; "Ver libro mayor"; open `113020201`; then the grouping `11302` | The balance with its side in words on the card and on the row; the general ledger of the account; the catalogue's note; no "Ver libro mayor" on a grouping account, "Balanza de comprobación" opens it | | e2e |
| TC-COA-003-09 | Lines of an account | Two entries between `111010101` and `211010101`, then the first voided | `GET` `111010101`; `GET` the list of family `ASSET` | `200` | `lineCount` is 3 (two lines and the reversal's); the list's item for `111010101` carries 3; `111010102`, with no line, 0; the grouping account `1110101` 0 | api |
| TC-COA-003-10 | Lines on the card | An entry on `111010101` | Open its card; then the card of `1110101` | "Movimientos registrados" shows the API's `lineCount`; on the grouping account, the total of its sub-accounts | | e2e |
| TC-COA-003-11 | The annual budget on the card (A1; slice 18c) | The current year's approved budget carrying `411020105` (the spec approves a first version when there is none); `411020105`, `612010110` budgetable | As `contador@`, open the card of `411020105`, then of `612010110`, which the budget does not carry; "Ver en Presupuestos"; as `tesoreria@` (`account.read`, no `budget.read`) | "Presupuesto anual {año}" with "Q… (versión n)", then "Sin presupuesto para esta cuenta en la versión n"; the link opens the version in force; nothing for `tesoreria@` | No field on the card edits the amount | e2e |
