import {
  CUSTOMER_MOVEMENT_KINDS,
  daysBetween,
  documentRoute,
  movementKindKey,
  pastDueTone,
  statementCustomerOf,
  statementFileName,
  statementProblem,
  statementQuery,
  statementRange
} from './statement-rules';

const ID = '0193c1a0-2b00-7a10-8c01-000000000c02';
const TODAY = '2026-12-07';

describe("A customer's statement of account (UC-SAL-025)", () => {
  it('defaults to the 1st of January of the end year up to today (A1)', () => {
    expect(statementRange({}, TODAY)).toEqual({ from: '2026-01-01', to: TODAY });
    expect(statementRange({ hasta: '2026-11-30' }, TODAY)).toEqual({ from: '2026-01-01', to: '2026-11-30' });
    expect(statementRange({ desde: '2026-11-01' }, TODAY)).toEqual({ from: '2026-11-01', to: TODAY });
  });

  it('ignores a date of the URL that is not real, as the API would refuse it', () => {
    expect(statementRange({ desde: '2026-02-30', hasta: 'mañana' }, TODAY)).toEqual({ from: '2026-01-01', to: TODAY });
    expect(statementQuery({ desde: '2026-02-30', hasta: '2026-11-30' })).toEqual({ to: '2026-11-30' });
    expect(statementQuery({})).toEqual({});
    expect(statementQuery({ desde: '2026-03-01', hasta: '2026-11-30' })).toEqual({ from: '2026-03-01', to: '2026-11-30' });
  });

  it('names the range the API would refuse, in its order (E3)', () => {
    expect(statementProblem({ from: '2026-01-01', to: '2026-12-08' }, TODAY)).toBe('afterToday');
    expect(statementProblem({ from: '2025-12-31', to: '2026-01-31' }, TODAY)).toBe('beforeStart');
    expect(statementProblem({ from: '2026-11-02', to: '2026-11-01' }, TODAY)).toBe('order');
    expect(statementProblem({ from: '2026-11-01', to: TODAY }, TODAY)).toBeNull();
  });

  it('takes 366 days counted inclusively and refuses 367 (TC-SAL-025-03)', () => {
    const today = '2027-03-01';
    // 2026-01-01 .. 2027-01-01 is 366 days counted inclusively: taken; one day more is 367: refused, named by `to`.
    expect(daysBetween('2026-01-01', '2027-01-01')).toBe(365);
    expect(statementProblem({ from: '2026-01-01', to: '2027-01-01' }, today)).toBeNull();
    expect(statementProblem({ from: '2026-01-01', to: '2027-01-02' }, today)).toBe('tooLong');
    expect(statementProblem({ from: '2026-03-01', to: today }, today)).toBeNull();
  });

  it('reads the customer of the URL only when it is an id', () => {
    expect(statementCustomerOf({ cliente: ID })).toBe(ID);
    expect(statementCustomerOf({ cliente: 'CLI-000012' })).toBeNull();
    expect(statementCustomerOf({})).toBeNull();
  });

  it('labels every kind and links each document to its own page', () => {
    expect(CUSTOMER_MOVEMENT_KINDS.map(movementKindKey)).toContain('sales.statement.kind.CHEQUE_RETURN_VOID');
    expect(CUSTOMER_MOVEMENT_KINDS.map(movementKindKey)).toContain('sales.statement.kind.PAYROLL_DEDUCTION_RELEASE');
    expect(documentRoute({ documentType: 'SALE', documentId: ID })).toEqual(['/ventas', ID]);
    expect(documentRoute({ documentType: 'RECEIPT', documentId: ID })).toEqual(['/ventas/cobros', ID]);
    expect(documentRoute({ documentType: 'NOTE', documentId: ID })).toEqual(['/ventas/notas-de-cargo-y-abono', ID]);
    expect(documentRoute({ documentType: 'SALE_NOTE', documentId: ID })).toEqual(['/ventas/notas-de-credito-y-debito', ID]);
    expect(CUSTOMER_MOVEMENT_KINDS.map(movementKindKey)).toContain('sales.statement.kind.NOTE_ABONO_VOID');
  });

  it('tones the days past due as the aging does (UC-SAL-006 step 5)', () => {
    expect([0, 30, 60, 61, 90, 91].map(pastDueTone)).toEqual([null, null, null, 'warning', 'warning', 'danger']);
  });

  it('names the CSV by the range (A2)', () => {
    expect(statementFileName('2026-01-01', TODAY)).toBe('estado-de-cuenta-cliente-2026-01-01-2026-12-07.csv');
  });
});
