import { createHash } from 'node:crypto';
import { type Page, expect } from '@playwright/test';
import { headers } from './api';
import type { MemberJson } from './association';

/** A loan as the specs read it (`AssociationLoanResponse`, UC-ASO-043): the fields the specs use. */
export interface LoanJson {
  id: string;
  folio: string;
  status: string;
  version: number;
  amount: number;
  disbursedOn: string;
  product: string;
  memberId: string;
  memberName: string;
  contractNumber: string | null;
  loanNumber: string | null;
  orderNumber: string | null;
  promissory: { number: string } | null;
  plan: {
    source: string;
    instalments: { number: number; payment: number; dueOn: string }[];
    totals: { payments: number; interest: number; capital: number };
  } | null;
  signedPromissory: { url: string; sha256: string } | null;
  signatures: { seat: string }[] | null;
  rejectionReason?: string | null;
  approvalRoute?: string | null;
  disbursement?: { id: string; number: string; status: string; paymentsApplied: number; version: number } | null;
  standing?: { balance: number; interestDue: number; arrears: number; instalmentsTaken: number; paymentsApplied: number } | null;
  payments?:
    | { id: string; number: string; kind: string; status: string; amount: number; interest: number; capital: number; version?: number }[]
    | null;
  exceptions?: { id: string; number: string; status: string; version: number }[] | null;
  openLot?: { id: string; number: string } | null;
}

/** Today's date in Guatemala as ISO (the server's own clock for dates: UC-ASO-049's signing date, UC-ASO-044's planned date). */
export const todayGt = (): string => new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Guatemala' }).format(new Date());

/** The ISO date [days] after today in Guatemala. */
export function inDays(days: number): string {
  const [year, month, day] = todayGt().split('-').map(Number);
  return new Date(Date.UTC(year, month - 1, day + days)).toISOString().slice(0, 10);
}

/** `YYYY-MM-DD` as `DD/MM/YYYY`, the way the date inputs are typed. */
export const typedDate = (iso: string): string => iso.split('-').reverse().join('/');

/** The terms of a quote the specs use: a financing of Q 10,000.00 over 24 months at the tariff, disbursed in 30 days. */
export const QUOTE = { product: 'FINANCIAMIENTO', amount: 1_000_000, termMonths: 24, method: 'VENCIDA', policy: 'TARIFARIO' };

/** Saves a quote for [member] through the API (UC-ASO-040) as [page]'s user, with its disbursement in 30 days unless [fields] say. */
export async function quoteFor(page: Page, member: MemberJson, fields: Record<string, unknown> = {}): Promise<LoanJson> {
  const answer = await page.request.post('/api/v1/association/loans', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { ...QUOTE, disbursedOn: inDays(30), memberId: member.id, purpose: 'Compra de prueba', ...fields }
  });
  expect(answer.status(), await answer.text()).toBe(201);
  return (await answer.json()) as LoanJson;
}

/** The loan with its plan, history and rounds (UC-ASO-043). */
export async function loanById(page: Page, id: string): Promise<LoanJson> {
  const answer = await page.request.get(`/api/v1/association/loans/${id}`);
  expect(answer.status()).toBe(200);
  return (await answer.json()) as LoanJson;
}

/** A write on the loan with the version it has now (`If-Match`); answers the loan. */
export async function act(page: Page, loan: LoanJson, path: string, data?: Record<string, unknown>): Promise<LoanJson> {
  const current = await loanById(page, loan.id);
  const answer = await page.request.post(`/api/v1/association/loans/${loan.id}/${path}`, {
    headers: await headers(page, { 'If-Match': `"${current.version}"` }),
    ...(data ? { data } : {})
  });
  expect(answer.status(), `${path}: ${await answer.text()}`).toBe(200);
  await answer.json();
  return loanById(page, loan.id);
}

/** The analyst's reception with a favourable analysis (UC-ASO-044) as [page]'s user: the loan is `EN_APROBACION`. */
export const receiveLoan = (page: Page, loan: LoanJson, result: 'FAVORABLE' | 'DESFAVORABLE' = 'FAVORABLE'): Promise<LoanJson> =>
  act(page, loan, 'receive', {
    requestReference: `SOL-${Date.now()}${Math.floor(Math.random() * 90 + 10)}`,
    analysisResult: result,
    analysisText: 'Análisis de prueba'
  });

/** The approval (UC-ASO-045) as [page]'s user (the Gerencia up to Q 50,000.00, the Junta above it); [places] also issues the pagaré. */
export const approveLoan = (page: Page, loan: LoanJson, places = false): Promise<LoanJson> =>
  act(page, loan, 'approve', {
    disbursementDate: loan.disbursedOn,
    ...(places ? { issuePlace: 'Ciudad de Guatemala', paymentPlace: 'Oficina de la Asociación' } : {})
  });

/** Issues the pagaré (UC-ASO-047) as [page]'s user. */
export const issuePromissory = (page: Page, loan: LoanJson): Promise<LoanJson> =>
  act(page, loan, 'promissory-note', { issuePlace: 'Ciudad de Guatemala', paymentPlace: 'Oficina de la Asociación' });

/** A one-page PDF of a few bytes, different at each call (the signed pagaré's hash is unique among live loans, BR-ASO-019). */
export function tinyPdf(): Buffer {
  const text =
    '%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n' +
    `3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>endobj\ntrailer<</Root 1 0 R>>\n%unique ${crypto.randomUUID()}\n%%EOF\n`;
  return Buffer.from(text, 'latin1');
}

export const sha256 = (bytes: Buffer): string => createHash('sha256').update(bytes).digest('hex');

/**
 * Files a signed pagaré through the API (UC-ASO-059 asks, the browser sends, UC-ASO-049 confirms) as [page]'s user: the loan is
 * `EN_LIBERACION`. The signing date is today, the pagaré's issue date.
 */
export async function fileSignedPromissory(page: Page, loan: LoanJson, bytes: Buffer = tinyPdf()): Promise<LoanJson> {
  const asked = await page.request.post(`/api/v1/association/loans/${loan.id}/promissory-note/upload`, {
    headers: await headers(page),
    data: { contentType: 'application/pdf', size: bytes.length }
  });
  expect(asked.status(), await asked.text()).toBe(201);
  const upload = (await asked.json()) as { uploadId: string; pagare: { url: string; headers: Record<string, string> } };
  const sent = await fetch(upload.pagare.url, { method: 'PUT', headers: upload.pagare.headers, body: new Uint8Array(bytes) });
  expect(sent.ok).toBe(true);
  return act(page, loan, 'promissory-note/confirm', {
    uploadId: upload.uploadId,
    signedOn: todayGt(),
    contractSignedReference: `FIRMA-${Date.now()}${Math.floor(Math.random() * 90 + 10)}`
  });
}

/** A seat's signature of the release (UC-ASO-050) as [page]'s user; the second one authorises the loan. */
export const signRelease = (page: Page, loan: LoanJson): Promise<LoanJson> => act(page, loan, 'release/sign');

/** The release's rejection (UC-ASO-051) as [page]'s user. */
export const rejectRelease = (page: Page, loan: LoanJson, reason: string): Promise<LoanJson> =>
  act(page, loan, 'release/reject', { reason });

/** The discard of a quote (UC-ASO-058) as [page]'s user. */
export const discardQuote = (page: Page, loan: LoanJson): Promise<LoanJson> => act(page, loan, 'discard');
