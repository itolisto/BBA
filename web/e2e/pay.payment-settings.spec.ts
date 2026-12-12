import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// Slice 14b-5 (UC-PAY-038, UC-PAY-039). The accountant (contador@, `payment_setting.update`) opens "Ajustes de pago" from the payments
// list and changes the account groups an adjustment line may not use. The company's settings are put back in `finally`: the first
// save of a company that never saved has no `If-Match` row to delete, so the default list is written again by hand.

interface SettingsJson {
  excludedPrefixes: string[];
  version: number;
}

const settingsOf = async (page: Page): Promise<SettingsJson> =>
  (await (await page.request.get('/api/v1/payment-settings')).json()) as SettingsJson;

/** Writes [prefixes] through the API with the row's current version as `If-Match`. */
async function restore(page: Page, prefixes: readonly string[]): Promise<void> {
  const current = await settingsOf(page);
  await page.request.put('/api/v1/payment-settings', {
    data: { excludedPrefixes: prefixes },
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
}

test.describe('UC-PAY-039 Change the payment settings', () => {
  test('TC-PAY-039-03 the settings dialog', async ({ page }) => {
    await signIn(page, USERS.contador);
    const before = await settingsOf(page);
    try {
      await openMenuEntry(page, 'supplier-payments');
      await page.getByTestId('payment-settings').click();
      const dialog = page.getByRole('dialog', { name: 'Ajustes de pago' });
      await expect(dialog).toBeVisible();
      const field = dialog.getByTestId('excluded-prefixes').getByRole('textbox');
      await expect(field).toHaveValue(before.excludedPrefixes.join(', '));
      await field.fill([...before.excludedPrefixes, '612'].join(', '));
      await dialog.getByTestId('save-settings').click();
      await expect(dialog).toBeHidden();
      const saved = await settingsOf(page);
      expect(saved.excludedPrefixes).toEqual([...before.excludedPrefixes, '612']);
      expect(saved.version).toBe(before.version + 1);

      // A text that is not a list of prefixes is refused in the dialog and nothing is saved.
      await page.getByTestId('payment-settings').click();
      await field.fill('11a');
      await dialog.getByTestId('save-settings').click();
      await expect(dialog.getByTestId('settings-failure')).toBeVisible();
      expect((await settingsOf(page)).version).toBe(saved.version);
    } finally {
      await restore(page, before.excludedPrefixes);
    }
  });
});
