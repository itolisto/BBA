import { expect, test } from '@playwright/test';
import {
  BAC,
  BI,
  IN_TRANSIT,
  bankAccountByName,
  freshReference,
  recordMovement,
  voidAsFinance,
  voidMovements
} from './support/bank-movements';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// The movements are recorded on the first company's two seeded bank accounts, dated today, each with a reference of its own run.
// A movement is never deleted (BR-TRE-006): each spec voids what it recorded in `finally`, as the finance manager (as the
// administrator when the finance manager recorded it: its author cannot void it, BR-APR-007), which reverses its entry
// (support/bank-movements.ts).

test.describe('UC-TRE-005 and UC-TRE-006 Bank movements and their page', () => {
  test('TC-TRE-005-01 list on screen', async ({ page, browser }) => {
    const reference = freshReference('E2E-L');
    await signIn(page, USERS.treasury);
    try {
      const movement = await recordMovement(page, reference);
      const account = await bankAccountByName(page, BI);
      await openMenuEntry(page, 'bank-movements');
      await expect(page.getByRole('heading', { name: 'Movimientos bancarios', level: 1 })).toBeVisible();

      await page.getByRole('combobox', { name: 'Cuenta bancaria' }).click();
      await page.getByRole('option', { name: BI }).click();
      await expect(page).toHaveURL(new RegExp(`cuenta=${account.id}`));
      const row = page.getByTestId('movements').locator(`tbody tr[data-reference="${reference}"]`);
      await expect(row).toHaveCount(1);
      await expect(row.getByTestId('amount-in')).toHaveText('5,000.00');
      await expect(row.getByTestId('amount-out')).toHaveText('');
      await expect(row.getByTestId('movement-entry')).toHaveText(movement.entry.number);
      await expect(row.getByTestId('movement-entry')).toHaveText(/^\s*IN-/);
      await expect(row.getByTestId('movement-status')).toHaveText('Registrado');

      await row.getByTestId('movement-link').click();
      await expect(page).toHaveURL(new RegExp(`/tesoreria/movimientos/${movement.id}`));
      await expect(page.getByRole('heading', { name: `Depósito ${reference}`, level: 1 })).toBeVisible();
      // The treasurer does not read the journal: the entry's number is shown without a link (UC-TRE-006).
      await expect(page.getByTestId('entry-number')).toHaveText(movement.entry.number);
      await expect(page.getByTestId('entry-link')).toHaveCount(0);
    } finally {
      await voidAsFinance(browser, reference);
    }
  });

  test('TC-TRE-006-01 page on screen', async ({ page, browser }) => {
    const reference = freshReference('E2E-T');
    await signIn(page, USERS.finance);
    try {
      const movement = await recordMovement(page, reference, { kind: 'TRANSFERENCIA', amount: 125000 });
      const destination = await bankAccountByName(page, BAC);
      await page.goto('/tesoreria/movimientos');
      const row = page.getByTestId('movements').locator(`tbody tr[data-reference="${reference}"]`);
      // A transfer leaves its sending account: "Salida", and "Entrada" on the list of its receiving account (UC-TRE-005 step 5).
      await expect(row.getByTestId('amount-out')).toHaveText('1,250.00');
      await page.goto(`/tesoreria/movimientos?cuenta=${destination.id}`);
      await expect(row.getByTestId('amount-in')).toHaveText('1,250.00');
      await expect(row.getByTestId('amount-out')).toHaveText('');

      await row.getByTestId('movement-link').click();
      await expect(page.getByRole('heading', { name: `Transferencia entre cuentas propias ${reference}`, level: 1 })).toBeVisible();
      const data = page.getByTestId('movement-data');
      await expect(data).toContainText('Transferencia entre cuentas propias');
      await expect(data).toContainText(BI);
      await expect(data).toContainText(BAC);
      await expect(data).toContainText('1,250.00');
      await expect(data).toContainText(reference);
      const link = page.getByTestId('entry-link');
      await expect(link).toHaveText(movement.entry.number);
      await expect(link).toHaveText(/^TB-/);

      await link.click();
      await expect(page).toHaveURL(new RegExp(`/contabilidad/partidas/${movement.entry.id}`));
      await expect(page.getByRole('heading', { name: movement.entry.number, level: 1 })).toBeVisible();
    } finally {
      // The finance manager recorded it and cannot void it (BR-APR-007): the administrator does.
      await voidMovements(await personPage(browser, USERS.admin), reference);
    }
  });
});

test.describe('UC-TRE-007 Record a bank movement', () => {
  test('TC-TRE-007-01 record on screen', async ({ page, browser }) => {
    const reference = freshReference('E2E-R');
    await signIn(page, USERS.treasury);
    try {
      const account = await bankAccountByName(page, BI);
      await page.goto(`/tesoreria/cuentas-bancarias/${account.id}`);
      await page.getByTestId('record-movement').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('combobox', { name: 'Cuenta bancaria' })).toContainText(BI);
      await expect(dialog.getByRole('combobox', { name: 'Tipo' })).toContainText('Depósito');
      await dialog.getByLabel('Monto').fill('5000');
      await dialog.getByLabel('Referencia').fill(reference);
      await dialog.getByLabel('Concepto').fill('Depósito de efectivo e2e');
      await dialog.getByRole('combobox', { name: 'Cuenta contrapartida' }).fill(IN_TRANSIT);
      await page.getByRole('option').filter({ hasText: IN_TRANSIT }).click();
      await dialog.getByTestId('save-movement').click();

      await expect(page.getByText(/Se registró el movimiento IN-\d{4}-\d+\./)).toBeVisible();
      await expect(page.getByRole('heading', { name: `Depósito ${reference}`, level: 1 })).toBeVisible();
      await expect(page.getByTestId('movement-status')).toHaveText('Registrado');
      await expect(page.getByTestId('movement-data')).toContainText('5,000.00');
      await expect(page.getByTestId('movement-data')).toContainText(IN_TRANSIT);

      // The movement shows on the bank account's page (UC-TRE-002).
      await page.goto(`/tesoreria/cuentas-bancarias/${account.id}`);
      await expect(page.getByTestId('account-movements').locator(`tbody tr[data-reference="${reference}"]`)).toHaveCount(1);
    } finally {
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-TRE-008 Void a bank movement', () => {
  test('TC-TRE-008-01 void on screen', async ({ page, browser }) => {
    const reference = freshReference('E2E-V');
    await signIn(page, USERS.treasury);
    try {
      const movement = await recordMovement(page, reference);
      // The treasurer, who recorded it, sees no "Anular movimiento" (BR-TRE-006, UC-TRE-008 E1).
      await page.goto(`/tesoreria/movimientos/${movement.id}`);
      await expect(page.getByTestId('movement-status')).toHaveText('Registrado');
      await expect(page.getByTestId('void-movement')).toHaveCount(0);

      const finance = await personPage(browser, USERS.finance);
      await finance.goto(`/tesoreria/movimientos/${movement.id}`);
      await finance.getByTestId('void-movement').click();
      const dialog = finance.locator('mat-dialog-container');
      await expect(dialog).toContainText(movement.entry.number);
      const confirm = dialog.getByRole('button', { name: 'Anular' });
      await expect(confirm).toBeDisabled();
      await dialog.getByLabel('Motivo de la anulación').fill('Se registró en la cuenta equivocada');
      await confirm.click();

      await expect(finance.getByText('Se anuló el movimiento.')).toBeVisible();
      await expect(finance.getByTestId('movement-status')).toHaveText('Anulado');
      await expect(finance.getByTestId('void-data')).toContainText('Se registró en la cuenta equivocada');
      await expect(finance.getByTestId('reversal-link')).toHaveText(/^RV-\d{4}-\d+$/);
      await expect(finance.getByTestId('void-movement')).toHaveCount(0);

      await finance.goto('/tesoreria/movimientos?estado=ANULADO');
      const row = finance.getByTestId('movements').locator(`tbody tr[data-reference="${reference}"]`);
      await expect(row.getByTestId('movement-status')).toHaveText('Anulado');
      await finance.context().close();
    } finally {
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-JRN-003 A module’s entry', () => {
  test('TC-JRN-003-08 a module’s entry on screen', async ({ page, browser }) => {
    const reference = freshReference('E2E-J');
    await signIn(page, USERS.finance);
    try {
      const movement = await recordMovement(page, reference);
      await page.goto(`/tesoreria/movimientos/${movement.id}`);
      await page.getByTestId('entry-link').click();

      await expect(page.getByRole('heading', { name: movement.entry.number, level: 1 })).toBeVisible();
      await expect(page.getByTestId('entry-document')).toContainText('Movimiento bancario');
      // The finance manager holds journal.void, yet the entry is voided only from its document (BR-JRN-014).
      await expect(page.getByRole('button', { name: 'Anular partida' })).toHaveCount(0);

      await page.getByTestId('document-link').click();
      await expect(page).toHaveURL(new RegExp(`/tesoreria/movimientos/${movement.id}`));
      await expect(page.getByRole('heading', { name: `Depósito ${reference}`, level: 1 })).toBeVisible();
      // The finance manager recorded it: "Anular movimiento" is disabled with the reason (BR-APR-007, UC-TRE-008 E8).
      await expect(page.getByTestId('void-movement').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('void-barred')).toContainText('Usted registró este movimiento: debe anularlo otra persona.');
    } finally {
      // Whoever recorded the movement cannot void it (BR-APR-007): the administrator does.
      await voidMovements(await personPage(browser, USERS.admin), reference);
    }
  });
});
