# BR-ASO: The solidarity association's member services

The association's own business (ADR-0030, V338:Q1): members, payroll deduction instructions, the Board's rates, the authorisation matrix; later slices add savings, credit and releases. Written for slice T-ASOC S1 (2026-12-19); every rule is **Draft**, **the accountant and the Board: pendiente** (the limit, the default accounts and the rates are provisional). The association's chart is BR-COA-001's `OWN` scheme.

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
| Enforced by | UC-ASO-006, UC-ASO-009, UC-ASO-010 |
| Related / Conflicts | BR-ASO-003 |
| Last reviewed | 2026-12-19 |

### BR-ASO-006: The employer's contribution
| Field | Value |
|---|---|
| Statement | The employer's contribution is 300 bps of the base, half-up to the cent, shown apart: it is never part of the member's deduction, and the extraordinary deduction does not raise it. Percentages of the base are rounded half-up to the cent. |
| Source | ASOC338 L40639 |
| Status | Draft |
| Enforced by | UC-ASO-009, UC-ASO-010 |
| Related / Conflicts | BR-ASO-005 |
| Last reviewed | 2026-12-19 |

### BR-ASO-010: The rates table
| Field | Value |
|---|---|
| Statement | There are five bands: loans up to Q100,000.00, from Q100,000.01 to Q101,000.00, above Q101,000.00, vehicle (a documented exception) and the savings yield. A Board agreement names its band, a rate in basis points (1 to 10 000), an effective date not before today, an act reference and a reason; its rate must differ from the rate in force and no later agreement of its band may exist. The rate in force at a date is the latest agreement dated on or before it; a band with no rate shows "Por definir" and cannot be formalised. A formalised loan keeps its rate. |
| Source | ASOC338 L41987-42046, L40848 |
| Status | Draft |
| Enforced by | UC-ASO-011, UC-ASO-012 |
| Related / Conflicts | BR-ASO-033 |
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
