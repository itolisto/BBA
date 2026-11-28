import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { type Page, expect } from '@playwright/test';
import { accountByCode, headers } from './api';
import { todayGT } from './purchase-orders';
import { EXPENSE_ACCOUNT, voidAll } from './supplier-invoices';

// Increment 10b: SAT's received DTEs (UC-INT-001..006). The fixtures in e2e/fixtures are synthetic CSV files shaped as the use case's
// alias table says (SAT's real export has not been seen yet). A DTE is imported once per company and a discard is terminal
// (BR-INT-007), so every test stamps its own copy of a fixture with a run mark in the DTEs' numbers, today's date and, where the
// fixture asks, a fresh authorisation and a NIT no supplier has. In `finally` the spec voids what it recorded (as the finance
// manager) and discards every row left pending, so the analysis of later batches is not affected; a batch itself is never deleted.

/** The seeded active suppliers the fixtures name (db/seeds/080): both `GENERAL_12`, no ISR withholding, no debit account. */
export const STUDENT = { nit: '1234567K', name: 'Papelería y Suministros El Estudiante' };
export const ECONOMICA = { nit: '45871236', name: 'Distribuidora La Económica, S.A.' };

export interface DteRowJson {
  id: string;
  version: number;
  position: number;
  number: string;
  status: string;
  bulkReady: boolean;
  invoice: { id: string; number: string; status: string } | null;
  issues: { code: string; params: Record<string, unknown> }[];
}

export interface DteBatchJson {
  id: string;
  version: number;
  fileName: string;
  rowCount: number;
  counts: Record<string, number> | null;
  rows: { items: DteRowJson[]; page: { hasNext: boolean; total?: number } } | null;
}

export interface Stamped {
  /** The file's bytes, its name and the marks written into it. */
  readonly buffer: Buffer;
  readonly name: string;
  readonly run: string;
  readonly unknownNit: string;
  readonly authorization: string;
}

/** Today in Guatemala as SAT's export writes a date: `DD/MM/YYYY`. */
const todayText = (): string => todayGT().split('-').reverse().join('/');

/** A copy of e2e/fixtures/[fixture].csv with its marks filled in: `{RUN}`, `{TODAY}`, `{AUTH}`, `{UNKNOWN_NIT}`. */
export function stamped(fixture: string): Stamped {
  const run = Date.now().toString(36).toUpperCase();
  const unknownNit = `9${String(Math.floor(Math.random() * 100_000_000)).padStart(8, '0')}`;
  const authorization = crypto.randomUUID();
  const text = readFileSync(join(__dirname, '..', 'fixtures', `${fixture}.csv`), 'utf8')
    .replaceAll('{RUN}', run)
    .replaceAll('{TODAY}', todayText())
    .replaceAll('{AUTH}', authorization)
    .replaceAll('{UNKNOWN_NIT}', unknownNit);
  return { buffer: Buffer.from(text, 'utf8'), name: `${fixture}-${run}.csv`, run, unknownNit, authorization };
}

/** UC-INT-002 on screen: the file chosen on "Importar archivo de SAT", "Importar"; answers the new batch's id. */
export async function importOnScreen(page: Page, file: Stamped): Promise<string> {
  await page.goto('/integraciones/dte-recibidos/importar');
  await page.locator('input[type=file]').setInputFiles({ name: file.name, mimeType: 'text/csv', buffer: file.buffer });
  await expect(page.getByTestId('import-preview')).toBeVisible();
  await page.getByTestId('do-import').click();
  await expect(page).toHaveURL(/\/integraciones\/dte-recibidos\/[0-9a-f-]{36}(\?.*)?$/);
  return new URL(page.url()).pathname.split('/').pop()!;
}

/** The batch with every row (UC-INT-003), in file order. */
export async function batchOf(page: Page, id: string): Promise<DteBatchJson> {
  const answer = await page.request.get(`/api/v1/dte-batches/${id}?sort=position&size=200`);
  if (!answer.ok()) throw new Error(`reading batch ${id} answered ${answer.status()}`);
  return (await answer.json()) as DteBatchJson;
}

/** The row of [batch] whose DTE number starts with [prefix] (`301-`). */
export function rowByNumber(batch: DteBatchJson, prefix: string): DteRowJson {
  const row = batch.rows?.items.find((item) => item.number.startsWith(prefix));
  if (!row) throw new Error(`no row ${prefix} in batch ${batch.id}`);
  return row;
}

/**
 * The cleanup of every spec that imports: the invoices its rows recorded voided by the finance manager ([finance]), then every row
 * still open discarded by the accountant ([page]) with its fresh version (UC-INT-006).
 */
export async function cleanBatches(page: Page, finance: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    const before = await batchOf(page, id);
    await voidAll(
      finance,
      (before.rows?.items ?? []).filter((row) => row.invoice?.status === 'CONTABILIZADA').map((row) => row.invoice!.id)
    );
    const after = await batchOf(page, id);
    for (const row of after.rows?.items ?? []) {
      if (row.status === 'DESCARTADA' || row.status === 'REGISTRADA') continue;
      const answer = await page.request.post(`/api/v1/dte-batches/${id}/rows/${row.id}/discard`, {
        data: { reason: 'Limpieza de la prueba e2e' },
        headers: await headers(page, { 'If-Match': `"${row.version}"` })
      });
      if (!answer.ok()) throw new Error(`discarding row ${row.number} answered ${answer.status()}: ${await answer.text()}`);
    }
  }
}

interface SupplierJson {
  id: string;
  version: number;
  nit: string;
  debitAccount: { id: string } | null;
}

async function supplierByNit(page: Page, nit: string): Promise<SupplierJson> {
  const answer = await page.request.get(`/api/v1/suppliers?q=${nit}&size=200`);
  const found = ((await answer.json()) as { items: SupplierJson[] }).items.find((item) => item.nit === nit);
  if (!found) throw new Error(`supplier ${nit} not found`);
  return (await (await page.request.get(`/api/v1/suppliers/${found.id}`)).json()) as SupplierJson;
}

/**
 * Names the expense account the specs post to ("Papelería y útiles") as the debit account of the seeded suppliers [nits], as
 * [admin], so their ready rows are ready for bulk (BR-INT-005). A debit account is saved in place (UC-SUP-004: no new round).
 */
export async function giveDebitAccount(admin: Page, nits: readonly string[]): Promise<void> {
  const account = await accountByCode(admin, EXPENSE_ACCOUNT, 'EXPENSE');
  for (const nit of nits) await patchDebit(admin, nit, account.id);
}

/** Puts the seeded suppliers' debit account back to none, as seeded. */
export async function takeDebitAccount(admin: Page, nits: readonly string[]): Promise<void> {
  for (const nit of nits) await patchDebit(admin, nit, null);
}

async function patchDebit(admin: Page, nit: string, accountId: string | null): Promise<void> {
  const supplier = await supplierByNit(admin, nit);
  if ((supplier.debitAccount?.id ?? null) === accountId) return;
  const answer = await admin.request.patch(`/api/v1/suppliers/${supplier.id}`, {
    data: { debitAccountId: accountId },
    headers: await headers(admin, { 'If-Match': `"${supplier.version}"` })
  });
  if (!answer.ok()) throw new Error(`setting the debit account of ${nit} answered ${answer.status()}: ${await answer.text()}`);
  const after = (await answer.json()) as { status: string };
  if (after.status !== 'ACTIVO') throw new Error(`the supplier ${nit} left ACTIVO (${after.status})`);
}
