import { type EmployeeValues, bankState, blankToNull, employeeDiff, incompleteBank, touchesBank, verifyBar } from './employee-rules';

const values = (fields: Partial<EmployeeValues> = {}): EmployeeValues => ({
  name: 'Colaborador demo',
  cui: '1000000000101',
  nit: null,
  bankName: 'Banco Demo',
  bankAccountType: 'MONETARIA',
  bankAccountNumber: '0001',
  ...fields
});

describe('bankState and verifyBar (UC-SUP-014, BR-SUP-023)', () => {
  const employee = { status: 'ACTIVO', bankName: 'Banco Demo', bankAccountNumber: '0001', bankVerified: false, bankDetailsSetBy: 'u1' };

  it('reads the state of the details', () => {
    expect(bankState({ ...employee, bankName: null, bankAccountNumber: null })).toBe('NONE');
    expect(bankState(employee)).toBe('POR_VERIFICAR');
    expect(bankState({ ...employee, bankVerified: true })).toBe('VERIFICADA');
  });

  it('lets another person verify', () => {
    expect(verifyBar(employee, 'u2')).toBeNull();
  });

  it('bars the person who set the details', () => {
    expect(verifyBar(employee, 'u1')).toBe('self');
  });

  it("bars the employee's own user, even when another person set the details", () => {
    expect(verifyBar({ ...employee, user: { id: 'u2' } }, 'u2')).toBe('linked');
    expect(verifyBar({ ...employee, user: { id: 'u3' } }, 'u2')).toBeNull();
  });

  it('bars an inactive employee, missing details and verified ones', () => {
    expect(verifyBar({ ...employee, status: 'INACTIVO' }, 'u2')).toBe('inactive');
    expect(verifyBar({ ...employee, bankName: null, bankAccountNumber: null }, 'u2')).toBe('missing');
    expect(verifyBar({ ...employee, bankVerified: true }, 'u2')).toBe('verified');
  });
});

describe('employeeDiff (UC-SUP-013)', () => {
  it('sends only what changed', () => {
    expect(employeeDiff(values(), values({ name: 'Otro nombre' }))).toEqual({ name: 'Otro nombre' });
  });

  it('compares a CUI and a NIT by their digits', () => {
    expect(employeeDiff(values({ nit: '12345678' }), values({ cui: '1000 00000 0101', nit: '1234567-8' }))).toEqual({});
  });

  it('sends a cleared field as null', () => {
    expect(employeeDiff(values({ nit: '12345678' }), values())).toEqual({ nit: null });
  });

  it('tells a change of the bank details', () => {
    expect(touchesBank(employeeDiff(values(), values({ bankAccountNumber: '0002' })))).toBe(true);
    expect(touchesBank(employeeDiff(values(), values({ name: 'Otro' })))).toBe(false);
  });
});

describe('incompleteBank (UC-SUP-012 E3) and blankToNull', () => {
  it('accepts all three or none', () => {
    expect(incompleteBank(values())).toEqual([]);
    expect(incompleteBank(values({ bankName: null, bankAccountType: null, bankAccountNumber: null }))).toEqual([]);
  });

  it('names the missing ones', () => {
    expect(incompleteBank(values({ bankAccountType: null }))).toEqual(['bankAccountType']);
  });

  it('treats blank text as null', () => {
    expect(blankToNull('  ')).toBeNull();
    expect(blankToNull(' a ')).toBe('a');
  });
});
