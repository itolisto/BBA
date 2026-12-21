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

/** The body of the submission that names the operator's check (UC-PRL-021 E15..E17). */
export type OperatorBody = { operatorReportId: string; checked: true };

interface RunForCheck {
  kind: string;
  periodKind: string;
  version: number;
  employees: { fileId: string; card?: { current?: boolean | null } | null }[];
}

/**
 * The operator's check of the draft run [runId] as [page]'s user, who must be the one that submits it: every card of an ordinary
 * run of a `Q2` or `MES` period saved (only the missing and the stale ones), then the report generated (the next revision when the
 * figures moved or the last one was checked at an earlier submission). Returns the submission's body, or null for a kind that has
 * no report (`COMPLEMENTARIA`, `AGUINALDO`, `BONO14`). An advance has no cards; a `Q1` ordinary run needs the report only.
 */
export async function operatorBody(page: Page, runId: string): Promise<OperatorBody | null> {
  const read = await page.request.get(`/api/v1/payroll/runs/${runId}`);
  if (read.status() !== 200) throw new Error(`run answered ${read.status()}: ${await read.text()}`);
  const run = (await read.json()) as RunForCheck;
  if (run.kind !== 'ORDINARIA' && run.kind !== 'ANTICIPO') return null;
  if (run.kind === 'ORDINARIA' && run.periodKind !== 'Q1') {
    for (const employee of run.employees.filter((item) => !item.card || item.card.current === false)) {
      await saveCard(page, { id: runId, version: run.version }, employee.fileId);
    }
  }
  const report = await generateReport(page, { id: runId, version: run.version });
  return { operatorReportId: report.id, checked: true };
}

/** Saves the cards and generates the report of the draft run [runId] as [page]'s user (see [operatorBody]); returns the report's id. */
export async function checkedByOperator(page: Page, runId: string): Promise<string | null> {
  return (await operatorBody(page, runId))?.operatorReportId ?? null;
}

/**
 * Before the click on "Enviar" of the draft run [page] shows: the operator's check over the API (see [operatorBody]), the page read
 * again, and "He revisado el reporte del operador" ticked. A kind with no report has no box and is left as it is.
 */
export async function checkOnScreen(page: Page): Promise<void> {
  const runId = new URL(page.url()).pathname.split('/').pop()!;
  if (!(await operatorBody(page, runId))) return;
  await page.reload();
  await page.getByTestId('operator-checked').getByRole('checkbox').check();
}
