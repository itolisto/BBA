### UC-ASO-008: Verify a member's bank details (another person)

**Goal:** A second person confirms the account a member is paid to, so nobody pays to details only they checked.

**Description:** A holder of `association_member.verify` who is not whoever last set the bank details marks them verified (BR-ASO-004, BR-APR-002); the administrator is bound like anyone. The member must not be `INACTIVO` and must have details not yet verified. The database refuses a verification by the setter, and a change of the details together with a verification (`association_member_guard`). `If-Match` required.

| Field | Value |
|---|---|
| Primary Actor | Association manager (`association_member.verify`) |
| Trigger | "Verificar" on the member's bank details |

**Preconditions:** Permission `association_member.verify`; the version the client read.

**Postconditions (Success):** `bank.verified` true with who and when; `version` + 1; `association_member.bank_verify` in the log and the audit (INFO) with the masked number and who set it.

**Rules:** BR-ASO-004

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST .../bank/verify` with `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the member and checks the version, the status, the details and the person |
| 4 | System | System marks the details verified, writes the log and the audit event |
| 5 | System | System answers `200` with the member and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.verify` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: No bank details** (at Step 2) `ASO_BANK_MISSING` (BR-ASO-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E4: Already verified** (at Step 2) `ASO_BANK_ALREADY_VERIFIED` (BR-ASO-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E5: Whoever set them** (at Step 2) `ASO_BANK_VERIFIER_NOT_INDEPENDENT` (BR-ASO-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason` `setBy` and `params.setBy` |

**E6: Inactive member** (at Step 2) `ASO_MEMBER_NOT_ACTIVE` (BR-ASO-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.status` |

**E7: Stale or missing version, not found** (at Step 2) `VERSION_CONFLICT, VERSION_REQUIRED, RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/members/{id}/bank/verify`: synchronous. Body: none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_BANK_MISSING` (422), `ASO_BANK_ALREADY_VERIFIED` (409), `ASO_BANK_VERIFIER_NOT_INDEPENDENT` (422), `ASO_MEMBER_NOT_ACTIVE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-008-01 | Verified by another person | A member whose details the operator set | `POST` as a holder of `verify` | `200` | `bank.verified` true, `verifiedBy` the person; one `association_member.bank_verify` audit event | api |
| TC-ASO-008-02 | Not by whoever set them; a change clears the verification | Details set by a user who also holds `verify` | `POST` as that user; as another; then change the number | `422`; `200`; `200` | `ASO_BANK_VERIFIER_NOT_INDEPENDENT` with `params.reason` `setBy`; `verified` false after the change | api |
| TC-ASO-008-03 | Refused in its states | A member without details, one verified | Verify each; a user without `verify`; an old version | `422`; `409`; `403`; `412` | `ASO_BANK_MISSING`; `ASO_BANK_ALREADY_VERIFIED` | api |
| TC-ASO-008-04 | The database keeps BR-ASO-004 (`association_member_guard`) | A member with details set by A | As the owner role: verify as A; verify as B; change the number and verify together; `INACTIVO` without a leaving date; a leaving date on an `ACTIVO` member; one bank column alone | Each refused but B's verification | The guard's and the check's messages | api |
| TC-ASO-008-05 | Verified on screen by another person | A member whose details the operator set | Open it as the operator and as the manager; "Verificar" and confirm | Screen | The operator has no "Verificar"; the manager's page reads `Verificados` and "(usted)" (`aso.members.spec.ts`) | e2e |
| TC-ASO-008-06 | The database does not take a verifier for another person when nobody set the details | A member whose details carry no `bank_set_by` (the guard switched off to write them) | As the owner role: verify as any person | Refused | The guard's "another person than whoever set them": an unknown setter is never another person (`AssociationApiTest`) | db |

---
