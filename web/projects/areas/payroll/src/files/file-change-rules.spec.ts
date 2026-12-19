import { describe, expect, it } from 'vitest';
import { changedFields, fromText, isMaskedNumber, SCOPE_FIELDS, supportRequired } from './file-change-rules';

describe('the scopes of a file change (UC-PRL-112)', () => {
  it('holds every field of the table once', () => {
    const names = Object.values(SCOPE_FIELDS).flatMap((fields) => fields.map((field) => field.name));
    expect(new Set(names).size).toBe(names.length);
    expect(names).toHaveLength(10 + 2 + 6 + 10 + 4);
  });

  it('reads the entered text as the API takes it', () => {
    const [flag, digits, weekday] = [
      { name: 'a', kind: 'flag' },
      { name: 'b', kind: 'digits' },
      { name: 'c', kind: 'weekday' }
    ] as const;
    expect(fromText(flag, 'true')).toBe(true);
    expect(fromText(flag, 'false')).toBe(false);
    expect(fromText(digits, '1234 567-8')).toBe('12345678');
    expect(fromText(weekday, '3')).toBe(3);
    expect(fromText(weekday, '')).toBeNull();
  });
});

describe('the fields a request changes', () => {
  const current = { phone: '5555-0001', address: null, overtimeAllowed: false, bankAccountNumber: '****1234', bankName: 'Banco Demo' };

  it('drops the fields that stay as they are and keeps the value seen as before', () => {
    const changed = changedFields('IDENTIDAD', current, { phone: '5555-0002', address: '', birthDate: '' });
    expect(changed).toEqual({ before: { phone: '5555-0001' }, after: { phone: '5555-0002' } });
  });

  it('compares a flag and clears a field with the empty string', () => {
    expect(changedFields('CONTRATO', current, { overtimeAllowed: 'true' }).after).toEqual({ overtimeAllowed: true });
    expect(changedFields('IDENTIDAD', current, { phone: '' }).after).toEqual({ phone: null });
  });

  it('sends the account number in force as seen, masked, only when a new one is typed (TC-PRL-112-11)', () => {
    expect(changedFields('PAGO', current, { bankName: 'Banco Demo', bankAccountNumber: '' })).toEqual({ before: {}, after: {} });
    expect(changedFields('PAGO', current, { bankName: 'Banco Demo', bankAccountNumber: '000987654321' })).toEqual({
      before: { bankAccountNumber: '****1234' },
      after: { bankAccountNumber: '000987654321' }
    });
  });

  it('leaves out the fields the reader could not see', () => {
    expect(changedFields('PAGO', current, { bankName: 'Otro' }, new Set(['bankName'])).after).toEqual({});
  });

  it('recognises the masked number', () => {
    expect(isMaskedNumber('****1234')).toBe(true);
    expect(isMaskedNumber('0001234')).toBe(false);
    expect(isMaskedNumber(null)).toBe(false);
  });

  it('asks the support in every scope but the book, and never for a draft', () => {
    expect(supportRequired('PAGO', false)).toBe(true);
    expect(supportRequired('LIBRO', false)).toBe(false);
    expect(supportRequired('PAGO', true)).toBe(false);
  });
});
