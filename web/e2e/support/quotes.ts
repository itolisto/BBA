import { type Page } from '@playwright/test';
import { headers, today } from './api';
import { branchId, productByCode } from './inventory';
import { SALE_BRANCH } from './sales';

/** Quote fields the specs read. */
export interface QuoteJson {
  readonly id: string;
  readonly number: string;
  readonly status: 'ABIERTA' | 'VENCIDA' | 'CONVERTIDA' | 'ANULADA';
  readonly total: number;
  readonly version: number;
  readonly validUntil: string;
}

export interface QuoteSpec {
  readonly customerId?: string;
  readonly prospect?: { readonly name: string; readonly nit?: string; readonly contact?: string };
  readonly lines: readonly { readonly code: string; readonly units: number; readonly unitPrice?: number }[];
  readonly quoteDate?: string;
  readonly validityDays?: number;
  readonly discount?: number;
}

/** Creates a quote through the API (UC-SAL-022) at the sales branch, as [page]'s user (`sale.create`). */
export async function createQuote(page: Page, spec: QuoteSpec): Promise<QuoteJson> {
  const lines = [];
  for (const line of spec.lines) {
    const product = await productByCode(page, line.code);
    lines.push({ productId: product.id, quantity: line.units * 1000, ...(line.unitPrice ? { unitPrice: line.unitPrice } : {}) });
  }
  const answer = await page.request.post('/api/v1/quotes', {
    data: {
      quoteDate: spec.quoteDate ?? today(),
      validityDays: spec.validityDays ?? 15,
      ...(spec.customerId ? { customerId: spec.customerId } : { prospect: spec.prospect }),
      branchId: await branchId(page, SALE_BRANCH),
      ...(spec.discount ? { discount: spec.discount } : {}),
      lines
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`creating a quote answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as QuoteJson;
}

export async function quoteOf(page: Page, id: string): Promise<QuoteJson> {
  return (await (await page.request.get(`/api/v1/quotes/${id}`)).json()) as QuoteJson;
}

/**
 * Cancels the quotes still open or expired (UC-SAL-024), the cleanup of every spec that creates one: a quote is never deleted, it
 * keeps its number; a converted one is freed by its sale's void first (the spec voids its sales before calling this).
 */
export async function cancelQuotes(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    const quote = await quoteOf(page, id);
    if (quote.status !== 'ABIERTA' && quote.status !== 'VENCIDA') continue;
    const answer = await page.request.post(`/api/v1/quotes/${id}/cancel`, {
      data: { reason: 'Limpieza de la prueba e2e' },
      headers: await headers(page, { 'If-Match': `"${quote.version}"` })
    });
    if (!answer.ok()) throw new Error(`cancelling ${quote.number} answered ${answer.status()}: ${await answer.text()}`);
  }
}
