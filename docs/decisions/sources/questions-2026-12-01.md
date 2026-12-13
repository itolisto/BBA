# Plan: compare the five CFO/CPA manuals with BBA CORE and update "Decisiones BBA CORE"

## Context
- The client's CFO/CPA wrote five manuals (`docs/prototype2/*.pdf`, V135, 2026-11-29). The earlier review (`docs/reviews/2026-12-01-prototype-v136-and-manuals.md`) compared them at module level and recorded the user's decisions of 2026-12-01 (4a, 4f, 4g). The question page was last changed on 2026-11-27, so it knows nothing of them.
- This pass: three read-only agents read all 5 manuals page by page against our use cases, rules and code (working tree clean, HEAD d389f4b). I read the whole page and its 10 stored answers myself.
- Page: https://claude.ai/artifact/6Ju5KP3xsT7P5qRaNb4fNG, slug `2afd6dec-fa7b-46a2-a26c-f1df60aaf321`, version `1795790412-a4e5`, read = owner. Static HTML plus a `DATA` object; answers live in the `answers` collection (doc id = question id; fields choice, other, note, by, at).
- User choices (this session): a **4th tab** for the client's CFO / engineers; **record on the page** the answers that the 2026-12-01 decisions already give.

## Defects found on the page (fix in the same publish)
1. `DATA.questions` stops at a-31. **a-32..a-36 have cards and are in `views[].qids`, but not in `questions`**, so their radio buttons do nothing (`if(!Q[id]) return`) and "Copiar mis respuestas" in Contabilidad throws (`q.rules` of undefined). Add the 5 entries (options read from the cards).
2. The a-32..a-36 and c-16 cards exist in the HTML; check each card has an entry after the rebuild (script check: card ids == question ids == view qids).
3. Header says "77 preguntas en tres grupos"; tabs grid is `repeat(3)`; both change with the 4th tab.

## Findings that change existing cards (verified against the card text I read)
| Card | Change |
|---|---|
| c-07 | **Record answer (b)**. The note leads with the scope: *manual entries only, documents unchanged.* Decided 2026-12-01 (B3, D6) for manual entries: the reversal takes a date in an open period, on or after the original's; document voids keep the original's date (own design later). Reversals become class RV (D1). Manual MT-CT-01 p.10 proposes the same. The only recorded answer. |
| c-06 | The card's own fact stays correct (the prototype creates the period: MT-CT-01 p.7 V135 finding `ledgerEnsurePeriod`; the periods block is unchanged in V136). Add: the manual's PROPUESTA is to prohibit that creation and refuse (p.7, p.18 test 08), which is what BBA CORE does (BR-PER-004). Leave unanswered; the user confirms. (Not "V136 refuses": only the opening-load screen refuses.) |
| c-11 | Fact "usa el subtotal sin IVA" is true only of V52. V136 stores and compares the total with IVA (L13573, L13581, L13631), as we built it. Add that. Leave unanswered: BR-PUR-001/003 stay Draft until the user answers. |
| a-01 | Fact "2106 / 2118" is V52. V135/V136 Treasury posts to **211020204 Retenciones por pagar** and refuses without it (MT-TS-01 p.6; V136 L16024). New option: "211020204 (la del manual)". |
| a-17 | Fact is V52. V135/V136 withhold per invoice **at payment**, 5 % to Q30,000 and 7 % above, none under a Q2,500 base (MT-TS-01 p.6; B1 adopted "at payment" on 2026-12-01). Add; the card still asks the CPA. |
| a-09 | Fact "no existe retención de IVA" is stale for the receipt side: V135 records a customer's 15 % withholding to 112020106 (MT-TS-01 p.7; Q2,500 floor only in V136). Keep a-09 for ASTRA as agent; new card for the customer side. |
| a-04 | Add: V135 sales split the ticket total once and spread the base over lines; purchases per line (MT-VT-01 p.5; MT-CO p.4). Third option: "un redondeo por documento y se reparte por líneas". |
| a-22 | Add: MT-IN-01 p.6 "promedio móvil, no PEPS" (same as ours). |
| a-25 | New option: preliminary folio typed by the user (7 digits), totals per folio and running totals (MT-CT-01 p.15). |
| a-24, a-26, a-27, a-28 | Add one line: the manual defers each to the CPA (MT-CT-01 p.14-15, p.17, p.19), no answer. a-27: V136 types one rate per import file, no Banguat lookup. |
| a-29 | Fact "no hay carga de inventario inicial" is V52. V136 has it (L13417; MT-IN-01 p.7): counter-account "patrimonio autorizado". New options with V41 codes: 311010101 Socios, 311020101 Resultados Acumulados, 311040102 Ganancia período anterior. Loading itself is decided (D8, slice 12f). |
| a-30 | Still true (no counts, no outgoing adjustment in V136 or the manuals). |
| a-32 | V135 posts nothing for a cash difference; the shift closes "para revisión" (MT-VT-01 p.8). Add. |
| a-34, a-35 | MT-VT-01 p.14 expects processor withholdings in a future card settlement, no rate; MT-TS-01 p.15 defers reconciliation to a separate manual. Add. |
| a-11 | MT-VT-01 p.14 proposes INFILE through the backend. Add; contingency policy becomes a new CFO card. |
| c-03, c-05, c-08, c-09, c-13, c-16 | Manuals agree. No edit (c-03 gets two follow-up cards). |

## New cards (ids continue each group; 60-odd manual points merged into about 45 cards)
Format of every card as the page has it: title, `rules`, a "Hoy en BBA CORE" fact, a "Qué dice el manual" fact (page + tag V135 / PROPUESTA), options, plus the standard "Necesito más información" / "Ninguna" options. Source key: **TS** = MT-TS-01 (agent 1), **VT** = MT-VT-01, **IN** / **CO** = MT-IN-01 / MT-CO (agent 2), **CT** = MT-CT-01 (agent 3).

**Mauricio, new sections split by build order (c-17..): "Fundamentos" (journal, items, reports), "Anticipos y pagos", "Compras e importaciones", "Caja y ventas", "Más adelante".** Cards 10 and 12 below were **deferred by the user on 2026-11-28** (comparatives, annual budget): put them in "Más adelante" with that fact stated, as ready-to-answer for when they come back.
1. PO authorisation in one step, or review plus authorisation above Q5,000 (CO p.5; BR-PUR-001/002; ADR-0017) 
2. Payment condition (credit / cash / advance), days and method on the PO, inherited by the invoice (CO p.4; BR-PUR-006, BR-PAY-007)
3. Receiving more than the order's pending quantity: never / with another person's authorisation / tolerance % (CO p.18; BR-PUR-004; D4 covers price only)
4. Partner on journal lines: one per entry / per line, optional / required on subledger accounts (CT p.8-9; D2 proposed, unanswered; BR-JRN-013)
5. Manual entries on customer, supplier or inventory accounts: free / with partner and a permission / refused (CT p.11; BR-JRN-011, BR-TRE-005)
6. Who fills missing dimensions: only the screen / the server from account rules, with the rule version stored (CT p.5; BR-DIM-002, BR-JRN-013)
7. Entry classes a person may pick on a manual entry: DI / DI+AJ / DI, AJ, AP, CI with a permission (CT p.8, p.10; BR-NUM-001)
8. Reopening a period: permission and motive (today) / needs another person's approval (CT p.7; BR-PER-003)
9. Checks before a period close: none / informative checklist / blocking checks (CT p.7; BR-PER-002/005)
10. Statements: comparative column (deferred / last year if data / user's period), balance sheet at any date and result over any range (CT p.14; BR-FIN-003..005)
11. Changes in equity by component, with marked accounts, or by level-3 account (CT p.15; BR-FIN-006)
12. Annual budget per account: deferred / per account and year / per account and dimension (CT p.5; BR-COA-004)
13. Foreign currency on entries: GTQ only until imports / currency, original amount and rate per line (CT p.17; BR-INT-003, BR-JRN-007)
14. SAT bulk record: all-or-none (today) / result per document, safe retry (CT p.19; BR-INT-005)
15. DTE lines mapped to items with a supplier-code equivalence table (CO p.6; BR-INT-004/005)
16. Advances: who records (purchasing, Treasury pays with approval / one Treasury operation), applied in part to several invoices or whole, refund of the remainder, PO required or not (CO p.8; TS p.5, p.8; BR-PAY-006/013/017/018)
17. Customer advances and credit balances: accepted as a liability and refundable / declared advances only / not accepted (TS p.5, p.7, p.9; BR-SAL-017/019). Account and IVA go to Contabilidad.
18. A payable order with unsettled advances: block until settled / apply automatically / warn only (TS p.8)
19. Opening stock load: who approves, whole or thousandth quantities, by file or by item, one cut-off date or any open date with no movements (IN p.7, p.13; BR-NUM-001 AP, BR-INV-009)
20. Internal consumption (outflow without a sale): not now / to the item's or class's account with another person / account chosen at entry (IN p.3-5, p.12; BR-INV-015)
21. Unique reference on receipts, cash deposits and bank movements: unique per bank account / warn only / payments only (TS p.4, p.12; BR-SAL-018, BR-POS-002)
22. POS: require the transfer reference and the card voucher authorisation number (VT p.6, p.14; BR-POS-003, BR-TRE-014)
23. POS: price change at the sale: never / own permission / supervisor with a reason / free as today (VT p.4-5; BR-INV-006, BR-SAL-006; the server accepts any price today)
24. POS: shift per cashier and branch (today) / per terminal; branches authorised per user (VT p.3, p.13-14; BR-POS-001, BR-SAL-016)
25. Cash difference: review of every difference (limit Q0, the manual) or above Q100 as today (VT p.8, p.13 test 12; BR-POS-007). Only the default changes.
26. Cheque printing (amount in words, NO NEGOCIABLE, non-editable payee, reprint log): yes / no / receipt only (TS p.6, p.10, p.12; BR-PAY-016/018)
27. ACH only to another bank and "electrónico" only to the same bank; BancaSAT as a payment method (TS p.4; BR-PAY-006/015)
28. Employees as payees (advances, expense reports) now or with payroll; employee credit at the POS now / with payroll / never (TS p.5, p.9; VT p.5-6, p.14; BR-PAY-006, BR-SAL-004). Any salary deduction goes to the labour lawyer.
29. Closed import that needs a correction: no reversal, adjust with a new document / reversal by another person while stock untouched / reversal with cost adjustment (CO p.12; BR-INV-012)
30. Purchase reports: reorder with pending orders, cost history, purchases by supplier: all now / reorder only / later (CO p.13; IN p.10)
31. Foreign supplier: identified by country and foreign tax id instead of NIT, or a generic NIT (CO p.9; BR-SUP-004/007)

**Contabilidad, new sections "Retenciones y pagos" and "Importaciones, anticipos y cierre" (a-37..)**
1. ISR on partial payments: all at the first payment (V136) / proportional to each instalment / at the payment that settles (TS p.6; BR-TAX-009, BR-PAY-004)
2. ISR withholding certificate and due date: BBA issues it / SAT issues it and BBA keeps the number; due 10th calendar day / first 10 business days (TS p.12; BR-PAY-005; BR-TAX-009 cites ten business days, not re-read)
3. Do customers withhold IVA from ASTRA (15 % to 112020106, certificate, eligible cases): yes / no. Also whether a receipt records the withheld part (TS p.7; BR-TAX-011; UC-SAL:1918)
4. Accounts allowed on a payment's adjustment lines: any posting account except controlled ones / a list set by Contabilidad / any, with an extra approval (TS p.5-6; BR-PAY-018, BR-TRE-005)
5. Advances to suppliers and import costs: 112040105 for both (manual) / separate sub-accounts / other. Also 112040104 and 112040103 exist in the chart (TS p.5, p.9; CO p.8-10)
6. Customer advance liability: account, and whether IVA or an invoice is needed when received (TS p.5, p.9)
7. Withholdings on advances: none until applied to an invoice (manual) / withhold on delivery (CO p.8; BR-TAX-009)
0. **Inventory, sales and cost accounts per item class (review 4d, 4a B2; gates slices 12a/12b):** confirm the manual's suggestion 113010201, 113010101, 113020101, 113020401 for inventory classes (the chart also has 113020201 Llantas, not in the manual's class RE); sales and cost accounts per class; whether the company default stays the system roles (MT-IN-01 p.5, p.10; BR-INV-015, BR-COA-007)
8. Cash deposit confirmed by Treasury (review 4a marks A3 "waits for the CPA: No"; send it to Contabilidad only for the account choice, with a note that Mauricio decided the principle): Cash to "Depósitos en tránsito" then bank / no entry until confirmed, then Cash to bank / Cash to bank on confirmation (VT p.8, p.13; BR-POS-002, BR-TRE-005/011). Closes design question A3.
9. Associate discount on the DTE and in the ledger: discount per DTE line with net revenue / gross revenue plus a discount account / header discount (VT p.5; BR-SAL-006, D5). With a-11.
10. Import exchange rate: typed per file with a documented source / Banguat at the commercial-invoice date / at the DUCA date / each document at its own date; six decimals (CO p.9; BR-INT-003)
11. Foreign supplier balance and exchange difference: fixed GTQ (V135) / USD balance, difference at payment to 613010105 / 613010204 / plus month-end remeasurement (CO p.9, p.12; a-27)
12. Import allocation base: Q value, cents by largest remainder (V135) / units / by category (weight or volume for freight) (CO p.11)
13. Import cost categories: the V135 catalogue; which are capitalisable; non-attributable costs; who creates or deactivates a category (CO p.10, p.17)
14. Import transit account: 112040105 shared with advances / own "Importaciones en tránsito" account; confirm 211010105 for the foreign supplier (CO p.9-12; BR-COA-006/007, BR-SUP-010)
15. IVA on imports (DUCA): VAT-credit document listed in the purchases book / other treatment (CO p.10; BR-PAY-008, BR-TAX-016)
16. Import close: expenses recorded or recorded and paid, advances without balance; stock dated on the day of closing (BR-INV-009/011) or arrival date (CO p.12, IM-04)
17. Withholding on payments abroad for goods (CO p.9, p.17; BR-PAY-010)
18. Year-end closing entry (A1 adopted, procedure open): which accounts, date (31 Dec / separate closing period / opening entry only), who posts, how voided, and a state of the fiscal year that blocks a second closing (CT p.7, p.10, p.14, test 15; BR-FIN-007)
19. Subledger accounts: which accounts are "auxiliares" for the partner rule: customers, suppliers, advances 112040105, employees (CT p.9)
20. Final issue of the books, with a log of each issue and consumed folios (CT p.15; BR-REP-001, ADR-0010); with a-25
21. Asset DTE in the SAT bulk record: exclude them / record as expense as today (CT p.19; BR-INT-005)

**CFO / engineers of the client, new 4th tab "Cliente: CFO e ingeniería" (d-01..)**
1. Separate goods receipt with a "received, not invoiced" account (CO p.7, p.17; BR-INV-011, BR-PUR-004) — review 4e
2. FEL certifier INFILE: confirm; policy on rejection, contingency and cancellation; live DTE validation (VT p.12-14; CO p.6; ADR-0018; with a-11)
3. "Debe existir un único período abierto" (CT p.7): one period for a date, or one open month at a time? The second reading conflicts with BR-PER-004
4. Multi-company: **gated**. Review 3B says not to raise it against ADR-0004 before V136's "company" model is read (is it only the ERP/DEMO switch?). At execution, first run `prototype-scout` on V136 (`ERP|DEMO` store key, `empresa`, the BBA46 view); add the card only if it shows separate legal entities, else park it.
5. Calibration and bank formats for printed cheques, if Mauricio's card (cheque printing) is answered yes (TS p.6, p.14). Add only as a follow-up inside that card's note, not as its own card (the POS terminal question is Mauricio #24).
6. Do the acceptance tests of the manuals (T01-T14, IN-01..14, CO-01..10, IM-01..06, CT 01-18) remain the client's acceptance list? One card.

**Parked (record in the review, not on the page; low value or no decision yet):** POS quantity 1-999 integers; one code space for internal code and barcode; several warehouses per branch and lots; quotation reference over Q5,000 (V136 has none); printing a journal entry with signatures; ticket reprint; 12 MB limit of DTE files; fixed cost centres CC-02/CC-03; stored hash per DTE.

## How to build the new page (after approval)
1. Pull the live page as a file (`read_file` / `read_artifact`), keep the page's own head, styles, script. No change to its script logic except: 4 views (CSS `repeat(4,…)`, header text, tab), nothing else.
2. A generator script in the session scratchpad (not in the repo): one spec (JSON) → HTML cards (same markup as today's) + `DATA.views[].qids` + `DATA.questions` + section counts + TOC. Reuse the page's card template exactly, including the two standard options.
3. Existing cards: patch `facts`, add options where listed above, never touch stored keys a/b/c.
4. Add the 5 missing `questions` entries; self-check: every `.card[data-q]` id has a question and sits in exactly one view; options in the card equal options in `DATA`; counts per tab equal the cards.
5. Before publishing: load `ExitPlanMode`-independent tools with ToolSearch (`db_write`, `db_get`), call `guide` topic `pages` (and `design` if markup changes), re-read the live version id just before publishing (conflict check), strip the publish skeleton from the saved file as the memory note says. Publish (publish_files or publish_version with `shared_live` per the artifact's read mode). Then `db_write` the one answer, c-07 (format of the earlier ones: choice `b`, `by: null`, note "Respondida en conversación el 2026-12-01 …; registrada por Claude"). This write is also the test of the save path.
6. Browser check of the published page **without saving any answer**: 4 tabs and counts, progress bar, filters, "Copiar mis respuestas" in every tab (this exercises the a-32..a-36 fix), c-07 shown as answered. The a-32..a-36 fix is proven by the script check, not by writing answers (the page has no remove, and a browser save would stamp the user's id into the live `answers` collection).

## Repo records (small, same session, uncommitted until the user asks)
- `docs/reviews/2026-12-01-prototype-v136-and-manuals.md`: new section **4h** "Question page brought up to date after the full manual comparison": the card list, the c-07 recording, the parked items, and the stale wording found in our own records (BR-PUR.md:7,10; BR-INV.md:59; UseCase-INV.md:15, :68, to fix with the next edit of those files, not now).
- Memory: update `bba_prototype_v136_manuals` (page version, new ids) and `legal_audit_2026_11` (page now four tabs, 77 → new total).
- No rule or use case is edited. Decided items stay decided (4a/4f/4g); no card re-asks them.

## Verification
- Script check on the generated HTML (ids, counts, options, JSON validity) before publishing.
- Browser check of the published page, as above.
- Read the page back through `read_artifact` and diff the counts against the plan: Mauricio 16+31, Contabilidad 36+22, Laboral 25, CFO 4 or 5 (depends on the multi-company gate).

## Appendix: card spec in Spanish (the content to generate; sources in the agent reports are summarised here so a context reset loses nothing)
Every card also carries the standard options "Necesito más información" and "Ninguna de estas opciones". Facts: **Hoy en BBA CORE** (file:line given) and **Qué dice el manual** (page, tag). Options are `letter) label — explanation`.

### Mauricio
- **Fundamentos**
  - c-17 ¿El socio va por partida o por línea? [BR-JRN-013, BR-JRN-005] a) Uno por partida, copiado a cada línea — lo que hace el prototipo; b) Por línea, opcional, obligatorio en cuentas marcadas como auxiliares — propuesta del manual (D2); c) Por línea, obligatorio en cuentas de clientes y proveedores, sin marca nueva. Hoy: sin socio en la partida (UseCase-JRN.md:16, :78). Manual: CT p.8-9 (V135 copia; PROP por línea).
  - c-18 ¿Se puede usar una partida manual contra cuentas de clientes, proveedores o inventario? [BR-JRN-003/011, BR-TRE-005] a) Sí, libremente (hoy); b) Sí, con socio y un permiso de regularización; c) No: se corrige desde el módulo de origen. Hoy: nada lo impide (JournalService.kt:475-500). Manual: CT p.11.
  - c-19 ¿Quién completa las dimensiones que faltan en una partida? [BR-DIM-002, BR-JRN-013] a) Solo la pantalla sugiere (hoy, decisión 2026-11-20); b) El servidor completa lo ausente con la regla de la cuenta y guarda la versión de la regla; c) Además, sucursal predeterminada o restringida por cuenta. Manual: CT p.5 PROP.
  - c-20 ¿Qué clases de partida puede elegir quien registra una partida manual? [BR-NUM-001] a) Solo DI; b) DI y AJ (ajuste); c) DI, AJ, AP y CI, con CI solo con un permiso de cierre. Hoy: la partida manual es DI (V20261127120200__jrn_deposit_correction_type.sql:22). Manual: CT p.8, p.10.
  - c-21 ¿Para reabrir un período hace falta la aprobación de otra persona? [BR-PER-003, BR-APR-001] a) No: permiso `period.reopen` y motivo (hoy); b) Sí, con el plan de aprobación del período. Manual: CT p.7 PROP.
  - c-22 ¿El cierre de un período exige verificaciones previas? [BR-PER-002/005] a) Ninguna fuera de los documentos pendientes (hoy); b) Lista de control informativa (bancos conciliados, balanza cuadrada); c) Verificaciones que bloquean. Manual: CT p.7.
  - c-23 Cuentas con inventario: ¿quién aprueba la carga inicial, en qué cantidades y con qué fecha? [BR-NUM-001 AP, BR-INV-009] aprobador: a) al guardar, con permiso, b) otra persona, c) Contabilidad aprueba el lote; cantidades: enteras / milésimas; captura: por artículo / archivo; fecha: cualquier fecha de período abierto sin movimientos / una fecha de corte. Manual: IN p.7, p.13. (Carga ya decidida: D8, 12f.) Dividir en dos tarjetas si es necesario.
  - c-24 ¿Consumo interno (salida sin venta)? [BR-INV-015] a) No por ahora; b) Salida a la cuenta de consumo del artículo o clase, autorizada por otra persona; c) Salida con cuenta elegida al registrar. Manual: IN p.3-5, p.12.
- **Anticipos y pagos**
  - c-25 Anticipos a proveedores: ¿quién los registra y cómo se aplican? [BR-PAY-006/013/017/018] a) Compras registra; Tesorería paga con aprobación, como un pago; b) Una sola operación de Tesorería para todo desembolso (propuesta); aplicación: parcial a varias facturas con saldo abierto / total a una factura / además devolver el sobrante; ¿la orden es obligatoria? opcional / obligatoria. Manual: CO p.8; TS p.5, p.8.
  - c-26 Anticipos de clientes y saldos a favor [BR-SAL-017/019] a) Sí, como pasivo, aplicable y devolvible; b) Solo anticipos declarados, nunca sobrepagos; c) No, como hoy. Hoy: un cobro se aplica completo (BR-SAL.md:168). Manual: TS p.5, p.7, p.9. Cuenta e IVA → Contabilidad.
  - c-27 Una orden con anticipos sin liquidar: a) Bloquear hasta liquidarlos (V135); b) Aplicar el anticipo a la factura automáticamente; c) Solo advertir. Manual: TS p.8.
  - c-28 Referencia única también en cobros, depósitos y movimientos bancarios [BR-SAL-018, BR-POS-002, BR-TRE-004] a) Única por cuenta y referencia normalizada; b) Solo advertir; c) Solo en pagos (decidido). Hoy: solo cheques (SupplierPaymentService.kt:248). Manual: TS p.4, p.12.
  - c-29 ¿BBA CORE imprime el cheque (monto en letras, NO NEGOCIABLE, beneficiario no editable, bitácora de reimpresiones)? [BR-PAY-016/018] a) Sí; b) No, solo registra el número; c) Solo el comprobante. Hoy: aplazado (UseCase-PAY.md:16). Manual: TS p.6, p.10, p.12.
  - c-30 Medios: ¿ACH solo a otro banco y «electrónico» solo al mismo banco? ¿Se agrega BancaSAT? [BR-PAY-006/015] a) Validar el banco destino; b) Sin validación; BancaSAT: sí / no. Manual: TS p.4.
  - c-31 Empleados: ¿se les paga desde Tesorería (anticipos, viáticos) y se liquidan? ¿Crédito de empleado en la tienda? [BR-PAY-006, BR-SAL-004] a) Ya; b) Con nómina (UC-PRL); c) No. Descuento salarial → asesoría laboral. Manual: TS p.5, p.9; VT p.5-6, p.14.
- **Compras e importaciones**
  - c-32 ¿La orden de compra se autoriza en un solo paso? [BR-PUR-001/002, ADR-0017] a) Un paso a cualquier monto: otra persona con el permiso del nivel (manual); b) Dos pasos sobre Q5,000 (hoy); c) Un paso hasta Q25,000 y dos arriba. Manual: CO p.5.
  - c-33 ¿La orden y la factura llevan condición de pago (crédito, contado, anticipo), días y medio? [BR-PUR-006, BR-PAY-007] a) Solo los días del proveedor (hoy); b) La orden propone y la factura hereda, editable según política; c) Editable solo con permiso. Manual: CO p.4.
  - c-34 ¿Se puede recibir más de lo pendiente de la orden? [BR-PUR-004] a) Nunca (hoy); b) Con autorización de otra persona; c) Con tolerancia en %. Manual: CO p.18 CO-04 (PROP).
  - c-35 ¿Al vincular un DTE se mapean sus líneas a artículos? [BR-INT-004/005] a) No (hoy); b) Tabla de equivalencias código del proveedor → artículo; c) Solo en DTE con orden. Manual: CO p.6.
  - c-36 Registro masivo del SAT [BR-INT-005] a) Todo o nada, hasta 50 (hoy); b) Resultado por documento, reintento seguro. Manual: CT p.19 PROP.
  - c-37 Corregir una importación cerrada [BR-INV-012, BR-APR-007] a) No se revierte; se ajusta con un documento nuevo; b) Reversión por otra persona si el stock no se movió; c) Reversión con ajuste del costo vendido. Manual: CO p.12.
  - c-38 Proveedor del exterior: ¿país e identificación fiscal extranjera en lugar de NIT? [BR-SUP-004/007] a) Sí; b) NIT genérico. Hoy: NIT obligatorio; régimen no residente bloquea la factura. Manual: CO p.9.
  - c-39 Reportes de compras: reabastecimiento con órdenes pendientes, historial de costos, compras por proveedor [BR-INV-004 no cambia] a) Los tres; b) Solo reabastecimiento; c) Después. Manual: CO p.13; IN p.10.
- **Caja y ventas**
  - c-40 Referencias en caja: ¿se exige la referencia de la transferencia y el número de autorización del voucher? [BR-POS-003, BR-TRE-014] a) Obligatorias; b) Opcionales; c) No, como hoy. Manual: VT p.6, p.14.
  - c-41 Precio en la venta: ¿puede cambiarse? [BR-INV-006, BR-SAL-006] a) Nunca; b) Con permiso propio; c) Con supervisor y motivo; d) Libre, como hoy (el servidor acepta cualquier precio: SaleService.kt:293). Manual: VT p.4-5.
  - c-42 Turno de caja por cajero y sucursal (hoy) o por terminal; sucursales autorizadas por usuario [BR-POS-001, BR-SAL-016] Manual: VT p.3, p.13-14.
  - c-43 Diferencia de arqueo: ¿revisión de otra persona para toda diferencia (límite Q0) o sobre Q100? [BR-POS-007] Solo cambia el valor inicial. Manual: VT p.8, p.13 test 12.
- **Más adelante (diferidas el 2026-11-28)**
  - c-44 Comparativos: a) Diferido; b) Año anterior si hay datos; c) Período elegido; más balance a cualquier fecha y resultados por cualquier rango [BR-FIN-003..005]. Manual: CT p.14.
  - c-45 Cambios en el patrimonio por componente (capital, reservas, resultados; aportes, dividendos, traslados) con cuentas marcadas, o por cuenta de nivel 3 (hoy) [BR-FIN-006]. Manual: CT p.15.
  - c-46 Presupuesto anual: a) Diferido; b) Monto por cuenta y año; c) Por cuenta y dimensión [BR-COA-004]. Manual: CT p.5.
  - c-47 Moneda extranjera en partidas: a) Solo GTQ hasta importaciones; b) Moneda, monto original y tipo de cambio por línea [BR-INT-003, BR-JRN-007]. Hoy: `currency CHECK = 'GTQ'`. Manual: CT p.17.

### Contabilidad (a-37..; listed in the order of the plan above; titles to write from the plan lines, options from the plan lines)
Sections: "Retenciones y pagos" (cards 1-4, 17, new class-accounts card), "Anticipos, caja y descuento" (5-9), "Importaciones" (10-16), "Cierre y libros" (18-21). Each card: facts (Hoy en BBA CORE + manual page) as in the plan; options are the ones separated by `/` in the plan line. Keep a-37 (ISR parcial) with the exact options: a) Todo en el primer pago (V136, `existingISR119`); b) Proporcional a cada abono; c) En el pago que liquida. Card 3 (IVA retenido por clientes): a) Sí, 15 % del IVA a 112020106, solo en casos elegibles y con constancia; b) No. Card 8 (depósito): a) Caja a «Depósitos en tránsito» y luego a Banco al confirmar; b) Sin asiento hasta confirmar; luego Caja a Banco; c) Caja a Banco al confirmar con la fecha del depósito.

### CFO (d-01..)
d-01 Recepción física separada con cuenta «recibido pendiente de factura» (a Factura = recepción, hoy; b La recepción mueve stock y acredita la cuenta pendiente; c Recepción solo física sin asiento) · d-02 INFILE: confirmar, y política ante rechazo, contingencia y anulación (a Sigue vendiendo y certifica después, como hoy; b Contingencia de SAT o certificador; c Detiene ventas) y validación en línea del DTE · d-03 «Debe existir un único período abierto» (a Un período para esa fecha; b Un solo mes abierto a la vez) · d-04 Multi-empresa (condicionada a la verificación de V136) · d-05 Pruebas de aceptación de los manuales.
