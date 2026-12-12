import { type Browser, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { openMenuEntry } from './support/menu';
import { BRANCH, PRODUCT_CODE, confirmDialog, pick, todayGT } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { act, personPage, requestSupplier } from './support/suppliers';

// Slice 16c (web): the import files, UC-PUR-020, -022, -024 and -025. The spec makes its own supplier from abroad (no demo one is
// seeded): requested by the purchasing assistant, validated by the reviewer and approved by the logistics manager (BR-APR-002), and
// deactivated in `finally` once its file is cancelled (a supplier with an open file is not inactivated, SUP_HAS_OPEN_IMPORTS).
// Assumptions of the seeds and the stack: the admin holds `import_file.create`, `supplier_invoice.post` and `supplier_invoice.void`
// (so it records the DUCA and sees the void barred, BR-APR-007), the finance manager holds the void, and a US dollar rate is stored
// for today or the 7 days before: when none is, the spec records one as the accountant and voids it at the end (after the DUCA,
// whose rate is never voided while it is live, INT_RATE_IN_USE). The DUCA number is fresh each run (unique per company).

const freshForeignTaxId = (): string => `E2E${Date.now().toString(36).toUpperCase()}`;

interface FileJson {
  id: string;
  number: string;
  version: number;
  status: string;
  rate: string | null;
  duca: { id: string; version: number; status: string } | null;
}

/** A supplier from abroad, approved by the first company's three people, as [purchasing] requests it. */
async function foreignSupplier(browser: Browser, purchasing: Page): Promise<{ id: string; legalName: string }> {
  const name = `Exportadora e2e ${Date.now()}`;
  const requested = await requestSupplier(purchasing, name, {
    nit: undefined,
    origin: 'EXTERIOR',
    country: 'US',
    foreignTaxId: freshForeignTaxId(),
    isrRegime: 'NO_RESIDENTE',
    vatRegime: 'NO_APLICA'
  });
  await act(await personPage(browser, USERS.reviewer), requested.id, 'validate');
  await act(await personPage(browser, USERS.logistics), requested.id, 'approve');
  return { id: requested.id, legalName: name };
}

/** The id of a stored rate to void at the end, or null when the demo already had one for the DUCA's date. */
async function ensureRate(accountant: Page): Promise<string | null> {
  const today = new Date(`${todayGT()}T12:00:00Z`);
  const from = new Date(today);
  from.setUTCDate(from.getUTCDate() - 7);
  const answer = await accountant.request.get(`/api/v1/exchange-rates?from=${from.toISOString().slice(0, 10)}&to=${todayGT()}&size=50`);
  const items = ((await answer.json()) as { items: { rateDate: string; status: string }[] }).items;
  if (items.some((rate) => rate.status !== 'VOIDED')) return null;
  const created = await accountant.request.post('/api/v1/exchange-rates', {
    headers: await headers(accountant, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { currency: 'USD', rateDate: todayGT(), rate: '7.75', source: 'MANUAL', sourceNote: 'Prueba e2e de importaciones' }
  });
  if (created.status() !== 201) throw new Error(`recording a rate answered ${created.status()}: ${await created.text()}`);
  return ((await created.json()) as { id: string }).id;
}

async function fileOf(page: Page, id: string): Promise<FileJson> {
  return (await (await page.request.get(`/api/v1/import-files/${id}`)).json()) as FileJson;
}

/** Leaves the file, the rate and the supplier as the demo had them: DUCA voided by [finance], file cancelled, rate voided, supplier inactive. */
async function clean(
  admin: Page,
  finance: Page,
  accountant: Page,
  fileId: string | null,
  rateId: string | null,
  supplierId: string | null
): Promise<void> {
  if (fileId) {
    let file = await fileOf(admin, fileId);
    if (file.duca && file.duca.status === 'CONTABILIZADA') {
      const voided = await finance.request.post(`/api/v1/import-ducas/${file.duca.id}/void`, {
        data: { reason: 'Limpieza de la prueba e2e' },
        headers: await headers(finance, { 'If-Match': `"${file.duca.version}"` })
      });
      if (!voided.ok()) throw new Error(`voiding the DUCA answered ${voided.status()}: ${await voided.text()}`);
      file = await fileOf(admin, fileId);
    }
    if (file.status === 'ABIERTO') {
      await admin.request.post(`/api/v1/import-files/${fileId}/cancel`, {
        data: { reason: 'Limpieza de la prueba e2e' },
        headers: await headers(admin, { 'If-Match': `"${file.version}"` })
      });
    }
  }
  if (rateId) {
    await finance.request.post(`/api/v1/exchange-rates/${rateId}/void`, {
      data: { reason: 'Limpieza de la prueba e2e' },
      headers: await headers(finance)
    });
  }
  if (supplierId) await act(admin, supplierId, 'deactivate', { reason: 'Limpieza de la prueba e2e' }).catch(() => undefined);
}

test.describe('UC-PUR-022 Open an import file; UC-PUR-020 List; UC-PUR-024 Record the DUCA; UC-PUR-025 Void it', () => {
  test('TC-PUR-022-01 a file opens on screen, TC-PUR-020-01 it is listed, TC-PUR-024-01 and TC-PUR-025-01 its DUCA is recorded and voided', async ({
    page,
    browser
  }) => {
    test.setTimeout(180_000);
    const purchasing = await personPage(browser, USERS.purchasing);
    const finance = await personPage(browser, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    await signIn(page, USERS.admin);
    let fileId: string | null = null;
    let rateId: string | null = null;
    let supplierId: string | null = null;
    try {
      const supplier = await foreignSupplier(browser, purchasing);
      supplierId = supplier.id;
      rateId = await ensureRate(accountant);

      // TC-PUR-022-01: the form, with one line in dollars.
      await openMenuEntry(page, 'imports');
      await expect(page.getByRole('heading', { name: 'Importaciones', level: 1 })).toBeVisible();
      await page.getByTestId('new-import-file').click();
      await expect(page).toHaveURL(/\/compras\/importaciones\/nuevo$/);
      await pick(page, page, 'Proveedor del exterior', supplier.legalName);
      await pick(page, page, 'Sucursal', BRANCH);
      await page.getByTestId('import-shipment').getByRole('textbox').fill(`BL-E2E-${Date.now()}`);
      const row = page.getByTestId('import-form-lines').locator('tbody tr').first();
      await pick(page, row, 'Producto', PRODUCT_CODE);
      await row.getByTestId('line-quantity').getByRole('textbox').fill('10');
      await row.getByTestId('line-amount').getByRole('textbox').fill('250.00');
      await expect(page.getByTestId('import-form-total')).toContainText('250.00');
      await page.getByTestId('import-save').click();
      await expect(page.getByText(/Expediente IMP-\d{4}-\d{6} abierto\./)).toBeVisible();
      await expect(page).toHaveURL(/\/compras\/importaciones\/[0-9a-f-]{36}$/);
      fileId = page.url().split('/').pop()!;
      const opened = await fileOf(page, fileId);
      await expect(page.getByRole('heading', { level: 1 })).toHaveText(opened.number);
      await expect(page.getByTestId('import-status')).toHaveText('Abierto');
      await expect(page.getByTestId('no-duca-note')).toBeVisible();
      expect(opened.rate).toBeNull();

      // TC-PUR-020-01: the list finds it, open, with its total and no rate yet.
      await page.goto('/compras/importaciones');
      const listed = page.getByTestId('import-files').locator(`tr[data-number="${opened.number}"]`);
      await expect(listed).toBeVisible();
      await expect(listed.getByTestId('import-status')).toHaveText('Abierto');
      await expect(listed.getByTestId('import-total')).toContainText('250.00');
      await listed.getByTestId('import-link').click();
      await expect(page).toHaveURL(new RegExp(`/compras/importaciones/${fileId}$`));

      // TC-PUR-027-02 (slice 16d): with no DUCA and no merchandise invoiced the control tab says what fails, and the API
      // refuses the request (the dialog stays with its error); the close itself needs documents the spec does not build.
      await page.goto(`/compras/importaciones/${fileId}?vista=control`);
      await expect(page.getByTestId('import-checks')).toBeVisible();
      await expect(page.getByTestId('import-checks').locator('[data-check="DUCA_MISSING"]').getByTestId('check-result')).toContainText(
        'No cumple'
      );
      await expect(page.getByTestId('request-close')).toBeVisible();
      await page.goto(`/compras/importaciones/${fileId}`);

      // TC-PUR-024-01: the DUCA is recorded; the file takes the stored rate.
      await page.getByTestId('record-duca').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('duca-number').getByRole('textbox').fill(`DUCA-E2E-${Date.now()}`);
      await dialog.getByTestId('duca-dai').getByRole('textbox').fill('100.00');
      await dialog.getByTestId('duca-iva').getByRole('textbox').fill('300.00');
      await dialog.getByTestId('duca-save').click();
      await expect(page.getByText(/DUCA DUCA-E2E-\d+ registrada\./)).toBeVisible();
      await expect(page.getByTestId('duca-data')).toBeVisible();
      await expect(page.getByTestId('record-duca')).toHaveCount(0);
      const withDuca = await fileOf(page, fileId);
      expect(withDuca.rate).not.toBeNull();

      // TC-PUR-025-01: the person who recorded it may not void it; another one does, with a reason.
      // `bba-button` is a custom element: the disabled state is its inner button's.
      await expect(page.getByTestId('void-duca').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('void-barred')).toBeVisible();
      await finance.goto(`/compras/importaciones/${fileId}`);
      await finance.getByTestId('void-duca').click();
      await confirmDialog(finance, 'Anular DUCA', 'DUCA digitada por error (e2e)');
      await expect(finance.getByText(/DUCA DUCA-E2E-\d+ anulada\./)).toBeVisible();
      await expect(finance.getByTestId('no-duca')).toBeVisible();
      await expect(finance.getByTestId('duca-history')).toBeVisible();
      expect((await fileOf(finance, fileId)).rate).toBeNull();
    } finally {
      await clean(page, finance, accountant, fileId, rateId, supplierId);
    }
  });
});
