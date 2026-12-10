import { type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { SUPPLIER, confirmDialog, supplierId } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { recordExpenseInvoice, voidAll } from './support/supplier-invoices';
import { act, personPage, requestSupplier } from './support/suppliers';
import { ECONOMICA, cleanBatches, importOnScreen, stamped } from './support/dtes';
import { openMenuEntry } from './support/menu';

/** Cents as the screens write them (`1,120.00`). */
const money = (cents: number): string =>
  `${Math.trunc(cents / 100).toLocaleString('en-US')}.${String(Math.abs(cents) % 100).padStart(2, '0')}`;

/** Chooses [option] in the `bba-select` labelled [label] inside [scope]. */
async function choose(page: Page, scope: Locator, label: string, option: string): Promise<void> {
  await scope.getByRole('combobox', { name: label }).click();
  await page.getByRole('option', { name: option, exact: true }).click();
  // The panel closes before the next select is opened; a click on the closing panel's backdrop would be lost.
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

/** A foreign tax id no other supplier of the company has in its country. */
const freshForeignTaxId = (): string => `E2E${Date.now().toString(36).toUpperCase()}`;

/** The figures of UC-SUP-001 as [page]'s user reads them: each supplier's balance by id, and the company's total. */
async function payables(page: Page): Promise<{ balances: Record<string, number | null>; total: number | null }> {
  const answer = (await (await page.request.get('/api/v1/suppliers?size=200')).json()) as {
    items: { id: string; payablesBalance: number | null }[];
    payablesTotal: number | null;
  };
  return { balances: Object.fromEntries(answer.items.map((item) => [item.id, item.payablesBalance])), total: answer.payablesTotal };
}

// Suppliers are never deleted (BR-SUP-003), so the specs that create them do it in the second demo company, which no spec
// counts. The first company's five seeded suppliers (db/seeds/080_demo_suppliers.sql) are only read.

test.describe('UC-SUP-001 and UC-SUP-002 Suppliers and their page', () => {
  test('TC-SUP-001-01 list and tiles on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'suppliers');
    await expect(page.getByRole('heading', { name: 'Proveedores', level: 1 })).toBeVisible();
    const tiles = page.getByTestId('supplier-tiles');
    await expect(tiles.locator('[data-tile="all"]')).toContainText('6');
    await expect(tiles.locator('[data-tile="ACTIVO"]')).toContainText('3');
    await expect(tiles.locator('[data-tile="PENDIENTE_VALIDACION"]')).toContainText('1');
    await expect(tiles.locator('[data-tile="PENDIENTE_APROBACION"]')).toContainText('1');
    await expect(tiles.locator('[data-tile="STOPPED"]')).toContainText('1');

    await tiles.locator('[data-tile="ACTIVO"] button').click();
    await expect(page.getByTestId('suppliers').locator('tbody tr')).toHaveCount(3);
    await expect(page).toHaveURL(/estado=ACTIVO/);
    await tiles.locator('[data-tile="all"] button').click();
    await page.getByLabel('Buscar proveedor').fill('económica');
    await expect(page.getByTestId('suppliers').locator('tbody tr')).toHaveCount(1);
    await page.getByTestId('supplier-link').click();
    await expect(page.getByRole('heading', { name: 'Distribuidora La Económica, S.A.', level: 1 })).toBeVisible();
  });

  test("TC-SUP-002-01 supplier's page on screen", async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto('/socios/proveedores?q=economica');
    await page.getByTestId('supplier-link').click();
    await expect(page.getByTestId('supplier-status')).toHaveText('Activo');
    await expect(page.getByTestId('accounts')).toContainText('Cuenta del sistema: 211010101');
    const history = page.getByTestId('history');
    await expect(history.locator('[data-kind]')).toHaveCount(3);
    await expect(history.locator('[data-kind="SUBMIT"]')).toContainText('Compras Demo');
    await expect(history.locator('[data-kind="VALIDATE"]')).toContainText('Revisor Demo');
    await expect(history.locator('[data-kind="APPROVE"]')).toContainText('Logística Demo');
    await expect(page.getByTestId('edit')).toBeVisible();
  });

  // The invoice is recorded in the first company by its accountant and voided in `finally` by its finance manager (as the specs of
  // UC-PAY do); the administrator, who holds every permission, reads the figures.
  test('TC-SUP-001-11 "Saldo CxP" on screen', async ({ page, browser }) => {
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(accountant);
      id = invoice.id;
      await signIn(page, USERS.admin);
      const supplier = await supplierId(page);
      const figures = await payables(page);
      expect(figures.balances[supplier]).toBeGreaterThanOrEqual(invoice.total);
      await page.goto('/socios/proveedores');
      const tile = page.getByTestId('payables-tile');
      await expect(tile).toContainText('Saldo CxP');
      await expect(tile).toContainText(`Q ${money(figures.total!)}`);
      // The tile shows a figure; it filters nothing.
      await expect(tile.getByRole('button')).toHaveCount(0);
      const row = page.getByTestId('suppliers').locator('tbody tr').filter({ hasText: SUPPLIER });
      await expect(row.getByTestId('supplier-payables')).toHaveText(money(figures.balances[supplier]!));
    } finally {
      await voidAll(finance, [id]);
    }
  });

  test('TC-SUP-002-07 "Facturas / cuentas por pagar" on screen', async ({ page, browser }) => {
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(accountant);
      id = invoice.id;
      await signIn(page, USERS.admin);
      const supplier = await supplierId(page);
      const balance = (await payables(page)).balances[supplier]!;
      await page.goto(`/socios/proveedores/${supplier}`);
      const section = page.getByTestId('payables-section');
      await expect(section).toContainText('Facturas / cuentas por pagar');
      await expect(section.getByTestId('payables-balance')).toHaveText(`Q ${money(balance)}`);
      // The seeded supplier's limit is Q25,000.00 (db/seeds/080_demo_suppliers.sql).
      await expect(section.getByTestId('credit-used')).toContainText(`Q ${money(balance)} de Q 25,000.00`);
      const rows = section.getByTestId('supplier-invoices').locator('tbody tr');
      await expect(rows.first()).toHaveAttribute('data-number', invoice.number);
      // Every invoice shown is the supplier's: the list is filtered by it, and the seeded supplier's are the only ones named so.
      await expect(rows.filter({ hasText: invoice.dteNumber })).toHaveCount(1);

      await section.getByTestId('record-invoice').getByRole('button').click();
      await expect(page).toHaveURL(new RegExp(`/compras/facturas/nueva\\?proveedor=${supplier}`));
      // The supplier is chosen: its info line (NIT, credit terms) shows under the field.
      await expect(page.getByTestId('invoice-supplier')).toContainText('45871236');
      await page.goBack();
      await page.getByTestId('payables-section').getByTestId('open-payables').getByRole('button').click();
      await expect(page).toHaveURL(new RegExp(`/compras/cuentas-por-pagar\\?proveedor=${supplier}`));
      await expect(page.getByTestId('payables').locator('tbody tr')).toHaveCount(1);
      await expect(page.getByTestId('payables').locator('tbody tr')).toContainText(SUPPLIER);
    } finally {
      await voidAll(finance, [id]);
    }
  });

  test('TC-SUP-002-05 read only for a reader', async ({ page }) => {
    await signIn(page, USERS.auditor);
    await page.goto('/socios/proveedores');
    await expect(page.getByTestId('suppliers').locator('tbody tr')).toHaveCount(6);
    await expect(page.getByTestId('new-supplier')).toHaveCount(0);
    await page.goto('/socios/proveedores?q=servicios');
    await page.getByTestId('supplier-link').click();
    await expect(page.getByTestId('supplier-status')).toHaveText('Pendiente de revisión');
    await expect(page.getByTestId('history').locator('[data-kind="SUBMIT"]')).toBeVisible();
    await expect(page.getByTestId('supplier-actions').locator('bba-button')).toHaveCount(0);
  });
});

test.describe('UC-SUP-003..009 Request, change and approve suppliers', () => {
  test('TC-SUP-003-01 request on screen', async ({ page }) => {
    await signIn(page, USERS.purchasing2);
    await page.goto('/socios/proveedores');
    // V231's navy workspace (ADR-0024, 1i): the main action is the orange with its dark label (never white on it), flat and with
    // V231's 6 px corners; the header is the flat navy. The contrast check cannot see what Material resolves, so the page is read.
    const action = page.getByTestId('new-supplier').locator('button');
    await expect(action).toHaveCSS('background-color', 'rgb(242, 162, 73)');
    await expect(action).toHaveCSS('color', 'rgb(23, 51, 73)');
    await expect(action).toHaveCSS('border-top-left-radius', '6px');
    await expect(action).toHaveCSS('background-image', 'none');
    await expect(page.locator('bba-page-header')).toHaveCSS('background-color', 'rgb(16, 55, 89)');
    // Stage 5b, V231's measured values: fields with radius 11, 36 px high (the list's select "Origen"; the search is compact).
    await expect(page.locator('.mdc-notched-outline__leading').first()).toHaveCSS('border-top-left-radius', '11px');
    await expect(page.getByTestId('origin-filter').locator('.mat-mdc-text-field-wrapper')).toHaveCSS('height', '36px');
    await page.getByTestId('new-supplier').click();
    const dialog = page.locator('mat-dialog-container');
    // Its dialog wears the navy title band, and its confirm is the workspace's accent, the navy, not orange.
    await expect(page.locator('.cdk-overlay-pane.navy-dialog')).toHaveCount(1);
    await expect(dialog.locator('.mat-mdc-dialog-title')).toHaveCSS('background-color', 'rgb(16, 55, 89)');
    await expect(dialog.getByTestId('save-supplier').locator('button')).toHaveCSS('background-color', 'rgb(16, 55, 89)');
    // Fields and selects 36 px high (ADR-0024, 1i): a text field, "Razón social", and a select, "Origen" (Material's select
    // line is 24 px, taller than the text's, and once made it 37.5 px), then every select the dialog shows.
    await expect(
      dialog
        .locator('mat-form-field')
        .filter({ has: page.getByLabel('Razón social') })
        .locator('.mat-mdc-text-field-wrapper')
    ).toHaveCSS('height', '36px');
    await expect(
      dialog
        .locator('mat-form-field')
        .filter({ has: page.getByRole('combobox', { name: 'Origen' }) })
        .locator('.mat-mdc-text-field-wrapper')
    ).toHaveCSS('height', '36px');
    const selects = dialog.locator('mat-form-field.mat-mdc-form-field-type-mat-select .mat-mdc-text-field-wrapper');
    expect(await selects.count()).toBeGreaterThan(1);
    for (const select of await selects.all()) await expect(select).toHaveCSS('height', '36px');
    const name = `Proveedor e2e ${Date.now()}`;
    await dialog.getByLabel('Razón social').fill(name);
    await dialog.getByLabel('NIT').fill(`${Math.floor(10_000_000 + Math.random() * 89_999_999)}`);
    // Since slice T-SUP the regimes start "Por verificar" and must be chosen (BR-SUP-008 as revised).
    await choose(page, dialog, 'Régimen de ISR', 'Sobre utilidades');
    await choose(page, dialog, 'Régimen de IVA', 'General 12 %');
    await dialog.getByLabel('Banco', { exact: true }).fill('Banco Industrial');
    await dialog.getByLabel('Número de cuenta').fill('000-111222-3');
    // The buyer holds account.read and sets the supplier's accounts (user decision 2026-11-21).
    await expect(dialog.locator('[data-field="debitAccountId"]')).toBeVisible();
    await dialog.getByTestId('save-supplier').click();
    await expect(page.getByText('Se envió el proveedor a revisión.')).toBeVisible();
    await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
    await expect(page.getByTestId('supplier-status')).toHaveText('Pendiente de revisión');
    // The status pills are square on the navy screens (stage 5b, V231's .bp137-chip, radius 4).
    await expect(page.getByTestId('supplier-status')).toHaveCSS('border-top-left-radius', '4px');
    await expect(page.getByTestId('history').locator('[data-kind="SUBMIT"]')).toContainText('Compras Otra');
  });

  test('TC-SUP-004-01 sensitive change on screen', async ({ page, browser }) => {
    await signIn(page, USERS.purchasing2);
    const supplier = await requestSupplier(page, `Cambio sensible ${Date.now()}`, { paymentMethod: 'TRANSFERENCIA', bankVerified: true });
    await act(await personPage(browser, USERS.reviewer2), supplier.id, 'validate');
    await act(await personPage(browser, USERS.logistics2), supplier.id, 'approve');

    await page.goto(`/socios/proveedores/${supplier.id}`);
    await expect(page.getByTestId('supplier-status')).toHaveText('Activo');
    await page.getByTestId('edit').click();
    const dialog = page.locator('mat-dialog-container');
    await dialog.getByLabel('Número de cuenta').fill('999-888777-6');
    await expect(dialog.getByTestId('restart-warning')).toBeVisible();
    await dialog.getByTestId('save-supplier').click();
    await expect(page.getByText('Se guardó el proveedor y quedó pendiente de revisión.')).toBeVisible();
    await expect(page.getByTestId('supplier-status')).toHaveText('Pendiente de revisión');
    await expect(page.getByTestId('history').locator('[data-round="2"]')).toContainText('Compras Otra');
    await expect(page.locator('bba-card', { hasText: 'Crédito y pagos' })).toContainText('Datos bancarios verificados');
    await expect(page.locator('bba-card', { hasText: 'Crédito y pagos' }).locator('dd').last()).toHaveText('No');
  });

  test('TC-SUP-005-01 validate on screen', async ({ page, browser }) => {
    const supplier = await requestSupplier(await personPage(browser, USERS.purchasing2), `Por validar ${Date.now()}`);
    await signIn(page, USERS.reviewer2);
    await openMenuEntry(page, 'supplier-approvals');
    await expect(page.getByTestId('tab-review')).toHaveClass(/mdc-tab--active/);
    // The approvals page is navy too (stage 5c): V231's tabs, the chosen one filled navy, the other outlined on white.
    await expect(page.getByTestId('tab-review')).toHaveCSS('background-color', 'rgb(16, 55, 89)');
    await expect(page.getByTestId('tab-approval')).toHaveCSS('background-color', 'rgb(255, 255, 255)');
    await page.getByTestId('tray').locator(`tr[data-code="${supplier.code}"]`).getByTestId('supplier-link').click();
    await page.getByTestId('validate').click();
    await page.locator('mat-dialog-container').getByRole('button', { name: 'Validar' }).click();
    await expect(page.getByText('Se validó el proveedor.')).toBeVisible();
    await expect(page.getByTestId('supplier-status')).toHaveText('Pendiente de aprobación');
    await expect(page.getByTestId('history').locator('[data-kind="VALIDATE"]')).toContainText('Revisor Otra');
    await page.goto('/socios/proveedores/aprobaciones/por-revisar');
    await expect(page.locator(`tr[data-code="${supplier.code}"]`)).toHaveCount(0);
  });

  test('TC-SUP-006-01 approve on screen', async ({ page, browser }) => {
    const supplier = await requestSupplier(await personPage(browser, USERS.purchasing2), `Por aprobar ${Date.now()}`);
    await act(await personPage(browser, USERS.reviewer2), supplier.id, 'validate');
    await signIn(page, USERS.logistics2);
    await page.goto('/socios/proveedores/aprobaciones/por-aprobar');
    await page.getByTestId('tray').locator(`tr[data-code="${supplier.code}"]`).getByTestId('supplier-link').click();
    await page.getByTestId('approve').click();
    await page.locator('mat-dialog-container').getByRole('button', { name: 'Aprobar' }).click();
    await expect(page.getByText('Se aprobó el proveedor. Ya puede usarse en compras.')).toBeVisible();
    await expect(page.getByTestId('supplier-status')).toHaveText('Activo');
    const steps = page.getByTestId('history').locator('[data-round="1"] [data-kind]');
    await expect(steps).toHaveCount(3);
    await expect(steps.nth(0)).toContainText('Compras Otra');
    await expect(steps.nth(1)).toContainText('Revisor Otra');
    await expect(steps.nth(2)).toContainText('Logística Otra');
  });

  test('TC-SUP-007-01 reject and resubmit on screen', async ({ page, browser }) => {
    const assistant = await personPage(browser, USERS.purchasing2);
    const supplier = await requestSupplier(assistant, `Por rechazar ${Date.now()}`);
    await signIn(page, USERS.reviewer2);
    await page.goto(`/socios/proveedores/${supplier.id}`);
    await page.getByTestId('reject').click();
    const dialog = page.locator('mat-dialog-container');
    await dialog.getByLabel('Motivo del rechazo').fill('Falta la constancia del RTU.');
    await dialog.getByRole('button', { name: 'Rechazar' }).click();
    await expect(page.getByText('Se rechazó el proveedor.')).toBeVisible();
    await expect(page.getByTestId('supplier-status')).toHaveText('Rechazado');
    await expect(page.getByTestId('rejection')).toContainText('Falta la constancia del RTU.');

    await assistant.goto(`/socios/proveedores/${supplier.id}`);
    await assistant.getByTestId('edit').click();
    const edit = assistant.locator('mat-dialog-container');
    await edit.getByLabel('Descripción o relación comercial').fill('Se adjuntó la constancia del RTU.');
    await expect(edit.getByTestId('restart-warning')).toBeVisible();
    await edit.getByTestId('save-supplier').click();
    await expect(assistant.getByTestId('supplier-status')).toHaveText('Pendiente de revisión');
    await expect(assistant.getByTestId('history').locator('[data-round]')).toHaveCount(2);
    await expect(assistant.getByTestId('history').locator('[data-round="1"]')).toContainText('Falta la constancia del RTU.');
  });

  test('TC-SUP-008-01 block on screen', async ({ page, browser }) => {
    const supplier = await requestSupplier(await personPage(browser, USERS.purchasing2), `Por bloquear ${Date.now()}`);
    await act(await personPage(browser, USERS.reviewer2), supplier.id, 'validate');
    await signIn(page, USERS.logistics2);
    await act(page, supplier.id, 'approve');
    await page.goto(`/socios/proveedores/${supplier.id}`);
    await page.getByTestId('deactivate').click();
    const dialog = page.locator('mat-dialog-container');
    await dialog.locator('bba-select').click();
    await page.getByRole('option', { name: 'Bloqueado · revisión o riesgo' }).click();
    await dialog.getByLabel('Motivo').fill('Reclamo por entregas incompletas.');
    await dialog.getByTestId('confirm-deactivate').click();
    await expect(page.getByText('Se bloqueó el proveedor.')).toBeVisible();
    await expect(page.getByTestId('supplier-status')).toHaveText('Bloqueado');
    await expect(page.getByTestId('stop-reason')).toContainText('Reclamo por entregas incompletas.');
    await expect(page.getByTestId('reactivate')).toBeVisible();
  });

  test('TC-SUP-009-01 reactivate a blocked supplier on screen', async ({ page, browser }) => {
    const supplier = await requestSupplier(await personPage(browser, USERS.purchasing2), `Por reactivar ${Date.now()}`);
    await act(await personPage(browser, USERS.reviewer2), supplier.id, 'validate');
    await signIn(page, USERS.logistics2);
    await act(page, supplier.id, 'approve');
    await act(page, supplier.id, 'deactivate', { status: 'BLOQUEADO', reason: 'Revisión de riesgo' });
    await page.goto(`/socios/proveedores/${supplier.id}`);
    await page.getByTestId('reactivate').click();
    // A confirmation asked on a navy-workspace screen wears the navy look (stage 5b): the title band, the confirm in the accent.
    await expect(page.locator('.cdk-overlay-pane.navy-dialog')).toHaveCount(1);
    await expect(page.locator('mat-dialog-container .mat-mdc-dialog-title')).toHaveCSS('background-color', 'rgb(16, 55, 89)');
    await page.locator('mat-dialog-container').getByRole('button', { name: 'Reactivar' }).click();
    await expect(page.getByText('El proveedor quedó pendiente de revisión.')).toBeVisible();
    await expect(page.getByTestId('supplier-status')).toHaveText('Pendiente de revisión');
    await expect(page.getByTestId('stop-reason')).toHaveCount(0);
    await expect(page.getByTestId('history').locator('[data-round="2"] [data-kind="SUBMIT"]')).toContainText('Logística Otra');
  });
});

// Slice T-SUP: a supplier's origin, its documents and its received DTEs. A supplier created here is in the second demo company,
// which no spec counts; the first company's are only read. A document is never deleted: an attached one is removed in `finally`.
test.describe('Slice T-SUP: the origin, the documents and the received DTEs', () => {
  test('TC-SUP-001-13 the origin filter on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto('/socios/proveedores');
    await choose(page, page.locator('bba-filters-bar'), 'Origen', 'Del exterior');
    await expect(page).toHaveURL(/origen=EXTERIOR/);
    // The first company's six seeded suppliers are all LOCAL (the sixth, an accounting firm, since slice 14a).
    await expect(page.locator('bba-empty-state')).toBeVisible();
    await choose(page, page.locator('bba-filters-bar'), 'Origen', 'Locales');
    await expect(page).toHaveURL(/origen=LOCAL/);
    await expect(page.getByTestId('suppliers').locator('tbody tr')).toHaveCount(6);
  });

  test('TC-SUP-003-15 a supplier from abroad on screen', async ({ page }) => {
    await signIn(page, USERS.purchasing2);
    await page.goto('/socios/proveedores');
    await page.getByTestId('new-supplier').click();
    const dialog = page.locator('mat-dialog-container');
    const name = `Proveedor exterior e2e ${Date.now()}`;
    await dialog.getByLabel('Razón social').fill(name);
    // A LOCAL supplier with its regimes left "Por verificar" is not sent.
    await dialog.getByLabel('NIT').fill(`${Math.floor(10_000_000 + Math.random() * 89_999_999)}`);
    await dialog.getByTestId('save-supplier').click();
    await expect(dialog.getByRole('alert')).toContainText('Elija los regímenes de ISR e IVA');

    await choose(page, dialog, 'Origen', 'PE · Proveedor del exterior');
    await expect(dialog.getByLabel('NIT')).toHaveCount(0);
    await expect(dialog.getByRole('combobox', { name: 'Moneda' })).toContainText('USD');
    await expect(dialog.getByRole('combobox', { name: 'Régimen de ISR' })).toContainText('No residente');
    await expect(dialog.getByRole('combobox', { name: 'Régimen de IVA' })).toContainText('No aplica');
    // An EXTERIOR supplier's payables are the role SUPPLIERS_FOREIGN's account (BR-SUP-010 as widened; seed 070: 211010105).
    await expect(dialog.locator('[data-field="payablesAccountId"]')).toContainText('211010105');
    const taxId = freshForeignTaxId();
    await dialog.getByLabel('País (código ISO)').fill('us');
    await dialog.getByLabel('Identificación tributaria extranjera').fill(`${taxId.slice(0, 3)}-${taxId.slice(3)}`);
    await dialog.getByTestId('save-supplier').click();
    await expect(page.getByText('Se envió el proveedor a revisión.')).toBeVisible();
    await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
    await expect(page.locator('bba-page-header')).toContainText(`US ${taxId}`);
    await expect(page.locator('bba-card', { hasText: 'General' }).first()).toContainText('PE · Proveedor del exterior');
    await expect(page.getByTestId('accounts')).toContainText('211010105');
    await expect(page.getByTestId('tab-dtes')).toHaveCount(0);

    await page.getByTestId('edit').click();
    await expect(page.locator('mat-dialog-container').getByTestId('origin-fixed')).toContainText('PE · Proveedor del exterior');
  });

  test('TC-SUP-022-05 a document attached on screen, TC-SUP-023-05 and removed', async ({ page, browser }) => {
    await signIn(page, USERS.purchasing2);
    const supplier = await requestSupplier(page, `Documentos e2e ${Date.now()}`);
    const admin = await personPage(browser, USERS.admin2);
    try {
      await page.goto(`/socios/proveedores/${supplier.id}?vista=documentos`);
      await expect(page.getByTestId('tab-documents')).toHaveAttribute('aria-selected', 'true');
      await expect(page.getByTestId('no-documents')).toContainText('Este proveedor aún no tiene documentos.');
      await page.getByTestId('add-document').click();
      const dialog = page.locator('mat-dialog-container');
      await dialog.getByLabel('Nombre del documento').fill('Patente de comercio');
      const pdf = Buffer.concat([Buffer.from('%PDF-1.7\n', 'ascii'), Buffer.alloc(400, 0x20)]);
      await dialog.locator('input[type="file"]').setInputFiles({ name: 'patente.pdf', mimeType: 'application/pdf', buffer: pdf });
      await dialog.getByTestId('save-document').click();
      await expect(page.getByText('Documento guardado.')).toBeVisible();
      const row = page.getByTestId('document-row').filter({ hasText: 'Patente de comercio' });
      await expect(row).toHaveAttribute('data-status', 'VIGENTE');
      await expect(row).toContainText('PDF');
      await expect(row).toContainText('Compras Otra');
      await expect(row.getByTestId('open-document')).toBeVisible();
      // Removing needs supplier.update and supplier.block: the purchasing assistant holds only the first (UC-SUP-023 A1).
      await expect(row.getByTestId('remove-document')).toHaveCount(0);

      await admin.goto(`/socios/proveedores/${supplier.id}?vista=documentos`);
      const adminRow = admin.getByTestId('document-row').filter({ hasText: 'Patente de comercio' });
      await adminRow.getByTestId('remove-document').click();
      await confirmDialog(admin, 'Retirar documento', 'Vencida');
      await expect(admin.getByText('Documento retirado.')).toBeVisible();
      await expect(adminRow).toHaveAttribute('data-status', 'RETIRADO');
      await expect(adminRow.getByTestId('document-removed')).toContainText('Vencida');
      await expect(adminRow.getByTestId('open-document')).toHaveCount(0);
    } finally {
      // A document left live is removed, so the supplier keeps no file (BR-SUP-020).
      const list = (await (await admin.request.get(`/api/v1/suppliers/${supplier.id}/documents`)).json()) as {
        items: { id: string; status: string }[];
      };
      for (const doc of list.items.filter((item) => item.status === 'VIGENTE')) {
        const current = (await (await admin.request.get(`/api/v1/suppliers/${supplier.id}`)).json()) as { version: number };
        await admin.request.post(`/api/v1/suppliers/${supplier.id}/documents/${doc.id}/remove`, {
          data: { reason: 'Limpieza de la prueba e2e' },
          headers: await headers(admin, { 'If-Match': `"${current.version}"` })
        });
      }
    }
  });

  test('TC-INT-008-05 the tab "DTE SAT recibidos" on screen', async ({ page, browser }) => {
    const finance = await personPage(browser, USERS.finance);
    const file = stamped('dte-recibidos-seis');
    let id: string | null = null;
    try {
      await signIn(page, USERS.contador);
      id = await importOnScreen(page, file);
      await page.goto(`/socios/proveedores?q=${ECONOMICA.nit}`);
      await page.getByTestId('supplier-link').click();
      await page.getByTestId('tab-dtes').click();
      await expect(page).toHaveURL(/vista=dte-sat/);
      await expect(page.getByTestId('dtes-note')).toContainText('Para pagar saldos, use Tesorería.');
      const rows = page.getByTestId('dte-row').filter({ hasText: file.run });
      await expect(rows.first()).toBeVisible();
      await expect(rows.first().locator('bba-status-tag')).not.toHaveText('');

      // Without dte_import.read the tab is absent (the purchasing assistant).
      const purchasing = await personPage(browser, USERS.purchasing);
      await purchasing.goto(page.url());
      await expect(purchasing.getByTestId('tab-documents')).toBeVisible();
      await expect(purchasing.getByTestId('tab-dtes')).toHaveCount(0);
      await expect(purchasing.getByTestId('dtes-section')).toHaveCount(0);

      // Nor on an EXTERIOR supplier (the second company's administrator holds the code).
      const admin2 = await personPage(browser, USERS.admin2);
      const foreign = await requestSupplier(admin2, `Exterior DTE e2e ${Date.now()}`, {
        nit: undefined,
        origin: 'EXTERIOR',
        country: 'US',
        foreignTaxId: freshForeignTaxId(),
        isrRegime: 'NO_RESIDENTE',
        vatRegime: 'NO_APLICA'
      });
      await admin2.goto(`/socios/proveedores/${foreign.id}?vista=dte-sat`);
      await expect(admin2.getByTestId('tab-documents')).toBeVisible();
      await expect(admin2.getByTestId('tab-dtes')).toHaveCount(0);
      await expect(admin2.getByTestId('dtes-section')).toHaveCount(0);
    } finally {
      await cleanBatches(page, finance, [id]);
    }
  });
});
