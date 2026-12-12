import { describe, expect, it } from 'vitest';
import { PREPARABLE_KINDS, RUN_STATUSES, RUN_STATUS_TONE, isDraft, isHalf, periodSuits, quantityUnit, sideOf } from './runs-rules';

describe('the payroll run on screen (UC-PRL-017..025)', () => {
  it('gives every status a tone and only a draft is changed by its preparer', () => {
    for (const status of RUN_STATUSES) expect(RUN_STATUS_TONE[status]).toBeTruthy();
    expect(RUN_STATUSES.filter(isDraft)).toEqual(['BORRADOR']);
  });

  it('puts each concept on its side of the pay slip (BR-PRL-026)', () => {
    expect(['SALARIO', 'AUSENCIA', 'AJUSTE', 'BONIFICACION'].map(sideOf)).toEqual(['earning', 'earning', 'earning', 'earning']);
    expect(['IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA'].map(sideOf)).toEqual(['deduction', 'deduction', 'deduction']);
    expect(['IGSS_PATRONAL', 'INTECAP', 'IRTRA'].map(sideOf)).toEqual(['employer', 'employer', 'employer']);
    expect(['PROVISION_AGUINALDO', 'PROVISION_VACATION'].map(sideOf)).toEqual(['provision', 'provision']);
  });

  it('counts the absence and the vacation in days and the rest in hours', () => {
    expect(['AUSENCIA', 'VACACION', 'HORAS_EXTRA', 'HORAS_DOBLES', 'RELEVO_ORDINARIO'].map(quantityUnit)).toEqual([
      'days',
      'days',
      'hours',
      'hours',
      'hours'
    ]);
  });

  it('offers the four kinds, and a benefit run only the period that closes its year (BR-PRL-036)', () => {
    expect([...PREPARABLE_KINDS]).toEqual(['ORDINARIA', 'COMPLEMENTARIA', 'AGUINALDO', 'BONO14']);
    expect(periodSuits('AGUINALDO', 'MES', '2026-11')).toBe(true);
    expect(periodSuits('AGUINALDO', 'Q2', '2026-11')).toBe(true);
    expect(periodSuits('AGUINALDO', 'Q1', '2026-11')).toBe(false);
    expect(periodSuits('AGUINALDO', 'MES', '2026-12')).toBe(false);
    expect(periodSuits('BONO14', 'MES', '2026-06')).toBe(true);
    expect(periodSuits('BONO14', 'MES', '2026-11')).toBe(false);
    expect(periodSuits('ORDINARIA', 'Q1', '2026-03')).toBe(true);
  });

  it('pays a half to the employees chosen and the whole to everyone not yet paid', () => {
    expect(['FIRST_HALF', 'SECOND_HALF'].map(isHalf)).toEqual([true, true]);
    expect([isHalf('FULL'), isHalf(null), isHalf(undefined)]).toEqual([false, false, false]);
  });
});
