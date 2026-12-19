# BR-ASO: The solidarity association's member services

The association's own business (ADR-0030, V338:Q1): members, payroll deduction instructions, the Board's rates, the authorisation matrix; later slices add savings, credit and releases. Written for slice T-ASOC S1 (2026-12-19), extended for S2 (savings, BR-ASO-007..009) and S3 (the loan simulator, BR-ASO-011..014); every rule is **Draft** but BR-ASO-013, which the user decided (V338:Q9); **the accountant and the Board: pendiente** (the limit, the default accounts and the rates are provisional). The association's chart is BR-COA-001's `OWN` scheme.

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
| Enforced by | UC-ASO-001, UC-ASO-002 |
| Related / Conflicts | BR-COA-007 (a system role's account) |
| Last reviewed | 2026-12-19 |

### BR-ASO-003: The association's members
| Field | Value |
|---|---|
| Statement | The employer's code is unique in the company, and so is the legacy code when given. `ACTIVO` needs an affiliation date between the hire date and today; `INACTIVO` needs a leaving date from the affiliation date to today; a leaving date only on an `INACTIVO` member. A member is numbered `ASO-NNNNNN`, one more than the company's highest (the number has no year: Open conflict #55 against BR-NUM-002, decided provisionally under V338:Q6). Quotes and requests need an `ACTIVO` member. |
| Source | ASOC338 L40658-40666, L41030; V338:Q6 |
| Status | Draft |
| Enforced by | UC-ASO-003, UC-ASO-004, UC-ASO-005, UC-ASO-006 |
| Related / Conflicts | BR-NUM-002 (Confirmed; conflict #55: the association's numbers have no year) |
| Last reviewed | 2026-12-19 |

### BR-ASO-004: A member's bank details
| Field | Value |
|---|---|
| Statement | The bank details are given whole or not at all: the bank (from `org.api.BankInstitutions`), the account type and the number (digits, spaces or hyphens, 6 to 34 characters). Without `association_member.bank_read` the number is shown masked: `****` and at most its last four characters, never any of its first four (a number of 8 or fewer characters shows fewer, a number of 4 or fewer none). Any change of the details clears their verification, and the verifier is another person than whoever last set them, the administrator included. A disbursement by transfer needs verified details (slice S4). |
| Source | ASOC338 L40676; BR-SUP-023's and BR-PAY-042's pattern |
| Status | Draft |
| Enforced by | UC-ASO-004, UC-ASO-007, UC-ASO-008 |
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
| Enforced by | UC-ASO-011, UC-ASO-012, UC-ASO-030 |
| Related / Conflicts | BR-ASO-012, BR-ASO-033 |
| Last reviewed | 2026-12-19 |

### BR-ASO-011: The four loan products
| Field | Value |
|---|---|
| Statement | There are four products, a code enum and not data: `FINANCIAMIENTO` (13 to 60 monthly instalments) and `EXTRAFINANCIAMIENTO` (1 to 12), repaid in instalments (`ASO_TERM_OUT_OF_RANGE`), and the single-payment `BONO14` and `AGUINALDO`, repaid once at maturity with simple interest on days over a day base of 365 or 360 (365 by default). `BONO14` is disbursed in December or in January to June and its default maturity is the next 14 July; `AGUINALDO` in July to November and its default maturity is 15 December of the same year (`ASO_SEASON_INVALID` for a disbursement outside the season). A given maturity is after the disbursement date. An instalment product takes a term, no maturity and no day base; a single-payment product takes no term. **Provisional**: the products as code, not data, and the seasons, for the Board. |
| Source | ASOC338 L40634, L40845, L41170-41174, L42438; T-ASOC list S3 |
| Status | Draft |
| Enforced by | UC-ASO-030, UC-ASO-032 |
| Related / Conflicts | BR-ASO-013, BR-ASO-014 |
| Last reviewed | 2026-12-19 |

### BR-ASO-012: The rate of a loan: band, vehicle, free rate
| Field | Value |
|---|---|
| Statement | The band follows the amount: up to Q100,000.00 (`HASTA_100K`), Q100,000.01 to Q101,000.00 (`TRAMO_100K_101K`), above Q101,000.00 (`MAYOR_101K`). Policy `TARIFARIO` takes the amount's band; `VEHICULO` takes the vehicle band and needs a documented note of 1 to 300 characters (`ASO_VEHICLE_NOTE_REQUIRED`). The rate is the band's at the disbursement date (BR-ASO-010); a band with no rate cannot be simulated at the tariff (`ASO_RATE_UNDEFINED`) and cannot be formalised (`ASO_RATE_NOT_FORMALISABLE`, raised from the quote's save, slice S4). Policy `LIBRE` takes a free rate in basis points (0 to 10 000) for simulation only: it is never formalised. A formalised loan keeps its rate. **Provisional**: the middle band's rate is undefined until the Board agrees one. |
| Source | ASOC338 L41989, L41993-41996, L40848; T-ASOC list S3 |
| Status | Draft |
| Enforced by | UC-ASO-030 |
| Related / Conflicts | BR-ASO-010 |
| Last reviewed | 2026-12-19 |

### BR-ASO-013: Exact amortisation
| Field | Value |
|---|---|
| Statement | A plan is computed in exact integer arithmetic (rates in basis points; interest of a period half-up(balance x bps / 120 000), of a single payment half-up(capital x bps x days / (base x 10 000)); each figure rounded half-up to the cent once, never floating point) in five methods: `ANTICIPADA` (a level instalment, the first at disbursement with no interest), `VENCIDA` (a level instalment, the first one month after), `CAPITAL_UNIFORME` (half-up(P / n) of capital plus the period's interest), `PLAN_VARIABLE` (a given instalment) and `UNICO` (one payment at maturity). In every method any instalment but the last may be overridden, and the last is the balance plus its interest, so it absorbs what rounding left. Instalments fall monthly on the disbursement's day; a start on a month-end stays on month-ends. The capital of a plan sums to its principal. A plan may differ from V338's floating-point one by a cent. |
| Source | V338:Q9 (user, 2026-12-19, exact over V338's floating point; register); ADR-0030 "Loan math"; ASOC338 L40828-40842, L40851 |
| Status | Confirmed |
| Enforced by | UC-ASO-030, UC-ASO-031 |
| Related / Conflicts | ADR-0005 (money is integer cents), BR-ASO-014 |
| Last reviewed | 2026-12-19 |

### BR-ASO-014: The limits of a plan
| Field | Value |
|---|---|
| Statement | Every instalment covers its interest (`ASO_INSTALMENT_BELOW_INTEREST`, with the instalment's number and its interest); no plan settles the loan before its term (`ASO_PLAN_SETTLES_EARLY`, with the instalment's number); the amount is at least one cent for each instalment (`ASO_AMOUNT_BELOW_TERM`); the disbursement year is plausible, 2000 to 2100 (`VALIDATION_FAILED`). Nothing is computed past a refusal. |
| Source | ASOC338 L40836, L40838, L40845-40850; T-ASOC list S3 (the plausible years are the build's choice, as UC-ASO-023's) |
| Status | Draft |
| Enforced by | UC-ASO-030 |
| Related / Conflicts | BR-ASO-013 |
| Last reviewed | 2026-12-19 |

### BR-ASO-016: Who approves a credit
| Field | Value |
|---|---|
| Statement | A credit up to the Gerencia's limit, inclusive, is approved by a holder of `association_credit.approve`; above it, by a holder of `association_credit.approve_unlimited` (the Junta). A limit of 0 sends every credit to the Junta. The route is computed at the decision from the limit then in force, so lowering the limit re-routes the open requests. Changing the limit takes an act reference and a holder of `association_policy.update`. (The credit's approval comes with slice S3; the limit and the matrix are slice S1's.) |
| Source | ASOC338 L42059-42093, L42091 |
| Status | Draft |
| Enforced by | UC-ASO-013, UC-ASO-014 |
| Related / Conflicts | BR-ASO-033, BR-APR-002 |
| Last reviewed | 2026-12-19 |

### BR-ASO-033: Seats are permission codes
| Field | Value |
|---|---|
| Statement | The Junta acts as the holders of `association_policy.update` and of a credit's `approve_unlimited`; the seats are codes: Presidencia `association_release.sign_presidency`, Vicepresidencia `association_release.sign_vice_presidency`, Tesorería `association_release.sign_treasury` and Gerencia administrativa `association_credit.approve`. The authorisation matrix lists the active users whose profile holds each code. There is no seat password and no approval key (V338's local seat passwords are not ported: V338:Q6, BR-APR-002 and BR-APR-007 apply). |
| Source | V338:Q6; ASOC338 L41999-42110 (the seat passwords, not ported) |
| Status | Draft |
| Enforced by | UC-ASO-012, UC-ASO-013, UC-ASO-014 |
| Related / Conflicts | BR-APR-002, BR-APR-007 |
| Last reviewed | 2026-12-19 |
