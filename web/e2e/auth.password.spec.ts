import { expect, test } from '@playwright/test';
import { linkIn, messagesTo, nextMessage } from './support/mail';
import { openMenuEntry } from './support/menu';
import { NEW_PASSWORD, deactivate, newPerson } from './support/people';
import { USERS, fillSignIn, signIn } from './support/session';

// UC-AUTH-011, 012, 013, each on a person of the spec's own (the demo users' password is never changed). Reset requests are
// limited per address (BR-AUTH-008), so each spec names its own address, as TC-AUTH-001-04 does.

const OTHER_PASSWORD = 'otra frase de prueba larga';

test('TC-AUTH-011-01 ask on screen', async ({ page, browser }) => {
  await signIn(page, USERS.admin2);
  const person = await newPerson(page, browser, 'Persona Olvidadiza');
  const visitor = await browser.newPage({ extraHTTPHeaders: { 'X-Forwarded-For': '203.0.113.111' } });
  try {
    const before = await messagesTo(person.email);
    await visitor.goto('/ingresar');
    await visitor.getByTestId('forgot-password').click();
    // The sign-in page has a field of the same name until the new page is in.
    await expect(visitor.getByRole('heading', { level: 1, name: '¿Olvidó su contraseña?' })).toBeVisible();
    await visitor.getByLabel('Correo electrónico').fill(person.email);
    await visitor.getByRole('button', { name: 'Enviar enlace' }).click();
    await expect(visitor.getByTestId('recover-sent')).toContainText('Si el correo está registrado');
    const message = await nextMessage(person.email, before);
    expect(message.text).toMatch(/\/restablecer#t=/);
  } finally {
    await visitor.close();
    await deactivate(page, person.id);
  }
});

test('TC-AUTH-012-01 reset on screen', async ({ page, browser }) => {
  await signIn(page, USERS.admin2);
  const person = await newPerson(page, browser, 'Persona Restablece');
  const visitor = await browser.newPage({ extraHTTPHeaders: { 'X-Forwarded-For': '203.0.113.112' } });
  try {
    const before = await messagesTo(person.email);
    await visitor.goto('/recuperar');
    await visitor.getByLabel('Correo electrónico').fill(person.email);
    await visitor.getByRole('button', { name: 'Enviar enlace' }).click();
    const link = linkIn((await nextMessage(person.email, before)).text, '/restablecer');
    await visitor.goto(link);
    await expect(visitor.getByRole('heading', { level: 1, name: 'Elija una nueva contraseña' })).toBeVisible();
    expect(visitor.url()).not.toContain('#t=');
    await visitor.getByLabel('Nueva contraseña').fill(OTHER_PASSWORD);
    await visitor.getByLabel('Repita la contraseña').fill(OTHER_PASSWORD);
    await visitor.getByRole('button', { name: 'Guardar contraseña' }).click();
    await expect(visitor).toHaveURL(/\/ingresar/);
    await fillSignIn(visitor, person.email, NEW_PASSWORD);
    await expect(visitor.getByTestId('sign-in-error')).toBeVisible();
    await fillSignIn(visitor, person.email, OTHER_PASSWORD);
    await expect(visitor.getByTestId('user-name')).toHaveText('Persona Restablece');
  } finally {
    await visitor.close();
    await deactivate(page, person.id);
  }
});

test('TC-AUTH-013-01 change on screen', async ({ page, browser }) => {
  await signIn(page, USERS.admin2);
  const person = await newPerson(page, browser, 'Persona Cambia');
  const own = await browser.newPage({ extraHTTPHeaders: { 'X-Forwarded-For': '203.0.113.113' } });
  try {
    await own.goto('/ingresar');
    await fillSignIn(own, person.email, NEW_PASSWORD);
    await expect(own.getByTestId('user-name')).toBeVisible();
    // The password change is on "Mi cuenta" since ADR-0024 (1c), reached from Configuración.
    await openMenuEntry(own, 'my-account');
    await own.getByTestId('change-password').click();
    const dialog = own.getByRole('dialog');
    await dialog.getByLabel('Contraseña actual').fill(NEW_PASSWORD);
    await dialog.getByLabel('Nueva contraseña', { exact: true }).fill(OTHER_PASSWORD);
    await dialog.getByLabel('Repita la nueva contraseña').fill(OTHER_PASSWORD);
    await dialog.getByRole('button', { name: 'Cambiar contraseña' }).click();
    await expect(own.getByText('Se cambió su contraseña.')).toBeVisible();
    await expect(own.getByTestId('user-name')).toBeVisible();
    await own.getByTestId('sign-out').click();
    await own.getByRole('dialog').getByRole('button', { name: 'Salir' }).click();
    await fillSignIn(own, person.email, OTHER_PASSWORD);
    await expect(own.getByTestId('user-name')).toHaveText('Persona Cambia');
  } finally {
    await own.close();
    await deactivate(page, person.id);
  }
});
