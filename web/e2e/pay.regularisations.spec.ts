import { type Page, expect, test } from '@playwright/test';
import { accountByCode, headers } from './support/api';
import { openMenuEntry } from './support/menu';
import { SUPPLIER, branchId, confirmDialog, pick, supplierId, todayGT } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { EXPENSE_ACCOUNT } from './support/supplier-invoices';
import { personPage } from './support/suppliers';

// Slice 14d-2, the screens (UC-PAY-054..059, BR-PAY-051, BR-PAY-052). The accountant (contador@, `supplier_regularisation.request`)
// requests the notes of the seeded supplier "Distribuidora La Económica" on the expense account 612010109, of the branch "ASTRA Zona
// 12"; the finance manager (finanzas@, approve and void, never the requester, BR-APR-002, BR-APR-007) decides them. A posted note
// stays on the books, so `finally` voids every note the test posted and rejects every one left pending.

interface NoteJson {
  id: string;
  number: string;
  version: number;
  status: 'PENDIENTE_APROBACION' | 'CONTABILIZADA' | 'RECHAZADA' | 'ANULADA';
  open: number;
  held: number;
}

/** Records a note through the API as [page]'s user (the accountant), dated today. */
async function requestNote(page: Page, kind: 'CARGO' | 'ABONO', amount: number): Promise<NoteJson> {
  const account = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');
  const answer = await page.request.post('/api/v1/supplier-regularisations', {
    data: {
      supplierId: await supplierId(page),
      kind,
      noteDate: todayGT(),
      branchId: await branchId(page),
      accountId: account.id,
      amount,
      reason: 'Regularización de la prueba e2e'
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`requesting a note answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as NoteJson;
}

async function noteOf(page: Page, id: string): Promise<NoteJson> {
  return (await (await page.request.get(`/api/v1/supplier-regularisations/${id}`)).json()) as NoteJson;
}

/** Leaves the notes closed as [finance]: a pending one rejected, a posted one voided (a payment holding it is voided first by the test). */
async function finishNotes(finance: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    const note = await noteOf(finance, id);
    const action = note.status === 'PENDIENTE_APROBACION' ? 'reject' : note.status === 'CONTABILIZADA' ? 'void' : null;
    if (!action) continue;
    const answer = await finance.request.post(`/api/v1/supplier-regularisations/${id}/${action}`, {
      data: { reason: 'Limpieza de la prueba e2e' },
      headers: await headers(finance, { 'If-Match': `"${note.version}"` })
    });
    if (!answer.ok()) throw new Error(`${action} of ${note.number} answered ${answer.status()}: ${await answer.text()}`);
  }
}

const status = (page: Page) => page.getByTestId('regularisation-status');

test.describe('UC-PAY-054 Request a supplier regularisation note', () => {
  test('TC-PAY-054-04 request a note on screen and find it on "Regularizaciones"', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      await openMenuEntry(page, 'supplier-regularisations');
      await expect(page.getByRole('heading', { name: 'Regularizaciones', level: 1 })).toBeVisible();
      await page.getByTestId('new-regularisation').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: 'Nueva regularización' })).toBeVisible();
      await dialog.getByText('Cargo', { exact: true }).click();
      await pick(page, dialog, 'Proveedor', SUPPLIER);
      await pick(page, dialog, 'Sucursal', 'ASTRA Zona 12');
      await pick(page, dialog, 'Cuenta', EXPENSE_ACCOUNT);
      await dialog.getByTestId('regularisation-amount').getByRole('textbox').fill('250.00');
      await dialog.getByTestId('regularisation-reason').getByRole('textbox').fill('Saldo a favor de la empresa (e2e)');
      await dialog.getByTestId('regularisation-save').click();

      await expect(page.getByText(/Se registró la regularización REG-\d{4}-\d{6}/)).toBeVisible();
      await expect(page).toHaveURL(/\/compras\/regularizaciones\/[0-9a-f-]{36}$/);
      id = page.url().split('/').pop()!;
      const note = await noteOf(page, id);
      await expect(page.getByRole('heading', { level: 1 })).toHaveText(note.number);
      await expect(status(page)).toHaveText('Pendiente de aprobación');
      await expect(page.getByTestId('regularisation-amount')).toHaveText('Q 250.00');
      await expect(page.getByTestId('no-entry')).toBeVisible();
      // The accountant holds no `supplier_regularisation.approve`: the decision is not offered to it.
      await expect(page.getByTestId('approve')).toHaveCount(0);

      await page.goto('/compras/regularizaciones?estado=todos');
      const row = page.getByTestId('regularisations').locator(`tr[data-number="${note.number}"]`);
      await expect(row.getByTestId('regularisation-status')).toHaveText('Pendiente de aprobación');
      await expect(row.getByTestId('regularisation-amount')).toHaveText('250.00');
    } finally {
      await finishNotes(finance, [id]);
    }
  });
});

test.describe('UC-PAY-055 Approve a regularisation note', () => {
  test('TC-PAY-055-02 approve a note on screen: it posts its entry and leaves its amount open', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let id: string | null = null;
    try {
      const note = await requestNote(accountant, 'CARGO', 30_000);
      id = note.id;
      await page.goto('/compras/regularizaciones');
      // A user who approves lands on the notes waiting for approval.
      await expect(page.getByTestId('regularisations').locator(`tr[data-number="${note.number}"]`)).toBeVisible();
      await page.goto(`/compras/regularizaciones/${note.id}`);
      await expect(status(page)).toHaveText('Pendiente de aprobación');
      await page.getByTestId('approve').click();
      await confirmDialog(page, 'Aprobar');
      await expect(page.getByText(/Se aprobó y contabilizó la regularización/)).toBeVisible();
      await expect(status(page)).toHaveText('Contabilizada');
      await expect(page.getByTestId('entry-link')).toBeVisible();
      await expect(page.getByTestId('regularisation-open')).toHaveText('Q 300.00');
      await expect(page.getByTestId('regularisation-held')).toHaveText('Q 0.00');
    } finally {
      await finishNotes(page, [id]);
    }
  });
});

test.describe('UC-PAY-056 Reject a regularisation note', () => {
  test('TC-PAY-056-03 reject a note on screen with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let id: string | null = null;
    try {
      const note = await requestNote(accountant, 'ABONO', 12_000);
      id = note.id;
      await page.goto(`/compras/regularizaciones/${note.id}`);
      await page.getByTestId('reject').click();
      await confirmDialog(page, 'Rechazar', 'No corresponde al proveedor (e2e).');
      await expect(page.getByText('Se rechazó la regularización.')).toBeVisible();
      await expect(status(page)).toHaveText('Rechazada');
      await expect(page.getByTestId('rejection')).toContainText('No corresponde al proveedor (e2e).');
      await expect(page.getByTestId('regularisation-actions')).toHaveCount(0);
    } finally {
      await finishNotes(page, [id]);
    }
  });
});

test.describe('UC-PAY-059 Void a regularisation note', () => {
  test('TC-PAY-059-02 void a posted note on screen: its requester cannot, another person can', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let id: string | null = null;
    try {
      const note = await requestNote(accountant, 'CARGO', 18_000);
      id = note.id;
      // Approved by the finance manager through the API, then voided on screen by the same person (not the requester).
      const approved = await page.request.post(`/api/v1/supplier-regularisations/${note.id}/approve`, {
        headers: await headers(page, { 'If-Match': `"${note.version}"` })
      });
      expect(approved.ok()).toBe(true);
      await page.goto(`/compras/regularizaciones/${note.id}`);
      await expect(status(page)).toHaveText('Contabilizada');
      await page.getByTestId('void-regularisation').click();
      await confirmDialog(page, 'Anular', 'Registrada por error (e2e).');
      await expect(page.getByText('Se anuló la regularización.')).toBeVisible();
      await expect(status(page)).toHaveText('Anulada');
      await expect(page.getByTestId('voided-note')).toContainText('Registrada por error (e2e).');
      await expect(page.getByTestId('reversal-link')).toBeVisible();

      // Another posted note: the requester's own page offers no void (it holds no `supplier_regularisation.void`; BR-APR-007 stands).
      const other = await requestNote(accountant, 'CARGO', 5_000);
      const second = await page.request.post(`/api/v1/supplier-regularisations/${other.id}/approve`, {
        headers: await headers(page, { 'If-Match': `"${other.version}"` })
      });
      expect(second.ok()).toBe(true);
      await accountant.goto(`/compras/regularizaciones/${other.id}`);
      await expect(accountant.getByTestId('void-regularisation')).toHaveCount(0);
      await finishNotes(page, [other.id]);
    } finally {
      await finishNotes(page, [id]);
    }
  });
});

test.describe('UC-PAY-057 List the regularisation notes', () => {
  test('TC-PAY-057-03 the list filters by kind and by status', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    const ids: string[] = [];
    try {
      const cargo = await requestNote(accountant, 'CARGO', 11_100);
      const abono = await requestNote(accountant, 'ABONO', 22_200);
      ids.push(cargo.id, abono.id);
      await page.goto('/compras/regularizaciones?estado=todos&tipo=CARGO');
      const table = page.getByTestId('regularisations');
      await expect(table.locator(`tr[data-number="${cargo.number}"]`)).toBeVisible();
      await expect(table.locator(`tr[data-number="${abono.number}"]`)).toHaveCount(0);
      await page.goto('/compras/regularizaciones?estado=PENDIENTE_APROBACION&tipo=ABONO');
      await expect(table.locator(`tr[data-number="${abono.number}"]`)).toBeVisible();
      await page.goto('/compras/regularizaciones?estado=CONTABILIZADA&tipo=ABONO');
      await expect(table.locator(`tr[data-number="${abono.number}"]`)).toHaveCount(0);
    } finally {
      await finishNotes(page, ids);
    }
  });
});

test.describe('UC-PAY-008 Prepare a supplier payment', () => {
  test('TC-PAY-008-54 a payment offsets a posted CARGO note on screen', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const note = await requestNote(accountant, 'CARGO', 7_000);
      id = note.id;
      const approved = await finance.request.post(`/api/v1/supplier-regularisations/${note.id}/approve`, {
        headers: await headers(finance, { 'If-Match': `"${note.version}"` })
      });
      expect(approved.ok()).toBe(true);
      await page.goto('/compras/pagos/nuevo');
      await pick(page, page, 'Proveedor', SUPPLIER);
      // The panel offers the posted note with its open amount; the offset needs an invoice line, so without one the form refuses.
      await expect(page.getByTestId('payment-notes')).toBeVisible();
      await page.getByTestId('note-pick').first().click();
      await expect(page.getByTestId('note-amount').getByRole('textbox')).toHaveValue('70.00');
    } finally {
      await finishNotes(finance, [id]);
    }
  });
});
