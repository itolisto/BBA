# BBA CORE — Documento de Arquitectura Técnica

**Destinatario:** Dirección de Tecnología (CTO) y equipos de Arquitectura, Seguridad e Infraestructura
**Objeto:** Descripción de la tecnología, arquitectura, hospedaje, seguridad, escalabilidad y tolerancia a fallos de la plataforma BBA CORE
**Versión:** 1.41 · **Fecha:** 11 de diciembre de 2026 · **Clasificación:** Confidencial — uso interno y de cliente

---

## 1. Resumen ejecutivo

BBA CORE es una plataforma ERP empresarial **multi-inquilino (SaaS)** construida sobre una arquitectura de **tres capas desacopladas**: un frontend en **Angular** (aplicación de página única servida desde la red de distribución de contenido), un backend de servicios en **Spring Boot** (Kotlin) y una capa de datos gestionada sobre **AWS RDS PostgreSQL**, complementada con **ElastiCache** para caché distribuida y **Amazon S3** para almacenamiento de archivos y documentos.

La totalidad de la plataforma se hospeda en **Amazon Web Services (AWS)** bajo un modelo **multi–Zona de Disponibilidad (Multi-AZ)**, con balanceo de carga, autoescalado horizontal, direcciones IP estáticas, listas de control de acceso por IP, cifrado extremo a extremo y respaldos automáticos con recuperación a un punto en el tiempo.

| Dimensión | Compromiso de diseño |
|---|---|
| Disponibilidad objetivo | **99.9 %** mensual (≈ 43 min de indisponibilidad máxima) |
| RTO (tiempo objetivo de recuperación) | **≤ 30 minutos** ante fallo de infraestructura |
| RPO (punto objetivo de recuperación) | **≤ 5 minutos** (recuperación a punto en el tiempo) |
| Cifrado | **En tránsito** (TLS 1.2+) y **en reposo** (AES-256 con AWS KMS) |
| Escalado | **Horizontal y automático** por métricas de carga |
| Aislamiento de red | Base de datos y backend en **subredes privadas**, sin exposición a Internet |
| Aislamiento entre inquilinos | Esquema compartido con **seguridad a nivel de fila (RLS)** en PostgreSQL; el inquilino se toma siempre del token autenticado |

---

## 2. Stack tecnológico

### 2.1 Componentes principales

| Capa | Tecnología | Función |
|---|---|---|
| Presentación | **Angular** (TypeScript) | Interfaz de usuario como aplicación de página única; archivos estáticos en S3 distribuidos por CloudFront |
| Servicios | **Spring Boot** (Kotlin, JVM) | Lógica de negocio, API REST, validaciones, motor contable, integraciones |
| Persistencia | **AWS RDS PostgreSQL** | Base de datos relacional transaccional (ACID) |
| Réplicas de lectura | **RDS Read Replicas** | Descarga de consultas analíticas y de reportería |
| Caché | **AWS ElastiCache (Redis)** | Caché distribuida, sesiones, reducción de carga sobre la base de datos |
| Almacenamiento | **Amazon S3** | Documentos, adjuntos, respaldos lógicos, exportaciones, evidencia de auditoría |
| Balanceo | **Application Load Balancer (ALB)** | Distribución de tráfico, terminación TLS, verificaciones de salud |
| Cómputo | **Auto Scaling Group** sobre EC2 / ECS Fargate | Creación y retiro automático de instancias según demanda |
| CDN y perímetro | **Amazon CloudFront + AWS WAF** | Distribución global de estáticos, mitigación de ataques en el borde |
| DNS | **Amazon Route 53** | Resolución de nombres, verificaciones de salud, conmutación por fallo |

### 2.2 Justificación tecnológica

- **Angular** es un marco con estructura prescriptiva (módulos, inyección de dependencias, formularios tipados), adecuado para una aplicación empresarial extensa y de larga vida. Al tratarse de una aplicación autenticada sin necesidad de indexación, se publica como archivos estáticos: sin servidor de aplicación de frontend que operar y con carga desde el borde mediante CloudFront.
- **Spring Boot con Kotlin** es un estándar maduro en entornos empresariales y regulados: gestión transaccional declarativa, integración nativa con Spring Security, ecosistema de conectores, y un modelo de despliegue en contenedores predecible.
- **PostgreSQL** ofrece garantías ACID estrictas, integridad referencial, tipos avanzados (JSONB, numéricos exactos), aislamiento serializable y seguridad a nivel de fila (RLS) —requisitos no negociables en un sistema contable y financiero multi-inquilino.

> **Nota sobre precisión monetaria:** los importes se almacenan como **enteros en centavos** y las cantidades como **enteros en milésimas**, eliminando por diseño los errores de redondeo propios de la aritmética de punto flotante.

---

## 3. Arquitectura de la solución

### 3.1 Vista general

```mermaid
flowchart TB
    U["Usuarios<br/>(navegador corporativo)"] --> R53["Route 53<br/>DNS + health checks"]
    R53 --> CF["CloudFront + AWS WAF<br/>CDN y filtrado en el borde"]
    CF -->|"estáticos Angular"| SPA[("S3<br/>aplicación Angular")]
    CF -->|"/api/v1/*"| ALB["Application Load Balancer<br/>TLS 1.2+ · subredes públicas"]

    subgraph VPC["VPC dedicada — Multi-AZ"]
        subgraph PRIV1["Subred privada · AZ-a"]
            BE1["Spring Boot (Kotlin)<br/>contenedor"]
        end
        subgraph PRIV2["Subred privada · AZ-b"]
            BE2["Spring Boot (Kotlin)<br/>contenedor"]
        end
        subgraph DATA["Subredes de datos · sin salida a Internet"]
            RDS[("RDS PostgreSQL<br/>primaria · Multi-AZ")]
            RR[("Réplicas de lectura")]
            EC[("ElastiCache Redis<br/>grupo con réplica")]
        end
    end

    ALB --> BE1
    ALB --> BE2
    BE1 --> EC
    BE2 --> EC
    BE1 --> RDS
    BE2 --> RDS
    BE1 -.consultas de lectura.-> RR
    BE2 -.consultas de lectura.-> RR
    RDS -->|replicación asíncrona| RR
    BE1 --> S3[("Amazon S3<br/>archivos y respaldos")]
    RDS -->|snapshots automáticos| BK[("AWS Backup<br/>bóveda cifrada · cross-region")]
```

### 3.2 Capas y responsabilidades

| Capa | Responsabilidad | Aislamiento |
|---|---|---|
| **Borde** | TLS, WAF, protección DDoS, caché de estáticos | Público (CloudFront) |
| **Balanceo** | Distribución, verificación de salud, terminación TLS | Subredes públicas |
| **Presentación (Angular)** | Interfaz de usuario en el navegador; archivos estáticos servidos desde S3 por CloudFront | Público (solo contenido estático, sin datos de negocio) |
| **Servicios (Spring Boot)** | Reglas de negocio, transacciones, autorización, aislamiento entre inquilinos, integraciones | Subredes privadas |
| **Datos** | Persistencia, caché, archivos | Subredes de datos, sin ruta a Internet |

**Principio rector:** el navegador solo habla con CloudFront; la única vía hacia datos de negocio es la API de Spring Boot, que autentica, autoriza y fija el inquilino en cada petición. Spring Boot es el único componente con credenciales de base de datos, y ninguna capa accede a la que está dos niveles por debajo.

### 3.3 Flujo de una petición

1. El usuario resuelve el dominio vía **Route 53** y llega a **CloudFront**, donde **AWS WAF** evalúa las reglas de filtrado.
2. **CloudFront** sirve la aplicación Angular desde caché; las llamadas a `/api/v1/*` se enrutan al **ALB**, que termina TLS y balancea entre las instancias sanas de Spring Boot.
3. **Spring Boot** valida el token, obtiene el inquilino del token (nunca de datos enviados por el cliente) y evalúa la autorización por perfil y operación.
4. **Spring Boot** consulta primero **ElastiCache**; ante ausencia en caché, lee de **RDS** (réplica de lectura para consultas, primaria para escrituras) y repuebla la caché.
5. La respuesta retorna por la misma cadena. Todo el trayecto queda registrado con un **identificador de correlación** único para trazabilidad extremo a extremo.

### 3.4 Diseño de la API

- **REST sobre HTTPS** con contratos versionados (`/api/v1/…`), documentados en **OpenAPI 3** generado desde el código y verificado en integración continua; el cliente tipado de la interfaz se genera a partir de esa especificación. Los identificadores de recurso son **UUID v7** (no enumerables).
- **Autenticación por token JWT** firmado, entregado al navegador en una cookie de sesión `httpOnly`, `Secure` y `SameSite=Lax`, inaccesible para JavaScript. El token de acceso dura 15 minutos y se renueva de forma silenciosa del lado del servidor mediante *refresh token* rotatorio (la reutilización de uno ya usado revoca toda su familia). La sesión termina tras **4 horas de inactividad** o **8 horas desde el inicio de sesión**, lo que ocurra primero; ambos límites los aplica el *refresh token*. Una verificación ligera en cada petición (usuario activo, versión de permisos, sesión no revocada ni vencida) hace que las bajas y cambios de permisos surtan efecto en segundos. Cada persona se identifica con un correo único en toda la plataforma y puede ser usuario de más de una empresa, con un perfil distinto en cada una; en ese caso elige la empresa al iniciar sesión, y cada sesión pertenece a una sola empresa. Tras cinco intentos fallidos desde una misma dirección de red, el acceso desde esa dirección se bloquea durante 15 minutos, sea cual sea el correo; un inicio de sesión exitoso no reinicia la cuenta, para que quien tenga una cuenta válida no pueda reiniciarla entre intentos sobre otra cuenta. La contraseña solo puede fijarla o cambiarla la propia persona, de tres maneras: con el enlace de la invitación a una empresa cuando aún no tiene contraseña, con un enlace de restablecimiento que ella solicita, o desde la aplicación; nunca un administrador. Los enlaces se envían por correo, funcionan una sola vez y vencen (72 horas la invitación, 60 minutos el restablecimiento); solo se guarda un *hash* de cada uno. Al fijarse una contraseña nueva terminan, en la misma transacción, las sesiones de esa persona en todas sus empresas. La contraseña nueva debe tener al menos 10 caracteres y ser distinta de las cinco últimas.
- **Protección CSRF** en toda operación de escritura: `SameSite`, verificación del encabezado `Origin` y doble envío de token (XSRF).
- **Idempotencia** en operaciones de escritura críticas (contabilizar una partida, abrir un ejercicio): cada intención del usuario lleva una clave única; la respuesta se conserva 24 horas y un reintento con la misma clave recibe esa misma respuesta sin repetir la operación. Dos envíos simultáneos de la misma clave se resuelven en la base de datos, de modo que solo uno se ejecuta.
- **Autorización del supervisor en caja (desde el incremento 12d, enmienda de ADR-0006):** cuando un vendedor cambia el precio de una línea o aplica un descuento manual, un supervisor escribe su propio correo y contraseña en la pantalla del vendedor. La comprobación no abre sesión ni fija cookies: deja en el servidor una constancia de un solo uso, válida 5 minutos, que solo ese vendedor puede usar y que queda atada a ese único cambio (sucursal, cliente, producto, cantidad y precios, o el descuento); la venta la consume en su propia transacción. Todo rechazo es idéntico, cuenta en los límites y se registra en la bitácora con el nombre del vendedor. Los intentos nunca cuentan para el bloqueo del inicio de sesión: tres fallos de un vendedor con el correo de un mismo supervisor detienen solo las solicitudes de ese vendedor a ese supervisor, cinco fallos de un vendedor detienen sus solicitudes durante 15 minutos, y diez fallos sobre un supervisor en una hora en una empresa avisan a su administrador sin bloquear a nadie.
- **Factura de proveedor en espera y revisión de órdenes (desde el incremento 12c):** una orden de compra hasta Q25,000 se aprueba en un solo paso. Una factura que cobra más que lo pendiente de su orden, en precio o en cantidad, queda en espera de que se autoricen sus diferencias: no contabiliza ni usa crédito del proveedor mientras espera, y contabiliza el día en que se autoriza, con la fecha de la factura y bajo los mismos bloqueos que un registro. El exceso se cuenta por encima de lo que ya reservan las otras facturas en espera de la misma línea. Quien registró la factura no autoriza ni rechaza sus diferencias, y una orden con una revisión en curso detiene la autorización hasta que la revisión se decida. Una factura en espera detiene el cierre de su mes, y una descartada libera su DTE. La antigüedad de las cuentas por pagar cuenta una factura contabilizada desde su fecha de factura, la de su partida, aunque se haya registrado o autorizado después, como cuenta los pagos; una en espera o descartada no cuenta (decisión del usuario, 7 de diciembre de 2026).
- **Cotizaciones y estados de cuenta (desde el incremento 15a):** una cotización propone el precio de lista de su sucursal y se convierte en una factura de venta con los precios cotizados. La conversión pasa por las mismas reglas que cualquier venta: una línea con un precio distinto del de lista vigente en la sucursal, o el descuento de la cotización, exige la co-firma de un supervisor (incremento 12d), y la base de datos comprueba que la venta y su cotización concuerden. Los estados de cuenta de un cliente y de un proveedor se leen de sus documentos; en el de un proveedor, una factura contabilizada se carga en su fecha de factura, como la cuenta la antigüedad, y una en espera o descartada no aparece.
- **Activos fijos (desde el incremento 19a, módulo `assets`):** las clases con su tasa y sus tres cuentas, el registro de activos por ubicación, la carga inicial de los activos existentes y el libro de activos fijos a una fecha comparado con la contabilidad. La base de datos rechaza lo que las reglas rechazan, quienquiera que escriba (una clase nombra tres cuentas de detalle activas y dos clases no comparten cuenta de activo; un activo anulado ya no cambia). El módulo aún no contabiliza: solo verifica que el periodo del primer mes esté abierto; la depreciación mensual llega en la etapa 4. El lado contable del libro se muestra solo con `report.read`. Desde el tramo 19b (construido el 8 de diciembre de 2026), un activo se traslada a otra sucursal y centro de costo, o se da de baja por robo, extravío, inservible u otra causa, mediante una solicitud que aprueba o rechaza otra persona con el permiso `fixed_asset.move` (nunca quien la pidió, administrador incluido); un activo con una solicitud pendiente no admite otra.
- **Reportes entre dos fechas cualesquiera (desde el incremento 18a):** la balanza de comprobación, el mayor general de varias cuentas y los comparativos del estado de resultados y del balance general leen los meses completos de los saldos almacenados y, del mes que corta una fecha (a lo sumo dos), las líneas de la partida por su fecha. Cada línea cuenta en su propia fecha: una partida anulada con fecha posterior sigue en su mes y su reversión en el suyo (ADR-0021), de modo que la balanza cuadra en cualquier corte. La exportación CSV del mayor general se limita por un conteo acotado, y al exceder el límite se pide acotar las fechas o el rango de cuentas.
- **Datos de la empresa y bitácora (desde el incremento 23a):** el perfil de la empresa (razón social, NIT, domicilio) y sus establecimientos FEL los cambia solo quien tiene `company.update`; cada sucursal apunta a un establecimiento, y los libros impresos llevan la razón social y el NIT. La bitácora de auditoría puede exportarse con `audit.export`, y la exportación queda registrada en la propia bitácora como evento de advertencia. Los planes de autorización de cada documento y las reglas de segregación de funciones se consultan en una pantalla de solo lectura (`approval_plan.read`).
- **Retenciones de ISR y pago a SAT (desde el tramo 14a, construido el 10 de diciembre de 2026; ADR-0017, enmienda 11):** al pagar a un proveedor, el sistema sugiere por línea el ISR que se retiene según el modo del proveedor (automático o manual; un cambio pide su motivo); una factura con retención se paga completa, el banco se acredita por el neto y el ISR retenido queda en la cuenta del rol `ISR_WITHHELD`. Cada retención se registra con su constancia, y las retenciones de un mes se pagan a SAT por BancaSAT en un pago (serie PSA) que prepara una persona y aprueba o rechaza otra; su referencia de BancaSAT puede completarse después de contabilizado. Los porcentajes y el calendario legal son provisionales hasta la respuesta del contador.
- **Caja: terminales, pago mixto, ticket y faltantes de cajeros (desde el tramo 15b, construido el 11 de diciembre de 2026):** cada sucursal tiene sus cajas (terminales) y una sesión se abre en una caja libre: una caja tiene a lo sumo una sesión abierta. Toda venta con tarjeta o por transferencia lleva la autorización del voucher o la referencia de la transferencia, y una venta de contado puede pagarse parte en efectivo y parte con tarjeta (pago mixto): las dos partes, mayores que cero, suman exactamente el total que calcula el servidor, que rechaza otra suma sin tomar número. La página de una venta imprime su ticket por el navegador, con la razón social y el NIT de la empresa. Quien revisa un cierre con faltante indica quién lo asume: la empresa (un gasto) o el cajero (una cuenta por cobrar a su nombre); lo que un cajero debe es la suma de sus faltantes menos sus reintegros vigentes, y un supervisor registra un reintegro en efectivo en su propia sesión abierta. Ni el cajero deudor ni quien lo registró pueden anular un reintegro. Las cuentas de los dos roles nuevos son provisionales hasta la respuesta del contador.
- **Tipos de cambio (desde el tramo 16a, construido el 11 de diciembre de 2026):** el tipo de cambio de referencia del quetzal frente al dólar se registra por fecha, con su fuente: Banguat, o manual con una nota que diga de dónde se tomó; uno por moneda y fecha, escrito una sola vez. Se guarda con seis decimales y viaja en la API como texto decimal, nunca como número de punto flotante. Los módulos lo leen por fecha: el de ese día o, si falta, el último de los siete días anteriores. La consulta automática al servicio web de Banguat llega en el tramo 16e, con su propio registro de decisión.
- **Control de concurrencia optimista:** cada recurso lleva un número de versión; toda modificación debe indicar la versión que el usuario vio y se rechaza si otra persona la cambió antes.
- **Operaciones largas asíncronas** (facturación masiva, importaciones grandes, exportaciones voluminosas; las importaciones acotadas de estados de cuenta y de DTE recibidos se responden en línea, §6.5): la API responde de inmediato con un identificador de tarea cuyo avance se consulta; los archivos se transfieren con URL prefirmadas de corta vigencia. Una exportación acotada —un libro o un estado financiero en CSV— se entrega en la misma petición, con un límite de tamaño; por encima de él se rechaza con un código que invita a acortar el rango.
- **Bitácora de auditoría** inmutable, escrita en la misma transacción que cada cambio; cada evento lleva una severidad (informativa, advertencia o crítica). También se registra cada descarga de un reporte.
- **Paginación obligatoria** en todas las colecciones y límites de tamaño de respuesta, con **orden explícito y determinista** (criterio por defecto documentado, campos ordenables acotados y desempate por identificador único). Las tablas que crecen sin límite —los libros contables— se recorren con un cursor que continúa desde la última fila leída, de modo que una página cuesta lo mismo al inicio que al final del rango.
- **Errores como códigos estables**, sin texto dirigido a personas: la API responde con un código, parámetros y el identificador de trazabilidad, y la interfaz los traduce al idioma del usuario. Esto permite añadir idiomas sin modificar el backend.
- **Limitación de tasa** (*rate limiting*) por identidad y por dirección IP.
- **Límites por petición:** el cuerpo de una petición no supera 1 MB; una búsqueda de texto o un libro abarcan como máximo 366 días; cada consulta tiene un tiempo máximo de ejecución. Una operación que debe esperar a otra más de unos segundos responde «servicio no disponible, reintente» (503 con `Retry-After`) en lugar de quedar colgada.
- **Aislamiento por inquilino:** el inquilino se determina exclusivamente a partir del token autenticado. El identificador de un recurso que pertenece a otro inquilino responde igual que uno inexistente (404).

### 3.4.1 Correo saliente

La plataforma envía correo para las invitaciones a una empresa y los enlaces de restablecimiento de contraseña, y más adelante para otros avisos.

- **Amazon SES** en producción, por su punto de acceso SMTP en la región del despliegue, con el dominio remitente verificado (SPF, DKIM, DMARC).
- **Bandeja de salida transaccional:** cada mensaje se registra en la misma transacción que el cambio que lo origina, de modo que una operación que se deshace no envía nada. Un proceso de la plataforma lo entrega después y reintenta durante unas dos horas si el servidor de correo no responde. Al enviarse o descartarse, el texto del mensaje se borra, porque el enlace que contiene es una credencial.
- **Sin correo real fuera de producción:** en desarrollo y pruebas, un capturador local (Mailpit) recibe todos los mensajes.
- **Sin revelar quién está registrado:** solicitar un restablecimiento responde igual exista o no el correo, y las solicitudes tienen límites por dirección de red y por persona.

### 3.4.2 Facturación electrónica (FEL)

Una factura de venta es documento legal (DTE) solo cuando un certificador autorizado por SAT la certifica. El certificador es un servicio externo, y su llamada no puede formar parte de la transacción de la base de datos (ADR-0018):

- **Primero se registra, después se certifica:** la venta, sus partidas contables y su salida de inventario se confirman juntas en una transacción, con la venta *pendiente de certificar* y una solicitud en una bandeja de salida. Tras confirmar, la misma petición llama al certificador. Un proceso programado reintenta con espera creciente lo que quede pendiente, y recorre cada empresa en su propia transacción, de modo que RLS sigue aplicando.
- **Sin duplicados:** cada llamada lleva el identificador de la venta como referencia del emisor. Ante una respuesta que no llegó (tiempo agotado), el sistema pregunta primero al certificador si ya existe un DTE para esa referencia y solo después vuelve a enviar. Una venta nunca obtiene dos DTE.
- **Rechazo:** si el certificador rechaza la venta, el sistema la anula de inmediato: revierte sus partidas en su propia fecha, devuelve el inventario en la fecha del rechazo y deja el código del certificador en la bitácora.
- **Anulación:** primero se verifican localmente el estado, el plazo, los cobros y el período. Después se registra la anulación como pendiente, se pide al certificador cancelar el DTE, y solo entonces se revierten las partidas (en la fecha de la venta) y el inventario (en la fecha de la anulación). Una cancelación ante SAT no se deshace, por eso nunca se pide antes de que las verificaciones locales pasen. Una venta aún pendiente de certificar no se anula hasta que el certificador confirme si tiene su DTE.
- **Cierre contable:** un período no puede cerrarse mientras una venta fechada en él espere la certificación o la cancelación, ni, desde el incremento 7d, mientras el cierre de una sesión de caja de ese período espere la revisión de una segunda persona por una diferencia mayor que el límite de la empresa; así toda reversión, y la partida de esa diferencia, caben en su propio período.
- **Producción falla cerrada:** fuera de producción opera un certificador simulado, que permite probar el éxito, el rechazo, la indisponibilidad y el tiempo agotado tras un éxito. En producción, sin un certificador real configurado, el sistema rehúsa emitir y nunca recurre al simulado.

La contingencia de SAT (emitir con número de acceso mientras el certificador no responde) se diseñará con el certificador elegido. Hasta entonces, una venta hecha durante una caída queda pendiente de certificar, con su inventario ya descontado.

### 3.4.3 Archivos

La plataforma guarda archivos en Amazon S3, desde el incremento 12a-3 la fotografía de un artículo y su miniatura, y desde el incremento T-SUP el expediente documental de un proveedor: documentos PDF, JPEG, PNG o WebP de hasta 10 MB (ADR-0019 y su enmienda):

- **Carga directa y prefirmada:** el navegador declara el tipo y el tamaño de cada archivo; la API los valida y entrega una URL prefirmada de 15 minutos que solo acepta esa clave, ese tipo y ese tamaño. El navegador envía el archivo directamente a S3 y después confirma. El archivo nunca transita por los servidores de aplicación.
- **La confirmación no confía en el cliente:** la API lee de S3 el tamaño de cada archivo y sus primeros bytes, y verifica que el contenido sea del tipo declarado (por ejemplo, que una imagen JPEG empiece como JPEG y un PDF con `%PDF-`). Cada módulo dueño declara qué tipos y tamaños admite cada uso. Si una parte falla, no se adjunta ninguna y los objetos se eliminan.
- **Claves con inquilino:** cada clave la genera el servidor bajo el prefijo de la empresa; la API nunca firma, lee ni borra un objeto fuera del prefijo de la empresa de la sesión.
- **Registro y limpieza:** cada objeto tiene su registro en la base de datos (pendiente, en uso o liberado). Como S3 no participa en la transacción de la base de datos, un proceso nocturno elimina los objetos liberados (una foto reemplazada o quitada) y las cargas nunca confirmadas, primero el objeto y después su registro.
- **Descarga:** una URL prefirmada de 15 minutos, emitida después de verificar el permiso; el depósito es privado. El archivo se sirve con su tipo verificado (una imagen o un PDF, nunca HTML), y un PDF se entrega como descarga (`attachment`), no se muestra desde el origen del depósito, porque puede contener secuencias de comandos y enlaces; la plataforma lo decide por el tipo registrado, no quien pide el enlace.
- **Un documento retirado conserva su registro, no su archivo:** el registro del dueño guarda quién lo retiró, cuándo y por qué; el archivo queda liberado en la misma transacción y el proceso nocturno lo elimina.
- **Fuera de producción** se usa un sustituto local compatible con S3 (MinIO); en producción, la aplicación no arranca sin un depósito configurado.

### 3.5 Modelo multi-inquilino

Cada cliente de la plataforma es un **inquilino**, con una única entidad legal y su propia contabilidad. Todos comparten la misma base de datos y esquema, y el aislamiento se garantiza por capas:

- **Identificador de inquilino en cada fila:** toda tabla con datos de un cliente incluye `tenant_id` obligatorio; las restricciones de unicidad y las claves foráneas entre filas lo incluyen.
- **Seguridad a nivel de fila (RLS) en PostgreSQL:** activada y forzada en cada tabla con datos de un cliente. La política compara el inquilino de la fila con el de la transacción en curso, que Spring Boot fija al iniciarla. La aplicación se conecta con un rol que no es propietario de las tablas ni puede omitir RLS; las migraciones usan un rol distinto.
- **Inquilino derivado del token:** nunca de cuerpo, ruta o cabecera controlados por el cliente. Única excepción: al iniciar sesión, una persona con usuarios en varias empresas indica a cuál entra, y el valor solo se acepta si es usuario activo de esa empresa.
- **Datos de identificación a nivel de plataforma:** lo que se necesita antes de conocer el inquilino (el correo y el *hash* de la contraseña de cada persona, sus contraseñas anteriores, los enlaces de invitación y de restablecimiento, la lista de empresas a las que pertenece y el contador de intentos fallidos de cada dirección) queda, por diseño, fuera de RLS. La aplicación no tiene permisos sobre esas tablas: las consulta únicamente mediante funciones de base de datos acotadas a un correo, a una persona o a un enlace.
- **Cambios de una persona en todas sus empresas:** fijar una contraseña termina las sesiones de la persona en cada una de sus empresas. Esa operación es la única que recorre varios inquilinos en una sola transacción: fija cada inquilino por turno, de modo que RLS sigue verificando cada fila, y las empresas recorridas son las de la persona, nunca un valor de la petición.
- **Claves con inquilino:** las claves de caché (Redis), de objetos (S3), los mensajes de cola y la bitácora de auditoría incluyen el inquilino.
- **Numeración:** los correlativos de documentos son independientes por inquilino, por tipo de documento y por año (`TIPO-AAAA-NNNNNN`), y no dejan huecos: el número se toma en la misma transacción que crea el documento, de modo que una operación fallida no consume número.
- **Evolución:** si un contrato exigiera aislamiento físico, un inquilino puede trasladarse a una base de datos dedicada mediante un enrutador de fuente de datos, sin cambiar la lógica de negocio.

### 3.6 Integridad contable garantizada por la base de datos

Las reglas de las que depende la validez de los libros no se confían solo al código de la aplicación: la base de datos las verifica en cada transacción, cualquiera que sea el programa que escriba.

- **Partida cuadrada y completa:** al confirmar la transacción, la base de datos comprueba que el debe y el haber de cada partida coinciden con su total y que tiene todas sus líneas. Una partida descuadrada no puede existir.
- **Asientos inmutables:** una partida contabilizada no se modifica ni se elimina. Solo puede **anularse**, y la anulación es otra partida que la revierte línea por línea; ambas permanecen en los libros. Las líneas no admiten actualización ni borrado, ni siquiera por el rol de la aplicación.
- **Período abierto:** no se contabiliza ni se anula en un período cerrado. El cierre y la contabilización se excluyen mutuamente mediante bloqueos, por lo que una partida no puede «colarse» mientras se cierra el mes.
- **Estados del período, cierre verificado y reapertura (desde el tramo 13a, construido el 8 de diciembre de 2026; ADR-0023):** un mes es «por abrir» (`FUTURE`) hasta que el calendario lo alcanza, abierto o cerrado. Un mes por abrir no admite partidas y se abre solo: lo abre una tarea nocturna o la primera contabilización que lo necesita, mediante una actualización condicional anterior al bloqueo compartido del período, nunca ampliando ese bloqueo. La base de datos impide que un período vuelva a «por abrir» y que un mes por abrir se cierre sin haberse abierto. Antes de que una persona cierre un mes, cada módulo responde sus verificaciones de ese mes, leídas bajo el bloqueo exclusivo del período que toma el cierre: ventas pendientes ante el certificador FEL o cierres de caja en revisión, sesiones de caja abiertas, la conciliación bancaria del mes de cada cuenta con movimientos, la última verificación semanal de saldos, facturas de proveedor por autorizar y, desde la misma fecha, la depreciación del mes de los activos fijos. Una verificación bloqueante impide el cierre; un aviso exige la confirmación de la persona. Un mes cerrado solo se reabre por solicitud con motivo, aprobada por otra persona con el permiso de reapertura (una ronda de aprobación de un paso); la base de datos solo admite la reapertura con una solicitud aprobada que responda a ese mismo cierre, y el mes queda abierto hasta el final del séptimo día contado desde la aprobación. El cierre forzoso por el sistema y la fecha de contabilización de un documento tardío quedan para el tramo 13b; hasta entonces cada documento se contabiliza en su propia fecha.
- **Fecha de contabilización, cierre forzoso y libros fiscales (desde el tramo 13b, construido el 8 de diciembre de 2026; ADR-0023 y sus enmiendas 1, 2 y 3, aceptadas por el usuario; los libros, provisionales hasta la respuesta del contador, tarjeta a-73):** un documento fechado en un mes ya cerrado se contabiliza hoy, en el mes en curso, y conserva su propia fecha (`journal_entry.document_date`, escrita una vez); la base de datos solo admite una partida posterior a su documento mientras el mes del documento está cerrado, leído con bloqueo compartido. La anulación de un documento de un mes cerrado se fecha hoy; la venta conserva la regla de su nota de crédito. Una tarea nocturna (00:30, hora de Guatemala, y al arrancar) abre los meses que empiezan, avisa por correo a quienes pueden cerrar antes de que venza el mes anterior y cierra por la fuerza, con lo que haya pendiente, el mes que quedó dos atrás; la marca de cierre forzoso no nombra persona, y lo que quedó pendiente termina en el mes en curso. La tarea está activa salvo que la configuración la apague: apagada en la pila local y en la de pruebas de extremo a extremo, activa en producción y en el entorno de demostración de AWS, cuyo despliegue con datos de demostración la retiene hasta que la historia de la demo cierra los meses antiguos por medio de una persona (decisión del usuario, 8 de diciembre de 2026). Los libros de compras y de ventas de un mes cerrado no cambian: cada documento se registra en el mes de su partida (la venta, en el día de registro que se fija una sola vez al certificarse, `sale.book_date`), y una anulación posterior al cierre aparece en el mes en que ocurre como fila de reversión con importes negativos (provisional hasta que el contador responda la tarjeta a-73).
- **Cuentas válidas:** una partida nueva solo puede usar cuentas de movimiento activas. La anulación de una partida anterior sí puede usar las cuentas de esta aunque se hayan desactivado después, para que anular siga siendo posible. Del mismo modo, cada línea de débito de un pago a proveedor copia la cuenta por pagar y las dimensiones de la línea de crédito de la factura que paga, y no se rechaza si esa cuenta o esos valores se desactivaron después, ni si la cuenta exige ahora una dimensión que la línea de la factura no llevaba; lo mismo vale para cada línea de crédito de un recibo de cobro, que copia la cuenta por cobrar y las dimensiones de la línea de débito de la venta que cobra (construido con el incremento 7b-2), y, desde el incremento 10a-2 (construido el 27 de noviembre de 2026), para cada línea de débito de un cheque devuelto, que copia la cuenta y las dimensiones de la línea de crédito del cobro que revierte y queda exenta de las mismas comprobaciones. La base de datos admite esa excepción solo en esas líneas y comprueba al confirmar que cada una sea exactamente esa copia.
- **Numeración verificada:** el número de una partida debe ser exactamente el que su correlativo acaba de entregar; los correlativos y los períodos no pueden borrarse.
- **Partidas de documentos:** una partida que genera un módulo (un movimiento bancario, una factura o un pago a proveedor, una venta, un cobro, desde el incremento 7d un depósito o el cierre con diferencia de una sesión de caja, desde el incremento 10a una liquidación de tarjetas y, desde el incremento 10a-2 (construido el 27 de noviembre de 2026), la corrección del depósito de una sesión ya cerrada y la devolución de un cheque recibido y, desde el tramo 19a (construido el 8 de diciembre de 2026), la depreciación mensual de los activos fijos y, desde el tramo 12f (construido el 8 de diciembre de 2026), la carga inicial de inventario y, desde el tramo 19b (construido el 8 de diciembre de 2026), la baja de un activo fijo y, desde el tramo 17-adj (construido el 8 de diciembre de 2026), el ajuste de inventario al aprobarse, fechado ese día y sin anulación: otro ajuste lo corrige y, desde el tramo 14a (construido el 10 de diciembre de 2026), el pago a SAT de las retenciones de ISR de un mes y, desde el tramo 15b (construido el 11 de diciembre de 2026), el reintegro del faltante de un cajero) lleva el documento al que pertenece; la base de datos admite una sola partida vigente por documento, y la partida y su documento deben coincidir al confirmar la transacción: la partida solo se anula anulando el documento, nunca sola. Desde el incremento 10a (construido el 26 de noviembre de 2026), un módulo superior puede impedir la anulación: el libro mayor le consulta dentro de toda anulación, de un documento o de una partida manual, después de bloquear la partida; la conciliación bancaria la rechaza mientras una línea de la partida esté conciliada en un mes cerrado, y la propia base de datos lo verifica al pasar la partida a anulada (ADR-0016, enmienda 2). La corrección de un depósito y el cheque devuelto (incremento 10a-2) no anulan la partida original: son partidas nuevas, fechadas el día en que se registran, de modo que un mes ya conciliado y cerrado conserva sus cifras. Una línea del estado de cuenta de la que se registró un documento vigente (un movimiento bancario, una liquidación de tarjetas, una corrección de depósito o un cheque devuelto) no admite un segundo documento de ninguno de esos tipos hasta que el primero se anula: se construyó como un registro único por línea (una sola «reserva» vigente de la línea, sea cual sea el tipo de documento), que el documento toma en su misma transacción al conciliarse con la línea y libera al anularse, y que la base de datos verifica con un índice único y con la concordancia entre cada documento y su reserva.
- **Anulación de una partida manual con fecha posterior (desde el incremento 12e, ADR-0021):** quien anula una partida manual puede fechar su reversión en un mes abierto posterior, aunque el mes de la partida ya esté cerrado; la reversión, de clase RV, copia las líneas, las dimensiones y el socio de la partida. La base de datos solo admite esa fecha posterior para partidas manuales; la anulación de un documento conserva la fecha de su partida. En la conciliación bancaria, la partida anulada sigue pendiente hasta la fecha de su reversión, la reversión es una partida pendiente propia, y ambas pueden conciliarse entre sí sin la aprobación de otra persona; una conciliación anterior de la partida se conserva si la reversión cae en un mes posterior. Cada partida manual puede llevar un socio (cliente o proveedor), que la base de datos exige cuando una de sus cuentas lo pide y que copia a las líneas; es informativo y no mueve ningún saldo.
- **Conciliación de partidas sin línea del banco:** desde el incremento 10a-2, dos o más partidas de la cuenta bancaria cuyos importes suman cero (por ejemplo, un depósito que el banco nunca acreditó y su corrección) pueden conciliarse entre sí sin una línea del estado de cuenta. Quien tiene el permiso de conciliar lo hace libremente solo cuando todas pertenecen a una misma cadena de documentos: las líneas de una misma partida, un depósito de caja y sus correcciones, o un cobro y sus devoluciones, según lo indica el módulo dueño de esos documentos; cualquier otro conjunto exige además el permiso de aprobación bancaria. La cadena y el permiso los comprueba la aplicación, porque la base de datos no ve los permisos; la base de datos comprueba la forma de la conciliación y admite estas conciliaciones solo cuando suman cero, y el reporte de conciliación las lista aparte, como «Partidas compensadas sin línea del banco», fuera de las partidas en tránsito y de la diferencia.
- **Depreciación de activos fijos (desde el tramo 19a, construido el 8 de diciembre de 2026):** cada generación de un mes es una corrida con una sola partida de tipo DEP, fechada el último día del mes, que debita el gasto y acredita la depreciación acumulada de cada clase por sucursal, centro de costo y línea de negocio. La corrida guarda la cuota de cada activo con las cuentas y dimensiones en que se contabilizó, de modo que un traslado posterior del activo no altera lo ya contabilizado. La base de datos comprueba que cada cuota sea exactamente la que corresponde (costo por tasa entre doce, redondeada, sin pasar de lo que falta depreciar), que un activo tenga una sola depreciación vigente por mes y que los meses vayan en orden, y, al confirmar la transacción, que la partida sea la suma de las cuotas de su corrida. Una corrida solo se anula junto con su partida, empezando por el mes más reciente de cada activo y nunca por quien la generó. Mientras un activo tiene depreciación vigente, su costo, clase, tasa y fechas quedan congelados y no se anula; tampoco se anula la factura de proveedor de la que nació: la base de datos rechaza esa anulación por cualquier vía, y la aplicación la explica antes con su propio código. Un activo de factura nace pendiente al contabilizarse la factura, nunca mientras esta espera la autorización de sus diferencias, y se anula solo con ella.
- **Traslado y baja de activos fijos (desde el tramo 19b, construido el 8 de diciembre de 2026; ADR-0017, enmienda 10):** cada traslado o baja es un movimiento numerado (serie MAF) con su propia ronda de aprobación de un paso; la base de datos solo deja aprobarlo o rechazarlo con la ronda cerrada en ese sentido y por quien la cerró, y solo admite un movimiento pendiente por activo. Un traslado aprobado cambia la ubicación del activo desde ese día, sin partida: la depreciación ya contabilizada conserva las dimensiones con que se registró. Una baja aprobada exige que el activo tenga su depreciación completa hasta el mes en curso y genera, fechada el día de la aprobación, una partida de tipo BAJ que debita la depreciación acumulada, debita el valor en libros a la cuenta del rol de sistema de pérdida por baja (provisional, pendiente del contador) y acredita el costo; el activo queda en estado de baja, ya no se deprecia y no admite cambios. La base de datos comprueba al confirmar que la baja, su partida y el estado del activo coincidan. Otra persona distinta de quien solicitó la baja puede anularla: su partida se revierte como la de todo documento, en su fecha mientras ese mes siga abierto o, si ya está cerrado, con la fecha del día en el mes en curso, y el activo vuelve al registro. Desde el 10 de diciembre de 2026 esa anulación se rechaza mientras la corrida de depreciación de un mes posterior a la baja, aún abierto, haya omitido el activo que le habría correspondido depreciar: primero se anula esa corrida, empezando por el mes más reciente, y se genera de nuevo con el activo de vuelta; un mes ya cerrado no la detiene. La anulación toma el bloqueo consultivo de la depreciación de la empresa antes que el activo y que el período, en el mismo orden que la generación de una corrida, de modo que las dos nunca se esperan en orden inverso.
- **Presupuestos y presupuesto contra lo real (desde los tramos 18c y 18d, construidos el 8 de diciembre de 2026; ADR-0017, enmienda 7):** el presupuesto de un año fiscal vive en versiones (`budget_version`, `budget_line`), las primeras tablas que escribe el módulo `reporting`, que no generan partidas. La base de datos solo deja enviar una versión a aprobación en una ronda propia de un paso (sujeto `BUDGET`) enviada por quien la creó, aprobarla con esa ronda aprobada y devolverla a borrador con ella rechazada; una sola versión vigente por año (índice único parcial) y la anterior pasa a reemplazada solo mientras una más nueva esté aprobada al confirmar la transacción. Una modificación conserva los meses ya cerrados, revisados de nuevo al enviar y al aprobar con los periodos del año retenidos. El presupuesto contra lo real, el tablero de la Junta y los resultados mensuales leen esas tablas y los saldos guardados de los meses del año en una sola consulta, y clasifican cada cuenta por la sección y el sentido del estado de resultados con el mismo clasificador que este (`reporting.fin.IncomeSection`), de modo que cada cifra cuadra con él.
- **Carga inicial de inventario (desde el tramo 12f, construido el 8 de diciembre de 2026; ADR-0016, enmienda 4):** el inventario que la empresa ya tiene en una sucursal se carga con un documento que genera una sola partida de apertura (AP, la misma serie de las partidas de apertura manuales), con un débito por línea a la cuenta de inventario del producto, que queda fija, y un crédito por el total a la cuenta de capital que la carga indica; la base de datos solo admite la carga de un producto sin movimientos en esa sucursal, comprueba al confirmar que la carga, sus movimientos de existencias y su partida coincidan, y la carga solo se anula junto con su partida, nunca por quien la registró y solo mientras ningún movimiento posterior siga a los suyos.
- **Precios y autorizaciones de venta (desde el incremento 12d):** cada cambio de un precio base, por volumen o de sucursal deja, en la misma transacción, una fila de historial que la base de datos exige y que no se modifica ni se borra. Una venta nueva cuya línea se vende a un precio distinto del de lista, o que lleva un descuento manual, debe citar la constancia del supervisor que la autorizó para esos mismos valores; la base de datos lo comprueba al confirmar la transacción.
- **Fijación de precios por margen y cuentas de venta por sucursal (desde el tramo T-PRICE, construido el 8 de diciembre de 2026):** un lote de cambios de precio («Modificar precios», serie MP, de hasta 500 líneas) se previsualiza y luego se publica en una sola transacción; cada línea deja su fila de historial, que la base de datos vincula al lote, y el lote no se modifica ni se borra. Las reglas de los semáforos de margen guardan también su propio historial inmutable. Al contabilizar una venta, el haber de cada línea va a la cuenta de ventas del artículo: la suya, o la del nodo del catálogo más cercano para la sucursal de la venta, o la del nodo; la cuenta propia del cliente solo antecede a la del rol del sistema (provisional hasta la respuesta del contador). La base de datos impide que una cuenta así nombrada por sucursal sea a la vez cuenta de un rol del sistema o de una cuenta bancaria, como ya lo hacía con las cuentas del catálogo.
- **Clientes por segmento, padrón y contratos (desde el tramo T-AR, construido el 8 de diciembre de 2026):** cada cliente pertenece a un segmento (socio, empleado, público, institucional o «pendiente de clasificar» para los anteriores) y la base de datos solo admite crédito para socios, institucionales y pendientes. Una persona puede identificarse con su CUI; la venta copia el tipo de identificación del receptor (NIT, CUI o CF), que la base de datos valida con su forma y no permite cambiar. El padrón de asociados se lee en el navegador desde el archivo de la empresa y se carga como un lote en una sola transacción; dos personas distintas lo validan y aprueban en bloque, y quien lo cargó o validó no da la aprobación final. Los contratos de un cliente institucional, por línea de negocio, solo existen para ese segmento; su cliente no puede cambiarse y cada modificación sube su versión. La depuración de los clientes pendientes de clasificar los suspende con un motivo, en una transacción con sus filas bloqueadas, y respeta a los que aún deben.
- **Descuento por segmento (desde la etapa 5 del tramo T-PRICE, construida el 9 de diciembre de 2026):** el descuento del socio se sustituye por una tasa por segmento de cliente (socio, empleado, institucional), cuyo cambio deja en la misma transacción una fila de historial que la base de datos exige y no deja modificar ni borrar. La venta guarda el segmento y la tasa que aplicó, la base de datos comprueba la forma de su descuento, y al confirmar comprueba que la configuración de tasas concuerda con su historial. La venta a crédito de un socio queda ligada a la sesión de caja abierta de quien la emite, por cualquier camino.
- **Flujo de efectivo (desde el tramo 18e, construido el 9 de diciembre de 2026):** cada cuenta de detalle puede asignarse a un rubro del flujo (`cash_flow_rubro`, `account_cash_flow_rubro`); la base de datos rechaza asignar un rubro a una cuenta de efectivo (la 111 y sus subcuentas) o asignar una cuenta nueva a un rubro inactivo. El estado de flujo de efectivo no se almacena: se calcula a pedido desde las líneas del diario del rango de meses, con efectivo definido como toda cuenta de detalle bajo la 111, la misma definición que usan los tableros, de modo que cuadra con la balanza.
- **Venta de activos fijos (desde el tramo 19c, construido el 9 de diciembre de 2026; ADR-0017, enmienda 10):** un activo se vende solo en una factura de venta que use una autorización de venta aprobada (un movimiento `VENTA` con el precio mínimo, pedido por una persona y aprobado por otra en una ronda de un paso), con líneas de activo de una unidad, sin descuento y nunca en caja (a crédito o cobrada en una cuenta bancaria). La factura acredita el ingreso a la cuenta del rol `ASSET_SALE_REVENUE` y, en la misma transacción, una partida BAJ saca el activo a su valor en libros contra el rol `ASSET_SALE_COST`; el activo queda `VENDIDO`. La base de datos comprueba al confirmar que cada línea de activo tiene su movimiento aplicado, con el precio dentro de la autorización, el código del activo y la partida que lo dio de baja; la anulación de la venta, o el rechazo del certificador, revierte esa partida y devuelve el activo, y en un mes cerrado se rechaza como la de toda venta. La anulación que pide una persona se rechaza, como la de una baja, mientras la corrida de un mes posterior aún abierto haya omitido el activo; el rechazo del certificador, que no puede esperar, lo devuelve igual y la verificación de depreciación del cierre lo señala. Esa anulación toma el bloqueo consultivo de la depreciación después de bloquear la venta y antes que sus activos y que el período, como al emitirla. Desde el 10 de diciembre de 2026 la base de datos también rechaza, quienquiera que escriba, anular un activo mientras tiene una autorización de venta aprobada vigente, como ya lo hacía la aplicación.
- **Retenciones de ISR y pago a SAT (desde el tramo 14a, construido el 10 de diciembre de 2026):** la partida de un pago a proveedor con retención lleva, después de los débitos copiados de sus facturas, un crédito por línea retenida a la cuenta del rol `ISR_WITHHELD`, sin dimensiones, y al final el crédito al banco por el neto; la base de datos comprueba al confirmar que la partida y el pago coinciden y que un pago contabilizado tiene exactamente sus retenciones, y uno anulado las tiene anuladas. Cada retención es una fila propia que solo cambia de estado por las transiciones permitidas y conserva sus cifras. El pago a SAT de un mes genera, al aprobarse, una sola partida de tipo EG (un débito por cada cuenta que acreditaron las retenciones y el crédito al banco); la base de datos exige que sus líneas sean retenciones de ese mes, que el total coincida, que su partida concuerde y que no se anule desde el diario sola, y no admite dos pagos vigentes con la misma referencia de BancaSAT. Los bloqueos van en un orden fijo: la preparación toma las retenciones del mes en orden de identificador, luego la cuenta bancaria y el correlativo; la aprobación, el pago, su ronda, las retenciones y la cuenta bancaria antes de contabilizar; la anulación, el pago y sus retenciones antes de revertir la partida. Ningún camino del pago a SAT bloquea un pago a proveedor, sus facturas ni el proveedor, de modo que la anulación de un pago a proveedor y la preparación de un pago a SAT solo coinciden en la fila de la retención y se ordenan ahí, sin ciclos; mientras su retención esté pagada a SAT, el pago a proveedor no se anula.
- **IDP de los combustibles (desde el tramo 17-rest, construido el 10 de diciembre de 2026; provisional hasta la respuesta del contador):** el IDP de una compra de combustible se registra en la factura fuera de la base del IVA; el total sigue siendo lo que se debe al proveedor. Al contabilizarse la factura, la base de datos comprueba que su partida lleve un único débito del IDP a la cuenta que el rol `FUEL_IDP` nombra en ese momento; la comprobación se hace solo al contabilizar, de modo que un cambio posterior del rol nunca impide la anulación. Un DTE recibido con IDP se registra como factura con ese mismo IDP, y el libro de compras lo muestra en su columna.
- **Caja: terminales, pago mixto y faltantes de cajeros (desde el tramo 15b, construido el 11 de diciembre de 2026):** la base de datos solo admite una sesión abierta por caja, en una caja activa de su propia sucursal, y no desactiva una caja mientras la ocupa una sesión. La referencia de pago de una venta solo existe en una venta con tarjeta, por transferencia o mixta, con su forma; una venta mixta guarda sus dos partes, ambas mayores que cero y que suman exactamente el total, y su partida debita la parte en efectivo a Caja en la primera línea y la parte con tarjeta a la cuenta por cobrar de tarjetas en la segunda. La diferencia de un cierre va, según su signo y quién la asume, a la cuenta del rol `CASH_DIFFERENCE` (un faltante de la empresa), `CASH_SHORTAGE_RECEIVABLE` (uno del cajero) o `CASH_OVERAGE` (un sobrante); quién la asume se guarda en la sesión cerrada y no cambia, y los cierres anteriores conservan su cuenta de siempre. Un reintegro (serie RF) genera una partida de tipo IN (débito a Caja, crédito a la cuenta por cobrar del cajero), cuenta en la sesión abierta de quien lo registra como un cobro en efectivo, y al cerrarse la sesión su total queda fijo en ella. La base de datos rechaza un reintegro mayor que lo que el cajero debe, registrado por el propio cajero o en una sesión que no es abierta ni de quien lo registra, y comprueba al confirmar que el reintegro y su partida concuerden, de modo que la partida no se anula sola; la anulación la hace otra persona que el autor y que el deudor. Los registros de un mismo cajero se ordenan con un bloqueo consultivo por cajero, tomado después de la sesión y antes de leer lo que debe.
- **Tipos de cambio (desde el tramo 16a, construido el 11 de diciembre de 2026):** cada tipo de cambio es una fila de la tabla `exchange_rate` del libro mayor (`ledger`), con la tasa en `numeric(18,6)` y su fuente (Banguat o manual con su nota); la base de datos admite uno por moneda y fecha, y el rol de la aplicación solo puede leer e insertar: un tipo registrado no se modifica ni se borra. Los documentos en moneda extranjera de los tramos siguientes copiarán la tasa que usen.
- **Saldos almacenados:** el debe y el haber de cada cuenta por período los mantiene la propia base de datos en la misma transacción que escribe las líneas; la aplicación solo puede leerlos.

Sobre esa base, la aplicación añade dos garantías. Una verificación semanal recalcula los saldos almacenados desde el diario y **alerta ante cualquier diferencia; nunca corrige en silencio**. Y la balanza, los libros y los estados financieros se leen sobre una única instantánea de los datos, de modo que saldo inicial, movimientos y totales concuerdan entre sí aunque se esté contabilizando al mismo tiempo.

El ejercicio se abre por cálculo y no mediante un asiento de cierre: las cuentas de resultados inician cada año en cero y el resultado de los años anteriores se presenta en el patrimonio.

---

## 4. Hospedaje e infraestructura

### 4.1 Topología de red

La plataforma opera en una **VPC dedicada**, segmentada en tres niveles de subredes distribuidas en **al menos dos Zonas de Disponibilidad**:

| Nivel | Contenido | Ruta a Internet |
|---|---|---|
| **Subredes públicas** | ALB, NAT Gateways | Entrada y salida vía Internet Gateway |
| **Subredes privadas de aplicación** | Spring Boot | Solo salida, vía NAT Gateway |
| **Subredes de datos** | RDS, réplicas, ElastiCache | **Ninguna** — completamente aisladas |

### 4.2 Direcciones IP estáticas

Se emplean IPs fijas en ambos sentidos del tráfico, requisito habitual para integrarse con sistemas bancarios, tributarios y de terceros:

- **Salida (egress):** los **NAT Gateways** tienen **Elastic IPs** permanentes. Todo el tráfico saliente de la plataforma se presenta ante terceros con ese conjunto reducido y estable de direcciones, que el proveedor externo puede incorporar a su propia lista de permitidos.
- **Entrada (ingress):** cuando un cliente exige una IP de destino fija, se expone el servicio mediante **Network Load Balancer con Elastic IP** o **AWS Global Accelerator**, que proporciona direcciones ancla estáticas independientes de la infraestructura subyacente.

### 4.3 Listas de permitidos por IP

El control de acceso por origen se aplica en capas sucesivas:

1. **AWS WAF** — reglas de IP a nivel de borde, con conjuntos de direcciones gestionados y bloqueo geográfico.
2. **Security Groups** — cortafuegos con estado a nivel de instancia; cada capa solo acepta tráfico del *security group* de la capa inmediatamente superior.
3. **Network ACLs** — filtrado sin estado a nivel de subred como segunda barrera.
4. **Consolas administrativas y APIs internas** — restringidas a los rangos corporativos y a la VPN de la organización.

### 4.4 Cómputo y despliegue

- Aplicaciones empaquetadas como **contenedores inmutables**, versionados y firmados en **Amazon ECR**.
- Ejecución sobre **Auto Scaling Group** (EC2) o **ECS Fargate**, con distribución obligatoria entre AZs.
- Toda la infraestructura definida como código (**Terraform**), revisada por *pull request* y aplicada por canalización automatizada. No existe modificación manual en producción.
- Entornos separados y con cuentas AWS independientes: **desarrollo → pruebas → preproducción → producción**.

---

## 5. Seguridad

### 5.1 Modelo por capas (defensa en profundidad)

| Capa | Controles |
|---|---|
| **Perímetro** | AWS WAF (OWASP Top 10, SQLi, XSS), AWS Shield contra DDoS, limitación de tasa, bloqueo geográfico |
| **Transporte** | TLS 1.2+ obligatorio, certificados gestionados por ACM con renovación automática, HSTS, cabeceras de seguridad y política CSP |
| **Red** | VPC privada, segmentación en tres niveles, security groups restrictivos, sin IPs públicas en aplicación ni datos, acceso administrativo únicamente vía AWS Systems Manager Session Manager (sin bastión SSH ni puertos abiertos) |
| **Identidad** | Autenticación centralizada, MFA obligatorio para perfiles administrativos, contraseñas con algoritmo de derivación fuerte, bloqueo por intentos fallidos, expiración de sesión |
| **Autorización** | Control de acceso basado en roles (**RBAC**) evaluado en el servidor, por perfil y por operación; el frontend nunca es la frontera de seguridad |
| **Datos** | Cifrado en reposo con **AWS KMS** (RDS, ElastiCache, S3, EBS, snapshots), cifrado en tránsito en todos los saltos, credenciales en **AWS Secrets Manager** con rotación automática |
| **Aplicación** | Consultas parametrizadas, validación de entrada, protección CSRF, codificación de salida, gestión de dependencias con análisis de vulnerabilidades |
| **Inquilinos** | `tenant_id` en cada fila, RLS forzada en PostgreSQL, inquilino tomado solo del token, claves de caché y objetos con inquilino, recursos de otro inquilino responden 404 |
| **Auditoría** | Registro inmutable de operaciones de negocio, **CloudTrail**, **GuardDuty**, **AWS Config** y **Security Hub** |

### 5.2 Gestión de identidades y accesos

- **Principio de mínimo privilegio** en roles IAM; sin credenciales estáticas en código ni en imágenes de contenedor.
- **Roles IAM asignados a la carga de trabajo**, con credenciales temporales de rotación automática.
- Acceso humano a producción mediante **elevación temporal aprobada**, con registro y expiración.
- Segregación de funciones: quien desarrolla no despliega en producción sin aprobación independiente.

### 5.3 Protección del dato

| Estado del dato | Mecanismo |
|---|---|
| En reposo | AES-256 mediante AWS KMS, con claves gestionadas por la organización y rotación anual |
| En tránsito | TLS 1.2+ extremo a extremo, incluido el tráfico interno entre capas |
| En uso | Enmascaramiento de campos sensibles en registros y trazas; prohibición de datos productivos en entornos inferiores |
| En respaldo | Snapshots cifrados, bóveda de respaldos con bloqueo de escritura |

### 5.4 Ciclo de vida seguro y verificación

- **SAST** (análisis estático), **SCA** (dependencias) y **DAST** (análisis dinámico) integrados en la canalización de CI/CD; los hallazgos críticos bloquean el despliegue.
- **Escaneo de imágenes** de contenedor previo a publicación en el registro.
- **Pruebas de penetración** por tercero independiente con periodicidad anual y tras cambios arquitectónicos relevantes.
- **Gestión de vulnerabilidades** con acuerdos de remediación: críticas ≤ 7 días, altas ≤ 30 días.

---

## 6. Escalabilidad

### 6.1 Escalado horizontal automático

El **Auto Scaling Group** crea y retira instancias automáticamente en función de métricas observadas, sin intervención manual:

| Métrica de disparo | Umbral de referencia | Acción |
|---|---|---|
| Uso de CPU | > 65 % sostenido 3 min | Añadir instancias |
| Peticiones por instancia (ALB) | > 800 req/min | Añadir instancias |
| Latencia p95 del *target group* | > 800 ms | Añadir instancias |
| Uso de CPU | < 30 % sostenido 15 min | Retirar instancias (con periodo de gracia) |

- **Capacidad mínima:** 2 instancias por capa, en AZs distintas (nunca se opera con un solo nodo).
- **Calentamiento previo:** ante eventos previsibles de alta demanda —cierre contable, facturación masiva, planilla— se aplica **escalado programado** que anticipa la capacidad antes del pico.
- Las instancias son **sin estado** (*stateless*): la sesión reside en ElastiCache y los archivos en S3, de modo que cualquier instancia puede atender cualquier petición y ser reemplazada sin impacto.

### 6.2 Escalado de la capa de datos

- **Réplicas de lectura de RDS:** las cargas de solo lectura —reportería, libros contables, tableros, exportaciones— se enrutan a réplicas dedicadas, preservando la capacidad de la instancia primaria para las transacciones. Se añaden réplicas adicionales según demanda.
- **Agrupación de conexiones** (*connection pooling*) dimensionada y con límites, evitando el agotamiento de conexiones al escalar la capa de aplicación.
- **Escalado vertical** de la instancia primaria como palanca complementaria, ejecutable en ventana de mantenimiento sin pérdida de datos.
- **Contadores almacenados:** los totales de lectura frecuente (insignias, tableros, cantidad de cuentas por familia) se mantienen como columnas contador actualizadas en la misma transacción que la fila contada, con conciliación periódica, en lugar de recalcularse con `COUNT(*)` en cada consulta. Se aplican según la frecuencia de lectura y escritura y la carga que añaden.
- **Particionado** de las tablas de mayor crecimiento (asientos contables, movimientos de inventario, bitácora) por periodo, manteniendo el rendimiento constante conforme crece el histórico.

### 6.3 Caché con ElastiCache

ElastiCache (Redis) reduce de forma directa la carga sobre la base de datos:

| Uso | Patrón | Beneficio |
|---|---|---|
| Catálogos y parámetros | *Cache-aside* con TTL largo | Elimina lecturas repetitivas de datos casi estáticos |
| Consultas de reportería | *Cache-aside* con TTL corto e invalidación por evento | Absorbe picos de tableros concurrentes |
| Sesiones de usuario | Almacén de sesión centralizado | Permite instancias sin estado y escalado libre |
| Control de concurrencia | Bloqueos distribuidos y contadores | Evita procesamiento duplicado y sustenta la limitación de tasa |

La invalidación es **explícita por evento de negocio**, no únicamente por expiración, garantizando coherencia tras cada operación que modifica el dato de origen.

### 6.4 Archivos y contenido estático

- **Amazon S3** almacena documentos, adjuntos y exportaciones, con clases de almacenamiento por antigüedad (**S3 Lifecycle**) para optimizar costo.
- La carga y descarga se realiza mediante **URLs prefirmadas de vigencia limitada**, sin que el archivo transite por los servidores de aplicación.
- **CloudFront** distribuye el contenido estático desde el borde, reduciendo latencia y descargando a la infraestructura de origen.

### 6.5 Procesamiento asíncrono

Las operaciones de larga duración —facturación masiva, cierres contables, generación de reportes extensos— se ejecutan de forma **asíncrona mediante colas (SQS)** con trabajadores dedicados y escalado independiente. La interfaz responde de inmediato y notifica al concluir; un pico de trabajo pesado nunca degrada la operación interactiva. Los libros y los estados financieros contables no lo necesitan: se responden en línea, en milisegundos, a partir de los saldos almacenados por cuenta y período, con descarga en CSV y un diseño de impresión propio. El resultado por dimensión (región, sucursal, centro de costo, línea de negocio o proyecto; incremento 11a-1, construido el 30 de noviembre de 2026) es la excepción: los saldos almacenados no llevan dimensión, así que se calcula sumando las líneas del diario por su fecha, sin saldos almacenados por dimensión y sin índice adicional; un año completo se responde en decenas de milisegundos (entre 55 y 71 ms, medidos con el volumen de tres años de una empresa de alto movimiento; decisión del 30 de noviembre de 2026). Los libros de compras y de ventas se leen de sus propios documentos. Tampoco la conciliación bancaria (incremento 10a): la importación del estado de cuenta (hasta 3 000 líneas por envío), la conciliación de líneas, el cierre del mes y su reporte se responden en línea, de forma síncrona. Tampoco la importación de los DTE recibidos de SAT (incremento 10b, construido el 28 de noviembre de 2026): el archivo se lee en el navegador y se envía como filas (hasta 2 000 por lote); el análisis de cada DTE y su registro como factura de proveedor, uno a uno o hasta 50 a la vez, se responden en línea. Desde el tramo 17-rest (construido el 10 de diciembre de 2026) el navegador lee también el reporte de SAT en XLSX y los XML de FEL, estos con las líneas de cada DTE y su receptor: el análisis compara el NIT receptor con el de la empresa, que el módulo de integraciones lee del perfil de la empresa (`org`, una dependencia nueva de ese módulo), y una equivalencia por proveedor (la descripción y la unidad de la línea con un artículo y un factor) precarga las líneas de la factura. Nada de eso contabiliza: el registro sigue siendo el de una factura de proveedor. El libro de ventas lee cada DTE por su fecha de registro con su propio índice; el índice anterior por fecha de venta, que ya no leía nadie, se eliminó el 10 de diciembre de 2026, una escritura menos en cada certificación y anulación.

---

## 7. Alta disponibilidad y tolerancia a fallos

### 7.1 Redundancia por componente

| Componente | Estrategia de redundancia | Comportamiento ante fallo |
|---|---|---|
| Capa de aplicación | ≥ 2 instancias en AZs distintas tras el ALB | El ALB retira la instancia no sana y el ASG la reemplaza automáticamente |
| Zona de Disponibilidad | Despliegue Multi-AZ | El tráfico se concentra en las AZ sanas; el ASG restablece la capacidad |
| Base de datos | **RDS Multi-AZ** con réplica en espera síncrona | Conmutación automática, típicamente en 1–2 minutos, sin cambio de *endpoint* |
| Réplicas de lectura | Múltiples réplicas tras un *endpoint* de lectura | Si una réplica falla, se excluye; la aplicación puede degradar a la primaria |
| Caché | Grupo de replicación con conmutación automática | Ante fallo total, la aplicación opera contra la base de datos (rendimiento menor, servicio continuo) |
| Almacenamiento | S3 con durabilidad de **11 nueves**, replicación entre regiones | Sin punto único de fallo |
| DNS | Route 53 con verificaciones de salud | Enrutamiento a destinos sanos |

### 7.2 Patrones de resiliencia en la aplicación

- **Verificaciones de salud diferenciadas:** *liveness* (¿el proceso vive?) y *readiness* (¿puede atender tráfico?), de modo que una instancia iniciando o saturada no reciba peticiones.
- **Tiempos de espera explícitos** en toda llamada saliente; ninguna operación queda bloqueada indefinidamente.
- **Esperas de bloqueo acotadas en la base de datos:** una transacción que no obtiene un bloqueo en pocos segundos se abandona y el usuario recibe la indicación de reintentar; ninguna petición retiene conexiones esperando indefinidamente.
- **Reintentos con retroceso exponencial y *jitter*** exclusivamente en operaciones idempotentes.
- **Cortacircuitos** (*circuit breakers*) ante integraciones externas: si un tercero se degrada, se aísla la falla y se responde con degradación controlada en lugar de propagar el error.
- **Mamparos** (*bulkheads*): grupos de hilos y conexiones separados por dependencia, para que la saturación de una integración no consuma los recursos de toda la aplicación.
- **Degradación elegante:** ante indisponibilidad de un componente no crítico —por ejemplo, la caché o un servicio de terceros— la plataforma continúa operando con funcionalidad reducida y lo comunica explícitamente al usuario.

### 7.3 Despliegue sin interrupción

Los despliegues se realizan mediante estrategia **azul/verde** o **canario**: la nueva versión se levanta en paralelo, supera verificaciones de salud y recibe tráfico progresivamente. Ante desviación en las métricas, la **reversión es automática**. No existe ventana de indisponibilidad planificada por despliegue.

### 7.4 Objetivos de recuperación

| Escenario | RTO | RPO |
|---|---|---|
| Fallo de una instancia de aplicación | < 2 min (automático) | 0 |
| Fallo de una Zona de Disponibilidad | < 5 min (automático) | 0 |
| Fallo de la instancia primaria de base de datos | 1–2 min (conmutación automática) | ≈ 0 (réplica síncrona) |
| Corrupción lógica o borrado accidental | ≤ 30 min | ≤ 5 min (recuperación a punto en el tiempo) |
| Pérdida completa de región | ≤ 4 h | ≤ 1 h (respaldos replicados entre regiones) |

---

## 8. Respaldos, retención y recuperación ante desastres

### 8.1 Esquema de respaldo

| Elemento | Mecanismo | Frecuencia | Retención |
|---|---|---|---|
| Base de datos | Snapshots automáticos de RDS | Diaria | 35 días |
| Base de datos | **Recuperación a punto en el tiempo (PITR)** mediante registros de transacción | Continua | 35 días |
| Base de datos | Snapshots manuales de cierre | Mensual y anual | 12 meses / 7 años |
| Archivos | Versionado de objetos en S3 | Continua | Según política de retención |
| Copia externa | **AWS Backup** hacia bóveda cifrada en **otra región** | Diaria | 90 días |
| Configuración | Estado de infraestructura en repositorio Terraform | Por cambio | Histórico completo |

### 8.2 Protección frente a incidentes de seguridad

El diseño asume explícitamente el escenario de **compromiso de credenciales o ransomware**:

- **Bóveda de respaldos aislada** en cuenta AWS separada, con permisos independientes de los de producción: un atacante con control de la cuenta productiva **no puede eliminar los respaldos**.
- **S3 Object Lock** en modo de cumplimiento sobre las copias críticas: inmutables durante el periodo de retención, incluso para el usuario raíz.
- **Versionado y eliminación con MFA** en los buckets sensibles.
- **Detección** mediante GuardDuty y alertas sobre patrones anómalos —volumen inusual de lecturas, borrados masivos, accesos desde geografías no habituales.
- **Aislamiento y contención:** procedimiento documentado de revocación de credenciales, rotación de secretos, aislamiento de red y restauración desde punto anterior al compromiso.

### 8.3 Verificación de la recuperación

Un respaldo no verificado no se considera un respaldo. Se ejecutan **pruebas de restauración trimestrales** sobre un entorno aislado, midiendo y documentando el RTO y el RPO efectivamente alcanzados, con revisión formal de las desviaciones.

---

## 9. Observabilidad y operación

| Ámbito | Herramienta | Uso |
|---|---|---|
| Métricas | **Amazon CloudWatch** | Utilización, latencia, tasa de error, saturación |
| Registros | **CloudWatch Logs** centralizado | Registro estructurado con identificador de correlación |
| Trazas | **AWS X-Ray** | Trazabilidad distribuida extremo a extremo |
| Auditoría | **CloudTrail** | Toda acción sobre la infraestructura, inalterable |
| Seguridad | **GuardDuty · Security Hub · AWS Config** | Detección de amenazas y desviación de configuración |
| Alertas | CloudWatch Alarms → guardia 24/7 | Escalamiento por severidad |

**Indicadores de servicio (SLO) monitorizados:** disponibilidad, latencia p95 y p99, tasa de error por endpoint, retraso de replicación, tasa de aciertos de caché y profundidad de las colas asíncronas. Todo incidente relevante concluye con un **análisis de causa raíz sin señalamiento de culpables** y acciones correctivas con responsable y fecha.

**Depuración programada:** una tarea nocturna elimina, por lotes y con una sola instancia activa a la vez, lo que ya cumplió su propósito: sesiones y sus *refresh tokens* 90 días después de terminadas, registros de bloqueo de acceso un día después del último intento fallido y claves de idempotencia a las 24 horas. Las funciones de depuración rechazan cualquier fecha de corte que pudiera alcanzar datos vigentes.

---

## 10. Preguntas frecuentes de dirección tecnológica

**¿Qué ocurre si se cae una Zona de Disponibilidad completa?**
El servicio continúa. La capa de aplicación opera en al menos dos AZs y el balanceador deja de enviar tráfico a la zona afectada; la base de datos conmuta automáticamente a su réplica en espera en otra AZ. La recuperación es automática y no requiere intervención manual.

**¿Puede la base de datos ser alcanzada desde Internet?**
No. RDS y ElastiCache residen en subredes sin ruta a Internet y sin dirección pública. Solo aceptan conexiones originadas en el *security group* de la capa de servicios. El acceso administrativo se realiza a través de Systems Manager, sin puertos SSH ni bastiones expuestos.

**¿Cómo se comporta el sistema ante un pico de carga inesperado?**
El autoescalado añade instancias al superarse los umbrales de CPU, latencia o peticiones por instancia. ElastiCache absorbe la lectura repetitiva y las réplicas de lectura sostienen la reportería. El trabajo pesado se desvía a procesamiento asíncrono, de modo que la operación interactiva no se degrada.

**¿Existe algún punto único de fallo?**
No en el camino crítico. Cada componente cuenta con redundancia en al menos dos Zonas de Disponibilidad, y las dependencias no críticas —como la caché— cuentan con degradación controlada.

**¿Con qué rapidez se recupera un borrado accidental de datos?**
Mediante recuperación a un punto en el tiempo, con granularidad de segundos dentro de la ventana de 35 días. El procedimiento estándar restaura sobre una instancia paralela para validar antes de promover, con RTO objetivo de 30 minutos.

**¿Cómo se garantiza que un atacante no destruya también los respaldos?**
Los respaldos residen en una cuenta AWS distinta, con permisos separados y bloqueo de objeto en modo cumplimiento. Ni siquiera con control total de la cuenta de producción es posible alterarlos o eliminarlos durante su periodo de retención.

**¿Cómo se integra la plataforma con sistemas de terceros que exigen IP fija?**
El tráfico saliente se presenta con las Elastic IPs permanentes de los NAT Gateways, que el tercero incorpora a su lista de permitidos. Para tráfico entrante con IP de destino fija se emplea Network Load Balancer con Elastic IP o AWS Global Accelerator.

**¿Los despliegues implican indisponibilidad?**
No. Se emplea despliegue azul/verde o canario con reversión automática ante desviación de métricas.

**¿Dónde residen los datos?**
En la región AWS acordada contractualmente, con respaldos replicados a una región secundaria del mismo ámbito jurisdiccional, conforme a los requisitos de residencia de datos aplicables.

**¿Cómo se evita que un cliente vea datos de otro?**
Todos los datos de un cliente llevan su identificador de inquilino y PostgreSQL aplica seguridad a nivel de fila: incluso un error de programación en una consulta no puede devolver filas de otro inquilino. El inquilino se obtiene solo del token autenticado, y las claves de caché y archivos lo incluyen.

**¿Se puede restaurar los datos de un solo cliente?**
Los respaldos son de la base de datos completa. Para un solo cliente se restaura una copia paralela y se extraen sus filas; si un contrato exige restauración independiente, el inquilino puede trasladarse a una base de datos dedicada.

**¿Cómo se controla quién accede a qué dentro de la aplicación?**
Mediante control de acceso basado en roles evaluado **siempre en el servidor**, por perfil y por operación. La interfaz oculta lo no autorizado por usabilidad, pero la decisión de autorización nunca reside en el cliente.

---

## 11. Hoja de ruta de evolución

| Horizonte | Iniciativa | Beneficio esperado |
|---|---|---|
| Corto plazo | Ampliación de cobertura de caché y afinamiento de índices | Reducción de latencia y de carga sobre la primaria |
| Corto plazo | Automatización de pruebas de restauración | Verificación continua de RTO y RPO |
| Mediano plazo | Particionado de tablas históricas de mayor volumen | Rendimiento estable ante crecimiento del histórico |
| Mediano plazo | Réplica de lectura entre regiones | Reducción del RTO regional |
| Mediano plazo | Enrutador de fuente de datos para base dedicada por inquilino (bajo contrato) | Aislamiento físico opcional sin cambiar la lógica |
| Largo plazo | Extracción de dominios de alta carga a servicios independientes | Escalado y despliegue granular por dominio |

---

## Anexo A — Glosario

| Término | Definición |
|---|---|
| **AZ (Zona de Disponibilidad)** | Centro de datos físicamente independiente dentro de una región AWS |
| **RTO** | Tiempo máximo aceptable para restablecer el servicio tras una interrupción |
| **RPO** | Volumen máximo aceptable de pérdida de datos, medido en tiempo |
| **PITR** | Recuperación de la base de datos a un instante específico del pasado |
| **Cache-aside** | Patrón en que la aplicación consulta la caché y, ante ausencia, lee del origen y repuebla |
| **Azul/verde** | Despliegue con dos entornos paralelos y conmutación de tráfico entre ellos |
| **Cortacircuitos** | Mecanismo que interrumpe llamadas a una dependencia degradada para evitar propagar la falla |
| **Idempotencia** | Propiedad por la cual repetir una operación produce el mismo resultado que ejecutarla una vez |
| **Inquilino** | Cliente de la plataforma, con una entidad legal y su propia contabilidad |
| **RLS** | Seguridad a nivel de fila: la base de datos filtra las filas visibles según el inquilino de la transacción |
| **WAF** | Cortafuegos de aplicación web que filtra tráfico malicioso antes de alcanzar la aplicación |

---

*Documento sujeto a revisión periódica. Los umbrales, retenciones y objetivos de nivel de servicio aquí expresados constituyen la configuración de referencia y se ajustan a los compromisos contractuales vigentes con cada cliente.*
