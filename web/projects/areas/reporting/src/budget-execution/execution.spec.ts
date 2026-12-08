import { judgementOf, rowKey } from './execution';

describe('judgementOf', () => {
  it('says the judgement in words and a tone, and nothing when the figure is not judged', () => {
    expect(judgementOf(true)).toEqual({ tone: 'success', key: 'reporting.budgetExecution.favourable' });
    expect(judgementOf(false)).toEqual({ tone: 'danger', key: 'reporting.budgetExecution.unfavourable' });
    expect(judgementOf(null)).toBeNull();
    expect(judgementOf(undefined)).toBeNull();
  });
});

describe('rowKey', () => {
  it('keys an account row by section and account, and "Sin presupuesto" by its section', () => {
    expect(rowKey('NET_SALES', { id: 'a' })).toBe('NET_SALES:a');
    expect(rowKey('NET_SALES', null)).toBe('NET_SALES:unbudgeted');
    expect(rowKey('COST_OF_SALES', null)).not.toBe(rowKey('NET_SALES', null));
  });
});
