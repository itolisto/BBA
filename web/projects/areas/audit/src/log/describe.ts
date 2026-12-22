import type { StatusTone } from '@bba/ui';

/** The actions the backend writes today (each use case's "Audit actions"); one not listed shows its raw code. */
export const ACTIONS: readonly string[] =
  // One string, not a list of literals: these are codes of the API, not translation keys (npm run i18n:check reads literals).
  'account.create account.deactivate account.reactivate account.update advance.cancel advance.create advance_refund.record advance_refund.void association_disbursement.create association_disbursement.void association_entry.post association_entry.void association_exception.decide association_exception.request association_exception.revoke association_instruction.create association_instruction.export association_loan.approve association_loan.discard association_loan.export association_loan.promissory_issue association_loan.promissory_upload association_loan.quote association_loan.receive association_loan.reject association_loan.release_reject association_loan.sign association_loan.update association_lot.apply association_lot.cancel_approve association_lot.cancel_reject association_lot.cancel_request association_lot.issue association_lot.return association_lot.send association_member.bank_set association_member.bank_verify association_member.create association_member.update association_payment.create association_payment.void association_rate.create association_saving.create association_saving.void association_settings.accounts association_settings.limit association_statement.copy attendance_import.create attendance_row.update audit.export auth.cosign auth.cosign_alert auth.cosign_failed auth.password_change auth.password_check_failed auth.password_reset auth.password_reset_requested auth.session_revoked auth.sign_in auth.sign_in_failed auth.sign_in_locked auth.sign_out bank_account.create bank_account.update bank_match.create bank_match.remove bank_movement.create bank_movement.void bank_statement.close bank_statement.discard bank_statement.import bank_statement.reopen billing_batch.generate billing_bill.annul billing_bill.correct billing_bill.discard billing_bill.emit billing_bill.rebuild billing_bill.review billing_extra.cancel billing_extra.record budget_line_manager.assign budget_line_manager.remove budget_reservation.create budget_reservation.release budget_segment.approve budget_segment.create budget_segment.discard budget_segment.reject budget_segment.submit budget_segment.update budget_threshold.set budget_version.approve budget_version.create budget_version.discard budget_version.reject budget_version.submit budget_version.update card_settlement.create card_settlement.void cash_deposit.confirm cash_deposit.confirm_void cash_deposit.record cash_deposit.void cash_deposit_correction.record cash_deposit_correction.void cash_flow_commitment.close cash_flow_commitment.create cash_flow_commitment.update cash_flow_expected_date.clear cash_flow_expected_date.set cash_flow_map.clear cash_flow_map.set cash_flow_rubro.create cash_flow_rubro.update cash_flow_setting.update cash_session.close cash_session.open cash_session.review cash_setting.update cash_shortage_repayment.record cash_shortage_repayment.void cash_terminal.create cash_terminal.update company.update company_export.download company_export.request customer.approve customer.cleanup customer.contract_lines customer.contract_rate customer.contracts customer.create customer.reactivate customer.reject customer.stop customer.update customer.validate customer_batch.create customer_note.approve customer_note.reject customer_note.request customer_note.void customer_note.withdraw depreciation_run.create depreciation_run.void dimension.create dimension.delete dimension.update dte_import_batch.import dte_import_row.discard dte_import_row.record dte_import_row.sat_annulled dte_item_map.remove dte_item_map.save employee.create employee.deactivate employee.reactivate employee.update employee.verify_bank establishment.create establishment.update exchange_rate.create exchange_rate.void expense_report.approve expense_report.reject expense_report.submit expense_report.void fiscal_year.open fixed_asset.complete fixed_asset.create fixed_asset.load fixed_asset.update fixed_asset.void fixed_asset_movement.apply fixed_asset_movement.approve fixed_asset_movement.cancel fixed_asset_movement.reject fixed_asset_movement.request fixed_asset_movement.void import_duca.record import_duca.void import_file.advance_attach import_file.advance_detach import_file.cancel import_file.close import_file.close_reject import_file.close_request import_file.create import_file.update invoice_support.confirm isr_withholding.update item_class.create item_class.update journal_entry.post journal_entry.void margin_light_rule.clear margin_light_rule.update payment_setting.update payroll_benefit_application.approve payroll_benefit_application.create payroll_benefit_application.net payroll_benefit_application.pay payroll_benefit_application.reject payroll_benefit_application.release payroll_benefit_application.void payroll_benefit_opening.approve payroll_benefit_opening.create payroll_benefit_opening.reject payroll_contribution.create payroll_contribution.void payroll_employee.assign_post payroll_employee.create payroll_employee.salary payroll_employee.terminate payroll_employee.update payroll_file_change.approve payroll_file_change.discard payroll_held_case.answer payroll_held_case.ask payroll_held_case.mark payroll_held_case.release payroll_held_case.unmark payroll_hr_control.confirm payroll_hr_declaration.create payroll_loan.update payroll_lot.create payroll_lot.drop payroll_monthly_entry.discard payroll_monthly_entry.save payroll_movement.authorise payroll_movement.create payroll_movement.discard payroll_movement.update payroll_movement.withdraw payroll_novelty.update payroll_operator_report.generate payroll_pay_change.approve payroll_pay_change.discard payroll_pay_change.propose payroll_pay_change.reject payroll_payment.create payroll_payment.export payroll_payment.void payroll_period.create payroll_period.reopen payroll_period.validate payroll_run.advance_rules payroll_run.annex_freeze payroll_run.approve payroll_run.close payroll_run.create payroll_run.deductions payroll_run.discard payroll_run.isr_entry payroll_run.load_confirm payroll_run.recall payroll_run.recompute payroll_run.reject payroll_run.return payroll_run.review payroll_run.submit payroll_run.void payroll_run_card.save payroll_settings.update payroll_settlement_draft.save payroll_staff_document.approve payroll_staff_document.record payroll_staff_document.reject payroll_staff_document.return payroll_staff_document.update period.close period.open period.reopen period.reopen_reject period.reopen_request petty_cash_fund.close petty_cash_fund.create petty_cash_fund.update petty_cash_voucher.discard petty_cash_voucher.record price_batch.publish price_setting.update product.branch_price_update product.create product.price_tiers_update product.update product_import.chunk profile.create profile.deactivate profile.reactivate profile.update purchase_order.approve purchase_order.cancel purchase_order.create purchase_order.reject purchase_order.review purchase_order.submit purchase_order.update quote.cancel quote.create quote.update receipt.record receipt.return receipt.return_void receipt.void report.export salary_advance.release salary_advance.settle salary_advance.unsettle sale.certify sale.issue sale.payroll_plan sale.reject sale.void sale.void_refused sale.void_request sale_note.authorize sale_note.certify sale_note.reject sale_note.reject_fel sale_note.request sale_note.void sale_note.void_refused sale_note.void_request sale_note.withdraw sale_store_credit.reconcile sat_payment.approve sat_payment.prepare sat_payment.reference sat_payment.reject sat_payment.void stock_adjustment.approve stock_adjustment.reject stock_adjustment.request stock_opening.create stock_opening.void stock_transfer.approve stock_transfer.create stock_transfer.reject store_credit_batch.apply store_credit_batch.emit store_credit_batch.return store_credit_matrix.approve store_credit_matrix.create store_credit_matrix.discard store_credit_matrix.reject store_credit_matrix.submit store_credit_matrix.update supplier.approve supplier.create supplier.deactivate supplier.reactivate supplier.reject supplier.update supplier.validate supplier_credit_note.record supplier_credit_note.void supplier_document.attach supplier_document.remove supplier_invoice.authorize supplier_invoice.compare supplier_invoice.discard supplier_invoice.record supplier_invoice.reject_difference supplier_invoice.support_review supplier_invoice.void supplier_payment.approve supplier_payment.prepare supplier_payment.reference supplier_payment.reject supplier_payment.void supplier_regularisation.approve supplier_regularisation.reject supplier_regularisation.request supplier_regularisation.void system_account.update user.accept user.invitation_resend user.invite user.update year_close.approve year_close.reject year_close.request year_close.void'.split(
    ' '
  );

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

/** "Evento": the action's Spanish name, or the raw code (web/CLAUDE.md, i18n). */
export function actionText(action: string): Text {
  return ACTIONS.includes(action) ? { key: `audit.action.${action}`, params: {} } : { key: action, params: {} };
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
 * The rows of "Campo, Antes, Después" (UC-AUD-002 step 5): every key of before or after, in the order they first appear, except
 * a key with the same value on both sides: an event may carry what names its record (an account's or a value's code) on both.
 */
export function changeRows(before: unknown, after: unknown): { field: string; before: string; after: string }[] {
  const asObject = (value: unknown): Record<string, unknown> =>
    value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : {};
  const b = asObject(before);
  const a = asObject(after);
  const show = (value: unknown) =>
    value === undefined ? '' : value === null ? '—' : typeof value === 'object' ? JSON.stringify(value) : String(value);
  return [...new Set([...Object.keys(b), ...Object.keys(a)])]
    .filter((field) => !(field in b && field in a && show(b[field]) === show(a[field])))
    .map((field) => ({ field, before: show(b[field]), after: show(a[field]) }));
}
