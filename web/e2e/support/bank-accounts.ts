import { type Page } from '@playwright/test';
import { accountByCode, headers } from './api';

/** Bank account fields the specs read. */
export interface BankAccountJson {
  id: string;
  name: string;
  bankName: string;
  accountNumber: string;
  active: boolean;
  version: number;
  ledgerAccount: { id: string; code: string; name: string };
}

/**
 * The ledger account the specs of the second company create bank accounts on: Banco Internacional, quetzales (111020105), an
 * active posting asset account of the official chart no seed names. A bank account is never deleted (BR-TRE-003), but the
 * uniqueness of its ledger account and number holds among the active ones only (BR-TRE-002), so deactivating frees them.
 */
export const SPEC_LEDGER = '111020105';

/** A number no other active account of the bank has: digits and dashes, as the bank prints it (BR-TRE-002). */
export const freshNumber = (): string => `77-${Date.now() % 1_000_000_000}-${Math.floor(Math.random() * 10)}`;

/** The ledger account [code] of the signed-in user's company, which must be an active posting account. */
export async function ledgerAccount(page: Page, code: string): Promise<{ id: string; code: string; name: string }> {
  const account = await accountByCode(page, code, 'ASSET');
  const full = account as typeof account & { status?: string };
  if (account.role !== 'POSTING' || full.status !== 'ACTIVE') throw new Error(`${code} is not an active posting account`);
  return account;
}

/** Creates a bank account on [code] through the API as [page]'s user. */
export async function createBankAccount(page: Page, name: string, code = SPEC_LEDGER): Promise<BankAccountJson> {
  const ledger = await ledgerAccount(page, code);
  const answer = await page.request.post('/api/v1/bank-accounts', {
    data: { name, bankName: 'Banco Internacional', accountType: 'MONETARIA', accountNumber: freshNumber(), ledgerAccountId: ledger.id },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`creating ${name} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BankAccountJson;
}

/**
 * Deactivates every active bank account of the company on the ledger account [code], so the next run can take it again. Called
 * before a spec creates (a killed run leaves one behind) and in its `finally` (it also covers an account created on screen whose
 * id the spec never read).
 */
export async function freeLedger(page: Page, code = SPEC_LEDGER): Promise<void> {
  // Read every page first: deactivating while paging an `active=true` list would shift the pages.
  const found: BankAccountJson[] = [];
  for (let number = 1; ; number++) {
    const answer = await page.request.get(`/api/v1/bank-accounts?active=true&size=200&page=${number}`);
    if (!answer.ok()) throw new Error(`listing bank accounts answered ${answer.status()}`);
    const body = (await answer.json()) as { items: BankAccountJson[]; page: { hasNext: boolean } };
    found.push(...body.items.filter((item) => item.ledgerAccount.code === code));
    if (!body.page.hasNext) break;
  }
  for (const account of found) {
    const patch = await page.request.patch(`/api/v1/bank-accounts/${account.id}`, {
      data: { active: false },
      headers: await headers(page, { 'If-Match': `"${account.version}"` })
    });
    if (!patch.ok()) throw new Error(`deactivating ${account.name} answered ${patch.status()}: ${await patch.text()}`);
  }
}
