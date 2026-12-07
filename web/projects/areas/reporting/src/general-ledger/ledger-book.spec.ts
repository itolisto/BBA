import type { LedgerBlock } from '@bba/api';
import { bookRows, codesProblem } from './ledger-book';

describe('the range of codes (UC-FIN-010 E1)', () => {
  it('takes digits only, 1 to 9 of them, either end optional', () => {
    expect(codesProblem('', '')).toBeNull();
    expect(codesProblem('111', '')).toBeNull();
    expect(codesProblem('', '112')).toBeNull();
    expect(codesProblem('abc', '')).toBe('invalid');
    expect(codesProblem('', '1234567890')).toBe('invalid');
  });

  it('refuses a start above the end unless it lies under it', () => {
    expect(codesProblem('111', '112')).toBeNull();
    expect(codesProblem('111020101', '111')).toBeNull();
    expect(codesProblem('112', '111')).toBe('order');
  });
});

describe('bookRows', () => {
  const block = (lines: number): LedgerBlock =>
    ({ lines: Array.from({ length: lines }, () => ({})), opening: 0, continued: false }) as unknown as LedgerBlock;

  it('counts the lines, and a block with only its opening as one', () => {
    expect(bookRows([block(3), block(0), block(2)])).toBe(6);
    expect(bookRows([])).toBe(0);
  });
});
