import { expect, test } from '@playwright/test';
import { USERS, signIn } from './support/session';

// UC-AUTH-016..019 (slice 23b, BR-AUTH-012, BR-AUTH-013): a company's own profiles. A profile is never deleted, so each spec makes
// its own copy in the second demo company (USERS.admin2) and deactivates it at the end; no count of profiles is asserted there.

const uniqueCode = (): string => `E2E${Date.now().toString(36).toUpperCase()}${Math.floor(Math.random() * 1000)}`;

test('TC-AUTH-016-06 copy a profile on screen', async ({ page }) => {
  await signIn(page, USERS.admin2);
  const code = uniqueCode();
  await page.goto('/usuarios/perfiles');
  await page.locator('bba-card[data-profile="AUDITOR"]').getByTestId('copy-profile').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Código').fill(code);
  await dialog.getByLabel('Nombre').fill(`Copia ${code}`);
  await dialog.getByRole('button', { name: 'Copiar perfil' }).click();
  // The copy opens for its codes (UC-AUTH-017): leave it as it is, then it shows on its own card.
  await expect(dialog.getByTestId('profile-matrix')).toBeVisible();
  await dialog.getByRole('button', { name: 'Cancelar' }).click();
  const card = page.locator(`bba-card[data-profile="${code}"]`);
  try {
    await expect(card).toContainText('Personalizado');
    await expect(page.locator(`td[data-profile="${code}"][data-resource="audit"]`)).toContainText('Ver');
  } finally {
    await card.getByTestId('deactivate-profile').click();
    await page.getByRole('dialog').getByRole('button', { name: 'Desactivar' }).click();
    await expect(card).toContainText('Inactivo');
  }
});

test('TC-AUTH-017-07 edit a copy on screen', async ({ page }) => {
  await signIn(page, USERS.admin2);
  const code = uniqueCode();
  await page.goto('/usuarios/perfiles');
  await page.locator('bba-card[data-profile="AUDITOR"]').getByTestId('copy-profile').click();
  let dialog = page.getByRole('dialog');
  await dialog.getByLabel('Código').fill(code);
  await dialog.getByLabel('Nombre').fill(`Copia ${code}`);
  await dialog.getByRole('button', { name: 'Copiar perfil' }).click();
  const card = page.locator(`bba-card[data-profile="${code}"]`);
  try {
    // The editor of the new copy opens: the matrix holds the codes of the copy and the ones the administrator holds.
    dialog = page.getByRole('dialog');
    const matrix = dialog.getByTestId('profile-matrix');
    await expect(matrix).toBeVisible();
    const customers = matrix.locator('fieldset').filter({ hasText: 'Clientes' });
    // AUDITOR (the source) reads customers and cannot create them; the administrator holds both, so "Crear" can be ticked.
    await customers.getByLabel('Crear', { exact: true }).check();
    await dialog.getByRole('button', { name: 'Guardar cambios' }).click();
    await expect(page.locator(`td[data-profile="${code}"][data-resource="customer"]`)).toContainText('Crear');
  } finally {
    await card.getByTestId('deactivate-profile').click();
    await page.getByRole('dialog').getByRole('button', { name: 'Desactivar' }).click();
    await expect(card).toContainText('Inactivo');
  }
});
