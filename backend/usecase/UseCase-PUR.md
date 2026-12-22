# UseCase-PUR

## Module Overview

The company's purchase orders: a buyer prepares an order to an active supplier as a draft, with its lines, and sends it for approval; one person other than the submitter approves it in one step up to Q25,000.00, and above Q25,000.00 a reviewer reviews it and a third person authorises it with a higher permission (BR-PUR-001, R3 since slice 12c). The steps are a round of the approval engine of ADR-0017, whose step count the database takes from the order's approval level (ADR-0017, amendments 2 and 5). An approved order can be cancelled while nothing is invoiced against it; a draft can be changed, submitted or cancelled by its creator only (BR-PUR-002). A purchase order posts nothing to the ledger and moves no stock (the prototype's "no contabiliza"). Backend module `purchasing`, package `com.bbacore.purchasing.pur`; the rounds and steps are kept by the module `approval`. Web area `purchasing` ("Compras"), routes `/compras/ordenes/...`.

Written 2026-11-23 (roadmap increment 6b, approved by the user: "continue", with c-11 taken as option (a) for a Draft rule only; the answer page does not record c-11 yet).

**Prices include IVA.** A line's unit price is the price the supplier quotes, IVA included, as supplier invoices are entered; the order's total, and so its approval level and the quote threshold, include IVA (BR-PUR-001, c-11 option (a), still to be answered on the answer page). Quetzales only (`GTQ`); dollar orders come with increment 10.

Not written yet, with where each belongs:

- Payments, ISR withholding and expenses: UC-PAY (payments UC-PAY-006..011, designed with increment 6c-2; the others later).

**Supplier invoices (increment 6c-1, designed and built 2026-11-23).** Supplier invoices, the match of an invoice to an order and its lines (BR-PUR-004, BR-PUR-005) and the payables are UC-PAY-001..005 (`UseCase-PAY.md`, the same module, package `purchasing.pay`). They change this file: the statuses `FACTURADA_PARCIAL` and `FACTURADA` (set by UC-PAY-003 and UC-PAY-004, never by an action of this file), the order's invoices and invoiced quantities on its page (UC-PUR-002), the status filter (UC-PUR-001), the cancel refused once anything is invoiced (UC-PUR-009), the orders open for invoicing (UC-PUR-010, new), and two checks added to the status guard (L1, L2, "Entities"). The test cases of the changes to built use cases are written under UC-PAY-003 (its "Test Cases" says which), so the built ones kept their status while 6c-1 was designed; 6c-1 is built (backend and web, 2026-11-23).
- Attaching the quote's file: when files are stored (`API_CONVENTIONS.md`, section 10); until then the quote is a text reference (BR-PUR-003).
- Receiving goods against an order: not in the prototype (only text, L6075, L7313) and not asked for.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `purchase_order` | tenant, RLS (owner `purchasing`) | `revision_no` (since slice 12c stage 4: the approved revision its content is, 0 the original, BR-PUR-010), `number` (`OC-YYYY-NNNNNN`, BR-NUM-002, unique per tenant, never changes), `order_date`, `required_date` (not before `order_date`), `supplier_id` (a composite foreign key to `supplier`), `branch_id` (a composite foreign key to `branch`), `cost_center_id` (nullable, a composite foreign key to `cost_center`), `quote_reference` (null or 1 to 60, trimmed), `notes` (null or 1 to 500), `currency` (`GTQ`, by a check), `status` (`BORRADOR`, `PENDIENTE_REVISION`, `PENDIENTE_AUTORIZACION`, `APROBADA`, `RECHAZADA`, `CANCELADA`; `FACTURADA_PARCIAL` and `FACTURADA` with increment 6c-1), `total` (cents, the sum of the lines' amounts), `line_count` (1 to 50), `approval_level` (smallint, a generated column: 1 when `total` ≤ 500 000, 2 when ≤ 2 500 000, else 3), `current_round_id` (nullable while a draft, a composite foreign key to `approval_round`), `cancel_reason`, `cancelled_at`, `cancelled_by`; standard columns Since V270 T-BUD B3 (BR-PUR-026, migration `pur_order_budget_columns`): `business_line_id` (nullable, an active business line, composite foreign key to `business_line`; partial index `purchase_order_business_line_idx`), an optional dimension an invoice that bills the order proposes; an order saved before keeps it null. |
| `purchase_order_line` | tenant, RLS (owner `purchasing`) | `order_id`, `line_no` (1 to 50), `kind` (`INVENTARIO`, `ACTIVO_FIJO`, `GASTO`), `product_id` (an `INVENTARIO` line's only, a composite foreign key to `product`), `description` (null or 1 to 200; required unless `INVENTARIO`), `quantity` (thousandths, 1 to 1 000 000 000), `unit_price` (cents, 1 to 1 000 000 000 000), `amount` (cents, a generated column: quantity × unit price / 1000 rounded half up, computed in `numeric`; from 1 to 1 000 000 000 000 by a check); primary key `(tenant_id, order_id, line_no)` Since V270 T-BUD B3 (BR-PUR-026): `account_id` (nullable, composite foreign key to `account`; partial index `purchase_order_line_account_idx`): the account a `GASTO` or `ACTIVO_FIJO` line saved from B3 names, null on an `INVENTARIO` line (check `purchase_order_line_account_kind_ck`: `kind <> 'INVENTARIO' OR account_id IS NULL`) and on every line saved before; the application requires it on a new `GASTO` or `ACTIVO_FIJO` line (`PUR_LINE_ACCOUNT_REQUIRED`). |
| `purchase_order_revision` | tenant, RLS (owner `purchasing`; slice 12c stage 4, BR-PUR-010) | `order_id`, `revision_no` (1, 2, … per order, unique), `invoice_id` (the `DIFERENCIA_RECHAZADA` invoice that prompted it), `reason` (1 to 500), `quote_reference`, `total` and `line_count` (its proposed content), `approval_level` (generated, BR-PUR-001), `status` (`PENDIENTE_REVISION`, `PENDIENTE_AUTORIZACION`, `APROBADA`, `RECHAZADA`, `RETIRADA`), `current_round_id` (its `PURCHASE_ORDER_REVISION` round), standard columns. One pending per order (`purchase_order_revision_pending_uq`); never deleted; its content never changes |
| `purchase_order_revision_line` | tenant, RLS (owner `purchasing`) | The order's lines as proposed: `line_no`, `kind`, `product_id`, `description`, `presentation`, `factor`, `quantity`, `unit_price`, `amount` and `presentation_quantity` (generated, as the order line's), and for an existing line `quantity_before` and `unit_price_before` (the order line at the proposal; `null` on a new line). Written once with its revision Since V270 T-BUD B3: `account_id`, as the order line's (same check and index `purchase_order_revision_line_account_idx`); a kept line copies its order line's, an added line names its own; the order line's guard and the applied-revision check compare it. |
| `import_file` | tenant, RLS (owner `purchasing`; slice 16c, BR-PUR-015) | `number` (`IMP-YYYY-NNNNNN`), `supplier_id` (from abroad), `branch_id`, `file_date`, `eta`, `shipment_ref`, `currency` (`USD`), `rate` and `rate_id` (null until the DUCA), `status` (`ABIERTO`, `CIERRE_SOLICITADO`, `CERRADO`, `CANCELADO`), `rubros_reviewed`, the close's columns (`current_round_id`, `close_entry_id`, `closed_on`, slice 16d), the cancellation, the standard columns |
| `import_file_line` | tenant, RLS (owner `purchasing`) | `file_id`, `line_no`, `product_id`, `quantity`, `amount_usd`, and `base_gtq`, `allocated`, `landed_total` (null until the close, slice 16d) |
| `import_duca` | tenant, RLS (owner `purchasing`; BR-PUR-017) | `file_id`, `duca_number`, `duca_date`, `rate`, `rate_id`, `rate_date`, `dai`, `iva`, the three accounts it posted to, `status` (`CONTABILIZADA`, `ANULADA`), `entry_id`, the void's trace |
| `import_file_advance` | tenant, RLS (owner `purchasing`; BR-PUR-021) | `file_id`, `advance_id`, `attached_at`/`attached_by`, `detached_at`/`detached_by`/`detached_reason`; one live row per advance |
| `approval_round`, `approval_step` | tenant, RLS (owner `approval`) | As in `UseCase-SUP.md`, with `subject_type` `PURCHASE_ORDER` and the round's `step_count` (ADR-0017, amendments 2 and 5): since R3 (slice 12c, 2026-12-07) 1 for a level-1 or level-2 order (`SUBMIT`, then `APPROVE` or `REJECT`), 2 for level 3 (`SUBMIT`, `VALIDATE`, then `APPROVE`; `REJECT` after either); a round opened before R3 keeps its count (2 for level 2) |

**Triggers and checks (the database keeps the invariants, and TC-PUR-005-08 and TC-PUR-007-08 break each one as the owner role).**

- **Status guard** on `purchase_order` (`BEFORE INSERT OR UPDATE`, the pattern of `supplier` and `stock_transfer`, ADR-0017): an insert is `BORRADOR` with no round; the allowed transitions are `BORRADOR` → `PENDIENTE_REVISION` (the current round is `OPEN`, of this order, with no step but its `SUBMIT`), `PENDIENTE_REVISION` → `PENDIENTE_AUTORIZACION` (the round `OPEN` and validated), `PENDIENTE_REVISION` or `PENDIENTE_AUTORIZACION` → `APROBADA` (the round `APPROVED`) or `RECHAZADA` (the round `REJECTED`), `BORRADOR` or `APROBADA` → `CANCELADA` (with `cancel_reason`, `cancelled_at`, `cancelled_by`); `RECHAZADA` and `CANCELADA` are terminal. Once the order is not `BORRADOR`, every column but `status`, `current_round_id` (set only at the submission), the cancel columns and the standard columns is frozen; `number` and `created_by` never change. A change to a draft's content must be made by its creator (`updated_by` = `created_by`), so the creator part of BR-PUR-002 holds without the application. **Built with increment 6c-1** (the guard's rewrite in the migration `pay_supplier_invoice`, `UseCase-PAY.md`, "Entities"): `APROBADA`, `FACTURADA_PARCIAL` and `FACTURADA` move among themselves as the order's live invoices bill it (a deferred check at commit makes the status agree with the billed quantities, BR-PUR-004); `CANCELADA` only from `BORRADOR` or from `APROBADA` with no live invoice line naming the order; **L1**, `RECHAZADA` from `PENDIENTE_AUTORIZACION` is refused when the round's `REJECT` step is by the round's validator (BR-PUR-002, until now the application's check only); **L2**, `PENDIENTE_REVISION` is refused when the total is above 500 000 cents and `quote_reference` is empty (BR-PUR-003, until now UC-PUR-005 E6 only). TC-PAY-003-23 breaks each one.
- **Lines** (`BEFORE INSERT OR UPDATE OR DELETE` on `purchase_order_line`): only while the order is `BORRADOR` (the trigger reads the order's status in the same statement); a line is never updated, a change replaces the lines as a whole (delete and insert). The application role has the delete grant on lines only; this trigger refuses it for any order that is not a draft. No delete grant on `purchase_order`.
- **Totals** (a deferred constraint trigger on both tables, checked at commit): the order's `total` is the sum of its lines' `amount` and `line_count` their number, from 1 to 50, numbered 1 to `line_count`. The application writes `total` and `line_count`; the check makes a wrong one fail the commit.
- **Line shape** (checks): `product_id` set exactly when `kind` is `INVENTARIO`; `description` set unless `kind` is `INVENTARIO`; quantity, unit price and amount within their bounds. That an `INVENTARIO` line's product is an active `PRODUCTO` is the application's (BR-PUR-006, read shared at save and at submission); the foreign key keeps it a product of the company.
- **The round's step count** (a purchasing-owned trigger on `approval_round`, `BEFORE INSERT`, `WHEN (NEW.subject_type = 'PURCHASE_ORDER')`; ADR-0017, amendment 2): reads the order the round names (same tenant), refuses the round when the order is missing or not `BORRADOR`, and sets `step_count` from the order's `approval_level` (since R3, `V20261207234000__pur_order_one_step_r3`: 1 or 2 → 1, 3 → 2; before, 1 → 1, 2 or 3 → 2), refusing a different count sent by the caller. It is the third trigger on a lower module's table that names an upper module's table (`db/CLAUDE.md`, "BBA addition"), in the migration `pur_purchase_order`.

**Lock order.** At creation: the supplier, branch, cost centre and products read `FOR SHARE`, then the `OC` counter (`NumberSequences.next("OC", year)`), then the insert. Every action: the order's row first (`FOR NO KEY UPDATE` where the id and the `If-Match` version match), then the supplier `FOR SHARE` when its status is checked, then the round (through `Approvals`). The same order for every writer, so two actions on one order wait for each other and never deadlock.

**Revisions (slice 12c stage 4, BR-PUR-010).** The proposal locks the order `FOR NO KEY UPDATE` and reads its rejected invoice unlocked (an invoice's discard and comparison lock the invoice, then the order, so they wait for the proposal and then see it), then the products `FOR SHARE`, then opens the round. Each action on a revision locks the revision, then the order, then the round; none touches an invoice. The database's side: `V20261207235100__pur_order_revision` (its header lists the guards and deferred checks; `db/CLAUDE.md`).

Indexes (all start with `tenant_id`, ADR-0004), named by the query they serve: `purchase_order_number_key (tenant_id, number)` unique serves the `number` sort (the number search `q` is a scan of the tenant's rows, about 1 ms at 5 000 orders per tenant: a contains match is not indexable); `purchase_order_date_idx (tenant_id, order_date, number)` the default sort and the date range; `purchase_order_status_idx (tenant_id, status, order_date, number)` the status filter (the review and authorisation trays); `purchase_order_supplier_idx (tenant_id, supplier_id, order_date)` and `purchase_order_branch_idx (tenant_id, branch_id, order_date)` their filters and foreign keys; `purchase_order_total_idx (tenant_id, total, id)` the `total` sort; `purchase_order_cost_center_idx (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL` and `purchase_order_round_idx (tenant_id, current_round_id) WHERE current_round_id IS NOT NULL` the foreign keys; `purchase_order_line` by its primary key `(tenant_id, order_id, line_no)` and `purchase_order_line_product_idx (tenant_id, product_id) WHERE product_id IS NOT NULL` for the product's foreign key. The invoiced quantity of a line is not stored: it is summed from the live supplier invoice lines that name it (`supplier_invoice_line (tenant_id, purchase_order_id, order_line_no)`, UseCase-PAY "Entities"). A company issues hundreds to a few thousand orders a year. EXPLAIN evidence: the migration `pur_purchase_order`.

Read by the supplier invoices of the same module (`purchasing.pay`, UC-PAY-003, UC-PAY-004, which lock the order and set its invoiced statuses), and later by other modules through `purchasing.api` (the fixed assets of UC-AST).

## Actors

| Actor | Description |
|---|---|
| Purchasing assistant | Prepares, changes, submits and cancels their own drafts (`purchase_order.create`); profile `COMPRAS_AUX` |
| Purchasing reviewer | Reviews or rejects a submitted order: approves a level-1 order, validates a level-3 one (R3); cancels an approved one (`purchase_order.review`, `purchase_order.cancel`); profile `COMPRAS_REV` |
| Logistics manager | Approves or rejects an order up to Q25,000.00 in its single step (R3), authorises a reviewed one of a round opened before R3; cancels an approved one (`purchase_order.approve`, `purchase_order.cancel`); profile `LOG_GER` |
| Management | Authorises or rejects a reviewed order above Q25,000.00 (`purchase_order.approve` and `purchase_order.approve_unlimited`); profile `ADMIN` |
| Accountant | Lists a supplier's orders open for invoicing, to bill them (`supplier_invoice.post`, UC-PUR-010); profile `CONTADOR` |
| Reader | Sees purchase orders (`purchase_order.read`): the profiles above and `CONTADOR`, `FIN_GER`, `AUDITOR` |

The administrator holds every permission and is bound by segregation of duties like anyone: an administrator who submitted an order cannot review, authorise or reject it (BR-APR-002).

## Prototype parity

From the prototype inventory of 2026-11-23 (`prototype-scout`, increment 6b, section 1 with the corrections of 14.5 and 14.6): list `orders()` L7313 (bound at L7314; the wrapper L7769-7770 adds nothing), form `window.bba34NewPO` L7315 with `validate` L7308, `save` L7309, `readHeader` L7307, `bba34POSupplierInfo` L7305 and the line functions L7296-7304, helpers `approvalRule` L7285, `statusText` L7287, `currentStep` L7288, `stages` L7311, `actionButtons` L7312, transitions `bba34POReview` L7317, `bba34POApprove` L7318, `bba34POReject` L7319. Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

| Prototype (element and line) | Here | Status |
|---|---|---|
| Menu group "Compras" with "Órdenes de Compra" (L6372) | UC-PUR-001 | same: "Compras" › "Órdenes de compra"; supplier invoices and CxP are UC-PAY-001..005 (increment 6c-1, `UseCase-PAY.md`), the supplier payments "Pagos a proveedores" UC-PAY-006..011 (designed with increment 6c-2); the group's withholdings and expenses deferred: UC-PAY (later increments) |
| `approvalRule` (L7285): up to Q5,000 "Hasta Q5,000", final approver COMPRAS_REV (Supervisor / Revisor de Compras), no manager; up to Q25,000 "Q5,000.01 a Q25,000", LOG_GER (Gerente de Logística); above, "Más de Q25,000", ADMIN (Dirección / Administrador ERP) | UC-PUR-005..008, BR-PUR-001 | same thresholds; deliberate since R3 (slice 12c, c-32 c): one step up to Q25,000.00 (the review or the authorisation at level 1, the authorisation at level 2), two above; by permission (`purchase_order.review`, `purchase_order.approve`, `purchase_order.approve_unlimited`), not by profile, and on the total with IVA (c-11 option (a)) |
| `bba34POReview` never checks that the reviewer's profile is the tier's final approver (14.5) | UC-PUR-006 | deliberate: the review needs `purchase_order.review` at every level; at level 1 that permission is the final approval (BR-PUR-001) |
| List header text "Plan de autorización configurado: …" and button "+ Nueva orden" (L7313) | UC-PUR-001, UC-PUR-003 | deliberate: the design system's page header "Órdenes de compra" with "Nueva orden" (only with `purchase_order.create`); the levels are told on the new-order page and on each order's page, not as a banner |
| KPI cards Órdenes, En autorización (counts drafts too), Aprobadas, Monto acumulado (sums rejected ones too) (L7313) | UC-PUR-001 | deliberate: replaced by the status filter (chips Borrador, Por revisar, Por autorizar, Aprobadas, Rechazadas, Canceladas); the list keeps no counts (`**Counts:**`), and a sum that mixes rejected orders is not ported |
| Columns OC, Fecha, Proveedor (with the quote or support below), Líneas, Total, Plan (tier and final approver), Estado, Responsables (C, R, A), Acciones (L7313) | UC-PUR-001 | same OC, Fecha, Proveedor, Líneas, Total, Estado; deliberate: "Plan" is "Nivel" (1, 2 or 3); who created, reviewed and authorised is on the order's page (its round's steps); the row opens the order's page, where the actions are; Sucursal added |
| Three-stage stepper under each row "01 Carga, 02 Supervisión, 03 Autorización" (`stages` L7311, `currentStep` L7288) | UC-PUR-002 | deliberate: the order's page shows the timeline of its round (Carga, Revisión, and Autorización for level 2 and 3) with who and when; not repeated on each row |
| No filters, no search, no pagination; sort by date descending, then id descending; empty "Sin órdenes de compra." (L7313) | UC-PUR-001 | deliberate: filters status, supplier, branch, dates and a number search; pages of 50; default order date then number descending (the same idea); the design system's empty state |
| Form "Nueva orden": Proveedor *, options the active suppliers, default the first; info line NIT, credit days, limit, payment method (L7277, L7305) | UC-PUR-003 | same options and info line; deliberate: no default supplier (a wrong default is easy to miss) |
| Fecha OC (default today, no check) and Fecha requerida (default today, no check) (L7315) | UC-PUR-003, BR-PUR-006 | same defaults; deliberate: the order date is not after today and its year is the number's; the required date is not before the order date |
| Sucursal / Agencia (default the shell's branch) and Centro de costo (optional, "Seleccione…") (L7315) | UC-PUR-003, BR-PUR-006 | same fields; deliberate: the branch is required and active, no default (the new system has no current branch); the cost centre is active and offered to who may read cost centres (`dimension.read`), as UC-SUP's |
| Moneda GTQ or USD, a USD order summed as quetzales (L7309, L7308) | UC-PUR-003 | deliberate: quetzales only (`currency` `GTQ`); dollar orders with increment 10 |
| Referencia cotización (text, "COT-4587 / 2026") | UC-PUR-003, BR-PUR-003 | same, up to 60 characters |
| "Adjuntar cotización / soporte" (file input; only the name kept; "en producción se almacenará en la nube") (L7315) | none | deliberate: no file storage yet, the quote is a text reference (BR-PUR-003); the file comes when files are stored (`API_CONVENTIONS.md`, section 10) |
| Observaciones / condiciones (L7315) | UC-PUR-003 | same, up to 500 characters |
| Three blank lines by default (`newLine` L7294), "Agregar" and "Quitar" (L7303-7304) | UC-PUR-003 | deliberate: one line to start, "Agregar línea" up to 50 (BR-PUR-006), "Quitar" while more than one |
| Line Tipo Inventario / Activo fijo / Gasto-servicio; changing it clears the product and the description (L7302) | UC-PUR-003, BR-PUR-006 | same kinds (`INVENTARIO`, `ACTIVO_FIJO`, `GASTO`) and clearing |
| Artículo for Inventario (products of kind PRODUCTO, `productOptions` L7290) or Descripción for the other kinds | UC-PUR-003, BR-PUR-006 | same; deliberate: active products only (BR-PUR-006); an Inventario line may carry a description too |
| Cantidad (step 0.001, three decimals on blur, L7301) and "Precio estimado Q" (two decimals), no IVA shown | UC-PUR-003, BR-PUR-001 | same quantity; deliberate: "Precio unitario (IVA incluido)", the price as quoted (c-11 option (a), BR-PUR-001) |
| Line total `cents(qty, unit)` in floating point (L7283) and footer "TOTAL ESTIMADO" | UC-PUR-003, BR-PUR-006 | deliberate: integer thousandths and cents, the amount rounded half up once per line (ADR-0005); footer "Total (IVA incluido)" |
| Rule text "Plan por monto: <tier> · Autorización final: <final>" (L7299) | UC-PUR-003 | same idea: the summary shows the level the total gives and the steps it needs; who acts is by permission, not by profile name (BR-PUR-001) |
| "Seleccione un proveedor activo." (only existence is checked, L7308) | UC-PUR-003 E3, BR-PUR-007 | deliberate: the server refuses a supplier that is not `ACTIVO` (`REFERENCE_INACTIVE`) |
| "Ingrese al menos una línea con cantidad y precio." | UC-PUR-003 E2 | same: `REQUIRED` on `lines` |
| "Línea N: cantidad y precio deben ser mayores que cero." | UC-PUR-003 E2 | same: `OUT_OF_RANGE` on the line's field |
| "Línea N: seleccione el artículo." / "Línea N: describa el activo o servicio." | UC-PUR-003 E2 | same: `REQUIRED` on `lines[n].productId` / `lines[n].description` |
| "Para órdenes mayores a Q5,000 adjunte o indique la referencia de la cotización / soporte." (strictly above 500 000 cents, at save) | UC-PUR-005 E6, BR-PUR-003 | deliberate: checked when the order is submitted (a draft may lack it), against the total with IVA |
| `can('po.create')` on save and on the form; "Su perfil no tiene permiso para crear órdenes de compra." (L7309, L7315) | UC-PUR-003 E1 | same check: `purchase_order.create`, `AUTH_FORBIDDEN` |
| Number `'OC-' + (count + 1)` padded to 6 (L7309) | UC-PUR-003, BR-NUM-002 | deliberate: `OC-YYYY-NNNNNN` from the company's series, gap-free; a cancelled order keeps its number |
| Save modes DRAFT (status BORRADOR, audit BORRADOR_CREADO) and SUBMIT (status PENDIENTE_REVISION, audit ENVIADO_REVISION) (L7309) | UC-PUR-003, UC-PUR-005 | same two buttons, "Guardar borrador" and "Guardar y enviar a revisión"; deliberate: the API creates a draft and the submission is its own action (the page sends both; a refused submission leaves the draft saved) |
| Stored `createdProfile`, `approvalTier`, `finalApproverProfile`, `finalApproverLabel`, `poLineId` `POL-00N` (L7309) | UC-PUR-002 | deliberate: the approval level is computed from the total; who acted is the round's steps by user id; lines are numbered `lineNo` 1 to 50 |
| BORRADOR has no action ("Sin acción para este perfil", L7312): no edit, no submit, no delete | UC-PUR-004, UC-PUR-005, UC-PUR-009 | deliberate: the creator changes, submits or cancels a draft (BR-PUR-002) |
| "Revisar" with `po.review`: level 1 ends APROBADA (audit APROBADA_POR_LIMITE), else PENDIENTE_AUTORIZACION (audit REVISADA); "Segregación de funciones: el creador no puede revisar su propia orden."; "Su perfil no tiene permiso para revisar órdenes de compra." (L7317) | UC-PUR-006, BR-PUR-001, BR-APR-002 | same outcome by level; deliberate: segregation by user id through the round (ADR-0017); the status is checked (the prototype's function re-opens any order, 14.5) |
| "Autorizar" with `po.approve`, or the ADMIN profile above Q25,000: "Esta orden excede Q25,000 y requiere autorización de Dirección.", "Su perfil no tiene permiso para autorizar esta orden.", "Segregación de funciones: el autorizador debe ser distinto del creador y del revisor." (L7318, L7312) | UC-PUR-007, BR-PUR-001, BR-APR-002 | same tiers and segregation; deliberate: level 3 needs `purchase_order.approve_unlimited` (a permission, not a profile name); the status is checked (14.5) |
| "Rechazar" from either pending status, shown for `po.review`, `po.approve` or ADMIN; prompt "Motivo del rechazo:" (empty cancels); no permission or segregation check inside the function; RECHAZADA terminal (L7319, L7312) | UC-PUR-008, BR-PUR-002, BR-APR-002 | same statuses and terminal end; deliberate: the permission of the step it replaces is checked on the server, the submitter (and the reviewer, at authorisation) cannot reject, the reason is required up to 500 characters (14.5) |
| Status texts BORRADOR, PENDIENTE_REVISION, PENDIENTE_AUTORIZACION, APROBADA, RECHAZADA (L7287) | UC-PUR-001, BR-PUR-002 | same codes; deliberate: CANCELADA added (UC-PUR-009) |
| FACTURADA_PARCIAL, FACTURADA; "Convertir a factura" / "Facturar saldo pendiente" (`bba20ConvertPO` L7755, guards "La OC debe estar APROBADA o FACTURADA PARCIALMENTE.", "La orden ya está facturada completamente."); text "Facturada completamente" | UC-PUR-001, UC-PUR-002, UC-PUR-010, UC-PAY-003 | same statuses (set by the invoices, BR-PUR-004), built with increment 6c-1; "Registrar factura" on an `APROBADA` or `FACTURADA_PARCIAL` order's page opens the record page with the order (UC-PAY-003 A1); the guards are `PAY_ORDER_NOT_OPEN` (BR-PUR-005); a `FACTURADA` order shows "Facturada" and no action |
| Status EMITIDA from the superseded `bba20SavePO` L6081 (shown as a draft); `orders20` L6075, `poWorkspace20` L6077, `renderPO20` L6079, the guard L7320 | none | deliberate: dead code, not reachable from the winning screens; not ported |
| Audit kept on the order (`o.audit`: BORRADOR_CREADO, ENVIADO_REVISION, REVISADA, APROBADA_POR_LIMITE, AUTORIZADA, RECHAZADA), no `log()` call | audit `purchase_order.create`, `.update`, `.submit`, `.review`, `.approve`, `.reject`, `.cancel` | deliberate: the audit log (ADR-0010) and the round's steps; FACTURADA_COMPLETA and FACTURADA_PARCIAL are part of the invoice's event `supplier_invoice.record` or `supplier_invoice.void` (UC-PAY-003, UC-PAY-004, increment 6c-1), not an order event |
| `can` falls back to "allowed" when `bba27Can` is missing; `profile()` falls back to ADMIN (L7272-7273) | every endpoint | deliberate: the server decides, and no profile means no permissions (BR-APR-005, BR-APR-006) |
| `PROFILES27`: COMPRAS_AUX `po.view`, `po.create`; COMPRAS_REV `po.view`, `po.review`; LOG_GER `po.view`, `po.approve`; ADMIN `*` (L6768-6775) | `purchase_order.*` | same grants renamed (`PERMISSIONS.md`); deliberate: `purchase_order.approve_unlimited` for level 3 and `purchase_order.cancel` are new, and the accounting and audit profiles read orders |
| Demo seeds `ensurePO` (L7999-8007) create OC-SAT-0001 orders APROBADA, giving the middle tier to COMPRAS_REV (14.6) | none | deliberate: no demo orders are seeded (the e2e specs create theirs); the seed's tier contradicts `approvalRule` and is not ported (BR-PUR-001) |
| "Listas para recepción / factura", "Control de tres vías" (text only, L7313, L6075) | none | deliberate: no receiving in the prototype nor asked for; the text is not shown |
| Text "no contabiliza": an order posts nothing (L6075) | all | same: nothing posts and no stock moves |
| V136 (slice 12c): an invoice that differs from its order waits for an authorisation, and its order is corrected by a revision with its own approval (c-62) | UC-PUR-002, UC-PUR-011..015 | same since slice 12c stage 5: "Retenido" per line while a waiting invoice holds it, "Revisiones" with "Proponer revisión" from the rejected invoice and the round's "Revisar", "Autorizar", "Rechazar" and "Retirar", the list's tray "Revisiones por aprobar" (`?bandeja=revisiones`, `revision=PENDIENTE`); deliberate: the order is held while its revision is pending, nothing of it is recorded, authorised or compared (user decision 2026-12-07 (a)); not built: "Agregar línea" in the revision's form (the API takes new lines, UC-PUR-011 step 4) |

---

## Use Cases by Actor

### Purchasing assistant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PUR-003 | Create a purchase order as a draft | `POST /api/v1/purchase-orders` | `purchase_order.create` | BR-PUR-002, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003, BR-DIM-001, BR-NUM-002, BR-APR-005, BR-PUR-026, BR-PUR-027, BR-AST-007, BR-PAY-009, BR-REP-034 |
| UC-PUR-004 | Change a draft | `PUT /api/v1/purchase-orders/{id}` | `purchase_order.create` | BR-PUR-002, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003, BR-APR-005, BR-PUR-026, BR-PUR-027, BR-AST-007, BR-PAY-009, BR-DIM-001, BR-REP-034 |
| UC-PUR-005 | Submit a draft for approval | `POST /api/v1/purchase-orders/{id}/submit` | `purchase_order.create` | BR-PUR-001, BR-PUR-002, BR-PUR-003, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-APR-001, BR-APR-005 |
| UC-PUR-009 | Cancel a purchase order | `POST /api/v1/purchase-orders/{id}/cancel` | `purchase_order.create` (own draft) or `purchase_order.cancel` (approved) | BR-PUR-002, BR-PUR-010, BR-APR-005 |
| UC-PUR-011 | Propose a revision of an approved order | `POST /api/v1/purchase-orders/{id}/revisions` | `purchase_order.create` | BR-PUR-010, BR-PUR-001, BR-PUR-003, BR-PUR-004, BR-PUR-006, BR-PUR-008, BR-APR-002, BR-PUR-026, BR-PUR-027, BR-AST-007, BR-REP-034 |
| UC-PUR-015 | Withdraw one's own revision | `POST /api/v1/purchase-orders/{id}/revisions/{number}/withdraw` | `purchase_order.create` (its proposer) | BR-PUR-010 |
| UC-PUR-020 | List import files | `GET /api/v1/import-files` | `import_file.read` | BR-PUR-015 |
| UC-PUR-021 | See an import file | `GET /api/v1/import-files/{id}` | `import_file.read` | BR-PUR-015..017, BR-PUR-021 |
| UC-PUR-022 | Open an import file | `POST /api/v1/import-files` | `import_file.create` | BR-PUR-015, BR-NUM-002 |
| UC-PUR-023 | Change an import file | `PATCH /api/v1/import-files/{id}` | `import_file.create` | BR-PUR-015 |
| UC-PUR-024 | Record the DUCA | `POST /api/v1/import-files/{id}/ducas` | `supplier_invoice.post` | BR-PUR-017 |
| UC-PUR-025 | Void a DUCA | `POST /api/v1/import-ducas/{id}/void` | `supplier_invoice.void` | BR-PUR-017, BR-APR-007 |
| UC-PUR-026 | Detach an advance's leftover from an import file | `POST /api/v1/import-files/{id}/advances/{advanceId}/detach` | `import_file.create` | BR-PUR-021 |
| UC-PUR-027 | Request the close of an import file | `POST /api/v1/import-files/{id}/close` | `import_file.close` | BR-PUR-018, BR-PUR-019 |
| UC-PUR-028 | Approve the close | `POST /api/v1/import-files/{id}/close/approve` | `import_file.approve` | BR-PUR-019, BR-PUR-020, BR-APR-002 |
| UC-PUR-029 | Reject the close | `POST /api/v1/import-files/{id}/close/reject` | `import_file.approve` | BR-PUR-019 |
| UC-PUR-030 | Cancel an import file | `POST /api/v1/import-files/{id}/cancel` | `import_file.create` | BR-PUR-015 |
| UC-PUR-031 | Attach an advance to an import file | `POST /api/v1/import-files/{id}/advances` | `import_file.create` | BR-PUR-021 |
| UC-PUR-032 | The proposed price of items for a supplier's order lines | `GET /api/v1/purchase-orders/cost-proposals` | `purchase_order.create` with `supplier_invoice.read` | BR-PUR-023, BR-INV-028 |
| UC-PUR-033 | The budget cells of a document's draft lines, as they would post | `GET /api/v1/purchasing/budget-cells` | `purchase_order.create` or `supplier_invoice.post` | BR-PUR-027, BR-REP-034, BR-APR-005 |

### Purchasing reviewer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PUR-006 | Review a purchase order | `POST /api/v1/purchase-orders/{id}/review` | `purchase_order.review` | BR-PUR-001, BR-PUR-002, BR-PUR-007, BR-SUP-003, BR-APR-002, BR-APR-005 |
| UC-PUR-008 | Reject a purchase order | `POST /api/v1/purchase-orders/{id}/reject` | `purchase_order.review` (pending review) or `purchase_order.approve`, with `purchase_order.approve_unlimited` at level 3 (pending authorisation) | BR-PUR-001, BR-PUR-002, BR-APR-002, BR-APR-005 |

| UC-PUR-012 | Review a revision | `POST /api/v1/purchase-orders/{id}/revisions/{number}/review` | `purchase_order.review`, and `purchase_order.approve` above level 1 in one step | BR-PUR-010, BR-PUR-001, BR-APR-002 |
| UC-PUR-014 | Reject a revision | `POST /api/v1/purchase-orders/{id}/revisions/{number}/reject` | the permission of the step it replaces, as UC-PUR-008 | BR-PUR-010, BR-PUR-001, BR-PUR-002, BR-APR-002 |

### Logistics manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PUR-007 | Authorise a purchase order | `POST /api/v1/purchase-orders/{id}/approve` | `purchase_order.approve`, and `purchase_order.approve_unlimited` at level 3 | BR-PUR-001, BR-PUR-002, BR-PUR-007, BR-SUP-003, BR-APR-002, BR-APR-005 |
| UC-PUR-013 | Authorise a revision | `POST /api/v1/purchase-orders/{id}/revisions/{number}/approve` | `purchase_order.approve`, and `purchase_order.approve_unlimited` at level 3 | BR-PUR-010, BR-PUR-001, BR-PUR-004, BR-APR-002 |

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PUR-010 | List a supplier's orders open for invoicing | `GET /api/v1/purchase-orders/open-for-invoice` | `supplier_invoice.post` | BR-PUR-004, BR-PUR-005, BR-APR-005, BR-PUR-026, BR-PUR-027 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PUR-001 | List purchase orders | `GET /api/v1/purchase-orders` | `purchase_order.read` | BR-PUR-002, BR-APR-005 |
| UC-PUR-002 | See a purchase order and its approval | `GET /api/v1/purchase-orders/{id}` | `purchase_order.read` | BR-PUR-001, BR-APR-002, BR-APR-005, BR-PUR-026, BR-PUR-027, BR-REP-034 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**Money and quantities** are integer cents and thousandths (ADR-0005), also on the wire. A line's `amount` is `quantity × unitPrice / 1000` rounded half up (BR-PUR-006); the order's `total` is the sum of the amounts, IVA included (BR-PUR-001).

**The approval level** (BR-PUR-001): 1 when `total` ≤ 500 000 cents (Q5,000.00), 2 when ≤ 2 500 000 (Q25,000.00), 3 above. Since R3 (slice 12c stage 1, 2026-12-07; ADR-0017, amendment 5): level 1, one step, by the review or the authorisation; level 2, one step, by the authorisation with `purchase_order.approve`; level 3, the review, then the authorisation with `purchase_order.approve` and `purchase_order.approve_unlimited`.

**Who takes the next step (R3).** The round's own `stepCount` decides, never the level alone, so a round opened before R3 keeps the steps it opened with:

| Status | Round's `stepCount` | Level | `/review` (UC-PUR-006) | `/approve` (UC-PUR-007) | `/reject` needs (UC-PUR-008) | Tray (`awaiting`) |
|---|---|---|---|---|---|---|
| `PENDIENTE_REVISION` | 1 | 1 | approves | approves | `purchase_order.review` or `purchase_order.approve` | `REVIEW` |
| `PENDIENTE_REVISION` | 1 | 2 | `403` naming `purchase_order.approve` (E6) | approves | `purchase_order.approve` | `AUTHORIZATION` |
| `PENDIENTE_REVISION` | 2 | 3, or 2 opened before R3 | validates: `PENDIENTE_AUTORIZACION` | `409 PUR_ORDER_STATUS_INVALID` | `purchase_order.review` | `REVIEW` |
| `PENDIENTE_AUTORIZACION` | 2 | 2 (before R3) or 3 | `409 PUR_ORDER_STATUS_INVALID` | approves; level 3 also needs `purchase_order.approve_unlimited` | `purchase_order.approve` (and `_unlimited` at level 3) | `AUTHORIZATION` |

The service (`awaitingOf`), `purchasing.api.PurchaseOrderApprovals` (UC-REP-004's two lines) and the web's actions and trays apply this one table.

**The order's shape** (`PurchaseOrderResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `number` | `OC-YYYY-NNNNNN` |
| `status` | `BORRADOR`, `PENDIENTE_REVISION`, `PENDIENTE_AUTORIZACION`, `APROBADA`, `RECHAZADA`, `CANCELADA`; `FACTURADA_PARCIAL`, `FACTURADA` (increment 6c-1, set by the supplier invoices, BR-PUR-004) |
| `orderDate`, `requiredDate` | ISO dates |
| `supplier` | `{ id, code, legalName, nit, status }` |
| `branch`, `costCenter` | `{ id, code, name, active }`; `costCenter` `null` when not set |
| `quoteReference`, `notes` | Texts, `null` when empty |
| `currency` | `GTQ` |
| `total`, `lineCount`, `approvalLevel` | Cents; 1 to 50; 1, 2 or 3 |
| `creator` | `{ id, name }`: who created the draft (only they may change, submit or cancel it) |
| `round` | `null` for a draft; else `{ number, status, stepCount, submittedBy, validatedBy, closedBy, rejectionReason }` (user ids, `null` while not done), so the screen can say who may act |
| `cancelReason`, `cancelledAt`, `cancelledBy` | `cancelledBy` `{ id, name }`; all `null` unless `CANCELADA` |

The list's items carry this shape. The detail (UC-PUR-002) adds `lines` `[{ lineNo, kind, product: { id, code, name, unit, active } | null, description, quantity, unitPrice, amount, invoicedQuantity }]` in `lineNo` order (`invoicedQuantity` with increment 6c-1: the thousandths billed by live supplier invoices, BR-PUR-004), `rounds` (the history) and, with increment 6c-1, `invoices` `[{ id, number, invoiceDate, dteSeries, dteNumber, total, status }]` (the supplier invoices that bill the order, voided ones included, newest first).

**The draft's body** (UC-PUR-003, UC-PUR-004): `orderDate` (required; not after today in Guatemala, nor before 2000-01-01, the first year of the number series), `requiredDate` (required; not before `orderDate`), `supplierId` (required), `branchId` (required), `costCenterId` (optional), `quoteReference` (optional, up to 60 characters after trimming), `notes` (optional, up to 500), `currency` (optional, `GTQ` only), `lines` (1 to 50, each `{ kind, productId, description, quantity, unitPrice }`; `productId` required for `INVENTARIO` and refused otherwise; `description` required for `ACTIVO_FIJO` and `GASTO`, up to 200; `quantity` 1 to 1 000 000 000 thousandths; `unitPrice` 1 to 1 000 000 000 000 cents; the line's amount from 1 to 1 000 000 000 000 cents). The order date's year is the year of the order's number, so a change keeps it in that year (BR-PUR-006). The lines are numbered by their order in the array. Since slice 19a stage 2 (BR-AST-007, the 19 list approved by the user 2026-12-07) an `ACTIVO_FIJO` line's `quantity` is in whole units, 1 to 100: not a multiple of 1000, `NOT_ALLOWED_VALUE` on `lines[n].quantity` with `params.step` 1000; above 100 000, `OUT_OF_RANGE` with `min` 1000 and `max` 100 000; so an approved order never fails at invoicing, where each unit becomes a pending asset (BR-AST-005). A revision's new or changed asset line is checked the same (UC-PUR-011). An order line names no account, so BR-AST-007's other half (a class's asset account) is checked only at the invoice (UC-PAY-003).

**The choices of the order's page** come from the readers' own endpoints: suppliers from `GET /api/v1/suppliers?status=ACTIVO` (UC-SUP-001, `supplier.read`), products from `GET /api/v1/products?kind=PRODUCTO&active=true` (UC-INV-001, `product.read`), branches from the stock answer's `branches` (UC-INV-006, `stock.read`; the active ones), as the transfer dialog does, since the buyer holds no `dimension.read`, and cost centres from UC-DIM-001 only for who holds `dimension.read` (as the supplier's cost centre in UC-SUP-003); a buyer without it leaves the cost centre empty. The list's supplier and branch filters take their choices the same way, each offered only to who may read its source (a reader without `supplier.read`, such as `FIN_GER`, filters by status, dates and number). No new endpoint and no new grant.

- [UC-PUR-001: List purchase orders](PUR/UC-PUR-001.md)

- [UC-PUR-002: See a purchase order and its approval](PUR/UC-PUR-002.md)

- [UC-PUR-003: Create a purchase order as a draft](PUR/UC-PUR-003.md)


- [UC-PUR-004: Change a draft](PUR/UC-PUR-004.md)


- [UC-PUR-005: Submit a draft for approval](PUR/UC-PUR-005.md)

- [UC-PUR-006: Review a purchase order](PUR/UC-PUR-006.md)

- [UC-PUR-007: Authorise a purchase order](PUR/UC-PUR-007.md)

- [UC-PUR-008: Reject a purchase order](PUR/UC-PUR-008.md)

- [UC-PUR-009: Cancel a purchase order](PUR/UC-PUR-009.md)

- [UC-PUR-010: List a supplier's orders open for invoicing](PUR/UC-PUR-010.md)

- [UC-PUR-011: Propose a revision of an approved order](PUR/UC-PUR-011.md)

- [UC-PUR-012: Review a revision](PUR/UC-PUR-012.md)

- [UC-PUR-013: Authorise a revision](PUR/UC-PUR-013.md)

- [UC-PUR-014: Reject a revision](PUR/UC-PUR-014.md)

- [UC-PUR-015: Withdraw one's own revision](PUR/UC-PUR-015.md)

- [UC-PUR-020: List import files](PUR/UC-PUR-020.md)

- [UC-PUR-021: See an import file](PUR/UC-PUR-021.md)

- [UC-PUR-022: Open an import file](PUR/UC-PUR-022.md)

- [UC-PUR-023: Change an import file](PUR/UC-PUR-023.md)

- [UC-PUR-024: Record the DUCA](PUR/UC-PUR-024.md)

- [UC-PUR-025: Void a DUCA](PUR/UC-PUR-025.md)

- [UC-PUR-026: Detach an advance's leftover from an import file](PUR/UC-PUR-026.md)

- [UC-PUR-027: Request the close of an import file](PUR/UC-PUR-027.md)

- [UC-PUR-028: Approve the close of an import file](PUR/UC-PUR-028.md)

- [UC-PUR-029: Reject the close of an import file](PUR/UC-PUR-029.md)

- [UC-PUR-030: Cancel an import file](PUR/UC-PUR-030.md)

- [UC-PUR-031: Attach an advance to an import file](PUR/UC-PUR-031.md)

- [UC-PUR-032: The proposed price of items for a supplier's order lines](PUR/UC-PUR-032.md)

- [UC-PUR-033: The budget cells of a document's draft lines, as they would post](PUR/UC-PUR-033.md)

## Implementation Status

Designed 2026-11-23 (roadmap increment 6b, approved by the user: "continue"). Backend built 2026-11-23: module `purchasing` (`pur`: `PurchaseOrderController`, `PurchaseOrderService`, `PurCodes`), the migrations `V20261123120000__apr_round_step_count` (ADR-0017, amendment 2) and `V20261123120100__pur_purchase_order`, `partners.api.Suppliers` and `inventory.api.Products` for the order's references, the permissions in the seeded profiles (`db/seeds/020_demo_profiles.sql`), and the `api` tests `PurchaseOrderApiTest` and `PurchaseOrderApprovalApiTest`. Web built 2026-11-23: the area `purchasing` (`web/projects/areas/purchasing`: the list `/compras/ordenes`, the new-order and edit page `/compras/ordenes/nueva` and `/compras/ordenes/:id/editar`, the order's page `/compras/ordenes/:id`; the pure rules in `order-rules.ts` with their unit spec), the `ui` pieces it needed (`bba-button-toggle-group` for the status chips, `bba-stepper` for the timeline, the quantity helpers moved from the inventory area), the audit log's labels for the seven events, and the e2e specs `web/e2e/pur.purchase-orders.spec.ts` (TC-PUR-001-01, 002-01, 002-05, 003-01, 004-01, 005-01, 006-01, 007-01, 007-02, 008-01, 009-01). No demo orders are seeded.

Increment 6c-1 designed 2026-11-23 (approved by the user) and its backend built the same day (`PurchaseOrderService.openForInvoice`, the order's `invoices` and `invoicedQuantity`, the guard's rewrite in `V20261123140200__pay_supplier_invoice`; tests in `purchasing.pay`): UC-PUR-010, the invoiced statuses in UC-PUR-001, the order's invoices and invoiced quantities in UC-PUR-002, the refusal of an invoiced order in UC-PUR-009 and the status guard's L1 and L2 ("Entities"), built with the supplier invoices of `UseCase-PAY.md`; their test cases are under UC-PAY-003 and UC-PAY-004, and TC-PUR-001-05 takes `status=ANULADA` as its invalid value from then on.

What the web leaves out or does differently, on purpose:

- An inventory line shows the product picker only; the optional description an inventory line may carry (BR-PUR-006) is not offered on the page, though one the API holds is shown on the order's page.
- The list's supplier filter offers every supplier of the company (a stopped one keeps its orders); the new order offers the `ACTIVO` ones only (BR-PUR-007). A supplier, branch, cost centre or product a saved draft names that is no longer offered stays shown when the draft is edited, and the API names it on save or submission (UC-PUR-005 E5).
- The confirmation of "Enviar a revisión" names the level and the steps it needs in words ("la autorización del gerente de logística la aprueba" at level 2 since R3), not the people who will act (who acts is by permission, BR-PUR-001).
- The trays (slice 12c stage 1, R3): "Por revisar" and "Por autorizar" are a row of their own above the status chips ("Bandeja de aprobación", `?bandeja=revisar|autorizar`, UC-PUR-001's `awaiting`), since a level-2 order waits for its authorisation while still `PENDIENTE_REVISION`; the status chips of the two pending statuses read "Pendientes de revisión" and "Pendientes de autorización". "Por atender" (UC-REP-004) links its two order lines to the trays.
- A submission refused with `PUR_REFERENCE_INACTIVE` (UC-PUR-005 E5) is said in words (the confirmation on the order's page, or the notice on the order's page after "Guardar y enviar a revisión"); the fields named in `params.fields` are not marked until the creator opens "Editar" and saves, when the API names them under their fields.
- Enter in a field of the order's page saves a draft ("Guardar borrador"), never submits it.
- The order's page title is the order's number, with "Orden de compra a {proveedor}, del {fecha}" under it.
- Increment 6c-1 (web built 2026-11-23): the order's page shows "Facturado" per line once the order is `APROBADA` or later (or has invoices), the card "Facturas de la orden" (number, date, DTE, total, status; the number a link for who holds `supplier_invoice.read`) and "Registrar factura" (filled, above the approval actions) on an `APROBADA` or `FACTURADA_PARCIAL` order for who holds `supplier_invoice.post`, which opens `/compras/facturas/nueva?proveedor=&oc=` with the order chosen. UC-PUR-010 has no screen of its own: "Facturar una OC" on the invoice's record page lists the supplier's open orders as "OC · fecha · sucursal · pendiente Q…" and picking one fills its pending lines (the order's lines with their pending quantities in the e2e spec TC-PAY-003-02, `web/e2e/pay.supplier-invoices.spec.ts`).

| UC | Status |
|---|---|
| UC-PUR-001 | Implemented (backend and web); the statuses `FACTURADA_PARCIAL` and `FACTURADA` in the filter and the chips: backend and web with increment 6c-1; the `awaiting` filter and the trays by the step awaited (R3): backend and web with slice 12c stage 1 Revision UX-19 (`barred` on each queue item, BR-APR-008): backend built 2026-12-21 (track `api-queues`, TC-PUR-001-10), web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): web adopts `barred` (a reason line under the status). |
| UC-PUR-002 | Implemented (backend and web); the order's invoices, invoiced quantities and "Registrar factura": backend and web with increment 6c-1; revision 12c (the presentation of the lines, BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2; the waiting invoice (`heldQuantity`, `authorizedExcess`, posted invoices only in `invoicedQuantity`): backend 2026-12-07, stage 3, web 2026-12-07 with stage 5 ("Retenido" per line); revision B3 (V270 T-BUD B3, BR-PUR-026, BR-PUR-027): backend implemented 2026-12-15, stage 2 (migration `V20261214590100__pur_order_budget_columns`, `LineCells`, `LineAccountChecks`); web implemented 2026-12-15, stage 4 (the list and the page of an order name its business line and each line's cell, `bba-budget-hint` while it waits; `widgets/purchasing/budget-hint.ts`) |
| UC-PUR-003 | Implemented (backend and web); revision 12a-2 (a product not for purchase or for sale, BR-INV-017) backend implemented 2026-12-03, stage 2, the pickers filtered; revision 12c (BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2; revision B3 (V270 T-BUD B3, BR-PUR-026, BR-PUR-027): backend implemented 2026-12-15, stage 2 (migration `V20261214590100__pur_order_budget_columns`, `LineCells`, `LineAccountChecks`); web implemented 2026-12-15, stage 4 (the order form's business line and per-line account (BR-PUR-026), the hint beside each line (A3), the account and business line the invoice proposes; e2e TC-PUR-003-15, TC-REP-040-07) |
| UC-PUR-004 | Implemented (backend and web); revision 12a-2 (a product not for purchase or for sale, BR-INV-017) backend implemented 2026-12-03, stage 2, the pickers filtered; revision 12c (BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2; revision B3 (V270 T-BUD B3, BR-PUR-026, BR-PUR-027): backend implemented 2026-12-15, stage 2 (migration `V20261214590100__pur_order_budget_columns`, `LineCells`, `LineAccountChecks`); web implemented 2026-12-15, stage 4 (the draft's change takes the same fields and hint as the creation) |
| UC-PUR-005 | Implemented (backend and web); R3 (slice 12c stage 1, 2026-12-07): the counts by level, backend and web |
| UC-PUR-006 | Implemented (backend and web); R3 (slice 12c stage 1): E6, backend and web |
| UC-PUR-007 | Implemented (backend and web); R3 (slice 12c stage 1): a one-step round approved from `PENDIENTE_REVISION`, backend and web |
| UC-PUR-008 | Implemented (backend and web); R3 (slice 12c stage 1): the permission of the step, backend and web |
| UC-PUR-009 | Implemented (backend and web); the refusal of an invoiced order: backend and web with increment 6c-1 (status guard included; the web shows "Cancelar orden" only on an `APROBADA` order, as E3 "Web" asks); E7 (an invoice waits on the order, `PUR_ORDER_HAS_WAITING_INVOICE`): backend and the order's guard 2026-12-07, slice 12c stage 3, web 2026-12-07 with stage 5 (the refusal said in the confirmation) |; E6 (a pending revision, `PUR_REVISION_PENDING`, BR-PUR-010): backend 2026-12-07, slice 12c stage 4
| UC-PUR-010 | Implemented (backend and web, increment 6c-1); step 5 rewritten 2026-11-23 to say what the screen shows (the combobox option); revision 12c (presentation and factor, BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2; the pending less what waiting invoices hold, plus the authorised excess: backend 2026-12-07, stage 3 |; stage 4 (2026-12-07, BR-PUR-010): an order with a pending revision is not listed, backend; revision B3 (V270 T-BUD B3, BR-PUR-026, BR-PUR-027): backend implemented 2026-12-15, stage 2 (migration `V20261214590100__pur_order_budget_columns`, `LineCells`, `LineAccountChecks`); web implemented 2026-12-15, stage 4 (the supplier's open orders are unchanged on screen; the invoice form proposes the account and business line) |
| UC-PUR-011 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`, which changes the existing lines only: "Agregar línea" of step 1 is not built, the API takes new lines; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run); revision B3 (V270 T-BUD B3, BR-PUR-026, BR-PUR-027): backend implemented 2026-12-15, stage 2 (migration `V20261214590100__pur_order_budget_columns`, `LineCells`, `LineAccountChecks`); web implemented 2026-12-15, stage 4 (the dialog's hint on a line whose amount rises, and the pending revision's lines; e2e TC-PUR-011-10) Revision UX-18 (the Spanish name of an order's change request is "Modificación", no longer "Revisión"): designed 2026-12-21, not built. |
| UC-PUR-012 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) Revision UX-18 (the Spanish name of an order's change request is "Modificación", no longer "Revisión"): designed 2026-12-21, not built. |
| UC-PUR-013 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) Revision UX-18 (the Spanish name of an order's change request is "Modificación", no longer "Revisión"): designed 2026-12-21, not built. |
| UC-PUR-014 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) Revision UX-18 (the Spanish name of an order's change request is "Modificación", no longer "Revisión"): designed 2026-12-21, not built. |
| UC-PUR-015 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) Revision UX-18 (the Spanish name of an order's change request is "Modificación", no longer "Revisión"): designed 2026-12-21, not built. |
| UC-PUR-020 | Backend implemented 2026-12-11 (slice 16c, G-29; `purchasing.imp`, `V20261212065000__pur_import_file`; tests `ImportFileApiTest`); web with the stage |
| UC-PUR-021 | Backend implemented 2026-12-11 (slice 16c); the control panel and the allocation preview 2026-12-12 (slice 16d) |
| UC-PUR-022 | Backend implemented 2026-12-11 (slice 16c) |
| UC-PUR-023 | Backend implemented 2026-12-11 (slice 16c) |
| UC-PUR-024 | Backend implemented 2026-12-11 (slice 16c); the SAT payment of kind `DUCA` that pays it is not built (backlog) |
| UC-PUR-025 | Backend implemented 2026-12-11 (slice 16c); the refusal while its SAT payment is pending or posted built with slice 16f (2026-12-12) |
| UC-PUR-026 | Backend implemented 2026-12-11 (slice 16c) |
| UC-PUR-027 | Backend implemented 2026-12-12 (slice 16d) |
| UC-PUR-028 | Backend implemented 2026-12-12 (slice 16d) |
| UC-PUR-029 | Backend implemented 2026-12-12 (slice 16d) |
| UC-PUR-030 | Backend implemented 2026-12-11 (slice 16c), a use case the list did not name (it cancelled through the PATCH) |
| UC-PUR-031 | Backend implemented 2026-12-11 (slice 16c), a use case the list did not name (a detach needs an attach) |
| UC-PUR-032 | Backend implemented 2026-12-12 (slice 12h, `PurchaseCostProposals`, tests `PurchaseCostProposalApiTest`); web and e2e TC-PUR-032-07 in the same slice |
| UC-PUR-033 | Implemented (backend and web) 2026-12-15 (V270 T-BUD B3 stage 2: `BudgetCellController`, `BudgetCellService`, `LineCells`; web 2026-12-15, stage 4: `budgetHints()` of `@bba/widgets` asks it once per document change, 400 ms after the last, for the draft lines and then UC-REP-040 for each cell with an account) |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-PUR-006..008, UC-PUR-012..014, UC-PUR-028, UC-PUR-029 |
| `AUTH_FORBIDDEN` | 403 | UC-PUR-001..015, UC-PUR-032, UC-PUR-033 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-PUR-001..015, UC-PUR-032, UC-PUR-033 |
| `CSRF_TOKEN_INVALID` | 403 | UC-PUR-003..009, UC-PUR-011..015 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-PUR-003 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-PUR-003 |
| `INV_PRODUCT_NOT_FOR_PURCHASE` | 422 | UC-PUR-003 (E6), UC-PUR-004 (E7); revision 12a-2, built 2026-12-03 |
| `PAGE_SIZE_INVALID` | 400 | UC-PUR-001 |
| `PUR_DUCA_EXISTS` | 409 | UC-PUR-024 |
| `PUR_DUCA_IN_USE` | 409 | UC-PUR-025 |
| `PUR_DUCA_PAID` | 409 | UC-PUR-025, UC-PAY-020 |
| `PUR_DUCA_STATUS_INVALID` | 409 | UC-PUR-025 |
| `PUR_IMPORT_ADVANCE_ATTACHED` | 409 | UC-PUR-031 |
| `PUR_IMPORT_NOT_EMPTY` | 409 | UC-PUR-023, UC-PUR-030 |
| `PUR_IMPORT_RATE_MISSING` | 422 | UC-PUR-024 |
| `PUR_IMPORT_STATUS_INVALID` | 409 | UC-PUR-023..026, UC-PUR-030, UC-PUR-031 |
| `PUR_LINE_ACCOUNT_NOT_ALLOWED` | 422 | UC-PUR-003 (E8), UC-PUR-004 (E9), UC-PUR-011 (E11) |
| `PUR_LINE_ACCOUNT_REQUIRED` | 422 | UC-PUR-003 (E7), UC-PUR-004 (E8), UC-PUR-011 (E10) |
| `PUR_NOT_DRAFT_CREATOR` | 403 | UC-PUR-004, UC-PUR-005, UC-PUR-009, UC-PUR-015 |
| `PUR_ORDER_STATUS_INVALID` | 409 | UC-PUR-004..009, UC-PUR-011 |
| `PUR_QUOTE_REFERENCE_REQUIRED` | 422 | UC-PUR-005, UC-PUR-011 |
| `PUR_REFERENCE_INACTIVE` | 422 | UC-PUR-005 |
| `PUR_REVISION_BELOW_BILLED` | 422 | UC-PUR-011, UC-PUR-013 |
| `PUR_REVISION_NOT_ALLOWED` | 422 | UC-PUR-011 |
| `PUR_REVISION_PENDING` | 409 | UC-PUR-009, UC-PUR-011 |
| `PUR_REVISION_STATUS_INVALID` | 409 | UC-PUR-012..015 |
| `PUR_SUPPLIER_NOT_ACTIVE` | 422 | UC-PUR-005..007 |
| `QUERY_PARAM_INVALID` | 400 | UC-PUR-001, UC-PUR-010, UC-PUR-032, UC-PUR-033 |
| `RESOURCE_NOT_FOUND` | 404 | UC-PUR-002, UC-PUR-004..009, UC-PUR-011..015, UC-PUR-032, UC-PUR-033 |
| `SERVICE_UNAVAILABLE` | 503 | UC-PUR-003 |
| `SORT_FIELD_INVALID` | 400 | UC-PUR-001 |
| `VALIDATION_FAILED` | 400 | UC-PUR-003, UC-PUR-004, UC-PUR-008, UC-PUR-009, UC-PUR-011, UC-PUR-014 |
| `VERSION_CONFLICT` | 412 | UC-PUR-004..009, UC-PUR-011..015 |
| `VERSION_REQUIRED` | 428 | UC-PUR-004..009, UC-PUR-011..015 |

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added: a supplier that is not `ACTIVO` is `REFERENCE_INACTIVE` on `supplierId` while the body is sent (UC-PUR-003, UC-PUR-004); the bodyless actions answer `PUR_SUPPLIER_NOT_ACTIVE` and `PUR_REFERENCE_INACTIVE` instead.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `purchase_order.read` | UC-PUR-001, UC-PUR-002 | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `purchase_order.create` | UC-PUR-003, UC-PUR-004, UC-PUR-005, UC-PUR-009 (own draft), UC-PUR-011, UC-PUR-015 (own revision), UC-PUR-032 (with `supplier_invoice.read`), UC-PUR-033 (or `supplier_invoice.post`) | `ADMIN`, `COMPRAS_AUX` |
| `purchase_order.review` | UC-PUR-006, UC-PUR-008 (pending review), UC-PUR-012, UC-PUR-014 (pending review) | `ADMIN`, `COMPRAS_REV` |
| `purchase_order.approve` | UC-PUR-007, UC-PUR-008 (pending authorisation), UC-PUR-012 (one step above level 1), UC-PUR-013, UC-PUR-014 (pending authorisation) | `ADMIN`, `LOG_GER` |
| `purchase_order.approve_unlimited` | UC-PUR-007, UC-PUR-008, UC-PUR-013, UC-PUR-014 (level 3, with `purchase_order.approve`) | `ADMIN` |
| `purchase_order.cancel` | UC-PUR-009 (approved order) | `ADMIN`, `COMPRAS_REV`, `LOG_GER` |
| `import_file.read` | UC-PUR-020, UC-PUR-021 | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `import_file.create` | UC-PUR-022, UC-PUR-023, UC-PUR-026, UC-PUR-030, UC-PUR-031 | `ADMIN`, `COMPRAS_AUX`, `LOG_GER` |
| `supplier_invoice.post` | UC-PUR-010 (and UC-PAY-003), UC-PUR-033 (or `purchase_order.create`) | `ADMIN`, `CONTADOR` |

Audit actions written by this module: `purchase_order.create`, `purchase_order.update`, `purchase_order.submit`, `purchase_order.review`, `purchase_order.approve` (INFO), `purchase_order.reject`, `purchase_order.cancel` (WARNING), and since slice 12c stage 4 `purchase_order.revision.propose`, `purchase_order.revision.review`, `purchase_order.revision.approve` (INFO), `purchase_order.revision.reject`, `purchase_order.revision.withdraw` (WARNING), entity type `purchase_order`. Lines are summarised (total, level, number of lines), never copied whole.
