import { totalPending } from './pending-count';

const line = (count: number, kind: 'SALE_FEL_PENDING' | 'DTE_ALERTS' | 'LOW_STOCK' = 'SALE_FEL_PENDING') => ({
  kind,
  count,
  waiting: null,
  since: null,
  batches: null
});

describe('totalPending', () => {
  it('adds the lines that have something to do', () => {
    expect(totalPending({ lines: [line(2), line(0), line(5)] })).toBe(7);
  });

  it('leaves out the informational lines: DTE alerts and low stock', () => {
    expect(totalPending({ lines: [line(2), line(9, 'DTE_ALERTS'), line(30, 'LOW_STOCK')] })).toBe(2);
  });

  it('is 0 for a person with nothing to act on', () => {
    expect(totalPending({ lines: [] })).toBe(0);
    expect(totalPending({ lines: [line(0)] })).toBe(0);
  });
});
