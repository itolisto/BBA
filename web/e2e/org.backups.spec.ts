import { expect, test } from '@playwright/test';
import { USERS, signIn } from './support/session';

// UC-ORG-005..007 (slice 23d, BR-ORG-004, BR-ORG-005): the company's data as a ZIP. An export is never deleted (it expires after seven
// days), so the spec runs in the second demo company and leaves its row behind; it asserts no count of rows.

test('TC-ORG-005-06 export the company data on screen', async ({ page }) => {
  await signIn(page, USERS.admin2);
  await page.goto('/organizacion/respaldos');
  const start = page.getByTestId('export-start');
  await expect(start).toBeEnabled();
  await start.click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('¿Exportar los datos de la empresa?');
  await dialog.getByRole('button', { name: 'Exportar' }).click();

  // The worker builds the file in the background; the list follows it until the newest row is ready.
  const newest = page.getByTestId('export-row').first();
  await expect(newest).toHaveAttribute('data-state', 'READY', { timeout: 120_000 });
  await expect(start).toBeEnabled();

  const downloading = page.waitForEvent('download');
  await newest.getByTestId('export-download').click();
  await downloading;
  await expect(newest.getByTestId('export-download')).toBeVisible();
});
