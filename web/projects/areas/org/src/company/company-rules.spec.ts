import { describe, expect, it } from 'vitest';
import { establishmentCodeIsValid, nextEstablishmentCode } from './company-rules';

describe('establishmentCodeIsValid', () => {
  it('takes a whole number from 1 to 999 (BR-ORG-003)', () => {
    expect(establishmentCodeIsValid('1')).toBe(true);
    expect(establishmentCodeIsValid('42')).toBe(true);
    expect(establishmentCodeIsValid('999')).toBe(true);
  });

  it('refuses zero, a leading zero, signs, decimals and more than three digits', () => {
    for (const text of ['0', '01', '-1', '+1', '1.5', '1000', '', 'a1']) expect(establishmentCodeIsValid(text)).toBe(false);
  });
});

describe('nextEstablishmentCode', () => {
  it('proposes the lowest free code', () => {
    expect(nextEstablishmentCode([])).toBe(1);
    expect(nextEstablishmentCode([{ code: 1 }, { code: 2 }, { code: 4 }])).toBe(3);
  });

  it('answers null when all 999 are taken', () => {
    expect(nextEstablishmentCode(Array.from({ length: 999 }, (_, i) => ({ code: i + 1 })))).toBeNull();
  });
});
