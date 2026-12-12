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
| `purchase_order` | tenant, RLS (owner `purchasing`) | `revision_no` (since slice 12c stage 4: the approved revision its content is, 0 the original, BR-PUR-010), `number` (`OC-YYYY-NNNNNN`, BR-NUM-002, unique per tenant, never changes), `order_date`, `required_date` (not before `order_date`), `supplier_id` (a composite foreign key to `supplier`), `branch_id` (a composite foreign key to `branch`), `cost_center_id` (nullable, a composite foreign key to `cost_center`), `quote_reference` (null or 1 to 60, trimmed), `notes` (null or 1 to 500), `currency` (`GTQ`, by a check), `status` (`BORRADOR`, `PENDIENTE_REVISION`, `PENDIENTE_AUTORIZACION`, `APROBADA`, `RECHAZADA`, `CANCELADA`; `FACTURADA_PARCIAL` and `FACTURADA` with increment 6c-1), `total` (cents, the sum of the lines' amounts), `line_count` (1 to 50), `approval_level` (smallint, a generated column: 1 when `total` ≤ 500 000, 2 when ≤ 2 500 000, else 3), `current_round_id` (nullable while a draft, a composite foreign key to `approval_round`), `cancel_reason`, `cancelled_at`, `cancelled_by`; standard columns |
| `purchase_order_line` | tenant, RLS (owner `purchasing`) | `order_id`, `line_no` (1 to 50), `kind` (`INVENTARIO`, `ACTIVO_FIJO`, `GASTO`), `product_id` (an `INVENTARIO` line's only, a composite foreign key to `product`), `description` (null or 1 to 200; required unless `INVENTARIO`), `quantity` (thousandths, 1 to 1 000 000 000), `unit_price` (cents, 1 to 1 000 000 000 000), `amount` (cents, a generated column: quantity × unit price / 1000 rounded half up, computed in `numeric`; from 1 to 1 000 000 000 000 by a check); primary key `(tenant_id, order_id, line_no)` |
| `purchase_order_revision` | tenant, RLS (owner `purchasing`; slice 12c stage 4, BR-PUR-010) | `order_id`, `revision_no` (1, 2, … per order, unique), `invoice_id` (the `DIFERENCIA_RECHAZADA` invoice that prompted it), `reason` (1 to 500), `quote_reference`, `total` and `line_count` (its proposed content), `approval_level` (generated, BR-PUR-001), `status` (`PENDIENTE_REVISION`, `PENDIENTE_AUTORIZACION`, `APROBADA`, `RECHAZADA`, `RETIRADA`), `current_round_id` (its `PURCHASE_ORDER_REVISION` round), standard columns. One pending per order (`purchase_order_revision_pending_uq`); never deleted; its content never changes |
| `purchase_order_revision_line` | tenant, RLS (owner `purchasing`) | The order's lines as proposed: `line_no`, `kind`, `product_id`, `description`, `presentation`, `factor`, `quantity`, `unit_price`, `amount` and `presentation_quantity` (generated, as the order line's), and for an existing line `quantity_before` and `unit_price_before` (the order line at the proposal; `null` on a new line). Written once with its revision |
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
| UC-PUR-003 | Create a purchase order as a draft | `POST /api/v1/purchase-orders` | `purchase_order.create` | BR-PUR-002, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003, BR-DIM-001, BR-NUM-002, BR-APR-005 |
| UC-PUR-004 | Change a draft | `PUT /api/v1/purchase-orders/{id}` | `purchase_order.create` | BR-PUR-002, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003, BR-APR-005 |
| UC-PUR-005 | Submit a draft for approval | `POST /api/v1/purchase-orders/{id}/submit` | `purchase_order.create` | BR-PUR-001, BR-PUR-002, BR-PUR-003, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-APR-001, BR-APR-005 |
| UC-PUR-009 | Cancel a purchase order | `POST /api/v1/purchase-orders/{id}/cancel` | `purchase_order.create` (own draft) or `purchase_order.cancel` (approved) | BR-PUR-002, BR-PUR-010, BR-APR-005 |
| UC-PUR-011 | Propose a revision of an approved order | `POST /api/v1/purchase-orders/{id}/revisions` | `purchase_order.create` | BR-PUR-010, BR-PUR-001, BR-PUR-003, BR-PUR-004, BR-PUR-006, BR-PUR-008, BR-APR-002 |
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
| UC-PUR-010 | List a supplier's orders open for invoicing | `GET /api/v1/purchase-orders/open-for-invoice` | `supplier_invoice.post` | BR-PUR-004, BR-PUR-005, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-PUR-001 | List purchase orders | `GET /api/v1/purchase-orders` | `purchase_order.read` | BR-PUR-002, BR-APR-005 |
| UC-PUR-002 | See a purchase order and its approval | `GET /api/v1/purchase-orders/{id}` | `purchase_order.read` | BR-PUR-001, BR-APR-002, BR-APR-005 |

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

### UC-PUR-001: List purchase orders

**Goal:** The user finds a purchase order, or the orders waiting for them.

**Description:** Returns the company's purchase orders, newest order date first, with filters by status, supplier, branch, dates and number. The screen "Órdenes de compra" shows status chips; "Por revisar" and "Por autorizar" are the reviewer's and the authoriser's trays. Since R3 (slice 12c stage 1) the trays are the filter `awaiting` (`REVIEW`, `AUTHORIZATION`), the step each open order waits for ("Who takes the next step"), not the status: a level-2 order waits for its authorisation while still `PENDIENTE_REVISION` (tested by TC-PUR-001-07). With increment 6c-1 the status filter takes `FACTURADA_PARCIAL` and `FACTURADA` too, and the chips gain "Facturadas parcialmente" and "Facturadas" (tested by TC-PAY-003-07).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Compras, Órdenes de compra; filters or searches |

**Preconditions:** Permission `purchase_order.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-PUR-002, BR-APR-005

**Prototype:** `orders()` L7313. Deliberate differences: rows of "Prototype parity".

**Counts:** none (`hasNext`): the list grows with the company and its filters are free, so no total is kept (`backend/CLAUDE.md`, "Counts"); the status chips filter, they do not count.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Órdenes de compra" |
| 2 | Web | Sends `GET /api/v1/purchase-orders` |
| 3 | System | Validates the parameters; reads the tenant's orders with the filters, ordered, one page plus one row, with the suppliers', branches' and creators' names |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (OC, Fecha, Proveedor, Sucursal, Líneas, Total, Nivel, Estado); a row opens the order's page; "Nueva orden" for a user with `purchase_order.create` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the eight (BR-PUR-002; six until increment 6c-1), a `supplierId` or `branchId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends one or more `status` (repeated), `supplierId`, `branchId`, `from` and `to` (the order date, inclusive), `q`, once `awaiting` (`REVIEW` or `AUTHORIZATION`, R3), and once `revision=PENDIENTE` (the orders with a pending revision, BR-PUR-010; slice 12c stage 4) |
| 2 | System | Keeps the orders matching all of them; `q` matches the number anywhere, ignoring case (`2026-0001` finds `OC-2026-000012`); an id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/purchase-orders`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `status` (repeatable), `supplierId`, `branchId`, `from` and `to` (order date, no default: all dates), `q` (at most 50 characters), `revision` (`PENDIENTE` only, slice 12c stage 4). Sortable fields: `orderDate`, `number`, `total`; default `-orderDate` (order date descending, then number descending, then `id`). `orderDate` is served by `purchase_order_date_idx`, the status filter by `purchase_order_status_idx`, `number` by `purchase_order_number_key`, `total` by `purchase_order_total_idx`; the supplier and branch filters by their indexes. `q` scans the tenant's rows (thousands a year; about 1 ms at 5 000 orders per tenant, plans in the migration `pur_purchase_order`).

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d4c1-2b00-7a10-8c01-000000000o01", "number": "OC-2026-000001", "status": "PENDIENTE_AUTORIZACION",
               "orderDate": "2026-11-23", "requiredDate": "2026-11-30",
               "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true }, "costCenter": null,
               "quoteReference": "COT-4587 / 2026", "notes": null, "currency": "GTQ",
               "total": 690000, "lineCount": 2, "approvalLevel": 2,
               "creator": { "id": "…", "name": "Compras Demo" },
               "round": { "number": 1, "status": "OPEN", "stepCount": 2, "submittedBy": "…", "validatedBy": "…", "closedBy": null, "rejectionReason": null },
               "cancelReason": null, "cancelledAt": null, "cancelledBy": null, "version": 3, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-001-01 | List on screen | In the first demo company, a draft the spec creates as the purchasing assistant (`compras@example.test`) | Open "Órdenes de compra"; the chip "Borrador"; search its number | The row with "Borrador", its supplier, total and level | A row opens the order's page; the auditor (`auditor@example.test`) sees the list but no "Nueva orden" | e2e |
| TC-PUR-001-02 | Body and default order | Three orders: two dated today (numbers 000002 and 000003), one yesterday | `GET /purchase-orders` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `round` `null` for a draft; `page.hasNext` false and no `total` | api |
| TC-PUR-001-03 | Sort and invalid sort | Orders with different totals, two with the same total | `sort=total`; `sort=-number`; `sort=orderDate`; `sort=supplier` | Totals ascending with the id as tie break; numbers descending; dates ascending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-PUR-001-04 | Filters | Orders in four statuses, two suppliers, two branches, three dates | `status=PENDIENTE_REVISION&status=PENDIENTE_AUTORIZACION`; `supplierId`; `branchId`; `from`/`to`; `q=000002`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-PUR-001-05 | Invalid parameters | none | `status=ANULADA`; `supplierId=abc`; `from=2026-13-01`; `from` after `to`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-PUR-001-07 | The trays by the step awaited (R3, slice 12c) | Pending orders of 500 000, 2 500 000 and 2 500 001 cents, a level-3 one reviewed, a draft, an approved one; another tenant's pending order | `awaiting=REVIEW`; `awaiting=AUTHORIZATION`; with `status=PENDIENTE_REVISION`; the level-2 one approved, again; `awaiting=APPROVE`; `awaiting` twice | The level-1 and the unreviewed level-3; the level-2 and the reviewed level-3; the level-2 only; the reviewed level-3 only; `400 QUERY_PARAM_INVALID` twice | | api |
| TC-PUR-001-08 | The orders with a pending revision (slice 12c stage 4) | An approved order with a pending revision, another without | `revision=PENDIENTE` | Only the first | — | api |
| TC-PUR-001-09 | The tray "Revisiones por aprobar" on screen (slice 12c stage 5) | An order with a pending revision | The logistics manager opens `?bandeja=revisiones` | The order listed | — | e2e |
| TC-PUR-001-06 | Tenant isolation and no permission | Orders in tenants A and B; a user without `purchase_order.read` | `GET /purchase-orders` as a user of B; with A's supplier as `supplierId`; as the user without the permission | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `purchase_order.read` | A's numbers do not show | api |

### UC-PUR-002: See a purchase order and its approval

**Goal:** The user reads an order, its lines, its level and who did each step of its approval.

**Description:** Returns the order with its lines and every approval round with its steps (`approval.api.Approvals.history`), each step with its actor's name; with increment 6c-1 also the supplier invoices that bill it and, per line, the invoiced quantity (BR-PUR-004; tested by TC-PAY-003-07 and TC-PAY-004-02). The page then shows an "Facturas" section (number, date, DTE, total, status, each a link for a user with `supplier_invoice.read`), "Facturado" per line, and "Registrar factura" on an `APROBADA` or `FACTURADA_PARCIAL` order for a user with `supplier_invoice.post` (UC-PAY-003 A1). An order has one round at most (a rejected order is terminal), but the history keeps the engine's shape. The order's page shows the header, the lines with their amounts, the total with IVA, the level and the steps it needs ("Nivel 2: revisión y autorización del gerente de logística" in the web's words, from the level), the timeline Carga, Revisión, Autorización with who and when, a rejection's or a cancellation's reason, and the actions the user may take in the order's status: "Editar", "Enviar a revisión", "Cancelar" (own draft); "Revisar", "Rechazar" (pending review); "Autorizar", "Rechazar" (pending authorisation); "Cancelar orden" (approved). An action the user is barred from by segregation of duties or by the level is shown disabled with the reason ("Usted envió esta orden", "Usted revisó esta orden", "Requiere autorización de Dirección"). Since slice 12c stage 4 (BR-PUR-010) also `revisionNo` (the approved revision its content is, 0 the original), `pendingRevision` (the number of its pending revision, or `null`) and `revisions`, newest first, each with its number, status, reason, invoice, quote reference, total, level, proposer, `version` (the `If-Match` of its actions), its rounds with their steps and its lines as proposed, each existing line with its base quantity and price at the proposal (`baseQuantityBefore`, `unitPriceBefore`; `null` on a new line); tested by TC-PUR-011-02, TC-PUR-015-01.

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** each line also answers `presentation` and `factor` (copied from the item's card when the line was saved), `quantity` in presentations, `baseQuantity` (quantity × factor) and `unitPrice` per presentation; `invoicedQuantity` stays in base units. The web shows the presentation beside the quantity ("12 Caja (288 u.)").

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens an order from the list |

**Preconditions:** Permission `purchase_order.read`.

**Postconditions (Success):** none; a read.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-004 as revised, BR-PAY-021):** each line's `invoicedQuantity` is what **posted** invoices bill; it also answers `heldQuantity` (what waiting invoices, `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, hold of it) and `authorizedExcess` (what authorisations let posted invoices bill above its quantity, UC-PAY-012 A1); `invoices` lists every invoice of the order with its status, the waiting and discarded ones included. The order's status counts posted invoices only. Web (stage 5): "Retenido" per line and the invoice's status chip. Tested by TC-PAY-003-40, TC-PAY-012-02, TC-PAY-015-01.

**Rules:** BR-PUR-001, BR-PUR-004, BR-PAY-021, BR-APR-002, BR-APR-005

**Prototype:** the row of `orders()` L7313 with `stages` L7311 and `actionButtons` L7312 (the prototype has no order page). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens an order |
| 2 | Web | Sends `GET /api/v1/purchase-orders/{id}` |
| 3 | System | Reads the order under RLS, its lines with their products, its rounds and steps, and the names of the steps' actors; with increment 6c-1, its supplier invoices (`supplier_invoice_order_idx`) and each line's quantity billed by the live ones |
| 4 | System | Answers `200` with the order's shape plus `lines` and `rounds`, and `ETag` |
| 5 | Web | Shows the page; the actions follow the status, the user's permissions, the level and the round (the step awaited by `round.stepCount`, "Who takes the next step"; `creator.id`, `round.submittedBy`, `round.validatedBy` compared with the signed-in user; the API decides). The timeline shows Carga, then one stage for a one-step round (Revisión at level 1, Autorización at level 2) or Revisión and Autorización for a two-step one |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: Product made inactive since** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A line's product with `active` false shows "Inactivo"; on a draft, the creator must replace it before submitting (UC-PUR-005 E5) |

#### API Endpoint

`GET /api/v1/purchase-orders/{id}`: synchronous. Answers the order's shape plus `lines`, `invoices` (increment 6c-1) and `rounds`: `[{ number, status, stepCount, openedAt, closedAt, steps: [{ kind, actor: { id, name }, occurredAt, reason }] }]`, rounds newest first, steps in the order they happened; `[]` for a draft. `ETag` is the version.

**Sample Response** `200`, `ETag: "4"`, the lines and rounds only

```json
{ "lines": [ { "lineNo": 1, "kind": "INVENTARIO", "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "active": true },
               "description": null, "quantity": 12000, "unitPrice": 45000, "amount": 540000 },
             { "lineNo": 2, "kind": "GASTO", "product": null, "description": "Servicio de fumigación de bodega",
               "quantity": 1000, "unitPrice": 150000, "amount": 150000 } ],
  "rounds": [ { "number": 1, "status": "APPROVED", "stepCount": 2, "openedAt": "2026-11-23T15:00:00Z", "closedAt": "2026-11-23T17:30:00Z",
    "steps": [ { "kind": "SUBMIT", "actor": { "id": "…", "name": "Compras Demo" }, "occurredAt": "2026-11-23T15:00:00Z", "reason": null },
               { "kind": "VALIDATE", "actor": { "id": "…", "name": "Revisor Demo" }, "occurredAt": "2026-11-23T16:10:00Z", "reason": null },
               { "kind": "APPROVE", "actor": { "id": "…", "name": "Logística Demo" }, "occurredAt": "2026-11-23T17:30:00Z", "reason": null } ] } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-002-01 | Order page with its actions | In the first demo company, a level-2 order the spec creates and submits as the purchasing assistant | Open it as the assistant, then as the reviewer (`revisor@example.test`), then as the logistics manager (`logistica@example.test`) | The header, the two lines with their amounts, "Total (IVA incluido)", "Nivel 2" and the timeline with the submission and one stage left, "Autorización" (R3, slice 12c) | The assistant sees no "Revisar" and no "Editar"; the reviewer sees no action; the logistics manager sees "Autorizar" and "Rechazar" | e2e |
| TC-PUR-002-02 | Body with lines and rounds | An order approved at level 2 in one step (R3): submitted by A, approved by C | `GET /purchase-orders/{id}` | `200`, `ETag: "3"`; lines in order with `amount`; one round `APPROVED`, `stepCount` 1, two steps (SUBMIT, APPROVE) | Actor names resolved; `round.closedBy` C, `round.validatedBy` null | api |
| TC-PUR-002-03 | Not found and tenant isolation | An order of tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-PUR-002-04 | No permission | A user without `purchase_order.read` | `GET /purchase-orders/{id}` | `403 AUTH_FORBIDDEN` | `params.permission` is `purchase_order.read` | api |
| TC-PUR-002-05 | Read only for a reader | The auditor (`purchase_order.read` only), an order pending review | Open it | Its data and its timeline | No "Editar", "Enviar a revisión", "Revisar", "Autorizar", "Rechazar" or "Cancelar" | e2e |

### UC-PUR-003: Create a purchase order as a draft

**Goal:** The purchasing assistant records an order to an active supplier, with its lines, to submit it now or later.

**Description:** Creates the order in `BORRADOR` with the next `OC` number of the order date's year (BR-NUM-002), its lines and their amounts, the total and the level. Nothing is submitted: the round opens with UC-PUR-005. The new-order page offers "Guardar borrador" (this use case) and "Guardar y enviar a revisión" (this use case, then UC-PUR-005 on the saved draft; if the submission is refused, the page opens the saved draft and says why).

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** a line's `quantity` is in its presentation and `unitPrice` per presentation, IVA included. An INVENTARIO line copies its product's `purchasePresentation` and `unitsPerPresentation` (read under the share lock the products already take), unless the body says `"inBaseUnit": true` (decision 2: `UNIDAD`, factor 1, for a remainder that is not a whole presentation); an ACTIVO_FIJO or GASTO line is `UNIDAD`/1. The stored `quantity` is the base quantity; E2 also refuses a base quantity above 1 000 000 000 thousandths (`OUT_OF_RANGE` on `lines[i].quantity` with the largest quantity of that presentation as `params.max`). The amount, the total and the level are the same expression as before (presentations × price). Web: the line of a product bought in another presentation says it under the quantity ("Caja de 24 · 48 unidades") with the switch "En unidades"; the price column reads "Precio por presentación (IVA incluido)". Tested by TC-PUR-003-10 and TC-PUR-003-11 (e2e, written, not yet run).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nueva orden" on the list; fills the header and the lines; "Guardar borrador" or "Guardar y enviar a revisión" |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.create`.

**Postconditions (Success):** An order in `BORRADOR` with its number, lines, `total`, `lineCount`, `approvalLevel` and the caller as its creator; an `audit_event` `purchase_order.create` with the number, the supplier, the branch, the total, the level and the number of lines (the lines summarised, not copied).

**Rules:** BR-PUR-002, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003, BR-INV-017, BR-DIM-001, BR-NUM-002, BR-APR-005

**Revision 12a-2 (designed 2026-12-03; built 2026-12-03, stage 2):** an `INVENTARIO` line's product must be available for purchase (E6, BR-INV-017).

**Prototype:** `window.bba34NewPO` L7315, `validate` L7308, `save` L7309. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva orden" (`/compras/ordenes/nueva`): the header (Proveedor with its info line, Fecha de la orden and Fecha requerida with today, Sucursal, Centro de costo for who may read them, Referencia de cotización, Observaciones) and one line (Tipo, Artículo or Descripción, Cantidad, Precio unitario (IVA incluido), Importe); adds lines; the summary shows the total, the level and the steps it needs, and warns when the total is above Q5,000.00 and the quote reference is empty; clicks "Guardar borrador" |
| 2 | Web | Sends `POST /api/v1/purchase-orders` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the line rules of BR-PUR-006); checks, reading them `FOR SHARE`, that the supplier is a supplier of the company in `ACTIVO` (BR-PUR-007), the branch and the cost centre active values of the company, and each `INVENTARIO` line's product an active `PRODUCTO` (BR-INV-003, BR-PUR-006) |
| 4 | System | In one transaction: computes each amount and the total; takes the next `OC` number of the order date's year; inserts the order (`BORRADOR`) and its lines; inserts the `audit_event` |
| 5 | System | Answers `201` with the order (and its `lines`), `Location` and `ETag` |
| 6 | Web | Shows "Se guardó el borrador {número}." and opens the order's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.create` |
| 2 | Web | A user without it sees no "Nueva orden" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PUR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`orderDate`, `requiredDate`, `supplierId`, `branchId`, `lines`; `lines[n].kind`; `lines[n].productId` on an `INVENTARIO` line; `lines[n].description` on an `ACTIVO_FIJO` or `GASTO` line), `INVALID_FORMAT` (a date or a UUID), `TOO_LONG` (`quoteReference` over 60, `notes` over 500, a description over 200), `OUT_OF_RANGE` (`orderDate` after today with `params.max`; `requiredDate` before `orderDate` with `params.min`; `lines` empty or over 50; a `quantity` or `unitPrice` below 1 or above its limit; on `lines[n]` a line whose amount rounds to 0 or is above 1 000 000 000 000 cents), `NOT_ALLOWED_VALUE` (`kind` outside the three; `currency` other than `GTQ`; `productId` on a line that is not `INVENTARIO`), `UNKNOWN_FIELD` (`number`, `status`, `total`, `amount`, `lineNo` or an unknown field) |
| 2 | Web | Shows each error under its field and line |

**E3: A reference cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-PUR-007, BR-SUP-003, BR-INV-003, BR-PUR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a supplier, branch, cost centre or product of the company: `REFERENCE_NOT_FOUND`; a supplier that is not `ACTIVO` (BR-PUR-007), an inactive branch, cost centre or product: `REFERENCE_INACTIVE`; a product of kind `SERVICIO` on an `INVENTARIO` line (BR-INV-003): `REFERENCE_NOT_ALLOWED` on `lines[n].productId` |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second order and no number taken; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E5: Waited too long for the number** (at Step 4) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the `OC` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E6: A product not for purchase** (at Step 3) `INV_PRODUCT_NOT_FOR_PURCHASE` (BR-INV-017) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `INVENTARIO` line names a product that is not available for purchase, read under the share lock the order takes on its products: `422` with `params.product` (its code) and `params.lineNo`, the first such line; nothing is saved. The form's picker offers only products for purchase (UC-INV-001's `purchasable=true`), so this answers a product turned off while the form was open. Submitting, reviewing and authorising the order check nothing more |

#### Alternative Flows

**A1: Save and submit** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Guardar y enviar a revisión" |
| 2 | Web | After the `201`, sends UC-PUR-005 with the new `ETag`; on success shows "Se envió la orden {número} a revisión."; on a refusal (for instance `PUR_QUOTE_REFERENCE_REQUIRED`) opens the saved draft with the reason |

**A2: Kind changed on a line** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Changing a line's kind clears its product and description (as the prototype) |

#### API Endpoint

`POST /api/v1/purchase-orders`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: the draft's body (above).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "orderDate": "2026-11-23", "requiredDate": "2026-11-30",
  "supplierId": "0193c1a0-2b00-7a10-8c01-000000000s01", "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01",
  "quoteReference": "COT-4587 / 2026", "notes": "Entrega en bodega central.",
  "lines": [ { "kind": "INVENTARIO", "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 12000, "unitPrice": 45000 },
             { "kind": "GASTO", "description": "Servicio de fumigación de bodega", "quantity": 1000, "unitPrice": 150000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/purchase-orders/{id}`, `ETag: "1"`: the order with `number` `OC-2026-000001`, `status` `BORRADOR`, `currency` `GTQ`, `total` 690000, `lineCount` 2, `approvalLevel` 2, `creator` the caller, `round` `null`, and its `lines` with `amount` 540000 and 150000.

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_PURCHASE` (422, revision 12a-2, built), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-003-01 | New order page with lines | The purchasing assistant of the first demo company; a seeded active supplier, branch and products | "Nueva orden"; pick the supplier, the branch; an Inventario line with a product, quantity and price; "Agregar línea", a Gasto line with a description; "Guardar borrador" | The notice with the number; the order's page "Borrador" with both lines | The summary showed the total, "Nivel 2" and the quote warning while the reference was empty; changing a line's kind cleared it | e2e |
| TC-PUR-003-02 | Created, amounts and level | none | The sample request | `201`, `Location`, `ETag: "1"` | Number `OC-<year>-000001` for a new company; `BORRADOR`; amounts 540000 and 150000; `total` 690000; `approvalLevel` 2; `round` `null`; no `approval_round` row | api |
| TC-PUR-003-03 | Rounding and level limits | none | A line of 1 500 thousandths at 333 cents; a line of 1 thousandth at 1 cent; totals of exactly 500 000, 500 001, 2 500 000 and 2 500 001 cents | `201` with amount 500 (half up); `400` with `OUT_OF_RANGE` on `lines[0]` (amount 0); `201` four times | Levels 1, 2, 2 and 3 | api |
| TC-PUR-003-04 | Audit event | none | Create an order | `201` | One `audit_event` `purchase_order.create` with `number`, `supplier`, `branch`, `total`, `approvalLevel`, `lineCount` in `after`; no line array | api |
| TC-PUR-003-05 | Invalid body | none | No lines; 51 lines; an `INVENTARIO` line without product; a `GASTO` line with a product and no description; `quantity` 0; `unitPrice` 1 000 000 000 001; `orderDate` 1999-12-31 (`OUT_OF_RANGE` with `min` 2000-01-01); a line of 1 000 000 000 thousandths at 1 000 000 000 000 cents; `requiredDate` before `orderDate`; `orderDate` tomorrow; `currency` `USD`; `"status": "APROBADA"`; `quoteReference` of 61 characters | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there; no number taken | api |
| TC-PUR-003-06 | References | A supplier `PENDIENTE_VALIDACION`, one `INACTIVO`; an inactive branch, cost centre and product; a `SERVICIO`; random ids | Each in turn | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE` on `supplierId` (both), `branchId`, `costCenterId`, `lines[0].productId`; `REFERENCE_NOT_ALLOWED` for the service; `REFERENCE_NOT_FOUND` for the random ids | api |
| TC-PUR-003-07 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one order; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One number taken | api |
| TC-PUR-003-08 | No permission and tenant isolation | The reviewer (no `purchase_order.create`); a supplier of tenant A | `POST` as the reviewer; as a user of B naming A's supplier | `403 AUTH_FORBIDDEN` with `purchase_order.create`; `400` with `REFERENCE_NOT_FOUND` on `supplierId` | Nothing saved in either tenant | api |
| TC-PUR-003-09 | A product not for purchase (revision 12a-2, stage 2; E6) | A good not for purchase; a good for purchase | An order with the second on line 1 and the first on line 2; then with the second only | `422 INV_PRODUCT_NOT_FOR_PURCHASE` with `params.product` and `params.lineNo` 2; `201` | Nothing saved on the refusal; an order approved before the flag was turned off still submits, reviews and authorises (TC-PAY-003-38 refuses its invoice) | api |
| TC-PUR-003-10 | The line copies the card's presentation (slice 12c stage 2; BR-PUR-008) | A good in `CAJA` of 24; a good in `UNIDAD` | A draft with 2 `CAJA` of the first at Q240.00, one of 5 of the first `inBaseUnit`, 10 of the second, a GASTO line; then the card changed to `PAQUETE` of 6 and the draft read again; a line of 50 000 boxes | `201`: `presentation` `CAJA`, `factor` 24, `quantity` 2000, `baseQuantity` 48000, `amount` 48000; `UNIDAD`/1 with 5000; `UNIDAD`/1 twice; the total the sum of presentations × price; the read keeps `CAJA`/24; `400 OUT_OF_RANGE` on `lines[0].quantity` with `max` 41666666 | Stored `quantity` in base units | api |
| TC-PUR-003-11 | A line in boxes on screen (slice 12c stage 2; BR-PUR-008) | A new good of the first demo company in `CAJA` of 24, created by the administrator | "Nueva orden", the product, quantity 2, "En unidades" on and off, price 240, "Guardar borrador" | The hint "Caja de 24 · 48 unidades", then "En unidades sueltas."; amount 480.00; the order's line "2 Caja de 24 · 48 unidad" and total Q 480.00 | The draft left rejected or cancelled (`finish`) | e2e |
| TC-PUR-003-12 | An asset line in whole units (revision 19a stage 2, BR-AST-007) | none | An `ACTIVO_FIJO` line of 2.5 units; of 101 units; of 3 units | `400` `NOT_ALLOWED_VALUE` on `lines[0].quantity`; `400` `OUT_OF_RANGE` on it; `201` | The same check on a change (UC-PUR-004) and a revision (UC-PUR-011) shares the code | api |


### UC-PUR-004: Change a draft

**Goal:** The purchasing assistant corrects their draft before submitting it.

**Description:** Replaces the draft's header and lines as a whole with the body (`PUT`: the whole state is sent, as UC-COA-007 does). Only a `BORRADOR` order, and only by its creator (BR-PUR-002). The number never changes, so the order date stays within the number's year. The amounts, total and level are computed again.

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** as UC-PUR-003: each save copies the card's presentation again (a draft follows its card until it is submitted); A1 compares the stored lines with what the save would write, the card's presentation of now included, so a card changed since the last save is no A1.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Editar" on their draft's page (`/compras/ordenes/{id}/editar`, the new-order page filled in); changes; "Guardar borrador" or "Guardar y enviar a revisión" |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.create`; the order is `BORRADOR` and the caller created it.

**Postconditions (Success):** The draft holds the new header and lines, `version` one higher; an `audit_event` `purchase_order.update` with the number and, before and after, the changed header fields and the total, level and number of lines.

**Rules:** BR-PUR-002, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003, BR-INV-017, BR-APR-005

**Revision 12a-2 (designed 2026-12-03; built 2026-12-03, stage 2):** an `INVENTARIO` line's product must be available for purchase (E7, BR-INV-017).

**Prototype:** none: a draft is a dead end in the prototype (L7312). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Editar", changes header fields or lines, clicks "Guardar borrador" |
| 2 | Web | Sends `PUT /api/v1/purchase-orders/{id}` with the whole body and `If-Match: "<version>"` |
| 3 | System | Validates the body as UC-PUR-003 step 3, the references included |
| 4 | System | In one transaction: locks the order where the id and the version match; checks it is `BORRADOR` and the caller is its creator; checks the order date's year is the number's; replaces the lines (delete and insert), updates the header, the total and the line count; inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se guardó el borrador." and the order's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.create` |

**E2: Invalid body or reference** (at Step 3) `VALIDATION_FAILED` (BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-INV-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PUR-003 E2 and E3. A field left out is `REQUIRED` when the draft's body requires it (a `PUT` sends the whole state) |

**E3: Order date in another year** (at Step 4) `VALIDATION_FAILED` (BR-PUR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The new `orderDate` is outside the year of the order's number: `OUT_OF_RANGE` on `orderDate` with `params.min` and `params.max` the first and last day of that year (and `max` not after today). A draft for another year is cancelled (UC-PUR-009) and created again |

**E4: Not a draft** (at Step 4) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `BORRADOR`. Answers `409` with `params.status`; nothing changes |
| 2 | Web | Reloads the order's page |

**E5: Not the creator** (at Step 4) `PUR_NOT_DRAFT_CREATOR` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller did not create the draft (the administrator included). Answers `403`; nothing changes |
| 2 | Web | "Editar" is shown only to the creator |

**E6: Stale or missing version, not found** (at Step 4) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` for an unknown id, another tenant's, or not a UUID |
| 2 | Web | On `412` says someone changed the order, reloads it and keeps the page's values to apply again |

**E7: A product not for purchase** (at Step 3) `INV_PRODUCT_NOT_FOR_PURCHASE` (BR-INV-017) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `INVENTARIO` line names a product that is not available for purchase, read under the share lock the order takes on its products: `422` with `params.product` (its code) and `params.lineNo`, the first such line; nothing is saved. The form's picker offers only products for purchase (UC-INV-001's `purchasable=true`), so this answers a product turned off while the form was open. Submitting, reviewing and authorising the order check nothing more |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body repeats the stored header and lines. Answers `200` with the order as it is: same `version`, no `audit_event`. The `If-Match`, status and creator checks still apply |

**A2: Save and submit** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | As UC-PUR-003 A1, with the `ETag` of this answer |

#### API Endpoint

`PUT /api/v1/purchase-orders/{id}`: synchronous. **A difference from `API_CONVENTIONS.md`, section 4:** a draft's header and lines are replaced as a whole, so the edit is a `PUT` of the whole state (the draft's body), not a merge patch; it keeps the conventions of an edit: **`If-Match` required** (`412`, `428`), only while the state allows editing. `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`: the sample request of UC-PUR-003 with the second line's `unitPrice` 120000.

**Sample Response** `200`, `ETag: "2"`: the order with `total` 660000, `approvalLevel` 2 and its `lines`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_PURCHASE` (422, revision 12a-2, built), `PUR_ORDER_STATUS_INVALID` (409), `PUR_NOT_DRAFT_CREATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-004-01 | Edit a draft on screen | The purchasing assistant's draft of two lines, created by the spec | "Editar"; remove a line, change a price; "Guardar borrador" | The notice; the page with one line and the new total | The level follows the total | e2e |
| TC-PUR-004-02 | Replaced as a whole | A draft of three lines at version 1 | `PUT` with two lines | `200`, `ETag: "2"` | Lines 1 and 2 only, the third gone; `total`, `lineCount`, `approvalLevel` recomputed; number unchanged; one `audit_event` `purchase_order.update` with the total and line count before and after | api |
| TC-PUR-004-03 | Not the creator | A draft created by A | B (with `purchase_order.create`) and the administrator `PUT` it | `403 PUR_NOT_DRAFT_CREATOR` each | Draft unchanged; no audit event | api |
| TC-PUR-004-04 | Not a draft | An order pending review; a cancelled one | `PUT` each as its creator | `409 PUR_ORDER_STATUS_INVALID` with `params.status` | Unchanged | api |
| TC-PUR-004-05 | Stale and missing `If-Match`, nothing changes | A draft at version 2 | `If-Match: "1"`; no header; the stored body with `If-Match: "2"` | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED`; `200` with `version` 2 | No audit event for any | api |
| TC-PUR-004-06 | Date in another year, invalid body | A draft numbered in the current year | `orderDate` 31 December of the year before; no `lines`; a `number` field | `400 VALIDATION_FAILED`: `OUT_OF_RANGE` on `orderDate` with `min` and `max`; `REQUIRED` on `lines`; `UNKNOWN_FIELD` on `number` | Unchanged | api |
| TC-PUR-004-07 | Tenant isolation and no permission | A draft of tenant A | `PUT` as a user of B with `purchase_order.create`; as a reviewer of A | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `purchase_order.create` | | api |
| TC-PUR-004-08 | A product not for purchase on a change (revision 12a-2, stage 2; E7) | A draft naming a good, turned off since | `PUT` the draft with its other line changed, the good kept (an unchanged body is A1); with that line removed | `422 INV_PRODUCT_NOT_FOR_PURCHASE`; `200` | | api |


### UC-PUR-005: Submit a draft for approval

**Goal:** The purchasing assistant sends their draft for review.

**Description:** Moves a draft from `BORRADOR` to `PENDIENTE_REVISION` and opens its approval round with the creator as submitter (`Approvals.submit`). The round's step count is the database's, from the order's level (ADR-0017, amendments 2 and 5): since R3 one step for level 1 and 2, two for level 3. The order must still be valid: its supplier `ACTIVO` (BR-PUR-007), its branch, cost centre and products active (BR-PUR-006), and a quote reference when the total is above Q5,000.00 (BR-PUR-003). From now on the order's content is frozen (BR-PUR-002).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Enviar a revisión" on their draft's page, confirms; or "Guardar y enviar a revisión" |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.create`; the order is `BORRADOR` and the caller created it.

**Postconditions (Success):** Status `PENDIENTE_REVISION`; `current_round_id` names round 1, `OPEN`, with `step_count` 1 or 2 and the `SUBMIT` step by the creator; `version` one higher; an `audit_event` `purchase_order.submit` with the number, the total and the level.

**Rules:** BR-PUR-001, BR-PUR-002, BR-PUR-003, BR-PUR-006, BR-PUR-007, BR-SUP-003, BR-APR-001, BR-APR-005

**Prototype:** `save('SUBMIT')` L7309 (status PENDIENTE_REVISION, audit ENVIADO_REVISION). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Enviar a revisión"; the confirmation shows the total, the level and who must act next; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/submit` with `If-Match` |
| 3 | System | Locks the order where the id and the version match; checks it is `BORRADOR` and the caller is its creator |
| 4 | System | Reads the supplier `FOR SHARE` and checks it is `ACTIVO`; checks the branch, the cost centre and each line's product are still active; checks the quote reference when the total is above 500 000 cents |
| 5 | System | In one transaction: opens the round (`Approvals.submit`; the purchasing trigger on `approval_round` sets its step count from the order's level); sets `PENDIENTE_REVISION` and `current_round_id`; inserts the `audit_event` |
| 6 | System | Answers `200` with the order and the new `ETag` |
| 7 | Web | Shows "Se envió la orden a revisión." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.create` |

**E2: Not a draft** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `BORRADOR` (already submitted, rejected or cancelled). Answers `409` with `params.status`; nothing changes |

**E3: Not the creator** (at Step 3) `PUR_NOT_DRAFT_CREATOR` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`; nothing changes |

**E4: Supplier not active** (at Step 4) `PUR_SUPPLIER_NOT_ACTIVE` (BR-PUR-007, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier left `ACTIVO` since the draft was saved (deactivated, blocked, or sent back to approval by a sensitive change). Answers `422` with `params.supplier` (its code) and `params.status`; nothing changes |
| 2 | Web | Says the supplier cannot be used now; the creator may wait, change the supplier (UC-PUR-004) or cancel the draft |

**E5: A reference became inactive** (at Step 4) `PUR_REFERENCE_INACTIVE` (BR-PUR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch, the cost centre or a line's product was made inactive since the draft was saved. Answers `422` with `params.fields`, the paths of the draft's body (`branchId`, `costCenterId`, `lines[n].productId`); nothing changes |
| 2 | Web | Marks those fields; the creator corrects the draft (UC-PUR-004) |

**E6: Quote reference missing** (at Step 4) `PUR_QUOTE_REFERENCE_REQUIRED` (BR-PUR-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The total is above 500 000 cents and `quoteReference` is empty. Answers `422` with `params.threshold` 500000 and `params.total`; nothing changes |
| 2 | Web | The confirmation already warned; the creator adds the reference (UC-PUR-004) |

**E7: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

**A1: The database sets and keeps the round's step count** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Whoever inserts a `PURCHASE_ORDER` round (the application or a data fix), the trigger sets `step_count` from the order's stored `approval_level`, refuses a different count and a round for an order that is missing or not a draft; the status guard refuses `PENDIENTE_REVISION` without an `OPEN` round of the order. TC-PUR-005-08 breaks each one as the owner role |

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/submit`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version: a second call finds the order `PENDIENTE_REVISION` and answers `409`).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the order with `status` `PENDIENTE_REVISION` and `round` `{ "number": 1, "status": "OPEN", "stepCount": 2, "submittedBy": "<the caller>", "validatedBy": null, "closedBy": null, "rejectionReason": null }`.

**Error codes:** `PUR_ORDER_STATUS_INVALID` (409), `PUR_NOT_DRAFT_CREATOR` (403), `PUR_SUPPLIER_NOT_ACTIVE` (422), `PUR_REFERENCE_INACTIVE` (422), `PUR_QUOTE_REFERENCE_REQUIRED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-005-01 | Submit on screen | The purchasing assistant's level-1 draft, created by the spec | "Enviar a revisión", confirm | The notice; "Pendiente de revisión"; the timeline shows the submission by the assistant | "Editar" and "Enviar a revisión" are gone | e2e |
| TC-PUR-005-02 | Submitted, step count by level | Drafts of 500 000, 500 001, 2 500 000 and 2 500 001 cents (with a quote reference), created by A | A submits each | `200`, `PENDIENTE_REVISION`, `version` +1 | Rounds `OPEN` with `step_count` 1, 1, 1 and 2 (R3) and one `SUBMIT` by A; one `audit_event` `purchase_order.submit` each with `total` and `approvalLevel` | api |
| TC-PUR-005-03 | Quote reference | A draft of 500 001 cents without a reference; one of 500 000 without | Submit each | `422 PUR_QUOTE_REFERENCE_REQUIRED` with `threshold` 500000 and `total` 500001; then `200` | The first stays `BORRADOR`, no round | api |
| TC-PUR-005-04 | Supplier no longer active | A draft whose supplier was then deactivated; one whose supplier went back to `PENDIENTE_VALIDACION` | Submit each | `422 PUR_SUPPLIER_NOT_ACTIVE` with `params.supplier` and `params.status` `INACTIVO`, then `PENDIENTE_VALIDACION` | No round | api |
| TC-PUR-005-05 | References inactive since | A draft whose branch, then a line's product, was made inactive after saving | Submit | `422 PUR_REFERENCE_INACTIVE` with `params.fields` `["branchId"]`, then `["lines[1].productId"]` | No round | api |
| TC-PUR-005-06 | Not the creator, not a draft | A draft created by A; an order already pending review | B and the administrator submit the draft; A submits the pending one | `403 PUR_NOT_DRAFT_CREATOR` twice; `409 PUR_ORDER_STATUS_INVALID` with `params.status` `PENDIENTE_REVISION` | Nothing changed | api |
| TC-PUR-005-07 | Stale version, not found, no permission | A draft at version 1 | `If-Match: "0"`; no header; another tenant's id; as a reviewer without `purchase_order.create` | `412`; `428`; `404`; `403` with `purchase_order.create` | | api |
| TC-PUR-005-09 | A round opened before R3 keeps its count (slice 12c) | A scratch database migrated to the version before `V20261207234000`, with a level-2 order pending review and its two-step round; a level-2 draft | Migrate; validate and authorise the old round through the guards; open the draft's round | Each change passes | The old order `APROBADA` with its round of 2 steps `APPROVED`; the draft's round has 1 step (ADR-0017, amendment 5) | api |
| TC-PUR-005-08 | The database keeps the round and the status | As the owner role | A `PURCHASE_ORDER` round for a level-2 order with `step_count` 2, and for a level-3 order with `step_count` 1 (R3); one for a missing order; one for an order already pending; an order set to `PENDIENTE_REVISION` with no round or with another order's round; a line inserted, updated and deleted on a pending order; the `total` of a pending order changed; a draft changed with `updated_by` not its creator; a commit whose `total` differs from the sum of the lines | The database refuses each | BR-PUR-001, BR-PUR-002 and BR-PUR-006 hold without the application (ADR-0017, amendment 2) | api |

### UC-PUR-006: Review a purchase order

**Goal:** The purchasing reviewer checks a submitted order: at level 1 this approves it; at level 3 it goes on to authorisation; a level-2 order is not the review's (R3).

**Description:** For a `PENDIENTE_REVISION` order whose supplier is still `ACTIVO` (BR-PUR-007), the round's own step count decides ("Who takes the next step", R3 since slice 12c): on a one-step round of a level-1 order the review is the round's single `APPROVE` step (`Approvals.approve`), the round closes `APPROVED` and the order is `APROBADA`; on a two-step round (level 3, or a level-2 round opened before R3) it is the `VALIDATE` step (`Approvals.validate`) and the order is `PENDIENTE_AUTORIZACION` (BR-PUR-001); a one-step round of a level-2 order is the authorisation's, so the review is refused (E6). The reviewer cannot be the submitter (BR-APR-002, kept by the engine and its trigger).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer |
| Trigger | "Revisar" on an order of the tray "Por revisar", confirms |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.review`; the order is `PENDIENTE_REVISION`.

**Postconditions (Success):** A one-step round (level 1): status `APROBADA`, the round `APPROVED` with the `APPROVE` step by the reviewer. A two-step round: status `PENDIENTE_AUTORIZACION`, the round's `VALIDATE` step by the reviewer. `version` one higher; an `audit_event` `purchase_order.review` with the number, the level and the new status.

**Rules:** BR-PUR-001, BR-PUR-002, BR-PUR-007, BR-SUP-003, BR-APR-002, BR-APR-005

**Prototype:** `bba34POReview` L7317. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Revisar"; the confirmation says "Con su revisión la orden queda aprobada" (a one-step round) or "Pasará a autorización" (a two-step round); confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/review` with `If-Match` |
| 3 | System | Locks the order where the id and the version match; checks it is `PENDIENTE_REVISION`; reads the supplier `FOR SHARE` and checks it is `ACTIVO` |
| 4 | System | In one transaction: a one-step round, `Approvals.approve` and status `APROBADA`; a two-step round, `Approvals.validate` and status `PENDIENTE_AUTORIZACION` (each applies BR-APR-002); inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se aprobó la orden." or "La orden pasó a autorización." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.review` |

**E2: Wrong status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `PENDIENTE_REVISION` (a draft, already reviewed, decided or cancelled). Answers `409` with `params.status`; nothing changes |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reviewer submitted the round (the administrator included). Answers `422` with `params.step` `APPROVE` (a one-step round) or `VALIDATE` (a two-step round) and `params.role` `SUBMITTER`; nothing changes. A pending order is never changed, so no `EDITOR` |
| 2 | Web | "Revisar" was already disabled with "Usted envió esta orden" |

**E4: Supplier not active** (at Step 3) `PUR_SUPPLIER_NOT_ACTIVE` (BR-PUR-007, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.supplier` and `params.status`; nothing changes |
| 2 | Web | Says the supplier cannot be used now; the reviewer may reject the order (UC-PUR-008) or wait |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |
| 2 | Web | On `412` reloads the order and asks again |

**E6: A level-2 order's single step is the authorisation's** (at Step 3) `AUTH_FORBIDDEN` (BR-PUR-001, R3; slice 12c)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is `PENDIENTE_REVISION` with a one-step round and level 2. Answers `403` with `params.permission` = `purchase_order.approve`, checked after the status and before the supplier; nothing changes |
| 2 | Web | "Revisar" is not shown for such an order; "Autorizar" is, to a holder of `purchase_order.approve` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/review`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the order with `status` `PENDIENTE_AUTORIZACION` and `round.validatedBy` the caller (a two-step round), or `status` `APROBADA` and `round.status` `APPROVED`, `round.closedBy` the caller (level 1).

**Error codes:** `PUR_ORDER_STATUS_INVALID` (409), `PUR_SUPPLIER_NOT_ACTIVE` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-006-01 | Level 1 approved by the review on screen | A level-1 order the spec creates and submits as the purchasing assistant | The reviewer (`revisor@example.test`) opens the tray "Por revisar" (`?bandeja=revisar`, R3), the order, "Revisar", confirms | The notice; "Aprobada" | The timeline has two stages, the submission and the review; no "Autorizar" | e2e |
| TC-PUR-006-02 | Level 1: the review approves | A level-1 order submitted by A | B reviews | `200`, `APROBADA`, `version` +1 | Round `APPROVED` with SUBMIT by A and APPROVE by B, no VALIDATE; one `audit_event` `purchase_order.review` with `approvalLevel` 1 and `status` `APROBADA` | api |
| TC-PUR-006-03 | Level 3: the review validates (R3: level 2 is TC-PUR-006-07) | A level-3 order submitted by A | B reviews it | `200`, `PENDIENTE_AUTORIZACION` | Rounds still `OPEN` with VALIDATE by B; `audit_event` with `status` `PENDIENTE_AUTORIZACION` | api |
| TC-PUR-006-04 | Submitter cannot review | An order submitted by the administrator; one submitted by A | The administrator reviews the first; A (given `purchase_order.review`) the second | `422 APR_SEGREGATION_OF_DUTIES` with `params.role` `SUBMITTER` and `params.step` `APPROVE` (level 1) or `VALIDATE` | Nothing changed; no step | api |
| TC-PUR-006-05 | Wrong status, supplier not active | A draft; an order pending authorisation; a pending order whose supplier was then blocked | B reviews each | `409 PUR_ORDER_STATUS_INVALID` twice with `params.status`; `422 PUR_SUPPLIER_NOT_ACTIVE` with `params.status` `BLOQUEADO` | Nothing changed | api |
| TC-PUR-006-07 | A level-2 order is the authorisation's (R3, slice 12c) | A level-2 order submitted by A (one-step round) | The reviewer, and a user with `purchase_order.review` only, review it | `403 AUTH_FORBIDDEN` with `params.permission` `purchase_order.approve` | Still `PENDIENTE_REVISION`, only the `SUBMIT` step, no `purchase_order.review` event | api |
| TC-PUR-006-06 | Stale version, not found, no permission | An order pending review | `If-Match: "0"`; no header; another tenant's id; as the logistics manager (no `purchase_order.review`) | `412`; `428`; `404`; `403` with `purchase_order.review` | | api |

### UC-PUR-007: Authorise a purchase order

**Goal:** The logistics manager (up to Q25,000.00) or management (above) gives a reviewed order its final approval.

**Description:** Since R3 (slice 12c stage 1) also approves the single step of a one-step round straight from `PENDIENTE_REVISION`: always for a level-2 order, and for a level-1 order as the review's alternative ("Who takes the next step"); a two-step round still needs its review first. Moves a `PENDIENTE_AUTORIZACION` order to `APROBADA` with the round's `APPROVE` step (`Approvals.approve`), when the supplier is still `ACTIVO` (BR-PUR-007). Level 2 needs `purchase_order.approve`; level 3 needs `purchase_order.approve_unlimited` as well, checked by the application after reading the order's level (BR-PUR-001; the engine checks only order and segregation, ADR-0017). The authoriser is neither the submitter nor the reviewer (BR-APR-002).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager (levels 1 and 2) or management (level 3) |
| Trigger | "Autorizar" on an order of the tray "Por autorizar", confirms |

**Preconditions:** Permissions `purchase_order.read` and `purchase_order.approve` (and `purchase_order.approve_unlimited` for level 3); the order is `PENDIENTE_AUTORIZACION`, or `PENDIENTE_REVISION` with a one-step round (R3).

**Postconditions (Success):** Status `APROBADA`; the round `APPROVED` with the `APPROVE` step by the authoriser; `version` one higher; an `audit_event` `purchase_order.approve` with the number, the total and the level.

**Rules:** BR-PUR-001, BR-PUR-002, BR-PUR-007, BR-SUP-003, BR-APR-002, BR-APR-005

**Prototype:** `bba34POApprove` L7318, the button of `actionButtons` L7312. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Autorizar"; the confirmation shows the supplier, the total and the level; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/approve` with `If-Match` |
| 3 | System | Locks the order where the id and the version match; checks it is `PENDIENTE_AUTORIZACION`, or `PENDIENTE_REVISION` with a one-step round (R3); at level 3 checks the caller holds `purchase_order.approve_unlimited`; reads the supplier `FOR SHARE` and checks it is `ACTIVO` |
| 4 | System | In one transaction: adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002 and closes the round `APPROVED`); sets `APROBADA`; inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se autorizó la orden." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.approve` |

**E2: Level 3 without the higher permission** (at Step 3) `AUTH_FORBIDDEN` (BR-PUR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is level 3 and the caller holds `purchase_order.approve` only. Answers `403` with `params.permission` = `purchase_order.approve_unlimited`; nothing changes |
| 2 | Web | "Autorizar" was already disabled with "Requiere autorización de Dirección" |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The authoriser submitted or reviewed the round. Answers `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER` or `VALIDATOR`; nothing changes |
| 2 | Web | "Autorizar" was already disabled with "Usted envió esta orden" or "Usted revisó esta orden" |

**E4: Wrong status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is neither `PENDIENTE_AUTORIZACION` nor `PENDIENTE_REVISION` with a one-step round (a two-step round not yet reviewed, an approved, rejected or cancelled order). Answers `409` with `params.status` |

**E5: Supplier not active** (at Step 3) `PUR_SUPPLIER_NOT_ACTIVE` (BR-PUR-007, BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.supplier` and `params.status`; nothing changes |

**E6: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/approve`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Access: `purchase_order.approve` by annotation; `purchase_order.approve_unlimited` checked by the use case for a level-3 order (E2).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "4"`: the order with `status` `APROBADA`, `round.status` `APPROVED`, `round.closedBy` the caller.

**Error codes:** `PUR_ORDER_STATUS_INVALID` (409), `PUR_SUPPLIER_NOT_ACTIVE` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-007-01 | Full flow on screen: draft, submit, authorise (R3: level 2 in one step, slice 12c) | First demo company: a seeded `ACTIVO` supplier (seed `080`), branch and products; the users `compras@example.test` (COMPRAS_AUX), `revisor@example.test` (COMPRAS_REV), `logistica@example.test` (LOG_GER) | The assistant creates a level-2 order with a quote reference and clicks "Guardar y enviar a revisión"; the reviewer opens the tray "Por revisar" and the order; the logistics manager opens the tray "Por autorizar", the order, "Autorizar" | "Pendiente de revisión", then "Aprobada" | The order is not in the reviewer's tray and the reviewer has no action; the timeline shows two steps, the submission by the assistant and the authorisation by the logistics manager | e2e |
| TC-PUR-007-02 | Level 3 needs management on screen | A level-3 order the spec creates, submits and reviews as above | The logistics manager opens it; then the administrator (`admin@example.test`) "Autorizar" | The manager sees "Autorizar" disabled with "Requiere autorización de Dirección"; the administrator authorises: "Aprobada" | | e2e |
| TC-PUR-007-03 | Authorised at level 2 in one step (R3, slice 12c) | A level-2 order submitted by A; a level-1 one submitted by A; a level-1 one submitted by the administrator | C (`purchase_order.approve`) authorises the first two; the administrator the third | `200`, `APROBADA`, `version` 3, twice; `422 APR_SEGREGATION_OF_DUTIES` with `SUBMITTER` | Round `APPROVED` of 1 step, `closedAt` set, steps SUBMIT A, APPROVE C; one `audit_event` `purchase_order.approve` with `total`, `approvalLevel` and `stepCount` | api |
| TC-PUR-007-04 | Level-3 permission | A level-3 order submitted by A, reviewed by B | C with `purchase_order.approve` only; then D with both | `403 AUTH_FORBIDDEN` with `params.permission` `purchase_order.approve_unlimited`; then `200`, `APROBADA` | Nothing changed after the `403`: no step, round `OPEN` | api |
| TC-PUR-007-05 | Three people | A level-3 order (two steps, R3) submitted by A, reviewed by B, with `purchase_order.approve_unlimited` given where needed; A and B given `purchase_order.approve` | A authorises; B authorises; the administrator who submitted another order authorises it | `422 APR_SEGREGATION_OF_DUTIES` with `params.role` `SUBMITTER`, `VALIDATOR`, `SUBMITTER` | The administrator is bound too | api |
| TC-PUR-007-06 | Wrong status, supplier not active | A level-3 order pending review (two steps); an approved one; one pending authorisation whose supplier was then inactivated | C authorises each | `409 PUR_ORDER_STATUS_INVALID` twice; `422 PUR_SUPPLIER_NOT_ACTIVE` | Nothing changed | api |
| TC-PUR-007-07 | Stale version, not found, no permission | An order pending authorisation | `If-Match: "0"`; no header; another tenant's id; as the reviewer (no `purchase_order.approve`) | `412`; `428`; `404`; `403` with `purchase_order.approve` | | api |
| TC-PUR-007-08 | The database keeps the steps and the status | As the owner role | An `APPROVE` step on a two-step `PURCHASE_ORDER` round with no `VALIDATE`; a `VALIDATE` on a one-step one; an `APPROVE` by the validator; an order set to `APROBADA` while its round is `OPEN`; to `RECHAZADA` while it is `APPROVED`; an `APROBADA` order set back to `PENDIENTE_AUTORIZACION`; a `SUPPLIER` round inserted with `step_count` 1 | The database refuses each | BR-APR-002 and BR-PUR-002 hold without the application; a supplier round still has two steps (ADR-0017, amendment 2) | api |

### UC-PUR-008: Reject a purchase order

**Goal:** The reviewer, or the authoriser of the order's level, turns a submitted order down with the reason.

**Description:** Moves a `PENDIENTE_REVISION` or `PENDIENTE_AUTORIZACION` order to `RECHAZADA` with a reason (1 to 500 characters), closing the round `REJECTED` (`Approvals.reject`). It needs the permission of the step it replaces ("Who takes the next step", R3): a step awaiting the review needs `purchase_order.review` (a level-1 order's single step takes `purchase_order.approve` too); a step awaiting the authorisation, a level-2 order's single step included, needs `purchase_order.approve`, and `purchase_order.approve_unlimited` too at level 3 (ADR-0017: "a rejection needs the permission of the step it replaces"). The submitter cannot reject (the engine, BR-APR-002), and at authorisation the reviewer cannot either (BR-PUR-002; checked by purchasing, since the engine lets a validator reject). A rejected order is terminal: the buyer creates a new one.

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer or logistics manager (management at level 3) |
| Trigger | "Rechazar" on the order's page, writes the reason, confirms |

**Preconditions:** Permission `purchase_order.read`, and the permission of the status (above); the order is `PENDIENTE_REVISION` or `PENDIENTE_AUTORIZACION`.

**Postconditions (Success):** Status `RECHAZADA`; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `purchase_order.reject` (WARNING) with the number, the status it left and the reason.

**Rules:** BR-PUR-001, BR-PUR-002, BR-APR-002, BR-APR-005

**Prototype:** `bba34POReject` L7319, the button of `actionButtons` L7312. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; a dialog asks for "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Refuses a caller with neither `purchase_order.review` nor `purchase_order.approve` before reading the order; validates the reason; locks the order by its id; checks the status, then the permission of the step awaited (the status, the round's step count and the level), then the version (the permission depends on the status, so the status is read first); at `PENDIENTE_AUTORIZACION`, checks the caller is not the round's validator |
| 4 | System | In one transaction: adds the `REJECT` step with the reason (`Approvals.reject`, which applies BR-APR-002 and closes the round `REJECTED`); sets `RECHAZADA`; inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se rechazó la orden."; the page shows the reason |

#### Error Flows

**E1: No permission for the step** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005, BR-PUR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `purchase_order.review` nor `purchase_order.approve`: `403` with `params.permission` `purchase_order.review`, before the order is read, so its existence and status do not show. Since R3 (slice 12c) the permission is the step's ("Who takes the next step"): a one-step level-1 round takes either code; a one-step level-2 round needs `purchase_order.approve` (`403` naming it); a two-step round pending review without `purchase_order.review`: `403` naming it. Pending authorisation without `purchase_order.approve`: `403` naming it; at level 3 without `purchase_order.approve_unlimited`: `403` naming it. The endpoint is open to any session; this check is the use case's, since the permission depends on the status and the level (as UC-SUP-007) |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The rejecter submitted the round: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER` (the engine). Pending authorisation, the rejecter reviewed it: `422` with `params.step` `REJECT` and `params.role` `VALIDATOR` (purchasing, before calling the engine). Nothing changes |

**E4: Wrong status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither pending status: `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/reject`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body `{ "reason": "…" }` (1 to 500 characters). Access: any session, the permission checked by status and level (E1).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "reason": "El precio cotizado supera el de la última compra; solicitar otra cotización." }
```

**Sample Response** `200`, `ETag: "3"`: the order with `status` `RECHAZADA`, `round.status` `REJECTED`, `round.closedBy` the caller and `round.rejectionReason` the reason.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `PUR_ORDER_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-008-01 | Reject on screen | An order the spec creates and submits as the purchasing assistant | The reviewer opens it, "Rechazar", writes a reason, confirms | The notice; "Rechazada" with the reason | No action is left on the page; the assistant's page shows the reason too | e2e |
| TC-PUR-008-02 | Rejected at review | Submitted by A | B (`purchase_order.review`) rejects with a reason | `200`, `RECHAZADA` | Round `REJECTED` with the reason on its `REJECT` step; one `audit_event` `purchase_order.reject` WARNING with the reason and `fromStatus` `PENDIENTE_REVISION` | api |
| TC-PUR-008-03 | Rejected at authorisation, permission by level | A level-2 order submitted by A (one step, R3) and a level-3 one submitted by A and reviewed by B | B (`purchase_order.review` only) rejects the level-2 one (`403` naming `purchase_order.approve`); C (`purchase_order.approve` only) rejects the level-2 one, then the level-3 one; D (both permissions) rejects the level-3 one | `200`; `403 AUTH_FORBIDDEN` with `params.permission` `purchase_order.approve_unlimited`; `200` | The level-3 order unchanged after the `403` | api |
| TC-PUR-008-04 | Permission by status | A level-3 order pending review; pending authorisation; a level-1 order pending review; a reader with `purchase_order.read` only | The reader rejects the first and a random id; the logistics manager (no `purchase_order.review`) the first; the reviewer (no `purchase_order.approve`) the second; the logistics manager the level-1 one | `403` naming `purchase_order.review` both times for the reader (no `404`); `403` with `purchase_order.review`; `403` with `purchase_order.approve`; `200` (R3: either code at a level-1 order's single step) | Nothing changed but the level-1 one | api |
| TC-PUR-008-05 | Segregation | Submitted by A; a level-3 one (two steps, R3) submitted by A and reviewed by B (B given `purchase_order.approve` and `purchase_order.approve_unlimited`) | A rejects the first; B rejects the second | `422 APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `SUBMITTER`, then `VALIDATOR` | Rounds still `OPEN` | api |
| TC-PUR-008-06 | Reason, status, version, tenant | Pending review at version 2; an approved order; an order of tenant B | `{}`; `{ "reason": "  " }`; 501 characters; reject the approved one; `If-Match: "1"`; no header; B's id as a user of A | `400` with `REQUIRED` twice and `TOO_LONG`; `409 PUR_ORDER_STATUS_INVALID`; `412`; `428`; `404` | Nothing changed | api |

### UC-PUR-009: Cancel a purchase order

**Goal:** A draft that will not be sent, or an approved order that will not be used, is closed for good with the reason.

**Description:** Moves a `BORRADOR` order (by its creator, with `purchase_order.create`) or an `APROBADA` order (with `purchase_order.cancel`) to `CANCELADA` with a reason (1 to 500 characters). The number is kept, so the series has no gap (BR-NUM-002). A pending order is not cancelled: it is rejected (UC-PUR-008). An approved order can be cancelled only while nothing is invoiced against it (BR-PUR-002): from increment 6c-1 an order with a live supplier invoice is `FACTURADA_PARCIAL` or `FACTURADA`, which E3 refuses, and the invoice and the cancellation lock the order's row, so they never cross; the status guard refuses it too (tested by TC-PAY-003-09). An order whose invoices are all voided is `APROBADA` again and can be cancelled. The round of an approved order stays `APPROVED`: the cancellation is the order's, not a step of its approval.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant (own draft); purchasing reviewer or logistics manager (approved order) |
| Trigger | "Cancelar" on the draft's page or "Cancelar orden" on the approved order's page, writes the reason, confirms |

**Preconditions:** Permission `purchase_order.read`, and `purchase_order.create` (own draft) or `purchase_order.cancel` (approved order).

**Postconditions (Success):** Status `CANCELADA`; `cancelReason`, `cancelledAt`, `cancelledBy` set; `version` one higher; an `audit_event` `purchase_order.cancel` (WARNING) with the number, the status it left and the reason.

**Revision 12c (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-002 as revised by the user 2026-12-07):** an `APROBADA` order is not cancelled while a waiting supplier invoice bills it (E7); a discard (UC-PAY-015) frees it. The order's live revision (stage 4) refuses it too.

**Rules:** BR-PUR-002, BR-PAY-021, BR-PUR-010, BR-APR-005

**Prototype:** none: the prototype cannot cancel an order. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Cancelar orden"; a dialog asks for "Motivo de la cancelación" (required, up to 500 characters) and says the number is kept; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/cancel` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Refuses a caller with neither `purchase_order.create` nor `purchase_order.cancel` before reading the order; validates the reason; locks the order by its id; checks the status, then the permission of that status (a draft: `purchase_order.create` and its creator; an approved order: `purchase_order.cancel`), then the version |
| 4 | System | In one transaction: sets `CANCELADA` with the reason, the time and the caller; inserts the `audit_event` |
| 5 | System | Answers `200` with the order and the new `ETag` |
| 6 | Web | Shows "Se canceló la orden."; the page shows the reason |

#### Error Flows

**E1: No permission for the status** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `purchase_order.create` nor `purchase_order.cancel`: `403` with `params.permission` `purchase_order.cancel`, before the order is read. A draft without `purchase_order.create`, or an approved order without `purchase_order.cancel`: `403` naming the one missing. The endpoint is open to any session; this check is the use case's, since the permission depends on the status |

**E2: Not the creator of the draft** (at Step 3) `PUR_NOT_DRAFT_CREATOR` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is a draft and the caller did not create it. Answers `403`; nothing changes |

**E3: Wrong status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is pending, rejected or already cancelled, or (from increment 6c-1) invoiced: `FACTURADA_PARCIAL` or `FACTURADA`. Answers `409` with `params.status` |
| 2 | Web | A pending order offers "Rechazar", not "Cancelar"; an invoiced order offers neither |

**E4: No reason** (at Step 3) `VALIDATION_FAILED` (BR-PUR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` absent, `null` or blank: `REQUIRED`; over 500 characters: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E6: A revision is pending** (at Step 3) `PUR_REVISION_PENDING` (BR-PUR-010), slice 12c stage 4

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `APROBADA` or `FACTURADA_PARCIAL` order with a pending revision (UC-PUR-011), read under the order's lock (a revision's actions lock it too): `409` with `params.revision` (its number); nothing changes. The order's guard refuses it too. The revision is rejected or withdrawn first |
| 2 | Web | (stage 5) Says the revision waits, naming it |

**E7: An invoice waits on the order** (at Step 3) `PUR_ORDER_HAS_WAITING_INVOICE` (BR-PUR-002, BR-PAY-021), slice 12c stage 3

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `APROBADA` order billed by a `PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA` invoice, read under the order's lock (an invoice's record, authorisation and discard take the order's lock too). Answers `409` with `params.invoice` (its number); nothing changes. The order's guard refuses it too |
| 2 | Web | (stage 5) Says an invoice waits on the order, naming it |

(E6 is kept for the order's live revision, stage 4.)

#### Alternative Flows

**A1: Cancel own draft** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The creator clicks "Cancelar" on their draft; the same dialog |
| 2 | System | Checks `purchase_order.create` and that the caller created it; sets `CANCELADA`. No round exists |

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/cancel`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body `{ "reason": "…" }` (1 to 500 characters). Access: any session, the permission checked by status (E1).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "4"`

```json
{ "reason": "El proveedor no puede entregar antes de la fecha requerida." }
```

**Sample Response** `200`, `ETag: "5"`: the order with `status` `CANCELADA`, `cancelReason` the reason, `cancelledBy` the caller; `round.status` still `APPROVED`.

**Error codes:** `VALIDATION_FAILED` (400), `PUR_NOT_DRAFT_CREATOR` (403), `PUR_ORDER_STATUS_INVALID` (409), `PUR_ORDER_HAS_WAITING_INVOICE` (409, slice 12c), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-009-01 | Cancel a draft on screen | The purchasing assistant's draft, created by the spec | "Cancelar", a reason, confirm | The notice; "Cancelada" with the reason | The number still shows; no action is left | e2e |
| TC-PUR-009-02 | Cancel an approved order | An approved order (level 1) | The logistics manager (`purchase_order.cancel`) cancels with a reason | `200`, `CANCELADA` | `cancelReason`, `cancelledAt`, `cancelledBy`; the round still `APPROVED`; one `audit_event` `purchase_order.cancel` WARNING with `fromStatus` `APROBADA` and the reason; the `OC` series' last value unchanged | api |
| TC-PUR-009-03 | Own draft only | A draft created by A | B (with `purchase_order.create` and `purchase_order.cancel`) and the administrator cancel it; then A | `403 PUR_NOT_DRAFT_CREATOR` twice; then `200`, `CANCELADA` | No round; one `audit_event` `purchase_order.cancel` WARNING with `fromStatus` `BORRADOR` and the reason, none for the refusals | api |
| TC-PUR-009-04 | Permission by status | A draft by A; an approved order; a reader with `purchase_order.read` only | The reader cancels a random id; the reviewer cancels A's draft (no `purchase_order.create`); A (no `purchase_order.cancel`) cancels the approved one | `403` naming `purchase_order.cancel` (no `404`); `403` with `purchase_order.create`; `403` with `purchase_order.cancel` | Nothing changed | api |
| TC-PUR-009-05 | Wrong status | Orders pending review, pending authorisation, rejected, cancelled | Cancel each with `purchase_order.cancel` | `409 PUR_ORDER_STATUS_INVALID` with `params.status` each | | api |
| TC-PUR-009-07 | Not while an invoice waits on it (E7, slice 12c stage 3) | An approved order billed by a waiting invoice | Cancel it with `purchase_order.cancel`; as the owner role, set it `CANCELADA` | `409 PUR_ORDER_HAS_WAITING_INVOICE` with `params.invoice` its number; the guard refuses | The order `APROBADA`; once the invoice is discarded the cancel passes (TC-PAY-015-02) | api |
| TC-PUR-009-08 | Not while a revision is pending (E6, slice 12c stage 4) | An approved order with a pending revision | Cancel it with `purchase_order.cancel`; as the owner, set its status `CANCELADA` | `409 PUR_REVISION_PENDING` with `params.revision`; the guard refuses | The order unchanged | api |
| TC-PUR-009-06 | Reason, version, tenant | An approved level-3 order at version 4 (two steps, R3); an order of tenant B | `{}`; 501 characters; `If-Match: "3"`; no header; B's id as a user of A | `400` with `REQUIRED`, `TOO_LONG`; `412` with `params.current` 4; `428`; `404` | Nothing changed | api |

### UC-PUR-010: List a supplier's orders open for invoicing

**Goal:** The accountant finds the orders of a supplier that an invoice may bill, with what is still pending on each line.

**Description:** For one supplier, returns its orders in `APROBADA` or `FACTURADA_PARCIAL` that still have a pending quantity (BR-PUR-005), oldest first, each with its lines that have a pending quantity: the ordered, invoiced and pending quantities, the unit price and the amount pending. The pending quantity is the line's quantity minus what the live supplier invoices bill (BR-PUR-004), summed when asked, never stored. The record page's "Facturar una OC" (UC-PAY-003 A1) lists them for the supplier chosen and fills the invoice's lines from the one picked. A read: nothing is locked; UC-PAY-003 checks the pending quantity again under the order's lock. Since slice 12c stage 4 an order with a pending revision is not listed until the revision is approved, rejected or withdrawn (BR-PUR-010; tested by TC-PUR-011-02).

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-PUR-008, BR-INV-016):** each open line also answers its `presentation` and `factor`; `quantity`, `invoicedQuantity` and `pendingQuantity` are base units, `unitPrice` is per presentation, and `pendingAmount` is pending × price / (1000 × factor), half up once. The invoice form converts the pending to the invoice line's presentation, or puts it in the base unit when it is not a whole number of them. Tested by TC-PUR-010-05.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | Chooses a supplier on the record page of a supplier invoice; opens "Facturar una OC" |

**Preconditions:** Permission `supplier_invoice.post` (who may bill an order; `purchase_order.read` is not needed).

**Postconditions (Success):** none; a read.

**Revision 12c, the waiting invoice (slice 12c stage 3, list approved by the user 2026-12-07; BR-PUR-004 as revised):** the pending is the line's quantity plus the authorised excess of its posted lines, minus what posted invoices bill and what waiting invoices hold, never below 0; each line also answers `heldQuantity`, and `invoicedQuantity` counts posted invoices only. An order whose lines are all held by waiting invoices is not listed. Tested by TC-PAY-003-40.

**Rules:** BR-PUR-004, BR-PUR-005, BR-APR-005

**Prototype:** "Órdenes de compra disponibles para convertir" of `invoicesView` L7735, `openOrdersForSupplier` L7724, `pendingQty` L7720, `pendingAmount` L7721. Deliberate differences: rows of "Prototype parity" (here and in `UseCase-PAY.md`).

**Counts:** none: the list is bounded (a supplier's open orders, tens at most) and not paged.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses a supplier on the record page and opens "Facturar una OC" |
| 2 | Web | Sends `GET /api/v1/purchase-orders/open-for-invoice?supplierId=…` |
| 3 | System | Validates the parameters; reads under RLS the supplier's orders in `APROBADA` or `FACTURADA_PARCIAL` (`purchase_order_supplier_idx`), their lines, and the quantities their live supplier invoice lines bill (`supplier_invoice_order_idx`); keeps the lines with a pending quantity above 0 and the orders with such a line; computes each line's pending amount (pending quantity × unit price / 1000, rounded half up) and the order's |
| 4 | System | Answers `200` with the orders, oldest order date first |
| 5 | Web | Offers the orders in the combobox "Facturar una OC", one option each: the order's number, then "fecha · sucursal · pendiente Q…" (`invoiceForm.orderOption`; no order total, and no lines until one is picked); picking one fills the invoice's lines with the pending quantities and the order's prices, each with "Línea N de la orden · pendiente X" under it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier_invoice.post` |
| 2 | Web | A user without it never reaches the record page |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `supplierId` missing or not a UUID, or an unknown parameter (`sort`, `page` and `size` included: the order is fixed and the list is not paged): `400 QUERY_PARAM_INVALID` with `params.param` |

#### Alternative Flows

**A1: Nothing open** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A supplier with no open order, an unknown supplier or another tenant's answers `200` with no items |
| 2 | Web | "Facturar una OC" says the supplier has no approved orders pending invoicing; the invoice is direct |

#### API Endpoint

`GET /api/v1/purchase-orders/open-for-invoice`: synchronous. **Not paged** (a bounded list, at most the supplier's open orders). Parameters: `supplierId` (required). Sort: order date ascending, then number ascending, fixed (no `sort` parameter); lines by `lineNo`. Served by `purchase_order_supplier_idx (tenant_id, supplier_id, order_date)` and, for the billed sums, `supplier_invoice_order_idx` with the lines' primary key.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "number": "OC-2026-000001", "orderDate": "2026-11-23", "status": "FACTURADA_PARCIAL",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "total": 690000, "pendingAmount": 420000,
               "lines": [ { "lineNo": 1, "kind": "INVENTARIO",
                            "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "active": true },
                            "description": null, "quantity": 12000, "invoicedQuantity": 6000, "pendingQuantity": 6000,
                            "unitPrice": 45000, "pendingAmount": 270000 },
                          { "lineNo": 2, "kind": "GASTO", "product": null, "description": "Servicio de fumigación de bodega",
                            "quantity": 1000, "invoicedQuantity": 0, "pendingQuantity": 1000, "unitPrice": 150000, "pendingAmount": 150000 } ] } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The screen path is TC-PAY-003-02 (billing part of an order, then the rest).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-010-01 | Open orders and their pending | Orders of supplier S: one `APROBADA`; one `FACTURADA_PARCIAL` billed 6 000 of 12 000 on line 1 by a live invoice and 1 000 more by a voided one; one `FACTURADA`; one pending review; one cancelled; an `APROBADA` order of another supplier | `GET …/open-for-invoice?supplierId=S` | `200` with the `APROBADA` and the `FACTURADA_PARCIAL` orders only | The partial order's line 1 has `invoicedQuantity` 6 000 and `pendingQuantity` 6 000 (the voided invoice does not count) and `pendingAmount` 270000; a fully billed line is left out; the order's `pendingAmount` sums its lines' | api |
| TC-PUR-010-02 | Fixed order and no sort | Two open orders of S on two dates, two on one date | none; `sort=number`; `page=2` | Oldest date first, then number ascending; `400 QUERY_PARAM_INVALID` with `params.param` `sort`, then `page` | | api |
| TC-PUR-010-03 | Invalid parameters | none | No `supplierId`; `supplierId=abc`; `foo=1` | `400 QUERY_PARAM_INVALID` each | `params.param` names the parameter | api |
| TC-PUR-010-04 | Tenant isolation and no permission | An open order of a supplier of tenant A; the purchasing reviewer (no `supplier_invoice.post`) | `GET` as the accountant of B with A's supplier; as the reviewer | `200` with no items; `403 AUTH_FORBIDDEN` with `params.permission` `supplier_invoice.post` | A's order does not show | api |
| TC-PUR-010-05 | Pending in base units, priced per presentation (slice 12c stage 2) | An approved order with 2 `CAJA` of 24 at Q240.00, 30 units invoiced | `GET …/open-for-invoice` | The line: `presentation` `CAJA`, `factor` 24, `quantity` 48000, `invoicedQuantity` 30000, `pendingQuantity` 18000, `pendingAmount` 18000 (18 units at Q10.00) | | api |

---

### UC-PUR-011: Propose a revision of an approved order

**Goal:** After the difference of one of its invoices is rejected, the purchasing assistant corrects the order through a revision that is approved again.

**Description:** Writes a revision of an `APROBADA`, `FACTURADA_PARCIAL` or `FACTURADA` order (BR-PUR-010), naming the invoice of the order whose difference was rejected (`DIFERENCIA_RECHAZADA`, UC-PAY-013), with a reason (1 to 500 characters). The body lists only the lines it touches: an existing line by its `lineNo` with its new `quantity` (thousandths of the line's own presentation) and `unitPrice` (cents per presentation), or a new line as in UC-PUR-003 (no `lineNo`; an `INVENTARIO` line copies its item's presentation unless `inBaseUnit`, BR-PUR-008). The lines not listed are kept. A revision never removes a line nor changes what a line buys, and a line whose quantity changes is not set below what its posted invoices bill on it (a line left alone may stay below, billed above by an authorised excess, BR-PUR-004). The revision stores every line of the order as proposed, numbered as the order's, each existing line with its base quantity and price at the proposal, its total and its approval level, and the quote reference (absent from the body: the order's; above Q5,000.00 one is required, BR-PUR-003). It is numbered after the order's last revision and submitted at once in its own `PURCHASE_ORDER_REVISION` round (ADR-0017, amendment 5), whose steps come from the revised total (R3). The proposer is the round's submitter, barred from every later step (BR-APR-002). One revision per order is pending at a time; while it is, the order takes no new invoice nor a comparison (UC-PAY-003 E20, UC-PAY-014 E4), is not listed open for invoicing (UC-PUR-010) and is not cancelled (UC-PUR-009 E6). The order itself does not change until the revision is approved (UC-PUR-012, UC-PUR-013).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant (any holder of `purchase_order.create`, decision 3 of the 12c list) |
| Trigger | "Proponer revisión" on the order's page, from the invoice whose difference was rejected |

**Preconditions:** Permission `purchase_order.create`; the order `APROBADA`, `FACTURADA_PARCIAL` or `FACTURADA` with no pending revision; an invoice of the order `DIFERENCIA_RECHAZADA`.

**Postconditions (Success):** A `purchase_order_revision` `PENDIENTE_REVISION` with its lines and its open round, submitted by the caller; the order unchanged (its `version` too); an `audit_event` `purchase_order.revision.propose` on the order with the revision's number, the invoice, the reason, the total before and after, the level and the step count.

**Rules:** BR-PUR-010, BR-PUR-001, BR-PUR-003, BR-PUR-004, BR-PUR-006, BR-PUR-008, BR-APR-002

**Prototype:** none: V136 refuses a different invoice instead ("revise y autorice la orden antes de facturar", L13572) and has no revision; c-62 b.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the order's page, "Proponer revisión": the lines with their quantity and price, editable, and "Agregar línea"; the invoice whose difference was rejected; "Motivo"; "Referencia de cotización"; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions` with the body and `If-Match` (the order's version) |
| 3 | System | Validates the body; locks the order (`FOR NO KEY UPDATE`); checks the version, the status, that no revision is pending, and that the invoice is the order's and `DIFERENCIA_RECHAZADA` (read unlocked: an invoice's own writers lock it, then the order, so they wait for this transaction) |
| 4 | System | Builds the lines: the order's lines with the body's changes (their presentation and factor kept), then the new lines numbered after them, their products read shared and checked active, `PRODUCTO` and for purchase; checks each line's base quantity and amount, and each changed quantity against what posted invoices bill on the line (BR-PUR-004's posted quantity, under the order's lock); the total; the quote reference above Q5,000.00 |
| 5 | System | In one transaction: inserts the revision (number = the order's last + 1) and its lines; opens its round (`Approvals.submit`; purchasing's trigger sets the step count from the revision's level and refuses a revision not pending or already with a round); names the round on the revision; inserts the `audit_event` |
| 6 | System | Answers `201` with the order (its `revisions`, the new one first, and `pendingRevision`), `Location` `/api/v1/purchase-orders/{id}/revisions/{number}` and the order's `ETag` |
| 7 | Web | Shows "Se propuso la revisión {n}; espera su aprobación." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `purchase_order.create`: `403` |

**E2: Invalid body** (at Steps 3 and 4) `VALIDATION_FAILED` (BR-PUR-006, BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `invoiceId` or `reason` missing (`REQUIRED`); `reason` over 500 or `quoteReference` over 60 characters (`TOO_LONG`); `lines` empty or the order's lines plus the new ones over 50 (`OUT_OF_RANGE` on `lines`); a `lineNo` that is not the order's (`REFERENCE_NOT_FOUND`) or listed twice (`NOT_ALLOWED_VALUE`); an existing line with `kind`, `productId`, `description` or `inBaseUnit` (`NOT_ALLOWED_VALUE`: what a line buys never changes); a new line as UC-PUR-003 E2 and E3; a line whose base quantity or amount is out of bounds (`OUT_OF_RANGE` on the line); any other field `UNKNOWN_FIELD`. Every fault in one answer |

**E3: Wrong order status** (at Step 3) `PUR_ORDER_STATUS_INVALID` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The order is not `APROBADA`, `FACTURADA_PARCIAL` or `FACTURADA`: `409` with `params.status` |

**E4: A revision is pending** (at Step 3) `PUR_REVISION_PENDING` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.revision` (its number); the partial unique index refuses a second one too |

**E5: No rejected difference** (at Step 3) `PUR_REVISION_NOT_ALLOWED` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `invoiceId` is not an invoice of this order in `DIFERENCIA_RECHAZADA` (another order's, posted, waiting, discarded, unknown): `422` |

**E6: An item not for purchase** (at Step 4) `INV_PRODUCT_NOT_FOR_PURCHASE` (BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A new line's item is not for purchase: `422` as UC-PUR-003 E6 |

**E7: Below what is billed** (at Step 4) `PUR_REVISION_BELOW_BILLED` (BR-PUR-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line whose quantity changes is set below what its posted invoices bill: `422` with `params.line` and `params.posted` (base thousandths) |

**E8: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` (another company's order too) |

**E9: Quote reference** (at Step 4) `PUR_QUOTE_REFERENCE_REQUIRED` (BR-PUR-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A revised total above Q5,000.00 with no quote reference: `422` with `params.threshold` and `params.total` |

#### Alternative Flows

**A1: Only a quote reference or a price.** A revision may change prices alone, quantities alone, add lines alone, or keep every line (a new quote reference); it is approved the same way.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions`: synchronous. **`If-Match` required** (the order's version). `Idempotency-Key` not used: the version and the one pending revision guard a repeat. Body `{ "invoiceId", "reason", "quoteReference"?, "lines": [{ "lineNo", "quantity", "unitPrice" } | { "kind", "productId"?, "description"?, "quantity", "unitPrice", "inBaseUnit"? }] }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "4"`

```json
{
  "invoiceId": "0193a7c2-5e1f-7d40-9a51-3c2b7e8d9f10",
  "reason": "El proveedor subió el precio de la caja; se acepta el nuevo precio.",
  "lines": [{ "lineNo": 1, "quantity": 10000, "unitPrice": 13500 }]
}
```

**Sample Response** `201`, `Location: /api/v1/purchase-orders/{id}/revisions/1`, `ETag: "4"`: the order, unchanged, with `pendingRevision` 1 and `revisions[0]` `PENDIENTE_REVISION`, its lines with `baseQuantityBefore` and `unitPriceBefore`, its `round` open with `stepCount`, and its own `version` 2.

**Error codes:** `VALIDATION_FAILED` (400), `PUR_ORDER_STATUS_INVALID` (409), `PUR_REVISION_PENDING` (409), `PUR_REVISION_NOT_ALLOWED` (422), `PUR_REVISION_BELOW_BILLED` (422), `PUR_QUOTE_REFERENCE_REQUIRED` (422), `INV_PRODUCT_NOT_FOR_PURCHASE` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-011-01 | Propose on screen | An approved order, an invoice of it whose difference the spec rejects | "Proponer revisión", a new price, a reason, confirm | The notice; "Revisiones" shows revision 1 "Pendiente de revisión" | The order's lines unchanged | e2e |
| TC-PUR-011-02 | Proposed | An approved level-1 order, an invoice of it rejected | A changes line 1's price and adds a GASTO line | `201`, `Location`; the revision `PENDIENTE_REVISION`, one step | Its lines: line 1 changed with its before-values, line 2 new with none; the order's `version` and lines unchanged; the round's `SUBMIT` by A; one `audit_event` | api |
| TC-PUR-011-03 | Level by the revised total | The same, the revised total above Q25,000.00 with a quote reference | propose | The round has two steps; `approvalLevel` 3 | — | api |
| TC-PUR-011-04 | Refusals | An order with no rejected invoice; a draft; an order with a pending revision | propose with an invoice of another order; on the draft; a second revision | `422 PUR_REVISION_NOT_ALLOWED`; `409 PUR_ORDER_STATUS_INVALID`; `409 PUR_REVISION_PENDING` with `params.revision` | Nothing written | api |
| TC-PUR-011-05 | Below billed | Line 1 of 10 units with 6 posted | set line 1 to 5; set line 2 (nothing posted) to 1 and keep line 1 | `422 PUR_REVISION_BELOW_BILLED` with `line` 1 and `posted` 6000; `201` | — | api |
| TC-PUR-011-06 | Body | — | an unknown `lineNo`, a `lineNo` twice, a `kind` on an existing line, an empty list, a total above Q5,000.00 with no quote reference | `400` with each field error; `422 PUR_QUOTE_REFERENCE_REQUIRED` | — | api |
| TC-PUR-011-07 | Version, tenant, permission | — | stale `If-Match`; none; another company's order; a reader | `412`, `428`, `404`, `403` | — | api |
| TC-PUR-011-08 | The database's guards | As the owner role | a revision on a draft order; a second pending one; a revision dropping a line; a revision line changing a line's item; a round opened twice; a pending revision with no round at commit; a `WITHDRAW` step by another user than the proposer; a `WITHDRAW` on a purchase order's round; the revision's round approved with the revision left pending; the revision `RETIRADA` with its round open; the kind of a product only a pending revision's new line names | Each refused by its guard or check | — | api |

### UC-PUR-012: Review a revision

**Goal:** The purchasing reviewer approves a small revision, or validates a large one for its authorisation.

**Description:** The review of a `PENDIENTE_REVISION` revision with the order's own step table (R3, "Who takes the next step", by the revision's round's step count and the revised level): a one-step round of a level-1 revision is approved by the review, which applies it to the order (as UC-PUR-013); a two-step round (level 3) is validated, and the revision waits for its authorisation (`PENDIENTE_AUTORIZACION`); a one-step round of a level-2 revision is the authorisation's (E5). The proposer cannot review (BR-APR-002).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer |
| Trigger | "Revisar" on the revision, on the order's page |

**Preconditions:** Permission `purchase_order.review`; the revision `PENDIENTE_REVISION`.

**Postconditions (Success):** Level 1: the revision `APROBADA`, its round `APPROVED`, the order applied (UC-PUR-013, step 4). Level 3: `PENDIENTE_AUTORIZACION`, the round's `VALIDATE` step. The revision's `version` one higher; an `audit_event` `purchase_order.revision.review`.

**Rules:** BR-PUR-010, BR-PUR-001, BR-APR-002

**Prototype:** none (c-62 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Revisar" on the pending revision; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions/{number}/review` with `If-Match` (the revision's `version`) |
| 3 | System | Locks the revision; checks the version, the status and the step awaited |
| 4 | System | One step: locks the order, checks again each changed line against what posted invoices bill (E6), approves the round and applies the revision (UC-PUR-013 step 4). Two steps: validates the round and sets `PENDIENTE_AUTORIZACION`. Inserts the `audit_event` |
| 5 | System | Answers `200` with the order and its `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: without `purchase_order.review`, `403`.

**E2: Wrong status** `PUR_REVISION_STATUS_INVALID` (BR-PUR-010): not `PENDIENTE_REVISION`, `409` with `params.status`.

**E3: Segregation of duties** `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): the proposer, `422` with `params.step` and `params.role` `SUBMITTER`.

**E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`, `428`, `404` (an unknown number or another company's order).

**E5: The authorisation's step** `AUTH_FORBIDDEN` (BR-PUR-001): a one-step level-2 revision, `403` naming `purchase_order.approve`.

**E6: Below what is billed** `PUR_REVISION_BELOW_BILLED` (BR-PUR-010): an invoice posted since the proposal bills a changed line above its revised quantity, `422` with `params.line` and `params.posted`; nothing changes (the revision stays pending; it is rejected or withdrawn and proposed again). Since the user decision of 2026-12-07 (a) nothing of the order posts while its revision is pending (UC-PAY-003 E20, UC-PAY-012 E9, UC-PAY-014 E4), so the API no longer reaches this flow: the check stays, under the order's lock, as a second line beside the order lines' guard (TC-PUR-013-05).

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions/{number}/review`: synchronous, no body. **`If-Match` required** (the revision's version). Answers the order.

**Error codes:** `PUR_REVISION_STATUS_INVALID` (409), `PUR_REVISION_BELOW_BILLED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-012-01 | Level 1 approved by the review | A level-1 revision proposed by A | B reviews | `200`; revision `APROBADA`; the order's lines, total and `revisionNo` its | The round `APPROVED` by B | api |
| TC-PUR-012-02 | Level 3 validated | A level-3 revision proposed by A | B reviews | `PENDIENTE_AUTORIZACION`; the order unchanged | — | api |
| TC-PUR-012-03 | Refusals | A level-2 revision; the proposer; a stale version | B reviews it; A reviews; stale | `403` naming `purchase_order.approve`; `422 APR_SEGREGATION_OF_DUTIES`; `412` | — | api |

### UC-PUR-013: Authorise a revision

**Goal:** The authoriser of the revised level approves the revision, which corrects the order in place.

**Description:** Approves a revision's round (a validated two-step round at `PENDIENTE_AUTORIZACION`, or the single step of a one-step round at `PENDIENTE_REVISION`, R3) and applies it in the same transaction: the order takes the revision's lines (an existing line's quantity and price updated, the new lines inserted), its total, line count and quote reference, `revisionNo` the revision's number, and its status again from what its posted invoices bill (BR-PUR-004: `APROBADA` with nothing posted, `FACTURADA` when every line's posted quantity reaches its quantity, else `FACTURADA_PARCIAL`; a raised quantity may reopen a `FACTURADA` order). Level 3 needs `purchase_order.approve_unlimited` too. The proposer and, for two steps, the validator do not authorise (BR-APR-002). The invoice that prompted it stays `DIFERENCIA_RECHAZADA` until it is compared again (UC-PAY-014, decision 5 of the 12c list); another invoice of the order still waiting whose differences the revision changed is compared again the same way (UC-PAY-014 A2, user decision 2026-12-07 (b)).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager (management at level 3) |
| Trigger | "Autorizar" on the revision |

**Preconditions:** Permission `purchase_order.approve` (and `purchase_order.approve_unlimited` at level 3); the revision awaiting its authorisation.

**Postconditions (Success):** The revision `APROBADA`, its round `APPROVED`; the order's content the revision's, `revisionNo` its number, `version` one higher; an `audit_event` `purchase_order.revision.approve` with the total and the order's new status.

**Rules:** BR-PUR-010, BR-PUR-001, BR-PUR-004, BR-APR-002

**Prototype:** none (c-62 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Autorizar" on the revision; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions/{number}/approve` with `If-Match` (the revision's version) |
| 3 | System | Locks the revision; checks the version, the status and the step, and `purchase_order.approve_unlimited` at level 3; locks the order; checks each changed line against what posted invoices bill (E6) |
| 4 | System | In one transaction: approves the round (`Approvals.approve`); sets the revision `APROBADA`; updates the order's header (revision number, total, line count, quote reference, status) and then its lines; inserts the `audit_event`. The database checks at commit that the order is the revision's content and its status agrees with its posted invoices |
| 5 | System | Answers `200` with the order and its new `ETag` |
| 6 | Web | Shows "Se autorizó la revisión {n}; la orden quedó corregida." |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: without `purchase_order.approve`, `403`.

**E2: Wrong status** `PUR_REVISION_STATUS_INVALID` (BR-PUR-010): neither awaiting its authorisation (a two-step round not yet validated included), `409` with `params.status`.

**E3: Level 3** `AUTH_FORBIDDEN` (BR-PUR-001): without `purchase_order.approve_unlimited`, `403` naming it.

**E4: Segregation of duties** `APR_SEGREGATION_OF_DUTIES` (BR-APR-002): the proposer or the validator, `422`.

**E5: Stale or missing version, not found** [api] `412`, `428`, `404`.

**E6: Below what is billed** `PUR_REVISION_BELOW_BILLED`: as UC-PUR-012 E6.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions/{number}/approve`: synchronous, no body. **`If-Match` required** (the revision's version). Answers the order.

**Error codes:** `PUR_REVISION_STATUS_INVALID` (409), `PUR_REVISION_BELOW_BILLED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-013-01 | Authorise on screen | A revision the spec proposes | The manager "Autorizar" | The notice; the order's lines show the revised price | — | e2e |
| TC-PUR-013-02 | Applied | A level-2 revision (one step) of a `FACTURADA` order that raises line 1 and adds a line | C authorises | `200`; the order `FACTURADA_PARCIAL`, its total and lines the revision's, `revisionNo` 1 | The invoice still `DIFERENCIA_RECHAZADA`; UC-PUR-010 lists the order again | api |
| TC-PUR-013-03 | Level 3 | Validated by B | C without `approve_unlimited`; B; D | `403`; `422`; `200` | — | api |
| TC-PUR-013-04 | Nothing posts while it is pending (rewritten for the user decision 2026-12-07 (a); it read "an invoice of 4 posts after the proposal, the authorisation answers `PUR_REVISION_BELOW_BILLED`") | A revision lowering line 1 to 3; an invoice of 4 on line 1 waits | Authorise the invoice; withdraw the revision; authorise the invoice | `409 PAY_ORDER_UNDER_REVISION`; `200`; `200` | The revision stayed pending until withdrawn (with TC-PAY-012-07) | api |
| TC-PUR-013-05 | The order's guards | As the owner role | change an approved order's total without a revision; step `revision_no` to a pending revision; update a line's quantity to its applied revision's but its item; delete a line | Each refused | — | api |

### UC-PUR-014: Reject a revision

**Goal:** A reviewer or the authoriser turns a revision down with the reason; the order stays as it was.

**Description:** Moves a pending revision to `RECHAZADA` with a reason (1 to 500 characters), closing its round `REJECTED`, with the permission of the step it replaces exactly as UC-PUR-008 (R3; a level-1 revision's single step takes either code; at authorisation the validator does not reject, BR-PUR-002). The order is not touched; the rejected invoice still waits, so another revision may be proposed or the invoice discarded (UC-PAY-015).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer or logistics manager |
| Trigger | "Rechazar" on the revision, writes the reason |

**Preconditions:** The permission of the step; the revision pending.

**Postconditions (Success):** The revision `RECHAZADA`, its round `REJECTED` with the reason; an `audit_event` `purchase_order.revision.reject` (WARNING).

**Rules:** BR-PUR-010, BR-PUR-001, BR-PUR-002, BR-APR-002

**Prototype:** none (c-62 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar" on the revision; "Motivo del rechazo"; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions/{number}/reject` with `{ "reason" }` and `If-Match` (the revision's version) |
| 3 | System | As UC-PUR-008 step 3 on the revision |
| 4 | System | Rejects the round (`Approvals.reject`), sets `RECHAZADA`, inserts the `audit_event`; answers `200` with the order |

#### Error Flows

**E1: No permission for the step** `AUTH_FORBIDDEN`: as UC-PUR-008 E1.

**E2: Wrong status** `PUR_REVISION_STATUS_INVALID`: not pending, `409`.

**E3: Segregation of duties** `APR_SEGREGATION_OF_DUTIES`: the proposer, or the validator at authorisation, `422`.

**E4: No reason; stale or missing version; not found** `VALIDATION_FAILED`, `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions/{number}/reject`: synchronous. **`If-Match` required** (the revision's version). Body `{ "reason": "…" }`. Access: any session, the permission checked by the step (E1).

**Error codes:** `VALIDATION_FAILED` (400), `PUR_REVISION_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-014-01 | Rejected | A pending level-1 revision | B rejects with a reason | `200`; `RECHAZADA`; the order unchanged | A second revision may be proposed | api |
| TC-PUR-014-02 | Refusals | A level-3 revision validated by B | B rejects; a reader rejects; a stale version | `422` `VALIDATOR`; `403`; `412` | — | api |

### UC-PUR-015: Withdraw one's own revision

**Goal:** The proposer takes back a revision no longer wanted.

**Description:** The proposer (with `purchase_order.create`) withdraws a pending revision: it becomes `RETIRADA` and its round `WITHDRAWN` by the engine's `WITHDRAW` step (ADR-0017, amendment 5, as extended 2026-12-07). Nobody else withdraws it (the database checks the step's actor is the revision's creator); others reject it (UC-PUR-014). The order is not touched.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant who proposed it |
| Trigger | "Retirar" on the revision |

**Preconditions:** Permission `purchase_order.create`; the caller proposed the revision; it is pending.

**Postconditions (Success):** The revision `RETIRADA`, its round `WITHDRAWN` with the `WITHDRAW` step; an `audit_event` `purchase_order.revision.withdraw` (WARNING).

**Rules:** BR-PUR-010

**Prototype:** none (c-62 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Retirar" on the revision; confirms |
| 2 | Web | Sends `POST /api/v1/purchase-orders/{id}/revisions/{number}/withdraw` with `If-Match` (the revision's version) |
| 3 | System | Locks the revision; checks the version, the status and the proposer; withdraws the round (`Approvals.withdraw`); sets `RETIRADA`; inserts the `audit_event`; answers `200` with the order |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: without `purchase_order.create`, `403`.

**E2: Wrong status** `PUR_REVISION_STATUS_INVALID`: not pending, `409`.

**E3: Not the proposer** `PUR_NOT_DRAFT_CREATOR` (BR-PUR-010): `403`; its code is the order's "only its creator" refusal, reused.

**E4: Stale or missing version, not found** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/purchase-orders/{id}/revisions/{number}/withdraw`: synchronous, no body. **`If-Match` required** (the revision's version).

**Error codes:** `PUR_REVISION_STATUS_INVALID` (409), `PUR_NOT_DRAFT_CREATOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-015-01 | Withdrawn | A pending revision proposed by A | A withdraws | `200`; `RETIRADA`; its round `WITHDRAWN` with the steps `SUBMIT`, `WITHDRAW` | The order unchanged; a new revision may be proposed | api |
| TC-PUR-015-02 | Refusals | The same; an approved revision | B (with `purchase_order.create`) withdraws; A withdraws the approved one | `403 PUR_NOT_DRAFT_CREATOR`; `409 PUR_REVISION_STATUS_INVALID` | — | api |

### UC-PUR-020: List import files

**Goal:** See the company's import files and where each stands.

**Description:** A paged list of the import files (`IMP-YYYY-NNNNNN`) with their supplier from abroad, branch, shipment reference, rate (null until the DUCA), status, total in US dollars and how many live documents they hold. Filters: `supplierId`, `status` (several), `branchId`, `from` and `to` (the file's date) and `q` (the number, the shipment reference or the supplier's name). Default sort: file date descending, then number descending. Sortable: `fileDate`, `number`, `status`, `totalUsd`.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager, accountant, auditor |
| Trigger | "Importaciones" in the rail's Compras group |

**Preconditions:** Permission `import_file.read`.

**Postconditions (Success):** None; nothing is written.

**Rules:** BR-PUR-015

**Prototype:** V231's import module ("Expedientes de importación"), a listing with its status chips.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Importaciones", optionally filters |
| 2 | Web | Sends `GET /api/v1/import-files` with the filters and the page |
| 3 | System | Reads the page under the company's RLS, `size + 1` rows, and answers the items with `hasNext` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`, `403`.

**E2: Invalid sort, page size or filter value** `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`, `QUERY_PARAM_INVALID`, `400`.

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/import-files`: synchronous. Items: `id`, `number`, `supplierId`, `supplierCode`, `supplierName`, `branchId`, `branchCode`, `fileDate`, `eta`, `shipmentRef`, `rate` (decimal string or null), `status`, `totalUsd`, `lineCount`, `documentCount`, `version`.

**Error codes:** `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-020-01 | The list and its default order | Two files | The reader lists | Newest file date first, then newest number | `hasNext` false; an invalid sort is `400 SORT_FIELD_INVALID` | api |

### UC-PUR-021: See an import file

**Goal:** Read a file with its lines, its costs by rubro, its DUCA, its advances and its documents.

**Description:** The file's page: header, the lines (product, quantity, amount in US dollars; the quetzal base, the allocation and the landed total stay null until slice 16d's close), one row per rubro (the merchandise and the seven costs) with how many live documents bill it and their amounts in dollars and in quetzales (each converted once, at the document's recording, a-49 a), whether a cost rubro was ticked reviewed with no document, the live DUCA and every DUCA ever recorded, the attached advances and the file's live documents. The control panel, the allocation preview and the technical cost sheet arrive with UC-PUR-027 (slice 16d).

| Field | Value |
|---|---|
| Primary Actor | Anyone with `import_file.read` |
| Trigger | A row of the list; a link from a supplier invoice of the file |

**Preconditions:** Permission `import_file.read`.

**Postconditions (Success):** None.

**Rules:** BR-PUR-015, BR-PUR-016, BR-PUR-017, BR-PUR-021

**Prototype:** V231's import file page.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/import-files/{id}` |
| 2 | System | Reads the file, its lines, its DUCAs, its advances and its invoices; answers `200` with `ETag` |

#### Error Flows

**E1: Not found** `RESOURCE_NOT_FOUND`, `404` (another company's id as well).

**E2: No permission** `AUTH_FORBIDDEN`, `403`.

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/import-files/{id}`: synchronous. The answer is the file with `lines`, `rubros`, `duca`, `ducas`, `advances`, `documents` and `ETag`.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-021-01 | The page of a file | A file with a DUCA and a cost invoice | The reader opens it | `200` with its lines, the eight rubros, the DUCA, the documents | The rate is the DUCA's; another company's id is `404` | api |
| TC-PUR-021-03 | The database's guards | A file with a DUCA | The owner role breaks each clause | Every statement is refused with its own message | The file's rate agrees with its live DUCA, the guard's columns, the lines frozen, a cited rate never voided, a DUCA's figures and void | database |

### UC-PUR-022: Open an import file

**Goal:** Open the file of one shipment from a supplier abroad, naming the products it brings.

**Description:** The buyer names the supplier from abroad (`EXTERIOR`, `ACTIVO`), the branch that receives the goods, the file's date, the expected arrival date, the shipment reference (bill of lading, container) and from 1 to 500 lines (a product once, the quantity in thousandths of its unit, the amount in US dollar cents). The file takes `IMP-YYYY-NNNNNN` of the file's date's year and starts `ABIERTO` with no rate: the DUCA fixes it (a-48 c).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Nuevo expediente" |

**Preconditions:** Permission `import_file.create`; the supplier is from abroad and active; the branch is active; each product may be bought now (BR-INV-017).

**Postconditions (Success):** An `import_file` with its lines; the `IMP` counter taken; an `audit_event` `import_file.create`.

**Rules:** BR-PUR-015, BR-NUM-002, BR-INV-017

**Prototype:** V231's "Nuevo expediente".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form and saves |
| 2 | Web | Sends `POST /api/v1/import-files` with `Idempotency-Key` |
| 3 | System | Reads the body (an unknown field is refused); locks the supplier, branch and products `FOR SHARE`; takes the `IMP` number; inserts the file and its lines; audits; answers `201` with `Location` and `ETag` |

#### Error Flows

**E1: Invalid field** `VALIDATION_FAILED`, `400`, with `fieldErrors` (`REQUIRED`, `OUT_OF_RANGE`, `NOT_UNIQUE` for a product twice, `REFERENCE_NOT_ALLOWED` for a local supplier, `UNKNOWN_FIELD`).

**E2: A product that may not be bought, a reference inactive** `INV_PRODUCT_NOT_FOR_PURCHASE`, `REFERENCE_INACTIVE`, `422`.

**E3: No permission** `AUTH_FORBIDDEN`, `403`.

#### Alternative Flows

**A1: The same key again** The stored answer; `IDEMPOTENCY_KEY_REUSED` for another body.

#### API Endpoint

`POST /api/v1/import-files`: synchronous, **`Idempotency-Key` required**. Body: `supplierId`, `branchId`, `fileDate`, `eta`, `shipmentRef`, `lines[]` (`productId`, `quantity`, `amountUsd`).

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_PURCHASE` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-022-01 | A file opens | A supplier from abroad | The buyer creates it | `201` | `IMP-` number of the year, `ABIERTO`, `USD`, no rate, total, one line, counter `IMP` at 1 | api |
| TC-PUR-022-02 | Refusals | A local supplier; a product twice; an unknown field; a reader | Each creates | `400`, `400`, `400 UNKNOWN_FIELD`, `403` | — | api |

### UC-PUR-023: Change an import file

**Goal:** Correct a file's arrival date, shipment and lines while it is open, and tick a cost rubro reviewed.

**Description:** A holder of `import_file.create` changes the expected arrival, the shipment reference and the rubros ticked "reviewed with no document" (the close's control, slice 16d) of an `ABIERTO` file, merge-patch style. The lines are replaced whole, and only while the file has no DUCA, no live invoice and no attached advance. Cancelling an empty file is UC-PUR-030.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Guardar" on the file |

**Preconditions:** Permission `import_file.create`; the file is `ABIERTO`.

**Postconditions (Success):** The file changed, version up by one; an `audit_event` `import_file.update`.

**Rules:** BR-PUR-015

**Prototype:** none (the prototype edits the file freely).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PATCH /api/v1/import-files/{id}` with `If-Match` |
| 2 | System | Locks the file `FOR NO KEY UPDATE`; checks the version and the status; applies the change by a conditional update; audits; answers `200` with the file |

#### Error Flows

**E1: Wrong status** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: The file already holds a DUCA, a live invoice or an advance** `PUR_IMPORT_NOT_EMPTY`, `409`: the lines are replaced.

**E3: Stale or missing version; not found** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

**E4: Invalid field** `VALIDATION_FAILED`, `400`.

#### Alternative Flows

none.

#### API Endpoint

`PATCH /api/v1/import-files/{id}`: synchronous, **`If-Match` required**. Body: `eta`, `shipmentRef`, `rubrosReviewed`, `lines`, each optional.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `PUR_IMPORT_NOT_EMPTY` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-023-01 | A change, then a refusal | An open file | A `PATCH` of the dates, a rubro ticked and the lines; the lines again once a DUCA holds the file | `200`; `409 PUR_IMPORT_NOT_EMPTY`; `400` for the merchandise ticked; `412` for a stale version | The shipment, the total and the rubro's `reviewed` changed | api |

### UC-PUR-024: Record the DUCA

**Goal:** Record the customs declaration of the shipment, which fixes the file's rate and owes DAI and IVA to SAT.

**Description:** The accountant records the DUCA's number, its date, the DAI and the IVA in quetzal cents (together above zero). The rate is the stored rate of US dollars of the DUCA's date, or the latest of the 7 days before it (BR-INT-003; a-48 c). The DUCA posts one entry `CO` (document `IMPORT_DUCA`, dated as every document, BR-JRN-018): the DAI debited to the role `ADVANCES`'s account (the import cost account, a-52 a), the IVA to `VAT_CREDIT` (a-53 a) and the sum credited to the role `DUCA_PAYABLE`'s account (the payable to SAT), each line with the file's branch. A file has one live DUCA, and a number belongs to one live DUCA of the company. Paying the DUCA through a SAT payment of kind `DUCA` is not built (backlog).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar DUCA" on the file |

**Preconditions:** Permission `supplier_invoice.post`; the file is `ABIERTO` with no live DUCA; a stored rate is within reach; the three role accounts are set.

**Postconditions (Success):** An `import_duca` `CONTABILIZADA` with its entry; the file's `rate` and `rate_id` set; an `audit_event` `import_duca.record`.

**Rules:** BR-PUR-017, BR-INT-003, BR-JRN-018

**Prototype:** V231's DUCA card.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/ducas` with `Idempotency-Key` |
| 2 | System | Locks the file; checks its status and that it has no live DUCA; reads the rate `FOR SHARE`; reads the three role accounts `FOR SHARE`; posts the entry through `Postings`; inserts the DUCA; sets the file's rate; audits; answers `201` with the DUCA |

#### Error Flows

**E1: Invalid field** `VALIDATION_FAILED`, `400` (DAI and IVA both zero is `OUT_OF_RANGE` on `iva`).

**E2: The file is not `ABIERTO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E3: A live DUCA, or the number is in use** `PUR_DUCA_EXISTS`, `409`.

**E4: No stored rate** `PUR_IMPORT_RATE_MISSING`, `422`.

**E5: A role account missing** `PAY_SYSTEM_ACCOUNT_MISSING`, `422`.

**E6: No permission** `AUTH_FORBIDDEN`, `403`.

#### Alternative Flows

**A1: The DUCA's month is closed** The entry is dated today and the document keeps its date (BR-JRN-018).

#### API Endpoint

`POST /api/v1/import-files/{id}/ducas`: synchronous, **`Idempotency-Key` required**. Body: `ducaNumber`, `ducaDate`, `dai`, `iva`.

**Error codes:** `VALIDATION_FAILED` (400), `PUR_IMPORT_STATUS_INVALID` (409), `PUR_DUCA_EXISTS` (409), `PUR_IMPORT_RATE_MISSING` (422), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-024-01 | Recorded | A file, a stored rate of today | Record the DUCA | `201`; the file's `rate` is the stored one | DAI and IVA debited, the payable credited for their sum; balances agree; a second DUCA is `409 PUR_DUCA_EXISTS` | api |
| TC-PUR-024-03 | The database proves the rate and the entry | A file with an invoice | The owner inserts a DUCA with another rate; with another document's entry | Each refused with its own clause | `import_duca_agrees` | database |
| TC-PUR-024-02 | Refusals | A file with no stored rate; a cancelled file | Record a DUCA | `422 PUR_IMPORT_RATE_MISSING`; `409 PUR_IMPORT_STATUS_INVALID` | — | api |

### UC-PUR-025: Void a DUCA

**Goal:** Take back a DUCA recorded in error, by another person.

**Description:** A holder of `supplier_invoice.void` other than whoever recorded the DUCA voids it with a reason (BR-APR-007). The DUCA's entry is reversed through `Postings` (BR-JRN-019) and the file's rate is cleared, so a new DUCA may follow. Refused while a live invoice of the file bills merchandise at the rate the DUCA fixed. Refused too while a payment to SAT of kind `DUCA` (UC-PAY-020 A2) is pending or posted (E9, since slice 16f).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular DUCA" |

**Preconditions:** Permission `supplier_invoice.void`; the DUCA is `CONTABILIZADA` and its file `ABIERTO`; the caller did not record it.

**Postconditions (Success):** The DUCA `ANULADA` with its reason, time and actor; its entry reversed; the file's rate null; an `audit_event` `import_duca.void` (WARNING).

**Rules:** BR-PUR-017, BR-APR-007

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-ducas/{id}/void` with `If-Match` and the reason |
| 2 | System | Locks the file, then the DUCA; checks the version, the author, the status and the invoices; reverses the entry; marks the DUCA; clears the file's rate; audits; answers `200` |

#### Error Flows

**E1: The recorder voids it** `JRN_VOID_BY_AUTHOR`, `422`.

**E2: Not `CONTABILIZADA`, or the file not `ABIERTO`** `PUR_DUCA_STATUS_INVALID`, `PUR_IMPORT_STATUS_INVALID`, `409`.

**E3: A live invoice bills merchandise at its rate** `PUR_DUCA_IN_USE`, `409`.

**E9: A payment to SAT holds the DUCA** `PUR_DUCA_PAID`, `409`, `params.duca` and `params.payment` (BR-PUR-017; since slice 16f). Checked after the version and before the reversal; the database's `import_duca_guard` refuses the same.

**E4: Stale or missing version; not found; invalid reason** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-ducas/{id}/void`: synchronous, **`If-Match` required** (the DUCA's version). Body: `reason`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `PUR_DUCA_STATUS_INVALID` (409), `PUR_IMPORT_STATUS_INVALID` (409), `PUR_DUCA_IN_USE` (409), `PUR_DUCA_PAID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-025-01 | Voided by another person | A DUCA | One without the void's code, the recorder holding both codes, then another | `403`; `422 JRN_VOID_BY_AUTHOR`; `200` | Rate cleared, entry reversed, a new DUCA accepted | api |
| TC-PUR-025-02 | A cited rate is not voided | A live DUCA | Void its rate (UC-INT-018) | `409 INT_RATE_IN_USE` | — | api |
| TC-PUR-025-03 | The database refuses a void by its recorder or with merchandise billed | A DUCA; a merchandise invoice | The owner voids it | Each refused with its own clause | `import_duca_guard` | database |
| TC-PAY-003-90 | Merchandise is billed | A live invoice with merchandise | Void the DUCA | `409 PUR_DUCA_IN_USE` | See UC-PAY-003 | api |

### UC-PUR-026: Detach an advance's leftover from an import file

**Goal:** Release the leftover of an advance from the file, with a reason.

**Description:** A leftover is detached with a reason (3.14 b, widening c-77 a): the advance stays open for its partner and no longer counts in the file. Attaching is UC-PUR-031. Applying an attached advance through the file's invoices is UC-PAY-003 as revised by slice 16f-a: the application shows on the file's page, `applied` of each advance and `advanceApplied` of each document, and the control's `advancesApplied`; a leftover is detached after it.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Desasociar" on an advance of the file |

**Preconditions:** Permission `import_file.create`; the file `ABIERTO`; the advance attached.

**Postconditions (Success):** The `import_file_advance` row detached with its reason and actor; an `audit_event` `import_file.advance_detach`.

**Rules:** BR-PUR-021

**Prototype:** V231's advances card of the file.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/advances/{advanceId}/detach` with `If-Match` (the file's version) and the reason |
| 2 | System | Locks the file, then the advance `FOR SHARE`; checks them; marks the row detached; bumps the file's version; audits; answers `200` with the file |

#### Error Flows

**E1: The file is not `ABIERTO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: Stale or missing version; not found; invalid reason** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/advances/{advanceId}/detach`: synchronous, **`If-Match` required** (the file's version). Body: `reason`.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| — | Detached with a reason | An advance attached | Detach with the file's version; detach again | `200`; `404`; the advance may be attached again | Tested with the attach, TC-PUR-031-01 | — |

### UC-PUR-027: Request the close of an import file

**Goal:** Ask for the file to be closed: its costs spread over its lines, its stock entered, its entry posted.

**Description:** A holder of `import_file.close` requests the close of an `ABIERTO` file. The seven checks of the control panel run (BR-PUR-018); if every one passes, the file is `CIERRE_SOLICITADO` on a new `IMPORT_CLOSE` round of one step, with the control's fingerprint stored, and no document, DUCA, advance or line of it changes until the close is approved or rejected. The control panel is part of UC-PUR-021's answer.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager, accountant |
| Trigger | "Solicitar cierre" on the file |

**Preconditions:** Permission `import_file.close`; the file `ABIERTO`.

**Postconditions (Success):** The file `CIERRE_SOLICITADO` with its round, requester, time and fingerprint; an `audit_event` `import_file.close_request`.

**Rules:** BR-PUR-018, BR-PUR-019

**Prototype:** V231's tab "Control" and the button "Solicitar cierre" of the file.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/close` with `If-Match` (the file's version) |
| 2 | System | Locks the file, then the file's documents, DUCA and attached advances `FOR SHARE` in id order; runs the seven checks; opens the round; stores the fingerprint; audits; answers `200` with the file |

#### Error Flows

**E1: The file is not `ABIERTO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: A check fails** `PUR_IMPORT_CHECKS_FAILED`, `422`, `params.failed` the list of the failed checks (BR-PUR-018).

**E3: Stale or missing version; not found** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/close`: synchronous, **`If-Match` required**, no body.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `PUR_IMPORT_CHECKS_FAILED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-027-01 | A request with every check passing | A file with its merchandise invoice, a cost invoice and a DUCA | Request | `200`, `CIERRE_SOLICITADO` | The round is open, the fingerprint stored | api |
| TC-PUR-027-02 | A check fails | No DUCA | Request | `422` `PUR_IMPORT_CHECKS_FAILED` | `params.failed` holds `DUCA_MISSING` | api |
| TC-PUR-027-03 | A requested file is frozen | A requested file | Record an invoice, void the DUCA | Refused | `PUR_IMPORT_STATUS_INVALID`; the database's guards | api |

### UC-PUR-028: Approve the close of an import file

**Goal:** Close the file: spread its costs, post its entry, enter its stock.

**Description:** Another holder of `import_file.approve` than the requester approves. The checks run again and the fingerprint is compared (BR-PUR-018); the costs, the DAI included, are spread over the lines by the GTQ base (BR-PUR-020); one `CO` entry (document `IMPORT_FILE`) debits each line's landed total to its product's fixed inventory account and credits the import cost account, the role `ADVANCES`'s; one `IMPORTACION` movement per line enters at its landed total, dated the approval's business date (a-54 a). The file is `CERRADO` and never changes again; a mistake is corrected by a new document (c-37 a).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar cierre" |

**Preconditions:** Permission `import_file.approve`; the file `CIERRE_SOLICITADO`; the approver is not the requester (BR-APR-002).

**Postconditions (Success):** The file `CERRADO` with its date and entry; each line's base, allocation and landed total; the round `APPROVED`; the stock movements; an `audit_event` `import_file.close` (WARNING).

**Rules:** BR-PUR-018, BR-PUR-019, BR-PUR-020, BR-APR-002

**Prototype:** V231's close of the file, replaced by this approval (R-10).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/close/approve` with `If-Match` |
| 2 | System | Locks the file; approves the round; locks the documents, DUCA and advances `FOR SHARE`; runs the checks and the fingerprint; locks the products (`fixInventory`); posts the entry; writes the allocation; enters the stock; closes the file; audits; answers `200` |

#### Error Flows

**E1: Not `CIERRE_SOLICITADO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: The approver is the requester** `APR_SEGREGATION_OF_DUTIES`, `422`.

**E3: A check fails again** `PUR_IMPORT_CHECKS_FAILED`, `422`.

**E4: What the control read changed** `PUR_IMPORT_CLOSE_CHANGED`, `409`.

**E5: The ledger or the stock refuses** (a closed period, a movement before the last at a branch): the ledger's and inventory's codes.

**E6: Stale or missing version; not found** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/close/approve`: synchronous, **`If-Match` required**, no body.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `PUR_IMPORT_CHECKS_FAILED` (422), `PUR_IMPORT_CLOSE_CHANGED` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-028-01 | Approved by another person | A requested file | Approve | `200`, `CERRADO` | The allocation sums to the costs; the entry's lines; one `IMPORTACION` per line at its landed total | api |
| TC-PUR-028-02 | The requester approves | A requested file | Approve by the requester | `422` | `APR_SEGREGATION_OF_DUTIES`; the requester holds both codes | api |
| TC-PUR-028-03 | The allocation | Costs that do not divide | Spread | The remaining cents go to the largest remainders, ties to the lower line | `allocate` | unit |
| TC-PUR-028-04 | The agreement's clauses | A closed file | Owner SQL breaks each clause | The commit is refused | `import_file_close_agrees` | db |

### UC-PUR-029: Reject the close of an import file

**Goal:** Send a requested close back, with a reason.

**Description:** Another holder of `import_file.approve` rejects; the file is `ABIERTO` again and may be changed and requested again.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar cierre" |

**Preconditions:** Permission `import_file.approve`; the file `CIERRE_SOLICITADO`; not the requester.

**Postconditions (Success):** The round `REJECTED` with its reason; the file `ABIERTO` with no close columns; an `audit_event` `import_file.close_reject`.

**Rules:** BR-PUR-019

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/close/reject` with `If-Match` and `reason` |
| 2 | System | Locks the file; rejects the round; reopens the file; audits; answers `200` |

#### Error Flows

**E1: Not `CIERRE_SOLICITADO`** `PUR_IMPORT_STATUS_INVALID`, `409`. **E2: The rejector is the requester** `APR_SEGREGATION_OF_DUTIES`, `422`. **E3: Invalid reason; stale version; not found** `VALIDATION_FAILED`, `VERSION_CONFLICT`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/close/reject`: synchronous, **`If-Match` required**. Body: `reason` (1 to 500 characters).

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-029-01 | Rejected with a reason | A requested file | Reject | `200`, `ABIERTO` | The round `REJECTED`; the file may be requested again | api |

### UC-PUR-030: Cancel an import file

**Goal:** Cancel a file opened in error, while it holds nothing.

**Description:** A holder of `import_file.create` cancels an `ABIERTO` file with a reason, only while it has no DUCA, no live document and no attached advance. A cancelled file keeps its number and is never opened again.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Cancelar expediente" |

**Preconditions:** Permission `import_file.create`; the file `ABIERTO` and empty.

**Postconditions (Success):** The file `CANCELADO` with its reason, time and actor; an `audit_event` `import_file.cancel` (WARNING).

**Rules:** BR-PUR-015

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/cancel` with `If-Match` and the reason |
| 2 | System | Locks the file; checks the version, the status and that it is empty; cancels it by a conditional update; audits; answers `200` |

#### Error Flows

**E1: Wrong status** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: A DUCA, a live document or an advance** `PUR_IMPORT_NOT_EMPTY`, `409`.

**E3: Stale or missing version; not found; invalid reason** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/cancel`: synchronous, **`If-Match` required**. Body: `reason`.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `PUR_IMPORT_NOT_EMPTY` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-030-01 | Cancelled, then refused a DUCA | An empty file | Cancel; record a DUCA | `200`; `409 PUR_IMPORT_STATUS_INVALID` | See TC-PUR-024-02 | api |
| TC-PUR-030-02 | A file with a DUCA | A file with a DUCA | Cancel | `409 PUR_IMPORT_NOT_EMPTY` | A live invoice does the same (TC-PAY-003-90) | api |

### UC-PUR-031: Attach an advance to an import file

**Goal:** Tie an import advance to the file.

**Description:** An `IMPORTACION` advance of the file's supplier (UC-PAY-029), paid, with a balance and attached to no file, is attached whole to an `ABIERTO` file, to one file at a time. Detaching is UC-PUR-026.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Asociar anticipo" |

**Preconditions:** Permission `import_file.create`; the file `ABIERTO`.

**Postconditions (Success):** An `import_file_advance` row; an `audit_event` `import_file.advance_attach`.

**Rules:** BR-PUR-021

**Prototype:** V231's advances card of the file.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/advances` with `advanceId` |
| 2 | System | Locks the file, then the advance `FOR SHARE`; checks them; writes the row; bumps the file's version; audits; answers `200` with the file |

#### Error Flows

**E1: Not an import advance of the supplier, not paid or without balance** `VALIDATION_FAILED`, `400` (`REFERENCE_NOT_ALLOWED` on `advanceId`).

**E2: Already attached** `PUR_IMPORT_ADVANCE_ATTACHED`, `409`.

**E3: The file is not `ABIERTO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E4: Not found** `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/advances`: synchronous. Body: `advanceId`.

**Error codes:** `VALIDATION_FAILED` (400), `PUR_IMPORT_ADVANCE_ATTACHED` (409), `PUR_IMPORT_STATUS_INVALID` (409), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-031-01 | Attached once, detached with a reason | An import advance of the supplier | Attach; attach again; attach on another file; another supplier's advance; cancel the file | `200`; `409 PUR_IMPORT_ADVANCE_ATTACHED` twice; `400`; `409 PUR_IMPORT_NOT_EMPTY` | The database's attachment guard broken as the owner role, each clause | api |

### UC-PUR-032: The proposed price of items for a supplier's order lines

**Goal:** The buyer sees, as each inventory line is added, what the item last cost, in the line's presentation and with the IVA the supplier's regime adds, and may keep it or type another price.

**Description:** For a supplier, an order date and 1 to 50 products, answers each product's proposal (BR-PUR-023): its last net purchase per base unit (BR-INV-028), the presentation and units its line would copy (BR-PUR-008), and the proposed price per presentation (the last net purchase times the units, plus IVA at the order date's rate when the supplier's regime is `GENERAL_12`, half up to the cent). A product never bought has `lastNetCost`, `lastPurchaseDate` and `proposedPrice` null. A read: nothing is stored, audited or approved, and the order's body is unchanged (UC-PUR-003, UC-PUR-004, UC-PUR-011 take the price the person typed or kept). The average cost is never answered.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | Picks a product on an order line, or changes the order's supplier |

**Preconditions:** Permissions `purchase_order.create` and `supplier_invoice.read` (the cost is an invoice's own price, BR-INV-028 as revised).

**Postconditions (Success):** none.

**Rules:** BR-PUR-023, BR-INV-028

**Prototype:** V231 `costoReferencia` L25946, `sugerirCosto` L21661, the line form L21661-21671 and its label "Costo de referencia sin IVA" L21649.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an inventory product on a line of the order form |
| 2 | Web | Sends `GET /api/v1/purchase-orders/cost-proposals?supplierId=...&date=2026-12-12&productId=...` |
| 3 | System | Reads the supplier's terms and the products, the last purchases of all of them in one statement, and the IVA rate of the date |
| 4 | System | Answers `200` with a proposal per product, in the order asked |
| 5 | Web | Fills the line's price with the proposal in grey until the person types over it, and labels the line "Costo de referencia sin IVA: Q..." with the last net cost of a unit; a product with none leaves the price empty |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`: without `purchase_order.create` or without `supplier_invoice.read`, `403` (`params.permission` names the missing one in the second case).

**E2: Not found** `RESOURCE_NOT_FOUND`: the supplier, or a product, does not exist, belongs to another company or is a service: `404`, the same in all cases (ADR-0004).

**E3: Invalid parameters** `QUERY_PARAM_INVALID`: `supplierId` missing, repeated or not an id; no `productId`, more than 50, or one that is not an id; `date` repeated or not a date; any other parameter: `400`, `params.param` naming it.

#### Alternative Flows

**A1: A supplier that is not `GENERAL_12`** (at Step 3): `PEQUENO` or `EXENTO` (or `NO_APLICA`) adds no IVA: `vatAdded` is false and the proposal is the net price per presentation.

#### API Endpoint

`GET /api/v1/purchase-orders/cost-proposals`: synchronous, no paging. Parameters: `supplierId` (required), `productId` (required, repeated, at most 50), `date` (optional, the order's date; today when absent).

**Sample Response** `200`

```json
{
  "supplierId": "0193a5c2-8a00-7b10-9c01-0000000000b1",
  "date": "2026-12-12",
  "items": [
    { "productId": "0193a5c2-8a00-7b10-9c01-0000000000c1", "presentation": "DOCENA", "factor": 12,
      "lastNetCost": 1000, "lastPurchaseDate": "2026-12-11", "proposedPrice": 13440, "vatAdded": true },
    { "productId": "0193a5c2-8a00-7b10-9c01-0000000000c2", "presentation": "UNIDAD", "factor": 1,
      "lastNetCost": null, "lastPurchaseDate": null, "proposedPrice": null, "vatAdded": true }
  ]
}
```

**Counts:** the last purchases are one statement through `supplier_invoice_line_product_idx` for all the products asked (UC-INV-023's, at most 500 products a read).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-032-01 | IVA by regime | Two purchases of an item, last base 2 000 per unit | A `GENERAL_12` supplier, then a `PEQUENO` and an `EXENTO` | 2 240 with `vatAdded`; 2 000 without | `lastNetCost` 2 000 and the date of the later purchase | api |
| TC-PUR-032-02 | A presentation of 12 | An item with a presentation of 12 and a base of 1 000 per unit | `GET` for a `GENERAL_12` supplier | 13 440 | `presentation`, `factor` 12, `lastNetCost` per base unit | api |
| TC-PUR-032-03 | Never bought | One item bought, one never | `GET` both | The second has `proposedPrice`, `lastNetCost` and `lastPurchaseDate` null | Answered in the order asked | api |
| TC-PUR-032-04 | Not found | Another company's product and supplier; a service | `GET` | `404 RESOURCE_NOT_FOUND` for each | Same body | api |
| TC-PUR-032-05 | Permissions | A user with only `purchase_order.create`; one with only `supplier_invoice.read` | `GET` | `403 AUTH_FORBIDDEN` for both | | api |
| TC-PUR-032-06 | Invalid parameters | none | No `supplierId`; no `productId`; a bad id; a bad date; 51 products; an unknown parameter | `400 QUERY_PARAM_INVALID` | `params.param` | api |
| TC-PUR-032-07 | The line proposes its price | An item bought at 1 000 net a unit, a `GENERAL_12` supplier | New order: pick the supplier and the item; type another price | The price field holds the proposal in grey and "Costo de referencia sin IVA" shows; once typed, the typed price stays when the supplier changes | The saved order's line has the typed price | e2e |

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
| UC-PUR-001 | Implemented (backend and web); the statuses `FACTURADA_PARCIAL` and `FACTURADA` in the filter and the chips: backend and web with increment 6c-1; the `awaiting` filter and the trays by the step awaited (R3): backend and web with slice 12c stage 1 |
| UC-PUR-002 | Implemented (backend and web); the order's invoices, invoiced quantities and "Registrar factura": backend and web with increment 6c-1; revision 12c (the presentation of the lines, BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2; the waiting invoice (`heldQuantity`, `authorizedExcess`, posted invoices only in `invoicedQuantity`): backend 2026-12-07, stage 3, web 2026-12-07 with stage 5 ("Retenido" per line) |
| UC-PUR-003 | Implemented (backend and web); revision 12a-2 (a product not for purchase or for sale, BR-INV-017) backend implemented 2026-12-03, stage 2, the pickers filtered; revision 12c (BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2 |
| UC-PUR-004 | Implemented (backend and web); revision 12a-2 (a product not for purchase or for sale, BR-INV-017) backend implemented 2026-12-03, stage 2, the pickers filtered; revision 12c (BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2 |
| UC-PUR-005 | Implemented (backend and web); R3 (slice 12c stage 1, 2026-12-07): the counts by level, backend and web |
| UC-PUR-006 | Implemented (backend and web); R3 (slice 12c stage 1): E6, backend and web |
| UC-PUR-007 | Implemented (backend and web); R3 (slice 12c stage 1): a one-step round approved from `PENDIENTE_REVISION`, backend and web |
| UC-PUR-008 | Implemented (backend and web); R3 (slice 12c stage 1): the permission of the step, backend and web |
| UC-PUR-009 | Implemented (backend and web); the refusal of an invoiced order: backend and web with increment 6c-1 (status guard included; the web shows "Cancelar orden" only on an `APROBADA` order, as E3 "Web" asks); E7 (an invoice waits on the order, `PUR_ORDER_HAS_WAITING_INVOICE`): backend and the order's guard 2026-12-07, slice 12c stage 3, web 2026-12-07 with stage 5 (the refusal said in the confirmation) |; E6 (a pending revision, `PUR_REVISION_PENDING`, BR-PUR-010): backend 2026-12-07, slice 12c stage 4
| UC-PUR-010 | Implemented (backend and web, increment 6c-1); step 5 rewritten 2026-11-23 to say what the screen shows (the combobox option); revision 12c (presentation and factor, BR-PUR-008): implemented (backend and web) 2026-12-07, slice 12c stage 2; the pending less what waiting invoices hold, plus the authorised excess: backend 2026-12-07, stage 3 |; stage 4 (2026-12-07, BR-PUR-010): an order with a pending revision is not listed, backend
| UC-PUR-011 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`, which changes the existing lines only: "Agregar línea" of step 1 is not built, the API takes new lines; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) |
| UC-PUR-012 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) |
| UC-PUR-013 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) |
| UC-PUR-014 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) |
| UC-PUR-015 | Backend implemented 2026-12-07 (slice 12c stage 4, c-62 b; `PurchaseOrderRevisionService`, `V20261207235100__pur_order_revision`, tests `PurchaseOrderRevisionApiTest`); web implemented 2026-12-07 (slice 12c stage 5: "Revisiones" on the order's page, `order-revisions.ts`, `revision-dialog.ts`; e2e TC-PUR-011-01, TC-PUR-013-01 written, not run) |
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

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-PUR-006..008, UC-PUR-012..014, UC-PUR-028, UC-PUR-029 |
| `AUTH_FORBIDDEN` | 403 | UC-PUR-001..015, UC-PUR-032 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-PUR-001..015, UC-PUR-032 |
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
| `PUR_NOT_DRAFT_CREATOR` | 403 | UC-PUR-004, UC-PUR-005, UC-PUR-009, UC-PUR-015 |
| `PUR_ORDER_STATUS_INVALID` | 409 | UC-PUR-004..009, UC-PUR-011 |
| `PUR_QUOTE_REFERENCE_REQUIRED` | 422 | UC-PUR-005, UC-PUR-011 |
| `PUR_REFERENCE_INACTIVE` | 422 | UC-PUR-005 |
| `PUR_REVISION_BELOW_BILLED` | 422 | UC-PUR-011, UC-PUR-013 |
| `PUR_REVISION_NOT_ALLOWED` | 422 | UC-PUR-011 |
| `PUR_REVISION_PENDING` | 409 | UC-PUR-009, UC-PUR-011 |
| `PUR_REVISION_STATUS_INVALID` | 409 | UC-PUR-012..015 |
| `PUR_SUPPLIER_NOT_ACTIVE` | 422 | UC-PUR-005..007 |
| `QUERY_PARAM_INVALID` | 400 | UC-PUR-001, UC-PUR-010, UC-PUR-032 |
| `RESOURCE_NOT_FOUND` | 404 | UC-PUR-002, UC-PUR-004..009, UC-PUR-011..015, UC-PUR-032 |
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
| `purchase_order.create` | UC-PUR-003, UC-PUR-004, UC-PUR-005, UC-PUR-009 (own draft), UC-PUR-011, UC-PUR-015 (own revision), UC-PUR-032 (with `supplier_invoice.read`) | `ADMIN`, `COMPRAS_AUX` |
| `purchase_order.review` | UC-PUR-006, UC-PUR-008 (pending review), UC-PUR-012, UC-PUR-014 (pending review) | `ADMIN`, `COMPRAS_REV` |
| `purchase_order.approve` | UC-PUR-007, UC-PUR-008 (pending authorisation), UC-PUR-012 (one step above level 1), UC-PUR-013, UC-PUR-014 (pending authorisation) | `ADMIN`, `LOG_GER` |
| `purchase_order.approve_unlimited` | UC-PUR-007, UC-PUR-008, UC-PUR-013, UC-PUR-014 (level 3, with `purchase_order.approve`) | `ADMIN` |
| `purchase_order.cancel` | UC-PUR-009 (approved order) | `ADMIN`, `COMPRAS_REV`, `LOG_GER` |
| `import_file.read` | UC-PUR-020, UC-PUR-021 | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `import_file.create` | UC-PUR-022, UC-PUR-023, UC-PUR-026, UC-PUR-030, UC-PUR-031 | `ADMIN`, `COMPRAS_AUX`, `LOG_GER` |
| `supplier_invoice.post` | UC-PUR-010 (and UC-PAY-003) | `ADMIN`, `CONTADOR` |

Audit actions written by this module: `purchase_order.create`, `purchase_order.update`, `purchase_order.submit`, `purchase_order.review`, `purchase_order.approve` (INFO), `purchase_order.reject`, `purchase_order.cancel` (WARNING), and since slice 12c stage 4 `purchase_order.revision.propose`, `purchase_order.revision.review`, `purchase_order.revision.approve` (INFO), `purchase_order.revision.reject`, `purchase_order.revision.withdraw` (WARNING), entity type `purchase_order`. Lines are summarised (total, level, number of lines), never copied whole.
