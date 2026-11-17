import { type Page } from '@playwright/test';

/** Account fields the specs read. */
export interface AccountJson {
  id: string;
  code: string;
  name: string;
  version: number;
  role: string;
  budgetable: boolean;
  requireCostCenter: boolean;
  requireBusinessLine: boolean;
  requireProject: boolean;
}

/** An account of the signed-in user's company by its code, read through the API with the page's cookies. */
export async function accountByCode(page: Page, code: string, family: string): Promise<AccountJson> {
  const answer = await page.request.get(`/api/v1/accounts?family=${family}&size=200`);
  const body = (await answer.json()) as { items: AccountJson[] };
  const account = body.items.find((item) => item.code === code);
  if (!account) throw new Error(`account ${code} not found in ${family}`);
  return account;
}

/** Puts an account's control settings back, so the seeded chart is the same for the next spec. */
export async function restoreSettings(page: Page, code: string, family: string, settings: Partial<AccountJson>): Promise<void> {
  const account = await accountByCode(page, code, family);
  const changes = Object.fromEntries(Object.entries(settings).filter(([key, value]) => account[key as keyof AccountJson] !== value));
  if (Object.keys(changes).length === 0) return;
  const xsrf = (await page.context().cookies()).find((cookie) => cookie.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.request.patch(`/api/v1/accounts/${account.id}`, {
    data: changes,
    headers: { 'If-Match': `"${account.version}"`, 'X-XSRF-TOKEN': xsrf, Origin: 'http://localhost:4200' }
  });
  if (!answer.ok()) throw new Error(`restoring ${code} answered ${answer.status()}`);
}

export const ORIGINAL = { budgetable: false, requireCostCenter: false, requireBusinessLine: false, requireProject: false };
