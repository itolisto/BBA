### UC-TRE-025: Discard statement lines

**Goal:** The treasurer takes out lines imported or typed by mistake, without erasing them.

**Description:** Discards unmatched lines of an `ABIERTO` statement with a reason (BR-TRE-009): they become `DESCARTADA` with who, when and why, leave the figures and the dedupe key (so a file discarded by mistake can be imported again), and stay listed under "Descartadas". `all: true` discards every pending line of the statement; when the statement is then left with no live line and no match and is the latest of its bank account, it becomes `DESCARTADO` too, leaving the sequence of months (a first statement imported on the wrong account or month is undone this way).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | Selects lines and "Descartar líneas", or "Descartar importación" for a whole batch, or "Descartar estado de cuenta"; writes the reason; confirms |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`. The statement `ABIERTO`; the lines pending.

**Postconditions (Success):** The lines `DESCARTADA`; the statement's `version` one higher, or the statement `DESCARTADO`; an `audit_event` `bank_statement.discard` (INFO) with the lines' count, their total, the batch when one, and the reason.

**Rules:** BR-TRE-009, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the lines (or a batch, or all), writes the reason, confirms |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/discard` with `{ "lineIds": [...] }`, `{ "batch": n }` or `{ "all": true }`, the `reason`, and `If-Match: "<version>"` |
| 3 | System | Validates the body (exactly one of the three; 1 to 3 000 ids; `reason` 1 to 500) |
| 4 | System | In one transaction: the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` (`ABIERTO`, E3; the version, E5); the lines `FOR UPDATE` in id order (of the statement, `PENDIENTE`: E4); sets them `DESCARTADA`; the statement `DESCARTADO` when A1 applies, else its version raised; inserts the `audit_event` |
| 5 | System | Answers `200` with the statement's shape |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |

**E2: Invalid body or not found** (at Steps 3 and 4) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | None or more than one of `lineIds`, `batch`, `all`: `REQUIRED` or `NOT_ALLOWED_VALUE`; an id twice: `NOT_UNIQUE`; a line id of no line of the statement: `REFERENCE_NOT_FOUND`; a `batch` the statement does not have: `REFERENCE_NOT_FOUND`; the reason as UC-TRE-023 E2. The statement unknown or another tenant's: `404` |

**E3: Not open** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.status` |

**E4: A line is matched or discarded** (at Step 4) `TRE_LINE_STATUS_INVALID` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A named line is `CONCILIADA` (`MATCHED`: its match is removed first, UC-TRE-023), `DESCARTADA` (`DISCARDED`) or the `SALDO_INICIAL` line (`OPENING`: it is replaced only by a corrected opening, UC-TRE-009 A2, or goes with the whole statement, A1). Answers `409` with `params.lineId` and `params.reason`; nothing is discarded. With `batch` the matched lines of the batch are left as they are and the others discarded (the answer counts them); with `all` the opening line goes too only when the statement is discarded whole (A1), else it stays |

**E5: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match`: `428` |

#### Alternative Flows

**A1: The whole statement** (at Step 4) (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | After the discard the statement has no live line and no live match and no later statement exists: it becomes `DESCARTADO`, its month free for a new import; the bank account keeps `has_movements` |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/discard`: synchronous. **`If-Match` required** (the statement's version). `Idempotency-Key` not used: a repeat finds the lines discarded. Body: one of `lineIds` (1 to 3 000), `batch` (a number), `all` (`true`), and `reason` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_LINE_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-025-01 | Discard on screen | A statement the spec imports | Select two lines, "Descartar líneas", a reason, confirm | The lines under "Descartadas"; the counts updated | | e2e |
| TC-TRE-025-02 | Lines, a batch, the whole statement | A first statement with two batches, one line matched | `lineIds` of two pending lines; `batch` 2; then the match removed and `all` | `200` each | The lines `DESCARTADA` with reason, who, when; `linesTotal` without them; the batch's matched line left as is; after `all` the statement `DESCARTADO`, a new import of that month `201`; one `bank_statement.discard` each; the discarded lines no longer duplicates (BR-TRE-010) | api |
| TC-TRE-025-03 | Refusals | A matched line; a discarded line; the opening line of a first statement; a closed statement; a first statement with a later one | Discard each; `all` on the one with a later statement | `409 TRE_LINE_STATUS_INVALID` with `MATCHED`, `DISCARDED` and `OPENING`; `409 TRE_STATEMENT_STATUS_INVALID`; `200` with the movement lines discarded, the opening line kept and the statement still `ABIERTO` | | api |
| TC-TRE-025-04 | Body, versions, isolation, permission | A statement of tenant A | `lineIds` and `all` together; none; an unknown batch; `If-Match` stale; none; as B; as the auditor | `400` (the field codes of E2); `412`; `428`; `404`; `403` with `bank.reconcile` | | api |
