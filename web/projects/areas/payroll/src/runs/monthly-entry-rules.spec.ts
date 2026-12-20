import { describe, expect, it } from 'vitest';
import { type EntryDraft, canEditEntries, entryBody, entryTone, showsEntries } from './monthly-entry-rules';

const row = { standing: { extraBonus: 15_000, productivity: 0 } };
const draft = (over: Partial<EntryDraft> = {}): EntryDraft => ({
  hours: '',
  bonus: 15_000,
  productivity: 0,
  support: '',
  agreement: '',
  indicator: '',
  ...over
});

describe('showsEntries and canEditEntries', () => {
  it('shows only for the ordinary run of a period that closes a month', () => {
    expect(showsEntries({ kind: 'ORDINARIA', periodKind: 'MES' })).toBe(true);
    expect(showsEntries({ kind: 'ORDINARIA', periodKind: 'Q2' })).toBe(true);
    expect(showsEntries({ kind: 'ORDINARIA', periodKind: 'Q1' })).toBe(false);
    expect(showsEntries({ kind: 'ANTICIPO', periodKind: 'MES' })).toBe(false);
  });

  it('is editable on a draft by someone who may prepare', () => {
    const run = { kind: 'ORDINARIA', periodKind: 'MES', status: 'BORRADOR' } as const;
    expect(canEditEntries(run, true)).toBe(true);
    expect(canEditEntries(run, false)).toBe(false);
    expect(canEditEntries({ ...run, status: 'EN_REVISION' }, true)).toBe(false);
  });
});

describe('entryBody', () => {
  it('sends the standing values with no support', () => {
    expect(entryBody(draft(), row)).toEqual({
      body: { overtimeHours: 0, extraBonus: 15_000, productivity: 0, support: null, agreement: null, indicator: null }
    });
  });

  it('turns hours into thousandths and asks for the support', () => {
    expect(entryBody(draft({ hours: '8.5' }), row)).toEqual({ problem: 'supportRequired', field: 'support' });
    const result = entryBody(draft({ hours: '8.5', support: 'Acta 1' }), row);
    expect('body' in result && result.body.overtimeHours).toBe(8_500);
  });

  it('refuses hours with three decimals, past 100 or not numbers', () => {
    expect(entryBody(draft({ hours: '8.505', support: 'Acta 1' }), row)).toEqual({ problem: 'hoursInvalid', field: 'hours' });
    expect(entryBody(draft({ hours: '100.01', support: 'Acta 1' }), row)).toEqual({ problem: 'hoursInvalid', field: 'hours' });
    expect(entryBody(draft({ hours: 'x' }), row)).toEqual({ problem: 'hoursInvalid', field: 'hours' });
  });

  it('asks for the support of a bonus that differs from the standing one', () => {
    expect(entryBody(draft({ bonus: 30_000 }), row)).toEqual({ problem: 'supportRequired', field: 'support' });
  });

  it('keeps the agreement and the indicator together and asks for them with a new productivity', () => {
    expect(entryBody(draft({ productivity: 50_000, support: 'Acta 1' }), row)).toEqual({
      problem: 'productivityPaper',
      field: 'agreement'
    });
    expect(entryBody(draft({ agreement: 'Convenio 7' }), row)).toEqual({ problem: 'pairRequired', field: 'indicator' });
    const result = entryBody(draft({ productivity: 50_000, support: 'Acta 1', agreement: 'Convenio 7', indicator: 'Metas' }), row);
    expect('body' in result && result.body.productivity).toBe(50_000);
  });

  it('refuses texts shorter than 3 or longer than 160 characters and amounts out of range', () => {
    expect(entryBody(draft({ support: 'ab' }), row)).toEqual({ problem: 'textLength', field: 'support' });
    expect(entryBody(draft({ support: 'x'.repeat(161) }), row)).toEqual({ problem: 'textLength', field: 'support' });
    expect(entryBody(draft({ bonus: 100_000_001, support: 'Acta 1' }), row)).toEqual({ problem: 'moneyInvalid', field: 'bonus' });
  });
});

describe('entryTone', () => {
  it('colours the statuses', () => {
    expect(entryTone('INTEGRADA')).toBe('success');
    expect(entryTone('EN_PLANILLA')).toBe('info');
    expect(entryTone('BORRADOR')).toBe('neutral');
  });
});
