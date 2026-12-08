import { type Page } from '@playwright/test';
import { headers } from './api';
import { freshNit } from './suppliers';

/** Customer fields the specs read. */
export interface CustomerJson {
  id: string;
  code: string;
  status: string;
  legalName: string;
  version: number;
}

/**
 * Requests a customer through the API as [page]'s user (UC-CLI-003). It is qualified (BR-CLI-010: the fiscal mark on), so the
 * reviewer can validate it; the defaults are a cash customer subject to IVA (BR-CLI-003), segment INSTITUCIONAL (T-AR, BR-CLI-013:
 * a segment is required, and this one may have credit).
 */
export async function requestCustomer(page: Page, name: string, fields: Record<string, unknown> = {}): Promise<CustomerJson> {
  const answer = await page.request.post('/api/v1/customers', {
    data: { legalName: name, nit: freshNit(), fiscalVerified: true, segment: 'INSTITUCIONAL', ...fields },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`requesting ${name} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as CustomerJson;
}

/** Runs an action (`validate`, `approve`, `stop`, ...) with the customer's current version as `If-Match`. */
export async function actOnCustomer(page: Page, id: string, action: string, body?: Record<string, unknown>): Promise<CustomerJson> {
  const current = (await (await page.request.get(`/api/v1/customers/${id}`)).json()) as CustomerJson;
  const answer = await page.request.post(`/api/v1/customers/${id}/${action}`, {
    ...(body ? { data: body } : {}),
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as CustomerJson;
}
