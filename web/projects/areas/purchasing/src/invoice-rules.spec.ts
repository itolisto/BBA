import { AGING_COLORS, agingSeries, asOfFilterOf, invoiceListQuery, payablesQuery, unitPrice, waitingActionsOf } from './invoice-rules';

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
  it('draws the six buckets of the totals in order, one ordinal step each (the two past 90 days share the last)', () => {
    const [series, ...others] = agingSeries(
      {
        total: 1060000,
        invoiceCount: 4,
        current: 500000,
        due1To30: 0,
        due31To60: 250000,
        due61To90: 10000,
        due91To120: 100000,
        dueOver120: 200000
      },
      'Saldo'
    );
    expect(others).toEqual([]);
    expect(series.label).toBe('Saldo');
    expect(series.kind).toBe('column');
    expect(series.values).toEqual([500000, 0, 250000, 10000, 100000, 200000]);
    expect(series.color).toEqual(['chart-seq-1', 'chart-seq-2', 'chart-seq-3', 'chart-seq-4', 'chart-seq-5', 'chart-seq-5']);
    expect(series.color).toBe(AGING_COLORS);
  });
});

describe('waitingActionsOf (UC-PAY-012..015, user decisions 2026-12-07; slice 12c stage 5)', () => {
  const ME = '00000000-0000-7000-8000-00000000000a';
  const OTHER = '00000000-0000-7000-8000-00000000000b';
  const all = () => true;
  type Waiting = Parameters<typeof waitingActionsOf>[0];
  const invoice = (fields: Partial<Waiting> = {}): Waiting =>
    ({
      status: 'PENDIENTE_AUTORIZACION',
      recordedBy: { id: OTHER, name: 'Otro' },
      purchaseOrder: { id: 'o', number: 'OC-2026-000001' },
      differencesChanged: false,
      orderPendingRevision: null,
      ...fields
    }) as Waiting;

  it('offers Autorizar and Rechazar diferencia on a waiting invoice, barred for its recorder', () => {
    const a = waitingActionsOf(invoice(), ME, all);
    expect(a.authorize).toEqual({ show: true, disabled: null });
    expect(a.reject).toEqual({ show: true, disabled: null });
    expect(a.compare.show).toBe(false);
    expect(a.discard.show).toBe(true);
    expect(waitingActionsOf(invoice({ recordedBy: { id: ME, name: 'Yo' } }), ME, all).authorize.disabled).toBe('RECORDER');
  });

  it('holds Autorizar while the order has a pending revision (decision a), not the rejection', () => {
    const a = waitingActionsOf(invoice({ orderPendingRevision: 1 }), ME, all);
    expect(a.authorize.disabled).toBe('REVISION');
    expect(a.reject.disabled).toBeNull();
  });

  it('offers Comparar in their place once the differences changed (decision b), held by a pending revision', () => {
    const a = waitingActionsOf(invoice({ differencesChanged: true }), ME, all);
    expect(a.authorize.show).toBe(false);
    expect(a.reject.show).toBe(false);
    expect(a.compare).toEqual({ show: true, disabled: null });
    expect(waitingActionsOf(invoice({ differencesChanged: true, orderPendingRevision: 2 }), ME, all).compare.disabled).toBe('REVISION');
  });

  it('offers Comparar and Descartar on a rejected invoice of an order, and nothing on a posted one', () => {
    const rejected = waitingActionsOf(invoice({ status: 'DIFERENCIA_RECHAZADA' }), ME, (p) => p === 'supplier_invoice.post');
    expect(rejected.compare).toEqual({ show: true, disabled: null });
    expect(rejected.discard.show).toBe(true);
    expect(rejected.authorize.show).toBe(false);
    expect(waitingActionsOf(invoice({ status: 'DIFERENCIA_RECHAZADA', purchaseOrder: null }), ME, all).compare.show).toBe(false);
    const posted = waitingActionsOf(invoice({ status: 'CONTABILIZADA' }), ME, all);
    expect(Object.values(posted).every((action) => !action.show)).toBe(true);
  });

  it('gives the price per base unit rounded half up (BR-PUR-009)', () => {
    expect(unitPrice(1000, 12)).toBe(83);
    expect(unitPrice(1002, 12)).toBe(84);
    expect(unitPrice(null, 12)).toBeNull();
    expect(unitPrice(1000, null)).toBeNull();
  });
});
