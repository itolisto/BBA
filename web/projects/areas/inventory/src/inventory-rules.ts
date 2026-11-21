import type { BranchRef, PriceTier, StockResponse, TransferResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';

export type TransferStatus = 'PENDIENTE' | 'COMPLETADO' | 'RECHAZADO';

/** The tone of each transfer status (components.md, "Status tone table"). */
export const TRANSFER_TONE: Record<TransferStatus, StatusTone> = {
  PENDIENTE: 'warning',
  COMPLETADO: 'success',
  RECHAZADO: 'danger'
};

export const TRANSFER_STATUSES: readonly TransferStatus[] = ['PENDIENTE', 'COMPLETADO', 'RECHAZADO'];

/** At most this many price tiers per product (BR-INV-006). */
export const MAX_TIERS = 10;

/** The API's largest quantity, in thousandths (UseCase-INV.md, "Quantities"). */
export const MAX_QUANTITY = 999_999_999_999;

/**
 * A quantity typed by a person ("12", "12.5", "0.250") as integer thousandths (ADR-0005), or null when it is not a non-negative
 * number with at most three decimals. Text arithmetic only, no float: "0.1" is exactly 100.
 */
export function parseQuantity(text: string): number | null {
  const match = /^(\d{1,12})(?:\.(\d{1,3}))?$/.exec(text.trim().replace(/,/g, ''));
  if (!match) return null;
  return Number(match[1]) * 1000 + Number((match[2] ?? '').padEnd(3, '0'));
}

/** Thousandths as text a person can edit again ("12.5", "1250"): no grouping, only the decimals it has. */
export function quantityText(thousandths: number): string {
  const whole = Math.floor(thousandths / 1000);
  const fraction = String(thousandths % 1000)
    .padStart(3, '0')
    .replace(/0+$/, '');
  return fraction ? `${whole}.${fraction}` : String(whole);
}

/**
 * The inventory book's cut date (UC-INV-007): the URL's when it is a real `YYYY-MM-DD` day not after [today], else [today] (the
 * API refuses a missing, malformed or future date).
 */
export function cutDate(text: string | undefined, today: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text ?? '');
  if (!match) return today;
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  const days = new Date(Date.UTC(year, month, 0)).getUTCDate();
  if (month < 1 || month > 12 || day < 1 || day > days) return today;
  return text! > today ? today : text!;
}

/** BR-INV-004: low at a branch where it has a stock record, a minimum, and is at or below it. */
export function isLow(minimum: number, quantity: number): boolean {
  return minimum > 0 && quantity <= minimum;
}

/** One row of the price tiers editor: the quantity as typed, the price in cents (from `bba-money-input`). */
export interface TierDraft {
  readonly from: string;
  readonly price: number | null;
}

/**
 * Why a tiers table cannot be sent: the first row is always from 0 (a later row from 0 repeats it), quantities are valid and
 * distinct, every price is set, at most 10 rows.
 */
export type TierProblem = 'QUANTITY_INVALID' | 'QUANTITY_REPEATED' | 'PRICE_MISSING' | 'TOO_MANY';

/** The tiers to send (ascending by quantity), or the problem the editor shows (BR-INV-006). Mirrors the API, which decides. */
export function readTiers(rows: readonly TierDraft[]): { tiers: PriceTier[] } | { problem: TierProblem; row: number } {
  if (rows.length > MAX_TIERS) return { problem: 'TOO_MANY', row: MAX_TIERS };
  const tiers: PriceTier[] = [];
  const seen = new Set<number>();
  for (const [index, row] of rows.entries()) {
    const quantity = index === 0 ? 0 : parseQuantity(row.from);
    if (quantity === null || quantity > MAX_QUANTITY) return { problem: 'QUANTITY_INVALID', row: index };
    if (seen.has(quantity)) return { problem: 'QUANTITY_REPEATED', row: index };
    if (row.price === null || row.price < 0) return { problem: 'PRICE_MISSING', row: index };
    seen.add(quantity);
    tiers.push({ fromQuantity: quantity, unitPrice: row.price });
  }
  return { tiers: [...tiers].sort((a, b) => a.fromQuantity - b.fromQuantity) };
}

/** Two tier tables are the same as a set (UC-INV-005 A1: the API compares them so). */
export function sameTiers(a: readonly PriceTier[], b: readonly PriceTier[]): boolean {
  if (a.length !== b.length) return false;
  const key = (tiers: readonly PriceTier[]): string =>
    [...tiers]
      .sort((x, y) => x.fromQuantity - y.fromQuantity)
      .map((tier) => `${tier.fromQuantity}:${tier.unitPrice}`)
      .join(',');
  return key(a) === key(b);
}

/** One row of the stock matrix: a cell per column of `branches`, in that order (a missing cell reads 0 and not low). */
export interface MatrixRow {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly unit: string;
  readonly cells: readonly { readonly branchId: string; readonly quantity: number; readonly low: boolean }[];
  readonly quantity: number;
  readonly value: number | null;
}

/**
 * The stock answer as the matrix shows it (UC-INV-006): the cells lined up with the branch columns by id, whatever order the API
 * gave them in, so a column never shows another branch's figure.
 */
export function stockMatrix(answer: Pick<StockResponse, 'branches' | 'items'>): { branches: BranchRef[]; rows: MatrixRow[] } {
  const branches = answer.branches;
  const rows = answer.items.map((item) => {
    const byBranch = new Map(item.cells.map((cell) => [cell.branchId, cell]));
    return {
      id: item.product.id,
      code: item.product.code,
      name: item.product.name,
      unit: item.product.unit,
      cells: branches.map((branch) => {
        const cell = byBranch.get(branch.id);
        return { branchId: branch.id, quantity: cell?.quantity ?? 0, low: cell?.low ?? false };
      }),
      quantity: item.quantity,
      value: item.value ?? null
    };
  });
  return { branches, rows };
}

/**
 * Why [me] may not decide a pending transfer, or null (BR-APR-002: the requester cannot authorise or reject it). Mirrors the API,
 * which decides and answers `APR_SEGREGATION_OF_DUTIES`.
 */
export function transferBarred(transfer: Pick<TransferResponse, 'status' | 'requestedBy'>, me: string | null): 'REQUESTER' | null {
  if (transfer.status !== 'PENDIENTE' || me === null) return null;
  return transfer.requestedBy.id === me ? 'REQUESTER' : null;
}
