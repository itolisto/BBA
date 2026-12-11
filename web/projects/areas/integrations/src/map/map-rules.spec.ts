import type { DteLineView, DteRowResponse } from '@bba/api';
import { describe, expect, it } from 'vitest';
import { xmlPrefillLines } from '../dte-rules';
import { DEFAULT_MAP_SORT, factorOf, lineState, mapAction, mapListQuery } from './map-rules';

const ROW = { series: 'A', number: '1', issuer: { nit: '1234567K', name: 'Proveedor' } } as Pick<
  DteRowResponse,
  'series' | 'number' | 'issuer'
>;

function line(overrides: Partial<DteLineView>): DteLineView {
  return {
    lineNo: 1,
    description: 'ACEITE',
    unit: 'CAJA',
    kind: 'B',
    quantity: 1000,
    total: 1000,
    vat: 0,
    idp: 0,
    otherTax: 0,
    map: null,
    resolved: null,
    issue: { code: 'NO_MAP', params: {} },
    ...overrides
  } as DteLineView;
}

describe('factorOf', () => {
  it('takes whole numbers from 1 to 100 000 only', () => {
    expect(factorOf(' 12 ')).toBe(12);
    expect(factorOf('100000')).toBe(100_000);
    expect(factorOf('0')).toBeNull();
    expect(factorOf('100001')).toBeNull();
    expect(factorOf('1.5')).toBeNull();
    expect(factorOf('-2')).toBeNull();
    expect(factorOf('')).toBeNull();
  });
});

describe('lineState and mapAction', () => {
  it('says resolved, the issue, and what a goods line offers', () => {
    const resolved = line({ resolved: { productId: 'p', baseQuantity: 1000, unitPrice: 1000 }, issue: null, map: {} as never });
    expect(lineState(resolved)).toBe('RESOLVED');
    expect(lineState(line({ issue: { code: 'PRICE_NOT_EXACT', params: {} } }))).toBe('PRICE_NOT_EXACT');
    expect(mapAction(resolved)).toBe('update');
    expect(mapAction(line({}))).toBe('save');
    expect(mapAction(line({ kind: 'S' }))).toBeNull();
  });
});

describe('mapListQuery', () => {
  it('keeps the known values and defaults the rest', () => {
    expect(mapListQuery({})).toEqual({ sort: DEFAULT_MAP_SORT, page: 1, size: 50 });
    expect(mapListQuery({ nit: ' 123 ', q: 'azucar', orden: 'issuerNit', pagina: '3' })).toEqual({
      nit: '123',
      q: 'azucar',
      sort: 'issuerNit',
      page: 3,
      size: 50
    });
    expect(mapListQuery({ orden: 'factor', pagina: 'x' })).toEqual({ sort: DEFAULT_MAP_SORT, page: 1, size: 50 });
  });
});

describe('xmlPrefillLines (UC-INT-004 revision 17-rest)', () => {
  it('groups the resolved lines by item and price, leaves the others for the person and sums the rest as one expense', () => {
    const lines = [
      line({ lineNo: 1, total: 57_600, resolved: { productId: 'p1', baseQuantity: 24_000, unitPrice: 2_400 }, issue: null }),
      line({ lineNo: 2, total: 2_400, resolved: { productId: 'p1', baseQuantity: 1_000, unitPrice: 2_400 }, issue: null }),
      line({ lineNo: 3, description: 'FRIJOL', unit: 'UNI', quantity: 2_000, total: 700 }),
      line({ lineNo: 4, kind: 'S', total: 5_600, issue: { code: 'SERVICE_LINE', params: {} } }),
      line({ lineNo: 5, total: 0, resolved: { productId: 'p2', baseQuantity: 1_000, unitPrice: 0 }, issue: null })
    ];
    const result = xmlPrefillLines(ROW, lines);
    expect(result).toHaveLength(4);
    expect(result?.[0]).toEqual({ kind: 'INVENTARIO', productId: 'p1', quantity: 25_000, unitPrice: 2_400 });
    expect(result?.[1]).toMatchObject({ kind: 'INVENTARIO', productId: null, quantity: null, unitPrice: null });
    expect(result?.[1].note).toContain('FRIJOL');
    // The zero-priced line is left for the person, beside the unresolved one.
    expect(result?.[2]).toMatchObject({ kind: 'INVENTARIO', productId: null });
    expect(result?.[3]).toEqual({ kind: 'GASTO', description: 'DTE A-1 Proveedor', quantity: 1000, unitPrice: 6_300 });
  });

  it("leaves each line's IDP out of the expense line (slice 17-rest stage 5, BR-TAX-030)", () => {
    const result = xmlPrefillLines(ROW, [line({ lineNo: 1, kind: 'S', total: 45_000, idp: 4_700, issue: null })]);
    expect(result).toEqual([{ kind: 'GASTO', description: 'DTE A-1 Proveedor', quantity: 1000, unitPrice: 40_300 }]);
  });

  it('gives nothing for no lines or more lines than an invoice takes', () => {
    expect(xmlPrefillLines(ROW, [])).toBeNull();
    const many = Array.from({ length: 51 }, (_, i) => line({ lineNo: i + 1 }));
    expect(xmlPrefillLines(ROW, many)).toBeNull();
  });
});
