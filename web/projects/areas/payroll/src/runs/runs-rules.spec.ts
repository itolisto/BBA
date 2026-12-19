import { describe, expect, it } from 'vitest';
import {
  PREPARABLE_KINDS,
  RUN_STATUSES,
  RUN_STATUS_TONE,
  STEP_PERMISSION,
  STEP_STATUS,
  STEP_STATUSES,
  canHold,
  isPaidLot,
  isPayableLot,
  barredFrom,
  hasEntry,
  groupByPair,
  hasTransfer,
  isAdvance,
  isPayable,
  payMethods,
  periodTakes,
  runFrequency,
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
    expect(['SALARIO', 'AUSENCIA', 'AJUSTE', 'BONIFICACION', 'APLICACION_NETEADA'].map(sideOf)).toEqual([
      'earning',
      'earning',
      'earning',
      'earning',
      'earning'
    ]);
    expect(['IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO'].map(sideOf)).toEqual(['deduction', 'deduction', 'deduction']);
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
    expect([...PREPARABLE_KINDS]).toEqual(['ORDINARIA', 'COMPLEMENTARIA', 'AGUINALDO', 'BONO14', 'ANTICIPO']);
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

  it('has the flow of RUN-1: review, authorization and payment by lots, the close gone', () => {
    expect([...RUN_STATUSES]).toEqual(['BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA', 'ANULADA', 'DESCARTADA']);
    expect(STEP_STATUS).toEqual({ review: 'EN_REVISION', approve: 'VALIDADA', pay: 'APROBADA' });
    expect(STEP_STATUSES.pay).toEqual(['APROBADA', 'CERRADA']);
    expect(STEP_PERMISSION.pay).toBe('payroll.pay');
    expect(Object.keys(STEP_PERMISSION)).not.toContain('close');
  });

  it('opens a tray for each step the permissions allow, in the order of the flow', () => {
    const holds =
      (...codes: string[]) =>
      (code: string) =>
        codes.includes(code);
    expect(stepsOf(holds('payroll.review', 'payroll.pay'))).toEqual(['review', 'pay']);
    expect(stepsOf(holds('payroll.approve'))).toEqual(['approve']);
    expect(stepsOf(holds('payroll.read'))).toEqual([]);
  });

  it('returns a run with the reviewer from the review and with the approver from the validated state', () => {
    expect(returnStep('EN_REVISION')).toBe('review');
    expect(returnStep('VALIDADA')).toBe('approve');
    expect(returnStep('APROBADA')).toBe('approve');
    expect(['BORRADOR', 'CERRADA', 'PAGADA'].map(returnStep)).toEqual([null, null, null]);
  });

  it('bars a person from the steps their own part in the run forbids (a hint: the API decides)', () => {
    const run = { preparedBy: 'p', reviewedBy: 'r', approvedBy: 'a', closedBy: 'c' };
    expect(barredFrom('review', run, 'p')).toBe(true);
    expect(barredFrom('review', run, 'r')).toBe(false);
    expect(barredFrom('approve', run, 'r')).toBe(true);
    expect(barredFrom('approve', run, 'c')).toBe(false);
    expect(['p', 'r', 'a', 'c'].map((who) => barredFrom('pay', run, who))).toEqual([true, true, true, true]);
    expect(barredFrom('pay', run, 't')).toBe(false);
    expect(barredFrom('pay', run, null)).toBe(false);
  });

  it('voids an approved run or one closed before the lots, which alone hold their own entry', () => {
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

  it('treats the fortnight advance as a run that is paid, never closed (T-PRL P2, BR-PRL-021)', () => {
    expect(isAdvance('ANTICIPO')).toBe(true);
    expect(isAdvance('ORDINARIA')).toBe(false);
    expect(isPayable({ status: 'APROBADA', kind: 'ANTICIPO' })).toBe(true);
    expect(isPayable({ status: 'APROBADA', kind: 'ORDINARIA' })).toBe(false);
    expect(isPayable({ status: 'CERRADA', kind: 'ORDINARIA' })).toBe(true);
    // A run with lots is paid lot by lot, never as a whole.
    expect(isPayable({ status: 'APROBADA', kind: 'ANTICIPO', lots: [{}] })).toBe(false);
  });

  it('pays a lot that is unpaid with an amount, and offers files and voids for the paid one (RUN-1)', () => {
    expect([isPayableLot({ status: 'POR_PAGAR', amount: 100 }), isPayableLot({ status: 'POR_PAGAR', amount: 0 })]).toEqual([true, false]);
    expect([
      isPaidLot({ status: 'PAGADO', amount: 100 }),
      isPaidLot({ status: 'PAGADO', amount: 0 }),
      isPaidLot({ status: 'ANULADO', amount: 5 })
    ]).toEqual([true, false, false]);
  });

  it('lets Gerencia hold an employee only while the run is reviewed (UC-PRL-075)', () => {
    const can = (code: string) => code === 'payroll.approve';
    expect([canHold({ status: 'VALIDADA' }, can), canHold({ status: 'EN_REVISION' }, can), canHold({ status: 'APROBADA' }, can)]).toEqual([
      true,
      false,
      false
    ]);
    expect(canHold({ status: 'VALIDADA' }, () => false)).toBe(false);
  });

  it('sorts the advance and its deduction on their sides of the pay slip', () => {
    expect(sideOf('ANTICIPO')).toBe('earning');
    expect(sideOf('ANTICIPO_APLICADO')).toBe('deduction');
  });

  it('sorts the standing concepts, the loan and the fee on their sides of the pay slip (T-PRL P3)', () => {
    for (const concept of ['COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD']) expect(sideOf(concept)).toBe('earning');
    for (const concept of ['PRESTAMO_ABONO', 'CUOTA_ASOCIACION']) expect(sideOf(concept)).toBe('deduction');
  });

  it("pays an advance whole by transfer, whatever the file's method", () => {
    const employees = [
      { paymentMethod: 'CHEQUE', net: 200_000 },
      { paymentMethod: 'TRANSFERENCIA', net: 250_000 }
    ];
    expect(paymentSplit(payMethods({ kind: 'ANTICIPO', employees }))).toEqual({
      transfer: 2,
      cheques: 0,
      transferTotal: 450_000,
      chequeTotal: 0
    });
    expect(paymentSplit(payMethods({ kind: 'ORDINARIA', employees })).cheques).toBe(1);
  });

  it('picks the frequency and the periods of each kind (UC-PRL-017)', () => {
    expect(runFrequency('ANTICIPO', 'Q1', null)).toBe('MENSUAL_ANTICIPO');
    expect(runFrequency('ORDINARIA', 'Q2', 'MENSUAL_ANTICIPO')).toBe('QUINCENAL');
    expect(runFrequency('ORDINARIA', 'MES', null)).toBe('MENSUAL');
    expect(runFrequency('ORDINARIA', 'MES', 'MENSUAL_ANTICIPO')).toBe('MENSUAL_ANTICIPO');
    expect(periodTakes('ANTICIPO', { kind: 'Q1', noveltyStatus: 'ABIERTO' })).toBe(true);
    expect(periodTakes('ANTICIPO', { kind: 'MES', noveltyStatus: 'VALIDADO' })).toBe(false);
    expect(periodTakes('ORDINARIA', { kind: 'MES', noveltyStatus: 'ABIERTO' })).toBe(false);
    expect(periodTakes('ORDINARIA', { kind: 'MES', noveltyStatus: 'VALIDADO' })).toBe(true);
  });

  it('groups the entry preview by business line and cost centre, each pair netting to 0 (BR-PRL-041)', () => {
    const lines = [
      { role: 'PAYROLL_SALARIES', costCenterId: 'c1', businessLineId: 'b1', debit: 1000, credit: 0 },
      { role: 'SALARIES_PAYABLE', costCenterId: 'c1', businessLineId: 'b1', debit: 0, credit: 1000 },
      { role: 'PAYROLL_SALARIES', costCenterId: 'c2', businessLineId: 'b1', debit: 500, credit: 0 },
      { role: 'SALARIES_PAYABLE', costCenterId: 'c2', businessLineId: 'b1', debit: 0, credit: 500 }
    ];
    const groups = groupByPair(lines);
    expect(groups.map((group) => [group.costCenterId, group.businessLineId, group.debit, group.credit])).toEqual([
      ['c1', 'b1', 1000, 1000],
      ['c2', 'b1', 500, 500]
    ]);
    expect(groups[0].lines).toHaveLength(2);
    expect(groupByPair([])).toEqual([]);
  });
});
