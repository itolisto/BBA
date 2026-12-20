import type { SettlementDraftResponse } from '@bba/api';
import {
  DAY_FIELDS,
  MONEY_FIELDS,
  type SettlementValues,
  computationErrorText,
  daysToThousandths,
  daysValid,
  emptyValues,
  settlementBody,
  totalLabelKey,
  valuesOf
} from './settlements-rules';

function filled(): SettlementValues {
  const base = emptyValues();
  return {
    ...base,
    lastDay: '2026-12-15',
    cause: 'RENUNCIA',
    severanceDecision: 'NO',
    basis: '  Expediente de prueba  ',
    money: {
      aguinaldoBase: 1_200_000,
      aguinaldoPaid: 0,
      bono14Base: 1_200_000,
      bono14Paid: 29,
      vacationBase: 360_000,
      severanceBase: 300_000,
      aguinaldoInAverage: 150_000,
      bono14InAverage: 150_000,
      severancePaidOutside: 50_000
    },
    days: { vacationCarryDays: '2.5', vacationAnnualDays: '15', vacationUsedDays: '0.001' }
  };
}

describe('the finiquito form and its body (UC-PRL-036)', () => {
  it('sends money as the cents typed and days as thousandths, with no float step', () => {
    const body = settlementBody(filled());
    expect(body).toEqual({
      lastDay: '2026-12-15',
      cause: 'RENUNCIA',
      severanceDecision: 'NO',
      basis: 'Expediente de prueba',
      averageMonths: 6,
      aguinaldoBase: 1_200_000,
      aguinaldoPaid: 0,
      bono14Base: 1_200_000,
      bono14Paid: 29,
      vacationBase: 360_000,
      severanceBase: 300_000,
      aguinaldoInAverage: 150_000,
      bono14InAverage: 150_000,
      severancePaidOutside: 50_000,
      vacationCarryDays: 2500,
      vacationAnnualDays: 15_000,
      vacationUsedDays: 1
    });
  });

  it('has exactly the 17 fields of the API and none of the three pending-pay ones', () => {
    const keys = Object.keys(settlementBody(filled()) ?? {});
    expect(keys).toHaveLength(8 + MONEY_FIELDS.length + DAY_FIELDS.length - 3);
    expect(keys).not.toContain('wages');
    expect(keys).not.toContain('incentive');
    expect(keys).not.toContain('productivity');
  });

  it('reads days with up to three decimals and nothing else', () => {
    expect(daysToThousandths('12')).toBe(12_000);
    expect(daysToThousandths('0.25')).toBe(250);
    expect(daysToThousandths('1.2345')).toBeNull();
    expect(daysToThousandths('-1')).toBeNull();
    expect(daysToThousandths('')).toBeNull();
    expect(daysToThousandths('1e3')).toBeNull();
  });

  it('keeps the annual days between 15 and 365 and the others below 1 000', () => {
    expect(daysValid('vacationAnnualDays', '14.999')).toBe(false);
    expect(daysValid('vacationAnnualDays', '15')).toBe(true);
    expect(daysValid('vacationAnnualDays', '365')).toBe(true);
    expect(daysValid('vacationAnnualDays', '365.001')).toBe(false);
    expect(daysValid('vacationUsedDays', '0')).toBe(true);
    expect(daysValid('vacationUsedDays', '1000')).toBe(true);
    expect(daysValid('vacationUsedDays', '1000.001')).toBe(false);
  });

  it('answers null for anything missing or out of range', () => {
    expect(settlementBody(emptyValues())).toBeNull();
    expect(settlementBody({ ...filled(), basis: 'ab' })).toBeNull();
    expect(settlementBody({ ...filled(), cause: 'OTRO' })).toBeNull();
    expect(settlementBody({ ...filled(), averageMonths: '7' })).toBeNull();
    expect(settlementBody({ ...filled(), money: { ...filled().money, aguinaldoBase: null } })).toBeNull();
    expect(settlementBody({ ...filled(), money: { ...filled().money, aguinaldoBase: 100_000_001 } })).toBeNull();
    expect(settlementBody({ ...filled(), money: { ...filled().money, severancePaidOutside: 1_000_000_000 } })).not.toBeNull();
    expect(settlementBody({ ...filled(), money: { ...filled().money, severancePaidOutside: 1_000_000_001 } })).toBeNull();
    expect(settlementBody({ ...filled(), days: { ...filled().days, vacationAnnualDays: '14' } })).toBeNull();
  });

  it('starts a file with no draft on 15 days a year and a six-month average', () => {
    const values = emptyValues();
    expect(values.days.vacationAnnualDays).toBe('15');
    expect(values.averageMonths).toBe('6');
  });

  it('shows a saved draft as the text a person edits, and sends it back unchanged', () => {
    const body = settlementBody(filled())!;
    const draft = {
      ...body,
      id: 'd',
      employeeId: 'e',
      employeeCode: 'EM-D01',
      fileStatus: 'ACTIVO',
      version: 1
    } as unknown as SettlementDraftResponse;
    const values = valuesOf(draft);
    expect(values.days).toEqual({ vacationCarryDays: '2.5', vacationAnnualDays: '15', vacationUsedDays: '0.001' });
    expect(values.averageMonths).toBe('6');
    expect(settlementBody(values)).toEqual(body);
  });

  it('names the reason a draft does not compute, with its concept', () => {
    expect(computationErrorText({ reason: 'APPLIED_EXCEEDS_EARNED', concept: 'BONO14' })).toEqual({
      key: 'payroll.settlements.reasons.APPLIED_EXCEEDS_EARNED',
      params: { concept: 'BONO14' }
    });
    expect(computationErrorText({ reason: 'LAST_DAY_BEFORE_HIRE' }).params).toEqual({});
  });

  it('labels the total a subtotal while the severance is pending', () => {
    expect(totalLabelKey(true)).toBe('payroll.settlements.paper.subtotal');
    expect(totalLabelKey(false)).toBe('payroll.settlements.paper.total');
  });
});
