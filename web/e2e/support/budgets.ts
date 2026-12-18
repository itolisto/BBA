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

/** A posting account of family 5 (cost of sales) the statement's spec uses: nobody else marks it budgetable. */
export const COST_ACCOUNT = { code: '511020201', name: 'costos en Alquiler de vehiculos', family: 'COST' } as const;

/**
 * Marks the specs' accounts ([accounts], by default [BUDGET_ACCOUNTS]) budgetable (UC-COA-004) or puts them back, as the
 * administrator (the only seeded profile with `account.update`): the seeded chart has no budgetable account (BR-COA-004's default).
 */
export async function setBudgetable(
  browser: Browser,
  budgetable: boolean,
  accounts: readonly { code: string; family: string }[] = Object.values(BUDGET_ACCOUNTS)
): Promise<void> {
  const admin = await personPage(browser, USERS.admin);
  try {
    for (const { code, family } of accounts) {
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

export async function act(page: Page, version: BudgetVersionJson, action: string, data?: unknown): Promise<BudgetVersionJson> {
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

/** A version's page as the specs read it (UC-REP-011): its lines' months and the year's closed months. */
interface BudgetVersionPageJson extends BudgetVersionJson {
  closedMonths: number[];
  lines: { account: { id: string }; annual: number; months: number[] }[];
}

/**
 * Makes a modification of [year]'s budget in force with [lines] (an account of [BUDGET_ACCOUNTS] and its annual amount in cents) as
 * the accountant, submits it and has the finance manager approve it (UC-REP-012..015), so the version in force differs from the
 * year's original (BR-REP-017). A year with no version gets a first one of the income account before. A closed month keeps the
 * amount in force (BR-REP-018): a line's open months share the rest of its annual amount, the last open month the remainder.
 * Approved versions are never undone (BR-REP-015): the year is left with the modification in force.
 */
export async function approvedModification(
  browser: Browser,
  year: number,
  lines: readonly { account: { code: string; family: string }; annual: number }[]
): Promise<{ inForce: number; original: number }> {
  await freeYear(browser, year);
  const accountant = await personPage(browser, USERS.contador);
  try {
    if (!(await versionsOf(accountant, year)).inForce) {
      await approveAsFinance(browser, await prepareVersion(accountant, year, 600_000, true));
    }
    const created = await accountant.request.post('/api/v1/budget-versions', {
      data: { year, reason: 'e2e: presupuesto y ejecución' },
      headers: await headers(accountant, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!created.ok()) throw new Error(`modifying ${year} answered ${created.status()}: ${await created.text()}`);
    const draft = (await created.json()) as BudgetVersionJson;
    const page = (await (await accountant.request.get(`/api/v1/budget-versions/${draft.id}`)).json()) as BudgetVersionPageJson;
    const closed = new Set(page.closedMonths);
    const open = Array.from({ length: 12 }, (_, index) => index + 1).filter((month) => !closed.has(month));
    const body = [];
    for (const line of lines) {
      const { id } = await accountByCode(accountant, line.account.code, line.account.family);
      if (closed.size === 0) {
        body.push({ accountId: id, annual: line.annual, months: null });
        continue;
      }
      const inForce = page.lines.find((item) => item.account.id === id)?.months ?? Array<number>(12).fill(0);
      const rest = line.annual - [...closed].reduce((sum, month) => sum + inForce[month - 1], 0);
      const part = Math.floor(rest / open.length);
      const months = Array.from({ length: 12 }, (_, index) =>
        closed.has(index + 1) ? inForce[index] : index + 1 === open.at(-1) ? rest - part * (open.length - 1) : part
      );
      body.push({ accountId: id, annual: line.annual, months });
    }
    const saved = await accountant.request.put(`/api/v1/budget-versions/${draft.id}/lines`, {
      data: { lines: body },
      headers: await headers(accountant, { 'If-Match': `"${page.version}"` })
    });
    if (!saved.ok()) throw new Error(`saving the modification answered ${saved.status()}: ${await saved.text()}`);
    await approveAsFinance(browser, await act(accountant, (await saved.json()) as BudgetVersionJson, 'submit'));
    const list = await versionsOf(accountant, year);
    const approved = list.items.filter((item) => item.status === 'APROBADA' || item.status === 'REEMPLAZADA');
    return { inForce: list.inForce!.number, original: Math.min(...approved.map((item) => item.number)) };
  } finally {
    await accountant.context().close();
  }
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

/** The cell a document's hint is read on: the expense account with no cost centre and no business line (every profile reads it). */
export const HINT_CELL = BUDGET_ACCOUNTS.expense;

/**
 * Makes sure [year]'s version in force carries a row for [HINT_CELL] with no dimensions (V270 T-BUD B3 stage 4): a first version, or
 * a modification of the one in force that carries its rows and adds this one with [monthly] cents in each open month, approved by
 * the finance manager. A year whose version in force already has the row is left alone: the hint specs read the cell's available
 * budget (`availableOf`) and size their line from it, so they do not depend on its amount. Approved versions are never undone
 * (BR-REP-015), so the year keeps the row.
 */
export async function ensureHintCell(browser: Browser, year: number, monthly = 100_000): Promise<void> {
  await freeYear(browser, year);
  const accountant = await personPage(browser, USERS.contador);
  try {
    const account = await accountByCode(accountant, HINT_CELL.code, HINT_CELL.family);
    const inForce = (await versionsOf(accountant, year)).inForce;
    const carried: Record<string, unknown>[] = [];
    let closed = new Set<number>();
    if (inForce) {
      const current = (await (await accountant.request.get(`/api/v1/budget-versions/${inForce.id}`)).json()) as {
        closedMonths: number[];
        lines: {
          account: { id: string };
          costCenter: { id: string } | null;
          businessLine: { id: string } | null;
          annual: number;
          months: number[];
        }[];
      };
      if (current.lines.some((line) => line.account.id === account.id && !line.costCenter && !line.businessLine)) return;
      closed = new Set(current.closedMonths);
      for (const line of current.lines) {
        carried.push({
          accountId: line.account.id,
          costCenterId: line.costCenter?.id ?? null,
          businessLineId: line.businessLine?.id ?? null,
          annual: line.annual,
          months: line.months
        });
      }
    }
    const created = await accountant.request.post('/api/v1/budget-versions', {
      data: inForce ? { year, reason: 'e2e: celda de la sugerencia' } : { year },
      headers: await headers(accountant, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!created.ok()) throw new Error(`creating ${year} answered ${created.status()}: ${await created.text()}`);
    const draft = (await created.json()) as BudgetVersionJson;
    const months = Array.from({ length: 12 }, (_, index) => (closed.has(index + 1) ? 0 : monthly));
    const row = {
      accountId: account.id,
      costCenterId: null,
      businessLineId: null,
      annual: months.reduce((sum, cents) => sum + cents, 0),
      months
    };
    const saved = await accountant.request.put(`/api/v1/budget-versions/${draft.id}/lines`, {
      data: { lines: [...carried, row] },
      headers: await headers(accountant, { 'If-Match': `"${draft.version}"` })
    });
    if (!saved.ok()) throw new Error(`saving ${year} answered ${saved.status()}: ${await saved.text()}`);
    await approveAsFinance(browser, await act(accountant, (await saved.json()) as BudgetVersionJson, 'submit'));
  } finally {
    await accountant.context().close();
  }
}

/** One cell's answer of UC-REP-040 as the specs read it. */
export interface AvailabilityJson {
  authorized: number;
  actual: number;
  committed: number;
  available: number;
  state: string | null;
  accountBudgeted: boolean;
  availableAfter?: number | null;
  warning?: string | null;
}

/** The available budget of [HINT_CELL] in [month] of [year] (UC-REP-040), with [amount] added when given, read as [page]'s user. */
export async function availabilityOf(page: Page, year: number, month: number, amount: number | null = null): Promise<AvailabilityJson> {
  const account = await accountByCode(page, HINT_CELL.code, HINT_CELL.family);
  const cell = `${account.id}:::${amount ?? ''}`;
  const answer = await page.request.get(`/api/v1/budget-availability?year=${year}&month=${month}&cell=${encodeURIComponent(cell)}`);
  if (!answer.ok()) throw new Error(`reading the availability answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { items: AvailabilityJson[] }).items[0];
}

/** The price, IVA included and in whole quetzales, of one unit that takes more than is left of [available] (cents) once the IVA is out. */
export const overdrawingPrice = (available: number): number => Math.ceil(((Math.max(available, 0) + 20_000) * 1.12) / 100);

/** A reservation as the specs read it (UC-REP-041). */
export interface ReservationJson {
  id: string;
  reference: string;
  month: number;
  amount: number;
  counted: number;
  status: 'PENDIENTE' | 'LIBERADA';
  version: number;
}

/** A reference no other reservation of the year has (BR-REP-033), at most 80 characters. */
export const freshReference = (prefix: string): string => `${prefix}-${Date.now()}`.slice(0, 80);

/**
 * Reserves [amount] cents of [HINT_CELL] in [month] of [year] through the API as [page]'s user (`budget_reservation.create`,
 * UC-REP-042) and answers the reservation.
 */
export async function reserve(page: Page, year: number, month: number, amount: number, reference: string): Promise<ReservationJson> {
  const account = await accountByCode(page, HINT_CELL.code, HINT_CELL.family);
  const answer = await page.request.post('/api/v1/budget-reservations', {
    data: { year, month, cell: { accountId: account.id, costCenterId: null, businessLineId: null }, amount, reference },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`reserving answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as ReservationJson;
}

/** Releases a reservation through the API (UC-REP-043); one already released stays so. Used in `finally` to leave the cell as found. */
export async function release(page: Page, id: string | null): Promise<void> {
  if (!id) return;
  const found = await findReservation(page, id);
  if (!found || found.status !== 'PENDIENTE') return;
  const answer = await page.request.post(`/api/v1/budget-reservations/${id}/release`, {
    headers: await headers(page, { 'If-Match': `"${found.version}"` })
  });
  if (!answer.ok()) throw new Error(`releasing a reservation answered ${answer.status()}: ${await answer.text()}`);
}

/** A reservation by its id, read from the lists of the years the specs use (there is no read of one). */
async function findReservation(page: Page, id: string): Promise<ReservationJson | undefined> {
  for (const year of [CURRENT_YEAR, CURRENT_YEAR + 1]) {
    const answer = await page.request.get(`/api/v1/budget-reservations?year=${year}&size=200`);
    const found = ((await answer.json()) as { items: ReservationJson[] }).items.find((item) => item.id === id);
    if (found) return found;
  }
  return undefined;
}

/**
 * Takes what [HINT_CELL] has left in [month] of [year] with one reservation, so any amount asked of it afterwards overdraws it
 * (UC-REP-040): the hint specs of the documents whose amount a spec cannot size (an advance's report, a voucher). Answers the
 * reservation to release, or `null` when nothing was left to reserve (the cell is overdrawn already).
 */
export async function reserveWhatIsLeft(page: Page, year: number, month: number, reference: string): Promise<ReservationJson | null> {
  const left = (await availabilityOf(page, year, month)).available;
  return left > 0 ? reserve(page, year, month, left, reference) : null;
}
