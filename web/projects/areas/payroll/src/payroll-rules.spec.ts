import { type FileValues, bpText, employeeCodeValid, fileDiff, parseBp } from './payroll-rules';

describe('payroll rules', () => {
  it('reads a percentage as basis points without a float', () => {
    expect(parseBp('8.33')).toBe(833);
    expect(parseBp('8,3')).toBe(830);
    expect(parseBp('100')).toBe(10000);
    expect(parseBp('0')).toBe(0);
    expect(parseBp('100.01')).toBeNull();
    expect(parseBp('8.333')).toBeNull();
    expect(parseBp('-1')).toBeNull();
    expect(parseBp('abc')).toBeNull();
  });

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
      projectId: 'p'
    };
    expect(fileDiff(before, before)).toEqual({});
    expect(fileDiff(before, { ...before, position: 'Supervisor', projectId: null })).toEqual({ position: 'Supervisor', projectId: null });
    expect(fileDiff(before, { ...before, paymentMethod: 'CHEQUE' })).toEqual({ paymentMethod: 'CHEQUE' });
  });
});
