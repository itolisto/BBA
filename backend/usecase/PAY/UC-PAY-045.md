### UC-PAY-045: Reject an expense report

**Goal:** A report that does not proceed is closed with a reason and the advance is free for another.

**Description:** Slice 14c-2 (BR-PAY-047). The approver rejects; the report is `RECHAZADO`, final, with no entry; the advance stays paid.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" |

**Preconditions:** Permission `expense_report.approve`; not the submitter.

**Postconditions (Success):** The report `RECHAZADO`; one `audit_event` `expense_report.reject`.

**Rules:** BR-PAY-047, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/expense-reports/{id}/reject` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Rejects with a reason |
| 2 | System | Locks the report, checks status and version, rejects the round, sets the status, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND`. **E3** `APR_SEGREGATION_OF_DUTIES`. **E4** `PAY_REPORT_STATUS_INVALID`. **E5** `VALIDATION_FAILED` (reason). **E6** `VERSION_CONFLICT`, `VERSION_REQUIRED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-045-01 | A rejected report frees the advance for a new report | A pending report | Reject, submit again | `200`, `201` | status | api |
| TC-PAY-045-02 | On screen: reject a pending report (slice W1) | A pending report | The finance manager lands on the pending reports and rejects with a reason | `RECHAZADA` | The row in the list, the reason in the banner | e2e |
