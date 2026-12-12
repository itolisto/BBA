import { describe, expect, it } from 'vitest';
import {
  type DraftVoucher,
  balanceAfter,
  fundReportBody,
  pickedMinDate,
  pickedTotal,
  voucherActionsOf,
  voucherBody,
  voucherComplete,
  voucherListQuery
} from './petty-cash-rules';

const FUND = '3f0c0f6e-2a53-4d0e-9d52-0d2f6e3a9c11';

const draft = (over: Partial<DraftVoucher> = {}): DraftVoucher => ({
  voucherDate: '2026-12-10',
  documentKind: 'FACTURA',
  documentRef: ' A-100 ',
  issuerName: '  ',
  issuerNit: ' 1234567-8 ',
  description: ' Papelería ',
  accountId: 'acc',
  branchId: 'br',
  costCenterId: null,
  businessLineId: '',
  projectId: null,
  amount: 12_550,
  ...over
});

describe('the vouchers list (UC-PAY-049)', () => {
  it('reads the URL and leaves out what is malformed', () => {
    expect(voucherListQuery({}, 50)).toEqual({ sort: '-voucherDate', page: 1, size: 50 });
    expect(voucherListQuery({ estado: 'ABIERTO,REPUESTO,NOPE', fondo: FUND, q: ' ref ', orden: 'amount', pagina: '2' }, 20)).toEqual({
      status: ['ABIERTO', 'REPUESTO'],
      fundId: FUND,
      q: 'ref',
      sort: 'amount',
      page: 2,
      size: 20
    });
    expect(voucherListQuery({ fondo: 'not-a-uuid', orden: 'custodian', estado: 'todos' }, 50)).toEqual({
      sort: '-voucherDate',
      page: 1,
      size: 50
    });
  });
});

describe('the voucher form (UC-PAY-065)', () => {
  it('trims the texts and leaves out the empty optional fields', () => {
    expect(voucherBody(FUND, draft())).toEqual({
      fundId: FUND,
      voucherDate: '2026-12-10',
      documentKind: 'FACTURA',
      documentRef: 'A-100',
      issuerNit: '1234567-8',
      description: 'Papelería',
      accountId: 'acc',
      branchId: 'br',
      amount: 12_550
    });
  });

  it('is complete only with a description, a document, an account, a branch and an amount in range', () => {
    expect(voucherComplete(draft())).toBe(true);
    expect(voucherComplete(draft({ description: ' ' }))).toBe(false);
    expect(voucherComplete(draft({ documentRef: '' }))).toBe(false);
    expect(voucherComplete(draft({ accountId: null }))).toBe(false);
    expect(voucherComplete(draft({ branchId: null }))).toBe(false);
    expect(voucherComplete(draft({ amount: 0 }))).toBe(false);
    expect(voucherComplete(draft({ amount: null }))).toBe(false);
  });

  it('offers the discard on an open voucher to who operates the fund', () => {
    expect(voucherActionsOf({ status: 'ABIERTO' }, (c) => c === 'petty_cash.operate').discard).toEqual({ show: true, barred: false });
    expect(voucherActionsOf({ status: 'ABIERTO' }, () => false).discard).toEqual({ show: false });
    expect(voucherActionsOf({ status: 'REPUESTO' }, () => true).discard).toEqual({ show: false });
  });
});

describe('the fund report (UC-PAY-043)', () => {
  const vouchers = [
    { id: 'a', amount: 10_000, voucherDate: '2026-12-01' },
    { id: 'b', amount: 2_500, voucherDate: '2026-12-09' },
    { id: 'c', amount: 700, voucherDate: '2026-12-05' }
  ];

  it('totals the picked vouchers and takes the latest date as the earliest the report may have', () => {
    const picked = new Set(['a', 'c']);
    expect(pickedTotal(vouchers, picked)).toBe(10_700);
    expect(pickedMinDate(vouchers, picked)).toBe('2026-12-05');
    expect(pickedMinDate(vouchers, new Set())).toBeNull();
  });

  it('sends the picked vouchers in the table order', () => {
    expect(fundReportBody(FUND, '2026-12-11', vouchers, new Set(['c', 'a']))).toEqual({
      fundId: FUND,
      reportDate: '2026-12-11',
      voucherIds: ['a', 'c']
    });
  });

  it('says what the box would hold after, negative when it lacks', () => {
    expect(balanceAfter(50_000, 10_700)).toBe(39_300);
    expect(balanceAfter(5_000, 10_700)).toBe(-5_700);
  });
});
