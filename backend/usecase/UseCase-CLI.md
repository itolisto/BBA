# UseCase-CLI

## Module Overview

The customers of a company and their approval: a customer is requested by one person, validated by a second and approved by a third before sales may use it (BR-CLI-001, BR-APR-002). A change to its NIT, credit terms, IVA exemption, own accounts or default dimensions, or switching on "perfil fiscal verificado", sends it through approval again (BR-CLI-004). Each company has one "Consumidor Final" customer, created with the company, active without approval and never changed in what a sale relies on (BR-CLI-007). The sales side of the suppliers (`UseCase-SUP.md`): same statuses, same approval engine, same lock order. Backend module `partners`, package `partners.cli`; the rounds and steps of an approval are kept by the module `approval` (ADR-0017, amendment 4: the subject type `CUSTOMER`). Web area `partners` ("Clientes", "Aprobación de clientes").

Designed 2026-11-24 (roadmap increment 7a, the use case list approved by the user as is on 2026-11-24, with the choices of the increment 7 proposal: mirror the supplier decisions).

**Slice 12d** (the user's approved list of 2026-12-07, built 2026-12-07 with its stage 3): a customer may be an associate (`associate`, "Asociado"), which gives it the associate discount at the till (BR-SAL-024, UC-SAL-003 A12). It is never set on the consumer final (`customer_associate_ck`, and the consumer final's fixed fields, UC-CLI-004 E7), and setting or clearing it is a sensitive change that restarts approval (BR-CLI-004 as revised).

**Track T-AR, stage 1** (the user's approved list of 2026-12-08, `T-AR.md`; answers N-5 a, N-22 b, N-7 b): every customer has a **segment** (BR-CLI-013): `SOCIO` ("Empleado asociado"), `EMPLEADO` ("Empleado no asociado"), `PUBLICO` ("Público general"), `INSTITUCIONAL` or, for a customer that existed before the segments, `ANTERIOR` ("Pendiente de clasificar"), which is never chosen. The segment replaces slice 12d's `associate`: an associate is a `SOCIO`, and the response keeps `associate` as a read-only field derived from it until the segment discount (track T-PRICE) reads the segment itself. Credit only for `SOCIO`, `INSTITUCIONAL` and `ANTERIOR`; a `SOCIO` carries the company's **employee code**, unique per company; a **person** (`customerType` `PERSONA`, new) may be identified by a **CUI** of 13 digits instead of a NIT (`idKind`, BR-CLI-002 as revised, provisional for the accountant). The segment, the employee code and the id kind are sensitive (BR-CLI-004 as revised). The consumer final is `PUBLICO` (BR-CLI-007 as revised). Since then the demo's `RECEIVABLES` role names the provisional company account 112010107 "Clientes locales (provisional)" (N-7 b, seed `070_demo_system_accounts.sql`; no entry is moved). The roster batch is built since stage 3 (UC-CLI-010..012 and UC-CLI-016..018, "Implementation Status"), and the clean-up (UC-CLI-013, UC-CLI-014, BR-CLI-015) and the institutional contracts (UC-CLI-015, BR-CLI-016) since stage 4; a sale to a CUI customer before stage 2 issues its receiver as a NIT (the simulated certifier only, stage 2 adds `receiver_id_kind`).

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

A trigger on `customer` keeps the transitions of BR-CLI-001 (ACTIVO only from PENDIENTE_APROBACION with its round `APPROVED`, or from INACTIVO; a status that starts a round names a round that is `OPEN`; a change of the customer's data during a round only by a person the round records) and keeps `code` and `nit` well formed, and the shape of the consumer final (BR-CLI-007): the one row per tenant with `final_consumer` true is inserted ACTIVO with no round, NIT `CF`, type `CONSUMIDOR_FINAL`, credit off, not exempt, no account or dimension of its own, and never changes those columns, its status, `legal_name` or `final_consumer`; no other row has NIT `CF` or type `CONSUMIDOR_FINAL`, and `final_consumer` is never set on an update. The customer's code comes from `numbering` (`NumberSequences.next("CLI", year)`, BR-NUM-002; the series type `CLI` is in numbering's `SERIES_TYPES`), gap-free. Indexes: `(tenant_id, code)` unique serves the default sort; `(tenant_id, nit)` unique refuses a second customer with the NIT; `(tenant_id, status, code)` serves the status filter and its counts; `(tenant_id) WHERE final_consumer` unique keeps one consumer final per company; the foreign keys to accounts and dimensions have partial indexes. A company has hundreds of customers (the prototype seeds 50); the search reads them through the tenant's index. EXPLAIN evidence: in the migration `cli_customer`. Since 2026-11-24 the NIT's check refuses a leading zero (`cli_nit_leading_zeros`, which normalised the stored NITs and stops on two customers of a company that would share one).

The consumer final is created with the company by one function of the migration `cli_customer` (owner-callable, taking the tenant; it takes the first `CLI` number of its year like any customer and does nothing when the company has one), which the demo seeds (`db/seeds/`), the `partners` test fixtures that make a new company and, later, the company's creation (UC-ORG, not written) call. How a company created outside the seeds gets it is open (below, "Open questions").

Other modules read a customer through `partners.api`, designed with 7b-1 (`UseCase-SAL.md`, "Entities"): `Customers` (`find`; `lock`, `FOR NO KEY UPDATE`, for a credit sale; `share`, `FOR SHARE`, for a cash sale; both taken before the sale inserts anything that references the customer), `CustomerAccounts` (BR-CLI-012 published from `partners.common.RoleSiblingAccounts`, asked again at the sale's posting), and `CustomerHolds` (declared with 7a), implemented by `sales` from `customer_balance` and widened with `balances(ids, permissions)` and `total(permissions)` as `SupplierHolds` (UC-CLI-001 A3, UC-CLI-002 A3, UC-CLI-008 E5).

Since slice 20b (designed 2026-12-11), for the contracts: `partners.api.CustomerContracts` (declared and implemented here: `line(id)` with its kind, dates, the contract's dates, project, frequency and branch and the customer's segment; `shareLine(id)` the same `FOR SHARE`; `linesByRef(customerCode, reference, number)` set-based, for payroll's attendance file; the lines and their rates in force on a date, for billing; readers `payroll` and `sales`) and `partners.api.ContractReferences` (declared here and implemented by `payroll`, its post assignments and attendance rows, and `sales`, its pre-invoices and sales: whether something names a contract or a line, and the end of a line's last billed period; asked under the customer's lock, as `inventory.api.ProductHistory` is asked before a kind change), and `partners.api.ContractServices` (declared here and implemented by `inventory`, which `partners` may not depend on: a new line's items read `FOR SHARE` with their kind and active flag, so UC-CLI-023 checks an active `SERVICIO`; `customer_contract_line.product_id` is a composite foreign key to `product`; with no implementation wired a new line is refused `NOT_SERVICE`, and `partners`' own tests wire a stub, as `purchasing`'s wire one for `FixedAssetIntake`).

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
| "Cuotas de nómina" (L28406-28505); "Créditos de prueba" (L28253-28255) | UC-SAL-047, UC-SAL-048, BR-PRL-034 | deliberate (slice 20f, designed 2026-12-11): the plan per sale, at least five pay periods (R-19 a), deducted by the payroll run; the test credits are not ported |
| The income account in the form (L28356, L28383); notes (L28366, L28225, L28241) | UC-CLI-003 (sales account) | same where built: the customer's own sales account (BR-CLI-012) |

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
| UC-CLI-006 | Approve a customer | `POST /api/v1/customers/{id}/approve` | `customer.approve` | BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005 |
| UC-CLI-017 | Approve a roster batch | `POST /api/v1/customer-batches/{id}/approve` | `customer.approve` | BR-CLI-014, BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005 |
| UC-CLI-008 | Deactivate or block a customer | `POST /api/v1/customers/{id}/stop` | `customer.block` | BR-CLI-001, BR-CLI-007, BR-CLI-009, BR-APR-005 |
| UC-CLI-009 | Reactivate a customer | `POST /api/v1/customers/{id}/reactivate` | `customer.block` | BR-CLI-001, BR-CLI-008, BR-APR-005 |
| UC-CLI-013 | See the clean-up proposal | `GET /api/v1/customers/cleanup-proposal` | `customer.block` | BR-CLI-015, BR-CLI-009, BR-APR-005 |
| UC-CLI-014 | Confirm a clean-up | `POST /api/v1/customers/cleanup` | `customer.block` | BR-CLI-015, BR-CLI-001, BR-CLI-009, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-CLI-001 | List customers | `GET /api/v1/customers` | `customer.read` | BR-CLI-001, BR-CLI-005, BR-PRL-034, BR-APR-005 |
| UC-CLI-002 | See a customer and its approval history | `GET /api/v1/customers/{id}` | `customer.read` | BR-CLI-005, BR-CLI-007, BR-PRL-034, BR-APR-002, BR-APR-005 |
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

### UC-CLI-001: List customers

**Goal:** The user finds a customer, or sees which ones wait for them.

**Description:** Returns the company's customers, the consumer final among them, by code by default, with a search, a status filter and (T-AR) a segment filter. The list screen "Clientes" shows five tiles (all, active, awaiting review, awaiting approval, stopped), each read as the `total` of the list with its status filter and `size=1`. The tray "Aprobación de clientes" is the same list with `status=PENDIENTE_VALIDACION` ("Por revisar") or `status=PENDIENTE_APROBACION` ("Por aprobar"). **T-AR** (BR-CLI-013): a second row of five tiles counts the customers by segment ("Empleado asociado", "Empleado no asociado", "Público general", "Institucional", "Pendiente de clasificar"), each the `total` of the list with its `segment` and `size=1`, pressed to filter; a column "Segmento" with the employee code below it; a segment select beside the status (A4). **7b-1** (designed with UC-SAL, built with it): each customer's receivables balance and the company's total, read through `partners.api.CustomerHolds` from `sales` and shown only to who may read the sales (A3); a column "Saldo" and the tile "Cartera abierta"; "Facturar" on an ACTIVO customer's row for `sale.create`. Tested under UC-SAL-003 (TC-SAL-003-21, TC-SAL-003-23).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Socios de negocio, Clientes, or the tray; searches or filters |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-001, BR-CLI-005, BR-CLI-013, BR-PRL-034, BR-APR-005

**Prototype:** `VISTAS.clientes` L6982, `VISTAS.aprobacionClientes` L6996. Deliberate differences: rows of "Prototype parity".

**Counts:** `total` is a COUNT under the filters (justified as UC-SUP-001: one company's customers, hundreds, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). The status filter is served by `(tenant_id, status, code)`. The segment filter and its five tiles have no index (T-AR): one company's customers are hundreds, read in a sequential scan of the tenant's rows (the migration `cli_customer_segment`'s header); revisit with the roster batch (UC-CLI-010) if a company's customers reach the thousands. No counter of its own, so no row in `db/COUNTERS.md` for it. 7b-1: each `receivablesBalance` is the stored counter C-005 (`customer_balance`), read for the page's customers in one query through its primary key; `receivablesTotal` sums the tenant's C-005 rows (one per customer that ever bought on credit) when a person opens the list (rule 5, as `payablesTotal`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Clientes" |
| 2 | Web | Sends `GET /api/v1/customers` and the five tile counts |
| 3 | System | Validates the parameters; reads the tenant's customers under RLS with the filters, ordered, one page plus one row, and the count |
| 4 | System | Answers `200` with the page and `total` (7b-1: and `receivablesTotal`, A3) |
| 5 | Web | Shows the tiles and the table (Código, Cliente with the trade name below and the tag "Consumidor final" on that one, NIT, Contacto, Crédito, IVA, Estado; 7b-1: Saldo, and "Facturar" on an ACTIVO row for `sale.create`); a row opens the customer's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the six, a `segment` outside the five, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` |
| 2 | System | Keeps the customers whose code, legal name, trade name, NIT (or CUI) or (T-AR) employee code contain `q`, ignoring case and accents; a `q` that normalises to a NIT also matches the stored NIT with its punctuation removed (a CUI typed with spaces is found the same way, its digits without the leading zero being part of it) |

**A2: Status** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends one or more `status` (repeated); the "stopped" tile sends `INACTIVO` and `BLOQUEADO` |
| 2 | System | Keeps the customers in any of them |

**A3: Receivables balances** (at Step 3) (BR-CLI-005), 7b-1

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Asks `CustomerHolds.balances(ids of the page, session permissions)` and `total(...)`; `sales` answers from `customer_balance` only when the permissions hold `sale.read`, else `null`, so `partners` never names `sales`' codes. Each item carries `receivablesBalance`, and the answer `receivablesTotal` |
| 2 | Web | With a `receivablesTotal` (not `null`): the tile "Cartera abierta" (the total, not a filter) and the column "Saldo"; the "Crédito" cell adds "Disponible Q …" (the limit less the balance) for a credit customer. With `null`: neither, never `0` |
| 3 | System | **20f** (designed 2026-12-11, BR-CLI-005 as revised, BR-PRL-034): the balance is C-005 less the live payroll deductions of the customer's sales, so "Saldo" and "Disponible" fall when a payroll run that deducts an associate's store credit is approved and rise again when it is voided; the answer's shape does not change (tested under UC-SAL-047, TC-SAL-047-03) |

**A4: Segment** (at Step 2) (BR-CLI-013), T-AR

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends one or more `segment` (repeated): a segment tile, or the segment select (`?segmento=` in the URL); with the status filter both apply |
| 2 | System | Keeps the customers in any of them; `ANTERIOR` lists the customers from before the segments, still to classify |

#### API Endpoint

`GET /api/v1/customers`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `q` (at most 50 characters), `status` (repeatable), `segment` (repeatable, T-AR). Sortable fields: `code`, `legalName`; default `code` ascending, the id last. `code` is served by the unique `(tenant_id, code)`; `legalName` has no index of its own, the recorded exception of UC-SUP-001 (hundreds of rows per tenant sorted in memory). `total` is always present. 7b-1: the answer adds `receivablesTotal` (cents or `null`, A3) beside `items` and `page`; `receivablesBalance` is not sortable (it is `sales`' figure, not a column of `customer`).

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-2b00-7a10-8c01-000000000c01", "code": "CLI-2026-000002", "status": "ACTIVO", "finalConsumer": false,
      "legalName": "Corporación Hotelera del Lago, S.A.", "tradeName": "Hotel del Lago", "nit": "56781234",
      "customerType": "EMPRESA", "creditEnabled": true, "creditLimit": 5000000, "creditDays": 30, "vatExempt": false,
      "round": { "number": 1, "status": "APPROVED", "submittedBy": "…", "validatedBy": "…" },
      "version": 3, "…": "the other fields of the customer's shape" }
  ],
  "page": { "size": 50, "hasNext": false, "total": 5 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-001-01 | List and tiles on screen | Seeded demo customers | Open "Clientes", search "lago" | The tiles count the seeded customers by status; the search leaves one row | The consumer final is listed with its tag; a row opens the customer's page | e2e |
| TC-CLI-001-02 | Body, default order and total | A new company: its consumer final (CLI-…-000001), then CLI-…-000003 and CLI-…-000002 | `GET /customers` | `200`, codes ascending, `total` 3 | Every field of the shape present; the consumer final `finalConsumer` true, `round` `null`; accounts `null` | api |
| TC-CLI-001-03 | Sort by name and an invalid sort | Two customers with the same legal name, one other | `sort=legalName`; `sort=-legalName`; `sort=nit` | Names ascending, then descending; `400 SORT_FIELD_INVALID` for `nit` | The tie keeps the id order | api |
| TC-CLI-001-04 | Search and status | Customers in four statuses, one with NIT `1234567-K` | `q=LAGO`; `q=1234567k`; `q=cf`; `status=INACTIVO&status=BLOQUEADO`; `status=ACTIVO&size=1` | The matching rows (the consumer final for `cf`); `total` counts them | `total` with `size=1` is the full count | api |
| TC-CLI-001-05 | Invalid parameters | none | `status=BORRADOR`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-CLI-001-06 | No permission | A user without `customer.read` | `GET /customers` | `403 AUTH_FORBIDDEN` | `params.permission` is `customer.read` | api |
| TC-CLI-001-07 | Tenant isolation | Customers in tenants A and B | `GET /customers` as a user of B | Only B's (its own consumer final among them) | A's codes do not show; `total` counts B's | api |
| TC-CLI-001-08 | Segment filter and the employee code in the search (T-AR) | A `SOCIO` with a code, an `EMPLEADO`, an `ANTERIOR`, an `INSTITUCIONAL`, the consumer final | `segment=SOCIO`; `segment=PUBLICO&segment=EMPLEADO`; `segment=ANTERIOR&size=1`; `q=<the code in lower case>`; `segment=ASOCIADO` | The matching rows; `total` 1 for `ANTERIOR`; the `SOCIO` by its code; `400 QUERY_PARAM_INVALID` with `params.param` `segment` | The consumer final is `PUBLICO` | api |
| TC-CLI-001-09 | Segment tiles on screen (T-AR) | Seeded demo customers | Open "Clientes"; press "Pendiente de clasificar", then again | The segment tiles count the seeded customers by segment; the list keeps the two `ANTERIOR` ones, then all again | `?segmento=ANTERIOR` in the URL; the column "Segmento" shows "Empleado asociado" with the code for the seeded associate | e2e |

### UC-CLI-002: See a customer and its approval history

**Goal:** The user reads a customer's data and who requested, validated and approved it.

**Description:** Returns the customer and every approval round with its steps, the newest round first, each step with its actor's name. The customer's page shows the data by the form's five sections (T-AR: "Segmento", the employee code when set, and "CUI" in place of "NIT" for a person identified so, under General; the subtitle "CLI-… · CUI …"), the effective account of each role (the customer's own, or "Cuenta del sistema: …" for an empty one; "No aplica" for the IVA debit of an exempt customer), the history, and the actions the user may take in the customer's status: "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear", "Reactivar". An action the user is barred from by segregation of duties is shown disabled with the reason ("Usted envió esta solicitud"). The consumer final shows "Creado con la empresa" in place of a history, and only "Editar" (for its contact fields, BR-CLI-007). **7b-1** (designed with UC-SAL, built with it): for who may read the sales, a section "Ventas y cuentas por cobrar" with "Saldo CxC", "Disponible" (a credit customer's limit less its balance) and the customer's latest 10 sales through UC-SAL-001 (`customerId`), and "Facturar" for `sale.create` on an ACTIVO customer (A3). Tested under UC-SAL-003 (TC-SAL-003-21, TC-SAL-003-23).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a customer from the list or the tray |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-005, BR-CLI-007, BR-PRL-034, BR-APR-002, BR-APR-005

**Prototype:** `bba29ClientDetail` L6995. Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a customer |
| 2 | Web | Sends `GET /api/v1/customers/{id}` and, for the empty accounts, `GET /api/v1/system-accounts` when the user holds `account.read` |
| 3 | System | Reads the customer under RLS, its rounds and steps (`approval.api.Approvals.history`) and the names of the steps' actors |
| 4 | System | Answers `200` with the customer's shape plus `rounds`, and `ETag` |
| 5 | Web | Shows the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: No `account.read`** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | An empty account reads "Cuenta del sistema" without naming it |

**A2: The consumer final** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `rounds` is `[]` and `round` `null` |
| 2 | Web | "Creado con la empresa" and the note that its fiscal, credit and accounting data are fixed |

**A3: Sales and receivables** (at Step 5) (BR-CLI-005), 7b-1; receipts with 7b-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `receivablesBalance` as in UC-CLI-001 A3, less live payroll deductions since 20f (designed 2026-12-11, BR-PRL-034; UC-CLI-001 A3 step 3); a `SOCIO`'s sales with an instalment plan show it on the sale's page and on "Cuotas de nómina" (UC-SAL-047) |
| 2 | Web | When it is not `null`: the section "Ventas y cuentas por cobrar" with "Saldo CxC", "Disponible" (credit customers), the latest 10 sales (`GET /api/v1/sales?customerId=…&size=10`, UC-SAL-001, with `sale.read`: Número, Fecha, Condición, Total, Saldo, Estado FEL, each a link to UC-SAL-002; "Sin ventas." when none) and "Ver todas las facturas" (the list filtered). "Facturar" for `sale.create` on an ACTIVO customer opens `/ventas/nueva?cliente={id}` (UC-SAL-003); it shows for the consumer final too. **7b-2** (designed with UC-SAL, 2026-11-25): each sale's "Saldo" is its total less its receipts, "Pagada" at 0; for a user with `receipt.read` the section adds the latest 10 receipts (`GET /api/v1/receipts?customerId=…&size=10`, UC-SAL-007: Número, Fecha, Forma, Referencia, Monto, Estado, each a link to UC-SAL-008; "Sin cobros." when none) and "Ver todos los cobros"; "Registrar cobro" for `receipt.create` opens `/ventas/cobros/nuevo?cliente={id}` (UC-SAL-009 A1) while the customer has a balance, in any status (BR-SAL-017); and "Antigüedad" opens "Cuentas por cobrar" filtered by the customer (UC-SAL-006 A2). The receipts reach the page only through UC-SAL-007, so `partners` reads nothing new; tested under UC-SAL-009 (TC-SAL-009-01). **10a-2** (built 2026-11-27, backend 078ce6e, web f98a692): a returned cheque's receipt lists as "Devuelto" and "Saldo CxC" is back up by its amount (tested under UC-SAL-011, TC-SAL-011-10) |

#### API Endpoint

`GET /api/v1/customers/{id}`: synchronous. Answers the customer's shape plus `rounds`: `[{ number, status, openedAt, closedAt, steps: [{ kind, actor: { id, name }, occurredAt, reason }] }]`, rounds newest first, steps in the order they happened (as UC-SUP-002). `ETag` is the version.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-002-01 | Customer's page on screen | A seeded active customer with no accounts of its own | Open it from the list | Its sections; "Cuenta del sistema" with the system account for receivables; the history with three steps and their names | "Editar" shown to the administrator | e2e |
| TC-CLI-002-02 | Body with rounds | A customer approved, then changed sensitively (round 2 open) | `GET /customers/{id}` | `200`, `ETag`, two rounds: 2 `OPEN` with SUBMIT, 1 `APPROVED` with three steps | Actor names resolved; `round.number` 2 | api |
| TC-CLI-002-03 | Not found and tenant isolation | A customer of tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-CLI-002-04 | No permission | A user without `customer.read` | `GET /customers/{id}` | `403 AUTH_FORBIDDEN` | | api |
| TC-CLI-002-05 | Read only for a reader | The auditor (`customer.read` only), a customer under review | Open it | Its data and history | No "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear" or "Reactivar"; no "Nuevo cliente" on the list | e2e |
| TC-CLI-002-06 | The consumer final | A new company | `GET` its consumer final | `200`, `finalConsumer` true, `nit` `CF`, `customerType` `CONSUMIDOR_FINAL`, `status` `ACTIVO`, credit off, not exempt, `rounds` `[]`, `round` `null` | No account or dimension of its own | api |

### UC-CLI-003: Request a new customer

**Goal:** The sales assistant records a new customer and sends it for review.

**Description:** Creates the customer in PENDIENTE_VALIDACION with the next `CLI` code and opens its first approval round (subject type `CUSTOMER`, two steps), with the requester as submitter. Saving never makes a customer usable (BR-CLI-001).

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Nuevo cliente" on the list, fills the five sections, "Enviar a revisión" |

**Preconditions:** Permissions `customer.read` and `customer.create`.

**Postconditions (Success):** A customer in PENDIENTE_VALIDACION with its code; round 1 `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `customer.create` with the code, the legal name, the NIT and (T-AR) the id kind and the segment.

**Rules:** BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-012, BR-CLI-013, BR-CLI-017, BR-SAL-007, BR-NUM-002, BR-APR-005

**Prototype:** `bba29ClientForm` L6989, `bba29RenderClientForm29` L6990-6991, `bba29SaveClient` L6993, `newClient29` L6985. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo cliente": a dialog with the sections General, Crédito, Fiscal, Contabilidad, Sucursal y dimensiones, the defaults of BR-CLI-003 filled in; fills it and clicks "Enviar a revisión". T-AR: General holds "Segmento" (required, no default), "Código de empleado" for a `SOCIO` or an `EMPLEADO`, and for a "Persona individual" "Documento de identificación" (NIT or CUI) with the NIT field read as "CUI"; a cash-only segment holds "Modalidad" on "De contado" |
| 2 | Web | Sends `POST /api/v1/customers` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the credit terms and the exemption on the record as it will be stored); normalises the NIT; checks that each account given is an active posting account of the company and each dimension an active value, reading them shared, and that each account is its role's account or (receivables, sales) stands beside it (BR-CLI-012, one test in `partners`, as `SupplierAccounts`) |
| 4 | System | In one transaction: takes the next `CLI` number for the year of today in Guatemala, inserts the customer with status PENDIENTE_VALIDACION, opens its round (`Approvals.submit`, subject `CUSTOMER`), and inserts the `audit_event` `customer.create` |
| 5 | System | Answers `201` with the customer, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se envió el cliente a revisión." and opens the customer's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.create` |
| 2 | Web | A user without it sees no "Nuevo cliente" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-002, BR-CLI-003, BR-SAL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`legalName`, `nit`, `segment`; `exemptionDocument` and `exemptionValidUntil` of an exempt customer; `employeeCode` of a `SOCIO`, BR-CLI-013), `TOO_LONG`, `INVALID_FORMAT` (`nit` not shaped like a NIT, or with `idKind` `CUI` not 13 digits, `email`, a date, a UUID), `NOT_ALLOWED_VALUE` (a code outside its list, `nit` `CF`, `customerType` `CONSUMIDOR_FINAL`, `segment` `ANTERIOR`, `idKind` `CUI` for a type other than `PERSONA`, `creditEnabled` true for an `EMPLEADO` or `PUBLICO` with `params.segment`, an exemption document or date with the exemption off), `OUT_OF_RANGE` (`creditLimit`, `creditDays` outside their limits, or not above 0 with credit on, or above 0 with credit off), `UNKNOWN_FIELD` (`code`, `status`, `finalConsumer`, `associate` since T-AR, or an unknown field) |
| 2 | Web | Shows each error under its field and opens the first section with one |

**E3: NIT already used** (at Step 4) `VALIDATION_FAILED` (BR-CLI-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another customer of the company has the same normalised NIT (leading zeros ignored), in any status: field error `NOT_UNIQUE` on `nit`. Two requests at once with one NIT: the unique index refuses the second the same way. No number is taken. A supplier with the same NIT does not count (customers and suppliers are separate masters). T-AR: uniqueness is per kind (a CUI and a NIT with the same digits are two keys), and another customer with the same employee code gives `NOT_UNIQUE` on `employeeCode`, also from its unique index when two requests race |
| 2 | Web | Shows "Ya existe otro cliente con ese NIT." under the field (the area's translation of `NOT_UNIQUE` on `nit`, the prototype's text); "…ese CUI." or "…ese código de empleado." for the other two |

**E4: An account or a dimension cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-CLI-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account, branch, cost centre, business line or project of the company: `REFERENCE_NOT_FOUND`; a grouping account: `REFERENCE_NOT_ALLOWED`; an inactive account or value: `REFERENCE_INACTIVE`; a receivables account that is not the `RECEIVABLES` role's account or beside it (same parent), a sales account not the `SALES` role's or beside it, an IVA debit account that is not the `VAT_DEBIT` role's account itself (since 2026-11-24 one beside it is refused too), or any of them named by another system role or held by a bank account (active or not), or any of them while its role names no account: `REFERENCE_NOT_ALLOWED` on `receivablesAccountId`, `salesAccountId` or `vatDebitAccountId` (BR-CLI-012) |
| 2 | Web | The receivables and sales pickers offer only what BR-CLI-012 allows (the role's account and its active posting siblings, none named by another role, none a bank account's ledger account the user may list), plus the customer's current account so an edit keeps it; without the system accounts they offer every active posting account and the refusal is shown under the field (as the supplier's). The IVA debit account has no picker: the dialog shows "Cuenta del sistema: <code> <name>" (or that the company has none, or "No aplica" for an exempt customer) and sends nothing; a customer saved before 2026-11-24 with an own IVA debit account keeps a picker that offers only that account, so it can be cleared back to the system account |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-003 E5: no key or not a UUID `400 VALIDATION_FAILED` on `Idempotency-Key`; the same key and body answer the stored `201` again, with no second customer and no number taken; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` |

**E6: Waited too long for the number** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the `CLI` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` (BR-NUM-002) |

#### Alternative Flows

**A1: Without accounts** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The Contabilidad section shows, under each empty account, the system account that will apply ("Si queda vacía: 112010107 Clientes locales (provisional)" in the demo since T-AR), read from UC-COA-006 when the user holds `account.read` |

**A2: An exempt customer** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Marks "Exento de IVA": "No. de constancia" and "Vigencia" become required, and the IVA debit account shows "No aplica" |

**A3: From a prospect's quote** (at Step 1) (slice 15a, web built 2026-12-07; UC-SAL-003 A13)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Solicitar cliente" on the issue page converting a prospect's quote opens `/socios/clientes?nuevo=si&nombre=&nit=`: the request's dialog opens with the prospect's name and NIT filled, editable, and the parameters leave the URL. Without `customer.create` nothing opens. The request follows the main flow (the customer is `PENDIENTE_VALIDACION` until approved, so the sale cannot name it yet) |

#### API Endpoint

`POST /api/v1/customers`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: the fields of the customer's shape with ids for the references; `segment` is required (T-AR); absent fields take the defaults of BR-CLI-003 (`customerType` `EMPRESA`, `idKind` `NIT`, `creditEnabled` false with `creditLimit` and `creditDays` 0, `vatExempt` false, `fiscalVerified` false, no accounts or dimensions).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "legalName": "Corporación Hotelera del Lago, S.A.", "tradeName": "Hotel del Lago", "nit": "5678123-4",
  "customerType": "EMPRESA", "segment": "INSTITUCIONAL", "contactName": "Luisa Mendoza", "email": "compras@hoteldellago.example",
  "creditEnabled": true, "creditLimit": 5000000, "creditDays": 30 }
```

**Sample Response** `201`, `Location: /api/v1/customers/{id}`, `ETag: "1"`: the customer with `code` `CLI-2026-000006`, `status` `PENDIENTE_VALIDACION`, `nit` `56781234`, `round` `{ "number": 1, "status": "OPEN", "submittedBy": "<the caller>", "validatedBy": null }`.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-003-01 | Request on screen | The sales assistant of the second demo company | "Nuevo cliente", fill General (segment "Institucional" since T-AR) and Crédito, "Enviar a revisión" | The notice; the customer's page with its `CLI` code and "Pendiente de revisión" | The history shows the request by the assistant | e2e |
| TC-CLI-003-02 | Created with defaults | A new company (its consumer final holds CLI-…-000001) | `{ "legalName": "…", "nit": "5678123-4", "segment": "INSTITUCIONAL" }` | `201`, `Location`, `ETag: "1"` | Code `CLI-<year>-000002`; status PENDIENTE_VALIDACION; NIT normalised; `idKind` `NIT`, no employee code; the defaults of BR-CLI-003; round 1 `OPEN`, `step_count` 2, one `SUBMIT` by the caller | api |
| TC-CLI-003-03 | Audit event | none | Create a customer | `201` | One `audit_event` `customer.create` with `code`, `legalName`, `nit` in `after` | api |
| TC-CLI-003-04 | Invalid body | none | `{ "nit": "12-AB", "email": "x", "creditDays": 400, "customerType": "PARTICULAR", "status": "ACTIVO", "finalConsumer": true }` (`PERSONA` became a type with T-AR); then `nit` `CF`; then `customerType` `CONSUMIDOR_FINAL` | `400 VALIDATION_FAILED` each | `REQUIRED` on `legalName` and `segment`; `INVALID_FORMAT` on `nit` and `email`; `OUT_OF_RANGE`; `NOT_ALLOWED_VALUE` on the type; `UNKNOWN_FIELD` on `status` and `finalConsumer`; then `NOT_ALLOWED_VALUE` on `nit`, then on `customerType`; no number taken | api |
| TC-CLI-003-05 | NIT already used, leading zeros ignored | A customer with NIT `56781234`; a supplier with NIT `11112222` | `nit` `5678123-4`; `00-5678123-4`; `0004455667-k`; `000`, `0K`, `05`, `0CF`; `nit` `11112222`; then two requests at once with a new NIT | `400` with `NOT_UNIQUE` on `nit` twice; `201` with `nit` `4455667K`; `400 INVALID_FORMAT` each; `201`; of the two, one `201` and one `400` | The series' next number is not skipped; BR-CLI-002 as revised 2026-11-24 | api |
| TC-CLI-003-06 | Credit terms (BR-CLI-003) | none | `creditEnabled` true with `creditLimit` 0; true with `creditDays` 0; false with `creditLimit` 100; true with both above 0 | `400` with `OUT_OF_RANGE` on the field (`min` 1, then `max` 0); `201` | | api |
| TC-CLI-003-07 | Exemption needs its document (BR-SAL-007) | none | `vatExempt` true alone; true with the document only; false with `exemptionValidUntil`; true with both | `400` `REQUIRED` on both, then on the date; `400` `NOT_ALLOWED_VALUE`; `201` | | api |
| TC-CLI-003-08 | Accounts and dimensions | A grouping account, an inactive account, an inactive cost centre, an inactive branch; the `RECEIVABLES` role named | Each as the customer's | `400 VALIDATION_FAILED` | `REFERENCE_NOT_ALLOWED` on the grouping account; `REFERENCE_INACTIVE` three times; an unknown id `REFERENCE_NOT_FOUND` | api |
| TC-CLI-003-09 | The database keeps the shape | As the owner role | Insert a customer ACTIVO with no round; with code `CLI001`; with NIT `12-3` or `012345` (a leading zero, since 2026-11-24); a second row with `final_consumer` true; a row with NIT `CF` or type `CONSUMIDOR_FINAL` and `final_consumer` false; a consumer final with credit on or with an account of its own; set `final_consumer` on an existing customer; (T-AR, in place of slice 12d's associate) the consumer final made a `SOCIO` or given an employee code | The database refuses each | BR-CLI-001, BR-CLI-002 and BR-CLI-007 hold without the application | api |
| TC-CLI-003-10 | The receivables and sales accounts stand beside their role's, the IVA debit account is its role's (BR-CLI-012) | The V41 chart with no role named; then `RECEIVABLES` on 112010102, `SALES` on 411010101, `VAT_DEBIT` on 211020201, `ISR_WITHHELD` on 211020204 | Request with receivables 112010102 (no role yet); then receivables 112010101 (beside), 111010101 (outside); sales 411010201 (another group of sales); IVA debit 211020204 (another role's), 211020202 (beside: refused since 2026-11-24), 211020201 (the role's) with sales 411010101; change a receivables account to 111010101 and the IVA debit to 211020202 (UC-CLI-004) | `400` with `REFERENCE_NOT_ALLOWED` on the field alone; `201`; `400`; `400`; `400`; `400`; `201`; `400` twice | The refused change leaves the version; a bank account's ledger account, active or closed, beside the role's account is refused too: tested in `purchasing` (`CustomerBankLedgerApiTest`, the `SALES` role named on an asset account, since `treasury` is not reachable from `partners`' tests, as TC-PAY-003-31) | api |
| TC-CLI-003-11 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one customer; then `422 IDEMPOTENCY_KEY_REUSED` | One number taken | api |
| TC-CLI-003-12 | No permission | A user with `customer.read` only | `POST /customers` | `403 AUTH_FORBIDDEN` | `params.permission` is `customer.create` | api |
| TC-CLI-003-13 | The segment, credit by segment and the employee code (T-AR, BR-CLI-013) | none | Each of the four segments; `ANTERIOR`; `OTRO`; `EMPLEADO` and `PUBLICO` on credit; `SOCIO` on credit with a code; `SOCIO` without a code; a code with spaces around it, then that code again; a code of 21 characters; the code in another company; two requests at once with one code | `201` four times; `400 NOT_ALLOWED_VALUE` on `segment` twice; `400 NOT_ALLOWED_VALUE` on `creditEnabled` with `params.segment`; `201` with `associate` true; `400 REQUIRED` on `employeeCode`; `201` with the code trimmed, then `400 NOT_UNIQUE` on `employeeCode`; `400 TOO_LONG`; `201`; one `201` and one `NOT_UNIQUE` on `employeeCode` | | api |
| TC-CLI-003-14 | A CUI in place of the NIT, for a person (T-AR, BR-CLI-002 as revised) | none | A `PERSONA` with `idKind` `CUI` and `0101 23456 7890`; the same CUI with hyphens; the same 13 digits as a NIT and as a CUI; 5, 14 digits, a letter; a CUI for an `EMPRESA`; `idKind` `DPI`; `q=0101 2345` | `201` with `nit` `0101234567890` and `idKind` `CUI`; `400 NOT_UNIQUE` on `nit`; `201` twice (unique per kind); `400 INVALID_FORMAT` on `nit` each; `400 NOT_ALLOWED_VALUE` on `idKind` twice; the CUI customer found | The leading zero kept | api |
| TC-CLI-003-15 | The database keeps the segments, the employee code and the CUI (T-AR) | As the owner and the application roles | A segment outside the five; an employee code with spaces, empty or over 20; an id kind outside the two; a CUI for a company, not of 13 digits, with a letter; a NIT with a leading zero; `EMPLEADO` or `PUBLICO` on credit; a CUI or an employee code used twice; the consumer final with a code; `ANTERIOR` set or inserted by the application role | `23514` (check) or `23505` (unique) each; the controls pass; the owner may write `ANTERIOR`, the application only leave it | `customer_segment_guard`'s message names `ANTERIOR` | api |
| TC-CLI-003-16 | The migration's backfill (T-AR) | A scratch database migrated to `20261209001400` with the consumer final, two associates (one awaiting approval) and two other customers (one under review, one on credit) | Run `V20261209001500__cli_customer_segment` | The consumer final `PUBLICO`, the associates `SOCIO`, the others `ANTERIOR`, all `NIT`; the version up by one on the rows it changed; `associate` gone; a new row without a segment refused (`23502`) | | api |
| TC-CLI-003-17 | Segment and employee code on screen (T-AR) | The sales assistant of the second demo company | "Nuevo cliente": "Empleado no asociado" (the credit select held on "De contado"), then "Empleado asociado" without a code, then with one, "Enviar a revisión" | The code asked for; the customer's page shows "Segmento: Empleado asociado" and its code | | e2e |

### UC-CLI-004: Change a customer

**Goal:** The sales assistant corrects or updates a customer; a sensitive change goes through approval again.

**Description:** Changes any field of the body of UC-CLI-003. Which changes start a new round (BR-CLI-004): a change of `nit`, `creditEnabled`, `creditLimit`, `creditDays`, `vatExempt`, `exemptionDocument`, `exemptionValidUntil`, `vatWithholdingAgent` (since the security review of slice 14f, 2026-12-11), `segment`, `employeeCode` and `idKind` (T-AR, in place of slice 12d's `associate`), `receivablesAccountId`, `salesAccountId`, `vatDebitAccountId`, `defaultBranchId`, `costCenterId`, `businessLineId` or `projectId`, or `fiscalVerified` switched on (from `false` to `true`; switching it off is saved in place), from any status but INACTIVO and BLOQUEADO (where it is refused until the customer is reactivated, E6), and any change of a RECHAZADO customer. A new round sends the customer to PENDIENTE_VALIDACION (an ACTIVO one stops being usable by sales until it is approved again) with the editor as submitter; an open round is closed as `SUPERSEDED`. Any other change is saved in place; during an open round it is recorded as the editor's `EDIT` step, so the editor cannot validate or approve that round (BR-APR-002). A change of the NIT or of the legal name clears `fiscalVerified` unless the same change sets it (BR-CLI-011; the legal name since 2026-11-24); setting it again in that change is switching it back on, so it starts a round even when only the legal name changed (a legal name change alone is saved in place, the mark cleared). The dialog switches "Perfil fiscal verificado" off when the NIT or the legal name changes and says why; a person who checked the RTU again switches it back on, and the warning that the change restarts approval shows. The consumer final takes only `tradeName`, `contactName`, `phone`, `email` and `address`, in place (E7, BR-CLI-007). The dialog says before saving when the change will restart approval.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Editar" on the customer's page, changes, "Guardar" |

**Preconditions:** Permissions `customer.read` and `customer.update`.

**Postconditions (Success):** The customer changed, `version` one higher; when a round starts, status PENDIENTE_VALIDACION and a new `OPEN` round with the editor's `SUBMIT`; an `audit_event` `customer.update` with the code and the changed fields before and after, and `restartsApproval` true or false.

**Rules:** BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-004, BR-CLI-007, BR-CLI-011, BR-CLI-012, BR-CLI-013, BR-CLI-017, BR-SAL-007, BR-APR-002, BR-APR-005

**Prototype:** `bba29ClientForm` L6989, `bba29SaveClient` L6993, `sensitive29` L6975. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the five sections; changes fields; a sensitive change (the fiscal mark switched on among them) shows "Este cambio envía el cliente a revisión de nuevo"; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/customers/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-CLI-003 step 3, on the stored customer with the change applied |
| 4 | System | In one transaction: locks the customer where the id and the version match; clears the mark of BR-CLI-011; decides whether a round starts (a mark set again as the NIT or legal name changes counts as switching it on); updates the customer (status PENDIENTE_VALIDACION when a round starts); calls `Approvals.submit` or, during an open round, `Approvals.recordEdit`; inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se guardó el cliente." or "Se guardó el cliente y quedó pendiente de revisión." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the customer, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body, NIT used, unusable reference** (at Step 3) [api] `VALIDATION_FAILED` (BR-CLI-002, BR-CLI-003, BR-CLI-012, BR-SAL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-003 E2 to E4, on the customer as it will be stored; `code`, `status`, `finalConsumer` and `associate` give `UNKNOWN_FIELD`; `legalName`, `nit` and `segment` cannot be `null` (`REQUIRED`); the other texts and references accept `null` (a `SOCIO`'s `employeeCode` not: `REQUIRED`). The code is asked only when the body sends `segment` or `employeeCode`: an associate the migration made `SOCIO` without a code (`V20261209001500__cli_customer_segment`) still saves its other fields, and gets its code from the roster batch (T-AR stage 3) or a change that sends it. T-AR: a customer that is `ANTERIOR` may be sent `ANTERIOR` again (no change); leaving it is a sensitive change, and going back to it is `NOT_ALLOWED_VALUE` on `segment`; an `ANTERIOR` customer keeps the credit it had until it is classified, may change its limit and days, but cannot switch credit on (`NOT_ALLOWED_VALUE` on `creditEnabled` with `params.segment` `ANTERIOR`; the user's decision 6, 2026-12-08); a change to `EMPLEADO` or `PUBLICO` of a customer on credit needs `creditEnabled` false in the same body |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: A sensitive change of a stopped customer** (at Step 4) `CLI_STATUS_INVALID` (BR-CLI-004, BR-CLI-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is INACTIVO or BLOQUEADO and the change touches a field of BR-CLI-004. Answers `409` with `params.status`; nothing changes. A stopped customer comes back only through UC-CLI-009, with `customer.block` (as UC-SUP-004 E6). Other changes are saved in place |
| 2 | Web | The dialog says the customer must be reactivated first |

**E7: A fixed field of the consumer final** (at Step 4) `CLI_FINAL_CONSUMER_FIXED` (BR-CLI-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is the consumer final and the change touches any field but `tradeName`, `contactName`, `phone`, `email` and `address`. Answers `409` with `params.fields` (the body's fields refused); nothing changes |
| 2 | Web | The dialog of the consumer final offers only those five fields |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the customer as it is: same `version`, no round, no `EDIT` step, no `audit_event`. The `If-Match` check still applies |

**A2: Resubmit a rejected customer** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a RECHAZADO customer, "Corregir y reenviar" opens the dialog with the rejection's reason above the sections |
| 2 | System | Any change starts round n + 1 (BR-CLI-004) |

**A3: Switching credit or the exemption off** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `{ "creditEnabled": false }` sets `creditLimit` and `creditDays` to 0; `{ "vatExempt": false }` clears `exemptionDocument` and `exemptionValidUntil` (BR-CLI-003, BR-SAL-007); both are sensitive changes |

#### API Endpoint

`PATCH /api/v1/customers/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "creditLimit": 7500000 }
```

**Sample Response** `200`, `ETag: "4"`: the customer with `status` `PENDIENTE_VALIDACION`, `round` `{ "number": 2, "status": "OPEN", "submittedBy": "<the caller>", "validatedBy": null }`.

**Error codes:** `CLI_STATUS_INVALID` (409), `CLI_FINAL_CONSUMER_FIXED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-004-01 | Sensitive change on screen | An active customer of the second demo company | Change its credit limit; the dialog warns; "Guardar" | "Pendiente de revisión"; the history shows round 2 opened by the assistant | | e2e |
| TC-CLI-004-02 | A change in place | An active customer, round 1 approved | `{ "phone": "2222-0000", "customerType": "FUNDACION" }` | `200`, `version` +1, still ACTIVO | Round 1 unchanged, no new step; `audit_event` `customer.update` with `restartsApproval` false | api |
| TC-CLI-004-03 | Each sensitive field restarts | An active customer per field; the three roles named | Each of the seventeen fields of BR-CLI-004 changed alone (since T-AR the segment with its code, the code, and the id kind with a person's CUI, in place of slice 12d's `associate`) (a receivables account beside its role's, the sales and IVA debit roles' own accounts, an active dimension value) | `200`, PENDIENTE_VALIDACION, round 2 `OPEN`, round 1 still `APPROVED`, each | `restartsApproval` true; `round.submittedBy` the editor | api |
| TC-CLI-004-04 | The fiscal mark: on restarts, off does not, the NIT clears it | Active customers with `fiscalVerified` true and false; an inactive one with it false | Off (in place); on; `nit` changed; `nit` with `"fiscalVerified": true`; on, on the inactive one | `200` still ACTIVO; `200` PENDIENTE_VALIDACION; `fiscalVerified` false and PENDIENTE_VALIDACION; `fiscalVerified` true and PENDIENTE_VALIDACION; `409 CLI_STATUS_INVALID` | BR-CLI-004, BR-CLI-011 | api |
| TC-CLI-004-05 | Edit during a round binds the editor | A customer under review, submitted by A | B changes `phone`; then B validates (UC-CLI-005) | `200` in place, round unchanged; then `422 APR_SEGREGATION_OF_DUTIES` with `params.role` `EDITOR` | The round holds SUBMIT by A and EDIT by B | api |
| TC-CLI-004-06 | Sensitive change during a round | A customer awaiting approval (round 1 validated) | Change `creditDays` | `200`, PENDIENTE_VALIDACION, round 1 `SUPERSEDED`, round 2 `OPEN` | | api |
| TC-CLI-004-07 | Rejected customer resubmitted | A rejected customer | `{ "address": "Corregida" }` | `200`, PENDIENTE_VALIDACION, round 2 `OPEN` | `restartsApproval` true | api |
| TC-CLI-004-08 | Stale and missing `If-Match` | A customer at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Customer unchanged; no audit event | api |
| TC-CLI-004-09 | Nothing changes | A customer at version 1 | `{}`; the stored phone again | `200`, `version` 1 | No audit event, no step | api |
| TC-CLI-004-10 | Not found, code, status and the flag refused | A customer of tenant A | `PATCH` as a user of B; `{ "code": "CLI-2026-000009" }`; `{ "status": "ACTIVO" }`; `{ "finalConsumer": true }` | `404`; `400` with `UNKNOWN_FIELD` three times | A's customer unchanged | api |
| TC-CLI-004-11 | A stopped customer keeps its stop | An inactive and a blocked customer | Change `creditLimit`; change `phone` | `409 CLI_STATUS_INVALID` with `params.status`; then `200`, still stopped | Only UC-CLI-009 lifts a stop | api |
| TC-CLI-004-12 | The merged record is checked | An active cash customer (limit 0, days 0); an exempt customer | `{ "creditEnabled": true }`; `{ "creditEnabled": true, "creditLimit": 100000, "creditDays": 15 }`; on the exempt one `{ "exemptionDocument": null }`; `{ "vatExempt": false }` | `400 OUT_OF_RANGE` on `creditLimit` and `creditDays`; `200` PENDIENTE_VALIDACION; `400 REQUIRED` on `exemptionDocument`; `200` with both exemption fields `null` | BR-CLI-003, BR-SAL-007 on PATCH | api |
| TC-CLI-004-14 | The legal name clears the fiscal mark in place | Active customers with `fiscalVerified` true; an inactive one | `legalName` changed; `legalName` with `"fiscalVerified": true`; `tradeName` changed; `legalName` on the inactive one | `200` still ACTIVO, round 1, `fiscalVerified` false, `restartsApproval` false; `200` PENDIENTE_VALIDACION, round 2, `fiscalVerified` true; `200`, `fiscalVerified` true; `200` still INACTIVO, `fiscalVerified` false | BR-CLI-011 as revised 2026-11-24 | api |
| TC-CLI-004-13 | The consumer final | The company's consumer final | `{ "phone": "2300-0000" }`; `{ "nit": "1234567" }`; `{ "creditEnabled": true, "creditLimit": 100, "creditDays": 1 }`; `{ "salesAccountId": "…", "legalName": "X" }`; `{ "segment": "SOCIO", "employeeCode": "E-9" }` (T-AR); `{ "vatWithholdingAgent": true }` (slice 14f) | `200` still ACTIVO with no round; `409 CLI_FINAL_CONSUMER_FIXED` with `params.fields` `["nit"]`, then the three credit fields, then both, then `segment` and `employeeCode`, then `vatWithholdingAgent` | Nothing changed by the refusals | api |
| TC-CLI-004-16 | The withholding agent mark is sensitive (BR-CLI-017, BR-CLI-004; slice 14f) | An active customer | `{ "vatWithholdingAgent": true }`; `{ "vatWithholdingAgent": "si" }` | `200` `PENDIENTE_VALIDACION`, round 2 open (`APPROVED`, `OPEN`), `vatWithholdingAgent` true; `400 VALIDATION_FAILED` | The audit event's `after` names the mark with `restartsApproval` true; the column true | api |
| TC-CLI-004-17 | The withholding agent mark on screen (BR-CLI-017, BR-CLI-004; slice 14f stage 4) | In the second demo company, a customer the spec requests, validates and approves | On its page, "Editar", switch "Agente de retención de IVA" on, "Guardar"; validated and approved again through the API | "Fiscal" reads "No"; the dialog's restart warning once the switch is on; "Pendiente de revisión" with "Sí" and round 2; "Activo" with "Sí" after the approval | The customer stays (never deleted) | e2e |
| TC-CLI-004-15 | A change of segment, code or id kind (T-AR) | An `ANTERIOR` customer on credit and two on cash; a `SOCIO`; an active `PERSONA` on a NIT of 8 digits | `ANTERIOR` again; `INSTITUCIONAL`; back to `ANTERIOR`; credit on for a cash `ANTERIOR` (refused), with `INSTITUCIONAL` (`200`); a new limit on the credit one (`200`, still `ANTERIOR`); a trade name on a `SOCIO` with no code, as the migration leaves one (`200`), then `SOCIO` sent again (`employeeCode` `REQUIRED`); `PUBLICO` alone on the credit one, then with `creditEnabled` false; `SOCIO` without a code, with another's code; `employeeCode` `null` on the `SOCIO`; `idKind` `CUI` alone; with a CUI; `customerType` `EMPRESA` while on the CUI | `200` same version; `200` PENDIENTE_VALIDACION, round 2; `400 NOT_ALLOWED_VALUE` on `segment`; `400 NOT_ALLOWED_VALUE` on `creditEnabled`, then `200` with limit 0; `400 REQUIRED`, `400 NOT_UNIQUE` on `employeeCode`; `400 REQUIRED`; `400 INVALID_FORMAT` on `nit`; `200` PENDIENTE_VALIDACION; `400 NOT_ALLOWED_VALUE` on `idKind` | The audit event carries the segment | api |

### UC-CLI-005: Validate a customer

**Goal:** The reviewer confirms that a requested customer is complete and sends it for final approval.

**Description:** Moves a customer from PENDIENTE_VALIDACION to PENDIENTE_APROBACION when it is qualified (BR-CLI-010) and the reviewer neither submitted nor edited the round (BR-APR-002).

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer |
| Trigger | "Validar" on the customer's page, then confirms |

**Preconditions:** Permissions `customer.read` and `customer.review`; the customer is PENDIENTE_VALIDACION.

**Postconditions (Success):** Status PENDIENTE_APROBACION; the round's `VALIDATE` step by the reviewer; `version` one higher; an `audit_event` `customer.validate`.

**Rules:** BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005

**Prototype:** `bba29ReviewClient` L6997, `qualify29` L6974. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Validar"; a confirmation lists the credit terms, the exemption and the accounts the customer will use; confirms |
| 2 | Web | Sends `POST /api/v1/customers/{id}/validate` with `If-Match` |
| 3 | System | Locks the customer where the id and the version match; checks it is PENDIENTE_VALIDACION and qualified |
| 4 | System | In one transaction: adds the `VALIDATE` step (`Approvals.validate`, which applies BR-APR-002), sets PENDIENTE_APROBACION, inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se validó el cliente." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.review` |

**E2: Not qualified** (at Step 3) `CLI_NOT_QUALIFIED` (BR-CLI-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.missing`, a list of `FISCAL_VERIFIED` (the mark is off) and `EXEMPTION_EXPIRED` (an exempt customer whose `exemptionValidUntil` is before today in Guatemala) |
| 2 | Web | Says what is missing; the reviewer can reject it or the assistant complete it |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reviewer submitted the round or edited the customer during it. Answers `422` with `params.step` `VALIDATE` and `params.role` `SUBMITTER` or `EDITOR`; nothing changes |
| 2 | Web | "Validar" was already disabled with the reason; the answer is shown if it was not |

**E4: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is not PENDIENTE_VALIDACION (the consumer final is ACTIVO). Answers `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |
| 2 | Web | On `412` reloads the customer and asks again |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/validate`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the customer with `status` `PENDIENTE_APROBACION` and `round.validatedBy` the caller.

**Error codes:** `CLI_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-005-01 | Validate on screen | A qualified customer of the second demo company requested by the assistant | The reviewer opens it from "Por revisar", "Validar", confirms | The notice; "Pendiente de aprobación"; the history shows the validation | The customer leaves "Por revisar" | e2e |
| TC-CLI-005-02 | Validated | A qualified customer requested by A | B validates | `200`, PENDIENTE_APROBACION, `version` +1 | Round 1 has SUBMIT by A and VALIDATE by B; `audit_event` `customer.validate` | api |
| TC-CLI-005-03 | Not qualified | An exempt customer without the mark whose validity ended yesterday; one with the mark, exempt until today | Validate each | `422 CLI_NOT_QUALIFIED` with `params.missing` `FISCAL_VERIFIED` and `EXEMPTION_EXPIRED`; the second `200` | The clock is moved by the test | api |
| TC-CLI-005-04 | Submitter cannot validate | A customer requested by the administrator | The administrator validates | `422 APR_SEGREGATION_OF_DUTIES`, `params.role` `SUBMITTER` | Nothing changed | api |
| TC-CLI-005-05 | Wrong status | An active customer; the consumer final | Validate each | `409 CLI_STATUS_INVALID`, `params.status` `ACTIVO` | | api |
| TC-CLI-005-06 | Stale version, no permission, not found | A customer under review | `If-Match: "0"`; as the assistant; another tenant's id | `412`; `403` with `customer.review`; `404` | | api |
| TC-CLI-005-07 | The database keeps the order, the segregation and the step count | As the owner role | A `CUSTOMER` round with `step_count` 1; a `VALIDATE` step by the submitter; an `APPROVE` before any `VALIDATE`; a step on a closed round | The database refuses each | ADR-0017, amendment 4; TC-SUP-005-07 keeps passing | api |

### UC-CLI-006: Approve a customer

**Goal:** The commercial manager gives final approval, so sales may use the customer.

**Description:** Moves a customer from PENDIENTE_APROBACION to ACTIVO when it is still qualified (BR-CLI-010: the fiscal mark may have been switched off, or cleared by a change of the NIT or the legal name, in place during the round, and an exemption may have ended since the validation) and the approver is none of the round's submitter, its editors or its validator (BR-APR-002). The round closes as `APPROVED`.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Aprobar" on the customer's page, then confirms |

**Preconditions:** Permissions `customer.read` and `customer.approve`; the customer is PENDIENTE_APROBACION.

**Postconditions (Success):** Status ACTIVO; the round `APPROVED` with the `APPROVE` step by the approver; `version` one higher; an `audit_event` `customer.approve`.

**Rules:** BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005

**Prototype:** `bba29ApproveClient` L6998. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar", confirms |
| 2 | Web | Sends `POST /api/v1/customers/{id}/approve` with `If-Match` |
| 3 | System | Locks the customer where the id and the version match; checks it is PENDIENTE_APROBACION and still qualified |
| 4 | System | In one transaction: adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002 and closes the round), sets ACTIVO, inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se aprobó el cliente. Ya puede usarse en ventas." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.approve` |

**E2: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not PENDIENTE_APROBACION. Answers `409` with `params.status` |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The approver submitted, edited or validated the round. Answers `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`, `EDITOR` or `VALIDATOR` |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E5: No longer qualified** (at Step 3) `CLI_NOT_QUALIFIED` (BR-CLI-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer fails BR-CLI-010 now, though it passed at validation: the mark was switched off or cleared in place during the round, or its exemption ended since. Answers `422` with `params.missing` as UC-CLI-005 E2, before the step is written; nothing changes and the round stays open (security review of 7a, L2) |
| 2 | Web | Says what is missing; the approver can reject it, or the assistant correct it (switching the mark on again starts a new round) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the customer with `status` `ACTIVO` and `round.status` `APPROVED`.

**Error codes:** `CLI_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-006-01 | Approve on screen | A customer of the second demo company requested by the assistant and validated by the reviewer | The commercial manager opens it from "Por aprobar", "Aprobar", confirms | The notice; "Activo" | The history shows three steps by three people | e2e |
| TC-CLI-006-02 | Approved | Requested by A, validated by B | C approves | `200`, ACTIVO | Round `APPROVED`, `closedAt` set; `audit_event` `customer.approve` | api |
| TC-CLI-006-03 | Three people | Requested by A, validated by B | A approves; B approves; an editor E of the round approves | `422 APR_SEGREGATION_OF_DUTIES` with `SUBMITTER`, `VALIDATOR`, `EDITOR` | The administrator is bound too | api |
| TC-CLI-006-04 | Wrong status | A customer under review | Approve | `409 CLI_STATUS_INVALID` | | api |
| TC-CLI-006-05 | Stale version, no permission | A customer awaiting approval | `If-Match: "0"`; as the reviewer | `412`; `403` with `customer.approve` | | api |
| TC-CLI-006-07 | Qualification checked again | Customers validated by B; then the assistant switches the mark off, or changes the legal name (in place); an exempt customer until today, validated | C approves each; the next day (the clock moved; a new approver signs in) the exempt one | `422 CLI_NOT_QUALIFIED` with `params.missing` `FISCAL_VERIFIED`, twice; then `EXEMPTION_EXPIRED` | The round stays `OPEN`, no `APPROVE` step, no `audit_event` `customer.approve` | api |
| TC-CLI-006-06 | The database keeps ACTIVO behind approval | As the owner role | Set a customer under review to ACTIVO; set one awaiting approval to ACTIVO while its round is `OPEN` | The database refuses each | BR-CLI-001 holds without the application | api |

### UC-CLI-007: Reject a customer

**Goal:** The reviewer or the approver turns a request down, with the reason, so it can be corrected.

**Description:** Moves a customer under review or awaiting approval to RECHAZADO with a reason, closing the round as `REJECTED`. Under review it needs `customer.review`, awaiting approval `customer.approve` (the permission of the step it replaces). The person who submitted or edited the round cannot reject it either (BR-APR-002). A rejected customer is resubmitted by changing it (UC-CLI-004 A2).

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer or commercial manager |
| Trigger | "Rechazar" on the customer's page, writes the reason, confirms |

**Preconditions:** Permission `customer.read`, and `customer.review` or `customer.approve` by the status; the customer is PENDIENTE_VALIDACION or PENDIENTE_APROBACION.

**Postconditions (Success):** Status RECHAZADO; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `customer.reject` (WARNING) with the reason.

**Rules:** BR-CLI-001, BR-APR-002, BR-APR-005

**Prototype:** `bba29RejectClient` L6999. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar" opens a dialog with "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/customers/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the reason; locks the customer where the id and the version match; checks the status and the permission of that status |
| 4 | System | In one transaction: adds the `REJECT` step (`Approvals.reject`, which applies BR-APR-002 and closes the round), sets RECHAZADO, inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se rechazó el cliente."; the page shows the reason |

#### Error Flows

**E1: No permission for the step** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `customer.review` nor `customer.approve`: `403` with `params.permission` `customer.review`, before the customer is read, so its existence and status do not show. Under review without `customer.review`, or awaiting approval without `customer.approve`: `403` naming the one missing. The endpoint is open to any session; this check is the use case's, since the permission depends on the status (as UC-SUP-007) |

**E2: No reason** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, blank or `null`: `REQUIRED`; over 500 characters: `TOO_LONG` |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The rejecter submitted or edited the round: `422` with `params.step` `REJECT` |

**E4: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not under review nor awaiting approval: `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. Access: any session, the permission checked by status (E1).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "La constancia de exención no corresponde al NIT del cliente." }
```

**Sample Response** `200`, `ETag: "3"`: the customer with `status` `RECHAZADO` and `round.status` `REJECTED`.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-007-01 | Reject and resubmit on screen | A customer of the second demo company under review | The reviewer rejects with a reason; the assistant opens it, "Corregir y reenviar", saves | "Rechazado" with the reason; then "Pendiente de revisión" | The history shows rounds 1 (rejected, with the reason) and 2 | e2e |
| TC-CLI-007-02 | Rejected at review | Requested by A | B (`customer.review`) rejects with a reason | `200`, RECHAZADO | Round `REJECTED` with the reason; `audit_event` `customer.reject` WARNING with the reason | api |
| TC-CLI-007-03 | Rejected at approval | Validated by B | C (`customer.approve`) rejects | `200`, RECHAZADO | | api |
| TC-CLI-007-04 | Permission by status | Under review; awaiting approval; a reader with `customer.read` only | The reader rejects the first and a random id; the commercial manager (no `customer.review`) rejects the first; the reviewer (no `customer.approve`) the second | `403` for the reader both times (no `404`); then `403` with `params.permission` `customer.review`, then `customer.approve` | Nothing changed | api |
| TC-CLI-007-05 | No reason, own request | Under review, requested by A | `{}`; `{ "reason": "  " }`; A rejects with a reason | `400 VALIDATION_FAILED` with `REQUIRED` twice; `422 APR_SEGREGATION_OF_DUTIES` | | api |
| TC-CLI-007-06 | Wrong status, stale version | An active customer; one under review at version 1 | Reject the first; the second with `If-Match: "0"` | `409 CLI_STATUS_INVALID`; `412 VERSION_CONFLICT` | | api |

### UC-CLI-008: Deactivate or block a customer

**Goal:** The commercial manager stops a customer from being used: for no further sales (INACTIVO) or because of a concern (BLOQUEADO).

**Description:** Moves an ACTIVO customer to INACTIVO or BLOQUEADO with a required reason; the customer keeps its data and history. The consumer final is never stopped (BR-CLI-007). A customer with an open receivables balance cannot be stopped (BR-CLI-009, E5): `partners` cannot read the receivables (they are `sales`', a module above it), so it declares `partners.api.CustomerHolds` (as `SupplierHolds`: `balance(customerId)`, cents, read with the customer's row locked) and `sales` implements it with increment 7b; `partners` adds the balances of every holder, and with no holder the balance is 0. The stop locks the customer's row (`FOR UPDATE`, as every write of `partners.cli`), which a credit sale's `FOR NO KEY UPDATE` waits for (UC-SAL), so the two never cross.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Inactivar o bloquear" on an active customer's page |

**Preconditions:** Permissions `customer.read` and `customer.block`; the customer is ACTIVO.

**Postconditions (Success):** Status INACTIVO or BLOQUEADO; `stopReason`, `stoppedAt`, `stoppedBy` set; `version` one higher; an `audit_event` `customer.stop` (WARNING) with the status and the reason.

**Rules:** BR-CLI-001, BR-CLI-007, BR-CLI-009, BR-APR-005

**Prototype:** `bba29DeactivateClient` L6994. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Inactivar o bloquear" opens a dialog: "Inactivo · no permite nuevas ventas" or "Bloqueado · revisión o riesgo", and "Motivo" (required); confirms with "Inactivar" or "Bloquear" |
| 2 | Web | Sends `POST /api/v1/customers/{id}/stop` with `{ "status": "INACTIVO" or "BLOQUEADO", "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the customer where the id and the version match; checks it is ACTIVO and not the consumer final; asks `CustomerHolds` for its receivables balance (E5) |
| 4 | System | In one transaction: sets the status and the stop fields, inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se inactivó el cliente." or "Se bloqueó el cliente." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.block` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` missing or not INACTIVO or BLOQUEADO: `REQUIRED` or `NOT_ALLOWED_VALUE`; `reason` missing or blank: `REQUIRED`; over 500: `TOO_LONG` |

**E3: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not ACTIVO. Answers `409` with `params.status` |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E5: Open receivables** (at Step 3) `CLI_HAS_BALANCE` (BR-CLI-009), designed and coded with 7a; its holder and test with 7b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer's receivables balance (`partners.api.CustomerHolds`, implemented by `sales` with 7b) is above 0, read while the customer's row is locked. Answers `409` with `params.balance` (cents); nothing changes and no `audit_event` is written |
| 2 | Web | Says the customer cannot be stopped while it has a balance in Cuentas por cobrar, with the balance formatted |

**7b-2** (designed with UC-SAL, 2026-11-25): the balance C-005 is lowered by each receipt and raised again by its void (UC-SAL-009, UC-SAL-010), so a customer collected in full can be stopped (TC-SAL-009-20); a receipt voided after the stop leaves the stopped customer with a balance, which this use case does not undo (UC-SAL-010 A3). Its test case is written with 7b-1, under the sales use case that creates a balance: TC-SAL-003-22 (UC-SAL-003), which lives in `integrations` (`SaleCustomerApiTest`), above `sales`, the module that implements `CustomerHolds` (a `partners` test cannot reach a module above it), as TC-PAY-003-25 for suppliers. The stop locks the customer `FOR UPDATE` and a credit sale `FOR NO KEY UPDATE` (`Customers.lock`), a cash sale `FOR SHARE`, each before anything that references the customer: they serialise and never deadlock.

**E6: The consumer final** (at Step 3) `CLI_FINAL_CONSUMER_FIXED` (BR-CLI-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is the consumer final. Answers `409`; nothing changes |
| 2 | Web | Its page offers no "Inactivar o bloquear" |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/stop`: synchronous. **`If-Match` required.** Body `{ "status": "INACTIVO" | "BLOQUEADO", "reason": "…" }`. The path is `stop` (the approved 7a list), where the supplier's is `deactivate`: the one action makes a customer inactive or blocked.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "status": "BLOQUEADO", "reason": "Cheques rechazados en revisión." }
```

**Sample Response** `200`, `ETag: "4"`: the customer with `status` `BLOQUEADO`, `stopReason` the reason, `stoppedBy` the caller.

**Error codes:** `VALIDATION_FAILED` (400), `CLI_STATUS_INVALID` (409), `CLI_HAS_BALANCE` (409, with 7b), `CLI_FINAL_CONSUMER_FIXED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

E5 is tested with 7b-1 by TC-SAL-003-22, in `integrations` (`integrations.sal.SaleCustomerApiTest`: an issue needs the simulated certifier, which `sales`' tests cannot reach).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-008-01 | Block on screen | An active customer of the second demo company | The commercial manager blocks it with a reason | The notice; "Bloqueado" and the reason on the page | "Reactivar" offered | e2e |
| TC-CLI-008-02 | Deactivated and blocked, no holder | Two active customers; no `CustomerHolds` implementation (`partners` alone) | `INACTIVO` with a reason; `BLOQUEADO` with a reason | `200` each (the balance is 0 with no holder) | Stop fields set; `audit_event` `customer.stop` WARNING with status and reason | api |
| TC-CLI-008-03 | Invalid body, wrong status | An active customer; one under review | `{ "status": "BAJA" }`; `{ "status": "INACTIVO" }`; the second with a valid body | `400` with `NOT_ALLOWED_VALUE` and `REQUIRED`; `409 CLI_STATUS_INVALID` | | api |
| TC-CLI-008-04 | Stale version, no permission, not found | An active customer | `If-Match: "0"`; as the reviewer; another tenant's id | `412`; `403` with `customer.block`; `404` | | api |
| TC-CLI-008-05 | The consumer final is never stopped | The company's consumer final | `INACTIVO` with a reason, as the administrator; as the owner role, set its status to INACTIVO | `409 CLI_FINAL_CONSUMER_FIXED`; the database refuses | Still ACTIVO; no audit event | api |

### UC-CLI-009: Reactivate a customer

**Goal:** The commercial manager returns a stopped customer to use.

**Description:** An INACTIVO customer becomes ACTIVO at once. A BLOQUEADO customer goes back through approval: a new round with the manager as submitter, status PENDIENTE_VALIDACION (BR-CLI-008). The stop fields are cleared either way.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Reactivar" on a stopped customer's page, then confirms |

**Preconditions:** Permissions `customer.read` and `customer.block`; the customer is INACTIVO or BLOQUEADO.

**Postconditions (Success):** ACTIVO (from INACTIVO) or PENDIENTE_VALIDACION with a new `OPEN` round (from BLOQUEADO); stop fields `null`; `version` one higher; an `audit_event` `customer.reactivate` with the old and new status.

**Rules:** BR-CLI-001, BR-CLI-008, BR-APR-005

**Prototype:** none (the prototype cannot reactivate a customer, L6994). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Reactivar"; for a blocked customer the confirmation says it goes to review first; confirms |
| 2 | Web | Sends `POST /api/v1/customers/{id}/reactivate` with `If-Match` |
| 3 | System | Locks the customer where the id and the version match; checks it is INACTIVO or BLOQUEADO |
| 4 | System | In one transaction: sets ACTIVO, or PENDIENTE_VALIDACION with `Approvals.submit`; clears the stop fields; inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se reactivó el cliente." or "El cliente quedó pendiente de revisión." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.block` |

**E2: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001, BR-CLI-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not INACTIVO nor BLOQUEADO (a pending or rejected customer is not reactivated: it goes through its round). Answers `409` with `params.status` |

**E3: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/reactivate`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "5"`: the customer with `status` `ACTIVO`, or `PENDIENTE_VALIDACION` with `round` `{ "number": 2, "status": "OPEN", … }`.

**Error codes:** `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-009-01 | Reactivate a blocked customer on screen | A blocked customer of the second demo company | The commercial manager "Reactivar", confirms | "Pendiente de revisión"; the history shows a new round submitted by the manager | The stop reason no longer shows | e2e |
| TC-CLI-009-02 | From INACTIVO at once | An inactive customer | Reactivate | `200`, ACTIVO | Stop fields `null`; no new round; `audit_event` `customer.reactivate` | api |
| TC-CLI-009-03 | From BLOQUEADO through approval | A blocked customer | Reactivate as C; then C validates | `200`, PENDIENTE_VALIDACION, round 2 `OPEN` submitted by C; then `422 APR_SEGREGATION_OF_DUTIES` | Round 1 still `APPROVED` | api |
| TC-CLI-009-04 | Wrong status | A customer under review; a rejected one; an active one | Reactivate each | `409 CLI_STATUS_INVALID` each | | api |
| TC-CLI-009-05 | Stale version, no permission, not found | An inactive customer | `If-Match: "0"`; as the assistant; another tenant's id | `412`; `403` with `customer.block`; `404` | | api |

### UC-CLI-010: Load a roster batch

**Goal:** The sales assistant loads the company's associates from the client's own roster file in one action, each as a customer waiting for review.

**Description:** The browser reads the client's CSV and sends its rows, with a label such as the payroll month (the file is never sent or stored). Each row becomes a customer of segment `SOCIO` and type `PERSONA` with its employee code, name, NIT or CUI and "perfil fiscal verificado", in PENDIENTE_VALIDACION with its own first round submitted by the loader, naming the batch (BR-CLI-014, BR-CLI-001). Credit is on only for a row with both a limit and credit days (BR-CLI-003). All or none: any refused row refuses the batch, each refusal naming its row.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Cargar padrón" on the tab "Lotes" of "Aprobación de clientes" |

**Preconditions:** Permissions `customer.read` and `customer.create`.

**Postconditions (Success):** A `customer_batch` with the label and the row count; one customer per row, each with its `CLI` code, its round 1 `OPEN` with the `SUBMIT` step by the loader, and `batchId`; an `audit_event` `customer.create` per member (with `batchId`) and one `customer_batch.create` with the count.

**Rules:** BR-CLI-014, BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-013, BR-NUM-002, BR-APR-005

**Prototype:** V231 `ClientesAR`, the roster load (the payroll's associates). Deliberate differences: the server never receives the file, only its rows; a refused row refuses the whole batch; each member still goes through review and approval (decided in bulk, UC-CLI-012).

**Counts:** none. The `CLI` number series of the year is taken once per member and held from the first to the commit (numbering without gaps, BR-NUM): another customer's creation in the company waits for a load, up to the lock timeout's `503` on a slow one of 500 rows (db-reviewer, 2026-12-08).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cargar padrón", types the label, chooses the CSV (columns `codigo_empleado`, `nombre`, `tipo_documento` `NIT` or `CUI`, `documento`, `verificado` `SI` or `NO`, `limite_credito` in quetzales, `dias_credito`; a header row); the page shows the rows read |
| 2 | Web | Sends `POST /api/v1/customer-batches` with an `Idempotency-Key` and `{ sourceLabel, rows: [...] }` |
| 3 | System | Reads the body (each row as UC-CLI-003's body restricted to the row's fields, with `segment` `SOCIO` and `customerType` `PERSONA`); checks every row (BR-CLI-002, BR-CLI-003, BR-CLI-013) and that no employee code, and no NIT or CUI of its kind, repeats an earlier row or is a customer's already |
| 4 | System | In one transaction: inserts the batch; for each row in order, `Approvals.submit`, the next `CLI` number, the customer with `batch_id`, its `audit_event`; then the batch's `audit_event` |
| 5 | System | Answers `201` with the batch (UC-CLI-011's shape without its members), `Location: /api/v1/customer-batches/{id}` |
| 6 | Web | Opens the batch's page: "Se cargó el padrón: N clientes pendientes de validación." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.create` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-002, BR-CLI-003, BR-CLI-013, BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with every field error: `sourceLabel` (`REQUIRED`, `TOO_LONG` over 120, `INVALID_FORMAT` a control character); `rows` (`REQUIRED`, `TOO_SHORT` with none, `TOO_LONG` over 500); a row's own as `rows[n].field`: a field outside the row's (`UNKNOWN_FIELD`; `segment`, `customerType` and `creditEnabled` among them), `employeeCode` and `legalName` `REQUIRED`, `nit` `INVALID_FORMAT` with `params.format` `nit` or `cui` (a CUI is always allowed: every member is a `PERSONA`), `creditLimit` or `creditDays` `OUT_OF_RANGE` with `params.min` 1 when the other is above 0 |
| 2 | Web | Lists the refused rows with their messages, the file's row numbers beside them; nothing was loaded |

**E3: A row repeats another or a customer** (at Step 3) `VALIDATION_FAILED` (BR-CLI-002, BR-CLI-013, BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `rows[n].employeeCode` or `rows[n].nit` `NOT_UNIQUE`: the later of two rows of the file with one code, or with one NIT or CUI of one kind (as normalised); a row whose code, or NIT or CUI of its kind, is a customer's of the company already. Answers `400` with the others' errors too |
| 2 | Web | As E2 |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-003 E5: a replay answers the stored `201`; only the request's hash and the answer (the batch without its members) are stored |

**E5: Waited too long for a number** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-003 E6; nothing was loaded |

#### Alternative Flows

**A1: A row with credit** (at Step 3) (BR-CLI-003, BR-SAL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row with a limit above 0 and 1 to 365 credit days is stored with credit enabled; a sale may use it once the customer's round approves it (a limit still to be approved gives no credit, 5-L a). A row with neither is on cash |

#### API Endpoint

`POST /api/v1/customer-batches`: synchronous. **`Idempotency-Key` required.** A row's fields: `employeeCode`, `legalName`, `idKind` (`NIT` default, or `CUI`), `nit`, `fiscalVerified` (default `false`), `creditLimit` (cents), `creditDays`, `email`, `phone`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "sourceLabel": "Planilla noviembre 2026",
  "rows": [ { "employeeCode": "E-0001", "legalName": "Ana Ejemplo Prueba", "idKind": "CUI", "nit": "0123456780101",
              "fiscalVerified": true, "creditLimit": 300000, "creditDays": 30 } ] }
```

**Sample Response** `201`, `Location: /api/v1/customer-batches/{id}`: `{ "id": "…", "sourceLabel": "Planilla noviembre 2026", "rowCount": 1, "createdAt": "…", "createdBy": "…", "createdByName": "…", "counts": { "pendingValidation": 1, "pendingApproval": 0, "active": 0, "rejected": 0, "other": 0 }, "atValidation": 1, "atApproval": 0 }`.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

Every name and code in these tests is invented (BR-CLI-014): never an associate's from the prototype.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-010-01 | Load an invented roster of 5 rows on screen | The second demo company | The assistant "Cargar padrón", a label and a CSV of 5 invented rows (one with credit, one by NIT), "Cargar" | The batch's page with 5 members "Pendiente de validación" | The batch heads the tab "Lotes" | e2e |
| TC-CLI-010-02 | Loaded | 3 rows: one CUI with credit, one NIT on cash, one not verified | Load as A | `201`; 3 customers `SOCIO`, `PERSONA`, PENDIENTE_VALIDACION, `batchId` the batch, each round 1 `OPEN` submitted by A; credit on the first only | `rowCount` 3, `atValidation` 3; `audit_event` 3 `customer.create` and 1 `customer_batch.create` | api |
| TC-CLI-010-03 | Invalid rows refuse the batch | Rows with no name, a CUI of 12 digits, `segment` sent; then a well-formed file whose second row has a limit without days | Load each | `400` with `rows[0].legalName` `REQUIRED`, `rows[1].nit` `INVALID_FORMAT`, `rows[2].segment` `UNKNOWN_FIELD`; then `400` with errors on `rows[1].` only (BR-CLI-003, checked once the body is well formed, as UC-CLI-003's) | No customer and no batch written | api |
| TC-CLI-010-04 | Repeats refuse the batch | A customer with employee code E-9 | Rows: E-1, E-1 again, one with the existing E-9, two with one CUI written with and without hyphens | `400`: `rows[1].employeeCode`, `rows[2].employeeCode`, `rows[4].nit` `NOT_UNIQUE` | Nothing written | api |
| TC-CLI-010-05 | Limits, key and permission | | No rows; 501 rows; a replay of a loaded batch's key; as the reviewer | `400` `rows` `TOO_SHORT`; `400` `rows` `TOO_LONG`; the same `201` and no second batch; `403` with `customer.create` | | api |
| TC-CLI-010-06 | The database keeps the batch | As the owner and as the application role | Update or delete a batch; a member into a batch of another transaction; an `EMPLEADO` member; a batch with fewer members than `row_count`; change a member's `batch_id` | Each refused | The application role has no update grant on `customer_batch` nor on `customer.batch_id` | api |
| TC-CLI-010-07 | 500 rows | | Load 500 invented rows | `201`, 500 members | Under the request limit of the test stack | api |

### UC-CLI-011: List roster batches

**Goal:** The reviewer and the approver find the batches waiting for them.

**Description:** The company's batches, newest first, each with its members counted by status and how many wait at the batch's validation and approval (BR-CLI-014: a member in its first round, unchanged since the load, or since its validation). A row opens the batch (UC-CLI-016). One use case per operation: the list's UC-CLI-011/012 were split into UC-CLI-011, 016 (see one batch), 012 (validate), 017 (approve) and 018 (reject) (orchestrator, 2026-12-08).

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer, commercial manager |
| Trigger | The tab "Lotes" of "Aprobación de clientes" |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-014, BR-APR-005

**Prototype:** V231 `ClientesAR` (the batch's state in the tray). Deliberate differences: the state is derived from the members, never stored.

**Counts:** a batch's counts are one grouped statement over the members of the page's batches (at most 500 each, through `customer_batch_member_idx`); the members themselves are read only by UC-CLI-016. The list's `total` is a COUNT of the company's batches (a few a month).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab "Lotes" |
| 2 | Web | Sends `GET /api/v1/customer-batches?page=1&size=200`, every page |
| 3 | System | Answers `200` with the page, default sort `-createdAt` (then the id) |
| 4 | Web | Lists Lote, Cargado, Cargado por, Filas, "Por revisar", "Por aprobar", Estado; a row opens the batch (UC-CLI-016); "Cargar padrón" (UC-CLI-010) for `customer.create` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/customer-batches`: synchronous, **offset pagination** (`page`, `size`; default 50, at most 200). Sortable: `createdAt` (default `-createdAt`, then the id in the same direction). No filter.

**Item:** `id`, `sourceLabel`, `rowCount`, `createdAt`, `createdBy`, `createdByName`, `counts` `{ pendingValidation, pendingApproval, active, rejected, other }` (other: INACTIVO or BLOQUEADO), `atValidation`, `atApproval`; never `members`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-011-01 | The list's order, a tie and the counts | Three batches; the second and third given one `created_at` (a tie, the guard lifted by the fixture for its one statement); one member of the first validated alone | `GET /customer-batches`; `sort=createdAt` | The newest first, the tie by id descending; ascending with the sort, the tie by id ascending; the first's `counts` and `atValidation`, `atApproval` follow its members | `total` 3; no `members` in the list | api |
| TC-CLI-011-02 | Sort and permission | | `sort=-rowCount`; as a user without `customer.read` | `400 SORT_FIELD_INVALID`; `403` | | api |

### UC-CLI-012: Validate a roster batch

**Goal:** The reviewer validates a batch's members in one action.

**Description:** The action acts on the members at the batch's validation (BR-CLI-014): those PENDIENTE_VALIDACION in their first round unchanged since the load (version 1). Each member takes its own engine step (`Approvals.validate`) with segregation of duties as one by one (BR-APR-002), and its own status change and `audit_event` as UC-CLI-005. All or none: a refusal for one member acted on refuses the action. The approval is UC-CLI-017 and the rejection UC-CLI-018, with the same shape.

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer |
| Trigger | "Validar lote" on the batch's page, then confirms |

**Preconditions:** Permission `customer.review`.

**Postconditions (Success):** Each member acted on PENDIENTE_APROBACION, its round's `VALIDATE` step by the caller, `version` one higher, its `audit_event` `customer.validate` (with `batchId`); one `audit_event` `customer_batch.validate` with the count acted on.

**Rules:** BR-CLI-014, BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005

**Prototype:** V231 `ClientesAR` (the batch's bulk approval, 5-M). Deliberate differences: two steps by two people (BR-APR-002), each member's own round kept.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the batch's page clicks "Validar lote"; the confirmation says how many members it acts on; confirms |
| 2 | Web | Sends `POST /api/v1/customer-batches/{id}/validate` with `If-Match` the batch's token (UC-CLI-016) |
| 3 | System | Locks the batch's members `FOR UPDATE` in id order (the lock a single action takes on one customer, so the two cannot deadlock; a single action or a credit sale on a member waits for the bulk's commit, up to the lock timeout's `503`); compares the token; picks the members at the step; checks BR-CLI-010 for each |
| 4 | System | In one transaction, for each member acted on: the engine's step, the status, the `audit_event`; then the batch's `audit_event` |
| 5 | System | Answers `200` with `{ acted, leftOut: [{ code, status, reason }], batch }` (`reason` `STATUS` when not at the step, `CHANGED` when changed since or in a later round; `batch` with its members) and the new `ETag` |
| 6 | Web | "N socios validados"; the members left out are listed |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` `customer.review` |

**E2: No member at the step** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.step` `VALIDATION`; nothing changes |

**E3: A member not qualified** (at Step 3) `CLI_NOT_QUALIFIED` (BR-CLI-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.members` `[{ code, missing }]`, every member acted on that misses a qualification (as UC-CLI-005 E2); nothing changes |
| 2 | Web | Lists them on the page: the assistant completes each, or the reviewer rejects them one by one; the action can then be repeated |

**E4: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller loaded the batch (submitted its members' rounds): the engine's refusal for the first such member, `422` with `params.step` and `params.role`; nothing changes. One such member refuses the whole action (all or none). A member the caller edited is not acted on: the edit raised its version, so it goes on alone |

**E5: Stale or missing token, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current` (the batch's token now); `428`; `404` |
| 2 | Web | On `412` reloads the batch and asks again |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customer-batches/{id}/validate` (no body): synchronous. **`If-Match` required:** the batch's token (UC-CLI-016).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "8"`: `{ "acted": 4, "leftOut": [ { "code": "CLI-2026-000031", "status": "PENDIENTE_VALIDACION", "reason": "CHANGED" } ], "batch": { …, "members": [ … ] } }`.

**Error codes:** `CLI_STATUS_INVALID` (409), `CLI_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-012-01 | Validate on screen | TC-CLI-010-01's batch | The reviewer "Validar lote", confirms | 5 members "Pendiente de aprobación" | "Validar lote" no longer offered | e2e |
| TC-CLI-012-02 | Validated in bulk | A batch of 3 loaded by A | B validates | `200`, `acted` 3; each PENDIENTE_APROBACION, version 2, round 1 VALIDATE by B | 3 `customer.validate` and 1 `customer_batch.validate`; the new `ETag` | api |
| TC-CLI-012-03 | Changed members go on alone | A batch of 3: one edited in place (an EDIT step), one with a sensitive change (round 2) | B validates | `acted` 1; `leftOut` the two with `CHANGED` | The edited one still PENDIENTE_VALIDACION | api |
| TC-CLI-012-04 | Not qualified | A batch with one row not verified | B validates | `422 CLI_NOT_QUALIFIED`, `params.members` the one with `FISCAL_VERIFIED` | Nothing changed | api |
| TC-CLI-012-05 | Segregation, the loader | A batch loaded by A, who also holds `customer.review` | A validates | `422 APR_SEGREGATION_OF_DUTIES` `SUBMITTER` | Nothing changed | api |
| TC-CLI-012-06 | Token, permission, not found | A batch | `If-Match: "0"`; no `If-Match`; validate as the manager; another tenant's batch | `412` with the token; `428`; `403` `customer.review`; `404` | | api |
| TC-CLI-012-07 | 500 members | A batch of 500 | Validate | `200`, `acted` 500 | Under the request limit of the test stack | api |

### UC-CLI-016: See a roster batch

**Goal:** The reviewer and the approver see a batch's members and what each waits for.

**Description:** One batch with its counts (UC-CLI-011's item) and its members, each with the step of the batch it waits at (BR-CLI-014), and the batch's read token for the bulk actions (UC-CLI-012, UC-CLI-017, UC-CLI-018).

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer, commercial manager |
| Trigger | A batch in the tab "Lotes"; the page after a load (UC-CLI-010) |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-014, BR-APR-005

**Prototype:** V231 `ClientesAR`. Deliberate differences: as UC-CLI-011.

**Counts:** as UC-CLI-011, for one batch; its members (at most 500) through `customer_batch_member_idx`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a batch |
| 2 | Web | Sends `GET /api/v1/customer-batches/{id}` |
| 3 | System | Answers `200` with the batch and its members, `ETag` the token |
| 4 | Web | Shows the tiles (Filas, Por revisar, Por aprobar, Activos, Rechazados) and the members (Código, Código de empleado, Nombre, Documento, Estado, Paso del lote); "Validar lote", "Aprobar lote" and "Rechazar lote" by permission and what waits |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for an unknown id, one that is not a UUID, or another company's (ADR-0004) |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/customer-batches/{id}`: UC-CLI-011's item plus `members` in employee code order (then the id): `{ id, code, legalName, idKind, nit, employeeCode, status, version, batchStep }`, where `batchStep` is `VALIDATION` or `APPROVAL` while the member waits at that step of the batch, else `null`. **`ETag`:** the sum of the members' versions, the batch's read token for the `If-Match` of UC-CLI-012, UC-CLI-017 and UC-CLI-018 (a version only rises, so any change to any member changes it).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-016-01 | A batch's members and token | A batch of 3, one member edited in place, one validated alone | `GET /customer-batches/{id}` | `members` by employee code; `batchStep` `VALIDATION`, `null` (the edited one), `APPROVAL` | `ETag` the sum of the versions, changing after another edit | api |
| TC-CLI-016-02 | Permission and not found | A batch | As a user without `customer.read`; another tenant's batch; an id that is not a UUID | `403`; `404`; `404` | | api |

### UC-CLI-017: Approve a roster batch

**Goal:** The commercial manager approves a batch's validated members in one action.

**Description:** As UC-CLI-012 at the batch's approval (BR-CLI-014): the members PENDIENTE_APROBACION in their first round unchanged since their validation (version 2), whoever validated them, in bulk or alone. Each takes `Approvals.approve`, BR-CLI-010 checked again (as UC-CLI-006 E5), and its own status change and `audit_event` as UC-CLI-006.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Aprobar lote" on the batch's page, then confirms |

**Preconditions:** Permission `customer.approve`.

**Postconditions (Success):** Each member acted on ACTIVO, its round `APPROVED` by the caller, `version` one higher, its `audit_event` `customer.approve`; one `audit_event` `customer_batch.approve` with the count acted on.

**Rules:** BR-CLI-014, BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005

**Prototype:** V231 `ClientesAR` (5-M). Deliberate differences: as UC-CLI-012.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the batch's page clicks "Aprobar lote"; the confirmation says how many members it acts on; confirms |
| 2 | Web | Sends `POST /api/v1/customer-batches/{id}/approve` with `If-Match` the batch's token |
| 3 | System | As UC-CLI-012 step 3, at the approval |
| 4 | System | As UC-CLI-012 step 4, with `Approvals.approve` |
| 5 | System | As UC-CLI-012 step 5 |
| 6 | Web | "N socios aprobados"; the members left out are listed |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` `customer.approve` |

**E2: No member at the step** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.step` `APPROVAL`; nothing changes |

**E3: A member not qualified** (at Step 3) `CLI_NOT_QUALIFIED` (BR-CLI-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-012 E3: the mark switched off or the exemption expired since the validation |

**E4: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller loaded the batch or validated a member acted on: `422` with `params.step` and `params.role`; nothing changes |

**E5: Stale or missing token, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-012 E5 |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customer-batches/{id}/approve` (no body): synchronous, as UC-CLI-012. **`If-Match` required:** the batch's token (UC-CLI-016).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `CLI_STATUS_INVALID` (409), `CLI_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-017-01 | Approve on screen | TC-CLI-012-01's batch | The commercial manager "Aprobar lote", confirms | 5 members "Activo" | A member's page shows its round validated and approved | e2e |
| TC-CLI-017-02 | Approved in bulk, one validated alone | A batch of 3: one member validated alone by B, the other two in bulk by B (`leftOut` the first, `STATUS`) | C approves | `200`, `acted` 3, each ACTIVO, each round APPROVED | 3 `customer.approve` | api |
| TC-CLI-017-03 | Segregation, the validator | A batch validated in bulk by D, who also holds `customer.approve` | D approves | `422 APR_SEGREGATION_OF_DUTIES` `VALIDATOR` | Nothing changed | api |
| TC-CLI-017-04 | Nothing at the step, permission | A batch at validation; then validated | C approves; then B approves | `409 CLI_STATUS_INVALID` `params.step` `APPROVAL`; `403` `customer.approve` | | api |

### UC-CLI-018: Reject a roster batch

**Goal:** The reviewer, or the commercial manager, rejects the members at their step of a batch with one reason.

**Description:** As UC-CLI-012 on the members at the step the body names (BR-CLI-014), without BR-CLI-010: `VALIDATION` for `customer.review`, `APPROVAL` for `customer.approve`. Each takes `Approvals.reject` with the reason and becomes RECHAZADO, as UC-CLI-007.

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer (at validation); commercial manager (at approval) |
| Trigger | "Rechazar lote" on the batch's page, types the reason, confirms |

**Preconditions:** Permission `customer.review` (step `VALIDATION`) or `customer.approve` (step `APPROVAL`).

**Postconditions (Success):** Each member acted on RECHAZADO, its round REJECTED with the reason by the caller, `version` one higher, its `audit_event` `customer.reject` with the reason; one `audit_event` `customer_batch.reject` with the count acted on.

**Rules:** BR-CLI-014, BR-CLI-001, BR-APR-002, BR-APR-005

**Prototype:** V231 `ClientesAR`. Deliberate differences: as UC-CLI-012.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar lote", types the reason; the step is the one the page offers to the caller (validation for the reviewer, approval for the manager) |
| 2 | Web | Sends `POST /api/v1/customer-batches/{id}/reject` with `If-Match` and `{ step, reason }` |
| 3 | System | Checks the step's permission; then as UC-CLI-012 step 3 on the members at that step, without BR-CLI-010 |
| 4 | System | As UC-CLI-012 step 4, with `Approvals.reject` and the reason |
| 5 | System | As UC-CLI-012 step 5 |
| 6 | Web | "N socios rechazados" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` `customer.review` (step `VALIDATION`) or `customer.approve` (step `APPROVAL`) |

**E2: No member at the step** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.step`; nothing changes |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-012 E4 or UC-CLI-017 E4 by the step |

**E4: Stale or missing token, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-012 E5 |

**E5: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `step` `REQUIRED` or `NOT_ALLOWED_VALUE`; `reason` `REQUIRED` or `TOO_LONG` (500) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customer-batches/{id}/reject` with `{ "step": "VALIDATION" | "APPROVAL", "reason": "…" }`: synchronous, as UC-CLI-012. **`If-Match` required:** the batch's token (UC-CLI-016).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Error codes:** `CLI_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-018-01 | Reject in bulk | A batch of 2 at validation | B rejects at `VALIDATION` with a reason; then C rejects at `APPROVAL` | `200`, both RECHAZADO; then `409 CLI_STATUS_INVALID` `params.step` `APPROVAL` | Each round REJECTED | api |
| TC-CLI-018-02 | Body and permission | A batch at validation | C rejects at `VALIDATION`; B sends `{ "step": "OTRO" }` | `403`; `400` `step` `NOT_ALLOWED_VALUE`, `reason` `REQUIRED` | | api |
| TC-CLI-018-03 | Segregation, the loader | A batch loaded by A, who also holds `customer.review` | A rejects at `VALIDATION` | `422 APR_SEGREGATION_OF_DUTIES` `SUBMITTER` | Nothing changed | api |

---


### UC-CLI-013: See the clean-up proposal

**Goal:** The commercial manager sees which customers from before the segments are still active, and which of them can be stopped.

**Description:** The company's ACTIVO customers in segment `ANTERIOR`, never the consumer final (BR-CLI-015), each with what it owes (shown with `sale.read`, as UC-CLI-001) and whether it can be stopped now (`holdReason` `HAS_BALANCE` when it owes, whatever the session may read, as UC-CLI-008 E5).

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Depuración de clientes" on the customer list |

**Preconditions:** Permission `customer.block`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-015, BR-CLI-009, BR-APR-005

**Prototype:** V231 `ClientesAR` `depurar`. Deliberate differences: a proposal a person confirms (UC-CLI-014), never an automatic move at sign-in.

**Counts:** `total` is a COUNT of the proposal (one company's customers from before the segments, hundreds at most, read when a person opens the page; `db/CLAUDE.md`, "Counters", rule 5), through `customer_status_idx` `(tenant_id, status, code)`. The balances: C-005 by primary key for the page's customers, two reads (the one shown for `sale.read`, and `CustomerHolds.owed` for `holdReason`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Depuración de clientes" |
| 2 | Web | Sends `GET /api/v1/customers/cleanup-proposal?page=1&size=200`, every page |
| 3 | System | Answers `200` with the page, default sort `code` (then the id) |
| 4 | Web | Lists Código, Cliente, NIT, Crédito, Saldo (with `sale.read`) and a mark on the customers that cannot be stopped ("Tiene saldo"); each other row can be chosen |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.block` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### Alternative Flows

**A1: Nothing to clean** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "No hay clientes por depurar": every customer from before the segments was classified or stopped |

#### API Endpoint

`GET /api/v1/customers/cleanup-proposal`: synchronous, **offset pagination** (`page`, `size`; default 50, at most 200). Sortable: `code` (default), `legalName` (then the id). No filter.

**Item:** `id`, `code`, `legalName`, `nit`, `idKind`, `creditEnabled`, `creditLimit`, `balance` (cents; `null` without `sale.read`), `holdReason` (`HAS_BALANCE` or `null`). No `version`: UC-CLI-014 sends ids only and checks each customer again under its lock (E3), which is the control.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-013-01 | The proposal | A company of the test's own: two ACTIVO `ANTERIOR` customers, one `ANTERIOR` INACTIVO, one ACTIVO `INSTITUCIONAL`, the consumer final | `GET /customers/cleanup-proposal` | The two ACTIVO `ANTERIOR` only, by code | `total` 2; `holdReason` and `balance` `null` (no module holds receivables in `partners`' tests) | api |
| TC-CLI-013-02 | A balance holds a customer | Two ACTIVO `ANTERIOR` customers, one owing on a credit sale (C-005) | As the manager without `sale.read`; with it | `holdReason` `HAS_BALANCE` on the one that owes both times; `balance` `null`, then the amounts | `integrations`' `SaleCustomerApiTest` (a sale needs `sales`) | api |
| TC-CLI-013-03 | Sort and permission | Two `ANTERIOR` customers named "B…" and "A…" | `sort=legalName`, `-legalName`; `sort=nit`; `size=201`; as the reviewer | By name, both ways; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID`; `403` | | api |

### UC-CLI-014: Confirm a clean-up

**Goal:** The commercial manager stops, in one action and with one reason, the customers from before the segments that are no longer used.

**Description:** The chosen customers of the proposal (UC-CLI-013) become INACTIVO with the reason, each as by UC-CLI-008 (BR-CLI-015). All or none: one that owes, or is no longer in the proposal, refuses the whole confirmation and the refusal names each.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Dar de baja" on "Depuración de clientes", with the chosen customers and a reason, then confirms |

**Preconditions:** Permission `customer.block`.

**Postconditions (Success):** Each chosen customer INACTIVO, `stopReason` the reason, `stoppedAt` and `stoppedBy` set, `version` one higher, its `audit_event` `customer.stop` (WARNING, with `cleanup: true`); one `audit_event` `customer.cleanup` (WARNING) with the count and the reason.

**Rules:** BR-CLI-015, BR-CLI-001, BR-CLI-009, BR-APR-005

**Prototype:** V231 `ClientesAR` `depurar`. Deliberate differences: as UC-CLI-013; a reason, and a customer that owes is kept.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses customers, types the reason, clicks "Dar de baja (N)"; the confirmation names the count; confirms |
| 2 | Web | Sends `POST /api/v1/customers/cleanup` with `{ customerIds, reason }` and an `Idempotency-Key` |
| 3 | System | Locks the chosen customers `FOR UPDATE` in id order (the stop's lock, UC-CLI-008); checks each is ACTIVO, `ANTERIOR` and not the consumer final; reads their balances under the locks (`CustomerHolds`, one read) |
| 4 | System | In one transaction: each INACTIVO with the reason, its `audit_event`; then the `customer.cleanup` event |
| 5 | System | Answers `200` with `{ stopped, customers: [{ id, code, status, version }] }` |
| 6 | Web | "N clientes dados de baja"; the proposal is read again |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.block` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `customerIds` `REQUIRED`, `INVALID_FORMAT` (not an array), `TOO_SHORT` (none), `TOO_LONG` (over 500); `customerIds[n]` `INVALID_FORMAT` (not a UUID), `NOT_UNIQUE` (chosen twice), `REFERENCE_NOT_FOUND` (not a customer of the company, read under the lock of Step 3); `reason` `REQUIRED`, `TOO_SHORT` (under 5), `TOO_LONG` (over 200), `INVALID_FORMAT` (a line break or another control character) |

**E3: A customer cannot be stopped** (at Step 3) `CLI_CLEANUP_REFUSED` (BR-CLI-015, BR-CLI-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.customers` `[{ code, reason }]` by code, every chosen customer refused: `HAS_BALANCE` (it owes, whatever the session may read) or `STATUS` (not ACTIVO, no longer `ANTERIOR`, or the consumer final); nothing changes. The list's third reason, `PENDING_ROUND`, cannot happen: an ACTIVO customer has no open round (a change waiting for approval takes it out of ACTIVO, BR-CLI-004), so it is `STATUS` |
| 2 | Web | Marks them on the page; the user leaves them out and confirms again |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-003 E4: the same key answers the stored answer |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/cleanup` with `{ "customerIds": ["…"], "reason": "…" }`: synchronous. **`Idempotency-Key` required.**

**Headers Required:** `Idempotency-Key`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Error codes:** `CLI_CLEANUP_REFUSED` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-014-01 | Clean up on screen | The first demo company's seeded ACTIVO `ANTERIOR` customer kept for this test alone ("Ferretería El Clavo Ejemplo"; no other spec and no demo script uses it) | The manager chooses it, types a reason, "Dar de baja", confirms | "1 cliente dado de baja"; it leaves the proposal | Put back with "Reactivar" (UC-CLI-009) in `finally` | e2e |
| TC-CLI-014-02 | Stopped | Two ACTIVO `ANTERIOR` customers | The manager confirms both with a reason | `200`, `stopped` 2; each INACTIVO with the reason, version one higher | 2 `customer.stop` (`cleanup`), 1 `customer.cleanup` with 2; UC-CLI-009 brings one back ACTIVO | api |
| TC-CLI-014-03 | Refused by status, all or none | Chosen: one free `ANTERIOR`, one ACTIVO `INSTITUCIONAL`, one `ANTERIOR` BLOQUEADO, the consumer final | Confirm | `409 CLI_CLEANUP_REFUSED`, `params.customers` the last three `STATUS`, by code | The free one still ACTIVO; no event | api |
| TC-CLI-014-06 | Refused for a balance, all or none | Two ACTIVO `ANTERIOR` customers, one owing on a credit sale | Confirm both; void the sale; confirm again | `409`, the one that owes `HAS_BALANCE`; then `200`, `stopped` 2 | Both ACTIVO after the refusal; `integrations`' `SaleCustomerApiTest` | api |
| TC-CLI-014-04 | Body | | No ids; 501 ids; one id twice; `"x"`; a random id and another company's customer; a reason of 4, of 201 characters, of two lines; `{}` | `400` with `customerIds` `TOO_SHORT`, `TOO_LONG`, `customerIds[1]` `NOT_UNIQUE`, `customerIds[0]` `INVALID_FORMAT`, `REFERENCE_NOT_FOUND`, `reason` `TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`, both `REQUIRED` | Nothing changed | api |
| TC-CLI-014-05 | Key and permission | A confirmed clean-up | Its key again; no key; as the reviewer | The same `200`, no second event; `400`; `403` | | api |

### UC-CLI-015: Replace an institutional customer's contracts

**Goal:** The sales assistant keeps an institutional customer's contracts as the client signs them.

**Description:** The whole set of the customer's contracts is replaced (BR-CLI-016): a contract whose reference is already the customer's keeps its row and takes the new values, a new reference is added, a reference left out is deleted. In place, outside the approval round; the customer's version rises. **Revised with slice 20b** (designed 2026-12-11, BR-BIL-005): a contract also has a billing `frequency`, a `branchId` and a `projectId` (required once it has a `PUESTO` line, E6), and a contract left out that something names (a post assignment, an attendance row, a pre-invoice or a sale, asked through `partners.api.ContractReferences`) is ended (`valid_to` today, A2), never deleted; its lines are UC-CLI-023's.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Editar contratos" on an institutional customer's page, then saves |

**Preconditions:** Permission `customer.update`; the customer is `INSTITUCIONAL` and PENDIENTE_VALIDACION, PENDIENTE_APROBACION or ACTIVO.

**Postconditions (Success):** The customer's contracts are the set sent; `version` one higher, `updatedAt` and `updatedBy` set; an `audit_event` `customer.contracts` with the set before and after.

**Rules:** BR-CLI-016, BR-BIL-005, BR-CLI-013, BR-APR-005

**Prototype:** V231 `ClientesAR` `ar-contracts` (L28350, L28367, L28384-28385). Deliberate differences: the reference unique per customer; the set saved in place by its own action on the customer's page, not inside the customer's form, so a contract never sends the customer back to approval (the approved list: "Contracts are saved in place (BR-CLI-016)"); since slice 21 a sale may name a contract (UC-SAL-003 A16) and a referenced contract is ended, not deleted.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the customer's page opens "Editar contratos", adds, changes or removes rows (Contrato, Línea de negocio, Unidad / placa, Desde, Hasta; since 20b Frecuencia de facturación, Sucursal, Proyecto), saves |
| 2 | Web | Sends `PUT /api/v1/customers/{id}/contracts` with `{ contracts: [...] }` and `If-Match` the customer's version |
| 3 | System | Locks the customer `FOR UPDATE` (UC-CLI-004's lock), compares the version, checks it is `INSTITUCIONAL` and in a status that allows it, reads the business lines (since 20b also the branches and projects) of the new or changed contracts `FOR SHARE` (active); since 20b checks a contract with a `PUESTO` line names a project (E6) |
| 4 | System | In one transaction: the contracts by reference (update, insert, and for a reference left out a delete, or since 20b an end when `ContractReferences` says something names it, A2), the customer's version, the `audit_event` |
| 5 | System | Answers `200` with the customer (UC-CLI-002's shape, with its contracts) and the new `ETag` |
| 6 | Web | "Se guardaron los contratos." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.update` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `contracts` `REQUIRED` or `TOO_LONG` (over 100); `contracts[n].reference` `REQUIRED`, `TOO_LONG` (40), `INVALID_FORMAT` (a line break), `NOT_UNIQUE` (twice in the set, ignoring case); `contracts[n].unit` `REQUIRED`, `TOO_LONG` (60); `contracts[n].businessLineId` `INVALID_FORMAT`, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE` (checked only on a new contract or one that names another line: a kept contract whose line was deactivated since is not refused); `contracts[n].validFrom`, `validTo` `INVALID_FORMAT`; `contracts[n].validTo` `OUT_OF_RANGE` with `params.min` (before `validFrom`); since 20b `contracts[n].frequency` `NOT_ALLOWED_VALUE` (`QUINCENAL`, `MENSUAL` or `null`), `contracts[n].branchId` and `contracts[n].projectId` `INVALID_FORMAT`, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE` (checked as the business line: on a new contract or a changed value), `contracts[n].branchId` `REQUIRED` when a frequency is set (a batch-billed contract's sales need their branch) |

**E3: Not an institutional customer** (at Step 3) `VALIDATION_FAILED` (BR-CLI-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `contracts` `NOT_ALLOWED_VALUE` with `params.segment` the customer's: a customer of another segment has no contracts to change (one that left `INSTITUCIONAL` keeps its own, read only) |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E5: Stopped or rejected** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-016, BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`: an INACTIVO, BLOQUEADO or RECHAZADO customer's contracts do not change (reactivate it first, UC-CLI-009) |

**E6: A contract with posts names no project** (at Step 3) `CLI_CONTRACT_PROJECT_REQUIRED` (BR-BIL-005), slice 20b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.contract` (its reference): a contract with a `PUESTO` line in the set must keep its `projectId` |

#### Alternative Flows

**A1: No contract** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Removes every row and saves: `contracts` `[]` deletes them all (since 20b: ends the ones something names, A2) |

**A2: A referenced contract left out is ended** (at Step 4) (BR-CLI-016 as revised, BR-BIL-005), slice 20b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Asks `partners.api.ContractReferences` (payroll's post assignments and attendance rows, sales' pre-invoices and sales) for the contracts left out; each one named is kept with `valid_to` today (or its own earlier end) and its lines ended likewise; the others are deleted with their lines and rates. The audit event lists the deleted in its `before` and the ended in its `after` |
| 2 | System | A contract is ended when its `validTo` is today or earlier. An ended contract that something names is frozen: sent again unchanged it is kept, changed it is refused `400` `contracts[n].reference` `NOT_ALLOWED_VALUE` with `ended: true`; left out it stays as it is (built 2026-12-11) |
| 3 | Web | An ended contract stays in "Contratos" marked "Terminado" with its dates, read only, and the dialog sends it back unchanged |

#### API Endpoint

`PUT /api/v1/customers/{id}/contracts` with `{ "contracts": [ { "reference": "…", "businessLineId": "…" | null, "unit": "…", "validFrom": "YYYY-MM-DD" | null, "validTo": "YYYY-MM-DD" | null, "frequency": "QUINCENAL" | "MENSUAL" | null, "branchId": "…" | null, "projectId": "…" | null } ] }` (the last three since 20b, absent read as `null`): synchronous. **`If-Match` required:** the customer's version.

**Contract (in the answer, by reference):** `id`, `reference`, `businessLine` `{ id, code, name }` or `null`, `unit`, `validFrom`, `validTo`, `version`; since 20b `frequency`, `branch` `{ id, code, name }` or `null`, `project` `{ id, code, name }` or `null`, `ended` (true once its `validTo` is past) and `lines` (UC-CLI-023's shape, each with its rate in force today).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Error codes:** `VALIDATION_FAILED` (400), `CLI_CONTRACT_PROJECT_REQUIRED` (422, 20b), `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-015-01 | Contracts on screen | The first demo company's institutional customer with its two seeded contracts | The assistant "Editar contratos", adds one, saves | Three contracts on the page | The seeded two put back in `finally` | e2e |
| TC-CLI-015-02 | Replaced by reference | An institutional customer with contracts CT-A and CT-B | `[ct-a (changed unit), CT-C]`; then `[]` | `200`: CT-A's row kept with the new unit and text, its version 2, CT-B deleted, CT-C added; the customer's version one higher; then none | One `customer.contracts` event each, CT-B in the second's `before` only; the customer's status and round unchanged; the list carries no `contracts` | api |
| TC-CLI-015-03 | Body | | Two references differing only in case; a 41-character reference; no unit; `validTo` before `validFrom`; a date `01/05/2026` and a line `x`; an unknown and an inactive business line; `{}`; 101 contracts; then a kept contract whose line is deactivated, changed again, and a new one naming that line | `400` with each field's code | Nothing changed; the kept contract saves (`businessLine.active` false), the new one `REFERENCE_INACTIVE` | api |
| TC-CLI-015-04 | Segment, status, version, permission | A `SOCIO` customer; an institutional one, then INACTIVO; one awaiting validation | Replace the first's; the second's with `If-Match: "0"`, without it; as the reviewer; a random id; the pending one's; the stopped one's | `400` `contracts` `NOT_ALLOWED_VALUE` with `params.segment`; `412`; `428`; `403`; `404`; `200`; `409 CLI_STATUS_INVALID` | | api |
| TC-CLI-015-05 | The database keeps the contracts | As the owner | A contract for a `SOCIO` customer; a reference twice in other case; `valid_to` before `valid_from`; a reference with a leading space; as the application role, and then as the owner, a contract moved to another customer; as the owner, a change that does not raise the version by one (one that does passes); the customer moved out of `INSTITUCIONAL`, then its contract changed or deleted | Each refused | The moved customer's page still shows its contract; another company sees none (RLS) | api |

### UC-CLI-023: Replace a contract's lines

**Goal:** The sales assistant keeps a service contract's posts and rentals as the client signed them.

**Description:** Slice 20b (designed 2026-12-11, BR-BIL-005). The whole set of one contract's lines is replaced: a line sent with its `id` keeps its row and number and takes the new values, a line without one is added with the contract's next `number` (1 to n, never reused: payroll's attendance file names a post by the customer's code, the contract's reference and this number, `partners.api.CustomerContracts.linesByRef`), and a line left out is deleted or, when something names it, ended (A1). A line's kind and item never change once it exists (a different post is a new line). Rates are UC-CLI-024's: a new line has none until one is set, and is not billed until then (`BIL_CONTRACT_NOT_BILLABLE` `NO_RATE`). In place, outside the approval round, under the customer's lock and version, as UC-CLI-015.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Editar puestos y rentas" on a contract of an institutional customer's page |

**Preconditions:** Permission `customer.update`; the customer `INSTITUCIONAL` and PENDIENTE_VALIDACION, PENDIENTE_APROBACION or ACTIVO; the contract not ended.

**Postconditions (Success):** The contract's lines are the set sent (ended ones kept); the customer's `version` one higher; an `audit_event` `customer.contract_lines` with the lines before and after.

**Rules:** BR-BIL-005, BR-CLI-016, BR-APR-005

**Prototype:** V231 has one service and one rate per client (`BT_CLIENTS` L12588) and no posts on the contract (`ar-contracts` L28350); deliberate (c-126 b): posts and rentals per contract.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Adds, changes or removes rows: Tipo (Puesto, Renta), Servicio (an item), Descripción, Horario, Horas por turno, Horas contratadas al mes (a post) or Cantidad por período (a rental), Desde, Hasta; saves |
| 2 | Web | Sends `PUT /api/v1/customers/{id}/contracts/{contractId}/lines` with `{ lines: [...] }` and `If-Match` the customer's version |
| 3 | System | Validates the body (E2); locks the customer `FOR UPDATE`; compares the version (E6); checks the segment and status (E2, E3) and the contract is the customer's and not ended (E6); reads the items of new lines `FOR SHARE` through `partners.api.ContractServices`, implemented by `inventory` (E4) |
| 4 | System | Checks the fields fit each kind (E4) and that the contract names a project once it has a `PUESTO` (E5) |
| 5 | System | Asks `partners.api.ContractReferences` about the lines left out (A1); writes the lines (update, insert with the next number, delete or end), the customer's version and the audit event |
| 6 | System | Answers `200` with the contract (UC-CLI-015's shape with its `lines`) and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `customer.update` |

**E2: Invalid body or not institutional** (at Step 3) `VALIDATION_FAILED` (BR-BIL-005, BR-CLI-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `lines` `REQUIRED`, `TOO_LONG` (over 100); `lines[n].id` `INVALID_FORMAT`, `REFERENCE_NOT_FOUND` (not a line of the contract), `NOT_UNIQUE`; `lines[n].kind` `REQUIRED`, `NOT_ALLOWED_VALUE` (also a kind changed on a kept line); `lines[n].productId` `REQUIRED`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE` (changed on a kept line); `lines[n].description` `TOO_LONG` (200); `lines[n].schedule` `TOO_LONG` (60); `lines[n].shiftHours` `OUT_OF_RANGE` (1 to 24 000); `lines[n].monthlyHours` `OUT_OF_RANGE` (1 to 744 000); `lines[n].quantity` `OUT_OF_RANGE` (1 to 1 000 000 000); `lines[n].validFrom`, `validTo` `INVALID_FORMAT`, `validTo` `OUT_OF_RANGE` (before `validFrom`, or outside the contract's dates); `lines` `NOT_ALLOWED_VALUE` with `params.segment` for a customer no longer `INSTITUCIONAL` |

**E3: Stopped or rejected** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-016, BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, as UC-CLI-015 E5 |

**E4: A line does not fit its kind** (at Step 4) `CLI_CONTRACT_LINE_KIND_INVALID` (BR-BIL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.line` (1-based in the body) and `params.reason`: `FIELDS` (a `PUESTO` without schedule, shift or monthly hours, or with a quantity; a `RENTA` without quantity, or with hours) or `NOT_SERVICE` (a new line's item not an active `SERVICIO`) |

**E5: Posts with no project** (at Step 4) `CLI_CONTRACT_PROJECT_REQUIRED` (BR-BIL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.contract`: set the contract's project first (UC-CLI-015) |

**E6: Version, contract, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` for a customer of another company or a contract that is not the customer's; an ended contract `400` `contractId` `REFERENCE_INACTIVE` |

#### Alternative Flows

**A1: A referenced line left out is ended** (at Step 5) (BR-BIL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line that a post assignment, an attendance row, a pre-invoice or a sale names is kept with `valid_to` today (or its own earlier end) and its rates; one named by nothing is deleted with its rates; its number is never given again |

**A2: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The contract's card in "Contratos" lists "Puestos" (No., Servicio, Horario, Horas al mes, Tarifa vigente) and "Rentas" (No., Servicio, Cantidad, Tarifa vigente); an ended line marked "Terminado"; "Nueva tarifa" on a line for who holds `sale_price.update` (UC-CLI-024) |

#### API Endpoint

`PUT /api/v1/customers/{id}/contracts/{contractId}/lines` with `{ "lines": [ { "id": "…" | null, "kind": "PUESTO", "productId": "…", "description": "Garita principal", "schedule": "24x24", "shiftHours": 24000, "monthlyHours": 360000, "quantity": null, "validFrom": "2026-11-01", "validTo": null } ] }`: synchronous. **`If-Match` required:** the customer's version.

**Line (in the answer):** `id`, `number`, `kind`, `product` `{ id, code, name }`, `description`, `schedule`, `shiftHours`, `monthlyHours`, `quantity`, `validFrom`, `validTo`, `ended`, `rate` (the rate in force today `{ validFrom, rate }` or `null`), `version`.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Error codes:** `VALIDATION_FAILED` (400), `CLI_STATUS_INVALID` (409), `CLI_CONTRACT_LINE_KIND_INVALID` (422), `CLI_CONTRACT_PROJECT_REQUIRED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-023-01 | Posts and a rental on screen | The demo institutional customer's contract with a project | The assistant adds a post and a rental, saves | The two lines on the contract's card | Numbers 1 and 2; "Tarifa vigente" empty | e2e |
| TC-CLI-023-02 | Replaced by id, numbers kept (BR-BIL-005) | A contract with lines 1, 2 and 3, none referenced | Line 1 changed, line 2 left out, a new line | `200` | Line 1 its row and number; line 2 deleted; the new line number 4; the customer's version one higher; one `customer.contract_lines` event | api |
| TC-CLI-023-03 | A referenced line is ended (A1) | Line 1 named by a post assignment (payroll), line 2 by a sale | Both left out | `200` | Both kept, `validTo` today, `ended`; their rates kept; the event lists them ended | api |
| TC-CLI-023-04 | Kinds and project (E4, E5) | A contract without a project; a `RENTA` item that is a good | A post without monthly hours; a rental with hours; a good as item; a post on the contract without a project | `422` `FIELDS`, `FIELDS`, `NOT_SERVICE`; `422 CLI_CONTRACT_PROJECT_REQUIRED` | Nothing changed | api |
| TC-CLI-023-05 | Body, kept lines, status, version, tenancy | A kept line of kind `PUESTO`; a stopped customer; another customer's contract | Its kind changed to `RENTA`; its item changed; 101 lines; the stopped customer's; `If-Match: "0"`; another customer's contract; company B's | `400` `NOT_ALLOWED_VALUE` twice; `400`; `409 CLI_STATUS_INVALID`; `412`; `404`; `404` | | api |
| TC-CLI-023-06 | The database keeps the lines | As the owner role | A line for a contract of a `SOCIO` customer; a number reused after a delete; a kind changed; a `PUESTO` with a quantity; a referenced line deleted | Each refused | | api |
| TC-CLI-023-07 | UC-CLI-015 as revised (E6, A2) | A contract named by a pre-invoice; another named by nothing; a contract with a post | Set frequency, branch and project; the post's contract without a project; leave out the first two | `200`; `422 CLI_CONTRACT_PROJECT_REQUIRED` with its reference; `200`: the first ended (`validTo` today), the second deleted | The audit event lists the ended and the deleted | api |

### UC-CLI-024: Set a contract line's rate from a date

**Goal:** Someone who may set prices gives a post or a rental its rate from a date.

**Description:** Slice 20b (designed 2026-12-11, BR-BIL-006). A rate is dated, includes IVA (per hour for a post, per unit for a rental) and is added, never edited: the rate in force on a date is the latest starting on or before it. A new rate starts after the end of the line's last billed period (an emitted pre-invoice or a sale naming the line, asked through `partners.api.ContractReferences`); a reviewed pre-invoice not yet emitted is then refused at emission (`BIL_RATE_CHANGED`, UC-BIL-010) until rebuilt. Needs `sale_price.update` besides `customer.update` (c-64 a), checked by the service.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant holding `sale_price.update` (in the demo profiles: `ADMIN`; `FIN_GER` holds `sale_price.update` without `customer.update`) |
| Trigger | "Nueva tarifa" on a contract line |

**Preconditions:** Permissions `customer.update` and `sale_price.update`; the customer `INSTITUCIONAL` and not stopped or rejected; the line not ended.

**Postconditions (Success):** One `customer_contract_rate`; the customer's version unchanged (a rate is append-only); an `audit_event` `customer.contract_rate` with the line, the date and the rate before and after.

**Rules:** BR-BIL-006, BR-APR-005

**Prototype:** V231 `BT_CLIENTS` L12588 (one rate per client, edited in place).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the rate and the date it starts; saves |
| 2 | Web | Sends `POST /api/v1/customers/{id}/contracts/{contractId}/lines/{lineId}/rates` with `{ validFrom, rate }` |
| 3 | System | Checks `sale_price.update` besides `customer.update` (E1); validates the body (E2); locks the customer `FOR UPDATE`; checks the line is the contract's and the contract the customer's (E5), the status (E3) |
| 4 | System | Asks `ContractReferences` for the end of the line's last billed period (E4); inserts the rate; writes the audit event |
| 5 | System | Answers `201` with the line (UC-CLI-023's shape) and `rates` (every rate, newest first) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005, BR-BIL-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `customer.update`: `403` with `params.permission` = `customer.update`; with it but without `sale_price.update`: `403` with `sale_price.update` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `validFrom` `REQUIRED`, `INVALID_FORMAT`, `OUT_OF_RANGE` (before the line's `validFrom` or after its `validTo`), `NOT_UNIQUE` (the line has a rate from that date); `rate` `REQUIRED`, `OUT_OF_RANGE` (1 to 100 000 000); an unknown field `UNKNOWN_FIELD`; the line ended `lineId` `REFERENCE_INACTIVE` |

**E3: Stopped, rejected or not institutional** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, as UC-CLI-015 E5; a customer no longer `INSTITUCIONAL` `400` `lineId` `NOT_ALLOWED_VALUE` with `params.segment` |

**E4: Before the billed periods** (at Step 4) `CLI_RATE_BEFORE_BILLED` (BR-BIL-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.billedThrough`, the end of the line's last billed period |

**E5: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: the customer of another company, a contract not the customer's, a line not the contract's |

#### Alternative Flows

**A1: A rate in the future** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `validFrom` after today is accepted; the line shows it under "Próximas tarifas" and the rate in force stays the current one until then |

#### API Endpoint

`POST /api/v1/customers/{id}/contracts/{contractId}/lines/{lineId}/rates` with `{ "validFrom": "2026-12-16", "rate": 11500 }`: synchronous. `@RequiresPermission("customer.update")` and `sale_price.update` checked by the service. No `If-Match` (append-only; the same date twice is `NOT_UNIQUE`).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `CLI_STATUS_INVALID` (409), `CLI_RATE_BEFORE_BILLED` (422), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-024-01 | Rates by date | A post with no rate | Q105.00 from the 1st; Q115.00 from the 16th; Q120.00 from next month | `201` each | In force on the 10th 10500, on the 20th 11500; the third under "Próximas"; three `customer.contract_rate` events | api |
| TC-CLI-024-02 | Before the billed periods (E4) | The line billed through the 15th by an emitted pre-invoice; a sale naming it dated the 20th | From the 15th; from the 20th; from the 21st | `422 CLI_RATE_BEFORE_BILLED` `billedThrough` the 15th; then the 20th; `201` | | api |
| TC-CLI-024-03 | Permissions (E1) | | As `VENTAS_AUX` (no `sale_price.update`); as `FIN_GER` (no `customer.update`); as `ADMIN` | `403` `sale_price.update`; `403` `customer.update`; `201` | | api |
| TC-CLI-024-04 | Body, status, tenancy | A rate from the 1st; a stopped customer; an ended line | The 1st again; rate 0; the stopped customer's; the ended line's; company B's line | `400` `NOT_UNIQUE`; `400`; `409`; `400` `REFERENCE_INACTIVE`; `404` | The database refuses an update or delete of a rate as the application role | api |
| TC-CLI-024-05 | On screen | TC-CLI-023-01's post, as the admin | "Nueva tarifa" from today | "Tarifa vigente" shows it | | e2e |

### UC-CLI-025: List service contracts

**Goal:** A reader sees every institutional customer's contracts with their posts, rentals and rates in force on a date.

**Description:** Slice 20b (designed 2026-12-11). The contracts of all customers in one list, each with its lines and the rate in force on `date` (BR-BIL-006), for the people who plan guards and billing (payroll's post assignment picks a post from it). Read-only, one statement for the contracts of a page and one for their lines and rates.

| Field | Value |
|---|---|
| Primary Actor | Reader (`customer.read`) |
| Trigger | "Contratos de servicio" in the sales group of the rail, or a post picker |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-005, BR-BIL-006, BR-CLI-016, BR-APR-005

**Prototype:** none: V231 shows contracts only on a customer's page (`contratos(c)` L28269).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-contracts?date=&q=&customerId=&frequency=&inForce=` |
| 2 | System | Validates the parameters (E2); reads the page of contracts and their lines with the rate in force on `date` |
| 3 | System | Answers `200` with `items` (UC-CLI-015's contract shape with `customer` `{ id, code, legalName, status }` and `lines`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `customer.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed date or id, `q` over 50 characters, an unknown frequency, `inForce` not `true`/`false`: `400` with `params.param`; an unknown sort; `size` above 200 |

#### Alternative Flows

**A1: Defaults** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` today in Guatemala; `inForce` `true` (the contracts and lines in force on `date`); `q` searches the reference, the unit and the customer's code and name, accents ignored |

#### API Endpoint

`GET /api/v1/customer-contracts`: synchronous. **Offset pagination** (`size` up to 200). Filters: `date`, `q`, `customerId`, `frequency`, `inForce`. Sortable: `reference`, `customer`; default the customer's legal name, then the reference and the id. A company has tens to hundreds of contracts (200 in the volume plan), sorted through `(tenant_id, customer_id, reference)`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-025-01 | Rates on a date and the ended | Two customers' contracts, one ended last month; a line with rates from the 1st and the 16th | No parameter on the 20th; `date` the 10th; `inForce=false` | `200` each | The ended contract only with `inForce=false`; the rate 11500, then 10500; the default order with its tie | api |
| TC-CLI-025-02 | Parameters, permission, tenancy | Company B's contracts | `frequency=SEMANAL`; `sort=rate`; without `customer.read`; as company A | `400`; `400`; `403`; none of B's | | api |

## Implementation Status

Designed 2026-11-24 (roadmap increment 7a; the use case list approved by the user as is on 2026-11-24). Backend built 2026-11-24, with the user's decisions after the design: `VENTAS_AUX` holds `account.read` and `dimension.read`; the consumer final's exception to the state-change guard is accepted (ADR-0017, amendment 4); BR-NUM-002 and BR-APR-005 name `CLI` and the sales profiles.

- `approval`: the migration `apr_customer_subject` (`V20261124120000`, ADR-0017 amendment 4) and `SubjectType.CUSTOMER`. `numbering`: the series type `CLI` in `SERIES_TYPES` (no migration: `number_sequence.type` already admits it).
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
| UC-CLI-001 | Implemented (backend and web, 2026-11-24); 7b-1 A3 (`receivablesBalance`, `receivablesTotal`): backend built 2026-11-25 (TC-SAL-003-21), web built 2026-11-25 (the tile "Cartera abierta", the column "Saldo", "Disponible" and "Facturar" on an ACTIVO row; TC-SAL-003-23) |
| UC-CLI-002 | Implemented (backend and web, 2026-11-24); 7b-1 A3 (`receivablesBalance`): backend built 2026-11-25 (TC-SAL-003-21), web built 2026-11-25 (the section "Ventas y cuentas por cobrar" and "Facturar"; TC-SAL-003-23); 7b-2 A3 (the customer's receipts, "Registrar cobro", "Antigüedad") designed 2026-11-25 (TC-SAL-009-01): its backend is UC-SAL-007's, built 2026-11-25; web built 2026-11-25 (the latest 10 receipts, "Ver todos los cobros", "Registrar cobro", "Antigüedad" and "Pagada" on the latest sales); 10a-2 (backend and web 2026-11-27): a returned cheque's receipt listed "Devuelto" and the balance back by its amount, tested under UC-SAL-011 (TC-SAL-011-10) |
| UC-CLI-003 | Implemented (backend and web, 2026-11-24); slice 12d (2026-12-07): `associate` backend (stage 3) and web (stage 4: "Asociado" in the dialog's "Crédito" section, never for the consumer final) |
| UC-CLI-004 | Implemented (backend and web, 2026-11-24); slice 12d (2026-12-07): `associate` a sensitive field, backend (stage 3) and web (stage 4: its change warns that approval restarts; "Asociado: Sí/No" on the customer's page) |
| UC-CLI-005 | Implemented (backend and web, 2026-11-24) |
| UC-CLI-006 | Implemented (backend and web, 2026-11-24) |
| UC-CLI-007 | Implemented (backend and web, 2026-11-24) |
| UC-CLI-008 | Implemented (backend and web, 2026-11-24); E5 (open receivables, `CLI_HAS_BALANCE`) live since 2026-11-25: `sales` implements `partners.api.CustomerHolds` from C-005 (TC-SAL-003-22); the balance lowered by receipts designed with increment 7b-2 (2026-11-25, TC-SAL-009-20), backend built 2026-11-25 |
| UC-CLI-009 | Implemented (backend and web, 2026-11-24) |
| UC-CLI-010 | Implemented (backend and web, 2026-12-08, T-AR stage 3) |
| UC-CLI-011 | Implemented (backend and web, 2026-12-08, T-AR stage 3) |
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

Slice 20f (designed 2026-12-11 with the payroll text, BR-PRL-034) changes UC-CLI-001 and UC-CLI-002 (A3: the balance less live payroll deductions), with their test case under UC-SAL-047 (TC-SAL-047-03); their status above is unchanged until it is built.

Increment 7b-1 (designed 2026-11-24 with UC-SAL, built 2026-11-25, backend and web) changes three of these, each marked "7b-1" in its text, with their test cases under UC-SAL-003: UC-CLI-001 (A3, `receivablesBalance` and `receivablesTotal`, "Saldo", "Cartera abierta", "Facturar"), UC-CLI-002 (A3, the section "Ventas y cuentas por cobrar" and "Facturar") and UC-CLI-008 (E5 live, `sales` implementing `CustomerHolds`). `partners` gains `partners.api.Customers` and `partners.api.CustomerAccounts` (`UseCase-SAL.md`, "Entities").

Increment 7b-2 (designed 2026-11-25 with UC-SAL-006..010, backend built 2026-11-25) changes two of these, each marked "7b-2" in its text, with their test cases under UC-SAL-009: UC-CLI-002 (A3: the customer's receipts, "Registrar cobro", "Antigüedad") and UC-CLI-008 (E5: the balance lowered by receipts). `partners` gains nothing: the receipt locks the customer through `Customers.lock`, which exists.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-CLI-005..007, UC-CLI-012, UC-CLI-017, UC-CLI-018 |
| `AUTH_FORBIDDEN` | 403 | UC-CLI-001..018, UC-CLI-023..025 (UC-CLI-024 also with `sale_price.update`) |
| `AUTH_UNAUTHENTICATED` | 401 | UC-CLI-001..018, UC-CLI-023..025 |
| `CLI_CLEANUP_REFUSED` | 409 | UC-CLI-014 |
| `CLI_CONTRACT_LINE_KIND_INVALID` | 422 | UC-CLI-023 (20b) |
| `CLI_CONTRACT_PROJECT_REQUIRED` | 422 | UC-CLI-015 (20b), UC-CLI-023 |
| `CLI_RATE_BEFORE_BILLED` | 422 | UC-CLI-024 (20b) |
| `CLI_FINAL_CONSUMER_FIXED` | 409 | UC-CLI-004, UC-CLI-008 |
| `CLI_HAS_BALANCE` | 409 | UC-CLI-008 |
| `CLI_NOT_QUALIFIED` | 422 | UC-CLI-005, UC-CLI-006, UC-CLI-012, UC-CLI-017 |
| `CLI_STATUS_INVALID` | 409 | UC-CLI-004..009, UC-CLI-012, UC-CLI-015, UC-CLI-017, UC-CLI-018, UC-CLI-023, UC-CLI-024 |
| `CSRF_TOKEN_INVALID` | 403 | UC-CLI-003..009, UC-CLI-010, UC-CLI-012, UC-CLI-014, UC-CLI-015, UC-CLI-017, UC-CLI-018, UC-CLI-023, UC-CLI-024 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-CLI-003, UC-CLI-010, UC-CLI-014 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-CLI-003, UC-CLI-010, UC-CLI-014 |
| `PAGE_SIZE_INVALID` | 400 | UC-CLI-001, UC-CLI-011, UC-CLI-013, UC-CLI-025 |
| `QUERY_PARAM_INVALID` | 400 | UC-CLI-001, UC-CLI-011, UC-CLI-013, UC-CLI-025 |
| `RESOURCE_NOT_FOUND` | 404 | UC-CLI-002..009, UC-CLI-012, UC-CLI-015..018, UC-CLI-023, UC-CLI-024 |
| `SERVICE_UNAVAILABLE` | 503 | UC-CLI-003, UC-CLI-010 |
| `SORT_FIELD_INVALID` | 400 | UC-CLI-001, UC-CLI-011, UC-CLI-013, UC-CLI-025 |
| `VALIDATION_FAILED` | 400 | UC-CLI-003, UC-CLI-004, UC-CLI-007, UC-CLI-008, UC-CLI-010, UC-CLI-014, UC-CLI-015, UC-CLI-018, UC-CLI-023, UC-CLI-024 |
| `VERSION_CONFLICT` | 412 | UC-CLI-004..009, UC-CLI-012, UC-CLI-015, UC-CLI-017, UC-CLI-018, UC-CLI-023 |
| `VERSION_REQUIRED` | 428 | UC-CLI-004..009, UC-CLI-012, UC-CLI-015, UC-CLI-017, UC-CLI-018, UC-CLI-023 |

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

Audit actions written by this module: `customer.create`, `customer.update`, `customer.validate`, `customer.approve`, `customer.reactivate` (INFO), `customer.reject`, `customer.stop` (WARNING), entity type `customer`; since T-AR stage 3 `customer_batch.create`, `customer_batch.validate`, `customer_batch.approve` and `customer_batch.reject`, entity type `customer_batch` (each member's own event carries `batchId`); since T-AR stage 4 `customer.contracts` (INFO, the set before and after) and `customer.cleanup` (WARNING, the count, the reason and the codes; each customer's own `customer.stop` carries `cleanup: true`), entity type `customer`; since slice 20b (designed) `customer.contract_lines` (INFO, a contract's lines before and after, the ended and the deleted) and `customer.contract_rate` (INFO, the line, the date, the rate before and after), entity type `customer`, and `customer.contracts` also lists the contracts ended.
