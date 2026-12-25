import type { StatusTone } from '@bba/ui';
import { EVENT_ACTIONS } from '@bba/widgets';

/** The actions the audit log lists and filters by: the event catalogue's own list (`@bba/widgets`, UX-6). */
export const ACTIONS: readonly string[] = EVENT_ACTIONS;

/** The kinds of record an event names; one not listed shows its raw code. */
export const ENTITY_TYPES = [
  'account',
  'accounting_period',
  'advance',
  'advance_refund',
  'app_user',
  'association_disbursement',
  'association_instruction',
  'association_loan',
  'association_lot',
  'association_member',
  'association_rate',
  'association_saving',
  'association_settings',
  'audit_log',
  'auth_session',
  'bank_account',
  'bank_match',
  'bank_movement',
  'bank_statement',
  'billing_batch',
  'billing_bill',
  'billing_extra_service',
  'branch',
  'budget_reservation',
  'business_line',
  'card_settlement',
  'cash_flow_commitment',
  'cash_flow_expected_date',
  'cash_flow_setting',
  'cash_deposit',
  'cash_deposit_correction',
  'cash_session',
  'cash_setting',
  'cash_shortage_repayment',
  'cash_terminal',
  'company_export',
  'company_profile',
  'cost_center',
  'customer',
  'customer_note',
  'customer_refund',
  'dte_import_batch',
  'dte_import_row',
  'dte_item_map',
  'employee',
  'exchange_rate',
  'fel_establishment',
  'fiscal_year',
  'import_duca',
  'import_file',
  'item_class',
  'journal_entry',
  'payroll_benefit_application',
  'payroll_benefit_opening',
  'payroll_contribution_payment',
  'payroll_employee',
  'payroll_hr_control',
  'payroll_hr_declaration',
  'payroll_movement',
  'payroll_operator_report',
  'payroll_pay_change',
  'payroll_payment',
  'payroll_period',
  'attendance_import',
  'attendance_row',
  'payment_setting',
  'payroll_run',
  'payroll_run_annex',
  'payroll_run_card',
  'payroll_settings',
  'payroll_settlement_draft',
  'payroll_staff_document',
  'petty_cash_fund',
  'petty_cash_voucher',
  'product',
  'profile',
  'project',
  'purchase_order',
  'receipt',
  'region',
  'report',
  'sale',
  'sale_note',
  'sale_store_credit',
  'stock_transfer',
  'store_credit_batch',
  'store_credit_matrix',
  'supplier',
  'supplier_credit_note',
  'supplier_invoice',
  'supplier_payment',
  'supplier_regularisation',
  'expense_report',
  'sat_payment',
  'isr_withholding',
  'invoice_support',
  'system_account',
  'year_close',
  'budget_line_manager',
  'budget_segment',
  'budget_version',
  'budget_warning_threshold',
  'cash_flow_map',
  'cash_flow_rubro',
  'customer_batch',
  'depreciation_run',
  'fixed_asset',
  'fixed_asset_movement',
  'margin_light_rule',
  'payroll_file_change',
  'payroll_held_case',
  'payroll_loan',
  'payroll_lot',
  'price_batch',
  'price_setting',
  'product_import',
  'quote',
  'stock_adjustment',
  'stock_opening',
  'supplier_document'
] as const;

/** A pay period as "Q1 11/2026" from its kind and its month's first day (`2026-11-01`). */
function periodText(kind: string | null, month: string | null): Text | null {
  const match = month ? /^(\d{4})-(\d{2})/.exec(month) : null;
  return kind && match ? { key: 'audit.record.payrollPeriod', params: { kind, month: `${match[2]}/${match[1]}` } } : null;
}

/** An ISO day as DD/MM/YYYY. */
function dayText(iso: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso);
  return match ? `${match[3]}/${match[2]}/${match[1]}` : iso;
}

/** The dimension tables, named in the log by their code (UC-DIM-002..004 write `code` in every event). */
const DIMENSIONS = ['region', 'branch', 'cost_center', 'business_line', 'project'];

export interface Text {
  readonly key: string;
  readonly params: Record<string, unknown>;
}

/**
 * "Descripción" (UC-AUD-001): the record the event touched, named from the event's summary when it carries the key that names it
 * ("Cuenta 111010103", "Partida 2026-000123", "Período 10/2026"), otherwise by its kind alone.
 */
export function recordText(entityType: string, summary: Record<string, unknown>): Text {
  if (!(ENTITY_TYPES as readonly string[]).includes(entityType)) return { key: entityType, params: {} };
  const value = (name: string) => (summary[name] === undefined || summary[name] === null ? null : String(summary[name]));
  const named: Record<string, () => Text | null> = {
    account: () => (value('code') ? { key: 'audit.record.accountCode', params: { code: value('code') } } : null),
    journal_entry: () => (value('number') ? { key: 'audit.record.entryNumber', params: { number: value('number') } } : null),
    accounting_period: () =>
      value('year') && value('month')
        ? { key: 'audit.record.periodMonth', params: { month: value('month')!.padStart(2, '0'), year: value('year') } }
        : null,
    fiscal_year: () => (value('year') ? { key: 'audit.record.yearNumber', params: { year: value('year') } } : null),
    supplier: () => (value('code') ? { key: 'audit.record.supplierCode', params: { code: value('code') } } : null),
    customer: () => (value('code') ? { key: 'audit.record.customerCode', params: { code: value('code') } } : null),
    sale: () => (value('number') ? { key: 'audit.record.saleNumber', params: { number: value('number') } } : null),
    receipt: () => (value('number') ? { key: 'audit.record.receiptNumber', params: { number: value('number') } } : null),
    cash_session: () => (value('number') ? { key: 'audit.record.cashSessionNumber', params: { number: value('number') } } : null),
    // A deposit's events name its session and its slip (UC-POS-004, UC-POS-006), not a number of its own.
    cash_deposit: () =>
      value('session')
        ? { key: 'audit.record.cashDeposit', params: { session: value('session'), slip: value('slipReference') ?? '—' } }
        : null,
    // 10a-2 (UC-POS-010, UC-POS-011): a correction's events name the deposit's session and slip, as the deposit's do.
    cash_deposit_correction: () =>
      value('session')
        ? { key: 'audit.record.cashDepositCorrection', params: { session: value('session'), slip: value('slipReference') ?? '—' } }
        : null,
    // 10b (UC-INT-002, -004..006): a received DTE's events name it by its number, the one of its keys the list's summary carries
    // (the series, the issuer and a batch's file name are in the event's detail, UC-AUD-002); a batch by its kind alone.
    dte_import_row: () => (value('number') ? { key: 'audit.record.dteNumber', params: { number: value('number') } } : null),
    product: () => (value('code') ? { key: 'audit.record.productCode', params: { code: value('code') } } : null),
    // Slice 20a (UC-PRL-003..009): a labour file's events name it by the company's employee code.
    payroll_employee: () =>
      value('employeeCode') ? { key: 'audit.record.labourFileCode', params: { code: value('employeeCode') } } : null,
    // T-PRL P3 (UC-PRL-051..054, UC-PRL-056..059): a pay change's and a staff document's events name the file by its employee code.
    payroll_pay_change: () =>
      value('employeeCode') ? { key: 'audit.record.labourFileCode', params: { code: value('employeeCode') } } : null,
    // T-PRL P4 (UC-PRL-061..073): an opening's and an application's events name the file by its employee code.
    payroll_benefit_opening: () =>
      value('employeeCode') ? { key: 'audit.record.labourFileCode', params: { code: value('employeeCode') } } : null,
    payroll_benefit_application: () =>
      value('employeeCode') ? { key: 'audit.record.labourFileCode', params: { code: value('employeeCode') } } : null,
    payroll_staff_document: () =>
      value('employeeCode') ? { key: 'audit.record.labourFileCode', params: { code: value('employeeCode') } } : null,
    // Slice 20c (UC-PRL-047, UC-PRL-011, UC-PRL-015, UC-PRL-016): a period's and an import's events name the period by its kind and
    // month (`month` is the month's first day); a corrected row by its employee code and day. Novedades are the labour file's events.
    // Slice 20d (UC-PRL-017..025): a run's events name it by its number.
    // T-PRL-RUN RUN-5 (UC-PRL-092): an operator report's events name it by its number (`<run>-OPn`).
    payroll_operator_report: () =>
      value('number') ? { key: 'audit.record.payrollOperatorReportNumber', params: { number: value('number') } } : null,
    payroll_run: () => (value('number') ? { key: 'audit.record.payrollRunNumber', params: { number: value('number') } } : null),
    // Slice 20e (UC-PRL-026..029): a payment's events name its run's number (`run`).
    payroll_payment: () => (value('run') ? { key: 'audit.record.payrollRunNumber', params: { number: value('run') } } : null),
    payroll_period: () => periodText(value('kind'), value('month')),
    attendance_import: () => periodText(value('kind'), value('month')),
    attendance_row: () =>
      value('employeeCode') && value('date')
        ? { key: 'audit.record.attendanceRow', params: { code: value('employeeCode'), date: dayText(value('date')!) } }
        : null,
    item_class: () => (value('code') ? { key: 'audit.record.itemClassCode', params: { code: value('code') } } : null),
    purchase_order: () => (value('number') ? { key: 'audit.record.purchaseOrderNumber', params: { number: value('number') } } : null),
    supplier_invoice: () => (value('number') ? { key: 'audit.record.supplierInvoiceNumber', params: { number: value('number') } } : null),
    supplier_payment: () => (value('number') ? { key: 'audit.record.supplierPaymentNumber', params: { number: value('number') } } : null),
    // Slice 14g (UC-TRE-037..041): a commitment's events name it by its description, a moved date's by its document's number.
    cash_flow_commitment: () =>
      value('description') ? { key: 'audit.record.cashFlowCommitment', params: { description: value('description') } } : null,
    cash_flow_expected_date: () =>
      value('number') ? { key: 'audit.record.cashFlowExpectedDate', params: { number: value('number') } } : null,
    sat_payment: () => (value('number') ? { key: 'audit.record.satPaymentNumber', params: { number: value('number') } } : null),
    // Slice 14c-1 (UC-PAY-029, -040, -033, -034): an advance's and a refund's events name them by their number.
    advance: () => (value('number') ? { key: 'audit.record.advanceNumber', params: { number: value('number') } } : null),
    // Slice 14d-1 (UC-PAY-050, UC-PAY-053): a supplier's credit note by its number.
    supplier_credit_note: () =>
      value('number') ? { key: 'audit.record.supplierCreditNoteNumber', params: { number: value('number') } } : null,
    // Slice 15c (UC-SAL-029..033): a customer note's events name it by its number.
    expense_report: () => (value('number') ? { key: 'audit.record.expenseReportNumber', params: { number: value('number') } } : null),
    supplier_regularisation: () =>
      value('number') ? { key: 'audit.record.supplierRegularisationNumber', params: { number: value('number') } } : null,
    customer_note: () => (value('number') ? { key: 'audit.record.customerNoteNumber', params: { number: value('number') } } : null),
    // T-REF 5b (UC-SAL-063..067): a refund's events name it by its number.
    customer_refund: () => (value('number') ? { key: 'audit.record.customerRefundNumber', params: { number: value('number') } } : null),
    // Slice 15d (UC-SAL-036..041): a sale note's events name it by its number.
    sale_note: () => (value('number') ? { key: 'audit.record.saleNoteNumber', params: { number: value('number') } } : null),
    // V270 build, slice A1 (UC-CLI-027..033): a matrix version's events name it by its number.
    store_credit_matrix: () =>
      value('number') ? { key: 'audit.record.storeCreditMatrixNumber', params: { number: value('number') } } : null,
    advance_refund: () => (value('number') ? { key: 'audit.record.advanceRefundNumber', params: { number: value('number') } } : null),
    // Slice 16c (UC-PUR-022..026, UC-PUR-030, UC-PUR-031): a file's events name it by its number, a DUCA's by its own (the file's
    // number is in the detail).
    import_file: () => (value('number') ? { key: 'audit.record.importFileNumber', params: { number: value('number') } } : null),
    import_duca: () => (value('ducaNumber') ? { key: 'audit.record.importDucaNumber', params: { number: value('ducaNumber') } } : null),
    // Slice 21a (UC-BIL-004): a batch's generation names it by its number (none when nothing was billed); a pre-invoice's and an
    // extra service's events carry no key the list's summary keeps, so they are named by their kind (the detail has the rest).
    billing_batch: () => (value('number') ? { key: 'audit.record.billingBatch', params: { number: value('number') } } : null),
    stock_transfer: () => (value('number') ? { key: 'audit.record.transferNumber', params: { number: value('number') } } : null),
    bank_account: () => (value('name') ? { key: 'audit.record.bankAccountName', params: { name: value('name') } } : null),
    bank_movement: () => (value('entry') ? { key: 'audit.record.bankMovementEntry', params: { number: value('entry') } } : null),
    // 10a: a statement's and a match's events name the bank account and the month (UC-TRE-009, -011, -013, -023..025).
    bank_statement: () =>
      value('bankAccount') && value('month')
        ? {
            key: 'audit.record.bankStatement',
            params: { account: value('bankAccount'), month: value('month')!.padStart(2, '0'), year: value('year') }
          }
        : null,
    bank_match: () =>
      value('bankAccount') && value('month')
        ? {
            key: 'audit.record.bankMatch',
            params: { account: value('bankAccount'), month: value('month')!.padStart(2, '0'), year: value('year') }
          }
        : null,
    card_settlement: () =>
      value('processorReference')
        ? { key: 'audit.record.cardSettlement', params: { processor: value('processor') ?? '', reference: value('processorReference') } }
        : value('entry')
          ? { key: 'audit.record.entryNumber', params: { number: value('entry') } }
          : null,
    system_account: () => (value('role') ? { key: `audit.record.systemAccount.${value('role')}`, params: {} } : null),
    app_user: () =>
      value('name') || value('email') ? { key: 'audit.record.userName', params: { name: value('name') ?? value('email') } } : null
  };
  if (DIMENSIONS.includes(entityType) && value('code')) {
    return { key: `audit.record.${entityType}`, params: { code: value('code'), name: value('name') ?? '' } };
  }
  return named[entityType]?.() ?? { key: `audit.entity.${entityType}`, params: {} };
}

/** The severity's tag (components.md, tone table: "Información", "Alerta", "Crítico"). */
export function severityTone(severity: string): StatusTone {
  return severity === 'CRITICAL' ? 'danger' : severity === 'WARNING' ? 'warning' : 'neutral';
}

/**
 * Why an event is "Crítico" (AUD-02, BR-AUD-002), by its action: the group of reasons the row names under its tag. The list answer
 * does not carry the amounts (a deposit's difference), so a reason names what makes the kind of event critical. An action not listed
 * names none.
 */
const CRITICAL_REASON_ACTIONS: Readonly<Record<string, string>> = {
  period:
    'period.open period.close period.reopen period.reopen_request year_close.request year_close.approve year_close.reject year_close.void',
  void: 'sale.void sale_note.void customer_note.void customer_refund.void supplier_credit_note.void advance_refund.void cash_shortage_repayment.void cash_deposit.confirm_void cash_deposit_correction.void',
  note: 'sale_note.authorize customer_note.approve supplier_credit_note.record',
  refund: 'advance_refund.record customer_refund.approve',
  cash: 'cash_deposit.confirm cash_deposit_correction.record cash_session.close cash_session.review cash_shortage_repayment.record',
  access: 'profile.create profile.update profile.deactivate profile.reactivate',
  account: 'account.deactivate account.reactivate',
  export: 'company_export.request company_export.download audit.export'
};
const CRITICAL_REASONS: ReadonlyMap<string, string> = new Map(
  Object.entries(CRITICAL_REASON_ACTIONS).flatMap(([group, actions]) =>
    actions.split(' ').map((action): [string, string] => [action, group])
  )
);

/** The translation key of the reason a critical event is critical, or null for another severity or an action with none listed. */
export function severityReasonKey(severity: string, action: string): string | null {
  const group = severity === 'CRITICAL' ? CRITICAL_REASONS.get(action) : undefined;
  return group ? `audit.reason.${group}` : null;
}

/** The page of each kind of record an event may name, by the route prefix its list uses; a kind not listed has no page to open. */
const RECORD_PAGES: Readonly<Record<string, string>> = {
  journal_entry: '/contabilidad/partidas',
  sale: '/ventas',
  receipt: '/ventas/cobros',
  sale_note: '/ventas/notas-de-credito-y-debito',
  customer_note: '/ventas/notas-de-cargo-y-abono',
  customer_refund: '/ventas/reembolsos',
  supplier_invoice: '/compras/facturas',
  supplier_payment: '/compras/pagos',
  purchase_order: '/compras/ordenes',
  supplier: '/socios/proveedores',
  customer: '/socios/clientes',
  employee: '/socios/empleados',
  fixed_asset: '/activos-fijos/maestro',
  stock_adjustment: '/inventario/ajustes',
  product: '/inventario/articulos',
  budget_version: '/reportes/presupuestos',
  budget_segment: '/reportes/segmentos-presupuestarios',
  payroll_run: '/nomina/planillas',
  bank_account: '/tesoreria/cuentas-bancarias'
};

/** The router commands that open the record an event names (AUD-03), or null when this app has no page for its kind. */
export function recordRoute(entityType: string, entityId: string): string[] | null {
  const prefix = RECORD_PAGES[entityType];
  return prefix ? [prefix, entityId] : null;
}

/** The kinds of record whose history the log keeps nothing for: a sign-in's record is its session, the log's own is the export. */
const NO_HISTORY = ['auth_session', 'audit_log'];

/** True when "Ver historial del registro" leads somewhere: the record has an id and is a kind whose events accumulate. */
export function hasHistory(entityType: string, entityId: string | null | undefined): boolean {
  return !!entityId && !NO_HISTORY.includes(entityType);
}

/**
 * The browser and system of a user-agent string, "Chrome 159 · macOS" (GAP-AUD-02); null when it names neither. The full string is
 * what the auditor may still want to read, so the dialog keeps it behind "Ver detalle técnico".
 */
export function summariseAgent(agent: string | null | undefined): string | null {
  if (!agent) return null;
  const browsers: [string, RegExp][] = [
    ['Edge', /Edg\/(\d+)/],
    ['Opera', /OPR\/(\d+)/],
    ['Firefox', /Firefox\/(\d+)/],
    ['Chrome', /Chrome\/(\d+)/],
    ['Safari', /Version\/(\d+)[\d.]* .*Safari/]
  ];
  const systems: [string, RegExp][] = [
    ['Android', /Android/],
    ['iOS', /iPhone|iPad|iPod/],
    ['Windows', /Windows/],
    ['macOS', /Mac OS X|Macintosh/],
    ['Linux', /Linux/]
  ];
  const browser = browsers.map(([name, pattern]) => ({ name, match: pattern.exec(agent) })).find((candidate) => candidate.match);
  const system = systems.find(([, pattern]) => pattern.test(agent))?.[0] ?? null;
  const left = browser ? `${browser.name} ${browser.match![1]}` : null;
  return left && system ? `${left} · ${system}` : (left ?? system);
}
