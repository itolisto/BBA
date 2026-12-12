import { type Browser, type Page } from '@playwright/test';
import { accountByCode, headers, today } from './api';
import { type BankAccountJson } from './bank-accounts';
import { USERS, signIn } from './session';

/**
 * The first demo company's two seeded bank accounts (db/seeds/100_demo_bank_accounts.sql), which the movement specs record on. A
 * movement is never deleted (BR-TRE-006): every movement a spec records is voided in its `finally` by the finance manager, or by the
 * administrator when the finance manager recorded it (whoever recorded a movement cannot void it, BR-APR-007), which reverses its
 * entry, so the balances of the ledger accounts come back to what they were. The accounts keep their mark of having
 * movements (BR-TRE-002), which no spec changes back.
 */
export const BI = 'BI Monetaria principal';
export const BAC = 'BAC Monetaria quetzales';
/**
 * The other side of the deposits the specs record: a bank-side account no system role and no seeded bank account names, V41's
 * 111020104 "G&t Continental". Since 7d no system role's account may be a movement's other side, the cash account included
 * (BR-TRE-005 as revised 2026-11-26; cash reaches a bank only through a cash session's deposit, UC-POS-004), and since slice 14e
 * "Depósitos en tránsito" (111020115) is the role `CASH_IN_TRANSIT`'s, closed the same way (conflict #19).
 */
export const IN_TRANSIT = '111020104';

/** Bank movement fields the specs read. */
export interface BankMovementJson {
  id: string;
  kind: string;
  bankReference: string;
  status: 'REGISTRADO' | 'ANULADO';
  version: number;
  amount: number;
  date: string;
  entry: { id: string; number: string; status: string };
  reversal: { id: string; number: string } | null;
}

/** A reference no other run used: the spec's prefix and the time, at most 30 characters (UC-TRE-007). */
export const freshReference = (prefix: string): string => `${prefix}-${Date.now() % 10_000_000_000}`.slice(0, 30);

/** A bank account of the signed-in user's company by its name. */
export async function bankAccountByName(page: Page, name: string): Promise<BankAccountJson> {
  const answer = await page.request.get(`/api/v1/bank-accounts?q=${encodeURIComponent(name)}&size=200`);
  if (!answer.ok()) throw new Error(`listing bank accounts answered ${answer.status()}`);
  const account = ((await answer.json()) as { items: BankAccountJson[] }).items.find((item) => item.name === name);
  if (!account) throw new Error(`bank account ${name} not found`);
  return account;
}

/** Records a movement of today through the API as [page]'s user: a deposit against "Depósitos en tránsito" unless [fields] say otherwise. */
export async function recordMovement(
  page: Page,
  reference: string,
  fields: { kind?: string; bankAccount?: string; destination?: string; amount?: number; concept?: string } = {}
): Promise<BankMovementJson> {
  const kind = fields.kind ?? 'DEPOSITO';
  const bankAccount = await bankAccountByName(page, fields.bankAccount ?? BI);
  const other =
    kind === 'TRANSFERENCIA'
      ? { destinationBankAccountId: (await bankAccountByName(page, fields.destination ?? BAC)).id }
      : { counterpartAccountId: (await accountByCode(page, IN_TRANSIT, 'ASSET')).id };
  const answer = await page.request.post('/api/v1/bank-movements', {
    data: {
      kind,
      bankAccountId: bankAccount.id,
      date: today(),
      amount: fields.amount ?? 500000,
      bankReference: reference,
      concept: fields.concept ?? `e2e ${reference}`,
      ...other
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`recording ${reference} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BankMovementJson;
}

/**
 * Voids, as [page]'s user (the finance manager: `bank_movement.void`), every movement of today with the bank reference [reference]
 * that is still `REGISTRADO`; one the spec voided on screen is skipped. Finding them by reference also covers a movement recorded
 * on screen whose id the spec never read.
 */
export async function voidMovements(page: Page, reference: string): Promise<void> {
  const found: BankMovementJson[] = [];
  for (let number = 1; ; number++) {
    const answer = await page.request.get(`/api/v1/bank-movements?status=REGISTRADO&from=${today()}&to=${today()}&size=200&page=${number}`);
    if (!answer.ok()) throw new Error(`listing bank movements answered ${answer.status()}`);
    const body = (await answer.json()) as { items: BankMovementJson[]; page: { hasNext: boolean } };
    found.push(...body.items.filter((item) => item.bankReference === reference));
    if (!body.page.hasNext) break;
  }
  for (const movement of found) {
    const answer = await page.request.post(`/api/v1/bank-movements/${movement.id}/void`, {
      data: { reason: 'e2e: restore' },
      headers: await headers(page, { 'If-Match': `"${movement.version}"` })
    });
    if (!answer.ok()) throw new Error(`voiding ${reference} answered ${answer.status()}: ${await answer.text()}`);
  }
}

/** Voids [reference]'s movements as the finance manager, in a context of its own (the spec's page may be another user's). */
export async function voidAsFinance(browser: Browser, reference: string): Promise<void> {
  const context = await browser.newContext();
  try {
    const page = await context.newPage();
    await signIn(page, USERS.finance);
    await voidMovements(page, reference);
  } finally {
    await context.close();
  }
}
