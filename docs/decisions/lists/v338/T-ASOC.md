# T-ASOC use-case lists (draft for approval, 2026-12-19)

T-ASOC (`track/asoc-v338`) builds the solidarity association's member services from V338's second payload (`core-asoc`, the live layer ASOC338 L40502-42795) in the demo tenant `…0003`, in a new module `association` (ADR-0030, written with this list and Accepted with S1). It covers all of "Atención al asociado" (ASOC338 L40499) except "Casos de referencia", and Treasury's "Desembolso de préstamos" (ASOC338 L14496, L28417).

**Driving answers:**
- V338:Q1 (full ASOC; tenancy unchanged);
- V338:Q6 (V338 wins, except the invariants);
- V338:Q8 (its own chart, no balances);
- V338:Q9 (exact loan math);
- V338:Q2 (the build gates).

**Cards:**
- the lane report ASOC (`/private/tmp/claude-501/s/177377491954/scratchpad/v338/lanes/ASOC.md`, §1 and its conflicts 1-5);
- the plan's "ASOC families" row;
- T-TRE's "Note for T-ASOC" (`docs/decisions/lists/v338/T-TRE.md`, "Note for T-ASOC").

**Provisional points:**
- for the accountant: the chart's families and income-statement sections, and the default account of each operation;
- for the client: the savings rate, the Q100,000.01-101,000.00 band and the Gerencia limit (parameters, holding V338's values or none);
- for the client: the contract and pagaré texts, which V338 marks "pendiente de revisión legal";
- for the client: which employer feeds the deductions.

All of them go to `docs/decisions/pending.md` (ADR-0030, Consequences).

**Decided by the user (2026-12-19):** V338:Q14 (D1 a: per-account `chart_family` and `result_section`, with ASTRA's statements proved byte-identical); V338:Q15 ("Casos de referencia" out: 13 entries in `associates`).

**Reconciled 2026-12-19 (`docs/decisions/lists/v338/RECONCILE.md`, which wins where it differs):** the merge queue (S1 stage 1 the fourth serial merge, after T-FIN's F3; S4 stage 3 after T-PRL-RUN's RUN-1; S6 serial), the registration migration, the ADR-0017 numbers 25..27 and ADR-0019 amendment 4, the file purposes in lower-kebab, conflict #55 (BR-NUM-002), the XLSX extraction, the two-person release and the `…0003` support statement below.

**Privacy.** Nothing personal leaves the payload: no name, email, phone, bank account, member code, statement row, officer's name or trial-balance amount. Seeds and tests use synthetic members ("Asociado demo N", codes `ASD-NNN`).

**Module.** `association` (ADR-0030) may depend on base, org, numbering, approval, ledger and treasury. Every table below:
- is owned by `association`;
- has `tenant_id`, RLS and an `ExportPart` claim;
- keeps money in integer cents and rates in basis points.

The lower modules' needs are interfaces the module implements:
- `ledger.api.PeriodCloseChecks`;
- `approval.api.ApprovalPlans`.

`reporting` reads it from above (its row gains `association`).

---

## S1: Core (the chart, the gate, members, payroll instructions, rates, the authorisation matrix, officers)

### Entities
**Ledger** (owner `ledger`, migration `coa_own_chart`; ledger core, serial; it rebases onto T-FIN's F3, which revises UC-COA-005 first, `docs/decisions/lists/v338/T-FIN.md`, "Slice order"):
- `account` gains two nullable columns:
  - `chart_family` (one of the six families);
  - `result_section` (one of `IncomeSection`'s seven values).
- The generated `family` becomes `COALESCE(chart_family, <first-digit rule>)` (`ALTER COLUMN … SET EXPRESSION`).
- New table `ledger_chart_setting` (one row per company; no row means `V41`; there is no ledger settings table today): `chart_scheme` `V41` or `OWN`.
- The sub-account trigger (`V20261120130000__coa_company_account.sql`) is restated:
  - in an `OWN` company a company account may be `GROUP` or `POSTING`, at the next level under a grouping account of up to 7 digits (ASOC338 L20911);
  - such an account inherits its parent's `chart_family` and `result_section`;
  - `account_company_role_ck` (posting exactly at 9 digits) moves into the trigger;
  - `V41` companies are unchanged.

**Association** (migration `aso_core`):

**`association_settings`** (one row per company; the row's presence enables the module):
- `approval_limit` (cents ≥ 0; 0 sends every credit to the Junta);
- `limit_reference`, `limit_set_by`, `limit_set_at`;
- `version`.

**`association_account_default`:**
- `key`, one of: `SAVINGS_ORDINARY`, `SAVINGS_EXTRAORDINARY`, `EMPLOYER_CONTRIBUTION`, `EMPLOYER_RECEIVABLE`, `LOAN_FINANCIAMIENTO`, `LOAN_EXTRAFINANCIAMIENTO`, `LOAN_BONO14`, `LOAN_AGUINALDO`, `INTEREST_INCOME`;
- `account_id`: an active posting account; one per key.

**`association_member`:**
- Number: `ASO-NNNNNN`.
- Identity:
  - `employer_code` (the employer's payroll code, 1-20 characters, unique);
  - `legacy_code` (optional, unique);
  - name, position, area, work email, phone, address.
- Dates: `hired_on` (at the employer), `affiliated_on`, `left_on`.
- `status`: `POR_CONFIRMAR | ACTIVO | INACTIVO`.
- Bank details, all or none:
  - `bank_code` (`org.api.BankInstitutions`, as BR-PAY-042) with `bank_name` beside it;
  - `bank_account_type` (`MONETARIA | AHORRO`);
  - `bank_account_number`.
- Who set and verified them: `bank_set_by/at`, `bank_verified_by/at`.
- `version`.
- Guard `association_member_guard`:
  - `ACTIVO` needs `affiliated_on`, with `hired_on` ≤ `affiliated_on` ≤ today;
  - `INACTIVO` needs `left_on`, with `affiliated_on` ≤ `left_on` ≤ today;
  - `left_on` only when `INACTIVO`;
  - a change of the bank details clears their verification.

**`association_payroll_instruction`** (append-only; one per member and effective month):
- `effective_month` (`YYYY-MM`);
- `state`: `PENDIENTE | HABILITADA | SUSPENDIDA`;
- `base_salary`, `ordinary_bps`;
- `extra_mode`: `NO_APLICA | PORCENTAJE | MONTO_FIJO`, with `extra_bps` or `extra_amount`;
- `other_amount` and `other_label`;
- `created_by/at`.
- A month is never before the last one's. A member that becomes `INACTIVO` gets a `SUSPENDIDA` row from its leaving month.

**`association_rate_agreement`** (append-only):
- `band`: `HASTA_100K | TRAMO_100K_101K | MAYOR_101K | VEHICULO | RENDIMIENTO_AHORRO`;
- `rate_bps` (null only in the seed's initial rows);
- `effective_on` (≥ today at entry), `previous_bps`;
- `act_reference`, `reason`, `recorded_by/at`.
- Unique: (band, act reference, effective date). A row dated before a later row of its band is refused.

**`association_log`** (append-only; V338's "bitácora"):
- `at`, `actor`, `seat` (nullable);
- `event` (a code), `subject_type` and `subject_id`;
- `detail` (JSON of codes and amounts, never text);
- `flag`. The Board report's "Avisos" are the flagged rows.

**Lock order:** the member, then its instruction rows. The settings row is taken `FOR NO KEY UPDATE`.

**Audit:**
- `association_member.create`, `.update`, `.bank_set`, `.bank_verify`;
- `association_instruction.create`;
- `association_rate.create`;
- `association_settings.limit`, `.accounts`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-001 (new) | Association settings: enabled, limit, account defaults, the caller's seats | `GET /api/v1/association/settings` | `association_member.read` | BR-ASO-001, BR-ASO-002 |
| UC-ASO-002 (new) | Set an operation's default account | `PUT /api/v1/association/settings/accounts/{key}` (`If-Match`) | `association_settings.update` | BR-ASO-002, BR-COA-007 |
| UC-ASO-003 (new) | List members (search by name or code; filter by status). Default sort: name, then id | `GET /api/v1/association/members` | `association_member.read` | BR-ASO-003 |
| UC-ASO-004 (new) | Get a member: profile, masked bank account, current instruction, savings and loan totals | `GET /api/v1/association/members/{id}` | `association_member.read` (the full account: `association_member.bank_read`) | BR-ASO-003, BR-ASO-004 |
| UC-ASO-005 (new) | Create a member | `POST /api/v1/association/members` | `association_member.create` | BR-ASO-003 |
| UC-ASO-006 (new) | Update a member's data, status and dates | `PATCH /api/v1/association/members/{id}` (`If-Match`) | `association_member.update` | BR-ASO-003, BR-ASO-005 |
| UC-ASO-007 (new) | Set or clear a member's bank details | `PUT /api/v1/association/members/{id}/bank` (`If-Match`) | `association_member.update` | BR-ASO-004 |
| UC-ASO-008 (new) | Verify a member's bank details (another person) | `POST /api/v1/association/members/{id}/bank/verify` (`If-Match`) | `association_member.verify` | BR-ASO-004, BR-APR-002 |
| UC-ASO-009 (new) | Record the member's payroll instruction from a month | `POST /api/v1/association/members/{id}/instructions` | `association_member.update` | BR-ASO-005, BR-ASO-006 |
| UC-ASO-010 (new) | A member's instruction history and projected deductions | `GET /api/v1/association/members/{id}/instructions` | `association_member.read` | BR-ASO-005, BR-ASO-006 |
| UC-ASO-011 (new) | The rates table at a date, with the agreements' history | `GET /api/v1/association/rates?date=` | `association_member.read` | BR-ASO-010 |
| UC-ASO-012 (new) | Record a Board rate agreement | `POST /api/v1/association/rates` | `association_policy.update` | BR-ASO-010, BR-ASO-033 |
| UC-ASO-013 (new) | The authorisation matrix: the limit and its source, the routing, the officers of each seat (the users holding its code) | `GET /api/v1/association/matrix` | `association_member.read` | BR-ASO-016, BR-ASO-033 |
| UC-ASO-014 (new) | Change the Gerencia limit (with an act reference) | `PUT /api/v1/association/matrix/limit` (`If-Match`) | `association_policy.update` | BR-ASO-016, BR-ASO-033 |
| UC-COA-001, 002, 003 (rev.) | The family is the account's `chart_family` when it has one | existing | existing | BR-COA-005 |
| UC-COA-005 (rev., on top of T-FIN F3) | In an `OWN` company the role is chosen, with parents of up to 7 digits | existing | existing | BR-COA-006 |
| The income statement (UC-FIN) and the budget sections (UC-REP) (rev., one alternative flow each) | The section is the account's `result_section` when it has one | existing | existing | BR-FIN-004, BR-REP-020 |

### Rules
**BR-ASO-001 (new, Q1).** A company is an association when it has association settings. Without them, every association endpoint but UC-ASO-001 answers `ASO_NOT_ENABLED` (409), ADMIN included; UC-ASO-001 answers 200 with `enabled: false`.

**BR-ASO-002 (new).** Each association operation posts to its default account unless the poster changes it (BR-ASO-029). A default is an active posting account of the company's chart. Provisional (the accountant).

**BR-ASO-003 (new; L40658-40666):**
- the employer code is unique, and so is the legacy code;
- `ACTIVO` needs an affiliation date between the hire date and today;
- `INACTIVO` needs a leaving date from the affiliation date to today;
- quotes and requests need an `ACTIVO` member (L41030).

**BR-ASO-004 (new; BR-SUP-023's and BR-PAY-042's pattern):**
- Bank details are given whole or not at all:
  - the bank, picked from the list of banks;
  - the account type;
  - the number: digits, spaces or hyphens, 3-34 characters (L40676).
- Without `association_member.bank_read` the number is masked (its last four).
- Any change clears the verification, and the verifier is not whoever last set the details.
- A disbursement by transfer needs verified details.

**BR-ASO-005 (new; L40667-40672):**
- A `HABILITADA` instruction needs:
  - an active member;
  - a base salary > 0;
  - ordinary ≥ 300 bps;
  - an effective month ≥ the affiliation month.
- The extraordinary deduction is ≤ 2 700 bps of the base.
- Ordinary + extraordinary + other ≤ the base, and "other" needs its label.
- A new instruction's month is ≥ the last one's.
- Leaving suspends the instruction.

**BR-ASO-006 (new; L40639):**
- the employer's contribution is 300 bps of the base, half-up, shown apart;
- it is never part of the member's deduction;
- the extraordinary deduction does not raise it.

**BR-ASO-010 (new; L41987-42046):**
- The five bands:
  - up to Q100,000.00;
  - Q100,000.01 to Q101,000.00;
  - above Q101,000.00;
  - vehicle (a documented exception);
  - the savings yield.
- An agreement names:
  - its band;
  - a rate in bps (two decimals of percent);
  - an effective date ≥ today;
  - an act reference and a reason.

  Its rate must change, and no later agreement of its band may exist.
- The rate in force is the latest agreement at the date; the savings yield is set per year.
- A formalised loan keeps its rate.
- A band with no rate shows "Por definir" and cannot be formalised (L40848).

**BR-ASO-016 (new; L42059-42093, L42091):**
- A credit up to the limit, inclusive, is approved by a holder of `association_credit.approve`; above it, by a holder of `association_credit.approve_unlimited` (the Junta).
- A limit of 0 sends every credit to the Junta.
- The route is computed at the decision, from the limit then in force, so lowering the limit re-routes open requests (as V338 does).

**BR-ASO-033 (new; replaces V338's seat passwords):**
- The Junta acts as holders of `association_policy.update` and of the credit's `approve_unlimited`.
- The seats are codes:
  - Presidencia: `association_release.sign_presidency`;
  - Vicepresidencia: `.sign_vice_presidency`;
  - Tesorería: `.sign_treasury`;
  - Gerencia administrativa: `association_credit.approve`.
- The matrix lists the active users holding each code. There is no seat password or approval key.

**Revised (Q8):**
- **BR-COA-001.** A `V41` company's chart is the official V41 nomenclature. An `OWN` company's chart is its own, seeded once (the association: ADR-0030).
- **BR-COA-005.** The family is the first digit unless the account carries its own `chart_family`. In the association, 5 is EXPENSE and 511 is COST (ASOC338 L20617).
- **BR-COA-006** (on top of T-FIN's F3 revision). In an `OWN` company a sub-account extends a grouping account of up to 7 digits by one level, as grouping or posting (ASOC338 L20911).
- **BR-FIN-004.** An account's `result_section`, when set, is its section.
- **BR-REP-020.** The budget's sections follow the account's `result_section` when set, as the books do.

### Design
**The chart seed**, `scripts/asoc-chart-seed.py` (like `scripts/catalogue-seed.py`):
- **Input:** the unpacked payload (`python3 -I scripts/prototype-unpack.py`); it parses the `ASBAL` comment (ASOC338 L43432).
- **It asserts the source's figures:**
  - 192 rows: 57 grouping, 135 posting;
  - code lengths 1, 2, 3, 5 and 7 (5, 18, 37, 94 and 38 accounts);
  - every parent present;
  - all in GTQ;
  - 5 bank-flagged accounts;
  - 35 with a `use`.
- **Output:** `db/seeds/data/asoc_chart.csv`, with `code`, `name`, `role`, `parent_code`, `chart_family`, `result_section`, `use_code` and `bank`.
- **It never reads** `op`, `dr`, `cr`, `end` or `entity`.
- **The override table** (code → generic name) covers every account whose name names a person (the lane counts about 7) or a company other than the association:
  - the build agent fixes it; the orchestrator reviews it by code;
  - the script fails if a listed code is missing;
  - a test proves no balance column reaches the CSV.
- **Families and sections:**
  - `chart_family` comes from the trial balance's kind, with 511 as `COST`;
  - `result_section` comes from the prefix (41, 42, 43/44, 511, 512/513, 52; ADR-0030).

  Both are provisional.

**Seeds:**
- `040_demo_chart.sql`, `070_demo_system_accounts.sql` and `150_demo_cash_flow_map.sql` skip `…0003` (they use V41 codes).
- New `045_demo_asoc_chart.sql`:
  - loads the CSV into `…0003` and sets `chart_scheme = OWN`;
  - marks `budgetable` the posting accounts under 41, 42, 43, 44, 511, 512, 513 and 52 (V338's budget families; lane §2).
- New `075_demo_asoc_system_accounts.sql`: the 18 roles whose V41 code a `use` names (ADR-0030). The other 17 `use` codes stay as a note.
- New `105_demo_asoc_bank_accounts.sql`:
  - the five bank-flagged accounts as bank accounts at banks of `org.api.BankInstitutions`' list, with invented account numbers;
  - `BANK` on the one whose `use` is 111020101.
- New `200_demo_association.sql`:
  - the settings: limit Q50,000.00, source "Límite provisional de prueba" (V338 L42060);
  - the initial rate rows: 1 450, none, 1 350 and 1 200 bps; the savings yield none; reference "Base inicial";
  - the account defaults, which the build picks by code and lists in `db/seeds/README.md`;
  - eight synthetic members in every status, with instructions and verified bank details (banks of the list, invented numbers);
  - no loan (S4's story makes them).
- Users (`030_demo_users.sql`, `…0003`):

  | User | Profile |
  |---|---|
  | `operaciones3@` | `ASO_OPERACIONES` |
  | `gerencia3@` | `ASO_GERENCIA` |
  | `junta3@` | `ASO_JUNTA` |
  | `presidencia3@` | `ASO_PRESIDENCIA` |
  | `vicepresidencia3@` | `ASO_VICEPRESIDENCIA` |
  | `tesoreriajd3@` | `ASO_TESORERIA_JD` |
  | `tesoreria3@` | `TESORERIA` |

  T-UI adds `direccion@example.test`, `ADMIN` in `…0001` and `…0003` (`T-UI.md`, U2 "Seeds"); in `…0003` it therefore holds every association code. The two seeds touch `030_demo_users.sql` in one place each; whichever merges second rebases.

**Profiles** (`backend/PERMISSIONS.md`). By T-UI's contract (`docs/decisions/lists/v338/T-UI.md`, U1 §6 "T-ASOC"), the association's profiles and codes are seeded **only in `…0003`**: no other tenant's profile, `ADMIN` included, holds an `association_*` code, so ASTRA's menu and `menu.rail.spec.ts` do not move. `PERMISSIONS.md` says so beside the profiles (an exception to "defaults created for every new tenant", until onboarding creates an association). In `…0003`, `ADMIN` holds every code, the seat codes, `approve_unlimited` and `association_policy.update` included.

| Profile | Codes |
|---|---|
| `ASO_OPERACIONES` | members, instructions, savings, quotes, requests, analysis, lots, payments; the reads |
| `ASO_GERENCIA` | `association_credit.approve`, `association_exception.approve`, `association_lot.approve`; the reads |
| `ASO_JUNTA` | `association_credit.approve` and `.approve_unlimited`, `association_exception.approve` and `.approve_unlimited`, `association_policy.update`, `association_report.read`; the reads |
| `ASO_PRESIDENCIA`, `ASO_VICEPRESIDENCIA`, `ASO_TESORERIA_JD` | their one seat code, `association_report.read`; the reads |

Existing profiles gain codes:

| Profile | Gains |
|---|---|
| `TESORERIA` | `association_disbursement.read`, `.create` |
| `CONTADOR` | `association_entry.read`, `.post`, `association_settings.update` |
| `FIN_GER` | `association_entry.void`, `association_disbursement.void` |
| `AUDITOR` | every `.read` |

**New permissions (S1):**
- `association_member.read`, `.create`, `.update`, `.verify`, `.bank_read`;
- `association_settings.update`;
- `association_policy.update`.

New verbs, each explained in `PERMISSIONS.md`'s naming rule: `sign_presidency`, `sign_vice_presidency` and `sign_treasury` (one seat's signature of a release, ADR-0030); `analyze` (records the analyst's opinion on a received request, a step before the round, not `review`); `bank_read` (reads a member's full account number, which `read` shows masked). Resources are `association_<glossary resource>` (`association_member`, `association_loan`, `association_lot` for `deductionLot`, …); the glossary rows name both.

**Errors:**
- `ASO_NOT_ENABLED` (409)
- `ASO_EMPLOYER_CODE_DUPLICATE` (409)
- `ASO_MEMBER_DATES_INVALID` (422)
- `ASO_MEMBER_NOT_ACTIVE` (422)
- `ASO_BANK_VERIFIER_NOT_INDEPENDENT` (422)
- `ASO_INSTRUCTION_MONTH_BACKWARDS` (422)
- `ASO_INSTRUCTION_LIMITS` (422, `params.limit`: `ORDINARY_MIN | EXTRA_CAP | TOTAL_OVER_SALARY | OTHER_LABEL`)
- `ASO_RATE_UNCHANGED` (422)
- `ASO_RATE_LATER_AGREEMENT` (409)
- `ASO_RATE_AGREEMENT_DUPLICATE` (409)

**Screens** (new area `web/projects/areas/association`):
- Maestro de socios: the list, the profile card, the editor, and the masked bank details with "Verificar";
- the member's payroll instruction, with V338's projection tiles (Ordinario, Extraordinario, Patronal aparte, Descuento fijo del socio; L40655);
- Tabla de tasas: the history and, for the Junta only, the agreement form;
- Matriz de autorización.

**Glossary first** (`docs/domain/glossary.md`), kept apart from ASTRA's `SOCIO` customer segment:

| Term | Identifier |
|---|---|
| asociado | `associationMember` |
| instrucción de descuento por planilla | `payrollInstruction` |
| aporte patronal | `employerContribution` |
| tarifario / acuerdo de tasa | `rateAgreement` |
| matriz de autorización | `approvalMatrix` |
| firma de liberación | `releaseSignature` |
| pagaré | `promissoryNote` |
| desembolso | `disbursement` |
| lote de descuentos | `deductionLot` |
| excepción de cuota | `instalmentException` |

### Stages
1. **Ledger core**, after T-FIN's F3 merges:
   - the migration `coa_own_chart`;
   - BR-COA-001, 005 and 006, BR-FIN-004 and BR-REP-020 revised;
   - the statements' classifier.

   Tests:
   - TC-COA-005-25..28: an `OWN` grouping sub-account; an `OWN` posting one at 5 and at 7 digits; a `V41` one unchanged; the inherited family and section;
   - an income-statement test on an `OWN` fixture;
   - ASTRA's statement tests unchanged;
   - **ASTRA's statements byte-identical (V338:Q14, required):** a golden of tenant `…0001`'s answers (balance sheet, income statement, results by dimension, the business-line matrix, monthly results, the budget income statement and its sections, the budget simulation's effect of T-UI U4 if merged, T-FIN F2's "Todas las cuentas" if merged) on the demo seed and the `LedgerSeed` fixtures, **generated from main's code and committed to main before S1 stage 1 starts its reroute** (its own small commit), then asserted byte for byte after the reroute. A golden regenerated on the branch proves nothing and is refused at review.

   The db-reviewer, then the advisor (ledger core). This stage merges alone.
2. **Script and seeds:** `scripts/asoc-chart-seed.py` and its test; the skips in 040, 070 and 150; the new 045, 075, 105 and 200; users and profiles.
3. **Backend:** the module `association`, the migration `aso_core`, UC-ASO-001..014 (tests TC-ASO-001-* … TC-ASO-014-*).
4. **Web:** the area, Maestro de socios, Tabla de tasas and Matriz.

**Specs:**
- new: `aso.members.spec.ts`, `aso.rates.spec.ts`;
- touched: `coa.chart.spec.ts` (an `OWN` company), `menu.rail.spec.ts`.

**Seeds whose counts move:**
- the chart and system accounts of `…0003`;
- `auth.profiles.spec.ts` (six new profiles);
- `apr.plans.spec.ts` (S4's plans).

### Touches the serial core and other tracks
- **Ledger core:** `account` (the generated `family`), the sub-account trigger and `IncomeSection.of`. One track at a time; the others rebase.
- **Every result classifier in `reporting` goes through one `IncomeSection.of(account)`:** today `Statements.kt:704-716`, `ResultsByDimension.kt:229-233`, `BusinessLineMatrix.kt:56-65` and `BudgetModels.kt:34-45` each cut by code prefix, and `MonthlyResults` and `BudgetIncomeStatement` read sections. The balance sheet's groups (`Statements.kt:475`, prefixes 11, 12, 21, 22 …) match the association's layout; the build checks it with a test.
- **T-FIN:** S1 rebases onto F3 (UC-COA-005, BR-COA-006). The statements' and budget's classifier reads `result_section`; coordinate with T-FIN and `reporting`.
- **`backend/CLAUDE.md`'s module table:** one edit (`association`; `reporting` gains it); `ModuleDependencyTest`.
- **T-UI:** the rail group `associates` (T-UI U1 stage 1 first) and the id `loan-disbursements`; association codes stay out of `…0001`.
- **Seeds 040, 070 and 150:** they gain a tenant skip; other tracks that edit them rebase.

### Conflicts
None with a Confirmed rule.
- BR-COA-001, 005 and 006, BR-FIN-004 and BR-REP-020 are Draft; Q8 revises them. Every other rule this list cites (BR-TRE-018, BR-JRN-016, BR-PAY-041, BR-PAY-042, BR-REP-009, BR-APR-007, BR-SUP-023, BR-COA-007) is Draft and only cited. BR-APR-002 is Confirmed and kept, not revised.
- BR-APR-002 (the seat passwords) and ADR-0005 (floating point) are kept by building V338's intent our way (Q6, Q9).
- **New #55 (reconciled 2026-12-19): BR-NUM-002 (Confirmed) against BR-ASO-003, 015, 021, 024 and 029.** The association's numbers have no year (`ASO-NNNNNN`, `SC-`, `CT-`, `PG-`, `PR-`, `SD-`, `DS-NNNNNN`) or a month in place of the year (`RH-YYYYMM-NNN`), as V338 (ASOC338 L42129-42133, L42232, L41668); BR-NUM-002 says every number is `TIPO-YYYY-NNNNNN` restarting each year, and `number_sequence.year` is `NOT NULL` (`V20261117110100__num_number_sequence.sql:15`). Decided by V338:Q6 (V338 wins outside the invariants), provisional: each series is numbered by the module as one more than the company's highest number of that series (of the month, for `RH-`), the series' unique index refusing a race and the call retried, as payroll's `EM-` code (BR-PRL-072) and BR-INV-018's product codes; no counter table; BR-NUM-002 gains the exception through `add-business-rule`. #56..#59 stay unused.

### Reversed answers
None.
- Q8 already records the exception to "V41 only".
- `db/seeds/README.md`'s "not designed or built" note is superseded by Q1, not reversed.

### Taken provisionally
- Members are neither partners nor users.
- The gate is the settings row.
- The Junta also holds `association_credit.approve`, so it may approve below the limit (V338 routes each credit to one body only).
- Rates are in basis points; more than two decimals of percent is refused.
- The 17 `use` codes that name no role stay as a note.
- `CASH`, `SALARIES_PAYABLE` and `YEAR_RESULT` are left unset in `…0003` (ADR-0030's question 7 for the accountant). **What works in `…0003` with them unset** (checked against the code 2026-12-19; the 18 roles the seed maps are `BANK`, `CASH_IN_TRANSIT`, `ISR_PAYABLE`, `ISR_PREPAYMENT`, `ISR_WITHHELD`, `VAT_CREDIT`, `VAT_DEBIT`, the eight `PAYROLL_*` expense roles and the four `PROVISION_*`):
  - **Payroll:** files, periods and runs compute; a run's approval (zero net) and a lot's payment post nothing until an administrator names the roles the entry needs (UC-COA-007), and answer `PRL_SYSTEM_ACCOUNT_MISSING` (`PayrollRunEntry.kt:80-100` resolves `IGSS_EMPLOYEE_PAYABLE`, `IGSS_EMPLOYER_PAYABLE`, `IRTRA_PAYABLE`, `ISR_SALARIES_WITHHELD`, `PAYROLL_COMMISSIONS`, `PAYROLL_ADVANCES`, `EMPLOYEE_LOANS`, `ASSOCIATION_FEES_PAYABLE`, and today `SALARIES_PAYABLE`). Requirement on T-PRL-RUN's RUN-1: the lot's NOM no longer credits `SALARIES_PAYABLE` (V338:Q5), so it leaves the roles a lot's entries resolve; only a legacy `CERRADA` run's payment still needs it. No payroll is seeded in `…0003`.
  - **Treasury:** bank accounts, transfers, statements and reconciliation work (`BANK` mapped; five bank accounts seeded); a card settlement answers `TRE_SYSTEM_ACCOUNT_MISSING`; the disbursement (S4) needs no role.
  - **Budgets:** work on the budgetable accounts, sections by `result_section` (S1).
  - **Period close:** the monthly close works (its checks, the association's included); the year close answers `PER_SYSTEM_ACCOUNT_MISSING` until `YEAR_RESULT` is named.
  - **`CASH`:** only sales and the point of sale post to it (cash sessions, shortage repayments: `SAL_SYSTEM_ACCOUNT_MISSING`); its other uses are account-hold lookups, which simply find no holder. The association sells nothing.
  - V338 runs payroll, treasury, budgets and close on the association's chart with placeholder accounts (`createPayrollGT`); we support the same once the roles are named, and the demo does not name them (Q8: no invented mapping).
- No cash-flow map is seeded in `…0003`.
- Members are entered on screen; there is no roster import (V338 embeds its list).
- Six profiles; the seats are permission codes; profiles and codes only in `…0003`, where `ADMIN` holds them all (T-UI's contract).
- The seed's override table also renames accounts that name a company other than the association (Q8 covers people only).

### Decided (V338:Q14)
**D1 (a). How the association's chart is classified** (ADR-0030 "The chart"; ledger core and T-FIN):
- (a) per-account `chart_family` and `result_section` overrides, with a company `chart_scheme`;
- (b) keep V41's first-digit and prefix rules, so the association's expenses show as cost of sales;
- (c) recode the association's 5 as 6 in the seed.

Chosen (a), with ASTRA's statements proved byte-identical (stage 1's golden test): it keeps the association's codes, fixes its statements and budgets, and leaves ASTRA untouched. Its cost: one migration on `account` (PostgreSQL 18, `SET EXPRESSION` available), a new `ledger_chart_setting` table, the sub-account trigger, and the four prefix classifiers of `reporting` routed through `IncomeSection.of(account)` (T-FIN's files).

### V338 parity notes
**Left out:**
- the seat and Board passwords (L41999-42110);
- the bank-account encryption keyed on the original Excel (L40588), and its 3-minute relock;
- the "por vincular" legacy records (there is no data to migrate);
- nothing of the in-session company switch here: T-UI's U2 builds it for every company (UC-AUTH-020, with the password typed again, V338:Q12);
- the dead outer layer (L40460-40490).

**Not seeded:** the trial balance's balances (Q8).

---

## S2: Savings and contributions

### Entities
Migration `aso_savings`.

**`association_saving`** (append-only, but voidable):
- Number: `AH-NNNNNN`.
- `member_id`.
- `kind`: `PLANILLA | DEPOSITO | RETIRO`.
- `channel`: `CAJA | BANCO | TRANSFERENCIA` (deposits and withdrawals only).
- `date`, `reference` (1-60 characters).
- `ordinary`, `extraordinary`, `employer`: signed cents, negative for a `RETIRO`.
- `salary` (`PLANILLA` only).
- `flagged`, `reason`.
- `status`: `REGISTRADO | ANULADO`.
- `entry_id` (S6), `voided_by/at/reason`.
- One live `PLANILLA` per member and month (a partial index).

**Lock order:** the member `FOR NO KEY UPDATE`, then its savings rows. The balance check runs under that lock.

**Audit:** `association_saving.create`, `.void`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-020 (new) | Record the month's payroll savings confirmed by HR (salary, ordinary, extraordinary, employer) | `POST /api/v1/association/members/{id}/savings/payroll` | `association_saving.create` | BR-ASO-007, BR-ASO-006 |
| UC-ASO-021 (new) | Record a deposit or withdrawal of ordinary or extraordinary savings | `POST /api/v1/association/members/{id}/savings/movements` | `association_saving.create` | BR-ASO-008 |
| UC-ASO-022 (new) | A member's savings ledger, with running balances (ordinary, extraordinary, employer, own) | `GET /api/v1/association/members/{id}/savings` | `association_member.read` | BR-ASO-008 |
| UC-ASO-023 (new) | Simulate the year's yield distribution | `POST /api/v1/association/members/{id}/savings/yield-simulation` | `association_member.read` | BR-ASO-009 |
| UC-ASO-024 (new) | The contributions file for HR: the month's enabled instructions (CSV) | `GET /api/v1/association/payroll-instructions/export?month=` | `association_saving.create` | BR-ASO-005, BR-ASO-006 |
| UC-ASO-025 (new) | Void an unposted savings record (another person) | `POST /api/v1/association/savings/{id}/void` (`If-Match`) | `association_saving.void` | BR-ASO-008, BR-APR-007 |
| UC-ASO-026 (new) | The month's savings records ("Ahorro por planilla"; flagged first) | `GET /api/v1/association/savings?month=&kind=` | `association_member.read` | BR-ASO-007 |

### Rules
**BR-ASO-007 (new; L41097-41107):**
- One live payroll record per member and month.
- The employer contribution is ≤ 300 bps of that month's salary.
- The record flags itself, and needs a reason, when:
  - the ordinary amount differs from the instruction's (or from 300 bps of the salary when there is none);
  - the employer amount is not 300 bps;
  - the extraordinary amount is over 2 700 bps;
  - the salary or the extraordinary amount differs from an enabled instruction's.

**BR-ASO-008 (new; L41109-41114):**
- A withdrawal never takes the ordinary or the extraordinary running balance below zero at any date. It is checked over the member's whole history from the new record's date.
- A void that would do so is refused.

**BR-ASO-009 (new; L41121-41124):**
- The year's yield is the average daily balance (ordinary + extraordinary + employer) × the rate, half-up: 10 % is the reserve, 90 % goes to the member.
- The rate is the year's `RENDIMIENTO_AHORRO` agreement, or a free scenario rate while it is undefined; the answer says which.
- Nothing is stored or posted.

### Design
**Permissions:** `association_saving.create`, `.void`.

**Errors:**
- `ASO_PAYROLL_SAVING_DUPLICATE` (409)
- `ASO_SAVING_DIFFERENCE_REASON` (422)
- `ASO_EMPLOYER_OVER_LIMIT` (422)
- `ASO_SAVING_BELOW_ZERO` (422, `params.kind`, `date`)
- `ASO_SAVING_POSTED` (409)

The void calls `ledger.api.refuseVoidByAuthor` with the document name `ASSOCIATION_SAVING` (`JRN_VOID_BY_AUTHOR`), as every void does (`backend/CLAUDE.md`).

**Screens:**
- "Ahorro por planilla": the form proposes the instruction's amounts (V338 L41979-41983);
- "Otros aportes y retiros";
- the member's savings card;
- the simulation's disclosure.

The CSV is built on the server, with Spanish headers (flagged in its use case).

### Stages
1. The migration (db-reviewer) and UC-ASO-020..026. Tests:
   - TC-ASO-020-*: a duplicate, a flag, the employer cap;
   - TC-ASO-021-*: below zero at a past date;
   - TC-ASO-023-*: a synthetic yield against a hand-computed figure.
2. Web.

**Specs:** new `aso.savings.spec.ts`.

**Seeds:** `200_demo_association.sql` gains two months of payroll savings for the synthetic members.

### Touches the serial core and other tracks
None. The posting is S6's.

### Conflicts
None.

### Reversed answers
None.

### Taken provisionally
- An unposted record may be voided by another person (V338 has no void).
- The channels are `CAJA`, `BANCO` and `TRANSFERENCIA` (V338 keeps a free "vía").
- The yield simulation is per member (V338 L41118).

### What the user decides
None.

### V338 parity notes
V338's "the extraordinary does not raise the employer's contribution" is kept as BR-ASO-006. Nothing is left out.

---

## S3: Loan engine and simulator

### Entities
No table. The engine is the pure `association.loan.Amortisation`, written on kernel types; S4 stores what it computes.

**The products** are a code enum, not data (V338 hard-codes them, L40634, L40845):

| Product | Term | Repayment |
|---|---|---|
| `FINANCIAMIENTO` | 13-60 months | instalments |
| `EXTRAFINANCIAMIENTO` | 1-12 months | instalments |
| `BONO14` | — | one payment at maturity |
| `AGUINALDO` | — | one payment at maturity |

For the two single-payment products (L42438, L41170-41174):
- **Disbursement season:** Bono 14 in December or January to June; Aguinaldo in July to November.
- **Default maturity:** 14 July for Bono 14; 15 December for Aguinaldo.
- **Day base:** 365 or 360.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-030 (new) | Simulate a loan: product, amount, date, term, method, policy (`TARIFARIO`; `VEHICULO` with a note; `LIBRE`, a free rate for simulation only), custom instalments | `POST /api/v1/association/loan-simulations` | `association_member.read` | BR-ASO-010..014 |
| UC-ASO-031 (new) | Export a simulated plan as XLSX (its PDF is the simulator's print view, ADR-0024; narrowed 2026-12-19: the loan plan's export is a new use case of S4) | `POST /api/v1/association/loan-simulations/export?format=` and `GET /api/v1/association/loans/{id}/plan?format=` | `association_member.read` / `association_loan.read` | BR-ASO-013 |
| UC-ASO-032 (new) | The products, with their terms, seasons and bases | `GET /api/v1/association/loan-products` | `association_member.read` | BR-ASO-011 |

### Rules
**BR-ASO-011 (new).** The four products, their terms, seasons, maturities and bases, as above. A single payment's maturity is after the disbursement date.

**BR-ASO-012 (new; L41989, L41993-41996):**
- The band follows the amount: ≤ Q100,000.00; Q100,000.01 to Q101,000.00; > Q101,000.00.
- `VEHICULO` takes the vehicle band and needs a documented note.
- The rate is the band's at the disbursement date.
- A `LIBRE` rate is for simulation only, and a band with no rate cannot be formalised.

**BR-ASO-013 (new, Q9; L40828-40842).** Exact amortisation (ADR-0030 "Loan math"), in five methods:
- `ANTICIPADA`: a level instalment; the first one at disbursement, with no interest;
- `VENCIDA`: a level instalment; the first one a month after;
- `CAPITAL_UNIFORME`: half-up(P/n) of capital plus the interest;
- `PLAN_VARIABLE`: a given instalment, each one overridable;
- `UNICO`: one payment at maturity, with simple interest on days / base.

In every method any instalment but the last may be overridden, and the last is the balance plus its interest. Instalments fall monthly on the disbursement day; a start on a month-end stays on month-ends (L40829).

**BR-ASO-014 (new; L40838, L40845-40850):**
- every instalment covers its interest;
- no plan settles before its term;
- the amount is ≥ n cents;
- the disbursement year is plausible.

### Design
**Errors** (their `params` carry the instalment and the interest):
- `ASO_TERM_OUT_OF_RANGE` (422)
- `ASO_SEASON_INVALID` (422)
- `ASO_RATE_UNDEFINED` (422)
- `ASO_RATE_NOT_FORMALISABLE` (422)
- `ASO_VEHICLE_NOTE_REQUIRED` (422)
- `ASO_INSTALMENT_BELOW_INTEREST` (422)
- `ASO_PLAN_SETTLES_EARLY` (422)
- `ASO_AMOUNT_BELOW_TERM` (422)

**Exports:**
- PDF: **corrected 2026-12-19 (the coordinator, ADR-0024): there is no server renderer; the PDF is the browser's print of a print view ("Imprimir / PDF", the design system's print pattern).** The server answers the XLSX only; the simulator page has a print layout, and TC-ASO-031-02 is an e2e that opens it.
- XLSX: `platform.api.xlsx` (ADR-0030). S3 builds it. **Checked 2026-12-19, required:**
  - **The writer is an extraction, not a second implementation.** The only server writer is `sales`' internal `StoreCreditXlsx` with `XlsxSheet` and `MoneyCell` (`backend/modules/sales/src/main/kotlin/com/bbacore/sales/sal/StoreCreditXlsx.kt`, JDK zip, no dependency; used by `StoreCreditBatchService.kt:296`, UC-SAL-054, and `StoreCreditLedgerService.kt:286`). S3 moves them to `platform.api.xlsx` (several sheets and a header row added as the lots need) and switches `sales` to it in the same stage; UC-SAL-054's and the ledger's tests prove the bytes unchanged.
  - **There is no server reader to extract.** The store-credit return is read in the browser by `@bba/ui`'s `readXlsx` (`web/projects/ui/src/lib/xlsx.ts`, UC-SAL-055 step 1; the user's decision 2 of 2026-12-10: in-house, no dependency), and the server re-checks the rows it is sent. BR-ASO-025 (values only, no formulas, the file's hash tied to what is applied) needs the server to read the stored file, so the reader is **new code**: a Kotlin port of `xlsx.ts`'s contract (legacy XLS, ZIP64, encryption and other methods refused; the inflate and row limits; shared and inline strings; plain decimals never through a float; date formats), run on the same fixture workbooks as `xlsx.spec.ts`. Taken provisionally (reconciliation); the alternative, reading the return in the browser as UC-SAL-055 does, leaves the hash unproved against the rows.

**Screen:** "Simulador de préstamos", with V338's glossary disclosure (L40858-40869) and the rate hint.

### Stages
1. **The engine**, with property tests:
   - the capital sums to the principal;
   - integer cents;
   - the last instalment absorbs the difference;
   - V338's five methods on synthetic amounts, against a hand-checked table;
   - 365 against 360.

   No database work. It starts as soon as the module exists (S1 stage 3).
2. UC-ASO-030..032, with `platform.api.xlsx` (writer and reader; the reader's tests now, its use in S5).
3. Web.

**Specs:** new `aso.simulator.spec.ts`.

### Touches the serial core and other tracks
`platform` gains `api.xlsx` (shared code): `sales`' writer moves into it (an extraction; `sales` is switched in the same stage), and the reader is new (above).

### Conflicts
None. ADR-0005 is kept (Q9).

### Reversed answers
None.

### Taken provisionally
- The products are code, not data.
- Overriding an instalment works in every method (V338's `custom`, L40851).

### What the user decides
None.

### V338 parity notes
V338's floating-point annuity (L40830) is replaced by the exact one (Q9). A plan may differ from V338's by a cent, which the last instalment absorbs.

---

## S4: The credit workflow and the disbursement

### Entities
Migration `aso_loans`.

**`association_loan`:**
- Numbers (L42129-42133, L42232):

  | Series | Given at |
  |---|---|
  | `SC-NNNNNN` (folio) | the quote |
  | `CT-NNNNNN` (contract) | approval |
  | `PG-NNNNNN` (pagaré) | its issue |
  | `PR-NNNNNN` (loan) | release |
  | `SD-NNNNNN` (disbursement order) | release |

- The terms, frozen from the request: `member_id`, `product`, `amount`, `rate_bps`, `band`, `policy`, `vehicle_note`, `method`, `term`, `disbursement_date`, `maturity_date`, `day_base`, `custom` (JSON), `purpose`.
- The credit:
  - `request_reference` (unique);
  - `analysis_result`, `analysis_text`, `analyst_id`;
  - `credit_round_id`, `approved_by/at`;
  - `approval_route` (`GERENCIA | JUNTA`, from the limit at the decision).
- The pagaré:
  - `promissory_issue_place`, `promissory_payment_place`, `promissory_issued_on`;
  - `signed_on`, `contract_signed_reference` (unique);
  - `promissory_file_id`, `promissory_sha256` (unique among live loans);
  - `release_round_id`.
- `payee_fingerprint`: frozen at the release, as BR-PAY-041's.
- `balance`, `interest_due`, `arrears`: kept by S5's payments.
- `status`: `COTIZACION → EN_APROBACION → APROBADO → EN_LIBERACION → AUTORIZADO → VIGENTE → PAGADO`, plus `RECHAZADO` and `DESCARTADO` (a dropped quote).
- `version`.
- Guard `association_loan_guard`:
  - `EN_APROBACION` names an `OPEN` `ASOC_CREDIT` round of the loan, and `APROBADO` its `APPROVED` round;
  - `EN_LIBERACION` names an `OPEN` `ASOC_RELEASE` round, and `AUTORIZADO` its `APPROVED` one;
  - `VIGENTE` needs a live disbursement;
  - `RECHAZADO` is reached three ways: from `COTIZACION` by an unfavourable analysis (no round), from `EN_APROBACION` with its credit round `REJECTED`, from `EN_LIBERACION` with its release round `REJECTED`;
  - the terms are immutable from `EN_APROBACION` on.

**`association_loan_instalment`:** the original plan, numbered: date, opening balance, interest, capital, payment, closing balance. Written at approval, never changed.

**`association_release_signature`:**
- loan, round;
- seat: `PRESIDENCIA | VICEPRESIDENCIA | TESORERIA`;
- signer, time, act reference.
- Unique per (round, seat) and per (round, signer).

**`association_disbursement`:**
- Number: `DS-NNNNNN`.
- `loan_id` (one live per loan), `bank_account_id`.
- `method`: `CHEQUE | ACH | ELECTRONICO` (as BR-PAY-042's methods).
- `reference`, `date`, `amount`, `receivable_account_id`, `entry_id`.
- `status`: `REGISTRADO | ANULADO`.
- `created_by`, `voided_by/at/reason`.

**Lock orders:**
- A decision: the loan `FOR NO KEY UPDATE` (with `If-Match`), then the round.
- A disbursement:
  1. the loan;
  2. the member `FOR SHARE` (the fingerprint);
  3. the bank account (`markUsed`);
  4. `BankReferences.claim`;
  5. the number;
  6. `Postings.post`;
  7. the insert.
- Its void: the loan, the disbursement, `Postings.voidFor`, `BankReferences.release`.

**Audit:**
- `association_loan.quote`, `.receive`, `.approve`, `.reject`, `.promissory_issue`, `.promissory_upload`, `.sign`, `.release_reject`;
- `association_disbursement.create`, `.void`.

Each event also writes an `association_log` row; changes and rejections are flagged.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-040 (new) | Save a quote for an active member | `POST /api/v1/association/loans` | `association_loan.create` | BR-ASO-003, BR-ASO-011..014 |
| UC-ASO-041 (new) | Change or discard a quote | `PATCH /api/v1/association/loans/{id}`, `POST …/{id}/discard` (`If-Match`) | `association_loan.create` | BR-ASO-015 |
| UC-ASO-042 (new) | "Solicitudes y cobros": list loans by member, status and product. Default sort: folio descending | `GET /api/v1/association/loans` | `association_loan.read` | BR-ASO-015 |
| UC-ASO-043 (new) | Get a loan: terms, plan, payments, signatures, history | `GET /api/v1/association/loans/{id}` | `association_loan.read` | BR-ASO-015 |
| UC-ASO-044 (new) | Receive the signed request and record the analysis; a favourable one submits `ASOC_CREDIT` | `POST /api/v1/association/loans/{id}/receive` (`If-Match`) | `association_loan.analyze` | BR-ASO-015, BR-ASO-017 |
| UC-ASO-045 (new) | Approve the credit: the plan is frozen, the contract numbered, the pagaré issued when its places are given. Above the limit without `approve_unlimited`: `403 AUTH_FORBIDDEN` with `params.permission`, as UC-PUR-007 A1 | `POST …/{id}/approve` (`If-Match`) | `association_credit.approve` (also `.approve_unlimited` above the limit) | BR-ASO-016, BR-ASO-017, BR-ASO-018, BR-APR-002 |
| UC-ASO-046 (new) | Reject the credit, with a reason | `POST …/{id}/reject` (`If-Match`) | as UC-ASO-045, by route | BR-ASO-016, BR-ASO-017 |
| UC-ASO-047 (new) | Issue the pagaré (places of issue and payment) | `POST …/{id}/promissory-note` (`If-Match`) | `association_loan.create` | BR-ASO-018 |
| UC-ASO-048 (new) | Print the contract, the pagaré with its plan annex, the request (PDF) | `GET …/{id}/documents/{kind}` | `association_loan.read` | BR-ASO-018 |
| UC-ASO-049 (new) | Upload the signed pagaré, once (files, SHA-256, signing date, contract reference). It submits `ASOC_RELEASE` | `POST …/{id}/promissory-note/upload`, then `…/confirm` (`If-Match`) | `association_loan.create` | BR-ASO-019, BR-ASO-020 |
| UC-ASO-050 (new) | Sign the release for one's seat. The second signature authorises the loan, numbers it, freezes the payee and issues the order | `POST …/{id}/release/sign` (`If-Match`) | `association_release.sign_presidency`, `.sign_vice_presidency` or `.sign_treasury` | BR-ASO-020, BR-APR-002 |
| UC-ASO-051 (new) | Reject at release (a signer, with a reason) | `POST …/{id}/release/reject` (`If-Match`) | a seat code | BR-ASO-020 |
| UC-ASO-052 (new) | Disbursement orders waiting in Treasury | `GET /api/v1/association/disbursement-orders` | `association_disbursement.read` | BR-ASO-021 |
| UC-ASO-053 (new) | Record the disbursement (cheque, ACH or electronic) and post its EG; the loan goes `VIGENTE` | `POST /api/v1/association/disbursements` (`Idempotency-Key`) | `association_disbursement.create` | BR-ASO-021, BR-ASO-004, BR-TRE-018, BR-JRN-016 |
| UC-ASO-054 (new) | Void a disbursement with no payment applied (another person); the loan goes back to `AUTORIZADO` | `POST /api/v1/association/disbursements/{id}/void` (`If-Match`) | `association_disbursement.void` | BR-ASO-021, BR-APR-007 |
| UC-ASO-055 (new) | "Autorizaciones de crédito": credits to decide, releases to sign and exceptions to decide (S5), by the caller's codes | `GET /api/v1/association/approvals` | any of the deciding codes | BR-ASO-016, BR-ASO-020, BR-ASO-028 |
| UC-ASO-056 (new) | Print the disbursement order (PDF) | `GET /api/v1/association/disbursement-orders/{loanId}/document` | `association_disbursement.read` | BR-ASO-021 |
| UC-REP-004 (rev.) | "Por atender" gains the association's lines: credits to approve, releases to sign, orders to disburse, exceptions, the posting queue | existing | existing | BR-REP-009 |

### Rules
**BR-ASO-015 (new; L42359-42410):**
- The statuses above.
- At reception:
  - the request reference is unique;
  - the planned date is ≥ today;
  - the season holds;
  - the rate matches the table (L41993-41996).
- An unfavourable analysis ends the request `RECHAZADO`.
- Once received, the terms cannot change; a changed need is a new request (L42406).

**BR-ASO-017 (new; L42276-42281):**
- The approver is neither the request's creator nor its analyst (the engine bars both).
- At approval, the planned date is confirmed and is still ≥ today.
- The member's identity has not changed since the request (L42375).

**BR-ASO-018 (new; L42377-42380, L42161-42189):**
- Approval writes the plan and the contract number.
- The pagaré carries its places, its number and the approved terms.
- A printed document that does not match the approved terms is refused.
- The texts are V338's, marked "Modelo de prueba · pendiente de revisión legal" until the client answers.

**BR-ASO-019 (new; L42203-42227):**
- The signed pagaré is a PDF, JPEG or PNG of up to 8 MB. Its SHA-256 is unique among the company's live loans.
- Its signing date runs from the pagaré's issue to the planned disbursement date, and is ≤ today.
- The contract's signed reference is unique, and differs from the request's.
- The signed pagaré is taken once (L42206, L42217): a loan holding one refuses another (`ASO_PROMISSORY_ALREADY_FILED`, 409). V338's re-signing path (L42222, L42244) serves only files from before the pagaré existed, which we do not have.

**BR-ASO-020 (new; L42264, L42276-42287; ADR-0030):**
- Two signatures, by two different people holding two different seat codes, each signing as one seat. **Two people, not two seats (reconciled 2026-12-19):** the first signature is the round's `VALIDATE`, the second its `APPROVE`, and the engine refuses one user both (BR-APR-002), whatever seats that user holds; the module adds only that the two seats differ. In `…0003` `ADMIN` (`admin3@`, and T-UI's `direccion@`) holds all three seat codes: one such person signs once and is refused the second signature; two different such people may sign.
- The engine bars the request's creator, its analyst and the credit's approver, as editors of the round.
- The stored pagaré's hash is rechecked before each signature.
- The second signature authorises the loan, numbers it, freezes the member's payee fingerprint (bank code, type, number) and issues the disbursement order.
- A signer's rejection ends the loan `RECHAZADO`.

**BR-ASO-021 (new; L28380-28402, L42593-42603; T-TRE's note):**
- One live disbursement per loan:
  - its amount is the approved amount;
  - its date is the planned date, ≥ the signing date and ≤ today.
- A transfer (`ACH` or `ELECTRONICO`) goes to the member's verified account, whose fingerprint must still match the order's.
- BR-PAY-042's destination-bank check applies (`ACH` across banks, `ELECTRONICO` within one bank). It is copied into the association; moving it to `treasury.api` goes to the backlog.
- The reference is claimed in the bank-reference registry.
- The EG debits the product's receivable (the `LOAN_*` default, which the recorder may change to another posting account) and credits the bank account's account.
- The recorder is neither of the release's signers.
- A disbursement is voided only while no payment is applied, by another person (BR-APR-007); the void reverses the EG and frees the reference.

### Design
**ADR-0017 amendment** (below): `ASOC_CREDIT` {1}, `ASOC_RELEASE` {2}.
- `association` declares `AssociationCreditApprovalPlans` and `AssociationReleaseApprovalPlans`.
- The guard ties the loan's status to its rounds.
- At submission, `recordEdit` notes the creator (on the credit round) and the creator, the analyst and the approver (on the release round).

**Files:**
- Purpose `association-promissory-note` (lower-kebab: `stored_file_purpose_ck` is `^[a-z][a-z0-9-]{0,39}$`): PDF, JPEG or PNG, 8 MB, `hashContent = true` (ADR-0019 amendment 4, ADR-0030).
  - **Superseded 2026-12-20 (coordinator ruling, ADR-0030 note):** there is no `hashContent` nor ADR-0019 amendment 4 for the pagaré. UC-ASO-049's confirm attaches the upload, hashes the bytes it reads back, stores them as a server-owned copy with `FileStorage.put` and releases the upload; see UC-ASO-049 and BR-ASO-019.
- Upload: ask, then confirm (`API_CONVENTIONS.md` §10). The confirm, in the loan's transaction: attaches the file, reads its hash, checks uniqueness and submits the round.
- Download: a presigned `GET`, after `association_loan.read`.

**Posting:** `Postings.post(origin ASSOCIATION, type EG, document ASSOCIATION_DISBURSEMENT, purpose MAIN)`. The registration widens the closed lists (ADR-0030, Consequences). This follows T-TRE's note (`T-TRE.md`, "Note for T-ASOC"): the disbursement does not reuse PAY's employee payment. It reuses the primitives payroll's payments use:
- `BankAccounts.markUsed`;
- `BankReferences.claim`;
- `Postings`;
- the approval engine;
- a payer who is none of the signers.

**The Treasury screen:** "Desembolso de préstamos", the second entry of group `treasury` (ASOC338 L14496). The flow:
1. the orders;
2. the form: method, bank account, reference, proof;
3. the review, with "Confirmo el documento, el monto y el beneficiario" (L28381);
4. record;
5. the receipt.

**Permissions:**
- `association_loan.read`, `.create`, `.analyze`;
- `association_credit.approve`, `.approve_unlimited`;
- `association_release.sign_presidency`, `.sign_vice_presidency`, `.sign_treasury`;
- `association_disbursement.read`, `.create`, `.void`.

**Errors:**
- `ASO_LOAN_STATUS_INVALID` (409)
- `ASO_REQUEST_REFERENCE_DUPLICATE` (409)
- `ASO_DATE_PASSED` (422)
- `ASO_TERMS_CHANGED` (409)
- `ASO_MEMBER_CHANGED` (409)
- `ASO_PROMISSORY_DUPLICATE` (409)
- `ASO_PROMISSORY_ALREADY_FILED` (409)
- `ASO_PROMISSORY_HASH_MISMATCH` (409)
- `ASO_SIGNING_DATE_INVALID` (422)
- `ASO_CONTRACT_REFERENCE_DUPLICATE` (409)
- `ASO_SEAT_ALREADY_SIGNED` (409)
- `ASO_SEAT_AMBIGUOUS` (422: the signer holds several seat codes and named none)
- `ASO_DISBURSEMENT_MISMATCH` (422)
- `ASO_DISBURSER_NOT_INDEPENDENT` (422)
- `ASO_BANK_NOT_VERIFIED` (422)
- `ASO_PAYEE_CHANGED` (409)
- `ASO_DESTINATION_BANK` (422, `reason` as `PAY_DESTINATION_BANK`'s)
- `ASO_DISBURSEMENT_HAS_PAYMENTS` (409)

A reference already in use answers `TRE_REFERENCE_DUPLICATE`.

**Screens:**
- the loan's detail, by stage (V338's `stage`, L42398-42410);
- "Autorizaciones de crédito" (UC-ASO-055), with the decision form and the date confirmation;
- printing: the contract, the pagaré, the order.

### Stages
Waits for S1, S3 and the registration migration (the three subjects and the journal lists). Stage 3 (the EG and its void) is a serial merge after T-PRL-RUN's RUN-1, the build's posting rewrite (RECONCILE.md).

1. The migration (db-reviewer) and UC-ASO-040..048 and 055. Tests:
   - TC-ASO-044-*;
   - TC-ASO-045-*: the route by limit; a lowered limit re-routes; the creator and the analyst are barred;
   - TC-ASO-046-*.
2. UC-ASO-049..051, with the files amendment (the content hash). Tests:
   - TC-ASO-049-*: a duplicate hash; a second upload refused;
   - TC-ASO-050-*: the same seat; the same person; **`admin3@`, holding all three seats, signs as Presidencia and is refused as Tesorería (the engine's BR-APR-002 refusal), then `tesoreriajd3@` completes it**; the approver barred; the hash rechecked.
3. UC-ASO-052..054 and 056, and UC-REP-004's lines. Tests:
   - TC-ASO-053-*: the EG's lines; the reference claimed; a transfer needs verified details and a matching fingerprint; the destination bank; a signer is barred;
   - TC-ASO-054-*.

   Advisor before the merge (posting, void, approvals).
4. Web.

**Specs:**
- new: `aso.loans.spec.ts`, `aso.approvals.spec.ts`, `aso.disbursements.spec.ts`;
- touched: `apr.plans.spec.ts` (two plans), `reporting.home.spec.ts` ("Por atender").

**Demo** (`scripts/demo-data.py`): one loan per product taken through the workflow by the `…0003` users, each release signed by two different people (`presidencia3@` and `tesoreriajd3@`, never `admin3@` twice); two are left `VIGENTE`, and one `AUTORIZADO`, waiting in Treasury.

### Touches the serial core and other tracks
- **The approval engine:** two subjects, in the registration migration (PRL-0).
- **Posting:** a new origin, with its types and document types, in the registration. The advisor sees the merge.
- **`bank_reference_document_kind_ck`:** `ASSOCIATION_DISBURSEMENT`, in the registration.
- **`platform`'s files:** the content hash and `read` (ADR-0019 amendment).
- **T-TRE:** the Treasury group gains this entry. BR-PAY-042's check is copied, not shared; promoting it to `treasury.api` is T-TRE's or the backlog's to decide.
- **`reporting`:** lines in `Pending.kt` (coordinate with T-PRL-RUN's and T-PRL-HR's "Por atender" kinds; UC-REP-004 is revised by all three: whichever merges second rebases).

### Conflicts
None with a Confirmed rule. BR-APR-002 is kept by replacing V338's passwords with permission codes and the engine.

### Reversed answers
None.

### Taken provisionally
- The disburser is neither of the release's signers.
- A disbursement may be voided before any payment (V338 has no void).
- A signer may reject at release.
- The Junta may approve below the limit.
- The receivable account can be changed at disbursement (V338 has it picked, L28396).
- V338's "transferencia" is offered as `ACH` or `ELECTRONICO`, with BR-PAY-042's check.
- The payee fingerprint is frozen at release.
- The folio, loan, contract, pagaré, order and disbursement series are sequences per company that do not restart by year (BR-NUM).

### What the user decides
None. The approvals follow Q6; the ADR-0017 amendment is accepted with the list.

### V338 parity notes
Left out:
- the `ENS-` practice lots and practice loans;
- the per-browser IndexedDB file store (ours is files, ADR-0019);
- the Board activation and officer-password forms (L42023, L42081): officers are users holding the seat codes, granted in UC-AUTH's user screen.

---

## S5: Collections (HR lots, payments, exceptions)

### Entities
Migration `aso_collections`.

**`association_lot`:**
- Number: `RH-YYYYMM-NNN`.
- `month`.
- `rows`: frozen JSON per instalment (loan, member code, product, instalment, date, planned, expected, exception case, opening balance, interest).
- `expected_total`, `issued_by/at`, `file_id` (the XLSX sent).
- `sent_reference`, `sent_by/at`.
- `status`: `EMITIDO → ENVIADO → APLICADO`, or `ANULADO` (through `ASOC_LOT_CANCEL`, from `EMITIDO` or `ENVIADO`).
- `cancel_round_id`, `cancel_reason`.
- One live, non-applied lot per month (a partial index).

**`association_lot_return`** (every upload is kept):
- `lot_id`, `file_id`, `sha256`;
- the payroll entry's `payroll_entry_reference`, `payroll_entry_date` and `payroll_entry_total`;
- `errors` (JSON of codes per cell), `actual_total`;
- `uploaded_by/at`.
- The applied return's `sha256` is unique among applied lots.

**`association_loan_payment`:**
- Number: `CB-NNNNNN`.
- `loan_id`.
- `kind`: `CUOTA | RECUPERACION | ABONO_CAPITAL | LOTE`.
- `lot_id`, `date`, `reference`.
- `planned`, `amount`, `interest`, `capital`, `reason`.
- `lines`: interest and capital per instalment.
- `entry_id` (S6).
- `status`: `REGISTRADO | ANULADO`.

**`association_instalment_exception`:**
- Number: `EX-NNNNNN`.
- `loan_id`, `instalment`, `due_date`.
- `planned`, `amount`: below the planned amount; 0 is a suspension.
- `reason`: `EMERGENCIA_FAMILIAR | SUSPENSION_O_ACCIDENTE | FALLECIMIENTO_FAMILIAR | OTRA`.
- `reference` (unique).
- `requested_by/at`.
- `status`: `PENDIENTE | AUTORIZADA | RECHAZADA | REVOCADA`.
- `decided_by/at`, `decision_reference`.

**Lock orders:**
- Issue: the month's advisory lock, the loans in id order `FOR SHARE`, the lot insert.
- Apply: the lot `FOR NO KEY UPDATE`, its loans in id order `FOR NO KEY UPDATE`, the payments.
- A manual payment: the loan, then its open lot `FOR SHARE` (refused when a lot holds it).

**Audit:**
- `association_lot.issue`, `.send`, `.return`, `.apply`, `.cancel_request`, `.cancel_approve`, `.cancel_reject`;
- `association_payment.create`, `.void`;
- `association_exception.request`, `.decide`, `.revoke`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-060 (new) | The month's due instalments for HR: a preview, with exceptions applied and blockers | `GET /api/v1/association/deduction-lots/preview?month=` | `association_lot.read` | BR-ASO-024 |
| UC-ASO-061 (new) | Issue the month's lot and its XLSX | `POST /api/v1/association/deduction-lots` | `association_lot.create` | BR-ASO-024 |
| UC-ASO-062 (new) | List lots; get a lot with its returns and events | `GET /api/v1/association/deduction-lots`, `…/{id}` | `association_lot.read` | BR-ASO-024..027 |
| UC-ASO-063 (new) | Download the lot's XLSX | `GET …/{id}/file` | `association_lot.read` | BR-ASO-024 |
| UC-ASO-064 (new) | Record its sending to HR (a reference) | `POST …/{id}/send` (`If-Match`) | `association_lot.create` | BR-ASO-024 |
| UC-ASO-065 (new) | Upload HR's return (files, XLSX, hash) with the payroll entry's reference, date and total; validated cell by cell, errors listed | `POST …/{id}/returns` (ask, then confirm) | `association_lot.create` | BR-ASO-025 |
| UC-ASO-066 (new) | Apply the last clean return, once: interest first, then the oldest instalment | `POST …/{id}/apply` (`If-Match`, `Idempotency-Key`) | `association_lot.create` | BR-ASO-023, BR-ASO-026 |
| UC-ASO-067 (new) | Request a lot's cancellation (a reason of at least 5 characters); submits `ASOC_LOT_CANCEL` | `POST …/{id}/cancel` (`If-Match`) | `association_lot.cancel` | BR-ASO-027 |
| UC-ASO-068 (new) | Approve or reject the cancellation (another person) | `POST …/{id}/cancel/approve`, `…/reject` (`If-Match`) | `association_lot.approve` | BR-ASO-027, BR-APR-002 |
| UC-ASO-069 (new) | Record a manual payment: an instalment, a recovery of arrears or an extra capital payment | `POST /api/v1/association/loans/{id}/payments` | `association_payment.create` | BR-ASO-022, BR-ASO-023 |
| UC-ASO-070 (new) | Void an unposted manual payment that is its loan's last (another person) | `POST /api/v1/association/payments/{id}/void` (`If-Match`) | `association_payment.void` | BR-ASO-023, BR-APR-007 |
| UC-ASO-071 (new) | Request an exception for the next due instalment | `POST /api/v1/association/loans/{id}/exceptions` | `association_exception.create` | BR-ASO-028 |
| UC-ASO-072 (new) | Decide an exception (authorise or reject), or revoke it | `POST /api/v1/association/exceptions/{id}/decide`, `…/revoke` (`If-Match`) | `association_exception.approve` (also `.approve_unlimited` above the limit) | BR-ASO-028 |
| UC-ASO-073 (new) | The exceptions queue, pending first | `GET /api/v1/association/exceptions` | `association_loan.read` | BR-ASO-028 |

### Rules
**BR-ASO-022 (new; L41054-41075, L41563):**
- A payment's date is ≥ the loan's last movement.
- A regular instalment is ≤ its planned amount; a difference needs a reason and is flagged.
- A recovery is ≤ the arrears.
- An extra payment:
  - goes to capital only;
  - comes after any interest due;
  - is less than the balance.
- A loan in an open lot, or with an open exception, takes payments from the HR lot only.
- When the balance and the interest due are both zero, the loan is `PAGADO`.

**BR-ASO-023 (new; L41546-41565, L41036):**
- A payment is applied to the owed instalments' interest, oldest first, then to their capital, oldest first.
- What goes unpaid carries as arrears, with no penalty. It does not raise the next instalment, and is recovered by a separate payment.
- Interest runs on the outstanding balance.
- An extra capital payment keeps the instalment and shortens the plan.

**BR-ASO-024 (new; L41668-41683):**
- One live, non-applied lot per month, and no pending exception due in the month.
- The lot's rows are the `VIGENTE` loans' due instalments, at an authorised exception's amount where there is one.
- Issuing freezes each loan's state, and is refused if a loan changed since the preview (L41671-41672).
- The XLSX: sheet "Descuentos", headers on row 5, columns A-J (L41686): Lote, Código, Asociado, Préstamo, Producto, Cuota, Vencimiento, Solicitado, Descontado, Motivo.
- The sending is recorded before a return is accepted.

**BR-ASO-025 (new; L41752-41815):**
- The return is an XLSX of up to 12 MB:
  - one sheet, "Descuentos";
  - the headers unchanged;
  - values only, with no formulas or errors;
  - no extra column.
- Per row:
  - columns A-H are unchanged;
  - the deducted amount is present (0 allowed) and ≤ the requested one;
  - a difference needs a reason of 3-300 characters.
- The payroll entry's date is ≥ each loan's last movement, and its reference is unused on the loan.
- The rows sum to the payroll entry's total.
- Every return's SHA-256 is recorded.

**BR-ASO-026 (new; L41847-41865):**
- Only the last return is applied. It must be clean, and it is validated again at apply.
- A file's hash is never applied twice.
- Applying writes one `LOTE` payment per loan and sets the lot `APLICADO`.
- Interest + capital equals the return's total, or nothing is written.

**BR-ASO-027 (new; L41937; BR-APR-007's family):**
- An `EMITIDO` or `ENVIADO` lot may be cancelled, on a request with a reason, approved by another holder of `association_lot.approve` (V338 lets one person cancel).
- Its instalments are then free for a new lot.

**BR-ASO-028 (new; L42292-42341):**
- An exception may be requested for the next due instalment of a `VIGENTE` loan outside an open lot:
  - for an amount below the planned one;
  - with a listed reason and a unique reference.
- It is decided by the loan's route (BR-ASO-016, at the decision), never by the requester.
- An authorised exception may be revoked (with the decider's codes and a reason).
- The lot asks for the authorised amount.

### Design
**ADR-0017 amendment:** `ASOC_LOT_CANCEL` {1} (below).

**Files:**
- `association-lot-file`: the XLSX the server builds (`put`).
- `association-lot-return`: XLSX, 12 MB, `hashContent`. The server reads it with `platform.api.xlsx`'s reader (S3).

T-TRE's "the consumer freezes the reference" pattern applies to the payroll entry reference a lot records.

**Permissions:**
- `association_lot.read`, `.create`, `.cancel`, `.approve`;
- `association_payment.create`, `.void`;
- `association_exception.create`, `.approve`, `.approve_unlimited`.

**Errors:**
- `ASO_LOT_OPEN_FOR_MONTH` (409)
- `ASO_LOT_PENDING_EXCEPTIONS` (409)
- `ASO_LOT_LOANS_CHANGED` (409)
- `ASO_LOT_NOT_SENT` (409)
- `ASO_LOT_RETURN_INVALID` (422, `params.cells`: a list of `{cell, code}`)
- `ASO_LOT_TOTAL_MISMATCH` (422)
- `ASO_LOT_FILE_ALREADY_APPLIED` (409)
- `ASO_LOT_STATUS_INVALID` (409)
- `ASO_LOAN_IN_OPEN_LOT` (409)
- `ASO_PAYMENT_OVER_PLANNED` (422)
- `ASO_PAYMENT_DATE_BACKWARDS` (422)
- `ASO_PAYMENT_DIFFERENCE_REASON` (422)
- `ASO_INTEREST_DUE_FIRST` (422)
- `ASO_EXCEPTION_OPEN` (409)
- `ASO_EXCEPTION_REFERENCE_DUPLICATE` (409)
- `ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT` (422)

**Screens:**
- "Descuentos para RR. HH.": the month's home, issue, send, upload, the validation table, apply (with "Confirmo el total de la póliza", L41935), cancel;
- the loan's payment form;
- the exceptions panel.

"Por atender" gains lots to apply, cancellations to approve and exceptions to decide.

### Stages
Waits for S1 and S3. The backend works on fixture loans written as the owner role, so it runs in parallel with S4; it merges after S4.

1. The migration (db-reviewer), and UC-ASO-069..073 (payments and exceptions). Tests:
   - TC-ASO-069-*: interest first; arrears without penalty; an extra payment shortens the plan;
   - TC-ASO-072-*: the decider's bars; the routing.
2. UC-ASO-060..068. Tests:
   - TC-ASO-061-*: one lot per month; frozen rows;
   - TC-ASO-065-*: every cell rule, on synthetic XLSX files; a total mismatch;
   - TC-ASO-066-*: applied once; a reused hash;
   - TC-ASO-068-*: segregation of duties.
3. Web.

**Specs:** new `aso.lots.spec.ts`, `aso.payments.spec.ts`.

**Demo:** one lot for the story's month, issued, sent, returned and applied; one exception left pending.

### Touches the serial core and other tracks
- **The approval engine:** one subject (in the registration).
- **`platform.api.xlsx`'s reader:** from S3.
- **No link to `payroll`:** ASTRA's association fee on 211020301 (BR-PRL-046) stays as built.

### Conflicts
None. The round applies BR-APR-007 to a cancellation (the lane's conflict 5).

### Reversed answers
None.

### Taken provisionally
- A lot's cancellation is a one-step round.
- A manual payment may be voided only when it is its loan's last and unposted.
- An exception's decider follows the credit's route at the decision.
- The contributions CSV (S2) and the loan lot are separate files, as in V338.

### What the user decides
None. The client question "which employer feeds the deductions" is in ADR-0030's Consequences.

### V338 parity notes
Left out:
- the `ENS-` practice lots and the "ejemplo" return (L41915-41929);
- V338's hand-built zip and CRC (L41689-41750): ours is `platform.api.xlsx`.

---

## S6: The ledger integration, statements and reports

### Entities
Migration `aso_posting`. `association_saving`, `association_loan_payment` and `association_lot` gain the foreign key of their `entry_id` (S2 and S5 declare the columns nullable). The accounts chosen live in the entry itself.

**Lock order:** the record `FOR NO KEY UPDATE`, then `Postings.post`, then the record's update.

**Audit:** `association_entry.post`, `.void`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ASO-080 (new) | "Integración contable": the subledger movements to post, and those posted (savings, manual payments, applied lots), with the proposed lines | `GET /api/v1/association/postings?state=` | `association_entry.read` | BR-ASO-029 |
| UC-ASO-081 (new) | Post one movement as a DI, with the confirmed accounts | `POST /api/v1/association/postings/{kind}/{id}` (`Idempotency-Key`) | `association_entry.post` | BR-ASO-029, BR-JRN-016, BR-ASO-002 |
| UC-ASO-082 (new) | Void a movement's DI (another person); the movement goes back to the queue | `POST /api/v1/association/postings/{kind}/{id}/void` (`If-Match`) | `association_entry.void` | BR-ASO-029, BR-APR-007 |
| UC-ASO-083 (new) | A member's statement: savings, loans, payments and balances at a date; print, PDF and the phone-width view | `GET /api/v1/association/members/{id}/statement?date=&format=` | `association_member.read` | BR-ASO-030, BR-ASO-034 |
| UC-ASO-084 (new) | Download the member's self-contained copy of the statement (HTML) | `GET …/{id}/statement/copy` | `association_member.read` | BR-ASO-034 |
| UC-ASO-085 (new) | The Board report: tiles, alerts first, the loans with their signatures, the full log; PDF | `GET /api/v1/association/board-report?format=` | `association_report.read` | BR-ASO-031, BR-ASO-032 |
| UC-ASO-086 (new) | The HR deduction summary of a month: lot results by member, with differences and reasons | `GET /api/v1/association/deduction-lots/summary?month=` | `association_lot.read` | BR-ASO-026 |
| UC-ASO-087 (new) | The association's log ("bitácora"), by subject, flagged rows marked | `GET /api/v1/association/log` | `association_report.read` | BR-ASO-032 |
| UC-PER's close checks (rev.) | The association answers with the month's unposted movements (`ledger.api.PeriodCloseChecks`, implemented in `association`) | existing | existing | BR-ASO-029 |

### Rules
**BR-ASO-029 (new; L41126-41152):**
- Each live, unposted savings record, manual payment and applied lot posts once:
  - as a DI, origin `ASSOCIATION`;
  - with the reference `AS-<number>`;
  - dated on the movement.
- The lines are proposed from the defaults:
  - **savings:** ordinary, extraordinary and employer against a counterpart: `EMPLOYER_RECEIVABLE` for payroll; the chosen bank or cash account for deposits and withdrawals;
  - **a payment:** the product's receivable (the capital) and `INTEREST_INCOME`, against the counterpart;
  - **an applied lot:** capital per product and interest, against `EMPLOYER_RECEIVABLE`. The parts must sum to the lot's total (L41138).
- The poster may change any account to another active posting account. The entry must balance.
- A void is by another person, and the movement goes back to the queue.
- The month's close counts the unposted movements dated in it: check `ASO_MOVEMENTS_UNPOSTED`, `BLOCKING`, holder `ASSOCIATION_MOVEMENT`, read code `association_entry.read` (UseCase-PER, "The close checks"). A movement dated in a month already closed stays in the queue; its posting is refused by the ledger's own period check, and it is voided and entered again on an open date. The association repeats no period check of its own.

**BR-ASO-030 (new; L41500-41520):**
- The statement shows, at a date:
  - the member's data;
  - savings by kind, with running balances;
  - each loan's terms, payments and next instalments;
  - arrears.
- Simulations and voided records are excluded.

**BR-ASO-031 (new; L41162-41168).** The Board report shows:
- the requests, the pending approvals, the outstanding capital and the alert count;
- the alerts first;
- every loan, with its route and signatures;
- the full log.

**BR-ASO-032 (new):**
- The association's log is append-only: no update or delete, for any role.
- Every association write adds one row.
- Differences, rejections, exceptions and limit and rate changes are flagged.

**BR-ASO-034 (new; ASOC338 L40491-40494):**
- The phone-width view and the downloadable copy are read-only renderings of the statement, made by staff.
- There is no member sign-in, no link sent to a member, and no member data beyond the statement.

### Design
**Posting:**
- `Postings.post(origin ASSOCIATION, type DI, document ASSOCIATION_SAVING | ASSOCIATION_PAYMENT | ASSOCIATION_LOT)`.
- A void calls `refuseVoidByAuthor`, then `Postings.voidFor`.

**Permissions:** `association_entry.read`, `.post`, `.void`; `association_report.read`.

**Errors:**
- `ASO_ALREADY_POSTED` (409)
- `ASO_NOT_POSTED` (409)
- `ASO_POSTING_PARTS_MISMATCH` (422)

**Output:** **corrected 2026-12-19 (the coordinator, ADR-0024): the server renders no PDF.** Every "PDF" of S4 and S5 (the contract, the pagaré with its plan annex, the request, the disbursement order, the member's statement, the Board report) is the browser's print of a print view ("Imprimir / PDF"); the server answers the document's data (and the statement's self-contained HTML copy, UC-ASO-084, which is data too), in Spanish (flagged in the use cases). Where a use case above says "PDF" or `format=pdf`, read it so; each use case is rewritten that way when its slice is built.

**Screens:**
- "Integración contable": the queue, and the prepare form with its account pickers;
- "Estado de cuenta";
- "Consulta móvil del socio" (a 430 px layout, ASOC338 L43514);
- "Junta Directiva": V338's Board report, not `reporting`'s board;
- the HR summary, inside "Descuentos para RR. HH.".

**Budgets and bank accounts as data:** S1's seeds already make the posting accounts under 41, 42, 43, 44, 511, 512, 513 and 52 budgetable and load the bank accounts. S6 adds, through `reporting`'s existing UC-REP flows:
- one 2026 budget version on those families, written by `contador3@` and approved by `junta3@`;
- one treasury movement per bank account.

### Stages
Waits for S2 and S5, and for S4 (the disbursement's lines on the statement).

1. UC-ASO-080..082 and the close check. Tests:
   - TC-ASO-081-*: each kind's lines; an override; a lot's parts;
   - TC-ASO-082-*: the author barred.

   Advisor before the merge (posting, void).
2. UC-ASO-083..087. Tests:
   - TC-ASO-083-*: the as-at date;
   - TC-ASO-085-*;
   - the log's append-only guard, broken as the owner role.
3. Web.

**Specs:**
- new: `aso.ledger.spec.ts`, `aso.statement.spec.ts`, `aso.board.spec.ts`;
- touched: `periods.spec.ts` (a new close check).

**Demo:** `scripts/demo-data.py` posts the story's savings and the applied lot, and leaves one record in the queue.

### Touches the serial core and other tracks
- **Posting:** the registration's journal lists.
- **The period close:** one check.
- **`reporting`:** the association's budget rows use `result_section` (S1).

### Conflicts
None.

### Reversed answers
None.

### Taken provisionally
- One DI per movement, as V338 does.
- The close check is `BLOCKING`.
- The defaults are pre-filled, and the poster may change them.
- The Junta's report is the association's own, not `reporting`'s board.
- The statement's texts are V338's.

### What the user decides
None.

### V338 parity notes
"Casos de referencia" (L41429; two real members' statements) is left out, so the association's menu has 13 entries, not 14. Its intent, worked examples, is covered by synthetic fixtures in the tests.

---

## ADR-0017 amendments 25, 26 and 27 (numbered by RECONCILE.md; 23 is T-PRL-RUN's, 24 T-PRL-HR's)

**Amendment 25. `ASOC_CREDIT` allows {1}.**
- **Submission:** the analyst who records a favourable analysis submits (UC-ASO-044), and `recordEdit` notes the request's creator.
- **Decision:** a holder of `association_credit.approve` approves or rejects straight after. Above the limit in force at the decision, the decider also needs `association_credit.approve_unlimited` (the module's check, BR-ASO-016).
- **No withdrawal:** a rejected request is final; a new request is a new loan.
- **Guard:** `association_loan_guard` ties `EN_APROBACION` to the `OPEN` round, and `APROBADO` and `RECHAZADO` to its closed states.
- **Plan:** `AssociationCreditApprovalPlans`.
- **"Por atender":** `ASOC_CREDIT_APPROVAL`.

**Amendment 26. `ASOC_RELEASE` allows {2}.**
- **Submission:** whoever confirms the signed pagaré submits (UC-ASO-049), and `recordEdit` notes the request's creator, its analyst and the credit's approver.
- **Signatures:** the first seat signature is the `VALIDATE` step, the second the `APPROVE` step.
  - The engine bars the same person twice (BR-APR-002: the `VALIDATE` user never takes `APPROVE`) and every noted editor; holding several seat codes never lets one person sign twice.
  - That the seats differ is the module's check (BR-ASO-020).
  - Either signer may reject.
- **Not in the withdrawn list.**
- **Guard:** `EN_LIBERACION` ↔ `OPEN`, `AUTORIZADO` ↔ `APPROVED`.
- **Plan:** `AssociationReleaseApprovalPlans`.
- **"Por atender":** `ASOC_RELEASE_SIGNATURE`.

**Amendment 27. `ASOC_LOT_CANCEL` allows {1}.**
- **Steps:** the requester submits (UC-ASO-067); another holder of `association_lot.approve` approves or rejects (BR-APR-002).
- **A rejection** leaves the lot as it was. A lot has at most one open cancellation round.
- **Guard:** `ANULADO` needs its `APPROVED` round.
- **Plan:** `AssociationLotCancelApprovalPlans`.
- **"Por atender":** `ASOC_LOT_CANCEL_APPROVAL`.

**Where they are kept:**
- The single registration migration (slice PRL-0) adds the three types to `approval_round_subject_type_ck`, `approval_round_step_count_ck` and `approval_subject_steps()`.
- T-ASOC's own migrations add the guards.
- `approval.api.SubjectType` mirrors the types.

**Instalment exceptions** are not a subject: the module checks their decider (BR-ASO-028), as payroll does for staff documents.

## Registration needs (for the orchestrator's migration)

| List | Addition |
|---|---|
| `journal_entry_origin_check` | `ASSOCIATION` |
| `journal_entry_origin_type_ck` | `ASSOCIATION` with `DI` and `EG` |
| `journal_entry_document_ck` | `ASSOCIATION_DISBURSEMENT` (EG, `MAIN`); `ASSOCIATION_SAVING`, `ASSOCIATION_PAYMENT`, `ASSOCIATION_LOT` (DI, `MAIN`) |
| `bank_reference_document_kind_ck` | `ASSOCIATION_DISBURSEMENT` with `CHEQUE`, `ACH` and `ELECTRONICO` |
| the approval lists | the three subjects |

No change to `system_account_role_ck`: the association's accounts are module-owned defaults (ADR-0030).

## Menu entries
T-UI's contract (`docs/decisions/lists/v338/T-UI.md`, U1 "Treasury and ASOC" and §6): the rail group `associates` ("Atención al asociado", the 17th, after `payroll`; ASOC338 L42717) is added by T-UI with no entries; the entries below declare `MenuEntry.group: 'associates'` in the area's menu file, in this order, and the group shows only to holders of an association code. The disbursement entry is `loan-disbursements`, `group: 'treasury'`, which T-UI's follow-up lists after `bank-accounts`. **The group has 13 entries, not T-UI's 14:** "Casos de referencia" is out (S6 parity notes).

| Id | Label | Group | Slice | Permission (`anyOf`) |
|---|---|---|---|---|
| `asoc-members` | Maestro de socios | `associates` | S1 | `association_member.read` |
| `asoc-simulator` | Simulador de préstamos | `associates` | S3 | `association_member.read` |
| `asoc-loans` | Solicitudes y cobros | `associates` | S4 | `association_loan.read` |
| `asoc-approvals` | Autorizaciones de crédito | `associates` | S4 | `association_credit.approve`, the three `association_release.sign_*`, `association_exception.approve` |
| `asoc-statement` | Estado de cuenta | `associates` | S6 | `association_member.read` |
| `asoc-payroll-savings` | Ahorro por planilla | `associates` | S2 | `association_saving.create` (`association_member.read`) |
| `asoc-deposits` | Otros aportes y retiros | `associates` | S2 | `association_saving.create` |
| `asoc-hr-lots` | Descuentos para RR. HH. | `associates` | S5 | `association_lot.read` |
| `asoc-rates` | Tabla de tasas | `associates` | S1 | `association_member.read` |
| `asoc-matrix` | Matriz de autorización | `associates` | S1 | `association_member.read` |
| `asoc-board` | Junta Directiva | `associates` | S6 | `association_report.read` |
| `asoc-ledger` | Integración contable | `associates` | S6 | `association_entry.read` |
| `asoc-mobile` | Consulta móvil del socio | `associates` | S6 | `association_member.read` |
| `loan-disbursements` | Desembolso de préstamos | `treasury` (after `bank-accounts`) | S4 | `association_disbursement.read` |

## Slice order
- **S1** comes first. Its stage 1 is ledger core: the fourth serial merge (after PRL-0, T-TRE's stage 1 and T-FIN's F3), alone, after the ASTRA golden is committed on main. Its stage 3 adds the module row to `backend/CLAUDE.md` after T-TRE's stage 1 edited the same table.
- **S2 and S3** run in parallel, after S1's stage 3.
- **S4** follows S3 and the registration migration; its stage 3 (EG and void) is a serial merge after T-PRL-RUN's RUN-1.
- **S5** follows S3. Its backend runs in parallel with S4, and it merges after S4, when green (not a serial slot: it posts nothing).
- **S6** follows S2, S4 and S5, and is a serial merge (DI posting, the close check). Its statement and report reads can start after S2.
- Migration stamps: each slice re-stamps at its final rebase (RECONCILE.md, "Migration stamps").

The release 0.338.0 waits for S6 (V338:Q4).

## Ids
**UC-ASO:**
- taken: 001..014, 020..026, 030..032, 040..056, 060..073 and 080..087;
- free: 015..019, 027..029, 033..039, 057..059, 074..079 and 088..120.

**BR-ASO:** 001..034 taken; 035..060 free.

| Slice | BR-ASO |
|---|---|
| S1 | 001..006, 010, 016, 033 |
| S2 | 007..009 |
| S3 | 011..014 |
| S4 | 015, 017..021 |
| S5 | 022..028 |
| S6 | 029..032, 034 |

**TC-COA-005:** 25..28 (19..24 are T-FIN's).

**Revised:**
- BR-COA-001, 005 and 006 (006 on top of T-FIN's F3), BR-FIN-004 and BR-REP-020;
- UC-COA-001, 002, 003 and 005;
- UC-REP-004;
- UC-PER's close checks.

**Unused:**
- UC-COA-012..013;
- UC-TRE-051..055, BR-TRE-031..033 and UC-PAY-081..085: the disbursement is an `association` document;
- conflicts #56..#59.

**Amendments:**
- ADR-0019: amendment 4 (the content hash, `read`, XLSX; its last is amendment 3).
- ADR-0017: amendments 25, 26, 27.

**Open conflicts:** #55 taken (BR-NUM-002); #56..#59 unused.

## Build log (provisional)

One line per small call the list did not settle (date, slice, the call, why). A conflict with a Confirmed rule would be an Open conflict instead.

- 2026-12-19, S1 stage 1: reporting classifiers read the per-account family and section through a transaction-scoped registry (`ChartClassification`) rather than threading `AccountInfo.resultSection` through every query, so ASTRA's SQL stays byte-identical.
- 2026-12-19, S1 stage 1: `JournalService` and `YearClose` read `a.family` (the new `COALESCE(chart_family, first-digit rule)` column); equal to the old rule for V41. The golden does not cover these two paths.
- 2026-12-19, S1 stage 1: an extra check `account_chart_family_result_ck` (a per-account family only on codes 4, 5 and 6, result families only) and the `chart_family` check restricted to INCOME, COST and EXPENSE, from the db-reviewer's findings.
- 2026-12-19, S1 stage 1: the role field of an account is required in the `OWN` scheme and unknown in `V41`; the `LedgerSeed.ownChart` fixture builds a small own chart for tests; `AccountDatabaseTest` TC-COA-005-15 now asserts "posts at level 6 only" for V41.
- 2026-12-19, S1 stage 1: the new test cases took the -30 series (TC-FIN-004-30/31, TC-REP-002-30, TC-REP-018-30, TC-REP-007-30) because -10 ids already existed; their rows were added to the use cases.
- 2026-12-19, S1 stage 2: 40 generic-name overrides (people, companies and banks of the payload), 39 applied to differing names, and `51213` repairs a garbled accent; the script reads no balance, no entity name and no source file name.
- 2026-12-19, S1 stage 3: `aso_core` stamped `V20261219045000` provisionally; it is re-stamped at the final rebase.
- 2026-12-19, S1 stage 3: member numbers are the highest + 1 under an advisory lock per company, with no year (Open conflict #55 against BR-NUM-002; the exception is the orchestrator's).
- 2026-12-19, S1 stage 3: an instruction is not unique per month; an equal month is allowed and a month before the last is refused (BR-ASO-005); the latest by month then insertion order is the current one.
- 2026-12-19, S1 stage 3: two extra codes, `ASO_BANK_MISSING` and `ASO_BANK_ALREADY_VERIFIED`, for UC-ASO-008; the verifier is `ASO_GERENCIA` and `ADMIN` (provisional).
- 2026-12-19, S1 stage 3: the five seat codes and the two credit codes are registered, held by the profiles and listed in the matrix now (their endpoints come in S3 and S4).
- 2026-12-19, S1 stage 3: the settings row's `version` is the `If-Match` of the account defaults, the limit and the matrix.
- 2026-12-19, S1 stage 3: the member card omits the savings and loan totals until S2 and later; "per year" of the savings yield is not enforced (no savings yet).
- 2026-12-19, S1 stage 3: seed 200 went in stage 3 (it needs the stage 3 tables), with two default accounts only (`EMPLOYER_CONTRIBUTION` 312, `INTEREST_INCOME` 42102); the other seven stay unset for the accountant. The seeds ran clean against a scratch PostgreSQL 18 with every migration (ON_ERROR_STOP), twice.
- 2026-12-19, S1 stage 3 (coordinator's security review): a bank account number is masked as `****` plus at most its last four characters and never any of its first four (a short number shows fewer); no shared helper existed (treasury's, partners' and purchasing's masks keep the last four whatever the length), so the rule is the module's own; the account number's minimum length is raised from 3 to 6 characters in the API and in `association_member_bank_number_ck`.
- 2026-12-19, S1 review: `AssociationSettingsService` reads accounts through `ledger.api.Accounts` and the seat officers through `auth.api.UserGrants`; no new api was needed. `build.gradle.kts` gained the `auth` (base) and `ledger` edges, so the module row in `backend/CLAUDE.md` is unchanged.
- 2026-12-19, S1 review: the db-reviewer's four warnings are fixed in `aso_core` (the member guard reads the day from `NEW.updated_at`; the instruction table has an identity `seq` ordering ties; the instruction and rate guards lock the member and the settings row `FOR NO KEY UPDATE`).
- 2026-12-19, S1 review: TC-COA-005-29 and 30 (`OwnChartMigrationTest`) prove that `account.family` of the whole V41 catalogue is unchanged by the stage 1 migration and that `bba_app` holds no UPDATE on `code`, `role`, `origin`, `parent_id`, `chart_family`, `result_section`, `family` or `level`.
- 2026-12-19, S1 review: conflict #55 (BR-NUM-002 against BR-ASO-003) has its row in `backend/rules/README.md`; the `association.member:<tenant>` advisory lock is listed in `backend/CLAUDE.md`.
- 2026-12-19, S1 review: `ChartClassification` reads through the transaction's connection holder (a static pool reader read another Spring context's pool in a full run); UC-COA-005's own-chart flow is A5 because F3 took A3.
- 2026-12-19, S1 review: the authorisation matrix's answer is `AuthorisationMatrixResponse` (it shared the schema name `MatrixResponse` with partners', so the snapshot held the wrong one).
- 2026-12-19, S1 stage 4: the area's paths are `/asociacion/socios`, `/asociacion/socios/:id`, `/asociacion/tasas` and `/asociacion/matriz`; the three menu entries (`asoc-members`, `asoc-rates`, `asoc-matrix`) sit in `associates` through `MenuEntry.group` and need `association_member.read`. They are NOT in the `built` list of TC-AUTH-001-01: the first company's ADMIN holds no `association_*` code (`backend/PERMISSIONS.md`), so its menu never shows them.
- 2026-12-19, S1 stage 4: the rates table, the matrix and their e2e specs (TC-ASO-011-03, 012-04, 013-03, 014-03) share `aso.rates.spec.ts`; the members' go in `aso.members.spec.ts`. Rates are typed as a percent with two decimals and sent as basis points, with integer arithmetic only. The icon for the rates entry is `payments` (an icon not in the font subset would need a download).
- 2026-12-19, S1 stage 4: the audit area's labels for the association's eight actions and four record kinds were added to `describe.ts` and the audit `es.json` (web/CLAUDE.md, "Rules for every slice").
- 2026-12-19, S1 stage 4: TC-COA-005-24 failed intermittently (alone with `--repeat-each=15`, and after the members specs) because the second click on a `bba-select` within the 100 ms fade-out of its first panel landed on that panel's transparent backdrop, which Angular Material keeps until the animation ends, and did nothing; a click that did reach the trigger would also have reopened a panel still carrying `mat-select-panel-exit` (invisible). `bba-select` now lets clicks through the backdrop of a closed select and clears the exit class when it opens again (`select.ts`, `select.spec.ts`); the e2e spec is unchanged.
- 2026-12-19, S2 stage 1: a payroll record's body gives `date`, and its month is that date's `YYYY-MM`; the reference (1 to 60) is required for every kind. A movement's amounts are magnitudes (at least one above 0) stored negative for a `RETIRO`; a future date answers `VALIDATION_FAILED` with the field error `date` `OUT_OF_RANGE`, and a date before the affiliation `ASO_MEMBER_DATES_INVALID` with the new `rule` value `SAVING_BEFORE_AFFILIATION`.
- 2026-12-19, S2 stage 1: no generic "already void" code exists, so an already void record also answers `ASO_SAVING_POSTED` with `params.reason` `VOIDED` (a posted one `POSTED`); `ASO_SAVING_DIFFERENCE_REASON` carries `params.differences` (ORDINARY, EMPLOYER, EXTRAORDINARY_OVER_CAP, SALARY, EXTRAORDINARY); `ASO_RATE_UNDEFINED` (422, `params.year`) is new.
- 2026-12-19, S2 stage 1: savings numbering `AH-NNNNNN` is max plus one, never reused, with no year (extends open conflict #55 against BR-NUM-002); the instruction in force for a month is the one with the greatest `effective_month` at or before it (highest `seq`), one shared lookup for UC-ASO-020 and UC-ASO-024.
- 2026-12-19, S2 stage 1: the yield simulation of the current year counts to today (accrual) with the divisor still the year's days; an agreement wins over a sent scenario rate; the rate is read at 31 December (or today); nothing is stored; the answer field is `yieldAmount` (`yield` is a keyword). `own` is ordinary plus extraordinary and `total` is own plus employer.
- 2026-12-19, S2 stage 1: the ledger is unpaged with a fixed order and refuses any query parameter; the UC-ASO-026 list has a `totals` block and its month filter is optional; Idempotency-Key is required on the two create POSTs only.
- 2026-12-19, S2 stage 1: the CSV export of UC-ASO-024 is audited as `association_instruction.export` and has no `produces=text/csv`, so its error answers stay JSON; the Banguat-style rows of the file are the S1 instruction fields only.
- 2026-12-19, S2 stage 1: the void's author check is repeated in the database guard (`voided_by` equals `updated_by` and differs from `created_by`); the balance check of BR-ASO-008 is application-only, under the member's lock (a CHECK cannot read other rows); BR-APR-007's Enforced-by (a Draft rule) names UC-ASO-025 E7.
- 2026-12-19, S2 stage 1: the migration keeps the stamp `V20261219048500` the brief fixed; the db-reviewer advised a stamp after `V20261219060800` (`pay_salary_advance`) and `V20261219050000` (`prl_run_lots_v338`) of other tracks, which the coordinator decides at merge time. Seed 200 gains 8 invented records (AH-000001..8, Sept and Oct 2026) and seed 025 the two new codes on ADMIN, ASO_OPERACIONES and ASO_GERENCIA.
- 2026-12-19, S3: UC-ASO-031 is narrowed to the simulation export; the loan plan's export (association_loan.read) is a new use case written with S4.
- 2026-12-19, S3 stage 2 (part A): the simulator's body fields a product, method or policy does not take (`termMonths`, `fee` or `customInstalments` on a single payment; `maturity` or `dayBase` on an instalment product; `fee` with a level method; `freeRateBps` without `LIBRE`) answer `VALIDATION_FAILED` with the field error `UNKNOWN_FIELD`; a missing required one `REQUIRED`; a method the product lacks `NOT_ALLOWED_VALUE`. A `vehicleNote` sent with another policy is ignored. A request with no body is `MALFORMED_REQUEST` (400), as everywhere in the platform, not `VALIDATION_FAILED`.
- 2026-12-19, S3 stage 2 (part A): `termMonths` is read as 0 to 1000 so that a term outside the product's range (0, 12 or 61 months) answers `ASO_TERM_OUT_OF_RANGE` (422, TC-ASO-030-13) and not `VALIDATION_FAILED`; an override's `number` is bounded by 1 to the term less one once the term is in range, and each number may appear once (`NOT_UNIQUE`). The disbursement year outside 2000 to 2100 is `OUT_OF_RANGE` on `disbursedOn`.
- 2026-12-19, S3 stage 2 (part A): the products are `{items: [...]}` (the module's object-wrapper style, not a bare array); `seasonMonths` is ascending (`[1,2,3,4,5,6,12]` for `BONO14`); `LoanProduct` is the one code table, read by the simulator and the products endpoint. The default maturity is the first 14 July (or 15 December) after the disbursement date. The band `VEHICULO` is `band` of a vehicle loan; `rateSource` is `AGREEMENT` for `TARIFARIO` and `VEHICULO`.
- 2026-12-19, S3 stage 2 (part A): `ASO_RATE_NOT_FORMALISABLE` joins `AsoErrorCode` now (the registry test refuses a row with no enum value); nothing raises it before S4's quote save. The engine's refusal `number` is renamed `instalment` on the wire; `ASO_AMOUNT_BELOW_TERM` carries `amount` and `instalments` (the term).
- 2026-12-19, S3 stage 2b: the XLSX writer moved from sales into platform.api.xlsx as a pure move (same bytes, proved by XlsxWriterTest's SHA-256 recorded from the old code before the move, and StoreCreditWorkbookApiTest, StoreCreditLedgerApiTest, StoreCreditHoldsLedgerApiTest run unchanged).
- 2026-12-19, S2 stage 2: the paths are `/asociacion/ahorro` ("Ahorro por planilla": the month's list with `?mes=&tipo=&orden=&pagina=`, the record dialog, HR's CSV and the void) and `/asociacion/movimientos` ("Otros aportes y retiros", a page, not a dialog); both menu entries (`asoc-savings`, `asoc-movements`) and routes need `association_member.read`, and the movements page and the page's buttons show a "forbidden" or hidden state to a user without `association_saving.create` (the server decides). The month is typed `AAAA-MM` with previous and next buttons and never goes past the current month.
- 2026-12-19, S2 stage 2: the member's card and the two screens link by `?socio=<id>`: the movements page preselects the member, the payroll page opens its record dialog for that member once and cleans the address. The dialog's member choice is a server-filtered type-ahead over `ACTIVO` members (`bba-member-picker`).
- 2026-12-19, S2 stage 2: the record dialog reads the member's instruction history (UC-ASO-010) and takes the one in force for the month (the first, newest month first, whatever its state); an enabled one proposes its salary, ordinary and extraordinary amounts and the employer's 300 bps of the salary half-up; with none enabled it proposes 300 bps of the typed salary for the ordinary and employer amounts (until edited). The differences are mirrored in the browser (`expectedDifferences`) so the reason is asked before saving; the server's `ASO_SAVING_DIFFERENCE_REASON` (`params.differences`) still shows the same banner when this mirror missed one, and `ASO_EMPLOYER_OVER_LIMIT` shows the maximum in quetzales.
- 2026-12-19, S2 stage 2: "Anular" shows to who holds `association_saving.void` on the month's list and on the member's ledger; it is off, with its reason in words (no tooltip component exists), for the record's author (`createdBy` is the session's user) and for a posted record, and absent on a void one. The void goes through the shared confirmation with a written reason (`ConfirmDialogService`); a stale version shows its refusal in the dialog and the list or the card reloads when it closes.
- 2026-12-19, S2 stage 2: the member's ledger on the card shows the latest ten records first with the own savings (ordinary + extraordinary) after each, "Mostrar todos" for the rest; the month's totals block adds a "Total del mes" tile that is the sum of the three API totals.
- 2026-12-19, S2 stage 2: the six error codes of S2 are in `core`'s `es.json` as generic texts without amounts; the screens show their own texts with the amounts and dates formatted (`association.savings.errors.*`). The i18n check still fails for seven codes of S3's designed endpoints (`ASO_AMOUNT_BELOW_TERM`, `ASO_INSTALMENT_BELOW_INTEREST`, `ASO_PLAN_SETTLES_EARLY`, `ASO_RATE_NOT_FORMALISABLE`, `ASO_SEASON_INVALID`, `ASO_TERM_OUT_OF_RANGE`, `ASO_VEHICLE_NOTE_REQUIRED`): their texts belong to S3 stage 3.
- 2026-12-19, S2 stage 2: the e2e specs use a past month at random (`freshMonth`, 2021-2025) and fresh members per test, assert only their own rows and what the API answers for the month, and read the savings yield simulation with a scenario rate because the savings-yield band has no agreement in the seeds.
- 2026-12-19, S3: no PDF is rendered on the server (provisional, the coordinator's call following ADR-0024, "Imprimir / PDF"): UC-ASO-031 keeps `format=xlsx` on the server and its PDF is the simulation page's print view (TC-ASO-031-02 an e2e that opens it, `window.print` stubbed); ADR-0030 and this list's S3, S4 and S5 wording are corrected with a dated note; S4 and S5's printed documents follow the same rule. No PDF writer, no new dependency.
- 2026-12-19, S3 stage 2c: the XLSX reader is new Kotlin code, a port of @bba/ui's readXlsx contract (legacy XLS, non-ZIP, ZIP64, encryption, other ZIP methods, a document type or entity refused; 32 MiB file, 64 MiB inflated, 10 000 rows, 200 columns, 500 000 cells, each past-limit refused where the browser stops reading; formulas and error cells refused by default as BR-ASO-025 wants), tested on the same cases as xlsx.spec.ts; its use is S5's.
- 2026-12-19, S3 stage 2c: the export's `format` is read from the query string by hand: only a single `format=xlsx` is accepted (missing, `pdf`, `csv`, empty, `XLSX`, repeated, and any other query parameter answer `QUERY_PARAM_INVALID` with `params.param`), and it is checked before the body; the body is UC-ASO-030's, read by the same `read(body)` and computed again by `AssociationLoanSimulationService`, so the sheet cannot differ from the simulation. The sheet is `SIMULACION`: title, summary rows (Producto, Monto, Tasa as `14.50 %` text by integer arithmetic, Método, Política, Fecha de desembolso, and Plazo or Vencimiento plus Base de días for a single payment, and `Tasa libre: solo para simular` when the rate is free), the table (money as `money` cells, dates `dd/mm/yyyy` as text) and a totals row; the file is `simulacion-prestamo-YYYYMMDD.xlsx` with the association's business date. Method labels in the sheet: Cuota anticipada, Cuota vencida, Capital uniforme, Plan variable, Pago único.
- 2026-12-19, S3 stage 2c: the index rows of UC-ASO-031 in `UseCase-ASO.md` (the table and the link list) still read "as PDF or XLSX"; only its status row was changed here.
- 2026-12-19, S3 stage 2c: the XLSX reader streams its parts with StAX and caps rows, columns, cells and elements while reading (security review of the reader: a document within the inflated budget could still cost its whole DOM).
- 2026-12-19, S3 stage 3: the simulator is `/asociacion/simulador` (menu `asoc-simulator`, icon `request_quote`, `association_member.read`); the print view is the page's own print layout (`bba-print-header` with the new `label` "Imprimir / PDF" and `printTitle` "Simulación de préstamo", a `.print-only` block with the facts, a static table and the totals; the editable plan is `.no-print`), never a separate route or window (ADR-0024).
- 2026-12-19, S3 stage 3: "Descargar XLSX" sends the body of the plan on screen (the last request answered, with its overrides, not what the form holds now) through a new `FileDownload.post` in `core`; a form changed after "Simular" shows "Los datos cambiaron: pulse «Simular»", and changing the method recomputes a plan already on screen (TC-ASO-030-19) and drops the instalments the user changed.
- 2026-12-19, S3 stage 3: an instalment cell is committed on leaving it or on Enter; emptying it returns to the calculated instalment; a refused change (`ASO_INSTALMENT_BELOW_INTEREST`, `ASO_PLAN_SETTLES_EARLY`) leaves the plan and puts the previous figure back. The rate hint reads `GET /rates?date=` at the disbursement date and picks the band from the amount (BR-ASO-011's edges, mirrored in `loan-rules.ts`); the server still decides.
- 2026-12-19, S3 stage 3: the glossary is the brief's nine terms (V338's "¿Qué significan estos términos?"), not the six of TC-ASO-030-20's wording (anticipada, vencida, capital uniforme, plan variable, único, base de días); the e2e checks the nine. The generated client types `dayBase` as the texts "360" | "365" although the contract says int32: the web sends the integer.
- 2026-12-19, S2 review (coordinator): `association_saving.created_by` is NOT NULL and the guard's null escape is gone (the migration is not on main, so it is edited in place); seeds and tests name their actor, and S5's lot apply must name the person who applied it. The salary is on the record and in its list and detail answers under `association_member.read`, the permission that also reads the instruction's base salary (UC-ASO-010), so no further gate; it is removed from the `association_saving.create` audit event and log row (the amounts and the flag stay).
- 2026-12-19, S3 check against V338 (coordinator): V338's own `price()` (the simulator's amortisation, `ASOC338` L40831) was run on 15 synthetic cases, three for each of the five methods, and compared with `Amortisation`: every instalment's payment, interest and due date is identical (differences 0 cent, 0 dates), including the last instalment, a zero rate, a month-end start and override cases. Nothing was misread.
- 2026-12-19, S4 stage 1 (docs): the stage split. The migration `aso_loans` holds `association_loan` and `association_loan_instalment` only; its status check lists every status of the final design, but the guard of stage 1 refuses `EN_LIBERACION`, `AUTORIZADO`, `VIGENTE` and `PAGADO` outright (it fails closed) and stage 2's migration restates the function. The pagaré's number, places and issue date are stage 1's; the signed-file columns, the release round and the payee fingerprint are stage 2's; the disbursement table is stage 3's. `SC-`, `CT-` and `PG-` are three series of the company, none restarting by year, each `max()+1` under the one advisory lock `association.loan:<tenant>` taken after the loan's own lock (Open conflict #55, extended).
- 2026-12-19, S4 stage 1: UC-ASO-048 answers JSON, never a PDF (provisional, the coordinator's ruling following ADR-0024): the document's data, the parties by name as the books hold them, the plan, the numbers, the places, the date and `termsHash` (the lowercase hexadecimal SHA-256 of the canonical approved terms: compact JSON, keys in alphabetical order, the free texts and numbers left out) for the browser's print view "Imprimir / PDF"; the wording is the web's, marked "Modelo de prueba · pendiente de revisión legal". BR-ASO-018's refusal of a document that does not match the approved terms is met by construction: the print view renders only the answer, and a document is refused `ASO_LOAN_STATUS_INVALID` before its status (the request from `EN_APROBACION`, the contract from `APROBADO`, the pagaré only once issued).
- 2026-12-19, S4 stage 1: `association_loan.analyze` is held by `ASO_GERENCIA` and `ADMIN` (provisional): it decides which demo users run the whole flow (operaciones3 creates, gerencia3 analyses, junta3 approves; an `ADMIN` holds every code and is barred like anyone). `ASO_GERENCIA` also holds `association_credit.approve`, so its analyst is always barred from the decision on the same loan and a second holder decides.
- 2026-12-19, S4 stage 1: a holder of `association_credit.approve_unlimited` may decide any amount, below the limit too (provisional; BR-ASO-017, which widens BR-ASO-016's text without editing it). UC-ASO-045 and UC-ASO-046 are open to a holder of either code (`@AuthenticatedOnly`, the service decides) and answer `AUTH_FORBIDDEN` with `params.permission` of the route.
- 2026-12-19, S4 stage 1: issuing a pagaré twice is the new code `ASO_PROMISSORY_ALREADY_ISSUED` (409, `params.number`); UC-ASO-047 takes `issuePlace` and `paymentPlace` of 1 to 100 characters each (the build's choice).
- 2026-12-19, S4 stage 1: UC-ASO-057 (new id) exports a loan's plan as XLSX with UC-ASO-031's layout and writer (`GET /api/v1/association/loans/{id}/plan?format=xlsx`, `association_loan.read`, audited as `association_loan.export`); UC-ASO-058 (new id) is the quote's discard, split from UC-ASO-041 because a use case has one endpoint in `scripts/contract-check.py` (the T-ASOC list's UC-ASO-041 covered both).
- 2026-12-19, S4 stage 1: a quote over a band with no rate answers `ASO_RATE_NOT_FORMALISABLE` with `params.reason` `BAND_UNDEFINED` (and `params.band`), and policy `LIBRE` with `FREE_RATE`, as BR-ASO-012 already says ("cannot be formalised"); the shared simulation service's `ASO_RATE_UNDEFINED` is mapped at the quote's save. The registry row of `ASO_RATE_NOT_FORMALISABLE` is corrected.
- 2026-12-19, S4 stage 1: at the reception (UC-ASO-044) a `DESFAVORABLE` analysis is held only to the status and the reference's uniqueness: the date, season, rate and member checks apply to a `FAVORABLE` one (a refused request is not held to terms it will never use). The reference's uniqueness is checked after those, and the unique index is the backstop. The request's creator may be its analyst (the engine then bars two people).
- 2026-12-19, S4 stage 1: the member's identity hash covers their name and employer code (the association's member has no national identification field); the approval's date field is `disbursementDate` as briefed and every answer calls the same date `disbursedOn`; UC-ASO-055 is offset-paged in the service over `Approvals.open`'s whole list (tens of rounds), default oldest opened first.
- 2026-12-19, S4 stage 1: the code stage owes the `AsoErrorCode` enum values of the seven new codes (the registry test refuses a row with no enum value), `SubjectType.ASOC_CREDIT`, `AssociationCreditApprovalPlans`, the permission constants `association_loan.read`, `.create`, `.analyze` and the seed lines of `025_demo_asoc_profiles.sql` (every association profile gets `association_loan.read`, `CONTADOR` and `AUDITOR` too), and the `association.loan:<tenant>` advisory lock in `backend/CLAUDE.md`'s list. `Enforced by` of BR-APR-002 (Confirmed) and of BR-ASO-016, BR-ASO-003, BR-ASO-010..014 gained the new use cases; their statements are untouched.
- 2026-12-19, S4 stage 1: the migration is stamped `V20261219060000__aso_loans` (the coordinator: RUN-1's `V20261219050000` is on main and Flyway has no outOfOrder; stage 2 takes 060100, stage 3 060200). The quote's authors (its creator and every person who changed it, kept in the loan's `authors` column by its guard: the log was rejected as the proof by the second db-reviewer pass, since nothing ties an update to a log row) are all noted on the credit round as editors, so none of them decides it (security review of the S4 commit); the database's guard requires one EDIT step per such author.
- 2026-12-19, S4 stage 1: TC-ASO-044-06's season half is reachable only with an owner-written loan (a stored date's season does not change and the date check runs first); the TC row says so. TC-ASO-045-03 uses Q500.00. A rejection's reason is stored on the round's step and on the loan row (`association_loan_rejected_ck`), in neither the audit nor the log.
- 2026-12-19, S4: analyst != creator/authors (coordinator ruling, BR-APR-007); `association_loan.analyze` on ASO_OPERACIONES with a second seeded operations user analista3 (V338 gives the dictamen to the Operaciones seat, ASOC338 L42469).
- 2026-12-19, S4 stage 2: UC-ASO-049's two calls are two endpoints and the contract check allows one per use case, so UC-ASO-049 is the confirm and the ask is the new UC-ASO-059 (the next free id: 052..056 are S3 and S5's, 060..073 and 080..087 are reserved). UC-ASO-050 and 051 are the release's signature and rejection; UC-ASO-043 and 055 are revised (TC-ASO-043-06, 07, TC-ASO-055-07..10, the kind filter now accepts `RELEASE`, so TC-ASO-055-05 uses `EXCEPTION` as its invalid value). Their api TCs need tests with the code stage, since both use cases are "Backend implemented".
- 2026-12-19, S4 stage 2: the coordinator ruled that the platform has no content hash, so the service downloads the attached object through its presigned link and computes the SHA-256 itself (UC-ASO-049, and again before each signature, UC-ASO-050); this overrides ADR-0030's and this list's `hashContent` / `content_sha256` / `FileStorage.read` (ADR-0030, amendment 4), which are left as written. The database only checks the hash's shape.
- 2026-12-19, S4 stage 2: UC-ASO-050's body gains an optional `actReference` (1-100 characters, stored in `association_release_signature.act_reference`, in neither the audit event nor the log); the brief named only `seat`. A seat's signature as `PRESIDENCIA`, `VICEPRESIDENCIA` or `TESORERIA` is kept in that table; the engine's steps carry no seat.
- 2026-12-19, S4 stage 2: the first signature writes the signature row and the engine's `VALIDATE` step and leaves the loan row (and its version) unchanged, so the second signer's `If-Match` stays valid; the second writes the signature row first (the guard needs the round `OPEN`), then `APPROVE`, then updates the loan to `AUTORIZADO`; `released_at` is the second signature's `signed_at`, one clock reading that is also the loan's `updated_at`.
- 2026-12-19, S4 stage 2: the confirm checks `ASO_PROMISSORY_ALREADY_FILED` before the status (a filed loan is `EN_LIBERACION` or later); `ASO_SIGNING_DATE_INVALID` carries `params.reason` `BEFORE_ISSUE`, `AFTER_DISBURSEMENT` or `FUTURE`; `ASO_CONTRACT_REFERENCE_DUPLICATE` carries `REQUEST` or `LOAN`, compared exactly.
- 2026-12-19, S4 stage 2: a loan rejected at the release frees its pagaré's hash (the unique index covers live loans) but keeps its contract's signed reference taken (that index is not limited by status) and its signed pagaré (it is filed once, V338's re-signing path is not ported).
- 2026-12-19, S4 stage 2: the database also bars as signers the quote's authors, the analyst, the approver and the filer (defence in depth behind the engine's editors), and the signature table has no standard columns (`signer` and `signed_at` serve). `association_log` is made append-only (update, delete and truncate refused for every role), the migration's one change to a stage-1 table.
- 2026-12-19, S4 stage 2: the code stage owes the `AsoErrorCode` values of the seven new codes (`ASO_CONTRACT_REFERENCE_DUPLICATE`, `ASO_PROMISSORY_ALREADY_FILED`, `ASO_PROMISSORY_DUPLICATE`, `ASO_PROMISSORY_HASH_MISMATCH`, `ASO_SEAT_ALREADY_SIGNED`, `ASO_SEAT_AMBIGUOUS`, `ASO_SIGNING_DATE_INVALID`), `SubjectType.ASOC_RELEASE` and `AssociationReleaseApprovalPlans`, the claim of `association_release_signature` in `AssociationExportPart`, the `PR-` and `SD-` series in `LoanNumbers` (the same advisory lock), the permission constants for the seat codes, the sign and reject endpoints with their audit events, and the new fields of UC-ASO-043 and 055. The lock order is the credit's (`backend/CLAUDE.md`): the loan, the member `FOR SHARE`, the engine's round and step, then, for the second signature only, the advisory lock `association.loan:<tenant>` (`PR-`, `SD-`) and the loan's update; the code stage adds this flow's line to `backend/CLAUDE.md`.
- 2026-12-19, S4 stage 2: the db-reviewer's pass: the signature guard now takes the member `FOR SHARE` after the loan (the loan, the member, the round, as every loan writer) and the loan guard reads the pagaré's `stored_file` row `FOR SHARE`. Left open and noted: the platform lets a referenced file be released later (the file purge could then delete a filed pagaré's object; nothing in the database prevents it, a platform matter), and a signature row with no matching engine step is prevented by the service's order (row, then step, one transaction), not by the database.
- 2026-12-19, S4 stage 2: the engine does not read `PlanStep.permissions` (only `ApprovalPlans.kt` declares it and the plans screen shows it; `JdbcApprovals.kt` never reads it), so the one-code-per-step plan does not refuse a Tesorería-only or Vicepresidencia-only signer; the module's any-of check is the only seat control. Left open: the pagaré's issuer (`promissory_issued_by`) is not barred from signing, as BR-ASO-020's text names the filer and the credit's people only.
- 2026-12-19, S4 stage 2 backend: the payee fingerprint stored at the second signature is the SHA-256 of the canonical compact JSON `{accountNumber, accountType, bankCode}` of the member's bank details (as UC-ASO-050 says), not the member's identity fingerprint the brief named.
- 2026-12-19, S4 stage 2 backend: segregation is read from `Approvals.open` before the signature row is written, so a barred caller gets `APR_SEGREGATION_OF_DUTIES` and never the database guard's check violation; the engine still applies the same bars at its step.
- 2026-12-19, S4 stage 2 backend: the `ASOC_RELEASE` plan carries one permission code per step (ADR-0017 amendment 26, `sign_presidency` for the first, `sign_treasury` for the second), although the engine ignores it; the module's any-of seat check is the control.
- 2026-12-19, S4 stage 2 backend: the approvals list opens with a separate any-of-five `requireViewer`; `requireDecider` is unchanged, so a seat holder who is not a credit decider cannot decide a credit. A release item has `route` null and `mayDecide` true only when the engine does not bar the caller and a seat is still free.
- 2026-12-19, S4 stage 2 backend: `GET /loans/{id}` and the stage-2 writes answer `signedPromissory` (its link and expiry only for a holder of `association_loan.read`), `releaseRound` and `signatures`, plus `loanNumber`, `orderNumber`, `releasedAt` and the rejection's author, day and reason; a loan rejected at the release keeps its plan stored as history.
- 2026-12-19, S4 stage 2 backend: the pagaré's SHA-256 is read through a presigned GET by `PromissoryHasher` (streamed, 8 MB cap, store failure answers 503 with `Retry-After: 5`); no platform change.
- 2026-12-19, S4 stage 2 backend: a duplicate-key race at the filing is told apart by constraint name and answers without `params.folio` (no query after the aborted statement).
- 2026-12-19, S4 stage 2 backend: TC-ASO-049-06's "confirmed twice" meets the loan's `ASO_PROMISSORY_ALREADY_FILED` first (the loan is read before the file) and TC-ASO-049-07's "larger than declared" cannot be stored (the presigned PUT signs the length): the test cases test the nearest reachable cases and the rows say so.
- 2026-12-19, S4 stage 2 backend: when the signing date is beyond both bounds, `ASO_SIGNING_DATE_INVALID` names the earlier one (`FUTURE` when today is not after the planned disbursement, else `AFTER_DISBURSEMENT`).
- 2026-12-19, S4 stage 2 (security review, MEDIUM): the filed pagaré is a server-owned copy. The confirm is three steps with no enclosing transaction: attach the client's upload, stream it into a temporary file while hashing, `FileStorage.put` the file as the loan's own, then move the loan to the copy and release the upload; the client's presigned PUT (15 minutes, no If-None-Match) can no longer change what the loan names. No platform change. A refusal after the attach releases the upload and the copy, so the upload is spent (a refused filing, a duplicate hash for instance, needs a new ask); a crash between the steps leaves an attached upload no loan names, which is never served nor purged.
- 2026-12-19, S4 stage 2 (db-reviewer): the loan's file is the part `pagare-copia` (the guard requires it; the upload is `pagare`); a signature hashes the stored pagaré with no transaction and no lock (a short transaction names the file, the hash is taken, the next locks the loan and finds it at the same version and file or answers `VERSION_CONFLICT`); the read has one 30 s wall-clock limit (`bba.association.promissory-read-limit`) with a watchdog closing a stalled stream; a failed filing keeps the copy when a re-read shows the loan names it. Neither the second signature nor its guard re-checks the member's status or identity or the credit limit (the credit's approval did, BR-ASO-017).
- 2026-12-20, S4 stage 2 (coordinator rulings): the pagaré's SHA-256 is the association's own, taken from the bytes the service reads back (no platform content hash; ADR-0030 amendment 4 and the ADR-0019 "amendment 4" it cites still describe the platform design and need the owner's amendment); the filed pagaré is a server-owned copy (`FileStorage.put`, part `pagare-copia`) so the client's presigned PUT cannot swap it; `association_log` is append-only from V20261219060100; the control centre's "Por atender" line for `ASOC_CREDIT`/`ASOC_RELEASE` is built in the web stage (reporting links and pending), not in stages 1-2.
- 2026-12-19, S4 stage 2 (coordinator ruling 1): whoever issued the pagaré (`promissory_issued_by`) is noted as an EDIT step on the release round like the creator, the authors, the analyst and the approver (one per distinct person, the filer excepted), so the engine bars them from signing and rejecting; the loan guard requires that step, and the signature guard refuses them as signers.
- 2026-12-19, S4 stage 2 (coordinator ruling 2): the ASOC_RELEASE plan's steps declare no permission. `PlanStep.permissions` is all-of (its KDoc, and the plans screen joins the codes with "+"), so the three seat codes on a step would say a signer needs all three, and one code per step said a Tesorería-only holder cannot sign first; the subject's text on the plans screen now names the three seats and the module's any-of check is unchanged. The ASOC_CREDIT plan keeps `association_credit.approve`: every holder of `association_credit.approve_unlimited` holds `association_credit.approve` in the demo profiles (`ASO_JUNTA`), so it shows nothing the service does not enforce. ADR-0017 amendment 26 is amended in place.
- 2026-12-19, S4 stage 2 (coordinator ruling 3): the second signature refuses a member who is not `ACTIVO` with `ASO_MEMBER_NOT_ACTIVE` (stage 1's code, 422, `params.status`), before the signature row is written, under the member's `FOR SHARE` lock the transaction already holds; the first signature does not check. The guard of `EN_LIBERACION` to `AUTORIZADO` reads the member `FOR SHARE` already and refuses it too. The credit limit is not re-read.
- 2026-12-20, S4 stage 3 part A (profiles, provisional): `association_disbursement.create` goes to `TESORERIA` and `ADMIN`, `.read` to `TESORERIA`, `CONTADOR`, `AUDITOR` and `ADMIN`, `.void` to `CONTADOR` and `ADMIN`. No `ASO_*` profile qualifies as a treasury or accounting seat (`ASO_TESORERIA_JD` is a signer of the release, and a signer cannot record), so none is granted; the demo users are `tesoreria3` (records), `contador3` (voids), `admin3` (holds both, so the void's author check is the control), `auditor3` (reads). `TESORERIA` also holds `association_member.read`, `association_member.bank_read` and `association_loan.read`, so the treasurer sees the whole account number to make a transfer; without `bank_read` the order shows it masked.
- 2026-12-20, S4 stage 3 part A (the voided cheque): the brief said a void releases the bank reference; a voided **cheque keeps its number** (BR-PAY-016, c-82 c; the precedent of UC-PRL-029, UC-PRL-072 and `PayrollLotPaymentService.void`) and only a transfer's (`ACH`, `ELECTRONICO`) is released. Written so in UC-ASO-054 and BR-ASO-021; `association_disbursement_agrees` proves the live claim for a REGISTRADO row and does not yet prove the release of a voided transfer (the service releases it, tested in api).
- 2026-12-20, S4 stage 3 part A (the loan's standing): `association_loan` gains `balance`, `interest_due`, `arrears` and `payments_applied` as stage 3's choice (S5's payments will move them): a loan going `VIGENTE` has balance = the approved amount, interest due 0, arrears 0 and `payments_applied` 0 (a check, `association_loan_standing_ck`); the void needs `payments_applied` = 0, so the application has no privilege on that column until S5 grants its own path.
- 2026-12-20, S4 stage 3 part A (the DB's extras): the document-pattern pair is written (the entry, its two lines, the live bank-reference claim and the loan agree at commit); the disbursement's recorder is barred from being a release signer in the database too (`ASO_DISBURSER_NOT_INDEPENDENT` in the service); the partial index `association_loan_orders_ix` serves the orders; the loan's return to `AUTORIZADO` reads the latest voided disbursement's voider (db-reviewer: a stale earlier cycle's voider cannot be borrowed).
- 2026-12-20, S4 stage 3 part A (the receivable account; narrowed by the coordinator's ruling of 2026-12-20): the recorder may name another active posting account whose chart code starts with `112` (the receivable group, V338 L28353), and the `LOAN_*` default must be one too; it is never the bank account's own ledger account (database check). The EG's two lines carry no dimensions.
- 2026-12-20, S4 stage 3 part A (the entry's reference): the EG's `reference` is the `DS-` number (the service posts that; the database compares it); the disbursement's id is generated by the application before the posting, as it is the entry's `document_id`.
- 2026-12-20, S4 stage 3 part A (not built, for the service builder): `PostingOrigin.ASSOCIATION` (precedent `PAYROLL_PAYMENT(PostingOrigin.PAYROLL)`, `ledger/api/Postings.kt`), `DocumentType.ASSOCIATION_DISBURSEMENT` (and the string list in `ledger/jrn/JournalModels.kt`), the table in `AssociationExportPart`, the `AsoCodes` constants and permissions, `AsoErrorCode` entries; the migration `V20261219000000__reg_v338_codes` and `RegV338CodesDatabaseTest` already expect the two ledger names. The migration's stamp `060700` is provisional: `track/tre-v338` carries `V20261219061700__pay_salary_advance`, so the coordinator renames it after the later one before the merge or accepts out-of-order.
- 2026-12-20, S4 stage 3 part B (the identifiers): the log and audit subject of a disbursement's two events is the loan (`ASSOCIATION_LOAN`, the loan's id), so the loan's history (UC-ASO-043) shows them; the detail carries the disbursement id, `DS-` number, method, amount, date and entry id, never the reference or the account number. The void is audit severity WARNING and a flagged log row.
- 2026-12-20, S4 stage 3 part B (the bank and receivable accounts): both are read unlocked (the bank account is locked by `markUsed` afterwards) to avoid a lock upgrade; a named receivable account is checked for existence only here (the ledger refuses an inactive or non-posting one at posting). The checks run after the status, amount, date and signer checks and before the member's.
- 2026-12-20, S4 stage 3 part B (the mismatch): `ASO_DISBURSEMENT_MISMATCH` carries `field` AMOUNT or DATE, and `reason` FUTURE when the order's date is after today. The void's reason is limited to 200 characters in the controller (the database check says 200 too). The create answers `Location` as the loan's detail `/api/v1/association/loans/{loanId}` (no GET of one disbursement exists; the detail carries the live one).
- 2026-12-20, S4 stage 3 part B (the list shape and the print data): the orders list answers `{items, page}` as the module does; the print data's `notice` is `TEST_MODEL_PENDING_LEGAL_REVIEW`; the account number is whole only for `association_member.bank_read`, else `****` and its last four.
- 2026-12-20, S4 stage 3 part B (the loan's detail): `disbursement` in UC-ASO-043's answer is the live disbursement only (after a void the loan shows none; the voided ones are in `history`), with its reference and the loan's standing, never the member's account number; TC-ASO-043-08. TC-ASO-054-07 has a second test for the missing current month (`JRN_PERIOD_MISSING`). TC-ASO-054-06 (a reconciled entry) writes its closed statement and match as the owner with the guards off, as `BenefitApiTest` does.
- 2026-12-20, S4 stage 3 part B (provisional, against V338): V338 offers the debit account as a choice with no default, restricted to the receivable group 112 (ASOC338 L28353, L28396), and has no void; ours defaults it from `LOAN_*` and restricts it (the default too) to an active posting account whose code starts with `112`, never the bank's (ruling of 2026-12-20; V338 has no default), and adds the void (the coordinator's addition). BR-ASO-021 says so.
- 2026-12-20, S4 stage 3 part B (one live disbursement): `association_disbursement_live_uq` (tenant, loan, `REGISTRADO`) and the guard hold it; TC-ASO-053-09 (two keys, sequential and concurrent) and TC-ASO-054-14 (disburse, void, disburse) count the rows and entries, and TC-ASO-054-04 proves the payments check runs before any reversal.
- 2026-12-20, S4 stage 3 (db-reviewer, final pass): for S5, the loan guard's VIGENTE moves do not check that `balance`, `interest_due` and `arrears` still equal their disbursement values when a disbursement is voided (safe now: no VIGENTE-to-VIGENTE move exists and payments do not exist; `payments_applied = 0` is the void's condition). S5 adds that check with the payments. The void reason's database check is tested at 0, 200 and 201 characters.
- 2026-12-20, S5 stage 1 (the ids): one endpoint per use case, so the list's merged ids are split: UC-ASO-062 lists lots and UC-ASO-075 gets one (`GET /deduction-lots` and `/{id}`), UC-ASO-065's ask is UC-ASO-074 (`POST .../returns/upload`) and its confirm stays UC-ASO-065 (`POST .../returns`), UC-ASO-068's approve and reject are UC-ASO-068 and UC-ASO-076, UC-ASO-072's decide and revoke are UC-ASO-072 and UC-ASO-077, and the loan's live plan is a new UC-ASO-078 (`GET /loans/{id}/remaining-plan`). UC-ASO-079 is free.
- 2026-12-20, S5 stage 1 (provisional, permissions): who issues, sends, returns and applies a lot (`association_lot.create`: `ASO_OPERACIONES`, `ADMIN`), requests a cancellation (`.cancel`: same), approves it (`.approve`: `ASO_GERENCIA`, `ADMIN`), records a payment (`association_payment.create`: `ASO_OPERACIONES`, `TESORERIA`, `ADMIN`), voids it (`.void`: `CONTADOR`, `ADMIN`), requests an exception (`association_exception.create`: `ASO_OPERACIONES`, `ADMIN`) and decides it (`.approve`: `ASO_GERENCIA`; `.approve_unlimited`: `ASO_JUNTA`; `ADMIN` both) is the coordinator's reading, for the client and the accountant to confirm; `association_lot.read` goes to every profile that reads loans and the three seat profiles hold no creating or approving code. The exceptions' queue and the live plan need only `association_loan.read` (the list's own choice), so there is no `association_exception.read`.
- 2026-12-20, S5 stage 1 (against the list, the extra payment): the list says an extra payment is "less than the balance"; V338 lets it equal the balance (ASOC338 L41066-41070). The rule follows V338: 1 cent to the balance, equal to the balance only when no interest is due (otherwise `ASO_INTEREST_DUE_FIRST`); it pays owed capital first, oldest first, and the rest shortens the plan (BR-ASO-022).
- 2026-12-20, S5 stage 1 (the shortened plan): the instalment is kept (level or given payment, equal capital plus interest, an override) and the plan ends sooner; the revised instalments are stored with the extra payment (`association_loan_plan_revision`, keyed to it, insert-only), the original `association_loan_instalment` rows never change, the live plan is the revision of the last live extra payment, voiding it brings the original back. The database checks the revision's numbering, dates, chain of balances, interest of each period (half-up on the opening balance), the instalment kept and the end at zero; the exact engine (`Amortisation.remaining`) is the backend stage's. **For the UNICO method the revision's interest is simple interest on the remaining balance over the full term (my choice; V338 gives none), to confirm.**
- 2026-12-20, S5 stage 1 (the standing): a loan's `balance`, `interest_due`, `arrears`, `payments_applied` and the new `instalments_taken` are what its live payments imply; each payment freezes the standing before and after and `carry_after` (what is owed per instalment); the loan guard lets `VIGENTE` move only by one payment (+1 applied, -1 voided) to the expected standing, by the person who wrote (or voided) it, `PAGADO` exactly at zero balance and zero interest due, final: so **voiding the payment that settled a loan is refused** (`ASO_PAYMENT_VOID_REFUSED`, `LOAN_PAID`) and a disbursement's void needs the opening standing as well as `payments_applied` 0. The application's `UPDATE` grant on `payments_applied` and `instalments_taken` is new, and two tests of stage 3 were adjusted for it (`AssociationDisbursementDatabaseTest`: the privilege assertion and the `paid` fixture; `AssociationDisbursementApiTest` TC-ASO-054-04: the fixture's standing trigger).
- 2026-12-20, S5 stage 1 (a lot's rows and the lock order): the lot's rows are frozen jsonb (loan, number, member code and name of the day, product, instalment, due date, planned, expected, exception, balance, interest, loan version). The issue locks the loans `FOR SHARE` in id order, then the advisory lock for `RH-`, then checks no live lot of the month, which differs from the list's "advisory first" because the loan row is the mutex everywhere else (a payment, an exception, a lot's apply); the apply takes the lot, then the loans in id order. A manual payment reads the open lots unlocked after its loan lock. `RH-YYYYMM-NNN` is a series per month, `CB-` and `EX-` one each, all under the loan advisory lock (Open conflict #55 extended).
- 2026-12-20, S5 stage 1 (cancellation and its block): a request for a lot's cancellation blocks its sending, return and application (`ASO_LOT_STATUS_INVALID`, `reason` `CANCEL_PENDING`, in the database too); a rejection clears the request so a new one may follow; the approver and the rejecter are not the requester in the service, the engine and the database. A loan whose next instalment is of an earlier month is skipped from the month's lot with a warning (V338 blocks the whole month).
- 2026-12-20, S5 stage 1 (the return's upload and copy): ask (UC-ASO-074) then confirm (UC-ASO-065); the confirm attaches the client's upload, streams it back through its presigned link into a temporary file (12 MB, a wall-clock deadline) while hashing, stores the server's own copy (`FileStorage.put`, part `retorno-copia`, the upload's part is `retorno`), releases the client's upload and reads the XLSX from the copy; the lot's own file is built by the server (part `lote`, purpose `association-lot-file`). A return with cell errors is kept with its list and answers `422 ASO_LOT_RETURN_INVALID`; a wrong date, reference or total refuses and stores nothing. No `hashContent`, no ADR-0019 amendment (ADR-0030's 2026-12-20 note).
- 2026-12-20, S5 stage 1 (the apply): the body carries `confirmTotal` (V338's "Confirmo el total de la póliza"), equal to the return's entry total; the audit event is the lot's alone and each loan gets a log row.
- 2026-12-20, S5 stage 1 (my extra error codes, beyond the list's sixteen): `ASO_PAYMENT_KIND_INVALID` (`kind`, `reason` `NO_INSTALMENT` or `NO_ARREARS`), `ASO_PAYMENT_VOID_REFUSED` (`reason` `NOT_LAST`, `POSTED`, `FROM_LOT`, `ALREADY_VOIDED`, `LOAN_PAID`), `ASO_PAYMENT_REFERENCE_DUPLICATE` and `ASO_EXCEPTION_STATUS_INVALID`; `ASO_LOAN_STATUS_INVALID` gains the actions `PAYMENT`, `EXCEPTION_REQUEST`, `EXCEPTION_DECIDE`, `REMAINING_PLAN` and `ASO_LOT_STATUS_INVALID` the reasons `CANCEL_PENDING`, `NO_CLEAN_RETURN`, `NO_REQUEST`.
- 2026-12-20, S5 stage 1 (nothing posts): the payments' and the lot's `entry_id` are nullable columns with no grant and no foreign key (S6's); no posting origin or document type is added.
- 2026-12-20, S5 stage 1 (not built, for the backend stage): the enums (`AsoErrorCode`, permission constants and the seeds' nine codes, `AsoCodes`), `SubjectType.ASOC_LOT_CANCEL` and `AssociationLotCancelApprovalPlans` with the "Por atender" line `ASOC_LOT_CANCEL_APPROVAL`, the `LoanNumbers` series `RH-`, `CB-` and `EX-`, `Amortisation.remaining` and its tests, `AssociationExportPart`'s claim of the five new tables (`association_lot`, `association_lot_return`, `association_loan_payment`, `association_loan_plan_revision`, `association_instalment_exception`), the audit and log event names, the services, controllers and api tests (TC ids of UC-ASO-060..078 and the new rows of UC-ASO-043, TC-ASO-043-12 and -13, which `scripts/contract-check.py` reports until their tests exist), `openapi.json`, and a timing test of a lot of 400 loans (TC-ASO-066-11).
- 2026-12-20, S5 stage 1 (db-reviewer): applied: every frozen row holds all its keys and a lower-case loan id (NULL keys no longer slip past a comparison), the exception's revocation keeps its decision and a decision leaves the revocation empty, a payment's void and a disbursement's void are refused while an open lot holds the loan, and the lot's agreement runs once per lot, not once per payment. Not applied: `created_at` stays in the payments' insert grant (as stage 3's), and the void lookup keeps `ORDER BY voided_at DESC, seq` (lowest `seq` first: voids go newest first within one transaction, the reviewer's `seq DESC` fails the test).
- 2026-12-20, S6 stage 1 (the posting's account checks): every account a poster names or a default supplies (counterpart, interest, savings) is refused when a system role names it, when it sits in a subledger role's group, when it is a bank account's ledger account (BR-TRE-005's test) or when any loan's stored or default receivable (`LOAN_RECEIVABLE`), so a receivable's balance stays the outstanding capital; the capital line stays fixed; no allowlist, since the ASOC seeds role-name none of the defaults; may be relaxed later.
- 2026-12-21, demo story dates (small call): `scripts/demo-data.py`'s ASOC step dated member 6's loan a month back, which receive refuses (`ASO_DATE_PASSED`, UC-ASO-044/045), and a disbursement needs the planned date to be today (UC-ASO-053); every disbursed loan is now planned for today, member 6's is a single payment (BONO14 or AGUINALDO by month, BR-ASO-011) maturing on the month's last day so the month's lot still holds a payment, and on that last day (a maturity must be after the disbursement) it takes the ordinary plan and the lot is skipped. Not run against a stack.
- 2026-12-21, demo close (small call): `scripts/demo-data.py` posts the seed's own eight savings records (AH-000001..8, dated September and October) with the story's, because the close of those months refuses an unposted movement (`ASO_MOVEMENTS_UNPOSTED`); the extraordinary part goes to 311 like the ordinary one (the counterpart is the only line that must differ); the movement left in the queue is the story's last saving dated today. No seed changed. Not run against a stack.
- 2026-12-21, the recording's month (user decision, wave end Q2, conflict #61): every writer of an association movement (payroll saving, deposit and withdrawal, manual payment, a lot's return and its apply) calls `Postings.checkPeriod` on its date and answers the journal's `JRN_PERIOD_CLOSED`, `_MISSING` or `_FUTURE` (no new code); a date in a year the ledger never opened is refused too (so a record of 2021 needs that year opened first, UC-PER-002); the posting's check stays as the second line; the e2e savings spec opens 2021-2025 once through the administrator. Seeds bypass the API and are unchanged. Provisional: refusing a missing or future month as well as a closed one is my reading of "nothing stuck in the queue".
- 2026-12-21, numbering (V338:Q17, closes conflict #55): every association series is `TIPO-YYYY-NNNNNN` from `NumberSequences` (BR-NUM-002), strict CHECKs in `V20261219062400__aso_numbering` (nothing renumbered: an old-format row fails it; a populated local or AWS database is reset with the user's yes), `association_lot_number_month_ck` dropped, the advisory locks `association.member:`, `association.saving:` and `association.loan:` removed, seed 200 on `ASO-2026-00000N` and `AH-2026-00000N` with the counters moved one by one to 8 (the counter's triggers allow only start 1 and +1). Years: ASO creation date, AH saving date, SC/PG/PR/SD/EX the day, CT the approval, DS the disbursement date, CB the payment date (a lot's rows: the return's entry date), RH the lot month's year. **Provisional:** the RH issue keeps peek (step 1) then `next` (step 3) with the existing comparison, a clash with another lot of the year answering `ASO_LOT_LOANS_CHANGED` count 0 and a retry, rather than taking `next` at step 1 and burning a number on every refused issue; a bulk apply takes one `next` per payment.
