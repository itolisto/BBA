import { type Page } from '@playwright/test';
import { headers } from './api';
import { branchId } from './purchase-orders';
import { USERS } from './session';

// Slice 14c-3: what the petty-cash specs share. A fund is created by the administrator (`petty_cash.configure`) with a cash account
// of the demo chart's "CAJA CHICA" group (the pool below, which no seed uses) and kept by the treasurer (TESORERIA,
// `petty_cash.operate`). A fund is never deleted and keeps its account even closed (`petty_cash_fund_account_uq`), so the pool of
// five accounts is spent by every fund a run creates: the specs share ONE active fund (`sharedFund`) and create their own only
// where the spec is about creating or closing one (two of them). What a spec records on the shared fund it discards, so its box
// and its open vouchers are empty again for the next.

export const FUND_ACCOUNT_POOL = ['111010201', '111010203', '111010204', '111010205', '111010206'];

/** The shared fund's name and authorised amount (Q3,000.00). */
export const SHARED_FUND = 'Caja chica compartida e2e';
export const SHARED_FUND_AMOUNT = 300_000;

export interface FundJson {
  id: string;
  name: string;
  version: number;
  status: 'ACTIVO' | 'CERRADO';
  account: { id: string; code: string };
  custodian: { id: string; name: string };
}

export interface VoucherJson {
  id: string;
  version: number;
  voucherNo: number;
  status: 'ABIERTO' | 'EN_REPOSICION' | 'REPUESTO' | 'DESCARTADO';
}

export async function treasuryUserId(page: Page): Promise<string> {
  const answer = await page.request.get(`/api/v1/users?q=${encodeURIComponent(USERS.treasury)}&size=50`);
  const items = ((await answer.json()) as { items: { id: string; email: string }[] }).items;
  const found = items.find((user) => user.email === USERS.treasury);
  if (!found) throw new Error('the treasurer is not a user of the demo company');
  return found.id;
}

/** Every fund, the closed ones too (the list answers one status at a time when asked for it). */
async function fundsOf(page: Page): Promise<FundJson[]> {
  const funds: FundJson[] = [];
  for (const status of ['ACTIVO', 'CERRADO']) {
    const answer = await page.request.get(`/api/v1/petty-cash-funds?status=${status}&size=200`);
    funds.push(...((await answer.json()) as { items: FundJson[] }).items);
  }
  return funds;
}

/** The first account of the pool no fund holds, closed ones included, through the API as [page]'s user. */
export async function freeAccount(page: Page): Promise<{ id: string; code: string }> {
  const taken = new Set((await fundsOf(page)).map((fund) => fund.account.code));
  const accounts = (
    (await (await page.request.get('/api/v1/accounts?family=ASSET&size=200')).json()) as {
      items: { id: string; code: string }[];
    }
  ).items;
  const free = accounts.find((account) => FUND_ACCOUNT_POOL.includes(account.code) && !taken.has(account.code));
  if (!free) throw new Error('every cash account of the pool already holds a fund');
  return free;
}

export async function createFund(page: Page, name: string, amount: number): Promise<FundJson> {
  const answer = await page.request.post('/api/v1/petty-cash-funds', {
    data: {
      name,
      accountId: (await freeAccount(page)).id,
      branchId: await branchId(page),
      custodianUserId: await treasuryUserId(page),
      amount
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`creating a fund answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as FundJson;
}

/** The shared fund: the active one of that name, or a new one of Q3,000.00 (the administrator's page creates it). */
export async function sharedFund(admin: Page): Promise<FundJson> {
  const found = (await fundsOf(admin)).find((fund) => fund.name === SHARED_FUND && fund.status === 'ACTIVO');
  return found ?? createFund(admin, SHARED_FUND, SHARED_FUND_AMOUNT);
}

/** Leaves the fund closed (its balance is 0 and nothing is open), through the API. */
export async function closeFund(page: Page, id: string | null): Promise<void> {
  if (!id) return;
  const fund = (await (await page.request.get(`/api/v1/petty-cash-funds/${id}`)).json()) as FundJson;
  if (fund.status === 'CERRADO') return;
  await page.request.patch(`/api/v1/petty-cash-funds/${id}`, {
    data: { status: 'CERRADO' },
    headers: await headers(page, { 'If-Match': `"${fund.version}"` })
  });
}

/** Records a voucher of [amount] cents through the API as the fund's custodian ([page] is the treasurer's). */
export async function recordVoucher(page: Page, fund: FundJson, amount: number, accountId: string): Promise<VoucherJson> {
  const answer = await page.request.post('/api/v1/petty-cash-vouchers', {
    data: {
      fundId: fund.id,
      voucherDate: new Date(Date.now() - 6 * 3600 * 1000).toISOString().slice(0, 10),
      documentKind: 'RECIBO',
      documentRef: `E2E-${Date.now()}`,
      description: 'Papelería de la prueba e2e',
      accountId,
      branchId: await branchId(page),
      amount
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`recording a voucher answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as VoucherJson;
}

/** Discards an open voucher through the API as the fund's custodian. */
export async function discardVoucher(page: Page, id: string | null): Promise<void> {
  if (!id) return;
  const voucher = (await (await page.request.get(`/api/v1/petty-cash-vouchers/${id}`)).json()) as VoucherJson;
  if (voucher.status !== 'ABIERTO') return;
  await page.request.post(`/api/v1/petty-cash-vouchers/${id}/discard`, {
    data: { reason: 'Limpieza de la prueba e2e' },
    headers: await headers(page, { 'If-Match': `"${voucher.version}"` })
  });
}
