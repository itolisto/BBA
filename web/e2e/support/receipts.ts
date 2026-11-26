import { type Page } from '@playwright/test';
import { headers, today } from './api';
import { branchId } from './inventory';
import { SALE_BRANCH, ensureCashSession } from './sales';
import { payingBankId } from './supplier-payments';

/** Receipt fields the specs read (UC-SAL-007..010). */
export interface ReceiptJson {
  id: string;
  number: string;
  status: 'CONTABILIZADO' | 'ANULADO';
  version: number;
  form: 'EFECTIVO' | 'TRANSFERENCIA' | 'DEPOSITO' | 'CHEQUE';
  amount: number;
  reference: string | null;
  bankAccount?: { id: string; name: string } | null;
  entry: { id: string; number: string; status: string };
  reversal: { id: string; number: string } | null;
  applications?: { lineNo: number; amount: number; sale: { id: string; number: string; balance: number } }[];
}

/** A reference no other receipt of the run has: letters, digits and dashes, at most 40 (UC-SAL-009 E2). */
export const freshReceiptReference = (): string => `TRF-E2E-${Date.now()}`;

/**
 * Records a receipt through the API as [page]'s user (the treasurer) with a fresh `Idempotency-Key`, dated today: a transfer into
 * the seeded "BI Monetaria principal" (which has movements for good, so a receipt changes nothing a spec reads about it, BR-TRE-008)
 * with [reference], or in cash at 0101 through the user's open cash session there (7d). The amount is the sum of the applications (BR-SAL-017).
 */
export async function recordReceipt(
  page: Page,
  options: {
    customerId: string;
    applications: readonly { saleId: string; amount: number }[];
    form?: 'EFECTIVO' | 'TRANSFERENCIA';
    reference?: string;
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
        : { bankAccountId: await payingBankId(page), reference: options.reference ?? freshReceiptReference() }),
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
 * before the sales' void (a sale a posted receipt applies to cannot be voided, UC-SAL-004 E6). A receipt is never deleted; its void
 * reverses its entry and gives the sales and the customer their balance back.
 */
export async function voidReceipts(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of [...ids].reverse()) {
    if (!id) continue;
    const receipt = await receiptOf(page, id);
    if (receipt.status !== 'CONTABILIZADO') continue;
    const answer = await page.request.post(`/api/v1/receipts/${id}/void`, {
      data: { reason: 'Limpieza de la prueba e2e' },
      headers: await headers(page, { 'If-Match': `"${receipt.version}"` })
    });
    if (!answer.ok()) throw new Error(`voiding ${receipt.number} answered ${answer.status()}: ${await answer.text()}`);
  }
}
