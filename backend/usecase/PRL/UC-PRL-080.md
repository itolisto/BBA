### UC-PRL-080: List held cases (the ones to answer or release)

**Goal:** The accountant and Gerencia see the held cases of their company, by stage, to answer or release them.

**Description:** T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6). A `payroll` read, offset-paged. Each row: the case (`id`, `stage`, `note`, `outcome`, `answerNote`, `askNote`, `markedBy`/`markedAt`, `sentAt`, `answeredBy`/`answeredAt`, `releasedBy`/`releasedAt`), the run (`id`, `number`, `kind`, period, status), the employee (`id`, `code`, name) and `finalNet` and the lot (`id`, `number`) once released. A case removed before the approval is not listed. The same cases make the "Por atender" lines `PAYROLL_HELD_CASE` (to answer: stage `CONTABILIDAD`, for `payroll.review`; to release: stage `GERENCIA`, for `payroll.approve`; UC-REP-004). Filters `stage`, `runId`, `employeeId`; default sort `-markedAt`, then `id`; sortable `markedAt`, `stage`, `employeeCode`.

| Field | Value |
|---|---|
| Primary Actor | Accountant, finance manager, any reader (`payroll.read`) |
| Trigger | Opens "Por aprobar" (the approvals page) or the run's cases tab |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-052

**Prototype:** V338 `PayrollGT` L35707-35857 (the cases' list).

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/held-cases?stage=&runId=&sort=` |
| 2 | System | Validates the filters and the sort; reads the company's cases |
| 3 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A bad filter or sort** (at Step 2) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/held-cases`: synchronous; offset paging; filters `stage`, `runId`, `employeeId`; default sort `-markedAt`, then `id`; sortable `markedAt`, `stage`, `employeeCode`. No `ETag` (a list).

**Counts:** `COUNT` (a few cases a month; the index `payroll_held_case_stage_idx (tenant_id, stage, marked_at DESC, id)` serves the filter and the sort).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-080-01 | The list and its filters | Cases in `MARCADA`, `CONTABILIDAD`, `GERENCIA` and `RESUELTA`; one removed | List; `stage=GERENCIA`; `runId` | `200` | All but the removed one; the filters narrow; the lot shown for the released one | api |
| TC-PRL-080-02 | Default order and an invalid sort | Several cases | List; `sort=note` | `200`; `400` | Newest mark first, then id; `SORT_FIELD_INVALID` | api |
| TC-PRL-080-03 | No permission, another company | No `payroll.read`; company B's cases | List each | `403`; `200` | `AUTH_FORBIDDEN`; company A sees none of B's | api |
| TC-PRL-080-04 | On screen | The accountant opens the approvals page | The cases to answer are listed | "Responder" opens the answer dialog | | e2e |

---
