import { describe, expect, it } from 'vitest';
import {
  PREPARABLE_KINDS,
  RUN_STATUSES,
  RUN_STATUS_TONE,
  STEP_PERMISSION,
  STEP_STATUS,
  barredFrom,
  hasEntry,
  hasTransfer,
  isDraft,
  isHalf,
  isVoidable,
  paymentSplit,
  periodSuits,
  quantityUnit,
  returnStep,
  sideOf,
  stepsOf
} from './runs-rules';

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

  it('has the flow of T-PRL P1: review, authorization, close and payment, EN_APROBACION gone', () => {
    expect([...RUN_STATUSES]).toEqual(['BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA', 'ANULADA', 'DESCARTADA']);
    expect(STEP_STATUS).toEqual({ review: 'EN_REVISION', approve: 'VALIDADA', close: 'APROBADA', pay: 'CERRADA' });
    expect(STEP_PERMISSION.close).toBe('payroll.close');
  });

  it('opens a tray for each step the permissions allow, in the order of the flow', () => {
    const holds =
      (...codes: string[]) =>
      (code: string) =>
        codes.includes(code);
    expect(stepsOf(holds('payroll.review', 'payroll.close'))).toEqual(['review', 'close']);
    expect(stepsOf(holds('payroll.approve'))).toEqual(['approve']);
    expect(stepsOf(holds('payroll.read'))).toEqual([]);
  });

  it('returns a run with the reviewer from the review and with the approver from the validated state', () => {
    expect(returnStep('EN_REVISION')).toBe('review');
    expect(returnStep('VALIDADA')).toBe('approve');
    expect(['BORRADOR', 'APROBADA', 'CERRADA', 'PAGADA'].map(returnStep)).toEqual([null, null, null, null]);
  });

  it('bars a person from the steps their own part in the run forbids (a hint: the API decides)', () => {
    const run = { preparedBy: 'p', reviewedBy: 'r', approvedBy: 'a', closedBy: 'c' };
    expect(barredFrom('review', run, 'p')).toBe(true);
    expect(barredFrom('review', run, 'r')).toBe(false);
    expect(barredFrom('approve', run, 'r')).toBe(true);
    expect(barredFrom('approve', run, 'c')).toBe(false);
    expect(barredFrom('close', run, 'a')).toBe(true);
    expect(barredFrom('close', run, 'r')).toBe(false);
    expect(['p', 'r', 'a', 'c'].map((who) => barredFrom('pay', run, who))).toEqual([true, true, true, true]);
    expect(barredFrom('pay', run, 't')).toBe(false);
    expect(barredFrom('pay', run, null)).toBe(false);
  });

  it('voids an approved or closed run, and has the entry only from its close', () => {
    expect(RUN_STATUSES.filter(isVoidable)).toEqual(['APROBADA', 'CERRADA']);
    expect(RUN_STATUSES.filter(hasEntry)).toEqual(['CERRADA', 'PAGADA']);
  });

  it('splits a run between one transfer and the cheques, leaving out a net of 0', () => {
    const employees = [
      { paymentMethod: 'TRANSFERENCIA', net: 400_000 },
      { paymentMethod: 'TRANSFERENCIA', net: 0 },
      { paymentMethod: 'TRANSFERENCIA', net: 250_000 },
      { paymentMethod: 'CHEQUE', net: 300_000 }
    ];
    expect(paymentSplit(employees)).toEqual({ transfer: 2, cheques: 1, transferTotal: 650_000, chequeTotal: 300_000 });
    expect(hasTransfer(employees)).toBe(true);
    expect(hasTransfer([{ paymentMethod: 'CHEQUE', net: 300_000 }])).toBe(false);
  });
});
