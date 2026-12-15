### UC-CLI-032: Discard a matrix draft

**Goal:** A draft no longer wanted is let go, so the company is free to start another version.

**Description:** Ends a draft as `DESCARTADA`. Its creator may discard it, and so may a holder of `store_credit_matrix.approve`, so an absent creator's draft does not block the matrix (`store_credit_matrix_open_uq`; BR-CLI-020, as the budget's UC-REP-023). A discard decides nothing: it never approves, rejects or replaces anything, and the draft is kept, never deleted. A version in approval is rejected first (UC-CLI-033). The second half of the task list's UC-CLI-028, split one operation per use case (`scripts/contract-check.py`).

| Field | Value |
|---|---|
| Primary Actor | Matrix preparer (the draft's creator), or matrix approver |
| Trigger | "Descartar" on a draft, confirms |

**Preconditions:** The version is `BORRADOR`; the caller is its creator holding `store_credit_matrix.prepare`, or holds `store_credit_matrix.approve`.

**Postconditions (Success):** Status `DESCARTADA`, `discarded_by`, `discarded_at`; `version` one higher; an `audit_event` `store_credit_matrix.discard` with the number.

**Rules:** BR-CLI-020, BR-APR-005

**Prototype:** none: V270 saves over the last matrix and discards nothing (parity table "V270 (`PlanillaBBA`, track T-AR slice A1)" in `UseCase-CLI.md`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Descartar"; the confirmation says the draft is kept as discarded and frees the matrix for another version; confirms |
| 2 | Web | Sends `POST /api/v1/store-credit-matrices/{id}/discard` with `If-Match`, no body |
| 3 | System | Locks the version where the id and the version match; checks it is `BORRADOR`, and that the caller is its creator holding `store_credit_matrix.prepare` or holds `store_credit_matrix.approve` |
| 4 | System | In one transaction: sets `DESCARTADA`, `discarded_by`, `discarded_at`, raises the version; inserts the `audit_event` |
| 5 | System | Answers `200` with the version and its new `ETag` |
| 6 | Web | Returns to the tab: "Se descartó el borrador." |

#### Error Flows

**E1: Neither its creator nor an approver** (at Step 3) `CLI_MATRIX_NOT_DRAFT_CREATOR` (BR-CLI-020): a holder of `store_credit_matrix.prepare` who did not create the draft and does not hold `store_credit_matrix.approve`: `403`; nothing changes. Holding neither code: `403 AUTH_FORBIDDEN` with `params.permission` = `store_credit_matrix.prepare` (BR-APR-005). The endpoint is `@AuthenticatedOnly` and the service checks the two codes, the exception `PERMISSIONS.md` "Naming" allows when the permission depends on who acts.

**E2: Not a draft** (at Step 3) `CLI_MATRIX_STATUS_INVALID` (BR-CLI-020): `409` with `params.status`.

**E3: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database checks who discards** (at Step 4) [api]: `store_credit_matrix_guard` lets `DESCARTADA` follow only `BORRADOR`, with `discarded_by` the creator or a user holding `store_credit_matrix.approve` (TC-CLI-028-06).

#### API Endpoint

`POST /api/v1/store-credit-matrices/{id}/discard`: synchronous, no body. **`If-Match` required**; no `Idempotency-Key` (guarded by the version: a second call finds it `DESCARTADA` and answers `409`). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `CLI_MATRIX_NOT_DRAFT_CREATOR` (403), `CLI_MATRIX_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-032-01 | The discard | Drafts of U | Discard as U; as V with `store_credit_matrix.prepare` only; as W with `store_credit_matrix.approve` | `200 DESCARTADA`, and a new draft may then be created (UC-CLI-027); `403 CLI_MATRIX_NOT_DRAFT_CREATOR`; `200` | `audit_event` `store_credit_matrix.discard` with the number; `discarded_by` | api |
| TC-CLI-032-02 | Refusals, concurrency, tenant | A version in approval; an approved one | Discard each; a user with neither code; a stale `If-Match`; none; another company's id | `409 CLI_MATRIX_STATUS_INVALID` ×2; `403 AUTH_FORBIDDEN`; `412`; `428`; `404` | | api |

---
