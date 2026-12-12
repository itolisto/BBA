### UC-PRL-022: Approve a run, which posts its entry PL

**Goal:** Gerencia approves a submitted run; its entry posts.

**Description:** Slice 20d (20f adds the store deductions). At the run's version, while `EN_APROBACION`, by a holder of `payroll.approve` who is neither its preparer (the engine, BR-APR-002) nor the period's validator (the subject's bar, `Approvals.segregationOfDuties`). In one transaction: the run locked, the engine's step, from 20f `StoreCreditDeductions.apply` (a changed amount refuses with `PRL_DEDUCTION_CHANGED`), `Postings.post` of the entry PL (origin `PAYROLL`, document `PAYROLL_RUN`, dated on the period's end, BR-JRN-018; BR-PRL-031's lines; a role with no account refuses with the ledger's code), the run `APROBADA`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Aprobar" on a submitted run |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The run `APROBADA` with its entry; the round closed; an `audit_event` `payroll_run.approve`.

**Rules:** BR-PRL-030, BR-PRL-031, BR-PRL-034, BR-APR-001, BR-COA-007, BR-JRN-016, BR-NUM-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/approve` with `If-Match` |
| 2 | System | Locks the period, then the run; the engine's step; the bars |
| 3 | System | Posts the entry; updates the run; writes the audit event |
| 4 | System | `200` with the run and its entry's number |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not submitted** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: The preparer approves** (at Step 2) `APR_SEGREGATION_OF_DUTIES` (BR-APR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E4: The validator approves** (at Step 2) `PRL_APPROVER_IS_VALIDATOR` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E5: A role without account, a closed period** (at Step 3) `PRL_SYSTEM_ACCOUNT_MISSING` (BR-COA-007) and the ledger's codes

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A role the entry posts to names no account: `422`, `params.role`; else as `Postings.post` answers; nothing written. The preview (UC-PRL-019) shows the roles with no account |

**E7: Too many lines** (at Step 3, and at the submission, UC-PRL-021) `PRL_ENTRY_TOO_LARGE` (BR-PRL-031, BR-JRN-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry PL, one line per role, branch, cost centre, business line and project, would hold more than 500 lines: `422`, `params.lines`, `params.maximum`; nothing is written and the run stays `EN_APROBACION`. Taken under the standing decision of 2026-12-11; a run over some 60 to 85 projects hits it, to be settled with the accountant (split the entry, or post the project split apart) |

**E6: A deduction changed** (at Step 3) `PRL_DEDUCTION_CHANGED` (BR-PRL-034)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.employees` (from 20f) |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_APPROVER_IS_VALIDATOR` (403), `PRL_SYSTEM_ACCOUNT_MISSING` (422), `PRL_ENTRY_TOO_LARGE` (422), `PRL_DEDUCTION_CHANGED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-022-01 | Approved and posted | A submitted run; a third person | Approve | `200` | `APROBADA`; one PL entry that balances, its lines by role and project | api |
| TC-PRL-022-02 | The three people | The preparer; the validator | Approve each | `403` twice | | api |
| TC-PRL-022-03 | On screen | Gerencia | "Aprobar" | "Aprobada" with the entry | | e2e |
| TC-PRL-022-04 | The database refuses | The owner role breaks each guard: a status not allowed, a stamp copied wrongly, a voider who prepared the run, an entry that is not the run's own PL | Write each | Refused, with the guard's own text | | api |
| TC-PRL-022-05 | An entry over the cap | A run over so many projects that its entry would hold more than 500 lines | Approve | `422` `PRL_ENTRY_TOO_LARGE` with the count; the run stays `EN_APROBACION` | The unit test builds the entry and shows the cap is passed; the answer is the service's one check | api |

---
