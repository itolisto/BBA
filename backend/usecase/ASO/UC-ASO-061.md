### UC-ASO-061: Issue the month's lot and its XLSX

**Goal:** Freeze the month's due instalments as one lot of discounts for HR and build the file HR receives.

**Description:** `POST /api/v1/association/deduction-lots` with `Idempotency-Key` (required) and the body `{month, loans}`: `month` (`YYYY-MM`) and `loans`, 1 to 2 000 entries of what the preview showed, `{loanId, version, instalment, expected}`. The caller needs `association_lot.create` (held in the demo association by `ASO_OPERACIONES` and `ADMIN`; provisional). **Lock order** (`backend/CLAUDE.md`): the loans of the preview and of the recomputation in id order `FOR SHARE`, then the counter of `RH-` of the month's year (the number, taken in step 3 and compared with the one step 1 previewed), then the checks and the insert. In that order the issue **checks**: no lot of the month is `EMITIDO` or `ENVIADO` (`ASO_LOT_OPEN_FOR_MONTH`, `params.lotId`, `params.number`, `params.status`; the database holds one live lot per month by a unique index); no exception due in the month is `PENDIENTE` (`ASO_LOT_PENDING_EXCEPTIONS`, `params.count`, `params.exceptionIds` up to 20); **and that the rows recomputed now are the rows the caller saw**: the same loans, each with the same version, instalment and expected amount (`ASO_LOT_LOANS_CHANGED`, `params.count`, `params.loanIds` up to 20: a loan changed, or one appeared or left). It then numbers the lot `RH-YYYY-NNNNNN` (the next of the counter of the month's year, BR-NUM-002; a cancelled lot keeping its number; step 1 previews the number with `peek` for the file and step 3 takes it with `next` in the issue's transaction and compares it with the previewed one: another lot of the year taking it in between answers `ASO_LOT_LOANS_CHANGED` with `params.count` 0, nothing written, the file released, and a retry issues; the month is the lot's own column, not read from the number), builds the XLSX (sheet `Descuentos`, rows 1 to 4 the title, the lot's number, the month and the total, **headers on row 5, columns A to J**: Lote, Código, Asociado, Préstamo, Producto, Cuota, Vencimiento, Solicitado, Descontado, Motivo; one row per loan from row 6, `Solicitado` the expected amount in quetzales with two decimals, `Descontado` and `Motivo` left empty for HR), stores it as the lot's own file (`FileStorage.put`, purpose `association-lot-file`, part `lote`, owned by the lot's id) and inserts the lot `EMITIDO` with its **frozen rows** (the preview's row fields, never changed after) and `expected_total`. The database re-proves it: every row's loan is `VIGENTE`, due in the month, at the instalment the live plan says, the member active, no other open lot holds it, the total is the sum (BR-ASO-024). Nothing posts: the lot's `entry_id` stays empty until S6. The audit event is `association_lot.issue` (INFO, the lot's number, the month, the row count and the total) with a log row. The answer is `201` with `LotResponse` (UC-ASO-075's), `Location` and `ETag`. A repeated request with the same key and body answers the first result; the same key with another body is `IDEMPOTENCY_KEY_REUSED`.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_lot.create`) |
| Trigger | "Emitir lote" on the month's preview |

**Preconditions:** Permission `association_lot.create`; the month has no open lot and no pending exception; at least one loan is due.

**Postconditions (Success):** One `association_lot` `EMITIDO` with its frozen rows, its file stored (`ATTACHED`, part `lote`), its number `RH-YYYY-NNNNNN`; `association_lot.issue` in the audit and the log. No loan changes.

**Rules:** BR-ASO-024, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** the lot it answers gives its events' people as `actor` `{ id, name }` (UC-ASO-075, revision UX-6).

**Prototype:** V338's association layer (`ASOC338` L41620-41700, the month's lot and its file; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the lot's rows are frozen, the file is the company's file store).

**Counts:** none (an action on a month; the lot's rows are one jsonb value, the `row_count` and `expected_total` are written with it, not counters).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-061-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). The XLSX is stored by `FileStorage.put`, which runs in no transaction, so the issue is three steps (the rows and the number, the file, the insert under the loans' `FOR SHARE` and the counter's row). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). Numbering since 2026-12-21 (V338:Q17): `TIPO-YYYY-NNNNNN` from `NumberSequences` (migration `V20261219062400__aso_numbering`). UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): the lot it answers names its events' people as UC-ASO-075.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/deduction-lots` with `Idempotency-Key` and the preview's loans |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | Locks the loans in id order `FOR SHARE`, then takes the next `RH-` number of the month's year (`next`; step 1 only previewed it with `peek`) |
| 4 | System | Checks that no lot of the month is open, that no exception of the month is pending, and that the recomputed rows are the ones sent |
| 5 | System | Numbers the lot, builds the XLSX and stores it as the lot's file |
| 6 | System | Inserts the lot `EMITIDO` with its frozen rows; the database's guard re-proves each row |
| 7 | System | Writes the log row and the audit event and answers `201` with the lot |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid body or key** (at Step 2) `VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` (`month` missing or malformed, `loans` missing (`REQUIRED`) or empty or over 2 000 (`TOO_SHORT`, `TOO_LONG`), a loan listed twice (`NOT_UNIQUE`), an entry without `loanId`, `version`, `instalment` or `expected` (`REQUIRED`), `expected` negative (`OUT_OF_RANGE`), an unknown field (`UNKNOWN_FIELD`)); no `Idempotency-Key`: `400`; the same key with another body: `422 IDEMPOTENCY_KEY_REUSED` |

**E4: The month has an open lot** (at Step 4) `ASO_LOT_OPEN_FOR_MONTH` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.lotId`, `params.number` and `params.status` of the open lot; nothing is written. A lot `APLICADO` or `ANULADO` does not block: a cancelled lot frees its month, and the loans an applied lot collected are no longer due in it |

**E5: An exception of the month is pending** (at Step 4) `ASO_LOT_PENDING_EXCEPTIONS` (BR-ASO-024, BR-ASO-028)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.count` and `params.exceptionIds` (up to 20): the lot would ask the full instalment of a loan whose exception is not decided; nothing is written |

**E6: The loans are not the ones previewed** (at Step 4) `ASO_LOT_LOANS_CHANGED` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.count` and `params.loanIds` (up to 20): a loan's version, balance, instalment or exception differs from what was sent, or a loan appeared or left the month; the caller previews again; nothing is written |

**E7: No rows** (at Step 4) `VALIDATION_FAILED` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` on `loans` (`TOO_SHORT`) when the month has no due instalment and none was sent |

**E8: The store does not answer** (at Step 5) `SERVICE_UNAVAILABLE` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 5`; no lot is written; a file stored before the failure is released |

#### Alternative Flows

**A1: A repeated request** (after Step 7) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` and body answer the first `201` with the same lot and ETag; nothing is issued twice (the unique index on the open month is the second wall) |

**A2: A cancelled lot's month** (at Step 4) (BR-ASO-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A lot `ANULADO` frees the month and its loans: the new lot takes the next number of the year (`RH-2026-000002`) |


#### API Endpoint

`POST /api/v1/association/deduction-lots`: synchronous. Body `{month, loans: [{loanId, version, instalment, expected}]}`. `Idempotency-Key` required; no `If-Match` (a new document). Answers `201` with `LotResponse`, `Location: /api/v1/association/deduction-lots/{id}` and the `ETag`. Writes the audit event `association_lot.issue` (INFO).

**Sample Request**

```json
{ "month": "2026-12", "loans": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "version": 7, "instalment": 4, "expected": 450000 } ] }
```

**Sample Response** `201`

```json
{ "id": "0193d0a0-6b00-7a10-8c01-000000000601", "number": "RH-2026-000001", "month": "2026-12", "status": "EMITIDO", "rowCount": 1,
  "expectedTotal": 450000, "sentReference": null, "sentAt": null, "cancelPending": false, "appliedAt": null,
  "rows": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "memberCode": "E-0001", "memberName": "Asociado de prueba 001",
    "product": "ORDINARIO", "instalment": 4, "dueOn": "2026-12-30", "planned": 450000, "expected": 450000, "exceptionId": null,
    "opening": 1650000, "interest": 13750, "arrears": 0, "loanVersion": 7 } ],
  "returns": [], "cancel": null, "payments": [], "history": [ { "action": "association_lot.issue", "at": "2026-12-20T15:00:00Z", "actorId": "0193d0a0-0000-7000-8000-0000000000a1", "flagged": false, "detail": { "number": "RH-2026-000001", "rows": 1, "total": 450000 } } ],
  "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `ASO_LOT_OPEN_FOR_MONTH` (409), `ASO_LOT_PENDING_EXCEPTIONS` (409), `ASO_LOT_LOANS_CHANGED` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-061-01 | The lot and its file | Three loans due in 2026-12, one with an authorised exception | `POST` with the preview's three loans | `201` | `RH-2026-000001`, `EMITIDO`, `rowCount` 3, `expectedTotal` the sum of the expected amounts; the rows frozen as previewed; the file `ATTACHED` with part `lote` and purpose `association-lot-file`; the audit `association_lot.issue` and one log row; the loans unchanged (version, standing) | api |
| TC-ASO-061-02 | The XLSX | The lot of TC-ASO-061-01 | Read the stored file | Sheet `Descuentos` | Headers on row 5 columns A to J exactly (Lote, Código, Asociado, Préstamo, Producto, Cuota, Vencimiento, Solicitado, Descontado, Motivo); three data rows from row 6; `Solicitado` is the expected amount; `Descontado` and `Motivo` empty; no formula; the member's identity hash, bank details, e-mail and phone absent | api |
| TC-ASO-061-03 | One live lot per month | An `EMITIDO` lot of the month; a lot `ANULADO` of another month; an `APLICADO` lot of the month | `POST` for the month | `409`; `201` | `ASO_LOT_OPEN_FOR_MONTH` with the lot's number and status; after the lot is cancelled (UC-ASO-068) the new lot is `RH-2026-000002`; two concurrent issues leave one lot and one `409` | api |
| TC-ASO-061-04 | Pending exceptions | A `PENDIENTE` exception on a loan due in the month | `POST` | `409` | `ASO_LOT_PENDING_EXCEPTIONS` with `params.count` 1 and the exception's id; after it is decided the issue succeeds and asks the authorised amount | api |
| TC-ASO-061-05 | The loans changed since the preview | A preview; then a loan's exception is authorised; then a loan's version moves; a loan sent that is not due | `POST` each | `409` | `ASO_LOT_LOANS_CHANGED` with `params.loanIds` naming the loan; nothing written, no file left stored | api |
| TC-ASO-061-06 | Body, key and idempotency | No body (`MALFORMED_REQUEST`); an empty `loans`; a loan twice; an unknown field; no key; the same key and body; the same key with another body | `POST` each | `400`; `400`; `400`; `400`; `400`; `201`; `422` | `MALFORMED_REQUEST` for no body; `VALIDATION_FAILED` with `TOO_SHORT`, `NOT_UNIQUE`, `UNKNOWN_FIELD`; the repeat answers the first lot and issues no second; `IDEMPOTENCY_KEY_REUSED` | api |
| TC-ASO-061-07 | Permission, gate and tenant | A user with `association_lot.read` only; a company without settings; another company's loan id in the body | `POST` as each | `403`; `409`; `409` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.create`; `ASO_NOT_ENABLED`; `ASO_LOT_LOANS_CHANGED` (another company's loan is not a row, never a `404` that confirms it exists) | api |
| TC-ASO-061-10 | The database issues a lot only for due loans | Lots written in several shapes | A row whose loan is not `VIGENTE`, not due in the month, at another instalment, of a member not active; a second live lot of the month; a total that is not the sum; a lot with no file; a row changed after the insert; a loan held by another open lot | Each refused; the whole lot accepted | The guard's messages; one live lot per month by the unique index; the rows never change (`AssociationCollectionsDatabaseTest`) | db |
| TC-ASO-061-20 | Issue on screen | A month with due loans | "Emitir lote", confirm | Screen | The lot appears as `Emitido` with its number and the file's download link; the month's issue button is disabled with the reason (`aso.lots.spec.ts`) | e2e |

---
