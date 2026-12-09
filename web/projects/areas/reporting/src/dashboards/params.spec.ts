import { boardYears, dayBefore } from './params';

describe('boardYears (BR-REP-024)', () => {
  it('offers the current year down to 2026', () => {
    expect(boardYears(2026)).toEqual([2026]);
    expect(boardYears(2028)).toEqual([2028, 2027, 2026]);
  });
});

describe('dayBefore', () => {
  it('steps back across months and years', () => {
    expect(dayBefore('2026-09-01')).toBe('2026-08-31');
    expect(dayBefore('2026-03-01')).toBe('2026-02-28');
    expect(dayBefore('2027-01-01')).toBe('2026-12-31');
    expect(dayBefore('2026-11-30')).toBe('2026-11-29');
  });
});
