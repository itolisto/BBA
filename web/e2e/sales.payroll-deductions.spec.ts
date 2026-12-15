import { type Page, expect, test } from '@playwright/test';
import { menuIds, openMenuEntry } from './support/menu';
import { confirmDialog } from './support/purchase-orders';
import { USERS } from './support/session';
import { freeMatrix, matrixOf, submitVersion } from './support/store-credit';
import { personPage } from './support/suppliers';

// V270 build, slice A1: "Descuentos por planilla", its tab "Matriz general de cuotas" (UC-CLI-026..033). The company has one matrix
// version in the works at a time (BR-CLI-020), so the specs run one after the other, each frees the company before it starts and in
// `finally` (a version in approval is rejected by `finanzas@`, a draft discarded), and nothing else in the suite reads the matrix. An
// approved version is never undone: TC-CLI-030-01 leaves its version in force on the e2e stack, which only this file reads.

test.describe.configure({ mode: 'serial' });

/** The tab "Matriz general de cuotas", from the menu entry. */
async function openMatrixTab(page: Page): Promise<void> {
  await openMenuEntry(page, 'payroll-deductions');
  await expect(page.getByRole('heading', { name: 'Descuentos por planilla', level: 1 })).toBeVisible();
  await page.getByTestId('tab-matriz').click();
  await expect(page).toHaveURL(/vista=matriz/);
}

test('TC-CLI-029-01 prepare and submit on screen', async ({ browser }) => {
  await freeMatrix(browser);
  const commercial = await personPage(browser, USERS.commercial);
  try {
    expect(await menuIds(commercial)).toContain('payroll-deductions');
    await openMatrixTab(commercial);

    // "Nueva versión" creates the draft, its ranges a copy of the version in force or V270's example.
    await commercial.getByTestId('new-matrix').getByRole('button').click();
    await confirmDialog(commercial, 'Crear versión');
    await expect(commercial.getByTestId('matrix-status')).toHaveText('Borrador');
    const id = new URL(commercial.url()).searchParams.get('version');
    expect(id).toBeTruthy();
    const before = await matrixOf(commercial, id!);
    const rows = commercial.getByTestId('range-row');
    await expect(rows).toHaveCount(before.ranges!.length);

    // "Agregar rango": a ceiling above the last one and the two counts; "Desde" follows from the previous ceiling.
    const last = before.ranges![before.ranges!.length - 1];
    await commercial.getByTestId('add-range').getByRole('button').click();
    await expect(rows).toHaveCount(last.rowNo + 1);
    const added = rows.last();
    const ceiling = last.ceiling + 100_000;
    await added
      .getByTestId('range-ceiling')
      .getByRole('textbox')
      .fill(`${ceiling / 100}.00`);
    await added.getByTestId('range-first').getByRole('textbox').fill('6');
    await added.getByTestId('range-second').getByRole('textbox').fill('3');
    await expect(added.getByTestId('range-since')).toContainText(
      ((last.ceiling + 1) / 100).toLocaleString('en-US', { minimumFractionDigits: 2 })
    );

    // "Guardar": the draft is saved with its ranges, and "Enviar a aprobación" is open only once nothing is unsaved.
    await expect(commercial.getByTestId('submit-matrix').getByRole('button')).toBeDisabled();
    await commercial.getByTestId('save-matrix').getByRole('button').click();
    await expect(commercial.getByTestId('unsaved')).toHaveCount(0);
    await expect(commercial.getByTestId('submit-matrix').getByRole('button')).toBeEnabled();
    const saved = await matrixOf(commercial, id!);
    expect(saved.ranges).toHaveLength(last.rowNo + 1);
    expect(saved.ranges![last.rowNo]).toMatchObject({ ceiling, firstPurchase: 6, secondPurchase: 3 });

    // "Enviar a aprobación": the version is "En aprobación" with its round, and its ranges are no longer editable.
    await commercial.getByTestId('submit-matrix').getByRole('button').click();
    await confirmDialog(commercial, 'Enviar a aprobación');
    await expect(commercial.getByTestId('matrix-status')).toHaveText('En aprobación');
    await expect(commercial.getByTestId('matrix-rounds')).toContainText('Ronda 1');
    await expect(commercial.getByTestId('matrix-ranges').getByRole('textbox')).toHaveCount(0);
    await expect(commercial.getByTestId('add-range')).toHaveCount(0);
    await expect(commercial.getByTestId('save-matrix')).toHaveCount(0);
    // The commercial manager holds no `store_credit_matrix.approve`: no decision button.
    await expect(commercial.getByTestId('approve-matrix')).toHaveCount(0);
  } finally {
    await commercial.context().close();
    await freeMatrix(browser);
  }
});

test('TC-CLI-030-01 another user approves on screen', async ({ browser }) => {
  await freeMatrix(browser);
  // `admin@` holds both `store_credit_matrix.prepare` and `.approve`: the spec prepares and submits as it, through the API, so it
  // sees the decision barred (BR-APR-002); `comercial@` holds no `.approve` and sees no button; `finanzas@` approves.
  const admin = await personPage(browser, USERS.admin);
  const commercial = await personPage(browser, USERS.commercial);
  const finance = await personPage(browser, USERS.finance);
  try {
    const version = await submitVersion(admin);
    const path = `/ventas/descuentos-por-planilla?vista=matriz&version=${version.id}`;

    await admin.goto(path);
    await expect(admin.getByTestId('matrix-status')).toHaveText('En aprobación');
    await expect(admin.getByTestId('approve-matrix').getByRole('button')).toBeDisabled();
    await expect(admin.getByTestId('reject-matrix').getByRole('button')).toBeDisabled();
    await expect(admin.getByTestId('decision-barred')).toContainText('Usted envió esta versión');

    await commercial.goto(path);
    await expect(commercial.getByTestId('matrix-status')).toHaveText('En aprobación');
    await expect(commercial.getByTestId('approve-matrix')).toHaveCount(0);
    await expect(commercial.getByTestId('reject-matrix')).toHaveCount(0);

    await finance.goto(path);
    await expect(finance.getByTestId('approve-matrix').getByRole('button')).toBeEnabled();
    await finance.getByTestId('approve-matrix').getByRole('button').click();
    await confirmDialog(finance, 'Aprobar');
    await expect(finance.getByTestId('matrix-status')).toHaveText('Aprobada');
    await expect(finance.getByTestId('matrix-in-force')).toHaveText('Vigente');
    await expect(finance.getByTestId('matrix-rounds')).toContainText('Aprobada el');
    await expect(finance.getByTestId('matrix-pending')).toHaveCount(0);
  } finally {
    await admin.context().close();
    await commercial.context().close();
    await finance.context().close();
    await freeMatrix(browser);
  }
});
