### UC-REP-010: A year's budget versions, and the amount in force of one account

**Goal:** Whoever reads the budget sees the versions of a fiscal year with their states, which one is in force and which is the original, and, for one account, its amount in force.

**Description:** *Revised V270 (T-BUD B1): a version holds one line per cell, account × cost centre × business line (BR-REP-014); with `accountId` the answer carries the account's cells and their sum; the year may be any of the current −3 to +5.* The page "Presupuestos" (`/reportes/presupuestos?anio=`) and the account card (UC-COA-003's web, decision 2 of the 18c list) read it. The year's versions are a handful (one in the works and one in force at a time, BR-REP-015), so the list is not paged. With `accountId` the answer adds that account's amount in force (the sum of its cells, and each cell) and its original annual amount (BR-REP-017).

| Field | Value |
|---|---|
| Primary Actor | Budget reader |
| Trigger | Opens "Presupuestos", changes the year, or opens an account's card |

**Preconditions:** Permission `budget.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-014, BR-REP-015, BR-REP-017, BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Prototype:** V231's account card "Presupuesto anual {año}" (`openPlan41` L20445, a44 L20358-20360); no list of versions anywhere (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/budget-versions?year=2026` (the card adds `accountId`) |
| 2 | System | Validates the parameters: `year` four digits (default the current fiscal year, BR-FIN-007, `America/Guatemala`), `accountId` a UUID, `sort` from the whitelist |
| 3 | System | In one read-only transaction reads the tenant's versions of the year (`budget_version_year_number_uq`), the version in force (`status = 'APROBADA'`) and the original (the lowest `number` among `APROBADA` and `REEMPLAZADA`, BR-REP-017); with `accountId`, that account's cells in the version in force and, as the original, each cell in the first approved version that carried it (per cell since V270, BR-REP-017; `budget_line_cell_uq`, which starts with the tenant, the version and the account) |
| 4 | System | Answers `200` |
| 5 | Web | Shows the list: "Versión", status tag, "Basada en", "Motivo", "Creada por", "Fecha", "Cuentas"; the header says "Vigente: versión n" and "Original: versión m" when they differ, or "Sin presupuesto" when the year has none approved. "Nuevo presupuesto" (no version in force) or "Modificar presupuesto" (one in force), for `budget.prepare`, while the year has no version in the works and is the current or the next one |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `budget.read`.

**E2: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`: an unknown parameter, a year that does not parse, an `accountId` that is not a UUID answers `400` with `params.param`; an unknown sort field `400 SORT_FIELD_INVALID`.

#### Alternative Flows

**A1: No version** (at Step 3): `items` `[]`, `inForce` and `original` `null`; the page says "Sin presupuesto para {año}" with "Nuevo presupuesto" when allowed.

**A2: An account with no line** (at Step 3): `account.inForce` carries the version in force's number with `annual` 0, twelve zeros and no cell; the card says "Sin presupuesto para esta cuenta en la versión n". With no version in force, `account.inForce` is `null` and the card says "Sin presupuesto aprobado". An `accountId` of no account of the company is answered as an account with no line (never another company's figures).

**A3: The original differs** (at Step 3): when the original is not the version in force, `account.original` carries its annual amount, and the card shows "Original: Q…" beside it.

#### API Endpoint

`GET /api/v1/budget-versions`: synchronous, read-only. **Parameters:** `year` (default the current fiscal year), `accountId` (optional), `sort` (whitelist `number`; default `-number`, newest version first; the number is unique per year, so no tie). **Not paginated:** a year's versions are few (bounded by BR-REP-015's states; each is a deliberate act). No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200`

```json
{ "year": 2026,
  "inForce": { "id": "0193…", "number": 2, "approvedAt": "2026-03-02T16:10:00Z" },
  "original": { "id": "0193…", "number": 1 },
  "items": [
    { "id": "0193…", "number": 3, "status": "EN_APROBACION", "basedOn": { "id": "0193…", "number": 2 }, "reason": "Ajuste por nueva sucursal",
      "createdBy": { "id": "0193…", "name": "Contador Demo" }, "createdAt": "2026-06-01T15:00:00Z", "lineCount": 142, "version": 3 },
    { "id": "0193…", "number": 2, "status": "APROBADA", "basedOn": { "id": "0193…", "number": 1 }, "reason": "Reasignación de gastos",
      "createdBy": { "id": "0193…", "name": "Contador Demo" }, "createdAt": "2026-02-20T15:00:00Z", "lineCount": 140, "version": 4 },
    { "id": "0193…", "number": 1, "status": "REEMPLAZADA", "basedOn": null, "reason": null,
      "createdBy": { "id": "0193…", "name": "Contador Demo" }, "createdAt": "2025-11-10T15:00:00Z", "lineCount": 138, "version": 5 } ],
  "account": null }
```

With `accountId`: `"account": { "id": "0193…", "inForce": { "versionNumber": 2, "annual": 12000000, "months": [1000000, …], "cells": [ { "costCenter": { "id": "0193…", "code": "CC-01", "name": "Operaciones" }, "businessLine": null, "annual": 12000000, "months": [1000000, …] } ] }, "original": { "versionNumber": 1, "annual": 11000000 } }` (`annual` and `months` the sum of the cells; `cells` in cost-centre then business-line code order, "Sin asignar" `null` last) (`original` `null` when it is the version in force or there is none).

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-010-01 | The year's versions | Version 1 approved, version 2 approved (1 replaced), version 3 in approval, version 4 of the next year in draft | `GET ?year=2026` | `200`, versions 3, 2, 1 | `inForce` 2, `original` 1; `basedOn` and `reason` as stored; the next year's draft absent | api |
| TC-REP-010-02 | One account's amount | As above; account A in versions 1 and 2, account B only in 2, account C in none | `GET ?year=2026&accountId=A`, `B`, `C`, an unknown id | A: version 2's amount and months, `original.annual` version 1's; B: `original.annual` 0; C and the unknown id: `inForce.annual` 0, `original` 0 | A year with no version approved: `account.inForce` `null` | api |
| TC-REP-010-03 | Sort, parameters, permission | | `?sort=number`; `?sort=status`; `?year=x`; `?foo=1`; a user without `budget.read` | Ascending by number; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` ×2; `403` | | api |
| TC-REP-010-05 | An account with several cells | Version 2 holds A in two cells and "Sin asignar" | `GET ?accountId=A` | `inForce.annual` the three cells' sum, `cells` three, the null dimensions last | | api |
| TC-REP-010-04 | Tenant isolation | Versions in tenants A and B | `GET` as a user of B; `accountId` of A's account | B's versions only; A's account answers no figure | | api |
| TC-REP-010-06 | A budget version the session submitted | A version submitted by a holder of `budget.approve` | The year list as the submitter, another approver and a preparer without the code; approve and reject as the submitter | `SUBMITTER` for the submitter only, `null` for a draft; `422 APR_SEGREGATION_OF_DUTIES` | An approved version is not marked | api |

---
