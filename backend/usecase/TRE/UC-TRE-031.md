### UC-TRE-031: Clear an account's rubro

**Goal:** The accountant removes an account's own rubro, so it takes its nearest ancestor's or none.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`cash_flow_map.update`) |
| Trigger | "Quitar rubro" on an account |

**Preconditions:** Permission `cash_flow_map.update`; the account's version as `If-Match`.

**Postconditions (Success):** the account's row deleted; an audit event `cash_flow_map.clear` with the rubro it had.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clears the account's own rubro |
| 2 | Web | Sends `DELETE /api/v1/cash-flow-map/{accountId}` with `If-Match` |
| 3 | System | Locks the row, compares the version |
| 4 | System | Deletes it and writes the audit event |
| 5 | System | Answers `204` |

#### Error Flows

**E1: Nothing to clear** `RESOURCE_NOT_FOUND` (404): an unknown or another company's account, or an account with no rubro of its own (BR-TRE-017).

**E2: Stale version** `VERSION_CONFLICT` (412) with `params.current`; no `If-Match` answers `VERSION_REQUIRED` (428).

#### API Endpoint

`DELETE /api/v1/cash-flow-map/{accountId}`: synchronous. **`If-Match` required.** No `Idempotency-Key`. Answers `204` with no body.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-031-01 | Clear | An account with a rubro, its ancestor with another | `DELETE` with its version | `204`; the account then inherits its ancestor's in UC-TRE-027 | The `audit_event` `cash_flow_map.clear` with the old rubro's code | api |
| TC-TRE-031-02 | Nothing to clear | An account with no rubro; an unknown id | `DELETE` | `404` | | api |
| TC-TRE-031-03 | Stale or missing version, permission, tenant | A mapped account; tenant B's account | The old `If-Match`; none; no permission; B's account | `412`; `428`; `403`; `404` | | api |
