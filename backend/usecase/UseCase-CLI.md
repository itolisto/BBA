# UseCase-CLI

## Module Overview

The customers of a company and their approval: a customer is requested by one person, validated by a second and approved by a third before sales may use it (BR-CLI-001, BR-APR-002). A change to its NIT, credit terms, IVA exemption, own accounts or default dimensions, or switching on "perfil fiscal verificado", sends it through approval again (BR-CLI-004). Each company has one "Consumidor Final" customer, created with the company, active without approval and never changed in what a sale relies on (BR-CLI-007). The sales side of the suppliers (`UseCase-SUP.md`): same statuses, same approval engine, same lock order. Backend module `partners`, package `partners.cli`; the rounds and steps of an approval are kept by the module `approval` (ADR-0017, amendment 4: the subject type `CUSTOMER`). Web area `partners` ("Clientes", "Aprobación de clientes").

Designed 2026-11-24 (roadmap increment 7a, the use case list approved by the user as is on 2026-11-24, with the choices of the increment 7 proposal: mirror the supplier decisions).

**Slice 12d** (the user's approved list of 2026-12-07, built 2026-12-07 with its stage 3): a customer may be an associate (`associate`, "Asociado"), which gives it the associate discount at the till (BR-SAL-024, UC-SAL-003 A12). It is never set on the consumer final (`customer_associate_ck`, and the consumer final's fixed fields, UC-CLI-004 E7), and setting or clearing it is a sensitive change that restarts approval (BR-CLI-004 as revised).

**Track T-AR, stage 1** (the user's approved list of 2026-12-08, `T-AR.md`; answers N-5 a, N-22 b, N-7 b): every customer has a **segment** (BR-CLI-013): `SOCIO` ("Empleado asociado"), `EMPLEADO` ("Empleado no asociado"), `PUBLICO` ("Público general"), `INSTITUCIONAL` or, for a customer that existed before the segments, `ANTERIOR` ("Pendiente de clasificar"), which is never chosen. The segment replaces slice 12d's `associate`: an associate is a `SOCIO`, and the response keeps `associate` as a read-only field derived from it until the segment discount (track T-PRICE) reads the segment itself. Credit only for `SOCIO`, `INSTITUCIONAL` and `ANTERIOR`; a `SOCIO` carries the company's **employee code**, unique per company; a **person** (`customerType` `PERSONA`, new) may be identified by a **CUI** of 13 digits instead of a NIT (`idKind`, BR-CLI-002 as revised, provisional for the accountant). The segment, the employee code and the id kind are sensitive (BR-CLI-004 as revised). The consumer final is `PUBLICO` (BR-CLI-007 as revised). Since then the demo's `RECEIVABLES` role names the provisional company account 112010107 "Clientes locales (provisional)" (N-7 b, seed `070_demo_system_accounts.sql`; no entry is moved). The roster batch is built since stage 3 (UC-CLI-010..012 and UC-CLI-016..018, "Implementation Status"), and the clean-up (UC-CLI-013, UC-CLI-014, BR-CLI-015) and the institutional contracts (UC-CLI-015, BR-CLI-016) since stage 4; a sale to a CUI customer before stage 2 issues its receiver as a NIT (the simulated certifier only, stage 2 adds `receiver_id_kind`).

**V270 build, track T-AR, slice A1** (the user's approved list of 2026-12-14, `docs/decisions/lists/v270/T-AR.md`; R-32, R-33, R-36, N-31, N-32; not to be confused with the V231 "track T-AR" above): the company's **store-credit matrix**, V270's ranges of an amount ceiling with the Souvenirs instalments for an associate's first and second purchase (1 to 120 months), kept in numbered versions another person approves (BR-CLI-019, BR-CLI-020; UC-CLI-026..033; ADR-0017 amendment 21, subject `STORE_CREDIT_MATRIX`, one step). `partners` owns only the matrix, which reads no sale; `sales` reads the version in force through `partners.api.StoreCreditMatrices` to stamp each credit sale of a `SOCIO` with its plan (UC-SAL-003 A20, BR-SAL-046). Provisional on R-33 (the labour reviewer, `docs/decisions/pending.md`, item "BR-PRL rules marked pendiente"). One operation per use case (`scripts/contract-check.py`): the list's UC-CLI-026, 028 and 030 each joined two operations, so their second halves are UC-CLI-031 (one version), UC-CLI-032 (discard) and UC-CLI-033 (reject). UC-CLI-034..039 are spare.

Not written yet, with where each belongs:

- The customer's receivables balance on the list and its page ("Saldo", "Disponible", the tile "Cartera abierta"), its latest sales and "Facturar": designed with UC-SAL (increment 7b-1, 2026-11-24) as UC-CLI-001 A3 and UC-CLI-002 A3, marked "7b-1", built with it; its receipts and "Registrar cobro": designed with UC-SAL (increment 7b-2, 2026-11-25) in UC-CLI-002 A3, marked "7b-2"; its statement of account: later (not in the prototype, `UseCase-SAL.md`, "Not written yet").
- The refusal to stop a customer with an open receivables balance (BR-CLI-009) is UC-CLI-008 E5, designed and coded with 7a; its holder is designed with UC-SAL (7b-1): `sales` implements `partners.api.CustomerHolds` from `customer_balance` (C-005), tested by TC-SAL-003-22. Until it is built the balance is 0 and E5 is never raised.
- Approval plans a company configures (its own amount tiers and options): not designed (ADR-0017); the plans in force are shown read only since slice 23a (UC-APR-001).
- The receivables aged by customer (`VISTAS.cartera` L1933-1948; conflict #7 decided 2026-11-24: aged from each sale's due date, BR-SAL-004, BR-CLI-006 superseded), the collections (the modal `formCobro` L1904-1931 and `registrarCobro` L1049-1087) and "Rentabilidad por Cliente" (L4800, a static sketch): UC-SAL (increment 7b-2; the sketch is not ported); designed 2026-11-25 as UC-SAL-006 (the aging) and UC-SAL-007..010 (the receipts).
- The supplier's other qualification marks are not on the customer: legal documents reviewed, due diligence, conflict of interest reviewed and bank details verified (a customer is not paid, so it has no bank details). Only "perfil fiscal verificado" is kept (BR-CLI-010).
- Not in the prototype, or waiting for an answer, so not on the customer: a price list, a salesperson, a department, the withholding-agent flag and any customer-level IVA or ISR withholding (a-09), a currency (sales are in quetzales), and a CUI or foreign id in place of the NIT (UC-SAL, with FEL).
- The customer type is saved in place today (BR-CLI-004 does not name it): it only labels the customer. UC-SAL (7b-1) gives it no tax meaning (the exemption is its own field), so it stays in place; if a later increment does (a government entity as a withholding agent, a-09), it becomes a sensitive field then (security review of 7a, L4).
- The branch of a sale is BR-SAL-016 (written with UC-SAL, 7b-1): the sale names it; the issue page proposes the branch of the user's open cash session (from 7d, built; a user's default branch is not ported), else the customer's default branch.
- The sale's side of the customer in the prototype, built with UC-SAL (increment 7b-1, 2026-11-25; `UseCase-SAL.md`, "Prototype parity"): the invoice's gate messages (L7000; the issue page warns of an ended exemption), the exempt totals (L7004) and the sale's checks of credit, exemption and branch (L7006); the point-of-sale customer picker (L7002) designed with 7d (`UseCase-POS.md`). Still UC-SAL's, unbuilt: the form's notes on the credit check, the exemption's control, the expected entry and the dimensions (L6990-6991) and the directory's subtitle (L6982), shown once sales exist.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `customer` | tenant, RLS (owner `partners`) | `code` (`CLI-YYYY-NNNNNN`, unique), `status`, `current_round_id` (the open or last round, a composite foreign key to `approval_round`; `null` only for the consumer final), `final_consumer` (true for the company's one "Consumidor Final"), `segment` (T-AR, BR-CLI-013: `SOCIO`, `EMPLEADO`, `PUBLICO`, `INSTITUCIONAL`, `ANTERIOR`; `PUBLICO` on the consumer final; credit only for `SOCIO`, `INSTITUCIONAL`, `ANTERIOR`, by checks; `ANTERIOR` written only by the owner role, `customer_segment_guard`; replaces slice 12d's `associate`, dropped), `employee_code` (T-AR: 1 to 20 characters, no surrounding spaces, unique per company where set, never on the consumer final), `id_kind` (T-AR: `NIT` or, only for `customer_type` `PERSONA`, `CUI`), `legal_name`, `trade_name`, `nit` (normalised: a NIT is digits and `K` without leading zeros, `CF` only for the consumer final; a CUI 13 digits, a leading zero kept; unique per `id_kind`), `customer_type`, `contact_name`, `email`, `phone`, `address`, `fiscal_verified`; `credit_enabled`, `credit_limit` (cents), `credit_days`; `vat_exempt`, `exemption_document`, `exemption_valid_until` (date); the accounts `receivables_account_id`, `sales_account_id`, `vat_debit_account_id` (each nullable, composite foreign keys to `account`); the dimensions `default_branch_id`, `cost_center_id`, `business_line_id`, `project_id` (each nullable, composite foreign keys to their tables); `stop_reason`, `stopped_at`, `stopped_by`; standard columns |
| `approval_round` | tenant, RLS (owner `approval`) | `subject_type` (`CUSTOMER`), `subject_id`, `number`, `status`, `step_count` (2 for `CUSTOMER`, set by the database), `opened_at`, `closed_at`; one open round per subject |
| `approval_step` | tenant, RLS (owner `approval`) | As in `UseCase-SUP.md`; append-only |
| `customer_batch` | tenant, RLS (owner `partners`) | T-AR stage 3, BR-CLI-014: one roster load, `source_label`, `row_count`, `created_at`, `created_by`; written once, never changed (UC-CLI-010) |
| `customer_contract` | tenant, RLS (owner `partners`) | T-AR stage 4, BR-CLI-016: an `INSTITUCIONAL` customer's contracts: `customer_id`, `reference` (unique per customer ignoring case), `unit`, `business_line_id`, `valid_from`, `valid_to`, the standard columns; written only while its customer is `INSTITUCIONAL` (a trigger), replaced whole by UC-CLI-015. Since slice 20b (designed 2026-12-11, BR-BIL-005): `frequency` (`QUINCENAL`, `MENSUAL` or null: not batch-billed), `branch_id` (its sales' branch), `project_id` (an active project, required once a `PUESTO` line exists); `last_line_number` (the counter of its lines' numbers, raised only by the line's own trigger and never lowered; that raise alone leaves the contract's `version`). A contract or line something names is kept from a delete by the foreign keys of the rows that name it (payroll's post assignment on its line); the application asks `partners.api.ContractReferences` first and ends it instead |
| `customer_contract_line` | tenant, RLS (owner `partners`) | Slice 20b, BR-BIL-005: `contract_id`, `number` (1 to n within its contract, never reused: payroll's attendance file names a post by the customer's code, the contract's reference and this number), `kind` (`PUESTO` or `RENTA`), `product_id` (an active `SERVICIO` item), `description` (1 to 200); for a `PUESTO` `schedule` (1 to 60), `shift_hours` and `monthly_hours` (thousandths); for a `RENTA` `quantity` (thousandths, per billing period); `valid_from`, `valid_to`, the standard columns. Its kind and item never change; deleted only while nothing names it, else ended (UC-CLI-023) |
| `customer_contract_rate` | tenant, RLS (owner `partners`); append-only | Slice 20b, BR-BIL-006: `contract_line_id`, `valid_from`, `rate` (cents, IVA included: per hour for a `PUESTO`, per unit for a `RENTA`), `created_by`, `created_at`; unique `(tenant_id, contract_line_id, valid_from)` (UC-CLI-024) |
| `store_credit_matrix` | tenant, RLS (owner `partners`); no delete or truncate | V270 build, slice A1, BR-CLI-019, BR-CLI-020: `number` (unique per company, never reused), `status` (`BORRADOR`, `EN_APROBACION`, `APROBADA`, `REEMPLAZADA`, `DESCARTADA`), `based_on_id`, `current_round_id` (a composite foreign key to `approval_round`), `created_by`/`created_at`, `approved_at`, `superseded_at`, `discarded_by`/`discarded_at`, `version` (`If-Match`); two partial unique indexes: one draft or submitted per company (`store_credit_matrix_open_uq`), one in force (`store_credit_matrix_in_force_uq`); `store_credit_matrix_guard` ties the status to its round (BR-CLI-020) |
| `store_credit_matrix_range` | tenant, RLS (owner `partners`) | `(tenant_id, matrix_id, row_no)` (1 to 30), `ceiling` (cents, 1 to 10^12), `first_purchase` and `second_purchase` (each 1 to 120); a deferred check keeps the ceilings strictly increasing; changed only while its matrix is `BORRADOR` (UC-CLI-028) |

A trigger on `customer` keeps the transitions of BR-CLI-001 (ACTIVO only from PENDIENTE_APROBACION with its round `APPROVED`, or from INACTIVO; a status that starts a round names a round that is `OPEN`; a change of the customer's data during a round only by a person the round records) and keeps `code` and `nit` well formed, and the shape of the consumer final (BR-CLI-007): the one row per tenant with `final_consumer` true is inserted ACTIVO with no round, NIT `CF`, type `CONSUMIDOR_FINAL`, credit off, not exempt, no account or dimension of its own, and never changes those columns, its status, `legal_name` or `final_consumer`; no other row has NIT `CF` or type `CONSUMIDOR_FINAL`, and `final_consumer` is never set on an update. The customer's code comes from `numbering` (`NumberSequences.next("CLI", year)`, BR-NUM-002; the series type `CLI` is in numbering's `SERIES_TYPES`), gap-free. Indexes: `(tenant_id, code)` unique serves the default sort; `(tenant_id, nit)` unique refuses a second customer with the NIT; `(tenant_id, status, code)` serves the status filter and its counts; `(tenant_id) WHERE final_consumer` unique keeps one consumer final per company; the foreign keys to accounts and dimensions have partial indexes. A company has hundreds of customers (the prototype seeds 50); the search reads them through the tenant's index. EXPLAIN evidence: in the migration `cli_customer`. Since 2026-11-24 the NIT's check refuses a leading zero (`cli_nit_leading_zeros`, which normalised the stored NITs and stops on two customers of a company that would share one).

The consumer final is created with the company by one function of the migration `cli_customer` (owner-callable, taking the tenant; it takes the first `CLI` number of its year like any customer and does nothing when the company has one), which the demo seeds (`db/seeds/`), the `partners` test fixtures that make a new company and, later, the company's creation (UC-ORG, not written) call. How a company created outside the seeds gets it is open (below, "Open questions").

Other modules read a customer through `partners.api`, designed with 7b-1 (`UseCase-SAL.md`, "Entities"): `Customers` (`find`; `lock`, `FOR NO KEY UPDATE`, for a credit sale; `share`, `FOR SHARE`, for a cash sale; both taken before the sale inserts anything that references the customer), `CustomerAccounts` (BR-CLI-012 published from `partners.common.RoleSiblingAccounts`, asked again at the sale's posting), and `CustomerHolds` (declared with 7a), implemented by `sales` from `customer_balance` and widened with `balances(ids, permissions)` and `total(permissions)` as `SupplierHolds` (UC-CLI-001 A3, UC-CLI-002 A3, UC-CLI-008 E5).

Since slice 20b (designed 2026-12-11), for the contracts: `partners.api.CustomerContracts` (declared and implemented here: `line(id)` with its kind, dates, the contract's dates, project, frequency and branch and the customer's segment; `shareLine(id)` the same `FOR SHARE`; `linesByRef(customerCode, reference, number)` set-based, for payroll's attendance file; the lines and their rates in force on a date, for billing; readers `payroll` and `sales`) and `partners.api.ContractReferences` (declared here and implemented by `payroll`, its post assignments and attendance rows, and `sales`, its pre-invoices and sales: whether something names a contract or a line, and the end of a line's last billed period; asked under the customer's lock, as `inventory.api.ProductHistory` is asked before a kind change), and `partners.api.ContractServices` (declared here and implemented by `inventory`, which `partners` may not depend on: a new line's items read `FOR SHARE` with their kind and active flag, so UC-CLI-023 checks an active `SERVICIO`; `customer_contract_line.product_id` is a composite foreign key to `product`; with no implementation wired a new line is refused `NOT_SERVICE`, and `partners`' own tests wire a stub, as `purchasing`'s wire one for `FixedAssetIntake`).

V270 build, slice A1 (built 2026-12-14): `partners.api.StoreCreditMatrices` (declared and implemented here: `inForce(): StoreCreditMatrix?` with the version's id, number and ranges, `null` while none is approved, and `byId(id)`; read by `sales` without a lock, because a version in force is never changed, only replaced by a newer one, and a plan keeps the version stamped on it). **Lock order:** the version `FOR NO KEY UPDATE`, then its round; at an approval, then the company's matrix lock and the version in force; a creation takes the company's transaction-level advisory lock, then the version in force `FOR SHARE`. A sale keeps its own lock order (`UseCase-SAL.md`). **Audit:** `store_credit_matrix.create`, `.update`, `.discard`, `.submit`, `.approve`, `.reject` (entity type `store_credit_matrix`).

### Open questions

- How a company created outside the seeds gets its consumer final (BR-CLI-007): the seeds and the `partners` test fixtures call the owner-only function `customer_final_consumer_create(tenant)`; the company's creation (UC-ORG, not written) will call it too. Until then a company made by hand has none.
- "Contrato / servicio principal" (L6990) is taken as the customer's default project (UC-DIM) rather than free text: to be confirmed by the user. Since T-AR stage 4 an `INSTITUCIONAL` customer also has its contracts (V231's `ar-contracts`, BR-CLI-016, UC-CLI-015); the default project stays as it is (a dimension the customer's sales carry), and a contract is not a project. Whether the default project is still wanted once slice 21 bills contracts is for slice 21. Slice 21's design (2026-12-11) keeps it: a contract has its own project (BR-BIL-005), which comes before the customer's default on a sale naming the contract (BR-BIL-012); a sale naming no contract keeps the default.

## Actors

| Actor | Description |
|---|---|
| Sales assistant | Requests and edits customers (`customer.create`, `customer.update`); profile `VENTAS_AUX` |
| Sales reviewer | Validates or rejects a request (`customer.review`); profile `VENTAS_REV` |
| Commercial manager | Gives final approval or rejects, deactivates, blocks and reactivates (`customer.approve`, `customer.block`); profile `COM_GER` |
| Reader | Sees customers (`customer.read`): the profiles above and `CONTADOR`, `TESORERIA`, `AUDITOR` |

The administrator holds every permission and is bound by segregation of duties like anyone (BR-APR-002).

V270 slice A1 adds to the table above: **Matrix preparer** (creates, changes, submits and discards a version of the store-credit matrix: `store_credit_matrix.prepare`, profile `COM_GER`), **Matrix approver** (approves or rejects a submitted version, discards another person's draft: `store_credit_matrix.approve`, profile `FIN_GER`) and **Store-credit reader** (`store_credit.read`: `COM_GER`, `FIN_GER`, `TESORERIA`, `CONTADOR`, `AUDITOR`, `RRHH`). `ADMIN` holds all three and is bound like anyone.

## Prototype parity

### V231 (`ClientesAR`, track T-AR)

Re-cited by track T-AR (stage 4, 2026-12-08) to the reference prototype V231 (`docs/prototype3/ASTRA_V231.html`): the winning `const ClientesAR` is at L28042, the workspace "Cuentas por cobrar" (header L28512, modes L28507: "Maestro de clientes", "Saldos y vencimientos", "Cuotas de nómina", "Solicitudes y autorizaciones", "Descuentos") and its `VISTAS` aliases `clientes`, `configClientes`, `cartera`, `descuentosAR`, `aprobacionClientes` (L28570-28573). Line numbers and labels only: V231 embeds the client's real associates, never copied here (root `CLAUDE.md`). The decisions cited are the user's of 2026-12-08 (`answers-2026-12-08.md`, round 5). The table after this one keeps the earlier cites (V52 and V136) for history.

| V231 (element and line) | Here | Status |
|---|---|---|
| "Maestro de clientes": a count, no KPI tiles (L28318); search (L28049, L28320), segment and status filters (L28320), sort (L28316) | UC-CLI-001 | deliberate: the tiles by status and by segment (T-AR stage 1), the server's search, filters and sort |
| Segments `SOCIO`, `EMPLEADO`, `PUBLICO`, `INSTITUCIONAL`, `ANTERIOR` and their labels (L28044-28051); the consumer final `PUBLICO` (L28045, L28093-28097, L28393) | `customer.segment`, BR-CLI-013, BR-CLI-007 | same (N-5 a); the type of customer derived from the segment (L28377) is kept as its own field |
| Form "Nuevo cliente" / "Editar ficha" with fieldsets Identificación, "Crédito y datos fiscales", "Cuentas del cliente al crédito", "Contratos de facturación administrativa"; no draft button (L28356) | UC-CLI-003, UC-CLI-004, UC-CLI-015 | same groups, plus the dimensions; deliberate: the contracts are saved by their own action, "Editar contratos", not with the form (BR-CLI-016), so a contract never starts an approval round |
| NIT message (L28378); duplicates (L28184, L28186) | UC-CLI-003 E2, E3, BR-CLI-002 | same check; deliberate: a `PERSONA` may be identified by a CUI (N-22 b, provisional), not a `SOCIO` with no NIT shown "Pendiente" |
| Credit "Contado" / "Crédito", limit, days default 30, days 1-3,650 (L28375, L28379); segments forced to cash (L28360-28361); no days for `SOCIO` (L28365) | UC-CLI-003, BR-CLI-003, BR-CLI-013 | same cash segments (`EMPLEADO`, `PUBLICO`); deliberate: days 1-365 for every credit customer, a `SOCIO` included (5-J a) |
| No fiscal verification (L28401) | UC-CLI-005, BR-CLI-010 | deliberate: the mark "Perfil fiscal verificado (RTU)", as before V231 |
| Receivables always 112010107 (L28210, L28223, L28381); IVA (L28224); store sales (L28225, L28239); "Contabilidad" tab (L28230-28242); `cuentaValida` (L28211-28216) | BR-CLI-012, the `RECEIVABLES` role | same account (N-7 b); deliberate: a customer's own sibling account is kept (BR-CLI-012) |
| No dimensions on the customer | UC-CLI-003 | deliberate: branch, cost centre, business line and project kept (UC-DIM) |
| Contracts: reference, line, unit / plate, validity, `INSTITUCIONAL` only (L28312, L28350, L28367, L28384-28385); the counter's contract hook (L28550-28566); administrative billing (L28311, L28525) | UC-CLI-015, UC-CLI-023..025, BR-CLI-016, BR-BIL-005 | same fields and segment; deliberate (slice 20b, designed 2026-12-11): posts and rentals with dated rates, a frequency, a branch and a project; a sale naming a contract (UC-SAL-003 A16) and the batch billing (`UseCase-BIL.md`), slice 21 |
| Codes `CL-` + random (L28372), the roster's codes (L28099) | BR-NUM-002, `employeeCode` | deliberate: `CLI-YYYY-NNNNNN`, and the employee code its own field |
| Detail page (L28267, L28312, L28313); "Cuenta corriente" (L28281-28287); "Ventas y documentos" (L28294-28300) | UC-CLI-002, UC-SAL-025 | same sections where built: the balance, the latest sales and receipts, the statement of account (slice 15a) |
| A change opens a request `solicitudAR`; an ACTIVO customer stays ACTIVO while it waits (L28387-28388, L28401); edit blocked while a request is open (L28353) | UC-CLI-004, BR-CLI-004 | deliberate (R-2 a): the customer leaves `ACTIVO` until the change is approved; an edit during a round restarts it |
| Tray "Solicitudes y autorizaciones" (L28339-28342), detail (L28344-28348); Validar (L28347, L28401), Autorizar (L28402), return with a reason (L28400); "tres usuarios distintos" (L28403) | UC-CLI-005..007, BR-APR-002 | same steps and segregation (by user id) |
| Inactivate, no reason (L28522); no reactivation | UC-CLI-008, UC-CLI-009 | deliberate: a reason required (5-K a); "Reactivar" kept |
| Permissions `client.*` checked in the browser (L28052, L28347, L28352, L28398, L28511) | `customer.*`, BR-APR-005 | deliberate: every endpoint checks its permission |
| Log `CLIENTES_CXC` (L28394) | audit `customer.*` | deliberate: every write is audited (ADR-0010) |
| The roster of associates embedded and created `ACTIVO` with credit and a pending limit, no round (L28056-28158, L28070, L28098-28103) | UC-CLI-010..012, UC-CLI-016..018, BR-CLI-014 | deliberate (N-5 b, 5-L a): the client's own file loaded at run time, approved in bulk by two people, credit off until a limit; never real data in our files |
| `depurar` at sign-in: silent, no balance check, no reason (L28077-28086) | UC-CLI-013, UC-CLI-014, BR-CLI-015 | deliberate (N-5 c): a proposal of the `ANTERIOR` customers, confirmed with a reason, refused for one that owes |
| `revisionAR` (L28159-28172) | UC-CLI-001 (segment `ANTERIOR`) | deliberate: the tile "Pendiente de clasificar" and the clean-up |
| "Saldos y vencimientos": tiles (L28324), aging with six buckets and "Sin fecha" (L28258-28263) | UC-SAL-006 | deliberate (N-19 b): six buckets; every credit sale has a due date |
| "Descuentos" (L28328-28338) | slice 12d / T-PRICE (the segment discount) | same where built: `UseCase-SAL.md` |
| "Cuotas de nómina" (L28406-28505); "Créditos de prueba" (L28253-28255) | UC-SAL-047, UC-SAL-048 (both retired), BR-CLI-019 | deliberate (slice 20f, designed 2026-12-11, removed by V270 slice A3, 2026-12-15): the plan per sale deducted by the payroll run is gone; the associate's credit is collected by the monthly batch to RR.HH. (UC-SAL-050..056); the test credits are not ported |
| The income account in the form (L28356, L28383); notes (L28366, L28225, L28241) | UC-CLI-003 (sales account) | same where built: the customer's own sales account (BR-CLI-012) |

### V270 (`PlanillaBBA`, track T-AR slice A1)

The reference prototype is V270 (`docs/prototype4/ASTRA_V270.html`, the winning `const PlanillaBBA` at L28739). Designed from the lines the approved list cites (`docs/decisions/lists/v270/T-AR.md`); no `prototype-scout` pass was run for this slice. V270 holds one saved matrix per portfolio with its version number and author, and no approval: R-36 replaces that.

| V270 (element and line) | Here | Status |
|---|---|---|
| `ejemploRangos` `[[50000,4,2],[100000,6,3],[150000,6,3],[200000,6,3]]` (L28740), shown until a matrix is saved (L29192) | UC-CLI-027 A1 | same ranges, read as cents (a call of the V270 build plan); the first draft starts from them |
| `validarRangos`: the limits positive and increasing, "Use de 1 a 120 cuotas mensuales por compra" (L28756-28760) | UC-CLI-028 E3, BR-CLI-019 | same, with 1 to 30 rows and a ceiling of at most 10^12 cents added |
| Tab "Matriz general de cuotas de souvenirs", columns "Desde / Hasta inclusive / Cuotas · primera compra / Cuotas · segunda compra" (L29192-29195) | UC-CLI-031 step 4 | same columns |
| "Propuesta pendiente de confirmar" while no version exists; "Matriz n · actor" (L29194) | UC-CLI-026 A1, step 5 | same: shown while no version is approved |
| "Agregar rango de importe", "Quitar último rango de importe", "Guardar matriz" for who `autoriza()` (L29197) | UC-CLI-028 | deliberate: "Agregar rango", "Quitar último rango", "Guardar" for the draft's creator only; "Enviar a aprobación", "Aprobar" and "Rechazar" are added (R-36) |
| Saving appends a version with no approval and fails when the matrix changed meanwhile "La matriz cambió. Actualice antes de guardar." (L28866-28871, L29235-29238) | UC-CLI-028, UC-CLI-029, UC-CLI-030, UC-CLI-033 | deliberate: a draft saved with `If-Match` (`VERSION_CONFLICT`), submitted and approved by another person; only the approved version applies |
| Each invoice keeps the term assigned: "Cada factura conserva el plazo asignado" (L29194, L29237) | BR-CLI-020, UC-SAL-003 A20 | same: a sale stamps the version in force |
| One `client.approve` code for the matrix (L29035) | `store_credit_matrix.prepare`, `store_credit_matrix.approve` | deliberate: codes of their own, so that R-36 holds (provisional B5) |
| The portfolios `prueba`, `ejemplo`, `muestra10` (L29185) | none | deliberate: exist only in the prototype |
| "Plazo anterior" (L28792, L29082-29088) | slice A3 | deferred: the carry-over is A3's |

### Before V231 (history)

From the prototype inventory of 2026-11-24 (`prototype-scout`, the customer layer `bba-v29-clientes-script` L6943-7017: directory `VISTAS.clientes` L6982 (overrides L1885), configuration `VISTAS.configClientes` L6983, form `bba29ClientForm` L6989 with `newClient29` L6985, `bba29RenderClientForm29` L6990-6991 and `bba29SaveClient` L6993, detail `bba29ClientDetail` L6995, deactivation `bba29DeactivateClient` L6994, tray `VISTAS.aprobacionClientes` L6996, `bba29ReviewClient` L6997, `bba29ApproveClient` L6998, `bba29RejectClient` L6999, `qualify29` L6974, `sensitive29` L6975, defaults `ensureClientDefaults29` L6964-6965, profiles L6958-6960, plan `CLIENT` L6961; mass billing `ensureClients49` L8528). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

| Prototype (element and line) | Here | Status |
|---|---|---|
| Directory crumb "Ventas y Clientes › Clientes", kicker "BBA CORE · SOCIOS DE NEGOCIO", title "Clientes", subtitle "Directorio comercial conectado a crédito, …" (L6982) | UC-CLI-001 | deliberate: the design system's page header, title "Clientes", in the area `partners` beside "Proveedores"; no kicker; its own subtitle "Directorio de clientes y su aprobación" (the prototype's, which speaks of credit, waits for UC-SAL: "Not written yet") |
| Header buttons "Configuración", "Aprobaciones", "+ Nuevo cliente" (with `client.create`) (L6982) | UC-CLI-001, UC-CLI-003 | same "Aprobaciones" (the tray) and "Nuevo cliente"; "Configuración" not ported (row below) |
| KPI cards "Clientes activos", "Con crédito", "Exentos IVA", "Cartera abierta" (L6982) | UC-CLI-001 (`total` by status) | deliberate: tiles as the suppliers': total, active, awaiting review, awaiting approval, stopped (each the list's `total` with its status filter); "Activos" counts the consumer final, which is ACTIVO and listed (row below); "Con crédito" and "Exentos IVA" are columns, not tiles; "Cartera abierta" same: the tile "Cartera abierta" (`receivablesTotal`, for `sale.read`), built with 7b-1 (UC-CLI-001 A3) |
| Columns Cliente (nombre, código, comercial), NIT, Contacto (contacto, teléfono, correo), Crédito (límite, días, "Disponible …" or "Contado"), Saldo, IVA ("EXENTO" / "12% débito fiscal"), Estado, Acciones ("Ver ficha"; "Facturar" if ACTIVO) (L6982) | UC-CLI-001 | same Código, Cliente with the trade name below, NIT, Contacto, Crédito ("Q límite · N días" or "Contado"), IVA ("Exento" or "Afecto"), Estado; deliberate: the row opens the customer's page (no "Ver ficha" button); "Saldo" and "Disponible" same: `receivablesBalance` and the available credit for `sale.read`, and "Facturar" on an ACTIVO customer's row for `sale.create`, built with 7b-1 (UC-CLI-001 A3) |
| The directory hides the consumer final (`nit!=='CF'`) (L6982, L6983, L6996) | UC-CLI-001 | deliberate: the consumer final is listed, with the tag "Consumidor final", so a person can open it and see the accounts its sales use; its read-only page says why it cannot be changed (BR-CLI-007) |
| No search, filter, sort or empty state (L6982) | UC-CLI-001 (`q`, `status`) | deliberate: search on the server over code, names and NIT, accents ignored; a status filter (the tray uses it); code order by default, sortable by name; the design system's empty states |
| "Configuración de Clientes": a second table of the same customers (Cliente, NIT, Condición, Crédito with "Saldo", Cuenta CxC, Cuenta Ventas, Estado, "Editar", "Baja" with `client.block`, disabled with a balance) and its notes (L6983) | none | deliberate: it configures nothing the customer's page does not, as for suppliers ("Configuración de Proveedores", `UseCase-SUP.md`); "Editar" and the stop are on the customer's page |
| Form "Alta de nuevo cliente" / "Editar cliente", crumb, kicker "FICHA MAESTRA", tabs General, Crédito, Fiscal, Contabilidad, "Agencia y dimensiones" (L6988, L6990-6991) | UC-CLI-003, UC-CLI-004 | same groups; deliberate: titles "Nuevo cliente" and "Editar {nombre}"; one dialog with the five groups as sections, as the supplier's |
| Buttons "Cancelar", "Guardar borrador" (status BORRADOR), "Guardar y enviar a revisión" (L6991, L6993, L6985) | UC-CLI-003, UC-CLI-004 | deliberate: no BORRADOR and no draft button, as for suppliers: a request is submitted as it is saved ("Enviar a revisión"), and an edit is "Guardar" (which warns when the change restarts approval) |
| General: razón social*, nombre comercial, NIT*, contacto principal, teléfono, correo, dirección (L6990) | UC-CLI-003 | same fields; deliberate: limits of the API's (`legalName` up to 200 characters, `email` shaped like an address, the others as UC-CLI-003's body), which the prototype does not check |
| "Razón social y NIT son obligatorios."; "Ya existe otro cliente con ese NIT." (case-insensitive, punctuation kept) (L6993) | UC-CLI-003 E2, E3, BR-CLI-002 | same texts (the duplicate NIT shown under the field by the web's translation of `NOT_UNIQUE` on `nit`); deliberate: the NIT is stored normalised (digits and `K`, punctuation and leading zeros ignored, as the supplier's) and must look like one; `CF` only for the consumer final |
| Crédito: "Modalidad" (de crédito, default; de contado), "Límite de crédito autorizado (Q)", "Días de crédito" (default 30); "Un cliente de crédito debe tener un límite autorizado mayor que cero." (L6990, L6985, L6993, `qualify29` L6974) | UC-CLI-003 E2, BR-CLI-003 | same fields and check, the days above zero too; deliberate: a new customer defaults to "de contado" (a credit default with a limit of 0 would be refused at once), and a cash customer keeps limit and days at 0; the days are 1 to 365 on credit (the prototype has no bound); the limit and the days are shown only when "Modalidad" is "De crédito" (a hidden field is sent as 0) |
| Fiscal: tipo de cliente (EMPRESA, FUNDACION, GOBIERNO, OTRO; CONSUMIDOR_FINAL only on CF), IVA "Afecto" / "Exento", "No. / referencia de constancia", "Vigencia constancia"; "El cliente exento requiere constancia y fecha de vigencia." (L6990, L6993, L6964) | UC-CLI-003 E2, BR-SAL-007 | same values and check, GOBIERNO shown "Entidad pública" as the prototype's label; deliberate: the constancia and its validity are shown only when "Exento de IVA" is chosen (a hidden field is sent as `null`) |
| No fiscal verification of the customer (the review "Valida NIT, crédito, exención y cuentas", L6996) | UC-CLI-005, BR-CLI-010, BR-CLI-011 | deliberate: a mark "Perfil fiscal verificado (RTU)" as the supplier's, required to validate and cleared when the NIT changes, so the reviewer's check is recorded; an exemption whose validity has ended cannot be validated |
| Contabilidad: five accounts "DEBE · Cliente / CxC", "HABER · Ventas / ingresos", "HABER · IVA débito fiscal", "DEBE · Costo de ventas", "HABER · Inventario", prefilled from `CTA`, the pickers filtered by family (L6990, L6985) | UC-CLI-003, BR-CLI-012 | same first three, as the customer's own receivables, sales and IVA debit accounts; deliberate: empty by default, an empty one means the company's system account of the role at posting (BR-COA-007); an own receivables or sales account is its role's or stands beside it, and the own IVA debit account is only its role's, so the dialog shows "Cuenta del sistema: …" instead of a picker (BR-CLI-012, the stance of BR-SUP-010, narrowed 2026-11-24); the cost of sales and the inventory accounts are not the customer's: a sale's cost entry is the product's and the stock's, posted by role (UC-SAL) |
| "Agencia y dimensiones": sucursal predeterminada (default the user's or the first), línea de negocio, "Contrato / servicio principal" (text), "Centro de beneficio / Profit Center" (text), centro de costo operativo (L6990, L6985) | UC-CLI-003 | same branch, business line and cost centre, each optional and active (UC-DIM); deliberate: the branch starts empty rather than the user's or the first one (an empty one leaves the sale's branch to the sale, UC-SAL); "Contrato" is the project (UC-DIM) rather than free text, to be confirmed (open question of 7a); profit centres are not ported (ADR-0015, UC-DIM); the note that a sale takes the user's branch before the customer's (L6990, L7006) deferred: UC-SAL (BR-SAL-016, designed with 7b-1) |
| Code `CLI` + 5 digits from the largest id (L6993) | UC-CLI-003, BR-NUM-002 | deliberate: `CLI-YYYY-NNNNNN` from the company's series, gap-free (as `PRV`, user's decision 2026-11-18) |
| Save of an ACTIVO customer with a sensitive change (`sensitive29`: NIT, crédito, límite, días, exención and its document and validity, the five accounts, sucursal, centros, contrato, línea de negocio) returns it to PENDIENTE_VALIDACION with "El cambio afecta datos sensibles. El cliente volverá al circuito de revisión y aprobación."; any other save keeps the status (L6975, L6993) | UC-CLI-004, BR-CLI-004 | same fields (the three accounts and four dimensions kept); deliberate: also "perfil fiscal verificado" switched on; a change during a round restarts it; a stopped customer's sensitive change is refused until it is reactivated; a rejected customer is resubmitted by any change, as the supplier's |
| "Complete crédito, condición fiscal y cuentas contables antes de enviar a revisión." (`qualify29` at submission) (L6993, L6974) | UC-CLI-003 E2 | deliberate: the same checks are field errors of every save (BR-CLI-003, BR-SAL-007), so an incomplete request is never stored; the accounts are optional (row above) |
| Detail "FICHA DEL CLIENTE": crumb with the code; name, NIT, "Afecto/Exento de IVA", "N días de crédito"/"Contado"; KPIs "Límite crédito", "Saldo CxC", "Disponible", "Estado"; cards "Datos comerciales y fiscales" (contacto, teléfono, correo, IVA with the document, sucursal) and "Parametrización contable" (five accounts, "NO APLICA" for the IVA debit of an exempt one); buttons "Volver", "Facturar" (ACTIVO) (L6995) | UC-CLI-002 | same data by the form's groups, the effective account of each role ("Cuenta del sistema: …" for an empty one), the IVA debit shown "No aplica" for an exempt customer; deliberate: the approval history (rounds and steps) and the actions of the user in the status; "Saldo CxC", "Disponible", "Facturar" and the customer's latest sales: same, built with 7b-1 (UC-CLI-002 A3); its statement: a later increment (7b-2 has none, UC-SAL Module Overview) |
| Tray "Aprobación de Clientes": crumb, "PLAN DE AUTORIZACIÓN", the three stage cards (01 Carga, 02 Supervisión, 03 Autorización), the user's profile bar, "Usuarios y Perfiles", "Configuración"; KPIs Pendiente revisión, Pendiente aprobación, Rechazados, Activos; columns Cliente, NIT, Crédito, IVA, Creado por, Revisado por, Aprobado por, Estado, Acciones ("Validar", "Rechazar", "Editar" under review; "Autorizar alta", "Rechazar" awaiting approval; "Corregir / reenviar" when rejected; "Ver ficha" otherwise); the segregation note (L6996) | UC-CLI-001 (status filter), UC-CLI-005..007 | deliberate: as the supplier tray: tabs "Por revisar" and "Por aprobar"; columns Código, Cliente, NIT, Ronda, Última actualización (who did each step is on the customer's page); the actions on the customer's page, "Aprobar" for "Autorizar alta"; no stage cards or profile bar; no "Rechazados" tile or tab (a rejected customer waits for its requester, who finds it in "Clientes" with the status filter, as the suppliers'); the tray reads every page of the list, so none pending is left out; the links to profiles and configuration not ported (UC-AUTH, row above) |
| Review needs `client.review`, PENDIENTE_VALIDACION, `qualify29`; "Su perfil no tiene permiso para revisar clientes.", "El cliente no está pendiente de revisión.", "Faltan requisitos de crédito, fiscal o parametrización contable." (L6997) | UC-CLI-005, BR-CLI-010 | same; deliberate: what validation needs is BR-CLI-010 (the fiscal mark, an exemption in force), the refusal lists what is missing |
| "Segregación de funciones: quien creó el cliente no puede revisarlo." / "…la aprobación final debe realizarla una tercera persona." by display name, creator only (L6997-6998) | UC-CLI-005 E3, UC-CLI-006 E3, BR-APR-002 | deliberate: by user id, over the round's submitter, its editors and the validator (ADR-0017) |
| Approval needs `client.approve`, PENDIENTE_APROBACION; "El cliente no está pendiente de aprobación final."; sets `altaDefinitivaFecha` (L6998) | UC-CLI-006 | same; the date is the round's `closedAt` |
| Reject at any stage, modal "Rechazar cliente" with "Motivo *", "Indique el motivo."; no permission or segregation check (L6999) | UC-CLI-007 | deliberate: `customer.review` under review, `customer.approve` awaiting approval (the permission of the step it replaces), and the submitter or an editor cannot reject (BR-APR-002), as the supplier's |
| "Baja": ACTIVO only, `client.block`, confirm "¿Dar de baja a …?", sets INACTIVO; refused with "No se puede dar de baja a X: mantiene saldo pendiente de Q… en Cuentas por Cobrar."; no reason (L6994, L6983) | UC-CLI-008, BR-CLI-009 | deliberate: "Inactivar o bloquear" with a required reason, INACTIVO or BLOQUEADO, as the supplier's (the prototype has `client.block` but no BLOQUEADO); the balance refusal is E5, its holder designed with 7b-1 (UC-SAL-003, TC-SAL-003-22) |
| No reactivation (L6994) | UC-CLI-009, BR-CLI-008 | deliberate: "Reactivar" as for suppliers (c-04 option (c), approved for customers with the 7a list): an INACTIVO customer at once, a BLOQUEADO one through a new round |
| Profiles VENTAS_AUX (client.view, create, edit), VENTAS_REV (view, review), COM_GER (view, approve, block); plan CLIENT "Captura ≠ Revisión ≠ Aprobación…" (L6958-6961) | `PERMISSIONS.md`, `customer.*` | same profiles with the codes renamed (`customer.read`, `customer.update`; 2026-11-11), seeded with the build of 7a; deliberate: `VENTAS_AUX` also holds `account.read` and `dimension.read` (user's decision 2026-11-24, so the dialog lists the accounts and dimensions), and the profiles' sales permissions (`sale.*`) come with UC-SAL (designed with 7b-1, `PERMISSIONS.md`, "SAL"); the plan is display text only (ADR-0017) |
| Permission checks only in the browser (`can29`) (L6997-6998) | every endpoint | deliberate: BR-APR-005 |
| Log events CLIENTE_GUARDADO and CLIENTE_ENVIADO_REVISION only; review, approval, rejection and baja log nothing (L6993) | audit `customer.create`, `customer.update`, `customer.validate`, `customer.approve`, `customer.reject`, `customer.stop`, `customer.reactivate` | deliberate: every write is audited (ADR-0010) |
| Consumer final: `id 2` or NIT `CF` forced ACTIVO, CONSUMIDOR_FINAL, no credit, not exempt, the `CTA` accounts (L6964); the seed's CF record is lost and id 2 is turned into it (quirk, `seedMaster` L3589-3593) | BR-CLI-007, UC-CLI-004 E7, UC-CLI-008 E6 | deliberate: one consumer final per company, created with it, ACTIVO without approval; its NIT, type, credit, exemption, accounts and dimensions cannot change and it is never stopped; no other customer is turned into it; no migration fills the defaults as `ensureClientDefaults29` does (the seeds make the consumer final and six customers of the first company) |
| Mass billing creates its customers ACTIVO with no approval (`ensureClients49` L8528) | none | deliberate: not ported; every customer but the consumer final goes through approval (BR-CLI-001); batch billing is UC-BIL (designed with slice 21, 2026-12-11, `UseCase-BIL.md`) |
| The form's notes: the credit check at the sale, the exemption's control, the expected entry of a sale and the dimensions it carries (L6990-6991) | none | deferred: the notes themselves; the sale does what they describe, built with 7b-1 (UC-SAL-003: BR-SAL-004, BR-SAL-007, BR-SAL-014, BR-SAL-016) |
| The sale's use of the customer: the invoice's gate messages (L7000), the point-of-sale customer picker (L7002), the exempt totals (L7004), the sale's credit, exemption and branch checks (L7006) | UC-SAL-003 | built with 7b-1 (UC-SAL-003, `UseCase-SAL.md`, "Prototype parity": the gate's checks at the issue, the exempt totals, the credit, exemption and branch checks; the branch precedence is BR-SAL-016); the counter's picker designed with 7d (`UseCase-POS.md`, "Module Overview": the `ACTIVO` customers searched by code, NIT or name, the consumer final by default) |

---

## Use Cases by Actor

### Sales assistant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-CLI-003 | Request a new customer | `POST /api/v1/customers` | `customer.create` | BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-012, BR-SAL-007, BR-NUM-002, BR-APR-005 |
| UC-CLI-010 | Load a roster batch | `POST /api/v1/customer-batches` | `customer.create` | BR-CLI-014, BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-013, BR-APR-005 |
| UC-CLI-015 | Replace an institutional customer's contracts | `PUT /api/v1/customers/{id}/contracts` | `customer.update` | BR-CLI-016, BR-BIL-005, BR-CLI-013, BR-APR-005 |
| UC-CLI-023 | Replace a contract's lines | `PUT /api/v1/customers/{id}/contracts/{contractId}/lines` | `customer.update` | BR-BIL-005, BR-CLI-016, BR-APR-005 |
| UC-CLI-024 | Set a contract line's rate from a date | `POST /api/v1/customers/{id}/contracts/{contractId}/lines/{lineId}/rates` | `customer.update` (with `sale_price.update`) | BR-BIL-006, BR-APR-005 |
| UC-CLI-004 | Change a customer | `PATCH /api/v1/customers/{id}` | `customer.update` | BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-004, BR-CLI-007, BR-CLI-011, BR-CLI-012, BR-SAL-007, BR-APR-002, BR-APR-005 |

### Sales reviewer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-CLI-005 | Validate a customer | `POST /api/v1/customers/{id}/validate` | `customer.review` | BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005 |
| UC-CLI-012 | Validate a roster batch | `POST /api/v1/customer-batches/{id}/validate` | `customer.review` | BR-CLI-014, BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005 |
| UC-CLI-018 | Reject a roster batch | `POST /api/v1/customer-batches/{id}/reject` | `customer.review` (step `VALIDATION`) or `customer.approve` (step `APPROVAL`) | BR-CLI-014, BR-CLI-001, BR-APR-002, BR-APR-005 |
| UC-CLI-007 | Reject a customer | `POST /api/v1/customers/{id}/reject` | `customer.review` (under review) or `customer.approve` (awaiting approval) | BR-CLI-001, BR-APR-002, BR-APR-005 |

### Commercial manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-CLI-027 | Create a draft of the store-credit matrix | `POST /api/v1/store-credit-matrices` | `store_credit_matrix.prepare` | BR-CLI-019, BR-CLI-020, BR-APR-005 |
| UC-CLI-028 | Change a draft's ranges | `PUT /api/v1/store-credit-matrices/{id}/ranges` | `store_credit_matrix.prepare` (the creator) | BR-CLI-019, BR-CLI-020, BR-APR-005 |
| UC-CLI-032 | Discard a matrix draft | `POST /api/v1/store-credit-matrices/{id}/discard` | `store_credit_matrix.prepare` (the creator) or `store_credit_matrix.approve` | BR-CLI-020, BR-APR-005 |
| UC-CLI-029 | Submit a matrix draft for approval | `POST /api/v1/store-credit-matrices/{id}/submit` | `store_credit_matrix.prepare` | BR-CLI-020, BR-CLI-019, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-CLI-030 | Approve a matrix version | `POST /api/v1/store-credit-matrices/{id}/approve` | `store_credit_matrix.approve` | BR-CLI-020, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-CLI-033 | Reject a matrix version | `POST /api/v1/store-credit-matrices/{id}/reject` | `store_credit_matrix.approve` | BR-CLI-020, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-CLI-006 | Approve a customer | `POST /api/v1/customers/{id}/approve` | `customer.approve` | BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005 |
| UC-CLI-017 | Approve a roster batch | `POST /api/v1/customer-batches/{id}/approve` | `customer.approve` | BR-CLI-014, BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005 |
| UC-CLI-008 | Deactivate or block a customer | `POST /api/v1/customers/{id}/stop` | `customer.block` | BR-CLI-001, BR-CLI-007, BR-CLI-009, BR-APR-005 |
| UC-CLI-009 | Reactivate a customer | `POST /api/v1/customers/{id}/reactivate` | `customer.block` | BR-CLI-001, BR-CLI-008, BR-APR-005 |
| UC-CLI-013 | See the clean-up proposal | `GET /api/v1/customers/cleanup-proposal` | `customer.block` | BR-CLI-015, BR-CLI-009, BR-APR-005 |
| UC-CLI-014 | Confirm a clean-up | `POST /api/v1/customers/cleanup` | `customer.block` | BR-CLI-015, BR-CLI-001, BR-CLI-009, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-CLI-026 | The store-credit matrix versions | `GET /api/v1/store-credit-matrices` | `store_credit.read` | BR-CLI-019, BR-CLI-020, BR-APR-002, BR-APR-005 |
| UC-CLI-031 | See a store-credit matrix version | `GET /api/v1/store-credit-matrices/{id}` | `store_credit.read` | BR-CLI-019, BR-CLI-020, BR-APR-002, BR-APR-005 |
| UC-CLI-001 | List customers | `GET /api/v1/customers` | `customer.read` | BR-CLI-001, BR-CLI-005, BR-APR-005 |
| UC-CLI-002 | See a customer and its approval history | `GET /api/v1/customers/{id}` | `customer.read` | BR-CLI-005, BR-CLI-007, BR-APR-002, BR-APR-005 |
| UC-CLI-025 | List service contracts | `GET /api/v1/customer-contracts` | `customer.read` | BR-BIL-005, BR-BIL-006, BR-CLI-016, BR-APR-005 |
| UC-CLI-011 | List roster batches | `GET /api/v1/customer-batches` | `customer.read` | BR-CLI-014, BR-APR-005 |
| UC-CLI-016 | See a roster batch | `GET /api/v1/customer-batches/{id}` | `customer.read` | BR-CLI-014, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**The customer's shape** (`CustomerResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `code` | `CLI-YYYY-NNNNNN` |
| `status` | `PENDIENTE_VALIDACION`, `PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`, `BLOQUEADO` |
| `finalConsumer` | Boolean: the company's "Consumidor Final" (BR-CLI-007) |
| `legalName`, `tradeName`, `nit`, `contactName`, `email`, `phone`, `address` | Texts; `nit` normalised (`CF` for the consumer final); the optional ones `null` when empty |
| `customerType` | `EMPRESA`, `PERSONA` (T-AR, "Persona individual"), `FUNDACION`, `GOBIERNO`, `OTRO`; `CONSUMIDOR_FINAL` for the consumer final only |
| `idKind` | T-AR: `NIT` (default) or `CUI` (only for a `PERSONA`): what `nit` holds (BR-CLI-002 as revised) |
| `segment` | T-AR: `SOCIO`, `EMPLEADO`, `PUBLICO`, `INSTITUCIONAL` or `ANTERIOR` (BR-CLI-013); `PUBLICO` for the consumer final |
| `employeeCode` | T-AR: the company's own employee code, or `null`; set for a `SOCIO` (BR-CLI-013) |
| `fiscalVerified` | Boolean: "Perfil fiscal verificado (RTU)" (BR-CLI-010, BR-CLI-011) |
| `creditEnabled`, `creditLimit`, `creditDays` | Boolean; cents; days (both 0 for a cash customer, BR-CLI-003) |
| `vatExempt`, `exemptionDocument`, `exemptionValidUntil` | Boolean; text; ISO date (`null` both when not exempt, BR-SAL-007) |
| `vatWithholdingAgent` | Slice 14f: Boolean, "Agente de retención de IVA" (false by default): only its receipts withhold IVA (BR-CLI-017, BR-SAL-035); a sensitive change: setting or clearing it starts a new approval round (BR-CLI-004, since the security review of 2026-12-11) |
| `associate` | Boolean, read only since T-AR: `segment` is `SOCIO` (the associate discount at the till of slice 12d, BR-SAL-024); kept until the segment discount (T-PRICE) replaces its readers. Not in the request body (`UNKNOWN_FIELD`) |
| `receivablesAccount`, `salesAccount`, `vatDebitAccount` | `{ id, code, name, status }` or `null` (the system account of the role applies, BR-COA-007) |
| `defaultBranch`, `costCenter`, `businessLine`, `project` | `{ id, code, name, active }` or `null` |
| `stopReason`, `stoppedAt`, `stoppedBy` | Why, when and by whom it became INACTIVO or BLOQUEADO; `null` otherwise |
| `contracts` | T-AR stage 4, UC-CLI-002 and UC-CLI-015 only (absent from the list): the customer's contracts by reference, each `{ id, reference, businessLine { id, code, name, active } or null, unit, validFrom, validTo, version }` (BR-CLI-016); `[]` when none |
| `round` | The current round: `{ number, status, submittedBy, validatedBy }` (user ids, `null` while not done); `null` for the consumer final, which has none |
| `receivablesBalance` | 7b-1: cents, what the customer owes on its live credit sales, the stored C-005 figure of `sales` (`customer_balance`), `0` when nothing; `null` when the session does not hold `sale.read`. Every endpoint of this file answers it on the same terms, the pattern of `payablesBalance` (UC-SUP) |

The request body of UC-CLI-003 and UC-CLI-004 holds the same fields but `code`, `status`, `finalConsumer`, `associate`, `round` and the stop fields, an account or a dimension as its id (`receivablesAccountId`, `salesAccountId`, `vatDebitAccountId`, `defaultBranchId`, `costCenterId`, `businessLineId`, `projectId`). Limits: `legalName` 1 to 200 characters, `tradeName` up to 200, `contactName` up to 120, `email` up to 254 and shaped like an address, `phone` up to 30, `address` up to 300, `exemptionDocument` up to 60; `nit` after normalisation (punctuation and leading zeros removed) 2 to 13 characters, digits with an optional final `K`, the first not 0 (`CF` is refused, BR-CLI-002), or with `idKind` `CUI` 13 digits after spaces and hyphens are removed (a leading zero kept; `INVALID_FORMAT` with `params.format` `cui`, else `nit`); `customerType` one of the five (`CONSUMIDOR_FINAL` is refused); `segment` one of the four a person chooses (required on a create; `ANTERIOR` is refused, `NOT_ALLOWED_VALUE`, but a body may repeat a stored `ANTERIOR`); `employeeCode` 1 to 20 characters, trimmed; `idKind` `NIT` or `CUI` (default `NIT`); `creditLimit` 0 to 99 999 999 999 cents; `creditDays` 0 to 365; `exemptionValidUntil` an ISO date. Checked on the customer as it will be stored (the stored values with the change applied), so a PATCH that only switches credit on for a customer with a limit of 0 is refused: with `creditEnabled` true, `creditLimit` and `creditDays` above 0 (`OUT_OF_RANGE`, `min` 1); with it false both 0 (a change that switches credit off sets them to 0; a body that sends either above 0 with credit off gets `OUT_OF_RANGE`, `max` 0) (BR-CLI-003); with `vatExempt` true, `exemptionDocument` and `exemptionValidUntil` present (`REQUIRED`); with it false both `null` (a change that switches the exemption off clears them; a body that sends either with the exemption off gets `NOT_ALLOWED_VALUE`) (BR-SAL-007). T-AR (BR-CLI-013, BR-CLI-002), also on the merged record: credit on with a segment `EMPLEADO` or `PUBLICO` gets `NOT_ALLOWED_VALUE` on `creditEnabled` with `params.segment` (a change to such a segment sends `creditEnabled` false in the same body); a `SOCIO` without an employee code gets `REQUIRED` on `employeeCode` when the body sends the segment or the code; `idKind` `CUI` with a `customerType` other than `PERSONA` gets `NOT_ALLOWED_VALUE` on `idKind` (`params.allowed` `["NIT"]`); a change of `idKind` alone reads the stored `nit` again by the new kind.

- [UC-CLI-001: List customers](CLI/UC-CLI-001.md)

- [UC-CLI-002: See a customer and its approval history](CLI/UC-CLI-002.md)

- [UC-CLI-003: Request a new customer](CLI/UC-CLI-003.md)

- [UC-CLI-004: Change a customer](CLI/UC-CLI-004.md)

- [UC-CLI-005: Validate a customer](CLI/UC-CLI-005.md)

- [UC-CLI-006: Approve a customer](CLI/UC-CLI-006.md)

- [UC-CLI-007: Reject a customer](CLI/UC-CLI-007.md)

- [UC-CLI-008: Deactivate or block a customer](CLI/UC-CLI-008.md)

- [UC-CLI-009: Reactivate a customer](CLI/UC-CLI-009.md)

- [UC-CLI-010: Load a roster batch](CLI/UC-CLI-010.md)

- [UC-CLI-011: List roster batches](CLI/UC-CLI-011.md)

- [UC-CLI-012: Validate a roster batch](CLI/UC-CLI-012.md)

- [UC-CLI-016: See a roster batch](CLI/UC-CLI-016.md)

- [UC-CLI-017: Approve a roster batch](CLI/UC-CLI-017.md)

- [UC-CLI-018: Reject a roster batch](CLI/UC-CLI-018.md)


- [UC-CLI-013: See the clean-up proposal](CLI/UC-CLI-013.md)

- [UC-CLI-014: Confirm a clean-up](CLI/UC-CLI-014.md)

- [UC-CLI-015: Replace an institutional customer's contracts](CLI/UC-CLI-015.md)

- [UC-CLI-023: Replace a contract's lines](CLI/UC-CLI-023.md)

- [UC-CLI-024: Set a contract line's rate from a date](CLI/UC-CLI-024.md)

- [UC-CLI-025: List service contracts](CLI/UC-CLI-025.md)

- [UC-CLI-026: The store-credit matrix versions](CLI/UC-CLI-026.md)

- [UC-CLI-027: Create a draft of the store-credit matrix](CLI/UC-CLI-027.md)

- [UC-CLI-028: Change a draft's ranges](CLI/UC-CLI-028.md)

- [UC-CLI-029: Submit a matrix draft for approval](CLI/UC-CLI-029.md)

- [UC-CLI-030: Approve a matrix version](CLI/UC-CLI-030.md)

- [UC-CLI-031: See a store-credit matrix version](CLI/UC-CLI-031.md)

- [UC-CLI-032: Discard a matrix draft](CLI/UC-CLI-032.md)

- [UC-CLI-033: Reject a matrix version](CLI/UC-CLI-033.md)

## Implementation Status

Designed 2026-11-24 (roadmap increment 7a; the use case list approved by the user as is on 2026-11-24). Backend built 2026-11-24, with the user's decisions after the design: `VENTAS_AUX` holds `account.read` and `dimension.read`; the consumer final's exception to the state-change guard is accepted (ADR-0017, amendment 4); BR-NUM-002 and BR-APR-005 name `CLI` and the sales profiles.

- `approval`: the migration `apr_customer_subject` (`V20261124120000`, ADR-0017 amendment 4) and `SubjectType.CUSTOMER`. `numbering`: the series type `CLI` in `SERIES_TYPES` (no migration: `number_sequence.type` already admits it).
- T-REF stage 4 (2026-12-24, BR-SAL-050): UC-CLI-002 answers `refundsOwed` through `partners.api.CustomerHolds`, implemented by `sales`; absent without `sale.read` (TC-CLI-002-07). The customer page shows it beside the balance, with the link to "Por reembolsar" (web, 2026-12-25; on screen in TC-SAL-064-10).
- `partners.cli`: `CliCodes` (the codes and permissions of the registries), `CustomerController`, `CustomerService` (plain SQL as the suppliers': the customer row locked `FOR UPDATE`, then its round; db-reviewer 2026-11-24: a change of the NIT is a key update, so with `FOR NO KEY UPDATE` an edit and a credit sale that inserts a row referencing the customer before locking it could deadlock. For 7b: the sale locks the customer before it inserts anything that references it), `CustomerModels`; `partners.api.CustomerHolds` with `balance(customerId)` only, and no implementation yet (the stop adds every holder's balance; none is 0). The check of BR-CLI-012 is the one the suppliers use, moved to `partners.common.RoleSiblingAccounts` (with the round views, the reject body and the NIT and search helpers both share); it is internal: `sales` will need it published in `partners.api` with 7b, as `SupplierAccounts`.
- The migration `cli_customer` (`V20261124120100`): the table, its guard with the consumer final's exception (table checks for its shape, the trigger for the columns that never change), the indexes with their plans, no counter, and the owner-only function `customer_final_consumer_create(tenant)` that the seeds and the `partners` test fixtures call. The application role has no grant on `final_consumer` and cannot call the function.
- Seeds: the three sales profiles and `customer.read` for `CONTADOR`, `TESORERIA` and `AUDITOR` (`020`), three sales users per demo company (`030`), and `110_demo_customers.sql`: each company's consumer final and six customers of the first company.
- Tests: `partners` `CustomerApiTest` and `CustomerDatabaseTest` (the guards broken as the owner role, the grants as the application role).
- Departures, for the user: the bank-account part of TC-CLI-003-10 (BR-CLI-012) lives in `purchasing` (`CustomerBankLedgerApiTest`): `treasury`'s `AccountHolds` is not reachable from `partners`' tests, and the design had left it for 7b; it names the IVA debit role on an asset account so that a bank account can stand beside it (nothing ties a role to a family). UC-CLI-004 E1 has no test case of its own; TC-CLI-004-08 checks it. TC-CLI-005-03 does not move the clock: it takes "today" from the application's clock the way the service does (the test clock carries UTC whatever zone it is given). The web was built the same day (below).
- Web (2026-11-24, area `partners`, `web/projects/areas/partners/src/customers/`): "Clientes" (`/socios/clientes`, menu entry under "Socios de negocio" with `customer.read`), the customer's page (`/socios/clientes/{id}`), the request and change dialog, "Inactivar o bloquear", "Reactivar" and the tray "Aprobación de clientes" (`/socios/clientes/aprobaciones/por-revisar`, `/por-aprobar`), parallel to the suppliers'. The pure rules (`customer-rules.ts`, with its spec) mirror BR-CLI-004 (with the fiscal mark switched on), BR-CLI-007, BR-CLI-010 and BR-CLI-012; the account pickers' rule is shared with the suppliers' (`partners/src/common/role-siblings.ts`, the web side of `partners.common.RoleSiblingAccounts`). Each approval round is a `bba-stepper` (an open round also shows the stage it waits for), where the supplier page still lists its rounds inline. The e2e cases are `web/e2e/partners.customers.spec.ts` (the first company's seeds read only; the second company's sales users create the customers they change). Departures, for the user: the new customer's dialog shows the credit limit and days only when "Modalidad" is "De crédito", and the constancia and its validity only when "Condición de IVA" is "Exento de IVA" (a hidden field is sent as 0 or `null`, as BR-CLI-003 and BR-SAL-007 need); "Contrato o proyecto" is the project picker (the open question of 7a stands); the validation's confirmation lists the credit terms, the exemption and the three effective accounts in one sentence; the "missing" note under "Validar" compares the exemption's validity with today in Guatemala as the browser computes it (the API decides). Left out until UC-SAL (7b): the balance columns, "Cartera abierta", "Facturar" and the customer's invoices; UC-CLI-008 E5 is never raised until then (the stop dialog already shows its `params.balance` formatted). Built with the web of 7b-1 (2026-11-25): for who reads the sales, the tile "Cartera abierta" (the company's total, not a filter), the column "Saldo" and "Disponible Q …" under "Crédito" on the list, and on the page the section "Ventas y cuentas por cobrar" ("Saldo CxC", "Disponible", "Límite", the latest 10 sales and "Ver todas las facturas"); "Facturar" for `sale.create` on an ACTIVO customer's row and page opens `/ventas/nueva?cliente=…`. Departure: below 1600 px the list's "Contacto" column moves to the customer's page, to make room for "Saldo" and "Facturar".
- Fix round 2026-11-24 (security review and parity check of 7a, the user's decisions of the same day; the supplier side in `UseCase-SUP.md`, "Implementation Status"): the own IVA debit account is only the `VAT_DEBIT` role's account (BR-CLI-012; `partners.common.RoleSiblingAccounts.ROLE_ONLY`, shared with the suppliers' and `purchasing`'s check; TC-CLI-003-10), and the dialog shows the system account instead of a picker (a customer saved before with an own one keeps a picker of that account alone, to clear it); a change of the legal name clears the fiscal mark in place, and marking it again in the same change restarts approval (BR-CLI-011; `CustomerField.fiscalDetail`; TC-CLI-004-14); NITs are compared and stored without leading zeros (BR-CLI-002; `PartnerText.parseNit`; the migration `cli_nit_leading_zeros` normalised the stored ones and stops on two customers of a company that would share a NIT; the check refuses a leading zero; TC-CLI-003-05, TC-CLI-003-09); final approval checks BR-CLI-010 again (UC-CLI-006 E5, TC-CLI-006-07). The web: the duplicate NIT says "Ya existe otro cliente con ese NIT." (the prototype's text), GOBIERNO reads "Entidad pública", the dialog switches the fiscal mark off when the NIT or the legal name changes and says why, and the tray "Aprobación de clientes" reads every page of the list instead of the first 200 (as the suppliers' tray).

- T-AR stage 3 (2026-12-08), the roster batch (BR-CLI-014; UC-CLI-010..012 and UC-CLI-016..018, the list's UC-CLI-011/012 split into one operation per use case by the orchestrator): the migration `cli_customer_batch` (`customer_batch`, written once and frozen; `customer.batch_id`, set only on insert into a batch of the same transaction, as a `SOCIO` `PERSONA`; the deferred member count; db-reviewer PASS, its list-count warning fixed by one grouped statement); `partners.cli` `CustomerBatchController`, `CustomerBatchService`, `CustomerBatchModels` and `CustomerBodyReader` (the body reading moved out of `CustomerController`, so a row is read as UC-CLI-003's body, its errors under `rows[n].`); `CustomerService.create` split into `checkNew` and `insert`. The bulk steps call `approval.api.Approvals` per member, unchanged (decision 1 a). Tests: `CustomerBatchApiTest` (invented names only), web `roster-rules.spec.ts`, e2e `partners.customer-batches.spec.ts` (TC-CLI-010-01, TC-CLI-012-01, TC-CLI-017-01). Web: the tab "Lotes" of the tray, "Cargar padrón" and the batch's page; V231's navy workspace on the customer list, page, tray and their dialogs. Departures from the list: the members are locked `FOR UPDATE` (the single actions' lock), not `FOR NO KEY UPDATE`, and the batch row is never locked (it never changes); the bulk step loops over the members (each through the engine) instead of one statement per kind; a member's step is read from its status and version; a member validated alone joins the batch's approval.

- T-AR stage 4 (2026-12-08), the clean-up and the institutional contracts (BR-CLI-015, BR-CLI-016; UC-CLI-013..015): the migration `cli_customer_contract` (`customer_contract`, written only while its customer is `INSTITUCIONAL`, by its guard; no customer constraint restated); `partners.cli` `CustomerCleanupController`, `CustomerCleanupService` (the chosen customers locked `FOR UPDATE` in id order, checked again under the lock, stopped in one statement), `CustomerContracts` (the set matched by reference ignoring case, in the caller's transaction) and `CustomerService.replaceContracts` (UC-CLI-004's lock); `partners.api.CustomerHolds.owed` (what each customer owes whatever the session may read, one read; `sales` answers it from C-005, the default asks `balance` for each), which `SaleCustomerHolds.balances` now uses too. Tests: `partners` `CustomerCleanupApiTest`, `CustomerContractApiTest`; `integrations` `SaleCustomerApiTest` (TC-CLI-013-02, TC-CLI-014-06: a balance needs `sales`); e2e `partners.customer-cleanup.spec.ts` (TC-CLI-014-01, TC-CLI-015-01). Web: "Depuración de clientes" from the customer list (with `customer.block`) and "Contratos" on an institutional customer's page with "Editar contratos"; the rail is T-UI's and was not touched. Departures from the list: the item of UC-CLI-013 carries no `version` and UC-CLI-014 sends ids only (the re-check under the lock is the control); the refusal `PENDING_ROUND` is not raised (an ACTIVO customer has no open round, so it is `STATUS`); the contracts are saved by their own action on the customer's page, not in the customer's form; a contract's business line is checked active only when new or changed; a contract may change while the customer is under review, never once it is stopped or rejected (E5, a choice of this stage).

| UC | Status |
|---|---|
| UC-CLI-001 | Implemented (backend and web, 2026-11-24); 7b-1 A3 (`receivablesBalance`, `receivablesTotal`): backend built 2026-11-25 (TC-SAL-003-21), web built 2026-11-25 (the tile "Cartera abierta", the column "Saldo", "Disponible" and "Facturar" on an ACTIVO row; TC-SAL-003-23); V270 slice A3 (built 2026-12-15) removes slice 20f's deductions from the balance (the code follows); 2026-12-21 (UC-CLI-001 A5): the approvals tray (menu and its three routes) opens for `customer.review`, `customer.approve` or `customer.create` (`MenuEntry.anyOf`, `requireAnyPermission`), `lotes/:id` keeps `customer.read`; e2e TC-CLI-001-10 (`partners.customers.spec.ts`) Revision UX-19 (`barred` on each queue item, BR-APR-008): backend built 2026-12-21 (track `api-queues`, TC-CLI-001-11), web adoption pending. Revision PARTNERS-09 (`round` people named, `waitingSince`): built 2026-12-21; web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): web adopts `barred` on the tray and the list (a reason line, no action). |
| UC-CLI-002 | Implemented (backend and web, 2026-11-24); 7b-1 A3 (`receivablesBalance`): backend built 2026-11-25 (TC-SAL-003-21), web built 2026-11-25 (the section "Ventas y cuentas por cobrar" and "Facturar"; TC-SAL-003-23); 7b-2 A3 (the customer's receipts, "Registrar cobro", "Antigüedad") designed 2026-11-25 (TC-SAL-009-01): its backend is UC-SAL-007's, built 2026-11-25; web built 2026-11-25 (the latest 10 receipts, "Ver todos los cobros", "Registrar cobro", "Antigüedad" and "Pagada" on the latest sales); 10a-2 (backend and web 2026-11-27): a returned cheque's receipt listed "Devuelto" and the balance back by its amount, tested under UC-SAL-011 (TC-SAL-011-10); V270 slice A3 (built 2026-12-15) removes slice 20f's deductions from the balance (the code follows) |
| UC-CLI-003 | Implemented (backend and web, 2026-11-24); slice 12d (2026-12-07): `associate` backend (stage 3) and web (stage 4: "Asociado" in the dialog's "Crédito" section, never for the consumer final) |
| UC-CLI-004 | Implemented (backend and web, 2026-11-24); slice 12d (2026-12-07): `associate` a sensitive field, backend (stage 3) and web (stage 4: its change warns that approval restarts; "Asociado: Sí/No" on the customer's page) |
| UC-CLI-005 | Implemented (backend and web, 2026-11-24) |
| UC-CLI-006 | Implemented (backend and web, 2026-11-24) |
| UC-CLI-007 | Implemented (backend and web, 2026-11-24) |
| UC-CLI-008 | Implemented (backend and web, 2026-11-24); E5 (open receivables, `CLI_HAS_BALANCE`) live since 2026-11-25: `sales` implements `partners.api.CustomerHolds` from C-005 (TC-SAL-003-22); the balance lowered by receipts designed with increment 7b-2 (2026-11-25, TC-SAL-009-20), backend built 2026-11-25 |
| UC-CLI-009 | Implemented (backend and web, 2026-11-24) |
| UC-CLI-010 | Implemented (backend and web, 2026-12-08, T-AR stage 3) |
| UC-CLI-011 | Implemented (backend and web, 2026-12-08, T-AR stage 3); the batch page `lotes/:id` keeps `customer.read`, 2026-12-21 |
| UC-CLI-012 | Implemented (backend and web, 2026-12-08, T-AR stage 3) |
| UC-CLI-016 | Implemented (backend and web, 2026-12-08, T-AR stage 3) |
| UC-CLI-017 | Implemented (backend and web, 2026-12-08, T-AR stage 3) |
| UC-CLI-018 | Implemented (backend and web, 2026-12-08, T-AR stage 3) |
| UC-CLI-013 | Implemented (backend and web, 2026-12-08, T-AR stage 4) |
| UC-CLI-014 | Implemented (backend and web, 2026-12-08, T-AR stage 4) |
| UC-CLI-015 | Implemented (backend and web, 2026-12-08, T-AR stage 4); revision of slice 20b (`frequency`, `branchId`, `projectId`, E6, A2: a referenced contract ended, not deleted) implemented 2026-12-11, tested under UC-CLI-023 (TC-CLI-023-07) |
| UC-CLI-023 | Implemented (backend and web, slice 20b, 2026-12-11) |
| UC-CLI-024 | Implemented (backend and web, slice 20b, 2026-12-11) |
| UC-CLI-025 | Implemented (backend and web, slice 20b, 2026-12-11) |
| UC-CLI-026 | Implemented 2026-12-14 (V270 A1; backend and web) |
| UC-CLI-027 | Implemented 2026-12-14 (V270 A1; backend and web) |
| UC-CLI-028 | Implemented 2026-12-14 (V270 A1; backend and web) |
| UC-CLI-029 | Implemented 2026-12-14 (V270 A1; backend and web) |
| UC-CLI-030 | Implemented 2026-12-14 (V270 A1; backend and web) |
| UC-CLI-031 | Implemented 2026-12-14 (V270 A1; backend and web) |
| UC-CLI-032 | Implemented 2026-12-14 (V270 A1; backend and web) |
| UC-CLI-033 | Implemented 2026-12-14 (V270 A1; backend and web) |

V270 build, track T-AR, slice A1 (designed 2026-12-14, the user's approved list of the same day): UC-CLI-026..033, the store-credit matrix and its versions. Built 2026-12-14 (backend and web; api tests TC-CLI-026-01..04, 027-01..04, 028-01..06, 029-02..05, 030-02..06, 031-01..02, 032-01..02, 033-01..02; e2e TC-CLI-029-01 and TC-CLI-030-01). The slice also adds the migration `cli_store_credit_matrix`, `partners.api.StoreCreditMatrices` and the subject `STORE_CREDIT_MATRIX` (ADR-0017 amendment 21, registered by the orchestrator's registration migration).

Slice 20f's change to UC-CLI-001 and UC-CLI-002 (the balance less live payroll deductions) was removed by V270 slice A3 (2026-12-15).

Increment 7b-1 (designed 2026-11-24 with UC-SAL, built 2026-11-25, backend and web) changes three of these, each marked "7b-1" in its text, with their test cases under UC-SAL-003: UC-CLI-001 (A3, `receivablesBalance` and `receivablesTotal`, "Saldo", "Cartera abierta", "Facturar"), UC-CLI-002 (A3, the section "Ventas y cuentas por cobrar" and "Facturar") and UC-CLI-008 (E5 live, `sales` implementing `CustomerHolds`). `partners` gains `partners.api.Customers` and `partners.api.CustomerAccounts` (`UseCase-SAL.md`, "Entities").

Increment 7b-2 (designed 2026-11-25 with UC-SAL-006..010, backend built 2026-11-25) changes two of these, each marked "7b-2" in its text, with their test cases under UC-SAL-009: UC-CLI-002 (A3: the customer's receipts, "Registrar cobro", "Antigüedad") and UC-CLI-008 (E5: the balance lowered by receipts). `partners` gains nothing: the receipt locks the customer through `Customers.lock`, which exists.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-CLI-005..007, UC-CLI-012, UC-CLI-017, UC-CLI-018, UC-CLI-030, UC-CLI-033 |
| `AUTH_FORBIDDEN` | 403 | UC-CLI-001..018, UC-CLI-023..033 (UC-CLI-024 also with `sale_price.update`) |
| `AUTH_UNAUTHENTICATED` | 401 | UC-CLI-001..018, UC-CLI-023..033 |
| `CLI_CLEANUP_REFUSED` | 409 | UC-CLI-014 |
| `CLI_CONTRACT_LINE_KIND_INVALID` | 422 | UC-CLI-023 (20b) |
| `CLI_CONTRACT_PROJECT_REQUIRED` | 422 | UC-CLI-015 (20b), UC-CLI-023 |
| `CLI_RATE_BEFORE_BILLED` | 422 | UC-CLI-024 (20b) |
| `CLI_FINAL_CONSUMER_FIXED` | 409 | UC-CLI-004, UC-CLI-008 |
| `CLI_HAS_BALANCE` | 409 | UC-CLI-008 |
| `CLI_MATRIX_NOT_DRAFT_CREATOR` | 403 | UC-CLI-028, UC-CLI-029, UC-CLI-032 (V270 A1) |
| `CLI_MATRIX_OPEN` | 409 | UC-CLI-027 (V270 A1) |
| `CLI_MATRIX_RANGES_INVALID` | 422 | UC-CLI-028 (E3), UC-CLI-029 (E3) (V270 A1) |
| `CLI_MATRIX_STATUS_INVALID` | 409 | UC-CLI-028, UC-CLI-029, UC-CLI-030, UC-CLI-032, UC-CLI-033 (V270 A1) |
| `CLI_NOT_QUALIFIED` | 422 | UC-CLI-005, UC-CLI-006, UC-CLI-012, UC-CLI-017 |
| `CLI_STATUS_INVALID` | 409 | UC-CLI-004..009, UC-CLI-012, UC-CLI-015, UC-CLI-017, UC-CLI-018, UC-CLI-023, UC-CLI-024 |
| `CSRF_TOKEN_INVALID` | 403 | UC-CLI-003..009, UC-CLI-010, UC-CLI-012, UC-CLI-014, UC-CLI-015, UC-CLI-017, UC-CLI-018, UC-CLI-023, UC-CLI-024, UC-CLI-027..030, UC-CLI-032, UC-CLI-033 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-CLI-003, UC-CLI-010, UC-CLI-014, UC-CLI-027 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-CLI-003, UC-CLI-010, UC-CLI-014, UC-CLI-027 |
| `PAGE_SIZE_INVALID` | 400 | UC-CLI-001, UC-CLI-011, UC-CLI-013, UC-CLI-025 |
| `QUERY_PARAM_INVALID` | 400 | UC-CLI-001, UC-CLI-011, UC-CLI-013, UC-CLI-025, UC-CLI-026 |
| `RESOURCE_NOT_FOUND` | 404 | UC-CLI-002..009, UC-CLI-012, UC-CLI-015..018, UC-CLI-023, UC-CLI-024, UC-CLI-028..033 |
| `SERVICE_UNAVAILABLE` | 503 | UC-CLI-003, UC-CLI-010 |
| `SORT_FIELD_INVALID` | 400 | UC-CLI-001, UC-CLI-011, UC-CLI-013, UC-CLI-025, UC-CLI-026 |
| `VALIDATION_FAILED` | 400 | UC-CLI-003, UC-CLI-004, UC-CLI-007, UC-CLI-008, UC-CLI-010, UC-CLI-014, UC-CLI-015, UC-CLI-018, UC-CLI-023, UC-CLI-024, UC-CLI-027 (the missing key), UC-CLI-028, UC-CLI-033 |
| `VERSION_CONFLICT` | 412 | UC-CLI-004..009, UC-CLI-012, UC-CLI-015, UC-CLI-017, UC-CLI-018, UC-CLI-023, UC-CLI-028..030, UC-CLI-032, UC-CLI-033 |
| `VERSION_REQUIRED` | 428 | UC-CLI-004..009, UC-CLI-012, UC-CLI-015, UC-CLI-017, UC-CLI-018, UC-CLI-023, UC-CLI-028..030, UC-CLI-032, UC-CLI-033 |

No field error code is added: the generic list covers every field refusal.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `customer.read` | UC-CLI-001, UC-CLI-002, UC-CLI-011, UC-CLI-016, UC-CLI-025 (20b) | `ADMIN`, `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CONTADOR`, `TESORERIA`, `AUDITOR`; since 20 `RRHH`, `OPE_JEF` |
| `customer.create` | UC-CLI-003, UC-CLI-010 | `ADMIN`, `VENTAS_AUX` |
| `customer.update` | UC-CLI-004, UC-CLI-015, UC-CLI-023, UC-CLI-024 (20b; UC-CLI-024 also `sale_price.update`, checked by the service) | `ADMIN`, `VENTAS_AUX` |
| `customer.review` | UC-CLI-005, UC-CLI-007 (under review), UC-CLI-012, UC-CLI-018 (step `VALIDATION`) | `ADMIN`, `VENTAS_REV` |
| `customer.approve` | UC-CLI-006, UC-CLI-007 (awaiting approval), UC-CLI-017, UC-CLI-018 (step `APPROVAL`) | `ADMIN`, `COM_GER` |
| `customer.block` | UC-CLI-008, UC-CLI-009, UC-CLI-013, UC-CLI-014 | `ADMIN`, `COM_GER` |
| `store_credit.read` | UC-CLI-026, UC-CLI-031 (V270 A1; also UC-SAL-049, `sales`) | `ADMIN`, `COM_GER`, `FIN_GER`, `TESORERIA`, `CONTADOR`, `AUDITOR`, `RRHH` |
| `store_credit_matrix.prepare` | UC-CLI-027, UC-CLI-028, UC-CLI-029, UC-CLI-032 (the creator's discard) (V270 A1) | `ADMIN`, `COM_GER` |
| `store_credit_matrix.approve` | UC-CLI-030, UC-CLI-033, and UC-CLI-032 (the discard of another person's draft) (V270 A1) | `ADMIN`, `FIN_GER` |

Audit actions written by this module: `customer.create`, `customer.update`, `customer.validate`, `customer.approve`, `customer.reactivate` (INFO), `customer.reject`, `customer.stop` (WARNING), entity type `customer`; since T-AR stage 3 `customer_batch.create`, `customer_batch.validate`, `customer_batch.approve` and `customer_batch.reject`, entity type `customer_batch` (each member's own event carries `batchId`); since T-AR stage 4 `customer.contracts` (INFO, the set before and after) and `customer.cleanup` (WARNING, the count, the reason and the codes; each customer's own `customer.stop` carries `cleanup: true`), entity type `customer`; since slice 20b (designed) `customer.contract_lines` (INFO, a contract's lines before and after, the ended and the deleted) and `customer.contract_rate` (INFO, the line, the date, the rate before and after), entity type `customer`, and `customer.contracts` also lists the contracts ended; since V270 slice A1 (designed 2026-12-14) `store_credit_matrix.create` (the number, `basedOn`, the range count), `.update` (the ranges added, changed and removed), `.discard` (the number), `.submit` (the number and the round), `.approve` (the replaced version's number) and `.reject` (the reason), entity type `store_credit_matrix`.
