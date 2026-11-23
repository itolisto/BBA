import { type Page } from '@playwright/test';
import { accountByCode, headers } from './api';
import { productByCode } from './inventory';
import { branchId, supplierId, todayGT } from './purchase-orders';

/** Supplier invoice fields the specs read. */
export interface InvoiceJson {
  id: string;
  number: string;
  status: 'CONTABILIZADA' | 'ANULADA';
  version: number;
  total: number;
  balance: number;
  dteSeries: string;
  dteNumber: string;
  entry: { id: string; number: string; status: string };
}

/**
 * The expense account the specs put a GASTO line on: "Papelería y útiles", a posting account that requires no dimension and that no
 * system role names (BR-PAY-009).
 */
export const EXPENSE_ACCOUNT = '612010109';

/**
 * The product and branch of the inventory lines: the seeded beans (AB-004) at 0101, 80 units over a minimum of 20, which no
 * inventory spec reads. Every invoice and void leaves its rows in that kardex for good (it is append-only), and an invoice left
 * behind could only change a figure nobody asserts; the water (AB-001) is not used, since its low stock at 0301 and its kardex
 * at 0101 are what TC-INV-001-01, TC-INV-002-01 and TC-INV-006-01 assert.
 */
export const STOCK_PRODUCT_CODE = 'AB-004';
export const STOCK_BRANCH_CODE = '0101';

/** A DTE number no other invoice of the run has (BR-PAY-002), letters, digits and dashes only. */
export const freshDte = (): string => `E2E-${Date.now()}`;

/** Records a direct invoice of one expense line through the API as [page]'s user (the accountant). */
export async function recordExpenseInvoice(page: Page, unitPrice = 112_000): Promise<InvoiceJson> {
  const account = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');
  return recordInvoice(page, {
    supplierId: await supplierId(page),
    dteSeries: 'A',
    dteNumber: freshDte(),
    invoiceDate: todayGT(),
    branchId: await branchId(page),
    vatCredit: true,
    lines: [{ kind: 'GASTO', description: 'Papelería de prueba e2e', accountId: account.id, quantity: 1_000, unitPrice }]
  });
}

/** Records an invoice through the API with a fresh `Idempotency-Key`. */
export async function recordInvoice(page: Page, body: Record<string, unknown>): Promise<InvoiceJson> {
  const answer = await page.request.post('/api/v1/supplier-invoices', {
    data: body,
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`recording an invoice answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as InvoiceJson;
}

export async function invoiceOf(page: Page, id: string): Promise<InvoiceJson> {
  return (await (await page.request.get(`/api/v1/supplier-invoices/${id}`)).json()) as InvoiceJson;
}

/** Voids an invoice as [page]'s user (the finance manager) unless it is voided already; the cleanup of every spec that records one. */
export async function voidInvoice(page: Page, id: string | null): Promise<void> {
  if (!id) return;
  const invoice = await invoiceOf(page, id);
  if (invoice.status !== 'CONTABILIZADA') return;
  const answer = await page.request.post(`/api/v1/supplier-invoices/${id}/void`, {
    data: { reason: 'Limpieza de la prueba e2e' },
    headers: await headers(page, { 'If-Match': `"${invoice.version}"` })
  });
  if (!answer.ok()) throw new Error(`voiding ${invoice.number} answered ${answer.status()}: ${await answer.text()}`);
}

/** Voids invoices newest first: an older inventory invoice cannot be voided while a later one moved its product (BR-PAY-011). */
export async function voidAll(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of [...ids].reverse()) await voidInvoice(page, id);
}

/**
 * Creates a level-2 order as [page]'s user (the purchasing assistant) for the branch where inventory invoices go: 12 units of the
 * stock product at Q450.00 and a fumigation service of Q1,500.00 (the use case's sample figures). With [serviceFirst], line 1 is two fumigations and
 * line 2 the goods: an order billed by two invoices then has its stock in the last one only, so both can be voided. An inventory
 * invoice cannot be voided once another purchase of its product at its branch followed it, even a voided one (BR-PAY-011).
 */
export async function createStockOrder(page: Page, serviceFirst = false): Promise<{ id: string; number: string }> {
  const product = await productByCode(page, STOCK_PRODUCT_CODE);
  const goods = { kind: 'INVENTARIO', productId: product.id, quantity: 12_000, unitPrice: 45_000 };
  const service = {
    kind: 'GASTO',
    description: 'Servicio de fumigación de bodega',
    quantity: serviceFirst ? 2_000 : 1_000,
    unitPrice: 150_000
  };
  const answer = await page.request.post('/api/v1/purchase-orders', {
    data: {
      orderDate: todayGT(),
      requiredDate: todayGT(),
      supplierId: await supplierId(page),
      branchId: await branchId(page, STOCK_BRANCH_CODE),
      quoteReference: 'COT-E2E',
      notes: 'Orden de prueba e2e para facturar',
      lines: serviceFirst ? [service, goods] : [goods, service]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`creating an order answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as { id: string; number: string };
}
