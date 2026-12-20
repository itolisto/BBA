### UC-PRL-059: Return a staff document for correction, with a note

**Goal:** A second person turns a staff document down, with the reason, so the run does not read its days.

**Description:** T-PRL P3 (N-40; built 2026-12-15). At the document's version, while `PENDIENTE`, by a holder of `payroll_change.approve` who is not the person who recorded it (payroll's own check, BR-PRL-047, proved by the database). The body carries the `reason` (1 to 200 characters, one line). The document turns `RECHAZADO` with `reject_reason`, `resolved_by` and `resolved_at`. A rejection is allowed whatever the period's state: it is the way out of a pending document whose period is `VALIDADO` (UC-PRL-058, E5), and the run stops being refused for it (UC-PRL-021, E5). A rejected document is not edited: a corrected one is recorded again (UC-PRL-056).

**Revision, V338 HR-3 stage B (2026-12-19; BR-PRL-047, BR-PRL-078, BR-PRL-079; V338:Q6, ASTRA338 L38589):** the action becomes "Devolver": the document turns `DEVUELTA` (not `RECHAZADO`; the endpoint and the `reason` field keep their names) with the note, the resolver and the time, and its recorder corrects it and sends it again with UC-PRL-123 (one revision more, the previous kept). The note is up to 300 characters and must say why (E6, BR-PRL-079). A returned document is not read by the run (UC-PRL-017) and does not block a submission (UC-PRL-021 E5: only a `PENDIENTE` document does), but it counts as live for the overlap of an absence kind (UC-PRL-056). The way out of a pending document whose period is `VALIDADO` stays: returning it is allowed whatever the period's state. "A rejected document is not edited: a corrected one is recorded again" no longer holds for new documents; the rows already `RECHAZADO` stay so.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or administrator (`payroll_change.approve`) |
| Trigger | "Rechazar" on a pending document |

**Preconditions:** Permission `payroll_change.approve`; the caller did not record the document.

**Postconditions (Success):** The document `DEVUELTA` with its note; an `audit_event` `payroll_staff_document.return` with the note.

**Rules:** BR-PRL-047, BR-PRL-078, BR-PRL-079

**Prototype:** V270's rejection of a staff document (N-40).

**Implementation Status:** Revised, backend implemented 2026-12-19 (V338 HR-3 stage B: "Devolver" with a checked note; web built 2026-12-19 (V338 HR-3 stage C)): `StaffDocumentService.reject` (now returns); `PayChangeApiTest` TC-PRL-059-01 to -04 (expectations updated: `DEVUELTA`), -06, -07. As built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: `changes/change-actions.ts`; e2e TC-PRL-059-05). `StaffDocumentService.reject`; `PayChangeApiTest` TC-PRL-059-01, -02, -04; TC-PRL-059-03 is read in `PayrollConceptsRunApiTest` (TC-PRL-021-04: the run of a validated period is refused for a pending document and no longer once it is rejected). Web: "Devolver" in place of "Rechazar" (SUSPENSION no longer offered in the dialog, BR-PRL-047).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/staff-documents/{id}/reject` with `If-Match` and `{reason}` |
| 2 | System | Locks the document; compares the version; checks it `PENDIENTE` |
| 3 | System | Refuses the recorder |
| 4 | System | Marks the document `RECHAZADO` with the reason; writes the audit event |
| 5 | System | `200` with the document and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: Invalid body** (at Step 1) `VALIDATION_FAILED` (BR-PRL-047)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or over 300 characters, or a field the endpoint does not take: `400` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`) |

**E3: Not pending** (at Step 2) `PRL_DOCUMENT_STATUS_INVALID` (BR-PRL-047)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The document is not `PENDIENTE` (`APROBADO`, `DEVUELTA` or `RECHAZADO`): `409`, `params.status` |

**E4: The recorder rejects** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-PRL-047)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `REJECT`, `params.role` `SUBMITTER`, an administrator included. The database proves it too |

**E5: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428` |

**E6: A note that says nothing** (at Step 1) `PRL_DECISION_NOTE_INVALID` (BR-PRL-079)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` shorter than 3 characters once trimmed, or one of the stock phrases of BR-PRL-079: `422` |

#### API Endpoint

`POST /api/v1/payroll/staff-documents/{id}/reject`: synchronous. **`If-Match` required**; `Idempotency-Key` not used (a second call finds the document `RECHAZADO` and answers E3).

```json
{ "reason": "El acta no corresponde al empleado" }
```

The answer is UC-PRL-056's shape with `status` `DEVUELTA`, `rejectReason` (the note), `resolvedBy` and `resolvedAt`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_DOCUMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_DECISION_NOTE_INVALID` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-059-01 | Returned with a note | A pending document; another holder of `payroll_change.approve` | Return with a note | `200` | `DEVUELTA` with `rejectReason`; the run reads none of its days; `audit_event` `payroll_staff_document.return` | api |
| TC-PRL-059-02 | The recorder, no reason, not pending | The recorder (an administrator among them); an empty reason; a decided document | Reject each | `422`, `400`, `409` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`; `REQUIRED` on `reason`; `PRL_DOCUMENT_STATUS_INVALID` | api |
| TC-PRL-059-03 | A way out of a validated period | A pending document overlapping a `VALIDADO` period | Reject | `200` | The run of that period is no longer refused for it (UC-PRL-021) | api |
| TC-PRL-059-04 | Stale, no permission, another tenant | A stale version; a holder of `payroll.employee` only; a document of company B | Reject each | `412`, `403`, `404` | `params.permission` `payroll_change.approve` | api |
| TC-PRL-059-05 | On screen | A finance manager; a pending document | "Rechazar", a reason | The document "Rechazado" with the reason | | e2e |
| TC-PRL-059-06 | A note that says nothing | A pending document | A reason of 2 characters; "No procede."; "n/a"; a real reason | `422` ×3, `200` | `PRL_DECISION_NOTE_INVALID`; only the last is applied | api |
| TC-PRL-059-07 | A returned absence still counts for the overlap | A returned `AUSENCIA_SIN_GOCE` | Record another absence over its dates | `400` | `NOT_UNIQUE` on `dateFrom`; the returned document is not read by the run and does not block a submission | api |

---
