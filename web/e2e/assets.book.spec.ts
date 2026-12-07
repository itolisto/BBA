import { expect, test } from '@playwright/test';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// UC-AST-010, the asset book against the ledger, as the first company's auditor (fixed_asset.read only) on the three seeded opening
// assets (db/seeds/130_demo_fixed_asset_classes.sql: Q345,500.00 of cost in VEH, COMP and MOB). Each class shows the ledger's
// balances and the difference, shown and not blocking (decision 5 of the 19 list); a class with a balance and no asset shows too, so
// only the classes with assets are counted. Nothing is changed.

test.describe('UC-AST-010 Asset book at a date against the ledger', () => {
  test('TC-AST-010-01 the book on screen', async ({ page }) => {
    await signIn(page, USERS.auditor);
    await openMenuEntry(page, 'assets-book');
    await expect(page).toHaveURL(/\/activos-fijos\/libro$/);
    const classes = page.getByTestId('book-class').filter({ has: page.getByTestId('book-asset') });
    await expect(classes).toHaveCount(3);
    const codes = await classes.evaluateAll((groups) => groups.map((group) => group.getAttribute('data-code')));
    expect(codes).toEqual(['COMP', 'MOB', 'VEH']);
    for (const code of ['COMP', 'MOB', 'VEH']) {
      const group = page.locator(`[data-testid="book-class"][data-code="${code}"]`);
      await expect(group.getByTestId('book-asset')).toHaveCount(1);
      await expect(group.getByTestId('class-subtotal')).toBeVisible();
      await expect(group.getByTestId('class-ledger')).toContainText('Según contabilidad');
      await expect(group.getByTestId('class-difference')).toBeVisible();
    }
    await expect(page.getByTestId('total-cost')).toHaveText('345,500.00');
    await expect(page.getByTestId('book-total')).toContainText('345,500.00');

    const download = page.waitForEvent('download');
    await page.getByTestId('csv').click();
    expect((await download).suggestedFilename()).toMatch(/^libro-activos-fijos-\d{4}-\d{2}-\d{2}\.csv$/);
  });
});
