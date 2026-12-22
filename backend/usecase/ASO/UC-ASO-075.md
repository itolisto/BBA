### UC-ASO-075: Get a lot: its frozen rows, returns, cancellation and events

**Goal:** Read one lot with everything its screen shows.

**Description:** The answer is `LotResponse`: the summary of UC-ASO-062 plus `rows` (the frozen rows of UC-ASO-060 as issued, one per loan, with the loan's number and the member's name and code of the day), `returns` (every upload of HR's return, oldest first: `id`, `sha256`, `payrollEntryReference`, `payrollEntryDate`, `payrollEntryTotal`, `actualTotal`, `errorCount`, `errors` (the first 50 as `{cell, code}`), `clean`, `last`, `createdAt`, `createdBy`), `cancel` (null, or the request: `roundId`, `reason`, `requestedBy`, `requestedAt`, the round's `status` and `steps`, and after the decision `cancelledBy`, `cancelledAt`), `appliedReturnId`, `appliedBy`, `payments` (once applied: each loan's payment `id`, `number`, `loanId`, `loanNumber`, `amount`, `interest`, `capital`, `reason`, `status`) and `history` (the lot's rows of the association's log, newest first: `action`, `at`, `actorId`, `flagged`, `detail` with codes, numbers, dates and amounts only). `ETag` is the `version`. The file's bytes are not here (UC-ASO-063).

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_lot.read` |
| Trigger | Opening a lot from the list |

**Preconditions:** Permission `association_lot.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-024, BR-ASO-025, BR-ASO-026, BR-ASO-027, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** each `events[]` row and each step of the cancellation give `actor` `{ id, name }` instead of `actorId`; the lot's writes (UC-ASO-061, 064, 066, 067, 068, 076) answer the lot with the same shape.

**Prototype:** V338's association layer (`ASOC338` L41620-41700, the month's lot and its file; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the lot's rows are frozen, the file is the company's file store).

**Counts:** none (one lot; its rows, returns and payments are read whole).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-075-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate). UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): each `events[]` row and each cancellation step give `actor` `{ id, name }` in place of `actorId`, for UC-ASO-061, 064, 066, 067, 068 and 076 too, which answer the lot (`AssociationLotStore`); tested in TC-ASO-075-01 and TC-ASO-067-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/deduction-lots/{id}` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | Reads the lot, its returns, its cancellation round with its steps, its payments and its log rows |
| 4 | System | Answers `200` with the lot and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Lot not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's, or an id that is no UUID) |

#### Alternative Flows

**A1: A lot with an unclean return** (at Step 3) (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `returns` lists it with `clean` false and its error list (at most 50, `errorCount` whole); only the last return can be applied |

**A2: An applied lot** (at Step 3) (BR-ASO-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `payments` lists the `LOTE` payment of each loan, zeros included, and `appliedReturnId` names the return applied |


#### API Endpoint

`GET /api/v1/association/deduction-lots/{id}`: synchronous. Answers `200` with `ETag` (the version) and `LotResponse`. No `Idempotency-Key`, no `If-Match`, no list.

**Sample Response** `200`

```json
{ "id": "0193d0a0-6b00-7a10-8c01-000000000601", "number": "RH-2026-000001", "month": "2026-12", "status": "EMITIDO", "rowCount": 1,
  "expectedTotal": 450000, "sentReference": null, "sentAt": null, "cancelPending": false, "appliedAt": null,
  "rows": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "memberCode": "E-0001", "memberName": "Asociado de prueba 001",
    "product": "ORDINARIO", "instalment": 4, "dueOn": "2026-12-30", "planned": 450000, "expected": 450000, "exceptionId": null,
    "opening": 1650000, "interest": 13750, "arrears": 0, "loanVersion": 7 } ],
  "returns": [], "cancel": null, "payments": [], "history": [ { "action": "association_lot.issue", "at": "2026-12-20T15:00:00Z", "actorId": "0193d0a0-0000-7000-8000-0000000000a1", "flagged": false, "detail": { "number": "RH-2026-000001", "rows": 1, "total": 450000 } } ],
  "createdAt": "2026-12-20T15:00:00Z", "createdBy": "0193d0a0-0000-7000-8000-0000000000a1", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-075-01 | An issued lot | A lot `EMITIDO` of two rows | `GET` | `200` | The rows as frozen; `returns` empty; `cancel` null; `history` has the `association_lot.issue` row; `ETag` equals `version` | api |
| TC-ASO-075-02 | A sent lot with two returns | A lot `ENVIADO`; an unclean return then a clean one | `GET` | `200` | `returns` oldest first, the first with `clean` false and its `errors`, the second `clean` true and `last` true; `sentReference` and `sentAt` | api |
| TC-ASO-075-03 | An applied lot | An applied lot of two loans (one deduction of 0) | `GET` | `200` | `payments` has two `LOTE` payments; `appliedReturnId`, `appliedBy` and `appliedAt` set; the zero payment is listed with `amount` 0 and its reason | api |
| TC-ASO-075-04 | A lot with a cancellation waiting, and a cancelled one | A lot with a request; one `ANULADO` | `GET` each | `200` | `cancelPending` true with `cancel.reason`, `requestedBy`, the round `OPEN`; the second with `cancelledBy`, `cancelledAt` and the round `APPROVED` | api |
| TC-ASO-075-05 | Permission, gate and tenant | Another company's lot; a user without `association_lot.read`; a company without settings; a random id | `GET` as each | `404`; `403`; `409`; `404` | `RESOURCE_NOT_FOUND`; `AUTH_FORBIDDEN` with `params.permission` `association_lot.read`; `ASO_NOT_ENABLED` | api |
| TC-ASO-075-20 | A lot on screen | A sent lot with an unclean return | Open the lot | Screen | The frozen rows, the return's error table by cell, the actions its state allows (`aso.lots.spec.ts`) | e2e |

---
