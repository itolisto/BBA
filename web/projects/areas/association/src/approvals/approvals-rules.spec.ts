import { APPROVAL_KINDS, DECIDING_CODES, defaultSeat, kindOf, whyNot } from './approvals-rules';

describe('whyNot (UC-ASO-055 A1..A4)', () => {
  it('has no reason when the caller may decide', () => {
    expect(whyNot({ kind: 'CREDIT', mayDecide: true, barredAs: null })).toBeNull();
    expect(whyNot({ kind: 'RELEASE', mayDecide: true, barredAs: null })).toBeNull();
  });

  it("gives the engine's bar first, whatever the kind", () => {
    expect(whyNot({ kind: 'CREDIT', mayDecide: false, barredAs: 'SUBMITTER' })).toBe('SUBMITTER');
    expect(whyNot({ kind: 'CREDIT', mayDecide: false, barredAs: 'EDITOR' })).toBe('EDITOR');
    expect(whyNot({ kind: 'RELEASE', mayDecide: false, barredAs: 'VALIDATOR' })).toBe('VALIDATOR');
  });

  it('explains a credit above the caller authority and a release with no seat to sign as', () => {
    expect(whyNot({ kind: 'CREDIT', mayDecide: false, barredAs: null })).toBe('AUTHORITY');
    expect(whyNot({ kind: 'RELEASE', mayDecide: false, barredAs: null })).toBe('SEAT');
  });
});

describe('the list helpers', () => {
  it('chooses the seat only when there is no choice to make', () => {
    expect(defaultSeat(['TESORERIA'])).toBe('TESORERIA');
    expect(defaultSeat(['PRESIDENCIA', 'TESORERIA'])).toBeNull();
    expect(defaultSeat([])).toBeNull();
  });

  it('reads a kind from the query and ignores an unknown one', () => {
    expect(kindOf('RELEASE')).toBe('RELEASE');
    expect(kindOf('EXCEPTION')).toBeNull();
    expect(kindOf(undefined)).toBeNull();
    expect(APPROVAL_KINDS).toEqual(['CREDIT', 'RELEASE']);
  });

  it('opens the page to the two credit codes and the three seat codes', () => {
    expect(DECIDING_CODES).toHaveLength(5);
    expect(new Set(DECIDING_CODES).size).toBe(5);
  });
});
