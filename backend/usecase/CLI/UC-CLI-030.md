### UC-CLI-030: Approve a matrix version

**Goal:** A person other than the preparer approves the matrix's ranges, which then are in force for the sales issued from then on.

**Description:** One step after the submission (ADR-0017, amendment 21). The approval closes the round `APPROVED`, sets the version `APROBADA` and, when the company had a version in force, sets that one `REEMPLAZADA` first in the same transaction (the database checks the pair at commit; BR-CLI-020). The rejection is UC-CLI-033. The submitter never approves (BR-APR-002), the administrator bound like anyone. A sale already issued keeps the version stamped on it (BR-SAL-046): approving a version changes only the sales issued after it. The task list's "approve and reject" is this use case and UC-CLI-033, one operation each (`scripts/contract-check.py`).

| Field | Value |
|---|---|
| Primary Actor | Matrix approver |
| Trigger | "Aprobar" on a version in approval |

**Preconditions:** Permission `store_credit_matrix.approve`; the version is `EN_APROBACION`; the caller did not submit its round.

**Postconditions (Success):** The round `APPROVED` with the `APPROVE` step by the caller; the version `APROBADA` with `approved_at`; the previous version in force `REEMPLAZADA` with `superseded_at`; `version` one higher on each; an `audit_event` `store_credit_matrix.approve` (with the replaced version's number).

**Rules:** BR-CLI-020, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** none: V270 saves the matrix with its author and no approval (L28866-28871, L29194); R-36 adds another person's approval. Parity table "V270 (`PlanillaBBA`, track T-AR slice A1)" in `UseCase-CLI.md`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar" and confirms (the confirmation names the version it replaces and says the sales already issued keep theirs) |
| 2 | Web | Sends `POST /api/v1/store-credit-matrices/{id}/approve` with `If-Match` |
| 3 | System | Locks the version `FOR NO KEY UPDATE` where the id and the version match, then its round (ADR-0017, "Lock order"), then the company's matrix lock and the version in force; checks it is `EN_APROBACION` |
| 4 | System | In one transaction: `Approvals.approve` (the engine refuses the submitter, BR-APR-002); sets the version in force `REEMPLAZADA`, then this one `APROBADA`; inserts the `audit_event` |
| 5 | System | Answers `200` with the version and its new `ETag` |
| 6 | Web | Shows "Se aprobó la matriz: es la vigente." |

#### Error Flows

**E1: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-CLI-020): the caller submitted the round: `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes, the administrator included. The web shows the actions disabled for the submitter with the reason (UC-CLI-031). Without `store_credit_matrix.approve`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not in approval** (at Step 3) `CLI_MATRIX_STATUS_INVALID` (BR-CLI-020): `409` with `params.status`.

**E3: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The first version, and a replacement** (at Step 4): with no version in force, the version becomes `APROBADA` and there is nothing to replace; the sales issued from then on stamp it (BR-SAL-046). With one in force, that one is `REEMPLAZADA` with `superseded_at` in the same transaction; its plans keep their stamp.

**A2: The database ties the status to the round** [api]: `store_credit_matrix_guard` lets `APROBADA` follow only an `APPROVED` round of the version, `BORRADOR` from `EN_APROBACION` only a `REJECTED` one, and `REEMPLAZADA` only when a newer version is `APROBADA` at commit (TC-CLI-030-06). The tie is one way, as a supplier payment's (ADR-0017, amendment 3): nothing of `partners` sits on `approval_round`, so a round closed by direct SQL leaves its version `EN_APROBACION` until a writer of the version acts.

#### API Endpoint

`POST /api/v1/store-credit-matrices/{id}/approve`: synchronous, no body. **`If-Match` required**; no `Idempotency-Key` (guarded by the version: a second call finds it `APROBADA` and answers `409`). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `APR_SEGREGATION_OF_DUTIES` (422), `CLI_MATRIX_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-030-01 | Another user approves on screen | A version in approval submitted by `admin@`, who holds both `store_credit_matrix.prepare` and `store_credit_matrix.approve` (prepared by the spec through the API; `comercial@` holds no `.approve` and sees no button) | As `admin@`: "Aprobar" and "Rechazar" disabled with the reason; as `finanzas@` (`store_credit_matrix.approve`): "Aprobar", confirms | The version shows "Aprobada" and "Vigente" and its round `APPROVED` | An approved version is never deleted, so it stays in force on the spec's stack, whose `sales.payroll-deductions.spec.ts` is the only spec that reads it | e2e |
| TC-CLI-030-02 | Segregation (BR-APR-002) | A version submitted by U, who also holds `store_credit_matrix.approve`; ADMIN U | Approve as U | `422 APR_SEGREGATION_OF_DUTIES` `step` `APPROVE`, `role` `SUBMITTER` | The version stays `EN_APROBACION` | api |
| TC-CLI-030-03 | The first approval and a replacement | Version 1 in approval; then version 2 copying it | Approve 1 as A; create, change, submit 2; approve 2 as A | 1 `APROBADA`; then 1 `REEMPLAZADA` with `supersededAt`, 2 `APROBADA` | The round `APPROVED` with `stepCount` 1; `audit_event` `store_credit_matrix.approve` naming the replaced number; UC-CLI-026's `inForce` 2; a sale issued before keeps version 1 (UC-SAL-003 A20) | api |
| TC-CLI-030-04 | Refusals | A draft; a discarded version; an approved one | Approve each | `409 CLI_MATRIX_STATUS_INVALID` with `status` ×3 | | api |
| TC-CLI-030-05 | Concurrency, permission and tenant | | A stale `If-Match`; none; a user without `store_credit_matrix.approve`; another company's id | `412`; `428`; `403`; `404` | | api |
| TC-CLI-030-06 | The status tied to the round, and the engine's `STORE_CREDIT_MATRIX` breaks, as the owner role (ADR-0017, amendment 21) | Versions in each state with their rounds | As `bba_owner`: a `STORE_CREDIT_MATRIX` round with `step_count` 2; a `VALIDATE` step on one; a `WITHDRAW` of one; a version set `EN_APROBACION` naming no round, a round not `OPEN`, another version's round, or a round another user submitted; `APROBADA` while its round is `OPEN`; `BORRADOR` from `EN_APROBACION` while the round is not `REJECTED`; `REEMPLAZADA` with no newer version `APROBADA` at commit | Each refused | Every transition UC-CLI-029, UC-CLI-030 and UC-CLI-033 make passes | api |

---
