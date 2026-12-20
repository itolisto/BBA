### UC-ASO-030: Simulate a loan

**Goal:** Show the plan a loan would have (every instalment's date, interest, capital, payment and balance) for a product, an amount, a date, a term and a method, without storing anything.

**Description:** Body: `product` (`FINANCIAMIENTO`, `EXTRAFINANCIAMIENTO`, `BONO14`, `AGUINALDO`; BR-ASO-011), `amount` (cents, above 0), `disbursedOn` (`YYYY-MM-DD`, the year 2000 to 2100), `policy` (`TARIFARIO`, `VEHICULO` or `LIBRE`; BR-ASO-012), `vehicleNote` (1-300 characters; required by `VEHICULO`), `freeRateBps` (0-10 000; required by, and only with, `LIBRE`) and, by product:
- the two instalment products: `termMonths` (13-60 for `FINANCIAMIENTO`, 1-12 for `EXTRAFINANCIAMIENTO`), `method` (`ANTICIPADA`, `VENCIDA`, `CAPITAL_UNIFORME`, `PLAN_VARIABLE`), `fee` (cents, above 0; required by, and only with, `PLAN_VARIABLE`) and `customInstalments` (optional `[{number, payment}]`, any instalment from 1 to the term less one, payment in cents above 0: BR-ASO-013's override, valid in every method);
- the two single-payment products: `maturity` (optional; after `disbursedOn`; by default the next 14 July for `BONO14`, 15 December of the year for `AGUINALDO`) and `dayBase` (360 or 365, 365 by default); `method` is `UNICO` or absent; no term, no fee, no overrides.

The rate is, for `TARIFARIO`, the rate in force at `disbursedOn` of the band the amount falls in; for `VEHICULO`, of the vehicle band; for `LIBRE`, `freeRateBps` (BR-ASO-010, BR-ASO-012). The plan is the exact amortisation of BR-ASO-013, refused where BR-ASO-014 says. Answer: `product`, `method`, `policy`, `band` (null for `LIBRE`), `rateBps`, `rateSource` (`AGREEMENT` or `FREE`), `formalisable` (false for `LIBRE`), `amount`, `disbursedOn`, `termMonths` (null for a single payment), `maturity` (the last instalment's date), `dayBase` (null for an instalment product), `instalments` (`number`, `dueOn`, `opening`, `interest`, `capital`, `payment`, `closing`, in order) and `totals` (`capital`, `interest`, `payments`). Read-only: no `Idempotency-Key`, no audit event (nothing is stored).

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | "Simular" on the loan simulator ("Simulador de préstamos") |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-010, BR-ASO-011, BR-ASO-012, BR-ASO-013, BR-ASO-014

**Prototype:** V338's association layer (`ASOC338` L40828-40869, L40845-40850, L41989-41996, the list `docs/decisions/lists/v338/T-ASOC.md`, "S3: Loan engine and simulator"): ported with the deliberate changes of its "V338 parity notes" (the exact amortisation replaces V338's floating point, a plan may differ by a cent).

**Counts:** none (a calculation).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loan-simulations` with the product, amount, date, term, method and policy |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body's shape and combination (BR-ASO-011, BR-ASO-014) |
| 3 | System | System checks the term or the disbursement season of the product (BR-ASO-011) |
| 4 | System | System takes the band and the rate in force at the disbursement date (or the free rate; BR-ASO-012) |
| 5 | System | System computes the plan in exact arithmetic and checks the plan's limits (BR-ASO-013, BR-ASO-014) |
| 6 | System | System answers `200` with the rate, its source and whether it can be formalised, the instalments and the totals |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-ASO-011, BR-ASO-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors`: an unknown field, product, method or policy; a method the product does not take; a term, maturity, day base, fee or override the product or method does not take or that is out of its bounds; a `maturity` not after `disbursedOn`; an amount of 0 or less; a free rate outside 0-10 000 or with another policy; a disbursement year outside 2000-2100 |

**E4: Term out of range** (at Step 3) `ASO_TERM_OUT_OF_RANGE` (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product`, `params.min` and `params.max` (months) |

**E5: Disbursement outside the season** (at Step 3) `ASO_SEASON_INVALID` (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product` and `params.month` (1-12) of the disbursement date |

**E6: Vehicle without a note** (at Step 4) `ASO_VEHICLE_NOTE_REQUIRED` (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, nothing computed (`VEHICULO` with no note, or a blank one) |

**E7: The band has no rate** (at Step 4) `ASO_RATE_UNDEFINED` (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.band` (`TRAMO_100K_101K`, say): the tariff has no rate at the disbursement date, so only `LIBRE` simulates |

**E8: Amount below the term** (at Step 5) `ASO_AMOUNT_BELOW_TERM` (BR-ASO-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.amount` and `params.instalments`: the amount is under one cent for each instalment |

**E9: An instalment below its interest** (at Step 5) `ASO_INSTALMENT_BELOW_INTEREST` (BR-ASO-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.instalment` (its number) and `params.interest` (cents): a given fee or an override pays less than the period's interest |

**E10: A plan that settles early** (at Step 5) `ASO_PLAN_SETTLES_EARLY` (BR-ASO-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.instalment` (its number): the instalment would clear the balance before the term |

#### Alternative Flows

**A1: A free rate** (at Step 4) (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `policy` `LIBRE`: the rate is `freeRateBps` (0 allowed: the plan then costs no interest), `band` is null, `rateSource` is `FREE` and `formalisable` is false; a band with no rate simulates this way. Saving a quote with it is refused in S4 with `ASO_RATE_NOT_FORMALISABLE` (UC-ASO-040) |

**A2: A vehicle loan** (at Step 4) (BR-ASO-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `policy` `VEHICULO` with a note: the vehicle band's rate in force at the disbursement date, whatever the amount |

**A3: A single payment** (at Step 5) (BR-ASO-011, BR-ASO-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `BONO14` or `AGUINALDO`: one instalment on the maturity (the default one when none is given), its interest on the days from disbursement over `dayBase` |

**A4: Custom instalments** (at Step 5) (BR-ASO-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `customInstalments` replaces the payment of the instalments named; the last instalment stays the balance plus its interest and absorbs the difference |

#### API Endpoint

`POST /api/v1/association/loan-simulations`: synchronous; a calculation, so no `Idempotency-Key` and no `If-Match`; no list, so no sort, pagination or filter. Body: `{product, amount, disbursedOn, termMonths?, method?, policy, vehicleNote?, freeRateBps?, fee?, customInstalments?, maturity?, dayBase?}`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_TERM_OUT_OF_RANGE` (422), `ASO_SEASON_INVALID` (422), `ASO_VEHICLE_NOTE_REQUIRED` (422), `ASO_RATE_UNDEFINED` (422), `ASO_AMOUNT_BELOW_TERM` (422), `ASO_INSTALMENT_BELOW_INTEREST` (422), `ASO_PLAN_SETTLES_EARLY` (422), `VALIDATION_FAILED` (400).

#### Test Cases

TC-ASO-030-01..08 are the engine's tests (`association.loan.Amortisation`, `AmortisationTest`, built with commit 4a040aaa); 09 onwards are the endpoint's, built in S3 stage 2.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-030-01 | The plans equal the independent exact computation row by row | Golden plans of the five methods computed apart in rational arithmetic | Each golden plan's spec | The same rows | Every row's due date, opening, interest, capital, payment and closing equal the independent figures | api |
| TC-ASO-030-02 | Day base 365 and 360 change a single payment's interest | One single payment at the same rate and dates | Base 365; base 360 | Different interest | The interest is half-up(capital x bps x days / (base x 10 000)): 556 164 on 365 and the 360 figure, differing by the days over the base | api |
| TC-ASO-030-03 | The capital sums to the principal and the books balance on seeded random plans | Seeded random plans of every method | Each plan | Plans | The capital sums to the principal; opening + interest - payment = closing on every row; the last closing is 0; every figure is an integer of cents | api |
| TC-ASO-030-04 | The last instalment absorbs the difference within the rounding bound | Seeded random level plans of 13 to 60 instalments | Each plan | Plans | The last payment is the balance plus its interest and differs from the level instalment only by the accumulated rounding | api |
| TC-ASO-030-05 | Due dates are the disbursement day each month; month-ends stay month-ends | Starts on 31 January, 30 August, a leap day | Instalments 1, 2, 18 and more | Dates | 31 January gives 28 February then 31 March; 30 August 2026 gives 29 February 2028 at the eighteenth; a start on the 15th falls on the 15th | api |
| TC-ASO-030-06 | The plans BR-ASO-014 refuses | Q10,000.00 at 1450 bps over 24 instalments | An override under its interest; an override that settles early; an amount under one cent an instalment | Refused | The reasons `INSTALMENT_BELOW_INTEREST` (with the instalment's number and its interest), `PLAN_SETTLES_EARLY` and `AMOUNT_BELOW_TERM` | api |
| TC-ASO-030-07 | Malformed specs are refused | Valid base plans | A term of 0; a maturity on an instalment plan; a single payment with a term, a fee or overrides, or maturity not after disbursement; a day base of 300; a fee on a level method or none on `PLAN_VARIABLE`; an override of the last instalment or of 0 | Refused | The reason `SPEC_INVALID` each time; no plan | api |
| TC-ASO-030-08 | A rate of zero costs no interest | A level plan of Q9,999.99 at 0 bps | The plan | Plan | Every interest is 0; the payments sum to the principal; the last instalment absorbs the cents of the principal over the term | api |
| TC-ASO-030-09 | Permission, session and gate | A user without `association_member.read`; a company with no settings | The request as each | `403`; `409` | `AUTH_FORBIDDEN` with `params.permission`; `ASO_NOT_ENABLED` for the administrator too; nothing is stored | api |
| TC-ASO-030-10 | The band follows the amount, at the rate in force at the disbursement date | Agreements: `HASTA_100K` 1450 from 2026-01-01, `MAYOR_101K` 1600 from 2026-03-01, the middle band and the vehicle band with none (the seed) | `TARIFARIO` for 10 000 000, 10 000 001, 10 100 000 and 10 100 001 cents at 2026-06-01; the first amount at 2025-12-31 and at 2026-01-01 | `200`; `422`; `422`; `200`; `422`; `200` | `HASTA_100K` at 1450 and `MAYOR_101K` at 1600 with `rateSource` `AGREEMENT` and `formalisable` true; the two middle amounts are `TRAMO_100K_101K` and answer `ASO_RATE_UNDEFINED` with `params.band`; before the first agreement `ASO_RATE_UNDEFINED` | api |
| TC-ASO-030-11 | `VEHICULO` needs a note | The vehicle band has an agreement | `VEHICULO` without a note, with a blank one, with a note | `422`; `422`; `200` | `ASO_VEHICLE_NOTE_REQUIRED`; the vehicle band's rate whatever the amount | api |
| TC-ASO-030-12 | A band with no rate cannot be formalised but `LIBRE` simulates | The middle band has no rate | `TARIFARIO` for 10 050 000; `LIBRE` with `freeRateBps` 1200 for the same; `LIBRE` with 0; `LIBRE` with 10 001; `TARIFARIO` with a `freeRateBps` | `422`; `200`; `200`; `400`; `400` | `ASO_RATE_UNDEFINED`; `rateSource` `FREE`, `band` null, `formalisable` false; zero interest; `VALIDATION_FAILED` | api |
| TC-ASO-030-13 | The term's range, per product | none | `FINANCIAMIENTO` of 12 and 61 months; `EXTRAFINANCIAMIENTO` of 0 and 13; the bounds 13 and 60, 1 and 12 | `422` for each out-of-range term; `200` for the bounds | `ASO_TERM_OUT_OF_RANGE` with `params.product`, `min` and `max`; the bounds are in | api |
| TC-ASO-030-14 | The single payments' season and maturity | none | `BONO14` disbursed in August and in December; `AGUINALDO` in March and in July; no maturity; a maturity before the disbursement; base 360 and 365; base 300 | `422` for August and March; `200`; `400`; `200`; `400` | `ASO_SEASON_INVALID` with `params.month`; the default maturity is the next 14 July (a December disbursement gives 14 July of the next year) and 15 December of the same year; one instalment of the capital; the 360 interest differs from the 365 | api |
| TC-ASO-030-15 | A custom instalment below its interest | `FINANCIAMIENTO` Q10,000.00 at 1450 bps, 24 months | An override of instalment 2 of 10 000 cents; a `PLAN_VARIABLE` fee under the first interest | `422`; `422` | `ASO_INSTALMENT_BELOW_INTEREST` with `params.instalment` and `params.interest` | api |
| TC-ASO-030-16 | A plan that settles early, an amount under the term | none | An override that clears the balance at instalment 3 of 24; an amount of 12 cents over 13 instalments | `422`; `422` | `ASO_PLAN_SETTLES_EARLY` with `params.instalment`; `ASO_AMOUNT_BELOW_TERM` | api |
| TC-ASO-030-17 | Overrides in every method; the last absorbs | A plan of each of the four instalment methods | One override in each | `200` | The overridden payment is as given; the last instalment is the balance plus its interest; the capital still sums to the principal | api |
| TC-ASO-030-18 | Body, year, tenant | Another company has its own agreements | An unknown field; no body; the year 1999 and 2101; the same request as a user of another company | `400`; `400`; `400`; `200` | `VALIDATION_FAILED`; `MALFORMED_REQUEST` for no body (the platform's rule, `API_CONVENTIONS.md`); `VALIDATION_FAILED`; the rates read are the caller's company's alone; nothing is stored | api |
| TC-ASO-030-19 | The simulator on screen | The seeded agreements | Open "Simulador de préstamos", type an amount, a date and a term, choose a method and "Simular" | Screen | The plan table (due date, interest, capital, payment, balance) and the totals; the amount's band and rate shown; changing the method recomputes (`aso.simulator.spec.ts`) | e2e |
| TC-ASO-030-20 | The glossary disclosure | The simulator open | Open "Glosario" | Screen | V338's nine terms (capital, interés, anualidad, vencida u ordinaria, anticipada, valor presente, valor futuro, plan variable, pago único) explained; closes without changing the plan (`aso.simulator.spec.ts`) | e2e |
| TC-ASO-030-21 | The rate hint and a band with no rate | The middle band has no rate | An amount in the middle band; "Tasa libre" with a rate | Screen | A hint "Tasa por definir: solo simulación" and the policy `LIBRE` offered; the plan with the free rate says "No formalizable"; a vehicle loan asks for its note (`aso.simulator.spec.ts`) | e2e |

---
