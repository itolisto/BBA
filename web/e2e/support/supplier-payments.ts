import { type Page } from '@playwright/test';
import { headers } from './api';
import { supplierId, todayGT } from './purchase-orders';

/** Supplier payment fields the specs read. */
export interface PaymentJson {
  id: string;
  number: string;
  status: 'PENDIENTE_APROBACION' | 'CONTABILIZADO' | 'RECHAZADO' | 'ANULADO';
  version: number;
  total: number;
  reference: string | null;
  entry: { id: string; number: string; status: string } | null;
  reversal: { id: string; number: string } | null;
}

/**
 * The bank account the specs pay from: the seeded "BI Monetaria principal" (111020101), whose bank movements the treasury specs
 * already record, so it has movements for good (BR-TRE-002) and an approved payment changes nothing a spec reads about it
 * (BR-TRE-008); the seeded supplier "Distribuidora La Económica" has its bank details verified, so a transfer is allowed (BR-PAY-015).
 */
export const PAYING_BANK = 'BI Monetaria principal';

/** A reference no other payment of the run has: letters, digits and dashes, at most 40 (UC-PAY-008 E2). */
export const freshReference = (): string => `TRF-E2E-${Date.now()}`;

/** The id of the bank account the specs pay from, read as [page]'s user (`bank.read`). */
export async function payingBankId(page: Page): Promise<string> {
  const answer = await page.request.get('/api/v1/bank-accounts?active=true&size=200');
  const found = ((await answer.json()) as { items: { id: string; name: string }[] }).items.find((item) => item.name === PAYING_BANK);
  if (!found) throw new Error(`bank account ${PAYING_BANK} not found`);
  return found.id;
}

/** Prepares a transfer from the paying bank account through the API as [page]'s user (the treasurer), with a fresh key. */
export async function preparePayment(
  page: Page,
  lines: readonly { invoiceId: string; amount: number }[],
  reference: string | null = freshReference(),
  method: 'TRANSFERENCIA' | 'ACH' | 'ELECTRONICO' = 'TRANSFERENCIA'
): Promise<PaymentJson> {
  const answer = await page.request.post('/api/v1/supplier-payments', {
    data: {
      supplierId: await supplierId(page),
      bankAccountId: await payingBankId(page),
      method,
      // UC-PAY-008 A6 (slice 14b): an ACH or electronic payment may leave its reference for later.
      ...(reference === null ? {} : { reference }),
      paymentDate: todayGT(),
      lines
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`preparing a payment answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PaymentJson;
}

export async function paymentOf(page: Page, id: string): Promise<PaymentJson> {
  return (await (await page.request.get(`/api/v1/supplier-payments/${id}`)).json()) as PaymentJson;
}

/** The payment with [reference], found through the list as [page]'s user (a payment prepared on screen). */
export async function paymentByReference(page: Page, reference: string): Promise<PaymentJson | null> {
  const answer = await page.request.get(
    `/api/v1/supplier-payments?q=${encodeURIComponent(reference)}&status=PENDIENTE_APROBACION&status=CONTABILIZADO`
  );
  const items = ((await answer.json()) as { items: PaymentJson[] }).items;
  return items.find((item) => item.reference === reference) ?? null;
}

/** Runs an action (`approve`, `reject`, `void`) with the payment's current version as `If-Match`. */
export async function actOnPayment(page: Page, id: string, action: 'approve' | 'reject' | 'void'): Promise<PaymentJson> {
  const current = await paymentOf(page, id);
  const answer = await page.request.post(`/api/v1/supplier-payments/${id}/${action}`, {
    ...(action === 'approve' ? {} : { data: { reason: 'Limpieza de la prueba e2e' } }),
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} of ${current.number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PaymentJson;
}

/**
 * Leaves payments where they free their invoices, the cleanup of every spec that prepares one, as [page]'s user (the finance
 * manager, who prepared none): a pending one is rejected, a posted one voided; a rejected or voided one is left as it is. Payments
 * are never deleted (BR-PAY-017, BR-PAY-019), and their invoices can be voided only after this (UC-PAY-004 E4, E12).
 */
export async function finishPayments(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    const payment = await paymentOf(page, id);
    if (payment.status === 'PENDIENTE_APROBACION') await actOnPayment(page, id, 'reject');
    else if (payment.status === 'CONTABILIZADO') await actOnPayment(page, id, 'void');
  }
}
