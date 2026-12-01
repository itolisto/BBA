import { AGING_COLORS, agingSeries, asOfFilterOf, invoiceListQuery, payablesQuery } from './invoice-rules';

const SUPPLIER = '00000000-0000-7000-8000-00000000000a';
describe('invoiceListQuery (UC-PAY-001)', () => {
  it('reads the URL and drops what the API would refuse', () => {
    expect(
      invoiceListQuery(
        { estado: 'ANULADA,PAGADA', proveedor: SUPPLIER, oc: 'abc', saldo: 'si', desde: '2026-11-30', hasta: '2026-11-01', q: ' 000123 ' },
        50
      )
    ).toEqual({
      status: ['ANULADA'],
      supplierId: SUPPLIER,
      open: true,
      from: '2026-11-30',
      q: '000123',
      sort: '-invoiceDate',
      page: 1,
      size: 50
    });
    expect(invoiceListQuery({ saldo: 'no', orden: 'dueDate', pagina: '3' }, 50)).toEqual({
      open: false,
      sort: 'dueDate',
      page: 3,
      size: 50
    });
    expect(invoiceListQuery({ orden: 'supplier' }, 50).sort).toBe('-invoiceDate');
  });
});

describe('payablesQuery (UC-PAY-005)', () => {
  it('takes a past or today date, a supplier and a known sort', () => {
    expect(asOfFilterOf('2026-11-24', '2026-11-23')).toBeNull();
    expect(payablesQuery({ fecha: '2026-10-31', proveedor: SUPPLIER, orden: 'name', pagina: '2' }, '2026-11-23', 50)).toEqual({
      asOf: '2026-10-31',
      supplierId: SUPPLIER,
      sort: 'name',
      page: 2,
      size: 50
    });
    expect(payablesQuery({ orden: 'nit' }, '2026-11-23', 50)).toEqual({ sort: '-total', page: 1, size: 50 });
  });
});

describe('agingSeries (UC-PAY-005, the chart "Antigüedad")', () => {
  it('draws the five buckets of the totals in order, one ordinal step each', () => {
    const [series, ...others] = agingSeries(
      { total: 1060000, invoiceCount: 4, current: 500000, due1To30: 0, due31To60: 250000, due61To90: 10000, dueOver90: 300000 },
      'Saldo'
    );
    expect(others).toEqual([]);
    expect(series.label).toBe('Saldo');
    expect(series.kind).toBe('column');
    expect(series.values).toEqual([500000, 0, 250000, 10000, 300000]);
    expect(series.color).toEqual(['chart-seq-1', 'chart-seq-2', 'chart-seq-3', 'chart-seq-4', 'chart-seq-5']);
    expect(series.color).toBe(AGING_COLORS);
  });
});
