### UC-ASO-060: Preview the month's lot for HR: the due instalments, exceptions applied, blockers shown

**Goal:** Show what the month's lot of discounts for HR would hold before it is issued: the loans whose next instalment falls due in the month, the amount each is asked for, and what would stop the issue.

**Description:** `GET /api/v1/association/deduction-lots/preview?month=YYYY-MM`. The query parameter `month` is required. Nothing is written and nothing is locked: the answer is what UC-ASO-061 would freeze at this instant, and the issue recomputes it (BR-ASO-024). **The rows** are the `VIGENTE` loans whose next instalment (the one after the instalments taken, from the live plan: the original rows, or the revision of the last extra payment, BR-ASO-023) is due in the month, one row per loan, ordered by the member's name, then the loan's number, then its id: `loanId`, `loanNumber`, `loanVersion`, `memberCode` (the member's employer code), `memberName`, `product`, `instalment`, `dueOn`, `planned` (the plan's instalment), `expected` (the planned amount, or the authorised exception's amount, BR-ASO-028), `exceptionId` (the authorised exception that lowered it, or null), `opening` (the balance), `interest` (the instalment's interest in the live plan, `int_amt`: what the database's guard compares, not the interest still owed) and `arrears`. A row of a loan with arrears carries the warning `ARREARS` in `warnings`; one with an authorised exception, `EXCEPTION_AUTHORISED`. **Not rows:** a loan whose next instalment is due in an **earlier** month (it is collected first) is listed in `skipped` with `reason` `EARLIER_MONTH`; a loan already in another open lot is listed with `reason` `IN_OPEN_LOT`; a loan whose member is not `ACTIVO`, or not yet affiliated at the due date, is listed with `reason` `MEMBER_NOT_ACTIVE`. **What blocks the issue** is answered, not refused: `openLot` (the month's live lot, `id`, `number`, `status`, or null) and `pendingExceptions` (the exceptions of the month still `PENDIENTE`: `id`, `number`, `loanId`, `loanNumber`, `amount`), and `canIssue` is true only when there is no open lot, no pending exception and at least one row. The totals are `rowCount` and `expectedTotal` (cents). `month` is a month from 2000-01 to 2100-12.

| Field | Value |
|---|---|
| Primary Actor | Association operator or reader (`association_lot.read`) |
| Trigger | Opening "Descuentos para RR. HH." and choosing a month |

**Preconditions:** Permission `association_lot.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-024, BR-ASO-028

**Prototype:** V338's association layer (`ASOC338` L41620-41700, the month's lot and its file; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the lot's rows are frozen, the file is the company's file store).

**Counts:** none (the month's rows are read whole, a few hundred at most; the loans `VIGENTE` of the company through the tenant-first status index of `association_loan`, the live plan's next row through the instalment table's loan index; no counter).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-060-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/deduction-lots/preview?month=2026-12` |
| 2 | System | System runs the checks of "Every authenticated request" and validates `month` |
| 3 | System | Reads the company's `VIGENTE` loans with their member, next instalment (the live plan) and any authorised exception of that instalment |
| 4 | System | Sets aside the loans due in an earlier month, in an open lot or of a member who is not active, and keeps the rest as rows with their warnings |
| 5 | System | Reads the month's open lot and its pending exceptions, and sets `canIssue` |
| 6 | System | Answers `200` with the preview |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid month** (at Step 2) `VALIDATION_FAILED` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` (`month` missing (`REQUIRED`), not `YYYY-MM` (`INVALID_FORMAT`), before 2000-01 or after 2100-12 (`OUT_OF_RANGE`), an unknown parameter (`QUERY_PARAM_INVALID`)) |

#### Alternative Flows

**A1: A month with no due instalment** (at Step 4) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with no rows, `rowCount` 0 and `canIssue` false; a lot of no rows is never issued |

**A2: An open lot already holds the month** (at Step 5) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200`: `openLot` names it and `canIssue` is false; the loans in it are listed in `skipped` with `reason` `IN_OPEN_LOT` |


#### API Endpoint

`GET /api/v1/association/deduction-lots/preview`: synchronous. Query `month` (`YYYY-MM`, required). No `Idempotency-Key`, no `If-Match`, no list (the month's rows come whole). Answers `200` with `{month, rows, skipped, pendingExceptions, openLot, rowCount, expectedTotal, canIssue}`.

**Sample Response** `200`

```json
{ "month": "2026-12", "rows": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "memberCode": "E-0001", "memberName": "Asociado de prueba 001",
    "product": "ORDINARIO", "instalment": 4, "dueOn": "2026-12-30", "planned": 450000, "expected": 450000, "exceptionId": null,
    "opening": 1650000, "interest": 13750, "arrears": 0, "warnings": [], "loanVersion": 7 } ],
  "skipped": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000502", "loanNumber": "PR-2026-000013", "memberName": "Asociado de prueba 002", "reason": "EARLIER_MONTH", "dueOn": "2026-11-30" } ],
  "pendingExceptions": [], "openLot": null, "rowCount": 1, "expectedTotal": 450000, "canIssue": true }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-060-01 | The month's rows, an exception applied | Four `VIGENTE` loans: A due in 2026-12, B due in 2026-12 with an authorised exception of Q1,000.00 (planned Q3,000.00), C due in 2027-01, D `PAGADO` | `GET ?month=2026-12` | `200` | Rows A and B only, ordered by member name; B's `expected` 100000 and `planned` 300000 with its `exceptionId` and the warning `EXCEPTION_AUTHORISED`; `expectedTotal` is the sum of `expected`; `canIssue` true; nothing written (no lot, no log row) | api |
| TC-ASO-060-02 | What is set aside | A loan due in 2026-11 (its November instalment still untaken), a loan in an open lot of another month, a loan of a member `INACTIVO`, a loan in arrears due in the month | `GET ?month=2026-12` | `200` | The first is in `skipped` with `EARLIER_MONTH`, the second with `IN_OPEN_LOT`, the third with `MEMBER_NOT_ACTIVE`; the fourth is a row with the warning `ARREARS` and its `arrears` | api |
| TC-ASO-060-03 | What blocks the issue | An `EMITIDO` lot of the month; in another company state a `PENDIENTE` exception due in the month; a month with no due loan | `GET` for each | `200` | `openLot` names the lot and `canIssue` is false; `pendingExceptions` lists the exception and `canIssue` is false; `rowCount` 0 and `canIssue` false | api |
| TC-ASO-060-04 | The month parameter | None | No `month`; `2026-13`; `2026-1`; `1999-12`; `?foo=1` | `400` each | `VALIDATION_FAILED` with `REQUIRED`, `INVALID_FORMAT`, `INVALID_FORMAT`, `OUT_OF_RANGE` and `QUERY_PARAM_INVALID` | api |
| TC-ASO-060-05 | Permission, gate and tenant | A user holding `association_loan.read` only; a company without settings; another company's loans | `GET` as each | `403`; `409`; `200` | `AUTH_FORBIDDEN` with `params.permission` `association_lot.read`; `ASO_NOT_ENABLED`; no foreign loan in the rows or the skipped | api |
| TC-ASO-060-20 | The month's home on screen | Loans due this month, one with an authorised exception | Open "Descuentos para RR. HH.", choose the month | Screen | The rows with the expected amounts, the warnings, what is set aside and the issue button enabled or disabled with the blocker's reason | e2e |

---
