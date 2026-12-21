import { type Page, expect } from '@playwright/test';
import { headers } from './api';
import { type MemberJson, type SavingJson, createMember, recordPayroll, setInstruction } from './association';
import { todayGt } from './loans';
import { USERS } from './session';

/** The people of the ledger integration's story: who records, who posts, who undoes it, and who only reads (T-ASOC S6). */
export const LEDGER_PEOPLE = {
  operator: USERS.asoOperations,
  accountant: USERS.asoAccountant,
  admin: USERS.asoAdmin,
  auditor: USERS.asoAuditor
} as const;
export type LedgerPeople = Record<keyof typeof LEDGER_PEOPLE, Page>;

/** The month of today in Guatemala, `YYYY-MM`: the seeded 2026 periods are open, and a movement dated today posts in it. */
export const thisMonth = (): string => todayGt().slice(0, 7);

/** The posting accounts the specs choose by code (db/seeds/data/asoc_chart.csv): the members' savings, and the cash account under 111 as the counterpart (not a bank's ledger account, a system role's or a subledger's: the server refuses those, BR-ASO-029). */
export const ACCOUNTS = { ordinary: '311', counterpart: '1110101' } as const;

/**
 * A fresh member with a payroll savings record dated today (Q 500.00 ordinary, Q 300.00 employer, no extraordinary part), recorded by
 * [operator] through the API: a movement for the queue. The seeds set no default for the ordinary savings account or the counterpart.
 */
export async function postableSaving(operator: Page): Promise<{ member: MemberJson; saving: SavingJson }> {
  const member = await createMember(operator, `Asociado e2e ${Date.now()}${Math.floor(Math.random() * 90 + 10)}`);
  await setInstruction(operator, member);
  const saving = await recordPayroll(operator, member, todayGt());
  return { member, saving };
}

/** A movement of the queue as the API answers it (`AssociationPostingResponse`): the fields the specs use. */
export interface MovementJson {
  kind: 'SAVING' | 'PAYMENT' | 'LOT';
  id: string;
  number: string;
  state: 'UNPOSTED' | 'POSTED';
  version: number;
  total: number;
  postedBy?: string | null;
  entry?: { id: string; number: string } | null;
  lines: { role: string | null; side: string; amount: number; accountCode?: string | null; fixed: boolean }[];
}

/** The movement with [number] in this month's queue of [state], read through the API as [page]'s user (every page of it); fails when it is not there. */
export async function movementOf(
  page: Page,
  kind: MovementJson['kind'],
  number: string,
  state: 'UNPOSTED' | 'POSTED'
): Promise<MovementJson> {
  for (let index = 1; index <= 50; index++) {
    const answer = await page.request.get(
      `/api/v1/association/postings?state=${state}&kind=${kind}&month=${thisMonth()}&page=${index}&size=100`
    );
    expect(answer.status(), await answer.text()).toBe(200);
    const body = (await answer.json()) as { items: MovementJson[] };
    const found = body.items.find((item) => item.number === number);
    if (found) return found;
    if (body.items.length < 100) break;
  }
  throw new Error(`no ${state} movement ${number}`);
}

/** Voids a posting through the API as [page]'s user, who did not post it (UC-ASO-082): the movement goes back to the queue. */
export async function voidPosting(page: Page, movement: MovementJson, reason = 'Cierre de prueba'): Promise<void> {
  const answer = await page.request.post(`/api/v1/association/postings/${movement.kind}/${movement.id}/void`, {
    headers: await headers(page, { 'If-Match': `"${movement.version}"` }),
    data: { reason }
  });
  expect(answer.status(), await answer.text()).toBe(200);
}

/**
 * The queue's address for the month, one kind and the page that holds the movement [number] (the screen pages by 50 and the month holds
 * other specs' leftovers, so a fresh movement is not always on the first page): found through the API with the screen's own page size
 * and sort. Fails when the movement is not in that view.
 */
export async function queueUrl(
  page: Page,
  view: 'pendientes' | 'contabilizadas',
  kind: MovementJson['kind'],
  number: string
): Promise<string> {
  const state = view === 'pendientes' ? 'UNPOSTED' : 'POSTED';
  const sort = view === 'contabilizadas' ? '&sort=-postedAt' : '';
  for (let index = 1; index <= 50; index++) {
    const answer = await page.request.get(
      `/api/v1/association/postings?state=${state}&kind=${kind}&month=${thisMonth()}${sort}&page=${index}&size=50`
    );
    expect(answer.status(), await answer.text()).toBe(200);
    const body = (await answer.json()) as { items: MovementJson[]; page: { hasNext: boolean } };
    if (body.items.some((item) => item.number === number)) {
      return `/asociacion/integracion-contable?mes=${thisMonth()}&tipo=${kind}${view === 'contabilizadas' ? '&vista=contabilizadas' : ''}&pagina=${index}`;
    }
    if (!body.page.hasNext) break;
  }
  throw new Error(`no ${state} movement ${number} in ${thisMonth()}`);
}

/**
 * Chooses the account with [code] in the post form's picker for [field] (`ordinaryAccountId`, `counterpartAccountId`, ...): types the
 * code, then takes the option that starts with it.
 */
export async function chooseAccount(page: Page, field: string, code: string): Promise<void> {
  const box = page.getByRole('dialog').getByTestId(`account-${field}`).getByRole('combobox');
  await box.fill(code);
  await page
    .locator('mat-option')
    .filter({ has: page.locator('.code', { hasText: new RegExp(`^${code}$`) }) })
    .click();
  // The choice closes the list: nothing covers the other picker or the Save button.
  await expect(page.getByRole('option')).toHaveCount(0);
}
