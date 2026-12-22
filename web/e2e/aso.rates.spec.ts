import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// The association's rates table and matrix (db/seeds/200_demo_association.sql): the initial agreements dated 2026-01-01 (14.50 %,
// none, 13.50 %, 12.00 % and none for the savings yield) and the Gerencia's limit of Q 50,000.00 ("Límite provisional de prueba").
// Rate agreements are never deleted (BR-ASO-010), so the one a spec records is on a band no other spec reads and is the last on
// that band; the limit a spec changes it puts back in `finally`.

test.describe('UC-ASO-011..014 Rates and authorisation matrix', () => {
  test('TC-ASO-011-03 The rates table on screen', async ({ page }) => {
    await signIn(page, USERS.asoManager);
    await openMenuEntry(page, 'asoc-rates');
    await expect(page.getByRole('heading', { name: 'Tabla de tasas', level: 1 })).toBeVisible();
    const bands = page.getByTestId('rates-in-force').locator('tbody tr[data-band]');
    await expect(bands).toHaveCount(5);
    await expect(bands.filter({ hasText: 'Hasta Q 100,000' }).getByTestId('band-rate')).toHaveText('14.50 %');
    await expect(bands.filter({ hasText: 'Mayor de Q 101,000' }).getByTestId('band-rate')).toHaveText('13.50 %');
    await expect(bands.filter({ hasText: 'Tramo de Q 100,000' }).getByTestId('band-rate')).toHaveText('Por definir');
    await expect(bands.filter({ hasText: 'Rendimiento del ahorro' }).getByTestId('band-rate')).toHaveText('Por definir');
    await expect(page.getByTestId('undefined-note')).toBeVisible();
    await expect(page.getByTestId('rate-history').locator('tbody tr').first()).toBeVisible();
    // The manager is not the Board: no agreement to record.
    await expect(page.getByTestId('new-rate')).toHaveCount(0);

    // Before the first agreement every band is "Por definir".
    await page.goto('/asociacion/tasas?fecha=2025-12-31');
    await expect(page.getByTestId('band-rate').filter({ hasText: 'Por definir' })).toHaveCount(5);
  });

  test('TC-ASO-012-04 The Board records an agreement on screen', async ({ page }) => {
    await signIn(page, USERS.asoBoard);
    await page.goto('/asociacion/tasas');
    const bands = page.getByTestId('rates-in-force').locator('tbody tr[data-band]');
    const band = bands.filter({ hasText: 'Vehículo' });
    const before = ((await band.getByTestId('band-rate').textContent()) ?? '').trim();
    const rate = before.startsWith('11.') ? '11.75' : '11.25';
    const act = `ACTA-E2E-${Date.now()}`;

    await page.getByTestId('new-rate').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('combobox', { name: 'Banda' }).click();
    await page.getByRole('option', { name: 'Vehículo', exact: true }).click();
    await dialog.getByLabel('Tasa (%)').fill('abc');
    await dialog.getByLabel('Acta').fill(act);
    await dialog.getByLabel('Motivo').fill('Prueba e2e');
    await dialog.getByTestId('save-rate').click();
    await expect(dialog.getByText('El formato no es válido.').first()).toBeVisible();
    await dialog.getByLabel('Tasa (%)').fill(rate);
    await dialog.getByTestId('save-rate').click();
    await expect(dialog).toHaveCount(0);

    await expect(band.getByTestId('band-rate')).toHaveText(`${rate} %`);
    await expect(page.getByTestId('rate-history').locator('tbody tr').filter({ hasText: act })).toHaveCount(1);

    // The same rate again is not an agreement (BR-ASO-010).
    await page.getByTestId('new-rate').click();
    const again = page.getByRole('dialog');
    await again.getByRole('combobox', { name: 'Banda' }).click();
    await page.getByRole('option', { name: 'Vehículo', exact: true }).click();
    await again.getByLabel('Tasa (%)').fill(rate);
    await again.getByLabel('Acta').fill(`${act}-2`);
    await again.getByLabel('Motivo').fill('Prueba e2e');
    await again.getByTestId('save-rate').click();
    await expect(again.getByRole('alert')).toContainText('La tasa es la misma');
    await again.getByRole('button', { name: 'Cancelar' }).click();
  });

  test('TC-ASO-013-03 The authorisation matrix on screen', async ({ page }) => {
    await signIn(page, USERS.asoManager);
    await openMenuEntry(page, 'asoc-matrix');
    await expect(page.getByRole('heading', { name: 'Matriz de autorización', level: 1 })).toBeVisible();
    const seats = page.getByTestId('seats').locator('tbody tr');
    await expect(seats).toHaveCount(5);
    // One row per seat by its code (the names overlap: "Presidencia" is inside "Vicepresidencia").
    const names = {
      PRESIDENCIA: 'Presidencia',
      VICEPRESIDENCIA: 'Vicepresidencia',
      TESORERIA: 'Tesorería',
      GERENCIA: 'Gerencia administrativa',
      JUNTA: 'Junta directiva'
    };
    for (const [seat, name] of Object.entries(names)) {
      const row = page.locator(`[data-testid="seats"] tbody tr[data-seat="${seat}"]`);
      await expect(row.getByRole('rowheader')).toHaveText(name);
      await expect(row.getByTestId('officers')).not.toContainText('Sin titular');
    }
    await expect(page.getByTestId('limit')).toContainText('Q 50,000.00');
    await expect(page.getByTestId('routing')).toContainText('hasta Q 50,000.00, inclusive');
    // Only the Board changes the limit.
    await expect(page.getByTestId('change-limit')).toHaveCount(0);
  });

  test('TC-ASO-014-03 The Board changes the limit on screen', async ({ page }) => {
    await signIn(page, USERS.asoBoard);
    await page.goto('/asociacion/matriz');
    await expect(page.getByTestId('limit')).toContainText('Q 50,000.00');
    try {
      await page.getByTestId('change-limit').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Nuevo límite').fill('60000');
      // No act, no change.
      await dialog.getByTestId('save-limit').click();
      await expect(dialog.getByText('Este campo es obligatorio')).toBeVisible();
      await dialog.getByLabel('Acta').fill(`ACTA-E2E-${Date.now()}`);
      await dialog.getByTestId('save-limit').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('limit')).toContainText('Q 60,000.00');
      await expect(page.getByTestId('routing')).toContainText('hasta Q 60,000.00, inclusive');
    } finally {
      // Back to the seeded limit, with an act of its own.
      const matrix = (await (await page.request.get('/api/v1/association/matrix')).json()) as {
        limit: { amount: number };
        version: number;
      };
      if (matrix.limit.amount !== 5_000_000) {
        await page.request.put('/api/v1/association/matrix/limit', {
          headers: await headers(page, { 'If-Match': `"${matrix.version}"` }),
          data: { approvalLimit: 5_000_000, actReference: `ACTA-E2E-RESTORE-${Date.now()}` }
        });
      }
    }
  });
});
