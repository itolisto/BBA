import type { ReceiptRequest, ReceiptResponse, ReceivablesResponse, SaleResponse } from '@bba/api';
import { type ChartColor, type ColumnChartSeries, type StatusTone, todayInGuatemala } from '@bba/ui';
import { dateFilterOf, idFilterOf, pageOf } from './sale-rules';

export type ReceiptStatus = ReceiptResponse['status'];
export type ReceiptForm = ReceiptResponse['form'];

/** BR-SAL-020: a receipt posts at once and is voided, never deleted; 10a-2 (BR-SAL-022, UC-SAL-007): a cheque's may be returned. */
export const RECEIPT_STATUSES: readonly ReceiptStatus[] = ['CONTABILIZADO', 'DEVUELTO', 'ANULADO'];

/** The status tones of components.md, "Status tone table" (Receipt). */
export const RECEIPT_TONE: Readonly<Record<ReceiptStatus, StatusTone>> = {
  CONTABILIZADO: 'success',
  ANULADO: 'neutral',
  // 10a-2 (UC-SAL-011): its cheque returned, the sales owed again.
  DEVUELTO: 'warning'
};

/** BR-SAL-018: cash, then the three bank forms, in the order of the page's select. */
export const RECEIPT_FORMS: readonly ReceiptForm[] = ['EFECTIVO', 'TRANSFERENCIA', 'DEPOSITO', 'CHEQUE'];

/** A bank form names a bank account and its reference, and needs `bank.read` (UC-SAL-009 E4). */
export function isBankForm(form: ReceiptForm | string | null | undefined): boolean {
  return form === 'TRANSFERENCIA' || form === 'DEPOSITO' || form === 'CHEQUE';
}

/** UC-SAL-007: the sortable fields; receipt date descending by default. */
export const RECEIPT_SORTS = ['-receiptDate', 'receiptDate', '-number', 'number', '-amount', 'amount'] as const;
export const DEFAULT_RECEIPT_SORT = '-receiptDate';

/** The limits of the record's body (UC-SAL-009 E2) and of a void's reason (UC-SAL-010 E5). */
export const MAX_APPLICATIONS = 50;
export const RECEIPT_REFERENCE_LENGTH = 40;
export const RECEIPT_NOTES_LENGTH = 500;
export const RECEIPT_REASON_LENGTH = 500;
export const RECEIPT_SEARCH_LENGTH = 50;
export const MAX_RECEIPT_AMOUNT = 1_000_000_000_000;
/** No receipt is dated before it (UC-SAL-009 E2). */
export const FIRST_RECEIPT_DATE = '2026-01-01';

/** A reference: letters, digits, dashes, slashes and spaces (UC-SAL-009 E2, BR-SAL-018). */
export const RECEIPT_REFERENCE_PATTERN = /^[A-Za-z0-9/ -]+$/;

/** Whether [text] is a valid reference once trimmed; an empty text is the `required` validator's (or allowed for cash). */
export function referenceValid(text: string): boolean {
  const value = text.trim();
  return value === '' || RECEIPT_REFERENCE_PATTERN.test(value);
}

/** The list's state as the URL holds it (`?cliente=&estado=&forma=&cuenta=&desde=&hasta=&q=&orden=&pagina=`). */
export interface ReceiptListUrl {
  readonly cliente?: string;
  readonly estado?: string;
  readonly forma?: string;
  readonly cuenta?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly porConfirmar?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /receipts`. */
export interface ReceiptQuery {
  customerId?: string;
  status?: ReceiptStatus[];
  form?: ReceiptForm[];
  bankAccountId?: string;
  from?: string;
  to?: string;
  q?: string;
  awaitingConfirmation?: boolean;
  sort: string;
  page: number;
  size: number;
}

export function receiptStatusFilterOf(estado: string | undefined): ReceiptStatus | null {
  return (RECEIPT_STATUSES as readonly string[]).includes(estado ?? '') ? (estado as ReceiptStatus) : null;
}

export function receiptFormFilterOf(forma: string | undefined): ReceiptForm | null {
  return (RECEIPT_FORMS as readonly string[]).includes(forma ?? '') ? (forma as ReceiptForm) : null;
}

/** The number or reference search: trimmed, at most 50 characters (UC-SAL-007 E2), or null. */
export function receiptSearchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, RECEIPT_SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function receiptSortOf(orden: string | undefined): string {
  return (RECEIPT_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_RECEIPT_SORT;
}

/** UC-SAL-007 A2: `?porConfirmar=si` lists the cheques waiting for confirmation (BR-SAL-053). */
export function waitingFilterOf(porConfirmar: string | undefined): boolean {
  return porConfirmar === 'si';
}

/**
 * UC-SAL-068 and UC-SAL-069 (BR-SAL-053): what a posted cheque receipt offers to who holds `receipt.confirm_cheque` and `bank.read`
 * (`allowed`), or null.
 */
export function chequeActionOf(
  receipt: Pick<ReceiptResponse, 'form' | 'status' | 'chequeConfirmation'>,
  allowed: boolean
): 'confirm' | 'unconfirm' | null {
  if (!allowed || receipt.form !== 'CHEQUE' || receipt.status !== 'CONTABILIZADO') return null;
  return receipt.chequeConfirmation ? 'unconfirm' : 'confirm';
}

/** UC-SAL-068 E6: the day the bank released the funds is from the receipt's date to today (ISO dates); null when it is. */
export function fundsDateError(value: string, receiptDate: string, today: string): 'required' | 'before' | 'after' | null {
  if (!value) return 'required';
  if (value < receiptDate) return 'before';
  return value > today ? 'after' : null;
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it). */
export function receiptListQuery(url: ReceiptListUrl, size: number): ReceiptQuery {
  const customer = idFilterOf(url.cliente);
  const status = receiptStatusFilterOf(url.estado);
  const form = receiptFormFilterOf(url.forma);
  const bank = idFilterOf(url.cuenta);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = receiptSearchOf(url.q);
  return {
    ...(customer ? { customerId: customer } : {}),
    ...(status ? { status: [status] } : {}),
    ...(form ? { form: [form] } : {}),
    ...(bank ? { bankAccountId: bank } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-SAL-007 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    ...(waitingFilterOf(url.porConfirmar) ? { awaitingConfirmation: true } : {}),
    sort: receiptSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/**
 * Where the money went, as the list's "Cuenta" and the page show it (UC-SAL-007 step 5): `CASH` for cash; the bank account's name
 * when the API names it; `BANK` for a bank form whose account the API withholds from a session without `bank.read` (2026-11-25).
 */
export function receivedInOf(receipt: Pick<ReceiptResponse, 'form' | 'bankAccount'>): { kind: 'CASH' | 'BANK'; name: string | null } {
  if (!isBankForm(receipt.form)) return { kind: 'CASH', name: null };
  return { kind: 'BANK', name: receipt.bankAccount?.name ?? null };
}

/**
 * UC-SAL-009 step 1: a sale the receipt may collect now: certified and live, or voided and owing again (A9); a pending one is shown
 * disabled with its state.
 */
export function collectableNow(sale: Pick<SaleResponse, 'status' | 'felStatus' | 'balance'>): boolean {
  if (sale.status === 'ANULADA') return sale.felStatus === 'ANULADO' && sale.balance > 0;
  return sale.status === 'EMITIDA' && sale.felStatus === 'CERTIFICADO';
}

/**
 * The earliest date a sale is collected: its own (BR-SAL-017); for a voided one that owes again, the day of its void, since it did not
 * owe before it (UC-SAL-009 A9; the API also reads the return day of its cheque).
 */
export function earliestCollection(sale: Pick<SaleResponse, 'status' | 'saleDate' | 'voidedAt'>): string {
  if (sale.status !== 'ANULADA' || !sale.voidedAt) return sale.saleDate;
  const voided = todayInGuatemala(new Date(sale.voidedAt));
  return voided > sale.saleDate ? voided : sale.saleDate;
}

/**
 * One open sale on the record page: its balance, whether it can be collected now and (slice 14f, A6) the IVA its customer withheld
 * from it as typed on its line (0 or absent when none), which settles that much of the sale without money.
 */
export interface OpenSale {
  readonly id: string;
  readonly balance: number;
  readonly collectable: boolean;
  readonly withheld?: number;
}

/** The part of a sale's balance its withholding settles: what is typed, never below 0 nor above the balance. */
function withheldOf(sale: OpenSale): number {
  return Math.max(0, Math.min(sale.balance, Math.trunc(sale.withheld ?? 0)));
}

/**
 * "Aplicar a las más antiguas" (UC-SAL-009 step 1): [amount] spread over [sales] in their order (oldest due date first), each up to
 * its balance; a sale that cannot be collected now gets nothing. What does not fit stays unapplied, and the page refuses to send it.
 * Since slice 14f (A6) a sale's withholding settles part of it: the money it takes is its balance less the withholding, and its
 * application is that money plus the withholding (BR-SAL-035).
 */
export function spreadOldestFirst(amount: number, sales: readonly OpenSale[]): (number | null)[] {
  let rest = Math.max(0, Math.trunc(amount));
  return sales.map((sale) => {
    if (!sale.collectable || rest <= 0 || sale.balance <= 0) return null;
    const withheld = withheldOf(sale);
    const applied = Math.min(rest, sale.balance - withheld);
    rest -= applied;
    return applied + withheld > 0 ? applied + withheld : null;
  });
}

/**
 * How a change of "Monto recibido" fills "Monto a aplicar" (UC-SAL-009 step 1; parity P1, 2026-11-25):
 * - `oldest`: spread oldest due date first ([spreadOldestFirst]). The page opens so, after a new customer, and after "Aplicar a las
 *   más antiguas";
 * - `sale`: the sale of `&venta=` takes the amount, up to its balance, and no other sale does (a partial payment from a sale's page
 *   stays on that sale);
 * - `hand`: once the user types an amount on a line, a change of the amount received changes no line ("Por aplicar" says the
 *   difference); "Aplicar a las más antiguas" spreads again on demand.
 */
export type SpreadMode = 'oldest' | 'sale' | 'hand';

export type SpreadEvent = 'opened' | 'customerChanged' | 'saleChosen' | 'lineTyped' | 'applyOldest';

export function nextSpreadMode(event: SpreadEvent): SpreadMode {
  switch (event) {
    case 'saleChosen':
      return 'sale';
    case 'lineTyped':
      return 'hand';
    default:
      return 'oldest';
  }
}

/** The lines' amounts after "Monto recibido" changed to [amount] in [mode]; null when no line changes (`hand`). */
export function linesOnAmountChange(
  mode: SpreadMode,
  amount: number | null,
  sales: readonly OpenSale[],
  chosen: string | null
): (number | null)[] | null {
  if (mode === 'hand') return null;
  if (mode === 'oldest') return spreadOldestFirst(amount ?? 0, sales);
  const received = Math.max(0, Math.trunc(amount ?? 0));
  return sales.map((sale) => {
    if (sale.id !== chosen || !sale.collectable || received <= 0) return null;
    const withheld = withheldOf(sale);
    return Math.min(received, sale.balance - withheld) + withheld;
  });
}

/**
 * "Aplicado", "IVA retenido", "Por aplicar" and how many sales take an amount; "Por aplicar" must be 0 to send (BR-SAL-017,
 * UC-SAL-009 E5). Since slice 14f (A6, BR-SAL-035) the money received plus the IVA withheld on the applied lines equals what is
 * applied: [withheld] holds each line's withholding (null when none), counted only on a line that takes an amount.
 */
export function applicationSummary(
  amount: number | null,
  applied: readonly (number | null)[],
  withheld: readonly (number | null)[] = []
): { applied: number; withheld: number; unapplied: number; count: number } {
  let total = 0;
  let retained = 0;
  let count = 0;
  applied.forEach((value, index) => {
    if (value === null || value <= 0) return;
    total += value;
    count++;
    const line = withheld[index];
    if (line !== null && line !== undefined && line > 0) retained += line;
  });
  return { applied: total, withheld: retained, unapplied: (amount ?? 0) + retained - total, count };
}

/**
 * Slice 14f stage 4 (UC-SAL-009 A6, E16; BR-SAL-035, BR-TAX-011): the share of a sale's IVA an IVA withholding agent withholds, in
 * basis points, and the sale total from which the form suggests it. Both mirror the backend's dated parameters (the IVA agents' rate
 * in force, 15 % from 2026-01-01, and the threshold of Q2,500.00), provisional on the accountant's answer (a-39); the server decides
 * and refuses a withholding above the rate's share (E16).
 */
export const VAT_WITHHOLDING_RATE_BP = 1500;
export const VAT_WITHHOLDING_MIN_TOTAL = 250_000;
/** UC-SAL-009 E2: the certificate's number, trimmed, 1 to 30 characters on one line. */
export const WITHHOLDING_CERTIFICATE_LENGTH = 30;

/** The most a receipt may withhold from a sale of [vat] IVA (E16): the rate's share of it, rounded half up, never above it. */
export function vatWithholdingCap(vat: number): number {
  if (!Number.isInteger(vat) || vat <= 0) return 0;
  const share = (BigInt(vat) * BigInt(VAT_WITHHOLDING_RATE_BP) * 2n + 10_000n) / 20_000n;
  return Math.min(vat, Number(share));
}

/** The withholding the form suggests for a sale (A6): the cap, from a total of Q2,500.00; null below it or without IVA. */
export function suggestedVatWithholding(sale: { readonly total: number; readonly vat: number }): number | null {
  if (sale.total < VAT_WITHHOLDING_MIN_TOTAL) return null;
  const cap = vatWithholdingCap(sale.vat);
  return cap > 0 ? cap : null;
}

/** A withholding as typed on a sale's line: the amount (cents), the certificate's number and its ISO date. */
export interface DraftWithholding {
  readonly amount: number | null;
  readonly certificateNumber: string;
  readonly certificateDate: string;
}

/** Why a typed withholding cannot be sent, the field it concerns and the key of its text, or null when it can (A6, E2, E3, E16). */
export function withholdingProblem(
  withholding: DraftWithholding,
  sale: { readonly saleDate: string; readonly vat: number },
  applied: number,
  receiptDate: string
): { field: 'amount' | 'certificateNumber' | 'certificateDate'; key: string; params?: Record<string, number | string> } | null {
  const amount = withholding.amount;
  if (amount === null || amount <= 0) return null;
  const cap = vatWithholdingCap(sale.vat);
  if (amount > cap) return { field: 'amount', key: 'withheldAboveCap', params: { max: cap } };
  if (amount > applied) return { field: 'amount', key: 'withheldAboveApplied', params: { max: applied } };
  const number = withholding.certificateNumber.trim();
  if (number === '') return { field: 'certificateNumber', key: 'certificateRequired' };
  if (number.length > WITHHOLDING_CERTIFICATE_LENGTH || /[\r\n]/.test(number))
    return { field: 'certificateNumber', key: 'certificateInvalid', params: { max: WITHHOLDING_CERTIFICATE_LENGTH } };
  const date = withholding.certificateDate;
  if (date === '') return { field: 'certificateDate', key: 'certificateDateRequired' };
  if (date < sale.saleDate) return { field: 'certificateDate', key: 'certificateBeforeSale', params: { date: sale.saleDate } };
  if (date > receiptDate) return { field: 'certificateDate', key: 'certificateAfterReceipt', params: { date: receiptDate } };
  return null;
}

/** The earliest date the receipt may take (UC-SAL-009 E3): 2026-01-01, or the latest date of the sales it collects. */
export function minimumReceiptDate(saleDates: readonly string[]): string {
  return saleDates.reduce((latest, date) => (date > latest ? date : latest), FIRST_RECEIPT_DATE);
}

/** "Días vencida": whole days from the due date to [today] (ISO dates), 0 when not yet due. */
export function daysOverdue(dueDate: string, today: string): number {
  const days = (Date.parse(`${today}T00:00:00Z`) - Date.parse(`${dueDate}T00:00:00Z`)) / 86_400_000;
  return Number.isFinite(days) && days > 0 ? Math.round(days) : 0;
}

/** The receipt's header as the page fills it, named like the API's fields. */
export interface ReceiptDraftHeader {
  readonly customerId: string;
  readonly receiptDate: string;
  readonly form: ReceiptForm;
  /** Only for a bank form. */
  readonly bankAccountId: string | null;
  /** 7d (UC-SAL-009 E12): only for cash, the branch whose open cash session of the recorder counts it. */
  readonly branchId?: string | null;
  readonly reference: string;
  readonly amount: number;
  readonly notes: string;
}

/** One sale of the page and the amount typed for it (cents, or null when empty), and (slice 14f) what its customer withheld. */
export interface ReceiptDraftLine {
  readonly saleId: string;
  readonly amount: number | null;
  readonly vatWithheld?: DraftWithholding | null;
}

/**
 * The body of UC-SAL-009: texts trimmed, an empty optional left out, the bank account only on a bank form (`NOT_ALLOWED_VALUE` on
 * cash), the branch only on cash (7d; `NOT_ALLOWED_VALUE` on a bank form), only the sales with an amount, in the table's order. `rows` maps each sent application (the API's `applications[n]` and
 * `params.line - 1`) back to its row on the page.
 */
export function receiptBody(header: ReceiptDraftHeader, lines: readonly ReceiptDraftLine[]): { body: ReceiptRequest; rows: number[] } {
  const rows: number[] = [];
  const applications: ReceiptRequest['applications'] = [];
  lines.forEach((line, index) => {
    if (line.amount === null || line.amount < 1) return;
    rows.push(index);
    const withheld = line.vatWithheld;
    applications.push({
      saleId: line.saleId,
      amount: line.amount,
      // Slice 14f (A6): the withholding with its certificate, its number trimmed; absent when none is typed.
      ...(withheld && withheld.amount !== null && withheld.amount > 0
        ? {
            vatWithheld: {
              amount: withheld.amount,
              certificateNumber: withheld.certificateNumber.trim(),
              certificateDate: withheld.certificateDate
            }
          }
        : {})
    });
  });
  const reference = header.reference.trim();
  const notes = header.notes.trim();
  const bank = isBankForm(header.form);
  return {
    body: {
      customerId: header.customerId,
      receiptDate: header.receiptDate,
      form: header.form,
      ...(bank && header.bankAccountId ? { bankAccountId: header.bankAccountId } : {}),
      ...(!bank && header.branchId ? { branchId: header.branchId } : {}),
      ...(reference ? { reference } : {}),
      amount: header.amount,
      ...(notes ? { notes } : {}),
      applications
    },
    rows
  };
}

/** An API field path (`applications[2].amount`) as the application it names (0-based) and the field. */
export function applicationPath(path: string): { line: number | null; field: string } {
  const match = path.match(/^applications\[(\d+)\](?:\.(.+))?$/);
  if (match) return { line: Number(match[1]), field: match[2] ?? '' };
  return { line: null, field: path.split('.')[0] };
}

// ---- UC-SAL-006: the receivables aged by customer -----------------------------------------------------------------------------

/** The buckets of BR-SAL-021 (six since T-AR), in the order of the tiles and the columns. */
export const BUCKETS = ['current', 'due1To30', 'due31To60', 'due61To90', 'due91To120', 'dueOver120'] as const;
export type Bucket = (typeof BUCKETS)[number];
export type ReceivablesTotals = ReceivablesResponse['totals'];

/** The chart "Antigüedad": the ordinal steps from the newest bucket to the oldest (foundations.md, "Chart colours"). */
/** Six buckets on the five steps the design system has (T-AR): the two past 90 days share the darkest. */
export const AGING_COLORS: readonly ChartColor[] = [
  'chart-seq-1',
  'chart-seq-2',
  'chart-seq-3',
  'chart-seq-4',
  'chart-seq-5',
  'chart-seq-5'
];

/**
 * UC-SAL-006 "Antigüedad" (slice 11b): one column per bucket in the tiles' order from the answer's `totals` (every row, not the page's),
 * each its own step of one hue.
 */
export function agingSeries(totals: ReceivablesTotals, label: string): ColumnChartSeries[] {
  return [{ key: 'balance', label, kind: 'column', color: AGING_COLORS, values: BUCKETS.map((bucket) => totals[bucket]) }];
}

/** UC-SAL-006 step 5: 61–90 in the warning tone and past 90 days (91–120, +120) in the error tone; the others plain. */
export const BUCKET_TONE: Readonly<Partial<Record<Bucket, 'warning' | 'danger'>>> = {
  due61To90: 'warning',
  due91To120: 'danger',
  dueOver120: 'danger'
};

/** UC-SAL-006: the sortable fields; balance descending by default. */
export const RECEIVABLE_SORTS = ['-total', 'total', 'name', '-name'] as const;
export const DEFAULT_RECEIVABLE_SORT = '-total';

export interface ReceivablesUrl {
  readonly fecha?: string;
  readonly cliente?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface ReceivablesQuery {
  asOf?: string;
  customerId?: string;
  sort: string;
  page: number;
  size: number;
}

export function receivableSortOf(orden: string | undefined): string {
  return (RECEIVABLE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_RECEIVABLE_SORT;
}

/** A date the report may take: complete, real, not before 2026-01-01 and not after today; else null (the API's default, today). */
export function asOfFilterOf(fecha: string | undefined, today: string): string | null {
  const date = dateFilterOf(fecha);
  return date && date <= today && date >= FIRST_RECEIPT_DATE ? date : null;
}

export function receivablesQuery(url: ReceivablesUrl, today: string, size: number): ReceivablesQuery {
  const asOf = asOfFilterOf(url.fecha, today);
  const customer = idFilterOf(url.cliente);
  return {
    ...(asOf ? { asOf } : {}),
    ...(customer ? { customerId: customer } : {}),
    sort: receivableSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

// --- 10a-2: a cheque's return and its void (UC-SAL-011, UC-SAL-012, BR-SAL-022) ------------------------------------------------

export type ReturnStatus = NonNullable<ReceiptResponse['returns']>[number]['status'];

/** The design system's tone table (Returned cheque): the live return as the receipt's "Devuelto", a voided one reversed. */
export const RETURN_TONE: Readonly<Record<ReturnStatus, StatusTone>> = { REGISTRADA: 'warning', ANULADA: 'neutral' };

/** UC-SAL-011 E3, UC-SAL-012 E3: the reason, 1 to 500. */
export const RETURN_REASON_LENGTH = 500;

/** A customer made `INACTIVO` or `BLOQUEADO` since (UC-SAL-011 A3, UC-SAL-010 A3): it shows a balance again. */
export function isStopped(status: string): boolean {
  return status === 'INACTIVO' || status === 'BLOQUEADO';
}

/** UC-SAL-011 step 1: "Registrar cheque devuelto" on a posted cheque receipt, for who holds `receipt.return`. */
export function returnOffered(receipt: Pick<ReceiptResponse, 'status' | 'form'>, canReturn: boolean): boolean {
  return canReturn && receipt.status === 'CONTABILIZADO' && receipt.form === 'CHEQUE';
}

/** UC-SAL-012 E6 (BR-APR-007): whoever recorded the live return cannot void it. */
export function returnVoidBarred(receipt: Pick<ReceiptResponse, 'return'>, me: string | null): boolean {
  return me !== null && !!receipt.return && receipt.return.recordedBy.id === me;
}

/** One sale of the receipt as a return's dialog lists it: what the receipt applies to it and its balance after the write. */
export interface ReturnSaleRow {
  readonly lineNo: number;
  readonly number: string;
  readonly dueDate: string;
  readonly amount: number;
  /** Null for a voided sale: what it owes after the write depends on what was already refunded (BR-SAL-050). */
  readonly after: number | null;
}

/**
 * UC-SAL-011 step 1 and UC-SAL-012 step 1: each sale's balance once the return posts (its application counts no longer: the balance
 * rises by it, the due date the original) or once it is voided (the receipt applies again: the balance falls by it). The balance
 * the page holds is the sale's now.
 */
export function balancesAfterReturn(
  applications: readonly {
    lineNo: number;
    amount: number;
    sale: { number: string; dueDate: string; balance: number; status?: string };
  }[],
  mode: 'record' | 'void'
): ReturnSaleRow[] {
  return applications.map((application) => {
    const balance = application.sale.balance;
    const after = mode === 'record' ? balance + application.amount : balance - application.amount;
    return {
      lineNo: application.lineNo,
      number: application.sale.number,
      dueDate: application.sale.dueDate,
      amount: application.amount,
      after: application.sale.status === 'ANULADA' ? null : after
    };
  });
}
