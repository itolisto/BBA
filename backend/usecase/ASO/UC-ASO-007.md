### UC-ASO-007: Set or clear a member's bank details

**Goal:** Record the account the association pays the associate to, or remove it.

**Description:** The body is `{bankCode, bankAccountType, bankAccountNumber}`, all three or all three `null` (clears the details). `bankCode` comes from `org.api.BankInstitutions` (the name is copied beside it), the type is `MONETARIA` or `AHORRO`, the number 6 to 34 characters of digits, spaces or hyphens. The database stamps who and when set them (`association_member_guard`) and clears the verification (BR-ASO-004). `If-Match` required.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_member.update`) |
| Trigger | "Datos bancarios" on the member's card |

**Preconditions:** Permission `association_member.update`; the version the client read.

**Postconditions (Success):** The details are set or cleared; verification cleared; `version` + 1; `association_member.bank_set` in the log and the audit (INFO) with the number masked.

**Rules:** BR-ASO-004

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `PUT .../bank` with the three fields and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the member, checks the version and the bank in the list |
| 4 | System | System writes the details (the guard stamps the setter), the log and the audit event |
| 5 | System | System answers `200` with the member and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.update` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Incomplete or invalid details** (at Step 2) `VALIDATION_FAILED` (BR-ASO-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors`: `REQUIRED` for the missing ones, `NOT_ALLOWED_VALUE` for a bank outside the list or a type, `INVALID_FORMAT` for the number |

**E4: Stale or missing version, not found** (at Step 2) `VERSION_CONFLICT, VERSION_REQUIRED, RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

**A1: Same details** (at Step 3): `200`, nothing written.

#### API Endpoint

`PUT /api/v1/association/members/{id}/bank`: synchronous. Body: `{bankCode, bankAccountType, bankAccountNumber}` (all or none).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-007-01 | Set, changed and cleared | A member without details | `PUT` the details; `PUT` all `null` | `200` | `Banco Industrial` beside the code; `setBy` the person; `bank` absent after the clearing; two audit events | api |
| TC-ASO-007-02 | Whole, from the list, digits | A member | Only the bank; a bank outside the list; a number of two digits; a number with spaces and hyphens; a reader | `400`; `400`; `400`; `200`; `403` | `REQUIRED`, `NOT_ALLOWED_VALUE`, `INVALID_FORMAT` | api |
| TC-ASO-007-03 | Bank details set and cleared on screen | A member without details | Save with nothing chosen; choose the bank, the type and the number; "Quitar datos" | Screen | The missing ones are asked for; `Por verificar` with the number; `Sin datos` after clearing (`aso.members.spec.ts`) | e2e |

---
