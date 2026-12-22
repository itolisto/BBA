import { expect, test } from '@playwright/test';
import { USERS, signIn } from './support/session';

// UC-REP-031 (GAP-LED-03): the managers' editor offers the users whose profile prepares segments; "Ver todos los usuarios" adds the others,
// greyed out with the reason. Read-only: nothing is saved.
test.describe('UC-REP-031 Line managers', () => {
  test('TC-REP-031-03 the editor lists who may prepare segments, and all on request', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto('/reportes/control-presupuestario');
    const row = page.getByTestId('line-manager-row').first();
    await expect(row).toBeVisible();
    await row.getByTestId('edit-managers').click();
    const form = page.getByTestId('managers-form');
    await expect(form).toBeVisible();
    const options = form.getByTestId('manager-option');
    await expect(options.first()).toBeVisible();
    const preparing = await options.count();
    // The cashiers and the users with no profile are not offered by default.
    await expect(form.getByText('su perfil no prepara segmentos')).toHaveCount(0);
    await form.getByTestId('show-all-users').getByRole('switch').click();
    await expect(options).not.toHaveCount(preparing);
    expect(await options.count()).toBeGreaterThan(preparing);
    const barred = options.filter({ hasText: 'su perfil no prepara segmentos' }).first();
    await expect(barred).toBeVisible();
    await expect(barred.getByRole('checkbox')).toBeDisabled();
  });
});
