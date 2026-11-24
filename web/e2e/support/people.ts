import { type Browser, type Page, expect } from '@playwright/test';
import { headers } from './api';
import { linkIn, messagesTo, nextMessage } from './mail';
import { WEB_URL } from './stack';

/** A new address nobody has, so a spec's person is its own. */
export const uniqueEmail = (tag: string): string => `e2e-${tag}-${Date.now()}-${Math.floor(Math.random() * 10_000)}@example.test`;

export const NEW_PASSWORD = 'una frase de prueba larga';

/** The id of a profile of the signed-in company by its code (UC-AUTH-014). */
export async function profileId(page: Page, code: string): Promise<string> {
  const answer = await page.request.get('/api/v1/profiles');
  const items = ((await answer.json()) as { items: { id: string; code: string }[] }).items;
  const found = items.find((item) => item.code === code);
  if (!found) throw new Error(`no profile ${code}`);
  return found.id;
}

/** Invites [email] through the API as the signed-in administrator (UC-AUTH-007) and returns the user and the link it was sent. */
export async function invite(page: Page, email: string, name: string, profile = 'AUDITOR'): Promise<{ id: string; link: string }> {
  const before = await messagesTo(email);
  const answer = await page.request.post('/api/v1/users', {
    data: { name, email, profileId: await profileId(page, profile) },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  expect(answer.status(), 'the invitation was created').toBe(201);
  const id = ((await answer.json()) as { id: string }).id;
  const message = await nextMessage(email, before);
  return { id, link: linkIn(message.text, '/invitacion') };
}

/** Accepts an invitation through the API, from a browser of its own with no session, setting [password] (UC-AUTH-010). */
export async function acceptWithNewPassword(browser: Browser, link: string, password = NEW_PASSWORD): Promise<void> {
  const context = await browser.newContext({ baseURL: WEB_URL });
  try {
    await context.request.get('/api/v1/me');
    const xsrf = (await context.cookies()).find((cookie) => cookie.name === 'XSRF-TOKEN')?.value ?? '';
    const token = decodeURIComponent(link.split('#t=')[1]);
    const answer = await context.request.post('/api/v1/auth/invitations/accept', {
      data: { token, newPassword: password },
      headers: { 'X-XSRF-TOKEN': xsrf, Origin: WEB_URL }
    });
    expect(((await answer.json()) as { status: string }).status).toBe('ACCEPTED');
  } finally {
    await context.close();
  }
}

/** A person of their own, an active user of the signed-in administrator's company with [password]: invited, then accepted. */
export async function newPerson(page: Page, browser: Browser, name: string, profile = 'AUDITOR'): Promise<{ id: string; email: string }> {
  const email = uniqueEmail('persona');
  const { id, link } = await invite(page, email, name, profile);
  await acceptWithNewPassword(browser, link);
  return { id, email };
}

/** Deactivates a user through the API (a spec's own person, so the company's list does not fill with active test users). */
export async function deactivate(page: Page, id: string): Promise<void> {
  const user = (await (await page.request.get(`/api/v1/users/${id}`)).json()) as { version: number; status: string };
  if (user.status === 'INACTIVE') return;
  const answer = await page.request.patch(`/api/v1/users/${id}`, {
    data: { active: false },
    headers: await headers(page, { 'If-Match': `"${user.version}"` })
  });
  expect(answer.ok(), 'the user was deactivated').toBe(true);
}
