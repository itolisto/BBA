import type { AccountResponse, ProductResponse } from '@bba/api';
import { chunks, counterAccounts, dateFilterOf, linePath, readOpeningCsv, requestLines, totalOf, unitCost } from './opening-rules';

function product(code: string, overrides: Partial<ProductResponse> = {}): ProductResponse {
  return {
    id: `id-${code}`,
    code,
    name: `Producto ${code}`,
    unit: 'unidad',
    kind: 'PRODUCTO',
    active: true,
    ...overrides
  } as ProductResponse;
}

const PRODUCTS = [product('AB-001'), product('AB-002'), product('SV-001', { kind: 'SERVICIO' }), product('AB-003', { active: false })];

describe('readOpeningCsv', () => {
  it('reads the rows by their header names, in any order and with accents or capitals', () => {
    const read = readOpeningCsv('Valor;CÓDIGO;cantidad\r\n1500.00;ab-001;120\r\n0.50;AB-002;0.25\r\n', PRODUCTS);
    expect(read.kind).toBe('rows');
    if (read.kind !== 'rows') return;
    expect(read.rows.map((row) => [row.line, row.product?.id, row.quantity, row.value, row.issues.length])).toEqual([
      [2, 'id-AB-001', 120000, 150000, 0],
      [3, 'id-AB-002', 250, 50, 0]
    ]);
    expect(requestLines(read.rows)).toEqual([
      { productId: 'id-AB-001', quantity: 120000, value: 150000 },
      { productId: 'id-AB-002', quantity: 250, value: 50 }
    ]);
  });

  it('says an empty file and the missing columns', () => {
    expect(readOpeningCsv('', PRODUCTS)).toEqual({ kind: 'empty' });
    expect(readOpeningCsv('codigo,cantidad,valor\r\n', PRODUCTS)).toEqual({ kind: 'empty' });
    expect(readOpeningCsv('codigo,monto\r\nAB-001,1\r\n', PRODUCTS)).toEqual({ kind: 'missing', columns: ['cantidad', 'valor'] });
  });

  it('marks unknown codes, services, inactive goods and a repeated code on its second row', () => {
    const read = readOpeningCsv('codigo,cantidad,valor\nXX-999,1,1\nSV-001,1,1\nAB-003,1,1\nAB-001,1,1\nab-001,2,2\n,1,1\n', PRODUCTS);
    if (read.kind !== 'rows') throw new Error(read.kind);
    expect(read.rows.map((row) => row.issues.map((issue) => issue.code))).toEqual([
      ['UNKNOWN_CODE'],
      ['NOT_A_GOOD'],
      ['INACTIVE'],
      [],
      ['REPEATED'],
      ['REQUIRED']
    ]);
    expect(read.rows[4].issues[0].params).toEqual({ line: 5 });
    expect(requestLines(read.rows)).toEqual([{ productId: 'id-AB-001', quantity: 1000, value: 100 }]);
  });

  it('checks the quantity and the value', () => {
    const read = readOpeningCsv('codigo,cantidad,valor\nAB-001,,abc\nAB-002,0,0\nAB-001,1.2345,1.234\n', PRODUCTS);
    if (read.kind !== 'rows') throw new Error(read.kind);
    expect(read.rows.map((row) => row.issues.map((issue) => `${issue.column}:${issue.code}`))).toEqual([
      ['cantidad:REQUIRED', 'valor:INVALID_FORMAT'],
      ['cantidad:OUT_OF_RANGE', 'valor:OUT_OF_RANGE'],
      // A code is repeated even when its first row has other problems: the file names the product twice.
      ['codigo:REPEATED', 'cantidad:INVALID_FORMAT', 'valor:INVALID_FORMAT']
    ]);
  });
});

describe('chunks', () => {
  it('splits a long list into loads of at most 499 lines, in order', () => {
    const items = Array.from({ length: 1000 }, (_, i) => i);
    const groups = chunks(items);
    expect(groups.map((group) => group.length)).toEqual([499, 499, 2]);
    expect(groups.flat()).toEqual(items);
    expect(chunks([])).toEqual([]);
  });
});

describe('unitCost', () => {
  it('is the value per unit, round half up, in integers', () => {
    expect(unitCost(1000, 3000)).toBe(333);
    expect(unitCost(1000, 2000)).toBe(500);
    expect(unitCost(5, 2000)).toBe(3);
    // value × 1 000 passes the largest safe integer here; the division is exact in BigInt.
    expect(unitCost(99_999_999_999_999, 999_999_999_999)).toBe(100_000);
    expect(unitCost(null, 1000)).toBeNull();
    expect(unitCost(100, null)).toBeNull();
  });
});

describe('totalOf', () => {
  it('sums the values, an empty one as zero', () => {
    expect(totalOf([100, null, 50])).toBe(150);
    expect(totalOf([])).toBe(0);
  });
});

describe('linePath', () => {
  it('reads the line and field of an API field error', () => {
    expect(linePath('lines[2].value')).toEqual({ line: 2, field: 'value' });
    expect(linePath('lines[0]')).toEqual({ line: 0, field: '' });
    expect(linePath('branchId')).toEqual({ line: null, field: 'branchId' });
    expect(linePath('lines')).toEqual({ line: null, field: 'lines' });
  });
});

describe('counterAccounts', () => {
  it('keeps the active posting accounts of the equity family', () => {
    const accounts = [
      { id: '1', role: 'POSTING', status: 'ACTIVE', family: 'EQUITY' },
      { id: '2', role: 'GROUP', status: 'ACTIVE', family: 'EQUITY' },
      { id: '3', role: 'POSTING', status: 'INACTIVE', family: 'EQUITY' },
      { id: '4', role: 'POSTING', status: 'ACTIVE', family: 'ASSET' }
    ] as AccountResponse[];
    expect(counterAccounts(accounts).map((account) => account.id)).toEqual(['1']);
  });
});

describe('dateFilterOf', () => {
  it('keeps a real day only', () => {
    expect(dateFilterOf('2026-12-01')).toBe('2026-12-01');
    expect(dateFilterOf('2026-02-30')).toBeNull();
    expect(dateFilterOf('01/12/2026')).toBeNull();
    expect(dateFilterOf(undefined)).toBeNull();
  });
});
