# BBA CORE demo manual

For the person who presents. Written on 2026-12-01 from the code, the use cases and the translation files. The demo data was loaded on the local stack with `scripts/demo-data.py` that day and its figures read back from the database. The live acts of §6 (the approvals), §7.2, §8 (invoice, payment), §9, §10 (sale and void), §11, §12, §13, §14, §15 and §16.3 were rehearsed through the API on a throwaway copy of the stack (never on the demo database, so the start state in §1.3 is untouched), and the dashboards and the disabled-button notes were looked at on the real screens. **Not rehearsed:** the typing in §5.1 to §5.4, §6.1, §7.1, §4 and §19, the browser path of the two file imports (the importers' own tests cover the same headers and formats), and the filters slice 18a added to §17 on 2026-12-07 (the trial balance's **Período** and dates, **Comparar con** on the two statements, the general ledger's **Alcance**: written from the code and its e2e specs, not looked at on the demo data). If a screen differs from this text, trust the screen and fix the manual. The UI is in Spanish, so every on-screen label is quoted in Spanish; the explanations are in English.

Each section has **Say** (a short script for the audience), **Do** (steps with the exact menu path and what to type) and **Expect** (what the screen shows afterwards).

**Assumption:** the demo is presented in December 2026, the month of the load. Dates in this manual are "today" or relative, except the history months. Past 31 December 2026 the year 2027 is not opened (§5.4 shows how), and the script refuses to run outside July to December 2026.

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
| Administrator | `admin@` | `ADMIN` | Everything; the only one who authorises purchase orders above Q25,000; invites users; edits the chart |
| Accountant | `contador@` | `CONTADOR` | Posts journal entries; records supplier invoices; issues sales and cash receipts; imports SAT's DTEs; reads books and reports; cannot void or close periods |
| Finance manager | `finanzas@` | `FIN_GER` | Approves, rejects and voids supplier payments; voids entries, invoices, sales, receipts and bank movements; closes and reopens periods; reopens a bank reconciliation |
| Treasury clerk | `tesoreria@` | `TESORERIA` | Prepares supplier payments; records bank movements and customer receipts; reconciles banks; reviews a cash close |
| Buyer | `compras@` | `COMPRAS_AUX` | Requests suppliers; prepares and submits purchase orders; requests stock transfers |
| Purchasing reviewer | `revisor@` | `COMPRAS_REV` | Validates suppliers; reviews purchase orders |
| Logistics manager | `logistica@` | `LOG_GER` | Approves suppliers; authorises orders up to Q25,000; authorises stock transfers; creates products |
| Sales assistant | `ventas@` | `VENTAS_AUX` | Requests and edits customers; issues sales (credit or counter) |
| Sales reviewer | `revisorventas@` | `VENTAS_REV` | Validates customers |
| Commercial manager | `comercial@` | `COM_GER` | Approves and blocks customers |
| Cashier | `cajero@` | `CAJERO` | Opens, deposits from and closes cash sessions; sells at the counter; collects cash |
| Auditor | `auditor@` | `AUDITOR` | Read-only everywhere, plus the audit log |
| One person, two companies | `externo@` | `AUDITOR` in Empresa Demo, `ADMIN` in Otra Empresa Demo | Shows the company picker at sign-in |
| Nobody | `sinperfil@` | none | Shows what a user without a profile sees (empty menu) |

Company: **Empresa Demo, S.A.** (all of the above except `admin2@` and the `…2` users, who belong to **Otra Empresa Demo, S.A.** and prove that one company never sees the other's data).

A third company, **Asociación Solidarista Demo**, has its own `admin3@`, `contador3@` and `auditor3@` (since slice 23a): the V41 chart with its system accounts, the 2026 periods and its company profile, nothing else. It is seeded for the demo only; creating a company is not a feature yet (`db/seeds/README.md`, "The Asociación Solidarista").

**Switching people:** side menu foot → **Salir** → confirm **Salir** → sign in again. There is no in-app company switch. Five wrong passwords from this computer lock sign-in for 15 minutes, so type carefully.

**Tip:** keep two browser windows, one of them private, signed in as two different people. Several acts need two people in a row (§6, §7, §9, §12), and this saves the sign-out between them.

### 1.3 The data you start with

Loaded by `db/seeds` (the base) and `scripts/demo-data.py` (the story, loaded on **2026-12-01**). All amounts are quetzales (GTQ). Dated documents sit in two places: the **history** (January to November, summary journal entries, as a migration of earlier books would load them) and the **last days** (sales, counter sessions and receipts, with real documents).

| Area | What is there |
|---|---|
| Chart | The official V41 chart plus one company account (365 accounts); fiscal year 2026 open (12 open months) |
| Journal | 45 manual entries: the opening balances (2 January) and four summary entries per month, January to November (sales by region and business line, cost of sales, purchases of goods, operating expenses); plus the entries every document posted (supplier invoices, payments, sales, receipts, cash sessions, bank movements) |
| Results to date | Ventas netas about Q521,000, resultado about Q58,900 (gross margin about 42.7 %, net about 11.3 %). Both margins tag as healthy |
| Balances | Caja Tienda Q5,042.50 · Banco Industrial Q97,451.61 · BAC Q15,142.50 · Clientes Q6,660.00 · Clientes tarjetas Q241.00 · Inventario Q28,676.14 · IVA crédito Q3,988.59 · Proveedores Q8,222.41 · Socios Q89,066.40 (the last two are credit balances) |
| Suppliers | 5: two *Activo* (*Distribuidora La Económica* and *Papelería El Estudiante*, with a debit account set so the SAT bulk record works), one *Pendiente de revisión* (`PRV-2026-000003`), one *Pendiente de aprobación* (`PRV-2026-000004`), one *Bloqueado* |
| Purchase orders | `OC-2026-000001` *Facturada* (Q1,200) · `OC-…000002` *Aprobada* (Q12,000, **not invoiced**: the live invoice of §8) · `OC-…000003` *Pendiente de autorización* (Q28,800, waits for the administrator) · `OC-…000004` *Pendiente de revisión* (Q900) · `OC-…000005` *Borrador* (Q420) · `OC-…000006` *Aprobada* (Q2,240, **not invoiced**: the order the SAT file points at, §15) |
| Supplier invoices | 13: eleven spread over the last months plus `CMP-2026-000012` Q1,200.00 (against OC 1) and `CMP-2026-000013` Q1,500.00 (direct expense, paid by cheque from BAC). **Three are unpaid and old**: `CMP-…000005` Q1,640.00 (about 105 days), `CMP-…000007` Q3,902.41 (about 75 days), `CMP-…000009` Q1,480.00 (about 40 days) |
| Supplier payments | Nine posted (`PAG-…000001..8` and `…10`) and **`PAG-2026-000009` waiting for approval** (Q1,480.00, for `CMP-…000009`) |
| Payables aging | Q8,222.41, **on the load date**: *Corriente* Q1,200.00, *1–30 días* Q1,480.00, *31–60 días* Q3,902.41, *61–90 días* Q1,640.00. Invoices move one bucket as the days pass (the older two on 17 December, the newest after 18 December), so the picture changes if you present later than the load date |
| Customers | 7: *Consumidor Final*, three active (*Hotel del Lago* Q50,000 credit, *Distribuidora El Quetzal* cash, *Fundación Educativa Maya* exempt, Q15,000 credit), *Constructora Altiplano* waiting for validation (its RTU mark is off), *Farmacia La Salud* waiting for approval, *Comercial San Andrés* blocked |
| Sales | Five credit sales `VTA-2026-000001..5` (one voided) and seven counter sales; the books show the DTE of each (series `SIM…`: the simulated certifier, §10) |
| Quotes (slice 15a; only after a reload with today's `scripts/demo-data.py`) | `COT-2026-000001` *Abierta*, for the prospect *Constructora Peñón, S.A.* (two lines, a Q50.00 discount, valid 15 days): the live act of §10.5; `COT-2026-000002` *Convertida*, the hotel's, converted into `VTA-2026-000005` at its quoted prices (that sale's figures are the same as before) |
| Receivables aging | Q6,660.00, all *Corriente*: Hotel del Lago Q5,070.00 and Fundación Maya Q1,590.00 |
| Cash sessions | `CAJ-2026-000001` (Zona 12) *Cerrada*, deposited Q246.00 to BAC; `CAJ-2026-000002` (Escuintla) **waiting for review** (a Q350.00 shortage, above the Q100.00 limit). Nobody has an open session |
| Bank | BI Monetaria principal and BAC Monetaria quetzales. **November of BAC is reconciled and closed** (closing Q8,500.00: the transfer in and the cheque out). **December of BAC is left for you to import** (§14) |
| Inventory | 8 products at 3 branches, each on a family of the seeded catalogue (5 classes, 29 nodes with the families, one family inactive), none with a photo; 2 flagged *Bajo*; `TRA-2026-000001` (24 × AB-001, 0101→0201) *Pendiente*; `TRA-2026-000002` (30 × AB-003, 0101→0301) *Completado* |

**Two files for the live imports** are written by the script to `docs/demo/out/` (ignored by git; made from what was recorded, so they match the books):
- `estado-de-cuenta-bac-<mes>.csv`: BAC's lines for today (§14).
- `dte-recibidos-sat.csv`: six received DTEs, today's date, fresh authorisations (§15).

If you lose them, rerun the script on a fresh database (§1.4).

**Work waiting per person (the "Por atender" card on Inicio):**

| Person | Lines |
|---|---|
| `admin@` | Supplier validation 1, supplier approval 1, customer validation 1, customer approval 1, purchase order review 1, purchase order authorisation 1, payment approval 1, transfer authorisation 1, cash close review 1, low stock 2 |
| `revisor@` | Supplier 1, purchase order review 1 |
| `logistica@` | Supplier approval 1, transfer 1, low stock 2 (the order line is hidden: OC 3 needs the administrator) |
| `finanzas@` | Payment approval 1 |
| `tesoreria@`, `contador@` | Cash close review 1 |
| `revisorventas@` / `comercial@` | Customer validation 1 / customer approval 1 |
| `compras@` | Low stock 2 |
| `auditor@`, `ventas@`, `cajero@` | Nothing ("Nada por atender.") |

### 1.4 Repeating the demo

**Which load this manual describes.** The story is the same on every load; what changed after the first one (2026-12-01) is the catalogue and the item card, which come from migrations and seeds, not from the script. A database loaded before 2026-12-02 should show them after `docker compose --profile seed up -d` and `docker compose wait seed` (migrations apply on every `up`; the seeds only add) without reloading the story; a fresh load (below) is the sure way.

Journal entries, invoices and orders are never deleted, so a second rehearsal needs a clean database. From the repository root, **with the owner's yes** (it deletes all local data):

```sh
docker compose down -v
docker compose --profile seed up -d && docker compose wait seed
# restart the API (it signs everyone out), then:
BBA_DEMO_PASSWORD=<from db/seeds/README.md> python3 -I scripts/demo-data.py
```

The script drives the real API as the demo users, so the approvals, numbering and postings are the system's own. It prints a summary at the end: copy new figures from it if the manual's numbers differ. It adds a second story if you run it twice; do not. It also rewrites the two files in `docs/demo/out/` (new authorisations each time).

**Limits to say honestly if asked**
- Sales cannot be dated more than five days back, so every receivable is *Corriente*; the older buckets show only on the payables.
- The certifier is a simulator: every sale certifies at once. A rejection or a pending certification cannot be shown.
- The months before the last days are summary entries, so the sales book only starts a few days ago.
- *Centro de control* may say "Aún no se ha ejecutado" for the weekly balance check: it runs on Sundays at 03:47 (Guatemala time) when the API is up.

---

## 2. The tour

One company, one year, one flow: *money comes in, the accountant books it, purchasing buys, sales sells, finance controls, the bank is reconciled, and every step leaves a trail.*

The **short path** (≈ 35 min) is marked ★; the **full tour** is about 75 minutes.

| # | Min | Act | Who | § |
|---|---|---|---|---|
| 1 ★ | 3 | Sign in, the shell, Inicio | `externo@`, then `admin@` | §3 |
| 2 | 3 | Chart, dimensions, numbering | `admin@` | §4 |
| 3 | 5 | Post an entry; guards; void; close a month | `contador@`, `finanzas@` | §5 |
| 4 ★ | 4 | Suppliers and their approval | `compras@`, `revisor@`, `logistica@` | §6 |
| 5 ★ | 4 | Purchase orders by amount | `revisor@`, `logistica@`, `admin@` | §7 |
| 6 ★ | 5 | Supplier invoice, payables, payment | `contador@`, `tesoreria@`, `finanzas@` | §8 |
| 7 | 4 | Customers and their approval | `ventas@`, `revisorventas@`, `comercial@` | §9 |
| 8 ★ | 5 | Sales with FEL, the void, the sales book | `ventas@`, `finanzas@` | §10 |
| 9 | 3 | Receipts and the receivables aging | `tesoreria@`, `finanzas@` | §11 |
| 10 ★ | 5 | Counter, cash session, review of a close | `cajero@`, `tesoreria@` | §12 |
| 11 | 3 | Bank accounts and movements | `tesoreria@`, `finanzas@` | §13 |
| 12 ★ | 7 | Bank reconciliation and card settlement | `tesoreria@`, `finanzas@` | §14 |
| 13 | 4 | DTEs received from SAT | `contador@` | §15 |
| 14 | 3 | Stock, low flags and a transfer | `compras@`, `logistica@` | §16 |
| 15 | 4 | Books, statements, purchases and sales books, result by dimension | `contador@` | §17 |
| 16 ★ | 4 | Dashboards: Inicio, Junta directiva, Centro de control | `admin@` | §18 |
| 17 | 3 | Users, profiles, audit log | `admin@`, `auditor@` | §19 |

**The acts are independent of each other;** inside a section follow the order of the steps. The only chains across sections: a supplier must be *Activo* (§6) before an order uses it (§7), and an order must be *Aprobada* before it is invoiced (§8, §15). Every figure you quote moves as you do the acts (§18 says which).

**The controls "the author cannot approve or void":** a person who holds both permissions and did the first step sees the next button disabled with a note ("Usted … : otra persona debe …"); a person who lacks the permission sees no button. `admin@` holds every permission, so it is the one to use when you want to show the disabled button. The server refuses in both cases.

---

## 3. Sign-in, Inicio and the shell

**Say:** "BBA CORE is a multi-company ERP. People sign in with their email; the system knows which company they belong to, and what they may do depends on their profile, decided on the server, not only hidden in the screen. The first page, Inicio, is different for each person: it shows what is waiting for *them*."

**Do**
1. Open `http://localhost:4200`. Page **"Ingresar"**: type **Correo electrónico** `externo@example.test` and **Contraseña** (see §1.2) → **Ingresar**.
2. The step **"Elija la empresa"** appears: this person has users in two companies. Click **Empresa Demo, S.A.**
3. **Inicio** greets the person ("Le damos la bienvenida, …"). As an auditor they see "Por atender → Nada por atender.", **"Resultado del año"** (tag **Preliminar**; Ventas netas, Costo de ventas, Gastos de operación, Resultado, Margen bruto and Margen neto, the two margins with a level tag), the chart **"Ventas y resultado por mes"** (one column per month of 2026 and a line for the result; **Ver tabla** shows the numbers), **"Liquidez"**, **"Saldos"**, **"Ver también"** and last **"Su sesión"** with company, user, email and profile. Open the side menu: only reading entries. There is no **Nueva partida** button anywhere.
4. Side menu foot → **Salir** → **Salir**. Sign in as `admin@example.test`. Now "Por atender" lists the work of every area (§1.3); each line is a link.

**Expect:** the side menu has a search box (*Buscar módulo o reporte...*) and fourteen groups, in order: *Dashboards* (it holds **Inicio**), *Finanzas y Contabilidad, Cuentas por pagar, Compras, Ventas y Facturación, Tesorería y Bancos, Inventarios de mercadería, Fijación de precios, Activos Fijos, Nómina y Operación, Integraciones, Reportería, Auditoría y Control, Configuración*. One group is open at a time, the one that holds the current page. Entries for screens not built yet show greyed with *Próximamente* and do not open. A group where the person may open nothing is hidden. The top bar has a light/dark toggle. The foot has the user, **Cambiar contraseña** and **Salir**.

**Show once:** sign in as `sinperfil@example.test`: "Todavía no tiene accesos asignados en esta empresa" and an empty menu. Typing a URL such as `/contabilidad/partidas` as that user gives **"Sin acceso"**.

**Wrong password:** the message is the same for an unknown email, a wrong password and an inactive user ("El correo o la contraseña no son correctos."): the system never says which one failed.

**The date picker "Fecha"** on Inicio shows the figures as of an earlier day (not before 1 January 2026). Some tiles then say "Algunas cifras solo se muestran a la fecha de hoy."

---

## 4. Chart of accounts, dimensions, numbering (Organización and Contabilidad)

**Say:** "The chart is the official V41 nomenclature. Each posted line can also carry dimensions: branch, cost centre, business line, project. Some accounts require them."

**Do** (as `admin@`)
- **Side menu → Finanzas y Contabilidad → Plan de cuentas.** Family drawers (Activo … Gastos), search "Buscar por código o nombre" (try `caja`). Click an account such as `411010101` *Ventas de Abarrotes*: it requires **cost centre** and **business line** (defaults 02 Ventas and 05 Abarrotes).
- Button **Cuentas del sistema** → the roles other modules post to (Caja, Banco, IVA crédito fiscal, Inventario, Proveedores, Clientes, Ventas, Costo de ventas, Clientes tarjetas de crédito, Comisiones por tarjetas, Diferencias de caja, …). This is how a sale, a bank movement or an invoice knows its accounts. "ISR retenido por pagar" has no account yet (waiting for the accountant).
- **Side menu → Finanzas y Contabilidad → Dimensiones y centros de costo.** Tabs *Regiones y sucursales*, *Centros de costo*, *Líneas de negocio*, *Proyectos*. Create one live: tab **Proyectos** → **Nuevo proyecto** → Código `001`, Descripción `Remodelación sucursal Zona 12` → save. (Projects start empty.)
- **Side menu → Configuración → Series de numeración.** Read-only: the last number issued per type this year (`DI`, `AJ`, `AP`, `RV`, `IN`, `EG`, `TB`, `CO`, `CMP`, `PAG`, `OC`, `PRV`, `CLI`, `VTA`, `VE`, `REC`, `CAJ`, `TRA`, …), with no gaps.

**Expect:** a toast such as "Región … creada"; a code never changes once created; a value that is already used can be inactivated but not deleted.

---

## 5. Accounting: journal entries and periods

**Say:** "A posted entry is never edited or deleted. A mistake is corrected by voiding it, which creates a reversal entry; both stay visible. A closed month refuses new entries. The history of the year is here too: one summary entry per month, as a migration of the earlier books would load them."

### 5.1 Post an entry (accountant)

**Do** (sign in as `contador@`): **Side menu → Finanzas y Contabilidad → Partida de diario**.

| Field | Type |
|---|---|
| Fecha | today (DD/MM/AAAA; today is the default) |
| Concepto | `Venta de contado de abarrotes` |
| Referencia | `FAC-0001` |
| Line 1: Cuenta / Debe | `111010101` Caja Tienda / `1250.00` |
| Line 2: Cuenta / Haber | `411010101` Ventas de Abarrotes / `1250.00` |

Money is typed in quetzales. Picking the sales account fills **Centro de costo** `02` and **Línea de negocio** `05` automatically (the account requires them). The footer shows the totals and "La partida cuadra." → **Contabilizar**.

**Expect:** a toast "Se contabilizó la partida DI-2026-0000NN." and a banner with **Ver la partida**. The number is assigned by the system (the next free one).

### 5.2 Show the guards (same screen)
- Make it unbalanced (Haber `1200.00`): the status line reads "Diferencia de …" and **Contabilizar** stays disabled.
- Date `15/12/2027` → after posting: "No se ha abierto el ejercicio de esa fecha." (2027 is not opened.)
- A line on `211010101` Proveedores Locales (flagged *Proveedor* on its account card, slice 12e): **Contabilizar** waits for **Socio de la partida** ("Una cuenta de la partida exige un socio: elíjalo."); pick `Distribuidora La Económica, S.A.`. The **Clase** select offers Diario, Ajuste and Apertura.

### 5.3 Void it (finance manager)
Sign in as `finanzas@`. **Side menu → Finanzas y Contabilidad → Partidas** → click the entry you just posted → **Anular partida** → Motivo `Error en el importe de la venta` → **Anular partida**.

The dialog also asks **Fecha de la reversión**, today's entry date by default; a later date in an open month dates the reversal
there (slice 12e, ADR-0021).

**Expect:** the original is **Anulada**, a reversal `RV-2026-…` ("Reversión") appears with links **Ver la reversión** / **Ver la partida original**. The accountant has no void button: one person posts, another corrects ("Usted registró esta partida: debe anularla otra persona." even for the administrator).

Open the monthly entries too (Partidas, filter by date, say 28 of a month): `Resumen de ventas de …`, `Costo de ventas de …` carry a branch, cost centre and business line on each line; that is where the region charts of §18 come from.

### 5.4 Close and reopen a month (finance manager)
1. **Side menu → Finanzas y Contabilidad → Períodos contables** (2026). On **Octubre** → **Cerrar** → confirm. The row shows *Cerrado*.
2. As `contador@`, **Nueva partida** with Fecha `15/10/2026`, any balanced entry → "El período contable está cerrado."
3. As `finanzas@`, **Reabrir** on Octubre with Motivo `Ajuste autorizado por gerencia`.

**Expect:** both the close and the reopen are critical events in the audit log (§19). A year that is not opened (use the year arrows to 2027) offers **Abrir ejercicio 2027**. The current month's close is held while a cash close waits for review (`CAJ-2026-000002`): **Centro de control** says so (§18).

---

## 6. Suppliers and their approval

**Say:** "A supplier cannot be used in a purchase until two other people have checked it: one validates, another approves. The person who requested it can do neither. This is segregation of duties and it is enforced by the server."

**Where:** **Side menu → Cuentas por pagar → Maestro de proveedores** and **→ Aprobación de proveedores**.

### 6.1 Request a supplier (buyer)
As `compras@`: **Proveedores → Nuevo proveedor**. The dialog has four sections.

| Section | Field | Type |
|---|---|---|
| General | Razón social* | `Comercial Los Pinos, S.A.` |
| General | Nombre comercial | `Los Pinos` |
| General | NIT* | `7654321K` (digits and K; stored without hyphens; unique per company) |
| General | Productos o servicios que suministra | `Abarrotes` |
| Fiscal | Régimen de ISR / IVA | leave the defaults (*Sobre utilidades*, *General 12 %*) |
| Fiscal | Verificaciones | switch **on** all four: *Perfil fiscal (RTU) verificado*, *Documentación legal revisada*, *Due diligence completada*, *Conflicto de interés revisado* |
| Contabilidad | Tipo de compra habitual | *Inventario* (default; then no debit account is needed) |
| Crédito y pagos | Límite de crédito | `25000.00` (quetzales; `0` means no limit) |
| Crédito y pagos | Días de crédito | `30` |
| Crédito y pagos | Método de pago | **Cheque** (a transfer would also need verified bank data) |

→ **Enviar a revisión**. Toast "Se envió el proveedor a revisión." The supplier gets code `PRV-2026-00000N` and the state **Pendiente de revisión**.

### 6.2 Validate and approve
- As `revisor@`: **Aprobación de proveedores → Por revisar** → open the supplier → **Validar** → confirm. State **Pendiente de aprobación**.
- As `logistica@`: **Por aprobar** → open → **Aprobar** → confirm. State **Activo**: "Ya puede usarse en compras."

**Shortcut with seeded data:** `PRV-2026-000003` (*Servicios de Limpieza Brillante*) is waiting for `revisor@`, and `PRV-2026-000004` (*Transportes Rápidos del Sur*) for `logistica@`.

**Show the control:** request a supplier as `admin@` (as in 6.1), then open it as `admin@`: **Validar** is disabled with "Usted envió esta solicitud: otra persona debe revisarla." (`compras@`, who has no review permission, has no **Validar** at all.)

**Watch-outs**
- `revisor@` must not edit the supplier before validating: anyone who edited it during the round cannot validate it.
- A missing verification shows a banner "Falta para validar".
- *Rechazar* asks for a reason; the buyer then sees **Corregir y reenviar**.
- Blocking (as `logistica@`: **Inactivar o bloquear**, needs a reason) is refused if the supplier has payables ("…saldo de Q … en cuentas por pagar"). The seeded `PRV-2026-000005` is already *Bloqueado*.
- The supplier page ends with **Historial de aprobación** and, for finance users, the payable balance and credit use.

---

## 7. Purchase orders by amount

**Say:** "How many people must approve an order depends on its amount. Up to Q5,000 the reviewer alone approves. Up to Q25,000 a manager also authorises. Above that, only the administrator can. The count is fixed by the database from the total, so nobody can shortcut it."

| Level | Total (IVA included) | Chain |
|---|---|---|
| 1 | up to Q5,000.00 | buyer submits → reviewer reviews = **Aprobada** |
| 2 | Q5,000.01 to Q25,000.00 | … → reviewer reviews → logistics manager **authorises** |
| 3 | above Q25,000.00 | … → reviewer reviews → **administrator** authorises |

**Where:** **Side menu → Compras → Operaciones de compra**.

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
| Line: Precio unitario (IVA incluido) | `2.40` |

The footer shows **Total (IVA incluido)** `Q2,400.00` and "Nivel 1". **Guardar borrador** saves it as **Borrador** with number `OC-2026-00000N`; **Enviar a revisión** (confirm) moves it to **Pendiente de revisión**. After submission it cannot be changed.

### 7.2 Review and authorise
The list's trays **Por revisar** and **Por autorizar** show the orders waiting for each person's step. Up to Q25,000.00 an order takes one step (R3, slice 12c); above, two.
- `revisor@`: tray **Por revisar** → open the order → **Revisar** → confirm. Level 1: **Aprobada** ("Se aprobó la orden."). Level 3: **Pendiente de autorización**. A level-2 order is not in this tray and shows no **Revisar**.
- `logistica@`: tray **Por autorizar** → open a level-2 order (still *Pendiente de revisión*) → **Autorizar** → confirm → **Aprobada**.
- Level 3 (`OC-2026-000003`, Q28,800.00): as `logistica@` **Autorizar** is disabled with "Requiere autorización de Dirección." Sign in as `admin@` → **Autorizar** → **Aprobada**.

**Seeded orders to use live**
- `OC-2026-000004` (Q900.00, *Pendiente de revisión*): `revisor@` → **Revisar** → *Aprobada*.
- `OC-2026-000005` (*Borrador*): `compras@` opens it → **Editar** → **Guardar y enviar a revisión**.
- `OC-2026-000003`: `admin@` → **Autorizar**.
- `OC-2026-000002` (*Aprobada*): invoice it in §8. `OC-2026-000006` (*Aprobada*) is for §15.

**Rejecting:** **Rechazar** needs a reason and ends the order (*Rechazada*); a new order must be prepared. An *Aprobada* order with nothing invoiced can be **Cancelada** by the reviewer or manager.

**Watch-outs:** an order posts nothing to the ledger and moves no stock; it only authorises the purchase. A supplier that is not *Activo* is refused. **Do not invoice `OC-2026-000003` live:** its Q28,800.00 exceeds the Q25,000.00 credit limit of the seeded suppliers (error `La factura excede el límite de crédito del proveedor`, with the limit, the balance and the invoice amount).

---

## 8. Supplier invoices, payables and payments

**Say:** "When the supplier's invoice (FEL/DTE) arrives, the accountant records it, optionally against an approved order. It posts to the books at once: stock comes in at cost, IVA credit is separated, and the debt to the supplier is created with its due date. Paying it takes two people: treasury prepares the payment, a finance manager approves it, and only then does it post."

**Where:** **Side menu → Compras → Facturas de proveedor**, **Cuentas por pagar → Saldos y vencimientos** and **Cuentas por pagar → Pagos a proveedores**.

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
The demo data leaves `OC-2026-000007` (Q1,200.00, *Aprobada*, 200 of AB-004 at Q6.00) billed by an invoice at Q6.30, dated today: it is **Por autorizar** (the invoice list's chip), posts nothing yet, and its order's page shows the 200 units under **Retenido**.
- `logistica@` opens the invoice: **Diferencias con la orden** shows the price row (Q6.00 ordered, Q6.30 invoiced per unit). **Autorizar** → confirm posts it ("Se autorizó y contabilizó la factura … con la partida …"). Or **Rechazar diferencia** with a reason → *Diferencia rechazada* ("Compras debe revisar la orden.").
- After a rejection, `compras@` opens the order → **Revisiones** → **Proponer revisión**: the rejected invoice, line 1's price `6.30`, a reason → *Pendiente de revisión* ("Se propuso la revisión 1; espera su aprobación."). Meanwhile the order is held: nothing of it is recorded, authorised or compared. The list's tray **Revisiones por aprobar** shows it.
- `revisor@` → **Revisar** on the revision (Q1,260.00, level 1, one step) → *Aprobada*: line 1 now reads Q6.30. (A level-2 revision is `logistica@`'s **Autorizar**.)
- `contador@` opens the invoice → **Comparar con la orden** → it now matches and posts. **Descartar** (with a reason) drops a waiting invoice instead; its DTE can be recorded again.
- **Watch-outs:** the recorder (`contador@`) never authorises or rejects it; a waiting invoice holds its month open, so do not try to close this month while it waits.

### 8.2 Show the guards
- Record an existing invoice again (same supplier, same **Serie** and **Número** as one in the list, e.g. `DM` and `1001`): "Esta factura ya fue registrada para el proveedor" with a link **Ver la factura registrada**.
- The person who recorded an invoice cannot void it. `contador@` records but has no void permission, so it has no **Anular factura** button. Record an invoice as `admin@` and open it as `admin@`: the button is disabled with "Usted registró esta factura: debe anularla otra persona." As `finanzas@`: **Anular factura** (reason) reverses the entry, takes the stock out and gives the order's quantities back; the invoice stays visible as **Anulada**.
- A direct invoice (no order) for an expense: leave **Facturar una OC** empty, line Tipo *Gasto o servicio*, Descripción `Papelería y útiles`, **Cuenta** `612010109`, Cantidad `1`, Precio `1500.00`.

### 8.3 Payables
**Cuentas por pagar** (as `contador@`, `finanzas@`, `tesoreria@` or `auditor@`): total payable and the **Antigüedad** chart (one column per bucket: *Corriente*, *1–30 días*, *31–60 días*, *61–90 días*, *Más de 90 días*; **Ver tabla** for the numbers), then the table per supplier. Because the three old invoices are unpaid, the older buckets have bars. Click a supplier to see its invoices. The row action is **Pagar**; **Estado de cuenta** (slice 15a, for who reads both invoices and payments, such as `finanzas@`) opens the supplier's statement: opening balance, invoices, payments and voids with a running balance, the open invoices with their DTE, **Imprimir** and **Descargar CSV**.

### 8.4 Pay a supplier (two people)
1. As `tesoreria@`: **Cuentas por pagar** → on *Distribuidora La Económica* **Pagar**, or **Pagos a proveedores → Registrar pago** and choose the supplier. In the table «Facturas pendientes del proveedor» click **Pagar saldo** on `CMP-2026-000012` (Q1,200.00).
2. Fields: **Cuenta bancaria** `BI Monetaria principal`; **Método** *Transferencia* (La Económica has verified bank details; *Papelería El Estudiante* does not, so only **Cheque** is offered for it); **Referencia** `TRF-4411`; **Fecha del pago** today. Footer «Total del pago · facturas: 1» → **Enviar a aprobación**. Toast "Se envió a aprobación el pago PAG-2026-0000NN."
3. Show the control: as `admin@` prepare any other payment the same way and open it: **Aprobar** is disabled with "Usted preparó este pago." (`tesoreria@` has no **Aprobar** at all.) (The server bars the preparer from approving *and* rejecting.) Leave it waiting for the finance manager, or let `finanzas@` reject it.
4. As `finanzas@`: **Pagos a proveedores** (filter *Por aprobar*) → open `PAG-2026-000009` (or the new payment) → **Aprobar** → confirm "Al aprobarlo, el pago se contabiliza ahora y baja el saldo de sus facturas." Toast "Se aprobó y contabilizó el pago … con la partida EG-…."

**Expect:** the invoice shows **Pagada** when its balance reaches zero and its page has a «Pagos» section. A paid invoice cannot be voided: "La factura tiene pagos aplicados: no se puede anular. Anule primero sus pagos." As `finanzas@`, **Anular pago** (reason) reverses a posted payment; whoever prepared it cannot void it ("Usted preparó este pago: debe anularlo otra persona."), the approver can.

**Guards to show:** paying more than what is available ("Supera lo disponible: saldo Q …, en pagos pendientes Q …"); a cheque number already used on the bank account ("Ese número de cheque ya se usó en la cuenta bancaria (PAG-…)."); a transfer to a supplier whose bank data is not verified.

**Not built:** ISR/IVA withholding (a supplier that requires it is refused), credit notes, receiving goods.

---

## 9. Customers and their approval

**Say:** "Customers go through the same two-person approval as suppliers: one person requests, another validates, another approves. And the system will not validate a customer whose tax profile has not been verified."

**Where:** **Side menu → Ventas y Facturación → Clientes** and **→ Aprobación de clientes** (tabs **Por revisar** and **Por aprobar**).

**Do**
1. As `ventas@`: **Clientes** (the list has tiles *Clientes, Activos, Por revisar, Por aprobar, Inactivos o bloqueados* and the open portfolio). Open *Constructora Altiplano, S.A.* (`CLI-2026-000005`). The page shows it **Pendiente de revisión** with the sections General, Crédito (Q100,000 credit, 60 days), Fiscal, Contabilidad, Sucursal y dimensiones.
2. As `revisorventas@`: **Aprobación de clientes → Por revisar** → open it → **Validar** → confirm. **Refused:** "El cliente no cumple los requisitos para validarse o aprobarse: falta verificar su perfil fiscal…" (the RTU mark is off).
3. As `ventas@`: **Editar** → switch **on** "Perfil fiscal verificado (RTU)" → **Guardar**. Toast "Se guardó el cliente y quedó pendiente de revisión." (A change of a sensitive field restarts the round, and the person who edited can no longer validate it.)
4. As `revisorventas@`: **Validar** → confirm. Toast "Se validó el cliente." State **Pendiente de aprobación**.
5. As `comercial@`: **Por aprobar** → open → **Aprobar** → confirm. Toast "Se aprobó el cliente. Ya puede usarse en ventas." State **Activo**.

**Shortcut with seeded data:** `CLI-2026-000006` (*Farmacia La Salud*) waits for `comercial@`.

**Show the control:** the person who sent a request cannot validate it, and the one who validated cannot approve: as `admin@` request a customer, open it: **Validar** is disabled with "Usted envió esta solicitud: otra persona debe revisarla."; after another person validates it, **Aprobar** is disabled for whoever validated ("Usted validó esta solicitud: otra persona debe aprobarla."). `ventas@` has no **Validar** or **Aprobar** at all.

**More to show:** **Rechazar** asks for a reason ("Motivo del rechazo"); **Inactivar o bloquear** is refused if the customer owes money ("El cliente tiene un saldo de Q … en cuentas por cobrar…"); *Consumidor Final* (`CLI-2026-000001`) cannot be changed or stopped; *Comercial San Andrés* is *Bloqueado* ("Cheques rechazados en revisión."); *Fundación Educativa Maya* is exempt from IVA (its constancia is valid to the end of next year).

---

## 10. Sale invoices with FEL, the void and the sales book

**Say:** "A sale is issued, sent to the tax certifier (FEL) and posted to the books in one step: the sale entry, the cost entry and the stock leaving. It needs no approval. Here the certifier is a simulator, so every sale certifies at once. A sale is never deleted, only voided, and never by the person who issued it."

**Where:** **Side menu → Ventas y Facturación → Facturación y ventas**; the book is **Reportería → Libro de ventas**.

### 10.1 Issue a credit sale (sales assistant)
As `ventas@`: **Facturas de venta** (filters *Estado FEL*, *Contado y crédito*, *Saldo*; chips *Pendiente de certificar, Certificada, Rechazada, Anulación pendiente, Anulada*) → **Nueva factura**.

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
- **Customer not active:** *Farmacia La Salud* or *Comercial San Andrés* are not offered, or are refused.
- **Consumidor Final:** a sale of Q2,500.00 or more is refused ("únicamente para montos menores a Q 2,500.00…"; the form says so).
- A cash sale with no open cash session: "Abra su caja en la sucursal 0101 antes de recibir efectivo o tarjeta." (see §12).
- Not enough stock: "No hay existencia suficiente de … en la sucursal … para esa cantidad."

### 10.3 Void (finance manager)
Show the control: issue a small sale as `admin@` and open it as `admin@`: **Anular venta** is disabled with "Usted emitió esta factura: debe anularla otra persona." (`ventas@` and `contador@` have no void permission, so they have no button.) As `finanzas@`: open the sale → **Anular venta** → Motivo `Cliente equivocado` → confirm. Toast "Se anuló la factura VTA-… y se canceló su DTE." The sale is **Anulada**, its entries reversed and its stock returned. A sale with receipts applied cannot be voided: "Tiene cobros aplicados: anúlelos primero." The sale of the seeded story `VTA-2026-000004` is already voided.

### 10.4 The sales book
**Reportes → Libro de ventas**: columns Fecha, Tipo Doc., Serie, Número, Interno, NIT, Cliente, Bienes, Servicios, Exentas, Exportación, IVA, Total; a voided DTE appears as an **Anulada** row; footer «TOTALES · n VIGENTES · m ANULADAS»; **Imprimir** and **Descargar CSV**. The default month is today's; the credit sales of the last days may fall in the previous month, so pick **Noviembre** as well.

### 10.5 Quotes (seller; slice 15a, written from the code, not rehearsed)
**Ventas y Facturación → Cotizaciones**: chips *Abiertas, Vencidas, Convertidas, Anuladas*; a quote reads *Vencida* once its validity ended and is still convertible at the day's prices.
1. As `ventas@`: open `COT-2026-000001` (the prospect's). **Imprimir** shows the print layout without the menu (the browser saves it as a PDF).
2. **Editar**: change *Validez (días)* to `30`, add a line `SV-001` × `2` → **Guardar cambios**; the total changes and the version moves on.
3. **Convertir a venta** opens **Nueva factura** with the quote's branch, discount and lines at the quoted prices, and a note: the quote is a prospect's, so pick an active customer (or *Consumidor Final* under Q2,500.00); **Solicitar cliente** opens the customer request with the prospect's name and NIT. The quote carries a discount, a manual discount on the sale: **Emitir factura** asks for the supervisor first (*Autorización del supervisor*, the commercial manager, as in the price changes of slice 12d), and so does any line whose quoted price differs from its list price at the branch. Issue it as in §10.1: the quote turns *Convertida* and the sale's page links it.
4. **Anular** (with a reason) on another open quote: it keeps its number and shows who cancelled it and why.

**Say:** "A quote moves no stock, credit or account; the sale checks everything again when it is issued. A quote carries no authorisation: a quoted price that differs from today's list price at the branch, or the quote's discount, needs the supervisor at conversion, as on any sale."

---

## 11. Receipts and the receivables aging

**Say:** "A customer's payment is applied to specific sales, oldest first. No advance payments: everything received is applied. A returned cheque brings the debt back."

**Where:** **Side menu → Ventas y Facturación → Cuentas por cobrar** and **→ Cobros**.

**Do**
1. **Cuentas por cobrar** (as `tesoreria@`): total owed, the **Antigüedad** chart (every sale is *Corriente*: sales cannot be dated more than five days back), then the table by customer (Hotel del Lago Q5,070.00, Fundación Maya Q1,590.00). Row actions **Cobrar** and **Ficha**; **Descargar CSV**.
2. On *Hotel del Lago* **Cobrar** → **Registrar cobro**: **Forma de cobro** *Transferencia*, **Cuenta bancaria** `BI Monetaria principal`, **Referencia** (labelled "Número de transferencia") `TRF-7001`, **Monto recibido** `2000.00`, **Fecha del cobro** today. In the table «Facturas con saldo» click **Aplicar a las más antiguas**; «Aplicado» and «Por aplicar» match. → **Registrar cobro**.
3. Toast "Se registró el cobro REC-2026-0000NN por Q 2,000.00 con la partida IN-…." Open the receipt.

**Show the controls**
- An amount that is not fully applied: "…no se registran anticipos."
- `tesoreria@` records receipts but has no **Anular cobro**; a receipt you record as `admin@` shows it disabled ("Usted registró este cobro: debe anularlo otra persona."). As `finanzas@`: **Anular cobro** (Motivo) → "Se anuló el cobro" and the sale's balance comes back.
- The returned cheque is in §14 (it starts from the bank's line).

**Statement of account (slice 15a):** as `finanzas@` (it needs both `sale.read` and `receipt.read`), **Estado de cuenta** on the hotel's aging row (or on the customer's page): the range (1 January to today by default), the tiles *Saldo inicial, Cargos, Abonos, Saldo final*, every sale, receipt, void and returned cheque with its running balance, and the open sales; **Imprimir** and **Descargar CSV**. The closing balance is always the aging's figure for that customer at the range's end.

Cash receipts (**Forma de cobro** *Efectivo*) need the recorder's open cash session at the chosen branch.

---

## 12. Counter, cash sessions and the review of a close

**Say:** "A cashier works through a cash session: opens it with a float, sells at the counter, deposits to the bank, and closes it by counting the cash. A small shortage posts by itself; a large one waits for another person's review before it posts. The person who opened the cash cannot review it."

**Where:** **Side menu → Ventas y Facturación → Facturación tienda · POS**, **→ Caja** and **→ Sesiones de caja**.

### 12.1 Open, sell, close (cashier)
1. As `cajero@`: **Caja** → **Abrir caja**: Sucursal `0101`, **Fondo inicial de efectivo (Q)** `300.00`. Toast "Caja CAJ-2026-0000NN abierta con un fondo de Q 300.00." The session tiles: Fondo inicial, Ventas en efectivo, Cobros en efectivo, Depósitos (−), Efectivo esperado, Ventas con tarjeta.
2. **Punto de venta**: search "Buscar producto" `agua`, add `AB-001 Agua pura 600 ml` × `6`; add `AB-005 Aceite vegetal 1 L` × `1`. Payment «¿Cómo paga el cliente?» *Efectivo*, **Efectivo recibido (Q)** `100.00`; **Vuelto** shows. → **Emitir factura**. Toast "Se emitió la factura VTA-…: certificada. Vuelto: Q …."
3. Make a second sale paying by **Tarjeta**. Then **Limpiar ticket** shows the counter reset.
4. **Guard:** a sale to *Consumidor Final* of Q2,500.00 or more is refused (add `SV-001` × `120`).
5. **Registrar depósito**: the account `BI Monetaria principal` (not BAC: keep BAC's December statement as loaded, §14), **Monto del depósito (Q)** `100.00` (the float cannot be deposited: "Disponible para depositar" says how much there is), **Número de boleta** `BOL-9001`.
6. **Cerrar caja / arqueo**: type **Conteo físico de efectivo (Q)** equal to **Efectivo esperado** → toast "Caja … cerrada: cuadra." (A shortage inside Q100.00 posts at once and says "se registró la partida"; Observaciones are required when there is a difference.)

### 12.2 Review a close that is over the limit (treasury)
`CAJ-2026-000002` (Escuintla) closed with a shortage of Q350.00, above the Q100.00 limit, so it waits and posted nothing. As `cajero@` open it: **Revisar cierre** is disabled ("Usted abrió esta caja: debe revisarla otra persona."). As `tesoreria@` (or `contador@`, `admin@`): **Sesiones de caja** (filter the state *Pendiente de revisión*) → open it → **Revisar cierre** → **Confirmar cierre** with «Motivo de la revisión» `Conteo verificado con el cajero`. The shortage posts to *Diferencias de caja* (an `EG` entry). **Rechazar cierre** would reopen it for a new count.

**More to know**
- **Límite de diferencias** (as `admin@`, **Guardar límite**) sets the Q100.00 limit; `admin@` is the only one who changes it.
- A session's deposit appears as a book item of the bank account; it is what the reconciliation of §14 matches (`CAJ-2026-000001` deposited Q246.00 to BAC).
- A closed session's deposit can be corrected when the bank credited something else (**Corregir depósito**: "Se acreditó en otra cuenta", "…menos o nada", "…más"); it is not part of the scripted path.
- `finanzas@` reads sessions but cannot review or void them (no cash operation permission).

---

## 13. Treasury: bank accounts and movements

**Say:** "Every bank movement posts its journal entry at once, so the bank balance always agrees with the books. There is no approval for a movement, but only the finance manager can void one: the person who records is not the person who voids."

**Where:** **Side menu → Tesorería y Bancos → Posición bancaria** and **→ Movimientos bancarios**.

### 13.1 Bank accounts (finance manager)
As `finanzas@`: **Cuentas bancarias** lists *BI Monetaria principal* (Banco Industrial) and *BAC Monetaria quetzales*, with **Saldo**. To create one: **Nueva cuenta bancaria**.

| Field | Type |
|---|---|
| Nombre* | `BI Ahorro reserva` |
| Banco* | `Banco Industrial` |
| Tipo | *Ahorro* |
| Número de cuenta* | `000-998877-1` |
| Cuenta contable* | an active asset posting account no other bank account uses, e.g. `111020104` |

### 13.2 Record a movement (treasury clerk)
As `tesoreria@`: **Movimientos bancarios → Registrar movimiento**.

| Kind (Tipo) | Other fields | Entry posted |
|---|---|---|
| **Depósito** | Cuenta bancaria `BI Monetaria principal`, Fecha today, Monto `5000.00`, Referencia `BOL-884600`, Concepto `Cheques depositados en tránsito`, Cuenta contrapartida `111020115` (Depósitos en tránsito) | `IN-…` Debe bank / Haber the counterpart |
| **Nota de débito bancaria** | Monto `75.00`, Referencia `ND-5570`, Contrapartida `613010102` (Comisiones Bancarias) | `EG-…` Debe fee / Haber bank |
| **Nota de crédito bancaria** | Monto `120.00`, Contrapartida `613010201` (Intereses Ganados) | `IN-…` |
| **Transferencia entre cuentas propias** | Cuenta destino the account you created in §13.1 (`BI Ahorro reserva`), not `BAC` before §14 | `TB-…` Debe destination / Haber source |

**Cash never reaches the bank through a movement:** the accounts named by a system role (Caja, Ventas, …) are refused as the other side ("REFERENCE_NOT_ALLOWED"). Cash gets to the bank only through a cash session's deposit (§12). There is no withdrawal kind; a fee is a debit note against the expense account.

**Expect:** toast "Se registró el movimiento IN-2026-0000NN."; the account page shows the new **Saldo**, and **Ver libro mayor** opens its ledger. `tesoreria@` sees the entry number as text; `finanzas@` and `admin@` can open it.

### 13.3 Void a movement
As `finanzas@`: open the movement → **Anular movimiento** → Motivo `Depósito duplicado` → **Anular**. The movement is **Anulado**, the original entry **Anulada**, and an `RV-…` reversal restores the balance. `tesoreria@` has no such button. A movement matched in a **closed** bank reconciliation cannot be voided: "No se puede anular: la partida está conciliada en la conciliación bancaria cerrada de …"

---

## 14. Bank reconciliation and card settlement

**Say:** "The bank's statement is matched line by line with what the books say. The system proposes the pairs; a person confirms. Whatever the bank did that the books do not know yet, such as a card payout, a returned cheque or a fee, is recorded right from the bank's line, already matched. When the statement and the books agree the month is closed, and a closed month cannot be disturbed: nothing matched in it can be voided."

**Where:** **Side menu → Tesorería y Bancos → Conciliación diaria / semanal** and **→ Liquidaciones de tarjetas**. **Who:** `tesoreria@` imports, matches and closes; `finanzas@` (or `admin@`) reopens.

**Show first (as `tesoreria@`):** open **Conciliación bancaria**: BAC's November statement is **Cerrado** (two lines matched: the transfer in and the cheque out). **Estado de conciliación** is its report.

### 14.1 Import the December statement
1. **Importar estado de cuenta**. Cuenta `BAC Monetaria quetzales`, month the current one, origin **Archivo CSV**.
2. Choose `docs/demo/out/estado-de-cuenta-bac-<mes>.csv`. The «Columnas del archivo» section is filled from the headers (Fecha, Descripción, Referencia, Débito, Crédito, Saldo): keep **La primera fila tiene los nombres de las columnas**, **Formato de fecha** `DD/MM/AAAA`, **Separador decimal** `.`, «Débito y crédito en columnas separadas». **Vista previa** shows six lines → **Importar**.
3. Toast "Se importaron 6 líneas al estado de cuenta de {mes}." (Typed lines, **Digitar líneas**, use «Crédito (entra dinero)» and «Débito (sale dinero)».)

### 14.2 Match what the books know
The statement page «Conciliación BAC · {mes}» has «Estado de cuenta» (the bank's lines) beside «Libros» (the book items), figures at the top (Saldo inicial Q8,500.00, Saldo según libros …) and tabs **Pendientes / Conciliadas / Descartadas**.

Click **Sugerencias**: three pairs, each with its reason («Misma referencia»): the cash deposit `BOL-…` (Q246.00), the transfer from Hotel del Lago `TRF-HL-…` (Q3,464.00) and the cheque deposit `48213` (Q2,932.50). → **Confirmar todas (3)**. Toast "Se confirmaron 3 sugerencias."

### 14.3 Record what the books do not know yet (from the line)
Three lines stay pending. Each one has a button on its row:

| Line | Button | What to type | Result |
|---|---|---|---|
| `ABONO LIQUIDACION TARJETAS` (Q232.56) | **Liquidación** | Procesador `Visanet`; Referencia del procesador as the line; Bruto `241.00` (the card sales of the session); Comisión `8.44`; Neto `232.56` fills in; Concepto `Liquidación de ventas con tarjeta` → **Registrar** | Toast "Se registró la liquidación IN-…". The card receivable of Q241.00 clears (the gross cannot exceed it) |
| `CHEQUE RECHAZADO 48213` (−Q2,932.50) | **Cheque devuelto** | Reason `Cheque rechazado por fondos insuficientes` (the dialog offers **Bloquear cliente**) | The receipt becomes **Devuelto**, an `EG` entry reverses the collection, and Fundación Maya owes the sale again |
| `COMISION MANEJO DE CUENTA` (−Q35.00) | **Movimiento** | Tipo *Nota de débito bancaria*; Contrapartida `613010102`; Concepto `Comisión por manejo de cuenta` | Toast "Se registró el movimiento … y se concilió con la línea." |

### 14.4 Close, and the control over the close
1. **Cerrar conciliación**: the dialog asks **Saldo final según el banco** («El saldo final que imprime el estado de cuenta del banco»): type the last **Saldo** of the file. It warns that the matched entries cannot be voided until another person reopens the month. Toast "Se cerró la conciliación de {mes}." (The close needs the typed balance to equal the opening balance plus the lines; a book item or a bank line still unmatched is allowed and is reported as outstanding.)
2. As `tesoreria@`, reopen is not offered (it needs the approver's permission). As `finanzas@`: **Reabrir conciliación** with a reason → "Se reabrió la conciliación de {mes}." (The person who closed it cannot reopen it: "Usted cerró esta conciliación: debe reabrirla otra persona.")
3. Show the lock: as `finanzas@` open **Movimientos bancarios** → the November transfer "Fondeo de la cuenta BAC" → **Anular movimiento**: refused, "No se puede anular: la partida está conciliada en la conciliación bancaria cerrada de 11/2026. Quien tenga permiso de aprobar en bancos debe reabrir ese mes primero." A closed month protects everything matched in it.

**Other controls to name:** a month cannot be matched while the previous one is open; a line already imported is refused when imported twice; a match whose amounts do not net to zero is refused; **Descartar líneas** drops lines that are not the company's.

**Not built:** foreign-currency accounts, cheque printing.

---

## 15. DTEs received from SAT

**Say:** "SAT lists every electronic invoice issued to the company. The accountant imports that file; the system compares each row with the suppliers, the orders and the invoices already recorded, and says what to do with it: record it in bulk, record it one by one against an order, or look at it first. Nothing is posted until someone records it."

**Where:** **Side menu → Finanzas y Contabilidad → DTE recibidos (SAT)**, as `contador@` (also `admin@`; `auditor@` reads).

**Do**
1. **Importar archivo de SAT** → «Archivo CSV de DTE recibidos» → choose `docs/demo/out/dte-recibidos-sat.csv` (CSV or TXT up to 5 MB; XLSX is not supported). The columns are found by their names (NIT emisor, Nombre emisor, Tipo de DTE, Serie, Número DTE, Número de autorización, Fecha emisión, Estado, Moneda, Total, IVA, IDP). **Separador decimal de los montos** `.` → **Vista previa** → **Importar**. Toast "Se importaron 6 DTE."
2. The **Lote de DTE recibidos** page shows tiles and the analysis of each row:
   - **Lista** ×3: a supplier of the company, no order, the supplier has a debit account (ready for bulk).
   - **Con OC sugerida** ×1: La Económica's invoice of Q2,240.00 matches the pending amount of `OC-2026-000006`.
   - **Excepción** ×1: an unknown NIT ("Ningún proveedor de la empresa tiene este NIT.").
   - **Anulada en SAT** ×1: SAT already cancelled it.
3. Click **Registrar listas (3)** (or tick rows and use **Registrar elegidas**) → **Sucursal** `0101` → **Registrar (3)** → confirm **Registrar facturas**. Toast "Se registraron 3 facturas."
4. On the **Con OC sugerida** row click **Registrar**: the invoice form opens filled and read-only from the DTE, with the order linked → **Contabilizar**. Toast "Se contabilizó la factura CMP-… con la partida CO-…." `OC-2026-000006` becomes **Facturada**.
5. On the **Excepción** row click **Descartar** (Motivo `Proveedor no registrado en la empresa`) → "Se descartó el DTE …", or **Crear proveedor** to start a supplier request with its NIT (it then goes through §6).

**Expect:** the batch tiles end with *Registradas* and *Descartadas*; the received DTE now counts as an invoice: the **Libro de compras** (§17) and **Cuentas por pagar** include it. A DTE already recorded or already linked to an invoice's authorisation cannot be recorded twice. The invoice's DTE type and the supplier's NIT and name come from the file.

---

## 16. Inventory

**Say:** "Every item belongs to a class and a family of one catalogue, and inherits from them the accounts its purchases and sales post to. Stock is kept per branch with an average cost; every change is a dated movement, so the inventory book can be reproduced for any cut date. Moving stock between branches needs a second person's authorisation."

**Where:** **Side menu → Inventarios de mercadería → Artículos / Productos | Existencias | Libro de Inventarios | Traslados de mercadería | Clases y familias**.

### 16.1 Look
- **Existencias**: a matrix of products by branch with a **Bajo** tag where stock is at or under the minimum. Toggle **Solo bajo mínimo**. Cost columns need a role with cost access (`logistica@`, `contador@`, `finanzas@`, `auditor@`, `admin@`; not `compras@`).
- **Artículos / Productos**: the list, with a thumbnail where an item has a photo (none has one after the load: §16.5). Click `AB-001 Agua pura 600 ml`:
  - **Datos del producto**: its class and family (`AB/BEB Bebidas`), origin, main supplier, desired coverage and its uses (**Compras**, **Ventas**, **Consumo interno**);
  - **Precios por volumen** (Q4.50, Q4.00 from 24 units), **Existencia por sucursal**, **Cuentas que se aplican** (§16.4), **Compras** (its purchase history, §16.4) and the **Kardex** (movement history with running balance and value). The sales and counter sessions you just ran appear there as exits, and the invoices as entries.
- **Libro de Inventarios**: type **Fecha de corte** (DD/MM/AAAA, e.g. today) → quantity, average cost and value per product and branch, **Descargar CSV** and **Imprimir**. The total agrees with **Inventario** in the ledger (Q28,676.14 on the load date).

### 16.2 The catalogue: classes and families
**Clases y familias** (menu **Inventarios de mercadería**) is the one tree every item hangs from. The load seeds the prototype's five classes (`AB` Abarrotes, `SO` Souvenirs, `RE` Repuestos y llantas, `IN` Insumos y otros, `SV` Servicios) with their families (`AB/BEB` Bebidas, `AB/SNK` Golosinas y snacks, `AB/DES` Despensa…), 29 nodes in all.

1. Click the class **AB Abarrotes**: its families open below it, each with its item count ("1 artículo"). Click the family **Bebidas**: the card shows the path `AB/BEB` and the accounts it applies, each tagged **Heredada** (the family takes the class's inventory account `113010201`, cost account `511010101`, sales account `411010101` and business line `05`).
2. **Desplegar todo**: under `SO` the family `SO/PRO` Promocionales shows **Inactivo** (an inactive node is not offered to new items).
3. Create one live, as `logistica@`: **Nueva clase** → Código `BEB2` (typed in lowercase it turns to capitals), Nombre `Bebidas especiales` → **Crear** (toast "Se creó la clase."); then **Nueva familia** inside it → Código `JUG`, Nombre `Jugos` → "Se creó la familia." Rename or deactivate a node with **Editar** / **Desactivar** (the code never changes).
4. The accounts of a class are shown and edited only by `admin@` (the form's section **Cuentas y línea de negocio** does not exist for `logistica@`): naming them is what steers every posting, so it is a separate permission.

**Say:** "Which accounts each class takes is the accountant's decision. The demo loads the prototype's values; they are marked provisional until she confirms them." Naming an account on a class closes it to other uses: it no longer takes bank movements or expense lines.

### 16.3 Create a product (logistics manager)
As `logistica@`: **Artículos → Nuevo producto**.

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
| Uso | leave **Disponible para compras** and **Disponible para ventas** on; **Consumo interno** off |
| Precios por volumen | row 1 "Desde 0" → `5.00`; **Agregar precio por volumen** → Desde `24`, `4.50` |

→ **Crear** ("Se creó el producto."). The page shows the generated code, the class `AB/BEB Bebidas`, **Importado**, the supplier, "30 días" and **Compras, Ventas**. A new product has no stock (stock enters through invoices or transfers).

- Switch **Tipo** to *Servicio* before saving: the minimum, the inventory and cost accounts and **Disponible para compras** disappear (a service never moves stock and is never bought). The kind can be changed later only while the item has no history (no movement, order, invoice or sale); after that the dialog says "El tipo ya no se puede cambiar…".
- The product's **Categoría** field is still there but optional: the class is the real grouping now.

### 16.4 The item card: accounts, uses and purchases
1. On `AB-001`, **Cuentas que se aplican** lists inventory account `113010201`, cost `511010101` and sales `411010101`, each tagged with where it comes from (**De la clase** or **Cuenta del sistema**), and the inventory account tagged **Fijada**: the first stock movement fixed it, so it never changes afterwards. In **Editar**, that picker is disabled with "Fijada por sus movimientos de inventario: ya no cambia."
2. On the product you just created (no movements yet), as `logistica@`: **Editar** → change **Clase** to `SO/GOR`. The accounts change to the Souvenirs class's (`113010101` for inventory) and the code does not (a code never changes). Cancel or set it back.
3. **Compras** on `AB-001` (one invoice after the load; `AB-002`, `AB-003` and `AB-004` have six each, `AB-005` none): the invoices that bought it, with date, invoice, supplier and the unit cost without IVA. Click an invoice number: it opens that supplier invoice (§8). This is the history the buyer reads before ordering again.
4. **The uses are enforced.** Edit a product and switch **Disponible para ventas** off: it is no longer offered in the sale and counter pickers (type its code: no option); switch it back on. Same for **Disponible para compras** on purchase orders and invoices. Say: "A product that is not for sale cannot reach an invoice: the server refuses it as well as the picker."
5. Purchases and sales post to the item's own accounts and business line: open the entry of a supplier invoice or a sale (§5.2) and look at the inventory, cost and sales lines: they carry the account of the item's class and its business line `05` (every inventory, cost, sales and IVA line of the story's documents carries it). For the demo's *Abarrotes* items these are the same accounts as before the catalogue existed, so no balance in §1.3 changed; the difference shows when a class names other accounts (`SO`, `RE`, `IN`).

### 16.5 A product's photo
Optional: it is not needed to buy, sell or invoice. As `logistica@`: open a product (the one from §16.3) → the photo card says **Sin foto** → **Agregar foto** → choose `docs/demo/out/foto-ejemplo.png` (JPG, PNG or WebP up to 10 MB; a blue and gold sample the script wrote) → the dialog shows "Así se verá la miniatura. La foto se guarda completa." → **Guardar foto** ("Foto guardada."). The thumbnail appears on the card and in the product list; click it to see the full photo (**Cerrar**). **Cambiar foto** replaces it; **Quitar foto** asks "¿Quitar la fotografía de …?" and then shows **Sin foto** again.

**Say:** "Photos live in the company's own file store (S3 in production). The browser uploads straight to it through a short-lived link, and the server reads the file back before accepting it."
**Expect:** if the file store is not running locally, saving says "La foto no se pudo enviar al almacenamiento. Intente de nuevo." (§22).

### 16.6 Transfer between branches (two people)
1. As `compras@`: **Traslados → Nuevo traslado** → Sucursal de origen `0101`, Sucursal de destino `0201`, Producto `AB-002 Risitos queso 45 g`, Cantidad `20` → **Solicitar**. (Do not use `AB-005`: after the story's sales only about 12 units are left at 0101, and a request for 20 is refused: "No hay existencia suficiente de AB-005 en la sucursal 0101 para esa cantidad.") Toast "Se solicitó el traslado TRA-2026-00000N." State **Pendiente**; the stock has not moved yet.
2. Show the control: `compras@` has no **Autorizar** or **Rechazar**; request a transfer as `admin@` and the row shows both disabled: "Usted solicitó este traslado".
3. As `logistica@`: **Traslados** → **Autorizar** → confirm. State **Completado**; **Existencias** shows 20 more of `AB-002` at 0201 and 20 fewer at 0101. (Or authorise the seeded `TRA-2026-000001`.)

**Expect:** a transfer posts nothing to the ledger; the total inventory value does not change, only where it sits.

---

## 17. Books, statements and reports (Reportes)

**Say:** "Everything is read from the posted entries, so the reports always agree with the journal. Voided entries and their reversals both appear, so the books still net to zero. Statements are marked *Preliminar* until the accountant reviews them."

**Where:** **Side menu → Reportería** (the statements also sit under **Finanzas y Contabilidad**), as `contador@`, `finanzas@`, `tesoreria@` or `auditor@` (or `admin@`). Reportería lists nine entries; the equity statement is under Finanzas y Contabilidad and the board and control centre under Dashboards and Auditoría y Control. Filters live in the URL, so you can bookmark a view. Most reports have **Descargar CSV** and **Imprimir**; **Junta directiva** and **Centro de control** have only **Imprimir**.

| Entry | Use in the demo |
|---|---|
| **Balanza de comprobación** | **Período** *Del año a la fecha* (the default: **Desde** 01/01/2026, **Hasta** today), **Nivel** 4. Debit and credit totals equal; if they did not balance the screen would warn. **Período** also offers *Este mes* and each month of the year, and the two dates take any days of one year (a range over two years is refused on the screen) |
| **Libro diario** | **Desde** the first of last month: every entry with its lines and "Sumas iguales"; *Anulada* and *Reversión de …* tags |
| **Libro mayor** | **Alcance** *Una cuenta*, **Cuenta** `111020101` (Banco Industrial): opening balance, each movement with a link to its entry, running balance (positive = debit). Then **Alcance** *Rango de cuentas*, **Desde el código** `111`, **Hasta el código** `112`: a block per account under cash and banks, each with «Saldo anterior», its lines and «Totales · saldo final» (a block cut by a page goes on as «(continuación) · saldo trasladado»; **Cargar más** for the next page). A grouping code takes its subaccounts. *Todas las cuentas* gives the whole ledger; for a long range use **Descargar CSV** (printing refuses a ledger too large and says to narrow the dates or the codes) |
| **Estado de resultados** | Revenue, costs and expenses of the period; marked **Preliminar**. ISR is not calculated. **Comparar con** shows by default the same months a year earlier, which read «Sin datos» on the demo (nothing was posted in 2025); choose *Otro período* and, for example, **Desde el mes** *Enero* to **Hasta el mes** *Junio* with the statement on *Julio* to *Noviembre*: the columns Comparativo, Variación and Var. % (empty on a zero base). *Sin comparativo* removes them |
| **Balance general** | **Al cierre de** the current month: assets vs liabilities plus equity, with a warning if they differ. **Comparar con** defaults to December of the year before («Sin datos» on the demo); *Otro mes*, e.g. *Junio*, shows each line at both cuts with its variation |
| **Cambios en el patrimonio** | Opening equity, movements, result, closing equity |
| **Libro de compras** | The default month is the current one and may be empty ("Sin compras en el período."): pick **Noviembre** to see the history. Columns: Fecha, Tipo Doc., Serie, Número, Interno, NIT, Proveedor, No genera crédito, Peq. contrib., Compras, Servicios, IVA, Total; footer «TOTALES · n DOCUMENTOS». Invoices recorded before the DTE type existed would carry an asterisk "Tipo de DTE inferido"; none do on the demo data |
| **Libro de ventas** | See §10.4 |
| **Resultado por región** and **Resultado por línea de negocio** | Filters **Dimensión**, **Año**, **Desde el mes**, **Hasta el mes**. The chart «Resultado por región» (bars of each row's result; **Ver tabla**) and the table (Ingresos, % participación, Costos, Gastos, Financieros, Resultado, **Sin asignar**, GRAN TOTAL). The history is split by region (Metropolitana about 47 %, Sur about 29 %, Occidente about 14 %, the rest Nororiente) and by business line (Abarrotes, Mensajería, Transporte). Branch, cost centre and project views are reached from the **Dimensión** picker. Expenses without a region land in **Sin asignar**; there are no projects until you create one (§4) |
| **Junta directiva** | See §18 |
| **Centro de control** | See §18 |

Figures to point at (on the load date): Caja Q5,042.50; Banco Industrial Q97,451.61; BAC Q15,142.50; Clientes Q6,660.00; Proveedores Q8,222.41; Socios Q89,066.40; ventas netas of the year about Q521,000.

---

## 18. Dashboards: Inicio, Junta directiva, Centro de control

**Say:** "The first screen answers 'what is waiting for me' and 'how is the company doing'. Each number is read from the same books, only the people who may see a number see it, and a yellow *Preliminar* tag reminds that the accountant has not closed the period."

**Do** (as `admin@`; the profile table below says who sees what)
1. **Inicio**: the card **Por atender** (a line only when its count is above zero, each a link to its screen; "{n} esperan a otra persona" when segregation keeps some items from you); **Resultado del año**; the chart **Ventas y resultado por mes** (January to the current month, "dic*" when the month is cut short); **Liquidez** (Liquidez corriente and Prueba ácida with levels); **Saldos** (Caja y bancos, Cuentas por cobrar, Cuentas por pagar, Inventario valorizado, each with its own permission). Change **Fecha** to show an earlier cut.
2. **Reportes → Junta directiva**: «Comparación de años», the monthly chart, **«Ingresos por región»** (table and ranked bars) and «Indicadores al {fecha}». **Imprimir** for the board's print layout.
3. **Reportes → Centro de control**: «Períodos 2026» (every month *Abierto*; the current one says "1 documentos impiden el cierre": the close waiting for review in §12), «Verificación semanal de saldos», and «Documentos en espera» (sales by FEL state, cash closes, open bank statements, DTE alerts, and approvals per subject).
4. **Show a person's view:** sign in as `compras@`: only the **Cuentas por pagar** tile and low stock; as `cajero@`: only **Cuentas por cobrar**; as `tesoreria@`: the same as `contador@` minus Inventario valorizado.

**Tiles per profile**

| Profile | Tiles shown |
|---|---|
| `ADMIN`, `FIN_GER`, `AUDITOR` | all six cards |
| `CONTADOR` | all but Caja y bancos (no bank permission) |
| `TESORERIA` | all but Inventario valorizado |
| `COMPRAS_AUX`, `COMPRAS_REV` | Cuentas por pagar only |
| `LOG_GER` | Cuentas por pagar and Inventario valorizado |
| `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CAJERO` | Cuentas por cobrar only |

**Expect:** the figures move as you do the acts: after §8.4 the payables fall, after §12.2 the cash review line disappears, after §14 the open statements count is zero.

---

## 19. Users, profiles and the audit log

**Say:** "Who can do what is a profile with fine-grained permissions. The audit log is append-only: it records who did what and when, with before and after values."

### 19.1 Invite a user (administrator)
As `admin@`: **Side menu → Configuración → Usuarios y perfiles** → **Invitar usuario**.

| Field | Type |
|---|---|
| Nombre completo* | `Ana Pérez` |
| Correo electrónico* | `ana.perez@example.test` |
| Perfil* | `CONTADOR` |

→ **Enviar invitación**. Toast "Se envió la invitación a ana.perez@example.test." The list shows her as **Pendiente**.

Open **http://localhost:18025** (Mailpit): the email "Invitación a Empresa Demo, S.A." has the link. Open it in a private window: "Le damos la bienvenida a Empresa Demo, S.A." → choose a password of at least 10 characters (a phrase works) twice → **Crear contraseña y entrar**. She is signed in. The link works once and expires in 72 hours. Nobody, not even the administrator, ever sets another person's password.

Other actions on a row: **Editar** (name and profile), **Reenviar invitación**, **Desactivar** (the person is signed out of this company at once). You cannot change your own profile or deactivate yourself, and the company must keep at least one active user manager.

### 19.2 Profiles
Tab **Perfiles y permisos**: one card per profile (twelve: ADMIN, COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, TESORERIA, FIN_GER, AUDITOR, VENTAS_AUX, VENTAS_REV, COM_GER, CAJERO), the number of users and the permissions grouped by resource (e.g. "Partidas: Ver, Contabilizar, Anular"). Read-only by decision.

### 19.3 Audit log
As `admin@` or `auditor@`: **Side menu → Auditoría y Control → Bitácora de auditoría**. Filter **Severidad** (*Alerta y crítico*), **Desde / Hasta**, **Usuario**, **Evento**. Click a row → **Evento de la bitácora** with **Qué cambió** (Campo / Antes / Después), network address, browser and trace id. *Período cerrado* and *Período reabierto* are **Crítico**. **Ver historial del registro** follows one record over time. Reading the log is not itself logged.

### 19.4 Forgotten password
Sign-in page → **¿Olvidó su contraseña?** → email → **Enviar enlace**. The answer is always "Si el correo está registrado, le enviamos un enlace" (it does not reveal whether the email exists); the link arrives in Mailpit.

---

## 20. What not to promise

Built and demonstrable: everything above. **Not built yet**, so do not show or imply it:

- **ISR/IVA withholding** on supplier invoices (a supplier that requires it is refused), **credit notes** (sales or purchases), **receiving goods**, quote attachments.
- **Payroll**, **fixed assets**, SAT/Banguat integrations other than the received-DTE file import, billing of hours.
- **Foreign-currency bank accounts**, **cheque printing** and the cheque register (customer cheques returned are built).
- **Stock adjustments, physical counts, opening stock from the screen.**
- The catalogue's **accounts are provisional**: which accounts and business line each class takes is the accountant's pending question (a-42); the demo uses the prototype's values.
- **A real FEL certifier**: every sale uses the simulator; a rejection or a pending sale cannot be shown.
- **Editing profiles**, a company switch inside the app, **ISR calculation** in the income statement (it is marked *Preliminar*).
- A sale's **approval** by amount: the permissions exist, but a sale needs no approval (decision of 2026-11-24); a credit sale above the limit is refused, not escalated.

---

## 21. Quick reference: where is everything

The side menu has fourteen groups (the prototype V136's); a group opens on click and the search box above them finds an entry by name. Entries for screens not built yet are greyed with *Próximamente*. Page titles keep their own names (for example the entry *Operaciones de compra* opens the page *Órdenes de compra*).

| You want | Side menu path | Who |
|---|---|---|
| The dashboard | Inicio | everyone |
| Post an entry | Finanzas y Contabilidad → Partida de diario | `contador@`, `admin@` |
| See / void entries | Finanzas y Contabilidad → Partidas | read: `contador@`, `finanzas@`, `auditor@`; void: `finanzas@`, `admin@` |
| Chart, system accounts | Finanzas y Contabilidad → Plan de cuentas (button *Cuentas del sistema*) | read: most; edit: `admin@` |
| Close / reopen months | Finanzas y Contabilidad → Períodos contables | `finanzas@`, `admin@` |
| Statements, books and reports | Reportería (nine entries) and Finanzas y Contabilidad | `contador@`, `finanzas@`, `tesoreria@`, `auditor@`, `admin@` |
| Suppliers | Cuentas por pagar → Maestro de proveedores / Aprobación de proveedores | request `compras@`; validate `revisor@`; approve `logistica@` |
| Customers | Ventas y Facturación → Clientes / Aprobación de clientes | request `ventas@`; validate `revisorventas@`; approve `comercial@` |
| Purchase orders | Compras → Operaciones de compra | prepare `compras@`; review `revisor@`; authorise `logistica@` / `admin@` |
| Supplier invoices | Compras → Facturas de proveedor | record `contador@`; void `finanzas@` |
| Payables aging | Cuentas por pagar → Saldos y vencimientos | `contador@`, `finanzas@`, `tesoreria@`, `auditor@` |
| Supplier payments | Cuentas por pagar → Pagos a proveedores | prepare `tesoreria@`; approve and void `finanzas@` |
| Sales | Ventas y Facturación → Facturación y ventas | issue `ventas@`, `contador@`, `cajero@`; void `finanzas@` |
| Quotes | Ventas y Facturación → Cotizaciones | create, change, cancel and convert `ventas@`, `contador@`; read the sales profiles |
| Receivables aging | Ventas y Facturación → Cuentas por cobrar | sales profiles, `contador@`, `tesoreria@`, `finanzas@`, `auditor@` |
| Statements of account | **Estado de cuenta** on an aging row or the partner's page | customers `sale.read` + `receipt.read`; suppliers `supplier_invoice.read` + `payment.read` (e.g. `finanzas@`) |
| Receipts | Ventas y Facturación → Cobros | record `tesoreria@`; void `finanzas@` |
| Counter and cash | Ventas y Facturación → Facturación tienda · POS / Caja / Sesiones de caja | operate `cajero@`; review `tesoreria@`, `contador@`, `admin@` |
| Bank accounts | Tesorería y Bancos → Posición bancaria | manage `finanzas@` |
| Bank movements | Tesorería y Bancos → Movimientos bancarios | record `tesoreria@`; void `finanzas@` |
| Reconciliation, card settlements | Tesorería y Bancos → Conciliación diaria / semanal / Liquidaciones de tarjetas | `tesoreria@`; reopen `finanzas@` |
| Received DTEs | Finanzas y Contabilidad → DTE recibidos (SAT) | `contador@`, `admin@` |
| Products, stock, book | Inventarios de mercadería → Artículos / Existencias / Libro de Inventarios | products and photos `logistica@` |
| Item catalogue (classes, families) | Inventarios de mercadería → Clases y familias | create and edit nodes `logistica@`, `admin@`; the accounts of a class `admin@` only |
| Transfers | Inventarios de mercadería → Traslados de mercadería | request `compras@`; authorise `logistica@` |
| Dimensions, numbering | Finanzas y Contabilidad → Dimensiones… · Configuración → Series de numeración | edit `admin@` |
| Users and profiles | Configuración → Usuarios y perfiles | `admin@` |
| Audit log | Auditoría y Control → Bitácora de auditoría | `admin@`, `auditor@` |

## 22. If something goes wrong

| Symptom | Cause and fix |
|---|---|
| "Demasiados intentos fallidos desde esta red" | Five wrong passwords from this computer in 15 minutes. Wait 15 minutes |
| The sign-in page loads but sign-in fails with no message | The API is not running on port 8080; start it (§1.1) |
| Everyone is signed out suddenly | The API restarted (dev session keys are made at start-up). Sign in again |
| "Sin acceso" on a screen | The profile of that user lacks the permission: sign in as the person in §21 |
| An action button is disabled with a note | Segregation of duties: someone else must do this step |
| A period error on posting | The month is closed or the year is not opened (§5.4) |
| The invoice is refused for the credit limit | The seeded suppliers have a Q25,000.00 limit; use `OC-2026-000002` or raise the limit on the supplier page (which sends it back to approval) |
| "Ya hay una factura registrada con esa autorización del DTE." | The authorisation (UUID) was already used. Type a new one (§8.1) |
| A cash sale says a session is required | The cashier has no open session at that branch (§12.1) |
| "No se puede cerrar la caja…" or the close waits | A shortage above the limit waits for review by another person (§12.2) |
| The statement import says a line is a duplicate | The same date, amount and reference were imported before; choose **Omitir las ya importadas e importar las demás** |
| Closing a reconciliation fails | The typed **Saldo final según el banco** is not the opening balance plus the lines ("falta o sobra una línea, o el saldo escrito no es el del banco"), a matched entry was voided since, or a matched sale still waits for the certifier |
| The SAT file shows every row as *Excepción* | The suppliers' NITs are not the company's: reload the demo data, or use the file the script wrote |
| "La foto no se pudo enviar al almacenamiento. Intente de nuevo." | The file store is not running: `docker compose up -d storage` (port 19000), then try again |
| Email never arrives | Open Mailpit at `http://localhost:18025`; nothing is sent outside |
| The files in `docs/demo/out/` are missing (the two CSVs and `foto-ejemplo.png`) | Rerun the script on a fresh database (§1.4); they are not committed |
