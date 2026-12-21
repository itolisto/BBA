import { describe, expect, it } from 'vitest';
import type { DimensionOptions } from '@bba/widgets';
import { TUPLE_TONE, dimensionName, readoutMark, tupleMark, unbalancedCount } from './dimension-rules';

const row = (balanced: boolean) => ({ balanced });

describe('dimension-rules', () => {
  it('a tuple nets or does not, and the readout is balanced only when every tuple is', () => {
    expect(tupleMark(row(true))).toBe('BALANCED');
    expect(tupleMark(row(false))).toBe('UNBALANCED');
    expect(unbalancedCount([row(true), row(false), row(false)])).toBe(2);
    expect(readoutMark([])).toBe('BALANCED');
    expect(readoutMark([row(true), row(true)])).toBe('BALANCED');
    expect(readoutMark([row(true), row(false)])).toBe('UNBALANCED');
  });

  it('an unbalanced tuple is a warning, never a refusal colour', () => {
    expect(TUPLE_TONE).toEqual({ BALANCED: 'success', UNBALANCED: 'warning' });
  });

  it('names a value by its code, or says nothing for none and for one that is not active', () => {
    const options = {
      branches: [{ value: 'b1', code: '01', label: 'Central' }],
      'cost-centers': [],
      'business-lines': [],
      projects: []
    } as unknown as DimensionOptions;
    expect(dimensionName(options, 'branches', 'b1')).toBe('01 Central');
    expect(dimensionName(options, 'branches', 'other')).toBeNull();
    expect(dimensionName(options, 'projects', null)).toBeNull();
    expect(dimensionName(options, 'projects', undefined)).toBeNull();
  });
});
