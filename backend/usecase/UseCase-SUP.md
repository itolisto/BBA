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

- [UC-SUP-001: List suppliers](SUP/UC-SUP-001.md)

- [UC-SUP-002: See a supplier and its approval history](SUP/UC-SUP-002.md)

- [UC-SUP-003: Request a new supplier](SUP/UC-SUP-003.md)

- [UC-SUP-004: Change a supplier](SUP/UC-SUP-004.md)

- [UC-SUP-005: Validate a supplier](SUP/UC-SUP-005.md)

- [UC-SUP-006: Approve a supplier](SUP/UC-SUP-006.md)

- [UC-SUP-007: Reject a supplier](SUP/UC-SUP-007.md)

- [UC-SUP-008: Deactivate or block a supplier](SUP/UC-SUP-008.md)

- [UC-SUP-009: Reactivate a supplier](SUP/UC-SUP-009.md)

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

- [UC-SUP-010: List employees](SUP/UC-SUP-010.md)

- [UC-SUP-011: See an employee](SUP/UC-SUP-011.md)

- [UC-SUP-012: Register an employee](SUP/UC-SUP-012.md)

- [UC-SUP-013: Change an employee](SUP/UC-SUP-013.md)

- [UC-SUP-014: Verify an employee's bank details](SUP/UC-SUP-014.md)

- [UC-SUP-015: Deactivate or reactivate an employee](SUP/UC-SUP-015.md)

- [UC-SUP-020: List a supplier's documents](SUP/UC-SUP-020.md)

- [UC-SUP-021: Ask to upload a supplier's document](SUP/UC-SUP-021.md)

- [UC-SUP-022: Attach a supplier's document](SUP/UC-SUP-022.md)

- [UC-SUP-023: Remove a supplier's document](SUP/UC-SUP-023.md)

- [UC-SUP-024: List authorised third parties](SUP/UC-SUP-024.md)

- [UC-SUP-025: See an authorised third party](SUP/UC-SUP-025.md)

- [UC-SUP-026: Request an authorised third party](SUP/UC-SUP-026.md)

- [UC-SUP-027: Ask to upload a third party's proof](SUP/UC-SUP-027.md)

- [UC-SUP-028: Attach a third party's proof](SUP/UC-SUP-028.md)

- [UC-SUP-029: Approve an authorised third party](SUP/UC-SUP-029.md)

- [UC-SUP-030: Reject an authorised third party](SUP/UC-SUP-030.md)

- [UC-SUP-031: Inactivate an authorised third party](SUP/UC-SUP-031.md)

## Implementation Status

Built 2026-11-21: backend `partners.sup` and `approval` (ADR-0017), migrations `apr_approval_round` and `sup_supplier`, demo suppliers `db/seeds/080_demo_suppliers.sql`; web area `partners` (`/socios/proveedores`, its page, the tray at `/socios/proveedores/aprobaciones`). The form is one dialog with the four groups as sections, not tabs. The accounts and the cost centre are offered only to who may read them (`account.read`, `dimension.read`). `COMPRAS_AUX` holds `account.read` (user decision 2026-11-21), so the buyer sets a supplier's accounts; it has no `dimension.read`, so the cost centre is set by the administrator. Whoever reactivates a blocked supplier submits its new round and cannot approve it (BR-APR-002): a company with one logistics manager has the administrator approve it (user decision 2026-11-21: kept as the segregation rule working).

Changed 2026-11-23 (the money parts, user's "all of it now"): `partners.api.SupplierHolds` gained `balances(ids, permissions)` and `total(permissions)`, implemented by `purchasing` (`SupplierInvoiceHolds`) from C-004; the implementation answers `null` unless the permissions hold `supplier_invoice.read`, so `partners` never names `purchasing`'s codes. `partners` adds the parts of every holder and answers `null` when there is none or one of them hides its part (a partial sum would read as the whole). Every answer of UC-SUP-001..009 carries `payablesBalance` on the same terms. The list's answer is `SupplierListResponse` (the list shape plus `payablesTotal`). The web: the tile and column "Saldo CxP" on the list, and on the supplier's page the section "Facturas / cuentas por pagar" (UC-PAY-001 with `supplierId`), "Utilizado", "Registrar factura" and "Ver cuentas por pagar". The supplier dialog's payables and IVA credit pickers offer only the accounts BR-SUP-010 allows (the role's account and its posting siblings, not named by another role, not a bank account's ledger account the user can see), keeping a supplier's current account listed; without the system accounts they fall back to every active posting account and the API refuses.

Changed 2026-11-23 (security review of 6c-1, user's decisions): the ISR and IVA regimes, the withholding mode, "ISR pagado directamente" and the payables and IVA credit accounts are sensitive (BR-SUP-001, `SupplierField`; TC-SUP-004-12), so changing one on an ACTIVO supplier restarts its approval, and on a stopped one is refused until it is reactivated (E6); the web's warning follows (`SENSITIVE_FIELDS` in `supplier-rules.ts`). The payables and IVA credit accounts must stand beside their role's account (BR-SUP-010, E4; TC-SUP-003-10), one test in `partners.api.SupplierAccounts` that the invoice's posting asks again (UC-PAY-003 E16). The account pickers of the supplier dialog still offer every active posting account; an account outside the group is refused under its field.

Changed 2026-11-24 (security review of 6c-2, user's decisions): switching on "datos bancarios verificados" or "perfil fiscal verificado" is sensitive (BR-SUP-001; `SupplierField.verificationMark` and `sensitiveChange`, which looks at the value, so a mark switched off is saved in place; TC-SUP-004-13), and a change of the ISR regime, the withholding mode, "ISR pagado directamente" or the IVA regime clears "perfil fiscal verificado" as the NIT does (BR-SUP-009; `SupplierField.fiscalDetail`; TC-SUP-004-14). The dialog's warning follows (`restartsApproval` and `stoppedSensitive` in `supplier-rules.ts` take the changed values, not only their names).

Changed 2026-11-24 (security review of 7a and the user's decisions of the same day, with the customers): the own IVA credit account is only the `VAT_CREDIT` role's account (BR-SUP-010; `partners.common.RoleSiblingAccounts.ROLE_ONLY`, so the save and `purchasing`'s posting, UC-PAY-003 E16, both refuse one beside it; TC-SUP-003-10, TC-PAY-003-05, TC-PAY-003-31), and the dialog shows the system account instead of a picker; a change of the legal name clears "perfil fiscal verificado" in place, and marking it again in the same change restarts approval (BR-SUP-009; `SupplierField.fiscalDetail`; TC-SUP-004-15); NITs are compared and stored without leading zeros (BR-SUP-007; `PartnerText.parseNit`; the migration `sup_nit_leading_zeros` normalised the stored ones and the check refuses a leading zero; TC-SUP-003-05, TC-SUP-003-09); final approval checks BR-SUP-006 again (E5, TC-SUP-006-07). The web: the duplicate NIT says "Ya existe otro proveedor con ese NIT.", the dialog switches a verification mark off when what it verified changes (the NIT, the legal name, the tax fields; and "datos bancarios verificados" for the bank details and the payment method, which the API already did, BR-SUP-009) and says why, and the tray "Aprobación de proveedores" reads every page of the list instead of the first 200.

| UC | Status |
|---|---|
| UC-SUP-001 | Implemented (backend and web); revised 2026-11-23 with increment 6c-1: `payablesBalance` and `payablesTotal` (A3), "Saldo CxP" tile and column (TC-SUP-001-08..11; the api tests live in `purchasing`, `SupplierBalanceApiTest`, since the invoices that make a balance are `purchasing`'s) Revision UX-19 (`barred` on each queue item, BR-APR-008): backend built 2026-12-21 (track `api-queues`, TC-SUP-001-14), web adoption pending. Revision PARTNERS-09 (`round` people named, `waitingSince`): built 2026-12-21; web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): web adopts `barred` on the tray and the list (a reason line, no action). |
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
