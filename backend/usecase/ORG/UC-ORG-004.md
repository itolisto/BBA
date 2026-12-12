### UC-ORG-004: Change an establishment

**Goal:** The administrator corrects an establishment's name, address or department, or makes it inactive or active again.

**Description:** A merge patch of `name`, `address`, `department` and `active`. The code never changes. An establishment an active branch points to cannot be made inactive: the branches are moved to another first, or made inactive (BR-ORG-003).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Edits a row of "Establecimientos" and clicks "Guardar", or clicks "Inactivar" / "Reactivar" |

**Preconditions:** Permission `company.update`.

**Postconditions (Success):** The establishment changed, `version` one higher; an `audit_event` `establishment.update` holds `code` and the changed fields before and after.

**Rules:** BR-ORG-003, BR-APR-005

**Prototype:** none (V136 has a single establishment field).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Edits the row (the code read only) or clicks "Inactivar" (with a confirmation) or "Reactivar" |
| 2 | Web | Sends `PATCH /api/v1/company/establishments/{id}` with the changed fields and `If-Match` |
| 3 | System | Validates the body as UC-ORG-003 step 3, plus `active` a boolean; `code` gives `UNKNOWN_FIELD` |
| 4 | System | Locks the establishment `FOR NO KEY UPDATE` and checks the version; a deactivation then counts its active branches (E3) |
| 5 | System | In one transaction: updates the row, raising the version, and inserts the `audit_event` `establishment.update` |
| 6 | System | Answers `200` with the establishment and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.update`, whether or not the id exists |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-ORG-003 E2; `code` gives `UNKNOWN_FIELD`; `name`, `address` or `active` `null` gives `REQUIRED`; `department` `null` clears it |

**E3: In use by an active branch** (at Step 4) `ORG_ESTABLISHMENT_IN_USE` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deactivation while active branches point to it: `409` with `params.branches` (their number); nothing changes. A branch's pointer set at the same moment waits for the lock, then is refused (UC-DIM-003 E9), or the deactivation waits for it, then counts it |
| 2 | Web | Says which branches use it and that they must point elsewhere first |

**E4: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current` |

**E5: Not found, missing `If-Match`** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another company's, or not a UUID: `404`. No `If-Match`: `428` |

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Past the lock timeout behind a branch's change: `503` with `Retry-After: 1`; nothing changes |

#### Alternative Flows

**A1: Nothing changes** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `{}` or the stored values: `200`, the same version, no audit event; the version still checked |

#### API Endpoint

`PATCH /api/v1/company/establishments/{id}`: synchronous, JSON merge patch. **`If-Match` required.** No `Idempotency-Key`.

**Sample Request** `If-Match: "1"`

```json
{ "active": false }
```

**Error codes:** `ORG_ESTABLISHMENT_IN_USE` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-004-01 | Edit and inactivate on screen | Establishment 2 with no branch | Rename it, save; "Inactivar", confirm; "Reactivar" | Notices; the row follows | The code is read only in the dialog | e2e |
| TC-ORG-004-02 | Partial update and audit | Establishment at version 1 | `{ "address": "Nueva dirección" }` | `200`, `ETag: "2"` | One `audit_event` `establishment.update` with `code` and `address` before and after; name unchanged | api |
| TC-ORG-004-03 | In use by an active branch | Establishment 1 with an active and an inactive branch | `{ "active": false }` | `409 ORG_ESTABLISHMENT_IN_USE` | `params.branches` is 1; once the branch points elsewhere, the same request succeeds | api |
| TC-ORG-004-04 | A deactivation races a pointer change | Establishment 2 active, no branch; a branch's `PATCH` to it holds the establishment shared, uncommitted | `{ "active": false }`, then let the branch commit | The deactivation waits, then `409 ORG_ESTABLISHMENT_IN_USE` | The branch points to an active establishment | api |
| TC-ORG-004-05 | The code refused | An establishment | `{ "code": 5 }`; as the owner role, an `UPDATE` of the code | `400` with `UNKNOWN_FIELD` on `code`; the database refuses | | api |
| TC-ORG-004-06 | Stale and missing `If-Match` | Version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Row unchanged; no audit event | api |
| TC-ORG-004-07 | Not found and tenant isolation | An establishment of A | `PATCH` as a user of B; a random id | `404 RESOURCE_NOT_FOUND` | A's row unchanged | api |
| TC-ORG-004-08 | No permission | A user with `dimension.read` only | `PATCH` | `403 AUTH_FORBIDDEN` | `params.permission` is `company.update` | api |
| TC-ORG-004-09 | Nothing changes and invalid body | Version 1 | `{}`; `{ "active": "no", "name": null }` | `200` version 1, no event; `400` | `INVALID_FORMAT` on `active`, `REQUIRED` on `name` | api |
| TC-ORG-004-10 | The database's guards | Establishment 1 with an active branch; establishment 2 inactive | As the owner role: deactivate 1; point an active branch to 2; reactivate an inactive branch on 2 | Each refused | BR-ORG-003 holds without the application | api |
