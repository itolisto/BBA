### UC-DIM-004: Delete a value nothing uses

**Goal:** The user removes a value created by mistake.

**Description:** Deletes a value that no journal line carries, that no account names as a default and, for a region, that has no branch (BR-DIM-001, BR-DIM-002). A value in use is made inactive instead (UC-DIM-003).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Eliminar" on a row and confirms |

**Preconditions:** Permissions `dimension.read` and `dimension.delete`.

**Postconditions (Success):** The value no longer exists; an `audit_event` `dimension.delete` (severity `WARNING`) holds its code, name and the kind's fields in `before`.

**Rules:** BR-DIM-001, BR-DIM-002, BR-APR-005

**Prototype:** `del35` L10273, `canDelete` L10257. Deliberate differences: a confirmation first; a value an account names as its default is refused too; a permission and an audit event.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Eliminar", offered on a row whose usage is 0 (a region: no branch); a dialog names the value and says it cannot be undone; confirms |
| 2 | Web | Sends `DELETE /api/v1/dimensions/{kind}/{id}` with `If-Match: "<version>"` |
| 3 | System | Reads the value under RLS, locked for the change, and checks the version |
| 4 | System | Checks that no journal line carries it, no account names it as a default and, for a region, no branch belongs to it (BR-DIM-001, BR-DIM-002) |
| 5 | System | In one transaction: deletes the row and inserts the `audit_event` `dimension.delete`. The foreign keys refuse the delete if a line was posted with the value meanwhile (E1) |
| 6 | System | Answers `204` |
| 7 | Web | Removes the row and shows the notice |

#### Error Flows

**E1: Used by journal lines** (at Step 4 or 5) `DIM_VALUE_IN_USE` (BR-DIM-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line carries the value, in any state. Answers `409`; nothing changes |
| 2 | Web | Says it cannot be deleted because it has movements and offers "Inactivar" |

**E2: A region with branches** (at Step 4 or 5) `DIM_REGION_HAS_BRANCHES` (BR-DIM-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A branch belongs to the region, active or not. Answers `409` with `params.branches` (their number) |
| 2 | Web | Says the branches must be deleted first |

**E3: An account's default** (at Step 4) `DIM_VALUE_IS_ACCOUNT_DEFAULT` (BR-DIM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An account names the value as its default cost centre, business line or project. Answers `409` with `params.account` (the code of the first such account) |
| 2 | Web | Says which account uses it as a default |

**E4: Stale version** (at Step 3) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |
| 2 | Web | Reloads the list |

**E5: Not found, missing `If-Match`, no permission, XSRF** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VERSION_REQUIRED`, `AUTH_FORBIDDEN`, `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-DIM-003 E5, E6, E1 (with `params.permission` = `dimension.delete`) and E7 |

**E6: Waited too long for a lock** (at Step 3) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-DIM-003 E8: the delete waits for the postings that hold the value; past the lock timeout it answers `503` with `Retry-After: 1` and deletes nothing |

#### API Endpoint

`DELETE /api/v1/dimensions/{kind}/{id}`: synchronous. **`If-Match` required.** Answers `204` with no body.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `DIM_VALUE_IN_USE` (409), `DIM_REGION_HAS_BRANCHES` (409), `DIM_VALUE_IS_ACCOUNT_DEFAULT` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-DIM-004-01 | Delete on screen | A project with no line | "Eliminar", confirm | The row is gone; notice | Values with movements offer no "Eliminar" | e2e |
| TC-DIM-004-02 | Delete and its audit event | A business line with no line | `DELETE` with its version | `204` | The row is gone; one `audit_event` `dimension.delete`, severity `WARNING`, `before` holding `code`, `name`, `legacyCode` | api |
| TC-DIM-004-03 | Used by lines | A cost centre on one line of a voided entry | `DELETE` | `409 DIM_VALUE_IN_USE` | The row is there; no audit event | api |
| TC-DIM-004-04 | Region with branches | Region 04 with an inactive branch | `DELETE` the region | `409 DIM_REGION_HAS_BRANCHES` | `params.branches` is 1 | api |
| TC-DIM-004-05 | An account's default | Project 001 the default of `411010101` | `DELETE` the project | `409 DIM_VALUE_IS_ACCOUNT_DEFAULT` | `params.account` is `411010101` | api |
| TC-DIM-004-06 | Stale and missing `If-Match` | A value at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Row unchanged | api |
| TC-DIM-004-07 | A posting between the check and the delete | A cost centre with no line; a posting with it held open | `DELETE`, then let the posting commit | The delete waits, then `409 DIM_VALUE_IN_USE` | The foreign key decides; the line keeps its value | api |
| TC-DIM-004-08 | Not found and tenant isolation | A value of tenant A | `DELETE` as a user of B; a random id | `404 RESOURCE_NOT_FOUND` | A's row unchanged | api |
| TC-DIM-004-09 | No permission | User with `dimension.update` only | `DELETE` | `403 AUTH_FORBIDDEN` | `params.permission` is `dimension.delete` | api |
| TC-DIM-004-10 | A lock held too long | A posting holds the value shared and does not commit | `DELETE` | After the lock timeout, `503 SERVICE_UNAVAILABLE` | Nothing deleted | api |

---
