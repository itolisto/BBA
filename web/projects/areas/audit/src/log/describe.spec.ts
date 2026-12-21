import catalogue from '../../i18n/es.json';
import { ACTIONS, ENTITY_TYPES, actionText, changeRows, recordText, severityTone } from './describe';

describe('the words of an audit event', () => {
  it('names a known action and keeps an unknown one raw', () => {
    expect(actionText('period.close').key).toBe('audit.action.period.close');
    expect(actionText('modulo.nuevo').key).toBe('modulo.nuevo');
  });

  it('names the record from the summary, or by its kind alone', () => {
    expect(recordText('account', { code: '111010103' })).toEqual({ key: 'audit.record.accountCode', params: { code: '111010103' } });
    expect(recordText('accounting_period', { year: 2026, month: 3 }).params).toEqual({ month: '03', year: '2026' });
    expect(recordText('journal_entry', {}).key).toBe('audit.entity.journal_entry');
    expect(recordText('system_account', { role: 'CASH' }).key).toBe('audit.record.systemAccount.CASH');
    expect(recordText('supplier', { code: 'PRV-2026-000001' })).toEqual({
      key: 'audit.record.supplierCode',
      params: { code: 'PRV-2026-000001' }
    });
    expect(recordText('cost_center', { code: '02', name: 'Ventas' })).toEqual({
      key: 'audit.record.cost_center',
      params: { code: '02', name: 'Ventas' }
    });
    expect(recordText('purchase_order', { number: 'OC-2026-000001' })).toEqual({
      key: 'audit.record.purchaseOrderNumber',
      params: { number: 'OC-2026-000001' }
    });
    expect(actionText('purchase_order.review').key).toBe('audit.action.purchase_order.review');
    expect(recordText('sale', { number: 'VTA-2026-000001' })).toEqual({
      key: 'audit.record.saleNumber',
      params: { number: 'VTA-2026-000001' }
    });
    expect(recordText('customer', { code: 'CLI-2026-000001' })).toEqual({
      key: 'audit.record.customerCode',
      params: { code: 'CLI-2026-000001' }
    });
    expect(actionText('sale.void_request').key).toBe('audit.action.sale.void_request');
    // T-PRL-RUN RUN-5 (UC-PRL-091, UC-PRL-092): an employee's card and the operator report.
    expect(actionText('payroll_run_card.save').key).toBe('audit.action.payroll_run_card.save');
    expect(actionText('payroll_operator_report.generate').key).toBe('audit.action.payroll_operator_report.generate');
    expect(recordText('payroll_operator_report', { number: 'NOM-2026-000123-OP1' })).toEqual({
      key: 'audit.record.payrollOperatorReportNumber',
      params: { number: 'NOM-2026-000123-OP1' }
    });
    expect(recordText('payroll_run_card', {}).key).toBe('audit.entity.payroll_run_card');
    // Slice 21a: a batch by its number, a generation that billed nothing and a pre-invoice by their kind.
    expect(recordText('billing_batch', { number: 'FM-2026-000001' })).toEqual({
      key: 'audit.record.billingBatch',
      params: { number: 'FM-2026-000001' }
    });
    expect(recordText('billing_batch', { number: null }).key).toBe('audit.entity.billing_batch');
    expect(recordText('billing_bill', {}).key).toBe('audit.entity.billing_bill');
    // Slice 14c-1: an advance and its refund by their numbers.
    expect(recordText('advance', { number: 'ANT-2026-000001' })).toEqual({
      key: 'audit.record.advanceNumber',
      params: { number: 'ANT-2026-000001' }
    });
    expect(recordText('advance_refund', { number: 'RAN-2026-000001' })).toEqual({
      key: 'audit.record.advanceRefundNumber',
      params: { number: 'RAN-2026-000001' }
    });
    // Slice 14d-1: a supplier's credit note by its number.
    expect(recordText('supplier_credit_note', { number: 'NCC-2026-000001' })).toEqual({
      key: 'audit.record.supplierCreditNoteNumber',
      params: { number: 'NCC-2026-000001' }
    });
    expect(recordText('supplier_regularisation', { number: 'REG-2026-000001' })).toEqual({
      key: 'audit.record.supplierRegularisationNumber',
      params: { number: 'REG-2026-000001' }
    });
    expect(recordText('customer_note', { number: 'NRC-2026-000001' })).toEqual({
      key: 'audit.record.customerNoteNumber',
      params: { number: 'NRC-2026-000001' }
    });
    expect(recordText('sale_note', { number: 'NCV-2026-000001' })).toEqual({
      key: 'audit.record.saleNoteNumber',
      params: { number: 'NCV-2026-000001' }
    });
    // V270 build, slice A1: a matrix version by its number; its six actions are named.
    expect(recordText('store_credit_matrix', { number: 3 })).toEqual({
      key: 'audit.record.storeCreditMatrixNumber',
      params: { number: '3' }
    });
    expect(recordText('store_credit_matrix', {}).key).toBe('audit.entity.store_credit_matrix');
    for (const verb of ['create', 'update', 'discard', 'submit', 'approve', 'reject']) {
      expect(actionText(`store_credit_matrix.${verb}`).key).toBe(`audit.action.store_credit_matrix.${verb}`);
    }
    // Slice A2: the batch's three actions and a reconciliation are named, their records by the kind (no number in the summary).
    for (const action of [
      'store_credit_batch.emit',
      'store_credit_batch.return',
      'store_credit_batch.apply',
      'sale_store_credit.reconcile'
    ]) {
      expect(actionText(action).key).toBe(`audit.action.${action}`);
    }
    expect(recordText('store_credit_batch', {}).key).toBe('audit.entity.store_credit_batch');
    expect(actionText('billing_bill.discard').key).toBe('audit.action.billing_bill.discard');
    expect(recordText('receipt', { number: 'REC-2026-000001' })).toEqual({
      key: 'audit.record.receiptNumber',
      params: { number: 'REC-2026-000001' }
    });
    expect(actionText('receipt.void').key).toBe('audit.action.receipt.void');
    expect(actionText('customer.stop').key).toBe('audit.action.customer.stop');
    // 7d (UC-POS-003..006): a session by its number, a deposit by its session and slip.
    expect(recordText('cash_session', { number: 'CAJ-2026-000001' })).toEqual({
      key: 'audit.record.cashSessionNumber',
      params: { number: 'CAJ-2026-000001' }
    });
    expect(recordText('cash_deposit', { session: 'CAJ-2026-000001', slipReference: 'BOL-1' })).toEqual({
      key: 'audit.record.cashDeposit',
      params: { session: 'CAJ-2026-000001', slip: 'BOL-1' }
    });
    expect(recordText('cash_deposit', {}).key).toBe('audit.entity.cash_deposit');
    expect(actionText('cash_session.close').key).toBe('audit.action.cash_session.close');
    expect(actionText('cash_deposit.void').key).toBe('audit.action.cash_deposit.void');
    // The 7d fix round (UC-POS-007, UC-POS-009): the review of a close and the company's cash-difference limit.
    expect(actionText('cash_session.review').key).toBe('audit.action.cash_session.review');
    expect(actionText('cash_setting.update').key).toBe('audit.action.cash_setting.update');
    expect(recordText('cash_setting', {}).key).toBe('audit.entity.cash_setting');
    // 10a-2: a deposit's correction by its session and slip; a cheque's return is an event of the receipt.
    expect(recordText('cash_deposit_correction', { session: 'CAJ-2026-000001', slipReference: 'BOL-1' })).toEqual({
      key: 'audit.record.cashDepositCorrection',
      params: { session: 'CAJ-2026-000001', slip: 'BOL-1' }
    });
    expect(actionText('cash_deposit_correction.void').key).toBe('audit.action.cash_deposit_correction.void');
    expect(actionText('receipt.return').key).toBe('audit.action.receipt.return');
    expect(actionText('receipt.return_void').key).toBe('audit.action.receipt.return_void');
    // 10b (UC-INT-002, -004..006): the four events of the received DTEs; a row by its DTE number, a batch by its kind.
    for (const action of ['dte_import_batch.import', 'dte_import_row.record', 'dte_import_row.discard', 'dte_import_row.sat_annulled']) {
      expect(actionText(action).key).toBe(`audit.action.${action}`);
    }
    expect(recordText('dte_import_row', { number: '301-ABC' })).toEqual({ key: 'audit.record.dteNumber', params: { number: '301-ABC' } });
    expect(recordText('dte_import_row', {}).key).toBe('audit.entity.dte_import_row');
    expect(recordText('dte_import_batch', {}).key).toBe('audit.entity.dte_import_batch');
    expect(recordText('otra_tabla', {}).key).toBe('otra_tabla');
  });

  it('labels every action, kind and named record it lists (dynamic keys escape i18n:check)', () => {
    const text = catalogue.audit as unknown as Record<string, unknown>;
    const at = (path: string): unknown =>
      path.split('.').reduce<unknown>((node, part) => {
        if (node && typeof node === 'object') {
          const map = node as Record<string, unknown>;
          return part in map ? map[part] : undefined;
        }
        return undefined;
      }, text);
    // An action is either a nested key (`customer.approve`) or a dotted one (`bank_account.create`).
    const action = (code: string) => at(`action.${code}`) ?? (text['action'] as Record<string, unknown>)[code];
    for (const code of ACTIONS) expect(action(code), code).toBeTruthy();
    for (const kind of ENTITY_TYPES) expect(at(`entity.${kind}`), kind).toBeTruthy();
    expect(at('record.dteNumber')).toBeTruthy();
    for (const field of ['batch', 'position', 'invoice', 'previousInvoice', 'mode', 'vat', 'fileVat', 'vatDiffers', 'fileName', 'state']) {
      expect(at(`field.${field}`), field).toBeTruthy();
    }
  });

  it('gives each severity its tone', () => {
    expect([severityTone('INFO'), severityTone('WARNING'), severityTone('CRITICAL')]).toEqual(['neutral', 'warning', 'danger']);
  });

  it('lists every changed field once, before and after', () => {
    expect(changeRows({ name: 'A', active: true }, { name: 'B', profileId: null })).toEqual([
      { field: 'name', before: 'A', after: 'B' },
      { field: 'active', before: 'true', after: '' },
      { field: 'profileId', before: '', after: '—' }
    ]);
    expect(changeRows(null, undefined)).toEqual([]);
    // The code that names the record, the same on both sides, is not a change.
    expect(changeRows({ code: '02', name: 'Ventas' }, { code: '02', name: 'Comercial' })).toEqual([
      { field: 'name', before: 'Ventas', after: 'Comercial' }
    ]);
  });
});
