### UC-PRL-025: Void an approved, unpaid run

**Goal:** Gerencia undoes an approved run before it is paid.

**Description:** Slice 20d. While `APROBADA` and unpaid, by a holder of `payroll.void` other than its preparer (BR-APR-007), with a reason: `Postings.voidFor` reverses its entry (BR-JRN-019), and from 20f its store deductions are released. The run turns `ANULADA`; the period may be prepared again.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The run `ANULADA`; its entry reversed; an `audit_event` `payroll_run.void` (WARNING).

**Rules:** BR-PRL-032

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Locks the period, then the run; checks; reverses the entry; updates the run |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The preparer voids** (at Step 2) `JRN_VOID_BY_AUTHOR` (BR-PRL-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E3: Paid, not approved** (at Step 2) `PRL_RUN_PAID`, `PRL_RUN_STATUS_INVALID` (BR-PRL-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E4: A first half with a second half after it** (at Step 2) `PRL_BENEFIT_HALF_IN_USE` (BR-PRL-036, slice 20h)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `FIRST_HALF` aguinaldo run is not voided while a live second half of its year pays one of its employees. `409`, `params.run` (the second half's id). The database proves it too (`payroll_run_benefit_agrees`) |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/void`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (403), `PRL_RUN_PAID` (409), `PRL_RUN_STATUS_INVALID` (409), `PRL_BENEFIT_HALF_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-025-01 | Voided | An approved run | Void by another person | `200` | The entry reversed | api |
| TC-PRL-025-02 | Refused | The preparer; a paid run (the paid half is slice 20e's, once a run can be paid) | Void each | `403`, `409` | | api |

---
