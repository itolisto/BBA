### UC-PRL-054: Reject a pay change with a reason

**Goal:** A second person turns a pay change down, with the reason, and the previous value stays in force.

**Description:** T-PRL P3 (N-37; designed 2026-12-14, not built). At the change's version, while `PENDIENTE`, by a holder of `payroll_change.approve` who is not its proposer (the engine's `REJECT` step of the `PAYROLL_CHANGE` round, BR-APR-002). The body carries the `reason` (1 to 200 characters, one line). The round ends `REJECTED`, the change `RECHAZADO` with `reject_reason`, `resolved_by` and `resolved_at`; nothing is written to the salaries, concepts or loans, so the employee may be proposed another change straight away. A change is rejected, never withdrawn by its proposer (ADR-0017 amendment 20). Lock order as the approval's: the change, its round, the file.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or administrator (`payroll_change.approve`) |
| Trigger | "Rechazar" on a pending change |

**Preconditions:** Permission `payroll_change.approve`; the caller proposed no part of the change.

**Postconditions (Success):** The change `RECHAZADO` with its reason, its round `REJECTED`; an `audit_event` `payroll_pay_change.reject` with the reason.

**Rules:** BR-PRL-042, BR-APR-001, BR-APR-002

**Prototype:** V270's rejection of a pay change (L33672); ours carries a reason.

**Implementation Status:** Backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: `changes/change-actions.ts` (a reason is asked); e2e TC-PRL-054-04). `PayChangeService.reject`; `PayChangeApiTest` TC-PRL-054-01, -02, -03.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/pay-changes/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks the change, its round and the file; compares the version; checks the change `PENDIENTE` |
| 3 | System | The engine's `REJECT` step refuses the proposer |
| 4 | System | Marks the change `RECHAZADO` with the reason; writes the audit event |
| 5 | System | `200` with the change and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: Not found, stale, no version, invalid body** (at Steps 1, 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428`; `400` (`REQUIRED`, `TOO_LONG` on `reason`) |

**E3: Not pending** (at Step 2) `PRL_CHANGE_STATUS_INVALID` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The change is `APROBADO` or `RECHAZADO`: `409`, `params.status` |

**E4: The proposer rejects** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `REJECT`, `params.role` `SUBMITTER`; the database proves it too |

#### API Endpoint

`POST /api/v1/payroll/pay-changes/{id}/reject`: synchronous. **`If-Match` required**; `Idempotency-Key` not used (a second call finds the change `RECHAZADO` and answers E3).

```json
{ "reason": "El monto no coincide con el acuerdo firmado" }
```

The answer is UC-PRL-051's shape with `status` `RECHAZADO`, `rejectReason`, `resolvedBy` and `resolvedAt`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_CHANGE_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-054-01 | Rejected with a reason | A pending raise; another holder of `payroll_change.approve` | Reject with a reason | `200` | `RECHAZADO` with `rejectReason`; the round `REJECTED`; no salary row; the previous salary still the one paid; a new change may be proposed; `audit_event` `payroll_pay_change.reject` | api |
| TC-PRL-054-02 | The proposer, no reason, not pending | The proposer (an administrator among them); an empty reason; a decided change | Reject each | `422`, `400`, `409` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`; `REQUIRED` on `reason`; `PRL_CHANGE_STATUS_INVALID` | api |
| TC-PRL-054-03 | Stale, no permission, another tenant | A stale version; a holder of `payroll.employee` only; a change of company B | Reject each | `412`, `403`, `404` | `params.permission` `payroll_change.approve` | api |
| TC-PRL-054-04 | On screen | A finance manager; a pending change | "Rechazar", a reason | The change "Rechazado" with the reason; human resources may propose again | | e2e |

---
