### UC-PRL-024: Discard a draft run

**Goal:** Human resources drop a draft run, so the period may be prepared again.

**Description:** Slice 20d. While `BORRADOR`, at its version; the run turns `DESCARTADA` (its number kept) and no longer counts as live.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Descartar" |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run `DESCARTADA`; an `audit_event` `payroll_run.discard`.

**Rules:** BR-PRL-030, BR-PRL-059

**Revised by T-PRL-RUN RUN-4 (designed 2026-12-20, not built):** a discard of the draft calls `SalaryAdvances.release(runId, actor)`: the decisions of the run are dropped.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/discard` with `If-Match` |
| 2 | System | Locks the period, then the run; updates it |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a draft** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/discard`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-024-01 | Discarded, prepared again | A draft run | Discard; prepare the period | `200`, `201` | | api |
| TC-PRL-024-02 | A discarded run leaves its entries drafts; a discarded entry is marked and stales the run | A draft run with an entry; a second company's draft with an entry discarded after the computation | Discard the run and prepare again; discard the entry, then submit; recompute | The next run pays the bonus once (10 000); `409` `PRL_RUN_ENTRIES_CHANGED`; `200` | The first entry stays `BORRADOR` with no run; the discarded one is `DESCARTADA` (marked, not deleted) and the recomputed run has no bonus line | api |

---
