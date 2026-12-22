import { expect, test } from '@playwright/test';
import { messagesTo, nextMessage } from './support/mail';
import { deactivate, invite, newPerson, uniqueEmail } from './support/people';
import { USERS, signIn } from './support/session';
import { openMenuEntry } from './support/menu';

// UC-AUTH-005, 007, 008, 009, 014. Specs that create people do it in the second demo company (USERS.admin2): a user cannot be
// deleted, so each spec makes its own person and deactivates it at the end; no count is asserted there.

test('TC-AUTH-005-01 see the users', async ({ page }) => {
  await signIn(page, USERS.admin);
  await openMenuEntry(page, 'users');
  await expect(page.getByRole('heading', { level: 1, name: 'Usuarios y perfiles' })).toBeVisible();
  const admin = page.locator(`tr[data-email="${USERS.admin}"]`);
  await expect(admin).toContainText('Administrador');
  await expect(admin.getByTestId('user-status')).toHaveText('Activo');
  // The list grows with the specs' own people, so a user further down the alphabet is found by searching.
  await page.getByLabel('Buscar por nombre o correo').fill(USERS.contador);
  await expect(page).toHaveURL(/q=contador/);
  await expect(page.locator(`tr[data-email="${USERS.contador}"]`).getByTestId('user-status')).toHaveText('Activo');
});

test('TC-AUTH-007-01 invite on screen', async ({ page }) => {
  await signIn(page, USERS.admin2);
  const email = uniqueEmail('invita');
  let id: string | null = null;
  try {
    await page.goto('/usuarios');
    await page.getByTestId('invite-user').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Nombre completo').fill('Prueba Invitación');
    await dialog.getByLabel('Correo electrónico').fill(email);
    await dialog.getByRole('combobox', { name: 'Perfil' }).click();
    await page.getByRole('option', { name: 'Auditor' }).click();
    await dialog.getByRole('button', { name: 'Enviar invitación' }).click();
    await expect(page.getByText(`Se envió la invitación a ${email}.`)).toBeVisible();
    await expect.poll(() => new URL(page.url()).searchParams.get('q')).toBe(email);
    const row = page.locator(`tr[data-email="${email}"]`);
    await expect(row.getByTestId('user-status')).toHaveText('Pendiente');
    const message = await nextMessage(email);
    expect(message.subject).toContain('Invitación a');
    expect(message.text).toMatch(/\/invitacion#t=/);
    id = (await (await page.request.get(`/api/v1/users?q=${encodeURIComponent(email)}`)).json()).items[0].id as string;
  } finally {
    if (id) await deactivate(page, id);
  }
});

test('TC-AUTH-008-01 edit and deactivate on screen', async ({ page, browser }) => {
  await signIn(page, USERS.admin2);
  const person = await newPerson(page, browser, 'Persona Editable');
  try {
    await page.goto(`/usuarios?q=${encodeURIComponent(person.email)}`);
    const row = page.locator(`tr[data-email="${person.email}"]`);
    await expect(row.getByTestId('user-status')).toHaveText('Activo');
    await row.getByRole('button', { name: 'Editar' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('combobox', { name: 'Perfil' }).click();
    await page.getByRole('option', { name: 'Contador' }).click();
    await dialog.getByRole('button', { name: 'Guardar cambios' }).click();
    await expect(row).toContainText('Contador');
    // Deactivating and reactivating live in the edit dialog (AUTH-07), not on the row.
    await expect(row.getByTestId('deactivate')).toHaveCount(0);
    await row.getByRole('button', { name: 'Editar' }).click();
    await page.getByRole('dialog').getByTestId('deactivate').click();
    // The edit dialog closes and the list asks first.
    await expect(page.getByRole('dialog')).toContainText('No podrá entrar a esta empresa');
    await page.getByRole('dialog').getByRole('button', { name: 'Desactivar' }).click();
    await expect(row.getByTestId('user-status')).toHaveText('Inactivo');
    await row.getByRole('button', { name: 'Editar' }).click();
    await page.getByRole('dialog').getByTestId('reactivate').click();
    await expect(row.getByTestId('user-status')).toHaveText('Activo');
    // The administrator's own edit dialog offers no "Desactivar" (BR-AUTH-009).
    await page.goto(`/usuarios?q=${encodeURIComponent(USERS.admin2)}`);
    await page.locator(`tr[data-email="${USERS.admin2}"]`).getByRole('button', { name: 'Editar' }).click();
    await expect(page.getByRole('dialog').getByTestId('deactivate')).toHaveCount(0);
  } finally {
    await deactivate(page, person.id);
  }
});

test('TC-AUTH-009-01 resend on screen', async ({ page }) => {
  await signIn(page, USERS.admin2);
  const email = uniqueEmail('reenvio');
  const { id } = await invite(page, email, 'Persona Reenvío');
  try {
    await page.goto(`/usuarios?q=${encodeURIComponent(email)}`);
    const before = await messagesTo(email);
    await page.locator(`tr[data-email="${email}"]`).getByTestId('resend').click();
    await expect(page.getByText(`Se reenvió la invitación a ${email}.`)).toBeVisible();
    await nextMessage(email, before);
    expect(await messagesTo(email)).toBe(2);
  } finally {
    await deactivate(page, id);
  }
});

test('TC-AUTH-014-01 see the profiles', async ({ page }) => {
  await signIn(page, USERS.admin);
  await page.goto('/usuarios');
  await page.getByTestId('tab-profiles').click();
  await expect(page).toHaveURL(/\/usuarios\/perfiles$/);
  // One card per profile, and under them the profiles side by side (AUTH-06): the auditor reads the log, the administrator holds users.
  await expect(page.locator('bba-card[data-profile="AUDITOR"]')).toBeVisible();
  await expect(page.locator('td[data-profile="AUDITOR"][data-resource="audit"]')).toContainText('Ver');
  await expect(page.locator('td[data-profile="ADMIN"][data-resource="user"]')).toContainText('Crear');
  // A code is shown to the administrator, in its own column (UX-6), and the matrix filters by name.
  await expect(page.locator('tr[data-resource="audit"]')).toContainText('audit');
  await page.getByRole('searchbox', { name: 'Buscar un permiso' }).fill('bitacora');
  await expect(page.locator('tr[data-resource]')).toHaveCount(1);
});
