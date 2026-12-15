import { type Browser, type Page } from '@playwright/test';
import { headers } from './api';
import { USERS } from './session';
import { personPage } from './suppliers';

/** A matrix version as the specs read it (UC-CLI-026, UC-CLI-031). */
export interface MatrixJson {
  id: string;
  number: number;
  status: 'BORRADOR' | 'EN_APROBACION' | 'APROBADA' | 'REEMPLAZADA' | 'DESCARTADA';
  version: number;
  inForce: boolean;
  createdBy: { id: string; name: string | null };
  ranges?: { rowNo: number; ceiling: number; firstPurchase: number; secondPurchase: number }[];
}

export interface MatrixListJson {
  inForce: { id: string; number: number } | null;
  items: MatrixJson[];
}

export async function matricesOf(page: Page): Promise<MatrixListJson> {
  const answer = await page.request.get('/api/v1/store-credit-matrices');
  if (!answer.ok()) throw new Error(`listing the matrices answered ${answer.status()}`);
  return (await answer.json()) as MatrixListJson;
}

export async function matrixOf(page: Page, id: string): Promise<MatrixJson> {
  const answer = await page.request.get(`/api/v1/store-credit-matrices/${id}`);
  if (!answer.ok()) throw new Error(`reading the matrix ${id} answered ${answer.status()}`);
  return (await answer.json()) as MatrixJson;
}

async function act(page: Page, version: MatrixJson, action: string, data?: unknown): Promise<MatrixJson | null> {
  const answer = await page.request.post(`/api/v1/store-credit-matrices/${version.id}/${action}`, {
    ...(data ? { data } : {}),
    headers: await headers(page, { 'If-Match': `"${version.version}"` })
  });
  if (!answer.ok()) return null;
  return (await answer.json()) as MatrixJson;
}

/**
 * Frees the company of any version in the works (BR-CLI-020: one at a time), so a spec starts from a known state and leaves it
 * behind: a version in approval is rejected by the finance manager (`store_credit_matrix.approve`), then every draft is discarded
 * by the commercial manager when it is theirs, else by the finance manager (a holder of `.approve` discards any draft, UC-CLI-032).
 * An approved version is never undone: it stays in force on the e2e stack.
 */
export async function freeMatrix(browser: Browser): Promise<void> {
  const finance = await personPage(browser, USERS.finance);
  const commercial = await personPage(browser, USERS.commercial);
  try {
    for (const item of (await matricesOf(finance)).items) {
      let current: MatrixJson | null = item;
      if (current.status === 'EN_APROBACION') current = await act(finance, current, 'reject', { reason: 'e2e: restore' });
      if (current?.status === 'BORRADOR') {
        // The version answered by the commercial manager's own discard carries the new `version`; a refusal leaves it to finance.
        const discarded = await act(commercial, current, 'discard');
        if (!discarded) await act(finance, current, 'discard');
      }
    }
  } finally {
    await finance.context().close();
    await commercial.context().close();
  }
}

/**
 * Prepares a version through the API as [page]'s user (`store_credit_matrix.prepare`) and submits it (UC-CLI-027, UC-CLI-029): the
 * draft copies the version in force, or V270's example when there is none, and keeps those ranges.
 */
export async function submitVersion(page: Page): Promise<MatrixJson> {
  const created = await page.request.post('/api/v1/store-credit-matrices', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!created.ok()) throw new Error(`creating a matrix answered ${created.status()}: ${await created.text()}`);
  const draft = (await created.json()) as MatrixJson;
  const submitted = await act(page, draft, 'submit');
  if (!submitted) throw new Error(`submitting the matrix ${draft.number} was refused`);
  return submitted;
}

/**
 * Leaves a matrix version in force (BR-CLI-020): the seeded demo has none, and without one the Souvenirs of the associate's credit
 * sale wait for it (`NO_MATRIX`, BR-SAL-047) and the month's batch would hold only the Abarrotes. When none is in force the company
 * is freed, `admin@` prepares and submits a version (V270's example ranges) and `finanzas@` approves it. An approved version is never
 * undone, so it stays in force on the e2e stack, where only the store-credit specs read it.
 */
export async function ensureMatrixInForce(browser: Browser): Promise<void> {
  const finance = await personPage(browser, USERS.finance);
  try {
    if ((await matricesOf(finance)).inForce) return;
  } finally {
    await finance.context().close();
  }
  await freeMatrix(browser);
  const admin = await personPage(browser, USERS.admin);
  const approver = await personPage(browser, USERS.finance);
  try {
    const submitted = await submitVersion(admin);
    if (!(await act(approver, submitted, 'approve'))) throw new Error(`approving the matrix ${submitted.number} was refused`);
  } finally {
    await admin.context().close();
    await approver.context().close();
  }
}
