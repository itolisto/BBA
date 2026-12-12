import { type Page, expect, test } from '@playwright/test';
import { headers, today } from './support/api';
import { openMenuEntry } from './support/menu';
import { confirmDialog, pick } from './support/purchase-orders';
import { CREDIT_CUSTOMER, customerByName, money } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 15c, the customers' debit and credit notes (UC-SAL-027..033). The accountant (contador@, CONTADOR: customer_note.create and
// customer_note.approve) requests; the finance manager (finanzas@, FIN_GER: customer_note.approve) approves or rejects; the
// administrator (admin@) voids an approved note, a person other than its requester and its approver (BR-APR-007). A cargo is charged
// to the seeded credit customer on the expense account 613010103 at the branch 0101; no seed is changed, and every note the specs
// leave is withdrawn, rejected or voided (a note is never deleted, it keeps its number). The abono's document picker is covered by the
// pure rules' specs and the api tests (TC-SAL-029-*); the fee of a returned cheque (UC-SAL-029 A1) needs a bank debit note and is
// covered by the api tests too.

const NOTES = '/api/v1/customer-notes';
const COUNTER_ACCOUNT = '613010103';
const BRANCH = '0101';

interface NoteJson {
  readonly id: string;
  readonly number: string;
  readonly status: 'PENDIENTE' | 'CONTABILIZADA' | 'RECHAZADA' | 'RETIRADA' | 'ANULADA';
  readonly version: number;
  readonly amount: number;
}

/** The id of a branch by its code, as the signed-in user reads it. */
async function branchOf(page: Page, code: string): Promise<string> {
  const answer = await page.request.get('/api/v1/dimensions/branches?active=true&size=200');
  const found = ((await answer.json()) as { items: { id: string; code: string }[] }).items.find((item) => item.code === code);
  if (!found) throw new Error(`branch ${code} not found`);
  return found.id;
}

async function counterAccountId(page: Page): Promise<string> {
  const answer = await page.request.get(`/api/v1/accounts?q=${COUNTER_ACCOUNT}&size=50`);
  const found = ((await answer.json()) as { items: { id: string; code: string }[] }).items.find((item) => item.code === COUNTER_ACCOUNT);
  if (!found) throw new Error(`account ${COUNTER_ACCOUNT} not found`);
  return found.id;
}

/** Requests a cargo of [amount] cents to the credit customer through the API (UC-SAL-029), as [page]'s user. */
async function requestCargo(page: Page, amount: number): Promise<NoteJson> {
  const customer = await customerByName(page, CREDIT_CUSTOMER);
  const answer = await page.request.post(NOTES, {
    data: {
      kind: 'CARGO',
      customerId: customer.id,
      noteDate: today(),
      branchId: await branchOf(page, BRANCH),
      amount,
      counterAccountId: await counterAccountId(page),
      reason: 'Gastos de cobranza de la prueba e2e'
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`requesting a customer note answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as NoteJson;
}

async function noteOf(page: Page, id: string): Promise<NoteJson> {
  return (await (await page.request.get(`${NOTES}/${id}`)).json()) as NoteJson;
}

/** Withdraws a pending note as its requester; any other state is left as it is (the cleanup of every spec). */
async function withdrawNotes(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    const note = await noteOf(page, id);
    if (note.status !== 'PENDIENTE') continue;
    const answer = await page.request.post(`${NOTES}/${id}/withdraw`, {
      headers: await headers(page, { 'If-Match': `"${note.version}"` })
    });
    if (!answer.ok()) throw new Error(`withdrawing ${note.number} answered ${answer.status()}: ${await answer.text()}`);
  }
}

test.describe('UC-SAL-027 List the customer notes', () => {
  test('TC-SAL-027-04 the list on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const auditor = await personPage(browser, USERS.auditor);
    let noteId: string | null = null;
    try {
      const note = await requestCargo(page, 12_300);
      noteId = note.id;

      await openMenuEntry(page, 'customer-notes');
      await expect(page.getByRole('heading', { name: 'Notas de cargo y abono', level: 1 })).toBeVisible();
      // The tray "Por aprobar" is the list with `?estado=PENDIENTE` (the control centre's link).
      await page.goto('/ventas/notas-de-cargo-y-abono?estado=PENDIENTE');
      const row = page.getByTestId('customer-notes').locator(`tbody tr[data-number="${note.number}"]`);
      await expect(row).toHaveCount(1);
      await expect(row.getByTestId('note-status')).toHaveText('Por aprobar');
      await expect(row.getByTestId('note-kind')).toHaveText('Nota de cargo');
      await expect(row.getByTestId('note-amount')).toHaveText(money(note.amount));
      await expect(row.getByTestId('note-customer')).toContainText(CREDIT_CUSTOMER);

      // Another state filters it out.
      await page.goto('/ventas/notas-de-cargo-y-abono?estado=CONTABILIZADA');
      await expect(page.getByTestId('customer-notes').locator(`tbody tr[data-number="${note.number}"]`)).toHaveCount(0);

      // The auditor reads the list (receipt.read) and is not offered "Nueva nota".
      await auditor.goto('/ventas/notas-de-cargo-y-abono?estado=PENDIENTE');
      await expect(auditor.getByTestId('customer-notes').locator(`tbody tr[data-number="${note.number}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('new-note')).toHaveCount(0);
    } finally {
      await withdrawNotes(page, [noteId]);
      await auditor.context().close();
    }
  });
});

test.describe('UC-SAL-029 Request a customer note', () => {
  test('TC-SAL-029-08 on screen: a cargo, then approved by another person and voided by a third', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    let noteId: string | null = null;
    try {
      await page.goto('/ventas/notas-de-cargo-y-abono');
      await page.getByTestId('new-note').click();
      await expect(page.getByRole('heading', { name: 'Nueva nota de cargo o abono', level: 1 })).toBeVisible();

      await pick(page, page.getByTestId('note-customer'), 'Cliente', CREDIT_CUSTOMER.slice(0, 20));
      await page.getByTestId('note-amount').locator('input').fill('250.00');
      await pick(page, page.getByTestId('note-account'), 'Cuenta que se acredita', COUNTER_ACCOUNT);
      await page.getByTestId('note-branch').locator('mat-form-field').click();
      await page.getByRole('option', { name: new RegExp(`^${BRANCH}`) }).click();
      await page.getByTestId('note-reason').getByRole('textbox').fill('Gastos de cobranza de la prueba e2e');
      await page.getByTestId('send-note').click();
      await confirmDialog(page, 'Solicitar');

      // The note is pending, with the requester's page and no decision offered to them (BR-APR-002).
      await expect(page).toHaveURL(/\/ventas\/notas-de-cargo-y-abono\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;
      await expect(page.getByTestId('note-status')).toHaveText('Por aprobar');
      await expect(page.getByTestId('approve-note')).toBeDisabled();
      await expect(page.getByTestId('decide-barred')).toBeVisible();

      // UC-SAL-030: another person approves; the note posts its entry.
      await finance.goto(`/ventas/notas-de-cargo-y-abono/${noteId}`);
      await finance.getByTestId('approve-note').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(finance.getByTestId('note-status')).toHaveText('Contabilizada');
      await expect(finance.getByTestId('entry-link')).toBeVisible();
      // The approver cannot void it (BR-APR-007).
      await expect(finance.getByTestId('void-note')).toBeDisabled();

      // UC-SAL-033: a third person voids it, with a reason.
      await admin.goto(`/ventas/notas-de-cargo-y-abono/${noteId}`);
      await admin.getByTestId('void-note').click();
      await confirmDialog(admin, 'Anular nota', 'Se anula en la prueba e2e');
      await expect(admin.getByTestId('note-status')).toHaveText('Anulada');
      await expect(admin.getByTestId('voided-note')).toContainText('Se anula en la prueba e2e');
    } finally {
      await withdrawNotes(page, [noteId]);
      await finance.context().close();
      await admin.context().close();
    }
  });
});

test.describe('UC-SAL-031 Reject a customer note', () => {
  test('UC-SAL-031 the approver rejects with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    try {
      const note = await requestCargo(page, 5_000);
      await finance.goto(`/ventas/notas-de-cargo-y-abono/${note.id}`);
      await finance.getByTestId('reject-note').click();
      await confirmDialog(finance, 'Rechazar', 'No corresponde el cargo');
      await expect(finance.getByTestId('note-status')).toHaveText('Rechazada');
      await expect(finance.getByTestId('rejected-note')).toContainText('No corresponde el cargo');
      expect((await noteOf(page, note.id)).status).toBe('RECHAZADA');
    } finally {
      await finance.context().close();
    }
  });
});

test.describe('UC-SAL-032 Withdraw a customer note', () => {
  test('UC-SAL-032 the requester withdraws a pending note', async ({ page }) => {
    await signIn(page, USERS.contador);
    const note = await requestCargo(page, 5_000);
    await page.goto(`/ventas/notas-de-cargo-y-abono/${note.id}`);
    await page.getByTestId('withdraw-note').click();
    await confirmDialog(page, 'Retirar');
    await expect(page.getByTestId('note-status')).toHaveText('Retirada');
    expect((await noteOf(page, note.id)).status).toBe('RETIRADA');
  });
});
