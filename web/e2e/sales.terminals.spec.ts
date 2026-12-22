import { expect, test } from '@playwright/test';
import { confirmDialog } from './support/purchase-orders';
import { menuIds, openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { freshTerminalCode } from './support/terminals';

/**
 * "Cajas" (slice 15b, UC-POS-012..014) as the seeded administrator of the first demo company. A terminal is never deleted: the one
 * the spec creates carries a code the run makes and stays, active, so no seeded terminal and no count is touched.
 */
test.describe('UC-POS-013 Create a cash terminal', () => {
  test('TC-POS-013-02 terminals on screen', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'cash-terminals');
    await expect(page.getByRole('heading', { name: 'Cajas', level: 1 })).toBeVisible();
    await expect(page.getByTestId('cash-terminals')).toBeVisible();

    // "Nueva caja" at the first branch (0101).
    const code = freshTerminalCode();
    await page.getByTestId('new-terminal').getByRole('button').click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('heading', { name: 'Nueva caja' })).toBeVisible();
    await dialog.getByTestId('terminal-branch').getByRole('combobox').click();
    await page.getByRole('option', { name: /^0101/ }).click();
    await dialog.getByTestId('terminal-code').locator('input').fill(code);
    await dialog.getByTestId('terminal-name').locator('input').fill('Caja de prueba');
    await dialog.getByTestId('save-terminal').getByRole('button').click();
    await expect(page.getByText(`Caja ${code} creada.`)).toBeVisible();
    await expect(dialog).toHaveCount(0);

    const row = page.getByTestId('cash-terminals').locator(`tr[data-code="${code}"]`);
    await expect(row).toHaveAttribute('data-branch', '0101');
    await expect(row.getByTestId('terminal-status')).toHaveText('Activa');
    await expect(row.getByTestId('terminal-session')).toHaveText('Libre');

    // "Cambiar nombre".
    await row.getByTestId('terminal-menu').click();
    await page.getByTestId('rename-terminal').click();
    await dialog.getByTestId('terminal-name').locator('input').fill('Caja de prueba renombrada');
    await dialog.getByTestId('save-terminal').getByRole('button').click();
    await expect(dialog).toHaveCount(0);
    await expect(row.getByTestId('terminal-name-cell')).toHaveText('Caja de prueba renombrada');

    // "Desactivar", then "Activar": the spec leaves it active, as it found the seeded ones.
    await row.getByTestId('terminal-menu').click();
    await page.getByTestId('toggle-terminal').click();
    await confirmDialog(page, 'Desactivar');
    await expect(row.getByTestId('terminal-status')).toHaveText('Inactiva');
    await row.getByTestId('terminal-menu').click();
    await page.getByTestId('toggle-terminal').click();
    await confirmDialog(page, 'Activar');
    await expect(row.getByTestId('terminal-status')).toHaveText('Activa');

    // The treasurer holds no cash.configure: no "Cajas" in the menu.
    const treasurer = await personPage(browser, USERS.treasury);
    expect(await menuIds(treasurer)).not.toContain('cash-terminals');
  });
});
