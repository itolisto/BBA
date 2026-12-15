### UC-PRL-058: Approve a staff document

**Goal:** A second person approves a staff document, and the days of an absence or a suspension reach the run.

**Description:** T-PRL P3 (N-40, R-37; designed 2026-12-14, not built). At the document's version, while `PENDIENTE`, by a holder of `payroll_change.approve` who is not the person who recorded it (payroll's own check, BR-PRL-047: the service refuses with `APR_SEGREGATION_OF_DUTIES`, `role` `SUBMITTER`, and the database proves it; there is no round, ADR-0017 amendment 20). The document is not approved while a period it overlaps is `VALIDADO` (`PRL_PERIOD_STATUS_INVALID`): a validated period is frozen (BR-PRL-023), so the document is rejected, or the period reopened (UC-PRL-016) and validated again. The approval changes no figure by itself: the run reads the approved `AUSENCIA_SIN_GOCE` and `SUSPENSION` days of each period when it computes and adds them to the period's `AUSENCIA_DIAS` (the novelty row is never written), valued at the monthly salary ÷ 30 × days (BR-PRL-005, BR-PRL-047). A run already prepared is recomputed to read them (UC-PRL-020). `CONTRATO` and `PERMISO_CON_GOCE` are approved as records.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or administrator (`payroll_change.approve`) |
| Trigger | "Aprobar" on a pending document |

**Preconditions:** Permission `payroll_change.approve`; the caller did not record the document.

**Postconditions (Success):** The document `APROBADO` with `resolved_by` and `resolved_at`; an `audit_event` `payroll_staff_document.approve` with the kind, the dates and the days.

**Rules:** BR-PRL-047, BR-PRL-023, BR-PRL-005

**Prototype:** V270's approval of a staff document (N-40).

**Implementation Status:** Backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: `changes/change-actions.ts`; e2e TC-PRL-058-06). `StaffDocumentService.approve`; `PayChangeApiTest` TC-PRL-058-01 to -05.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/staff-documents/{id}/approve` with `If-Match` |
| 2 | System | Locks the document; compares the version; checks it `PENDIENTE` |
| 3 | System | Refuses the recorder |
| 4 | System | Reads the periods the span overlaps (`FOR SHARE`); refuses when one is `VALIDADO` |
| 5 | System | Marks the document `APROBADO`; writes the audit event |
| 6 | System | `200` with the document and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428` |

**E3: Not pending** (at Step 2) `PRL_DOCUMENT_STATUS_INVALID` (BR-PRL-047)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The document is `APROBADO` or `RECHAZADO`: `409`, `params.status` |

**E4: The recorder approves** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PRL-047)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `APPROVE`, `params.role` `SUBMITTER`, an administrator included; nothing is written. The database's check proves it too |

**E5: A validated period** (at Step 4) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-047, BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A period the document overlaps is `VALIDADO`: `409`, `params.status` `VALIDADO`; the document stays `PENDIENTE` until it is rejected or the period reopened |

#### API Endpoint

`POST /api/v1/payroll/staff-documents/{id}/approve`: synchronous, no body. **`If-Match` required** (the document's version); `Idempotency-Key` not used (a second call finds the document `APROBADO` and answers E3).

The answer is UC-PRL-056's shape with `status` `APROBADO`, `resolvedBy` and `resolvedAt`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_DOCUMENT_STATUS_INVALID` (409), `PRL_PERIOD_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-058-01 | A suspension approved | A pending suspension of three days in an open period; another holder of `payroll_change.approve` | Approve | `200` | `APROBADO`; `audit_event` `payroll_staff_document.approve`; no `payroll_novelty` row written; the next run of the period holds 3 000 `AUSENCIA_DIAS` for the employee and the deduction is salary ÷ 30 × 3 (UC-PRL-017) | api |
| TC-PRL-058-02 | The recorder | The recorder holds `payroll_change.approve` (an administrator among them) | Approve | `422` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`; the owner role writing `resolved_by` equal to `recorded_by` is refused by the check | api |
| TC-PRL-058-03 | Not pending, stale, no permission, another tenant | An approved document; a stale version; a holder of `payroll.employee` only; a document of company B | Approve each | `409`, `412`, `403`, `404` | `PRL_DOCUMENT_STATUS_INVALID` with `params.status`; `params.permission` `payroll_change.approve` | api |
| TC-PRL-058-04 | A validated period | A suspension overlapping a `VALIDADO` period | Approve; reopen the period; approve | `409`, then `200` | `PRL_PERIOD_STATUS_INVALID` with `params.status`; the document `PENDIENTE` after the first | api |
| TC-PRL-058-05 | A contract and a paid leave | A pending `CONTRATO` and a `PERMISO_CON_GOCE` | Approve each | `200` twice | Records only: the run's absences unchanged | api |
| TC-PRL-058-06 | On screen | A finance manager; a pending document | "Aprobar" in "Autorizaciones" | The document "Aprobado" in the file's tab | | e2e |

---
