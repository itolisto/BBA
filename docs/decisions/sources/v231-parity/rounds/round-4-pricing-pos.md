# Round 4: pricing and the point of sale (R-12, R-13, R-14, R-21, N-3, N-4, N-17, N-18, N-21, and four smaller points)

Drafted 2026-12-08 for the chat round (plan §4). Answer each point with its id and a letter (for example "R-12 a"). For N-3, answer each
piece in / later / out.

**Sources**
- V231 lines were re-checked by grep on 2026-12-08. The main blocks:
  - the pricing script `astra-price67-script`, L24382–25961;
  - the margin rules `KpiMargenes`, L6861–6870;
  - the price master `MaestroPrecios`, from L6934 (its batch number L6959, its version check L7013);
  - the till `bba-v38-pos-script`, L18944;
  - the store receipt `FacturaTienda`, L8206;
  - the administrative invoice `bba-v29-clientes-script`, L14987;
  - the customers `ClientesAR`, L28040–28581.
- The c-cards are quoted from `v136-parity/decisions-2026-12-07.txt` (the chosen letters are in `answers-2026-12-07.txt`).
- The rules are quoted from `backend/rules/` with their Status.
- What 12d built: `lists/12d.md` (approved 2026-12-07), UC-INV-023..028 (`backend/usecase/UseCase-INV.md` L2241–2760), UC-AUTH-015, and
  BR-SAL-023/024.

**Default.** A point where V231 reverses a user answer or a Confirmed rule keeps ours unless V231 shows a concrete reason. Where only a
Draft rule or one of Claude's own choices is at stake, the recommendation is more open, and the point says which it is.

**Decided elsewhere, cross-referenced here**
- **Numbering:** the batch number `MP-000001` (V231 L6959) has no year, against BR-NUM-002 (Confirmed). This belongs to round 2's R-3.
  The default here is `MP-YYYY-NNNNNN` if N-3b is in.
- **The segment as a customer attribute** (SOCIO, EMPLEADO, PUBLICO, INSTITUCIONAL) is round 5's N-5a, which recommends it **in**.
  R-14 here follows N-5a: it decides the discount per segment, and falls back to today's associate flag only if N-5a is answered
  out. R-14, N-5a, the × 0.95 point (4-L) and BR-INV-026's associate-price test are one decision. Answer them together.
- **Accounts:** R-21 here (the item's sales account per branch) goes with round 5's N-7 (receivables 112010107) and BR-CLI-012.

**Already agreed with V231, not asked**
- Only ADMIN and FIN_GER set prices; CONTADOR only reads them.
  - V231: `canEdit` L24393, `canSee` L24395 and L24396.
  - Ours: c-64 a, `sale_price.update`.
- The price history (V231 "Bitácora", tab L24398) is built: UC-INV-026, BR-INV-025.
- The branch's sale list (V231 "Lista de venta") is built: UC-INV-023.
- A typed price at the till must equal the list. This is unchanged since V136 and already recorded: ours adds the supervisor's
  co-signature (c-41 c, c-66 a).

**Ours stands, not asked**
- Integer cents and basis points (ADR-0005). V231's pricing works in floating point (`net=price=>price/(1+IVA)`, L24399).
- Permissions are checked on the server. V231 checks profile names in the browser (L24393).

---

## R-12. A price below cost, or with no known cost: blocked, with no override

**V231**
- `evaluate` (L24615–24632) holds a row when any of these is true (L24631):
  - the cost is unknown: «Falta costo para comprobar la ganancia.»;
  - the public price net of IVA is below cost: «Precio público por debajo del costo.»;
  - the associate price (× 0.95) net of IVA is below cost: «Precio referencial de asociado por debajo del costo.» Contract services
    are exempt.
- A held row is never published (`change:!reason&&!hold&&…`, L24632). There is no confirmation and no override.
- The check runs in the pricing workbench only, never at sale (as ours).
- The imported catalogue carries only a **synthetic** reference cost (round 6, N-2). So "cost unknown" holds every item with no
  purchase, no opening stock and no typed reference. On a fresh import that is nearly the whole catalogue.

**Ours**
- c-67 **a** (12d): «¿Qué pasa si un precio de venta queda por debajo del costo promedio? -> a) Como el prototipo: avisar y pedir
  confirmación al fijar el precio — Queda anotado en el historial de precios.»
- BR-INV-026 (Draft), as built: «Below the cost at one branch or more, the change is refused with the branches, their prices, their
  costs and net prices, unless the request confirms it; confirmed, it is saved and its history row is marked below cost. … A service and
  a branch without stock are never checked, and the check runs only when a price is set, never at a sale.»
- Setting a good's price also needs `stock_cost.read` (user decision 2026-12-07, BR-INV-026).
- Built: UC-INV-024 E5 and UC-INV-025 E5 (`409 INV_PRICE_BELOW_COST`, `confirmBelowCost`).

**Options**
- **a) Ours stands.** Warn and confirm, and mark the history row. No check without stock.
  - A clearance price (expired or damaged goods) can still be set.
  - New items can be priced before their first purchase.
- **b) V231's hard block.** No below-cost price at all, and no price without a known cost.
  - A sale at a loss is impossible through the list. The supervisor's per-line override (BR-SAL-023) stays the only way.
  - Pricing a freshly imported catalogue waits for purchases or 12f's opening loads.
  - Reverses c-67 a.
- **c) Block, with a second person's override.** A below-cost price needs a co-signature (UC-AUTH-015, a new purpose `PRICE_BELOW_COST`)
  from a `sale_price.update` holder other than the one setting it. An unknown cost is not checked (as a).
  - Adds a second person where c-67 a chose a confirmation.

**Recommendation: a.** c-67 a is the user's answer, and V231 gives no concrete reason against it. A hard block on "unknown cost" would
also stop the import (N-2) from being priced. If the user wants a stronger control, choose c rather than b.

**What it changes**
- a: nothing.
- b: BR-INV-026 rewritten; UC-INV-024/025 E5 drop `confirmBelowCost`; a new refusal for a missing cost. Built code:
  `backend/modules/inventory/src/main/kotlin/com/bbacore/inventory/inv/PricingService.kt`, the `confirmBelowCost` dialog in
  `web/projects/areas/inventory/src/pricing`, and tests TC-INV-024-02 and TC-INV-025-02.
- c: as b, plus a purpose in `auth.api.CoSignPurpose` and an `inventory` implementation (today only `sales` implements one, 12d).

**Flag:** none (a commercial control, not legal).

---

## R-13. The cost a margin is measured against

**V231**
- `getBuys` (L24451–24479) takes, per item code, the latest of two costs:
  - the last net purchase (the line's base without IVA, from any branch): «Última compra neta»;
  - the last import receipt's landed cost: «Última recepción de importación (costo internado)», L24474.
- Without either, `pricingRows` and `practiceRow` (L24511–24597) fall back to:
  - a typed reference cost: «Costo de referencia registrado», L24596;
  - then the simulation cost, which is the catalogue's synthetic column (L7110–7112).
- The stock's weighted average is used only when the user ticks «Usar ponderado si faltan última compra y costo de referencia»
  (L24968, L24514).
- The last purchase is company-wide. The average is per scope.

**Ours**
- BR-INV-001 (**Confirmed**, valuation): «Inventory is valued at moving weighted-average cost …».
- BR-INV-026 (Draft): the price «is compared with the average cost of the product at each branch it applies to and where the product has
  stock (stock value × 1 000 / quantity, BR-INV-001)».
- UC-INV-023 (built): «for `stock_cost.read`, the branch's average cost and the public and associate margins in basis points: (net −
  cost) ÷ net».
- The pricing cost is not the valuation. BR-INV-001 is not at stake. Only the Draft check and the margins' basis are.

**Options**
- **a) Ours stands.** The branch's average cost for the margins and for the below-cost check.
  - This is the cost the sale's cost entry will post (BR-SAL-015).
  - Nothing to show without stock.
- **b) V231's order.** The last net purchase or landed cost; then a typed reference cost; the average only on request.
  - This reacts to supplier price rises at once.
  - It needs a stored "reference cost" per item: a new field, a new rule, and who may type it.
  - The landed cost waits for imports (slice 16).
  - The check could pass a price that sells below the cost actually booked.
- **c) Both shown, the check stays on the average.** The list shows the average and the last net purchase side by side, with the
  purchase's date and supplier. The last purchase is already readable: UC-INV-015 gives each line's base.
  - The below-cost check stays on the branch's average, as c-67 a and BR-INV-026 say; without stock, no check (R-12 a).
  - The landed cost joins when 16 builds imports.
  - No typed reference cost, and never the synthetic column.
- **d) c, with the check on the higher of the two.** This catches a supplier price rise before the average moves. But it shifts the
  basis of c-67 a, whose question names «costo promedio», and it would check an item with a purchase but no stock, against R-12 a's "no
  check without stock". It reverses part of a user answer.

**Recommendation: c.** It keeps the booked cost and the user's c-67 a, and adds what the client's pricing actually uses (V231) as
information beside it. A typed reference cost is left out, because it is an unproven number with no owner. Choose d only if the user
wants the check itself to move.

**What it changes**
- c: UC-INV-023 gains `lastPurchaseCost`, its date and its source; BR-INV-026 is unchanged.
- b and d: BR-INV-026 (Draft) revised as well, and c-67 a's basis with it.
- c also: `inventory` reads `purchasing`'s lines through a new interface, implemented above. `inventory` sits below `purchasing`
  (`backend/CLAUDE.md`, "Needing something from above"); the pattern is `inventory.api.ProductHistory`.
- b also: a new "reference cost" field with its own permission.
- Built code: `PricingService.kt`, `PriceModels.kt`, and the margins tab in `web/projects/areas/inventory/src/pricing`.

**Flag:** none.

---

## R-14. A discount per customer segment replaces the associate discount

**V231**
- Four segments carry a rate:
  - SOCIO, EMPLEADO, PUBLICO, INSTITUCIONAL (L28189);
  - defaults: SOCIO 500 bp, the others 0 (L28192);
  - each from 0 to 100 % (L28540–28542).
- Who and how:
  - the rates are edited only with `client.approve` (L28330, L28539);
  - a change is versioned (L28164–28165);
  - «Se aplicarán a las próximas facturas» (L28336, L28546).
- Where each segment applies, by the table's labels (L28333):
  - INSTITUCIONAL: «Facturación administrativa»;
  - PUBLICO: «Tienda · incluye consumidor final»;
  - the others: «Tienda».
- What the code does:
  - The consumer final counts as PUBLICO (`segmentoVenta`, L28190).
  - The rate applies at the till (`priceList57`, `savings57`, L19027–19029).
  - It also applies on the administrative invoice: a rate above 0 fills the header discount and makes it read-only (L15048–15051).
  - So the code applies every segment's rate on both screens. Institutional customers cannot be picked at the till (`tienda`,
    L28050).

**Ours**
- c-65 **c** (12d): «¿Dónde se aplica el descuento de asociado y cómo se combina con otro descuento? -> c) Solo en la caja — Como el
  prototipo; una factura de Ventas a un asociado no lo recibe.» (Claude had recommended a.)
- c-64 **a**: «Un permiso de precios para ADMIN y FIN_GER — Como el prototipo; los precios base y por escala también pasan a este
  permiso.»
- BR-SAL-024 (Draft), as built:
  - «the rate being the company's (basis points, 0 to 5 000; 500 until the company changes it, by a holder of `sale_price.update`)»;
  - «the associate discount applies only to a sale at the till, a sale counted in a cash session, whose customer is an associate»;
  - «A Ventas invoice to an associate outside a cash session gets none, and an associate sale at the till takes no manual discount on
    top.»
- BR-SAL-006 (Draft): a discount «of one kind: none, manual (above 0, with a supervisor's co-signature, BR-SAL-023) or the
  associate's».

**Options**
- **a) Ours stands.** One associate flag, one company rate from 0 to 50 %, at the till only.
- **b) Segments replace the flag, on V231's own channel labels.**
  - A rate per segment, in bp from 0 to 5 000, set by `sale_price.update` and versioned with a reason (as BR-INV-025).
  - SOCIO and EMPLEADO at the till only, which keeps c-65 c for store customers.
  - INSTITUCIONAL on Ventas invoices only.
  - PUBLICO takes no automatic discount: a discount for everyone is a list price, set through UC-INV-024/025 with its history.
- **c) V231 as the code runs.**
  - Every segment's rate on every screen, PUBLICO and the consumer final included.
  - From 0 to 100 %, set by `client.approve` (COM_GER).
  - This reverses c-65 c and c-64 a. A 100 % rate lets the commercial manager give goods away without a price change on record.

**Recommendation: b** (it follows round 5's N-5a, recommended in; if N-5a is answered out, a). V231 gives a concrete reason to widen
the concept: employees who are not associates, and institutional customers, get rates of their own. It gives none to move the rate away
from the price permission or to allow 100 %. b follows V231's own labels and keeps c-65 c for the till.

**What it changes (b)**
- Rules: BR-SAL-024 rewritten as the segment discount; BR-SAL-006's kind `ASSOCIATE` becomes `SEGMENT`; BR-CLI-004 makes the segment
  the sensitive field in place of `associate`; BR-INV-026's test rate (see 4-L).
- Use cases: UC-INV-027/028 (the settings become one rate per segment), UC-SAL-003, UC-SAL-002.
- Built code and data:
  - `price_setting.associate_discount_bp` (`db/migrations/V20261207120000__inv_sale_price.sql`);
  - `customer.associate` and `customer_associate_ck` (`V20261207140000__cli_customer_associate.sql`);
  - the sale's `discount_kind` and `associate_rate_bp`, and `sale_discount_shape_ck` (`V20261207140200__sal_price_cosignature.sql`);
  - `backend/modules/sales/src/main/kotlin/com/bbacore/sales/sal/SaleService.kt`;
  - the counter's "Ahorro asociado" (`web/projects/areas/sales/src/counter`);
  - the seeds' two associates.

**Flag:** none legal. Whether a discount per DTE line is accepted is already open with the certifier (a-11, BR-SAL-006).

---

## R-21. Store sales credit the item's sales account, and the Souvenirs account depends on the branch

**V231**
- `cuentasRubro` (L21487–21492):
  - Abarrotes always credits 411010101;
  - Souvenirs credits the account of the sale's branch, from `ventasSouvenirPorSede` (L21486). Nine branches map to 411010201 and
    411010203..210. 411010202 «Ventas Souv. Terminal» is mapped to no branch.
- A branch without an active account answers «La sucursal carece de una cuenta de movimiento activa …» (L21492).
- The administrative invoice's line takes the item's account for its branch (`cuentaVentaArticulo:r.a60.sale`, L15111).
- The customer record still defaults a `cuentaVentas` (L15029). The plan's Appendix C says it was "removed"; that is **not shown** in V231: the customer's account is
  simply not used on store or invoice lines.
- Batch billing still credits the customer's sales account, else `CTA.VENTAS` (L16695), which is 411010101 (`MAP41`, L20051).
- **Our own V41 seed chart** already holds the ten branch accounts 411010201..210 under 4110102 «VENTA DE SOUVENIRS»
  (`db/seeds/data/chart_of_accounts_v41.csv` rows 209–218). The official chart is built per branch.

**Ours**
- BR-INV-015 (Draft): «A catalogue node and a product may each name an inventory account, a sales account, a cost-of-sales account …
  The effective account of a product is its own, else its nearest ancestor node's, else its kind's system role's». No clause names a
  branch.
- BR-SAL-014 (Draft): «a credit of each line's base to the customer's own sales account, else the line's item's sales account (its own,
  else its nearest node's, BR-INV-015), else the SALES role's account (the order decided by the user, D3, 2026-12-01)».
- D3 (review 2026-12-01): «A sale line's revenue account: the customer's own, then the item or class, then the role».
- BR-CLI-012 (Draft): «its own sales account the `SALES` role's or one with the same parent (group 4110101)». So a customer's own sales
  account can only be an Abarrotes account. Under D3, a Souvenirs sale to such a customer is credited to Abarrotes revenue.

**Options**
- **a) Ours stands.** One Souvenirs account on the class, with the branch as the line's dimension. The result by dimension
  (UC-REP-002) shows revenue per branch. The chart's other nine branch accounts go unused.
- **b) A sales account per branch on a catalogue node.**
  - A node (in practice the class SO) may name a sales account per branch, overriding its own.
  - The effective sales account becomes: item → node at the sale's branch → node → role.
  - D3 is narrowed so an item line credits the item's account, and the customer's own sales account serves only lines with no item
    account (services, batch billing).
- **c) b without narrowing D3.** The customer's own account still comes first.

**Recommendation: b, provisional until the accountant confirms.** This reverses a Draft rule and an earlier user decision (D3), so it is
asked. The concrete reason: the client's official chart already splits Souvenirs revenue by branch, so a single account cannot match its
books. D3's own consequence (Souvenirs revenue landing in an Abarrotes account) is a further reason.

**What it changes (b)**
- Rules: BR-INV-015 (a node's account per branch; `item_account.update`, ADMIN only), BR-SAL-014 and D3 (precedence), BR-CLI-012
  (the customer's sales account is kept for non-item lines).
- Use cases: UC-INV-012..014 (node accounts) and UC-SAL-003 step 7.
- Built code: `ItemAccountResolver.kt`, `JdbcItemAccounts.kt` (`inventory.api.ItemAccounts.posting` gains the branch), the controlled
  accounts (`ItemControlledAccounts.kt`, BR-TRE-005/007 widen to the new accounts), and the sale's agreement check `sale_entry_agrees`.
- Seeds: the SO class's nine branch accounts, and 411010202's branch, which V231 does not map.
- Round 6's N-2 import takes the class accounts from this answer.

**Flag: accountant.**
- Is revenue per branch kept by account, as the chart has it, or by the branch dimension?
- Which branch is «Terminal» (411010202)?
- Do batch-billing services keep the customer's own account?

---

## N-3. The pricing workbench, piece by piece (each: in / later / out)

V231 grew the pricing script from 7.8 KB to 142 KB (plan §1). Its tabs are at L24398: «Modificar precios», «Cédula de fijación de
precios», «Márgenes por familia», «Bitácora», «Lista de venta», «Rentabilidad ABC». The menu entries are at L14408. The last two tabs are
built. The pieces below are new.

**N-3a. Margin-based pricing.** V231 «Fijar por» a typed price with IVA or a margin on sales. `targetPrice` (L24411–24414) gives
ceil(cost × 1.12 / (1 − m)), and margins must lie between 0 and 99.99 % (L24625). Without a cost: «Ingrese el costo de referencia o
registre una compra» (L24626).
- **Ours:** UC-INV-024/025 take a typed price only.
- **Recommendation: in.** It is a computation on top of UC-INV-024/025, in integer bp, on R-13's cost. It changes no rule.

**N-3b. Batch publishing.**
- V231:
  - choose by item, family, filter, selection or Excel;
  - a preview grid of cost, net sale, gain, margin and price (`priceColumns` L24652, `comparisonRow` L24672);
  - a confirmation, then publish (`guardarMaestro`, L24831);
  - publishing checks the session and the proposal it saw: «Cambió la sesión o la propuesta» (L24838);
  - it checks the version against other users: «Otro usuario cambió el precio de …» (L7013);
  - each publish gets a batch number `MP-` (L6959); no second person.
- **Ours:** one product per request. BR-INV-025 writes one history row per change.
- **Recommendation: in, without Excel for now.**
  - Many UC-INV-024/025 changes in one transaction, each with its own `If-Match` version, all or none.
  - One required reason for the batch (see 4-K).
  - A batch number `MP-YYYY-NNNNNN` (R-3, round 2) on each history row.
  - Excel import of a price sheet comes later, with an xlsx reader.

**N-3c. Margin lights per catalogue path.**
- V231 (`KpiMargenes`, L6861–6870):
  - red below the start, yellow between, green above; default 20 % and 30 % (`inicio:2000, fin:3000`);
  - one rule per path (general, class, family, subfamily), the most specific wins (`resolver`); «Usar regla superior»;
  - edited by `canEdit` and versioned; the editor is at L25070.
- **Ours:** none.
- **Recommendation: in.** A small table of thresholds in bp per catalogue node, with the root as the default, edited with
  `sale_price.update`. The light is computed on read (UC-INV-023). Note that c-115's customer profitability uses lights of 18 % and 10 %:
  those are a separate report's thresholds.

**N-3d. Cédula de fijación / break-even.** V231 takes fixed costs and a variable cost and gives the contribution per unit and the units
needed to cover the fixed costs (L25285–25286). It exports to Excel and imports a sheet of up to 24 MB (L25492, L25498).
- **Ours:** none.
- **Recommendation: later.** It is a calculator with no data of its own. The Excel round trip needs an xlsx library and a file
  decision (ADR-0019's store or the browser).

**N-3e. Margins per family.** V231 applies a target margin per family to a date range's sales, and shows the current and the new
weighted margin, with Excel export (L25454, «Margen objetivo de …»).
- **Ours:** none.
- **Recommendation: later.** It is a report over sales and cost lines, best built with 18's reports after N-3a.

**N-3f. ABC profitability.** By item, family, class, line, brand or segment. Notes are allocated. Rows are classed A, B or C at 80 % and
95 % of the positive gain, plus «Pérdida», «Sin aporte» and «Sin costo» (L25356).
- **Ours:** none.
- **Recommendation: later, with 18 (reports) and after 15d (notes).** The allocation of credit notes needs 15d's notes to exist.

**What N-3 changes**
- In pieces: UC-INV-023 (light and margin method), new use cases (the batch, the light rules).
- Rules: BR-INV-024/025 (the batch), and a new BR-INV for the lights.
- Permissions: `sale_price.update` covers them.
- Built code: `PricingController.kt`, `PricingService.kt`, `web/projects/areas/inventory/src/pricing`.

**Flag:** none.

---

## N-4. Practice mode (prices and the till)

**V231**
- **Practice price lists per branch** with synthetic costs (`practiceClassCosts` L24524, `trainingCost` L24561, `practiceRow` L24592). They are saved
  as «Guardar en prueba» (`practiceApply`, L24699, L25266), and practice files are refused in operation (L25524). Their prices reach
  operation only after saving: «Guarde la simulación antes de pasar sus precios a operación» (L25911).
- **The «Caja de prueba»** (button L19097, `startTrial` L19209–19220):
  - its own shift, and 10 units of each good (`startingTrialUnits=10`, L19125; `trialSold`, L19134);
  - receipts numbered `PR-<id>` (`FacturaTienda.modelo`, L8278; list L19206);
  - practice credit charges per customer (L28254);
  - nothing posted (L19578: «El cobro y la salida de unidades quedarán en la caja de prueba»).
- **The client plans server endpoints for it:** when a server is configured, the practice screens call `/caja-prueba` (L19351),
  `/facturas-prueba` (L7085), `/inventario-prueba` (L7082) and `/cargos-clientes-prueba` (L19687).

**Ours:** none. Our tenancy already gives an isolated company per tenant (ADR-0004): the demo companies, and the Asociación seeded in 23a
(c-58 b).

**Options**
- **a) In, as a mode.** Practice lists, a practice till, practice stock and receipts in the operating company, kept out of the books.
  - Every reader (books, stock, the aging) must filter practice rows forever.
  - A practice price promoted to operation is a cross-mode write.
- **b) Out as a mode. A practice company instead.** A training tenant is seeded with the same catalogue structure and demo stock.
  Cashiers and price managers train there with the real screens. A price is published in the real company through UC-INV-024/025 or
  N-3b.
- **c) Later.** Decide after go-live training needs are known.

**Recommendation: b.** It gives the same training with no practice rows mixed into a company's books, and no new code beyond a seed. Only
"promote a practice price to operation" is lost: the price manager publishes it through N-3b.

**What it changes:** b needs a seed for a training company (`db/seeds/`), in the style of 23a's Asociación seed. a needs a new slice
touching inventory, sales, the POS and every report.

**Flag:** none.

---

## N-17. The price button at the till ("Revisar para publicar")

**V231**
- At the till, a product row shows «Revisar para publicar» (L19446–19447) only when all of these hold:
  - the user may open «Modificar precios» (`PRICE67.allowed('priceMatrix67')`, which is ADMIN, FIN_GER or GERENTE);
  - it is not the practice till, and the item is not blocked;
  - the item has no price at that branch, or it sells at the general list, or a saved simulation differs.
- `gestionarPrecio` (L19068–19071) calls `PRICE67.editarDesdeCaja` (L25926–25937). That function:
  - returns unless `canEdit()`;
  - opens the workbench on the branch's own list, or the general list;
  - pre-fills the price.
- Publishing then goes through the normal workbench, for the whole list.
- **It is not a per-sale override.** It is a price manager's shortcut into list publishing, so it does not reverse c-66 a.

**Ours**
- c-66 **a**: «En el momento, con el usuario del supervisor — El supervisor escribe su usuario y contraseña en la pantalla de quien vende;
  la venta sigue y queda quién autorizó y por qué.»
- BR-SAL-023 (Draft, built): a line priced off its list carries a supervisor's co-signature.
- A list price is set only through UC-INV-024/025 (`sale_price.update`).

**Options**
- **a) Not ported.** The price manager uses «Fijación de precios».
- **b) A shortcut.** For a `sale_price.update` holder, the counter's product row offers a button (proposed label "Fijar precio en esta sucursal"). It opens
  UC-INV-024's dialog for that product and branch, with the reason and the below-cost confirmation. No new rule.
- **c) b, and drop the per-line override.** Prices would change at the till only by publishing.
  - This reverses c-66 a. V231 gives no reason for it: V231 never had a per-line override.

**Recommendation: b, later** (web only, small). c-66 a stands.

**What it changes (b):** `web/projects/areas/sales/src/counter` (a button behind the permission). The dialog is reused from
`web/projects/areas/inventory/src/pricing`.

**Flag:** none.

---

## N-18. The till checks prices again before charging

**V231** (L19588–19599)
- Before charging, the till takes a fingerprint of the ticket: branch, user, customer and its revision, rate, condition, method, amounts,
  and lines with code, quantity and price (`firma`, L19588).
- It reloads customers and prices (`ClientesAR.cargar`, `MaestroPrecios.actualizar`).
- It refuses in three cases:
  - the customer's condition changed: «Revise la condición vigente del cliente.»;
  - the ticket changed: «El ticket cambió. Revise el total.»;
  - a price changed: «El maestro actualizó el precio. Revise el nuevo total antes de cobrar.» The lines are re-priced and the cashier
    sees the new total.
- With a server, it asks for a quote with the price versions (`MaestroPrecios.cotizar`, L19598).

**Ours (built)**
- UC-SAL-003 resolves the list price on the server at issue (BR-INV-024).
- A line whose price differs from the list without a co-signature is refused: `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `lineNo` and
  `listPrice` (BR-SAL-023).
- A co-signed line whose list moved answers `409 SAL_LIST_PRICE_CHANGED`.
- The customer's status, credit and segment are checked under its lock.
- So the server already refuses a stale price. What is missing is the till's handling of that refusal.

**Options**
- **a) In, web only.** On `SAL_PRICE_COSIGNATURE_REQUIRED` caused by a moved list (no proof sent, and the sent price equals the list
  price the screen showed), the counter re-prices the line to `listPrice` and asks the cashier to confirm the new total. Optionally,
  before «Cobrar», it re-reads the branch's list prices for the ticket.
- **b) In, with a new code.** The server tells "the list moved" from "a price typed off the list" with its own code
  (`SAL_LIST_PRICE_STALE`).
- **c) Out.** The cashier reads the refusal and fixes the line.

**Recommendation: a.** The server already enforces it, so a stays in the web. Choose b only if the web cannot tell the two cases apart
reliably; it can, because it knows whether the cashier typed the price.

**What it changes (a):** `web/projects/areas/sales/src/counter` and `sale-rules.ts`, and an e2e under UC-SAL-003.

**Flag:** none.

---

## N-21. Sale and cost lines merged per account in the entry

**V231**
- `FacturaTienda.consolidarLineas` (L8374ff.) merges an entry's lines by account, side, dimensions and partner.
- `crearPartida` applies it to every VENTAS and COSTO_VENTAS entry (L10846).
- A ticket of 30 items posts one credit per account and branch, and one cost and one inventory line per account.

**Ours**
- BR-SAL-014 (Draft): «a credit of each line's base to … the line's item's sales account».
- BR-SAL-015 (Draft): «for each product line whose stock exit took a value above zero at the average cost (BR-INV-001), in line order, a
  debit of that value to the item's cost account … and a credit of the same value to the inventory account fixed on its product».
- Built with slice 12b. The database's `sale_entry_agrees` checks each line against its sale line.
- 15d's returned goods (c-99 b) reverse a line's own cost.

**Options**
- **a) Ours stands.** One entry line per sale line. Every line ties to its document line, voids mirror line by line, and a returned
  line's cost is found on its own line.
- **b) V231.** Merged lines. `sale_entry_agrees`, the void's mirror and c-99 b's per-line cost reversal would all be rewritten against
  sums.
- **c) Stored per line, shown merged.** The entry's page and its print offer a summary view (proposed label "Resumir por cuenta"), grouping lines by account, side and
  dimensions. The stored entry is unchanged.

**Recommendation: c.** V231 shows a readability need, not an accounting one. Storing per line keeps the agreement check and the
returns' cost exact.

**What it changes (c):** web only, on the entry's page (UC-JRN-003) and its print. Nothing in `sales` or the database.

**Flag:** none.

---

## 4-J. How a discount is shared among a sale's lines (BR-SAL-006)

**V231**
- `FacturaTienda.repartir` (L8263–8272) shares the discount cumulatively, half up:
  - line n's share = round(discount × (sum of gross up to n) / subtotal) − (shares before n), in integer arithmetic.
  - The base is shared the same way from the document's base, which is one IVA split of the total.
- The document-level IVA split is already a recorded difference (bucket 2, BR-SAL-005).

**Ours**
- BR-SAL-006 (Draft): «… shared among the lines in proportion to their amounts, each share rounded half up, the difference to the
  discount on the line with the largest amount (the first of equals), and no line's share above its amount.»
- The sharing is the design of increment 7b-1 (Claude's choice, Draft).
- BR-SAL-005 (**Confirmed**): each line's net is split into base and IVA per line.

**Options**
- **a) Ours stands.** As built, and as the quotes copy (15a).
- **b) V231's cumulative method for the discount only.** The base and IVA stay per line (BR-SAL-005 is Confirmed). Each line's share can
  differ from ours by a cent, and the DTE lines change by that cent.

**Recommendation: a.** Both methods total exactly. Switching changes built sales, quotes and their tests for no difference a customer or
the accountant would see. V231's base sharing is ruled out by BR-SAL-005 anyway.

**What it changes:** a: nothing. b: `SaleMoney.kt` (`backend/modules/sales/.../sal/`), the quote's copy (`quote/QuoteService.kt`), and
the web's `sale-rules.ts` and `quote-rules.ts`.

**Flag:** none.

---

## 4-K. The reason for a price change (BR-INV-024)

**V231**
- The batch publish offers «Motivo (opcional)», up to 160 characters (L25265).
- The history records the method or rule beside the reason («Regla / motivo», L25238; «Método / motivo», L25313; the Excel log columns
  «Regla» and «Motivo», L25576).

**Ours**
- BR-INV-024 (Draft): «Only a holder of `sale_price.update` sets prices … and always with a reason of 5 to 200 characters, except the
  first prices a product's creation names.»
- c-64 a; built: UC-INV-024 E2, UC-INV-025 E2.

**Options**
- **a) Ours stands.** A reason is required, 5 to 200 characters. With N-3b, one reason serves the whole batch.
- **b) V231.** The reason is optional.
- **c) a, plus the method recorded.** The history row also stores how the price was set: typed, or a margin of m % on a cost of a given
  source (R-13). That is shown as V231's «Regla».

**Recommendation: c.** The user's c-64 a history is kept with its reason. The method costs one column and answers "why this price" in
V231's own terms.

**What it changes (c):** BR-INV-025 (Draft) gains the method; `product_price_change` gains a column (`V20261207120000__inv_sale_price.sql`
is followed by a new migration); UC-INV-026 shows it.

**Flag:** none.

---

## 4-L. V231's fixed × 0.95 against its own segment rate

**V231**
- The pricing workbench tests the associate price as `member=price=>Math.round(price*.95)` (L24417). The hold uses it (L24631), and so
  does the price sheet's Excel formula (`ROUND(N*0.95,2)`, L25819).
- The till and the invoice use the SOCIO segment's rate, which is 500 bp by default and editable from 0 to 100 % (L28192, L28540–28546).
- If the rate changes, V231 checks one price and charges another. It is inconsistent inside V231.

**Ours**
- BR-INV-026 (Draft): «The associate price is round half up(price × (10 000 − rate) / 10 000) at the company's rate (BR-SAL-024)». It
  reads the same `price_setting` the sale uses, so it is consistent today.

**Options**
- **a) Ours stands.** The test uses the rate in force. With R-14 b, it uses the highest automatic rate a store segment can receive at
  that branch (SOCIO or EMPLEADO), which is the lowest price the till can charge without a supervisor.
- **b) Test the public price only.** No associate test. A segment discount may then sell below cost unseen.
- **c) V231's fixed 5 %.** It drifts from the charged rate.

**Recommendation: a.** It is the only option where the price tested equals a price charged.

**What it changes (a, with R-14 b):** BR-INV-026's statement (which rate) and `PricingService.kt`.

**Flag:** none.

---

## Summary of recommendations

| Point | Recommendation | Reverses |
|---|---|---|
| R-12 hard block | a (ours: confirm and mark) | — |
| R-13 cost basis | c (average and last purchase shown, the check stays on the average) | — (d would shift c-67 a's basis) |
| R-14 segment discount | b, following N-5a (a if N-5a is out) | c-65 c only for INSTITUCIONAL on invoices; Draft BR-SAL-024 |
| R-21 sales account per branch | b, provisional, accountant | D3, Draft BR-INV-015, BR-SAL-014 |
| N-3a margin pricing | in | — |
| N-3b batch publishing | in (no Excel yet) | — |
| N-3c margin lights | in | — |
| N-3d cédula / break-even | later | — |
| N-3e margins per family | later (with 18) | — |
| N-3f ABC | later (with 18, after 15d) | — |
| N-4 practice mode | b (a practice company, not a mode) | — |
| N-17 till price button | b, later (shortcut only; c-66 a stands) | — |
| N-18 re-price before charging | a (web only) | — |
| N-21 merged lines | c (stored per line, shown merged) | — |
| 4-J discount sharing | a (ours) | — |
| 4-K price reason | c (required, plus the method) | — |
| 4-L × 0.95 | a (the rate in force) | — |
