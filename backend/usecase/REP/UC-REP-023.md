### UC-REP-023: Discard a budget draft

**Goal:** A draft no longer wanted is let go, so the year is free for another version.

**Description:** Ends a draft as `DESCARTADA`. Its creator may discard it, and so may a holder of `budget.approve`, so an absent creator's draft does not block the year (`budget_version_open_uq`; BR-REP-016). A discard decides nothing: it never approves, rejects or replaces anything, and the draft is kept, never deleted (BR-REP-015). A draft of any year may be discarded, a past year's included (its only way out). A version in approval is rejected first (UC-REP-024).

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (the draft's creator), or budget approver |
| Trigger | "Descartar" on a draft's page, confirms |

**Preconditions:** The version is `BORRADOR`; the caller is its creator with `budget.prepare`, or holds `budget.approve`.

**Postconditions (Success):** Status `DESCARTADA`, `discarded_by`, `discarded_at`; `version` one higher; an `audit_event` `budget_version.discard` with the year and the number.

**Rules:** BR-REP-015, BR-REP-016, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Descartar"; the confirmation says the draft is kept as discarded and frees the year; confirms |
| 2 | Web | Sends `POST /api/v1/budget-versions/{id}/discard` with `If-Match` |
| 3 | System | Locks the version where the id and the version match; checks it is `BORRADOR`, and that the caller is its creator holding `budget.prepare` or holds `budget.approve` |
| 4 | System | In one transaction: sets `DESCARTADA`, `discarded_by`, `discarded_at`; inserts the `audit_event` |
| 5 | System | Answers `200` with the version and its new `ETag` |
| 6 | Web | Returns to the year's page: "Se descartó el borrador." |

#### Error Flows

**E1: Neither its creator nor an approver** (at Step 3) `REP_BUDGET_NOT_DRAFT_CREATOR` (BR-REP-016): a holder of `budget.prepare` who did not create the draft and does not hold `budget.approve`: `403`; nothing changes. Holding neither code: `403 AUTH_FORBIDDEN` with `params.permission` = `budget.prepare` (BR-APR-005). The endpoint is `@AuthenticatedOnly` and the service checks the two codes, the exception `PERMISSIONS.md` "Naming" allows when the permission depends on who acts.

**E2: Not a draft** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database checks who discards** (at Step 4) [api]: `budget_version_guard` lets `DESCARTADA` follow only `BORRADOR`, with `discarded_by` the creator or a user holding `budget.approve` (TC-REP-013-07).

#### API Endpoint

`POST /api/v1/budget-versions/{id}/discard`: synchronous, no body. **`If-Match` required**; no `Idempotency-Key` (guarded by the version). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_NOT_DRAFT_CREATOR` (403), `REP_BUDGET_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-023-01 | The discard | Drafts of U, one of them of a past year (fixture) | Discard as U; as V with `budget.prepare` only; as W with `budget.approve`; the past year's as U | `200 DESCARTADA`, and a new draft of the year may then be created; `403 REP_BUDGET_NOT_DRAFT_CREATOR`; `200`; `200` | `audit_event` `budget_version.discard`; `discarded_by` | api |
| TC-REP-023-02 | Refusals | A version in approval; an approved one | Discard each; a user with neither code; a stale `If-Match`; none; another company's id | `409 REP_BUDGET_STATUS_INVALID` ×2; `403 AUTH_FORBIDDEN`; `412`; `428`; `404` | | api |

---
