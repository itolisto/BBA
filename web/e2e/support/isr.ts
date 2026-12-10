import { type Page } from '@playwright/test';
import { accountByCode, headers } from './api';
import { branchId, todayGT } from './purchase-orders';
import { type InvoiceJson, EXPENSE_ACCOUNT, freshDte, recordInvoice, voidAll } from './supplier-invoices';
import { type PaymentJson, actOnPayment, finishPayments, payingBankId } from './supplier-payments';

// Slice 14a: the ISR a supplier payment withholds and the payment of a month's withholdings to SAT. The specs use the seeded demo
// supplier whose ISR is withheld at payment (OPCIONAL_SIMPLIFICADO, mode AUTO, fiscal profile verified, db/seeds/080): an invoice of
// Q11,200.00 with IVA (base Q10,000.00) withholds Q500.00 when it is paid whole. Everything a spec creates is put back in `finally`:
// a payment to SAT is rejected or voided (its withholdings are pending again), then the supplier payment is voided (its
// withholdings are annulled), then the invoice.

export const ISR_SUPPLIER = 'Rivera y Asociados, Contadores';

/** The invoice's total, with IVA, and what its payment withholds (5 % of the base without IVA). */
export const ISR_INVOICE_CENTS = 1_120_000;
export const ISR_WITHHELD_CENTS = 50_000;

/** The current month in Guatemala, `YYYY-MM`, and the same as `MM/YYYY`, as the pages write it. */
export const currentMonth = (): string => todayGT().slice(0, 7);
export const currentMonthText = (): string => `${currentMonth().slice(5, 7)}/${currentMonth().slice(0, 4)}`;

/** Today in Guatemala as the date fields are typed, `DD/MM/YYYY`. */
export const todayText = (): string => {
  const [year, month, day] = todayGT().split('-');
  return `${day}/${month}/${year}`;
};

export interface WithholdingJson {
  id: string;
  version: number;
  status: 'PENDIENTE_SAT' | 'EN_PAGO_SAT' | 'PAGADA_SAT' | 'ANULADA';
  amount: number;
  paymentNumber: string;
  certificateNumber: string | null;
  certificateDate: string | null;
  satPayment: { id: string; number: string; status: string } | null;
  invoice: { id: string; number: string };
}

export interface SatPaymentJson {
  id: string;
  number: string;
  status: 'PENDIENTE_APROBACION' | 'CONTABILIZADO' | 'RECHAZADO' | 'ANULADO';
  version: number;
  total: number;
  reference: string | null;
  entry: { id: string; number: string; status: string } | null;
}

/** The ISR supplier's id as [page]'s user reads it (`supplier.read`). */
export async function isrSupplierId(page: Page): Promise<string> {
  const answer = await page.request.get('/api/v1/suppliers?status=ACTIVO&size=200');
  const found = ((await answer.json()) as { items: { id: string; legalName: string }[] }).items.find(
    (item) => item.legalName === ISR_SUPPLIER
  );
  if (!found) throw new Error(`supplier ${ISR_SUPPLIER} not found`);
  return found.id;
}

/** Records an invoice of the ISR supplier through the API as [page]'s user (the accountant): one expense line, IVA credit. */
export async function recordIsrInvoice(page: Page, unitPrice = ISR_INVOICE_CENTS): Promise<InvoiceJson> {
  const account = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');
  return recordInvoice(page, {
    supplierId: await isrSupplierId(page),
    dteType: 'FACT',
    dteSeries: 'A',
    dteNumber: freshDte(),
    invoiceDate: todayGT(),
    branchId: await branchId(page),
    vatCredit: true,
    lines: [{ kind: 'GASTO', description: 'Honorarios de prueba e2e', accountId: account.id, quantity: 1_000, unitPrice }]
  });
}

/** Prepares, as [page]'s user (the treasurer), a cheque payment of the whole [invoice]; the ISR is the suggestion. */
export async function prepareIsrPayment(page: Page, invoice: InvoiceJson): Promise<PaymentJson> {
  const answer = await page.request.post('/api/v1/supplier-payments', {
    data: {
      supplierId: await isrSupplierId(page),
      bankAccountId: await payingBankId(page),
      method: 'CHEQUE',
      reference: String(Date.now()),
      paymentDate: todayGT(),
      lines: [{ invoiceId: invoice.id, amount: invoice.total }]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`preparing the ISR payment answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PaymentJson;
}

/** The withholding a payment created, found through the list as [page]'s user. */
export async function withholdingOf(page: Page, paymentNumber: string): Promise<WithholdingJson> {
  const answer = await page.request.get(`/api/v1/isr-withholdings?q=${encodeURIComponent(paymentNumber)}`);
  const found = ((await answer.json()) as { items: WithholdingJson[] }).items.find((item) => item.paymentNumber === paymentNumber);
  if (!found) throw new Error(`no withholding of ${paymentNumber}`);
  return found;
}

/** A posted payment with its withholding: the accountant records the invoice, the treasurer prepares the payment, the finance manager approves. */
export interface Withheld {
  readonly invoice: InvoiceJson;
  readonly payment: PaymentJson;
  readonly withholding: WithholdingJson;
}

export async function withheld(accountant: Page, treasury: Page, finance: Page): Promise<Withheld> {
  const invoice = await recordIsrInvoice(accountant);
  const prepared = await prepareIsrPayment(treasury, invoice);
  const payment = await actOnPayment(finance, prepared.id, 'approve');
  return { invoice, payment, withholding: await withholdingOf(finance, payment.number) };
}

/** What the current month has pending to SAT, from the list's summary as [page]'s user. */
export async function pendingMonth(page: Page, month = currentMonth()): Promise<{ count: number; total: number }> {
  const answer = await page.request.get('/api/v1/isr-withholdings?status=PENDIENTE_SAT&size=1');
  const months = ((await answer.json()) as { summary: { months: { month: string; count: number; total: number }[] } }).summary.months;
  return months.find((item) => item.month.startsWith(month)) ?? { count: 0, total: 0 };
}

/** Prepares the payment of the month's pending withholdings to SAT through the API as [page]'s user (the treasurer, or the administrator). */
export async function prepareSat(page: Page, reference?: string): Promise<SatPaymentJson> {
  const pending = await pendingMonth(page);
  const answer = await page.request.post('/api/v1/sat-payments', {
    data: {
      month: currentMonth(),
      bankAccountId: await payingBankId(page),
      paymentDate: todayGT(),
      total: pending.total,
      count: pending.count,
      method: 'BANCASAT',
      ...(reference ? { reference } : {})
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`preparing the payment to SAT answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as SatPaymentJson;
}

export async function satOf(page: Page, id: string): Promise<SatPaymentJson> {
  return (await (await page.request.get(`/api/v1/sat-payments/${id}`)).json()) as SatPaymentJson;
}

/** Runs an action (`approve`, `reject`, `void`) with the payment's current version as `If-Match`. */
export async function actOnSat(page: Page, id: string, action: 'approve' | 'reject' | 'void'): Promise<SatPaymentJson> {
  const current = await satOf(page, id);
  const answer = await page.request.post(`/api/v1/sat-payments/${id}/${action}`, {
    ...(action === 'approve' ? {} : { data: { reason: 'Limpieza de la prueba e2e' } }),
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} of ${current.number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as SatPaymentJson;
}

/** The id of the payment to SAT a page ended on (`/compras/pagos-sat/{id}`). */
export function satIdOf(url: string): string | null {
  return /\/compras\/pagos-sat\/([0-9a-f-]{36})(?:[?#]|$)/.exec(url)?.[1] ?? null;
}

/**
 * Leaves everything as it was, as [finance]'s user (who prepared none): the payments to SAT are rejected (pending) or voided
 * (posted), which frees the withholdings; then the supplier payments are voided, which annuls them; then the invoices.
 */
export async function finishIsr(
  finance: Page,
  things: { sat?: readonly (string | null)[]; payments?: readonly (string | null)[]; invoices?: readonly (string | null)[] }
): Promise<void> {
  for (const id of things.sat ?? []) {
    if (!id) continue;
    const payment = await satOf(finance, id);
    if (payment.status === 'PENDIENTE_APROBACION') await actOnSat(finance, id, 'reject');
    else if (payment.status === 'CONTABILIZADO') await actOnSat(finance, id, 'void');
  }
  await finishPayments(finance, things.payments ?? []);
  await voidAll(finance, things.invoices ?? []);
}
