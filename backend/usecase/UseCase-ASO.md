# UseCase-ASO

## Module Overview

The solidarity association's member services (ADR-0030, user decision V338:Q1, 2026-12-19): the associates, their payroll deduction instructions, the Board's rates table and the authorisation matrix. It is the first slice (T-ASOC S1) of a module that later holds savings, credit and the releases of funds. A company is an association when it has association settings (BR-ASO-001); the association's own chart is BR-COA-001's `OWN` scheme (V338:Q8, ADR-0030).

Written 2026-12-19 for slice T-ASOC S1 under the user's V338 build gates. **Provisional, pending the accountant and the Board:** the Gerencia's limit, the default accounts, the rates and which profile verifies a member's bank details. Not written here, with where each belongs: savings and the rate's use in a loan (S2), credit and the approval of a request (S3), releases and the lots of discounts (S4 and later).

## Entities

| Entity | Table | Owner | Notes |
|---|---|---|---|
| Association settings | `association_settings` | `association` | One row per company: its presence makes the company an association (BR-ASO-001); the Gerencia's limit |
| Default account | `association_account_default` | `association` | One per operation key (BR-ASO-002) |
| Member | `association_member` | `association` | The associate (BR-ASO-003), its bank details (BR-ASO-004) |
| Payroll instruction | `association_payroll_instruction` | `association` | Append-only, from an effective month (BR-ASO-005) |
| Rate agreement | `association_rate_agreement` | `association` | Append-only, one per Board act (BR-ASO-010) |
| Association log | `association_log` | `association` | Append-only record of what the association's screens show as "Registro" |
| Savings record | `association_saving` | `association` | A member's payroll savings, deposit or withdrawal, numbered `AH-NNNNNN`, voidable while unposted (BR-ASO-007, BR-ASO-008; slice S2) |

## Actors

- **Association operator** (`ASO_OPERACIONES`): registers members, their bank details and instructions, and their savings (payroll records, deposits, withdrawals) and downloads the contributions file for HR.
- **Association manager** (`ASO_GERENCIA`): verifies bank details (provisional) and voids a savings record someone else recorded.
- **The Board** (`ASO_JUNTA`): decides the rates and the limit.
- **Any association user:** reads (`association_member.read`).

## Use Cases by Actor

### Any association user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-001 | Association settings: enabled, limit, account defaults, the caller's seats | `GET /api/v1/association/settings` | `association_member.read` | BR-ASO-001, BR-ASO-002 |
| UC-ASO-003 | List members | `GET /api/v1/association/members` | `association_member.read` | BR-ASO-003 |
| UC-ASO-004 | Get a member: profile, masked bank account, current instruction | `GET /api/v1/association/members/{id}` | `association_member.read` | BR-ASO-003, BR-ASO-004 |
| UC-ASO-010 | A member's instruction history and projected deductions | `GET /api/v1/association/members/{id}/instructions` | `association_member.read` | BR-ASO-005, BR-ASO-006 |
| UC-ASO-011 | The rates table at a date, with the agreements' history | `GET /api/v1/association/rates` | `association_member.read` | BR-ASO-010 |
| UC-ASO-013 | The authorisation matrix | `GET /api/v1/association/matrix` | `association_member.read` | BR-ASO-016, BR-ASO-033 |
| UC-ASO-022 | A member's savings ledger, with running balances (ordinary, extraordinary, employer, own) | `GET /api/v1/association/members/{id}/savings` | `association_member.read` | BR-ASO-008 |
| UC-ASO-023 | Simulate the year's yield distribution | `POST /api/v1/association/members/{id}/savings/yield-simulation` | `association_member.read` | BR-ASO-009 |
| UC-ASO-026 | The month's savings records ("Ahorro por planilla"; flagged first) | `GET /api/v1/association/savings` | `association_member.read` | BR-ASO-007 |
| UC-ASO-030 | Simulate a loan: product, amount, date, term, method, policy (`TARIFARIO`, `VEHICULO`, `LIBRE`), custom instalments | `POST /api/v1/association/loan-simulations` | `association_member.read` | BR-ASO-010, BR-ASO-011, BR-ASO-012, BR-ASO-013, BR-ASO-014 |
| UC-ASO-031 | Export a simulated plan as PDF or XLSX | `POST /api/v1/association/loan-simulations/export` | `association_member.read` | BR-ASO-013 |
| UC-ASO-032 | The loan products, with their terms, seasons and bases | `GET /api/v1/association/loan-products` | `association_member.read` | BR-ASO-011 |

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-002 | Set an operation's default account | `PUT /api/v1/association/settings/accounts/{key}` | `association_settings.update` | BR-ASO-002 |

### Association operator Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-005 | Create a member | `POST /api/v1/association/members` | `association_member.create` | BR-ASO-003 |
| UC-ASO-006 | Update a member's data, status and dates | `PATCH /api/v1/association/members/{id}` | `association_member.update` | BR-ASO-003, BR-ASO-005 |
| UC-ASO-007 | Set or clear a member's bank details | `PUT /api/v1/association/members/{id}/bank` | `association_member.update` | BR-ASO-004 |
| UC-ASO-009 | Record the member's payroll instruction from a month | `POST /api/v1/association/members/{id}/instructions` | `association_member.update` | BR-ASO-005, BR-ASO-006 |
| UC-ASO-020 | Record the month's payroll savings confirmed by HR (salary, ordinary, extraordinary, employer) | `POST /api/v1/association/members/{id}/savings/payroll` | `association_saving.create` | BR-ASO-007, BR-ASO-006 |
| UC-ASO-021 | Record a deposit or withdrawal of ordinary or extraordinary savings | `POST /api/v1/association/members/{id}/savings/movements` | `association_saving.create` | BR-ASO-008, BR-ASO-007 |
| UC-ASO-024 | The contributions file for HR: the month's enabled instructions (CSV) | `GET /api/v1/association/payroll-instructions/export` | `association_saving.create` | BR-ASO-005, BR-ASO-006 |

### Association manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-008 | Verify a member's bank details (another person) | `POST /api/v1/association/members/{id}/bank/verify` | `association_member.verify` | BR-ASO-004 |
| UC-ASO-025 | Void an unposted savings record (another person) | `POST /api/v1/association/savings/{id}/void` | `association_saving.void` | BR-ASO-008, BR-APR-007 |

### The Board Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-012 | Record a Board rate agreement | `POST /api/v1/association/rates` | `association_policy.update` | BR-ASO-010, BR-ASO-033 |
| UC-ASO-014 | Change the Gerencia limit (with an act reference) | `PUT /api/v1/association/matrix/limit` | `association_policy.update` | BR-ASO-016, BR-ASO-033 |

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Every endpoint but UC-ASO-001 answers `ASO_NOT_ENABLED` (409) when the company has no association settings (BR-ASO-001).

- [UC-ASO-001: Association settings: enabled, limit, account defaults, the caller's seats](ASO/UC-ASO-001.md)

- [UC-ASO-002: Set an operation's default account](ASO/UC-ASO-002.md)

- [UC-ASO-003: List members](ASO/UC-ASO-003.md)

- [UC-ASO-004: Get a member: profile, masked bank account, current instruction](ASO/UC-ASO-004.md)

- [UC-ASO-005: Create a member](ASO/UC-ASO-005.md)

- [UC-ASO-006: Update a member's data, status and dates](ASO/UC-ASO-006.md)

- [UC-ASO-007: Set or clear a member's bank details](ASO/UC-ASO-007.md)

- [UC-ASO-008: Verify a member's bank details (another person)](ASO/UC-ASO-008.md)

- [UC-ASO-009: Record the member's payroll instruction from a month](ASO/UC-ASO-009.md)

- [UC-ASO-010: A member's instruction history and projected deductions](ASO/UC-ASO-010.md)

- [UC-ASO-011: The rates table at a date, with the agreements' history](ASO/UC-ASO-011.md)

- [UC-ASO-012: Record a Board rate agreement](ASO/UC-ASO-012.md)

- [UC-ASO-013: The authorisation matrix](ASO/UC-ASO-013.md)

- [UC-ASO-014: Change the Gerencia limit (with an act reference)](ASO/UC-ASO-014.md)

- [UC-ASO-020: Record the month's payroll savings confirmed by HR](ASO/UC-ASO-020.md)

- [UC-ASO-021: Record a deposit or withdrawal of ordinary or extraordinary savings](ASO/UC-ASO-021.md)

- [UC-ASO-022: A member's savings ledger, with running balances (ordinary, extraordinary, employer, own)](ASO/UC-ASO-022.md)

- [UC-ASO-023: Simulate the year's yield distribution](ASO/UC-ASO-023.md)

- [UC-ASO-024: The contributions file for HR: the month's enabled instructions (CSV)](ASO/UC-ASO-024.md)

- [UC-ASO-025: Void an unposted savings record (another person)](ASO/UC-ASO-025.md)

- [UC-ASO-026: The month's savings records ("Ahorro por planilla"; flagged first)](ASO/UC-ASO-026.md)

- [UC-ASO-030: Simulate a loan](ASO/UC-ASO-030.md)

- [UC-ASO-031: Export a simulated plan as PDF or XLSX](ASO/UC-ASO-031.md)

- [UC-ASO-032: The loan products, with their terms, seasons and bases](ASO/UC-ASO-032.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-ASO-001 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-002 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-003 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-004 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-005 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-006 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-007 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-008 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-009 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-010 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-011 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-012 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-013 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-014 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-020 | Backend implemented 2026-12-19 (T-ASOC S2 stage 1: `AssociationSavingService`/`AssociationSavingController`, migration `aso_savings`, `AssociationSavingApiTest`); web pending (stage 2) |
| UC-ASO-021 | Backend implemented 2026-12-19 (T-ASOC S2 stage 1: `AssociationSavingService`/`AssociationSavingController`, migration `aso_savings`, `AssociationSavingApiTest`); web pending (stage 2) |
| UC-ASO-022 | Backend implemented 2026-12-19 (T-ASOC S2 stage 1: `AssociationSavingService`/`AssociationSavingController`, migration `aso_savings`, `AssociationSavingApiTest`); web pending (stage 2) |
| UC-ASO-023 | Backend implemented 2026-12-19 (T-ASOC S2 stage 1: `AssociationSavingService`/`AssociationSavingController`, migration `aso_savings`, `AssociationSavingApiTest`); web pending (stage 2) |
| UC-ASO-024 | Backend implemented 2026-12-19 (T-ASOC S2 stage 1: `AssociationSavingService`/`AssociationSavingController`, migration `aso_savings`, `AssociationSavingApiTest`); web pending (stage 2) |
| UC-ASO-025 | Backend implemented 2026-12-19 (T-ASOC S2 stage 1: `AssociationSavingService`/`AssociationSavingController`, migration `aso_savings`, `AssociationSavingApiTest`); web pending (stage 2) |
| UC-ASO-026 | Backend implemented 2026-12-19 (T-ASOC S2 stage 1: `AssociationSavingService`/`AssociationSavingController`, migration `aso_savings`, `AssociationSavingApiTest`); web pending (stage 2) |
| UC-ASO-030 | Backend implemented 2026-12-19 (T-ASOC S3 stage 2: `AssociationLoanSimulationService`/`AssociationLoanController`, `LoanProducts`, `AssociationLoanApiTest`; the engine `association.loan.Amortisation`, commit 4a040aaa, tests TC-ASO-030-01..08); web pending (stage 3) |
| UC-ASO-031 | Designed (endpoint built in S3 stage 2); narrowed 2026-12-19 to the simulation's export, the loan plan's export is a new use case written with S4 |
| UC-ASO-032 | Backend implemented 2026-12-19 (T-ASOC S3 stage 2: `AssociationLoanProductsService`/`AssociationLoanController`, `LoanProducts`, `AssociationLoanApiTest`); web pending (stage 3) |

Built 2026-12-19: backend module `association` (package `com.bbacore.association.aso`), migration `aso_core`, the demo association's seeds `db/seeds/025_demo_asoc_profiles.sql`, `045_demo_asoc_chart.sql`, `075_demo_asoc_system_accounts.sql`, `105_demo_asoc_bank_accounts.sql` and `200_demo_association.sql`. Member numbering is one more than the highest, with no year (Open conflict #55 against BR-NUM-002). The member card's savings and loan totals join with their slices. Slice S2 stage 1 (2026-12-19, backend): migration `aso_savings` (`V20261219048500`), the savings records `AH-NNNNNN` (UC-ASO-020..026), the codes `association_saving.create` (`ASO_OPERACIONES`) and `association_saving.void` (`ASO_GERENCIA`), the demo's savings in `200_demo_association.sql`; savings numbers follow the same yearless exception as the members' (#55).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-ASO-001..014, UC-ASO-020..026, UC-ASO-030..032 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-ASO-001..014, UC-ASO-020..026, UC-ASO-030..032 |
| `CSRF_TOKEN_INVALID` | 403 | UC-ASO-002, UC-ASO-005..009, UC-ASO-012, UC-ASO-014, UC-ASO-020, UC-ASO-021, UC-ASO-023, UC-ASO-025, UC-ASO-030, UC-ASO-031 |
| `ASO_BANK_ALREADY_VERIFIED` | 409 | UC-ASO-008 |
| `ASO_BANK_MISSING` | 422 | UC-ASO-008 |
| `ASO_BANK_VERIFIER_NOT_INDEPENDENT` | 422 | UC-ASO-008 |
| `ASO_EMPLOYER_CODE_DUPLICATE` | 409 | UC-ASO-005, UC-ASO-006 |
| `ASO_EMPLOYER_OVER_LIMIT` | 422 | UC-ASO-020 |
| `ASO_INSTRUCTION_LIMITS` | 422 | UC-ASO-009 |
| `ASO_INSTRUCTION_MONTH_BACKWARDS` | 422 | UC-ASO-009 |
| `ASO_MEMBER_DATES_INVALID` | 422 | UC-ASO-005, UC-ASO-006, UC-ASO-009, UC-ASO-020, UC-ASO-021 |
| `ASO_MEMBER_NOT_ACTIVE` | 422 | UC-ASO-008, UC-ASO-009, UC-ASO-020, UC-ASO-021 |
| `ASO_NOT_ENABLED` | 409 | UC-ASO-002, UC-ASO-003, UC-ASO-004, UC-ASO-005, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-009, UC-ASO-010, UC-ASO-011, UC-ASO-012, UC-ASO-013, UC-ASO-014, UC-ASO-020..026, UC-ASO-030..032 |
| `ASO_PAYROLL_SAVING_DUPLICATE` | 409 | UC-ASO-020 |
| `ASO_RATE_AGREEMENT_DUPLICATE` | 409 | UC-ASO-012 |
| `ASO_RATE_LATER_AGREEMENT` | 409 | UC-ASO-012 |
| `ASO_RATE_UNCHANGED` | 422 | UC-ASO-012 |
| `ASO_RATE_UNDEFINED` | 422 | UC-ASO-023, UC-ASO-030, UC-ASO-031 |
| `ASO_TERM_OUT_OF_RANGE` | 422 | UC-ASO-030, UC-ASO-031 |
| `ASO_SEASON_INVALID` | 422 | UC-ASO-030, UC-ASO-031 |
| `ASO_RATE_NOT_FORMALISABLE` | 422 | UC-ASO-040 (slice S4; declared in S3) |
| `ASO_VEHICLE_NOTE_REQUIRED` | 422 | UC-ASO-030, UC-ASO-031 |
| `ASO_INSTALMENT_BELOW_INTEREST` | 422 | UC-ASO-030, UC-ASO-031 |
| `ASO_PLAN_SETTLES_EARLY` | 422 | UC-ASO-030, UC-ASO-031 |
| `ASO_AMOUNT_BELOW_TERM` | 422 | UC-ASO-030, UC-ASO-031 |
| `ASO_SAVING_BELOW_ZERO` | 422 | UC-ASO-021, UC-ASO-025 |
| `ASO_SAVING_DIFFERENCE_REASON` | 422 | UC-ASO-020 |
| `ASO_SAVING_POSTED` | 409 | UC-ASO-025 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-ASO-025 |
| `QUERY_PARAM_INVALID` | 400 | UC-ASO-003, UC-ASO-011, UC-ASO-022, UC-ASO-024, UC-ASO-026, UC-ASO-031 |
| `PAGE_SIZE_INVALID` | 400 | UC-ASO-026 |
| `RESOURCE_NOT_FOUND` | 404 | UC-ASO-002, UC-ASO-004, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-009, UC-ASO-010, UC-ASO-020..023, UC-ASO-025 |
| `SORT_FIELD_INVALID` | 400 | UC-ASO-003, UC-ASO-026 |
| `VALIDATION_FAILED` | 400 | UC-ASO-002, UC-ASO-005, UC-ASO-006, UC-ASO-007, UC-ASO-009, UC-ASO-012, UC-ASO-014, UC-ASO-020, UC-ASO-021, UC-ASO-023, UC-ASO-025, UC-ASO-030, UC-ASO-031 |
| `VERSION_CONFLICT` | 412 | UC-ASO-002, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-014, UC-ASO-025 |
| `VERSION_REQUIRED` | 428 | UC-ASO-002, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-014, UC-ASO-025 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-ASO-020, UC-ASO-021 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `association_member.read` | UC-ASO-001, 003, 004, 010, 011, 013, 022, 023, 026, 030, 031, 032 | the association's profiles, `ADMIN`, `CONTADOR`, `AUDITOR` |
| `association_member.create` | UC-ASO-005 | `ASO_OPERACIONES`, `ADMIN` |
| `association_member.update` | UC-ASO-006, 007, 009 | `ASO_OPERACIONES`, `ADMIN` |
| `association_member.verify` | UC-ASO-008 | `ASO_GERENCIA`, `ADMIN` (provisional) |
| `association_member.bank_read` | UC-ASO-004 (the whole number) | `ASO_OPERACIONES`, `ASO_GERENCIA`, `ADMIN` |
| `association_saving.create` | UC-ASO-020, 021, 024 | `ASO_OPERACIONES`, `ADMIN` |
| `association_saving.void` | UC-ASO-025 | `ASO_GERENCIA`, `ADMIN` (not `ASO_OPERACIONES`: recording and voiding are two people) |
| `association_settings.update` | UC-ASO-002 | `CONTADOR`, `ADMIN` |
| `association_policy.update` | UC-ASO-012, UC-ASO-014 | `ASO_JUNTA`, `ADMIN` |

The seat codes `association_credit.approve`, `association_credit.approve_unlimited` and `association_release.sign_*` are listed in the matrix (UC-ASO-013); their endpoints come in slices S3 and S4. Association profiles exist only in the association's tenant (`PERMISSIONS.md`).
