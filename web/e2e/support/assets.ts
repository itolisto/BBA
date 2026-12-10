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

/** The id of a dimension value of the first company by its code. */
async function dimensionValue(page: Page, kind: 'branches' | 'cost-centers', code: string): Promise<string> {
  const answer = await page.request.get(`/api/v1/dimensions/${kind}?active=true&size=200`);
  const found = ((await answer.json()) as { items: { id: string; code: string }[] }).items.find((item) => item.code === code);
  if (!found) throw new Error(`${kind} ${code} not found`);
  return found.id;
}

/**
 * UC-AST-004 through the API as [page]'s user (the accountant): an invoice's first pending asset completed at ASTRA Zona 12 (0101)
 * · Tecnología (06), starting the month after its acquisition (today), so no month waits for its depreciation and its write-off is
 * approved at once (BR-AST-018). Slice 19b's specs move only such assets of their own, never the seeded ones the depreciation specs
 * count.
 */
export async function completeInvoiceAsset(page: Page, invoiceId: string): Promise<AssetJson> {
  const [pending] = await pendingAssetsOf(page, invoiceId);
  const raw = (await (await page.request.get(`/api/v1/fixed-assets/${pending.id}`)).json()) as {
    class: { id: string };
    acquisitionDate: string;
    version: number;
  };
  const [year, month] = raw.acquisitionDate.split('-').map(Number);
  const startMonth = month === 12 ? `${year + 1}-01` : `${year}-${String(month + 1).padStart(2, '0')}`;
  const answer = await page.request.post(`/api/v1/fixed-assets/${pending.id}/complete`, {
    data: {
      classId: raw.class.id,
      branchId: await dimensionValue(page, 'branches', '0101'),
      costCenterId: await dimensionValue(page, 'cost-centers', '06'),
      businessLineId: null,
      startMonth
    },
    headers: await headers(page, { 'If-Match': `"${raw.version}"` })
  });
  if (!answer.ok()) throw new Error(`completing ${pending.code} answered ${answer.status()}: ${await answer.text()}`);
  return assetOf(page, pending.id);
}

/** A movement as UC-AST-012 answers it (the fields the specs read). */
export interface MovementJson {
  id: string;
  code: string;
  kind: 'TRASLADO' | 'BAJA' | 'VENTA';
  status: 'PENDIENTE' | 'APROBADO' | 'RECHAZADO' | 'ANULADO' | 'APLICADO' | 'CANCELADO';
  version: number;
  asset: { id: string; code: string; description: string };
  writeOff?: { bookValue: number | null; entry: { id: string; number: string } | null } | null;
  sale?: { saleId: string | null } | null;
}

/** UC-AST-011 through the API as [page]'s user (the accountant): a transfer to Escuintla (0201) · Operaciones (03), or a write-off. */
export async function requestMovement(page: Page, assetId: string, kind: 'TRASLADO' | 'BAJA' | 'VENTA'): Promise<MovementJson> {
  const body =
    kind === 'VENTA'
      ? { assetId, kind, reason: 'Prueba e2e: equipo de reemplazo', price: 450_000 }
      : kind === 'TRASLADO'
        ? {
            assetId,
            kind,
            reason: 'Prueba e2e: reasignación',
            toBranchId: await dimensionValue(page, 'branches', '0201'),
            toCostCenterId: await dimensionValue(page, 'cost-centers', '03')
          }
        : { assetId, kind, reason: 'Prueba e2e: equipo robado', cause: 'ROBO', occurredOn: todayGT(), evidenceReference: 'Denuncia E2E-1' };
  const answer = await page.request.post('/api/v1/fixed-asset-movements', {
    data: body,
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`requesting a ${kind} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as MovementJson;
}

/** UC-AST-012 through the API: an asset's movements, newest first. */
export async function movementsOf(page: Page, assetId: string): Promise<MovementJson[]> {
  const answer = await page.request.get(`/api/v1/fixed-asset-movements?assetId=${assetId}&size=200`);
  if (!answer.ok()) throw new Error(`listing movements answered ${answer.status()}`);
  return ((await answer.json()) as { items: MovementJson[] }).items;
}

/** UC-AST-013 through the API as [page]'s user (the finance manager: never the requester, BR-APR-002). */
export async function approveMovement(page: Page, movement: MovementJson): Promise<MovementJson> {
  const answer = await page.request.post(`/api/v1/fixed-asset-movements/${movement.id}/approve`, {
    headers: await headers(page, { 'If-Match': `"${movement.version}"` })
  });
  if (!answer.ok()) throw new Error(`approving ${movement.code} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as MovementJson;
}

/**
 * The cleanup of every movement spec, as [page]'s user (the finance manager, who requested none of them): a waiting movement of the
 * asset rejected (UC-AST-014) and an approved write-off voided (UC-AST-015), so its invoice can be voided after (UC-PAY-004 E16, E17).
 */
export async function settleMovements(page: Page, assetId: string | null): Promise<void> {
  if (!assetId) return;
  for (const m of await movementsOf(page, assetId)) {
    const action =
      m.status === 'PENDIENTE'
        ? 'reject'
        : m.kind === 'BAJA' && m.status === 'APROBADO'
          ? 'void'
          : m.kind === 'VENTA' && m.status === 'APROBADO'
            ? 'cancel'
            : null;
    if (!action) continue;
    const answer = await page.request.post(`/api/v1/fixed-asset-movements/${m.id}/${action}`, {
      data: { reason: 'Limpieza de la prueba e2e' },
      headers: await headers(page, { 'If-Match': `"${m.version}"` })
    });
    if (!answer.ok()) throw new Error(`${action} of ${m.code} answered ${answer.status()}: ${await answer.text()}`);
  }
}
