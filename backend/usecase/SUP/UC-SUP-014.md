### UC-SUP-014: Verify an employee's bank details

**Goal:** A second person confirms the account an employee is paid to, so nobody pays to details only they checked.

**Description:** A holder of `employee.verify` who is neither whoever last set the bank details nor the user linked to the employee marks them verified (BR-SUP-023, BR-APR-002); the administrator is bound like anyone. The employee must be `ACTIVO` and have bank details not yet verified. The database refuses a verification by the setter or by the linked user (before or by the same update) and records the verifier itself. Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`employee.verify`) |
| Trigger | "Verificar datos bancarios" on the employee's page |

**Preconditions:** Permission `employee.verify`; the version the client read.

**Postconditions (Success):** `bankVerified` true, `bankVerifiedBy` the person, `bankVerifiedAt` now; `version` + 1; an `audit_event` `employee.verify_bank` (INFO) with the bank, the masked account number and who set it.

**Rules:** BR-SUP-023, BR-APR-002, BR-APR-005

**Prototype:** none: V231 verifies no employee's bank details (prototype inventory of slice 14b-4). Deliberate: BR-SUP-001's stance on a supplier's bank details, without a round.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/employees/{id}/verify-bank` with `If-Match` |
| 2 | System | Runs the checks of "Every authenticated request" |
| 3 | System | Locks the employee; checks the version, the status, the details and the person |
| 4 | System | Marks them verified (the database stamps the verifier); writes the audit event |
| 5 | System | Answers `200` with the employee and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.verify` |

**E2: Inactive** (at Step 3) `SUP_EMPLOYEE_STATUS_INVALID` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The employee is `INACTIVO`: `409` with `params.status` |

**E3: No bank details** (at Step 3) `SUP_EMPLOYEE_BANK_MISSING` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E4: Already verified** (at Step 3) `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E5: The employee's own user, or whoever set them** (at Step 3) `SUP_EMPLOYEE_BANK_SELF_VERIFY` (BR-SUP-023, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person is the user linked to the employee: `422` with `params.reason` `self` (checked first, 2026-12-11) |
| 2 | System | The person last set or changed the bank details: `422` with `params.reason` `setBy` and `params.setBy` |

**E6: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/employees/{id}/verify-bank`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_EMPLOYEE_STATUS_INVALID` (409), `SUP_EMPLOYEE_BANK_MISSING` (422), `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED` (409), `SUP_EMPLOYEE_BANK_SELF_VERIFY` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-014-01 | Verified by another person | An employee whose details its creator set | Verify as another holder of `employee.verify` | `200` | `bankVerified` true, `bankVerifiedBy` the verifier, `bankVerifiedAt` now, `version` 2; `audit_event` `employee.verify_bank` with `****` and the last four digits | api |
| TC-SUP-014-02 | Not by whoever last set them | An employee created by A; its details then changed by B | Verify as A holding every permission; as B; as A again | `200` as A only after B's change; `422` as B | `SUP_EMPLOYEE_BANK_SELF_VERIFY` with `params.reason` `setBy` and `params.setBy` B; an administrator who set them is refused alike | api |
| TC-SUP-014-03 | Refused in its states | Employees without details, verified, inactive | Verify each; without `employee.verify`; `If-Match` `"9"` | `422`, `409`, `409`, `403`, `412` | `SUP_EMPLOYEE_BANK_MISSING`; `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED`; `SUP_EMPLOYEE_STATUS_INVALID` with `params.status` `INACTIVO` | api |
| TC-SUP-014-04 | The database keeps BR-SUP-023 (`employee_guard`) | An employee with details set by A | As the owner role: insert one verified, or `INACTIVO`, or with `bank_details_set_by` someone else; verify with `updated_by` A; verify with `updated_by` the linked user, or unlinking or linking that user in the same update (another user may); verify and change the account at once; unverify without a change; verify an inactive one; change the status without a reason, or keeping the last one; change the reason alone; write a trace column as `bba_app`; delete it | Each refused but the insert with a forged setter, which stores the creator | The traces always the writer's: `bank_details_set_by`, `bank_verified_by` and `status_changed_by` stamped from `created_by` or `updated_by`; a change of the account clears the verification whatever the writer sends | api |
| TC-SUP-014-06 | Never by the employee's own user | An employee linked to the finance manager, its details set by the accountant | Verify as the finance manager; as another holder of `employee.verify` | `422`; `200` | `SUP_EMPLOYEE_BANK_SELF_VERIFY` with `params.reason` `self` and no `setBy`; no audit event for the refusal | api |
| TC-SUP-014-05 | Verified on screen by another person | Demo company: an employee whose details the accountant set | The finance manager opens it and "Verificar datos bancarios" | "Verificada" | The accountant's own page offers no verification | e2e |

---
