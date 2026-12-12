### UC-TRE-028: Create a cash-flow rubro

**Goal:** The accountant adds a rubro to the catalogue.

**Description:** A code, a name and an activity. The code never changes after.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`cash_flow_map.update`) |
| Trigger | "Nuevo rubro" |

**Preconditions:** Permission `cash_flow_map.update`.

**Postconditions (Success):** a rubro, active, with no account mapped; an audit event `cash_flow_rubro.create`.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** none (V231's rubros are a constant, `categories113`, L27005).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills code, name and activity |
| 2 | Web | Sends `POST /api/v1/cash-flow-rubros` with an `Idempotency-Key` |
| 3 | System | Checks the fields, the unique code and name |
| 4 | System | Inserts the rubro and the audit event in one transaction |
| 5 | System | Answers `201` with the rubro, its `ETag` and `Location` |

#### Error Flows

**E1: Invalid body** [api] `VALIDATION_FAILED` (BR-TRE-017): an unknown field (`UNKNOWN_FIELD`), a missing field (`REQUIRED`), a code or name out of its shape (`INVALID_FORMAT`, `TOO_LONG`), an activity outside the three (`NOT_ALLOWED_VALUE` with `params.allowed`).

**E2: Code taken** `VALIDATION_FAILED` with `NOT_UNIQUE` on `code` (BR-TRE-017).

**E3: Name taken** `VALIDATION_FAILED` with `NOT_UNIQUE` on `name`, whatever the case (BR-TRE-017).

#### API Endpoint

`POST /api/v1/cash-flow-rubros`: synchronous. **`Idempotency-Key` required.** Body: `code`, `name`, `activity`. Answers `201`.

**Sample Request**

```json
{ "code": "SEGUROS", "name": "Seguros y fianzas", "activity": "OPERACION" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-028-01 | Create | none | A valid body | `201`, active, `mappedAccounts` 0 | The `audit_event` `cash_flow_rubro.create` with the actor and the code | api |
| TC-TRE-028-02 | Code and name taken | A rubro `SEGUROS` named "Seguros y fianzas" | The same code; the name in capitals | `NOT_UNIQUE` on `code`; on `name` | | api |
| TC-TRE-028-03 | Invalid body | none | Unknown field; no activity; activity `OTRA`; a lowercase code | `VALIDATION_FAILED` with each field's code | | api |
| TC-TRE-028-04 | Replayed key, permission, tenant | Tenant B has the same code | The same key twice; no permission; B's session | The same response; `403`; B's rubros never collide with A's | | api |
