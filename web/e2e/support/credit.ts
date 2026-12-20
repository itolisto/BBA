import { type Browser, type Page, expect } from '@playwright/test';
import { headers } from './api';
import { createMember, memberById, setBank, type MemberJson } from './association';
import { type LoanJson, act, approveLoan, fileSignedPromissory, quoteFor, receiveLoan, signRelease, todayGt } from './loans';
import { USERS } from './session';
import { personPage } from './suppliers';

/**
 * One signed-in page per person named, closed together when [run] ends (a person's browser context of its own: the people of a
 * credit are distinct, BR-ASO-017, BR-ASO-020). The keys are the caller's own names for them.
 */
export async function withPeople<K extends string>(
  browser: Browser,
  who: Record<K, string>,
  run: (pages: Record<K, Page>) => Promise<void>
): Promise<void> {
  const pages: Page[] = [];
  const opened = {} as Record<K, Page>;
  try {
    for (const [key, email] of Object.entries<string>(who)) {
      const page = await personPage(browser, email);
      pages.push(page);
      opened[key as K] = page;
    }
    await run(opened);
  } finally {
    for (const page of pages) await page.context().close();
  }
}

/** A name no other member has: specs register their own members and leave them (a member is never deleted). */
export const freshName = (): string => `Asociado e2e ${Date.now()}${Math.floor(Math.random() * 90 + 10)}`;

/** The people who take a loan to its release, as the specs name them. */
export const CREDIT_PEOPLE = {
  operator: USERS.asoOperations,
  analyst: USERS.asoAnalyst,
  gerencia: USERS.asoManager,
  junta: USERS.asoBoard,
  presidency: USERS.asoPresidency,
  boardTreasury: USERS.asoBoardTreasury
} as const;

type CreditPages = Record<keyof typeof CREDIT_PEOPLE, Page>;

/** Verifies the member's bank details as [page]'s user, who is not the one who set them (UC-ASO-008). */
export async function verifyBank(page: Page, member: MemberJson): Promise<MemberJson> {
  const current = await memberById(page, member.id);
  const answer = await page.request.post(`/api/v1/association/members/${member.id}/bank/verify`, {
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  expect(answer.status(), await answer.text()).toBe(200);
  return (await answer.json()) as MemberJson;
}

/** A member of the association, with verified bank details when [bank] says so (set by the operator, verified by the Gerencia). */
export async function memberFor(pages: Pick<CreditPages, 'operator' | 'gerencia'>, bank: 'none' | 'unverified' | 'verified') {
  const member = await createMember(pages.operator, freshName());
  if (bank === 'none') return member;
  // Digits and dashes as the bank prints them, a number no other member has.
  const number = `${100 + Math.floor(Math.random() * 900)}-${String(Date.now() % 1_000_000).padStart(6, '0')}-${Math.floor(Math.random() * 10)}`;
  const set = await setBank(pages.operator, member, number);
  return bank === 'verified' ? verifyBank(pages.gerencia, set) : set;
}

export interface LoanOptions {
  amount?: number;
  /** The planned date: today for a loan that is to be disbursed (UC-ASO-053: not before its date), else in 30 days. */
  disbursedOn?: string;
  bank?: 'none' | 'unverified' | 'verified';
  /** Fields of the quote beyond the defaults (a single-payment product's `maturity`, with `termMonths` and `method` left out). */
  quote?: Record<string, unknown>;
}

/** A loan `EN_APROBACION`: quoted by the operator, analysed by the analyst. */
export async function creditInApproval(pages: CreditPages, options: LoanOptions = {}): Promise<{ loan: LoanJson; member: MemberJson }> {
  const member = await memberFor(pages, options.bank ?? 'none');
  const quote = await quoteFor(pages.operator, member, {
    ...(options.amount ? { amount: options.amount } : {}),
    ...(options.disbursedOn ? { disbursedOn: options.disbursedOn } : {}),
    ...(options.quote ?? {})
  });
  return { loan: await receiveLoan(pages.analyst, quote), member };
}

/** A loan `EN_LIBERACION`: approved (the Gerencia, or the Junta above Q 50,000.00), its pagaré issued, the signed one filed. */
export async function creditInRelease(pages: CreditPages, options: LoanOptions = {}): Promise<{ loan: LoanJson; member: MemberJson }> {
  const { loan, member } = await creditInApproval(pages, options);
  const approver = (options.amount ?? 0) > 5_000_000 ? pages.junta : pages.gerencia;
  const approved = await approveLoan(approver, loan, true);
  return { loan: await fileSignedPromissory(pages.operator, approved), member };
}

/** A loan `AUTORIZADO` with its order: both seats signed, by two people who then never record the disbursement (BR-ASO-021). */
export async function creditAuthorised(pages: CreditPages, options: LoanOptions = {}): Promise<{ loan: LoanJson; member: MemberJson }> {
  const { loan, member } = await creditInRelease(pages, { disbursedOn: todayGt(), ...options });
  const first = await signRelease(pages.presidency, loan);
  const second = await signRelease(pages.boardTreasury, first);
  expect(second.status).toBe('AUTORIZADO');
  return { loan: second, member };
}

/** The credit's rejection (UC-ASO-046) as [page]'s user: how a spec closes a credit it leaves open. */
export const rejectCredit = (page: Page, loan: LoanJson, reason = 'Cierre de prueba'): Promise<LoanJson> =>
  act(page, loan, 'reject', { reason });

/** A disbursement as the API answers it (`DisbursementResponse`): the fields the specs use. */
export interface DisbursementJson {
  id: string;
  number: string;
  version: number;
  status: string;
  loanId: string;
  orderNumber: string;
  reference: string;
}

/** A cheque number no other disbursement has (a cheque number is never reused on its account: 13 digits, at most 20). */
export const freshCheque = (): string => `${Date.now()}${Math.floor(Math.random() * 9)}`;

/** The bank accounts of the association (db/seeds/105): the one at Banco Industrial and the one at BAC, by name. */
export const BANK = { industrial: 'Monetaria principal de la asociación', bac: 'Monetaria de operaciones' } as const;

/** The id of the active bank account named [name], read as [page]'s user (`bank.read`). */
export async function bankAccountId(page: Page, name: string): Promise<string> {
  const answer = await page.request.get('/api/v1/bank-accounts?active=true&size=200');
  expect(answer.status()).toBe(200);
  const found = ((await answer.json()) as { items: { id: string; name: string }[] }).items.find((item) => item.name === name);
  if (!found) throw new Error(`no bank account ${name}`);
  return found.id;
}

/** The receivable account the demo's disbursements debit (a posting account of group 112; the demo sets no `LOAN_*` default). */
export const RECEIVABLE = { code: '1120102', name: 'Cuenta por cobrar asociado A' } as const;

/** The id of [RECEIVABLE], read as [page]'s user (`account.read`). */
export async function receivableAccountId(page: Page): Promise<string> {
  const answer = await page.request.get('/api/v1/accounts?family=ASSET&size=200&sort=code');
  expect(answer.status()).toBe(200);
  const found = ((await answer.json()) as { items: { id: string; code: string }[] }).items.find((item) => item.code === RECEIVABLE.code);
  if (!found) throw new Error(`no account ${RECEIVABLE.code}`);
  return found.id;
}

/** Records a cheque disbursement of an order through the API as [page]'s user (UC-ASO-053), as the order says. */
export async function disburseByCheque(page: Page, loan: LoanJson, accountId: string): Promise<DisbursementJson> {
  const answer = await page.request.post('/api/v1/association/disbursements', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: {
      loanId: loan.id,
      method: 'CHEQUE',
      bankAccountId: accountId,
      reference: freshCheque(),
      amount: loan.amount,
      disbursedOn: loan.disbursedOn,
      receivableAccountId: await receivableAccountId(page)
    }
  });
  expect(answer.status(), await answer.text()).toBe(201);
  return (await answer.json()) as DisbursementJson;
}

/** Voids a disbursement through the API as [page]'s user, who is not the recorder (UC-ASO-054): puts a spec's books back. */
export async function voidDisbursement(page: Page, disbursement: Pick<DisbursementJson, 'id' | 'version'>, reason = 'Cierre de prueba') {
  const answer = await page.request.post(`/api/v1/association/disbursements/${disbursement.id}/void`, {
    headers: await headers(page, { 'If-Match': `"${disbursement.version}"` }),
    data: { reason }
  });
  expect(answer.status(), await answer.text()).toBe(200);
}
