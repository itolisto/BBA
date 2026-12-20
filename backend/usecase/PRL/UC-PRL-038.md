### UC-PRL-038: List the finiquito drafts

**Goal:** Human resources and Gerencia see the finiquito drafts of the company, with each one's total.

**Description:** V338 HR-5 stage 1 (BR-PRL-082). A page of drafts, each with the employee's code and name, the file's status, the last day, the cause, the severance decision, when it was saved and its **total recomputed now** (UC-PRL-037's rules: `total`, `subtotal`, `needsReview`; all three null when the draft no longer computes). Filters: `severanceDecision` (several) and `fileStatus` (several: `ACTIVO`, `BAJA`); sort `savedAt`, `employeeCode` or `lastDay`, `-` for descending; default `-savedAt`, then `id`. Offset paging (a company has hundreds of files); `page.total` is a count of the filtered drafts.

| Field | Value |
|---|---|
| Primary Actor | Human resources, Gerencia, a reader (`payroll.read`) |
| Trigger | "Liquidaciones y finiquitos", the list of drafts |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** None (a read).

**Entities:** `payroll_settlement_draft`, with the file's code, hire date and status, the employee's name and the file's `PAGADA` `INDEMNIZACION` applications (one aggregated read for the page).

**Rules:** BR-PRL-082

**Prototype:** None (V338 keeps one draft per employee and opens it from the employee picker, ASTRA338 L39016-39022).

**Implementation Status:** Backend built 2026-12-19 (V338 HR-5 stage 1): `SettlementController.list`, `SettlementService.list`; `SettlementApiTest` TC-PRL-038-01. Web built 2026-12-19 (V338 HR-5 stage 2): the list of saved drafts beside the form (`settlements-page.ts`, 25 a page, newest first, each row opens the employee through `?empleado=`); `e2e/payroll.settlements.spec.ts` (TC-PRL-038-02).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/settlement-drafts` with the filters, `page`, `size` and `sort` |
| 2 | System | Reads the page under the company's tenant, the severance paid of its files in one grouped read, and the employees' names |
| 3 | System | Computes each draft's total (BR-PRL-082) |
| 4 | System | `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A parameter that does not parse** (at Step 1) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a decision or status outside its values, an unknown parameter or sort field, a size above 200 |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/payroll/settlement-drafts`: synchronous, paged as `API_CONVENTIONS.md` section 5.

```json
{ "items": [ { "id": "0193…", "employeeId": "0193…", "employeeCode": "EM-D01", "employeeName": "Empleado Demo 01", "fileStatus": "BAJA",
               "lastDay": "2026-12-15", "cause": "RENUNCIA", "severanceDecision": "NO", "savedAt": "2026-12-19T15:00:00Z",
               "total": 49315, "subtotal": false, "needsReview": false, "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-038-01 | Filters, sort, totals and the permission | Drafts of three files (one `BAJA`, one with `PENDIENTE`, one with paid severance) and one of company B; a user with no payroll permission | GET with `severanceDecision`, `fileStatus`; `sort=employeeCode`; a bad decision; an unknown sort; the user without permission | `200` per filter; `400`, `400`; `403` | Only the company's rows; each `total` equals UC-PRL-037's for that draft; `subtotal` and `needsReview` as there; the default order is newest first; `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`; `params.permission` `payroll.read` | api |
| TC-PRL-038-02 | Screen: the list of drafts | A draft saved from the screen | Open the screen; open the row | The row with the total; the file opens | The row of the file shows its total (and "Revisar" when flagged); its link fills the picker and the form | e2e |
