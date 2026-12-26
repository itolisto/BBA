import type { PriceTier, SaleRequest, SaleResponse, SaleNoteResponse } from '@bba/api';
import { type StatusTone, parseQuantity } from '@bba/ui';

export type FelStatus = SaleResponse['felStatus'];
export type SaleStatus = SaleResponse['status'];
export type SaleCondition = SaleResponse['condition'];

/** BR-SAL-010: the five FEL states, in the order of the list's chips. */
export const FEL_STATUSES: readonly FelStatus[] = ['PENDIENTE', 'CERTIFICADO', 'RECHAZADO', 'ANULACION_PENDIENTE', 'ANULADO'];
export const SALE_STATUSES: readonly SaleStatus[] = ['EMITIDA', 'ANULADA'];
export const CONDITIONS: readonly SaleCondition[] = ['CONTADO', 'CREDITO'];

/** The status tones of components.md, "Status tone table" (Sale invoice). */
export const FEL_TONE: Readonly<Record<FelStatus, StatusTone>> = {
  PENDIENTE: 'warning',
  CERTIFICADO: 'success',
  RECHAZADO: 'danger',
  ANULACION_PENDIENTE: 'warning',
  ANULADO: 'neutral'
};

/** UC-SAL-001: the sortable fields; sale date descending by default. */
export const SALE_SORTS = ['-saleDate', 'saleDate', '-number', 'number', '-total', 'total', '-dueDate', 'dueDate'] as const;
export const DEFAULT_SALE_SORT = '-saleDate';

/** The limits of the issue's body (UC-SAL-003 E2) and of a void's reason (UC-SAL-004 E8). */
export const MAX_SALE_LINES = 50;
export const SALE_NOTES_LENGTH = 500;
export const SALE_DESCRIPTION_LENGTH = 200;
export const VOID_REASON_LENGTH = 500;
export const SALE_SEARCH_LENGTH = 50;
export const MAX_LINE_QUANTITY = 1_000_000_000;
export const MAX_UNIT_PRICE = 1_000_000_000_000;
/** No IVA rate is on record before it, so no sale is dated before it (BR-SAL-008). */
export const FIRST_SALE_DATE = '2026-01-01';
/**
 * The consumer-final limit in cents from 2026-01-01 (BR-TAX-004, verified law): the page says it before sending; the server reads the
 * dated value (`tax.api.SalesParameters`) and decides.
 */
export const FINAL_CONSUMER_LIMIT = 250_000;

/** The IVA rate in basis points by the date it starts (BR-TAX-001), newest last; the server's answer is the one that counts. */
export const VAT_RATES: readonly { readonly from: string; readonly rate: number }[] = [{ from: FIRST_SALE_DATE, rate: 1200 }];

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ISO = /^(\d{4})-(\d{2})-(\d{2})$/;

/** The IVA rate in force on an ISO date, or null before the first one. */
export function vatRateOn(date: string): number | null {
  let rate: number | null = null;
  for (const entry of VAT_RATES) if (date >= entry.from) rate = entry.rate;
  return rate;
}

/** a × b / c rounded half up, for non-negative integers (BigInt: amounts reach 10^12 cents). */
function mulDivHalfUp(a: number, b: number, c: number): number {
  if (c === 0) return 0;
  const product = BigInt(a) * BigInt(b);
  const divisor = BigInt(c);
  return Number((product * 2n + divisor) / (2n * divisor));
}

/** A line's amount (UseCase-SAL.md, "Money and quantities", 1): quantity × unit price / 1000, rounded half up. */
export function lineAmount(quantity: number, unitPrice: number): number {
  return mulDivHalfUp(quantity, unitPrice, 1000);
}

/**
 * The header discount shared among the lines (BR-SAL-006, "Money and quantities", 3): each share is round half up(discount × amount /
 * subtotal); the difference between their sum and the discount goes on the line with the largest amount (the first of equals); no
 * share goes above its line's amount.
 */
export function shareDiscount(amounts: readonly number[], discount: number): number[] {
  const subtotal = amounts.reduce((sum, amount) => sum + amount, 0);
  if (subtotal === 0 || discount <= 0) return amounts.map(() => 0);
  const shares = amounts.map((amount) => Math.min(amount, mulDivHalfUp(discount, amount, subtotal)));
  let largest = 0;
  amounts.forEach((amount, index) => {
    if (amount > amounts[largest]) largest = index;
  });
  const rest = discount - shares.reduce((sum, share) => sum + share, 0);
  shares[largest] = Math.max(0, Math.min(amounts[largest], shares[largest] + rest));
  return shares;
}

/** A line's base and IVA from its net (BR-SAL-005, BR-SAL-007): base = round half up(net × 10 000 / (10 000 + rate)); exempt: no IVA. */
export function splitNet(net: number, exempt: boolean, rate: number): { base: number; vat: number } {
  if (exempt) return { base: net, vat: 0 };
  const base = mulDivHalfUp(net, 10_000, 10_000 + rate);
  return { base, vat: net - base };
}

/** One line of the issue page as the page reads it: the quantity as typed, the price in cents, the product's kind once chosen. */
export interface DraftLine {
  readonly kind: 'PRODUCTO' | 'SERVICIO' | null;
  readonly quantity: string;
  readonly unitPrice: number | null;
}

export interface LineFigures {
  readonly amount: number;
  readonly discount: number;
  readonly base: number;
  readonly vat: number;
  /** Slice 14f (A19, "Money and quantities", 6): the line's share of the advances applied, IVA included; absent when none. */
  readonly advanceShare?: number;
  /** Its share of the applied base, which the line's sales account is credited on top of its base; absent when none. */
  readonly advanceBase?: number;
}

/** Slice 14f stage 4 (UC-SAL-003 A19): the advances a sale applies, their sum (IVA included) and the base of that sum. */
export interface AppliedAdvances {
  readonly amount: number;
  readonly base: number;
}

export interface SaleTotals {
  /** Per line, null while its quantity or price cannot be read. */
  readonly lines: (LineFigures | null)[];
  readonly subtotal: number;
  readonly discount: number;
  readonly total: number;
  readonly base: number;
  readonly vat: number;
  readonly goodsBase: number;
  readonly servicesBase: number;
  /** Slice 14f (A19): the advances applied (IVA included) and their base; 0 on a sale that applies none. */
  readonly advanceApplied: number;
  readonly advanceBase: number;
}

/**
 * The figures the page shows before sending (UseCase-SAL.md, "Money and quantities"), from the lines it can read; the server
 * computes them again and its answer is the sale. A discount above the subtotal is shared as if it were the subtotal (the page refuses
 * it before sending, UC-SAL-003 E2). Since slice 14f stage 4 the [advance] a sale applies (A19, step 6) is shared over the lines' nets
 * as the discount is, and its base over those shares; the total is then the balance to invoice. An advance above the total is
 * shared as if it were the total (the page refuses it before sending).
 */
export function saleTotals(
  lines: readonly DraftLine[],
  discount: number,
  exempt: boolean,
  rate: number | null,
  advance: AppliedAdvances | null = null
): SaleTotals {
  const amounts = lines.map((line) => {
    const quantity = parseQuantity(line.quantity);
    if (quantity === null || quantity < 1 || line.unitPrice === null || line.unitPrice < 1) return null;
    return lineAmount(quantity, line.unitPrice);
  });
  const known = amounts.map((amount) => amount ?? 0);
  const subtotal = known.reduce((sum, amount) => sum + amount, 0);
  const header = Math.max(0, Math.min(discount, subtotal));
  const shares = shareDiscount(known, header);
  const nets = known.map((amount, index) => amount - shares[index]);
  const net = subtotal - header;
  const applied = advance && advance.amount > 0 ? Math.min(advance.amount, net) : 0;
  const advanceShares = shareDiscount(nets, applied);
  const advanceBases = shareDiscount(advanceShares, applied > 0 ? Math.max(0, Math.min(advance!.base, applied)) : 0);
  const figures = amounts.map((amount, index) => {
    if (amount === null) return null;
    const share = shares[index];
    const split = splitNet(amount - share - advanceShares[index], exempt || rate === null, rate ?? 0);
    return applied > 0
      ? { amount, discount: share, ...split, advanceShare: advanceShares[index], advanceBase: advanceBases[index] }
      : { amount, discount: share, ...split };
  });
  const sum = (pick: (figure: LineFigures, index: number) => number) =>
    figures.reduce((total, figure, index) => total + (figure ? pick(figure, index) : 0), 0);
  return {
    lines: figures,
    subtotal,
    discount: header,
    total: net - applied,
    base: sum((figure) => figure.base),
    vat: sum((figure) => figure.vat),
    goodsBase: sum((figure, index) => (lines[index].kind === 'SERVICIO' ? 0 : figure.base)),
    servicesBase: sum((figure, index) => (lines[index].kind === 'SERVICIO' ? figure.base : 0)),
    advanceApplied: applied,
    advanceBase: advanceBases.reduce((total, share) => total + share, 0)
  };
}

/**
 * Slice 14f stage 4 (A19, "Money and quantities", 6): the base of an application of [amount] as the page estimates it, the amount
 * less the IVA at [rate] (all of it for an exempt customer). The server takes it from the advance's own base and what its earlier
 * applications took (the last one takes what is left), so a cent may differ; its answer is the sale.
 */
export function advanceBaseOf(amount: number, exempt: boolean, rate: number | null): number {
  if (amount <= 0) return 0;
  return splitNet(amount, exempt || rate === null, rate ?? 0).base;
}

/** UC-SAL-003 A19: at most 10 advances on one sale. */
export const MAX_ADVANCE_APPLICATIONS = 10;

/** An open advance of the customer as UC-SAL-026 answers it, as much as the page needs. */
export interface OpenAdvance {
  readonly id: string;
  readonly saleDate: string;
  readonly status: string;
  readonly felStatus: string;
  readonly balance: number;
}

/** E30 (UC-SAL-026): the advances a sale dated [saleDate] may apply: certified, live, with a balance, dated on or before it. */
export function applicableAdvances<T extends OpenAdvance>(advances: readonly T[], saleDate: string): T[] {
  return advances.filter(
    (advance) => advance.status === 'EMITIDA' && advance.felStatus === 'CERTIFICADO' && advance.balance > 0 && advance.saleDate <= saleDate
  );
}

/**
 * A19 step 1: the amount an advance proposes when it is picked: the lesser of its balance and what the sale still owes after the
 * other applications, leaving the 1 cent the invoice needs (step 4); null when nothing is left to apply.
 */
export function proposedAdvance(balance: number, total: number, otherApplied: number): number | null {
  const owed = total - otherApplied - 1;
  const amount = Math.min(balance, owed);
  return amount >= 1 ? amount : null;
}

/**
 * The tier price of a quantity (BR-INV-006): the price of the last tier the quantity reaches; below the first tier, the first tier's
 * price. Null without tiers.
 */
export function tierPrice(tiers: readonly PriceTier[] | null | undefined, quantity: number | null): number | null {
  if (!tiers || tiers.length === 0) return null;
  const ordered = [...tiers].sort((one, other) => one.fromQuantity - other.fromQuantity);
  let price = ordered[0].unitPrice;
  for (const tier of ordered) if ((quantity ?? 0) >= tier.fromQuantity) price = tier.unitPrice;
  return price;
}

/** A product's list price at a branch as UC-INV-023 answers it: the branch's own price, or the tiers (BR-INV-024). */
export interface BranchListPrice {
  readonly source: 'BRANCH' | 'TIER';
  readonly listPrice: number;
}

/**
 * Slice 12d (BR-INV-024): a line's list price at the sale's branch: the branch's own price whatever the quantity, else the tier the
 * quantity reaches (BR-INV-006), else [basePrice]. Null when nothing is known yet (the server decides at the issue).
 */
export function listPriceOf(
  branch: BranchListPrice | null | undefined,
  tiers: readonly PriceTier[] | null | undefined,
  quantity: number | null,
  basePrice: number | null | undefined
): number | null {
  if (branch?.source === 'BRANCH') return branch.listPrice;
  return tierPrice(tiers, quantity) ?? basePrice ?? null;
}

/** BR-SAL-024: the segment discount of a subtotal at a rate in basis points, round half up, as the server computes it. */
export function segmentDiscount(subtotal: number, rateBp: number): number {
  return mulDivHalfUp(subtotal, rateBp, 10_000);
}

/** The company's discount rate of each segment, in basis points (UC-INV-027). */
export interface SegmentRates {
  readonly socioBp: number;
  readonly empleadoBp: number;
  readonly institucionalBp: number;
}

/**
 * BR-SAL-024 (T-PRICE stage 5): the discount a customer's segment takes on a sale, as the server decides it (`segmentDiscountOf`):
 * a SOCIO and an EMPLEADO only on a sale `counted` in the cash session, an INSTITUCIONAL on any sale, and only with a rate above 0.
 * Null when the segment takes none or the rates are not known; the server's figure is the one that counts.
 */
export function segmentDiscountOf(
  segment: string | null | undefined,
  counted: boolean,
  rates: SegmentRates | null
): { readonly segment: 'SOCIO' | 'EMPLEADO' | 'INSTITUCIONAL'; readonly rateBp: number } | null {
  if (!rates) return null;
  if (segment === 'INSTITUCIONAL') return rates.institucionalBp > 0 ? { segment, rateBp: rates.institucionalBp } : null;
  if (!counted) return null;
  if (segment === 'SOCIO') return rates.socioBp > 0 ? { segment, rateBp: rates.socioBp } : null;
  if (segment === 'EMPLEADO') return rates.empleadoBp > 0 ? { segment, rateBp: rates.empleadoBp } : null;
  return null;
}

/** A co-signature the page holds (BR-AUTH-011): the proof, the values it was given, when it was given and who gave it. */
export interface HeldProof {
  readonly id: string;
  readonly key: string;
  readonly at: number;
  readonly cosigner: string;
}

/** A proof lives 5 minutes; the page asks again 30 seconds before, so a slow issue never carries a dead one. */
export const PROOF_REUSE_MS = 4.5 * 60 * 1000;

/** The values a line's proof is bound to (UC-AUTH-015, `PRICE_OVERRIDE`), as one comparable key. */
export function lineProofKey(
  branchId: string,
  customerId: string,
  productId: string,
  quantity: number,
  listPrice: number,
  unitPrice: number
): string {
  return ['PRICE_OVERRIDE', branchId, customerId, productId, quantity, listPrice, unitPrice].join('|');
}

/** The values a discount's proof is bound to (`SALE_DISCOUNT`). */
export function discountProofKey(branchId: string, customerId: string, subtotal: number, discount: number): string {
  return ['SALE_DISCOUNT', branchId, customerId, subtotal, discount].join('|');
}

/** A held proof still usable for [key] at [now]. */
export function usableProof(proof: HeldProof | null | undefined, key: string, now: number): proof is HeldProof {
  return !!proof && proof.key === key && now - proof.at < PROOF_REUSE_MS;
}

/** The header of the issue page, named like the API's fields. */
export interface SaleDraftHeader {
  readonly customerId: string;
  readonly saleDate: string;
  readonly branchId: string;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
  readonly condition: SaleCondition;
  /** For a cash sale: null is "Caja" (or the card, below), else the bank account. */
  readonly bankAccountId: string | null;
  /** 7d (UC-SAL-003 A11): a cash sale without a bank account received by card instead of in "Caja". */
  readonly card?: boolean;
  /** 7d (BR-POS-003): the cash the customer handed over, only for "Caja" (cents); null or absent when not typed. */
  readonly cashTendered?: number | null;
  readonly discount: number;
  /** Slice 12d (BR-SAL-023): the supervisor's proof of a manual discount. */
  readonly discountCosignatureId?: string | null;
  readonly notes: string;
  /** 15a (UC-SAL-003 A13): the quote the sale converts. */
  readonly quoteId?: string | null;
  /** Slice 15b (BR-POS-011): the card voucher's authorisation or the transfer's reference, sent for a card or bank sale only. */
  readonly paymentReference?: string | null;
  /** Slice 15b stage 3 (BR-POS-012): a cash sale paid part in "Caja" and part by card; it wins over `card` and the bank account. */
  readonly mixed?: MixedParts | null;
  /** Slice 14f stage 4 (A19): the customer's advances the sale applies, each with its amount (IVA included); none when empty. */
  readonly advanceApplications?: readonly { readonly advanceSaleId: string; readonly amount: number }[] | null;
}

/** Slice 15b stage 3 (BR-POS-012): a mixed payment's parts, cents. */
export interface MixedParts {
  readonly cashAmount: number;
  readonly cardAmount: number;
}

/**
 * BR-POS-012: the parts of a mixed payment of [total] with [cash] typed: the card part is the rest, never typed. Null until both are
 * above 0 (the cash typed below the total), which the server requires and checks against its own total (E27).
 */
export function mixedParts(total: number, cash: number | null | undefined): MixedParts | null {
  if (cash === null || cash === undefined || !Number.isInteger(cash) || cash <= 0 || cash >= total) return null;
  return { cashAmount: cash, cardAmount: total - cash };
}

export interface SaleDraftLine {
  readonly productId: string;
  readonly description: string;
  readonly quantity: string;
  readonly unitPrice: number;
  /** Slice 12d (BR-SAL-023): the supervisor's proof of a price other than the list price. */
  readonly priceCosignatureId?: string | null;
}

/** Where a cash sale is received (UC-SAL-003 A11, A15): mixed, a bank account, the card, or else "Caja". */
export function receivedKind(
  header: Pick<SaleDraftHeader, 'bankAccountId' | 'card' | 'mixed'>
): 'CASH' | 'CARD' | 'BANK_ACCOUNT' | 'MIXED' {
  return header.mixed ? 'MIXED' : header.bankAccountId ? 'BANK_ACCOUNT' : header.card ? 'CARD' : 'CASH';
}

/** Slice 15b (BR-POS-011): a payment reference as sent, trimmed; the server checks its shape (1 to 30 of A-Z, 0-9, `-`, `/`, space). */
export const PAYMENT_REFERENCE_MAX = 30;
export const PAYMENT_REFERENCE_PATTERN = /^[A-Za-z0-9/ -]{1,30}$/;

/** Whether [text], trimmed, is a payment reference the server takes (BR-POS-011). */
export function paymentReferenceValid(text: string): boolean {
  return PAYMENT_REFERENCE_PATTERN.test(text.trim());
}

/** UC-SAL-003's `receivedIn`: a card or bank sale with its trimmed reference (BR-POS-011), "Caja" with none. */
function receivedInBody(
  kind: 'CASH' | 'CARD' | 'BANK_ACCOUNT' | 'MIXED',
  header: Pick<SaleDraftHeader, 'bankAccountId' | 'paymentReference' | 'mixed'>
): NonNullable<SaleRequest['receivedIn']> {
  const reference = header.paymentReference?.trim() ?? '';
  if (kind === 'CASH') return { kind };
  const base =
    kind === 'BANK_ACCOUNT'
      ? { kind, bankAccountId: header.bankAccountId }
      : kind === 'MIXED' && header.mixed
        ? { kind, cashAmount: header.mixed.cashAmount, cardAmount: header.mixed.cardAmount }
        : { kind };
  return reference ? { ...base, reference } : base;
}

/**
 * The body of UC-SAL-003: texts trimmed, an empty optional left out; `receivedIn` only on a cash sale (`NOT_ALLOWED_VALUE` on
 * credit), `cashTendered` only with "Caja" (7d, BR-POS-003); the page always sends the price it shows (A9).
 */
export function saleBody(header: SaleDraftHeader, lines: readonly SaleDraftLine[]): SaleRequest {
  const notes = header.notes.trim();
  const kind = header.condition === 'CONTADO' ? receivedKind(header) : null;
  return {
    customerId: header.customerId,
    saleDate: header.saleDate,
    branchId: header.branchId,
    ...(header.costCenterId ? { costCenterId: header.costCenterId } : {}),
    ...(header.businessLineId ? { businessLineId: header.businessLineId } : {}),
    ...(header.projectId ? { projectId: header.projectId } : {}),
    condition: header.condition,
    ...(kind ? { receivedIn: receivedInBody(kind, header) } : {}),
    ...(kind === 'CASH' && header.cashTendered !== null && header.cashTendered !== undefined ? { cashTendered: header.cashTendered } : {}),
    ...(header.discount > 0 ? { discount: header.discount } : {}),
    ...(header.discount > 0 && header.discountCosignatureId ? { discountCosignatureId: header.discountCosignatureId } : {}),
    ...(notes ? { notes } : {}),
    ...(header.quoteId ? { quoteId: header.quoteId } : {}),
    ...(header.advanceApplications && header.advanceApplications.length > 0
      ? { advanceApplications: header.advanceApplications.map((item) => ({ advanceSaleId: item.advanceSaleId, amount: item.amount })) }
      : {}),
    lines: lines.map((line) => {
      const description = line.description.trim();
      return {
        productId: line.productId,
        ...(description ? { description } : {}),
        quantity: parseQuantity(line.quantity) ?? 0,
        unitPrice: line.unitPrice,
        ...(line.priceCosignatureId ? { priceCosignatureId: line.priceCosignatureId } : {})
      };
    })
  };
}

/**
 * Slice 14f stage 4 (UC-SAL-003 A18, BR-SAL-033): the body of a customer's advance: `kind` `ANTICIPO`, a cash sale (`CONTADO`) with
 * its one line `{ description, amount }` (IVA included), and none of what an advance refuses (a discount, a quote, applications).
 */
export function advanceSaleBody(header: SaleDraftHeader, line: { readonly description: string; readonly amount: number }): SaleRequest {
  const body = saleBody(
    { ...header, condition: 'CONTADO', discount: 0, discountCosignatureId: null, quoteId: null, advanceApplications: null },
    []
  );
  return { ...body, kind: 'ANTICIPO', lines: [{ description: line.description.trim(), amount: line.amount }] };
}

/** The card part's line as the server writes it (BR-POS-003, BR-POS-012). */
const CARD_DEBIT_DESCRIPTION = 'Cobro tarjeta pendiente de liquidación';
/** The applied advances' line as the server writes it (UC-SAL-003 A19 step 5). */
const ADVANCES_DEBIT_DESCRIPTION = 'Anticipos aplicados';

/** An account as the preview names it. */
export interface PreviewAccount {
  readonly id: string;
  readonly code: string;
  readonly name: string;
}

/**
 * One line of the sale entry's preview (UC-SAL-003 step 9). [description] is the one the posted line carries: a product's name on
 * a sales line, none on the debit and the IVA lines, as the supplier invoice's entry (parity P4, deliberate).
 */
export interface PreviewLine {
  readonly account: PreviewAccount | null;
  readonly description: string | null;
  readonly debit: number;
  readonly credit: number;
}

/**
 * The sale entry the sale will post (BR-SAL-014, UC-SAL-003 step 9): the debit of the total on the debit account, then a credit of
 * each line's base above 0 on that line's sales account, in line order, then the IVA credit when above 0. A line that cannot be read
 * is left out. The cost entry is not previewed: its value is the average cost the stock exit takes at posting (BR-SAL-015).
 */
export function previewEntry(
  lines: readonly { readonly name: string | null; readonly sales: PreviewAccount | null }[],
  totals: SaleTotals,
  accounts: {
    readonly debit: PreviewAccount | null;
    readonly vat: PreviewAccount | null;
    /** Slice 15b stage 3 (BR-POS-012, BR-SAL-014): a mixed sale's card part, line 2, on `CARD_RECEIVABLES`'s account. */
    readonly mixed?: { readonly parts: MixedParts; readonly card: PreviewAccount | null } | null;
    /** Slice 14f (A19 step 5): the applied base, debited to `CUSTOMER_ADVANCES`'s account after the money's lines. */
    readonly advances?: PreviewAccount | null;
  }
): PreviewLine[] {
  if (totals.lines.every((figure) => figure === null)) return [];
  const mixed = accounts.mixed;
  const preview: PreviewLine[] = mixed
    ? [
        { account: accounts.debit, description: null, debit: mixed.parts.cashAmount, credit: 0 },
        { account: mixed.card, description: CARD_DEBIT_DESCRIPTION, debit: mixed.parts.cardAmount, credit: 0 }
      ]
    : [{ account: accounts.debit, description: null, debit: totals.total, credit: 0 }];
  if (totals.advanceBase > 0) {
    preview.push({ account: accounts.advances ?? null, description: ADVANCES_DEBIT_DESCRIPTION, debit: totals.advanceBase, credit: 0 });
  }
  totals.lines.forEach((figure, index) => {
    // A19 step 5: each line's sales account credited its base plus its applied base.
    const credit = figure ? figure.base + (figure.advanceBase ?? 0) : 0;
    if (!figure || credit <= 0) return;
    preview.push({ account: lines[index]?.sales ?? null, description: lines[index]?.name ?? null, debit: 0, credit });
  });
  if (totals.vat > 0) preview.push({ account: accounts.vat, description: null, debit: 0, credit: totals.vat });
  return preview;
}

export type DimensionField = 'costCenterId' | 'businessLineId' | 'projectId';

/** An account's dimension flags (UC-COA-004), as the chart's answer carries them. */
export interface DimensionFlags {
  readonly requireCostCenter: boolean;
  readonly requireBusinessLine: boolean;
  readonly requireProject: boolean;
}

/**
 * The dimensions the sale must name for its entries to post (BR-JRN-013): every one an account of the postings requires. The server
 * fills none in (BR-DIM-002), so the page asks for them before sending; the ledger decides.
 */
export function requiredDimensions(accounts: readonly (DimensionFlags | null | undefined)[]): Set<DimensionField> {
  const required = new Set<DimensionField>();
  for (const account of accounts) {
    if (!account) continue;
    if (account.requireCostCenter) required.add('costCenterId');
    if (account.requireBusinessLine) required.add('businessLineId');
    if (account.requireProject) required.add('projectId');
  }
  return required;
}

/**
 * The accounts one line of the sale posts to that its item decides (slice 12b, BR-SAL-014, BR-SAL-015): its sales credit, and for a
 * good its cost debit and its inventory credit, with their dimension flags; [businessLine] when the item names one, which its lines
 * then carry instead of the sale's (BR-DIM-002 as revised).
 */
export interface ItemLineAccounts {
  readonly accounts: readonly (DimensionFlags | null | undefined)[];
  readonly businessLine: boolean;
}

/**
 * The dimensions the sale must name for its item lines to post (BR-JRN-013): every one an account of a line requires, except the
 * business line of a line whose item names its own, which that line carries.
 */
export function itemRequiredDimensions(lines: readonly ItemLineAccounts[]): Set<DimensionField> {
  const required = new Set<DimensionField>();
  for (const line of lines) {
    for (const field of requiredDimensions(line.accounts)) {
      if (field !== 'businessLineId' || !line.businessLine) required.add(field);
    }
  }
  return required;
}

/** A dimension value as a customer's or an account's answer names it. */
export interface DimensionChoice {
  readonly id: string;
  readonly active: boolean;
}

/**
 * UC-SAL-003 step 1 (the user's decision 2026-11-25, parity P3): the cost centre, business line and project the page proposes, each
 * the customer's default, else the sales account's default (the customer's own sales account or the SALES role's; UC-COA-004, as
 * the journal entry screen proposes them, BR-DIM-002). Only an active value the picker [offered] counts; null when neither gives
 * one, so a dimension an account requires is still asked for and never guessed.
 */
export function proposedDimensions(
  customer: {
    readonly costCenter?: DimensionChoice | null;
    readonly businessLine?: DimensionChoice | null;
    readonly project?: DimensionChoice | null;
  },
  account: {
    readonly defaultCostCenter?: DimensionChoice | null;
    readonly defaultBusinessLine?: DimensionChoice | null;
    readonly defaultProject?: DimensionChoice | null;
  } | null,
  offered: (field: DimensionField, id: string) => boolean
): Record<DimensionField, string | null> {
  const first = (field: DimensionField, ...candidates: (DimensionChoice | null | undefined)[]) =>
    candidates.find((value) => value && value.active && offered(field, value.id))?.id ?? null;
  return {
    costCenterId: first('costCenterId', customer.costCenter, account?.defaultCostCenter),
    businessLineId: first('businessLineId', customer.businessLine, account?.defaultBusinessLine),
    projectId: first('projectId', customer.project, account?.defaultProject)
  };
}

/**
 * The prototype's gate at "Facturar" (parity P5): an exempt customer whose exemption ended before [date] (ISO dates compare as
 * text). A warning only; the server refuses at the issue (UC-SAL-003 E8, BR-SAL-007).
 */
export function exemptionExpired(
  customer: { readonly vatExempt: boolean; readonly exemptionValidUntil?: string | null } | null,
  date: string
): boolean {
  return !!customer?.vatExempt && !!customer.exemptionValidUntil && customer.exemptionValidUntil < date;
}

/** The picker a ledger's dimension refusal names (`params.dimension` of `JRN_LINE_DIMENSION_*`). */
export function dimensionField(dimension: unknown): DimensionField | 'branchId' | null {
  switch (dimension) {
    case 'COST_CENTER':
      return 'costCenterId';
    case 'BUSINESS_LINE':
      return 'businessLineId';
    case 'PROJECT':
      return 'projectId';
    case 'BRANCH':
      return 'branchId';
    default:
      return null;
  }
}

/** A customer's available credit: its limit less its balance, never below 0 (UC-CLI-001 A3); null when the balance is not known. */
export function availableCredit(customer: {
  readonly creditEnabled: boolean;
  readonly creditLimit: number;
  readonly receivablesBalance?: number | null;
}): number | null {
  if (!customer.creditEnabled || customer.receivablesBalance === null || customer.receivablesBalance === undefined) return null;
  return Math.max(0, customer.creditLimit - customer.receivablesBalance);
}

/**
 * UC-SAL-002 step 5, UC-SAL-004: "Anular venta" is offered while the sale is certified and today is on or before its cancellation
 * deadline (`voidableUntil`); the API decides.
 */
export function voidable(sale: Pick<SaleResponse, 'status' | 'felStatus' | 'voidableUntil'>, today: string): boolean {
  return sale.status === 'EMITIDA' && sale.felStatus === 'CERTIFICADO' && !!sale.voidableUntil && today <= sale.voidableUntil;
}

/**
 * V344:R-74a (BR-POS-005, UC-SAL-004 A6): the sales `sale.void_till` covers: to the consumer final, on cash terms, received whole in
 * Caja (not by card, mixed or at a bank) and counted in a cash session still open.
 */
export function coveredByTill(sale: Pick<SaleResponse, 'condition' | 'receiver' | 'receivedIn' | 'cashSession'>): boolean {
  return (
    sale.condition === 'CONTADO' &&
    sale.receiver.idKind === 'CF' &&
    sale.receivedIn?.kind === 'CASH' &&
    sale.cashSession?.status === 'ABIERTA'
  );
}

/** Who looks at the sale, for "Anular venta": the permissions that void and the person's id (BR-APR-007). */
export interface Voider {
  /** `sale.void`: any sale within its term. */
  readonly all: boolean;
  /** `sale.void_till`: only the sales `coveredByTill` names. */
  readonly till: boolean;
  readonly userId: string | null;
}

/**
 * "Anular venta" on the sale's page (V344 N-110): `none` shows no button, `ready` offers it, and the rest show it disabled with one
 * reason, the most final first: `voiding` (a cancellation waits for the certifier), `window` (past `voidableUntil`), `issuer`
 * (BR-APR-007, UC-SAL-004 E15), `uncertified`, `notes` (E20), then `withheld` and `abono` (E6). The API decides.
 */
export type VoidOffer = 'none' | 'ready' | 'voiding' | 'window' | 'issuer' | 'uncertified' | 'notes' | 'withheld' | 'abono';

/**
 * `none` without the permission that reaches the sale, on an annulled one (its state says it) and on a sale to the consumer final
 * past its term (its own text says it, V344:R-74). [notesStanding] is whether a note stands on the sale (`standingNoteNumbers`).
 */
export function voidOffer(
  sale: Pick<
    SaleResponse,
    'status' | 'felStatus' | 'voidableUntil' | 'condition' | 'receiver' | 'receivedIn' | 'cashSession' | 'createdBy' | 'voidBlockedBy'
  >,
  voider: Voider,
  today: string,
  notesStanding: boolean
): VoidOffer {
  if (sale.status !== 'EMITIDA' || !(voider.all || (voider.till && coveredByTill(sale)))) return 'none';
  if (sale.felStatus === 'ANULACION_PENDIENTE') return 'voiding';
  // The term is the server's `voidableUntil`, sent only for a certified sale: the web computes none.
  if (sale.voidableUntil && today > sale.voidableUntil) return sale.receiver.idKind === 'CF' ? 'none' : 'window';
  if (voider.userId !== null && sale.createdBy === voider.userId) return 'issuer';
  if (sale.felStatus !== 'CERTIFICADO') return 'uncertified';
  if (!voidable(sale, today)) return 'none';
  if (notesStanding) return 'notes';
  if (sale.voidBlockedBy === 'VAT_WITHHELD') return 'withheld';
  return sale.voidBlockedBy === 'ABONO' ? 'abono' : 'ready';
}

/**
 * BR-SAL-050, UC-SAL-009 A9: a voided sale that owes again (its money was refunded and the customer's cheque then returned).
 */
export function owesAgain(sale: Pick<SaleResponse, 'status' | 'felStatus' | 'condition' | 'balance'>): boolean {
  return sale.status === 'ANULADA' && sale.felStatus === 'ANULADO' && sale.condition === 'CREDITO' && sale.balance > 0;
}

/** "Pagada" (UC-SAL-001, UC-SAL-002, 7b-2): a live credit sale collected in full; no stored status (BR-SAL-017). */
export function isPaid(sale: Pick<SaleResponse, 'status' | 'condition' | 'balance'>): boolean {
  return sale.status === 'EMITIDA' && sale.condition === 'CREDITO' && sale.balance === 0;
}

/**
 * "Pagada" on the sale's page and in "Facturas de venta": its balance is 0 and its collections cover its total. A sale a credit
 * note or an abono brought to 0 was not paid. `voidWouldOwe` is what the posted receipts apply to a live, certified credit sale; with
 * none sent, `isPaid`.
 */
export function paidByCollections(sale: Pick<SaleResponse, 'status' | 'condition' | 'balance' | 'total' | 'voidWouldOwe'>): boolean {
  const collected = sale.voidWouldOwe;
  return isPaid(sale) && (collected === null || collected === undefined || collected >= sale.total);
}

/** What lowered a credit sale's balance. */
export type BalanceCut = 'RECEIPTS' | 'CREDIT_NOTES' | 'ABONOS';

/**
 * What the sale's page says lowered the balance of a live credit sale below its total (BR-SAL-017, BR-SAL-050): only what the
 * answers show. Receipts from `voidWouldOwe` or the receipts listed, credit notes from the sale's notes, an abono from
 * `voidBlockedBy` (an IVA withholding hides it). Never split by amount.
 */
export function balanceCuts(
  sale: Pick<SaleResponse, 'status' | 'condition' | 'balance' | 'total' | 'voidWouldOwe' | 'voidBlockedBy' | 'receipts'>,
  notes: readonly Pick<SaleNoteResponse, 'type' | 'status'>[]
): BalanceCut[] {
  if (sale.status !== 'EMITIDA' || sale.condition !== 'CREDITO' || sale.balance >= sale.total) return [];
  const cuts: BalanceCut[] = [];
  const collected = sale.voidWouldOwe ?? 0;
  if (collected > 0 || (sale.receipts ?? []).some((receipt) => receipt.status === 'CONTABILIZADO')) cuts.push('RECEIPTS');
  // Collections that cover the total left a credit note nothing to lower: it is owed to the customer (BR-SAL-050).
  if (collected < sale.total && notes.some((note) => note.type === 'NCV' && note.status === 'AUTORIZADA')) cuts.push('CREDIT_NOTES');
  if (sale.voidBlockedBy === 'ABONO') cuts.push('ABONOS');
  return cuts;
}

/**
 * UC-SAL-002 (7b-2): "Registrar cobro" for a certified credit sale with a balance, or a voided one that owes again, for who holds
 * `receipt.create`; the API decides.
 */
export function collectable(sale: Pick<SaleResponse, 'status' | 'felStatus' | 'condition' | 'balance'>): boolean {
  if (owesAgain(sale)) return true;
  return sale.status === 'EMITIDA' && sale.felStatus === 'CERTIFICADO' && sale.condition === 'CREDITO' && sale.balance > 0;
}

/** The DTE's series and number, or null before the certifier authorised it. */
export function dteOf(sale: Pick<SaleResponse, 'fel'>): string | null {
  return sale.fel.series && sale.fel.number ? `${sale.fel.series}-${sale.fel.number}` : null;
}

/** The list's state as the URL holds it (`?fel=&estado=&condicion=&cliente=&saldo=si|no&sucursal=&desde=&hasta=&q=&orden=&pagina=`). */
export interface SaleListUrl {
  readonly fel?: string;
  readonly estado?: string;
  readonly condicion?: string;
  readonly cliente?: string;
  readonly saldo?: string;
  readonly sucursal?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /sales`. */
export interface SaleQuery {
  felStatus?: FelStatus[];
  status?: SaleStatus[];
  condition?: SaleCondition;
  customerId?: string;
  open?: boolean;
  branchId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

/** 7b-2: "Con saldo" (`si`: a live credit sale with a balance), "Sin saldo" (`no`), or no filter (UC-SAL-001 A2). */
export function openFilterOf(saldo: string | undefined): boolean | null {
  return saldo === 'si' ? true : saldo === 'no' ? false : null;
}

export function felFilterOf(fel: string | undefined): FelStatus[] {
  const asked = new Set((fel ?? '').split(','));
  return FEL_STATUSES.filter((status) => asked.has(status));
}

export function statusFilterOf(estado: string | undefined): SaleStatus | null {
  return (SALE_STATUSES as readonly string[]).includes(estado ?? '') ? (estado as SaleStatus) : null;
}

export function conditionFilterOf(condicion: string | undefined): SaleCondition | null {
  return (CONDITIONS as readonly string[]).includes(condicion ?? '') ? (condicion as SaleCondition) : null;
}

export function idFilterOf(id: string | undefined): string | null {
  return id && UUID.test(id) ? id : null;
}

/** UC-SAL-013 (slice 12d): the kinds of a price change, its sortable fields and its default order (newest sale first). */
export const PRICE_CHANGE_KINDS = ['LINE_PRICE', 'DISCOUNT'] as const;
export type PriceChangeKind = (typeof PRICE_CHANGE_KINDS)[number];
export const PRICE_CHANGE_SORTS = ['-saleDate', 'saleDate', '-number', 'number'] as const;
export const DEFAULT_PRICE_CHANGE_SORT = '-saleDate';

/** The URL's kind (`?tipo=`) when it is one, else null. */
export function priceChangeKindOf(tipo: string | undefined): PriceChangeKind | null {
  return (PRICE_CHANGE_KINDS as readonly string[]).includes(tipo ?? '') ? (tipo as PriceChangeKind) : null;
}

/** The URL's order (`?orden=`) when the API sorts by it, else the default. */
export function priceChangeSortOf(orden: string | undefined): string {
  return (PRICE_CHANGE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_PRICE_CHANGE_SORT;
}

/** A complete, real ISO date, or null. */
export function dateFilterOf(text: string | undefined): string | null {
  const match = text?.match(ISO);
  if (!match) return null;
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day ? text! : null;
}

/** The search: trimmed, at most 50 characters (UC-SAL-001 E2), or null. */
export function searchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, SALE_SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function saleSortOf(orden: string | undefined): string {
  return (SALE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_SALE_SORT;
}

export function pageOf(pagina: string | undefined): number {
  const page = Number(pagina);
  return Number.isInteger(page) && page > 1 ? page : 1;
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it). */
export function saleListQuery(url: SaleListUrl, size: number): SaleQuery {
  const fel = felFilterOf(url.fel);
  const status = statusFilterOf(url.estado);
  const condition = conditionFilterOf(url.condicion);
  const customer = idFilterOf(url.cliente);
  const open = openFilterOf(url.saldo);
  const branch = idFilterOf(url.sucursal);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = searchOf(url.q);
  return {
    ...(fel.length > 0 ? { felStatus: fel } : {}),
    ...(status ? { status: [status] } : {}),
    ...(condition ? { condition } : {}),
    ...(customer ? { customerId: customer } : {}),
    ...(open !== null ? { open } : {}),
    ...(branch ? { branchId: branch } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-SAL-001 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: saleSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/** An API field path (`lines[2].quantity`, `receivedIn.bankAccountId`) as the line it names (0-based) and the field. */
export function fieldPath(path: string): { line: number | null; field: string } {
  const match = path.match(/^lines\[(\d+)\](?:\.(.+))?$/);
  if (match) return { line: Number(match[1]), field: match[2] ?? '' };
  return { line: null, field: path.split('.')[0] };
}

/** The customers the counter offers (BR-CLI-013, V231's till): every active one but an `INSTITUCIONAL`, invoiced on "Nueva factura". */
export function counterCustomers<T extends { readonly segment: string }>(customers: readonly T[]): T[] {
  return customers.filter((customer) => customer.segment !== 'INSTITUCIONAL');
}

/** T-AR (BR-SAL-004 as revised): the counter offers "Crédito" to an active associate (`SOCIO`) with credit enabled only. */
export function counterCreditAllowed(
  customer: { readonly segment: string; readonly creditEnabled: boolean; readonly status: string } | null
): boolean {
  return customer !== null && customer.segment === 'SOCIO' && customer.creditEnabled && customer.status === 'ACTIVO';
}

/** UC-SAL-003 step 4: the receiver the server freezes on the sale, the consumer final as "CF", else the customer's NIT or CUI. */
export type Receiver = { readonly kind: 'CF' } | { readonly kind: 'NIT' | 'CUI'; readonly name: string; readonly number: string };

export function receiverOf(
  customer: { readonly finalConsumer: boolean; readonly idKind: 'NIT' | 'CUI'; readonly nit: string; readonly legalName: string } | null
): Receiver | null {
  if (customer === null) return null;
  return customer.finalConsumer ? { kind: 'CF' } : { kind: customer.idKind, name: customer.legalName, number: customer.nit };
}

/**
 * The counter's one notice for a sale to the consumer final (UC-SAL-003 E9 and A11): `limit` from the limit on (BR-TAX-004, the
 * server refuses a total at the limit too), said from the ticket on; below it `hint`, once the payment is open. Never both.
 */
export function finalConsumerNotice(finalConsumer: boolean, total: number, paying: boolean): 'hint' | 'limit' | null {
  if (!finalConsumer) return null;
  if (total >= FINAL_CONSUMER_LIMIT) return 'limit';
  return paying ? 'hint' : null;
}

/** UC-SAL-002: whether the sale's page lists its refunds (UC-SAL-060): only a credit sale is refunded (BR-SAL-051). */
export const listsRefunds = (sale: Pick<SaleResponse, 'condition'>, canRead: boolean): boolean => canRead && sale.condition === 'CREDITO';
