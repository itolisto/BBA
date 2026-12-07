import type { Page } from '@playwright/test';
import { headers } from './api';

/** An asset as UC-AST-003 answers it (the fields the specs read). */
export interface AssetJson {
  id: string;
  code: string;
  previousCode: string | null;
  description: string;
  custodian: string | null;
  status: 'ACTIVO' | 'ANULADO';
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
