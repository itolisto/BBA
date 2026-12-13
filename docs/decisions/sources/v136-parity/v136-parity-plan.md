# Plan: close the gaps with prototype V136 (draft for approval, 2026-12-06)

Sources: a fresh `prototype-scout` inventory of V136's final menu, button-only screens and features (2026-12-06); an Explore sweep of every
`backend/usecase/` parity table (about 95 open gaps, about 150 deliberate differences); review 2026-12-01 (sections 3, 4a, 4f, 4i-4l);
review 2026-11-20 (P1-P7 closed, P8 half, P9 open); the increment-12 proposal. Nothing is edited before approval. Each slice still stops for
its own use-case list (recorded convention); rules change with their use cases (`add-business-rule`); sizes S/M/L, no dates.

## 1. What "match V136" means here (question Q1)

V136 itself is not a complete spec: its payroll screen is a commercial demo view, the depreciation run is unreachable, internal consumption
is a placeholder, and it has no year-end close or stock count. The user has already adopted, beyond V136: the manuals' proposals (4a), the
rules registry (BR-PRL, BR-AST, BR-BIL...) and the closing entry (A1). Proposed target: **every screen and action V136 reaches from its menu,
plus what the user adopted from the manuals and the rules registry; minus the deliberate differences already recorded (section 3).**

## 2. Backbone: V136 screen by screen

Status: **B** built · **D** different on purpose (recorded) · **P** decided, not built (record cited) · **N** never decided · **X** blocked outside.

### Dashboards
| V136 | Status |
|---|---|
| Inicio Ejecutivo, Junta Directiva, Centro de Control | B (11a-2, 11b) |
| Panel de Control | N (our Centro de control covers checks; "endeudamiento" stays out, REP:219) |
| Gerencia | N |
| Rentabilidad por Cliente | P-deferred by the user 2026-11-28, no slice |
| Budget columns, semáforo, sparklines | N / budgets deferred 2026-11-28 |

### Finanzas y Contabilidad
| V136 | Status |
|---|---|
| Diario, Mayor, Balance, Resultados, Comprobación, Patrimonio, Plan de cuentas, Períodos, Dimensiones | B |
| Partidas masivas SAT/FEL (DTE inbox) | B (10b); XML/XLSX import P (B4); DTE-line → item map settled as built (c-35, review 4i) |
| Tipo de cambio Banguat | P (10c, brought back by decision O) |
| Partida de diario: entry classes, partner, reversal date | P (12e: D1, D6, c-17 a, a-56 b, c-20 c) |
| General ledger for all accounts; trial balance over any range | P (B4) |
| Account inactivation | P (B4) |
| Two open months, forced close, late document posting | P (R1; ADR) |
| Reopening approved by another person; checks before a close | P (c-21, c-22) |
| Income statement sub-rows (P9), equity by dimension (P8 half) | X accountant (BR-FIN-004, 11a-2-B) |
| Comparatives (c-44 c), annual budget per account (c-46 b) | P by answer, but deferred by the user 2026-11-28 (Q3) |
| Year-end closing entry (A1, c-20 CI) | X a-55 (no value anywhere) |
| Legal folios | X the law (BR-REP-001) |

### Cuentas por pagar / Compras
| V136 | Status |
|---|---|
| Saldos, proveedores, configuración, aprobación | B (config. tabs D) |
| Órdenes: one step up to Q25,000 | P (R3) |
| Presentation and factor; price difference authorised | P (12c, D4); c-34 quantity above order authorised P |
| Facturas, gastos (lines), pagos | B; "record and pay" screen P (A4); expenses without an invoice N |
| Retenciones ISR + pay to SAT, ISR at payment | P (B1, a-01, a-37 a, a-38 c) |
| Advances (supplier, import, employee) | P (c-25 a, c-27 a, a-43 a, a-45 a) |
| Importaciones (IMP, DUCA, allocation, close) | P (a-48..a-54, c-37 a, c-38 a, a-41 a) |
| Consultas: cost history, purchase reports | B (item purchase history); three reports P (c-39 a) |
| Reabastecimiento report | N (not the low flag, BR-INV-004) |
| Payment: unique references, adjustment/offset lines, ACH destination check, employees/customers as payees | P (B1, c-28, c-30 a, c-31 a) |
| Supplier offsets (compensación) | N |

### Ventas y Clientes
| V136 | Status |
|---|---|
| Facturación, clientes, aprobación, cuentas por cobrar, cobros, POS, caja | B |
| POS mixed cash + card | P (B3) |
| POS references required, price change with supervisor, terminals, Q0 limit | P (c-40, c-41, c-42, c-43) |
| Employee credit at POS | P after payroll |
| Associate price, price per branch with history, margins | P (12d, D5, a-47 a); margins view N |
| Notas de crédito / débito | P (7c) but X conflict #6 / a-05 |
| Cotizaciones | N ("later, not planned") |
| Facturación masiva | P (UC-BIL, increment 9) — **depends on payroll's verified hours (BR-BIL-001)** |
| Customer advance with its invoice | P (R2) |
| Customer withholds 15 % IVA → 112020106 | P (a-39 a) |
| Void until end of month, then credit note | P (a-12) |
| Returned cheque: administrative note | P (a-36) |
| Cash differences: shortage receivable, overage income | P (a-32) but X account codes |
| Customer/supplier statement of account | N |

### Tesorería (V136 T109)
| V136 | Status |
|---|---|
| Bank accounts, movements, reconciliation, card settlements | B |
| Deposits pending until Treasury confirms (in transit) | P (A3, a-46 a) |
| Emitir cheque / transfer / ACH tray, movements issued, bank book | B in part (payments, movements); one tray N |
| Cheque printing | D (c-29 b: no printing) |
| Flujo de caja: history, projection, commitments, scenarios, rubros | Cash flow deferred by the user 2026-11-28; commitments/scenarios/rubros N |
| Processor withholding at settlement | X a-34 |

### Inventarios / Fijación de precios
| V136 | Status |
|---|---|
| Artículos, clases, existencias, libro, traslados, photo, card | B |
| Carga inicial | P (12f, c-23 a, a-29 c) |
| Listas de precios, historial | P (12d) |
| Internal consumption | P (c-24 c; V136 placeholder only) |
| Shrinkage | P (a-30) but X account code |
| Stock adjustments, physical counts | N (V136 has none) |

### Activos fijos
| V136 | Status |
|---|---|
| Maestro, existencias por ubicación, libro | P (BR-AST, a-20, a-21, a-23); depreciation run from the rules (V136's is unreachable) |
| An invoice's ACTIVO line creates an asset | P (BR-AST-003) |

### Nómina
| V136 | Status |
|---|---|
| Nómina y operación de guardias | P (BR-PRL 18 rules, b-answers); X c-15 (who the labour reviewer is) for what is not answered |

### Integraciones, Reportería, Auditoría, Configuración
| V136 | Status |
|---|---|
| SAT/FEL settings, real certifier | P (a-11 a: INFILE) but X contract/credentials |
| Centro de integraciones, outbound FEL queue | N (sketch screen, designed not ported) |
| Centro de reportería | N (our menu lists the reports) |
| Libro de compras/ventas, resultado por región/línea | B |
| Bitácora | B; export N |
| Usuarios y perfiles | B (profiles read-only, D) |
| Planes de autorización, segregación de funciones tabs | N (approval plans are fixed in code, ADR-0017) |
| Organización y centros | B (dimensions) |
| Configuración y respaldos (local backup, restore, reset) | N (V136 is localStorage; ours is a server database) |
| Company profile (legal name, NIT, FEL establishment) | P (deferred to "increment 7", never written) |

## 3. Stays different (recorded; listed, not asked)

c-29 no cheque printing; cheque numbers typed (B1); a-09 b, a-15/a-16 (no ISR payment computed), a-19; D3 customer account before the item's; the
role fallback; R3 two steps above Q25,000; one company per tenant (ADR-0004) until d-04; sign-in by email with lock; no BORRADOR for partners;
supplier/customer configuration tabs merged; dead V136 code (demo seeds, `registrarCompra`, SAT25, `bba20SavePO`); hard-coded dashboard texts.

## 4. Blocked outside (no manual value to build with)

a-55 closing procedure (A1) · a-05 / conflict #6 credit notes · a-30 shrinkage account code · a-32 cash-difference account codes · a-34 processor
withholding · c-15 labour reviewer · d-04 the association (ASOC) · a-11 INFILE contract and credentials · BR-REP-001 folios · 11a-2-A/B (KPIs,
statements by dimension) · a-42 class accounts (built provisional). Items with a manual value follow the standing rule: built with it, marked
provisional.

## 5. Proposed order (dependencies first)

| # | Increment | Content | Size |
|---|---|---|---|
| 12 (rest) | Foundations | 12c presentation, factor, price authorisation, R3 PO one step, c-34; 12d branch prices, history, associate, margins; 12e AJ/RV, reversal date, partner, classes DI/AJ/AP; 12f opening stock | 2L + 2M |
| 13 | Periods | R1 two open months and forced close (ADR), c-21, c-22 | M |
| 14 | Advances and payments | supplier/employee advances, ISR at payment + Retenciones + pay to SAT, B1 lines and references, c-28, c-30, c-31, A4 record-and-pay, A3 deposits in transit, R2 customer advance, a-39 customer IVA withholding, offsets if in | 2L + M |
| 15 | Sales completion | POS mixed + c-40..43, a-12, a-36, quotes if in, statements of account if in; 7c notes when #6/a-05 answered | M (+M) |
| 16 | Imports and FX | 10c Banguat rate, currency per line (c-47), foreign suppliers, IMP/DUCA, allocation, close | L |
| 17 | Inventory rest + SAT | internal consumption, shrinkage (when coded), replenishment if in, purchase reports c-39, SAT XML/XLSX + item map, IDP a-13 | M |
| 18 | Reports | GL all accounts, trial balance any range, account inactivation, cash flow / customer profitability / budgets / comparatives if brought back, Gerencia/Panel if in | M-L |
| 19 | Fixed assets | master, location, book, monthly depreciation, asset from invoice | M |
| 20 | Payroll | guards' payroll per BR-PRL; then employee credit at POS, employees as payees/partners | L+ |
| 21 | Batch billing | UC-BIL on payroll's verified hours | M |
| 22 | Year-end close | A1 when a-55 is answered | M |
| 23 | Admin | company profile, approval plans screen if in, audit export, integrations centre, real certifier when contracted | M |

Go-live prerequisites (onboarding, opening balances import, rate limit, retention, remote/CI, deploy) stay their own plan.

## 5b. The user's answers (2026-12-06)

- **Q1 target:** V136 + adopted (manual proposals, rules registry: payroll per BR-PRL, fixed assets per BR-AST, closing entry A1), minus the
  recorded deliberate differences.
- **Q2 never-decided V136 features, all in:** quotes and statements of account; supplier offsets and one treasury tray; cash-flow planning
  (projection, commitments, scenarios, rubros); Gerencia, Panel de Control, Centro de reportería, price margins, replenishment report.
- **Q3 deferred 2026-11-28, all back:** budgets, comparatives, cash-flow statement, customer profitability.
- **Q4 order:** as drafted in section 5.
- **Q5 outside blockers:** Claude proposes a value for each, the user approves, built marked provisional (as a-42). Where no value can be
  proposed (c-15 a person, d-04 the association's legal form, the INFILE contract) the card says so.
- **Q6 admin pieces, all in:** integrations centre, approval plans screen (read or edit: a page question; editing amends ADR-0017), expenses
  without a supplier invoice, backups in the app (Configuración y Respaldos).
- **Q7 demo refresh:** committed (ad9dd6e).
- **Q8 per-slice design questions:** all upfront on the Decisiones BBA CORE page (user's instruction), one sitting; each slice's use-case
  list still comes for approval, now carrying the answers.

So every **N** in section 2 is now **P** (adopted by these answers), except stock adjustments and physical counts (V136 has none; not asked).

## 5c. Parallel work (user, 2026-12-06: "do the most work possible in parallel to speed up development")

What limits parallelism here is shared ground, not effort:
- **Serial core (one at a time, nothing else touching posting meanwhile):** 12e (replaces the journal guards every module's void goes
  through, AJ/RV migration) and 13 / R1 (every module's posting date and the voids). Everything that posts waits at the merge point of
  each, or rebases onto it.
- **Shared files** (ADR-0013): `backend/openapi.json` is regenerated, never merged by hand; `ERROR_CODES.md` and `PERMISSIONS.md` keep one
  code per row under their module heading, so parallel tracks touch different rows. Migrations take timestamps from the track's start,
  checked for order at merge.

Proposed tracks (each a session in its own git worktree and branch, merged to `main` after `scripts/verify.sh`; see Q9):

| Track | Increments | Modules it writes | Can start |
|---|---|---|---|
| T1 Ledger core | 12e, then 13 (R1), then 22 year-end | ledger, every void path | now (serial core) |
| T2 Purchasing & pricing | 12c, 12d, 12f | purchasing, inventory, sales pricing | now; rebases on T1 merges |
| T3 Treasury & payments | 14 (advances, ISR, offsets, tray, deposits in transit, cash-flow planning) | purchasing.pay, treasury, sales.receipts | after 12e merges (voids) |
| T4 Sales | 15 (POS, quotes, statements, notes), then 21 batch billing | sales | now for quotes/statements/POS; notes after 12e |
| T5 New modules | 19 fixed assets, 20 payroll | new `assets`, `payroll` modules (empty Gradle modules exist) | now (own tables; posting through ADR-0016 Postings) |
| T6 Read side | 18 reports, dashboards, budgets, cash-flow statement, reporting centre | reporting, web | now (read-only; budgets own table) |
| T7 Admin & integrations | 23 (company profile, approval plans screen, backups, integrations centre, audit export), 16 imports + 10c FX, 17 SAT/inventory rest | org, auth, integrations | company profile and FX now; imports after T3 advances |

Inside a track: the use-case list for the next slice is written while the current slice is built; within a slice, the web starts as
soon as the endpoint's OpenAPI contract is fixed (stub, then real). Delegation follows `CLAUDE.md` "Models and the advisor": an
orchestrator session per track, legwork to cheaper agents, `db-reviewer` per migration. Answers from the page unblock all tracks at once.

**Whole-constraint migrations, a shared-ground hazard (2026-12-07).** Each migration that adds a journal type, origin or document drops and
re-adds the whole constraint: `journal_entry_type_check`, `journal_entry_origin_type_ck` and `journal_entry_document_ck`. The approval
engine's `approval_round_subject_type_ck` works the same way. 12e, 12f, 14a, 19a, 12c, 13a, 15c, 18c and 19b each rewrite one of them.
Two parallel branches never conflict in git, but the later migration silently drops the earlier one's values. At rebase, every such
migration is regenerated from the constraint's live text on `main`, and the gate runs on the rebased branch before the merge.

**Decided (user, 2026-12-06, Q9):** a worktree and branch `track/<name>` per track; Claude merges into `main` after the gate (advisor first
for money, posting, voids, RLS, approvals, migrations). `CLAUDE.md` "Git" amended the same day.

## 5d. Design questions on the page (2026-12-06) and the defaults taken without a card

Published on Decisiones BBA CORE (version 1796614311-6eae; cards in the artifact file `v136.js`, drafts and builder in the session
scratchpad `questions/`): 106 questions. The new tab "Paridad V136" holds c-48..c-137: first the provisional values (c-48..c-59), then one
section per increment. Contabilidad gets a-59..a-72 and Cliente d-06..d-07, each in a new last section. Each slice's use-case list
still goes to the user before any use case is edited.

Defaults the drafters took instead of asking; they are written into each slice's use cases, where the user sees them again:
- 12c/12d: price is compared per base unit. Which profiles may load opening stock: ADMIN and LOG_GER (holders of product edit).
  Entries posted by modules carry no partner (D2). A manual entry touching a customer and a supplier account at once is refused
  (one partner per entry, c-17 a).
- 13: reopening takes one step, approved by another holder of the reopen permission. This goes against BR-APR-001's PERIOD plan
  (review then approval): raise it when 13's use cases are written.
- 14: the cash-flow projection follows V136 (open items by due date, pending ISR, planned commitments; an expected date moves with a
  reason). One minimum reserve per company; scenarios are not saved. A supplier payment whose ISR has been paid to SAT cannot be
  voided. A customer refund of a credit balance waits for the notes flow (a-05).
- 18: the general ledger is printed and exported as CSV for a range of accounts or all of them. The trial balance covers any dates
  within one fiscal year. The reporting centre is a page of report cards filtered by permission.
- 19/20/21: an asset transfer between locations, and an asset write-off, are authorised by another person (as c-08 a). A posted
  payroll is voided by another person before payment, then a complementary run follows. A batch issue gives one result per invoice
  (as c-36 b); an invoice over the credit limit is refused (BR-SAL-004).
- Glossary terms to add before the use cases: presentación, factor, carga inicial, cierre forzado, regularización, asociado,
  anticipo, compensación, rubro, boleta de pago (≠ deposit slip), marcación, novedades, pre-factura, contrato de servicio, custodio.

## 5e. The page's answers (user, 2026-12-07) and what they change

All 90 cards in "Paridad V136" (c-48..c-137) were answered on 2026-12-07; the 16 for the accountant and the client (a-59..a-72, d-06,
d-07) are still blank. Saved under `~/.claude/plans/v136-parity/`: `answers-2026-12-07.txt` (id, choice), `decisions-2026-12-07.txt`
(each card with the chosen option; checked against the published `v136.js`: 0 mismatches), `drafts/*.json` (the cards with their
`sources` and `why_en`), `ids.txt`. Read the decisions file, not this summary, for any one answer.

**The unanswered 16 are not approved.** Each list drafts on the card's recommendation, marked provisional, and says so at its top for
the user to confirm: a-59 (12f contra accounts and void), a-60 (December forced close), a-61..a-63 (14), a-64, a-65 (16), a-66 (17 IDP),
a-67 (18 cash-flow classification), a-68..a-70 (19: start month, classes and accounts, sale or write-off accounts; they underlie all of
19), a-71, a-72 (20), d-06 (guards' attendance), d-07 (Gentrac employees).

**Nine answers differ from Claude's recommendation:** c-51 b, c-58 b, c-62 b, c-65 c, c-69 c, c-76 a, c-77 a, c-91 b, c-121 b.

**What the answers change, for each slice's list (no registry edit before its list is approved):**
- **12c, c-62 b** (a rejected difference sends Purchasing back to correct the order, which is approved again, while the invoice waits) goes
  against BR-PUR-002 ("once submitted, its content never changes"; RECHAZADA and CANCELADA terminal) and its database guard. 12c's list
  designs the order's correction (a new version of an approved, possibly partly invoiced order) and revises BR-PUR-002 (Draft) by this
  decision. With c-72 b a waiting invoice blocks the month close, so the waiting invoice needs an end state (e.g. discarded with a reason
  when the order is cancelled).
- **12d, c-66 a** (the supervisor types their own user and password on the seller's screen) puts another user's credentials into a session:
  sign-in lockout, audit and the permission checked on that user, not the seller. 12d creates the permission; its holder profile
  "Supervisor de tienda" is c-101 a in 15. Security design and the advisor before the list. **c-65 c**: the associate discount only at the till.
- **12e, c-69 c**: the partner on a manual entry informs and filters only; a balance moves only through a regularisation document (a
  charge or credit note to a customer or supplier, authorised by another person). That document goes with the administrative note of
  a-36 / c-95 (15 for customers, 14 for suppliers), not into 12e. **c-68 a**: each account marked with the partner type it requires.
- **13**: c-71 a (forced close closes anyway and marks the month "cerrado con pendientes"; what resolves later goes to the current month)
  and c-75 a (a document of a closed month is voided in the current month) amend ADR-0018 "Period close" and BR-PER-005; c-74 b (reopen
  any month for at most 7 days, then forced close), c-131 a (December reopened, with approval, for the annual close) and unanswered a-60
  interact. Close checks added by the answers, all enumerated in 13's list: c-72 b (the last balance check without differences, no
  invoice waiting for price or quantity authorisation), c-87 c (deposits in transit as a warning only), c-118 b (the month's
  depreciation). The other tracks plug their checks in only after 13 merges. The §5d default (reopen in one step approved by another
  holder) still goes against BR-APR-001's PERIOD plan: raised in 13's list.
- **14**: c-76 a (one advance covers a whole invoice, else refused), c-77 a (a leftover advance stays open for the next invoice), c-91 b
  (no partial payments while an invoice has ISR pending): new rules, as the prototype.
- **15, money hole to put to the user explicitly**: c-51 b posts a partial credit note with no second person, and c-100 a pays the refund in
  cash from the open till, so a near-total "partial" note is a void by its author with cash out, against BR-APR-007. 15's list proposes a
  guard (e.g. a refund in cash needs the supervisor of c-101, or partial notes above a share of the sale need authorisation) for the user.
  c-51 b also decides conflict #6 provisionally (fiscal flow; BR-SAL-002's statement revised to V136's behaviour; BR-SAL-003 superseded
  when written), until a-05.
- **18**: c-116 b moves customer profitability out of 18, to after payroll (20/21).
- **20**: c-121 b, payroll for all staff from the start (guards with attendance and shifts; administrative staff with fixed salary).
- **22**: c-56 a rewords Confirmed BR-FIN-007 (closing entry CI at 31/12 in December, net to 311040101; the totals unchanged): cited as the
  user's decision of 2026-12-07 when 22 is written; c-130 a (generated by the system, approved by another person).
- **c-58 b, the Asociación Solidarista as another company now**: not a slice. The repo creates companies only from seeds
  (`db/seeds/010_demo_tenants.sql`); there is no company-creation use case. Recorded for the onboarding plan (go-live prerequisites);
  until then it can be a seeded company with the V41 chart if the user wants it in the demo.
- **Another track is open**: `track/ui-v136` (worktree `.claude/worktrees/ui-v136`, plan `now-i-want-us-binary-harp-of-cfa3633a-...md`,
  2026-12-07): ADR-0020, tokens, and in stage 2 the menu model in a core file every screen uses. Web stages of these tracks rebase on its
  stage-2 merge.

**Ids reserved per track** (stable, never reused; a drafter uses only its range and reports what it took; error and permission codes are
names, checked for collisions at merge):

| Track | Use cases | Rules |
|---|---|---|
| T1 (12e, 13, 22, c-109 inactivation) | UC-JRN-005..019, UC-PER-005..014, UC-COA-008..014, UC-FIN-007..009 | BR-JRN-017..029, BR-PER-006..014, BR-COA-008..014, BR-FIN-008..009 |
| T2 (12c, 12d, 12f) | UC-PUR-011..019, UC-PAY-012..015, UC-INV-019..029, UC-SAL-013..014, UC-AUTH-015..016 | BR-PUR-008..014, BR-PAY-021..024, BR-INV-020..029, BR-SAL-023..025, BR-AUTH-010..011 |
| T3 (14) | UC-PAY-016..029 and UC-PAY-031..039 (added 2026-12-07), UC-TRE-026..039, UC-SAL-015..019, UC-SUP-010..019 (010..012, then 013..019 added for the employee record) | BR-PAY-025..039 and BR-PAY-041..049 (added), BR-SUP-014..019 (added), BR-TRE-017..029, BR-SAL-026..029, BR-TAX-025..029, BR-SUP-011..013 |
| T4 (15, 21) | UC-SAL-020..034, UC-POS-012..019, UC-BIL-001..009, UC-CLI-010..012, UC-PAY-030 (supplier statement, added 2026-12-07; BR-PAY-040 with it) | BR-SAL-030..044, BR-POS-010..019, BR-BIL-005..012, BR-CLI-013..015 |
| T5 (19, 20) | UC-AST-001..014, UC-PRL-001..029 | BR-AST-005..019, BR-PRL-019..039 |
| T6 (18) | UC-REP-008..024, UC-FIN-010..014 | BR-REP-012..029, BR-FIN-010..014 |
| T7 (23, 16, 17) | UC-ORG-001..009, UC-APR-001..004 (added 2026-12-07 for the plans screen, 23a), UC-AUTH-017..022, UC-AUD-003..005, UC-INT-007..014, UC-PUR-020..029, UC-INV-030..039 | BR-ORG-002..009, BR-AUTH-012..015, BR-AUD-004..006, BR-INT-008..014, BR-PUR-015..024, BR-INV-030..039, BR-TAX-030..034 |

**Lists drafted now (2026-12-07), in parallel:** 12e (Claude, serial core) and then 13 (Claude); 12c, 14a, 15a, 18a, 19, 23a by drafting
agents, proposals only under `~/.claude/plans/v136-parity/lists/`, no repo edit and no worktree until the user approves a list.

## 5f. The first lists (2026-12-07): order, findings, decisions

**Lists** (`~/.claude/plans/v136-parity/lists/`):
- 12c, 12d, 12e, 12f, 13 (13a and 13b);
- 14a with `14-split` (14a..14g), 15a with `15-split` (15a..15d, then 21), 18a with `18-split` (18a..18f), 19 (19a in full, 19b, 19c),
  23a with `23-split` (23a..23e).

Checked across the lists by script: no new id, error code or permission collides. The ADR-0017 amendment numbers are assigned at
merge. The repo is untouched.

**Order rebuilt from the lists' stages.** The critical path is **12e → 13a → 13b → 14a (stages 2-3)**.

| Can start | Slice | Waits for |
|---|---|---|
| now | 12e (T1) | nothing |
| now | 12c (T2) | its stage 3 (posting) rebases on 12e; close check per the 13 bridge |
| now | 12d (T2, second worktree) | its auth stage never runs beside 23b |
| now | 15a (T4) | nothing (rebases with 12d and 14 on UC-SAL-003) |
| now | 18a (T6) | rebases on 12e (it shares `FinData`/`Books` and the partner) |
| now, stage 1 only | 19a (T5) | posting stages after 12e and outside 13b's freeze; close check after 13a; invoice hook after 12c |
| now | 23a (T7) | nothing |
| after 12e | 12f, 13a, 15b (also after 12d), 14a stage 1 | |
| after 13b | 14a stages 2-3, then 14b..14g; 15c, 15d | 13b freezes every posting module while it runs |

**Hand-back findings worth keeping** (the details are in each list):
- **12c:** a bulk DTE row of a supplier with open orders and no exact match is still recorded in bulk as an expense, bypassing D4
  (decision 1). V136's purchase lines start in units (L13517), so c-60 a goes beyond V136. Three billed-sum queries change.
- **12d:** the co-signature lives in `auth` (`POST /api/v1/auth/co-signatures`). It needs a new `inventory → tax` edge. A store's shared
  network address can be locked by 5 failed co-signatures (accepted risk).
- **14a:** today every invoice of an Opcional Simplificado supplier is refused (BR-PAY-010). That is why 14a goes first in 14. The PAY id
  budget is extended (§5e).
- **15:** the money hole (c-51 b with c-100 a) is set out for 15d with guards (a), (b) and (c) recommended. The statements are served by
  their owner modules (`sales.rec`, `purchasing.pay`).
- **18:** budgets come third (18c), because they add an approval subject. 22's closing entry must be identifiable and kept out of the
  result's sums. One map should run account → rubro → activity (14g and 18e).
- **19:** `ACTIVO_FIJO` lines already exist. The entry type cannot be AF (one counter per type and year is shared with the asset codes).
  `assets` needs a `numbering` edge.
- **23:** the data export (23d) would be the first asynchronous job and needs an ADR, shared with 21. INFILE (23e) changes the certifier
  port (ADR-0018). `audit.export` stays ADMIN-only until custom profiles (23b).

**Decision triage.** About 55 points across the lists.
- **Asked of the user at approval:** points that widen a Confirmed rule, structural choices, and c-58 b.
- **Sent to the accountant as new cards:**
  - 13 decision 3: which month's book lists a late document;
  - 14a decision 2: the withholding's month;
  - 14a decision 8: the ISR base without IVA credit;
  - 19: an opening asset depreciated at another rate (a-69).
- **The rest is taken as each list recommends,** unless the user objects. Each list's "What the user decides" section is the record.

**The user's answers on the lists (2026-12-07):**
- **Lists:** all ten approved with their recommendations, except the points below.
- **Confirmed rules:**
  - Approved: BR-INV-011 (a purchase's stock enters the day its invoice posts; for a waiting invoice, the day it is authorised).
  - Approved: BR-NUM-002 (the new series COT for quotes, PSA for the SAT payment, DEP for the depreciation entry; AF stays the asset
    code).
  - **Not approved: BR-AUTH-003.** Co-signatures stay off the sign-in lock.
  - **Not approved: BR-TRE-005.** The fixed-asset class accounts are not closed (19 decision 2: no). The asset book's agreement stays a
    report.
- **Co-signature limit (12d, replacing its conflict 1):**
  - A limit of its own per supervisor: 3 failed co-signatures on one supervisor's account in 15 minutes stop that account's
    co-signatures. Sign-in is not affected.
  - Plus a cap per till.
  - BR-AUTH-003 and BR-AUTH-008 are unchanged. BR-AUTH-010 holds the new limit. 12d's design is revised before its auth stage (advisor).
- **Approvals:** one step, by another holder of the permission, for reopening a month (13) and for moving or writing off an asset (19b).
  BR-APR-001 (Draft) is revised by this decision.
- **Employees:** a third kind of partner, in `partners`, created in 14b with a minimal record. Payroll (20) adds its labour data.
- **Services (12d decision 4):** a service line at a price other than its list price needs the supervisor too, until 21.
- **c-58 b:** the Asociación Solidarista is seeded now as another demo company with the V41 chart and the demo users. Its loans and
  savings wait for their own design. This goes in 23a, as a seed stage.
- **c-51 changed from b to a (user, 2026-12-07, after the money-gap note):** every credit or debit note, partial or total, is
  authorised by another person. At the till, the supervisor authorises on the spot with 12d's co-signature (a new purpose of
  UC-AUTH-015). Elsewhere, the authoriser approves from their own session. This closes the gap of c-51 b with c-100 a:
  - a near-total partial note refunded in cash;
  - a debt forgiven on a credit sale.
  Conflict #6 is decided provisionally for the single flow until a-05. BR-SAL-002 is revised and BR-SAL-003 superseded when 15d is
  written. 15d's guards (a)..(d) are no longer needed. The page's answer c-51 still shows b; it is updated only with the user's word.
- **Accountant:** four new cards a-73..a-76 in Contabilidad:
  - 13 decision 3: which month's book lists a late document;
  - 14a decision 2: the withholding's month;
  - 14a decision 8: the ISR base without IVA credit;
  - 19: an opening asset depreciated at another rate.

  Each is built provisionally on the list's recommendation until answered.

**Builds started (2026-12-07, ~20:45).** Each runs as a background agent in an isolated worktree on its own branch, from `main`
0a87007, which already holds the merged UI parity, stages 1-6. Build brief: `v136-parity/BUILD-BRIEF.md`.
- The agents run the gate without e2e. Claude runs e2e on the rebased branch before each merge.
- The ADRs A (12e), B (12c) and C (12d) were accepted by the user; texts in `v136-parity/adr-drafts.md`.

| Branch | Scope |
|---|---|
| `track/ledger-12e` | stage 1 only, then stops for Claude's review (serial core) |
| `track/purchasing-12c` | stages 1-5; period close bridged through `PeriodHolds` |
| `track/pricing-12d` | stages 1-4; the co-signature limit per ADR C |
| `track/sales-15a` | stages 1-4 |
| `track/reports-18a` | stages 1-5 |
| `track/admin-23a` | stages 1-5, plus the seeded Asociación |
| `track/assets-19a` | stages 1 and 3, and their web |

Merge order planned: 12e first (after review and the rest of its stages), then 23a, 15a and 18a, rebased on 12e; then 12c, 12d and
19a's next stages; then 13a.


**Build reports (2026-12-07, evening).** Every agent has reported. Each branch is committed and its gate passed without e2e.

| Branch | Commits | Head | State |
|---|---|---|---|
| ledger-12e | 1 | e3b0c81 | stage 1; conflict #13 found |
| purchasing-12c | 3 | b0c33fa | stages 1-3; 4-5 left (context ran out) |
| pricing-12d | 5 | 0bba9fa | done |
| sales-15a | 4 | d690002 | done |
| reports-18a | 6 | 6026be6 | done |
| admin-23a | 5 | 59474ea | done |
| assets-19a | 4 | 4df5791 | stages 1, 3 and their web |

- **Conflict #13 (user, 2026-12-07): "Reconcile both entries".**
  - A voided entry stays a book item until its reversal's date, and a later-dated reversal is its own book item.
  - Built as 12e's next stage, before 12e merges: `account_book_lines`, treasury's match check, BR-TRE-011 revised, the two stale comments. The db-reviewer reviews it.
- **Open points for the user:**
  - 12c: the excess when two invoices wait on one line; the payables aging now counts from `posted_at`; the control-centre hold.
  - 12d: Claude's choices; the bundle budget.
  - 23a: the Asociación has its own three users.
  - 19a: who sees the book's balances; an opening asset may be voided by the person who loaded it.
- **Security reviews on 12d, to fix before merge:**
  - The below-cost 409 tells a caller without `stock_cost.read` how the price compares with the cost.
  - The co-signature limit per email is keyed per company, so one person in several companies gets 3 tries in each.
- **Bundle:** three branches raised `maximumError` (1.25 MB, 1.25 MB, 1.3 MB). Settle it once at merge.

- **User's answers (2026-12-07, late):**
  - **12c excess:** counted above what other waiting invoices hold, as built.
  - **Bundle:** split the generated API client per area *before* merging, keeping the 1.2 MB limit. Branch `track/web-bundle`; the three
    branches' budget raises are dropped at rebase.
  - **Asociación:** its own three users, as built.
  - **19a asset book:** the ledger balance and difference columns need `report.read` too.
  - **Co-signature limit:** revised to a pair lock plus the seller cap plus an alert (`adr-drafts.md`, "C revised"); 12d agent resumed.
  - **Conflict #13 (a):** the 12e agent was resumed for stage 1b, with the document-chain question to answer from BR-TRE, then stage 2.
  - **Conflict #13 follow-ups:**
    - An entry plus its own reversal is one chain, so matching the pair is free with `bank.reconcile`; any larger set needs
      `bank.approve`. This also holds for 13b's document reversals.
    - A match of the original stays when the reversal falls in a later month. When the reversal falls in the same month, the match is
      removed first, as BR-TRE-013 says today.
    - BR-TRE-011 and BR-TRE-013 are to be revised in 12e stage 1b.
  - **Start-up bundle:** `track/web-bundle` (d8e3ada) cut it from 1.20 MB to 671 kB.
    - The API services come from `@bba/api/<tag>`, and the shell imports `@bba/ui/<file>`. A new gate step, `initial:check`, keeps this
      from coming back.
    - The user accepted the note in ADR-0013 as the record, with no new ADR.
    - The areas' per-file UI imports (about 378 kB) come after the seven merges, in one pass on main.
    - Every rebased branch must move its `XxxApi` imports to `@bba/api/<tag>` and drop its budget raise. The rewrite script is
      `v136-parity/split-imports.mjs`; run it as `node split-imports.mjs <web-root> api <files…>`.
  - **Merged:** web-bundle (9d22f73) and 12d (c8384f7).
    - Each merge ran the full gate with e2e and the advisor's checks: migrating from seeded `main`, seeds run twice, and the identical
      refusal.
    - Follow-up: on an existing database, the seeds don't mark the two associates.
  - **12c decisions (user):**
    - While an order's revision is pending, no invoice is authorised, recorded or compared against that order.
    - After an approved revision, a waiting invoice whose differences changed can be compared again, as a rejected invoice can.
  - **Merged:** 12e (72171f3).
    - Migrations renumbered to V20261207150000..150400.
    - The user accepted ADR-0021's additions.
    - The advisor's four checks passed: reversal exempt from the partner check; reports read every line on its own date;
      the demo's opening entry needs no partner; TC-TRE-013-15 covers the closed month.
    - Not yet covered: an e2e for the void date on screen.
  - **12c complete** on `track/purchasing-12c-3` (5fcfeb2).
    - Its V20261207230000 collides with 19a's; renumber one at merge.
  - **Merged:** 23a (14e9c75) and 18a (867d9dd).
    - 23a stage 4 had raised the initial bundle's budget to 1.25 MB; 19a's revert brings it back to 1.2 MB.
  - **Advisor deferred (the user, 2026-12-07):** merge 19a, 15a and 12c without the advisor, then review all three after.
    Questions to put to the advisor after the merges:
    - **19a:**
      - Does `V20261207230000__ast_fixed_asset`'s guard hold under RLS?
      - Does a backfill or direct SQL pass the class-account uniqueness check?
      - Who may void a mistaken opening asset? Is a void by its own loader allowed, or barred by BR-APR-007's spirit?
        This is a pending user confirmation.
      - Is the asset book's ledger side gated by `report.read` on every path, including the CSV?
    - **15a:**
      - Does converting a quote consume the co-signature in the sale's own transaction?
      - Can one proof cover two sales, or a quote whose price changes between the check and the insert?
      - Does `sale_cosignature_tg` see the converted lines?
      - Is the migration renumbered after 19a, with every citation updated?
    - **12c:**
      - The excess over the order counted above what other waiting invoices hold; how does the lock order handle concurrent invoices on one order?
      - Is an order under revision held?
      - Were the replaced functions regenerated from main's live text, including 12e's?
      - Does the overlap scan, including DROP FUNCTION, come out clean?
      - Has it been renumbered after 15a?
  - **Merged:**
    - 19a (0c76bc7).
    - 15a (bfc99f3): a typed price stays on the quote and sale forms.
    - 12c (ee65894):
      - Migrations V20261207234000..235500.
      - TC-INV-004-17.
      - Approval plans for SUPPLIER_INVOICE and PURCHASE_ORDER_REVISION; the purchase order's plan after R3.
    - Every track of the first wave is on main.
  - **Advisor review after the merges (2026-12-07):**
    - Fixed: 15a's supplier statement charged a waiting or discarded invoice (12c x 15a). Now charged from its posting (7221193, TC-PAY-030-04, architecture 1.28).
    - Clean: the duplicate-row scan, 15a's lost-word check, the revision plan against its code, the conversion co-signature tests (TC-SAL-003-36, -43), the asset book without report.read (TC-AST-010-07).
    - 19a db review passed; the database does not back required dimensions, active references or the open first month (service only).
    - demo-data.py ran clean on a fresh bba-e2e stack at 7a2d1f8 (user's yes, 2026-12-07); the three companies' profiles hold identical permissions (287 each).
    - User decision 2026-12-07: the payables aging and the supplier statement count a posted invoice from its invoice date (96148e5); this closes the 12c open point on `posted_at`. R1 (slice 13, posting dates) must keep the aging on the entry's date.
    - Demo manual and script updated to the first wave and rehearsed (see bba_demo_prep memory).
    - Open: user questions: 19a loader void vs BR-APR-007, tier 1 of the order plans.
    - 'Por atender' lines for the waiting invoice (`SUPPLIER_INVOICE_AUTHORIZATION`) and the order revision (`PURCHASE_ORDER_REVISION`): asked by the user 2026-12-07, built in the merge worktree (TC-REP-004-09..11).
- **Backlog:** moved to the repository, `docs/backlog.md` (B-001..B-003; user, 2026-12-07).

## 6. Questions for the user now (strategic only; per-slice design questions stay with each slice's list)

Q1 target (section 1) · Q2 the never-decided V136 features, in or out · Q3 bring back what was deferred 2026-11-28 · Q4 order (payroll earlier?)
· Q5 who chases the outside blockers · Q6 commit the demo refresh. Optional: put the per-slice design questions on the Decisiones page (ask
before writing there).

- **Branches removed 2026-12-08 after merge (user), their tips for a restore (`git branch <name> <sha>`):** track/admin-23a 59474ea; track/assets-19a 1bf5e43; track/ledger-12e 479b239; track/pricing-12d 936fdfa; track/purchasing-12c b0c33fa; track/purchasing-12c-2 de4b404; track/purchasing-12c-3 5fcfeb2; track/reports-18a 6026be6; track/sales-15a d690002; track/sales-15a-2 ad4b200; track/ui-v136 0a87007; track/web-bundle d8e3ada; worktree-agent-a0953e897bf8fba2d c8384f7; worktree-agent-a474cdc5025649524 33d8d7a; worktree-agent-a59dc6b9fd0e05aea 33d8d7a; worktree-agent-a657e867cfde17ed5 33d8d7a; worktree-agent-a7f4ec971a185b951 33d8d7a; worktree-agent-a89515202b80f405b 33d8d7a; worktree-agent-aa7c7f1d86da51805 33d8d7a; worktree-agent-ab319ab287806d064 33d8d7a; worktree-agent-ac6be3834dee8ad57 33d8d7a; worktree-agent-adc78b46a45c88373 33d8d7a; worktree-agent-af5886ef39a986248 33d8d7a
