import { expect, test } from '@playwright/test';
import { deactivate, invite, newPerson, uniqueEmail } from './support/people';
import { NEW_PASSWORD } from './support/people';
import { USERS, signIn } from './support/session';

// UC-AUTH-010. The person opens the link in a browser of their own, with no session.

test('TC-AUTH-010-01 a new person accepts on screen', async ({ page, browser }) => {
  await signIn(page, USERS.admin2);
  const email = uniqueEmail('acepta');
  const { id, link } = await invite(page, email, 'Persona Nueva');
  const visitor = await browser.newPage();
  try {
    await visitor.goto(link);
    await expect(visitor.getByRole('heading', { level: 1 })).toContainText('Le damos la bienvenida a');
    // The token leaves the address bar at once.
    expect(visitor.url()).not.toContain('#t=');
    await visitor.getByLabel('Contraseña', { exact: true }).fill(NEW_PASSWORD);
    await visitor.getByLabel('Repita la contraseña').fill(NEW_PASSWORD);
    await visitor.getByRole('button', { name: 'Crear contraseña y entrar' }).click();
    await expect(visitor.getByTestId('user-name')).toHaveText('Persona Nueva');
    const user = (await (await page.request.get(`/api/v1/users/${id}`)).json()) as { status: string };
    expect(user.status).toBe('ACTIVE');
  } finally {
    await visitor.close();
    await deactivate(page, id);
  }
});

test('TC-AUTH-010-10 a person with a password accepts on screen', async ({ page, browser }) => {
  // A person of their own in the second company, then invited to the first.
  await signIn(page, USERS.admin2);
  const person = await newPerson(page, browser, 'Persona de Dos Empresas');
  const first = await browser.newPage();
  const visitor = await browser.newPage();
  let invited: string | null = null;
  try {
    await signIn(first, USERS.admin);
    const { id, link } = await invite(first, person.email, 'Persona de Dos Empresas');
    invited = id;
    await visitor.goto(link);
    await expect(visitor.getByTestId('invitation')).toContainText('Ingrese la contraseña que ya usa');
    await visitor.getByLabel('Su contraseña').fill(NEW_PASSWORD);
    await visitor.getByRole('button', { name: 'Aceptar e ingresar' }).click();
    await expect(visitor.getByTestId('user-name')).toHaveText('Persona de Dos Empresas');
    await expect(visitor.locator('bba-sidenav')).toContainText('Empresa Demo');
  } finally {
    await visitor.close();
    if (invited) await deactivate(first, invited);
    await first.close();
    await deactivate(page, person.id);
  }
});
