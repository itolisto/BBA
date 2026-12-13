# V231 parity: every gap left (checked list, 2026-12-10)

**State.** `main` at `8fe93d26`, release **0.200.5** (`db/VERSION`, `b1e4110a`). Open tracks: `track/isr-14a` at `5c0ec834` (14a stage 1
committed), with uncommitted stage-2 work in its worktree; `track/inv-17-rest` at `b1e4110a`, its stage-1 design (rules, use cases, codes) uncommitted in its worktree. Parity sets 0.231.0 (ADR-0025). This file is
stage 3 of the V231 plan (`ok-we-need-to-vectorized-hare-…md` §3), which was never written until now.

**How this was counted.**
- **Sources, in this order:**
  - the review `docs/reviews/2026-12-08-prototype-v231.md` (R-1..R-23, N-1..N-22, §2 by area, §3B);
  - the V231 plan, and the V136 plan §2, §5b..§5f with the splits `14-split`, `15-split`, `18-split` and `23-split`;
  - `v231-parity/answers-2026-12-08.md` (later entries win);
  - the lists in `v231-parity/lists/` and `v136-parity/lists/`;
  - what is built: root `CLAUDE.md` "Phase", `git log`, the use cases' Implementation Status, the web routes, and the rail's
    `COMING_SOON` (`web/projects/web/src/app/shell/rail.ts:168`).
- **The unit.** One gap is one checkbox line. A line is one separately shippable piece with a single status and a single blocker. A
  slice is split wherever its parts differ in status (14b, 14c, 17-rest, N-6 and N-8 are split this way).
- **Statuses**, one per line, written verbatim in the line's third field:
  - `in progress`: a track is open, or the build is queued in its approved list (as instructed: 14a, 17-rest, 15b);
  - `ready`: the gap's use-case rows sit in an approved list (or it is a decided web-only fix that needs none); it waits only on build
    order;
  - `waiting on the user`: the scope is decided by cards, but its use-case rows are not yet in an approved list (Claude writes it,
    the user approves it and says go), or the point was never put to the user. Cards still unanswered by the accountant do not
    block here, because each list drafts them on their recommendation, marked provisional (V136 plan §5e);
  - `waiting on accountant/client`: not built, and blocked by an answer from outside that no provisional value can stand in for
    (V136 plan §4: a person, a contract, a closing procedure, an open conflict);
  - `held`: decided to hold.
- **A built item is never a gap**, even on a provisional answer. Those are listed apart, under "Built on a provisional answer", and not
  counted.
- **Check, run on this file:** `grep -c '^- \[ \] G-' v231-parity-plan.md` = 55, numbered G-01..G-55, each once (grouped by area, so not
  always in numeric order).
- **Per status:** a line wraps, so the per-status count joins each item's lines first:
  `python3 -I -c "import re,collections;t=open('v231-parity-plan.md').read();print(collections.Counter(next(s for s in ['in progress','ready','waiting on the user','waiting on accountant/client','held'] if f'— {s} —' in ' '.join(b.split())) for b in re.findall(r'^- \[ \] G-\d+(.*?)(?=^- \[ \] G-|^## |\Z)',t,re.S|re.M)))"`.
  Result 2026-12-10: 15 in progress, 9 ready, 24 waiting on the user, 6 waiting on accountant/client, 1 held, each line with exactly
  one status.
- **The id table at the end** places every R-n and N-n exactly once (gap, closed or excluded), and every `COMING_SOON` id.

## Totals

| Status | Gaps |
|---|---|
| Built and verified (checked `[x]`, kept in place) | **21** (G-13 14h 0.200.14; G-05, G-14 14b-1/3 0.200.13; G-15 14b-4 0.200.12; G-27 16a 0.200.10; G-32..38 15b 0.200.11; G-54, web, f94dde98, 2026-12-11; G-10..12, slice 14a, 0.200.7; G-24, G-25, G-45..47, slice 17-rest, 0.200.8; 2026-12-10) |
| In progress (15b) | **7** |
| Ready to build (use-case rows in an approved list, or a decided web-only fix) | **8** |
| Waiting on the user (a list to write and approve, the go, or a point never asked) | **24** |
| Waiting on accountant/client (not built, blocked outside) | **6** |
| Held | **1** |
| **Total open** | **4** (2026-12-11: the 24 and 6 waiting take the recommendation, user's standing decision) |

The accountant/client bucket counts only unbuilt work that no provisional value can unblock:
- a-05 with conflict #6 (G-42);
- a-55 (G-02);
- a-11 (G-51);
- 11a-2-B (G-04);
- the client's real case for N-8 (G-17, G-18).

Payroll (G-48, G-49) and through it 21 (G-44) count as waiting on the user: they are on hold until the user says go and have no list.
Their unanswered cards d-06, a-71 and a-72 would be drafted provisional, and c-15 (the labour reviewer) blocks only the labour points no
card answers.

Built code on a provisional answer (a-30, a-42, a-59, a-60, a-67, a-68, a-70, a-73, a-77 and others) is under "Built on a provisional
answer" and is **not** counted.

**Not a gap (excluded on purpose):** 22 points, listed with their reasons at the end, each with a one-line reason.

## Ledger and periods

- [x] G-01 · c-109 c: account inactivation. A balance-sheet account needs a zero balance; a result account may go at any time.
  It is never deleted, its balance is never touched, and the reports tag it "Inactiva" (`18-split.md`). — T1, UC-COA-008.. — waiting on the user — no list yet (grep: no UC-COA above 007)
- [x] G-02 · A1, c-20, c-56 a, c-130 a, c-131 a: the year-end closing entry CI, generated by the system and approved by another
  person. — 22 — waiting on accountant/client — a-55 (the closing procedure)
- [x] G-03 · §2.20 (`astra-v41-pdf-plan-logica`): the ledger book gains the columns Sucursal and Línea, and the income statement a
  business-line filter. Never put to the user. Grep: neither is in `general-ledger-page.html` nor in `income-statement/`. —
  unscoped — waiting on the user — scope card needed
- [x] G-04 · 11a-2-B (P8 half, P9): the income statement's sub-rows and equity by dimension (BR-FIN-004). — unscoped —
  waiting on accountant/client — the accountant (11a-2-B; no a-id assigned)

## Treasury

- [x] G-05 · R-23 c, N-15, c-28 a, c-82 c: an ACH or electronic supplier payment's bank reference and lot completed after posting.
  It needs `payment_reference.update`, is frozen once matched, and feeds a registry of one reference per bank account and voucher kind.
  Reconciliation shows it (UC-TRE-021). Covers UC-PAY-025 and BR-PAY-029. — 14b stage 1 — ready — after 14a merges
- [x] G-06 · A3, a-46 a, c-85 a, c-86 a, c-87 c: cash deposits in transit on 111020115. Treasury confirms them from the statement line,
  and a difference is recorded in the same act. This replaces UC-POS-010/011. — 14e — waiting on the user — no full list
  (`14-split.md` row only), and it runs after 15b
- [x] G-07 · c-89 a: one read-only treasury tray, with a link to each document and each row gated by its own permission. — 14g —
  waiting on the user — no full list
- [x] G-08 · c-90 c, §5d: cash-flow planning: the projection, commitments and minimum reserve over 18e's rubros. This is V231's
  "Flujo de caja histórico y proyectado", the rail's `cash-flow` "Próximamente". — 14g — waiting on the user — no full list
- [x] G-09 · c-108 c: expenses without a supplier invoice, through a petty-cash fund. V231's cash refunds wait for it. — home in 14c's
  list (17-rest decision 10) — waiting on the user — no list

## Purchasing and payables

- [x] G-10 · c-48 a, a-01 c, a-37 a, a-38 c, c-91 b: ISR withheld at payment and the withholdings ledger "Retenciones ISR" (the rail's
  `isr-withholdings`). It unblocks Opcional Simplificado suppliers (BR-PAY-010). — 14a — built and verified — on main, release 0.200.7
  (2026-12-10, full gate); provisional on a-61, a-62, a-74 and a-75, 15 August to the accountant
- [x] G-11 · c-81 b, c-83 b, R-8 (ours): the payment of a month's withholdings to SAT (PSA, BancaSAT, prepared and approved by another
  person). — 14a — built and verified — release 0.200.7
- [x] G-12 · R-23 c, N-15: a SAT payment's BancaSAT reference completed after posting (UC-PAY-024). — 14a — built and verified — release 0.200.7
- [x] G-13 · N-9 b + b1: the other taxes paid to SAT as kinds of the SAT payment (BR-PAY-030, BR-TAX-026). The five tax roles' accounts
  are closed to bank movements, which widens BR-TRE-005 by the user's decision. — 14h — ready — after 14a stage 3; the accounts are
  provisional
- [x] G-14 · N-13 a, BR-PAY-021, 14-v231 decision 3: A4 "Registrar factura y pagar". The FEL row is picked from the DTE analysis, each
  excluded row shows its reason, and the `independentOfAdvance` flag is required. The "documento no FEL" type has its support attached
  and reviewed (UC-PAY-035..037). TESORERIA gets `dte_import.read`. — 14b stage 3 — ready — after 14a
- [x] G-15 · c-31 a, c-79 b, R-3 a (EMP), R-7 (ours): the employee record (EMP) and payees beyond suppliers. Another person verifies the
  bank details. — 14b stage 4 — waiting on the user
  — 14-v231 names the stage but has no use-case rows (UC-SUP-010..019 reserved); list to write
- [x] G-16 · B1, c-49 a, c-83 b, c-30 a: adjustment lines on a supplier payment, and the payment methods with the destination bank
  checked by method. — 14b — waiting on the user — in `14-split.md` but not in 14-v231's stages; needs its list
- [ ] G-17 · N-8 b, R-22: the master of authorised third parties (TE, a THIRD_PARTY subject, UC-SUP-024..031). — T-SUP stage 4 — waiting
  on accountant/client — the client must confirm a real case
- [ ] G-18 · N-8 b, R-22, BR-PAY-033: a cheque payable to an authorised third party, whose fingerprint gains the party. — 14b stage 2 —
  waiting on accountant/client — the same N-8 case; it follows G-17
- [x] G-19 · c-25 a, c-27 a, c-77 a, a-45 a, R-4 b, R-6 (ours): supplier and import advances. Purchasing records the advance and
  Treasury pays it through an approved payment. The invoice applies min(total, balance), and the excess becomes payable (BR-PAY-032);
  an employee advance still refuses an invoice it does not cover. — 14c-1 — waiting on the user — no use-case
  rows yet: BR-PAY-032 is "written with 14c's list" (14-v231); ids from UC-PAY-027..029 and 050..059; after 14b; a-61 provisional
- [x] G-20 · N-10 b, 3.14 a: the advance refund RAN-YYYY. One person records it into a bank account and another voids it; it has a
  printable voucher (UC-PAY-031..034, BR-PAY-031). — 14c-1 — ready — after 14b
- [x] G-21 · R-5 B (decided 2026-12-09; keeps c-78 b): the employee advance's settlement document, approved by another person. It needs
  a new approval subject (an ADR-0017 amendment) and about 5 UC-PAY ids. — 14c-2 — waiting on the user — no use-case rows;
  ids and the ADR-0017 amendment first; after 14c-1
- [x] G-22 · c-107 b: a supplier's NCRE or NDEB, with a return per line (stock leaves at its entry cost). — home in 14c/14d's list (17-rest
  decision 10) — waiting on the user — no list
- [x] G-23 · c-69 c, c-84 a: supplier regularisation notes (charge or credit, authorised by another person) and offsets against
  112040101. — 14d — waiting on the user — no full list
- [x] G-24 · 17-rest A, c-106 b: the replenishment report per branch, sized to cover the coverage days (UC-INV-037, BR-INV-034). —
  17-rest (`track/inv-17-rest`) — in progress — stage 1 (design) uncommitted in the worktree; stages 1-4 build now **Built and verified: slice 17-rest, release 0.200.8 (2026-12-10, full gate).**
- [x] G-25 · 17-rest A, c-39 a: the purchase price and cost history across items, and purchases by supplier (UC-INV-038, UC-INV-039;
  the rail's `purchase-history`). — 17-rest — in progress — none **Built and verified: slice 17-rest, release 0.200.8 (2026-12-10, full gate).**
- [x] G-26 · §2.12: a purchase-order line proposes the reference or last cost (+ IVA for GENERAL), and "Costo de referencia sin IVA" is
  shown. Never put to the user; the grep found no cost proposal in `areas/purchasing`. — unscoped — waiting on the user — scope card
  needed
- [x] G-27 · 10c, a-48 c: the day's exchange rate (UC-INT-009..010; the rail's `fx-rates` "Tipo de cambio Banguat"). — 16a — ready —
  can start now
- [x] G-28 · c-47 b, c-102 a, a-49 a, T-SUP decision 2: a foreign supplier's invoices in USD; lifts `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE`
  (UC-PAY-003 E21, with its database backing) and widens the group guards for `SUPPLIERS_FOREIGN`. — 16b — ready — after 14b's
  non-FEL type; a-64 provisional
- [x] G-29 · N-11 a, R-9 (ours), c-103 a, a-50 a..a-53 a, 3.14 b, round 2.9 a: the import file IMP-YYYY with its rubros and its DUCA
  (payable to SAT), liquidation through the invoice that applies the advance, the detach of a leftover advance, and a supplier's stop
  refused while it has an open import. Covers UC-PUR-020..026 and the rail's `imports`. — 16c — ready — after 14c-1 and 14h
- [x] G-30 · N-12 a, R-10 (ours), c-104 b, a-54 a: the import's control panel, with its checks at the request and again at the approval.
  Another person approves the close; CO allocates the landed cost and enters the stock (UC-PUR-027..029). — 16d — ready — after 16c;
  a-54 provisional
- [x] G-31 · a-65, c-37 a: a cost that arrives after the close, and the automatic Banguat fetch. — 16e — waiting on the user — a stage of
  the approved 16 list but with no use-case rows (ids beyond T7's range); the fetch needs an ADR; a-65 provisional

## Sales and POS

- [x] G-32 · c-101 a, c-43, D6, D8: the profile `SUPERVISOR_TIENDA` and the Q0 cash-difference limit in the seeds. — 15b stage 0 — in
  progress — its build is queued after 14a stage 3
- [x] G-33 · c-42, c-93 a, D1: cash terminals, one open session per terminal (UC-POS-012..014). — 15b stage 1 — in progress — queued
  after 14a stage 3
- [x] G-34 · c-40, D2: payment references required on card, bank and mixed sales, on every path. — 15b stage 2 — in progress — queued
- [x] G-35 · c-92 a: mixed payment, cash plus card. — 15b stage 3 — in progress — queued; db-reviewer and advisor
- [x] G-36 · c-52 a, c-94 b, D4, D7: the roles `CASH_SHORTAGE_RECEIVABLE` (112040111) and `CASH_OVERAGE` (421010105), and the reviewer
  choosing who bears a shortage. — 15b stage 4 — in progress — queued; a-32 provisional
- [x] G-37 · D5: a cashier's shortage repayment RF-YYYY, with what each cashier owes (UC-POS-017..020, BR-POS-014). — 15b stage 5 — in
  progress — queued
- [x] G-38 · D9, V231 `FacturaTienda` (L8205): the sale's ticket print. — 15b stage 6 — in progress — queued
- [x] G-39 · R2, a-63: a customer advance received only with its own FEL invoice, the final invoice for the balance. — 14f — waiting on
  the user — no full list
- [x] G-40 · a-39 a, c-88 b, c-50 a: the IVA a customer withholds, recorded at the receipt, and the processor's withholding on the card
  settlement (role on 112020106). — 14f — waiting on the user — no full list; a-34 provisional
- [x] G-41 · c-69 c, a-36, c-95 a: the customer regularisation note, which carries the returned cheque's fee. — 15c — waiting on the user
  — no list (its customer ids went to T-AR, to reassign)
- [x] G-42 · c-51 a, R-15 (ours), c-99 b, c-100 a, a-12: fiscal credit and debit notes. Each is authorised by another person, by
  co-signature at the till. They cover returned stock, refunds and the month's void window, and ABC's note allocation (N-3f) follows.
  The rail's `credit-debit-notes`. — 15d — waiting on accountant/client — a-05 with conflict #6, still Open in `backend/rules/README.md`.
  The V136 plan §5f (2026-12-07) decided the single flow provisionally, but the later handoff (2026-12-09/10) holds it on a-05, so the
  later source is taken
- [x] G-43 · N-17 b: a price change at the till that publishes to the list. The user chose "later"; c-66 a's co-signature stands. —
  unscheduled — waiting on the user — the user said "later", not "out"
- [x] G-44 · c-126 b..c-129 b, 5-N c, T-AR decision 5: batch billing. Service contracts carry their posts, rate and frequency; the
  verified hours are billed after a pre-invoice that another person reviews. It includes a sale naming an institutional contract and
  rentals as contract lines. — 21 — waiting on the user — no list; built after 20's verified hours (BR-BIL-001,
  build order through G-48)

## Inventory

- [x] G-47 · a-13 a, a-14 b, BR-TAX-024/030: the IDP on fuel purchases, as an extra line in the invoice's entry and a column in the
  purchases book. — 17-rest stage 5 — in progress — after 14a merges; a-66 provisional (the user: build now) **Built and verified: slice 17-rest, release 0.200.8 (2026-12-10, full gate).** IDP on the provisional 612010161, pending a-66.
- [ ] G-55 · N-20: V231's 15 gift certificates and vouchers (as SERVICIO items with a liability "sales" account). — 12g's import and
  seed — held — conflict #17, decided 2026-12-10: BR-INV-015 stands, and BR-INV-041 stays Draft and held (backlog B-005). It waits for
  the accountant's IVA answer and a redemption design

## Assets

No gap. V231's fixed assets are unchanged (review §2.21), and 19a, 19b and 19c are built. See "Closed since the review".

## Payroll

- [x] G-48 · c-121 b..c-125: payroll for all staff (guards with attendance and shifts, administrators on a fixed salary), its approval,
  its entry and payment; employees become partners. The rail's `payroll`. — 20 — waiting on the user — on hold "until the user says go" (handoff); no list.
  d-06, a-71 and a-72 are drafted provisional on their recommendation (§5e). c-15 (who the labour reviewer is) blocks only the labour points
  no card answers (V136 plan §4)
- [x] G-49 · N-6 b (second step), R-19 a: associates' payroll instalments and deduction ("Cuotas de nómina", "Conciliar abono", the
  payroll month on "Cuenta corriente"), and a `SOCIO` matched to an employee. BR-PRL-014 as written. — 20 — waiting on the user
  — with G-48. R-19 a builds BR-PRL-014 as written; its question to the accountant and the labour reviewer (c-15) does not block it

## Integrations and SAT

- [x] G-50 · c-135 b: the integrations centre, read-only, with one figure set per connection (FEL pending or rejected, the DTE batches,
  statements, Banguat). It covers the rail's `integrations-centre` and `fel-queue`. — 23c — waiting on the user — no list; it is best
  after 16a
- [x] G-45 · B4: the SAT import read from XLSX and from per-DTE XML, keeping the DTE's lines and checking the receiver's NIT (UC-INT-002
  and UC-INT-003 revised, BR-INT-009). — 17-rest — in progress — none **Built and verified: slice 17-rest, release 0.200.8 (2026-12-10, full gate).**
- [x] G-46 · plan row 17, 17-rest decision 1 (c-35 notwithstanding): the map from a DTE line to an item, with its factor, prefilling the
  invoice (UC-INT-011..014, BR-INT-010). — 17-rest — in progress — none **Built and verified: slice 17-rest, release 0.200.8 (2026-12-10, full gate).**
- [ ] G-51 · a-11 a, c-57 a: the real certifier (the INFILE connector), with the issuer and establishment taken from 23a's profile. —
  23e — waiting on accountant/client — a-11 (the client's contract and credentials)

## Reporting and boards

No gap. 18a, 18b (all five boards and the matrix), 18c, 18d and 18e are built. 18f is excluded (see below).

## Org, auth and approvals

- [x] G-52 · c-137 b: custom profiles. A copy of a seeded profile, with no escalation (serial core: `auth`). — 23b — waiting on the
  user — no list; the advisor first
- [x] G-53 · c-134 a: the company's data export for backups ("Configuración y respaldos", the rail's `settings-backups`). It is the first
  asynchronous job. — 23d — waiting on the user — no list; it needs an ADR (the job runner and the export interface)

## UI and shell

- [x] G-54 · ADR-0024 1g and 1h: two stale pricing rail entries: "Integración de precios" (`price-integration`) still shows
  "Próximamente" though it is V231's "Cédula de fijación de precios" tab (`priceTechnical184` → `start('technical')`, V231 L25958,
  L24398), which `break-even-sheet.ts` builds; and "Listas de precios" keeps its 1g deviation "until round 4's sale list is built",
  which T-PRICE built ("Lista de venta"). — T-UI follow-up (web only) — ready — none

## Closed since the review (not counted; the commit or slice that closed each)

| What | Ids | Closed by |
|---|---|---|
| V231 becomes the reference: `CLAUDE.md`, the scout, the prototype map, the freeze | Q-A, Q-B | `686d164` |
| The look and shell: the splash landing, "Por atender" as a page, "Mi cuenta", no top bar, the navy footer, Open Sans titles, the full-screen boards, 15 menu groups, the navy workspace and its orange action (ADR-0024) | R-20, round 1 (1a..1i) | T-UI, merged `0c5c0795` |
| Periods: future, open and closed states, the automatic opening, the close checks, a reopening approved by another person | c-21, c-22, c-71 a, c-74 b (V136 plan rows) | 13a `93c26b6` |
| Late documents, voids across a closed month, the forced close, warning emails, "sin movimientos", books that never change | c-75 a, R1 | 13b `153b7ee1` |
| Opening stock loads | c-23 a | 12f `ce08e8f0` |
| Suppliers: local or foreign, foreign tax id, defaults, the open-orders hold, the Documentos and DTE tabs | N-14, round 2 points 2.6..2.9, R-3 (PRV kept) | T-SUP `05be11a4`; the rejected-differences hold `483740ec` |
| The pricing workbench (margin pricing, MP batches, margin lights, break-even sheet, margins per family, ABC), the cost basis, the Souvenirs account per branch, the till re-pricing, the lines grouped by account, the practice company | N-3, R-13 c, R-21 b, N-18 a, N-21 c, N-4 b (company), R-3 (MP) | T-PRICE stages 1-4 `aac7ff3d` |
| The segment discount replacing the associate rate; a SOCIO's credit sale bound to the cashier's session | R-14 b | T-PRICE stage 5 `c77995dd` (0.200.2) |
| Customers: segments, CUI, the roster batch decided by two people, the clean-up, institutional contracts, 112010107, "Crédito" at the till, six aging buckets | N-5, N-6 b (first step), N-7 b, N-19 b, N-22 b | T-AR `cbc9450e`; buckets `4c320987` |
| The item master import, with the catalogue seed | N-2 | 12g `84dbb38c` |
| Stock adjustments, merging shrinkage and internal consumption, AJI-YYYY, with another person's approval | N-1, R-11 a (612010160), c-105 b, c-24 c, R-3 (AJI) | 17-adj `26c7d2bd` |
| The five boards and the business-line matrix; customer profitability dropped | N-16 a, R-16 b, R-17 a, R-18 c, F-1 b..F-4 c | 18b `9453128d`; stage 3 `9d4afd10` (0.200.1) |
| Budgets, and budget against actual | c-46 b, c-110 b..c-112 b | 18c-d `737f2da3` |
| The cash-flow statement, the rubros and the map | c-114 a | 18e `d24f19ca` (0.200.3) |
| Assets: transfer and write-off with its void; the asset sale; the void after a later run (BR-AST-019) | 19b, 19c | `dba1efa6`, `68de1b90` (0.200.4), `d93585a0` |
| The margin reports' note on a late sale or void | (2026-12-09 decision) | `20ef8b23` |
| N-20's conflict opened and decided (held, G-55) | conflict #17 | `6ca43672` |

## Built on a provisional answer (not gaps; listed so the 0.231.0 call sees them)

- **To the accountant, numbered:**
  - a-30 and R-11: 612010160 for adjustments. The handoff's "shrinkage waits for a-30" is stale: 17-adj merged shrinkage.
  - a-42: the class accounts.
  - a-59: 12f's contra accounts.
  - a-60: December's forced close.
  - a-67: the cash-flow map.
  - a-68 and a-70: BR-AST-018 and the write-off and sale accounts.
  - a-73: the books' month for a late document.
  - a-77: a late invoice's asset date.
- **To the accountant, not yet numbered (a-78+):**
  - R-21: Souvenirs revenue per branch, and which branch takes 411010202.
  - Whether batch-billed services keep the customer's own sales account.
  - ABC's cost and its "Sin notas de crédito" label.
  - 211010105 `SUPPLIERS_FOREIGN`.
  - 112010107 receivables (N-7).
  - The CUI on the sales book (N-22).
  - Cash as all of 111 (F-1 b).
  - `ASSET_SALE_REVENUE` and `ASSET_SALE_COST`.
  - SOCIO credit days of 1 to 365.
- **Provisional answers that open gaps rely on, without blocking them:**
  - a-32 (G-36);
  - a-61, a-62, a-74 and a-75 (G-10..G-12, G-19);
  - a-63 (G-39);
  - a-34 (G-40);
  - a-64, a-65 and a-54 (G-28..G-31);
  - a-66 (G-47);
  - N-9's tax accounts (G-13).

## Not a gap: excluded on purpose (22)

1. **R-1:** BR-SUP-001 stands; no change request (round 2 a).
2. **R-2:** BR-CLI-004 stands (round 2 c).
3. **R-6..R-10:** ours stands (c-25 a, c-79 b, c-81 b, c-103 a, c-104 b). They are enforced inside G-19, G-15, G-11, G-29 and G-30.
4. **R-12:** c-67 a stands (a warning and a confirmation, built in 12d).
5. **R-15:** c-51 a stands (every note authorised), enforced in G-42.
6. **N-4's practice mode and practice till:** out (F-5 a). The practice company seed is built.
7. **Customer profitability:** dropped (R-16 b reverses c-115 b and c-116 b). The matrix took its place.
8. **18f "Centro de reportería":** kept out by ADR-0024's 1g deviation (accepted 2026-12-08), which is later than the V136 plan §5b
   Q2's "in" (2026-12-06), and `UseCase-REP.md` reads "deliberate". Flag: the user may pull it back.
9. **"Organización y centros":** not ported (ADR-0024 1g; the dimensions do its job).
10. **Physical counts:** out (round 6 N-1).
11. **V231's yearless codes:** `PL-`/`PE-`, `LIQ-`, `ACH-`/`TRF-`/`SAT-`, `CL-SAP-` and `AJI-000001` are not taken (R-3 a: our yearly
    format).
12. **Cheque printing:** c-29 b (bucket 2).
13. **The other bucket 2 differences:** BR-SAL-005, BR-PAY-017, BR-SUP-005 and BR-SUP-009, the header discount, and ADR-0004's company
    checks.
14. **Bucket 1 demo-only:** the self-approvals, the seeders and `bba144Normalize`.
15. **The §3B Draft-rule differences decided our way:**
    - `repartir` (4-J a);
    - six buckets, not seven (N-19 b);
    - credit days up to 365 (5-J a);
    - a reason on inactivation (5-K a);
    - the DTE reload skipped (BR-INT-007);
    - one rate per segment, not × 0.95 (4-L a).
16. **The fixed CC-02 and CC-03 cost centres:** parked in the 2026-12-01 review, and not ported (17-adj).
17. **BR-REP-001's legal folios:** a legal requirement, not a prototype feature (V231 prints "PRELIMINAR").
18. **The splash artwork:** built with V231's image (ADR-0024). The client's permission and source file are a shipping condition, not
    a feature.
19. **12g's family and subfamily codes:** the seed uses Claude's proposed codes (T-INV decision 3). The client's confirmed table is data,
    not a feature.
20. **The Asociación's loans and savings (d-04):** not in V231.
21. **Backlog B-001..B-004:** our own refinements with no V231 counterpart. B-005 is G-55.
22. **The handoff's housekeeping:**
    - the `sale_book_idx` drop (an uncommitted migration on main);
    - 13b's forced-close web test;
    - 19c's screens at 375, 768 and 1280 px;
    - republishing the Design System artifact;
    - the 24 untyped `$any(load())` calls;
    - the doubled `report.read`;
    - 18c's budget and 17-adj's adjustment in the demo manual and story.

    These are quality debt, not parity.

## Id table (every review id placed once; cross-references in brackets)

| Id | Where |
|---|---|
| R-1, R-2, R-6, R-7, R-8, R-9, R-10, R-12, R-15 | excluded 1-5 [enforced in G-19, G-15, G-11, G-29, G-30, G-42] |
| R-3 | closed (PRV kept, MP, AJI) [TE in G-17, EMP in G-15, RAN in G-20, IMP in G-29, RF in G-37: each widens BR-NUM-002 by the user's word] |
| R-4 | G-19 |
| R-5 | G-21 |
| R-11, R-13, R-14, R-16, R-17, R-18, R-20, R-21 | closed |
| R-19 | G-49 |
| R-22 | G-17, G-18 |
| R-23 | G-05, G-12 |
| N-1, N-2, N-3, N-5, N-7, N-14, N-16, N-18, N-19, N-21, N-22 | closed |
| N-4 | excluded 6 (the company part closed) |
| N-6 | closed (first step) and G-49 (second step) |
| N-8 | G-17, G-18 |
| N-9 | G-13 |
| N-10 | G-20 |
| N-11 | G-29 [with G-19] |
| N-12 | G-30 |
| N-13 | G-14 |
| N-15 | G-05, G-12 |
| N-17 | G-43 |
| N-20 | G-55 |

**The rail's `COMING_SOON` ids** (11), each placed:

| Rail id | Gap |
|---|---|
| `fx-rates` | G-27 |
| `isr-withholdings` | G-10 |
| `imports` | G-29, G-30 |
| `purchase-history` | G-25 |
| `credit-debit-notes` | G-42 |
| `cash-flow` | G-08 (14g's planning, not 18e's statement) |
| `price-integration` | G-54 |
| `payroll` | G-48 |
| `integrations-centre` | G-50 |
| `fel-queue` | G-50 |
| `settings-backups` | G-53 |

## Top blockers

1. **14a's merge** (the critical path). G-10..G-12 hold G-05, G-13, G-14, 15b (G-32..G-38) and the IDP (G-47); through 14b they hold
   14c and 16.
2. **The user's go and use-case lists: 21 gaps.**
   - 14b's B1 lines and its employee record;
   - 14c-1's advances and 14c-2's settlement;
   - 14d..14g, 16e, c-107, c-108, 15c and account inactivation;
   - 20 with N-6's instalments, then 21;
   - 23b..23d.
   - The 3 unscoped or "later" points (G-03, G-26, G-43) also need a scope card.
3. **The accountant:** a-05 with conflict #6 (G-42), a-55 (G-02), 11a-2-B (G-04). Payroll's c-15 (the labour reviewer) is partial
   (G-48, G-49).
4. **The client:** N-8's real case (G-17, G-18) and a-11 INFILE (G-51).
5. **N-20:** held (G-55).

A parity release with known exceptions would have to name the 6 outside-blocked gaps and the held one (7). Everything else (48) is
in progress, ready, or waits on the user's own go.
