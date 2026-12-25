import { type Page, expect, test } from '@playwright/test';
import { headers, today } from './support/api';
import { openMenuEntry } from './support/menu';
import { confirmDialog, pick } from './support/purchase-orders';
import { recordReceipt, voidReceipts } from './support/receipts';
import {
  CREDIT_CUSTOMER,
  SALE_PRODUCT,
  SALE_SERVICE,
  type SaleJson,
  customerByName,
  issueSale,
  money,
  saleOf,
  voidSales
} from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 15d, the fiscal credit notes on a sale (UC-SAL-034..041). Every spec issues its own credit sale of the delivery service SV-001
// through the API as the seller (ventas@, VENTAS_AUX: sale.create and sale_note.create); the finance manager (finanzas@, FIN_GER:
// sale_note.authorize and sale.void) authorises; the administrator (admin@, sale.void) voids an authorised note, a person other than
// its requester and its authoriser (BR-APR-007); the finance manager voids the sale last. No seed is changed: a note is never deleted,
// it keeps its number, and a withdrawn or voided one frees its credit. The certifier of the e2e stack is the simulated one, which
// certifies.

const SALE_NOTES = '/api/v1/sale-notes';

interface NoteJson {
  readonly id: string;
  readonly number: string;
  readonly status: 'PENDIENTE' | 'AUTORIZADA' | 'RECHAZADA' | 'RETIRADA' | 'ANULADA';
  readonly version: number;
  readonly total: number;
}

/**
 * Picks the note's reason. The select carries its hint under the field, so the centre of its form field falls on the hint and
 * opens nothing; the click goes to the combobox (the select is never empty here: it starts at "Devolución de mercadería").
 */
async function chooseReason(page: Page, option: string): Promise<void> {
  await page.getByTestId('note-reason-kind').getByRole('combobox').click();
  await page.getByRole('option', { name: option, exact: true }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

/** A credit sale of [units] of the service to the seeded credit customer, as [page]'s user (the seller). */
async function creditSale(page: Page, units: number): Promise<SaleJson> {
  const customer = await customerByName(page, CREDIT_CUSTOMER);
  return issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units }] });
}

/** Requests a DESCUENTO note of [amount] cents on the sale's first line through the API (UC-SAL-036), as [page]'s user. */
async function requestDiscountNote(page: Page, sale: SaleJson, amount: number): Promise<NoteJson> {
  const answer = await page.request.post(`${SALE_NOTES}/credit`, {
    data: {
      saleId: sale.id,
      reasonKind: 'DESCUENTO',
      reason: 'Descuento posterior pactado en la prueba e2e',
      noteDate: today(),
      refundForm: 'SALDO',
      lines: [{ saleLineNo: 1, amount }]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`requesting a sale note answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as NoteJson;
}

async function noteOf(page: Page, id: string): Promise<NoteJson> {
  return (await (await page.request.get(`${SALE_NOTES}/${id}`)).json()) as NoteJson;
}

/** Withdraws a pending note as its requester; a note in any other state is left as it is (the cleanup of every spec). */
async function withdrawNotes(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    const note = await noteOf(page, id);
    if (note.status !== 'PENDIENTE') continue;
    const answer = await page.request.post(`${SALE_NOTES}/${id}/withdraw`, {
      headers: await headers(page, { 'If-Match': `"${note.version}"` })
    });
    if (!answer.ok()) throw new Error(`withdrawing ${note.number} answered ${answer.status()}: ${await answer.text()}`);
  }
}

/** Voids an authorised note as [page]'s user (neither its requester nor its authoriser). */
async function voidNote(page: Page, id: string): Promise<void> {
  const note = await noteOf(page, id);
  if (note.status !== 'AUTORIZADA') return;
  const answer = await page.request.post(`${SALE_NOTES}/${id}/void`, {
    data: { reason: 'Limpieza de la prueba e2e' },
    headers: await headers(page, { 'If-Match': `"${note.version}"` })
  });
  if (!answer.ok()) throw new Error(`voiding ${note.number} answered ${answer.status()}: ${await answer.text()}`);
}

test.describe('UC-SAL-034 List the sale notes', () => {
  test('TC-SAL-034-02 the list on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      sale = await creditSale(page, 2);
      const note = await requestDiscountNote(page, sale, 500);
      noteId = note.id;

      await openMenuEntry(finance, 'credit-debit-notes');
      await expect(finance.getByRole('heading', { name: 'Notas de crédito y débito', level: 1 })).toBeVisible();
      // The tray "Por autorizar" is the list with `?estado=PENDIENTE` (the control centre's link).
      await finance.goto('/ventas/notas-de-credito-y-debito?estado=PENDIENTE');
      const row = finance.getByTestId('sale-notes').locator(`tbody tr[data-number="${note.number}"]`);
      await expect(row).toHaveCount(1);
      await expect(row.getByTestId('note-status')).toHaveText('Por autorizar');
      await expect(row.getByTestId('note-total')).toHaveText(money(note.total));
      await expect(row.getByTestId('note-sale')).toContainText(sale.number);

      // Another state filters it out.
      await finance.goto('/ventas/notas-de-credito-y-debito?estado=AUTORIZADA');
      await expect(finance.getByTestId('sale-notes').locator(`tbody tr[data-number="${note.number}"]`)).toHaveCount(0);

      // The sale's own page lists its notes and links to the note.
      await finance.goto(`/ventas/${sale.id}`);
      await expect(finance.getByTestId('sale-notes').locator(`tr[data-number="${note.number}"]`)).toHaveCount(1);
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });
});

test.describe('UC-SAL-036 Request a credit note', () => {
  test('TC-SAL-036-11 on screen: a discount on a credit sale', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      sale = await creditSale(page, 2);
      // "Crear nota de crédito" on the sale's page opens the form with the sale chosen.
      await page.goto(`/ventas/${sale.id}`);
      await page.getByTestId('create-credit-note').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/notas-de-credito-y-debito/nueva\\?venta=${sale.id}`));
      await expect(page.getByRole('heading', { name: 'Nueva nota de crédito', level: 1 })).toBeVisible();
      await expect(page.getByTestId('sale-info')).toContainText(sale.number);
      // The refund goes to the sale's balance, the only form built.
      await expect(page.getByTestId('note-refund')).toContainText('Al saldo de la factura');

      await chooseReason(page, 'Descuento posterior');
      await page.getByTestId('note-reason').getByRole('textbox').fill('Descuento por volumen pactado después de facturar');
      await page.getByTestId('line-amount').first().locator('input').fill('5.00');
      await expect(page.getByTestId('credit-total')).toHaveText('Q 5.00');
      await page.getByTestId('send-note').click();
      await confirmDialog(page, 'Solicitar');

      // The note is pending, for another person to authorise.
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;
      await expect(page.getByTestId('note-status')).toHaveText('Por autorizar');
      await expect(page.getByTestId('note-total')).toHaveText('Q 5.00');
      // The requester does not decide (BR-APR-002): the buttons are not offered to a seller without the permission.
      await expect(page.getByTestId('authorize-note')).toHaveCount(0);
      await expect(page.getByTestId('withdraw-note')).toBeVisible();
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });

  test('UC-SAL-036 E5 the line takes no more than its net', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    try {
      sale = await creditSale(page, 1);
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      await chooseReason(page, 'Descuento posterior');
      await page.getByTestId('note-reason').getByRole('textbox').fill('Más de lo que la línea permite');
      await page.getByTestId('line-amount').first().locator('input').fill('99999.00');
      await page.getByTestId('send-note').click();
      // Refused on the page before any request: the line says what it still allows.
      await expect(page.getByTestId('form-error')).toBeVisible();
      await expect(page.getByRole('dialog')).toHaveCount(0);
    } finally {
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });
});

test.describe('UC-SAL-036 Find the invoice and return everything', () => {
  test('TC-SAL-036-60 on screen: the invoice is found by NIT and by its FEL number, one that takes no note says why', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    try {
      const sale = await creditSale(page, 2);
      ids.push(sale.id);
      const voided = await creditSale(page, 1);
      await voidSales(finance, [voided.id]);

      // From the list, with no customer chosen: the NIT finds the customer's invoices.
      await page.goto('/ventas/notas-de-credito-y-debito/nueva');
      const search = page.getByTestId('note-search').getByRole('searchbox');
      const results = page.getByTestId('note-sale');
      await search.fill(sale.receiver.nit);
      await expect(results.locator(`tr[data-number="${sale.number}"]`).getByTestId('pick-sale')).toBeVisible();

      // The DTE's series and number find that one alone.
      await search.fill(`${sale.fel.series}-${sale.fel.number}`);
      await expect(results.locator('tbody tr')).toHaveCount(1);
      await results.locator(`tr[data-number="${sale.number}"]`).getByTestId('pick-sale').click();
      await expect(page.getByTestId('sale-info')).toContainText(sale.number);
      await expect(page.getByTestId('note-reason-kind')).toBeVisible();

      // "Cambiar factura": a voided invoice is listed with its reason and cannot be chosen.
      await page.getByTestId('change-sale').click();
      await expect(page.getByTestId('note-reason-kind')).toHaveCount(0);
      await search.fill(`${voided.fel.series}-${voided.fel.number}`);
      const row = results.locator(`tr[data-number="${voided.number}"]`);
      await expect(row.getByTestId('sale-block')).toHaveText(/Sin nota: está anulada\./);
      await expect(row.getByTestId('pick-sale')).toHaveCount(0);

      // The customer alone lists only the invoices that take a note.
      await search.fill('');
      await pick(page, page.getByTestId('note-customer'), 'Cliente', CREDIT_CUSTOMER);
      await expect(results.locator(`tr[data-number="${sale.number}"]`)).toBeVisible();
      await expect(results.locator(`tr[data-number="${voided.number}"]`)).toHaveCount(0);
    } finally {
      await voidSales(finance, ids);
      await finance.context().close();
    }
  });

  test('TC-SAL-036-61 on screen: a paid sale takes a note, "Devolver todo" and what is owed to the customer', async ({ page, browser }) => {
    test.setTimeout(120_000);
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    let saleId: string | null = null;
    let receiptId: string | null = null;
    let noteId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      const sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 2 }] });
      saleId = sale.id;
      receiptId = (await recordReceipt(treasury, { customerId: customer.id, applications: [{ saleId: sale.id, amount: sale.total }] })).id;

      // Paid in full, and the sale's page still offers the note.
      await page.goto(`/ventas/${sale.id}`);
      await expect(page.getByTestId('sale-paid')).toBeVisible();
      await page.getByTestId('create-credit-note').click();
      await expect(page.getByTestId('open-balance')).toHaveText(`Q ${money(sale.total)}`);

      const quantity = page.getByTestId('line-quantity').first().getByRole('textbox');
      await page.getByTestId('line-all').first().click();
      await expect(quantity).toHaveValue('2');
      await expect(page.getByTestId('note-tally')).toHaveText(`Líneas: 1 · Unidades: 2 · Crédito: Q ${money(sale.total)}`);
      await page.getByTestId('clear-quantities').click();
      await expect(quantity).toHaveValue('');
      await expect(page.getByTestId('note-tally')).toHaveText('Líneas: 0 · Unidades: 0 · Crédito: Q 0.00');
      await expect(page.getByTestId('note-split')).toHaveCount(0);
      await page.getByTestId('return-all').click();
      await expect(quantity).toHaveValue('2');
      await expect(page.getByTestId('credit-total')).toHaveText(`Q ${money(sale.total)}`);
      // Nothing left to lower: the whole note would be owed to the customer.
      await expect(page.getByTestId('note-lowers')).toHaveText('Q 0.00');
      await expect(page.getByTestId('note-owed')).toHaveText(`Q ${money(sale.total)}`);

      await page.getByTestId('note-reason').getByRole('textbox').fill('El cliente devolvió toda la mercadería');
      await page.getByTestId('send-note').click();
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;

      // Authorised, the sale's page says what is owed.
      const authorised = await finance.request.post(`${SALE_NOTES}/${noteId}/authorize`, {
        headers: await headers(finance, { 'If-Match': `"${(await noteOf(finance, noteId!)).version}"` })
      });
      expect(authorised.ok()).toBe(true);
      await page.goto(`/ventas/${sale.id}`);
      await expect(page.getByTestId('sale-refund-owed')).toHaveText(`Q ${money(sale.total)}`);
    } finally {
      await withdrawNotes(page, [noteId]);
      if (noteId) await voidNote(admin, noteId);
      await voidReceipts(finance, [receiptId]);
      await voidSales(finance, [saleId]);
      for (const person of [finance, treasury, admin]) await person.context().close();
    }
  });
});

test.describe('UC-SAL-041 A note past its void term', () => {
  test('TC-SAL-041-20 the advice: a named customer, never the consumer final, not past 60 days', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      sale = await creditSale(page, 2);
      const note = await requestDiscountNote(page, sale, 500);
      noteId = note.id;
      const ago = (days: number): string => new Date(Date.parse(`${today()}T00:00:00Z`) - days * 86_400_000).toISOString().slice(0, 10);

      // The seeds hold no note past its month, nor a note of the consumer final (it takes none), and the stack's clock is the real one:
      // the browser receives the pending note as an authorised, certified one whose term ended yesterday, and the sale as each case needs.
      const seen = { type: 'NCV', idKind: 'NIT', saleAge: 0 };
      await admin.route(`**${SALE_NOTES}/${note.id}`, async (route) => {
        const answer = await route.fetch();
        const body = (await answer.json()) as { fel: object };
        await route.fulfill({
          response: answer,
          json: { ...body, type: seen.type, status: 'AUTORIZADA', fel: { ...body.fel, status: 'CERTIFICADO' }, voidableUntil: ago(1) }
        });
      });
      await admin.route(`**/api/v1/sales/${sale.id}`, async (route) => {
        const answer = await route.fetch();
        const body = (await answer.json()) as { receiver: object; saleDate: string };
        await route.fulfill({
          response: answer,
          json: {
            ...body,
            receiver: { ...body.receiver, idKind: seen.idKind },
            saleDate: seen.saleAge ? ago(seen.saleAge) : body.saleDate
          }
        });
      });
      const advice = admin.getByTestId('void-late-advice');
      const open = async (): Promise<void> => {
        await admin.goto(`/ventas/notas-de-credito-y-debito/${note.id}`);
        await expect(admin.getByTestId('window-closed')).toBeVisible();
      };

      await open();
      await expect(advice).toContainText('solicite una nota de débito sobre la factura');
      seen.type = 'NDV';
      await open();
      await expect(advice).toContainText('solicite una nota de crédito sobre la factura');
      seen.idKind = 'CF';
      await open();
      await expect(advice).toHaveCount(0);
      seen.idKind = 'NIT';
      seen.saleAge = 61;
      await open();
      await expect(advice).toHaveCount(0);
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
      await admin.context().close();
    }
  });
});

test.describe('UC-SAL-038 Authorise a credit note', () => {
  test('TC-SAL-038-12 on screen: the authoriser authorises and the DTE is certified, then it is voided', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      sale = await creditSale(page, 2);
      const note = await requestDiscountNote(page, sale, 500);
      noteId = note.id;
      const before = (await saleOf(finance, sale.id)).balance;

      await finance.goto(`/ventas/notas-de-credito-y-debito/${note.id}`);
      await expect(finance.getByTestId('note-status')).toHaveText('Por autorizar');
      await finance.getByTestId('authorize-note').click();
      await confirmDialog(finance, 'Autorizar');
      // The certifier (the simulated one) answers after the commit: the page shows the tag once the note is certified.
      await expect(async () => {
        await finance.reload();
        await expect(finance.getByTestId('note-status')).toHaveText('Autorizada');
        await expect(finance.getByTestId('note-fel')).toHaveText('Certificada');
      }).toPass({ timeout: 30_000 });
      await expect(finance.getByTestId('entry-link')).toBeVisible();
      expect((await saleOf(finance, sale.id)).balance).toBe(before - 500);

      // UC-SAL-041: the authoriser cannot void it (BR-APR-007); another person can, with a reason.
      await expect(finance.getByTestId('void-note').locator('button')).toBeDisabled();
      await finance.context().close();
      await admin.goto(`/ventas/notas-de-credito-y-debito/${note.id}`);
      await admin.getByTestId('void-note').click();
      await confirmDialog(admin, 'Anular nota', 'Se anula en la prueba e2e');
      await expect(async () => {
        await admin.reload();
        await expect(admin.getByTestId('note-status')).toHaveText('Anulada');
      }).toPass({ timeout: 30_000 });
      expect((await saleOf(admin, sale.id)).balance).toBe(before);
    } finally {
      const cleaner = await personPage(browser, USERS.finance);
      await withdrawNotes(page, [noteId]);
      await voidSales(cleaner, [sale?.id ?? null]);
      await cleaner.context().close();
      await admin.context().close();
    }
  });
});

test.describe('UC-SAL-039 Reject a credit note', () => {
  test('UC-SAL-039 the authoriser rejects with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    try {
      sale = await creditSale(page, 1);
      const note = await requestDiscountNote(page, sale, 300);
      await finance.goto(`/ventas/notas-de-credito-y-debito/${note.id}`);
      await finance.getByTestId('reject-note').click();
      await confirmDialog(finance, 'Rechazar', 'No corresponde el descuento');
      await expect(finance.getByTestId('note-status')).toHaveText('Rechazada');
      await expect(finance.getByTestId('rejected-note')).toContainText('No corresponde el descuento');
      expect((await noteOf(page, note.id)).status).toBe('RECHAZADA');
    } finally {
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });
});

test.describe('UC-SAL-040 Withdraw a credit note', () => {
  test('UC-SAL-040 the requester withdraws a pending note', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    try {
      sale = await creditSale(page, 1);
      const note = await requestDiscountNote(page, sale, 300);
      await page.goto(`/ventas/notas-de-credito-y-debito/${note.id}`);
      await page.getByTestId('withdraw-note').click();
      await confirmDialog(page, 'Retirar');
      await expect(page.getByTestId('note-status')).toHaveText('Retirada');
      await expect(page.getByTestId('withdrawn-note')).toBeVisible();
      expect((await noteOf(page, note.id)).status).toBe('RETIRADA');
    } finally {
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });
});
