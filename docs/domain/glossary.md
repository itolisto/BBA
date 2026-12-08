# Glossary: Spanish domain ↔ English identifier

Add a term here before using it in code, a use case or a rule. Code identifiers use the English column; UI and client docs use the Spanish one.

| Español | English identifier | Notes |
|---|---|---|
| Partida (de diario) | `journalEntry` | Prototype `partidas` |
| Movimiento (línea de una partida) | `journalEntryLine`; a count of them is `lineCount` | One debit or credit on one account. "Movimientos registrados" on the account card counts them in any state (UC-COA-003); "Partidas" on the periods screen counts entries (`entryCount`, UC-PER-001) |
| Libro diario | `journal` | The report that lists it is `journalBook` (UC-FIN-002) |
| Libro mayor | `generalLedger` | The movements of one account with a running balance (UC-FIN-003). The screen "Libro mayor" also shows the Mayor general (UC-FIN-010) under its scope "Todas las cuentas" or "Rango de cuentas" |
| Balanza de comprobación | `trialBalance` | Opening, movements and closing of every account for any range of dates within one fiscal year (UC-FIN-001; whole months until slice 18a) |
| Estado de cambios en el patrimonio | `equityChanges` | UC-FIN-006 |
| Resultados de ejercicios anteriores | `priorYearsResult` | The net result of the years before the one reported, shown in equity; computed, never posted (BR-FIN-007) |
| Mayor general | `generalLedgerBook` | The general ledger of every posting account, or of a range of codes ("Rango de cuentas", `accountFrom`, `accountTo`), one block per account: "Saldo anterior", its lines with the running balance, "Totales · saldo final"; a block that runs past a page goes on with "saldo trasladado" (UC-FIN-010, BR-FIN-011) |
| Comparativo | `comparative` | The column of a statement for another period the user picks, computed by the same rules: a range of months before the income statement's, a month-end before the balance sheet's (BR-FIN-010). "Sin datos" when that period has no journal line |
| Variación | `variation` | Current less comparative, in Q; and in % of the comparative's absolute value (`variationBp`, basis points), empty when the comparative is zero (BR-FIN-010) |
| Plan de cuentas / nomenclatura | `chartOfAccounts` | Official V41, 9 digits |
| Origen de la cuenta: oficial / propia | `origin`: `OFFICIAL` / `COMPANY` | An account of the official catalogue, or one the company added below it ("cuenta propia"; the prototype's "extensión local", BR-COA-006) |
| Subcuenta | `subAccount` | An account below another in the chart; "Nueva subcuenta" creates one (UC-COA-005) |
| Cuenta de mayor (S) / de movimiento (M) | `groupAccount` / `postingAccount` | `rol` S/M |
| Período contable | `accountingPeriod` | A calendar month of a fiscal year; status codes `FUTURE` / `OPEN` / `CLOSED` (labels Por abrir / Abierto / Cerrado; `FUTURE` since slice 13a, BR-PER-006) |
| Período por abrir | `FUTURE` (status of `accountingPeriod`) | A month the calendar has not reached: nothing posts into it; it opens on its own when the month starts (BR-PER-006, ADR-0023) |
| Cierre forzado | `forced` (column of `accounting_period`); `forcedClose` | The close the system does on its own, without waiting for any check: the month two back, a reopening past its limit (BR-PER-007, slice 13b) |
| Cerrado con pendientes | `closedWithPending` | A month the forced close closed while a blocking check failed; the control centre shows it until its pending items are resolved (BR-PER-007, c-71 a) |
| Verificaciones del cierre (bloqueante / aviso) | `closeChecks`; `CloseCheck` with `severity` `BLOCKING` / `WARNING` | What each module says about a month before it closes: a blocking check refuses the manual close, a warning asks for confirmation (BR-PER-008, UC-PER-006) |
| Reapertura (de un período) | `reopenRequest`, table `period_reopen_request`; statuses `PENDIENTE`, `APROBADA`, `RECHAZADA` | A request with a reason to reopen a closed month, approved or rejected by another holder of `period.reopen`; approved, the month is open until `reopenUntil` ("Reabierto hasta"), at most the end of the 7th day (BR-PER-009). Not the bank statement's reopening |
| Fecha límite de diciembre | `decemberOpenUntil` (company setting, table `period_setting`) | The date until which December stays open for the year-end work; default 31 March of the next year (provisional a-60; read by 13b's forced close) |
| Debe / Haber | `debit` / `credit` | |
| Balance de comprobación | `trialBalance` | |
| Estado de resultados | `incomeStatement` | |
| Balance general | `balanceSheet` | |
| Proveedor | `supplier` | Statuses `PENDIENTE_VALIDACION` ("Pendiente de revisión"), `PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`, `BLOQUEADO` (BR-SUP-003) |
| Razón social / nombre comercial | `legalName` / `tradeName` | A supplier's names (UC-SUP), and since slice 23a the company's own, on its profile (UC-ORG-001) |
| Productos o servicios que suministra | `products` | Free text, searched by the supplier list |
| Régimen de ISR / régimen de IVA | `isrRegime` / `vatRegime` | A supplier's tax regimes (BR-SUP-008): ISR `UTILIDADES`, `OPCIONAL_SIMPLIFICADO`, `PEQUENO`, `EXENTO`, `NO_RESIDENTE`, `OTRO`; IVA `GENERAL_12`, `PEQUENO`, `EXENTO`, and since slice T-SUP `NO_APLICA` "No aplica (exterior)", for a supplier `EXTERIOR` only. Chosen by the capturer, no default (2026-12-08) |
| Origen del proveedor: local / del exterior | `origin`: `LOCAL` / `EXTERIOR` | Fixed when the supplier is created (BR-SUP-022, slice T-SUP, 2026-12-08). A local supplier is in Guatemala and has a NIT; one from abroad has a country other than GT and a foreign tax id. V231's codes `PL-`/`PE-` are not ported: both keep `PRV-YYYY-NNNNNN` |
| País (del proveedor) | `country` | ISO 3166 alpha-2, upper case; `GT` for `LOCAL`, never `GT` for `EXTERIOR` (BR-SUP-022) |
| Identificación tributaria extranjera | `foreignTaxId`; column `foreign_tax_id` | A supplier from abroad's tax id in its country (the counterpart of the NIT), unique per country among the company's suppliers; stored upper case, letters and digits only (spaces, dots, dashes and slashes removed), 1 to 30 characters (BR-SUP-007 as revised 2026-12-08) |
| Proveedores del exterior (rol contable) | `SUPPLIERS_FOREIGN` | The system role naming the payables account of every supplier `EXTERIOR` (BR-COA-007, BR-SUP-010; provisional 211010105, the accountant to confirm) |
| Documento del proveedor | `supplierDocument`; table `supplier_document` | A file kept on the supplier's page, tab "Documentos": PDF, JPEG, PNG or WebP up to 10 MB, with a free name; removed with a reason, never deleted (BR-SUP-020) |
| Tercero autorizado | `authorisedThirdParty` (`thirdParty` in paths and the web); table `authorised_third_party` | A person a supplier authorises to collect its cheques (an agent, a relative); number `TE-YYYY-NNNNNN`; requested with a proof, approved by another person, never changed, inactivated with a reason (BR-SUP-021). Statuses `PENDIENTE_APROBACION` "Pendiente de aprobación", `ACTIVO`, `RECHAZADO`, `INACTIVO`. A real case is still to be confirmed with the client (N-8) |
| Prueba de la autorización | `proof`; column `proof_file_id` | The scanned letter or power a third party's request carries (BR-SUP-021), under the documents' policy (BR-SUP-020) |
| DTE SAT recibidos (pestaña del proveedor) | `receivedDtes` | The received DTEs of one NIT across the import batches, each with its analysis state and linked invoice (UC-INT-008); a tab of a local supplier's page |
| Retención de ISR (modo) | `isrWithholdingMode` | `NO_APLICA` "No automática", `AUTO` "Automática según perfil", `MANUAL` "Revisión manual" |
| Pago directo de ISR | `isrPaidDirectly` | The supplier pays its ISR itself, so nothing is withheld |
| Perfil fiscal verificado (RTU) | `fiscalVerified` | Cleared when the NIT changes (BR-SUP-009) |
| Documentación legal / due diligence / conflicto de interés | `legalDocsReviewed` / `dueDiligenceDone` / `conflictOfInterestReviewed` | Qualification marks (BR-SUP-006) |
| Tipo de compra habitual | `usualPurchaseType` | `INVENTARIO`, `ACTIVO` (activo fijo), `GASTO` (gasto o servicio) |
| Centro de costo sugerido | `suggestedCostCenter` | A supplier's cost centre for its purchases |
| Límite de crédito / días de crédito | `creditLimit` / `creditDays` | Cents / days |
| Método de pago | `paymentMethod`; on a supplier payment `method` | `TRANSFERENCIA`, `ACH`, `CHEQUE`, `ELECTRONICO`. The supplier's is the default of its payments; the three electronic ones need verified bank details (BR-PAY-015) |
| Banco / tipo de cuenta / número de cuenta / beneficiario | `bankName` / `bankAccountType` / `bankAccountNumber` / `beneficiary` | Account type `MONETARIA`, `AHORRO`. With the payment method, the supplier's bank details (BR-SUP-001) |
| Cuentas contables del proveedor | `debitAccount`, `vatCreditAccount`, `payablesAccount`, `isrWithheldAccount`, `paymentAccount` | "DEBE · Cuenta principal", "DEBE · IVA crédito", "HABER · Proveedores", "HABER · ISR retenido", "PAGO · Cuenta bancaria"; empty means the system account of the role (BR-SUP-006) |
| Datos bancarios verificados | `bankVerified` | Cleared when the bank details or the payment method change (BR-SUP-009) |
| Ronda de aprobación | `approvalRound`; its number of steps is `stepCount` | One pass of an object through submission, validation and final approval; a sensitive change starts a new one (ADR-0017). `stepCount` is 2 (validation, then approval) or 1 (approval straight after the submission), fixed by the database when the round opens (ADR-0017, amendment 2) |
| Validar (revisar) / aprobar / rechazar | `validate` / `approve` / `reject` | The steps of a round; "Revisión" in the UI for validation |
| Inactivar (dar de baja) / bloquear / reactivar | `deactivate` / `block` / `reactivate` | A supplier stopped for no new purchases (`INACTIVO`) or for a concern (`BLOQUEADO`) (BR-SUP-005) |
| Cliente | `customer` | A company's customer, approved before sales use it; code `CLI-YYYY-NNNNNN`; table `customer` (UC-CLI, BR-CLI-001) |
| Tipo de cliente | `customerType` | `EMPRESA` (empresa o entidad), `FUNDACION` (fundación o entidad especial), `GOBIERNO` (entidad pública), `OTRO`; `CONSUMIDOR_FINAL` only on the consumer final (BR-CLI-007) |
| Cliente de crédito / de contado | `creditEnabled` true / false | With credit, a limit and days above zero; on cash, both zero (BR-CLI-003) |
| Exento de IVA / afecto a IVA | `vatExempt` true / false | An exempt customer's sales carry no IVA debit (BR-SAL-005, BR-SAL-007) |
| Constancia de exención (número) / vigencia | `exemptionDocument` / `exemptionValidUntil` | The document that exempts a customer from IVA and the last day it is in force; required when exempt (BR-SAL-007) |
| Cuentas contables del cliente | `receivablesAccount`, `salesAccount`, `vatDebitAccount` | "DEBE · Clientes / CxC", "HABER · Ventas", "HABER · IVA débito fiscal"; empty means the system account of the role, an own one stands beside the role's (BR-CLI-012) |
| Sucursal predeterminada (de un cliente) | `defaultBranch` | With `costCenter`, `businessLine` and `project`, the customer's default dimensions for its sales |
| Inactivar o bloquear (un cliente) | `stop` (endpoint `…/stop`) | A customer stopped for no new sales (`INACTIVO`) or for a concern (`BLOQUEADO`); reactivated as a supplier (BR-CLI-008) |
| Venta / factura de venta | `sale`; table `sale` | A sale invoice (DTE type FACT) issued to a customer or the consumer final, posted at once; number `VTA-YYYY-NNNNNN` (UC-SAL, increment 7b-1) |
| Estado de la venta: Emitida / Anulada | `status`: `EMITIDA` / `ANULADA` | Whether the sale stands in the books; the FEL state says why it was annulled (BR-SAL-010) |
| Estado FEL: Pendiente de certificar / Certificada / Rechazada / Anulación pendiente / Anulada | `felStatus`: `PENDIENTE` / `CERTIFICADO` / `RECHAZADO` / `ANULACION_PENDIENTE` / `ANULADO` | The sale's standing with the certifier (BR-SAL-010, BR-SAL-011, ADR-0018); "Pendiente de certificar" is a sale committed and sent, still without a DTE |
| Certificación / anulación del DTE | `certify` / `cancel` (`sales.api.FelCertifier`), `find` | The certifier's authorisation of a DTE and its cancellation; `find` asks whether the certifier already holds a DTE for the sale's reference (ADR-0018) |
| Bandeja de certificación | `saleFelOutbox`, table `sale_fel_outbox` | The pending requests to the certifier (certify, cancel), retried by the worker `SaleFelWorker` |
| Receptor (del DTE) | `receiver` (`nit`, `name`) | Who the DTE names, as issued: the customer's NIT and legal name, or `CF` and "Consumidor Final" |
| Condición de la venta: Contado / Crédito | `condition`: `CONTADO` / `CREDITO` | Only a credit sale is a receivable (user, 2026-11-24) |
| Recibido en: Caja / tarjeta / cuenta bancaria | `receivedIn` (`CASH`, `CARD` from 7d, `BANK_ACCOUNT`) | Where a cash sale's money is debited: the `CASH` system account, the `CARD_RECEIVABLES` one for a card, or a bank account's ledger account (BR-SAL-014, BR-POS-003) |
| Precio de lista / precio unitario | `listPrice` / `unitPrice` | The product's price for the quantity at the sale's branch (since slice 12d: the branch's price, else the tier, BR-INV-024, BR-INV-006) and the price the seller charged, IVA included |
| Descuento (de la venta) | `discount` | One amount for the whole sale, shared among its lines before IVA (BR-SAL-006) |
| Partida de venta / partida de costo | entry purposes `MAIN` / `COST` (type `VE`) | A sale's two entries (BR-SAL-014, BR-SAL-015) |
| Costo de venta (de una línea) | `cost` | The value a product line's stock exit took at the average cost (BR-SAL-015) |
| Venta / Anulación de venta (movimiento de inventario) | `VENTA` / `ANULACION_VENTA` | A sale's stock exit and its exact return at a void or rejection (BR-INV-013) |
| Saldo por cobrar / cartera abierta / disponible | `receivablesBalance` / `receivablesTotal` / available | A customer's balance on its credit sales (C-005, BR-CLI-005), the company's total, and the credit limit less the balance |
| Libro de ventas | `salesBook` | The month's DTEs issued, with base and IVA and the monthly summary (UC-SAL-005, BR-REP-002) |
| Libro de compras | `purchaseBook` | The month's live supplier invoices, by invoice (DTE) date, with their bases, IVA and the monthly summary (UC-REP-001, BR-REP-002, BR-REP-004) |
| Compras / Servicios / Activos fijos (columnas del libro de compras) | `goodsBase` / `servicesBase` / `fixedAssetsBase` | The bases of an invoice's `INVENTARIO`, `GASTO` and `ACTIVO_FIJO` lines (BR-REP-004; on screen the fixed assets are added into "Compras" until the accountant's a-24, their own column in the API and the CSV: D2, UseCase-REP.md) |
| No genera crédito / Pequeño contribuyente (columnas del libro de compras) | `noCredit` / `smallTaxpayer` | The total of an invoice that claims no IVA credit, in one of the two (BR-REP-004) |
| Tipo de DTE inferido | `dteTypeInferred`; column `dte_type_inferred` | A supplier invoice recorded before slice 11a-1 whose DTE type the migration inferred (from its IVA credit and its supplier's regime), not read from its DTE; shown "Tipo inferido" and with an asterisk in the purchases book |
| NIT y nombre del proveedor (en la factura) | `supplierNit` / `supplierName`; columns `supplier_nit` / `supplier_name` | The supplier's NIT and legal name copied onto its invoice at recording, as a sale keeps its receiver (decision D3, 2026-11-28) |
| Preliminar | `preliminary` | A report whose format or composition rules wait for the accountant: the statements (BR-FIN-004..006) and the purchases book (a-24) |
| Resultado por dimensión (por región, sucursal, centro de costo, línea de negocio, proyecto) | `resultsByDimension`; the kind `kind` (`regions`, `branches`, `cost-centers`, `business-lines`, `projects`) | The result of a range of months by the value of one kind (UC-REP-002, BR-REP-005) |
| Ingresos / Costos / Gastos / Financieros / Resultado (por dimensión) | `income` / `cost` / `expenses` / `financial` / `result` | Sums of the income statement's sections (UC-REP-002) |
| % participación | `incomeShareBp` | A row's income over the total income, in basis points (UC-REP-002) |
| Sin asignar | `value: null` (unassigned) | The row of the lines that carry no value of the kind; no value is guessed (BR-DIM-002, BR-REP-005) |
| Inicio (página de inicio) | `dashboard` | The landing after sign-in: the company's key figures, each tile only for whoever may read its data (UC-REP-003, BR-REP-008); it replaces the prototype's Inicio Ejecutivo, Panel de Control and Gerencia |
| Próximamente | `soon` (a rail entry of kind `soon`) | The tag of a menu entry for a screen V136 has and this system has not built yet: greyed out, no link, no permission, never focusable. It disappears when an area declares an entry with the same id (ADR-0020) |
| Reportería | `reports` (the rail group) | V136's menu group of the books, the statements and the result by dimension; the books are also listed under Finanzas y Contabilidad, as in V136 (ADR-0020) |
| Por atender | `pending`; each line a `kind` with its `count` | The card of the home page with the work waiting for the person: approvals they may take, cash closes to review, sales waiting on the certifier, DTE rows with an alert, products under the minimum (UC-REP-004, BR-REP-009) |
| Ventas netas | `netSales` | The income statement's net sales (`NET_SALES`, BR-FIN-004), on the dashboards from January 1 to the date (BR-REP-006) |
| Margen bruto / margen neto | `grossMarginBp` / `netMarginBp` | (Net sales − cost of sales) ÷ net sales, and the result ÷ net sales, in basis points (BR-REP-006) |
| Liquidez corriente | `currentRatio` | Activo corriente (group 11) ÷ Pasivo corriente (group 21) at a date, in basis points (× 10 000) (BR-REP-006) |
| Prueba ácida | `quickRatio` | (Activo corriente − Inventarios, group 113) ÷ Pasivo corriente, in basis points (BR-REP-006) |
| Nivel de un indicador: Sano / Atención / Riesgo | `level`: `GOOD` / `WARNING` / `BAD` | The level of a margin or ratio against its two thresholds (BR-REP-007); the prototype's `metricClass` |
| Caja y bancos (indicador) | `cashAndBanks` | The balance of the account the role `CASH` names and of every bank account's ledger account (UC-REP-003) |
| Inventario valorizado | `inventory` (`amount`) | The value of the stock of every product at every branch at a date (UC-REP-003; UC-INV-006, UC-INV-007) |
| Junta directiva (vista) | `board` | The board's view of a year: the opened years compared, the income by region, the year's key figures; printed (UC-REP-005) |
| Resultados mensuales | `monthlyResults`; each month in `months` (`month` as `YYYY-MM`) | The income statement's sections month by month at a date, January to the date's month, the last month cut at the date, adding up to the year's figures (UC-REP-007, BR-REP-011); drawn as "Ventas y resultado por mes" on "Inicio" and "Junta directiva" |
| Gráfica (de columnas, de barras) / Ver tabla | `chart` (`bba-column-chart`, `bba-bar-chart`); its table view | A chart of figures a page already reads, with "Ver tabla" showing the same figures as a table (slice 11b; design system, `components.md`, "Charts") |
| Centro de control | `controls` | The periods and what holds their close, the last weekly balance check, the documents waiting for an outside party or a second person (UC-REP-006, BR-REP-010) |
| Verificación semanal de saldos | `balanceCheck` (UC-REP-006's section; table `balance_check_run`) | The ledger's weekly comparison of the stored balances with the journal lines; each run stored with its result `OK` "Sin diferencias", `DIFFERENCES`, `FAILED` (`UseCase-JRN.md`, "The weekly balance check") |
| Cobro / recibo de cobro | `receipt`; table `receipt` | What a customer paid, recorded by the treasurer or the accountant and applied to its certified credit sales; number `REC-YYYY-NNNNNN`; posts its entry `IN` at once, no approval (UC-SAL-007..010, increment 7b-2) |
| Estado del cobro: Contabilizado / Anulado | `status`: `CONTABILIZADO` / `ANULADO` | Receipt `status` (BR-SAL-017, BR-SAL-020); Anulado: voided by a finance manager, its entry reversed, terminal, keeps its number |
| Estado del cobro: Devuelto | `status`: `DEVUELTO` | Designed with increment 10a-2 (backend and web built 2026-11-27, stage 2): a `CHEQUE` receipt whose cheque the bank returned unpaid; its entry stays, its applications stop counting; back to `CONTABILIZADO` when its return is voided (BR-SAL-022) |
| Cheque devuelto / devolución (de un cobro) | `receiptReturn`, table `receipt_return`; document `RECEIPT_RETURN`; on the receipt `return`, `returns` | The record that the bank returned a receipt's cheque: posts `EG` mirroring the receipt's entry (credit the bank, debit each sale's receivables account), dated the return day; `status` `REGISTRADA` ("Registrada") or `ANULADA` ("Anulada", its record voided by another person, UC-SAL-012); "Registrar cheque devuelto", "Anular devolución" (UC-SAL-011, BR-SAL-022, designed with 10a-2, backend and web built 2026-11-27) |
| Registrar cheque devuelto | `return` (action); permission `receipt.return` | UC-SAL-011; `TESORERIA`, `FIN_GER`, `ADMIN` (designed with 10a-2, declared and seeded with its backend, 2026-11-27; on screen since the web, the same day) |
| Registrar / anular (un cobro) | `record` / `void` | `receipt.create` records; `receipt.void` voids (UC-SAL-009, UC-SAL-010) |
| Forma de cobro: Efectivo / Transferencia / Depósito / Cheque | `form`: `EFECTIVO` / `TRANSFERENCIA` / `DEPOSITO` / `CHEQUE` | Where a receipt's money is debited: the `CASH` system account for cash, a bank account's ledger account for the others (BR-SAL-018) |
| Aplicación (de un cobro a una factura) / monto aplicado / abono | `receiptApplication`, table `receipt_application`; in the API `applications` with `amount` | The part of a receipt applied to one sale; the prototype's "Abono a cuenta por cobrar" |
| Saldo de la venta / Pagada / con saldo | `balance` / `open` | A live credit sale's total less its posted receipts, computed, never stored (BR-SAL-017); "Pagada" is the UI's word for a balance of 0; "Con saldo" a balance above 0 |
| Monto recibido / por aplicar | `amount` / unapplied | A receipt's amount and what is left to apply, which must be 0 (no advance, BR-SAL-017) |
| Fecha del cobro | `receiptDate` | The receipt's date: its entry's date and the year of its number |
| Agente de retención (cliente) | `withholdingAgent` | A customer that withholds IVA or ISR from what it pays; not recorded yet (a-09), so its sale stays partly open (UC-SAL-009 A6) |
| Partida de cobro | `IN`; origin `SALES`, document `RECEIPT` | A receipt's entry, posted by `sales` (BR-SAL-019, BR-NUM-001) |
| Cotización | `quote`; tables `quote`, `quote_line` | Slice 15a (2026-12-07): prices offered to a customer or a prospect, with lines, a header discount and a validity; number `COT-YYYY-NNNNNN`; moves no stock, credit or ledger (BR-SAL-030); "Convertir a venta" opens a new sale filled from it (BR-SAL-031) |
| Prospecto | `prospect`: `prospectName`, `prospectNit`, `prospectContact` | A quote's party that is not an `ACTIVO` customer: a name, an optional NIT and one contact text (BR-SAL-030) |
| Vigencia (de una cotización) / válida hasta | `validityDays` / `validUntil` | 1 to 365 days, 15 by default; `validUntil` is the quote date plus the validity (BR-SAL-030) |
| Estado de la cotización: Abierta / Vencida / Convertida / Anulada | `status`: `ABIERTA` / `VENCIDA` / `CONVERTIDA` / `ANULADA` | `ABIERTA` and `ANULADA` are stored; `CONVERTIDA` while a live sale names the quote, `VENCIDA` while open, unconverted and past its validity (BR-SAL-030, BR-SAL-031) |
| Convertir a venta | sale `quoteId`; the sale's `quote` | A sale issued from a quote names it (UC-SAL-003, revision 15a) |
| Estado de cuenta (de un cliente, de un proveedor) | `accountStatement`; `GET /customers/{id}/account-statement`, `GET /suppliers/{id}/account-statement` | Slice 15a: a party's movements over a range with its opening and closing balance and its open documents. Not the bank's statement (`bankStatement`) |
| Saldo inicial / Cargos / Abonos / Saldo final | `openingBalance` / `charge` / `credit` / `closingBalance` | An account statement's figures: what the party owed the day before the range, what raised and lowered it in the range, and what it owed at its end |
| Documentos abiertos | `openDocuments` | The documents with a balance at a statement's end date, with their due date and days overdue |
| Socio de negocio | `businessPartner` | |
| Orden de compra (OC) | `purchaseOrder` | An order to an active supplier, approved before it is used; number `OC-YYYY-NNNNNN`; table `purchase_order` (UC-PUR) |
| Bandeja de aprobación (Por revisar / Por autorizar) | `awaiting`: `REVIEW` / `AUTHORIZATION`; URL `?bandeja=revisar` / `autorizar` | The open purchase orders by the step their round waits for, not by status (R3: a level-2 order waits for its authorisation while `PENDIENTE_REVISION`; UC-PUR-001) |
| Presentación de compra | `purchasePresentation` (product), `presentation` (line): `UNIDAD`, `DOCENA`, `CAJA`, `PAQUETE` | How an item is bought (Unidad, Docena, Caja, Paquete; V136 L13403); one per item, on its card (BR-INV-016); a purchase line copies it (BR-PUR-008) |
| Unidades por presentación (factor) | `unitsPerPresentation` (product), `factor` (line) | The base units in one presentation, 1 to 100 000; `UNIDAD` is 1. A line's base quantity is its presentations times its factor |
| Cantidad en presentaciones / cantidad base | `quantity` on the wire (presentations, thousandths) / `baseQuantity`; columns `presentation_quantity` / `quantity` | What the line says in its presentation, and the base units it gives, which the stock, the billing and the pending use (BR-PUR-008) |
| En unidades (línea en la unidad base) | `inBaseUnit` | A purchase line of an item bought in boxes or dozens typed in single units instead (`UNIDAD`, factor 1), for a remainder that is not a whole presentation (BR-PUR-008; the 12c list's decision 2) |
| Estado de la orden de compra: Borrador / Pendiente de revisión / Pendiente de autorización / Aprobada / Rechazada / Cancelada | `BORRADOR` / `PENDIENTE_REVISION` / `PENDIENTE_AUTORIZACION` / `APROBADA` / `RECHAZADA` / `CANCELADA` | Purchase order `status` (BR-PUR-002). Rechazada: turned down by the reviewer or the authoriser, terminal. Cancelada: closed by its creator while a draft, or once approved and not invoiced; keeps its number |
| Revisar / autorizar (una orden de compra) | `review` / `approve` | The two steps of an order's approval: the review approves a level-1 order and validates the others, the authorisation is the final approval of level 2 and 3 (BR-PUR-001) |
| Cancelar (una orden de compra) / motivo de la cancelación | `cancel` / `cancelReason` | Not a void (`void` reverses a posted document); an order posts nothing (UC-PUR-009) |
| Nivel de aprobación | `approvalLevel` | 1, 2 or 3, from the order's total with IVA (BR-PUR-001); it fixes how many steps its round has |
| Referencia de cotización | `quoteReference` | The supplier's quote, as text (up to 60 characters); required to submit an order above Q5,000.00 (BR-PUR-003) |
| Fecha de la orden / fecha requerida | `orderDate` / `requiredDate` | The order's date (its year is the number's) and when the goods or service are needed |
| Observaciones / condiciones | `notes` | Free text of a purchase order, up to 500 characters |
| Línea (de una orden de compra) | `purchaseOrderLine`; in the API `lines`, numbered `lineNo` | One item of an order: kind, product or description, quantity, unit price and amount (BR-PUR-006) |
| Tipo de línea: Inventario / Activo fijo / Gasto o servicio | `kind`: `INVENTARIO` / `ACTIVO_FIJO` / `GASTO` | An order line's kind; `INVENTARIO` names a product. Not the supplier's `usualPurchaseType`, whose fixed-asset value is `ACTIVO`: the line spells it `ACTIVO_FIJO`, as the prototype's line type |
| Precio unitario (IVA incluido) / importe | `unitPrice` / `amount` | An order line's price as the supplier quotes it, IVA included (c-11 option (a), BR-PUR-001), and quantity times price rounded half up; the order's sum is `total` |
| Facturada parcialmente / Facturada (una orden de compra) | `FACTURADA_PARCIAL` / `FACTURADA` | Purchase order `status` set by its supplier invoices: some quantity billed and some pending, or all billed; back to `APROBADA` when its invoices are voided (BR-PUR-004) |
| Cantidad facturada / pendiente | `invoicedQuantity` / `pendingQuantity` | Of an order line: the thousandths billed by live supplier invoices, never stored, and the rest (BR-PUR-004, UC-PUR-010) |
| Factura de proveedor | `supplierInvoice` | The DTE a supplier issued, recorded and posted at once; number `CMP-YYYY-NNNNNN`; table `supplier_invoice` (UC-PAY). "Factura directa" is one that bills no order |
| Estado de la factura de proveedor: Contabilizada / Anulada / Por autorizar / Diferencia rechazada / Descartada | `CONTABILIZADA` / `ANULADA` / `PENDIENTE_AUTORIZACION` / `DIFERENCIA_RECHAZADA` / `DESCARTADA` | Supplier invoice `status` (BR-PAY-011); paid or not is its balance, not a status ("Pagada" in the UI at balance 0, from increment 6c-2). Since slice 12c an invoice that differs from its order waits "Por autorizar", "Diferencia rechazada" once its differences are rejected, and ends "Descartada" when it is discarded instead of posted (BR-PAY-021..023) |
| Diferencia de precio o cantidad (con la orden) | `differences[]`, `kind` `PRICE` / `QUANTITY` / `OPEN_ORDER_NOT_BILLED` | Where a supplier invoice disagrees with its purchase order: a price per base unit that differs, or a quantity above the line's pending (BR-PUR-009); or, for a received DTE recorded in bulk, a supplier with open orders the invoice bills none of (UC-INT-005). The invoice then waits (BR-PAY-021) |
| Factura en espera de autorización | supplier invoice `PENDIENTE_AUTORIZACION`, `DIFERENCIA_RECHAZADA` | An invoice with differences, recorded with its number but not posted until a holder of `supplier_invoice.approve` other than its recorder authorises them (BR-PAY-021, BR-PAY-022) |
| Autorizar / rechazar la diferencia | `authorize` / `reject-difference` | The decision on a waiting invoice's differences: authorising posts it (its entry, stock and payable that day); rejecting leaves it waiting for its order's revision (BR-PAY-022) |
| Descartar (una factura en espera) | `discard`; `discardReason` | End a waiting invoice without posting it, with a reason: it keeps its number and frees its DTE (BR-PAY-023). Not a void: nothing was posted |
| Revisión de la orden | `purchase_order_revision`; `revisions[]`, `revisionNo`, `pendingRevision`; subject `PURCHASE_ORDER_REVISION`; statuses `PENDIENTE_REVISION`, `PENDIENTE_AUTORIZACION`, `APROBADA`, `RECHAZADA`, `RETIRADA` | A proposed change of an approved order's quantities and prices, or new lines, after an invoice's difference was rejected; approved again by the steps of its revised total, then applied to the order (BR-PUR-010). "Proponer revisión", "Retirar" (its proposer only) |
| Comparar con la orden | `compare` | Compare a rejected invoice with its order again, after the order's revision: it posts when nothing differs, or waits for a new authorisation (UC-PAY-014) |
| Excedente autorizado | `authorizedExcess`, column `authorized_excess` | The base quantity of an invoice line above its order line's pending that its authorisation let it bill (BR-PAY-022, BR-PUR-004) |
| Cantidad retenida (por facturas en espera) | `heldQuantity` | What waiting invoices hold of an order line, taken off its pending until they post or are discarded (BR-PUR-004) |
| DTE: serie / número / número de autorización | `dteSeries` / `dteNumber` / `dteAuthorization` | How FEL identifies a supplier's DTE; series and number required, compared ignoring case (BR-PAY-002); the authorisation is the FEL UUID |
| Fecha de la factura / fecha de vencimiento | `invoiceDate` / `dueDate` | The DTE's date (its year is the CMP number's, its entry's date) and the date it is due: the invoice date plus the supplier's credit days at recording (BR-PAY-007) |
| Fecha de ingreso al inventario | `stockDate` | The business date on which an invoice is recorded, the date of its stock movements (BR-INV-011, c-16 b) |
| Crédito fiscal (IVA) | `vatCredit`; the rate used `vatRate` (basis points) | Whether an invoice's IVA is credited (only from a `GENERAL_12` supplier, BR-PAY-008); each line's `base` and `vat` |
| Anulación de compra / anular una factura de proveedor | `ANULACION_COMPRA` / `void` | The stock movement that takes out exactly what a purchase put in, and the void of the invoice that reverses its entry (BR-PAY-011, BR-INV-012) |
| Saldo del proveedor | `supplierBalance`; table `supplier_balance` | What the company owes a supplier on its live invoices less its posted payments, stored (counter C-004); the credit limit and the stop check read it (BR-PAY-003, BR-SUP-002) |
| Saldo de la factura / Pagada | `balance` | An invoice's total less its posted payments, computed, never stored (BR-PAY-013); "Pagada" is the UI's word for a recorded invoice whose balance is 0, not a status |
| Pago a proveedor | `supplierPayment`; table `supplier_payment` | A payment of one or more invoices of one supplier from a bank account of the company; number `PAG-YYYY-NNNNNN`; prepared by the treasurer and approved, which posts it, by a finance manager (UC-PAY-006..011, increment 6c-2). Not a bank movement (BR-TRE-004) |
| Estado del pago: Pendiente de aprobación / Contabilizado / Rechazado / Anulado | `PENDIENTE_APROBACION` / `CONTABILIZADO` / `RECHAZADO` / `ANULADO` | Supplier payment `status` (BR-PAY-017, BR-PAY-019). Rechazado: turned down before posting, terminal, keeps its number. Anulado: a posted payment whose entry was reversed |
| Preparar / aprobar / rechazar / anular (un pago) | `prepare` / `approve` / `reject` / `void` | The treasurer prepares; another person approves (posts) or rejects; a posted payment is voided (UC-PAY-008..011) |
| Aplicación (de un pago a una factura) / monto aplicado | `supplierPaymentLine`, table `supplier_payment_line`; in the API `lines` with `amount` | The part of a payment applied to one invoice; the prototype's "Aplicación factura X" line description |
| En pagos pendientes / disponible (de una factura) | `pendingPayments` / available | What payments pending approval hold on an invoice, and its balance less that: the most a new payment may take (BR-PAY-013) |
| Referencia / número de cheque | `reference` | A payment's reference, entered at preparation: the cheque number for a cheque (1 to 20 digits, unique per bank account without its leading zeros, BR-PAY-016), otherwise the bank's reference of the transfer |
| Fecha del pago | `paymentDate` | The payment's date: its entry's date and the year of its number (BR-PAY-006) |
| Beneficiario (del pago) / datos bancarios del beneficiario | `payee` | The supplier's beneficiary (or legal name) and bank details as they are now, shown to the approver of a pending payment; not stored with it, only its fingerprint (`payee_fingerprint`, BR-PAY-020), which the approval compares |
| Cuentas por pagar / por cobrar | `accountsPayable` (the API resource `payables`, UC-PAY-005) / `accountsReceivable` (the API resource `receivables`, UC-SAL-006) | Cartera = receivables portfolio |
| Antigüedad de saldos | `aging`; buckets `current`, `due1To30`, `due31To60`, `due61To90`, `dueOver90` | The payables of each supplier split by days past due at a date `asOf` (BR-PAY-007, UC-PAY-005); from increment 7b-2 also the receivables of each customer, from each sale's due date (the API resource `receivables`, BR-SAL-021, UC-SAL-006) |
| Retención ISR | `isrWithholding` | |
| Nota de crédito / débito | `creditNote` / `debitNote` | |
| Facturación masiva | `batchBilling` | |
| Cajón lateral | `sideDrawer` | UI term |
| Centro de costo / de ganancia | `costCenter` / `profitCenter` | A dimension (table `cost_center`, UC-DIM). Profit centres are not ported: no winning screen edits or reads them (ADR-0015) |
| Dimensión | `dimension` | Region, branch, cost centre, business line or project (UC-DIM, ADR-0015); one table per kind. A line carries branch, cost centre, business line and project |
| Valor de dimensión | `dimensionValue` | One region, branch, cost centre, business line or project; the path segment of its kind is `regions`, `branches`, `cost-centers`, `business-lines`, `projects` |
| Responsable (de un centro de costo) | `owner` | Free text, the person in charge (UC-DIM-002) |
| Código anterior (de una línea de negocio) | `legacyCode` | The code the company used before, kept for reference (UC-DIM-002) |
| Departamento | `department` | One of Guatemala's 22 departments, an attribute of a branch (BR-ORG-001); values the prototype's three-letter codes `GUA` … `PET` (`DEPTS` L3545, listed in `UseCase-DIM.md`, "Entities"), named by the web |
| Estructura organizacional | `organization` | The read-only overview of regions and branches, first tab of the dimensions screen (UC-DIM-001) |
| Dimensiones por defecto (de una cuenta) | `defaultCostCenter` / `defaultBusinessLine` / `defaultProject` | Prefill a new line on the account (BR-DIM-002, UC-COA-004) |
| Activo fijo | `fixedAsset`, table `fixed_asset` | A unit of property, plant or equipment the company owns and depreciates (UC-AST). Code `AF-YYYY-NNNNNN` (BR-NUM-002); `origin` `CARGA_INICIAL` ("Carga inicial") or, from slice 19a stage 2, `FACTURA` ("Factura de compra"); `status` `ACTIVO` ("Activo"), `ANULADO` ("Anulado") and, from stage 2, `PENDIENTE` ("Por completar") |
| Clase de activo | `fixedAssetClass`, table `fixed_asset_class` | The group that sets an asset's annual depreciation rate (`rateBp`, basis points: 3333 is 33.33 %) and its three accounts: `assetAccount` "Cuenta de activo", `accumulatedAccount` "Depreciación acumulada", `expenseAccount` "Gasto por depreciación" (BR-AST-001) |
| Tasa anual de depreciación | `rateBp` | Basis points of the cost depreciated in a year (BR-AST-002); an asset's own rate never above its class's (provisional a-76) |
| Depreciación acumulada | `accumulated` (`openingAccumulated` for an opening asset's) | What has been depreciated of an asset's cost: the opening amount loaded with it plus its live monthly depreciation |
| Valor en libros | `bookValue` | Cost less accumulated depreciation (BR-AST-012); "Valor neto en libros" on the book |
| Carga inicial (de activos) | `openingLoad`; origin `CARGA_INICIAL` | The assets the company owned before it starts on the system, loaded from a CSV with their accumulated depreciation and no entry (BR-AST-008) |
| Depreciado hasta | `depreciatedThrough` | The last month an opening asset's loaded accumulated depreciation covers (`YYYY-MM`); its next month is the first the system depreciates |
| Mes de inicio (de la depreciación) | `startMonth` | The month an asset starts being used and depreciated (`YYYY-MM`, provisional a-68 c: full months, no proration) |
| Primer mes (por depreciar) | `firstMonth` | The month after `depreciatedThrough`, or the start month: the first month the system depreciates an asset |
| Custodio | `custodian` | The person who holds an asset (free text) |
| Depreciación mensual (generación) | `depreciationRun`, table `depreciation_run`; status `CONTABILIZADA` / `ANULADA` | One generation of a month's depreciation: one entry type `DEP` ("Depreciación", origin `ASSETS` "Activos fijos") for the assets waiting, aggregated by class account and dimensions (UC-AST-007, BR-AST-009); voided by another person (UC-AST-009, BR-AST-011) |
| Línea de depreciación | `depreciationLine`, table `depreciation_line`; `live` | One asset's quota in a run; live while its run is `CONTABILIZADA` (BR-AST-002) |
| Cuota mensual (de depreciación) | `quota` | Cost × rate ÷ 12 rounded half up, capped at what remains of the cost (BR-AST-002) |
| Mes por depreciar | `waiting` | An open month with `ACTIVO` assets that lack its depreciation (UC-AST-008, BR-AST-010) |
| Código anterior (de un activo) | `previousCode` | The code the company gave an opening asset before the system, kept for reference |
| Activo por completar | status `PENDIENTE` | An asset created from a supplier invoice's `ACTIVO_FIJO` line, waiting for its class, location and start month (BR-AST-005, slice 19a stage 2) |
| Existencias por ubicación | `location` (sort) | The asset list ordered by branch, then cost centre (UC-AST-002) |
| Libro de activos fijos | `fixedAssetBook` | Each asset's cost, accumulated depreciation and book value at a date, and per class the ledger's balances beside them (UC-AST-010, BR-AST-012) |
| Nómina | `payroll` | |
| Tipo de cambio | `exchangeRate` | Banguat |
| Bitácora | `auditLog` | Table `audit_event` (ADR-0010) |
| Clave de idempotencia | `idempotencyKey` | Header `Idempotency-Key` (ADR-0009) |
| Permiso / perfil | `permission` / `profile` | Code `<resource>.<action>`; registry `backend/PERMISSIONS.md` |
| Tarea (proceso largo) | `job` | Async operation polled at `/api/v1/jobs/{id}` |
| Aprobación / plan de autorización | `approval` / `approvalPlan` | 3 steps in the prototype; here each subject type's own steps, amount tiers and segregation, as the engine runs them (UC-APR-001, slice 23a) |
| Perfil de la empresa | `companyProfile`; table `company_profile` | The company's legal name, trade name, NIT, fiscal address and DTE email, one per company (UC-ORG-001, BR-ORG-002); the tenant's name stays `auth`'s |
| Dirección fiscal | `fiscalAddress` | The company's address as registered with SAT, on its profile (BR-ORG-002) |
| Correo para DTE | `dteEmail` | The address where the company receives DTEs, on its profile (BR-ORG-002) |
| Establecimiento (FEL) | `establishment`; table `fel_establishment` | A place of business registered with SAT, with a code that never changes; each branch may point to one (BR-ORG-003) |
| Exportar la bitácora | `auditExport` | The audit log as a CSV with what each event changed, under `audit.export` (UC-AUD-003, BR-AUD-004) |
| Segregación de funciones | `segregation` | Who may not take a step of a round they took part in (BR-APR-002, BR-PUR-002, BR-PAY-017), shown by the plans screen (UC-APR-001) |
| Inquilino (cliente SaaS) | `tenant` | Not the prototype's "company" |
| Empresa / sociedad | `company` | The tenant's single legal entity (ADR-0004); no separate company scope |
| Agencia / sucursal / región | `agency` / `branch` / `region` | A branch belongs to one region; the prototype's agency is the branch itself and is not modelled (BR-ORG-001) |
| DTE / FEL | `dte` / `fel` | Electronic tax document |
| NIT | `nit` | Guatemalan tax id |
| CUI / DPI | `cui`; an authorised third party's `dpi` | Personal id number (13 digits); accepted by SAT instead of the NIT of an individual buyer. An authorised third party carries its DPI as `dpi`, unique among the parties not rejected (BR-SUP-021) |
| Consumidor final (CF) | `finalConsumer` | Buyer without NIT; DTE allowed only below the legal amount (BR-TAX-004). Each company has one customer "Consumidor Final", NIT `CF`, active without approval and fixed (BR-CLI-007) |
| Certificador (FEL) | `felCertifier` | Entity authorised by SAT that signs and sends each DTE |
| Contingencia (FEL) | `felContingency` | Issuing a DTE while the certifier is unreachable |
| Anulación de DTE | `dteCancellation` | Cancelling an issued DTE through the certifier; not the same as a credit note |
| Pequeño contribuyente | `smallTaxpayer` | IVA regime with a flat rate on gross income; its invoices give no IVA credit |
| Factura especial | `specialInvoice` | DTE type FESP, issued by the buyer when the seller does not invoice |
| Agente de retención | `withholdingAgent` | Entity that withholds ISR or IVA from a payment and files it with SAT |
| Retención de IVA | `ivaWithholding` | IVA withheld by a designated agent (Decreto 20-2006) |
| Constancia de retención | `withholdingCertificate` | Certificate the agent gives the person from whom it withheld |
| Contribuyente especial | `specialTaxpayer` | SAT designation; such taxpayers act as IVA withholding agents |
| Impuesto de Solidaridad (ISO) | `iso` | Quarterly tax creditable against ISR (rate pending verification) |
| IDP | `idp` | Fuel distribution tax; kept outside the IVA base |
| Habilitación de libros | `bookAuthorization` | Authorisation of accounting books (Registro Mercantil) and tax books (SAT) |
| Libro de compras y ventas | `purchaseSalesBook` | Tax books of purchases and sales kept per month |
| Libro de inventarios | `inventoryBook` | One of the four mandatory commercial books; the stock valued at a cut date (`date`), UC-INV-007 |
| Cuota patronal / cuota laboral | `employerContribution` / `employeeContribution` | IGSS shares paid by the employer / withheld from the worker |
| IRTRA / INTECAP | `irtra` / `intecap` | Employer-only payroll contributions |
| Planilla IGSS | `igssPayroll` | Monthly electronic filing of salaries and contributions |
| Aguinaldo | `aguinaldo` | Annual bonus, 100 % of a month's ordinary salary (Decreto 76-78) |
| Bono 14 | `bono14` | Annual bonus paid in July (Decreto 42-92) |
| Bonificación incentivo | `incentiveBonus` | Fixed monthly bonus paid on top of salary (Decreto 37-2001) |
| Salario mínimo | `minimumWage` | Set yearly by Acuerdo Gubernativo; varies by activity and circumscription |
| Jornada diurna / nocturna / mixta | `dayShift` / `nightShift` / `mixedShift` | Legal working-day types (Código de Trabajo arts. 116-117) |
| Horas extraordinarias | `overtime` | Work beyond the ordinary day; paid at least 50 % more |
| Asueto | `holiday` | Paid public holiday (Código de Trabajo art. 127) |
| Día de descanso | `restDay` | Weekly paid rest day |
| Indemnización | `severance` | One month of salary per year of service on dismissal without just cause |
| Libro de salarios | `salaryBook` | Mintrab-authorised payroll record |
| Prestaciones laborales | `laborBenefits` | Aguinaldo, Bono 14, vacations, severance provisions |
| Puesto de vigilancia | `guardPost` | Post staffed by a guard; may be covered by a legal exemption from shift limits (open) |
| Relevo | `reliefGuard` | Guard who covers another guard's shift |
| Arqueo de caja | `cashCount`; the amount counted is `countedCash` | Counting the cash at a session's close and comparing it with the expected cash (UC-POS-005) |
| Fondo inicial / fondo de caja | `openingFloat` | Cash a session opens with, 0 or more, Q0 by default (c-10 (a), BR-POS-001); it posts nothing |
| Efectivo esperado | `expectedCash` | What the drawer should hold: the float plus the session's live cash sales and cash receipts less its deposits; computed while open, frozen at the close (BR-POS-001) |
| Diferencia de caja: faltante / sobrante | `difference` (counted less expected): a shortage below 0, an overage above 0 | Posted at the close against "Diferencias de caja" (BR-POS-006) |
| Diferencias de caja (cuenta) | system role `CASH_DIFFERENCE` | The account a session's shortage or overage posts to; the company names one of its own (BR-COA-007, increment 7d) |
| Depósito de caja / boleta de depósito | `cashDeposit`, table `cash_deposit`; the slip's number `slipReference` | Cash a cashier takes from an open session to a bank account of the company; posts `IN` at once (document `CASH_DEPOSIT`) and stays `PENDIENTE_CONCILIACION` ("Pendiente de conciliación") until the bank reconciliation, or `ANULADO` ("Anulado") if voided while its session is open (UC-POS-006; BR-POS-002); not a bank movement (`DEPOSITO`); the only route for the cash account's money to a bank (BR-TRE-005) |
| Cajero / cajera | `cashier` (`cashierId`); profile `CAJERO` | The person who opened a session: only they deposit from it and close it (BR-POS-001) |
| Punto de venta | `pointOfSale`; screen "Punto de venta" | The counter: a fast screen over the sale invoice (UC-SAL-003 A11) for the cashier of an open session |
| Efectivo recibido / vuelto | `cashTendered` / `change` | At the counter, the cash the customer hands over (at least the total, stored on the sale) and the change given (computed, never stored; BR-POS-003) |
| Venta con tarjeta | `receivedIn` `CARD` | A cash sale paid by card, debited to the system role `CARD_RECEIVABLES` ("Clientes tarjetas de crédito", 112010103 in V41) until the processor settles it (a card settlement, UC-TRE-015; BR-POS-003) |
| Kardex | `stockLedger`; its rows are `stockMovement` | Per product and branch movement history, append-only, in sequence (`sequence`, BR-INV-009); table `stock_movement` (UC-INV-003) |
| Costo promedio | `averageCost` | Moving weighted-average inventory cost (BR-INV-001); shown only with `stock_cost.read` |
| Traspaso / traslado | `stockTransfer` | Moving stock of one product between two branches; "Traspaso" in the prototype, "Traslado" in the menu and the screen; number `TRA-YYYY-NNNNNN` (UC-INV-008..011) |
| Estado del traslado: Pendiente / Completado / Rechazado | `PENDIENTE` / `COMPLETADO` / `RECHAZADO` | Stock transfer `status` (BR-INV-005): requested, authorised and executed, rejected |
| Origen / destino (de un traslado) | `originBranch` / `destinationBranch` (`originBranchId`, `destinationBranchId`) | The two branches of a transfer; they differ |
| Artículo / producto | `product` | An item of the catalogue, a product or a service, with its prices and its stock per branch; "Artículos / Productos" in the menu (UC-INV) |
| Tipo: Producto / Servicio | `kind`: `PRODUCTO` / `SERVICIO` | Whether the item holds stock; a service never does (BR-INV-003); changes only while the product has no history (BR-INV-010, revised 2026-12-01) |
| Unidad (de medida) | `unit` | Free text up to 20 characters, "unidad" by default |
| Mínimo | `minimum` | Stock level at or below which a product is low at a branch (thousandths; 0 means none, BR-INV-004) |
| Precios por volumen | `priceTiers` (`fromQuantity`, `unitPrice`) | "Desde X o más, precio unitario": the unit price rises with the quantity bought; the first tier, from 0, is the base price `basePrice` (BR-INV-006) |
| Fijación de precios | `salePrices` (the list), `PricingController` | The screen "Inventario › Fijación de precios" with its tabs "Listas de precios", "Márgenes de venta" and "Historial de cambios" (V136 `PRICE67`; UC-INV-023..028, slice 12d) |
| Precio de sucursal / precio propio | `branchPrice` (`product_branch_price`, `branchPrices`) | A product's own price at a branch, which replaces its tiers there (BR-INV-024); "Sucursal" as the source of a list price, `source` `BRANCH` (else `TIER`, "Lista") |
| Lista de precios | `salePrices` (UC-INV-023) | A branch's products with their list price, the associate price and, with `stock_cost.read`, the cost and the margins. V136's lists PUBLICO and ASOCIADO are the list price and the associate price |
| Sin precio | `listPrice` 0 | A product whose list price is 0: the base price a product gets when its creator may not name prices (UC-INV-004 as revised by 12d) |
| Historial de precios / cambio de precio | `priceChange` (`product_price_change`, UC-INV-026) | One change of a branch, base or tier price, with the prices before and after, the user, the reason and the cost then (BR-INV-025). V136's log entry `PRECIO_ACTUALIZADO` |
| Motivo (del cambio de precio) | `reason` | 5 to 200 characters, required on every price change but a product's first prices (BR-INV-024) |
| Bajo costo / por debajo del costo | `belowCost`, `confirmBelowCost`, `INV_PRICE_BELOW_COST` | A price whose associate price net of IVA falls below the branch's average cost, saved only when confirmed (BR-INV-026) |
| Margen público / margen de asociado | `publicMarginBp` / `associateMarginBp` | (net − cost) ÷ net in basis points, the net being the price without IVA; for the list price and for the associate price (UC-INV-023) |
| Margen objetivo / precio por margen | `method` `MARGIN` (else `TYPED`, "Precio digitado"), `marginBp`, `costSource` (`AVERAGE` "Costo promedio", `LAST_PURCHASE` "Última compra neta"), `costBasis` | A price asked as a margin on a cost, which the server turns into the price: ceil(cost × (10 000 + IVA) ÷ (10 000 − margin)) (BR-INV-040, T-PRICE). V231's "Margen objetivo" |
| Última compra neta | `lastPurchase` (`unitCost`, `date`, `invoiceNumber`, `supplierName`), `LastPurchases` | The unit cost of the base of a good's latest live supplier-invoice inventory line, shown beside the average cost and usable as a margin's cost; never the valuation nor the below-cost check's cost (BR-INV-028, R-13 c) |
| Semáforo de márgenes / regla de semáforo | `light` (`RED`, `YELLOW`, `GREEN`), `margin_light_rule` (`startBp`, `endBp`), `lightRule` (`source` `NODE`, `ROOT`, `DEFAULT`) | The colour of a good's public margin at a branch by the thresholds of its nearest catalogue node with a rule, else the company's, else 20 % / 30 % (BR-INV-027); "Usar regla superior" clears a node's rule. V231's "Semáforo de márgenes" |
| Lote de precios | `priceBatch` (`price_batch`, series `MP`, T-PRICE stage 2) | Many prices of one list (the base or one branch) published at once with one reason, numbered `MP-YYYY-NNNNNN` (BR-INV-040, BR-NUM-002). V231's "Modificar precios" |
| Cuenta de venta por sucursal | `branchSalesAccounts` (`item_class_branch_account`, T-PRICE stage 4) | A catalogue node's sales account for one branch: an item under the node sold at that branch credits it before the node's own sales account (R-21 b, provisional; BR-INV-015, BR-SAL-014). V231's `ventasSouvenirPorSede` |
| Márgenes por familia / margen ponderado | `familyMargins` (UC-REP-020), `marginBp`, `targetNet` | A family's net sales, cost and (net − cost) ÷ net over a range of dates, from the live sale lines of goods (BR-REP-025); a target margin gives the net sales at it |
| Rentabilidad ABC / clase ABC | `abcProfitability` (UC-REP-021), `abc` (`A`, `B`, `C`, `PERDIDA`, `SIN_APORTE`, `SIN_COSTO`), `shareBp`, `cumulativeBp` | Groups (artículo, clase, familia, línea de negocio, proveedor principal) by their share of the positive gain: A to 80 %, B to 95 %, C after (BR-REP-026); "Sin notas de crédito" until 15d |
| Cédula de fijación / punto de equilibrio | `breakEven` (web only, nothing stored) | From fixed costs, a variable cost per unit and a price, the contribution per unit and the units that cover the fixed costs (N-3d) |
| Asociado | `associate` (on `customer`) | A customer who gets the associate discount at the till (BR-SAL-024); never the consumer final; a sensitive field (BR-CLI-004). V136's `tipoCliente` `ASOCIADO_GENTRAC` is not ported |
| Descuento de asociado / tasa de asociado / precio de asociado | `associateDiscountBp` (the rate), `associatePrice` | The company's rate in basis points, 500 (5 %) until changed (`price_setting`, UC-INV-027, UC-INV-028); the associate price is round half up(price × (10 000 − rate) / 10 000) (BR-SAL-024) |
| Ahorro asociado | `discountKind` `ASSOCIATE` (slice 12d stage 3) | The counter's line showing the associate discount (V136 `savings57`); the sale's header discount is `NONE`, `MANUAL` or `ASSOCIATE` |
| Configuración de precios | `priceSettings` (`price_setting`) | The company's pricing settings: today the associate rate (UC-INV-027, UC-INV-028) |
| Autorización del supervisor | `coSignature` (`co_signature`, slice 12d stage 2) | A supervisor's email and password typed on the seller's screen to authorise one operation (a price off the list, a manual discount), proved once within 5 minutes (slice 12d stages 2 and 3) |
| Permisos de precio | `sale_price.update`, `price_override.approve`, `price_override.read` | Set prices (UC-INV-024, 025, 028); authorise a price off the list or a manual discount as a supervisor; read those authorisations (slice 12d) |
| Cambios de precio (en ventas) | `salePriceChange` (UC-SAL-013) | A sale line sold at a price other than its list price, or a manual discount, with who sold it and the supervisor who authorised it (BR-SAL-023); not the price list's history (`priceChange`, UC-INV-026) |
| Tipo de descuento | `discountKind` (`NONE`, `MANUAL`, `ASSOCIATE`) | A sale's header discount: none, manual with a supervisor's authorisation, or the associate's at the till (BR-SAL-006, BR-SAL-023, BR-SAL-024) |
| Clase / Familia / Subfamilia (de artículos) | `itemClass`; its `level` 1 `CLASS`, 2 `FAMILY`, 3 `SUBFAMILY`, `parentId`, `path` | The catalogue of a company's items in up to three levels, a tree of nodes; a product sits on any node (`classId`); "Clases y familias" is the screen (UC-INV-012..014). A node's `code` (1 to 6 letters or digits) never changes (BR-INV-014) |
| Cuenta del artículo (de inventario, de ventas, de costo) | `inventoryAccount`, `salesAccount`, `costAccount` (`inventoryAccountId`, `salesAccountId`, `costAccountId`) | The ledger accounts an item or a catalogue node names; the effective one is the item's, else the nearest node's, else the system role's (BR-INV-015). From slice 12b the inventory account is fixed at the item's first movement (`inventoryAccountFixed`) |
| Línea de negocio predeterminada (de un artículo o nodo) | `businessLine` (`businessLineId`) on `product` and `itemClass` | The business line the document lines of the item take by default (slice 12b) |
| Disponible para compras / para ventas / Consumo interno | `purchasable` / `sellable` / `consumable` | The use flags of an item (BR-INV-017): a purchase line names only an item for purchase, a sale line only one for sale; consumption is stored and read by nothing yet; a service is never for purchase nor for consumption (slice 12a-2) |
| Origen (de un artículo): Local / Importado | `origin`: `LOCAL` / `IMPORTADO` | Where an item is bought; required on a new item, read by nothing until imports (slice 12a-2). Not the origin branch of a transfer |
| Proveedor principal | `mainSupplier` (`mainSupplierId`) | The supplier an item is usually bought from, an `ACTIVO` one when named (slice 12a-2) |
| Cobertura deseada (días) | `coverageDays` | How many days of sales the stock of an item should cover; stored and shown, read by no process yet (slice 12a-2) |
| Fotografía (del artículo) / miniatura | `photo` / `thumbnail` | An item's picture kept as picked and the small JPEG made from it in the browser (BR-INV-019, slice 12a-3); the lists and the page show the miniatura, the page opens the fotografía |
| Archivo almacenado | `storedFile`; table `stored_file` | One object of the file store with its company, owner, purpose and state (`PENDING` pending confirmation, `ATTACHED` in use, `RELEASED` waiting for the nightly clean-up), ADR-0019 |
| Historial de compras | `purchases` (UC-INV-015) | An item's lines on live supplier invoices, newest first, with the unit cost without IVA |
| Código generado (de un artículo) | `code` left out; the counter `itemCodeCounter` | `CLASE-FAMILIA-NNNNN`, from a counter per family with no year (BR-INV-018) |
| Existencia | `stockBalance`; its `quantity` | The stock of one product at one branch, stored and kept by the movement trigger (counter C-003); "existencias" is the screen (UC-INV-006) |
| Valor (de la existencia) | `value` | The stock's worth at average cost, in cents; a whole inventory's is `totalValue` |
| Bajo mínimo / Bajo | `low` | The flag of BR-INV-004, per branch |
| Movimiento de inventario | `stockMovement`; its kind `kind` | One row of the kardex: `APERTURA` (opening stock: since slice 12f a line of a carga inicial, document `STOCK_OPENING`; the demo seeds' own have no document), `ANULACION_APERTURA` (since slice 12f, the exit that takes a voided load's line out at its value), `TRASPASO_SALIDA` and `TRASPASO_ENTRADA` (the two halves of a transfer), `COMPRA` and `ANULACION_COMPRA` (a supplier invoice's stock and its void, increment 6c-1); the kinds of sales come with their documents, and `AJUSTE_ENTRADA` and `AJUSTE_SALIDA` with the stock adjustment (designed with slice 17-adj) |
| Entrada / salida | `quantityIn` / `quantityOut` | The two quantity columns of a movement; exactly one is above 0 |
| Cuenta bancaria | `bankAccount` | A bank account of the company, tied to one ledger account (UC-TRE, BR-TRE-002); not the same as a ledger account of the bank |
| Banco / tipo de cuenta / número de cuenta (de una cuenta bancaria) | `bankName` / `accountType` (`MONETARIA`, `AHORRO`) / `accountNumber` | As for a supplier's bank details (`bankAccountType`), here the company's own; digits, spaces and dashes |
| Cuenta contable (de una cuenta bancaria) | `ledgerAccount` (`ledgerAccountId`) | The posting asset account of the chart that holds the bank account's movements |
| Movimiento bancario | `bankMovement`; its kind `kind` | Something the bank already did on a bank account of the company, recorded and posted at once (BR-TRE-004): `DEPOSITO`, `NOTA_CREDITO_BANCARIA`, `NOTA_DEBITO_BANCARIA`, `TRANSFERENCIA`; table `bank_movement` |
| Depósito (bancario) | `DEPOSITO` | Money paid into a bank account of the company (a cheque received, funds in transit; from 7d never against the cash account, BR-TRE-005); not the till's deposit from a cash session (`cashDeposit`, BR-POS-002) |
| Nota de crédito bancaria / nota de débito bancaria | `NOTA_CREDITO_BANCARIA` / `NOTA_DEBITO_BANCARIA` | The bank's own credit (interest, a credit it gives) or debit (a fee, a charge) on the account; not the sales notes NCV and NDV (`creditNote`, `debitNote`) |
| Transferencia entre cuentas propias | `TRANSFERENCIA`; the receiving account `destinationBankAccount` | Money moved from one bank account of the company to another; entry type `TB` |
| Contrapartida (de un movimiento bancario) | `counterpartAccount` (`counterpartAccountId`) | The account on the other side of a deposit or a bank note (BR-TRE-005) |
| Referencia bancaria | `bankReference` | The bank's slip, note or transfer number of a movement; required |
| Estado del movimiento bancario: Registrado / Anulado | `REGISTRADO` / `ANULADO` | Bank movement `status` (BR-TRE-006) |
| Documento (de una partida) | `document` (`type`, `id`, `purpose`) | The record a module posted the entry for (ADR-0016): `BANK_MOVEMENT`, and `SUPPLIER_INVOICE` with increment 6c-1; `CASH_DEPOSIT` ("Depósito de caja") and `CASH_SESSION` ("Cierre de caja") with increment 7d; `CARD_SETTLEMENT` ("Liquidación de tarjetas") built with increment 10a (2026-11-26); `CASH_DEPOSIT_CORRECTION` ("Corrección de depósito de caja", the label the journal entry's page shows) and `RECEIPT_RETURN` ("Cheque devuelto") built with increment 10a-2 (2026-11-27); an entry with a document is voided from it (BR-JRN-014) |
| Partida de ingresos / egresos / traslado bancario | `IN` / `EG` / `TB` | Entry types posted by `treasury` (BR-NUM-001); `EG` is shared with payments |
| Estado de cuenta (bancario) | `bankStatement`, table `bank_statement` | The bank's record of one bank account for one month (BR-TRE-009), imported from the bank's CSV or typed in (UC-TRE-009); one per account and month; its state is the month's reconciliation: `ABIERTO` ("Abierto"), `CERRADO` ("Conciliado"), `DESCARTADO` ("Descartado", left with no line); increment 10a |
| Línea del estado de cuenta | `statementLine`, table `bank_statement_line`; `kind` `MOVIMIENTO` / `SALDO_INICIAL` | One movement the bank shows (date, description, reference, signed amount: above zero "Crédito", money in; below zero "Débito", money out), or the opening balance of the account's first statement; `status` `PENDIENTE` ("Pendiente"), `CONCILIADA` ("Conciliada"), `DESCARTADA` ("Descartada") |
| Saldo inicial / saldo final (del estado de cuenta) | `openingBalance` / `closingBalance` | The bank's balance at the start and at the end of the month; the final one is typed at the close and must equal the initial plus the lines (BR-TRE-012) |
| Saldo según libros | `bookBalance` | The balance of the bank account's ledger account at the month end (BR-TRE-012) |
| Formato de importación (mapeo de columnas) | `statementFormat` | How the browser reads a bank's CSV for one bank account: the columns of the date, description, reference, debit and credit or one signed amount, and balance; the date format and the decimal separator; kept per bank account (UC-TRE-009) |
| Partida en libros (a conciliar) | `bookItem` | A journal line on the bank account's ledger account whose entry is posted and not a reversal (BR-TRE-011): what a statement line is matched with |
| Conciliar / conciliación (de líneas) | `match`, table `bank_match` (its items `bank_match_item`) | Tying one or more statement lines to one or more book items of the same total (BR-TRE-011); removing it is "Desconciliar"; `status` `ACTIVA` ("Activa") or `DESHECHA` ("Deshecha", removed with its reason, kept) |
| Reapertura (de una conciliación) | `reopening`, table `bank_statement_reopening` | The undoing of a month's close by a holder of `bank.approve` other than its closer, with a reason (UC-TRE-024, BR-TRE-012); kept as the statement's history |
| Conciliar sin línea del banco | a `match` with `lineIds` empty | Since increment 10a-2: two or more book items of one bank account whose amounts add up to zero, matched together with no statement line (a deposit never credited and its correction; UC-TRE-011 A5, BR-TRE-011) |
| Cadena de documentos | `chain` (`{ type, id }`, the head), `treasury.api.BookItemChains`; audit `bookItemsAlone` `CHAIN` / `APPROVER` | Since the 10a-2 fix round (2026-11-27): the documents tied for good to one head, a cash deposit with its corrections, a receipt with its returns; a document with none is its own entry's chain. A match of book items alone within one chain is free, any other needs `bank.approve` (UC-TRE-011 A5, BR-TRE-011) |
| Partidas compensadas sin línea del banco | `offsetMatches` (UC-TRE-014) | Since the 10a-2 fix round (2026-11-27): the reconciliation report's list of a statement's live matches of book items alone, apart from the four groups and the difference |
| Registro desde la línea (de un estado de cuenta) | `claim`, table `bank_statement_line_claim`; `documentType`, `documentId`; `status` `ACTIVA` / `LIBERADA` | Since increment 10a-2 (BR-TRE-016): the record that a live document was posted from a statement line (a bank movement, a card settlement, a deposit correction, a cheque's return), one live (`ACTIVA`, "Vigente") per line; the document's void frees it (`LIBERADA`, "Liberada"); not shown on a screen, the line answers `POSTED` with the document |
| Sugerencia de conciliación | `suggestion` | A pair of one line and one book item the system proposes by amount, date and reference, for the user to confirm (UC-TRE-022) |
| Conciliación bancaria (del mes) | `bankReconciliation` (the statement's state) | The month's comparison of the bank and the books, closed with "Cerrar conciliación" (UC-TRE-013) and reopened with "Reabrir conciliación" (UC-TRE-024, `bank.approve`) |
| Partida conciliatoria / partida pendiente | `outstandingItem` (`BOOK`, `BANK`) | What explains the difference at the month end: book items the bank does not show yet ("Depósitos en tránsito", debits; "Cheques y pagos en circulación", credits) and bank lines the books do not have yet ("Créditos del banco no registrados", "Débitos del banco no registrados"); frozen at the close |
| Estado de conciliación bancaria | `bankReconciliationReport` | The report of one bank account and month: the bank's final balance, the outstanding items and the book balance (UC-TRE-014) |
| Liquidación de tarjetas | `cardSettlement`, table `card_settlement`; document `CARD_SETTLEMENT` | A card processor's payout of card sales into a bank account: `gross` "Bruto", `fee` "Comisión", `net` "Neto" (the screens' labels: the gross of the card sales settled, the processor's commission, what the bank received); posts `IN` (BR-TRE-014); `status` `REGISTRADA` ("Registrada") or `ANULADA` ("Anulada") |
| Procesador de tarjetas | `processor` | Who pays the card sales (VisaNet, BAC Credomatic, ...): free text on the settlement, with its payout reference `processorReference` |
| Comisiones por tarjetas | system role `CARD_FEES` | The account a card settlement's commission posts to (BR-COA-007, increment 10a); not the bank fees' account |
| Partida de compras | `CO`; origin `PURCHASING` | The entry of a supplier invoice, posted by `purchasing` (BR-NUM-001, BR-PAY-012) |
| Depreciación | `depreciation` | Straight-line, capped by the ISR maximum rate per class (BR-TAX-013) |
| Cartera | `receivablesPortfolio` | Receivables aging view |
| Pre-factura / lote | `preInvoice` / `billingBatch` | Batch billing stages |
| Quincena | `halfMonth` | Pay period, days 1-15 or 16 to month end |
| Prepartida | `draftEntry` | The prototype's entry prepared from an imported DTE, reviewed before posting; not ported: a received DTE is recorded as a supplier invoice, whose own entry posts (BR-INT-005, increment 10b) |
| DTE recibidos (SAT) / importación de DTE recibidos | `dteImport`; permission resource `dte_import` | SAT's query of the DTEs issued to the company's NIT, exported as a file and imported to record them as supplier invoices (UC-INT-001..006, designed with increment 10b, 2026-11-27, built 2026-11-28); screen "DTE recibidos (SAT)" under Integraciones |
| Lote de DTE recibidos | `dteImportBatch`, table `dte_import_batch` | One imported file: its name, SHA-256 and counts (rows, skipped because already imported, omitted by the web, earlier rows found annulled); the file itself is not kept (UC-INT-002) |
| DTE recibido / fila del lote | `dteImportRow`, table `dte_import_row`; `position` | One DTE of a batch as SAT listed it; stored once per company (BR-INT-007) |
| Emisor (del DTE recibido) | `issuer` (`nit`, `name`) | The supplier that issued the DTE, as the file names it; matched to a supplier by NIT, never created from it (BR-INT-004) |
| Tipo de DTE: Factura / Factura cambiaria / Factura pequeño contribuyente / Nota de crédito / Nota de débito | `dteType`: `FACT` / `FCAM` / `FPEQ` / `NCRE` / `NDEB` | SAT's codes; the import records `FACT`, `FCAM` and `FPEQ`, and since slice 11a-1 every supplier invoice stores one of them (`supplier_invoice.dte_type`, BR-PAY-009); the notes wait for increment 7c; any other code is not supported (BR-INT-004) |
| Estado en SAT: Vigente / Anulado | `satStatus`: `VIGENTE` / `ANULADO` | The DTE's state in SAT's export; a later export can turn a stored one annulled (BR-INT-007) |
| Estado de la fila: Lista / Con OC sugerida / Excepción / Proveedor bloqueado / Ya registrada / Anulada en SAT / Registrada / Descartada | `status`: `LISTA` / `CON_OC` / `EXCEPCION` / `BLOQUEADA` / `DUPLICADA` / `ANULADA_SAT` / `REGISTRADA` / `DESCARTADA` | The row's analysis, computed on each read (BR-INT-004); only what the user did is stored (`PENDIENTE`, `REGISTRADA` with the invoice, `DESCARTADA` with the reason) |
| Lista para registro masivo | `bulkReady` | A `LISTA` row that "Registrar listas" may record as a one-line expense invoice (BR-INT-005, UC-INT-005) |
| Observación (del análisis) | `issues` (`code`, `params`) | Each finding of a row's analysis, with a code the web translates (`SUPPLIER_UNKNOWN`, `VAT_DIFFERS`, …; `UseCase-INT.md`) |
| Anulado en SAT y registrado | `alert` `ANULADA_SAT_REGISTRADA` | A DTE SAT shows annulled that a live supplier invoice records: the invoice should be voided (UC-PAY-004) |
| Factura distinta (de un DTE ya registrado) | `alert` `DUPLICADA_DIFIERE`; issue `DUPLICATE_DIFFERS` (`fields`: `dteType`, `vatCredit`) | A DTE a live supplier invoice already records, whose invoice has another DTE type or claims IVA credit SAT's file does not give (IVA 0 or `FPEQ`): the invoice should be voided and the DTE recorded again (BR-INT-005, UC-INT-003; since the fix round of slice 11a-1) |
| Descartar (un DTE recibido) | `discard`; `discardReason` | Take a row out of the pending ones with a reason, for good (UC-INT-006) |
| Fila omitida (del archivo de SAT) | `omittedRows`, `omittedCount` | A row of SAT's file the browser could not read or the API would refuse (no NIT, no total, a date it cannot read, …): marked in the preview and left out, counted on the batch (UC-INT-002) |
| Registrar listas / registro masivo | `recordDteRows` (`POST /dte-batches/{id}/record`) | Recording the rows ready for bulk as one-line expense invoices, in requests of 50 (UC-INT-005); "Registrar" records one row through the invoice form ("Registrar DTE como factura", UC-INT-004) |
| Sesión de caja / caja | `cashSession`, table `cash_session`; statuses `ABIERTA` ("Abierta") / `CERRADA` ("Cerrada") | One cashier's drawer at one branch from its opening to its close; number `CAJ-YYYY-NNNNNN`; at most one open per cashier and branch (UC-POS-001..006, BR-POS-001) |
| Corrección de depósito (de caja) | `cashDepositCorrection`, table `cash_deposit_correction`; document `CASH_DEPOSIT_CORRECTION`; on the deposit `corrections` | Designed and built with increment 10a-2 (2026-11-27): the books' correction of a closed session's deposit the bank credited otherwise, never its void; posts at once and is voided by another person (UC-POS-010, UC-POS-011, BR-POS-009); `status` `REGISTRADA` ("Registrada") or `ANULADA` ("Anulada") |
| Tipo de corrección: Acreditado en otra cuenta / Faltante / Sobrante | `kind`: `OTRA_CUENTA` / `FALTANTE` / `SOBRANTE` | `OTRA_CUENTA` ("Se acreditó en otra cuenta"): posts `TB` from the deposit's bank account to the one the bank credited; `FALTANTE` ("Se acreditó menos o nada") posts `EG` against "Diferencias de caja"; `SOBRANTE` ("Se acreditó más") posts `IN` against it (BR-POS-009) |
| Acreditado en su cuenta (de un depósito) | `credited` | What a deposit still credits its own bank account: its amount less its live `OTRA_CUENTA` and `FALTANTE` corrections plus its live `SOBRANTE` ones; never below zero (BR-POS-009) |
| Depósito declarado | `cashDeposit` (formerly `declaredDeposit`) | The prototype's name for the till's deposit; here "Depósito de caja", which posts |
| Pendiente de revisión (sesión de caja) | status `EN_REVISION` | A session counted with a difference above the company's limit: nothing posted, the count frozen, until a second person confirms or rejects it (BR-POS-007, fix round of 7d) |
| Revisar cierre: confirmar / rechazar | `review`, `decision` `CONFIRM` / `REJECT`; `reviewedBy`, `reviewedAt`, `reviewReason` | The review of a close in review (UC-POS-007): confirming posts the difference dated the count's date and closes the session; rejecting discards the count and reopens it |
| Límite de diferencias de caja | `differenceLimit`, table `cash_setting` (`cashSettings` on the wire) | The absolute difference above which a close waits for review; Q100.00 until a company sets one (UC-POS-008, UC-POS-009, `cash.configure`) |
| Disponible para depositar (efectivo de documentos) | `available` (`POS_DEPOSIT_ABOVE_EXPECTED`) | What a deposit may take: the session's live cash sales and cash receipts less its deposits, without the float (BR-POS-002, fix round of 7d) |
| Por depositar | `toDeposit`; a deposit's `afterClose` | What remains to deposit of a closed session: the count above the float less the deposits made since the close (UC-POS-004 A3) |
| Cajero sin acceso (sesión huérfana) | `cashierOrphaned` | A session whose cashier is no longer an active user or no longer holds `cash.operate`; a supervisor closes it (BR-POS-008) |
| Quien contó (la caja) | `closedBy` | Who counted the drawer at the close: the cashier, or a supervisor for an orphaned session; never its reviewer (BR-POS-007) |
| Centro de trabajo | `workCentre` | Place where the worker is based; sets the minimum wage that applies |
| Circunscripción económica | `economicCircumscription` | CE1 (Guatemala department) or CE2 (rest of the country) in the minimum-wage acuerdo |
| Régimen de Utilidades / Opcional Simplificado | `profitsRegime` / `simplifiedRegime` | ISR regimes (LAT) |
| Renta imponible | `taxableIncome` | Base on which ISR is computed |
| Remedición de saldos en moneda extranjera | `fxRemeasurement` | Restating foreign-currency balances at the reference rate |
| Persona (identidad de acceso) | `identity` | Whoever holds an email and a password; one per email across the platform (BR-AUTH-001); table `auth_identity` |
| Usuario | `user` | A person inside one company: profile and active flag; a person can be a user of several companies (BR-AUTH-005); table `app_user` |
| Invitación | `invitation` | How a person becomes a user of a company: an email with a link (BR-AUTH-007). Accepting it is `accept`; the user is "Pendiente" (`PENDING`) until then (UC-AUTH-007, UC-AUTH-010) |
| Enlace (de invitación o de restablecimiento) | `link`; table `auth_link_token`, kinds `INVITE`, `RESET` | Carries a one-time token; only its hash is stored (ADR-0014, BR-AUTH-007) |
| Restablecer la contraseña | `passwordReset` | By a link the person asks for (UC-AUTH-011, UC-AUTH-012); "cambiar la contraseña" while signed in is `passwordChange` (UC-AUTH-013) |
| Historial de contraseñas | `passwordHistory`; table `auth_password_history` | The last 5 hashes, the current one included (BR-AUTH-002) |
| Correo saliente | `outgoingEmail`; table `outgoing_email` | The outbox of ADR-0014: queued in the transaction of the change, sent after commit |
| Evento (de la bitácora) | `auditEvent`; its `action`, `severity` | One row of the audit log (UC-AUD-001); severities Información, Alerta, Crítico are `INFO`, `WARNING`, `CRITICAL` (BR-AUD-001) |
| Sesión | `session` | One sign-in into one company: a refresh-token family with idle and absolute limits (ADR-0006) |
| Inicio / cierre de sesión | `signIn` / `signOut` | |
| Bloqueo de acceso | `signInLockout` | Sign-in refused from one network address, for any email, after repeated failures there (BR-AUTH-003) |
| Familia de cuentas | `accountFamily` | First digit of the account code (BR-COA-005); one side drawer per family |
| Activo / Pasivo / Patrimonio / Ingreso / Costo / Gasto | `ASSET` / `LIABILITY` / `EQUITY` / `INCOME` / `COST` / `EXPENSE` | Account family codes, digits 1 to 6 |
| Cuenta activa / de baja | `ACTIVE` / `INACTIVE` | Account `status`; prototype `estatus` A / B |
| Cuenta presupuestable | `budgetable` | Account control setting (BR-COA-004) |
| Línea de negocio | `businessLine` | Dimension |
| Cuentas del sistema / rol contable | `systemAccount` / `systemRole` | The account a company names for each role a module posts by (BR-COA-007, ADR-0016): `CASH` Caja, `BANK` Banco, `RECEIVABLES` Clientes (cuentas por cobrar), `VAT_CREDIT` IVA crédito fiscal, `INVENTORY` Inventario, `SUPPLIERS` Proveedores, `VAT_DEBIT` IVA débito fiscal, `SALES` Ventas, `SALES_RETURNS` Devoluciones y descuentos sobre ventas, `COST_OF_SALES` Costo de ventas, `CASH_DIFFERENCE` Diferencias de caja and `CARD_RECEIVABLES` Clientes tarjetas de crédito (increment 7d), `CARD_FEES` Comisiones por tarjetas (built with increment 10a (2026-11-26)), `ISR_WITHHELD` ISR retenido por pagar, `SUPPLIERS_FOREIGN` Proveedores del exterior (slice T-SUP, 2026-12-08, provisional) |
| Proyecto | `project` | Dimension |
| Exigir centro de costo / línea de negocio / proyecto | `requireCostCenter` / `requireBusinessLine` / `requireProject` | Account control settings (BR-COA-004) |
| Ejercicio fiscal | `fiscalYear` | The calendar year (BR-TAX-014); opened by one action that creates its twelve periods (BR-PER-004) |
| Contabilizada / Anulada | `POSTED` / `VOIDED` | Journal entry status codes (BR-JRN-005, BR-JRN-006) |
| Referencia (de una partida) | `reference` | The number of the document behind a manual entry (an invoice, a receipt), at most 30 characters; on a reversal, the number of the entry it reverses (BR-JRN-010) |
| Partida de reversión (RV) | `reversal`, type `RV` | The entry a void creates: debits and credits swapped, referencing the original, dated like it; a manual entry's reversal may take a later date in an open period (BR-JRN-005, BR-JRN-008, ADR-0021). Type `AJ` until slice 12e, when every reversal was renamed `RV` (D1, user 2026-12-01) |
| Tipo de partida / clase de partida | `entryType` (`type`) | Prefix of the entry number. A manual entry's class is `DI` (diario), `AJ` (ajuste) or `AP` (apertura); a reversal is `RV`; the others come with their modules (BR-NUM-001). "Clase" is the word the manual entry's form shows (V136 j136) |
| Partida de ajuste (AJ) | type `AJ`, origin `MANUAL` | A manual entry that adjusts balances, class AJ since slice 12e (before it, `AJ` numbered reversals) |
| Partida de apertura (AP) | type `AP`, origin `MANUAL` | A manual entry that loads opening balances, class AP (slice 12e); any holder of `journal.post`, any open date (user 2026-12-07). Since slice 12f an opening load of stock posts AP too, origin `INVENTORY` (one AP series per year for both) |
| Carga inicial (de inventario) | `stockOpening`, table `stock_opening` (lines `stock_opening_line`) | The stock a company already holds at one branch when it starts on BBA CORE, loaded with several lines and numbered `INI-YYYY-NNNNNN`; it posts one AP entry and enters each line as an `APERTURA` (UC-INV-019..022, BR-INV-021, BR-INV-022; V136 "Carga inicial", `INV60`). Voided whole, by another person (`ANULADA`) |
| Fecha de corte (de una carga inicial) | `cutDate` | The date of a load's movements and of its entry: not after today, in an open month (BR-INV-021). The inventory book also has a "fecha de corte" (`date`, UC-INV-007), its own |
| Importación de artículos | `productImport`; a chunk is `rows` | The client's item master brought into the catalogue from a CSV the browser reads, in chunks of at most 499 rows, each checked (UC-INV-035) and imported whole or not at all (UC-INV-036, BR-INV-033); create only. "Importar artículos" is the screen |
| Estado de carga (del maestro de artículos) | `loadStatus`, read by the web only | The client file's column that says whether a row may be loaded: "APTO PROPUESTO" (ready), "REVISAR" (imported with its review note), "REVISAR ANTES DE CARGAR" and "NO ACTIVAR" (blocked: never sent) |
| Nota de revisión (de un artículo) | `reviewNote`, column `product.review_note` | Why an imported item needs a look (a nonstandard barcode, an incomplete unit, ...), from the file's "REVISAR" rows; shown on the item's page and cleared by a change (UC-INV-005) |
| Ajuste de inventario | `stockAdjustment`, table `stock_adjustment` (lines `stock_adjustment_line`) | Goods brought into or taken out of one branch for one reason, requested by one person and approved or rejected by another (BR-INV-030); number `AJI-YYYY-NNNNNN`; its approval moves the stock and posts an `AJ` entry on its date (BR-INV-031). No void: another adjustment corrects it (UC-INV-030..034) |
| Motivo del ajuste | `reason` | `REGALIA_PROVEEDOR`, `SOBRANTE_CONTEO`, `PRODUCTO_VENCIDO`, `PRODUCTO_DANADO`, `FALTANTE_CONTEO`, `CAMBIO_PROVEEDOR`, `CONSUMO_INTERNO` (BR-INV-030) |
| Regalía de proveedor | `REGALIA_PROVEEDOR` | Goods a supplier gives at no charge, brought in at a value the approver accepts (V231's reason) |
| Sobrante / faltante de conteo | `SOBRANTE_CONTEO` / `FALTANTE_CONTEO`; `countReference` | Goods found above / below the books by a count, named by the count's reference (the count itself is out of slice 17-adj) |
| Producto vencido / dañado | `PRODUCTO_VENCIDO` / `PRODUCTO_DANADO` | Goods taken out because they expired or were damaged |
| Cambio con proveedor | `CAMBIO_PROVEEDOR` | Goods given back to a supplier for others: exits and entries in one adjustment, the difference to the adjustment account |
| Consumo interno (ajuste) | `CONSUMO_INTERNO`; `consumptionAccountId` | Goods taken out for the company's own use, posted to an expense account of family 6 chosen at the request (BR-INV-032) |
| Estado del ajuste: Pendiente / Aplicado / Rechazado | `PENDIENTE` / `APLICADO` / `RECHAZADO` | Stock adjustment `status` (BR-INV-030) |
| Entrada / salida (de un ajuste) | `ENTRADA` / `SALIDA`; movement kinds `AJUSTE_ENTRADA` / `AJUSTE_SALIDA` | A line's direction and the kardex movement its approval writes |
| Ajuste de inventario (rol de cuenta) | `INVENTORY_ADJUSTMENT` | The system role whose account takes an adjustment's net difference: 612010160 "Ajuste de inventario de mermas y regalías", provisional (R-11 a, BR-COA-007) |
| Contrapartida de apertura | `counterAccountId` | The account a load's entry credits for its total, chosen per load: an active posting equity account named by no system role and no bank account (BR-INV-021, provisional on a-59) |
| Socio de la partida | `partner` (`partner.kind`, `partner.id`) | The one customer or supplier a manual entry names, copied to every line (`partner_kind`, `partner_id`); it informs and filters only and never moves the partner's balance (BR-JRN-017). Kinds `CUSTOMER` ("Cliente") and `SUPPLIER` ("Proveedor"); `EMPLOYEE` comes with the employee record (14b) |
| Tipo de socio requerido (cuenta con socio) | `partnerKind` (account) | An account's control setting: a line of a manual entry on it names a partner of this kind (BR-COA-008); "cuenta con socio" is an account with one set |
| Correlativo | `numberSequence` | Counter row per tenant, type and year that gives an entry its number in the posting transaction (BR-NUM-001) |
| Serie de numeración | `numberSeries` | The counters of one type in one year, as the series screen lists them (UC-NUM-001) |
