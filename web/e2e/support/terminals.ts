import { type Page } from '@playwright/test';
import { headers } from './api';
import { USERS, signIn } from './session';
import { WEB_URL } from './stack';

/** A cash terminal as the specs read it (UC-POS-012). */
export interface TerminalJson {
  id: string;
  code: string;
  name: string;
  status: 'ACTIVA' | 'INACTIVA';
  busy: boolean;
  version: number;
}

/** A terminal code no run has used (BR-POS-010: `^[A-Z0-9-]{1,20}$`, unique per branch). */
export const freshTerminalCode = (): string => `E2E-${Date.now()}`;

/**
 * Slice 15b (BR-POS-010): a free active terminal at [branch] (an id) for [page]'s user to open a session on (UC-POS-012 A1). The
 * seeds give each branch three (`CAJA-01`, `CAJA-02` and, since stage 5, `CAJA-03`); the specs keep several users' sessions open at 0101 (`ensureCashSession`), so
 * with none free the administrator creates one in a browser context of its own (UC-POS-013), and the run leaves it there: a terminal
 * is never deleted, and the e2e stack is seeded afresh for each run.
 */
export async function freeTerminal(page: Page, branch: string): Promise<string> {
  const answer = await page.request.get(`/api/v1/cash-terminals?branchId=${branch}&status=ACTIVA&free=true&size=1`);
  if (!answer.ok()) throw new Error(`listing the cash terminals answered ${answer.status()}: ${await answer.text()}`);
  const found = ((await answer.json()) as { items: TerminalJson[] }).items[0];
  if (found) return found.id;
  return (await createTerminal(page, branch, freshTerminalCode())).id;
}

/** UC-POS-013 as the first company's administrator, in a browser context of its own so [page]'s session is left alone. */
export async function createTerminal(page: Page, branch: string, code: string, name = `Caja ${code}`): Promise<TerminalJson> {
  const browser = page.context().browser();
  if (!browser) throw new Error('no browser to sign the administrator in');
  const context = await browser.newContext({ baseURL: WEB_URL, locale: 'es-GT' });
  try {
    const admin = await context.newPage();
    await signIn(admin, USERS.admin);
    const answer = await admin.request.post('/api/v1/cash-terminals', {
      data: { branchId: branch, code, name },
      headers: await headers(admin, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (answer.status() !== 201) throw new Error(`creating the terminal ${code} answered ${answer.status()}: ${await answer.text()}`);
    return (await answer.json()) as TerminalJson;
  } finally {
    await context.close();
  }
}
