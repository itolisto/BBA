import { DEFAULT_FREQUENCIES, type FileValues, bpText, employeeCodeValid, fileDiff, frequenciesFor } from './payroll-rules';

describe('payroll rules', () => {
  it('shows basis points with two decimals', () => {
    expect(bpText(483)).toBe('4.83');
    expect(bpText(15000)).toBe('150.00');
    expect(bpText(5)).toBe('0.05');
  });

  it('checks an employee code as the API does', () => {
    expect(employeeCodeValid('G-0001')).toBe(true);
    expect(employeeCodeValid(' G-1')).toBe(false);
    expect(employeeCodeValid('')).toBe(false);
    expect(employeeCodeValid('x'.repeat(21))).toBe(false);
  });

  it('sends only the changed fields', () => {
    const before: FileValues = {
      employeeCode: 'G-1',
      scheme: 'TURNOS',
      frequency: 'QUINCENAL',
      position: 'Agente',
      hireDate: '2026-01-05',
      workCentre: 'CE1',
      activity: 'NO_AGRICOLA',
      paymentMethod: 'TRANSFERENCIA',
      igssNumber: null,
      restWeekday: null,
      branchId: 'b',
      costCentreId: null,
      businessLineId: null,
      projectId: 'p',
      address: null,
      phone: null,
      department: null,
      section: null,
      licenceNumber: null,
      birthDate: null,
      gender: null,
      nationality: null
    };
    expect(fileDiff(before, before)).toEqual({});
    expect(fileDiff(before, { ...before, position: 'Supervisor', projectId: null })).toEqual({ position: 'Supervisor', projectId: null });
    expect(fileDiff(before, { ...before, paymentMethod: 'CHEQUE' })).toEqual({ paymentMethod: 'CHEQUE' });
    // T-PRL P4: the eight extra fields travel in the same merge patch, a cleared one as null.
    const withAddress = { ...before, address: 'Zona 1', birthDate: '1990-05-17' };
    expect(fileDiff(before, withAddress)).toEqual({ address: 'Zona 1', birthDate: '1990-05-17' });
    expect(fileDiff(withAddress, { ...withAddress, address: null })).toEqual({ address: null });
  });

  it('offers the advance frequency to a fixed salary only', () => {
    expect(frequenciesFor('SALARIO_FIJO')).toEqual(['QUINCENAL', 'MENSUAL', 'MENSUAL_ANTICIPO']);
    expect(frequenciesFor('TURNOS')).toEqual(['QUINCENAL', 'MENSUAL']);
    expect(frequenciesFor(null)).toEqual(['QUINCENAL', 'MENSUAL']);
    expect(DEFAULT_FREQUENCIES).toEqual(['QUINCENAL', 'MENSUAL']);
  });
});
