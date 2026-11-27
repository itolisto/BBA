import { type Browser, type Page } from '@playwright/test';
import { headers, today } from './api';
import { BAC, bankAccountByName } from './bank-movements';
import { USERS, signIn } from './session';

/**
 * The bank account the reconciliation specs import statements into: the seeded "BAC Monetaria quetzales" of the first company.
 * A statement marks its account as having movements for good (BR-TRE-008), so its ledger account could never be taken by another
 * bank account again: the specs use a seeded account, which already has movements, rather than one of their own. Nothing else of
 * the specs posts to it (the deposits, payments and receipts go to "BI Monetaria principal"), and the bank movement specs void what
 * they record on it. Every spec starts and ends with no live statement on it ([resetStatements]): each statement it imports is the
 * account's first, of the current month, and is reopened, unmatched and discarded whole afterwards (UC-TRE-024, -023, -025 A1).
 */
export const RECON_BANK = BAC;

/** A statement as the specs read it (UC-TRE-019). */
export interface StatementJson {
  id: string;
  version: number;
  year: number;
  month: number;
  status: 'ABIERTO' | 'CERRADO' | 'DESCARTADO';
  closedBy: string | null;
  openingBalance: number | null;
  linesTotal: number;
  lineCount: number;
  unmatchedCount: number;
}

/** A statement line as the specs read it (UC-TRE-020). */
export interface LineJson {
  id: string;
  statementId: string;
  reference: string | null;
  amount: number;
  status: string;
  match: { id: string; statementId: string } | null;
}

/** A line to import: dated today unless said, with a reference the spec makes unique. */
export interface LineSpec {
  readonly amount: number;
  readonly reference: string;
  readonly description?: string;
  readonly date?: string;
}

/** The current month, as the statements count it (a month after it is refused, UC-TRE-009 E2). */
export const currentPeriod = (): { year: number; month: number } => ({
  year: Number(today().slice(0, 4)),
  month: Number(today().slice(5, 7))
});

/** A reference no other run used, at most 30 characters (a bank movement's limit, UC-TRE-012). */
export const lineReference = (prefix: string): string => `${prefix}${Date.now() % 10_000_000_000}`.slice(0, 30);

/** Imports [lines] typed by hand (UC-TRE-009 A1) into the current month of [RECON_BANK] as [page]'s user (`bank.reconcile`). */
export async function importLines(page: Page, lines: readonly LineSpec[], openingBalance = 0): Promise<StatementJson> {
  const bank = await bankAccountByName(page, RECON_BANK);
  const { year, month } = currentPeriod();
  const live = await liveStatements(page, bank.id);
  const answer = await page.request.post(`/api/v1/bank-accounts/${bank.id}/statements`, {
    data: {
      year,
      month,
      source: 'MANUAL',
      ...(live.length === 0 ? { openingBalance } : {}),
      lines: lines.map((line) => ({
        date: line.date ?? today(),
        amount: line.amount,
        reference: line.reference,
        description: line.description ?? `e2e ${line.reference}`
      }))
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`importing lines answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as StatementJson;
}

export async function statementOf(page: Page, id: string): Promise<StatementJson> {
  const answer = await page.request.get(`/api/v1/bank-statements/${id}`);
  if (!answer.ok()) throw new Error(`reading the statement answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as StatementJson;
}

/** The live (open or closed) statements of a bank account, the latest month first. */
export async function liveStatements(page: Page, bankAccountId: string): Promise<StatementJson[]> {
  const answer = await page.request.get(`/api/v1/bank-statements?bankAccountId=${bankAccountId}&size=200`);
  if (!answer.ok()) throw new Error(`listing statements answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { items: StatementJson[] }).items;
}

/** The lines of a statement in a state (`PENDIENTE` with the carried ones). */
export async function linesOf(page: Page, statementId: string, status: 'PENDIENTE' | 'CONCILIADA' | 'DESCARTADA'): Promise<LineJson[]> {
  const carried = status === 'PENDIENTE' ? '&carried=true' : '';
  const answer = await page.request.get(`/api/v1/bank-statements/${statementId}/lines?status=${status}${carried}&size=200`);
  if (!answer.ok()) throw new Error(`listing lines answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { items: LineJson[] }).items;
}

/** The line of a statement with [reference]. */
export async function lineByReference(page: Page, statementId: string, reference: string): Promise<LineJson> {
  const found = (await linesOf(page, statementId, 'PENDIENTE')).find((line) => line.reference === reference);
  if (!found) throw new Error(`no pending line ${reference}`);
  return found;
}

/** The unmatched book item of the statement's account whose entry is [entryNumber] (UC-TRE-021). */
export async function bookItem(
  page: Page,
  statementId: string,
  entryNumber: string
): Promise<{ entryId: string; lineNo: number; amount: number }> {
  const answer = await page.request.get(`/api/v1/bank-statements/${statementId}/book-items?size=200&q=${encodeURIComponent(entryNumber)}`);
  if (!answer.ok()) throw new Error(`listing book items answered ${answer.status()}: ${await answer.text()}`);
  const found = ((await answer.json()) as { items: { entryId: string; lineNo: number; amount: number; entryNumber: string }[] }).items.find(
    (item) => item.entryNumber === entryNumber
  );
  if (!found) throw new Error(`no book item ${entryNumber}`);
  return found;
}

/** Matches lines with book items through the API (UC-TRE-011) as [page]'s user. */
export async function match(
  page: Page,
  statementId: string,
  lineIds: string[],
  items: { entryId: string; lineNo: number }[]
): Promise<void> {
  const answer = await page.request.post(`/api/v1/bank-statements/${statementId}/matches`, {
    data: { lineIds, items: items.map((item) => ({ entryId: item.entryId, lineNo: item.lineNo })) },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`matching answered ${answer.status()}: ${await answer.text()}`);
}

/** Closes a statement through the API (UC-TRE-013) with the opening plus its lines as the bank's balance. */
export async function closeStatement(page: Page, statementId: string): Promise<StatementJson> {
  const statement = await statementOf(page, statementId);
  const answer = await page.request.post(`/api/v1/bank-statements/${statementId}/close`, {
    data: { closingBalance: (statement.openingBalance ?? 0) + statement.linesTotal },
    headers: await headers(page, { 'If-Match': `"${statement.version}"` })
  });
  if (!answer.ok()) throw new Error(`closing answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as StatementJson;
}

/** The signed-in user's id (`/me`). */
async function userId(page: Page): Promise<string> {
  return ((await (await page.request.get('/api/v1/me')).json()) as { user: { id: string } }).user.id;
}

/**
 * Leaves [RECON_BANK] with no live statement: each one, the latest month first, is reopened when closed (by the finance manager, or
 * the administrator when the finance manager closed it: never its closer, UC-TRE-024), its live matches removed (UC-TRE-023: the
 * match's version is 1) and every line discarded, which discards the statement whole (UC-TRE-025 A1). Signs in by itself, so a
 * `finally` can always call it; the voids of what a spec recorded run before it, while their matches are still there or after.
 */
export async function resetStatements(browser: Browser): Promise<void> {
  const context = await browser.newContext();
  try {
    const treasurer = await context.newPage();
    await signIn(treasurer, USERS.treasury);
    const bank = await bankAccountByName(treasurer, RECON_BANK);
    for (const found of await liveStatements(treasurer, bank.id)) {
      let statement = await statementOf(treasurer, found.id);
      if (statement.status === 'CERRADO') {
        const approverContext = await browser.newContext();
        try {
          const approver = await approverContext.newPage();
          await signIn(approver, USERS.finance);
          if (statement.closedBy === (await userId(approver))) {
            await approver.context().clearCookies();
            await signIn(approver, USERS.admin);
          }
          const reopened = await approver.request.post(`/api/v1/bank-statements/${statement.id}/reopen`, {
            data: { reason: 'e2e: restore' },
            headers: await headers(approver, { 'If-Match': `"${statement.version}"` })
          });
          if (!reopened.ok()) throw new Error(`reopening answered ${reopened.status()}: ${await reopened.text()}`);
        } finally {
          await approverContext.close();
        }
      }
      const matched = await linesOf(treasurer, statement.id, 'CONCILIADA');
      const matchIds = [...new Set(matched.filter((line) => line.match?.statementId === statement.id).map((line) => line.match!.id))];
      for (const id of matchIds) {
        const removed = await treasurer.request.delete(`/api/v1/bank-statements/${statement.id}/matches/${id}`, {
          data: { reason: 'e2e: restore' },
          headers: await headers(treasurer, { 'If-Match': '"1"' })
        });
        if (!removed.ok() && removed.status() !== 409)
          throw new Error(`removing a match answered ${removed.status()}: ${await removed.text()}`);
      }
      statement = await statementOf(treasurer, statement.id);
      const discarded = await treasurer.request.post(`/api/v1/bank-statements/${statement.id}/discard`, {
        data: { all: true, reason: 'e2e: restore' },
        headers: await headers(treasurer, { 'If-Match': `"${statement.version}"` })
      });
      if (!discarded.ok()) throw new Error(`discarding answered ${discarded.status()}: ${await discarded.text()}`);
    }
  } finally {
    await context.close();
  }
}

/** The settlements of [processorReference] still `REGISTRADA`, voided as the finance manager (UC-TRE-018), which removes their match. */
export async function voidSettlements(browser: Browser, processorReference: string): Promise<void> {
  const context = await browser.newContext();
  try {
    const finance = await context.newPage();
    await signIn(finance, USERS.finance);
    const answer = await finance.request.get('/api/v1/card-settlements?status=REGISTRADA&size=200');
    const items = ((await answer.json()) as { items: { id: string; version: number; processorReference: string }[] }).items;
    for (const item of items.filter((found) => found.processorReference === processorReference)) {
      const voided = await finance.request.post(`/api/v1/card-settlements/${item.id}/void`, {
        data: { reason: 'e2e: restore' },
        headers: await headers(finance, { 'If-Match': `"${item.version}"` })
      });
      if (!voided.ok()) throw new Error(`voiding a settlement answered ${voided.status()}: ${await voided.text()}`);
    }
  } finally {
    await context.close();
  }
}

/** Records a card settlement from a payout line through the API (UC-TRE-015) as [page]'s user. */
export async function recordSettlement(
  page: Page,
  line: LineJson,
  fields: { gross: number; fee: number; reference: string; processor?: string }
): Promise<{ id: string; version: number; entry: { number: string } }> {
  const bank = await bankAccountByName(page, RECON_BANK);
  const answer = await page.request.post('/api/v1/card-settlements', {
    data: {
      statementLineId: line.id,
      bankAccountId: bank.id,
      date: today(),
      processor: fields.processor ?? 'VisaNet',
      processorReference: fields.reference,
      gross: fields.gross,
      fee: fields.fee,
      concept: `e2e ${fields.reference}`
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`recording a settlement answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as { id: string; version: number; entry: { number: string } };
}
