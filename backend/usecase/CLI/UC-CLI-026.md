### UC-CLI-026: The store-credit matrix versions

**Goal:** Whoever reads the store credit sees the company's versions of the instalment matrix with their states, and which one is in force.

**Description:** V270 build, track T-AR, slice A1 (designed 2026-12-14; BR-CLI-019, BR-CLI-020). The tab "Matriz general de cuotas" of the page "Descuentos por planilla" (`/ventas/descuentos-por-planilla`, rail id `payroll-deductions`) reads this list, and one version's ranges and rounds from UC-CLI-031. The versions are a handful (one in the works and one in force at a time, BR-CLI-020), so the list is not paged. Served by `partners`; `sales` reads the version in force through `partners.api.StoreCreditMatrices` for UC-SAL-003 A20. One operation per use case (`scripts/contract-check.py`): the task list's "lists and shows one" is UC-CLI-026 and UC-CLI-031.

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | Opens the tab "Matriz general de cuotas" |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-019, BR-CLI-020, BR-APR-002, BR-APR-005

**Prototype:** V270 `PlanillaBBA`'s tab "Matriz general de cuotas" (L29184, L29192-29197) with "Propuesta pendiente de confirmar" while no version is approved; V270 keeps one saved matrix with its author and no approval (parity table "V270 (`PlanillaBBA`, track T-AR slice A1)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit-matrices` (optionally `?status=`) |
| 2 | System | Validates the parameters: `status` one of `BORRADOR`, `EN_APROBACION`, `APROBADA`, `REEMPLAZADA`, `DESCARTADA` (repeatable); `sort` from the whitelist |
| 3 | System | In one read-only transaction reads the tenant's versions (`store_credit_matrix_number_uq`), their range counts and the version in force (`status = 'APROBADA'`, `store_credit_matrix_in_force_uq`) |
| 4 | System | Answers `200` |
| 5 | Web | The tab lists "Matriz n" with its status tag, "Basada en", who and when; "Propuesta pendiente de confirmar" while no version is in force; "Nueva versión" for `store_credit_matrix.prepare` while the company has no version in the works; "Aprobar" and "Rechazar" for `store_credit_matrix.approve` on a version in approval, disabled with the reason ("Usted envió esta versión") for its submitter (BR-APR-002) |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`: an unknown parameter or a `status` outside the five answers `400` with `params.param`; an unknown sort field `400 SORT_FIELD_INVALID`.

#### Alternative Flows

**A1: No version in force** (at Step 3): `inForce` is `null`; with no version at all `items` is `[]`. The tab says "Propuesta pendiente de confirmar" and "Nueva versión" creates the draft from V270's example (UC-CLI-027 A1); a sale issued meanwhile takes no version (BR-SAL-046).

#### API Endpoint

`GET /api/v1/store-credit-matrices`: synchronous, read-only. **Parameters:** `status` (optional, repeatable), `sort` (whitelist `number`; default `-number`, the newest version first; the number is unique per company, so no tie). **Not paginated:** the versions are few (bounded by BR-CLI-020's states; each is a deliberate act). **Counts:** none (not paged; a range count per version is read in the same query). No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200`

```json
{ "inForce": { "id": "0193…", "number": 2, "approvedAt": "2026-12-20T16:10:00Z" },
  "items": [
    { "id": "0193…", "number": 3, "status": "EN_APROBACION", "basedOn": { "id": "0193…", "number": 2 },
      "createdBy": { "id": "0193…", "name": "Comercial Demo" }, "createdAt": "2026-12-28T15:00:00Z", "approvedAt": null, "supersededAt": null,
      "discardedBy": null, "discardedAt": null, "inForce": false, "rangeCount": 4, "version": 3 },
    { "id": "0193…", "number": 2, "status": "APROBADA", "basedOn": { "id": "0193…", "number": 1 },
      "createdBy": { "id": "0193…", "name": "Comercial Demo" }, "createdAt": "2026-12-15T15:00:00Z", "approvedAt": "2026-12-20T16:10:00Z", "supersededAt": null,
      "discardedBy": null, "discardedAt": null, "inForce": true, "rangeCount": 4, "version": 4 } ] }
```

`inForce` is `true` only for the version `APROBADA` now.

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-026-01 | The versions | Version 1 approved then replaced, version 2 approved, version 3 in approval, version 4 discarded | `GET` | `200`, versions 4, 3, 2, 1 (default `-number`) | `inForce` 2 (`id`, `number`, `approvedAt`); each item's `status`, `basedOn`, `createdBy`, `approvedAt`, `supersededAt`, `discardedBy`, `discardedAt`, `inForce` (only version 2), `rangeCount` | api |
| TC-CLI-026-02 | No version in force | A company with no matrix, then one with only a draft | `GET` | `200`, `inForce` `null`, `items` `[]`, then the draft alone | The draft's `inForce` `false` | api |
| TC-CLI-026-03 | Filter, sort, parameters, permission | Versions in each state | `?status=APROBADA`; `?status=EN_APROBACION&status=BORRADOR`; `?sort=number`; `?sort=status`; `?status=X`; `?foo=1`; a user without `store_credit.read` | The version in force; the two; ascending by number; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` ×2; `403 AUTH_FORBIDDEN` with `permission` `store_credit.read` | | api |
| TC-CLI-026-04 | Tenant isolation | Versions in tenants A and B | `GET` as a user of B | B's versions only | | api |

---
