### UC-CLI-031: See a store-credit matrix version

**Goal:** Whoever reads the store credit sees one version of the matrix: its ranges, the version it is based on, and its approval rounds.

**Description:** V270 build, track T-AR, slice A1 (designed 2026-12-14; BR-CLI-019, BR-CLI-020). A version's page on the tab "Matriz general de cuotas", from UC-CLI-026's list. The ranges are embedded, at most 30, each `{ rowNo, ceiling, firstPurchase, secondPurchase }` (cents and months). The rounds come from `approval.api.Approvals` as UC-REP-011 shows them. `inForce` is `true` only for the version `APROBADA` now. This is the second half of the task list's UC-CLI-026 ("lists and shows one"), split one operation per use case (`scripts/contract-check.py`).

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | Opens a version from the list, or from a link |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-019, BR-CLI-020, BR-APR-002, BR-APR-005

**Prototype:** V270 `PlanillaBBA`'s columns "Desde / Hasta inclusive / Cuotas · primera compra / Cuotas · segunda compra" (L29195); no version, round or `basedOn` in V270 (parity table "V270 (`PlanillaBBA`, track T-AR slice A1)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit-matrices/{id}` |
| 2 | System | In one read-only transaction reads the version, its ranges (the primary key of `store_credit_matrix_range`), its `basedOn` number and its rounds with their steps |
| 3 | System | Answers `200` with the version and its `ETag` |
| 4 | Web | Shows the header ("Matriz n", status tag, "Basada en versión n", who and when), the ranges in the four columns ("Desde" is the previous ceiling plus one cent, 1 for the first; "Hasta inclusive" the ceiling) and the rounds as `bba-stepper`. A draft's creator with `store_credit_matrix.prepare` edits the ranges (UC-CLI-028); "Aprobar" and "Rechazar" show for `store_credit_matrix.approve` on a version in approval, disabled with the reason ("Usted envió esta versión") for its submitter (BR-APR-002) |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404` for an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: Rounds** (at Step 2): a version rejected and resubmitted shows two rounds, the first `REJECTED` with its reason; a replaced version keeps its approved round.

#### API Endpoint

`GET /api/v1/store-credit-matrices/{id}`: synchronous, read-only; `ETag` with the version. Ranges in row order (`rowNo` 1 to n). No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200`

```json
{ "id": "0193…", "number": 2, "status": "APROBADA", "basedOn": { "id": "0193…", "number": 1 },
  "createdBy": { "id": "0193…", "name": "Comercial Demo" }, "createdAt": "2026-12-15T15:00:00Z", "approvedAt": "2026-12-20T16:10:00Z", "supersededAt": null,
  "discardedBy": null, "discardedAt": null, "inForce": true,
  "ranges": [
    { "rowNo": 1, "ceiling": 50000,  "firstPurchase": 4, "secondPurchase": 2 },
    { "rowNo": 2, "ceiling": 100000, "firstPurchase": 6, "secondPurchase": 3 },
    { "rowNo": 3, "ceiling": 150000, "firstPurchase": 6, "secondPurchase": 3 },
    { "rowNo": 4, "ceiling": 200000, "firstPurchase": 6, "secondPurchase": 3 } ],
  "rounds": [ { "id": "0193…", "number": 1, "status": "APPROVED", "stepCount": 1, "submittedBy": "0193…", "closedBy": "0193…", "closedAt": "2026-12-20T16:10:00Z", "reason": null } ],
  "version": 4 }
```

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-031-01 | One version with its ranges and rounds | Version 2, which copied version 1 and had one rejected round before its approval | `GET` version 2 | `200` with an `ETag` | `ranges` in row order 1..n with `ceiling`, `firstPurchase`, `secondPurchase`; two rounds, the first `REJECTED` with its reason, the second `APPROVED` with `stepCount` 1; `inForce` `true`; `basedOn` 1; `version` | api |
| TC-CLI-031-02 | Permission, tenant isolation, not found | A version in tenant A | `GET` A's id as a user of B; as a user of A without `store_credit.read`; an unknown id | `404`; `403 AUTH_FORBIDDEN`; `404` | | api |

---
