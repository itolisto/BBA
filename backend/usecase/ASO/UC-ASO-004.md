### UC-ASO-004: Get a member: profile, masked bank account, current instruction

**Goal:** See an associate's data, bank details and latest payroll instruction.

**Description:** The answer carries the member's fields, `bank` (the bank, the account type, the number, who set and verified it; null while none) and `instruction` (the latest, with its projection, UC-ASO-009). The account number is whole only for a holder of `association_member.bank_read`; otherwise `****` and at most its last four characters, none of the first four (a short number shows fewer, BR-ASO-004) (BR-ASO-004). `ETag` is the `version`. The member's savings and loans join the answer with their slices.

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`; the whole account: `association_member.bank_read`) |
| Trigger | A row of the list is opened |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ASO-003, BR-ASO-004

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/members/{id}` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the member and its latest instruction, masks the number unless `bank_read` |
| 4 | System | System answers `200` with the member and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Not found** (at Step 2) `RESOURCE_NOT_FOUND` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: no such id, another company's member, or an id that is not a UUID |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/members/{id}`: synchronous. Body: none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-004-01 | The account is masked without bank_read | A member with bank details | `GET` as a holder of `bank_read` and as a reader | `200` | `0001234567` and `****4567`; a number of 6 characters shows `****56`; the bank's name `Banco Industrial`; not verified | api |
| TC-ASO-004-02 | Not found | A member of another company | `GET` it; `GET` a bad id | `404` | `RESOURCE_NOT_FOUND` | api |
| TC-ASO-004-03 | The account number is masked without bank_read | A member with verified bank details | Open the member as the operator and as the accountant | Screen | The operator sees the whole number; the accountant `****` and its last four, no edit actions (`aso.members.spec.ts`) | e2e |

---
