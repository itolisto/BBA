### UC-ASO-086: The HR deduction summary of a month: lot results by member, with differences and reasons

**Goal:** Show, for one month, what the association asked HR to deduct and what HR took, member by member, with the differences and the reasons.

**Description:** `GET /api/v1/association/deduction-lots/summary?month=`. The permission is `association_lot.read`. `month` is required, `YYYY-MM` from 2000-01 to 2100-12. The answer is `{month, lots, totals}`. `lots` are the month's lots **but the cancelled ones** (`ANULADO` did nothing), by number. Each lot: `id`, `number`, `status` (`EMITIDO`, `ENVIADO`, `APLICADO`), `source`, `sentReference`, `appliedAt`, `expectedTotal`, `deductedTotal` and `rows` (ordered by the member's employer code, then the loan's number, then the loan's id): `loanId`, `loanNumber`, `memberCode`, `memberName`, `expected`, `deducted`, `difference` (`deducted - expected`) and `reason`, `exceptionId`. **Where the figures come from, recomputing nothing:** `expected` is the lot's frozen row; for an `APLICADO` lot (`source` `APPLIED`) `deducted` and `reason` are its `LOTE` payments' stored `amount` and `reason` (BR-ASO-026); for an `ENVIADO` lot with a return and not applied yet (`source` `RETURN`) they are the lot's last return's stored deductions; an `EMITIDO` lot, or one with no usable return, has `source` `NONE` and null deductions. `totals` are the sums over the **applied** lots only (`expected`, `deducted`, `difference`, `rowsWithDifference`; the expected of every lot is in each lot's `expectedTotal`). Nothing is written.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_lot.read` |
| Trigger | The "Resumen para RR. HH." tab inside "Descuentos para RR. HH." |

**Preconditions:** Permission `association_lot.read`; the company is an association.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-026

**Prototype:** V338's HR summary inside "Descuentos para RR. HH." (`ASOC338` hrRows L41945-41964, hrFile L41974-41978 and the screen L41658, checked 2026-12-20; the list cites L41847-41865, which is the payroll file's apply). **Deliberate:** read from the lot's frozen rows and the stored payments, never recomputed; cancelled lots are out.

**Counts:** none (a month holds a lot or two; their rows are read whole).

**Implementation Status:** Backend built (T-ASOC S6 stage 2, 2026-12-20): controller, service, api tests `TC-ASO-086-*`. Web pending.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/deduction-lots/summary?month=2026-12` |
| 2 | System | System runs the checks of "Every authenticated request" and reads `month` |
| 3 | System | Reads the month's lots, their frozen rows, their `LOTE` payments or their last return's deductions |
| 4 | System | Answers `200` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: A bad month** (at Step 2) `VALIDATION_FAILED` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with a field error on `month`: `REQUIRED`, `INVALID_FORMAT` or `OUT_OF_RANGE` (as UC-ASO-060) |

**E4: Another parameter** (at Step 2) [api] `QUERY_PARAM_INVALID` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` |

#### Alternative Flows

**A1: A month with no lot** (at Step 3) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with no lots and zero totals |

**A2: A lot not applied yet** (at Step 3) (BR-ASO-025)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `source` `RETURN` with the last return's deductions, or `NONE`; its rows do not enter `totals` |

#### API Endpoint

`GET /api/v1/association/deduction-lots/summary?month=`: synchronous. No body, no `If-Match`, no `Idempotency-Key`. Not a paged list: the lots by number, the rows by member code, loan number and id. The literal path beats the lot's `{id}`. Answers `200`.

**Sample Response** `200` (invented data)

```json
{ "month": "2026-12",
  "lots": [ { "id": "0193d0a0-6d00-7a10-8c01-000000000701", "number": "RH-2026-000001", "status": "APLICADO", "source": "APPLIED", "sentReference": "OFICIO-1",
              "appliedAt": "2026-12-18T15:00:00Z", "expectedTotal": 223000, "deductedTotal": 203000,
              "rows": [ { "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000001", "memberCode": "E-1", "memberName": "Asociado demo 1",
                          "expected": 112000, "deducted": 92000, "difference": -20000, "reason": "Descuento parcial en planilla", "exceptionId": null } ] } ],
  "totals": { "expected": 223000, "deducted": 203000, "difference": -20000, "rowsWithDifference": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `VALIDATION_FAILED` (400), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-086-01 | An applied lot | A lot applied with one short deduction and one zero deduction | `GET ?month=` | `200` | `source` `APPLIED`; each row's `expected` is the frozen row, `deducted` and `reason` the payment's, `difference` their gap; `totals` equal the payments' sums; `rowsWithDifference` 2 | api |
| TC-ASO-086-02 | A lot with a return, not applied | A sent lot with a clean return | `GET` | `200` | `source` `RETURN`, the return's deductions; `totals` are zero | api |
| TC-ASO-086-03 | An issued lot and a cancelled one | An `EMITIDO` lot; a lot `ANULADO` in another month | `GET` | `200` | `source` `NONE`, null deductions; the cancelled lot is absent | api |
| TC-ASO-086-04 | Ordering | Three members in one lot | `GET` | `200` | Rows by member code, then loan number | api |
| TC-ASO-086-05 | Bad month | None | none; `2026-13`; `1999-01`; `?foo=1` | `400` | `VALIDATION_FAILED` with the field code on `month`; `QUERY_PARAM_INVALID` | api |
| TC-ASO-086-06 | Permission, gate and tenant | A user without `association_lot.read`; a company without settings; another company's lot | `GET` as each | `403`; `409`; empty | `AUTH_FORBIDDEN` with `params.permission` `association_lot.read`; `ASO_NOT_ENABLED`; no row of another company | api |
| TC-ASO-086-20 | The summary on screen | An applied lot | Open the HR summary of the month | Screen | The rows with their differences and reasons (`aso.hr.spec.ts`; web pending) | e2e |

---
