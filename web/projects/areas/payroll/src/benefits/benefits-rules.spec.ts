import type { BenefitAccount, BenefitApplication, BenefitOpening } from './benefits-models';
import {
  amountFits,
  applicationActions,
  applicationCycleStart,
  applicationsByUrgency,
  benefitErrorParams,
  availableFor,
  cycleLabel,
  openingActions,
  openingCycleStarts,
  referenceValid,
  yearlyCycleStart
} from './benefits-rules';

const account = (benefit: BenefitAccount['benefit'], cycleStart: string, available: number): BenefitAccount => ({
  benefit,
  cycleStart,
  cycleEnd: null,
  opening: 0,
  accrued: 0,
  paid: 0,
  applied: 0,
  authorised: 0,
  balance: available,
  available,
  days: null
});

const application = (over: Partial<BenefitApplication>): BenefitApplication =>
  ({
    id: 'a',
    benefit: 'AGUINALDO',
    status: 'PENDIENTE',
    proposedBy: 'hr',
    approvedBy: null,
    paidBy: null,
    nettedRunId: null,
    createdAt: '2027-03-01T10:00:00Z',
    ...over
  }) as BenefitApplication;

const can = (...codes: string[]) => ({ can: (code: string) => codes.includes(code) });

describe('benefit cycles', () => {
  it('starts the aguinaldo on the last 1 December and Bono 14 on the last 1 July, on or before the date', () => {
    expect(yearlyCycleStart(12, '2027-03-01')).toBe('2026-12-01');
    expect(yearlyCycleStart(12, '2026-12-01')).toBe('2026-12-01');
    expect(yearlyCycleStart(12, '2026-11-30')).toBe('2025-12-01');
    expect(yearlyCycleStart(7, '2027-03-01')).toBe('2026-07-01');
    expect(yearlyCycleStart(7, '2027-07-01')).toBe('2027-07-01');
  });

  it("starts severance's one cycle on the hire date", () => {
    expect(applicationCycleStart('INDEMNIZACION', '2030-01-01', '2025-02-01')).toBe('2025-02-01');
    expect(applicationCycleStart('AGUINALDO', '2027-03-01', '2025-02-01')).toBe('2026-12-01');
    expect(applicationCycleStart('BONO14', '2027-03-01', '2025-02-01')).toBe('2026-07-01');
  });

  it('lists the cycle starts an opening may name, newest first, none before the hire date or after today', () => {
    expect(openingCycleStarts('AGUINALDO', '2025-06-01', '2027-03-01')).toEqual(['2026-12-01', '2025-12-01']);
    expect(openingCycleStarts('BONO14', '2025-08-15', '2027-03-01')).toEqual(['2026-07-01']);
    expect(openingCycleStarts('INDEMNIZACION', '2025-06-01', '2027-03-01')).toEqual(['2025-06-01']);
    expect(openingCycleStarts('VACACION', '2025-06-01', '2027-03-01')).toEqual(['2026-06-01', '2025-06-01']);
    // A hire on 29 February has its anniversary on the last day of February in a common year.
    expect(openingCycleStarts('VACACION', '2024-02-29', '2026-03-01')).toEqual(['2026-02-28', '2025-02-28', '2024-02-29']);
  });

  it('writes a cycle as a range, or as an open one for severance', () => {
    expect(cycleLabel('2026-12-01', '2027-11-30', 'en adelante')).toBe('01/12/2026 - 30/11/2027');
    expect(cycleLabel('2025-02-01', null, 'en adelante')).toBe('01/02/2025 en adelante');
  });
});

describe('the balance an application may ask for', () => {
  const accounts = [account('AGUINALDO', '2026-12-01', 75001), account('AGUINALDO', '2025-12-01', -500)];

  it('reads the cycle available and never goes below 0', () => {
    expect(availableFor(accounts, 'AGUINALDO', '2026-12-01')).toBe(75001);
    expect(availableFor(accounts, 'AGUINALDO', '2025-12-01')).toBe(0);
    expect(availableFor(accounts, 'BONO14', '2026-07-01')).toBe(0);
  });

  it('caps the amount at the available balance', () => {
    expect(amountFits(75001, 75001)).toBe(true);
    expect(amountFits(75002, 75001)).toBe(false);
    expect(amountFits(0, 75001)).toBe(false);
    expect(amountFits(null, 75001)).toBe(false);
  });
});

describe('the voucher of a payment', () => {
  it('takes 3 to 40 characters for a transfer and 1 to 20 digits for a cheque', () => {
    expect(referenceValid('TRANSFERENCIA', 'TR-0042')).toBe(true);
    expect(referenceValid('TRANSFERENCIA', 'TR')).toBe(false);
    expect(referenceValid('TRANSFERENCIA', 'x'.repeat(41))).toBe(false);
    expect(referenceValid('CHEQUE', '1234')).toBe(true);
    expect(referenceValid('CHEQUE', '12A4')).toBe(false);
    expect(referenceValid('CHEQUE', '1'.repeat(21))).toBe(false);
    expect(referenceValid(null, 'TR-0042')).toBe(false);
  });
});

describe('who may take each step', () => {
  it('shows the recorder of an opening the decisions disabled, and another approver enabled', () => {
    const opening = { status: 'PENDIENTE', recordedBy: 'hr' } as BenefitOpening;
    expect(openingActions(opening, 'hr', can('payroll_change.approve')).map((a) => a.blocked)).toEqual(['own', 'own']);
    expect(openingActions(opening, 'fin', can('payroll_change.approve')).map((a) => a.blocked)).toEqual([null, null]);
    expect(openingActions(opening, 'fin', can('payroll.read'))).toEqual([]);
    expect(openingActions({ ...opening, status: 'APROBADO' }, 'fin', can('payroll_change.approve'))).toEqual([]);
  });

  it('bars the requester from deciding an application', () => {
    expect(applicationActions(application({}), 'hr', can('payroll_change.approve'))).toEqual([
      { action: 'approve', blocked: 'own' },
      { action: 'reject', blocked: 'own' }
    ]);
    expect(applicationActions(application({}), 'fin', can('payroll_change.approve'))[0].blocked).toBeNull();
  });

  it('bars the requester and the approver from paying, and only treasury sees the step', () => {
    const authorised = application({ status: 'AUTORIZADA', approvedBy: 'fin' });
    expect(applicationActions(authorised, 'fin', can('payroll.pay'))).toEqual([{ action: 'pay', blocked: 'paperOfYours' }]);
    expect(applicationActions(authorised, 'hr', can('payroll.pay'))).toEqual([{ action: 'pay', blocked: 'paperOfYours' }]);
    expect(applicationActions(authorised, 'tre', can('payroll.pay'))).toEqual([{ action: 'pay', blocked: null }]);
    expect(applicationActions(authorised, 'tre', can('payroll.read'))).toEqual([]);
  });

  it('bars the payer from voiding, and any voider once a run netted the payment', () => {
    const paid = application({ status: 'PAGADA', paidBy: 'tre' });
    expect(applicationActions(paid, 'tre', can('payroll.void'))).toEqual([{ action: 'void', blocked: 'payer' }]);
    expect(applicationActions(paid, 'fin', can('payroll.void'))).toEqual([{ action: 'void', blocked: null }]);
    expect(applicationActions({ ...paid, nettedRunId: 'run' }, 'fin', can('payroll.void'))).toEqual([
      { action: 'void', blocked: 'netted' }
    ]);
    expect(applicationActions(application({ status: 'ANULADA' }), 'fin', can('payroll.void'))).toEqual([]);
  });
});

describe("the order of a file's applications", () => {
  it('lists the ones waiting first, then the closed ones, newest first inside each', () => {
    const rows = [
      application({ id: 'paid', status: 'PAGADA', createdAt: '2027-03-01T10:00:00Z' }),
      application({ id: 'old-wait', status: 'PENDIENTE', createdAt: '2027-01-01T10:00:00Z' }),
      application({ id: 'new-wait', status: 'PENDIENTE', createdAt: '2027-02-01T10:00:00Z' }),
      application({ id: 'auth', status: 'AUTORIZADA' })
    ];
    expect(applicationsByUrgency(rows).map((row) => row.id)).toEqual(['new-wait', 'old-wait', 'auth', 'paid']);
  });
});

describe("a refusal's params", () => {
  it('writes the cents of a balance refusal as money and leaves the rest', () => {
    expect(benefitErrorParams({ params: { available: 125001, requested: 200000, other: 'x' } })).toEqual({
      available: '1,250.01',
      requested: '2,000.00',
      other: 'x'
    });
  });
});
