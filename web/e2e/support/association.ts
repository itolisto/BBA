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
