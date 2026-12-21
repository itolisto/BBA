import type { Page } from '@playwright/test';
import { headers } from './api';
import type { RunJson } from './payroll';

/**
 * The operator's check of a draft run over the API (T-PRL-RUN RUN-5, UC-PRL-091, UC-PRL-092): a card for each employee of a `MES` or
 * `Q2` ordinary run, then the report. A later gate (the submission naming the report, UC-PRL-021) reuses it so a spec of the
 * submission starts from "the operator checked it" without clicking through the page.
 */

/** A report as the API answers it (UC-PRL-092): the fields the specs read. */
export interface OperatorReportJson {
  id: string;
  number: string;
  revision: number;
  stamp: string;
  current: boolean | null;
  generatedBy: { id: string; name: string | null };
  checkedBy: { id: string; name: string | null } | null;
}

/** Saves the card of [employeeId] (a labour file's id) of the draft [run] as [page]'s user; the run's version is not moved. */
export async function saveCard(page: Page, run: Pick<RunJson, 'id' | 'version'>, employeeId: string): Promise<void> {
  const answer = await page.request.post(`/api/v1/payroll/runs/${run.id}/cards/${employeeId}`, {
    headers: await headers(page, { 'If-Match': `"${run.version}"`, 'Idempotency-Key': crypto.randomUUID() }),
    data: { checked: true }
  });
  if (answer.status() !== 200 && answer.status() !== 201) throw new Error(`card answered ${answer.status()}: ${await answer.text()}`);
}

/** Generates the operator report of the draft [run] as [page]'s user (`201`, or `200` when the same report already stands). */
export async function generateReport(page: Page, run: Pick<RunJson, 'id' | 'version'>): Promise<OperatorReportJson> {
  const answer = await page.request.post(`/api/v1/payroll/runs/${run.id}/operator-reports`, {
    headers: await headers(page, { 'If-Match': `"${run.version}"`, 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 200 && answer.status() !== 201) throw new Error(`report answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as OperatorReportJson;
}

/**
 * Saves every employee's card (unless [cards] is false: an `ANTICIPO` or a `Q1` run has none) and generates the report, as [page]'s
 * user, who is the one the submission will ask to have generated it. Returns the report.
 */
export async function checkedByOperator(page: Page, run: RunJson, cards = true): Promise<OperatorReportJson> {
  if (cards) for (const employee of run.employees) await saveCard(page, run, employee.fileId);
  return generateReport(page, run);
}
