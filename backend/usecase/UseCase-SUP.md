# UseCase-SUP

## Module Overview

The suppliers of a company and their approval: a supplier is requested by one person, validated by a second and approved by a third before purchases, invoices and imports may use it (BR-SUP-003, BR-APR-002). A change to its NIT, bank details, payment method, credit terms, tax regimes and withholding, or its payables or IVA credit account sends it through approval again (BR-SUP-001). Backend module `partners`, package `partners.sup`; the rounds and steps of an approval are kept by the module `approval` (ADR-0017). Web area `partners` ("Socios de negocio").

Written 2026-11-21 (roadmap increment 4, approved by the user: "go with recommendation", with the answers c-01, c-04 and c-05 of 2026-11-20).

Not written yet, with where each belongs:

- The supplier's ISR withholdings on its page: UC-PAY (a later increment). Its payments and "Registrar pago" are UC-SUP-002's section "Pagos", revised with increment 6c-2 (built 2026-11-23; the payments are UC-PAY-006..011). The supplier's payables balance on the list ("Saldo CxP", a column and a tile) and on its page (with "Utilizado" against the credit limit and its invoices, through UC-PAY-001) are UC-SUP-001 and UC-SUP-002, built with increment 6c-1 (revised 2026-11-23, the user's "all of it now"); the refusal to stop a supplier with open payables (BR-SUP-002) is UC-SUP-008 E5, built with increment 6c-1.
- Approval plans a company configures (its own amount tiers and options): not designed (ADR-0017); the plans in force are shown read only since slice 23a (UC-APR-001).

## Entities

| Table | Scope | Holds |
|---|---|---|
| `supplier` | tenant, RLS (owner `partners`) | `code` (`PRV-YYYY-NNNNNN`, unique), `status`, `current_round_id` (the open or last round, a composite foreign key to `approval_round`), `legal_name`, `trade_name`, `nit` (normalised: digits and `K`, without leading zeros, unique), `description`, `products`, `contact_name`, `email`, `phone`, `address`, the qualification marks `legal_docs_reviewed`, `due_diligence_done`, `conflict_of_interest_reviewed`, `fiscal_verified`, `bank_verified`; `isr_regime`, `vat_regime`, `isr_withholding_mode`, `isr_paid_directly`; `usual_purchase_type`, `suggested_cost_center_id`; the accounts `debit_account_id`, `vat_credit_account_id`, `payables_account_id`, `isr_withheld_account_id`, `payment_account_id` (each nullable, composite foreign keys to `account`); `credit_limit` (cents), `credit_days`, `currency`, `payment_method`, `bank_name`, `bank_account_type`, `bank_account_number`, `beneficiary`; `stop_reason`, `stopped_at`, `stopped_by` (why and when it became INACTIVO or BLOQUEADO); standard columns |
| `approval_round` | tenant, RLS (owner `approval`) | `subject_type` (`SUPPLIER`), `subject_id`, `number` (1, 2, … per subject), `status` (`OPEN`, `APPROVED`, `REJECTED`, `SUPERSEDED`), `opened_at`, `closed_at`; one open round per subject |
| `approval_step` | tenant, RLS (owner `approval`) | `round_id`, `kind` (`SUBMIT`, `EDIT`, `VALIDATE`, `APPROVE`, `REJECT`), `actor_id` (a user id), `occurred_at`, `reason` (a rejection's); append-only |

A trigger on `supplier` keeps the transitions of BR-SUP-003 (ACTIVO only from PENDIENTE_APROBACION with its round `APPROVED`, or from INACTIVO) and keeps `code` and `nit` well formed; a trigger on `approval_step` keeps the order of the steps and BR-APR-002, and closes the round (ADR-0017). The supplier's code comes from `numbering` (`NumberSequences.next("PRV", year)`, BR-NUM-002), gap-free. Indexes: `(tenant_id, code)` unique serves the default sort; `(tenant_id, nit)` unique refuses a second supplier with the NIT; `(tenant_id, status, code)` serves the status filter and its counts; the foreign keys to accounts and the cost centre have partial indexes. A company has hundreds of suppliers at most; the search reads them through the tenant's index. EXPLAIN evidence: the migration `sup_supplier`.

Read by other modules, later, through `partners.api` (purchases, invoices and imports read an ACTIVO supplier's terms, accounts and regimes).

## Actors

| Actor | Description |
|---|---|
| Purchasing assistant | Requests and edits suppliers (`supplier.create`, `supplier.update`); profile `COMPRAS_AUX` |
| Purchasing reviewer | Validates or rejects a request (`supplier.review`); profile `COMPRAS_REV` |
| Logistics manager | Gives final approval or rejects, deactivates, blocks and reactivates (`supplier.approve`, `supplier.block`); profile `LOG_GER` |
| Reader | Sees suppliers (`supplier.read`): the profiles above and `CONTADOR`, `TESORERIA`, `AUDITOR` |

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

---

## Use Cases by Actor

### Purchasing assistant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-003 | Request a new supplier | `POST /api/v1/suppliers` | `supplier.create` | BR-SUP-003, BR-SUP-006, BR-SUP-007, BR-SUP-008, BR-SUP-010, BR-NUM-002, BR-APR-005 |
| UC-SUP-004 | Change a supplier | `PATCH /api/v1/suppliers/{id}` | `supplier.update` | BR-SUP-001, BR-SUP-003, BR-SUP-007, BR-SUP-009, BR-SUP-010, BR-APR-002, BR-APR-005 |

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

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SUP-001 | List suppliers | `GET /api/v1/suppliers` | `supplier.read` | BR-SUP-003, BR-APR-005 |
| UC-SUP-002 | See a supplier and its approval history | `GET /api/v1/suppliers/{id}` | `supplier.read` | BR-APR-002, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**The supplier's shape** (`SupplierResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `code` | `PRV-YYYY-NNNNNN` |
| `status` | `PENDIENTE_VALIDACION`, `PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`, `BLOQUEADO` |
| `legalName`, `tradeName`, `nit`, `description`, `products`, `contactName`, `email`, `phone`, `address` | Texts; `nit` normalised; the optional ones `null` when empty |
| `legalDocsReviewed`, `dueDiligenceDone`, `conflictOfInterestReviewed`, `fiscalVerified`, `bankVerified` | Booleans |
| `isrRegime`, `vatRegime`, `isrWithholdingMode`, `isrPaidDirectly` | Codes of the glossary; a boolean |
| `usualPurchaseType`, `suggestedCostCenter` | A code; `{ id, code, name, active }` or `null` |
| `debitAccount`, `vatCreditAccount`, `payablesAccount`, `isrWithheldAccount`, `paymentAccount` | `{ id, code, name, status }` or `null` (the system account of the role applies) |
| `creditLimit`, `creditDays`, `currency`, `paymentMethod`, `bankName`, `bankAccountType`, `bankAccountNumber`, `beneficiary` | Cents; days; `GTQ` or `USD`; codes; texts |
| `stopReason`, `stoppedAt`, `stoppedBy` | Why, when and by whom it became INACTIVO or BLOQUEADO; `null` otherwise |
| `round` | The current round: `{ number, status, submittedBy, validatedBy }` (user ids, `null` while not done), so the screen can say who may act |
| `payablesBalance` | Cents: what the company owes the supplier today, the stored C-004 figure of `purchasing` (its live invoices, less their posted payments from 6c-2), `0` when nothing; `null` when the session does not hold `supplier_invoice.read`. Every endpoint of this file answers it on the same terms (revision of 2026-11-23) |

The request body of UC-SUP-003 and UC-SUP-004 holds the same fields, an account or the cost centre as its id (`debitAccountId`, …, `suggestedCostCenterId`). Limits: `legalName` 1 to 200 characters, `tradeName` and `beneficiary` up to 200, `description` and `products` up to 500, `contactName` up to 120, `email` up to 254 and shaped like an address, `phone` up to 30, `address` up to 300, `bankName` up to 80, `bankAccountNumber` up to 40; `nit` after normalisation 2 to 13 characters, digits with an optional final `K`; `creditLimit` 0 to 99 999 999 999 cents; `creditDays` 0 to 365.

### UC-SUP-001: List suppliers

**Goal:** The user finds a supplier, or sees which ones wait for them.

**Description:** Returns the company's suppliers, by code by default, with a search and a status filter, each with its payables balance, and the company's payables total. The list screen "Proveedores" shows five tiles (all, active, awaiting review, awaiting approval, stopped), each read as the `total` of the list with its status filter and `size=1`, and, for who may read the supplier invoices, a sixth, "Saldo CxP", the company's total (`payablesTotal`), and a column "Saldo CxP". The balances are `purchasing`'s (the supplier invoices, a module above `partners`): `partners` asks `partners.api.SupplierHolds` for the page's balances in one call and for the total, passing the session's permissions, and the implementation decides whether they are shown (`supplier_invoice.read`, the permission of the documents they sum), so `partners` never names `purchasing`'s codes. The tray "Aprobación de proveedores" is the same list with `status=PENDIENTE_VALIDACION` ("Por revisar") or `status=PENDIENTE_APROBACION` ("Por aprobar").

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Socios de negocio, Proveedores, or the tray; searches or filters |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-003, BR-APR-005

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
| 1 | System | An unknown parameter, a `status` outside the six, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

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

#### API Endpoint

`GET /api/v1/suppliers`: synchronous. **Offset pagination** (`page`, `size` up to 200; a company has hundreds of suppliers). Filter whitelist: `q` (at most 50 characters), `status` (repeatable). Sortable fields: `code`, `legalName`; default `code` ascending, the id last. `code` is served by the unique `(tenant_id, code)`; `legalName` has no index of its own, a recorded exception to `backend/CLAUDE.md`, "Lists always have a sort": hundreds of rows per tenant are sorted in memory. `payablesBalance` is not sortable (it is `purchasing`'s figure, not a column of `supplier`). `total` is always present. The answer adds one field to the list shape of `API_CONVENTIONS.md`, section 5: `payablesTotal` (cents or `null`, A3), the company's payables whatever the filters, as UC-PAY-005 adds `totals`.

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

### UC-SUP-002: See a supplier and its approval history

**Goal:** The user reads a supplier's data and who requested, validated and approved it.

**Description:** Returns the supplier and every approval round with its steps, the newest round first, each step with its actor's name. The supplier's page shows the data by the form's four sections, the effective account of each role (the supplier's own, or "Cuenta del sistema: …" for an empty one), the history, and the actions the user may take in the supplier's status: "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear", "Reactivar". An action the user is barred from by segregation of duties is shown disabled with the reason ("Usted envió esta solicitud"). For who may read the supplier invoices (`supplier_invoice.read`) the page has the section "Facturas / cuentas por pagar": the supplier's balance (`payablesBalance`), "Utilizado" (the balance against the credit limit, computed by the web; a limit of 0 is no limit, BR-PAY-003), the supplier's latest invoices read through UC-PAY-001 (`supplierId`, newest first, one page of 10) with a link to all of them, "Registrar factura" (`supplier_invoice.post`, an ACTIVO supplier) to the record page with the supplier chosen (UC-PAY-003), and "Ver cuentas por pagar" (`payment.read`) to the payables report filtered to the supplier (UC-PAY-005). **6c-2 (built 2026-11-23):** for who holds `payment.read`, a section "Pagos": the supplier's latest payments through UC-PAY-006 (`supplierId`, newest first, one page of 10; Fecha, Número, Método, Referencia, Total, Estado, Partida; "Aún no hay pagos registrados." when none) with "Ver todos los pagos", and "Registrar pago" (`payment.prepare`, an ACTIVO supplier with `payablesBalance` above 0) to the payment's page with the supplier chosen (UC-PAY-008 A1). Tested under UC-PAY-008 (TC-PAY-008-01).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a supplier from the list or the tray |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-002, BR-APR-005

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

**Description:** Creates the supplier in PENDIENTE_VALIDACION with the next `PRV` code and opens its first approval round, with the requester as submitter. Saving never makes a supplier usable (BR-SUP-003).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nuevo proveedor" on the list, fills the four tabs, "Enviar a revisión" |

**Preconditions:** Permissions `supplier.read` and `supplier.create`.

**Postconditions (Success):** A supplier in PENDIENTE_VALIDACION with its code; round 1 `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `supplier.create` with the code, the legal name and the NIT.

**Rules:** BR-SUP-003, BR-SUP-006, BR-SUP-007, BR-SUP-008, BR-SUP-010, BR-NUM-002, BR-APR-005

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
| 2 | Web | Shows each error under its field and moves to the first tab with one |

**E3: NIT already used** (at Step 4) `VALIDATION_FAILED` (BR-SUP-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another supplier of the company has the same normalised NIT (leading zeros ignored since 2026-11-24), in any status: field error `NOT_UNIQUE` on `nit`. Two requests at once with one NIT: the unique index refuses the second the same way. No number is taken |
| 2 | Web | Shows "Ya existe otro proveedor con ese NIT." under the field (the area's translation of `NOT_UNIQUE` on `nit`) |

**E4: An account or the cost centre cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-SUP-006, BR-SUP-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account or cost centre of the company: `REFERENCE_NOT_FOUND`; a grouping account: `REFERENCE_NOT_ALLOWED`; an inactive account or cost centre: `REFERENCE_INACTIVE`; a payables account that is not the `SUPPLIERS` role's account or beside it (same parent), or an IVA credit account that is not the `VAT_CREDIT` role's account itself (one beside it is refused since 2026-11-24), or either named by another system role or held by a bank account (active or not), or either while its role names no account: `REFERENCE_NOT_ALLOWED` on `payablesAccountId` or `vatCreditAccountId` (BR-SUP-010) |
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

`POST /api/v1/suppliers`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: the fields of the supplier's shape with ids for the references; absent fields take the defaults of BR-SUP-008 (`creditDays` 30, `currency` `GTQ`, `paymentMethod` `TRANSFERENCIA`, `bankAccountType` `MONETARIA`, `isrRegime` `UTILIDADES`, `vatRegime` `GENERAL_12`, `isrWithholdingMode` `NO_APLICA`, `usualPurchaseType` `INVENTARIO`, every mark `false`, `creditLimit` 0).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "legalName": "Distribuidora La Económica, S.A.", "tradeName": "La Económica", "nit": "4587123-6",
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

### UC-SUP-004: Change a supplier

**Goal:** The purchasing assistant corrects or updates a supplier; a sensitive change goes through approval again.

**Description:** Changes any field of the supplier's shape but its code and status. Which changes start a new round (BR-SUP-001): a change of `nit`, `bankName`, `bankAccountType`, `bankAccountNumber`, `beneficiary`, `paymentMethod`, `creditLimit`, `creditDays`, `isrRegime`, `isrWithholdingMode`, `isrPaidDirectly`, `vatRegime`, `payablesAccountId` or `vatCreditAccountId` (the last six added by the user on 2026-11-23, security review of 6c-1, M2), or `bankVerified` or `fiscalVerified` switched on, from `false` to `true` (added by the user on 2026-11-24, security review of 6c-2, M1: a mark is what lets a supplier be validated and paid electronically, so setting one is checked by a second person; switching one off is saved in place), from any status but INACTIVO and BLOQUEADO (where it is refused until the supplier is reactivated, E6), and any change of a RECHAZADO supplier. A new round sends the supplier to PENDIENTE_VALIDACION (an ACTIVO one stops being usable until it is approved again) with the editor as submitter; an open round is closed as `SUPERSEDED`. Any other change is saved in place; during an open round it is recorded as the editor's `EDIT` step, so the editor cannot validate or approve that round (BR-APR-002). A change of the bank details or the payment method clears `bankVerified`, a change of the NIT, `legalName`, `isrRegime`, `isrWithholdingMode`, `isrPaidDirectly` or `vatRegime` clears `fiscalVerified` (the tax fields and the legal name since 2026-11-24), unless the same change sets the mark (BR-SUP-009); setting it again in that change is switching it back on, so it starts a round, even when the field that cleared it is the legal name (a legal name change alone is saved in place, the mark cleared). The dialog switches the mark off when one of those fields changes and says why; a person who checked again switches it back on, and the warning that the change restarts approval shows. The dialog says before saving when the change will restart approval.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Editar" on the supplier's page, changes, "Guardar" |

**Preconditions:** Permissions `supplier.read` and `supplier.update`.

**Postconditions (Success):** The supplier changed, `version` one higher; when a round starts, status PENDIENTE_VALIDACION and a new `OPEN` round with the editor's `SUBMIT`; an `audit_event` `supplier.update` with the code and the changed fields before and after, and `restartsApproval` true or false.

**Rules:** BR-SUP-001, BR-SUP-003, BR-SUP-007, BR-SUP-009, BR-SUP-010, BR-APR-002, BR-APR-005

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
| 1 | System | As UC-SUP-003 E2 to E4; `code` and `status` give `UNKNOWN_FIELD`; `legalName` and `nit` cannot be `null` (`REQUIRED`); the other texts and references accept `null` |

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

**Description:** Moves an ACTIVO supplier to INACTIVO or BLOQUEADO with a required reason; the supplier keeps its data and history. A supplier with an outstanding payables balance cannot be stopped (BR-SUP-002): built with increment 6c-1 (E5), when supplier invoices exist (UC-PAY-003). `partners` cannot read the payables (they are `purchasing`'s, a module above it), so it declares `partners.api.SupplierHolds` and `purchasing` implements it from its stored `supplier_balance`, the pattern of `ledger.api.AccountHolds` (BR-TRE-007). The stop locks the supplier's row, as an invoice does (UC-PAY-003), so the two never cross.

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
| 3 | System | Validates the body; locks the supplier where the id and the version match; checks it is ACTIVO; asks `SupplierHolds` for its payables balance (E5, increment 6c-1) |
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

**Error codes:** `VALIDATION_FAILED` (400), `SUP_STATUS_INVALID` (409), `SUP_HAS_BALANCE` (409, increment 6c-1), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

E5 is tested by TC-PAY-003-25 (`UseCase-PAY.md`).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-008-01 | Block on screen | An active supplier of the second demo company | The logistics manager blocks it with a reason | The notice; "Bloqueado" and the reason on the page | "Reactivar" offered | e2e |
| TC-SUP-008-02 | Deactivated and blocked | Two active suppliers | `INACTIVO` with a reason; `BLOQUEADO` with a reason | `200` each | Stop fields set; `audit_event` `supplier.deactivate` WARNING with status and reason | api |
| TC-SUP-008-03 | Invalid body, wrong status | An active supplier; one under review | `{ "status": "BAJA" }`; `{ "status": "INACTIVO" }`; the second with a valid body | `400` with `NOT_ALLOWED_VALUE` and `REQUIRED`; `409 SUP_STATUS_INVALID` | | api |
| TC-SUP-008-04 | Stale version, no permission, not found | An active supplier | `If-Match: "0"`; as the reviewer; another tenant's id | `412`; `403` with `supplier.block`; `404` | | api |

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

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-SUP-005..007 |
| `AUTH_FORBIDDEN` | 403 | UC-SUP-001..009 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-SUP-001..009 |
| `CSRF_TOKEN_INVALID` | 403 | UC-SUP-003..009 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-SUP-003 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-SUP-003 |
| `PAGE_SIZE_INVALID` | 400 | UC-SUP-001 |
| `QUERY_PARAM_INVALID` | 400 | UC-SUP-001 |
| `RESOURCE_NOT_FOUND` | 404 | UC-SUP-002..009 |
| `SERVICE_UNAVAILABLE` | 503 | UC-SUP-003 |
| `SORT_FIELD_INVALID` | 400 | UC-SUP-001 |
| `SUP_HAS_BALANCE` | 409 | UC-SUP-008 |
| `SUP_NOT_QUALIFIED` | 422 | UC-SUP-005, UC-SUP-006 |
| `SUP_STATUS_INVALID` | 409 | UC-SUP-004..009 |
| `VALIDATION_FAILED` | 400 | UC-SUP-003, UC-SUP-004, UC-SUP-007, UC-SUP-008 |
| `VERSION_CONFLICT` | 412 | UC-SUP-004..009 |
| `VERSION_REQUIRED` | 428 | UC-SUP-004..009 |

Field error codes added for this module to the generic list: `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `supplier.read` | UC-SUP-001, UC-SUP-002 | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `AUDITOR` |
| `supplier.create` | UC-SUP-003 | `ADMIN`, `COMPRAS_AUX` |
| `supplier.update` | UC-SUP-004 | `ADMIN`, `COMPRAS_AUX` |
| `supplier.review` | UC-SUP-005, UC-SUP-007 (under review) | `ADMIN`, `COMPRAS_REV` |
| `supplier.approve` | UC-SUP-006, UC-SUP-007 (awaiting approval) | `ADMIN`, `LOG_GER` |
| `supplier.block` | UC-SUP-008, UC-SUP-009 | `ADMIN`, `LOG_GER` |

Audit actions written by this module: `supplier.create`, `supplier.update`, `supplier.validate`, `supplier.approve`, `supplier.reactivate` (INFO), `supplier.reject`, `supplier.deactivate` (WARNING), entity type `supplier`.
