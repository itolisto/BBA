import { convertedPrice, quoteBody, quoteListQuery, quoteOpen, quoteSortOf, quoteStatusFilterOf } from './quote-rules';

describe('quote-rules', () => {
  it('reads the chips in their order and drops an unknown state', () => {
    expect(quoteStatusFilterOf('VENCIDA,ABIERTA,CERRADA')).toEqual(['ABIERTA', 'VENCIDA']);
    expect(quoteStatusFilterOf(undefined)).toEqual([]);
  });

  it('keeps a whitelisted sort, else the quote date descending', () => {
    expect(quoteSortOf('total')).toBe('total');
    expect(quoteSortOf('customer')).toBe('-quoteDate');
  });

  it('builds the list query from the URL, leaving out what the API would refuse', () => {
    expect(
      quoteListQuery(
        { estado: 'VENCIDA', cliente: 'nope', desde: '2026-12-10', hasta: '2026-12-01', q: '  peñón ', orden: 'number', pagina: '2' },
        50
      )
    ).toEqual({ status: ['VENCIDA'], from: '2026-12-10', q: 'peñón', sort: 'number', page: 2, size: 50 });
    expect(quoteListQuery({}, 50)).toEqual({ sort: '-quoteDate', page: 1, size: 50 });
  });

  it('is open while ABIERTA or VENCIDA and no live sale names it', () => {
    expect(quoteOpen({ status: 'ABIERTA', sale: null })).toBe(true);
    expect(quoteOpen({ status: 'VENCIDA', sale: null })).toBe(true);
    expect(quoteOpen({ status: 'CONVERTIDA', sale: null })).toBe(false);
    expect(quoteOpen({ status: 'ANULADA', sale: null })).toBe(false);
  });

  it('writes a prospect without empty fields and a customer alone', () => {
    const header = { quoteDate: '2026-12-07', validityDays: 15, branchId: 'b', discount: 100, notes: '  ' };
    const lines = [{ productId: 'p', description: ' ', quantity: '2', unitPrice: 5000 }];
    expect(quoteBody({ ...header, party: { kind: 'prospect', name: ' Peñón ', nit: '', contact: 'Ana' } }, lines)).toEqual({
      quoteDate: '2026-12-07',
      validityDays: 15,
      prospect: { name: 'Peñón', contact: 'Ana' },
      branchId: 'b',
      discount: 100,
      lines: [{ productId: 'p', quantity: 2000, unitPrice: 5000 }]
    });
    const patch = quoteBody({ ...header, party: { kind: 'customer', customerId: 'c' } }, lines, true);
    expect(patch.customerId).toBe('c');
    expect(patch.prospect).toBeUndefined();
    expect(patch.notes).toBeNull();
  });

  it('proposes the quoted price while the sale date is within the validity', () => {
    expect(convertedPrice(5000, '2026-12-22', '2026-12-22')).toBe(5000);
    expect(convertedPrice(5000, '2026-12-22', '2026-12-23')).toBeNull();
  });
});
