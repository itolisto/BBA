import { expect, test } from '@playwright/test';
import { patchAsset, seededAsset } from './support/assets';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// Slice 19a (UC-AST-001, 002, 003, 005): the classes, the master, the location view and an asset's page, as the first company's
// accountant (contador@: fixed_asset.read, .update and .import) on the three seeded opening assets of
// db/seeds/130_demo_fixed_asset_classes.sql (ANT-0001 the Hilux, VEH, 0101 · 03; ANT-0002 the server, COMP, 0101 · 06; ANT-0003 the
// desks, MOB, 0201 · 01). The only change, a custodian, is put back in `finally`.

test.describe('UC-AST-001 List asset classes, rates and accounts', () => {
  test('TC-AST-001-01 the classes on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'fixed-assets');
    await expect(page).toHaveURL(/\/activos-fijos\/maestro$/);
    // The classes are a tab of the master since the UX audit (ASSETS-03): the assets come first.
    await page.getByTestId('tab-classes').click();
    await expect(page).toHaveURL(/vista=clases/);
    const classes = page.getByTestId('classes');
    await expect(classes.getByTestId('class-row')).toHaveCount(9);
    const computers = classes.locator('[data-testid="class-row"][data-code="COMP"]');
    await expect(computers.getByTestId('class-rate')).toHaveText('33.33 %');
    await expect(computers.getByTestId('class-asset-account')).toHaveText('121010103');
  });
});

test.describe('UC-AST-002 List assets: the master and the location view', () => {
  test('TC-AST-002-01 the master on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'fixed-assets');
    await expect(page.getByTestId('asset-count')).toHaveText('3 activos');
    await expect(page.getByTestId('asset-row')).toHaveCount(3);
    await expect(page.locator('[data-testid="asset-row"]').first().getByTestId('asset-book-value')).not.toHaveText('');

    await page.getByTestId('asset-search').getByRole('searchbox').fill('hilux');
    await expect(page).toHaveURL(/q=hilux/);
    await expect(page.getByTestId('asset-count')).toHaveText('1 activo');
    await expect(page.getByTestId('asset-row')).toHaveCount(1);
    await expect(page.getByTestId('asset-row')).toContainText('Hilux');
  });

  test('TC-AST-002-02 the location view on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'assets-by-location');
    await expect(page).toHaveURL(/\/activos-fijos\/ubicacion$/);
    // Branch, then cost centre: 0101 · 03 (the Hilux), 0101 · 06 (the server), 0201 · 01 (the desks).
    const places = page.getByTestId('place-row');
    await expect(places).toHaveCount(3);
    await expect(places.nth(0)).toContainText(/^0101 .* · 03 Operaciones$/);
    await expect(places.nth(1)).toContainText(/^0101 .* · 06 Tecnología$/);
    await expect(places.nth(2)).toContainText(/^0201 .* · 01 Administración$/);
    const codes = await page.getByTestId('asset-row').evaluateAll((rows) => rows.map((row) => row.getAttribute('data-code')));
    expect(codes).toEqual(['AF-2026-000001', 'AF-2026-000002', 'AF-2026-000003']);
  });
});

test.describe('UC-AST-003 View an asset', () => {
  test('TC-AST-003-01 the asset page', async ({ page }) => {
    await signIn(page, USERS.contador);
    const server = await seededAsset(page, 'ANT-0002');
    await openMenuEntry(page, 'fixed-assets');
    await page.locator(`[data-testid="asset-row"][data-code="${server.code}"]`).getByTestId('asset-link').click();
    await expect(page).toHaveURL(new RegExp(`/activos-fijos/maestro/${server.id}$`));
    await expect(page.getByRole('heading', { name: server.code, level: 1 })).toBeVisible();
    await expect(page.getByTestId('asset-status')).toHaveText('Activo');
    const values = page.getByTestId('asset-values');
    await expect(values).toContainText('21,002.10');
    await expect(values).toContainText('12/2025');
    await expect(page.getByTestId('asset-accounts')).toContainText('121010103');
    await expect(page.getByTestId('depreciation-empty')).toBeVisible();
  });
});

test.describe('UC-AST-005 Change an asset, or void a mistaken opening asset', () => {
  test('TC-AST-005-01 edit on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    const desks = await seededAsset(page, 'ANT-0003');
    try {
      await page.goto(`/activos-fijos/maestro/${desks.id}`);
      await page.getByTestId('edit').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('custodian').getByRole('textbox').fill('Recepción e2e');
      await dialog.getByTestId('save-asset').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByText('Activo actualizado.')).toBeVisible();
      await expect(page.getByTestId('asset-data')).toContainText('Recepción e2e');
      // The accountant, who did not load it (the seeds name no loader), may void it (A2, E13); the button is there, the void
      // itself is TC-AST-006-01's in the second company.
      await expect(page.getByTestId('void')).toBeVisible();
    } finally {
      await patchAsset(page, desks.id, { custodian: desks.custodian });
    }
  });
});
