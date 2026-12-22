# Permissions

The registry of every permission code and of the seeded profiles. Rule: BR-APR-005 (fine-grained RBAC, Confirmed 2026-11-04; BR-APR-004's coarse roles are superseded). Authorization is always decided on the server; `GET /api/v1/me` returns the effective codes only so the UI can hide what the user cannot do. The `Permission` column of every use case cites a code from this file, and a new code is added here in the same change as the use case that needs it.

Status: the code names below are **confirmed** by the user (2026-11-16; renamed from the prototype's `PROFILES27`, V52 L6768-6776; the `customer.*` rename was confirmed on 2026-11-11 and the `account.*` codes with UC-COA on 2026-11-12). That confirms the names, not the profile contents: those are the prototype's, unchanged apart from the renames, and the three sales profiles of a later patch were confirmed with increment 7a (2026-11-24).

## Naming

- `<resource>.<action>`, lowercase. The resource is the English glossary identifier in `snake_case` (`docs/domain/glossary.md`); add the term there first.
- Action vocabulary: `read`, `create`, `update`, `delete`, `submit`, `review`, `approve`, `post`, `void`, `close`, `import`, `export`, plus the specific verbs the prototype uses: `block`, `prepare`, `reconcile`. A new verb needs a reason here. `cancel` (increment 6b, `purchase_order.cancel`): closes for good a document that will not be used and posted nothing, keeping its number; it is not `void`, which reverses a posted document. `approve_unlimited` (increment 6b, `purchase_order.approve_unlimited`): `approve` above the amount a plain `approve` reaches, a level of BR-PUR-001; it is held together with `approve`, never alone. `lookup` (2026-12-21, `account.lookup`, `dimension.lookup`; BR-AUTH-017): reads the values a form's picker offers (active posting accounts, active dimension values) and nothing of the screen behind them; the read code (`account.read`, `dimension.read`) satisfies it, and the lookup code never opens the read endpoints. `verify` (slice 14b stage 4, `employee.verify`): confirms data another person entered, outside any approval round (an employee's bank details, BR-SUP-023); it is not `review`, a step of a round, nor `approve`, which decides a document.
- One action endpoint maps to one permission (`API_CONVENTIONS.md`, section 4). Exceptions, each stated in its use case: an action whose permission depends on the record's state (a rejection needs the permission of the step it replaces, UC-SUP-007, UC-PUR-008; a cancellation that of the status, UC-PUR-009) is open to any session and checked by the service, and the authorisation of a level-3 purchase order needs `purchase_order.approve_unlimited` on top of `purchase_order.approve` (UC-PUR-007), and the creation of an account that carries any control setting or default dimension needs `account.update` on top of `account.create` (UC-COA-005 E9, because the settings are UC-COA-004's and a creation must not be a second way round it), and the two lookups (UC-COA-010 `GET /api/v1/account-lookup`, UC-DIM-005 `GET /api/v1/dimension-lookup/{kind}`, as UC-POS-012's cash terminals) are `@AuthenticatedOnly` and checked by the service: the lookup code or the read code opens them, `403 AUTH_FORBIDDEN` with `params.permission` the lookup code otherwise, and a holder of `account.lookup` without `account.read` must ask a targeted question (a bare one answers `403` with `params.permission` `account.read`, BR-AUTH-017). A co-signature (UC-AUTH-015) is open to any session: its purpose names the code the requester must hold and the one the co-signer must hold, and the service checks both. Segregation of duties (BR-APR-002) is a separate check on top of the permission: holding `journal.approve` never lets the creator approve their own entry.
- Association verbs (ADR-0030, T-ASOC S1): `bank_read` reads a member's whole account number where `read` shows it masked; `sign_presidency`, `sign_vice_presidency` and `sign_treasury` are one seat's signature of a release; `approve_unlimited` approves a credit above the Gerencia's limit (and, provisionally, any amount); `analyze` records a loan request's analysis and so submits its credit round (S4); S5 adds no verb (`cancel` is `purchase_order.cancel`'s, and `approve` and `void` are the vocabulary's) and three resources, `association_lot`, `association_payment` and `association_exception`. The resource is `association_<glossary resource>` (`docs/domain/glossary.md`).
- `*` is not a permission code. See "Not ported".

## Prototype renames

| Prototype | Here | Why |
|---|---|---|
| `*.view` | `*.read` | One vocabulary with the HTTP verbs |
| `*.edit` | `*.update` | Same |
| `po.*` | `purchase_order.*` | Glossary identifier |
| `invoice.*` | `supplier_invoice.*` | The prototype's `invoice` is the supplier invoice; sales documents are separate |
| `reports.view` | `report.read` | Singular resource |
| `audit.view` | `audit.read` | Read side of the audit log (ADR-0010) |
| `sales.*` | `sale.*` | Singular resource |
| `client.*` | `customer.*` | Glossary identifier for Cliente (user, 2026-11-11) |

## Codes

Layout (ADR-0013, "Shared files"): one heading per module prefix, one code per row, rows sorted by code. Add a row under its module's heading, in order; never reorder or reflow other rows. In code, each backend module declares its own permission constants, and a registry test compares them with this file. A code takes effect only once a module declares it: until then it can be stored in a profile but grants nothing and is not returned by `GET /api/v1/me` (UC-AUTH-004, A2).

### APR

New with the approval plans (UC-APR-001, slice 23a, 2026-12-07); the engine's own steps are each subject's codes.

| Code | Meaning |
|---|---|
| `approval_plan.read` | Read the approval plans in force and their segregation of duties (UC-APR-001) |
### ASO

New with the solidarity association (ADR-0030, V338:Q1, T-ASOC S1 and S2; designed 2026-12-19). The codes exist in every tenant's registry but are seeded only in the association's (`db/seeds/025_demo_asoc_profiles.sql`): no other company's profile holds one, `ADMIN` included, so ASTRA's menu does not move. New verbs: `bank_read` (the whole account number, `read` shows it masked), `sign_presidency`, `sign_vice_presidency` and `sign_treasury` (one seat's signature of a release; the seats are codes, never passwords, BR-ASO-033), `approve_unlimited` (a credit above the Gerencia's limit), `analyze` (a loan request's analysis, S4).

| Code | Meaning |
|---|---|
| `association_credit.approve` | Approve or reject a credit up to the Gerencia's limit, inclusive: the seat of the Gerencia administrativa (BR-ASO-016, BR-ASO-017, BR-ASO-033; UC-ASO-045, UC-ASO-046, UC-ASO-055 from slice S4; held and listed in the matrix from S1) |
| `association_credit.approve_unlimited` | Approve or reject a credit above the Gerencia's limit: the Junta's seat; a holder may decide any amount, below the limit too (provisional; BR-ASO-016, BR-ASO-017, BR-ASO-033; UC-ASO-045, UC-ASO-046, UC-ASO-055 from slice S4) |
| `association_disbursement.create` | Record the disbursement of an authorised loan and post its EG (UC-ASO-053; BR-ASO-021). Held by `TESORERIA` and `ADMIN`, never by a seat profile: the recorder signed neither side of the release. **Provisional** |
| `association_disbursement.read` | Read the disbursement orders waiting in Treasury and the data of an order's print (UC-ASO-052, UC-ASO-056; BR-ASO-021); the account number is whole only with `association_member.bank_read`. Held by `TESORERIA`, `CONTADOR`, `AUDITOR` and `ADMIN`. **Provisional** |
| `association_disbursement.void` | Void a disbursement while no payment is applied (UC-ASO-054; BR-ASO-021, BR-APR-007: not its recorder, the administrator included). Held by `CONTADOR` and `ADMIN`. **Provisional** |
| `association_entry.post` | Post a savings record, a manual payment or an applied lot as one `DI`, with the accounts confirmed (UC-ASO-081; BR-ASO-029). Held by `CONTADOR` and `ADMIN`; never a seat profile, `ASO_OPERACIONES` nor `TESORERIA`. **Provisional** |
| `association_entry.read` | Read the association's posting queue and its posted movements with their lines (UC-ASO-080; BR-ASO-029). Held by `CONTADOR`, `AUDITOR` and `ADMIN`. **Provisional** |
| `association_entry.void` | Void a movement's `DI`; the movement returns to the queue (UC-ASO-082; BR-ASO-029, BR-APR-007: never the poster, `ADMIN` included). Held by `CONTADOR` and `ADMIN`. **Provisional** |
| `association_exception.approve` | Decide or revoke an instalment exception of a loan up to the Gerencia's limit, inclusive, as a person other than its requester (UC-ASO-072, UC-ASO-077; BR-ASO-028, BR-ASO-016, BR-APR-007). Held by `ASO_GERENCIA` and `ADMIN`. **Provisional** |
| `association_exception.approve_unlimited` | Decide or revoke an instalment exception of a loan above the limit (or with the limit at 0); a holder may decide any amount, provisionally (UC-ASO-072, UC-ASO-077; BR-ASO-028, BR-ASO-016). Held by `ASO_JUNTA` and `ADMIN`. **Provisional** |
| `association_exception.create` | Request an exception for a loan's next instalment (UC-ASO-071; BR-ASO-028). Held by `ASO_OPERACIONES` and `ADMIN`. **Provisional** |
| `association_loan.analyze` | Receive a loan request's signed document and record its analysis; a favourable one submits the credit's approval round (UC-ASO-044; BR-ASO-015, BR-ASO-017). Held by `ASO_OPERACIONES` (V338's Operaciones seat, ASOC338 L42469) and `ADMIN` (provisional: it decides which demo users run the whole flow). Whoever created or changed the quote may not analyse it (`APR_SEGREGATION_OF_DUTIES`, BR-ASO-017), and whoever analyses is barred from deciding the credit (BR-APR-002) |
| `association_loan.create` | Save, change and discard a loan quote and issue a loan's pagaré and file the signed one (UC-ASO-040, UC-ASO-041, UC-ASO-047, UC-ASO-049, UC-ASO-058, UC-ASO-059; BR-ASO-015, BR-ASO-018, BR-ASO-019). Held by `ASO_OPERACIONES` and `ADMIN`. Whoever creates a request never decides its credit (BR-APR-002) |
| `association_loan.read` | Read the loans, their plan and history, print their documents and export their plan (UC-ASO-042, UC-ASO-043, UC-ASO-048, UC-ASO-057; BR-ASO-015, BR-ASO-018). Held by every association profile, `TESORERIA`, `CONTADOR`, `AUDITOR` and `ADMIN` |
| `association_lot.approve` | Approve or reject another person's request to cancel an HR lot (UC-ASO-068, UC-ASO-076; BR-ASO-027, BR-APR-002: not its requester, the administrator included). Held by `ASO_GERENCIA` and `ADMIN`. **Provisional** |
| `association_lot.cancel` | Request the cancellation of an HR lot not yet applied (UC-ASO-067; BR-ASO-027). Held by `ASO_OPERACIONES` and `ADMIN`. **Provisional** |
| `association_lot.create` | Issue, send, return and apply the month's HR lot (UC-ASO-061, UC-ASO-064, UC-ASO-065, UC-ASO-066, UC-ASO-074; BR-ASO-024, BR-ASO-025, BR-ASO-026). Held by `ASO_OPERACIONES` and `ADMIN`, never by a seat profile. **Provisional** |
| `association_lot.read` | Preview, list, read and download the HR lots (UC-ASO-060, UC-ASO-062, UC-ASO-063, UC-ASO-075; BR-ASO-024). Held by every association profile, `TESORERIA`, `CONTADOR`, `AUDITOR` and `ADMIN` |
| `association_member.bank_read` | Read a member's whole bank account number; `association_member.read` shows it masked to its last four (UC-ASO-004, BR-ASO-004); the disbursement's order shows it the same way (UC-ASO-052, UC-ASO-056). Held also by `TESORERIA` in the association, so the treasurer sees the account to pay |
| `association_member.create` | Register a member (UC-ASO-005) |
| `association_member.read` | Read the association's members, their instructions, the rates table, the settings and the authorisation matrix (UC-ASO-001, 003, 004, 010, 011, 013) |
| `association_member.update` | Change a member, set or clear its bank details and record its payroll instruction (UC-ASO-006, 007, 009) |
| `association_member.verify` | Verify a member's bank details, as a person other than whoever set them (UC-ASO-008, BR-ASO-004, BR-APR-002) |
| `association_payment.create` | Record a manual payment on a loan: an instalment, a recovery of arrears or an extra capital payment (UC-ASO-069; BR-ASO-022, BR-ASO-023). Held by `ASO_OPERACIONES`, `TESORERIA` and `ADMIN`. **Provisional** |
| `association_payment.void` | Void a manual payment that is its loan's last and unposted, as a person other than its recorder (UC-ASO-070; BR-ASO-022, BR-APR-007: the administrator included). Held by `CONTADOR` and `ADMIN`. **Provisional** |
| `association_policy.update` | The Board's decisions: record a rate agreement and change the Gerencia's limit, with an act reference (UC-ASO-012, UC-ASO-014; BR-ASO-033) |
| `association_release.sign_presidency` | The Presidencia's signature of a release (BR-ASO-033, BR-ASO-020; UC-ASO-050, UC-ASO-051 and UC-ASO-055 from slice S4 stage 2; the code is a seat of the matrix from S1) |
| `association_release.sign_treasury` | The Tesorería's signature of a release (BR-ASO-033, BR-ASO-020; UC-ASO-050, UC-ASO-051 and UC-ASO-055 from slice S4 stage 2) |
| `association_release.sign_vice_presidency` | The Vicepresidencia's signature of a release (BR-ASO-033, BR-ASO-020; UC-ASO-050, UC-ASO-051 and UC-ASO-055 from slice S4 stage 2) |
| `association_report.read` | Read the Board report and the association's whole log (UC-ASO-085, UC-ASO-087; BR-ASO-031, BR-ASO-032). Held by `ASO_JUNTA`, `ASO_GERENCIA`, the three seat profiles, `CONTADOR`, `AUDITOR` and `ADMIN`; not `ASO_OPERACIONES` nor `TESORERIA`. **Provisional** |
| `association_saving.create` | Record a member's savings: the month's payroll record, a deposit or a withdrawal, and download the contributions file for HR (UC-ASO-020, UC-ASO-021, UC-ASO-024; BR-ASO-007, BR-ASO-008). Held by `ASO_OPERACIONES` and `ADMIN` |
| `association_saving.void` | Void an unposted savings record, as a person other than whoever recorded it (UC-ASO-025; BR-ASO-008, BR-APR-007). Held by `ASO_GERENCIA` and `ADMIN`, never by `ASO_OPERACIONES`, so the two steps are two people |
| `association_settings.update` | Set an operation's default account (UC-ASO-002, BR-ASO-002) |

### AST

New with UC-AST (slice 19a, the user's approved 19 list, decision 8, 2026-12-07); the prototype has no fixed-asset permission codes.

| Code | Meaning |
|---|---|
| `depreciation.post` | Generate a month's depreciation, whole or its complement, which posts its entry (UC-AST-007, slice 19a stage 4); ADMIN and CONTADOR |
| `depreciation.void` | Void a depreciation run and its entry (UC-AST-009); ADMIN and FIN_GER, someone other than its generator (BR-APR-007) |
| `fixed_asset.import` | Load the assets the company owned before it starts on the system (UC-AST-006) |
| `fixed_asset.move` | Request an asset's movement (since slice 19b stage 1 a transfer, since stage 2 a write-off, since slice 19c stage 1 the authorisation of a sale at a minimum price), approve or reject one another person requested, and void a write-off another person requested (UC-AST-011, UC-AST-013, UC-AST-014, UC-AST-015; BR-AST-015, BR-AST-016, BR-APR-007); ADMIN, CONTADOR and FIN_GER (the 19b list, decision 1, user 2026-12-08) |
| `fixed_asset.read` | Read the fixed-asset classes, the assets and the asset book (UC-AST-001..003, UC-AST-010). The book's ledger side, the class accounts' balances and the differences, also needs `report.read` (user, 2026-12-07): without it the book is the register side only, JSON and CSV, so `LOG_GER` sees no ledger balance |
| `fixed_asset.update` | Change an asset, and void an opening asset loaded by mistake (UC-AST-005) |

### AUD

| Code | Meaning |
|---|---|
| `audit.export` | Export the audit log as a CSV file, with what each event changed (UC-AUD-003, BR-AUD-004); ADMIN only until the company may build its own profiles (slice 23b) |
| `audit.read` | Read the audit log (ADR-0010) |

### AUTH

New with the users and profiles use cases (increment 1, 2026-11-20); the prototype's screen checks no permission.

| Code | Meaning |
|---|---|
| `profile.read` | Read the company's profiles and what each grants (UC-AUTH-014) |
| `profile.update` | Copy a profile as one of the company's own, change a custom profile's name and codes, deactivate and reactivate it (UC-AUTH-016..019, slice 23b, c-137 b); ADMIN only. It lets ADMIN grant a custom profile only the codes ADMIN holds (BR-AUTH-013), `audit.export` among them |
| `user.create` | Invite a person to the company, and send the invitation again (UC-AUTH-007, UC-AUTH-009) |
| `user.read` | Read the company's users (UC-AUTH-005, UC-AUTH-006) |
| `user.update` | Change a user's name, profile or active flag (UC-AUTH-008) |

### BIL

Batch billing (slice 21, UC-BIL-001..013), written with the text of slices 20 and 21 (2026-12-11, the 20-21 list taken under the user's standing decision of 2026-12-11); declared by `sales` (`BilPermission`, package `sales.bil`) since 21a built them (2026-12-11); `billing.emit` is declared with them and used from 21b (UC-BIL-010).

| Code | Meaning |
|---|---|
| `billing.emit` | Emit reviewed pre-invoices as credit sales (UC-BIL-010; with `sale.create`, checked by the service) |
| `billing.prepare` | Record and cancel extra services, generate, correct, rebuild and discard pre-invoices (UC-BIL-001, UC-BIL-003, UC-BIL-004, UC-BIL-007, UC-BIL-008, UC-BIL-011) |
| `billing.read` | Read extra services, batches, pre-invoices and the coverage (UC-BIL-002, UC-BIL-005, UC-BIL-006, UC-BIL-012, UC-BIL-013) |
| `billing.review` | Review a pre-invoice another person generated and nobody else changed (UC-BIL-009, BR-BIL-009) |

### CLI

From the patch profiles below (`client.*`, renamed 2026-11-11); used by UC-CLI-001..009 (increment 7a, designed 2026-11-24).

| Code | Meaning |
|---|---|
| `customer.approve` | Give a customer final approval, or reject it then (UC-CLI-006, UC-CLI-007); a roster batch's, or reject it at approval (UC-CLI-017, UC-CLI-018) |
| `customer.block` | Deactivate, block or reactivate a customer (UC-CLI-008, UC-CLI-009); see and confirm the clean-up of the customers from before the segments (UC-CLI-013, UC-CLI-014) |
| `customer.create` | Request a new customer (UC-CLI-003), or load a roster batch (UC-CLI-010) |
| `customer.read` | Read customers and their approval history (UC-CLI-001, UC-CLI-002), and the roster batches (UC-CLI-011, UC-CLI-016) |
| `customer.review` | Validate a customer, or reject it under review (UC-CLI-005, UC-CLI-007); a roster batch's, or reject it at validation (UC-CLI-012, UC-CLI-018) |
| `customer.update` | Change a customer (UC-CLI-004), and replace an institutional customer's contracts (UC-CLI-015) |
| `store_credit.read` | Read the store-credit matrix versions with their ranges and rounds (UC-CLI-026, UC-CLI-031) and an associate's store-credit plans per invoice (UC-SAL-049); since slice A2 the month's preview, the batches, their workbook and the ledger per associate (UC-SAL-050..052, UC-SAL-054, UC-SAL-058, UC-SAL-059). Declared by `partners` (the lower module, which owns the matrix) and also used by `sales`. V270 build, track T-AR, slice A1 (designed 2026-12-14) |
| `store_credit_matrix.approve` | Approve or reject a submitted matrix version, never one the user submitted (UC-CLI-030, UC-CLI-033; BR-CLI-020, BR-APR-002); discard another person's draft (UC-CLI-032). Declared by `partners`. Slice A1 |
| `store_credit_matrix.prepare` | Create a matrix version, change its draft's ranges, submit it and discard it, only the draft's creator (UC-CLI-027..029, UC-CLI-032; BR-CLI-020). Declared by `partners`. Slice A1 |

**The store-credit matrix** (V270 build, track T-AR, slice A1, the user's approved list of 2026-12-14; BR-CLI-019, BR-CLI-020): `store_credit_matrix.prepare` for `COM_GER` and `ADMIN`; `store_credit_matrix.approve` for `FIN_GER` and `ADMIN`, so the commercial manager prepares and the finance manager approves (BR-APR-002 still binds the administrator who submitted); `store_credit.read` for `COM_GER`, `FIN_GER`, `TESORERIA`, `CONTADOR`, `AUDITOR`, `RRHH` and `ADMIN`. All three sit under this heading because `store_credit.read` is declared by the lower module `partners` and `sales` (UC-SAL-049) uses it too. Seeded for the three demo companies. Own codes, not V270's one `client.approve` (provisional B5, so that R-36 holds). Slice A2 adds `store_credit.prepare` and `store_credit.post`, declared by `sales` (the SAL table and its profile table below).

### COA

New with UC-COA; the prototype checks no permission on the chart of accounts.

| Code | Meaning |
|---|---|
| `account.create` | Add a sub-account of the company's own to the chart (UC-COA-005) |
| `account.lookup` | Look up active posting accounts for a form's pickers, by system role, id or purpose (UC-COA-010; BR-AUTH-017). Opens no screen: the chart stays `account.read` |
| `account.read` | Read the chart of accounts and its system accounts (UC-COA-006); also opens UC-COA-010 with any filter |
| `account.update` | Edit an account's control settings, and change a system account (UC-COA-007) |

### DIM

New with UC-DIM (increment 2, 2026-11-20); the prototype's screen checks no permission.

| Code | Meaning |
|---|---|
| `dimension.create` | Create a region, branch, cost centre, business line or project (UC-DIM-002) |
| `dimension.delete` | Delete a dimension value nothing uses (UC-DIM-004) |
| `dimension.lookup` | Look up active dimension values (branches, cost centres, business lines, projects) for a form's pickers (UC-DIM-005; BR-AUTH-017). Opens no screen: the dimension screen stays `dimension.read` |
| `dimension.read` | Read the dimension values (UC-DIM-001), the dimension screen and the account card's; also opens UC-DIM-005 (the forms' pickers read that lookup since 2026-12-21) |
| `dimension.update` | Change a dimension value's name, own fields or active flag (UC-DIM-003) |

### INT

The received DTEs imported from SAT's "DTE recibidos" (increment 10b, the user's approved list of 2026-11-27; UC-INT-001..006): `dte_import.read` for `CONTADOR`, `AUDITOR` and `ADMIN`; `dte_import.create` for `CONTADOR` and `ADMIN`, declared and seeded with stage 1 (UC-INT-001..003, UC-INT-006; `db/seeds/020_demo_profiles.sql`). Since slice T-SUP (the user's answers of 2026-12-08, seeded with stage 3) `dte_import.read` also reaches `TESORERIA`, for UC-INT-008 (the supplier's tab "DTE SAT recibidos") and slice 14b's picker: the one holder without one of the assumed grants below, `purchase_order.read`, so its rows show `orders` `[]` and the orders' counts are left out, the analysis itself unchanged; it also sees the control centre's received-DTE section (UC-REP-006, with `supplier_invoice.read`), but not the alerts line of "Por atender", which needs `dte_import.create`. Recording a row, one or in bulk (UC-INT-004, UC-INT-005, built with stage 2), also needs `supplier_invoice.post` (`CONTADOR`, `ADMIN`), checked by the service and by `purchasing.api.SupplierInvoices` (the exception of "Naming": one action, a second code checked by the service, as UC-SAL-003 checks `bank.read`). **Assumed grants:** `dte_import.read` assumes `supplier.read`, `supplier_invoice.read` and `purchase_order.read`, since a row shows the supplier its NIT names, the invoice it duplicates or records and the orders it matches; every profile holding it held them until slice T-SUP (`TESORERIA` lacks `purchase_order.read`, above), and a caller without one gets that field `null` (`supplier`, `invoice`) or `[]` (`orders`), the analysis itself unchanged (UseCase-INT.md, "Visibility"); since the fix round of 10b (2026-11-28) also `expense` and the supplier's issue params without `supplier.read`, `alert` and `DUPLICATE_INVOICE`'s `by` without `supplier_invoice.read` (and, since the fix round of slice 11a-1, `DUPLICATE_DIFFERS`' `fields`), the orders' counts without `purchase_order.read`. "Crear proveedor" on an unknown NIT is shown only to a holder of `supplier.create`, which `CONTADOR` does not hold: the accountant asks purchasing (`COMPRAS_AUX`) to request the supplier.

The exchange rates (slice 16a, the approved list `16-v231.md`, 2026-12-11): `exchange_rate.create` for `CONTADOR`, `FIN_GER` and `ADMIN`, declared by `ledger` (the table's owner, as `purchasing` serves UC-INV-015) and seeded with the slice; the list of rates is read by any session (UC-INT-009).

The prototype's `sat.*` codes (`PROFILES27`, checked nowhere there) stay registered and seeded as they were, and since 10b stage 1 are declared by `integrations` beside the codes above (the registry test compares a heading as a whole), checked by no endpoint: the import records invoices, not entries, so there is nothing to review, approve or post apart from the invoice (whether to retire them is the user's question of 10b).

| Code | Meaning |
|---|---|
| `dte_import.create` | Import a SAT file of received DTEs (UC-INT-002), record its rows as supplier invoices, one at a time or the ready ones in bulk, with `supplier_invoice.post` (UC-INT-004, UC-INT-005), and discard a row (UC-INT-006); since slice 17-rest (designed 2026-12-10), with `product.read`, save a supplier's item equivalence (UC-INT-012), and remove one (UC-INT-014) |
| `dte_import.read` | Read the batches of received DTEs and their rows with their analysis (UC-INT-001, UC-INT-003); since slice T-SUP, the received DTEs of one NIT across batches (UC-INT-008); since slice 17-rest (designed 2026-12-10), with `product.read`, a row's lines with their equivalences (UC-INT-011) and the equivalences (UC-INT-013) |
| `exchange_rate.create` | Record a day's exchange rate, Banguat's or a manual one with its source (UC-INT-010, slice 16a); declared by `ledger`, which owns the rates. Reading them needs no code (UC-INT-009, any session) |
| `sat.approve` | Approve imported SAT/FEL documents (unused: no use case asks for it) |
| `sat.import` | Import SAT/FEL documents (unused: no use case asks for it) |
| `sat.post` | Post entries from imported SAT/FEL documents (unused: no use case asks for it) |
| `sat.read` | Read imported SAT/FEL documents (unused: no use case asks for it) |
| `sat.review` | Review imported SAT/FEL documents (unused: no use case asks for it) |

### INV

New with UC-INV (increment 5, 2026-11-21); the prototype has no inventory permission codes (its screens check only the legacy cost and `anular` permissions). The inventory book is read with `report.read`, like the other books.

| Code | Meaning |
|---|---|
| `item_account.update` | Name the inventory, sales or cost account, or the default business line, of a catalogue node or of an item (UC-INV-013, UC-INV-014, UC-INV-004, UC-INV-005), and since T-PRICE stage 4 a node's sales accounts per branch: on top of the code that opens the use case, so nobody who can only edit products steers the ledger postings |
| `item_class.create` | Create a class, family or subfamily of the item catalogue (UC-INV-013) |
| `item_class.update` | Rename, activate or deactivate a catalogue node (UC-INV-014) |
| `product.create` | Create a product or a service (UC-INV-004) |
| `product.import` | Check and import chunks of the item master: create the goods it names and the families and subfamilies they sit on, never a class, never an existing product (UC-INV-035, UC-INV-036; slice 12g, BR-INV-033) |
| `product.read` | Read products, their prices and their stock per branch (UC-INV-001, UC-INV-002), a branch's price list, the price history and the pricing settings (UC-INV-023, UC-INV-026, UC-INV-027) |
| `product.update` | Change a product's data and its active flag (UC-INV-005), and set or remove its photo (UC-INV-016..018); since slice 12d not its prices (`sale_price.update`) |
| `sale_price.update` | Set or remove a product's price at a branch, change its base and tier prices, name a new product's first prices, and change a customer segment's discount rate (UC-INV-024, UC-INV-025, UC-INV-004, UC-INV-028; slice 12d, c-64 a). A good's branch, base and tier prices need `stock_cost.read` as well (BR-INV-026, user decision 2026-12-07); a service's and a new product's first prices do not |
| `stock.read` | Read the stock of every branch and a product's kardex (UC-INV-003, UC-INV-006); since slice 17-rest (designed 2026-12-10), with `purchase_order.read`, a branch's replenishment (UC-INV-037) |
| `stock_adjustment.approve` | Approve or reject a stock adjustment the user did not request (UC-INV-033, UC-INV-034; slice 17-adj, built 2026-12-08; BR-APR-002). With it the adjustment's own endpoints show its values and average costs, on that document only (BR-INV-030, the user's decision 2026-12-08) |
| `stock_adjustment.create` | Request a stock adjustment (UC-INV-032; slice 17-adj, built 2026-12-08); with it the requester sees the values of its own requests on those documents (BR-INV-030) |
| `stock_adjustment.read` | Read stock adjustments (UC-INV-030, UC-INV-031; slice 17-adj, built 2026-12-08); their values need `stock_cost.read`, `stock_adjustment.approve`, or `stock_adjustment.create` for one's own request |
| `stock_cost.read` | See the average cost and the value of stock and of a completed transfer (UC-INV-001..003, UC-INV-006, UC-INV-008), and the costs and margins of the price list and the price history, and the below-cost mark (UC-INV-023..026); the fields are `null` without it, and, with `sale_price.update`, it is needed to set a good's prices (UC-INV-024, UC-INV-025; BR-INV-026, user decision 2026-12-07) |
| `stock_opening.create` | Record an opening load of stock, which posts its AP entry (UC-INV-021; slice 12f). Listing and seeing loads needs `stock_cost.read` (UC-INV-019, UC-INV-020) |
| `stock_opening.void` | Void an opening load, never one the user recorded (UC-INV-022; slice 12f; BR-APR-007) |
| `stock_transfer.approve` | Authorise or reject a stock transfer (UC-INV-010, UC-INV-011) |
| `stock_transfer.create` | Request a stock transfer (UC-INV-009) |
| `stock_transfer.read` | Read stock transfers (UC-INV-008) |

### JRN

| Code | Meaning |
|---|---|
| `journal.approve` | Approve a journal entry |
| `journal.create` | Create a journal entry |
| `journal.post` | Post a journal entry |
| `journal.read` | Read journal entries |
| `journal.review` | Review a journal entry |
| `journal.void` | Void a posted journal entry by a reversal (UC-JRN-004) |

### NUM

| Code | Meaning |
|---|---|
| `numbering.read` | Read the number series of a year (UC-NUM-001) |

### ORG

The company's profile and its FEL establishments (UC-ORG-002..004, slice 23a, the user's decision 2026-12-07); reading them needs only a session (UC-ORG-001).

| Code | Meaning |
|---|---|
| `company.export` | Ask for the company's data as a ZIP of CSV files, list the exports and download one (UC-ORG-005, UC-ORG-006, UC-ORG-007; slice 23d, ADR-0026) |
| `company.update` | Change the company profile, add an FEL establishment and change one (UC-ORG-002, UC-ORG-003, UC-ORG-004) |

### PAY

`payment.void` is new with UC-PAY-010 (increment 6c-2, built 2026-11-23); the prototype cannot void a payment.

| Code | Meaning |
|---|---|
| `advance.cancel` | Cancel an advance not yet paid, with a reason (UC-PAY-040, slice 14c-1) |
| `advance.create` | Record an advance to a supplier or an import (UC-PAY-029, slice 14c-1; c-25 a, "Compras registra") |
| `advance.read` | Read the advances with their open balance, payment, applications and refunds (UC-PAY-027, UC-PAY-028), and the advance refunds (UC-PAY-031, UC-PAY-032) (slice 14c-1) |
| `advance_refund.create` | Record an advance's refund into a bank account, optionally from a bank statement line (UC-PAY-033, slice 14c-1) |
| `advance_refund.void` | Void an advance's refund, not one the same person recorded (UC-PAY-034, slice 14c-1; BR-APR-007) |
| `isr_withholding.update` | Record a withholding's SAT certificate, its number and date (UC-PAY-017, slice 14a) |
| `payment.approve` | Approve a prepared supplier payment, which posts it, or reject it (UC-PAY-009, UC-PAY-011); not one the same person prepared (BR-APR-002) |
| `payment.prepare` | Prepare a supplier payment for approval (UC-PAY-008) |
| `payment.read` | Read supplier payments (UC-PAY-006, UC-PAY-007), and the payables aged by supplier (UC-PAY-005); since slice 15a, with `supplier_invoice.read`, a supplier's statement of account (UC-PAY-030); since slice 14h the kinds of payment to SAT and the tax types with their accounts (UC-PAY-026) |
| `payment.void` | Void a posted supplier payment, which reverses its entry (UC-PAY-010) |
| `payment_reference.update` | Give or change the bank reference of a posted payment until its entry is first matched in a bank reconciliation: a payment to SAT's BancaSAT reference (UC-PAY-024, slice 14a) and an ACH or electronic supplier payment's reference and lot (UC-PAY-025, slice 14b) |
| `payment_setting.update` | Change the payment settings: the account groups an adjustment line of a supplier payment may not use (UC-PAY-039, slice 14b-5; BR-PAY-043) |
| `petty_cash.operate` | Record and discard the vouchers of a petty-cash fund, only as its custodian (UC-PAY-065, UC-PAY-066; slice 14c-3; BR-PAY-048) |
| `supplier_regularisation.approve` | Approve or reject a supplier's regularisation note, which posts it; not one the same person requested (UC-PAY-055, UC-PAY-056, slice 14d-2; BR-APR-002) |
| `supplier_regularisation.request` | Request a supplier's regularisation note, `CARGO` or `ABONO`, for another person to approve (UC-PAY-054, slice 14d-2) |
| `supplier_regularisation.void` | Void a posted regularisation note, not one the same person requested (UC-PAY-059, slice 14d-2; BR-APR-007) |

### PER

| Code | Meaning |
|---|---|
| `period.close` | Close an accounting period |
| `period.open` | Open a fiscal year, creating its twelve periods (UC-PER-002) |
| `period.read` | Read accounting periods and, since slice 13a, their close checks (UC-PER-006) |
| `period.reopen` | Request the reopening of a closed accounting period with a reason (UC-PER-004), and approve or reject another person's request (UC-PER-005, UC-PER-009; since slice 13a, BR-PER-009) |
| `year_close.post` | Request a fiscal year's closing entry, approve or reject another person's request, and void a posted closing (UC-PER-010, UC-PER-011, UC-PER-012, UC-JRN-006; since slice 22, BR-JRN-020). Seeded for ADMIN, CONTADOR and FIN_GER; the requester never approves (BR-APR-002), and a closing's void is by neither its requester nor its approver (BR-APR-007) |

### POS

New with UC-POS-001..006 (cash sessions, increment 7d, built 2026-11-26; the user's decision that day). The prototype gates its till with the legacy `pos` and `caja` (CAJERO, CONTADOR), which are not ported. `cash.read` reads every session; `cash.operate` opens, deposits from and closes one's own sessions and reads them (UC-POS-001 and UC-POS-002 decide by the record, `@AuthenticatedOnly`, the exception of "Naming"). Declared by `sales.pos` (`PosPermission`) since the build of 7d (2026-11-26).

| Code | Meaning |
|---|---|
| `cash.configure` | Change the company's cash settings: the difference above which a close waits for review (UC-POS-009); read them (UC-POS-008). Since slice 15b (D8, user 2026-12-10) create, rename, deactivate and reactivate the cash terminals (UC-POS-013, UC-POS-014) and list them with the session each holds (UC-POS-012). `ADMIN` only (fix round of 7d, 2026-11-26) |
| `cash.operate` | (Also needed to issue a credit sale to a customer of the segment SOCIO, which a session counts, BR-POS-004 as revised, T-PRICE stage 5.) Open a cash session, deposit from it and close it, only one's own (UC-POS-003..005), and read one's own sessions (UC-POS-001, UC-POS-002), the cash settings (UC-POS-008) and, since slice 15b, the cash terminals, whether each is taken and not by whom (UC-POS-012, the terminal picked at the opening); with `cash.read`, void another person's deposit while its session is open (UC-POS-006), review another person's close above the limit (UC-POS-007), close a session whose cashier can no longer close it (UC-POS-005 A5) and, since increment 10a-2 (designed 2026-11-27, built 2026-11-27, backend and web), correct a closed session's deposit and void a correction, never as the session's cashier (UC-POS-010, UC-POS-011; naming another bank account needs `bank.read`, recording from a statement line `bank.read` and `bank.reconcile`), and, since slice 15b stage 5, record a cashier's shortage repayment into one's own open session and void one, never as its debtor nor (the void) as its author (UC-POS-017, UC-POS-019; no new code, D5); alone, read one's own shortage balance and the repayments one owes or recorded (UC-POS-018, UC-POS-020); with `sale.create`, sell at the counter; a counted sale or cash receipt needs it (UC-SAL-003 E18, UC-SAL-009 E12) |
| `cash.read` | Read every cash session, its documents, deposits and close (UC-POS-001, UC-POS-002), with the cashiers of the sessions (the list's filter, fix round), the cash settings (UC-POS-008) and, since slice 15b, the cash terminals with the session each holds (UC-POS-012), and, since its stage 5, what each cashier owes for the shortages put on them and every repayment (UC-POS-018, UC-POS-020), and, since slice 14e, the company's deposits with their age and confirmation (UC-POS-023; the bank accounts only with `bank.read` or `bank.reconcile`) |

### PRL

Payroll (slice 20, the 20-21 list taken under the user's standing decision of 2026-12-11), declared by `payroll` from stage 20a. `payroll.read` sees salaries, labour files and runs: they are sensitive (BR-PRL-019).

| Code | Meaning |
|---|---|
| `payroll.approve` | Approve a run the accountant reviewed, or return it to draft, when it is none of the preparer, reviewer or period's validator (UC-PRL-022, UC-PRL-023; BR-PRL-030; T-PRL P1, built 2026-12-14: slice 20d approved a submitted run and posted it); approve or reject a contribution payment another person recorded (UC-PRL-045, UC-PRL-046; BR-PRL-035, the coordinator's override of 2026-12-11) |
| `payroll.attendance` | Import attendance files, correct their rows and record novedades of a period not validated (UC-PRL-011..014) |
| `payroll.employee` | Open, change and end labour files, set salaries and assign guards to posts (UC-PRL-003, UC-PRL-006..009); from V338 HR-3 stage A propose, correct and discard file-change requests (UC-PRL-112..114; BR-PRL-077, BR-PRL-078); from V338 HR-1 record, correct, withdraw and discard personnel movements: an Alta, a Baja and an IGSS suspension, and ask to upload a suspension's proof (UC-PRL-100..105; BR-PRL-071..074); from V338 HR-2 declare and confirm a fortnight's control of personnel (UC-PRL-110, 111; BR-PRL-075, 076) |
| ~~`payroll.close`~~ | Retired 2026-12-19 (V338:Q5, T-PRL-RUN RUN-1), never reused: it closed an approved run, which posted its entry PL (UC-PRL-049, retired); a run is paid by lots and posted by the payment of each (BR-PRL-030, BR-PRL-031). Removed from the profiles `CONTADOR` and `ADMIN` in `020_demo_profiles.sql` |
| `payroll.pay` | Pay a closed run, or from T-PRL P2 an approved `ANTICIPO` advance, by transfer and by cheque, when none of its four people (UC-PRL-026, BR-PRL-040), get its bank file (UC-PRL-027) and see the batches (UC-PRL-050); record a month's IGSS or IRTRA payment (UC-PRL-030) and read them (UC-PRL-031, UC-PRL-042, UC-PRL-043) |
| `payroll.payment_control` | Read the management payment-control report of one run: per employee the net authorised, in the lots, posted and the difference, with the lots, their references and the held cases (UC-PRL-094; BR-PRL-063; T-PRL-RUN RUN-5, designed 2026-12-20; V338 L39133). New and not implied by `payroll.read`: the report names every employee with their net. Held by the profiles `ADMIN`, `FIN_GER`, `CONTADOR` and `AUDITOR` (seeded in `020_demo_profiles.sql` with the slice's code); checked by the code, never by a profile's name (BR-APR-005) |
| `payroll.prepare` | Prepare, recompute, submit and discard runs (UC-PRL-017, UC-PRL-020, UC-PRL-021, UC-PRL-024) |
| `payroll.read` | Read the payroll settings, legal parameters, labour files with their salaries, periods, runs, payslips, contribution payments, the batches and payroll reports (UC-PRL-001, 002, 004, 005, 010, 018, 019, 028, 031, 033..035, 042..044, 050); from V338 HR-3 stage A the file-change requests (UC-PRL-115, 116); from V338 HR-1 the personnel movements and a suspension's proof (UC-PRL-106..108); from V338 HR-2 the control of personnel (UC-PRL-109); from V338 HR-4 a run's frozen personnel annex (UC-PRL-126, designed) |
| `payroll.review` | Review a submitted run, or return it to draft, when it is neither the preparer nor an editor of its round nor the period's validator (UC-PRL-048, UC-PRL-023; BR-PRL-030; T-PRL P1, built 2026-12-14) |
| `payroll.settings` | Change the company's payroll settings (UC-PRL-041) |
| `payroll.validate` | Validate a period's novedades nobody of whose work was theirs, and reopen a validated period (UC-PRL-015, UC-PRL-016; BR-PRL-023); read periods and their attendance (UC-PRL-010, UC-PRL-012) without salaries |
| `payroll.void` | Void an approved or closed unpaid run (not its closer nor its preparer), a run's payment (an advance's too, T-PRL P2) or a contribution payment another person recorded (UC-PRL-025, UC-PRL-029, UC-PRL-032; BR-APR-007) |
| `payroll_change.approve` | Approve or reject a pay change (a salary, a concept, a loan or an association fee) or a staff document that another person proposed or recorded (UC-PRL-053, UC-PRL-054, UC-PRL-058, UC-PRL-059; from V338 HR-3 stage A also authorise, return or close a file-change request, UC-PRL-117..119; from V338 HR-4 read the board of waiting requests and decide several at once, all or none, UC-PRL-124, UC-PRL-125, designed; BR-PRL-080; BR-PRL-042, BR-PRL-047, BR-PRL-077, BR-PRL-078, BR-APR-002; T-PRL P3, designed 2026-12-14, not built; ADR-0017 amendment 20): salaries are typed back; the proposer or recorder never takes the step, an administrator included |

### PUR

Supplier invoices are shared with UC-PAY. `purchase_order.approve_unlimited` and `purchase_order.cancel` are new with UC-PUR (increment 6b, 2026-11-23); the prototype checks the ADMIN profile for the top tier and cannot cancel an order. `supplier_invoice.void` is new with UC-PAY-004 (increment 6c-1, 2026-11-23); the prototype cannot void a supplier invoice. `supplier_invoice.review` stays declared and unused: the prototype never checks it. `supplier_invoice.approve` is used since slice 12c (2026-12-07, c-61 a): it authorises or rejects the differences of a supplier invoice that waits for them (UC-PAY-012, UC-PAY-013), never by the invoice's recorder (BR-PAY-022).

| Code | Meaning |
|---|---|
| `import_file.approve` | Approve or reject the close of an import file, which allocates its costs, posts its entry and enters its stock (UC-PUR-028, UC-PUR-029; slice 16d); another person than the one who requested it (BR-APR-002) |
| `import_file.close` | Request the close of an import file; the control panel's checks run (UC-PUR-027; slice 16d) |
| `import_file.create` | Open, change and cancel an import file, attach and detach its advances (UC-PUR-022, UC-PUR-023, UC-PUR-026; slice 16c); the DUCA's record and void use `supplier_invoice.post` and `supplier_invoice.void` |
| `import_file.read` | Read the import files with their lines, rubros, DUCA, advances and documents (UC-PUR-020, UC-PUR-021; slice 16c) |
| `purchase_order.approve` | Approve a purchase order up to Q25,000.00 in its single step (levels 1 and 2, R3; BR-PUR-001), or authorise a reviewed two-step one up to that amount; or reject it then (UC-PUR-007, UC-PUR-008); the same for a revision of an approved order by its revised total (UC-PUR-013, UC-PUR-014) |
| `purchase_order.approve_unlimited` | With `purchase_order.approve`, authorise or reject a reviewed purchase order of level 3, above Q25,000.00 (UC-PUR-007, UC-PUR-008), and a revision of that level (UC-PUR-013, UC-PUR-014) |
| `purchase_order.cancel` | Cancel an approved purchase order (UC-PUR-009); a draft is cancelled by its creator with `purchase_order.create` |
| `purchase_order.create` | Create a purchase order as a draft, and change, submit or cancel one's own draft (UC-PUR-003, UC-PUR-004, UC-PUR-005, UC-PUR-009); propose a revision of an approved order after a rejected difference, and withdraw one's own (UC-PUR-011, UC-PUR-015); with `supplier_invoice.read`, see an order line's proposed price (UC-PUR-032) |
| `purchase_order.read` | Read purchase orders and their approval (UC-PUR-001, UC-PUR-002) |
| `purchase_order.review` | Review a submitted purchase order, which approves one of level 1 and validates a two-step one (level 3; R3), or reject it then (UC-PUR-006, UC-PUR-008); the same for a revision (UC-PUR-012, UC-PUR-014) |
| `supplier_invoice.approve` | Authorise or reject the price or quantity differences of a waiting supplier invoice (UC-PAY-012, UC-PAY-013; since slice 12c) |
| `supplier_invoice.post` | Record a supplier invoice, which posts its entry (UC-PAY-003), compare a rejected one with its order again (UC-PAY-014), and list a supplier's orders open for invoicing (UC-PUR-010); since slice 14b stage 2 upload and confirm a non-FEL document's support (UC-PAY-035, UC-PAY-036) and mark another person's invoice's support reviewed (UC-PAY-037). Also `TESORERIA`'s since slice 14b (the 14-rest list, decision 3: "Registrar factura y pagar") |
| `supplier_invoice.read` | Read supplier invoices (UC-PAY-001, UC-PAY-002), and the payables balances on the supplier list and page (UC-SUP-001, UC-SUP-002); since slice 15a, with `payment.read`, a supplier's statement of account (UC-PAY-030); since T-PRICE (security review 2026-12-08), with `stock_cost.read`, the invoice number and supplier of a product's last net purchase on the price list and in a batch's preview (UC-INV-023 A1b, UC-INV-041), `null` without it; since slice 17-rest (designed 2026-12-10, the user's decision 5), with `product.read`, the purchase history of every item (UC-INV-038), and alone the purchases by supplier (UC-INV-039); since slice 12h (2026-12-12), with `purchase_order.create`, an order line's proposed price from the item's last net purchase (UC-PUR-032, BR-PUR-023) |
| `supplier_invoice.review` | Review a supplier invoice (unused: no use case asks for it) |
| `supplier_invoice.void` | Void a supplier invoice, which reverses its entry and its stock (UC-PAY-004) |

### REP

**The dashboards** (slice 11a-2, designed 2026-11-30, backend built 2026-11-30 with stage 2, web 2026-11-30: the home page for every signed-in user, "Junta directiva" and "Centro de control" in "Reportes" behind `report.read`; BR-REP-008): no new code. The home page (UC-REP-003) and its card "Por atender" (UC-REP-004) are `@AuthenticatedOnly`: every signed-in user gets them, and each tile or line is in the answer only for a holder of the code that already shows its data elsewhere (`null`, never zero, otherwise). The year's results and the liquidity need `report.read`, "Caja y bancos" `bank.read` with `report.read` (ledger balances, which the bank accounts screen shows only with `report.read`; user, 2026-11-30 (L1: nothing widened); the coordinator's reading), receivables `sale.read`, payables `supplier_invoice.read` (before today also `payment.read`), and the inventory's value `stock.read` with `stock_cost.read` (Claude's choice for the user, who named `stock.read`: every stock value is behind `stock_cost.read`, UC-INV-001..003, UC-INV-006), before today also `report.read`, the inventory book's code (user, 2026-11-30). Each line of "Por atender" goes to the codes that act on it, each with the code that reads the list it opens (UC-REP-004, "The lines"). The control centre (UC-REP-006) needs `report.read`, and each of its sections also the code that reads its data (`period.read`, `sale.read`, `cash.read`, `bank.read`, `dte_import.read` with `supplier_invoice.read`, and each approval subject's read code; Claude's choice for the user, who named `report.read`). So no count or figure reaches someone who cannot open the list or report it comes from, except one, decided by the user on 2026-11-30 (BR-REP-008): the periods' holds, the sales and cash sessions that hold each month's close, are counted for `period.read` with `report.read` without `sale.read` or `cash.read` (UC-PER-001's list carries no holds; the close's refusal `PER_DOCUMENTS_PENDING` gives the same count to `period.close`). The seeded profiles gain nothing by it (probed by the security review of slice 11a-2): every `period.read` holder holds `sale.read` and `cash.read`. Since slice 12c stage 3 (2026-12-07) the holds also count the supplier invoices waiting for an authorisation (`SUPPLIER_INVOICE`, BR-PER-005 widened by D4), without `supplier_invoice.read`, by the same reading; every seeded `period.read` profile (`ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR`) holds `supplier_invoice.read`, so again none gains anything. The payables before today are UC-PAY-005's total, so they need `payment.read` besides `supplier_invoice.read` (else `null`); the receivables at any date need only `sale.read`, which reads UC-SAL-006.

**The budget** (slice 18c, the user's approved 18c list, 2026-12-08): `budget.read` for `ADMIN`, `CONTADOR`, `FIN_GER` and `AUDITOR`; `budget.prepare` for `ADMIN` and `CONTADOR`; `budget.approve` for `ADMIN` and `FIN_GER`, so the accountant prepares and the finance manager approves (BR-REP-016); since V270 (T-BUD B1) `budget.configure` for `ADMIN` and `FIN_GER`; since B2 `budget_segment.prepare` for `ADMIN`, `CONTADOR` and `LOG_GER`, who also gets `budget.read` so a manager reads the amounts in force, and `budget.configure` assigns the line managers; since B3 `budget_availability.read` for `ADMIN`, `COMPRAS_AUX`, `CONTADOR` and `TESORERIA` (the people who write documents) and `budget_reservation.create` for `ADMIN` and `CONTADOR`. Seeded for the three demo companies (`db/seeds/020_demo_profiles.sql`; B3's two codes by the slice's demo stage).

| Code | Meaning |
|---|---|
| `budget.approve` | Approve or reject a submitted budget version, never one the user submitted (UC-REP-015, UC-REP-024; BR-REP-016, BR-APR-002); discard another person's draft (UC-REP-023). Slice 18c |
| `budget.configure` | Set a fiscal year's warning threshold, the percentage of use from which a budget cell is in "Alerta" (UC-REP-030; BR-REP-029), and assign the line managers (UC-REP-031). V270, T-BUD B1 and B2 (list approved 2026-12-14) |
| `budget.prepare` | Create a budget version, change its draft's lines, submit it and discard it, only the draft's creator (UC-REP-012..014, UC-REP-023; BR-REP-016). Slice 18c. V270, T-BUD B4: also the base of last year's actual and the simulation (UC-REP-044, UC-REP-045) |
| `budget.read` | Read the budget versions of a year, a version with its lines and rounds, and the amount in force of an account on its card (UC-REP-010, UC-REP-011, UC-COA-003's card). Slice 18c. Since slice 18d (designed 2026-12-08) also the budget against the actual, with `report.read` (UC-REP-016), the board's budget tile (UC-REP-005 `budget`) and the budget by month (UC-REP-007 `budget`), each `null` without this code (BR-REP-008). V270, T-BUD B4: also the budgeted income statement and the annual goal, with `report.read` (UC-REP-046; BR-REP-037) |
| `budget_availability.read` | Read the available budget of a cell in a month (Autorizado, Real, Comprometido, Disponible and its state) beside a document's line, with the warning and no other part of the budget (UC-REP-040; BR-REP-034). For the people who write the documents, who hold no `budget.read`; `ADMIN`, `COMPRAS_AUX`, `CONTADOR` and `TESORERIA`. V270, T-BUD B3 (list approved 2026-12-14; ADR-0029 op. 2) |
| `budget_reservation.create` | Reserve an amount on a budget cell (UC-REP-042; BR-REP-033), read the reservations one made (UC-REP-041) and release one's own (UC-REP-043); `ADMIN` and `CONTADOR`, who hold `budget.read`, which the screen "Reservas y compromisos" needs. V270, T-BUD B3 (list approved 2026-12-14) |
| `budget_segment.prepare` | Create, change and send a budget segment, only for the cells of the business lines assigned to the user as a line manager (UC-REP-034..036, UC-REP-039; BR-REP-030, BR-REP-031), and, for those cells only, the base of last year's actual and the simulation (UC-REP-044, UC-REP-045; BR-REP-036, BR-REP-035). V270, T-BUD B2 (list approved 2026-12-14); `ADMIN`, `CONTADOR` and `LOG_GER` |
| `report.read` | Read reports and financial statements (UC-FIN, since slice 18a (designed 2026-12-07) also the general ledger of every account or a range of codes, UC-FIN-010, and the statements' comparatives; the books served by `reporting`: UC-INV-007, UC-SAL-005, UC-REP-001; the result by dimension, UC-REP-002; since slice 18b (designed 2026-12-08) the boards "Panel de control" UC-REP-008 and "Gerencia" UC-REP-009, the business-line matrix UC-REP-018 with its CSV, and on every board the table by business line and the balance sheet's totals; since slice 11a-2 (designed 2026-11-30, backend built with stage 2, web the same day: "Junta directiva" and "Centro de control" in "Reportes"), the board view UC-REP-005, the control centre UC-REP-006, and the year's results and the liquidity on the home page, UC-REP-003; since its fix round, also "Caja y bancos" with `bank.read`, and the stock's value before today with `stock.read` and `stock_cost.read`; since slice 11b (designed 2026-12-01), the results month by month, UC-REP-007, the chart "Ventas y resultado por mes" of the home page and of the board; since slice 18e (designed 2026-12-08), the cash-flow statement and the cash movements behind a figure, UC-FIN-011 and UC-FIN-012, with the rubros and the map they read, UC-TRE-026 and UC-TRE-027, to `report.read` alone, as the balance sheet shows the cash). **Decided by the user on 2026-11-30** (security review of slice 11a-1, L3): the purchases book shows, to `report.read` alone, the suppliers' NITs and legal names (the invoice's copies) and the invoices' DTE series, numbers and internal numbers, and the result by dimension the codes and names of the dimension values, inactive ones with lines included, without `supplier_invoice.read`, `supplier.read` or `dimension.read`; as the sales book shows the customers' NITs and names. The row carries no supplier id (removed in the same round), and the internal number's link to the invoice shows only for `supplier_invoice.read`. The seeded profiles holding `report.read` (`ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`) hold `supplier_invoice.read` and `dimension.read` and gain nothing (`FIN_GER` lacks `supplier.read`, but reads the same NIT and name through UC-PAY-001/002); a custom profile given `report.read` without them reads these facts. Since slice 18d (designed 2026-12-08), the budget against the actual, UC-REP-016, needs it besides `budget.read` (the actual is the books') |

### SAL

From the patch profiles below; used by UC-SAL-001..005 (sale invoices, increment 7b-1, designed 2026-11-24, backend built 2026-11-25). `receipt.read`, `receipt.create` and `receipt.void` are new with UC-SAL-007..010 (receipts, increment 7b-2, designed 2026-11-25; the prototype gated its unreachable receipt with the legacy `caja`, which is not ported); they are in the module's permission enum since the build of 7b-2 (backend 2026-11-25). `receipt.return` is new with UC-SAL-011 (returned cheques, increment 10a-2, designed 2026-11-27, the user's approved list: `TESORERIA`, `FIN_GER` and `ADMIN`; the prototype has no cheque and no return), in the module's permission enum since the build of 10a-2 stage 2 (backend 2026-11-27, committed 078ce6e; web f98a692). Recording a return from the bank's statement line also needs `bank.read` and `bank.reconcile` (`TESORERIA`, `ADMIN`); `FIN_GER` records it without the line, and the treasurer matches it in the reconciliation. It assumes `receipt.read` and `sale.read`, as `receipt.create` does (the assumed grants below). Its void is `receipt.void` (UC-SAL-012). `sale.void` is new with UC-SAL-004 (the prototype's sale annulment checks no permission and is unreachable). `sale.review` and `sale.approve` stay declared and unused: a sale needs no approval to be issued (the user's decision, 2026-11-24), and they wait for a use case that asks for one.

| Code | Meaning |
|---|---|
| `customer_note.approve` | Approve, reject or void a customer regularisation note (UC-SAL-030, UC-SAL-031, UC-SAL-033; slice 15c): approving posts its entry; never its requester, and a void is never by its requester or its approver (BR-SAL-036, BR-APR-007) |
| `customer_note.create` | Request a customer regularisation note, a cargo or an abono, or a returned cheque's fee, and withdraw one's own pending note (UC-SAL-029, UC-SAL-032; slice 15c); the lists and pages need `receipt.read` (BR-SAL-036) |
| `price_override.approve` | Co-sign, on a seller's screen, a sale line priced off its list price or a manual discount (UC-AUTH-015's purposes `PRICE_OVERRIDE` and `SALE_DISCOUNT`, BR-SAL-023; slice 12d). Held by the co-signer, never checked on the session that asks |
| `price_override.read` | Read the price changes at sale and who authorised them (UC-SAL-013; slice 12d) |
| `receipt.create` | Record a receipt of a customer, which posts its entry and lowers the sales' balances (UC-SAL-009); a bank form needs `bank.read` too |
| `receipt.read` | Read receipts (UC-SAL-007, UC-SAL-008), a sale's receipts (UC-SAL-002) and a customer's (UC-CLI-002); since increment 10a-2, a receipt's return on its page (UC-SAL-008); since slice 15a, with `sale.read`, a customer's statement of account (UC-SAL-025) |
| `receipt.return` | Record that the bank returned a receipt's cheque unpaid, which posts the return's entry and reopens the sales' balances (UC-SAL-011, increment 10a-2, built 2026-11-27, backend and web); from a statement line `bank.read` and `bank.reconcile` too |
| `receipt.void` | Void a receipt, which reverses its entry and restores the sales' balances (UC-SAL-010); since increment 10a-2 (designed 2026-11-27, built 2026-11-27, backend and web), void a returned cheque's record, which reverses the return's entry and applies the receipt again (UC-SAL-012), never by the return's author |
| `sale.approve` | Approve a sale (unused: no use case asks for it) |
| `sale.create` | Issue a sale invoice, which posts its entries, moves its stock and is sent to the certifier (UC-SAL-003); since slice 15a, create, change and cancel quotes (UC-SAL-022..024) and convert one into a sale (UC-SAL-003 A13) |
| `sale.read` | Read sales (UC-SAL-001, UC-SAL-002), the receivables balances on the customer list and page (UC-CLI-001, UC-CLI-002, increment 7b-1), and the receivables aged by customer (UC-SAL-006, increment 7b-2); since slice 15a, the quotes (UC-SAL-020, UC-SAL-021) and, with `receipt.read`, a customer's statement of account (UC-SAL-025) |
| `sale.review` | Review a sale (unused: no use case asks for it) |
| `sale.void` | Void a certified sale: its DTE is cancelled through the certifier and its entries and stock reversed (UC-SAL-004) |
| `sale_note.authorize` | Authorise or reject a sale's fiscal credit note, which posts it (UC-SAL-038, UC-SAL-039; slice 15d); never its requester (BR-SAL-002, BR-APR-002) |
| `sale_note.create` | Request a fiscal credit or debit note on a sale and withdraw one's own pending note (UC-SAL-036, UC-SAL-037, UC-SAL-040; slice 15d); the lists and pages need `sale.read`; a note's void needs `sale.void`, never its requester or its authoriser (BR-SAL-043) |
| `store_credit.post` | Apply RR.HH.'s return, which records one receipt per associate (UC-SAL-056; BR-SAL-048); never the person who emitted the batch, an administrator included (R-36); a bank form needs `bank.read` too (BR-SAL-018). Declared by `sales`. V270 build, track T-AR, slice A2 (designed 2026-12-14) |
| `store_credit.prepare` | Emit the month's batch for RR.HH., load its return and reconcile a held invoice (UC-SAL-053, UC-SAL-055, UC-SAL-057; BR-SAL-047, BR-SAL-048). Declared by `sales`. Slice A2 |

### SUP

| Code | Meaning |
|---|---|
| `employee.block` | Deactivate or reactivate an employee, with a reason (UC-SUP-015; slice 14b stage 4) |
| `employee.create` | Register an employee (UC-SUP-012; slice 14b stage 4); an Alta for a new CUI registers one (UC-PRL-100, V338 HR-1) |
| `employee.read` | Read employees with their bank details, the account number masked to its last four characters unless the reader also holds `employee.update` or `employee.verify` (UC-SUP-010, UC-SUP-011, BR-SUP-023), and an employee's code and name on a manual entry that names it (UC-JRN-003); slice 14b stage 4 |
| `employee.update` | Change an employee, its bank details included (UC-SUP-013; slice 14b stage 4); an Alta for a known employee, and the correction of an Alta's person or bank details, update one (UC-PRL-100, UC-PRL-104, V338 HR-1) |
| `employee.verify` | Verify an employee's bank details, never by whoever last set them nor by the employee's own user (UC-SUP-014, BR-SUP-023; slice 14b stage 4) |
| `expense_report.approve` | Approve or reject an employee advance's expense report, which posts its entry and settles the advance; not one the same person submitted (UC-PAY-044, UC-PAY-045, slice 14c-2; BR-APR-002, BR-PAY-047) |
| `expense_report.create` | Submit the expense report that settles an employee advance, for another person to approve (UC-PAY-043, slice 14c-2; BR-PAY-047) |
| `expense_report.void` | Void a posted expense report, not one the same person submitted; its advance is open again (UC-PAY-046, slice 14c-2; BR-APR-007) |
| `supplier.approve` | Give a supplier final approval, or reject it then (UC-SUP-006, UC-SUP-007) |
| `supplier.block` | Deactivate, block or reactivate a supplier (UC-SUP-008, UC-SUP-009); since slice T-SUP, with `supplier.update`, remove a supplier's document (UC-SUP-023, a stated exception to one code per action, as `purchase_order.approve_unlimited`: the service checks this second code) |
| `supplier.create` | Request a new supplier (UC-SUP-003) |
| `supplier.read` | Read suppliers and their approval history (UC-SUP-001, UC-SUP-002); since slice T-SUP, a supplier's documents with their download links (UC-SUP-020) |
| `supplier.review` | Validate a supplier, or reject it under review (UC-SUP-005, UC-SUP-007) |
| `supplier.update` | Change a supplier (UC-SUP-004); since slice T-SUP, attach a supplier's document (UC-SUP-021, UC-SUP-022) and, with `supplier.block`, remove one (UC-SUP-023) |

### TRE

`bank_account.create` and `bank_account.update` are new with UC-TRE (increment 5, 2026-11-21); the prototype has no bank-account master. `bank_movement.create` and `bank_movement.void` are new with increment 6a (2026-11-22); the prototype has no bank movement. Reading movements is `bank.read`. `bank.reconcile` and `bank.approve` (the prototype's `PROFILES27` L6774, L6775, enforced nowhere there) get their meaning with the design of increment 10a (2026-11-26, UC-TRE-009..025): `bank.reconcile` imports statements, matches, discards lines and closes a month; `bank.approve` reopens a closed month, never by the person who closed it (BR-TRE-012). A card settlement is recorded with `bank_movement.create` and voided with `bank_movement.void` (Claude's choice for the user: the treasurer records what the bank paid in, the finance manager voids it, as for a bank movement; no new codes). Holders do not change: `bank.reconcile` reaches `TESORERIA` (and `ADMIN`), `bank.approve` `FIN_GER` (and `ADMIN`), as seeded since increment 5; the reconciliation report is read with `bank.read` (`TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN`), not with `report.read`, so `CONTADOR` does not see it until the user grants it `bank.read`.

| Code | Meaning |
|---|---|
| `bank.approve` | Reopen a closed month's bank reconciliation, never one the person closed (UC-TRE-024, BR-TRE-012); with `bank.reconcile`, match book items alone that are not one document chain (UC-TRE-011 A5, BR-TRE-011; the user's decision of 2026-11-27): of the seeded profiles only `ADMIN` holds both, so `TESORERIA` makes chain matches only and `FIN_GER` none |
| `bank.read` | Read bank accounts (UC-TRE-001, UC-TRE-002), bank movements, bank statements and their reconciliation (UC-TRE-010, UC-TRE-014, UC-TRE-019..021), and card settlements (UC-TRE-016, UC-TRE-017). **Decided by the user on 2026-11-27** (security review of 10a, LOW-4): the reconciliation's book items show, to `bank.read` alone, the party a document names (supplier, customer or consumer) and its bank reference, and UC-TRE-021 lists every journal line on the bank's ledger account (concept, entry number, amount) without `supplier.read`, `customer.read` or `journal.read`. In the other direction, bank detail goes only with `bank.read`: a void refused by a closed reconciliation names its bank account and statement only to `bank.read` (`TRE_ENTRY_RECONCILED`, fix round of 10a) |
| `bank.reconcile` | Import a bank statement, match and unmatch its lines, discard lines and close a month's reconciliation (UC-TRE-009, UC-TRE-011, UC-TRE-013, UC-TRE-022, UC-TRE-023, UC-TRE-025); recording a movement or a card settlement from a statement line also needs it, and since 10a-2 a deposit correction (UC-POS-010 A1) or a cheque's return (UC-SAL-011 A1) recorded from one; since slice 14e it alone confirms a cash deposit in transit and voids its confirmation (UC-POS-021, UC-POS-022, never the deposit's author nor its session's cashier) and lists the company's deposits (UC-POS-023, as `cash.read` does) |
| `bank_account.create` | Register a bank account of the company (UC-TRE-003) |
| `bank_account.update` | Change a bank account or deactivate it (UC-TRE-004) |
| `bank_movement.create` | Record a bank movement of the company, which posts its entry (UC-TRE-007, and from a statement line UC-TRE-012); record a card settlement (UC-TRE-015) |
| `bank_movement.void` | Void a bank movement, which reverses its entry (UC-TRE-008); void a card settlement (UC-TRE-018) |
| `cash_flow_map.update` | Create and change the rubros of cash flow, and set or clear the rubro of an account (UC-TRE-028..031, BR-TRE-017; slice 18e, the user's approved list, 2026-12-08: `ADMIN`, `CONTADOR` and `FIN_GER`). Reading the rubros and the map, like the cash-flow statement itself, needs `report.read` (UC-TRE-026, UC-TRE-027, UC-FIN-011, UC-FIN-012) |
| `cash_flow_plan.read` | Read the cash-flow planning: the commitments, the moved expected dates and the minimum reserve (UC-TRE-036, UC-TRE-042), and the projected cash flow with its totals from every source (UC-REP-027, BR-TRE-024); a row behind a figure shows only with its document's own read code (slice 14g, decision 5: `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER`) |
| `cash_flow_plan.update` | Create, change and close commitments, move or clear an open item's expected date, and change the minimum reserve (UC-TRE-037..041, UC-TRE-043; slice 14g: `ADMIN`, `TESORERIA`, `FIN_GER`) |
| `petty_cash.configure` | Create a petty-cash fund, change it and close it (UC-TRE-034, UC-TRE-035; slice 14c-3; BR-TRE-019) |
| `petty_cash.read` | Read the petty-cash funds with their ledger balance and their vouchers (UC-TRE-032, UC-TRE-033, UC-PAY-049; slice 14c-3) |

Codes the prototype never had but the contract needs (tenant settings, exports) are added with their use cases in UC-ORG and UC-REP; the users and profiles codes are under AUTH.

## Seeded profiles

Defaults created for every new tenant. A company assigns these profiles to its users and does not edit them (user decision 2026-11-20, UC-AUTH-014); editing may come later as its own use case. The demo tenants get the eight profiles of the first table from `db/seeds/020_demo_profiles.sql`, which is kept in step with this file by hand, and the three sales profiles of the second table with the build of increment 7a. Source: `PROFILES27`, eight profiles, no later patch changes them; the sales profiles come from a later patch (V52 L6958-6960).

| Profile | Permissions |
|---|---|
| `ADMIN` | Every code in this registry, granted explicitly (see "Not ported"); `account.lookup` and `dimension.lookup` since 2026-12-21 (BR-AUTH-017), the seeds adding them with the rest |
| `COMPRAS_AUX` | `supplier.read`, `supplier.create`, `supplier.update`, `purchase_order.read`, `purchase_order.create`, `supplier_invoice.read`, `sat.read`, `sat.import`, `product.read`, `stock.read`, `stock_transfer.read`, `stock_transfer.create`, `stock_adjustment.read`, `stock_adjustment.create` |
| `COMPRAS_REV` | `supplier.read`, `supplier.review`, `purchase_order.read`, `purchase_order.review`, `purchase_order.cancel`, `supplier_invoice.read`, `supplier_invoice.review`, `sat.read`, `sat.import`, `sat.review`, `product.read`, `stock.read`, `stock_adjustment.read`, `stock_adjustment.create`, `stock_adjustment.approve` |
| `LOG_GER` | `supplier.read`, `supplier.approve`, `supplier.block`, `purchase_order.read`, `purchase_order.approve`, `purchase_order.cancel`, `supplier_invoice.read`, `supplier_invoice.approve`, `product.read`, `product.create`, `product.update`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `stock_transfer.create`, `stock_transfer.approve`, `item_class.create`, `item_class.update`, `stock_opening.create`, `stock_opening.void`, `account.read`, `product.import`, `stock_adjustment.read`, `stock_adjustment.create`, `stock_adjustment.approve` |
| `CONTADOR` | `journal.read`, `journal.create`, `journal.post`, `supplier.read`, `customer.read`, `purchase_order.read`, `supplier_invoice.read`, `supplier_invoice.post`, `sat.read`, `sat.import`, `sat.review`, `sat.post`, `dte_import.read`, `dte_import.create`, `report.read`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `payment.read`, `sale.read`, `sale.create`, `receipt.read`, `receipt.create`, `cash.read`, `cash.operate`, `stock_adjustment.read`, `stock_adjustment.create`, `exchange_rate.create` (slice 16a) |
| `TESORERIA` | `payment.read`, `payment.prepare`, `bank.read`, `bank.reconcile`, `bank_movement.create`, `account.read`, `dimension.read`, `supplier.read`, `customer.read`, `report.read`, `supplier_invoice.read`, `supplier_invoice.post`, `sale.read`, `receipt.read`, `receipt.create`, `receipt.return`, `cash.read`, `cash.operate` |
| `FIN_GER` | `sale_price.update`, `price_override.approve`, `price_override.read`, `payment.read`, `payment.approve`, `payment.void`, `journal.read`, `journal.review`, `journal.approve`, `bank.read`, `bank.approve`, `period.close`, `report.read`, `sat.read`, `sat.approve`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `bank_account.create`, `bank_account.update`, `bank_movement.create`, `bank_movement.void`, `purchase_order.read`, `supplier_invoice.read`, `supplier_invoice.void`, `sale.read`, `sale.void`, `receipt.read`, `receipt.void`, `receipt.return`, `cash.read`, `stock_adjustment.read`, `stock_adjustment.create`, `stock_adjustment.approve`, `exchange_rate.create` (slice 16a) |
| `AUDITOR` | `price_override.read`, `supplier.read`, `customer.read`, `purchase_order.read`, `journal.read`, `payment.read`, `bank.read`, `report.read`, `audit.read`, `sat.read`, `dte_import.read`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `supplier_invoice.read`, `sale.read`, `receipt.read`, `cash.read`, `approval_plan.read`, `stock_adjustment.read` |
| `COMPRAS_AUX` | `supplier.read`, `supplier.create`, `supplier.update`, `purchase_order.read`, `purchase_order.create`, `supplier_invoice.read`, `sat.read`, `sat.import`, `product.read`, `stock.read`, `stock_transfer.read`, `stock_transfer.create` |
| `COMPRAS_REV` | `supplier.read`, `supplier.review`, `purchase_order.read`, `purchase_order.review`, `purchase_order.cancel`, `supplier_invoice.read`, `supplier_invoice.review`, `sat.read`, `sat.import`, `sat.review`, `product.read`, `stock.read` |
| `LOG_GER` | `supplier.read`, `supplier.approve`, `supplier.block`, `purchase_order.read`, `purchase_order.approve`, `purchase_order.cancel`, `supplier_invoice.read`, `supplier_invoice.approve`, `product.read`, `product.create`, `product.update`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `stock_transfer.create`, `stock_transfer.approve`, `item_class.create`, `item_class.update`, `stock_opening.create`, `stock_opening.void`, `account.read` |
| `CONTADOR` | `journal.read`, `journal.create`, `journal.post`, `supplier.read`, `customer.read`, `purchase_order.read`, `supplier_invoice.read`, `supplier_invoice.post`, `sat.read`, `sat.import`, `sat.review`, `sat.post`, `dte_import.read`, `dte_import.create`, `report.read`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `payment.read`, `sale.read`, `sale.create`, `receipt.read`, `receipt.create`, `cash.read`, `cash.operate` |
| `TESORERIA` | `payment.read`, `payment.prepare`, `bank.read`, `bank.reconcile`, `bank_movement.create`, `account.read`, `dimension.read`, `supplier.read`, `customer.read`, `report.read`, `supplier_invoice.read`, `supplier_invoice.post`, `sale.read`, `receipt.read`, `receipt.create`, `receipt.return`, `cash.read`, `cash.operate`, `dte_import.read` (since slice T-SUP) |
| `FIN_GER` | `sale_price.update`, `price_override.approve`, `price_override.read`, `payment.read`, `payment.approve`, `payment.void`, `journal.read`, `journal.review`, `journal.approve`, `bank.read`, `bank.approve`, `period.close`, `report.read`, `sat.read`, `sat.approve`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `bank_account.create`, `bank_account.update`, `bank_movement.create`, `bank_movement.void`, `purchase_order.read`, `supplier_invoice.read`, `supplier_invoice.void`, `sale.read`, `sale.void`, `receipt.read`, `receipt.void`, `receipt.return`, `cash.read` |
| `AUDITOR` | `price_override.read`, `supplier.read`, `customer.read`, `purchase_order.read`, `journal.read`, `payment.read`, `bank.read`, `report.read`, `audit.read`, `sat.read`, `dte_import.read`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `supplier_invoice.read`, `sale.read`, `receipt.read`, `cash.read`, `approval_plan.read` |
| `LOG_GER` | `supplier.read`, `supplier.approve`, `supplier.block`, `purchase_order.read`, `purchase_order.approve`, `purchase_order.cancel`, `supplier_invoice.read`, `supplier_invoice.approve`, `product.read`, `product.create`, `product.update`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `stock_transfer.create`, `stock_transfer.approve`, `item_class.create`, `item_class.update` |
| `CONTADOR` | `journal.read`, `journal.create`, `journal.post`, `supplier.read`, `customer.read`, `purchase_order.read`, `supplier_invoice.read`, `supplier_invoice.post`, `sat.read`, `sat.import`, `sat.review`, `sat.post`, `dte_import.read`, `dte_import.create`, `report.read`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `payment.read`, `sale.read`, `sale.create`, `receipt.read`, `receipt.create`, `cash.read`, `cash.operate`, `budget.read`, `budget.prepare`, `cash_flow_map.update`, `store_credit.read` |
| `TESORERIA` | `payment.read`, `payment.prepare`, `bank.read`, `bank.reconcile`, `bank_movement.create`, `account.read`, `dimension.read`, `supplier.read`, `customer.read`, `report.read`, `supplier_invoice.read`, `supplier_invoice.post`, `sale.read`, `receipt.read`, `receipt.create`, `receipt.return`, `cash.read`, `cash.operate`, `store_credit.read` |
| `FIN_GER` | `sale_price.update`, `price_override.approve`, `price_override.read`, `payment.read`, `payment.approve`, `payment.void`, `journal.read`, `journal.review`, `journal.approve`, `bank.read`, `bank.approve`, `period.close`, `report.read`, `sat.read`, `sat.approve`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `bank_account.create`, `bank_account.update`, `bank_movement.create`, `bank_movement.void`, `purchase_order.read`, `supplier_invoice.read`, `supplier_invoice.void`, `sale.read`, `sale.void`, `receipt.read`, `receipt.void`, `receipt.return`, `cash.read`, `budget.read`, `budget.approve`, `cash_flow_map.update`, `store_credit.read`, `store_credit_matrix.approve` |
| `AUDITOR` | `price_override.read`, `supplier.read`, `customer.read`, `purchase_order.read`, `journal.read`, `payment.read`, `bank.read`, `report.read`, `audit.read`, `sat.read`, `dte_import.read`, `product.read`, `stock.read`, `stock_cost.read`, `stock_transfer.read`, `supplier_invoice.read`, `sale.read`, `receipt.read`, `cash.read`, `approval_plan.read`, `budget.read`, `store_credit.read` |

Added by a later prototype patch (V52 L6958-6960), and in BR-APR-005's list since the user widened it on 2026-11-24; **confirmed** by the user with the increment 7a list (2026-11-24: "seeded profiles VENTAS_AUX, VENTAS_REV, COM_GER with three demo users per company"), as the prototype has them with the codes renamed, and seeded with the build of increment 7a (`db/seeds/020_demo_profiles.sql`, three sales users per demo company in `030_demo_users.sql`). The `sale.*` codes are declared by the `sales` module since the build of increment 7b-1 (2026-11-25).

| Profile | Permissions |
|---|---|
| `VENTAS_AUX` | `customer.read`, `customer.create`, `customer.update`, `account.read`, `dimension.read`, `product.read`, `stock.read`, `sale.create`, `sale.read`, `cash.operate` |
| `VENTAS_REV` | `customer.read`, `customer.review`, `sale.read`, `sale.review` |
| `COM_GER` | `customer.read`, `customer.approve`, `customer.block`, `sale.read`, `sale.approve`, `price_override.read`, `store_credit.read`, `store_credit_matrix.prepare`, `store_credit.prepare` (slice A2) (`price_override.approve` until slice 15b, D8) |

Added with increment 7d (the user's decision, 2026-11-26), not in the prototype's RBAC (`PROFILES27` has no till code; its legacy role CAJERO held `pos`, `ver` and `caja`, L623-627); seeded with the build of 7d (`db/seeds/020_demo_profiles.sql`, one cashier user per demo company in `030_demo_users.sql`):

| Profile | Permissions |
|---|---|
| `CAJERO` | `cash.operate`, `sale.create`, `sale.read`, `customer.read`, `product.read`, `stock.read`, `account.lookup`, `dimension.lookup`, `receipt.create`, `receipt.read`, `stock_adjustment.read`, `stock_adjustment.create` (2026-12-21, BR-AUTH-017: `account.read` and `dimension.read` replaced by the lookup codes; the user's grant of 2026-11-26, U-2026-11-26-1, revised) |

Added with slice 15b (D8, the user's decision 2026-12-10; c-101 a), not in the prototype's RBAC; seeded with stage 0 (`db/seeds/020_demo_profiles.sql`; the practice company's `supervisor4@example.test` moved to it from `COM_GER`, and the first company's `supervisor@example.test` in `030_demo_users.sql`). Supervisors are company-wide: no branch scope exists. It reviews another person's close (UC-POS-007), voids another person's deposit (UC-POS-006), corrects a closed session's deposit (UC-POS-010) and co-signs a price or a discount at the seller's screen (UC-AUTH-015), all by codes it holds; no new code. `COM_GER` loses `price_override.approve`, which it held from slice 12d until 15b, and keeps `price_override.read`:

| Profile | Permissions |
|---|---|
| `SUPERVISOR_TIENDA` | `cash.read`, `cash.operate`, `price_override.approve`, `price_override.read`, `sale.read`, `receipt.read`, `customer.read`, `product.read`, `stock.read`, `account.lookup`, `dimension.lookup` (2026-12-21, BR-AUTH-017: `account.read` and `dimension.read` replaced by the lookup codes; 15b D8 revised for the supervisor) |

The customer codes (UC-CLI-001..009, designed with increment 7a on 2026-11-24): `customer.create` and `customer.update` with `VENTAS_AUX`, `customer.review` with `VENTAS_REV`, `customer.approve` and `customer.block` with `COM_GER`, as in the prototype (and `ADMIN`); The tray "Aprobación de clientes" (menu entry and routes, a screen decision of 2026-12-21: UC-CLI-001 A5) opens for `customer.review`, `customer.approve` or `customer.create`, so it reaches `ADMIN`, `VENTAS_AUX`, `VENTAS_REV` and `COM_GER` and no longer `AUDITOR`, `CAJERO`, `CONTADOR`, `OPE_JEF`, `RRHH`, `SUPERVISOR_TIENDA` or `TESORERIA`, which keep `customer.read` and the list; the data is not protected by it. `customer.read` reaches, besides those three and `ADMIN`, `CONTADOR`, `TESORERIA` and `AUDITOR`, as `supplier.read` does (not `FIN_GER`, which `supplier.read` does not reach either). Seeded with the build of increment 7a (2026-11-24). The segregation of duties of BR-APR-002 still binds: an `ADMIN` who requested a customer cannot validate or approve it, and whoever reactivates a blocked customer submits its new round. `VENTAS_AUX` also holds `account.read` and `dimension.read` (user decision 2026-11-24, after the design of 7a), so the sales assistant gives a customer its own accounts and dimensions, as `COMPRAS_AUX` gives a supplier its accounts; the customer dialog offers them only to who may read them.

The `account.*` codes (UC-COA) reach `ADMIN` through "every code"; `account.create` (UC-COA-005) is seeded for `ADMIN` only (user decision 2026-11-20). The prototype gives no guidance for the other profiles. `AUDITOR` reads the chart (confirmed 2026-11-16, seeded: it is the demo's read-only user); `CONTADOR` and `FIN_GER` read it too (confirmed 2026-11-18, seeded):

| Profile | Adds | Status |
|---|---|---|
| `AUDITOR` | `account.read` | Confirmed 2026-11-16 |
| `CONTADOR` | `account.read` | Confirmed 2026-11-18; `account.update` and `account.create` stay with `ADMIN` only (user decision 2026-11-20) |
| `FIN_GER` | `account.read` | Confirmed 2026-11-18 |
| `COMPRAS_AUX` | `account.read` | Confirmed 2026-11-21: the buyer gives a supplier its accounts (UC-SUP-003, UC-SUP-004; BR-SUP-006) |
| `VENTAS_AUX` | `account.read` | Confirmed 2026-11-24: the sales assistant gives a customer its accounts (UC-CLI-003, UC-CLI-004; BR-CLI-012) |
| `CAJERO`, `SUPERVISOR_TIENDA` | `account.lookup` (not `account.read`) | User, 2026-12-21 (register GEN-8): the counter's preview, the cash close and the adjustment form read UC-COA-010; the chart and the system accounts are not theirs. It revises the user's grant of `account.read` to `CAJERO` of 2026-11-26 (U-2026-11-26-1) and 15b D8's for the supervisor. A database seeded before keeps the old rows (`db/seeds/020_demo_profiles.sql` only adds): recreate it, or remove the grants in stage 2 |

The `user.*` and `profile.read` codes (UC-AUTH-005..009, UC-AUTH-014) go to `ADMIN` only (user decision 2026-11-20, seeded). `audit.read` stays with `ADMIN` and `AUDITOR`.

The `dimension.*` codes (UC-DIM, user decision 2026-11-20 with increment 2): `dimension.read` goes to `ADMIN`, `CONTADOR`, `FIN_GER` and `AUDITOR` (`CONTADOR` posts, and a line on an account that requires a dimension needs a value picked from the list), and since 2026-11-24 to `VENTAS_AUX` (a customer's default dimensions, UC-CLI-003), and `dimension.create`, `dimension.update` and `dimension.delete` to `ADMIN` only. Seeded. Since 2026-12-21 (BR-AUTH-017, register GEN-8) `CAJERO` and `SUPERVISOR_TIENDA` hold `dimension.lookup` instead of `dimension.read`: the branch of "Abrir caja", the dimension pickers of the counter, the close, the adjustment form and the quote form read UC-DIM-005, and the dimension screen is not theirs.

**The item card (slice 12a-2, designed 2026-12-03, stage 1 built the same day):** no new code. Naming a product's main supplier needs `supplier.read` besides `product.create` or `product.update` (UC-INV-004 E9, UC-INV-005 E11: who cannot see suppliers cannot probe their ids), and the product's answers carry its main supplier only for `supplier.read` (`mainSupplier` `null` otherwise, UC-INV-002 A3), as a sale names its bank account only for `bank.read`; `LOG_GER` and `ADMIN` hold it. A product's purchase history (UC-INV-015, stage 3) needs `supplier_invoice.read` with `product.read`, and shows each line's unit cost without IVA without `stock_cost.read`: it is the invoice's own price, which `supplier_invoice.read` already shows on the invoice (`COMPRAS_AUX` and `COMPRAS_REV` read it, as they read the invoices), not the stock's average cost. Claude's choices, for the user.

The price code (slice 12d, c-64 a, the user's approved list of 2026-12-07; seeded with stage 1): `sale_price.update` goes to `ADMIN` and `FIN_GER`, the profiles V136's `PRICE67` lets set prices (`canEdit` L15362). It covers every price: a branch's price, the base and tier prices (which leave `product.update`, UC-INV-005 as revised), a new product's first prices (UC-INV-004: `LOG_GER` still creates products, which start at 0, "Sin precio", until a holder prices them) and each segment's discount rate. The price list, the history and the settings are read with `product.read`, the costs and margins in them with `stock_cost.read`.

The co-signature codes (slice 12d stage 3, the user's approved list of 2026-12-07, decision 2; seeded): `price_override.approve` went to `ADMIN`, `FIN_GER` and `COM_GER` until slice 15b, which gives it to "Supervisor de tienda" (`SUPERVISOR_TIENDA`, c-101 a) and takes it from `COM_GER` (D8, the user's decision 2026-12-10); `price_override.read` to `ADMIN`, `FIN_GER`, `AUDITOR`, `COM_GER` and whoever holds `.approve`. The requester of a co-signature needs `sale.create` (the purpose's code, UC-AUTH-015), and a sale shows who authorised its prices and discount to `sale.read` (UC-SAL-002).

The stock adjustment codes (slice 17-adj, designed 2026-12-08; the approved T-INV list, decision 1 of the user 2026-12-08; seeded with the design): `stock_adjustment.read` to `ADMIN`, `LOG_GER`, `COMPRAS_AUX`, `COMPRAS_REV`, `CAJERO`, `CONTADOR`, `FIN_GER` and `AUDITOR`; `stock_adjustment.create` to the same but `AUDITOR` (V231 L27562); `stock_adjustment.approve` to `ADMIN`, `LOG_GER`, `FIN_GER` and `COMPRAS_REV`. `COMPRAS_REV` gains no `stock_cost.read`: it sees an adjustment's values and average costs on that adjustment only (BR-INV-030), and nothing of costs elsewhere. A requester never decides its own adjustment (BR-APR-002).

The item import's code (slice 12g, the approved T-INV list of 2026-12-08, BR-INV-033; seeded with stage 1): `product.import` goes to `ADMIN` and `LOG_GER`, who already create products and catalogue nodes. It stands alone: the import creates the families and subfamilies its rows name without `item_class.create` (both its holders have that code too), names no account (so no `item_account.update`) and no price (every product starts "Sin precio", so no `sale_price.update`).

The catalogue codes (UC-INV-012..014, user decision 2026-12-01, slice 12a; built with stage 1, seeded): `item_class.create` and `item_class.update` go to `ADMIN` and `LOG_GER`; `item_account.update` goes to `ADMIN` only, like the system accounts and `account.create` (user decision 2026-11-20, increment 1: the accountant keeps neither). The catalogue is read with `product.read`.

The inventory codes (UC-INV, user decision 2026-11-21 with increment 5): `product.read` and `stock.read` go to `ADMIN`, `LOG_GER`, `COMPRAS_AUX`, `COMPRAS_REV`, `CONTADOR`, `FIN_GER` and `AUDITOR`, and since 2026-11-25 to `VENTAS_AUX` (the sale's pickers, UC-SAL-003); `stock_cost.read` (average cost and value) to `ADMIN`, `LOG_GER`, `CONTADOR`, `FIN_GER` and `AUDITOR`, not to the purchasing profiles; `stock_transfer.read` to the same but `COMPRAS_REV`; `stock_transfer.create` to `ADMIN`, `LOG_GER` and `COMPRAS_AUX`; `product.create`, `product.update` and `stock_transfer.approve` to `ADMIN` and `LOG_GER`. The inventory book needs `report.read`. Seeded. The segregation of duties of BR-APR-002 still binds: a `LOG_GER` or `ADMIN` user who requested a transfer cannot authorise it. The opening-load codes (slice 12f, the list approved by the user 2026-12-07, the §5d default and decision 2): `stock_opening.create` and `stock_opening.void` to `ADMIN` and `LOG_GER`, the holders of product edit; with them `LOG_GER` gains `account.read` (decision 3: the counter account's picker reads the chart; read only, as `TESORERIA` and `VENTAS_AUX` hold it; `CAJERO` held it until 2026-12-21 and now holds `account.lookup`; moving `LOG_GER` to the lookups is backlog B-056). The cost centre of a load is offered only to holders of `dimension.read`, as a purchase order's; `LOG_GER` leaves it empty.

`bank_account.create` and `bank_account.update` (UC-TRE, user decision 2026-11-21 with increment 5) go to `ADMIN` and `FIN_GER`; `bank.read` already reaches `TESORERIA`, `FIN_GER`, `AUDITOR` and `ADMIN`. Seeded. `bank_movement.create` (UC-TRE-007, user decision 2026-11-22 with increment 6a) goes to `ADMIN`, `TESORERIA` and `FIN_GER`, and `bank_movement.void` (UC-TRE-008) to `ADMIN` and `FIN_GER`, so a treasurer's movement is voided by someone else; `TESORERIA` gains `account.read` and `dimension.read` for the movement's form (the other account and its dimensions). Seeded.

The purchase-order codes (UC-PUR, user decision 2026-11-23 with increment 6b): `purchase_order.read` goes to `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER` (as in the prototype) and now also `CONTADOR`, `FIN_GER` and `AUDITOR`; `purchase_order.create` stays with `COMPRAS_AUX`, `purchase_order.review` with `COMPRAS_REV`, `purchase_order.approve` with `LOG_GER`; the new `purchase_order.approve_unlimited` (level 3, above Q25,000.00, BR-PUR-001) goes to `ADMIN` only, where the prototype checked the ADMIN profile; the new `purchase_order.cancel` goes to `ADMIN`, `COMPRAS_REV` and `LOG_GER`. `ADMIN` holds every code. Seeded with the build of increment 6b (`db/seeds/020_demo_profiles.sql` is updated then). The segregation of duties of BR-APR-002 still binds: an `ADMIN` who submitted an order cannot review, authorise or reject it, and a reviewer cannot authorise or reject at authorisation what they reviewed (BR-PUR-002).

The supplier-invoice and payables codes (UC-PAY-001..005, UC-PUR-010; user decision 2026-11-23 with increment 6c-1): `supplier_invoice.read` reaches, besides `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER` and `CONTADOR` (as in the prototype), also `TESORERIA` (it pays the invoices in 6c-2), `FIN_GER` and `AUDITOR`; `supplier_invoice.post` stays with `CONTADOR` (and `ADMIN`); the new `supplier_invoice.void` goes to `FIN_GER` and `ADMIN`, not to `CONTADOR`, so an invoice the accountant records is voided by someone else (the stance of `bank_movement.void`); `payment.read`, which reads the payables aging, gains `CONTADOR` (it already reaches `TESORERIA`, `FIN_GER` and `AUDITOR`). Seeded with the build of increment 6c-1 (`db/seeds/020_demo_profiles.sql`). `supplier_invoice.review` and `supplier_invoice.approve` keep their prototype grants (`COMPRAS_REV`, `LOG_GER`); `supplier_invoice.review` grants nothing, `supplier_invoice.approve` grants UC-PAY-012 and UC-PAY-013 since slice 12c (to `LOG_GER` and `ADMIN`).

The supplier-payment codes (UC-PAY-006..011, designed with increment 6c-2 on 2026-11-23, built the same day): `payment.prepare` stays with `TESORERIA` and `payment.approve` with `FIN_GER`, as in the prototype (and `ADMIN`); the new `payment.void` goes to `FIN_GER` and `ADMIN`, not to `TESORERIA`, so a payment the treasurer prepared is voided by someone else (the stance of `bank_movement.void` and `supplier_invoice.void`); `payment.read` keeps its five profiles. `ADMIN` holds both `payment.prepare` and `payment.approve`; the engine's segregation still bars it from approving or rejecting a payment it prepared (BR-APR-002). No other grant is needed: the payment's page reads suppliers, invoices and bank accounts with `supplier.read`, `supplier_invoice.read` and `bank.read`, which `TESORERIA` holds. Seeded with the build of increment 6c-2 (`db/seeds/020_demo_profiles.sql`).

The sale codes (UC-SAL-001..005, user decision 2026-11-24 with the 7b proposal, designed with increment 7b-1): `sale.create` stays with `VENTAS_AUX` and gains `CONTADOR` (and `ADMIN`); the new `sale.void` goes to `FIN_GER` and `ADMIN`, not to the issuers, so a sale is voided by someone else (the stance of `supplier_invoice.void`); `sale.read` keeps `VENTAS_AUX`, `VENTAS_REV` and `COM_GER` and gains `CONTADOR`, `TESORERIA`, `FIN_GER` and `AUDITOR`. The sales book is read with `report.read`. Seeded with the build of 7b-1 (`db/seeds/020_demo_profiles.sql`). `sale.review` and `sale.approve` keep their prototype grants (`VENTAS_REV`, `COM_GER`) and grant nothing.

The issue page's pickers read the readers' own endpoints (UC-SAL-003). **Decided by the user on 2026-11-25:** `VENTAS_AUX` gains `product.read` (the products and their tiers) and `stock.read` (the stock per branch as a hint), seeded with the build of 7b-1. `bank.read` stays with `TESORERIA`, `FIN_GER`, `AUDITOR` and `ADMIN`: the cash sales of `VENTAS_AUX` and `CONTADOR` go to the cash account (the `CASH` role's) only, and the treasurer moves the cash to the bank by a bank movement (from 7d: the cashier deposits a session's cash from the session, UC-POS-004, the only route: a bank movement may no longer post against the cash account, BR-TRE-005 as revised by the user 2026-11-26). A cash sale received on a bank account needs `bank.read` besides `sale.create`, decided on the server (UC-SAL-003 E17: `403 AUTH_FORBIDDEN` with `params.permission` `bank.read`). **Decided by the user on 2026-11-25:** the sale's answers name that bank account (`receivedIn.bankAccount`) only for `bank.read`; other `sale.read` holders see that it was received on a bank account, not which (UC-SAL-001, UC-SAL-002, TC-SAL-002-05).

The receipt codes (UC-SAL-007..010, user decision 2026-11-25 with the 7b-2 list, designed with increment 7b-2): `receipt.read` goes to `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER` and `AUDITOR`; `receipt.create` to `ADMIN`, `TESORERIA` and `CONTADOR`; `receipt.void` to `ADMIN` and `FIN_GER`, not to the recorders, so a receipt is voided by someone else (the stance of `payment.void`). The sales profiles (`VENTAS_AUX`, `VENTAS_REV`, `COM_GER`) get none: they see each sale's balance and the aging (`sale.read`), not the receipts. The receivables aging (UC-SAL-006) is read with `sale.read`. A receipt into a bank account needs `bank.read` besides `receipt.create` (UC-SAL-009 E4), which `TESORERIA` holds and `CONTADOR` does not, so the accountant records cash receipts only, as its cash sales (the user's decision of 2026-11-25 for UC-SAL-003 E17); no other grant is needed for the receipt page (`customer.read` and `sale.read` reach both). Seeded with the build of 7b-2 (`db/seeds/020_demo_profiles.sql`, 2026-11-25). **Decided by the user on 2026-11-25:** as a sale's, a receipt's answers name its bank account (`bankAccount`) only for `bank.read`; other `receipt.read` holders (`CONTADOR`) see its form, not which account (UC-SAL-007, UC-SAL-008, TC-SAL-008-05). **Assumed grants (security review L2, 2026-11-25):** `receipt.create` and `receipt.void` assume `sale.read` and `receipt.read`: their answers and their refusals' params carry the sales' balances and totals (`SAL_RECEIPT_ABOVE_BALANCE`, `SAL_HAS_COLLECTIONS`) and the receipt itself, so a profile holding either holds those two as well (every seeded one does). **Whoever recorded a receipt cannot void it** (BR-APR-007, the user's decision 2026-11-25), even holding both `receipt.create` and `receipt.void` (`ADMIN`); the same holds for `sale.void` and the sale's issuer, `supplier_invoice.void`, `payment.void`, `bank_movement.void` (`FIN_GER` holds `bank_movement.create` too) and `journal.void` (UC-SAL-004, UC-SAL-010, UC-PAY-004, UC-PAY-010, UC-TRE-008, UC-JRN-004). **Returned cheques** (designed with increment 10a-2, 2026-11-27, the user's approved list): `receipt.return` goes to `TESORERIA`, `FIN_GER` and `ADMIN`; the two profile rows above carry it from the design, and `db/seeds/020_demo_profiles.sql` grants it since the build of stage 2 (2026-11-27). A return is recorded by any holder, the receipt's own recorder included (it raises what the customer owes); its void needs `receipt.void` and is never done by the return's author (BR-APR-007, UC-SAL-012). A deposit correction (UC-POS-010, UC-POS-011) needs no new code: `cash.read` with `cash.operate`, never the session's cashier.

The received-DTE codes (UC-INT-001..006, designed with increment 10b on 2026-11-27, the user's approved list, and built 2026-11-27/28): `dte_import.read` goes to `CONTADOR`, `AUDITOR` and `ADMIN`, `dte_import.create` to `CONTADOR` and `ADMIN`; the two profile rows above carry them from the design, and `db/seeds/020_demo_profiles.sql` grants them since stage 1. The purchasing profiles keep their unused `sat.*` codes and get none of these: the import records invoices, which is the accountant's (`supplier_invoice.post`). A row recorded from the import is voided like any invoice, by `supplier_invoice.void` (`FIN_GER`, `ADMIN`), never by its recorder (BR-APR-007).

The exchange-rate code (UC-INT-010, slice 16a, the approved list `16-v231.md`, seeded with the slice on 2026-12-11): `exchange_rate.create` goes to `ADMIN` through "every code", and to `CONTADOR` and `FIN_GER`. The rates are read by any session (UC-INT-009), so no read code exists.

The cash-session codes (UC-POS-001..006, the user's decision 2026-11-26 with the 7d list; seeded with the build of 7d, 2026-11-26: the grants in the tables above and `CAJERO` are in `db/seeds/020_demo_profiles.sql`, the cashiers `cajero@example.test` and `cajero2@example.test` in `030_demo_users.sql`): `cash.read` goes to `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER` and `AUDITOR`; `cash.operate` to the new `CAJERO`, and to `VENTAS_AUX`, `CONTADOR` and `ADMIN`, who take cash today, and to `TESORERIA` (the user's decision 2026-11-26, so the treasurer records cash receipts through its own session). A deposit of another person's session is voided by a holder of both `cash.read` and `cash.operate` (`TESORERIA`, `CONTADOR`, `ADMIN`), never its author (UC-POS-006, BR-APR-007). `CAJERO` holds what the counter's pickers and the sale need (`sale.create`, `sale.read`, `customer.read`, `product.read`, `stock.read`, and since 2026-12-21 (BR-AUTH-017) `account.lookup` for the entry's preview and the dimensions the sales account proposes, and `dimension.lookup`, which replaced the `account.read` and `dimension.read` it held from 7d). **Claude's choice, for the user:** `CAJERO` also holds `receipt.create`, so a customer paying an invoice in cash at the counter is collected into the drawer (the prototype gated its receipt with the legacy `caja`, which CAJERO held, L1898), and `receipt.read`, which `receipt.create` assumes (the assumed grants above); without `bank.read` the cashier records cash receipts only (UC-SAL-009 E4). Since 7d a cash sale in Caja or by card, and a cash receipt, need the author's open session (BR-POS-004), so `TESORERIA` records its cash receipts through its own open session (it holds `cash.operate` since the user's decision of 2026-11-26). A deposit from a session names a bank account from the list the server gives the session's cashier, without `bank.read` (UC-POS-004, BR-POS-002). **Fix round of 7d (2026-11-26):** `cash.configure` is new, for `ADMIN` only (seeded in `020_demo_profiles.sql`): a code of its own rather than `account.update` (UseCase-POS.md, UC-POS-009 "Description"). A close above the company's limit is reviewed by a holder of `cash.read` and `cash.operate` who neither opened nor counted the session (UC-POS-007, BR-POS-007), the same profiles that void another person's deposit. The administrator holds every code; BR-APR-007 still bars the cashier who issued a sale or recorded a receipt from voiding it.

`company.export` (UC-ORG-005..007, slice 23d, decided under the standing decision of 2026-12-11) goes to `ADMIN` only, through "every code": the company's own data leaves the system, so which profile may hold the code is a decision of the company (BR-ORG-004). Seeded (`db/seeds/020_demo_profiles.sql`). `company.update` (UC-ORG-002..004, slice 23a, the user's decision 2026-12-07) goes to `ADMIN` only, through "every code"; the profile and its establishments are read by any session (UC-ORG-001), each establishment's branches only with `dimension.read`. Seeded (`db/seeds/020_demo_profiles.sql`).

`audit.export` (UC-AUD-003, slice 23a, the user's decision 2026-12-07) goes to `ADMIN` only, through "every code", until a company may build its own profiles (slice 23b); `AUDITOR` keeps `audit.read` without it. Seeded (`db/seeds/020_demo_profiles.sql`).

`approval_plan.read` (UC-APR-001, slice 23a, the user's decision 2026-12-07) goes to `ADMIN`, through "every code", and to `AUDITOR`, who checks the controls. Seeded (`db/seeds/020_demo_profiles.sql`).

`numbering.read` (UC-NUM-001, user decision 2026-11-18) goes to `ADMIN`, `CONTADOR`, `FIN_GER` and `AUDITOR`, and is seeded.

The journal and period codes (UC-JRN, UC-PER) of the first ledger slice: `journal.void`, `period.open`, `period.read` and `period.reopen` are new (the prototype had no manual void, and its single `cerrar` permission closed and reopened). The assignment below was confirmed on 2026-11-18 and is seeded:

| Profile | Adds | Status |
|---|---|---|
| `CONTADOR` | `period.read` (it already holds `journal.read`, `journal.create` and `journal.post`) | Confirmed 2026-11-18 |
| `FIN_GER` | `period.read`, `period.open`, `period.reopen`, `journal.void` (it already holds `period.close`) | Confirmed 2026-11-18 |
| `AUDITOR` | `period.read` | Confirmed 2026-11-18 |

`journal.create`, `journal.review` and `journal.approve` are not used by any use case until drafts and approvals exist (BR-JRN-006, UC-APR).

The fixed-asset codes (UC-AST, the user's approved 19 list, decision 8, 2026-12-07; built and seeded with slice 19a stage 1). `depreciation.post` (ADMIN, CONTADOR) and `depreciation.void` (ADMIN, FIN_GER) come with the depreciation, stage 4:

| Profile | Adds | Status |
|---|---|---|
| `CONTADOR` | `fixed_asset.read`, `fixed_asset.update`, `fixed_asset.import` | Confirmed 2026-12-07 |
| `FIN_GER` | `fixed_asset.read` | Confirmed 2026-12-07 |
| `LOG_GER` | `fixed_asset.read` | Confirmed 2026-12-07 |
| `AUDITOR` | `fixed_asset.read` | Confirmed 2026-12-07 |

The movement's code (the user's approved 19b list, decision 1, 2026-12-08; slice 19b stage 1): one code to request and to decide, the requester never deciding (BR-APR-002):

| Profile | Adds | Status |
|---|---|---|
| `CONTADOR` | `fixed_asset.move` | Confirmed 2026-12-08 |
| `FIN_GER` | `fixed_asset.move` | Confirmed 2026-12-08 |

The ISR withholding codes (the 14a list approved by the user 2026-12-07, decision 4; R-23 c of 2026-12-08): `isr_withholding.update` goes to `CONTADOR` and `ADMIN`; the payment to SAT reuses `payment.read`, `payment.prepare`, `payment.approve` and `payment.void` (BR-PAY-027), so the same profiles prepare, approve and void it and the auditor and the accountant read it; `payment_reference.update` goes to `TESORERIA`, `CONTADOR` and `ADMIN`. The completer of a reference may be the payment's preparer (the reference is not a decision on the payment). Seeded with slice 14a (`db/seeds/020_demo_profiles.sql`).

| Profile | Adds | Status |
|---|---|---|
| `CONTADOR` | `isr_withholding.update`, `payment_reference.update` | Confirmed 2026-12-07 and 2026-12-08 |
| `TESORERIA` | `payment_reference.update` | Confirmed 2026-12-08 |

The employee record's codes (slice 14b stage 4, the 14-rest list's build stage 4, taken under the user's standing decision of 2026-12-11): `employee.create` and `employee.update` to `CONTADOR`; `employee.verify` and `employee.block` to `FIN_GER`, so the person who sets the details and the one who verifies them are of two profiles (the database still refuses a verifier who set them, BR-SUP-023, `ADMIN` included); `employee.read` to `TESORERIA`, `CONTADOR`, `FIN_GER` and `AUDITOR`; all five to `ADMIN`. Seeded with the stage (`db/seeds/020_demo_profiles.sql`).

| Profile | Adds | Status |
|---|---|---|
| `CONTADOR` | `employee.read`, `employee.create`, `employee.update` | Provisional (standing decision of 2026-12-11, to report) |
| `FIN_GER` | `employee.read`, `employee.verify`, `employee.block` | Provisional (standing decision of 2026-12-11, to report) |
| `TESORERIA` | `employee.read` | Provisional (standing decision of 2026-12-11, to report) |
| `AUDITOR` | `employee.read` | Provisional (standing decision of 2026-12-11, to report) |

The payroll and billing codes (slices 20 and 21, the 20-21 list's decision 19, taken under the user's standing decision of 2026-12-11; seeded with stage 20a, `db/seeds/020_demo_profiles.sql`). Two new profiles: `RRHH` (human resources: files, salaries, attendance, runs) and `OPE_JEF` (jefatura de operaciones: validates the novedades and records the customers' extra services; it sees no salary). Gerencia is `FIN_GER`. `RRHH` also gets `employee.read`, `employee.create` and `employee.update`, so human resources register the employee a file names (a choice of stage 20a; `employee.verify` stays with `FIN_GER`). Three different people acted on every run in slice 20d (BR-PRL-030): `RRHH` prepares, `OPE_JEF` validates the novedades, `FIN_GER` approves. From T-PRL P1 (R-39, R-48; built 2026-12-14) `RRHH` prepares, `CONTADOR` reviews (`payroll.review`) and closes (`payroll.close`), `FIN_GER` approves, `TESORERIA` pays, and the payer is none of the four earlier people (BR-PRL-040); `OPE_JEF` keeps the period's novedades validation (guards).

| Profile | Permissions | Status |
|---|---|---|
| `RRHH` (new) | `payroll.read`, `payroll.settings`, `payroll.employee`, `payroll.attendance`, `payroll.prepare`, `employee.read`, `employee.create`, `employee.update`, `customer.read`, `dimension.read`, `store_credit.read` | Provisional (standing decision of 2026-12-11, to report) |
| `OPE_JEF` (new) | `payroll.validate`, `billing.read`, `billing.prepare`, `customer.read` | Provisional (standing decision of 2026-12-11, to report) |
| `FIN_GER` | adds `payroll.read`, `payroll.approve`, `payroll.void`; and, T-PRL P3 (designed 2026-12-14, seeded in `020_demo_profiles.sql`; N-37), `payroll_change.approve`; and, T-PRL-RUN RUN-5 (designed 2026-12-20), `payroll.payment_control` | Provisional (standing decision of 2026-12-11, to report) |
| `TESORERIA` | adds `payroll.pay` | Provisional (standing decision of 2026-12-11, to report) |
| `CONTADOR` | adds `payroll.read`, `billing.read`; and, T-PRL P1 (built 2026-12-14, seeded in `020_demo_profiles.sql`; R-39, V270: the accountant reviews and closes), `payroll.review` (the close permission, retired 2026-12-19, V338:Q5, is not granted; the accountant also answers held cases, UC-PRL-077), and, T-PRL-RUN RUN-5 (designed 2026-12-20), `payroll.payment_control` | Provisional (standing decision of 2026-12-11, to report; T-PRL list, to confirm) |
| `AUDITOR` | adds `payroll.read`, `billing.read`; and, T-PRL-RUN RUN-5 (designed 2026-12-20), `payroll.payment_control` | Provisional (standing decision of 2026-12-11, to report) |
| `VENTAS_AUX` | adds `billing.read`, `billing.prepare`, `billing.emit` | Provisional (standing decision of 2026-12-11, to report) |
| `VENTAS_REV` | adds `billing.read`, `billing.review` | Provisional (standing decision of 2026-12-11, to report) |
| `COM_GER` | adds `billing.read` | Provisional (standing decision of 2026-12-11, to report) |
| `ADMIN` | every `payroll.*` and `billing.*` code (the close permission, retired 2026-12-19, V338:Q5, is no longer granted); and, T-PRL P3, `payroll_change.approve` (named apart: its prefix is not `payroll.`); `payroll.payment_control` is among the `payroll.*` codes from T-PRL-RUN RUN-5 (designed 2026-12-20) | Provisional (standing decision of 2026-12-11, to report) |
The advances' codes (slice 14c-1, the 14-rest list's build stage 5, decision 7, taken under the user's standing decision of 2026-12-11): `advance.create` to `COMPRAS_AUX` and `CONTADOR` (c-25 a, "Compras registra"); `advance.cancel` to `LOG_GER` and `FIN_GER`; `advance.read` to `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER` and `AUDITOR`; `advance_refund.create` to `TESORERIA` and `CONTADOR`; `advance_refund.void` to `FIN_GER`; all five to `ADMIN`. An advance is paid by a supplier payment's `ANTICIPO` line, so preparing, approving and voiding that payment keep `payment.prepare`, `payment.approve` and `payment.void`. Seeded with the stage (`db/seeds/020_demo_profiles.sql`).

| Profile | Adds | Status |
|---|---|---|
| `COMPRAS_AUX` | `advance.read`, `advance.create` | Provisional (standing decision of 2026-12-11, to report) |
| `COMPRAS_REV` | `advance.read` | Provisional (standing decision of 2026-12-11, to report) |
| `LOG_GER` | `advance.read`, `advance.cancel` | Provisional (standing decision of 2026-12-11, to report) |
| `CONTADOR` | `advance.read`, `advance.create`, `advance_refund.create` | Provisional (standing decision of 2026-12-11, to report) |
| `TESORERIA` | `advance.read`, `advance_refund.create` | Provisional (standing decision of 2026-12-11, to report) |
| `FIN_GER` | `advance.read`, `advance.cancel`, `advance_refund.void` | Provisional (standing decision of 2026-12-11, to report) |
| `AUDITOR` | `advance.read` | Provisional (standing decision of 2026-12-11, to report) |

The regularisation notes' codes (slice 14d-2, the 14-rest list's build stage 11, taken under the user's standing decision of 2026-12-11): `supplier_regularisation.request` to `CONTADOR`; `supplier_regularisation.approve` and `supplier_regularisation.void` to `FIN_GER`; all three to `ADMIN`. Reading the notes keeps `supplier_invoice.read` (UC-PAY-057, UC-PAY-058). Seeded with the stage (`db/seeds/020_demo_profiles.sql`).

| Profile | Adds | Status |
|---|---|---|
| `CONTADOR` | `supplier_regularisation.request` | Provisional (standing decision of 2026-12-11, to report) |
| `FIN_GER` | `supplier_regularisation.approve`, `supplier_regularisation.void` | Provisional (standing decision of 2026-12-11, to report) |
| `ADMIN` | all three `supplier_regularisation.*` codes | Provisional (standing decision of 2026-12-11, to report) |

The expense reports' codes (slice 14c-2, the 14-rest list's build stage 7, taken under the user's standing decision of 2026-12-11): `expense_report.create` to `TESORERIA` and `CONTADOR`; `expense_report.approve` and `expense_report.void` to `FIN_GER`; all three to `ADMIN`. Reading them, and the employee advances and payments, keeps `advance.read` and `payment.read` (UC-PAY-041, UC-PAY-042). Seeded with the stage (`db/seeds/020_demo_profiles.sql`). Provisional (standing decision of 2026-12-11, to report).

The petty-cash codes (slice 14c-3, the 14-rest list's build stage 8, taken under the user's standing decision of 2026-12-11): `petty_cash.configure` to `FIN_GER`; `petty_cash.operate` to `TESORERIA`; `petty_cash.read` to `TESORERIA`, `CONTADOR`, `FIN_GER` and `AUDITOR`; all three to `ADMIN`. A fund's custodian is a user who holds `petty_cash.operate` (in the demo, `TESORERIA`); no profile of its own is seeded (provisional, to report). Recording the report that replenishes a fund is `expense_report.create`, its approval `expense_report.approve` (BR-PAY-047), and the payment that restores it `payment.prepare` and `payment.approve`. Seeded with the stage (`db/seeds/020_demo_profiles.sql`). Provisional (standing decision of 2026-12-11, to report).

The import files' codes (slice 16c, the 16 list's Design, taken under the user's standing decision of 2026-12-11): `import_file.read` to `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `FIN_GER` and `AUDITOR`; `import_file.create` to `COMPRAS_AUX` and `LOG_GER`; both to `ADMIN`. `import_file.close` and `import_file.approve` arrive with slice 16d. Seeded with the stage (`db/seeds/020_demo_profiles.sql`).
The import files' codes (slice 16c, the 16 list's Design, taken under the user's standing decision of 2026-12-11): `import_file.read` to `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `FIN_GER` and `AUDITOR`; `import_file.create` to `COMPRAS_AUX` and `LOG_GER`; both to `ADMIN`. `import_file.close` (to `LOG_GER`, `CONTADOR` and `ADMIN`) and `import_file.approve` (to `FIN_GER` and `ADMIN`) arrive with slice 16d. Seeded with the stage (`db/seeds/020_demo_profiles.sql`).

| Profile | Adds | Status |
|---|---|---|
| `COMPRAS_AUX` | `import_file.read`, `import_file.create` | Provisional (standing decision of 2026-12-11, to report) |
| `COMPRAS_REV` | `import_file.read` | Provisional (standing decision of 2026-12-11, to report) |
| `LOG_GER` | `import_file.read`, `import_file.create`, `import_file.close` | Provisional (standing decision of 2026-12-11, to report) |
| `CONTADOR` | `import_file.read`, `import_file.close` | Provisional (standing decision of 2026-12-11, to report) |
| `FIN_GER` | `import_file.read`, `import_file.approve` | Provisional (standing decision of 2026-12-11, to report) |
| `AUDITOR` | `import_file.read` | Provisional (standing decision of 2026-12-11, to report) |
| `ADMIN` | `import_file.read`, `import_file.create`, `import_file.close`, `import_file.approve` | Provisional (standing decision of 2026-12-11, to report) |

The cash-flow planning codes (slice 14g, the 14g list's permissions, taken under the user's standing decision of 2026-12-11): `cash_flow_plan.read` to `TESORERIA`, `CONTADOR` and `FIN_GER`; `cash_flow_plan.update` to `TESORERIA` and `FIN_GER`; both to `ADMIN`. The treasury tray (UC-REP-025) has no code of its own: it opens only for a holder of `payment.read` or `bank.read` (the user's UX audit decision UX-22, 2026-12-21: limited to the treasury and accounting profiles, which hold one or both; the cashier and the buyers hold neither; designed, not built), and each kind of row then needs its own document's read code. Seeded with the slice (`db/seeds/020_demo_profiles.sql`).

| Profile | Adds | Status |
|---|---|---|
| `TESORERIA` | `cash_flow_plan.read`, `cash_flow_plan.update` | Provisional (standing decision of 2026-12-11, to report) |
| `CONTADOR` | `cash_flow_plan.read` | Provisional (standing decision of 2026-12-11, to report) |
| `FIN_GER` | `cash_flow_plan.read`, `cash_flow_plan.update` | Provisional (standing decision of 2026-12-11, to report) |

The payment settings' code (slice 14b-5, decision 4 of the 14-rest list, taken under the user's standing decision of 2026-12-11): `payment_setting.update` to `CONTADOR` and `ADMIN`; reading them needs `payment.read`.

| Profile | Adds | Status |
|---|---|---|
| `CONTADOR` | `payment_setting.update` | Provisional (standing decision of 2026-12-11, to report) |
| `ADMIN` | `payment_setting.update` | Provisional (standing decision of 2026-12-11, to report) |

The customer regularisation notes' codes (slice 15c, the 15c list, decision 5, taken under the user's standing decision of 2026-12-11): `customer_note.create` requests and withdraws a note and `customer_note.approve` approves, rejects and voids one (UC-SAL-029..033; the lists and pages need `receipt.read`, which these profiles hold).

| Profile | Adds | Status |
|---|---|---|
| `CONTADOR` | `customer_note.create`, `customer_note.approve` | Provisional (standing decision of 2026-12-11, to report) |
| `TESORERIA` | `customer_note.create` | Provisional (standing decision of 2026-12-11, to report) |
| `FIN_GER` | `customer_note.approve` | Provisional (standing decision of 2026-12-11, to report) |
| `ADMIN` | `customer_note.create`, `customer_note.approve` | Provisional (standing decision of 2026-12-11, to report) |

The fiscal notes' codes (slice 15d, the 15d list, decision 5, taken under the user's standing decision of 2026-12-11): `sale_note.create` requests and withdraws a credit or debit note, `sale_note.authorize` authorises or rejects one (UC-SAL-036..040; the lists and pages need `sale.read` and a note's void `sale.void`, which `FIN_GER` and `ADMIN` hold).

| Profile | Adds | Status |
|---|---|---|
| `VENTAS_AUX` | `sale_note.create` | Provisional (standing decision of 2026-12-11, to report) |
| `CAJERO` | `sale_note.create` | Provisional (standing decision of 2026-12-11, to report) |
| `CONTADOR` | `sale_note.create` | Provisional (standing decision of 2026-12-11, to report) |
| `FIN_GER` | `sale_note.authorize` | Provisional (standing decision of 2026-12-11, to report) |
| `SUPERVISOR_TIENDA` | `sale_note.authorize` | Provisional (standing decision of 2026-12-11, to report) |
| `ADMIN` | `sale_note.create`, `sale_note.authorize` | Provisional (standing decision of 2026-12-11, to report) |

The budget's V270 codes (T-BUD, the approved list of 2026-12-14; B1, B2 and B3): the profiles gain them in `db/seeds/020_demo_profiles.sql`.

| Profile | Adds |
|---|---|
| `ADMIN` | `budget.configure`, `budget_segment.prepare`, `budget_availability.read`, `budget_reservation.create` |
| `CONTADOR` | `budget_segment.prepare`, `budget_availability.read`, `budget_reservation.create` |
| `COMPRAS_AUX` | `budget_availability.read` |
| `FIN_GER` | `budget.configure` |
| `LOG_GER` | `budget.read`, `budget_segment.prepare` |
| `TESORERIA` | `budget_availability.read` |
The store-credit batch's codes (V270 build, track T-AR, slice A2, designed 2026-12-14, the user's approved list; BR-SAL-048): `store_credit.prepare` emits the batch, loads RR.HH.'s return and reconciles held invoices, and `store_credit.post` applies the return and so records its receipts, so that the person who prepares and the person who confirms the money are different (R-36); the emitter is refused at the application whoever they are, an administrator included. Both are declared by `sales`; `store_credit.read` (declared by `partners`, slice A1) also opens the new reads. Seeded for the three demo companies.

| Profile | Adds | Status |
|---|---|---|
| `COM_GER` | `store_credit.prepare` | Slice A2 (the approved list) |
| `TESORERIA` | `store_credit.post` | Slice A2 (the approved list) |
| `FIN_GER` | `store_credit.post` | Slice A2 (the approved list) |
| `ADMIN` | `store_credit.prepare`, `store_credit.post` | Slice A2 (the approved list) |

### The association's profiles

Added with the solidarity association (ADR-0030, V338:Q1, T-ASOC S1), seeded **only in the association's tenant** (`db/seeds/025_demo_asoc_profiles.sql`; T-UI's contract, `docs/decisions/lists/v338/T-UI.md` U1 §6): an exception to "defaults created for every new tenant" until onboarding creates an association. No other tenant's profile, `ADMIN` included, holds an `association_*` code. In the association `ADMIN` holds every one of them, the seats included, and is bound by segregation of duties like anyone (BR-APR-002). Slice S1's codes, slice S2's two (`association_saving.create`, `association_saving.void`) slice S4's first stage's three (`association_loan.read`, `.create`, `.analyze`) and its stage 3's three (`association_disbursement.create`, `.read`, `.void`), and slice S5's nine (`association_lot.read`, `.create`, `.cancel`, `.approve`; `association_payment.create`, `.void`; `association_exception.create`, `.approve`, `.approve_unlimited`); each later slice adds its own. **Provisional:** which profile verifies a member's bank details.

| Profile | Permissions |
|---|---|
| `ASO_OPERACIONES` | `association_member.read`, `association_member.create`, `association_member.update`, `association_member.bank_read`, `association_saving.create`, `association_loan.read`, `association_loan.create`, `association_loan.analyze`, `association_lot.read`, `association_lot.create`, `association_lot.cancel`, `association_payment.create`, `association_exception.create` |
| `ASO_GERENCIA` | `association_member.read`, `association_member.verify`, `association_member.bank_read`, `association_credit.approve`, `association_saving.void`, `association_loan.read`, `association_lot.read`, `association_lot.approve`, `association_exception.approve`, `association_report.read` |
| `ASO_JUNTA` | `association_member.read`, `association_policy.update`, `association_credit.approve`, `association_credit.approve_unlimited`, `association_loan.read`, `association_lot.read`, `association_exception.approve`, `association_exception.approve_unlimited`, `association_report.read` |
| `ASO_PRESIDENCIA` | `association_member.read`, `association_release.sign_presidency`, `association_loan.read`, `association_lot.read`, `association_report.read` |
| `ASO_VICEPRESIDENCIA` | `association_member.read`, `association_release.sign_vice_presidency`, `association_loan.read`, `association_lot.read`, `association_report.read` |
| `ASO_TESORERIA_JD` | `association_member.read`, `association_release.sign_treasury`, `association_loan.read`, `association_lot.read`, `association_report.read` |

In the association, `CONTADOR` gains `association_member.read`, `association_loan.read`, `association_settings.update`, `association_disbursement.read`, `association_disbursement.void`, `association_lot.read` and `association_payment.void`; `AUDITOR` `association_member.read`, `association_loan.read`, `association_disbursement.read` and `association_lot.read`; and, with S6's `association_report.read` (provisional), `CONTADOR`, `AUDITOR` and `ADMIN` read the Board report and the log like `ASO_JUNTA`, `ASO_GERENCIA` and the three seats; `ASO_OPERACIONES` and `TESORERIA` do not; with S6 stage 1's `association_entry.*` (provisional) `CONTADOR` reads, posts and voids, `AUDITOR` reads and `ADMIN` holds all three (never the same person posting and voiding); and `TESORERIA` `association_member.read`, `association_member.bank_read`, `association_loan.read`, `association_disbursement.create`, `association_disbursement.read`, `association_lot.read` and `association_payment.create` (S4 stage 3 and S5; provisional). `ADMIN` holds all nine of S5's codes and is bound by segregation of duties like anyone (BR-APR-002, BR-APR-007). No seat profile (`ASO_PRESIDENCIA`, `ASO_VICEPRESIDENCIA`, `ASO_TESORERIA_JD`) holds a creating or approving code of S5. No `ASO_*` profile holds a disbursement code: the three seat profiles sign the release and cannot record its disbursement, and none is a treasury or accounting seat.

## Not ported

Defects of the prototype that must not become behavior here:

- **Wildcard `*` for `ADMIN`.** A wildcard silently grants every future permission. `ADMIN` lists its codes explicitly, so a new permission is a visible change.
- **Unknown or missing profile falls back to `ADMIN`.** Here it is the opposite: no profile means no permissions (`AUTH_FORBIDDEN`).
- **Checks that pass when the check function is missing** (fail-open). Every endpoint checks on the server and denies by default.
- **Profile assignment kept in browser storage.** A user's profile is server data only, changed by a permission-checked, audited endpoint (ADR-0010). A permission change raises the user's permission version, so the per-request probe applies it within seconds (ADR-0006).
- **Passwords of the demo users.** Never copied; seeds use generated passwords (ADR-0011).
