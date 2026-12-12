### UC-POS-012: List the cash terminals

**Goal:** The administrator sees the company's terminals; a cashier picks a free one at "Abrir caja".

**Description:** Written with slice 15b stage 1 (2026-12-10, c-42, c-93 a, BR-POS-010). Returns the company's cash terminals by code, with their branch, state and whether an open session holds them (`busy`). The session holding a terminal (`openSession`: its number and cashier) is named for a holder of `cash.read` or `cash.configure`; a cashier with `cash.operate` alone sees only that the terminal is taken. "Abrir caja" (UC-POS-003) reads the active terminals of the chosen branch with `free=true`; "Cajas" (`/ventas/caja/terminales`, for `cash.configure`) lists them all.

| Field | Value |
|---|---|
| Primary Actor | Cash reader (and the cashier at "Abrir caja") |
| Trigger | Opens "Cajas"; or picks a branch in "Abrir caja" |

**Preconditions:** Any of `cash.configure`, `cash.read`, `cash.operate`.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-010, BR-APR-005

**Prototype:** none (V231 has no terminals; the answers c-42 and c-93 a).

**Counts:** none (paged, `hasNext`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cajas", or picks a branch in "Abrir caja" |
| 2 | Web | Sends `GET /api/v1/cash-terminals` with any of `branchId`, `status` (repeatable), `free`, `sort`, `page`, `size` |
| 3 | System | Checks the session holds one of the three codes (E1); validates the parameters (E2) |
| 4 | System | Reads the company's terminals with the open session of each (through `cash_session_terminal_open_key`), filtered and sorted, `size + 1` rows |
| 5 | System | Answers `200` with `items` (the terminal's shape below) and `page` |

The terminal's shape (`CashTerminalResponse`): `id`; `branch` `{ id, code, name, active }`; `code`; `name`; `status` (`ACTIVA`, `INACTIVA`); `busy` (an `ABIERTA` session holds it); `openSession` `{ id, number, cashier { id, name } }` or `null` (for `cash.read` or `cash.configure` only); `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`.

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | None of the three codes: `403` with `params.permission` `cash.configure` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `branchId` that is not a UUID, a `status` outside its values, `free` other than `true` or `false`, `branchId` or `free` repeated: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`; a `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A cashier picks a terminal** (at Step 1) (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Abrir caja" sends `branchId`, `status=ACTIVA` and `free=true`; with none it says "Esta sucursal no tiene cajas libres." and does not send UC-POS-003 |

#### API Endpoint

`GET /api/v1/cash-terminals`: synchronous. Access: `@AuthenticatedOnly`, decided by the service (any of the three codes). Offset pagination (`page`, `size` up to 200, 50 by default), `hasNext`, no total.

- **Default sort:** `code` ascending, then `id` (the tie break follows the first key's direction).
- **Sortable:** `code`, `name` (`-` for descending).
- **Filter whitelist:** `branchId`, `status` (repeatable: `ACTIVA`, `INACTIVA`), `free` (`true`: no `ABIERTA` session holds it; `false`: one does).

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "branch": { "id": "…", "code": "0101", "name": "Central", "active": true }, "code": "CAJA-01", "name": "Caja 1", "status": "ACTIVA", "busy": true, "openSession": { "id": "…", "number": "CAJ-2026-000015", "cashier": { "id": "…", "name": "Cajero Demo" } }, "version": 1, "createdAt": "…", "createdBy": "…", "updatedAt": "…", "updatedBy": "…" } ], "page": { "page": 1, "size": 50, "hasNext": false } }
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-012-01 | Order, filters, who sees the open session, tenant | Terminals `A` at B1 and at B2, `B` at B1 deactivated; a cashier's session open on B1's `A`; a user with none of the codes; a second company | `GET` as the administrator; `sort=-code`; `sort=branch`; `free=maybe`; `branchId=B1`; `status=INACTIVA`; `free=false`; `free=true&branchId=B1`; as a second cashier (`CAJERO`) with `free=false`; as the user with none; as the second company's administrator | The two `A` by id, then `B`; `B` then the two `A` by id descending; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; B1's two; `B`; B1's `A`; `B`; `busy` with `openSession` `null`; `403 AUTH_FORBIDDEN` with `cash.configure`; none | The administrator's `openSession` names the session and its cashier | api |
| TC-POS-012-05 | The database keeps the terminal | A terminal `DB-1`; then a session open on it | As the owner role: an insert `INACTIVA`; a code `db 2`; the code `DB-1` again at the branch; the code changed; the branch changed; a change without raising the version; a delete; a truncate; the deactivation while the session is open | The database refuses each | `BR-POS-010`, `cash_terminal_code_ck`, `cash_terminal_branch_code_uq` named; the terminal still `ACTIVA` | api |
