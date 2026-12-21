# BR-ASO: The solidarity association's member services

The association's own business (ADR-0030, V338:Q1): members, payroll deduction instructions, the Board's rates, the authorisation matrix; later slices add savings, credit and releases. Written for slice T-ASOC S1 (2026-12-19), extended for S2 (savings, BR-ASO-007..009), S3 (the loan simulator, BR-ASO-011..014) and S4's first stage (the credit workflow up to the approval and the pagaré's issue, BR-ASO-015, BR-ASO-017, BR-ASO-018; the release's and the disbursement's rules come with its later stages); every rule is **Draft** but BR-ASO-013, which the user decided (V338:Q9); **the accountant and the Board: pendiente** (the limit, the default accounts and the rates are provisional). The association's chart is BR-COA-001's `OWN` scheme.

### BR-ASO-001: A company is an association when it has settings
| Field | Value |
|---|---|
| Statement | A company is an association when it has association settings (the row's presence enables the module). Without them every association endpoint but UC-ASO-001 answers `ASO_NOT_ENABLED` (409), the administrator included; UC-ASO-001 answers 200 with `enabled: false`. |
| Source | V338:Q1 (user, 2026-12-19, the association as a module of this system); ADR-0030, "The gate". |
| Status | Draft |
| Enforced by | UC-ASO-001..014 (E2) |
| Related / Conflicts | BR-APR-005 (the permission is checked first: the answer for a user without it is 403) |
| Last reviewed | 2026-12-19 |

### BR-ASO-002: Default accounts of the association's operations
| Field | Value |
|---|---|
| Statement | Each association operation posts to its default account unless the poster changes it (from the slice that posts); a default is an active posting account of the company's chart, one per operation key (`SAVINGS_ORDINARY`, `SAVINGS_EXTRAORDINARY`, `EMPLOYER_CONTRIBUTION`, `EMPLOYER_RECEIVABLE`, `LOAN_FINANCIAMIENTO`, `LOAN_EXTRAFINANCIAMIENTO`, `LOAN_BONO14`, `LOAN_AGUINALDO`, `INTEREST_INCOME`). **Provisional**, for the accountant. |
| Source | T-ASOC list (V338 lane §2); ASOC338 L42264-42281 |
| Status | Draft |
| Enforced by | UC-ASO-001, UC-ASO-002, UC-ASO-053 (the receivable default of a disbursement), UC-ASO-080, UC-ASO-081 (the posting's defaults; S6) |
| Related / Conflicts | BR-COA-007 (a system role's account) |
| Last reviewed | 2026-12-19 |

### BR-ASO-003: The association's members
| Field | Value |
|---|---|
| Statement | The employer's code is unique in the company, and so is the legacy code when given. `ACTIVO` needs an affiliation date between the hire date and today; `INACTIVO` needs a leaving date from the affiliation date to today; a leaving date only on an `INACTIVO` member. A member is numbered `ASO-NNNNNN`, one more than the company's highest (the number has no year: Open conflict #55 against BR-NUM-002, decided provisionally under V338:Q6). Quotes and requests need an `ACTIVO` member. |
| Source | ASOC338 L40658-40666, L41030; V338:Q6 |
| Status | Draft |
| Enforced by | UC-ASO-003, UC-ASO-004, UC-ASO-005, UC-ASO-006, UC-ASO-040, UC-ASO-041, UC-ASO-044, UC-ASO-050 (the second signature) |
| Related / Conflicts | BR-NUM-002 (Confirmed; conflict #55: the association's numbers have no year) |
| Last reviewed | 2026-12-19 |

### BR-ASO-004: A member's bank details
| Field | Value |
|---|---|
| Statement | The bank details are given whole or not at all: the bank (from `org.api.BankInstitutions`), the account type and the number (digits, spaces or hyphens, 6 to 34 characters). Without `association_member.bank_read` the number is shown masked: `****` and at most its last four characters, never any of its first four (a number of 8 or fewer characters shows fewer, a number of 4 or fewer none). Any change of the details clears their verification, and the verifier is another person than whoever last set them, the administrator included. A disbursement by transfer needs verified details (slice S4). |
| Source | ASOC338 L40676; BR-SUP-023's and BR-PAY-042's pattern |
| Status | Draft |
| Enforced by | UC-ASO-004, UC-ASO-007, UC-ASO-008, UC-ASO-052, UC-ASO-053, UC-ASO-056 (the number whole or masked; a transfer needs verified details) |
| Related / Conflicts | BR-SUP-023, BR-PAY-042, BR-APR-002 |
| Last reviewed | 2026-12-19 |

### BR-ASO-005: The member's payroll instruction
| Field | Value |
|---|---|
| Statement | An instruction is `PENDIENTE`, `HABILITADA` or `SUSPENDIDA`, written from an effective month and never changed. An `HABILITADA` one needs an `ACTIVO` member, a base salary above 0, an ordinary deduction of at least 300 bps of the base and a month not before the affiliation's. The extraordinary deduction is at most 2 700 bps of the base; ordinary + extraordinary + other never exceed the base, and an "other" amount needs its label. A new instruction's month is not before the member's last one. A member who becomes `INACTIVO` is suspended from the leaving month. |
| Source | ASOC338 L40667-40672 |
| Status | Draft |
| Enforced by | UC-ASO-006, UC-ASO-009, UC-ASO-010, UC-ASO-024 |
| Related / Conflicts | BR-ASO-003 |
| Last reviewed | 2026-12-19 |

### BR-ASO-006: The employer's contribution
| Field | Value |
|---|---|
| Statement | The employer's contribution is 300 bps of the base, half-up to the cent, shown apart: it is never part of the member's deduction, and the extraordinary deduction does not raise it. Percentages of the base are rounded half-up to the cent. |
| Source | ASOC338 L40639 |
| Status | Draft |
| Enforced by | UC-ASO-009, UC-ASO-010, UC-ASO-020, UC-ASO-024 |
| Related / Conflicts | BR-ASO-005, BR-ASO-007 |
| Last reviewed | 2026-12-19 |

### BR-ASO-007: Payroll savings of a month
| Field | Value |
|---|---|
| Statement | A savings record (payroll, deposit or withdrawal) is numbered `AH-NNNNNN`, one more than the company's highest, with no year (Open conflict #55 against BR-NUM-002). A member has one live payroll savings record per month (`ASO_PAYROLL_SAVING_DUPLICATE`; the database's partial unique index is the backstop), and only an `ACTIVO` member has one, dated from its affiliation to today. The employer's contribution is at most 300 bps of that month's salary, half-up to the cent (`ASO_EMPLOYER_OVER_LIMIT`; BR-ASO-006). The instruction in force for the record's month is the member's instruction with the greatest effective month not after it (the highest `seq` among equals; BR-ASO-005); the same reading serves the contributions file of UC-ASO-024. The record is **flagged** and needs a reason (1 to 300 characters; `ASO_SAVING_DIFFERENCE_REASON`) when: the ordinary amount differs from the enabled instruction's (the base x its ordinary bps, half-up) or, when none is enabled, from 300 bps of the record's salary; the employer amount is not 300 bps of the salary; the extraordinary amount is over 2 700 bps of the salary; or, with an enabled instruction, the salary or the extraordinary amount differs from its (the extraordinary of a percentage or fixed instruction as in BR-ASO-005). |
| Source | V338 L41097-41107 (ASOC338); T-ASOC list S2; the lookup by month is the build's choice (build log, 2026-12-19) |
| Status | Draft |
| Enforced by | UC-ASO-020, UC-ASO-021, UC-ASO-026 |
| Related / Conflicts | BR-ASO-005, BR-ASO-006, BR-NUM-002 (Confirmed; conflict #55: the numbering has no year) |
| Last reviewed | 2026-12-19 |

### BR-ASO-008: A savings balance never goes below zero
| Field | Value |
|---|---|
| Statement | A withdrawal never takes the ordinary or the extraordinary running balance of a member below zero at the end of any date. The check covers the member's whole history of `REGISTRADO` records from the new record's date on, the new record included; within one date every record counts before the check, whatever the order they were recorded in. A void of a deposit or a payroll record that would do so is refused alike. The answer names the first date that goes negative and which balance (`ASO_SAVING_BELOW_ZERO`). A record is written, and its balance checked, under the member's row lock. An unposted record is voided by another person than whoever recorded it (BR-APR-007); a posted one is not voided here (`ASO_SAVING_POSTED`). |
| Source | V338 L41109-41114 (ASOC338); T-ASOC list S2 (the unposted record's void by another person: "taken provisionally") |
| Status | Draft |
| Enforced by | UC-ASO-021, UC-ASO-022, UC-ASO-025 |
| Related / Conflicts | BR-APR-007, BR-ASO-007 |
| Last reviewed | 2026-12-19 |

### BR-ASO-009: The year's yield on the savings
| Field | Value |
|---|---|
| Statement | The year's yield of a member is its average daily balance (ordinary + extraordinary + employer, at the end of each day) times the rate, half-up to the cent once: the sum of the daily balances of the year's days counted (from 1 January to 31 December, or to today in the current year) x the rate in basis points / (the days of the year, 365 or 366, x 10 000). 10 % of the yield (half-up) is the reserve and the rest goes to the member. The rate is the `RENDIMIENTO_AHORRO` agreement in force at the last day counted (BR-ASO-010), or a free scenario rate while it is undefined; the answer says which (`rateSource` `AGREEMENT` or `SCENARIO`). Nothing is stored or posted. |
| Source | V338 L41121-41124 (ASOC338); T-ASOC list S2 (the simulation is per member, V338 L41118) |
| Status | Draft |
| Enforced by | UC-ASO-023 |
| Related / Conflicts | BR-ASO-010 |
| Last reviewed | 2026-12-19 |

### BR-ASO-010: The rates table
| Field | Value |
|---|---|
| Statement | There are five bands: loans up to Q100,000.00, from Q100,000.01 to Q101,000.00, above Q101,000.00, vehicle (a documented exception) and the savings yield. A Board agreement names its band, a rate in basis points (1 to 10 000), an effective date not before today, an act reference and a reason; its rate must differ from the rate in force and no later agreement of its band may exist. The rate in force at a date is the latest agreement dated on or before it; a band with no rate shows "Por definir" and cannot be formalised. A formalised loan keeps its rate. |
| Source | ASOC338 L41987-42046, L40848 |
| Status | Draft |
| Enforced by | UC-ASO-011, UC-ASO-012, UC-ASO-030, UC-ASO-044 |
| Related / Conflicts | BR-ASO-012, BR-ASO-033 |
| Last reviewed | 2026-12-19 |

### BR-ASO-011: The four loan products
| Field | Value |
|---|---|
| Statement | There are four products, a code enum and not data: `FINANCIAMIENTO` (13 to 60 monthly instalments) and `EXTRAFINANCIAMIENTO` (1 to 12), repaid in instalments (`ASO_TERM_OUT_OF_RANGE`), and the single-payment `BONO14` and `AGUINALDO`, repaid once at maturity with simple interest on days over a day base of 365 or 360 (365 by default). `BONO14` is disbursed in December or in January to June and its default maturity is the next 14 July; `AGUINALDO` in July to November and its default maturity is 15 December of the same year (`ASO_SEASON_INVALID` for a disbursement outside the season). A given maturity is after the disbursement date. An instalment product takes a term, no maturity and no day base; a single-payment product takes no term. **Provisional**: the products as code, not data, and the seasons, for the Board. |
| Source | ASOC338 L40634, L40845, L41170-41174, L42438; T-ASOC list S3 |
| Status | Draft |
| Enforced by | UC-ASO-030, UC-ASO-032, UC-ASO-040, UC-ASO-041, UC-ASO-044 |
| Related / Conflicts | BR-ASO-013, BR-ASO-014 |
| Last reviewed | 2026-12-19 |

### BR-ASO-012: The rate of a loan: band, vehicle, free rate
| Field | Value |
|---|---|
| Statement | The band follows the amount: up to Q100,000.00 (`HASTA_100K`), Q100,000.01 to Q101,000.00 (`TRAMO_100K_101K`), above Q101,000.00 (`MAYOR_101K`). Policy `TARIFARIO` takes the amount's band; `VEHICULO` takes the vehicle band and needs a documented note of 1 to 300 characters (`ASO_VEHICLE_NOTE_REQUIRED`). The rate is the band's at the disbursement date (BR-ASO-010); a band with no rate cannot be simulated at the tariff (`ASO_RATE_UNDEFINED`) and cannot be formalised (`ASO_RATE_NOT_FORMALISABLE`, raised from the quote's save, slice S4). Policy `LIBRE` takes a free rate in basis points (0 to 10 000) for simulation only: it is never formalised. A formalised loan keeps its rate. **Provisional**: the middle band's rate is undefined until the Board agrees one. |
| Source | ASOC338 L41989, L41993-41996, L40848; T-ASOC list S3 |
| Status | Draft |
| Enforced by | UC-ASO-030, UC-ASO-040, UC-ASO-041 |
| Related / Conflicts | BR-ASO-010 |
| Last reviewed | 2026-12-19 |

### BR-ASO-013: Exact amortisation
| Field | Value |
|---|---|
| Statement | A plan is computed in exact integer arithmetic (rates in basis points; interest of a period half-up(balance x bps / 120 000), of a single payment half-up(capital x bps x days / (base x 10 000)); each figure rounded half-up to the cent once, never floating point) in five methods: `ANTICIPADA` (a level instalment, the first at disbursement with no interest), `VENCIDA` (a level instalment, the first one month after), `CAPITAL_UNIFORME` (half-up(P / n) of capital plus the period's interest), `PLAN_VARIABLE` (a given instalment) and `UNICO` (one payment at maturity). In every method any instalment but the last may be overridden, and the last is the balance plus its interest, so it absorbs what rounding left. Instalments fall monthly on the disbursement's day; a start on a month-end stays on month-ends. The capital of a plan sums to its principal. A plan may differ from V338's floating-point one by a cent. |
| Source | V338:Q9 (user, 2026-12-19, exact over V338's floating point; register); ADR-0030 "Loan math"; ASOC338 L40828-40842, L40851 |
| Status | Confirmed |
| Enforced by | UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041, UC-ASO-043, UC-ASO-045, UC-ASO-057 |
| Related / Conflicts | ADR-0005 (money is integer cents), BR-ASO-014 |
| Last reviewed | 2026-12-19 |

### BR-ASO-014: The limits of a plan
| Field | Value |
|---|---|
| Statement | Every instalment covers its interest (`ASO_INSTALMENT_BELOW_INTEREST`, with the instalment's number and its interest); no plan settles the loan before its term (`ASO_PLAN_SETTLES_EARLY`, with the instalment's number); the amount is at least one cent for each instalment (`ASO_AMOUNT_BELOW_TERM`); the disbursement year is plausible, 2000 to 2100 (`VALIDATION_FAILED`). Nothing is computed past a refusal. |
| Source | ASOC338 L40836, L40838, L40845-40850; T-ASOC list S3 (the plausible years are the build's choice, as UC-ASO-023's) |
| Status | Draft |
| Enforced by | UC-ASO-030, UC-ASO-040, UC-ASO-041 |
| Related / Conflicts | BR-ASO-013 |
| Last reviewed | 2026-12-19 |

### BR-ASO-015: A loan request: its statuses, the quote and the reception
| Field | Value |
|---|---|
| Statement | A loan request is one row with a status of the final design: `COTIZACION` (a quote), `EN_APROBACION`, `APROBADO`, `EN_LIBERACION`, `AUTORIZADO`, `VIGENTE`, `PAGADO`, `RECHAZADO` and `DESCARTADO` (a dropped quote). The path is `COTIZACION` to `EN_APROBACION` to `APROBADO` to `EN_LIBERACION` to `AUTORIZADO` to `VIGENTE` to `PAGADO`; `RECHAZADO` is reached from `COTIZACION` by an unfavourable analysis (no approval round) or from `EN_APROBACION` by the credit's rejection (and, in slice S4's later stages, from `EN_LIBERACION`). **Slice S4's first stage handles `COTIZACION`, `EN_APROBACION`, `APROBADO`, `RECHAZADO` and `DESCARTADO`; its second stage adds `EN_LIBERACION` and `AUTORIZADO` and `RECHAZADO` from `EN_LIBERACION` (BR-ASO-019, BR-ASO-020); the database refuses the rows of the others (`VIGENTE`, `PAGADO`)** until their stage restates the guard. **The quote:** the member is `ACTIVO` (`ASO_MEMBER_NOT_ACTIVE`; BR-ASO-003); the policy is `TARIFARIO` or `VEHICULO` over a band with a rate, never `LIBRE` and never a band without one (`ASO_RATE_NOT_FORMALISABLE`; BR-ASO-012); the purpose is 1 to 200 characters; the plan is the one BR-ASO-013 computes. The quote stores the terms (product, amount, rate, band, policy, vehicle note, method, term, fee, overrides, disbursement and maturity dates, day base, purpose), never the plan; its terms change, or the quote is discarded, only while it is `COTIZACION`. It is numbered `SC-NNNNNN` (the folio): one more than the company's highest, no year, under one advisory lock per company (Open conflict #55 against BR-NUM-002). **The reception** of the signed request records the analysis and is the only way out of `COTIZACION` but a discard. Its request reference (1 to 40 characters) is unique among the company's loans (`ASO_REQUEST_REFERENCE_DUPLICATE`); the planned disbursement date is not before today (`ASO_DATE_PASSED`); a single-payment product's season still holds (`ASO_SEASON_INVALID`); the rate is still the table's at that date (`ASO_TERMS_CHANGED`, `RATE`); and the member is still `ACTIVO`. An unfavourable analysis (`DESFAVORABLE`) ends the request `RECHAZADO`, flagged in the log, with no round; a favourable one (`FAVORABLE`) moves it to `EN_APROBACION`, opens the credit's approval round (BR-ASO-017) and freezes a hash of the member's identity (`ASO_MEMBER_CHANGED` at the approval, BR-ASO-017). From `EN_APROBACION` the terms are immutable: a changed need is a new request. Whoever analyses is the caller; the analysis, the purpose and the reasons are free text that never enters the audit event nor the log (their detail carries codes, numbers, dates and amounts only). **Provisional**: who holds `association_loan.analyze` (`ASO_OPERACIONES` and `ADMIN`, V338's Operaciones seat) and the lengths of the free texts. |
| Source | ASOC338 L42359-42410 (the stage), L42406 (terms fixed once received), L42129-42133, L42232 (the numbers), L41993-41996 (the rate at the date); T-ASOC list S4; the S2 review (nothing sensitive in the audit or the log) |
| Status | Draft |
| Enforced by | UC-ASO-040, UC-ASO-041, UC-ASO-042, UC-ASO-043, UC-ASO-044, UC-ASO-045, UC-ASO-046, UC-ASO-047, UC-ASO-048, UC-ASO-051, UC-ASO-057, UC-ASO-058 |
| Related / Conflicts | BR-ASO-003, BR-ASO-010, BR-ASO-011, BR-ASO-012, BR-ASO-013, BR-ASO-017, BR-NUM-002 (Confirmed; conflict #55: the folio has no year) |
| Last reviewed | 2026-12-19 |

### BR-ASO-016: Who approves a credit
| Field | Value |
|---|---|
| Statement | A credit up to the Gerencia's limit, inclusive, is approved by a holder of `association_credit.approve`; above it, by a holder of `association_credit.approve_unlimited` (the Junta). A limit of 0 sends every credit to the Junta. The route is computed at the decision from the limit then in force, so lowering the limit re-routes the open requests. Changing the limit takes an act reference and a holder of `association_policy.update`. (The credit's approval comes with slice S3; the limit and the matrix are slice S1's.) |
| Source | ASOC338 L42059-42093, L42091 |
| Status | Draft |
| Enforced by | UC-ASO-013, UC-ASO-014, UC-ASO-045, UC-ASO-046, UC-ASO-055, UC-ASO-072, UC-ASO-077 (an instalment exception is decided by the same route, BR-ASO-028) |
| Related / Conflicts | BR-ASO-033, BR-APR-002, BR-ASO-028 |
| Last reviewed | 2026-12-19 |

### BR-ASO-017: Who decides a credit, and independence
| Field | Value |
|---|---|
| Statement | The credit of a loan in `EN_APROBACION` is decided (approved or rejected) by the holder of the permission of its route, computed at the decision from the Gerencia's limit then in force (BR-ASO-016): up to the limit, inclusive, `GERENCIA`, a holder of `association_credit.approve`; above it (and always when the limit is 0), `JUNTA`, a holder of `association_credit.approve_unlimited`. **A holder of `association_credit.approve_unlimited` may decide any amount, below the limit too** (provisional, widening BR-ASO-016, which names the Gerencia for the credits up to the limit). A caller without the route's permission is refused `AUTH_FORBIDDEN` with `params.permission` of the route. **Three people** (BR-APR-007, the coordinator's ruling of 2026-12-19): the request's creator and every other person who changed the quote (the loan's `authors`, each noted on the round as an editor), its analyst (the round's submitter) and the decider are three different people. No author of the quote may analyse it, whatever the result (the service refuses `APR_SEGREGATION_OF_DUTIES`, `params.step` `VALIDATE`, `params.role` `EDITOR`, before anything is written; the loan's guard refuses the same at the database, for the unfavourable analysis too, which opens no round); the approval engine bars the editors and the analyst from approving and from rejecting (BR-APR-002; `params.role` `EDITOR` or `SUBMITTER`), the administrator included even when the profile holds every code. **At the approval** the planned disbursement date is confirmed: it equals the loan's (`ASO_TERMS_CHANGED`, `DATE`) and is not before today (`ASO_DATE_PASSED`); and the member's identity (a hash of their name and employer code) is unchanged since the reception (`ASO_MEMBER_CHANGED`). A rejection takes a reason of 1 to 500 characters. The list of the credits a caller may decide (UC-ASO-055) says per credit whether the engine bars the caller and whether the caller holds the route's permission. |
| Source | ASOC338 L42276-42281 (the approver is neither the creator nor the analyst), L42375 (the member's identity), L42059-42093 (the route); T-ASOC list S4 and its "Taken provisionally" (the Junta may approve below the limit); V338:Q6 (permission codes, no passwords) |
| Status | Draft |
| Enforced by | UC-ASO-044, UC-ASO-045, UC-ASO-046, UC-ASO-055 |
| Related / Conflicts | BR-ASO-015, BR-ASO-016 (its text is not edited; the Junta below the limit widens it, provisionally), BR-ASO-033, BR-APR-002 (Confirmed), BR-ASO-028 (the same independence for an exception) |
| Last reviewed | 2026-12-19 |

### BR-ASO-018: The approved plan, the contract, the pagaré and their documents
| Field | Value |
|---|---|
| Statement | The approval of the credit stores the plan (one row per instalment, computed by BR-ASO-013 from the stored terms exactly as the quote showed it, and never changed afterwards), the contract number `CT-NNNNNN` and the decision's person, time and route; the loan is `APROBADO`. The pagaré is issued once, after the approval or in its own transaction, with a place of issue and a place of payment (1 to 100 characters each, both or neither at the approval) and its number `PG-NNNNNN`; a second issue is refused (`ASO_PROMISSORY_ALREADY_ISSUED`). The contract and the pagaré numbers are one more than the company's highest of each series, no year, never reused, each under the company's one advisory lock taken after the loan's own lock (Open conflict #55). **The documents** (the request, the contract, the pagaré with its plan annex) are printed by the browser from the server's data (ADR-0024: no server PDF): the answer carries the approved terms, the parties by name as the books hold them, the plan, the numbers, the places, the date and a `termsHash`, the lowercase hexadecimal SHA-256 of the canonical approved terms, which the print view shows in its footer; the request is available from `EN_APROBACION`, the contract from `APROBADO`, the pagaré only once issued, and a document of any other status is refused (`ASO_LOAN_STATUS_INVALID`), so a printed document cannot differ from the approved terms. The contract's and the pagaré's wording are V338's texts, marked "Modelo de prueba · pendiente de revisión legal" until the client answers; the server sends codes and data, never the wording. **Provisional**: the print view instead of a server PDF, the lengths of the places and the terms hash's content. |
| Source | ASOC338 L42377-42380, L42161-42189 (the documents), L42129-42133 (the numbers); T-ASOC list S4; ADR-0024 (no server PDF); the coordinator's ruling of 2026-12-19 |
| Status | Draft |
| Enforced by | UC-ASO-043, UC-ASO-045, UC-ASO-047, UC-ASO-048, UC-ASO-049 (the signed pagaré needs the issued one) |
| Related / Conflicts | BR-ASO-013, BR-ASO-015, BR-ASO-017, BR-NUM-002 (Confirmed; conflict #55) |
| Last reviewed | 2026-12-19 |

### BR-ASO-019: The signed pagaré: its file, its hash, its signing date, once
| Field | Value |
|---|---|
| Statement | The signed pagaré of an `APROBADO` loan whose pagaré is issued (BR-ASO-018) is filed once, by the confirm of an upload (UC-ASO-059 asks, UC-ASO-049 confirms), in the loan's transaction. **The file** is a PDF, a JPEG or a PNG of at most 8 000 000 bytes, stored through the company's file store (purpose `association-promissory-note`, owned by the loan; the platform checks its first bytes and size). **The loan's file is a server-owned copy**: the client's upload is attached, read once and released, and the loan names a new file the service wrote (`FileStorage.put`) from the very bytes it hashed, under a key no client holds a presigned link for, so that nobody can change the pagaré after its hash was taken. **Its SHA-256** is computed by the service (it downloads the attached upload through its presigned link and hashes the bytes; the platform keeps no content hash: the coordinator's ruling of 2026-12-19) and stored on the loan with the file's id; **it is unique among the company's live loans**, a loan `RECHAZADO` or `DESCARTADO` not being live (`ASO_PROMISSORY_DUPLICATE`). **The signing date** (`signedOn`) runs from the pagaré's issue date to the planned disbursement date, both inclusive, and is not after today in Guatemala (`ASO_SIGNING_DATE_INVALID`, `params.reason` `BEFORE_ISSUE`, `AFTER_DISBURSEMENT` or `FUTURE`). **The contract's signed reference** (1 to 40 characters) is unique among the company's loans, whatever their status, and is not the loan's own request reference, compared exactly (`ASO_CONTRACT_REFERENCE_DUPLICATE`, `params.reason` `LOAN` or `REQUEST`). **The signed pagaré is taken once** (V338 L42206, L42217): a loan holding one, whatever its later status, refuses another (`ASO_PROMISSORY_ALREADY_FILED`); V338's re-signing path (L42222, L42244) served only files from before the pagaré existed, which this system does not have. Filing moves the loan to `EN_LIBERACION` and submits its release round (BR-ASO-020). The audit event and the log carry the hash and the numbers, never the contract's signed reference. **Provisional:** the 8 MB limit (V338's) and the exact comparison of references. |
| Source | ASOC338 L42203-42227, L42206, L42217, L42222, L42244; T-ASOC list S4 (BR-ASO-019); the coordinator's ruling of 2026-12-19 (the hash is the service's) |
| Status | Draft |
| Enforced by | UC-ASO-043 (the signed pagaré's link and fields), UC-ASO-049, UC-ASO-050 (the hash rechecked), UC-ASO-051 (a rejection frees the hash), UC-ASO-059 |
| Related / Conflicts | BR-ASO-018, BR-ASO-020, BR-ASO-015 |
| Last reviewed | 2026-12-19 |

### BR-ASO-020: The release: two signatures, two people, two seats
| Field | Value |
|---|---|
| Statement | A loan `EN_LIBERACION` is released by two signatures of two different people, each signing as **one seat** of the association's board: Presidencia (`association_release.sign_presidency`), Vicepresidencia (`association_release.sign_vice_presidency`) or Tesorería (`association_release.sign_treasury`; BR-ASO-033). **Two people, not two seats (reconciled 2026-12-19):** the first signature is the approval round's `VALIDATE`, the second its `APPROVE`, and the engine refuses one person both, whatever seats that person holds (BR-APR-002); the module adds only that the two seats differ (`ASO_SEAT_ALREADY_SIGNED`), and that a person holding several seat codes names the seat they sign as (`ASO_SEAT_AMBIGUOUS`), a seat not held being `AUTH_FORBIDDEN`. In the demo association the `ADMIN`, holding all three codes, signs once and is refused the second signature; two different such people may sign. **Who is barred:** the request's creator and every other author of the quote, its analyst, the credit's approver and whoever issued the pagaré (each noted on the release round as an editor when the signed pagaré is filed) and whoever filed the pagaré (the round's submitter) never sign nor reject the release (`APR_SEGREGATION_OF_DUTIES`, `params.role` `EDITOR` or `SUBMITTER`); the database refuses a signature row of any of them as well. **The stored pagaré's hash is rechecked before each signature** (the service hashes the file again and compares it with the one stored at the filing, `ASO_PROMISSORY_HASH_MISMATCH`). **The second signature authorises the loan** in the same transaction, and only while the member is still `ACTIVO` (`ASO_MEMBER_NOT_ACTIVE`, BR-ASO-003: money leaves at the disbursement; the first signature does not look, the credit limit is not read again, and the database's guard of the authorisation refuses a member who is not active too): `AUTORIZADO`, its loan number `PR-NNNNNN` and its disbursement order `SD-NNNNNN` (one more than the company's highest of each series, no year, under the company's one advisory lock, Open conflict #55), the member's payee fingerprint frozen (a SHA-256 of the bank code, the type and the number, BR-PAY-041's idea) and the release dated at that signature; the first signature changes nothing on the loan. A signature is written before the engine's step and only while the round is open; two signatures at most, one per seat and per person; the signature rows are append-only. **A signer's rejection** (any person with a seat code the engine does not bar, the first signer included) closes the round `REJECTED` and ends the loan `RECHAZADO` with the reason (provisional: V338 has no rejection at the release); the signed pagaré's hash is free again and the loan's approval, plan and signatures are kept as history. **Provisional:** the rejection, and who may reject. |
| Source | ASOC338 L42264, L42276-42287 (two signatures, who is barred); ADR-0030; T-ASOC list S4 (BR-ASO-020, reconciled wording 2026-12-19); V338:Q6 (seats are permission codes); ADR-0017 amendment 26 |
| Status | Draft |
| Enforced by | UC-ASO-043 (the release and its signatures), UC-ASO-049 (the editors noted), UC-ASO-050, UC-ASO-051, UC-ASO-055 (the releases to sign, `barredAs`), UC-ASO-052, UC-ASO-053 (the recorder signed neither side), UC-ASO-056 |
| Related / Conflicts | BR-APR-002 (Confirmed; consistent: the engine's bars are the whole of the segregation, the module adds the seats), BR-APR-007, BR-ASO-017 (three distinct people at the credit; here the same people are barred as editors), BR-ASO-019, BR-ASO-033 |
| Last reviewed | 2026-12-19 |

### BR-ASO-021: The disbursement of an authorised loan
| Field | Value |
|---|---|
| Statement | An authorised loan (`AUTORIZADO`, BR-ASO-020) is paid out by **one live disbursement**, which moves it to `VIGENTE`: its amount is the approved amount; its date is the planned date, not before the pagaré's signing date and not after today. A transfer (`ACH` or `ELECTRONICO`) goes to the member's verified account (BR-ASO-004) whose fingerprint (bank, type and number) is still the one frozen at the release; a cheque is paid to the member's name. **Re-checked at the disbursement** (the money leaves now): the member is `ACTIVO` and the credit's identity is unchanged. BR-PAY-042's destination-bank check applies, **copied into the association** (an `ACH` goes across banks, an `ELECTRONICO` stays within one bank; a bank with no code fits neither): moving it to `treasury.api` is in the backlog. The reference is claimed in the bank-reference registry (BR-TRE-018). The entry EG debits the product's receivable account (the `LOAN_*` default of BR-ASO-002, which the recorder may change to another active posting account whose chart code starts with `112`, the receivable group; the default must be one too, and neither is the bank account's own ledger account) and credits the bank account's ledger account, one line each, for the amount, on the planned date, whose month must be open. **The recorder is neither of the release's two signers**, the administrator included. A disbursement is voided only while no payment is applied **and the loan's standing is the one the disbursement gave it** (S5: the balance is the amount, nothing is due or in arrears, no instalment is taken) **and no open lot holds the loan**, **by another person than its recorder** (BR-APR-007, the administrator included, even holding both permissions); the void reverses the entry and frees a transfer's reference, while **a voided cheque keeps its number** (BR-PAY-016: a cheque number is not reused on its account); the loan returns to `AUTORIZADO` and its order waits again. The account number is never copied into the disbursement, an audit event, a log row or an error. **Provisional**, for the accountant and the client: the profiles holding the codes of the disbursement (`TESORERIA` and `ADMIN` record, `CONTADOR` and `ADMIN` void, `TESORERIA`, `CONTADOR`, `AUDITOR` and `ADMIN` read). |
| Source | T-ASOC list, S4 (BR-ASO-021; ASOC338 L28380-28402, L42593-42603; T-TRE's note on BR-PAY-042); V338:Q6; the coordinator's rulings of 2026-12-20 (the member re-checked at the disbursement; the void's author) |
| Status | Draft |
| Enforced by | UC-ASO-052, UC-ASO-053, UC-ASO-054, UC-ASO-056, UC-ASO-043; the database: `association_disbursement_guard` (one live row, the loan's amount, date and frozen payee fingerprint, a recorder who signed neither side, verified details for a transfer, the void's author), `association_disbursement_agrees` (the entry, its lines, the claim and the loan agree at commit, on the disbursement and on the entry), the loan guard's two moves (`V20261219060200__aso_disbursement`; TC-ASO-053-12..15, TC-ASO-054-10, TC-ASO-054-11); S5 stage 1 restates the void's branch (`association_disbursement_guard`) and the loan's `VIGENTE -> AUTORIZADO` clause with the standing and the open lot (migration `aso_collections`; TC-ASO-070-11) |
| Related / Conflicts | BR-ASO-022 (S5: a payment moves the standing the void needs); BR-ASO-020 (the release; the recorder is neither signer); BR-ASO-004 (verified details); BR-ASO-002 (the receivable default); BR-TRE-018 (one bank reference per account and kind: a voided cheque keeps its number, a voided transfer's is released, as BR-PAY-016 and UC-PRL-072); BR-APR-007 (Draft; consistent: the void's author); BR-PAY-042 (copied, not edited; the destination-bank check); BR-JRN-016 (about a receipt's copies: the EG copies no other entry's lines, so no line exemption applies and the ledger's account and dimension checks stand); BR-JRN-004 (strict period), BR-JRN-019 (a void across a closed month is dated today); Open conflict #55 (the `DS-` series joins `PR-` and `SD-`) **Provisional (coordinator, 2026-12-20):** V338 offers the debit account as a choice with no default, restricted to the receivable group (112) (ASOC338 L28353, L28396); ours defaults it from `LOAN_*` and restricts it (the default too) to an active posting account whose chart code starts with `112`, never the bank's; V338 has no void (ours is the coordinator's addition). |
| Last reviewed | 2026-12-20 |

### BR-ASO-022: A payment is applied to a VIGENTE loan, in three manual kinds or as a lot's row
| Field | Value |
|---|---|
| Statement | A payment is applied only to a `VIGENTE` loan, as **one of three manual kinds** or as **one row of an applied lot** (BR-ASO-026). **`CUOTA`** takes the loan's next instalment (the one after the instalments already taken, from the live plan: the original plan, or the revised one after an extra payment, BR-ASO-023): its amount is at most the planned instalment (the interest and the capital of the plan's row), and a difference from the planned amount needs a reason of 3 to 300 characters and is flagged. **`RECUPERACION`** pays arrears and needs some: its amount is at most the arrears. **`ABONO_CAPITAL`** (the extra payment) goes to capital only, after any interest due: its amount is at least one cent and at most the balance, and **equal to the balance only when no interest is due** (otherwise the interest is settled first, `ASO_INTEREST_DUE_FIRST`). The payment's date is **not before the loan's last movement** (its disbursement date, or the date of its last live payment) and not after today; its reference is 1 to 80 characters, unique among the loan's live payments (compared without case and with spaces collapsed) and never the loan's disbursement reference. **A loan in an open lot (`EMITIDO` or `ENVIADO`), or whose next instalment has an open exception (`PENDIENTE` or `AUTORIZADA`), takes payments from the lot only**: a manual payment is refused. The loan is **`PAGADO` exactly when its balance and its interest due are both zero**, it is then final (no payment is voided, nothing changes it), and a loan with a payment applied is not `PAGADO` unless it reaches zero. A manual payment is voided only by **another person than its recorder** (BR-APR-007, the administrator included, even holding both permissions), only while it is **its loan's last live payment**, unposted, not a lot's row, and while the loan is `VIGENTE` (the payment that settled the loan is not voided); the void restores the standing the previous payment left. A disbursement is voided only while no payment is applied **and the loan's standing is the one the disbursement gave it** (BR-ASO-021), and not while an open lot holds the loan. **No payment posts in S5**: `entry_id` stays empty until S6 (`aso_posting`). The numbers are `CB-NNNNNN`, one more than the company's highest, no year (Open conflict #55). **Provisional**, for the accountant and the client: who records (`ASO_OPERACIONES`, `TESORERIA`, `ADMIN`) and who voids (`CONTADOR`, `ADMIN`). |
| Source | T-ASOC list, S5 (BR-ASO-022; ASOC338 L41054-41075, L41563, L40990-41015); V338:Q6; the coordinator's rulings of 2026-12-20 (the standing agrees with the live payments; the void's bars; a settled loan is final). **Deviation from the list, logged:** V338's extra payment may equal the balance when no interest is due (L41066-41070); the list's "less than the balance" is not followed |
| Status | Draft |
| Enforced by | UC-ASO-069, UC-ASO-070, UC-ASO-054, UC-ASO-043, UC-ASO-078; the database: `association_loan_payment_guard` (the chain of standings, the kind's shape, the date, the reference, the open lot and the open exception, the void's bars), the loan guard's two moves and `association_loan_standing_agrees` at commit (migration `aso_collections`; TC-ASO-069-10, TC-ASO-069-12, TC-ASO-070-10, TC-ASO-070-11) |
| Related / Conflicts | BR-ASO-023 (the split and the plan); BR-ASO-021 (the disbursement's void); BR-ASO-026 (a lot's row); BR-ASO-028 (an open exception); BR-APR-007 (Draft; consistent: the void's author, the administrator included); BR-NUM-002 and Open conflict #55 (the `CB-` series); BR-TRE-018 (the bank-reference registry: S6 may claim a manual payment's reference, S5 compares only the loan's own payments) |
| Last reviewed | 2026-12-20 |

### BR-ASO-023: The split of a payment: interest first, oldest first; the unpaid carries as arrears; an extra payment shortens the plan
| Field | Value |
|---|---|
| Statement | A payment is applied **first to the interest of the owed instalments, oldest first, then to their capital, oldest first**; an instalment is *owed* from the moment it is taken (a `CUOTA` or a lot's row takes it, whether or not it is paid in full). **What goes unpaid carries as arrears with no penalty and does not raise the next instalment**; it is recovered by a separate payment (`RECUPERACION`) or by the next ones, as above. The loan's standing follows: the **balance** falls by the capital paid (the owed capital stays inside the balance), the **interest due** is the owed interest, the **arrears** are the owed interest plus the owed capital, and the **instalments taken** count the instalments due. Interest runs on the capital not yet due: the balance less the owed capital (owed amounts bear no interest and no penalty). An **extra capital payment** pays the owed capital first, oldest first (it never pays interest, BR-ASO-022), then reduces the plan: **the instalment is kept** (the level or given payment, the equal capital plus its interest, an override) **and the plan is shortened**: the instalments still to come are recomputed from the capital not yet due, with the original numbering and dates, each period's interest half-up on its opening balance, ending when the balance runs out (the last one is the balance and its interest). **The original plan (BR-ASO-018) is never changed**: the revised instalments are stored with the extra payment (`association_loan_plan_revision`), and the live plan is the revision of the loan's last live extra payment, or the original; voiding that payment brings the original back. Money is integer cents, half-up rounding, no floating point. **The database proves**: the standing chain from payment to payment, the split's conservation per instalment, the order (interest first, oldest first, the plan only after the owed capital), and the revision rows (their numbering, dates, chain of balances, interest of each period, the instalment kept, the end at zero); **what the service alone computes** is the plan's arithmetic before the first extra payment (the engine of BR-ASO-013) and the revision's choice of the instalment for each method, which the database checks against its own formulas. |
| Source | T-ASOC list, S5 (BR-ASO-023; ASOC338 L41546-41565, L41036, L40990-41015); V338:Q6; the coordinator's rulings of 2026-12-20 (interest first; the unpaid carries as arrears, no penalty; the extra payment keeps the instalment and shortens the plan; the original rows never change) |
| Status | Draft |
| Enforced by | UC-ASO-069, UC-ASO-066, UC-ASO-070, UC-ASO-078, UC-ASO-043; the database: `association_payment_split_check` (the split), `association_plan_revision_guard` (the revised plan), `association_loan_standing_agrees` (the loan, the payments and the revisions agree at commit), the loan guard's standing moves (migration `aso_collections`; TC-ASO-069-10..13, TC-ASO-070-10) |
| Related / Conflicts | BR-ASO-013 and BR-ASO-014 (the exact amortisation: the revision continues it); BR-ASO-018 (the original plan is frozen); BR-ASO-022 (the kinds); BR-ASO-026 (a lot's rows follow the same split) |
| Last reviewed | 2026-12-20 |

### BR-ASO-024: The month's lot for HR: the due instalments, frozen, one live lot per month
| Field | Value |
|---|---|
| Statement | The association asks HR to deduct the month's instalments from payroll with **one lot per month** (`RH-YYYYMM-NNN`). **At most one lot per month is live and not applied** (`EMITIDO` or `ENVIADO`); no lot is issued while **an exception due in the month is `PENDIENTE`**. The lot's rows are the **`VIGENTE` loans whose next instalment is due in the month**, one row per loan: the instalment, its due date and its planned amount from the live plan, and the **expected** amount, which is the planned one or, where the loan's next instalment has an **authorised exception**, the exception's amount; the loan's balance, interest and version are frozen in the row. A loan is a row only if its member is `ACTIVO` and affiliated by the due date; a loan whose next instalment is of an earlier month is not a row (the earlier month is collected first); a loan already in another open lot is not a row; a loan in arrears is a row with a warning. **Issuing freezes the rows and is refused if any loan changed since the preview** (`ASO_LOT_LOANS_CHANGED`: its version, balance, instalment or exception differs). The lot's file is a server-built XLSX, sheet `Descuentos`, headers on row 5, columns A to J (Lote, Código, Asociado, Préstamo, Producto, Cuota, Vencimiento, Solicitado, Descontado, Motivo), `Descontado` and `Motivo` left empty for HR. **The sending is recorded before a return is accepted**: `EMITIDO` becomes `ENVIADO` with HR's reference (1 to 80 characters); a return before it is `ASO_LOT_NOT_SENT`. **A lot with a cancellation request waiting is neither sent, returned nor applied.** The rows never change after the issue; the member's name and code are those of the day, as printed. **Provisional**, for the client: who issues and sends (`ASO_OPERACIONES`, `ADMIN`). |
| Source | T-ASOC list, S5 (BR-ASO-024; ASOC338 L41668-41683, L41620-41640, L41686); V338:Q6. **Deviations, logged:** a loan whose next instalment is of an earlier month is skipped with a warning (V338 blocks the whole month); an open cancellation request blocks the lot's moves (the coordinator's reading of BR-ASO-027) |
| Status | Draft |
| Enforced by | UC-ASO-060, UC-ASO-061, UC-ASO-062, UC-ASO-063, UC-ASO-064, UC-ASO-075; the database: `association_lot_guard` (the rows' shape and total, every loan `VIGENTE` as the row froze it, the live plan's instalment, the exception, the member, no other open lot holds the loan, the file), the live-month unique index, the sending's columns (migration `aso_collections`; TC-ASO-061-10) |
| Related / Conflicts | BR-ASO-022 (an open lot holds its loans); BR-ASO-025 and BR-ASO-026 (the return and its application); BR-ASO-027 (the cancellation); BR-ASO-028 (an authorised exception lowers a row); BR-ASO-003 (the member); BR-NUM-002 and Open conflict #55 (the `RH-` series per month) |
| Last reviewed | 2026-12-20 |

### BR-ASO-025: HR's return: an XLSX read cell by cell, with the payroll entry's reference, date and total
| Field | Value |
|---|---|
| Statement | HR answers a lot with an **XLSX of at most 12 MB**: one sheet `Descuentos`, the headers unchanged, **values only** (no formulas, no error cells), no extra column. **Per row:** columns A to H are those the lot sent; the **deducted** amount (column I) is present (0 is allowed) and **at most the requested** amount (column H); when it is less, a **reason of 3 to 300 characters** (column J); the reason is at most 300 characters otherwise. The upload carries the **payroll entry's reference** (1 to 80 characters), **date** and **total**: the date is not after today, not before the lot's month and **not before each loan's last movement**; the reference is **unused on each loan** and **not the reference of any applied lot**; **the rows sum to the entry's total** (`ASO_LOT_TOTAL_MISMATCH`). **Every return's SHA-256 is recorded**, kept with the server's own copy of the file (an upload is attached, streamed back and copied by the server, as the signed pagaré is, BR-ASO-019). A file with cell errors is **kept with its error list** (the cell and a code, at most 50 listed, the count whole) and answers `ASO_LOT_RETURN_INVALID`; a file that cannot be read at all (a limit, a formula, no sheet) is refused with the same code and a code in place of the cell. A return is accepted only for a **sent** lot with no cancellation waiting; several returns may be uploaded, and only the last is applied (BR-ASO-026). Hash and reference are compared exactly; the reference is compared without case and with spaces collapsed. |
| Source | T-ASOC list, S5 (BR-ASO-025; ASOC338 L41752-41815); V338:Q6; ADR-0030, 2026-12-20 note (the file's hash is computed by the server from the stream it copies; ADR-0019 is unchanged) |
| Status | Draft |
| Enforced by | UC-ASO-074, UC-ASO-065, UC-ASO-062, UC-ASO-075; the database: `association_lot_return_guard` (a sent lot, the server's copy, a clean return covers the lot's loans exactly, each deduction at most what was asked, explained when lower) and the return's table (migration `aso_collections`; TC-ASO-065-10) |
| Related / Conflicts | BR-ASO-024 (the lot and its sending); BR-ASO-026 (the application); BR-ASO-019 (the pagaré's upload: the same ask, confirm and copy); BR-ASO-022 (a loan's last movement); ADR-0019 (files) |
| Last reviewed | 2026-12-20 |

### BR-ASO-026: Applying a lot: the last clean return, once; one payment per loan
| Field | Value |
|---|---|
| Statement | **Only the lot's last return is applied, and only if it is clean**, and it is **validated again at the apply** (the dates against each loan's last movement, the reference, the file's hash). **A file's hash is never applied twice**: another applied lot with the same SHA-256 refuses it (`ASO_LOT_FILE_ALREADY_APPLIED`). Applying writes **one `LOTE` payment per loan of the lot, zeros included**, dated at the payroll entry's date and carrying its reference, and sets the lot `APLICADO`, all in one transaction; **the interest and the capital of the payments add up to the return's total, or nothing is written**. Each payment is split as BR-ASO-023 says (interest first, oldest first), takes the lot's instalment, and carries the exception that lowered it, if any; a deduction below what was requested carries its reason. An applied lot never changes and its payments are not voided one by one. **The apply is by the person who holds `association_lot.create`**; a repeated request with the same `Idempotency-Key` answers the same result. No entry is posted in S5 (the lot's `entry_id` and its payments' stay empty until S6). |
| Source | T-ASOC list, S5 (BR-ASO-026; ASOC338 L41847-41865); V338:Q6 |
| Status | Draft |
| Enforced by | UC-ASO-066, UC-ASO-062, UC-ASO-075, UC-ASO-043, UC-ASO-086; the database: `association_lot_guard` (the move `ENVIADO` to `APLICADO` only with the last return, clean, of the payroll entry's total), the unique index on the applied hash, `association_loan_payment_guard` (a lot's payment is the lot's row and the return's deduction, written by whoever applied the lot) and `association_lot_agrees` (the payments are one per loan and add up to the entry's total) (migration `aso_collections`; TC-ASO-066-10) |
| Related / Conflicts | BR-ASO-023 (the split); BR-ASO-025 (the return); BR-ASO-022 (the kinds; a settled loan is final); BR-ASO-027 (a lot with a cancellation waiting is not applied) |
| Last reviewed | 2026-12-20 |

### BR-ASO-027: Cancelling a lot: a request by one person, a decision by another
| Field | Value |
|---|---|
| Statement | A lot that is `EMITIDO` or `ENVIADO` is cancelled by a **request with a reason of 5 to 300 characters, approved by another holder of `association_lot.approve`** (V338 lets one person cancel, ASOC338 L41937). The request submits an approval round of the subject `ASOC_LOT_CANCEL` (one step, the engine's, ADR-0017 amendment 27) and leaves the lot as it is; **whoever asked neither approves nor rejects it, the administrator included** (BR-APR-002, BR-APR-007: the engine bars the submitter, the lot's guard and a check bar the requester again). The approval makes the lot `ANULADO`; **a rejection leaves the lot as it was** (the request is cleared and a new one may follow). At most one cancellation request is open per lot; **an open request blocks the lot's sending, return and application**. A cancelled lot frees its month and its loans for a new lot; an `APLICADO` lot is not cancelled. **Provisional**, for the client: who requests (`association_lot.cancel`: `ASO_OPERACIONES`, `ADMIN`) and who approves (`ASO_GERENCIA`, `ADMIN`). |
| Source | T-ASOC list, S5 (BR-ASO-027; ASOC338 L41937; BR-APR-007's family); V338:Q6; the coordinator's rulings of 2026-12-20 (the engine's one-step round; the approver is not the requester in the service and in the database) |
| Status | Draft |
| Enforced by | UC-ASO-067, UC-ASO-068, UC-ASO-076, UC-ASO-062, UC-ASO-075; the database: `association_lot_guard` (the request names the lot's own OPEN round submitted by the requester; the approval names it APPROVED by someone else; a rejection clears it) and `association_lot_cancel_author_ck` (migration `aso_collections`; TC-ASO-067-10, TC-ASO-076-10) |
| Related / Conflicts | BR-APR-002 and BR-APR-007 (Draft; consistent: the engine bars the submitter; whoever recorded or requested cannot undo it); ADR-0017 amendment 27; BR-ASO-024 (the lot's moves) |
| Last reviewed | 2026-12-20 |

### BR-ASO-028: An exception to an instalment: asked by one person, decided by another, by the credit's route
| Field | Value |
|---|---|
| Statement | An **exception** lowers the next instalment of a `VIGENTE` loan: it is requested **for the loan's next due instalment, outside an open lot**, for an **amount below the planned one** (0 is a suspension), with a **listed reason** (`EMERGENCIA_FAMILIAR`, `SUSPENSION_O_ACCIDENTE`, `FALLECIMIENTO_FAMILIAR`, `OTRA`) and a **reference unique in the company** (compared without case, accents or repeated spaces). **One exception is open per instalment** (`PENDIENTE` or `AUTORIZADA`). It is **decided by the loan's route at the decision, never by the requester** (BR-ASO-016, BR-ASO-017): a holder of `association_exception.approve` up to the Gerencia's limit, inclusive (and only while the limit is above zero: a limit of 0 sends every credit to the Junta), a holder of `association_exception.approve_unlimited` for any amount; the decider is not the requester, **the administrator included** (BR-APR-007; the database's guard and a check bar it). An **authorised exception may be revoked** by another person than its requester, with the same route's permission and a reason of 1 to 300 characters, while its instalment is still the loan's next one and no open lot holds the loan. While an exception is open the loan takes payments from the lot only (BR-ASO-022); **the lot asks for the authorised amount** (BR-ASO-024) and no lot is issued while an exception due in the month is `PENDIENTE`. An authorised exception is **spent** once its instalment is taken. **Provisional**, for the client: who requests (`ASO_OPERACIONES`, `ADMIN`) and who decides (`ASO_GERENCIA` up to the limit, `ASO_JUNTA` and `ADMIN` for any amount). |
| Source | T-ASOC list, S5 (BR-ASO-028; ASOC338 L42292-42341, `adjustRole` L42291); V338:Q6; the coordinator's rulings of 2026-12-20 (the route by the loan's amount at the decision; the decider and the revoker are not the requester in the service and in the database; one open exception per instalment) |
| Status | Draft |
| Enforced by | UC-ASO-071, UC-ASO-072, UC-ASO-077, UC-ASO-073, UC-ASO-043, UC-ASO-060; the database: `association_exception_guard` (the next instalment, the live plan's amount, outside an open lot, the decider and the revoker are not the requester, the route against the settings' limit), the one-open and the reference unique indexes (migration `aso_collections`; TC-ASO-071-10, TC-ASO-072-10, TC-ASO-077-10) |
| Related / Conflicts | BR-ASO-016 and BR-ASO-017 (the route and the independence: the same limit, the same two permissions); BR-APR-002 and BR-APR-007 (Draft; consistent); BR-ASO-022 (an open exception holds the loan); BR-ASO-024 (the lot's amount) |
| Last reviewed | 2026-12-20 |

### BR-ASO-029: Each association movement posts once, as a DI, with accounts confirmed by the poster
| Field | Value |
|---|---|
| Statement | Each **live savings record, manual payment and applied lot** is **posted once** to the ledger as **one entry**: type `DI`, origin `ASSOCIATION`, purpose `MAIN`, **reference `AS-<the movement's own number>`** (`AH-`, `CB-` or `RH-`; no series of its own), **dated on the movement** (a saving's date, a payment's date, an applied lot's payroll entry date). **The amounts come from the record, never from the poster:** each positive part **credits** its account and the counterpart **debits** the sum; a negative part (a savings withdrawal) **debits** its account and the counterpart credits (mirrored sides); a part of zero has no line; the entry balances. A **payment's capital** credits the loan's **stored receivable account** (the live disbursement's, BR-ASO-021) and **cannot be changed**; its interest credits `INTEREST_INCOME` by default. **A lot is one entry**: its capital grouped per stored receivable account and its interest against `EMPLOYER_RECEIVABLE` by default; the parts must equal the lot's total (`ASO_POSTING_PARTS_MISMATCH`). **A lot's own payments (`LOTE`) are never posted singly** (`ASO_NOT_POSTABLE`, `FROM_LOT`). **Accounts:** the poster sends accounts only (no amount, date or capital account: refused as unknown fields); the defaults are BR-ASO-002's keys (`SAVINGS_ORDINARY`, `SAVINGS_EXTRAORDINARY`, `EMPLOYER_CONTRIBUTION`, `INTEREST_INCOME`; `EMPLOYER_RECEIVABLE` for a payroll saving and a lot), and **the counterpart of a savings deposit or withdrawal, of a payment, has no default: the poster names an active posting account of the chart** (provisional: not a treasury bank account, so nothing reaches the bank book or its reconciliation); an unset key is `VALIDATION_FAILED`/`REQUIRED`; every account is **active, `POSTING`, with no required dimension** (the association's lines carry no dimension values), the counterpart is none of the entry's other accounts, and **no overridable line (counterpart, interest, savings) uses an account that is some loan's receivable** (any disbursement's stored account, a voided one's too, or a `LOAN_*` default), so a receivable's ledger balance is the loans' outstanding capital (`LOAN_RECEIVABLE`; provisional, coordinator's ruling 2026-12-20: it may be relaxed later). The same line refuses, for every account a poster names and every default, **an account a system role names (`SYSTEM_ROLE`), one in the group of an account the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` names (`SUBLEDGER`) and a bank account's ledger account (`BANK_ACCOUNT`)**: BR-TRE-005's test, so the association's entry cannot move what the ledger's own documents keep (security review, coordinator 2026-12-20; no allowlist: the ASOC seeds name none of the association's default accounts by a role). **The month is strict, at the recording and again at the posting** (the user, 2026-12-21, Open conflict #61): every writer of a postable movement (a payroll saving, a deposit or a withdrawal, a manual payment, a lot's return and its apply, a disbursement) refuses a date the ledger does not take, with the journal's own `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` or `JRN_PERIOD_FUTURE` (`Postings.checkPeriod`, read through the api inside the association module), so a movement is never recorded to wait in the queue for good; the posting repeats the check for a month that closed in between, and that movement **stays in the queue** (BR-JRN-018's late posting, which would post it today, does not apply). A void of an unposted record is not a recording and stays allowed. **A void** (`association_entry.void`) is by **another person than the poster** (BR-APR-007, the administrator included), only **while the entry's own month is open** (`JRN_PERIOD_CLOSED` otherwise; BR-JRN-019's reversal in the current month does not apply, Open conflict #61); the entry is reversed, the record's `entry_id`, `posted_by` and `posted_at` are cleared and **the movement goes back to the queue**. There is no bar between a movement's recorder and its poster or voider. A posted record is **neither voided nor changed** at its source (`ASO_SAVING_POSTED`, `ASO_PAYMENT_VOID_REFUSED`/`POSTED`, and a lot's payments `FROM_LOT`). **The month's close counts** the live unposted movements dated in it (`ASO_MOVEMENTS_UNPOSTED`, `BLOCKING`, holder `ASSOCIATION_MOVEMENT`, read code `association_entry.read`; a lot's payments never singly, a movement with nothing to post not at all; an ASTRA close lists none). The database proves the entry against the record (`association_posting_agrees`: one live entry, its type, reference, date, total, the capital lines and the balance) and bars the poster from clearing it. **Provisional**, for the accountant and the client: the permissions' holders, the counterpart not being a bank account, and the strict month. |
| Source | T-ASOC list, S6 (BR-ASO-029; ASOC338 L41126-41160, checked 2026-12-20); V338:Q6; the coordinator's rulings of 2026-12-20 (the posting's brief: one DI per movement, the capital line fixed, the counterpart a posting account, the strict period); the user, 2026-12-21 (V338 wave end Q2: strict month, recording refused too) |
| Status | Draft |
| Enforced by | UC-ASO-020, UC-ASO-021, UC-ASO-065, UC-ASO-066, UC-ASO-069, UC-ASO-053 (the recording's period); UC-ASO-080, UC-ASO-081, UC-ASO-082; the close check `AssociationPeriodChecks` (UC-PER, "The close checks"); the database (`association_*_posting_ck`, the guards of `association_saving`, `association_loan_payment` and `association_lot`, `association_posting_agrees`; migration `aso_posting`; TC-ASO-081-10, TC-ASO-082-10) |
| Related / Conflicts | BR-ASO-002 (the default accounts); BR-ASO-021 (the receivable account); BR-ASO-007, BR-ASO-022, BR-ASO-026 (the records); BR-APR-007 (Draft; the void's author); BR-JRN-004, BR-JRN-018 and BR-JRN-019 (the period: conflict #61); BR-PER-008 (the close checks) |
| Last reviewed | 2026-12-21 |

### BR-ASO-033: Seats are permission codes
| Field | Value |
|---|---|
| Statement | The Junta acts as the holders of `association_policy.update` and of a credit's `approve_unlimited`; the seats are codes: Presidencia `association_release.sign_presidency`, Vicepresidencia `association_release.sign_vice_presidency`, Tesorería `association_release.sign_treasury` and Gerencia administrativa `association_credit.approve`. The authorisation matrix lists the active users whose profile holds each code. There is no seat password and no approval key (V338's local seat passwords are not ported: V338:Q6, BR-APR-002 and BR-APR-007 apply). |
| Source | V338:Q6; ASOC338 L41999-42110 (the seat passwords, not ported) |
| Status | Draft |
| Enforced by | UC-ASO-012, UC-ASO-013, UC-ASO-014, UC-ASO-050, UC-ASO-051 |
| Related / Conflicts | BR-APR-002, BR-APR-007, BR-ASO-020 |
| Last reviewed | 2026-12-19 |

### BR-ASO-030: A member's statement is the member's book as at a date
| Field | Value |
|---|---|
| Statement | A member's **statement at a date** (today by default; never after today, never before 2000-01-01) shows: **the member's data** (number, employer's code, name, position, area, status, affiliation and leaving dates; never the bank account, the phone, the e-mail or the address); **the savings by kind**, each `REGISTRADO` record dated on or before the date with the running balances after it (ordinary, extraordinary, employer; own and total); **each loan disbursed on or before the date** (its live disbursement dated on or before it) with its terms, its `REGISTRADO` payments dated on or before it, its standing after the last of them (balance, interest due, arrears, instalments taken; the amount and nothing owed when there is none), what is still owed per instalment, and the instalments still to come in the plan in force at the date (the original, or the revision of the last live extra payment dated on or before it); and **the arrears**, the loan's and the sum. **Excluded:** a simulation (never stored), a quote or any loan not yet disbursed, a voided saving, a voided payment and a voided disbursement ("voided" means voided now, whatever the date). Every figure is read from what the records stored (the payment's balances after it, its carry, the plan's rows and revisions): nothing is recomputed. A member of another company, or none, is a 404. |
| Source | T-ASOC list, S6 (BR-ASO-030; ASOC338 L41456-41486 and L41509-41522, checked 2026-12-20: the list cites L41500-41520); V338:Q1; the coordinator's 2026-12-19 rulings (the data-only server, ADR-0024). The reading "voided means voided now" and the narrow member block are the builder's choices, reported |
| Status | Draft |
| Enforced by | UC-ASO-083, UC-ASO-084 |
| Related / Conflicts | BR-ASO-004 (the account number is never in the statement), BR-ASO-008 (the running balances), BR-ASO-022 and BR-ASO-023 (the payments and their split; the plan in force), BR-ASO-034 (the renderings) |
| Last reviewed | 2026-12-20 |

### BR-ASO-031: The Board report: the association's whole position
| Field | Value |
|---|---|
| Statement | The Board report (data for the browser's print; the server renders no PDF, ADR-0024) shows, for the whole company and not for the reader: **the tiles** (the requests in progress: loans `EN_APROBACION`, `APROBADO`, `EN_LIBERACION` and `AUTORIZADO`; the pending approvals: credits `EN_APROBACION`, releases `EN_LIBERACION`, exceptions `PENDIENTE` and lots with a cancellation waiting; the outstanding capital: the sum of the balances of the `VIGENTE` loans; the alert count); **the alerts first**; **every loan that was requested** (any status but `COTIZACION` and `DESCARTADO`), with its route (the stored one, else the one the Gerencia's limit in force gives while its credit is open) and the signatures of its release in the order given (seat, signer, time); and **the log**, newest first, up to 2 000 rows with the flag that says more exist (UC-ASO-087 pages the whole). **An alert** is a row of the association's log with its flag set, which BR-ASO-032 marks (a difference, a rejection, an exception, a limit or rate change), in the last 30 days, newest first: the builder's reading, the list not defining "alert" (reported to the user). Nothing is written. |
| Source | T-ASOC list, S6 (BR-ASO-031; ASOC338 L41162-41168, not verified here); V338:Q1; ADR-0024. The meaning of an alert, the 30 days, the 2 000-row cap and the tiles' exact sets are the builder's provisional choices |
| Status | Draft |
| Enforced by | UC-ASO-085 |
| Related / Conflicts | BR-ASO-016 (the route), BR-ASO-020 (the signatures), BR-ASO-032 (the log and its flag), BR-ASO-028 (exceptions), BR-ASO-027 (a lot's cancellation) |
| Last reviewed | 2026-12-20 |

### BR-ASO-032: The association's log is append-only and flags what needs a second look
| Field | Value |
|---|---|
| Statement | The association's log ("bitácora", table `association_log`) is **append-only for every role**: no update, no delete, no truncate, the table's owner included (a database trigger and the application role's grants). **Every association write adds one row** with its event code, subject, actor, time and a `detail` of codes, numbers and dates, never text meant for a person and never a whole account number. **A row is flagged** when it records a difference (a payroll saving that differs from the instruction; a payment that is not the planned amount, a lot's deduction other than what was asked), a rejection (a credit, a release, a lot's cancellation request, its approval or its rejection), an exception authorised or revoked, an unfavourable reception, a voided payment or disbursement, a change of the Gerencia's limit or a Board rate agreement (the rate agreement's row was not flagged before S6: UC-ASO-012's service now sets it). Reading the log is for `association_report.read` (UC-ASO-085, UC-ASO-087). |
| Source | T-ASOC list, S6 (BR-ASO-032; V338's "bitácora"); V338:Q1; migrations `aso_core` (the table) and `aso_release` (the append-only trigger) |
| Status | Draft |
| Enforced by | UC-ASO-087, UC-ASO-085, UC-ASO-084 (the copy writes a row); the database: `association_log_append_only` and `association_log_no_truncate_tg` (TC-ASO-049-11, the test as the owner role), the application role's grants (SELECT and INSERT only) |
| Related / Conflicts | BR-ASO-015 (the loan's trail is its rows of this log), BR-ASO-004 (a masked account in `detail`), BR-AUD-001 and ADR-0010 (the `audit_event` is written beside every row: the two are separate records with separate readers; no conflict) |
| Last reviewed | 2026-12-20 |

### BR-ASO-034: The phone view and the downloadable copy are staff's read-only renderings
| Field | Value |
|---|---|
| Statement | The statement's **phone-width view** and its **downloadable copy** (one self-contained HTML file: no script, no external resource, every stored text escaped) are read-only renderings of the statement (BR-ASO-030), **made by staff**: there is **no member sign-in, no link sent to a member, and no member data beyond the statement**. The copy's making is a write to the log and to the audit trail (it takes a member's figures out of the system, as the plan's export does, UC-ASO-057): the actor, the member and the date. |
| Source | T-ASOC list, S6 (BR-ASO-034; ASOC338 L40491-40494 and L40478-40486, checked 2026-12-20); V338:Q1. Logging the copy follows UC-ASO-057's precedent (the builder's choice, reported) |
| Status | Draft |
| Enforced by | UC-ASO-083, UC-ASO-084 |
| Related / Conflicts | BR-ASO-030, BR-ASO-004, BR-ASO-032 |
| Last reviewed | 2026-12-20 |
