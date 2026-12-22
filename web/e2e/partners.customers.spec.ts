import { type Locator, type Page, expect, test } from '@playwright/test';
import { actOnCustomer, requestCustomer } from './support/customers';
import { CREDIT_CUSTOMER, SALE_PRODUCT, customerByName, issueSale, money, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { freshNit, personPage } from './support/suppliers';
import { menuIds, openMenuEntry } from './support/menu';

// Customers are never deleted (BR-CLI-001), so the specs that create them do it in the second demo company, which holds only its
// consumer final and which no spec counts. The first company's consumer final and eight seeded customers
// (db/seeds/110_demo_customers.sql) are only read.

/** Step [n] (from 1) of round [round] of the customer's history: a `bba-stepper` per round. */
const step = (page: Page, round: number, n: number): Locator =>
  page.getByTestId('history').locator(`[data-round="${round}"] li[data-step="${n}"]`);

/** Who did a step: the stepper's detail starts with the actor's name ("Ventas Otra · 24/11/2026 10:00"). */
const by = (name: string): RegExp => new RegExp(`^${name} · `);

test.describe('UC-CLI-001 and UC-CLI-002 Customers and their page', () => {
  test('TC-CLI-001-01 list and tiles on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'customers');
    await expect(page.getByRole('heading', { name: 'Clientes', level: 1 })).toBeVisible();
    // V231's navy workspace (ADR-0024, 1i): the customer master is a Cuentas por cobrar screen, as the suppliers' list.
    await expect(page.locator('bba-page-header')).toHaveCSS('background-color', 'rgb(16, 55, 89)');
    // The consumer final and nine customers: seven active (the consumer final among them), one under review, one awaiting approval,
    // one blocked.
    const tiles = page.getByTestId('customer-tiles');
    await expect(tiles.locator('[data-tile="all"]')).toContainText('10');
    await expect(tiles.locator('[data-tile="ACTIVO"]')).toContainText('7');
    await expect(tiles.locator('[data-tile="PENDIENTE_VALIDACION"]')).toContainText('1');
    await expect(tiles.locator('[data-tile="PENDIENTE_APROBACION"]')).toContainText('1');
    await expect(tiles.locator('[data-tile="STOPPED"]')).toContainText('1');

    const rows = page.getByTestId('customers').locator('tbody tr');
    await expect(rows).toHaveCount(10);
    const final = rows.filter({ has: page.getByTestId('final-consumer') });
    await expect(final).toHaveCount(1);
    await expect(final).toContainText('Consumidor Final');
    await expect(final.getByTestId('final-consumer')).toHaveText('Consumidor final');

    await tiles.locator('[data-tile="STOPPED"] button').click();
    await expect(rows).toHaveCount(1);
    await expect(page).toHaveURL(/estado=STOPPED/);
    await tiles.locator('[data-tile="all"] button').click();
    await expect(rows).toHaveCount(10);
    await page.getByLabel('Buscar cliente').fill('lago');
    await expect(page).toHaveURL(/q=lago/);
    await expect(rows).toHaveCount(1);
    await expect(rows.getByTestId('customer-credit')).toHaveText('Q 50,000.00 · 30 días');
    await page.getByTestId('customer-link').click();
    await expect(page.getByRole('heading', { name: 'Corporación Hotelera del Lago, S.A.', level: 1 })).toBeVisible();
  });

  test('TC-CLI-001-10 the approvals tray is offered by who may work in it', async ({ page, browser }) => {
    // The sales assistant (`customer.create`), the reviewer (`customer.review`) and the commercial manager (`customer.approve`) have
    // the tray; the cashier (`customer.read` only) does not, and the two routes show the no-access page.
    for (const email of [USERS.sales, USERS.salesReviewer, USERS.commercial]) {
      const person = await personPage(browser, email);
      try {
        expect(await menuIds(person), email).toContain('customer-approvals');
      } finally {
        await person.context().close();
      }
    }
    await signIn(page, USERS.cashier);
    expect(await menuIds(page)).not.toContain('customer-approvals');
    for (const path of ['/socios/clientes/aprobaciones', '/socios/clientes/aprobaciones/lotes']) {
      await page.goto(path);
      await expect(page.getByTestId('no-access')).toBeVisible();
    }
    // "Clientes" still lists the customers awaiting a decision, with the status filter: the cashier reads the master as before.
    await openMenuEntry(page, 'customers');
    await expect(page.getByRole('heading', { name: 'Clientes', level: 1 })).toBeVisible();
    const tiles = page.getByTestId('customer-tiles');
    await expect(tiles.locator('[data-tile="PENDIENTE_VALIDACION"]')).toBeVisible();
    await tiles.locator('[data-tile="PENDIENTE_VALIDACION"] button').click();
    await expect(page).toHaveURL(/estado=PENDIENTE_VALIDACION/);
    await expect(page.getByTestId('customers').locator('tbody tr').first()).toBeVisible();
  });

  test('TC-CLI-001-09 segment tiles on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'customers');
    // T-AR (BR-CLI-013), the seeds: the hotel, the foundation and the builder INSTITUCIONAL; two SOCIO (one awaiting approval);
    // one EMPLEADO; the consumer final PUBLICO; Comercial San Andrés, Panadería La Espiga and Ferretería El Clavo from before the segments.
    // PARTNERS-12: the segment counts are in the filter's options, not in four more tiles.
    await expect(page.getByTestId('segment-tiles')).toHaveCount(0);
    const filter = page.locator('[data-field="segment"]');
    await filter.getByRole('combobox').click();
    for (const [name, count] of [
      ['Institucional', 3],
      ['Empleado asociado', 2],
      ['Empleado no asociado', 1],
      ['Público general', 1],
      ['Pendiente de clasificar', 3]
    ] as const) {
      await expect(page.getByRole('option', { name: `${name} (${count})`, exact: true })).toBeVisible();
    }
    const rows = page.getByTestId('customers').locator('tbody tr');
    await page.getByRole('option', { name: 'Pendiente de clasificar (3)', exact: true }).click();
    await expect(page).toHaveURL(/segmento=ANTERIOR/);
    await expect(rows).toHaveCount(3);
    await expect(rows.getByTestId('customer-segment').first()).toHaveText('Pendiente de clasificar');
    await page.getByRole('button', { name: 'Limpiar filtros' }).click();
    await expect(rows).toHaveCount(10);
    // The search finds the employee code (its digits also match NITs, as any search does: UC-CLI-001).
    await page.getByLabel('Buscar cliente').fill('demo-0001');
    await expect(rows).not.toHaveCount(10);
    const associate = rows.filter({ hasText: 'DEMO-0001' });
    await expect(associate).toHaveCount(1);
    await expect(associate.getByTestId('customer-segment')).toContainText('Empleado asociado');
  });

  test("TC-CLI-002-01 customer's page on screen", async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto('/socios/clientes?q=lago');
    await page.getByTestId('customer-link').click();
    await expect(page.getByTestId('customer-status')).toHaveText('Activo');
    // The seeded customer has no accounts of its own: the system account of each role applies (db/seeds/070; receivables on the
    // provisional 112010107 since T-AR).
    await expect(page.getByTestId('accounts')).toContainText('Cuenta del sistema: 112010107');
    await expect(page.getByTestId('accounts')).toContainText('Cuenta del sistema: 411010101');
    await expect(page.getByTestId('history').locator('[data-round]')).toHaveCount(1);
    await expect(page.getByTestId('history').locator('[data-round="1"] li[data-step]')).toHaveCount(3);
    await expect(step(page, 1, 1).locator('.detail')).toHaveText(by('Ventas Demo'));
    await expect(step(page, 1, 2).locator('.detail')).toHaveText(by('Revisor Ventas Demo'));
    await expect(step(page, 1, 3).locator('.detail')).toHaveText(by('Comercial Demo'));
    await expect(page.getByTestId('edit')).toBeVisible();
  });

  test('TC-CLI-002-05 read only for a reader', async ({ page }) => {
    await signIn(page, USERS.auditor);
    await page.goto('/socios/clientes');
    await expect(page.getByTestId('customers').locator('tbody tr')).toHaveCount(10);
    await expect(page.getByTestId('new-customer')).toHaveCount(0);
    await page.goto('/socios/clientes?q=altiplano');
    await page.getByTestId('customer-link').click();
    await expect(page.getByTestId('customer-status')).toHaveText('Pendiente de revisión');
    await expect(step(page, 1, 1).locator('.detail')).toHaveText(by('Ventas Demo'));
    await expect(step(page, 1, 2)).toHaveAttribute('data-state', 'current');
    await expect(page.getByTestId('customer-actions').locator('bba-button')).toHaveCount(0);
  });
});

test.describe('UC-CLI-003..009 Request, change and approve customers', () => {
  test('TC-CLI-003-01 request on screen', async ({ page }) => {
    await signIn(page, USERS.sales2);
    await openMenuEntry(page, 'customers');
    await page.getByTestId('new-customer').click();
    const dialog = page.locator('mat-dialog-container');
    const name = `Cliente e2e ${Date.now()}`;
    await dialog.getByLabel('Razón social').fill(name);
    await dialog.getByLabel('NIT').fill(freshNit());
    await dialog.getByLabel('Contacto principal').fill('Luisa Mendoza');
    // T-AR (BR-CLI-013): the segment is required; an institutional customer may have credit.
    await dialog.getByRole('combobox', { name: 'Segmento' }).click();
    await page.getByRole('option', { name: 'Institucional' }).click();
    // A new customer is "de contado" (BR-CLI-003); on credit it needs a limit and days.
    await dialog.locator('[data-field="creditEnabled"]').click();
    await page.getByRole('option', { name: 'De crédito' }).click();
    await dialog.getByLabel('Límite de crédito autorizado').fill('15000');
    await dialog.getByLabel('Días de crédito').fill('45');
    // The assistant holds account.read and dimension.read (user decision 2026-11-24) and sets them.
    await expect(dialog.locator('[data-field="receivablesAccountId"]')).toBeVisible();
    await expect(dialog.locator('[data-field="defaultBranchId"]')).toBeVisible();
    await dialog.getByTestId('save-customer').click();
    await expect(page.getByText('Se envió el cliente a revisión.')).toBeVisible();
    await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
    await expect(page.getByText(/^CLI-\d{4}-\d{6} · NIT /)).toBeVisible();
    await expect(page.getByTestId('customer-status')).toHaveText('Pendiente de revisión');
    await expect(page.getByTestId('credit')).toContainText('Q 15,000.00');
    await expect(step(page, 1, 1).locator('.detail')).toHaveText(by('Ventas Otra'));
  });

  test('TC-CLI-003-17 segment and employee code on screen', async ({ page }) => {
    await signIn(page, USERS.sales2);
    await openMenuEntry(page, 'customers');
    await page.getByTestId('new-customer').click();
    const dialog = page.locator('mat-dialog-container');
    // Invented, as every person in the specs: the real associates come only through the client's own roster load.
    const name = `Persona Ejemplo ${Date.now()}`;
    const code = `E2E-${Date.now() % 1_000_000}`;
    await dialog.getByLabel('Razón social').fill(name);
    await dialog.getByLabel('NIT').fill(freshNit());
    // An employee who is not an associate buys on cash only: the credit select is held on "De contado".
    await dialog.getByRole('combobox', { name: 'Segmento' }).click();
    await page.getByRole('option', { name: 'Empleado no asociado' }).click();
    // The panel closes before the select opens again, so the next option is not the closing panel's.
    await expect(page.getByRole('listbox')).toHaveCount(0);
    await expect(dialog.locator('[data-field="creditEnabled"]')).toContainText('De contado');
    await expect(dialog.getByText('Un empleado no asociado o el público general compra solo de contado.')).toBeVisible();
    // An associate needs its employee code.
    await dialog.getByRole('combobox', { name: 'Segmento' }).click();
    await page.getByRole('option', { name: 'Empleado asociado' }).click();
    await dialog.getByTestId('save-customer').click();
    await expect(dialog.getByText('Un empleado asociado necesita su código de empleado.').first()).toBeVisible();
    await dialog.getByLabel('Código de empleado').fill(code);
    await dialog.getByTestId('save-customer').click();
    await expect(page.getByText('Se envió el cliente a revisión.')).toBeVisible();
    await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
    await expect(page.getByText('Empleado asociado', { exact: true }).first()).toBeVisible();
    await expect(page.getByText(code, { exact: true }).first()).toBeVisible();
  });

  test('TC-CLI-004-01 sensitive change on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales2);
    const customer = await requestCustomer(page, `Cambio sensible ${Date.now()}`, {
      creditEnabled: true,
      creditLimit: 1_000_000,
      creditDays: 30
    });
    await actOnCustomer(await personPage(browser, USERS.salesReviewer2), customer.id, 'validate');
    await actOnCustomer(await personPage(browser, USERS.commercial2), customer.id, 'approve');

    await page.goto(`/socios/clientes/${customer.id}`);
    await expect(page.getByTestId('customer-status')).toHaveText('Activo');
    await page.getByTestId('edit').click();
    const dialog = page.locator('mat-dialog-container');
    await expect(dialog.getByTestId('restart-warning')).toHaveCount(0);
    await dialog.getByLabel('Límite de crédito autorizado').fill('20000');
    await expect(dialog.getByTestId('restart-warning')).toBeVisible();
    await dialog.getByTestId('save-customer').click();
    await expect(page.getByText('Se guardó el cliente y quedó pendiente de revisión.')).toBeVisible();
    await expect(page.getByTestId('customer-status')).toHaveText('Pendiente de revisión');
    await expect(page.getByTestId('credit')).toContainText('Q 20,000.00');
    await expect(page.getByTestId('history').locator('[data-round]')).toHaveCount(2);
    await expect(step(page, 2, 1).locator('.detail')).toHaveText(by('Ventas Otra'));
  });

  test('TC-CLI-005-01 validate on screen', async ({ page, browser }) => {
    const customer = await requestCustomer(await personPage(browser, USERS.sales2), `Por validar ${Date.now()}`);
    await signIn(page, USERS.salesReviewer2);
    await openMenuEntry(page, 'customer-approvals');
    await expect(page.getByRole('heading', { name: 'Aprobación de clientes', level: 1 })).toBeVisible();
    await expect(page.getByTestId('tab-review')).toHaveClass(/mdc-tab--active/);
    await page.getByTestId('tray').locator(`tr[data-code="${customer.code}"]`).getByTestId('customer-link').click();
    await page.getByTestId('validate').click();
    const confirm = page.locator('mat-dialog-container');
    // The confirmation lists the credit terms, the exemption and the accounts the customer will use (UC-CLI-005 step 1).
    await expect(confirm.getByTestId('validate-terms')).toContainText('Contado');
    // The reviewer cannot read the chart (VENTAS_REV), so an empty account reads "Cuenta del sistema" without naming it (UC-CLI-002 A1).
    for (const account of ['Cuenta por cobrar', 'Ventas', 'IVA débito']) {
      await expect(confirm.getByTestId('validate-terms')).toContainText(`${account} Cuenta del sistema`);
    }
    await confirm.getByRole('button', { name: 'Validar' }).click();
    await expect(page.getByText('Se validó el cliente.')).toBeVisible();
    await expect(page.getByTestId('customer-status')).toHaveText('Pendiente de aprobación');
    await expect(step(page, 1, 2).locator('.detail')).toHaveText(by('Revisor Ventas Otra'));
    await page.goto('/socios/clientes/aprobaciones/por-revisar');
    await expect(page.getByRole('heading', { name: 'Aprobación de clientes', level: 1 })).toBeVisible();
    await expect(page.locator(`tr[data-code="${customer.code}"]`)).toHaveCount(0);
  });

  test('TC-CLI-006-01 approve on screen', async ({ page, browser }) => {
    const customer = await requestCustomer(await personPage(browser, USERS.sales2), `Por aprobar ${Date.now()}`);
    await actOnCustomer(await personPage(browser, USERS.salesReviewer2), customer.id, 'validate');
    await signIn(page, USERS.commercial2);
    await page.goto('/socios/clientes/aprobaciones/por-aprobar');
    await page.getByTestId('tray').locator(`tr[data-code="${customer.code}"]`).getByTestId('customer-link').click();
    await page.getByTestId('approve').click();
    await page.locator('mat-dialog-container').getByRole('button', { name: 'Aprobar' }).click();
    await expect(page.getByText('Se aprobó el cliente. Ya puede usarse en ventas.')).toBeVisible();
    await expect(page.getByTestId('customer-status')).toHaveText('Activo');
    await expect(page.getByTestId('history').locator('[data-round="1"] li[data-step]')).toHaveCount(3);
    await expect(page.getByTestId('history').locator('[data-round="1"] li[data-state="done"]')).toHaveCount(3);
    await expect(step(page, 1, 1).locator('.detail')).toHaveText(by('Ventas Otra'));
    await expect(step(page, 1, 2).locator('.detail')).toHaveText(by('Revisor Ventas Otra'));
    await expect(step(page, 1, 3).locator('.detail')).toHaveText(by('Comercial Otra'));
  });

  test('TC-CLI-007-01 reject and resubmit on screen', async ({ page, browser }) => {
    const assistant = await personPage(browser, USERS.sales2);
    const customer = await requestCustomer(assistant, `Por rechazar ${Date.now()}`);
    await signIn(page, USERS.salesReviewer2);
    await page.goto(`/socios/clientes/${customer.id}`);
    await page.getByTestId('reject').click();
    const dialog = page.locator('mat-dialog-container');
    await dialog.getByLabel('Motivo del rechazo').fill('La constancia no corresponde al NIT.');
    await dialog.getByRole('button', { name: 'Rechazar' }).click();
    await expect(page.getByText('Se rechazó el cliente.')).toBeVisible();
    await expect(page.getByTestId('customer-status')).toHaveText('Rechazado');
    await expect(page.getByTestId('rejection')).toContainText('La constancia no corresponde al NIT.');

    await assistant.goto(`/socios/clientes/${customer.id}`);
    await assistant.getByRole('button', { name: 'Corregir y reenviar' }).click();
    const edit = assistant.locator('mat-dialog-container');
    await expect(edit.getByTestId('rejected-reason')).toContainText('La constancia no corresponde al NIT.');
    await edit.getByLabel('Dirección').fill('Zona 10, Ciudad de Guatemala');
    await expect(edit.getByTestId('restart-warning')).toBeVisible();
    await edit.getByTestId('save-customer').click();
    await expect(assistant.getByTestId('customer-status')).toHaveText('Pendiente de revisión');
    await expect(assistant.getByTestId('history').locator('[data-round]')).toHaveCount(2);
    await expect(assistant.getByTestId('history').locator('[data-round="1"]')).toContainText('Rechazada');
    await expect(step(assistant, 1, 2)).toContainText('La constancia no corresponde al NIT.');
    await expect(step(assistant, 2, 1).locator('.detail')).toHaveText(by('Ventas Otra'));
  });

  test('TC-CLI-008-01 block on screen', async ({ page, browser }) => {
    const customer = await requestCustomer(await personPage(browser, USERS.sales2), `Por bloquear ${Date.now()}`);
    await actOnCustomer(await personPage(browser, USERS.salesReviewer2), customer.id, 'validate');
    await signIn(page, USERS.commercial2);
    await actOnCustomer(page, customer.id, 'approve');
    await page.goto(`/socios/clientes/${customer.id}`);
    await page.getByTestId('stop').click();
    const dialog = page.locator('mat-dialog-container');
    await dialog.locator('bba-select').click();
    await page.getByRole('option', { name: 'Bloqueado · revisión o riesgo' }).click();
    await dialog.getByLabel('Motivo').fill('Cheques rechazados en revisión.');
    await dialog.getByTestId('confirm-stop').click();
    await expect(page.getByText('Se bloqueó el cliente.')).toBeVisible();
    await expect(page.getByTestId('customer-status')).toHaveText('Bloqueado');
    await expect(page.getByTestId('stop-reason')).toContainText('Cheques rechazados en revisión.');
    await expect(page.getByTestId('reactivate')).toBeVisible();
  });

  test('TC-CLI-009-01 reactivate a blocked customer on screen', async ({ page, browser }) => {
    const customer = await requestCustomer(await personPage(browser, USERS.sales2), `Por reactivar ${Date.now()}`);
    await actOnCustomer(await personPage(browser, USERS.salesReviewer2), customer.id, 'validate');
    await signIn(page, USERS.commercial2);
    await actOnCustomer(page, customer.id, 'approve');
    await actOnCustomer(page, customer.id, 'stop', { status: 'BLOQUEADO', reason: 'Revisión de riesgo' });
    await page.goto(`/socios/clientes/${customer.id}`);
    await expect(page.getByTestId('stop-reason')).toBeVisible();
    await page.getByTestId('reactivate').click();
    const confirm = page.locator('mat-dialog-container');
    await expect(confirm).toContainText('Un cliente bloqueado pasa primero por revisión y aprobación.');
    await confirm.getByRole('button', { name: 'Reactivar' }).click();
    await expect(page.getByText('El cliente quedó pendiente de revisión.')).toBeVisible();
    await expect(page.getByTestId('customer-status')).toHaveText('Pendiente de revisión');
    await expect(page.getByTestId('stop-reason')).toHaveCount(0);
    await expect(step(page, 2, 1).locator('.detail')).toHaveText(by('Comercial Otra'));
  });
});

test.describe('UC-CLI-001 and UC-CLI-002 with the sales (7b-1)', () => {
  test('TC-SAL-003-23 customer balance and "Facturar" on screen', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      const sale = await issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 2 }] });
      id = sale.id;
      const now = await customerByName(page, CREDIT_CUSTOMER);
      expect(now.receivablesBalance).toBe((customer.receivablesBalance ?? 0) + sale.total);

      // The list: the tile "Cartera abierta" and the column "Saldo" for who reads the sales (UC-CLI-001 A3).
      await openMenuEntry(page, 'customers');
      await expect(page.getByTestId('customer-tiles').locator('[data-tile="receivables"]')).toContainText('Cartera abierta');
      const row = page.locator(`tr[data-code="${now.code}"]`);
      await expect(row.getByTestId('customer-balance')).toHaveText(money(now.receivablesBalance!));
      await expect(row.getByTestId('customer-available')).toContainText(money(now.creditLimit - now.receivablesBalance!));
      // "Facturar" only on an ACTIVO customer: not on the seeded blocked one.
      const blocked = page.locator('tbody tr', { has: page.getByTestId('customer-status').filter({ hasText: 'Bloqueado' }) });
      await expect(blocked).toHaveCount(1);
      await expect(blocked.getByTestId('invoice-customer')).toHaveCount(0);

      // The page: "Saldo CxC", "Disponible" and its latest sales (UC-CLI-002 A3).
      await row.getByTestId('customer-link').click();
      await expect(page.getByRole('heading', { name: CREDIT_CUSTOMER, level: 1 })).toBeVisible();
      await expect(page.getByTestId('receivables-balance')).toHaveText(`Q ${money(now.receivablesBalance!)}`);
      await expect(page.getByTestId('receivables-available')).toHaveText(`Q ${money(now.creditLimit - now.receivablesBalance!)}`);
      await expect(page.getByTestId('latest-sales').locator(`tr[data-number="${sale.number}"]`)).toBeVisible();

      // "Facturar" opens the issue page with the customer chosen.
      await page.getByTestId('invoice-customer').getByRole('button').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/nueva\\?cliente=${now.id}$`));
      await expect(page.getByRole('combobox', { name: 'Cliente' })).toHaveValue(
        new RegExp(CREDIT_CUSTOMER.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
      );
      await expect(page.getByTestId('sale-condition')).toContainText('Crédito');

      // The auditor reads the customers and the sales but issues none: no "Facturar".
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto('/socios/clientes');
      await expect(auditor.locator(`tr[data-code="${now.code}"]`).getByTestId('customer-balance')).toBeVisible();
      await expect(auditor.getByTestId('invoice-customer')).toHaveCount(0);
      await auditor.goto(`/socios/clientes/${now.id}`);
      await expect(auditor.getByTestId('receivables-balance')).toBeVisible();
      await expect(auditor.getByTestId('invoice-customer')).toHaveCount(0);
    } finally {
      await voidSales(finance, [id]);
    }
  });
});
