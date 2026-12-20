### UC-ASO-041: Change a quote

**Goal:** Change the terms of a quote while it is still a quote, recomputing what the member would pay, without making a new folio.

**Description:** Merge patch of UC-ASO-040's body (every field optional, an absent one keeps its value): `product`, `amount`, `disbursedOn`, `policy`, `vehicleNote`, `termMonths`, `method`, `fee`, `customInstalments`, `maturity`, `dayBase`, `freeRateBps` (refused with `LIBRE` as the quote is) and `purpose`; **`memberId` cannot change** (a field the endpoint does not accept is `VALIDATION_FAILED` `UNKNOWN_FIELD`). Only while the loan is `COTIZACION` (`ASO_LOAN_STATUS_INVALID`, `params.status`, `params.action` `UPDATE`): from `EN_APROBACION` on the terms are immutable and a changed need is a new request (BR-ASO-015). The terms are validated and recomputed together by the quote's service (UC-ASO-040: the same refusals, the rate and band taken again at the possibly new date and amount); the member must still be `ACTIVO`. `If-Match` required. The folio stays.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_loan.create`) |
| Trigger | "Guardar cambios" on a quote |

**Preconditions:** Permission `association_loan.create`; the loan is `COTIZACION`; the version the client read.

**Postconditions (Success):** The loan holds the new terms, version one higher; `association_loan.update` in the log and the audit (INFO; the detail carries the folio and the fields that changed, never the values of `purpose` or `vehicleNote`).

**Rules:** BR-ASO-003, BR-ASO-011, BR-ASO-012, BR-ASO-013, BR-ASO-014, BR-ASO-015

**Prototype:** V338's association layer (`ASOC338` L42359-42410 the stage and its guard, L42129-42133 and L42232 the numbers, L41989-41996 the rate at the date; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (the plan is exact, the quote stores the terms and never the plan, the folio is a series of the company).

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `PATCH /api/v1/association/loans/{id}` with the fields to change and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body's shape |
| 3 | System | System locks the loan `FOR NO KEY UPDATE` and checks the version and that it is `COTIZACION` |
| 4 | System | System locks the member `FOR SHARE` and checks that it is still `ACTIVO` |
| 5 | System | System merges the terms and runs the quote's checks and the plan's limits (UC-ASO-040 steps 4; BR-ASO-011..014) |
| 6 | System | System updates the loan, writes the log and the audit event |
| 7 | System | System answers `200` with the loan and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors`: UC-ASO-040's, an unknown field, `memberId`, an empty patch |

**E5: Loan not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, or another company's) |

**E6: Not a quote** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `UPDATE` |

**E7: Member not active** (at Step 4) `ASO_MEMBER_NOT_ACTIVE` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.status` |

**E8: Term out of range** (at Step 5) `ASO_TERM_OUT_OF_RANGE` (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product`, `params.min` and `params.max` |

**E9: Disbursement outside the season** (at Step 5) `ASO_SEASON_INVALID` (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product` and `params.month` |

**E10: Vehicle without a note** (at Step 5) `ASO_VEHICLE_NOTE_REQUIRED` (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E11: A rate that cannot be formalised** (at Step 5) `ASO_RATE_NOT_FORMALISABLE` (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason` `FREE_RATE` or `BAND_UNDEFINED` (and `params.band`) |

**E12: A plan the limits refuse** (at Step 5) `ASO_AMOUNT_BELOW_TERM, ASO_INSTALMENT_BELOW_INTEREST, ASO_PLAN_SETTLES_EARLY` (BR-ASO-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with the simulation's params |

#### Alternative Flows

**A1: A change of product** (at Step 5) (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Changing `product` takes the new product's fields: the fields the new product does not take (a term for a single payment) must be sent as `null` or the change is `VALIDATION_FAILED` `NOT_ALLOWED_VALUE` |

**A2: A change of amount or date** (at Step 5) (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The band and the rate are taken again at the new amount and date; the stored `rateBps` and `band` follow |


#### API Endpoint

`PATCH /api/v1/association/loans/{id}`: synchronous. Body: any of UC-ASO-040's fields but `memberId`, merge patch (`JsonBody`). `If-Match` required (the loan's version); no `Idempotency-Key` (replayed with the old version it answers `412`). Answers `200` with `ETag` and the loan. It writes an `audit_event` (`association_loan.update`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409), `ASO_MEMBER_NOT_ACTIVE` (422), `ASO_TERM_OUT_OF_RANGE` (422), `ASO_SEASON_INVALID` (422), `ASO_VEHICLE_NOTE_REQUIRED` (422), `ASO_RATE_NOT_FORMALISABLE` (422), `ASO_AMOUNT_BELOW_TERM` (422), `ASO_INSTALMENT_BELOW_INTEREST` (422), `ASO_PLAN_SETTLES_EARLY` (422), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-041-01 | Change a quote's terms | A `COTIZACION` loan of 10 000 000 cents at the first band | `PATCH` the amount to 10 100 001 and the term to 36 | `200` | The folio is the same; the band is `MAYOR_101K` and the rate its agreement's; the version is 2; UC-ASO-043 computes the plan of the new terms; `association_loan.update` audited with the changed field names | api |
| TC-ASO-041-02 | The member cannot change; an empty patch | A quote | `memberId` in the body; `{}` | `400` | `VALIDATION_FAILED` with `UNKNOWN_FIELD` on `memberId`; an empty patch is refused | api |
| TC-ASO-041-03 | Only a quote changes | Loans `EN_APROBACION`, `APROBADO`, `RECHAZADO`, `DESCARTADO` (reached through UC-ASO-044, 045, 046 and 058) | `PATCH` each | `409` each | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `UPDATE`; the terms unchanged | api |
| TC-ASO-041-04 | The quote's refusals apply again | A quote | A term of 61; `LIBRE`; a vehicle policy with no note; an amount in the middle band; an override under its interest; a member made `INACTIVO` since | `422` each | The same codes as UC-ASO-040 (`ASO_TERM_OUT_OF_RANGE`, `ASO_RATE_NOT_FORMALISABLE`, `ASO_VEHICLE_NOTE_REQUIRED`, `ASO_INSTALMENT_BELOW_INTEREST`, `ASO_MEMBER_NOT_ACTIVE`); the loan unchanged | api |
| TC-ASO-041-05 | Version | A quote | A stale `If-Match`; no `If-Match`; the same patch twice with the first answer's `ETag` | `412`; `428`; `200` then `412` | `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; the second patch with the old version is stale | api |
| TC-ASO-041-06 | Permission, gate, tenant | A reader; a company without settings; another company's loan | `PATCH` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_loan.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-041-07 | The audit event carries no free text | A quote whose purpose and note change | Read the audit event and the log row | Rows | The names of the changed fields and the folio; not the values of the purpose nor the note | api |
| TC-ASO-041-08 | Change the terms and discard on screen | A quote of the operator | "Modificar condiciones" with a new amount; a term of 61; a change by another person in between; "Descartar" | Screen | The amount and plan change with the folio kept and an `association_loan.update` event; the refusal shows in the dialog; the stale save reloads with a notice; the discarded quote is read-only (`aso.loans.spec.ts`) | e2e |

---
