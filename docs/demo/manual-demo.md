# BBA CORE demo manual

For the person who presents. Everything here was checked against the code and the use cases on 2026-11-23, and the demo data was loaded and verified on the local stack. The UI is in Spanish, so every on-screen label below is quoted in Spanish; the explanations are in English.

Each section has **Say** (a short script for the audience), **Do** (steps with the exact menu path and what to type) and **Expect** (what the screen shows afterwards).

---

## 1. Before you start

### 1.1 Run the stack

The stack is already up on this machine after the preparation of 2026-11-23: PostgreSQL, Redis and Mailpit in Docker, the API on `http://localhost:8080` and the web app on `http://localhost:4200`. If it is not, see `README.md` and `web/README.md` (database with `docker compose up -d`, then `migrate` and `seed`, the API with `./gradlew :app:bootRun --args='--spring.profiles.active=dev'`, the web with `npm start`).

Open **http://localhost:4200**. Emails of the invitation and password flows land in Mailpit, **http://localhost:18025** (nothing leaves the machine).

### 1.2 Accounts

There is one shared password for every demo user. It is in `db/seeds/README.md` ("Demo users"); it is not copied here. Every email ends in `@example.test`.

Use **`admin@example.test`** for any single-user tour: it holds every permission. For the full story you switch between people, because the system separates duties (the one who asks cannot approve):

| Actor | Email | Profile | What they do in the demo |
|---|---|---|---|
| Administrator | `admin@` | `ADMIN` | Everything; the only one who authorises orders above Q25,000; invites users; edits the chart |
| Accountant | `contador@` | `CONTADOR` | Posts journal entries; records supplier invoices; reads books and reports; cannot void or close |
| Finance manager | `finanzas@` | `FIN_GER` | Voids entries, invoices and bank movements; closes and reopens periods; manages bank accounts |
| Treasury clerk | `tesoreria@` | `TESORERIA` | Records bank movements (cannot void them) |
| Buyer | `compras@` | `COMPRAS_AUX` | Requests suppliers; prepares and submits purchase orders; requests stock transfers |
| Purchasing reviewer | `revisor@` | `COMPRAS_REV` | Validates suppliers; reviews purchase orders |
| Logistics manager | `logistica@` | `LOG_GER` | Approves suppliers; authorises orders up to Q25,000; authorises stock transfers; creates products |
| Auditor | `auditor@` | `AUDITOR` | Read-only everywhere, plus the audit log |
| One person, two companies | `externo@` | `AUDITOR` in Empresa Demo, `ADMIN` in Otra Empresa Demo | Shows the company picker at sign-in |
| Nobody | `sinperfil@` | none | Shows what a user without a profile sees (empty menu) |

Company: **Empresa Demo, S.A.** (all of the above except `admin2@` and the `…2` users, who belong to **Otra Empresa Demo, S.A.** and prove that one company never sees the other's data).

**Switching people:** side menu foot → **Salir** → confirm **Salir** → sign in again. There is no in-app company switch. Five wrong passwords from this computer lock sign-in for 15 minutes, so type carefully.

### 1.3 The data you start with

Loaded by `db/seeds` (the base) and `scripts/demo-data.py` (the story). All amounts are quetzales (GTQ).

| Area | What is there |
|---|---|
| Chart | The official V41 chart, 364 accounts; fiscal year 2026 open (12 open months) |
| Journal | 9 posted entries: 3 manual (`DI-2026-000001..3`: capital Q60,000.00, rent Q4,500.00, stationery Q350.00), 4 from the bank (`IN-2026-000001`, `IN-2026-000002`, `EG-2026-000001`, `TB-2026-000001`), 2 from supplier invoices (`CO-2026-000001`, `CO-2026-000002`) |
| Balances | Caja Tienda Q10,150.00 · Banco Industrial Q35,045.00 · BAC Q10,000.00 · Inventario Q1,071.43 · IVA crédito Q289.28 · Proveedores Q2,700.00 (credit) · Socios Q60,000.00 (credit) |
| Suppliers | 5: two *Activo*, one *Pendiente de revisión* (`PRV-2026-000003`), one *Pendiente de aprobación* (`PRV-2026-000004`), one *Bloqueado* |
| Purchase orders | `OC-…000001` *Facturada* (Q1,200) · `OC-…000002` *Aprobada* (Q12,000, not invoiced yet) · `OC-…000003` *Pendiente de autorización* (Q28,800, waits for the administrator) · `OC-…000004` *Pendiente de revisión* (Q900) · `OC-…000005` *Borrador* (Q420) |
| Supplier invoices | `CMP-2026-000001` Q1,200.00 (against OC 1) and `CMP-2026-000002` Q1,500.00 (direct expense), both unpaid: Cuentas por pagar shows Q2,700.00 |
| Bank | BI Monetaria principal and BAC Monetaria quetzales; a deposit, a transfer, a fee and interest recorded |
| Inventory | 8 products at 3 branches; 2 flagged *Bajo* (AB-001 at 0301, AB-005 at 0201); `TRA-2026-000001` (24 × AB-001, 0101→0201) *Pendiente*; `TRA-2026-000002` (30 × AB-003, 0101→0301) *Completado* |

### 1.4 Repeating the demo

Journal entries, invoices and orders are never deleted, so a second rehearsal needs a clean database. From the repository root, **with the owner's yes** (it deletes all local data):

```sh
docker compose down -v && docker compose up -d
docker compose run --rm migrate && docker compose run --rm seed
# restart the API (it signs everyone out), then:
BBA_DEMO_PASSWORD=<from db/seeds/README.md> python3 -I scripts/demo-data.py
```

The script drives the real API as the demo users, so the approvals, numbering and postings are the system's own. It adds a second story if you run it twice; do not.

---

## 2. The 30-minute story

One company, one month, one flow: *money comes in, the accountant books it, purchasing buys, finance controls, and every step leaves a trail.*

| # | Min | Act | Who | Where |
|---|---|---|---|---|
| 1 | 3 | Sign in, the shell, one person in two companies | `externo@`, then `admin@` | §3 |
| 2 | 4 | Post a sale; show the errors; void it | `contador@`, `finanzas@` | §5 |
| 3 | 3 | Close a month, try to post in it, reopen | `finanzas@`, `contador@` | §5.4 |
| 4 | 4 | Register a supplier and walk it through approval | `compras@`, `revisor@`, `logistica@` | §6 |
| 5 | 5 | Purchase orders by amount: three levels | `compras@`, `revisor@`, `logistica@`, `admin@` | §7 |
| 6 | 4 | Record the supplier's invoice; payables | `contador@`, `finanzas@` | §8 |
| 7 | 3 | Bank movements and balances | `tesoreria@`, `finanzas@` | §9 |
| 8 | 2 | Stock, low flags and a transfer | `compras@`, `logistica@` | §10 |
| 9 | 2 | Books and statements | `contador@` | §11 |
| 10 | 2 | Users, profiles, audit log | `admin@`, `auditor@` | §12 |

Tip: have two browser windows (one in a private window) signed in as two different people, so you do not sign out between acts 4, 5 and 10.

---

## 3. Sign-in, home and the shell

**Say:** "BBA CORE is a multi-company ERP. People sign in with their email; the system knows which company they belong to, and what they may do depends on their profile, decided on the server, not only hidden in the screen."

**Do**
1. Open `http://localhost:4200`. Page **"Ingresar"**: type **Correo electrónico** `externo@example.test` and **Contraseña** (see §1.2) → **Ingresar**.
2. The step **"Elija la empresa"** appears: this person has users in two companies. Click **Empresa Demo, S.A.**
3. **Inicio** shows "Su sesión": company, user, email, profile (**AUDITOR**). Open the side menu: only reading entries. Note there is no **Nueva partida** button anywhere.
4. Side menu foot → **Salir** → **Salir**. Sign in as `admin@example.test`.

**Expect:** the side menu groups, in order: *Contabilidad, Reportes, Socios de negocio, Compras, Tesorería y Bancos, Inventarios y Activos, Organización, Administración, Control*. A group with nothing the person may open is hidden. The top bar has a light/dark toggle. The foot has the user, **Cambiar contraseña** and **Salir**.

**Show once:** sign in as `sinperfil@example.test`: "Todavía no tiene accesos asignados en esta empresa" and an empty menu. Typing a URL such as `/contabilidad/partidas` as that user gives **"Sin acceso"**.

**Wrong password:** the message is the same for an unknown email, a wrong password and an inactive user ("El correo o la contraseña no son correctos."): the system never says which one failed.

---

## 4. Chart of accounts, dimensions, numbering (Organización and Contabilidad)

**Say:** "The chart is the official V41 nomenclature of 364 accounts. Each posted line can also carry dimensions: branch, cost centre, business line, project. Some accounts require them."

**Do** (as `admin@`)
- **Side menu → Contabilidad → Plan de cuentas.** Family drawers (Activo … Gastos), search "Buscar por código o nombre" (try `caja`). Click an account such as `411010101` *Ventas de Abarrotes*: it requires **cost centre** and **business line** (defaults 02 Ventas and 05 Abarrotes).
- Button **Cuentas del sistema** → the roles other modules post to (Caja, Banco, IVA crédito fiscal, Inventario, Proveedores, …). This is how a bank movement or an invoice knows its accounts.
- **Side menu → Organización → Dimensiones y centros de costo.** Tabs *Regiones y sucursales*, *Centros de costo*, *Líneas de negocio*, *Proyectos*. Create one live: tab **Proyectos** → **Nuevo proyecto** → Código `001`, Descripción `Remodelación sucursal Zona 12` → save. (Projects start empty.)
- **Side menu → Organización → Series de numeración.** Read-only: the last number issued per type this year (`DI`, `IN`, `EG`, `TB`, `CO`, `CMP`, `OC`, `PRV`, `TRA`), with no gaps.

**Expect:** a toast such as "Región … creada"; a code never changes once created; a value that is already used can be inactivated but not deleted.

---

## 5. Accounting: journal entries and periods

**Say:** "A posted entry is never edited or deleted. A mistake is corrected by voiding it, which creates a reversal entry; both stay visible. A closed month refuses new entries."

### 5.1 Post an entry (accountant)

**Do** (sign in as `contador@`): **Side menu → Contabilidad → Nueva partida**.

| Field | Type |
|---|---|
| Fecha | `23/11/2026` (DD/MM/AAAA; today is the default) |
| Concepto | `Venta de contado de abarrotes` |
| Referencia | `FAC-0001` |
| Line 1: Cuenta / Debe | `111010101` Caja Tienda / `1250.00` |
| Line 2: Cuenta / Haber | `411010101` Ventas de Abarrotes / `1250.00` |

Money is typed in quetzales. Picking the sales account fills **Centro de costo** `02` and **Línea de negocio** `05` automatically (the account requires them). The footer shows the totals and "La partida cuadra." → **Contabilizar**.

**Expect:** toast "Se contabilizó la partida DI-2026-000004." and a banner with **Ver la partida**. The number is assigned by the system.

### 5.2 Show the guards (same screen)
- Make it unbalanced (Haber `1200.00`): the status line says "Diferencia de Q…" and **Contabilizar** stays disabled.
- Date `15/12/2027` → after posting: "No se ha abierto el ejercicio de esa fecha." (2027 is not opened.)

### 5.3 Void it (finance manager)
Sign in as `finanzas@`. **Side menu → Contabilidad → Partidas** → click `DI-2026-000004` → **Anular partida** → Motivo `Error en el importe de la venta` → **Anular partida**.

**Expect:** the original is **Anulada**, a reversal `AJ-2026-…` ("Ajuste (reversión)") appears with links **Ver la reversión** / **Ver la partida original**. The accountant has no void button: one person posts, another corrects.

### 5.4 Close and reopen a month (finance manager)
1. **Side menu → Contabilidad → Períodos contables** (2026). On **Octubre** → **Cerrar** → confirm. The row shows *Cerrado*.
2. As `contador@`, **Nueva partida** with Fecha `15/10/2026`, any balanced entry → "El período contable está cerrado."
3. As `finanzas@`, **Reabrir** on Octubre with Motivo `Ajuste autorizado por gerencia`.

**Expect:** both the close and the reopen are critical events in the audit log (§12). A year that is not opened (use the year arrows to 2027) offers **Abrir ejercicio 2027**.

---

## 6. Suppliers and their approval

**Say:** "A supplier cannot be used in a purchase until two other people have checked it: one validates, another approves. The person who requested it can do neither. This is segregation of duties and it is enforced by the server."

**Where:** **Side menu → Socios de negocio → Proveedores** and **→ Aprobación de proveedores**.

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

**Show the control:** as `compras@` open a supplier they sent; the **Validar** button is disabled with "Usted envió esta solicitud: otra persona debe revisarla." Same for `admin@` if `admin@` requested it.

**Watch-outs**
- `revisor@` must not edit the supplier before validating: anyone who edited it during the round cannot validate it.
- A missing verification shows a banner "Falta para validar".
- *Rechazar* asks for a reason; the buyer then sees **Corregir y reenviar**.
- Blocking (as `logistica@`: **Inactivar o bloquear**, needs a reason) is refused if the supplier has payables ("…saldo de Q … en cuentas por pagar"). The seeded `PRV-2026-000005` is already *Bloqueado*.
- The supplier page ends with **Historial de aprobación** (rounds and who did each step) and, for finance users, the payable balance and credit use.

---

## 7. Purchase orders by amount

**Say:** "How many people must approve an order depends on its amount. Up to Q5,000 the reviewer alone approves. Up to Q25,000 a manager also authorises. Above that, only the administrator can. The count is fixed by the database from the total, so nobody can shortcut it."

| Level | Total (IVA included) | Chain |
|---|---|---|
| 1 | up to Q5,000.00 | buyer submits → reviewer reviews = **Aprobada** |
| 2 | Q5,000.01 to Q25,000.00 | … → reviewer reviews → logistics manager **authorises** |
| 3 | above Q25,000.00 | … → reviewer reviews → **administrator** authorises |

**Where:** **Side menu → Compras → Órdenes de compra**.

### 7.1 Prepare and submit (buyer)
As `compras@`: **Nueva orden**.

| Field | Type |
|---|---|
| Proveedor* | `Distribuidora La Económica, S.A.` (only *Activo* suppliers are listed) |
| Fecha de la orden* | today (default); the required date must not be earlier |
| Fecha requerida* | `05/12/2026` |
| Sucursal* | `0101 ASTRA Zona 12` |
| Referencia de cotización | `COT-2026-0142` (mandatory to submit an order over Q5,000.00) |
| Observaciones | `Reposición de agua` |
| Line: Tipo | *Inventario* → **Artículo** `AB-001 Agua pura 600 ml` |
| Line: Cantidad | `1000` |
| Line: Precio unitario (IVA incluido) | `2.40` |

The footer shows **Total (IVA incluido)** `Q2,400.00` and "Nivel 1". **Guardar borrador** saves it as **Borrador** with number `OC-2026-00000N`; **Enviar a revisión** (confirm) moves it to **Pendiente de revisión**. After submission it cannot be changed.

### 7.2 Review and authorise
- `revisor@`: open the order → **Revisar** → confirm. Level 1: **Aprobada** ("Se aprobó la orden."). Level 2 or 3: **Pendiente de autorización**.
- `logistica@`: open a level-2 order → **Autorizar** → confirm → **Aprobada**.
- Level 3 (`OC-2026-000003`, Q28,800.00): as `logistica@` **Autorizar** is disabled with "Requiere autorización de Dirección." Sign in as `admin@` → **Autorizar** → **Aprobada**.

**Seeded orders to use live**
- `OC-2026-000004` (Q900.00, *Pendiente de revisión*): `revisor@` → **Revisar** → *Aprobada*.
- `OC-2026-000005` (*Borrador*): `compras@` opens it → **Editar** → **Guardar y enviar a revisión**.
- `OC-2026-000003`: `admin@` → **Autorizar**.
- `OC-2026-000002` (*Aprobada*): invoice it in §8.

**Rejecting:** **Rechazar** needs a reason and ends the order (*Rechazada*); a new order must be prepared. An *Aprobada* order with nothing invoiced can be **Cancelada** by the reviewer or manager.

**Watch-outs:** an order posts nothing to the ledger and moves no stock; it only authorises the purchase. A supplier that is not *Activo* is refused. **Do not invoice `OC-2026-000003` live:** its Q28,800.00 exceeds the Q25,000.00 credit limit of the seeded suppliers (error `La factura excede el límite de crédito del proveedor`).

---

## 8. Supplier invoices and payables

**Say:** "When the supplier's invoice (FEL/DTE) arrives, the accountant records it, optionally against an approved order. It posts to the books at once: stock comes in at cost, IVA credit is separated, and the debt to the supplier is created with its due date."

**Where:** **Side menu → Compras → Facturas de proveedor** and **→ Cuentas por pagar**.

### 8.1 Record an invoice against an order (accountant)
As `contador@`: **Facturas de proveedor → Registrar factura**, or the **Registrar factura** button on the approved order's page.

| Field | Type |
|---|---|
| Proveedor* | `Distribuidora La Económica, S.A.` |
| Facturar una OC | `OC-2026-000002` (lines fill with the pending quantities; you may lower them) |
| Fecha de la factura* | today |
| Serie del DTE* | `E5F6` |
| Número del DTE* | `7001` |
| Número de autorización | `3f2504e0-4f89-41d3-9a0c-0305e82c3301` (optional; a UUID) |
| Sucursal* | `0101` |
| Crédito fiscal IVA | on (the supplier is under the general IVA regime) |

Footer: Base `Q10,714.29`, IVA `Q1,285.71`, Total `Q12,000.00`, and **Vista previa de la partida** (Debe Inventario and IVA crédito, Haber Proveedores). → **Contabilizar** → confirm.

**Expect:** "Se contabilizó la factura CMP-2026-000003 con la partida CO-2026-000003." The order becomes **Facturada**; the stock of AB-003 at 0101 rises; the supplier's balance rises; the due date is invoice date + 30 days.

### 8.2 Show the guards
- Record the seeded invoice again (same supplier, serie `A1B2`, número `1234567890`): "Esta factura ya fue registrada para el proveedor" with a link **Ver la factura registrada**.
- A direct invoice (no order) for an expense: leave **Facturar una OC** empty, line Tipo *Gasto o servicio*, Descripción `Papelería y útiles`, **Cuenta** `612010109`, Cantidad `1`, Precio `1500.00`.

### 8.3 Payables and voiding
- **Cuentas por pagar** (as `contador@`, `finanzas@`, `tesoreria@` or `auditor@`): total payable, aging buckets (*Corriente*, *1–30 días*, … *Más de 90 días*), per supplier. Click a supplier to see its invoices.
- As `finanzas@`: open an invoice → **Anular factura** → reason → it reverses the entry, takes the stock out and gives the order's quantities back. The invoice stays visible as **Anulada**.
- The supplier's own page also shows **Saldo por pagar** and the credit used.

**Say about the limits:** payments to suppliers are the next increment; today the payable can only grow or be voided.

---

## 9. Treasury

**Say:** "Every bank movement posts its journal entry at once, so the bank balance always agrees with the books. There is no approval for a movement, but only the finance manager can void one: the person who records is not the person who voids."

**Where:** **Side menu → Tesorería y Bancos → Cuentas bancarias** and **→ Movimientos bancarios**.

### 9.1 Bank accounts (finance manager)
As `finanzas@`: **Cuentas bancarias** lists *BI Monetaria principal* (Banco Industrial) and *BAC Monetaria quetzales*, with **Saldo**. To create one: **Nueva cuenta bancaria**.

| Field | Type |
|---|---|
| Nombre* | `BI Ahorro reserva` |
| Banco* | `Banco Industrial` |
| Tipo | *Ahorro* |
| Número de cuenta* | `000-998877-1` |
| Cuenta contable* | an active asset posting account no other bank account uses, e.g. `111020115` |

### 9.2 Record a movement (treasury clerk)
As `tesoreria@`: **Movimientos bancarios → Registrar movimiento**.

| Kind (Tipo) | Other fields | Entry posted |
|---|---|---|
| **Depósito** | Cuenta bancaria `BI Monetaria principal`, Fecha today, Monto `5,000.00`, Referencia `BOL-884600`, Concepto `Depósito de ventas`, Cuenta contrapartida `111010101` (Caja) | `IN-…` Debe bank / Haber Caja |
| **Nota de débito bancaria** | Monto `75.00`, Referencia `ND-5570`, Contrapartida `613010102` (Comisiones Bancarias) | `EG-…` Debe fee / Haber bank |
| **Nota de crédito bancaria** | Monto `120.00`, Contrapartida `613010201` (Intereses Ganados) | `IN-…` |
| **Transferencia entre cuentas propias** | Cuenta destino `BAC Monetaria quetzales` | `TB-…` Debe destination / Haber source |

There is no withdrawal kind; a fee is a debit note against the expense account.

**Expect:** toast "Se registró el movimiento IN-2026-00000N."; the account page shows the new **Saldo**, and **Ver libro mayor** opens its ledger. `tesoreria@` sees the entry number as text; `finanzas@` and `admin@` can open it (they can read the journal).

### 9.3 Void a movement
As `finanzas@`: open the movement → **Anular movimiento** → Motivo `Depósito duplicado` → **Anular**. The movement is **Anulado**, the original entry **Anulada**, and an `AJ-…` reversal restores the balance. `tesoreria@` has no such button.

**Not built:** bank reconciliation, cheques, supplier payments from the bank, foreign-currency accounts.

---

## 10. Inventory

**Say:** "Stock is kept per branch with an average cost. Every change is a dated movement, so the inventory book can be reproduced for any cut date. Moving stock between branches needs a second person's authorisation."

**Where:** **Side menu → Inventarios y Activos → Artículos / Productos | Existencias | Libro de Inventarios | Traslados**.

### 10.1 Look
- **Existencias**: a matrix of products by branch with a **Bajo** tag where stock is at or under the minimum. Toggle **Solo bajo mínimo**: AB-001 at 0301 (10 units, minimum 15) and AB-005 at 0201 (8, minimum 10). Cost columns need a role with cost access (`logistica@`, `contador@`, `finanzas@`, `auditor@`, `admin@`; not `compras@`).
- **Artículos / Productos**: click `AB-001 Agua pura 600 ml`: price tiers (Q4.50, Q4.00 from 24 units), stock per branch, and the **Kardex** (movement history with running balance and value).
- **Libro de Inventarios**: type **Fecha de corte** (DD/MM/AAAA, e.g. today) → quantity, average cost and value per product and branch, **Descargar CSV** and **Imprimir**.

### 10.2 Create a product (logistics manager)
As `logistica@`: **Artículos → Nuevo producto**.

| Field | Type |
|---|---|
| Código* | `AB-011` (uppercase letters, digits, `.` `-` `_`) |
| Tipo | *Producto* |
| Nombre* | `Galletas María 200 g` |
| Categoría | `Snacks` |
| Unidad de medida* | `unidad` |
| Existencia mínima | `10` |
| Precios por volumen | row 1 "Desde 0" → `5.00`; **Agregar precio por volumen** → Desde `24`, `4.50` |

A new product has no stock (stock enters through invoices or transfers).

### 10.3 Transfer between branches (two people)
1. As `compras@`: **Traslados → Nuevo traslado** → Sucursal de origen `0101`, Sucursal de destino `0201`, Producto `AB-005 Aceite vegetal 1 L`, Cantidad `20` → **Solicitar**. Toast "Se solicitó el traslado TRA-2026-00000N." State **Pendiente**; the stock has not moved yet.
2. On the row, **Autorizar** and **Rechazar** are disabled for `compras@`: "Usted solicitó este traslado".
3. As `logistica@`: **Traslados** → **Autorizar** → confirm. State **Completado**; **Existencias** now shows AB-005 at 0201 with 28 and the **Bajo** tag gone. (Or authorise the seeded `TRA-2026-000001`.)

**Expect:** a transfer posts nothing to the ledger; the total inventory value does not change, only where it sits.

---

## 11. Books and financial statements (Reportes)

**Say:** "Everything is read from the posted entries, so the reports always agree with the journal. Voided entries and their reversals both appear, so the books still net to zero. Statements are marked *Preliminar* until the accountant reviews them."

**Where:** **Side menu → Reportes**, as `contador@`, `finanzas@` or `auditor@` (or `admin@`). Filters live in the URL, so you can bookmark a view. Each report has **Descargar CSV** and **Imprimir**.

| Entry | Use in the demo |
|---|---|
| **Balanza de comprobación** | Choose **Año** 2026, **Desde el mes** *Enero*, **Hasta el mes** *Noviembre*, **Nivel** 4. Shows debit and credit totals equal; if they did not balance the screen would warn. |
| **Libro diario** | **Desde** `01/11/2026`, **Hasta** `30/11/2026`: every entry with its lines and "Sumas iguales"; *Anulada* and *Reversión de …* tags |
| **Libro mayor** | **Cuenta** `111020101` (Banco Industrial): opening balance, each movement with a link to its entry, running balance (positive = debit) |
| **Estado de resultados** | Revenue, costs and expenses of the period; marked **Preliminar**. ISR is not calculated |
| **Balance general** | **Al cierre de** *Noviembre*: assets vs liabilities plus equity, with a warning if they differ |
| **Cambios en el patrimonio** | Opening equity, movements, result, closing equity |

Figures to point at: Caja Q10,150.00; Banco Industrial Q35,045.00; BAC Q10,000.00; Proveedores Q2,700.00 (before §8 adds more); Socios Q60,000.00.

---

## 12. Users, profiles and the audit log

**Say:** "Who can do what is a profile with fine-grained permissions. The audit log is append-only: it records who did what and when, with before and after values."

### 12.1 Invite a user (administrator)
As `admin@`: **Side menu → Administración → Usuarios y perfiles** → **Invitar usuario**.

| Field | Type |
|---|---|
| Nombre completo* | `Ana Pérez` |
| Correo electrónico* | `ana.perez@example.test` |
| Perfil* | `CONTADOR` |

→ **Enviar invitación**. Toast "Se envió la invitación a ana.perez@example.test." The list shows her as **Pendiente**.

Open **http://localhost:18025** (Mailpit): the email "Invitación a Empresa Demo, S.A." has the link. Open it in a private window: "Le damos la bienvenida a Empresa Demo, S.A." → choose a password of at least 10 characters (a phrase works) twice → **Crear contraseña y entrar**. She is signed in. The link works once and expires in 72 hours. Nobody, not even the administrator, ever sets another person's password.

Other actions on a row: **Editar** (name and profile), **Reenviar invitación**, **Desactivar** (the person is signed out of this company at once). You cannot change your own profile or deactivate yourself, and the company must keep at least one active user manager.

### 12.2 Profiles
Tab **Perfiles y permisos**: one card per profile (ADMIN, COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, TESORERIA, FIN_GER, AUDITOR), the number of users and the permissions grouped by resource (e.g. "Partidas: Ver, Contabilizar, Anular"). Read-only by decision.

### 12.3 Audit log
As `admin@` or `auditor@`: **Side menu → Control → Bitácora**. Filter **Severidad** (*Alerta y crítico*), **Desde / Hasta**, **Usuario**, **Evento**. Click a row → **Evento de la bitácora** with **Qué cambió** (Campo / Antes / Después), network address, browser and trace id. *Período cerrado* and *Período reabierto* are **Crítico**. **Ver historial del registro** follows one record over time. Reading the log is not itself logged.

### 12.4 Forgotten password
Sign-in page → **¿Olvidó su contraseña?** → email → **Enviar enlace**. The answer is always "Si el correo está registrado, le enviamos un enlace" (it does not reveal whether the email exists); the link arrives in Mailpit.

---

## 13. What not to promise

Built and demonstrable: everything above. **Not built yet**, so do not show or imply it:

- **Payments to suppliers** (payables only grow or are voided), ISR/IVA **withholding** on invoices (a supplier that requires it is refused), credit notes, the purchase book, receiving goods, quote attachments.
- **Sales, FEL issuance and POS, customers, receivables, cash receipts**, payroll, fixed assets, SAT/Banguat integrations, executive dashboards.
- **Bank reconciliation**, cheques, foreign-currency accounts.
- **Stock adjustments, physical counts, opening stock from the screen.**
- **Editing profiles**, a company switch inside the app, ISR calculation in the income statement (it is marked *Preliminar*).
- The DTE number, series and authorisation are typed by hand: there is no import from SAT.

---

## 14. Quick reference: where is everything

| You want | Side menu path | Who |
|---|---|---|
| Post an entry | Contabilidad → Nueva partida | `contador@`, `admin@` |
| See / void entries | Contabilidad → Partidas | read: `contador@`, `finanzas@`, `auditor@`; void: `finanzas@`, `admin@` |
| Chart, system accounts | Contabilidad → Plan de cuentas (button *Cuentas del sistema*) | read: most; edit: `admin@` |
| Close / reopen months | Contabilidad → Períodos contables | `finanzas@`, `admin@` |
| Statements and books | Reportes → (six entries) | `contador@`, `finanzas@`, `auditor@`, `tesoreria@`, `admin@` |
| Suppliers | Socios de negocio → Proveedores / Aprobación de proveedores | request `compras@`; validate `revisor@`; approve `logistica@` |
| Purchase orders | Compras → Órdenes de compra | prepare `compras@`; review `revisor@`; authorise `logistica@` / `admin@` |
| Supplier invoices | Compras → Facturas de proveedor | record `contador@`; void `finanzas@` |
| Payables aging | Compras → Cuentas por pagar | `contador@`, `finanzas@`, `tesoreria@`, `auditor@` |
| Bank accounts | Tesorería y Bancos → Cuentas bancarias | manage `finanzas@` |
| Bank movements | Tesorería y Bancos → Movimientos bancarios | record `tesoreria@`; void `finanzas@` |
| Products, stock, book | Inventarios y Activos → Artículos / Existencias / Libro de Inventarios | products `logistica@` |
| Transfers | Inventarios y Activos → Traslados | request `compras@`; authorise `logistica@` |
| Dimensions, numbering | Organización → Dimensiones… / Series de numeración | edit `admin@` |
| Users and profiles | Administración → Usuarios y perfiles | `admin@` |
| Audit log | Control → Bitácora | `admin@`, `auditor@` |

## 15. If something goes wrong

| Symptom | Cause and fix |
|---|---|
| "Demasiados intentos fallidos desde esta red" | Five wrong passwords from this computer in 15 minutes. Wait 15 minutes |
| The sign-in page loads but sign-in fails with no message | The API is not running on port 8080; start it (§1.1) |
| Everyone is signed out suddenly | The API restarted (dev session keys are made at start-up). Sign in again |
| "Sin acceso" on a screen | The profile of that user lacks the permission: sign in as the person in §14 |
| An action button is disabled with a note | Segregation of duties: someone else must do this step |
| A period error on posting | The month is closed or the year is not opened (§5.4) |
| The invoice is refused for the credit limit | The seeded suppliers have a Q25,000.00 limit; use `OC-2026-000002` or raise the limit on the supplier page (which sends it back to approval) |
| Email never arrives | Open Mailpit at `http://localhost:18025`; nothing is sent outside |
