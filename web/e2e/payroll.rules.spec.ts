import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// "Reglas Guatemala" reads the legal parameters every company shares (V20261211170000, each row "Pendiente de revisión" until a
// reviewer signs it) and the company's own payroll policy. The policy spec puts the defaults back in `finally`.

const DEFAULTS = { hourDivisor: 240, defaultFrequency: 'QUINCENAL' };

interface SettingsJson {
  version: number;
  hourDivisor: number;
  defaultFrequency: string;
  employerIgssNumber?: string | null;
}

async function readSettings(page: Page): Promise<SettingsJson> {
  return (await (await page.request.get('/api/v1/payroll/settings')).json()) as SettingsJson;
}

/** A save through the API: another person's, while a dialog is open. A held employer number is sent back as it is (BR-PRL-072). */
async function saveSettings(page: Page, change: Partial<SettingsJson>): Promise<void> {
  const current = await readSettings(page);
  const answer = await page.request.put('/api/v1/payroll/settings', {
    headers: await headers(page, { 'If-Match': `"${current.version}"` }),
    data: {
      hourDivisor: current.hourDivisor,
      defaultFrequency: current.defaultFrequency,
      employerIgssNumber: current.employerIgssNumber ?? null,
      ...change
    }
  });
  expect(answer.status()).toBe(200);
}

test.describe('UC-PRL-001, UC-PRL-002, UC-PRL-041 Reglas Guatemala', () => {
  test('TC-PRL-002-04 The legal parameters on screen', async ({ page }) => {
    await signIn(page, USERS.hr);
    await openMenuEntry(page, 'legal-rules');
    await expect(page.getByRole('heading', { name: 'Parámetros de nómina', level: 1 })).toBeVisible();
    await page.getByLabel('Vigentes al').fill('30/11/2026');
    const table = page.getByTestId('legal-parameters');
    const igss = table.locator('tr[data-key="IGSS_LABORAL_BP"]');
    await expect(igss.getByTestId('parameter-value')).toHaveText('4.83 %');
    await expect(igss.getByTestId('parameter-review')).toHaveText('Pendiente de revisión');
    await expect(table.locator('tr[data-key="SALARIO_MINIMO_CE1_NO_AGRICOLA"]').getByTestId('parameter-value')).toHaveText('4,002.28');
    await expect(page.getByTestId('missing')).toHaveCount(0);

    // 2027 has no minimum wage yet: the screen says which keys a run of that date would refuse.
    await page.getByLabel('Vigentes al').fill('15/01/2027');
    await expect(page.getByTestId('missing')).toContainText('Salario mínimo no agrícola de la circunscripción 1');
  });

  test('TC-PRL-041-05 The provision rates left the policy (T-PRL P2)', async ({ page }) => {
    await signIn(page, USERS.hr);
    await page.goto('/nomina/reglas');
    // The policy is the divisor and the default frequency; the provisions are the law's exact fractions, not a company's rates.
    const policy = page.getByTestId('policy');
    await expect(policy).toContainText('Divisor de horas del mes');
    await expect(policy).toContainText('Frecuencia de pago por defecto');
    await expect(policy).not.toContainText('Provisión de aguinaldo');
    await expect(policy).not.toContainText('Provisión de vacaciones');
    await expect(page.getByTestId('provisions-note')).toBeVisible();
    // The edit dialog asks for the two values only, and the default frequency never offers the advance mode (UC-PRL-041).
    await page.getByTestId('edit-policy').click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByLabel('Divisor de horas del mes')).toBeVisible();
    await expect(dialog.getByLabel('Provisión de aguinaldo')).toHaveCount(0);
    await dialog.getByTestId('settings-frequency').locator('mat-form-field').click();
    await expect(page.getByRole('option')).toHaveText(['Quincenal', 'Mensual']);
    await page.keyboard.press('Escape');
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
    // The API no longer takes a rate: the field is unknown.
    const current = (await (await page.request.get('/api/v1/payroll/settings')).json()) as { version: number };
    const refused = await page.request.put('/api/v1/payroll/settings', {
      headers: await headers(page, { 'If-Match': `"${current.version}"` }),
      data: { ...DEFAULTS, aguinaldoBp: 833 }
    });
    expect(refused.status()).toBe(400);
    expect(JSON.stringify(await refused.json())).toContain('UNKNOWN_FIELD');
  });

  test('TC-PRL-041-04 The policy changed on screen', async ({ page }) => {
    await signIn(page, USERS.hr);
    await page.goto('/nomina/reglas');
    try {
      await page.getByTestId('edit-policy').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Divisor de horas del mes').fill('232');
      await dialog.getByTestId('save-settings').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('policy')).toContainText('232');
      await expect(page.getByTestId('policy-changed')).toContainText('Cambiada el');
    } finally {
      const current = (await (await page.request.get('/api/v1/payroll/settings')).json()) as {
        version: number;
        hourDivisor: number;
        employerIgssNumber?: string | null;
      };
      // A held employer number is sent back as it is: this write never changes it (BR-PRL-072).
      if (current.hourDivisor !== DEFAULTS.hourDivisor)
        await page.request.put('/api/v1/payroll/settings', {
          headers: await headers(page, { 'If-Match': `"${current.version}"` }),
          data: { ...DEFAULTS, employerIgssNumber: current.employerIgssNumber ?? null }
        });
    }
  });

  test("TC-PRL-041-08 A save over another person's change shows both values and overwrites only when asked (GEN-11)", async ({ page }) => {
    await signIn(page, USERS.hr);
    await page.goto('/nomina/reglas');
    try {
      await page.getByTestId('edit-policy').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Divisor de horas del mes').fill('232');
      await saveSettings(page, { hourDivisor: 200 });

      await dialog.getByTestId('save-settings').click();
      const notice = dialog.getByTestId('conflict-notice');
      await expect(notice).toContainText('Otra persona cambió estos datos mientras usted los editaba');
      await expect(notice).toBeFocused();
      await expect(notice.locator('tbody tr')).toHaveCount(1);
      await expect(notice.locator('tr[data-field="hourDivisor"] td')).toHaveText(['200', '232']);
      await expect(dialog.getByTestId('save-settings')).toContainText('Sobrescribir');
      // Nothing was written by the refused press.
      expect((await readSettings(page)).hourDivisor).toBe(200);
      // What would be saved follows the form.
      await dialog.getByLabel('Divisor de horas del mes').fill('236');
      await expect(notice.locator('tr[data-field="hourDivisor"] td')).toHaveText(['200', '236']);

      // A third save before the overwrite: the press is refused again and asks again.
      await saveSettings(page, { hourDivisor: 208 });
      await dialog.getByTestId('save-settings').click();
      await expect(notice.locator('tr[data-field="hourDivisor"] td')).toHaveText(['208', '236']);
      expect((await readSettings(page)).hourDivisor).toBe(208);

      await dialog.getByTestId('save-settings').click();
      await expect(dialog).toHaveCount(0);
      expect((await readSettings(page)).hourDivisor).toBe(236);
    } finally {
      if ((await readSettings(page)).hourDivisor !== DEFAULTS.hourDivisor) await saveSettings(page, { hourDivisor: DEFAULTS.hourDivisor });
    }
  });

  test('TC-PRL-041-09 "Usar lo guardado" keeps the other person\'s values (GEN-11)', async ({ page }) => {
    await signIn(page, USERS.hr);
    await page.goto('/nomina/reglas');
    try {
      await page.getByTestId('edit-policy').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Divisor de horas del mes').fill('232');
      await saveSettings(page, { hourDivisor: 200 });

      await dialog.getByTestId('save-settings').click();
      await dialog.getByTestId('use-stored').click();
      await expect(dialog.getByTestId('conflict-notice')).toHaveCount(0);
      await expect(dialog.getByLabel('Divisor de horas del mes')).toHaveValue('200');
      await expect(dialog.getByTestId('save-settings')).toContainText('Guardar');
      await dialog.getByTestId('save-settings').click();
      await expect(dialog).toHaveCount(0);
      expect((await readSettings(page)).hourDivisor).toBe(200);
      await expect(page.getByTestId('policy')).toContainText('200');
    } finally {
      if ((await readSettings(page)).hourDivisor !== DEFAULTS.hourDivisor) await saveSettings(page, { hourDivisor: DEFAULTS.hourDivisor });
    }
  });
});
