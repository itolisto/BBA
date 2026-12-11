import type { FixedAssetMovementResponse } from '@bba/api';
import { describe, expect, it } from 'vitest';
import { assetSaleBody, assetSaleTotal, belowMinimum, sellableAssets } from './asset-sale-rules';

const TODAY = '2026-06-15';

function movement(
  code: string,
  over: Partial<FixedAssetMovementResponse> & { until?: string; price?: number } = {}
): FixedAssetMovementResponse {
  const { until, price, ...rest } = over;
  return {
    id: `m-${code}`,
    code: `MAF-${code}`,
    asset: { id: `a-${code}`, code, description: `Activo ${code}` },
    kind: 'VENTA',
    status: 'APROBADO',
    sale: { price: price ?? 700_000, authorizedUntil: until ?? '2026-07-31' },
    ...rest
  } as unknown as FixedAssetMovementResponse;
}

describe('the sale of fixed assets (slice 19c, UC-SAL-003 A14)', () => {
  it('offers only the assets with an authorisation in force, by code', () => {
    const list = [
      movement('AF-2'),
      movement('AF-1', { price: 500_000 }),
      movement('AF-3', { until: '2026-06-14' }),
      movement('AF-4', { status: 'APLICADO' }),
      movement('AF-5', { status: 'CANCELADO' }),
      movement('AF-6', { kind: 'BAJA' }),
      movement('AF-7', { until: TODAY })
    ];
    expect(sellableAssets(list, TODAY).map((a) => [a.code, a.minimum])).toEqual([
      ['AF-1', 500_000],
      ['AF-2', 700_000],
      ['AF-7', 700_000]
    ]);
  });

  it('sends asset lines at their price, with no quantity, discount or quote, and a bank account for cash', () => {
    const credit = assetSaleBody(
      { customerId: 'c', saleDate: TODAY, branchId: 'b', condition: 'CREDITO', bankAccountId: 'x', notes: ' ' },
      [{ assetId: 'a1', unitPrice: 800_000 }]
    );
    expect(credit).toEqual({
      customerId: 'c',
      saleDate: TODAY,
      branchId: 'b',
      condition: 'CREDITO',
      lines: [{ fixedAssetId: 'a1', unitPrice: 800_000 }]
    });
    const cash = assetSaleBody(
      { customerId: 'c', saleDate: TODAY, branchId: 'b', condition: 'CONTADO', bankAccountId: 'bank', notes: ' nota ' },
      [{ assetId: 'a1', unitPrice: 1 }]
    );
    expect(cash.receivedIn).toEqual({ kind: 'BANK_ACCOUNT', bankAccountId: 'bank' });
    // Slice 15b (BR-POS-011, D2): the transfer's reference, trimmed.
    const referenced = assetSaleBody(
      {
        customerId: 'c',
        saleDate: TODAY,
        branchId: 'b',
        condition: 'CONTADO',
        bankAccountId: 'bank',
        paymentReference: ' TRF-1 ',
        notes: ''
      },
      [{ assetId: 'a1', unitPrice: 1 }]
    );
    expect(referenced.receivedIn).toEqual({ kind: 'BANK_ACCOUNT', bankAccountId: 'bank', reference: 'TRF-1' });
    expect(cash.notes).toBe('nota');
    expect(Object.keys(cash.lines[0])).toEqual(['fixedAssetId', 'unitPrice']);
  });

  it('totals the lines and tells a price below the minimum', () => {
    expect(assetSaleTotal([{ unitPrice: 800_000 }, { unitPrice: null }, { unitPrice: 25 }])).toBe(800_025);
    expect([
      belowMinimum(699_999, 700_000),
      belowMinimum(700_000, 700_000),
      belowMinimum(null, 700_000),
      belowMinimum(5, undefined)
    ]).toEqual([true, false, false, false]);
  });
});
