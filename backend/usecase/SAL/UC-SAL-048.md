### UC-SAL-048: Set a sale's payroll instalment plan

**Goal:** The commercial manager lengthens an associate's instalment plan or makes it start later.

**Description:** Slice 20f (designed 2026-12-11, BR-PRL-034, BR-PRL-014). A plan has 5 to 24 instalments and never fewer than 5 (R-19 a); it is never shortened below the instalments already deducted plus one while a balance remains, and its first period moves only while nothing has been deducted, never before the first pay period ending after the sale. The next run's deduction follows it (`StoreCreditDeductions.due`). A plan never changes the sale's total, entry or DTE.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Cambiar plan" on a row of "Cuotas de nómina" or on the sale's page |

**Preconditions:** Permission `customer.approve`; the sale a `SOCIO`'s `CREDITO` sale with a plan, not `ANULADA`.

**Postconditions (Success):** The plan changed, `set_by` the person; the sale's version one higher; an `audit_event` `sale.payroll_plan` (INFO, the plan before and after).

**Rules:** BR-PRL-034, BR-PRL-014, BR-APR-005

**Prototype:** V231 "Cuotas de nómina" (L28406-28505): any number of instalments typed, no check.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the number of instalments and, while nothing is deducted, the first pay period; saves |
| 2 | Web | Sends `PUT /api/v1/sales/{id}/payroll-plan` with `{ instalments, firstPeriodEnd }` and `If-Match` the plan's version (the `version` of UC-SAL-047's item) |
| 3 | System | Validates the body (E2); locks the sale `FOR NO KEY UPDATE`; checks it has a plan and may change (E4), then compares the plan's version (E5) |
| 4 | System | Checks the plan's bounds against the deductions so far (E3); writes the plan, its version one up (the sale row itself never changes, its guard allows only status and FEL transitions) and the audit event |
| 5 | System | Answers `200` with UC-SAL-047's item for the sale and the plan's new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `customer.approve` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `instalments` `REQUIRED`, `INVALID_FORMAT` (not an integer); `firstPeriodEnd` `INVALID_FORMAT`; an unknown field `UNKNOWN_FIELD` |

**E3: A plan outside its bounds** (at Step 4) `SAL_PAYROLL_PLAN_INVALID` (BR-PRL-034, BR-PRL-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.min` and `params.max`: fewer than 5 or more than 24 instalments, fewer than those deducted plus one while a balance remains, a first period changed after a deduction, or one that is not a pay period's end after the sale date |

**E4: Not a plan's sale** (at Step 3) `SAL_STATUS_INVALID` (BR-PRL-034)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`: an `ANULADA` sale (or one whose void is pending), or a sale with no plan (not a `SOCIO`'s credit sale) |

**E5: Version or not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

**A1: A sale paid off** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale with no balance left keeps its plan as it is: any change is `SAL_PAYROLL_PLAN_INVALID` (nothing is due) |

#### API Endpoint

`PUT /api/v1/sales/{id}/payroll-plan` with `{ "instalments": 8, "firstPeriodEnd": "2026-12-31" }`: synchronous. **`If-Match` required:** the plan's version (the item's `version`; the plan carries its own, the sale's row cannot change).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `SAL_PAYROLL_PLAN_INVALID` (422), `SAL_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-048-01 | Lengthened and postponed | A plan of 5, nothing deducted | 8 instalments from the next period; then 6 | `200` each | The next instalment the balance over 8, then 6; two `sale.payroll_plan` events | api |
| TC-SAL-048-02 | Bounds (E3) | A plan of 6 with 3 deducted | 4; 25; 3; the first period moved; a date that is no period's end | `422 SAL_PAYROLL_PLAN_INVALID` each, `min` 5 and `max` 24 | Nothing changed | api |
| TC-SAL-048-03 | Status, version, permission, tenancy | A voided sale; a cash sale; a plan edited once since it was read | Each; `If-Match: "2"`; none; as `VENTAS_AUX`; company B's sale | `409` twice; `412`; `428`; `403`; `404` | | api |
| TC-SAL-048-04 | A sale with a deduction is not voided (UC-SAL-004 E18) | A credit sale deducted by an approved run | Void the sale (another person); void the run; void the sale | `409 SAL_SALE_HAS_PAYROLL_DEDUCTION`; `200`; `200` | The certifier not asked the first time; the database refuses the void request as the owner role while the deduction is live | api |
| TC-SAL-048-05 | On screen | The demo associate's sale | The commercial manager "Cambiar plan" to 8 | The row's "Cuotas pendientes" 8 | | e2e |
