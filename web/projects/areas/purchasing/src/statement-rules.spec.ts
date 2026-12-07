import {
  SUPPLIER_MOVEMENT_KINDS,
  documentRoute,
  movementKindKey,
  pastDueTone,
  realDateOf,
  statementFileName,
  statementProblem,
  statementQuery,
  statementRange,
  statementSupplierOf
} from './statement-rules';

const ID = '0193c1a0-2b00-7a10-8c01-000000000c02';
const TODAY = '2026-12-07';

describe("A supplier's statement of account (UC-PAY-030)", () => {
  it('defaults to the 1st of January of the end year up to today (A1)', () => {
    expect(statementRange({}, TODAY)).toEqual({ from: '2026-01-01', to: TODAY });
    expect(statementRange({ hasta: '2026-11-30' }, TODAY)).toEqual({ from: '2026-01-01', to: '2026-11-30' });
    expect(statementRange({ desde: '2026-11-01' }, TODAY)).toEqual({ from: '2026-11-01', to: TODAY });
  });

  it('ignores a date of the URL that is not real', () => {
    expect(realDateOf('2026-02-30')).toBeNull();
    expect(realDateOf('2026-02-28')).toBe('2026-02-28');
    expect(statementQuery({ desde: '2026-02-30', hasta: '2026-11-30' })).toEqual({ to: '2026-11-30' });
    expect(statementQuery({})).toEqual({});
  });

  it('names the range the API would refuse, in its order (E3)', () => {
    expect(statementProblem({ from: '2026-01-01', to: '2026-12-08' }, TODAY)).toBe('afterToday');
    expect(statementProblem({ from: '2025-12-31', to: '2026-01-31' }, TODAY)).toBe('beforeStart');
    expect(statementProblem({ from: '2026-11-02', to: '2026-11-01' }, TODAY)).toBe('order');
    expect(statementProblem({ from: '2026-01-01', to: '2027-01-01' }, '2027-03-01')).toBeNull();
    expect(statementProblem({ from: '2026-01-01', to: '2027-01-02' }, '2027-03-01')).toBe('tooLong');
  });

  it('reads the supplier of the URL only when it is an id', () => {
    expect(statementSupplierOf({ proveedor: ID })).toBe(ID);
    expect(statementSupplierOf({ proveedor: 'PRV-000003' })).toBeNull();
  });

  it('labels every kind and links each document to its own page', () => {
    expect(SUPPLIER_MOVEMENT_KINDS.map(movementKindKey)).toContain('purchasing.statement.kind.PAYMENT_VOID');
    expect(documentRoute({ documentType: 'SUPPLIER_INVOICE', documentId: ID })).toEqual(['/compras/facturas', ID]);
    expect(documentRoute({ documentType: 'SUPPLIER_PAYMENT', documentId: ID })).toEqual(['/compras/pagos', ID]);
  });

  it('tones the days past due as the agings do', () => {
    expect([0, 60, 61, 90, 91].map(pastDueTone)).toEqual([null, null, 'warning', 'warning', 'danger']);
  });

  it('names the CSV by the range (A2)', () => {
    expect(statementFileName('2026-01-01', TODAY)).toBe('estado-de-cuenta-proveedor-2026-01-01-2026-12-07.csv');
  });
});
