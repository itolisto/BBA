import { type Browser, type Page } from '@playwright/test';
import { headers } from './api';
import { signIn } from './session';
import { WEB_URL } from './stack';

/** Supplier fields the specs read. */
export interface SupplierJson {
  id: string;
  code: string;
  status: string;
  legalName: string;
  version: number;
}

/**
 * A page of a new browser context signed in as [email]: each of the three people of an approval has their own. The context gets
 * the config's base address itself: the one a test's `browser` hands out loses it once the test has timed out, and a `finally`
 * that retires what the test made (its cleanup) would then fail with "Cannot navigate to invalid URL" on top of the timeout.
 */
export async function personPage(browser: Browser, email: string): Promise<Page> {
  const page = await (await browser.newContext({ baseURL: WEB_URL })).newPage();
  await signIn(page, email);
  return page;
}

/** A NIT no other supplier of the company has (eight random digits). */
export const freshNit = (): string => String(10_000_000 + Math.floor(Math.random() * 89_999_999));

/** Requests a qualified supplier (BR-SUP-006: every mark, paid by cheque) through the API as [page]'s user. */
export async function requestSupplier(page: Page, name: string, fields: Record<string, unknown> = {}): Promise<SupplierJson> {
  const answer = await page.request.post('/api/v1/suppliers', {
    data: {
      legalName: name,
      nit: freshNit(),
      fiscalVerified: true,
      legalDocsReviewed: true,
      dueDiligenceDone: true,
      conflictOfInterestReviewed: true,
      paymentMethod: 'CHEQUE',
      // Required since slice T-SUP (BR-SUP-008 as revised: no default).
      isrRegime: 'UTILIDADES',
      vatRegime: 'GENERAL_12',
      ...fields
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`requesting ${name} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as SupplierJson;
}

/** Runs an action (`validate`, `approve`, `deactivate`, ...) with the supplier's current version as `If-Match`. */
export async function act(page: Page, id: string, action: string, body?: Record<string, unknown>): Promise<SupplierJson> {
  const current = (await (await page.request.get(`/api/v1/suppliers/${id}`)).json()) as SupplierJson;
  const answer = await page.request.post(`/api/v1/suppliers/${id}/${action}`, {
    ...(body ? { data: body } : {}),
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as SupplierJson;
}
