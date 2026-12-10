import { type Page } from '@playwright/test';
import { type EntryJson, accountByCode, headers, today } from './api';
import { CASH_ACCOUNT } from './income';

/** "Banco Internacional": a posting account under 221, the loans, which the demo map classifies as financing ("Capital de préstamo"). */
export const LOAN_ACCOUNT = '221010101';

/** The statement's figures the specs compare the screen with (UC-FIN-011). */
export interface FigureJson {
  inflow: number;
  outflow: number;
  net: number;
}
export interface CashFlowJson {
  months: {
    month: number;
    opening: number;
    closing: number;
    balanced: boolean;
    activities: { activity: string; net: number; rubros: { code: string; name: string; net: number }[] }[];
    unclassified: FigureJson;
    openingEntries: FigureJson;
  }[];
}

/** The statement of January to [month] of [year], read through the API with the page's cookies. */
export async function cashFlowOf(page: Page, year: number, month: number): Promise<CashFlowJson> {
  const answer = await page.request.get(`/api/v1/reports/cash-flow?year=${year}&fromMonth=1&toMonth=${month}`);
  if (!answer.ok()) throw new Error(`the cash-flow statement answered ${answer.status()}`);
  return (await answer.json()) as CashFlowJson;
}

/** A month's net of one activity. */
export const activityNet = (statement: CashFlowJson, month: number, activity: string): number =>
  statement.months.find((entry) => entry.month === month)!.activities.find((entry) => entry.activity === activity)!.net;

/**
 * Posts a loan received today as [page]'s user: the cash debited and the loan account credited. A manual entry on cash, which the
 * specs void in `finally` as another person (an entry's author cannot void it, BR-APR-007).
 */
export async function postLoan(page: Page, concept: string, cents: number): Promise<EntryJson> {
  const cash = await accountByCode(page, CASH_ACCOUNT, 'ASSET');
  const loan = await accountByCode(page, LOAN_ACCOUNT, 'LIABILITY');
  const answer = await page.request.post('/api/v1/journal-entries', {
    data: {
      date: today(),
      concept,
      lines: [
        { accountId: cash.id, debit: cents, credit: 0 },
        { accountId: loan.id, debit: 0, credit: cents }
      ]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`posting the loan answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as EntryJson;
}

/** One row of the map as the API answers it (UC-TRE-027). */
export interface MapRowJson {
  accountId: string;
  code: string;
  own: { rubroId: string; version: number } | null;
}

/** The map's row of an account by code. */
export async function mapRowOf(page: Page, code: string): Promise<MapRowJson> {
  const answer = await page.request.get('/api/v1/cash-flow-map');
  const found = ((await answer.json()) as { items: MapRowJson[] }).items.find((row) => row.code === code);
  if (!found) throw new Error(`account ${code} is not in the cash-flow map`);
  return found;
}

/** Puts an account's own rubro back to none through the API (UC-TRE-031), whatever the screen left. */
export async function clearMapRow(page: Page, code: string): Promise<void> {
  const row = await mapRowOf(page, code);
  if (!row.own) return;
  const answer = await page.request.delete(`/api/v1/cash-flow-map/${row.accountId}`, {
    headers: await headers(page, { 'If-Match': `"${row.own.version}"` })
  });
  if (!answer.ok()) throw new Error(`clearing the rubro of ${code} answered ${answer.status()}`);
}
