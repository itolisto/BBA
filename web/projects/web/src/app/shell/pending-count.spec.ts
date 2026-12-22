import { totalPending } from './pending-count';

describe('totalPending', () => {
  it("is the API's total: the lines to decide or do, not the warnings (UX-53)", () => {
    expect(totalPending({ total: 7 })).toBe(7);
  });

  it('is 0 for a person with nothing to act on', () => {
    expect(totalPending({ total: 0 })).toBe(0);
  });
});
