import type { AdvanceResponse, DteRowResponse } from '@bba/api';
import type { InvoiceDteType, InvoicePrefill } from '@bba/widgets';
import type {
  BankAccountResponse,
  SupplierInvoiceResponse,
  SupplierPaymentRequest,
  SupplierPaymentResponse,
  SupplierResponse
} from '@bba/api';
import type { StatusTone, StepperStep } from '@bba/ui';
import { dateFilterOf, idFilterOf, orderPageOf } from './order-rules';

export type PaymentStatus = SupplierPaymentResponse['status'];
export type PaymentMethod = SupplierPaymentResponse['method'];

/** BR-PAY-017: the four statuses, in the order of the list's chips ("Por aprobar" first). */
export const PAYMENT_STATUSES: readonly PaymentStatus[] = ['PENDIENTE_APROBACION', 'CONTABILIZADO', 'RECHAZADO', 'ANULADO'];

/** The status tones of components.md, "Status tone table". */
export const PAYMENT_TONE: Readonly<Record<PaymentStatus, StatusTone>> = {
  PENDIENTE_APROBACION: 'warning',
  CONTABILIZADO: 'success',
  RECHAZADO: 'danger',
  ANULADO: 'neutral'
};

/** BR-PAY-006: the four methods, in the order of the prepare page's select. */
/** Since slice 14b-5 (BR-PAY-042) TRANSFERENCIA is no longer chosen on a new payment; a legacy payment keeps it. */
export const PAYMENT_METHODS: readonly PaymentMethod[] = ['CHEQUE', 'ACH', 'ELECTRONICO'];

/** BR-PAY-015: the methods that need the supplier's bank details verified. */
export const ELECTRONIC_METHODS: readonly PaymentMethod[] = ['TRANSFERENCIA', 'ACH', 'ELECTRONICO'];

/**
 * Slice 14b (UC-PAY-008 A6, UC-PAY-025, BR-PAY-029): the methods whose reference the bank answers after the payment is made, so it may
 * be left empty at preparation and completed, with the bank's lot, once the payment is posted.
 */
export const LATE_REFERENCE_METHODS: readonly PaymentMethod[] = ['ACH', 'ELECTRONICO'];

/** Whether a payment by [method] needs its reference at preparation (UC-PAY-008 E2, A6). */
export function referenceRequired(method: string | null): boolean {
  return !LATE_REFERENCE_METHODS.includes(method as PaymentMethod);
}

/** UC-PAY-006: the sortable fields; payment date descending by default. */
export const PAYMENT_SORTS = ['-paymentDate', 'paymentDate', '-number', 'number', '-total', 'total'] as const;
export const DEFAULT_PAYMENT_SORT = '-paymentDate';

/** The limits of the preparation's body (UC-PAY-008 E2) and of a reason (UC-PAY-010, UC-PAY-011). */
export const MAX_PAYMENT_LINES = 50;
/** BR-PAY-043: at most 30 adjustment lines, a description of 5 to 200 characters. */
export const MAX_PAYMENT_ADJUSTMENTS = 30;
export const ADJUSTMENT_DESCRIPTION_MIN = 5;
export const ADJUSTMENT_DESCRIPTION_MAX = 200;
export const REFERENCE_LENGTH = 40;
export const PAYMENT_NOTES_LENGTH = 500;
export const PAYMENT_REASON_LENGTH = 500;
export const PAYMENT_SEARCH_LENGTH = 50;
export const MAX_PAYMENT_TOTAL = 1_000_000_000_000;
/** No payment is dated before it (UC-PAY-008 E2). */
export const FIRST_PAYMENT_DATE = '2026-01-01';

/** A reference: letters, digits, dashes, slashes and spaces (UC-PAY-008 E2). */
export const REFERENCE_PATTERN = /^[A-Za-z0-9/ -]+$/;

/** BR-PAY-016 (2026-11-24): a cheque number is 1 to 20 digits. */
export const CHEQUE_LENGTH = 20;
export const CHEQUE_PATTERN = /^[0-9]{1,20}$/;

/**
 * What is wrong with [text] as the reference of a payment by [method] (UC-PAY-008 E2), or null: `format` for a character outside
 * the reference's, `cheque` for a cheque number that is not 1 to 20 digits. An empty text is the `required` validator's.
 */
export function referenceFault(method: string | null, text: string): 'format' | 'cheque' | null {
  const value = text.trim();
  if (value === '') return null;
  if (method === 'CHEQUE') return CHEQUE_PATTERN.test(value) ? null : 'cheque';
  return REFERENCE_PATTERN.test(value) ? null : 'format';
}

/** `estado=todos` in the URL: every status, chosen on purpose (an approver lands on "Por aprobar" otherwise). */
export const ALL_STATUSES = 'todos';

/** The list's state as the URL holds it (`?estado=&proveedor=&cuenta=&desde=&hasta=&q=&orden=&pagina=`). */
export interface PaymentListUrl {
  readonly estado?: string;
  readonly proveedor?: string;
  readonly cuenta?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /supplier-payments`. */
export interface PaymentQuery {
  status?: PaymentStatus[];
  supplierId?: string;
  bankAccountId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

/** The number or reference search: trimmed, at most 50 characters (UC-PAY-006 E2), or null. */
export function paymentSearchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, PAYMENT_SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function paymentSortOf(orden: string | undefined): string {
  return (PAYMENT_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_PAYMENT_SORT;
}

/**
 * The statuses the list filters by. With no `estado` in the URL, a user who approves payments lands on "Por aprobar" (UC-PAY-006
 * step 2), unless they arrived for a supplier, a bank account, a search or dates (a supplier's or a bank account's "Ver pagos"):
 * those show every status. `estado=todos` is every status on purpose.
 */
export function paymentStatusFilterOf(url: PaymentListUrl, approver: boolean): PaymentStatus[] {
  if (url.estado === undefined || url.estado === '') {
    const arrived = !!(idFilterOf(url.proveedor) || idFilterOf(url.cuenta) || paymentSearchOf(url.q) || url.desde || url.hasta);
    return approver && !arrived ? ['PENDIENTE_APROBACION'] : [];
  }
  const asked = new Set(url.estado.split(','));
  return PAYMENT_STATUSES.filter((status) => asked.has(status));
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it). */
export function paymentListQuery(url: PaymentListUrl, approver: boolean, size: number): PaymentQuery {
  const status = paymentStatusFilterOf(url, approver);
  const supplier = idFilterOf(url.proveedor);
  const bank = idFilterOf(url.cuenta);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = paymentSearchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    ...(bank ? { bankAccountId: bank } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-PAY-006 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: paymentSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** What can still be paid on an invoice (BR-PAY-013): its balance less what pending payments hold, never below 0. */
export function availableOf(invoice: Pick<SupplierInvoiceResponse, 'balance' | 'pendingPayments'>): number {
  return Math.max(0, invoice.balance - invoice.pendingPayments);
}

/** "Pagada": a recorded invoice whose balance reached 0 (UC-PAY-009 A2; no stored status, BR-PAY-013). */
export function isPaid(invoice: Pick<SupplierInvoiceResponse, 'status' | 'balance'>): boolean {
  return invoice.status === 'CONTABILIZADA' && invoice.balance === 0;
}

/**
 * UC-PAY-004 E4, E12: an invoice may be voided only while nothing is paid on it and no payment is pending; since slice 14c-1 the
 * balance is of its payable part (the total less what an advance pays).
 */
export function invoiceVoidable(invoice: Pick<SupplierInvoiceResponse, 'status' | 'balance' | 'payable' | 'pendingPayments'>): boolean {
  return invoice.status === 'CONTABILIZADA' && invoice.balance === invoice.payable && invoice.pendingPayments === 0;
}

/** BR-PAY-015: a method the supplier may be paid by now. */
export function methodAllowed(method: PaymentMethod, bankVerified: boolean): boolean {
  return bankVerified || !ELECTRONIC_METHODS.includes(method);
}

/**
 * UC-PAY-008 step 1: the supplier's own payment method when it is allowed, else a cheque. A supplier whose method is the retired
 * TRANSFERENCIA (BR-PAY-042) is proposed an electronic payment, its nearest.
 */
export function defaultMethod(supplier: Pick<SupplierResponse, 'paymentMethod' | 'bankVerified'>): PaymentMethod {
  const own = supplier.paymentMethod === 'TRANSFERENCIA' ? 'ELECTRONICO' : supplier.paymentMethod;
  return methodAllowed(own, supplier.bankVerified) ? own : 'CHEQUE';
}

/** The bank accounts a payment may be made from (BR-PAY-006, BR-TRE-002): active, in GTQ. */
export function payingAccounts(accounts: readonly BankAccountResponse[]): BankAccountResponse[] {
  return accounts.filter((account) => account.active && account.currency === 'GTQ');
}

/**
 * UC-PAY-008 step 1: the default bank account is the active one on the supplier's "PAGO · Cuenta bancaria" (a ledger account,
 * BR-SUP-006), or on the `BANK` system role's account when the supplier names none, as its page shows it (UC-SUP-002); none when
 * no active bank account is on that ledger account.
 */
export function defaultBankAccount(
  supplier: Pick<SupplierResponse, 'paymentAccount'>,
  bankRoleAccountId: string | null,
  accounts: readonly BankAccountResponse[]
): string | null {
  const ledger = supplier.paymentAccount?.id ?? bankRoleAccountId;
  if (!ledger) return null;
  return accounts.find((account) => account.ledgerAccount.id === ledger)?.id ?? null;
}

/** The earliest date the payment may take (UC-PAY-008 E3): 2026-01-01, or the latest date of the invoices it pays. */
export function minimumPaymentDate(invoiceDates: readonly string[]): string {
  return invoiceDates.reduce((latest, date) => (date > latest ? date : latest), FIRST_PAYMENT_DATE);
}

/** One row of the prepare page: an open invoice, the amount typed for it (cents, or null when empty) and, for an invoice that carries ISR, what is withheld. */
export interface DraftPaymentLine {
  readonly invoiceId: string;
  readonly amount: number | null;
  /** BR-PAY-026: the ISR withheld on the line, cents; only an invoice that is a subject of withholding has it. */
  readonly isrAmount?: number | null;
  readonly isrReason?: string;
}

/** The ISR of an invoice the payment form shows: its suggestion at the payment date (BR-TAX-009), 0 for an invoice that is no subject. */
export function isrSuggestionOf(invoice: Pick<SupplierInvoiceResponse, 'isr'>): number {
  return invoice.isr?.suggested ?? 0;
}

/** UC-PAY-008 E13: an invoice whose suggestion is above 0 is paid whole, so its amount is locked to "Pagar saldo". */
export function isrSubject(invoice: Pick<SupplierInvoiceResponse, 'isr'>): boolean {
  return isrSuggestionOf(invoice) > 0;
}

/** BR-PAY-026: the reason is asked when the amount withheld is not the suggestion. */
export function isrAdjusted(amount: number | null, suggested: number): boolean {
  return amount !== null && amount !== suggested;
}

/** The ISR the typed lines withhold, the part that goes to SAT and not to the supplier (UC-PAY-008). */
export function draftIsrTotal(lines: readonly DraftPaymentLine[]): number {
  return lines.reduce((total, line) => total + (line.amount !== null && line.amount > 0 ? (line.isrAmount ?? 0) : 0), 0);
}

/** What the bank pays: the applied total less the ISR withheld (`bankAmount` of the answer). */
export function draftNetTotal(lines: readonly DraftPaymentLine[]): number {
  return draftPaymentTotal(lines) - draftIsrTotal(lines);
}

/** An advance the payment pays whole (UC-PAY-008 A7): its line's `amount` is the advance's. */
export interface DraftAdvanceLine {
  readonly advanceId: string;
  readonly amount: number;
}

/**
 * What the bank pays (UC-PAY-008 A7): the applied total less the ISR withheld, plus the advances paid; `total` counts only the
 * invoices' lines.
 */
export function bankAmountOf(
  total: number,
  isr: number,
  advances: readonly DraftAdvanceLine[],
  adjustments: readonly DraftAdjustment[] = []
): number {
  return total - isr + advances.reduce((sum, advance) => sum + advance.amount, 0) + adjustmentsNet(adjustments);
}

/** UC-PAY-039: the prefixes typed separated by commas, each 1 to 9 digits, at most 20, each once; null when the text is not that. */
export function parsePrefixes(text: string): string[] | null {
  const parts = text
    .split(',')
    .map((part) => part.trim())
    .filter((part) => part !== '');
  if (parts.length > 20 || new Set(parts).size !== parts.length) return null;
  return parts.every((part) => /^[0-9]{1,9}$/.test(part)) ? parts : null;
}

/** The prefixes as the dialog's text. */
export function prefixesText(prefixes: readonly string[]): string {
  return prefixes.join(', ');
}

/** BR-PAY-043: an adjustment line of the payment being prepared. */
export interface DraftAdjustment {
  readonly accountId: string | null;
  readonly side: 'DEBITO' | 'CREDITO';
  readonly description: string;
  readonly amount: number | null;
}

/** The adjustment debits less the credits: what they add to the bank amount (BR-PAY-043). */
export function adjustmentsNet(adjustments: readonly DraftAdjustment[]): number {
  return adjustments.reduce((sum, a) => sum + (a.amount && a.amount > 0 ? (a.side === 'DEBITO' ? a.amount : -a.amount) : 0), 0);
}

/** Whether an adjustment row is complete enough to send (BR-PAY-043). */
export function adjustmentComplete(a: DraftAdjustment): boolean {
  const text = a.description.trim();
  return (
    a.accountId !== null &&
    a.amount !== null &&
    a.amount >= 1 &&
    text.length >= ADJUSTMENT_DESCRIPTION_MIN &&
    text.length <= ADJUSTMENT_DESCRIPTION_MAX
  );
}

/**
 * UC-PAY-008 E18, BR-PAY-042: why the payee's bank and the paying account's do not fit [method], or null. An ACH needs another
 * bank, an electronic payment the same one, and a bank with no code fits neither; a cheque has no destination bank.
 */
export function destinationBankFault(
  method: string | null,
  accountBankCode: string | null | undefined,
  payeeBankCode: string | null | undefined
): 'UNKNOWN' | 'SAME' | 'DIFFERENT' | null {
  if (method !== 'ACH' && method !== 'ELECTRONICO') return null;
  if (!accountBankCode || !payeeBankCode) return 'UNKNOWN';
  if (method === 'ACH' && accountBankCode === payeeBankCode) return 'SAME';
  if (method === 'ELECTRONICO' && accountBankCode !== payeeBankCode) return 'DIFFERENT';
  return null;
}

/**
 * The supplier's advances a payment may pay (UC-PAY-008 A7, E15, E16): `PENDIENTE_PAGO` of kind PROVEEDOR or IMPORTACION, and in
 * no other payment pending approval.
 */
export function payableAdvances<T extends Pick<AdvanceResponse, 'status' | 'kind' | 'payments'>>(advances: readonly T[]): T[] {
  return advances.filter(
    (advance) =>
      advance.status === 'PENDIENTE_PAGO' &&
      advance.kind !== 'EMPLEADO' &&
      !(advance.payments ?? []).some((payment) => payment.status === 'PENDIENTE_APROBACION')
  );
}

/** The payment's header as the page fills it, named like the API's fields. */
export interface DraftPaymentHeader {
  readonly supplierId: string;
  readonly bankAccountId: string;
  readonly method: PaymentMethod;
  readonly reference: string;
  readonly paymentDate: string;
  readonly notes: string;
}

/**
 * The body of UC-PAY-008: texts trimmed, empty notes left out, only the invoices with an amount, in the table's order. `rows` maps
 * each sent line (the API's `lines[n]` and `params.line - 1`) back to its row on the page.
 */
export function paymentBody(
  header: DraftPaymentHeader,
  lines: readonly DraftPaymentLine[],
  advances: readonly DraftAdvanceLine[] = [],
  adjustments: readonly DraftAdjustment[] = [],
  spent: Pick<SupplierPaymentRequest, 'offsets'> & { lines: SupplierPaymentRequest['lines'] } = { lines: [] }
): { body: SupplierPaymentRequest; rows: number[] } {
  const rows: number[] = [];
  const sent: SupplierPaymentRequest['lines'] = [];
  lines.forEach((line, index) => {
    if (line.amount === null || line.amount < 1) return;
    rows.push(index);
    const reason = (line.isrReason ?? '').trim();
    sent.push({
      invoiceId: line.invoiceId,
      amount: line.amount,
      ...(line.isrAmount !== undefined && line.isrAmount !== null ? { isrAmount: line.isrAmount } : {}),
      ...(reason ? { isrReason: reason } : {})
    });
  });
  // UC-PAY-008 A7 (slice 14c-1): each chosen advance after the invoices, paid whole; no invoice and no ISR on its line.
  for (const advance of advances) sent.push({ kind: 'ANTICIPO', advanceId: advance.advanceId, amount: advance.amount });
  // UC-PAY-008 as revised by slice 14d-2 (BR-PAY-052): the `ABONO` notes the payment pays, after the advances.
  sent.push(...spent.lines);
  const notes = header.notes.trim();
  return {
    body: {
      supplierId: header.supplierId,
      bankAccountId: header.bankAccountId,
      method: header.method,
      // UC-PAY-008 A6: an ACH or electronic payment's empty reference is left out, to be completed after posting (UC-PAY-025).
      ...(header.reference.trim() ? { reference: header.reference.trim() } : {}),
      paymentDate: header.paymentDate,
      ...(notes ? { notes } : {}),
      lines: sent,
      // BR-PAY-052 (slice 14d-2): the debit balances the payment spends.
      ...(spent.offsets && spent.offsets.length > 0 ? { offsets: spent.offsets } : {}),
      // BR-PAY-043: the complete adjustment rows, after the invoice and advance lines.
      ...(adjustments.some(adjustmentComplete)
        ? {
            adjustments: adjustments.filter(adjustmentComplete).map((a) => ({
              accountId: a.accountId as string,
              side: a.side,
              description: a.description.trim(),
              amount: a.amount as number
            }))
          }
        : {})
    },
    rows
  };
}

/** The sum of the typed amounts. */
export function draftPaymentTotal(lines: readonly DraftPaymentLine[]): number {
  return lines.reduce((total, line) => total + (line.amount !== null && line.amount > 0 ? line.amount : 0), 0);
}

/** Why the signed-in user may not approve or reject a payment the page shows (BR-APR-002); the API decides. */
export type PaymentBarred = 'PREPARER';

/** An action of the payment's page: not shown, shown, or shown disabled with the reason. */
export type PaymentActionState = { readonly show: false } | { readonly show: true; readonly barred: PaymentBarred | null };

export interface PaymentActions {
  readonly approve: PaymentActionState;
  readonly reject: PaymentActionState;
  readonly void: PaymentActionState;
  /** UC-PAY-025: "Completar referencia bancaria" (or "Cambiar referencia") on a posted ACH or electronic payment. */
  readonly reference: PaymentActionState;
}

const HIDDEN: PaymentActionState = { show: false };

/**
 * UC-PAY-007 step 5: "Aprobar" and "Rechazar" on a pending payment for who holds `payment.approve`, disabled for its preparer
 * (BR-APR-002: the round's submitter); "Anular pago" on a posted one for who holds `payment.void`, disabled for its preparer too
 * (BR-APR-007, UC-PAY-010 E9: `preparedBy`, the payment's `created_by`).
 */
export function paymentActionsOf(
  payment: Pick<SupplierPaymentResponse, 'status' | 'round' | 'preparedBy'> & Partial<Pick<SupplierPaymentResponse, 'method'>>,
  me: string | null,
  can: (permission: string) => boolean
): PaymentActions {
  const preparer = payment.round.submittedBy ?? payment.preparedBy.id ?? null;
  const barred: PaymentBarred | null = me !== null && me === preparer ? 'PREPARER' : null;
  const deciding = payment.status === 'PENDIENTE_APROBACION' && can('payment.approve');
  return {
    approve: deciding ? { show: true, barred } : HIDDEN,
    reject: deciding ? { show: true, barred } : HIDDEN,
    void:
      payment.status === 'CONTABILIZADO' && can('payment.void')
        ? { show: true, barred: me !== null && me === payment.preparedBy.id ? 'PREPARER' : null }
        : HIDDEN,
    // Not a decision on the payment: its preparer may complete it too (BR-PAY-029).
    reference:
      payment.status === 'CONTABILIZADO' &&
      LATE_REFERENCE_METHODS.includes(payment.method as PaymentMethod) &&
      can('payment_reference.update')
        ? { show: true, barred: null }
        : HIDDEN
  };
}

/** The texts the timeline needs, given by the page (translated). */
export interface TimelineTexts {
  readonly prepared: string;
  readonly approval: string;
  readonly by: (name: string | null | undefined, when: string | null | undefined) => string;
  readonly waiting: string;
}

/**
 * The payment's round as the page's `bba-stepper` shows it (one step, ADR-0017): "Preparación", done by the preparer, then
 * "Aprobación", done by who approved it, rejected with the reason, or waiting. The round answers no steps, so the people and times
 * come from the payment's `preparedBy`, `createdAt`, `decidedBy` and `decidedAt`.
 */
export function paymentTimeline(
  payment: Pick<SupplierPaymentResponse, 'status' | 'round' | 'preparedBy' | 'createdAt' | 'decidedBy' | 'decidedAt'>,
  texts: TimelineTexts
): StepperStep[] {
  const prepared: StepperStep = {
    label: texts.prepared,
    state: 'done',
    detail: texts.by(payment.preparedBy.name, payment.createdAt)
  };
  const decided = texts.by(payment.decidedBy?.name, payment.decidedAt);
  let approval: StepperStep;
  if (payment.round.status === 'APPROVED') approval = { label: texts.approval, state: 'done', detail: decided };
  else if (payment.round.status === 'REJECTED')
    approval = { label: texts.approval, state: 'rejected', detail: decided, note: payment.round.rejectionReason ?? null };
  else if (payment.status === 'PENDIENTE_APROBACION') approval = { label: texts.approval, state: 'current', detail: texts.waiting };
  else approval = { label: texts.approval, state: 'pending', detail: null };
  return [prepared, approval];
}

/**
 * Why a received DTE cannot be recorded on "Registrar factura y pagar" (UC-PAY-003 A6; the 14-rest list, N-13 a, c-54 a): its supplier
 * has an order open for invoicing (the analysis names one, `ORDER_MATCH` or `OPEN_ORDERS`), the supplier buys assets, or the DTE is
 * dated after the payment date (V231 "Emisión posterior a la fecha del pago"). Each is recorded in Compras instead.
 */
export type DteExclusion = 'ORDER' | 'ASSET' | 'DATE';

export function dteExclusion(
  row: Pick<DteRowResponse, 'status' | 'issues' | 'issueDate'>,
  supplier: Pick<SupplierResponse, 'usualPurchaseType'>,
  paymentDate: string
): DteExclusion | null {
  if (row.status === 'CON_OC' || row.issues.some((issue) => issue.code === 'ORDER_MATCH' || issue.code === 'OPEN_ORDERS')) {
    return 'ORDER';
  }
  if (supplier.usualPurchaseType === 'ACTIVO') return 'ASSET';
  if (paymentDate !== '' && row.issueDate > paymentDate) return 'DATE';
  return null;
}

/**
 * What a picked DTE fixes on the invoice form (UC-INT-004's prefill): its type, series, number, authorisation and date; no IVA credit
 * for a small taxpayer's DTE (BR-TAX-016) or one whose IVA SAT gives as 0 (BR-INT-005); one expense line of its total less its IDP.
 */
export function dtePrefill(row: DteRowResponse, supplierId: string): InvoicePrefill {
  const idp = row.idp ?? 0;
  const small = row.dteType === 'FPEQ';
  const vatZero = row.vat === 0;
  return {
    supplierId,
    dteType: row.dteType as InvoiceDteType,
    dteSeries: row.series,
    dteNumber: row.number,
    dteAuthorization: row.authorization ?? null,
    invoiceDate: row.issueDate,
    vatCredit: !small && !vatZero,
    vatCreditOff: small ? 'SMALL_TAXPAYER' : vatZero ? 'FILE_VAT_ZERO' : null,
    order: null,
    suggestedOrders: [],
    line: { description: `${row.dteType} ${row.series}-${row.number}`, total: row.total - idp },
    idp: idp > 0 ? idp : null
  };
}
