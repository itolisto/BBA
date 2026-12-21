import type { StockAdjustmentLineResponse, StockAdjustmentResponse } from '@bba/api';
import {
  ADJUSTMENT_TILES,
  type DraftHeader,
  adjustmentBarred,
  adjustmentTimeline,
  approvalPrefill,
  approveBody,
  exchangeIncomplete,
  exitShort,
  lineDirection,
  linesToValue,
  oneOf,
  reasonsFor,
  requestBody,
  takesValue,
  tileOf,
  tileParams,
  tileQuery,
  valueAt
} from './adjustment-rules';

function line(lineNo: number, overrides: Partial<StockAdjustmentLineResponse> = {}): StockAdjustmentLineResponse {
  return {
    lineNo,
    product: { id: `p${lineNo}`, code: `AB-00${lineNo}`, name: 'Producto', unit: 'unidad', consumable: false },
    direction: 'SALIDA',
    quantity: 6000,
    value: null,
    available: 60000,
    averageCost: 210,
    estimatedValue: 1260,
    ...overrides
  };
}

const HEADER: DraftHeader = {
  branchId: 'b1',
  reason: 'PRODUCTO_DANADO',
  supplierId: 's1',
  countReference: ' C-12 ',
  consumptionAccountId: 'a1',
  costCenterId: null,
  notes: '  '
};

describe('reasonsFor', () => {
  it('offers only the reasons whose extra the user can pick', () => {
    expect(reasonsFor(() => true)).toHaveLength(7);
    // A purchasing assistant: suppliers, no accounts. A cashier: accounts, no suppliers.
    expect(reasonsFor((code) => code === 'supplier.read')).not.toContain('CONSUMO_INTERNO');
    expect(reasonsFor((code) => code === 'supplier.read')).toContain('CAMBIO_PROVEEDOR');
    const withAccounts = ['SOBRANTE_CONTEO', 'PRODUCTO_VENCIDO', 'PRODUCTO_DANADO', 'FALTANTE_CONTEO', 'CONSUMO_INTERNO'];
    expect(reasonsFor((code) => code === 'account.read')).toEqual(withAccounts);
    // The cashier holds the lookup code, not the chart's (BR-AUTH-017).
    expect(reasonsFor((code) => code === 'account.lookup')).toEqual(withAccounts);
  });
});

describe('lineDirection and takesValue', () => {
  it('takes the reason’s direction, or the line’s for an exchange', () => {
    expect(lineDirection('REGALIA_PROVEEDOR', 'SALIDA')).toBe('ENTRADA');
    expect(lineDirection('CONSUMO_INTERNO', null)).toBe('SALIDA');
    expect(lineDirection('CAMBIO_PROVEEDOR', null)).toBeNull();
    expect(lineDirection('CAMBIO_PROVEEDOR', 'SALIDA')).toBe('SALIDA');
    expect(lineDirection(null, 'ENTRADA')).toBeNull();
  });

  it('lets only an entry carry a value', () => {
    expect(takesValue('ENTRADA')).toBe(true);
    expect(takesValue('SALIDA')).toBe(false);
    expect(takesValue(null)).toBe(false);
  });
});

describe('valueAt', () => {
  it('multiplies the average by the quantity in integers, round half up', () => {
    expect(valueAt(210, 6000)).toBe(1260);
    // 0.5 unit at 3 cents is 1.5 cents: 2.
    expect(valueAt(3, 500)).toBe(2);
    expect(valueAt(3, 499)).toBe(1);
    expect(valueAt(null, 6000)).toBeNull();
    expect(valueAt(210, null)).toBeNull();
    // Nothing above zero is no value.
    expect(valueAt(0, 6000)).toBeNull();
  });
});

describe('requestBody', () => {
  it('sends only the reason’s extra, no direction and no value on an exit', () => {
    expect(requestBody(HEADER, [{ productId: 'p1', direction: 'ENTRADA', quantity: 6000, value: 99 }])).toEqual({
      branchId: 'b1',
      reason: 'PRODUCTO_DANADO',
      lines: [{ productId: 'p1', quantity: 6000 }]
    });
  });

  it('sends the count reference trimmed, the notes and the cost centre when given', () => {
    expect(
      requestBody({ ...HEADER, reason: 'SOBRANTE_CONTEO', costCenterId: 'cc', notes: ' Conteo ' }, [
        { productId: 'p1', direction: null, quantity: 1000, value: 500 },
        { productId: 'p2', direction: null, quantity: 1000, value: null }
      ])
    ).toEqual({
      branchId: 'b1',
      reason: 'SOBRANTE_CONTEO',
      costCenterId: 'cc',
      countReference: 'C-12',
      notes: 'Conteo',
      lines: [
        { productId: 'p1', quantity: 1000, value: 500 },
        { productId: 'p2', quantity: 1000 }
      ]
    });
  });

  it('sends each line’s direction for an exchange and the consumption account for internal use', () => {
    expect(
      requestBody({ ...HEADER, reason: 'CAMBIO_PROVEEDOR' }, [
        { productId: 'p1', direction: 'ENTRADA', quantity: 1000, value: 700 },
        { productId: 'p2', direction: 'SALIDA', quantity: 1000, value: 700 }
      ])
    ).toEqual({
      branchId: 'b1',
      reason: 'CAMBIO_PROVEEDOR',
      supplierId: 's1',
      lines: [
        { productId: 'p1', direction: 'ENTRADA', quantity: 1000, value: 700 },
        { productId: 'p2', direction: 'SALIDA', quantity: 1000 }
      ]
    });
    expect(requestBody({ ...HEADER, reason: 'CONSUMO_INTERNO' }, [{ productId: 'p1', direction: null, quantity: 1, value: null }])).toEqual(
      {
        branchId: 'b1',
        reason: 'CONSUMO_INTERNO',
        consumptionAccountId: 'a1',
        lines: [{ productId: 'p1', quantity: 1 }]
      }
    );
  });

  it('asks an exchange for an entry and an exit', () => {
    expect(exchangeIncomplete('CAMBIO_PROVEEDOR', ['ENTRADA', 'ENTRADA'])).toBe(true);
    expect(exchangeIncomplete('CAMBIO_PROVEEDOR', ['ENTRADA', 'SALIDA'])).toBe(false);
    expect(exchangeIncomplete('PRODUCTO_DANADO', ['SALIDA'])).toBe(false);
  });
});

describe('the tiles', () => {
  it('reads the tile from the URL, the control centre’s `estado=PENDIENTE` opening the authorisations', () => {
    expect(tileOf({ estado: 'PENDIENTE', direccion: null })).toBe('autorizaciones');
    expect(tileOf({ estado: null, direccion: 'ENTRADA' })).toBe('entradas');
    expect(tileOf({ estado: 'PENDIENTE', direccion: 'SALIDA' })).toBe('salidas');
    expect(tileOf({ estado: 'APLICADO', direccion: null })).toBe('historial');
    expect(tileOf({ estado: null, direccion: null })).toBe('historial');
  });

  it('gives each tile its URL filters and its query, and reads back the same tile', () => {
    for (const tile of ADJUSTMENT_TILES) expect(tileOf(tileParams(tile))).toBe(tile);
    expect(tileQuery('entradas')).toEqual({ direction: 'ENTRADA' });
    expect(tileQuery('salidas')).toEqual({ direction: 'SALIDA' });
    expect(tileQuery('autorizaciones')).toEqual({ status: ['PENDIENTE'] });
    expect(tileQuery('historial')).toEqual({});
  });

  it('keeps a URL filter only when it is one of its values', () => {
    expect(oneOf(['A', 'B'], 'B')).toBe('B');
    expect(oneOf(['A', 'B'], 'C')).toBeNull();
    expect(oneOf(['A', 'B'], undefined)).toBeNull();
  });
});

describe('adjustmentBarred', () => {
  it('bars the requester of a pending adjustment, no one else and nothing decided', () => {
    const pending = { status: 'PENDIENTE' as const, requestedBy: { id: 'u1', name: 'Compras' } };
    expect(adjustmentBarred(pending, 'u1')).toBe('REQUESTER');
    expect(adjustmentBarred(pending, 'u2')).toBeNull();
    expect(adjustmentBarred({ ...pending, status: 'APLICADO' }, 'u1')).toBeNull();
    expect(adjustmentBarred(pending, null)).toBeNull();
  });
});

describe('exitShort', () => {
  it('marks a pending exit above the stock now (UC-INV-031 A1)', () => {
    expect(exitShort('PENDIENTE', line(1, { available: 5000 }))).toBe(true);
    expect(exitShort('PENDIENTE', line(1, { available: 6000 }))).toBe(false);
    expect(exitShort('PENDIENTE', line(1, { direction: 'ENTRADA', available: 0 }))).toBe(false);
    expect(exitShort('APLICADO', line(1, { available: null }))).toBe(false);
  });
});

describe('the approval’s values', () => {
  const adjustment = {
    lines: [
      line(1),
      line(2, { direction: 'ENTRADA', value: 4500, estimatedValue: null }),
      line(3, { direction: 'ENTRADA', estimatedValue: null, quantity: 2000, averageCost: 250 })
    ]
  } as Pick<StockAdjustmentResponse, 'lines'>;

  it('asks only for the entries with no value, pre-filled at the average', () => {
    expect(linesToValue(adjustment).map((l) => l.lineNo)).toEqual([3]);
    expect(approvalPrefill(adjustment.lines[2])).toBe(500);
  });

  it('sends only those values, and no body without any', () => {
    expect(approveBody(adjustment, new Map([[3, 520]]))).toEqual({ lines: [{ lineNo: 3, value: 520 }] });
    // A value for a valued entry or an exit is never sent (A1: NOT_ALLOWED_VALUE).
    expect(
      approveBody(
        adjustment,
        new Map([
          [1, 10],
          [2, 10]
        ])
      )
    ).toBeUndefined();
  });
});

describe('adjustmentTimeline', () => {
  const texts = {
    requested: 'Solicitud',
    approval: 'Aprobación',
    by: (name: string | null | undefined, at: string | null | undefined) => `${name ?? '?'} · ${at ?? '?'}`,
    waiting: 'Espera'
  };
  const base = {
    requestedBy: { id: 'u1', name: 'Compras' },
    createdAt: 't0',
    decidedBy: null,
    decidedAt: null,
    rejectionReason: null
  };

  it('shows the submission and the waiting approval', () => {
    const steps = adjustmentTimeline(
      { ...base, round: { number: 1, status: 'OPEN', steps: [{ kind: 'SUBMIT', by: { id: 'u1', name: 'Compras' }, at: 't1' }] } },
      texts
    );
    expect(steps).toEqual([
      { label: 'Solicitud', state: 'done', detail: 'Compras · t1' },
      { label: 'Aprobación', state: 'current', detail: 'Espera' }
    ]);
  });

  it('shows the approval or the rejection with its reason', () => {
    const submit = { kind: 'SUBMIT' as const, by: { id: 'u1', name: 'Compras' }, at: 't1' };
    expect(
      adjustmentTimeline(
        {
          ...base,
          round: { number: 1, status: 'APPROVED', steps: [submit, { kind: 'APPROVE', by: { id: 'u2', name: 'Logística' }, at: 't2' }] }
        },
        texts
      )[1]
    ).toEqual({ label: 'Aprobación', state: 'done', detail: 'Logística · t2' });
    expect(
      adjustmentTimeline(
        {
          ...base,
          round: {
            number: 1,
            status: 'REJECTED',
            steps: [submit, { kind: 'REJECT', by: { id: 'u2', name: 'Logística' }, at: 't2', reason: 'No procede' }]
          }
        },
        texts
      )[1]
    ).toEqual({ label: 'Aprobación', state: 'rejected', detail: 'Logística · t2', note: 'No procede' });
  });
});
