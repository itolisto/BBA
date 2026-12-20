### UC-ASO-040: Save a quote for an active member

**Goal:** Save the terms of a loan for a member as a quote (`COTIZACION`) that the association can take through the credit workflow, numbered with a folio.

**Description:** Body: UC-ASO-030's (`product`, `amount`, `disbursedOn`, `policy`, `vehicleNote`, `freeRateBps`, `termMonths`, `method`, `fee`, `customInstalments`, `maturity`, `dayBase`; BR-ASO-011..014) plus `memberId` and `purpose` (1-200 characters, the use of the credit). The quote is computed by the same service as the simulation (`AssociationLoanSimulationService`, reused and never copied), so what is saved is what the simulator showed. The member must be `ACTIVO` (`ASO_MEMBER_NOT_ACTIVE`). **A quote is a formal offer, so it needs a rate of the Board:** policy `LIBRE` (a free rate, simulation only) and a band with no rate at the disbursement date are refused `ASO_RATE_NOT_FORMALISABLE` (`params.reason` `FREE_RATE` or `BAND_UNDEFINED`, with `params.band`); every other refusal is the simulation's (`ASO_TERM_OUT_OF_RANGE`, `ASO_SEASON_INVALID`, `ASO_VEHICLE_NOTE_REQUIRED`, `ASO_AMOUNT_BELOW_TERM`, `ASO_INSTALMENT_BELOW_INTEREST`, `ASO_PLAN_SETTLES_EARLY`). The quote stores the frozen terms (`product`, `amount`, `rateBps`, `band`, `policy`, `vehicleNote`, `method`, `termMonths`, `fee`, the overrides, `disbursedOn`, `maturityOn`, `dayBase`, `purpose`), **never the plan**: it is computed again from the terms until the approval stores it (UC-ASO-043, UC-ASO-045). The loan is numbered with its folio `SC-NNNNNN` (BR-ASO-015). `Idempotency-Key` required. The planned date is not checked against today here (a quote may be saved for a date the reception then refuses, UC-ASO-044).

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_loan.create`) |
| Trigger | "Guardar cotización" on the loan simulator, for a member |

**Preconditions:** Permission `association_loan.create`; the member exists in the company.

**Postconditions (Success):** A loan `COTIZACION`, version 1, numbered `SC-NNNNNN`, with its terms and no instalment rows; `association_loan.quote` in the log and the audit (INFO; the detail carries the folio, the member's number, the product, the amount, the rate and the dates, never the purpose).

**Rules:** BR-ASO-003, BR-ASO-011, BR-ASO-012, BR-ASO-013, BR-ASO-014, BR-ASO-015

**Prototype:** V338's association layer (`ASOC338` L42359-42410 the stage and its guard, L42129-42133 and L42232 the numbers, L41989-41996 the rate at the date; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (the plan is exact, the quote stores the terms and never the plan, the folio is a series of the company).

**Counts:** none (a create; the folio is the highest plus one under a lock, not a counter).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loans` with the body and `Idempotency-Key` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body's shape and combination (UC-ASO-030's, plus `memberId` and `purpose`) |
| 3 | System | System locks the member `FOR SHARE` and checks that it is `ACTIVO` (BR-ASO-003) |
| 4 | System | System checks the term or season, takes the band and the rate in force at `disbursedOn`, and computes the plan to check its limits (BR-ASO-011..014); a `LIBRE` policy or a band with no rate is refused (BR-ASO-012) |
| 5 | System | System takes the advisory lock `association.loan:<tenant>` and numbers the quote: the highest folio of the company plus one, no year (BR-ASO-015; Open conflict #55) |
| 6 | System | System inserts the loan `COTIZACION` with the frozen terms, writes the log and the audit event |
| 7 | System | System answers `201` with the loan, its `ETag` and `Location` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors`: UC-ASO-030's (an unknown field, product, method or policy; a term, maturity, day base, fee or override the product or method does not take; an amount of 0 or less; a year outside 2000-2100) and a missing `memberId` or `purpose`, a `purpose` of 0 or over 200 characters |

**E4: Member not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such member, or another company's) |

**E5: Member not active** (at Step 3) `ASO_MEMBER_NOT_ACTIVE` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.status` (`POR_CONFIRMAR` or `INACTIVO`); nothing is stored |

**E6: Term out of range** (at Step 4) `ASO_TERM_OUT_OF_RANGE` (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product`, `params.min` and `params.max` |

**E7: Disbursement outside the season** (at Step 4) `ASO_SEASON_INVALID` (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product` and `params.month` |

**E8: Vehicle without a note** (at Step 4) `ASO_VEHICLE_NOTE_REQUIRED` (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E9: A rate that cannot be formalised** (at Step 4) `ASO_RATE_NOT_FORMALISABLE` (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason` `FREE_RATE` (policy `LIBRE`) or `BAND_UNDEFINED` (the band has no rate at the date, with `params.band`) |

**E10: A plan the limits refuse** (at Step 4) `ASO_AMOUNT_BELOW_TERM, ASO_INSTALMENT_BELOW_INTEREST, ASO_PLAN_SETTLES_EARLY` (BR-ASO-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with the simulation's params (`amount` and `instalments`; `instalment` and `interest`; `instalment`) |

**E11: Same key, another request** (at Step 1) `IDEMPOTENCY_KEY_REUSED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; a replayed identical request answers the first response |

#### Alternative Flows

**A1: A vehicle loan** (at Step 4) (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `VEHICULO` with a note of 1-300 characters: the vehicle band's rate in force at the date; the note is stored with the quote |

**A2: A single-payment product** (at Step 4) (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `BONO14` or `AGUINALDO`: one instalment on the maturity; the quote stores `maturityOn` and `dayBase`, no term |

**A3: Custom instalments** (at Step 4) (BR-ASO-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `customInstalments` are stored as the quote's overrides and replayed by every later computation of the plan; the last instalment still absorbs the difference |


#### API Endpoint

`POST /api/v1/association/loans`: synchronous. Body: UC-ASO-030's plus `{memberId, purpose}`. `Idempotency-Key` required; no `If-Match` (a create). Answers `201` with `ETag` (the version), `Location` and the loan (`LoanResponse`, UC-ASO-043's without the plan and the history). It writes an `audit_event` (`association_loan.quote`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `ASO_MEMBER_NOT_ACTIVE` (422), `ASO_TERM_OUT_OF_RANGE` (422), `ASO_SEASON_INVALID` (422), `ASO_VEHICLE_NOTE_REQUIRED` (422), `ASO_RATE_NOT_FORMALISABLE` (422), `ASO_AMOUNT_BELOW_TERM` (422), `ASO_INSTALMENT_BELOW_INTEREST` (422), `ASO_PLAN_SETTLES_EARLY` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-040-01 | A quote of each product | An `ACTIVO` member; the seeded agreements | `POST` a `FINANCIAMIENTO`, an `EXTRAFINANCIAMIENTO`, a `BONO14` (June) and an `AGUINALDO` (August) quote | `201` each | `COTIZACION`, version 1, `ETag` 1, `Location`; the folio is `SC-NNNNNN`; the terms (rate, band, dates, day base, purpose) are stored; **no instalment row exists**; `GET` UC-ASO-043 computes the plan from the terms | api |
| TC-ASO-040-02 | The folio: no year, one more than the highest, per company | Two companies; a loan with folio `SC-000007` | A quote in each company; two quotes at once (two threads) | `201` | The first company's is `SC-000008`, the second's `SC-000001`; the concurrent quotes get distinct consecutive folios (the advisory lock); a discarded or rejected loan's folio is never reused | api |
| TC-ASO-040-03 | The quote equals the simulation | The same body sent to UC-ASO-030 | The quote, and the simulation | `201`; `200` | The quote's computed plan (UC-ASO-043) equals the simulation's row by row (the one service, never a copy), for each method and with overrides | api |
| TC-ASO-040-04 | A free rate or a band with no rate is not formalised | The middle band has no rate | `LIBRE` with a rate; `TARIFARIO` for an amount in the middle band; `VEHICULO` while the vehicle band has no agreement | `422`; `422`; `422` | `ASO_RATE_NOT_FORMALISABLE` with `params.reason` `FREE_RATE`, then `BAND_UNDEFINED` with `params.band`; no loan row is written | api |
| TC-ASO-040-05 | The member must be `ACTIVO` | Members `POR_CONFIRMAR`, `INACTIVO` and `ACTIVO` | A quote for each | `422`; `422`; `201` | `ASO_MEMBER_NOT_ACTIVE` with `params.status`; nothing stored for the first two | api |
| TC-ASO-040-06 | The simulation's refusals pass through | An `ACTIVO` member | A term of 12 and 61; `BONO14` in August; `VEHICULO` with no note; an amount of 12 cents over 13 instalments; an override under its interest; an override that settles early | `422` each | `ASO_TERM_OUT_OF_RANGE`, `ASO_SEASON_INVALID`, `ASO_VEHICLE_NOTE_REQUIRED`, `ASO_AMOUNT_BELOW_TERM`, `ASO_INSTALMENT_BELOW_INTEREST`, `ASO_PLAN_SETTLES_EARLY`, each with the simulation's params; nothing stored | api |
| TC-ASO-040-07 | Body shape | An `ACTIVO` member | No `memberId`; no `purpose`; a purpose of 201 characters; an unknown field; no body | `400` each | `VALIDATION_FAILED` with the field errors (`MALFORMED_REQUEST` for no body, the platform's rule); nothing stored | api |
| TC-ASO-040-08 | A replayed key | A quote created with a key | The same request and key; the same key with another amount | The first `201`; `422` | The same response and no second loan; `IDEMPOTENCY_KEY_REUSED`; the folio is not consumed twice | api |
| TC-ASO-040-09 | Permission, gate and tenant | A user with `association_loan.read` only; a company without settings; another company | The reader quotes; the administrator of the company without settings quotes; a member of another company is named | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_loan.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND`; nothing stored | api |
| TC-ASO-040-10 | The audit event and the log carry no free text | A quote with a purpose of "text-of-purpose" | Read `audit_event` and the log row of `association_loan.quote` | Rows | The actor, the folio, the member's number, the product, the amount, the rate and the dates are there; the purpose and the vehicle note are in neither | api |
| TC-ASO-040-11 | Save as request on the simulator | An `ACTIVO` member; a plan simulated on screen | Open the simulator, simulate Q 10,000.00 over 24 months, "Guardar como solicitud", choose the member, no purpose, then a purpose | Screen | No plan, no action; a purpose is required; the loan's page opens as a `Cotización` with its folio, the terms and the stored plan; a reader without `association_loan.create` sees no action (`aso.loans.spec.ts`) | e2e |

---
