import { type Page } from '@playwright/test';
import { USERS, signIn } from './session';
import { WEB_URL } from './stack';

/** Account fields the specs read. */
export interface AccountJson {
  id: string;
  code: string;
  name: string;
  version: number;
  role: string;
  status?: string;
  budgetable: boolean;
  requireCostCenter: boolean;
  requireBusinessLine: boolean;
  requireProject: boolean;
  lineCount: number;
}

/** An account of the signed-in user's company by its code, read through the API with the page's cookies. */
export async function accountByCode(page: Page, code: string, family: string): Promise<AccountJson> {
  const account = (await accountsOf(page, family)).find((item) => item.code === code);
  if (!account) throw new Error(`account ${code} not found in ${family}`);
  return account;
}

/** The accounts of a family (the first page of 200, enough for every family of the demo chart). */
export async function accountsOf(page: Page, family: string): Promise<AccountJson[]> {
  const answer = await page.request.get(`/api/v1/accounts?family=${family}&size=200`);
  return ((await answer.json()) as { items: AccountJson[] }).items;
}

/** Puts an account's control settings back, so the seeded chart is the same for the next spec. */
export async function restoreSettings(page: Page, code: string, family: string, settings: Partial<AccountJson>): Promise<void> {
  const account = await accountByCode(page, code, family);
  const changes = Object.fromEntries(Object.entries(settings).filter(([key, value]) => account[key as keyof AccountJson] !== value));
  if (Object.keys(changes).length === 0) return;
  const xsrf = (await page.context().cookies()).find((cookie) => cookie.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.request.patch(`/api/v1/accounts/${account.id}`, {
    data: changes,
    headers: { 'If-Match': `"${account.version}"`, 'X-XSRF-TOKEN': xsrf, Origin: WEB_URL }
  });
  if (!answer.ok()) throw new Error(`restoring ${code} answered ${answer.status()}`);
}

export const ORIGINAL = { budgetable: false, requireCostCenter: false, requireBusinessLine: false, requireProject: false };

/** One accounting period as the specs read it. */
export interface PeriodJson {
  id: string;
  year: number;
  month: number;
  status: 'FUTURE' | 'OPEN' | 'CLOSED';
  entryCount: number;
  version: number;
  /** A reopening waiting for another person's decision (UC-PER-004, slice 13a). */
  pendingReopen: { id: string; reason: string; requestedBy: string; version: number } | null;
  reopenUntil: string | null;
}

/** The headers of a write from the app: the XSRF token of the context's cookie and the app's Origin. */
export const headers = async (page: Page, extra: Record<string, string> = {}): Promise<Record<string, string>> => ({
  'X-XSRF-TOKEN': (await page.context().cookies()).find((cookie) => cookie.name === 'XSRF-TOKEN')?.value ?? '',
  Origin: WEB_URL,
  ...extra
});

/** The periods of a year through the API (empty when the year is not opened). */
export async function periodsOf(page: Page, year: number): Promise<PeriodJson[]> {
  const answer = await page.request.get(`/api/v1/periods?year=${year}`);
  return ((await answer.json()) as { items: PeriodJson[] }).items;
}

/**
 * Puts a month in the wanted state through the API, so a spec starts from a known state and leaves the seeded one behind. Entries and
 * opened years cannot be deleted, so specs find what they made by a unique concept and use months nobody else posts into.
 *
 * Since slice 13a a close passes the month's checks (UC-PER-006: the month must hold no pending sale, cash close or session, no
 * bank account without its closed reconciliation, no waiting supplier invoice, no balance difference), and a reopening is a request
 * the page's user sends (`period.reopen`) and another person approves: the finance manager (`FIN_GER`), signed in in a context of
 * its own (UC-PER-004, UC-PER-005). A request already pending is approved as it is.
 */
export async function setPeriod(page: Page, year: number, month: number, status: 'OPEN' | 'CLOSED'): Promise<void> {
  const period = (await periodsOf(page, year)).find((item) => item.month === month);
  if (!period) throw new Error(`period ${year}-${month} does not exist`);
  if (period.status === status) return;
  if (status === 'CLOSED') {
    const answer = await page.request.post(`/api/v1/periods/${period.id}/close`, {
      headers: await headers(page, { 'If-Match': `"${period.version}"` })
    });
    if (!answer.ok()) throw new Error(`closing ${year}-${month} answered ${answer.status()}: ${await answer.text()}`);
    return;
  }
  const pending = period.pendingReopen ?? (await requestReopen(page, period, 'e2e: restore'));
  await decideReopen(page, pending, 'approve');
}

/**
 * The past year the close and reopen specs use (since slice 13a): no document is dated in it, so no close check counts anything
 * there (UC-PER-006; the balance check is the company's, and a fresh stack has none). Today's months would hold the close as soon as
 * an earlier spec posts a bank movement, leaves a session open or waits an invoice today.
 */
export const CLOSE_YEAR = 2002;

/** Opens [year] through the API (UC-PER-002) when it is not opened yet; an opened year stays opened for good. */
export async function ensureYear(page: Page, year: number): Promise<void> {
  if ((await periodsOf(page, year)).length > 0) return;
  const answer = await page.request.post('/api/v1/fiscal-years', {
    data: { year },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok() && answer.status() !== 409) throw new Error(`opening ${year} answered ${answer.status()}: ${await answer.text()}`);
}

/** UC-PER-004: the page's user asks to reopen [period]; answers the pending request. */
export async function requestReopen(page: Page, period: PeriodJson, reason: string): Promise<{ id: string; version: number }> {
  const answer = await page.request.post(`/api/v1/periods/${period.id}/reopen-requests`, {
    data: { reason },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`requesting ${period.year}-${period.month} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as { id: string; version: number };
}

/**
 * UC-PER-005 or UC-PER-009 by another person: the finance manager, in a browser context of its own so the page's session is left
 * alone. A rejection gives a fixed reason.
 */
export async function decideReopen(page: Page, request: { id: string; version: number }, decision: 'approve' | 'reject'): Promise<void> {
  const browser = page.context().browser();
  if (!browser) throw new Error('no browser to sign the approver in');
  const context = await browser.newContext({ baseURL: WEB_URL, locale: 'es-GT' });
  try {
    const other = await context.newPage();
    await signIn(other, USERS.finance);
    const answer = await other.request.post(`/api/v1/period-reopen-requests/${request.id}/${decision}`, {
      ...(decision === 'reject' ? { data: { reason: 'e2e: restore' } } : {}),
      headers: await headers(other, { 'If-Match': `"${request.version}"` })
    });
    if (!answer.ok()) throw new Error(`${decision} of ${request.id} answered ${answer.status()}: ${await answer.text()}`);
  } finally {
    await context.close();
  }
}

/** A journal entry as the specs read it. */
export interface EntryJson {
  id: string;
  number: string;
  version: number;
  status: 'POSTED' | 'VOIDED';
  reversedBy: string | null;
}

/** Today's date in Guatemala, as the API and the screens count it. */
export const today = (): string =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Guatemala', year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date());

/**
 * Posts a balanced two-line entry of 125.00 through the API and returns it. Entries cannot be deleted, so a spec marks its own with a unique
 * concept and looks for that, never for a number or a count.
 */
export async function postEntry(page: Page, concept: string, date = today(), reference: string | null = null): Promise<EntryJson> {
  const cash = await accountByCode(page, '111010101', 'ASSET');
  const suppliers = await accountByCode(page, '211010101', 'LIABILITY');
  const answer = await page.request.post('/api/v1/journal-entries', {
    data: {
      date,
      concept,
      reference,
      // Slice 12e (BR-COA-008, BR-JRN-017): the seeds flag 211010101 SUPPLIER, so the entry names the seeded active supplier.
      partner: { kind: 'SUPPLIER', id: await seededSupplierId(page) },
      lines: [
        { accountId: suppliers.id, description: null, debit: 12500, credit: 0 },
        { accountId: cash.id, description: null, debit: 0, credit: 12500 }
      ]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`posting an entry answered ${answer.status()}`);
  return (await answer.json()) as EntryJson;
}

/** The seeded active supplier a manual entry on the payables account names (`db/seeds/080_demo_suppliers.sql`). */
export const ENTRY_SUPPLIER = 'Distribuidora La Económica, S.A.';

/** The id of [ENTRY_SUPPLIER], through UC-SUP-001 with the page's cookies (`supplier.read`). */
export async function seededSupplierId(page: Page): Promise<string> {
  const answer = await page.request.get('/api/v1/suppliers?status=ACTIVO&size=200');
  const items = ((await answer.json()) as { items: { id: string; legalName: string }[] }).items;
  const found = items.find((item) => item.legalName === ENTRY_SUPPLIER);
  if (!found) throw new Error(`supplier ${ENTRY_SUPPLIER} not found`);
  return found.id;
}

/** Voids an entry through the API; the reversal is found from `reversedBy` of the answer. */
export async function voidEntry(page: Page, entry: EntryJson, reason = 'e2e'): Promise<EntryJson> {
  const answer = await page.request.post(`/api/v1/journal-entries/${entry.id}/void`, {
    data: { reason },
    headers: await headers(page, { 'If-Match': `"${entry.version}"` })
  });
  if (!answer.ok()) throw new Error(`voiding ${entry.number} answered ${answer.status()}`);
  return (await answer.json()) as EntryJson;
}
