### UC-PER-005: Approve a reopening

**Goal:** Another person approves a reopening request, and the month opens for a week.

**Description:** A holder of `period.reopen` other than the requester approves a pending request (one step, BR-PER-009; the engine's segregation, BR-APR-002, bars the requester). The approval opens the month until the end of the 7th day counting the day of the approval in America/Guatemala (`reopenUntil`: the start of the 8th day), unless a person closes it before (UC-PER-003); past `reopenUntil` the forced close of slice 13b closes it. The approval answers only the close it was asked about: the request keeps the period's version when it was made, and the database opens the month only at that version (`accounting_period_guard`). Its rejection is UC-PER-009 (one endpoint per use case, as the other approvals: UC-SUP-006 and UC-SUP-007). Slice 13a.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (the approver) |
| Trigger | On the periods screen, reached also from "Por atender", clicks "Aprobar reapertura" on a month with a pending request |

**Preconditions:** Permission `period.reopen`. The request is `PENDIENTE`. The person is not its requester.

**Postconditions (Success):** The request `APROBADA` with `decidedBy`, `decidedAt` and `reopenUntil`; its round `APPROVED`; the period `OPEN` with `reopenUntil` and the request that reopened it, `closedAt` and `closedBy` cleared and `closedWithPending` and `forced` false, its version one higher; a critical `audit_event` `period.reopen`.

**Rules:** BR-PER-009, BR-PER-003, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005

**Prototype:** none (the prototype reopens in one action, `abrirPeriodo` L2343). Deliberate: c-21 b, c-74 b.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sees the month's pending request, "Reapertura solicitada" with its reason, and clicks "Aprobar reapertura"; the web asks to confirm, repeating the reason and saying until when the month will be open. The requester is not named on the screen (`pendingReopen` carries the id; the audit log names them) [design] |
| 2 | Web | Sends `POST /api/v1/period-reopen-requests/{id}/approve` with `If-Match: "<request version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" |
| 4 | System | In one transaction, locks the request's period `FOR NO KEY UPDATE`, then the request `FOR UPDATE`; checks the version and that it is `PENDIENTE`; approves its round through the engine (which refuses the requester); sets the request `APROBADA` and the period `OPEN` until `reopenUntil`; inserts the `audit_event` `period.reopen` (entity: the period; `after` holds the status, the year, the month, the reason, the requester, the request id and `reopenUntil`; `CRITICAL`) |
| 5 | System | Answers `200` with the request and the new `ETag` |
| 6 | Web | Shows the month "Abierto", "Reabierto hasta DD/MM/YYYY" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `period.reopen` |

**E2: Request not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404`, the same for an unknown id, another tenant's id and a malformed one |

**E3: The requester approves** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The requester approves their own request. Answers `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes |
| 2 | Web | Shows no decision buttons to the requester |

**E4: Not pending** (at Step 4) `PER_REOPEN_NOT_PENDING` (BR-PER-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The request was decided already (the version matched). Answers `409` with `params.status`; nothing changes |

**E5: Stale version; missing `If-Match`** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` without the header |

**E6: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` |

#### Alternative Flows

**A1: Reject** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar" instead: UC-PER-009 |

**A2: The reopened month is closed by hand** (after Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Closes the month before `reopenUntil` (UC-PER-003): the close clears `reopenUntil` and raises the period's version, so this approval does not open it again; a new request is needed |

**A3: The 7 days pass** (after Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first nightly pass from `reopenUntil` on closes the month by force (UC-PER-003 A3, slice 13b; TC-PER-003-20) |

#### API Endpoint

`POST /api/v1/period-reopen-requests/{id}/approve`: synchronous. **`If-Match` required** (the request's version). `Idempotency-Key` not used (the version makes a repeat harmless). No body: one sent is not read, as in every approval (UC-INV-010, UC-SUP-006).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the request as in UC-PER-004, with `"status": "APROBADA"`, `"decidedBy"`, `"decidedAt"`, `"reopenUntil": "2026-12-15T06:00:00Z"` (the start of the 8th day in Guatemala, approved on 08/12/2026) and `"version": 2`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PER_REOPEN_NOT_PENDING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-005-01 | Approve from the screen | A pending request by another user | Click "Aprobar reapertura", confirm | The month shows "Abierto" and "Reabierto hasta" | The requester sees no decision buttons | e2e |
| TC-PER-005-02 | Approve | A pending request of March, approved on 08/12/2026 at 10:00 Guatemala | `POST approve` by another holder with `If-Match: "1"` | `200`, `ETag: "2"` | Request `APROBADA`, `decidedBy` the caller, `reopenUntil` 2026-12-15T06:00:00Z; March `OPEN` with the same `reopenUntil`, `closedAt` null; the round `APPROVED` | api |
| TC-PER-005-03 | Audit event | A pending request | Approve | `200` | One `period.reopen` by the approver with `after.reason`, `after.requestedBy`, `after.reopenUntil`, `CRITICAL` | api |
| TC-PER-005-04 | Posting after the approval | March closed, a request pending | Post in March; approve; post again | `409 JRN_PERIOD_CLOSED`; `200`; `201` | | api |
| TC-PER-005-05 | The requester cannot approve | A pending request | `approve` by its requester | `422 APR_SEGREGATION_OF_DUTIES` | `params.role` `SUBMITTER`, `params.step` `APPROVE`; nothing changes | api |
| TC-PER-005-06 | Not pending | An approved request | `approve` again with its current version | `409 PER_REOPEN_NOT_PENDING` | `params.status` `APROBADA` | api |
| TC-PER-005-07 | Stale version, missing `If-Match` | A pending request at version 1 | `If-Match: "0"`; none | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | `params.current` 1; nothing changes | api |
| TC-PER-005-08 | No permission, XSRF, unknown id | | Without `period.reopen`; without XSRF; a random id; a malformed one | `403 AUTH_FORBIDDEN`; `403 CSRF_TOKEN_INVALID`; `404 RESOURCE_NOT_FOUND` twice | | api |
| TC-PER-005-09 | Tenant isolation | A pending request of tenant A | `approve` as a holder of B | `404 RESOURCE_NOT_FOUND` | A's request pending | api |
| TC-PER-005-10 | Closed by hand before the limit | An approved reopening | Close the month (UC-PER-003); then, as the application role, open it again naming the same request | `200`; the update refused | `reopenUntil` and the request cleared; the approval does not answer the later close | api |
| TC-PER-005-11 | The database keeps the reopening | A closed period with a pending request | As the application role: set the period `OPEN` with no approved request; approve the request with its round still open; decide it as its requester | Each refused | `accounting_period_guard`, `period_reopen_request_guard` | api |
