### UC-PRL-107: See a movement with its revisions

**Goal:** See one movement whole: its values, its status and what each earlier revision said.

**Description:** V338 HR-1 stage 1 (BR-PRL-071, BR-PRL-078). The answer is UC-PRL-106's item with `values` and `revisions`. `values` are: for a draft, the typed values; for an Alta, the values read now from the file, the partner, the salary row and the bonus (the fields of UC-PRL-100's body); for a Baja, `terminationDate`, `reference` and `reason`; for a suspension, `dateFrom`, `dateTo`, `reference`, `salaryAdjustment` and the proof's name, type and size. `revisions` (oldest first): `revision`, the `snapshot` of what that revision held, `recordedBy`, `recordedAt` (no return note: a movement is not returned). The bank account number is whole only for a holder of `employee.update` or `employee.verify` and masked to `****` and its last four characters for any other reader (BR-SUP-023); the same masking holds in the answers of UC-PRL-100, UC-PRL-101 and UC-PRL-104.

| Field | Value |
|---|---|
| Primary Actor | Human resources, Gerencia, a reader (`payroll.read`) |
| Trigger | A movement opened from the list |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** None (a read).

**Entities:** `payroll_personnel_movement`, `payroll_request_revision`, and the file, the partner, the salary and the concept of an Alta.

**Rules:** BR-PRL-071, BR-PRL-078

**Prototype:** V338's movement record (ASTRA338 L37257-37440).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 1); the authorisation with the run (UC-PRL-022) and the finality of an authorised movement in stage 3; web built 2026-12-20 (stage 5): `MovementDetail` with the values, the proof and the earlier revisions (opened from the movement's number). `com.bbacore.payroll.prl.hr`: `MovementController`, `MovementService`; `MovementApiTest` TC-PRL-107-01 to -03. Stage 2: a suspension's `values` are `dateFrom`, `dateTo`, `reference`, `salaryAdjustment`, `proofName`; `SuspensionApiTest` TC-PRL-107-10.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/movements/{id}` |
| 2 | System | Checks `payroll.read`; reads the movement, its values and its revisions; masks the account number the reader may not see |
| 3 | System | `200` with the movement and `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: an id that is not a UUID, not a movement of the company, another tenant's included |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/payroll/movements/{id}`: synchronous; the answer carries `ETag` (the version).

```json
{ "id": "0193…", "number": "MOV-2026-000001", "kind": "ALTA", "status": "REGISTRADA", "revision": 2, "employeeCode": "EXP-2026-000001",
  "values": { "givenNames": "Ana María", "surnames": "López Pérez", "cui": "2345678901234", "monthlySalary": 395000, "extraBonus": 25000,
              "bankName": "Banco Industrial", "bankAccountType": "MONETARIA", "bankAccountNumber": "****5678", "…": "…" },
  "revisions": [ { "revision": 1, "snapshot": { "monthlySalary": 380000, "hireDate": "2026-12-16", "…": "…" },
                   "recordedBy": "0193…", "recordedAt": "2026-12-19T15:00:00Z" } ],
  "version": 2 }
```

(The item's other fields, as UC-PRL-106.)

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-107-01 | A movement with its revisions and values | An Alta corrected once (UC-PRL-104); a Baja; a draft | `GET` each as a holder of `employee.update`; the Alta as a holder of `payroll.read` only | `200` | `revision` 2 with one revision holding the first values (the first salary and hire date); the Alta's values read from the file, the bonus and the partner; the Baja's `terminationDate`, `reference`, `reason`; the draft's typed values; the account number whole for `employee.update` and `****` and its last four characters for the reader (and for a holder of `employee.verify` whole); `ETag` the version | api |
| TC-PRL-107-02 | Not found | A movement of company B | `GET` it; a text id; an unknown id | `404` each | `RESOURCE_NOT_FOUND` | api |
| TC-PRL-107-03 | No permission | A user with no payroll permission | `GET` a movement | `403` | `params.permission` `payroll.read` | api |
| TC-PRL-107-10 | A suspension seen | A `REGISTRADA` suspension | `GET` it as a reader | `200` | `ETag`, `values` (`dateFrom`, `dateTo`, `reference`, `salaryAdjustment`, `proofName`), no revisions | api |
