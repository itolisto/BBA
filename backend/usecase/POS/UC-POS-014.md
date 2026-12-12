### UC-POS-014: Change a cash terminal

**Goal:** The administrator renames a till, or takes one out of service and back.

**Description:** Written with slice 15b stage 1 (2026-12-10, BR-POS-010). Changes a terminal's name or state (`ACTIVA`, `INACTIVA`), a merge patch under `If-Match`. Its code and branch never change. A terminal is not deactivated while a session `ABIERTA` or `EN_REVISION` holds it (an `EN_REVISION` one reopens on it if its review is rejected, UC-POS-007 E10); an inactive terminal takes no new session (UC-POS-003 E7) and stays on the sessions it held.

| Field | Value |
|---|---|
| Primary Actor | Cash administrator |
| Trigger | "Cambiar nombre", "Desactivar" or "Activar" on a row of "Cajas" |

**Preconditions:** Permission `cash.configure`.

**Postconditions (Success):** The terminal changed, `version` one higher; an `audit_event` `cash_terminal.update` (INFO) with the code, name and status before and after.

**Rules:** BR-POS-010, BR-APR-005

**Prototype:** none.

**Lock order:** the terminal `FOR NO KEY UPDATE` → its sessions read → the update ("Entities", "Cash terminals").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Renames the terminal in its dialog, or chooses "Desactivar" (confirmed) or "Activar" |
| 2 | Web | Sends `PATCH /api/v1/cash-terminals/{id}` with `{ name }` or `{ status }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (E4) and the header (E3) |
| 4 | System | In one transaction: locks the terminal `FOR NO KEY UPDATE` (E2); checks the version (E3); with nothing changed answers as it is (A1); for a deactivation reads its sessions `ABIERTA` or `EN_REVISION` (E5); updates it, raising the version; inserts the `audit_event`. Commits |
| 5 | System | Answers `200` with the terminal and the new `ETag` |
| 6 | Web | "Se actualizó la caja {código}." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.configure`: `403` with `params.permission` `cash.configure` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant or is not a UUID: `404` |

**E3: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the terminal's version: `412` with `params.current`. No `If-Match`: `428` |
| 2 | Web | Reloads the list |

**E4: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `null` or blank `name`, `TOO_LONG` over 60; `INVALID_FORMAT` on a `status` other than `ACTIVA` or `INACTIVA`; `UNKNOWN_FIELD` on `code`, `branchId` or any other field: `400` |

**E5: A session holds it** (at Step 4) `POS_TERMINAL_IN_USE` (BR-POS-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deactivation while a session `ABIERTA` or `EN_REVISION` names the terminal: `409` with `params.session` (its number) and `params.sessionId`. The database refuses it too (the terminal's guard) |
| 2 | Web | "La caja {código} tiene la sesión {CAJ} abierta o en revisión: ciérrela antes de desactivarla." |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same name and status as stored: `200` as it is, same version, no audit event; the version check still applies |

#### API Endpoint

`PATCH /api/v1/cash-terminals/{id}`: synchronous. `@RequiresPermission("cash.configure")`. **`If-Match` required.** `Idempotency-Key` not used (the version guards it). A merge patch: `name`, `status`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "status": "INACTIVA" }
```

**Sample Response** `200`, `ETag: "2"`: the terminal `INACTIVA`.

**Error codes:** `VALIDATION_FAILED` (400), `POS_TERMINAL_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-014-01 | Rename, deactivate in use, versions, body, permission | A terminal at version 1; the administrator; a cashier; a user with `cash.read` and `cash.operate` | The same name; a new name; a stale version; `code`, `branchId` and `status: CERRADA`; a random id; the deactivation while the cashier's session is open, then while it is in review; the review confirmed, then the deactivation and the activation; as the other user | `200` with `ETag: "1"` and no event; `200` version 2; `412`; `400` with `UNKNOWN_FIELD` twice and `INVALID_FORMAT`; `404`; `409 POS_TERMINAL_IN_USE` with `sessionId` twice; `200` `INACTIVA`, `200` `ACTIVA`; `403 AUTH_FORBIDDEN` | One `cash_terminal.update` with the name before and after | api |

---
