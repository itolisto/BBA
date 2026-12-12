### UC-DIM-003: Change a value

**Goal:** The user corrects a value's name or its own fields, or makes it inactive or active again.

**Description:** Changes `name`, `active` and the kind's own fields (`owner`, `legacyCode`, `department`), and a branch's FEL establishment (`establishmentId`, `null` clears it; since slice 23a, BR-ORG-003). The code and a branch's region never change (BR-DIM-003, BR-ORG-001). An inactive value stays on the lines that carry it and can no longer be given to a new line (BR-JRN-013); an account that names it as a default keeps it, and the entry screen does not prefill it (BR-DIM-002).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Edits a row and clicks "Guardar", or clicks "Inactivar" or "Reactivar" on it |

**Preconditions:** Permissions `dimension.read` and `dimension.update`.

**Postconditions (Success):** The value is changed, `version` one higher, `updatedAt` and `updatedBy` set; an `audit_event` `dimension.update` holds the code and the changed fields before and after.

**Rules:** BR-DIM-003, BR-ORG-001, BR-ORG-003, BR-APR-005

**Prototype:** `detail35` L10257, `saveItem35` L10271, `toggle35` L10272. Deliberate differences: the code and a branch's region cannot change even with no movement; a stale row is refused instead of overwritten; a permission and an audit event; a notice confirms.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Editar" on a row: the code (and a branch's region) shown read only with the note that it never changes, the name and the kind's fields editable, and the usage; changes them and clicks "Guardar". Or clicks "Inactivar" / "Reactivar" on the row |
| 2 | Web | Sends `PATCH /api/v1/dimensions/{kind}/{id}` with only the changed fields and `If-Match: "<version>"` |
| 3 | System | Reads the value under RLS and validates the body as in UC-DIM-002 step 3, plus `active` a boolean; `code`, `regionId` or a field of another kind gives `UNKNOWN_FIELD`. A branch that will be active on an establishment, newly named or kept through a reactivation, reads it `FOR SHARE` and checks it is active (E9) |
| 4 | System | In one transaction: updates the row where the id and the version match, raising the version, and inserts the `audit_event` `dimension.update` (`before` and `after` hold `code` and the changed fields, `establishmentId` among them) |
| 5 | System | Answers `200` with the value and the new `ETag` |
| 6 | Web | Refreshes the row and shows the saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dimension.update`, whether or not the id exists |
| 2 | Web | A user without it sees no "Editar", "Inactivar" or "Reactivar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the value, reloads the list and keeps the dialog's values to apply again |

**E3: The code or the region in the body** (at Step 3) [api] `VALIDATION_FAILED` (BR-DIM-003, BR-ORG-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `code` or `regionId` gives `UNKNOWN_FIELD`; nothing changes. The database refuses the change as well (TC-DIM-003-08) |

**E4: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-DIM-002 E4; `active` that is not a boolean gives `INVALID_FORMAT`, and `null` gives `REQUIRED`, as for `name`. `owner`, `legacyCode` and `department` accept `null`, which clears them |

**E5: Value not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, is of another kind, or is not a UUID. Answers `404` |

**E6: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E7: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

**E8: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Postings that carry the value hold it shared until they commit, so an inactivation waits for them (BR-JRN-013). Under a steady stream of postings on one value the wait can pass the database's lock timeout (5 seconds): nothing changes and the answer is `503` with `Retry-After: 1` |
| 2 | Web | Keeps the dialog open and offers "Reintentar" |

**E9: An inactive establishment** (at Step 3) `DIM_BRANCH_ESTABLISHMENT_INACTIVE` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch would be active on an inactive establishment: one newly named, or the one it keeps when it is reactivated. `422` with `params.establishment` (its code); nothing changes. An establishment's deactivation at the same moment holds it, so one waits for the other (UC-ORG-004 E3) |

**E10: Unknown establishment** (at Step 3) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-DIM-002 E10, for any establishment newly named, whether the branch ends active or not. An inactive branch may name an inactive establishment: BR-ORG-003 binds only an active branch |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the value as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

#### API Endpoint

`PATCH /api/v1/dimensions/{kind}/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "name": "Ventas y mercadeo", "active": false }
```

**Sample Response** `200`, `ETag: "2"`: the value as in UC-DIM-001 with the new name, `active` false and `version` 2.

**Error codes:** `DIM_BRANCH_ESTABLISHMENT_INACTIVE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-DIM-003-01 | Edit and inactivate on screen | User with `dimension.update`, cost centre 06 | Rename it, save; "Inactivar"; "Ver inactivos"; "Reactivar" | Notices; the row's name and state follow | The code is read only in the dialog | e2e |
| TC-DIM-003-02 | Partial update | Cost centre at version 1 | `{ "owner": "Finanzas" }` | `200`, `version` 2, `ETag: "2"` | Name and state unchanged; `updatedBy` the caller | api |
| TC-DIM-003-03 | Audit event | A branch | Change its name and department | `200` | One `audit_event` `dimension.update`, entity type `branch`, `before` and `after` holding `code`, `name` and `department` | api |
| TC-DIM-003-04 | Stale `If-Match` gives 412 | Value at version 2 | `If-Match: "1"` | `412 VERSION_CONFLICT` | `params.current` is 2; row unchanged; no audit event | api |
| TC-DIM-003-05 | Missing `If-Match` | A value | No header | `428 VERSION_REQUIRED` | | api |
| TC-DIM-003-06 | Code and region refused | A branch | `{ "code": "0102" }`; `{ "regionId": "<other>" }` | `400 VALIDATION_FAILED` | `UNKNOWN_FIELD` on `code`, then `regionId`; nothing changed | api |
| TC-DIM-003-07 | Invalid body | A project | `{ "active": "no", "name": null, "owner": "x" }` | `400 VALIDATION_FAILED` | `INVALID_FORMAT`, `REQUIRED`, `UNKNOWN_FIELD` | api |
| TC-DIM-003-08 | The database keeps codes | A region with a branch | `UPDATE` of the region's code, of the branch's code and of its region, as the owner role | The database refuses each | BR-DIM-003, BR-ORG-001 hold without the application | api |
| TC-DIM-003-09 | Nothing changes | Value at version 1 | `{}` | `200`, `version` 1 | No audit event | api |
| TC-DIM-003-10 | Not found, other kind, other tenant | A cost centre of tenant A | `PATCH` it under `business-lines`; as a user of B; a random id | `404 RESOURCE_NOT_FOUND` each time | A's row unchanged | api |
| TC-DIM-003-11 | No permission | User with `dimension.read` only | Valid `PATCH` | `403 AUTH_FORBIDDEN` | `params.permission` is `dimension.update` | api |
| TC-DIM-003-12 | Missing XSRF header | User with `dimension.update` | No header | `403 CSRF_TOKEN_INVALID` | | api |
| TC-DIM-003-14 | A branch's establishment set, cleared and refused | A branch with none; establishments 1 active, 2 inactive | Set 1; set `null`; set 2; an unknown id, alone and with `"active": false`; the branch inactive on 1, then 1 inactive, then `{ "active": true }`; the inactive branch set to 2 | `200`, `200`, `422`, `400`, `400`, `422`, `200` | `DIM_BRANCH_ESTABLISHMENT_INACTIVE` with `params.establishment`; `REFERENCE_NOT_FOUND` on `establishmentId`; the `dimension.update` events hold `establishmentId` before and after | api |
| TC-DIM-003-15 | A branch's FEL establishment on screen | A branch with none; the seeded establishment 1 | "Editar", "Establecimiento FEL", pick 1, "Guardar"; then "Sin establecimiento" | Notice; the column "Establecimiento FEL" shows 1, then "—" | Only active establishments are offered | e2e |
| TC-DIM-003-13 | A lock held too long | A posting holds the value shared and does not commit | `PATCH` `{ "active": false }` | After the lock timeout, `503 SERVICE_UNAVAILABLE` with `Retry-After: 1` | Nothing changed; the same request succeeds once the posting is done | api |
