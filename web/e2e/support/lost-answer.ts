import { type Page, expect } from '@playwright/test';

/**
 * The first `POST` to [path] reaches the API and is saved, and its answer never reaches the page: the connection is reset after it,
 * a state the stack cannot produce by itself, so `page.route` makes it (web/CLAUDE.md, "Tests"). Every other request goes through.
 * Returns the `Idempotency-Key` of each `POST` the page sends there, in order, filled as they are sent.
 */
export async function loseFirstAnswer(page: Page, path: string): Promise<string[]> {
  const keys: string[] = [];
  await page.route(`**${path}`, async (route) => {
    const request = route.request();
    if (request.method() !== 'POST') return route.fallback();
    keys.push(request.headers()['idempotency-key']);
    if (keys.length > 1) return route.fallback();
    expect((await route.fetch()).status()).toBe(201);
    await route.abort('connectionreset');
  });
  return keys;
}
