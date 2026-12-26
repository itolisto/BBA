# BBA CORE demo manual

*A Spanish translation for presenters is `manual-demo.es.md` (it also prints the demo password in §1.2). This English file is the source: fix it first, then bring the translation along.*

For the person who presents. First written on 2026-12-01 from the code, the use cases and the translation files; its sections were brought up to date with each batch of slices since, the last time on **2026-12-26** for release **0.344.0** (prototype V344: money owed back to a customer and its refund, the cheque's confirmation, voiding a collected sale, the till). The demo data in §1.3 is the load of **2026-12-26** for release 0.344.0: `scripts/demo-data.py` run on a fresh (throwaway) stack. The §1.3 figures, the work waiting per person and the document numbers of every section are that load's, taken from the script's summary and read back through the API; the load also holds the Asociación Solidarista's story, September's two payroll runs, the salary advance and the 2027 budget draft. The live acts of §6 (the approvals), §7.2, §8 (invoice, payment), §9, §10 (sale and void), §11, §12, §13, §14, §15 and §16.3 were **rehearsed through the API** on a throwaway copy of the stack before 2026-12-07 (never on the demo database, so the start state in §1.3 is untouched), and the dashboards and the disabled-button notes were **looked at on the real screens**. **Not rehearsed:** the typing in §5.1 to §5.4, §6.1, §7.1, §4 and §19, the browser path of the two file imports (the importers' own tests cover the same headers and formats), and the filters of §17 (the trial balance's **Período** and dates, **Comparar con** on the two statements, the general ledger's **Alcance**: written from the code and its e2e specs). **Written from the code (and, where the load holds their data, read back through the API), not looked at on screen:** the one-step approval of R3 in §7 and the order's modification in §7.3, the waiting invoice of §8.1b and its statement in §8.3, the bulk record of a supplier with open orders in §15, the adjustment class and the later-dated void of §5, the item card's presentation fields of §16.3, the prices and the supervisor's co-signature of §16b, the quotes of §10.5, the terminals, the mixed payment, the ticket and the cashier's shortage of §12, the fixed assets of §16c (their depreciation, transfers, write-off and sale included), the pricing workbench of §16d, the cash flow, the budgets and their 2027 draft (§17b, §17c), the close checks, the company profile, the audit log's export and the approval plans of §19b, and everything in §19c and §19d (September's payroll and the V338 Nóminas, a credit note, petty cash, the employee and salary advances, the store-credit batch, the Asociación's *Atención al asociado*). V344's sections (§10.3, §11b, §12.1b) were walked step by step on the screens on 2026-12-26. If a screen differs from this text, trust the screen and fix the manual. The UI is in Spanish, so every on-screen label is quoted in Spanish; the explanations are in English.

Each section has **Say** (a short script for the audience), **Do** (steps with the exact menu path and what to type) and **Expect** (what the screen shows afterwards).

**Assumption:** the demo is presented in December 2026, the month of the load (2026-12-26). Dates in this manual are "today" or relative, except the history months. Past 31 December 2026 the year 2027 is not opened (§5.4 shows how: **Abrir ejercicio 2027**; until then every act dated today fails), the payables move buckets on 11, 16, 18 and 26 January 2027 (§1.3), the ISR withholdings of §8.5 turn *Vencidas* after their due date, the salary advance's discount date (31 December) passes with no December run, and the nightly forced close reaches November 2026 in January (§5.4). The script refuses to run outside July to December 2026, so **a fresh load after 31 December 2026 is not possible** (backlog B-055); what else depends on the day of the load is in §1.4.

---

## 1. Before you start

### 1.1 Run the stack

The stack is up on this machine: PostgreSQL, Redis, Mailpit and the file store (`storage`, an S3 stand-in on port 19000, for product photos) in Docker, the API on `http://localhost:8080` and the web app on `http://localhost:4200`. If it is not, see `README.md` and `web/README.md` (database, file store, migrations and seeds with `docker compose --profile seed up -d`, then `docker compose wait seed`; the API with `./gradlew :app:bootRun --args='--spring.profiles.active=dev'`; the web with `npm start`).

Open **http://localhost:4200**. Emails of the invitation and password flows land in Mailpit, **http://localhost:18025** (nothing leaves the machine).

### 1.2 Accounts

There is one shared password for every demo user. It is in `db/seeds/README.md` ("Demo users"); it is not copied here. Every email ends in `@example.test`.

Use **`admin@example.test`** for any single-user tour: it holds every permission. For the full story you switch between people, because the system separates duties (the one who asks cannot approve; the one who records cannot void):

| Actor | Email | Profile | What they do in the demo |
|---|---|---|---|
| Administrator | `admin@` | `ADMIN` | Everything; the only one who authorises purchase orders above Q25,000; invites users; edits the chart; the only one who edits the company profile (**Configuración → Empresa**) and exports the audit log |
| Accountant | `contador@` | `CONTADOR` | Posts journal entries; records supplier invoices (and compares a waiting one with its order again); issues sales and cash receipts; imports SAT's DTEs; reads books and reports; loads, edits and voids fixed assets; cannot void or close periods |
| Finance manager | `finanzas@` | `FIN_GER` | Approves, rejects and voids supplier payments; voids entries, invoices, sales, receipts and bank movements; closes and reopens periods; reopens a bank reconciliation; sets sale prices and the associate rate; co-signs a price or a discount at the seller's screen; approves a refund to a customer (§11b) |
| Treasury clerk | `tesoreria@` | `TESORERIA` | Prepares supplier payments; records bank movements and customer receipts; confirms a customer cheque's funds; prepares refunds to customers; reconciles banks; reviews a cash close |
| Buyer | `compras@` | `COMPRAS_AUX` | Requests suppliers; prepares and submits purchase orders; proposes an approved order's modification after a rejected difference; requests stock transfers |
| Purchasing reviewer | `revisor@` | `COMPRAS_REV` | Validates suppliers; reviews purchase orders (approves one up to Q5,000 alone) and order modifications |
| Logistics manager | `logistica@` | `LOG_GER` | Approves suppliers; approves orders up to Q25,000 in one step; authorises or rejects a supplier invoice's differences with its order; authorises stock transfers; creates products (without prices) |
| Sales assistant | `ventas@` | `VENTAS_AUX` | Requests and edits customers; issues sales (credit or counter); quotes |
| Sales reviewer | `revisorventas@` | `VENTAS_REV` | Validates customers |
| Commercial manager | `comercial@` | `COM_GER` | Approves and blocks customers; reads the price changes (since slice 15b no longer co-signs) |
| Store supervisor | `supervisor@` | `SUPERVISOR_TIENDA` | Co-signs a price or a discount at the seller's screen; reviews a cashier's close; voids or corrects another person's deposit (slice 15b); voids a cash sale to *Consumidor Final* of an open till (§12.1b) |
| Cashier | `cajero@` | `CAJERO` | Opens, deposits from and closes cash sessions; sells at the counter; collects cash |
| Auditor | `auditor@` | `AUDITOR` | Read-only everywhere, plus the audit log (no export), the approval plans and the price changes |
| Human resources | `rrhh@` | `RRHH` | Keeps the labour files, the attendance and the **Control de personal**; records altas, bajas and suspensions; prepares payroll runs, saves the employees' cards and generates the operator's report (§19c.1) |
| Operations head | `operaciones@` | `OPE_JEF` | Validates a period's novedades; sees the attendance without the salaries (§19c.1) |
| One person, two companies | `externo@` | `AUDITOR` in Empresa Demo, `ADMIN` in Otra Empresa Demo | Shows the company picker at sign-in and **Cambiar empresa** under the company name at the top of the side menu (asks for the password again) |
| One person, Empresa Demo and the Asociación | `direccion@` | `ADMIN` in both | The demo's company switch (UC-AUTH-020): **Cambiar empresa** under the company name at the top of the side menu asks the password again and closes the current session (§19d) |
| Nobody | `sinperfil@` | none | Shows what a user without a profile sees: a side menu with only **Por atender** and **Mi cuenta**, and the notice on **Por atender** (§3) |

Company: **Empresa Demo, S.A.** (all of the above except `admin2@` and the `…2` users, who belong to **Otra Empresa Demo, S.A.** and prove that one company never sees the other's data).

A third company, **Asociación Solidarista Demo**, has its own **chart** (192 accounts, ADR-0030), five bank accounts, six association profiles and, besides `admin3@`, `contador3@` and `auditor3@`, eight people: `operaciones3@` (Operaciones: quotes, member services), `analista3@` (also Operaciones: receives and analyses a request), `gerencia3@` (approves a credit up to the limit of Q50,000.00 and decides the exceptions), `junta3@` (above the limit), `presidencia3@`, `vicepresidencia3@` and `tesoreriajd3@` (the seats that sign a release: two different people must)  and `tesoreria3@` (records the disbursement). Its story is §19d; it is seeded for the demo only, and creating a company is not a feature yet (`db/seeds/README.md`, "The Asociación Solidarista").

A fourth, **Empresa de práctica** (T-PRICE), has `cajero4@`, `supervisor4@` and `precios4@` and the first company's products, stock and prices, to practise the till and the prices in (§16d.7; `db/seeds/README.md`, "The practice company").

**Switching people:** side menu foot → **Cerrar sesión** → confirm **Salir** in the dialog «¿Salir de BBA CORE?» → sign in again. `externo@` and `direccion@` change company without signing out of the page: **Cambiar empresa** under the company name at the top of the side menu (it asks the password again and closes the current session, UC-AUTH-020; the new company then opens on **Por atender** or the splash, like a sign-in). Five wrong passwords from this computer lock sign-in for 15 minutes, so type carefully.

**Tip:** keep two browser windows, one of them private, signed in as two different people. Several acts need two people in a row (§6, §7, §9, §12), and this saves the sign-out between them.

### 1.3 The data you start with

Loaded by `db/seeds` (the base) and `scripts/demo-data.py` (the story, loaded on **2026-12-26** for release 0.344.0). All amounts are quetzales (GTQ). Dated documents sit in two places: the **history** (January to November, summary journal entries, as a migration of earlier books would load them) and the **last days** (sales, counter sessions and receipts, with real documents).

| Area | What is there |
|---|---|
| Chart | The official V41 chart plus the company's own accounts, all provisional (376 accounts); fiscal year 2026 with **January to October *Cerrado*** and November and December *Abierto* |
| Months closed | 30 months closed by a person, **January to two months back** (January to October on a load in December) in Empresa Demo, Otra Empresa Demo and the Asociación (§5.4, §19d). The practice company closes none |
| Journal | The opening entry (`AP`, 2 January: bank, cash, stock and the three fixed assets below) and 44 summary entries, four per month from January to November (sales by region and business line, cost of sales, purchases of goods, operating expenses); `AJ-2026-000001`, an **adjustment** (class *Ajuste*) dated the 27th of last month, Q350.00 on `211010102` *Proveedores de servicios*, naming the supplier *Distribuidora La Económica* as its partner (§5.2); `DI-2026-000045` (Q480.00, an electricity payment posted twice by mistake, dated the 26th of last month), **voided** by `finanzas@` with its reversal dated **today**, a later open month (§5.3); plus the entries every document posted (supplier invoices, payments, sales, receipts, cash sessions, bank movements), **ten monthly depreciation entries** (`DEP`, January to October, Q6,224.88 each: the story runs them, §16c) and two asset disposals (`BAJ`: the written-off laptop and the sold one, §16c), the accounting firm's five invoices and five payments with the payment to SAT (`EG`, §8.5), and `AJ-2026-000002`, the approved stock adjustment `AJI-2026-000001` (Q18.59, §16.7); 180 entries in all: `DI` 45, `VE` 53, `CO` 21, `EG` 20, `DEP` 10, `IN` 11, `PL` 4, `AP` 4 (the opening and the three stock loads), `RV` 5, `TB` 2, `BAJ` 2 and `AJ` 3 (`AJ-2026-000003` moves the money of the voided, collected sale to what the company owes back, §11b); among them the shortage repayment `RF-2026-000001` and the mixed sale's two (slice 15b), the confirmation of a deposit in transit `TB-2026-000002` (§12), the refund of the supplier's advance `IN-2026-000006`, the salary advance's cheque `EG-2026-000019` (§19c.6) and September's two payroll runs: `PL-2026-000001` (NOM-2026-000001 · LOT-2026-000001) with `PL-2026-000002` (its provisions), and `PL-2026-000003` with `…000004` (NOM-2026-000002 · LOT-2026-000002), all dated 30 September (§19c.1) |
| Results to date | Ventas netas Q533,021.03, **resultado −Q43,196.57** (margen bruto 43.08 %, margen neto −8.10 %), with costo de ventas Q303,378.91 and gastos de operación Q272,883.69: the gross margin tags as healthy and the net margin as bad, because ten months of depreciation (Q62,248.80), the written-off laptop's loss (Q5,000.00), the accounting firm's fees (Q27,000.00, §8.5), September's two payroll runs (Q16,970.93: `NOM-2026-000001`'s Q8,127.40, of which Q5,750.00 of pay, Q696.85 of the employer's contributions and Q1,680.55 of provisions, and `NOM-2026-000002`'s Q8,843.53, of which Q6,250.00, Q760.20 and Q1,833.33, §19c.1) and the damaged stock (Q18.59, §16.7) are in the expenses. Say so before someone asks why a company with sales shows a loss. Since slice 15b the Q20.00 shortage of `CAJ-2026-000002` is not an expense (it is the cashier's to repay, §12.3), and the mixed sale `VTA-2026-000023` (§12.1) is among the sales, as is seed 190's `VTA-2026-000001` (Q2,232.16 net, among it the Q892.87 of its Souvenirs line, which is why *Resultado por línea de negocio* shows *Souvenirs*) |
| Balances | Caja Tienda Q5,121.42 · Banco Industrial Q53,503.96 (after the two September lots and §11b's three receipts less the refund) · BAC Q27,386.58 (after the salary advance's cheque) · Depósitos en tránsito (`111020115`) Q246.00 · Clientes Q14,296.97 (account `112010107`, provisional) · Clientes tarjetas Q258.00 · IVA crédito Q8,702.88 · Inventario Q30,772.75 · Proveedores Q18,622.41 · IVA débito Q2,061.21 · Socios Q255,510.84 · Reembolsos a clientes por pagar (`211020114`, provisional) Q399.55 (the last four are credit balances). · Faltantes de caja por cobrar a cajeros (`112040111`, provisional) Q15.00: the Q20.00 and the Q5.00 shortages put on the cashier, less the Q10.00 repaid (§12.2, §12.3) |
| Fixed assets | 9 classes (*Inmuebles* … *Otros depreciables*, with their rates and accounts) and 3 opening assets (loaded with the depreciation they carried through December 2025; January 2026 is their first month to depreciate): `AF-2026-000001` *Pick-up Toyota Hilux 2023* (VEH, 0101), `AF-2026-000002` *Servidor de archivos Dell PowerEdge* (COMP, 0101), `AF-2026-000003` *Escritorios y sillas de recepción* (MOB, 0201); cost Q345,500.00 at the opening. **Monthly depreciation has run for January to October** (ten posted runs; November and December are waiting), so on the day of the load the three still carry accumulated depreciation Q243,696.66 and a book value of Q101,803.34, and the asset book shows **no difference** against the ledger (§16c). Two more assets were bought in the story (`CMP-2026-000016` and `…000017`, Q5,600.00 and Q4,800.00 from *El Estudiante*): `AF-2026-000004` *Laptop Lenovo ThinkPad* (Q5,000.00 net) **written off** (*Baja*, stolen, its movement `MAF-2026-000002`) and `AF-2026-000005` *Laptop Dell Latitude* (Q4,285.71 net) **sold** to *Fundación Educativa Maya* for Q5,000.00 on `VTA-2026-000022` (*Vendido*, authorised by `MAF-2026-000003`); the pick-up's transfer to Quetzaltenango is `MAF-2026-000001` (§16c) |
| Suppliers | 6: three *Activo* (*Distribuidora La Económica* and *Papelería El Estudiante*, with a debit account set so the SAT bulk record works, and *Rivera y Asociados, Contadores*, the ISR story of §8.5, slice 14a), one *Pendiente de revisión* (`PRV-2026-000003`), one *Pendiente de aprobación* (`PRV-2026-000004`), one *Bloqueado* |
| Purchase orders | `OC-2026-000001` *Facturada* (Q1,200) · `OC-…000002` *Aprobada* (Q12,000, **not invoiced**: the live invoice of §8) · `OC-…000003` *Pendiente de autorización* (Q28,800, waits for the administrator) · `OC-…000004` *Pendiente de revisión* (Q900) · `OC-…000005` *Borrador* (Q420) · `OC-…000006` *Aprobada* (Q2,240, **not invoiced**: the order the SAT file points at, §15) · `OC-…000007` *Aprobada* (Q1,200: 200 × AB-004 at Q6.00), billed at Q6.30 by `CMP-2026-000014`, which **waits for `logistica@`** (§8.1b) · `OC-…000008` *Aprobada* (Q600: 100 × AB-004 at Q6.00), billed at Q6.40 by `CMP-2026-000015`, whose difference `logistica@` rejected; its **modification 1** (to Q6.40, Q640.00), proposed by `compras@`, **waits for `revisor@`** (§7.3) |
| Supplier invoices | 23: eleven spread over the last months; `CMP-2026-000012` Q1,200.00 (against OC 1) and `CMP-2026-000013` Q1,500.00 (direct expense, paid by cheque from BAC); `CMP-2026-000014` *Por autorizar* (Q1,260.00, OC 7) and `CMP-2026-000015` *Diferencia rechazada* (Q640.00, OC 8), both dated today, neither posted; `CMP-2026-000016` (Q5,600.00) and `CMP-2026-000017` (Q4,800.00), today's two laptops, are posted and unpaid; `CMP-2026-000018..22`, the accounting firm's five (§8.5), are paid; `CMP-2026-000023` (Q3,360.00, *La Económica*) is the invoice that applies the supplier's advance `ANT-2026-000001` (below). **Three are unpaid and old**: `CMP-…000005` Q1,640.00 (dated 105 days before the load), `CMP-…000007` Q3,902.41 (75 days), `CMP-…000009` Q1,480.00 (40 days) |
| Supplier payments | Sixteen posted (`PAG-…000001..8` and `…10..17`: `…11..15` the accounting firm's, §8.5, `PAG-2026-000016`, the Q5,000.00 payment of the supplier's advance, below, and `PAG-2026-000017`, the **salary advance**: a Q300.00 cheque from BAC to *Colaborador demo 2*, an employee payment in the same series, entry `EG-2026-000019` debiting `112040105` *Cuentas por Liquidar*, §19c.6) and **`PAG-2026-000009` waiting for approval** (Q1,480.00, for `CMP-…000009`) |
| ISR withheld (slice 14a) | Five payments to *Rivera y Asociados, Contadores* (three in the previous month, two today), four with ISR withheld: the previous month's Q500.00 and Q250.00 paid to SAT in `PSA-2026-000001` (Q750.00, both with SAT's certificate), the third's base (Q2,000.00) below Q2,500.00 so nothing withheld; today's Q150.00 and Q300.00 (adjusted from Q350.00, with its reason) **pending** on "Retenciones ISR", Q450.00 (§8.5) |
| Payables aging | Q18,622.41 on 2026-12-26: *Corriente* Q10,400.00 (the two laptops, of El Estudiante), *1–30 días* Q2,680.00 (`CMP-…000012`, Q1,200.00 of La Económica, due 18/12, and `CMP-…000009`, Q1,480.00), *31–60 días* Q3,902.41, *61–90 días* Q1,640.00 (La Económica Q5,102.41, El Estudiante Q13,520.00); there are six invoices and no bucket past 90 days, and the aging comes in six buckets since T-AR. The two waiting invoices are not in it: an invoice counts once posted, from its invoice date (BR-PAY-007). Invoices move one bucket as the days pass (every supplier has 30 days of credit; a bucket counts the days past the due date): `CMP-…000007` to *61–90* and `CMP-…000005` to *91–120* on 11 January 2027, `CMP-…000009` to *31–60* on 16 January, `CMP-…000012` to *31–60* on 18 January and the two laptops to *1–30* on 26 January (the invoices are dated relative to the day of the load, so these dates move with it, and all fall after 31 December) |
| Customers | 15 (eleven, and the four of the roster batch below), each with a segment (T-AR): *Consumidor Final* (Público general), three active (*Hotel del Lago* Q50,000 credit, Institucional; *Lucía Morales Ejemplo* Q5,000 credit, **Empleado asociado** `DEMO-0001`; *Fundación Educativa Maya* exempt, Q15,000 credit, Institucional), *Constructora Altiplano* waiting for validation (its RTU mark is off, Institucional), *Carlos Ruiz Ejemplo* (Empleado asociado `DEMO-0002`) waiting for approval, *Comercial San Andrés* blocked, and *Panadería La Espiga* and *Ferretería El Clavo Ejemplo* active on cash (all three **Pendiente de clasificar**; El Clavo is kept for the clean-up's e2e test, so stop *La Espiga* in a demo), *Jorge Castillo Ejemplo* active on cash (**Empleado no asociado**, identified by an invented CUI: his invoices show "CUI"), and *Distribuidora Agente Ejemplo, S.A.* (`CLI-2026-000011`, Institucional, an IVA withholding agent: see *Advances* below). All the people are invented: the client's real associates come only through its own roster load. *Hotel del Lago* has two institutional contracts (`CT-HOTEL-01`, `CT-HOTEL-02`) and, after the script, *Fundación Educativa Maya* one (`CT-FUND-01`); the script also leaves a roster batch of four invented associates (*Padrón de asociados de ejemplo …*) waiting for its review, whose four customers (`CLI-2026-000012..15`, *Empleado asociado*) wait for validation: that is why *Clientes por revisar* counts 5 on **Por atender**. *Lucía Morales Ejemplo* owes Q2,509.51 (Q2,500.01 of seed 190's sale and Q9.50 of the segment sale below), so her Q5,000.00 credit has Q2,490.49 left |
| Sales | 27: `VTA-2026-000001`, seed 190's credit sale of 10 November to *Lucía Morales Ejemplo* (Q2,500.01, due 10 December, in the seeded session `CAJ-2026-000001`: the store-credit batch's sale, §19c.5), five story credit sales `VTA-2026-000002..6` (`…000005` voided), seven counter sales `…000007..13`, and then: the **segment-discount sales** `VTA-2026-000014` (*Empleado asociado* = discount *Socio*: *Lucía Morales Ejemplo* at the till: 5 % = Q0.68 off, total Q12.82), `…000015` (the same *Socio* on credit: 5 % = Q0.50 off, total Q9.50), `…000016` (*Empleado no asociado* = discount *Empleado*: *Jorge Castillo Ejemplo*: 10 % = Q0.90 off, Q8.10) and `…000017` (*Institucional*, *Fundación Educativa Maya*: 3 % = Q0.54 off, Q17.46), `…000018` (*Consumidor Final*, no discount, Q23.00), `VTA-2026-000019` to `…000021` (the advances and the withholding agent's sale, below), `VTA-2026-000022`, the **sale of the Dell laptop** to the foundation, Q5,000.00 on credit (§16c), since slice 15b `VTA-2026-000023`, the **mixed sale** at the counter (Q42.00: Q25.00 in cash, Q17.00 by card, §12.1), and `VTA-2026-000024`, a cash sale of Q37.00 of the session of the deposit in transit (§12), and `VTA-2026-000025..27`, the three collected credit sales of §11b (`…000026` voided); the books show the DTE of each (series `SIM…`: the simulated certifier, §10) |
| Quotes | `COT-2026-000001` *Abierta*, Q1,375.00, for the prospect *Constructora Peñón, S.A.* (two lines, a Q50.00 discount, valid 15 days): the live act of §10.5; `COT-2026-000002` *Convertida*, the hotel's, Q5,070.00, converted into `VTA-2026-000006` at its quoted prices |
| Prices | Branch prices: `AB-010` at 0101 (Q38.00), `AB-005` and `AB-003` at 0201 (seeded) and `AB-009` at 0101 set to **Q32.50** by `finanzas@` in the load; **Historial de cambios** has 4 rows, plus the lines of the price batch at 0201 (§16d.3, written from the code). Segment discounts set by the load (the discount segments *Socio* = *Empleado asociado*, *Empleado* = *Empleado no asociado*, *Institucional*): 5 %, 10 % and 3 % (the seeded rates are 5 %, 0 and 0: the load raises the other two so every segment can be shown, §16b.5). The practice company has one cash sale by `cajero4@` at 0101, its session open (§16d.7) |
| Receivables aging | Q14,296.97 over seven sales: *Corriente* Q11,796.96 and *1–30 días* Q2,500.01 (seed 190's sale, due 10/12, seeded directly and not through the five-day rule): Hotel del Lago Q5,070.00, Fundación Maya Q6,717.46 (its Q1,590.00, the discounted Q17.46, the Q110.00 left after the advance and the laptop's Q5,000.00) and Lucía Morales Q2,509.51 (that sale and her Q9.50) |
| Cash sessions | `CAJ-2026-000001` (0101, `CAJA-01`) *Cerrada*, opened on 10 November, no difference: seeded by seed 190, it holds that seed's sale. `CAJ-2026-000002` (Zona 12) *Cerrada*, deposited Q246.00 to BAC (in transit until §14.3, slice 14e), card sales Q241.00, its Q20.00 shortage confirmed by `supervisor@` and **put on the cashier** (the limit is Q0.00 since slice 15b, so every difference is reviewed, and the reviewer says who bears a shortage); `CAJ-2026-000003` (Escuintla) **waiting for review** (a Q350.00 shortage; it holds the associate's sale); `CAJ-2026-000004` (Zona 12, `supervisor@`) *Cerrada*, which received the cashier's Q10.00 repayment `RF-2026-000001` (§12.3); `CAJ-2026-000005` (Zona 12) *Cerrada*, with the **mixed sale** `VTA-2026-000023` (part in cash, part by card with voucher `VOU-000514`, §12.1); `CAJ-2026-000006` (Zona 12) *Cerrada*, whose Q37.00 cash sale was deposited whole to BAC (`BOL-T2612`, Q37.00) and confirmed from BAC's line, Q5.00 short and put on the cashier by `TB-2026-000002` (§12). Each branch has three terminals, `CAJA-01` to `CAJA-03`. Nobody has an open session |
| Money owed back to customers and refunds (V344, §11b) | Three credit sales to *Distribuidora Agente Ejemplo*, all collected into BI, so the customer owes nothing and no aging figure moves. **A** `VTA-2026-000025` (Q368.60, 10 × `AB-010`), paid by cheque `55102` (`REC-2026-000004`, funds confirmed by `tesoreria@`); credit note `NCV-2026-000002` (Q184.30, 5 returned to the warehouse, receipt `REC-BOD-0001`); refund **`RCL-2026-000001`** Q100.00 *Contabilizado* and **`RCL-2026-000002`** Q84.30 (cheque `700101`) *Pendiente de aprobación*. **B** `VTA-2026-000026` (Q252.20, 8 × `AB-009`), paid by transfer (`REC-2026-000005`), then **voided** by `finanzas@` (the goods never left): Q252.20 *Por devolver*. **C** `VTA-2026-000027` (Q126.10, 4 × `AB-009`), paid by cheque `55117` (`REC-2026-000006`, **not confirmed**), with credit note `NCV-2026-000003` (Q63.05, 2 returned, `REC-BOD-0002`): Q63.05 *Por devolver*, waiting for the cheque |
| Bank | BI Monetaria principal and BAC Monetaria quetzales. **November of BAC is reconciled and closed** (closing Q8,500.00: the transfer in and the cheque out). **December of BAC is left for you to import** (§14) |
| Inventory | 8 products at 4 branches (three opening loads `INI-2026-000001..3` at 0201, 0301 and 0401), each on a family of the seeded catalogue (5 classes, 164 nodes with the families and subfamilies, one family inactive; the catalogue's 2,567 items from the client's own list are in the catalogue without stock or cost, slice 12g), none with a photo; 2 flagged *Bajo*; `TRA-2026-000001` (24 × AB-001, 0101→0201) *Pendiente*; `TRA-2026-000002` (30 × AB-003, 0101→0301) *Completado*; two stock adjustments at 0301 requested by `compras@` (§16.7): `AJI-2026-000001` *Producto dañado*, 3 × AB-003, *Aplicado* by `logistica@` (entry `AJ-2026-000002`, Q18.59), and `AJI-2026-000002` *Cambio con proveedor* (2 × AB-004 out, 2 × AB-003 in, La Económica) *Pendiente* |
| Budget (slice 18c; written from the code, not rehearsed) | **Presupuesto 2026**: *Versión 1* *Aprobada* (the original, by `contador@`, approved by `finanzas@`: seven accounts of the story, each annual amount in twelve equal parts) and *Versión 2* **En aprobación**, a modification raising December's *Servicios de Mensajeria* (`411020105`) by Q10,000.00, waiting for `finanzas@` or `admin@` (§17b). The seven accounts are marked *Cuenta presupuestable*. **Presupuesto 2027**: *Versión 1* **Borrador**, by `contador@`, nine lines from 2026's actual plus 5 %, annual **Q1,022,155.68** (§17b). A **reservation** of Q12,000.00 on `OC-2026-000002`, December, cost-of-sales cell `511010101`, *Pendiente* (it settles when §8.1 invoices the order) |
| Payroll (slices 20a to 20d and V338's Nóminas; written from the code and the API) | Three invented labour files: the guard `G-0001` (*Quincenal*, paid by cheque), the administrator `A-0001` (*Mensual*, by transfer) and `A-0002` (*Mensual con anticipo quincenal*, by transfer). **September** (the monthly pay period, validated by `operaciones@`) has **two ordinary runs, both *Pagada***: `NOM-2026-000001` (`A-0001`: gross Q5,750.00, net Q5,484.35) and `NOM-2026-000002` (`A-0002`, the month's settlement: gross Q6,250.00, net Q5,960.20). For each one `rrhh@` confirmed the month's **Control de personal** (BR-PRL-076), saved the cards and generated the operator's report (`NOM-2026-000001-OP1`, `NOM-2026-000002-OP1`); `contador@` reviewed, `finanzas@` approved (there is no close step, V338:Q5) and `tesoreria@` paid the lot (`LOT-2026-000001`, `LOT-2026-000002`, from BI by transfer). They posted `PL-2026-000001..4`, dated 30 September (§19c.1). Without them September could not close (§5.4 closes January to October). **The open fortnight:** on a load after the 15th it is **1 to 15 of the load's month** (1–15 December: the first fortnight, Q1, validated by nobody) and it holds **that month's** close (`PRL_PERIODS_UNPAID`, §19c.1); on a load on days 1 to 15 it is the previous month's 16 to its end and holds that month (§1.4). The legal parameters are loaded *Pendiente* until the reviewer signs, which the run's page flags (the banner was not re-read on this load) |
| Advances and the withholding agent (slices 14c-1 and 14f; written from the code and the API) | **Supplier:** `ANT-2026-000001`, Q5,000.00 to *La Económica*, paid by `PAG-2026-000016`, applied by the invoice `CMP-2026-000023` (Q3,360.00) and the Q1,640.00 left refunded into BI by `RAN-2026-000001`: balance Q0.00. **Customer:** `VTA-2026-000019`, the foundation's advance of Q5,600.00 in cash; `VTA-2026-000020` applies Q2,800.00 of it and invoices the Q110.00 left; the advance's balance is Q2,800.00. **Withholding agent:** `VTA-2026-000021` to *Distribuidora Agente Ejemplo* (Q7,275.00 on credit), collected by `REC-2026-000003` with Q116.92 of IVA withheld by the customer |
| Credit note, petty cash, employee advance, store-credit batch (slices 15d, 14c-3, 14c-2, A1 to A3; §19c) | **`NCV-2026-000001`**: a Q50.00 credit note (a discount) requested by `ventas@` on `VTA-2026-000003`, *Pendiente*, waiting for `finanzas@`. **Fondo de caja chica** *Caja chica de la tienda* (Q1,000.00, account `111010205`, 0101), custodian `tesoreria@`, with one voucher of Q85.00 (water bill, `612010121`); its balance is Q0.00 until a payment funds it. **`AEM-2026-000001`**, a Q500.00 advance to *Colaborador demo 1*, recorded by `contador@`, *Pendiente de pago* (since UX-17 an employee's advance numbers in the series `AEM`, and `ANT` stays the supplier's and the import's). **A salary advance** (V338:Q16, UC-PAY-071): `PAG-2026-000017`, a Q300.00 cheque from BAC to *Colaborador demo 2*, prepared by `tesoreria@` and approved by `finanzas@`, *Contabilizado* (`EG-2026-000019`), its discount date the month's last day, for the closing run (§19c.6). **Store-credit matrix** version 1 (V270's example ranges), prepared by `comercial@` and approved by `finanzas@`, and the **month's batch to RR.HH.** (slice A3) emitted by `comercial@` for the associate `DEMO-0001`'s credit sale of 10 November, seed 190's `VTA-2026-000001` (first instalments due in the load's month, Abarrotes whole): **Q1,666.67 for 1 associate**; the batch waits for its return (§19c.5) |
| December's close | Held by five checks (slice 13a): the **depreciation not run** (3 assets), the **bank reconciliations** of December (2 accounts), the cash close in review (`CAJ-2026-000003`), the supplier invoices waiting (`CMP-2026-000014`, with `CMP-2026-000015`'s rejected difference) and the **payroll period without an approved run** (1: the 1–15 December fortnight, `PRL_PERIODS_UNPAID`, §19c.1), and warned by a deposit still in transit (`CAJ-2026-000002`'s Q246.00) (§5.4, §18). **November** is held only by its depreciation (3 assets) and BI's reconciliation (a load on days 1 to 15 of a month holds the previous month with that month's open payroll fortnight besides, §1.4) |
| Asociación Solidarista (tenant `…0003`; §19d, written from the code and the API) | 15 members: eight seeded `ASD-001..008` (*Asociado demo n*, in every status) and seven of the story, `ASD-901..907` (*Asociado historia 1..7*). Seven credit requests, one per stage: `SC-2026-000001` *Cotización*, `…000002` *En aprobación*, `…000003` *Aprobado*, `…000004` *En liberación*, `…000005` *Autorizado* (loan `PR-2026-000001`, its order waiting in Tesorería), `…000006` *Vigente* (`PR-2026-000002`, a BONO14 single payment due this month's end, disbursement `DS-2026-000001`) and `…000007` *Vigente* (`PR-2026-000003`, *Financiamiento*, `DS-2026-000002`); every loan is Q10,000.00. Payroll-discount lot `RH-2026-000001` *Aplicado*, Q10,009.86 (December); exception `EX-2026-000001` *Pendiente* (on `PR-2026-000003`, pay Q100.00, *Emergencia familiar*, route *Gerencia*). Ledger: 10 movements posted (the eight seeded savings of September and October, the lot's, and `AH-2026-000009`), and `AH-2026-000010` (*Asociado historia 7*'s saving of Q800.00, today) left *Por contabilizar*; the association's journal holds `DI-2026-000001..10` and `EG-2026-000001..2`; January to October are closed |

**Four files** are written by the script to `docs/demo/out/` (ignored by git; made from what was recorded, so they match the books):
- `estado-de-cuenta-bac-<mes>.csv`: BAC's lines for today (§14).
- `dte-recibidos-sat.csv`: six received DTEs, today's date, fresh authorisations (§15).
- `retorno-rrhh-planilla-<AAAA-MM>.xlsx`: RR.HH.'s return of the month's store-credit batch, sheet PLANILLA, with what the batch sent for the associate `DEMO-0001` (§19c.5).
- `foto-ejemplo.png`: the sample photo (§16.3).

If you lose them, rerun the script on a fresh database (§1.4).

**Work waiting per person (the page "Por atender", whose lines are named here as the screen names them):**

| Person | Lines |
|---|---|
| `admin@` | *Proveedores por revisar* 1, *Proveedores por aprobar* 1, *Clientes por revisar* 5, *Clientes por aprobar* 1, *Órdenes de compra por revisar* 1, *Órdenes de compra por autorizar* 1, *Modificaciones de órdenes por aprobar* 1, *Facturas de proveedor por autorizar* 1, *Pagos por aprobar* 1, *Reembolsos a clientes por aprobar* 1 (`RCL-2026-000002`), *Presupuestos por aprobar* 1 (slice 18c), *Traslados por autorizar* 1, *Ajustes de inventario por autorizar* 1 (`AJI-2026-000002`), *Períodos de nómina con novedades por validar* 1 (the 1–15 December fortnight), *Mes anterior por cerrar* 1 (November; it opens **Períodos contables**), *Cierres de caja por revisar* 1, *Productos bajo el mínimo* 2 (a warning: it shows but is not counted) |
| `revisor@` | *Proveedores por revisar* 1, *Órdenes de compra por revisar* 1, *Modificaciones de órdenes por aprobar* 1 (`OC-2026-000008`'s modification 1), *Ajustes de inventario por autorizar* 1 (`AJI-2026-000002`) |
| `logistica@` | *Proveedores por aprobar* 1, *Facturas de proveedor por autorizar* 1 (`CMP-2026-000014`), *Traslados por autorizar* 1, *Ajustes de inventario por autorizar* 1 (`AJI-2026-000002`), *Productos bajo el mínimo* 2 (a warning; the order line is hidden: OC 3 needs the administrator; so is the modification line: OC 8's modification is level 1, the reviewer's step) |
| `finanzas@` | *Pagos por aprobar* 1, *Reembolsos a clientes por aprobar* 1 (`RCL-2026-000002`), *Presupuestos por aprobar* 1 (slice 18c: the 2026 modification), *Ajustes de inventario por autorizar* 1 (`AJI-2026-000002`), *Mes anterior por cerrar* 1 (November) |
| `tesoreria@`, `contador@`, `supervisor@` | *Cierres de caja por revisar* 1 |
| `revisorventas@` / `comercial@` | *Clientes por revisar* 5 / *Clientes por aprobar* 1 |
| `compras@` | *Productos bajo el mínimo* 2 (a warning, so nothing is counted: this person signs in to the splash, not to **Por atender**) |
| `auditor@`, `ventas@`, `cajero@`, `rrhh@`, `operaciones@` | Nothing ("Nada por atender."). No payroll lot waits now, so nobody has a payroll line; when the December fortnight's lot is approved live (§19c.1), *Lotes por pagar* needs `payroll.read` besides `payroll.pay`, which `tesoreria@` lacks in the seeds: `tesoreria@` will not see that line, `admin@` will (reported, not changed, B-022). A credit note waiting for authorisation (`NCV-2026-000001`) is on no line: it is found on **Notas de crédito y débito** (§19c); nor is a cheque waiting for confirmation (`REC-2026-000006`): it is on **Cobros** (§11b) |
| `direccion@` | `ADMIN` in both companies: `admin@`'s lines in Empresa Demo and `admin3@`'s in the Asociación (inferred; not read) |
| `admin3@` (Asociación) | *Créditos de asociados por decidir* 1, *Liberaciones de crédito por firmar* 1, *Desembolsos de préstamos por registrar* 1, *Excepciones de cuota por decidir* 1, *Mes anterior por cerrar* 1 |
| `gerencia3@`, `junta3@` | *Créditos de asociados por decidir* 1, *Excepciones de cuota por decidir* 1 |
| `presidencia3@`, `vicepresidencia3@`, `tesoreriajd3@` | *Liberaciones de crédito por firmar* 1 |
| `tesoreria3@` | *Desembolsos de préstamos por registrar* 1 |
| `contador3@`, `auditor3@`, `operaciones3@`, `analista3@` | Nothing (`AH-2026-000010` is on no line: it waits on **Integración contable → Por contabilizar**, §19d) |

**Where each person lands, and the badge** (UX-4): signing in (and switching company) opens **Por atender** when the person's total is above 0, and the splash otherwise. The total leaves out the warnings (*Productos bajo el mínimo*, *Filas de DTE recibidos con alerta*, *Ventas rechazadas por el certificador*): from the lines above it is 20 for `admin@`, 5 for `finanzas@`, 4 for `revisor@` and `logistica@`, 5 for `revisorventas@`, 1 for `comercial@` and for `tesoreria@`, `contador@` and `supervisor@`, and 0 for the others, who land on the splash; in the Asociación 5 for `admin3@`, 2 for `gerencia3@` and `junta3@`, 1 for the three seats and for `tesoreria3@` (added up from the table, not read on screen). The same number is the badge on the group **Dashboards** and on the entry **Por atender** in the side menu ("99+" past 99); it is read at sign-in, whenever **Por atender** opens and when the tab comes back to the front after three minutes.

Since 2026-12-07 "Por atender" also has **"Facturas de proveedor por autorizar"** (opens **Compras → Facturas de proveedor** with the chip *Por autorizar*) and **"Modificaciones de órdenes por aprobar"** (opens **Compras → Órdenes de compra** on the tray **Modificaciones por aprobar**; then the order's page, section **Modificaciones**). A rejected difference (`CMP-2026-000015`) is on neither: it waits for the modification, not for an authoriser. **Centro de control** lists both invoices under «Documentos en espera» (§18).

### 1.4 Repeating the demo

**Which load this manual describes: a fresh one, on 2026-12-26 for release 0.344.0** (the §1.3 figures, the per-person lines and every document number are that load's, read back through the API). A database loaded before cannot be brought up to §1.3 by re-running the seeds: the associates come from the customer seed, which skips customers that already exist, and `OC-2026-000007` and `…000008`, `CMP-2026-000014` and `…000015`, the quotes, the adjustment and the voided entry, the branch price of AB-009, the associate's sale and the fixed assets in the opening entry, September's two payroll runs and their lots, the salary advance `PAG-2026-000017`, the 2027 budget draft, the Asociación Solidarista's story (§19d) and the §19c acts come only from a run of today's script on an empty database. Seed `db/seeds/190_demo_store_credit_sale.sql` takes `VTA-2026-000001` and the seeded session `CAJ-2026-000001`, so the story's own numbers start at 2. Reload as below.

Journal entries, invoices and orders are never deleted, so a second rehearsal needs a clean database. From the repository root, **with the owner's yes** (it deletes all local data):

```sh
docker compose down -v
docker compose --profile seed up -d && docker compose wait seed
# restart the API (it signs everyone out), then:
BBA_DEMO_PASSWORD=<from db/seeds/README.md> python3 -I scripts/demo-data.py
```

Since slice 18b the script posts the administrative expenses on the business line `08` "Corporativo", which `db/seeds/060_demo_dimensions.sql` adds; a database seeded before that needs the seed run again (it is idempotent) before the script. The script drives the real API as the demo users, so the approvals, numbering and postings are the system's own. It prints a summary at the end: copy new figures from it if the manual's numbers differ. It adds a second story if you run it twice; do not. It also rewrites the files in `docs/demo/out/` (new authorisations each time).

**Limits to say honestly if asked**
- Sales cannot be dated more than five days back, so the story's own receivables are *Corriente*; the one seeded sale of 10 November (seed 190) sits in *1–30 días*, and the older buckets show otherwise only on the payables.
- The certifier is a simulator: every sale certifies at once. A rejection or a pending certification cannot be shown.
- The months before the last days are summary entries, so the sales book only starts a few days ago.
- **What depends on the day of the load** (this manual describes a load after the 15th of December; the guard is in the script, so the other days are not reachable now, and backlog B-055 lists them): the open payroll fortnight is the 1–15 of the load's month on days 16 to 31 and the previous month's 16-to-end on days 1 to 15, and it holds the matching month's close (§5.4, §18, §19c.1); the five story credit sales and the two quotes are dated 1 to 4 days back, so on days 1 to 4 some fall in the previous month and §10.4's default month misses them; the months closed by a person run to two months back, not always to October; the Asociación's loans in stages 1 to 4 are planned 30 days after the load (§19d); seed 190's sale is fixed at 10 November 2026.
- *Centro de control* may say "Aún no se ha ejecutado" for the weekly balance check: it runs on Sundays at 03:47 (Guatemala time) when the API is up.

---

## 2. The tour

One company, one year, one flow: *money comes in, the accountant books it, purchasing buys, sales sells, finance controls, the bank is reconciled, and every step leaves a trail.*

The **short path** (≈ 45 min) is marked ★; the **full tour** is about 111 minutes.

| # | Min | Act | Who | § |
|---|---|---|---|---|
| 1 ★ | 3 | Sign in, the landing (Por atender or the splash), the shell, Inicio ejecutivo | `externo@`, then `admin@` | §3 |
| 2 | 3 | Chart, dimensions, numbering | `admin@` | §4 |
| 3 | 6 | Post an entry; guards; adjustment with a partner; void (also to a later date); close a month | `contador@`, `finanzas@` | §5 |
| 4 ★ | 4 | Suppliers and their approval | `compras@`, `revisor@`, `logistica@` | §6 |
| 5 ★ | 5 | Purchase orders by amount (R3), an order's modification | `revisor@`, `logistica@`, `admin@`, `contador@` | §7 |
| 6 ★ | 6 | Supplier invoice, an invoice that differs from its order, payables, payment | `contador@`, `logistica@`, `tesoreria@`, `finanzas@` | §8 |
| 7 | 4 | Customers and their approval | `ventas@`, `revisorventas@`, `comercial@` | §9 |
| 8 ★ | 5 | Sales with FEL, the void, the sales book, quotes | `ventas@`, `finanzas@` | §10 |
| 9 | 3 | Receipts and the receivables aging | `tesoreria@`, `finanzas@` | §11 |
| 9b | 6 | Money owed back to a customer: approve a refund, refund a voided sale, confirm a cheque | `tesoreria@`, `finanzas@` | §11b |
| 10 ★ | 5 | Counter, cash session, review of a close | `cajero@`, `tesoreria@` | §12 |
| 11 | 3 | Bank accounts and movements | `tesoreria@`, `finanzas@` | §13 |
| 12 ★ | 7 | Bank reconciliation and card settlement | `tesoreria@`, `finanzas@` | §14 |
| 13 | 4 | DTEs received from SAT | `contador@`, `logistica@` | §15 |
| 14 | 3 | Stock, low flags and a transfer | `compras@`, `logistica@` | §16 |
| 15 ★ | 6 | Prices per branch, the segment discount, the supervisor's co-signature | `finanzas@`, `ventas@`, `cajero@`, `supervisor@` | §16b |
| 16 | 5 | Fixed assets: classes, register, opening load, asset book | `contador@`, `logistica@` | §16c |
| 17 | 4 | Books, statements, purchases and sales books, result by dimension | `contador@` | §17 |
| 18 ★ | 4 | Dashboards: Inicio ejecutivo, Junta directiva, Centro de control | `admin@` | §18 |
| 19 | 3 | Users, profiles, audit log | `admin@`, `auditor@` | §19 |
| 20 | 4 | Company profile, the audit log's export, the approval plans | `admin@`, `auditor@` | §19b |
| 21 | 5 | Nóminas (V338): Control de personal, September's runs and lots, the open fortnight, the salary advance | `rrhh@`, `operaciones@`, `contador@`, `finanzas@`, `tesoreria@` | §19c.1, §19c.6 |
| 22 | 8 | The Asociación Solidarista: the company switch, a credit's approval and release, the disbursement, the accounting | `direccion@`, then the association's people | §19d |

**The acts are independent of each other;** inside a section follow the order of the steps. The only chains across sections: a supplier must be *Activo* (§6) before an order uses it (§7), an order must be *Aprobada* before it is invoiced (§8, §15), and `CMP-2026-000015` is compared again (§8.1b) only after `revisor@` approves `OC-2026-000008`'s modification (§7.3). Every figure you quote moves as you do the acts (§18 says which).

**The controls "the author cannot approve or void":** a person who holds both permissions and did the first step sees the next button disabled with a reason line beside it ("Usted lo registró: debe decidirlo otra persona", "Usted registró esta partida: debe anularla otra persona"); in an approval queue the document they recorded stays in the list, marked, with no action; a person who lacks the permission sees no button. A small ⓘ opens a short explanation of a field, a figure or a term (click, Enter or Space; Escape closes it). `admin@` holds every permission, so it is the one to use when you want to show the disabled button. The server refuses in both cases.

---

## 3. Sign-in, Inicio and the shell

**Say:** "BBA CORE is a multi-company ERP. People sign in with their email; the system knows which company they belong to, and what they may do depends on their profile, decided on the server, not only hidden in the screen. The first page is different for each person: it opens on what is waiting for *them*, and on a quiet splash when nothing is."

**Do**
1. Open `http://localhost:4200`. Page **"Ingresar"** ("Ingrese sus credenciales para acceder a BBA CORE."; the card has the light/dark switch and the link **¿Olvidó su contraseña?**): type **Correo electrónico** `externo@example.test` and **Contraseña** (see §1.2) → **Ingresar**.
2. The step **"Elija la empresa"** appears ("Su usuario pertenece a varias empresas. Elija con cuál quiere trabajar."): this person has users in two companies, one button each; **Volver** goes back to the password. Click **Empresa Demo, S.A.**
3. Nothing waits for an auditor, so the landing is the **splash**: the dark page with "Blue Business", the image, **BBA CORE** and "Plataforma de gestión empresarial", and no figure. Beside it, the navy side menu, top to bottom: the brand card (*ERP*, **BBA CORE**, **Empresa**: *Empresa Demo, S.A.*), **Cambiar empresa** (only because this person has two companies), the search box *Buscar módulo o reporte...*, the groups, and the foot with the user's name, the light/dark switch, the profile and **Cerrar sesión**. No group carries a badge. Click the group **Dashboards**: its entries open in a panel beside the menu. Open **Por atender**: the heading, "Lo que espera a que usted actúe, con el enlace a la lista donde se atiende." and **"Nada por atender."**
4. **Dashboards → Inicio ejecutivo** is the figures page: a full-screen board in the navy look, with no side menu. Its header says "BBA CORE · Empresa Demo, S.A." and has **Imprimir / PDF** and **Menú principal** (back to the splash); below it five tabs (*Inicio ejecutivo*, *Panel de control*, *Junta directiva*, *Gerencia*, *Rentabilidad por línea de negocio*) and the filters **Ejercicio** (2026) and **Período** (*Todo el ejercicio* or one month). It shows, as far as the profile reads them: **"Resultado del período"** (tag **Preliminar**; Ventas netas, Costo de ventas, Gastos de operación, **Resultado antes de ISR**, Margen bruto and Margen neto, the two margins with a level tag *Sano*, *Atención* or *Riesgo*; each ⓘ says what the figure is, and which "resultado" it is, operativo or antes de ISR), the link **Ver estado de resultados**, **"Rentabilidad por línea de negocio"**, the chart **"Ventas y resultado por mes"** (one column per month of 2026 and a line for the result; **Ver tabla** shows the numbers), **"Saldos"** (*Cuentas por cobrar* and *Cuentas por pagar*, each with the link to its aging) and **"Ver también"** (the other boards and **Centro de control**). The company, the user, the email and the profile ("Su sesión") are no longer here: they are on **Configuración → Mi cuenta**. Open the side menu from the splash: only reading entries, and no **Nueva partida** entry anywhere.
5. Click **Menú principal**. Foot of the side menu → **Cerrar sesión** → the dialog «¿Salir de BBA CORE?» ("Su sesión en Empresa Demo, S.A. se cerrará…") → **Salir**. Sign in as `admin@example.test`: it lands straight on **Por atender**, because things wait for it (§1.3). The page says "N asuntos por atender en total" and lists one line per kind of work with its count and a link to the list already filtered; under a line, "Más antiguo: dd/mm/yyyy" when it has a date and "N esperan a otra persona" when segregation of duties keeps some from this person; the warnings (*Productos bajo el mínimo*) show but are not in the total. The side menu carries the same total as a badge on the group **Dashboards** and on the entry **Por atender** (20 for `admin@` on this load, §1.3). Click a line, open a record from that list and its **Volver a …** returns to the list with its filters.

**Expect:** the side menu has a search box (*Buscar módulo o reporte...*) and, for a company without the association, sixteen groups, V270's (ADR-0028), in order: *Dashboards* (it holds **Por atender**, **Inicio ejecutivo** and the other boards), *Finanzas y Contabilidad, Presupuestos, Cuentas por pagar, Compras, Ventas y Facturación, Cuentas por cobrar, Tesorería y Bancos, Inventarios de mercadería, Fijación de precios, Activos Fijos, Nóminas, Integraciones, Reportería, Auditoría y Control, Configuración*. A person who holds association permissions also sees a seventeenth group, **Atención al asociado**, after *Nóminas* (§19d). The menu shows only the groups; a click on a group opens its entries in a panel beside the menu, over the page, and another click, **Escape**, the left arrow, **‹ Menú principal** or a click outside closes it; choosing an entry does too. The group that holds the current page carries a mark (a dot). The search finds an entry by its name, its group or the words people know it by, without accents: type `comprobacion` and **Balanza de comprobación** shows under *Reportería* (the statements live there since UX-10), `kardex` finds **Existencias**, `permisos` finds **Usuarios y perfiles**, and an entry renamed since V270 is still found by its old name; with no match it says "Ningún módulo o reporte coincide con la búsqueda." (**Escape** clears the box). *Nóminas*' first entry, **Proceso de nómina**, opens a second panel with the same title («Proceso de nómina»: *Altas, Bajas, Suspensiones del IGSS, Control de personal, Planillas*), with **Menú de nóminas** to go back. In *Presupuestos* the entries sit under two headings, *Preparación* and *Después de la aprobación*. The menu can show an entry for a screen not built yet greyed, with *Próximamente*, and it does not open; none shows that way now, because every entry of V270's menu has its screen (`COMING_SOON` in the web's `rail.ts` keeps the nineteen ids it was built for, each now declared by its area). A group where the person may open nothing is hidden. There is no top bar: the light/dark switch is also next to the name at the foot, and **Cambiar contraseña** and the version are on **Configuración → Mi cuenta**. Each module keeps one look, whatever its pages: the boards and the **Cuentas por cobrar** pages in navy, every other module in light.

**Show once:** sign in as `sinperfil@example.test`: the splash and a side menu with only **Por atender** and, under *Configuración*, **Mi cuenta**. On **Por atender** the notice "Todavía no tiene accesos asignados en esta empresa. Pida a un administrador que le asigne un perfil." and "Nada por atender." Typing a URL such as `/contabilidad/partidas` as that user gives **"Sin acceso"** ("Su perfil no incluye el permiso para abrir esta pantalla.", with the link **Ir a la portada**).

**Wrong password:** the message is the same for an unknown email, a wrong password and an inactive user ("El correo o la contraseña no son correctos."): the system never says which one failed. After five failures from this computer: "Demasiados intentos fallidos desde esta red. Intente de nuevo en N minutos."

**The filters "Ejercicio" and "Período"** on Inicio ejecutivo show the figures of an earlier month (not before 2026; only months that have started). Some tiles then say "Algunas cifras solo se muestran a la fecha de hoy."

---

## 4. Chart of accounts, dimensions, numbering (Organización and Contabilidad)

**Say:** "The chart is the official V41 nomenclature. Each posted line can also carry dimensions: branch, cost centre, business line, project. Some accounts require them."

**Do** (as `admin@`)
- **Side menu → Finanzas y Contabilidad → Plan de cuentas.** Family drawers (*Familias de cuentas*: Activo … Gastos), search "Buscar por código o nombre" (try `caja`). Each row shows its balance ("Saldo al …, deudor o acreedor"; an ⓘ explains it) and tags: *Propia* for an account the company added, *Auto* (with an ⓘ) for one an automatic operation posts to. Click an account such as `411010101` *Ventas de Abarrotes*: its card, under "Dimensiones y configuración de movimientos", requires **cost centre** and **business line** (**Exigir centro de costo**, **Exigir línea de negocio**; defaults 02 Ventas and 05 Abarrotes).
- Button **Cuentas del sistema** (also **Side menu → Configuración → Cuentas del sistema**) → the roles other modules post to, grouped (*Ventas y cobros*, *Caja y bancos*, *Compras y pagos*, *Inventario*, …; search "Buscar un uso o una cuenta"): Caja, Banco, IVA crédito fiscal, Inventario, Proveedores, Clientes, Ventas, Costo de ventas, Clientes tarjetas de crédito, Comisiones por tarjetas, Diferencias de caja, … This is how a sale, a bank movement or an invoice knows its accounts. "ISR retenido por pagar" is `211020204` *Retenciones por pagar* since slice 14a (provisional until the accountant answers). A **Por confirmar** chip with an ⓘ marks a mapping nobody has saved yet (it comes from the initial load): the accountant confirms it with **Cambiar**, and until then posting keeps working.
- **Side menu → Finanzas y Contabilidad → Dimensiones y centros de costo.** Tabs *Estructura* (a read-only summary: it says to use the other tabs to add or change), *Regiones y sucursales*, *Centros de costo*, *Líneas de negocio*, *Proyectos*. Create one live: tab **Proyectos** → **Nuevo proyecto** → Código `001`, Descripción `Remodelación sucursal Zona 12` → **Crear**. (Projects start empty: "Todavía no hay proyectos".)
- **Side menu → Configuración → Series de numeración.** Read-only: the last number issued per type this year, with no gaps, in groups by module (*Partidas contables*, *Compras, proveedores y anticipos*, *Ventas, clientes y cajas*, *Inventario y precios*, *Activos fijos*, *Nómina y personal*, *Asociación*), each type with its code and its Spanish name (`DI` Partida de diario, `AJ`, `AP`, `RV`, `IN`, `EG`, `TB`, `CO`, `CMP`, `PAG`, `OC`, `PRV`, `CLI`, `VTA`, `VE`, `REC`, `CAJ`, `TRA`, …) and the columns **Último número** and **Emitidos**; search "Buscar por código, nombre o número"; the arrows change the year. An employee's advance takes `AEM`, a supplier's or an import's `ANT`.

**Expect:** a toast such as "Proyecto 001 creado"; a code never changes once created; a value that is already used can be inactivated but not deleted.

---

## 5. Accounting: journal entries and periods

**Say:** "A posted entry is never edited or deleted. A mistake is corrected by voiding it, which creates a reversal entry; both stay visible. A closed month refuses new entries. The history of the year is here too: one summary entry per month, as a migration of the earlier books would load them."

### 5.1 Post an entry (accountant)

**Do** (sign in as `contador@`): **Side menu → Finanzas y Contabilidad → Nueva partida** (the page reads «Partida de diario manual»).

| Field | Type |
|---|---|
| Fecha | today (DD/MM/AAAA; today is the default) |
| Concepto | `Venta de contado de abarrotes` |
| Referencia | `FAC-0001` |
| Line 1: Cuenta / Debe | `111010101` Caja Tienda / `1250.00` |
| Line 2: Cuenta / Haber | `411010101` Ventas de Abarrotes / `1250.00` |

Money is typed in quetzales. Picking the sales account fills **Centro de costo** `02` and **Línea de negocio** `05` automatically (the account requires them). The footer shows the totals and "La partida cuadra." → **Contabilizar**.

**Expect:** a toast "Se contabilizó la partida DI-2026-0000NN." and a banner "DI-2026-0000NN contabilizada." with **Ver la partida**, **Imprimir** and **Nueva partida**. The number is assigned by the system (the next free one).

### 5.2 Show the guards (same screen)
- Make it unbalanced (Haber `1200.00`): the status line reads "Diferencia de …" and **Contabilizar** stays disabled, with a reason line beside it: "Para contabilizar falta: que el debe y el haber cuadren." (it names whatever else is missing the same way).
- Date `15/12/2027` → after posting: "No se ha abierto el ejercicio de esa fecha." (2027 is not opened.)
- A line on `211010101` Proveedores Locales (flagged *Proveedor* on its account card, slice 12e): **Contabilizar** waits for **Socio de la partida** ("Una cuenta de la partida exige un socio: elíjalo."); pick `Distribuidora La Económica, S.A.`. The partner is copied to every line («Solo es obligatorio si una cuenta de la partida exige un socio. Se copia a cada línea.»); the reason line says "…el socio que exige una cuenta" until it is chosen.

**The entry's class (slice 12e).** The **Clase** select («Diario, ajuste o apertura.») offers *Diario* (`DI`, the default), *Ajuste* (`AJ`) and *Apertura* (`AP`); each class numbers on its own series, and a reversal always takes `RV`. **Show the loaded one:** in **Partidas** open `AJ-2026-000001` (dated the 27th of last month): class *Ajuste*, *Flete de noviembre pendiente de factura de La Económica*, Q350.00 to `612010121` *Servicios basicos* against `211010102` *Proveedores de servicios*, with **Socio** *Distribuidora La Económica, S.A.* (that account requires a supplier as partner).

A manual entry naming a supplier does not appear in that supplier's **Estado de cuenta** (§8.3), which lists the supplier's documents only (invoices, payments, advance applications, credit notes, regularisations and their voids).

**Say:** "An adjustment is a manual entry like any other, but it is numbered apart, so the accountant's adjustments are easy to find; and an account that is a supplier's or a customer's balance will not take an entry that does not say whose."

### 5.3 Void it (finance manager)
Sign in as `finanzas@`. **Side menu → Finanzas y Contabilidad → Partidas** → click the entry you just posted → **Anular partida** → Motivo `Error en el importe de la venta` → **Anular partida**.

The dialog also asks **Fecha de la reversión** («Por omisión, la fecha de la partida. Puede ser posterior, en un período abierto.»).

**Expect:** the original is **Anulada**, a reversal `RV-2026-…` ("Reversión") appears with links **Ver la reversión** / **Ver la partida original**. The accountant has no void button: one person posts, another corrects (for the administrator who posted it the button is there but disabled, with the line "Usted registró esta partida: debe anularla otra persona.").

**A void dated later (slice 12e, ADR-0021). Show the loaded one:** `DI-2026-000045`, *Pago de energía eléctrica (registrado dos veces)*, Q480.00 out of Banco Industrial, dated the 26th of last month, is **Anulada**; `finanzas@` voided it in the load with **Fecha de la reversión** today, so its reversal `RV-2026-…` sits in December, not in November. Say: "When last month's books have already been read, the correction goes into the current month and last month is left as it was reported." The reversal's date must be in an open month, not before the entry. A manual entry matched in a closed bank reconciliation can be voided this way when its reversal falls after that month (the closed month stays as reconciled); with the reversal inside that month the void is refused, as any void of a reconciled entry (BR-TRE-013).

**In the bank reconciliation** such a pair (an entry on a bank account and its own reversal dated later) shows as two book items, each on its own date; they are matched together with no bank line (as a document chain, free for `tesoreria@`, BR-TRE-011). `DI-2026-000045` is on Banco Industrial, whose statements the demo does not load, so this is said, not shown (§14 works on BAC).

Open the monthly entries too (Partidas, filter by date, say 28 of a month): `Resumen de ventas de …`, `Costo de ventas de …` carry a branch, cost centre and business line on each line; that is where the region charts of §18 come from.

### 5.4 Close and reopen a month (finance manager)
Since slice 13a (2026-12-08, ADR-0023) a person closes a month only when every module's checks of it pass, a closed month is reopened by a request that another person approves, and a month the calendar has not reached is *Por abrir* until it starts.

1. **Side menu → Finanzas y Contabilidad → Períodos contables** (2026). **Enero** to **Octubre** are *Cerrado*, each with "Cerrado por <name>" under its state: since slice 13b the demo data closes the months before the previous one the way a company does, by the finance manager with every check passing (each month's depreciation generated by the accountant, BI's statement of the month reconciled and closed by treasury first, and, for September, its two payroll runs approved and their lots paid, with no close step, §19c.1). On **Noviembre** → **Verificaciones**: each check with *Correcto* or *Pendiente* and, for a failing one you may read, **Ver la lista**. November is held at least by **"Activos fijos sin la depreciación del mes"** (§16c; **Ver la lista** opens **Depreciación**) and by BI's November reconciliation, which nobody has typed in (a load on days 1 to 15 of a month leaves the previous month's fortnight open, and that month is then held besides by **"Períodos de nómina sin planilla cerrada"**: a pay period must be validated and have an approved run, §19c.1). Under the state the row says "N verificaciones pendientes" and **Cerrar** is disabled, with the reason line "N verificaciones pendientes: resuélvalas para poder cerrar el mes." and an ⓘ that explains pending checks against warnings; the month stays *Abierto*. (Were a check to fail between the list and the confirmation, the server still refuses with "No se puede cerrar el período: …".) Say: "the month closes when its work is done, and the screen says which work and where."
2. To show a close and a reopening end to end, use a past year with no documents (as the e2e specs do): the year arrows to **2020** → **Abrir ejercicio 2020** (once; a year stays opened). On **Diciembre** → **Cerrar** (the dialog «¿Cerrar el período diciembre 2020?» lists the checks): every check *Correcto* → **Cerrar período** to confirm. The row shows *Cerrado*, "Cerrado por <name>".
3. As `contador@`, **Nueva partida** with Fecha `15/12/2020`, any balanced entry → "El período contable está cerrado."
4. As `finanzas@`, **Reabrir** on Diciembre 2020 (the dialog «¿Solicitar la reapertura del período …?», confirm **Solicitar reapertura**) with Motivo `Ajuste autorizado por gerencia`. The month stays *Cerrado* with "Reapertura solicitada", the reason and "Solicitada por <name>"; `finanzas@` sees no **Aprobar** on their own request.
5. As `admin@` (another holder of `period.reopen`; at sign-in the rail's **Por atender** counts «Reaperturas de período por aprobar»), **Aprobar** (confirm **Aprobar reapertura**) → *Abierto*, "Reabierto hasta el …": open until the end of the seventh day counting today. **Rechazar** (confirm **Rechazar la reapertura**), with a reason, leaves it *Cerrado* instead.

**Expect:** the close, the request and the decision are in the audit log (§19). A year that is not opened (the year arrows to 2027) offers **Abrir ejercicio 2027**, whose twelve months are *Por abrir*; each opens on its own on its first day. **December 2026 is held besides** by a cash close waiting for review (`CAJ-2026-000003`, §12.2), two supplier invoices that wait on their order (`CMP-2026-000014` *Por autorizar* and `CMP-2026-000015` *Diferencia rechazada*, §8.1b) and the 1–15 December payroll fortnight (`PRL_PERIODS_UNPAID`, the live act of §19c.1); **Centro de control** says so (§18). Do not try to close November or December 2026. Since slice 13b the periods' nightly pass closes by force a month two back that is still open, and warns the closers by email before; it is off on a local stack and on in the AWS demo, where January to October are already closed by a person, so it has nothing to close until January 2027 reaches November.

---

## 6. Suppliers and their approval

**Say:** "A supplier cannot be used in a purchase until two other people have checked it: one validates, another approves. The person who requested it can do neither. This is segregation of duties and it is enforced by the server."

**Where:** **Side menu → Cuentas por pagar → Proveedores** and **→ Aprobación de proveedores**.

### 6.1 Request a supplier (buyer)
As `compras@`: **Proveedores → Nuevo proveedor**. The dialog has four sections.

| Section | Field | Type |
|---|---|---|
| General | Origen | *Proveedor local* (default; fixed once saved. *Proveedor del exterior* asks a country and a foreign tax id instead of the NIT and pre-fills dollars, ISR *No residente* and IVA *No aplica*; its invoices wait for the imports module) |
| General | Razón social* | `Comercial Los Pinos, S.A.` |
| General | Nombre comercial | `Los Pinos` |
| General | NIT* | `7654321K` (digits and K; stored without hyphens; unique per company) |
| General | Productos o servicios que suministra | `Abarrotes` |
| Fiscal | Régimen de ISR / IVA | *Sobre utilidades*, *General 12 %* (both start *Por verificar* and must be chosen; since slice T-SUP there is no default; an ⓘ beside **Fiscal** says that the two regimes decide the ISR withholding and the IVA treatment, and that «Por verificar» cannot be approved) |
| Fiscal | Verificaciones | switch **on** all four: *Perfil fiscal verificado (RTU)*, *Documentación legal revisada*, *Debida diligencia completada*, *Conflicto de interés revisado* (an ⓘ says that a person leaves each mark after checking it, and that without them the request can be neither validated nor approved) |
| Contabilidad | Tipo de compra habitual | *Inventario* (default; then no debit account is needed) |
| Crédito y pagos | Límite de crédito | `25000.00` (quetzales; `0` means no limit) |
| Crédito y pagos | Días de crédito | `30` (the default is 0) |
| Crédito y pagos | Método de pago | **Cheque** (the default; a transfer would also need verified bank data) |

→ **Enviar a revisión**. Toast "Se envió el proveedor a revisión." The supplier gets code `PRV-2026-00000N` and the state **Pendiente de revisión**.

The supplier's page has three tabs (slice T-SUP): **Datos** (the above), **Documentos** («Expediente documental»: **Agregar documento** with a name and a PDF or an image of up to 10 MB; **Abrir** downloads a PDF; **Retirar**, with a reason, only for who also may block suppliers, such as `admin@`) and, for a local supplier and who reads received DTEs (`contador@`, `tesoreria@`, `auditor@`, `admin@`), **DTE SAT recibidos**: the DTEs SAT received from its NIT in every imported batch over the last year, with their state and the invoice each was recorded as.

### 6.2 Validate and approve
- As `revisor@` (who lands on **Por atender** at sign-in, with «Proveedores por revisar» and the rail's badge): **Aprobación de proveedores → Por revisar** (the tabs carry their counts, "Por revisar (n)") → open the supplier → **Validar** → confirm. State **Pendiente de aprobación**.
- As `logistica@`: **Por aprobar** → open → **Aprobar** → confirm. State **Activo**: "Ya puede usarse en compras."
- The queue also lists what you cannot decide, marked and with no action: the rows of your own requests read "Usted lo registró: debe decidirlo otra persona" (and "Usted lo modificó…", "Usted lo revisó…"); each row shows who submitted it and "Esperando desde".

**Shortcut with seeded data:** `PRV-2026-000003` (*Servicios de Limpieza Brillante*) is waiting for `revisor@`, and `PRV-2026-000004` (*Transportes Rápidos del Sur*) for `logistica@`.

**Show the control:** request a supplier as `admin@` (as in 6.1), then open it as `admin@`: **Validar** is disabled, and a reason line under the buttons says "Usted envió esta solicitud: otra persona debe revisarla." (`compras@`, who has no review permission, has no **Validar** at all.)

**Watch-outs**
- `revisor@` must not edit the supplier before validating: anyone who edited it during the round cannot validate it.
- A missing verification shows a banner "Falta para validar o aprobar" listing what is missing, and **Validar** and **Aprobar** are disabled with the line "Complete lo que falta (abajo) antes de validar o aprobar."
- *Rechazar* asks for a reason; the buyer then sees **Corregir y reenviar**.
- Blocking (as `logistica@`: **Inactivar o bloquear**, needs a reason) is refused if the supplier has payables ("…saldo de Q … en cuentas por pagar"), and while it has open purchase orders or invoices waiting on authorisation ("El proveedor tiene … orden de compra abierta…"). The seeded `PRV-2026-000005` is already *Bloqueado*.
- The supplier page ends with **Historial de aprobación** and, for finance users, the payable balance and credit use.

---

## 7. Purchase orders by amount

**Say:** "Who approves an order depends on its amount. Up to Q5,000 the purchasing reviewer approves it alone. Up to Q25,000 the logistics manager approves it, also in one step. Above Q25,000 it takes two people: the reviewer reviews it and then the administrator authorises it. Never the person who submitted it. The steps are fixed by the database from the total, so nobody can shortcut them."

| Level | Total (IVA included) | What the form says | Chain |
|---|---|---|---|
| 1 | up to Q5,000.00 | "Nivel 1: la revisión de compras la aprueba." | buyer submits → `revisor@` **Revisar** = **Aprobada** (one step; `logistica@` may also approve it) |
| 2 | Q5,000.01 to Q25,000.00 | "Nivel 2: la autorización del gerente de logística la aprueba." | buyer submits → `logistica@` **Autorizar** = **Aprobada** (one step, no review) |
| 3 | above Q25,000.00 | "Nivel 3: revisión de compras y autorización de Dirección." | buyer submits → `revisor@` **Revisar** → `admin@` **Autorizar** = **Aprobada** |

This is R3 (BR-PUR-001, slice 12c, 2026-12-07). Before it, level 2 took a review and an authorisation.

**Where:** **Side menu → Compras → Órdenes de compra**.

### 7.1 Prepare and submit (buyer)
As `compras@`: **Nueva orden**.

| Field | Type |
|---|---|
| Proveedor* | `Distribuidora La Económica, S.A.` (only *Activo* suppliers are listed) |
| Fecha de la orden* | today (default); the required date must not be earlier |
| Fecha requerida* | a date two weeks from today |
| Sucursal* | `0101 ASTRA Zona 12` |
| Referencia de cotización | `COT-2026-0142` (mandatory to submit an order over Q5,000.00) |
| Observaciones | `Reposición de agua` |
| Line: Tipo | *Inventario* → **Artículo** `AB-001 Agua pura 600 ml` |
| Line: Cantidad | `1000` |
| Line: Precio por presentación (IVA incluido) | `2.40` (AB-001 is bought by the unit; an item bought by the box or the dozen is priced per box or dozen, §16.3) |

The footer shows **Total (IVA incluido)** `Q2,400.00` and "Nivel 1: la revisión de compras la aprueba." **Guardar borrador** saves it as **Borrador** with number `OC-2026-00000N` (toast "Se guardó el borrador OC-2026-00000N."); **Enviar a revisión** (confirm) moves it to **Pendiente de revisión** («Una vez enviada, la orden ya no se puede cambiar.»). **Guardar y enviar a revisión** does both at once. The **Nivel** column of the list has an ⓘ that explains the three levels.

### 7.2 Review and authorise
The list's **Mi bandeja** chips (an ⓘ explains them) **Por revisar** and **Por autorizar** show the orders waiting for each person's step (the step awaited, not the status: a level-2 order waits in **Por autorizar** while its status still reads *Pendiente de revisión*); the chips below, «Todas las órdenes por estado», count every order. A third chip, **Modificaciones por aprobar**, holds the orders with a modification waiting (§7.3). Orders you submitted yourself stay in the list marked "Usted lo registró: debe decidirlo otra persona", with no action; the same orders on their own page show the reason line ("Usted envió esta orden.", "Usted revisó esta orden.").
- `revisor@`: chip **Por revisar** → open the order → **Revisar** → confirm. Level 1: **Aprobada** (the confirmation says "Con su revisión la orden queda aprobada."). Level 3: **Pendiente de autorización** ("…pasará a autorización."). A level-2 order is not in this tray and shows no **Revisar**.
- `logistica@`: chip **Por autorizar** → open a level-2 order (*Pendiente de revisión*, "Espera la autorización del gerente de logística") → **Autorizar** → confirm → **Aprobada**. No review happened, and none is needed.
- Level 3 (`OC-2026-000003`, Q28,800.00, already reviewed): as `logistica@` **Autorizar** is disabled with "Requiere autorización de Dirección." Sign in as `admin@` → **Autorizar** → **Aprobada**.

**Seeded orders to use live**
- `OC-2026-000004` (Q900.00, *Pendiente de revisión*): `revisor@` → **Revisar** → *Aprobada*.
- `OC-2026-000005` (*Borrador*): `compras@` opens it → **Editar** → **Guardar y enviar a revisión**.
- `OC-2026-000003`: `admin@` → **Autorizar**.
- `OC-2026-000002` (*Aprobada*): invoice it in §8. `OC-2026-000006` (*Aprobada*) is for §15. `OC-2026-000007` is for §8.1b and `OC-2026-000008` for §7.3.
- To show level 2 live, prepare an order of, say, `2000` × `AB-001` at `4.00` (Q8,000.00, a **Referencia de cotización** is required) and submit it: it goes straight to `logistica@`'s **Por autorizar**.

**Rejecting:** **Rechazar** needs a reason and ends the order (*Rechazada*); a new order must be prepared. An *Aprobada* order with nothing invoiced can be cancelled (**Cancelar orden**, with a reason) by `revisor@`, `logistica@` or `admin@`; it is refused while a supplier invoice waits on the order ("No se puede cancelar la orden: la factura … espera la autorización de sus diferencias. Autorícela o descártela primero.", e.g. `OC-2026-000007`) or while a modification of it is pending (`OC-2026-000008`).

**Watch-outs:** an order posts nothing to the ledger and moves no stock; it only authorises the purchase. A supplier that is not *Activo* is refused. **Do not invoice `OC-2026-000003` live:** its Q28,800.00 exceeds the Q25,000.00 credit limit of the seeded suppliers (error `La factura excede el límite de crédito del proveedor`, with the limit, the balance and the invoice amount). Every story order is La Económica's: after §8.1 (OC 2), §8.1b (CMP 14 and 15) and §15 (OC 6 and the Q896.00 DTE) its balance is about Q22,100 of the Q25,000.00 limit, so a live level-2 order of §7.2 invoiced on top would be refused.

### 7.3 An approved order's modification (slice 12c)
**Say:** "When the supplier bills a price the order did not have and the logistics manager rejects the difference, the order is not edited behind anyone's back: purchasing proposes a modification, and the modification goes through the same approval as an order of its new total." (Since the UX audit, UX-18, the screens call an order's change a **modificación**; «Revisión» is only the first approval step.)

The load leaves one waiting: `OC-2026-000008` (100 × AB-004 at Q6.00, Q600.00). Its invoice `CMP-2026-000015` billed Q6.40; `logistica@` rejected the difference, and `compras@` proposed **modification 1** to Q6.40 (Q640.00, level 1), *Pendiente de revisión*.
1. As `revisor@`: **Compras → Órdenes de compra** → chip **Modificaciones por aprobar** → open `OC-2026-000008`. A banner at the top says "Hay una modificación pendiente de esta orden (la 1)…" with **Ver la modificación**, and the card **Modificaciones** says "La modificación 1 está pendiente: mientras tanto no se registra, autoriza ni compara ninguna factura de la orden." → **Modificación 1** (who proposed it, the rejected invoice, the reason; «Líneas de la modificación 1» with *Precio antes* Q6.00 and *Precio después* Q6.40) → **Revisar** → confirm. Toast "Se revisó la modificación 1: Aprobada." (one step: level 1). The order's line now reads Q6.40.
2. As `contador@`: open `CMP-2026-000015` (§8.1b) → **Comparar con la orden** → confirm. It now matches and posts ("Se contabilizó la factura CMP-2026-000015 con la partida CO-…").

**The control:** whoever proposed a modification never reviews, authorises or rejects it (for a proposer who holds those permissions, such as `admin@`, the buttons are disabled with "Usted propuso esta modificación."); `compras@` has no **Revisar** at all. **Retirar** (only the proposer) leaves the order as it was. A modification of level 2 is `logistica@`'s **Autorizar**, of level 3 `revisor@` then `admin@`.

---

## 8. Supplier invoices, payables and payments

**Say:** "When the supplier's invoice (FEL/DTE) arrives, the accountant records it, optionally against an approved order. It posts to the books at once: stock comes in at cost, IVA credit is separated, and the debt to the supplier is created with its due date. Paying it takes two people: treasury prepares the payment, a finance manager approves it, and only then does it post."

**Where:** **Side menu → Compras → Facturas de proveedor**, **Cuentas por pagar → Saldos por pagar** and **Cuentas por pagar → Pagos a proveedores**.

### 8.1 Record an invoice against an order (accountant)
As `contador@`: **Facturas de proveedor → Registrar factura**, or the **Registrar factura** button on the approved order's page.

| Field | Type |
|---|---|
| Proveedor* | `Distribuidora La Económica, S.A.` |
| Facturar una OC | `OC-2026-000002` (lines fill with the pending quantities; you may lower them) |
| Fecha de la factura* | today |
| Tipo de DTE* | *Factura* (the other options are *Factura cambiaria* and *Factura pequeño contribuyente*, which never gives IVA credit) |
| Serie del DTE* | `E5F6` |
| Número del DTE* | `7001` |
| Número de autorización | any new UUID, for example `7c9e6679-7425-40de-944b-e07fc1f90ae7` (optional; the same authorisation cannot be recorded twice) |
| Sucursal* | `0101` |
| Crédito fiscal IVA | on (the supplier is under the general IVA regime) |

Footer: Base `Q10,714.29`, IVA `Q1,285.71`, Total `Q12,000.00`, and **Vista previa de la partida** (Debe Inventario and IVA crédito, Haber Proveedores). → **Contabilizar** → confirm.

**Expect:** "Se contabilizó la factura CMP-2026-0000NN con la partida CO-2026-0000NN." The order becomes **Facturada**; the stock of AB-003 at 0101 rises; the supplier's balance rises; the due date is invoice date + 30 days.

### 8.1b An invoice that differs from its order (slice 12c)
**Say:** "When an invoice does not match its order, it is not posted and it is not lost: it waits, and the logistics manager decides on the difference. Nothing reaches the books or the payables until then."

The load leaves two such invoices, both dated today:
- `CMP-2026-000014` on `OC-2026-000007` (Q1,200.00, 200 × AB-004 at Q6.00), billed at Q6.30 (Q1,260.00): chip **Por autorizar**, «La factura no coincide con su orden de compra: no se contabiliza hasta que se autoricen sus diferencias.» It posts nothing yet, and the order's page shows its 200 units under **Retenido**.
- `CMP-2026-000015` on `OC-2026-000008`, billed at Q6.40: chip **Diferencia rechazada** (`logistica@` rejected it in the load); it waits for the order's modification (§7.3).

**Do**
1. As `logistica@`: **Compras → Facturas de proveedor** → chip **Por autorizar** → `CMP-2026-000014`. **Diferencias con la orden** shows the price row (*Precio en la orden* Q6.00, *Precio facturado* Q6.30).
2. **Autorizar** → confirm («La factura se contabiliza hoy con sus diferencias con la orden OC-2026-000007, y su inventario ingresa.») → toast "Se autorizó y contabilizó la factura CMP-2026-000014 con la partida CO-…". The payables of La Económica rise by Q1,260.00.
3. Or, instead, **Rechazar diferencia** with a **Motivo del rechazo** → *Diferencia rechazada* ("Se rechazó la diferencia. Compras debe revisar la orden."); then `compras@` opens the order → **Modificaciones** → **Proponer modificación** (the rejected invoice, line 1's price `6.30`, a **Motivo**) → "Se propuso la modificación 1; espera su aprobación.", and it goes on as §7.3 shows for `OC-2026-000008`.
4. `CMP-2026-000015`: once `revisor@` approves modification 1 (§7.3), `contador@` opens it → **Comparar con la orden** → it matches and posts. (If it still differed, it would wait again for the authorisation of its differences.)

**Show the controls:** the recorder never authorises or rejects their own waiting invoice (for `admin@` as recorder: "Usted registró esta factura: debe autorizarla o rechazarla otra persona."; `contador@` has no **Autorizar** at all). While a modification of the order is pending, nothing of the invoice is authorised or compared ("Espere a que se apruebe, rechace o retire la modificación de la orden."; the invoice also says «La orden … tiene la modificación … pendiente»). **Descartar** (with a **Motivo del descarte**) drops a waiting invoice: nothing posts, it keeps its number as *Descartada* and its DTE can be recorded again.

**Watch-outs:** a waiting invoice, or one with its difference rejected, holds its month's close (§5.4); the payables aging and the supplier's statement leave it out until it posts (§8.3).

### 8.2 Show the guards
- Record an existing invoice again (same supplier, same **Serie** and **Número** as one in the list, e.g. `DM` and `1001`): "Esta factura ya fue registrada para el proveedor" with a link **Ver la factura registrada**.
- The person who recorded an invoice cannot void it. `contador@` records but has no void permission, so it has no **Anular factura** button. Record an invoice as `admin@` and open it as `admin@`: the button is disabled with "Usted registró esta factura: debe anularla otra persona." As `finanzas@`: **Anular factura** (reason) reverses the entry, takes the stock out and gives the order's quantities back; the invoice stays visible as **Anulada**.
- A direct invoice (no order) for an expense: leave **Facturar una OC** empty, line Tipo *Gasto o servicio*, Descripción `Papelería y útiles`, **Cuenta** `612010109`, Cantidad `1`, Precio `1500.00`.

### 8.3 Payables
**Cuentas por pagar → Saldos por pagar** (as `contador@`, `finanzas@`, `tesoreria@` or `auditor@`; the page title is «Saldos por pagar», «Saldos por proveedor y antigüedad al …», with a **Fecha de corte**): total payable and the **Antigüedad** chart (one column per bucket: *Corriente*, *1–30 días*, *31–60 días*, *61–90 días*, *91–120 días*, *Más de 120 días*; **Ver tabla** for the numbers), then the table per supplier. Because the three old invoices are unpaid, the older buckets have bars. Click a supplier to see its invoices. The row action is **Pagar**; **Estado de cuenta** (slice 15a, for who reads both invoices and payments, such as `finanzas@`) opens the supplier's statement («Estado de cuenta del proveedor»): **Desde** and **Hasta** (1 January to today by default), opening balance, the supplier's movements (invoices, payments, advance applications, credit notes, regularisations and their voids) with a running balance, the open invoices with their DTE, **Imprimir** and **Descargar CSV**. On *Distribuidora La Económica* from 1 January it adds up to the aging's Q5,102.41.

**How an invoice counts (BR-PAY-007, the user's decision of 2026-12-07):** in the aging and in the statement a posted invoice counts from its **invoice date** (the date of its entry), even when it was authorised days later; an invoice that waits for its differences (`CMP-2026-000014`) or was discarded never counts. Authorise `CMP-2026-000014` (§8.1b) and La Económica's statement shows it as a charge dated today.

### 8.4 Pay a supplier (two people)
1. As `tesoreria@`: **Cuentas por pagar → Saldos por pagar** → on *Distribuidora La Económica* **Pagar**, or **Pagos a proveedores → Registrar pago** and choose the supplier. In the table «Facturas pendientes del proveedor» click **Pagar saldo** on `CMP-2026-000012` (Q1,200.00).
2. Fields: **Cuenta bancaria** `BI Monetaria principal`; **Forma de pago** *Transferencia* (La Económica has verified bank details; *Papelería El Estudiante* does not, so only **Cheque** is offered for it); **Referencia** `TRF-4411`; **Fecha del pago** today. Footer «Total del pago · facturas: 1» → **Enviar a aprobación**. Toast "Se envió a aprobación el pago PAG-2026-0000NN."
3. Show the control: as `admin@` prepare any other payment the same way and open it: **Aprobar** is disabled, with the reason line "Usted preparó este pago." under the buttons (in the list the same payment is marked "Usted lo registró: debe decidirlo otra persona"; `tesoreria@` has no **Aprobar** at all.) (The server bars the preparer from approving *and* rejecting.) Leave it waiting for the finance manager, or let `finanzas@` reject it.
4. As `finanzas@` (whose **Por atender** lists «Pagos por aprobar»): **Pagos a proveedores** (filter *Por aprobar*) → open `PAG-2026-000009` (or the new payment) → **Aprobar** → confirm "Al aprobarlo, el pago se contabiliza ahora y baja el saldo de sus facturas." Toast "Se aprobó y contabilizó el pago … con la partida EG-…."

**Expect:** the invoice shows **Pagada** when its balance reaches zero and its page has a «Pagos» section. A paid invoice cannot be voided: its page offers no **Anular factura** and says "La factura tiene pagos aplicados o pendientes de aprobación: no se puede anular mientras tanto." (the server's own refusal reads "La factura tiene pagos aplicados: no se puede anular. Anule primero sus pagos."). As `finanzas@`, **Anular pago** (reason) reverses a posted payment; whoever prepared it cannot void it ("Usted preparó este pago: debe anularlo otra persona."), the approver can.

**Guards to show:** paying more than what is available ("Supera lo disponible: saldo Q …, en pagos pendientes Q …"); a cheque number already used on the bank account ("Ese número de cheque ya se usó en la cuenta bancaria (PAG-…)."); a transfer to a supplier whose bank data is not verified.

**Not built:** IVA withholding, receiving goods. The ISR withheld at payment is built (§8.5), and so are a supplier's credit notes (**Cuentas por pagar → Notas de crédito**, also reached from an invoice's page with **Registrar nota de crédito**).

### 8.5 ISR withheld at payment and its payment to SAT (slice 14a)
The sixth demo supplier, *Rivera y Asociados, Contadores* (ISR regime *Opcional simplificado*, withheld when it is paid; fiscal profile verified), carries the story. The script records, as the accountant, three of its invoices in the previous month (Q11,200.00, Q5,600.00 and Q2,240.00, expense *Honorarios de asesoría contable*) and the treasurer pays each whole, the finance manager approving: each payment withholds 5 % of the invoice's base without IVA (Q500.00 and Q250.00), except the third, whose base (Q2,000.00) is below Q2,500.00: nothing is withheld (BR-TAX-009), a point worth showing. The two withholdings of the previous month are then paid to SAT in one payment (`PSA-2026-000001`, Q750.00, BancaSAT, approved by the finance manager), and the accountant records SAT's certificate on both. Two more payments of today wait on **Retenciones ISR**: Q150.00 and a second with its ISR **adjusted** from Q350.00 down to Q300.00, reason "Constancia de exención parcial entregada por el proveedor" (Q450.00 pending; the load of 2026-12-26 holds them as written here).
1. As `contador@`: **Cuentas por pagar → Retenciones ISR**. KPI tiles "Pendiente por enterar" (today's month, two withholdings) and "Vencidas" (none); the card of pending months with the due date (the tenth business day of the next month); the table with each withholding's invoice, payment, amount, due date, certificate and state (*Pendiente por enterar*, *Pagada a SAT*). The adjusted one carries the tag **Ajustada** (an ⓘ explains why the amount differs from the suggested one) and its reason. The page's **Pagos a SAT** button leads to the list of payments to SAT (§8.5 step 3). **Registrar constancia** on a row asks the certificate number and its date; clearing both removes it. The accountant has no **Pagar a SAT** (it needs `payment.prepare`).
2. As `tesoreria@`: the same page; **Pagar a SAT** on today's month opens **Nuevo pago a SAT** with **Qué se paga** on *Retenciones ISR* (the other options are *Otros impuestos* and *DUCA de importación*), the month's withholdings, their total and the bank account (`BI Monetaria principal`), method *BancaSAT*, a reference (optional until the payment completes) and the date. **Enviar a aprobación**: toast "El pago a SAT se envió a aprobación." The total is the one the page showed: if another person changes the month meanwhile, the server refuses ("Las retenciones pendientes del mes cambiaron…") and the form reloads.
3. As `finanzas@`: **Cuentas por pagar → Pagos a SAT** (first option *Por aprobar*) → open the payment → **Aprobar**: one entry EG debits *Retenciones por pagar* (`211020204`, the role *ISR retenido por pagar*) and credits the bank account; the withholdings become *Pagada a SAT*. **Rechazar** (with a reason) frees them; **Anular** reverses the entry and frees them. The preparer is barred from approving and from rejecting ("Usted preparó este pago").
4. The payment form of a supplier invoice with ISR: the amount is locked ("Pagar saldo" only: such an invoice is paid whole), the line shows **ISR sugerido** and **ISR a retener** (editable; a different amount asks its **Motivo**), and the totals **Aplicado**, **ISR retenido** and **Neto al banco**. The payment's page repeats them per line.
5. Law and date: the due date follows the 15 August holiday as **provisional** (the accountant's confirmation is open). The cash-flow map sends `211020204` to the rubro *Impuestos* in the demo.

**Guards to show:** a part payment of an invoice with ISR ("La factura … lleva retención de ISR (Q …): debe pagarse completa … en un solo pago"); a supplier whose fiscal profile is unverified is refused ("El perfil fiscal del proveedor … no está verificado: no se le puede pagar una factura con retención de ISR"); a BancaSAT reference already used by another payment ("La referencia de BancaSAT ya la tiene otro pago a SAT (PSA-…)"); a month with nothing pending ("El mes … no tiene retenciones de ISR pendientes de pagar a SAT").

---

## 9. Customers and their approval

**Say:** "Customers go through the same two-person approval as suppliers: one person requests, another validates, another approves. And the system will not validate a customer whose tax profile has not been verified."

**Where:** **Side menu → Cuentas por cobrar → Clientes** and **→ Aprobación de clientes** (tabs **Por revisar**, **Por aprobar** and **Lotes**, each with the number of requests waiting in it).

**Do**
1. As `ventas@`: **Clientes** (the list has tiles *Clientes, Activos, Por revisar, Por aprobar, Inactivos o bloqueados* and the open portfolio). Open *Constructora Altiplano, S.A.* (`CLI-2026-000005`). The page shows it **Pendiente de revisión** with the sections General, Crédito (Q100,000 credit, 60 days), Fiscal, Contabilidad, Sucursal y dimensiones.
2. As `revisorventas@`: **Aprobación de clientes → Por revisar** → open it. **Validar** is disabled: the line under the buttons says "Complete lo que falta (abajo) antes de validar o aprobar.", and the box "Falta para validar o aprobar: Perfil fiscal verificado (RTU)." has its own **Editar** button (the RTU mark is off). Forced from another screen, the server refuses with "El cliente no cumple los requisitos para validarse o aprobarse: falta verificar su perfil fiscal…".
3. As `ventas@`: **Editar** → switch **on** "Perfil fiscal verificado (RTU)" → **Guardar**. Toast "Se guardó el cliente y quedó pendiente de revisión." (A change of a sensitive field restarts the round, and the person who edited can no longer validate it.)
4. As `revisorventas@`: open it again (the back link reads **Volver a** the tray you came from) → **Validar** → confirm. Toast "Se validó el cliente." State **Pendiente de aprobación**.
5. As `comercial@`: **Por aprobar** → open → **Aprobar** → confirm. Toast "Se aprobó el cliente. Ya puede usarse en ventas." State **Activo**.

**Shortcut with seeded data:** `CLI-2026-000006` (*Carlos Ruiz Ejemplo*) waits for `comercial@`.

**Show the control:** the person who sent a request cannot validate it, and the one who validated cannot approve: as `admin@` request a customer, open it: **Validar** is disabled and a reason line under the buttons says "Usted envió esta solicitud: otra persona debe revisarla."; after another person validates it, **Aprobar** is disabled for whoever validated ("Usted validó esta solicitud: otra persona debe aprobarla."). `ventas@` has no **Validar** or **Aprobar** at all. In the tray the same requests are not hidden: the row you cannot decide stays in the list, marked "Usted lo registró: debe decidirlo otra persona" (or "Usted lo modificó…", "Usted lo revisó…"), with no action.

**More to show:** **Rechazar** asks for a reason ("Motivo del rechazo"); **Inactivar o bloquear** is refused if the customer owes money ("El cliente tiene un saldo de Q … en cuentas por cobrar…"); *Consumidor Final* (`CLI-2026-000001`) cannot be changed or stopped; *Comercial San Andrés* is *Bloqueado* ("Cheques rechazados en revisión."); *Fundación Educativa Maya* is exempt from IVA (its constancia is valid to the end of next year). A customer's page also lists its latest sales (**Ventas y cuentas por cobrar**) and receipts (**Cobros**), with **Facturar**, **Registrar cobro** and **Estado de cuenta** one click away.

**Segments (T-AR; the discount follows the segment, slice T-PRICE 5):** the list has a **Segmento** filter (*Todos los segmentos*, then *Empleado asociado, Empleado no asociado, Público general, Institucional, Pendiente de clasificar*, each with its count, for example "Institucional (4)") and a **Segmento** column; choosing one filters the list. The customer form asks the **Segmento**; an *Empleado asociado* needs its **Código de empleado**, and an *Empleado no asociado* or the *Público general* buys on cash only. A *Persona individual* may be identified by a **CUI (DPI)** instead of a NIT. *Lucía Morales Ejemplo* is an active associate and *Carlos Ruiz Ejemplo* an associate waiting for `comercial@`. Open Lucía to show the segment, but **do not change it**: that sends the customer back to review and the counter act of §16b loses its associate. What the discount does is in §16b.

**The associates' roster (T-AR, UC-CLI-010..012):** **Aprobación de clientes → Lotes**. The script left *Padrón de asociados de ejemplo …* with four invented members **Pendiente de revisión**. As `revisorventas@`: open it → **Validar lote** → confirm ("4 socios pasan a aprobación final"). As `comercial@`: **Aprobar lote** → confirm; the four become **Activo** at once, each with its own round. **Rechazar** asks the step and a reason and rejects the whole batch. To load one live: as `ventas@`, on the **Lotes** tab: **Cargar padrón** → **Descargar plantilla** → fill it with invented people (never a real associate's name or code) → type the **Nombre del lote** → choose the file → each row shows what the browser found → **Cargar n socios**. A refused row loads nothing (all or none).

**Clean-up (T-AR, UC-CLI-013, UC-CLI-014):** as `comercial@`, **Clientes → Depuración** (the button on the list): the active customers still *Pendiente de clasificar*, with their credit and, for whoever reads the sales, what they owe. One that owes is marked **Tiene saldo** and cannot be chosen. Choose *Panadería La Espiga* (not *Ferretería El Clavo Ejemplo*, the e2e test's), type a **Motivo de la baja** → **Dar de baja (1)** → confirm. Toast "Se dio de baja a 1 clientes."; the customer is **Inactivo** with the reason, and **Reactivar** brings it back **Activo** at once. All or none: if one of the chosen came to owe in the meantime, nothing is stopped and that row is marked.

**Contracts (T-AR, UC-CLI-015):** an *Institucional* customer's page has the card **Contratos de facturación administrativa**. As `ventas@` open *Hotel del Lago* → **Editar contratos** → **Agregar contrato** (Contrato, Unidad / placa, Línea de negocio, vigencia) → **Guardar contratos**. They save at once, with no new approval round: the customer stays **Activo**. A contract removed there is deleted.

---

## 10. Sale invoices with FEL, the void and the sales book

**Say:** "A sale is issued, sent to the tax certifier (FEL) and posted to the books in one step: the sale entry, the cost entry and the stock leaving. It needs no approval. Here the certifier is a simulator, so every sale certifies at once (a warning notice on Nueva factura and on Punto de venta says so: «Certificador de prueba: las facturas que emita aquí no se envían a la SAT y no tienen validez fiscal.»). A sale is never deleted, only voided, and never by the person who issued it."

**Where:** **Side menu → Ventas y Facturación → Facturas de venta**; the book is **Reportería → Libro de ventas**. A line priced off the list price, or a manual discount, asks for the supervisor's co-signature when the sale is issued (§16b).

### 10.1 Issue a credit sale (sales assistant)
As `ventas@`: **Facturas de venta** (filters *Estado FEL*, *Contado y crédito*, *Saldo*; a filter *Emitida o anulada*; chips *Pendientes de certificar, Certificadas, Rechazadas, Anulación pendiente, Anuladas*) → **Nueva factura**.

| Field | Type |
|---|---|
| Cliente | `Corporación Hotelera del Lago, S.A.` |
| Fecha de la factura | today |
| Sucursal | `0101` |
| Condición | *Crédito* |
| Centro de costo / Línea de negocio | proposed from the sales account: `02 Ventas` and `05 Abarrotes` |
| Line: Producto | `AB-001 Agua pura 600 ml`, Cantidad `24` (the price from the tier: Q4.00 each from 24 units; prices include IVA) |
| Line 2 | `SV-001 Entrega a domicilio`, Cantidad `2` |

The panel **"Vista previa de la partida de venta"** shows the entry. → **Emitir factura** → confirm ("Luego se envía al certificador FEL. Una factura emitida no se borra: solo se anula.").

**Expect:** toast "Se emitió la factura VTA-2026-0000NN: certificada." The sale page shows the DTE (series `SIM…`), the state **Certificada** and the sale's entries.

### 10.2 Guards
- **Credit limit:** a credit sale to *Fundación Educativa Maya* (Q15,000 limit) for `SV-001` × `700` → "La venta supera el crédito disponible del cliente: límite Q…, saldo Q…, venta Q…."
- **Customer not active:** *Carlos Ruiz Ejemplo* or *Comercial San Andrés* are not offered, or are refused.
- **Consumidor Final:** a sale of Q2,500.00 or more is refused ("únicamente para montos menores a Q 2,500.00…"; the form says so).
- A cash sale with no open cash session: the form says it before you issue, "No tiene una caja abierta en la sucursal 0101: ábrala en Caja antes de emitir una venta en efectivo o con tarjeta." (the server would refuse with "Abra su caja en la sucursal 0101 antes de recibir efectivo o tarjeta."; see §12).
- Not enough stock: "No hay existencia suficiente de … en la sucursal … para esa cantidad."
- **No credit or debit note to *Consumidor Final*** (V344): the sale's page offers none and says «Consumidor Final: no admite notas de crédito ni de débito; solo se puede anular, hasta el …». It is corrected only by voiding it (§12.1b).

### 10.3 Void (finance manager)
Show the control: issue a small sale as `admin@` and open it as `admin@`: **Anular venta** is disabled and the reason line beside it says "Usted emitió esta factura: debe anularla otra persona." (`ventas@` and `contador@` have no void permission, so they have no button.) As `finanzas@`: open the sale → **Anular venta** → the dialog «¿Anular la venta VTA-…?» → **Motivo de la anulación** `Cliente equivocado` → **Anular venta**. Toast "Se anuló la factura VTA-… y se canceló su DTE." The sale is **Anulada**, its entries reversed and its stock returned. The sale of the seeded story `VTA-2026-000005` is already voided. A sale can be voided until the end of the month after its own, while its month is open; one to *Consumidor Final* only until the end of its own month.

**A sale with goods asks two more things** (V344), in the same dialog: «¿Qué pasó con la mercadería?» (**Bodega recibió las unidades**, **La mercadería nunca salió** or **Quedan unidades con el cliente**) and **Número de recepción o acta**. For the small sale above choose **La mercadería nunca salió** and leave the number empty; with **Bodega recibió las unidades** a credit sale needs the number (3 to 80 characters). **The control:** choose **Quedan unidades con el cliente**: **Anular venta** is disabled and the dialog says to make a credit note for what did come back. The voided sale's page shows the answer.

**A collected sale** (V344): as `finanzas@` open `VTA-2026-000002` (the hotel's, collected by `REC-2026-000001`) → **Anular venta**: the dialog's warning adds «Q 3,464.00 cobrados quedarán por devolver al cliente.» Close it **without confirming** (the story keeps that sale). `VTA-2026-000026` shows the result, loaded (§11b). A sale stays barred when a receipt withheld IVA from it (`VTA-2026-000021`: «Un cobro retuvo IVA de esta factura: anule primero ese cobro.») or an abono applies to it («Tiene una nota de abono aplicada: anúlela primero.»). A sale already sent to RR.HH. in an open store-credit batch is not voided either.

### 10.4 The sales book
**Reportería → Libro de ventas**: columns Fecha, Tipo Doc., Serie, Número, Interno, NIT o CUI, Cliente, Bienes, Servicios, Exentas, Exportación, IVA, Total; a voided DTE appears as an **Anulada** row; footer «TOTALES · n VIGENTES · m ANULADAS»; **Imprimir** and **Descargar CSV**. The default month is today's and shows the story's December sales; **Noviembre** holds seed 190's sale (dated 10/11). The two voided sales of the story (`VTA-2026-000005`, `…000026`) are **Anulada** rows. On days 1 to 4 of a month some of the story's credit sales fall in the previous month too (§1.4).

### 10.5 Quotes (seller; slice 15a, written from the code, not rehearsed)
**Ventas y Facturación → Cotizaciones** (`COT-2026-000001` *Abierta*, Q1,375.00; `COT-2026-000002` *Convertida*, Q5,070.00, into `VTA-2026-000006`): chips *Abiertas, Vencidas, Convertidas, Anuladas*; a quote reads *Vencida* once its validity ended and is still convertible at the day's prices.
1. As `ventas@`: open `COT-2026-000001` (the prospect's). **Imprimir** shows the print layout without the menu (the browser saves it as a PDF).
2. **Editar**: change *Validez (días)* to `30`, add a line `SV-001` × `2` → **Guardar cambios**; the total changes and the version moves on.
3. **Convertir a venta** opens **Nueva factura** with the quote's branch, discount and lines at the quoted prices, and a note: the quote is a prospect's, so pick an active customer (or *Consumidor Final* under Q2,500.00); **Solicitar cliente** opens the customer request with the prospect's name and NIT. The quote carries a discount, a manual discount on the sale: **Emitir factura** asks for the supervisor first (**Autorización del supervisor**: `supervisor@` or `finanzas@` types their own email and password at the seller's screen, §16b), and so does any line whose quoted price differs from its list price at the branch. Issue it as in §10.1: the quote turns *Convertida* and the sale's page links it.
4. **Anular** (with a reason) on another open quote: it keeps its number and shows who cancelled it and why.

**Say:** "A quote moves no stock, credit or account; the sale checks everything again when it is issued. A quote carries no authorisation: a quoted price that differs from today's list price at the branch, or the quote's discount, needs the supervisor at conversion, as on any sale."

---

## 11. Receipts and the receivables aging

**Say:** "A customer's payment is applied to specific sales, oldest first. A receipt takes no advance payments: everything received is applied (a customer's advance is issued as a sale of its own, the foundation's in §1.3). A returned cheque brings the debt back."

**Where:** **Side menu → Cuentas por cobrar → Saldos por cobrar** and **→ Cobros**.

**Do**
1. **Saldos por cobrar** (as `tesoreria@`): total owed Q14,296.97, the **Antigüedad** chart (the story's sales are *Corriente*, Q11,796.96, because sales cannot be dated more than five days back; seed 190's sale of 10 November, seeded directly, is the *1–30 días* Q2,500.01), then the table by customer (Hotel del Lago Q5,070.00, Fundación Maya Q6,717.46, Lucía Morales Q2,509.51). Row actions **Cobrar** and **Ficha**; **Descargar CSV**.
2. On *Hotel del Lago* **Cobrar** → **Registrar cobro**: **Forma de cobro** *Transferencia*, **Cuenta bancaria** `BI Monetaria principal`, **Referencia** (labelled "Número de transferencia") `TRF-7001`, **Monto recibido** `2000.00`, **Fecha del cobro** today. In the table «Facturas con saldo» click **Aplicar a las más antiguas**; «Aplicado» and «Por aplicar» match. → **Registrar cobro**.
3. Toast "Se registró el cobro REC-2026-0000NN por Q 2,000.00 con la partida IN-…." Open the receipt.

**Show the controls**
- An amount that is not fully applied: the page will not register it and says "El monto recibido debe aplicarse completo: faltan Q … por aplicar." (the server's own refusal ends "…no se registran anticipos en un cobro.").
- `tesoreria@` records receipts but has no **Anular cobro**; a receipt you record as `admin@` shows it disabled, with the reason line "Usted registró este cobro: debe anularlo otra persona.". As `finanzas@`: **Anular cobro** (Motivo) → "Se anuló el cobro" and the sale's balance comes back.
- The returned cheque is in §14 (it starts from the bank's line).

**Statement of account (slice 15a):** as `finanzas@` (it needs both `sale.read` and `receipt.read`), **Estado de cuenta** on the hotel's aging row (or on the customer's page): the range (1 January to today by default), the tiles *Saldo inicial, Cargos, Abonos, Saldo final*, every sale, receipt, void and returned cheque with its running balance, and the open sales; **Imprimir** and **Descargar CSV**. The closing balance is always the aging's figure for that customer at the range's end.

Cash receipts (**Forma de cobro** *Efectivo*) need the recorder's open cash session at the chosen branch.

---

## 11b. Money owed back to a customer and its refund (V344; walked on the real screens on 2026-12-26)

**Say:** "When a sale that was already paid is credited or voided, the money the customer paid does not disappear: the books say the company owes it back. It is paid back with a refund document, by cheque or bank transfer, that one person prepares and another approves. Money that came by cheque cannot be refunded until treasury confirms that the bank really paid the cheque."

**Where:** **Side menu → Ventas y Facturación → Reembolsos a clientes** (tabs **Reembolsos** and **Por reembolsar**); the cheque's confirmation is on the receipt's page (**Cuentas por cobrar → Cobros**). The three loaded cases are in §1.3 (row *Money owed back*).

### 11b.1 Look (treasury clerk)
As `tesoreria@`: **Reembolsos a clientes → Por reembolsar**: `VTA-2026-000025` (*Por devolver* Q84.30, all of it *Reservado por reembolsos pendientes*), `…000026` (Q252.20, *Disponible* Q252.20) and `…000027` (Q63.05, *Disponible* Q0.00, «Cheque sin fondos confirmados»). The tab **Reembolsos** lists `RCL-2026-000001` *Contabilizado* and `…000002` *Pendiente de aprobación*. Open `…000001`: the sale, the payee, who prepared it and who decided, and its entry (debit *Reembolsos a clientes por pagar*, credit BI). The sale's own page (`VTA-2026-000025`) shows **Por devolver al cliente** and the card **Reembolsos de la factura** with both refunds; the credit note that left the money owed is on **Notas de crédito y débito** (`NCV-2026-000002`, with *Mercadería* «Bodega recibió las unidades» and the receipt `REC-BOD-0001`).

### 11b.2 Approve a waiting refund (finance manager)
As `finanzas@` (whose **Por atender** lists «Reembolsos a clientes por aprobar» 1, which opens the pending ones): **Reembolsos a clientes** → `RCL-2026-000002` (Q84.30, cheque `700101`) → **Aprobar** → «¿Aprobar el reembolso …?» ("Se contabilizará el pago de Q 84.30 a …") → **Aprobar**. Toast «Se aprobó y contabilizó el reembolso RCL-2026-000002.» Nothing is owed on that sale any more. **The control:** `tesoreria@`, who prepared it, has no **Aprobar** (no permission to approve); **Rechazar** asks **Motivo del rechazo**, and the preparer may **Retirar** it while it waits.

### 11b.3 Refund the voided sale (treasury clerk, finance manager)
1. As `tesoreria@`: **Por reembolsar** → row `VTA-2026-000026` → **Preparar reembolso**: **Monto** (it comes filled with `252.20`; a part is allowed), **Fecha del reembolso** today, **Forma de pago** *Cheque*, **Cuenta bancaria** `BI Monetaria principal` (not BAC: keep BAC's statement as loaded, §14), **Número de cheque** `700102` → **Preparar reembolso** → «¿Preparar el reembolso?» → **Preparar**. Nothing is posted and no money leaves yet.
2. As `finanzas@`: open it → **Aprobar**. The row leaves **Por reembolsar**.

### 11b.4 Confirm a cheque, then refund (treasury clerk, finance manager)
1. As `tesoreria@`: **Cobros** → **Solo cheques por confirmar**: `REC-2026-000006` (cheque `55117`, Q126.10) and `REC-2026-000002` (the foundation's `48213`, the one the bank returns in §14.3: leave it). Before confirming, **Por reembolsar** → `VTA-2026-000027` offers nothing: *Disponible* Q0.00.
2. Open `REC-2026-000006` (tag «Sin confirmar») → **Confirmar fondos del cheque** → **Fondos liberados el** today → **Confirmar fondos**. Toast «Se confirmaron los fondos del cheque de REC-2026-000006.» **Say:** "A line on the bank statement is not enough: someone confirms with the bank that the money is available." **Quitar confirmación** takes it back.
3. **Por reembolsar** → `VTA-2026-000027`, *Disponible* Q63.05 → **Preparar reembolso**, *Transferencia*, a reference such as `TRF-RCL-7001`; `finanzas@` approves it. (Whoever confirmed the cheque cannot approve that refund.)

**More to show:** `finanzas@`, `admin@` or `contador@` can void a posted refund (**Anular reembolso**), never one they prepared or approved; a refund is by cheque or transfer only, one sale each.

---

## 12. Counter, cash sessions and the review of a close

**Say:** "A cashier works through a cash session at a terminal: opens it with a float, sells at the counter (in cash, by card, or part and part), deposits to the bank, and closes it by counting the cash. A difference waits for another person's review before it posts, and the reviewer says who bears a shortage: the company, or the cashier, who then owes it and repays it at the till. The person who opened the cash cannot review it."

**Where:** **Side menu → Ventas y Facturación → Punto de venta**, **→ Caja**, **→ Sesiones de caja** and **→ Faltantes de cajeros** (the register catalogue, **Cajas**, is under **Configuración**).

### 12.1 Open, sell, close (cashier)
1. As `cajero@`: **Caja** → **Abrir caja**: Sucursal `0101`, **Caja** `CAJA-01 · Caja 1` (the first free one, proposed; since slice 15b), **Fondo inicial de efectivo (Q)** `300.00`. Toast "Caja CAJ-2026-0000NN abierta con un fondo de Q 300.00. Ya puede registrar ventas y cobros." The session tiles: Fondo inicial, Ventas en efectivo, Cobros en efectivo, Depósitos (−), Efectivo esperado, Ventas con tarjeta.
2. **Punto de venta**: search "Buscar producto" `agua`, add `AB-001 Agua pura 600 ml` × `6`; add `AB-005 Aceite vegetal 1 L` × `1`. → **Cobrar** (the card turns into the payment step; **Volver al ticket** goes back). Payment «¿Cómo paga el cliente?» *Efectivo*, **Efectivo recibido (Q)** `100.00`; **Vuelto** shows. → **Emitir factura**. Toast "Se emitió la factura VTA-…: certificada. Vuelto: Q …."
3. Make a second sale paying by **Tarjeta** and type the **Autorización del voucher** (for example `VOU-000413`; since slice 15b every card or transfer sale asks for it). Then **Limpiar ticket** asks "¿Vaciar el ticket actual?" → **Vaciar ticket**: the counter is reset.
   - **Mixed payment** (slice 15b): add `AB-002` × `2` (Q10.00). «¿Cómo paga el cliente?» *Mixto*, **Efectivo (Q)** `6.00`: the screen shows "Tarjeta: Q 4.00" (the card covers the rest); type the **Autorización del voucher** `VOU-000415` → **Emitir factura**. The session's **Efectivo esperado** rises by Q6.00 only, **Ventas con tarjeta** by Q4.00. A cash amount of zero, or the whole total, is refused on the screen ("Escriba un monto en efectivo mayor que cero y menor que el total; la tarjeta cubre el resto."). The load's own mixed sale is `VTA-2026-000023` (Q42.00: Q25.00 in cash, Q17.00 by card, `VOU-000514`): open it in **Facturación y ventas** to show **Parte en efectivo** and **Parte con tarjeta**.
   - **The ticket** (slice 15b): on a sale's page (for example the one you just issued, from **Facturación y ventas**) click **Imprimir ticket**. The browser's print dialog shows only the ticket, letter size: the company's legal name and NIT, the branch, "Factura electrónica" with the DTE's series, number and authorisation, the sale's number, the cash session and who attended, the lines, the totals and **Forma de pago** (for a mixed sale both parts and the voucher). Cancel the dialog; the page is as before.
4. **Guard:** a sale to *Consumidor Final* of Q2,500.00 or more is refused (add `SV-001` × `120`).
5. **Registrar depósito**: the account `BI Monetaria principal` (not BAC: keep BAC's December statement as loaded, §14), **Monto del depósito (Q)** `100.00` (the float cannot be deposited: "Disponible para depositar" says how much there is), **Número de boleta** `BOL-9001`.
6. **Cerrar caja / arqueo**: type **Conteo físico de efectivo (Q)** equal to **Efectivo esperado** → toast "Caja … cerrada: cuadra." (Since slice 15b the company's limit is Q0.00, so any difference waits for another person's review, §12.2; Observaciones are required when there is a difference. The dialog says beforehand what a difference will do, for example "Supera el límite de Q 0.00: la revisa otra persona y no se contabiliza hasta que la confirme.")

### 12.1b What the counter does now (V344; walked on the real screens on 2026-12-26)
- **At the counter:** the payment step shows who is billed (the name with «NIT» or «CUI», or «Consumidor Final · CF») and says **before** issuing that such a sale will take no credit note («Consumidor Final: esta factura no admitirá nota de crédito; …»). Over the limit it stops with «Consumidor Final solo se permite en montos menores a Q 2,500.00. Identifique al cliente para emitir esta factura.» and **Identificar al cliente**. Leaving the counter with a ticket not billed asks «¿Descartar el ticket y salir?». **Devoluciones y notas**, in the counter's header, goes to the credit notes.
- **The supervisor voids at the till** (live, before the close of step 6): with the cashier's session still open, sell in *Efectivo* to *Consumidor Final* (§12.1 step 2). As `supervisor@`: **Ventas y Facturación → Facturas de venta** → open that sale → **Anular venta** → **Motivo de la anulación** → «¿Qué pasó con la mercadería?» **Bodega recibió las unidades** (no receipt number is needed for a sale paid wholly in cash at the till; with **Quedan unidades con el cliente** the button stays disabled: such a sale takes no credit note, so the goods must come back first) → confirm. The sale is **Anulada** and the session's **Ventas en efectivo** and **Efectivo esperado** fall by its total, so count the new figure. The button is offered only for a sale paid wholly in cash to *Consumidor Final*, in a session still open, issued by someone else.

### 12.2 Review a close that is over the limit (store supervisor)
`CAJ-2026-000003` (Escuintla) closed with a shortage of Q350.00, above the Q0.00 limit, so it waits and posted nothing (its sales did post, among them the associate's sale `VTA-2026-000014`, §16b). As `cajero@` open it: **Revisar cierre** is disabled ("Usted abrió esta caja: debe revisarla otra persona."). As `supervisor@` (or `tesoreria@`, `contador@`, `admin@`): **Sesiones de caja** (the chip **Por revisar (n)** is already chosen when closes wait; or filter the state *Pendiente de revisión*) → open it → **Revisar cierre**: choose **Confirmar el faltante** (the other decision is *Rechazar el conteo*), then answer **¿Quién asume el faltante?** (slice 15b): *Empresa* ("Es una pérdida de la empresa en «Diferencias de caja».") or *Cajero* ("Queda por cobrar al cajero en «Faltantes de caja por cobrar a cajeros»."); «Motivo de la revisión» `Conteo verificado con el cajero` → **Confirmar cierre** (the button follows the decision). **In the demo choose *Empresa*:** both sessions are `cajero@`'s, and *Cajero* would add Q350.00 to what the cashier owes, so the figures of §12.3 would no longer match. With *Empresa* the shortage posts to *Diferencias de caja* (an expense); with *Cajero* to the cashier's receivable, and the cashier appears on **Faltantes de cajeros** (§12.3). Either way one `EG` entry dated on the count's day. An overage needs no choice: it posts to *Sobrantes de caja*. Choosing *Rechazar el conteo* turns the button into **Rechazar cierre** and reopens the session for a new count.

### 12.3 A cashier's shortage and its repayment (store supervisor)
`CAJ-2026-000002`'s Q20.00 shortage was put on the cashier at its review, and the cashier has handed back Q10.00: `RF-2026-000001`, recorded by `supervisor@` into a session of their own (`CAJ-2026-000004`).
1. As `supervisor@`: **Faltantes de cajeros**. **Saldo por cajero**: the cashier with *Faltantes* Q25.00 (the first session's Q20.00 and the Q5.00 of the deposit in transit, below), *Reintegrado* Q10.00, *Saldo* Q15.00; **Reintegros** below lists `RF-2026-000001` *Registrado* with its session and its entry (`IN`).
2. **Live:** the repayment's cash goes into the recorder's own open session, so first open one: **Caja** → **Abrir caja** at `0101` on the free terminal (`CAJA-03 · Caja 3` is each branch's spare), float `0.00`. Back on **Faltantes de cajeros**, on the cashier's row **Registrar reintegro**: **Monto** `5.00` (no more than the Q15.00 owed: "No puede superar lo que el cajero debe (Q 15.00)."), «Motivo (opcional)», the dimensions → **Registrar**. Toast "Reintegro RF-2026-000002 de Q 5.00 registrado."; the balance falls to Q10.00 and the session's **Efectivo esperado** rises by Q5.00. Close the session counting it (§12.1, step 6).
3. **Controls:** the cashier cannot record or void their own repayment, and whoever recorded one cannot void it ("Usted registró este reintegro: debe anularlo otra persona."); a void (**Anular**, by `tesoreria@` for example) reverses the entry and the cashier owes it again. Without an open session of one's own: "Necesita una sesión de caja abierta propia para recibir el efectivo."

**More to know**
- **Límite de diferencias** (as `admin@`: the button of that name on **Sesiones de caja**, then **Guardar límite**; everyone who reads the sessions sees the limit with an ⓘ) sets the limit, Q0.00 in the seeds (slice 15b, D6; a company that never set one has Q100.00); `admin@` is the only one who changes it.
- Since slice 14e a session's deposit posts to **Depósitos en tránsito** (111020115) and reads **En tránsito** until treasury confirms it with the bank's line (**Tesorería y Bancos → Depósitos en tránsito**, or **Confirmar depósito** on the line in §14.3: `CAJ-2026-000002` deposited Q246.00 to BAC). The story also leaves one deposit `BOL-T…` (`CAJ-2026-000006`, Q37.00) already confirmed from BAC's line Q5.00 short, the shortage put on the cashier by `TB-2026-000002` (**Faltantes de cajeros**: the cashier owes Q15.00 once the Q5.00 and the Q10.00 left of the first shortage are counted).
- **Corregir depósito** applies only to a deposit made before slice 14e; a deposit in transit is confirmed instead, with the bank's amount, any difference and who bears a shortage (UC-POS-021).
- `finanzas@` reads sessions but cannot review or void them (no cash operation permission).
- **Cajas** (side menu **Configuración → Cajas**, `cash.configure`: `admin@`) lists each branch's terminals; a session is opened on a free one, and one terminal holds one open session (slice 15b).
- In **Flujo de efectivo** (§17c) the cash that went to the cashier's receivable, and came back with the repayment, falls under *Sin clasificar* until the accountant maps `112040111` to a rubro.

---

## 13. Treasury: bank accounts and movements

**Say:** "Every bank movement posts its journal entry at once, so the bank balance always agrees with the books. There is no approval for a movement, but only the finance manager can void one: the person who records is not the person who voids."

**Where:** **Side menu → Tesorería y Bancos → Cuentas bancarias** and **→ Movimientos bancarios**.

### 13.1 Bank accounts (finance manager)
As `finanzas@`: **Cuentas bancarias** lists *BI Monetaria principal* (Banco Industrial) and *BAC Monetaria quetzales*, with **Saldo**. To create one: **Nueva cuenta bancaria**.

| Field | Type |
|---|---|
| Nombre* | `BI Ahorro reserva` |
| Banco* | `Banco Industrial` (chosen from the list; *Otro banco…* asks for the name) |
| Tipo | *Ahorro* |
| Número de cuenta* | `000-998877-1` |
| Cuenta contable* | an active asset posting account no other bank account uses, e.g. `111020104` |

### 13.2 Record a movement (treasury clerk)
As `tesoreria@`: **Movimientos bancarios → Registrar movimiento**.

| Kind (Tipo) | Other fields | Entry posted |
|---|---|---|
| **Depósito** | Cuenta bancaria `BI Monetaria principal`, Fecha today, Monto `5000.00`, Referencia `BOL-884600`, Concepto `Traslado de fondos de G&T`, Cuenta contrapartida `111020104` (G&t Continental; 111020115 Depósitos en tránsito is a system role's account since slice 14e and is refused, BR-TRE-005) | `IN-…` Debe bank / Haber the counterpart |
| **Cargo del banco** (a debit note) | Monto `75.00`, Referencia `ND-5570`, Contrapartida `613010102` (Comisiones Bancarias) | `EG-…` Debe fee / Haber bank |
| **Crédito del banco** (a credit note) | Monto `120.00`, Contrapartida `613010201` (Intereses Ganados) | `IN-…` |
| **Transferencia entre cuentas propias** | Cuenta destino the account you created in §13.1 (`BI Ahorro reserva`), not `BAC` before §14 | `TB-…` Debe destination / Haber source |

**Cash never reaches the bank through a movement:** the accounts named by a system role (Caja, Ventas, …) are refused as the other side ("Esta cuenta no se puede usar en un movimiento bancario"). Cash gets to the bank only through a cash session's deposit (§12). There is no withdrawal kind; a fee is a *Cargo del banco* against the expense account.

**Expect:** toast "Se registró el movimiento IN-2026-0000NN."; the account page shows the new **Saldo**, and **Ver libro mayor** opens its ledger. `tesoreria@` sees the entry number as text; `finanzas@` and `admin@` can open it.

### 13.3 Void a movement
As `finanzas@`: open the movement → **Anular movimiento** → Motivo `Depósito duplicado` → **Anular**. The movement is **Anulado**, the original entry **Anulada**, and an `RV-…` reversal restores the balance. `tesoreria@` has no such button. A movement matched in a **closed** bank reconciliation cannot be voided: "No se puede anular: la partida está conciliada en la conciliación bancaria cerrada de …"

---

## 14. Bank reconciliation and card settlement

**Say:** "The bank's statement is matched line by line with what the books say. The system proposes the pairs; a person confirms. Whatever the bank did that the books do not know yet, such as a card payout, a returned cheque or a fee, is recorded right from the bank's line, already matched. When the statement and the books agree the month is closed, and a closed month cannot be disturbed: nothing matched in it can be voided." (One exception, slice 12e: a manual entry voided with its reversal dated after that month leaves the closed month as it was, so that void goes through; the reversal is a new book item of its own month, BR-TRE-013.)

**Where:** **Side menu → Tesorería y Bancos → Conciliación bancaria** and **→ Liquidaciones de tarjetas**. **Who:** `tesoreria@` imports, matches and closes; `finanzas@` (or `admin@`) reopens.

**Show first (as `tesoreria@`):** open **Conciliación bancaria**: BAC's November statement is **Conciliado** (two lines matched: the transfer in and the cheque out). **Reporte de conciliación** is its report.

### 14.1 Import the December statement
1. **Importar estado de cuenta**. **Cuenta bancaria** `BAC Monetaria quetzales`, month the current one, **Origen de las líneas** *Archivo CSV*.
2. Choose `docs/demo/out/estado-de-cuenta-bac-<mes>.csv`. The «Columnas del archivo» section is filled from the headers (Fecha, Descripción, Referencia, Débito, Crédito, Saldo): keep **La primera fila tiene los nombres de las columnas**, **Formato de fecha** `DD/MM/AAAA`, **Separador decimal** `.`, «Débito y crédito en columnas separadas». **Vista previa** shows six lines → **Importar**.
3. Toast "Se importaron 6 líneas al estado de cuenta de {mes}." (Typed lines, **Digitar líneas**, use «Crédito (entra dinero)» and «Débito (sale dinero)».)

### 14.2 Match what the books know
The statement page «Conciliación BAC · {mes}» has «Estado de cuenta» (the bank's lines) beside «Libros» (the book items), figures at the top (Saldo inicial Q8,500.00, Saldo según libros …), the card «Cómo cuadra el mes» (it reads **Cuadra** or **No cuadra** with the difference, so the room sees whether bank and books agree before closing) and tabs **Pendientes / Conciliadas / Descartadas**.

Click **Sugerencias**: two pairs, each with its reason («Misma referencia»): the transfer from Hotel del Lago `TRF-HL-…` (Q3,464.00) and the cheque deposit `48213` (Q2,932.50). → **Confirmar todas (2)**. Toast "Se confirmaron 2 sugerencias." (The cash deposit is not a book item of BAC since slice 14e: it waits in transit, §14.3. The statement also shows the line `BOL-T…` the story already confirmed, matched.) BAC's December book side also holds the salary advance's cheque `PAG-2026-000017` (−Q300.00, today, reference `8<yymmdd>901`), which no line of the file matches: it stays *Pendiente* in «Libros» and is reported as outstanding at the close (§14.4; inferred from the API, not rehearsed). The closing balance to type is still the file's last *Saldo* (Q12,439.56 on this load).

### 14.3 Record what the books do not know yet (from the line)
Four lines stay pending. Each one has a button on its row:

| Line | Button | What to type | Result |
|---|---|---|---|
| `DEPOSITO EFECTIVO CAJA` (Q246.00) | **Confirmar depósito** | Pick the deposit `BOL-…` of `CAJ-2026-000002` (first in the list: BAC's, the nearest amount); the difference reads Q0.00 → **Confirmar depósito** | Toast "Depósito BOL-… confirmado con la partida TB-…." Depósitos en tránsito empties of it; the deposit reads **Confirmado** on the session's page |
| `ABONO LIQUIDACION TARJETAS` (Q232.56) | **Liquidación** | Procesador `Visanet`; Referencia del procesador as the line; Bruto `241.00` (the card sales of the session); Comisión `8.44`; Neto `232.56` fills in; Concepto `Liquidación de ventas con tarjeta` → **Registrar** | Toast "Se registró la liquidación IN-…". The card receivable of Q241.00 clears (the gross cannot exceed it) |
| `CHEQUE RECHAZADO 48213` (−Q2,932.50) | **Cheque devuelto** | Pick the receipt, Reason `Cheque rechazado por fondos insuficientes` (to stop the customer, the receipt's page then offers **Bloquear cliente**) | The receipt becomes **Devuelto**, an `EG` entry reverses the collection, and Fundación Maya owes the sale again |
| `COMISION MANEJO DE CUENTA` (−Q35.00) | **Movimiento** | Tipo *Cargo del banco*; Contrapartida `613010102`; Concepto `Comisión por manejo de cuenta` | Toast "Se registró el movimiento … y se concilió con la línea." |

### 14.4 Close, and the control over the close
1. **Cerrar conciliación**: the dialog lays out how the month adds up (saldo según libros ajustado) and asks **Saldo final según el banco** («El saldo final que imprime el estado de cuenta del banco»): type the last **Saldo** of the file; it says at once whether the lines and the books give that balance. It warns that the matched entries cannot be voided until another person reopens the month (a manual entry voided with its reversal dated after the month is the exception, §5.3). Toast "Se cerró la conciliación de {mes}." (The close needs the typed balance to equal the opening balance plus the lines; a book item or a bank line still unmatched is allowed and is reported as outstanding.)
2. As `tesoreria@`, reopen is not offered (it needs the approver's permission). As `finanzas@`: **Reabrir conciliación** with a reason → "Se reabrió la conciliación de {mes}." (The person who closed it cannot reopen it: "Usted cerró esta conciliación: debe reabrirla otra persona.")
3. Show the lock: as `finanzas@` open **Movimientos bancarios** → the November transfer "Fondeo de la cuenta BAC" → **Anular movimiento**: refused, "No se puede anular: la partida está conciliada en la conciliación bancaria cerrada de 11/2026. Quien tenga permiso de aprobar en bancos debe reabrir ese mes primero." A closed month protects everything matched in it.

**Other controls to name:** a month cannot be matched while the previous one is open; a line already imported is refused when imported twice; a match whose amounts do not net to zero is refused; **Descartar líneas** drops lines that are not the company's.

**Not built:** foreign-currency accounts, cheque printing.

---

## 15. DTEs received from SAT

**Say:** "SAT lists every electronic invoice issued to the company. The accountant imports that file; the system compares each row with the suppliers, the orders and the invoices already recorded, and says what to do with it: record it in bulk, record it one by one against an order, or look at it first. Nothing is posted until someone records it, and an invoice from a supplier who still has open orders waits for the logistics manager."

**Where:** **Side menu → Integraciones → DTE recibidos (SAT)** (the page «DTE recibidos (SAT)», the list of imported files; its neighbour **Equivalencias de proveedor** keeps the item equivalences), as `contador@` (also `admin@`; `auditor@` reads); step 6 as `logistica@`.

**Do**
1. **Importar archivo de SAT** → «Archivo de DTE recibidos (CSV, XLSX o XML)» → choose `docs/demo/out/dte-recibidos-sat.csv` (up to 5 MB; since slice 17-rest SAT's XLSX, whose first sheet is read, and FEL XML files, one DTE each with its lines, are read too). The columns are found by their names (NIT emisor, Nombre emisor, Tipo de DTE, Serie, Número DTE, Número de autorización, Fecha emisión, Estado, Moneda, Total, IVA, IDP). **Separador decimal de los montos** `.` → **Vista previa** → **Importar**. Toast "Se importaron 6 DTE." and the new batch opens (afterwards the list of files shows it with its row count and its **Registradas**, **Descartadas** and **Pendientes**).
2. The **Lote de DTE recibidos** page shows the tiles by status (**Listas**, **Con OC sugerida**, **Excepciones**, **Anuladas en SAT**, …) and the analysis of each row:
   - **Lista** ×3: a supplier of the company, no order matched, the supplier has a debit account (ready for bulk): El Estudiante's Q224.00 and Q560.00, and La Económica's **Q896.00**, which carries the note "El proveedor tiene … órdenes abiertas, ninguna por este total." (La Económica has approved orders not yet invoiced: `OC-2026-000006`, and `OC-2026-000002` until §8.1 invoices it).
   - **Con OC sugerida** ×1: La Económica's invoice of Q2,240.00 matches the pending amount of `OC-2026-000006`.
   - **Excepción** ×1: an unknown NIT ("Ningún proveedor de la empresa tiene este NIT.").
   - **Anulada en SAT** ×1: SAT already cancelled it.
3. Click **Registrar listas (3)** (or tick rows and use **Registrar elegidas**) → **Sucursal** `0101` → **Registrar (3)** → confirm **Registrar facturas**. Toast "Se registraron 3 facturas." The two of El Estudiante post. **La Económica's Q896.00 does not:** since slice 12c a DTE of a supplier with open orders that no DTE matches is recorded as an invoice that **waits** (*Por autorizar*, with the difference *Orden abierta*; UC-INT-005 A3): it may be goods of an order billed without naming it, so `logistica@` decides. In this order of steps it always waits (`OC-2026-000006` is still open at step 3).
4. On the **Con OC sugerida** row click **Registrar**: the page «Registrar DTE como factura» opens with the invoice form filled and read-only from the DTE, with the order linked (**Volver al lote** goes back) → **Contabilizar**. Toast "Se contabilizó la factura CMP-… con la partida CO-…." `OC-2026-000006` becomes **Facturada**.
5. On the **Excepción** row click **Descartar** (Motivo `Proveedor no registrado en la empresa`) → "Se descartó el DTE …", or **Crear proveedor** to start a supplier request with its NIT (it then goes through §6).
6. As `logistica@`: **Compras → Facturas de proveedor** → chip **Por autorizar** → the Q896.00 invoice → **Autorizar** (it posts) or **Rechazar diferencia**, as in §8.1b.

**Expect:** the batch tiles end with *Registradas* and *Descartadas*; a recorded DTE counts as an invoice once it posts: the **Libro de compras** (§17) and **Cuentas por pagar** include it. Until `logistica@` authorises it, the Q896.00 invoice is a fourth document holding December's close (§5.4, §18). A DTE already recorded or already linked to an invoice's authorisation cannot be recorded twice. The invoice's DTE type and the supplier's NIT and name come from the file.

---

## 16. Inventory

**Say:** "Every item belongs to a class and a family of one catalogue, and inherits from them the accounts its purchases and sales post to. Stock is kept per branch with an average cost; every change is a dated movement, so the inventory book can be reproduced for any cut date. Moving stock between branches needs a second person's authorisation, and one transfer can carry several products, authorised together."

**Where:** **Side menu → Inventarios de mercadería → Artículos / Productos | Existencias | Libro de Inventarios | Traslados entre sucursales | Ajustes de inventario | Clases y familias | Carga inicial de inventario**.

### 16.1 Look
- **Existencias**: a matrix of products by branch with a **Bajo** tag where stock is at or under the minimum. Toggle **Solo bajo mínimo**. Cost columns need a role with cost access (`logistica@`, `contador@`, `finanzas@`, `auditor@`, `admin@`; not `compras@`).
- **Artículos / Productos**: the list, with a thumbnail where an item has a photo (none has one after the load: §16.5). Click `AB-001 Agua pura 600 ml` (its **Volver a …** button returns to where you came from, here **Artículos / Productos**):
  - **Datos del producto**: its class and family (`AB/BEB Bebidas`), origin, main supplier, desired coverage and its uses (**Compras**, **Ventas**, **Consumo interno**), with an (i) that explains Categoría, Disponible para, Origen and Cobertura;
  - **Precios por volumen** (Q4.50, Q4.00 from 24 units), and, on a product with a branch price (`AB-009`, `AB-010`, `AB-005`, `AB-003`; not AB-001), **Precios por sucursal** («Cada precio por sucursal sustituye a los precios por volumen en esa sucursal.») with the link **Ver historial de precios** (§16b); **Existencia por sucursal**, **Cuentas que se aplican** (§16.4), **Compras** (its purchase history, §16.4) and the **Kardex** (movement history with running balance and value). The sales and counter sessions you just ran appear there as exits, and the invoices as entries.
- **Libro de Inventarios**: type **Fecha de corte** (DD/MM/AAAA, e.g. today) → quantity, average cost and value per product and branch, **Descargar CSV** and **Imprimir**. The total agrees with **Inventario** in the ledger (Q30,772.75 on the load date, §1.3), and the card **Contra contabilidad** under the table shows it: its tag reads **Cuadra** when, account by account, the book's value equals the ledger balance at the cut date; **No cuadra** when it does not (a table by **Cuenta de inventario** with **Según el libro**, **Según contabilidad** and **Diferencia**; its (i) names the usual causes: a purchase recorded in a later month than its invoice, a manual entry on the account, an opening balance outside an opening load); or **No se puede confirmar** when some product with stock has no inventory account (the card says how many and for how much, and leaves them out). It never blocks anything. With a branch or a search typed the card says «La comparación con la contabilidad necesita el libro completo…»: clear them. The CSV carries the same comparison. Not rehearsed on the story's load: it should read **Cuadra** on the load date; if it says otherwise, read the difference aloud rather than hide it.
- **Carga inicial** (menu **Carga inicial de inventario**; slice 12f, written from the code, not rehearsed): the three loads of the story, `INI-2026-000001..3`, one per branch 0201, 0301 and 0401, dated 02/01/2026, recorded by `logistica@` against `311010101 Socios`, each with its AP entry. Open one: its lines with the unit cost, the entry (a link for who reads the journal) and **Anular carga**, disabled for `logistica@` «Usted registró esta carga…» (BR-APR-007). Live, as `logistica@`: **Nueva carga** with the good created in §16.3 at any branch (a good that already moved at the branch is refused, «ya tiene movimientos en esa sucursal»), or **Elegir archivo CSV** with an unknown code to show the row marked before anything is sent. `admin@` voids a load with a reason: the entry is reversed with an RV on the cut date and the kardex shows **Anulación de carga inicial**. Voiding one of the story's loads changes Inventario and Socios above.

### 16.2 The catalogue: classes and families
**Clases y familias** (menu **Inventarios de mercadería**) is the one tree every item hangs from. The load seeds the prototype's five classes (`AB` Abarrotes, `SO` Souvenirs, `RE` Repuestos y llantas, `IN` Insumos y otros, `SV` Servicios) with their families (`AB/BEB` Bebidas, `AB/SNK` Golosinas y snacks, `AB/DES` Despensa…), 164 nodes in all with the subfamilies (slice 12g, §1.3).

1. Click the class **AB Abarrotes**: its families open below it, each with its item count ("1 artículo"). Click the family **Bebidas**: the card shows the path `AB/BEB` and the accounts it applies, each tagged **Heredada** (the family takes the class's inventory account `113010201`, cost account `511010101`, sales account `411010101` and business line `05`).
2. **Desplegar todo**: under `SO` the family `SO/PRO` Promocionales shows **Inactivo** (an inactive node is not offered to new items).
3. Create one live, as `logistica@`: **Nueva clase** → Código `BEB2` (typed in lowercase it turns to capitals), Nombre `Bebidas especiales` → **Crear** (toast "Se creó la clase."); then **Nueva familia** inside it → Código `JUG`, Nombre `Jugos` → "Se creó la familia." Rename or deactivate a node with **Editar** / **Desactivar** (the code never changes).
4. The accounts of a class are shown and edited only by `admin@` (the form's section **Cuentas y línea de negocio** does not exist for `logistica@`): naming them is what steers every posting, so it is a separate permission.

**Say:** "Which accounts each class takes is the accountant's decision. The demo loads the prototype's values; they are marked provisional until she confirms them." Naming an account on a class closes it to other uses: it no longer takes bank movements or expense lines.

### 16.3 Create a product (logistics manager)
As `logistica@`: **Artículos / Productos → Nuevo producto**.

| Field | Type |
|---|---|
| Clase | pick the family `AB/BEB` (the hint under Código changes to "Puede dejarlo en blanco: se generará al crear, AB-BEB-NNNNN") |
| Código | leave it blank: the system generates it from the family, `AB-BEB-00001` (a typed code is also allowed: uppercase letters, digits, `.` `-` `_`) |
| Tipo | *Producto* |
| Nombre* | `Jugo de naranja 330 ml` |
| Unidad de medida* | `unidad` |
| Existencia mínima | `10` |
| Origen | *Importado* |
| Proveedor principal | `Distribuidora La Económica, S.A.` (only active suppliers are offered) |
| Cobertura deseada | `30` (days of sales the stock should cover) |
| Presentación de compra | *Caja* (the options are *Unidad*, *Docena*, *Caja*, *Paquete*; slice 12c) |
| Unidades por presentación | `24` (shown when the presentation is not *Unidad*: «Unidades que trae cada presentación (1 a 100 000). Las líneas de compra la copian al guardarse.») |
| Uso | leave **Disponible para compras** and **Disponible para ventas** on; **Consumo interno** off |

→ **Crear** ("Se creó el producto."). The page shows the generated code, the class `AB/BEB Bebidas`, **Importado**, the supplier, "30 días", **Compras, Ventas** and the presentation ("Caja de 24 unidades"). A new product has no stock (stock enters through invoices or transfers). It is bought by the box: an order line for it is priced per box (**Precio por presentación (IVA incluido)**, §7.1), and stock is kept in units.

**Prices (slice 12d):** `logistica@` no longer sees **Precios por volumen** in the form: setting prices needs `sale_price.update`, which only `finanzas@` and `admin@` hold. The new product starts at "Sin precio"; price it afterwards in **Fijación de precios** (§16b), or create the product as `admin@`, whose form still shows **Precios por volumen** (row 1 "Desde 0" → `5.00`; **Agregar precio por volumen** → Desde `24`, `4.50`).

- Switch **Tipo** to *Servicio* before saving: the minimum, the inventory and cost accounts and **Disponible para compras** disappear (a service never moves stock and is never bought). The kind can be changed later only while the item has no history (no movement, order, invoice or sale); after that the dialog says "El tipo ya no se puede cambiar…".
- The product's **Categoría** field is still there but optional: the class is the real grouping now.

### 16.4 The item card: accounts, uses and purchases
1. On `AB-001`, **Cuentas que se aplican** lists inventory account `113010201`, cost `511010101` and sales `411010101`, each tagged with where it comes from (**De la clase** or **Cuenta del sistema**), and the inventory account tagged **Fijada**: the first stock movement fixed it, so it never changes afterwards. In **Editar**, that picker is disabled with "Fijada por sus movimientos de inventario: ya no cambia."
2. On the product you just created (no movements yet), as `logistica@`: **Editar** → change **Clase** to `SO/GOR`. The accounts change to the Souvenirs class's (`113010101` for inventory) and the code does not (a code never changes). Cancel or set it back.
3. **Compras** on `AB-001` (one invoice after the load; `AB-002`, `AB-003` and `AB-004` have six each, `AB-005` none): the invoices that bought it, with date, invoice, supplier and the unit cost without IVA. Click an invoice number: it opens that supplier invoice (§8), whose **Volver a …** button returns to the item. This is the history the buyer reads before ordering again.
4. **The uses are enforced.** Edit a product and switch **Disponible para ventas** off: it is no longer offered in the sale and counter pickers (type its code: no option); switch it back on. Same for **Disponible para compras** on purchase orders and invoices. Say: "A product that is not for sale cannot reach an invoice: the server refuses it as well as the picker."
5. Purchases and sales post to the item's own accounts and business line: open the entry of a supplier invoice or a sale (§5.2) and look at the inventory, cost and sales lines: they carry the account of the item's class and its business line `05` (every inventory, cost, sales and IVA line of the story's documents carries it). For the demo's *Abarrotes* items these are the same accounts as before the catalogue existed, so no balance in §1.3 changed; the difference shows when a class names other accounts (`SO`, `RE`, `IN`).

### 16.5 A product's photo
Optional: it is not needed to buy, sell or invoice. As `logistica@`: open a product (the one from §16.3) → the photo card says **Sin foto** → **Agregar foto** → choose `docs/demo/out/foto-ejemplo.png` (JPG, PNG or WebP up to 10 MB; a blue and gold sample the script wrote) → the dialog shows "Así se verá la miniatura. La foto se guarda completa." → **Guardar foto** ("Foto guardada."). The thumbnail appears on the card and in the product list; click it to see the full photo (**Cerrar**). **Cambiar foto** replaces it; **Quitar foto** asks "¿Quitar la fotografía de …?" and then shows **Sin foto** again.

**Say:** "Photos live in the company's own file store (S3 in production). The browser uploads straight to it through a short-lived link, and the server reads the file back before accepting it."
**Expect:** if the file store is not running locally, saving says "La foto no se pudo enviar al almacenamiento. Intente de nuevo." (§22).

### 16.6 Transfer between branches (two people)
1. As `compras@`: **Traslados entre sucursales → Nuevo traslado**: the page «Nuevo traslado» («La existencia se mueve cuando otra persona autoriza el traslado, todas las líneas juntas.») → **Sucursal de origen** `0101`, **Sucursal de destino** `0201` (they must differ: «Origen y destino deben ser distintos.») and the table of lines: **Producto** `AB-002 Risitos queso 45 g`, **Cantidad** `20`; the column **Existencia en el origen** shows what 0101 holds as soon as the product is picked. **Agregar línea** adds another product (1 to 100 lines, each product once: «Este producto ya está en otra línea.»; the × removes a line): add a second product that 0101 holds, whose stock you read in that column, to show that one request moves several → **Solicitar**. (Do not use `AB-005`: after the story's sales only about 12 units are left at 0101, and a quantity of 20 stops on its line: «Supera la existencia disponible en el origen (…).» If the stock changed while the form was open, the request says «La existencia en el origen cambió: de AB-005 hay … disponibles.»; one short line refuses all the lines.) Toast "Se solicitó el traslado TRA-2026-00000N." and the transfer's own page opens: «Traslado TRA-…» ("De 0101 … a 0201 …, solicitado el …"), state **Pendiente**, the cards **Datos del traslado** and **Autorización** (steps **Solicitud** and **Autorización**, "Esperando a quien autoriza") and the table **Líneas del traslado**; the stock has not moved yet. **Volver a Traslados** returns to the list: one row per transfer, with the first product and "y N más" when it has more.
2. Show the control: `compras@` has no **Autorizar** or **Rechazar**, in the list or on the page; request a transfer as `admin@`: in the list its row shows «Usted lo registró: debe decidirlo otra persona» in place of the buttons, and on the transfer's page both buttons are disabled with «Usted solicitó este traslado».
3. As `logistica@`: **Por atender** lists «Traslados por autorizar» (or go straight to **Traslados entre sucursales**) → **Autorizar** on the row or on the transfer's page → the confirmation «¿Autorizar el traslado TRA-…?» names the lines and says it moves them at the origin's average cost → **Autorizar** (toast "Se autorizó el traslado TRA-…"). State **Completado**; the page adds **Trasladado el** and, for who sees costs, each line's **Valor** and the total **Valor trasladado**; **Existencias** shows 20 more of `AB-002` at 0201 and 20 fewer at 0101. **Rechazar** asks **Motivo del rechazo** and decides all the lines at once: the page then says «Rechazado por … el …. Motivo: …». (The story already holds one **Completado** transfer, `TRA-2026-000001`, 30 × AB-003 from 0101 to 0301: open it to show a finished one; it leaves nothing to authorise.)

**Expect:** a transfer posts nothing to the ledger, however many lines it has; the total inventory value does not change, only where it sits.

---


### 16.7 Stock adjustments (slice 17-adj)
**Where:** **Inventarios de mercadería → Ajustes de inventario**, and the line "Ajustes de inventario por autorizar" in **Por atender**.

**Say:** "Stock that leaves or enters for a reason other than a purchase or a sale, damage, a count, a supplier's exchange, internal consumption, is requested by one person and approved by another. Only the approval moves the stock and posts the entry, at the branch's average cost."

1. As `logistica@`: the list opens with the cards **Entradas**, **Salidas**, **Por aprobar** and **Todos** (each counts and filters the table; press it again to clear) and shows `AJI-2026-000001` *Aplicado* (*Producto dañado*, Quetzaltenango, 3 × AB-003, notes "Cajas mojadas en bodega") and `AJI-2026-000002` *Pendiente* (*Cambio con proveedor*, La Económica). Open the applied one: its lines with the average cost, the requester (`compras@`), the approver and its entry `AJ-2026-000002` (Q18.59: *Inventario* credited, `612010160`, provisional, debited).
2. Open `AJI-2026-000002`: one line **Salida** (2 × AB-004) and one **Entrada** (2 × AB-003), the direction shown per line because the reason is a supplier change. **Aprobar** opens the dialog with the value of the entry line (the entry's value is typed; an exit's is the average cost): toast "Se aprobó el ajuste. Partida AJ-2026-000004." (the next number of the series AJ, shared with the manual adjustments) Or **Rechazar** with a reason ("Se rechazó el ajuste.").
3. As `compras@`: **Nuevo ajuste** (branch, reason and its extra, lines); **Solicitar**. The requester never decides its own (in the list a reason line, «Usted lo registró: debe decidirlo otra persona», replaces the buttons; on the adjustment's page they are disabled with «Usted solicitó este ajuste»); an exit above the branch's stock is refused ("No hay existencia suficiente de …").

**Note:** there is no void: a mistaken adjustment is corrected by another adjustment the other way.

## 16b. Prices and the supervisor (slice 12d; written from the code)

**Say:** "Each branch can have its own list price. The finance manager sets it, with a reason, and every change stays in a history. Associates of the company pay a little less at the till, by themselves. And a seller who sells below or above the list price, or gives a discount, needs a supervisor to authorise it right there, on the seller's screen, with the supervisor's own credentials."

**Where:** **Side menu → Fijación de precios** (the group's entries **Modificar precios** (T-PRICE, §16d), **Cédula de fijación** (the break-even sheet, §16d), **Historial de precios**, **Lista de venta** and **Rentabilidad ABC** (§16d) open tabs of one page «Fijación de precios», and **Descuentos por segmento** is its own page, §16b.5; this section uses the page's first three tabs: **Lista de venta**, **Márgenes de venta**, **Historial de precios**) and **Ventas y Facturación → Cambios de precio**. Everyone with products reads the lists and the history; **Márgenes de venta** needs cost access (`logistica@`, `contador@`, `finanzas@`, `auditor@`, `admin@`); setting a price needs `finanzas@` or `admin@`.

### 16b.1 Branch prices (finance manager)
1. As `finanzas@`: **Fijación de precios → Lista de venta**. Pick the **Sucursal** `0101`. The table lists each product for sale with **Precio de lista**, **Precio vigente por** (*Precio de la sucursal* when the branch has its own price, *Escala por volumen* when the tier prices apply; "Con precios por volumen") and **Precio de tienda** (the list price less the highest of the *Socio* and *Empleado* rates); the last two heads carry an (i) that explains them. `AB-009` shows Q32.50, *Precio de la sucursal*: the price the load set.
2. On a row, its actions menu → **Fijar precio** → «Fijar precio de …»: **Nuevo precio (con IVA)** (it «Sustituye a los precios por volumen en esta sucursal.») and **Motivo del cambio** (it stays in the history) → **Guardar**. Toast "Precio actualizado." **Quitar el precio de la sucursal** returns the branch to the base and tier prices.
3. **The cost guard:** type a price whose store price, without IVA, falls below the product's average cost at the branch: the dialog shows «Sucursales por debajo del costo» (price, store price without IVA) and asks "El precio de tienda queda por debajo del costo promedio. ¿Guardar de todos modos?"; **Guardar de todos modos** saves it ("Precio actualizado por debajo del costo promedio.") and the history marks it *Bajo el costo*. A good's price is set only by someone who sees its cost.
4. **Precios por volumen** in the same row menu changes the base and tier prices (applied at every branch without its own price).
5. The discount of each customer segment is not set here any more: it has its own page, **Fijación de precios → Descuentos por segmento** (§16b.5; the page's button of the same name leads there too).
6. **Márgenes de venta**: per product at the branch, list price, store price, **Costo promedio**, **Margen público** and **Margen de tienda**.
7. **Historial de precios**: every change with **Anterior**, **Nuevo**, **Costo promedio entonces**, **Usuario** and **Motivo**. After the load it has 4 rows: the three seeded branch prices and `AB-009` at 0101 by `finanzas@` (*Precio de temporada en la sucursal Zona 12*). Filter **Sucursal o lista**, **Desde**, **Hasta**.

### 16b.2 The segment discount at the till
Since T-PRICE stage 5 the discount belongs to the customer's **segment** (*Socio*, *Empleado*, *Institucional*), on every sale, at the counter or in **Nueva factura**; *Público* and a customer still *Anterior* get none, and an institutional customer is not offered at the till.
- **Show the loaded ones:** open `VTA-2026-000014` (Escuintla, in `CAJ-2026-000003`): *Lucía Morales Ejemplo*, 3 × AB-001, **Descuento de socio (5 %)** Q0.68, total Q12.82; `VTA-2026-000016` (*Jorge Castillo Ejemplo*), **Descuento de empleado (10 %)**; `VTA-2026-000017` (*Fundación Educativa Maya*), **Descuento institucional (3 %)**; and `VTA-2026-000015`, the same *Socio* on credit.
- **Live** (as `cajero@`, with an open session, §12.1): in **Punto de venta** pick *Lucía Morales Ejemplo* and add products: the ticket shows **Ahorro socio (5 %)**. A sale with a segment discount takes no other discount («No admite otro descuento.»). A *Socio*'s credit sale at the till counts in that cashier's session.

### 16b.5 Discounts by segment (finance manager)
As `finanzas@`: **Fijación de precios → Descuentos por segmento**. One row per segment (**Segmento**, **Tasa**, **Dónde se aplica**: *Socio*, *Empleado*, *Institucional*), each with **Cambiar tasa** for who may set it (the dialog «Tasa de …» asks **Tasa del segmento (%)** and **Motivo del cambio**), and below it the **Historial de cambios** (**Fecha**, **Segmento**, **Antes**, **Después**, **Quién**, **Motivo**). The seed's rates are *Socio* 5 %, *Empleado* 0 and *Institucional* 0; the load raised the other two to 10 % and 3 %. "El descuento de cada segmento se aplica a las próximas facturas; una venta ya emitida conserva el que tenía." The store price of the lists uses the higher of *Socio* and *Empleado*. Only `finanzas@` and `admin@` change a rate; leave them as loaded.

### 16b.3 A price off the list: the supervisor's co-signature
1. As `ventas@`: **Nueva factura** (§10.1), a line `AB-001` × `24`; change **Precio unitario (IVA incluido)** from Q4.00 to `3.75`. The line says "Precio de lista Q 4.00: requiere autorización del supervisor".
2. **Emitir factura** → the dialog **Autorización del supervisor** («El supervisor escribe su correo, su contraseña y el motivo. La contraseña no se guarda en esta pantalla.») with the line («Línea 1 · AB-001 …: Q 3.75 (lista Q 4.00)»). The supervisor, `supervisor@` (or `finanzas@`), types **Correo del supervisor**, their own **Contraseña** (the demo password, §1.2) and **Motivo** `Cliente frecuente, pedido grande` → **Autorizar**. Then the sale is issued as in §10.1, and its page shows "Autorizado por … el …: …".
3. A manual **Descuento (Q)** on the sale asks the same, once for the whole sale. At the counter, **Cambiar precio de …** on a ticket line opens the same dialog with **Precio nuevo (con IVA)**.
4. As `finanzas@` (or `supervisor@`, `comercial@`, `auditor@`, `admin@`): **Ventas y Facturación → Cambios de precio** lists every line sold off its list price and every manual discount: **Factura**, **Precio de lista**, **Vendido a**, **Vendedor**, **Autorizó**, **Motivo**; filters **Sucursal**, **Tipo** (*Precio de línea*, *Descuento manual*), **Desde**, **Hasta**. After the load it is empty ("Sin cambios de precio") until you do step 2.

**The controls:** the seller cannot authorise their own price, even holding the permission; the co-signature is good for that line, those values and that sale only; repeated wrong passwords lock the pair for some minutes ("Demasiados intentos fallidos con este supervisor desde su usuario…"), and these limits are the co-signature's own: they never touch the supervisor's sign-in. Every attempt is in the audit log.

---

## 16c. Fixed assets (slice 19a; written from the code)

**Say:** "The fixed assets the company already owned are loaded once, with the depreciation they already carry, and the register is checked against the ledger at any date. Each month's depreciation posts one entry, and a transfer, a write-off or a sale moves or takes out the asset with its own approval."

**Where:** **Side menu → Activos Fijos → Maestro de activos fijos | Activos por ubicación | Libro de activos fijos | Depreciación | Traslados, bajas y ventas**. `contador@` and `admin@` load, change and void; `finanzas@`, `logistica@` and `auditor@` read.

1. As `contador@`: **Maestro de activos fijos**, three tabs. **Activos**: the assets with **Costo capitalizado**, **Depreciación acumulada** and **Valor en libros** (the three of the opening and, from the story, the two laptops `AF-2026-000004` *Baja* and `AF-2026-000005` *Vendido*, origin *Factura de proveedor*); filters by class and **Activos / Anulados / Todos** (which of the five each filter shows was not read). **Clases y tasas**: the card **Parámetros de depreciación** lists the 9 classes (*Inmuebles* 5 %, *Mobiliario y equipo* 20 %, *Equipo de computación* 33.33 %, *Herramientas* 25 %, *Vehículos* 20 %, …) with **Tasa anual**, **Cuenta de activo**, **Cuenta de depreciación acumulada** and **Cuenta de gasto por depreciación** («…provisionales hasta que el contador las confirme; no se cambian desde aquí.»). **Por completar** (its label carries the count that waits): the assets a supplier invoice created, each with **Completar** (branch, cost centre and start month); they do not depreciate until completed.
2. **Activos por ubicación**: the same assets by branch and cost centre (the pick-up and the server at 0101, the desks at 0201).
3. Open `AF-2026-000001` *Pick-up Toyota Hilux 2023*: **Datos**, **Valores** (cost Q285,000.00; accumulated Q204,250.00 and book value Q80,750.00 on the load date: the Q156,750.00 it carried at the opening plus ten months of depreciation), **Cuentas de su clase**, origin *Carga inicial*, and **Depreciación mensual** (one line per month from January to October, generated by the demo data before those months closed; the accumulated figure grows with them). **Editar** changes the description, serial and custodian, and, while nothing has been depreciated (never, on the three seeded assets since slice 13b: their depreciation from January freezes them), the class, the rate (never above its class's), the amounts and the months; never the code, the branch or the cost centre (a transfer changes them: **Traslados, bajas y ventas**, `MAF-2026-000001` moved this pick-up to Quetzaltenango). **Editar** on a seeded asset's cost or class makes the book differ from the ledger: change only its custodian.
4. **Libro de activos fijos**: **Fecha** today. Per class the assets and «Subtotal de la clase», then **Según contabilidad** and **Diferencia**: *Vehículos*, *Equipo de computación* and *Mobiliario y equipo* read **Cuadra** (the opening entry carries Q345,500.00 and Q181,447.86, and the ten depreciation entries bring the accumulated to Q243,696.66: no difference). **Descargar CSV**.
5. **Carga inicial** (`contador@`, `admin@`): **Descargar plantilla** → fill the CSV (one row per asset: clase, descripcion, fecha_adquisicion, costo, depreciacion_acumulada, depreciado_hasta, mes_inicio, sucursal, centro_costo, …) → **Archivo CSV** → the preview «Vista previa de la carga» marks each row *Lista* or its problem → **Cargar** ("Se cargaron N activos."). **It posts no entry**: the ledger receives opening balances through the opening entry. So a loaded test asset makes the book read **Difiere** for its class.
6. **Anular**, on the asset's page, an asset loaded by mistake, and by someone other than who loaded it (`contador@`, who loaded it, sees the button disabled with «Usted lo cargó: debe anularlo otra persona.»; `admin@` voids it) (**Motivo de la anulación**): "El activo sale del maestro, del libro y de la depreciación." It cannot be undone. Use it on the test asset of step 5 (the book then reads **Cuadra** again), **never on the three seeded ones**, or the book will differ from the ledger for the rest of the demo.

**Show a person's view:** as `logistica@` the book has no ledger side: "La comparación con los saldos contables requiere el permiso de consultar reportes."

**Also built and loaded by the story:** **Depreciación** (the ten monthly runs, entries `DEP`; November and December wait), **Traslados, bajas y ventas** (`MAF-2026-000001..3`: the transfer, the write-off and the sale; `BAJ-2026-000001/2`) and an asset recorded from a supplier invoice (the two laptops, from `CMP-2026-000016` and `…000017`, origin *Factura de proveedor*). These screens are written from the code and the API.

---

## 16d. The pricing workbench (T-PRICE; written from the code, not rehearsed)

**Say:** "Prices are not typed one by one any more. The finance manager asks for a margin over the cost, the average cost of the branch or the last net purchase, and sees the price it gives. A colour tells at a glance which items sell below the margin the company wants. A whole family can be repriced at once, with one reason and one number for the change, all or nothing. And the same screen answers which families and which items earn the money."

**Where:** **Fijación de precios**, the same page as §16b, now with eight tabs: **Lista de venta**, **Márgenes de venta**, **Historial de precios**, **Modificar precios** (to set prices: `finanzas@`, `admin@`), **Márgenes por familia** and **Rentabilidad ABC** (with reports: `contador@`, `finanzas@`, `auditor@`, `admin@`), **Cédula de fijación** and **Semáforo de márgenes**. In the side menu, *Modificar precios*, *Cédula de fijación*, *Historial de precios*, *Lista de venta* and *Rentabilidad ABC* open their tabs.

### 16d.1 A price from a margin (finance manager)
1. As `finanzas@`: **Márgenes de venta**, branch `0101`. Each good shows its **Semáforo** (red, yellow, green) by its public margin over the branch's average cost, its **Última compra neta** and the **Margen s/ última compra**.
2. **Fijar precio** in a row's actions menu on **Lista de venta** → **Cómo fijar el precio**: *Calcular con un margen sobre el costo*; **Costo base**: *Costo promedio de la sucursal* or *Última compra neta*; **Margen objetivo (%)** `30` → the dialog shows "Precio con IVA que resulta: Q …". **Motivo del cambio** → **Guardar**. A product never bought has no last purchase: the dialog says so and the price is typed instead. The history keeps the method, the margin and the cost it used.
3. **Precios por volumen** offers the same margin for the base price.

### 16d.2 The margin lights
**Semáforo de márgenes**: the company's rule and one per class, family or subfamily (*Regla propia*, *Regla de la empresa* or *Regla predeterminada (20 % / 30 %)*). **Editar regla** → **Inicio del amarillo (%)**, **Inicio del verde (%)** and a reason; **Usar regla superior** clears a node's own rule. Every change stays in **Cambios de las reglas**.

### 16d.3 Change many prices at once
1. As `finanzas@`: **Modificar precios**. **Lista**: *Precio base (todas las sucursales sin precio propio)* or a branch; **Clase, familia o subfamilia**, or a search; the method (a typed price or a margin over a cost base) → **Ver propuesta**: each item with **Precio actual**, **Precio nuevo**, **Ganancia por unidad** and **Margen**; a line without the cost base says *Sin ese costo base* and is left out.
2. Mark the lines, type the reason → **Publicar precios (n)** → "Lote MP-2026-00000N publicado: n precios cambiados." Up to 500 items, all or nothing; a line whose store price falls below the average cost needs **Confirmo publicar los precios bajo el costo**. The batch's lines join **Historial de precios** under its number.
3. **After the load:** `scripts/demo-data.py` publishes one batch at Escuintla (0201): 30 % over the last net purchase of the Abarrotes goods that were bought and whose price changes (its number is in the script's summary).

### 16d.4 The reports and the break-even sheet
- **Márgenes por familia** (`contador@` or `finanzas@`): the range's live sales by family, with **Ventas netas**, **Costo**, **Ganancia** and **Margen**; the goods on a class alone and those on no family have rows of their own. A **Margen objetivo (%)** shows the sales the family would have needed at it; **Revisar artículos** opens *Modificar precios* on that family. **Descargar CSV**, **Imprimir**.
- **Rentabilidad ABC**: **Agrupar por** *Artículo*, *Clase*, *Familia*, *Línea de negocio* or *Proveedor principal* (the last with supplier access); each group's gain, its **Participación** and **Acumulado**, and its **Clase ABC** (A, B, C, *Pérdida*, *Sin aporte*, *Sin costo*). The credit notes of the range are netted from the sales and the cost by the note's own date; a line under the filters says sales count by their document's date, so a sale registered or voided in a later month can differ from the books.
- **Cédula de fijación**: type the period's fixed costs, the variable cost per unit and a price → the units and the sales that cover the fixed costs. Nothing is saved; print it.

### 16d.5 The till when a list price moves
At the counter (§12.1), if the finance manager changes a list price while a ticket is open, **Emitir factura** is refused once; the counter reads the whole ticket again at today's prices and says "El precio de lista cambió. Revise el nuevo total antes de cobrar. Total anterior: Q …; nuevo total: Q …". The next **Emitir factura** asks «¿Cobrar el nuevo total?» → **Cobrar nuevo total**. A line with a supervisor's co-signature keeps its price.

### 16d.6 An entry's lines grouped by account
On any journal entry's page (§5), **Agrupar por cuenta** sums the lines of the same account, side, dimensions and partner ("n líneas agrupadas"), on screen and in the print. The stored lines do not change; turn it off to see each one.

### 16d.7 The practice company
**Empresa de práctica** is a fourth demo company for practising the till and the prices away from the real books: the first company's eight products with their stock and prices, its branches and catalogue, and its own people: `cajero4@` (cashier), `supervisor4@` (co-signs a price off the list) and `precios4@` (sets prices), same password (§1.2). After the load it has one cash sale by `cajero4@` at 0101 in an open session (§1.3). Nothing done there touches Empresa Demo. A practice company in production is created at go-live, not from these seeds.

---

## 17. Books, statements and reports (Reportería)

**Say:** "Everything is read from the posted entries, so the reports always agree with the journal. Voided entries and their reversals both appear, so the books still net to zero. Statements are marked *Preliminar* until the accountant reviews them."

**Where:** **Side menu → Reportería** (the two books, *Libro diario* and *Libro mayor*, also sit under **Finanzas y Contabilidad**; every financial statement is only in Reportería), as `contador@`, `finanzas@`, `tesoreria@` or `auditor@` (or `admin@`). Reportería lists eleven entries, each named as its page is titled (*Libro diario, Libro mayor, Libro de compras, Libro de ventas, Balance general, Estado de resultados, Balanza de comprobación, Estado de cambios en el patrimonio, Estado de flujo de efectivo* (§17c), *Resultado por región* and *Rentabilidad por línea de negocio*; read from the code, not looked at on screen); the budgets have their own group, **Presupuestos** (§17b); **Junta directiva** is under Dashboards, **Centro de control** and **Bitácora de auditoría** under Auditoría y Control. The old names (*Balance de comprobación*, *Mayor general*) are still found by the rail's search. A link from a report to an entry or a document opens it with **Volver a** and the report's name. The printed books and statements carry the company's legal name and NIT in their header (§19b). Filters live in the URL, so you can bookmark a view. Most reports have **Descargar CSV** and **Imprimir**; **Junta directiva** and **Centro de control** have only **Imprimir**.

| Entry | Use in the demo |
|---|---|
| **Balanza de comprobación** | **Período** *Del año a la fecha* (the default: **Desde** 01/01/2026, **Hasta** today), **Nivel** 4, **Detalle** *Con saldo o movimiento* (*Todas las cuentas* adds the idle accounts). Debit and credit totals equal; if they did not balance the screen would warn. **Período** also offers *Este mes* and each month of the year, and the two dates take any days of one year (a range over two years is refused on the screen). A posting account's name opens its *Libro mayor* for the same dates |
| **Libro diario** | The page opens on the current month; set **Desde** to the first of last month: every entry with its lines and "Sumas iguales"; *Anulada* and *Reversión de …* tags |
| **Libro mayor** | **Alcance** *Una cuenta*, **Cuenta** `111020101` (Banco Industrial): opening balance, each movement with a link to its entry, running balance (positive = debit). Then **Alcance** *Rango de cuentas*, **Desde el código** `111`, **Hasta el código** `112`: a block per account under cash and banks, each with «Saldo anterior», its lines and «Totales · saldo final» (a block cut by a page goes on as «(continuación) · saldo trasladado»; **Cargar más** for the next page). A grouping code takes its subaccounts. *Todas las cuentas* gives the whole ledger and *Con saldo o movimiento* leaves out the idle accounts; for a long range use **Descargar CSV** (printing refuses a ledger too large and says to narrow the dates or the codes) |
| **Estado de resultados** | Revenue, costs and expenses of the period, ending in **Resultado antes de ISR**; marked **Preliminar** (its ⓘ says the accountant has not reviewed it). ISR is not calculated. Each named row is followed by its own accounts. **Comparar con** shows by default the same months a year earlier, which read «Sin datos» on the demo (nothing was posted in 2025); choose *Otro período* and, for example, **Desde el mes** *Enero* to **Hasta el mes** *Junio* with the statement on *Julio* to *Noviembre*: the columns Comparativo, Variación and Var. % (empty on a zero base; when the comparison period holds no data only Comparativo shows, «Sin datos»). *Sin comparativo* removes them |
| **Balance general** | **Al cierre de** the current month: assets vs liabilities plus equity, with a warning if they differ. **Comparar con** defaults to December of the year before («Sin datos» on the demo); *Otro mes*, e.g. *Junio*, shows each line at both cuts with its variation |
| **Estado de cambios en el patrimonio** | Opening equity, movements, result, closing equity |
| **Libro de compras** | The default month is the current one and may be empty ("Sin compras en el período."): pick **Noviembre** to see the history. Columns: Fecha, Tipo Doc., Serie, Número, Interno, NIT, Proveedor, No genera crédito (with an ⓘ saying which VAT earns no tax credit), Peq. contrib., Compras, Servicios, IVA, Total; footer «TOTALES · n DOCUMENTOS». Invoices recorded before the DTE type existed would carry an asterisk "Tipo de DTE inferido"; none do on the demo data. An invoice waiting for its differences is not in the book until it posts |
| **Libro de ventas** | See §10.4 |
| **Resultado por región** | Filters **Dimensión**, **Año**, **Desde el mes**, **Hasta el mes**. The chart «Resultado por región» (bars of each row's result; **Ver tabla**) and the table (Ingresos, % participación, Costos, Gastos, Financieros, Resultado antes de ISR, **Sin asignar**, Total). The history is split by region (Metropolitana about 47 %, Sur about 29 %, Occidente about 14 %, the rest Nororiente). The **Dimensión** picker also gives the branch, cost-centre, business-line and project views. Expenses without a region land in **Sin asignar**; there are no projects until you create one (§4) |
| **Rentabilidad por línea de negocio** (a board, §18) | The matrix of the business lines (Abarrotes, Mensajería, Transporte, plus **Sin asignar**) with **Ejercicio** and **Período** (the boards' filter), **Línea de negocio** and **Ver cuentas contables**; **Descargar CSV** |
| **Junta directiva** (Dashboards) | See §18 |
| **Centro de control** (Auditoría y Control) | See §18 |

Figures to point at (on the load date): the balances and the result of §1.3 (rows *Balances* and *Results to date*); Socios holds the fixed assets' net value of the opening entry. The fixed assets' accounts (`121010102`, `121010103`, `121010108` and their accumulated depreciation) agree with the asset book (§16c).

---

## 17b. Budgets (slice 18c; written from the code, not rehearsed)

**Say:** "The budget is one annual amount per income, cost or expense account, with its twelve months. It is kept in versions: the accountant prepares one, another person approves it, and a change is a new version that replaces it only once approved. The first approved version stays visible as the original."

**Where:** **Side menu → Presupuestos → Presupuestos** (`budget.read`: `contador@`, `finanzas@`, `auditor@`, `admin@`). The group *Presupuestos* has, under *Preparación*, **Presupuestos**, **Simulación de presupuesto** and **Aprobación de presupuesto** and, under *Después de la aprobación*, **Presupuesto vigente**, **Ampliaciones o disminuciones**, **Control presupuestario**, **Reservas y compromisos** and **Ejecución y alertas** (read from the code, not looked at on screen).

1. As `finanzas@`: **Por atender → Presupuestos por aprobar** opens **Presupuestos** on 2026 with the filter *En aprobación*. The header reads **Vigente: Versión 1**; the list shows *Versión 2 · En aprobación · Basada en Versión 1 · Mayor demanda de mensajería en diciembre*.
2. Open *Versión 2*: the grid by section (*Ventas netas*, *Costo de ventas*, *Gastos de operación*), **Anual**, **Ene … Dic** and **Original anual** (version 1's). A version made as a modification is compared with the one it was copied from: the note «Comparado con la versión 1, de la que se copió esta.», the column «Diferencia vs. versión 1», each changed month with «antes Q…» and the switch **Solo cambios**. `411020105` reads Q110,000.00 against Q100,000.00, December carrying the Q10,000.00. Months whose period is closed would show a lock and keep version 1's amount (BR-REP-018).
3. **Aprobar** → confirm: *Versión 2* is *Aprobada* and **Vigente**; *Versión 1* reads *Reemplazada* and stays the **Original**.
4. Segregation: as `admin@` (who holds both `budget.prepare` and `budget.approve`) open a new modification (**Modificar presupuesto**, with a reason), change an open month, **Guardar**, **Enviar a aprobación**: **Aprobar** and **Rechazar** show disabled with *Usted envió esta versión…*. As `finanzas@` the same version can be approved. (`contador@` holds no `budget.approve`, so sees no decision buttons at all.)
5. Guards on the grid: type a month so the twelve no longer add up to **Anual** and **Guardar**: the line is marked (*Los meses suman Q… y el monto anual es Q…*) and nothing is saved. **Repartir en partes iguales** fixes it (December takes the rest).
6. The account card: **Finanzas y Contabilidad → Plan de cuentas**, account `411020105`: *Presupuesto anual 2026: Q… (versión n)* and **Ver en Presupuestos**. Read only: the amount changes only through a version.
7. **The 2027 draft and the reservation** (loaded by the story; read back through the API, not looked at on screen). **Presupuestos → Presupuestos**, year **2027**: *Versión 1 · Borrador*, nine lines, annual Q1,022,155.68, prepared by `contador@` from 2026's actual plus 5 %. **Presupuestos → Simulación de presupuesto** shows that +5 % over 2026's actual. Live (not tried): `contador@` **Enviar a aprobación**, then `finanzas@` approves (step 4's rule). **Presupuestos → Reservas y compromisos** lists the reservation of Q12,000.00 on `OC-2026-000002` (December, cost-of-sales cell `511010101`, *Pendiente*): it settles when §8.1 invoices the order.

**CSV and print:** the version's page has **Descargar CSV** and **Imprimir** like any report.

### Budget against actual (slice 18d; written from the code, not rehearsed)

**Say:** "The approved budget is compared with the books account by account and month by month, in the income statement's own sections, so the totals match the statement to the cent."

**Where:** **Side menu → Presupuestos → Ejecución y alertas** (`budget.read` and `report.read`: `contador@`, `finanzas@`, `auditor@`, `admin@`; `tesoreria@` reads the books but not the budget, so the entry is not there).

1. The page opens on 2026, January to the current month, with the tag *Preliminar*: *Versión n en vigor, aprobada el …*, the threshold (*Alerta desde el n % de uso*, set in **Control presupuestario**) and, once step 3 of §17b approved version 2, *Original: versión 1* with the **Original** column beside **Autorizado**. Before that approval only version 1 is in force and the column is not shown. Under the line, the totals of the cost and expense cells (the debit side, the ones that use up budget, as its ⓘ says): **Autorizado**, **Real**, **Comprometido**, **Disponible** and **% usado**, then the count of cells by state (*Sin presupuesto*, *Sobregirado*, *Sin asignación*, *Agotado*, *Alerta*, *Disponible*).
2. The tab **Grupos** (the default) lists the sections (*Ventas netas*, *Costo de ventas*, *Gastos de operación*, *Otros ingresos*, *Partidas financieras*), each with **Autorizado**, **Real**, **Comprometido**, **Disponible**, **% usado** and its **Estado** tag; at the foot *Total costo y gasto* and **Resultado antes de ISR**. The real of each section and the result equal the income statement's to the cent.
3. The tab **Celdas** lists every cell (**Cuenta**, **Centro de costo**, **Línea de negocio**) with **Original** beside **Autorizado**: `411020105` reads Q110,000.00 against Q100,000.00 for the whole year, and with the months set to December alone the Q10,000.00 of version 2 is all that differs. The account's code filters the page to that account (*Cuenta: …*, **Quitar el filtro de cuenta**). **Alertas** lists, month by month, the cells in *Sin presupuesto*, *Sobregirado*, *Agotado* or *Alerta*; **Año anterior** adds **Autorizado 2025** and **Real 2025** beside each cell.
4. Change the months (for instance *Desde* Diciembre, *Hasta* Diciembre): the URL keeps them (`?anio=2026&de=12&a=12`, and `vista=` for the tab). **Descargar CSV** and **Imprimir** (the heading names the company, the year and *PRELIMINAR*).
5. From **Presupuestos**, **Resultados vs. presupuesto** opens «Estado de resultados del presupuesto»: the year's budget as an income statement beside **Real**, **Original** and **Real − presupuesto** (*A favor* or *En contra*), with the card «Meta anual de utilidad».
6. **Junta directiva** (as `finanzas@`): the card **Presupuesto de ventas netas** beside *Ventas netas*, *Resultado operativo* and *Margen operativo*: *Presupuesto anual*, *Ejecución* (the year's net sales over the annual amount), *Ventas netas reales*, *Presupuesto a {mes}* and *Variación a {mes}* with *A favor* or *En contra*, and *Original* while a modification is in force; choose a month in **Período** and the card shows that month's budget alone against that month's net sales (*Presupuesto del mes*). Net sales on both sides: other income counts on neither. As `tesoreria@` the card is not there.
7. **Inicio ejecutivo** and **Junta directiva**, the card *Ventas y resultado por mes*: beside each month's net sales an outlined column of the budgeted net sales, and a dashed line of the budgeted result beside the result's line; **Ver tabla** adds *Presupuesto ventas* and *Presupuesto resultado antes de ISR*. A month cut by the date still shows its whole month's budget. As `tesoreria@` the card draws the actual alone.

---

## 17c. The cash-flow statement and its map (slice 18e; written from the code, not rehearsed)

**Say:** "Where did the cash come from and where did it go, month by month? The cash is Caja y bancos, every account under 111. Each movement is classified by the account on the other side of the entry: that account takes a rubro, and the rubro belongs to an activity (operación, inversión, financiamiento). A transfer between two cash accounts is left out, an opening entry is shown apart, and what no rubro covers is shown apart too, so nothing is hidden. The map is provisional: the accountant reviews it with a-67."

**Where:** **Side menu → Reportería → Estado de flujo de efectivo** (`report.read`: `contador@`, `finanzas@`, `tesoreria@`, `auditor@`, `admin@`), and **Tesorería y Bancos → Rubros de flujo de caja** (the same readers; `contador@`, `finanzas@` and `admin@` also change it, `cash_flow_map.update`). The demo companies come with the rubros of V231 and a default map of the V41 groups (`db/seeds/150_demo_cash_flow_map.sql`).

1. **Estado de flujo de efectivo** opens on 2026, January to the current month, with the tag *Preliminar* and the check *Cuadra con Caja y bancos* (opening plus the month's change equals the books' balance, which the trial balance and *Caja y bancos* of Inicio show to the cent). A column per month and one for the range: *Efectivo al inicio*, the three activities with their rubros, *Sin clasificar* and *Saldos de apertura* when they hold cash, *Aumento (disminución) del efectivo* and *Efectivo al final*. On the load of 2026-12-26 the range January to December closes at **Q86,257.96** (Caja Tienda, Banco Industrial, BAC and Depósitos en tránsito), operating net −Q2,462.62 beside the opening entry's Q85,000.00 (*Saldos de apertura*), and *Sin clasificar* moves Q222,574.50 in and Q218,853.92 out, net Q3,720.58 (open the figure to read the entries behind it), so the three add to the closing and the check shows.
2. **Entradas y salidas** adds under each rubro what came in and what went out, so a payment with a withholding shows gross by line (the supplier's rubro out, the tax's rubro in).
3. Click a figure (a month's cell of an activity, a rubro, *Sin clasificar* or *Saldos de apertura*): the **side panel** lists the month's entries behind it, each with its cash amount and its counterpart lines (the ones that make the figure plain, the others grey), the totals of the figure, **Solo entradas** and **Solo salidas**, **Cargar más** past fifty entries and **Descargar CSV**. The entry's number opens the entry for whoever may read the journal. *Escape* closes the panel.
4. **Sin clasificar**: when cash falls to no rubro the yellow notice says how much and **Abrir el mapa de rubros** opens the map on the accounts that have none. The default map leaves some groups out on purpose (for example *Inventarios*, 113), for the accountant to decide.
5. **Rubros de flujo de caja**, tab **Mapa de cuentas**: the chart as a tree, each account with its own rubro, the one it takes from its group in grey (*heredado de 113*, with an ⓘ saying that an account without its own rubro takes its group's), *Sin clasificar* on the posting accounts with none, and *Efectivo* on group 111, which takes none. As `contador@`: search `113`, **Asignar rubro** on *Inventarios*, choose *Otros compromisos*: its sub-accounts take it. **Quitar** puts it back. The filters **Con rubro propio** and **Sin clasificar** and **Desplegar todo** help on the whole chart.
6. Tab **Rubros**: the catalogue with how many accounts each has; **Nuevo rubro** (a code of capitals, digits and underscore that never changes, a name, an activity) and **Editar** (rename, move to another activity, deactivate: an inactive rubro keeps its accounts and takes no new one). A change of the map or of a rubro's activity restates every statement, past months included, since nothing is stored.
7. **Descargar CSV** and **Imprimir** on the statement: the print is landscape, with the company, the range and *PRELIMINAR*. As `auditor@` or `tesoreria@` the map is read only: no buttons.

**Known limits (say them first):** a payment through payables reads as operating even when the invoice bought a fixed asset (the counterpart is the supplier's account); the classification waits for the accountant's answers (a-67); the planning "Flujo de caja histórico y proyectado" of Tesorería y Bancos is another screen, an entry of that group (read from the code, not opened).

---

## 18. Dashboards: Inicio, Junta directiva, Centro de control

**Say:** "The first screen answers 'what is waiting for me' and 'how is the company doing'. Each number is read from the same books, only the people who may see a number see it, and a yellow *Preliminar* tag reminds that the accountant has not closed the period."

**Do** (as `admin@`; the profile table below says who sees what)
1. **Dashboards → Por atender** (the first entry of the group, with a count badge in the rail; sign-in lands on it when something waits, on the splash otherwise): the total («{n} asuntos por atender en total»), then a line only when its count is above zero, each a link to its screen with «Más antiguo: …» and "{n} esperan a otra persona" when segregation keeps some items from you (the queue itself marks those rows «Usted lo registró», with no action); since 2026-12-07 also the supplier invoices to authorise and the orders' modifications, §1.3. **Dashboards → Inicio ejecutivo**: **Resultado del período** (on the load date, year to date: Ventas netas Q533,021.03, **Resultado antes de ISR** −Q43,196.57, Margen bruto 43.08 % tagged as healthy, Margen neto −8.10 % tagged as bad: §1.3 says why; the ⓘ tells the operating result from the result before ISR); the chart **Ventas y resultado por mes** (January to the current month, "dic*" when the month is cut short); **Rentabilidad por línea de negocio** (each line's name opens the matrix; Corporativo carries the administrative expenses and *Souvenirs* seed 190's Q892.87); **Saldos** (Cuentas por cobrar and Cuentas por pagar, each with its own permission); **Ver también** with the other four boards and **Centro de control**. Since slice 18b the filter **Ejercicio** and **Período** (all the year or one month, `?anio=`, `?mes=`) heads every board and the tabs carry it along; Liquidez, Caja y bancos and Inventario valorizado moved to **Gerencia** and **Panel de control**.
2. **Dashboards → Junta directiva**: the cards, «Rentabilidad por línea de negocio», «Comparación de años» (net sales and operating result), the monthly chart and **«Ventas netas por región»** (table and ranked bars). **Imprimir / PDF** in the frame prints it landscape and **Menú principal** goes back to the splash; the boards keep the navy look, the rest of Reportería is light. The other tabs of the frame: **Panel de control** (net sales, receivables, inventory, cash, activity by line, the month-by-month table and «Control operativo», whose «Eventos críticos en el período» has an ⓘ saying which events are *Crítico* and **Ver en la bitácora**), **Gerencia** (ratios with their reading, cash, result before tax, position) and **Rentabilidad por línea de negocio** (the matrix of 13 rows by line, with the filter **Línea de negocio**, **Ver cuentas contables** and **Descargar CSV**).
3. **Auditoría y Control → Centro de control**: «Períodos 2026» (January to October *Cerrado*, November and December *Abierto*, each open month with how many items hold its close since slice 13a: at least the three assets waiting for their depreciation and a bank reconciliation (§5.4), and in December also the 1–15 December payroll fortnight (§19c.1), the cash close waiting for review, `CAJ-2026-000003` (§12.2), and the two supplier invoices that wait on their order, `CMP-2026-000014` and `CMP-2026-000015` (§8.1b)), «Verificación semanal de saldos», and «Documentos en espera» (sales by FEL state, cash closes, open bank statements, DTE alerts, and approvals per subject, among them «Facturas de proveedor por autorizar», «Modificaciones de órdenes de compra por aprobar» and «Reembolsos a clientes por aprobar»). The customers' line links **Cuentas por cobrar → Aprobación de clientes** only for who holds `customer.review`, `customer.approve` or `customer.create` (`admin@`); `contador@` and `auditor@` read its count with no link.
4. **Show a person's view:** sign in as `compras@`: only the **Cuentas por pagar** tile (and, in **Por atender**, the low-stock line); as `cajero@`: only **Cuentas por cobrar**; as `tesoreria@`: the same as `contador@` minus Inventario valorizado.

**Parts of Inicio ejecutivo per profile** (since slice 18b: Resultado del período and Rentabilidad por línea de negocio with `report.read`; Cuentas por cobrar with `sale.read`; Cuentas por pagar with `supplier_invoice.read`)

| Profile | Parts shown |
|---|---|
| `ADMIN`, `FIN_GER`, `AUDITOR`, `CONTADOR`, `TESORERIA` | Resultado del período, Rentabilidad por línea de negocio, Cuentas por cobrar and Cuentas por pagar |
| `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER` | Cuentas por pagar only |
| `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CAJERO` | Cuentas por cobrar only |

**Expect:** the figures move as you do the acts: after §8.1 and §8.1b the payables rise (Q12,000.00 for OC 2, Q1,260.00 for `CMP-2026-000014`, Q640.00 for `CMP-2026-000015`), after §8.4 they fall; after §12.2 the cash review line disappears and December's holds drop by one, and so on for each invoice of §8.1b that posts or is discarded (a waiting DTE of §15 adds one); after §14 the open statements count is zero.

---

## 19. Users, profiles and the audit log

**Say:** "Who can do what is a profile with fine-grained permissions. The audit log is append-only: it records who did what and when, with before and after values."

### 19.1 Invite a user (administrator)
As `admin@`: **Side menu → Configuración → Usuarios y perfiles** → **Invitar usuario**.

| Field | Type |
|---|---|
| Nombre completo* | `Ana Pérez` |
| Correo electrónico* | `ana.perez@example.test` |
| Perfil* | *Contador* (code `CONTADOR`) |

→ **Enviar invitación**. Toast "Se envió la invitación a ana.perez@example.test." The list shows her as **Pendiente**.

Open **http://localhost:18025** (Mailpit): the email "Invitación a Empresa Demo, S.A." has the link. Open it in a private window: "Le damos la bienvenida a Empresa Demo, S.A." → choose a password of at least 10 characters (a phrase works) twice → **Crear contraseña y entrar**. She is signed in. The link works once and expires in 72 hours. Nobody, not even the administrator, ever sets another person's password.

Other actions on a row: **Editar** (name and profile; **Desactivar**, or **Reactivar** for an inactive person, sits in that dialog and signs the person out of this company at once), **Reenviar invitación** (only while the invitation is pending or expired). You cannot change your own profile or deactivate yourself, and the company must keep at least one active user manager.

### 19.2 Profiles
Tab **Perfiles y permisos**: one card per profile, with its code shown to the administrator and the auditor (fifteen: ADMIN, COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, TESORERIA, FIN_GER, AUDITOR, VENTAS_AUX, VENTAS_REV, COM_GER, CAJERO, SUPERVISOR_TIENDA, RRHH, OPE_JEF), the number of users, its origin (*Del sistema* or *Personalizado*) and its number of permissions; below, the matrix «Permisos por perfil»: one row per thing a permission applies to, grouped by area of work, a column per profile (e.g. "Partidas: Ver, Contabilizar, Anular"). The system's profiles are never edited; **Copiar perfil** makes the company's own, which can be edited, deactivated and reactivated (not shown in this script). The page's other tabs, **Planes de autorización** and **Segregación de funciones**, are in §19b.

### 19.3 Audit log
As `admin@` or `auditor@`: **Side menu → Auditoría y Control → Bitácora de auditoría**. Filter **Severidad** (*Alerta y crítico*; its ⓘ says what Información, Alerta and Crítico mean), **Desde / Hasta**, **Usuario**, **Evento**, and the switch **Ocultar inicios de sesión**; a person's name in the table filters the log to that person. Columns: Fecha y hora, Usuario, Evento, Descripción, Severidad. Click a row → **Evento de la bitácora** with **Qué cambió** (Campo / Antes / Después) and **Origen**; the network address, the browser and the trace id sit behind **Ver detalle técnico**. *Período cerrado* and *Período reabierto* are **Crítico**. **Ver historial del registro** follows one record over time. Reading the log is not itself logged; exporting it is (§19b).

### 19.4 Forgotten password
Sign-in page → **¿Olvidó su contraseña?** → email → **Enviar enlace**. The answer is always "Si el correo está registrado, le enviamos un enlace" (it does not reveal whether the email exists); the link arrives in Mailpit.

---

## 19b. Company, the audit log's export and the approval plans (slice 23a; written from the code)

**Say:** "The company's legal identity is kept once, by the administrator, and every printed book carries it. The auditor can take the audit log out of the system for an outside review, and can read, without asking anyone, which approvals each document needs and what the system forbids each person."

### 19b.1 The company profile (administrator only)
1. As `admin@`: **Side menu → Configuración → Empresa** (the entry is only there for `admin@`). «Datos de la empresa»: **Razón social** (*Empresa Demo, S.A.*), **Nombre comercial**, **NIT** (`10000011`, made up), **Dirección fiscal**, **Correo para DTE** → **Guardar** ("Datos de la empresa guardados"). Below it the card «Régimen fiscal» («La condición de la empresa ante SAT, según se declara aquí.»): **Régimen de IVA** (*General, 12 %*, *Pequeño contribuyente*, *Exento*) and **Régimen de ISR** (*Sobre las utilidades de actividades lucrativas*, *Opcional simplificado sobre ingresos*, *Exento*), *Sin declarar* until chosen, **Guardar** ("Régimen fiscal guardado"); it needs the company data saved first, can be changed once declared but never cleared, and its ⓘ says that no calculation of the system reads it yet.
2. «Establecimientos FEL» («El código de cada establecimiento es el que SAT le asignó. Cada sucursal emite con uno de ellos.»): establishments 1 and 2, each with its **Sucursales** (0101 and 0201). **Nuevo establecimiento** (**Código** 1 to 999, fixed once created, **Nombre**, **Dirección**, **Departamento**); **Editar**; **Inactivar** / **Reactivar**.
3. **Finanzas y Contabilidad → Dimensiones y centros de costo** → tab *Regiones y sucursales* → a branch: its **Establecimiento FEL** («El establecimiento con que la sucursal emite sus documentos FEL. Solo los activos.»), or *Sin establecimiento*.
4. Print any book (§17, **Imprimir**): the header carries the legal name and the NIT. The CSVs are unchanged.

### 19b.2 Export the audit log (administrator only)
As `admin@`: **Auditoría y Control → Bitácora de auditoría** → set **Desde** and **Hasta** (without both: "Elija Desde y Hasta para exportar."; at most 366 days) and any other filter → **Exportar CSV**. The file holds the events the filters match, with what each one changed. The export is itself an event ("Bitácora exportada"). `auditor@` reads the log but has no **Exportar CSV**.

### 19b.3 The approval plans (read only)
As `auditor@` (or `admin@`): **Configuración → Planes de autorización** (the page of «Usuarios y perfiles», its header following the tab; `auditor@` sees only its two tabs). Both tabs open with the filter **Módulo**, the count and «En todo documento»; plans of modules the company does not use (no active profile may submit them) are hidden, a line says how many («n planes de módulos que la empresa no usa están ocultos.») and the switch **Ver todos** shows them with the tag «Sin uso en esta empresa».
- Tab **Planes de autorización** («Los pasos que el sistema exige antes de que un registro surta efecto, y quién puede dar cada uno.»): the plans under their module headings, for example *Proveedor* («Alta y cambios sensibles.»), *Cliente*, *Traslado entre sucursales*, *Orden de compra* («Según su total con IVA.»), *Modificación de una orden de compra aprobada*, *Pago a proveedor* and *Factura de proveedor con diferencias*, each with its amount tiers, who submits («Lo envía quien puede:») and who validates and approves («Valida:», «Aprueba:»). The purchase order's plan shows R3 (§7): up to Q5,000.00 one step, up to Q25,000.00 one step, above Q25,000.00 two (each tier includes its top amount: its ⓘ).
- Tab **Segregación de funciones** («Lo que el sistema impide a cada persona en una aprobación, aunque tenga el permiso.»): per plan, "Quien lo envió no lo valida.", "Quien lo validó no lo aprueba.", …; and «En todo documento» (at the top of both tabs): "Quien registró, emitió o preparó un documento, o contabilizó una partida manual, no lo anula." and "El administrador está sujeto a estas reglas como cualquier usuario."

Say: "These screens describe the rules the server enforces; editing them is not offered."

### 19b.4 The Asociación Solidarista
A third demo company, **Asociación Solidarista Demo** (its menu group is **Atención al asociado**, §19d), with its own people: the three of slice 23a, `admin3@`, `contador3@` and `auditor3@`, and the eight of §1.2 (same password, §1.2). It has its own chart (192 accounts, ADR-0030), its system accounts, five bank accounts, the 2026 periods (January to October closed by the load), its services to the asociados and the story of §19d; it still has no products, customers or suppliers, so it cannot buy or sell. Sign in as `contador3@` to show that a company's books are its own; nothing of Empresa Demo is visible. Creating a company from the application is not built (§20).

---

## 19c. Payroll, a credit note, petty cash, the employee and salary advances and the store-credit batch (written from the code and the API, not looked at on screen)

**Say:** "The newer modules each leave one thing waiting for a person. Payroll computes a month from validated attendance and the law's parameters, and another person approves it before it posts. A credit note is requested by one person and authorised by another. A petty-cash fund belongs to one custodian, who accounts for what was spent. An advance to an employee waits for its payment. An associate's store credit is recovered every month: the commercial manager sends RR.HH. the month's batch, RR.HH. returns what it deducted from payroll, the commercial manager loads that return, and another person applies it as the associate's receipts. Payroll's own run never deducts it."

The load (§1.3, rows *Payroll* and *Credit note, petty cash, employee advance, store-credit batch*) leaves these six; each act below is live. Figures are those of the load of 2026-12-26; menu paths are the entries' names in the side menu.

### 19c.1 September's two payroll runs and their paid lots; the open fortnight (finance manager, HR, treasury)
1. As `finanzas@`: **Nóminas → Proceso de nómina → Planillas** (page «Planillas»): `NOM-2026-000001`, *Pagada* (RUN-1, V338:Q5: no run is closed), period 2026-09 (*Mensual*), gross Q5,750.00, net Q5,484.35, and `NOM-2026-000002` (`A-0002`, *Mensual con anticipo quincenal*, the month's settlement), gross Q6,250.00, net Q5,960.20, also *Pagada*. Open the first: the employee (`A-0001`, an invented administrator, paid by transfer), each concept, the employer's contributions and provisions, its payment lot (`LOT-2026-000001`, *Pagado*; the second run's is `LOT-2026-000002`) and the people who acted, shown by name (prepared by `rrhh@`, novedades validated by `operaciones@`, reviewed by `contador@`, approved by `finanzas@`; the lot paid by `tesoreria@`). The page's index jumps between *Resumen*, *Novedades y descuentos*, *Empleados*, *Pagos*, *Partida contable* and *Reporte del operador*. A banner says how many of the legal parameters the calculation uses are still pending review, with the link «Ver los parámetros en Reglas Guatemala» (it opens **Parámetros de nómina**) (not re-read on this load). Below the lines, **Reporte del operador** shows the report `rrhh@` generated (`NOM-2026-000001-OP1`, with each employee's saved card) and who checked it before sending: the send of an ordinary run takes the operator's check (UC-PRL-021).
2. Each lot's payment posted its entries dated 30 September: `PL-2026-000001` («Planilla NOM-2026-000001 · lote LOT-2026-000001»: sueldos by the bank, the IGSS, IRTRA payable; no "sueldos por pagar") and `PL-2026-000002` («Provisiones lote LOT-2026-000001»: the provisions); `PL-2026-000003` and `…000004` do the same for the second run. The load verified the bank details of `A-0001` and `A-0002` as `finanzas@` first, because the run is refused at its sending («Hay empleados con datos bancarios sin verificar: … Otra persona debe verificarlos en Empleados.») for a transfer recipient whose details nobody verified.
3. **The rest of Nóminas** (labels as the side menu shows them, read from the code; the data is only the two runs above and the open fortnight: movements, file changes, pay changes, settlements, held cases and decisions are empty). The submenu **Proceso de nómina** holds **Altas**, **Bajas**, **Suspensiones del IGSS**, **Control de personal** and **Planillas**; then **Expedientes**, **Cambios de sueldo y prestaciones**, **Autorizaciones** (the person's trays: *Por revisar*, *Por autorizar*, *Por pagar*, *Casos retenidos*), **Reportes de nómina** (a **Reporte** selector that includes *Control de pagos de Gerencia* and *Libro de anticipos*), **Partidas de planilla**, **Libro de salarios**, **Liquidaciones y finiquitos**, **Lotes de nómina**, **Parámetros de nómina**, **Casos retenidos**, **Empleados**, **Asistencia y novedades** and **Pagos de cuotas**. A new person enters through **Altas** (**Expedientes** offers **Registrar alta**); **Cargar expediente existente** loads the file of someone already in **Empleados**. Who: `rrhh@` records altas, bajas, suspensions, file and pay changes, drafts a *liquidación* and prepares runs; `operaciones@` validates the novedades; `finanzas@` is *Gerencia* (approves runs and changes, holds and releases cases, reads **Control de pagos de Gerencia**); `contador@` reviews runs and answers held cases; `tesoreria@` pays lots; `auditor@` reads. A movement (alta, baja, suspension) is authorised with the run (HR-1). On a run's page show **Fichas** and **Reporte del operador** («Revisado por …»).
4. **Live: the open fortnight.** On a load after the 15th it is **1 to 15 of the load's month** (1–15 December, `G-0001` alone, validated by nobody); on a load on days 1 to 15 it is the previous month's second half. Bringing it to its paid lot lets that month lose its hold («Períodos de nómina sin planilla cerrada», among the *Verificaciones* of **Períodos contables**, §5.4). The chain, inferred from the script and the API and not rehearsed: `operaciones@` validates it on **Asistencia y novedades**; `rrhh@` opens **Control de personal** (window 01/12 to 15/12, the roster `G-0001`), answers «Sí» or «No» for *Alta*, *Baja* and *Suspensión del IGSS* (**Declarar**) and presses **Confirmar personal e iniciar grabación** (V338 HR-2, BR-PRL-076: a run of an ordinary kind is refused until then, «El personal de la quincena no está confirmado o cambió después de confirmarlo…»); `rrhh@` prepares the run (**Preparar planilla**), **Generar reporte** (a first-fortnight run takes no cards) and sends it (**Enviar a revisión**) with the box «He revisado el reporte del operador …» ticked; `contador@` reviews (**Revisar**); `finanzas@` approves (**Autorizar**); then `tesoreria@` opens **Tesorería y Bancos → Lotes de nómina** (also under **Nóminas**) → the run's **Pagar** link, which opens the run → the lot's **Pagar** (`payroll.pay`): **Cuenta bancaria** `BI Monetaria principal`, **Fecha del pago** and, for the guard `G-0001`, paid by cheque, «Cheque de G-0001 (…)», a cheque number (digits; carried from the earlier text, not re-read). A held employee (**Casos retenidos**: *Gerencia* marks with **Retener a esta persona**, the accountant **Responder**, *Gerencia* **Liberar**) is paid by a complementary lot `-C01`. The payer is none of those who prepared, reviewed or approved the run, nor a maker or decider of its cases. Not read: which items that hold counts exactly (inferred: this fortnight) and whether `A-0002`'s fortnightly advance is also needed (BR-PRL-037); open **Ver la lista** on the check before rehearsing.

### 19c.2 A credit note on a sale (sales assistant, finance manager)
1. As `ventas@`: **Cuentas por cobrar → Notas de crédito y débito** (beside **Notas de cargo y abono**: the page's ⓘ says that these are fiscal, with a DTE, and those only adjust a balance): `NCV-2026-000001`, *Pendiente*, Q50.00, a discount on `VTA-2026-000003` (the foundation's), refunded to its balance. To make another: **Nueva nota de crédito** (or **Crear nota de crédito** on a sale's page): reason kind *Descuento*, the line and an amount, the reason → **Solicitar nota**. Before anything is sent the dialog «Revise la nota de crédito» shows the amounts, what lowers the sale's balance and what would be **Por devolver al cliente** (and the accounting entry to who may read the journal) → **Solicitar**, or **Volver**. When the note takes units back (*Devolución de mercadería*) the form also asks **¿Qué pasó con la mercadería?** (*Bodega recibió las unidades*, with **Número de recepción o acta**; *La mercadería nunca salió*; *Quedan unidades con el cliente*, which stops the note). A paid sale takes a note too: what it does not lower of the balance is owed back (§11b). To show the form without changing the story, open `VTA-2026-000025`, ask for one unit back, read the review and **Volver**.
2. As `finanzas@` (or `supervisor@`, `admin@`; never `ventas@`, who requested it and holds no authorising permission, so its page has no **Autorizar**; a requester who does hold it, `admin@`, sees **Autorizar** disabled with «Usted solicitó esta nota: la decide otra persona.»): open the note (it shows the entry it would post, «Lo que se contabilizaría al autorizar») → **Autorizar**. It posts one `VE` entry (debit *Descuento sobre ventas de abarrotes* `411010501` Q50.00, credit the receivable `112010107`; the foundation is exempt, so no IVA), queues its DTE `NCRE` for the simulated certifier, and the foundation's receivable falls from Q6,717.46 to Q6,667.46. Authorise it before collecting `VTA-2026-000003` from the foundation: the note takes part of that sale's balance. **Rechazar** needs a reason; the requester can **Retirar** it while it waits. A note is cancelled only within its own month (**Anular nota**, by a third person).

### 19c.3 Petty cash (finance manager, treasury)
1. As `finanzas@`: **Tesorería y Bancos → Fondos de caja chica**: *Caja chica de la tienda*, Q1,000.00 authorised, account `111010205`, branch 0101, custodian *Tesorería Demo* (`tesoreria@`), ledger balance Q0.00, open vouchers Q85.00. **Nuevo fondo** is on the list; the fund's own page offers `finanzas@` **Editar** and **Cerrar fondo**, and whoever operates the fund **Nuevo comprobante**, **Reponer** and **Restituir**; an operator who is not the custodian (`admin@`) sees **Nuevo comprobante** disabled with «Solo el custodio del fondo registra sus comprobantes: lo hace …» (the custodian's name).
2. As `tesoreria@` (the custodian; nobody else can record a voucher on the fund): **Cuentas por pagar → Comprobantes de caja chica**: voucher 1 of Q85.00, *Recibo del agua de la tienda*, `612010121`, *Abierto*. **Nuevo comprobante** records another (the open ones may not exceed the fund's amount); **Descartar** drops an open one.
3. The fund's money comes from a payment to the custodian (**Restituir**: what lacks up to the authorised amount) and is restored by a replenishment (**Reponer**: it settles the open vouchers with an expense report) (UC-PAY-049..; written from the code): not part of the load.

### 19c.4 An advance to an employee (accountant)
As `contador@`: **Cuentas por pagar → Anticipos a empleados**: `AEM-2026-000001` (employee advances take the series AEM since the UX audit, UX-17; ANT stays the supplier's and the import's; on a database loaded before that build this one is `ANT-2026-000002`, since a number already given never changes), Q500.00 to *Colaborador demo 1*, *Pendiente de pago*, purpose "Viáticos de una visita a la sucursal". It posts nothing yet: a payment to the employee (**Pagos a empleados**) is prepared by one person and approved by another, and the employee's bank details must be verified (they are, on this seeded employee; the third one has none). An expense report (**Liquidaciones de gastos**) settles the advance afterwards.

### 19c.5 The month's store-credit batch and RR.HH.'s return (commercial manager, treasurer)
The load leaves the matrix in force (version 1, prepared by `comercial@`, approved by `finanzas@`: **Cuentas por cobrar → Descuentos por planilla → Matriz general de cuotas**) and the month's batch emitted by `comercial@` (**Condensado para RR. HH.**, *Emitida*): the associate `DEMO-0001`'s credit sale of 10 November (seed 190's `VTA-2026-000001`, Q2,500.01) has its Abarrotes due whole and its first Souvenirs instalment in the load's month: the batch totals **Q1,666.67** for 1 associate. The sale is dated 10 November 2026 for good and its instalments fall due in December 2026, so this is a December demo's act (§1.4). If the batch is missing, the database was seeded before slice A2 (no November sale): the matrix tab and the batch tab still work, and the batch says nothing is due.
1. As `comercial@`: **Cuentas por cobrar → Descuentos por planilla → Condensado para RR. HH.** shows the emitted batch, with **Descargar planilla emitida** (the workbook RR.HH. receives). The commercial manager loads RR.HH.'s answer (he holds `store_credit.prepare`): **Cargar retorno de RR. HH.** and choose `docs/demo/out/retorno-rrhh-planilla-<AAAA-MM>.xlsx` (the file RR.HH. would send back: it deducted exactly what was sent). The file is read in the browser and shows, under «Retorno leído de …», the sent, the returned and what is missing per associate; **Enviar retorno** stores it («Se cargó el retorno por Q 1,666.67.»). `comercial@` has no **Aplicar pago** (it needs `store_credit.post`); whoever emitted the batch and does hold it, an administrator included, sees it barred with «Quien emitió la planilla no puede aplicarla».
2. As `tesoreria@` (or `finanzas@`; never the emitter): on the same tab the loaded return shows («Retorno cargado: Q …»); before it is loaded **Aplicar pago** is disabled with «Cargue primero el retorno de RR. HH. para poder aplicar el pago.» **Aplicar pago** takes the **Cuenta bancaria**, RR.HH.'s **Referencia de la transferencia** (say `DEMO-0001`), the **Fecha de pago** and the **Monto recibido** (it must equal the return's total): it records one receipt per associate and closes the batch (*Aplicada*; «Se aplicó el pago: … cobros por Q …»). **The pay date must fall in an open accounting period** (the load's month is open; a date in a closed month is refused); the bank account is a demo account the treasurer can read.
3. **Cédula analítica** (any reader of `store_credit.read`): the associate's ledger now shows the instalments settled by the receipt, and *Lucía Morales Ejemplo*'s receivable falls from Q2,509.51 to Q842.84 (arithmetic, not run). No payroll run is involved: Nómina's closing no longer deducts anything.

**Alternative, instead of steps 1 and 2 (V344): RR.HH. deducted nothing.** Do not load the return. As `tesoreria@` (or `finanzas@`; never the emitter) on **Condensado para RR. HH.**: **Cerrar sin descuentos** → «¿Cerrar la planilla de diciembre … sin descuentos?» → **Cerrar sin descuentos**. The batch is **Cerrada sin descuentos**: no receipt and no entry, all that was sent stays due and enters the next month's batch as arrears. It cannot be undone, so do not do it if you also want to show the return.

### 19c.6 A salary advance (treasury clerk, finance manager)
**Cuentas por pagar → Pagos a empleados → Anticipo de sueldo** (page «Anticipo extraordinario de sueldo», permission `payment.prepare`; V338:Q16, UC-PAY-071). The load left `PAG-2026-000017`: Q300.00 to *Colaborador demo 2*, a cheque from BAC, prepared by `tesoreria@`, approved by `finanzas@` and *Contabilizado* (entry `EG-2026-000019`: debit `112040105` *Cuentas por Liquidar*, credit BAC), with its advance `AEM-2026-000002` (number inferred; `ANT-2026-000003` on a database loaded before UX-17's build) to be discounted on 31/12 by the month's closing run. Open it from **Pagos a empleados**. **Live** (as `tesoreria@`): **Anticipo de sueldo** → the employee, the bank account, the cheque number (digits), **Fecha de descuento** («Nómina de fin de mes») and the amount → **Preparar pago** («…otra persona debe aprobarlo.»); `finanzas@` approves it in **Pagos a empleados**. When the month is already in payroll process the screen says «Ningún empleado puede recibir hoy un anticipo…». After 31 December the discount date passes with no December run (§1.4). Written from the code and the API.

## 19d. The Asociación Solidarista (tenant `…0003`; written from the code and the API, not looked at on screen)

**Say:** "A solidarity association lends its members their own savings. A credit passes through several people: one quotes it, Operaciones analyses it (never the person who decides), Gerencia approves it up to its limit and the Junta above it, two signatures release it, the treasurer disburses it, and the instalments come back as the employer's payroll deductions. Nobody who took one step takes the next. The members never sign in: the staff prepare their statements."

The load (§1.3, row *Asociación Solidarista*) leaves one request in each stage, a lot, an exception and a movement waiting for the accountant. Labels and menu paths below were read from the code (`association.menu.ts` and its translations), the figures and numbers from the API; none of it was looked at on screen. **Who** is the profile that holds the permission (§1.2).

**Where:** the group **Atención al asociado** of the side menu (a seventeenth group, after *Nóminas*; only for a person who holds association permissions); **Desembolso de préstamos** is the exception: it sits under **Tesorería y Bancos**. The members are *asociados* everywhere on screen (UX-33).

### 19d.1 The company switch and the members
1. As `direccion@` (it holds `ADMIN` in both companies): sign in, choose **Empresa Demo, S.A.** (the step of §3), then, at the foot of the side menu, **Cambiar empresa** → type the password again → **Asociación Solidarista Demo**. The current session closes and a new one opens in the association (UC-AUTH-020), landing on **Por atender** when something waits for that person there, otherwise on the splash. **Cambiar empresa** takes the same way back. For the acts below sign in as the named person (§1.2), not as `direccion@`: the association's seats and their separations are theirs.
2. As `operaciones3@`: **Atención al asociado → Maestro de asociados** (`association_member.read`): 15 members, the eight seeded `ASD-001..008` in every status (*Activo*, *Por confirmar*, *Inactivo*) and the story's `ASD-901..907`.
3. **Solicitudes y cobros** (`association_loan.read`; `operaciones3@`, `analista3@`): `SC-2026-000001..7`, one per stage (*Cotización*, *En aprobación*, *Aprobado*, *En liberación*, *Autorizado*, and two *Vigente*). On `PR-2026-000003` **Solicitar excepción** exists, already used (§19d.5).
4. **Look-ups, nothing saved** (`operaciones3@`): **Tabla de tasas**, **Matriz de autorización** (the seeded rates and the Gerencia's limit, Q50,000.00, provisional), **Ahorro por planilla**, **Otros aportes y retiros** and **Simulador de préstamos**: the simulator is a safe live act.

### 19d.2 Approve a credit and release it (management, the Junta's seats)
1. As `gerencia3@`: **Autorizaciones de crédito** (`/asociacion/autorizaciones`) lists what waits (column *Decide*: Gerencia or Junta). A row the person may decide offers **Abrir la solicitud para decidir**; one the person may not shows its reason instead of a link (for example «Usted analizó la solicitud o adjuntó el pagaré firmado: la decide otra persona.» or «Pasa del límite de la Gerencia: la decide la Junta.»). The decision is taken only on the request's page (UX-35; **Volver a Autorizaciones de crédito** returns): the request `SC-2026-000002` (*En aprobación*): **Aprobar** → **Fecha de desembolso** (it must be the date the request planned, the load's day plus 30 days) and, if wanted, **Lugar de emisión del pagaré** and **Lugar de pago del pagaré** (both or neither) → **Aprobar crédito** («Crédito aprobado.»); the request leaves *En aprobación*. The bar to show: whoever prepared a request cannot approve it (BR-ASO-017); `junta3@` approves above the limit, which no request of the story passes.
2. As `presidencia3@` (or `tesoreriajd3@`, `vicepresidencia3@`): the request `SC-2026-000004` (*En liberación*), opened from its row in the same list: **Firmar** → **Puesto con el que firma** → **Firmar liberación**. The second signature must be another person's, at another seat; the first signature answers «Firma registrada.», the second «Liberación autorizada: la orden de desembolso espera en Tesorería.» `admin3@` signs once and is refused the second signature (`db/seeds/README.md`, the Asociación's people).
3. **Dates:** **Firmar** and **Decidir** (§19d.5) carry no date check in their use cases (UC-ASO-050, UC-ASO-072); **Aprobar** needs the planned date not to have passed (UC-ASO-045: «La fecha de desembolso ya pasó: pida una nueva fecha o cotice de nuevo.»), so approving `SC-2026-000002` works only within 30 days of the load.

### 19d.3 Disburse a loan (treasury)
As `tesoreria3@` (never a signer): **Tesorería y Bancos → Desembolso de préstamos** (`association_disbursement.read` and `.create`), tab **Por desembolsar**: `SC-2026-000005` (loan `PR-2026-000001`) → **Registrar desembolso**: **Método de pago** *Cheque*, **Cuenta bancaria que paga**, **Cuenta por cobrar que se debita** `1120102` (no default is set for the product: the load's script chose it), **Referencia** (digits) → **Revisar** → tick «Confirmo el documento, el monto y el beneficiario» → **Registrar desembolso**. Toast «Desembolso DS-2026-000003 registrado.» (the number is inferred) and **Imprimir orden**. Tab **Desembolsados** lists `DS-2026-000001` and `DS-2026-000002`, the story's two. **Dates:** a disbursement needs its planned date reached and its month open (UC-ASO-053): `PR-2026-000001` is planned for the load's day, so it can be disbursed in December; the loans of the stages 1 to 4 are planned 30 days after the load, which falls in 2027, a year that is not opened (§20).

### 19d.4 The payroll discounts and the statements
1. As `operaciones3@`: **Cuotas por planilla (asociación)** (`association_lot.read`; tabs *Descuentos* and **Resumen para RR. HH.**): the lot `RH-2026-000001`, *Aplicado*, Q10,009.86 (December); the summary tab. No live act: the month's lot exists. The lot's payment `CB-2026-000001` on `PR-2026-000002` is the alert of §19d.6.
2. **Estado de cuenta** (`association_member.read`): **Elija un asociado** → *Asociado historia 6* or *Asociado historia 7*: *Ahorros* and *Préstamos*; print from the browser. **Consulta móvil del asociado** shows the same statement at phone width: «el asociado no ingresa al sistema», so the staff prepare it; each page's lead says when to use it and links to the other (UX-36).

### 19d.5 An exception to an instalment (management)
As `gerencia3@` (or `junta3@`): **Excepciones**, `EX-2026-000001` (*Pendiente*: `PR-2026-000003`, pay Q100.00, *Emergencia familiar*, «La decide la Gerencia») → **Decidir** → **Acta o nota** → **Autorizar** or **Rechazar**; **Revocar** afterwards.

### 19d.6 The board and the accountant
1. As `junta3@` (or `admin3@`, `gerencia3@`, a signing seat; `association_report.read`): **Junta Directiva de la Asociación** (tab *Informe de la Junta*): tiles (*Solicitudes en trámite* 4; *Autorizaciones pendientes* 3: 1 credit, 1 release, 1 exception; *Capital por cobrar* Q10,010.00; *Alertas de los últimos 30 días* 1, the lot's payment `CB-2026-000001` on `PR-2026-000002`), the loans with their signatures and a tab **Bitácora** (people by name).
2. As `contador3@`: **Integración contable** (`association_entry.read`), tab **Por contabilizar**: `AH-2026-000010` (*Asociado historia 7*'s saving of Q800.00, today) → **Contabilizar**: choose the ordinary-savings account `311` and, against it, `1110101` *Caja General*, as the script did; the footer says «La partida cuadra…» → toast «Movimiento AH-2026-000010 contabilizado.» Tab **Contabilizadas** then lists 11 movements. **Date:** the movement's month must be open (UC-ASO-081; «El período contable está cerrado.» or «No se ha abierto el ejercicio de esa fecha.»).
3. **Finanzas y Contabilidad → Períodos contables** as `admin3@`: January to October *Cerrado*, and on **Por atender** *Mes anterior por cerrar* (November). The association's journal holds `DI-2026-000001..10` and `EG-2026-000001..2`.

**Expect:** the association's books are its own (§19b.4). **Limits to say:** the loans of the stages 1 to 4 cannot be disbursed in a December demo (§20); on the month's last day no payroll-discount lot is issued; the single payment of a member is *AGUINALDO* from July to November and *BONO14* from December to June; the account defaults of the association are mostly unset, provisional.

---

## 20. What not to promise

Built and demonstrable: everything above. **Not built yet**, so do not show or imply it:

- Other withholdings than the ISR withheld at payment (§8.5) and the IVA a customer withholds, **receiving goods**, quote attachments. Credit notes on sales are built (§19c) but their screens are written from the code, not rehearsed.
- **Payroll's live screens** are written from the code and the API, not rehearsed (September's two runs and their paid lots are loaded, §19c.1); SAT/Banguat integrations other than the received-DTE file import and the day's rate.
- **Prices:** price lists other than the public (branch) and store ones.
- **Foreign-currency bank accounts**, **cheque printing** and the cheque register (customer cheques returned are built).
- **Physical counts** (stock adjustments, §16.7, and opening loads, §16.1 *Carga inicial*, are built; whether counts are still unbuilt was not checked).
- The catalogue's **accounts are provisional**: which accounts and business line each class takes is the accountant's pending question (a-42); the demo uses the prototype's values.
- **A real FEL certifier**: every sale uses the simulator; a rejection or a pending sale cannot be shown.
- **Editing profiles**, **the approval plans** or **the numbering series** (all read only), **creating a company** (the demo companies are seeded), **ISR calculation** in the income statement (it is marked *Preliminar*).
- **The association's loans in stages 1 to 4 cannot be disbursed in a December demo** (they are planned 30 days after the load, which falls in 2027, not opened; only `PR-2026-000001` can, §19d); the members never sign in (the *Consulta móvil del asociado* is prepared by staff); the association's account defaults are mostly unset, provisional.
- **Refunds** to a customer are by cheque or transfer only, one sale per refund; one waiting for approval shows on **Por atender** as «Reembolsos a clientes por aprobar», for who may approve it (never its preparer, nor who confirmed a counted cheque), and in **Centro de control**; the Asociación has none. The cheque's confirmation is by hand: nothing reads the bank.
- A sale's **approval** by amount: the permissions exist, but a sale needs no approval (decision of 2026-11-24); a credit sale above the limit is refused, not escalated.

---

## 21. Quick reference: where is everything

The side menu has sixteen groups (the prototype V270's, ADR-0028; our screens V270 has no entry for sit at the end of the nearest group), and a seventeenth, **Atención al asociado**, for a person who holds association permissions (§19d); a group opens its panel on click and the search box above them finds an entry by name. An entry for a screen not built yet would be greyed with *Próximamente*; none is today. Since the UX audit (UX-3) an entry carries the name of the page it opens (*Órdenes de compra*, *Facturas de venta*, *Planillas*). The financial statements live under Reportería (UX-10); **Cajas** is under Configuración, **Descuentos por segmento** under Fijación de precios.

| You want | Side menu path | Who |
|---|---|---|
| What waits for you | Dashboards → Por atender (the rail's badge shows the total and the oldest; sign-in and the company switch land here when something waits, otherwise on the splash) | everyone |
| The dashboard | Dashboards → Inicio ejecutivo | everyone with a permission |
| Post an entry | Finanzas y Contabilidad → Nueva partida | `contador@`, `admin@` |
| See / void entries (also with a later reversal date) | Finanzas y Contabilidad → Partidas | read: `contador@`, `finanzas@`, `auditor@`; void: `finanzas@`, `admin@` |
| Chart, system accounts | Finanzas y Contabilidad → Plan de cuentas (button *Cuentas del sistema*; also Configuración → Cuentas del sistema) | read: `admin@`, `contador@`, `finanzas@`, `tesoreria@`, `auditor@` and the other profiles with `account.read`; **not** `cajero@` or `supervisor@` (since 2026-12-21 they hold `account.lookup` only: their pickers list accounts, the screen stays closed to them); edit: `admin@` |
| Close / reopen months | Finanzas y Contabilidad → Períodos contables | `finanzas@`, `admin@` |
| Statements, books and reports | Reportería (eleven entries: Libro diario, Libro mayor, Libro de compras, Libro de ventas, Balance general, Estado de resultados, Balanza de comprobación, Estado de cambios en el patrimonio, Estado de flujo de efectivo, Resultado por región, Rentabilidad por línea de negocio; the two books are also in Finanzas y Contabilidad) | `contador@`, `finanzas@`, `tesoreria@`, `auditor@`, `admin@` |
| Board, control centre | Dashboards → Junta directiva · Auditoría y Control → Centro de control | the same |
| Budgets (slice 18c) and their execution (slice 18d) | Presupuestos → under *Preparación* Presupuestos / Simulación de presupuesto / Aprobación de presupuesto, under *Después de la aprobación* Presupuesto vigente / Ampliaciones o disminuciones / Control presupuestario / Reservas y compromisos / Ejecución y alertas; the board's card and the monthly card's budget | read: `contador@`, `finanzas@`, `auditor@`, `admin@`; prepare: `contador@`, `admin@`; approve: `finanzas@`, `admin@` (never who submitted it) |
| Suppliers | Cuentas por pagar → Proveedores / Aprobación de proveedores | request `compras@`; validate `revisor@`; approve `logistica@` |
| Customers | Cuentas por cobrar → Clientes / Aprobación de clientes | request `ventas@`; validate `revisorventas@`; approve `comercial@` |
| Purchase orders | Compras → Órdenes de compra | prepare `compras@`; up to Q5,000 `revisor@` (one step); up to Q25,000 `logistica@` (one step); above, `revisor@` then `admin@`; cancel `revisor@`, `logistica@`; revision: propose `compras@`, approve as an order of its total |
| Supplier invoices | Compras → Facturas de proveedor | record and compare again `contador@`; authorise or reject differences `logistica@`; void `finanzas@` |
| Payables aging | Cuentas por pagar → Saldos por pagar | `contador@`, `finanzas@`, `tesoreria@`, `auditor@` |
| Supplier payments | Cuentas por pagar → Pagos a proveedores | prepare `tesoreria@`; approve and void `finanzas@` |
| Retenciones ISR, Pagos a SAT | Cuentas por pagar → Retenciones ISR, Pagos a SAT | read `payment.read`; certificate `contador@`; prepare `tesoreria@`; approve and void `finanzas@` |
| Sales | Ventas y Facturación → Facturas de venta | issue `ventas@`, `contador@`, `cajero@`; co-sign a price or a discount `supervisor@`, `finanzas@`; void `finanzas@`, and `supervisor@` a cash sale to *Consumidor Final* of an open till (§12.1b) |
| Price changes at sale | Ventas y Facturación → Cambios de precio | `finanzas@`, `supervisor@`, `comercial@`, `auditor@`, `admin@` |
| Quotes | Ventas y Facturación → Cotizaciones | create, change, cancel and convert `ventas@`, `contador@`; read the sales profiles |
| Receivables aging | Cuentas por cobrar → Saldos por cobrar | sales profiles, `contador@`, `tesoreria@`, `finanzas@`, `auditor@` |
| Statements of account | **Estado de cuenta** on an aging row or the partner's page | customers `sale.read` + `receipt.read`; suppliers `supplier_invoice.read` + `payment.read` (e.g. `finanzas@`) |
| Receipts | Cuentas por cobrar → Cobros | record `tesoreria@`; void `finanzas@`; confirm a cheque's funds `tesoreria@` |
| Refunds to customers (V344, §11b) | Ventas y Facturación → Reembolsos a clientes | prepare `tesoreria@`; approve `finanzas@`, `admin@` (never the preparer, nor who confirmed a counted cheque); void a third person (`finanzas@`, `contador@`, `admin@`) |
| Counter and cash | Ventas y Facturación → Punto de venta / Caja / Sesiones de caja / Faltantes de cajeros (the register catalogue **Cajas** is under Configuración) | operate `cajero@`; review, and record a cashier's repayment, `supervisor@`, `tesoreria@`, `contador@`, `admin@` |
| Bank accounts | Tesorería y Bancos → Cuentas bancarias | manage `finanzas@` |
| Bank movements | Tesorería y Bancos → Movimientos bancarios | record `tesoreria@`; void `finanzas@` |
| Reconciliation, card settlements | Tesorería y Bancos → Conciliación bancaria / Liquidaciones de tarjetas | `tesoreria@`; reopen `finanzas@` |
| Received DTEs | Integraciones → DTE recibidos (SAT) (the supplier equivalences and the Cola FEL are in the same group) | `contador@`, `admin@` |
| Products, stock, book | Inventarios de mercadería → Artículos / Productos / Existencias / Libro de Inventarios (compared with the ledger: «Cuadra», «No cuadra» or «No se puede confirmar») / Carga inicial de inventario (§16.1) | products and photos `logistica@` |
| Item catalogue (classes, families) | Inventarios de mercadería → Clases y familias | create and edit nodes `logistica@`, `admin@`; the accounts of a class `admin@` only |
| Transfers | Inventarios de mercadería → Traslados entre sucursales (several lines on one document: *Nuevo traslado*) | request `compras@`; authorise `logistica@` |
| Stock adjustments | Inventarios de mercadería → Ajustes de inventario | request `compras@`; approve or reject `logistica@`, `finanzas@` (§16.7) |
| Prices | Fijación de precios → Modificar precios / Cédula de fijación / Historial de precios / Lista de venta / Rentabilidad ABC (one page, eight tabs; §16b, §16d) and Descuentos por segmento (its own page in the same group) | read: whoever reads products (margins and lights: cost access; family margins and ABC: reports too); set prices, batches, lights and the segment rates `finanzas@`, `admin@` |
| Fixed assets | Activos Fijos → Maestro de activos fijos / Activos por ubicación / Libro de activos fijos (button *Carga inicial*) / Depreciación / Traslados, bajas y ventas | read `contador@`, `finanzas@`, `logistica@`, `auditor@`; load, edit, void `contador@`, `admin@`; the book's ledger side needs reports |
| Payroll (slices 20a to 20d, V338; §19c.1) | Nóminas → Proceso de nómina (Altas, Bajas, Suspensiones del IGSS, Control de personal, Planillas) / Expedientes / Autorizaciones / Casos retenidos / Asistencia y novedades / Lotes de nómina (also under Tesorería y Bancos) | prepare `rrhh@`; validate novedades `operaciones@`; review `contador@`, `admin@`; approve `finanzas@`, `admin@` (there is no close step); pay `tesoreria@`, `admin@` (**Lotes de nómina**: needs `payroll.read` and `payroll.pay`; never one who acted on the run) |
| Credit and debit notes on sales (slice 15d; §19c) | Cuentas por cobrar → Notas de crédito y débito | request `ventas@`, `contador@`, `cajero@`; authorise `finanzas@`, `supervisor@`, `admin@` (never the requester) |
| Petty cash (slice 14c-3; §19c) | Tesorería y Bancos → Fondos de caja chica; Cuentas por pagar → Comprobantes de caja chica | create the fund `finanzas@`; vouchers by its custodian (`tesoreria@`) |
| Employee advances (slice 14c-2; §19c) | Cuentas por pagar → Anticipos a empleados (numbered AEM-) / Pagos a empleados / Liquidaciones de gastos | record `contador@`; pay and approve as two people |
| Salary advance (V338:Q16; §19c.6) | Cuentas por pagar → Pagos a empleados → Anticipo de sueldo | prepare `tesoreria@`; approve `finanzas@` |
| Store-credit matrix and monthly batch (slices A1 to A3; §19c) | Cuentas por cobrar → Descuentos por planilla | prepare matrix, emit the batch and load RR.HH.'s return `comercial@`; approve matrix `finanzas@`; apply the return `tesoreria@`, `finanzas@` (never the emitter) |
| Dimensions, numbering | Finanzas y Contabilidad → Dimensiones y centros de costo · Configuración → Series de numeración (read only) | edit `admin@`; `cajero@` and `supervisor@` no longer open the dimensions screen (`dimension.lookup` only: their branch and cost-centre pickers still list the values) |
| Users and profiles | Configuración → Usuarios y perfiles | `admin@` |
| Approval plans, segregation of duties | Configuración → Planes de autorización | read `admin@`, `auditor@` |
| Company profile, FEL establishments, tax regime | Configuración → Empresa (card *Régimen fiscal*) | `admin@` |
| Change company | **Cambiar empresa**, at the foot of the side menu (asks the password again) | `externo@`, `direccion@` |
| Cash-flow planning | Tesorería y Bancos → Flujo de caja histórico y proyectado (read from the code, not opened) | the treasury readers |
| Association: members, requests, statements, look-ups (§19d) | Atención al asociado → Maestro de asociados / Solicitudes y cobros / Estado de cuenta / Consulta móvil del asociado / Tabla de tasas / Matriz de autorización / Ahorro por planilla / Otros aportes y retiros / Simulador de préstamos | `operaciones3@`, `analista3@` (`association_member.read`, `association_loan.read`) |
| Association: credit approval and release | Atención al asociado → Autorizaciones de crédito | decide `gerencia3@` (up to the limit), `junta3@` (above), on the request's page; sign a release `presidencia3@`, `vicepresidencia3@`, `tesoreriajd3@` (two different people); never who prepared it |
| Association: disbursement | Tesorería y Bancos → Desembolso de préstamos | record `tesoreria3@` (never a signer) |
| Association: payroll discounts, exceptions | Atención al asociado → Cuotas por planilla (asociación) / Excepciones | read `operaciones3@`; decide an exception `gerencia3@`, `junta3@` |
| Association: accounting, board | Atención al asociado → Integración contable / Junta Directiva de la Asociación | post `contador3@`; the board `admin3@`, `gerencia3@`, `junta3@` and the signing seats (`association_report.read`) |
| Audit log | Auditoría y Control → Bitácora de auditoría | read `admin@`, `auditor@`; **Exportar CSV** `admin@` |

## 22. If something goes wrong

| Symptom | Cause and fix |
|---|---|
| "Demasiados intentos fallidos desde esta red" | Five wrong passwords from this computer in 15 minutes. Wait 15 minutes |
| The sign-in page loads but sign-in fails with no message | The API is not running on port 8080; start it (§1.1) |
| Everyone is signed out suddenly | The API restarted (dev session keys are made at start-up). Sign in again |
| "Sin acceso" on a screen | The profile of that user lacks the permission: sign in as the person in §21 |
| An action button is disabled with a reason line or an ⓘ, or a queue row says «Usted lo registró» and offers no action | Segregation of duties (or a missing step): the line says why; someone else must do this step |
| A period error on posting | The month is closed or the year is not opened (§5.4) |
| December will not close | Documents hold it: the cash close of `CAJ-2026-000003`, the supplier invoices waiting on their order, the depreciation, the reconciliations and the 1–15 December payroll fortnight (§5.4, §8.1b, §19c.1); **Centro de control** lists them (§18) |
| `demo-data.py` refuses to run | It runs only from July to December 2026 (§1.4): after 31 December 2026 a fresh load is not possible (backlog B-055) |
| A new product shows "Sin precio" | Products created by `logistica@` start without prices (Q0.00): set them as `finanzas@` in **Fijación de precios** (§16b) |
| **Fijar precio**, **Exportar CSV**, **Empresa** or **Carga inicial** is missing | The profile lacks the permission: prices `finanzas@`/`admin@`; the export and the company `admin@`; the opening load `contador@`/`admin@` (§21) |
| The invoice is refused for the credit limit | The seeded suppliers have a Q25,000.00 limit; use `OC-2026-000002` or raise the limit on the supplier page (which sends it back to approval) |
| "Ya hay una factura registrada con esa autorización del DTE." | The authorisation (UUID) was already used. Type a new one (§8.1) |
| A cash sale says a session is required | The cashier has no open session at that branch (§12.1) |
| «El cierre de esta caja espera la revisión de otra persona: la diferencia supera el límite de la empresa…» | A difference above the limit (Q0.00 in the seeds) waits for review by another person (§12.2) |
| The statement import says a line is a duplicate | The same date, amount and reference were imported before; choose **Omitir las ya importadas e importar las demás** |
| Closing a reconciliation fails | The typed **Saldo final según el banco** is not the opening balance plus the lines ("falta o sobra una línea, o el saldo escrito no es el del banco"), a matched entry was voided since, or a matched sale still waits for the certifier |
| The SAT file shows every row as *Excepción* | The suppliers' NITs are not the company's: reload the demo data, or use the file the script wrote |
| "La foto no se pudo enviar al almacenamiento. Intente de nuevo." | The file store is not running: `docker compose up -d storage` (port 19000), then try again |
| Email never arrives | Open Mailpit at `http://localhost:18025`; nothing is sent outside |
| The files in `docs/demo/out/` are missing (the two CSVs, the store-credit return and `foto-ejemplo.png`) | Rerun the script on a fresh database (§1.4); they are not committed |
