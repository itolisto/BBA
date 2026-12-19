### UC-PRL-057: List staff documents

**Goal:** The approvers and human resources see the staff documents waiting for a decision, and the history of those decided.

**Description:** T-PRL P3 (N-40; built 2026-12-15). Every staff document of the company with its employee, kind, dates, days, reference, status and the people and times of its recording and decision. "Autorizaciones" (`payroll-approvals`) reads it with `status=PENDIENTE`; the file's tab "Documentos" reads it with `employeeId`; the run's page uses it to show the documents behind an employee's absence days. A document recorded by the caller is listed with the reason it cannot be decided (BR-PRL-047). The list is `payroll.read`'s (BR-PRL-019).

**Revision, V338 HR-3 stage B (2026-12-19; BR-PRL-047, BR-PRL-078):** the `status` filter takes `DEVUELTA` (a document returned for correction, UC-PRL-059); each item also carries `revision` and `salaryAdjustment` (cents, only for an `AUSENCIA_SIN_GOCE` that has one, HR-1's rule). A returned document shows its `rejectReason` (the note of the return) until it is corrected and sent again (UC-PRL-123).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Autorizaciones" or a file's tab "Documentos" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-047, BR-PRL-078

**Prototype:** V270's staff documents (N-40).

**Implementation Status:** Revised, backend implemented 2026-12-19 (V338 HR-3 stage B: the new status and revision; web built 2026-12-19 (V338 HR-3 stage C)): `PayChangeApiTest` TC-PRL-057-04. As built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: `changes/documents-panel.ts` and the tray "Documentos por aprobar"). `StaffDocumentController.list`; `PayChangeApiTest` TC-PRL-057-01, -02, -03. Web: the statuses `PENDIENTE`, `DEVUELTA`, `APROBADO` of a document and "Corregir".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/staff-documents` with the filters |
| 2 | System | Reads the page in the order asked |
| 3 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A bad filter or sort** (at Step 1) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A status, kind or id that is not one, a date that is not ISO (`QUERY_PARAM_INVALID`), a field outside the whitelist (`SORT_FIELD_INVALID`): `400` |

#### API Endpoint

`GET /api/v1/payroll/staff-documents`: synchronous; offset paging; filters `status` (`PENDIENTE`, `APROBADO`, `RECHAZADO`), `kind`, `employeeId`, `from` and `to` (the documents that overlap that range); default sort `dateFrom` descending then `id`; sortable `dateFrom`, `createdAt`, `resolvedAt`, `employeeCode`.

```json
{ "items": [ { "id": "0193…", "employee": { "id": "0193…", "code": "G-0101" }, "kind": "SUSPENSION", "dateFrom": "2027-02-08",
               "dateTo": "2027-02-10", "days": 3000, "reference": "Acta de suspensión 12-2027", "status": "PENDIENTE",
               "recordedBy": "0193…", "recordedAt": "2027-02-11T15:00:00Z", "version": 1 } ], "hasNext": false }
```

**Counts:** `COUNT` (a few hundred documents a year).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-057-01 | Default order, filters | A pending suspension, an approved contract and a rejected leave on two files | Default; `status=PENDIENTE`; `employeeId`; `from`/`to` over one of them | `200` | Latest `dateFrom` first with a tie broken by `id`; each filter narrows | api |
| TC-PRL-057-02 | Invalid sort and filter | none | `sort=foo`; `kind=OTRO` | `400`, `400` | `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID` | api |
| TC-PRL-057-03 | No permission, another tenant | A user with `payroll.validate` alone; a document of company B | GET each | `403`; the list holds none of B's | `params.permission` `payroll.read` | api |
| TC-PRL-057-04 | A returned document | A pending, a returned and an approved document | `status=DEVUELTA`; `status=BORRADOR` | `200`, `400` | The returned one only, with `revision`, `rejectReason`, `salaryAdjustment` null; `QUERY_PARAM_INVALID` (a document has no draft) | api |

---
