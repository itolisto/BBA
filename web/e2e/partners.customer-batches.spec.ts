import { expect, test } from '@playwright/test';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { freshNit, personPage } from './support/suppliers';

// UC-CLI-010..012: the associates' roster batch (BR-CLI-014). The roster here is invented: never an associate's name or SAP code
// from the prototype. Customers are never deleted (BR-CLI-001), so the batch is loaded in the second demo company, as the other
// customer specs do, with codes and documents of this run.

const run = Date.now();
const code = (n: number): string => `E2E-${run}-${n}`;
/** A CUI of 13 digits no other customer has (random, starting with 9). */
const freshCui = (): string => `9${String(Math.floor(Math.random() * 1e12)).padStart(12, '0')}`;

const ROSTER = [
  'codigo_empleado,nombre,tipo_documento,documento,verificado,limite_credito,dias_credito',
  `${code(1)},Persona Uno Ejemplo,CUI,${freshCui()},SI,1500.00,30`,
  `${code(2)},Persona Dos Ejemplo,NIT,${freshNit()},SI,,`,
  `${code(3)},Persona Tres Ejemplo,CUI,${freshCui()},SI,,`,
  `${code(4)},Persona Cuatro Ejemplo,CUI,${freshCui()},SI,,`,
  `${code(5)},Persona Cinco Ejemplo,CUI,${freshCui()},SI,,`
].join('\n');

test.describe.configure({ mode: 'serial' });

test.describe('UC-CLI-010..012 The roster batch', () => {
  const label = `Padrón e2e ${run}`;
  let batchUrl = '';

  test('TC-CLI-010-01 load an invented roster of 5 rows on screen', async ({ page }) => {
    await signIn(page, USERS.sales2);
    await openMenuEntry(page, 'customer-approvals');
    await page.getByTestId('tab-batches').click();
    await expect(page).toHaveURL(/\/socios\/clientes\/aprobaciones\/lotes$/);
    // V231's navy workspace on the Cuentas por cobrar screens (ADR-0024, 1i), as the suppliers': the flat navy header.
    await expect(page.locator('bba-page-header')).toHaveCSS('background-color', 'rgb(16, 55, 89)');
    await page.getByTestId('load-roster').click();
    await expect(page.getByRole('heading', { name: 'Cargar padrón', level: 1 })).toBeVisible();
    await page.getByLabel('Nombre del lote').fill(label);
    await page.locator('input[type=file]').setInputFiles({ name: 'padron.csv', mimeType: 'text/csv', buffer: Buffer.from(ROSTER) });
    await expect(page.getByTestId('roster-row')).toHaveCount(5);
    await expect(page.locator('[data-testid="roster-row"].refused')).toHaveCount(0);
    await page.getByTestId('send-roster').click();

    await expect(page).toHaveURL(/\/socios\/clientes\/lotes\/[0-9a-f-]+$/);
    batchUrl = new URL(page.url()).pathname;
    await expect(page.getByRole('heading', { name: label, level: 1 })).toBeVisible();
    await expect(page.getByTestId('member')).toHaveCount(5);
    await expect(page.getByTestId('member-status').filter({ hasText: 'Pendiente de revisión' })).toHaveCount(5);
    await expect(page.getByTestId('tile-validation')).toContainText('5');

    // The batch heads the tab "Lotes".
    await page.goto('/socios/clientes/aprobaciones/lotes');
    await expect(page.getByTestId('batches').locator('tbody tr').first()).toContainText(label);
  });

  test('TC-CLI-012-01 validate on screen', async ({ browser }) => {
    expect(batchUrl).not.toBe('');
    const reviewer = await personPage(browser, USERS.salesReviewer2);
    await reviewer.goto(batchUrl);
    await reviewer.getByTestId('validate-batch').click();
    const validate = reviewer.locator('mat-dialog-container');
    await expect(validate).toContainText('5 socios pasan a aprobación final');
    await validate.getByRole('button', { name: 'Validar lote' }).click();
    await expect(reviewer.getByText('5 socios validados')).toBeVisible();
    await expect(reviewer.getByTestId('member-status').filter({ hasText: 'Pendiente de aprobación' })).toHaveCount(5);
    await expect(reviewer.getByTestId('validate-batch')).toHaveCount(0);
  });

  test('TC-CLI-017-01 approve on screen', async ({ page }) => {
    expect(batchUrl).not.toBe('');
    await signIn(page, USERS.commercial2);
    await page.goto(batchUrl);
    await page.getByTestId('approve-batch').click();
    await page.locator('mat-dialog-container').getByRole('button', { name: 'Aprobar lote' }).click();
    await expect(page.getByText('5 socios aprobados')).toBeVisible();
    await expect(page.getByTestId('member-status').filter({ hasText: 'Activo' })).toHaveCount(5);
    await expect(page.getByTestId('tile-active')).toContainText('5');

    // Each member's page shows its round validated and approved.
    await page.getByTestId('member').first().getByRole('link').click();
    await expect(page.getByTestId('customer-status')).toHaveText('Activo');
    await expect(page.getByTestId('history').locator('[data-round="1"] li[data-state="done"]')).toHaveCount(3);
  });
});
