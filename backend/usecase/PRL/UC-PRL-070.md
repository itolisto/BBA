### UC-PRL-070: Reject an application with a reason

**Goal:** A second person rejects a benefit application that should not be paid.

**Description:** T-PRL P4 (N-41; built 2026-12-15). At the application's version, while `PENDIENTE`, by a holder of `payroll_change.approve` who is not the person who requested it (payroll's own check, BR-PRL-050, proved by the database). The body carries the `reason` (1 to 500 characters, one line). The application turns `RECHAZADA` with `reject_reason`, `rejected_by` and `rejected_at`, and never counts in a balance. Only a `PENDIENTE` application is rejected (the database lets no other status turn `RECHAZADA`): an `AUTORIZADA` one that nobody should pay has no way out yet, a gap reported to the orchestrator (it keeps its amount reserved for the others' check). A rejected application is not edited: a corrected one is requested again (UC-PRL-067).

| Field | Value |
|---|---|
| Primary Actor | Finance manager or administrator (`payroll_change.approve`) |
| Trigger | "Rechazar" on a pending application |

**Preconditions:** Permission `payroll_change.approve`; the caller did not request the application.

**Postconditions (Success):** The application `RECHAZADA`; an `audit_event` `payroll_benefit_application.reject` with the reason.

**Rules:** BR-PRL-050

**Prototype:** V270's rejection of an application (L33873).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)); TC-PRL-070-04 in `payroll.files.spec.ts`, 2026-12-18).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/benefit-applications/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks the application; compares the version; checks it `PENDIENTE`; validates the reason |
| 3 | System | Refuses the requester |
| 4 | System | Marks the application `RECHAZADA`; writes the audit event |
| 5 | System | `200` with the application and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428` |

**E3: Not pending** (at Step 2) `PRL_BENEFIT_STATUS_INVALID` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The application is not `PENDIENTE`: `409`, `params.status` |

**E4: The requester rejects** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `REJECT`, `params.role` `SUBMITTER`; nothing is written |

**E5: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing (`REQUIRED`), outside 1 to 500 characters (`TOO_LONG`) or with a control character (`INVALID_FORMAT`); an unknown field (`UNKNOWN_FIELD`): `400` |

#### API Endpoint

`POST /api/v1/payroll/benefit-applications/{id}/reject`: synchronous. **`If-Match` required** (the application's version); `Idempotency-Key` not used (a second call finds the application `RECHAZADA` and answers E3).

```json
{ "reason": "El trabajador retiró la solicitud" }
```

The answer is UC-PRL-067's shape with `status` `RECHAZADA`, `rejectedBy`, `rejectedAt` and `rejectReason`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_BENEFIT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-070-01 | An application rejected | A pending application | Reject with a reason | `200` | `RECHAZADA` with `rejectReason`; `audit_event` `payroll_benefit_application.reject`; not in any balance; a new request is accepted | api |
| TC-PRL-070-02 | The requester | The requester holds `payroll_change.approve` | Reject | `422` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`; the application `PENDIENTE` | api |
| TC-PRL-070-03 | Not pending, bad reason, stale, no permission, another tenant | An `AUTORIZADA` application; no reason; 501 characters; a stale version; a holder of `payroll.employee` only; company B's application | Reject each | `409`, `400`, `400`, `412`, `403`, `404` | `PRL_BENEFIT_STATUS_INVALID` with `params.status`; `REQUIRED`, `TOO_LONG` on `reason`; `params.permission` `payroll_change.approve` | api |
| TC-PRL-070-04 | On screen | A finance manager; a pending application | "Rechazar" with a reason | The application "Rechazada" with its reason | | e2e |

---
