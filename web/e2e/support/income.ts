import { type Page } from '@playwright/test';
import { type EntryJson, accountByCode, headers, today } from './api';

/** "Otros Servicios prestados": an income account (family 41, net sales) that requires no dimension. */
export const INCOME_ACCOUNT = '411020110';
export const CASH_ACCOUNT = '111010101';

/**
 * Posts a balanced entry, today unless [date] says otherwise, as [page]'s user: each income line credited (on its branch, or none) against one cash debit. The
 * dashboards' specs post one to have income in the year (a margin with a level, regions with income) and void it in `finally` as
 * another user (an entry's author cannot void it, BR-APR-007); an entry and its reversal net to zero.
 */
export async function postIncome(
  page: Page,
  concept: string,
  lines: { branchId: string | null; cents: number }[],
  date = today()
): Promise<EntryJson> {
  const income = await accountByCode(page, INCOME_ACCOUNT, 'INCOME');
  const cash = await accountByCode(page, CASH_ACCOUNT, 'ASSET');
  const total = lines.reduce((sum, line) => sum + line.cents, 0);
  const answer = await page.request.post('/api/v1/journal-entries', {
    data: {
      date,
      concept,
      lines: [
        { accountId: cash.id, debit: total, credit: 0 },
        ...lines.map((line) => ({ accountId: income.id, debit: 0, credit: line.cents, branchId: line.branchId }))
      ]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`posting an entry answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as EntryJson;
}
