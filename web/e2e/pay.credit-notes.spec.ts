import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { openMenuEntry } from './support/menu';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { freshDte, recordExpenseInvoice, voidInvoice } from './support/supplier-invoices';
import { personPage } from './support/suppliers';

// Slice 14d-1, the screens (UC-PAY-050..053, BR-PAY-049). The accountant (contador@, `supplier_invoice.post`) records a direct invoice
// of one expense line of Q1,120.00 of the seeded supplier and a credit note on it; the finance manager (finanzas@,
// `supplier_invoice.void`, never the recorder, BR-APR-007) voids the note. An invoice a live note cites cannot be voided
// (UC-PAY-004 E19), so `finally` voids the note first, then the invoice.

interface NoteJson {
  id: string;
  number: string;
  version: number;
  status: 'CONTABILIZADA' | 'ANULADA';
}

async function voidNote(finance: Page, id: string | null): Promise<void> {
  if (!id) return;
  const note = (await (await finance.request.get(`/api/v1/supplier-credit-notes/${id}`)).json()) as NoteJson;
  if (note.status !== 'CONTABILIZADA') return;
  const answer = await finance.request.post(`/api/v1/supplier-credit-notes/${id}/void`, {
    data: { reason: 'Limpieza de la prueba e2e' },
    headers: await headers(finance, { 'If-Match': `"${note.version}"` })
  });
  if (!answer.ok()) throw new Error(`voiding ${note.number} answered ${answer.status()}: ${await answer.text()}`);
}

test.describe('UC-PAY-050 Record a supplier credit note', () => {
  test('TC-PAY-050-12 record a credit note on a posted invoice on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let invoiceId: string | null = null;
    let noteId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      invoiceId = invoice.id;
      await page.goto(`/compras/facturas/${invoice.id}`);
      await page.getByTestId('record-credit-note').click();
      await expect(page).toHaveURL(/\/compras\/notas-de-credito\/nueva\?factura=/);
      await expect(page.getByTestId('invoice-facts')).toContainText(invoice.number);
      await page.getByTestId('credit-line-pick').first().getByRole('checkbox').check();
      await page.getByTestId('credit-line-amount').getByRole('textbox').fill('560.00');
      await page.getByTestId('credit-note-series').getByRole('textbox').fill('NC');
      await page.getByTestId('credit-note-number').getByRole('textbox').fill(freshDte());
      await page.getByTestId('credit-note-reason').getByRole('textbox').fill('Rebaja acordada (e2e)');
      await page.getByTestId('credit-note-save').click();

      await expect(page).toHaveURL(/\/compras\/notas-de-credito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop()!;
      await expect(page.getByTestId('credit-note-status')).toHaveText('Contabilizada');
      await expect(page.getByTestId('credit-note-total')).toHaveText('Q 560.00');
      await expect(page.getByTestId('credit-note-applied')).toHaveText('Q 560.00');
      await expect(page.getByTestId('credit-note-debit')).toHaveText('Q 0.00');
      await expect(page.getByTestId('entry-link')).toBeVisible();
      // Its recorder cannot void it (BR-APR-007): the accountant holds no `supplier_invoice.void`, so no void is offered.
      await expect(page.getByTestId('void-credit-note')).toHaveCount(0);
    } finally {
      await voidNote(finance, noteId);
      await voidInvoice(finance, invoiceId);
    }
  });
});

test.describe('UC-PAY-051 List the supplier credit notes', () => {
  test('TC-PAY-051-03 the list finds a note by status and by its invoice', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let invoiceId: string | null = null;
    let noteId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(accountant);
      invoiceId = invoice.id;
      const answer = await accountant.request.post('/api/v1/supplier-credit-notes', {
        data: {
          invoiceId: invoice.id,
          dteSeries: 'NC',
          dteNumber: freshDte(),
          noteDate: new Date(Date.now() - 6 * 3600 * 1000).toISOString().slice(0, 10),
          lines: [{ kind: 'IMPORTE', invoiceLineNo: 1, amount: 11_200 }]
        },
        headers: await headers(accountant, { 'Idempotency-Key': crypto.randomUUID() })
      });
      expect(answer.status()).toBe(201);
      const note = (await answer.json()) as NoteJson;
      noteId = note.id;

      await openMenuEntry(page, 'supplier-credit-notes');
      await expect(page.getByRole('heading', { name: 'Notas de crédito', level: 1 })).toBeVisible();
      await page.goto(`/compras/notas-de-credito?factura=${invoice.id}`);
      const row = page.getByTestId('credit-notes').locator(`tr[data-number="${note.number}"]`);
      await expect(row.getByTestId('credit-note-status')).toHaveText('Contabilizada');
      await page.goto(`/compras/notas-de-credito?factura=${invoice.id}&estado=ANULADA`);
      await expect(page.getByTestId('credit-notes').locator(`tr[data-number="${note.number}"]`)).toHaveCount(0);
    } finally {
      await voidNote(page, noteId);
      await voidInvoice(page, invoiceId);
    }
  });
});

test.describe('UC-PAY-053 Void a supplier credit note', () => {
  test('TC-PAY-053-03 void a credit note on screen with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let invoiceId: string | null = null;
    let noteId: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(accountant);
      invoiceId = invoice.id;
      const answer = await accountant.request.post('/api/v1/supplier-credit-notes', {
        data: {
          invoiceId: invoice.id,
          dteSeries: 'NC',
          dteNumber: freshDte(),
          noteDate: new Date(Date.now() - 6 * 3600 * 1000).toISOString().slice(0, 10),
          lines: [{ kind: 'IMPORTE', invoiceLineNo: 1, amount: 22_400 }]
        },
        headers: await headers(accountant, { 'Idempotency-Key': crypto.randomUUID() })
      });
      expect(answer.status()).toBe(201);
      noteId = ((await answer.json()) as NoteJson).id;

      await page.goto(`/compras/notas-de-credito/${noteId}`);
      await page.getByTestId('void-credit-note').click();
      await confirmDialog(page, 'Anular', 'Nota registrada por error (e2e).');
      await expect(page.getByTestId('credit-note-status')).toHaveText('Anulada');
      await expect(page.getByTestId('voided-note')).toContainText('Nota registrada por error (e2e).');
      await expect(page.getByTestId('reversal-link')).toBeVisible();
      await expect(page.getByTestId('void-credit-note')).toHaveCount(0);
    } finally {
      await voidNote(page, noteId);
      await voidInvoice(page, invoiceId);
    }
  });
});
