# Manual de demostración de BBA CORE

*Traducción al español de `manual-demo.md` (2026-12-10). Si ambos difieren, manda la versión en inglés, que se corrige primero. Este archivo trae la contraseña de la demostración escrita (§1.2): es la de las semillas locales de `db/seeds/README.md`, que solo abre una base de datos local o la de la demostración en AWS.*

Para la persona que presenta. Escrito por primera vez el 2026-12-01 a partir del código, los casos de uso y los archivos de traducción; puesto al día el **2026-12-07**, después de los siete slices integrados ese día (12c, 12d, 12e, 15a, 18a, 19a, 23a), y sus §1.3 y §16b se refrescaron el **2026-12-10** después de los slices llegados desde entonces (13a, 12f, 17-adj, T-AR, T-PRICE, 19b, 19c, 18c, 18d, 18e): las cifras de allí son las de una ejecución nueva del script ese día. Los datos de la demostración del §1.3 son la carga de hoy: `scripts/demo-data.py` ejecutado sobre un entorno nuevo el 2026-12-10, con sus cifras tomadas del resumen del script y leídas de nuevo a través de la API. Las pantallas que llegaron después del 2026-12-07 (los tableros, los precios, el descuento por segmento, el padrón, los movimientos de los activos fijos, la venta de un activo, el flujo de efectivo, las verificaciones del cierre) están escritas desde el código y sus especificaciones e2e, no ensayadas por una persona. Los actos en vivo del §6 (las aprobaciones), §7.2, §8 (factura, pago), §9, §10 (venta y anulación), §11, §12, §13, §14, §15 y §16.3 se ensayaron a través de la API sobre una copia desechable del entorno antes del 2026-12-07 (nunca sobre la base de datos de la demostración, por lo que el estado inicial del §1.3 está intacto), y los tableros y las notas de botones deshabilitados se vieron en las pantallas reales. **No ensayado:** la digitación de los §5.1 a §5.4, §6.1, §7.1, §4 y §19, la ruta por el navegador de las dos importaciones de archivo (las pruebas propias de los importadores cubren los mismos encabezados y formatos), y los filtros que el slice 18a añadió al §17 (el **Período** y las fechas de la balanza de comprobación, **Comparar con** en los dos estados, el **Alcance** del libro mayor: escritos desde el código y sus especificaciones e2e, no vistos con los datos de la demostración). **Escrito desde el código, no visto en pantalla** (los datos de la historia que están detrás se cargaron y se leyeron de nuevo a través de la API, pero las pantallas no se abrieron): la aprobación en un solo paso de R3 en el §7 y la revisión de la orden en el §7.3, la factura en espera del §8.1b y su estado de cuenta en el §8.3, el registro masivo de un proveedor con órdenes abiertas en el §15, la clase de ajuste y la anulación con fecha posterior del §5 (12e), los campos de presentación de la ficha del artículo del §16.3, los precios y la cofirma del supervisor del §16b (12d), las cotizaciones del §10.5 (15a), los activos fijos del §16c (19a), y el perfil de la empresa, la exportación de la bitácora de auditoría y los planes de aprobación del §19b (23a). El slice 15b (2026-12-11) actualizó el §1.3 y el §12: las cajas (terminales), el pago mixto, el ticket, quién asume un faltante y su reintegro los cargó la historia en un entorno nuevo el 2026-12-11 (las cifras del §1.3 son las de esa carga); sus pantallas las cubren pruebas e2e, sin ensayo de una persona. Si una pantalla difiere de este texto, confíe en la pantalla y corrija el manual. La interfaz está en español, por lo que cada etiqueta en pantalla se cita en español; las explicaciones están en español.

Cada sección tiene **Decir** (un guion breve para la audiencia), **Hacer** (pasos con la ruta exacta del menú y lo que se debe digitar) y **Resultado esperado** (lo que muestra la pantalla después).

**Supuesto:** la demostración se presenta en diciembre de 2026, el mes de la carga. Las fechas de este manual son «hoy» o relativas, salvo los meses del historial. Pasado el 31 de diciembre de 2026 el año 2027 no está abierto (el §5.4 muestra cómo se abre), y el script se niega a ejecutarse fuera de julio a diciembre de 2026.

---

## 1. Antes de comenzar

### 1.1 Poner en marcha el entorno

El entorno está levantado en esta máquina: PostgreSQL, Redis, Mailpit y el almacén de archivos (`storage`, un sustituto de S3 en el puerto 19000, para las fotos de los productos) en Docker, la API en `http://localhost:8080` y la aplicación web en `http://localhost:4200`. Si no lo está, véanse `README.md` y `web/README.md` (base de datos, almacén de archivos, migraciones y semillas con `docker compose --profile seed up -d`, luego `docker compose wait seed`; la API con `./gradlew :app:bootRun --args='--spring.profiles.active=dev'`; la web con `npm start`).

Abra **http://localhost:4200**. Los correos de los flujos de invitación y de contraseña llegan a Mailpit, **http://localhost:18025** (nada sale de la máquina).

**Si la demostración corre en AWS** (`infra/aws-demo/README.md`): abra `http://<IP elástica>` (la IP sale de `terraform output`) en lugar de `http://localhost:4200`. Los usuarios y la contraseña son los mismos del §1.2. Los datos son los del §1.3 si `scripts/demo-data.py` se ejecutó contra ese entorno. Mailpit no queda abierto al público: se llega a él por SSM, como indica ese README. La conexión es HTTP simple, así que no escriba en ella contraseñas que usted use en otro lugar.

### 1.2 Cuentas

Hay una contraseña compartida para todos los usuarios de la demostración: **`lente-ribera-hebra-enlace-58`** (la misma de `db/seeds/README.md`, «Demo users»). Todos los correos terminan en `@example.test`.

Use **`admin@example.test`** para cualquier recorrido de un solo usuario: tiene todos los permisos. Para la historia completa usted alterna entre personas, porque el sistema separa funciones (quien solicita no puede aprobar; quien registra no puede anular):

| Actor | Correo | Perfil | Qué hace en la demostración |
|---|---|---|---|
| Administrador | `admin@` | `ADMIN` | Todo; el único que autoriza órdenes de compra superiores a Q25,000; invita usuarios; edita el plan de cuentas; el único que edita el perfil de la empresa (**Configuración → Empresa**) y exporta la bitácora de auditoría |
| Contador | `contador@` | `CONTADOR` | Contabiliza partidas de diario; registra facturas de proveedor (y vuelve a comparar una factura en espera con su orden); emite ventas y recibos de caja; importa los DTE de la SAT; lee libros y reportes; carga, edita y anula activos fijos; no puede anular ni cerrar períodos |
| Gerente financiero | `finanzas@` | `FIN_GER` | Aprueba, rechaza y anula pagos a proveedores; anula partidas, facturas, ventas, recibos y movimientos bancarios; cierra y reabre períodos; reabre una conciliación bancaria; fija precios de venta y la tasa de asociado; cofirma un precio o un descuento en la pantalla del vendedor |
| Auxiliar de tesorería | `tesoreria@` | `TESORERIA` | Prepara pagos a proveedores; registra movimientos bancarios y recibos de clientes; concilia bancos; revisa un cierre de caja |
| Comprador | `compras@` | `COMPRAS_AUX` | Solicita proveedores; prepara y envía órdenes de compra; propone la revisión de una orden aprobada tras una diferencia rechazada; solicita traslados de existencias |
| Revisor de compras | `revisor@` | `COMPRAS_REV` | Valida proveedores; revisa órdenes de compra (aprueba una hasta Q5,000 por sí solo) y revisiones de órdenes |
| Gerente de logística | `logistica@` | `LOG_GER` | Aprueba proveedores; aprueba órdenes hasta Q25,000 en un solo paso; autoriza o rechaza las diferencias de una factura de proveedor con su orden; autoriza traslados de existencias; crea productos (sin precios) |
| Asistente de ventas | `ventas@` | `VENTAS_AUX` | Solicita y edita clientes; emite ventas (a crédito o en mostrador); cotiza |
| Revisor de ventas | `revisorventas@` | `VENTAS_REV` | Valida clientes |
| Gerente comercial | `comercial@` | `COM_GER` | Aprueba y bloquea clientes; lee los cambios de precio (desde el slice 15b ya no cofirma) |
| Supervisora de tienda | `supervisor@` | `SUPERVISOR_TIENDA` | Cofirma un precio o un descuento en la pantalla del vendedor; revisa el cierre de un cajero; anula o corrige el depósito de otra persona (slice 15b) |
| Cajero | `cajero@` | `CAJERO` | Abre sesiones de caja, hace depósitos desde ellas y las cierra; vende en mostrador; cobra en efectivo |
| Auditor | `auditor@` | `AUDITOR` | Solo lectura en todo, más la bitácora de auditoría (sin exportar), los planes de aprobación y los cambios de precio |
| Una persona, dos empresas | `externo@` | `AUDITOR` en Empresa Demo, `ADMIN` en Otra Empresa Demo | Muestra el selector de empresa al ingresar y «Cambiar empresa» en el menú (pide la contraseña otra vez) |
| Una persona, Empresa Demo y la Asociación | `direccion@` | `ADMIN` en las dos | El cambio de empresa de la demostración (UC-AUTH-020) |
| Nadie | `sinperfil@` | ninguno | Muestra lo que ve un usuario sin perfil (menú vacío) |

Empresa: **Empresa Demo, S.A.** (todos los anteriores excepto `admin2@` y los usuarios `…2`, que pertenecen a **Otra Empresa Demo, S.A.** y demuestran que una empresa nunca ve los datos de la otra).

Una tercera empresa, **Asociación Solidarista Demo**, tiene sus propios `admin3@`, `contador3@` y `auditor3@` (desde el slice 23a, §19b): el plan de cuentas V41 con sus cuentas del sistema, los períodos de 2026 y su perfil de empresa, nada más. Se carga solo para la demostración; crear una empresa todavía no es una función (`db/seeds/README.md`, «The Asociación Solidarista»).

Una cuarta, **Empresa de práctica** (T-PRICE), tiene `cajero4@`, `supervisor4@` y `precios4@` y los productos, existencias y precios de la primera empresa, para practicar la caja y los precios (§16d.7; `db/seeds/README.md`, "The practice company").

**Cambiar de persona:** pie del menú lateral → **Salir** → confirmar **Salir** → ingresar de nuevo. No hay cambio de empresa dentro de la aplicación. Cinco contraseñas incorrectas desde este equipo bloquean el ingreso durante 15 minutos, así que digite con cuidado.

**Consejo:** mantenga dos ventanas del navegador, una de ellas privada, con sesión iniciada como dos personas distintas. Varios actos requieren dos personas seguidas (§6, §7, §9, §12), y así se ahorra el cierre de sesión entre ellas.

### 1.3 Los datos con los que comienza

Cargados por `db/seeds` (la base) y `scripts/demo-data.py` (la historia, cargada el **2026-12-10**). Todos los montos están en quetzales (GTQ). Los documentos con fecha están en dos lugares: el **historial** (de enero a noviembre, partidas resumen, como las cargaría una migración de libros anteriores) y los **últimos días** (ventas, sesiones de mostrador y recibos, con documentos reales).

| Área | Qué hay |
|---|---|
| Plan de cuentas | El plan de cuentas oficial V41 más cuatro cuentas de la empresa (368 cuentas); ejercicio fiscal 2026 abierto (12 meses abiertos) |
| Diario | La partida de apertura (`AP`, 2 de enero: banco, caja, existencias y los tres activos fijos de abajo) y 44 partidas resumen, cuatro por mes de enero a noviembre (ventas por región y línea de negocio, costo de ventas, compras de mercadería, gastos de operación); `AJ-2026-000001`, un **ajuste** (clase *Ajuste*) con fecha del 27 del mes pasado, Q350.00 en `211010102` *Proveedores de servicios*, que nombra al proveedor *Distribuidora La Económica* como su socio (§5.2); `DI-2026-000045` (Q480.00, un pago de electricidad contabilizado dos veces por error, con fecha del 26 del mes pasado), **anulada** por `finanzas@` con su reversión fechada **hoy**, un mes posterior abierto (§5.3); más las partidas que contabilizó cada documento (facturas de proveedor, pagos, ventas, recibos, sesiones de caja, movimientos bancarios), **diez partidas de depreciación mensual** (`DEP`, de enero a octubre, Q6,224.88 cada una: la historia las ejecuta, §16c) y dos bajas de activos (`BAJ`: la laptop dada de baja y la vendida, §16c), las cinco facturas y los cinco pagos del despacho contable con el pago a la SAT (`EG`, §8.5), y `AJ-2026-000002`, el ajuste de existencias aprobado `AJI-2026-000001` (Q18.59, §16.7); 146 partidas en total, con el reintegro de faltante `RF-2026-000001` y las dos de la venta mixta (slice 15b) |
| Resultados a la fecha | Ventas netas Q521,129.43, **resultado −Q34,912.68** (margen bruto 41.82 %, neto −6.70 %): el margen bruto se etiqueta como saludable y el neto como malo, porque diez meses de depreciación (Q62,248.80), la pérdida de la laptop dada de baja (Q5,000.00), los honorarios del despacho contable (Q27,000.00, §8.5) y las existencias dañadas (Q18.59, §16.7) están en los gastos. Dígalo antes de que alguien pregunte por qué una empresa con ventas muestra pérdida. Desde el slice 15b el faltante de Q20.00 de `CAJ-2026-000001` no es un gasto (lo debe reintegrar el cajero, §12.3) y la venta mixta `VTA-2026-000019` (§12.1) está entre las ventas |
| Saldos | Caja Tienda Q5,121.42 · Banco Industrial Q67,661.61 · BAC Q15,142.50 · Clientes Q11,686.96 (cuenta `112010107`, provisional) · Clientes tarjetas Q258.00 · IVA crédito Q8,342.88 · Inventario Q30,977.31 · Proveedores Q18,622.41 · IVA débito Q983.45 · Socios Q255,510.84 (los tres últimos son saldos acreedores). · Faltantes de caja por cobrar a cajeros (`112040111`, provisional) Q10.00: el faltante de Q20.00 menos los Q10.00 reintegrados (§12.3) |
| Activos fijos | 9 clases (*Inmuebles* … *Otros depreciables*, con sus tasas y cuentas) y 3 activos de apertura (cargados con la depreciación que acumulaban hasta diciembre de 2025; enero de 2026 es su primer mes de depreciación): `AF-2026-000001` *Pick-up Toyota Hilux 2023* (VEH, 0101), `AF-2026-000002` *Servidor de archivos Dell PowerEdge* (COMP, 0101), `AF-2026-000003` *Escritorios y sillas de recepción* (MOB, 0201); costo Q345,500.00 en la apertura. **La depreciación mensual se ejecutó de enero a octubre** (diez corridas contabilizadas; noviembre y diciembre están en espera), así que al 2026-12-10 los tres todavía llevan depreciación acumulada de Q243,696.66 y un valor en libros de Q101,803.34, y el libro de activos muestra **ninguna diferencia** frente al mayor (§16c). En la historia se compraron dos activos más (`CMP-2026-000016` y `…000017`, Q5,600.00 y Q4,800.00 de *El Estudiante*): `AF-2026-000004` *Laptop Lenovo ThinkPad* (Q5,000.00 neto) **dada de baja** (*Baja*, robada, su movimiento `MAF-2026-000002`) y `AF-2026-000005` *Laptop Dell Latitude* (Q4,285.71 neto) **vendida** a *Fundación Educativa Maya* por Q5,000.00 en `VTA-2026-000018` (*Vendido*, autorizada por `MAF-2026-000003`); el traslado de la pick-up a Quetzaltenango es `MAF-2026-000001` (§16c) |
| Proveedores | 6: tres *Activo* (*Distribuidora La Económica* y *Papelería El Estudiante*, con una cuenta de débito definida para que funcione el registro masivo de la SAT, y *Rivera y Asociados, Contadores*, la historia del ISR del §8.5, slice 14a), uno *Pendiente de revisión* (`PRV-2026-000003`), uno *Pendiente de aprobación* (`PRV-2026-000004`), uno *Bloqueado* |
| Órdenes de compra | `OC-2026-000001` *Facturada* (Q1,200) · `OC-…000002` *Aprobada* (Q12,000, **sin facturar**: la factura en vivo del §8) · `OC-…000003` *Pendiente de autorización* (Q28,800, espera al administrador) · `OC-…000004` *Pendiente de revisión* (Q900) · `OC-…000005` *Borrador* (Q420) · `OC-…000006` *Aprobada* (Q2,240, **sin facturar**: la orden a la que apunta el archivo de la SAT, §15) · `OC-…000007` *Aprobada* (Q1,200: 200 × AB-004 a Q6.00), facturada a Q6.30 por `CMP-2026-000014`, que **espera a `logistica@`** (§8.1b) · `OC-…000008` *Aprobada* (Q600: 100 × AB-004 a Q6.00), facturada a Q6.40 por `CMP-2026-000015`, cuya diferencia rechazó `logistica@`; su **revisión 1** (a Q6.40, Q640.00), propuesta por `compras@`, **espera a `revisor@`** (§7.3) |
| Facturas de proveedor | 22: once repartidas en los últimos meses; `CMP-2026-000012` Q1,200.00 (contra la OC 1) y `CMP-2026-000013` Q1,500.00 (gasto directo, pagado con cheque de BAC); `CMP-2026-000014` *Por autorizar* (Q1,260.00, OC 7) y `CMP-2026-000015` *Diferencia rechazada* (Q640.00, OC 8), ambas con fecha de hoy, ninguna contabilizada; `CMP-2026-000016` (Q5,600.00) y `CMP-2026-000017` (Q4,800.00), las dos laptops de hoy, están contabilizadas y sin pagar; `CMP-2026-000018..22`, las cinco del despacho contable (§8.5), están pagadas. **Tres están sin pagar y vencidas**: `CMP-…000005` Q1,640.00 (con fecha 105 días antes de la carga), `CMP-…000007` Q3,902.41 (75 días), `CMP-…000009` Q1,480.00 (40 días) |
| Pagos a proveedores | Catorce contabilizados (`PAG-…000001..8` y `…10..15`, los últimos cinco del despacho contable, §8.5) y **`PAG-2026-000009` en espera de aprobación** (Q1,480.00, por `CMP-…000009`) |
| ISR retenido (slice 14a) | Cinco pagos a *Rivera y Asociados, Contadores* (tres en el mes anterior, dos hoy), cuatro con ISR retenido: los Q500.00 y Q250.00 del mes anterior, pagados a la SAT en `PSA-2026-000001` (Q750.00, ambos con la constancia de la SAT), con la base del tercero (Q2,000.00) por debajo de Q2,500.00, por lo que no se retuvo nada; los Q150.00 y Q300.00 de hoy (ajustados desde Q350.00, con su motivo) **pendientes** en «Retenciones ISR», Q450.00 (§8.5) |
| Antigüedad de cuentas por pagar | Q18,622.41 al 2026-12-10: *Corriente* Q11,600.00 (Q1,200.00 de La Económica y las dos laptops, Q10,400.00, de El Estudiante), *1–30 días* Q1,480.00, *31–60 días* Q3,902.41, *61–90 días* Q1,640.00 (La Económica Q5,102.41, El Estudiante Q13,520.00); hay seis facturas y ningún rango pasado de 90 días, y la antigüedad viene en seis rangos desde T-AR. Las dos facturas en espera no están incluidas: una factura cuenta una vez contabilizada, desde su fecha de factura (BR-PAY-007). Las facturas pasan de rango conforme transcurren los días (todos los proveedores tienen 30 días de crédito): `CMP-…000012` a *1–30* el 19 de diciembre, `CMP-…000007` a *61–90* y `CMP-…000005` a *91–120* el 23 de diciembre, `CMP-…000009` a *31–60* el 28 de diciembre |
| Clientes | 14 (diez, y los cuatro del lote del padrón de abajo), cada uno con un segmento (T-AR): *Consumidor Final* (Público general), tres activos (*Hotel del Lago* con crédito de Q50,000, Institucional; *Lucía Morales Ejemplo* con crédito de Q5,000, **Empleado asociado** `DEMO-0001`; *Fundación Educativa Maya* exenta, con crédito de Q15,000, Institucional), *Constructora Altiplano* en espera de validación (su marca de RTU está apagada, Institucional), *Carlos Ruiz Ejemplo* (Empleado asociado `DEMO-0002`) en espera de aprobación, *Comercial San Andrés* bloqueado, y *Panadería La Espiga* y *Ferretería El Clavo Ejemplo* activos de contado (los tres **Pendiente de clasificar**; El Clavo se conserva para la prueba e2e de la depuración, así que en una demostración detenga a *La Espiga*), *Jorge Castillo Ejemplo* activo de contado (**Empleado no asociado**, identificado con un CUI inventado: sus facturas muestran «CUI»). Todas las personas son inventadas: los asociados reales del cliente entran solo por su propia carga del padrón. *Hotel del Lago* tiene dos contratos institucionales (`CT-HOTEL-01`, `CT-HOTEL-02`) y, después del script, *Fundación Educativa Maya* uno (`CT-FUND-01`); el script también deja un lote del padrón con cuatro asociados inventados (*Padrón de asociados de ejemplo …*) en espera de su revisión, cuyos cuatro clientes (`CLI-2026-000011..14`, *Empleado asociado*) esperan validación: por eso *Validación de clientes* cuenta 5 en «Por atender» |
| Ventas | 19: cinco ventas a crédito `VTA-2026-000001..5` (una anulada), ocho ventas de mostrador y cinco más: las **ventas con descuento por segmento** `VTA-2026-000013` (*Empleado asociado* = descuento *Socio*: *Lucía Morales Ejemplo* en caja: 5 % = Q0.68 de descuento, total Q12.82), `…000014` (el mismo *Socio* a crédito: 5 % = Q0.50 de descuento, total Q9.50), `…000015` (*Empleado no asociado* = descuento *Empleado*: *Jorge Castillo Ejemplo*: 10 % = Q0.90 de descuento, Q8.10) y `…000016` (*Institucional*, *Fundación Educativa Maya*: 3 % = Q0.54 de descuento, Q17.46), `…000017` (*Consumidor Final*, sin descuento, Q23.00), y `VTA-2026-000018`, la **venta de la laptop Dell** a la fundación, Q5,000.00 a crédito (§16c), y desde el slice 15b `VTA-2026-000019`, la **venta mixta** del mostrador (Q42.00: Q25.00 en efectivo y Q17.00 con tarjeta, §12.1); los libros muestran el DTE de cada una (serie `SIM…`: el certificador simulado, §10) |
| Cotizaciones | `COT-2026-000001` *Abierta*, Q1,375.00, para el prospecto *Constructora Peñón, S.A.* (dos líneas, un descuento de Q50.00, válida 15 días): el acto en vivo del §10.5; `COT-2026-000002` *Convertida*, la del hotel, Q5,070.00, convertida en `VTA-2026-000005` a sus precios cotizados |
| Precios | Precios por sucursal: `AB-010` en 0101 (Q38.00), `AB-005` y `AB-003` en 0201 (de la semilla) y `AB-009` en 0101 fijado en **Q32.50** por `finanzas@` en la carga; **Historial de cambios** tiene 4 filas, más las líneas del lote de precios en 0201 (§16d.3, escrito desde el código). Descuentos por segmento fijados por la carga (los segmentos con descuento *Socio* = *Empleado asociado*, *Empleado* = *Empleado no asociado*, *Institucional*): 5 %, 10 % y 3 % (las tasas de la semilla son 5 %, 0 y 0: la carga sube las otras dos para poder mostrar todos los segmentos, §16b.5). La empresa de práctica tiene una venta de contado de `cajero4@` en 0101, con su sesión abierta (§16d.7) |
| Antigüedad de cuentas por cobrar | Q11,686.96, todo *Corriente*: Hotel del Lago Q5,070.00, Fundación Maya Q6,607.46 (sus Q1,590.00, los Q17.46 con descuento y los Q5,000.00 de la laptop) y Lucía Morales Q9.50 |
| Sesiones de caja | `CAJ-2026-000001` (Zona 12) *Cerrada*, depositó Q246.00 en BAC, ventas con tarjeta Q241.00, su faltante de Q20.00 confirmado por `supervisor@` y **a cargo del cajero** (el límite es Q0.00 desde el slice 15b: toda diferencia se revisa, y quien revisa indica quién asume un faltante); `CAJ-2026-000002` (Escuintla) **en espera de revisión** (un faltante de Q350.00; contiene la venta del asociado); `CAJ-2026-000003` (Zona 12, `supervisor@`) *Cerrada*, que recibió el reintegro de Q10.00 del cajero `RF-2026-000001` (§12.3); `CAJ-2026-000004` (Zona 12) *Cerrada*, con la **venta mixta** `VTA-2026-000019` (una parte en efectivo y otra con tarjeta, voucher `VOU-000514`, §12.1). Cada sucursal tiene tres cajas, `CAJA-01` a `CAJA-03`. Nadie tiene una sesión abierta |
| Banco | BI Monetaria principal y BAC Monetaria quetzales. **Noviembre de BAC está conciliado y cerrado** (saldo final Q8,500.00: la transferencia recibida y el cheque emitido). **Diciembre de BAC queda para que usted lo importe** (§14) |
| Inventario | 8 productos en 4 sucursales (tres cargas de apertura `INI-2026-000001..3` en 0201, 0301 y 0401), cada uno en una familia del catálogo de la semilla (5 clases, 164 nodos con las familias y subfamilias, una familia inactiva; los 2,567 artículos del listado propio del cliente están en el catálogo sin existencias ni costo, slice 12g), ninguno con foto; 2 marcados *Bajo*; `TRA-2026-000001` (24 × AB-001, 0101→0201) *Pendiente*; `TRA-2026-000002` (30 × AB-003, 0101→0301) *Completado*; dos ajustes de existencias en 0301 solicitados por `compras@` (§16.7): `AJI-2026-000001` *Producto dañado*, 3 × AB-003, *Aplicado* por `logistica@` (partida `AJ-2026-000002`, Q18.59), y `AJI-2026-000002` *Cambio con proveedor* (2 × AB-004 de salida, 2 × AB-003 de entrada, La Económica) *Pendiente* |
| Presupuesto (slice 18c; escrito desde el código, no ensayado) | **Presupuesto 2026**: *Versión 1* *Aprobada* (la original, por `contador@`, aprobada por `finanzas@`: siete cuentas de la historia, cada monto anual en doce partes iguales) y *Versión 2* **En aprobación**, una modificación que sube en Q10,000.00 los *Servicios de Mensajeria* (`411020105`) de diciembre, en espera de `finanzas@` o `admin@` (§17b). Las siete cuentas están marcadas como *Cuenta presupuestable* |
| Cierre de diciembre | Retenido por cuatro verificaciones (slice 13a): la **depreciación sin ejecutar** (3 activos), las **conciliaciones bancarias** de diciembre (2 cuentas), el cierre de caja en revisión (`CAJ-2026-000002`) y las facturas de proveedor en espera (`CMP-2026-000014`, con la diferencia rechazada de `CMP-2026-000015`) (§5.4, §18). Noviembre está retenido por su depreciación y una conciliación |

**Dos archivos para las importaciones en vivo** los escribe el script en `docs/demo/out/` (ignorados por git; hechos a partir de lo registrado, por lo que coinciden con los libros):
- `estado-de-cuenta-bac-<mes>.csv`: las líneas de BAC de hoy (§14).
- `dte-recibidos-sat.csv`: seis DTE recibidos, con la fecha de hoy, autorizaciones nuevas (§15).

Si los pierde, vuelva a ejecutar el script sobre una base de datos nueva (§1.4).

**Trabajo en espera por persona (la tarjeta «Por atender» en Inicio):**

| Persona | Líneas |
|---|---|
| `admin@` | Validación de proveedor 1, aprobación de proveedor 1, validación de cliente 5, aprobación de cliente 1, revisión de orden de compra 1, autorización de orden de compra 1, revisiones de órdenes 1, facturas de proveedor por autorizar 1, aprobación de pago 1, presupuestos por aprobar 1 (slice 18c), autorización de traslado 1, revisión de cierre de caja 1, existencias bajas 2 |
| `revisor@` | Proveedor 1, revisión de orden de compra 1, revisiones de órdenes 1 (la revisión 1 de `OC-2026-000008`) |
| `logistica@` | Aprobación de proveedor 1, facturas de proveedor por autorizar 1 (`CMP-2026-000014`), traslado 1, existencias bajas 2 (la línea de la orden está oculta: la OC 3 necesita al administrador; también lo está la línea de la revisión: la revisión de la OC 8 es de nivel 1, el paso del revisor) |
| `finanzas@` | Aprobación de pago 1, presupuestos por aprobar 1 (*Presupuestos por aprobar*, slice 18c: la modificación de 2026) |
| `tesoreria@`, `contador@` | Revisión de cierre de caja 1 |
| `revisorventas@` / `comercial@` | Validación de cliente 5 / aprobación de cliente 1 |
| `compras@` | Existencias bajas 2 |
| `auditor@`, `ventas@`, `cajero@` | Nada («Nada por atender.») |

Desde el 2026-12-07 «Por atender» también tiene **«Facturas de proveedor por autorizar»** (abre **Compras → Facturas de proveedor** con el filtro *Por autorizar*) y **«Revisiones de órdenes por aprobar»** (abre **Compras → Operaciones de compra** en la bandeja **Revisiones por aprobar**; luego la página de la orden, sección **Revisiones**). Una diferencia rechazada (`CMP-2026-000015`) no aparece en ninguna: espera la revisión, no a un autorizador. El **Centro de control** enumera ambas facturas en «Documentos en espera» (§18).

### 1.4 Repetir la demostración

**Qué carga describe este manual: una carga nueva, hecha el 2026-12-10 o después.** Una base de datos cargada antes no puede llevarse al estado del §1.3 volviendo a ejecutar las semillas: los asociados vienen de la semilla de clientes, que omite los clientes que ya existen, y `OC-2026-000007` y `…000008`, `CMP-2026-000014` y `…000015`, las cotizaciones, el ajuste y la partida anulada, el precio por sucursal de AB-009, la venta del asociado y los activos fijos de la partida de apertura provienen únicamente de una ejecución del script de hoy sobre una base de datos vacía. Recargue como se indica abajo.

Las partidas, facturas y órdenes nunca se eliminan, así que un segundo ensayo necesita una base de datos limpia. Desde la raíz del repositorio, **con el sí del propietario** (borra todos los datos locales):

```sh
docker compose down -v
docker compose --profile seed up -d && docker compose wait seed
# restart the API (it signs everyone out), then:
BBA_DEMO_PASSWORD='lente-ribera-hebra-enlace-58' python3 -I scripts/demo-data.py
```

Desde el slice 18b el script contabiliza los gastos de administración en la línea de negocio `08` «Corporativo», que añade `db/seeds/060_demo_dimensions.sql`; una base de datos cargada con semillas anteriores necesita ejecutar de nuevo la semilla (es idempotente) antes del script. El script maneja la API real como los usuarios de la demostración, por lo que las aprobaciones, la numeración y las contabilizaciones son las propias del sistema. Al final imprime un resumen: copie de él las cifras nuevas si los números del manual difieren. Agrega una segunda historia si se ejecuta dos veces; no lo haga. También reescribe los dos archivos de `docs/demo/out/` (autorizaciones nuevas cada vez).

**Límites que conviene decir con honestidad si preguntan**
- Las ventas no pueden fecharse más de cinco días atrás, así que toda cuenta por cobrar es *Corriente*; los rangos más antiguos se ven solo en las cuentas por pagar.
- El certificador es un simulador: toda venta se certifica de inmediato. No se puede mostrar un rechazo ni una certificación pendiente.
- Los meses anteriores a los últimos días son partidas resumen, así que el libro de ventas empieza solo hace unos días.
- El *Centro de control* puede decir «Aún no se ha ejecutado» para la verificación semanal de saldos: se ejecuta los domingos a las 03:47 (hora de Guatemala) cuando la API está en marcha.

---

## 2. El recorrido

Una empresa, un año, un flujo: *entra el dinero, el contador lo registra, compras compra, ventas vende, finanzas controla, el banco se concilia y cada paso deja rastro.*

El **camino corto** (≈ 45 min) está marcado con ★; el **recorrido completo** dura unos 90 minutos.

| # | Min | Acto | Quién | § |
|---|---|---|---|---|
| 1 ★ | 3 | Ingresar, el entorno de trabajo, Inicio | `externo@`, luego `admin@` | §3 |
| 2 | 3 | Plan de cuentas, dimensiones, numeración | `admin@` | §4 |
| 3 | 6 | Contabilizar una partida; resguardos; ajuste con un socio; anulación (también a una fecha posterior); cerrar un mes | `contador@`, `finanzas@` | §5 |
| 4 ★ | 4 | Proveedores y su aprobación | `compras@`, `revisor@`, `logistica@` | §6 |
| 5 ★ | 5 | Órdenes de compra por monto (R3), la revisión de una orden | `revisor@`, `logistica@`, `admin@`, `contador@` | §7 |
| 6 ★ | 6 | Factura de proveedor, una factura que difiere de su orden, cuentas por pagar, pago | `contador@`, `logistica@`, `tesoreria@`, `finanzas@` | §8 |
| 7 | 4 | Clientes y su aprobación | `ventas@`, `revisorventas@`, `comercial@` | §9 |
| 8 ★ | 5 | Ventas con FEL, la anulación, el libro de ventas, cotizaciones | `ventas@`, `finanzas@` | §10 |
| 9 | 3 | Recibos y la antigüedad de cuentas por cobrar | `tesoreria@`, `finanzas@` | §11 |
| 10 ★ | 5 | Mostrador, sesión de caja, revisión de un cierre | `cajero@`, `tesoreria@` | §12 |
| 11 | 3 | Cuentas bancarias y movimientos | `tesoreria@`, `finanzas@` | §13 |
| 12 ★ | 7 | Conciliación bancaria y liquidación de tarjetas | `tesoreria@`, `finanzas@` | §14 |
| 13 | 4 | DTE recibidos de la SAT | `contador@`, `logistica@` | §15 |
| 14 | 3 | Existencias, marcas de bajo y un traslado | `compras@`, `logistica@` | §16 |
| 15 ★ | 6 | Precios por sucursal, el descuento por segmento, la cofirma del supervisor | `finanzas@`, `ventas@`, `cajero@`, `supervisor@` | §16b |
| 16 | 5 | Activos fijos: clases, registro, carga de apertura, libro de activos | `contador@`, `logistica@` | §16c |
| 17 | 4 | Libros, estados financieros, libros de compras y de ventas, resultado por dimensión | `contador@` | §17 |
| 18 ★ | 4 | Tableros: Inicio, Junta directiva, Centro de control | `admin@` | §18 |
| 19 | 3 | Usuarios, perfiles, bitácora de auditoría | `admin@`, `auditor@` | §19 |
| 20 | 4 | Perfil de la empresa, la exportación de la bitácora de auditoría, los planes de aprobación | `admin@`, `auditor@` | §19b |

**Los actos son independientes entre sí;** dentro de una sección siga el orden de los pasos. Las únicas cadenas entre secciones: un proveedor debe estar *Activo* (§6) antes de que una orden lo use (§7), una orden debe estar *Aprobada* antes de facturarse (§8, §15), y `CMP-2026-000015` se vuelve a comparar (§8.1b) solo después de que `revisor@` apruebe la revisión de `OC-2026-000008` (§7.3). Cada cifra que usted cite cambia conforme realiza los actos (el §18 indica cuáles).

**Los controles «el autor no puede aprobar ni anular»:** una persona que tiene ambos permisos y realizó el primer paso ve el botón siguiente deshabilitado con una nota («Usted … : otra persona debe …»); una persona que no tiene el permiso no ve ningún botón. `admin@` tiene todos los permisos, por lo que es el que conviene usar cuando se quiere mostrar el botón deshabilitado. El servidor rechaza en ambos casos.

---

## 3. Ingreso, Inicio y el entorno de trabajo

**Decir:** "BBA CORE es un ERP multiempresa. Las personas ingresan con su correo; el sistema sabe a qué empresa pertenecen, y lo que pueden hacer depende de su perfil, decidido en el servidor, no solo oculto en la pantalla. La primera página, Inicio, es distinta para cada persona: muestra lo que está esperando a *esa* persona."

**Hacer**
1. Abra `http://localhost:4200`. Página **"Ingresar"**: digite **Correo electrónico** `externo@example.test` y **Contraseña** (véase el §1.2) → **Ingresar**.
2. Aparece el paso **"Elija la empresa"**: esta persona tiene usuarios en dos empresas. Haga clic en **Empresa Demo, S.A.**
3. **Inicio** saluda a la persona ("Le damos la bienvenida, …"). Como auditor ve "Por atender → Nada por atender.", **"Resultado del año"** (etiqueta **Preliminar**; Ventas netas, Costo de ventas, Gastos de operación, Resultado, Margen bruto y Margen neto, los dos márgenes con una etiqueta de nivel), el gráfico **"Ventas y resultado por mes"** (una columna por mes de 2026 y una línea para el resultado; **Ver tabla** muestra los números), **"Liquidez"**, **"Saldos"**, **"Ver también"** y por último **"Su sesión"** con empresa, usuario, correo y perfil. Abra el menú lateral: solo hay entradas de lectura. No hay un botón **Nueva partida** en ninguna parte.
4. Pie del menú lateral → **Salir** → **Salir**. Ingrese como `admin@example.test`. Ahora "Por atender" enumera el trabajo de todas las áreas (§1.3); cada línea es un enlace.

**Resultado esperado:** el menú lateral tiene un cuadro de búsqueda (*Buscar módulo o reporte...*) y dieciséis grupos, los de V270 (ADR-0028; un decimoséptimo, *Atención al asociado*, aparece solo para quien tiene sus permisos), en este orden: *Dashboards* (contiene **Por atender** e **Inicio ejecutivo**), *Finanzas y Contabilidad, Presupuestos, Cuentas por pagar, Compras, Ventas y Facturación, Cuentas por cobrar, Tesorería y Bancos, Inventarios de mercadería, Fijación de precios, Activos Fijos, Nóminas, Integraciones, Reportería, Auditoría y Control, Configuración*. El menú muestra solo los grupos; un clic en un grupo abre sus entradas en un panel junto al menú, sobre la página, y otro clic, **Escape**, la flecha izquierda, **‹ Menú principal** o un clic fuera lo cierran; elegir una entrada también. El grupo que contiene la página actual lleva una marca (un punto). En *Presupuestos* las entradas van bajo dos encabezados, *Preparación* y *Después de la aprobación*. El menú puede mostrar en gris, con *Próximamente*, la entrada de una pantalla aún no construida, y esa no se abre; las de V270 ya tienen su pantalla (`COMING_SOON` en `rail.ts` de la web conserva los identificadores para los que se hizo, cada uno declarado por su área), pero en *Nóminas* quedan en gris *Cambios de sueldo y prestaciones*, *Liquidaciones y finiquitos* y, dentro del segundo panel, *Altas*, *Bajas*, *Suspensiones del IGSS* y *Control de personal*, hasta que se construyan. *Nóminas* sigue el menú de V338 (ADR-0028, enmienda 1), con diez entradas en este orden: *Proceso de grabación de nóminas*, *Expedientes y sueldos*, *Cambios de sueldo y prestaciones*, *Autorizaciones*, *Reportes e impresión*, *Partidas contables*, *Libro de salarios*, *Liquidaciones y finiquitos*, *Lotes de pago* y *Rubros y tablas*; la primera abre un segundo panel (*Procesos de nómina*) junto al primero, que **Escape**, la flecha izquierda o **‹ Menú de nóminas** cierran sin cerrar el primero, y donde está *Grabación de nóminas*, las planillas. El menú puede tener un grupo más, *Atención al asociado*, solo para quien tiene sus permisos. Un grupo en el que la persona no puede abrir nada queda oculto. No hay barra superior: el conmutador de modo claro/oscuro y **Cambiar contraseña** están en **Configuración → Mi cuenta**. El pie azul marino tiene el nombre del usuario, el perfil y **Cerrar sesión**.

**Mostrar una vez:** ingrese como `sinperfil@example.test`: "Todavía no tiene accesos asignados en esta empresa" y un menú vacío. Digitar una URL como `/contabilidad/partidas` con ese usuario da **"Sin acceso"**.

**Contraseña incorrecta:** el mensaje es el mismo para un correo desconocido, una contraseña incorrecta y un usuario inactivo ("El correo o la contraseña no son correctos."): el sistema nunca dice cuál de las tres falló.

**El selector de fecha "Fecha"** en Inicio muestra las cifras a un día anterior (no antes del 1 de enero de 2026). Algunos mosaicos entonces dicen "Algunas cifras solo se muestran a la fecha de hoy."

---

## 4. Plan de cuentas, dimensiones, numeración (Organización y Contabilidad)

**Decir:** "El plan de cuentas es la nomenclatura oficial V41. Cada línea contabilizada puede llevar además dimensiones: sucursal, centro de costo, línea de negocio, proyecto. Algunas cuentas las exigen."

**Hacer** (como `admin@`)
- **Menú lateral → Finanzas y Contabilidad → Plan de cuentas.** Cajones por familia (Activo … Gastos), búsqueda "Buscar por código o nombre" (pruebe `caja`). Haga clic en una cuenta como `411010101` *Ventas de Abarrotes*: exige **centro de costo** y **línea de negocio** (por omisión 02 Ventas y 05 Abarrotes).
- Botón **Cuentas del sistema** → los roles a los que contabilizan otros módulos (Caja, Banco, IVA crédito fiscal, Inventario, Proveedores, Clientes, Ventas, Costo de ventas, Clientes tarjetas de crédito, Comisiones por tarjetas, Diferencias de caja, …). Así es como una venta, un movimiento bancario o una factura conocen sus cuentas. "ISR retenido por pagar" es `211020204` *Retenciones por pagar* desde el slice 14a (provisional hasta que responda el contador).
- **Menú lateral → Finanzas y Contabilidad → Dimensiones y centros de costo.** Pestañas *Regiones y sucursales*, *Centros de costo*, *Líneas de negocio*, *Proyectos*. Cree una en vivo: pestaña **Proyectos** → **Nuevo proyecto** → Código `001`, Descripción `Remodelación sucursal Zona 12` → guardar. (Los proyectos comienzan vacíos.)
- **Menú lateral → Configuración → Series de numeración.** Solo lectura: el último número emitido por tipo en este año (`DI`, `AJ`, `AP`, `RV`, `IN`, `EG`, `TB`, `CO`, `CMP`, `PAG`, `OC`, `PRV`, `CLI`, `VTA`, `VE`, `REC`, `CAJ`, `TRA`, …), sin saltos.

**Resultado esperado:** un aviso como "Región … creada"; un código nunca cambia una vez creado; un valor que ya se usó puede inactivarse pero no eliminarse.

---

## 5. Contabilidad: partidas de diario y períodos

**Decir:** "Una partida contabilizada nunca se edita ni se elimina. Un error se corrige anulándola, lo que crea una partida de reversión; ambas quedan visibles. Un mes cerrado rechaza partidas nuevas. El historial del año también está aquí: una partida resumen por mes, como las cargaría una migración de los libros anteriores."

### 5.1 Contabilizar una partida (contador)

**Hacer** (ingrese como `contador@`): **Menú lateral → Finanzas y Contabilidad → Partida de diario**.

| Campo | Digitar |
|---|---|
| Fecha | hoy (DD/MM/AAAA; hoy es el valor por omisión) |
| Concepto | `Venta de contado de abarrotes` |
| Referencia | `FAC-0001` |
| Línea 1: Cuenta / Debe | `111010101` Caja Tienda / `1250.00` |
| Línea 2: Cuenta / Haber | `411010101` Ventas de Abarrotes / `1250.00` |

El dinero se digita en quetzales. Al elegir la cuenta de ventas se llenan automáticamente **Centro de costo** `02` y **Línea de negocio** `05` (la cuenta los exige). El pie muestra los totales y "La partida cuadra." → **Contabilizar**.

**Resultado esperado:** un aviso "Se contabilizó la partida DI-2026-0000NN." y un letrero con **Ver la partida**. El sistema asigna el número (el siguiente libre).

### 5.2 Mostrar los resguardos (misma pantalla)
- Descuádrela (Haber `1200.00`): la línea de estado dice "Diferencia de …" y **Contabilizar** queda deshabilitado.
- Fecha `15/12/2027` → después de contabilizar: "No se ha abierto el ejercicio de esa fecha." (2027 no está abierto.)
- Una línea en `211010101` Proveedores Locales (marcada *Proveedor* en la ficha de su cuenta, slice 12e): **Contabilizar** espera el **Socio de la partida** ("Una cuenta de la partida exige un socio: elíjalo."); elija `Distribuidora La Económica, S.A.`. El socio se copia a cada línea («Opcional, salvo que una cuenta de la partida exija un socio. Se copia a cada línea.»).

**La clase de la partida (slice 12e).** La lista **Clase** («Diario, ajuste o apertura.») ofrece *Diario* (`DI`, el valor por omisión), *Ajuste* (`AJ`) y *Apertura* (`AP`); cada clase se numera en su propia serie, y una reversión siempre toma `RV`. **Muestre la cargada:** en **Partidas** abra `AJ-2026-000001` (con fecha del 27 del mes pasado): clase *Ajuste*, *Flete de noviembre pendiente de factura de La Económica*, Q350.00 a `612010121` *Servicios basicos* contra `211010102` *Proveedores de servicios*, con **Socio** *Distribuidora La Económica, S.A.* (esa cuenta exige un proveedor como socio).

Una partida manual que nombra a un proveedor no aparece en el **Estado de cuenta** de ese proveedor (§8.3), que enumera solamente facturas, pagos y sus anulaciones.

**Decir:** "Un ajuste es una partida manual como cualquier otra, pero se numera aparte, de modo que los ajustes del contador son fáciles de encontrar; y una cuenta que es saldo de un proveedor o de un cliente no aceptará una partida que no diga de quién."

### 5.3 Anularla (gerente financiero)
Ingrese como `finanzas@`. **Menú lateral → Finanzas y Contabilidad → Partidas** → haga clic en la partida que acaba de contabilizar → **Anular partida** → Motivo `Error en el importe de la venta` → **Anular partida**.

El cuadro de diálogo también pide **Fecha de la reversión** («Por omisión, la fecha de la partida. Puede ser posterior, en un período abierto.»).

**Resultado esperado:** la original queda **Anulada**, aparece una reversión `RV-2026-…` ("Reversión") con enlaces **Ver la reversión** / **Ver la partida original**. El contador no tiene botón de anular: una persona contabiliza, otra corrige ("Usted registró esta partida: debe anularla otra persona." incluso para el administrador).

**Una anulación con fecha posterior (slice 12e, ADR-0021). Muestre la cargada:** `DI-2026-000045`, *Pago de energía eléctrica (registrado dos veces)*, Q480.00 saliendo de Banco Industrial, con fecha del 26 del mes pasado, está **Anulada**; `finanzas@` la anuló en la carga con **Fecha de la reversión** hoy, de modo que su reversión `RV-2026-…` queda en diciembre, no en noviembre. Diga: "Cuando los libros del mes pasado ya fueron leídos, la corrección va en el mes en curso y el mes pasado se deja tal como se reportó." La fecha de la reversión debe estar en un mes abierto, no antes de la partida. Una partida manual conciliada en una conciliación bancaria cerrada puede anularse así cuando su reversión cae después de ese mes (el mes cerrado queda como se concilió); con la reversión dentro de ese mes se rechaza la anulación, como cualquier anulación de una partida conciliada (BR-TRE-013).

**En la conciliación bancaria** un par así (una partida en una cuenta bancaria y su propia reversión con fecha posterior) aparece como dos partidas de libros, cada una en su fecha; se concilian juntas sin línea del banco (como cadena de documentos, libre para `tesoreria@`, BR-TRE-011). `DI-2026-000045` está en Banco Industrial, cuyos estados de cuenta la demostración no carga, de modo que esto se dice, no se muestra (el §14 trabaja con BAC).

Abra también las partidas mensuales (Partidas, filtre por fecha, digamos el 28 de un mes): `Resumen de ventas de …`, `Costo de ventas de …` llevan una sucursal, un centro de costo y una línea de negocio en cada línea; de ahí provienen los gráficos por región del §18.

### 5.4 Cerrar y reabrir un mes (gerente financiero)
Desde el slice 13a (2026-12-08, ADR-0023) una persona cierra un mes solo cuando se cumplen las verificaciones de todos los módulos sobre él, un mes cerrado se reabre mediante una solicitud que aprueba otra persona, y un mes al que el calendario todavía no ha llegado está *Por abrir* hasta que comience.

1. **Menú lateral → Finanzas y Contabilidad → Períodos contables** (2026). De **Enero** a **Octubre** están *Cerrado*: desde el slice 13b los datos de la demostración cierran los meses anteriores al mes pasado como lo hace una empresa, por el gerente financiero con todas las verificaciones correctas (antes, la depreciación de cada mes generada por el contador y el estado de cuenta del mes de BI conciliado y cerrado por tesorería). En **Noviembre** → **Verificaciones**: cada verificación con *Correcto* o *Pendiente* y, para una que falle y que usted pueda leer, **Ver la lista**. Noviembre está retenido al menos por **"Activos fijos sin la depreciación del mes"** (§16c; **Ver la lista** abre **Depreciación**) y por la conciliación de noviembre de BI, que nadie ha digitado. **Cerrar** abre la misma lista; al confirmar se rechaza con "No se puede cerrar el período: …", y el mes sigue *Abierto*. Diga: "el mes se cierra cuando su trabajo está hecho, y la pantalla dice qué trabajo y dónde."
2. Para mostrar un cierre y una reapertura de principio a fin, use un año pasado sin documentos (como hacen las especificaciones e2e): las flechas de año hasta **2020** → **Abrir ejercicio 2020** (una sola vez; un año queda abierto). En **Diciembre** → **Cerrar**: cada verificación *Correcto* → confirmar. La fila muestra *Cerrado*.
3. Como `contador@`, **Nueva partida** con Fecha `15/12/2020`, cualquier partida cuadrada → "El período contable está cerrado."
4. Como `finanzas@`, **Solicitar reapertura** en Diciembre 2020 con Motivo `Ajuste autorizado por gerencia`. El mes sigue *Cerrado* con "Reapertura solicitada"; `finanzas@` no ve **Aprobar reapertura** en su propia solicitud.
5. Como `admin@` (otro titular de `period.reopen`), **Aprobar reapertura** → *Abierto*, "Reabierto hasta el …": abierto hasta el final del séptimo día contando hoy. **Rechazar la reapertura**, con un motivo, lo deja *Cerrado*.

**Resultado esperado:** el cierre, la solicitud y la decisión están en la bitácora de auditoría (§19). Un año que no está abierto (las flechas de año hasta 2027) ofrece **Abrir ejercicio 2027**, cuyos doce meses están *Por abrir*; cada uno se abre por sí solo en su primer día. **Diciembre de 2026 está retenido además** por un cierre de caja en espera de revisión (`CAJ-2026-000002`, §12.2) y dos facturas de proveedor que esperan por su orden (`CMP-2026-000014` *Por autorizar* y `CMP-2026-000015` *Diferencia rechazada*, §8.1b); el **Centro de control** lo dice (§18). No intente cerrar noviembre ni diciembre de 2026. Desde el slice 13b la pasada nocturna de los períodos cierra por la fuerza un mes de dos atrás que siga abierto, y avisa antes por correo a quienes cierran; está apagada en un entorno local y encendida en la demostración en AWS, donde de enero a octubre ya los cerró una persona, así que no tiene nada que cerrar hasta que enero de 2027 llegue a noviembre.

---

## 6. Proveedores y su aprobación

**Decir:** "Un proveedor no puede usarse en una compra hasta que otras dos personas lo hayan revisado: una lo valida, otra lo aprueba. La persona que lo solicitó no puede hacer ninguna de las dos cosas. Esto es separación de funciones y lo hace cumplir el servidor."

**Dónde:** **Menú lateral → Cuentas por pagar → Maestro de proveedores** y **→ Solicitudes y autorizaciones**.

### 6.1 Solicitar un proveedor (comprador)
Como `compras@`: **Proveedores → Nuevo proveedor**. El cuadro de diálogo tiene cuatro secciones.

| Sección | Campo | Digitar |
|---|---|---|
| General | Origen | *PL · Proveedor local* (por omisión; queda fijo una vez guardado. *PE · Proveedor del exterior* pide un país y un identificador tributario extranjero en lugar del NIT y rellena dólares, ISR *No residente* e IVA *No aplica*; sus facturas esperan al módulo de importaciones) |
| General | Razón social* | `Comercial Los Pinos, S.A.` |
| General | Nombre comercial | `Los Pinos` |
| General | NIT* | `7654321K` (dígitos y K; se guarda sin guiones; único por empresa) |
| General | Productos o servicios que suministra | `Abarrotes` |
| Fiscal | Régimen de ISR / IVA | *Sobre utilidades*, *General 12 %* (ambos comienzan *Por verificar* y deben elegirse; desde el slice T-SUP no hay valor por omisión) |
| Fiscal | Verificaciones | active las cuatro: *Perfil fiscal (RTU) verificado*, *Documentación legal revisada*, *Due diligence completada*, *Conflicto de interés revisado* |
| Contabilidad | Tipo de compra habitual | *Inventario* (por omisión; entonces no se necesita cuenta de débito) |
| Crédito y pagos | Límite de crédito | `25000.00` (quetzales; `0` significa sin límite) |
| Crédito y pagos | Días de crédito | `30` (el valor por omisión es 0) |
| Crédito y pagos | Método de pago | **Cheque** (una transferencia necesitaría además datos bancarios verificados) |

→ **Enviar a revisión**. Aviso "Se envió el proveedor a revisión." El proveedor recibe el código `PRV-2026-00000N` y el estado **Pendiente de revisión**.

La página del proveedor tiene tres pestañas (slice T-SUP): **Datos** (lo anterior), **Documentos** («Expediente documental»: **Agregar documento** con un nombre y un PDF o una imagen de hasta 10 MB; **Abrir** descarga un PDF; **Retirar**, con un motivo, solo para quien también puede bloquear proveedores, como `admin@`) y, para un proveedor local y quien lee los DTE recibidos (`contador@`, `tesoreria@`, `auditor@`, `admin@`), **DTE SAT recibidos**: los DTE que la SAT recibió de su NIT en cada lote importado durante el último año, con su estado y la factura en que se registró cada uno.

### 6.2 Validar y aprobar
- Como `revisor@`: **Solicitudes y autorizaciones → Por revisar** → abra el proveedor → **Validar** → confirmar. Estado **Pendiente de aprobación**.
- Como `logistica@`: **Por aprobar** → abrir → **Aprobar** → confirmar. Estado **Activo**: "Ya puede usarse en compras."

**Atajo con datos de la semilla:** `PRV-2026-000003` (*Servicios de Limpieza Brillante*) espera a `revisor@`, y `PRV-2026-000004` (*Transportes Rápidos del Sur*) a `logistica@`.

**Mostrar el control:** solicite un proveedor como `admin@` (como en el 6.1), luego ábralo como `admin@`: **Validar** está deshabilitado con "Usted envió esta solicitud: otra persona debe revisarla." (`compras@`, que no tiene permiso de revisión, no tiene **Validar** en absoluto.)

**Puntos de atención**
- `revisor@` no debe editar el proveedor antes de validarlo: quien lo editó durante la ronda no puede validarlo.
- Una verificación faltante muestra un letrero "Falta para validar".
- *Rechazar* pide un motivo; el comprador entonces ve **Corregir y reenviar**.
- Bloquear (como `logistica@`: **Inactivar o bloquear**, requiere un motivo) se rechaza si el proveedor tiene cuentas por pagar ("…saldo de Q … en cuentas por pagar"). El `PRV-2026-000005` de la semilla ya está *Bloqueado*.
- La página del proveedor termina con **Historial de aprobación** y, para los usuarios de finanzas, el saldo por pagar y el uso del crédito.

---

## 7. Órdenes de compra por monto

**Decir:** "Quién aprueba una orden depende de su monto. Hasta Q5,000 la aprueba por sí solo el revisor de compras. Hasta Q25,000 la aprueba el gerente de logística, también en un solo paso. Por encima de Q25,000 se necesitan dos personas: el revisor la revisa y luego el administrador la autoriza. Nunca la persona que la envió. Los pasos los fija la base de datos a partir del total, de modo que nadie puede acortarlos."

| Nivel | Total (IVA incluido) | Lo que dice el formulario | Cadena |
|---|---|---|---|
| 1 | hasta Q5,000.00 | "Nivel 1: la revisión de compras la aprueba." | el comprador envía → `revisor@` **Revisar** = **Aprobada** (un paso; `logistica@` también puede aprobarla) |
| 2 | de Q5,000.01 a Q25,000.00 | "Nivel 2: la autorización del gerente de logística la aprueba." | el comprador envía → `logistica@` **Autorizar** = **Aprobada** (un paso, sin revisión) |
| 3 | más de Q25,000.00 | "Nivel 3: revisión de compras y autorización de Dirección." | el comprador envía → `revisor@` **Revisar** → `admin@` **Autorizar** = **Aprobada** |

Esto es R3 (BR-PUR-001, slice 12c, 2026-12-07). Antes de ella, el nivel 2 requería una revisión y una autorización.

**Dónde:** **Menú lateral → Compras → Operaciones de compra**.

### 7.1 Preparar y enviar (comprador)
Como `compras@`: **Nueva orden**.

| Campo | Digitar |
|---|---|
| Proveedor* | `Distribuidora La Económica, S.A.` (solo se listan proveedores *Activo*) |
| Fecha de la orden* | hoy (por omisión); la fecha requerida no debe ser anterior |
| Fecha requerida* | una fecha dos semanas después de hoy |
| Sucursal* | `0101 ASTRA Zona 12` |
| Referencia de cotización | `COT-2026-0142` (obligatoria para enviar una orden de más de Q5,000.00) |
| Observaciones | `Reposición de agua` |
| Línea: Tipo | *Inventario* → **Artículo** `AB-001 Agua pura 600 ml` |
| Línea: Cantidad | `1000` |
| Línea: Precio por presentación (IVA incluido) | `2.40` (AB-001 se compra por unidad; un artículo que se compra por caja o por docena se cotiza por caja o por docena, §16.3) |

El pie muestra **Total (IVA incluido)** `Q2,400.00` y "Nivel 1: la revisión de compras la aprueba." **Guardar borrador** la guarda como **Borrador** con el número `OC-2026-00000N`; **Enviar a revisión** (confirmar) la pasa a **Pendiente de revisión**. Después de enviada no puede modificarse.

### 7.2 Revisar y autorizar
Las bandejas de la lista **Por revisar** y **Por autorizar** muestran las órdenes que esperan el paso de cada persona (el paso esperado, no el estado: una orden de nivel 2 espera en **Por autorizar** mientras su estado todavía dice *Pendiente de revisión*). Una tercera bandeja, **Revisiones por aprobar**, contiene las órdenes con una revisión en espera (§7.3).
- `revisor@`: bandeja **Por revisar** → abra la orden → **Revisar** → confirmar. Nivel 1: **Aprobada** (la confirmación dice "Con su revisión la orden queda aprobada."). Nivel 3: **Pendiente de autorización** ("…pasará a autorización."). Una orden de nivel 2 no está en esta bandeja y no muestra **Revisar**.
- `logistica@`: bandeja **Por autorizar** → abra una orden de nivel 2 (*Pendiente de revisión*, "Espera la autorización del gerente de logística") → **Autorizar** → confirmar → **Aprobada**. No hubo revisión, y no se necesita.
- Nivel 3 (`OC-2026-000003`, Q28,800.00, ya revisada): como `logistica@` **Autorizar** está deshabilitado con "Requiere autorización de Dirección." Ingrese como `admin@` → **Autorizar** → **Aprobada**.

**Órdenes de la semilla para usar en vivo**
- `OC-2026-000004` (Q900.00, *Pendiente de revisión*): `revisor@` → **Revisar** → *Aprobada*.
- `OC-2026-000005` (*Borrador*): `compras@` la abre → **Editar** → **Guardar y enviar a revisión**.
- `OC-2026-000003`: `admin@` → **Autorizar**.
- `OC-2026-000002` (*Aprobada*): fácturela en el §8. `OC-2026-000006` (*Aprobada*) es para el §15. `OC-2026-000007` es para el §8.1b y `OC-2026-000008` para el §7.3.
- Para mostrar el nivel 2 en vivo, prepare una orden de, digamos, `2000` × `AB-001` a `4.00` (Q8,000.00, se requiere una **Referencia de cotización**) y envíela: va directo a **Por autorizar** de `logistica@`.

**Rechazar:** **Rechazar** pide un motivo y da por terminada la orden (*Rechazada*); debe prepararse una orden nueva. Una orden *Aprobada* sin nada facturado puede cancelarse (**Cancelar orden**, con un motivo) por `revisor@`, `logistica@` o `admin@`; se rechaza mientras una factura de proveedor espera por la orden ("No se puede cancelar la orden: la factura … espera la autorización de sus diferencias. Autorícela o descártela primero.", p. ej. `OC-2026-000007`) o mientras hay una revisión suya pendiente (`OC-2026-000008`).

**Puntos de atención:** una orden no contabiliza nada en el mayor y no mueve existencias; solo autoriza la compra. Se rechaza a un proveedor que no esté *Activo*. **No facture `OC-2026-000003` en vivo:** sus Q28,800.00 exceden el límite de crédito de Q25,000.00 de los proveedores de la semilla (error `La factura excede el límite de crédito del proveedor`, con el límite, el saldo y el monto de la factura). Todas las órdenes de la historia son de La Económica: después del §8.1 (OC 2), del §8.1b (CMP 14 y 15) y del §15 (OC 6 y el DTE de Q896.00) su saldo es de unos Q22,100 del límite de Q25,000.00, así que una orden de nivel 2 del §7.2 hecha en vivo y facturada encima sería rechazada.

### 7.3 La revisión de una orden aprobada (slice 12c)
**Decir:** "Cuando el proveedor factura un precio que la orden no tenía y el gerente de logística rechaza la diferencia, la orden no se edita a espaldas de nadie: compras propone una revisión, y la revisión pasa por la misma aprobación que una orden de su nuevo total."

La carga deja una en espera: `OC-2026-000008` (100 × AB-004 a Q6.00, Q600.00). Su factura `CMP-2026-000015` facturó Q6.40; `logistica@` rechazó la diferencia, y `compras@` propuso la **revisión 1** a Q6.40 (Q640.00, nivel 1), *Pendiente de revisión*.
1. Como `revisor@`: **Operaciones de compra** → bandeja **Revisiones por aprobar** → abra `OC-2026-000008`. El letrero dice "La revisión 1 está pendiente: mientras tanto no se registra, autoriza ni compara ninguna factura de la orden." Sección **Revisiones** → **Revisión 1** (quién la propuso, la factura rechazada, el motivo; «Líneas de la revisión 1» con *Precio antes* Q6.00 y *Precio después* Q6.40) → **Revisar** → confirmar. Aviso "Se revisó la revisión 1: Aprobada." (un paso: nivel 1). La línea de la orden ahora dice Q6.40.
2. Como `contador@`: abra `CMP-2026-000015` (§8.1b) → **Comparar con la orden** → confirmar. Ahora coincide y se contabiliza ("Se contabilizó la factura CMP-2026-000015 con la partida CO-…").

**El control:** quien propuso una revisión nunca la revisa, autoriza ni rechaza (para un proponente que tiene esos permisos, como `admin@`, los botones están deshabilitados con "Usted propuso esta revisión."); `compras@` no tiene **Revisar** en absoluto. **Retirar** (solo el proponente) deja la orden como estaba. Una revisión de nivel 2 es el **Autorizar** de `logistica@`, de nivel 3 `revisor@` y luego `admin@`.

---

## 8. Facturas de proveedor, cuentas por pagar y pagos

**Decir:** "Cuando llega la factura del proveedor (FEL/DTE), el contador la registra, opcionalmente contra una orden aprobada. Se contabiliza de inmediato en los libros: las existencias entran al costo, el crédito de IVA se separa y se crea la deuda con el proveedor con su fecha de vencimiento. Pagarla requiere dos personas: tesorería prepara el pago, un gerente financiero lo aprueba, y solo entonces se contabiliza."

**Dónde:** **Menú lateral → Compras → Facturas de proveedor**, **Cuentas por pagar → Saldos y vencimientos** y **Cuentas por pagar → Pagos a proveedores**.

### 8.1 Registrar una factura contra una orden (contador)
Como `contador@`: **Facturas de proveedor → Registrar factura**, o el botón **Registrar factura** en la página de la orden aprobada.

| Campo | Digitar |
|---|---|
| Proveedor* | `Distribuidora La Económica, S.A.` |
| Facturar una OC | `OC-2026-000002` (las líneas se llenan con las cantidades pendientes; puede reducirlas) |
| Fecha de la factura* | hoy |
| Tipo de DTE* | *Factura* (las otras opciones son *Factura cambiaria* y *Factura pequeño contribuyente*, que nunca da crédito de IVA) |
| Serie del DTE* | `E5F6` |
| Número del DTE* | `7001` |
| Número de autorización | cualquier UUID nuevo, por ejemplo `7c9e6679-7425-40de-944b-e07fc1f90ae7` (opcional; la misma autorización no puede registrarse dos veces) |
| Sucursal* | `0101` |
| Crédito fiscal IVA | activado (el proveedor está en el régimen general de IVA) |

Pie: Base `Q10,714.29`, IVA `Q1,285.71`, Total `Q12,000.00`, y **Vista previa de la partida** (Debe Inventario e IVA crédito, Haber Proveedores). → **Contabilizar** → confirmar.

**Resultado esperado:** "Se contabilizó la factura CMP-2026-0000NN con la partida CO-2026-0000NN." La orden pasa a **Facturada**; las existencias de AB-003 en 0101 aumentan; el saldo del proveedor aumenta; la fecha de vencimiento es la fecha de la factura + 30 días.

### 8.1b Una factura que difiere de su orden (slice 12c)
**Decir:** "Cuando una factura no coincide con su orden, no se contabiliza y no se pierde: espera, y el gerente de logística decide sobre la diferencia. Nada llega a los libros ni a las cuentas por pagar hasta entonces."

La carga deja dos facturas así, ambas con fecha de hoy:
- `CMP-2026-000014` sobre `OC-2026-000007` (Q1,200.00, 200 × AB-004 a Q6.00), facturada a Q6.30 (Q1,260.00): filtro **Por autorizar**, «La factura no coincide con su orden de compra: no se contabiliza hasta que se autoricen sus diferencias.» Todavía no contabiliza nada, y la página de la orden muestra sus 200 unidades en **Retenido**.
- `CMP-2026-000015` sobre `OC-2026-000008`, facturada a Q6.40: filtro **Diferencia rechazada** (`logistica@` la rechazó en la carga); espera la revisión de la orden (§7.3).

**Hacer**
1. Como `logistica@`: **Compras → Facturas de proveedor** → filtro **Por autorizar** → `CMP-2026-000014`. **Diferencias con la orden** muestra la fila de precio (*Precio en la orden* Q6.00, *Precio facturado* Q6.30).
2. **Autorizar** → confirmar («La factura se contabiliza hoy con sus diferencias con la orden OC-2026-000007, y su inventario ingresa.») → aviso "Se autorizó y contabilizó la factura CMP-2026-000014 con la partida CO-…". Las cuentas por pagar de La Económica aumentan en Q1,260.00.
3. O, en su lugar, **Rechazar diferencia** con un **Motivo del rechazo** → *Diferencia rechazada* ("Se rechazó la diferencia. Compras debe revisar la orden."); luego `compras@` abre la orden → **Revisiones** → **Proponer revisión** (la factura rechazada, el precio de la línea 1 `6.30`, un **Motivo**) → "Se propuso la revisión 1; espera su aprobación.", y sigue como muestra el §7.3 para `OC-2026-000008`.
4. `CMP-2026-000015`: una vez que `revisor@` aprueba la revisión 1 (§7.3), `contador@` la abre → **Comparar con la orden** → coincide y se contabiliza. (Si todavía difiriera, volvería a esperar la autorización de sus diferencias.)

**Mostrar los controles:** quien registró la factura nunca autoriza ni rechaza su propia factura en espera (para `admin@` como quien registró: "Usted registró esta factura: debe autorizarla o rechazarla otra persona."; `contador@` no tiene **Autorizar** en absoluto). Mientras hay una revisión de la orden pendiente, nada de la factura se autoriza ni se compara ("Espere a que se apruebe, rechace o retire la revisión de la orden."). **Descartar** (con un **Motivo del descarte**) elimina una factura en espera: no se contabiliza nada, conserva su número como *Descartada* y su DTE puede registrarse de nuevo.

**Puntos de atención:** una factura en espera, o con su diferencia rechazada, retiene el cierre de su mes (§5.4); la antigüedad de cuentas por pagar y el estado de cuenta del proveedor la dejan fuera hasta que se contabilice (§8.3).

### 8.2 Mostrar los resguardos
- Registre de nuevo una factura existente (mismo proveedor, misma **Serie** y mismo **Número** que una de la lista, p. ej. `DM` y `1001`): "Esta factura ya fue registrada para el proveedor" con un enlace **Ver la factura registrada**.
- La persona que registró una factura no puede anularla. `contador@` registra pero no tiene permiso de anular, así que no tiene botón **Anular factura**. Registre una factura como `admin@` y ábrala como `admin@`: el botón está deshabilitado con "Usted registró esta factura: debe anularla otra persona." Como `finanzas@`: **Anular factura** (motivo) revierte la partida, saca las existencias y devuelve las cantidades de la orden; la factura sigue visible como **Anulada**.
- Una factura directa (sin orden) por un gasto: deje **Facturar una OC** vacío, línea Tipo *Gasto o servicio*, Descripción `Papelería y útiles`, **Cuenta** `612010109`, Cantidad `1`, Precio `1500.00`.

### 8.3 Cuentas por pagar
**Cuentas por pagar** (como `contador@`, `finanzas@`, `tesoreria@` o `auditor@`): total por pagar y el gráfico de **Antigüedad** (una columna por rango: *Corriente*, *1–30 días*, *31–60 días*, *61–90 días*, *91–120 días*, *Más de 120 días*; **Ver tabla** para los números), luego la tabla por proveedor. Como las tres facturas antiguas están sin pagar, los rangos más antiguos tienen barras. Haga clic en un proveedor para ver sus facturas. La acción de la fila es **Pagar**; **Estado de cuenta** (slice 15a, para quien lee tanto facturas como pagos, como `finanzas@`) abre el estado de cuenta del proveedor («Estado de cuenta del proveedor»): **Desde** y **Hasta** (del 1 de enero a hoy por omisión), saldo inicial, facturas, pagos y anulaciones con un saldo acumulado, las facturas abiertas con su DTE, **Imprimir** y **Descargar CSV**. En *Distribuidora La Económica* desde el 1 de enero suma los Q5,102.41 de la antigüedad.

**Cómo cuenta una factura (BR-PAY-007, decisión del usuario del 2026-12-07):** en la antigüedad y en el estado de cuenta una factura contabilizada cuenta desde su **fecha de factura** (la fecha de su partida), aun cuando se haya autorizado días después; una factura que espera sus diferencias (`CMP-2026-000014`) o que fue descartada nunca cuenta. Autorice `CMP-2026-000014` (§8.1b) y el estado de cuenta de La Económica la muestra como un cargo con fecha de hoy.

### 8.4 Pagar a un proveedor (dos personas)
1. Como `tesoreria@`: **Cuentas por pagar** → en *Distribuidora La Económica* **Pagar**, o **Pagos a proveedores → Registrar pago** y elija el proveedor. En la tabla «Facturas pendientes del proveedor» haga clic en **Pagar saldo** en `CMP-2026-000012` (Q1,200.00).
2. Campos: **Cuenta bancaria** `BI Monetaria principal`; **Método** *Transferencia* (La Económica tiene datos bancarios verificados; *Papelería El Estudiante* no, por lo que para ella solo se ofrece **Cheque**); **Referencia** `TRF-4411`; **Fecha del pago** hoy. Pie «Total del pago · facturas: 1» → **Enviar a aprobación**. Aviso "Se envió a aprobación el pago PAG-2026-0000NN."
3. Mostrar el control: como `admin@` prepare cualquier otro pago de la misma manera y ábralo: **Aprobar** está deshabilitado con "Usted preparó este pago." (`tesoreria@` no tiene **Aprobar** en absoluto.) (El servidor impide que quien lo preparó lo apruebe *y* lo rechace.) Déjelo esperando al gerente financiero, o deje que `finanzas@` lo rechace.
4. Como `finanzas@`: **Pagos a proveedores** (filtro *Por aprobar*) → abra `PAG-2026-000009` (o el pago nuevo) → **Aprobar** → confirmar "Al aprobarlo, el pago se contabiliza ahora y baja el saldo de sus facturas." Aviso "Se aprobó y contabilizó el pago … con la partida EG-…."

**Resultado esperado:** la factura muestra **Pagada** cuando su saldo llega a cero y su página tiene una sección «Pagos». Una factura pagada no puede anularse: "La factura tiene pagos aplicados: no se puede anular. Anule primero sus pagos." Como `finanzas@`, **Anular pago** (motivo) revierte un pago contabilizado; quien lo preparó no puede anularlo ("Usted preparó este pago: debe anularlo otra persona."), quien lo aprobó sí.

**Resguardos para mostrar:** pagar más de lo disponible ("Supera lo disponible: saldo Q …, en pagos pendientes Q …"); un número de cheque ya usado en la cuenta bancaria ("Ese número de cheque ya se usó en la cuenta bancaria (PAG-…)."); una transferencia a un proveedor cuyos datos bancarios no están verificados.

**No construido:** retención de IVA, notas de crédito, recepción de mercadería. La retención de ISR en el pago sí está construida (§8.5).

### 8.5 ISR retenido en el pago y su pago a la SAT (slice 14a)
El sexto proveedor de la demostración, *Rivera y Asociados, Contadores* (régimen de ISR *Opcional simplificado*, que se retiene cuando se le paga; perfil fiscal verificado), lleva la historia. El script registra, como contador, tres de sus facturas del mes anterior (Q11,200.00, Q5,600.00 y Q2,240.00, gasto *Honorarios de asesoría contable*) y la tesorera paga cada una completa, con la aprobación del gerente financiero: cada pago retiene el 5 % de la base de la factura sin IVA (Q500.00 y Q250.00), salvo el tercero, cuya base (Q2,000.00) está por debajo de Q2,500.00: no se retiene nada (BR-TAX-009), un punto que vale la pena mostrar. Las dos retenciones del mes anterior se pagan luego a la SAT en un solo pago (`PSA-2026-000001`, Q750.00, BancaSAT, aprobado por el gerente financiero), y el contador registra la constancia de la SAT en ambas. Otros dos pagos de hoy esperan en **Retenciones ISR**: Q150.00 y un segundo con su ISR **ajustado** de Q350.00 a Q300.00, motivo «Constancia de exención parcial entregada por el proveedor» (Q450.00 pendientes; ensayado con la carga del 2026-12-10).
1. Como `contador@`: **Compras → Retenciones ISR**. Mosaicos «Pendiente por enterar» (el mes de hoy, dos retenciones) y «Vencidas» (ninguna); la tarjeta de los meses pendientes con la fecha de vencimiento (el décimo día hábil del mes siguiente); la tabla con la factura, el pago, el monto, la fecha de vencimiento, la constancia y el estado de cada retención (*Pendiente por enterar*, *Pagada a SAT*). La ajustada lleva la etiqueta **Ajustado** y su motivo. **Registrar constancia** en una fila pide el número de la constancia y su fecha; si se borran ambos, se quita. El contador no tiene **Pagar a SAT** (requiere `payment.prepare`).
2. Como `tesoreria@`: la misma página; **Pagar a SAT** en el mes de hoy abre **Nuevo pago a SAT** con las retenciones del mes, su total y la cuenta bancaria (`BI Monetaria principal`), método *BancaSAT*, una referencia (opcional hasta que el pago se completa) y la fecha. **Enviar a aprobación**: aviso «El pago a SAT se envió a aprobación.» El total es el que mostraba la página: si otra persona cambia el mes mientras tanto, el servidor lo rechaza («Las retenciones pendientes del mes cambiaron…») y el formulario se recarga.
3. Como `finanzas@`: **Compras → Pagos a SAT** (primera opción *Por aprobar*) → abra el pago → **Aprobar**: una partida EG debita *Retenciones por pagar* (`211020204`, el rol *ISR retenido por pagar*) y acredita la cuenta bancaria; las retenciones pasan a *Pagada a SAT*. **Rechazar** (con un motivo) las libera; **Anular** revierte la partida y las libera. Quien lo preparó no puede aprobarlo ni rechazarlo («Usted preparó este pago»).
4. El formulario de pago de una factura de proveedor con ISR: el monto está bloqueado (solo «Pagar saldo»: una factura así se paga completa), la línea muestra **ISR sugerido** e **ISR a retener** (editable; un monto distinto pide su **Motivo**), y los totales **Aplicado**, **ISR retenido** y **Neto al banco**. La página del pago los repite por línea.
5. Ley y fecha: la fecha de vencimiento sigue el feriado del 15 de agosto como **provisional** (la confirmación del contador está abierta). El mapa del flujo de efectivo envía `211020204` al rubro *Impuestos* en la demostración.

**Resguardos para mostrar:** un pago parcial de una factura con ISR («La factura … lleva retención de ISR (Q …): debe pagarse completa … en un solo pago»); un proveedor cuyo perfil fiscal no está verificado se rechaza («El perfil fiscal del proveedor … no está verificado: no se le puede pagar una factura con retención de ISR»); una referencia de BancaSAT ya usada por otro pago («La referencia de BancaSAT ya la tiene otro pago a SAT (PSA-…)»); un mes sin nada pendiente («El mes … no tiene retenciones de ISR pendientes de pagar a SAT»).

---

## 9. Clientes y su aprobación

**Decir:** "Los clientes pasan por la misma aprobación de dos personas que los proveedores: una persona solicita, otra valida y otra aprueba. Y el sistema no validará un cliente cuyo perfil fiscal no haya sido verificado."

**Dónde:** **Menú lateral → Cuentas por cobrar → Maestro de clientes** y **→ Solicitudes y autorizaciones** (pestañas **Por revisar** y **Por aprobar**).

**Hacer**
1. Como `ventas@`: **Clientes** (la lista tiene los recuadros *Clientes, Activos, Por revisar, Por aprobar, Inactivos o bloqueados* y la cartera abierta). Abra *Constructora Altiplano, S.A.* (`CLI-2026-000005`). La página lo muestra **Pendiente de revisión** con las secciones General, Crédito (crédito de Q100,000, 60 días), Fiscal, Contabilidad, Sucursal y dimensiones.
2. Como `revisorventas@`: **Solicitudes y autorizaciones → Por revisar** → ábralo → **Validar** → confirme. **Rechazado:** "El cliente no cumple los requisitos para validarse o aprobarse: falta verificar su perfil fiscal…" (la marca del RTU está apagada).
3. Como `ventas@`: **Editar** → **active** "Perfil fiscal verificado (RTU)" → **Guardar**. Aviso "Se guardó el cliente y quedó pendiente de revisión." (El cambio de un campo sensible reinicia la ronda, y la persona que editó ya no puede validarlo.)
4. Como `revisorventas@`: **Validar** → confirme. Aviso "Se validó el cliente." Estado **Pendiente de aprobación**.
5. Como `comercial@`: **Por aprobar** → abra → **Aprobar** → confirme. Aviso "Se aprobó el cliente. Ya puede usarse en ventas." Estado **Activo**.

**Atajo con datos sembrados:** `CLI-2026-000006` (*Carlos Ruiz Ejemplo*) espera a `comercial@`.

**Mostrar el control:** la persona que envió una solicitud no puede validarla, y quien la validó no puede aprobarla: como `admin@` solicite un cliente y ábralo: **Validar** aparece deshabilitado con "Usted envió esta solicitud: otra persona debe revisarla."; después de que otra persona lo valide, **Aprobar** aparece deshabilitado para quien validó ("Usted validó esta solicitud: otra persona debe aprobarla."). `ventas@` no tiene **Validar** ni **Aprobar** en absoluto.

**Más para mostrar:** **Rechazar** pide un motivo ("Motivo del rechazo"); **Inactivar o bloquear** se rechaza si el cliente debe dinero ("El cliente tiene un saldo de Q … en cuentas por cobrar…"); *Consumidor Final* (`CLI-2026-000001`) no puede modificarse ni detenerse; *Comercial San Andrés* está *Bloqueado* ("Cheques rechazados en revisión."); *Fundación Educativa Maya* está exenta de IVA (su constancia es válida hasta finales del año próximo).

**Segmentos (T-AR; el descuento sigue al segmento, slice T-PRICE 5):** la lista tiene una fila de recuadros por segmento (*Empleado asociado, Empleado no asociado, Público general, Institucional, Pendiente de clasificar*); al pulsar uno se filtra la lista. El formulario del cliente pide el **Segmento**; un *Empleado asociado* necesita su **Código de empleado**, y un *Empleado no asociado* o el *Público general* compra solo de contado. Una *Persona individual* puede identificarse con un **CUI (DPI)** en lugar de un NIT. *Lucía Morales Ejemplo* es una asociada activa y *Carlos Ruiz Ejemplo* un asociado que espera a `comercial@`. Abra a Lucía para mostrar el segmento, pero **no lo cambie**: eso devuelve al cliente a revisión y el acto en el mostrador del §16b pierde a su asociada. Lo que hace el descuento está en el §16b.

**El padrón de asociados (T-AR, UC-CLI-010..012):** **Solicitudes y autorizaciones → Lotes**. El script dejó *Padrón de asociados de ejemplo …* con cuatro miembros inventados **Pendiente de revisión**. Como `revisorventas@`: ábralo → **Validar lote** → confirme («4 socios pasan a aprobación final»). Como `comercial@`: **Aprobar lote** → confirme; los cuatro pasan a **Activo** de inmediato, cada uno con su propia ronda. **Rechazar** pide el paso y un motivo y rechaza el lote completo. Para cargar uno en vivo: como `ventas@` **Cargar padrón** → **Descargar plantilla** → llénela con personas inventadas (nunca el nombre ni el código de un asociado real) → elija el archivo → cada fila muestra lo que encontró el navegador → **Cargar**. Una fila rechazada no carga nada (todo o nada).

**Depuración (T-AR, UC-CLI-013, UC-CLI-014):** como `comercial@`, **Maestro de clientes → Depuración**: los clientes activos todavía *Pendiente de clasificar*, con su crédito y, para quien lee las ventas, lo que deben. El que debe se marca **Tiene saldo** y no puede elegirse. Elija *Panadería La Espiga* (no *Ferretería El Clavo Ejemplo*, la de la prueba e2e), escriba un **Motivo de la baja** → **Dar de baja (1)** → confirme. Aviso «Se dio de baja a 1 clientes.»; el cliente queda **Inactivo** con el motivo, y **Reactivar** lo devuelve a **Activo** de inmediato. Todo o nada: si alguno de los elegidos pasó a deber entretanto, no se detiene ninguno y esa fila queda marcada.

**Contratos (T-AR, UC-CLI-015):** la página de un cliente *Institucional* tiene la tarjeta **Contratos de facturación administrativa**. Como `ventas@` abra *Hotel del Lago* → **Editar contratos** → **Agregar contrato** (Contrato, Unidad / placa, Línea de negocio, vigencia) → **Guardar contratos**. Se guardan de inmediato, sin una nueva ronda de aprobación: el cliente sigue **Activo**. Un contrato quitado ahí se elimina.

---

## 10. Facturas de venta con FEL, la anulación y el libro de ventas

**Decir:** "Una venta se emite, se envía al certificador tributario (FEL) y se registra en los libros en un solo paso: la partida de venta, la partida de costo y la salida de existencias. No necesita aprobación. Aquí el certificador es un simulador, así que toda venta se certifica de inmediato. Una venta nunca se borra, solo se anula, y nunca por la persona que la emitió."

**Dónde:** **Menú lateral → Ventas y Facturación → Facturación y ventas**; el libro está en **Reportería → Libro de ventas**. Una línea con precio distinto del precio de lista, o un descuento manual, pide la cofirma del supervisor al emitir la venta (§16b).

### 10.1 Emitir una venta a crédito (asistente de ventas)
Como `ventas@`: **Facturas de venta** (filtros *Estado FEL*, *Contado y crédito*, *Saldo*; etiquetas *Pendiente de certificar, Certificada, Rechazada, Anulación pendiente, Anulada*) → **Nueva factura**.

| Campo | Escribir |
|---|---|
| Cliente | `Corporación Hotelera del Lago, S.A.` |
| Fecha de la factura | hoy |
| Sucursal | `0101` |
| Condición | *Crédito* |
| Centro de costo / Línea de negocio | propuestos desde la cuenta de ventas: `02 Ventas` y `05 Abarrotes` |
| Línea: Producto | `AB-001 Agua pura 600 ml`, Cantidad `24` (el precio sale de la escala: Q4.00 cada una desde 24 unidades; los precios incluyen IVA) |
| Línea 2 | `SV-001 Entrega a domicilio`, Cantidad `2` |

El panel **"Vista previa de la partida de venta"** muestra la partida. → **Emitir factura** → confirme ("Luego se envía al certificador FEL. Una factura emitida no se borra: solo se anula.").

**Resultado esperado:** aviso "Se emitió la factura VTA-2026-0000NN: certificada." La página de la venta muestra el DTE (serie `SIM…`), el estado **Certificada** y las partidas de la venta.

### 10.2 Controles
- **Límite de crédito:** una venta a crédito a *Fundación Educativa Maya* (límite de Q15,000) por `SV-001` × `700` → "La venta supera el crédito disponible del cliente: límite Q…, saldo Q…, venta Q…."
- **Cliente no activo:** *Carlos Ruiz Ejemplo* o *Comercial San Andrés* no se ofrecen, o se rechazan.
- **Consumidor Final:** una venta de Q2,500.00 o más se rechaza ("únicamente para montos menores a Q 2,500.00…"; el formulario lo indica).
- Una venta al contado sin sesión de caja abierta: "Abra su caja en la sucursal 0101 antes de recibir efectivo o tarjeta." (véase el §12).
- Existencias insuficientes: "No hay existencia suficiente de … en la sucursal … para esa cantidad."

### 10.3 Anulación (gerente de finanzas)
Mostrar el control: emita una venta pequeña como `admin@` y ábrala como `admin@`: **Anular venta** aparece deshabilitado con "Usted emitió esta factura: debe anularla otra persona." (`ventas@` y `contador@` no tienen permiso de anulación, por lo que no tienen el botón.) Como `finanzas@`: abra la venta → **Anular venta** → Motivo `Cliente equivocado` → confirme. Aviso "Se anuló la factura VTA-… y se canceló su DTE." La venta queda **Anulada**, sus partidas revertidas y sus existencias devueltas. Una venta con cobros aplicados no puede anularse: "Tiene cobros aplicados: anúlelos primero." La venta de la historia sembrada `VTA-2026-000004` ya está anulada.

### 10.4 El libro de ventas
**Reportería → Libro de ventas**: columnas Fecha, Tipo Doc., Serie, Número, Interno, NIT, Cliente, Bienes, Servicios, Exentas, Exportación, IVA, Total; un DTE anulado aparece como una fila **Anulada**; pie «TOTALES · n VIGENTES · m ANULADAS»; **Imprimir** y **Descargar CSV**. El mes predeterminado es el de hoy; las ventas a crédito de los últimos días pueden caer en el mes anterior, así que elija también **Noviembre**.

### 10.5 Cotizaciones (vendedor; slice 15a, escrito desde el código, no ensayado)
**Ventas y Facturación → Cotizaciones** (`COT-2026-000001` *Abierta*, Q1,375.00; `COT-2026-000002` *Convertida*, Q5,070.00, en `VTA-2026-000005`): etiquetas *Abiertas, Vencidas, Convertidas, Anuladas*; una cotización se lee *Vencida* una vez terminada su vigencia y aún es convertible a los precios del día.
1. Como `ventas@`: abra `COT-2026-000001` (la del prospecto). **Imprimir** muestra el diseño de impresión sin el menú (el navegador la guarda como PDF).
2. **Editar**: cambie *Validez (días)* a `30`, agregue una línea `SV-001` × `2` → **Guardar cambios**; el total cambia y la versión avanza.
3. **Convertir a venta** abre **Nueva factura** con la sucursal, el descuento y las líneas de la cotización a los precios cotizados, y una nota: la cotización es de un prospecto, así que elija un cliente activo (o *Consumidor Final* por menos de Q2,500.00); **Solicitar cliente** abre la solicitud de cliente con el nombre y el NIT del prospecto. La cotización lleva un descuento, un descuento manual en la venta: **Emitir factura** pide primero al supervisor (**Autorización del supervisor**: `supervisor@` o `finanzas@` escribe su propio correo y contraseña en la pantalla del vendedor, §16b), y lo mismo ocurre con cualquier línea cuyo precio cotizado difiera de su precio de lista en la sucursal. Emítala como en el §10.1: la cotización pasa a *Convertida* y la página de la venta la enlaza.
4. **Anular** (con un motivo) en otra cotización abierta: conserva su número y muestra quién la canceló y por qué.

**Decir:** "Una cotización no mueve existencias, crédito ni cuentas; la venta lo verifica todo de nuevo cuando se emite. Una cotización no lleva autorización: un precio cotizado que difiere del precio de lista de hoy en la sucursal, o el descuento de la cotización, necesita al supervisor en la conversión, como en cualquier venta."

---

## 11. Cobros y la antigüedad de cuentas por cobrar

**Decir:** "El pago de un cliente se aplica a ventas específicas, las más antiguas primero. No hay anticipos: todo lo recibido se aplica. Un cheque devuelto hace volver la deuda."

**Dónde:** **Menú lateral → Cuentas por cobrar → Saldos y vencimientos** y **→ Cobros**.

**Hacer**
1. **Cuentas por cobrar** (como `tesoreria@`): total adeudado, la gráfica de **Antigüedad** (toda venta es *Corriente*: las ventas no pueden fecharse más de cinco días atrás), luego la tabla por cliente (Hotel del Lago Q5,070.00, Fundación Maya Q1,590.00). Acciones de fila **Cobrar** y **Ficha**; **Descargar CSV**.
2. En *Hotel del Lago* **Cobrar** → **Registrar cobro**: **Forma de cobro** *Transferencia*, **Cuenta bancaria** `BI Monetaria principal`, **Referencia** (rotulada "Número de transferencia") `TRF-7001`, **Monto recibido** `2000.00`, **Fecha del cobro** hoy. En la tabla «Facturas con saldo» haga clic en **Aplicar a las más antiguas**; «Aplicado» y «Por aplicar» coinciden. → **Registrar cobro**.
3. Aviso "Se registró el cobro REC-2026-0000NN por Q 2,000.00 con la partida IN-…." Abra el cobro.

**Mostrar los controles**
- Un monto que no se aplica por completo: "…no se registran anticipos."
- `tesoreria@` registra cobros pero no tiene **Anular cobro**; un cobro que usted registre como `admin@` lo muestra deshabilitado ("Usted registró este cobro: debe anularlo otra persona."). Como `finanzas@`: **Anular cobro** (Motivo) → "Se anuló el cobro" y el saldo de la venta regresa.
- El cheque devuelto está en el §14 (parte de la línea del banco).

**Estado de cuenta (slice 15a):** como `finanzas@` (necesita `sale.read` y `receipt.read`), **Estado de cuenta** en la fila del hotel en la antigüedad (o en la página del cliente): el rango (del 1 de enero a hoy de forma predeterminada), los recuadros *Saldo inicial, Cargos, Abonos, Saldo final*, cada venta, cobro, anulación y cheque devuelto con su saldo acumulado, y las ventas abiertas; **Imprimir** y **Descargar CSV**. El saldo final es siempre la cifra de la antigüedad para ese cliente al final del rango.

Los cobros en efectivo (**Forma de cobro** *Efectivo*) necesitan la sesión de caja abierta de quien los registra en la sucursal elegida.

---

## 12. Mostrador, sesiones de caja y la revisión de un cierre

**Decir:** "Un cajero trabaja mediante una sesión de caja en una de las cajas de la sucursal: la abre con un fondo, vende en el mostrador (en efectivo, con tarjeta o una parte de cada forma), deposita en el banco y la cierra contando el efectivo. Toda diferencia espera la revisión de otra persona antes de registrarse, y quien revisa indica quién asume un faltante: la empresa, o el cajero, que entonces lo debe y lo reintegra en caja. La persona que abrió la caja no puede revisarla."

**Dónde:** **Menú lateral → Ventas y Facturación → Facturación tienda · POS**, **→ Caja**, **→ Sesiones de caja** y **→ Faltantes de cajeros**.

### 12.1 Abrir, vender, cerrar (cajero)
1. Como `cajero@`: **Caja** → **Abrir caja**: Sucursal `0101`, **Caja** `CAJA-01 · Caja 1` (la primera libre, propuesta; desde el corte 15b), **Fondo inicial de efectivo (Q)** `300.00`. Aviso "Caja CAJ-2026-0000NN abierta con un fondo de Q 300.00." Los recuadros de la sesión: Fondo inicial, Ventas en efectivo, Cobros en efectivo, Depósitos (−), Efectivo esperado, Ventas con tarjeta.
2. **Punto de venta**: busque en "Buscar producto" `agua`, agregue `AB-001 Agua pura 600 ml` × `6`; agregue `AB-005 Aceite vegetal 1 L` × `1`. Pago «¿Cómo paga el cliente?» *Efectivo*, **Efectivo recibido (Q)** `100.00`; se muestra el **Vuelto**. → **Emitir factura**. Aviso "Se emitió la factura VTA-…: certificada. Vuelto: Q …."
3. Haga una segunda venta pagando con **Tarjeta** y escriba la **Autorización del voucher** (por ejemplo `VOU-000413`; desde el corte 15b se pide en toda venta con tarjeta o por transferencia). Luego **Limpiar ticket** muestra el mostrador reiniciado.
   - **Pago mixto** (slice 15b): agregue `AB-002` × `2` (Q10.00). «¿Cómo paga el cliente?» *Mixto*, **Efectivo (Q)** `6.00`: la pantalla muestra "Tarjeta: Q 4.00" (la tarjeta cubre el resto); escriba la **Autorización del voucher** `VOU-000415` → **Emitir factura**. El **Efectivo esperado** de la sesión sube solo Q6.00 y las **Ventas con tarjeta** Q4.00. Un efectivo de cero, o del total completo, se rechaza en la pantalla ("Escriba un monto en efectivo mayor que cero y menor que el total; la tarjeta cubre el resto."). La venta mixta de la carga es `VTA-2026-000019` (Q42.00: Q25.00 en efectivo y Q17.00 con tarjeta, `VOU-000514`): ábrala en **Facturación y ventas** para mostrar **Parte en efectivo** y **Parte con tarjeta**.
   - **El ticket** (slice 15b): en la página de una venta (por ejemplo la que acaba de emitir, desde **Facturación y ventas**) haga clic en **Imprimir ticket**. El cuadro de impresión del navegador muestra solo el ticket, en tamaño carta: la razón social y el NIT de la empresa, la sucursal, "Factura electrónica" con la serie, el número y la autorización del DTE, el número de la venta, la sesión de caja y quién atendió, las líneas, los totales y la **Forma de pago** (en una venta mixta, las dos partes y el voucher). Cancele el cuadro; la página queda como estaba.
4. **Control:** una venta a *Consumidor Final* de Q2,500.00 o más se rechaza (agregue `SV-001` × `120`).
5. **Registrar depósito**: la cuenta `BI Monetaria principal` (no BAC: conserve el estado de cuenta de diciembre de BAC tal como se cargó, §14), **Monto del depósito (Q)** `100.00` (el fondo no puede depositarse: "Disponible para depositar" indica cuánto hay), **Número de boleta** `BOL-9001`.
6. **Cerrar caja / arqueo**: escriba **Conteo físico de efectivo (Q)** igual al **Efectivo esperado** → aviso "Caja … cerrada: cuadra." (Desde el slice 15b el límite de la empresa es Q0.00, así que toda diferencia espera la revisión de otra persona, §12.2; las Observaciones son obligatorias cuando hay diferencia.)

### 12.2 Revisar un cierre que excede el límite (tesorería)
`CAJ-2026-000002` (Escuintla) cerró con un faltante de Q350.00, por encima del límite de Q0.00, así que espera y no registró nada (sus ventas sí se registraron, entre ellas la venta del asociado `VTA-2026-000013`, §16b). Como `cajero@` ábrala: **Revisar cierre** aparece deshabilitado ("Usted abrió esta caja: debe revisarla otra persona."). Como `supervisor@` (o `tesoreria@`, `contador@`, `admin@`): **Sesiones de caja** (filtre el estado *Pendiente de revisión*) → ábrala → **Revisar cierre**: elija la confirmación y responda **¿Quién asume el faltante?** (slice 15b): *Empresa* ("Es una pérdida de la empresa en «Diferencias de caja».") o *Cajero* ("Queda por cobrar al cajero en «Faltantes de caja por cobrar a cajeros»."); «Motivo de la revisión» `Conteo verificado con el cajero` → **Confirmar cierre**. **En la demostración elija *Empresa*:** las dos sesiones son de `cajero@`, y *Cajero* sumaría Q350.00 a lo que debe el cajero, de modo que las cifras del §12.3 ya no coincidirían. Con *Empresa* el faltante se registra en *Diferencias de caja* (un gasto); con *Cajero*, en la cuenta por cobrar al cajero, y el cajero aparece en **Faltantes de cajeros** (§12.3). En ambos casos una partida `EG` con la fecha del conteo. Un sobrante no pide elección: se registra en *Sobrantes de caja*. **Rechazar cierre** la reabriría para un nuevo conteo.

### 12.3 El faltante de un cajero y su reintegro (supervisora de tienda)
El faltante de Q20.00 de `CAJ-2026-000001` quedó a cargo del cajero en su revisión, y el cajero ya devolvió Q10.00: `RF-2026-000001`, registrado por `supervisor@` en una sesión propia (`CAJ-2026-000003`).
1. Como `supervisor@`: **Faltantes de cajeros**. **Saldo por cajero**: el cajero con *Faltantes* Q20.00, *Reintegrado* Q10.00, *Saldo* Q10.00; abajo, **Reintegros** lista `RF-2026-000001` *Registrado* con su sesión y su partida (`IN`).
2. **En vivo:** el efectivo del reintegro entra en la sesión abierta propia de quien lo registra, así que primero abra una: **Caja** → **Abrir caja** en `0101` en la caja libre (`CAJA-03 · Caja 3` es la de reserva de cada sucursal), fondo `0.00`. De vuelta en **Faltantes de cajeros**, en la fila del cajero **Registrar reintegro**: **Monto** `5.00` (no más de los Q10.00 que debe: "No puede superar lo que el cajero debe (Q 10.00)."), «Motivo (opcional)», las dimensiones → **Registrar**. Aviso "Reintegro RF-2026-000002 de Q 5.00 registrado."; el saldo baja a Q5.00 y el **Efectivo esperado** de la sesión sube Q5.00. Cierre la sesión contándolo (§12.1, paso 6).
3. **Controles:** el cajero no puede registrar ni anular su propio reintegro, y quien registró uno no puede anularlo ("Usted registró este reintegro: debe anularlo otra persona."); una anulación (**Anular**, por ejemplo por `tesoreria@`) reversa la partida y el cajero vuelve a deberlo. Sin una sesión abierta propia: "Necesita una sesión de caja abierta propia para recibir el efectivo."

**Más por saber**
- **Límite de diferencias** (como `admin@`, **Guardar límite**) fija el límite, Q0.00 en las semillas (slice 15b, D6; una empresa que nunca lo fijó tiene Q100.00); `admin@` es el único que lo cambia.
- El depósito de una sesión aparece como una partida en libros de la cuenta bancaria; es lo que la conciliación del §14 concilia (`CAJ-2026-000001` depositó Q246.00 en BAC).
- El depósito de una sesión cerrada puede corregirse cuando el banco acreditó otra cosa (**Corregir depósito**: "Se acreditó en otra cuenta", "…menos o nada", "…más"); no forma parte del recorrido guionado.
- `finanzas@` lee las sesiones pero no puede revisarlas ni anularlas (no tiene permiso de operación de caja).
- **Cajas** (menú lateral, `cash.configure`: `admin@`) lista las cajas (terminales) de cada sucursal; una sesión se abre en una libre, y cada caja tiene a lo sumo una sesión abierta (slice 15b).
- En **Flujo de efectivo** (§17c) el efectivo que pasó a la cuenta por cobrar al cajero, y el que volvió con el reintegro, queda en *Sin clasificar* hasta que el contador asigne un rubro a `112040111`.

---

## 13. Tesorería: cuentas bancarias y movimientos

**Decir:** "Cada movimiento bancario registra su partida de diario de inmediato, de modo que el saldo del banco siempre coincide con los libros. No hay aprobación para un movimiento, pero solo el gerente de finanzas puede anular uno: quien registra no es quien anula."

**Dónde:** **Menú lateral → Tesorería y Bancos → Tesorería · Posición bancaria** y **→ Movimientos bancarios**.

### 13.1 Cuentas bancarias (gerente de finanzas)
Como `finanzas@`: **Cuentas bancarias** lista *BI Monetaria principal* (Banco Industrial) y *BAC Monetaria quetzales*, con **Saldo**. Para crear una: **Nueva cuenta bancaria**.

| Campo | Escribir |
|---|---|
| Nombre* | `BI Ahorro reserva` |
| Banco* | `Banco Industrial` |
| Tipo | *Ahorro* |
| Número de cuenta* | `000-998877-1` |
| Cuenta contable* | una cuenta de movimiento de activo activa que ninguna otra cuenta bancaria use, p. ej. `111020104` |

### 13.2 Registrar un movimiento (auxiliar de tesorería)
Como `tesoreria@`: **Movimientos bancarios → Registrar movimiento**.

| Clase (Tipo) | Otros campos | Partida registrada |
|---|---|---|
| **Depósito** | Cuenta bancaria `BI Monetaria principal`, Fecha hoy, Monto `5000.00`, Referencia `BOL-884600`, Concepto `Cheques depositados en tránsito`, Cuenta contrapartida `111020115` (Depósitos en tránsito) | `IN-…` Debe banco / Haber la contrapartida |
| **Nota de débito bancaria** | Monto `75.00`, Referencia `ND-5570`, Contrapartida `613010102` (Comisiones Bancarias) | `EG-…` Debe comisión / Haber banco |
| **Nota de crédito bancaria** | Monto `120.00`, Contrapartida `613010201` (Intereses Ganados) | `IN-…` |
| **Transferencia entre cuentas propias** | Cuenta destino la cuenta que creó en el §13.1 (`BI Ahorro reserva`), no `BAC` antes del §14 | `TB-…` Debe destino / Haber origen |

**El efectivo nunca llega al banco mediante un movimiento:** las cuentas designadas por un rol del sistema (Caja, Ventas, …) se rechazan como contrapartida ("REFERENCE_NOT_ALLOWED"). El efectivo llega al banco solo mediante el depósito de una sesión de caja (§12). No existe la clase retiro; una comisión es una nota de débito contra la cuenta de gasto.

**Resultado esperado:** aviso "Se registró el movimiento IN-2026-0000NN."; la página de la cuenta muestra el nuevo **Saldo**, y **Ver libro mayor** abre su mayor. `tesoreria@` ve el número de la partida como texto; `finanzas@` y `admin@` pueden abrirla.

### 13.3 Anular un movimiento
Como `finanzas@`: abra el movimiento → **Anular movimiento** → Motivo `Depósito duplicado` → **Anular**. El movimiento queda **Anulado**, la partida original **Anulada**, y una reversa `RV-…` restituye el saldo. `tesoreria@` no tiene ese botón. Un movimiento conciliado en una conciliación bancaria **cerrada** no puede anularse: "No se puede anular: la partida está conciliada en la conciliación bancaria cerrada de …"

---

## 14. Conciliación bancaria y liquidación de tarjetas

**Decir:** "El estado de cuenta del banco se concilia línea por línea con lo que dicen los libros. El sistema propone los pares; una persona confirma. Todo lo que el banco hizo y los libros aún no saben, como un pago de tarjetas, un cheque devuelto o una comisión, se registra directamente desde la línea del banco, ya conciliado. Cuando el estado de cuenta y los libros coinciden se cierra el mes, y un mes cerrado no puede alterarse: nada de lo conciliado en él puede anularse." (Una excepción, slice 12e: una partida manual anulada con su reversa fechada después de ese mes deja el mes cerrado como estaba, así que esa anulación procede; la reversa es una nueva partida en libros de su propio mes, BR-TRE-013.)

**Dónde:** **Menú lateral → Tesorería y Bancos → Conciliación diaria / semanal** y **→ Liquidaciones de tarjetas**. **Quién:** `tesoreria@` importa, concilia y cierra; `finanzas@` (o `admin@`) reabre.

**Mostrar primero (como `tesoreria@`):** abra **Conciliación bancaria**: el estado de cuenta de noviembre de BAC está **Cerrado** (dos líneas conciliadas: la transferencia que entra y el cheque que sale). **Estado de conciliación** es su informe.

### 14.1 Importar el estado de cuenta de diciembre
1. **Importar estado de cuenta**. Cuenta `BAC Monetaria quetzales`, el mes actual, origen **Archivo CSV**.
2. Elija `docs/demo/out/estado-de-cuenta-bac-<mes>.csv`. La sección «Columnas del archivo» se llena con los encabezados (Fecha, Descripción, Referencia, Débito, Crédito, Saldo): conserve **La primera fila tiene los nombres de las columnas**, **Formato de fecha** `DD/MM/AAAA`, **Separador decimal** `.`, «Débito y crédito en columnas separadas». **Vista previa** muestra seis líneas → **Importar**.
3. Aviso "Se importaron 6 líneas al estado de cuenta de {mes}." (Las líneas digitadas, **Digitar líneas**, usan «Crédito (entra dinero)» y «Débito (sale dinero)».)

### 14.2 Conciliar lo que los libros saben
La página del estado de cuenta «Conciliación BAC · {mes}» tiene «Estado de cuenta» (las líneas del banco) junto a «Libros» (las partidas en libros), cifras arriba (Saldo inicial Q8,500.00, Saldo según libros …) y las pestañas **Pendientes / Conciliadas / Descartadas**.

Haga clic en **Sugerencias**: tres pares, cada uno con su razón («Misma referencia»): el depósito en efectivo `BOL-…` (Q246.00), la transferencia de Hotel del Lago `TRF-HL-…` (Q3,464.00) y el depósito del cheque `48213` (Q2,932.50). → **Confirmar todas (3)**. Aviso "Se confirmaron 3 sugerencias."

### 14.3 Registrar lo que los libros aún no saben (desde la línea)
Tres líneas quedan pendientes. Cada una tiene un botón en su fila:

| Línea | Botón | Qué escribir | Resultado |
|---|---|---|---|
| `ABONO LIQUIDACION TARJETAS` (Q232.56) | **Liquidación** | Procesador `Visanet`; Referencia del procesador igual que la línea; Bruto `241.00` (las ventas con tarjeta de la sesión); Comisión `8.44`; Neto `232.56` se llena solo; Concepto `Liquidación de ventas con tarjeta` → **Registrar** | Aviso "Se registró la liquidación IN-…". La cuenta por cobrar de tarjetas de Q241.00 se salda (el bruto no puede exceder ese monto) |
| `CHEQUE RECHAZADO 48213` (−Q2,932.50) | **Cheque devuelto** | Motivo `Cheque rechazado por fondos insuficientes` (el diálogo ofrece **Bloquear cliente**) | El cobro pasa a **Devuelto**, una partida `EG` revierte la cobranza, y Fundación Maya vuelve a deber la venta |
| `COMISION MANEJO DE CUENTA` (−Q35.00) | **Movimiento** | Tipo *Nota de débito bancaria*; Contrapartida `613010102`; Concepto `Comisión por manejo de cuenta` | Aviso "Se registró el movimiento … y se concilió con la línea." |

### 14.4 Cerrar, y el control sobre el cierre
1. **Cerrar conciliación**: el diálogo pide el **Saldo final según el banco** («El saldo final que imprime el estado de cuenta del banco»): escriba el último **Saldo** del archivo. Advierte que las partidas conciliadas no pueden anularse hasta que otra persona reabra el mes (una partida manual anulada con su reversa fechada después del mes es la excepción, §5.3). Aviso "Se cerró la conciliación de {mes}." (El cierre necesita que el saldo escrito sea igual al saldo inicial más las líneas; una partida en libros o una línea del banco aún sin conciliar se permite y se informa como pendiente.)
2. Como `tesoreria@`, la reapertura no se ofrece (necesita el permiso del aprobador). Como `finanzas@`: **Reabrir conciliación** con un motivo → "Se reabrió la conciliación de {mes}." (Quien la cerró no puede reabrirla: "Usted cerró esta conciliación: debe reabrirla otra persona.")
3. Muestre el bloqueo: como `finanzas@` abra **Movimientos bancarios** → la transferencia de noviembre "Fondeo de la cuenta BAC" → **Anular movimiento**: rechazado, "No se puede anular: la partida está conciliada en la conciliación bancaria cerrada de 11/2026. Quien tenga permiso de aprobar en bancos debe reabrir ese mes primero." Un mes cerrado protege todo lo conciliado en él.

**Otros controles que mencionar:** un mes no puede conciliarse mientras el anterior esté abierto; una línea ya importada se rechaza si se importa dos veces; una conciliación cuyos montos no netean a cero se rechaza; **Descartar líneas** elimina las líneas que no son de la empresa.

**No construido:** cuentas en moneda extranjera, impresión de cheques.

---

## 15. DTE recibidos de SAT

**Decir:** "SAT lista cada factura electrónica emitida a la empresa. El contador importa ese archivo; el sistema compara cada fila con los proveedores, las órdenes y las facturas ya registradas, y dice qué hacer con ella: registrarla en bloque, registrarla una por una contra una orden, o revisarla primero. Nada se registra hasta que alguien lo registre, y una factura de un proveedor que aún tiene órdenes abiertas espera al gerente de logística."

**Dónde:** **Menú lateral → Finanzas y Contabilidad → Base única SAT/FEL** (la página «DTE recibidos (SAT)»), como `contador@` (también `admin@`; `auditor@` lee); el paso 6 como `logistica@`.

**Hacer**
1. **Importar archivo de SAT** → «Archivo de DTE recibidos (CSV, XLSX o XML)» → elija `docs/demo/out/dte-recibidos-sat.csv` (de hasta 5 MB; desde el slice 17-rest también se leen el XLSX de la SAT, del que se toma la primera hoja, y los XML de FEL, un DTE cada uno con sus líneas). Las columnas se encuentran por sus nombres (NIT emisor, Nombre emisor, Tipo de DTE, Serie, Número DTE, Número de autorización, Fecha emisión, Estado, Moneda, Total, IVA, IDP). **Separador decimal de los montos** `.` → **Vista previa** → **Importar**. Aviso "Se importaron 6 DTE."
2. La página **Lote de DTE recibidos** muestra recuadros y el análisis de cada fila:
   - **Lista** ×3: un proveedor de la empresa, ninguna orden coincide, el proveedor tiene cuenta de débito (listo para el bloque): los Q224.00 y Q560.00 de El Estudiante, y los **Q896.00** de La Económica, que lleva la nota "El proveedor tiene … órdenes abiertas, ninguna por este total." (La Económica tiene órdenes aprobadas aún sin facturar: `OC-2026-000006`, y `OC-2026-000002` hasta que el §8.1 la facture).
   - **Con OC sugerida** ×1: la factura de La Económica por Q2,240.00 coincide con el monto pendiente de `OC-2026-000006`.
   - **Excepción** ×1: un NIT desconocido ("Ningún proveedor de la empresa tiene este NIT.").
   - **Anulada en SAT** ×1: SAT ya la canceló.
3. Haga clic en **Registrar listas (3)** (o marque filas y use **Registrar elegidas**) → **Sucursal** `0101` → **Registrar (3)** → confirme **Registrar facturas**. Aviso "Se registraron 3 facturas." Las dos de El Estudiante se contabilizan. **Los Q896.00 de La Económica no:** desde el slice 12c un DTE de un proveedor con órdenes abiertas que ningún DTE coincide se registra como una factura que **espera** (*Por autorizar*, con la diferencia *Orden abierta*; UC-INT-005 A3): puede ser mercadería de una orden facturada sin nombrarla, así que `logistica@` decide. En este orden de pasos siempre espera (`OC-2026-000006` sigue abierta en el paso 3).
4. En la fila **Con OC sugerida** haga clic en **Registrar**: el formulario de factura se abre lleno y de solo lectura desde el DTE, con la orden enlazada → **Contabilizar**. Aviso "Se contabilizó la factura CMP-… con la partida CO-…." `OC-2026-000006` pasa a **Facturada**.
5. En la fila **Excepción** haga clic en **Descartar** (Motivo `Proveedor no registrado en la empresa`) → "Se descartó el DTE …", o **Crear proveedor** para iniciar una solicitud de proveedor con su NIT (luego sigue el §6).
6. Como `logistica@`: **Compras → Facturas de proveedor** → etiqueta **Por autorizar** → la factura de Q896.00 → **Autorizar** (se contabiliza) o **Rechazar diferencia**, como en el §8.1b.

**Resultado esperado:** los recuadros del lote terminan con *Registradas* y *Descartadas*; un DTE registrado cuenta como factura una vez que se contabiliza: el **Libro de compras** (§17) y **Cuentas por pagar** la incluyen. Hasta que `logistica@` la autorice, la factura de Q896.00 es un cuarto documento que retiene el cierre de diciembre (§5.4, §18). Un DTE ya registrado o ya enlazado a la autorización de una factura no puede registrarse dos veces. El tipo de DTE de la factura y el NIT y nombre del proveedor provienen del archivo.

---

## 16. Inventario

**Decir:** "Cada artículo pertenece a una clase y a una familia de un solo catálogo, y de ellas hereda las cuentas a las que se registran sus compras y ventas. Las existencias se llevan por sucursal con un costo promedio; cada cambio es un movimiento fechado, de modo que el libro de inventarios puede reproducirse para cualquier fecha de corte. Mover existencias entre sucursales necesita la autorización de una segunda persona."

**Dónde:** **Menú lateral → Inventarios de mercadería → Artículos / Productos | Existencias | Libro de Inventarios | Traslados de mercadería | Ajustes de inventario | Clases y familias**.

### 16.1 Ver
- **Existencias**: una matriz de productos por sucursal con una etiqueta **Bajo** donde las existencias están en el mínimo o por debajo. Active **Solo bajo mínimo**. Las columnas de costo necesitan un rol con acceso a costos (`logistica@`, `contador@`, `finanzas@`, `auditor@`, `admin@`; no `compras@`).
- **Artículos / Productos**: la lista, con una miniatura donde un artículo tiene foto (ninguno la tiene después de la carga: §16.5). Haga clic en `AB-001 Agua pura 600 ml`:
  - **Datos del producto**: su clase y familia (`AB/BEB Bebidas`), origen, proveedor principal, cobertura deseada y sus usos (**Compras**, **Ventas**, **Consumo interno**);
  - **Precios por volumen** (Q4.50, Q4.00 desde 24 unidades), y, en un producto con precio por sucursal (`AB-009`, `AB-010`, `AB-005`, `AB-003`; no AB-001), **Precios por sucursal** («Cada precio por sucursal sustituye a los precios por volumen en esa sucursal.») con el enlace **Ver historial de precios** (§16b); **Existencia por sucursal**, **Cuentas que se aplican** (§16.4), **Compras** (su historial de compras, §16.4) y el **Kardex** (historial de movimientos con saldo y valor acumulados). Las ventas y sesiones de mostrador que acaba de ejecutar aparecen allí como salidas, y las facturas como entradas.
- **Libro de Inventarios**: escriba **Fecha de corte** (DD/MM/AAAA, p. ej. hoy) → cantidad, costo promedio y valor por producto y sucursal, **Descargar CSV** e **Imprimir**. El total coincide con **Inventario** en el mayor (Q30,977.31 en la fecha de la carga, §1.3).
- **Carga inicial** (slice 12f, escrito desde el código, no ensayado): las tres cargas de la historia, `INI-2026-000001..3`, una por sucursal 0201, 0301 y 0401, fechadas 02/01/2026, registradas por `logistica@` contra `311010101 Socios`, cada una con su partida AP. Abra una: sus líneas con el costo unitario, la partida (un enlace para quien lee el diario) y **Anular carga**, deshabilitado para `logistica@` «Usted registró esta carga…» (BR-APR-007). En vivo, como `logistica@`: **Nueva carga** con el bien creado en el §16.3 en cualquier sucursal (un bien que ya tuvo movimientos en la sucursal se rechaza, «ya tiene movimientos en esa sucursal»), o **Elegir archivo CSV** con un código desconocido para mostrar la fila marcada antes de enviar nada. `admin@` anula una carga con un motivo: la partida se revierte con una RV en la fecha de corte y el kardex muestra **Anulación de carga inicial**. Anular una de las cargas de la historia cambia Inventario y Socios arriba.

### 16.2 El catálogo: clases y familias
**Clases y familias** (menú **Inventarios de mercadería**) es el único árbol del que cuelga todo artículo. La carga siembra las cinco clases del prototipo (`AB` Abarrotes, `SO` Souvenirs, `RE` Repuestos y llantas, `IN` Insumos y otros, `SV` Servicios) con sus familias (`AB/BEB` Bebidas, `AB/SNK` Golosinas y snacks, `AB/DES` Despensa…), 164 nodos en total con las subfamilias (slice 12g, §1.3).

1. Haga clic en la clase **AB Abarrotes**: sus familias se abren debajo, cada una con su conteo de artículos ("1 artículo"). Haga clic en la familia **Bebidas**: la tarjeta muestra la ruta `AB/BEB` y las cuentas que aplica, cada una marcada **Heredada** (la familia toma la cuenta de inventario de la clase `113010201`, la cuenta de costo `511010101`, la cuenta de ventas `411010101` y la línea de negocio `05`).
2. **Desplegar todo**: bajo `SO` la familia `SO/PRO` Promocionales muestra **Inactivo** (un nodo inactivo no se ofrece a artículos nuevos).
3. Cree una en vivo, como `logistica@`: **Nueva clase** → Código `BEB2` (escrito en minúsculas se vuelve mayúsculas), Nombre `Bebidas especiales` → **Crear** (aviso "Se creó la clase."); luego **Nueva familia** dentro de ella → Código `JUG`, Nombre `Jugos` → "Se creó la familia." Renombre o desactive un nodo con **Editar** / **Desactivar** (el código nunca cambia).
4. Las cuentas de una clase las muestra y edita solo `admin@` (la sección **Cuentas y línea de negocio** del formulario no existe para `logistica@`): designarlas es lo que dirige todo registro contable, por lo que es un permiso aparte.

**Decir:** "Qué cuentas toma cada clase es decisión de la contadora. La demostración carga los valores del prototipo; están marcados como provisionales hasta que ella los confirme." Designar una cuenta en una clase la cierra a otros usos: ya no admite movimientos bancarios ni líneas de gasto.

### 16.3 Crear un producto (gerente de logística)
Como `logistica@`: **Artículos → Nuevo producto**.

| Campo | Escribir |
|---|---|
| Clase | elija la familia `AB/BEB` (la ayuda bajo Código cambia a "Puede dejarlo en blanco: se generará al crear, AB-BEB-NNNNN") |
| Código | déjelo en blanco: el sistema lo genera desde la familia, `AB-BEB-00001` (también se permite un código escrito: letras mayúsculas, dígitos, `.` `-` `_`) |
| Tipo | *Producto* |
| Nombre* | `Jugo de naranja 330 ml` |
| Unidad de medida* | `unidad` |
| Existencia mínima | `10` |
| Origen | *Importado* |
| Proveedor principal | `Distribuidora La Económica, S.A.` (solo se ofrecen proveedores activos) |
| Cobertura deseada | `30` (días de ventas que las existencias deben cubrir) |
| Presentación de compra | *Caja* (las opciones son *Unidad*, *Docena*, *Caja*, *Paquete*; slice 12c) |
| Unidades por presentación | `24` (se muestra cuando la presentación no es *Unidad*: «Unidades que trae cada presentación (1 a 100 000). Las líneas de compra la copian al guardarse.») |
| Uso | deje **Disponible para compras** y **Disponible para ventas** activados; **Consumo interno** desactivado |

→ **Crear** ("Se creó el producto."). La página muestra el código generado, la clase `AB/BEB Bebidas`, **Importado**, el proveedor, "30 días", **Compras, Ventas** y la presentación ("Caja de 24 unidades"). Un producto nuevo no tiene existencias (las existencias entran mediante facturas o traslados). Se compra por caja: una línea de orden para él se valora por caja (**Precio por presentación (IVA incluido)**, §7.1), y las existencias se llevan en unidades.

**Precios (slice 12d):** `logistica@` ya no ve **Precios por volumen** en el formulario: fijar precios necesita `sale_price.update`, que solo tienen `finanzas@` y `admin@`. El producto nuevo comienza en "Sin precio"; póngale precio después en **Fijación de precios** (§16b), o cree el producto como `admin@`, cuyo formulario aún muestra **Precios por volumen** (fila 1 "Desde 0" → `5.00`; **Agregar precio por volumen** → Desde `24`, `4.50`).

- Cambie **Tipo** a *Servicio* antes de guardar: el mínimo, las cuentas de inventario y de costo y **Disponible para compras** desaparecen (un servicio nunca mueve existencias y nunca se compra). El tipo puede cambiarse después solo mientras el artículo no tenga historial (ningún movimiento, orden, factura ni venta); después el diálogo dice "El tipo ya no se puede cambiar…".
- El campo **Categoría** del producto sigue ahí pero es opcional: la clase es ahora la agrupación real.

### 16.4 La ficha del artículo: cuentas, usos y compras
1. En `AB-001`, **Cuentas que se aplican** lista la cuenta de inventario `113010201`, la de costo `511010101` y la de ventas `411010101`, cada una marcada con su procedencia (**De la clase** o **Cuenta del sistema**), y la cuenta de inventario marcada **Fijada**: el primer movimiento de existencias la fijó, así que nunca cambia después. En **Editar**, ese selector está deshabilitado con "Fijada por sus movimientos de inventario: ya no cambia."
2. En el producto que acaba de crear (sin movimientos aún), como `logistica@`: **Editar** → cambie **Clase** a `SO/GOR`. Las cuentas cambian a las de la clase Souvenirs (`113010101` para inventario) y el código no (un código nunca cambia). Cancele o vuelva a ponerla.
3. **Compras** en `AB-001` (una factura después de la carga; `AB-002`, `AB-003` y `AB-004` tienen seis cada uno, `AB-005` ninguna): las facturas que lo compraron, con fecha, factura, proveedor y el costo unitario sin IVA. Haga clic en un número de factura: abre esa factura de proveedor (§8). Este es el historial que el comprador lee antes de volver a pedir.
4. **Los usos se hacen cumplir.** Edite un producto y desactive **Disponible para ventas**: ya no se ofrece en los selectores de venta y de mostrador (escriba su código: ninguna opción); vuelva a activarlo. Lo mismo para **Disponible para compras** en órdenes de compra y facturas. Decir: "Un producto que no es para la venta no puede llegar a una factura: el servidor lo rechaza igual que el selector."
5. Las compras y ventas se registran en las cuentas propias del artículo y su línea de negocio: abra la partida de una factura de proveedor o de una venta (§5.2) y mire las líneas de inventario, costo y ventas: llevan la cuenta de la clase del artículo y su línea de negocio `05` (toda línea de inventario, costo, ventas e IVA de los documentos de la historia la lleva). Para los artículos *Abarrotes* de la demostración estas son las mismas cuentas que antes de que existiera el catálogo, por lo que ningún saldo del §1.3 cambió; la diferencia se nota cuando una clase designa otras cuentas (`SO`, `RE`, `IN`).

### 16.5 La foto de un producto
Opcional: no es necesaria para comprar, vender ni facturar. Como `logistica@`: abra un producto (el del §16.3) → la tarjeta de foto dice **Sin foto** → **Agregar foto** → elija `docs/demo/out/foto-ejemplo.png` (JPG, PNG o WebP de hasta 10 MB; una muestra azul y dorada que escribió el script) → el diálogo muestra "Así se verá la miniatura. La foto se guarda completa." → **Guardar foto** ("Foto guardada."). La miniatura aparece en la tarjeta y en la lista de productos; haga clic en ella para ver la foto completa (**Cerrar**). **Cambiar foto** la reemplaza; **Quitar foto** pregunta "¿Quitar la fotografía de …?" y luego muestra **Sin foto** de nuevo.

**Decir:** "Las fotos viven en el almacén de archivos de la propia empresa (S3 en producción). El navegador sube directamente a él mediante un enlace de corta duración, y el servidor vuelve a leer el archivo antes de aceptarlo."
**Resultado esperado:** si el almacén de archivos no está en ejecución en local, al guardar dice "La foto no se pudo enviar al almacenamiento. Intente de nuevo." (§22).

### 16.6 Traslado entre sucursales (dos personas)
1. Como `compras@`: **Traslados → Nuevo traslado** → Sucursal de origen `0101`, Sucursal de destino `0201`, Producto `AB-002 Risitos queso 45 g`, Cantidad `20` → **Solicitar**. (No use `AB-005`: después de las ventas de la historia solo quedan unas 12 unidades en 0101, y una solicitud de 20 se rechaza: "No hay existencia suficiente de AB-005 en la sucursal 0101 para esa cantidad.") Aviso "Se solicitó el traslado TRA-2026-00000N." Estado **Pendiente**; las existencias aún no se han movido.
2. Mostrar el control: `compras@` no tiene **Autorizar** ni **Rechazar**; solicite un traslado como `admin@` y la fila muestra ambos deshabilitados: "Usted solicitó este traslado".
3. Como `logistica@`: **Traslados** → **Autorizar** → confirme. Estado **Completado**; **Existencias** muestra 20 más de `AB-002` en 0201 y 20 menos en 0101. (O autorice el `TRA-2026-000001` sembrado.)

**Resultado esperado:** un traslado no registra nada en el mayor; el valor total del inventario no cambia, solo dónde está.

---


### 16.7 Ajustes de existencias (slice 17-adj)
**Dónde:** **Inventarios de mercadería → Ajustes de inventario**, y la línea «Ajustes de inventario por autorizar» en **Por atender**.

**Decir:** "Las existencias que salen o entran por una razón distinta de una compra o una venta, un daño, un conteo, un cambio con el proveedor, el consumo interno, las solicita una persona y las aprueba otra. Solo la aprobación mueve las existencias y registra la partida, al costo promedio de la sucursal."

1. Como `logistica@`: la lista muestra `AJI-2026-000001` *Aplicado* (*Producto dañado*, Quetzaltenango, 3 × AB-003, notas «Cajas mojadas en bodega») y `AJI-2026-000002` *Pendiente* (*Cambio con proveedor*, La Económica). Abra el aplicado: sus líneas con el costo promedio, quien lo solicitó (`compras@`), quien lo aprobó y su partida `AJ-2026-000002` (Q18.59: *Inventario* acreditado, `612010160`, provisional, debitada).
2. Abra `AJI-2026-000002`: una línea **Salida** (2 × AB-004) y una **Entrada** (2 × AB-003), con el sentido mostrado por línea porque la razón es un cambio con el proveedor. **Aprobar** abre el diálogo con el valor de la línea de entrada (el valor de una entrada se digita; el de una salida es el costo promedio): aviso «Se aprobó el ajuste. Partida AJ-2026-000003.» (el siguiente número de la serie AJ, compartida con los ajustes manuales) O **Rechazar** con un motivo («Se rechazó el ajuste.»).
3. Como `compras@`: **Nuevo ajuste** (sucursal, razón y su complemento, líneas); **Solicitar**. Quien solicita nunca decide el suyo (los botones dicen por qué); una salida mayor que las existencias de la sucursal se rechaza («No hay existencia suficiente de …»).

**Nota:** no hay anulación: un ajuste equivocado se corrige con otro ajuste en sentido contrario.

## 16b. Precios y el supervisor (corte 12d; escrito desde el código)

**Decir:** "Cada sucursal puede tener su propio precio de lista. El gerente de finanzas lo fija, con un motivo, y cada cambio queda en un historial. Los asociados de la empresa pagan un poco menos en caja, de forma automática. Y un vendedor que vende por debajo o por encima del precio de lista, o que da un descuento, necesita que un supervisor lo autorice ahí mismo, en la pantalla del vendedor, con las credenciales del propio supervisor."

**Dónde:** **Menú lateral → Fijación de precios** (las cinco entradas de V231: **Modificar precios** (T-PRICE, §16d), **Integración de precios** (la cédula de fijación, §16d), luego **Bitácora de precios**, **Lista de venta** y **Rentabilidad ABC** (§16d), que abren una página «Fijación de precios»; esta sección usa sus tres primeras pestañas: **Lista de venta**, **Márgenes de venta**, **Historial de cambios**) y **Ventas y Facturación → Cambios de precio**. Todos los que tienen acceso a los productos leen las listas y el historial; **Márgenes de venta** requiere acceso a costos (`logistica@`, `contador@`, `finanzas@`, `auditor@`, `admin@`); fijar un precio requiere `finanzas@` o `admin@`.

### 16b.1 Precios por sucursal (gerente de finanzas)
1. Como `finanzas@`: **Fijación de precios → Lista de venta**. Elija la **Sucursal** `0101`. La tabla lista cada producto a la venta con **Precio de lista**, **Origen** (*Sucursal* cuando la sucursal tiene su propio precio, *Escala* cuando se aplican los precios por escala; "Con precios por volumen") y **Precio de tienda** (el precio de lista menos la más alta de las tasas de *Socio* y *Empleado*). `AB-009` muestra Q32.50, *Sucursal*: el precio que fijó la carga.
2. En una fila, **Fijar precio** → «Fijar precio de …»: **Nuevo precio (con IVA)** (que «Sustituye a los precios por volumen en esta sucursal.») y **Motivo del cambio** (queda en el historial) → **Guardar**. Aviso "Precio actualizado." **Quitar el precio de la sucursal** devuelve la sucursal a los precios base y de escala.
3. **La salvaguarda de costo:** escriba un precio cuyo precio de tienda, sin IVA, quede por debajo del costo promedio del producto en la sucursal: el diálogo muestra «Sucursales por debajo del costo» (precio, precio de tienda sin IVA) y pregunta "El precio de tienda queda por debajo del costo promedio. ¿Guardar de todos modos?"; **Guardar de todos modos** lo guarda ("Precio actualizado por debajo del costo promedio.") y el historial lo marca como *Bajo el costo*. El precio de un bien solo lo fija quien ve su costo.
4. **Precios por volumen** en una fila cambia los precios base y de escala (se aplican en cada sucursal que no tiene precio propio).
5. El descuento de cada segmento de clientes ya no se fija aquí: tiene su propia página, **Cuentas por cobrar → Descuentos por segmento** (§16b.5).
6. **Márgenes de venta**: por producto en la sucursal, precio de lista, precio de tienda, **Costo promedio**, **Margen público** y **Margen de tienda**.
7. **Historial de cambios**: cada cambio con **Anterior**, **Nuevo**, **Costo promedio entonces**, **Usuario** y **Motivo**. Después de la carga tiene 4 filas: los tres precios de sucursal sembrados y `AB-009` en 0101 por `finanzas@` (*Precio de temporada en la sucursal Zona 12*). Filtros **Sucursal o lista**, **Desde**, **Hasta**.

### 16b.2 El descuento por segmento en caja
Desde la etapa 5 de T-PRICE el descuento pertenece al **segmento** del cliente (*Socio*, *Empleado*, *Institucional*), en toda venta, en el mostrador o en **Nueva factura**; el *Público* y un cliente todavía *Anterior* no reciben ninguno, y a un cliente institucional no se le ofrece en caja.
- **Mostrar las cargadas:** abra `VTA-2026-000013` (Escuintla, en `CAJ-2026-000002`): *Lucía Morales Ejemplo*, 3 × AB-001, **Descuento de socio (5 %)** Q0.68, total Q12.82; `VTA-2026-000015` (*Jorge Castillo Ejemplo*), **Descuento de empleado (10 %)**; `VTA-2026-000016` (*Fundación Educativa Maya*), **Descuento institucional (3 %)**; y `VTA-2026-000014`, el mismo *Socio* a crédito.
- **En vivo** (como `cajero@`, con una sesión abierta, §12.1): en **Punto de venta** elija a *Lucía Morales Ejemplo* y agregue productos: el ticket muestra **Ahorro socio (5 %)**. Una venta con descuento por segmento no admite ningún otro descuento («No admite otro descuento.»). La venta a crédito de un *Socio* en caja cuenta en la sesión de esa cajera.

### 16b.5 Descuentos por segmento (gerente de finanzas)
Como `finanzas@`: **Cuentas por cobrar → Descuentos por segmento**. Una fila por segmento (**Segmento**, **Tasa del segmento (%)**: *Socio*, *Empleado*, *Institucional*) con su historial. Las tasas de la semilla son *Socio* 5 %, *Empleado* 0 e *Institucional* 0; la carga subió las otras dos a 10 % y 3 %. "El descuento de cada segmento se aplica a las próximas facturas; una venta ya emitida conserva el que tenía." El precio de tienda de las listas usa la más alta de *Socio* y *Empleado*. Solo `finanzas@` y `admin@` cambian una tasa; déjelas como se cargaron.

### 16b.3 Un precio fuera de la lista: la cofirma del supervisor
1. Como `ventas@`: **Nueva factura** (§10.1), una línea `AB-001` × `24`; cambie **Precio unitario (IVA incluido)** de Q4.00 a `3.75`. La línea dice "Precio de lista Q 4.00: requiere autorización del supervisor".
2. **Emitir factura** → el diálogo **Autorización del supervisor** («El supervisor escribe su correo, su contraseña y el motivo. La contraseña no se guarda en esta pantalla.») con la línea («Línea 1 · AB-001 …: Q 3.75 (lista Q 4.00)»). El supervisor, `supervisor@` (o `finanzas@`), escribe el **Correo del supervisor**, su propia **Contraseña** (la contraseña de demostración, §1.2) y el **Motivo** `Cliente frecuente, pedido grande` → **Autorizar**. Entonces la venta se emite como en §10.1, y su página muestra "Autorizado por … el …: …".
3. Un **Descuento (Q)** manual sobre la venta pide lo mismo, una vez para toda la venta. En el mostrador, **Cambiar precio de …** en una línea del ticket abre el mismo diálogo con **Precio nuevo (con IVA)**.
4. Como `finanzas@` (o `supervisor@`, `comercial@`, `auditor@`, `admin@`): **Ventas y Facturación → Cambios de precio** lista cada línea vendida fuera de su precio de lista y cada descuento manual: **Factura**, **Precio de lista**, **Vendido a**, **Vendedor**, **Autorizó**, **Motivo**; filtros **Sucursal**, **Tipo** (*Precio de línea*, *Descuento manual*), **Desde**, **Hasta**. Después de la carga está vacía ("Sin cambios de precio") hasta que usted haga el paso 2.

**Los controles:** el vendedor no puede autorizar su propio precio, aunque tenga el permiso; la cofirma vale solo para esa línea, esos valores y esa venta; las contraseñas incorrectas repetidas bloquean el par por algunos minutos ("Demasiados intentos fallidos con este supervisor desde su usuario…"), y estos límites son propios de la cofirma: nunca afectan el inicio de sesión del supervisor. Cada intento queda en la bitácora de auditoría.

---

## 16c. Activos fijos (corte 19a; escrito desde el código)

**Decir:** "Los activos fijos que la empresa ya poseía se cargan una sola vez, con la depreciación que ya acumulan, y el registro se coteja con el libro mayor en cualquier fecha. La depreciación de cada mes contabiliza una partida, y un traslado, una baja o una venta mueve o retira el activo con su propia autorización."

**Dónde:** **Menú lateral → Activos Fijos → Maestro de activos fijos | Existencias por ubicación | Libro de activos fijos**. `contador@` y `admin@` cargan, cambian y anulan; `finanzas@`, `logistica@` y `auditor@` leen.

1. Como `contador@`: **Maestro de activos fijos**. La tarjeta **Parámetros de depreciación** lista las 9 clases (*Inmuebles* 5 %, *Mobiliario y equipo* 20 %, *Equipo de computación* 33.33 %, *Herramientas* 25 %, *Vehículos* 20 %, …) con **Tasa anual**, **Cuenta de activo**, **Cuenta de depreciación acumulada** y **Cuenta de gasto por depreciación** («…provisionales hasta que el contador las confirme; no se cambian desde aquí.»). Debajo, los 3 activos con **Costo capitalizado**, **Depreciación acumulada** y **Valor en libros**; filtros por clase y **Activos / Anulados / Todos**.
2. **Existencias por ubicación**: los mismos activos por sucursal y centro de costo (el pick-up y el servidor en 0101, los escritorios en 0201).
3. Abra `AF-2026-000001` *Pick-up Toyota Hilux 2023*: **Datos**, **Valores** (costo Q285,000.00, acumulada Q156,750.00), **Cuentas de su clase**, origen *Carga inicial* y **Depreciación mensual** (una línea por mes de enero a octubre, generada por los datos de la demostración antes de que esos meses se cerraran; la cifra acumulada crece con ellas). **Editar** cambia la descripción, la serie y el custodio y, mientras nada se haya depreciado (nunca, en los tres activos sembrados desde el slice 13b: su depreciación desde enero los congela), la clase, la tasa (nunca por encima de la de su clase), los montos y los meses; nunca el código, la sucursal ni el centro de costo (un traslado no está construido). **Editar** el costo o la clase de un activo sembrado hace que el libro difiera del libro mayor: cambie solo su custodio.
4. **Libro de activos fijos**: **Fecha** hoy. Por clase, los activos y «Subtotal de la clase», luego **Según contabilidad** y **Diferencia**: *Vehículos*, *Equipo de computación* y *Mobiliario y equipo* dicen **Cuadra** (la partida de apertura lleva los mismos Q345,500.00 y Q181,447.86). **Descargar CSV**.
5. **Carga inicial** (`contador@`, `admin@`): **Descargar plantilla** → llene el CSV (una fila por activo: clase, descripcion, fecha_adquisicion, costo, depreciacion_acumulada, depreciado_hasta, mes_inicio, sucursal, centro_costo, …) → **Archivo CSV** → la vista previa «Vista previa de la carga» marca cada fila como *Lista* o con su problema → **Cargar** ("Se cargaron N activos."). **No contabiliza ninguna partida**: el libro mayor recibe los saldos iniciales mediante la partida de apertura. Por eso un activo de prueba cargado hace que el libro diga **Difiere** para su clase.
6. **Anular** en un activo cargado por error (**Motivo de la anulación**): "El activo sale del maestro, del libro y de la depreciación." No se puede deshacer. Úselo en el activo de prueba del paso 5 (el libro vuelve entonces a decir **Cuadra**), **nunca en los tres sembrados**, o el libro diferirá del libro mayor durante el resto de la demostración.

**Mostrar la vista de una persona:** como `logistica@` el libro no tiene el lado contable: "La comparación con los saldos contables requiere el permiso de consultar reportes."

**No construido:** un activo comprado mediante una factura de proveedor, traslados, bajas y ventas de activos (§20).

---

## 16d. El banco de trabajo de precios (T-PRICE; escrito desde el código, no ensayado)

**Decir:** "Los precios ya no se digitan uno por uno. El gerente de finanzas pide un margen sobre el costo, el costo promedio de la sucursal o la última compra neta, y ve el precio que resulta. Un color dice de un vistazo qué artículos se venden por debajo del margen que la empresa quiere. Se puede cambiar el precio de toda una familia a la vez, con un solo motivo y un número para el cambio, todo o nada. Y la misma pantalla responde qué familias y qué artículos dejan el dinero."

**Dónde:** **Fijación de precios**, la misma página del §16b, ahora con ocho pestañas: **Lista de venta**, **Márgenes de venta**, **Historial de cambios**, **Modificar precios** (para fijar precios: `finanzas@`, `admin@`), **Semáforo de márgenes**, **Márgenes por familia** y **Rentabilidad ABC** (con reportes: `contador@`, `finanzas@`, `auditor@`, `admin@`) y **Cédula de fijación**. En el menú lateral, *Modificar precios* y *Rentabilidad ABC* abren sus pestañas.

### 16d.1 Un precio a partir de un margen (gerente de finanzas)
1. Como `finanzas@`: **Lista de venta**, sucursal `0101`. Cada bien muestra su **Semáforo** (rojo, amarillo, verde) por su margen público sobre el costo promedio de la sucursal, y su última compra neta.
2. **Fijar precio** en una fila → **Cómo fijar el precio**: *Calcular con un margen sobre el costo*; **Costo base**: *Costo promedio de la sucursal* o *Última compra neta*; **Margen objetivo (%)** `30` → el diálogo muestra "Precio con IVA que resulta: Q …". **Motivo del cambio** → **Guardar**. Un producto que nunca se compró no tiene última compra: el diálogo lo dice y el precio se digita. El historial guarda el método, el margen y el costo que usó.
3. **Precios por volumen** ofrece el mismo margen para el precio base.

### 16d.2 El semáforo de márgenes
**Semáforo de márgenes**: la regla de la empresa y una por clase, familia o subfamilia (*Regla propia*, *Regla de la empresa* o *Regla predeterminada (20 % / 30 %)*). **Editar regla** → **Inicio del amarillo (%)**, **Inicio del verde (%)** y un motivo; **Usar regla superior** quita la regla propia de un nodo. Cada cambio queda en **Cambios de las reglas**.

### 16d.3 Cambiar muchos precios a la vez
1. Como `finanzas@`: **Modificar precios**. **Lista**: *Precio base (todas las sucursales sin precio propio)* o una sucursal; **Clase, familia o subfamilia**, o una búsqueda; el método (un precio digitado o un margen sobre un costo base) → **Ver propuesta**: cada artículo con **Precio actual**, **Precio nuevo**, **Ganancia por unidad** y **Margen**; una línea sin el costo base dice *Sin ese costo base* y queda fuera.
2. Marque las líneas, escriba el motivo → **Publicar precios (n)** → "Lote MP-2026-00000N publicado: n precios cambiados." Hasta 500 artículos, todo o nada; una línea cuyo precio de asociado queda bajo el costo promedio pide **Confirmo publicar los precios bajo el costo**. Las líneas del lote entran al **Historial de cambios** con su número.
3. **Después de la carga:** `scripts/demo-data.py` publica un lote en Escuintla (0201): 30 % sobre la última compra neta de los bienes de Abarrotes que se compraron y cuyo precio cambia (su número está en el resumen del script).

### 16d.4 Los reportes y la cédula de fijación
- **Márgenes por familia** (`contador@` o `finanzas@`): las ventas vigentes del rango por familia, con **Ventas netas**, **Costo**, **Ganancia** y **Margen**; los bienes de una clase sin familia y los que no tienen familia tienen sus propias filas. Un **Margen objetivo (%)** muestra las ventas que la familia habría necesitado con él; **Revisar artículos** abre *Modificar precios* sobre esa familia. **Descargar CSV**, **Imprimir**.
- **Rentabilidad ABC**: **Agrupar por** *Artículo*, *Clase*, *Familia*, *Línea de negocio* o *Proveedor principal* (este último con acceso a proveedores); la ganancia de cada grupo, su **Participación** y **Acumulado**, y su **Clase ABC** (A, B, C, *Pérdida*, *Sin aporte*, *Sin costo*). El aviso *Sin notas de crédito* es cierto: las notas de crédito y débito no se reparten hasta que se construyan.
- **Cédula de fijación**: digite los gastos fijos del período, el costo variable por unidad y un precio → las unidades y las ventas que cubren los gastos fijos. No se guarda nada; imprímala.

### 16d.5 La caja cuando cambia un precio de lista
En el punto de venta (§12.1), si el gerente de finanzas cambia un precio de lista mientras un ticket está abierto, **Emitir factura** se rechaza una vez; la caja lee de nuevo todo el ticket con los precios de hoy y dice "El precio de lista cambió. Revise el nuevo total antes de cobrar. Total anterior: Q …; nuevo total: Q …". El siguiente **Emitir factura** pregunta «¿Cobrar el nuevo total?» → **Cobrar nuevo total**. Una línea con la cofirma de un supervisor conserva su precio.

### 16d.6 Las líneas de una partida agrupadas por cuenta
En la página de cualquier partida (§5), **Agrupar por cuenta** suma las líneas de la misma cuenta, lado, dimensiones y socio ("n líneas agrupadas"), en pantalla y en la impresión. Las líneas guardadas no cambian; desactívelo para ver cada una.

### 16d.7 La empresa de práctica
**Empresa de práctica** es una cuarta empresa de demostración para practicar la caja y los precios lejos de los libros reales: los ocho productos de la primera empresa con sus existencias y precios, sus sucursales y su catálogo, y su propia gente: `cajero4@` (cajera), `supervisor4@` (cofirma un precio fuera de lista) y `precios4@` (fija precios), con la misma contraseña (§1.2). Después de la carga tiene una venta de contado de `cajero4@` en 0101 en una sesión abierta (§1.3). Nada de lo que se haga ahí toca Empresa Demo. Una empresa de práctica en producción se crea al arrancar, no con estas semillas.

---

## 17. Libros, estados financieros y reportes (Reportería)

**Decir:** "Todo se lee de las partidas contabilizadas, así que los reportes siempre concuerdan con el libro diario. Las partidas anuladas y sus reversiones aparecen ambas, de modo que los libros siguen netos a cero. Los estados financieros se marcan *Preliminar* hasta que el contador los revise."

**Dónde:** **Menú lateral → Reportería** (los estados financieros también están bajo **Finanzas y Contabilidad**), como `contador@`, `finanzas@`, `tesoreria@` o `auditor@` (o `admin@`). Reportería lista, entre otras, *Libro diario, Mayor general, Libro de compras, Libro de ventas, Balance general, Estado de resultados, Balance de comprobación, Resultado por región, Resultado por línea de negocio* (*Presupuestos* y *Presupuesto y ejecución*, §17b, están desde ADR-0028 en su propio grupo, **Presupuestos**); el estado de patrimonio (*Cambios en el patrimonio*) está solo bajo Finanzas y Contabilidad, **Junta directiva** bajo Dashboards y **Centro de control** bajo Auditoría y Control. Dos entradas abren páginas con otro título: *Balance de comprobación* abre «Balanza de comprobación» y *Mayor general* abre «Libro mayor». Los libros y estados impresos llevan la razón social y el NIT de la empresa en el encabezado (§19b). Los filtros viven en la URL, así que puede guardar una vista como marcador. La mayoría de los reportes tienen **Descargar CSV** e **Imprimir**; **Junta directiva** y **Centro de control** solo tienen **Imprimir**.

| Entrada | Uso en la demostración |
|---|---|
| **Balance de comprobación** (página «Balanza de comprobación») | **Período** *Del año a la fecha* (el predeterminado: **Desde** 01/01/2026, **Hasta** hoy), **Nivel** 4. Los totales de debe y haber son iguales; si no cuadraran, la pantalla lo advertiría. **Período** también ofrece *Este mes* y cada mes del año, y las dos fechas admiten cualquier día de un mismo año (un rango de dos años se rechaza en la pantalla) |
| **Libro diario** | **Desde** el primero del mes pasado: cada partida con sus líneas y "Sumas iguales"; etiquetas *Anulada* y *Reversión de …* |
| **Mayor general** (página «Libro mayor») | **Alcance** *Una cuenta*, **Cuenta** `111020101` (Banco Industrial): saldo inicial, cada movimiento con un enlace a su partida, saldo acumulado (positivo = debe). Luego **Alcance** *Rango de cuentas*, **Desde el código** `111`, **Hasta el código** `112`: un bloque por cada cuenta de caja y bancos, cada uno con «Saldo anterior», sus líneas y «Totales · saldo final» (un bloque cortado por una página continúa como «(continuación) · saldo trasladado»; **Cargar más** para la página siguiente). Un código de agrupación incluye sus subcuentas. *Todas las cuentas* da el libro mayor completo; para un rango largo use **Descargar CSV** (la impresión rechaza un libro mayor demasiado grande y pide acotar las fechas o los códigos) |
| **Estado de resultados** | Ingresos, costos y gastos del período; marcado **Preliminar**. El ISR no se calcula. **Comparar con** muestra por defecto los mismos meses de un año antes, que dicen «Sin datos» en la demostración (nada se contabilizó en 2025); elija *Otro período* y, por ejemplo, **Desde el mes** *Enero* a **Hasta el mes** *Junio* con el estado en *Julio* a *Noviembre*: las columnas Comparativo, Variación y Var. % (vacía sobre una base cero). *Sin comparativo* las quita |
| **Balance general** | **Al cierre de** el mes actual: activos frente a pasivos más patrimonio, con una advertencia si difieren. **Comparar con** por defecto es diciembre del año anterior («Sin datos» en la demostración); *Otro mes*, p. ej. *Junio*, muestra cada línea en ambos cortes con su variación |
| **Cambios en el patrimonio** (Finanzas y Contabilidad; página «Estado de cambios en el patrimonio») | Patrimonio inicial, movimientos, resultado, patrimonio final |
| **Libro de compras** | El mes predeterminado es el actual y puede estar vacío ("Sin compras en el período."): elija **Noviembre** para ver el historial. Columnas: Fecha, Tipo Doc., Serie, Número, Interno, NIT, Proveedor, No genera crédito, Peq. contrib., Compras, Servicios, IVA, Total; pie «TOTALES · n DOCUMENTOS». Las facturas registradas antes de que existiera el tipo de DTE llevarían un asterisco "Tipo de DTE inferido"; ninguna lo tiene en los datos de la demostración. Una factura que espera sus diferencias no está en el libro hasta que se contabiliza |
| **Libro de ventas** | Véase §10.4 |
| **Resultado por región** y **Resultado por línea de negocio** | Filtros **Dimensión**, **Año**, **Desde el mes**, **Hasta el mes**. El gráfico «Resultado por región» (barras del resultado de cada fila; **Ver tabla**) y la tabla (Ingresos, % participación, Costos, Gastos, Financieros, Resultado, **Sin asignar**, GRAN TOTAL). El historial se divide por región (Metropolitana cerca de 47 %, Sur cerca de 29 %, Occidente cerca de 14 %, el resto Nororiente) y por línea de negocio (Abarrotes, Mensajería, Transporte). Las vistas por sucursal, centro de costo y proyecto se alcanzan desde el selector **Dimensión**. Los gastos sin región caen en **Sin asignar**; no hay proyectos hasta que usted cree uno (§4) |
| **Junta directiva** (Dashboards) | Véase §18 |
| **Centro de control** (Auditoría y Control) | Véase §18 |

Cifras para señalar (a la fecha de la carga): los saldos y el resultado del §1.3 (filas *Saldos* y *Resultados a la fecha*); Socios incluye el valor neto de los activos fijos de la partida de apertura. Las cuentas de los activos fijos (`121010102`, `121010103`, `121010108` y su depreciación acumulada) concuerdan con el libro de activos (§16c).

---

## 17b. Presupuestos (slice 18c; escrito desde el código, no ensayado)

**Decir:** "El presupuesto es un monto anual por cuenta de ingreso, costo o gasto, con sus doce meses. Se lleva en versiones: el contador prepara una, otra persona la aprueba, y un cambio es una versión nueva que la reemplaza solo una vez aprobada. La primera versión aprobada sigue visible como la original."

**Dónde:** **Menú lateral → Presupuestos → Presupuestos** (`budget.read`: `contador@`, `finanzas@`, `auditor@`, `admin@`).

1. Como `finanzas@`: **Por atender → Presupuestos por aprobar** abre **Presupuestos** en 2026 con el filtro *En aprobación*. El encabezado dice **Vigente: Versión 1**; la lista muestra *Versión 2 · En aprobación · Basada en Versión 1 · Mayor demanda de mensajería en diciembre*.
2. Abra la *Versión 2*: la cuadrícula por sección (*Ventas netas*, *Costo de ventas*, *Gastos de operación*), **Anual**, **Ene … Dic** y **Original anual** (el de la versión 1). `411020105` dice Q110,000.00 frente a Q100,000.00, con diciembre llevando los Q10,000.00. Los meses cuyo período está cerrado mostrarían un candado y conservarían el monto de la versión 1 (BR-REP-018).
3. **Aprobar** → confirme: la *Versión 2* queda *Aprobada* y **Vigente**; la *Versión 1* dice *Reemplazada* y sigue siendo la **Original**.
4. Separación de funciones: como `admin@` (que tiene `budget.prepare` y `budget.approve`) abra una modificación nueva (**Modificar presupuesto**, con un motivo), cambie un mes abierto, **Guardar**, **Enviar a aprobación**: **Aprobar** y **Rechazar** aparecen deshabilitados con *Usted envió esta versión…*. Como `finanzas@` la misma versión puede aprobarse. (`contador@` no tiene `budget.approve`, así que no ve ningún botón de decisión.)
5. Resguardos en la cuadrícula: digite un mes de modo que los doce ya no sumen **Anual** y **Guardar**: la línea se marca (*Los meses suman Q… y el monto anual es Q…*) y no se guarda nada. **Repartir en partes iguales** lo corrige (diciembre toma el resto).
6. La ficha de la cuenta: **Finanzas y Contabilidad → Plan de cuentas**, cuenta `411020105`: *Presupuesto anual 2026: Q… (versión n)* y **Ver en Presupuestos**. Solo lectura: el monto cambia únicamente mediante una versión.

**CSV e impresión:** la página de la versión tiene **Descargar CSV** e **Imprimir** como cualquier reporte.

### Presupuesto contra ejecución (slice 18d; escrito desde el código, no ensayado)

**Decir:** "El presupuesto aprobado se compara con los libros cuenta por cuenta y mes por mes, en las propias secciones del estado de resultados, de modo que los totales coinciden con el estado al centavo."

**Dónde:** **Menú lateral → Presupuestos → Presupuesto y ejecución** (`budget.read` y `report.read`: `contador@`, `finanzas@`, `auditor@`, `admin@`; `tesoreria@` lee los libros pero no el presupuesto, así que la entrada no aparece).

1. La página se abre en 2026, de enero al mes actual, con la etiqueta *Preliminar*: *Versión n en vigor, aprobada el …* y, una vez que el paso 3 del §17b aprobó la versión 2, *Original: versión 1* con la columna **Original** junto a **Presupuesto**. Antes de esa aprobación solo está en vigor la versión 1 y la columna no se muestra.
2. La tabla por sección (*Ventas netas*, *Costo de ventas*, *Gastos de operación*, *Otros ingresos*, *Partidas financieras*): cada cuenta presupuestada, luego *Sin presupuesto* en cursiva (lo real de las cuentas de la sección sin línea), el total de la sección, y **Resultado** al pie. **Variación** es lo real menos el presupuesto, **Var. %** su proporción del presupuesto, y **Evaluación** dice *A favor* o *En contra* (un ingreso igual o superior a su presupuesto, un costo o gasto igual o inferior).
3. **Ver meses** en `411020105` abre sus meses desde la misma respuesta; diciembre lleva los Q10,000.00 de la versión 2 frente a la doceava parte de la versión 1.
4. Cambie los meses (por ejemplo *Desde* Diciembre, *Hasta* Diciembre): la URL los conserva (`?anio=2026&de=12&a=12`). **Descargar CSV** e **Imprimir** (el encabezado nombra la empresa, el año y *PRELIMINAR*).
5. **Junta directiva** (como `finanzas@`): la tarjeta **Presupuesto de ventas netas** junto a *Ventas netas*, *Resultado operativo* y *Margen operativo*: *Presupuesto anual*, *Ejecución* (las ventas netas del año sobre el monto anual), *Ventas netas reales*, *Presupuesto a {mes}* y *Variación a {mes}* con *A favor* o *En contra*, y *Original* mientras una modificación está en vigor; elija un mes en **Período** y la tarjeta muestra solo el presupuesto de ese mes frente a las ventas netas de ese mes (*Presupuesto del mes*). Ventas netas en ambos lados: los otros ingresos no cuentan en ninguno. Como `tesoreria@` la tarjeta no está.
6. **Inicio ejecutivo** y **Junta directiva**, la tarjeta *Ventas y resultado por mes*: junto a las ventas netas de cada mes una columna con contorno de las ventas netas presupuestadas, y una línea punteada del resultado presupuestado junto a la línea del resultado; **Ver tabla** agrega *Presupuesto ventas* y *Presupuesto resultado*. Un mes cortado por la fecha sigue mostrando el presupuesto de todo su mes. Como `tesoreria@` la tarjeta dibuja solo lo real.

---

## 17c. El estado de flujo de efectivo y su mapa (slice 18e; escrito desde el código, no ensayado)

**Decir:** "¿De dónde vino el efectivo y adónde fue, mes por mes? El efectivo es Caja y bancos, toda cuenta bajo 111. Cada movimiento se clasifica por la cuenta del otro lado de la partida: esa cuenta toma un rubro, y el rubro pertenece a una actividad (operación, inversión, financiamiento). Una transferencia entre dos cuentas de efectivo se deja fuera, una partida de apertura se muestra aparte, y lo que ningún rubro cubre también se muestra aparte, de modo que nada se oculta. El mapa es provisional: el contador lo revisa con a-67."

**Dónde:** **Menú lateral → Reportería → Flujo de efectivo** (`report.read`: `contador@`, `finanzas@`, `tesoreria@`, `auditor@`, `admin@`), y **Tesorería → Rubros de flujo de caja** (los mismos lectores; `contador@`, `finanzas@` y `admin@` también lo cambian, `cash_flow_map.update`). Las empresas de demostración vienen con los rubros de V231 y un mapa predeterminado de los grupos del V41 (`db/seeds/150_demo_cash_flow_map.sql`).

1. **Flujo de efectivo** se abre en 2026, de enero al mes actual, con la etiqueta *Preliminar* y la verificación *Cuadra con Caja y bancos* (el saldo inicial más el cambio del mes es igual al saldo de los libros, que la balanza de comprobación y *Caja y bancos* de Inicio muestran al centavo). Una columna por mes y una para el rango: *Efectivo al inicio*, las tres actividades con sus rubros, *Sin clasificar* y *Saldos de apertura* cuando tienen efectivo, *Aumento (disminución) del efectivo* y *Efectivo al final*. Con la carga del 2026-12-10 el rango de enero a diciembre cierra en **Q117,680.53** (Caja Tienda, Banco Industrial y BAC), operación neta Q32,680.53 junto a los Q85,000.00 de la partida de apertura (*Saldos de apertura*), y *Sin clasificar* mueve Q213,312.00 de entrada y lo mismo de salida, neto cero (las partidas resumen del historial), así que la verificación aparece.
2. **Entradas y salidas** agrega bajo cada rubro lo que entró y lo que salió, de modo que un pago con retención se ve bruto por línea (el rubro del proveedor de salida, el rubro del impuesto de entrada).
3. Haga clic en una cifra (la celda de un mes de una actividad, un rubro, *Sin clasificar* o *Saldos de apertura*): el **panel lateral** lista las partidas del mes que la sustentan, cada una con su monto en efectivo y sus líneas de contrapartida (las que aclaran la cifra, las demás en gris), los totales de la cifra, **Solo entradas** y **Solo salidas**, **Cargar más** pasadas cincuenta partidas y **Descargar CSV**. El número de la partida abre la partida para quien puede leer el diario. *Escape* cierra el panel.
4. **Sin clasificar**: cuando el efectivo cae en ningún rubro el aviso amarillo dice cuánto y **Abrir el mapa de rubros** abre el mapa en las cuentas que no tienen ninguno. El mapa predeterminado deja fuera algunos grupos a propósito (por ejemplo *Inventarios*, 113), para que el contador decida.
5. **Rubros de flujo de caja**, pestaña **Mapa de cuentas**: el plan de cuentas como árbol, cada cuenta con su propio rubro, el que toma de su grupo en gris (*de 113*), *Sin clasificar* en las cuentas de movimiento que no tienen ninguno, y *Efectivo* en el grupo 111, que no toma ninguno. Como `contador@`: busque `113`, **Asignar rubro** en *Inventarios*, elija *Otros compromisos*: sus subcuentas lo toman. **Quitar** lo devuelve. Los filtros **Con rubro propio** y **Sin clasificar** y **Desplegar todo** ayudan en todo el plan de cuentas.
6. Pestaña **Rubros**: el catálogo con cuántas cuentas tiene cada uno; **Nuevo rubro** (un código de mayúsculas, dígitos y guion bajo que nunca cambia, un nombre, una actividad) y **Editar** (renombrar, pasar a otra actividad, desactivar: un rubro inactivo conserva sus cuentas y no toma ninguna nueva). Un cambio del mapa o de la actividad de un rubro recalcula todos los estados, meses pasados incluidos, porque nada se guarda.
7. **Descargar CSV** e **Imprimir** en el estado: la impresión es horizontal, con la empresa, el rango y *PRELIMINAR*. Como `auditor@` o `tesoreria@` el mapa es de solo lectura: sin botones.

**Límites conocidos (dígalos primero):** un pago mediante cuentas por pagar se lee como de operación aun cuando la factura compró un activo fijo (la contrapartida es la cuenta del proveedor); la clasificación espera las respuestas del contador (a-67); la planificación «Flujo de caja histórico y proyectado» de Tesorería es otra pantalla (slice 14g), todavía *Próximamente*.

---

## 18. Dashboards: Inicio, Junta directiva, Centro de control

**Decir:** "La primera pantalla responde 'qué me está esperando' y 'cómo va la empresa'. Cada número se lee de los mismos libros, solo lo ven las personas que pueden ver ese número, y una etiqueta amarilla *Preliminar* recuerda que el contador no ha cerrado el período."

**Hacer** (como `admin@`; la tabla de perfiles de abajo dice quién ve qué)
1. **Inicio**: la tarjeta **Por atender** (una línea solo cuando su cantidad es mayor que cero, cada una un enlace a su pantalla; "{n} esperan a otra persona" cuando la segregación de funciones le impide atender algunos elementos; desde el 2026-12-07 también las facturas de proveedor por autorizar y las revisiones de órdenes, §1.3); **Resultado del período** (a la fecha de la carga: Ventas netas Q521,038.22, Resultado Q58,594.55, Margen bruto 42.65 %, Margen neto 11.25 %, ambos marcados como saludables); el gráfico **Ventas y resultado por mes** (de enero al mes actual, "dic*" cuando el mes está cortado); **Resultado por línea de negocio** (el nombre de cada línea abre la matriz; Corporativo lleva los gastos de administración); **Saldos** (Cuentas por cobrar y Cuentas por pagar, cada uno con su propio permiso); **Ver también** con los otros cuatro tableros. Desde el slice 18b el filtro **Ejercicio** y **Período** (todo el año o un mes, `?anio=`, `?mes=`) encabeza cada tablero y las pestañas lo arrastran; Liquidez, Caja y bancos e Inventario valorizado pasaron a **Gerencia** y **Panel de control**.
2. **Dashboards → Junta directiva**: las tarjetas, «Desempeño por línea de negocio», «Comparación de años» (ventas netas y resultado operativo), el gráfico mensual y **«Ventas netas por región»** (tabla y barras ordenadas). **Imprimir / PDF** en el marco la imprime en horizontal. Las otras pestañas del marco: **Panel de control** (ventas netas, cuentas por cobrar, inventario, efectivo, actividad por línea, la tabla mes a mes y «Control operativo»), **Gerencia** (razones con su lectura, efectivo, resultado antes de impuestos, posición) y **Rentabilidad por línea de negocio** (la matriz de 13 filas por línea, con **Descargar CSV**).
3. **Auditoría y Control → Centro de control**: «Períodos 2026» (de enero a octubre *Cerrado*, noviembre y diciembre *Abierto*, cada mes abierto con cuántos elementos retienen su cierre desde el slice 13a: al menos los tres activos que esperan su depreciación y la conciliación de BI (§5.4), y en diciembre además el cierre de caja en espera de revisión, `CAJ-2026-000002` (§12.2), y las dos facturas de proveedor que esperan su orden, `CMP-2026-000014` y `CMP-2026-000015` (§8.1b)), «Verificación semanal de saldos» y «Documentos en espera» (ventas por estado FEL, cierres de caja, estados de cuenta bancarios abiertos, alertas de DTE y aprobaciones por asunto, entre ellas «Facturas de proveedor por autorizar» y «Revisiones de órdenes de compra por aprobar»).
4. **Mostrar la vista de una persona:** inicie sesión como `compras@`: solo el mosaico **Cuentas por pagar** y el inventario bajo; como `cajero@`: solo **Cuentas por cobrar**; como `tesoreria@`: lo mismo que `contador@` menos Inventario valorizado.

**Partes de Inicio ejecutivo por perfil** (desde el slice 18b: Resultado del período y Resultado por línea de negocio con `report.read`; Cuentas por cobrar con `sale.read`; Cuentas por pagar con `supplier_invoice.read`)

| Perfil | Partes mostradas |
|---|---|
| `ADMIN`, `FIN_GER`, `AUDITOR`, `CONTADOR`, `TESORERIA` | Resultado del período, Resultado por línea de negocio, Cuentas por cobrar y Cuentas por pagar |
| `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER` | solo Cuentas por pagar |
| `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CAJERO` | solo Cuentas por cobrar |

**Resultado esperado:** las cifras se mueven conforme usted hace los actos: después de §8.1 y §8.1b las cuentas por pagar suben (Q12,000.00 por la OC 2, Q1,260.00 por `CMP-2026-000014`, Q640.00 por `CMP-2026-000015`), después de §8.4 bajan; después de §12.2 la línea de revisión de caja desaparece y las retenciones de diciembre bajan en uno, y así con cada factura de §8.1b que se contabiliza o se descarta (un DTE en espera de §15 suma una); después de §14 la cantidad de estados de cuenta bancarios abiertos es cero.

---

## 19. Usuarios, perfiles y la bitácora de auditoría

**Decir:** "Quién puede hacer qué es un perfil con permisos detallados. La bitácora de auditoría solo se agrega, nunca se modifica: registra quién hizo qué y cuándo, con los valores anteriores y posteriores."

### 19.1 Invitar a un usuario (administrador)
Como `admin@`: **Menú lateral → Configuración → Usuarios y perfiles** → **Invitar usuario**.

| Campo | Tipo |
|---|---|
| Nombre completo* | `Ana Pérez` |
| Correo electrónico* | `ana.perez@example.test` |
| Perfil* | `CONTADOR` |

→ **Enviar invitación**. Aviso "Se envió la invitación a ana.perez@example.test." La lista la muestra como **Pendiente**.

Abra **http://localhost:18025** (Mailpit): el correo "Invitación a Empresa Demo, S.A." trae el enlace. Ábralo en una ventana privada: "Le damos la bienvenida a Empresa Demo, S.A." → elija una contraseña de al menos 10 caracteres (una frase sirve) dos veces → **Crear contraseña y entrar**. Ella ya inició sesión. El enlace funciona una sola vez y vence en 72 horas. Nadie, ni siquiera el administrador, establece nunca la contraseña de otra persona.

Otras acciones en una fila: **Editar** (nombre y perfil), **Reenviar invitación**, **Desactivar** (la persona queda fuera de sesión en esta empresa de inmediato). Usted no puede cambiar su propio perfil ni desactivarse, y la empresa debe conservar al menos un usuario activo que administre usuarios.

### 19.2 Perfiles
Pestaña **Perfiles y permisos**: una tarjeta por perfil (trece: ADMIN, COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, TESORERIA, FIN_GER, AUDITOR, VENTAS_AUX, VENTAS_REV, COM_GER, CAJERO, SUPERVISOR_TIENDA), la cantidad de usuarios y los permisos agrupados por recurso (p. ej. "Partidas: Ver, Contabilizar, Anular"). Solo lectura por decisión. Las otras pestañas de la página, **Planes de autorización** y **Segregación de funciones**, están en §19b.

### 19.3 Bitácora de auditoría
Como `admin@` o `auditor@`: **Menú lateral → Auditoría y Control → Bitácora de auditoría**. Filtre por **Severidad** (*Alerta y crítico*), **Desde / Hasta**, **Usuario**, **Evento**. Haga clic en una fila → **Evento de la bitácora** con **Qué cambió** (Campo / Antes / Después), dirección de red, navegador e id de traza. *Período cerrado* y *Período reabierto* son **Crítico**. **Ver historial del registro** sigue un registro a lo largo del tiempo. Leer la bitácora no queda registrado; exportarla sí (§19b).

### 19.4 Contraseña olvidada
Página de inicio de sesión → **¿Olvidó su contraseña?** → correo → **Enviar enlace**. La respuesta es siempre "Si el correo está registrado, le enviamos un enlace" (no revela si el correo existe); el enlace llega a Mailpit.

---

## 19b. La empresa, la exportación de la bitácora de auditoría y los planes de aprobación (corte 23a; escrito desde el código)

**Decir:** "La identidad legal de la empresa se guarda una sola vez, por el administrador, y cada libro impreso la lleva. El auditor puede sacar la bitácora de auditoría del sistema para una revisión externa, y puede leer, sin pedirle a nadie, qué aprobaciones necesita cada documento y qué le prohíbe el sistema a cada persona."

### 19b.1 El perfil de la empresa (solo administrador)
1. Como `admin@`: **Menú lateral → Configuración → Empresa** (la entrada solo está para `admin@`). «Datos de la empresa»: **Razón social** (*Empresa Demo, S.A.*), **Nombre comercial**, **NIT** (`10000011`, inventado), **Dirección fiscal**, **Correo para DTE** → **Guardar** ("Datos de la empresa guardados").
2. «Establecimientos FEL» («El código de cada establecimiento es el que SAT le asignó. Cada sucursal emite con uno de ellos.»): los establecimientos 1 y 2, cada uno con sus **Sucursales** (0101 y 0201). **Nuevo establecimiento** (**Código** de 1 a 999, fijo una vez creado, **Nombre**, **Dirección**, **Departamento**); **Editar**; **Inactivar** / **Reactivar**.
3. **Finanzas y Contabilidad → Dimensiones y centros de costo** → pestaña *Regiones y sucursales* → una sucursal: su **Establecimiento FEL** («El establecimiento con que la sucursal emite sus documentos FEL. Solo los activos.»), o *Sin establecimiento*.
4. Imprima cualquier libro (§17, **Imprimir**): el encabezado lleva la razón social y el NIT. Los CSV no cambian.

### 19b.2 Exportar la bitácora de auditoría (solo administrador)
Como `admin@`: **Auditoría y Control → Bitácora de auditoría** → fije **Desde** y **Hasta** (sin ambos: "Elija Desde y Hasta para exportar."; como máximo 366 días) y cualquier otro filtro → **Exportar CSV**. El archivo contiene los eventos que coinciden con los filtros, con lo que cambió cada uno. La exportación es en sí un evento ("Bitácora exportada"). `auditor@` lee la bitácora pero no tiene **Exportar CSV**.

### 19b.3 Los planes de aprobación (solo lectura)
Como `auditor@` (o `admin@`): **Configuración → Planes de autorización** (la página «Usuarios y perfiles»; `auditor@` ve solo sus dos pestañas).
- Pestaña **Planes de autorización** («Los pasos que el sistema exige antes de que un registro surta efecto, y quién puede dar cada uno.»): siete planes, *Proveedor: alta y cambios sensibles*, *Cliente: alta y cambios sensibles*, *Traslado entre sucursales*, *Orden de compra (total con IVA)*, *Revisión de una orden de compra aprobada (nuevo total con IVA)*, *Pago a proveedor* y *Factura de proveedor con diferencias contra su orden*, cada uno con sus tramos de monto, quién lo envía («Lo envía quien puede:») y quién valida y aprueba («Valida:», «Aprueba:»). El plan de la orden de compra muestra R3 (§7): hasta Q5,000.00 un paso, hasta Q25,000.00 un paso, por encima de Q25,000.00 dos.
- Pestaña **Segregación de funciones** («Lo que el sistema impide a cada persona en una aprobación, aunque tenga el permiso.»): por plan, "Quien lo envió no lo valida.", "Quien lo validó no lo aprueba.", …; y «En todo documento»: "Quien registró, emitió o preparó un documento, o contabilizó una partida manual, no lo anula." y "El administrador está sujeto a estas reglas como cualquier usuario."

Decir: "Estas pantallas describen las reglas que el servidor hace cumplir; no se ofrece editarlas."

### 19b.4 La Asociación Solidarista
Una tercera empresa de demostración, **Asociación Solidarista Demo**, con su propia gente: `admin3@`, `contador3@` y `auditor3@` (la misma contraseña, §1.2). Tiene el plan de cuentas V41, sus cuentas del sistema, los períodos de 2026 y el perfil de su empresa, y nada más (sin dimensiones, productos, socios ni cuentas bancarias): puede contabilizar partidas manuales y leer los libros, no comprar ni vender. Inicie sesión como `contador3@` para mostrar que los libros de una empresa son suyos; nada de Empresa Demo es visible. Crear una empresa desde la aplicación no está construido (§20).

---

## 20. Qué no prometer

Construido y demostrable: todo lo anterior. **Aún no construido**, así que no lo muestre ni lo sugiera:

- **Retención de IVA** y las demás retenciones (la retención de ISR en el pago está construida, §8.5), **notas de crédito** (de ventas o de compras), **recepción de mercadería**, adjuntos de cotizaciones.
- **Planilla**, integraciones con SAT/Banguat distintas de la importación del archivo de DTE recibidos, facturación de horas.
- **Activos fijos, el resto** (§16c está construido): sin **depreciación mensual** o su partida, sin activo registrado desde una factura de proveedor, sin **traslados**, **bajas** ni **venta** de un activo.
- **Precios:** listas de precios distintas de la pública (de sucursal) y las de tienda.
- **Cuentas bancarias en moneda extranjera**, **impresión de cheques** y el registro de cheques (los cheques de clientes devueltos sí están construidos).
- **Ajustes de inventario, conteos físicos, existencias iniciales desde la pantalla.**
- Las **cuentas del catálogo son provisionales**: qué cuentas y qué línea de negocio toma cada clase es la pregunta pendiente del contador (a-42); la demostración usa los valores del prototipo.
- **Un certificador FEL real**: cada venta usa el simulador; no se puede mostrar un rechazo ni una venta pendiente.
- **Editar perfiles** o **los planes de aprobación** (ambos de solo lectura), **crear una empresa** (la tercera empresa de demostración está sembrada), un cambio de empresa dentro de la aplicación, el **cálculo del ISR** en el estado de resultados (está marcado *Preliminar*).
- La **aprobación** de una venta por monto: los permisos existen, pero una venta no necesita aprobación (decisión del 2026-11-24); una venta a crédito por encima del límite se rechaza, no se escala.

---

## 21. Referencia rápida: dónde está cada cosa

El menú lateral tiene dieciséis grupos (los del prototipo V270, ADR-0028; nuestras pantallas sin entrada en V270 quedan al final del grupo más cercano); un grupo abre su panel con un clic y el cuadro de búsqueda sobre ellos encuentra una entrada por nombre. La entrada de una pantalla aún no construida aparecería en gris con *Próximamente*; hoy no hay ninguna. Los títulos de página conservan sus propios nombres (por ejemplo, la entrada *Operaciones de compra* abre la página *Órdenes de compra*).

| Usted quiere | Ruta en el menú lateral | Quién |
|---|---|---|
| Lo que espera por usted | Dashboards → Por atender | todos |
| El dashboard | Dashboards → Inicio ejecutivo | todos los que tienen algún permiso |
| Contabilizar una partida | Finanzas y Contabilidad → Partida de diario | `contador@`, `admin@` |
| Ver / anular partidas (también con una fecha de reversión posterior) | Finanzas y Contabilidad → Partidas | leer: `contador@`, `finanzas@`, `auditor@`; anular: `finanzas@`, `admin@` |
| Plan de cuentas, cuentas del sistema | Finanzas y Contabilidad → Plan de cuentas (botón *Cuentas del sistema*) | leer: la mayoría; editar: `admin@` |
| Cerrar / reabrir meses | Finanzas y Contabilidad → Períodos contables | `finanzas@`, `admin@` |
| Estados financieros, libros y reportes | Reportería y Finanzas y Contabilidad (*Balance de comprobación* abre «Balanza de comprobación», *Mayor general* «Libro mayor») | `contador@`, `finanzas@`, `tesoreria@`, `auditor@`, `admin@` |
| Junta directiva, centro de control | Dashboards → Junta directiva · Auditoría y Control → Centro de control | los mismos |
| Presupuestos (slice 18c) y su ejecución (slice 18d) | Presupuestos → Presupuestos, Presupuesto y ejecución; la tarjeta de la junta y el presupuesto de la tarjeta mensual | leen: `contador@`, `finanzas@`, `auditor@`, `admin@`; preparan: `contador@`, `admin@`; aprueban: `finanzas@`, `admin@` (nunca quien la envió) |
| Proveedores | Cuentas por pagar → Maestro de proveedores / Solicitudes y autorizaciones | solicita `compras@`; valida `revisor@`; aprueba `logistica@` |
| Clientes | Cuentas por cobrar → Maestro de clientes / Solicitudes y autorizaciones | solicita `ventas@`; valida `revisorventas@`; aprueba `comercial@` |
| Órdenes de compra | Compras → Operaciones de compra | prepara `compras@`; hasta Q5,000 `revisor@` (un paso); hasta Q25,000 `logistica@` (un paso); por encima, `revisor@` y luego `admin@`; cancelan `revisor@`, `logistica@`; revisión: propone `compras@`, aprueba como una orden de su total |
| Facturas de proveedor | Compras → Facturas de proveedor | registra y compara de nuevo `contador@`; autoriza o rechaza diferencias `logistica@`; anula `finanzas@` |
| Antigüedad de cuentas por pagar | Cuentas por pagar → Saldos y vencimientos | `contador@`, `finanzas@`, `tesoreria@`, `auditor@` |
| Pagos a proveedores | Cuentas por pagar → Pagos a proveedores | prepara `tesoreria@`; aprueba y anula `finanzas@` |
| Retenciones ISR, Pagos a SAT | Cuentas por pagar → Retenciones ISR, Pagos a SAT | leen `payment.read`; constancia `contador@`; prepara `tesoreria@`; aprueba y anula `finanzas@` |
| Ventas | Ventas y Facturación → Facturación y ventas | emiten `ventas@`, `contador@`, `cajero@`; cofirman un precio o un descuento `supervisor@`, `finanzas@`; anula `finanzas@` |
| Cambios de precio en la venta | Ventas y Facturación → Cambios de precio | `finanzas@`, `supervisor@`, `comercial@`, `auditor@`, `admin@` |
| Cotizaciones | Ventas y Facturación → Cotizaciones | crean, cambian, cancelan y convierten `ventas@`, `contador@`; leen los perfiles de ventas |
| Antigüedad de cuentas por cobrar | Cuentas por cobrar → Saldos y vencimientos | perfiles de ventas, `contador@`, `tesoreria@`, `finanzas@`, `auditor@` |
| Estados de cuenta | **Estado de cuenta** en una fila de antigüedad o en la página del socio | clientes `sale.read` + `receipt.read`; proveedores `supplier_invoice.read` + `payment.read` (p. ej. `finanzas@`) |
| Cobros | Cuentas por cobrar → Cobros | registra `tesoreria@`; anula `finanzas@` |
| Mostrador y caja | Ventas y Facturación → Facturación tienda · POS / Caja / Sesiones de caja / Faltantes de cajeros | opera `cajero@`; revisan, y registran el reintegro de un cajero, `supervisor@`, `tesoreria@`, `contador@`, `admin@` |
| Cuentas bancarias | Tesorería y Bancos → Tesorería · Posición bancaria | administra `finanzas@` |
| Movimientos bancarios | Tesorería y Bancos → Movimientos bancarios | registra `tesoreria@`; anula `finanzas@` |
| Conciliación, liquidaciones de tarjeta | Tesorería y Bancos → Conciliación diaria / semanal / Liquidaciones de tarjetas | `tesoreria@`; reabre `finanzas@` |
| DTE recibidos | Finanzas y Contabilidad → Base única SAT/FEL | `contador@`, `admin@` |
| Productos, existencias, libro | Inventarios de mercadería → Artículos / Existencias / Libro de Inventarios | productos y fotos `logistica@` |
| Catálogo de artículos (clases, familias) | Inventarios de mercadería → Clases y familias | crean y editan nodos `logistica@`, `admin@`; las cuentas de una clase solo `admin@` |
| Traslados | Inventarios de mercadería → Traslados de mercadería | solicita `compras@`; autoriza `logistica@` |
| Ajustes de existencias | Inventarios de mercadería → Ajustes de inventario | solicita `compras@`; aprueban o rechazan `logistica@`, `finanzas@` (§16.7) |
| Precios | Fijación de precios → Modificar precios / Bitácora de precios / Lista de venta / Rentabilidad ABC (una página, ocho pestañas; §16b, §16d; los descuentos por segmento tienen su propia página bajo Cuentas por cobrar) | leer: quien lee productos (márgenes y semáforo: acceso a costos; márgenes por familia y ABC: también reportes); fijar precios, lotes, semáforo y las tasas por segmento `finanzas@`, `admin@` |
| Activos fijos | Activos Fijos → Maestro de activos fijos / Existencias por ubicación / Libro de activos fijos (botón *Carga inicial*) | leen `contador@`, `finanzas@`, `logistica@`, `auditor@`; cargan, editan, anulan `contador@`, `admin@`; el lado contable del libro requiere reportes |
| Dimensiones, numeración | Finanzas y Contabilidad → Dimensiones… · Configuración → Series de numeración | edita `admin@` |
| Usuarios y perfiles | Configuración → Usuarios y perfiles | `admin@` |
| Planes de aprobación, segregación de funciones | Configuración → Planes de autorización | leen `admin@`, `auditor@` |
| Perfil de la empresa, establecimientos FEL | Configuración → Empresa | `admin@` |
| Bitácora de auditoría | Auditoría y Control → Bitácora de auditoría | leen `admin@`, `auditor@`; **Exportar CSV** `admin@` |

## 22. Si algo sale mal

| Síntoma | Causa y solución |
|---|---|
| "Demasiados intentos fallidos desde esta red" | Cinco contraseñas incorrectas desde este equipo en 15 minutos. Espere 15 minutos |
| La página de inicio de sesión carga pero el inicio de sesión falla sin mensaje | La API no está corriendo en el puerto 8080; inícielo (§1.1) |
| Todos quedan sin sesión de repente | La API se reinició (las llaves de sesión de desarrollo se crean al arrancar). Inicie sesión de nuevo |
| "Sin acceso" en una pantalla | El perfil de ese usuario no tiene el permiso: inicie sesión como la persona indicada en §21 |
| Un botón de acción está deshabilitado con una nota | Segregación de funciones: otra persona debe hacer este paso |
| Un error de período al contabilizar | El mes está cerrado o el año no está abierto (§5.4) |
| Diciembre no cierra | Hay documentos que lo retienen: el cierre de caja de `CAJ-2026-000002` y las facturas de proveedor que esperan su orden (§5.4, §8.1b); el **Centro de control** los lista (§18) |
| Un producto nuevo muestra "Sin precio" | Los productos creados por `logistica@` empiezan sin precios (Q0.00): fíjelos como `finanzas@` en **Fijación de precios** (§16b) |
| Falta **Fijar precio**, **Exportar CSV**, **Empresa** o **Carga inicial** | El perfil no tiene el permiso: precios `finanzas@`/`admin@`; la exportación y la empresa `admin@`; la carga inicial `contador@`/`admin@` (§21) |
| La factura se rechaza por el límite de crédito | Los proveedores sembrados tienen un límite de Q25,000.00; use `OC-2026-000002` o suba el límite en la página del proveedor (lo que la devuelve a aprobación) |
| "Ya hay una factura registrada con esa autorización del DTE." | La autorización (UUID) ya se usó. Escriba una nueva (§8.1) |
| Una venta de contado dice que se requiere una sesión | El cajero no tiene una sesión abierta en esa sucursal (§12.1) |
| "No se puede cerrar la caja…" o el cierre queda en espera | Un faltante por encima del límite espera la revisión de otra persona (§12.2) |
| La importación del estado de cuenta dice que una línea está duplicada | La misma fecha, monto y referencia se importaron antes; elija **Omitir las ya importadas e importar las demás** |
| Falla el cierre de una conciliación | El **Saldo final según el banco** escrito no es el saldo inicial más las líneas ("falta o sobra una línea, o el saldo escrito no es el del banco"), una partida conciliada se anuló desde entonces, o una venta conciliada aún espera al certificador |
| El archivo de SAT muestra cada fila como *Excepción* | Los NIT de los proveedores no son los de la empresa: recargue los datos de demostración, o use el archivo que escribió el script |
| "La foto no se pudo enviar al almacenamiento. Intente de nuevo." | El almacén de archivos no está corriendo: `docker compose up -d storage` (puerto 19000), y vuelva a intentar |
| El correo nunca llega | Abra Mailpit en `http://localhost:18025`; no se envía nada hacia afuera |
| Faltan los archivos de `docs/demo/out/` (los dos CSV y `foto-ejemplo.png`) | Vuelva a correr el script sobre una base de datos nueva (§1.4); no están en el repositorio |
