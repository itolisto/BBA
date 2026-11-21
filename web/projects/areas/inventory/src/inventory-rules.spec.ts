import { cutDate, isLow, parseQuantity, quantityText, readTiers, sameTiers, stockMatrix, transferBarred } from './inventory-rules';

describe('parseQuantity', () => {
  it('reads units and up to three decimals as thousandths', () => {
    expect(parseQuantity('12')).toBe(12000);
    expect(parseQuantity('12.5')).toBe(12500);
    expect(parseQuantity('0.1')).toBe(100);
    expect(parseQuantity(' 1,250.250 ')).toBe(1250250);
  });

  it('refuses what is not a quantity', () => {
    expect(parseQuantity('')).toBeNull();
    expect(parseQuantity('-1')).toBeNull();
    expect(parseQuantity('1.2345')).toBeNull();
    expect(parseQuantity('abc')).toBeNull();
  });
});

describe('quantityText', () => {
  it('writes thousandths back as editable text', () => {
    expect(quantityText(12000)).toBe('12');
    expect(quantityText(12500)).toBe('12.5');
    expect(quantityText(250)).toBe('0.25');
    expect(quantityText(1250000)).toBe('1250');
    expect(parseQuantity(quantityText(1234567))).toBe(1234567);
  });
});

describe('cutDate', () => {
  it('keeps a real day up to today, else today', () => {
    expect(cutDate('2026-01-01', '2026-11-21')).toBe('2026-01-01');
    expect(cutDate('2026-11-21', '2026-11-21')).toBe('2026-11-21');
    expect(cutDate('2026-11-22', '2026-11-21')).toBe('2026-11-21');
    expect(cutDate('2026-02-30', '2026-11-21')).toBe('2026-11-21');
    expect(cutDate('21/11/2026', '2026-11-21')).toBe('2026-11-21');
    expect(cutDate(undefined, '2026-11-21')).toBe('2026-11-21');
  });
});

describe('isLow', () => {
  it('flags at or below a minimum above zero only', () => {
    expect(isLow(20000, 18000)).toBe(true);
    expect(isLow(20000, 20000)).toBe(true);
    expect(isLow(20000, 60000)).toBe(false);
    expect(isLow(0, 0)).toBe(false);
  });
});

describe('readTiers', () => {
  it('sends the first row from 0 and the others sorted by quantity', () => {
    expect(
      readTiers([
        { from: 'ignored', price: 450 },
        { from: '48', price: 380 },
        { from: '24', price: 400 }
      ])
    ).toEqual({
      tiers: [
        { fromQuantity: 0, unitPrice: 450 },
        { fromQuantity: 24000, unitPrice: 400 },
        { fromQuantity: 48000, unitPrice: 380 }
      ]
    });
  });

  it('names the first problem and its row', () => {
    expect(readTiers([{ from: '', price: null }])).toEqual({ problem: 'PRICE_MISSING', row: 0 });
    expect(
      readTiers([
        { from: '', price: 1 },
        { from: 'x', price: 1 }
      ])
    ).toEqual({ problem: 'QUANTITY_INVALID', row: 1 });
    expect(
      readTiers([
        { from: '', price: 1 },
        { from: '0', price: 1 }
      ])
    ).toEqual({ problem: 'QUANTITY_REPEATED', row: 1 });
    expect(
      readTiers([
        { from: '', price: 1 },
        { from: '12', price: 1 },
        { from: '12.000', price: 2 }
      ])
    ).toEqual({ problem: 'QUANTITY_REPEATED', row: 2 });
    expect(readTiers(Array.from({ length: 11 }, (_, i) => ({ from: String(i), price: 1 })))).toEqual({ problem: 'TOO_MANY', row: 10 });
  });
});

describe('sameTiers', () => {
  it('compares as a set', () => {
    const a = [
      { fromQuantity: 0, unitPrice: 450 },
      { fromQuantity: 24000, unitPrice: 400 }
    ];
    expect(sameTiers(a, [...a].reverse())).toBe(true);
    expect(sameTiers(a, [{ fromQuantity: 0, unitPrice: 450 }])).toBe(false);
    expect(sameTiers(a, [a[0], { fromQuantity: 24000, unitPrice: 401 }])).toBe(false);
  });
});

describe('stockMatrix', () => {
  const branch = (id: string, code: string) => ({ id, code, name: `Sucursal ${code}`, active: true });

  it('lines each cell up with its branch column by id', () => {
    const { rows } = stockMatrix({
      branches: [branch('b1', '0101'), branch('b2', '0201'), branch('b3', '0301')],
      items: [
        {
          product: { id: 'p1', code: 'AB-001', name: 'Agua', unit: 'unidad', minimum: 15000, active: true },
          cells: [
            { branchId: 'b3', quantity: 10000, low: true },
            { branchId: 'b1', quantity: 120000, low: false }
          ],
          quantity: 130000,
          value: 31200
        }
      ]
    });
    expect(rows[0].cells.map((cell) => [cell.branchId, cell.quantity, cell.low])).toEqual([
      ['b1', 120000, false],
      ['b2', 0, false],
      ['b3', 10000, true]
    ]);
    expect(rows[0].value).toBe(31200);
  });

  it('has no value without stock_cost.read', () => {
    const { rows } = stockMatrix({
      branches: [branch('b1', '0101')],
      items: [
        {
          product: { id: 'p1', code: 'A', name: 'A', unit: 'unidad', minimum: 0, active: true },
          cells: [{ branchId: 'b1', quantity: 1000, low: false }],
          quantity: 1000,
          value: null
        }
      ]
    });
    expect(rows[0].value).toBeNull();
  });
});

describe('transferBarred', () => {
  const pending = { status: 'PENDIENTE' as const, requestedBy: { id: 'u1', name: 'Compras' } };

  it('bars the requester of a pending transfer only', () => {
    expect(transferBarred(pending, 'u1')).toBe('REQUESTER');
    expect(transferBarred(pending, 'u2')).toBeNull();
    expect(transferBarred({ ...pending, status: 'COMPLETADO' }, 'u1')).toBeNull();
    expect(transferBarred(pending, null)).toBeNull();
  });
});
