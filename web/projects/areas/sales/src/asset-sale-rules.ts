import type { FixedAssetMovementResponse, SaleRequest } from '@bba/api';

/** At most 50 lines, as every sale (UC-SAL-003 E2). */
export const MAX_ASSET_LINES = 50;

/** One asset an authorisation lets the seller sell: the lowest price and the last day (UC-AST-013, BR-AST-017). */
export interface SellableAsset {
  readonly assetId: string;
  readonly code: string;
  readonly description: string;
  /** Cents, IVA included. */
  readonly minimum: number;
  readonly until: string;
}

/**
 * The assets a sale invoice may sell today: those with an `APROBADO` authorisation of their sale still in force (BR-AST-017), the
 * newest authorisation of each asset, by code. The server decides again at the invoice (`AST_SALE_NOT_AUTHORIZED`).
 */
export function sellableAssets(movements: readonly FixedAssetMovementResponse[], today: string): SellableAsset[] {
  const byAsset = new Map<string, SellableAsset>();
  for (const m of movements) {
    if (m.kind !== 'VENTA' || m.status !== 'APROBADO' || !m.sale?.authorizedUntil || m.sale.authorizedUntil < today) continue;
    byAsset.set(m.asset.id, {
      assetId: m.asset.id,
      code: m.asset.code,
      description: m.asset.description,
      minimum: m.sale.price,
      until: m.sale.authorizedUntil
    });
  }
  return [...byAsset.values()].sort((a, b) => a.code.localeCompare(b.code));
}

export interface AssetSaleDraftLine {
  readonly assetId: string;
  /** Cents, IVA included. */
  readonly unitPrice: number;
}

export interface AssetSaleDraft {
  readonly customerId: string;
  readonly saleDate: string;
  readonly branchId: string;
  readonly condition: 'CREDITO' | 'CONTADO';
  /** The bank account a cash sale is received on: never Caja or card (BR-AST-017, user 2026-12-09). */
  readonly bankAccountId: string | null;
  /** Slice 15b (BR-POS-011, D2): the transfer's reference of a sale received on a bank account. */
  readonly paymentReference?: string | null;
  readonly notes: string;
}

/**
 * The body of UC-SAL-003 A14: asset lines at their price, no quantity, no discount, no quote; a cash sale names its bank account
 * and never "Caja" or a card.
 */
export function assetSaleBody(draft: AssetSaleDraft, lines: readonly AssetSaleDraftLine[]): SaleRequest {
  const notes = draft.notes.trim();
  return {
    customerId: draft.customerId,
    saleDate: draft.saleDate,
    branchId: draft.branchId,
    condition: draft.condition,
    ...(draft.condition === 'CONTADO' && draft.bankAccountId
      ? {
          receivedIn: {
            kind: 'BANK_ACCOUNT' as const,
            bankAccountId: draft.bankAccountId,
            ...(draft.paymentReference?.trim() ? { reference: draft.paymentReference.trim() } : {})
          }
        }
      : {}),
    ...(notes ? { notes } : {}),
    lines: lines.map((line) => ({ fixedAssetId: line.assetId, unitPrice: line.unitPrice }))
  };
}

/** The total of the lines, cents, IVA included: one unit of each asset. */
export function assetSaleTotal(lines: readonly { readonly unitPrice: number | null }[]): number {
  return lines.reduce((sum, line) => sum + (line.unitPrice ?? 0), 0);
}

/** A price below the authorisation's minimum, which the server refuses (`AST_SALE_NOT_AUTHORIZED`, `PRICE`). */
export function belowMinimum(price: number | null | undefined, minimum: number | undefined): boolean {
  return typeof price === 'number' && typeof minimum === 'number' && price < minimum;
}
