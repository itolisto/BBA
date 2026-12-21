### UC-ASO-078: Get a loan's live plan: the instalments still to come and what is owed

**Goal:** Show a loan's plan as it stands: the original, or the one shortened by an extra payment, with what is taken, owed and still to come.

**Description:** `GET /api/v1/association/loans/{id}/remaining-plan`. The permission is `association_loan.read`. The answer is `{loanId, loanNumber, source, revisedByPaymentId, standing, instalments, owed, totals}`. `source` is `ORIGINAL` (no live extra payment) or `REVISED` (the loan's last live `ABONO_CAPITAL` shortened it: `revisedByPaymentId` names it; voiding that payment brings the original back, BR-ASO-023). `standing` is the loan's `balance`, `interestDue`, `arrears`, `paymentsApplied` and `instalmentsTaken`. `instalments` are the live plan's rows, the original rows up to the instalments taken at the revision and the revised ones after, each with `number`, `dueOn`, `opening`, `interest`, `capital`, `payment`, `closing` and `status`: `TAKEN` (taken and nothing owed), `OWED` (taken, with something unpaid) or `PENDING` (not yet taken). `owed` lists what is unpaid per instalment (`instalment`, `dueOn`, `interest`, `capital`), the arrears' parts. `totals` are the live plan's sums of interest, capital and payments still to come. The original instalments (UC-ASO-043's `plan`) are never changed. A loan not yet `VIGENTE` has no live plan: it answers `409 ASO_LOAN_STATUS_INVALID` (`params.action` `REMAINING_PLAN`). Nothing is written.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_loan.read` |
| Trigger | The loan's "Plan vigente" tab |

**Preconditions:** Permission `association_loan.read`; the loan is `VIGENTE` or `PAGADO`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-022, BR-ASO-023

**Prototype:** V338's association layer (`ASOC338` L41054-41075, L41546-41565, L40990-41015, the loan's payment form and its split; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (an extra payment of the whole balance only with no interest due, the original plan never changed, a settled loan final).

**Counts:** none (one loan; its instalments are read whole).

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-078-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/loans/{id}/remaining-plan` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | Reads the loan, its stored instalments, its last live extra payment's revision rows and its last live payment's owed instalments |
| 4 | System | Answers `200` with the live plan |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Loan not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, another company's, not a UUID) |

**E4: The loan has no live plan** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `REMAINING_PLAN`: a loan before its disbursement, or one never disbursed |

#### Alternative Flows

**A1: A settled loan** (at Step 3) (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with every instalment `TAKEN`, `owed` empty and the standing at zero |


#### API Endpoint

`GET /api/v1/association/loans/{id}/remaining-plan`: synchronous. No body, no `If-Match`, no `Idempotency-Key`, no list. Answers `200` with the live plan.

**Sample Response** `200`

```json
{ "loanId": "0193d0a0-5a00-7a10-8c01-000000000501", "loanNumber": "PR-2026-000012", "source": "REVISED", "revisedByPaymentId": "0193d0a0-6d00-7a10-8c01-000000000803",
  "standing": { "balance": 913750, "interestDue": 0, "arrears": 0, "paymentsApplied": 2, "instalmentsTaken": 4 },
  "instalments": [ { "number": 5, "dueOn": "2027-01-30", "opening": 913750, "interest": 7620, "capital": 442380, "payment": 450000, "closing": 471370, "status": "PENDING" } ],
  "owed": [], "totals": { "interest": 11000, "capital": 913750, "payment": 924750 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-078-01 | The original plan | A loan `VIGENTE` after two instalments taken in full | `GET` | `200` | `source` `ORIGINAL`; the first two instalments `TAKEN`, the rest `PENDING`; the rows equal UC-ASO-043's `plan`; `owed` empty | api |
| TC-ASO-078-02 | After an extra payment | The same loan after an `ABONO_CAPITAL` | `GET` | `200` | `source` `REVISED` naming the payment; the instalment amount kept and fewer instalments to come; each period's interest on its opening balance, half-up; the last row closes at zero; UC-ASO-043's `plan` unchanged; voiding the extra payment brings back `ORIGINAL` | api |
| TC-ASO-078-03 | What is owed | A loan with an instalment paid in part and the next taken by a lot | `GET` | `200` | `OWED` on the instalments with something unpaid, `owed` lists their interest and capital oldest first, `standing.arrears` equals the sum; the next instalment is the plan's, not higher | api |
| TC-ASO-078-04 | A loan with no live plan | A loan `AUTORIZADO`; a loan `COTIZACION` | `GET` | `409` | `ASO_LOAN_STATUS_INVALID` with `params.action` `REMAINING_PLAN` | api |
| TC-ASO-078-05 | Permission, gate and tenant | Another company's loan; a user without `association_loan.read`; a company without settings | `GET` as each | `404`; `403`; `409` | `RESOURCE_NOT_FOUND`; `AUTH_FORBIDDEN` with `params.permission` `association_loan.read`; `ASO_NOT_ENABLED` | api |
| TC-ASO-078-20 | The live plan on screen | A loan after an extra payment | Open the loan's "Plan vigente" | Screen | The shortened plan with its owed instalments marked, beside the original (`aso.payments.spec.ts`) | e2e |

---
