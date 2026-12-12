### UC-PER-004: Request the reopening of a period

**Goal:** The user asks to reopen a closed month, with a reason, for another person to approve.

**Description:** Since slice 13a (c-21 b, c-74 b, the 13 list's Decision 1; ADR-0023, accepted 2026-12-08) a closed period is no longer reopened in one action: a holder of `period.reopen` records a request with a reason, and another holder approves or rejects it (UC-PER-005). Nothing changes in the period until the approval. Any closed month may be asked for. A month has at most one pending request. The request opens a one-step approval round, subject `PERIOD_REOPEN` (ADR-0017 as amended by ADR-0023), submitted by the requester. Replaces the direct reopening of the first ledger slice (`POST /api/v1/periods/{id}/reopen`, removed).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Solicitar reapertura" on a closed month, writes the reason and confirms |

**Preconditions:** Permission `period.reopen`. The period is closed and has no pending request.

**Postconditions (Success):** A `period_reopen_request` `PENDIENTE` with the reason and the requester, its open `PERIOD_REOPEN` round of one step, and a critical `audit_event` `period.reopen_request` exist. The period is unchanged.

**Rules:** BR-PER-003, BR-PER-009, BR-APR-001, BR-AUD-002, BR-APR-005

**Prototype:** `abrirPeriodo` L2343-2358 (a modal that requires a motive, "Indique el motivo.", then reopens at once). Deliberate differences: a request approved by another person (c-21 b); the reopening lasts at most 7 days (c-74 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Solicitar reapertura" on a closed month; a dialog asks for the reason, says another person must approve it and that the month stays open at most until the end of the 7th day; the user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/periods/{id}/reopen-requests` with `{ "reason": "..." }`, `Idempotency-Key` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" and validates the body: `reason` text of 1 to 500 characters after trimming |
| 4 | System | In one transaction, locks the period `FOR NO KEY UPDATE` (the lock order of the close and the approval), checks it is `CLOSED` and has no pending request, inserts the request `PENDIENTE`, opens its round through the approval engine (submitted by the requester) and inserts the `audit_event` `period.reopen_request` (entity: the period; `after` holds the request id, the year, the month and the `reason`; `CRITICAL`) |
| 5 | System | Answers `201` with the request and `Location: /api/v1/periods?year=<year>` |
| 6 | Web | Shows the month's mark "Reapertura solicitada" and a saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.reopen` |

**E2: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-PER-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason` gives `REQUIRED`; one over 500 characters gives `TOO_LONG` with `max`; any other field gives `UNKNOWN_FIELD`. Answers `400`; nothing changes |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E3: Period not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E4: The period is not closed** (at Step 4) `PER_ALREADY_OPEN`, `PER_PERIOD_FUTURE` (BR-PER-003, BR-PER-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `OPEN` period answers `409 PER_ALREADY_OPEN`; a `FUTURE` one `409 PER_PERIOD_FUTURE`; nothing is written |

**E5: A request already waits** (at Step 4) `PER_REOPEN_PENDING` (BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month has a `PENDIENTE` request, including one sent at the same moment (the period's lock, then the partial unique index, decide). Answers `409` with `params.requestId`; nothing is written |

**E6: Missing `Idempotency-Key`; same key, different request, or the first still running** (at Step 3) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PER-002 E4 and E5 |

**E7: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body returns the original `201` and writes nothing more |

#### API Endpoint

`POST /api/v1/periods/{id}/reopen-requests`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match`: the period's lock and the one pending request per month guard it.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "reason": "Ajuste de la depreciación de octubre autorizado por gerencia" }
```

**Sample Response** `201`, `Location: /api/v1/periods?year=2026`

```json
{ "id": "0193b1d0-3a00-7a10-8c02-000000000001", "periodId": "0193b1d0-3a00-7a10-8c01-000000000010",
  "year": 2026, "month": 10, "status": "PENDIENTE",
  "reason": "Ajuste de la depreciación de octubre autorizado por gerencia",
  "requestedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11", "requestedAt": "2026-12-08T15:10:00Z",
  "decidedBy": null, "decidedAt": null, "rejectReason": null, "reopenUntil": null, "version": 1 }
```

**Error codes:** `PER_ALREADY_OPEN` (409), `PER_PERIOD_FUTURE` (409), `PER_REOPEN_PENDING` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-004-01 | Request from the screen | User with `period.reopen`, a closed month | Click "Solicitar reapertura", type a reason, confirm | The month shows "Reapertura solicitada" and stays "Cerrado" | The confirm button stays disabled with an empty reason | e2e |
| TC-PER-004-02 | Request | Closed period | `POST` with a reason | `201`, `status` `PENDIENTE` | The period is still `CLOSED`, its version unchanged; `GET /periods` shows `pendingReopen` with the request's id and reason; a `PERIOD_REOPEN` round is open with one step | api |
| TC-PER-004-03 | Audit event with the reason | Closed period | `POST` | `201` | One `audit_event` `period.reopen_request` with the actor, the period id, `after.reason` and `severity` `CRITICAL` | api |
| TC-PER-004-04 | Posting still refused | Closed period with a pending request | Post an entry dated in it | `409 JRN_PERIOD_CLOSED` | Nothing changes until the approval | api |
| TC-PER-004-05 | Reason required | Closed period | No reason; `null`; `"   "`; 501 characters; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`; nothing written | api |
| TC-PER-004-06 | Not closed | An open period; a `FUTURE` one | `POST` | `409 PER_ALREADY_OPEN`; `409 PER_PERIOD_FUTURE` | Nothing written | api |
| TC-PER-004-07 | One pending request | A pending request | A second `POST` with a new key | `409 PER_REOPEN_PENDING` | `params.requestId` is the first's; one request | api |
| TC-PER-004-08 | Two requests at once | Closed period | Two `POST`s at the same instant with different keys | One `201`, one `409 PER_REOPEN_PENDING` | One pending request, one open round | api |
| TC-PER-004-09 | Unknown id | none | Random UUID; `abc` | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-PER-004-10 | No permission | User with `period.close` but not `period.reopen` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `period.reopen`; nothing written | api |
| TC-PER-004-11 | Missing XSRF header, missing key, replay | User with `period.reopen` | No XSRF header; no key; the same request twice with one key | `403 CSRF_TOKEN_INVALID`; `400 VALIDATION_FAILED`; the same `201` twice | One request | api |
| TC-PER-004-12 | Tenant isolation | Closed period of tenant A | `POST` as a user of B with `period.reopen` | `404 RESOURCE_NOT_FOUND` | No request in A | api |
| TC-PER-004-13 | The database keeps the request | A closed period | As the application role: a second pending request; a request for an open period; a change of a request's reason. As a superuser with the triggers off: a request with a blank reason | Each refused | `period_reopen_request_pending_uq`, `period_reopen_request_reason_ck`, `period_reopen_request_guard` | api |
