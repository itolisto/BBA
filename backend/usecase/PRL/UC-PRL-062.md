### UC-PRL-062: Approve an opening

**Goal:** A second person approves an opening balance, and the account counts it from then on.

**Description:** T-PRL P4 (N-41; built 2026-12-15). At the opening's version, while `PENDIENTE`, by a holder of `payroll_change.approve` who is not the person who recorded it (payroll's own check, BR-PRL-048: the service refuses with `APR_SEGREGATION_OF_DUTIES`, `role` `SUBMITTER`, and the database proves it with the check that `resolved_by` differs from `recorded_by`; there is no round, as BR-PRL-047). The opening turns `APROBADO` with `resolved_by` and `resolved_at`, and from then on it is part of the account's balance (UC-PRL-060) and of the provision a 20h run finds held (BR-PRL-036). **It posts nothing** and moves no ledger balance. An approved opening is never changed.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or administrator (`payroll_change.approve`) |
| Trigger | "Aprobar" on a pending opening, in "Autorizaciones" or on the file's tab |

**Preconditions:** Permission `payroll_change.approve`; the caller did not record the opening.

**Postconditions (Success):** The opening `APROBADO` at one version up; an `audit_event` `payroll_benefit_opening.approve` with the benefit, cycle, amount and days.

**Rules:** BR-PRL-048

**Prototype:** V270's approval of an opening (L33843).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)). UC-PRL-073 now lists the pending openings of every employee.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/benefit-openings/{id}/approve` with `If-Match` |
| 2 | System | Locks the opening; compares the version; checks it `PENDIENTE` |
| 3 | System | Refuses the recorder |
| 4 | System | Marks the opening `APROBADO`; writes the audit event |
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
| 1 | System | The opening is `APROBADO` or `RECHAZADO` (a second approval included): `409`, `params.status` |

**E4: The recorder approves** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `APPROVE`, `params.role` `SUBMITTER`, an administrator included; nothing is written. The database's check proves it too |

#### API Endpoint

`POST /api/v1/payroll/benefit-openings/{id}/approve`: synchronous, no body. **`If-Match` required** (the opening's version, read with UC-PRL-060); `Idempotency-Key` not used (a second call finds the opening `APROBADO` and answers E3).

The answer is UC-PRL-061's shape with `status` `APROBADO`, `resolvedBy` and `resolvedAt`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_BENEFIT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-062-01 | An opening approved | A pending opening; another holder of `payroll_change.approve` | Approve | `200` | `APROBADO`; `audit_event` `payroll_benefit_opening.approve`; UC-PRL-060's balance now holds it; the journal has no new entry | api |
| TC-PRL-062-02 | The recorder | The recorder holds `payroll_change.approve` (an administrator among them) | Approve | `422` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`; the opening `PENDIENTE`; the owner role writing `resolved_by` equal to `recorded_by` is refused by the check | api |
| TC-PRL-062-03 | Not pending, stale, no permission, another tenant | An approved opening; a stale version; a holder of `payroll.employee` only; an opening of company B | Approve each | `409`, `412`, `403`, `404` | `PRL_BENEFIT_STATUS_INVALID` with `params.status`; `params.permission` `payroll_change.approve` | api |
| TC-PRL-062-04 | Concurrent approvals; nothing changes after | Two approvals of one opening at once; an approved opening | Approve; then the owner role updates its amount | One `200` and one `409` or `412`; the update refused | One `resolved_at`; the guard freezes an approved opening | api |
| TC-PRL-062-05 | On screen | A finance manager; an opening recorded by human resources | "Aprobar" | The opening "Aprobado" and counted in the balance | | e2e |

---
