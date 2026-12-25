import { type Page } from '@playwright/test';
import { headers, today } from './api';
import { branchId } from './inventory';
import { SALE_BRANCH, ensureCashSession } from './sales';
import { payingBankId } from './supplier-payments';

/** Receipt fields the specs read (UC-SAL-007..010). */
export interface ReceiptJson {
  id: string;
  number: string;
  status: 'CONTABILIZADO' | 'ANULADO' | 'DEVUELTO';
  version: number;
  form: 'EFECTIVO' | 'TRANSFERENCIA' | 'DEPOSITO' | 'CHEQUE';
  amount: number;
  reference: string | null;
  bankAccount?: { id: string; name: string } | null;
  entry: { id: string; number: string; status: string };
  reversal: { id: string; number: string } | null;
  applications?: { lineNo: number; amount: number; sale: { id: string; number: string; balance: number } }[];
  /** 10a-2 (UC-SAL-011): the live return of a returned cheque. */
  return?: { id: string; status: string; entry: { id: string; number: string } } | null;
}

/** A reference no other receipt of the run has: letters, digits and dashes, at most 40 (UC-SAL-009 E2). */
export const freshReceiptReference = (): string => `TRF-E2E-${Date.now()}`;

/**
 * Records a receipt through the API as [page]'s user (the treasurer) with a fresh `Idempotency-Key`, dated today: a transfer into
 * the seeded "BI Monetaria principal" (which has movements for good, so a receipt changes nothing a spec reads about it, BR-TRE-008)
 * with [reference] (a customer's cheque, `CHEQUE`, the same way: its reference is the cheque's number), or in cash at 0101 through the user's open cash session there (7d). The amount is the sum of the applications (BR-SAL-017).
 */
export async function recordReceipt(
  page: Page,
  options: {
    customerId: string;
    applications: readonly { saleId: string; amount: number }[];
    form?: 'EFECTIVO' | 'TRANSFERENCIA' | 'CHEQUE';
    reference?: string;
    /** Another bank account than the paying one (a cheque returned from the reconciliation's account, TC-SAL-011-18). */
    bankAccountId?: string;
  }
): Promise<ReceiptJson> {
  const form = options.form ?? 'TRANSFERENCIA';
  // 7d (BR-POS-004): a cash receipt names its branch and goes through the recorder's open cash session there.
  const branch = form === 'EFECTIVO' ? await branchId(page, SALE_BRANCH) : null;
  if (branch) await ensureCashSession(page, branch);
  const answer = await page.request.post('/api/v1/receipts', {
    data: {
      customerId: options.customerId,
      receiptDate: today(),
      form,
      ...(form === 'EFECTIVO'
        ? { branchId: branch }
        : { bankAccountId: options.bankAccountId ?? (await payingBankId(page)), reference: options.reference ?? freshReceiptReference() }),
      amount: options.applications.reduce((sum, application) => sum + application.amount, 0),
      applications: options.applications
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`recording a receipt answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as ReceiptJson;
}

export async function receiptOf(page: Page, id: string): Promise<ReceiptJson> {
  return (await (await page.request.get(`/api/v1/receipts/${id}`)).json()) as ReceiptJson;
}

/** The receipt with [reference], found through the list as [page]'s user (a receipt recorded on screen), or null. */
export async function receiptByReference(page: Page, reference: string): Promise<ReceiptJson | null> {
  const answer = await page.request.get(`/api/v1/receipts?q=${encodeURIComponent(reference)}&size=5`);
  return ((await answer.json()) as { items: ReceiptJson[] }).items.find((item) => item.reference === reference) ?? null;
}

/**
 * Voids the receipts as [page]'s user (the finance manager) unless already annulled: the cleanup of every spec that records one, run
 * before the sales' void, so that the void leaves nothing owed back to the customer (UC-SAL-004 A7). A receipt is never deleted; its void
 * reverses its entry and gives the sales and the customer their balance back.
 */
export async function voidReceipts(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of [...ids].reverse()) {
    if (!id) continue;
    const receipt = await receiptOf(page, id);
    // A returned cheque (10a-2) is voided once its return is (voidReturns, first).
    if (receipt.status !== 'CONTABILIZADO') continue;
    const answer = await page.request.post(`/api/v1/receipts/${id}/void`, {
      data: { reason: 'Limpieza de la prueba e2e' },
      headers: await headers(page, { 'If-Match': `"${receipt.version}"` })
    });
    if (!answer.ok()) throw new Error(`voiding ${receipt.number} answered ${answer.status()}: ${await answer.text()}`);
  }
}

/** A cheque's return through the API as [page]'s user (UC-SAL-011, `receipt.return`: the treasurer), dated today. */
export async function returnCheque(
  page: Page,
  id: string,
  reason = 'Cheque devuelto por fondos insuficientes (e2e).'
): Promise<ReceiptJson> {
  const receipt = await receiptOf(page, id);
  const answer = await page.request.post(`/api/v1/receipts/${id}/return`, {
    data: { reason },
    headers: await headers(page, { 'If-Match': `"${receipt.version}"`, 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`returning ${receipt.number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as ReceiptJson;
}

/**
 * Voids the live returns of the receipts as [page]'s user (UC-SAL-012: the finance manager, never the return's author), so the
 * receipts can then be voided (voidReceipts) and the sales after them. Nothing happens to a receipt that is not `DEVUELTO`.
 */
export async function voidReturns(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    const receipt = await receiptOf(page, id);
    if (receipt.status !== 'DEVUELTO') continue;
    const answer = await page.request.post(`/api/v1/receipts/${id}/return/void`, {
      data: { reason: 'Limpieza de la prueba e2e' },
      headers: await headers(page, { 'If-Match': `"${receipt.version}"` })
    });
    if (!answer.ok()) throw new Error(`voiding the return of ${receipt.number} answered ${answer.status()}: ${await answer.text()}`);
  }
}
