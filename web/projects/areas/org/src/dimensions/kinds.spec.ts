import { describe, expect, it } from 'vitest';
import { codeIsValid, nextCode } from './kinds';

describe('nextCode', () => {
  it('proposes the next code after the largest', () => {
    expect(nextCode([{ code: '01' }, { code: '06' }], 2)).toBe('07');
    expect(nextCode([], 3)).toBe('001');
  });

  it('proposes a branch inside its region', () => {
    expect(nextCode([{ code: '0401' }, { code: '0404' }, { code: '0201' }], 4, '04')).toBe('0405');
    expect(nextCode([{ code: '0201' }], 4, '03')).toBe('0301');
  });

  it('falls back to the first free code when the largest is the last', () => {
    expect(nextCode([{ code: '99' }, { code: '01' }], 2)).toBe('02');
  });

  it('answers null when every code is taken', () => {
    const all = Array.from({ length: 99 }, (_, n) => ({ code: String(n + 1).padStart(2, '0') }));
    expect(nextCode(all, 2)).toBeNull();
  });
});

describe('codeIsValid', () => {
  it('checks the digits and the region', () => {
    expect(codeIsValid('07', 2)).toBe(true);
    expect(codeIsValid('7', 2)).toBe(false);
    expect(codeIsValid('A7', 2)).toBe(false);
    expect(codeIsValid('0405', 4, '04')).toBe(true);
    expect(codeIsValid('0305', 4, '04')).toBe(false);
  });
});
