import type {
  AccountResponse,
  OpenOrderView,
  PayablesResponse,
  SupplierInvoiceLineRequest,
  SupplierInvoiceRequest,
  SupplierInvoiceResponse,
  SupplierResponse
} from '@bba/api';
import { type ComboOption, type StatusTone, parseQuantity, quantityText } from '@bba/ui';
import { dateFilterOf, idFilterOf, lineAmount, orderPageOf } from './order-rules';

export type InvoiceStatus = SupplierInvoiceResponse['status'];
export type InvoiceLineKind = SupplierInvoiceLineRequest['kind'];

/** UC-PAY-001: the two statuses, in the order of the list's chips. */
export const INVOICE_STATUSES: readonly InvoiceStatus[] = ['CONTABILIZADA', 'ANULADA'];

/** The status tones of components.md, "Status tone table". */
export const INVOICE_TONE: Readonly<Record<InvoiceStatus, StatusTone>> = {
  CONTABILIZADA: 'success',
  ANULADA: 'neutral'
};

/** UC-PAY-001: the sortable fields; invoice date descending by default. */
export const INVOICE_SORTS = ['-invoiceDate', 'invoiceDate', '-number', 'number', '-total', 'total', '-dueDate', 'dueDate'] as const;
export const DEFAULT_INVOICE_SORT = '-invoiceDate';

/** The limits of the record's body (UC-PAY-003 E2) and of a void's reason (UC-PAY-004). */
export const MAX_INVOICE_LINES = 50;
export const DTE_LENGTH = 20;
export const INVOICE_NOTES_LENGTH = 500;
export const INVOICE_DESCRIPTION_LENGTH = 200;
export const VOID_REASON_LENGTH = 500;
export const INVOICE_SEARCH_LENGTH = 50;
/** No IVA rate is on record before it, so no invoice is dated before it (UC-PAY-003 E2). */
export const FIRST_INVOICE_DATE = '2026-01-01';

/** A DTE's series or number: letters, digits and dashes (UC-PAY-003 E2). */
export const DTE_PATTERN = /^[A-Za-z0-9-]+$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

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

/** The list's state as the URL holds it (`?estado=&proveedor=&oc=&saldo=si|no&desde=&hasta=&q=&orden=&pagina=`). */
export interface InvoiceListUrl {
  readonly estado?: string;
  readonly proveedor?: string;
  readonly oc?: string;
  readonly saldo?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /supplier-invoices`. */
export interface InvoiceQuery {
  status?: InvoiceStatus[];
  supplierId?: string;
  purchaseOrderId?: string;
  open?: boolean;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function invoiceStatusFilterOf(estado: string | undefined): InvoiceStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return INVOICE_STATUSES.filter((status) => asked.has(status));
}

/** "Con saldo" (`si`), "Sin saldo" (`no`), or no filter. */
export function openFilterOf(saldo: string | undefined): boolean | null {
  return saldo === 'si' ? true : saldo === 'no' ? false : null;
}

/** The number search (the CMP number or the DTE number): trimmed, at most 50 characters (UC-PAY-001 E2), or null. */
export function invoiceSearchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, INVOICE_SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function invoiceSortOf(orden: string | undefined): string {
  return (INVOICE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_INVOICE_SORT;
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it). */
export function invoiceListQuery(url: InvoiceListUrl, size: number): InvoiceQuery {
  const status = invoiceStatusFilterOf(url.estado);
  const supplier = idFilterOf(url.proveedor);
  const order = idFilterOf(url.oc);
  const open = openFilterOf(url.saldo);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = invoiceSearchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    ...(order ? { purchaseOrderId: order } : {}),
    ...(open !== null ? { open } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-PAY-001 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: invoiceSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** One line of the record page as the user fills it: the quantity as typed, the price in cents. */
export interface InvoiceDraftLine {
  readonly kind: InvoiceLineKind;
  /** The order line it bills (UC-PAY-003 A1), null on a direct invoice. */
  readonly orderLineNo: number | null;
  readonly productId: string | null;
  readonly description: string;
  readonly accountId: string | null;
  readonly quantity: string;
  readonly unitPrice: number | null;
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
}

/**
 * The body of UC-PAY-003: texts trimmed, an empty optional left out; an inventory line sends its product, the others their
 * description and account; an order's lines send their order line, a direct invoice none (`UNKNOWN_FIELD` otherwise).
 */
export function invoiceBody(header: InvoiceDraftHeader, lines: readonly InvoiceDraftLine[]): SupplierInvoiceRequest {
  const authorization = header.dteAuthorization.trim();
  const notes = header.notes.trim();
  return {
    supplierId: header.supplierId,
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
        unitPrice: line.unitPrice ?? 0
      };
    })
  };
}

/** An authorisation number that is not a UUID is refused by the API (`INVALID_FORMAT`); an empty one is left out. */
export function authorizationValid(text: string): boolean {
  const value = text.trim();
  return value === '' || UUID.test(value);
}

/** The lines an order fills on the record page (UC-PAY-003 A1): one per order line with a pending quantity, at its price. */
export function orderLines(order: OpenOrderView, defaultAccountId: string | null): InvoiceDraftLine[] {
  return order.lines.map((line) => ({
    kind: line.kind,
    orderLineNo: line.lineNo,
    productId: line.product?.id ?? null,
    description: line.description ?? '',
    accountId: line.kind === 'INVENTARIO' ? null : defaultAccountId,
    quantity: quantityText(line.pendingQuantity),
    unitPrice: line.unitPrice
  }));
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
 * The entry the invoice will post (BR-PAY-012): one debit per invoice line of its base (an inventory line on the `INVENTORY` role's
 * account), the IVA debit (the supplier's IVA account or the `VAT_CREDIT` role's) when above 0, and the credit of the total (the
 * supplier's payables account or the `SUPPLIERS` role's). A line that cannot be read yet is left out.
 */
export function previewEntry(
  lines: readonly { readonly kind: InvoiceLineKind; readonly description: string | null; readonly account: RoleAccount | null }[],
  figures: readonly (LineFigures | null)[],
  accounts: { readonly inventory: RoleAccount | null; readonly vat: RoleAccount | null; readonly payables: RoleAccount | null }
): PreviewLine[] {
  const preview: PreviewLine[] = [];
  let vat = 0;
  let total = 0;
  lines.forEach((line, index) => {
    const figure = figures[index];
    if (!figure) return;
    vat += figure.vat;
    total += figure.amount;
    preview.push({
      account: line.kind === 'INVENTARIO' ? accounts.inventory : line.account,
      text: null,
      description: line.description,
      debit: figure.base,
      credit: 0
    });
  });
  if (preview.length === 0) return preview;
  if (vat > 0)
    preview.push({ account: accounts.vat, text: { key: 'purchasing.preview.vat', params: {} }, description: null, debit: vat, credit: 0 });
  preview.push({
    account: accounts.payables,
    text: { key: 'purchasing.preview.payables', params: {} },
    description: null,
    debit: 0,
    credit: total
  });
  return preview;
}

/** Whether the supplier may give IVA credit (BR-PAY-008): only the `GENERAL_12` regime. */
export function vatCreditAllowed(supplier: Pick<SupplierResponse, 'vatRegime'> | null): boolean {
  return supplier?.vatRegime === 'GENERAL_12';
}

/** UC-PAY-005: the sortable fields; balance descending by default. */
export const PAYABLE_SORTS = ['-total', 'total', 'name', '-name'] as const;
export const DEFAULT_PAYABLE_SORT = '-total';

export interface PayablesUrl {
  readonly fecha?: string;
  readonly proveedor?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface PayablesQuery {
  asOf?: string;
  supplierId?: string;
  sort: string;
  page: number;
  size: number;
}

export function payableSortOf(orden: string | undefined): string {
  return (PAYABLE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_PAYABLE_SORT;
}

/** A date the report may take: complete, real and not after today; else null (the API's default, today). */
export function asOfFilterOf(fecha: string | undefined, today: string): string | null {
  const date = dateFilterOf(fecha);
  return date && date <= today ? date : null;
}

export function payablesQuery(url: PayablesUrl, today: string, size: number): PayablesQuery {
  const asOf = asOfFilterOf(url.fecha, today);
  const supplier = idFilterOf(url.proveedor);
  return {
    ...(asOf ? { asOf } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    sort: payableSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** The buckets of BR-PAY-007, in the order of the tiles and the columns. */
export const BUCKETS = ['current', 'due1To30', 'due31To60', 'due61To90', 'dueOver90'] as const;
export type Bucket = (typeof BUCKETS)[number];
export type PayablesTotals = PayablesResponse['totals'];
