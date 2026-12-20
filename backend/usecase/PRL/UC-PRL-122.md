### UC-PRL-122: Discard a draft pay change

**Goal:** The proposer lets go of a pay change that was saved as a draft and will not be sent.

**Description:** V338 HR-3 stage B (BR-PRL-078). Only the proposer, a holder of `payroll.employee`, and only while the change is `BORRADOR`: it becomes `DESCARTADA` (final; the row is kept, never deleted) and stops counting as the employee's open change, so another may be proposed. A draft has no round and no effect; nothing else changes. Another user, an administrator included, gets `AUTH_FORBIDDEN` with `params.reason` `NOT_PROPOSER`.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`), the proposer |
| Trigger | "Descartar" on a draft pay change |

**Preconditions:** Permission `payroll.employee`; the caller proposed the change; the change `BORRADOR`; the version matches.

**Postconditions (Success):** The change `DESCARTADA`; an `audit_event` `payroll_pay_change.discard`.

**Entities:** `payroll_pay_change`.

**Rules:** BR-PRL-078

**Prototype:** V338's draft of a pay change, discarded (ASTRA338 L35488).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage B; web built 2026-12-19 (V338 HR-3 stage C)). `PayChangeController.discard`, `PayChangeService.discard`; `PayChangeApiTest` TC-PRL-122-01, -02. Web: "Descartar" of a draft (`PayChangeActions.discardChange`); `payroll.changes.spec.ts` TC-PRL-122-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/pay-changes/{id}/discard` with `If-Match` |
| 2 | System | Locks the change; checks the caller is its proposer, the status `BORRADOR` and the version |
| 3 | System | Sets `DESCARTADA`; writes the audit event; `200` with the change |

#### Error Flows

**E1: No permission, not the proposer** (at Steps 1, 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee`; or `params.reason` `NOT_PROPOSER` for another user, an administrator included |

**E2: Not a draft** (at Step 2) `PRL_CHANGE_STATUS_INVALID` (BR-PRL-078)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E3: Version conflict, not found** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` for a change that is not the company's, another tenant's included |

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/payroll/pay-changes/{id}/discard`: synchronous. **`If-Match` required.** No body.

The answer is UC-PRL-051's shape with `status` `DESCARTADA`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_CHANGE_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-122-01 | Discard a draft | A draft by the caller | Discards it | `200` | `DESCARTADA`; no round; the employee may propose another change; `audit_event` `payroll_pay_change.discard`; the discarded change never changes again (the owner role writing it back is refused by the guard) | api |
| TC-PRL-122-02 | The refusals | A pending change; a returned change; a draft of another user (also an administrator); a change of company B; a stale version; no `If-Match`; no permission | discards each | `409`, `409`, `403`, `404`, `412`, `428`, `403` | `PRL_CHANGE_STATUS_INVALID` with `params.status`; `params.reason` `NOT_PROPOSER`; `RESOURCE_NOT_FOUND`; `VERSION_CONFLICT`; `VERSION_REQUIRED`; `params.permission` `payroll.employee`; nothing changed | api |

---
