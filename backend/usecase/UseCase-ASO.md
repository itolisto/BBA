# UseCase-ASO

## Module Overview

The solidarity association's member services (ADR-0030, user decision V338:Q1, 2026-12-19): the associates, their payroll deduction instructions, the Board's rates table and the authorisation matrix. It is the first slice (T-ASOC S1) of a module that later holds savings, credit and the releases of funds. A company is an association when it has association settings (BR-ASO-001); the association's own chart is BR-COA-001's `OWN` scheme (V338:Q8, ADR-0030).

Written 2026-12-19 for slice T-ASOC S1 under the user's V338 build gates. **Provisional, pending the accountant and the Board:** the Gerencia's limit, the default accounts, the rates and which profile verifies a member's bank details. Not written here, with where each belongs: savings and the rate's use in a loan (S2), credit and the approval of a request (S3), releases and the lots of discounts (S4 and later).

Slice T-ASOC S4, stage 1 (designed 2026-12-19, UC-ASO-040..048, 055, 057 and 058): the credit workflow up to the approval and the pagaré's issue. A quote is saved for an active member (a folio `SC-NNNNNN`), received with the signed request's reference and the analysis (a favourable one opens the `ASOC_CREDIT` approval round, ADR-0017 amendment 25), approved or rejected by the holder of the route's permission (the Gerencia up to the limit, the Junta above it; three distinct people: the creator, the analyst and the decider, BR-ASO-017), which stores the plan and numbers the contract `CT-NNNNNN`, and the pagaré `PG-NNNNNN` is issued with its places. The printed request, contract and pagaré are the browser's print of data the server answers (UC-ASO-048; ADR-0024: no PDF on the server). Not here, with where each belongs: the signed pagaré's file, the release's two signatures and the loan's number (S4 stage 2, UC-ASO-049..051), the disbursement and its entry (S4 stage 3, UC-ASO-052..054 and 056) and the loan's payments (S5). **Provisional:** who holds `association_loan.analyze` (`ASO_OPERACIONES`), that a holder of `association_credit.approve_unlimited` may decide any amount, the print view instead of a PDF and the lengths of the free texts.

Slice T-ASOC S4, stage 2 (designed 2026-12-19, UC-ASO-049, 050, 051 and 059, UC-ASO-043 and 055 revised): the release of an approved credit. The operator asks for a link and files the signed pagaré once (UC-ASO-059, UC-ASO-049): the service hashes the file (SHA-256, unique among the company's live loans), checks the signing date and the contract's signed reference, and submits the loan's `ASOC_RELEASE` approval round (ADR-0017 amendment 26), the loan going `EN_LIBERACION`; two seat holders (Presidencia, Vicepresidencia, Tesorería, BR-ASO-033) sign it, each as one seat and two different people, the stored hash rechecked before each signature (UC-ASO-050); the second signature authorises the loan (`AUTORIZADO`), numbers it `PR-NNNNNN` and its disbursement order `SD-NNNNNN` and freezes the member's payee fingerprint; a signer may reject instead (UC-ASO-051, provisional). "Autorizaciones de crédito" lists the releases to sign beside the credits (UC-ASO-055). Not here: the disbursement and its entry (S4 stage 3, UC-ASO-052..054, 056) and the payments (S5). **Provisional:** the signer's rejection, the 8 MB limit, the payee fingerprint's content (the bank code, the type and the number) and that the ask has its own id (059) because a use case has one endpoint. The migration is `V20261219060100__aso_release`.

Slice T-ASOC S4, stage 3 (designed 2026-12-20, UC-ASO-052..054 and 056, UC-ASO-043 revised): the disbursement of an authorised loan, in Treasury. The treasurer sees the orders waiting, the loans `AUTORIZADO` (UC-ASO-052; the member's account number whole for a holder of `association_member.bank_read`, masked for the others) and prints an order from its data (UC-ASO-056: JSON, never a PDF, ADR-0024). Recording the disbursement (UC-ASO-053) re-checks the member (active, same identity, for a transfer verified bank details whose payee is the one frozen at the release, and BR-PAY-042's destination-bank check copied here), refuses a recorder who signed the release, claims the bank reference, numbers `DS-NNNNNN`, posts the EG (debit the receivable account, credit the bank account's ledger account) and moves the loan to `VIGENTE`. The void (UC-ASO-054) reverses the entry, frees a transfer's reference (a cheque keeps its number), returns the loan to `AUTORIZADO` and is refused once a payment is applied; its voider is never the recorder, the administrator included. Rule BR-ASO-021 (Draft); the database side is the migration `V20261219060200__aso_disbursement` (the table `association_disbursement`, its document-pattern pair, the loan's standing columns). The permissions are new: `association_disbursement.create`, `.read` and `.void`.
Slice T-ASOC S5, stage 1 (specified 2026-12-20, UC-ASO-060..078, UC-ASO-043 and UC-ASO-054 revised; backend and web follow in the next stages): the association's collections. **HR's lot of discounts**: the month's due instalments are previewed (UC-ASO-060, exceptions applied, blockers shown), issued as one lot `RH-YYYYMM-NNN` with its frozen rows and its XLSX (UC-ASO-061, one live lot per month), listed and read (UC-ASO-062, UC-ASO-075), downloaded (UC-ASO-063) and recorded as sent to HR (UC-ASO-064); HR's return is asked as an upload (UC-ASO-074) and confirmed (UC-ASO-065: the server's own copy and its SHA-256, read cell by cell, the payroll entry's reference, date and total checked), and the last clean return is applied once (UC-ASO-066): one payment per loan, interest first, oldest instalment first, the unpaid carried as arrears with no penalty. A lot is cancelled by a request (UC-ASO-067) that another person approves or rejects (UC-ASO-068, UC-ASO-076; the `ASOC_LOT_CANCEL` round, ADR-0017 amendment 27). **Manual payments** (UC-ASO-069: an instalment, a recovery of arrears or an extra capital payment that keeps the instalment and shortens the plan, the original instalments never changed) are voided by another person than the recorder while they are the loan's last and unposted (UC-ASO-070); the loan's live plan is read in UC-ASO-078. **Exceptions to an instalment** are requested (UC-ASO-071), decided by the credit's route by another person (UC-ASO-072), revoked (UC-ASO-077) and queued (UC-ASO-073). A loan in an open lot or with an open exception takes payments from the lot only. Nothing posts in S5: the payments' and the lot's `entry_id` stay empty until S6. **Provisional, pending the accountant and the client:** which profiles record, apply, void, request and decide (the build log of `docs/decisions/lists/v338/T-ASOC.md`).

Slice T-ASOC S6, stage 2 (built 2026-12-20, UC-ASO-083..087; the posting use cases UC-ASO-080..082 are stage 1, below): the read side. A member's statement as at a date and its self-contained HTML copy, the Board report, the HR deduction summary of a month and the association's log. **The server renders no PDF** (ADR-0024, the coordinator's 2026-12-19 correction): each answers the document's data and the browser prints it; `format=pdf` is not accepted. New permission `association_report.read` (BR-ASO-031, BR-ASO-032; provisional holders in `PERMISSIONS.md`), new rules BR-ASO-030, 031, 032 and 034 (033 is the seats). No migration. **Provisional, reported:** an "alert" is a flagged row of the log in the last 30 days; the statement's Spanish labels are the builder's own; the copy is audited as the plan's export is.

Slice T-ASOC S6, stage 1 (built 2026-12-20, UC-ASO-080..082): the posting. Each live savings record, manual payment and applied lot is posted once as a `DI` (origin `ASSOCIATION`, reference `AS-<number>`, dated on the movement; the lot as one entry), from the accountant's "Integración contable" queue; the voider is another person and the movement goes back to the queue. **The amounts are the record's, the poster sends accounts only; a payment's and a lot's capital credits the loan's stored receivable account and cannot be changed.** New permissions `association_entry.read`, `.post`, `.void` (provisional holders in `PERMISSIONS.md`), new rule BR-ASO-029, the close check `ASO_MOVEMENTS_UNPOSTED` (UC-PER-006), the migration `aso_posting`. **Provisional, reported:** the counterpart of a deposit, a withdrawal and a payment is a chart account the poster names (not a treasury bank account, so nothing reaches the bank book or its reconciliation); the month is strict, a movement of a closed month stays in the queue and a posting of a closed month is not voided (Open conflict #61); ASOC338 L41126-41160 checked 2026-12-20.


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
| Loan | `association_loan` | `association` | A loan request from its quote to its approval: the frozen terms, the analysis, the credit's round, the contract and the pagaré (BR-ASO-015, BR-ASO-017, BR-ASO-018; slice S4 stage 1), the signed pagaré's file and hash and the release (BR-ASO-019, BR-ASO-020; stage 2); its folio `SC-`, contract `CT-`, pagaré `PG-`, loan `PR-` and order `SD-` numbers are series of the company with no year (Open conflict #55) |
| Loan instalment | `association_loan_instalment` | `association` | The approved plan, one row per instalment, written at the approval and never changed (BR-ASO-018) |
| Release signature | `association_release_signature` | `association` | One row per signature of a loan's release, as one seat; append-only, two per release (BR-ASO-020; slice S4 stage 2) |
| HR deduction lot | `association_lot` | `association` | The month's lot for HR (`RH-YYYYMM-NNN`): its frozen rows, `EMITIDO`, `ENVIADO`, `APLICADO` or `ANULADO`, the cancellation request, the applied return (BR-ASO-024, BR-ASO-026, BR-ASO-027) |
| HR return | `association_lot_return` | `association` | Every upload of HR's return, kept whole with the server's copy of the file and its SHA-256; insert-only (BR-ASO-025) |
| Loan payment | `association_loan_payment` | `association` | A payment applied to a loan (`CB-NNNNNN`): an instalment, a recovery, an extra capital payment or a lot's row; freezes the standing before and after and the split (BR-ASO-022, BR-ASO-023) |
| Plan revision | `association_loan_plan_revision` | `association` | The instalments still to come after an extra capital payment, keyed to that payment; insert-only; the original instalments never change (BR-ASO-023) |
| Instalment exception | `association_instalment_exception` | `association` | A request to collect less than the next instalment (`EX-NNNNNN`), decided by the credit's route (BR-ASO-028) |

## Actors

- **Association operator** (`ASO_OPERACIONES`): registers members, their bank details and instructions, and their savings (payroll records, deposits, withdrawals) and downloads the contributions file for HR.
- **Association manager** (`ASO_GERENCIA`): verifies bank details (provisional) and voids a savings record someone else recorded.
- **The Board** (`ASO_JUNTA`): decides the rates and the limit.
- **Association operator, loans** (`association_loan.create`, `ASO_OPERACIONES`): saves, changes and discards a quote and issues the pagaré.
- **Association operations, analysis** (`association_loan.analyze`, `ASO_OPERACIONES`, provisional; V338 gives the analysis to the Operaciones seat, as `PERMISSIONS.md` and the seeds do, so the Gerencia stays free to decide the credit): receives the signed request and records the analysis, which submits the credit's round.
- **Credit approver** (`association_credit.approve` up to the Gerencia's limit, `association_credit.approve_unlimited` for any amount: `ASO_GERENCIA`, `ASO_JUNTA`): approves or rejects a credit; never the person who created the request nor the analyst.
- **Release signer** (`association_release.sign_presidency`, `.sign_vice_presidency`, `.sign_treasury`: Presidencia, Vicepresidencia and Tesorería de la Junta, `ASO_PRESIDENCIA`, `ASO_VICEPRESIDENCIA`, `ASO_TESORERIA_JD`, `ADMIN`): signs a loan's release as one seat, or rejects it; never the request's creator, an author of the quote, the analyst, the approver nor whoever filed the signed pagaré.
- **Association operator, collections** (`association_lot.create`, `association_lot.cancel`, `association_exception.create`: `ASO_OPERACIONES`; `association_payment.create` also `TESORERIA`; provisional): issues, sends, returns and applies the HR lots, requests a lot's cancellation, records manual payments and requests exceptions.
- **Lot approver** (`association_lot.approve`: `ASO_GERENCIA`; provisional): approves or rejects another person's request to cancel a lot.
- **Exception approver** (`association_exception.approve` up to the Gerencia's limit, `association_exception.approve_unlimited` for any amount: `ASO_GERENCIA`, `ASO_JUNTA`; provisional): decides or revokes an exception, never the one they requested.
- **Accountant, collections** (`association_payment.void`: `CONTADOR`; provisional): voids a manual payment someone else recorded.
- **Any association user:** reads (`association_member.read`, and `association_loan.read` for the loans).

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
| UC-ASO-031 | Export a simulated plan as XLSX (its PDF is the simulator's print view) | `POST /api/v1/association/loan-simulations/export` | `association_member.read` | BR-ASO-013 |
| UC-ASO-032 | The loan products, with their terms, seasons and bases | `GET /api/v1/association/loan-products` | `association_member.read` | BR-ASO-011 |
| UC-ASO-042 | "Solicitudes y cobros": list loans by member, status and product (newest folio first) | `GET /api/v1/association/loans` | `association_loan.read` | BR-ASO-015 |
| UC-ASO-043 | Get a loan: terms, the plan, history | `GET /api/v1/association/loans/{id}` | `association_loan.read` | BR-ASO-013, BR-ASO-015, BR-ASO-018, BR-ASO-019, BR-ASO-020, BR-ASO-021 |
| UC-ASO-048 | The data of a loan's request, contract or pagaré, for the browser's print view | `GET /api/v1/association/loans/{id}/documents/{kind}` | `association_loan.read` | BR-ASO-015, BR-ASO-018 |
| UC-ASO-057 | Export a loan's plan as XLSX | `GET /api/v1/association/loans/{id}/plan` | `association_loan.read` | BR-ASO-013, BR-ASO-015 |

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
| UC-ASO-040 | Save a quote for an active member | `POST /api/v1/association/loans` | `association_loan.create` | BR-ASO-003, BR-ASO-011, BR-ASO-012, BR-ASO-013, BR-ASO-014, BR-ASO-015 |
| UC-ASO-041 | Change a quote | `PATCH /api/v1/association/loans/{id}` | `association_loan.create` | BR-ASO-003, BR-ASO-011, BR-ASO-012, BR-ASO-013, BR-ASO-014, BR-ASO-015 |
| UC-ASO-047 | Issue the pagaré (places of issue and payment) | `POST /api/v1/association/loans/{id}/promissory-note` | `association_loan.create` | BR-ASO-015, BR-ASO-018 |
| UC-ASO-049 | File the signed pagaré, once: its hash, signing date and contract reference; it submits the release | `POST /api/v1/association/loans/{id}/promissory-note/confirm` | `association_loan.create` | BR-ASO-018, BR-ASO-019, BR-ASO-020, BR-APR-002 |
| UC-ASO-059 | Ask to upload the signed pagaré | `POST /api/v1/association/loans/{id}/promissory-note/upload` | `association_loan.create` | BR-ASO-019 |
| UC-ASO-058 | Discard a quote | `POST /api/v1/association/loans/{id}/discard` | `association_loan.create` | BR-ASO-015 |

### Association manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-008 | Verify a member's bank details (another person) | `POST /api/v1/association/members/{id}/bank/verify` | `association_member.verify` | BR-ASO-004 |
| UC-ASO-025 | Void an unposted savings record (another person) | `POST /api/v1/association/savings/{id}/void` | `association_saving.void` | BR-ASO-008, BR-APR-007 |
| UC-ASO-044 | Receive the signed request and record the analysis; a favourable one submits the credit's round | `POST /api/v1/association/loans/{id}/receive` | `association_loan.analyze` | BR-ASO-003, BR-ASO-010, BR-ASO-011, BR-ASO-015, BR-ASO-017, BR-APR-002 |

### Credit approver Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-045 | Approve the credit: the plan is frozen, the contract numbered, the pagaré issued when its places are given | `POST /api/v1/association/loans/{id}/approve` | `association_credit.approve`, `association_credit.approve_unlimited` | BR-ASO-013, BR-ASO-015, BR-ASO-016, BR-ASO-017, BR-ASO-018, BR-APR-002 |
| UC-ASO-046 | Reject the credit, with a reason | `POST /api/v1/association/loans/{id}/reject` | `association_credit.approve`, `association_credit.approve_unlimited` | BR-ASO-015, BR-ASO-016, BR-ASO-017, BR-APR-002 |
| UC-ASO-055 | "Autorizaciones de crédito": the credits the caller may decide and the releases to sign | `GET /api/v1/association/approvals` | `association_credit.approve`, `association_credit.approve_unlimited`, `association_release.sign_presidency`, `association_release.sign_vice_presidency`, `association_release.sign_treasury` | BR-ASO-016, BR-ASO-017, BR-ASO-020, BR-APR-002 |

### Release signer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-050 | Sign the release for one's seat; the second signature authorises the loan | `POST /api/v1/association/loans/{id}/release/sign` | `association_release.sign_presidency`, `association_release.sign_vice_presidency`, `association_release.sign_treasury` | BR-ASO-019, BR-ASO-020, BR-ASO-033, BR-APR-002 |
| UC-ASO-051 | Reject the release, with a reason | `POST /api/v1/association/loans/{id}/release/reject` | `association_release.sign_presidency`, `association_release.sign_vice_presidency`, `association_release.sign_treasury` | BR-ASO-015, BR-ASO-019, BR-ASO-020, BR-APR-002 |

### Treasurer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-052 | "Desembolso de préstamos": the disbursement orders waiting | `GET /api/v1/association/disbursement-orders` | `association_disbursement.read` | BR-ASO-021, BR-ASO-004 |
| UC-ASO-053 | Record the disbursement of an authorised loan and post its EG | `POST /api/v1/association/disbursements` | `association_disbursement.create` | BR-ASO-021, BR-ASO-002, BR-ASO-004, BR-TRE-018 |
| UC-ASO-056 | The data of a disbursement order's printable document | `GET /api/v1/association/disbursement-orders/{loanId}/document` | `association_disbursement.read` | BR-ASO-021, BR-ASO-004 |

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-054 | Void a disbursement: reverse its EG, the loan returns to `AUTORIZADO` | `POST /api/v1/association/disbursements/{id}/void` | `association_disbursement.void` | BR-ASO-021, BR-APR-007, BR-TRE-018 |

### Collections: readers Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-060 | The month's due instalments for HR: a preview, exceptions applied, blockers shown | `GET /api/v1/association/deduction-lots/preview` | `association_lot.read` | BR-ASO-024, BR-ASO-028 |
| UC-ASO-062 | List the lots of discounts for HR | `GET /api/v1/association/deduction-lots` | `association_lot.read` | BR-ASO-024, BR-ASO-025, BR-ASO-026, BR-ASO-027 |
| UC-ASO-075 | Get a lot: its frozen rows, returns, cancellation and events | `GET /api/v1/association/deduction-lots/{id}` | `association_lot.read` | BR-ASO-024, BR-ASO-025, BR-ASO-026, BR-ASO-027 |
| UC-ASO-063 | Download the lot's XLSX | `GET /api/v1/association/deduction-lots/{id}/file` | `association_lot.read` | BR-ASO-024 |
| UC-ASO-073 | The exceptions queue, pending first | `GET /api/v1/association/exceptions` | `association_loan.read` | BR-ASO-028 |
| UC-ASO-078 | Get a loan's live plan: the instalments still to come and what is owed | `GET /api/v1/association/loans/{id}/remaining-plan` | `association_loan.read` | BR-ASO-022, BR-ASO-023 |

### Collections: operator Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-061 | Issue the month's lot and its XLSX | `POST /api/v1/association/deduction-lots` | `association_lot.create` | BR-ASO-024 |
| UC-ASO-064 | Record the sending of the lot to HR | `POST /api/v1/association/deduction-lots/{id}/send` | `association_lot.create` | BR-ASO-024 |
| UC-ASO-074 | Ask to upload HR's return | `POST /api/v1/association/deduction-lots/{id}/returns/upload` | `association_lot.create` | BR-ASO-025 |
| UC-ASO-065 | Confirm HR's return: copy, hash and validate it cell by cell | `POST /api/v1/association/deduction-lots/{id}/returns` | `association_lot.create` | BR-ASO-025 |
| UC-ASO-066 | Apply the lot's last clean return, once: interest first, then the oldest instalment | `POST /api/v1/association/deduction-lots/{id}/apply` | `association_lot.create` | BR-ASO-023, BR-ASO-026 |
| UC-ASO-067 | Request a lot's cancellation | `POST /api/v1/association/deduction-lots/{id}/cancel` | `association_lot.cancel` | BR-ASO-027 |
| UC-ASO-069 | Record a manual payment: an instalment, a recovery of arrears or an extra capital payment | `POST /api/v1/association/loans/{id}/payments` | `association_payment.create` | BR-ASO-022, BR-ASO-023 |
| UC-ASO-071 | Request an exception for the loan's next instalment | `POST /api/v1/association/loans/{id}/exceptions` | `association_exception.create` | BR-ASO-028 |

### Collections: approvers Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-068 | Approve a lot's cancellation (another person) | `POST /api/v1/association/deduction-lots/{id}/cancel/approve` | `association_lot.approve` | BR-ASO-027, BR-APR-002, BR-APR-007 |
| UC-ASO-076 | Reject a lot's cancellation (another person) | `POST /api/v1/association/deduction-lots/{id}/cancel/reject` | `association_lot.approve` | BR-ASO-027, BR-APR-002 |
| UC-ASO-072 | Decide an exception: authorise or reject it, by the credit's route | `POST /api/v1/association/exceptions/{id}/decide` | `association_exception.approve`, `association_exception.approve_unlimited` | BR-ASO-028, BR-ASO-016, BR-APR-002, BR-APR-007 |
| UC-ASO-077 | Revoke an authorised exception (another person than its requester) | `POST /api/v1/association/exceptions/{id}/revoke` | `association_exception.approve`, `association_exception.approve_unlimited` | BR-ASO-028, BR-ASO-016, BR-APR-002, BR-APR-007 |

### Collections: accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-070 | Void a manual payment (another person than its recorder) | `POST /api/v1/association/payments/{id}/void` | `association_payment.void` | BR-ASO-022, BR-ASO-023, BR-APR-007 |

### The Board Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-012 | Record a Board rate agreement | `POST /api/v1/association/rates` | `association_policy.update` | BR-ASO-010, BR-ASO-033 |
| UC-ASO-014 | Change the Gerencia limit (with an act reference) | `PUT /api/v1/association/matrix/limit` | `association_policy.update` | BR-ASO-016, BR-ASO-033 |

### Statements and reports (S6 stage 2) Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-080 | "Integración contable": the movements to post (savings, manual payments, applied lots), and those posted, with their lines | `GET /api/v1/association/postings` | `association_entry.read` | BR-ASO-029, BR-ASO-002 |
| UC-ASO-081 | Post one movement as a DI, with the accounts confirmed | `POST /api/v1/association/postings/{kind}/{id}` | `association_entry.post` | BR-ASO-029, BR-ASO-002, BR-JRN-004 |
| UC-ASO-082 | Void a movement's DI (another person); the movement goes back to the queue | `POST /api/v1/association/postings/{kind}/{id}/void` | `association_entry.void` | BR-ASO-029, BR-APR-007 |
| UC-ASO-083 | A member's statement at a date: savings, loans, payments, next instalments and arrears (data; the browser prints it) | `GET /api/v1/association/members/{id}/statement` | `association_member.read` | BR-ASO-030, BR-ASO-034 |
| UC-ASO-084 | Download the member's self-contained copy of the statement (HTML; audited) | `GET /api/v1/association/members/{id}/statement/copy` | `association_member.read` | BR-ASO-034, BR-ASO-030, BR-ASO-032 |
| UC-ASO-085 | The Board report: tiles, alerts first, every loan with its route and signatures, the log (data; the browser prints it) | `GET /api/v1/association/board-report` | `association_report.read` | BR-ASO-031, BR-ASO-032 |
| UC-ASO-086 | The HR deduction summary of a month: lot results by member, with differences and reasons | `GET /api/v1/association/deduction-lots/summary` | `association_lot.read` | BR-ASO-026 |
| UC-ASO-087 | The association's log, by subject, flagged rows marked | `GET /api/v1/association/log` | `association_report.read` | BR-ASO-032 |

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

- [UC-ASO-031: Export a simulated plan as XLSX (its PDF is the simulator's print view)](ASO/UC-ASO-031.md)

- [UC-ASO-032: The loan products, with their terms, seasons and bases](ASO/UC-ASO-032.md)

- [UC-ASO-040: Save a quote for an active member](ASO/UC-ASO-040.md)

- [UC-ASO-041: Change a quote](ASO/UC-ASO-041.md)

- [UC-ASO-042: "Solicitudes y cobros": list loans](ASO/UC-ASO-042.md)

- [UC-ASO-043: Get a loan: terms, the plan, history](ASO/UC-ASO-043.md)

- [UC-ASO-044: Receive the signed request and record the analysis](ASO/UC-ASO-044.md)

- [UC-ASO-045: Approve the credit](ASO/UC-ASO-045.md)

- [UC-ASO-046: Reject the credit](ASO/UC-ASO-046.md)

- [UC-ASO-047: Issue the pagaré](ASO/UC-ASO-047.md)

- [UC-ASO-048: The data of a loan's printable document](ASO/UC-ASO-048.md)

- [UC-ASO-049: File the signed pagaré, once](ASO/UC-ASO-049.md)

- [UC-ASO-050: Sign the release for one's seat](ASO/UC-ASO-050.md)

- [UC-ASO-051: Reject the release](ASO/UC-ASO-051.md)

- [UC-ASO-052: "Desembolso de préstamos": the disbursement orders waiting](ASO/UC-ASO-052.md)

- [UC-ASO-053: Record the disbursement of an authorised loan](ASO/UC-ASO-053.md)

- [UC-ASO-054: Void a disbursement](ASO/UC-ASO-054.md)

- [UC-ASO-055: "Autorizaciones de crédito": the credits the caller may decide and the releases to sign](ASO/UC-ASO-055.md)

- [UC-ASO-056: The data of a disbursement order's printable document](ASO/UC-ASO-056.md)

- [UC-ASO-057: Export a loan's plan as XLSX](ASO/UC-ASO-057.md)

- [UC-ASO-058: Discard a quote](ASO/UC-ASO-058.md)

- [UC-ASO-059: Ask to upload the signed pagaré](ASO/UC-ASO-059.md)
- [UC-ASO-060: Preview the month's lot for HR: the due instalments, exceptions applied, blockers shown](ASO/UC-ASO-060.md)
- [UC-ASO-061: Issue the month's lot and its XLSX](ASO/UC-ASO-061.md)
- [UC-ASO-062: List the lots of discounts for HR](ASO/UC-ASO-062.md)
- [UC-ASO-063: Download the lot's XLSX](ASO/UC-ASO-063.md)
- [UC-ASO-064: Record the sending of the lot to HR](ASO/UC-ASO-064.md)
- [UC-ASO-065: Confirm HR's return: copy, hash and validate it cell by cell](ASO/UC-ASO-065.md)
- [UC-ASO-066: Apply the lot's last clean return, once: interest first, then the oldest instalment](ASO/UC-ASO-066.md)
- [UC-ASO-067: Request a lot's cancellation](ASO/UC-ASO-067.md)
- [UC-ASO-068: Approve a lot's cancellation (another person)](ASO/UC-ASO-068.md)
- [UC-ASO-069: Record a manual payment: an instalment, a recovery of arrears or an extra capital payment](ASO/UC-ASO-069.md)
- [UC-ASO-070: Void a manual payment (another person than its recorder)](ASO/UC-ASO-070.md)
- [UC-ASO-071: Request an exception for the loan's next instalment](ASO/UC-ASO-071.md)
- [UC-ASO-072: Decide an exception: authorise or reject it, by the credit's route](ASO/UC-ASO-072.md)
- [UC-ASO-073: The exceptions queue, pending first](ASO/UC-ASO-073.md)
- [UC-ASO-074: Ask to upload HR's return](ASO/UC-ASO-074.md)
- [UC-ASO-075: Get a lot: its frozen rows, returns, cancellation and events](ASO/UC-ASO-075.md)
- [UC-ASO-076: Reject a lot's cancellation (another person)](ASO/UC-ASO-076.md)
- [UC-ASO-077: Revoke an authorised exception (another person than its requester)](ASO/UC-ASO-077.md)
- [UC-ASO-078: Get a loan's live plan: the instalments still to come and what is owed](ASO/UC-ASO-078.md)
- [UC-ASO-080: "Integración contable": the movements to post, and those posted, with their lines](ASO/UC-ASO-080.md)
- [UC-ASO-081: Post one movement as a DI, with the accounts confirmed](ASO/UC-ASO-081.md)
- [UC-ASO-082: Void a movement's DI; the movement goes back to the queue](ASO/UC-ASO-082.md)
- [UC-ASO-083: A member's statement at a date: savings, loans, payments, next instalments and arrears](ASO/UC-ASO-083.md)
- [UC-ASO-084: Download the member's self-contained copy of the statement (HTML)](ASO/UC-ASO-084.md)
- [UC-ASO-085: The Board report: tiles, alerts first, every loan with its route and signatures, the log](ASO/UC-ASO-085.md)
- [UC-ASO-086: The HR deduction summary of a month: lot results by member, with differences and reasons](ASO/UC-ASO-086.md)
- [UC-ASO-087: The association's log, by subject, flagged rows marked](ASO/UC-ASO-087.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-ASO-001 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-002 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) |
| UC-ASO-003 | Implemented (backend and web, slice T-ASOC S1, 2026-12-19) Revision UX-33 (the term "asociado" in the association's texts, "Maestro de asociados"): designed 2026-12-21, not built. |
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
| UC-ASO-020 | Implemented (backend and web, slice T-ASOC S2, 2026-12-19) |
| UC-ASO-021 | Implemented (backend and web, slice T-ASOC S2, 2026-12-19) |
| UC-ASO-022 | Implemented (backend and web, slice T-ASOC S2, 2026-12-19) |
| UC-ASO-023 | Implemented (backend and web, slice T-ASOC S2, 2026-12-19) |
| UC-ASO-024 | Implemented (backend and web, slice T-ASOC S2, 2026-12-19) |
| UC-ASO-025 | Implemented (backend and web, slice T-ASOC S2, 2026-12-19) |
| UC-ASO-026 | Implemented (backend and web, slice T-ASOC S2, 2026-12-19) |
| UC-ASO-030 | Implemented (backend and web, slice T-ASOC S3, 2026-12-19) |
| UC-ASO-031 | Implemented (backend and web, slice T-ASOC S3, 2026-12-19) |
| UC-ASO-032 | Implemented (backend and web, slice T-ASOC S3, 2026-12-19) |
| UC-ASO-040 | Backend implemented (S4 stage 1); web pending (stage 4) |
| UC-ASO-041 | Backend implemented (S4 stage 1); web pending (stage 4) |
| UC-ASO-042 | Backend implemented (S4 stage 1); web pending (stage 4) |
| UC-ASO-043 | Backend implemented (S4 stages 1 and 2, the release's fields included); the disbursement joined the answer in S4 stage 3 (TC-ASO-043-08); web pending (stage 4) Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): web: the history's person and the credit round's steps named. |
| UC-ASO-044 | Backend implemented (S4 stage 1); web pending (stage 4) |
| UC-ASO-045 | Backend implemented (S4 stage 1); web pending (stage 4: built 2026-12-20, e2e specs written and not yet run) |
| UC-ASO-046 | Backend implemented (S4 stage 1); web pending (stage 4: built 2026-12-20, e2e specs written and not yet run) |
| UC-ASO-047 | Backend implemented (S4 stage 1); web pending (stage 4) |
| UC-ASO-048 | Backend implemented (S4 stage 1); web pending (stage 4) |
| UC-ASO-049 | Backend implemented (S4 stage 2); web pending (stage 4) |
| UC-ASO-050 | Backend implemented (S4 stage 2); web pending (stage 4: built 2026-12-20, e2e specs written and not yet run) |
| UC-ASO-051 | Backend implemented (S4 stage 2); web pending (stage 4: built 2026-12-20, e2e specs written and not yet run) |
| UC-ASO-052 | Backend implemented (S4 stage 3); web pending (stage 4: built 2026-12-20, e2e specs written and not yet run) |
| UC-ASO-053 | Backend implemented (S4 stage 3); web pending (stage 4: built 2026-12-20, e2e specs written and not yet run) |
| UC-ASO-054 | Backend implemented (S4 stage 3); web pending (stage 4: built 2026-12-20, e2e spec written and not yet run) |
| UC-ASO-055 | Backend implemented (S4 stages 1 and 2, the releases' rows included); web pending (stage 4: built 2026-12-20, e2e specs written and not yet run) |
| UC-ASO-056 | Backend implemented (S4 stage 3); web pending (stage 4: built 2026-12-20, e2e specs written and not yet run) |
| UC-ASO-057 | Backend implemented (S4 stage 1); web pending (stage 4) |
| UC-ASO-058 | Backend implemented (S4 stage 1); web pending (stage 4) |
| UC-ASO-059 | Backend implemented (S4 stage 2); web pending (stage 4) |
| UC-ASO-060 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-061 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run. Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |
| UC-ASO-062 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-063 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-064 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run. Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |
| UC-ASO-065 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-066 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run. Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |
| UC-ASO-067 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run. Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |
| UC-ASO-068 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run. Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |
| UC-ASO-069 | Backend built (S5 stage A, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-070 | Backend built (S5 stage A, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-071 | Backend built (S5 stage A, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-072 | Backend built (S5 stage A, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-073 | Backend built (S5 stage A, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-074 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-075 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run. Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |
| UC-ASO-076 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run. Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |
| UC-ASO-077 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-078 | Backend built (S5 stage B, 2026-12-20); web built (T-ASOC S5, 2026-12-20), e2e cases written and not yet run |
| UC-ASO-080 | Backend built (S6 stage 1, 2026-12-20); web pending |
| UC-ASO-081 | Backend built (S6 stage 1, 2026-12-20); web pending |
| UC-ASO-082 | Backend built (S6 stage 1, 2026-12-20); web pending |
| UC-ASO-083 | Backend built (S6 stage 2, 2026-12-20); web pending Revision UX-33 (the term "asociado" in the association's texts, "Maestro de asociados"): designed 2026-12-21, not built. |
| UC-ASO-084 | Backend built (S6 stage 2, 2026-12-20); web pending Revision UX-33 (the term "asociado" in the association's texts, "Maestro de asociados"): designed 2026-12-21, not built. |
| UC-ASO-085 | Backend built (S6 stage 2, 2026-12-20); web pending Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): `loans[].memberId` (backend and web: the member links to their file). |
| UC-ASO-086 | Backend built (S6 stage 2, 2026-12-20); web pending |
| UC-ASO-087 | Backend built (S6 stage 2, 2026-12-20); web pending Revision UX-6 (people named `{ id, name }`, BR-AUD-005): the UX-6 fields built 2026-12-21; web adoption pending. |

Specified 2026-12-20 (slice T-ASOC S5, stage 1): UC-ASO-060..078, the migration `aso_collections` with its database test (`AssociationCollectionsDatabaseTest`), BR-ASO-022..028, ADR-0017 amendment 27, the permissions and error codes, and the demo association's seeds. UC-ASO-043 and UC-ASO-054 are revised (the loan's payments, standing and exceptions; the disbursement's void). The Kotlin code (enums, services, controllers, the `LoanNumbers` series `RH-`, `CB-` and `EX-`, `Amortisation.remaining`, `AssociationExportPart`'s claims for the five new tables, the approval plan `AssociationLotCancelApprovalPlans`) and the web follow in the next stages; nothing of them is built.

Designed 2026-12-19 (slice T-ASOC S4, stage 1; the migration `aso_loans`, ADR-0017 amendment 25 and the code follow): the use cases above. Nothing is built yet.

Built 2026-12-19: backend module `association` (package `com.bbacore.association.aso`), migration `aso_core`, the demo association's seeds `db/seeds/025_demo_asoc_profiles.sql`, `045_demo_asoc_chart.sql`, `075_demo_asoc_system_accounts.sql`, `105_demo_asoc_bank_accounts.sql` and `200_demo_association.sql`. Member numbering is one more than the highest, with no year (Open conflict #55 against BR-NUM-002). The member card's savings and loan totals join with their slices. Slice S2 stage 1 (2026-12-19, backend): migration `aso_savings` (`V20261219048500`), the savings records `AH-NNNNNN` (UC-ASO-020..026), the codes `association_saving.create` (`ASO_OPERACIONES`) and `association_saving.void` (`ASO_GERENCIA`), the demo's savings in `200_demo_association.sql`; savings numbers follow the same yearless exception as the members' (#55). Slice S2 stage 2 (2026-12-19, web): the screens "Ahorro por planilla" (`/asociacion/ahorro`, with the record dialog, HR's file and the void) and "Otros aportes y retiros" (`/asociacion/movimientos`), the member page's "Ahorros" card with the yield simulation, `web/e2e/aso.savings.spec.ts`.

Numbering since 2026-12-21 (V338:Q17, closes Open conflict #55): every series of the association (`ASO`, `AH`, `SC`, `CT`, `PG`, `PR`, `SD`, `DS`, `CB`, `EX`, `RH`) is `TIPO-YYYY-NNNNNN` from `NumberSequences` (BR-NUM-002; migration `V20261219062400__aso_numbering`): UC-ASO-005, 020, 021, 040, 045, 047, 050, 053, 061, 066, 069 and 071 issue them; the advisory locks `association.member:`, `association.saving:` and `association.loan:` are gone; nothing is renumbered.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-ASO-001..014, UC-ASO-020..026, UC-ASO-030..032, UC-ASO-040..051, UC-ASO-055, UC-ASO-057, UC-ASO-058, UC-ASO-060..078, UC-ASO-083..087, UC-ASO-080..082 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-ASO-001..014, UC-ASO-020..026, UC-ASO-030..032, UC-ASO-040..048, UC-ASO-055, UC-ASO-057, UC-ASO-058, UC-ASO-060..078, UC-ASO-083..087, UC-ASO-080..082 |
| `CSRF_TOKEN_INVALID` | 403 | UC-ASO-002, UC-ASO-005..009, UC-ASO-012, UC-ASO-014, UC-ASO-020, UC-ASO-021, UC-ASO-023, UC-ASO-025, UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041, UC-ASO-044..047, UC-ASO-049..051, UC-ASO-058, UC-ASO-059, UC-ASO-061, UC-ASO-064, UC-ASO-065, UC-ASO-066, UC-ASO-067, UC-ASO-068, UC-ASO-069, UC-ASO-070, UC-ASO-071, UC-ASO-072, UC-ASO-074, UC-ASO-076, UC-ASO-077, UC-ASO-081, UC-ASO-082 |
| `ASO_BANK_ALREADY_VERIFIED` | 409 | UC-ASO-008 |
| `ASO_BANK_MISSING` | 422 | UC-ASO-008 |
| `ASO_BANK_VERIFIER_NOT_INDEPENDENT` | 422 | UC-ASO-008 |
| `ASO_EMPLOYER_CODE_DUPLICATE` | 409 | UC-ASO-005, UC-ASO-006 |
| `ASO_EMPLOYER_OVER_LIMIT` | 422 | UC-ASO-020 |
| `ASO_INSTRUCTION_LIMITS` | 422 | UC-ASO-009 |
| `ASO_INSTRUCTION_MONTH_BACKWARDS` | 422 | UC-ASO-009 |
| `ASO_MEMBER_DATES_INVALID` | 422 | UC-ASO-005, UC-ASO-006, UC-ASO-009, UC-ASO-020, UC-ASO-021 |
| `ASO_MEMBER_NOT_ACTIVE` | 422 | UC-ASO-008, UC-ASO-009, UC-ASO-020, UC-ASO-021, UC-ASO-040, UC-ASO-041, UC-ASO-044, UC-ASO-050, UC-ASO-053 |
| `ASO_NOT_ENABLED` | 409 | UC-ASO-002, UC-ASO-003, UC-ASO-004, UC-ASO-005, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-009, UC-ASO-010, UC-ASO-011, UC-ASO-012, UC-ASO-013, UC-ASO-014, UC-ASO-020..026, UC-ASO-030..032, UC-ASO-040..048, UC-ASO-055, UC-ASO-057, UC-ASO-058, UC-ASO-060..078, UC-ASO-083..087, UC-ASO-080..082 |
| `ASO_PAYROLL_SAVING_DUPLICATE` | 409 | UC-ASO-020 |
| `ASO_RATE_AGREEMENT_DUPLICATE` | 409 | UC-ASO-012 |
| `ASO_RATE_LATER_AGREEMENT` | 409 | UC-ASO-012 |
| `ASO_RATE_UNCHANGED` | 422 | UC-ASO-012 |
| `ASO_RATE_UNDEFINED` | 422 | UC-ASO-023, UC-ASO-030, UC-ASO-031 |
| `ASO_TERM_OUT_OF_RANGE` | 422 | UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041 |
| `ASO_SEASON_INVALID` | 422 | UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041, UC-ASO-044 |
| `ASO_RATE_NOT_FORMALISABLE` | 422 | UC-ASO-040 (slice S4; declared in S3) |
| `ASO_VEHICLE_NOTE_REQUIRED` | 422 | UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041 |
| `ASO_INSTALMENT_BELOW_INTEREST` | 422 | UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041 |
| `ASO_PLAN_SETTLES_EARLY` | 422 | UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041 |
| `ASO_AMOUNT_BELOW_TERM` | 422 | UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041 |
| `ASO_SAVING_BELOW_ZERO` | 422 | UC-ASO-021, UC-ASO-025 |
| `ASO_SAVING_DIFFERENCE_REASON` | 422 | UC-ASO-020 |
| `ASO_SAVING_POSTED` | 409 | UC-ASO-025 |
| `ASO_ALREADY_POSTED` | 409 | UC-ASO-081 |
| `ASO_NOT_POSTABLE` | 409 | UC-ASO-081 |
| `ASO_NOT_POSTED` | 409 | UC-ASO-082 |
| `ASO_POSTING_PARTS_MISMATCH` | 422 | UC-ASO-081 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-ASO-081 |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-ASO-081 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-ASO-025, UC-ASO-054, UC-ASO-070, UC-ASO-082 |
| `ASO_DATE_PASSED` | 422 | UC-ASO-044, UC-ASO-045 |
| `ASO_LOAN_STATUS_INVALID` | 409 | UC-ASO-041, UC-ASO-044..051, UC-ASO-053, UC-ASO-054, UC-ASO-056, UC-ASO-058, UC-ASO-059, UC-ASO-069, UC-ASO-071, UC-ASO-072, UC-ASO-078 |
| `ASO_MEMBER_CHANGED` | 409 | UC-ASO-045, UC-ASO-053 |
| `ASO_PROMISSORY_ALREADY_ISSUED` | 409 | UC-ASO-047 |
| `ASO_PROMISSORY_ALREADY_FILED` | 409 | UC-ASO-049, UC-ASO-059 |
| `ASO_PROMISSORY_DUPLICATE` | 409 | UC-ASO-049 |
| `ASO_PROMISSORY_HASH_MISMATCH` | 409 | UC-ASO-050 |
| `ASO_SIGNING_DATE_INVALID` | 422 | UC-ASO-049 |
| `ASO_CONTRACT_REFERENCE_DUPLICATE` | 409 | UC-ASO-049 |
| `ASO_SEAT_AMBIGUOUS` | 422 | UC-ASO-050 |
| `ASO_SEAT_ALREADY_SIGNED` | 409 | UC-ASO-050 |
| `FILE_UPLOAD_NOT_FOUND` | 422 | UC-ASO-049, UC-ASO-065 |
| `FILE_NOT_UPLOADED` | 422 | UC-ASO-049, UC-ASO-065 |
| `FILE_TYPE_NOT_ALLOWED` | 422 | UC-ASO-049, UC-ASO-059, UC-ASO-065, UC-ASO-074 |
| `FILE_TOO_LARGE` | 422 | UC-ASO-049, UC-ASO-059, UC-ASO-065, UC-ASO-074 |
| `SERVICE_UNAVAILABLE` | 503 | UC-ASO-049, UC-ASO-050, UC-ASO-061, UC-ASO-063, UC-ASO-065 |
| `ASO_DISBURSEMENT_MISMATCH` | 422 | UC-ASO-053 |
| `ASO_DISBURSER_NOT_INDEPENDENT` | 422 | UC-ASO-053 |
| `ASO_BANK_MISSING` | 422 | UC-ASO-008, UC-ASO-053 |
| `ASO_BANK_NOT_VERIFIED` | 422 | UC-ASO-053 |
| `ASO_PAYEE_CHANGED` | 409 | UC-ASO-053 |
| `ASO_DESTINATION_BANK` | 422 | UC-ASO-053 |
| `ASO_DISBURSEMENT_HAS_PAYMENTS` | 409 | UC-ASO-054 |
| `TRE_REFERENCE_DUPLICATE` | 409 | UC-ASO-053 |
| `TRE_ENTRY_RECONCILED` | 409 | UC-ASO-054 |
| `JRN_PERIOD_CLOSED` | 409 | UC-ASO-053, UC-ASO-054, UC-ASO-081, UC-ASO-082 |
| `JRN_PERIOD_MISSING` | 409 | UC-ASO-053, UC-ASO-054, UC-ASO-081 |
| `JRN_PERIOD_FUTURE` | 409 | UC-ASO-053, UC-ASO-081 |
| `ASO_REQUEST_REFERENCE_DUPLICATE` | 409 | UC-ASO-044 |
| `ASO_TERMS_CHANGED` | 409 | UC-ASO-044, UC-ASO-045 |
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-ASO-044, UC-ASO-045, UC-ASO-046, UC-ASO-050, UC-ASO-051, UC-ASO-068, UC-ASO-076 |
| `QUERY_PARAM_INVALID` | 400 | UC-ASO-003, UC-ASO-011, UC-ASO-022, UC-ASO-024, UC-ASO-026, UC-ASO-031, UC-ASO-042, UC-ASO-052, UC-ASO-055, UC-ASO-057, UC-ASO-060, UC-ASO-062, UC-ASO-073, UC-ASO-083..087, UC-ASO-080 |
| `PAGE_SIZE_INVALID` | 400 | UC-ASO-026, UC-ASO-042, UC-ASO-052, UC-ASO-055, UC-ASO-062, UC-ASO-073, UC-ASO-087, UC-ASO-080 |
| `RESOURCE_NOT_FOUND` | 404 | UC-ASO-002, UC-ASO-004, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-009, UC-ASO-010, UC-ASO-020..023, UC-ASO-025, UC-ASO-040, UC-ASO-041, UC-ASO-043..051, UC-ASO-057, UC-ASO-058, UC-ASO-059, UC-ASO-063, UC-ASO-064, UC-ASO-065, UC-ASO-066, UC-ASO-067, UC-ASO-068, UC-ASO-069, UC-ASO-070, UC-ASO-071, UC-ASO-072, UC-ASO-074, UC-ASO-075, UC-ASO-076, UC-ASO-077, UC-ASO-078, UC-ASO-083, UC-ASO-084, UC-ASO-081, UC-ASO-082 |
| `SORT_FIELD_INVALID` | 400 | UC-ASO-003, UC-ASO-026, UC-ASO-042, UC-ASO-052, UC-ASO-055, UC-ASO-062, UC-ASO-073, UC-ASO-087, UC-ASO-080 |
| `VALIDATION_FAILED` | 400 | UC-ASO-002, UC-ASO-005, UC-ASO-006, UC-ASO-007, UC-ASO-009, UC-ASO-012, UC-ASO-014, UC-ASO-020, UC-ASO-021, UC-ASO-023, UC-ASO-025, UC-ASO-030, UC-ASO-031, UC-ASO-040, UC-ASO-041, UC-ASO-044..051, UC-ASO-059, UC-ASO-060, UC-ASO-061, UC-ASO-064, UC-ASO-065, UC-ASO-066, UC-ASO-067, UC-ASO-068, UC-ASO-069, UC-ASO-070, UC-ASO-071, UC-ASO-072, UC-ASO-074, UC-ASO-076, UC-ASO-077, UC-ASO-086, UC-ASO-081, UC-ASO-082 |
| `VERSION_CONFLICT` | 412 | UC-ASO-002, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-014, UC-ASO-025, UC-ASO-041, UC-ASO-044..047, UC-ASO-049..051, UC-ASO-058, UC-ASO-064, UC-ASO-066, UC-ASO-067, UC-ASO-068, UC-ASO-070, UC-ASO-072, UC-ASO-076, UC-ASO-077, UC-ASO-082 |
| `VERSION_REQUIRED` | 428 | UC-ASO-002, UC-ASO-006, UC-ASO-007, UC-ASO-008, UC-ASO-014, UC-ASO-025, UC-ASO-041, UC-ASO-044..047, UC-ASO-049..051, UC-ASO-058, UC-ASO-064, UC-ASO-066, UC-ASO-067, UC-ASO-068, UC-ASO-070, UC-ASO-072, UC-ASO-076, UC-ASO-077, UC-ASO-082 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-ASO-020, UC-ASO-021, UC-ASO-040, UC-ASO-053, UC-ASO-061, UC-ASO-065, UC-ASO-066, UC-ASO-069, UC-ASO-071, UC-ASO-081 |
| `ASO_LOT_OPEN_FOR_MONTH` | 409 | UC-ASO-061 |
| `ASO_LOT_PENDING_EXCEPTIONS` | 409 | UC-ASO-061 |
| `ASO_LOT_LOANS_CHANGED` | 409 | UC-ASO-061, UC-ASO-066 |
| `ASO_LOT_NOT_SENT` | 409 | UC-ASO-065, UC-ASO-066, UC-ASO-074 |
| `ASO_LOT_RETURN_INVALID` | 422 | UC-ASO-065, UC-ASO-066 |
| `ASO_LOT_TOTAL_MISMATCH` | 422 | UC-ASO-065, UC-ASO-066 |
| `ASO_LOT_FILE_ALREADY_APPLIED` | 409 | UC-ASO-065, UC-ASO-066 |
| `ASO_LOT_STATUS_INVALID` | 409 | UC-ASO-064, UC-ASO-065, UC-ASO-066, UC-ASO-067, UC-ASO-068, UC-ASO-074, UC-ASO-076 |
| `ASO_LOAN_IN_OPEN_LOT` | 409 | UC-ASO-054, UC-ASO-069, UC-ASO-070, UC-ASO-071, UC-ASO-072, UC-ASO-077 |
| `ASO_PAYMENT_OVER_PLANNED` | 422 | UC-ASO-069 |
| `ASO_PAYMENT_DATE_BACKWARDS` | 422 | UC-ASO-065, UC-ASO-066, UC-ASO-069 |
| `ASO_PAYMENT_DIFFERENCE_REASON` | 422 | UC-ASO-069 |
| `ASO_INTEREST_DUE_FIRST` | 422 | UC-ASO-069 |
| `ASO_PAYMENT_KIND_INVALID` | 422 | UC-ASO-069 |
| `ASO_PAYMENT_VOID_REFUSED` | 409 | UC-ASO-070 |
| `ASO_PAYMENT_REFERENCE_DUPLICATE` | 409 | UC-ASO-065, UC-ASO-066, UC-ASO-069 |
| `ASO_EXCEPTION_OPEN` | 409 | UC-ASO-069, UC-ASO-071 |
| `ASO_EXCEPTION_REFERENCE_DUPLICATE` | 409 | UC-ASO-071 |
| `ASO_EXCEPTION_STATUS_INVALID` | 409 | UC-ASO-072, UC-ASO-077 |
| `ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT` | 422 | UC-ASO-072, UC-ASO-077 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `association_member.read` | UC-ASO-001, 003, 004, 010, 011, 013, 022, 023, 026, 030, 031, 032, 083, 084 | the association's profiles, `ADMIN`, `CONTADOR`, `AUDITOR` |
| `association_member.create` | UC-ASO-005 | `ASO_OPERACIONES`, `ADMIN` |
| `association_member.update` | UC-ASO-006, 007, 009 | `ASO_OPERACIONES`, `ADMIN` |
| `association_member.verify` | UC-ASO-008 | `ASO_GERENCIA`, `ADMIN` (provisional) |
| `association_member.bank_read` | UC-ASO-004 (the whole number), UC-ASO-052, UC-ASO-056 (the number whole instead of masked) | `ASO_OPERACIONES`, `ASO_GERENCIA`, `TESORERIA`, `ADMIN` |
| `association_saving.create` | UC-ASO-020, 021, 024 | `ASO_OPERACIONES`, `ADMIN` |
| `association_saving.void` | UC-ASO-025 | `ASO_GERENCIA`, `ADMIN` (not `ASO_OPERACIONES`: recording and voiding are two people) |
| `association_loan.read` | UC-ASO-042, 043, 048, 057, 073, 078 | every association profile, `TESORERIA`, `CONTADOR`, `AUDITOR`, `ADMIN` |
| `association_loan.create` | UC-ASO-040, 041, 047, 049, 058, 059 | `ASO_OPERACIONES`, `ADMIN` |
| `association_loan.analyze` | UC-ASO-044 | `ASO_GERENCIA`, `ADMIN` (provisional) |
| `association_credit.approve` | UC-ASO-045, 046, 055 (the route up to the limit; any one of the five deciding codes opens UC-ASO-055) | `ASO_GERENCIA`, `ASO_JUNTA`, `ADMIN` |
| `association_credit.approve_unlimited` | UC-ASO-045, 046, 055 (the route above the limit; a holder may decide any amount) | `ASO_JUNTA`, `ADMIN` |
| `association_settings.update` | UC-ASO-002 | `CONTADOR`, `ADMIN` |
| `association_policy.update` | UC-ASO-012, UC-ASO-014 | `ASO_JUNTA`, `ADMIN` |
| `association_release.sign_presidency` | UC-ASO-050, 051, 055 (any one of the three seat codes opens them; a caller signs as one seat) | `ASO_PRESIDENCIA`, `ADMIN` |
| `association_release.sign_vice_presidency` | UC-ASO-050, 051, 055 | `ASO_VICEPRESIDENCIA`, `ADMIN` |
| `association_release.sign_treasury` | UC-ASO-050, 051, 055 | `ASO_TESORERIA_JD`, `ADMIN` |
| `association_disbursement.read` | UC-ASO-052, 056 | `TESORERIA`, `CONTADOR`, `AUDITOR`, `ADMIN` |
| `association_disbursement.create` | UC-ASO-053 | `TESORERIA`, `ADMIN` (never a seat profile: the recorder signed neither side of the release) |
| `association_disbursement.void` | UC-ASO-054 | `CONTADOR`, `ADMIN` (provisional; the voider is never the recorder) |
| `association_lot.read` | UC-ASO-060, 062, 063, 075, 086 | every association profile, `TESORERIA`, `CONTADOR`, `AUDITOR`, `ADMIN` |
| `association_lot.create` | UC-ASO-061, 064, 065, 066, 074 | `ASO_OPERACIONES`, `ADMIN` (provisional; never a seat profile) |
| `association_lot.cancel` | UC-ASO-067 | `ASO_OPERACIONES`, `ADMIN` (provisional) |
| `association_lot.approve` | UC-ASO-068, 076 | `ASO_GERENCIA`, `ADMIN` (provisional; never the requester) |
| `association_payment.create` | UC-ASO-069 | `ASO_OPERACIONES`, `TESORERIA`, `ADMIN` (provisional) |
| `association_payment.void` | UC-ASO-070 | `CONTADOR`, `ADMIN` (provisional; the voider is never the recorder) |
| `association_exception.create` | UC-ASO-071 | `ASO_OPERACIONES`, `ADMIN` (provisional) |
| `association_exception.approve` | UC-ASO-072, 077 (a loan up to the Gerencia's limit) | `ASO_GERENCIA`, `ADMIN` (provisional; never the requester) |
| `association_exception.approve_unlimited` | UC-ASO-072, 077 (a loan above the limit; a holder may decide any amount) | `ASO_JUNTA`, `ADMIN` (provisional; never the requester) |
| `association_entry.read` | UC-ASO-080 | `CONTADOR`, `AUDITOR`, `ADMIN` (provisional) |
| `association_entry.post` | UC-ASO-081 | `CONTADOR`, `ADMIN` (provisional; never a seat profile) |
| `association_entry.void` | UC-ASO-082 | `CONTADOR`, `ADMIN` (provisional; the voider is never the poster) |
| `association_report.read` | UC-ASO-085, 087 | `ASO_JUNTA`, `ASO_GERENCIA`, `ASO_PRESIDENCIA`, `ASO_VICEPRESIDENCIA`, `ASO_TESORERIA_JD`, `CONTADOR`, `AUDITOR`, `ADMIN` (provisional; not `ASO_OPERACIONES` nor `TESORERIA`) |

The seat codes `association_release.sign_*` are listed in the matrix (UC-ASO-013); the endpoints are UC-ASO-050 and UC-ASO-051 (S4 stage 2). The permission of UC-ASO-055 is any of five codes. Association profiles exist only in the association's tenant (`PERMISSIONS.md`).
