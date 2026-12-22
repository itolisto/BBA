# Gap capture, coverage delta (2026-12-21)

Stack: bba-e2e-8 (throwaway; UI writes allowed). 74 page records (3 variants each), 54 dialog records (2 variants each), 330 shots, prefix `gap__` under shots/<area>/. Metrics: gap/metrics-gap.jsonl (same fields as metrics.jsonl, plus `gap:true`).

## 1. Till (cajero@, supervisor@, admin@)
- Open till: cash-desk@cajero open-session / with-sale / closed-in-review; cash-sessions@cajero open-session-page.
- POS: counter@cajero open-session-empty, one-line, payment-step, sale-issued (VTA-2026-000025 certified, cash Q4.50, needed to reach the deposit).
- Dialogs: Cerrar caja / arqueo (blank and with a Q480 count), Registrar depósito (empty and filled), Autorización del supervisor (price tag on a line), Apertura de caja (other branch).
- Deposit made (UX-0001, Q4.50). Supervisor: sessions list with open session, session page, Anular depósito, Revisar el cierre (session closed with shortage Q20 -> review; confirmed as supervisor, cashier bears it), shortages with row + Registrar reintegro, admin limit dialog.
- Not reached: Corregir depósito (needs a confirmed deposit = bank statement line), second branch session.

## 2. Dimensiones (admin@, rrhh@)
Real routes: /organizacion/dimensiones (Estructura, already captured), /sucursales, /centros-de-costo, /lineas-de-negocio, /proyectos. The four tabs captured for admin and rrhh. The first pass tried wrong URLs (/organizacion/sucursales ...) which redirect to /: those four "not reached" routes do not exist.

## 3. Finance dialogs (admin@)
Períodos: reapertura (request), Verificaciones (2026-11), Cerrar período (2026-11). Bitácora: event detail x3 (login events; no critical row in the first 50). Cuentas del sistema: Cambiar. Rubros de flujo: Nuevo, Editar, Mapa de cuentas > Asignar rubro. Límite de caja: Cambiar. Terminales: Cambiar nombre. Dimensions: Nueva/Editar/Inactivar/Eliminar for region, branch, cost centre, business line, project. Budget line managers "Cambiar" is an inline form, not a dialog (budget-control managers-edit-inline).

## 4. Payroll (rrhh@, admin@, operaciones@)
Created via UI as rrhh@: 1 alta (MOV-2026-000001), 1 baja (A-0002, MOV-2026-000002), 1 IGSS suspension (G-0001, with a PNG proof; MOV-2026-000003), 1 pay change (G-0001, 5,200.00 from 16/12/2026, pendiente). Captured: altas, bajas, suspensiones, cambios, expedientes (+ file detail, pending change), control de personal, autorizaciones (admin: request row, decision radios), planillas, planilla NOM-2026-000002 detail and /boletas, lotes, liquidaciones, asistencia, as rrhh@ and admin@; operaciones@ only has Asistencia in its menu (captured; other routes not in its menu). Dialogs: alta (filled), baja, suspensión (blank/filled), corregir and retirar of each, Proponer cambio de pago (and its 422 minimum-wage error state).

## 5. Record pages
Reached: /ventas/notas-de-cargo-y-abono/:id (customer note NRC-2026-000001, plus the form and confirm dialog), /compras/pagos-sat/:id (PSA-2026-000002, with form and confirm), /ventas/cotizaciones/:id/editar, /nomina/planillas/:id/boletas, the Mapa de cuentas tab.
Still not reached, with reason: asociacion estado-de-cuenta/:id, consulta-movil/:id, solicitudes/:id/documento/:kind (ASOC tenant, lists empty, other tenant users); integraciones dte-recibidos/:id (+registrar) (needs a DTE import); compras ordenes/:id/editar (only draft belongs to another creator, route redirects); importaciones/:id (+editar) and regularizaciones/:id and pagos-empleados/:id and liquidaciones/:id (multi-user create, approve, pay chains); compras notas-de-credito/:id (needs a posted invoice); reportes segmentos-presupuestarios/:id; ventas facturacion-masiva/:id (rows not clickable); tesoreria liquidaciones/:id (needs card sales and a settlement).

## Odd
- Períodos at 768 px: the Acciones column (Verificaciones, Cerrar, Reabrir) is clipped to the right edge ("Verifi...") and the table scrolls inside its card; the Acciones header is not visible. The quote edit form also reports horizontal overflow at 768 px.
- Customer note confirm text ends in a double period ("S.A..").
- Counter payment step (inline "Cobro" card) has no dialog; a Q5.00 tender for Q4.50 shows change correctly.
- Suspension for the first employee of the picker (not G-0001) answers 409 "No hay una quincena abierta" while the page shows a fortnight (it works for G-0001); cause not verified (frequency or period of that employee).
- Pay change dated 01/01/2027 answers 422 for a missing 2027 minimum wage: a legal-rules data gap for the next year.
- Raw keys: none seen on any captured page. Console errors only from the deliberate 4xx submits above.
