import { type Page, expect, test } from '@playwright/test';
import {
  ECONOMICA,
  STUDENT,
  batchOf,
  cleanBatches,
  felXml,
  giveDebitAccount,
  importOnScreen,
  rowByNumber,
  stamped,
  stampedXlsx,
  takeDebitAccount
} from './support/dtes';
import { confirmDialog, pick, todayGT } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';
import { choose } from './support/inventory';

// Increment 10b, the received DTEs (UC-INT-001..006), as the first company's accountant (contador@: dte_import.read and .create,
// supplier_invoice.post, no supplier.create), with the auditor (dte_import.read only) and the administrator (supplier.create) where
// the use case asks who sees what. Each test imports its own stamped copy of a fixture (support/dtes.ts) and, in `finally`, voids
// the invoices it recorded as the finance manager and discards every row left open; a test that gives the seeded suppliers a debit
// account (so their rows are ready for bulk) takes it away again.

const row = (page: Page, number: string) => page.getByTestId('dte-row').filter({ hasText: number });

test.describe('UC-INT-001 List the batches of received DTEs', () => {
  test('TC-INT-001-01 list on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const file = stamped('dte-recibidos-seis');
    let id: string | null = null;
    try {
      id = await importOnScreen(page, file);
      await openMenuEntry(page, 'received-dtes');
      await expect(page).toHaveURL(/\/integraciones\/dte-recibidos$/);
      await expect(page.getByTestId('import-sat')).toBeVisible();
      const line = page.getByTestId('batch-row').filter({ hasText: file.name });
      await expect(line.getByTestId('batch-rows')).toHaveText('5');
      await expect(line.getByTestId('batch-pending')).toHaveText('5');
      const today = todayGT().split('-').reverse().join('/');
      await expect(line.getByTestId('batch-period')).toHaveText(today);

      // The search on the file's name, kept in the URL.
      await page.getByTestId('batch-search').getByRole('searchbox').fill(file.run.toLowerCase());
      await expect(page).toHaveURL(new RegExp(`q=${file.run.toLowerCase()}`));
      await expect(page.getByTestId('batch-row')).toHaveCount(1);

      await line.getByTestId('batch-link').click();
      await expect(page).toHaveURL(new RegExp(`/integraciones/dte-recibidos/${id}`));

      // The auditor reads the list without the import.
      const auditor = await personPage(browser, USERS.auditor);
      try {
        await auditor.goto('/integraciones/dte-recibidos');
        await expect(auditor.getByTestId('batch-row').filter({ hasText: file.name })).toBeVisible();
        await expect(auditor.getByTestId('import-sat')).toHaveCount(0);
      } finally {
        await auditor.context().close();
      }
    } finally {
      try {
        await cleanBatches(page, finance, [id]);
      } finally {
        await finance.context().close();
      }
    }
  });
});

test.describe('UC-INT-002 Import a SAT file of received DTEs', () => {
  test('TC-INT-002-01 import a CSV on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const file = stamped('dte-recibidos-seis');
    const ids: string[] = [];
    try {
      await page.goto('/integraciones/dte-recibidos');
      await page.getByTestId('import-sat').click();
      await expect(page).toHaveURL(/\/integraciones\/dte-recibidos\/importar$/);
      await page.locator('input[type=file]').setInputFiles({ name: file.name, mimeType: 'text/csv', buffer: file.buffer });

      // The header is found below the title row and the columns by their names (aliases, another order than the table).
      await expect(page.getByTestId('import-columns')).toContainText('NIT del emisor («NIT del emisor»)');
      await expect(page.getByTestId('import-columns')).toContainText('Número («Número de documento»)');
      await expect(page.getByTestId('import-columns')).toContainText('Estado en SAT («Vigencia»)');
      const preview = page.getByTestId('preview-row');
      await expect(preview).toHaveCount(6);
      await expect(preview.filter({ hasText: `106-${file.run}` }).getByTestId('preview-issue')).toHaveText('Sin total válido');
      await expect(preview.filter({ hasText: `101-${file.run}` })).toContainText('1234567K');
      await expect(page.getByTestId('import-summary')).toContainText('5 DTE por Q 1,176.00');
      await expect(page.getByTestId('import-marked')).toContainText('se dejarán fuera: 1.');

      await page.getByTestId('do-import').click();
      await expect(page.getByText('Se importaron 5 DTE.')).toBeVisible();
      await expect(page).toHaveURL(/\/integraciones\/dte-recibidos\/[0-9a-f-]{36}$/);
      ids.push(new URL(page.url()).pathname.split('/').pop()!);
      await expect(page.getByTestId('dte-row')).toHaveCount(5);
      await expect(page.getByTestId('batch-facts')).toContainText(file.name);

      // The same file again: every DTE was imported already (BR-INT-007); the new batch holds none.
      ids.push(await importOnScreen(page, file));
      await expect(page.locator('mat-snack-bar-container')).toContainText('Todos los DTE del archivo ya estaban importados (5).');
      await expect(page.getByTestId('rows-empty')).toBeVisible();
    } finally {
      try {
        await cleanBatches(page, finance, ids);
      } finally {
        await finance.context().close();
      }
    }
  });

  // Slice 17-rest: the same six DTEs as an XLSX (its amounts as number cells), then two FEL XML files with their lines, one issued
  // to the company's NIT. Written with stage 3; not run by the track (the orchestrator runs the e2e suite at the merge).
  test('TC-INT-002-16 an XLSX and an XML on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const workbook = stampedXlsx('dte-recibidos-seis');
    const ids: string[] = [];
    try {
      await page.goto('/integraciones/dte-recibidos/importar');
      await page.locator('input[type=file]').setInputFiles({
        name: workbook.name,
        mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        buffer: workbook.buffer
      });
      // The XLSX is read like the CSV: the header below the title row, the columns by name, the same row marked.
      await expect(page.getByTestId('import-columns')).toContainText('Número («Número de documento»)');
      const preview = page.getByTestId('preview-row');
      await expect(preview).toHaveCount(6);
      await expect(preview.filter({ hasText: `106-${workbook.run}` }).getByTestId('preview-issue')).toHaveText('Sin total válido');
      await expect(page.getByTestId('import-summary')).toContainText('5 DTE por Q 1,176.00');
      // A number cell follows the separator chosen: with the comma, Q 112.00 is still Q 112.00.
      await choose(page, page.getByTestId('decimal-separator'), 'Coma (1.234,56)');
      await expect(page.getByTestId('import-summary')).toContainText('5 DTE por Q 1,176.00');
      await page.getByTestId('do-import').click();
      await expect(page.getByText('Se importaron 5 DTE.')).toBeVisible();
      await expect(page).toHaveURL(/\/integraciones\/dte-recibidos\/[0-9a-f-]{36}$/);
      ids.push(new URL(page.url()).pathname.split('/').pop()!);
      await expect(page.getByTestId('batch-facts')).toContainText('XLSX');

      // Two FEL XML at once: the lines counted in the preview and kept on the batch's rows.
      const company = (await (await page.request.get('/api/v1/company')).json()) as { nit: string };
      const run = Date.now().toString(36).toUpperCase();
      const first = felXml({
        issuer: STUDENT,
        receiverNit: company.nit,
        number: `201${run}`,
        lines: [
          { kind: 'B', quantity: '12', unit: 'CAJ', description: 'Papel bond carta', total: '336.00', vat: '36.00' },
          { kind: 'B', quantity: '2', unit: 'UNI', description: 'Engrapadora', total: '112.00', vat: '12.00' },
          { kind: 'S', quantity: '1', unit: 'UNI', description: 'Entrega a domicilio', total: '22.40', vat: '2.40' }
        ]
      });
      const second = felXml({
        issuer: ECONOMICA,
        receiverNit: company.nit,
        number: `202${run}`,
        lines: [{ kind: 'B', quantity: '1', unit: 'UNI', description: 'Archivo de cartón', total: '56.00', vat: '6.00' }]
      });
      await page.goto('/integraciones/dte-recibidos/importar');
      await page.locator('input[type=file]').setInputFiles([
        { name: first.name, mimeType: 'application/xml', buffer: first.buffer },
        { name: second.name, mimeType: 'application/xml', buffer: second.buffer }
      ]);
      await expect(page.getByTestId('import-xml-lines')).toContainText('2 XML leídos: 4 líneas de detalle.');
      await expect(page.getByTestId('decimal-separator')).toHaveCount(0);
      await expect(preview).toHaveCount(2);
      await expect(preview.filter({ hasText: `E2E-201${run}` }).getByTestId('preview-lines')).toHaveText('3 líneas');
      await expect(page.getByTestId('import-summary')).toContainText('2 DTE por Q 526.40');
      await page.getByTestId('do-import').click();
      await expect(page.getByText('Se importaron 2 DTE.')).toBeVisible();
      await expect(page).toHaveURL(/\/integraciones\/dte-recibidos\/[0-9a-f-]{36}$/);
      ids.push(new URL(page.url()).pathname.split('/').pop()!);
      await expect(page.getByTestId('batch-facts')).toContainText(`${first.name} + 1 más`);
      await expect(page.getByTestId('batch-facts')).toContainText('XML FEL');
      await expect(row(page, `201${run}`).getByTestId('row-lines')).toHaveText('3 líneas');
      await expect(row(page, `201${run}`).getByTestId('row-receiver')).toContainText(company.nit.toUpperCase().replace(/[^0-9K]/g, ''));
    } finally {
      try {
        await cleanBatches(page, finance, ids);
      } finally {
        await finance.context().close();
      }
    }
  });
});

test.describe('UC-INT-003 See a batch and its analysed rows', () => {
  test('TC-INT-003-01 see a batch on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const file = stamped('dte-recibidos-analisis');
    let id: string | null = null;
    try {
      await giveDebitAccount(admin, [STUDENT.nit]);
      id = await importOnScreen(page, file);

      // The tiles count the whole batch: ready (one, ready for bulk), an unknown NIT and a row in dollars, a pending supplier,
      // annulled. (Slice 17-rest stage 5: a row with IDP is no longer an exception, BR-TAX-030; the file's own exception is the
      // currency now.)
      const tile = (key: string) => page.locator(`[data-tile="${key}"] .figure`);
      await expect(tile('LISTA')).toHaveText('1');
      await expect(tile('bulkReady')).toHaveText('1');
      await expect(tile('EXCEPCION')).toHaveText('2');
      await expect(tile('BLOQUEADA')).toHaveText('1');
      await expect(tile('ANULADA_SAT')).toHaveText('1');
      await expect(tile('REGISTRADA')).toHaveText('0');
      await expect(page.getByTestId('record-ready')).toHaveText(/Registrar listas \(1\)/);

      await expect(row(page, `201-${file.run}`).getByTestId('row-status')).toHaveText('Lista');
      await expect(row(page, `201-${file.run}`).getByTestId('row-bulk')).toBeVisible();
      await expect(row(page, `202-${file.run}`).getByTestId('row-issue')).toHaveText('Ningún proveedor de la empresa tiene este NIT.');
      await expect(row(page, `203-${file.run}`).getByTestId('row-issue')).toHaveText(
        'Está en USD: por ahora solo se registran DTE en quetzales.'
      );
      await expect(row(page, `204-${file.run}`).getByTestId('row-status')).toHaveText('Anulada en SAT');
      await expect(row(page, `205-${file.run}`).getByTestId('row-issue')).toHaveText('El proveedor está pendiente de revisión.');
      // The accountant holds no supplier.create: no "Crear proveedor".
      await expect(page.getByTestId('row-create-supplier')).toHaveCount(0);

      // "Excepciones" filters the table, in the URL; the counts stay those of the batch.
      await page.locator('[data-tile="EXCEPCION"] button').click();
      await expect(page).toHaveURL(/estado=EXCEPCION/);
      await expect(page.getByTestId('dte-row')).toHaveCount(2);
      await expect(tile('LISTA')).toHaveText('1');
      await page.getByTestId('row-search').getByRole('searchbox').fill(file.unknownNit);
      await expect(page).toHaveURL(new RegExp(`q=${file.unknownNit}`));
      await expect(page.getByTestId('dte-row')).toHaveCount(1);
      await page.reload();
      await expect(page.getByTestId('dte-row')).toHaveCount(1);
      await expect(page.getByTestId('dte-row')).toContainText(`202-${file.run}`);

      // The administrator (supplier.create) gets "Crear proveedor" on the unknown NIT, to the suppliers' list.
      await admin.goto(`/integraciones/dte-recibidos/${id}`);
      const unknown = row(admin, `202-${file.run}`);
      await expect(unknown.getByTestId('row-create-supplier')).toBeVisible();
      await expect(admin.getByTestId('row-create-supplier')).toHaveCount(1);
      await unknown.getByTestId('row-create-supplier').click();
      await expect(admin).toHaveURL(new RegExp(`/socios/proveedores\\?q=${file.unknownNit}`));
    } finally {
      try {
        await cleanBatches(page, finance, [id]);
      } finally {
        await takeDebitAccount(admin, [STUDENT.nit]);
        await Promise.all([finance.context().close(), admin.context().close()]);
      }
    }
  });
});

test.describe('UC-INT-004 Record a row as a supplier invoice', () => {
  test('TC-INT-004-01 record a row through the prefilled form on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const file = stamped('dte-recibidos-registro');
    let id: string | null = null;
    try {
      await giveDebitAccount(admin, [STUDENT.nit]);
      id = await importOnScreen(page, file);
      await row(page, `301-${file.run}`).getByTestId('row-record').click();
      await expect(page).toHaveURL(/\/filas\/[0-9a-f-]{36}\/registrar$/);
      await expect(page.getByTestId('record-dte')).toContainText(`E2E-301-${file.run}`);

      // The DTE's fields come read-only; one Gasto line of the total on the supplier's debit account.
      await expect(page.getByRole('combobox', { name: 'Proveedor' })).toBeDisabled();
      await expect(page.getByTestId('invoice-supplier')).toContainText(STUDENT.nit);
      await expect(page.getByTestId('dte-series').getByRole('textbox')).toHaveValue('E2E');
      await expect(page.getByTestId('dte-series').getByRole('textbox')).toBeDisabled();
      await expect(page.getByTestId('dte-number').getByRole('textbox')).toHaveValue(`301-${file.run}`);
      await expect(page.getByTestId('dte-number').getByRole('textbox')).toBeDisabled();
      await expect(page.getByTestId('dte-authorization').getByRole('textbox')).toHaveValue(file.authorization);
      await expect(page.getByTestId('dte-authorization').getByRole('textbox')).toBeDisabled();
      await expect(page.getByTestId('invoice-date').getByRole('textbox')).toBeDisabled();
      const line = page.getByTestId('form-lines').locator('tbody tr');
      await expect(line).toHaveCount(1);
      await expect(line.getByTestId('line-kind')).toContainText('Gasto o servicio');
      await expect(line.getByTestId('line-account').getByRole('combobox')).toHaveValue(/^612010109 /);
      await expect(page.getByTestId('form-total')).toHaveText('Q 112.00');
      await expect(page.getByTestId('expected-matches')).toBeVisible();

      await pick(page, page, 'Sucursal', 'ASTRA Zona 12');
      await page.getByTestId('post-invoice').click();
      await confirmDialog(page, 'Contabilizar');
      await expect(page.getByText(/Se contabilizó la factura CMP-\d{4}-\d{6} con la partida CO-\d{4}-\d{6}\./)).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`/integraciones/dte-recibidos/${id}$`));
      const recorded = row(page, `301-${file.run}`);
      await expect(recorded.getByTestId('row-status')).toHaveText('Registrada');
      await expect(recorded.getByTestId('row-invoice')).toHaveText(/Factura CMP-\d{4}-\d{6} \(contabilizada\)/);
      await expect(recorded.getByTestId('row-record')).toHaveCount(0);
      expect(rowByNumber(await batchOf(page, id), '301-').invoice?.status).toBe('CONTABILIZADA');
    } finally {
      try {
        await cleanBatches(page, finance, [id]);
      } finally {
        await takeDebitAccount(admin, [STUDENT.nit]);
        await Promise.all([finance.context().close(), admin.context().close()]);
      }
    }
  });
});

test.describe('UC-INT-005 Record the ready rows in bulk as expense invoices', () => {
  test('TC-INT-005-01 record the ready rows on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const file = stamped('dte-recibidos-registro');
    let id: string | null = null;
    try {
      await giveDebitAccount(admin, [STUDENT.nit, ECONOMICA.nit]);
      id = await importOnScreen(page, file);
      await page.getByTestId('record-ready').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('bulk-row')).toHaveCount(3);
      // The sums are the three rows': Q672.00 with Q72.00 of IVA on Q600.00.
      await expect(dialog.getByTestId('bulk-count')).toHaveText('3');
      await expect(dialog.getByTestId('bulk-base')).toHaveText('Q 600.00');
      await expect(dialog.getByTestId('bulk-vat')).toHaveText('Q 72.00');
      await expect(dialog.getByTestId('bulk-total')).toHaveText('Q 672.00');
      await pick(page, dialog, 'Sucursal', 'ASTRA Zona 12');
      await dialog.getByTestId('bulk-save').click();
      const confirm = page.getByRole('dialog').filter({ hasText: '¿Registrar 3 facturas?' });
      await confirm.getByRole('button', { name: 'Registrar facturas', exact: true }).click();
      await expect(page.getByText('Se registraron 3 facturas.')).toBeVisible();
      await expect(page.getByRole('dialog')).toHaveCount(0);

      for (const number of ['301-', '302-', '303-']) {
        await expect(row(page, `${number}${file.run}`).getByTestId('row-status')).toHaveText('Registrada');
      }
      await expect(row(page, `304-${file.run}`).getByTestId('row-status')).toHaveText('Excepción');
      await expect(page.getByTestId('record-ready')).toHaveCount(0);
    } finally {
      try {
        await cleanBatches(page, finance, [id]);
      } finally {
        await takeDebitAccount(admin, [STUDENT.nit, ECONOMICA.nit]);
        await Promise.all([finance.context().close(), admin.context().close()]);
      }
    }
  });

  test('TC-INT-005-15 record the rows picked on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const file = stamped('dte-recibidos-registro');
    let id: string | null = null;
    try {
      await giveDebitAccount(admin, [STUDENT.nit, ECONOMICA.nit]);
      id = await importOnScreen(page, file);
      await expect(page.getByTestId('record-ready')).toHaveText(/Registrar listas \(3\)/);
      // Only the rows ready for bulk have a box; the exception has none.
      await expect(page.getByTestId('row-pick')).toHaveCount(3);
      await expect(row(page, `304-${file.run}`).getByTestId('row-pick')).toHaveCount(0);

      // The header's box picks the page's ready rows; one taken out leaves it mixed.
      const header = page.getByTestId('pick-page').getByRole('checkbox');
      await header.check();
      await expect(page.getByTestId('picked-count')).toHaveText('DTE elegidos para registrar: 3');
      await row(page, `302-${file.run}`).getByTestId('row-pick').getByRole('checkbox').uncheck();
      await expect(header).toHaveAttribute('aria-checked', 'mixed');
      await expect(page.getByTestId('record-ready')).toHaveText(/Registrar elegidas \(2\)/);

      // The dialog takes the two picked rows, says so, and sums them by supplier.
      await page.getByTestId('record-ready').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('bulk-scope')).toHaveText('Se registrarán los 2 DTE que eligió y siguen listos.');
      await expect(dialog.getByTestId('bulk-row')).toHaveCount(2);
      await expect(dialog.getByTestId('bulk-row').filter({ hasText: `302-${file.run}` })).toHaveCount(0);
      const supplier = (nit: string) => dialog.locator(`[data-testid="bulk-supplier"][data-nit="${nit}"]`);
      await expect(supplier(STUDENT.nit).getByTestId('bulk-supplier-count')).toHaveText('1');
      await expect(supplier(STUDENT.nit).getByTestId('bulk-supplier-total')).toHaveText('112.00');
      await expect(supplier(ECONOMICA.nit).getByTestId('bulk-supplier-total')).toHaveText('336.00');
      await expect(dialog.getByTestId('bulk-total')).toHaveText('Q 448.00');
      await pick(page, dialog, 'Sucursal', 'ASTRA Zona 12');
      await dialog.getByTestId('bulk-save').click();
      const confirm = page.getByRole('dialog').filter({ hasText: '¿Registrar 2 facturas?' });
      await confirm.getByRole('button', { name: 'Registrar facturas', exact: true }).click();
      await expect(page.getByText('Se registraron 2 facturas.')).toBeVisible();
      await expect(page.getByRole('dialog')).toHaveCount(0);

      // The picked rows are recorded and the other ready row waits; the pick is cleared.
      await expect(row(page, `301-${file.run}`).getByTestId('row-status')).toHaveText('Registrada');
      await expect(row(page, `303-${file.run}`).getByTestId('row-status')).toHaveText('Registrada');
      await expect(row(page, `301-${file.run}`).getByTestId('row-recorded-by')).toContainText('Registrado por');
      await expect(row(page, `302-${file.run}`).getByTestId('row-status')).toHaveText('Lista');
      await expect(page.getByTestId('picked-count')).toHaveCount(0);
      await expect(page.getByTestId('record-ready')).toHaveText(/Registrar listas \(1\)/);
      const batch = await batchOf(page, id);
      expect(rowByNumber(batch, '302-').status).toBe('LISTA');
      expect(rowByNumber(batch, '303-').invoice?.status).toBe('CONTABILIZADA');
    } finally {
      try {
        await cleanBatches(page, finance, [id]);
      } finally {
        await takeDebitAccount(admin, [STUDENT.nit, ECONOMICA.nit]);
        await Promise.all([finance.context().close(), admin.context().close()]);
      }
    }
  });
});

test.describe('UC-INT-006 Discard a row', () => {
  test('TC-INT-006-01 discard a row on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const file = stamped('dte-recibidos-registro');
    let id: string | null = null;
    try {
      id = await importOnScreen(page, file);
      const target = row(page, `304-${file.run}`);
      await target.getByTestId('row-discard').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog).toContainText(`¿Descartar el DTE E2E-304-${file.run}?`);
      // The reason is required and says so; the button stays enabled (UX-1).
      await expect(dialog.getByRole('button', { name: 'Descartar', exact: true })).toBeEnabled();
      await confirmDialog(page, 'Descartar', 'No es una compra de la empresa');
      await expect(page.getByText(`Se descartó el DTE E2E-304-${file.run}.`)).toBeVisible();
      await expect(target.getByTestId('row-status')).toHaveText('Descartada');
      await expect(target.getByTestId('row-discard-reason')).toContainText('No es una compra de la empresa');
      await expect(target.getByTestId('row-discard')).toHaveCount(0);
      expect(rowByNumber(await batchOf(page, id), '304-').status).toBe('DESCARTADA');
    } finally {
      try {
        await cleanBatches(page, finance, [id]);
      } finally {
        await finance.context().close();
      }
    }
  });
});
