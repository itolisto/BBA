import { describe, expect, it } from 'vitest';
import {
  EMPTY_HIRE,
  cuiDigits,
  cuiValid,
  hireBody,
  hireValuesFrom,
  isMasked,
  kindOfSlug,
  movementActions,
  movementFailure,
  movementTone,
  proofSize,
  proofTypeAllowed,
  suspensionBody,
  valueEntries,
  terminationBody
} from './movements-rules';

const complete = {
  ...EMPTY_HIRE,
  givenNames: ' Empleado ',
  surnames: 'Demo 01',
  cui: '2345 6789-01234',
  position: 'Auxiliar',
  scheme: 'SALARIO_FIJO',
  hireDate: '2026-12-16',
  restWeekday: '7',
  branchId: 'b',
  businessLineId: 'l',
  costCentreId: 'c',
  monthlySalary: 380000,
  extraBonus: 0,
  bankName: 'Banco Demo',
  bankAccountNumber: '0012345678'
};

describe('movement routes and tones', () => {
  it('maps the three slugs and nothing else', () => {
    expect(kindOfSlug('altas')).toBe('ALTA');
    expect(kindOfSlug('bajas')).toBe('BAJA');
    expect(kindOfSlug('suspensiones')).toBe('SUSPENSION');
    expect(kindOfSlug('control')).toBeNull();
    expect(kindOfSlug('constructor')).toBeNull();
    expect(kindOfSlug(undefined)).toBeNull();
  });

  it('tones each status, an unknown one neutral', () => {
    expect(movementTone('REGISTRADA')).toBe('warning');
    expect(movementTone('AUTORIZADA')).toBe('success');
    expect(movementTone('RETIRADA')).toBe('danger');
    expect(movementTone('OTRO')).toBe('neutral');
  });
});

describe('the actions of a movement (UC-PRL-104, UC-PRL-105)', () => {
  const can = (code: string) => code === 'payroll.employee';
  it('offers the recorder a draft complete and discard, a registered one correct and withdraw', () => {
    expect(movementActions({ status: 'BORRADOR', recordedBy: 'u1' }, { userId: 'u1', can })).toEqual(['complete', 'discard']);
    expect(movementActions({ status: 'REGISTRADA', recordedBy: 'u1' }, { userId: 'u1', can })).toEqual(['correct', 'withdraw']);
  });
  it('offers nothing to another person, without the permission or on a decided movement', () => {
    expect(movementActions({ status: 'REGISTRADA', recordedBy: 'u1' }, { userId: 'u2', can })).toEqual([]);
    expect(movementActions({ status: 'REGISTRADA', recordedBy: 'u1' }, { userId: 'u1', can: () => false })).toEqual([]);
    expect(movementActions({ status: 'AUTORIZADA', recordedBy: 'u1' }, { userId: 'u1', can })).toEqual([]);
    expect(movementActions({ status: 'REGISTRADA', recordedBy: 'u1' }, { userId: null, can })).toEqual([]);
  });
});

describe('errors (UC-PRL-100..105)', () => {
  it('shows the open fortnight in DD/MM/YYYY', () => {
    expect(movementFailure('PRL_MOVEMENT_DATE_INVALID', { min: '2026-12-16', max: '2026-12-31' })).toEqual({
      key: 'payroll.movements.errors.dateRange',
      params: { min: '16/12/2026', max: '31/12/2026' }
    });
    expect(movementFailure('PRL_MOVEMENT_DATE_INVALID').key).toBe('core.errors.PRL_MOVEMENT_DATE_INVALID');
  });
  it('names the field taken and the number to carry', () => {
    expect(movementFailure('PRL_HIRE_IDENTITY_TAKEN', { field: 'igssNumber' }).field).toBe('igssNumber');
    expect(movementFailure('PRL_HIRE_IDENTITY_TAKEN', { field: 'cui' }).key).toBe('payroll.movements.errors.identityTaken.cui');
    expect(movementFailure('PRL_EMPLOYER_IGSS_MISMATCH', { expected: '111' })).toMatchObject({
      params: { expected: '111' },
      field: 'employerIgssNumber'
    });
  });
  it('tells why the period is closed and who may correct', () => {
    expect(movementFailure('PRL_MOVEMENT_PERIOD_CLOSED', { reason: 'RUN_PAST_DRAFT' }).key).toBe(
      'payroll.movements.errors.periodClosed.RUN_PAST_DRAFT'
    );
    expect(movementFailure('AUTH_FORBIDDEN', { reason: 'NOT_RECORDER' }).key).toBe('payroll.movements.errors.notRecorder');
    expect(movementFailure('AUTH_FORBIDDEN', { permission: 'payroll.employee' }).key).toBe('core.errors.AUTH_FORBIDDEN');
    expect(movementFailure('FILE_TOO_LARGE').key).toBe('core.errors.FILE_TOO_LARGE');
  });
});

describe('the proof and the CUI', () => {
  it('accepts PDF, JPEG and PNG only', () => {
    expect(proofTypeAllowed('application/pdf')).toBe(true);
    expect(proofTypeAllowed('image/png')).toBe(true);
    expect(proofTypeAllowed('image/gif')).toBe(false);
  });
  it('writes a size', () => {
    expect(proofSize(500)).toBe('500 B');
    expect(proofSize(2048)).toBe('2.0 KB');
    expect(proofSize(1_048_576)).toBe('1.0 MB');
  });
  it('reads a CUI with spaces and hyphens', () => {
    expect(cuiDigits('2345 6789-01234')).toBe('2345678901234');
    expect(cuiValid('2345 6789-01234')).toBe(true);
    expect(cuiValid('234567890123')).toBe(false);
  });
  it('knows the API mask', () => {
    expect(isMasked('****5678')).toBe(true);
    expect(isMasked('0012345678')).toBe(false);
    expect(isMasked(null)).toBe(false);
  });
});

describe("the Alta's request (UC-PRL-100)", () => {
  it('sends a whole body: trimmed, the CUI digits, blanks null, no bonus of 0', () => {
    const body = hireBody(complete, false);
    expect(body).toMatchObject({
      draft: false,
      givenNames: 'Empleado',
      cui: '2345678901234',
      address: null,
      restWeekday: 7,
      extraBonus: null,
      bankAccountNumber: '0012345678',
      paymentMethod: 'TRANSFERENCIA'
    });
  });
  it('leaves the rest day out for a guard and the bank trio out for a cheque', () => {
    const guard = hireBody({ ...complete, scheme: 'TURNOS', paymentMethod: 'CHEQUE' }, false);
    expect(guard.restWeekday).toBeNull();
    expect(guard.bankName).toBeNull();
    expect(guard.bankAccountNumber).toBeNull();
  });
  it('sends no licence number without a licence', () => {
    expect(hireBody({ ...complete, licenceStatus: 'NO', licenceNumber: '123' }, false).licenceNumber).toBeNull();
  });
  it('saves a draft with only what was typed, and never a masked account number', () => {
    const draft = hireBody({ ...EMPTY_HIRE, givenNames: 'Empleado', bankAccountNumber: '****5678' }, true) as Record<string, unknown>;
    expect(draft['draft']).toBe(true);
    expect(draft['givenNames']).toBe('Empleado');
    expect('surnames' in draft).toBe(false);
    expect('bankAccountNumber' in draft).toBe(false);
    expect(draft['monthlySalary']).toBeUndefined();
  });
  it('reads a movement back, coercing and keeping a masked account out of the field', () => {
    const read = hireValuesFrom({
      givenNames: 'Ana',
      monthlySalary: 380000,
      restWeekday: 7,
      overtimeAllowed: true,
      bankAccountNumber: '****5678',
      branchId: null
    });
    expect(read.values).toMatchObject({
      givenNames: 'Ana',
      monthlySalary: 380000,
      restWeekday: '7',
      overtimeAllowed: true,
      bankAccountNumber: '',
      branchId: null
    });
    expect(read.maskedAccount).toBe('****5678');
    const whole = hireValuesFrom({ bankAccountNumber: '0012345678', monthlySalary: 'x' });
    expect(whole.values.bankAccountNumber).toBe('0012345678');
    expect(whole.values.monthlySalary).toBeNull();
    expect(whole.maskedAccount).toBeNull();
  });
});

describe("the Baja's and the suspension's requests (UC-PRL-101, UC-PRL-103)", () => {
  it('sends the employee only when recording', () => {
    const values = { employeeId: 'e1', terminationDate: '2026-12-18', reference: 'Carta 114', reason: '' };
    expect(terminationBody(values, false, true)).toEqual({
      draft: false,
      employeeId: 'e1',
      terminationDate: '2026-12-18',
      reference: 'Carta 114',
      reason: null
    });
    expect('employeeId' in terminationBody(values, false, false)).toBe(false);
  });
  it('sends the adjustment in cents, 0 when absent, and the proof only when registering', () => {
    const values = { employeeId: 'e1', dateFrom: '2026-12-10', dateTo: '2027-01-20', reference: 'Constancia 55', salaryAdjustment: null };
    const registered = suspensionBody(values, { draft: false, withEmployee: true, uploadId: 'u1', proofName: 'c.pdf' });
    expect(registered).toMatchObject({ employeeId: 'e1', salaryAdjustment: 0, uploadId: 'u1', proofName: 'c.pdf' });
    const draft = suspensionBody(
      { ...values, salaryAdjustment: 120000 },
      { draft: true, withEmployee: true, uploadId: 'u1', proofName: 'c.pdf' }
    );
    expect(draft.salaryAdjustment).toBe(120000);
    expect('uploadId' in draft).toBe(false);
    expect('employeeId' in suspensionBody(values, { draft: false, withEmployee: false, uploadId: null, proofName: null })).toBe(false);
  });
});

describe('the detail (UC-PRL-107)', () => {
  it('lists the scalars with how each is written and leaves out the empty ones and the ids', () => {
    const entries = valueEntries({
      givenNames: 'Ana',
      monthlySalary: 380000,
      hireDate: '2026-12-16',
      overtimeAllowed: false,
      scheme: 'SALARIO_FIJO',
      restWeekday: 7,
      branchId: 'x',
      address: null,
      phone: '',
      bankAccountNumber: '****5678',
      nested: { a: 1 }
    });
    expect(entries.map((e) => [e.key, e.kind])).toEqual([
      ['givenNames', 'text'],
      ['monthlySalary', 'money'],
      ['hireDate', 'date'],
      ['overtimeAllowed', 'flag'],
      ['scheme', 'enum'],
      ['restWeekday', 'enum'],
      ['bankAccountNumber', 'text']
    ]);
  });

  it("reads a revision's nested values with the rest of its snapshot", () => {
    const entries = valueEntries({ status: 'REGISTRADA', values: { position: 'Auxiliar', monthlySalary: 380000 } });
    expect(entries.map((e) => [e.key, e.kind])).toEqual([
      ['status', 'text'],
      ['position', 'text'],
      ['monthlySalary', 'money']
    ]);
  });
});

describe('movementFailure for a missing period (GAP-PAY-02)', () => {
  it("names the period kind of the employee's frequency", () => {
    expect(movementFailure('PRL_MOVEMENT_PERIOD_CLOSED', { reason: 'NO_PERIOD' }, 'QUINCENAL').key).toBe(
      'payroll.movements.errors.periodClosed.NO_PERIOD_QUINCENAL'
    );
    expect(movementFailure('PRL_MOVEMENT_PERIOD_CLOSED', { reason: 'NO_PERIOD' }, 'MENSUAL').key).toBe(
      'payroll.movements.errors.periodClosed.NO_PERIOD_MENSUAL'
    );
  });

  it("takes the frequency the server names over the form's own", () => {
    expect(movementFailure('PRL_MOVEMENT_PERIOD_CLOSED', { reason: 'NO_PERIOD', frequency: 'MENSUAL' }, 'QUINCENAL').key).toBe(
      'payroll.movements.errors.periodClosed.NO_PERIOD_MENSUAL'
    );
    expect(movementFailure('PRL_MOVEMENT_PERIOD_CLOSED', { reason: 'NO_PERIOD', frequency: 'MENSUAL' }).key).toBe(
      'payroll.movements.errors.periodClosed.NO_PERIOD_MENSUAL'
    );
  });
});
