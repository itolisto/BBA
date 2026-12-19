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

## Actors

- **Association operator** (`ASO_OPERACIONES`): registers members, their bank details and instructions.
- **Association manager** (`ASO_GERENCIA`): verifies bank details (provisional).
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

### Association manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-008 | Verify a member's bank details (another person) | `POST /api/v1/association/members/{id}/bank/verify` | `association_member.verify` | BR-ASO-004 |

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

## Implementation Status

| UC | Status |
|---|---|
| UC-ASO-001 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-002 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-003 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-004 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-005 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-006 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-007 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-008 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-009 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-010 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-011 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-012 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-013 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |
| UC-ASO-014 | Implemented (backend, slice T-ASOC S1, 2026-12-19; the web area is stage 4 of the slice) |

Built 2026-12-19: backend module `association` (package `com.bbacore.association.aso`), migration `aso_core`, the demo association's seeds `db/seeds/025_demo_asoc_profiles.sql`, `045_demo_asoc_chart.sql`, `075_demo_asoc_system_accounts.sql`, `105_demo_asoc_bank_accounts.sql` and `200_demo_association.sql`. Member numbering is one more than the highest, with no year (Open conflict #55 against BR-NUM-002). The member card's savings and loan totals join with their slices.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-ASO-001..014 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-ASO-001..014 |
| `CSRF_TOKEN_INVALID` | 403 | UC-ASO-002, UC-ASO-005..009, UC-ASO-012, UC-ASO-014 |
| `ASO_BANK_ALREADY_VERIFIED` | 409 | UC-ASO-008 |
| `ASO_BANK_MISSING` | 422 | UC-ASO-008 |
| `ASO_BANK_VERIFIER_NOT_INDEPENDENT` | 422 | UC-ASO-008 |
| `ASO_EMPLOYER_CODE_DUPLICATE` | 409 | UC-ASO-005, UC-ASO-006 |
| `ASO_INSTRUCTION_LIMITS` | 422 | UC-ASO-009 |
| `ASO_INSTRUCTION_MONTH_BACKWARDS` | 422 | UC-ASO-009 |
| `ASO_MEMBER_DATES_INVALID` | 422 | UC-ASO-005, UC-ASO-006, UC-ASO-009 |
| `ASO_MEMBER_NOT_ACTIVE` | 422 | UC-ASO-008, UC-ASO-009 |
| `ASO_NOT_ENABLED` | 409 | UC-ASO-002, UC-ASO-003, UC-ASO-004, UC-ASO-005, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-009, UC-ASO-010, UC-ASO-011, UC-ASO-012, UC-ASO-013, UC-ASO-014 |
| `ASO_RATE_AGREEMENT_DUPLICATE` | 409 | UC-ASO-012 |
| `ASO_RATE_LATER_AGREEMENT` | 409 | UC-ASO-012 |
| `ASO_RATE_UNCHANGED` | 422 | UC-ASO-012 |
| `QUERY_PARAM_INVALID` | 400 | UC-ASO-003, UC-ASO-011 |
| `RESOURCE_NOT_FOUND` | 404 | UC-ASO-002, UC-ASO-004, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-009, UC-ASO-010 |
| `SORT_FIELD_INVALID` | 400 | UC-ASO-003 |
| `VALIDATION_FAILED` | 400 | UC-ASO-002, UC-ASO-005, UC-ASO-006, UC-ASO-007, UC-ASO-009, UC-ASO-012, UC-ASO-014 |
| `VERSION_CONFLICT` | 412 | UC-ASO-002, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-014 |
| `VERSION_REQUIRED` | 428 | UC-ASO-002, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-014 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `association_member.read` | UC-ASO-001, 003, 004, 010, 011, 013 | the association's profiles, `ADMIN`, `CONTADOR`, `AUDITOR` |
| `association_member.create` | UC-ASO-005 | `ASO_OPERACIONES`, `ADMIN` |
| `association_member.update` | UC-ASO-006, 007, 009 | `ASO_OPERACIONES`, `ADMIN` |
| `association_member.verify` | UC-ASO-008 | `ASO_GERENCIA`, `ADMIN` (provisional) |
| `association_member.bank_read` | UC-ASO-004 (the whole number) | `ASO_OPERACIONES`, `ASO_GERENCIA`, `ADMIN` |
| `association_settings.update` | UC-ASO-002 | `CONTADOR`, `ADMIN` |
| `association_policy.update` | UC-ASO-012, UC-ASO-014 | `ASO_JUNTA`, `ADMIN` |

The seat codes `association_credit.approve`, `association_credit.approve_unlimited` and `association_release.sign_*` are listed in the matrix (UC-ASO-013); their endpoints come in slices S3 and S4. Association profiles exist only in the association's tenant (`PERMISSIONS.md`).
