import type { Page } from '@playwright/test';
import { accountByCode, headers } from './api';
import { branchId, supplierId, todayGT } from './purchase-orders';
import { type InvoiceJson, freshDte, recordInvoice } from './supplier-invoices';

/** An asset as UC-AST-003 answers it (the fields the specs read). */
export interface AssetJson {
  id: string;
  code: string;
  previousCode: string | null;
  description: string;
  custodian: string | null;
  status: 'PENDIENTE' | 'ACTIVO' | 'ANULADO';
  version: number;
}

/** The seeded opening asset with this previous code (db/seeds/130_demo_fixed_asset_classes.sql: ANT-0001..0003, company 1). */
export async function seededAsset(page: Page, previousCode: string): Promise<AssetJson> {
  const answer = await page.request.get(`/api/v1/fixed-assets?q=${encodeURIComponent(previousCode)}&status=ACTIVO`);
  const item = ((await answer.json()) as { items: AssetJson[] }).items.find((asset) => asset.previousCode === previousCode);
  if (!item) throw new Error(`no seeded asset ${previousCode}`);
  return assetOf(page, item.id);
}

export async function assetOf(page: Page, id: string): Promise<AssetJson> {
  const answer = await page.request.get(`/api/v1/fixed-assets/${id}`);
  if (!answer.ok()) throw new Error(`reading asset ${id} answered ${answer.status()}`);
  return (await answer.json()) as AssetJson;
}

/** UC-AST-005 through the API with the version stored now: a change, or the void of A2. */
export async function patchAsset(page: Page, id: string, body: Record<string, unknown>): Promise<void> {
  const asset = await assetOf(page, id);
  if (asset.status === 'ANULADO') return;
  const answer = await page.request.patch(`/api/v1/fixed-assets/${id}`, {
    data: body,
    headers: await headers(page, { 'If-Match': `"${asset.version}"` })
  });
  if (!answer.ok()) throw new Error(`changing asset ${asset.code} answered ${answer.status()}`);
}

/** Takes out the assets a spec loaded (UC-AST-005 A2): an asset is never deleted, it is voided. */
export async function voidAssets(page: Page, ids: readonly string[]): Promise<void> {
  for (const id of ids) await patchAsset(page, id, { status: 'ANULADO', reason: 'e2e' });
}

/** The asset account of the class COMP (computers, 33.33 %): an `ACTIVO_FIJO` line on it creates pending COMP assets (BR-AST-007). */
export const COMPUTER_ACCOUNT = '121010103';

/**
 * Records, as [page]'s user (the accountant, `supplier_invoice.post`), a direct invoice dated today with one `ACTIVO_FIJO` line of
 * [units] laptops at Q5,600.00 each on the computers' account: posting it creates one `PENDIENTE` asset per unit (BR-AST-005).
 * The spec voids it in `finally` as the finance manager, which voids its assets too (BR-AST-013).
 */
export async function recordAssetInvoice(page: Page, description: string, units = 1): Promise<InvoiceJson> {
  const account = await accountByCode(page, COMPUTER_ACCOUNT, 'ASSET');
  return recordInvoice(page, {
    supplierId: await supplierId(page),
    dteType: 'FACT',
    dteSeries: 'A',
    dteNumber: freshDte(),
    invoiceDate: todayGT(),
    branchId: await branchId(page),
    vatCredit: true,
    lines: [{ kind: 'ACTIVO_FIJO', description, accountId: account.id, quantity: units * 1_000, unitPrice: 560_000 }]
  });
}

/** The pending assets an invoice created (UC-AST-002 `status=PENDIENTE&invoiceId=`), in code order. */
export async function pendingAssetsOf(page: Page, invoiceId: string): Promise<AssetJson[]> {
  const answer = await page.request.get(`/api/v1/fixed-assets?status=PENDIENTE&invoiceId=${invoiceId}`);
  return ((await answer.json()) as { items: AssetJson[] }).items;
}

/** A depreciation run as UC-AST-007 answers it (the fields the specs read). */
export interface RunJson {
  id: string;
  year: number;
  month: number;
  status: 'CONTABILIZADA' | 'ANULADA';
  assetCount: number;
  total: number;
  entry: { id: string; number: string };
  version: number;
}

/** A month waiting for its depreciation (UC-AST-008 `waiting`). */
export interface WaitingJson {
  year: number;
  month: number;
  assets: number;
}

/** UC-AST-008 through the API: the months waiting and the live runs, newest month first. */
export async function depreciationOf(page: Page): Promise<{ waiting: WaitingJson[]; items: RunJson[] }> {
  const answer = await page.request.get('/api/v1/depreciation-runs?status=CONTABILIZADA&size=200');
  if (!answer.ok()) throw new Error(`listing depreciation runs answered ${answer.status()}`);
  return (await answer.json()) as { waiting: WaitingJson[]; items: RunJson[] };
}

/** UC-AST-007 through the API as [page]'s user (the accountant, `depreciation.post`): the oldest waiting month's run. */
export async function generateOldest(page: Page): Promise<RunJson> {
  const { waiting } = await depreciationOf(page);
  if (waiting.length === 0) throw new Error('no month waits for its depreciation');
  const answer = await page.request.post('/api/v1/depreciation-runs', {
    data: { year: waiting[0].year, month: waiting[0].month },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`generating the depreciation answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as RunJson;
}

/**
 * UC-AST-009 through the API as [page]'s user (the finance manager, `depreciation.void`; never the generator, BR-APR-007): the
 * cleanup of every spec that generates a run. A run voided already, or not found, is left alone.
 */
export async function voidRun(page: Page, id: string | null): Promise<void> {
  if (!id) return;
  const found = (await depreciationOf(page)).items.find((item) => item.id === id);
  if (!found) return;
  const answer = await page.request.post(`/api/v1/depreciation-runs/${id}/void`, {
    data: { reason: 'Limpieza de la prueba e2e' },
    headers: await headers(page, { 'If-Match': `"${found.version}"` })
  });
  if (!answer.ok()) throw new Error(`voiding the run of ${found.month}/${found.year} answered ${answer.status()}: ${await answer.text()}`);
}

/** A month as the screen shows it: `MM/YYYY`. */
export const monthLabel = (year: number, month: number): string => `${String(month).padStart(2, '0')}/${year}`;
