### UC-PRL-052: List pay changes

**Goal:** The approvers and human resources see the pay changes waiting for a decision, and the history of those decided.

**Description:** T-PRL P3 (N-37; built 2026-12-15). Every pay change of the company with its employee, kind, amount, effective date, status and the people and times of its proposal and decision. The approvers' tray "Autorizaciones" (`payroll-approvals`) reads it with `status=PENDIENTE`; the file's tab "Cambios de pago" reads it with `employeeId`. A change proposed by the caller is listed but shown with the reason it cannot be decided (the web's `barredReason`, BR-APR-002). Salaries are sensitive: the list is `payroll.read`'s (BR-PRL-019).

**Revision, V338 HR-3 stage B (2026-12-19; BR-PRL-042, BR-PRL-078):** the `status` filter takes the new statuses `BORRADOR`, `DEVUELTA` and `DESCARTADA` (`RECHAZADO` stays and is shown "No autorizada"); each item also carries `revision`, `decisionNote` (the approver's comment) and a `roundId` that is null while the change is a draft or discarded. The list does not hide drafts: it is `payroll.read`'s, as before; the file's tab and the approvers' tray ask for the statuses they need.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Autorizaciones" or a file's tab "Cambios de pago" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-042, BR-PRL-078

**Prototype:** V270's pending pay changes (L33672); ours adds the value each replaces.

**Implementation Status:** Revised, backend implemented 2026-12-19 (V338 HR-3 stage B: the new statuses and revisions; web built 2026-12-19 (V338 HR-3 stage C)): `PayChangeApiTest` TC-PRL-052-04. As built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: the tab "Cambios de pago" and the tray "Cambios de pago por aprobar" of "Autorizaciones"). `PayChangeController.list`; `PayChangeApiTest` TC-PRL-052-01, -02, -03. The range filters are `effectiveFromFrom` and `effectiveFromTo`. Web: the history with the new statuses and the page `/nomina/cambios`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/pay-changes` with the filters |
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

`GET /api/v1/payroll/pay-changes`: synchronous; offset paging; filters `status` (`PENDIENTE`, `APROBADO`, `RECHAZADO`), `kind`, `employeeId`, `effectiveFrom` (a range); default sort `createdAt` descending then `id`; sortable `createdAt`, `effectiveFrom`, `resolvedAt`, `employeeCode`.

```json
{ "items": [ { "id": "0193…", "employee": { "id": "0193…", "code": "G-0101" }, "kind": "COMISION", "amount": 150000,
               "effectiveFrom": "2027-02-01", "status": "PENDIENTE", "proposedBy": "0193…", "proposedAt": "2027-01-20T15:00:00Z",
               "previousAmount": 100000, "version": 1 } ], "hasNext": false }
```

`previousAmount` is the value in force on the effective date (the salary, the concept or the fee; null for a first concept, a loan or an opt-in). The full change is UC-PRL-051's shape.

**Counts:** `COUNT` (a few hundred changes a year).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-052-01 | Default order, filters | A pending commission, an approved raise and a rejected loan on two files | Default; `status=PENDIENTE`; `employeeId`; `kind=SUELDO` | `200` | Newest first with a tie broken by `id`; each filter narrows; `previousAmount` the salary in force for the raise | api |
| TC-PRL-052-02 | Invalid sort and filter | none | `sort=foo`; `status=OTRO` | `400`, `400` | `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID` | api |
| TC-PRL-052-03 | No permission, another tenant | A user with `payroll.validate` alone; a change of company B | GET each | `403`; the list holds none of B's | `params.permission` `payroll.read` | api |
| TC-PRL-052-04 | The new statuses | A draft, a returned, a discarded, a pending, a closed and an approved change | `status=BORRADOR`, `DEVUELTA`, `DESCARTADA`; `status=OTRO` | `200` ×3, `400` | Each filter returns its own; the items carry `revision`, `decisionNote`, `rejectReason` (the note of a return or a close), `roundId` null for the draft and the discarded one; `QUERY_PARAM_INVALID` | api |

---
