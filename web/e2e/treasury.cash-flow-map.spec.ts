import { expect, test } from '@playwright/test';
import { clearMapRow, mapRowOf } from './support/cash-flow';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// Slice 18e: the cash-flow rubros and the map of accounts to them (UC-TRE-026..031). The demo companies are seeded with the rubros and
// a default map (db/seeds/150_demo_cash_flow_map.sql) that leaves "Inventarios" (113) unmapped on purpose. The spec gives that group
// a rubro through the screen, reads its inheritance in the sub-accounts, clears it again through the screen, and in `finally` puts
// the group back through the API whatever happened, so the statements the other specs read keep their map.

const GROUP = '113';
const LEAF = '113010101';

test.describe('UC-TRE-027 The map of accounts to cash-flow rubros', () => {
  test('TC-TRE-027-01 the map on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    try {
      expect((await mapRowOf(page, GROUP)).own).toBeNull();
      await openMenuEntry(page, 'cash-flow-rubros');
      await expect(page).toHaveURL(/\/tesoreria\/rubros-de-flujo/);
      await expect(page.getByRole('heading', { name: 'Rubros de flujo de caja', level: 1 })).toBeVisible();

      // The catalogue first: V231's thirteen rubros and the one for the rest of operations, each with its activity.
      const rubros = page.getByTestId('rubros');
      await expect(rubros.locator('tr[data-code="PRESTAMO"]')).toContainText('Capital de préstamo');
      await expect(rubros.locator('tr[data-code="PRESTAMO"]')).toContainText('Financiamiento');
      await expect(rubros.locator('tr[data-code="OTROS"]')).toContainText('Otros compromisos');

      await page.getByTestId('tab-map').click();
      await expect(page).toHaveURL(/vista=mapa/);
      // The cash is never mapped and the groups with no rubro leave their posting accounts unclassified.
      await page.getByLabel('Buscar por código o nombre').fill(GROUP);
      // A row of the tree is the tree item that holds the account's rubro cell.
      const row = (code: string) => page.getByRole('treeitem').filter({ has: page.locator(`[data-account="${code}"]`) });
      await expect(row(LEAF)).toBeVisible();
      await expect(row(LEAF).getByTestId('map-unclassified')).toHaveText('Sin clasificar');

      // Give the group a rubro: its own shows in its row and the sub-accounts take it, in grey, saying from which account.
      await row(GROUP).getByTestId('map-assign').click();
      await expect(page.getByTestId('assign-account')).toContainText('INVENTARIOS');
      const dialog = page.getByRole('dialog');
      await dialog.getByRole('combobox', { name: 'Rubro' }).click();
      await page.getByRole('option', { name: /Otros compromisos/ }).click();
      await dialog.getByTestId('save-assign').click();
      await expect(page.getByTestId('save-assign')).toHaveCount(0);
      await expect(row(GROUP).getByTestId('map-effective')).toContainText('Otros compromisos');
      await expect(row(GROUP).getByTestId('map-effective')).not.toContainText('de 113');
      await expect(row(LEAF).getByTestId('map-effective')).toContainText('Otros compromisos');
      await expect(row(LEAF).getByTestId('map-effective')).toContainText('de 113');
      await expect(row(LEAF).getByTestId('map-unclassified')).toHaveCount(0);
      expect((await mapRowOf(page, GROUP)).own).not.toBeNull();

      // Clear it: the group and its sub-accounts are unclassified again.
      await row(GROUP).getByTestId('map-clear').click();
      await page.getByRole('dialog').getByRole('button', { name: 'Quitar' }).click();
      await expect(row(LEAF).getByTestId('map-unclassified')).toBeVisible();
      await expect(row(GROUP).getByTestId('map-effective')).toHaveCount(0);
      expect((await mapRowOf(page, GROUP)).own).toBeNull();
    } finally {
      await clearMapRow(page, GROUP);
    }
  });
});
