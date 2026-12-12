### UC-TRE-024: Reopen a reconciliation

**Goal:** A person other than the one who closed it reopens a month's reconciliation, so a matched item can be corrected or voided.

**Description:** Reopens the last `CERRADO` statement of a bank account, with a reason, when no later statement of the account has a live match (BR-TRE-012); the person holds `bank.approve` and did not close it (the spirit of BR-APR-007, the administrator bound like anyone else). The statement goes back to `ABIERTO`: its matches can be removed and its items voided again; the figures of the close stay in its history (`bank_statement_outstanding` with the close's number, and the audit event), and the next close freezes them anew.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Reabrir conciliación" on a closed statement's page; writes the reason; confirms |

**Preconditions:** Permissions `bank.read` and `bank.approve`. The statement `CERRADO`, the last closed one of its bank account, no later statement with a live match; the user did not close it.

**Postconditions (Success):** The statement `ABIERTO`, its `version` one higher, a reopening in its history (who, when, why); an `audit_event` `bank_statement.reopen` (WARNING) with the bank account, the month, the reason and the frozen figures it reopens.

**Rules:** BR-TRE-012, BR-APR-005

**Prototype:** none; `bank.approve` is the prototype's FIN_GER code (`PROFILES27` L6775), enforced nowhere there.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Reabrir conciliación"; the dialog says the matched items can then be changed and voided, and asks for the reason |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/reopen` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500) |
| 4 | System | In one transaction: the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` (`CERRADO`, E3; the user not its closer, E4; the version, E6); the account's later statements `FOR SHARE` (none `CERRADO` nor with a live match, E5); sets `ABIERTO`, adds the reopening, raises the version; inserts the `audit_event` |
| 5 | System | Answers `200` with the statement and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.approve` |

**E2: Not found or invalid body** (at Steps 3 and 4) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown or another tenant's: `404`. `reason` missing, blank or over 500, another field: `400` |

**E3: Not closed** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement is `ABIERTO` or `DESCARTADO`, also when two reopenings run at once. Answers `409` with `params.status` |

**E4: Its closer reopens it** (at Step 4) `TRE_REOPEN_BY_CLOSER` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user closed it (`closed_by`), administrator included. Answers `422`. The database refuses it too (the statement's guard) |
| 2 | Web | "Reabrir conciliación" disabled for its closer with "Usted cerró esta conciliación: debe reabrirla otra persona." |

**E5: Not the last** (at Step 4) `TRE_RECONCILIATION_NOT_LAST` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A later statement of the account is `CERRADO` or has a live match. Answers `409` with its `statementId`, `year` and `month` |
| 2 | Web | Says the later month is to be reopened, or its matches removed, first |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/reopen`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it. Body `{ "reason": "…" }` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_REOPEN_BY_CLOSER` (422), `TRE_RECONCILIATION_NOT_LAST` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-024-01 | Reopen on screen | A month the spec closes as the treasurer | The administrator: "Reabrir conciliación", a reason, confirm | The statement "Abierto" again | The treasurer sees no "Reabrir conciliación" (no `bank.approve`) | e2e |
| TC-TRE-024-02 | Reopen and its effects | November closed by the treasurer, with a matched bank movement | The finance manager reopens it; voids the movement (UC-TRE-008); closes again after removing its match | `200`; the void `200`; the close `200` | `ABIERTO`, `reopenings` with who, when, why; one `bank_statement.reopen` WARNING with the frozen figures; the first close's outstanding items kept with close number 1, the new ones with 2; the report shows the latest | api |
| TC-TRE-024-03 | The closer, the order, the state | November closed by the administrator; December closed; then December reopened and given a live match; an open statement | The administrator reopens November; the finance manager reopens November; then with December reopened but matched; an open one | `422 TRE_REOPEN_BY_CLOSER`; `409 TRE_RECONCILIATION_NOT_LAST` with December twice; `409 TRE_STATEMENT_STATUS_INVALID` | As the owner role the guard refuses a reopening by its closer | api |
| TC-TRE-024-04 | Body, versions, isolation, permission | A closed statement of tenant A at version 9 | No reason; `If-Match: "8"`; no header; as B; as the treasurer | `400`; `412`; `428`; `404`; `403` with `bank.approve` | Unchanged | api |
