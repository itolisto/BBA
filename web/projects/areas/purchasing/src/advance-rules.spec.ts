import { describe, expect, it } from 'vitest';
import {
  advanceActionsOf,
  advanceBody,
  advanceListQuery,
  advanceShownOf,
  advancesViewOf,
  refundListQuery,
  refundMinDate,
  refundVoidOf
} from './advance-rules';

const ID = '0b6d3c55-6f7e-4f0a-9d3c-1c2b3a4d5e6f';
const all = () => true;
const only =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

describe('advanceShownOf', () => {
  it('shows a paid advance with nothing left as Liquidado, and every other as stored', () => {
    expect(advanceShownOf({ status: 'PAGADO', balance: 0 })).toBe('LIQUIDADO');
    expect(advanceShownOf({ status: 'PAGADO', balance: 1 })).toBe('PAGADO');
    expect(advanceShownOf({ status: 'PENDIENTE_PAGO', balance: 0 })).toBe('PENDIENTE_PAGO');
    expect(advanceShownOf({ status: 'CANCELADO', balance: 0 })).toBe('CANCELADO');
  });
});

describe('advanceListQuery', () => {
  it('reads the URL, dropping what the API would refuse', () => {
    expect(advanceListQuery({}, 50)).toEqual({ sort: '-advanceDate', page: 1, size: 50 });
    expect(
      advanceListQuery(
        { estado: 'PAGADO,NADA', tipo: 'IMPORTACION', proveedor: ID, saldo: '1', desde: '2026-12-01', hasta: '2026-11-01', q: ' ANT ' },
        20
      )
    ).toEqual({
      status: ['PAGADO'],
      kind: ['IMPORTACION'],
      supplierId: ID,
      open: true,
      from: '2026-12-01',
      q: 'ANT',
      sort: '-advanceDate',
      page: 1,
      size: 20
    });
    expect(advanceListQuery({ tipo: 'EMPLEADO', proveedor: '1', orden: 'purpose', pagina: '3' }, 50)).toEqual({
      sort: '-advanceDate',
      page: 3,
      size: 50
    });
  });

  it('reads the refunds tab', () => {
    expect(advancesViewOf('reintegros')).toBe('reintegros');
    expect(advancesViewOf('otra')).toBe('anticipos');
    expect(refundListQuery({ estado: 'ANULADO', orden: 'amount' }, 50)).toEqual({
      status: ['ANULADO'],
      sort: 'amount',
      page: 1,
      size: 50
    });
  });
});

describe('advanceBody', () => {
  it('sends the purpose on one line and an order only for a supplier advance', () => {
    const draft = {
      kind: 'IMPORTACION' as const,
      supplierId: ID,
      branchId: ID,
      advanceDate: '2026-12-11',
      amount: 500000,
      purpose: '  Anticipo\nde importación ',
      purchaseOrderId: ID
    };
    expect(advanceBody(draft)).toEqual({
      kind: 'IMPORTACION',
      supplierId: ID,
      branchId: ID,
      advanceDate: '2026-12-11',
      amount: 500000,
      purpose: 'Anticipo de importación'
    });
    expect(advanceBody({ ...draft, kind: 'PROVEEDOR' }).purchaseOrderId).toBe(ID);
  });
});

describe('advanceActionsOf', () => {
  it('offers the payment and the cancel while pending, the refund while a balance is left', () => {
    expect(advanceActionsOf({ status: 'PENDIENTE_PAGO', balance: 0, kind: 'PROVEEDOR' }, all)).toEqual({
      pay: true,
      cancel: true,
      refund: false
    });
    expect(advanceActionsOf({ status: 'PAGADO', balance: 10, kind: 'PROVEEDOR' }, all)).toEqual({
      pay: false,
      cancel: false,
      refund: true
    });
    expect(advanceActionsOf({ status: 'PAGADO', balance: 0, kind: 'PROVEEDOR' }, all).refund).toBe(false);
    // A refund needs the bank accounts to pick one from.
    expect(advanceActionsOf({ status: 'PAGADO', balance: 10, kind: 'PROVEEDOR' }, only('advance_refund.create')).refund).toBe(false);
  });
});

describe('refundVoidOf', () => {
  const refund = { status: 'CONTABILIZADO' as const, recordedBy: { id: 'a', name: 'A' } };
  it('bars the recorder and hides it without the code or once voided', () => {
    expect(refundVoidOf(refund, 'b', all)).toEqual({ show: true, barred: false });
    expect(refundVoidOf(refund, 'a', all)).toEqual({ show: true, barred: true });
    expect(refundVoidOf(refund, 'b', only('advance.read'))).toEqual({ show: false });
    expect(refundVoidOf({ ...refund, status: 'ANULADO' }, 'b', all)).toEqual({ show: false });
  });
});

describe('refundMinDate', () => {
  it('is the latest of the advance date and its posted payment', () => {
    const payments = [
      { id: '1', number: 'PAG-1', status: 'RECHAZADO' as const, paymentDate: '2026-12-10', amount: 1 },
      { id: '2', number: 'PAG-2', status: 'CONTABILIZADO' as const, paymentDate: '2026-12-05', amount: 1 }
    ];
    expect(refundMinDate({ advanceDate: '2026-12-01', payments })).toBe('2026-12-05');
    expect(refundMinDate({ advanceDate: '2026-12-01', payments: null })).toBe('2026-12-01');
  });
});
