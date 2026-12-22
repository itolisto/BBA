import { expect, test } from '@playwright/test';
import { depreciationOf, generateOldest, monthLabel, seededAsset, voidRun } from './support/assets';
import { openMenuEntry } from './support/menu';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 19a stage 4 (UC-AST-003, 007, 008, 009): "Depreciación" in the first demo company. Its three seeded opening assets
// (db/seeds/130_demo_fixed_asset_classes.sql) are depreciated through 12/2025 and 2026 is open (050_demo_periods.sql), so January
// 2026 waits for its run with three assets. The accountant (contador@: depreciation.post) generates; the finance manager
// (finanzas@: depreciation.void, never the generator, BR-APR-007) voids. Every run a spec generates is voided in `finally`, which
// puts the month back among those waiting and the assets' accumulated depreciation back where the seeds left it.

test.describe('UC-AST-008 List depreciation runs and the months waiting', () => {
  test('TC-AST-008-03 the screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    const { waiting } = await depreciationOf(page);
    expect(waiting.length).toBeGreaterThan(0);
    await openMenuEntry(page, 'depreciation');
    await expect(page).toHaveURL(/\/activos-fijos\/depreciacion$/);
    const rows = page.getByTestId('waiting-row');
    await expect(rows).toHaveCount(waiting.length);
    await expect(rows.first()).toContainText(monthLabel(waiting[0].year, waiting[0].month));
    await expect(rows.first()).toContainText(String(waiting[0].assets));
    await expect(rows.first().getByTestId('generate')).toBeVisible();
    await expect(rows.first().getByTestId('generate').getByRole('button')).toBeEnabled();
    // Only the oldest month can be generated: the others say which one to generate first (ASSETS-01).
    if (waiting.length > 1) {
      await expect(rows.nth(1).getByTestId('generate').getByRole('button')).toBeDisabled();
      await expect(rows.nth(1).getByTestId('generate-blocked')).toContainText('Genere antes');
    }

    await page.getByTestId('run-status-filter').locator('mat-form-field').click();
    await page.getByRole('option', { name: 'Anulada', exact: true }).click();
    await expect(page).toHaveURL(/estado=ANULADA/);
  });
});

test.describe("UC-AST-007 Generate a month's depreciation", () => {
  test('TC-AST-007-07 generate on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let runId: string | null = null;
    try {
      const { waiting } = await depreciationOf(page);
      const oldest = waiting[0];
      const label = monthLabel(oldest.year, oldest.month);
      await openMenuEntry(page, 'depreciation');
      await page.getByTestId('waiting-row').first().getByTestId('generate').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog).toContainText(`¿Generar la depreciación de ${label}?`);
      await dialog.getByRole('button', { name: 'Generar', exact: true }).click();
      await expect(dialog).toHaveCount(0);
      // The run is looked up first, so `finally` voids it even if an assertion below fails.
      const run = (await depreciationOf(page)).items.find((item) => item.year === oldest.year && item.month === oldest.month);
      runId = run?.id ?? null;
      expect(run).toBeDefined();
      await expect(page.getByText(new RegExp(`Depreciación generada: ${oldest.assets} activos, `))).toBeVisible();
      const row = page.locator(`[data-testid="run-row"][data-status="CONTABILIZADA"]`).first();
      await expect(row).toContainText(label);
      await expect(row.getByTestId('run-entry')).toHaveText(run!.entry.number);
      // The accountant generates but does not void (no depreciation.void).
      await expect(row.getByTestId('void-run')).toHaveCount(0);
      // The month is no longer waiting.
      await expect(
        page.locator(`[data-testid="waiting-row"][data-month="${oldest.year}-${String(oldest.month).padStart(2, '0')}"]`)
      ).toHaveCount(0);
    } finally {
      await voidRun(finance, runId);
      await finance.context().close();
    }
  });
});

test.describe('UC-AST-003 View an asset', () => {
  test('TC-AST-003-07 the month-by-month depreciation and its entry', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let runId: string | null = null;
    try {
      const run = await generateOldest(page);
      runId = run.id;
      const server = await seededAsset(page, 'ANT-0002');
      await page.goto(`/activos-fijos/maestro/${server.id}`);
      const month = page.getByTestId('depreciation-row');
      await expect(month).toHaveCount(1);
      await expect(month).toContainText(monthLabel(run.year, run.month));
      // A depreciated asset keeps its figures (UC-AST-005 E12): the page says so, and its void is not offered.
      await expect(page.getByTestId('frozen-note')).toBeVisible();
      await expect(page.getByTestId('void')).toHaveCount(0);

      // The entry, and from it back to "Depreciación" (the journal page's document link).
      await month.getByRole('link', { name: run.entry.number }).click();
      await expect(page).toHaveURL(new RegExp(`/contabilidad/partidas/${run.entry.id}$`));
      await page.getByTestId('document-link').click();
      await expect(page).toHaveURL(/\/activos-fijos\/depreciacion$/);
    } finally {
      await voidRun(finance, runId);
      await finance.context().close();
    }
  });
});

test.describe('UC-AST-009 Void a depreciation run', () => {
  test('TC-AST-009-04 void on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let runId: string | null = null;
    try {
      const run = await generateOldest(page);
      runId = run.id;
      const label = monthLabel(run.year, run.month);
      const key = `${run.year}-${String(run.month).padStart(2, '0')}`;

      await openMenuEntry(finance, 'depreciation');
      // The finance manager voids but does not generate (no depreciation.post).
      await expect(finance.getByTestId('generate')).toHaveCount(0);
      const row = finance.locator(`[data-testid="run-row"][data-month="${key}"][data-status="CONTABILIZADA"]`);
      await row.getByTestId('void-run').click();
      await expect(finance.getByRole('dialog')).toContainText(`¿Anular la depreciación de ${label}?`);
      await confirmDialog(finance, 'Anular', 'Prueba e2e: depreciación generada por error');
      await expect(finance.getByText('Depreciación anulada.')).toBeVisible();
      await expect(finance.locator(`[data-testid="waiting-row"][data-month="${key}"]`)).toBeVisible();
      await expect(row).toHaveCount(0);
      const voided = finance.locator(`[data-testid="run-row"][data-month="${key}"][data-status="ANULADA"]`).first();
      await expect(voided.getByTestId('run-void-reason')).toHaveText('Prueba e2e: depreciación generada por error');
    } finally {
      await voidRun(finance, runId);
      await finance.context().close();
    }
  });
});
