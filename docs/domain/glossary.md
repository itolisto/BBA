# Glossary: Spanish domain ↔ English identifier

Add a term here before using it in code, a use case or a rule. Code identifiers use the English column; UI and client docs use the Spanish one.

| Español | English identifier | Notes |
|---|---|---|
| Partida (de diario) | `journalEntry` | Prototype `partidas` |
| Libro diario | `journal` | |
| Mayor general | `generalLedger` | |
| Plan de cuentas / nomenclatura | `chartOfAccounts` | Official V41, 9 digits |
| Cuenta de mayor (S) / de movimiento (M) | `groupAccount` / `postingAccount` | `rol` S/M |
| Período contable | `accountingPeriod` | ABIERTO / CERRADO |
| Debe / Haber | `debit` / `credit` | |
| Balance de comprobación | `trialBalance` | |
| Estado de resultados | `incomeStatement` | |
| Balance general | `balanceSheet` | |
| Proveedor | `supplier` | |
| Cliente | `customer` | |
| Socio de negocio | `businessPartner` | |
| Orden de compra (OC) | `purchaseOrder` | |
| Factura de proveedor | `supplierInvoice` | |
| Cuentas por pagar / por cobrar | `accountsPayable` / `accountsReceivable` | Cartera = receivables portfolio |
| Retención ISR | `isrWithholding` | |
| Nota de crédito / débito | `creditNote` / `debitNote` | |
| Facturación masiva | `batchBilling` | |
| Cajón lateral | `sideDrawer` | UI term |
| Centro de costo / de ganancia | `costCenter` / `profitCenter` | |
| Dimensión | `dimension` | |
| Activo fijo | `fixedAsset` | |
| Nómina | `payroll` | |
| Tipo de cambio | `exchangeRate` | Banguat |
| Bitácora | `auditLog` | Table `audit_event` (ADR-0010) |
| Clave de idempotencia | `idempotencyKey` | Header `Idempotency-Key` (ADR-0009) |
| Permiso / perfil | `permission` / `profile` | Code `<resource>.<action>`; registry `backend/PERMISSIONS.md` |
| Tarea (proceso largo) | `job` | Async operation polled at `/api/v1/jobs/{id}` |
| Aprobación / plan de autorización | `approval` / `approvalPlan` | 3 steps |
| Inquilino (cliente SaaS) | `tenant` | Not the prototype's "company" |
| Empresa / sociedad | `company` | The tenant's single legal entity (ADR-0004); no separate company scope |
| Agencia / sucursal / región | `agency` / `branch` / `region` | |
| DTE / FEL | `dte` / `fel` | Electronic tax document |
| NIT | `nit` | Guatemalan tax id |
