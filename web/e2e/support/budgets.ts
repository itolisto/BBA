import { type Browser, type Page } from '@playwright/test';
import { accountByCode, headers, today } from './api';
import { USERS } from './session';
import { personPage } from './suppliers';

/** A budget version as the specs read it (UC-REP-010, UC-REP-011). */
export interface BudgetVersionJson {
  id: string;
  year: number;
  number: number;
  status: 'BORRADOR' | 'EN_APROBACION' | 'APROBADA' | 'REEMPLAZADA' | 'DESCARTADA';
  version: number;
  createdBy: { id: string; name: string | null };
}

export interface BudgetListJson {
  year: number;
  inForce: { id: string; number: number } | null;
  items: BudgetVersionJson[];
}

/** The current fiscal year and the next one, the only years a version may be worked (BR-REP-015). */
export const CURRENT_YEAR = Number(today().slice(0, 4));
export const NEXT_YEAR = CURRENT_YEAR + 1;

/** The accounts the budget specs use: posting accounts of families 4 and 6 nobody else marks budgetable. */
export const BUDGET_ACCOUNTS = {
  income: { code: '411020105', name: 'Servicios de Mensajeria', family: 'INCOME' },
  expense: { code: '612010109', name: 'Papeleria y utiles', family: 'EXPENSE' },
  other: { code: '612010110', name: 'Honorarios', family: 'EXPENSE' }
} as const;

/**
 * Marks the specs' accounts budgetable (UC-COA-004) or puts them back, as the administrator (the only seeded profile with
 * `account.update`): the seeded chart has no budgetable account (BR-COA-004's default).
 */
export async function setBudgetable(browser: Browser, budgetable: boolean): Promise<void> {
  const admin = await personPage(browser, USERS.admin);
  try {
    for (const { code, family } of Object.values(BUDGET_ACCOUNTS)) {
      const account = await accountByCode(admin, code, family);
      if (account.budgetable === budgetable) continue;
      const answer = await admin.request.patch(`/api/v1/accounts/${account.id}`, {
        data: { budgetable },
        headers: await headers(admin, { 'If-Match': `"${account.version}"` })
      });
      if (!answer.ok()) throw new Error(`marking ${code} answered ${answer.status()}: ${await answer.text()}`);
    }
  } finally {
    await admin.context().close();
  }
}

export async function versionsOf(page: Page, year: number): Promise<BudgetListJson> {
  const answer = await page.request.get(`/api/v1/budget-versions?year=${year}`);
  if (!answer.ok()) throw new Error(`listing ${year} answered ${answer.status()}`);
  return (await answer.json()) as BudgetListJson;
}

async function act(page: Page, version: BudgetVersionJson, action: string, data?: unknown): Promise<BudgetVersionJson> {
  const answer = await page.request.post(`/api/v1/budget-versions/${version.id}/${action}`, {
    ...(data ? { data } : {}),
    headers: await headers(page, { 'If-Match': `"${version.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} of ${version.year} v${version.number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BudgetVersionJson;
}

/**
 * Frees [year] of any version in the works (BR-REP-015), so a spec starts from a known state and leaves it behind: a version in
 * approval is rejected by the finance manager, then every draft is discarded by the finance manager too (`budget.approve` discards
 * any draft, UC-REP-023). Approved versions are never undone.
 */
export async function freeYear(browser: Browser, year: number): Promise<void> {
  const finance = await personPage(browser, USERS.finance);
  try {
    for (const item of (await versionsOf(finance, year)).items) {
      let current = item;
      if (current.status === 'EN_APROBACION') current = await act(finance, current, 'reject', { reason: 'e2e: restore' });
      if (current.status === 'BORRADOR') await act(finance, current, 'discard');
    }
  } finally {
    await finance.context().close();
  }
}

/**
 * Prepares a version of [year] through the API as [page]'s user (`budget.prepare`) with one line of [annual] cents on the income
 * account, and submits it when asked (UC-REP-012..014). A year with a version in force gets a modification.
 */
export async function prepareVersion(page: Page, year: number, annual: number, submit: boolean): Promise<BudgetVersionJson> {
  const inForce = (await versionsOf(page, year)).inForce;
  const created = await page.request.post('/api/v1/budget-versions', {
    data: inForce ? { year, reason: 'e2e: modificación' } : { year },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!created.ok()) throw new Error(`creating ${year} answered ${created.status()}: ${await created.text()}`);
  let version = (await created.json()) as BudgetVersionJson;
  const account = await accountByCode(page, BUDGET_ACCOUNTS.income.code, BUDGET_ACCOUNTS.income.family);
  const saved = await page.request.put(`/api/v1/budget-versions/${version.id}/lines`, {
    data: { lines: [{ accountId: account.id, annual, months: null }] },
    headers: await headers(page, { 'If-Match': `"${version.version}"` })
  });
  if (!saved.ok()) throw new Error(`saving ${year} answered ${saved.status()}: ${await saved.text()}`);
  version = (await saved.json()) as BudgetVersionJson;
  return submit ? act(page, version, 'submit') : version;
}

/** UC-REP-015 by the finance manager, in a context of its own. */
export async function approveAsFinance(browser: Browser, version: BudgetVersionJson): Promise<void> {
  const finance = await personPage(browser, USERS.finance);
  try {
    await act(finance, version, 'approve');
  } finally {
    await finance.context().close();
  }
}
