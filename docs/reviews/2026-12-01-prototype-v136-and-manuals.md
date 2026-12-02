# Review: prototype V136 and the client's technical manuals (2026-12-01)

**Why.** The client sent a new prototype, `docs/prototype2/ASTRA_V136.html`, and five technical manuals written by their CFO/CPA (`docs/prototype2/*.pdf`, dated 2026-11-29). The questions were: what differs from V52, what the manuals are, and what our implementation must change in functionality. The user decided on 2026-12-01 that V136 replaces V52 as the frozen reference (V52 stays for history, because older records cite its line numbers).

**How.** Three read-only agents read the files without being told what to expect: one compared V136 with V52 (patch blocks, final menu, screens, state, rules in code); two read the five manuals and compared each with our use cases and rules. A second pass (section 2b) split both files into blocks, compared every block mechanically and had four more agents read every changed hunk and the new scripts' reach. I then checked against the files: the status and statement of the rules cited below (`backend/rules/`), the manual's reorder wording (MT-IN-01 p.10) against `replenish67` (V136 L13674), the page and image count of every PDF (`pdfinfo`: 15, 14, 14, 18 and 19 pages, each with 800 to 2,300 characters of text, and 2 to 4 embedded images per file), and the roadmap memory for what is already planned or deferred. Nothing was run in a browser. Prototype lines are V136 lines unless marked V52.

**Limits.**
- The manuals describe **V135**; the HTML is **V136**. Where they differ, the HTML wins as the prototype's behaviour, and the manual is the CFO/CPA's intent.
- **The comparison of the two prototypes is complete at block level** (section 6, a second pass done before the first commit): both files were split into their 116 and 193 script and style blocks, every block was compared mechanically, and every hunk of every edited block was read. What remains unseen is only what no file shows: V135 itself (the manuals' source) is not among our files, so a difference between V135 and V136 cannot be listed.
- The agents' summaries of the manuals were read from `pdftotext` output; the 2 to 4 images per PDF (diagrams, logos) were not viewed. The tables and entries are in the text.
- Every manual statement is tagged **V135** (what the prototype does) or **PROPUESTA** (a recommendation to engineering). A difference from a PROPUESTA is a design input; a difference from V135 shows what the client already believes works. Each manual says the CPA must validate the tax rules.
- This record changes no rule. Where a manual said something against a Confirmed rule or a user decision, it was put to the user; the answers of 2026-12-01 are in section 4. Each rule changes only with the use case of the increment that designs it (add-business-rule, advisor 2026-12-01), so every rule stands as built until then, and no row is added to `backend/rules/README.md` "Open conflicts": nothing is open, it is decided and scheduled.

## 1. V52 → V136

Eight new patch blocks and about 25 blocks edited in place (so V52 line numbers no longer hold). Full list with lines: `docs/prototype-map.md`, section "V136". In one paragraph each:

- **Purchases (`PUR66`).** Local orders with one authorization (creator cannot approve; up to Q5,000 `po.review`, up to Q25,000 `po.approve`, above that the administrator), local invoice with FEL checks, SAT DTE inbox, purchase advances on 112040105, imports with cost allocation and a closing entry, reorder and cost-history reports.
- **Treasury (`T109`).** Cheque/ACH/transfer/receipt operations, bank book, CSV reconciliation (match on amount, reference, ±7 days), cash flow, ISR and VAT withholding, supplier offsets, cheque printing, import cost catalogue. Replaces the V52 till, reconciliation sketch and cash-flow screens.
- **Item master (`INV60`) and price setting (`PRICE67`).** Class/family, accounts per item, buy/sell/consume flags, opening load, price per branch with history, margins.
- **Partners.** One list of suppliers, customers, employees and foreign suppliers behind the journal entry's partner search.
- **POS and posting.** Public and associate price (−5 %), mixed cash + card, credit for employees, "N×" scanning; purchases and sales post to each item's own accounts and business line.
- **Menu.** Cuentas por pagar, Compras (operations, imports, reports), Inventarios, Fijación de precios and Activos fijos are groups of their own; Facturas de Proveedor, Gastos y Servicios and the supplier authorization plan left the menu. Nothing was deleted from the code.

## 2. The manuals

| Code | Title | Pages | Scope |
|---|---|---|---|
| MT-TS-01 | Pagos y cobros | 15 | Treasury: new payment, receipts and deposits, orders to pay, advances to settle, issued payments |
| MT-IN-01 | Inventarios | 14 | Item master, stock and Kardex, opening load, purchases, imports and sales integration |
| MT-VT-01 | Facturación tienda POS | 14 | Shift, ticket, prices, payment, the two entries, cash operations |
| MT-CO-01/02 | Compras e importaciones | 18 | Local orders, authorization, DTE link, invoices, advances; import file, allocation, close; reports |
| MT-CT-01 | Finanzas y contabilidad | 19 | Chart, account rules, dimensions, periods, entry engine, module postings, books, statements, SAT bulk entries |

(Page counts from `pdfinfo`. The `file` command reports 36, 29, 27, 38 and 40 for the same PDFs; it is wrong.)

Each gives the process, entries with worked examples, validations, a proposed data model, and acceptance tests (T01-T14, IN-01-IN-14, CO-01-10 and IM-01-06, tests 01-18).

## 2b. The full comparison, block by block (second pass, 2026-12-01)

**Method.** `<script>` and `<style>` blocks were cut out of both files (a script in the session scratchpad, not kept) and compared one by one with `diff`; the order of the shared blocks and, for every screen (`VISTAS.x =`), the block that defines it last were compared too. Four read-only agents then read every hunk of every changed block, and the new scripts' reach outside themselves, one area each. Every figure below is from that run.

| | V52 | V136 |
|---|---|---|
| Blocks | 116 | 193 |
| Identical in both | 90 | 90 |
| Edited | 26 | 26 |
| New | none | 77 (8 scripts, 69 style blocks) |
| Removed | | none |

- The 51 shared script blocks keep their relative order, so no unchanged block changed which definition wins.
- Of 89 screens, **9 now resolve to a different block**, all known: `caja`, `flujo`, `bbaConciliacion` (Treasury), `productos`, `inventario` (item master), `ordenesCompra`, `facturasProveedores`, `comprasUI` (Purchases) and `partidasMasivasSAT` (the DTE inbox). The other screens keep their V52 code. 17 screens are new (the `purchase*67` views, the three price views, `existenciasAF63`, `trasladosAF63`).
- **Unchanged in V136, so nothing to port or learn:** payroll (`nomina`), the audit log, authorization plans and permission matrix (RBAC definitions), dashboards (`bbaHome`, `gerencia`, `junta`, `panel`), quotes, transfers, the FEL view, fixed assets' code, credit/debit notes, expenses, the equity and cash-flow views, mass billing, the Diario, Mayor, trial balance, balance sheet, income statement, periods, dimensions, the chart of accounts and the SAT demo data. Their blocks are byte-identical, or differ only by a storage key or a button label.

**What the 26 edited blocks change (the complete list).**

| # | Change | Kind | V136 line |
|---|---|---|---|
| 1 | **POS**: price lists PUBLICO and ASOCIADO (5 % off the whole ticket, rounded once; the member test is a flag or type on the customer, **plus a hard-coded demo customer, not to be ported**); the discount is stored on the sale and revenue is posted net of it, with no discount account; scan "N×code" and quantity 1 to 999; stock checked at scan, edit and checkout; items not enabled for sale refused; mixed cash + card, exactly the total, no change, posted as two debits (cash, and card on 112010103); cash shift totals include the mixed sales' parts; cashier and Guatemala-time stamps on each sale; a "Revisar" preview | behaviour | 11354-11577 |
| 2 | **Sale posting** (`registrarVenta29`): every line is validated before stock moves (item enabled for sale, price above zero, accounts active and postable, stock); revenue and cost post **per line** on the item's own accounts and business line, the net base split by each line's share, the last line taking the remainder; invoice lines carry goods/service `B`/`S` | behaviour | 7453 |
| 3 | **Purchase posting** (`registrarCompra`): items not enabled for purchase refused; an exact line total allowed; one debit per line on the item's inventory or expense account, with branch, cost centre `CC-03`, business line and the supplier as partner; lines keep base, IVA and `B`/`S` | behaviour | 1496-1544 |
| 4 | **Supplier payment** (`bba18PostPayment`): invoice and supplier checked in order, amount a safe integer at most the balance, optional import allocation, a duplicate bank reference refused **only when the payment carries an import allocation** (any other payment is not checked), a unique payment id, and a snapshot restored if posting fails; the entry itself (Dr suppliers / Cr bank, type EG) is unchanged | behaviour | 6228-6266 |
| 5 | **Cash count**: expected cash counts the cash part of mixed sales | behaviour | 1598 |
| 6 | **Manual journal entry**: the partner, once a customer or supplier chosen from a list of the company, is chosen by search among four categories (local customers `CL`, local suppliers `PL`, foreign suppliers `PE`, employees `EM`) scoped to the company chosen, required to be valid when a category is picked, and copied to every line (V52: header only); the rest of the overlay is unchanged | behaviour | 9461-9533 |
| 7 | **Cost centre**: a posting can say `noCostCenter`, which stops one being inferred from the account; used by purchases of goods and by Treasury, not by the manual entry | behaviour | 3238 |
| 8 | **Legacy ISR payment to SAT** is blocked when a pending retention came from Treasury (account 211020204) | behaviour | 6368 |
| 9 | **Product pick list** on one capture screen offers only goods enabled for purchase | behaviour | about 3088 |
| 10 | **Users and login**: a built-in demo reviewer with the purchasing-reviewer profile is seeded once per browser (overwriting a user with the same id or code); a user whose profile no longer exists cannot sign in; the login screen lists the demo users **and their passwords** (never copy them) | behaviour | 7335-7347 |
| 11 | **Menu**: the groups listed in `docs/prototype-map.md`; all groups start closed; the "Regresar al ERP" buttons of the chart, Mayor and dimensions become "Menú principal", and the chart's goes to the home page | UI | 6799-6820 and others |
| 12 | **Storage**: every localStorage key gets the prefix `ASTRA87_ENSAYO2_` (users, enterprise and core state, V41 chart state, FX rates, SAT demo seed, board marker): data saved by V52 is invisible to V136 | storage | 2948, 7279, 7642, 11966 and others |
| 13 | **Print CSS**: 478 changed lines of the formal-books block and 135 of the invoice block are style sheets copied into the print window's template; no logic | cosmetic | 8610, 9325 |

Findings that matter for us:
- **The manuals describe what the code does.** Accounts per item (our section B), mixed payment, associate price, partner on journal lines and the ISR/VAT-withholding rules of Treasury are V135/V136 behaviour, not only proposals. Others stay proposals: a unique reference for every method (the code checks it only for import-linked payments), a Treasury-confirmed deposit (the code leaves a deposit pending with no bank entry, as V52 did), a separate goods receipt.
- **The associate discount** is a ticket-level 5 %, posted by lowering revenue and the IVA, with no discount account and no discount line for the electronic invoice (the FEL fields are `DEMO_SIN_CERTIFICACION`, INFILE, no UUID). For the accountant: whether the discount shows as its own line on the DTE and in the ledger (our BR-SAL-006 has a header discount).
- **The member test hard-codes a demo customer and the login screen shows passwords**: both are demo scaffolding, not rules.
- **Dimensions:** the sale's cost centres stay `CC-02` (sale) and `CC-03` (cost); a purchase's cost line uses `CC-03` with the item's business line. Our dimensions come from the line's account and the user's choice (BR-JRN-013), not a fixed code.

**What the eight new scripts do outside themselves.** None touches payroll, fixed assets' data, credit/debit notes, the dashboards or the audit log screen. What they do reach:
- **Purchases (`PUR66`) does not use the old `registrarCompra`.** A local purchase builds its own `S.compras` record, posts through the entry engine (class `FC`, origin `COMPRAS`), moves stock as `COMPRA` and then edits the last Kardex row (receipt, value in, entry, previous balance); an advance posts Dr 112040105 / Cr the fund account with class **`AJ`** (so the prototype's `AJ` is an adjustment entry, as MT-CT-01 says, not a reversal as in our BR-NUM-001); the import close posts class `IM` and then moves each article into stock. Every step snapshots the state and restores it on error.
- **Treasury (`T109`) `commit111`** posts real entries (classes `IN`, `EG`, `AJ`; origins `PAGOS_PROVEEDORES`, `COBROS`, `ANTICIPO_COMPRAS`, `GASTOS_TESORERIA`, `DEVOLUCION_CLIENTE`), lowers invoice and sale balances, writes the ISR retention (`PENDIENTE_SAT`, account 211020204) and the customer VAT withholding (112020106), numbers cheques `CH-nnnnnn` per bank, and requires an open period. Its rollback **also rewinds the global audit log**; it only supports GTQ bank accounts (accounts 111020101-106, USD ones are listed but never summed with GTQ).
- **Item master (`INV60`)** writes `S.productos` (a `.inv60` object per item), blocks changing type, class or inventory account once the item has Kardex movements, and posts the opening load as `AJUSTE_ENTRADA` plus an `AP` entry (Dr inventory / Cr equity, origin `INVENTARIO_APERTURA`, no IVA). **It checks no permission and writes no audit event.** Its "can sell" and "can buy" flags gate the sale posting, the POS and the purchase pick lists.
- **Price setting (`PRICE67`)** writes the branch price table and a history, logs `PRECIO_ACTUALIZADO`, checks a **profile** (`ADMIN`, `FIN_GER`) and no permission code, and hard-codes the member price as 95 % of the public one.
- **Demo data written into the shared collections** (so the prototype's lists are not clean): `ensureDemo71` adds demo suppliers (`DEMO-NIT-`) and, when there are no products, 12 demo products, and is called **at login**; the import costing adds suppliers `IMP86-*` and products `IMP86-001..003`; demo imports keep their entries as `DEMO_NO_CONTABILIZADA` objects outside the ledger; one admin action deletes the demo rows.
- **Menu and shell:** an accordion that wraps `ir`, `entrar`, `salir` and re-applies itself with a `MutationObserver`; entries are hidden only by the search text, **never by permission**; a "Menú principal" button is added to every screen except the home page. The V70 bank-reference screen is dead code (Treasury replaces it).
- **Audit:** only three events reach the audit log, all `INFO`: `CIERRE_IMPORTACION`, `PRECIO_ACTUALIZADO`, `TESORERIA_111`. Orders, imports and Treasury keep their own trails (order actions, `linkAudit86`, `originAudit87`, the treasury `audit` list: statement imports, matches, reversals, plans, balance checks) that the audit screen never shows. Our audit rule (ADR-0010, every write) is stricter; nothing here is to be copied.
- **Permission strings the prototype uses:** purchases `po.create`, `po.review`, `po.approve`, `invoice.post`, `payment.prepare`, `supplier.create`; Treasury `bank.view`, `journal.view`, `bank.reconcile`, `bank.approve`, `journal.post`. The profile table that grants them is at V136 L7207-7271 and was not tabulated here.
- **Style blocks (69):** all scoped to one screen's root; none hides or reveals a screen by permission. Two hide old panels (`.sup18-flow`, `.sup19-flow` of the supplier screens; some POS helper texts). The class prefixes confirm the features already listed: item master, price setting, purchases, DTE inbox (`p72`), single authorization (`p75`), import costing (`p82`-`p98`, with a **foreign-supplier ledger** `p105` seen only as a style signal, not read in the code), local stock receipt (`p108`), Treasury, ISR (`t119`), customer VAT withholding (`t122`), the Treasury review of extra entry lines with a supporting-document reference per line (`t123`-`t130`), POS associate savings (`p57`) and the journal partner picker (`j136`).

## 3. What we must update

### A. Against a Confirmed rule or a recorded user decision (put to the user; answers in section 4)

| # | Item | Our record | Manual / prototype | Tag |
|---|---|---|---|---|
| A1 | Year end | BR-FIN-007 Confirmed (user, 2026-11-18): no closing entry; the year opens by computation. Its own "Related" field already says a real closing entry "is a later use case and must not change these reports' answers" (checked 2026-12-01) | MT-CT-01 pp.7, 10, 14, 18: class CI (cierre), "Cierre anual y traspaso del resultado requieren procedimiento aprobado", test 15 "Resultado trasladado una vez" | PROPUESTA, and V135 for the balance sheet's "not transferred" line |
| A2 | Product kind and class | BR-INV-010 Confirmed (user, 2026-11-22): the code and kind never change | MT-IN-01 p.4 and test IN-12: the type changes until movements exist, the class until Kardex, "bloqueo o procedimiento formal autorizado" | V135 |
| A3 | Cash deposits | BR-POS-002 (Draft) records the user's decision of 2026-11-26: a deposit posts at once; BR-TRE-005 Confirmed: cash reaches a bank only through a session's deposit | MT-VT-01 p.8: the deposit stays pending and Treasury confirms it, posting Caja → Banco or deposits in transit | PROPUESTA (V135 leaves it pending for ever, as V52 did). BR-TRE-005 (Confirmed) stands if the confirmation posts the session's own deposit: it already names "Depósitos en tránsito" as the other side of cash sent earlier (checked 2026-12-01); it would break only if Treasury posted a bank movement of its own |
| A4 | Every invoice is a payable | Design decision in `UseCase-PAY.md`: an invoice, then a payment | MT-TS-01 pp.5, 8 and MT-CO-01 p.7: expense invoice and cash purchase paid in one step, crediting the bank | V135 |

Not conflicts, to avoid re-asking: **BR-INV-004** (Confirmed: low when quantity is at or below the minimum) and the manual's "Por reabastecer" (strictly below the minimum, after pending orders; V136 `replenish67` L13674) are two different things: a per-branch flag and a replenishment report; the flag does not change. **BR-INV-011** (stock enters on the recording date) is only in tension with the manuals' release criterion that stock and ledger agree to the cent. **BR-APR-002** (Confirmed: the administrator is bound like anyone else) versus V136's DEMO-supplier self-approval (L13580): a demo exception, not to be ported. **BR-JRN-006** (no draft state) and **BR-NUM-002** (numbering) are compatible with the manuals' states and cheque sequences as long as the cheque number stays a reference.

### B. Differs from a Draft rule (candidates to revise when the module is next touched)

- **Purchase orders** (BR-PUR-001/002/005): one authorization step instead of review then authorization; a price different from the order blocks until corrected or authorized (we allow it); presentation and factor on the lines (2 boxes × 12 = 24 units).
- **Supplier payments** (BR-PAY-004/006/010/016/018, BR-TAX-009): "Revisar partida" with adjustment and offset lines and an editable bank amount; a unique reference for every method (we: cheques only); the cheque number from a sequence per bank (we: typed); ISR withheld **at payment** (5 % up to Q30,000 and 7 % above, none under a Q2,500 base, account 211020204); ACH to another bank and "electrónico" to the same bank; BancaSAT; employees as payees.
- **Prices and accounts** (BR-INV-006, BR-COA-007): price per branch with history and an associate price at 5 % off (we: volume tiers, "branch price tables not ported"); inventory, sales and cost accounts per item class (we: one account per system role).
- **POS** (BR-POS-003): mixed cash + card (we: one form per sale); the deposit's expected cash includes the float (BR-POS-002 keeps the float in the drawer, the user's M1(a)); a Q10 short "con revisión" (ours posts under the Q100 review limit).
- **Journal** (BR-NUM-001, BR-JRN-005/008, BR-DIM-002, UC-JRN): partner per line on manual entries; entry classes AJ (ajuste) and AP, CI, PM, NCC, NDC, ENI, SAI, TRI, NO (ours: AJ is a reversal, plus TB); a reversal dated in an open period (we: the original's date); the server fills missing dimensions from account rules (we: only the screen prefills).
- **Reports:** the general ledger for all accounts at once (UC-FIN-003 is one account); trial balance over any interval (ours: whole months).
- **SAT import:** XML and XLSX, and a map from DTE lines to our articles (UC-INT: CSV only).
- **Multi-company** (ADR-0004: one company per tenant): MT-CT-01 has `empresa_id` everywhere and a test "two companies". **Not checked** whether V136's "company" is only the ERP/DEMO switch (the treasury store is keyed ERP|DEMO); do not raise it against ADR-0004 before that is read.

### C. Missing: new use cases or modules (feeds the next use-case lists; no code before the use case)

| Area | What the manuals ask for | Where it stands |
|---|---|---|
| **Advances** | Supplier, import and employee advances on 112040105 with their own record, applied to invoices without a second payout; customer advances as a liability and refund of a credit balance | Nothing in UC-PAY or UC-TRE; BR-SAL-017 (Draft) forbids a receipt that is not applied in full. The largest gap: all three of MT-TS-01, MT-CO-01 and MT-IN-01 rely on it |
| **Imports** | IMP file, USD lines and exchange rate (up to 6 decimals), cost catalogue (7 base categories), allocation by value with largest-remainder cents, close Dr inventory / Cr 112040105, foreign supplier on 211010105, payments applied to cost documents | Roadmap increment 10; 10c (Banguat FX) is deferred by the user until the first USD document |
| **Item master** | Class/family/subfamily catalogue, origin, use flags, main supplier, cost history, coverage days, photo, code generated from class and family | `category` is free text today |
| **Price setting** | Price per branch, margins, history | Not planned |
| **Opening stock** | "Carga inicial": movement plus an AP entry (Dr inventory / Cr equity), reference `INI-code-branch` | Seeds only |
| **Internal consumption** | Outflow without a sale | Not planned |
| **Treasury** | Cheque printing (amount in words, NO NEGOCIABLE, reprint log), one tray for issued payments and collections | Cheque printing was deferred in `UseCase-PAY.md` |
| **Customer VAT withholding** | 15 % of the VAT on invoices of Q2,500 or more, account 112020106 | Waits for the accountant's a-09; this is the manual's proposed answer |
| **Reports** | Reorder, cost history, purchases by supplier, comparatives, changes in equity by component | Comparatives deferred by the user (2026-11-28) |
| **Smaller** | Account inactivation, annual budget amount (deferred 2026-11-28), foreign currency on entries, employee credit at the POS (waits for payroll, UC-PRL), the real certifier INFILE (a-11 open) | |

### D. Our records that cite V52 and are now stale

- `UseCase-INV.md`: the parity rows that say the prototype has no product create or edit screen and no opening-stock screen (V136 has both: `INV60`).
- `BR-INV-006` and the UC-INV parity rows saying `preciosSucursal` is "never written" (V136 writes it, with history).
- Parity rows for the three-stage purchase tiers, `caja`, `bbaConciliacion` and `flujo` (now `PUR66` / `T109`).
- `docs/prototype-map.md` and `prototype-scout` (fixed in this change: V136 is the reference, V52 history).

### E. Already covered, or ahead of the manuals

Moving-average cost and rounding, blocked negative stock, append-only Kardex, transfers between branches (the manual says "next stage"), credit invoices and payables, supplier payment approval and void with segregation of duties, partial invoicing of orders, DTE duplicate and NIT checks, cash close with review, card settlements, bank reconciliation, FEL certification outside the transaction, idempotency, trial balance levels 1-6 with its checks, balance sheet, income statement, equity statement, audit log.

## 4. Decisions

### 4a. Taken by the user, 2026-12-01

The user adopted the manuals' position on almost every item. **No rule is changed by this record**: each rule is revised, with its successor and its use cases, in the increment named in the last column (`add-business-rule`; advisor, 2026-12-01). Until then every rule and use case stands as built. Statuses were checked in `backend/rules/` on 2026-12-01.

| # | Decision | Rules affected (status) | Built use cases it reopens | Waits for the CPA | Increment |
|---|---|---|---|---|---|
| A1 | **Adopt a closing entry at year end** (class CI). The rule already allows it as a later use case that "must not change these reports' answers"; that constraint stays | BR-FIN-007 (Confirmed) is not contradicted, its "Related" note is what this builds; BR-NUM-001 (Draft) gets the class | UC-FIN-004..006 and UC-REP-002/003/005/007 (they compute the opening; the closing entry must give the same figures), UC-PER year close | **Yes**: the procedure (the manual leaves it undefined) | Own increment after the foundations |
| A2 | **A product's kind (and later its class) may change until it has a movement, a purchase or a sale**; the code never changes | BR-INV-010 (**Confirmed**) is reopened: "code and kind never change" becomes "code never changes"; BR-INV-003 (the kind decides whether stock exists) | UC-INV-004, UC-INV-005 | No | Foundations (item master) |
| A3 | **A cash deposit stays pending until Treasury confirms it**, then posts to the bank or to deposits in transit | BR-POS-002 (Draft) revised; BR-TRE-005 (Confirmed) stands if the confirmation posts the session's own deposit (to be settled in the design); BR-POS-009, BR-TRE-011/013 touch | UC-POS-004..006, UC-POS-010/011 (deposits, their void, their correction), UC-TRE-011 (matching), the close's period hold (BR-POS-007, BR-PER-005) | No ("según política" in the manual) | With treasury and payments, after the foundations |
| A4 | **A "record and pay" screen over two documents** (invoice, then payment, in one action; the payment keeps its approval) | None: BR-PAY-018 and BR-APR-007 stand | UC-PAY-003, UC-PAY-008 (web only, or one new use case) | No | Advances and payments |
| B1 | **Payments.** Adopted: a unique reference for every method; adjustment and offset lines on a payment; ISR withheld at payment. **Not adopted: the cheque number from a bank sequence** (it stays typed) | BR-PAY-016, BR-PAY-018, BR-PAY-004/006/010, BR-TAX-009 (all Draft) | UC-PAY-008..010 | ISR: **yes** (the Q2,500 base, 5 % to Q30,000 and 7 % above, account 211020204) | Advances and payments |
| B2 | **Purchasing and inventory.** Adopted: a class and accounts per item; presentation and factor on order and invoice lines; prices per branch with history and an associate price; a price different from the order blocks | BR-COA-007, BR-INV-006, BR-PUR-005 (all Draft), BR-PUR-006 | UC-INV-004/005, UC-PUR-003.., UC-PAY-003, UC-SAL-003 and UC-POS (posting per item) | Accounts per class: **yes** | Foundations |
| B3 | **Sales and journal.** Adopted: mixed cash + card; a partner on manual entry lines; the manual's entry classes (AJ = adjustment); a reversal dated in an open period | BR-POS-003, BR-NUM-001, BR-JRN-005, BR-JRN-008 (all Draft); BR-NUM-002 (Confirmed) is widened, as for CLI in 7a, by each new document series | UC-JRN-001, UC-JRN void flow, UC-NUM-001, UC-POS-003 | No | Foundations (journal); the POS part later |
| B4 | **Reports and SAT.** Adopted: the general ledger for every account at once; a trial balance over any date range; SAT import from XML and XLSX; inactivating an account | UC level (UC-FIN-001/003, UC-INT-001/002, UC-COA); UC-FIN-003's one-fiscal-year range (BR-FIN-007) still holds | UC-FIN-001, UC-FIN-003, UC-INT-001/002, UC-COA | No | After the foundations |
| O | **Order of work:** foundations, then advances and payments, then imports with 10c (Banguat FX) brought back. Items that wait for the CPA are designed now with the manual's values, marked Draft and listed as pending; the parts that do not depend on the answer are built first | | | | Roadmap |

### 4b. Not asked yet

The build order treats the **advances** (supplier, import, employee, customer) and the **imports** as adopted. These were not put to the user and stay open: the opening stock load, internal consumption, cheque printing, BancaSAT and the ACH destination-bank rule, employees as payees, customer VAT withholding at 15 % (a-09: CPA), comparatives, changes in equity by component, the annual budget amount, foreign currency on entries, employee credit at the POS (waits for payroll), the certifier INFILE (a-11) and a separate goods receipt. Each is asked when its increment is designed.

### 4c. Design questions the decisions leave open (answered in the increment that designs them, with an ADR and a revision of the architecture document where they change it)

- **AJ.** Today AJ is the reversal's type and existing entries are numbered AJ. If AJ becomes "adjustment", what number class do reversals take, and what happens to the numbers already issued?
- **Partner on entries.** One partner copied to every line (what V136 does) or a partner per line (the manual's proposal, required when the account has a subledger).
- **A3.** Does the confirmation post to the bank or to deposits in transit, and what becomes of the built deposit corrections, the statement matching and the period hold.
- **Closing entry.** Which entries, which date, who may post it, how it is voided, and how every report keeps the same answer (BR-FIN-007).
- **The associate discount.** Posted as lower revenue (as V136 does) or as a discount line on the invoice and the ledger (our BR-SAL-006 has a header discount).

### 4d. For the ASTRA accountant / CPA (the manuals say they need their validation)

- The year-end procedure (A1): which entries, which dates, who authorises, how it is reversed.
- ISR at payment: the Q2,500 threshold and the 5 % / 7 % scale against BR-TAX-009; whether the retention account is 211020204.
- Customer VAT withholding at 15 % to 112020106 (a-09).
- Whether a card processor withholds anything at settlement (a-34): the manual expects it and gives no rate.
- The inventory, sales and cost accounts per item class (the manual suggests 113010201, 113010101, 113020101 and 113020401 for inventory).
- How the associate discount shows on the DTE and in the ledger.

### 4e. For the client's engineers / CFO

- Whether a separate goods receipt with a "received, not invoiced" account is wanted (MT-CO-01 p.7 leaves it open).
- The certifier: the manual names INFILE.

### 4f. Decisions taken for the foundations increment (user, 2026-12-01, same day, answering the split proposal)

Two read-only inventories of the code (journal and numbering; inventory, purchasing and sales posting) sized the work; the advisor reviewed the first draft of the proposal. As in 4a, **no rule is changed by this record**; each rule changes with its use case in its slice.

| # | Decision | Rules and use cases it will revise (statuses checked) |
|---|---|---|
| D1 | **AJ becomes the adjustment class; reversals move to a new class RV.** An owner migration (db-reviewer) rewrites the demo reversals and counters; about 35 backend test files and 8 e2e specs change. Cheapest now, with no production data | BR-NUM-001 (Draft), BR-JRN-005/008 (Draft), UC-NUM-001, UC-JRN-001..004; ADR-0016 line 11 |
| D6 | **A reversal's date is chosen only for manual entries.** An optional date in an open period, on or after the original's. Document voids keep the original's date; voids of documents in an open period get their own design (BR-INV-009 Confirmed, BR-INV-012/013, the DTE cancellation, BR-TRE-013, BR-FIN-001) | BR-JRN-005/008, UC-JRN-004; an ADR and architecture document section 3.6 |
| D8 | **Opening stock load is inside the increment** (slice 12f) | BR-NUM-001 (AP), ADR-0016 caller list |
| D9 | **Item card:** buy/sell/consume flags; origin and main supplier with a purchase history; the code generated from class and family; photo and coverage days | UC-INV-002/004/005 |
| D3 | **A sale line's revenue account: the customer's own, then the item or class, then the role** (as built for the customer); a purchase line: the item or class, then the role | BR-SAL-014/015, BR-CLI-012, BR-PAY-012, BR-COA-007 (all Draft) |
| D3b | **The item carries a default business line** that its lines take unless the user chose another | BR-DIM-002 (Draft) |
| D4 | **A price different from the order's (to the cent) waits for another person's authorisation**: a new subject type in the approval engine; the invoice cannot post until then | BR-PUR-005 (Draft), BR-APR, ADR-0017 amended, UC-PAY-003, UC-INT-004/005 |
| D5 | **The associate discount is an automatic header discount** through BR-SAL-006: an `associate` flag on the customer (sensitive field) and a company parameter (5 %); price: branch price, else volume tier, else base | BR-SAL-006, BR-INV-006, a new BR-CLI rule |

Proposed and not yet answered (changed at the slice's use-case list if the user wishes): D2 a partner per line, optional unless the account is flagged, customer and supplier kinds now; D7 kind and class change only while the product has no history; accounts on the class, overridable per item, with the system roles as the company default.

Slices: 12a item catalogue and accounts (L), 12a-2 item card (M), 12b posting per item (L), 12c presentation, factor and the price authorisation (L), 12d price setting and associate (M), 12e journal: AJ/RV, reversal date, partner (L), 12f opening stock (M). Proposal and facts: the plan file `increment-12-foundations-proposal.md` in `~/.claude/plans/`; each slice's use-case list goes to the user before any use case is edited.

### 4g. Decisions taken for slice 12a, the item catalogue and accounts (user, 2026-12-01)

The list was reviewed by the advisor, checked against `backend/rules/` (BR-TRE-007 and BR-PAY-009 are Draft; BR-TRE-005 Confirmed) and settled by the user. As before, no rule or use case is changed by this record; they change in the slice, with the user's approval of the final list first.

- **Catalogue:** class, family and subfamily in one table; code 1 to 6 letters or digits, unique among siblings, immutable; parent and level never change; never deleted, only deactivated; a node with active items may be deactivated (the items keep their class).
- **Accounts:** inventory, sales and cost of sales plus a default business line, on a node or overridden on an item, the system roles as the company default. **The item's inventory account is stamped when its first stock movement is inserted and never changes** (a node or role change reaches only items without movements); **the stamp and its freeze land with slice 12b**, where posting uses the item's account, because in 12a postings still use the system role and a stamp could name an account the ledger never debited (advisor review of the use-case text); products that already have movements are then stamped with the INVENTORY role's account, where their stock was posted; sales, cost and business line follow at each posting. No expense account (nothing reads it).
- **Permissions:** `item_class.create` and `item_class.update` to ADMIN and LOG_GER; `item_account.update` (naming an account or a business line on a node **or an item**) to ADMIN only, as the system accounts (decision 2026-11-20).
- **Controlled accounts (BR-TRE-005, Confirmed, widened by the user):** an account an item or node names as inventory, sales or cost, and the same-parent group of an inventory account, cannot be a bank account's ledger account, a bank movement's other side or a supplier invoice's expense-line account. Expense accounts stay out.
- **Kind and class (BR-INV-010 revised; narrows D7):** the class may change at any time; the kind only while the product has no stock movement, transfer, order line, invoice line or sale line.
- **Account nature is checked by family** (inventory 1, sales 4, cost 5), not by the chart groups 113, 41 and 5 V136 uses, so no module names chart codes (ADR-0016).
- **12a changes no posting:** purchases and sales keep using the system roles until 12b. The use cases are UC-INV-012..014 (list, create, change a node) and revisions of UC-INV-001/002/004/005; two new rules (the catalogue, and an item's accounts) are written with them, their ids taken then from BR-INV. ADR-0016 gets an amendment (the advisor first).

### 4h. The question page after the full manual comparison (2026-12-01, evening)

**What was done.** Three read-only agents read the five manuals page by page against our use cases, rules and code (tree clean at d389f4b); a fourth (`prototype-scout`) read what "empresa" means in V136. The page "Decisiones BBA CORE" (https://claude.ai/artifact/6Ju5KP3xsT7P5qRaNb4fNG) went from 77 to 135 questions and from three to four tabs: Mauricio 16 → 47 (c-17..c-47, five new sections by build order), Contabilidad 36 → 58 (a-37..a-58), Laboral 25 (unchanged), and a new tab **Cliente** (d-01..d-05) for the CFO and engineers who wrote the manuals. Nothing here decides anything; every new card asks, with the manual's value as one option, and none re-asks a decision of 4a, 4f or 4g.

**Recorded on the page (the only answer written):** c-07 (b), for manual entries only: B3 and D6, by the user, 2026-12-01. Documents keep the original's date.

**Cards that were stale and are now corrected** (the old wording is kept, relabelled "Prototipo V52", with a V136/manual fact beside it): c-06, c-11, a-01, a-04, a-09, a-11, a-17, a-22, a-24..a-30, a-32, a-34, a-35. Notable: V136 posts the ISR withheld to **211020204** (new option on a-01); V136 has an opening-stock load (a-29 gets the V41 equity accounts as options); V136 compares PO limits **with IVA**, as built (c-11 stays unanswered, BR-PUR-001/003 stay Draft until the user answers); the manual recommends refusing an entry in a month with no period (c-06 stays unanswered).

**Defect fixed on the page:** a-32..a-36 had cards but no entry in the page's data, so they could not be answered and "Copiar mis respuestas" in Contabilidad failed. Fixed; checked in headless Chrome.

**Multi-company, corrected.** Section 3B asked whether V136's "company" is only an ERP/DEMO switch. It is not: it is a tag on each journal line with two values, `EMPRESA` (ASTRA) and `ASOC` (Asociación Solidarista, also a business line LN-ASOC), in one ledger, one chart and one NIT (V136 L2951-2952, L12686; the demo/official switch is a separate flag, L4). So "two companies" in the manuals' test 14 may mean ASTRA and the association. Asked as d-04 (separate legal entity / business line of ASTRA / separate but consolidated); ADR-0004 stands until it is answered.

**Parked, not on the page:** POS quantity 1-999 integers; one code space for internal code and barcode; several warehouses per branch, lots and expiry; the quotation reference over Q5,000 (V136 has none; BR-PUR-003 stands); printing a journal entry with signatures; ticket reprint; the 12 MB limit of DTE files; fixed cost centres CC-02 and CC-03; a stored hash per DTE; account nature as a stored attribute.

**Stale wording in our own records, to fix with the next edit of each file** (not edited now): `BR-PUR.md:7,10` (c-11 "not yet answered" and the V52 subtotal note); `BR-INV.md:59` (branch prices "open question", decided in B2 and D5); `UseCase-INV.md:15` (opening load "not a decision of ours", decided in D8) and `:68` (V136 item master "not adopted", adopted in 4a and 4g).

## 5. Next steps

1. The user answered section 4a on 2026-12-01. Next: a proposal to split the **foundations** increment (item master with class and accounts per item, presentation and factor, price setting, opening stock load if asked, the journal's partner and entry classes, reversal date) and its use-case list, sent for approval. **No use case is edited before that approval.** Then use cases and rules are written or revised (skills `write-usecase`, `add-business-rule`), one increment at a time. Before proposing an ADR, consult the advisor.
2. Fixed in the same commit as the first version of this record: the stale parity rows (D), with wording only.
3. Nothing is left unscanned at block level. When payroll, fixed assets, notes or the dashboards come up, their V52 parity tables stay valid for V136 (their blocks are identical); only the line numbers moved.
