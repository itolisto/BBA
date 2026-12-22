import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { createMember, memberById, memberByName, setBank } from './support/association';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// The association's eight demo members (db/seeds/200_demo_association.sql, invented people): "Asociado demo 1" to "Asociado demo 8",
// the first three with their bank details verified and the seventh's set by the operator and waiting. A spec that needs a member it
// can change registers its own through the API: members are never deleted (BR-ASO-003), so no spec asserts a count of the list.

test.describe('UC-ASO-003..010 The member master', () => {
  test('TC-ASO-003-03 The list on screen', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    await openMenuEntry(page, 'asoc-members');
    await expect(page.getByRole('heading', { name: 'Maestro de asociados', level: 1 })).toBeVisible();
    const rows = page.getByTestId('members').locator('tbody tr');
    await expect(rows.filter({ hasText: 'Asociado demo 1' }).getByTestId('member-bank')).toHaveText('Verificados');
    await expect(rows.filter({ hasText: 'Asociado demo 7' }).getByTestId('member-bank')).toHaveText('Por verificar');
    await expect(rows.filter({ hasText: 'Asociado demo 4' }).getByTestId('member-bank')).toHaveText('Sin datos');
    await expect(rows.filter({ hasText: 'Asociado demo 5' }).getByTestId('member-status')).toHaveText('Por confirmar');
    await expect(rows.filter({ hasText: 'Asociado demo 1' }).getByTestId('member-instruction')).toHaveText('Habilitada');

    // A search by the employer's code reads one member; a status filter keeps the matching ones.
    await page.getByLabel('Buscar por nombre, código o número').fill('ASD-007');
    await expect(page).toHaveURL(/q=ASD-007/);
    await expect(rows).toHaveCount(1);
    await expect(rows).toContainText('Asociado demo 7');
    await page.getByRole('button', { name: 'Limpiar filtros' }).click();
    await page.getByRole('combobox', { name: 'Estado' }).click();
    await page.getByRole('option', { name: 'Por confirmar', exact: true }).click();
    await expect(page).toHaveURL(/estado=POR_CONFIRMAR/);
    await expect(rows.filter({ hasText: 'Asociado demo 5' })).toHaveCount(1);
    await expect(rows.filter({ hasText: 'Asociado demo 1' })).toHaveCount(0);

    await page.getByLabel('Buscar por nombre, código o número').fill('no existe este asociado');
    await expect(page.getByText('Ningún resultado')).toBeVisible();
  });

  test('TC-ASO-004-03 The account number is masked without bank_read', async ({ page, browser }) => {
    const operator = await personPage(browser, USERS.asoOperations);
    try {
      const member = await memberByName(operator, 'Asociado demo 1');
      await operator.goto(`/asociacion/socios/${member.id}`);
      await expect(operator.getByRole('heading', { name: 'Asociado demo 1', level: 1 })).toBeVisible();
      await expect(operator.getByTestId('bank')).toContainText('100-000001-1');
      await expect(operator.getByTestId('bank-state')).toHaveText('Verificados');

      // The accountant reads members but holds no `association_member.bank_read`: the number is shown masked, never whole.
      await signIn(page, USERS.asoAccountant);
      await page.goto(`/asociacion/socios/${member.id}`);
      await expect(page.getByRole('heading', { name: 'Asociado demo 1', level: 1 })).toBeVisible();
      await expect(page.getByTestId('bank')).toContainText('****');
      await expect(page.getByTestId('bank')).not.toContainText('100-000001-1');
      await expect(page.getByTestId('edit-bank')).toHaveCount(0);
      await expect(page.getByTestId('edit-member')).toHaveCount(0);
    } finally {
      await operator.context().close();
    }
  });

  test('TC-ASO-005-05 Registered on screen', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    await page.goto('/asociacion/socios');
    const name = `Asociado e2e ${Date.now()}`;
    await page.getByTestId('new-member').click();
    const dialog = page.getByRole('dialog');
    // The employer's code is required: a save without it stays in the dialog and says so.
    await dialog.getByLabel('Nombre', { exact: true }).fill(name);
    await dialog.getByTestId('save-member').click();
    await expect(dialog.getByText('Este campo es obligatorio')).toBeVisible();
    await dialog.getByLabel('Código del empleador').fill(`E2E-${Date.now()}`.slice(0, 20));
    await dialog.getByLabel('Puesto').fill('Analista');
    await dialog.getByTestId('save-member').click();

    await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
    await expect(page.locator('bba-page-header')).toContainText(/ASO-\d{4}-\d{6}/);
    await expect(page.getByTestId('member-status')).toHaveText('Por confirmar');
    await expect(page.getByTestId('profile')).toContainText('Analista');
    await expect(page.getByTestId('no-instruction')).toBeVisible();
  });

  test('TC-ASO-006-05 Changed on screen, and a stale version asks to review', async ({ page, browser }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`, 'POR_CONFIRMAR');
    await page.goto(`/asociacion/socios/${member.id}`);
    await page.getByTestId('edit-member').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Puesto').fill('Supervisor');

    // Someone else changes the member while the dialog is open: the save is refused and the dialog says to review.
    const other = await personPage(browser, USERS.asoOperations);
    try {
      const answer = await other.request.patch(`/api/v1/association/members/${member.id}`, {
        headers: await headers(other, { 'If-Match': `"${member.version}"` }),
        data: { area: 'Finanzas' }
      });
      expect(answer.status()).toBe(200);
    } finally {
      await other.context().close();
    }
    await dialog.getByTestId('save-member').click();
    await expect(dialog.getByRole('alert')).toContainText('Otra persona cambió al asociado');
    // The next save carries the stored version and goes through.
    await dialog.getByTestId('save-member').click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByTestId('profile')).toContainText('Supervisor');
    await expect(page.getByTestId('profile')).toContainText('Finanzas');
  });

  test('TC-ASO-007-03 Bank details set and cleared on screen', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`);
    await page.goto(`/asociacion/socios/${member.id}`);
    await expect(page.getByTestId('bank-state')).toHaveText('Sin datos');
    await page.getByTestId('edit-bank').click();
    const dialog = page.getByRole('dialog');
    // All three or none.
    await dialog.getByTestId('save-bank').click();
    await expect(dialog.getByText('Este campo es obligatorio').first()).toBeVisible();
    await dialog.getByRole('combobox', { name: 'Banco' }).click();
    await page.getByRole('option', { name: 'Banco Industrial', exact: true }).click();
    await dialog.getByRole('combobox', { name: 'Tipo de cuenta' }).click();
    await page.getByRole('option', { name: 'Ahorro', exact: true }).click();
    await dialog.getByLabel('Número de cuenta').fill('600-000009-9');
    await dialog.getByTestId('save-bank').click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByTestId('bank-state')).toHaveText('Por verificar');
    await expect(page.getByTestId('bank')).toContainText('Banco Industrial');
    await expect(page.getByTestId('bank')).toContainText('600-000009-9');

    await page.getByTestId('edit-bank').click();
    await page.getByRole('dialog').getByTestId('clear-bank').click();
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await expect(page.getByTestId('bank-state')).toHaveText('Sin datos');
  });

  test('TC-ASO-008-05 Verified on screen by another person', async ({ page, browser }) => {
    const operator = await personPage(browser, USERS.asoOperations);
    try {
      const member = await setBank(operator, await createMember(operator, `Asociado e2e ${Date.now()}`), '700-000008-8');
      // The operator set the details and holds no `association_member.verify`: no verification on their page.
      await operator.goto(`/asociacion/socios/${member.id}`);
      await expect(operator.getByTestId('bank-state')).toHaveText('Por verificar');
      await expect(operator.getByTestId('verify-bank')).toHaveCount(0);

      await signIn(page, USERS.asoManager);
      await page.goto(`/asociacion/socios/${member.id}`);
      await expect(page.getByTestId('bank-state')).toHaveText('Por verificar');
      await page.getByTestId('verify-bank').click();
      await page.getByRole('dialog').getByRole('button', { name: 'Verificar' }).click();
      await expect(page.getByTestId('bank-state')).toHaveText('Verificados');
      await expect(page.getByTestId('bank')).toContainText('(usted)');
      await expect(page.getByTestId('verify-bank')).toHaveCount(0);
      expect((await memberById(operator, member.id)).bank?.verified).toBe(true);
    } finally {
      await operator.context().close();
    }
  });

  test('TC-ASO-009-05 The instruction and its projection on screen', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`);
    await page.goto(`/asociacion/socios/${member.id}`);
    await page.getByTestId('new-instruction').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Salario base').fill('10000.50');
    // Under the 3 % minimum the server refuses and the dialog says which limit.
    await dialog.getByLabel('Descuento ordinario (%)').fill('2');
    await dialog.getByTestId('save-instruction').click();
    await expect(dialog.getByRole('alert')).toContainText('no puede ser menor de 3 %');
    await dialog.getByLabel('Descuento ordinario (%)').fill('5');
    await dialog.getByRole('combobox', { name: 'Descuento extraordinario' }).click();
    await page.getByRole('option', { name: 'Porcentaje del salario', exact: true }).click();
    await dialog.getByLabel('Extraordinario (%)').fill('10');
    await dialog.getByTestId('save-instruction').click();
    await expect(dialog).toHaveCount(0);

    // Half-up on the base: 5 % of Q 10,000.50 is Q 500.03 (500.025), 10 % is Q 1,000.05, and the employer's 3 % Q 300.02 (300.015).
    await expect(page.getByTestId('tile-ordinary')).toContainText('Q 500.03');
    await expect(page.getByTestId('tile-extraordinary')).toContainText('Q 1,000.05');
    await expect(page.getByTestId('tile-employer')).toContainText('Q 300.02');
    await expect(page.getByTestId('tile-deduction')).toContainText('Q 1,500.08');
    await expect(page.getByTestId('instruction-history').locator('tbody tr')).toHaveCount(1);
    await expect(page.getByTestId('instruction-history')).toContainText('Habilitada');
  });
});
