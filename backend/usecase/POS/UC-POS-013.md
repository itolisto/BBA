### UC-POS-013: Create a cash terminal

**Goal:** The administrator adds a till (caja) to a branch.

**Description:** Written with slice 15b stage 1 (2026-12-10, c-42, c-93 a, D8, BR-POS-010). Creates an active terminal at an active branch of the company with a code unique at that branch and a name. Terminals are managed with `cash.configure` (`ADMIN` only, D8: no new code). The demo seeds give each branch of the first demo company and of the practice company two terminals (`CAJA-01`, `CAJA-02`: the cashier's and the supervisor's, list 15b "Raised" 3).

| Field | Value |
|---|---|
| Primary Actor | Cash administrator |
| Trigger | "Nueva caja" on "Cajas"; picks the branch, types the code and the name; saves |

**Preconditions:** Permission `cash.configure`; `dimension.read` for the branch picker.

**Postconditions (Success):** A terminal `ACTIVA` at version 1; an `audit_event` `cash_terminal.create` (INFO) with the branch's code, the code, the name and the status.

**Rules:** BR-POS-010, BR-APR-005

**Prototype:** none (answers c-42, c-93 a).

**Lock order:** the branch `FOR SHARE` → the insert ("Entities", "Cash terminals").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | In "Nueva caja", picks "Sucursal" (active branches), types "Código" (upper case, digits and dashes) and "Nombre"; saves |
| 2 | Web | Sends `POST /api/v1/cash-terminals` with `{ branchId, code, name }` and an `Idempotency-Key` |
| 3 | System | Validates the body (E3) |
| 4 | System | In one transaction: reads the branch `FOR SHARE` (E4); inserts the terminal `ACTIVA` unless the code is taken at the branch (E5); inserts the `audit_event`; stores the answer for the key. Commits |
| 5 | System | Answers `201` with the terminal (UC-POS-012's shape), `Location` and `ETag: "1"` |
| 6 | Web | "Se creó la caja {código} en {sucursal}." and the list |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.configure`: `403` with `params.permission` `cash.configure` |
| 2 | Web | "Cajas" and "Nueva caja" show only for `cash.configure` |

**E3: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` on a missing `branchId`, `code` or `name`; `INVALID_FORMAT` on a `branchId` that is not a UUID, a `code` outside `^[A-Z0-9-]{1,20}$` or a name with a control character; `TOO_LONG` on a code over 20 or a name over 60; `UNKNOWN_FIELD` on `status` or any other field: `400` |

**E4: The branch cannot be used** (at Step 4) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REFERENCE_NOT_FOUND` on `branchId` for an id that is not a branch of the company; `REFERENCE_INACTIVE` for an inactive branch: `400` |

**E5: The code is taken** (at Step 4) `POS_TERMINAL_CODE_TAKEN` (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another terminal of the branch has the code, also when two creations run at once (the second waits on the unique key and inserts nothing): `409` with `params.code` and `params.branch` (the branch's code) |
| 2 | Web | "La sucursal {sucursal} ya tiene una caja {código}." under "Código" |

**E6: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-POS-003 E5 |

#### Alternative Flows

**A1: The same code at another branch** (at Step 4) (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A code is unique per branch: `CAJA-01` at two branches are two terminals |

#### API Endpoint

`POST /api/v1/cash-terminals`: synchronous. `@RequiresPermission("cash.configure")`. **`Idempotency-Key` required** (a create). Body: `branchId`, `code`, `name`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "code": "CAJA-03", "name": "Caja 3" }
```

**Sample Response** `201`, `Location: /api/v1/cash-terminals/{id}`, `ETag: "1"`: the terminal `ACTIVA`, `busy` false, `openSession` `null`.

**Error codes:** `VALIDATION_FAILED` (400), `POS_TERMINAL_CODE_TAKEN` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-013-01 | Create, audit, replay, code taken, body, branch, permission | A new company; the administrator; an inactive branch; a user with `cash.read` and `cash.operate` | `CAJA-01` at B1 with a key; the same key and body; the same key with another code; `CAJA-01` at B1 again; at B2; `{}`; a code `caja 1`; 21 characters; a name of 61; `status`; the inactive branch; a random branch; as the other user | `201` with `ETag: "1"` and `Location`; the stored `201`; `422 IDEMPOTENCY_KEY_REUSED`; `409 POS_TERMINAL_CODE_TAKEN` with `code` and `branch`; `201`; `400` with `REQUIRED` three times, `INVALID_FORMAT`, `TOO_LONG` twice, `UNKNOWN_FIELD`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `cash.configure` | One `cash_terminal.create` INFO with the branch, code and status; two terminals in all | api |
| TC-POS-013-02 | Terminals on screen | The seeded administrator of the first demo company | "Cajas"; "Nueva caja" at the first branch with a code the run makes; then rename it; "Desactivar"; "Activar" | The notice; the row with its branch and "Activa"; the new name; "Inactiva"; "Activa" | The treasurer (no `cash.configure`) does not find "Cajas" in the menu | e2e |
