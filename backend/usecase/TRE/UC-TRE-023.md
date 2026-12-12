### UC-TRE-023: Remove a match

**Goal:** The treasurer undoes a match made by mistake, or one whose item was voided, while the month is open.

**Description:** Removes a live match made in an `ABIERTO` statement, with a reason (BR-TRE-011): the match becomes `DESHECHA` with who, when and why, its lines go back to `PENDIENTE` and its items to unmatched; nothing is deleted. A match of a `CERRADO` statement is removed only after reopening it (UC-TRE-024). A movement or a settlement recorded from a line stays recorded: only the match is removed.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Desconciliar" on a match of the "Conciliadas" tab; writes the reason; confirms |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`. The match `ACTIVA`, its statement `ABIERTO`.

**Postconditions (Success):** The match `DESHECHA` (`version` 2) with `removed_at`, `removed_by`, `remove_reason`; its lines `PENDIENTE`; the statement's `version` one higher; an `audit_event` `bank_match.remove` (INFO) with the lines, the items and the reason.

**Rules:** BR-TRE-011, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Desconciliar"; the dialog names the lines and the items and asks for the reason |
| 2 | Web | Sends `DELETE /api/v1/bank-statements/{id}/matches/{matchId}` with `{ "reason": "…" }` and `If-Match: "<the match's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500) |
| 4 | System | In one transaction: the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` (`ABIERTO`, E3); the match `FOR UPDATE` (of that statement, E2; `ACTIVA`, E4; the version, E5); its lines `FOR UPDATE` in id order; sets the match `DESHECHA`, the lines `PENDIENTE`; raises the statement's version; inserts the `audit_event` |
| 5 | System | Answers `200` with the match's shape |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |

**E2: Not found or invalid body** (at Steps 3 and 4) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement or the match unknown, another tenant's, or the match not made in that statement: `404`. A missing or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; another field: `UNKNOWN_FIELD` |

**E3: The statement is closed** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.status` |
| 2 | Web | The closed statement offers no "Desconciliar" |

**E4: Already removed** (at Step 4) `TRE_MATCH_STATUS_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The match is `DESHECHA`, also when two removals run at once. Answers `409` with `params.status` |

**E5: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match`: `428` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`DELETE /api/v1/bank-statements/{id}/matches/{matchId}`: synchronous. **`If-Match` required** (the match's version, 1 while live). `Idempotency-Key` not used: a repeat finds the match `DESHECHA`. Body `{ "reason": "…" }` (a `DELETE` with a body, as the reason is required; the row is kept, `DESHECHA`). Answers `200` with the match, not `204`: the record stays.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_MATCH_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-023-01 | Remove on screen | A match the spec makes | "Desconciliar", a reason, confirm | The lines back under "Pendientes" | | e2e |
| TC-TRE-023-02 | Remove, its effects and audit | A one-to-many match of an open statement | `DELETE` with a reason, `If-Match: "1"` | `200` | The match `DESHECHA` with `version` 2, `removedBy`, `removeReason`; its line `PENDIENTE`; its items unmatched in UC-TRE-021; the statement's version +1; one `bank_match.remove`; the same lines and items can be matched again | api |
| TC-TRE-023-03 | Closed, removed, versions, isolation, permission | A match of a closed statement; a removed match; a live one; a match of tenant A | `DELETE` each; `If-Match: "2"`; no header; with another statement's id; as B; as the auditor | `409 TRE_STATEMENT_STATUS_INVALID`; `409 TRE_MATCH_STATUS_INVALID`; `412`; `428`; `404` twice; `403` with `bank.reconcile` | Nothing changes; as the owner role a delete of the row is refused (no grant) | api |
