import { expect, test } from '@playwright/test';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// Slice 23c: the integrations centre and the FEL queue (UC-INT-015, UC-INT-016, BR-INT-011). Read only: the spec changes nothing.

test.describe('UC-INT-015 and UC-INT-016 The integrations centre and the FEL queue', () => {
  test('TC-INT-015-03 the centre shows each card the administrator may read, linked to its screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'integrations-centre');
    await expect(page).toHaveURL(/\/integraciones\/centro/);
    await expect(page.getByRole('heading', { name: 'Centro de integraciones', level: 1 })).toBeVisible();
    await expect(page.getByTestId('card-fel')).toBeVisible();
    await expect(page.getByTestId('fel-connection')).toBeVisible();
    await expect(page.getByTestId('card-dte')).toBeVisible();
    await expect(page.getByTestId('card-banguat')).toBeVisible();
    await expect(page.getByTestId('banguat-fetch')).toContainText('No conectado');
    await page.getByTestId('dte-link').click();
    await expect(page).toHaveURL(/\/integraciones\/dte-recibidos/);
  });

  test('TC-INT-016-03 the FEL queue opens from the centre and lists its columns or its empty state', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'integrations-centre');
    await page.getByTestId('fel-link').click();
    await expect(page).toHaveURL(/\/integraciones\/cola-fel/);
    await expect(page.getByRole('heading', { name: 'Cola FEL', level: 1 })).toBeVisible();
    await expect(page.getByTestId('queue').or(page.getByTestId('queue-empty'))).toBeVisible();
  });
});
