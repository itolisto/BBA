# T-PRICE use-case list (draft for approval, 2026-12-08)

T-PRICE reworks slice 12d (pricing and the till) to V231's pricing workbench (`astra-price67-script` V231 L24382–25961). It delivers:
- the six tools of N-3: margin pricing, batch publishing, margin lights, the break-even sheet, margins per family and ABC profitability;
- the last net purchase beside the average cost;
- a discount per customer segment in place of the associate rate;
- a Souvenirs sales account per branch;
- the till's re-pricing after a refused price;
- a "Resumir por cuenta" view of an entry;
- a practice company in the seeds.

**Driving answers** (user, 2026-12-08, `v231-parity/answers-2026-12-08.md:69-79`; analysis in `rounds/round-4-pricing-pos.md`):
- **N-3:** all six now. Batches are numbered `MP-YYYY`, take one reason and have no Excel. ABC's allocation of notes needs 15d.
- **R-12 a** (c-67 a stands) and **R-13 c** (average and last net purchase shown; the check stays on the average).
- **R-14 b:** a rate per segment.
- **R-21 b:** a sales account per branch on a node; D3 narrowed. Provisional.
- **N-4 b:** a practice company seed. **F-5** is out.
- **N-18 a, N-21 c, 4-J a, 4-K c, 4-L a.**
- **Later or elsewhere:** N-17 b is later. 1h a is T-UI's.

**Provisional assumptions to confirm**
- **R-21 b** (accountant: "Accountant flags").
- **The segment values are T-AR's.** SOCIO, EMPLEADO, PUBLICO, INSTITUCIONAL and ANTERIOR come from round 5's N-5a, as T-AR's list defines them. This list reads them and never defines them.
- **c-65 c** is kept for store customers. R-14 b moves only INSTITUCIONAL onto Ventas invoices.

**Ids**
- **Taken:**
  - UC-INV-029, UC-INV-040..042;
  - BR-INV-027, BR-INV-028, BR-INV-040;
  - UC-REP-020, UC-REP-021;
  - BR-REP-025, BR-REP-026.
- **Spare:**
  - BR-INV-029, UC-INV-043.., BR-INV-041..;
  - UC-REP-022, BR-REP-027;
  - BR-SAL-025.
- **Not used:** 030..039 (T7/T-INV) and REP 008/009/018/019, 012/013/023/024 (T-DASH).

**Ownership split with T-AR** (both lists state it identically):
- **T-AR owns:**
  - `customer.segment`: the column, its check and the migration from `associate`;
  - BR-CLI-004/007 and UC-CLI-001..004, with the customer dialog;
  - BR-SAL-004 (the scope of credit by segment, `T-AR.md` decision 6; none while the limit is pending) and UC-SAL-003's credit step.
- **T-PRICE owns:**
  - the discount per segment: its rates in inventory's `price_setting`, versioned;
  - BR-SAL-024's rewrite, BR-SAL-006's kind and UC-INV-027/028;
  - UC-SAL-003's discount step;
  - the screen "Descuentos por segmento", which sits in T-UI's "Cuentas por cobrar" group.
- **Order:** T-AR's segment stage merges first, and T-PRICE stage 5 waits for it (and also for T-AR's stage 2, credit, under decision 5 (a)). The other stages start at once. Both tracks edit UC-SAL-003 and `SaleService.kt`; the second to merge rebases.

## Entities

### `product_price_change` (inventory; 4-K c, N-3b)
Defined in `db/migrations/V20261207120000__inv_sale_price.sql:104-136`. It stays append-only.
- **New columns:**
  - `method`: `TYPED` or `MARGIN`;
  - `margin_bp`: 0..9 999, set exactly for `MARGIN`;
  - `cost_source`: `AVERAGE` or `LAST_PURCHASE`, set exactly for `MARGIN`;
  - `cost_basis`: cents per unit, the cost the margin was taken on;
  - `batch_id`: nullable, an FK to `price_batch`.
- **Older rows:** `method` null, read as `TYPED`.
- **Database:** a check binds the method's shape. The deferred guard `product_price_change_required` is unchanged: a batch writes one row per price, as single changes do.

### `price_batch` (inventory; new; N-3b)
- **Columns:**
  - `number` `MP-YYYY-NNNNNN`, from `numbering` (series `MP`, BR-NUM-002);
  - `branch_id` (null for base and tier prices);
  - `reason` (5..200, the same check as the history);
  - `line_count`, `below_cost_count`;
  - `created_by`, `created_at`.
- **Shape:**
  - unique `(tenant_id, number)`;
  - INSERT and SELECT grants only;
  - a deferred check that `line_count` equals the history rows naming it.
- **Scope:** one batch is one list: the base list or one branch. That is V231's "general (0) or a branch" (plan Appendix C4).

### `margin_light_rule` and `margin_light_rule_change` (inventory; new; N-3c)
- **The rule:** one row per company (`node_id` null, the root) or per catalogue node (`item_class`).
  - `start_bp` < `end_bp`, both 0..9 999;
  - `version`, standard columns;
  - unique `(tenant_id, node_id)`, with a partial unique index for the root.
- **No root row:** the default is 2 000 / 3 000 (V231 `inicio:2000, fin:3000`, L6861–6870), the `price_setting` pattern.
- **Clearing a node's rule** deletes its row ("Usar regla superior").
- **The history:** each change writes an append-only row with before, after, reason, user and time (the BR-INV-025 pattern).

### `item_class_branch_account` (inventory; new; R-21 b, provisional)
- **Columns:** `node_id`, `branch_id` and `sales_account_id`; unique `(tenant_id, node_id, branch_id)`.
- **Foreign keys:** composite FKs to `item_class`, `branch` (org) and `account`.
- **Guards:** the account guards of `V20261202120000__inv_item_controlled_accounts.sql`:
  - `item_account_guard` L64–95 is applied to the new table;
  - `system_account_item_guard` L100–125 and `bank_account_item_guard` L131–159 also look in it.
  So the account is a controlled one (BR-INV-015).
- **Grants:** INSERT, UPDATE and DELETE for `bba_app`.

### `price_setting` and `price_setting_change` (inventory; R-14 b; the stage after T-AR's segments)
- **The rates:** `associate_discount_bp` (`V20261207120000__inv_sale_price.sql`; read at `PricingService.kt:604-613`) is replaced by `socio_bp`, `empleado_bp` and `institucional_bp`.
  - Each is 0..5 000.
  - Without a row, the defaults are 500 / 0 / 0. The migration copies the company's current rate into `socio_bp`.
  - PUBLICO and ANTERIOR have no rate.
- **`price_setting_change` (new, append-only):** segment, before, after, reason, user, time. It is the "versioned with a reason" of R-14 b.

### `sale` (sales; T-PRICE's migration in stage 5)
Defined in `V20261207140200__sal_price_cosignature.sql:34-48`.
- **`discount_kind`:**
  - gains `SEGMENT`, with `discount_segment` and `segment_rate_bp`;
  - `ASSOCIATE` and `associate_rate_bp` stay valid for the rows issued before.
- **`sale_discount_shape_ck` is rewritten whole** (regenerated at rebase, plan §3.0). A `SEGMENT` sale stores its segment and rate, and its discount is round half up(subtotal × rate / 10 000).
  - SOCIO and EMPLEADO need `cash_session_id` not null.
  - INSTITUCIONAL needs none (decision 1).

### `sales.api` (read interface, implemented in `sales`)
- **`SaleLineFacts`**, read by `reporting` (N-3e, N-3f) for a date range:
  - per live sale line, the product, branch, customer segment, quantity, base after discount and cost;
  - the void dates, so a void counts in its own month (BR-FIN-001).
- **The edge:** `reporting → sales` already exists (`backend/CLAUDE.md:35`).

### `inventory.api.LastPurchases` (declared in inventory, implemented in `purchasing`; R-13 c)
- **What it reads:** each product's last live supplier-invoice inventory line, from any branch: date, invoice number, supplier name, and the unit cost of the line's base.
- **The pattern:** `inventory.api.ProductHistory` (`ProductHistory.kt:19`, implemented in `PurchaseProductHistory.kt`), with the same lines as UC-INV-015 (`UseCase-INV.md:1831`).
- **What it never reads:** the import landed cost, which joins with 16.

**No new table carries:**
- a typed reference cost (R-13 c);
- the catalogue's synthetic cost (plan Appendix C1, col 20);
- break-even sheets (decision 2).

## Use cases
| UC | Title / change | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INV-023 (rev.) | The price list gains, for `stock_cost.read`: `lastPurchase {unitCost, date, invoiceNumber, supplierName}` beside the average cost, the margin on each cost, and the light (`RED`/`YELLOW`/`GREEN`) with the rule's node. The associate price becomes the store-segment price (stage 5) | GET /api/v1/sale-prices?branchId= | `product.read`; costs, margins and light need `stock_cost.read` | BR-INV-024, 026, 027, 028 |
| UC-INV-024, 025 (rev.) | Accept `method: MARGIN` with `marginBp` and `costSource`. The server computes the price (BR-INV-040) and stores the method (4-K c). The reason stays required | PUT …/branch-prices/{branchId}; PUT …/price-tiers | `sale_price.update` (+ `stock_cost.read` for a good, as built) | BR-INV-024, 025, 026, 040 |
| UC-INV-026 (rev.) | The history shows the method, margin, cost source and basis, and the batch number; filter `batchNumber` | GET /api/v1/price-changes | `product.read`; costs need `stock_cost.read` | BR-INV-025 |
| UC-INV-041 (new) | Preview a batch: the products picked (by ids, or by node and search, ≤ 500), the method (typed prices, or one margin on a cost source), for the base list or a branch. It answers per line the current and proposed price, cost, net, gain, margin, light and below-cost flag, with each product's version. Nothing is written | POST /api/v1/price-batches/preview | `sale_price.update` + `stock_cost.read` | BR-INV-040, 026, 027 |
| UC-INV-042 (new) | Publish a batch: lines `{productId, unitPrice, method, marginBp?, costSource?, version}`, one reason, `confirmBelowCost`. All or none, each line's `If-Match` version checked under the products' locks in id order. Writes `price_batch` (MP number), the prices and one history row per line | POST /api/v1/price-batches (`Idempotency-Key`) | `sale_price.update` + `stock_cost.read` | BR-INV-024, 025, 026, 040, BR-NUM-002 |
| UC-INV-029 (new) | See the margin-light rules: root and nodes, the effective rule of each node, the history | GET /api/v1/margin-light-rules | `stock_cost.read` | BR-INV-027 |
| UC-INV-040 (new) | Set or clear a node's or the root's thresholds, with a reason | PUT / DELETE /api/v1/margin-light-rules/{nodeId\|root} (If-Match) | `sale_price.update` | BR-INV-027 |
| UC-INV-012, 014 (rev.) | A node shows and changes its sales account per branch (`branchSalesAccounts`, the whole set) | GET /item-classes; PATCH /item-classes/{id} | `item_account.update` for the change | BR-INV-015 (rev.) |
| UC-INV-027, 028 (rev., stage 5) | The settings become one rate per segment with its history. A change names one segment, a rate of 0..5 000 and a reason | GET / PATCH /api/v1/price-settings | `product.read` / `sale_price.update` | BR-SAL-024 (rev.) |
| UC-SAL-003 (rev.) | Stage 4: each line's credit account (R-21). Stage 5: the segment discount replaces the associate's | POST /api/v1/sales | `sale.create` | BR-SAL-014, 006, 024 |
| UC-SAL-002 (rev., stage 5) | Shows the discount's segment and rate | GET /sales/{id} | `sale.read` | BR-SAL-024 |
| UC-REP-020 (new) | Margins per family: for a date range and an optional branch, per family the units, net sales, cost and weighted margin; with a target margin per family, the new weighted margin and the gain at it. Read only, CSV and print. "Revisar artículos" loads the family's items with the target margin into UC-INV-041's preview, as V231's `stageFamilyPlan` (L25459–25467) | GET /api/v1/reports/family-margins?from=&to=&branchId= (targets in the query) | `report.read` + `stock_cost.read` | BR-REP-025 |
| UC-REP-021 (new) | ABC profitability: by item, class, family, business line or main supplier (V231's choices, L25016), plus customer segment, over a date range and an optional branch: net sales, cost, gain, margin, positive share and class (V231's columns, L25309). CSV and print | GET /api/v1/reports/abc-profitability?groupBy=&from=&to=&branchId= | `report.read` + `stock_cost.read` | BR-REP-026 |
| UC-JRN-003 (rev., web only) | "Resumir por cuenta" on the entry's page and its print | (existing) | `journal.read` | none |

**New codes**
- **`INV_PRICE_BATCH_LINE_REFUSED`** (422): `line`, `productId`, `reason` (the refusing code, e.g. `VERSION_CONFLICT`, `REFERENCE_INACTIVE`, `INV_PRODUCT_NOT_FOR_SALE`), `reasonParams`. It follows `INT_BULK_ROW_REFUSED` (`ERROR_CODES.md:134`).
- **`INV_MARGIN_COST_MISSING`** (422): `productId`, `costSource`. A margin with no cost of the chosen source, as V231's «Ingrese el costo …» (L24626).
- **Reused:** `INV_PRICE_BELOW_COST` (409), with the batch's lines in `params`.
- **Permissions:** none new (1h a uses existing codes).

## Rules
**New**
- **BR-INV-040 (new, Draft; N-3a, N-3b): margin pricing and batches.**
  - **The price for a margin** m (bp, 0..9 999) on a cost c is ceil(c × (10 000 + IVA) / (10 000 − m)) to the cent. That is V231's `targetPrice` (L24411–24414) in integers, IVA at today's rate.
  - **The cost** is the branch's average (BR-INV-001), or the last net purchase (R-13 c), as chosen. With none of the chosen source, the line is refused.
  - **A batch** is one list (base or one branch) with one reason (4-K c).
    - All or none, each product's version checked.
    - Numbered `MP-YYYY-NNNNNN`, and each history row names it.
    - Its below-cost lines need one confirmation for the batch (c-67 a).
- **BR-INV-027 (new, Draft; N-3c): margin lights.**
  - **The bands:** red below the start, yellow from the start to below the end, green from the end.
  - **The basis:** the public margin net of IVA on the branch's average cost (BR-INV-026's basis).
  - **The rule** is the item's nearest node with its own rule, else the root's, else 2 000 / 3 000.
  - **Who:** set by `sale_price.update` with a reason; every change is recorded.
  - **No light** without stock or for a service. It is information only: it refuses nothing.
- **BR-INV-028 (new, Draft; R-13 c): the last net purchase.**
  - **What it is:** a product's last net purchase is the unit cost of the base of its latest live supplier-invoice inventory line (any branch; BR-INV-011), shown with its date and supplier.
  - **What it is for:** it is information and a margin-pricing source. The below-cost check stays on the average (BR-INV-026).
  - **What it never is:** a typed reference cost or the catalogue's synthetic cost.
- **BR-REP-025 (new, Draft; N-3e): margins per family.**
  - **Source:** live sale lines of goods in the range, by their sale date (a void in its own month).
  - **Figures:**
    - net sales is the sum of the bases after discount;
    - cost is the sum of each line's cost (BR-SAL-015);
    - the weighted margin is (net − cost) ÷ net in bp.
  - **A target margin** gives the price each line would have had (BR-INV-040 on the line's unit cost) and the new weighted margin. It publishes nothing; publishing is UC-INV-042.
- **BR-REP-026 (new, Draft; N-3f): ABC profitability.**
  - **Gain:** per group, net sales less cost.
  - **Classes** (V231 L25354–25356):
    - groups with a positive gain, ordered by gain, are A while the positive gain before them is under 80 %, B under 95 %, and C after that;
    - a group whose gain is below 0 is "Pérdida", at 0 "Sin aporte";
    - a group with a goods line of no cost (a service line has none to miss) is "Sin costo".
  - **Before 15d (stated in the use case and labelled on screen "Sin notas de crédito"):** sales are counted net of their own header discount, and credit and debit notes are not allocated, because none exist.
  - **15d adds** the allocation of each note to its sale's lines, in the note's month. The rule is then revised.
    - V231 counts a credit note negative and a debit note positive, split across the sale's lines in proportion to their amounts (L25329–25350).
    - It reverses cost only for a note that carries a cost entry.
    - 15d's returned goods (c-99 b) give that cost per line.

**Revised** (each quoted from `backend/rules/`; the cut is marked …)
- **BR-INV-024 (Draft):** «Only a holder of `sale_price.update` sets prices … and always with a reason of 5 to 200 characters …».
  - Adds: a batch's one reason serves each of its prices (BR-INV-040).
- **BR-INV-025 (Draft):** «Every change … writes one row of the price history …: the date and time, the product, the branch …, the prices before and after …, the user, the reason, the average cost at the branch then …, and whether the price was confirmed below cost».
  - Adds: the method, margin, cost source and basis (4-K c), and the batch.
- **BR-INV-026 (Draft):** «The associate price is round half up(price × (10 000 − rate) / 10 000) at the company's rate (BR-SAL-024)».
  - Becomes: the store-segment price at the higher of the SOCIO and EMPLEADO rates (4-L a).
  - The rates are company-wide, so "at that branch" adds nothing.
- **BR-INV-015 (Draft):** «The effective account of a product is its own, else its nearest ancestor node's, else its kind's system role's … a sale line's credit goes to the customer's own sales account, else its item's effective sales account (BR-SAL-014)».
  - Becomes, for the sales account:
    - the item's own;
    - else, walking up from the nearest node, that node's account for the sale's branch, then its own;
    - else the role's.
  - An account a node names for a branch is controlled like the node's own.
- **BR-SAL-014 (Draft):** «a credit of each line's base to the customer's own sales account, else the line's item's sales account …, else the SALES role's account (the order decided by the user, D3, 2026-12-01)».
  - Becomes: the item's effective sales account short of the role (at the sale's branch), else the customer's own, else the role's. That is D3 narrowed by R-21 b.
- **BR-CLI-012 (Draft):** «its own sales account the `SALES` role's or one with the same parent (group 4110101)».
  - Adds: it serves only lines whose item names no account short of the role (services, batch billing).
  - This is the text revision only. T-AR owns `partners` but leaves this sentence to this list.
- **BR-SAL-024 (Draft), rewritten in stage 5:** «A customer may be an associate (a flag on the customer …). … the rate being the company's (basis points, 0 to 5 000 …) … the associate discount applies only to a sale at the till, a sale counted in a cash session … A Ventas invoice to an associate outside a cash session gets none».
  - **New text:**
    - the segment discount: a rate per segment, 0..5 000 bp, set by `sale_price.update` with a reason and kept in a history;
    - SOCIO and EMPLEADO only on a sale counted in a cash session;
    - INSTITUCIONAL per decision 1;
    - PUBLICO and ANTERIOR none;
    - the server computes it and the sale stores the segment and rate.
- **BR-SAL-006 (Draft):** «of one kind: none, manual … or the associate's (computed by the server, BR-SAL-024; no manual discount on top)».
  - Becomes: "or the segment's".
- **BR-NUM-002 (Confirmed):** gains `MP` (next section).
- **Unchanged:**
  - BR-INV-001 (Confirmed; R-13 c keeps the valuation);
  - BR-SAL-005 (Confirmed) and BR-SAL-006's sharing (4-J a);
  - BR-SAL-015 (N-21 c: stored per line);
  - BR-SAL-023 (c-66 a stands, N-17 later).

## Design
- **R-21's resolver.** `ItemAccountResolver.kt` and `JdbcItemAccounts.kt` take the branch. `inventory.api.ItemAccounts.posting(ids)` (`ItemAccounts.kt:35`) becomes `posting(ids, branchId)`. `ItemPostingAccounts` gains `salesAccountSource` (`ITEM`, `NODE_BRANCH`, `NODE` or `ROLE`), so `SaleService.kt:457-458`, today `customer.salesAccountId ?: item.salesAccountId ?: role`, can put the customer's own account below the item's and above the role's.
- **`purchasing` calls** `posting` for inventory accounts only. It passes its branch and ignores the sales account.
- **The sale's entry guard is unchanged.** `sale_entry_agrees` checks the debit's account and the totals (`V20261125100300__sal_sale.sql:423-466`), not each credit's account, so it needs no change. The round draft said otherwise.
- **The resolver's own test:** a sale at each of the nine demo branches credits its branch account.
- **The seeds:** the class SO gets the branch accounts.
  - The nine demo branch codes (`db/seeds/060_demo_dimensions.sql:31-33`) map to 411010201 and 411010203..210, as V231's `ventasSouvenirPorSede` (plan Appendix C3; chart rows 209–218 of `db/seeds/data/chart_of_accounts_v41.csv`).
  - 411010202 "Ventas Souv. Terminal" maps to no branch (accountant).
- **BR-TRE-005 (Confirmed) is not reworded.** Its statement already closes «an account a catalogue node or a product names as … sales» to a bank movement, and a node's branch account is such an account. Its Enforced by widens to the new table; BR-TRE-007 and BR-PAY-009 likewise.
- **R-13's reads.** UC-INV-023 calls `LastPurchases` once per page of products.
- **The workbench tabs.** `pricing-page.ts` now has the tabs Listas, Márgenes and Historial (`web/projects/areas/inventory/src/pricing/pricing-page.ts:59`). It follows V231's tabs (L24398), on V231's navy-workspace components (1i a):
  - "Modificar precios": pick, method, preview grid, confirmation, publish; UC-INV-041/042;
  - "Lista de venta": UC-INV-023 with the light;
  - "Márgenes por familia": UC-REP-020;
  - "Rentabilidad ABC": UC-REP-021;
  - "Cédula de fijación": the break-even sheet, below;
  - "Bitácora": UC-INV-026, with the batch;
  - "Semáforo de márgenes": UC-INV-029/040.

  Menu entries and their codes are T-UI's (1h a: `stock_cost.read`, and "Modificar precios" `sale_price.update`).
- **The break-even sheet (N-3d)** is web only: no endpoint, no use case and no id, as 18f's report centre (`v136-parity/lists/18-split.md:88-93`).
  - **Inputs:** typed fixed costs, a variable cost per unit (typed, or the average cost of a product picked from UC-INV-023), and a price. V231 L25280–25288 has «Gastos fijos del período» and «Costo variable por unidad» (L25363–25364), reads no stored data and saves nothing.
  - **Outputs:**
    - the contribution per unit: the price net of IVA less the variable cost;
    - the units: ceil(fixed ÷ contribution);
    - integer arithmetic in `pricing-rules.ts`, and a print.
  - **Left out:** V231's Excel export and import of up to 24 MB (L25492, L25498). They would need an xlsx library and a file decision (decision 2).
- **"Descuentos por segmento"** (UC-INV-027/028) is a page in T-UI's "Cuentas por cobrar" group, behind `product.read`; the change is for `sale_price.update`. The counter's "Ahorro asociado" becomes "Ahorro <segmento>" (`web/projects/areas/sales/src/counter`).
- **N-18 a is mostly built.** `counter-page.ts:692-710` already re-prices the refused line on `SAL_PRICE_COSIGNATURE_REQUIRED` and `SAL_LIST_PRICE_CHANGED`. What is added:
  - every line of the ticket is re-read, not only `lineNo`;
  - a message «El precio de lista cambió. Revise el nuevo total antes de cobrar.» with the old and new totals;
  - a confirmation before the cashier charges again.
  Still web only: an e2e under UC-SAL-003.
- **N-21 c** is web only, in T1's `web/projects/areas/ledger/src/journal`. A toggle groups the lines of UC-JRN-003's answer by account, side, dimensions and partner, summing debit and credit, on screen and in the print. The stored entry is untouched.
- **N-4 b, the practice company.** A fourth demo tenant "Empresa de práctica", seeded in the style of 23a's Asociación (`db/seeds/010_demo_tenants.sql:24-26`):
  - its own users (a cashier, a supervisor, a price manager);
  - branches, the catalogue structure and the synthetic demo products of `090_demo_inventory.sql` and `120_demo_item_catalogue.sql`, with stock and prices;
  - nothing of the real catalogue unless T-INV's 12g seed exists; then its rows join without costs or stock, as N-2 allows.
  Seeds never run in production (`000_guard.sql`, ADR-0022): a production practice company is a tenant created at go-live (decision 3). There are no demo passwords in this list.

## Stages (each green on `scripts/verify.sh`; `--e2e` with each web part)
1. **Cost basis, margin pricing and lights:**
   - glossary first: margen objetivo, semáforo de márgenes, última compra neta, lote de precios;
   - BR-INV-027, 028 and 040;
   - `LastPurchases` and its `purchasing` implementation;
   - `margin_light_rule`;
   - UC-INV-023, 024, 025, 029 and 040;
   - the workbench's list and lights tabs.
   db-reviewer.
2. **Batches:** `price_batch`, the history's columns, the `MP` series (`NumCodes.kt:36`), UC-INV-026, 041 and 042, BR-NUM-002's revision, and "Modificar precios". db-reviewer.
3. **Reports:** `sales.api.SaleLineFacts`, UC-REP-020/021 and BR-REP-025/026 (ABC labelled "Sin notas de crédito"), the break-even sheet, CSV and print.
4. **R-21:** `item_class_branch_account`, the resolver, UC-INV-012/014, UC-SAL-003's credit account, BR-INV-015, BR-SAL-014, BR-CLI-012 and the seeds. Advisor first (posting), then db-reviewer.
5. **Segment discount,** after T-AR's segment stage merges: `price_setting`, the history, the sale's columns and shape check, BR-SAL-024 and 006, UC-INV-027/028, UC-SAL-002/003, BR-INV-026 (4-L a), the screen and the counter. Advisor (posting amounts, the sale guard), then db-reviewer.
6. **Till and entry view, then the seed:**
   - N-18 (counter) and N-21 (entry view);
   - the practice company seed and `scripts/demo-data.py` (one batch, one sale per segment);
   - parity rows in `UseCase-INV.md`, `UseCase-SAL.md` and `UseCase-REP.md` re-cited to V231;
   - the demo manual's pricing steps.

**Parallel:** stages 1–3 and 6 need nothing from other tracks.

## Touches the serial core / other tracks
- **Posting (serial core):**
  - stage 4 changes which account a sale's line credits;
  - stage 5 changes the discount amount and its guard, and rewrites a whole constraint.
  Neither touches a void path, a period or the approval engine. UC-SAL-003 is also revised by T1's 13 (R1), T3, 19c and T-AR (credit), so stages 4 and 5 rebase last on it.
- **Approval engine:** none. Batches, lights and rates are one person's (c-64 a), as in V231 (L24831: no second person).
- **T-AR:** segments first (stage 5). Both tracks edit `SaleService.kt` and UC-SAL-003, and the second to merge rebases. BR-CLI-012's text is revised here.
- **T1:** N-21's web is on T1's journal page (UC-JRN-003). The merge order is T1's call.
- **T-UI:** the menu (1g, 1h a) and the navy-workspace components (1i a). The web of stages 1–3 rebases on T-UI's frame.
- **T-INV (12g, 17):**
  - the import takes the class accounts from R-21's answer (round 4);
  - ids 030..039 are untouched;
  - the practice seed reuses 12g's catalogue seed if it exists.
- **15d:** ABC's note allocation, and BR-REP-026 revised then.
- **16:** the landed cost becomes a cost source.
- **Shared files:**
  - `ERROR_CODES.md` (INV rows);
  - `openapi.json` (regenerated);
  - `backend/CLAUDE.md` ("What a module offers": `LastPurchases`, `SaleLineFacts`; `ItemAccounts.posting`'s new parameter);
  - `NumCodes.kt`;
  - `db/seeds`;
  - `docs/domain/glossary.md`;
  - `arquitectura-tecnica.md` §3.6: the line's account per branch.

## Conflicts
- **None between rules.** Every rule revised is Draft except BR-NUM-002, which the user's answer changes (next section).
- **D3 (the user's decision of 2026-12-01)** is narrowed by R-21 b, an answer of the same user: recorded as a decision, not a conflict.
- **No open conflict touches pricing.** Checked in `backend/rules/README.md`; conflict #6 concerns notes (15d).

## Confirmed rules the answers change
- **BR-NUM-002** (Confirmed, user 2026-11-18): its types gain `MP` for a price batch, with a year. User 2026-12-08: N-3b ("MP-YYYY") and R-3 a ("our format"). Revised through add-business-rule in stage 2, citing that answer.
- **None other.**
  - BR-TRE-005 (Confirmed) keeps its text (Design).
  - BR-INV-001 and BR-SAL-005 (Confirmed) are untouched.

## Accountant flags (a-NN, number assigned by the orchestrator)
- **R-21:**
  1. Is Souvenirs revenue per branch kept by account, as the V41 chart splits it, or by the branch dimension on one account?
  2. Which branch is 411010202 "Ventas Souv. Terminal", which V231 maps to none?
  3. Do batch-billing services keep the customer's own sales account (D3 narrowed)?
- **ABC (BR-REP-026):** is a sale's cost its exit at average cost (BR-SAL-015)? Before 15d no note is allocated: is the report usable so labelled?

## What the user decides at this list
1. **INSTITUCIONAL's discount and the counter.** The server cannot tell the counter from "Nueva factura" paid in Caja (12d decision 1).
   - **(a), recommended:** an INSTITUCIONAL customer gets its rate on any sale, and the counter's customer search hides INSTITUCIONAL customers (V231 L28050).
   - **(b):** only on a sale not counted in a cash session. A Caja-paid Ventas invoice then gets none.
2. **The break-even sheet.**
   - **(a), recommended:** web only, no saving, print.
   - **(b):** sheets saved per user (a table and two endpoints).
   - **(c):** V231's Excel round trip (xlsx library, ADR-0019's store).
3. **N-4 b in production.**
   - **(a), recommended:** a demo seed now; at go-live the operator creates a practice tenant like any company.
   - **(b):** a platform action that copies a company's catalogue into a practice tenant (a new slice).
4. **Batch size.**
   - **(a), recommended:** at most 500 lines a batch, one transaction, the products locked in id order.
   - **(b):** larger batches as a job (ADR-0011's jobs).
5. **A SOCIO buying on credit at the counter** (raised by `T-AR.md`, which adds "Crédito" at the counter for a credit-enabled SOCIO).
   Today's test, "a sale counted in a cash session" (12d decision 1), gives a credit sale no discount, because a credit sale is not
   counted in the session. V231 applies the SOCIO rate on credit too (L19027–19029, L19115).
   - **(a), recommended:** a credit sale to a SOCIO is bound to a session the way a card sale is. BR-POS-004 (Draft) says: «A cash sale
     received in Caja (EFECTIVO) or by card (TARJETA) … needs an author who holds `cash.operate` now and the author's open cash session
     at the branch it names … and is counted in it; … credit sales … are not counted in any session». Under (a) it adds: a credit sale to
     a SOCIO customer also needs the author's open session and is counted in it, with no effect on the expected cash.
     - The test stays on data the server holds (the segment and the form), never a flag the screen sends.
     - Consequence: every SOCIO credit sale is a till sale and gets the rate, whichever screen issues it. A Ventas credit invoice to a
       SOCIO from someone without an open session is refused. That narrows V231, which allows SOCIO credit on Ventas invoices (L15078).
     - EMPLEADO never buys on credit (`T-AR.md`), so it is unaffected.
   - **(b):** the SOCIO rate on every sale to a SOCIO, Ventas invoices included, with no session needed. This reverses c-65 c for SOCIO.
   - **(c):** no discount on credit (today's test). This differs from V231.
   - **Order under (a):** the binding is built in stage 5, which then merges after T-AR's stage 2 (credit); without (a) the two stages
     merge in either order. 15b (c-93 a, terminals) also revises BR-POS-001/004: the second to merge rebases.

## V231 parity notes
| V231 | Here | Status |
|---|---|---|
| Cost: last purchase, then landed, then typed reference, then synthetic; average if ticked (`getBuys` L24451–24479, L24968) | average and last net purchase side by side; check on the average | R-13 c; landed with 16; no typed or synthetic cost |
| Hard hold below cost or with no cost (`evaluate` L24615–24632) | confirm and mark; no check without stock | R-12 a (c-67 a) |
| Associate test × 0.95 fixed (L24417) | the higher store-segment rate in force | 4-L a |
| `MP-000001`, no year (L6959); reason optional (L25265) | `MP-YYYY-NNNNNN`; reason required + method | BR-NUM-002; 4-K c |
| Batches by Excel (L24652ff.) | by ids, node or search | no Excel (N-3b) |
| Margin rules per path (L6861–6870), editor L25070 | `margin_light_rule` per node | N-3c |
| Cédula with Excel (L25285–25286, L25492) | web-only calculator | N-3d, decision 2 |
| ABC by product, category, family, business line or reference supplier, from sale lines; notes allocated pro rata (L25016, L25326–25358) | the same (main supplier, 12a-2) plus segment; no note allocation until 15d. No brand: neither V231's code nor our product has one | N-3f |
| Margins per family stage target prices into the matrix (L25459–25467) | UC-REP-020 → UC-INV-041's preview | N-3e |
| Margin price net = cost ÷ (1 − m), then × 1.12, ceil (L24411–24416) | one ceil over the integer formula, IVA at today's rate | N-3a |
| Segment rates 0–100 %, `client.approve` (L28540–28546) | 0–50 %, `sale_price.update`, with a reason | R-14 b |
| Souvenirs account per branch (`cuentasRubro` L21487–21492) | node account per branch | R-21 b, provisional |
| Re-check before charging (L19588–19599) | the server refuses (built); the counter re-prices the whole ticket | N-18 a |
| Lines merged per account (`consolidarLineas` L8374ff.) | stored per line, a summary view | N-21 c |
| Cumulative discount sharing (`repartir` L8263–8272) | ours | 4-J a |
| Practice lists, practice till, `PR-` receipts (L24524ff., L19209ff.) | a practice company | N-4 b; F-5 out |
| "Revisar para publicar" at the till (L19446, L25926–25937) | not now | N-17 b later |
