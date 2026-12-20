import { type Locator, type Page, expect } from '@playwright/test';
import { headers } from './api';
import { choose } from './inventory';
import { freshCui } from './payroll';
import { pick } from './purchase-orders';

/** A personnel movement as the list answers it (UC-PRL-106): the fields the specs read. */
export interface MovementJson {
  id: string;
  number: string;
  kind: 'ALTA' | 'BAJA' | 'SUSPENSION';
  status: 'BORRADOR' | 'REGISTRADA' | 'AUTORIZADA' | 'RETIRADA' | 'DESCARTADA';
  periodId: string | null;
  employeeId: string | null;
  employeeCode: string | null;
  revision: number;
  version: number;
}

/** The movements [page]'s user reads, filtered by [query] (UC-PRL-106). */
export async function movementsOf(page: Page, query: Record<string, string>): Promise<MovementJson[]> {
  const answer = await page.request.get(`/api/v1/payroll/movements?${new URLSearchParams({ size: '100', ...query }).toString()}`);
  if (answer.status() !== 200) throw new Error(`movements answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { items: MovementJson[] }).items;
}

/** A movement as [page]'s user reads it (UC-PRL-107). */
export async function movementOf(page: Page, id: string): Promise<MovementJson> {
  return (await (await page.request.get(`/api/v1/payroll/movements/${id}`)).json()) as MovementJson;
}

/** Records a Baja over the API as [page]'s user (UC-PRL-101); [fileId] is the labour file's id. */
export async function recordBaja(page: Page, fileId: string, terminationDate: string, reference = 'Carta e2e'): Promise<MovementJson> {
  const answer = await page.request.post('/api/v1/payroll/movements/terminations', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { employeeId: fileId, terminationDate, reference, draft: false }
  });
  if (answer.status() !== 201) throw new Error(`baja answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as MovementJson;
}

/**
 * Puts the movements a spec left back: every registered movement of [periodIds] is withdrawn and every draft discarded, by their
 * recorder [hr] (UC-PRL-105). An authorised one stays (it is part of the run's history).
 */
export async function settleMovements(hr: Page, periodIds: string[]): Promise<void> {
  const open = [
    ...(await movementsOf(hr, { status: 'BORRADOR' })),
    ...(await Promise.all(periodIds.map((periodId) => movementsOf(hr, { status: 'REGISTRADA', periodId })))).flat()
  ];
  for (const movement of open) {
    await hr.request.post(`/api/v1/payroll/movements/${movement.id}/withdraw`, {
      headers: await headers(hr, { 'If-Match': `"${movement.version}"` }),
      data: movement.status === 'BORRADOR' ? {} : { reason: 'Prueba e2e' }
    });
  }
}

/** What a hire needs on screen (UC-PRL-100); the names are synthetic and the CUI is a fresh one. */
export interface HireOnScreen {
  /** `DD/MM/YYYY`, inside the fortnight the page shows. */
  hireDate: string;
  surnames: string;
  /** `Quincenal` or `Mensual`: the fixed-salary frequencies the dialog offers. */
  frequency?: string;
  /** A transfer fills the bank group; a cheque (the default here) leaves it out. */
  transfer?: boolean;
  givenNames?: string;
  position?: string;
}

/** A form control's input, by the test id its host carries. */
export const inputOf = (dialog: Locator, testId: string): Locator =>
  // A date field holds a second, visually hidden input for its calendar: the typed one is the first.
  dialog.getByTestId(testId).locator('input:not(.sr-only)').first();

/**
 * Fills the Alta's four groups (UC-PRL-100, BR-PRL-072) in the open dialog: the person, the contract, the organisation, the pay and
 * the payment. The employer's IGSS number is written only while the company's settings hold none (a synthetic one).
 */
export async function fillHire(page: Page, dialog: Locator, hire: HireOnScreen): Promise<void> {
  await inputOf(dialog, 'hire-given').fill(hire.givenNames ?? 'Empleado');
  await inputOf(dialog, 'hire-surnames').fill(hire.surnames);
  await inputOf(dialog, 'hire-cui').fill(freshCui());
  await inputOf(dialog, 'hire-position').fill(hire.position ?? 'Auxiliar e2e');
  await inputOf(dialog, 'hire-date').fill(hire.hireDate);
  await choose(page, dialog.getByTestId('hire-scheme'), 'Salario fijo');
  await choose(page, dialog.getByTestId('hire-frequency'), hire.frequency ?? 'Quincenal');
  await pick(page, dialog, 'Sucursal', '0101');
  await pick(page, dialog, 'Línea de negocio', 'Corporativo');
  await pick(page, dialog, 'Centro de costo', 'Administración');
  await inputOf(dialog, 'hire-salary').fill('4500.00');
  if (hire.transfer) {
    await inputOf(dialog, 'hire-bank-name').fill('Banco e2e');
    await inputOf(dialog, 'hire-account').fill('1234567890');
  } else {
    await choose(page, dialog.getByTestId('hire-payment-method'), 'Cheque');
  }
  // The settings answer a moment after the dialog opens: the number is either asked for or shown.
  const asked = dialog.getByTestId('hire-employer');
  await expect(asked.or(dialog.getByTestId('hire-employer-known'))).toBeVisible();
  if (await asked.count()) await inputOf(dialog, 'hire-employer').fill('9000001');
}

/** A registered Alta recorded on screen: the movement, its file and the partner behind it. */
export interface RegisteredHire {
  movement: MovementJson;
  fileId: string;
  employeeId: string;
  /** The row of the movement on "Altas". */
  row: Locator;
}

/**
 * "Registrar alta" on "Altas" of the fortnight [periodId]: the whole form, "Registrar alta", and the row it leaves. The file the
 * movement opened is read back over the API so a spec can put it away.
 */
export async function recordHireOnScreen(page: Page, periodId: string, hire: HireOnScreen): Promise<RegisteredHire> {
  await page.goto(`/nomina/personal/altas?periodo=${periodId}`);
  await page.getByTestId('record-movement').click();
  const dialog = page.getByRole('dialog');
  await fillHire(page, dialog, hire);
  await dialog.getByTestId('save-hire').click();
  await expect(dialog).toHaveCount(0);
  const row = page.getByTestId('movement-row').filter({ hasText: hire.surnames });
  await expect(row).toHaveAttribute('data-status', 'REGISTRADA');
  const code = (await row.getAttribute('data-code'))!;
  const movement = (await movementsOf(page, { kind: 'ALTA', periodId })).find((item) => item.employeeCode === code);
  if (!movement?.employeeId) throw new Error(`the Alta of ${code} is not in the list`);
  const file = (await (await page.request.get(`/api/v1/payroll/employees/${movement.employeeId}`)).json()) as { employee: { id: string } };
  return { movement, fileId: movement.employeeId, employeeId: file.employee.id, row };
}
