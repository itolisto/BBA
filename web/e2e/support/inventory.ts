import { type Locator, type Page, expect } from '@playwright/test';
import { headers } from './api';

/** Product fields the specs read. */
export interface ProductJson {
  id: string;
  code: string;
  name: string;
  version: number;
  stock?: { branch: { id: string; code: string }; quantity: number }[] | null;
}

/** Transfer fields the specs read. */
export interface TransferJson {
  id: string;
  number: string;
  status: 'PENDIENTE' | 'COMPLETADO' | 'RECHAZADO';
  version: number;
  lineCount: number;
}

/**
 * Picks an option of a `bba-select` by its visible text and waits until its panel is gone (opening the next select while this one
 * is still closing loses the new panel). The click goes to the form field, as a person's does: on an empty select the floating
 * label lies over the control.
 */
export async function choose(page: Page, select: Locator, option: string): Promise<void> {
  await select.locator('mat-form-field').click();
  await page.getByRole('option', { name: option, exact: true }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

/** A product code no other product of the company has: products are never deleted (BR-INV-010). */
export const freshCode = (): string => `E2E-P-${Date.now()}`;

/** A product of the signed-in user's company by its exact code, read through the API with the page's cookies. */
export async function productByCode(page: Page, code: string): Promise<ProductJson> {
  const answer = await page.request.get(`/api/v1/products?q=${encodeURIComponent(code)}&size=200`);
  const found = ((await answer.json()) as { items: ProductJson[] }).items.find((item) => item.code === code);
  if (!found) throw new Error(`product ${code} not found`);
  return (await (await page.request.get(`/api/v1/products/${found.id}`)).json()) as ProductJson;
}

/** The quantity (thousandths) a product holds at each branch, by branch code. */
export async function stockByBranch(page: Page, code: string): Promise<Record<string, number>> {
  const product = await productByCode(page, code);
  return Object.fromEntries((product.stock ?? []).map((row) => [row.branch.code, row.quantity]));
}

/** The id of a branch of the signed-in user's company by its code, from the stock answer's columns. */
export async function branchId(page: Page, code: string): Promise<string> {
  const answer = (await (await page.request.get('/api/v1/stock?size=1')).json()) as { branches: { id: string; code: string }[] };
  const branch = answer.branches.find((item) => item.code === code);
  if (!branch) throw new Error(`branch ${code} not found`);
  return branch.id;
}

/** Creates a product through the API as [page]'s user. */
export async function createProduct(page: Page, body: Record<string, unknown>): Promise<ProductJson> {
  const answer = await page.request.post('/api/v1/products', {
    data: { origin: 'LOCAL', ...body },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`creating ${String(body['code'])} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as ProductJson;
}

/** Requests a transfer of [units] whole units of [code] from [origin] to [destination] (branch codes) as [page]'s user. */
export async function requestTransfer(page: Page, code: string, origin: string, destination: string, units: number): Promise<TransferJson> {
  const product = await productByCode(page, code);
  const answer = await page.request.post('/api/v1/stock-transfers', {
    data: {
      originBranchId: await branchId(page, origin),
      destinationBranchId: await branchId(page, destination),
      lines: [{ productId: product.id, quantity: units * 1000 }]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`requesting a transfer answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as TransferJson;
}

/** A transfer as it is now, found by its number (there is no single-transfer read: the list's search finds it). */
export async function transferByNumber(page: Page, number: string): Promise<TransferJson> {
  const answer = await page.request.get(`/api/v1/stock-transfers?q=${encodeURIComponent(number)}&size=200`);
  const found = ((await answer.json()) as { items: TransferJson[] }).items.find((item) => item.number === number);
  if (!found) throw new Error(`transfer ${number} not found`);
  return found;
}

/** Authorises ("approve") or rejects a pending transfer through the API with its current version as `If-Match`. */
export async function decide(page: Page, number: string, action: 'approve' | 'reject', reason = 'e2e: restore'): Promise<TransferJson> {
  const current = await transferByNumber(page, number);
  const answer = await page.request.post(`/api/v1/stock-transfers/${current.id}/${action}`, {
    ...(action === 'reject' ? { data: { reason } } : {}),
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} ${number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as TransferJson;
}

/** Leaves a pending transfer of a spec closed without moving stock: a spec's leftovers never wait in anyone's list. */
export async function rejectIfPending(page: Page, number: string): Promise<void> {
  if ((await transferByNumber(page, number)).status === 'PENDIENTE') await decide(page, number, 'reject');
}

/** Opening load fields the specs read (UC-INV-020). */
export interface OpeningJson {
  id: string;
  number: string;
  status: 'CONTABILIZADA' | 'ANULADA';
  version: number;
  total: number;
  entry: { id: string; number: string; reversalNumber: string | null } | null;
}

/** The counter account the specs name: 311010101 Socios, an equity posting account no system role names. */
export const OPENING_COUNTER = '311010101';

/**
 * Records an opening load (UC-INV-021) through the API as [page]'s user: at the branch [branch] (its code), dated today, one line
 * per product code with its whole units and its value in cents.
 */
export async function recordOpening(
  page: Page,
  branch: string,
  lines: readonly { code: string; units: number; cents: number }[]
): Promise<OpeningJson> {
  const products = await Promise.all(lines.map((line) => productByCode(page, line.code)));
  const accounts = (await (await page.request.get('/api/v1/accounts?family=EQUITY&size=200')).json()) as {
    items: { id: string; code: string }[];
  };
  const counter = accounts.items.find((account) => account.code === OPENING_COUNTER);
  if (!counter) throw new Error(`account ${OPENING_COUNTER} not found`);
  const answer = await page.request.post('/api/v1/stock-openings', {
    data: {
      branchId: await branchId(page, branch),
      cutDate: new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Guatemala' }).format(new Date()),
      counterAccountId: counter.id,
      lines: lines.map((line, i) => ({ productId: products[i].id, quantity: line.units * 1000, value: line.cents }))
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`recording an opening load answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as OpeningJson;
}

/**
 * Voids a live opening load (UC-INV-022) through the API as [page]'s user, who must not be its recorder: a spec's load leaves the
 * stock as it found it (loads are never deleted). Nothing to do when it is already voided.
 */
export async function voidOpeningIfLive(page: Page, id: string, reason = 'e2e: restore'): Promise<void> {
  const current = (await (await page.request.get(`/api/v1/stock-openings/${id}`)).json()) as OpeningJson;
  if (current.status !== 'CONTABILIZADA') return;
  const answer = await page.request.post(`/api/v1/stock-openings/${id}/void`, {
    data: { reason },
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`voiding opening load ${current.number} answered ${answer.status()}: ${await answer.text()}`);
}

/** Stock adjustment fields the specs read (UC-INV-031). */
export interface AdjustmentJson {
  id: string;
  number: string;
  status: 'PENDIENTE' | 'APLICADO' | 'RECHAZADO';
  version: number;
  valueIn: number | null;
  valueOut: number | null;
  entry: { id: string; number: string } | null;
  lines: { lineNo: number; direction: 'ENTRADA' | 'SALIDA'; quantity: number; value: number | null }[];
}

/**
 * Requests a stock adjustment (UC-INV-032) through the API as [page]'s user at the branch [branch] (its code): one line of [units]
 * whole units of [code], with no value. A reason's extra goes in [extra] (`countReference`, `supplierId`, ...).
 */
export async function requestAdjustment(
  page: Page,
  branch: string,
  reason: string,
  code: string,
  units: number,
  extra: Record<string, unknown> = {}
): Promise<AdjustmentJson> {
  const product = await productByCode(page, code);
  const answer = await page.request.post('/api/v1/stock-adjustments', {
    data: { branchId: await branchId(page, branch), reason, ...extra, lines: [{ productId: product.id, quantity: units * 1000 }] },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`requesting an adjustment answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as AdjustmentJson;
}

/** An adjustment as it is now (UC-INV-031). */
export async function adjustmentById(page: Page, id: string): Promise<AdjustmentJson> {
  return (await (await page.request.get(`/api/v1/stock-adjustments/${id}`)).json()) as AdjustmentJson;
}

/**
 * Approves (with [body], the missing entry values of UC-INV-033 A1, or none) or rejects (with a fixed reason) a pending adjustment
 * through the API with its current version as `If-Match` (UC-INV-033, UC-INV-034).
 */
export async function decideAdjustment(
  page: Page,
  id: string,
  action: 'approve' | 'reject',
  body?: Record<string, unknown>
): Promise<AdjustmentJson> {
  const current = await adjustmentById(page, id);
  const data = action === 'reject' ? { reason: 'e2e: restore' } : body;
  const answer = await page.request.post(`/api/v1/stock-adjustments/${id}/${action}`, {
    ...(data ? { data } : {}),
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} ${current.number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as AdjustmentJson;
}

/** Leaves a spec's pending adjustment rejected (nothing moves), so it never waits in anyone's "Autorizaciones". */
export async function rejectAdjustmentIfPending(page: Page, id: string): Promise<void> {
  if ((await adjustmentById(page, id)).status === 'PENDIENTE') await decideAdjustment(page, id, 'reject');
}
