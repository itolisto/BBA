# Round 5: customers, credit and payroll deductions (R-2, R-15, R-19, N-5, N-6, N-7, N-19, N-22, and the customer and billing rules)

Drafted 2026-12-08 for the chat round (plan §4). Answer each point with its id and a letter. For N-5, answer each piece in / later / out.

**Sources**
- V231 lines were re-checked by grep on 2026-12-08. The main blocks:
  - the customers `ClientesAR`, L28040–28581;
  - the till `bba-v38-pos-script`, L18944;
  - the administrative invoice `bba-v29-clientes-script`, L14987;
  - the fiscal notes, L11080 and L11086;
  - batch billing `bba-v49-mass-billing-script`, L16670.
- The c-cards and d-07 are quoted from `v136-parity/decisions-2026-12-07.txt`, with the option texts from `v136-parity/drafts/*.json`.
  The rules are quoted from `backend/rules/` with their Status.

**Privacy**
- V231 L28056 embeds the client's real payroll roster: **183** associates, with names and SAP codes.
- This file gives the count only. No name or code is copied here, and none may reach a seed, a fixture or the demo.

**Default.** A point where V231 reverses a user answer or a Confirmed rule keeps ours unless V231 shows a concrete reason. A Draft rule
is more open, and each point says which kind it is.

**Cross-references**
- **The discount per segment** is round 4's R-14. N-5a here decides whether the segment exists as a customer attribute. Answer them
  together.
- **R-2 follows R-1** (round 2: the supplier change request against BR-SUP-001, Confirmed).
- **Associate credit** is one decision across N-6, R-19, 5-L (a pending limit) and 5-J (BR-CLI-003).
- **Accounts:** N-7 goes with round 4's R-21.
- **Numbering:** the roster's codes `CL-SAP-<code>` (L28099) have no year, against BR-NUM-002 (Confirmed). That is round 2's R-3. The
  default is that customers keep `CLI-YYYY-NNNNNN`, with the employee code as a field of its own.

**Points for the accountant or the labour reviewer** (chat cannot reach them; plan §4):
- R-19, the instalments: the law (BR-PRL-014).
- N-22, a FEL invoice without a NIT.
- N-7, the account 112010107.
- N-6, whether a store debt is an employer–worker debt.

Each is either decided provisionally by the user and built marked provisional (as a-42), or sent as a card a-77 onward.

---

## R-2. A change to an active customer waits as a request while the customer stays active

**V231**
- Three steps, three people (L28347, L28401–28402):
  - capture (`client.edit`);
  - «Validar expediente» (`client.review`);
  - «Autorizar» (`client.approve`);
  - the reviewer is not the creator, and the approver is neither (`autor!==r.creador&&autor!==r.revisor`).
- «Devolver con motivo» sends a request back.
- For an **active** customer the change waits as a request (`solicitudAR`). The customer's status is set to PENDIENTE_APROBACION only
  when it is not active (`if(!activo(c))f.status='PENDIENTE_APROBACION'`, L28401). The customer keeps selling on its approved data.
- The request's data replaces the record only at the final approval (L28402).
- The list shows «Solicitud · » followed by the request's state (L28313).
- An inactivation is refused while a request waits (L28522).

**Ours**
- BR-CLI-004 (Draft): «Changing a customer's NIT, credit enabled, credit limit, credit days, IVA exemption, …, associate (BR-SAL-024; since
  slice 12d), … starts a new approval round: the customer goes to PENDIENTE_VALIDACION, so an ACTIVO customer leaves ACTIVO until it is
  approved again, and a change during a round restarts it.»
- Its source: «the supplier's handling (BR-SUP-001 as Confirmed 2026-11-20..24 …)».
- BR-CLI-001 (Draft): «Only ACTIVO customers can be used by sales.»

**Options**
- **a) Ours stands.** A sensitive change takes the customer out of ACTIVO until approved, so no sale meanwhile.
- **b) V231's pattern.**
  - The sensitive change is stored as a pending request beside the customer.
  - The customer stays ACTIVO and is sold to, and checked for credit, on its approved values.
  - The request applies at the final approval. A second change waits or replaces it.
  - The approved data never includes an unapproved value, so this is not weaker than a. The cost is a pending-change record and its
    screens.
  - With segments (N-5a) and limits (5-L), every change to an associate's terms under a would stop that associate's purchases at the
    till until approved.
- **c) Whatever round 2 decides for R-1**, for symmetry between suppliers and customers.

**Recommendation: c, defaulting to a.** If the user keeps BR-SUP-001 (Confirmed) in round 2, keep BR-CLI-004. If R-1 moves to V231's
pattern, move both. The plan's default is "ours, for symmetry with R-1". The customer rules are Draft, so changing them alone is cheaper.
Note b's operational benefit at the till with many associates.

**What it changes (b)**
- Rules: BR-CLI-004 and BR-CLI-001 (Draft) rewritten.
- Use cases: UC-CLI-004..007.
- Built code: the customer's status guard (`db/migrations/V20261124120100__cli_customer.sql` and later), `partners/cli`, the approval
  subject CUSTOMER (ADR-0017 amendment 4), the customer dialog in `web/projects/areas/partners/src/customers`, and tests TC-CLI-004-*.

**Flag:** none.

---

## R-15. Partial credit notes posted with no approval

**V231**
- Unchanged since V136.
- The note form's handler, the last definition at L11086:
  - sends only a total annulment (`ANULACION_TOTAL`) to a request: «La anulación quedó PENDIENTE DE AUTORIZACIÓN GERENCIAL»;
  - posts every other note at once through `controlCreateFiscalDocument` (L11080), which checks the 60 days and the amount.
- The note's posting (L11080–11084) has two ledger details:
  - a credit-sale note's receivable is split by the sale's receivable lines (`movimientosCxcAR`, L11083);
  - a total annulment's cost reversal mirrors the sale's cost entry, line by line (L11084).

**Ours**
- c-51, as changed by the user on 2026-12-07. The page's answer file still shows b.
- `lists/15-split.md`, "Changed by the user (2026-12-07)": «c-51 is now **a**: every note is authorised by another person; at the till by
  the supervisor's co-signature (12d, UC-AUTH-015, purpose `CREDIT_NOTE`). 15d's money-hole guards are dropped; the single flow closes it.»
- Option a's text (F-provisional-values): «Valor provisional propuesto: un flujo único con autorización de otra persona — Ventas crea la nota
  en borrador (parcial, total o de débito) dentro de 60 días; otra persona la autoriza; entonces se contabiliza …»
- Plan §5f: this closes «a near-total partial note refunded in cash» and «a debt forgiven on a credit sale».

**Options**
- **a) Ours stands** (c-51 a). Every note is authorised by another person.
- **b) V231.** A partial note posts on issue. This reopens the money hole of c-51 b with c-100 a: a 99 % "partial" note refunded in cash
  from the till by its own author.

**Recommendation: a.** It is the user's answer of 2026-12-07, given precisely because of that hole. V231 adds no reason against it.
Take these two ledger details into 15d's design: they match c-99 b (a returned line reverses its own cost).

**What it changes:** a: nothing now; 15d is written with the two details. b: 15d's guards (a)..(d) return.

**Flag:** none new. Conflict #6 stays provisional until the accountant answers a-05.

---

## R-19. Payroll instalments: Abarrotes in full next month, Souvenirs in as few as one instalment

**V231**
- The form's note for a SOCIO (L28366): «Abarrotes se programa para la siguiente nómina. Cada compra de souvenirs lleva su plazo
  autorizado.»
- The instalment plan for a Souvenirs purchase:
  - «Número de pagos» is any whole number from 1 (L28480);
  - each instalment is at least Q0.01, starting in the purchase's month or later (L28487–28488);
  - it is set by `client.approve` (L28495);
  - amounts by `montoMes`, integer, the remainder spread over the first months (L28409–28412).
- «Cuotas de nómina» is a monthly summary for HR. «Conciliar abono» handles partly paid invoices (L28458).
- The plan **posts nothing**: there is no entry call in `ClientesAR`.

**Ours**
- BR-PRL-014 (Draft): «Payroll never deducts fines from wages, and employer-worker debts are recovered in at least five pay periods
  unless the worker pays faster.»
- Its source: «Law: Código de Trabajo arts. 60 (e) and 99 (Mintrab edition Oct 2024, VERIFIED per researcher)».
- The d-07 card (still blank) recalls «BR-PRL-014 (cinco o más períodos para deudas con el patrono) sigue en borrador» and b-21 b
  (uniforms and equipment: written authorisation, five or more periods).
- The labour reviewer is not named yet (c-55 a: «ninguno; se pide el nombre al diseñar la nómina»).

**Options**
- **a) BR-PRL-014 as written.** A deduction recovers a store debt in at least five pay periods. A worker who wants to pay faster pays at
  the till or by receipt. V231's one-month Abarrotes deduction is not adopted.
- **b) V231.** Abarrotes deducted in full the next month, and Souvenirs in N ≥ 1 instalments set per purchase.
- **c) V231's plan with the worker's written authorisation recorded** per purchase, and a floor the labour reviewer sets. Built
  provisional.

**Recommendation: ask the accountant and the labour reviewer. Build provisionally on a.** The rule cites the law as verified, and
whether a store purchase is an "employer–worker debt" under art. 99 is a legal reading Claude cannot settle. If the store is run by the
Asociación Solidarista (c-58 b, a separate entity), the creditor is not the employer, and the answer may differ. Ask that too.

**What it changes:** BR-PRL-014's statement and status (to Confirmed by the user or the accountant), the instalment rules of N-6 (slice
20), and payroll's deductions.

**Flag: LEGAL.** Card for the accountant and the labour reviewer:
1. Is a store purchase deducted from wages an employer–worker debt (art. 99)?
2. Does "at least five pay periods" apply to it?
3. Does a written authorisation by the worker allow fewer?
4. Does it change if the creditor is the Asociación?

---

## N-5. Segments, the roster, the bulk clean-up and institutional contracts (each: in / later / out)

**N-5a. Customer segments**
- V231:
  - five kinds (L28044): SOCIO «Empleado asociado», EMPLEADO «Empleado no asociado», PUBLICO «Público general», INSTITUCIONAL, and
    ANTERIOR «Pendiente de clasificar»;
  - the consumer final counts as PUBLICO (L28190);
  - INSTITUCIONAL customers are not offered at the till (L28050);
  - only SOCIO buys on credit (L28051).
- Ours: one `associate` flag (BR-SAL-024, BR-CLI-004; `customer_associate_ck`).
- **Recommendation: in.** Round 4's R-14 then gives each segment its discount (R-14 b).
  - The segment replaces the flag and is a sensitive field.
  - ANTERIOR is the value for migrated customers until classified.
  - The consumer final is fixed at PUBLICO (BR-CLI-007).

**N-5b. The associate roster from payroll**
- V231:
  - **183** associates from «Planilla noviembre 2026» (L28056, L28102), keyed by SAP code;
  - each is created ACTIVO, with credit and a pending limit (L28095–28102), with no approval round;
  - `enPlanilla` matches by SAP code (L28058–28061).
- Ours: no employee master. Employees become a third partner kind in 14b (plan §5f); payroll (20) adds their labour data.
- **Recommendation: later, with 20.**
  - A customer's SOCIO segment is checked against the employee partner and their association membership, once 14b and 20 exist.
  - Until then the segment is set by hand through the round (BR-CLI-001).
  - The real roster never enters seeds or demo data.

**N-5c. The bulk clean-up («depuración»)**
- V231: `depurar` (L28077–28086) runs by itself at sign-in (L20077) and on restore (L10570). Every customer that is not CF, not on the
  roster and not created in the new screen (`delCatalogo`, L28062) is moved to a historical list. It checks no balance and records no
  reason.
- Ours:
  - BR-CLI-001 (Draft): «A customer is never deleted»;
  - BR-CLI-009 (Draft): «A customer with an open receivables balance cannot be made INACTIVO or BLOQUEADO, and a reason is required to
    do either.»
- **Recommendation: out as an automatic clean-up. Later as a bulk inactivation.** A holder of `customer.block` selects customers and
  gives one reason. Each customer is checked as UC-CLI-008 checks one: zero balance, and no pending change if R-2 b.

**N-5d. Institutional contracts**
- V231: a contract per institutional customer (L28269):
  - a reference;
  - a business line: LN-07 «Renta de vehículos», LN-04 «Lavandería», LN-06 «Renta de equipo»;
  - a unit or plate;
  - dates.
  They are invoiced on the administrative channel (L28366).
- Ours: c-126 b (a service contract with posts and an hourly rate) is slice 21's.
- **Recommendation: later, folded into 21's contract design.** One contract concept with lines that are guard posts or rentals. 21's
  list asks whether rentals are billed monthly at a fixed fee.

**What N-5 changes**
- N-5a: BR-SAL-024, BR-CLI-004 and BR-CLI-007; UC-CLI-001..004; `V20261207140000__cli_customer_associate.sql`; the customer dialog;
  round 4's R-14.
- N-5b: 14b and 20's lists.
- N-5c: a new UC-CLI (bulk), from T4's reserved UC-CLI-010..012.
- N-5d: 21's list.

**Flag:** none legal. N-5b handles personal data: counts only.

---

## N-6. Associate credit at the store, deducted from payroll (answers d-07)

**V231**
- Credit is only for an active SOCIO with credit enabled: `credito=c=>asociado(c)&&!!c.credito` (L28051), used at the till as
  `isEmployeeCredit38` (L19115). Choosing CREDITO for anyone else is refused (L19560), and so are EMPLEADO and PUBLICO.
- The receivable goes to 112010107 (L28210; N-7).
- Abarrotes is deducted in full at the next payroll. Souvenirs go in instalments (R-19).
- The limit check is skipped while the limit is pending (L19276; see 5-L).
- An associate's sale has no due date, hence the aging's «Sin fecha» (the bucket's title, L28263). That associate sales are the ones without a due date is the plan's Appendix C, C6: not re-verified.
- The deduction plan posts nothing. Payroll is expected to collect it.

**Ours**
- d-07 (unanswered): «Crédito de empleados en la tienda: ¿quiénes son los «empleados Gentrac» y cómo se les cobra?»
  - a) «Empleados de ASTRA; se descuenta en planilla — Con autorización escrita y en los períodos que confirme la revisión laboral.»
    (recommended)
  - b) «Empleados de Gentrac, otra empresa del grupo; se cobra a Gentrac — Gentrac paga el saldo de sus empleados, a 112010106.»
  - c) «Empleados de ASTRA; pagan en caja como cualquier cliente a crédito — Sin descuento en planilla.»
- c-31 a: «los empleados son socios y clientes a crédito desde ya».
- BR-SAL-004 (Draft): a credit sale needs «an ACTIVO customer with credit enabled whose receivables balance … plus the sale total, IVA
  included, stays within the credit limit», and «its due date is the sale date plus the customer's credit days at issue».

**V231 answers d-07 with (a):** ASTRA's own payroll employees (by SAP code), members of the association, deducted from payroll.

**Options**
- **a) In now, whole.** Credit for SOCIO only, the instalment plan, and the deduction. The deduction needs payroll (20), which is not
  built, and the legal answer of R-19.
- **b) In two steps.**
  - **Now:** associate credit as an ordinary credit sale. SOCIO only, with a limit and a due date (BR-SAL-004 unchanged), collected by
    receipt.
  - **With 20:** the instalment plan and the payroll deduction. Payroll's deduction posts the collection: Dr salaries payable, Cr the
    associate's receivable. It is applied to the sales like a receipt.
- **c) Later, all with 20.**

**Recommendation: b, and record d-07 as answered (a) by V231** (the user confirms). The store can sell on credit to associates before
payroll exists. The legal floor of R-19 governs step two.

**What it changes**
- Rules: BR-SAL-004 (credit only for SOCIO, if N-5a), a new BR-SAL rule for the instalment plan, a new BR-PRL rule for the deduction
  (with 20). BR-PRL-014 per R-19.
- Code: UC-SAL-003 E6 (`SAL_CREDIT_NOT_ALLOWED` for a non-SOCIO at the till); `sales` and `payroll` (the module table already has
  `sales → payroll`).
- Slices: 15b (the counter) and 20.

**Flag: legal** (through R-19), and the d-07 confirmation.

---

## N-7. One receivables account, 112010107 «Clientes locales», for every customer

**V231**
- `cuentaCliente()` always answers 112010107 (L28210).
- The account is created under 1120101 if missing, and refused if it exists with another definition (L28214; L20088, L20120–20121).
- `MAP41` (L20051) names `CXC:'112010107'`, and keeps 112010102 as `CXC_GENTRAC`, Gentrac's receivable. Our V41 chart names
  112010102 «Clientes Abarrotes» and has 112010106 «Cuentas por cobrar Gentrac» (rows 28 and 32), so V231's two codes do not match
  the chart's names either.

**Ours**
- The demo's RECEIVABLES role is 112010102 «Clientes Abarrotes» (`db/seeds/070_demo_system_accounts.sql`, line 38).
- The official V41 chart we seed holds 112010101..106 and **no 112010107** (`db/seeds/data/chart_of_accounts_v41.csv`, rows 27–32).
- BR-CLI-012 (Draft): «A customer's own receivables account is the account the system role `RECEIVABLES` names or a posting account with
  the same parent (in the V41 chart, group 1120101)».
- `CLAUDE.md`: «Port only the official V41 chart of accounts (9-digit)».
- The partner kind CUSTOMER is on 112010101, 102, 104, 105 and 106 (`db/seeds/130_demo_account_partner_kinds.sql`).

**Options**
- **a) Ours stands.** RECEIVABLES stays on 112010102. All receivables (Souvenirs, services, associates) land in an account named
  «Clientes Abarrotes».
- **b) 112010107 added, named "Clientes locales (provisional)",** and named by the RECEIVABLES role,** with the partner kind CUSTOMER, as c-53 a
  added 612010160. BR-CLI-012 is unchanged, so a customer may still name a sibling (112010105 for transport and services, 112010106).
- **c) V231 fully.** Every customer is forced to 112010107, and the customer's own receivables account is removed. BR-CLI-012 and the
  customer field go.

**Recommendation: b, provisional, with an accountant card.** V231 gives a concrete reason: the current role account's name («Abarrotes»)
is wrong for most receivables. Adding the account follows the precedent of 612010160. c drops a choice the chart supports for no gain.

**What it changes (b)**
- Seeds: the chart CSV gets one row marked provisional; `070_demo_system_accounts.sql`; `130_demo_account_partner_kinds.sql`.
- Data: the demo receivables already posted on 112010102 stay there. The demo is reloaded (ADR-0022's demo script), with no migration
  of entries.
- Records: `docs/domain/glossary.md` if the name is new; the demo manual's account mentions.

**Flag: accountant.** Does 112010107 «Clientes locales» join the chart, and do the class-specific accounts 112010101/102 stay in use?

---

## N-19. Seven aging buckets

**V231:** «Corriente», «1–30», «31–60», «61–90», «91–120», «Más de 120», «Sin fecha» (L28263).

**Ours**
- BR-SAL-021 (Draft): «each open credit sale is aged by the days past its due date: current (not yet due, 0 days or less), 1-30, 31-60,
  61-90 or over 90 days.»
- From the 7b-2 list the user approved on 2026-11-25: «buckets Corriente, 1–30, 31–60, 61–90, +90 and Total».
- BR-SAL-004: every credit sale has a due date.

**Options**
- **a) Ours stands.** Five buckets.
- **b) Six buckets.** Add 91–120 and «Más de 120». No «Sin fecha»: under BR-SAL-004 every credit sale has a due date, including an
  associate's under N-6 b.
- **c) V231's seven.** «Sin fecha» only matters if associate sales lose their due date, which N-6 b does not do.

**Recommendation: b.** A read-only refinement the client asked for, and cheap. Ask whether the payables aging (UC-PAY-005, BR-PAY-007)
takes the same six buckets, for symmetry.

**What it changes (b):** BR-SAL-021; UC-SAL-006 (`ReceivablesService.kt`, `backend/modules/sales/.../rec/`), its web
(`web/projects/areas/sales/src/receivables`), its tests TC-SAL-006-*; and UC-REP-003 if a board shows buckets.

**Flag:** none.

---

## N-22. A customer without a NIT on a FEL invoice

**V231**
- A SOCIO with a SAP code needs no NIT. The check is `!d.nit&&!(d.segmentoAR==='SOCIO'&&d.codigoSAP)` (L28378).
- The till shows the NIT as «Pendiente» (L19528, L19542, L19578).
- The sales book prints «Pendiente» in the NIT column (L13286).
- V231 certifies nothing (L18947), so it never meets the certifier's check.

**Ours**
- BR-CLI-002 (Draft): «A customer's NIT is required and unique among the company's customers …».
- Its Related column: «a CUI or foreign id instead of a NIT waits for UC-SAL».
- BR-TAX-004 (**Confirmed**, a-06 b): «A DTE that names "CF" instead of a NIT, CUI or foreign id may be issued only for a total below
  Q2,500.00; from Q2,500.00 up the receiver must be identified.»
- BR-CLI-007: the consumer final is cash only, so a credit sale can never go to CF.
- BR-CLI-010 (Draft): validation needs «perfil fiscal verificado» (the NIT and name checked against the RTU).

**Options**
- **a) Ours stands.** NIT required. An associate without a NIT cannot be a credit customer. They buy as the consumer final, in cash and
  below Q2,500.
- **b) A CUI (DPI, 13 digits) accepted instead of a NIT for a person.**
  - The DTE names the CUI as receiver.
  - It is unique among customers, as a NIT is.
  - The fiscal mark is checked against the CUI.
- **c) V231.** The identifier is optional and shown «Pendiente». A credit invoice would go to an unidentified receiver: against
  BR-TAX-004 (Confirmed) at or above Q2,500, and a receiver no customer statement can name.

**Recommendation: b, provisional until the accountant confirms.** BR-TAX-004 already names the CUI as a valid receiver id, and BR-CLI-002
already defers it to the sales slice. c runs against BR-TAX-004 (Confirmed) at or above Q2,500.

**What it changes (b)**
- Rules: BR-CLI-002 (an id kind, NIT or CUI), BR-CLI-010 (what "verified" means for a CUI).
- Code: `customer_nit_ck` and the unique key (a migration); the DTE's receiver in `sales.api.FelCertifier` and the simulator
  (`integrations`); the sales book's column (UC-SAL-005); UC-CLI-003/004; and `docs/domain/guatemala.md` (the CUI as receiver).

**Flag: LEGAL** (accountant):
1. Does a FEL credit invoice to an employee with a CUI and no NIT meet the rules?
2. Must the CUI be verified, and against what?
3. Is the NIT check-digit algorithm (pending in `guatemala.md`) needed first?

---

## 5-J. BR-CLI-003: credit days up to 3,650, and a limit that may be pending

**V231**
- Credit days from 1 to 3,650 for any segment but SOCIO (L28375). A SOCIO has no days: payroll sets the timing (L28366).
- A SOCIO on the roster may have credit with the limit left blank, «pendiente» (L28376).

**Ours**
- BR-CLI-003 (Draft): «A customer on credit has a credit limit above zero and credit days above zero (at most 365); a cash customer (the
  default for a new customer) has both at zero.»

**Options**
- **a) Ours stands.** A limit above zero and days from 1 to 365.
- **b) Days up to 3,650.** The limit is still required.
- **c) V231.** Days up to 3,650, and a pending limit allowed (see 5-L).

**Recommendation: a.** Ask whether any customer really has terms above a year; if one does, take b. A pending limit is answered in 5-L.

**What it changes (b):** BR-CLI-003; UC-CLI-003/004 E2; the customer's check constraint.

**Flag:** none.

---

## 5-K. BR-CLI-009: inactivating a customer without a reason

**V231:** «Inactivar cliente» needs `client.block`, no operating balance and no pending request, and a confirmation. No reason is asked
(L28313, L28522).

**Ours:** BR-CLI-009 (Draft): «A customer with an open receivables balance cannot be made INACTIVO or BLOQUEADO, and a reason is required
to do either.» Built: UC-CLI-008 E2, E5.

**Options**
- **a) Ours stands.** A reason is required. Add V231's "no pending request" check if R-2 b.
- **b) V231.** No reason.

**Recommendation: a.** The reason is the audit trail of a stop, and it costs one field.

**What it changes:** a: only R-2 b's extra check. b: UC-CLI-008 E2.

**Flag:** none.

---

## 5-L. BR-SAL-004: a credit sale while the limit is pending

**V231**
- At the till, the limit check is skipped when the associate's limit is pending (L19276).
- The roster's associates are created ACTIVO with credit and a pending limit (L28095–28102), with no approval round.

**Ours**
- BR-SAL-004 (Draft): «A credit sale is allowed only to an ACTIVO customer with credit enabled whose receivables balance (BR-CLI-005,
  sales pending certification included) plus the sale total, IVA included, stays within the credit limit, checked under the customer's
  lock».
- BR-CLI-001 (Draft): «A new customer is PENDIENTE_VALIDACION; validation makes it PENDIENTE_APROBACION; final approval makes it
  ACTIVO».

**Options**
- **a) Ours stands.** No credit until a limit is approved. A roster import (N-5b, later) creates customers through the approval round,
  with credit off until a limit is set.
- **b) V231.** Unlimited credit while pending.

**Recommendation: a.** An unlimited pending credit is unbounded exposure, and a limit is exactly what the round approves (BR-CLI-004).

**What it changes:** a: nothing. b: UC-SAL-003 E7 and BR-CLI-003.

**Flag:** none.

---

## 5-M. BR-CLI-001 and BR-CLI-010: customers created outside the round

**V231**
- Roster customers are created ACTIVO with no review or approval (L28095–28102).
- The bulk clean-up moves customers silently (N-5c).
- Qualification («perfil fiscal verificado») is not asked of a SOCIO without a NIT (L28378).

**Ours**
- BR-CLI-001 (Draft): the two-step round. The consumer final is the only exception (BR-CLI-007).
- BR-CLI-010 (Draft): «A customer can be validated only when its fiscal profile is marked verified».

**Options**
- **a) Ours stands.** Every customer passes the round. A bulk load, when it comes, opens one round per customer, or one bulk round
  reviewed and approved by two people.
- **b) V231.** A trusted source (payroll) creates active customers directly.

**Recommendation: a.** Credit customers are exactly what the round protects. A bulk round (a later use case) answers the volume.

**What it changes:** a: nothing now; a bulk round would need an ADR-0017 amendment. b: BR-CLI-001's exception list.

**Flag:** none.

---

## 5-N. Batch billing: the contract rate from the price master, and c-126 b, c-128 b, c-129 b

**V231** (`bba-v49-mass-billing-script`, L16670–16705)
- The rate comes from the price master. Each contract is a SERVICIO «CON-<id>», «Servicios por contrato», priced per hour with IVA
  (`PRICE67`, L24421–24422; `contractRate`, L16695).
- A draft line is hours at that rate (L16695). The base, IVA and total are read-only (L16693).
- At emission, the rate is checked again («Revise la tarifa del borrador …», L16702) and the server is asked for a quote with the price
  versions (L16703).
- Only ACTIVO customers get a draft (L16688).
- Still one rate and one line per customer, per fortnight or month. No posts.

**Ours**
- c-126 **b**: «Contrato con puestos, cobro por hora — Cada contrato tiene uno o más puestos con su horario, sus horas del mes y su tarifa
  por hora; cada guardia se asigna a un puesto.»
- c-127 **b**: «Verificadas hasta el contrato, más los servicios adicionales pedidos …»
- c-128 **b**: «Otra persona revisa; el monto solo cambia corrigiendo horas, con motivo — Fecha y descripción editables; la base se
  recalcula de las horas.»
- c-129 **b**: «Frecuencia por contrato; una factura por contrato y período — Una línea por puesto; fechada al fin del período
  facturado.»
- BR-SAL-005 (**Confirmed**; a-03 a): contract rates include IVA.
- BR-SAL-023 (Draft): a service line priced off its list needs a supervisor «until batch billing, slice 21» (12d decision 4).

**Options**
- **a) The rate lives on the contract's post** (c-126 b).
  - Changed by `sale_price.update`, with a reason and a history like BR-INV-025.
  - The invoice line uses a generic service item, and its price comes from the post, so BR-SAL-023's co-signature does not apply to
    contract lines.
- **b) V231's home.** One SERVICIO item per contract in the price master, priced through UC-INV-024/025, which already have history and
  permission. With posts (c-126 b) this means one item per post, which crowds the catalogue.
- **c) a for the rate, plus V231's emission re-check.** A rate changed after the draft is refused at emission until the draft is rebuilt.
  This matches c-128 b: the amount moves only through hours or a rebuilt draft.

**Recommendation: c.** c-126 b, c-128 b and c-129 b stand: V231 still has one rate and one line per customer, and gives no reason to go
back. The re-check at emission is a good control to keep.

**What it changes:** slice 21's list (UC-BIL-001..009 and BR-BIL-005..012, ids reserved in `lists/15-split.md`, not yet written); BR-SAL-023 ("until 21" becomes "except contract lines"); BR-BIL-001
(per post).

**Flag:** none.

---

## Summary of recommendations

| Point | Recommendation | Reverses |
|---|---|---|
| R-2 change request | c: follow R-1 (default a, ours) | — by default |
| R-15 partial notes | a (c-51 a stands); take the two ledger details into 15d | — |
| R-19 instalments | ask accountant and labour reviewer; provisional a (≥ 5 periods) | — |
| N-5a segments | in (R-14 b follows it) | Draft BR-SAL-024 (flag → segment) |
| N-5b roster | later, with 14b and 20; never real data | — |
| N-5c depuración | out as automatic; later as a bulk inactivation | — |
| N-5d institutional contracts | later, inside 21's contract | — |
| N-6 associate credit | b: credit now as ordinary credit; deduction with 20; d-07 = a | — |
| N-7 112010107 | b: add as the provisional RECEIVABLES account; accountant | seed only |
| N-19 aging buckets | b: six buckets, no «Sin fecha» | Draft BR-SAL-021 |
| N-22 no NIT | b: a CUI accepted; legal flag | Draft BR-CLI-002 |
| 5-J BR-CLI-003 | a (ask whether terms over a year exist) | — |
| 5-K BR-CLI-009 | a (reason stays) | — |
| 5-L pending limit | a (no credit until a limit) | — |
| 5-M customers outside the round | a | — |
| 5-N batch billing | c: the rate on the post, with V231's emission re-check | — |
