### UC-PRL-069: Approve an application (balance checked again)

**Goal:** A second person approves a benefit application, and it waits for Treasury to pay it.

**Description:** T-PRL P4 (N-41, T-PRL D-2; built 2026-12-15). At the application's version, while `PENDIENTE`, by a holder of `payroll_change.approve` who is not the person who requested it (payroll's own check, BR-PRL-050: the service refuses with `APR_SEGREGATION_OF_DUTIES`, `role` `SUBMITTER`, and the database proves it; V270's flow has three people, L33873, and no approval round is added: the run's payer bar is payroll's own too). **The balance is checked again:** the amount must be within the cycle's balance at the application's date (UC-PRL-060) less the cycle's other `AUTORIZADA` applications (`PRL_BENEFIT_BALANCE_EXCEEDED`, `params.available`), so that two requests that each fit but together do not are not both approved, severance included (T-PRL D-2, i). The application turns `AUTORIZADA` with `approved_by` and `approved_at`, and from then on it reserves its amount for the others' check. Lock order: the application is read to find its file, the file `FOR NO KEY UPDATE` (so that the employee's approvals and a 20h run's preparation, which reads the file first, never wait on each other in a cycle), then the application and the cycle's other applications in id order.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or administrator (`payroll_change.approve`) |
| Trigger | "Aprobar" on a pending application, in "Autorizaciones" or on the file's tab |

**Preconditions:** Permission `payroll_change.approve`; the caller did not request the application.

**Postconditions (Success):** The application `AUTORIZADA` at one version up; an `audit_event` `payroll_benefit_application.approve` with the benefit, cycle, amount and the available balance read.

**Rules:** BR-PRL-050

**Prototype:** V270's approval of an application (L33873: the approver is not the proposer).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/benefit-applications/{id}/approve` with `If-Match` |
| 2 | System | Reads the application to find its file; locks the file, then the application; compares the version; checks it `PENDIENTE` |
| 3 | System | Refuses the requester |
| 4 | System | Reads the cycle's balance at the date and its other `AUTORIZADA` applications; checks the amount |
| 5 | System | Marks the application `AUTORIZADA`; writes the audit event |
| 6 | System | `200` with the application and its `ETag` |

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
| 1 | System | The application is not `PENDIENTE` (a second approval included): `409`, `params.status` |

**E4: The requester approves** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `APPROVE`, `params.role` `SUBMITTER`, an administrator included; nothing is written. The database's check proves it too |

**E5: Above the balance now** (at Step 4) `PRL_BENEFIT_BALANCE_EXCEEDED` (BR-PRL-050, BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The balance moved since the request (a void of a run, another application authorised, a payment): `422`, `params.available` and `params.requested`; the application stays `PENDIENTE` to be rejected (UC-PRL-070) |

#### API Endpoint

`POST /api/v1/payroll/benefit-applications/{id}/approve`: synchronous, no body. **`If-Match` required** (the application's version, read with UC-PRL-068 or UC-PRL-060); `Idempotency-Key` not used (a second call finds the application `AUTORIZADA` and answers E3).

The answer is UC-PRL-067's shape with `status` `AUTORIZADA`, `approvedBy` and `approvedAt`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_BENEFIT_STATUS_INVALID` (409), `PRL_BENEFIT_BALANCE_EXCEEDED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-069-01 | An application approved | A pending application within the balance; another holder of `payroll_change.approve` | Approve | `200` | `AUTORIZADA`; `audit_event` `payroll_benefit_application.approve`; UC-PRL-060's `authorised` holds it and `available` falls; the balance unchanged; no entry posted | api |
| TC-PRL-069-02 | The requester | The requester holds `payroll_change.approve` (an administrator among them) | Approve | `422` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`; the application `PENDIENTE`; the owner role writing `approved_by` equal to `proposed_by` is refused by the check | api |
| TC-PRL-069-03 | The balance is checked again | A balance of Q1,000.00; two pending applications of Q700.00 | Approve the first; approve the second | `200`, `422` | `PRL_BENEFIT_BALANCE_EXCEEDED` with `params.available` 30 000; the second `PENDIENTE`; two approvals at once give one `200` and one `422` | api |
| TC-PRL-069-04 | Severance of an active file (T-PRL D-2) | A severance application of an `ACTIVO` file within its accrued balance; one above it after a void of a run lowered the balance | Approve each | `200`, `422` | `AUTORIZADA`; `PRL_BENEFIT_BALANCE_EXCEEDED`: the cap, not the file's status, decides | api |
| TC-PRL-069-05 | Not pending, stale, no permission, another tenant | A rejected application; a stale version; a holder of `payroll.employee` only; an application of company B | Approve each | `409`, `412`, `403`, `404` | `PRL_BENEFIT_STATUS_INVALID` with `params.status`; `params.permission` `payroll_change.approve` | api |
| TC-PRL-069-06 | On screen | A finance manager; a pending application | "Aprobar" in "Autorizaciones" | The application "Autorizada" and in Treasury's queue | | e2e |

---
