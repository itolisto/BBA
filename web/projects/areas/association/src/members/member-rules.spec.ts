import { bankState, bpsToPercent, formatMonth, memberDiff, parsePercent, type MemberValues } from './member-rules';

describe('basis points and percent text', () => {
  it('writes basis points as a percent with two decimals', () => {
    expect(bpsToPercent(1450)).toBe('14.50');
    expect(bpsToPercent(1200)).toBe('12.00');
    expect(bpsToPercent(5)).toBe('0.05');
    expect(bpsToPercent(0)).toBe('0.00');
  });

  it('reads typed percent text without a float step', () => {
    expect(parsePercent('14.50')).toBe(1450);
    expect(parsePercent('14,5')).toBe(1450);
    expect(parsePercent('14')).toBe(1400);
    expect(parsePercent(' 0.29 % ')).toBe(29);
    expect(parsePercent('.5')).toBe(50);
  });

  it('refuses what is not a rate and treats an empty field as nothing typed', () => {
    expect(parsePercent('')).toBeUndefined();
    expect(parsePercent('14.555')).toBeNull();
    expect(parsePercent('-3')).toBeNull();
    expect(parsePercent('abc')).toBeNull();
    expect(parsePercent('.')).toBeNull();
  });
});

describe('months and bank state', () => {
  it('shows a month as MM/YYYY', () => {
    expect(formatMonth('2026-05')).toBe('05/2026');
  });

  it('reads the bank details state', () => {
    expect(bankState(null)).toBe('NONE');
    expect(bankState({ verified: false })).toBe('POR_VERIFICAR');
    expect(bankState({ verified: true })).toBe('VERIFICADA');
  });
});

describe('the member diff', () => {
  const base: MemberValues = {
    name: 'Asociado demo 1',
    employerCode: 'E-1',
    legacyCode: null,
    position: null,
    area: null,
    workEmail: null,
    phone: null,
    address: null,
    hiredOn: null,
    affiliatedOn: '2026-01-01',
    leftOn: null,
    status: 'ACTIVO'
  };

  it('keeps only the changed fields, a cleared one as null', () => {
    expect(memberDiff(base, { ...base, position: 'Analista', affiliatedOn: null })).toEqual({ position: 'Analista', affiliatedOn: null });
    expect(memberDiff(base, base)).toEqual({});
  });
});
