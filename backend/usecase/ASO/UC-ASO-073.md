### UC-ASO-073: The exceptions queue, pending first

**Goal:** Show the association's exceptions with the ones waiting for a decision first.

**Description:** Offset paging with a total. Filters `status` (repeatable: `PENDIENTE`, `AUTORIZADA`, `RECHAZADA`, `REVOCADA`), `loanId`, `dueFrom` and `dueTo` (`YYYY-MM-DD`, on the instalment's due date). Default sort: **status rank** (`PENDIENTE`, `AUTORIZADA`, `RECHAZADA`, `REVOCADA`), then the due date ascending, then the number, then the id; sortable by `status` (by that rank), `dueOn`, `number`, `amount`, `loanNumber`, `memberName` and `createdAt`. Each row is `ExceptionResponse`: `id`, `number`, `loanId`, `loanNumber`, `memberName`, `instalment`, `dueOn`, `planned`, `amount`, `reason`, `reference`, `status`, `route` (`GERENCIA` or `JUNTA`, computed from the loan's amount and the limit now in force while `PENDIENTE`, else null), `decidedBy`, `decidedAt`, `decidedWith`, `decisionReference`, `revokedBy`, `revokedAt`, `revokeReason`, `createdAt`, `createdBy`, `version`. The permission is `association_loan.read` (the T-ASOC list's choice: whoever reads the book sees its exceptions); the actions are decided by UC-ASO-072 and UC-ASO-077.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_loan.read` |
| Trigger | Opening the exceptions panel |

**Preconditions:** Permission `association_loan.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-028

**Prototype:** V338's association layer (`ASOC338` L42291-42341, the exception to an instalment and its decision by role; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (a second person decides, the route is the credit's).

**Counts:** COUNT (justified: filtered by status and due date on `association_instalment_exception` through its tenant-first queue index; a company has a few hundred exceptions a year; `page.total`).

**Implementation Status:** Backend built (S5 stage A, 2026-12-20): controller, service, api tests `TC-ASO-073-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/exceptions?status=&loanId=&dueFrom=&dueTo=&page=&size=&sort=` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the query |
| 3 | System | Reads the page ordered, with the loans' numbers and the members' names, and the total |
| 4 | System | Answers `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid query** (at Step 2) `SORT_FIELD_INVALID, QUERY_PARAM_INVALID, PAGE_SIZE_INVALID` (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: an unknown sort field (`params.field`), an unknown `status`, a `loanId` that is no UUID, a malformed date or an unknown parameter (`params.param`), a size over 200 |

#### Alternative Flows

**A1: Nothing pending** (at Step 3) (BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with the decided exceptions, or none |


#### API Endpoint

`GET /api/v1/association/exceptions?status=&loanId=&dueFrom=&dueTo=&page=&size=&sort=`: offset pagination (`page`, `size` up to 200, 50 by default); filter whitelist `status` (repeatable), `loanId`, `dueFrom`, `dueTo`; sort whitelist `status`, `dueOn`, `number`, `amount`, `loanNumber`, `memberName`, `createdAt`, default `status,dueOn,number`, then the exception's id. No `Idempotency-Key`, no `If-Match`.

**Sample Response** `200`

```json
{ "items": [ { "id": "0193d0a0-6e00-7a10-8c01-000000000901", "number": "EX-2026-000001", "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012",
    "memberName": "Asociado de prueba 001", "instalment": 5, "dueOn": "2027-01-30", "planned": 450000, "amount": 100000, "reason": "EMERGENCIA_FAMILIAR",
    "reference": "SOL-2026-0031", "status": "PENDIENTE", "route": "GERENCIA", "decidedBy": null, "decidedAt": null, "decidedWith": null, "decisionReference": null,
    "revokedBy": null, "revokedAt": null, "revokeReason": null, "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 } ], "page": { "number": 1, "size": 50, "total": 1, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `SORT_FIELD_INVALID` (400), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-073-01 | Pending first | Exceptions: one `AUTORIZADA` due 2027-01-30, one `PENDIENTE` due 2027-02-28, one `PENDIENTE` due 2027-01-30, one `REVOCADA` | `GET` | `200` | The two pending first (by due date), then the authorised, then the revoked; `route` set only on the pending; `page.total` 4 | api |
| TC-ASO-073-02 | Filters | The four exceptions on two loans | `?status=PENDIENTE`; `?loanId=A`; `?dueFrom=2027-02-01`; all three | `200` | Only matching exceptions; repeated `status` values are OR; the filters AND | api |
| TC-ASO-073-03 | Sort, ties, invalid values | Two exceptions with the same due date | `?sort=-amount`; `?sort=name`; `?status=OTRO`; `?loanId=x`; `?dueFrom=2027-13-01`; `?foo=1`; `?size=201`; `?page=2&size=2` | `200`; `400`; `400`; `400`; `400`; `400`; `400`; `200` | Ties break by id; `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID`; `hasNext` true on page 1 of 2 | api |
| TC-ASO-073-04 | Permission, gate and tenant | Two companies; a user without `association_loan.read`; a company without settings | `GET` as each | `403`; `409`; no foreign rows | `AUTH_FORBIDDEN` with `params.permission` `association_loan.read`; `ASO_NOT_ENABLED`; another company's exceptions absent | api |
| TC-ASO-073-10 | The database isolates the collections by company and grants the application only its columns | Two companies; the application role | Read and write the lots, returns, payments, exceptions and revisions from the other company; the privileges of the application role on each column | Refused | No row seen; an insert for the other company refused by the policy; no privilege on `entry_id`, on a lot's frozen columns, nor `DELETE` and `TRUNCATE`; `UPDATE` only on the columns each use case changes (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-073-20 | The queue on screen | Exceptions in several states | Open the exceptions panel | Screen | Pending first; each filter narrows the list; the actions its state and the user's route allow (`aso.payments.spec.ts`) | e2e |

---
