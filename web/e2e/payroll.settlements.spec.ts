import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { choose } from './support/inventory';
import { openMenuEntry } from './support/menu';
import { createEmployee, freshEmployeeCode, openFile, retire } from './support/payroll';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// V338 HR-5 (BR-PRL-082): "Liquidaciones y finiquitos". Each spec registers its own employee and file (hired 2026-06-01) and retires
// them in `finally` (BR-PRL-019, BR-PRL-020). A draft cannot be deleted: it stays with its retired file, and is the only thing a spec
// leaves behind (the list of drafts asserts no count). No spec pays a benefit application: the severance already paid is typed as "paid
// outside the system", which nets the same way (BR-PRL-082) and posts nothing.

/** A draft that computes for a file hired on 2026-06-01: last day 2026-12-15, so the aguinaldo cycle has 15 of 365 days and Bono 14 168. */
const BODY = {
  lastDay: '2026-12-15',
  cause: 'RENUNCIA',
  severanceDecision: 'NO',
  basis: 'Expediente e2e, criterio revisado',
  aguinaldoBase: 1_200_000,
  aguinaldoPaid: 0,
  bono14Base: 1_200_000,
  bono14Paid: 0,
  vacationCarryDays: 0,
  vacationAnnualDays: 15_000,
  vacationUsedDays: 0,
  vacationBase: 360_000,
  severanceBase: 300_000,
  averageMonths: 6,
  aguinaldoInAverage: 150_000,
  bono14InAverage: 150_000,
  severancePaidOutside: 0
};

interface DraftJson {
  version: number;
  computation: {
    total: number;
    subtotal: boolean;
    needsReview: boolean;
    lines: { concept: string; earned: number; paid: number; pending: number }[];
  };
}

/** Cents as the screen writes them: grouped thousands and two decimals, no currency sign (`formatMoney`). */
const money = (cents: number): string =>
  `${cents < 0 ? '-' : ''}${(Math.abs(cents) / 100).toLocaleString('es-GT', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

/** Saves the draft through the API as [page]'s user (UC-PRL-036): no `If-Match` for the first save, the draft's version after. */
async function putDraft(page: Page, fileId: string, body: object, version?: number): Promise<DraftJson> {
  const answer = await page.request.put(`/api/v1/payroll/employees/${fileId}/settlement-draft`, {
    headers: await headers(page, version ? { 'If-Match': `"${version}"` } : {}),
    data: body
  });
  if (answer.status() !== 200) throw new Error(`settlement draft answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as DraftJson;
}

/** Types the figures of [BODY] into the form, as a person types them (quetzales and days). */
async function fillForm(page: Page, decision: string): Promise<void> {
  await page.getByLabel('Último día de trabajo').fill('15/12/2026');
  await choose(page, page.getByTestId('settlement-cause'), 'Renuncia');
  await choose(page, page.getByTestId('settlement-decision'), decision);
  await page.getByLabel('Referencia del expediente y criterio sobre indemnización').fill('Expediente e2e, criterio revisado');
  const typed: Record<string, string> = {
    aguinaldoBase: '12000.00',
    aguinaldoPaid: '0',
    bono14Base: '12000.00',
    bono14Paid: '0',
    vacationBase: '3600.00',
    severanceBase: '3000.00',
    aguinaldoInAverage: '1500.00',
    bono14InAverage: '1500.00',
    severancePaidOutside: '0'
  };
  for (const [field, text] of Object.entries(typed)) await page.getByTestId(`settlement-${field}`).getByRole('textbox').fill(text);
  await page.getByTestId('settlement-vacationCarryDays').getByRole('textbox').fill('0');
  await page.getByTestId('settlement-vacationUsedDays').getByRole('textbox').fill('0');
}

test.describe('UC-PRL-036..038 Liquidaciones y finiquitos', () => {
  test('TC-PRL-036-14 TC-PRL-037-05 TC-PRL-038-02 Pick an employee, save the draft, read the computed table, replace it and find it in the list', async ({
    page
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const code = freshEmployeeCode();
      const file = await openFile(page, employeeId, code);
      fileId = file.id;

      // The menu entry opens the screen (V338 "Liquidaciones y finiquitos"); a file with no draft shows the empty form.
      await openMenuEntry(page, 'payroll-settlements');
      await expect(page).toHaveURL(/\/nomina\/liquidaciones/);
      await expect(page.getByTestId('settlement-idle')).toBeVisible();
      const picker = page.getByTestId('settlement-employee').getByRole('combobox');
      await picker.fill(code);
      await page.getByRole('option').filter({ hasText: code }).click();
      await expect(page).toHaveURL(new RegExp(`empleado=${file.id}`));
      await expect(page.getByTestId('settlement-none')).toBeVisible();
      await expect(page.getByTestId('settlement-paper')).toHaveCount(0);
      // V338's defaults: 15 working days a year and a six-month average.
      await expect(page.getByTestId('settlement-vacationAnnualDays').getByRole('textbox')).toHaveValue('15');

      // A form with missing figures is not sent.
      await page.getByTestId('save-settlement').click();
      await expect(page.getByTestId('settlement-form')).toContainText('Este campo es obligatorio');
      await expect(page.getByTestId('settlement-paper')).toHaveCount(0);

      // Saved: the computed table has the four concepts and the total is the sum of what is pending (the aguinaldo of 15 of 365 days).
      await fillForm(page, 'Sin indemnización, con fundamento');
      await page.getByTestId('save-settlement').click();
      const paper = page.getByTestId('settlement-paper');
      await expect(paper).toBeVisible();
      await expect(paper.getByTestId('paper-title')).toHaveText('Proyecto de finiquito');
      await expect(paper.getByTestId('paper-line')).toHaveCount(4);
      await expect(paper.locator('[data-concept="AGUINALDO"] [data-testid="line-earned"]')).toHaveText(money(49_315));
      await expect(paper.locator('[data-concept="BONO14"] [data-testid="line-earned"]')).toHaveText(money(552_329));
      await expect(paper.getByTestId('paper-total-label')).toContainText('Total bruto de prestaciones pendientes');
      const first = await (await page.request.get(`/api/v1/payroll/employees/${file.id}/settlement-draft`)).json();
      expect(first.version).toBe(1);
      await expect(paper.getByTestId('paper-total')).toHaveText(money(first.computation.total));
      expect(first.vacationAnnualDays).toBe(15_000);
      expect(first.aguinaldoBase).toBe(1_200_000);

      // The list of drafts has it, and it opens the file from there.
      const row = page.locator(`[data-testid="draft-row"][data-code="${code}"]`);
      await expect(row).toBeVisible();
      await expect(row.getByTestId('draft-total')).toContainText(money(first.computation.total));

      // A second save replaces the draft (its version in `If-Match`): a larger aguinaldo base earns more.
      await page.getByTestId('settlement-aguinaldoBase').getByRole('textbox').fill('24000.00');
      await page.getByTestId('save-settlement').click();
      await expect(paper.locator('[data-concept="AGUINALDO"] [data-testid="line-earned"]')).toHaveText(money(98_630));
      const second = (await (await page.request.get(`/api/v1/payroll/employees/${file.id}/settlement-draft`)).json()) as DraftJson;
      expect(second.version).toBe(2);

      // Reopened from the list, the saved figures are in the form.
      await page.goto('/nomina/liquidaciones');
      await expect(page.getByTestId('settlement-idle')).toBeVisible();
      await page.locator(`[data-testid="draft-row"][data-code="${code}"] [data-testid="draft-link"]`).click();
      await expect(page.getByTestId('settlement-aguinaldoBase').getByRole('textbox')).toHaveValue('24,000.00');
      await expect(page.getByTestId('settlement-paper')).toBeVisible();
    } finally {
      await retire(page.context().browser()!, page, fileId, employeeId);
    }
  });

  test('TC-PRL-036-15 The severance paid is shown and netted: a negative net is flagged, a pending decision is a subtotal', async ({
    page
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      const paper = page.getByTestId('settlement-paper');

      // `NO` with Q 500.00 already paid outside the system: nothing is owed, so the severance is Q -500.00 and flagged.
      const flagged = await putDraft(page, file.id, { ...BODY, severancePaidOutside: 50_000 });
      expect(flagged.computation.needsReview).toBe(true);
      await page.goto(`/nomina/liquidaciones?empleado=${file.id}`);
      const severance = paper.locator('[data-concept="INDEMNIZACION"]');
      await expect(severance.getByTestId('line-paid')).toHaveText(money(50_000));
      await expect(severance.getByTestId('line-pending')).toHaveText(money(-50_000));
      await expect(paper.getByTestId('paper-review')).toContainText('supera la que corresponde');
      await expect(paper.getByTestId('paper-severance-paid')).toContainText(money(50_000));
      await expect(paper.getByTestId('paper-total')).toHaveText(money(flagged.computation.total));
      await expect(page.locator(`[data-testid="draft-row"]`).first().getByTestId('draft-total')).toContainText('Revisar');

      // `PENDIENTE`: nothing is netted, the paid still shows and the total is a subtotal.
      const pending = await putDraft(
        page,
        file.id,
        { ...BODY, severanceDecision: 'PENDIENTE', severancePaidOutside: 50_000 },
        flagged.version
      );
      expect(pending.computation.subtotal).toBe(true);
      await page.reload();
      await expect(paper.getByTestId('paper-total-label')).toContainText('Subtotal con indemnización pendiente de determinación');
      await expect(paper.getByTestId('paper-review')).toHaveCount(0);
      await expect(severance.getByTestId('line-pending')).toHaveText(money(0));
      await expect(severance.getByTestId('line-paid')).toHaveText(money(50_000));

      // `SI`: the severance is earned on the monthly base, less what was paid.
      const yes = await putDraft(page, file.id, { ...BODY, severanceDecision: 'SI', severancePaidOutside: 10_000 }, pending.version);
      await page.reload();
      const line = yes.computation.lines.find((item) => item.concept === 'INDEMNIZACION')!;
      expect(line.pending).toBe(line.earned - line.paid);
      await expect(severance.getByTestId('line-earned')).toHaveText(money(line.earned));
      await expect(severance.getByTestId('line-pending')).toHaveText(money(line.pending));
      await expect(severance.getByTestId('line-detail')).toContainText('Base mensual');
      await expect(paper.getByTestId('paper-total-label')).toContainText('Total bruto de prestaciones pendientes');
    } finally {
      await retire(page.context().browser()!, page, fileId, employeeId);
    }
  });

  test('TC-PRL-036-16 A refusal of the figures is shown in the form and nothing is saved', async ({ page }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      await page.goto(`/nomina/liquidaciones?empleado=${file.id}`);
      await fillForm(page, 'Sin indemnización, con fundamento');
      // More aguinaldo paid than the cycle earned (Q 493.15): the API refuses it with its reason (BR-PRL-082).
      await page.getByTestId('settlement-aguinaldoPaid').getByRole('textbox').fill('500.00');
      await page.getByTestId('save-settlement').click();
      await expect(page.getByTestId('settlement-error')).toContainText('Lo pagado de Aguinaldo supera lo devengado');
      await expect(page.getByTestId('settlement-paper')).toHaveCount(0);
      expect((await page.request.get(`/api/v1/payroll/employees/${file.id}/settlement-draft`)).status()).toBe(404);
      // Days with four decimals are not an amount of days: the field says so and nothing is sent.
      await page.getByTestId('settlement-aguinaldoPaid').getByRole('textbox').fill('0');
      await page.getByTestId('settlement-vacationUsedDays').getByRole('textbox').fill('1.2345');
      await page.getByTestId('save-settlement').click();
      await expect(page.getByTestId('settlement-vacationUsedDays')).toContainText('hasta tres decimales');
    } finally {
      await retire(page.context().browser()!, page, fileId, employeeId);
    }
  });

  test('TC-PRL-036-17 A save over a draft someone else replaced is refused: the typed figures stay and the draft in force can be loaded', async ({
    page
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      const saved = await putDraft(page, file.id, BODY);
      await page.goto(`/nomina/liquidaciones?empleado=${file.id}`);
      await expect(page.getByTestId('settlement-paper')).toBeVisible();

      // Another person replaces the draft (the API, as the owner of the version) while this form stays open on version 1.
      await putDraft(page, file.id, { ...BODY, aguinaldoBase: 2_400_000 }, saved.version);
      await page.getByTestId('settlement-bono14Base').getByRole('textbox').fill('6000.00');
      await page.getByTestId('save-settlement').click();
      await expect(page.getByTestId('settlement-conflict')).toBeVisible();
      await expect(page.getByTestId('settlement-bono14Base').getByRole('textbox')).toHaveValue('6,000.00');
      expect(((await (await page.request.get(`/api/v1/payroll/employees/${file.id}/settlement-draft`)).json()) as DraftJson).version).toBe(
        2
      );

      // "Cargar el proyecto vigente" shows the other person's figures; saving then goes through at version 3.
      await page.getByTestId('settlement-reload').click();
      await expect(page.getByTestId('settlement-conflict')).toHaveCount(0);
      await expect(page.getByTestId('settlement-aguinaldoBase').getByRole('textbox')).toHaveValue('24,000.00');
      await expect(page.getByTestId('settlement-bono14Base').getByRole('textbox')).toHaveValue('12,000.00');
      await page.getByTestId('save-settlement').click();
      await expect
        .poll(
          async () =>
            ((await (await page.request.get(`/api/v1/payroll/employees/${file.id}/settlement-draft`)).json()) as DraftJson).version
        )
        .toBe(3);
    } finally {
      await retire(page.context().browser()!, page, fileId, employeeId);
    }
  });

  test('TC-PRL-036-18 TC-PRL-037-04 A reader sees the draft without a save, and prints the paper only', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const reader = await personPage(browser, USERS.auditor);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      await putDraft(page, file.id, { ...BODY, severanceDecision: 'PENDIENTE' });

      // `payroll.read` without `payroll.employee`: the figures and the paper are there, the save is not (the server refuses it anyway).
      await reader.addInitScript(() => {
        // Stands in for the browser's print dialog, so the spec counts the prints and then looks at the sheet (as the journal's).
        const paper = window as unknown as { __prints: number };
        paper.__prints = 0;
        window.print = () => {
          paper.__prints++;
        };
      });
      await reader.goto(`/nomina/liquidaciones?empleado=${file.id}`);
      await expect(reader.getByTestId('settlement-paper')).toBeVisible();
      await expect(reader.getByTestId('settlement-readonly')).toBeVisible();
      await expect(reader.getByTestId('save-settlement')).toHaveCount(0);
      await expect(reader.getByTestId('settlement-aguinaldoBase').getByRole('textbox')).toBeDisabled();
      const refused = await reader.request.put(`/api/v1/payroll/employees/${file.id}/settlement-draft`, {
        headers: await headers(reader),
        data: BODY
      });
      expect(refused.status()).toBe(403);

      // "Imprimir proyecto de finiquito" asks the browser to print; on paper only the finiquito is left, with its signature lines.
      await reader.getByTestId('print-settlement').click();
      await expect.poll(() => reader.evaluate(() => (window as unknown as { __prints: number }).__prints)).toBe(1);
      await reader.emulateMedia({ media: 'print' });
      const sheet = reader.getByTestId('settlement-paper');
      await expect(sheet.getByTestId('print-head')).toBeVisible();
      await expect(sheet.getByTestId('paper-title')).toHaveText('Proyecto de finiquito');
      await expect(sheet.getByTestId('paper-draft')).toContainText('no registra partidas contables ni paga nada');
      await expect(sheet.getByTestId('paper-employee')).toBeVisible();
      await expect(sheet.getByTestId('paper-table')).toBeVisible();
      await expect(sheet.getByTestId('paper-total-label')).toContainText('Subtotal con indemnización pendiente');
      await expect(sheet.getByTestId('paper-sign')).toContainText('Firma o huella del trabajador');
      await expect(sheet.getByTestId('paper-sign')).toContainText('Firma del representante patronal');
      await expect(reader.getByTestId('settlement-form')).toBeHidden();
      await expect(reader.getByTestId('settlement-drafts')).toBeHidden();
      await expect(reader.getByTestId('print-settlement')).toBeHidden();
      await reader.emulateMedia({ media: 'screen' });
      await expect(sheet.getByTestId('paper-sign')).toBeHidden();
      await expect(reader.getByTestId('settlement-form')).toBeVisible();
    } finally {
      await reader.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });
});
