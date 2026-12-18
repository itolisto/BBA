import { describe, expect, it } from 'vitest';
import type { AvailabilityItem } from '@bba/api';
import { baseOf, cellParam, draftLineParam, hintOf, periodOf, revisedLineHint, shownState, yearAsked } from './budget-hint-rules';

const ID = '0193a5c2-8a00-7b10-9c01-0000000000a1';
const OTHER = '0193a5c2-8a00-7b10-9c01-0000000000d1';

const item = (extra: Partial<AvailabilityItem>): AvailabilityItem => ({
  accountBudgeted: true,
  cell: { accountId: ID },
  available: 450_000,
  state: 'DISPONIBLE',
  ...extra
});

describe('budget hint rules', () => {
  it('reads the month of an ISO date and nothing else', () => {
    expect(periodOf('2026-12-14')).toEqual({ year: 2026, month: 12 });
    expect(periodOf('2026-13-01')).toBeNull();
    expect(periodOf('14/12/2026')).toBeNull();
  });

  it('asks only for the years the read accepts (the current one -3 to +5)', () => {
    expect(yearAsked(2023, '2026-12-14')).toBe(true);
    expect(yearAsked(2022, '2026-12-14')).toBe(false);
    expect(yearAsked(2031, '2026-12-14')).toBe(true);
    expect(yearAsked(2032, '2026-12-14')).toBe(false);
  });

  it('names a draft line only once it has its product or account', () => {
    expect(draftLineParam({ amount: 1, draft: { kind: 'GASTO', id: ID } })).toBe(`GASTO:${ID}`);
    expect(draftLineParam({ amount: 1, draft: { kind: 'GASTO', id: null } })).toBeNull();
    expect(draftLineParam({ amount: 1, draft: { kind: 'IMPORTACION', id: ID } })).toBeNull();
    expect(draftLineParam({ amount: 1, draft: { kind: 'GASTO', id: 'x' } })).toBeNull();
    expect(draftLineParam({ amount: 1, cell: { accountId: ID } })).toBeNull();
  });

  it('writes the cell parameter with empty parts for what is not assigned or asked', () => {
    expect(cellParam({ accountId: ID }, null)).toBe(`${ID}:::`);
    expect(cellParam({ accountId: ID, costCenterId: OTHER, businessLineId: null }, 600_000)).toBe(`${ID}:${OTHER}::600000`);
    expect(cellParam({ accountId: ID }, -5)).toBe(`${ID}:::`);
    expect(cellParam({ accountId: ID }, 3_000_000_000_001)).toBe(`${ID}:::`);
  });

  it('shows a hint only for a budgeted debit-side cell', () => {
    expect(hintOf(item({}))).toEqual({ available: 450_000, availableAfter: null, state: 'DISPONIBLE', stateAfter: null, warning: null });
    expect(hintOf(item({ accountBudgeted: false }))).toBeNull();
    expect(hintOf(item({ state: null }))).toBeNull();
    expect(hintOf(item({ available: null }))).toBeNull();
  });

  it('carries the warning and the state after the line', () => {
    const hint = hintOf(item({ availableAfter: -150_000, stateAfter: 'SOBREGIRADO', warning: 'OVERDRAWN' }))!;
    expect(hint.warning).toBe('OVERDRAWN');
    expect(shownState(hint)).toBe('SOBREGIRADO');
  });

  it('takes the IVA out of an amount only when the document gives credit', () => {
    expect(baseOf(11_200, true, 1200)).toBe(10_000);
    expect(baseOf(11_200, false, 1200)).toBe(11_200);
    expect(baseOf(11_200, true, null)).toBe(11_200);
  });

  it('asks the whole revised base on a line that rises, and nothing on one that does not (UC-REP-040 A6)', () => {
    const cell = { accountId: 'a', costCenterId: null, businessLineId: null };
    expect(revisedLineHint(150_000, 224_000, cell, 1200)).toEqual({ amount: 200_000, cell });
    expect(revisedLineHint(150_000, 150_000, cell, 1200)).toEqual({ amount: null });
    expect(revisedLineHint(150_000, 100_000, cell, 1200)).toEqual({ amount: null });
    expect(revisedLineHint(150_000, null, cell, 1200)).toEqual({ amount: null });
  });
});
