import { type Page, expect, test } from '@playwright/test';
import { today } from './support/api';
import { bankAccountByName, recordMovement, voidAsFinance } from './support/bank-movements';
import {
  RECON_BANK,
  bookItem,
  closeStatement,
  importLines,
  lineByReference,
  lineReference,
  match,
  resetStatements,
  statementOf
} from './support/reconciliation';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// Increment 10a: the bank reconciliation (UC-TRE-009..014, UC-TRE-019..025) on the seeded "BAC Monetaria quetzales" of the first
// company (support/reconciliation.ts says why). Each test starts and ends with no live statement on it: what a test closes is
// reopened by another person, its matches removed and its lines discarded in `finally`; the bank movements it records are voided by
// the finance manager. The amounts are a test's own, so no other book item of the account is proposed with its lines.

/** "06/12/2026" for an ISO date, as the screens write it. */
const shown = (iso: string): string => `${iso.slice(8, 10)}/${iso.slice(5, 7)}/${iso.slice(0, 4)}`;

/** The statement page of the current month's statement. */
async function openStatement(page: Page, id: string, view = ''): Promise<void> {
  await page.goto(`/tesoreria/conciliacion/${id}${view ? `?vista=${view}` : ''}`);
  await expect(page.getByRole('heading', { name: new RegExp(`Conciliación ${RECON_BANK}`), level: 1 })).toBeVisible();
}

test.describe('UC-TRE-009 Import a bank statement', () => {
  test('TC-TRE-009-01 import a CSV on screen', async ({ page, browser }) => {
    const prefix = lineReference('CSV');
    const day = shown(today());
    // Five lines with debit and credit columns, the bank's way (UC-TRE-009 step 1); the header's names map the columns.
    const csv = [
      'Fecha,Descripción,Referencia,Débito,Crédito,Saldo',
      `${day},DEPOSITO EFECTIVO,${prefix}1,,"1,234.56",`,
      `${day},CHEQUE PAGADO,${prefix}2,987.65,,`,
      `${day},TRANSFERENCIA RECIBIDA,${prefix}3,,321.00,`,
      `${day},COMISION,${prefix}4,4.25,,`,
      `${day},INTERESES,${prefix}5,,0.75,`
    ].join('\n');
    const file = { name: 'BAC-e2e.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) };
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      await openMenuEntry(page, 'bank-reconciliation');
      await expect(page.getByRole('heading', { name: 'Conciliación bancaria', level: 1 })).toBeVisible();
      // Filtered by the account, "Importar estado de cuenta" opens with it chosen.
      await page.getByRole('combobox', { name: 'Cuenta bancaria' }).click();
      await page.getByRole('option', { name: RECON_BANK }).click();
      await page.getByTestId('import-statement').click();
      await expect(page.getByRole('heading', { name: 'Importar estado de cuenta', level: 1 })).toBeVisible();
      await expect(page.getByTestId('import-account')).toContainText(RECON_BANK);
      // The account's first statement asks for the bank's opening balance.
      await page.getByLabel('Saldo inicial según el banco').fill('1,000.00');
      await page.locator('input[type=file]').setInputFiles(file);
      await expect(page.getByTestId('map-date')).toContainText('1 · Fecha');
      await expect(page.getByTestId('import-preview').locator('tbody tr')).toHaveCount(5);
      await expect(page.getByTestId('import-summary')).toContainText('Se importarán 5 líneas, total Q 564.41.');
      await page.getByTestId('do-import').click();

      await expect(page.getByText(/Se importaron 5 líneas al estado de cuenta de/)).toBeVisible();
      await expect(page.getByTestId('statement-status')).toHaveText('Abierto');
      const lines = page.getByTestId('pending-lines').getByTestId('line');
      await expect(lines).toHaveCount(6);
      await expect(lines.first()).toContainText('Saldo inicial');

      // The same file again: its lines are already there (BR-TRE-010); the mapping is the one saved with the account.
      await page.getByTestId('import-more').click();
      await expect(page.getByRole('heading', { name: 'Importar estado de cuenta', level: 1 })).toBeVisible();
      await expect(page.getByLabel('Saldo inicial según el banco')).toHaveCount(0);
      await page.locator('input[type=file]').setInputFiles(file);
      await expect(page.getByTestId('map-date')).toContainText('1 · Fecha');
      await expect(page.getByTestId('map-debit')).toContainText('4 · Débito');
      await page.getByTestId('do-import').click();
      await expect(page.getByTestId('import-duplicates')).toContainText('5 línea(s) ya se importaron antes');
      await expect(page.getByTestId('preview-duplicate')).toHaveCount(5);
      await page.getByTestId('skip-duplicates').click();
      await expect(page.getByText(/Se importaron 0 líneas al estado de cuenta de .*; 5 ya importadas se omitieron\./)).toBeVisible();
      await expect(page.getByTestId('pending-lines').getByTestId('line')).toHaveCount(6);
    } finally {
      await resetStatements(browser);
    }
  });

  test('TC-TRE-009-15 a month with no movement on screen', async ({ page, browser }) => {
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      await openMenuEntry(page, 'bank-reconciliation');
      await page.getByRole('combobox', { name: 'Cuenta bancaria' }).click();
      await page.getByRole('option', { name: RECON_BANK }).click();
      await page.getByTestId('import-statement').click();
      await expect(page.getByRole('heading', { name: 'Importar estado de cuenta', level: 1 })).toBeVisible();
      await page.getByRole('combobox', { name: 'Origen de las líneas' }).click();
      await page.getByRole('option', { name: 'Digitar líneas' }).click();
      await page.getByLabel('Saldo inicial según el banco').fill('1,000.00');
      // "Sin movimientos en el mes" (A5): the typed row left blank on screen is not sent; the statement has no line of the bank.
      await page.getByTestId('import-empty').click();

      await expect(page.getByText(/Estado de cuenta de .* registrado sin movimientos\./)).toBeVisible();
      await expect(page.getByTestId('statement-status')).toHaveText('Abierto');
      const lines = page.getByTestId('pending-lines').getByTestId('line');
      await expect(lines).toHaveCount(1);
      await expect(lines.first()).toContainText('Saldo inicial');
    } finally {
      await resetStatements(browser);
    }
  });
});

test.describe('UC-TRE-010 List bank statements', () => {
  test('TC-TRE-010-01 list on screen', async ({ page, browser }) => {
    const reference = lineReference('LST');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [
        { amount: 111_100, reference },
        { amount: -22_200, reference: `${reference}B` }
      ]);
      const bank = await bankAccountByName(page, RECON_BANK);
      await page.goto('/tesoreria/conciliacion');
      await page.getByRole('combobox', { name: 'Cuenta bancaria' }).click();
      await page.getByRole('option', { name: RECON_BANK }).click();
      await expect(page).toHaveURL(new RegExp(`cuenta=${bank.id}`));
      const row = page.getByTestId('statements').locator(`tbody tr[data-id="${statement.id}"]`);
      await expect(page.getByTestId('statements').locator('tbody tr')).toHaveCount(1);
      await expect(row.getByTestId('statement-status')).toHaveText('Abierto');
      await expect(row.getByTestId('statement-lines')).toHaveText('2');
      await expect(row.getByTestId('statement-pending')).toHaveText('2');
      await row.getByTestId('statement-link').click();
      await expect(page).toHaveURL(new RegExp(`/tesoreria/conciliacion/${statement.id}`));
      await expect(page.getByRole('heading', { name: new RegExp(`Conciliación ${RECON_BANK}`), level: 1 })).toBeVisible();
    } finally {
      await resetStatements(browser);
    }
  });
});

test.describe('UC-TRE-019 See a bank statement', () => {
  test('TC-TRE-019-01 page on screen', async ({ page, browser }) => {
    const reference = lineReference('PAG');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [
        { amount: 333_300, reference },
        { amount: -44_400, reference: `${reference}B` },
        { amount: 55_500, reference: `${reference}C` }
      ]);
      const movement = await recordMovement(page, reference, { bankAccount: RECON_BANK, amount: 333_300 });
      const line = await lineByReference(page, statement.id, reference);
      const item = await bookItem(page, statement.id, movement.entry.number);
      await match(page, statement.id, [line.id], [item]);

      await openStatement(page, statement.id);
      await expect(page.getByTestId('figure-opening')).toContainText('Q 0.00');
      await expect(page.getByTestId('figure-lines')).toContainText(`Q ${money(333_300 - 44_400 + 55_500)}`);
      await expect(page.getByTestId('figure-lines')).toContainText('3 líneas, 2 pendientes');
      await expect(page.getByTestId('pending-lines').getByTestId('line')).toHaveCount(2);
      await page.getByTestId('tab-conciliadas').click();
      await expect(page).toHaveURL(/vista=conciliadas/);
      const rows = page.getByTestId('matches').getByTestId('match-row');
      await expect(rows).toHaveCount(1);
      await expect(rows.first()).toContainText(movement.entry.number);
      await expect(page.getByTestId('unmatch')).toBeVisible();

      // The auditor (bank.read only) reads the statement and changes nothing (UC-TRE-011 E1, UC-TRE-009 E1, UC-TRE-013 E1).
      const auditor = await personPage(browser, USERS.auditor);
      await openStatement(auditor, statement.id);
      await expect(auditor.getByTestId('pending-lines').getByTestId('line')).toHaveCount(2);
      await expect(auditor.getByTestId('selection')).toHaveCount(0);
      await expect(auditor.getByTestId('match')).toHaveCount(0);
      await expect(auditor.getByTestId('import-more')).toHaveCount(0);
      await expect(auditor.getByTestId('close-statement')).toHaveCount(0);
      await expect(auditor.getByTestId('record-from-line')).toHaveCount(0);
      await auditor.context().close();
    } finally {
      await resetStatements(browser);
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-TRE-011 Match statement lines with book items', () => {
  test('TC-TRE-011-01 match on screen', async ({ page, browser }) => {
    const reference = lineReference('MAT');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [
        { amount: 500_000, reference },
        { amount: 123_400, reference: `${reference}B` }
      ]);
      const movement = await recordMovement(page, reference, { bankAccount: RECON_BANK, amount: 500_000 });
      await openStatement(page, statement.id);
      const lines = page.getByTestId('pending-lines').getByTestId('line');
      await expect(lines).toHaveCount(2);
      const item = page.getByTestId('pending-items').locator(`[data-testid="item"][data-entry="${movement.entry.number}"]`);

      // The totals differ by the cent: "Conciliar" stays off and says why (UC-TRE-011 E7).
      await lines
        .filter({ hasText: `${reference}B` })
        .getByRole('checkbox')
        .check();
      await item.getByRole('checkbox').check();
      await expect(page.getByTestId('match').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('selection-problem')).toHaveText('Los totales deben ser iguales al centavo.');
      await lines
        .filter({ hasText: `${reference}B` })
        .getByRole('checkbox')
        .uncheck();
      await page.locator(`[data-testid="line"][data-reference="${reference}"]`).getByRole('checkbox').check();
      await expect(page.getByTestId('selection-difference')).toHaveText('Q 0.00');
      await expect(page.getByTestId('match').getByRole('button')).toBeEnabled();
      await page.getByTestId('match').click();

      await expect(page.getByText('Se conciliaron 2 líneas y partidas.')).toBeVisible();
      await expect(lines).toHaveCount(1);
      await expect(item).toHaveCount(0);
      await expect(page.getByTestId('figure-lines')).toContainText('2 líneas, 1 pendientes');
      await page.getByTestId('tab-conciliadas').click();
      await expect(page.getByTestId('matches').getByTestId('match-row')).toHaveCount(1);
      await expect(page.getByTestId('matches')).toContainText(movement.entry.number);
    } finally {
      await resetStatements(browser);
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-TRE-012 Record a bank movement from a statement line', () => {
  test('TC-TRE-012-01 record a fee on screen', async ({ page, browser }) => {
    const reference = lineReference('FEE');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [{ amount: -4_500, reference, description: 'COMISION MANEJO DE CUENTA' }]);
      await openStatement(page, statement.id);
      const line = page.locator(`[data-testid="line"][data-reference="${reference}"]`);
      await line.getByTestId('record-from-line').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Registrar movimiento desde la línea del banco' })).toBeVisible();
      await expect(dialog.getByTestId('movement-line')).toContainText('Q -45.00');
      await expect(dialog.getByRole('combobox', { name: 'Tipo' })).toContainText('Nota de débito bancaria');
      await expect(dialog.getByLabel('Referencia')).toHaveValue(reference);
      await expect(dialog.getByLabel('Concepto')).toHaveValue('COMISION MANEJO DE CUENTA');
      await dialog.getByRole('combobox', { name: 'Cuenta contrapartida' }).fill('613010102');
      await page.getByRole('option').filter({ hasText: '613010102' }).click();
      await dialog.getByTestId('save-movement').click();

      await expect(page.getByText(/Se registró el movimiento EG-\d{4}-\d+ y se concilió con la línea\./)).toBeVisible();
      await expect(line).toHaveCount(0);
      await page.getByTestId('tab-conciliadas').click();
      await expect(page).toHaveURL(/vista=conciliadas/);
      await expect(page.locator(`[data-testid="match-line"][data-reference="${reference}"]`)).toHaveCount(1);

      // The movement is a bank movement like any other (UC-TRE-005).
      await page.goto('/tesoreria/movimientos');
      const row = page.getByTestId('movements').locator(`tbody tr[data-reference="${reference}"]`);
      await expect(row).toHaveCount(1);
      await expect(row).toContainText('Nota de débito bancaria');
      await expect(row.getByTestId('amount-out')).toHaveText('45.00');
    } finally {
      await resetStatements(browser);
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-TRE-013 Close a month and UC-TRE-014 its report', () => {
  test('TC-TRE-013-01 close on screen', async ({ page, browser }) => {
    const reference = lineReference('CLS');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [{ amount: 250_000, reference }]);
      const movement = await recordMovement(page, reference, { bankAccount: RECON_BANK, amount: 250_000 });
      await match(
        page,
        statement.id,
        [(await lineByReference(page, statement.id, reference)).id],
        [await bookItem(page, statement.id, movement.entry.number)]
      );
      await openStatement(page, statement.id);
      await page.getByTestId('close-statement').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByTestId('close-computed')).toHaveText('Q 2,500.00');
      // The balance proposed is the opening plus the lines (no running balance in the lines); both checks hold.
      await expect(dialog.getByLabel('Saldo final según el banco')).toHaveValue('2,500.00');
      await expect(dialog.getByTestId('close-lines-ok')).toBeVisible();
      await expect(dialog.getByTestId('close-book-ok')).toBeVisible();
      await dialog.getByLabel('Saldo final según el banco').fill('2,400.00');
      await expect(dialog.getByTestId('close-lines-difference')).toContainText('Q -100.00');
      await dialog.getByLabel('Saldo final según el banco').fill('2,500.00');
      await dialog.getByTestId('confirm-close').click();

      await expect(page.getByText(/Se cerró la conciliación de .* de \d{4}\./)).toBeVisible();
      await expect(page.getByTestId('statement-status')).toHaveText('Conciliado');
      await expect(page.getByTestId('closed-note')).toBeVisible();
      await expect(page.getByTestId('figure-final')).toContainText('Q 2,500.00');
      await expect(page.getByTestId('close-statement')).toHaveCount(0);
      await expect(page.getByTestId('import-more')).toHaveCount(0);
      await expect(page.getByTestId('match')).toHaveCount(0);
    } finally {
      await resetStatements(browser);
      await voidAsFinance(browser, reference);
    }
  });

  test('TC-TRE-014-01 report on screen', async ({ page, browser }) => {
    const reference = lineReference('REP');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      // One deposit matched, one fee the books lack: the fee is the bank's debit not in the books.
      const statement = await importLines(page, [
        { amount: 260_000, reference },
        { amount: -1_500, reference: `${reference}F`, description: 'COMISION' }
      ]);
      const movement = await recordMovement(page, reference, { bankAccount: RECON_BANK, amount: 260_000 });
      await match(
        page,
        statement.id,
        [(await lineByReference(page, statement.id, reference)).id],
        [await bookItem(page, statement.id, movement.entry.number)]
      );
      await closeStatement(page, statement.id);
      await page.addInitScript(() => {
        (window as unknown as { printed: number }).printed = 0;
        window.print = () => {
          (window as unknown as { printed: number }).printed++;
        };
      });
      await openStatement(page, statement.id);
      await page.getByTestId('open-report').click();
      await expect(page.getByRole('heading', { name: 'Estado de conciliación bancaria', level: 1 })).toBeVisible();
      const report = page.getByTestId('reconciliation-report');
      await expect(report.getByTestId('report-bank-balance')).toHaveText(money(260_000 - 1_500));
      await expect(report.getByTestId('report-book-balance')).toBeVisible();
      for (const group of [
        'DEPOSITOS_EN_TRANSITO',
        'CHEQUES_EN_CIRCULACION',
        'CREDITOS_BANCO_NO_REGISTRADOS',
        'DEBITOS_BANCO_NO_REGISTRADOS'
      ]) {
        await expect(report.getByTestId(`group-${group}`)).toBeVisible();
      }
      await expect(report.getByTestId('group-DEBITOS_BANCO_NO_REGISTRADOS')).toContainText('COMISION');
      await expect(report.getByTestId('group-DEBITOS_BANCO_NO_REGISTRADOS')).toContainText('15.00');
      await expect(page.getByTestId('report-draft')).toHaveCount(0);

      await page.getByTestId('print').getByRole('button').click();
      await expect.poll(() => page.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(1);
      await page.emulateMedia({ media: 'print' });
      await expect(page.getByTestId('print-head')).toContainText('Empresa Demo, S.A.');
      await expect(page.getByTestId('print-head')).toContainText('Estado de conciliación bancaria');
      await expect(page.getByTestId('print-head')).toContainText(RECON_BANK);
      await expect(page.getByTestId('csv')).toBeHidden();
      await expect(page.getByTestId('report-account')).toBeHidden();
    } finally {
      await resetStatements(browser);
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-TRE-022 Suggest matches', () => {
  test('TC-TRE-022-01 suggestions on screen', async ({ page, browser }) => {
    const reference = lineReference('SUG');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [{ amount: 432_100, reference }]);
      await recordMovement(page, reference, { bankAccount: RECON_BANK, amount: 432_100 });
      await openStatement(page, statement.id);
      await page.getByTestId('suggest').click();
      const pair = page.getByTestId('suggestions').locator(`[data-testid="suggestion"]`).filter({ hasText: reference });
      await expect(pair).toHaveCount(1);
      await expect(pair).toContainText('Misma referencia');
      await pair.getByTestId('confirm-suggestion').click();
      await expect(page.getByText('Se confirmó la sugerencia.')).toBeVisible();
      await expect(page.locator(`[data-testid="line"][data-reference="${reference}"]`)).toHaveCount(0);
      await page.getByTestId('tab-conciliadas').click();
      await expect(page).toHaveURL(/vista=conciliadas/);
      await expect(page.locator(`[data-testid="match-line"][data-reference="${reference}"]`)).toHaveCount(1);
    } finally {
      await resetStatements(browser);
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-TRE-023 Remove a match', () => {
  test('TC-TRE-023-01 remove on screen', async ({ page, browser }) => {
    const reference = lineReference('UNM');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [{ amount: 271_800, reference }]);
      const movement = await recordMovement(page, reference, { bankAccount: RECON_BANK, amount: 271_800 });
      await match(
        page,
        statement.id,
        [(await lineByReference(page, statement.id, reference)).id],
        [await bookItem(page, statement.id, movement.entry.number)]
      );
      await openStatement(page, statement.id, 'conciliadas');
      await page.getByTestId('matches').getByTestId('unmatch').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: '¿Desconciliar?' })).toBeVisible();
      await expect(dialog).toContainText('1 línea(s) y 1 partida(s) por Q 2,718.00 vuelven a quedar pendientes.');
      await dialog.getByLabel('Motivo').fill('Conciliada por error');
      await dialog.getByRole('button', { name: 'Desconciliar' }).click();
      await expect(page.getByText('Se deshizo la conciliación.')).toBeVisible();
      await expect(page.getByTestId('matches')).toHaveCount(0);
      await page.getByTestId('tab-pendientes').click();
      await expect(page.locator(`[data-testid="line"][data-reference="${reference}"]`)).toHaveCount(1);
      await expect(page.locator(`[data-testid="item"][data-entry="${movement.entry.number}"]`)).toHaveCount(1);
    } finally {
      await resetStatements(browser);
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-TRE-024 Reopen a reconciliation', () => {
  test('TC-TRE-024-01 reopen on screen', async ({ page, browser }) => {
    const reference = lineReference('REO');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [{ amount: 98_700, reference }]);
      await closeStatement(page, statement.id);
      // The treasurer closed it and holds no bank.approve: no "Reabrir conciliación".
      await openStatement(page, statement.id);
      await expect(page.getByTestId('statement-status')).toHaveText('Conciliado');
      await expect(page.getByTestId('reopen-statement')).toHaveCount(0);

      const admin = await personPage(browser, USERS.admin);
      await openStatement(admin, statement.id);
      await admin.getByTestId('reopen-statement').click();
      const dialog = admin.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: /¿Reabrir la conciliación de .*\?/ })).toBeVisible();
      await dialog.getByLabel('Motivo').fill('Falta registrar una comisión');
      await dialog.getByRole('button', { name: 'Reabrir' }).click();
      await expect(admin.getByText(/Se reabrió la conciliación de/)).toBeVisible();
      await expect(admin.getByTestId('statement-status')).toHaveText('Abierto');
      await expect(admin.getByTestId('reopenings')).toContainText('Reaperturas (1)');
      expect((await statementOf(admin, statement.id)).status).toBe('ABIERTO');
      await admin.context().close();
    } finally {
      await resetStatements(browser);
    }
  });
});

test.describe('UC-TRE-025 Discard statement lines', () => {
  test('TC-TRE-025-01 discard on screen', async ({ page, browser }) => {
    const reference = lineReference('DSC');
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const statement = await importLines(page, [
        { amount: 11_100, reference: `${reference}A` },
        { amount: -22_200, reference: `${reference}B` },
        { amount: 33_300, reference: `${reference}C` }
      ]);
      await openStatement(page, statement.id);
      await page.locator(`[data-testid="line"][data-reference="${reference}A"]`).getByRole('checkbox').check();
      await page.locator(`[data-testid="line"][data-reference="${reference}B"]`).getByRole('checkbox').check();
      await page.getByTestId('discard-lines').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: '¿Descartar 2 línea(s)?' })).toBeVisible();
      await expect(dialog).toContainText('por Q -111.00');
      await dialog.getByLabel('Motivo').fill('Digitadas por error');
      await dialog.getByRole('button', { name: 'Descartar' }).click();
      await expect(page.getByText('Se descartaron 2 línea(s).')).toBeVisible();
      await expect(page.getByTestId('pending-lines').getByTestId('line')).toHaveCount(1);
      await expect(page.getByTestId('figure-lines')).toContainText(`Q ${money(33_300)}`);
      await page.getByTestId('tab-descartadas').click();
      const discarded = page.getByTestId('discarded-lines').getByTestId('discarded-line');
      await expect(discarded).toHaveCount(2);
      await expect(discarded.first()).toContainText('Digitadas por error');
    } finally {
      await resetStatements(browser);
    }
  });
});
