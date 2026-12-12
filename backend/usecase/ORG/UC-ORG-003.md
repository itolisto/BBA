### UC-ORG-003: Add an FEL establishment

**Goal:** The administrator records a place of business the company registered with SAT.

**Description:** Creates an active establishment with its code, name, address and, optionally, its department. The code never changes afterwards (BR-ORG-003).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Nuevo establecimiento" on "Empresa", fills the dialog and clicks "Crear" |

**Preconditions:** Permission `company.update`.

**Postconditions (Success):** The establishment exists, active, `version` 1; an `audit_event` `establishment.create` (entity type `fel_establishment`) holds its fields in `after`; the idempotency record is stored.

**Rules:** BR-ORG-003, BR-APR-005

**Prototype:** V136 `VISTAS.fel` L3110 (a single "Establecimiento" field). Differences: a list, a permission, an audit event.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Opens the dialog: the code proposed (the largest plus one), the name, the address and the department |
| 2 | Web | Sends `POST /api/v1/company/establishments` with an `Idempotency-Key` kept for the dialog |
| 3 | System | Validates the body: `code` an integer 1 to 999; `name` 1 to 120 and `address` 1 to 300, trimmed, single line; `department` one of the 22 codes, optional |
| 4 | System | In one transaction: inserts the establishment (the unique code refuses a code in use) and the `audit_event` `establishment.create`; stores the idempotency record |
| 5 | System | Answers `201` with `Location: /api/v1/company/establishments/{id}`, `ETag: "1"` and the establishment (as an item of UC-ORG-001, `branches` as there) |
| 6 | Web | Shows "Establecimiento 3 creado" and the new row |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.update` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing field gives `REQUIRED`; a code that is not an integer `INVALID_FORMAT`, one outside 1 to 999 `OUT_OF_RANGE` with `min` and `max`; over-long text `TOO_LONG`; a control character or an unknown department `INVALID_FORMAT`; `active` or any other field `UNKNOWN_FIELD` |

**E3: Code in use** (at Step 4) `ORG_ESTABLISHMENT_CODE_TAKEN` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another establishment of the company has the code, active or not: `409` with `params.code`; nothing is written |
| 2 | Web | Shows the error on the code field |

**E4: Idempotency key missing or reused** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As in `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body answers the first `201` again and writes nothing |

#### API Endpoint

`POST /api/v1/company/establishments`: synchronous. **`Idempotency-Key` required.** No `If-Match`.

**Sample Request**

```json
{ "code": 3, "name": "ASTRA Quetzaltenango", "address": "4a calle 10-20 zona 1, Quetzaltenango", "department": "QUE" }
```

**Error codes:** `ORG_ESTABLISHMENT_CODE_TAKEN` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-003-01 | Add on screen | The administrator on "Empresa" | "Nuevo establecimiento", the code proposed, name and address, "Crear" | Notice and the new row | | e2e |
| TC-ORG-003-02 | Create | none | A valid body | `201`, `Location`, `ETag: "1"` | `active` true, `branches` empty for `dimension.read`; `createdBy` the caller | api |
| TC-ORG-003-03 | Audit event | none | Create establishment 3 | `201` | One `audit_event` `establishment.create`, entity type `fel_establishment`, `after` holding `code`, `name`, `address`, `department` | api |
| TC-ORG-003-04 | Code in use | Establishment 1, inactive | Create code 1 | `409 ORG_ESTABLISHMENT_CODE_TAKEN` | `params.code` is 1; nothing written | api |
| TC-ORG-003-05 | Invalid body | none | Code 0; code 1000; code `"1"`; no name; an unknown department; `active: false` | `400 VALIDATION_FAILED` | `OUT_OF_RANGE` twice, `INVALID_FORMAT`, `REQUIRED`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-ORG-003-06 | Replayed and missing key | none | The same request twice with one key; no key | The same `201` twice; `400` | One establishment, one audit event | api |
| TC-ORG-003-07 | No permission | A user with `dimension.read` only | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `company.update` | api |
| TC-ORG-003-08 | Tenant isolation | Establishment 1 in A | Create code 1 in B | `201` | Codes are unique per company; A's unchanged | api |
