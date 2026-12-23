### UC-PRL-125: Decide several requests at once (authorise, return or close, each with its note)

**Goal:** The holder of `payroll_change.approve` saves, in one action, her decision on several waiting requests (the board of UC-PRL-124): every one is applied or none is.

**Description:** V338 HR-4 (BR-PRL-080, BR-PRL-079; ASTRA338 L38873-38889 `submitBoard`; designed 2026-12-20). `POST /api/v1/payroll/decisions` takes a list of items, each `{ type, id, version, decision, note?, salary? }`, and **calls the existing per-item services; it reimplements none of them**. The whole request runs in **one transaction** (the one `Idempotency.run` opens): the first item that is refused rolls everything back, the audit rows, the approval-round steps, every write and every number consumed included, and the answer is that item's own error with `params.item` (its index in the request), `params.type` and `params.id`.

**The matrix (which service each item calls):**

| `type` | `AUTORIZAR` | `DEVOLVER` (to RR. HH.) | `CERRAR` ("Cerrar sin autorizar") |
|---|---|---|---|
| `PAY_CHANGE` | UC-PRL-053: `PayChangeService.approve(id, version, body, session)` with `body` `{ salary, note }` (`salary` required and checked for a `SUELDO`; `note` optional) | UC-PRL-120: `decide(id, version, DEVUELTA, note, session)` | UC-PRL-054: `decide(id, version, RECHAZADO, note, session)` |
| `FILE_CHANGE` | UC-PRL-117: `FileChangeService.approve(id, version, note, session)` (`note` optional) | UC-PRL-118: `decide(id, version, DEVUELTA, note, session)` | UC-PRL-119: `decide(id, version, NO_AUTORIZADA, note, session)` |
| `STAFF_DOCUMENT` | UC-PRL-058: `StaffDocumentService.approve(id, version, session)` (takes **no note**) | UC-PRL-059: `returnForCorrection(id, version, note, session)` | **not offered**: a staff document is returned or approved, never closed |

The result of each item is the status its own use case gives: `APROBADO`, `DEVUELTA`, `RECHAZADO` for a pay change; `AUTORIZADA`, `DEVUELTA`, `NO_AUTORIZADA` for a file change; `APROBADO`, `DEVUELTA` for a document.

**The request, in order (each stage stops at the first stage that refuses):**

1. **Shape (no lock, all errors at once).** `items` is 1 to 100 objects (`REQUIRED`, `TOO_LONG` with `params.max` 100). Each item: `type` in `PAY_CHANGE`, `FILE_CHANGE`, `STAFF_DOCUMENT`; `id` a UUID; `version` an integer of 1 or more (`REQUIRED`, `INVALID_FORMAT`, `OUT_OF_RANGE`); `decision` in `AUTORIZAR`, `DEVOLVER`, `CERRAR` (`NOT_ALLOWED_VALUE`; `CERRAR` on a `STAFF_DOCUMENT` is `NOT_ALLOWED_VALUE` on `items[i].decision`); `note` a single line of at most 300 characters, **required for `DEVOLVER` and `CERRAR`**, optional for `AUTORIZAR` of a pay change or a file change, and `NOT_ALLOWED_VALUE` for `AUTORIZAR` of a document; `salary` an integer of cents (1 to 100 000 000) allowed only for `AUTORIZAR` of a `PAY_CHANGE` (`NOT_ALLOWED_VALUE` elsewhere); an unknown member `UNKNOWN_FIELD`; two items with the same `type` and `id` `NOT_UNIQUE` on `items[i].id` of the second. The answer is `400 VALIDATION_FAILED` with `fieldErrors` paths `items[i].<field>`. **The note of every `DEVOLVER` and `CERRAR` is checked by BR-PRL-079 here** (`DecisionNotes.isValid`: 3 characters or more, not one of the stock phrases): the check lives in the controllers of the single use cases, not in their services, so the batch repeats it before any lock; a refused note is `422 PRL_DECISION_NOTE_INVALID` with `params.item`, `params.type`, `params.id`. The optional comment of an `AUTORIZAR` gets the length and single-line check only, as in UC-PRL-053 and UC-PRL-117.
2. **Lock, in one order.** The items are sorted by `type` (as text: `FILE_CHANGE`, `PAY_CHANGE`, `STAFF_DOCUMENT`) and then `id`. (a) The three tables' request rows are locked `FOR UPDATE` (the mode the services take) in that order, one statement per kind (`WHERE id = ANY(:ids) ORDER BY id`); a row that is not the company's, or does not exist, is `404 RESOURCE_NOT_FOUND` with `params.item` (the lowest request index among the missing ones). (b) The pay periods that overlap the staff documents' spans, `FOR SHARE` in id order (the statement `StaffDocumentService.approve` runs). (c) The labour files of every item's employee, `payroll_employee` `FOR UPDATE` in id order (the order `MovementAuthorisation` takes them in). (d) Their employee partners, in id order (`Employees.lock`, as `FileChangeService.approve` does after the file). Only then does a service run. This is the global order requests, periods, files, partners; the run's own steps keep period, run, files, partners, so the two meet in the same direction.
3. **Row-dependent shape.** `salary` is required exactly for `AUTORIZAR` of a `PAY_CHANGE` whose kind is `SUELDO`, and refused (`NOT_ALLOWED_VALUE`) on any other pay change (as UC-PRL-053 E9).
4. **Apply, in the sorted order.** Each item calls its service of the matrix as the caller, with its `version` as the `If-Match` it would carry; each service then takes its own locks in its own order (UC-PRL-053: the change, the file, the round; UC-PRL-117: the change, the round, the file, the employee; UC-PRL-058: the document, the periods `FOR SHARE`). A service's refusal is rethrown with `params.item`, `params.type` and `params.id` added (its `fieldErrors` paths re-rooted under `items[i]`) and its own HTTP status: `VERSION_CONFLICT` (412, `params.current`), the status codes (`PRL_CHANGE_STATUS_INVALID`, `PRL_FILE_CHANGE_STATUS_INVALID`, `PRL_DOCUMENT_STATUS_INVALID`), `APR_SEGREGATION_OF_DUTIES`, `PRL_CHANGE_CONFIRMATION_MISMATCH`, `PRL_REQUEST_STALE` and the rest of the single use cases' flows. A later item sees what an earlier one wrote in the same transaction (two requests of one employee are decided one after the other in the sorted order).
5. **Answer** `200` with `{ "decided": [ ... ] }` in the request's order: `type`, `id`, `decision`, the resulting `status`, the new `version`, and what the single call also returns that the board must show: `effectiveFrom` (the date applied of a pay change; `null` otherwise) and `bankVerified` (an authorised `PAGO` file change that wrote bank details: whether they are verified; `null` otherwise).

**The proposer's own requests** (a pay change or file change the caller proposed, a document she recorded) are refused on the server by the services' own bar (`APR_SEGREGATION_OF_DUTIES`, BR-APR-002; an administrator is not exempt), for every decision, with `params.item`: the board marks them `decidable: false` (UC-PRL-124) and the web offers no choice, but the control is here. The batch adds no bar of its own and needs no per-item permission (`payroll_change.approve` covers the three kinds).

**Design constraint (atomicity; read before touching these services).** The three services (`PayChangeService`, `FileChangeService`, `StaffDocumentService`) are plain `@Transactional` (`REQUIRED`) and so are the pieces they write through: the approval engine (`JdbcApprovals`), the audit writer (`JdbcAuditWriter`), the numbering (`JdbcNumberSequences`) and the held-case and run stores are `Propagation.MANDATORY`; `Idempotency.run` (`JdbcIdempotency`) is one `@Transactional` around the lookup, the work and the insert of the stored response. **No `REQUIRES_NEW` and no `NOT_SUPPORTED` is on this path** (checked 2026-12-20: the `REQUIRES_NEW` of `platform.tenant.TenantTransactionRunner`, `TenantTransaction.execute` and `executeAcross`, is for the jobs and the sign-in with no session, and no decision service calls it; the `NOT_SUPPORTED` of `association` (the lot files) is another module's). So an exception that leaves the batch rolls back every write of every item. A builder must keep it so: (a) `PayrollDecisionService.decide` is `@Transactional` (it joins the idempotency's transaction) and calls the three services through their Spring beans; (b) **it never catches a service's exception and goes on**: the service's proxy has already marked the shared transaction rollback-only, so continuing would end in `UnexpectedRollbackException` or a half-saved answer; it catches only to rethrow the same `ApiException` with the item's `params`; (c) no `REQUIRES_NEW`, `NOT_SUPPORTED` or `TransactionTemplate` is added to these three services or to what they call (TC-PRL-125-03 and -04 break if one is: they count the audit rows, the round steps and the numbering counters after a failure); (d) a side effect outside the database (an email, a stored file) is never written by a decision service before the commit.

**Lock order of the batch.** The requests first, in (type, id) order (stage 2), then each service's own order, in the sorted order of the items. A single-item call takes its request and then the file; a batch that locked a file for one item before the request of the next could wait for a single call that holds that request and wants the file. And two batches that name different requests on the same files, or a batch and a run's approval (which locks the files in id order), would cross if each took files in the order of its own requests. Taking every request, then the periods, then every file and partner of the batch in id order, before any service runs, makes the batch, a single call, another batch and the run's steps ask for the same rows in the same direction (TC-PRL-125-11). A service that later takes a lock out of this order is the bug, not the batch.

| Field | Value |
|---|---|
| Primary Actor | Finance manager, Gerencia (`payroll_change.approve`) |
| Trigger | "Guardar decisiones (n)" on the board of "Autorizaciones" |

**Preconditions:** Permission `payroll_change.approve`; each item names a request still `PENDIENTE` at the version named.

**Postconditions (Success):** Every item decided as its own use case decides it (the audit events `payroll_pay_change.approve`, `.return`, `.reject`; `payroll_file_change.approve`, `.return`, `.close`; `payroll_staff_document.approve`, `.return`, each exactly as the single call writes it; the engine's step of each round; a salary change's new salary row); nothing else is written, and the batch writes no audit event of its own. On any refusal: nothing is written at all, and the idempotency key is not stored.

**Entities:** None of its own: `payroll_pay_change`, `payroll_file_change`, `payroll_staff_document` and what their services write.

**Rules:** BR-PRL-080, BR-PRL-079, BR-PRL-042, BR-PRL-047, BR-PRL-077, BR-PRL-078, BR-APR-002

**Prototype:** V338 `submitBoard` (ASTRA338 L38873-38889): only the rows with a choice are saved; a note is asked when the choice is not "Autorizar"; the sheet re-reads each request and refuses the whole save when one changed ("Cambió el folio ..."): here the `version` of each item and the single transaction.

**Implementation Status:** Backend built 2026-12-20 (V338 HR-4 stage 2): `PayrollDecisionController.save`, `DecisionRequestReader` (stage 1 and the notes) and `PayrollDecisionService.decide` (stages 2 to 4, one `@Transactional` that joins the idempotency's), package `payroll.prl.decisions`; tested by `DecisionBoardApiTest` (TC-PRL-125-01..10, 125-12..15; TC-PRL-125-11 covers two batches in opposite orders, a batch against a single approval and two batches on shared files, not yet a batch against a run's approval; the no-`REQUIRES_NEW` proof is a source scan inside TC-PRL-125-03). Web built 2026-12-20 (V338 HR-4 stage 3): "Guardar decisiones (n)" of the board sends one batch with its own `Idempotency-Key` (kept after any failure, GEN-10; renewed after a success); a refusal shows the request it names and its text and saves nothing, a request that moved (`VERSION_CONFLICT`, a status code, `PRL_REQUEST_STALE`, `RESOURCE_NOT_FOUND`) drops its own choice and the board reads again keeping the other choices; TC-PRL-125-21..23 in `web/e2e/payroll.decisions.spec.ts`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/decisions` with `Idempotency-Key` and `{ "items": [ ... ] }` |
| 2 | System | Checks `payroll_change.approve`; reads the idempotency key; checks the shape of every item and every note (stage 1) |
| 3 | System | Locks the requests sorted by type and id (stage 2); checks the row-dependent shape (stage 3) |
| 4 | System | Applies each item through its service, in the sorted order (stage 4) |
| 5 | System | `200` with the decided items in the request's order; stores the answer under the key |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: A bad request** (at Step 2) `VALIDATION_FAILED` (BR-PRL-080)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with every field error of stage 1 at once (`items[i].<field>`); no `Idempotency-Key` is `REQUIRED` on the header |

**E3: A note that does not say why** (at Step 2) `PRL_DECISION_NOTE_INVALID` (BR-PRL-079)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.item`, `params.type`, `params.id`; nothing applied |

**E4: A request is not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-PRL-080)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for an id that is not the company's (another company's included), `params.item` the lowest index; nothing applied |

**E5: A request moved since the board** (at Step 4) `VERSION_CONFLICT`, `PRL_CHANGE_STATUS_INVALID`, `PRL_FILE_CHANGE_STATUS_INVALID`, `PRL_DOCUMENT_STATUS_INVALID`, `PRL_REQUEST_STALE` (BR-PRL-080, BR-PRL-042, BR-PRL-047, BR-PRL-077)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The item's own status (`412` with `params.current` for the version, `409` for the others) and `params.item`, `params.type`, `params.id`; **everything is rolled back**, the items before it included |

**E6: The proposer or recorder decides her own request** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with the service's `params` (`step`, `role` `SUBMITTER`) and `params.item`; everything rolled back |

**E7: The item's own refusal** (at Step 4) `PRL_CHANGE_CONFIRMATION_MISMATCH`, `PRL_EMPLOYEE_NOT_ACTIVE`, `PRL_SALARY_BELOW_MINIMUM`, `PRL_LEGAL_PARAMETER_MISSING`, `PRL_CHANGE_DATE_INVALID`, `PRL_FILE_CHANGE_RUN_LOCKED`, `PRL_PERIOD_STATUS_INVALID`, `VALIDATION_FAILED` (BR-PRL-042, BR-PRL-047, BR-PRL-077)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The error of the single use case (UC-PRL-053, 117, 058, 059, 118, 119, 120, 054) with its `params`, plus `params.item`, `params.type`, `params.id`; everything rolled back |

**E8: The key is reused, or the first attempt still runs** (at Step 2) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` for the same key with another body; `409` while the first request runs; the same key and body within 24 hours replays the first answer and applies nothing again |

#### API Endpoint

`POST /api/v1/payroll/decisions`: synchronous. **`Idempotency-Key` required** (a decision is not undone; a missing key is `400 VALIDATION_FAILED` naming the header). No `If-Match`: each item carries its own `version`.

**Sample request (synthetic):**

```json
{
  "items": [
    { "type": "PAY_CHANGE", "id": "0192e5a0-0000-7000-8000-0000000000d1", "version": 1, "decision": "AUTORIZAR", "salary": 450000, "note": "Verificado contra la carta" },
    { "type": "FILE_CHANGE", "id": "0192e5a0-0000-7000-8000-0000000000d2", "version": 2, "decision": "DEVOLVER", "note": "Falta el documento que respalda el cambio" },
    { "type": "STAFF_DOCUMENT", "id": "0192e5a0-0000-7000-8000-0000000000d3", "version": 1, "decision": "AUTORIZAR" }
  ]
}
```

**Sample response:**

```json
{ "decided": [
  { "type": "PAY_CHANGE", "id": "0192e5a0-0000-7000-8000-0000000000d1", "decision": "AUTORIZAR", "status": "APROBADO", "version": 2, "effectiveFrom": "2026-12-16", "bankVerified": null },
  { "type": "FILE_CHANGE", "id": "0192e5a0-0000-7000-8000-0000000000d2", "decision": "DEVOLVER", "status": "DEVUELTA", "version": 3, "effectiveFrom": null, "bankVerified": null },
  { "type": "STAFF_DOCUMENT", "id": "0192e5a0-0000-7000-8000-0000000000d3", "decision": "AUTORIZAR", "status": "APROBADO", "version": 2, "effectiveFrom": null, "bankVerified": null }
] }
```

**Sample refusal** (the second item, request index 1, is stale; nothing was saved):

```json
{ "code": "VERSION_CONFLICT", "params": { "current": 3, "item": 1, "type": "FILE_CHANGE", "id": "0192e5a0-0000-7000-8000-0000000000d2" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `PRL_DECISION_NOTE_INVALID` (422), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_CHANGE_STATUS_INVALID` (409), `PRL_FILE_CHANGE_STATUS_INVALID` (409), `PRL_DOCUMENT_STATUS_INVALID` (409), `PRL_REQUEST_STALE` (409), `PRL_CHANGE_CONFIRMATION_MISMATCH` (422), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_CHANGE_DATE_INVALID` (422), `PRL_FILE_CHANGE_RUN_LOCKED` (409), `PRL_PERIOD_STATUS_INVALID` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-125-01 | Three kinds decided at once | A pending salary change (proposed by A), a pending file change (by A) and a pending staff document (recorded by A); the caller G holds `payroll_change.approve` | The sample request | `200` | `decided` in the request's order with `APROBADO`, `DEVUELTA`, `APROBADO` and the new versions; the salary row written; each item has the audit event its single call writes and nothing more; the engine's steps of the two rounds taken | api |
| TC-PRL-125-02 | Each cell of the matrix equals the single call | One pending request of each kind and a `COMISION` change | `AUTORIZAR`, `DEVOLVER`, `CERRAR` on each (separate requests) | `200` each | Resulting statuses as the matrix; the rows, the notes (`reject_reason`, `decision_note`) and the audit events equal what UC-PRL-053, 054, 120, 117, 118, 119, 058, 059 write; a `COMISION` change takes no `salary` | api |
| TC-PRL-125-03 | **The failing third item rolls everything back** | Three pending requests (a salary change, a file change, a document) the sorted order of which is the request's; the third at a stale version | The request with the third item's old version | `412` | `VERSION_CONFLICT` with `params.item` 2, `params.type`, `params.id` and `params.current`; the first two are still `PENDIENTE` at their versions with no decided column set; **no `audit_event` was added, no `approval_step` of their rounds, no salary row**; the numbering counters read before equal those after; the key is not stored (the same key and the corrected body then succeeds) | api |
| TC-PRL-125-04 | The request's index, not the sorted order, names the item | A document, a pay change, a file change in that request order (sorted: file change, pay change, document); the document (processed last) is refused as the proposer's own | The request | `422` | `APR_SEGREGATION_OF_DUTIES` with `params.item` 0 and `params.type` `STAFF_DOCUMENT`; the file change and the pay change, applied before it in the transaction, are untouched (still `PENDIENTE`, no audit, no step) | api |
| TC-PRL-125-05 | The proposer's own request is refused, an administrator included | A pay change and a file change proposed by the caller; a document she recorded; the caller also an `ADMIN` | Each alone, `AUTORIZAR`, `DEVOLVER` and `CERRAR` (the document has no `CERRAR`) | `422` each | `APR_SEGREGATION_OF_DUTIES` with `params.item`; nothing written; in a batch with another person's request the other is untouched | api |
| TC-PRL-125-06 | The salary is typed back | Pending `SUELDO` change at 450 000; a `COMISION` change | `AUTORIZAR` with no `salary`; with 440 000; with 450 000; the commission with a `salary`; the salary change `DEVOLVER` with a `salary` | `400`, `422`, `200`, `400`, `400` | `VALIDATION_FAILED` `REQUIRED` on `items[0].salary`; `PRL_CHANGE_CONFIRMATION_MISMATCH` with `params.item` 0, nothing applied; applied; `NOT_ALLOWED_VALUE` on `items[0].salary` twice | api |
| TC-PRL-125-07 | Notes by BR-PRL-079 and the matrix's refusals | Pending requests of each kind | `DEVOLVER` with note `no`; `CERRAR` with a 2-character note; `DEVOLVER` with no note; `AUTORIZAR` of a document with a note; `CERRAR` of a document; a note of 301 characters; a multi-line note | `422`, `422`, `400`, `400`, `400`, `400`, `400` | `PRL_DECISION_NOTE_INVALID` with `params.item`; `VALIDATION_FAILED` `REQUIRED` on `items[i].note`; `NOT_ALLOWED_VALUE` on `items[i].note`; `NOT_ALLOWED_VALUE` on `items[i].decision`; `TOO_LONG` (max 300); `INVALID_FORMAT`; every refusal before any lock or write | api |
| TC-PRL-125-08 | Shape errors are reported together | A body with no items; 101 items; an item with no `type`, a bad `version` and an unknown member; the same `type` and `id` twice; no `Idempotency-Key` | Each | `400` each | `VALIDATION_FAILED` with `fieldErrors` `items` `REQUIRED`, `items` `TOO_LONG` (`params.max` 100), `items[0].type` `REQUIRED`, `items[0].version` `INVALID_FORMAT`, `items[0].x` `UNKNOWN_FIELD`, `items[1].id` `NOT_UNIQUE` all in one answer; the header named for the missing key | api |
| TC-PRL-125-09 | A request that does not exist or belongs to another company | Company B's pending request; an id that does not exist | A batch with one valid item and the foreign one | `404` | `RESOURCE_NOT_FOUND` with `params.item` of the foreign one; the valid item is untouched | api |
| TC-PRL-125-10 | Idempotency | A valid batch | Send twice with the same key; with the same key and another body; with a key whose first attempt failed | `200` and the same body; `422`; the corrected body `200` | The second send applies nothing again (versions as after the first); `IDEMPOTENCY_KEY_REUSED`; a failed attempt left no stored response | api |
| TC-PRL-125-11 | No deadlock between batches, single calls and the run | Three requests, two of them of one employee (a file change and a pay change); four requests on two files A and B (two on each, a pair per batch) | Two batches of the same items in opposite request orders at once; a batch and a single `approve` of one of its items at once; **two batches on disjoint requests but the same files A and B, in opposite file order**; a batch and the approval of a run whose lines hold A and B | `200` for one, a conflict for the other; both `200` where nothing is shared | Every pair finishes without a database deadlock (`40P01`); the loser answers `VERSION_CONFLICT` or the item's status code, or waits and then succeeds, and nothing of a failed one is written | api |
| TC-PRL-125-12 | Two requests of one employee decided in sequence | A pending file change `IDENTIDAD` and a pending pay change of one employee | `AUTORIZAR` both | `200`; and the same with a stale pay change | The file change (sorted first) is applied, then the pay change; when the second is refused (`PRL_REQUEST_STALE`) the first is rolled back too | api |
| TC-PRL-125-13 | Deciding on the board makes no maker, and a decider may review the run | A holder D of `payroll_change.approve` and `payroll.review`; a salary change proposed by P dated in the period, authorised by D through the board before the run is submitted; the run submitted by another | Submit; D reviews | `200` | `payroll_run_maker` holds P (`PAY_CHANGE`) and not D; D's review passes with no `APR_SEGREGATION_OF_DUTIES` and no `PRL_ANNEX_CHANGED` (BR-PRL-081, TC-PRL-126-14) | api |
| TC-PRL-125-14 | A file change authorised on the board after the run's submission changes the annex | A run submitted; a pending `IDENTIDAD` change of an employee in its annex; G authorises it through the board | Authorise; the accountant reviews | `200`, `409` | The review answers `PRL_ANNEX_CHANGED` `CHANGED` with the employee's code (TC-PRL-126-10): the board does not warn, the run's step does | api |
| TC-PRL-125-15 | No permission, tenant isolation | A holder of `payroll.read` only; company B's session | Post a valid batch as the reader; post company A's ids as B | `403`, `404` | `AUTH_FORBIDDEN` with `params.permission` `payroll_change.approve`; `RESOURCE_NOT_FOUND` with `params.item`; nothing written | api |
| TC-PRL-125-21 | Save several decisions on screen | Gerencia; a salary change, a file change and a document pending from another person | Choose "Autorizar" with the salary typed back on the first, "Devolver a RR. HH." with a note on the second, "Autorizar" on the third; press "Guardar decisiones (3)" | The page | The three rows leave the board; the receipt names each folio and its result (a `PAGO` change that could not be verified says so) ("Autorizada.", "Devuelta a RR. HH. para corregir. No se aplicó."); the button is off again with "Seleccione una decisión para guardar." | e2e |
| TC-PRL-125-22 | A refusal saves nothing and names the row | The same board; a request decided by someone else after the board was read | Choose three decisions; press "Guardar decisiones (3)" | The page | The notice names the folio that moved and says nothing was saved; the other two rows keep their choices and notes and are still on the board after it reloads | e2e |
| TC-PRL-125-23 | A note is required, the salary is typed back | The same board | "Devolver" or "Cerrar sin autorizar" with an empty or one-word note; "Autorizar" the salary change without typing the salary | The page | "Guardar decisiones" cannot be pressed for the row; the field says "Escriba un comentario que explique su decisión." (a note of "no" is refused by the server too); the salary field says it is required | e2e |

---
