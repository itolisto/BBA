### UC-PRL-106: List movements

**Goal:** Human resources and Gerencia see the company's personnel movements: the drafts, the registered ones, those authorised with a run, and the withdrawn.

**Description:** V338 HR-1 stage 1 (BR-PRL-071). A page of movements, each as UC-PRL-107 answers it without `values` and `revisions`. Filters: `periodId`, `frequency` (`QUINCENAL`, `MENSUAL`, `MENSUAL_ANTICIPO`), `kind` (several of `ALTA`, `BAJA`, `SUSPENSION`), `status` (several of `BORRADOR`, `REGISTRADA`, `AUTORIZADA`, `RETIRADA`, `DESCARTADA`) and `employeeId` (the labour file's id). Sort `createdAt`, `number` or `effectiveFrom`, `-` for descending; default `-createdAt`, then `id`. Offset pagination (`page`, `size`), with the total.

| Field | Value |
|---|---|
| Primary Actor | Human resources, Gerencia, a reader (`payroll.read`) |
| Trigger | "Altas", "Bajas" and "Suspensiones del IGSS" (web stage 5), the fortnight's control (HR-2) |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** None (a read).

**Entities:** `payroll_personnel_movement`, with the file's code.

**Rules:** BR-PRL-071

**Prototype:** V338's lists of the fortnight's hires, terminations and suspensions (ASTRA338 L37257-37440).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 1); the authorisation with the run (UC-PRL-022) and the finality of an authorised movement in stage 3; web built 2026-12-20 (stage 5): the list of each screen by fortnight and frequency (`?periodo=&frecuencia=`), the drafts first (a second query with no period), the employee's name read from his file (the list item carries only the code); a user without `payroll.employee` sees no action; e2e TC-PRL-106-11. `com.bbacore.payroll.prl.hr`: `MovementController`, `MovementService`; `MovementApiTest` TC-PRL-106-01 to -04. Stage 2: the `SUSPENSION` kind shows `effectiveTo`, `salaryAdjustment` and `proof` (name, mime, size; never the key); `SuspensionApiTest` TC-PRL-106-10.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/movements` with the filters, `page`, `size` and `sort` |
| 2 | System | Checks `payroll.read`; parses the parameters; reads the page under the company's tenant |
| 3 | System | `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A parameter that does not parse** (at Step 2) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a kind, status or frequency outside its values, a `periodId` or `employeeId` that is not a UUID, an unknown parameter or sort field |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/payroll/movements`: synchronous, paged as `API_CONVENTIONS.md` section 4 (offset). Filter whitelist: `periodId`, `frequency`, `kind`, `status`, `employeeId`. Sortable: `createdAt`, `number`, `effectiveFrom`; default `-createdAt` (then `id`).

**Counts:** `COUNT` (justified: a company's movements are a few hundred a year).

```json
{ "items": [ { "id": "0193…", "number": "MOV-2026-000001", "kind": "ALTA", "status": "REGISTRADA", "periodId": "0193…", "frequency": "QUINCENAL",
               "employeeId": "0193…", "employeeCode": "EXP-2026-000001", "effectiveFrom": "2026-12-16", "effectiveTo": null, "reference": null,
               "reason": null, "employerIgssNumber": "12345678", "salaryAdjustment": null, "proof": null, "revision": 1, "runId": null,
               "recordedBy": "0193…", "recordedAt": "2026-12-19T15:00:00Z", "authorisedBy": null, "authorisedAt": null,
               "withdrawnBy": null, "withdrawnAt": null, "withdrawReason": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-106-01 | Default order and page | Five movements, two created at the same instant | `GET` with no parameters; `size=2`, then the next page | `200` | Newest first, the tie by id; the pages repeat and skip nothing; `total` 5; a draft has `employeeId`, `periodId` and `effectiveFrom` null where it holds none | api |
| TC-PRL-106-02 | Filters | An Alta, a Baja and a suspension in two periods and three statuses, of two employees | `periodId`; `frequency`; `kind=ALTA,BAJA`; `status=REGISTRADA,BORRADOR`; `employeeId`; the combination of two; `sort=number`; `sort=-effectiveFrom` | `200` each | Only the matching rows, the totals matching; the sorts ordered with `id` as the last key | api |
| TC-PRL-106-03 | An invalid sort or filter | None | `sort=version`; `kind=HIRE`; `status=` unknown; `employeeId=x`; `periodId=x`; an unknown parameter | `400` each | `SORT_FIELD_INVALID`; `QUERY_PARAM_INVALID` | api |
| TC-PRL-106-04 | Permission and tenant isolation | A movement of company B; a user with no payroll permission | `GET` as a reader of company A; `GET` as the user without permission | `200`; `403` | Only company A's rows; `params.permission` `payroll.read` | api |
| TC-PRL-106-10 | The suspension in the list | A suspension and a Baja | `GET ?kind=SUSPENSION` as a reader; as a user with no payroll permission | `200`; `403` | one row with `effectiveTo` and `proof` (name, mime, size); no key anywhere | api |
| TC-PRL-106-11 | A reader sees no action | A registered Baja; a user with `payroll.read` and no `payroll.employee` | Open "Bajas" as the reader, then as the recorder | The page | The reader sees the row and the note "read only", no "Registrar baja", "Corregir" nor "Retirar"; the recorder has them | e2e |
