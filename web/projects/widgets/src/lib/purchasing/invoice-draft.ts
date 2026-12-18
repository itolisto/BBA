import type {
  AccountResponse,
  OpenOrderView,
  PurchaseOrderLineRequest,
  SupplierInvoiceLineRequest,
  SupplierInvoiceRequest,
  SupplierResponse
} from '@bba/api';
import { BASE_PACK, type Pack } from './purchase-choices';
import { type ComboOption, parseQuantity, quantityText } from '@bba/ui';

/**
 * The draft of a supplier invoice (UC-PAY-003) as the invoice form fills it: its limits, the IVA split, the body, the order's lines,
 * the accounts a line may name and the entry's preview. Pure functions, shared by purchasing's "Registrar factura" and the record
 * of a received DTE (UC-INT-004) through the invoice form widget.
 */

export type InvoiceLineKind = SupplierInvoiceLineRequest['kind'];
export type InvoiceDteType = SupplierInvoiceRequest['dteType'];

/**
 * BR-PAY-009 (slice 11a-1): the DTE types an invoice records, the regular invoice first (the form's default); since slice 14b stage 2
 * `NOFEL`, a non-FEL document typed with its support (BR-PAY-041).
 */
export const DTE_TYPES: readonly InvoiceDteType[] = ['FACT', 'FCAM', 'FPEQ', 'NOFEL'];

/** BR-PAY-041: a non-FEL document's support, a PDF or an image of up to 10 MB (the API checks again and reads it back). */
export const SUPPORT_TYPES = ['application/pdf', 'image/jpeg', 'image/png', 'image/webp'] as const;
export const SUPPORT_EXTENSIONS = ['.pdf', '.jpg', '.jpeg', '.png', '.webp'] as const;
export const SUPPORT_MAX = 10_000_000;

export function supportTypeAllowed(type: string): boolean {
  return (SUPPORT_TYPES as readonly string[]).includes(type);
}

/** BR-PAY-008, BR-PAY-041: the documents that give no IVA credit, whatever the supplier's regime. */
export function noVatCredit(type: string | null): boolean {
  return type === 'FPEQ' || type === 'NOFEL';
}

/**
 * The type the form preselects for a supplier (Claude's choice, UseCase-PAY.md, "What slice 11a-1 adds"): a small taxpayer's invoice
 * for a `PEQUENO` supplier, a regular invoice otherwise; the user may change it.
 */
export function defaultDteType(supplier: Pick<SupplierResponse, 'vatRegime'> | null): InvoiceDteType {
  return supplier?.vatRegime === 'PEQUENO' ? 'FPEQ' : 'FACT';
}
export type LineKind = PurchaseOrderLineRequest['kind'];

/** BR-PUR-006: the three kinds of line, the inventory one first (the form's default). */
export const LINE_KINDS: readonly LineKind[] = ['INVENTARIO', 'ACTIVO_FIJO', 'GASTO'];
/** The limits of a line (UC-PUR-003, UC-PAY-003 E2). */
export const MAX_LINE_QUANTITY = 1_000_000_000;
export const MAX_UNIT_PRICE = 1_000_000_000_000;

/** The limits of the record's body (UC-PAY-003 E2). */
export const MAX_INVOICE_LINES = 50;
export const DTE_LENGTH = 20;
export const INVOICE_NOTES_LENGTH = 500;
export const INVOICE_DESCRIPTION_LENGTH = 200;
/** No IVA rate is on record before it, so no invoice is dated before it (UC-PAY-003 E2). */
export const FIRST_INVOICE_DATE = '2026-01-01';

/** A DTE's series or number: letters, digits and dashes (UC-PAY-003 E2). */
export const DTE_PATTERN = /^[A-Za-z0-9-]+$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * A line's amount in cents (BR-PUR-006): quantity in thousandths times the unit price in cents, over 1000, rounded half up once.
 * BigInt, because the limits reach 10^21, past the integers a double holds exactly.
 */
export function lineAmount(quantity: number, unitPrice: number): number {
  return Number((BigInt(quantity) * BigInt(unitPrice) + 500n) / 1000n);
}

/** A field error's path split into the line it names (0-based) and the field, or the header field alone. */
export function fieldPath(path: string): { line: number | null; field: string } {
  const match = /^lines\[(\d+)\](?:\.(\w+))?$/.exec(path);
  if (match) return { line: Number(match[1]), field: match[2] ?? '' };
  return { line: null, field: path };
}

/**
 * The IVA rate in basis points by the date it starts (BR-TAX-001), newest last. The server reads it from `tax.api.TaxRates`, which
 * has no endpoint; the page keeps the same dated list to show the split before posting, and the answer is the server's.
 */
export const VAT_RATES: readonly { readonly from: string; readonly rate: number }[] = [{ from: FIRST_INVOICE_DATE, rate: 1200 }];

/** The IVA rate in force on an ISO date, or null before the first one. */
export function vatRateOn(date: string): number | null {
  let rate: number | null = null;
  for (const entry of VAT_RATES) if (date >= entry.from) rate = entry.rate;
  return rate;
}

/**
 * A line's split (BR-PAY-008): with IVA credit, base = amount × 10 000 / (10 000 + rate) rounded half up and IVA the rest; without
 * it the whole amount is the base. BigInt, as the amounts reach 10^12 cents.
 */
export function splitAmount(amount: number, vatCredit: boolean, rate: number): { base: number; vat: number } {
  if (!vatCredit) return { base: amount, vat: 0 };
  const divisor = BigInt(10_000 + rate);
  const base = Number((BigInt(amount) * 20_000n + divisor) / (2n * divisor));
  return { base, vat: amount - base };
}

/** One line of the record page as the user fills it: the quantity as typed, the price in cents. */
export interface InvoiceDraftLine {
  readonly kind: InvoiceLineKind;
  /** The order line it bills (UC-PAY-003 A1), null on a direct invoice. */
  readonly orderLineNo: number | null;
  readonly productId: string | null;
  readonly description: string;
  readonly accountId: string | null;
  /** In the presentation of its card (BR-PUR-008), else in the base unit when `inBaseUnit`. */
  readonly quantity: string;
  /** Per presentation, IVA included. */
  readonly unitPrice: number | null;
  /** An inventory line in single units instead of its card's presentation (BR-PUR-008, the 12c list's decision 2). */
  readonly inBaseUnit?: boolean;
}

export interface LineFigures {
  readonly amount: number;
  readonly base: number;
  readonly vat: number;
}

/** A line's amount, base and IVA once its quantity and price can be read, else null. */
export function draftLineFigures(
  line: Pick<InvoiceDraftLine, 'quantity' | 'unitPrice'>,
  vatCredit: boolean,
  rate: number | null
): LineFigures | null {
  const quantity = parseQuantity(line.quantity);
  if (quantity === null || quantity < 1 || line.unitPrice === null || line.unitPrice < 1) return null;
  const amount = lineAmount(quantity, line.unitPrice);
  const split = splitAmount(amount, vatCredit && rate !== null, rate ?? 0);
  return { amount, ...split };
}

/** The totals the page shows: the sums of the lines that can be read. */
export function draftInvoiceTotals(
  lines: readonly Pick<InvoiceDraftLine, 'quantity' | 'unitPrice'>[],
  vatCredit: boolean,
  rate: number | null
): { lines: (LineFigures | null)[]; base: number; vat: number; total: number } {
  const figures = lines.map((line) => draftLineFigures(line, vatCredit, rate));
  const sum = (pick: (figure: LineFigures) => number) => figures.reduce((total, figure) => total + (figure ? pick(figure) : 0), 0);
  return { lines: figures, base: sum((f) => f.base), vat: sum((f) => f.vat), total: sum((f) => f.amount) };
}

/** The header of the record page, named like the API's fields. */
export interface InvoiceDraftHeader {
  readonly supplierId: string;
  readonly dteType: InvoiceDteType;
  readonly dteSeries: string;
  readonly dteNumber: string;
  readonly dteAuthorization: string;
  readonly invoiceDate: string;
  readonly branchId: string;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
  readonly purchaseOrderId: string | null;
  readonly vatCredit: boolean;
  readonly notes: string;
  /** Cents: the DTE's IDP, outside the lines and the IVA base (BR-TAX-030, slice 17-rest stage 5); 0 or null when none. */
  readonly idp?: number | null;
  /** BR-PAY-041 (slice 14b stage 2): a NOFEL document's confirmed support; sent only with NOFEL. */
  readonly supportFileId?: string | null;
  /** BR-PAY-032 (slice 14c-1): the supplier's paid advance the invoice applies, min(total, its balance). */
  readonly advanceId?: string | null;
  /** N-13 a (slice 14c-1): the invoice applies none of the supplier's open advances on purpose (UC-PAY-003 E24). */
  readonly independentOfAdvance?: boolean;
}

/**
 * The body of UC-PAY-003: texts trimmed, an empty optional left out; an inventory line sends its product, the others their
 * description and account; an order's lines send their order line, a direct invoice none (`UNKNOWN_FIELD` otherwise).
 */
export function invoiceBody(header: InvoiceDraftHeader, lines: readonly InvoiceDraftLine[]): SupplierInvoiceRequest {
  const nonFel = header.dteType === 'NOFEL';
  // A non-FEL document has no authorisation and cites its support (BR-PAY-041); a DTE never cites one.
  const authorization = nonFel ? '' : header.dteAuthorization.trim();
  const notes = header.notes.trim();
  return {
    supplierId: header.supplierId,
    dteType: header.dteType,
    dteSeries: header.dteSeries.trim(),
    dteNumber: header.dteNumber.trim(),
    ...(authorization ? { dteAuthorization: authorization } : {}),
    invoiceDate: header.invoiceDate,
    branchId: header.branchId,
    ...(header.costCenterId ? { costCenterId: header.costCenterId } : {}),
    ...(header.businessLineId ? { businessLineId: header.businessLineId } : {}),
    ...(header.projectId ? { projectId: header.projectId } : {}),
    ...(header.purchaseOrderId ? { purchaseOrderId: header.purchaseOrderId } : {}),
    vatCredit: header.vatCredit,
    ...(notes ? { notes } : {}),
    ...(header.idp ? { idp: header.idp } : {}),
    ...(nonFel && header.supportFileId ? { supportFileId: header.supportFileId } : {}),
    // UC-PAY-003 E2: an advance and "independiente" never go together; the advance wins.
    ...(header.advanceId ? { advanceId: header.advanceId } : header.independentOfAdvance ? { independentOfAdvance: true } : {}),
    lines: lines.map((line) => {
      const inventory = line.kind === 'INVENTARIO';
      const description = line.description.trim();
      return {
        kind: line.kind,
        ...(header.purchaseOrderId && line.orderLineNo !== null ? { orderLineNo: line.orderLineNo } : {}),
        ...(inventory && line.productId ? { productId: line.productId } : {}),
        ...(!inventory && description ? { description } : {}),
        ...(!inventory && line.accountId ? { accountId: line.accountId } : {}),
        quantity: parseQuantity(line.quantity) ?? 0,
        unitPrice: line.unitPrice ?? 0,
        ...(inventory && line.inBaseUnit ? { inBaseUnit: true } : {})
      };
    })
  };
}

/** An authorisation number that is not a UUID is refused by the API (`INVALID_FORMAT`); an empty one is left out. */
export function authorizationValid(text: string): boolean {
  const value = text.trim();
  return value === '' || UUID.test(value);
}

/**
 * What an order line's pending quantity fills on an invoice line (BR-PUR-008): the pending is in base units and the order's price per
 * the order line's presentation; the invoice line is in its card's presentation [card] when the pending is a whole number of them,
 * else in single units (`inBaseUnit` when the card is not already Unidad); the price is the order's, per the line's presentation,
 * rounded half up to the cent when the presentations differ.
 */
export function fromPending(
  pending: number,
  orderPrice: number,
  orderFactor: number,
  card: Pack
): { quantity: number; unitPrice: number; inBaseUnit: boolean } {
  const whole = pending % (card.factor * 1000) === 0;
  const factor = whole ? card.factor : 1;
  const price =
    factor === orderFactor
      ? orderPrice
      : Number((BigInt(orderPrice) * BigInt(factor) * 2n + BigInt(orderFactor)) / (2n * BigInt(orderFactor)));
  return { quantity: pending / factor, unitPrice: price, inBaseUnit: !whole && card.factor > 1 };
}

/**
 * The lines an order fills on the record page (UC-PAY-003 A1): one per order line with a pending quantity, at its price; an inventory
 * line in its product's presentation from [packs] (the card's now, BR-PUR-008; the order line's when the card is not known).
 */
export function orderLines(
  order: OpenOrderView,
  defaultAccountId: string | null,
  packs: ReadonlyMap<string, Pack> = new Map()
): InvoiceDraftLine[] {
  return order.lines.map((line) => {
    const card =
      line.kind === 'INVENTARIO'
        ? (packs.get(line.product?.id ?? '') ?? { presentation: line.presentation, factor: line.factor })
        : BASE_PACK;
    const filled = fromPending(line.pendingQuantity, line.unitPrice, line.factor, card);
    return {
      kind: line.kind,
      orderLineNo: line.lineNo,
      productId: line.product?.id ?? null,
      description: line.description ?? '',
      // UC-PUR-010 (B3): a `GASTO` or `ACTIVO_FIJO` line proposes the account the order line names, else the supplier's.
      accountId: line.kind === 'INVENTARIO' ? null : (line.account?.id ?? defaultAccountId),
      quantity: quantityText(filled.quantity),
      unitPrice: filled.unitPrice,
      inBaseUnit: filled.inBaseUnit
    };
  });
}

/** The system accounts the posting and the picker need, by role, as `{ id, code, name }`. */
export interface RoleAccount {
  readonly id: string;
  readonly code: string;
  readonly name: string;
}

/**
 * The accounts an asset or expense line may name (BR-PAY-009, UC-PAY-003 E3 "Web"): active posting accounts, leaving out every
 * account a system role names, the accounts beside the receivables, payables and inventory roles' (their group), and the bank
 * accounts' ledger accounts the user can see. The API checks the rest.
 */
export function lineAccountOptions(
  accounts: readonly AccountResponse[],
  roleAccountIds: ReadonlySet<string>,
  subledgerAccountIds: ReadonlySet<string>,
  bankLedgerIds: ReadonlySet<string>
): ComboOption[] {
  const groups = new Set(
    accounts.filter((account) => subledgerAccountIds.has(account.id) && account.parentId).map((account) => account.parentId!)
  );
  return accounts
    .filter(
      (account) =>
        account.role === 'POSTING' &&
        account.status === 'ACTIVE' &&
        !roleAccountIds.has(account.id) &&
        !bankLedgerIds.has(account.id) &&
        !(account.parentId && groups.has(account.parentId))
    )
    .map((account) => ({ value: account.id, code: account.code, label: account.name }));
}

/** One line of the entry's preview (UC-PAY-003 step 1). */
export interface PreviewLine {
  readonly account: RoleAccount | null;
  /** Translation key and params of the line's text when it is not the invoice line's own description. */
  readonly text: { readonly key: string; readonly params: Record<string, unknown> } | null;
  readonly description: string | null;
  readonly debit: number;
  readonly credit: number;
}

/**
 * The entry the invoice will post (BR-PAY-012): one debit per invoice line of its base (an inventory line on its product's inventory
 * account when [account] names it, since slice 12b, else the `INVENTORY` role's), the IDP's debit on the `FUEL_IDP` role's account
 * when [idp] is above 0 (BR-TAX-030, slice 17-rest stage 5), the IVA debit (the supplier's IVA account or the `VAT_CREDIT` role's)
 * when above 0, and the credit of the total (the supplier's payables account or the `SUPPLIERS` role's). A line that cannot be read
 * yet is left out.
 */
export function previewEntry(
  lines: readonly { readonly kind: InvoiceLineKind; readonly description: string | null; readonly account: RoleAccount | null }[],
  figures: readonly (LineFigures | null)[],
  accounts: {
    readonly inventory: RoleAccount | null;
    readonly vat: RoleAccount | null;
    readonly payables: RoleAccount | null;
    readonly idp?: RoleAccount | null;
  },
  idp = 0,
  advance: InvoiceAdvanceDraft | null = null
): PreviewLine[] {
  const preview: PreviewLine[] = [];
  let vat = 0;
  let total = idp;
  lines.forEach((line, index) => {
    const figure = figures[index];
    if (!figure) return;
    vat += figure.vat;
    total += figure.amount;
    preview.push({
      account: line.kind === 'INVENTARIO' ? (line.account ?? accounts.inventory) : line.account,
      text: null,
      description: line.description,
      debit: figure.base,
      credit: 0
    });
  });
  if (preview.length === 0) return preview;
  if (idp > 0)
    preview.push({
      account: accounts.idp ?? null,
      text: { key: 'widgets.invoiceForm.preview.idp', params: {} },
      description: null,
      debit: idp,
      credit: 0
    });
  if (vat > 0)
    preview.push({
      account: accounts.vat,
      text: { key: 'widgets.invoiceForm.preview.vat', params: {} },
      description: null,
      debit: vat,
      credit: 0
    });
  // BR-PAY-032 (slice 14c-1): an applied advance takes min(total, balance) off the payables, credited to its own account; no
  // payables line when it pays the whole. The ISR withheld at the application (BR-PAY-046) is the server's; the note says so.
  const applied = advance ? advanceApplied(total, advance.balance) : 0;
  if (total - applied > 0)
    preview.push({
      account: accounts.payables,
      text: { key: 'widgets.invoiceForm.preview.payables', params: {} },
      description: null,
      debit: 0,
      credit: total - applied
    });
  if (advance && applied > 0)
    preview.push({
      account: advance.account,
      text: { key: 'widgets.invoiceForm.preview.advance', params: { number: advance.number } },
      description: null,
      debit: 0,
      credit: applied
    });
  return preview;
}

/** The advance an invoice applies, as the form shows it: its number, open balance (cents) and the account it lives on. */
export interface InvoiceAdvanceDraft {
  readonly number: string;
  readonly balance: number;
  readonly account: RoleAccount | null;
}

/** BR-PAY-032 (R-4 b): what an applied advance pays of the invoice, the lesser of its total and the advance's balance. */
export function advanceApplied(total: number, balance: number): number {
  return Math.max(0, Math.min(total, balance));
}

/** Why an open advance cannot be applied to the invoice as it stands (UC-PAY-003 E25), or null when it can. */
export type AdvanceBar = 'BRANCH' | 'ORDER' | 'DATE';

export function advanceBar(
  advance: { readonly branchId: string; readonly orderId: string | null; readonly advanceDate: string },
  invoice: { readonly branchId: string | null; readonly orderId: string | null; readonly invoiceDate: string }
): AdvanceBar | null {
  if (invoice.branchId !== null && advance.branchId !== invoice.branchId) return 'BRANCH';
  if (advance.orderId !== null && advance.orderId !== invoice.orderId) return 'ORDER';
  if (/^\d{4}-\d{2}-\d{2}$/.test(invoice.invoiceDate) && invoice.invoiceDate < advance.advanceDate) return 'DATE';
  return null;
}

/** Whether the supplier may give IVA credit (BR-PAY-008): only the `GENERAL_12` regime. */
export function vatCreditAllowed(supplier: Pick<SupplierResponse, 'vatRegime'> | null): boolean {
  return supplier?.vatRegime === 'GENERAL_12';
}
