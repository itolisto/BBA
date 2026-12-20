import { type Page, expect } from '@playwright/test';
import { headers } from './api';

/** A member of the association as the specs read it. */
export interface MemberJson {
  id: string;
  number: string;
  name: string;
  status: string;
  version: number;
  bank: { accountNumber: string; verified: boolean; setBy: string | null } | null;
}

/** A code no other member has: `E2E-` and the clock's digits (at most 20 characters). */
export const freshCode = (): string => `E2E-${Date.now()}${Math.floor(Math.random() * 90 + 10)}`.slice(0, 20);

/**
 * Registers a member through the API as [page]'s user (a member is never deleted, so specs register their own and leave it). An
 * `ACTIVO` one carries the dates that status needs (BR-ASO-003).
 */
export async function createMember(page: Page, name: string, status: 'POR_CONFIRMAR' | 'ACTIVO' = 'ACTIVO'): Promise<MemberJson> {
  const answer = await page.request.post('/api/v1/association/members', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: {
      employerCode: freshCode(),
      name,
      ...(status === 'ACTIVO' ? { status, hiredOn: '2020-01-01', affiliatedOn: '2020-02-01' } : {})
    }
  });
  expect(answer.status()).toBe(201);
  return (await answer.json()) as MemberJson;
}

export async function memberById(page: Page, id: string): Promise<MemberJson> {
  return (await (await page.request.get(`/api/v1/association/members/${id}`)).json()) as MemberJson;
}

/** A seeded member by its name ("Asociado demo 7"), read through the API. */
export async function memberByName(page: Page, name: string): Promise<MemberJson> {
  const answer = await page.request.get(`/api/v1/association/members?q=${encodeURIComponent(name)}`);
  const found = ((await answer.json()) as { items: MemberJson[] }).items.find((item) => item.name === name);
  if (!found) throw new Error(`no member ${name}`);
  return found;
}

/** Sets a member's bank details through the API (UC-ASO-007) as [page]'s user; answers the member. */
export async function setBank(page: Page, member: MemberJson, number: string): Promise<MemberJson> {
  const answer = await page.request.put(`/api/v1/association/members/${member.id}/bank`, {
    headers: await headers(page, { 'If-Match': `"${member.version}"` }),
    data: { bankCode: 'BI', bankAccountType: 'MONETARIA', bankAccountNumber: number }
  });
  expect(answer.status()).toBe(200);
  return (await answer.json()) as MemberJson;
}

/** Cents as the screens write them (`1,120.00`), with the quetzal sign (`Q 1,120.00`) when [sign] is set. */
export function moneyText(cents: number, sign = false): string {
  const text = `${Math.trunc(Math.abs(cents) / 100).toLocaleString('en-US')}.${String(Math.abs(cents) % 100).padStart(2, '0')}`;
  return `${cents < 0 ? '-' : ''}${sign ? 'Q ' : ''}${text}`;
}

/**
 * A past month no other run of a spec is likely to have used (`YYYY-MM` between 2021-01 and 2025-12): a payroll record is unique per
 * member and month, and the month's list shows every member's records, so a spec that reads a month picks its own.
 */
export const freshMonth = (): string =>
  `${2021 + Math.floor(Math.random() * 5)}-${String(1 + Math.floor(Math.random() * 12)).padStart(2, '0')}`;

/** The last day of [month] (`YYYY-MM-DD`): a day a record of that month may carry (the members' affiliation is 2020-02-01). */
export const lastDayOf = (month: string): string => {
  const [year, number] = month.split('-').map(Number);
  return `${month}-${String(new Date(Date.UTC(year, number, 0)).getUTCDate()).padStart(2, '0')}`;
};

/** A savings record as the specs read it (`SavingResponse`). */
export interface SavingJson {
  id: string;
  number: string;
  kind: 'PLANILLA' | 'DEPOSITO' | 'RETIRO';
  status: 'REGISTRADO' | 'ANULADO';
  date: string;
  month: string;
  ordinary: number;
  extraordinary: number;
  employer: number;
  flagged: boolean;
  reason: string | null;
  version: number;
  createdBy: string | null;
}

/**
 * Appends a payroll instruction to a member through the API (UC-ASO-009) as [page]'s user: base salary Q 10,000.00 (1,000,000 cents)
 * and an ordinary deduction of 500 bps, which is 50,000 cents, from [effectiveMonth]; with [extraBps] the extraordinary deduction is
 * that share of the salary. The employer's 300 bps are 30,000 cents.
 */
export async function setInstruction(
  page: Page,
  member: MemberJson,
  effectiveMonth = '2020-03',
  fields: Record<string, unknown> = {}
): Promise<void> {
  const answer = await page.request.post(`/api/v1/association/members/${member.id}/instructions`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: {
      effectiveMonth,
      state: 'HABILITADA',
      baseSalary: 1_000_000,
      ordinaryBps: 500,
      extraMode: 'NO_APLICA',
      otherAmount: 0,
      ...fields
    }
  });
  expect(answer.status()).toBe(201);
}

/** A payroll savings record through the API (UC-ASO-020) as [page]'s user; the amounts default to what the instruction of [setInstruction] expects. */
export async function recordPayroll(
  page: Page,
  member: MemberJson,
  date: string,
  fields: Record<string, unknown> = {}
): Promise<SavingJson> {
  const answer = await page.request.post(`/api/v1/association/members/${member.id}/savings/payroll`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { date, reference: `E2E-${Date.now()}`, salary: 1_000_000, ordinary: 50_000, extraordinary: 0, employer: 30_000, ...fields }
  });
  expect(answer.status()).toBe(201);
  return (await answer.json()) as SavingJson;
}

/** A deposit or a withdrawal (UC-ASO-021) through the API as [page]'s user; the amounts are magnitudes. */
export async function recordMovement(
  page: Page,
  member: MemberJson,
  kind: 'DEPOSITO' | 'RETIRO',
  date: string,
  amounts: { ordinary?: number; extraordinary?: number }
): Promise<SavingJson> {
  const answer = await page.request.post(`/api/v1/association/members/${member.id}/savings/movements`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { kind, channel: 'CAJA', date, reference: `E2E-${Date.now()}`, ordinary: 0, extraordinary: 0, ...amounts }
  });
  expect(answer.status()).toBe(201);
  return (await answer.json()) as SavingJson;
}

/** The totals of a month's list as the API answers them (UC-ASO-026). */
export async function monthTotals(page: Page, month: string): Promise<{ ordinary: number; extraordinary: number; employer: number }> {
  const answer = await page.request.get(`/api/v1/association/savings?month=${month}&size=1`);
  expect(answer.status()).toBe(200);
  return ((await answer.json()) as { totals: { ordinary: number; extraordinary: number; employer: number } }).totals;
}
