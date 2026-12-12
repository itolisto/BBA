# UseCase-SUP

## Module Overview

The suppliers of a company and their approval: a supplier is requested by one person, validated by a second and approved by a third before purchases, invoices and imports may use it (BR-SUP-003, BR-APR-002). A change to its NIT, bank details, payment method, credit terms, tax regimes and withholding, or its payables or IVA credit account sends it through approval again (BR-SUP-001). Backend module `partners`, package `partners.sup`; the rounds and steps of an approval are kept by the module `approval` (ADR-0017). Web area `partners` ("Socios de negocio").

Written 2026-11-21 (roadmap increment 4, approved by the user: "go with recommendation", with the answers c-01, c-04 and c-05 of 2026-11-20).

Not written yet, with where each belongs:

- The supplier's ISR withholdings on its page: UC-PAY (a later increment). Its payments and "Registrar pago" are UC-SUP-002's section "Pagos", revised with increment 6c-2 (built 2026-11-23; the payments are UC-PAY-006..011). The supplier's payables balance on the list ("Saldo CxP", a column and a tile) and on its page (with "Utilizado" against the credit limit and its invoices, through UC-PAY-001) are UC-SUP-001 and UC-SUP-002, built with increment 6c-1 (revised 2026-11-23, the user's "all of it now"); the refusal to stop a supplier with open payables (BR-SUP-002) is UC-SUP-008 E5, built with increment 6c-1.
- Approval plans a company configures (its own amount tiers and options): not designed (ADR-0017); the plans in force are shown read only since slice 23a (UC-APR-001).

**Slice T-SUP** (designed 2026-12-08, the user's approved list after prototype V231's `#bp137` and `#te141`, with the answers of round 2): a supplier's origin, `LOCAL` or `EXTERIOR`, its country and an EXTERIOR supplier's foreign tax id instead of a NIT (BR-SUP-022, BR-SUP-007), the system role `SUPPLIERS_FOREIGN` for an EXTERIOR supplier's payables (BR-SUP-010, BR-COA-007), the defaults of BR-SUP-008 as revised, the refusal to stop a supplier with open orders (UC-SUP-008 E6), a supplier's documents (UC-SUP-020..023, BR-SUP-020), the tab "DTE SAT recibidos" composed by the web from UC-INT-008 (`partners` cannot read `integrations`), and the authorised third parties (UC-SUP-024..031, BR-SUP-021). **A real case of an authorised third party is still to be confirmed with the client** (N-8); without one, UC-SUP-024..031 are dropped with slice 14b's payment side. An EXTERIOR supplier's invoices are refused until slice 16 (UC-PAY-003 E21).

**Slice 14b stage 4** (2026-12-11, the 14-rest list's build stage 4, gap G-15, taken under the user's standing decision of 2026-12-11): the employee record EMP, UC-SUP-010..015 (BR-SUP-023), package `partners.emp`: the company's employees as payees, their bank details verified by another person than whoever last set them, and `partners.api.Employees` for payroll (slice 20) and a payment to an employee (14c-2). A manual entry may name an employee since the same stage (UC-JRN-001, BR-JRN-017 as revised).

## Entities

| Table | Scope | Holds |
|---|---|---|
| `employee` | tenant, RLS (owner `partners`, package `partners.emp`), slice 14b stage 4 | `code` (`EMP-YYYY-NNNNNN`, unique), `name` (1 to 200), `cui` (13 digits, unique), `nit` (optional, normalised), `status` (`ACTIVO`, `INACTIVO`) with `status_reason`, `status_changed_at`, `status_changed_by`; `bank_code` (null until 14b-5), `bank_name`, `bank_account_type` (`MONETARIA`, `AHORRO`), `bank_account_number` (all three or none) with `bank_details_set_by` and `_at`; `bank_verified`, `bank_verified_by`, `bank_verified_at`; `user_id` (optional, unique, a composite foreign key to `app_user`); standard columns. Guarded for every role (`employee_guard`: the traces stamped from the writer, a change of the details clears their verification, no verification by their setter, a status change with a reason of its own), never deleted (`V20261211120000__sup_employee`; BR-SUP-023) |
| `supplier` | tenant, RLS (owner `partners`) | `code` (`PRV-YYYY-NNNNNN`, unique), `status`, `current_round_id` (the open or last round, a composite foreign key to `approval_round`), `legal_name`, `trade_name`, `nit` (normalised: digits and `K`, without leading zeros, unique), `description`, `products`, `contact_name`, `email`, `phone`, `address`, the qualification marks `legal_docs_reviewed`, `due_diligence_done`, `conflict_of_interest_reviewed`, `fiscal_verified`, `bank_verified`; `isr_regime`, `vat_regime`, `isr_withholding_mode`, `isr_paid_directly`; `usual_purchase_type`, `suggested_cost_center_id`; the accounts `debit_account_id`, `vat_credit_account_id`, `payables_account_id`, `isr_withheld_account_id`, `payment_account_id` (each nullable, composite foreign keys to `account`); `credit_limit` (cents), `credit_days`, `currency`, `payment_method`, `bank_name`, `bank_account_type`, `bank_account_number`, `beneficiary`; `stop_reason`, `stopped_at`, `stopped_by` (why and when it became INACTIVO or BLOQUEADO); since slice T-SUP `origin` (`LOCAL`, `EXTERIOR`, fixed at creation), `country` (ISO 3166 alpha-2), `foreign_tax_id` (an EXTERIOR supplier's, instead of `nit`, which is then `null`); standard columns |
| `approval_round` | tenant, RLS (owner `approval`) | `subject_type` (`SUPPLIER`; `THIRD_PARTY` since slice T-SUP), `subject_id`, `number` (1, 2, … per subject), `status` (`OPEN`, `APPROVED`, `REJECTED`, `SUPERSEDED`), `opened_at`, `closed_at`; one open round per subject |
| `approval_step` | tenant, RLS (owner `approval`) | `round_id`, `kind` (`SUBMIT`, `EDIT`, `VALIDATE`, `APPROVE`, `REJECT`), `actor_id` (a user id), `occurred_at`, `reason` (a rejection's); append-only |
| `supplier_document` | tenant, RLS (owner `partners`), slice T-SUP | `supplier_id`, `file_id` (a `stored_file` of the purpose `supplier-document`; `null` once removed, so the nightly clean-up can delete the released file), `name` (1 to 100), `content_type`, `size`; `removed_at`, `removed_by`, `removed_reason` (1 to 500; all three set at once, never cleared); standard columns. Live while `removed_at` is `null` |
| `authorised_third_party` | tenant, RLS (owner `partners`), slice T-SUP | `number` (`TE-YYYY-NNNNNN`, unique), `status` (`PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`), `current_round_id` (a composite foreign key to `approval_round`), `supplier_id` (the responsible supplier; slice 14b adds an employee), `name` (1 to 200), `dpi` (13 digits), `phone`, `email`, `proof_file_id` (a `stored_file` of the purpose `third-party-proof`), `reject_reason`, `deactivate_reason`, `deactivated_at`, `deactivated_by`; standard columns |

A trigger on `supplier` keeps the transitions of BR-SUP-003 (ACTIVO only from PENDIENTE_APROBACION with its round `APPROVED`, or from INACTIVO) and keeps `code` and `nit` well formed; a trigger on `approval_step` keeps the order of the steps and BR-APR-002, and closes the round (ADR-0017). The supplier's code comes from `numbering` (`NumberSequences.next("PRV", year)`, BR-NUM-002), gap-free. Indexes: `(tenant_id, code)` unique serves the default sort; `(tenant_id, nit)` unique refuses a second supplier with the NIT; `(tenant_id, status, code)` serves the status filter and its counts; the foreign keys to accounts and the cost centre have partial indexes. A company has hundreds of suppliers at most; the search reads them through the tenant's index. EXPLAIN evidence: the migration `sup_supplier`.

Since slice T-SUP: `supplier_guard` also freezes `origin`; the checks `supplier_origin_value_ck` (`LOCAL` or `EXTERIOR`), `supplier_origin_ck` (a LOCAL supplier has a NIT, the country `GT` and no foreign tax id; an EXTERIOR one a foreign tax id, no NIT and a country other than `GT`), `supplier_country_ck` (two capital letters), `supplier_foreign_tax_id_ck` (1 to 30 capital letters and digits) and `supplier_vat_regime_origin_ck` (`NO_APLICA` only for EXTERIOR); the unique `supplier_foreign_tax_id_uq (tenant_id, country, foreign_tax_id)` refuses a second supplier of a country with the identifier (NULLs never collide, so LOCAL suppliers are outside it, as EXTERIOR ones are outside `(tenant_id, nit)`). The column default of `credit_days` stays 30, for the owner role's seeds and fixtures only: the application always sends the field, 0 when the request has none (BR-SUP-008 as revised). A trigger on `supplier_document` refuses a delete and any change but its removal (once, with the reason, the file cleared), and a deferred check proves the file it names is the supplier's attached `supplier-document` of the same type and size; `supplier_document_supplier_idx (tenant_id, supplier_id, created_at, id)` serves the list and the count of 30 under the supplier's lock (one supplier's rows: at most 30 live and the removed ones; a partial index for the live ones alone was not worth its upkeep, stage 3), and the unique `supplier_document_file_idx (tenant_id, file_id) WHERE file_id IS NOT NULL` the foreign key to `stored_file` (a file is one document's) (`V20261209000500__sup_supplier_document`). A trigger on `authorised_third_party` (`authorised_third_party_guard`) ties its status to its `THIRD_PARTY` round as `supplier_guard` does (ACTIVO only with the round `APPROVED`, RECHAZADO only with it `REJECTED`, INACTIVO only from ACTIVO), keeps its data unchanged after the insert, lets the proof change only while pending and never leaves a terminal status; `authorised_third_party_dpi_uq (tenant_id, dpi) WHERE status <> 'RECHAZADO'` keeps the DPI unique among the parties not rejected; `(tenant_id, number)` unique serves the default sort and `(tenant_id, supplier_id)` the supplier filter. The party's number comes from `NumberSequences.next("TE", year)` (BR-NUM-002).

Read by other modules, later, through `partners.api` (purchases, invoices and imports read an ACTIVO supplier's terms, accounts and regimes).

## Actors

| Actor | Description |
|---|---|
| Purchasing assistant | Requests and edits suppliers (`supplier.create`, `supplier.update`); profile `COMPRAS_AUX` |
| Purchasing reviewer | Validates or rejects a request (`supplier.review`); profile `COMPRAS_REV` |
| Logistics manager | Gives final approval or rejects, deactivates, blocks and reactivates (`supplier.approve`, `supplier.block`); profile `LOG_GER` |
| Accountant | Registers and changes employees (`employee.create`, `employee.update`), slice 14b stage 4; profile `CONTADOR` |
| Finance manager | Verifies employees' bank details and deactivates or reactivates employees (`employee.verify`, `employee.block`), slice 14b stage 4; profile `FIN_GER` |
| Reader | Sees employees (`employee.read`): `TESORERIA`, `CONTADOR`, `FIN_GER`, `AUDITOR`, slice 14b stage 4. Sees suppliers (`supplier.read`): the profiles above and `CONTADOR`, `TESORERIA`, `AUDITOR`; the tab "DTE SAT recibidos" also needs `dte_import.read` (`CONTADOR`, `AUDITOR` and, since slice T-SUP, `TESORERIA`; and `ADMIN`) |

The administrator holds every permission and is bound by segregation of duties like anyone (BR-APR-002).

## Prototype parity

From the prototype inventory of 2026-11-20 and 2026-11-21 (`prototype-scout`: directory `VISTAS.proveedores` L7648, form `bba37SupplierForm` L7629 with `saveSupplier` L7616-7628, detail `bba19SupplierDetail` L6387 over `detail` L5916, configuration `bba21Config` L6519, toggle `bba19ToggleSupplier` L6388 over L5919-5930, approval `bba21Validate` L6828, `bba21Approve` L6829, `reject27` L6830-6832, tray `VISTAS.aprobacionProveedores` L6834). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

| Prototype (element and line) | Here | Status |
|---|---|---|
| Directory title "Directorio de proveedores", crumb "Socios de Negocio > Proveedores" (L7648) | UC-SUP-001 | deliberate: the design system's page header, title "Proveedores" |
| Header buttons "Configuración de proveedores", "Facturas de proveedor", "Aprobaciones"; toolbar "+ Alta proveedor" (L7648) | UC-SUP-001, UC-SUP-003 | deliberate: "Aprobaciones" opens the approval tray, "Nuevo proveedor" the request; "Facturas de proveedor" not on this header: the menu "Compras" opens UC-PAY-001, and each supplier's page lists its own invoices (UC-SUP-002); "Configuración" not ported (row below) |
| KPI cards "Proveedores" with "N activos", "Saldo CxP", "Pendientes de revisión" (PENDIENTE_VALIDACION only), "Bloqueados / inactivos" (L7648) | UC-SUP-001 (`total` by status, `payablesTotal`) | deliberate: tiles total, active, awaiting review, awaiting approval (the prototype counts neither in one tile), stopped; "Saldo CxP" same (the company's stored payables, C-004), shown only to who may read the supplier invoices (`supplier_invoice.read`), and not a filter (it presses nothing) |
| Columns Código, Proveedor (razón social and comercial), NIT, Productos / servicios, Saldo CxP, Estado, and a last column with no header holding "Editar" (L7648); hero "SOCIOS DE NEGOCIO · PROVEEDORES" and the note that the fiscal, accounting, bank and credit settings are on a separate screen; KPI captions "Obligaciones abiertas", "Flujo de autorización", "Con historia preservada" | UC-SUP-001 | same columns; "Saldo CxP" (`payablesBalance`) only for who may read the supplier invoices; deliberate: "Saldo CxP" is not sortable (the balance is `purchasing`'s, not a column of `partners`' table, so the list cannot order by it in its query; the payables report, UC-PAY-005, sorts by balance); the row opens the supplier's page, where "Editar" is; the settings are on that page, not a separate screen; no captions under the tiles |
| Search "Buscar proveedor" over code, names, NIT and products, in the browser (L7647-7648) | UC-SUP-001 (`q`) | same fields; deliberate: on the server, accents ignored; a status filter added (the tray uses it) |
| No sort; empty "Sin proveedores." (L7648) | UC-SUP-001 | deliberate: code order by default, sortable by name; the design system's empty states |
| Modal "Alta de proveedor · Solicitud Controlada" / "Editar proveedor · Solicitud Controlada", top bar "Socio de Negocio · Proveedor" with the code and name when editing and a "Control de Proveedores" badge, note "guardar no activa al proveedor", tabs General, Fiscal, Contabilidad, Crédito y pagos, buttons "Cancelar" and "Enviar a validación" (new) or "Guardar y reenviar" (edit) (L7629, L7631-7640, L7612) | UC-SUP-003, UC-SUP-004 | same groups and note; deliberate: titles "Nuevo proveedor" and "Editar {nombre}", no top bar; the four groups are sections of one dialog, not tabs; buttons "Cancelar", "Enviar a revisión" (new) and "Guardar" (edit, which warns when the change restarts approval, since an edit no longer always resubmits) |
| General: razón social*, nombre comercial, NIT*, descripción, productos, contacto, correo, teléfono, dirección; "Documentación legal revisada", "Due diligence completada", "Conflicto de interés revisado" (L7629) | UC-SUP-003 | same fields; deliberate: the three marks are on the Fiscal tab with the other verifications |
| NIT required and unique by a key without punctuation, "Ya existe un proveedor con ese NIT."; no format check (L7618-7620) | UC-SUP-003 E2, BR-SUP-007 | same; the duplicate shown under the field as "Ya existe otro proveedor con ese NIT." (the web's translation of `NOT_UNIQUE` on `nit`; "otro" because an edit can hit it too); deliberate: the NIT is stored normalised (digits and `K`, without leading zeros since 2026-11-24) and must look like one (digits, the last may be `K`); the check digit waits for its algorithm (`docs/domain/guatemala.md`) |
| Fiscal: régimen ISR (6, default UTILIDADES), régimen IVA (3, default GENERAL_12), retención ISR (NO_APLICA, AUTO, MANUAL), "Pago directo de ISR", "RTU / perfil fiscal verificado" (L7629) | UC-SUP-003, BR-SUP-008 | same values and defaults |
| Contabilidad: tipo de compra habitual (INVENTARIO, ACTIVO, GASTO), centro de costo sugerido, five accounts prefilled from `CTA` and '2106' for the ISR withheld (L7629, L7611) | UC-SUP-003, BR-SUP-006 | same fields; deliberate: the accounts are empty by default and an empty one means the company's system account of the role at posting (UC-COA-006); the screen shows which account that is; '2106' is not ported (a-01); the payables account must be its role's or stand beside it, and the IVA credit account is only its role's (BR-SUP-010, security review of 6c-1, narrowed 2026-11-24), so the dialog shows "Cuenta del sistema: …" for it instead of a picker |
| Account pickers list every account that is not a grouping one (`imputable!==false`), "code · name", whatever its status (`acctOptions` L7607) | UC-SUP-003 | deliberate: active posting accounts only (BR-SUP-006, REFERENCE_INACTIVE) |
| Crédito y pagos: límite (Q), días (30), moneda (GTQ, USD), método (TRANSFERENCIA, ACH, CHEQUE, ELECTRONICO), banco, tipo de cuenta (MONETARIA, AHORRO), cuenta, beneficiario, "Datos bancarios verificados" (L7629) | UC-SUP-003 | same fields and defaults |
| Code `PRV` + 5 digits from the largest id (L7622); `SAT` + 4 for imports (L7994) | UC-SUP-003, BR-NUM-002 | deliberate: `PRV-YYYY-NNNNNN` from the company's series, gap-free (user's decision 2026-11-18) |
| Every save returns the supplier to PENDIENTE_VALIDACION and clears validator and approver (L7623-7624); log PROVEEDOR_SOLICITUD_ALTA / PROVEEDOR_REENVIADO | UC-SUP-004, BR-SUP-001 | deliberate: only a sensitive change (NIT, bank details, payment method, credit terms; since 2026-11-23 also the ISR and IVA regimes, the withholding mode, "ISR pagado directamente" and the payables and IVA credit accounts) or a save of a rejected supplier starts a new round (user's answer c-01; M2 of the review of 6c-1) |
| Detail screen: identification, fiscal profile, accounts, credit and payments, invoices, ISR withholdings, "Alta, baja y trazabilidad" (L5916) | UC-SUP-002 | same sections; the invoices are the section "Facturas / cuentas por pagar" (prototype columns Fecha, Factura, Clase, Total, Ret. ISR, Saldo, Partida, every invoice newest first, "Sin facturas."; "Utilizado" the open balance with its percentage of the limit when the limit is above 0, "Sin límite parametrizado" otherwise, L5907, L5910, L5916), shown only with `supplier_invoice.read`; deliberate: the latest 10 invoices through UC-PAY-001 with "Ver todas las facturas" (the supplier's whole list), columns Número, Fecha, Factura (serie-número), Total, Saldo, Estado, Partida; no "Clase" (the prototype's `clasificacion`, INVENTARIO, ACTIVO, GASTO or MIXTA, L6064: the lines' kinds are on the invoice's page); "Utilizado" as "Q saldo de Q límite (N %)", the percentage rounded down, "Sin límite de crédito" for a limit of 0 (BR-PAY-003), a "Sobre el límite" tag above it, and no percentage for a limit in dollars (invoices are in quetzales); "Ret. ISR" deferred: UC-PAY (withholdings); the trace is the list of approval rounds with who and when; the payments are the section "Pagos" (built with increment 6c-2: the latest 10 through UC-PAY-006, with `payment.read`; columns Fecha, Número, Método, Referencia, Total, Estado, Partida; "Ver todos los pagos") |
| Detail buttons "Editar maestro", "+ Factura proveedor" (disabled unless ACTIVO), "Dar de baja" / "Reactivar", "Registrar pago" (disabled with no open invoice), "Ir a CxP", "Conciliación bancaria", "Centro de Retenciones"; "Dar de baja" disabled with "Baja bloqueada · saldo Q…" while the balance is open (L5916, L6385) | UC-SUP-002 | deliberate: "Editar" and "Inactivar o bloquear" (the dialog offers both stops, so "baja" alone would mislead); "Reactivar" same; "+ Factura proveedor" is "Registrar factura" (`supplier_invoice.post`, an ACTIVO supplier: hidden otherwise rather than disabled, as the page's other actions), which opens the record page with the supplier chosen (UC-PAY-003); "Ir a CxP" is "Ver cuentas por pagar" (`payment.read`), the payables report filtered to the supplier (UC-PAY-005); both in the section "Facturas / cuentas por pagar"; "Registrar pago" (built with increment 6c-2): shown for `payment.prepare` on an ACTIVO supplier with a balance above 0, hidden otherwise rather than disabled, opening the payment's page with the supplier chosen (UC-PAY-008 A1); bank reconciliation (built with increment 10a, UC-TRE-009..025) |
| The detail is reached only from the tray and an older list; its back button goes to that older list (L6387, L5936) | UC-SUP-002 | deliberate: reached from the list and the tray, back to the list |
| Legacy list "Maestro de proveedores y parametrización contable" with regime filter, account columns, PDF and a disabled CSV (L5915) | none | deliberate: the winning directory replaces it in the menu; its print and CSV deferred: a later reporting slice, with the other printed masters |
| "Configuración de Proveedores": a second table of the same suppliers with "Editar" and "Baja" (L6519, L6261-6264) | none | deliberate: it configures nothing and nothing reads it; the list and the supplier's page do the same |
| "Plan de Autorización · Alta de Proveedores": three fixed step cards (L6835) | none | deliberate: display text only (ADR-0017); the supplier's page shows the steps of its rounds |
| Tray "Aprobación de proveedores": header buttons "Usuarios y Perfiles", "Ver plan", "+ Nueva solicitud"; the user's profile bar with permission chips; a strip of the three stages ("01 Captura · Auxiliar de Compras", "02 Revisión · Supervisor / Revisor", "03 Aprobación · Gerente de Logística"); KPIs Pendiente revisión, Pendiente aprobación, Rechazados, Activos; columns Proveedor, NIT, Creado por, Revisado por, Aprobado por, Estado, Acciones; banner "Segregación aplicada: …"; actions by status: "Validar", "Rechazar" and "Editar" under review, "Autorizar alta" and "Rechazar" awaiting approval, "Corregir / reenviar" when rejected, "Ver ficha" otherwise (L6834) | UC-SUP-001 (status filter), UC-SUP-005..007 | deliberate: tabs "Por revisar" and "Por aprobar" (rejected and active are the list's status filter); columns Código, Proveedor, NIT, Ronda, Última actualización (who did each step is on the supplier's page); the actions are on the supplier's page, "Aprobar" for "Autorizar alta"; no profile bar or stage strip (the menu and the history show both); the "Ver plan" and "Usuarios y Perfiles" links not ported (UC-APR, UC-AUTH) |
| Validation needs `supplier.review`, PENDIENTE_VALIDACION, `qualify27` (NIT, RTU, legal documents, due diligence, conflict of interest, three accounts, bank verified for transfers); "No puede validarse: faltan requisitos de documentación, fiscal, contabilidad o verificación bancaria.", "El proveedor no está pendiente de revisión."; a profile without the permission: "Su perfil (…) no tiene permiso para …" (L6828, L6825, L6826) | UC-SUP-005, BR-SUP-006 | same; deliberate: the accounts a system account covers are optional; the refusal lists what is missing |
| "Segregación de funciones: quien creó el proveedor no puede revisarlo." / "…la aprobación final debe realizarla una tercera persona distinta." by display name, creator only (L6828-6829, `actor27` L6824) | UC-SUP-005 E3, UC-SUP-006 E3, BR-APR-002 | deliberate: by user id, over the round's submitter, its editors and the validator (ADR-0017) |
| Reject with a required reason, "Indique el motivo del rechazo.", at review (`supplier.review`) or approval (`supplier.approve`); log PROVEEDOR_RECHAZADO, severity ALERTA (L6830-6832) | UC-SUP-007 | same; audit `supplier.reject` WARNING |
| "Dar de baja" for ACTIVO only: modal "Dar de baja / inactivar proveedor", "Motivo de baja *", "Tipo de bloqueo" (INACTIVO "no permite nuevas compras", BLOQUEADO "revisión / riesgo"), refused with open payables (L5919-5927, L6388) | UC-SUP-008, BR-SUP-002 | same choices and reason; the payables check is UC-SUP-008 E5 (`SUP_HAS_BALANCE`), built with increment 6c-1, when payables exist; the balance block of the button is said by the refusal, not shown in advance (the page shows the balance itself to who may read the invoices, UC-SUP-002) |
| The detail's "Alta, baja y trazabilidad" (Estado, Alta with date and user, Última actualización, Baja / bloqueo or "No aplica") and its "Principio de auditoría" text; fiscal "ISR retenido pendiente SAT", "Cuenta retención", "Regla por defecto"; credit "Sin límite parametrizado", the beneficiary falling back to the name (L5916) | UC-SUP-002 | deliberate: the approval history (who and when, every round) and the stop banner; the record's own times are in the audit log (UC-AUD); ISR withheld pending deferred: UC-PAY; an empty beneficiary shows "—" |
| "Reactivar" from any other status to ACTIVO at once, no reason (L5928-5929) | UC-SUP-009, BR-SUP-005 | deliberate: from INACTIVO at once; from BLOQUEADO through a new round (user's answer c-04); not offered for a pending or rejected supplier |
| No permission check on save, baja or reactivation (L7616, L5919) | `supplier.create`, `supplier.update`, `supplier.block` | deliberate: BR-APR-005 |
| Log events PROVEEDOR_SOLICITUD_ALTA, _REENVIADO, _VALIDADO, _ALTA_AUTORIZADA, _RECHAZADO, _BAJA, _REACTIVADO (L710 calls) | audit `supplier.create`, `supplier.update`, `supplier.validate`, `supplier.approve`, `supplier.reject`, `supplier.deactivate`, `supplier.reactivate` | same events (ADR-0010) |

**V231** (slice T-SUP): from the inventory of 2026-12-08 (`prototype-scout` over `docs/prototype3/ASTRA_V231.html`: the workspace `#bp137` L27078-27145, the form `edit` L27125 with `defaults` L27123 and `formData` L27127, the documents L27135-27141, the tab `sat160` in `content` L27109, the stop `inactivate` L27134, the third parties `#te141` L27154-27188; each a single definition).

| Prototype (element and line) | Here | Status |
|---|---|---|
| Workspace filters: search "Buscar código, NIT o nombre", kind (PL Locales, PE Exterior), state (L27106-27107) | UC-SUP-001 (`q`, `origin`, `status`) | same; the kind is the filter `origin`; the navy workspace look deferred: T-UI's workspace components |
| Tabs General, Contacto y crédito, Fiscal, Contabilidad, Compras, DTE SAT recibidos, Estado de cuenta, Documentos (L27103) | UC-SUP-002, UC-SUP-020, UC-INT-008 | deliberate: the page keeps its sections; "Documentos" and "DTE SAT recibidos" are added as tabs, the latter for a LOCAL supplier and `dte_import.read`; "Estado de cuenta" is the supplier's statement page (UC-PAY-030); "Compras" is the section of the latest invoices |
| Origin "PL · Proveedor local" / "PE · Proveedor exterior", fixed on edit; PE pre-fills USD, ISR NO_RESIDENTE, IVA NO_APLICA and the account 211010105, PL the country Guatemala and GTQ (L27125) | UC-SUP-003, UC-SUP-004, BR-SUP-022 | same choice, freeze and pre-fill; deliberate: the code stays `PRV-YYYY-NNNNNN` with the origin an attribute (R-3 a); 211010105 is the role `SUPPLIERS_FOREIGN`'s account, which an empty payables account means (BR-SUP-010) |
| One field "NIT / identificación fiscal" for both, unique across all suppliers (L27125, L27127) | UC-SUP-003 E2, E3, BR-SUP-007 | deliberate: a NIT for LOCAL; a foreign tax id for EXTERIOR, unique per country (2.7 a) |
| "País *": Guatemala for PL, any other for PE (L27127) | UC-SUP-003 E2, BR-SUP-022 | same; deliberate: stored as ISO 3166 alpha-2 |
| Defaults CHEQUE, 0 days, limit 0, GTQ, MONETARIA, INVENTARIO, retention NO_APLICA, regimes blank, payables 211010101, ISR account 211020204 (L27123) | UC-SUP-003, BR-SUP-008 | same method, days, limit, currency, account type, purchase type and retention; the regimes required with no default (2.8 b); deliberate: the accounts stay empty, meaning the role's |
| Payables account a posting account under 21101; 211010105 for PE, never for PL (L27127) | UC-SUP-003 E4, BR-SUP-010 | same in effect, through the roles `SUPPLIERS` and `SUPPLIERS_FOREIGN` |
| Inactivation refused with a balance, an open order or an open import, "No puede inactivarse: tiene facturas, órdenes o importaciones pendientes.", or with a pending change (L27134) | UC-SUP-008 E5, E6, BR-SUP-002 | same for the balance and the orders, each with its own code; the imports deferred: slice 16; no pending change exists here (R-1 a) |
| Documentos: "Expediente documental", "Nombre del documento", PDF, images, DOC(X), XLS(X) up to 25 MB in the browser's IndexedDB; columns Nombre, Archivo, Fecha, Tamaño; "Abrir / imprimir"; "Eliminar" with edit and block; logs PROVEEDOR_DOCUMENTO_ADJUNTADO, _ELIMINADO (L27137-27141) | UC-SUP-020..023, BR-SUP-020 | same name, columns and permissions; deliberate: PDF and images up to 10 MB, at most 30 live (N-14 a), on the company's file store (ADR-0019); "Retirar" keeps the row with its reason; audit `supplier_document.attach`, `supplier_document.remove` |
| DTE SAT recibidos: Fecha, Serie / número DTE, Total, Estado, Vínculo contable, and the note to pay through Tesorería (L27109) | UC-INT-008 | same columns and note |
| "Terceros autorizados": "Maestro TE" and "Autorizaciones de pago" (L27176) | UC-SUP-024..031 | the master same; the payment authorisations deferred: slice 14b |
| Master columns Código, Nombre / identificación, Socio responsable, Estado, Creado / autorizado por; no filter (L27175-27176) | UC-SUP-024 | same columns; deliberate: a search, a status filter and a supplier filter |
| Request: name (160), identification (60), phone, email, the responsible partner (PL, PE, EM or CL), a proof PDF or image up to 512 KB; the identification unique among the parties not rejected; code `TE-` and 6 digits (L27172, L27177-27178) | UC-SUP-026..028, BR-SUP-021 | same fields and uniqueness; deliberate: a DPI of 13 digits, a supplier responsible (an employee deferred: slice 14b), the proof under the documents' policy (10 MB), the number `TE-YYYY-NNNNNN` (R-3 a) |
| Approve by another user with `supplier.approve`, an active partner and a proof; reject with a reason; inactivate with `supplier.block` and a reason; logs TERCERO_ALTA_SOLICITADA, _AUTORIZADA, _RECHAZADA, TERCERO_INACTIVADO (L27178-27181) | UC-SUP-029..031 | same; audit `third_party.request`, `.approve`, `.reject`, `.deactivate` |
| The demo self-approval of the user `bba` (L27159) | none | deliberate: not ported (BR-APR-002) |
| Read by `supplier.view`, `supplier.approve`, `payment.view`, `payment.approve`, `journal.post` or `reports.view` (L27155) | UC-SUP-024, UC-SUP-025 | deliberate: `supplier.read` (BR-APR-005) |

---

## Use Cases by Actor

### Purchasing assistant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-003 | Request a new supplier | `POST /api/v1/suppliers` | `supplier.create` | BR-SUP-003, BR-SUP-006, BR-SUP-007, BR-SUP-008, BR-SUP-010, BR-SUP-022, BR-NUM-002, BR-APR-005 |
| UC-SUP-004 | Change a supplier | `PATCH /api/v1/suppliers/{id}` | `supplier.update` | BR-SUP-001, BR-SUP-003, BR-SUP-007, BR-SUP-009, BR-SUP-010, BR-SUP-022, BR-APR-002, BR-APR-005 |
| UC-SUP-021 | Ask to upload a supplier's document | `POST /api/v1/suppliers/{id}/documents/uploads` | `supplier.update` | BR-SUP-020, BR-APR-005 |
| UC-SUP-022 | Attach a supplier's document | `POST /api/v1/suppliers/{id}/documents` | `supplier.update` | BR-SUP-020, BR-APR-005 |
| UC-SUP-026 | Request an authorised third party | `POST /api/v1/third-parties` | `supplier.create` | BR-SUP-021, BR-NUM-002, BR-APR-001, BR-APR-005 |
| UC-SUP-027 | Ask to upload a third party's proof | `POST /api/v1/third-parties/{id}/proof/uploads` | `supplier.create` | BR-SUP-021, BR-SUP-020, BR-APR-005 |
| UC-SUP-028 | Attach a third party's proof | `PUT /api/v1/third-parties/{id}/proof` | `supplier.create` | BR-SUP-021, BR-SUP-020, BR-APR-005 |

### Purchasing reviewer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-005 | Validate a supplier | `POST /api/v1/suppliers/{id}/validate` | `supplier.review` | BR-SUP-003, BR-SUP-006, BR-APR-002, BR-APR-005 |
| UC-SUP-007 | Reject a supplier | `POST /api/v1/suppliers/{id}/reject` | `supplier.review` (under review) or `supplier.approve` (awaiting approval) | BR-SUP-003, BR-APR-002, BR-APR-005 |

### Logistics manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-006 | Approve a supplier | `POST /api/v1/suppliers/{id}/approve` | `supplier.approve` | BR-SUP-003, BR-SUP-006, BR-APR-002, BR-APR-005 |
| UC-SUP-008 | Deactivate or block a supplier | `POST /api/v1/suppliers/{id}/deactivate` | `supplier.block` | BR-SUP-002, BR-SUP-003, BR-APR-005 |
| UC-SUP-009 | Reactivate a supplier | `POST /api/v1/suppliers/{id}/reactivate` | `supplier.block` | BR-SUP-003, BR-SUP-005, BR-APR-005 |
| UC-SUP-023 | Remove a supplier's document | `POST /api/v1/suppliers/{id}/documents/{docId}/remove` | `supplier.update` and `supplier.block` | BR-SUP-020, BR-APR-005 |
| UC-SUP-029 | Approve an authorised third party | `POST /api/v1/third-parties/{id}/approve` | `supplier.approve` | BR-SUP-021, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-SUP-030 | Reject an authorised third party | `POST /api/v1/third-parties/{id}/reject` | `supplier.approve` | BR-SUP-021, BR-APR-002, BR-APR-005 |
| UC-SUP-031 | Inactivate an authorised third party | `POST /api/v1/third-parties/{id}/deactivate` | `supplier.block` | BR-SUP-021, BR-APR-005 |

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-012 | Register an employee | `POST /api/v1/employees` | `employee.create` | BR-SUP-023, BR-NUM-002, BR-APR-005 |
| UC-SUP-013 | Change an employee | `PATCH /api/v1/employees/{id}` | `employee.update` | BR-SUP-023, BR-APR-005 |

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-014 | Verify an employee's bank details | `POST /api/v1/employees/{id}/verify-bank` | `employee.verify` | BR-SUP-023, BR-APR-002, BR-APR-005 |
| UC-SUP-015 | Deactivate or reactivate an employee | `POST /api/v1/employees/{id}/status` | `employee.block` | BR-SUP-023, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-001 | List suppliers | `GET /api/v1/suppliers` | `supplier.read` | BR-SUP-003, BR-SUP-022, BR-APR-005 |
| UC-SUP-002 | See a supplier and its approval history | `GET /api/v1/suppliers/{id}` | `supplier.read` | BR-SUP-022, BR-APR-002, BR-APR-005 |
| UC-SUP-010 | List employees | `GET /api/v1/employees` | `employee.read` | BR-SUP-023, BR-APR-005 |
| UC-SUP-011 | See an employee | `GET /api/v1/employees/{id}` | `employee.read` | BR-SUP-023, BR-APR-005 |
| UC-SUP-020 | List a supplier's documents | `GET /api/v1/suppliers/{id}/documents` | `supplier.read` | BR-SUP-020, BR-APR-005 |
| UC-SUP-024 | List authorised third parties | `GET /api/v1/third-parties` | `supplier.read` | BR-SUP-021, BR-APR-005 |
| UC-SUP-025 | See an authorised third party | `GET /api/v1/third-parties/{id}` | `supplier.read` | BR-SUP-021, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**The supplier's shape** (`SupplierResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `code` | `PRV-YYYY-NNNNNN` |
| `status` | `PENDIENTE_VALIDACION`, `PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`, `BLOQUEADO` |
| `legalName`, `tradeName`, `nit`, `description`, `products`, `contactName`, `email`, `phone`, `address` | Texts; `nit` normalised (`null` for an EXTERIOR supplier since slice T-SUP); the optional ones `null` when empty |
| `origin`, `country`, `foreignTaxId` | Since slice T-SUP: `LOCAL` or `EXTERIOR`; ISO 3166 alpha-2 (`GT` for LOCAL); the foreign tax id normalised, `null` for LOCAL (BR-SUP-022, BR-SUP-007) |
| `legalDocsReviewed`, `dueDiligenceDone`, `conflictOfInterestReviewed`, `fiscalVerified`, `bankVerified` | Booleans |
| `isrRegime`, `vatRegime`, `isrWithholdingMode`, `isrPaidDirectly` | Codes of the glossary; a boolean |
| `usualPurchaseType`, `suggestedCostCenter` | A code; `{ id, code, name, active }` or `null` |
| `debitAccount`, `vatCreditAccount`, `payablesAccount`, `isrWithheldAccount`, `paymentAccount` | `{ id, code, name, status }` or `null` (the system account of the role applies) |
| `creditLimit`, `creditDays`, `currency`, `paymentMethod`, `bankName`, `bankAccountType`, `bankAccountNumber`, `beneficiary` | Cents; days; `GTQ` or `USD`; codes; texts |
| `stopReason`, `stoppedAt`, `stoppedBy` | Why, when and by whom it became INACTIVO or BLOQUEADO; `null` otherwise |
| `round` | The current round: `{ number, status, submittedBy, validatedBy }` (user ids, `null` while not done), so the screen can say who may act |
| `payablesBalance` | Cents: what the company owes the supplier today, the stored C-004 figure of `purchasing` (its live invoices, less their posted payments from 6c-2), `0` when nothing; `null` when the session does not hold `supplier_invoice.read`. Every endpoint of this file answers it on the same terms (revision of 2026-11-23) |

The request body of UC-SUP-003 and UC-SUP-004 holds the same fields, an account or the cost centre as its id (`debitAccountId`, …, `suggestedCostCenterId`). Limits: `legalName` 1 to 200 characters, `tradeName` and `beneficiary` up to 200, `description` and `products` up to 500, `contactName` up to 120, `email` up to 254 and shaped like an address, `phone` up to 30, `address` up to 300, `bankName` up to 80, `bankAccountNumber` up to 40; `nit` after normalisation 2 to 13 characters, digits with an optional final `K`; `creditLimit` 0 to 99 999 999 999 cents; `creditDays` 0 to 365. Since slice T-SUP: `origin` `LOCAL` or `EXTERIOR` (create only); `country` two capital letters; `foreignTaxId` 1 to 30 letters and digits once spaces, dots, dashes and slashes are removed, stored upper case.

### UC-SUP-001: List suppliers

**Goal:** The user finds a supplier, or sees which ones wait for them.

**Description:** Returns the company's suppliers, by code by default, with a search and a status filter, each with its payables balance, and the company's payables total. The list screen "Proveedores" shows five tiles (all, active, awaiting review, awaiting approval, stopped), each read as the `total` of the list with its status filter and `size=1`, and, for who may read the supplier invoices, a sixth, "Saldo CxP", the company's total (`payablesTotal`), and a column "Saldo CxP". The balances are `purchasing`'s (the supplier invoices, a module above `partners`): `partners` asks `partners.api.SupplierHolds` for the page's balances in one call and for the total, passing the session's permissions, and the implementation decides whether they are shown (`supplier_invoice.read`, the permission of the documents they sum), so `partners` never names `purchasing`'s codes. The tray "Aprobación de proveedores" is the same list with `status=PENDIENTE_VALIDACION` ("Por revisar") or `status=PENDIENTE_APROBACION` ("Por aprobar"). **Slice T-SUP** (designed 2026-12-08): a filter `origin` (V231's kind, A4), the search also matches the foreign tax id, and the table shows the origin with the NIT or the foreign tax id and its country.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Socios de negocio, Proveedores, or the tray; searches or filters |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-003, BR-SUP-022, BR-APR-005

**Prototype:** `VISTAS.proveedores` L7648, `bba37FilterSuppliers` L7647, `VISTAS.aprobacionProveedores` L6834. Deliberate differences: rows of "Prototype parity".

**Counts:** `total` is a COUNT under the filters (justified: one company's suppliers, hundreds at most, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). The status filter is served by `(tenant_id, status, code)`. Each `payablesBalance` is the stored counter C-004 (`supplier_balance`), read for the page's suppliers in one query through its primary key `(tenant_id, supplier_id)`. `payablesTotal` sums the tenant's C-004 rows (one per supplier that ever had an invoice, hundreds at most) through the same key when a person opens the list: no counter of its own (rule 5; db-reviewer 2026-11-23). It is the company's figure, whatever `q` and `status` keep, and it is read in the same transaction as the page but by a second statement, so an invoice posted between the two may show in one and not the other.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Proveedores" |
| 2 | Web | Sends `GET /api/v1/suppliers` and the five tile counts |
| 3 | System | Validates the parameters; reads the tenant's suppliers under RLS with the filters, ordered, one page plus one row, and the count; asks `SupplierHolds` for the page's balances and the company's total with the session's permissions |
| 4 | System | Answers `200` with the page, `total` and `payablesTotal` |
| 5 | Web | Shows the tiles and the table (Código, Proveedor with the trade name below, NIT, Productos o servicios, Saldo CxP, Estado); a row opens the supplier's page. The tile and the column "Saldo CxP" show when the answer carries `payablesTotal` (not `null`) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the six, an `origin` outside the two (slice T-SUP), `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` |
| 2 | System | Keeps the suppliers whose code, legal name, trade name, NIT or products contain `q`, ignoring case and accents; a `q` that normalises to a NIT also matches the stored NIT with its punctuation removed |

**A2: Status** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends one or more `status` (repeated); the "stopped" tile sends `INACTIVO` and `BLOQUEADO` |
| 2 | System | Keeps the suppliers in any of them |

**A3: A reader who may not read the supplier invoices** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session lacks `supplier_invoice.read`: every `payablesBalance` and `payablesTotal` are `null` (not `0`: the reader is not told that nothing is owed) |
| 2 | Web | No "Saldo CxP" tile and no column |

**A4: Origin** (at Step 2), slice T-SUP

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `origin` `LOCAL` or `EXTERIOR` ("Locales", "Del exterior") |
| 2 | System | Keeps the suppliers of that origin; `q` also matches the foreign tax id with its punctuation removed |

#### API Endpoint

`GET /api/v1/suppliers`: synchronous. **Offset pagination** (`page`, `size` up to 200; a company has hundreds of suppliers). Filter whitelist: `q` (at most 50 characters), `status` (repeatable), `origin` (since slice T-SUP). Sortable fields: `code`, `legalName`; default `code` ascending, the id last. `code` is served by the unique `(tenant_id, code)`; `legalName` has no index of its own, a recorded exception to `backend/CLAUDE.md`, "Lists always have a sort": hundreds of rows per tenant are sorted in memory. `payablesBalance` is not sortable (it is `purchasing`'s figure, not a column of `supplier`). `total` is always present. The answer adds one field to the list shape of `API_CONVENTIONS.md`, section 5: `payablesTotal` (cents or `null`, A3), the company's payables whatever the filters, as UC-PAY-005 adds `totals`.

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-2b00-7a10-8c01-000000000s01", "code": "PRV-2026-000001", "status": "ACTIVO",
      "legalName": "Distribuidora La Económica, S.A.", "tradeName": "La Económica", "nit": "45871236",
      "products": "Abarrotes y limpieza", "round": { "number": 1, "status": "APPROVED", "submittedBy": "…", "validatedBy": "…" },
      "payablesBalance": 1120000, "version": 3, "…": "the other fields of the supplier's shape" }
  ],
  "page": { "size": 50, "hasNext": false, "total": 4 },
  "payablesTotal": 2435000
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-001-01 | List and tiles on screen | Seeded demo suppliers | Open "Proveedores", search "económica" | The tiles count the seeded suppliers by status; the search leaves one row | A row opens the supplier's page | e2e |
| TC-SUP-001-02 | Body, default order and total | Suppliers PRV-…-000002, PRV-…-000001 | `GET /suppliers` | `200`, codes ascending, `total` 2 | Every field of the shape present; accounts `null` | api |
| TC-SUP-001-03 | Sort by name and an invalid sort | Two suppliers with the same legal name, one other | `sort=legalName`; `sort=-legalName`; `sort=nit` | Names ascending, then descending; `400 SORT_FIELD_INVALID` for `nit` | The tie keeps the id order | api |
| TC-SUP-001-04 | Search and status | Suppliers in four statuses, one with NIT `1234567-K` | `q=ECONOMICA`; `q=1234567k`; `status=INACTIVO&status=BLOQUEADO`; `status=ACTIVO&size=1` | The matching rows; `total` counts them | `total` with `size=1` is the full count | api |
| TC-SUP-001-05 | Invalid parameters | none | `status=BAJA`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-SUP-001-06 | No permission | A user without `supplier.read` | `GET /suppliers` | `403 AUTH_FORBIDDEN` | `params.permission` is `supplier.read` | api |
| TC-SUP-001-07 | Tenant isolation | Suppliers in tenants A and B | `GET /suppliers` as a user of B | Only B's | A's codes do not show; `total` counts B's | api |
| TC-SUP-001-08 | Balances and the total, after an invoice and after its void | Two active suppliers; a reader with `supplier.read` and `supplier_invoice.read` | `GET /suppliers` before any invoice; after an invoice of Q 1,120.00 to one and Q 56.00 to the other; with `status=PENDIENTE_VALIDACION`; after the first invoice is voided | `0` each and total `0`; `112000` and `5600`, total `117600`; no item, total still `117600`; `0` and `5600`, total `5600` | Each balance equals the stored C-004 row; no drift | api |
| TC-SUP-001-09 | No balance without `supplier_invoice.read` | An invoice recorded; a reader with `supplier.read` and `supplier.block` only | `GET /suppliers` | `200`; every `payablesBalance` and `payablesTotal` present and `null` | Not `0` | api |
| TC-SUP-001-10 | Tenant isolation of the balances and the total | An invoice of Q 1,120.00 in tenant A, one of Q 56.00 in tenant B | `GET /suppliers` as a reader of B; `GET` A's supplier | Only B's supplier, balance `5600`, `payablesTotal` `5600`; `404` | A's invoice in no figure | api |
| TC-SUP-001-11 | "Saldo CxP" on screen | Seeded demo suppliers and invoices; the administrator | Open "Proveedores" | The tile "Saldo CxP" with the company's total; the column with each supplier's balance | The tile does not filter | e2e |
| TC-SUP-001-12 | The origin filter and a foreign tax id searched (A4, slice T-SUP) | A LOCAL supplier; an EXTERIOR one of `US` with `foreignTaxId` `AB123` | `origin=EXTERIOR`; `origin=LOCAL`; `q=ab-123`; `origin=X`; `origin` twice | Each `200` with the one supplier; `400 QUERY_PARAM_INVALID` with `params.param` `origin` twice | `page.total` follows the filter; `payablesTotal` does not | api |
| TC-SUP-001-13 | The origin filter on screen (A4, slice T-SUP) | The first company's six seeded LOCAL suppliers (five before slice 14a's accounting firm); the administrator | "Origen": "Del exterior", then "Locales" | `origen=EXTERIOR` in the URL and the filtered empty state; `origen=LOCAL` and the six rows | The list's other filters keep working beside it | e2e |

### UC-SUP-002: See a supplier and its approval history

**Goal:** The user reads a supplier's data and who requested, validated and approved it.

**Description:** Returns the supplier and every approval round with its steps, the newest round first, each step with its actor's name. The supplier's page shows the data by the form's four sections, the effective account of each role (the supplier's own, or "Cuenta del sistema: …" for an empty one), the history, and the actions the user may take in the supplier's status: "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear", "Reactivar". An action the user is barred from by segregation of duties is shown disabled with the reason ("Usted envió esta solicitud"). For who may read the supplier invoices (`supplier_invoice.read`) the page has the section "Facturas / cuentas por pagar": the supplier's balance (`payablesBalance`), "Utilizado" (the balance against the credit limit, computed by the web; a limit of 0 is no limit, BR-PAY-003), the supplier's latest invoices read through UC-PAY-001 (`supplierId`, newest first, one page of 10) with a link to all of them, "Registrar factura" (`supplier_invoice.post`, an ACTIVO supplier) to the record page with the supplier chosen (UC-PAY-003), and "Ver cuentas por pagar" (`payment.read`) to the payables report filtered to the supplier (UC-PAY-005). **6c-2 (built 2026-11-23):** for who holds `payment.read`, a section "Pagos": the supplier's latest payments through UC-PAY-006 (`supplierId`, newest first, one page of 10; Fecha, Número, Método, Referencia, Total, Estado, Partida; "Aún no hay pagos registrados." when none) with "Ver todos los pagos", and "Registrar pago" (`payment.prepare`, an ACTIVO supplier with `payablesBalance` above 0) to the payment's page with the supplier chosen (UC-PAY-008 A1). Tested under UC-PAY-008 (TC-PAY-008-01). **Slice T-SUP** (designed 2026-12-08): the page shows the origin and the country with the NIT or the foreign tax id; it gains the tabs "Documentos" (UC-SUP-020..023) and, for a LOCAL supplier and a user with `dte_import.read`, "DTE SAT recibidos" (A5), and a link to the supplier's authorised third parties (UC-SUP-024 with `supplierId`).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a supplier from the list or the tray |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-022, BR-APR-002, BR-APR-005

**Prototype:** `bba19SupplierDetail` L6387, `detail` L5916. Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a supplier |
| 2 | Web | Sends `GET /api/v1/suppliers/{id}` and, for the empty accounts, `GET /api/v1/system-accounts` when the user holds `account.read`; with `supplier_invoice.read`, `GET /api/v1/supplier-invoices?supplierId={id}&size=10` (UC-PAY-001); 6c-2: with `payment.read`, `GET /api/v1/supplier-payments?supplierId={id}&size=10` (UC-PAY-006) |
| 3 | System | Reads the supplier under RLS, its rounds and steps (`approval.api.Approvals.history`), the names of the steps' actors, and its balance from `SupplierHolds` with the session's permissions |
| 4 | System | Answers `200` with the supplier's shape plus `rounds`, and `ETag` |
| 5 | Web | Shows the page, and the section "Facturas / cuentas por pagar" when `payablesBalance` is not `null` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |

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

**A2: No `supplier_invoice.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `payablesBalance` is `null` |
| 2 | Web | No section "Facturas / cuentas por pagar" and no invoice read |

**A3: The section's actions** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Registrar factura" only with `supplier_invoice.post` and an ACTIVO supplier (UC-PAY-003 E4 refuses the others): opens `/compras/facturas/nueva?proveedor={id}` |
| 2 | Web | "Ver cuentas por pagar" only with `payment.read`: opens `/compras/cuentas-por-pagar?proveedor={id}`; "Ver todas las facturas" opens `/compras/facturas?proveedor={id}` |

**A4: The section "Pagos"** (at Step 5), built with increment 6c-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Only with `payment.read`: the supplier's latest payments; a row opens the payment (UC-PAY-007); "Ver todos los pagos" opens `/compras/pagos?proveedor={id}` |
| 2 | Web | "Registrar pago" only with `payment.prepare`, an ACTIVO supplier and `payablesBalance` above 0 (UC-PAY-008 E6 refuses the others): opens `/compras/pagos/nuevo?proveedor={id}` |

**A5: The tab "DTE SAT recibidos"** (at Step 5), slice T-SUP

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Only for a LOCAL supplier and a user with `dte_import.read`: reads `GET /api/v1/received-dtes?nit={nit}` (UC-INT-008; `partners` cannot read `integrations`, so the web composes the tab) and shows Fecha, Serie / número DTE, Total, Estado and Vínculo contable (the invoice's number, a link to it with `supplier_invoice.read`), with the note "Las facturas vinculadas ya tienen un registro; no deben contabilizarse nuevamente. Para pagar saldos, use Tesorería." |

#### API Endpoint

`GET /api/v1/suppliers/{id}`: synchronous. Answers the supplier's shape (with `payablesBalance`, A2) plus `rounds`: `[{ number, status, openedAt, closedAt, steps: [{ kind, actor: { id, name }, occurredAt, reason }] }]`, rounds newest first, steps in the order they happened. `ETag` is the version.

**Sample Response** `200`, `ETag: "3"`, the rounds only

```json
{ "rounds": [ { "number": 1, "status": "APPROVED", "openedAt": "2026-11-21T15:00:00Z", "closedAt": "2026-11-21T16:10:00Z",
  "steps": [ { "kind": "SUBMIT", "actor": { "id": "…", "name": "Compras Demo" }, "occurredAt": "2026-11-21T15:00:00Z", "reason": null },
             { "kind": "VALIDATE", "actor": { "id": "…", "name": "Revisor Demo" }, "occurredAt": "2026-11-21T15:40:00Z", "reason": null },
             { "kind": "APPROVE", "actor": { "id": "…", "name": "Logística Demo" }, "occurredAt": "2026-11-21T16:10:00Z", "reason": null } ] } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-002-01 | Supplier's page on screen | A seeded active supplier with no accounts of its own | Open it from the list | Its sections; "Cuenta del sistema" with the system account for payables; the history with three steps and their names | "Editar" shown to the administrator | e2e |
| TC-SUP-002-02 | Body with rounds | A supplier approved, then changed sensitively (round 2 open) | `GET /suppliers/{id}` | `200`, `ETag`, two rounds: 2 `OPEN` with SUBMIT, 1 `APPROVED` with three steps | Actor names resolved; `round.number` 2 | api |
| TC-SUP-002-03 | Not found and tenant isolation | A supplier of tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-SUP-002-04 | No permission | A user without `supplier.read` | `GET /suppliers/{id}` | `403 AUTH_FORBIDDEN` | | api |
| TC-SUP-002-05 | Read only for a reader | The auditor (`supplier.read` only), a supplier under review | Open it | Its data and history | No "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear" or "Reactivar"; no "Nuevo proveedor" on the list | e2e |
| TC-SUP-002-06 | The balance on the page | Two invoices of one supplier (Q 1,120.00 and Q 112.00); a supplier with none | `GET` the first as a reader with `supplier_invoice.read`; as one without; `GET` the second | `123200`; `null` (the field present); `0` | | api |
| TC-SUP-002-07 | "Facturas / cuentas por pagar" on screen | A seeded active supplier; the administrator | Open it; press "Registrar factura"; back; press "Ver cuentas por pagar" | The balance, "Utilizado" and the supplier's invoices; the record page with the supplier chosen; the payables report filtered to it | The section's invoices are the supplier's only | e2e |

### UC-SUP-003: Request a new supplier

**Goal:** The purchasing assistant records a new supplier and sends it for review.

**Description:** Creates the supplier in PENDIENTE_VALIDACION with the next `PRV` code and opens its first approval round, with the requester as submitter. Saving never makes a supplier usable (BR-SUP-003). **Slice T-SUP** (designed 2026-12-08): the supplier's origin, `LOCAL` (the default) or `EXTERIOR`, chosen here and never changed; a LOCAL supplier has a NIT and the country `GT`, an EXTERIOR one a country other than `GT` and a foreign tax id instead (BR-SUP-022, BR-SUP-007); the ISR and IVA regimes have no default and are required, the IVA regime `NO_APLICA` only for EXTERIOR; the defaults are CHEQUE, 0 days and GTQ (BR-SUP-008 as revised); an EXTERIOR supplier's own payables account may only be the `SUPPLIERS_FOREIGN` role's (BR-SUP-010). Both origins take `PRV` codes (R-3 a).


**Revision 14b-5** (2026-12-11; BR-PAY-042, BR-SUP-001 as widened): the body may carry `bankCode`, a code of the list of banks (see UC-TRE-003), beside `bankName`; an unknown code is `VALIDATION_FAILED` (`NOT_ALLOWED_VALUE`).
| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nuevo proveedor" on the list, fills the four tabs, "Enviar a revisión" |

**Preconditions:** Permissions `supplier.read` and `supplier.create`.

**Postconditions (Success):** A supplier in PENDIENTE_VALIDACION with its code; round 1 `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `supplier.create` with the code, the legal name and the NIT (since slice T-SUP also the origin, the country and the foreign tax id).

**Rules:** BR-SUP-003, BR-SUP-006, BR-SUP-007, BR-SUP-008, BR-SUP-010, BR-SUP-022, BR-NUM-002, BR-APR-005

**Revision, slice 14a (2026-12-10):** `isrWithheldAccountId` is refused with `REFERENCE_NOT_ALLOWED` unless it is the account the role `ISR_WITHHELD` names (BR-SUP-010 as revised: the supplier's own ISR withheld account is empty or the role's, so one account is paid to SAT); the test is `partners.api.SupplierAccounts` with a new `ISR_WITHHELD` account kind, TC-SUP-003-16.

**Prototype:** `bba37SupplierForm` L7629, `saveSupplier` L7616-7628, `providerDefaults` L7611. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo proveedor": a dialog with the tabs General, Fiscal, Contabilidad, Crédito y pagos, the defaults of BR-SUP-008 filled in; fills it and clicks "Enviar a revisión" |
| 2 | Web | Sends `POST /api/v1/suppliers` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused); normalises the NIT; checks that each account given is an active posting account of the company and the cost centre an active one, reading them shared, and that the payables and IVA credit accounts stand beside their role's account (BR-SUP-010, `partners.api.SupplierAccounts`) |
| 4 | System | In one transaction: takes the next `PRV` number for the year of today in Guatemala, inserts the supplier with status PENDIENTE_VALIDACION, opens its round (`Approvals.submit`), and inserts the `audit_event` `supplier.create` |
| 5 | System | Answers `201` with the supplier, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se envió el proveedor a revisión." and opens the supplier's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.create` |
| 2 | Web | A user without it sees no "Nuevo proveedor" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SUP-007, BR-SUP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`legalName`, `nit`), `TOO_LONG`, `INVALID_FORMAT` (`nit` not shaped like a NIT, `email`, a UUID), `NOT_ALLOWED_VALUE` (a code outside its list), `OUT_OF_RANGE` (`creditLimit`, `creditDays`), `UNKNOWN_FIELD` (`code`, `status` or an unknown field) |
| 2 | System | Since slice T-SUP (BR-SUP-022, BR-SUP-008): `REQUIRED` on `isrRegime` and `vatRegime` (no default); for `LOCAL`: `REQUIRED` on `nit`, `NOT_ALLOWED_VALUE` on a `foreignTaxId`, on a `country` other than `GT` (`allowed` `["GT"]`) and on `vatRegime` `NO_APLICA`; for `EXTERIOR`: `REQUIRED` on `foreignTaxId` and `country`, `NOT_ALLOWED_VALUE` on a `nit` and on the country `GT`; `INVALID_FORMAT` on a `country` that is not two letters and on a `foreignTaxId` empty, over 30 or with another character once normalised |
| 3 | Web | Shows each error under its field and moves to the first tab with one |

**E3: NIT already used** (at Step 4) `VALIDATION_FAILED` (BR-SUP-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another supplier of the company has the same normalised NIT (leading zeros ignored since 2026-11-24), in any status: field error `NOT_UNIQUE` on `nit`. Two requests at once with one NIT: the unique index refuses the second the same way. No number is taken |
| 2 | Web | Shows "Ya existe otro proveedor con ese NIT." under the field (the area's translation of `NOT_UNIQUE` on `nit`) |
| 3 | System | Since slice T-SUP: for an EXTERIOR supplier, another supplier of the company with the same country and normalised foreign tax id: `NOT_UNIQUE` on `foreignTaxId`; the unique `supplier_foreign_tax_id_uq` refuses the second of two at once the same way (the two unique violations told apart by the constraint's name). No number is taken |
| 4 | Web | "Ya existe otro proveedor de ese país con esa identificación." under the field |

**E4: An account or the cost centre cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-SUP-006, BR-SUP-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account or cost centre of the company: `REFERENCE_NOT_FOUND`; a grouping account: `REFERENCE_NOT_ALLOWED`; an inactive account or cost centre: `REFERENCE_INACTIVE`; a payables account that is not the `SUPPLIERS` role's account or beside it (same parent), or an IVA credit account that is not the `VAT_CREDIT` role's account itself (one beside it is refused since 2026-11-24), or either named by another system role or held by a bank account (active or not), or either while its role names no account: `REFERENCE_NOT_ALLOWED` on `payablesAccountId` or `vatCreditAccountId` (BR-SUP-010). Since slice T-SUP: an EXTERIOR supplier's payables account other than the `SUPPLIERS_FOREIGN` role's account itself, and a LOCAL supplier's naming that account (another role's): `REFERENCE_NOT_ALLOWED` on `payablesAccountId` |
| 2 | Web | The payables picker offers only what BR-SUP-010 allows (the role's account and its active posting siblings, none named by another role, none a bank account's ledger account the user may list), plus the supplier's current account so an edit keeps it; without the system accounts it offers every active posting account and the refusal is shown under the field (added 2026-11-23). The IVA credit account has no picker (2026-11-24): the dialog shows "Cuenta del sistema: <code> <name>" (or that the company has none) and sends nothing; a supplier saved before with an own IVA credit account keeps a picker that offers only that account, so it can be cleared back to the system account |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` header, or one that is not a UUID: `400 VALIDATION_FAILED` with the field error on `Idempotency-Key`. The same key with the same body answers the stored `201` again, with no second supplier and no number taken; with another body `422 IDEMPOTENCY_KEY_REUSED`; while the first is running `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E6: Waited too long for the number** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the `PRV` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` (BR-NUM-002) |

#### Alternative Flows

**A1: Without accounts** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The Contabilidad tab shows, under each empty account, the system account that will apply ("Si queda vacía: 211010101 Proveedores Locales…"), read from UC-COA-006 when the user holds `account.read` |

#### API Endpoint

`POST /api/v1/suppliers`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: the fields of the supplier's shape with ids for the references; absent fields take the defaults of BR-SUP-008, as revised by slice T-SUP (`origin` `LOCAL`, `country` `GT` for a LOCAL supplier, `creditDays` 0, `currency` `GTQ`, `paymentMethod` `CHEQUE`, `bankAccountType` `MONETARIA`, `isrWithholdingMode` `NO_APLICA`, `usualPurchaseType` `INVENTARIO`, every mark `false`, `creditLimit` 0); `isrRegime` and `vatRegime` have no default (before slice T-SUP: 30 days, `TRANSFERENCIA`, `UTILIDADES`, `GENERAL_12`).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "origin": "LOCAL", "legalName": "Distribuidora La Económica, S.A.", "tradeName": "La Económica", "nit": "4587123-6",
  "isrRegime": "UTILIDADES", "vatRegime": "GENERAL_12",
  "products": "Abarrotes y limpieza", "contactName": "Ana Pérez", "email": "ana@laeconomica.example",
  "paymentMethod": "TRANSFERENCIA", "bankName": "Banco Industrial", "bankAccountNumber": "000-123456-7",
  "beneficiary": "Distribuidora La Económica, S.A.", "creditLimit": 2500000, "creditDays": 30 }
```

**Sample Response** `201`, `Location: /api/v1/suppliers/{id}`, `ETag: "1"`: the supplier with `code` `PRV-2026-000005`, `status` `PENDIENTE_VALIDACION`, `nit` `45871236`, `round` `{ "number": 1, "status": "OPEN", "submittedBy": "<the caller>", "validatedBy": null }`.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-003-01 | Request on screen | The purchasing assistant of the second demo company | "Nuevo proveedor", fill the General tab and the bank details, "Enviar a revisión" | The notice; the supplier's page with its `PRV` code and "Pendiente de revisión" | The history shows the request by the assistant | e2e |
| TC-SUP-003-02 | Created with defaults | none | The sample request | `201`, `Location`, `ETag: "1"` | Code `PRV-<year>-000001` for a new company; status PENDIENTE_VALIDACION; NIT normalised; the defaults of BR-SUP-008; round 1 `OPEN` with one `SUBMIT` by the caller | api |
| TC-SUP-003-03 | Audit event | none | Create a supplier | `201` | One `audit_event` `supplier.create` with `code`, `legalName`, `nit` in `after` | api |
| TC-SUP-003-04 | Invalid body | none | `{ "nit": "12-AB", "email": "x", "creditDays": 400, "currency": "EUR", "status": "ACTIVO" }` | `400 VALIDATION_FAILED` | `REQUIRED` on `legalName`; `INVALID_FORMAT` on `nit` and `email`; `OUT_OF_RANGE`; `NOT_ALLOWED_VALUE`; `UNKNOWN_FIELD` on `status`; no number taken | api |
| TC-SUP-003-05 | NIT already used, leading zeros ignored | A supplier with NIT `45871236` | `nit` `4587123-6`; `0045871236`; `00-1234567-k`, then `1234567K`; `000`, `0K`, `05`; then two requests at once with a new NIT | `400` with `NOT_UNIQUE` on `nit` twice; `201` with `nit` `1234567K`, then `400`; `400 INVALID_FORMAT` each; of the two, one `201` and one `400` | The series' next number is not skipped; BR-SUP-007 as revised 2026-11-24 | api |
| TC-SUP-003-06 | Accounts and cost centre | A grouping account, an inactive account, an inactive cost centre; the `SUPPLIERS` role named (BR-SUP-010), so its account is accepted as the payables account | Each as the supplier's | `400 VALIDATION_FAILED` | `REFERENCE_NOT_ALLOWED` on the grouping account; `REFERENCE_INACTIVE` twice; an unknown id `REFERENCE_NOT_FOUND` | api |
| TC-SUP-003-07 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one supplier; then `422 IDEMPOTENCY_KEY_REUSED` | One number taken | api |
| TC-SUP-003-08 | No permission | A user with `supplier.read` only | `POST /suppliers` | `403 AUTH_FORBIDDEN` | `params.permission` is `supplier.create` | api |
| TC-SUP-003-09 | The database keeps the shape | As the owner role | Insert a supplier ACTIVO with no round; with code `PRV001`; with NIT `12-3` or `012345` (a leading zero, since 2026-11-24) | The database refuses each | BR-SUP-003 and BR-SUP-007 hold without the application | api |
| TC-SUP-003-10 | The payables account stands beside its role's, the IVA credit account is its role's (BR-SUP-010) | The V41 chart with no role named; then `SUPPLIERS` on 211010101, `VAT_CREDIT` on 112020101, `ISR_WITHHELD` on 112020104, `VAT_DEBIT` on 211010103 | Request with payables 211010101 and with IVA 112020101 (no role yet); then payables 612010109 (outside), 211010103 (beside but another role's), 112020105 (the other group); IVA 112020104 (another role's), 211010104 (the other group), 112020105 (beside: refused since 2026-11-24); then payables 211010101 with IVA 112020101; change its payables to 612010109, then to 211010105, then its IVA to 112020105 (UC-SUP-004) | `400` with `REFERENCE_NOT_ALLOWED` on the field alone each time; `201`; `400`; `200`; `400` | The supplier keeps its version after the refused change; a bank account's ledger account is TC-PAY-003-31 (`treasury` is reachable from `purchasing`'s tests only) | api |
| TC-SUP-003-11 | A supplier from abroad, the regimes and the new defaults (BR-SUP-022, BR-SUP-008 as revised; slice T-SUP) | none | `origin` `EXTERIOR`, `country` `us`, `foreignTaxId` ` ab-12.3/4 `, `vatRegime` `NO_APLICA`, `isrRegime` `NO_RESIDENTE`; a LOCAL body without `isrRegime` and `vatRegime`; a LOCAL body with `vatRegime` `NO_APLICA` | `201` with `origin` `EXTERIOR`, `country` `US`, `foreignTaxId` `AB1234`, `nit` null, `creditDays` 0, `paymentMethod` `CHEQUE`; `400` with `REQUIRED` on both regimes; `400` with `NOT_ALLOWED_VALUE` on `vatRegime` (`allowed` without `NO_APLICA`) | A LOCAL supplier sent without `origin` and `country` is `LOCAL` in `GT`; the `supplier.create` event carries the origin, the country and the foreign tax id | api |
| TC-SUP-003-12 | The identifiers by origin (E2, E3; BR-SUP-022, BR-SUP-007) | An EXTERIOR supplier of `US` with `AB1234` | LOCAL with `foreignTaxId`, with `country` `SV`, without `nit`; EXTERIOR with a `nit`, with `country` `GT`, without `foreignTaxId` and `country`; `country` `USA`; `foreignTaxId` `AB_1`; `origin` `MARTE`; EXTERIOR `US` `AB-1234` again; EXTERIOR `MX` `AB1234`; two EXTERIOR `CA` `ZZ9` at once | `400` with each field's code (`NOT_ALLOWED_VALUE`, `REQUIRED`, `INVALID_FORMAT`; a NIT refused for its format is not also `REQUIRED`); `400` with `NOT_UNIQUE` on `foreignTaxId`; `201` for `MX`; one `201` and one `400` `NOT_UNIQUE` on `foreignTaxId` | No number taken by a refusal | api |
| TC-SUP-003-13 | The database keeps the origin (BR-SUP-022, BR-SUP-008) | A LOCAL and an EXTERIOR supplier | As the owner: a LOCAL row with a `foreign_tax_id`, with `nit` null, with `country` `SV`; an EXTERIOR row with a `nit`, with `country` `GT`; a LOCAL row with `vat_regime` `NO_APLICA`; `country` `usa`; the origin changed; a second EXTERIOR row with the same country and foreign tax id | Each refused (`check_violation`, `unique_violation`) | `supplier_origin_ck`, `supplier_country_ck`, `supplier_vat_regime_origin_ck`, `supplier_foreign_tax_id_uq`, `supplier_guard` | api |
| TC-SUP-003-14 | The payables account by origin (E4; BR-SUP-010 as widened) | The V41 chart; `SUPPLIERS` on 211010101 | EXTERIOR with payables 211010105 while `SUPPLIERS_FOREIGN` names none; then `SUPPLIERS_FOREIGN` on 211010105: EXTERIOR with 211010101, with 211010102 (beside), with 211010105; LOCAL with 211010105 | `400` `REFERENCE_NOT_ALLOWED` on `payablesAccountId`; `400`; `400`; `201`; `400` (another role's account) | An EXTERIOR supplier's own payables account is the role's account itself | api |
| TC-SUP-003-15 | A supplier from abroad on screen (BR-SUP-022, BR-SUP-008 as revised; slice T-SUP) | The purchasing assistant of the second demo company; `SUPPLIERS_FOREIGN` on 211010105 (seed 070) | "Nuevo proveedor" with the regimes left "Por verificar"; then "PE · Proveedor del exterior", the country `us` and a foreign tax id with a hyphen; "Enviar a revisión"; "Editar" | The dialog refuses to send without the regimes; the origin hides the NIT and pre-fills USD, "No residente" and "No aplica", and the payables show the system account 211010105; the page shows the origin, `US` and the id without its hyphen, the account 211010105, and no tab "DTE SAT recibidos"; the edit shows the origin fixed | Nothing is sent while the dialog refuses | e2e |
| TC-SUP-003-16 | The ISR-withheld account is the role's account itself (BR-SUP-010 as revised; slice 14a) | A company whose `ISR_WITHHELD` names 211020204 after a first try with no account | Create a supplier with `isrWithheldAccountId` of 211020204 before the role names it, of 211020201, of 211010101, and of 211020204 after | `400` with `REFERENCE_NOT_ALLOWED` on `isrWithheldAccountId` three times; `201` | | api |

### UC-SUP-004: Change a supplier

**Goal:** The purchasing assistant corrects or updates a supplier; a sensitive change goes through approval again.

**Description:** Changes any field of the supplier's shape but its code and status. Which changes start a new round (BR-SUP-001): a change of `nit`, `bankName`, `bankAccountType`, `bankAccountNumber`, `beneficiary`, `paymentMethod`, `creditLimit`, `creditDays`, `isrRegime`, `isrWithholdingMode`, `isrPaidDirectly`, `vatRegime`, `payablesAccountId` or `vatCreditAccountId` (the last six added by the user on 2026-11-23, security review of 6c-1, M2), or `bankVerified` or `fiscalVerified` switched on, from `false` to `true` (added by the user on 2026-11-24, security review of 6c-2, M1: a mark is what lets a supplier be validated and paid electronically, so setting one is checked by a second person; switching one off is saved in place), from any status but INACTIVO and BLOQUEADO (where it is refused until the supplier is reactivated, E6), and any change of a RECHAZADO supplier. A new round sends the supplier to PENDIENTE_VALIDACION (an ACTIVO one stops being usable until it is approved again) with the editor as submitter; an open round is closed as `SUPERSEDED`. Any other change is saved in place; during an open round it is recorded as the editor's `EDIT` step, so the editor cannot validate or approve that round (BR-APR-002). A change of the bank details or the payment method clears `bankVerified`, a change of the NIT, `legalName`, `isrRegime`, `isrWithholdingMode`, `isrPaidDirectly` or `vatRegime` clears `fiscalVerified` (the tax fields and the legal name since 2026-11-24), unless the same change sets the mark (BR-SUP-009); setting it again in that change is switching it back on, so it starts a round, even when the field that cleared it is the legal name (a legal name change alone is saved in place, the mark cleared). The dialog switches the mark off when one of those fields changes and says why; a person who checked again switches it back on, and the warning that the change restarts approval shows. The dialog says before saving when the change will restart approval. **Slice T-SUP** (designed 2026-12-08): `origin` is fixed (E3, `UNKNOWN_FIELD`, as `code` and `status`); a change of `country` or `foreignTaxId` is sensitive and clears "perfil fiscal verificado", as a NIT change does (BR-SUP-001 and BR-SUP-009, widened by the user 2026-12-08); the checks of UC-SUP-003 E2 to E4 on the country, the identifiers, `NO_APLICA` and the payables account are made against the stored origin on the locked row; `isrRegime` and `vatRegime` cannot be `null`.


**Revision 14b-5** (2026-12-11; BR-PAY-042, BR-SUP-001 as widened, conflict 3 of the 14-rest list): a change of `bankCode` is a bank detail like `bankName`: it starts a new round and clears "datos bancarios verificados" (BR-SUP-009).
| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Editar" on the supplier's page, changes, "Guardar" |

**Preconditions:** Permissions `supplier.read` and `supplier.update`.

**Postconditions (Success):** The supplier changed, `version` one higher; when a round starts, status PENDIENTE_VALIDACION and a new `OPEN` round with the editor's `SUBMIT`; an `audit_event` `supplier.update` with the code and the changed fields before and after, and `restartsApproval` true or false.

**Rules:** BR-SUP-001, BR-SUP-003, BR-SUP-007, BR-SUP-009, BR-SUP-010, BR-SUP-022, BR-APR-002, BR-APR-005

**Revision, slice 14a (2026-12-10):** The same check on `isrWithheldAccountId` (BR-SUP-010 as revised), TC-SUP-003-16; an invoice's payment posts the withholding to the role's account whatever the supplier names (BR-PAY-018).

**Prototype:** `bba37SupplierForm` L7629, `saveSupplier` L7616-7628 (every save restarts, BR-SUP-004 superseded). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the four tabs; changes fields; a sensitive change (a verification mark switched on among them) shows "Este cambio envía el proveedor a revisión de nuevo"; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/suppliers/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-SUP-003 step 3 |
| 4 | System | In one transaction: locks the supplier where the id and the version match; decides whether a round starts; clears the marks of BR-SUP-009; updates the supplier (status PENDIENTE_VALIDACION when a round starts); calls `Approvals.submit` or, during an open round, `Approvals.recordEdit`; inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se guardó el proveedor." or "Se guardó el proveedor y quedó pendiente de revisión." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the supplier, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body, NIT used, unusable reference** (at Step 3) [api] `VALIDATION_FAILED` (BR-SUP-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-003 E2 to E4; `code` and `status` give `UNKNOWN_FIELD`; `legalName` and `nit` cannot be `null` (`REQUIRED`); the other texts and references accept `null`. Since slice T-SUP: `origin` gives `UNKNOWN_FIELD`; `isrRegime` and `vatRegime` cannot be `null`; for an EXTERIOR supplier `foreignTaxId` and `country` cannot be `null` and `nit` must stay `null`, for a LOCAL one `nit` cannot be `null` and `foreignTaxId` must stay `null` (BR-SUP-022) |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: A sensitive change of a stopped supplier** (at Step 4) `SUP_STATUS_INVALID` (BR-SUP-001, BR-SUP-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is INACTIVO or BLOQUEADO and the change touches a field of BR-SUP-001. Answers `409` with `params.status`; nothing changes. A stopped supplier comes back only through UC-SUP-009, with `supplier.block`; a change that started a round would take it out of its stop without that permission (security review of 2026-11-21). Other changes are saved in place |
| 2 | Web | The dialog says the supplier must be reactivated first |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the supplier as it is: same `version`, no round, no `EDIT` step, no `audit_event`. The `If-Match` check still applies |

**A2: Resubmit a rejected supplier** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a RECHAZADO supplier, "Corregir y reenviar" opens the dialog with the rejection's reason above the tabs |
| 2 | System | Any change starts round n + 1 (BR-SUP-001) |

#### API Endpoint

`PATCH /api/v1/suppliers/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "bankAccountNumber": "000-765432-1" }
```

**Sample Response** `200`, `ETag: "4"`: the supplier with `status` `PENDIENTE_VALIDACION`, `bankVerified` false, `round` `{ "number": 2, "status": "OPEN", "submittedBy": "<the caller>", "validatedBy": null }`.

**Error codes:** `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-004-01 | Sensitive change on screen | An active supplier of the second demo company | Change its account number; the dialog warns; "Guardar" | "Pendiente de revisión"; the history shows round 2 opened by the assistant | "Datos bancarios verificados" unmarked | e2e |
| TC-SUP-004-02 | A change in place | An active supplier, round 1 approved | `{ "phone": "2222-0000", "products": "Papel" }` | `200`, `version` +1, still ACTIVO | Round 1 unchanged, no new step; `audit_event` `supplier.update` with `restartsApproval` false | api |
| TC-SUP-004-03 | Each sensitive field restarts | An active supplier per field | Each of the eight fields of BR-SUP-001 before 2026-11-23 (NIT, the four bank details, payment method, credit limit and days) changed alone; the other six are TC-SUP-004-12 | `200`, PENDIENTE_VALIDACION, round 2 `OPEN`, round 1 still `APPROVED` | `restartsApproval` true; `round.submittedBy` the editor | api |
| TC-SUP-004-04 | Marks cleared | An active supplier with both marks | Change `bankName`; change `nit`; change `nit` with `"fiscalVerified": true` | `bankVerified` false; `fiscalVerified` false; `fiscalVerified` true | BR-SUP-009 | api |
| TC-SUP-004-05 | Edit during a round binds the editor | A supplier under review, submitted by A | B changes `phone`; then B validates (UC-SUP-005) | `200` in place, round unchanged; then `422 APR_SEGREGATION_OF_DUTIES` with `params.role` `EDITOR` | The round holds SUBMIT by A and EDIT by B | api |
| TC-SUP-004-06 | Sensitive change during a round | A supplier awaiting approval (round 1 validated) | Change `creditDays` | `200`, PENDIENTE_VALIDACION, round 1 `SUPERSEDED`, round 2 `OPEN` | The validator of round 1 may validate round 2 if they did not submit it | api |
| TC-SUP-004-07 | Rejected supplier resubmitted | A rejected supplier | `{ "description": "Corregido" }` | `200`, PENDIENTE_VALIDACION, round 2 `OPEN` | `restartsApproval` true | api |
| TC-SUP-004-08 | Stale and missing `If-Match` | A supplier at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Supplier unchanged; no audit event | api |
| TC-SUP-004-09 | Nothing changes | A supplier at version 1 | `{}`; the stored phone again | `200`, `version` 1 | No audit event, no step | api |
| TC-SUP-004-10 | Not found, code and status refused | A supplier of tenant A | `PATCH` as a user of B; `{ "code": "PRV-2026-000009" }`; `{ "status": "ACTIVO" }` | `404`; `400` with `UNKNOWN_FIELD` twice | A's supplier unchanged | api |
| TC-SUP-004-11 | A stopped supplier keeps its stop | An inactive and a blocked supplier | Change `bankAccountNumber`; change `phone` | `409 SUP_STATUS_INVALID` with `params.status`; then `200`, still stopped | Only UC-SUP-009 lifts a stop | api |
| TC-SUP-004-12 | Each tax field and account restarts | An active supplier per field; the roles `SUPPLIERS` and `VAT_CREDIT` named | Each of `isrRegime`, `vatRegime`, `isrWithholdingMode`, `isrPaidDirectly`, `payablesAccountId` (an account beside the role's), `vatCreditAccountId` (the role's own account, since 2026-11-24 the only one allowed) changed alone; then `debitAccountId` | `200`, PENDIENTE_VALIDACION, round 2 `OPEN`, round 1 still `APPROVED`, each; the debit account `200` still ACTIVO | `restartsApproval` true for the six; the fields added to BR-SUP-001 on 2026-11-23 | api |
| TC-SUP-004-13 | A verification mark switched on restarts, switched off does not | Active suppliers with both marks; a supplier under review with `bankVerified` false; an inactive supplier with `bankVerified` true | For each mark: `false` (in place), then `true`; `"bankVerified": true` on the one under review; on the inactive one `"bankVerified": false`, then `true` | Off: `200`, still ACTIVO, round 1; on: `200`, PENDIENTE_VALIDACION, round 2 `OPEN` submitted by the editor; under review: round 2; inactive: `200` still INACTIVO, then `409 SUP_STATUS_INVALID` with `params.status` | `restartsApproval` true for each switch on; BR-SUP-001 as revised 2026-11-24 | api |
| TC-SUP-004-14 | A tax field clears the fiscal mark | Active suppliers with `fiscalVerified` true | Each of `isrRegime`, `isrWithholdingMode`, `isrPaidDirectly`, `vatRegime` changed alone; each with `"fiscalVerified": true` in the same change; `creditDays` | `fiscalVerified` false and PENDIENTE_VALIDACION; `fiscalVerified` true and PENDIENTE_VALIDACION; `fiscalVerified` true | BR-SUP-009 as revised 2026-11-24 | api |
| TC-SUP-004-15 | The legal name clears the fiscal mark in place | Active suppliers with `fiscalVerified` true | `legalName` changed; `legalName` with `"fiscalVerified": true`; `tradeName` changed | `200` still ACTIVO, round 1, `fiscalVerified` false, `restartsApproval` false; `200` PENDIENTE_VALIDACION, round 2, `fiscalVerified` true; `200`, `fiscalVerified` true | BR-SUP-009 as revised 2026-11-24 | api |
| TC-SUP-004-16 | The origin never changes, the country and the foreign tax id restart (E3, BR-SUP-022, BR-SUP-001, BR-SUP-009; slice T-SUP) | An active EXTERIOR supplier with `fiscalVerified` true; an active LOCAL one | `origin` on each; EXTERIOR: `nit`, `foreignTaxId` null, `country` `GT`, then `country` `MX` alone, then `foreignTaxId` another's; LOCAL: `nit` null, `foreignTaxId`, `vatRegime` `NO_APLICA` | `400` `UNKNOWN_FIELD` on `origin`; `400` `NOT_ALLOWED_VALUE`, `REQUIRED`, `NOT_ALLOWED_VALUE`; `200` PENDIENTE_VALIDACION, round 2, `fiscalVerified` false; `400` `NOT_UNIQUE`; `400` `REQUIRED`, `NOT_ALLOWED_VALUE`, `NOT_ALLOWED_VALUE` | `restartsApproval` true for the country | api |

### UC-SUP-005: Validate a supplier

**Goal:** The reviewer confirms that a requested supplier is complete and sends it for final approval.

**Description:** Moves a supplier from PENDIENTE_VALIDACION to PENDIENTE_APROBACION when it is qualified (BR-SUP-006) and the reviewer neither submitted nor edited the round (BR-APR-002).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer |
| Trigger | "Validar" on the supplier's page, then confirms |

**Preconditions:** Permissions `supplier.read` and `supplier.review`; the supplier is PENDIENTE_VALIDACION.

**Postconditions (Success):** Status PENDIENTE_APROBACION; the round's `VALIDATE` step by the reviewer; `version` one higher; an `audit_event` `supplier.validate`.

**Rules:** BR-SUP-003, BR-SUP-006, BR-APR-002, BR-APR-005

**Prototype:** `bba21Validate` L6828, `qualify27` L6825. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Validar"; a confirmation lists the marks and the accounts the supplier will use; confirms |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/validate` with `If-Match` |
| 3 | System | Locks the supplier where the id and the version match; checks it is PENDIENTE_VALIDACION and qualified |
| 4 | System | In one transaction: adds the `VALIDATE` step (`Approvals.validate`, which applies BR-APR-002), sets PENDIENTE_APROBACION, inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se validó el proveedor." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.review` |

**E2: Not qualified** (at Step 3) `SUP_NOT_QUALIFIED` (BR-SUP-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.missing`, a list of `FISCAL_VERIFIED`, `LEGAL_DOCS`, `DUE_DILIGENCE`, `CONFLICT_OF_INTEREST`, `BANK_VERIFIED` (only for TRANSFERENCIA, ACH, ELECTRONICO), `DEBIT_ACCOUNT` (only when the usual purchase is not INVENTARIO) |
| 2 | Web | Says what is missing; the reviewer can reject it or the assistant complete it |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reviewer submitted the round or edited the supplier during it. Answers `422` with `params.step` `VALIDATE` and `params.role` `SUBMITTER` or `EDITOR`; nothing changes |
| 2 | Web | "Validar" was already disabled with the reason; the answer is shown if it was not |

**E4: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is not PENDIENTE_VALIDACION. Answers `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |
| 2 | Web | On `412` reloads the supplier and asks again |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/validate`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the supplier with `status` `PENDIENTE_APROBACION` and `round.validatedBy` the caller.

**Error codes:** `SUP_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `SUP_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-005-01 | Validate on screen | A qualified supplier of the second demo company requested by the assistant | The reviewer opens it from "Por revisar", "Validar", confirms | The notice; "Pendiente de aprobación"; the history shows the validation | The supplier leaves "Por revisar" | e2e |
| TC-SUP-005-02 | Validated | A qualified supplier requested by A | B validates | `200`, PENDIENTE_APROBACION, `version` +1 | Round 1 has SUBMIT by A and VALIDATE by B; `audit_event` `supplier.validate` | api |
| TC-SUP-005-03 | Not qualified | A supplier paid by transfer, no marks, usual purchase GASTO, no debit account | Validate | `422 SUP_NOT_QUALIFIED` | `params.missing` holds the six codes; with CHEQUE and INVENTARIO, four | api |
| TC-SUP-005-04 | Submitter cannot validate | A supplier requested by the administrator | The administrator validates | `422 APR_SEGREGATION_OF_DUTIES`, `params.role` `SUBMITTER` | Nothing changed | api |
| TC-SUP-005-05 | Wrong status | An active supplier | Validate | `409 SUP_STATUS_INVALID`, `params.status` `ACTIVO` | | api |
| TC-SUP-005-06 | Stale version, no permission, not found | A supplier under review | `If-Match: "0"`; as the assistant; another tenant's id | `412`; `403` with `supplier.review`; `404` | | api |
| TC-SUP-005-07 | The database keeps the order and the segregation | As the owner role | A `VALIDATE` step by the submitter; an `APPROVE` before any `VALIDATE`; a second `VALIDATE`; a step on a closed round | The database refuses each | BR-APR-002 holds without the application (ADR-0017) | api |

### UC-SUP-006: Approve a supplier

**Goal:** The logistics manager gives final approval, so purchases may use the supplier.

**Description:** Moves a supplier from PENDIENTE_APROBACION to ACTIVO when the approver is none of the round's submitter, its editors or its validator (BR-APR-002). The round closes as `APPROVED`.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Aprobar" on the supplier's page, then confirms |

**Preconditions:** Permissions `supplier.read` and `supplier.approve`; the supplier is PENDIENTE_APROBACION.

**Postconditions (Success):** Status ACTIVO; the round `APPROVED` with the `APPROVE` step by the approver; `version` one higher; an `audit_event` `supplier.approve`.

**Rules:** BR-SUP-003, BR-SUP-006, BR-APR-002, BR-APR-005

**Prototype:** `bba21Approve` L6829. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar", confirms |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/approve` with `If-Match` |
| 3 | System | Locks the supplier where the id and the version match; checks it is PENDIENTE_APROBACION and still qualified (BR-SUP-006) |
| 4 | System | In one transaction: adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002 and closes the round), sets ACTIVO, inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se aprobó el proveedor. Ya puede usarse en compras." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.approve` |

**E2: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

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

**E5: No longer qualified** (at Step 3) `SUP_NOT_QUALIFIED` (BR-SUP-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier fails BR-SUP-006 now, though it passed at validation: a mark was switched off in place during the round, or "perfil fiscal verificado" was cleared by a change of the legal name. Answers `422` with `params.missing` as UC-SUP-005 E2, before the step is written; nothing changes and the round stays open (security review of 7a, L2) |
| 2 | Web | Says what is missing; the approver can reject it, or the assistant correct it (switching a mark on again starts a new round) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the supplier with `status` `ACTIVO` and `round.status` `APPROVED`.

**Error codes:** `SUP_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `SUP_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-006-01 | Approve on screen | A supplier of the second demo company requested by the assistant and validated by the reviewer | The logistics manager opens it from "Por aprobar", "Aprobar", confirms | The notice; "Activo" | The history shows three steps by three people | e2e |
| TC-SUP-006-02 | Approved | Requested by A, validated by B | C approves | `200`, ACTIVO | Round `APPROVED`, `closedAt` set; `audit_event` `supplier.approve` | api |
| TC-SUP-006-03 | Three people | Requested by A, validated by B | A approves; B approves; an editor E of the round approves | `422 APR_SEGREGATION_OF_DUTIES` with `SUBMITTER`, `VALIDATOR`, `EDITOR` | The administrator is bound too | api |
| TC-SUP-006-04 | Wrong status | A supplier under review | Approve | `409 SUP_STATUS_INVALID` | | api |
| TC-SUP-006-05 | Stale version, no permission | A supplier awaiting approval | `If-Match: "0"`; as the reviewer | `412`; `403` with `supplier.approve` | | api |
| TC-SUP-006-07 | Qualification checked again | Suppliers validated by B; then the assistant switches `fiscalVerified` off, changes the legal name, or switches `dueDiligenceDone` off (each in place) | C approves each | `422 SUP_NOT_QUALIFIED` with `params.missing` starting `FISCAL_VERIFIED`, `FISCAL_VERIFIED`, `DUE_DILIGENCE` | The round stays `OPEN`, no `APPROVE` step, no `audit_event` `supplier.approve` | api |
| TC-SUP-006-06 | The database keeps ACTIVO behind approval | As the owner role | Set a supplier under review to ACTIVO; set one awaiting approval to ACTIVO while its round is `OPEN` | The database refuses each | BR-SUP-003 holds without the application | api |

### UC-SUP-007: Reject a supplier

**Goal:** The reviewer or the approver turns a request down, with the reason, so it can be corrected.

**Description:** Moves a supplier under review or awaiting approval to RECHAZADO with a reason, closing the round as `REJECTED`. Under review it needs `supplier.review`, awaiting approval `supplier.approve` (the permission of the step it replaces). The person who submitted or edited the round cannot reject it either (BR-APR-002). A rejected supplier is resubmitted by changing it (UC-SUP-004 A2).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer or logistics manager |
| Trigger | "Rechazar" on the supplier's page, writes the reason, confirms |

**Preconditions:** Permission `supplier.read`, and `supplier.review` or `supplier.approve` by the status; the supplier is PENDIENTE_VALIDACION or PENDIENTE_APROBACION.

**Postconditions (Success):** Status RECHAZADO; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `supplier.reject` (WARNING) with the reason.

**Rules:** BR-SUP-003, BR-APR-002, BR-APR-005

**Prototype:** `reject27` L6830-6832. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar" opens a dialog with "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the reason; locks the supplier where the id and the version match; checks the status and the permission of that status |
| 4 | System | In one transaction: adds the `REJECT` step (`Approvals.reject`, which applies BR-APR-002 and closes the round), sets RECHAZADO, inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se rechazó el proveedor."; the page shows the reason |

#### Error Flows

**E1: No permission for the step** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `supplier.review` nor `supplier.approve`: `403` with `params.permission` `supplier.review`, before the supplier is read, so its existence and status do not show. Under review without `supplier.review`, or awaiting approval without `supplier.approve`: `403` naming the one missing. The endpoint is open to any session; this check is the use case's, since the permission depends on the status |

**E2: No reason** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, blank or `null`: `REQUIRED`; over 500 characters: `TOO_LONG` |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The rejecter submitted or edited the round: `422` with `params.step` `REJECT` |

**E4: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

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

`POST /api/v1/suppliers/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. Access: any session, the permission checked by status (E1).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "Falta la constancia del RTU actualizada." }
```

**Sample Response** `200`, `ETag: "3"`: the supplier with `status` `RECHAZADO` and `round.status` `REJECTED`.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `SUP_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-007-01 | Reject and resubmit on screen | A supplier of the second demo company under review | The reviewer rejects with a reason; the assistant opens it, "Corregir y reenviar", saves | "Rechazado" with the reason; then "Pendiente de revisión" | The history shows rounds 1 (rejected, with the reason) and 2 | e2e |
| TC-SUP-007-02 | Rejected at review | Requested by A | B (`supplier.review`) rejects with a reason | `200`, RECHAZADO | Round `REJECTED` with the reason; `audit_event` `supplier.reject` WARNING with the reason | api |
| TC-SUP-007-03 | Rejected at approval | Validated by B | C (`supplier.approve`) rejects | `200`, RECHAZADO | | api |
| TC-SUP-007-04 | Permission by status | Under review; awaiting approval; a reader with `supplier.read` only | The reader rejects the first and a random id; the logistics manager (no `supplier.review`) rejects the first; the reviewer (no `supplier.approve`) the second | `403` for the reader both times (no `404`); then `403` with `params.permission` `supplier.review`, then `supplier.approve` | Nothing changed | api |
| TC-SUP-007-05 | No reason, own request | Under review, requested by A | `{}`; `{ "reason": "  " }`; A rejects with a reason | `400 VALIDATION_FAILED` with `REQUIRED` twice; `422 APR_SEGREGATION_OF_DUTIES` | | api |
| TC-SUP-007-06 | Wrong status, stale version | An active supplier; one under review at version 1 | Reject the first; the second with `If-Match: "0"` | `409 SUP_STATUS_INVALID`; `412 VERSION_CONFLICT` | | api |

### UC-SUP-008: Deactivate or block a supplier

**Goal:** The logistics manager stops a supplier from being used: for no further purchases (INACTIVO) or because of a concern (BLOQUEADO).

**Description:** Moves an ACTIVO supplier to INACTIVO or BLOQUEADO with a required reason; the supplier keeps its data and history. A supplier with an outstanding payables balance cannot be stopped (BR-SUP-002): built with increment 6c-1 (E5), when supplier invoices exist (UC-PAY-003). `partners` cannot read the payables (they are `purchasing`'s, a module above it), so it declares `partners.api.SupplierHolds` and `purchasing` implements it from its stored `supplier_balance`, the pattern of `ledger.api.AccountHolds` (BR-TRE-007). The stop locks the supplier's row, as an invoice does (UC-PAY-003), so the two never cross. **Slice T-SUP** (designed 2026-12-08, the user's answer 2.9 a): a supplier with open orders cannot be stopped either (E6), asked through `SupplierHolds.openOrders` after the balance; open imports join with slice 16. **User decision 2026-12-08:** an invoice of its orders whose differences were rejected holds it too, as a waiting one does, until it is compared again or discarded (BR-SUP-002 as revised).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Inactivar o bloquear" on an active supplier's page |

**Preconditions:** Permissions `supplier.read` and `supplier.block`; the supplier is ACTIVO.

**Postconditions (Success):** Status INACTIVO or BLOQUEADO; `stopReason`, `stoppedAt`, `stoppedBy` set; `version` one higher; an `audit_event` `supplier.deactivate` (WARNING) with the status and the reason.

**Rules:** BR-SUP-002, BR-SUP-003, BR-APR-005

**Prototype:** `toggle` L5919-5927, `bba19ToggleSupplier` L6388. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Inactivar o bloquear" opens a dialog: "Inactivo · no permite nuevas compras" or "Bloqueado · revisión o riesgo", and "Motivo" (required); confirms with "Inactivar" or "Bloquear" |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/deactivate` with `{ "status": "INACTIVO" or "BLOQUEADO", "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the supplier where the id and the version match; checks it is ACTIVO; asks `SupplierHolds` for its payables balance (E5, increment 6c-1), then for its open orders (E6, slice T-SUP) |
| 4 | System | In one transaction: sets the status and the stop fields, inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se inactivó el proveedor." or "Se bloqueó el proveedor." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.block` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` missing or not INACTIVO or BLOQUEADO: `REQUIRED` or `NOT_ALLOWED_VALUE`; `reason` missing or blank: `REQUIRED`; over 500: `TOO_LONG` |

**E3: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not ACTIVO. Answers `409` with `params.status` |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E5: Open payables** (at Step 3) `SUP_HAS_BALANCE` (BR-SUP-002), increment 6c-1

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier's payables balance (`partners.api.SupplierHolds`, implemented by `purchasing` from `supplier_balance`) is above 0, read while the supplier's row is locked. Answers `409` with `params.balance` (cents); nothing changes and no `audit_event` is written |
| 2 | Web | Says the supplier cannot be stopped while it has a balance in Cuentas por pagar, with the balance formatted |

Its test case is TC-PAY-003-25, written under UC-PAY-003: the test lives in `purchasing`, which implements `SupplierHolds` (a `partners` test cannot reach a module above it).

**E6: Open orders** (at Step 3) `SUP_HAS_OPEN_ORDERS` (BR-SUP-002), slice T-SUP

**E7: Open import files** (at Step 3, slice 16c) `SUP_HAS_OPEN_IMPORTS` (BR-SUP-002), `409`, `params.imports`: the supplier has import files `ABIERTO` or `CIERRE_SOLICITADO`; asked of `purchasing` with the open orders, in the same read under the supplier's lock. TC-SUP-008-70.

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier's balance is 0 but `purchasing` holds open orders of it, read while the supplier's row is locked (`SupplierHolds.openOrders`): orders in BORRADOR, PENDIENTE_REVISION or PENDIENTE_AUTORIZACION, orders APROBADA with a pending amount above 0, orders with a pending revision, and invoices of its orders neither posted nor discarded: waiting for the authorisation of their differences (BR-PAY-021) or with their differences rejected (DIFERENCIA_RECHAZADA, BR-PAY-022), until compared again or discarded (BR-PAY-023; user decision 2026-12-08). Answers `409` with `params.orders` (how many orders) and `params.waitingInvoices` (how many such invoices); nothing changes, no `audit_event`. INACTIVO and BLOQUEADO alike |
| 2 | Web | "El proveedor tiene {orders} órdenes de compra abiertas y {waitingInvoices} facturas por autorizar o con diferencia rechazada: no se puede inactivar ni bloquear mientras las tenga." Each part only when above 0, singular for 1 ("1 orden de compra abierta", "1 factura por autorizar o con diferencia rechazada", "mientras la tenga" when the total is 1); the sentence is built by `openWorkMessage` in `supplier-rules.ts` |

Its tests live in `purchasing` too (TC-SUP-008-05, written with stage 2 of slice T-SUP; TC-SUP-008-06, the rejected invoice, user decision 2026-12-08).

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/deactivate`: synchronous. **`If-Match` required.** Body `{ "status": "INACTIVO" | "BLOQUEADO", "reason": "…" }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "status": "BLOQUEADO", "reason": "Reclamo por entregas incompletas en revisión." }
```

**Sample Response** `200`, `ETag: "4"`: the supplier with `status` `BLOQUEADO`, `stopReason` the reason, `stoppedBy` the caller.

**Error codes:** `VALIDATION_FAILED` (400), `SUP_STATUS_INVALID` (409), `SUP_HAS_BALANCE` (409, increment 6c-1), `SUP_HAS_OPEN_ORDERS` (409, slice T-SUP), `SUP_HAS_OPEN_IMPORTS` (409, slice 16c), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

E5 is tested by TC-PAY-003-25 (`UseCase-PAY.md`).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-008-01 | Block on screen | An active supplier of the second demo company | The logistics manager blocks it with a reason | The notice; "Bloqueado" and the reason on the page | "Reactivar" offered | e2e |
| TC-SUP-008-02 | Deactivated and blocked | Two active suppliers | `INACTIVO` with a reason; `BLOQUEADO` with a reason | `200` each | Stop fields set; `audit_event` `supplier.deactivate` WARNING with status and reason | api |
| TC-SUP-008-03 | Invalid body, wrong status | An active supplier; one under review | `{ "status": "BAJA" }`; `{ "status": "INACTIVO" }`; the second with a valid body | `400` with `NOT_ALLOWED_VALUE` and `REQUIRED`; `409 SUP_STATUS_INVALID` | | api |
| TC-SUP-008-04 | Stale version, no permission, not found | An active supplier | `If-Match: "0"`; as the reviewer; another tenant's id | `412`; `403` with `supplier.block`; `404` | | api |
| TC-SUP-008-70 | An open import file keeps its supplier from stopping (E7, BR-SUP-002; slice 16c; in `purchasing`) | A supplier from abroad with an `ABIERTO` import file | `INACTIVO` and `BLOQUEADO` | `409 SUP_HAS_OPEN_IMPORTS` with `params.imports` 1 | — | api |
| TC-SUP-008-05 | Open orders keep a supplier from stopping (E6, BR-SUP-002; slice T-SUP; in `purchasing`) | Active suppliers with no balance: one with a draft order; one with an approved order not invoiced; one whose order is wholly billed by an invoice waiting for the authorisation of its differences; one whose order is wholly billed by an invoice whose difference was rejected, with a revision pending; one whose only order was rejected at its review | `INACTIVO` and `BLOQUEADO` for each | `409 SUP_HAS_OPEN_ORDERS` with `params.orders` and `params.waitingInvoices` (1 and 0; 1 and 0; 0 and 1; 1 and 1, the rejected invoice counted since 2026-12-08) for the first four; `200` for the last | Nothing changes and no event on a refusal; a posted invoice would answer `SUP_HAS_BALANCE` first (E5) | api |
| TC-SUP-008-06 | A rejected invoice keeps its supplier from stopping until it is discarded (E6, BR-SUP-002 as revised by the user 2026-12-08; in `purchasing`) | An active supplier with no balance whose approved order is wholly billed by an invoice whose difference was rejected, no revision proposed | `INACTIVO` and `BLOQUEADO`; then the invoice discarded and both again; then the order cancelled and `INACTIVO` | `409 SUP_HAS_OPEN_ORDERS` with 0 and 1; after the discard `409` with 1 and 0 (the order it billed is open again); after the cancel `200` | The invoice `DIFERENCIA_RECHAZADA` before; no event on a refusal | api |

### UC-SUP-009: Reactivate a supplier

**Goal:** The logistics manager returns a stopped supplier to use.

**Description:** An INACTIVO supplier becomes ACTIVO at once. A BLOQUEADO supplier goes back through approval: a new round with the manager as submitter, status PENDIENTE_VALIDACION (BR-SUP-005). The stop fields are cleared either way.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Reactivar" on a stopped supplier's page, then confirms |

**Preconditions:** Permissions `supplier.read` and `supplier.block`; the supplier is INACTIVO or BLOQUEADO.

**Postconditions (Success):** ACTIVO (from INACTIVO) or PENDIENTE_VALIDACION with a new `OPEN` round (from BLOQUEADO); stop fields `null`; `version` one higher; an `audit_event` `supplier.reactivate` with the old and new status.

**Rules:** BR-SUP-003, BR-SUP-005, BR-APR-005

**Prototype:** `toggle` L5928-5929. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Reactivar"; for a blocked supplier the confirmation says it goes to review first; confirms |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/reactivate` with `If-Match` |
| 3 | System | Locks the supplier where the id and the version match; checks it is INACTIVO or BLOQUEADO |
| 4 | System | In one transaction: sets ACTIVO, or PENDIENTE_VALIDACION with `Approvals.submit`; clears the stop fields; inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se reactivó el proveedor." or "El proveedor quedó pendiente de revisión." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.block` |

**E2: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not INACTIVO nor BLOQUEADO (a pending or rejected supplier is not reactivated: it goes through its round). Answers `409` with `params.status` |

**E3: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/reactivate`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "5"`: the supplier with `status` `ACTIVO`, or `PENDIENTE_VALIDACION` with `round` `{ "number": 2, "status": "OPEN", … }`.

**Error codes:** `SUP_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-009-01 | Reactivate a blocked supplier on screen | A blocked supplier of the second demo company | The logistics manager "Reactivar", confirms | "Pendiente de revisión"; the history shows a new round submitted by the manager | The stop reason no longer shows | e2e |
| TC-SUP-009-02 | From INACTIVO at once | An inactive supplier | Reactivate | `200`, ACTIVO | Stop fields `null`; no new round; `audit_event` `supplier.reactivate` | api |
| TC-SUP-009-03 | From BLOQUEADO through approval | A blocked supplier | Reactivate as C; then C validates | `200`, PENDIENTE_VALIDACION, round 2 `OPEN` submitted by C; then `422 APR_SEGREGATION_OF_DUTIES` | Round 1 still `APPROVED` | api |
| TC-SUP-009-04 | Wrong status | A supplier under review; a rejected one; an active one | Reactivate each | `409 SUP_STATUS_INVALID` each | | api |
| TC-SUP-009-05 | Stale version, no permission, not found | An inactive supplier | `If-Match: "0"`; as the assistant; another tenant's id | `412`; `403` with `supplier.block`; `404` | | api |

### The employee record (UC-SUP-010..015)

Slice 14b stage 4 (gap G-15; the 14-rest list's build stage 4, taken under the user's standing decision of 2026-12-11): the company's employees as payees, distinct from the suppliers and the customers, each with its bank details verified by another person than whoever last set them (BR-SUP-023). Payroll (slice 20) and a payment to an employee (14c-2) build on it through `partners.api.Employees` (`find`, `byIds`, `share` `FOR SHARE`, `lock` `FOR NO KEY UPDATE`; the read model carries the code, name, CUI, NIT, status, bank code and name, account number and type, and `bankVerified`, exactly what `20-21-v231.md`, "Prerequisite", asks). Package `partners.emp`, OpenAPI tag `SUP`. The customer segment `EMPLEADO` and its `employeeCode` (T-AR, BR-CLI-013) are a customer's, not this record; the company's payroll code lives on payroll's own table (slice 20).

**The employee's shape** (`EmployeeResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `code` | `EMP-YYYY-NNNNNN` (BR-NUM-002) |
| `name` | 1 to 200 characters, one line |
| `cui` | The DPI's 13 digits |
| `nit` | Digits and an optional final `K`, without leading zeros (BR-SUP-007's format); `null` when not given |
| `status` | `ACTIVO` or `INACTIVO` |
| `statusReason`, `statusChangedAt`, `statusChangedBy` | The last change of status: why, when and by whom; `null` while it never changed |
| `bankCode` | `null` until slice 14b-5 brings the list of banks |
| `bankName`, `bankAccountType`, `bankAccountNumber` | Up to 80 characters; `MONETARIA` or `AHORRO`; up to 40 characters. All three or none. `bankAccountNumber` whole only for a holder of `employee.update` or `employee.verify`; for `employee.read` alone `****` and its last four characters, masked by the server in every answer (BR-SUP-023, 2026-12-11) |
| `bankDetailsSetBy`, `bankDetailsSetAt` | Whoever last set or changed the bank details, and when (stamped by the database from the writer); `null` while there are none |
| `bankVerified`, `bankVerifiedBy`, `bankVerifiedAt` | BR-SUP-023: verified by another person than `bankDetailsSetBy` and than the linked `user`; cleared by any change of the details or of the linked `user` |
| `user` | `{ id, name }`: the company user who is this employee (one employee per user), or `null` |

The request body of UC-SUP-012 and UC-SUP-013 holds `name`, `cui`, `nit`, `bankName`, `bankAccountType`, `bankAccountNumber` and `userId`; `cui` accepts spaces and hyphens between its digits and `nit` punctuation and leading zeros, both stored normalised.

**Counts:** the list's `total` is a `count(*)` over the company's employees with the same filters (hundreds of rows per company; the payroll of the launch tenant is under 200 people), no counter.

### UC-SUP-010: List employees

**Goal:** See the company's employees, find one by code, name, CUI or NIT, and those whose bank details wait for verification.

**Description:** A paged list of the company's employees (BR-SUP-023), sorted by code by default, with the filters `q` (a contains-search, accents and case ignored, over the code and the name; over the CUI when `q` holds digits and over the NIT, normalised), `status` (repeatable) and `bankVerified`. Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Reader (`employee.read`) |
| Trigger | The menu entry "Empleados" (group "Nómina") |

**Preconditions:** Permission `employee.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-SUP-023, BR-APR-005

**Prototype:** V231 has no employee master (its payroll tab "Expedientes", `btPeoplePanel` L12685, lists a fixed demo roster, `BT_EMPLOYEES` L12597; its partner kind `EM` reads `ENT.employees`, L17134). Deliberate: a record of our own with the fields payroll needs (UC-SUP-010..015 note above).

**Counts:** `total`, a measured `count(*)` (above).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/employees?q=&status=&bankVerified=&page=&size=&sort=` |
| 2 | System | Runs the checks of "Every authenticated request"; parses the list parameters |
| 3 | System | Reads the page of the tenant's employees, `size + 1` rows, and the total |
| 4 | System | Answers `200` with `{ items, page: { size, hasNext, total } }` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `q` sent twice, over 50 characters or with a control character, a `status` outside its set, `bankVerified` other than `true` or `false` or sent twice: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field other than `code` and `name`: `400 SORT_FIELD_INVALID`; `size` outside 1..200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: No employee matches** (at Step 3): `200` with an empty `items` and `total` 0.

#### API Endpoint

`GET /api/v1/employees`: synchronous, offset paging (`page`, `size` up to 200, default 50). Sort: `code` (default, ascending) or `name`, with `-` for descending; the id breaks a tie. Filters: `q`, `status` (repeatable), `bankVerified`.

```json
{ "items": [ { "id": "0193…", "code": "EMP-2026-000001", "name": "Colaborador demo 1", "cui": "1000000000101", "nit": null,
  "status": "ACTIVO", "bankName": "Banco demo", "bankAccountType": "MONETARIA", "bankAccountNumber": "0001234567",
  "bankVerified": false, "user": null, "version": 1, "…": "…" } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-010-01 | Default order, a tie and the total | Three employees, two with one name | `GET`; `sort=name`; `sort=-code`; `size=1` | `200` | By code ascending; the two of one name by id; descending; `hasNext` true and `total` 3 | api |
| TC-SUP-010-02 | The filters | Employees active and inactive, verified and not, with and without a NIT | `q` a name without its accents; `q` part of a CUI; `q` a NIT with a hyphen; `q` a code; `status=INACTIVO`; `bankVerified=true` | `200` | Each finds its own; `total` follows the filters | api |
| TC-SUP-010-03 | Invalid parameters | none | `sort=cui`; `status=X`; `bankVerified=si`; `q` twice; `foo=1`; `size=201` | `400` | `SORT_FIELD_INVALID`; `QUERY_PARAM_INVALID` with `params.param` `status`, `bankVerified`, `q`, `foo`; `PAGE_SIZE_INVALID` | api |
| TC-SUP-010-04 | Tenant isolation and permission | Employees in companies A and B | `GET` as a user of B; as a user without `employee.read` | `200` with B's only; `403` | A's do not show; `params.permission` `employee.read` | api |
| TC-SUP-010-05 | The list on screen | Demo company, the accountant signed in | Open "Nómina" > "Empleados"; search a demo employee | The demo employees with their state of verification; the one searched | Column "Verificación" reads "Verificada" or "Por verificar" | e2e |

---

### UC-SUP-011: See an employee

**Goal:** See one employee with its bank details, who set them and who verified them.

**Description:** The employee's shape (above). Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Reader (`employee.read`) |
| Trigger | A row of the list |

**Preconditions:** Permission `employee.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-SUP-023, BR-APR-005

**Prototype:** V231's "Abrir ficha" (`btShowEmployee` L12721) shows a fixed roster's masked DPI and account. Deliberate: the record's own page, the account shown whole to who changes or verifies it (the payee's details must be checked against the bank's), masked as V231's for a reader alone (BR-SUP-023, decided 2026-12-11).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/employees/{id}` |
| 2 | System | Runs the checks of "Every authenticated request"; reads the employee under RLS |
| 3 | System | Answers `200` with the employee and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id of another company, an unknown id or one that is not a UUID: `404` |

#### Alternative Flows

**A1: The linked user is gone from the company** (at Step 2): `user.name` is `null`, the id kept.

#### API Endpoint

`GET /api/v1/employees/{id}`: synchronous; `ETag` the version.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-011-01 | The employee, and the api other modules read | An employee with bank details and a linked user | `GET` as a reader | `200` | Every field of the shape, the account number masked (`****4567`); `ETag` `"1"`; `user.name` the user's; `bankDetailsSetBy` its creator; `partners.api.Employees` reads the number whole | api |
| TC-SUP-011-03 | The account number whole only for who changes or verifies it | An employee with bank details | `GET` the page and the list as a reader, as a holder of `employee.update`, as a holder of `employee.verify`; a status change by a holder of `employee.block` without either; a verification; a change of the number; an employee without details | `200` each | Masked `****` and the last four for the reader and in the status change's answer; whole for the other two, in the verification's and the change's answers; `null` without details | api |
| TC-SUP-011-02 | Not found and permission | Another company's employee | `GET` it; `GET /abc`; as a user without `employee.read` | `404`; `404`; `403` | | api |

---

### UC-SUP-012: Register an employee

**Goal:** Record an employee once, numbered `EMP`, so payroll and payments can name it.

**Description:** A holder of `employee.create` gives the name, the CUI, and optionally the NIT, the bank details and the company user who is the employee. The employee starts `ACTIVO`; its bank details, when given, are recorded as set by its creator and wait for another person's verification (UC-SUP-014, BR-SUP-023). Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`employee.create`) |
| Trigger | "Nuevo empleado" on the list |

**Preconditions:** Permission `employee.create`.

**Postconditions (Success):** An `employee` row `ACTIVO`, `version` 1, its number taken from `numbering` (`EMP`, the business date's year); `bankDetailsSetBy` the creator when the details are given; `bankVerified` false; an `audit_event` `employee.create` (INFO) with the fields, the account number masked to its last four characters.

**Rules:** BR-SUP-023, BR-NUM-002, BR-APR-005

**Prototype:** V231's "Nuevo empleado" (`btNewEmployeeDemo` L12724) saves nothing ("Demostración: no se guardan datos reales."); its fields there (salary, bonus, base client, shift, hire date) are payroll's (slice 20). Deliberate: the record is real here, with the CUI, the NIT and the bank details payroll pays to.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/employees` with `Idempotency-Key` and the body |
| 2 | System | Runs the checks of "Every authenticated request"; reads the body field by field |
| 3 | System | Checks the bank details are all three or none, the CUI unused among the company's employees, and the user a user of the company that no other employee names |
| 4 | System | Takes the next `EMP` number of the year; inserts the employee (the database stamps who set the bank details); writes the audit event |
| 5 | System | Answers `201` with the employee, `Location` and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.create` |

**E2: Invalid body** (at Steps 2-3) `VALIDATION_FAILED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `name` or `cui` missing (`REQUIRED`); `name` over 200 (`TOO_LONG`) or with a line break or control character, `cui` not 13 digits, `nit` not a NIT (`INVALID_FORMAT`); `bankAccountType` other than `MONETARIA` and `AHORRO` (`NOT_ALLOWED_VALUE`); one or two of the three bank details without the others (`REQUIRED` on each missing one); `userId` not a UUID (`INVALID_FORMAT`); any other field (`UNKNOWN_FIELD`). One answer `400` with every error; nothing written, no number taken |

**E3: Taken** (at Step 3) `VALIDATION_FAILED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The CUI is another employee's of the company: `NOT_UNIQUE` on `cui`; `userId` is not a user of the company: `REFERENCE_NOT_FOUND`; or another employee's user: `NOT_UNIQUE` on `userId`. `400`; nothing written (two requests at once: the unique index decides, the same answer) |

**E4: Idempotency** (at Step 1) [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As `API_CONVENTIONS.md`, section 8: the key with another body `422`; the first still running `409`; no key `400` |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer, `201` with the same employee; no second number.

**A2: No bank details** (at Step 3): the employee is recorded without them; `bankDetailsSetBy` stays `null` until a change sets them (UC-SUP-013).

#### API Endpoint

`POST /api/v1/employees`: synchronous. **`Idempotency-Key` required.**

```json
{ "name": "Colaborador demo 1", "cui": "1000 00000 0101", "nit": "1234567-8",
  "bankName": "Banco demo", "bankAccountType": "MONETARIA", "bankAccountNumber": "0001234567", "userId": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-012-01 | Registered, then the same request again | none | A full body; the same key and body again | `201` both | `EMP-YYYY-000001`, `ACTIVO`, `version` 1, `Location` and `ETag`; the CUI and NIT normalised; `bankDetailsSetBy` the creator, `bankVerified` false; one `audit_event` `employee.create` with the account number `****4567`; the replay the same id, the counter at 1 | api |
| TC-SUP-012-02 | Every field error at once | none | No `name`; `cui` of 12 digits; `nit` `12A`; `bankAccountType` `CORRIENTE`; only `bankName`; `foo` | `400 VALIDATION_FAILED` | Errors on `name`, `cui`, `nit`, `bankAccountType`, `bankAccountNumber` (`REQUIRED`), `foo`; nothing written, no number taken | api |
| TC-SUP-012-03 | Taken CUI and user | An employee with a CUI and a user | Another with that CUI; with an unknown `userId`; with the first's user; without bank details | `400` three times, then `201` | `NOT_UNIQUE` on `cui`; `REFERENCE_NOT_FOUND` and `NOT_UNIQUE` on `userId`; the last with no bank details and `bankDetailsSetBy` `null` | api |
| TC-SUP-012-04 | Registered on screen | Demo company, the accountant signed in | "Nuevo empleado", the fields, "Guardar" | The employee's page | Its `EMP` number; "Por verificar" | e2e |

---

### UC-SUP-013: Change an employee

**Goal:** Correct an employee's data; a change of its bank details waits for a new verification.

**Description:** A merge patch of the body's fields (`null` clears an optional one; the bank details are cleared all three at once). A change of any of the three bank details records the changer as whoever set them and clears their verification, in the database as well (BR-SUP-023), so an employee is never paid to details nobody else checked. A change of `userId` (a link, an unlink or a relink) clears the verification too (A3, 2026-12-11). An `INACTIVO` employee may be changed too. Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`employee.update`) |
| Trigger | "Editar" on the employee's page |

**Preconditions:** Permission `employee.update`; the version the client read.

**Postconditions (Success):** The fields changed, `version` + 1; on a change of the bank details `bankDetailsSetBy` and `bankDetailsSetAt` the changer and now, `bankVerified` false; on a change of `userId`, `bankVerified` false (who set the details kept); an `audit_event` `employee.update` (INFO) with the changed fields before and after (the account number masked) and `bankVerificationCleared`.

**Rules:** BR-SUP-023, BR-APR-005

**Prototype:** none in V231 (no edit of an employee; prototype inventory of slice 14b-4).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `PATCH /api/v1/employees/{id}` with `If-Match` and the changed fields |
| 2 | System | Runs the checks of "Every authenticated request"; reads the body |
| 3 | System | Locks the employee; checks the version; checks the merged bank details are all three or none, and a changed CUI or user as UC-SUP-012 does |
| 4 | System | Writes the changed fields (the database stamps the changer and clears the verification when a bank detail changed); writes the audit event |
| 5 | System | Answers `200` with the employee and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.update` |

**E2: Invalid body** (at Steps 2-3) `VALIDATION_FAILED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-012 E2; `name` or `cui` sent `null` (`REQUIRED`); a bank detail cleared or set so that the three are no longer all or none (`REQUIRED` on each missing one); `code`, `status` or a verification field (`UNKNOWN_FIELD`). `400`, nothing changed |

**E3: Taken** (at Step 3) `VALIDATION_FAILED` (BR-SUP-023): as UC-SUP-012 E3.

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

**A1: Nothing changes** (at Step 3): every sent value equals the stored one: `200` with the employee as it was, `version` unchanged, no audit event.

**A2: The bank details change** (at Step 4): verified or not before, they are unverified now and set by the changer; the employee's page asks another person's verification again.

**A3: The linked user changes** (at Step 4): a link, an unlink or a relink leaves the details unverified, written in the same update (the database refuses a change of `user_id` that keeps or sets the verification, BR-SUP-023, `V20261211120300`); a new verification comes from someone who is neither whoever last set them nor the linked user (UC-SUP-014 E5). Decided 2026-12-11 under the user's standing decision. A holder of `employee.update` and `employee.verify` who unlinks themselves may still verify the row while it stays unlinked; linking them back clears it again (the residual, recorded in the migration).

#### API Endpoint

`PATCH /api/v1/employees/{id}`: synchronous, merge patch. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-013-01 | A change of the bank details clears their verification | An employee verified by another person | Change the name; then the account number, by a third person | `200` both | The name alone keeps the verification; the account clears it, `bankDetailsSetBy` the third person, `version` 3; `audit_event` `employee.update` with the masked numbers and `bankVerificationCleared` true | api |
| TC-SUP-013-02 | The bank details all or none | An employee with bank details | `bankName` `null`; the three `null`; then the three again | `400`; `200`; `200` | `REQUIRED` on `bankName`; cleared with `bankDetailsSetBy` `null`; set again by the changer | api |
| TC-SUP-013-04 | A change of the linked user clears the verification | An employee verified by the finance manager; a user U with `employee.update` and `employee.verify` | Link U; verify as U, then as the manager; unlink as U; verify as U; link U again; verify as U | `200`, `422`, `200`, `200`, `200`, `200`, `422` | The link and the unlink leave `bankVerified` false with no verifier, `bankVerificationCleared` true; U refused with `params.reason` `self` while linked; the unlinked row verified by U is cleared again by the relink | api |
| TC-SUP-013-05 | The database clears the verification on a change of the linked user (`employee_guard`) | A verified employee and one waiting, details set by A | As the owner role, writers neither the old nor the new linked user: change `user_id` keeping the verification; change it and switch the verification on; change it with `bank_verified` false (both rows); unlink so; unverify with no link change | Refused, refused, accepted, accepted, refused | The accepted change leaves `bank_verified` false with no verifier nor time | api |
| TC-SUP-013-03 | Refused or unchanged | Two employees | The second's CUI; `name` `null`; `code`; `If-Match` `"9"`; none; the same name | `400` three times, `412`, `428`, `200` | `NOT_UNIQUE` on `cui`; `REQUIRED`; `UNKNOWN_FIELD`; `params.current`; the last keeps the version and writes no event | api |

---

### UC-SUP-014: Verify an employee's bank details

**Goal:** A second person confirms the account an employee is paid to, so nobody pays to details only they checked.

**Description:** A holder of `employee.verify` who is neither whoever last set the bank details nor the user linked to the employee marks them verified (BR-SUP-023, BR-APR-002); the administrator is bound like anyone. The employee must be `ACTIVO` and have bank details not yet verified. The database refuses a verification by the setter or by the linked user (before or by the same update) and records the verifier itself. Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`employee.verify`) |
| Trigger | "Verificar datos bancarios" on the employee's page |

**Preconditions:** Permission `employee.verify`; the version the client read.

**Postconditions (Success):** `bankVerified` true, `bankVerifiedBy` the person, `bankVerifiedAt` now; `version` + 1; an `audit_event` `employee.verify_bank` (INFO) with the bank, the masked account number and who set it.

**Rules:** BR-SUP-023, BR-APR-002, BR-APR-005

**Prototype:** none: V231 verifies no employee's bank details (prototype inventory of slice 14b-4). Deliberate: BR-SUP-001's stance on a supplier's bank details, without a round.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/employees/{id}/verify-bank` with `If-Match` |
| 2 | System | Runs the checks of "Every authenticated request" |
| 3 | System | Locks the employee; checks the version, the status, the details and the person |
| 4 | System | Marks them verified (the database stamps the verifier); writes the audit event |
| 5 | System | Answers `200` with the employee and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.verify` |

**E2: Inactive** (at Step 3) `SUP_EMPLOYEE_STATUS_INVALID` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The employee is `INACTIVO`: `409` with `params.status` |

**E3: No bank details** (at Step 3) `SUP_EMPLOYEE_BANK_MISSING` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E4: Already verified** (at Step 3) `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E5: The employee's own user, or whoever set them** (at Step 3) `SUP_EMPLOYEE_BANK_SELF_VERIFY` (BR-SUP-023, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person is the user linked to the employee: `422` with `params.reason` `self` (checked first, 2026-12-11) |
| 2 | System | The person last set or changed the bank details: `422` with `params.reason` `setBy` and `params.setBy` |

**E6: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/employees/{id}/verify-bank`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_EMPLOYEE_STATUS_INVALID` (409), `SUP_EMPLOYEE_BANK_MISSING` (422), `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED` (409), `SUP_EMPLOYEE_BANK_SELF_VERIFY` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-014-01 | Verified by another person | An employee whose details its creator set | Verify as another holder of `employee.verify` | `200` | `bankVerified` true, `bankVerifiedBy` the verifier, `bankVerifiedAt` now, `version` 2; `audit_event` `employee.verify_bank` with `****` and the last four digits | api |
| TC-SUP-014-02 | Not by whoever last set them | An employee created by A; its details then changed by B | Verify as A holding every permission; as B; as A again | `200` as A only after B's change; `422` as B | `SUP_EMPLOYEE_BANK_SELF_VERIFY` with `params.reason` `setBy` and `params.setBy` B; an administrator who set them is refused alike | api |
| TC-SUP-014-03 | Refused in its states | Employees without details, verified, inactive | Verify each; without `employee.verify`; `If-Match` `"9"` | `422`, `409`, `409`, `403`, `412` | `SUP_EMPLOYEE_BANK_MISSING`; `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED`; `SUP_EMPLOYEE_STATUS_INVALID` with `params.status` `INACTIVO` | api |
| TC-SUP-014-04 | The database keeps BR-SUP-023 (`employee_guard`) | An employee with details set by A | As the owner role: insert one verified, or `INACTIVO`, or with `bank_details_set_by` someone else; verify with `updated_by` A; verify with `updated_by` the linked user, or unlinking or linking that user in the same update (another user may); verify and change the account at once; unverify without a change; verify an inactive one; change the status without a reason, or keeping the last one; change the reason alone; write a trace column as `bba_app`; delete it | Each refused but the insert with a forged setter, which stores the creator | The traces always the writer's: `bank_details_set_by`, `bank_verified_by` and `status_changed_by` stamped from `created_by` or `updated_by`; a change of the account clears the verification whatever the writer sends | api |
| TC-SUP-014-06 | Never by the employee's own user | An employee linked to the finance manager, its details set by the accountant | Verify as the finance manager; as another holder of `employee.verify` | `422`; `200` | `SUP_EMPLOYEE_BANK_SELF_VERIFY` with `params.reason` `self` and no `setBy`; no audit event for the refusal | api |
| TC-SUP-014-05 | Verified on screen by another person | Demo company: an employee whose details the accountant set | The finance manager opens it and "Verificar datos bancarios" | "Verificada" | The accountant's own page offers no verification | e2e |

---

### UC-SUP-015: Deactivate or reactivate an employee

**Goal:** Stop an employee from being chosen for new pay, or bring it back, keeping why.

**Description:** A holder of `employee.block` makes an `ACTIVO` employee `INACTIVO`, or an `INACTIVO` one `ACTIVO`, always with a reason (BR-SUP-023). The record and its number stay; an inactive employee's bank details cannot be verified (UC-SUP-014 E2), and a manual entry may still name it (BR-JRN-017, any status). Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`employee.block`) |
| Trigger | "Desactivar" or "Reactivar" on the employee's page |

**Preconditions:** Permission `employee.block`; the version the client read.

**Postconditions (Success):** The new status with `statusReason`, `statusChangedBy` and `statusChangedAt` (the database stamps the last two); `version` + 1; an `audit_event` `employee.deactivate` (WARNING) or `employee.reactivate` (INFO) with the reason.

**Rules:** BR-SUP-023, BR-APR-005

**Prototype:** V231 hides an `EM` partner whose status reads inactive (L17134) and has no screen that sets it. Deliberate: a reason each way, as a supplier's stop.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/employees/{id}/status` with `{ "status", "reason" }` and `If-Match` |
| 2 | System | Runs the checks of "Every authenticated request"; reads the body |
| 3 | System | Locks the employee; checks the version and that the status changes |
| 4 | System | Writes the status and its reason; writes the audit event |
| 5 | System | Answers `200` with the employee and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.block` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` missing (`REQUIRED`) or not `ACTIVO` or `INACTIVO` (`NOT_ALLOWED_VALUE`); `reason` missing or blank (`REQUIRED`), over 500 (`TOO_LONG`) or the same as the last change's word for word (`NOT_UNIQUE`: each change keeps a reason of its own, which the database requires); another field (`UNKNOWN_FIELD`). `400` |

**E3: Already in that status** (at Step 3) `SUP_EMPLOYEE_STATUS_INVALID` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` the current one |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/employees/{id}/status`: synchronous. **`If-Match` required.** Body `{ "status": "INACTIVO", "reason": "Baja laboral" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_EMPLOYEE_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-015-01 | Deactivated and reactivated | An active employee | `INACTIVO` with a reason; a change of its name; `ACTIVO` with another reason | `200` each | `statusReason`, `statusChangedBy`, `statusChangedAt` each time; `audit_event` `employee.deactivate` WARNING then `employee.reactivate` INFO; the inactive one changed | api |
| TC-SUP-015-02 | Refused | An active employee; one deactivated with the reason "Licencia" | `ACTIVO` again; no reason; `status` `BAJA`; the second reactivated with "Licencia"; without `employee.block`; `If-Match` `"9"` | `409`, `400`, `400`, `400`, `403`, `412` | `params.status` `ACTIVO`; `REQUIRED` on `reason`; `NOT_ALLOWED_VALUE` on `status`; `NOT_UNIQUE` on `reason` | api |

---

### UC-SUP-020: List a supplier's documents

**Goal:** The user sees the files kept on a supplier's page and opens one.

**Description:** Slice T-SUP (designed 2026-12-08, the user's approved list; V231's tab "Documentos", `#bp137`). The tab "Documentos" of the supplier's page lists every document of the supplier, the removed ones included (marked "Retirado", with who removed it, when and why, and no link), newest first. Each live document carries a presigned download link of 15 minutes (ADR-0019); a PDF's link downloads the file instead of opening it in the app's origin (ADR-0019 as amended 2026-12-08), an image's opens it. A document neither sets nor clears the supplier's marks (BR-SUP-020).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | The tab "Documentos" on a supplier's page |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-020, BR-APR-005

**Prototype:** V231 `docsPanel` L27137, `loadDocs` L27138, `openDoc` L27140. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none (at most 30 live documents and the removed ones of one supplier, read through `supplier_document_supplier_idx`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab "Documentos" |
| 2 | Web | Sends `GET /api/v1/suppliers/{id}/documents` |
| 3 | System | Checks `supplier.read`; finds the supplier; reads its documents in the sort asked; signs a link for each live one (`FileStorage.downloadLinks`, one statement) |
| 4 | System | Answers `200` with `items` |
| 5 | Web | Shows Nombre, Tipo, Tamaño, Fecha, Adjuntado por, Estado and "Abrir"; a removed one shows "Retirado" with its reason |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E3: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter: `400 QUERY_PARAM_INVALID`; a sort outside the whitelist: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: No documents** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Este proveedor aún no tiene documentos." and, for `supplier.update`, "Agregar documento" |

#### API Endpoint

`GET /api/v1/suppliers/{id}/documents`: synchronous, **not paged** (at most 30 live documents and the removed ones of one supplier). Default sort `-createdAt` (then `id`); sortable `createdAt`, `name`. No filters.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "name": "RTU actualizado", "contentType": "application/pdf", "size": 182344, "status": "VIGENTE",
    "download": { "url": "https://…", "expiresAt": "2026-12-08T16:15:00Z" }, "createdAt": "…", "createdBy": { "id": "…", "name": "Ana Pérez" },
    "removedAt": null, "removedBy": null, "removedReason": null, "version": 1 } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-020-01 | The list and its links | A supplier with a PDF, a PNG and a removed JPEG, two attached at the same instant | `GET …/documents` | `200` | Newest first, a tie by id; the live ones carry `download`, the PDF's link signs `response-content-disposition=attachment`, the PNG's does not; the removed one has `status` `RETIRADO`, its reason and who, and `download` null | api |
| TC-SUP-020-02 | Sort, permission, not found, tenant isolation | A supplier of tenant A | `sort=name`; `sort=size`; a user without `supplier.read`; a user of B; `abc` | `200` by name; `400 SORT_FIELD_INVALID`; `403`; `404` twice | | api |

### UC-SUP-021: Ask to upload a supplier's document

**Goal:** The purchasing assistant gets the link to send a file to the file store.

**Description:** The first of the two calls of an upload (`API_CONVENTIONS.md`, section 10; ADR-0019). The web declares the file's type and size; the server checks them against BR-SUP-020 and answers one `uploadId` with a presigned `PUT`, valid 15 minutes. Nothing on the supplier changes. Slice T-SUP.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Agregar documento" on the tab "Documentos", a name typed and a file chosen |

**Preconditions:** Permission `supplier.update`.

**Postconditions (Success):** One `stored_file` row `PENDING` of the purpose `supplier-document`, owned by the supplier, asked by this person. No audit event (the confirm is audited).

**Rules:** BR-SUP-020, BR-APR-005

**Prototype:** V231 `upload` L27139. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Agregar documento": types "Nombre del documento" and picks the file |
| 2 | Web | Refuses a type other than PDF, JPEG, PNG or WebP, or a file over 10 MB, before sending (the API checks again); sends `POST /api/v1/suppliers/{id}/documents/uploads` with `{ "file": { "contentType", "size" } }` |
| 3 | System | Checks `supplier.update`; finds the supplier; checks the declared type and size (BR-SUP-020) |
| 4 | System | Through `FileStorage.prepare`: one row `PENDING` and a `PUT` signed for `t/<tenant>/supplier-document/<supplier id>/<file id>` |
| 5 | System | Answers `201` with `uploadId`, `expiresAt` and `file` (`url`, `headers`) |
| 6 | Web | Sends the file with a `PUT` to `url`, then attaches it (UC-SUP-022) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.update` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

**E3: A type or a size not allowed** (at Step 3) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A type other than `application/pdf`, `image/jpeg`, `image/png`, `image/webp`: `422 FILE_TYPE_NOT_ALLOWED` with `params.part` `file` and `params.allowed`; over 10 000 000 bytes: `422 FILE_TOO_LARGE` with `params.max` |
| 2 | Web | "Seleccione un PDF o una imagen (JPG, PNG o WebP) de hasta 10 MB." |

**E4: The body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `file` missing (`REQUIRED`), a size below 1 (`OUT_OF_RANGE`), an unknown field (`UNKNOWN_FIELD`): `400` |

#### Alternative Flows

**A1: A supplier in any status** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Allowed: a document is kept whatever the supplier's status, a pending or a stopped one included (BR-SUP-020) |

#### API Endpoint

`POST /api/v1/suppliers/{id}/documents/uploads`: synchronous. No `If-Match` (nothing on the supplier changes) and no `Idempotency-Key` (asking again makes another upload, which the clean-up removes if it is never attached).

**Sample Request**

```json
{ "file": { "contentType": "application/pdf", "size": 182344 } }
```

**Sample Response** `201`: `{ "uploadId": "…", "expiresAt": "…", "file": { "url": "https://…", "headers": { "Content-Type": "application/pdf" } } }`

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-021-01 | The link | A supplier | A PDF declared | `201` | One row `PENDING` of the purpose `supplier-document`, the key under `t/<tenant>/supplier-document/<supplier>/`; no audit event | api |
| TC-SUP-021-02 | Types, sizes, body, permission, isolation | A supplier of tenant A | `text/html`; 10 000 001 bytes; no `file`; a user without `supplier.update`; a user of B | `422 FILE_TYPE_NOT_ALLOWED`; `422 FILE_TOO_LARGE`; `400 VALIDATION_FAILED`; `403`; `404` | No row written | api |

### UC-SUP-022: Attach a supplier's document

**Goal:** The file just sent becomes one of the supplier's documents, with its name.

**Description:** The second call of an upload (ADR-0019). The server reads the file back from the store, its size and its first bytes, and checks them against what was declared and BR-SUP-020 (a PDF begins `%PDF-`, ADR-0019 as amended 2026-12-08); then, under the supplier's lock, it checks that the supplier keeps at most 30 live documents and records the document. The supplier's `version` goes up, so a screen showing the documents learns of the change. Slice T-SUP.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | The browser has sent the file (UC-SUP-021, step 6) |

**Preconditions:** Permission `supplier.update`; an `uploadId` from UC-SUP-021 for this supplier, asked by this person and not expired.

**Postconditions (Success):** A `supplier_document` row `VIGENTE` naming the file; the file `ATTACHED`; the supplier's `version` + 1; an `audit_event` `supplier_document.attach` with the supplier's code, the document's name, type and size.

**Rules:** BR-SUP-020, BR-APR-005

**Prototype:** V231 `upload` L27139, its log `PROVEEDOR_DOCUMENTO_ADJUNTADO`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** the live documents are counted under the supplier's lock (`supplier_document_supplier_idx`, at most 30 rows): no counter.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/suppliers/{id}/documents` with `{ "uploadId", "name" }` and the supplier's `If-Match` |
| 2 | System | Checks `supplier.update`; validates the body; locks the supplier `FOR NO KEY UPDATE` and checks the version |
| 3 | System | Counts the supplier's live documents: fewer than 30 (E4) |
| 4 | System | Through `FileStorage.attach`: locks the upload's row and checks it (this tenant's, this supplier's, the purpose, the asker, `PENDING`, not expired), reads the object back (size, first bytes) and marks it `ATTACHED` |
| 5 | System | Inserts the document, bumps the supplier's version, writes the audit event |
| 6 | System | Answers `201` with `{ "supplier": { "id", "version" }, "document": … }` and the supplier's `ETag` |
| 7 | Web | Adds the row; "Documento guardado." |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.update` |

**E2: Invalid body, stale or missing version, not found** (at Step 2) [api] `VALIDATION_FAILED`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `name` missing or blank (`REQUIRED`), over 100 (`TOO_LONG`), with a control character (`INVALID_FORMAT`); `uploadId` missing or not a UUID: `400`. `412` with `params.current`; `428`; `404` |

**E3: The upload cannot be attached** (at Step 4) `FILE_UPLOAD_NOT_FOUND`, `FILE_NOT_UPLOADED`, `FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not this supplier's, another purpose's, another person's, expired or already attached: `422 FILE_UPLOAD_NOT_FOUND`; the object is missing: `422 FILE_NOT_UPLOADED`; larger than declared: `422 FILE_TOO_LARGE`; its first bytes are not the declared type's signature: `422 FILE_TYPE_NOT_ALLOWED`. The object is deleted at once; nothing on the supplier changes |
| 2 | Web | Says it under the file and offers to pick it again |

**E4: Thirty live documents** (at Step 3) `SUP_DOCUMENT_LIMIT` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier already keeps 30 live documents: `422 SUP_DOCUMENT_LIMIT` with `params.max` 30; the upload stays `PENDING` for the clean-up |
| 2 | Web | "El proveedor ya tiene 30 documentos vigentes. Retire uno antes de agregar otro." |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/documents`: synchronous. **`If-Match` required** (the supplier's version). No `Idempotency-Key`: a replay finds the upload attached and answers `FILE_UPLOAD_NOT_FOUND`, with no second document.

**Sample Request** `If-Match: "4"`: `{ "uploadId": "…", "name": "RTU actualizado" }`

**Sample Response** `201`, `ETag: "5"`: `{ "supplier": { "id": "…", "version": 5 }, "document": { … UC-SUP-020's item … } }`

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TOO_LARGE` (422), `FILE_TYPE_NOT_ALLOWED` (422), `SUP_DOCUMENT_LIMIT` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-022-01 | A PDF attached | A supplier; a PDF sent through UC-SUP-021 | `{ uploadId, name }` with the supplier's version | `201` | The document `VIGENTE` with the name, type and size; the file `ATTACHED`; the supplier's version + 1; one `audit_event` `supplier_document.attach` with the code, name, type and size; the supplier's status and marks unchanged | api |
| TC-SUP-022-02 | The bytes are checked | Uploads whose object is missing, an HTML file declared PDF, a PDF declared PNG | Attach each | `422 FILE_NOT_UPLOADED`; `422 FILE_TYPE_NOT_ALLOWED` twice | No document; the upload not attached (the refused objects' deletion is `FileStorage`'s, proved by UC-INV-017's tests) | api |
| TC-SUP-022-03 | The limit of 30 | A supplier with 30 live documents and one removed | Attach a 31st | `422 SUP_DOCUMENT_LIMIT` `max` 30 | After a removal, the 31st is attached | api |
| TC-SUP-022-04 | Another supplier's or person's upload, a replay, stale version | An upload for supplier A asked by user U | Attach it to supplier B; as user V; twice; with `If-Match: "0"` | `422 FILE_UPLOAD_NOT_FOUND` three times; `412` | | api |
| TC-SUP-022-05 | A document attached on screen (with TC-SUP-023-05) | A new supplier of the second demo company; its purchasing assistant (`supplier.update`, not `supplier.block`) | The tab "Documentos": the empty state, "Agregar documento", a name and a PDF, "Guardar" | "Documento guardado."; the row "Vigente", PDF, attached by the assistant, with "Abrir" and without "Retirar" | The row's link is the store's presigned one | e2e |

### UC-SUP-023: Remove a supplier's document

**Goal:** A document attached by mistake, or no longer valid, leaves the supplier's live documents; the record of it stays.

**Description:** Removing a document is a stated exception to "one code per action": it needs both `supplier.update` and `supplier.block` (as V231, and as `purchase_order.approve_unlimited` adds to `purchase_order.approve`), so the person who attaches documents cannot remove one alone. The row stays with who, when and why; its file is released (ADR-0019 "Release") and its `file_id` cleared, so the nightly clean-up deletes the object. Slice T-SUP.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Retirar" on a live document of the tab "Documentos" |

**Preconditions:** Permissions `supplier.update` and `supplier.block`; the document is `VIGENTE`.

**Postconditions (Success):** The document `RETIRADO` with `removedAt`, `removedBy`, `removedReason`, no file; the file `RELEASED`; the supplier's `version` + 1; an `audit_event` `supplier_document.remove` (WARNING) with the supplier's code, the document's name and the reason.

**Rules:** BR-SUP-020, BR-APR-005

**Prototype:** V231 `removeDoc` L27141, its log `PROVEEDOR_DOCUMENTO_ELIMINADO`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Retirar" on a document: a dialog with "Motivo" (required); confirms "Retirar documento" |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/documents/{docId}/remove` with `{ "reason" }` and the supplier's `If-Match` |
| 3 | System | Checks `supplier.update` (the annotation) and `supplier.block` (the service); validates the body; locks the supplier `FOR NO KEY UPDATE` and checks its version; locks the document |
| 4 | System | Checks it is `VIGENTE` (E3); releases its file; sets it `RETIRADO`; bumps the supplier's version; writes the audit event |
| 5 | System | Answers `200` with `{ "supplier": { "id", "version" }, "document": … }` and the supplier's `ETag` |
| 6 | Web | Shows the row "Retirado"; "Documento retirado." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier.update`: `403` with `params.permission` `supplier.update`; with it but without `supplier.block`: `403` with `params.permission` `supplier.block`. Nothing is locked |
| 2 | Web | "Retirar" shows only to who holds both |

**E2: Invalid body, stale or missing version, not found** (at Step 3) [api] `VALIDATION_FAILED`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or blank: `REQUIRED`; over 500: `TOO_LONG`. `412`; `428`; the supplier or the document not found, or the document another supplier's: `404` |

**E3: Already removed** (at Step 4) `SUP_DOCUMENT_STATUS_INVALID` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` `RETIRADO`; nothing changes |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/documents/{docId}/remove`: synchronous. **`If-Match` required** (the supplier's version). Body `{ "reason": "…" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_DOCUMENT_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-023-01 | Removed | A live document | `{ reason }` by a holder of both codes | `200` | `RETIRADO`, who, when, why, `file_id` null; the file `RELEASED`; the supplier's version + 1; one `audit_event` `supplier_document.remove` WARNING with the code, name and reason | api |
| TC-SUP-023-02 | Both permissions | A live document | As a holder of `supplier.update` only; of `supplier.block` only | `403` `supplier.block`; `403` `supplier.update` | Nothing changes | api |
| TC-SUP-023-03 | Twice, stale, another supplier's, isolation | A removed document; a document of supplier B | Remove it again; `If-Match: "0"`; through supplier A's path; as a user of another tenant | `409 SUP_DOCUMENT_STATUS_INVALID`; `412`; `404`; `404` | | api |
| TC-SUP-023-04 | The database keeps the record | As the owner role | Delete a document; clear a removed one's `removed_at`; change a live one's name; remove one without a reason, or with a reason not trimmed; insert a second document naming a live one's file | Refused each (a file is one document's) | BR-SUP-020 holds without the application | api |
| TC-SUP-023-05 | A document removed on screen (with TC-SUP-022-05) | The document of TC-SUP-022-05; the second company's administrator (both permissions) | "Retirar", the reason "Vencida", "Retirar documento" | "Documento retirado."; the row "Retirado" with the reason, without "Abrir" | A document left live by a failure is removed in `finally` | e2e |

### UC-SUP-024: List authorised third parties

**Goal:** The user finds the third parties authorised to collect suppliers' cheques, or those waiting for approval.

**Description:** Slice T-SUP (designed 2026-12-08; V231's master `#te141`). **A real case is still to be confirmed with the client** (N-8): without one this use case and UC-SUP-025..031 are dropped with slice 14b's payment side. The page "Terceros autorizados" (menu "Cuentas por pagar" once T-UI's group exists, until then "Socios de negocio") lists them with a search, a status filter and a supplier filter; the tray "Por aprobar" is the list with `status=PENDIENTE_APROBACION`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | The page "Terceros autorizados", or the supplier page's link to its third parties |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-021, BR-APR-005

**Prototype:** V231 `render` L27176, `row` L27175. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** `total` is a COUNT under the filters (justified: a company's third parties are tens; `db/CLAUDE.md`, "Counters", rule 5).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/third-parties` with its filters |
| 2 | System | Checks `supplier.read`; reads the page and the total |
| 3 | System | Answers `200` with `items`, `page` |
| 4 | Web | Shows Número, Nombre, DPI, Proveedor, Estado, Solicitado por; a row opens its page |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with the code |

#### Alternative Flows

**A1: Search, status, supplier** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `q` matches the number, the name (accents and case ignored) or the DPI; `status` is repeatable; `supplierId` keeps one supplier's |

#### API Endpoint

`GET /api/v1/third-parties`: synchronous, offset paging (`page`, `size` up to 200). Filters `q` (up to 50), `status` (repeatable), `supplierId`. Default sort `-number` (then `id`); sortable `number`, `name`. Answers the third party's shape (UC-SUP-025) without `proof.download` and `rounds`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-024-01 | The list and its filters | Three parties of two suppliers, one pending | No filter; `status=PENDIENTE_APROBACION`; `supplierId`; `q` a DPI and a name without accents | `200` each | Newest number first; each filter keeps its rows; `total` matches | api |
| TC-SUP-024-02 | Sort, parameters, permission, isolation | Parties of tenant A | `sort=name`; `sort=dpi`; `foo=1`; a user without `supplier.read`; a user of B | `200` by name, a tie by id; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403`; `200` with no rows | | api |

### UC-SUP-025: See an authorised third party

**Goal:** The user reads a third party with its proof and its approval.

**Description:** The third party's page: its data, the responsible supplier, the proof with a 15-minute link (a PDF downloads, an image opens; ADR-0019 as amended), the round with who requested and who approved or rejected it and why, and the inactivation with its reason. Actions by status and permission: "Adjuntar prueba" (its requester, while pending), "Aprobar" and "Rechazar" (another person with `supplier.approve`), "Inactivar" (`supplier.block`, an ACTIVO one). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | A row of "Terceros autorizados" |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-021, BR-APR-005

**Prototype:** V231 `row` L27175, `displayProof` L27173. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/third-parties/{id}` |
| 2 | System | Checks `supplier.read`; reads the party, its supplier, its proof's link and its rounds |
| 3 | System | Answers `200` with the party and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/third-parties/{id}`: synchronous. **The third party's shape:** `id`, `number` (`TE-YYYY-NNNNNN`), `status` (`PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`), `supplier` (`{ id, code, legalName, status }`), `name`, `dpi`, `phone`, `email`, `proof` (`{ contentType, size, download: { url, expiresAt } }` or `null`), `round` (`{ number, status, submittedBy }`), `rounds` (UC-SUP-025 only: the steps with who and when), `rejectReason`, `deactivateReason`, `deactivatedAt`, `deactivatedBy`, and the standard columns.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-025-01 | The page | An approved party with a PDF proof | `GET` | `200`, `ETag` | The proof's link signs the attachment disposition; the round `APPROVED` with its steps and actors' names | api |
| TC-SUP-025-02 | Permission, not found, isolation | A party of tenant A | A user without `supplier.read`; a user of B; `abc` | `403`; `404`; `404` | | api |

### UC-SUP-026: Request an authorised third party

**Goal:** The purchasing assistant records a person a supplier authorises to collect its cheques, and sends it for approval.

**Description:** Creates the third party `PENDIENTE_APROBACION` with the next `TE` number and opens its `THIRD_PARTY` round (one step, ADR-0017 amendment 9, Proposed), with the requester as submitter. The proof is attached next (UC-SUP-027, UC-SUP-028), before anyone may approve it. The supplier may be in any status but RECHAZADO (approval needs it ACTIVO). Its data never changes afterwards: a correction is a new request, and the wrong one is rejected (BR-SUP-021). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nuevo tercero" on "Terceros autorizados" |

**Preconditions:** Permissions `supplier.read` and `supplier.create`.

**Postconditions (Success):** A party `PENDIENTE_APROBACION` with its number; its round 1 `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `third_party.request` with the number, the supplier's code, the name and the DPI's last four digits.

**Rules:** BR-SUP-021, BR-NUM-002, BR-APR-001, BR-APR-005

**Prototype:** V231 `form` L27177, `create` L27178, its log `TERCERO_ALTA_SOLICITADA`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills "Nombre completo", "DPI", "Teléfono", "Correo", "Proveedor responsable" and the proof's file; "Enviar a aprobación" |
| 2 | Web | Sends `POST /api/v1/third-parties` with an `Idempotency-Key`, then uploads and attaches the proof (UC-SUP-027, UC-SUP-028) |
| 3 | System | Validates the body; locks the supplier `FOR SHARE` (it exists, not RECHAZADO); checks the DPI is not taken by a party that is not RECHAZADO |
| 4 | System | Takes the next `TE` number for today's year in Guatemala; opens the round (`Approvals.submit`); inserts the party; writes the audit event |
| 5 | System | Answers `201` with the party, `Location` and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.create` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`supplierId`, `name`, `dpi`); `INVALID_FORMAT` (`dpi` not 13 digits once spaces and dashes are removed, `email`, `supplierId`); `TOO_LONG`; `UNKNOWN_FIELD`; the supplier not found: `REFERENCE_NOT_FOUND` on `supplierId`; RECHAZADO: `REFERENCE_NOT_ALLOWED` |

**E3: DPI already registered** (at Step 3) `SUP_THIRD_PARTY_DPI_DUPLICATE` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A party of the company that is not RECHAZADO has the DPI: `409` with `params.number` (the other party's number). Two requests at once: the partial unique index refuses the second the same way. No number is taken |
| 2 | Web | "Ya existe un tercero con ese DPI ({number}). Revise el maestro antes de solicitar otro." |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-003 E5 |

#### Alternative Flows

**A1: The proof fails to upload** (after Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The party stays pending without a proof; its page offers "Adjuntar prueba" to its requester; nobody can approve it until then (UC-SUP-029 E4) |

#### API Endpoint

`POST /api/v1/third-parties`: synchronous. **`Idempotency-Key` required** (a number is taken). Body `{ "supplierId", "name", "dpi", "phone"?, "email"? }`; `dpi` stored as its 13 digits, `phone` up to 30, `email` up to 254.

**Sample Response** `201`, `Location: /api/v1/third-parties/{id}`, `ETag: "1"`: the party `TE-2026-000001`, `PENDIENTE_APROBACION`, `proof` null.

**Error codes:** `VALIDATION_FAILED` (400), `SUP_THIRD_PARTY_DPI_DUPLICATE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-026-01 | Requested | An active supplier | Name, DPI `2345 67890 1234`, phone | `201`, `ETag: "1"` | `TE-<year>-000001`, `PENDIENTE_APROBACION`, DPI `2345678901234`; round 1 `OPEN` `THIRD_PARTY` with one `SUBMIT`, `step_count` 1; one `audit_event` `third_party.request` with the DPI's last four digits only | api |
| TC-SUP-026-02 | Invalid body and supplier | A rejected supplier | No name; DPI of 12 digits; the rejected supplier; an unknown id | `400` with `REQUIRED`, `INVALID_FORMAT`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND` | No number taken | api |
| TC-SUP-026-03 | The DPI is unique among parties not rejected | A pending party with a DPI; a rejected one with another | The first DPI; the rejected one's DPI | `409 SUP_THIRD_PARTY_DPI_DUPLICATE` with `number`; `201` | | api |
| TC-SUP-026-04 | Replay, permission | none | The same key twice; a user with `supplier.read` only | One party; `403` `supplier.create` | | api |

### UC-SUP-027: Ask to upload a third party's proof

**Goal:** The requester gets the link to send the proof.

**Description:** As UC-SUP-021, for the part `proof` of the purpose `third-party-proof`, under BR-SUP-020's policy (BR-SUP-021). Only the party's requester may, and only while it is `PENDIENTE_APROBACION`. Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | Step 2 of UC-SUP-026, or "Adjuntar prueba" on a pending party's page |

**Preconditions:** Permission `supplier.create`; the caller requested the party; the party is pending.

**Postconditions (Success):** One `stored_file` row `PENDING` owned by the party. No audit event.

**Rules:** BR-SUP-021, BR-SUP-020, BR-APR-005

**Prototype:** V231 `readFile` L27172. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/third-parties/{id}/proof/uploads` with `{ "file": { "contentType", "size" } }` |
| 2 | System | Checks `supplier.create`; finds the party; checks the caller is its requester and it is pending; checks the type and size |
| 3 | System | Answers `201` with `uploadId`, `expiresAt`, `file` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.create` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

**E3: Not pending, or not its requester** (at Step 2) `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`; a caller other than the requester gets the same code with `params.requester` false |

**E4: Type, size, body** (at Step 2) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE`, `VALIDATION_FAILED` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-021 E3, E4 |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/third-parties/{id}/proof/uploads`: synchronous; no `If-Match`, no `Idempotency-Key` (as UC-SUP-021).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422), `SUP_THIRD_PARTY_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-027-01 | The link, and who may ask | A pending party requested by U | As U, a PNG; as V with `supplier.create`; as U once the party is approved | `201`; `409 SUP_THIRD_PARTY_STATUS_INVALID`; `409` | The row's purpose `third-party-proof` | api |

### UC-SUP-028: Attach a third party's proof

**Goal:** The proof just sent becomes the party's.

**Description:** As UC-SUP-022: the file is read back and checked; a proof already attached is released and replaced. Only the requester, while pending; the party's `version` goes up. A proof is part of the request, so attaching one records no `EDIT` step: the requester is already barred from deciding (BR-APR-002). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | The browser has sent the proof (UC-SUP-027) |

**Preconditions:** Permission `supplier.create`; the caller requested the party; the party is pending.

**Postconditions (Success):** `proof_file_id` names the file, `ATTACHED`; a former proof `RELEASED`; `version` + 1; an `audit_event` `third_party.proof` with the number, the type and the size.

**Rules:** BR-SUP-021, BR-SUP-020, BR-APR-005

**Prototype:** V231 `create` L27178 (the proof read with the request). Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `PUT /api/v1/third-parties/{id}/proof` with `{ "uploadId" }` and `If-Match` |
| 2 | System | Checks `supplier.create`; locks the party; checks the version, the requester and the status |
| 3 | System | Through `FileStorage.attach`: checks and attaches the file; releases the former proof; writes it on the party; writes the audit event |
| 4 | System | Answers `200` with the party and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.create` |

**E2: Not found, stale or missing version, body** (at Step 2) [api] `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428`; `uploadId` missing: `400` |

**E3: Not pending, or not its requester** (at Step 2) `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-027 E3 |

**E4: The upload cannot be attached** (at Step 3) `FILE_UPLOAD_NOT_FOUND`, `FILE_NOT_UPLOADED`, `FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED` (BR-SUP-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-022 E3 |

#### Alternative Flows

none.

#### API Endpoint

`PUT /api/v1/third-parties/{id}/proof`: synchronous. **`If-Match` required.** Body `{ "uploadId" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_THIRD_PARTY_STATUS_INVALID` (409), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TOO_LARGE` (422), `FILE_TYPE_NOT_ALLOWED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-028-01 | Attached and replaced | A pending party with no proof | Attach a PDF; then attach a JPEG | `200` twice | The first file `RELEASED` after the second; `version` + 1 each time; two `audit_event` `third_party.proof`; no `EDIT` step | api |
| TC-SUP-028-02 | Refused | An approved party; a pending one | Attach to the approved one; as another user; a PDF declared PNG; `If-Match: "0"` | `409`; `409`; `422 FILE_TYPE_NOT_ALLOWED`; `412` | | api |

### UC-SUP-029: Approve an authorised third party

**Goal:** A manager other than the requester confirms the third party, so a cheque may name it (slice 14b).

**Description:** One step after the request (ADR-0017 amendment 9, Proposed): the approver checks the proof and the supplier. Approval needs the proof attached and the supplier ACTIVO, read `FOR SHARE` under the party's lock; the engine refuses the requester (BR-APR-002). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Aprobar" on a pending party's page |

**Preconditions:** Permission `supplier.approve`; the party is pending.

**Postconditions (Success):** `ACTIVO`; the round `APPROVED` with the approver's `APPROVE` step; `version` + 1; an `audit_event` `third_party.approve`.

**Rules:** BR-SUP-021, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** V231 `approveThird` L27179, its log `TERCERO_ALTA_AUTORIZADA`; the demo self-approval `DEMO145_…` is not ported. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the proof, then "Aprobar" and confirms |
| 2 | Web | Sends `POST /api/v1/third-parties/{id}/approve` with `If-Match` |
| 3 | System | Locks the party, then its round (the engine), then the supplier `FOR SHARE`; checks the version, the status, the proof and the supplier |
| 4 | System | `Approvals.approve` (E3); sets `ACTIVO`; writes the audit event |
| 5 | System | Answers `200` with the party and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.approve` |

**E2: Not pending** (at Step 3) `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E3: Its requester** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` from the engine; nothing changes |
| 2 | Web | "Aprobar" is disabled for the requester: "Usted solicitó este tercero." |

**E4: No proof** (at Step 3) `SUP_THIRD_PARTY_PROOF_MISSING` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; nothing changes |

**E5: The supplier is not active** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-021, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, the supplier's |

**E6: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/third-parties/{id}/approve`: synchronous. **`If-Match` required.** No body.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_THIRD_PARTY_STATUS_INVALID` (409), `SUP_THIRD_PARTY_PROOF_MISSING` (422), `SUP_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-029-01 | Approved | A pending party with its proof, requested by U | Approve as V | `200` | `ACTIVO`; the round `APPROVED` with V's step; one `audit_event` `third_party.approve` | api |
| TC-SUP-029-02 | The requester, even ADMIN | A party requested by an ADMIN | Approve as that ADMIN | `422 APR_SEGREGATION_OF_DUTIES` | Still pending | api |
| TC-SUP-029-03 | No proof; supplier not active | A pending party without proof; one whose supplier was blocked | Approve each | `422 SUP_THIRD_PARTY_PROOF_MISSING`; `409 SUP_STATUS_INVALID` | | api |
| TC-SUP-029-04 | Not pending, stale, permission, isolation | An approved party | Approve again; `If-Match: "0"`; without `supplier.approve`; as a user of another tenant | `409`; `412`; `403`; `404` | | api |
| TC-SUP-029-05 | Concurrent block | A pending party with proof; its supplier ACTIVO | Approve while another transaction blocks the supplier | One waits for the other: either the block goes first and the approval answers `409 SUP_STATUS_INVALID`, or the approval goes first | The supplier is read `FOR SHARE` | api |
| TC-SUP-029-06 | The database keeps the lifecycle | As the owner role | A party `ACTIVO` with its round `OPEN`; inserted `ACTIVO`; its name changed; a second pending party with a taken DPI; a `THIRD_PARTY` round with `step_count` 2 | Refused each | BR-SUP-021 and the subject's count hold without the application | api |

### UC-SUP-030: Reject an authorised third party

**Goal:** A manager other than the requester refuses the third party, with a reason.

**Description:** The one step's other end: `RECHAZADO` with the reason, the round `REJECTED`. A rejected party frees its DPI for a new request (BR-SUP-021). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Rechazar" on a pending party's page |

**Preconditions:** Permission `supplier.approve`; the party is pending.

**Postconditions (Success):** `RECHAZADO`, `rejectReason`; the round `REJECTED` with the step and the reason; `version` + 1; an `audit_event` `third_party.reject` (WARNING) with the reason.

**Rules:** BR-SUP-021, BR-APR-002, BR-APR-005

**Prototype:** V231 `rejectThird` L27180, its log `TERCERO_ALTA_RECHAZADA`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/third-parties/{id}/reject` with `{ "reason" }` and `If-Match` |
| 2 | System | Locks the party; checks version and status; `Approvals.reject` (E3); sets `RECHAZADO`; writes the audit event |
| 3 | System | Answers `200` with the party |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.approve` |

**E2: Invalid body, not pending** (at Step 2) `VALIDATION_FAILED`, `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or over 500: `400`; not pending: `409` |

**E3: Its requester** (at Step 2) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` |

**E4: Stale or missing version, not found** (at Step 2) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/third-parties/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_THIRD_PARTY_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-030-01 | Rejected, and the DPI freed | A pending party requested by U | Reject as V with a reason; then request another with the same DPI | `200`; `201` | `RECHAZADO` with the reason; the round `REJECTED`; `audit_event` `third_party.reject` WARNING | api |
| TC-SUP-030-02 | Refused | A pending party requested by U | As U; without a reason; once rejected, again | `422 APR_SEGREGATION_OF_DUTIES`; `400`; `409` | | api |

### UC-SUP-031: Inactivate an authorised third party

**Goal:** A third party may no longer collect cheques for its supplier.

**Description:** An `ACTIVO` party becomes `INACTIVO` for good, with a reason (BR-SUP-021): a party authorised again is a new request. Slice 14b refuses a cheque naming it from then on. Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Inactivar" on an active party's page |

**Preconditions:** Permission `supplier.block`; the party is `ACTIVO`.

**Postconditions (Success):** `INACTIVO` with `deactivateReason`, `deactivatedAt`, `deactivatedBy`; `version` + 1; an `audit_event` `third_party.deactivate` (WARNING) with the reason.

**Rules:** BR-SUP-021, BR-APR-005

**Prototype:** V231 `disable` L27181, its log `TERCERO_INACTIVADO`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/third-parties/{id}/deactivate` with `{ "reason" }` and `If-Match` |
| 2 | System | Locks the party; checks version and status; sets `INACTIVO`; writes the audit event |
| 3 | System | Answers `200` with the party |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.block` |

**E2: Invalid body, not active** (at Step 2) `VALIDATION_FAILED`, `SUP_THIRD_PARTY_STATUS_INVALID` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or over 500: `400`; not `ACTIVO`: `409` with `params.status` |

**E3: Stale or missing version, not found** (at Step 2) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/third-parties/{id}/deactivate`: synchronous. **`If-Match` required.** Body `{ "reason" }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SUP_THIRD_PARTY_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-031-01 | Inactivated for good | An active party | Inactivate with a reason; then again; then approve | `200`; `409`; `409` | `INACTIVO` with who, when and why; `audit_event` `third_party.deactivate` WARNING | api |
| TC-SUP-031-02 | Refused | A pending party; an active one | Inactivate the pending one; without `supplier.block`; `If-Match: "0"` | `409`; `403`; `412` | | api |

---

## Implementation Status

Built 2026-11-21: backend `partners.sup` and `approval` (ADR-0017), migrations `apr_approval_round` and `sup_supplier`, demo suppliers `db/seeds/080_demo_suppliers.sql`; web area `partners` (`/socios/proveedores`, its page, the tray at `/socios/proveedores/aprobaciones`). The form is one dialog with the four groups as sections, not tabs. The accounts and the cost centre are offered only to who may read them (`account.read`, `dimension.read`). `COMPRAS_AUX` holds `account.read` (user decision 2026-11-21), so the buyer sets a supplier's accounts; it has no `dimension.read`, so the cost centre is set by the administrator. Whoever reactivates a blocked supplier submits its new round and cannot approve it (BR-APR-002): a company with one logistics manager has the administrator approve it (user decision 2026-11-21: kept as the segregation rule working).

Changed 2026-11-23 (the money parts, user's "all of it now"): `partners.api.SupplierHolds` gained `balances(ids, permissions)` and `total(permissions)`, implemented by `purchasing` (`SupplierInvoiceHolds`) from C-004; the implementation answers `null` unless the permissions hold `supplier_invoice.read`, so `partners` never names `purchasing`'s codes. `partners` adds the parts of every holder and answers `null` when there is none or one of them hides its part (a partial sum would read as the whole). Every answer of UC-SUP-001..009 carries `payablesBalance` on the same terms. The list's answer is `SupplierListResponse` (the list shape plus `payablesTotal`). The web: the tile and column "Saldo CxP" on the list, and on the supplier's page the section "Facturas / cuentas por pagar" (UC-PAY-001 with `supplierId`), "Utilizado", "Registrar factura" and "Ver cuentas por pagar". The supplier dialog's payables and IVA credit pickers offer only the accounts BR-SUP-010 allows (the role's account and its posting siblings, not named by another role, not a bank account's ledger account the user can see), keeping a supplier's current account listed; without the system accounts they fall back to every active posting account and the API refuses.

Changed 2026-11-23 (security review of 6c-1, user's decisions): the ISR and IVA regimes, the withholding mode, "ISR pagado directamente" and the payables and IVA credit accounts are sensitive (BR-SUP-001, `SupplierField`; TC-SUP-004-12), so changing one on an ACTIVO supplier restarts its approval, and on a stopped one is refused until it is reactivated (E6); the web's warning follows (`SENSITIVE_FIELDS` in `supplier-rules.ts`). The payables and IVA credit accounts must stand beside their role's account (BR-SUP-010, E4; TC-SUP-003-10), one test in `partners.api.SupplierAccounts` that the invoice's posting asks again (UC-PAY-003 E16). The account pickers of the supplier dialog still offer every active posting account; an account outside the group is refused under its field.

Changed 2026-11-24 (security review of 6c-2, user's decisions): switching on "datos bancarios verificados" or "perfil fiscal verificado" is sensitive (BR-SUP-001; `SupplierField.verificationMark` and `sensitiveChange`, which looks at the value, so a mark switched off is saved in place; TC-SUP-004-13), and a change of the ISR regime, the withholding mode, "ISR pagado directamente" or the IVA regime clears "perfil fiscal verificado" as the NIT does (BR-SUP-009; `SupplierField.fiscalDetail`; TC-SUP-004-14). The dialog's warning follows (`restartsApproval` and `stoppedSensitive` in `supplier-rules.ts` take the changed values, not only their names).

Changed 2026-11-24 (security review of 7a and the user's decisions of the same day, with the customers): the own IVA credit account is only the `VAT_CREDIT` role's account (BR-SUP-010; `partners.common.RoleSiblingAccounts.ROLE_ONLY`, so the save and `purchasing`'s posting, UC-PAY-003 E16, both refuse one beside it; TC-SUP-003-10, TC-PAY-003-05, TC-PAY-003-31), and the dialog shows the system account instead of a picker; a change of the legal name clears "perfil fiscal verificado" in place, and marking it again in the same change restarts approval (BR-SUP-009; `SupplierField.fiscalDetail`; TC-SUP-004-15); NITs are compared and stored without leading zeros (BR-SUP-007; `PartnerText.parseNit`; the migration `sup_nit_leading_zeros` normalised the stored ones and the check refuses a leading zero; TC-SUP-003-05, TC-SUP-003-09); final approval checks BR-SUP-006 again (E5, TC-SUP-006-07). The web: the duplicate NIT says "Ya existe otro proveedor con ese NIT.", the dialog switches a verification mark off when what it verified changes (the NIT, the legal name, the tax fields; and "datos bancarios verificados" for the bank details and the payment method, which the API already did, BR-SUP-009) and says why, and the tray "Aprobación de proveedores" reads every page of the list instead of the first 200.

| UC | Status |
|---|---|
| UC-SUP-001 | Implemented (backend and web); revised 2026-11-23 with increment 6c-1: `payablesBalance` and `payablesTotal` (A3), "Saldo CxP" tile and column (TC-SUP-001-08..11; the api tests live in `purchasing`, `SupplierBalanceApiTest`, since the invoices that make a balance are `purchasing`'s) |
| UC-SUP-002 | Implemented (backend and web); revised 2026-11-23 with increment 6c-1: `payablesBalance` (A2) and the section "Facturas / cuentas por pagar" (A3; TC-SUP-002-06 in `purchasing`'s `SupplierBalanceApiTest`, TC-SUP-002-07); the section "Pagos" and "Registrar pago" (A4) built in the web 2026-11-23 with increment 6c-2 (the latest 10 payments; "Registrar pago" needs `payablesBalance`, so also `supplier_invoice.read`), tested by TC-PAY-008-01 |
| UC-SUP-003 | Implemented (backend and web) |
| UC-SUP-004 | Implemented (backend and web) |
| UC-SUP-005 | Implemented (backend and web) |
| UC-SUP-006 | Implemented (backend and web) |
| UC-SUP-007 | Implemented (backend and web) |
| UC-SUP-008 | Implemented (backend and web); E5 (open payables, `SUP_HAS_BALANCE`): backend and web with increment 6c-1 (`partners.api.SupplierHolds`, implemented by `purchasing`; the deactivation dialog says the refusal with the balance formatted) |
| UC-SUP-009 | Implemented (backend and web) |

Note of increment 7b-1 (2026-11-24, the carry-over of 7a: "decide the suppliers' two locks"): a supplier has two locks.

- `partners.sup.SupplierService` locks it `FOR UPDATE`, for its own changes. That is the lock an `UPDATE` of its NIT, a column of a unique index, takes anyway.
- `partners.api.Suppliers.lock` locks it `FOR NO KEY UPDATE`, for the writers of its invoices and payments.

The two conflict, so a stop and an invoice of one supplier run one after the other. They stay as built: the rule written with the sales design ("Partners' rows are locked before anything that references them", `UseCase-SAL.md`, "Entities") already holds for suppliers. Every invoice and payment writer takes `Suppliers.lock` before it inserts a row with a foreign key to the supplier, and before the balance trigger creates its `supplier_balance` row (UC-PAY-003, UC-PAY-008 and UC-PAY-009, "Lock order"). No behaviour or test changes.

Slice T-SUP (designed 2026-12-08, the user's approved list; stages: 1 the text, 2 the origin, the defaults, the role `SUPPLIERS_FOREIGN` and the open-orders hold, 3 the documents and UC-INT-008, 4 the web and the seeds, 5 the third parties, 6 the `THIRD_PARTY` subject's migration): the revisions of UC-SUP-001..004 and UC-SUP-008 are built in the backend with stage 2 (2026-12-08: migrations `coa_suppliers_foreign_role` and `sup_supplier_origin`; TC-SUP-001-12, TC-SUP-003-11..14, TC-SUP-004-16, TC-SUP-008-05, TC-PAY-003-46, TC-COA-007-16; the web with stage 4, 2026-12-08: the dialog's origin, country and foreign tax id, the regimes "Por verificar", the defaults CHEQUE and 0 days, the list's filter "Origen" and the page's origin, TC-SUP-001-13, TC-SUP-003-15; `SUPPLIERS_FOREIGN` on 211010105 in seed 070); UC-SUP-020..023 are built (backend stage 3, web stage 4: the page's tabs "Datos", "Documentos" and, for a LOCAL supplier and `dte_import.read`, "DTE SAT recibidos", UC-INT-008); UC-SUP-024..031 are designed. The EXTERIOR demo supplier and the demo third party the list's last stage seeds are not seeded yet: the first company's five suppliers are counted by the e2e (TC-SUP-001-01, TC-SUP-002-05) and read by the purchasing specs. **UC-SUP-024..031 wait on the client's confirmation of a real case** (N-8); the payment side (a cheque naming a party, its fingerprint) is slice 14b's, on `partners.api.ThirdParties.lock`.

| UC | Status |
|---|---|
| UC-SUP-020 | Implemented (backend and web): backend with slice T-SUP stage 3 (2026-12-08: `V20261209000500__sup_supplier_document`, `SupplierDocuments.kt`; the store's PDF signature and attachment disposition in `platform`), web with its stage 4 (the tab "Documentos", `supplier-documents.ts`, `document-dialog.ts`; TC-SUP-022-05, TC-SUP-023-05) |
| UC-SUP-021 | Implemented (backend and web): backend with slice T-SUP stage 3 (2026-12-08: `V20261209000500__sup_supplier_document`, `SupplierDocuments.kt`; the store's PDF signature and attachment disposition in `platform`), web with its stage 4 (the tab "Documentos", `supplier-documents.ts`, `document-dialog.ts`; TC-SUP-022-05, TC-SUP-023-05) |
| UC-SUP-022 | Implemented (backend and web): backend with slice T-SUP stage 3 (2026-12-08: `V20261209000500__sup_supplier_document`, `SupplierDocuments.kt`; the store's PDF signature and attachment disposition in `platform`), web with its stage 4 (the tab "Documentos", `supplier-documents.ts`, `document-dialog.ts`; TC-SUP-022-05, TC-SUP-023-05) |
| UC-SUP-023 | Implemented (backend and web): backend with slice T-SUP stage 3 (2026-12-08: `V20261209000500__sup_supplier_document`, `SupplierDocuments.kt`; the store's PDF signature and attachment disposition in `platform`), web with its stage 4 (the tab "Documentos", `supplier-documents.ts`, `document-dialog.ts`; TC-SUP-022-05, TC-SUP-023-05) |
| UC-SUP-010 | Implemented (backend and web): slice 14b stage 4 (2026-12-11; `partners.emp`, `V20261211120000__sup_employee`; web `employees-page.ts`, `/socios/empleados`, the menu entry "Empleados" in "Nómina") |
| UC-SUP-011 | Implemented (backend and web): slice 14b stage 4 (2026-12-11; web `employee-page.ts`) |
| UC-SUP-012 | Implemented (backend and web): slice 14b stage 4 (2026-12-11; web `employee-dialog.ts`; the link to a user, `userId`, is the API's only, until payroll needs it on screen) |
| UC-SUP-013 | Implemented (backend and web): slice 14b stage 4 (2026-12-11; web `employee-dialog.ts`; `userId` as UC-SUP-012) |
| UC-SUP-014 | Implemented (backend and web): slice 14b stage 4 (2026-12-11; web: the employee's page, the button disabled with its reason for who set the details) |
| UC-SUP-015 | Implemented (backend and web): slice 14b stage 4 (2026-12-11; web: the confirmation with its reason on the employee's page) |
| UC-SUP-024 | Designed (slice T-SUP); a real case to confirm with the client |
| UC-SUP-025 | Designed (slice T-SUP); a real case to confirm with the client |
| UC-SUP-026 | Designed (slice T-SUP); a real case to confirm with the client |
| UC-SUP-027 | Designed (slice T-SUP); a real case to confirm with the client |
| UC-SUP-028 | Designed (slice T-SUP); a real case to confirm with the client |
| UC-SUP-029 | Designed (slice T-SUP); a real case to confirm with the client |
| UC-SUP-030 | Designed (slice T-SUP); a real case to confirm with the client |
| UC-SUP-031 | Designed (slice T-SUP); a real case to confirm with the client |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-SUP-005..007, UC-SUP-029, UC-SUP-030 |
| `AUTH_FORBIDDEN` | 403 | UC-SUP-001..015, UC-SUP-020..031 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-SUP-001..015, UC-SUP-020..031 |
| `CSRF_TOKEN_INVALID` | 403 | UC-SUP-003..009, UC-SUP-012..015, UC-SUP-021..023, UC-SUP-026..031 |
| `FILE_NOT_UPLOADED` | 422 | UC-SUP-022, UC-SUP-028 |
| `FILE_TOO_LARGE` | 422 | UC-SUP-021, UC-SUP-022, UC-SUP-027, UC-SUP-028 |
| `FILE_TYPE_NOT_ALLOWED` | 422 | UC-SUP-021, UC-SUP-022, UC-SUP-027, UC-SUP-028 |
| `FILE_UPLOAD_NOT_FOUND` | 422 | UC-SUP-022, UC-SUP-028 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-SUP-003, UC-SUP-012, UC-SUP-026 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-SUP-003, UC-SUP-012, UC-SUP-026 |
| `PAGE_SIZE_INVALID` | 400 | UC-SUP-001, UC-SUP-010, UC-SUP-024 |
| `QUERY_PARAM_INVALID` | 400 | UC-SUP-001, UC-SUP-010, UC-SUP-020, UC-SUP-024 |
| `RESOURCE_NOT_FOUND` | 404 | UC-SUP-002..009, UC-SUP-011, UC-SUP-013..015, UC-SUP-020..023, UC-SUP-025, UC-SUP-027..031 |
| `SERVICE_UNAVAILABLE` | 503 | UC-SUP-003, UC-SUP-012, UC-SUP-026 |
| `SORT_FIELD_INVALID` | 400 | UC-SUP-001, UC-SUP-010, UC-SUP-020, UC-SUP-024 |
| `SUP_DOCUMENT_LIMIT` | 422 | UC-SUP-022 |
| `SUP_DOCUMENT_STATUS_INVALID` | 409 | UC-SUP-023 |
| `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED` | 409 | UC-SUP-014 |
| `SUP_EMPLOYEE_BANK_MISSING` | 422 | UC-SUP-014 |
| `SUP_EMPLOYEE_BANK_SELF_VERIFY` | 422 | UC-SUP-014 |
| `SUP_EMPLOYEE_STATUS_INVALID` | 409 | UC-SUP-014, UC-SUP-015 |
| `SUP_HAS_BALANCE` | 409 | UC-SUP-008 |
| `SUP_HAS_OPEN_ORDERS` | 409 | UC-SUP-008 |
| `SUP_NOT_QUALIFIED` | 422 | UC-SUP-005, UC-SUP-006 |
| `SUP_STATUS_INVALID` | 409 | UC-SUP-004..009, UC-SUP-029 |
| `SUP_THIRD_PARTY_DPI_DUPLICATE` | 409 | UC-SUP-026 |
| `SUP_THIRD_PARTY_PROOF_MISSING` | 422 | UC-SUP-029 |
| `SUP_THIRD_PARTY_STATUS_INVALID` | 409 | UC-SUP-027..031 |
| `VALIDATION_FAILED` | 400 | UC-SUP-003, UC-SUP-004, UC-SUP-007, UC-SUP-012, UC-SUP-013, UC-SUP-015, UC-SUP-008, UC-SUP-021..023, UC-SUP-026, UC-SUP-028, UC-SUP-030, UC-SUP-031 |
| `VERSION_CONFLICT` | 412 | UC-SUP-004..009, UC-SUP-013..015, UC-SUP-022, UC-SUP-023, UC-SUP-028..031 |
| `VERSION_REQUIRED` | 428 | UC-SUP-004..009, UC-SUP-013..015, UC-SUP-022, UC-SUP-023, UC-SUP-028..031 |

Field error codes added for this module to the generic list: `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `employee.read` | UC-SUP-010, UC-SUP-011; the name of an employee a manual entry names (UC-JRN-003) | `ADMIN`, `CONTADOR`, `FIN_GER`, `TESORERIA`, `AUDITOR` |
| `employee.create` | UC-SUP-012 | `ADMIN`, `CONTADOR` |
| `employee.update` | UC-SUP-013 | `ADMIN`, `CONTADOR` |
| `employee.verify` | UC-SUP-014 | `ADMIN`, `FIN_GER` |
| `employee.block` | UC-SUP-015 | `ADMIN`, `FIN_GER` |
| `supplier.read` | UC-SUP-001, UC-SUP-002, UC-SUP-020, UC-SUP-024, UC-SUP-025 | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `AUDITOR` |
| `supplier.create` | UC-SUP-003, UC-SUP-026..028 | `ADMIN`, `COMPRAS_AUX` |
| `supplier.update` | UC-SUP-004, UC-SUP-021, UC-SUP-022, UC-SUP-023 (with `supplier.block`) | `ADMIN`, `COMPRAS_AUX` |
| `supplier.review` | UC-SUP-005, UC-SUP-007 (under review) | `ADMIN`, `COMPRAS_REV` |
| `supplier.approve` | UC-SUP-006, UC-SUP-007 (awaiting approval), UC-SUP-029, UC-SUP-030 | `ADMIN`, `LOG_GER` |
| `supplier.block` | UC-SUP-008, UC-SUP-009, UC-SUP-023 (with `supplier.update`), UC-SUP-031 | `ADMIN`, `LOG_GER` |

Audit actions written by this module: `supplier.create`, `supplier.update`, `supplier.validate`, `supplier.approve`, `supplier.reactivate` (INFO), `supplier.reject`, `supplier.deactivate` (WARNING), entity type `supplier`. Since slice T-SUP: `supplier_document.attach` (INFO) and `supplier_document.remove` (WARNING), entity type `supplier_document`; `third_party.request`, `third_party.proof`, `third_party.approve` (INFO), `third_party.reject`, `third_party.deactivate` (WARNING), entity type `authorised_third_party`. UC-SUP-002's tab "DTE SAT recibidos" reads UC-INT-008 with `dte_import.read`. Since slice 14b stage 4: `employee.create`, `employee.update`, `employee.verify_bank`, `employee.reactivate` (INFO), `employee.deactivate` (WARNING), entity type `employee`; the account number masked to its last four characters in every event, the CUI and NIT whole as a supplier's NIT.
