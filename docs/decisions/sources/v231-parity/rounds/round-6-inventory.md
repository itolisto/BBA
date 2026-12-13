# Round 6: inventory (R-11, N-1, N-2, N-20, BR-INV-017, and the relation to 12f)

Drafted 2026-12-08 for the chat round (plan §4). Answer each point with its id and a letter. N-1 and N-2 have numbered sub-points;
answer the ones you want to change, and the rest follow the recommendation.

**Sources**
- V231 lines were re-checked by grep on 2026-12-08:
  - the stock adjustments `AjustesASTRA`, L27550–27981;
  - the inventory screens `astra-inv60-js`, L21453;
  - the catalogue loader `ensureCatalog177`, L21466;
  - the catalogue store `CatalogStorage177`, L7092;
  - the catalogue data, `astraCatalogSource177` on L6.
- The catalogue counts below were computed by a script over L6 that printed counts only.
- The c-cards are quoted from `v136-parity/decisions-2026-12-07.txt`, with the option texts from `v136-parity/drafts/*.json`.
- 12f is `v136-parity/lists/12f.md` (approved 2026-12-07; stage 1 is being built in lane L5).

**Privacy and data**
- The catalogue on L6 is the client's real item master: 2,641 rows, 21 columns, cut 2026-12-03 from «MAESTRO DE INVENTARIOS ASTRA.xlsx»
  (L21476).
- This file gives counts only. No item name, code or cost is copied.

**Default.** A point where V231 reverses a user answer or a Confirmed rule keeps ours unless V231 shows a concrete reason.

**Cross-references**
- **Numbering:** `AJI-000001` (L27680) has no year, against BR-NUM-002 (Confirmed). That is round 2's R-3. The default here is
  `AJI-YYYY-NNNNNN`.
- **The Souvenirs sales account per branch** is round 4's R-21. The import (N-2) takes the class accounts from that answer.
- **The pricing of imported items** is round 4: N-3 for the workbench, R-12 for the below-cost check (the synthetic cost must not feed
  it).

**Points for the accountant** (plan §4): R-11 (the adjustment accounts, c-53) and N-20 (gift certificates and vouchers). Each is built
provisional on the user's word, or sent as a card a-77 onward.

---

## R-11. The account an adjustment's difference posts to

**V231**
- `post` (L27638–27659) debits or credits each side on the item's inventory account. The difference goes to **the item's
  cost-of-sales account**, on the larger side's item (L27650–27655):
  - an entry (regalía, sobrante): Dr inventory, Cr the item's cost of sales (511010101 Abarrotes, 511010201 Souvenirs);
  - an exit (vencido, dañado, faltante): Dr the item's cost of sales, Cr inventory;
  - a «Cambio con proveedor»: Dr inventory in, Cr inventory out, the difference to the larger side's cost account.
- `plan` requires the cost account to be of type COSTO (L27620).
- The entry is class `AJ`, origin `AJUSTE_INVENTARIO` (L27657–27658).

**Ours**
- c-53 **a**: «¿Qué código lleva la cuenta «Ajuste de inventario de mermas y regalías», como valor provisional? -> a) Valor provisional
  propuesto: 612010160 «Ajuste de inventario de mermas y regalías (provisional)» — Subcuenta propia bajo 6120101 «GASTOS DE OPERACIÓN»,
  nombrada por un rol nuevo del sistema; recibe faltantes y sobrantes.»
- The card's facts:
  - a-30 (answered 02/12/2026) named «una sola cuenta, que no existe en el catálogo V41»;
  - «En la familia 6 la merma es gasto de operación y no toca la utilidad bruta; en la familia 5 forma parte del costo y baja la utilidad
    bruta»;
  - ««Regalías» se lee como producto entregado sin cobro; si quiere decir otra cosa, el contador lo aclara.»
- The card's option b was 511010102 under «COSTOS DE ABARROTES» (cost of sales). The user chose a.

**What V231 adds to the question**
- V231's «Regalía de proveedor» is goods **received** free from a supplier (an entry, L27551, L27553).
- The c-53 card read «regalías» as goods **given away** without charge.
- These are different events. c-53 a's single account was chosen on the second reading.

**Options**
- **a) c-53 a stands for everything.** Every difference goes to 612010160 through its new system role, family 6: losses debit it,
  overages and supplier gifts credit it. Gross margin per business line is untouched.
- **b) V231.** The item's cost-of-sales account, family 5. Shrinkage lowers the gross margin of the item's business line. This reverses
  c-53 a.
- **c) By reason.**
  - Vencido, dañado, faltante and sobrante go to 612010160 (c-53 a).
  - A supplier's gift (regalía) and a supplier exchange's difference (cambio) go to the item's cost of sales, since both are about what
    the goods cost (V231).

**Recommendation: a, provisional, and a card for the accountant asking about c.** c-53 a is the user's answer and V231 gives no concrete
reason against it for shrinkage. Only the meaning of «regalía» is open, and that is the accountant's call.

**What it changes**
- a: as planned for slice 17. A system role names 612010160 (BR-COA-007), which is added to the chart marked provisional.
- b or c: the same role is not needed, or is needed only for shrinkage; the adjustment's posting rule names the item's cost account
  (BR-INV-015).

**Flag: accountant.** Does «Ajuste de inventario de mermas y regalías» (a-30) take supplier gifts received, or only goods given away?
Where do a supplier gift and an exchange's difference go?

---

## N-1. Stock adjustments with an approval

**Why it is asked now**
- The V136 plan left adjustments out: «So every N in section 2 is now P …, except stock adjustments and physical counts (V136 has none;
  not asked)» (§5b; section 2: «Stock adjustments, physical counts | N (V136 has none)»).
- Slice 17 carries the neighbours: «internal consumption, shrinkage (when coded) …» (plan §5, row 17).
- V231 now has adjustments.

**V231** (`AjustesASTRA`, L27550–27981)
- **Reasons** (L27551–27555):
  - in: «Regalía de proveedor», «Sobrante de conteo»;
  - out: «Producto vencido», «Producto dañado», «Faltante de conteo»;
  - both: «Cambio con proveedor».
  A supplier is required for regalía and cambio (L27611). A count reference is required for sobrante and faltante: «Indique la
  referencia del conteo» (L27612).
- **Who** (L27562–27566):
  - requests: CAJERO, ADMIN, COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, FIN_GER;
  - authorises: ADMIN, COMPRAS_REV, LOG_GER, FIN_GER, never the requester;
  - the demo master self-approves (bucket 1, not ported);
  - a rejection needs a reason (L27694, L27820).
- **Checks** (`plan`, L27605–27637). They run at the request and again at the approval (L27692):
  - a date not after today, in an open period (L27575–27578);
  - an active branch;
  - an enabled good, not blocked (L27569);
  - a quantity above 0;
  - the inventory account ACTIVO and the cost account COSTO;
  - **no later movement of the item at that branch** (L27622);
  - an outflow not above stock, valued at the average (L27625–27626);
  - an inflow at a typed unit cost (4 decimals, pre-filled from the last entry), with a value above 0 (L27628–27630).
- **States and posting:**
  - Pendiente → Aplicado or Rechazado;
  - number `AJI-000001` (L27680);
  - stock moves only on approval, dated **the request's date** (L27643–27644), as `AJUSTE_ENTRADA` / `AJUSTE_SALIDA`;
  - request, stock and entry in one commit (L27663);
  - cost centre CC-03 fixed, the item's business line (L27634).

**Ours**
- Nothing built.
- c-105 **b** (17): «¿El consumo interno necesita la autorización de otra persona? -> b) Otra persona lo autoriza — Como un traslado:
  solicitud y autorización; sale al autorizar.»
- c-24 c (internal consumption): «se registra, con la cuenta que se elija al registrar, sin cuenta predeterminada» (quoted in c-105's
  card).
- BR-INV-005 (**Confirmed**, the transfer): «authorised by a person other than its requester (BR-APR-002); on authorisation it moves the
  stock …».
- BR-INV-009 (**Confirmed**): «A stock movement is never dated before the last movement of its product and branch».
- BR-INV-001 (**Confirmed**): an outflow at the average cost.
- BR-DIM-002: the server fills no dimension.

**Sub-points** (recommendation first)

1. **In or out.** Recommend **in, merged with slice 17's shrinkage (a-30) and internal consumption (c-105 b)**. That makes one document,
   «Ajuste de inventario», with V231's six reasons plus «Consumo interno». Internal consumption takes the account chosen when it is
   recorded (c-24 c) and needs the «consumo» flag (BR-INV-017). The other reasons follow R-11.
   - Alternatives: later; or out, with only 17's two kinds.
2. **Approval.** Recommend **another person, through the approval engine as a transfer is** (a new subject STOCK_ADJUSTMENT, ADR-0017
   amendment, its plan in `ApprovalPlans`).
   - Codes `stock_adjustment.create` and `stock_adjustment.approve`, granted on V231's lists. CAJERO requests (damaged goods are found at
     the store); COMPRAS_REV, LOG_GER, FIN_GER and ADMIN authorise.
   - A rejection needs a reason.
   - Alternative: approval only above an amount.
3. **The date, and "no later movement".** V231's check is already ours: BR-INV-009 (Confirmed, a database trigger). The real choice is
   which date the stock moves on.
   - **(a) the authorisation's business date, as a transfer** (BR-INV-005, UC-INV-010 A1). It never fails BR-INV-009. The count date
     stays on the document as a reference, and a count's difference is a quantity, so later sales do not distort it.
   - **(b) the request's date, as V231.** The approval is refused whenever the item moved since the request, which at a busy store is
     most of the time.
   - Recommend **a**.
4. **Values.**
   - An outflow at the average cost (BR-INV-001).
   - An inflow at a line value in cents, pre-filled from the branch's average cost, or the last net purchase without stock, and editable.
     This matches 12f decision 4 (a line's total value). V231's 4-decimal unit cost is not taken.
5. **Numbering and entry type.**
   - `AJI-YYYY-NNNNNN` (BR-NUM-002; round 2's R-3).
   - The entry type: since 12e, AJ is one of the manual types (BR-NUM-001: «a manual entry is DI (diario), AJ (ajuste) or AP
     (apertura), as the person posting it chooses»). But 12f already posts its opening loads, a module's document, as type AP with
     the new origin `INVENTORY` (`lists/12f.md`, "BR-NUM-001 … origin `INVENTORY` posts AP for `STOCK_OPENING`"). Recommend the same
     pattern: type **AJ**, origin `INVENTORY`, document `STOCK_ADJUSTMENT`, as V231 posts it (`documentClass:'AJ'`, L27657). A type of
     its own would need a code that collides with neither the journal's types nor the document series (round 2's R-3).
6. **Dimensions.** The request names its branch and an optional cost centre, as 12f does. The business line is the item's (BR-DIM-002).
   V231's fixed CC-03 is not ported.
7. **Physical counts.** Out for now. Sobrante and faltante carry a count reference as text, as in V231.

**What it changes**
- New use cases: list, request, authorise, reject, see. Ids come from the orchestrator in T-INV's range.
- New rules: the adjustment, its approval, its posting. Revised: BR-INV-012 (an adjustment after a purchase blocks its void, as any
  other document's movement does) and 12f's BR-INV-022 (a later adjustment blocks an opening load's void; already so in 12f).
- ADR-0016 (inventory as a posting caller, which 12f adds) and ADR-0017 (a new subject).
- `stock_movement` kinds `AJUSTE_ENTRADA` and `AJUSTE_SALIDA` (`V20261121120100__inv_stock.sql` and its successors), and a system role
  for 612010160 (R-11).
- The menu: a new entry under Inventarios (proposed label "Ajustes de inventario").
- Slice 17's list shrinks to purchase reports, SAT and IDP.

**Flag:** accountant through R-11 only.

---

## N-2. Importing the client's item master (2,641 items)

**V231** (counts by script over L6; loader L21466–21477; product shape L7114–7119)
- **Rows:** 2,641, 21 columns. No duplicate internal codes. No barcode is shared by two items. The barcode differs from the internal
  code on 1,097 rows.
- **Classes:** SO 1,504, AB 1,077, RE 43, SV 17.
- **Families and subfamilies:** 26 family names over 27 class–family pairs (one name sits in two classes), and 127 subfamilies. Both are
  **names only**, with no codes, of up to 27 and 39 characters.
- **Kind:** PRODUCTO 2,609, SERVICIO 17, **blank 15** (N-20). A blank kind loads as PRODUCTO (L7116).
- **Load status:**

  | Status | Rows | By class |
  |---|---|---|
  | APTO PROPUESTO | 2,327 | — |
  | REVISAR | 247 | AB 170, SO 77 |
  | REVISAR ANTES DE CARGAR | 45 | SO 21, SV 17, AB 7 |
  | NO ACTIVAR | 22 | SO 12, AB 10 |

  The last two (67 rows) are blocked (`admiteCompra`, L7114): SO 33, AB 17, SV 17. So all 17 services and all 15 kindless items are
  blocked.
- **Accounts per row:**
  - every AB row: inventory 113010201, cost 511010101, sales 411010101;
  - SO: 113010101 and 511010201, with no sales account (per branch, round 4's R-21), on 1,489 rows; 15 rows have none;
  - RE: inventory 113020101 only;
  - SV: none.
- **Prices and costs:**
  - column 17 is one source price, which V231 labels «no autorizado como precio vigente» (L21479);
  - column 20 is a **synthetic** reference cost (at most 8 distinct values per subfamily), used only for simulation:
    price = cost / 0.75 × 1.12 (L7110–7112).
- **Stock and units:**
  - column 12 is reported stock at warehouse 1, Souvenirs only: 275 non-zero items, 2,867 units, which V231 labels «por validar» (L21479), with no value;
  - 20 rows have a blank unit.
- **Loading** (L21466–21477):
  - adds missing rows and refuses duplicates;
  - marks earlier items as «anterior»;
  - every new item: minimum 0, price 0, for sale **off**, for purchase on unless blocked (L7116–7119);
  - blocked items cannot be enabled (L21543), cannot take an opening (L21548), and need valid accounts before sale (L21546);
  - browser storage only.

**Ours**
- No item import. Items are typed one by one (UC-INV-004).
- BR-INV-014 (Draft): «A node has a code of 1 to 6 capital letters or digits, unique among the nodes of its parent …, a name of 1 to 100
  characters … its code, its parent and its level never change.»
- BR-INV-010 (**Confirmed**): «A product's code never changes».
- BR-INV-015 (Draft): accounts on a node or a product, inherited.
- BR-INV-018 (Draft): a generated code `CLASS-FAMILY-NNNNN` when none is typed. Imported items keep their own.

**Sub-points** (recommendation first)

1. **In, later or out.** Recommend **in, as a slice of its own** (proposed "12g item import") in T-INV, before go-live. 2,641 items cannot
   be typed.
2. **Shape.** The browser reads the file (XLSX or CSV) and sends JSON rows in chunks of at most 499 (as 12f's 1–499 lines), each chunk synchronous and all or
   nothing. Unknown values, duplicates and blocked rows are shown before sending. This is the pattern of 12f's CSV and the DTE import
   (UC-INT-002). There is no asynchronous job, so no ADR is needed (plan §3, "an asynchronous job? Check ADR need").
3. **Load statuses.**
   - APTO PROPUESTO (2,327) and REVISAR (247) are imported. A REVISAR row carries its review note in a field of its own.
   - The 67 blocked rows (REVISAR ANTES DE CARGAR, NO ACTIVAR) are **skipped**, and loaded in a later file once the client resolves
     them.
   - Alternative: import them inactive. Ours has no "blocked" state, and an inactive product cannot be requested (BR-INV-010).
4. **Codes for class, family and subfamily.**
   - The classes have codes (AB, SO, RE, SV); our seeds have V136's five. Families and subfamilies have names only.
   - Recommend: the file carries a code column per level, 1 to 6 characters (BR-INV-014). For this file, Claude proposes a code table
     (abbreviations, unique per parent) for the client to confirm, and the import creates the missing nodes.
   - Alternative: generate codes automatically. Codes never change (BR-INV-014), so a bad generated code stays for good.
5. **Costs.** **Never import column 20**, the synthetic cost, and never column 17, the unauthorised price. Items start «Sin precio» (0)
   and are priced through round 4's N-3. Their cost comes from 12f's opening load or a purchase.
6. **Accounts.** Set them on the class nodes, not on each item. AB, SO and RE take the file's accounts; SO's sales account follows R-21;
   SV has none. This needs `item_account.update` (ADMIN).
7. **Units.** A blank or unknown unit is shown before sending and corrected in the file.
8. **Existing items.** Create only. A code that already exists is reported and skipped, never overwritten.
9. **Whether the demo may be seeded from it.**
   - **(a) No.** The demo keeps synthetic items. The import is tested with a synthetic file of the same shape.
   - **(b) Structure only.** The class, family and subfamily tree, with the confirmed codes, seeds the demo. Items stay synthetic.
   - **(c) Rows**, without costs or stock.
   - Recommend **b**. The demo runs on a reachable AWS host (ADR-0022), and the client's item rows would be on it; the tree alone
     carries no item. `CLAUDE.md` today keeps catalogue rows out of every file and leaves seeding to the user's decision in this very
     point (V231 round 6, N-2), so c stays open: it is the user's call.

**What it changes**
- New use cases: the import, and a preview of a chunk if the server checks codes. Permissions: `product.create` with
  `item_class.create` (LOG_GER, ADMIN); accounts with `item_account.update` (ADMIN).
- New rule: the import. No Confirmed rule changes.
- Built code: `ProductService.kt` and `ItemClassService.kt` (`backend/modules/inventory/src/main/kotlin/com/bbacore/inventory/inv/`),
  and the catalogue screens (`web/projects/areas/inventory/src/catalogue`, `products`).

**Flag:** none legal. Sub-point 9 is a data-handling decision for the user.

---

## N-20. The 15 items with no kind: gift certificates and vouchers

**V231**
- 15 rows have a blank kind, all in class SO, in two subfamilies: 8 gift-certificate rows and 7 voucher rows.
- All 15 are «REVISAR ANTES DE CARGAR» (blocked) and name no account.
- V231's item note for a blank kind reads «Tipo provisional: bien. Requiere definir el tratamiento contable.» (L21479).
- V231 loads a blank kind as PRODUCTO (L7116).
- Its practice mode reads a face value from the name (`practiceFaceValue`, L24556).

**Ours**
- BR-INV-003 (Draft): «A product of type SERVICIO never moves stock and has zero inventory value.»
- BR-INV-010 (**Confirmed**): the kind changes only while the product has no history.
- BR-INV-015 (Draft): a sales account must be of family 4 (income).

**Options**
- **a) Out of the import** (they are blocked anyway, N-2 sub-point 3) until the accountant defines the treatment.
- **b) As SERVICIO items** whose «sales» account is a liability. This breaks BR-INV-015 (family 4 only), and redemption is not modelled.
- **c) A document of their own, later.** Issuing a certificate credits a liability (deferred income). Redeeming it at the till is a form
  of payment that clears the liability, and the goods are sold then.

**Recommendation: a now, c as the likely design, with a card for the accountant.** A certificate sold is not yet a sale of goods. How it
posts, and when its IVA arises, is not ours to guess.

**What it changes:** a: nothing. c: a later slice touching `sales` (POS payment forms, BR-POS-003) and a liability role (BR-COA-007).

**Flag: accountant (and legal for IVA).**
1. How is a gift certificate or voucher sold and redeemed in the books?
2. When is IVA due on it?
3. Is a company voucher given to employees a wage payment in kind?

---

## 6-D. BR-INV-017: imported items start not for sale

**V231:** every imported item starts with sale off and purchase on unless blocked (L7119). Sale or purchase cannot be enabled on a
blocked item (L21543), and sale needs valid accounts (L21546).

**Ours**
- BR-INV-017 (Draft): «By default a PRODUCTO is for purchase and for sale and not for consumption».
- A sale at price 0 is refused (UC-SAL-003, TC-SAL-003-13: `unitPrice` 0), and an unpriced item's list price is 0, «Sin precio»
  (BR-INV-024).
- Accounts always resolve through the system roles, so "valid accounts" is never in doubt.

**Options**
- **a) The import uses the defaults** (for sale). Unpriced items still cannot be sold.
- **b) The import sets sale off.** The price manager or LOG_GER turns it on after pricing (`product.update`). No rule changes; it is an
  import default.
- **c) A new rule:** "for sale" needs a list price above 0 somewhere.

**Recommendation: b.** It mirrors V231, keeps half-configured items out of the pickers (UC-INV-001's filters), and changes no rule.

**What it changes (b):** the import's defaults only. c would revise BR-INV-017 and UC-INV-005.

**Flag:** none.

---

## 6-E. The relation to 12f (opening stock)

**12f as approved:** «a load for one branch, with several lines typed or taken from a CSV (c-70 b). Each item in it has no movements at
that branch.» Under BR-INV-021 (12f's, not yet in the registry) each line is «an active `PRODUCTO` … with a quantity and a value above zero». The CSV's columns are
`codigo`, `cantidad`, `valor`.

**V231**
- An opening is refused for a blocked item (L21548). Under N-2's sub-point 3 those rows are never imported, so nothing is needed.
- The file's reported stock (column 12) is Souvenirs only and has **no value**. 12f needs a value above 0 per line, and the synthetic
  cost must never supply it.

**Recommendation (no letter needed unless you object)**
- 12f proceeds unchanged. Its stage 1 is not touched by V231 (plan §1).
- The go-live order per branch:
  1. the item import (N-2);
  2. the class accounts (R-21);
  3. the prices (N-3);
  4. the opening loads (12f), with quantities counted and values from the client's own costed inventory, never column 20.
- Column 12 may pre-fill the quantities of a Souvenirs load as a draft «por validar». The value is typed.
- Adjustments (N-1) after an opening block that load's void (12f's BR-INV-022 says so).
- The import and 12f are both T-INV's (the `inventory` module) and run one after the other.

**Flag:** none.

---

## Summary of recommendations

| Point | Recommendation | Reverses |
|---|---|---|
| R-11 adjustment accounts | a (c-53 a, 612010160), provisional; accountant on «regalía» and «cambio» | — |
| N-1.1 adjustments in/out | in, merged with 17's shrinkage and internal consumption | V136 plan §5b's "not asked" |
| N-1.2 approval | another person, through the engine, as a transfer | — |
| N-1.3 the date | the authorisation's date (BR-INV-009 already holds) | — |
| N-1.4 values | out at average; in at a line value pre-filled from the average | — |
| N-1.5 number and type | `AJI-YYYY-NNNNNN` (R-3); entry type AJ with origin `INVENTORY`, as 12f's AP | — |
| N-1.6 dimensions | the request's; no fixed CC-03 | — |
| N-1.7 physical counts | out for now | — |
| N-2.1 item import | in, slice "12g", before go-live | — |
| N-2.2 shape | browser-read, chunks of ≤ 499, synchronous, no ADR | — |
| N-2.3 statuses | import APTO and REVISAR; skip the 67 blocked | — |
| N-2.4 node codes | a code column per level; Claude proposes, the client confirms | — |
| N-2.5 costs | never column 20 or 17 | — |
| N-2.6 accounts | on the class nodes; SO per R-21 | — |
| N-2.9 demo | b: structure only | — |
| N-20 kindless items | a: out; c later; accountant and legal | — |
| 6-D not for sale | b: an import default | — |
| 6-E 12f | unchanged; import → accounts → prices → opening | — |
