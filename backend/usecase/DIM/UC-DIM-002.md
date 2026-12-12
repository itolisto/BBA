### UC-DIM-002: Create a value

**Goal:** The user adds a region, a branch, a cost centre, a business line or a project.

**Description:** Creates one active value of a kind with its code and name, and the kind's own fields. A branch names its region, and its code begins with the region's; it may name the FEL establishment it issues from, which must be active (BR-ORG-003, since slice 23a).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Nueva región", "Nueva sucursal", "Nuevo centro de costo", "Nueva línea de negocio" or "Nuevo proyecto", fills the dialog and clicks "Crear" |

**Preconditions:** Permissions `dimension.read` and `dimension.create`.

**Postconditions (Success):** The value exists, active, with `version` 1 and `createdBy` the caller; an `audit_event` `dimension.create` holds its code, name and the kind's fields; the request's idempotency record is stored.

**Rules:** BR-DIM-003, BR-ORG-001, BR-ORG-003, BR-APR-005

**Prototype:** `newDetail35` L10258, `create35` L10270, `valid35` L10269. Deliberate differences: a permission and an audit event; the code never changes afterwards (BR-DIM-003); a notice confirms.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the dialog. The code is proposed (the next free one of the kind; for a branch, of the selected region); for a branch the region is the one selected. Fills the name and, as the kind has them, the owner, the legacy code or the department |
| 2 | Web | Sends `POST /api/v1/dimensions/{kind}` with an `Idempotency-Key` kept for the whole dialog |
| 3 | System | Validates the body: `code` and `name` required; `name` 1 to 80 characters after trimming, without control characters; `owner` at most 80, `legacyCode` at most 20, both optional; `department` one of the 22 codes, optional; `regionId` required for a branch; `establishmentId` optional, branches only; a field of another kind gives `UNKNOWN_FIELD` |
| 4 | System | Checks the code's shape for the kind (BR-DIM-003) |
| 5 | System | For a branch, reads the region under RLS and checks that the code begins with the region's code (BR-ORG-001, BR-DIM-003); with `establishmentId`, reads the establishment `FOR SHARE` and checks it is active (BR-ORG-003) |
| 6 | System | In one transaction: inserts the value (the unique code refuses a code in use) and the `audit_event` `dimension.create` (entity type: the kind's table, `region` … `project`; `after`: `code`, `name` and the kind's fields); stores the idempotency record |
| 7 | System | Answers `201` with `Location: /api/v1/dimensions/{kind}/{id}`, `ETag: "1"` and the value |
| 8 | Web | Shows "Centro de costo 07 creado" and the new row |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dimension.create` |
| 2 | Web | A user without it sees no "Nuevo" button |

**E2: Code of the wrong shape** (at Step 4) `VALIDATION_FAILED` (BR-DIM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The code is not 2 digits (region, cost centre, business line), 4 (branch) or 3 (project). Answers `400` with `INVALID_FORMAT` on `code` |
| 2 | Web | The dialog checks the shape before sending and shows the field error |

**E3: Code in use** (at Step 6) `DIM_CODE_TAKEN` (BR-DIM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another value of the kind has the code, active or not. Answers `409` with `params.code`; nothing is written |
| 2 | Web | Shows the error on the code field |

**E4: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing `code`, `name` or (branch) `regionId` gives `REQUIRED`; a blank or over-long text `REQUIRED` or `TOO_LONG` with `max`; a control character or an unknown department `INVALID_FORMAT`; a field of another kind, `active` or any other field `UNKNOWN_FIELD`. Answers `400` with every error found |

**E5: Branch code outside its region** (at Step 5) `DIM_BRANCH_CODE_NOT_UNDER_REGION` (BR-ORG-001, BR-DIM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch's code does not begin with its region's code. Answers `422` with `params.region` (the region's code) |

**E6: Unknown region** (at Step 5) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `regionId` does not exist or belongs to another tenant. Answers `400` with `REFERENCE_NOT_FOUND` on `regionId`, the same in both cases |

**E7: Idempotency key missing or reused** (at Step 3) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As in `API_CONVENTIONS.md`, section 8 |

**E8: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and writes nothing |

**E9: An inactive establishment** (at Step 5) `DIM_BRANCH_ESTABLISHMENT_INACTIVE` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The establishment named is inactive: `422` with `params.establishment` (its code); nothing is written. The database's `branch_establishment_guard` refuses it too |
| 2 | Web | The picker offers active establishments only; the error shows on the field |

**E10: Unknown establishment** (at Step 5) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `establishmentId` does not exist or is another company's: `400` with `REFERENCE_NOT_FOUND` on `establishmentId`, the same in both cases |

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body returns the original `201` and writes nothing more |

#### API Endpoint

`POST /api/v1/dimensions/{kind}`: synchronous. **`Idempotency-Key` required** (a creation, `API_CONVENTIONS.md`, section 8). No `If-Match`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request** for `branches`

```json
{ "code": "0405", "name": "Puerto Barrios", "regionId": "0193c1a0-1b00-7a10-8c01-000000000004", "department": "IZA" }
```

**Sample Response** `201`, `Location: /api/v1/dimensions/branches/0193c1b2-...`, `ETag: "1"`: the value as in UC-DIM-001, with `regionCode` `04`, `lineCount` 0 and `version` 1.

**Error codes:** `DIM_CODE_TAKEN` (409), `DIM_BRANCH_CODE_NOT_UNDER_REGION` (422), `DIM_BRANCH_ESTABLISHMENT_INACTIVE` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `RESOURCE_NOT_FOUND` (404, unknown kind), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-DIM-002-01 | Create from the screen | User with `dimension.create` | "Nuevo centro de costo", accept the proposed code, type the name and the owner, "Crear" | Notice and the new row | The code proposed is the next free one | e2e |
| TC-DIM-002-02 | Create each kind | none | One value of each kind, a branch under its region | `201`, `Location`, `ETag: "1"` | `active` true; the kind's own fields stored; `createdBy` the caller | api |
| TC-DIM-002-03 | Audit event | none | Create a business line with a legacy code | `201` | One `audit_event` `dimension.create`, entity type `business_line`, `after` holding `code`, `name`, `legacyCode` | api |
| TC-DIM-002-04 | Code shape | none | Region `1`; branch `011`; project `0001`; cost centre `A1` | `400 VALIDATION_FAILED` | `INVALID_FORMAT` on `code` each time; nothing written | api |
| TC-DIM-002-05 | Code in use | Cost centre 02, inactive | Create cost centre 02 | `409 DIM_CODE_TAKEN` | `params.code` is `02`; a business line 02 is accepted (codes are per kind) | api |
| TC-DIM-002-06 | Branch outside its region | Regions 01 and 02 | Branch `0201` under region 01 | `422 DIM_BRANCH_CODE_NOT_UNDER_REGION` | `params.region` is `01` | api |
| TC-DIM-002-07 | Unknown region and another tenant's | Region of tenant A | A random `regionId`; A's region as a user of B | `400 VALIDATION_FAILED` | `REFERENCE_NOT_FOUND` on `regionId`, the same body | api |
| TC-DIM-002-08 | Invalid body | none | No name; a name of 81 characters; `owner` on a project; an unknown department; `active: false` | `400 VALIDATION_FAILED` | `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-DIM-002-09 | Replayed and missing key | none | The same request twice with one key; no key | The same `201` twice; `400 VALIDATION_FAILED` | One value, one audit event | api |
| TC-DIM-002-10 | No permission | User with `dimension.read` only | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `dimension.create` | api |
| TC-DIM-002-11 | Tenant isolation | Cost centre 02 in tenant A | Create cost centre 02 in tenant B | `201` | Codes are unique per tenant; A's value unchanged | api |
| TC-DIM-002-13 | A branch on an establishment | Establishment 1 active, 2 inactive; another company's establishment | A branch with `establishmentId` 1; with 2; with the other company's | `201` with `establishmentCode` 1; `422 DIM_BRANCH_ESTABLISHMENT_INACTIVE`; `400 VALIDATION_FAILED` | `params.establishment` is 2; `REFERENCE_NOT_FOUND` on `establishmentId`; `establishmentId` on a cost centre is `UNKNOWN_FIELD`; the audit event's `after` holds `establishmentId` | api |
| TC-DIM-002-12 | Branch on screen | Region 04 selected | "Nueva sucursal", the code proposed under 04, pick a department, "Crear" | The branch under region 04 with its department | A code typed outside the region shows the error | e2e |
