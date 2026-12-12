### UC-TRE-029: Change a cash-flow rubro

**Goal:** The accountant renames a rubro, moves it to another activity or deactivates it.

**Description:** Changes the name, the activity or the active flag (the code never changes). A change of activity restates every statement, past ones too, since nothing is stored (BR-TRE-017). Deactivating a rubro keeps the accounts mapped to it classifying under it; only a new mapping to it is refused (UC-TRE-030 E4).

| Field | Value |
|---|---|
| Primary Actor | Accountant (`cash_flow_map.update`) |
| Trigger | Edits a rubro, or its "Activo" switch |

**Preconditions:** Permission `cash_flow_map.update`; the rubro's version as `If-Match`.

**Postconditions (Success):** the rubro changed, its version up; an audit event `cash_flow_rubro.update` with the old and new values.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes fields |
| 2 | Web | Sends `PATCH /api/v1/cash-flow-rubros/{id}` with `If-Match` |
| 3 | System | Locks the rubro, compares the version, checks the fields |
| 4 | System | Updates it conditionally on the version and writes the audit event |
| 5 | System | Answers `200` with the rubro and its new `ETag` |

#### Error Flows

**E1: Not found** `RESOURCE_NOT_FOUND` (404): an unknown id, or another company's (ADR-0004).

**E2: Stale version** `VERSION_CONFLICT` (412) with `params.current`; no `If-Match` answers `VERSION_REQUIRED` (428).

**E3: Invalid body** [api] `VALIDATION_FAILED`: as UC-TRE-028 E1; `code` is an unknown field here.

**E4: Name taken** `VALIDATION_FAILED` with `NOT_UNIQUE` on `name` (BR-TRE-017).

#### Alternative Flows

**A1: Nothing changes:** the body sends the values the rubro has: `200`, no write, no audit event.

#### API Endpoint

`PATCH /api/v1/cash-flow-rubros/{id}`: synchronous. **`If-Match` required.** No `Idempotency-Key`. Body: any of `name`, `activity`, `active` (merge patch).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-029-01 | Rename and move | A rubro with an account mapped | A new name and activity | `200`, version up | The `audit_event` `cash_flow_rubro.update` with the old and new values | api |
| TC-TRE-029-02 | Deactivate | A rubro with an account mapped | `active: false` | `200`; the account's effective rubro is unchanged | A new mapping to it is refused (TC-TRE-030-04) | api |
| TC-TRE-029-03 | Stale or missing version | The rubro changed since | The old `If-Match`; none | `412` `VERSION_CONFLICT`; `428` | | api |
| TC-TRE-029-04 | Invalid body, nothing changes | none | `code`; an activity `OTRA`; the same values | `VALIDATION_FAILED`; `200` with no new version | No audit event for the last | api |
| TC-TRE-029-05 | Another company's rubro, permission | Tenant B has a rubro | B's id; no permission | `404`; `403` | | api |
