### UC-AUTH-017: Change a custom profile's name and codes

**Goal:** The administrator adjusts what a profile of the company's own grants.

**Description:** The body carries the name and the whole set of codes the profile is to hold (a replacement, so the screen's matrix is the request). A code is only added by someone who holds it (BR-AUTH-013); a code the profile already holds stays whoever edits it, and removing is always allowed. The change reaches the profile's users at once (the permission version of each goes up; check 5 of "Every authenticated request" reads the rows on every request). Seeded profiles never change.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | "Editar" on a custom profile's card, then "Guardar" |

**Preconditions:** Permission `profile.update`; the version read (`If-Match`).

**Postconditions (Success):** The name and the codes as sent; the profile's version one higher when anything changed; each of its users' permission version one higher; an audit event `profile.update`, CRITICAL.

**Rules:** BR-AUTH-012, BR-AUTH-013, BR-AUTH-009, BR-APR-005

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Opens "Editar", changes the name and ticks or unticks codes in the matrix of modules (a code the administrator lacks is shown disabled) |
| 2 | Web | Sends `PUT /api/v1/profiles/{id}` with `{ name, permissions }` and `If-Match` |
| 3 | System | Validates the body (E8), takes the company's user-change lock and the profile `FOR NO KEY UPDATE` (E2), refuses a seeded one (E3) and a stale version (E1) |
| 4 | System | Refuses a code the backend does not declare (E5), and a code added that the editor does not hold, read again after the locks (E4) |
| 5 | System | Refuses a set that breaks the needs of BR-AUTH-012 (E6) |
| 6 | System | Writes the name, the removed and the added codes, raises the permission version of the profile's users, and refuses the change if it leaves no active, accepted user with `user.update` (E7) |
| 7 | System | Writes the audit event and answers `200` with the profile and its new `ETag` |

#### Error Flows

**E1: Stale or missing version** `VERSION_CONFLICT` `412` with `params.current`; `VERSION_REQUIRED` `428`.

**E2: Not found** `RESOURCE_NOT_FOUND` `404`, also another company's profile.

**E3: A seeded profile** `AUTH_PROFILE_SEEDED` `409` (BR-AUTH-012).

**E4: A code added that the editor lacks** `AUTH_PERMISSION_NOT_HELD` `403`, `params.code` (BR-AUTH-013). A code kept does not need to be held.

**E5: An undeclared code** `AUTH_PERMISSION_UNKNOWN` `422`, `params.code`.

**E6: A code without the code it needs** `AUTH_PERMISSION_NEEDS` `422`, `params.code`, `params.needs`: adding `receipt.create` or `receipt.void` without `sale.read` and `receipt.read`, adding `purchase_order.approve_unlimited` without `purchase_order.approve`, or removing a needed code while its key stays.

**E7: The last user administrator** `AUTH_LAST_USER_ADMIN` `422` (BR-AUTH-009); the change is rolled back.

**E8: Invalid body** `VALIDATION_FAILED` `400`: `name` empty or over 120, `permissions` absent, not an array, over 500 items, or an item not of the shape `module.action`.

**E9: No permission** `AUTH_FORBIDDEN` `403`.

#### Alternative Flows

**A1: Nothing changes** (at Step 6) The same name and set: `200` with the profile as it is, no new version, no audit event, no permission version raised.

#### API Endpoint

`PUT /api/v1/profiles/{id}`, header `If-Match`. Body `{ "name": "Contador junior", "permissions": ["account.read", "journal.read"] }`. Answer `200`, the profile, `ETag`.

**Counts:** none stored.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_PERMISSION_NEEDS` (422), `AUTH_PERMISSION_NOT_HELD` (403), `AUTH_PERMISSION_UNKNOWN` (422), `AUTH_PROFILE_SEEDED` (409), `AUTH_LAST_USER_ADMIN` (422), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**Audit:** `profile.update`, CRITICAL: `before` the old name and the codes removed, `after` the new name and the codes added.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-017-01 | Rename, add and remove | A custom profile held by a signed-in user | `PUT` with another name, one code added, one removed | `200`, version +1 | The codes and name as sent; the holder's `GET /me` shows them at once; the holder's permission version +1; one `profile.update` CRITICAL event with the added and removed codes | api |
| TC-AUTH-017-02 | Seeded, stale, missing and foreign | A seeded profile; a custom one | `PUT` the seeded one; with an old `If-Match`; with none; another company's id | `409 AUTH_PROFILE_SEEDED`; `412`; `428`; `404` | The seeded profile's rows unchanged | api |
| TC-AUTH-017-03 | No escalation at the edit | An editor holding `profile.update` and some codes; a profile holding a code the editor lacks | `PUT` adding a code the editor lacks; `PUT` keeping that code and changing the name | `403 AUTH_PERMISSION_NOT_HELD`; `200` | Nothing written in the first | api |
| TC-AUTH-017-04 | Unknown, malformed and needed codes | A custom profile | An undeclared code; `Receipt`; `receipt.create` without `sale.read`; removing `sale.read` from a profile that keeps `receipt.create`; `purchase_order.approve_unlimited` alone | `422 AUTH_PERMISSION_UNKNOWN`; `400`; `422 AUTH_PERMISSION_NEEDS` three times with `code` and `needs` | Nothing written | api |
| TC-AUTH-017-05 | The last user administrator | The only user holding `user.update` has a custom profile | `PUT` removing `user.update` | `422 AUTH_LAST_USER_ADMIN` | The profile and the permission versions unchanged | api |
| TC-AUTH-017-06 | Nothing changes | A custom profile | `PUT` with its own name and codes | `200`, the same `ETag` | No audit event, version unchanged | api |
| TC-AUTH-017-07 | Edit on screen | The administrator and a custom profile | "Editar", tick one code, "Guardar" | The card shows the code | The code is in the list | e2e |

---
