### UC-PRL-063: Reject an opening with a reason

**Goal:** A second person rejects a mistaken opening, and its cycle is free for a corrected one.

**Description:** T-PRL P4 (N-41; built 2026-12-15). At the opening's version, while `PENDIENTE`, by a holder of `payroll_change.approve` who is not the person who recorded it (payroll's own check, BR-PRL-048, proved by the database). The body carries the `reason` (1 to 500 characters, one line). The opening turns `RECHAZADO` with `reject_reason`, `resolved_by` and `resolved_at`; it never enters a balance, and the unique live opening of its employee, benefit and cycle is free again (UC-PRL-061, A2). A rejected opening is not edited: a corrected one is recorded again.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or administrator (`payroll_change.approve`) |
| Trigger | "Rechazar" on a pending opening |

**Preconditions:** Permission `payroll_change.approve`; the caller did not record the opening.

**Postconditions (Success):** The opening `RECHAZADO`; an `audit_event` `payroll_benefit_opening.reject` with the reason.

**Rules:** BR-PRL-048

**Prototype:** V270's rejection of an opening (L33843).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)); TC-PRL-063-04 in `payroll.files.spec.ts`, 2026-12-18).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/benefit-openings/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks the opening; compares the version; checks it `PENDIENTE`; validates the reason |
| 3 | System | Refuses the recorder |
| 4 | System | Marks the opening `RECHAZADO`; writes the audit event |
| 5 | System | `200` with the opening and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428` |

**E3: Not pending** (at Step 2) `PRL_BENEFIT_STATUS_INVALID` (BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The opening is `APROBADO` or `RECHAZADO`: `409`, `params.status` |

**E4: The recorder rejects** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `REJECT`, `params.role` `SUBMITTER`; nothing is written |

**E5: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing (`REQUIRED`), outside 1 to 500 characters (`TOO_LONG`) or with a control character (`INVALID_FORMAT`); an unknown field (`UNKNOWN_FIELD`): `400` |

#### API Endpoint

`POST /api/v1/payroll/benefit-openings/{id}/reject`: synchronous. **`If-Match` required** (the opening's version); `Idempotency-Key` not used (a second call finds the opening `RECHAZADO` and answers E3).

```json
{ "reason": "Saldo de otro ciclo" }
```

The answer is UC-PRL-061's shape with `status` `RECHAZADO`, `rejectReason`, `resolvedBy` and `resolvedAt`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_BENEFIT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-063-01 | An opening rejected | A pending opening | Reject with a reason | `200` | `RECHAZADO` with `rejectReason`; `audit_event` `payroll_benefit_opening.reject`; not in the balance; a new opening of the cycle is recorded (`201`) | api |
| TC-PRL-063-02 | The recorder | The recorder holds `payroll_change.approve` | Reject | `422` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`; the opening `PENDIENTE` | api |
| TC-PRL-063-03 | A bad reason, not pending, stale, no permission, another tenant | An approved opening; no reason; 501 characters; a stale version; a holder of `payroll.employee` only; company B's opening | Reject each | `400`, `400`, `409`, `412`, `403`, `404` | `REQUIRED`, `TOO_LONG` on `reason`; `PRL_BENEFIT_STATUS_INVALID`; `params.permission` `payroll_change.approve` | api |
| TC-PRL-063-04 | On screen | A finance manager; a pending opening | "Rechazar" with a reason | The opening "Rechazado" with its reason | | e2e |

---
