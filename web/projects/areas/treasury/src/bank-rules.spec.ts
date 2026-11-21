import type { AccountResponse, BankAccountResponse } from '@bba/api';
import {
  bankFieldErrorKey,
  changeBody,
  createBody,
  isAccountNumber,
  ledgerOptions,
  listQuery,
  pageOf,
  sameAccountNumber,
  sortOf,
  stateFilterOf
} from './bank-rules';

describe('isAccountNumber', () => {
  it('takes digits with spaces or dashes between them', () => {
    expect(isAccountNumber('000-123456-7')).toBe(true);
    expect(isAccountNumber('9')).toBe(true);
    expect(isAccountNumber('12-ab')).toBe(false);
    expect(isAccountNumber('-12')).toBe(false);
  });
});

describe('sameAccountNumber', () => {
  it('ignores spaces and dashes', () => {
    expect(sameAccountNumber('000-123456-7', '000 123456 7')).toBe(true);
    expect(sameAccountNumber('0001234567', '000-123456-8')).toBe(false);
  });
});

describe('list state in the URL (UC-TRE-001)', () => {
  it('reads the state filter, the sort and the page, falling back to the defaults', () => {
    expect(stateFilterOf('activas')).toBe('activas');
    expect(stateFilterOf('todas')).toBeNull();
    expect(stateFilterOf(undefined)).toBeNull();
    expect(sortOf('-bankName')).toBe('-bankName');
    expect(sortOf('accountNumber')).toBe('name');
    expect(pageOf('3')).toBe(3);
    expect(pageOf('0')).toBe(1);
    expect(pageOf('abc')).toBe(1);
  });

  it('builds the query the API whitelists', () => {
    expect(listQuery({}, 50)).toEqual({ sort: 'name', page: 1, size: 50 });
    expect(listQuery({ q: '  BAC ', estado: 'inactivas', orden: 'bankName', pagina: '2' }, 50)).toEqual({
      q: 'BAC',
      active: false,
      sort: 'bankName',
      page: 2,
      size: 50
    });
    expect(listQuery({ estado: 'activas' }, 50).active).toBe(true);
    expect(listQuery({ q: 'x'.repeat(60) }, 50).q).toHaveLength(50);
  });
});

describe('ledgerOptions (BR-TRE-002)', () => {
  const account = (code: string, role: 'GROUP' | 'POSTING', status: 'ACTIVE' | 'INACTIVE'): AccountResponse =>
    ({ id: code, code, name: `Cuenta ${code}`, role, status }) as AccountResponse;

  it('offers only active posting asset accounts', () => {
    const options = ledgerOptions([
      account('111020101', 'POSTING', 'ACTIVE'),
      account('1110201', 'GROUP', 'ACTIVE'),
      account('111020103', 'POSTING', 'INACTIVE'),
      account('211010101', 'POSTING', 'ACTIVE')
    ]);
    expect(options).toEqual([{ value: '111020101', code: '111020101', label: 'Cuenta 111020101' }]);
  });
});

describe('request bodies (UC-TRE-003, UC-TRE-004)', () => {
  const stored = {
    id: 'b1',
    name: 'BI Monetaria principal',
    bankName: 'Banco Industrial',
    accountType: 'MONETARIA',
    accountNumber: '000-123456-7',
    ledgerAccount: { id: 'a1', code: '111020101', name: 'Banco Industrial', status: 'ACTIVE' },
    currency: 'GTQ',
    active: true,
    version: 1
  } as BankAccountResponse;
  const form = {
    name: 'BI Monetaria principal',
    bankName: 'Banco Industrial',
    accountType: 'MONETARIA' as const,
    accountNumber: '000-123456-7',
    ledgerAccountId: 'a1'
  };

  it('creates with every field trimmed and no currency', () => {
    expect(createBody({ ...form, name: ' Nueva ', accountNumber: ' 12-3 ' })).toEqual({
      name: 'Nueva',
      bankName: 'Banco Industrial',
      accountType: 'MONETARIA',
      accountNumber: '12-3',
      ledgerAccountId: 'a1'
    });
  });

  it('changes only what differs', () => {
    expect(changeBody(stored, form)).toEqual({});
    expect(changeBody(stored, { ...form, name: 'BI operaciones ' })).toEqual({ name: 'BI operaciones' });
    expect(changeBody(stored, { ...form, accountType: 'AHORRO', ledgerAccountId: 'a2' })).toEqual({
      accountType: 'AHORRO',
      ledgerAccountId: 'a2'
    });
  });
});

describe('bankFieldErrorKey', () => {
  it('uses the field own words where they help, the generic text otherwise', () => {
    expect(bankFieldErrorKey('accountNumber', 'NOT_UNIQUE')).toBe('treasury.fieldErrors.accountNumber.NOT_UNIQUE');
    expect(bankFieldErrorKey('ledgerAccountId', 'REFERENCE_INACTIVE')).toBe('treasury.fieldErrors.ledgerAccountId.REFERENCE_INACTIVE');
    expect(bankFieldErrorKey('name', 'TOO_LONG')).toBe('core.fieldErrors.TOO_LONG');
    expect(bankFieldErrorKey('accountNumber', 'REQUIRED')).toBe('core.fieldErrors.REQUIRED');
  });
});
