### UC-PRL-124: Gerencia's board: every request waiting for her (pay changes, file changes, staff documents), with what to review

**Goal:** The holder of `payroll_change.approve` sees in one list every payroll request that waits for a decision, each with what she needs to review it, and knows which ones she may not decide.

**Description:** V338 HR-4 (BR-PRL-080; ASTRA338 L38798-38889 `managementBoard`; designed 2026-12-20). `GET /api/v1/payroll/decisions` is a read-only union, in one list, of three kinds of request in `PENDIENTE`: **pay changes** (UC-PRL-052's rows, any kind), **file changes** (UC-PRL-115's rows, any scope) and **staff documents** (UC-PRL-057's rows). A draft (`BORRADOR`), a returned (`DEVUELTA`), a closed (`RECHAZADO`, `NO_AUTORIZADA`) or a decided request is not on it. Benefit openings and applications (UC-PRL-061..063, 067..071) keep their own page (provisional, T-PRL-HR HR-4 "Taken provisionally"). The board has no table: it is three reads.

Each row carries `type`, `id`, `version` (what UC-PRL-125 names to decide it), the employee, what kind it is, who proposed or recorded it and when, and **`review`: the request exactly as its own list returns it** (`PayChangeResponse` of UC-PRL-052, `FileChangeResponse` of UC-PRL-115, `StaffDocumentResponse` of UC-PRL-057), so "what to review" (the value before and after, the date, the support, the days, the adjustment, the proposer's note) has one home and the masking rules are inherited: a bank account number shows whole, for a `PENDIENTE` request, only to a holder of `employee.update`, `employee.verify` or `payroll_change.approve`, and its `before` number is always masked (BR-SUP-023, UC-PRL-116). `own` is true when the caller proposed (pay change, file change) or recorded (staff document) the request; **`decidable` is `!own`**: the proposer's own requests are shown with the flag and are not decidable (BR-APR-002; the server refuses them in UC-PRL-125). `salaryTypedBack` is true for a `PAY_CHANGE` of kind `SUELDO`: the web asks for the salary typed back before it offers "Autorizar" (UC-PRL-053; V338's "Verifiqué el sueldo y el respaldo", L38815, is ours as the typed salary).

| Field | Value |
|---|---|
| Primary Actor | Finance manager, Gerencia (`payroll_change.approve`, profile `FIN_GER`) |
| Trigger | The page "Autorizaciones" (`/nomina/autorizaciones`, `payroll-approvals`), its board of "Solicitudes de personal" |

**Preconditions:** Permission `payroll_change.approve` (alone: the approver reads what she decides; she needs no `payroll.read`).

**Postconditions (Success):** Nothing is written.

**Entities:** None (reads `payroll_pay_change`, `payroll_file_change`, `payroll_staff_document` and the files they name).

**Counts:** `page.total` is allowed: the requests in `PENDIENTE` are few (they wait for a person, and a run is not submitted while one stands), so each of the three counts is a `COUNT(*)` on its table's `status` filter, each must be served by an index led by `tenant_id` that serves `status = 'PENDIENTE'`; the migration builder and the `db-reviewer` check whether the indexes of the three lists (UC-PRL-052, 115, 057) do, and add a partial index on `status = 'PENDIENTE'` where they do not.

**Rules:** BR-PRL-080, BR-PRL-042, BR-PRL-047, BR-PRL-077, BR-APR-002, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend and web built 2026-12-21 and 2026-12-22; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** each board row gives `proposedBy` as `{ id, name }` instead of the bare id (the `review` object of a file change likewise carries `proposer` and `decider`, UC-PRL-116; the `review` of a pay change and of a staff document is not named yet, open: the screen reads their values only, so it shows no person from a `review`); the board shows the name.

**Prototype:** V338 `managementRows` and `managementBoard` (ASTRA338 L38798-38889): one row per request with "Rubro y folio", "Empleado", "Datos para revisar" and the choice; the proposer's own requests read "Pendiente de Gerencia" with no choice.

**Implementation Status:** Backend built 2026-12-20 (V338 HR-4 stage 2): `PayrollDecisionController.list` and `PayrollDecisionBoard.list` (package `payroll.prl.decisions`), tested by `DecisionBoardApiTest` (TC-PRL-124-01..07). Each kind is read through its own service's `list` (every page of `PENDIENTE`), merged, sorted and paged in memory: `page.total` is exact and no index was added by this slice. Web built 2026-12-20 (V338 HR-4 stage 3): `bba-decision-board` (`web/projects/areas/payroll/src/approvals/`) in "Autorizaciones" for a holder of `payroll_change.approve`, with the type and employee filters, the sort and the paging of the API, `decisions-rules.ts` and `decisions-review.ts`; TC-PRL-124-11 and 124-12 in `web/e2e/payroll.decisions.spec.ts`. The board shows who proposed as "Usted" for her own requests and the proposer's name for the others (the name since 2026-12-22, from `proposedBy`; before it "Otra persona"), and the older trays of pay changes and documents stay beside it. UX-6 (BR-AUD-005, built 2026-12-21, adopted by the board 2026-12-22): each board row gives `proposedBy` `{ id, name }` in place of the id (names read once for the page); the `review` object of a file change carries its `proposer` and `decider` (UC-PRL-116), the pay change's and the document's keep their ids; TC-PRL-124-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/decisions` (optional `type`, `employeeId`, `sort`, `page`, `size`) |
| 2 | System | Checks `payroll_change.approve`; parses the list request |
| 3 | System | Reads the `PENDIENTE` requests of the three kinds as one union, sorted and paged; for each, its `review` object as its own list builds it, and the flags |
| 4 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: A bad list request** (at Step 2) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: an unknown parameter; a `type` that is not `PAY_CHANGE`, `FILE_CHANGE` or `STAFF_DOCUMENT`; an `employeeId` that is not a UUID; a sort field outside the whitelist; a size above 200 |

#### API Endpoint

`GET /api/v1/payroll/decisions`: synchronous. **Mode: offset** (`page`, `size`; default 50, at most 200). **Default sort** `proposedAt` ascending (oldest first), then `type`, then `id`. **Sortable:** `proposedAt`, `type`, `employeeCode` (the last key is always `id`). **Filters:** `type` (repeatable, OR) and `employeeId`. No `If-Match`, no `Idempotency-Key`.

**Sample response (synthetic):**

```json
{
  "items": [
    { "type": "PAY_CHANGE", "id": "0192e5a0-0000-7000-8000-0000000000d1", "version": 1, "number": null,
      "employeeId": "0192e5a0-0000-7000-8000-0000000000c1", "employeeCode": "EM-D01", "kind": "SUELDO",
      "proposedBy": "0192e5a0-0000-7000-8000-0000000000a2", "proposedAt": "2026-12-15T14:00:00Z",
      "own": false, "decidable": true, "salaryTypedBack": true,
      "review": { "kind": "SUELDO", "amount": 450000, "previousAmount": 400000, "effectiveFrom": "2026-12-16", "support": "Carta de la gerencia", "status": "PENDIENTE", "version": 1 } },
    { "type": "FILE_CHANGE", "id": "0192e5a0-0000-7000-8000-0000000000d2", "version": 2, "number": "FI-2026-000004",
      "employeeId": "0192e5a0-0000-7000-8000-0000000000c1", "employeeCode": "EM-D01", "kind": "IDENTIDAD",
      "proposedBy": "0192e5a0-0000-7000-8000-0000000000a1", "proposedAt": "2026-12-15T15:00:00Z",
      "own": true, "decidable": false, "salaryTypedBack": false,
      "review": { "scope": "IDENTIDAD", "before": { "surnames": "Sintetica Uno" }, "after": { "surnames": "Sintetica Dos" }, "status": "PENDIENTE", "version": 2 } }
  ],
  "page": { "size": 50, "hasNext": false, "total": 2 }
}
```

(`review` is abridged here; it is the full response object of the request's own list. `number` is the file change's `FI-YYYY-NNNNNN`, `null` for the other two.)

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-124-01 | The board lists the three kinds, pending only | A `PENDIENTE` pay change, file change and staff document; a draft, a returned, a closed and an approved request of each kind | List | `200` | Exactly the three pending ones, each with `type`, `id`, `version` equal to the row's, `employeeCode`, `kind`, `proposedBy`, `proposedAt` and a `review` equal to the object its own list returns; `page.total` 3 | api |
| TC-PRL-124-02 | The proposer's own request is flagged and not decidable | The caller proposed one pay change and recorded one staff document; another person proposed a file change | List | `200` | The caller's two rows have `own` true and `decidable` false; the other has `own` false and `decidable` true; the rows are still listed | api |
| TC-PRL-124-03 | A salary change asks for the salary typed back | A pending `SUELDO` change and a pending `COMISION` change | List | `200` | `salaryTypedBack` true for the salary change only | api |
| TC-PRL-124-04 | Default sort, a tie, an invalid sort | Three requests, two proposed at the same instant; `sort=bogus` | List; list with `sort=-proposedAt`; list with the bogus sort | `200`, `200`, `400` | Oldest first, the tie by `type` then `id`; reversed with `-proposedAt`; `SORT_FIELD_INVALID` | api |
| TC-PRL-124-05 | Filters and paging | Five requests of two kinds and two employees | `type=PAY_CHANGE`; `type=PAY_CHANGE&type=FILE_CHANGE`; `employeeId=`; `size=2` | `200` each | The filters narrow (repeats are OR, different parameters AND); `hasNext` true with a second page and `total` 5; `type=X` is `QUERY_PARAM_INVALID` | api |
| TC-PRL-124-06 | A bank account number follows the request's masking | A pending `PAGO` file change with a new account number; the caller holds `payroll_change.approve` | List | `200` | `review.after` shows the number whole to the approver, `review.before` masked to `****` and its last four characters; the audit of the read writes nothing | api |
| TC-PRL-124-07 | No permission, tenant isolation | A holder of `payroll.read` only; company B's pending requests | List as the reader; list in company A | `403`, `200` | `AUTH_FORBIDDEN` with `params.permission` `payroll_change.approve`; none of B's rows in A's board | api |
| TC-PRL-124-11 | The board on screen | Gerencia; a pending salary change proposed by another, a pending file change and a staff document; one of her own | Open "Autorizaciones" | The page | One row per request with "Rubro y folio", the employee, "Datos para revisar" and, for the others' requests, a choice ("Pendiente", "Autorizar", "Devolver a RR. HH.", "Cerrar sin autorizar"; a document has no "Cerrar sin autorizar"); her own row reads "Pendiente de Gerencia" with no choice; "Guardar decisiones" is off until a choice is made | e2e |
| TC-PRL-124-12 | The salary is typed back; the note is asked | The same board | Choose "Autorizar" on the salary change; then "Devolver a RR. HH." on the file change | The page | "Autorizar" on the salary change shows "Salario autorizado" typed back (required) and an optional comment; "Devolver" shows a required note; the button reads "Guardar decisiones (2)" with two choices; the preview line says "Al guardar, quedará autorizada." | e2e |

---
