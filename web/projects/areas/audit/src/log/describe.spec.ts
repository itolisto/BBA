import catalogue from '../../i18n/es.json';
import { ENTITY_TYPES, hasHistory, recordRoute, recordText, severityReasonKey, severityTone, summariseAgent } from './describe';

describe('the words of an audit event', () => {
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
    expect(recordText('sale', { number: 'VTA-2026-000001' })).toEqual({
      key: 'audit.record.saleNumber',
      params: { number: 'VTA-2026-000001' }
    });
    expect(recordText('customer', { code: 'CLI-2026-000001' })).toEqual({
      key: 'audit.record.customerCode',
      params: { code: 'CLI-2026-000001' }
    });
    // T-PRL-RUN RUN-5 (UC-PRL-091, UC-PRL-092): an employee's card and the operator report.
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
    // Slice A2: the batch's three actions and a reconciliation are named, their records by the kind (no number in the summary).
    expect(recordText('store_credit_batch', {}).key).toBe('audit.entity.store_credit_batch');
    expect(recordText('receipt', { number: 'REC-2026-000001' })).toEqual({
      key: 'audit.record.receiptNumber',
      params: { number: 'REC-2026-000001' }
    });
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
    // The 7d fix round (UC-POS-007, UC-POS-009): the review of a close and the company's cash-difference limit.
    expect(recordText('cash_setting', {}).key).toBe('audit.entity.cash_setting');
    // 10a-2: a deposit's correction by its session and slip; a cheque's return is an event of the receipt.
    expect(recordText('cash_deposit_correction', { session: 'CAJ-2026-000001', slipReference: 'BOL-1' })).toEqual({
      key: 'audit.record.cashDepositCorrection',
      params: { session: 'CAJ-2026-000001', slip: 'BOL-1' }
    });
    // 10b (UC-INT-002, -004..006): the four events of the received DTEs; a row by its DTE number, a batch by its kind.
    expect(recordText('dte_import_row', { number: '301-ABC' })).toEqual({ key: 'audit.record.dteNumber', params: { number: '301-ABC' } });
    expect(recordText('dte_import_row', {}).key).toBe('audit.entity.dte_import_row');
    expect(recordText('dte_import_batch', {}).key).toBe('audit.entity.dte_import_batch');
    expect(recordText('otra_tabla', {}).key).toBe('otra_tabla');
  });

  it("labels every kind and named record it lists (dynamic keys escape i18n:check; the actions are the event catalogue's)", () => {
    const text = catalogue.audit as unknown as Record<string, unknown>;
    const at = (path: string): unknown =>
      path.split('.').reduce<unknown>((node, part) => {
        if (node && typeof node === 'object') {
          const map = node as Record<string, unknown>;
          return part in map ? map[part] : undefined;
        }
        return undefined;
      }, text);
    for (const kind of ENTITY_TYPES) expect(at(`entity.${kind}`), kind).toBeTruthy();
    expect(at('record.dteNumber')).toBeTruthy();
  });

  it('names why a critical event is critical, and nothing for another severity or an unlisted action', () => {
    expect(severityReasonKey('CRITICAL', 'period.close')).toBe('audit.reason.period');
    expect(severityReasonKey('CRITICAL', 'cash_deposit.confirm')).toBe('audit.reason.cash');
    expect(severityReasonKey('INFO', 'cash_deposit.confirm')).toBeNull();
    expect(severityReasonKey('CRITICAL', 'auth.sign_in')).toBeNull();
  });

  it('gives each severity its tone', () => {
    expect([severityTone('INFO'), severityTone('WARNING'), severityTone('CRITICAL')]).toEqual(['neutral', 'warning', 'danger']);
  });
});

describe('what the event dialog and the rows say about origin and record', () => {
  it('summarises a user agent as browser and system', () => {
    expect(
      summariseAgent(
        'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36'
      )
    ).toBe('Chrome 159 · macOS');
    expect(
      summariseAgent('Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/150.0.0.0 Safari/537.36 Edg/150.0.0.0')
    ).toBe('Edge 150 · Windows');
    expect(summariseAgent(null)).toBeNull();
    expect(summariseAgent('curl/8.0')).toBeNull();
  });

  it('opens the records it has a page for and offers history only where there is some', () => {
    expect(recordRoute('journal_entry', 'abc')).toEqual(['/contabilidad/partidas', 'abc']);
    expect(recordRoute('account', 'abc')).toBeNull();
    expect(hasHistory('auth_session', 'abc')).toBe(false);
    expect(hasHistory('journal_entry', null)).toBe(false);
    expect(hasHistory('journal_entry', 'abc')).toBe(true);
  });
});
