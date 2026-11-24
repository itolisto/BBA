# Prototype map: ASTRA V52

`docs/prototype/ASTRA_V52_CAJONES_LATERALES_CORREGIDOS.html`: frozen, 1.9 MB, ~12.5k lines, single offline HTML. Line numbers below are approximate (from the V52 inventory); confirm with the `prototype-scout` agent before citing one in a rule or use case.

## How it is built

- About 50 numbered IIFE patches (`<script id="bba-vNN-...">`). Each saves the previous global (`construirMenu`, `ir`, `entrar`, `persistCore`, `entSave`, `VISTAS.x`) and wraps or replaces it. **The last definition wins.** `construirMenu` is redefined ~20 times.
- MutationObservers (L7147, 8160, 8343, 10091, 11018, 11113) re-inject menu links after re-renders; many patches add a `setTimeout` re-render.
- Screens are functions in the global `VISTAS` registry; `ir(view)` (L1392) renders one in `#lienzo`. Final menu: `MENU22` (L6368).
- No CDNs and no base64 assets. `XLSX` is called for SAT Excel import (L7874) but never loaded, so that path errors. Printing uses `window.print` and pop-ups.

## State

- `S` (L653): users, products, clients, suppliers, stock (`S.existencias`, key `prod:suc`; single writer `moverInventario` L846), kardex, entries (`partidas`), sales, purchases, expenses, collections, quotes, transfers, audit log, cash, periods, counters; later `pagosProveedores`, `ordenesCompra`.
- `ENT` (L2558): companies, regions, agencies, branches, cost/profit centers, budgets, report templates, assets, employees, payroll, members/loans, approvals, FEL, settings.
- localStorage: `BBA_CORE_ENTERPRISE`, `BBA_CORE_CORESTATE`, `BBA_CORE_ASTRA_V41_OFICIAL_ESTADO`, `bba28_users`, `bba_core_fx_rates_v32`, and demo-seed markers.
- Chart of accounts: JSON block `astraNomenclaturaOficialV41` (L11235). Port only this; the 4-digit legacy codes (L575) are dead.

## Quirks to remember when porting

- Demo "today" differs per patch (2026-03-15 vs 2026-09-05); fiscal year is hard-coded `ANIO=2026`.
- Plaintext demo credentials in the HTML and localStorage. Never copy them.
- Many views are defined several times; read the highest-line definition.

## Side drawers ("cajones laterales")

Right-hand panel of the chart of accounts (`#a41Side`, `renderSide41` L11520): one drawer per family (Catálogo, Activo, Pasivo, Patrimonio, Ingresos, Costos, Gastos) with account counts and posting-account counts. V52 is a CSS-only fix of those drawers (L12513). The same three-zone layout (record card, tree, drawers) is reused in Dimensiones (L10366).

## Design tokens

The prototype has no design system (72 style blocks, 1,910 hex colours). What it contains, what we keep and what was dropped: `.claude/skills/design-system/references/prototype-audit.md`. The new system: `.claude/skills/design-system/` (ADR-0008).

## Final menu (located 2026-11-20)

What a signed-in user sees after every patch: `MENU22` (L6368-6381, built by `buildMenu22` L6383) plus the links later patches insert. 60 links to 55 screens; Reportería repeats the five books and statements of Finanzas (`diario`, `mayor`, `balance`, `resultados`, `comprobacion`). The menu is the same for every profile: `buildMenu22` keeps an entry when its view function exists and checks no permission; some screens check inside. "Ventas y Clientes" is renamed "Ventas y Facturación" in the page (L11096). Three more screens are reached from buttons only: Facturación Masiva (L8553), Configuración de Clientes (L6983), Aprobación de Clientes (L6996). Status: 22 of 55 built (users and profiles, and the audit log, added 2026-11-20; dimensions and the organisation overview, 2026-11-20; suppliers and their approval, 2026-11-21; the inventory screens, 2026-11-21; purchase orders, supplier invoices and payables, 2026-11-23) (review: `docs/reviews/2026-11-20-prototype-coverage.md`); "to design" marks a sketch with no working logic behind it, which is designed rather than ported.

| Group | Entry | View | Winning definition | Here |
|---|---|---|---|---|
| Dashboards | Inicio Ejecutivo | `bbaHome` | `homeExecutive` L5624 (L5646) | UC-REP |
| Dashboards | Panel de Control | `panel` | L3035 (wrapper L9890) | UC-REP |
| Dashboards | Junta Directiva | `junta` | L4804 (wraps L4495, L4288) | UC-REP |
| Dashboards | Gerencia | `gerencia` | L5585 | UC-REP |
| Dashboards | Rentabilidad por Cliente | `rentabilidadClientes` | `rbView` L4800 (L4802); a static list, not ledger data | UC-REP (to design) |
| Finanzas y Contabilidad | Partidas Masivas · SAT/FEL (inserted L6637) | `partidasMasivasSAT` | L7919 (wrapper L8036) | UC-INT |
| Finanzas y Contabilidad | Tipo de Cambio · Banguat (inserted L7215) | `tipoCambioBanguat` | L7214; rate hard-coded | UC-INT |
| Finanzas y Contabilidad | Partida de Diario | `partidaManual` | click listener L9018 opens the overlay `open18` L9016 | **Built**: `/contabilidad/nueva-partida` (UC-JRN-001) |
| Finanzas y Contabilidad | Libro Diario | `diario` | `renderDI` L12239 (`install()` L12351) | **Built**: `/reportes/libro-diario` (UC-FIN-002) |
| Finanzas y Contabilidad | Mayor General | `mayor` | `renderMA` L12267 | **Built**: `/reportes/libro-mayor` (UC-FIN-003) |
| Finanzas y Contabilidad | Balance General | `balance` | `renderBG` L12190 | **Built**: `/reportes/balance-general` (UC-FIN-005) |
| Finanzas y Contabilidad | Estado de Resultados | `resultados` | `renderER` L12181 | **Built**: `/reportes/estado-de-resultados` (UC-FIN-004) |
| Finanzas y Contabilidad | Balance de Comprobación | `comprobacion` | `renderBC` L12219 | **Built**: `/reportes/balanza` (UC-FIN-001) |
| Finanzas y Contabilidad | Cambios en el Patrimonio | `patrimonio` | `equityView` L3822 (L3900) | **Built**: `/reportes/cambios-en-el-patrimonio` (UC-FIN-006) |
| Finanzas y Contabilidad | Plan de Cuentas | `paramContable` | `openPlan41` L11712 (L11769) | **Built**: `/contabilidad/plan-de-cuentas` (UC-COA-001..005) |
| Finanzas y Contabilidad | Dimensiones y Centros de Costo (inserted L10089) | `dimensionesContables` | `open35` L10261 (L10275) | **Built**: `/organizacion/dimensiones` and its tabs (UC-DIM-001..004, 2026-11-20); the journal's lines and the accounts' defaults carry them |
| Finanzas y Contabilidad | Períodos Contables | `periodos` | `ledgerPeriods` L2913 (L2927) | **Built**: `/contabilidad/periodos` (UC-PER-001..004) |
| Socios de Negocio | Proveedores | `proveedores` | L7648 | **Built**: `/socios/proveedores` and a supplier's page (UC-SUP-001..009) |
| Socios de Negocio | Configuración de Proveedores | `configProveedores` | L6519 | Not ported: a second table of the same suppliers that configures nothing (UseCase-SUP.md, parity) |
| Socios de Negocio | Aprobación de Proveedores | `aprobacionProveedores` | L6834 | **Built**: `/socios/proveedores/aprobaciones` (UC-SUP-001, UC-SUP-005..007) |
| Socios de Negocio | Plan de Autorización (inserted L6717) | `planAutorizacionProveedores` | L6835 | UC-APR (display text only; the supplier's page shows its rounds, ADR-0017) |
| Compras | Órdenes de Compra | `ordenesCompra` | `orders` L7313 (wrapper L7770) | **Built**: `/compras/ordenes` and an order's page (UC-PUR-001..010) |
| Compras | Facturas de Proveedor | `facturasProveedores` | `invoicesView` L7731 (L7738) | **Built**: `/compras/facturas`, an invoice's page and `/compras/facturas/nueva` (UC-PAY-001..004) |
| Compras | Cuentas por Pagar | `cxp` | `apView` L3792 (wrapper L5843) | **Built**: `/compras/cuentas-por-pagar` (UC-PAY-005); supplier payments ("Registrar pago" `bba18PayOpen` L5834, modal `bba18PayInvoice` L5835-5836, posting `bba18PostPayment` L5837) **Built** with 6c-2 (2026-11-23): `/compras/pagos`, `/compras/pagos/nuevo`, `/compras/pagos/:id` (UC-PAY-006..011); "Pagar" per row of `/compras/cuentas-por-pagar` opens the prepare page |
| Compras | Retenciones ISR | `retencionesProveedores` | `retentionView` L5934 (L5936) | UC-PAY |
| Compras | Gastos y Servicios | `gastos` | `expenseView` L3881 (L3900) | UC-PAY (UseCase-PAY.md, "Not written yet") |
| Ventas y Facturación | Facturación y Ventas | `ventas` | L3378 (wrapper L11081) | UC-SAL |
| Ventas y Facturación | Facturación Tienda · POS (inserted L11106) | `pos38` | `openPOS39` L11060 | UC-POS |
| Ventas y Facturación | Cotizaciones | `cotizaciones` | L2688 | UC-SAL |
| Ventas y Facturación | Clientes | `clientes` | L6982 | UC-CLI |
| Ventas y Facturación | Cuentas por Cobrar | `cartera` | L1933 | UC-CLI |
| Ventas y Facturación | Notas de Crédito / Débito | `notasSocios` | `notesView` L3786 (L3900) | UC-SAL |
| Tesorería y Bancos | Caja y Bancos | `caja` | L1976; a POS till session | UC-POS |
| Tesorería y Bancos | Conciliación Bancaria | `bbaConciliacion` | `reconciliation` L5332 (L5375); fixed pairs and scores | UC-TRE (to design). The prototype has no bank-account screen or master (a bank account is a ledger account picked by a name filter, `bankOptions` L5833): UC-TRE-001..004 "Cuentas bancarias" and UC-TRE-005..008 "Movimientos bancarios" are **Built** (new screens, `/tesoreria/cuentas-bancarias`, `/tesoreria/movimientos`); the reconciliation is still to design (increment 10) |
| Tesorería y Bancos | Flujo de Efectivo | `flujo` | `cashFlowView` L3829 (L3900); reads legacy 6-digit cash accounts | UC-REP (to design) |
| Inventarios y Activos | Artículos / Productos | `productos` | L1787 | **Built**: `/inventario/articulos` and `/inventario/articulos/:id` (UC-INV-001..005): the list, the product's page and kardex, create and change (the prototype has no create or edit) |
| Inventarios y Activos | Existencias | `inventario` | L1854 (wrapper L4457) | **Built**: `/inventario/existencias` (UC-INV-006) |
| Inventarios y Activos | Libro de Inventarios | `libroInventarios` | `ledgerInventoryBook` L2897 (L2927) | **Built**: `/inventario/libro` (UC-INV-007) |
| Inventarios y Activos | Traslados | `traspasos` | L2699 | **Built**: `/inventario/traslados` (UC-INV-008..011): list, request, authorise, reject |
| Inventarios y Activos | Activos Fijos | `activos` | `assetView` L3844 (L3900) | UC-AST |
| Inventarios y Activos | Libro de Activos Fijos | `libroActivos` | `assetBookView` L3847 (L3900) | UC-AST |
| Nómina y Operación | Nómina y Operación de Guardias | `nomina` | `btPayrollView` L4704 (L4720) | UC-PRL |
| Integraciones | Centro de Integraciones | `bbaIntegraciones` | `integrations` L5322 (L5374); three cards | UC-INT (to design) |
| Integraciones | SAT / FEL / DTE | `fel` | L2718; queue shows "Pendiente integración" only | UC-INT (to design) |
| Reportería | Centro de Reportería | `bbaReportes` | `reportCenter` L5307 (L5373) | UC-REP |
| Reportería | Libro de Compras | `bbaLibroCompras` | `purchaseBook` L5272 (wrapper L6092) | UC-REP |
| Reportería | Libro de Ventas | `bbaLibroVentas` | `salesBook` L5289 (wrapper L6092) | UC-REP |
| Reportería | Resultado por Región | `resultRegion` | `bbafRegion` L4081 (L4289) | UC-REP |
| Reportería | Resultado por Línea de Negocio | `resultBL` | `bbafBusinessLine` L4092 (L4290) | UC-REP |
| Auditoría y Control | Centro de Control | `bbaControl` | `controlCenter` L5350 (L5376); a hard-coded period | UC-AUD (to design) |
| Auditoría y Control | Bitácora de Auditoría | `bitacora` | L2360 | **Built**: `/bitacora` (UC-AUD-001..002) |
| Configuración | Usuarios y Perfiles (inserted L6837) | `seguridadUsuarios` | L6817 | **Built**: `/usuarios`, `/usuarios/perfiles` (UC-AUTH-005..014); the tabs Planes de autorización and Segregación wait for UC-APR |
| Configuración | Planes de Autorización (inserted L6837) | `planesAutorizacionERP` | L6818 | UC-APR |
| Configuración | Organización y Centros | `organizacion` | `corrOrganization` L4490 (L4491) | **Built** as the tab "Estructura" of `/organizacion/dimensiones` (UC-DIM-001, 2026-11-20); its print waits for UC-REP |
| Configuración | Configuración y Respaldos | `configEnt` | L3381; backups are infrastructure here | UC-ORG (to design) |

Not in the final menu but defined: the entries list `partidas` (L2157), `pos` (L1421), `presupuestos` (L4293), `direccion` (L4487), `analisisCruzado` (L4291), `dimensionesAnaliticas` (L4292), `repDiario`, `rankings`, `disenador`, `comprasUI`, `asociados`, `facturaProveedorNueva`, and the books' `libroVentas` / `libroCompras` remaps of L12351 (the menu links `bbaLibroVentas` / `bbaLibroCompras`).

## Key screens (winning definitions, located 2026-11-09)

| Screen | Winning code | What it shows |
|---|---|---|
| Sign-in | markup L518-538, `installLogin28` L6900, layout L10614 | One centred card: "ERP" chip + "BBA CORE", kicker "ACCESO SEGURO", h1 "Iniciar sesión", fields "Usuario"/"Contraseña", button "Ingresar a BBA CORE", error "Usuario, perfil inactivo o contraseña incorrecta." Demo-user buttons exist (hidden `#usuarios`). |
| Home ("Inicio Ejecutivo") | `homeExecutive` L5624-5645 (`VISTAS.bbaHome` L5646) | Four stat tiles (Ventas acumuladas, Resultado + margen, Partidas contabilizadas, Caja y bancos), four module cards (Panel de Control, Junta Directiva, Gerencia, Rentabilidad por Cliente), four mini tiles (CxC, CxP, Inventario valorizado, Situación patrimonial), one notice. No table. |
| Menu | `MENU22` L6368-6381, `buildMenu22` L6383, later insertions L6837, L8689, L10089, L11096-11108 | 12 groups (Dashboards, Finanzas y Contabilidad, Socios de Negocio, Compras, Ventas y Facturación, Tesorería y Bancos, Inventarios y Activos, Nómina y Operación, Integraciones, Reportería, Auditoría y Control, Configuración); groups 1 and 3 open by default; active `bbaHome`. |
| Rail footer | `.rail-pie` L546-549, `setRail27` L6803 | User name, profile name, "Cerrar sesión". No topbar, no company, no period in the shell. |
| Partida de diario (nav click) | overlay `open18` L9016 (listener L9018), state `J18` L8973 | Header: Tipo de partida (DI · Diario, types from `LEDGER_DOCS` L2773), Fecha, Empresa, Sucursal / Agencia, Socio, Cliente / Proveedor, Referencia. Grid: Cuenta contable · código + nombre, Descripción, Centro de costo, Dimensión de negocio, Proyecto, Debe, Haber, ×. "TOTALES DE LA PARTIDA"; indicator "PARTIDA CUADRADA · Q d = Q h" / "PARTIDA DESCUADRADA · NO SE PUEDE GUARDAR · Diferencia Q". Buttons: Limpiar, Menú principal, Guardar y contabilizar. **No draft, no void button**; `anularPartida` L758 is only reached from sale annulment. |
| Partida de diario (page) | `manual48` L8427 (`VISTAS.partidaManual` L8448) | Same idea with "Concepto general", two starting lines, "Ver Libro Diario". |
| Entries engine | `crearPartida` L2848 (overrides L718) | Number `TIPO-AAAA-000001` per type and year; estado `CONTABILIZADA`; errors for closed period, grouping account, debe+haber on one line, fewer than two lines, descuadre. States used: CONTABILIZADA, ANULADA only. |
| Libro diario (formal) | IIFE L12066, `install()` L12351, `renderDI` L12239 | Filters: Informe contable, Fecha inicial, Fecha final, Folio inicial propuesto. Columns: Fecha, Cuenta, Descripción, Concepto / Referencia, Débitos, Créditos. Rows: partida header "DD/MM/AAAA · PARTIDA n · tipo", lines, "Explicación: …", "SUMAS IGUALES · n"; per page "SUMA DEL FOLIO", "ACUMULADO"; 28 units per page. Header: org line, "LIBRO DIARIO", "Del … al … · Quetzales GTQ", "FOLIO 0000001", "Página n / N", "PRELIMINAR — no habilitado"; footer "Emisión: … · Impresión preliminar sujeta a autorización y verificación contable". No NIT, no signatures. |
| Partidas list (no link in the final menu) | `VISTAS.partidas` L2157, `tablaPartidas` L2177, `verPartida` L2196 | Filter "Todos los orígenes"; columns Número, Fecha, Concepto, Origen, Importe, Estado, Ver (modal with Cerrar only). |
| Plan de cuentas | `openPlan41` L11712, `renderSide41` L11520, `renderList41` L11534, `renderDetail41` L11656; families `CLASS41` L11376 | Drawers: Catálogo, Activo, Pasivo, Patrimonio, Ingresos, Costos, Gastos with "N cuentas · M movimiento(s)" (counts hidden by V52 CSS L12544); default Activo, selected `111010101`. Tree row: expand arrow or dot, code, name, "Auto" tag, "Baja" pill, "N sub." or balance; role only in the ficha. Ficha: "MANTENIMIENTO DE CUENTA", Saldo, Partidas registradas, Identificación contable, Presupuesto y control, Dimensiones y automatización, buttons Ver Mayor / Libro Diario / Guardar cambios. Levels 1,2,3,5,7,9 digits; 364 accounts, 113 sumarias, 251 movimiento. Source names carry encoding errors ("OPERACIËN"). |
| Dimensiones | `open35` L10261, drawers `side35` L10254 | Same three zones; drawers Regiones y Sucursales, Centros de Costo, Dimensiones de Negocio, Proyectos (counts visible). |
| Mayor general | A46 `renderMA` L12267 (`install()` L12351 remaps mayor/balance/resultados/comprobacion) | Filters: Informe contable, Fecha inicial/final, Cuenta de movimiento, Alcance (Cuenta seleccionada / Todas las cuentas), Folio. Columns Fecha, Partida, Explicación, Debe, Haber, Saldo; per account: group row, "SALDO ANTERIOR", movements, "TOTALES código · SALDO FINAL"; signed balance; "(CONTINUACIÓN) · SALDO TRASLADADO". Includes ANULADA entries in sums (only right if reversals exist). |
| Balance de comprobación | `renderBC` L12219 | "BALANCE DE COMPROBACIÓN DE SUMAS Y SALDOS"; filter "Nivel de presentación" 1–6 (default 4); columns Código / Cuenta, Inicial deudor/acreedor, Debe, Haber, Final deudor/acreedor; "TOTALES GENERALES"; note with the three checks or "ADVERTENCIA: EXISTE DESCUADRE"; red banner "Advertencia de conciliación…". |
| Balance general / Estado de resultados | `renderBG` L12190, `renderER` L12181 (`resultRows` L12162) | BG: "ESTADO DE SITUACIÓN FINANCIERA", Fecha de corte, Nivel, comparativo al 31/12 anterior; sections ACTIVO CORRIENTE (11), NO CORRIENTE (12,13), PASIVO CORRIENTE (21), NO CORRIENTE (22,23), PATRIMONIO (3), "Resultado del ejercicio no trasladado", TOTAL ACTIVO, TOTAL PASIVO + PATRIMONIO + RESULTADO, DIFERENCIA DE CUADRE. ER: fixed rows (Ventas netas, Total costo, Utilidad bruta, Resultado de operación, Resultado antes de ISR); "No se calcula ISR". |
| Períodos contables | `ledgerPeriods` L2913, `cerrarPeriodo` L2337, `abrirPeriodo` L2343 | One card per "Ejercicio YYYY"; columns Período, Desde, Hasta, Partidas, Estado (ABIERTO/CERRADO); "Cerrar" runs without confirmation; "Reabrir" opens a modal asking the motive, logged PERIODO_REABIERTO (CRITICO); "Crear ejercicio". |
| Dimensiones | `open35` L10261, seeds L10177-10236 | Drawers Regiones y Sucursales (4 regions 01–04, 8 branches), Centros de Costo (01–06), Dimensiones de Negocio (01–07), Proyectos (none); record card "Datos maestros" with Eliminar (disabled with movements) / Inactivar / Guardar cambios; new-record codes 2/4/2/2/3 digits. |
| Flujo de efectivo / Patrimonio | `cashFlowView` L3829, `equityView` L3822 | Eight filters (Desde, Hasta, Compañía, Región, Agencia, Sucursal, Centro de costo, Línea de negocio); cards "Flujo por actividad" (operación, inversión, financiamiento, variación neta) and "Variación mensual"; equity rows Saldo inicial, Aportes/retiros, Resultado integral, PATRIMONIO AL CIERRE. |
| Caja | `VISTAS.caja` L1976 | A POS cash session, not bank accounts: "Fondo inicial", "Abrir caja"; open: Fondo inicial, Ventas en efectivo, Entradas / Salidas, Debe haber en caja, "Efectivo contado", "Cerrar caja y arquear"; a difference logs CAJA_CERRADA (CRITICO). |
| Conciliación bancaria | `reconciliation` L5332 | Cuenta bancaria, Período, "Cargar estado de cuenta", "Reglas de match"; pairs bank row ↔ ERP row with a score (98 %, 94 %) and "Acción sugerida"; no matched/unmatched totals. |
| Productos / Existencias / Libro de inventarios / Traspasos | L1787, L4457→L1854, L2897, L2699 | Productos: Código, Producto, Categoría, Existencia, Costo, Precio base, badges Servicio/Bajo, detail modal with Precios por volumen, Existencia por sucursal, Kardex (Fecha, Tipo, Documento, Ent., Sal., Saldo). Existencias: per-branch columns, "Bajo mínimo", "Valor total del inventario". Libro: Fecha de corte, Sucursal, Buscar producto. Traspasos: Folio, Fecha, Trayecto, Producto, Cantidad, Flujo (Solicitud → Autorización → Ejecución), "Autorizar", modal Origen/Destino/Producto/Cantidad; quantities are integers. |
| Activos fijos | `assetView` L3844, book `assetBookView` L3847; overridden `controlAssetView` L3130 had "Generar depreciación mensual" | Columns Código, Activo, Factura / proveedor, Clase, Factura c/IVA, Base sugerida, Capitalizado, Dep. acumulada, Valor libros, Partida AF; rates by class (Mobiliario 20 %, Cómputo 33.33 %, Vehículos 20 %, Edificios 5 %, Maquinaria 20 %, Herramientas 25 %, Terrenos 0 %); straight line monthly = value × rate / 12. |
| Nómina | `btPayrollView` L4704 | Período, Vista de planilla (Mes completo, 1ª, 2ª quincena); KPIs Guardias activos, Marcaciones sincronizadas, Ausencias, Horas extra, Neto a pagar, Horas cliente; tabs Planilla, Asistencia integrada, Expedientes, Cobertura por cliente, Pre-facturación, Reglas Guatemala; columns Empleado, Cliente / turno, Salario, Bonif., Turnos, Faltas, H. 1.5x, H. 2x, Extras, Desc. falta, IGSS 4.83 %, Neto; "TOTAL PLANILLA"; formulas L4653. |
| Bitácora / Centro de control | `VISTAS.bitacora` L2360, `controlCenter` L5350 | Columns Fecha y hora, Usuario, Evento, Descripción, Severidad (INFO/ALERTA/CRITICO); no entity column (the mock-up adds one per ADR-0010). Centro de control: KPI cards only. |
| Usuarios y perfiles / Planes | `VISTAS.seguridadUsuarios` L6817, data L6768-6816 | Tabs Usuarios, Perfiles y permisos, Planes de autorización, Segregación de funciones; users columns Usuario, Código, Área, Perfil, Nivel, Estado; permission matrix function × profile (15 rows, 6 profiles); eight plans with stages 01 Carga / 02 Supervisión / 03 Autorización and a rule text; no editor, no thresholds. |
| Integraciones / Organización | `integrations` L5322, `corrOrganization` L4490 | Three connector cards (Apps ASTRA, SAT / DTE, Bancos). Organización: KPIs Regiones, Departamentos, Líneas de negocio, Centros de costo; tables Regiones y Departamentos (Operación badge), Centros de Costo, Líneas de Negocio. |
| Proveedores | `VISTAS.proveedores` L7648, form `bba37SupplierForm` L7629, approval queue L6834, config L6519 | Directory: KPIs, search, columns Código, Proveedor, NIT, Productos / servicios, Saldo CxP, Estado (ACTIVO, PENDIENTE_VALIDACION shown as "PENDIENTE REVISIÓN" or "PENDIENTE VALIDACIÓN" depending on the screen, PENDIENTE_APROBACION, RECHAZADO, INACTIVO, BLOQUEADO). Form tabs General / Fiscal / Contabilidad / Crédito y pagos; "Enviar a validación" sets PENDIENTE_VALIDACION. Queue: stages 01 Captura (Auxiliar de Compras) / 02 Revisión (Supervisor) / 03 Aprobación (Gerente de Logística); Validar, Autorizar alta, Rechazar (motive modal); reviewer ≠ creator, approver ≠ both (`qualify27` L6825). |
| Órdenes de compra | `orders` L7313, form `bba34NewPO` L7315, tiers `approvalRule` L7285 | Columns OC, Fecha, Proveedor, Líneas, Total, Plan, Estado, Responsables (C/R/A), Acciones; states BORRADOR, PENDIENTE_REVISION, PENDIENTE_AUTORIZACION, APROBADA, RECHAZADA, FACTURADA, FACTURADA_PARCIAL; tiers ≤ Q5,000 Supervisor, ≤ Q25,000 Gerente de Logística, > Q25,000 Dirección; form header Proveedor, Fecha OC, Fecha requerida, Sucursal, Centro de costo, Moneda, Referencia cotización (required > Q5,000), soporte, Observaciones; lines Tipo, Artículo, Cantidad, Precio estimado, Total; no IVA line; "Guardar borrador", "Enviar a revisión". Numbering OC-000001. |
| Facturas de proveedor / CxP / Retenciones ISR | `invoicesView` L7731, `apView` L3792 + wrapper L5843, `retentionView` L5936 | Invoices: "Órdenes disponibles para convertir" (match by NIT, "Convertir a factura" / "Facturar saldo") and "Documentos contabilizados"; a non-ACTIVO supplier is refused. CxP: aging cards Total, Corriente, 1–30, 31–60, 61–90, +90. The payment modal "Pago a proveedor" is opened from the supplier file ("Registrar pago" L5916, `bba18PayOpen` L5834), not from CxP: Método de pago (Cheque / Transferencia / ACH / Electrónico), Fecha de pago, Monto, "Cuenta bancaria origen", "Referencia / número de cheque", Beneficiario, Observación (L5835-5836) → "Aplicar pago y contabilizar" (built as UC-PAY-008..009). ISR: columns Fecha, Proveedor, NIT, Factura, Régimen / regla, Base, Retención, Partida, Estado (PENDIENTE_SAT / PAGADA_SAT); rule 5 % ≤ Q30,000 + 7 % above for Opcional Simplificado; account shown as legacy `2106`. |
| Ventas / POS / Cotizaciones / Clientes / Cartera / Notas | L3378, POS L1421 (+ `injectInvoiceFX` L7216), L2688, L6982 (form L6989, queue L6996), L1933, `notesView` L3786 | Ventas: filter Todas / Emitidas / Anuladas con NCV / Anuladas históricas; columns Número, Fecha, Cliente, Condición, Total, Saldo, Estado; no serie/número FEL. POS: Fecha, Cliente, Condición, Forma de pago, Descuento, Moneda, Tipo de cambio; Subtotal, Descuento, Base imponible, IVA 12 %, TOTAL, "COBRAR"; numbering VTA-000001. Clientes: KPIs, columns Cliente, NIT, Contacto, Crédito, Saldo, IVA, Estado; form tabs GENERAL / CREDITO / FISCAL / CONTA / DIM; same three-stage queue. Cartera: aging by sale date minus 30 (not due date). Notas: 60-day eligibility (Disponible / Vence en N días / Bloqueada), notes BORRADOR → AUTORIZADA, form Tipo, Fecha, Socio, Factura, Monto, Motivo. |
| Facturación masiva / FEL / Partidas masivas SAT | L8562 (`bba49BuildBatch` L8553), `VISTAS.fel` L2718, L7873 | Batch: five steps (Cliente, Operación, Pre-factura, Factura, Contabilidad), KPIs, table with checkbox, Cliente / NIT, Contrato / Profit Center, Horas, Cobertura, Base, IVA, Total, Crédito disponible, Estado (EMITIDA, CLIENTE PENDIENTE, REVISADA, BORRADOR); emit confirm text. FEL: config Proveedor / Certificador, NIT emisor, Establecimiento, Correo DTE; queue with "Pendiente integración" only (no certified states exist). DTE recibidos: steps Importar → Conciliar → Prepartidas → Revisar y contabilizar; chips; badges CONTABILIZADA, PREPARTIDA REVISADA, PREPARTIDA, MATCH OC, LISTA, REVISAR OC, EXCEPCIÓN, BLOQUEADA. |
