import type { Page } from '@playwright/test';
import { headers } from './api';
import type { PersonnelControlJson } from './payroll';

/** The kinds of personnel movement a control answers for, in the order the API lists them (UC-PRL-109). */
export type ControlKindJson = 'ALTA' | 'BAJA' | 'SUSPENSION';

/** A fortnight's control as [page]'s user reads it (UC-PRL-109); the fields the control specs assert on, over the helper's. */
export type ControlJson = PersonnelControlJson & {
  confirmation: { current: boolean; confirmedBy: string } | null;
  declarations: (PersonnelControlJson['declarations'][number] & { declaredBy: string | null })[];
};

const base = (periodId: string): string => `/api/v1/payroll/periods/${periodId}/personnel-control`;

/** The page of "Control de personal" for a fortnight and a pay frequency (`?periodo=&frecuencia=`). */
export const controlPath = (periodId: string, frequency: string): string =>
  `/nomina/personal/control?periodo=${periodId}&frecuencia=${frequency}`;

/** The control of [periodId] and [frequency] over the API, as [page]'s user (`payroll.read`). */
export async function controlOf(page: Page, periodId: string, frequency: string): Promise<ControlJson> {
  const answer = await page.request.get(`${base(periodId)}?frequency=${frequency}`);
  if (answer.status() !== 200) throw new Error(`control answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as ControlJson;
}

/**
 * Declares [answer] for [kind] over the API as [hr]'s user (`payroll.employee`, UC-PRL-110), on the fingerprint just read. The
 * declarations stay (the table is append-only): a spec uses a month no other spec opens.
 */
export async function declareOverApi(
  hr: Page,
  periodId: string,
  frequency: string,
  kind: ControlKindJson,
  answer: boolean
): Promise<ControlJson> {
  const seen = (await controlOf(hr, periodId, frequency)).declarations.find((item) => item.kind === kind)?.seen;
  const done = await hr.request.put(`${base(periodId)}/declarations/${kind}`, {
    headers: await headers(hr),
    data: { frequency, answer, seen }
  });
  if (done.status() !== 200) throw new Error(`declaration answered ${done.status()}: ${await done.text()}`);
  return (await done.json()) as ControlJson;
}

/** Saves a Baja draft of the labour file [fileId] over the API as [hr]'s user (UC-PRL-101): it stops a "No" and the confirmation. */
export async function recordBajaDraft(hr: Page, fileId: string): Promise<void> {
  const answer = await hr.request.post('/api/v1/payroll/movements/terminations', {
    headers: await headers(hr, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { employeeId: fileId, draft: true }
  });
  if (answer.status() !== 201) throw new Error(`baja draft answered ${answer.status()}: ${await answer.text()}`);
}
