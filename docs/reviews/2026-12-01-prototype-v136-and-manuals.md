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

All of these were put on the question page in 4h and answered in 4i, except the certifier's contingency details.

The build order treats the **advances** (supplier, import, employee, customer) and the **imports** as adopted. These were not put to the user and stay open: the opening stock load, internal consumption, cheque printing, BancaSAT and the ACH destination-bank rule, employees as payees, customer VAT withholding at 15 % (a-09: CPA), comparatives, changes in equity by component, the annual budget amount, foreign currency on entries, employee credit at the POS (waits for payroll), the certifier INFILE (a-11) and a separate goods receipt. Each is asked when its increment is designed.

### 4c. Design questions the decisions leave open (answered in the increment that designs them, with an ADR and a revision of the architecture document where they change it)

Since 4i: AJ is settled by D1; the partner is one per entry (c-17 a); the closing entry still waits for a-55.

- **AJ.** Today AJ is the reversal's type and existing entries are numbered AJ. If AJ becomes "adjustment", what number class do reversals take, and what happens to the numbers already issued?
- **Partner on entries.** One partner copied to every line (what V136 does) or a partner per line (the manual's proposal, required when the account has a subledger).
- **A3.** Does the confirmation post to the bank or to deposits in transit, and what becomes of the built deposit corrections, the statement matching and the period hold.
- **Closing entry.** Which entries, which date, who may post it, how it is voided, and how every report keeps the same answer (BR-FIN-007).
- **The associate discount.** Posted as lower revenue (as V136 does) or as a discount line on the invoice and the ledger (our BR-SAL-006 has a header discount).

### 4d. For the ASTRA accountant / CPA (the manuals say they need their validation)

Answered in 4i except the year-end procedure (a-55), the processor's withholding (a-34) and the accounts per item class (a-42).

- The year-end procedure (A1): which entries, which dates, who authorises, how it is reversed.
- ISR at payment: the Q2,500 threshold and the 5 % / 7 % scale against BR-TAX-009; whether the retention account is 211020204.
- Customer VAT withholding at 15 % to 112020106 (a-09).
- Whether a card processor withholds anything at settlement (a-34): the manual expects it and gives no rate.
- The inventory, sales and cost accounts per item class (the manual suggests 113010201, 113010101, 113020101 and 113020401 for inventory).
- How the associate discount shows on the DTE and in the ledger.

### 4e. For the client's engineers / CFO

Answered in 4i (d-01: the invoice is the receipt; a-11: INFILE).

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

Proposed and not yet answered (changed at the slice's use-case list if the user wishes; since 4i, D2 is answered by c-17 a, one partner per entry, and D7 by 4g): D2 a partner per line, optional unless the account is flagged, customer and supplier kinds now; D7 kind and class change only while the product has no history; accounts on the class, overridable per item, with the system roles as the company default.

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

**Stale wording in our own records, to fix with the next edit of each file** (all fixed by 2026-12-02: `BR-PUR.md` and `BR-INV.md:59` in 4i, the two `UseCase-INV.md` lines with slice 12a's use cases): `BR-PUR.md:7,10` (c-11 "not yet answered" and the V52 subtotal note); `BR-INV.md:59` (branch prices "open question", decided in B2 and D5); `UseCase-INV.md:15` (opening load "not a decision of ours", decided in D8) and `:68` (V136 item master "not adopted", adopted in 4a and 4g).

### 4i. The answers on the question page (entered 2026-12-01 evening to 2026-12-02, reviewed with the user 2026-12-02)

**What came back.** Of the page's 135 questions, 125 have a chosen option (114 new, 11 recorded before), 4 have only a note (a-05 "pending", a-40, a-42 and a-58 "Revisar luego") and 6 are blank (c-15, a-17, a-18, a-34, a-55, d-05). The answers were read from the page's `answers` collection on 2026-12-02. All were entered from the user's account; asked who stands behind the Contabilidad and Laboral answers, **the user said both were reviewed** (the accountant and a labour reviewer), so tax, accounting and payroll rules whose statement the answer confirms move to Confirmed. c-15 (who the labour reviewer is) is still blank on the page.

**Decided in the review (user, 2026-12-02), where answers collided:**

| # | Answers | Decision | Rules it will revise | When |
|---|---|---|---|---|
| R1 | c-06 (a) "create the period, como hoy" (the card's "hoy" was the prototype); d-03 "only one open period at a time, so they must close" | **At most two open months, the previous and the current** (the user, 2026-12-02, revising the first answer "one open month" the same day: with one month open, sales and invoices dated on the 1st would have no open month until the old one closed, and the close waits for the certifier, the cash reviews and c-22's checks). The current month opens on its own when the calendar reaches it; the month before it stays open until it is closed, and a month two back cannot stay open, so closing is forced. **When a third month starts** (the user, 2026-12-02, same day): while the previous month is still open, the system warns as the current month nears its end that it must be closed; when the next month starts with it still open, it is closed by force so that sales never stop. Open for the design: what the forced close does with a document of that month still waiting for an outside party (BR-PER-005: a sale pending certification, a cash close in review), which today holds a close, and who is warned, when and where. Entries and documents post into their own month while it is open; a late document whose month is closed keeps its own date for the books (purchases book, IVA) but posts in the current month. c-06 is read as this model's automatic opening, not as the prototype's creation of any month on demand | BR-PER-004 (Draft), BR-PER-001, BR-JRN-004, BR-PER-002 (Confirmed: one action stays) and **BR-INV-011 (Confirmed)**, whose "its entry falls in the invoice's month" stays while that month is open and becomes "posts in the current month" once it is closed; every module's posting date (ADR-0016); the voids, since a document dated in a closed month is voided in the current month or not at all (BR-JRN-005/008, BR-TRE-006, BR-SAL-013, BR-PAY-011, BR-INV-012); UC-PER, UC-JRN-001, UC-PAY-003, UC-SAL-003 | An ADR and a revision of the architecture document; designed in its own slice, the advisor first |
| R2 | c-26 (b) "only declared advances, never overpayments"; a-44 "every payment needs its invoice, a receipt cannot be given" | **A customer's advance is received only with its electronic invoice**, issued at once (IVA charged then); it is a liability applied to later sales. No overpayments | BR-SAL-017 (its "no advance"), BR-SAL-019, BR-SAL-014 | The advances increment |
| R3 | c-32 (c) "one step up to Q25,000, two above" | **Up to Q25,000 (IVA included) one person other than the creator approves**: up to Q5,000 with the review or the approve permission, up to Q25,000 with approve. Above Q25,000, review then authorisation by two different people. c-11 (a): the limits include IVA, as built | BR-PUR-001, BR-PUR-002, BR-APR-001 (Draft); ADR-0017 amendment; UC-PUR-003..006 | The next purchasing slice (12c touches the PO approval) |

**Settled and already as built or designed** (recorded; status changes listed below): c-11, c-18 (manual entries may use customer, supplier and inventory accounts freely), c-19, c-35, c-36, c-45, d-01 (the invoice is the receipt), d-02 (sales continue and certify later, ADR-0018), a-22, a-28, a-35; conflicts **#3** (a-02: a note is refused after the window, BR-TAX-003 wins), **#4** (a-03 contract rates include IVA, a-04 IVA per line: BR-SAL-005 wins, BR-BIL-002 superseded), **#9** (b-02: the incentive bonus is outside the IGSS base, BR-PRL-002), **#10** (b-01: guards fall under art. 124 c, only the time past 12 hours a day is overtime, BR-PRL-010), **#11** (b-03: hours on a holiday or rest day at twice the hourly rate, BR-PRL-007) and the ISR-account part of **#1** (a-01: 211020204). c-14 (a): **ADR-0012 is accepted.**

**Answers that change what is built** (each changes with its module's next slice; nothing is edited now):

| Q | Built today | Answer |
|---|---|---|
| c-21 | Reopening a period needs `period.reopen` and a reason | Another person approves the reopening (the PERIOD plan) |
| c-22 | Only documents waiting for an outside party hold a close (BR-PER-005) | Checks that block the close while a difference is pending (which checks: to define with R1) |
| c-28 | Only a payment's cheque number is unique | A bank reference is unique per bank account in receipts, deposits and bank movements too |
| c-34 | An invoice line above the order's pending quantity is refused | Allowed with another person's authorisation, as the price difference (D4) |
| c-40 | A counter sale stores the form and the bank account only | The transfer reference and the card voucher's authorisation number are required |
| c-41 | Any price is accepted at sale | A different price needs a supervisor and a reason |
| c-42 | One session per cashier and branch | The cashier is assigned to a terminal (terminals are new) |
| c-43 | The cash-difference limit defaults to Q100 | Every difference is reviewed: ASTRA's limit is Q0 (a setting today; the default changes with the seeds) |
| a-12 | A sale is voided until the IVA return's due date (end of the next month) | After the month of issue only a credit note (the `dteCancellationDeadline` parameter) |
| a-13 | A received DTE with IDP is an exception, never recorded from the import (UC-INT-003, `IDP_PRESENT`) | IDP goes to its own account, apart from the fuel's cost: the import can record it once the account is named |
| a-32 | A difference goes to the `CASH_DIFFERENCE` role's account | A shortage is a receivable from the cashier, an overage other income; **the account codes are missing** |
| a-36 | No charge to the customer for a returned cheque | An internal administrative note: the customer owes the amount again, no DTE |

**Directions for designs not started** (each read again when its increment is designed): c-17 (a) one partner per entry, copied to each line, with a-56 (b) required when a line is on a customer, supplier, advance or employee account; c-20 (c) manual classes DI, AJ, AP and CI, CI with a closing permission (**waits for a-55**: a CI entry beside BR-FIN-007's computed opening would count the result twice); c-23 (a) opening stock on save, with permission, a-29 (c) against the account chosen in each load; c-24 (c) internal consumption to an account chosen at recording; c-25 (a), c-27 (a), a-43 (a), a-45 (a) supplier advances; c-29 (b) no cheque printing; c-30 (a) the destination bank checked by method; c-31 (a) employees as payees and credit customers now (a salary deduction needs the labour reviewer, b-21); c-33 (c) payment terms editable with a permission; c-37 (a) a closed import is corrected by a new document; c-38 (a) foreign suppliers by country and foreign tax id; c-39 (a) the three purchase reports; c-44 (c) comparatives against a period the user picks; c-46 (b) an annual budget per account; c-47 (b) currency, original amount and rate per line; a-37 (a) ISR withheld in full at the first payment; a-38 (c) the certificate issued in SAT, its number kept; a-39 (a) customers withhold 15 % of the IVA, to 112020106; a-41 (a) no withholding on foreign goods; a-46 (a) a deposit to "Depósitos en tránsito" on recording and to the bank on Treasury's confirmation (A3); a-47 (a) the associate discount per DTE line, net revenue in the ledger; a-48 (c) Banguat's rate of the DUCA's date, fetched; a-49 (a) a foreign supplier's balance fixed in quetzales; a-50 (a) import costs spread by value; a-51 (a) the manual's cost catalogue, all capitalised but IVA; a-52 (a) 112040105 shared with advances; a-53 (a) a DUCA document with IVA credit; a-54 (a) imported stock dated at the close; a-57 (b) a final issue of the books with its own permission; a-13 (a) IDP to its own account; a-11 (a) INFILE; a-27 (b) Banguat's reference rate of each operation's date; a-33 (a) card fees to 613010104; a-24 (a) computerised books authorised by SAT; a-25 (a) online authorisation of the commercial books; a-26 (c) the longest term applies; a-21 (a) no residual value; a-20 management decides what is capitalised (no threshold in the software); a-23 an asset is disposed of by an invoice for the value the person gives; a-30 shrinkage to "Ajuste de inventario de mermas y regalías" (**not in the V41 chart: a code is needed**); payroll b-04..b-25 (the rules below).

**Answers that take something out:** a-06 (b) no lower consumer-final limit; a-07 the small-taxpayer limit does not concern ASTRA (BR-TAX-006 is kept only for the purchases it receives: an FPEQ gives no credit); a-09 (b) ASTRA is not an IVA withholding agent (BR-TAX-011 not built for ASTRA); a-10 (b) all sales are taxed, no apportionment; a-14 (b) the fuel exemption is not relevant; a-15 (a) and a-16: ASTRA is in the Utilidades regime and **BBA CORE computes no ISR payment** (management decides it from the statements; BR-TAX-005 stays as the law, nothing computes it); a-19 (b) no dividends; a-31 bank fees' IVA is not handled now.

**Read as given, to confirm when designed:** c-12 (b) relief hours are paid as overtime, while b-01 makes only the time past 12 hours a day overtime: whether every relief hour or only the excess is overtime is asked when payroll is designed; d-04 the association handles loans and savings, which does not yet say whether it is a separate company in BBA CORE (ADR-0004 stands); b-06 some workers are not in the IVS programme (who: not given); b-07 and b-12 the minimum wage and the IGSS minimum base follow each guard's work centre in the contract; b-08 IRTRA unknown, computed in tests until confirmed; b-10 whether Bono 14 pays IGSS, configurable until IGSS answers; b-13 the incentive bonus is paid in full for any month worked; b-16 the weekly day limit is 45 hours; b-19 ASTRA has the Inspección's authorisation (its number recorded); b-20 guards are paid each quincena (BR-PRL-004 also allows a monthly run: kept Draft); b-21 uniform or equipment deducted only with written authorisation and over five or more periods.

**Still open:** c-15, a-17, a-18, a-34, a-55, d-05; a-05 (conflict #6 stays open); a-40; a-58; **a-42**, slice 12a's own question (the inventory, sales and cost accounts per item class): BR-INV-014/015 stay Draft, and the demo catalogue's classes name the manual's accounts as provisional values until it is answered (slice 12a stage 5, `db/seeds/120_demo_item_catalogue.sql`). From stage 3, not on the page: inactive items keep their accounts controlled; an inventory account closes its whole group; the group is checked on the bank and posting side only (db-reviewer W3).

**Rule statuses changed with this record** (status, `Last reviewed` 2026-12-02, the answer in the source). A rule is Confirmed only where the card asked what its whole statement says: BR-PUR-003 (c-11), BR-INV-001 (a-22), BR-SAL-005 (a-03, a-04), BR-TAX-003 (a-02), BR-TAX-004 (a-06), BR-TAX-024 (a-13, a-14), BR-PRL-002 (b-02), BR-PRL-005 (b-18), BR-PRL-007 (b-03), BR-PRL-010 (b-01), BR-PRL-011 (b-22), BR-PRL-013 (b-23), BR-PRL-018 (b-11), BR-TAX-002 (b-04), BR-TAX-017 (b-05), BR-TAX-019 (b-09), BR-TAX-020 (b-14), BR-TAX-021 (b-15); Superseded: BR-BIL-002 by BR-SAL-005. A Confirmed rule no use case enforces yet declares the gap in `Enforced by`. **Answered in part, kept Draft** (the answer in the source): BR-DIM-002 (c-19 is about manual entries; the item's default business line, D3b, revises it in 12b), BR-FIN-004 (a-28), BR-FIN-006 (c-45), BR-TAX-010 (a-08), BR-TAX-016 (a-10), BR-TRE-012 (a-35), BR-REP-002 (a-24), BR-PRL-015 (b-24), BR-PRL-016 (b-25; its BR-TAX-012 clause waits for a-18). One statement changed: BR-TAX-002 now names BR-PRL-002 as the base (conflict #9). Pointers to R1 to R3 were added to BR-PER-004, BR-INV-011, BR-SAL-017 and BR-PUR-001. Every other rule waits for the increment that designs it.

### 4j. Decisions taken for slice 12b, posting per item (user, 2026-12-02)

The user chose 12b before 12a-2 (the recommendation after slice 12a) and approved its use-case list, which the advisor reviewed first; a `prototype-scout` inventory of V136's per-item posting fed it (`registrarVenta29` L7453, the local invoice's `plan()` L13633 and `post()` L13635, `ledgerNormalizeDims` L3238, the lock L13415).

- **Scope:** a supplier invoice's INVENTARIO line debits its product's inventory account; a sale credits the customer's own sales account, else the item's, else the SALES role's (D3); the cost entry debits the item's cost account and credits the item's inventory account. The inventory account is **fixed on the product before the purchase posts**, under the product's lock, with the account the entry debits, so the ledger and the product always name the same account; the `stock_movement` trigger fixes it on every other path; the database proves the purchase's and the sale's entries against each product's fixed account. Products with movements when 12b is built are fixed on the INVENTORY role's account. No new endpoint, permission or screen; `INV_INVENTORY_ACCOUNT_FIXED` as designed in 12a. Use cases revised: UC-PAY-003/004, UC-SAL-003/004, UC-INV-002/005/014, a note on UC-INT-004. Rules revised (all Draft): BR-PAY-012, BR-SAL-014, BR-SAL-015, BR-DIM-002, BR-INV-015, BR-COA-007. ADR-0016 amendment 3 covers it; the architecture document is not revised.
- **Business line (D3b): the item's on its lines.** The lines that name an item (a purchase's INVENTARIO debit, a sale line's revenue credit, its cost debit and its inventory credit) carry the item's effective business line; the header's goes on the other lines (payables, IVA, the sale's debit) and on the lines of an item that names none. A mixed ticket splits its margin by business line, as V136 does (L7453). Not offered: a business line per line on the forms.
- **The cost entry: one inventory credit per sale line** (as V136, L7453), each beside its cost debit, instead of today's one summed credit.
- **Moved to 12a-2:** the buy and sell flags are enforced where they are created.
- **Kept different from V136 on purpose:** the customer's sales account before the item's (D3; V136 puts the item's first); the role as the fallback (V136's invoice refuses an item without accounts, L13499); a class change does not reset an item's accounts (12a); an account that requires a dimension refuses the posting (BR-JRN-013 as built; V136 never refuses, L3238).

Stages: 1 the product's fixed inventory account and `inventory.api.ItemAccounts`; 2 purchases; 3 sales; 4 web, demo and documents.

### 4k. Decisions taken for slice 12a-2, the item card (user, 2026-12-03)

A `prototype-scout` inventory of V136's item card fed the list (`astra-inv60-js` L13367-13429: the flags `meta()` L13375 and `INV61` L13426, read by `registrarCompra` L1496, the purchase-order module L13499, the import L13868, `registrarVenta29` L7453 and the counter's picker L11415; the code `autoCode62` L13389; the history tab L13408; the photo `loadPhoto62` L13393). Consumption, coverage days and origin have no reader in V136 outside the card itself (origin: only the card's test purchase, L13418).

- **Approved list:** UC-INV-015 (new: a product's purchase history, `GET /api/v1/products/{id}/purchases`, `product.read` with `supplier_invoice.read`); UC-INV-001 (filters for purchase, for sale, for consumption, origin; the pickers use them), UC-INV-002 (the card shows the flags, origin, main supplier, coverage days; the supplier only with `supplier.read`), UC-INV-004 and UC-INV-005 (the fields; a code left blank on a family or subfamily is generated; a change to SERVICIO turns "for purchase" and "consumption" off), UC-PUR-003 and UC-PUR-004, UC-PAY-003 (and through it UC-INT-004), UC-SAL-003 (the counter and services included) revised. Rules: BR-INV-017 (the use flags, checked where a line is created or changed, never on voids, returns or transfers) and BR-INV-018 (the generated code) new; the id after BR-INV-015 stays reserved for the factor (12c), as the increment's plan numbered it. Codes `INV_PRODUCT_NOT_FOR_PURCHASE` and `INV_PRODUCT_NOT_FOR_SALE` (422), checked at validation and again under the lock each document already takes. A new module edge `inventory` → `partners` for the main supplier (an `ACTIVO` supplier when named). Existing products: for sale on, consumption off, for purchase on for goods only; their origin stays blank until someone sets it (required on a new product).
- **Photo: its own slice after 12a-2**, which builds the file storage of `API_CONVENTIONS.md` section 10 (presigned upload to S3, a local stand-in); the photo is its first user.
- **An approved order's item marked "not for purchase" afterwards: its invoice line is refused**, as V136 does: the flag is checked on every new invoice line, whether an order backs it or not.
- **The generated code is `CLASS-FAMILY-NNNNN`** (for example `AB-BEB-00001`): one counter per family, no year, a typed code still allowed; recorded as an exception in BR-NUM-002 (Confirmed) and in BR-INV-018.

Stages: 1 origin, main supplier, coverage days and the generated code; 2 the flags with their enforcement in inventory, purchasing and sales together (a flag that can be turned off before it is enforced would mislead, the 12b lesson); 3 the purchase history; 4 web, demo and documents.

**As built (2026-12-03, commits b80f97c, d6a3fd8, 5e6b003, 8249218 and the fix round after):** the database sets a service's flags off itself when a service is inserted or a good becomes one (`product_service_flags_tg`; the seeds and fixtures insert services without the flags), and refuses a service made purchasable otherwise; a refusal found under a lock names the product but no line (`params.lineNo` only at validation); UC-INV-015 is served by `purchasing`, whose lines it reads, and shows the invoice's unit cost to `supplier_invoice.read` without `stock_cost.read`; naming or seeing a main supplier needs `supplier.read`; coverage days 0 to 999; a subfamily's products take its family's counter; the list screen offers no use or origin filter (the API has them, the pickers use them); no demo data changed (the demo's products keep no origin, as decided). Claude's choices, to confirm with the user.

### 4l. Decisions taken for slice 12a-3, the item's photo (user, 2026-12-04)

A `prototype-scout` inventory of V136's photo fed the list (`loadPhoto62` L13393: JPG, PNG or WebP up to 10 MB, reduced in the browser to a 240 px JPEG kept as a data URL in the item; "Quitar" `removePhoto62` L13394; the 82 px preview `photoHtml62` L13392 and the list's 40 px thumbnail L13399; no reader of the photo anywhere else, no log, no permission check).

- **Approved list ("Approved, start stage 1"):** setting a product's photo and removing it, the page and the list showing it, on a shared file store (ADR-0019) with its nightly clean-up, BR-INV-019. The set is two calls and the contract check takes one endpoint per use case, so it is written as UC-INV-016 (ask for the links) and UC-INV-017 (set), with UC-INV-018 (remove).
- **The local S3 stand-in:** the user asked what ResidentialView uses. It runs MinIO through the community build `pgsty/silo` (MinIO's own images are gone); BBA takes the same image (ADR-0011 amended), which passed the same checks as Versity S3 Gateway and RustFS. ResidentialView uploads through its backend; BBA keeps the presigned `PUT` and confirm of its accepted convention (ADR-0009, `API_CONVENTIONS.md` section 10).
- **"Thumbnails for previews and full size images when opening":** the photo is kept as picked (JPEG, PNG or WebP up to 10 MB) and a 240 px JPEG thumbnail of at most 200 KB is drawn in the browser beside it; the page and the list show the thumbnail, a click opens the photo.

Stages: 1 the file store (ADR-0019, `stored_file`, the S3 client, the stand-in in compose, the e2e stack and the tests, the purge); 2 the product's photo in the backend; 3 the web.

**As built (2026-12-04):** the confirm reads every part back (size, first bytes) and attaches both or neither; a confirm the store does not answer is a 503 with `Retry-After`; the purge runs outside any transaction, an hour after an upload's expiry, deletes a row only once its object is gone, and goes row by row past a released file a product still names (db reviews of 2026-12-04). Choices to confirm: the full photo keeps its metadata (a phone's photo may say where it was taken); the server cannot tell that a thumbnail depicts its photo; asking for uploads has no limit; a confirm holds the product's lock while it reads the store, so a slow store can make a write of that product wait; the presigned links change on every read, so the browser does not cache the thumbnails across reads; the page shows the photo at 128 px (no 82 px size in the system).

## 5. Next steps

1. The user answered section 4a on 2026-12-01. Next: a proposal to split the **foundations** increment (item master with class and accounts per item, presentation and factor, price setting, opening stock load if asked, the journal's partner and entry classes, reversal date) and its use-case list, sent for approval. **No use case is edited before that approval.** Then use cases and rules are written or revised (skills `write-usecase`, `add-business-rule`), one increment at a time. Before proposing an ADR, consult the advisor.
2. Fixed in the same commit as the first version of this record: the stale parity rows (D), with wording only.
3. Nothing is left unscanned at block level. When payroll, fixed assets, notes or the dashboards come up, their V52 parity tables stay valid for V136 (their blocks are identical); only the line numbers moved.
