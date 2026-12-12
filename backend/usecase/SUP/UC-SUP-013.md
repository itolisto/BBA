### UC-SUP-013: Change an employee

**Goal:** Correct an employee's data; a change of its bank details waits for a new verification.

**Description:** A merge patch of the body's fields (`null` clears an optional one; the bank details are cleared all three at once). A change of any of the three bank details records the changer as whoever set them and clears their verification, in the database as well (BR-SUP-023), so an employee is never paid to details nobody else checked. A change of `userId` (a link, an unlink or a relink) clears the verification too (A3, 2026-12-11). An `INACTIVO` employee may be changed too. Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`employee.update`) |
| Trigger | "Editar" on the employee's page |

**Preconditions:** Permission `employee.update`; the version the client read.

**Postconditions (Success):** The fields changed, `version` + 1; on a change of the bank details `bankDetailsSetBy` and `bankDetailsSetAt` the changer and now, `bankVerified` false; on a change of `userId`, `bankVerified` false (who set the details kept); an `audit_event` `employee.update` (INFO) with the changed fields before and after (the account number masked) and `bankVerificationCleared`.

**Rules:** BR-SUP-023, BR-APR-005

**Prototype:** none in V231 (no edit of an employee; prototype inventory of slice 14b-4).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `PATCH /api/v1/employees/{id}` with `If-Match` and the changed fields |
| 2 | System | Runs the checks of "Every authenticated request"; reads the body |
| 3 | System | Locks the employee; checks the version; checks the merged bank details are all three or none, and a changed CUI or user as UC-SUP-012 does |
| 4 | System | Writes the changed fields (the database stamps the changer and clears the verification when a bank detail changed); writes the audit event |
| 5 | System | Answers `200` with the employee and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.update` |

**E2: Invalid body** (at Steps 2-3) `VALIDATION_FAILED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-012 E2; `name` or `cui` sent `null` (`REQUIRED`); a bank detail cleared or set so that the three are no longer all or none (`REQUIRED` on each missing one); `code`, `status` or a verification field (`UNKNOWN_FIELD`). `400`, nothing changed |

**E3: Taken** (at Step 3) `VALIDATION_FAILED` (BR-SUP-023): as UC-SUP-012 E3.

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

**A1: Nothing changes** (at Step 3): every sent value equals the stored one: `200` with the employee as it was, `version` unchanged, no audit event.

**A2: The bank details change** (at Step 4): verified or not before, they are unverified now and set by the changer; the employee's page asks another person's verification again.

**A3: The linked user changes** (at Step 4): a link, an unlink or a relink leaves the details unverified, written in the same update (the database refuses a change of `user_id` that keeps or sets the verification, BR-SUP-023, `V20261211120300`); a new verification comes from someone who is neither whoever last set them nor the linked user (UC-SUP-014 E5). Decided 2026-12-11 under the user's standing decision. A holder of `employee.update` and `employee.verify` who unlinks themselves may still verify the row while it stays unlinked; linking them back clears it again (the residual, recorded in the migration).

#### API Endpoint

`PATCH /api/v1/employees/{id}`: synchronous, merge patch. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-013-01 | A change of the bank details clears their verification | An employee verified by another person | Change the name; then the account number, by a third person | `200` both | The name alone keeps the verification; the account clears it, `bankDetailsSetBy` the third person, `version` 3; `audit_event` `employee.update` with the masked numbers and `bankVerificationCleared` true | api |
| TC-SUP-013-02 | The bank details all or none | An employee with bank details | `bankName` `null`; the three `null`; then the three again | `400`; `200`; `200` | `REQUIRED` on `bankName`; cleared with `bankDetailsSetBy` `null`; set again by the changer | api |
| TC-SUP-013-04 | A change of the linked user clears the verification | An employee verified by the finance manager; a user U with `employee.update` and `employee.verify` | Link U; verify as U, then as the manager; unlink as U; verify as U; link U again; verify as U | `200`, `422`, `200`, `200`, `200`, `200`, `422` | The link and the unlink leave `bankVerified` false with no verifier, `bankVerificationCleared` true; U refused with `params.reason` `self` while linked; the unlinked row verified by U is cleared again by the relink | api |
| TC-SUP-013-05 | The database clears the verification on a change of the linked user (`employee_guard`) | A verified employee and one waiting, details set by A | As the owner role, writers neither the old nor the new linked user: change `user_id` keeping the verification; change it and switch the verification on; change it with `bank_verified` false (both rows); unlink so; unverify with no link change | Refused, refused, accepted, accepted, refused | The accepted change leaves `bank_verified` false with no verifier nor time | api |
| TC-SUP-013-03 | Refused or unchanged | Two employees | The second's CUI; `name` `null`; `code`; `If-Match` `"9"`; none; the same name | `400` three times, `412`, `428`, `200` | `NOT_UNIQUE` on `cui`; `REQUIRED`; `UNKNOWN_FIELD`; `params.current`; the last keeps the version and writes no event | api |

---
