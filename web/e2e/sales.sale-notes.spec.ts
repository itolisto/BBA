import { type Locator, type Page, expect, test } from '@playwright/test';
import { headers, today } from './support/api';
import { closeOpenSessions, openSession } from './support/cash';
import { openMenuEntry } from './support/menu';
import { confirmDialog, pick } from './support/purchase-orders';
import { recordReceipt, voidReceipts } from './support/receipts';
import { branchId } from './support/inventory';
import {
  BUSINESS_LINE,
  COST_CENTER,
  CREDIT_CUSTOMER,
  SALE_BRANCH,
  SALE_PRODUCT,
  SALE_SERVICE,
  type SaleJson,
  customerByName,
  dimensionId,
  ensureCashSession,
  issueSale,
  money,
  saleOf,
  supervisorSigns,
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

/** What became of the units a note takes back (UC-SAL-036 E11, V344 N-103), as the form names the choices. */
const RECEIVED = 'Bodega recibió las unidades';
const NEVER_LEFT = 'La mercadería nunca salió';
const WITH_CUSTOMER = 'Quedan unidades con el cliente';

/** Answers "¿Qué pasó con la mercadería?" and, when [reference] is given, types the warehouse's receipt. */
async function answerGoods(page: Page, choice: string, reference?: string): Promise<void> {
  await page.getByTestId('goods-outcome').getByRole('radio', { name: choice, exact: true }).check();
  if (reference !== undefined) await page.getByTestId('goods-reference').getByRole('textbox').fill(reference);
}

/** The review step's dialog (UC-SAL-036, V344 N-108). */
function reviewDialog(page: Page): Locator {
  return page.getByRole('dialog', { name: 'Revise la nota de crédito' });
}

/** The rows of an entry drawn by the block, as "account|debit|credit" (an empty cell is empty). */
async function shownRows(block: Locator, entry: 'main' | 'cost'): Promise<string[]> {
  const rows = block.getByTestId(`posting-${entry}`).locator('tbody tr');
  await expect(rows.first()).toBeVisible();
  return rows.evaluateAll((items) =>
    items.map((row) =>
      [
        row.getAttribute('data-account'),
        row.querySelector('[data-testid="posting-debit"]')?.textContent?.trim(),
        row.querySelector('[data-testid="posting-credit"]')?.textContent?.trim()
      ].join('|')
    )
  );
}

/** A posted entry's lines summed by account and side, as `shownRows` writes them. */
async function postedRows(page: Page, entryId: string): Promise<string[]> {
  const answer = await page.request.get(`/api/v1/journal-entries/${entryId}`);
  if (!answer.ok()) throw new Error(`reading the entry answered ${answer.status()}: ${await answer.text()}`);
  const { lines } = (await answer.json()) as { lines: { account: { code: string }; debit: number; credit: number }[] };
  const rows = new Map<string, { code: string; debit: number; credit: number }>();
  for (const line of lines) {
    const key = `${line.account.code}|${line.debit > 0 ? 'D' : 'C'}`;
    const row = rows.get(key) ?? { code: line.account.code, debit: 0, credit: 0 };
    rows.set(key, { code: row.code, debit: row.debit + line.debit, credit: row.credit + line.credit });
  }
  return [...rows.values()].map((row) => [row.code, row.debit ? money(row.debit) : '', row.credit ? money(row.credit) : ''].join('|'));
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
      // Nothing left to lower, so the refund is not named as going to the invoice's balance.
      await expect(page.getByTestId('note-refund-saldo')).toHaveText('Por devolver al cliente');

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
      await answerGoods(page, RECEIVED, 'RB-36-061');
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
      await expect(page.getByTestId('refund-owed')).toHaveText(`Q ${money(sale.total)}`);
      // Said once on the page (BR-SAL-050).
      await expect(page.getByText('Por devolver al cliente', { exact: true })).toHaveCount(1);
    } finally {
      await withdrawNotes(page, [noteId]);
      if (noteId) await voidNote(admin, noteId);
      await voidReceipts(finance, [receiptId]);
      await voidSales(finance, [saleId]);
      for (const person of [finance, treasury, admin]) await person.context().close();
    }
  });
});

test.describe('UC-SAL-036, 035, 038 What the note would post, before it posts (V344 N-108)', () => {
  test('TC-SAL-036-64 on screen: the review of a paid sale return, going back keeps what was typed, and the phone reaches "Todas"', async ({
    page,
    browser
  }) => {
    test.setTimeout(120_000);
    // The accountant requests (sale_note.create) and reads the journal and the stock's cost.
    await signIn(page, USERS.contador);
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    let saleId: string | null = null;
    let receiptId: string | null = null;
    let noteId: string | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      const sale = await issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 2 }] });
      saleId = sale.id;
      receiptId = (await recordReceipt(treasury, { customerId: customer.id, applications: [{ saleId: sale.id, amount: sale.total }] })).id;

      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      const quantity = page.getByTestId('line-quantity').first().getByRole('textbox');
      // A phone: the input and "Todas" are on screen without scrolling sideways.
      await page.setViewportSize({ width: 375, height: 740 });
      const all = page.getByTestId('line-all').first();
      await all.click();
      await expect(quantity).toHaveValue('2');
      const box = await all.boundingBox();
      expect(box && box.x >= 0 && box.x + box.width <= 375).toBe(true);
      const sideways = await page.getByTestId('note-lines').evaluate((table) => {
        const frame = table.parentElement!;
        return frame.scrollWidth - frame.clientWidth;
      });
      expect(sideways).toBeLessThanOrEqual(0);
      await page.setViewportSize({ width: 1280, height: 800 });
      const noteDate = page.getByTestId('note-date').getByRole('textbox');
      const date = await noteDate.inputValue();
      await page.getByTestId('note-reason').getByRole('textbox').fill('Devolución revisada antes de solicitar');
      await answerGoods(page, RECEIVED, 'RB-36-064');

      await page.getByTestId('send-note').click();
      const review = reviewDialog(page);
      await expect(review.getByTestId('review-message')).toContainText(sale.number);
      await expect(review.getByTestId('posting-total')).toHaveText(`Q ${money(sale.total)}`);
      await expect(review.getByTestId('posting-base')).toContainText('Q ');
      await expect(review.getByTestId('posting-vat')).toContainText('Q ');
      await expect(review.getByTestId('posting-lowers')).toHaveText('Q 0.00');
      await expect(review.getByTestId('posting-owed')).toHaveText(`Q ${money(sale.total)}`);
      // The entry and the cost's entry, apart, each balanced.
      await expect(review.getByTestId('posting-main').locator('tfoot td')).toHaveText([money(sale.total), money(sale.total)]);
      expect((await shownRows(review, 'cost')).length).toBeGreaterThanOrEqual(2);
      await expect(review.getByTestId('posting-entry-hidden')).toHaveCount(0);

      // "Volver" keeps everything typed and requests nothing.
      await review.getByRole('button', { name: 'Volver', exact: true }).click();
      await expect(review).toHaveCount(0);
      await expect(page).toHaveURL(/\/nueva\?venta=/);
      await expect(quantity).toHaveValue('2');
      await expect(page.getByTestId('note-reason').getByRole('textbox')).toHaveValue('Devolución revisada antes de solicitar');
      await expect(page.getByTestId('note-reason-kind')).toContainText('Devolución de mercadería');
      await expect(page.getByTestId('goods-outcome').getByRole('radio', { name: RECEIVED })).toBeChecked();
      await expect(page.getByTestId('goods-reference').getByRole('textbox')).toHaveValue('RB-36-064');
      await expect(noteDate).toHaveValue(date);
      const listed = await page.request.get(`${SALE_NOTES}?saleId=${sale.id}`);
      expect(((await listed.json()) as { items: unknown[] }).items).toHaveLength(0);

      // No seeded profile reads the journal without the stock's cost: the answer such a session gets is given by hand.
      await page.route(`**${SALE_NOTES}/credit/preview`, async (route) => {
        const answer = await route.fetch();
        const body = (await answer.json()) as object;
        await route.fulfill({ response: answer, json: { ...body, costEntry: undefined, costEntryHidden: true } });
      });
      await page.getByTestId('send-note').click();
      await expect(review.getByTestId('posting-main')).toBeVisible();
      await expect(review.getByTestId('posting-cost')).toHaveCount(0);
      await expect(review.getByTestId('posting-cost-hidden')).toHaveText('Para ver las cuentas del costo se necesita otro permiso.');
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidReceipts(finance, [receiptId]);
      await voidSales(finance, [saleId]);
      for (const person of [seller, finance, treasury]) await person.context().close();
    }
  });

  test('TC-SAL-036-65 and TC-SAL-035-03: without journal.read the amounts show and the accounts are one line', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 1 }] });
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      await page.getByTestId('line-all').first().click();
      await page.getByTestId('note-reason').getByRole('textbox').fill('El vendedor no ve las cuentas');
      await answerGoods(page, RECEIVED, 'RB-36-065');
      await page.getByTestId('send-note').click();
      const review = reviewDialog(page);
      await expect(review.getByTestId('posting-total')).toHaveText(`Q ${money(sale.total)}`);
      await expect(review.getByTestId('posting-lowers')).toHaveText(`Q ${money(sale.total)}`);
      await expect(review.getByTestId('posting-owed')).toHaveText('Q 0.00');
      await expect(review.getByTestId('posting-entry-hidden')).toHaveText('Para ver las cuentas de la partida se necesita otro permiso.');
      await expect(review.getByTestId('posting-main')).toHaveCount(0);
      await expect(review.getByTestId('posting-cost')).toHaveCount(0);
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;

      // TC-SAL-035-03: the pending note's page says the same to the same person.
      const block = page.getByTestId('note-posting');
      await expect(block.getByTestId('posting-total')).toHaveText(`Q ${money(sale.total)}`);
      await expect(block.getByTestId('posting-entry-hidden')).toBeVisible();
      await expect(block.getByTestId('posting-main')).toHaveCount(0);
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });

  test('TC-SAL-038-51 on screen: the authoriser reads the entry and the cost before authorising, and that is what posts', async ({
    page,
    browser
  }) => {
    test.setTimeout(120_000);
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 2 }] });
      const asked = await page.request.post(`${SALE_NOTES}/credit`, {
        data: {
          saleId: sale.id,
          reasonKind: 'DEVOLUCION',
          reason: 'Devolución de una unidad en la prueba e2e',
          noteDate: today(),
          refundForm: 'SALDO',
          goodsOutcome: 'RECIBIDA',
          goodsReference: 'RB-38-051',
          lines: [{ saleLineNo: 1, quantityReturned: 1000 }]
        },
        headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
      });
      expect(asked.status()).toBe(201);
      const note = (await asked.json()) as NoteJson;
      noteId = note.id;

      await finance.goto(`/ventas/notas-de-credito-y-debito/${note.id}`);
      const block = finance.getByTestId('note-posting');
      await expect(block.getByTestId('posting-total')).toHaveText(`Q ${money(note.total)}`);
      await expect(block.getByTestId('posting-lowers')).toHaveText(`Q ${money(note.total)}`);
      await expect(block.getByTestId('posting-owed')).toHaveText('Q 0.00');
      const main = await shownRows(block, 'main');
      const cost = await shownRows(block, 'cost');

      await finance.getByTestId('authorize-note').click();
      await confirmDialog(finance, 'Autorizar');
      await expect(finance.getByTestId('note-status')).toHaveText('Autorizada');
      await expect(finance.getByTestId('note-posting')).toHaveCount(0);
      const authorised = (await (await finance.request.get(`${SALE_NOTES}/${note.id}`)).json()) as { entryId: string };
      expect(await postedRows(finance, authorised.entryId)).toEqual(main);
      expect(cost.length).toBeGreaterThanOrEqual(2);
    } finally {
      await withdrawNotes(page, [noteId]);
      if (noteId) await voidNote(admin, noteId);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
      await admin.context().close();
    }
  });

  test("TC-SAL-036-66 on screen: a preview's refusal shows where the request's does; a note refused today can still be requested", async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    const ids: string[] = [];
    try {
      sale = await creditSale(page, 2);
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      await chooseReason(page, 'Descuento posterior');
      await page.getByTestId('note-reason').getByRole('textbox').fill('La línea se acredita mientras se escribe');
      await page.getByTestId('line-amount').first().locator('input').fill('5.00');
      // Another note takes nearly the whole line after the form read it: the preview refuses as the request would.
      const other = await requestDiscountNote(page, sale, sale.total - 100);
      ids.push(other.id);
      await page.getByTestId('send-note').click();
      await expect(page.getByTestId('form-error')).toBeVisible();
      await expect(reviewDialog(page)).toHaveCount(0);
      await expect(page.getByTestId('line-amount').first().locator('input')).toHaveValue('5.00');
      await withdrawNotes(page, ids.splice(0));
      // The form still shows the room it read after the refusal (a cent short of the line).
      await page.getByTestId('line-amount').first().locator('input').fill('1.00');

      // No seed holds an empty payable role: the preview's answer is given its refusal by hand.
      await page.route(`**${SALE_NOTES}/credit/preview`, async (route) => {
        const answer = await route.fetch();
        const body = (await answer.json()) as object;
        await route.fulfill({
          response: answer,
          json: {
            ...body,
            entry: undefined,
            costEntry: undefined,
            refusal: { code: 'SAL_SYSTEM_ACCOUNT_MISSING', params: { role: 'CUSTOMER_REFUNDS_PAYABLE' }, fieldErrors: [] }
          }
        });
      });
      await page.getByTestId('send-note').click();
      const review = reviewDialog(page);
      await expect(review.getByTestId('posting-refusal')).toContainText('Hoy no se podría autorizar:');
      await expect(review.getByTestId('posting-refusal')).toContainText('Falta configurar la cuenta del sistema');
      await expect(review.getByTestId('posting-main')).toHaveCount(0);
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      ids.push(page.url().split('/').pop()!);
    } finally {
      await withdrawNotes(page, ids);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });

  test('TC-SAL-036-67 on screen: a cash refund is reviewed first and co-signed after', async ({ page, browser }) => {
    test.setTimeout(180_000);
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    await closeOpenSessions(page);
    try {
      await openSession(page);
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CONTADO', lines: [{ code: SALE_SERVICE, units: 2 }] });
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      await chooseReason(page, 'Descuento posterior');
      await page.getByTestId('note-reason').getByRole('textbox').fill('Reintegro en efectivo revisado');
      await page.getByTestId('line-amount').first().locator('input').fill('1.00');
      await page.getByTestId('send-note').click();
      const review = reviewDialog(page);
      await expect(review.getByTestId('posting-refund')).toHaveText('Q 1.00');
      await expect(review.getByTestId('posting-owed')).toHaveCount(0);
      await expect(review.getByTestId('posting-entry-hidden')).toBeVisible();
      await review.getByRole('button', { name: 'Solicitar', exact: true }).click();
      await expect(page.getByTestId('cosign-summary')).toContainText('Q 1.00');
      await supervisorSigns(page, 'Reintegro revisado en la prueba e2e');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;
      await expect(page.getByTestId('note-status')).toHaveText('Autorizada');
    } finally {
      try {
        if (noteId) {
          // A till refund's DTE is certified by the worker, within a minute; only then can the note be cancelled.
          await expect
            .poll(
              async () => ((await (await admin.request.get(`${SALE_NOTES}/${noteId}`)).json()) as { fel: { status: string } }).fel.status,
              { timeout: 100_000, intervals: [5_000] }
            )
            .toBe('CERTIFICADO');
          await voidNote(admin, noteId);
        }
        await voidSales(finance, [sale?.id ?? null]);
      } finally {
        // The session is closed whatever happened above, so later specs find the cashier with none.
        await closeOpenSessions(page);
        await finance.context().close();
        await admin.context().close();
      }
    }
  });

  test('TC-SAL-036-68 on screen: a bank refund reviewed, gone back from and requested with what was typed', async ({ page, browser }) => {
    // The administrator alone holds sale_note.create with bank.read.
    await signIn(page, USERS.admin);
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      sale = await issueSale(seller, { customerId: customer.id, condition: 'CONTADO', lines: [{ code: SALE_SERVICE, units: 1 }] });
      const reference = `E2E-${crypto.randomUUID().slice(0, 8)}`;
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      await chooseReason(page, 'Descuento posterior');
      await page.getByTestId('note-refund-form').getByRole('combobox').click();
      await page.getByRole('option', { name: 'Por el banco' }).click();
      const bank = page.getByTestId('note-bank-account').getByRole('combobox');
      await bank.click();
      await page.getByRole('option').first().click();
      await expect(page.getByRole('listbox')).toHaveCount(0);
      const account = await bank.innerText();
      await page.getByTestId('note-reference').getByRole('textbox').fill(reference);
      await page.getByTestId('note-reason').getByRole('textbox').fill('Reintegro por banco revisado');
      await page.getByTestId('line-amount').first().locator('input').fill('1.00');
      await page.getByTestId('send-note').click();
      const review = reviewDialog(page);
      await expect(review.getByTestId('posting-refund')).toHaveText('Q 1.00');
      await expect(review.getByTestId('posting-main').locator('tfoot td')).toHaveText(['1.00', '1.00']);
      await review.getByRole('button', { name: 'Volver', exact: true }).click();
      await expect(review).toHaveCount(0);
      await expect(bank).toContainText(account);
      await expect(page.getByTestId('note-reference').getByRole('textbox')).toHaveValue(reference);
      await expect(page.getByTestId('line-amount').first().locator('input')).toHaveValue('1.00');
      await page.getByTestId('send-note').click();
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidSales(finance, [sale?.id ?? null]);
      await seller.context().close();
      await finance.context().close();
    }
  });
});

test.describe('UC-SAL-036 E11 What happened to the goods (V344 N-103)', () => {
  test('TC-SAL-036-69 and TC-SAL-035-04: a return received by the warehouse, its receipt required and shown', async ({ page, browser }) => {
    test.setTimeout(120_000);
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 2 }] });
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      const goods = page.getByTestId('note-goods');
      const reference = page.getByTestId('goods-reference').getByRole('textbox');
      // Nothing typed, nothing asked.
      await expect(page.getByTestId('line-quantity').first()).toBeVisible();
      await expect(goods).toHaveCount(0);
      await page.getByTestId('line-all').first().click();
      await expect(goods).toBeVisible();
      // The number is required, so marked, only once the warehouse is said to have received the units.
      const mark = page.getByTestId('goods-reference').locator('.required-mark, .mat-mdc-form-field-required-marker');
      await expect(mark).toHaveCount(0);
      await answerGoods(page, RECEIVED);
      await expect(mark).toHaveCount(1);

      // Clearing the quantities drops what was answered.
      await answerGoods(page, RECEIVED, 'RB-1');
      await page.getByTestId('clear-quantities').click();
      await expect(goods).toHaveCount(0);
      await page.getByTestId('return-all').click();
      await expect(page.getByTestId('goods-outcome').getByRole('radio', { name: RECEIVED })).not.toBeChecked();
      await expect(reference).toHaveValue('');

      await page.getByTestId('note-reason').getByRole('textbox').fill('El cliente devolvió la mercadería');
      // Both are checked before the preview: left out, then too short.
      let previews = 0;
      page.on('request', (request) => (previews += request.url().endsWith('/sale-notes/credit/preview') ? 1 : 0));
      await page.getByTestId('send-note').click();
      await expect(page.getByTestId('goods-outcome')).toContainText('Este campo es obligatorio.');
      await expect(page.getByTestId('goods-reference')).not.toContainText('Este campo es obligatorio.');
      await answerGoods(page, RECEIVED);
      await page.getByTestId('send-note').click();
      await expect(page.getByTestId('goods-reference')).toContainText('Este campo es obligatorio.');
      await expect(reviewDialog(page)).toHaveCount(0);
      await answerGoods(page, RECEIVED, ' RB ');
      await page.getByTestId('send-note').click();
      await expect(page.getByTestId('goods-reference')).toContainText('Escriba al menos 3 caracteres.');
      expect(previews).toBe(0);

      // A refusal of the server lands on its field; the answer is given by hand, since the page checks the length first.
      await answerGoods(page, RECEIVED, '  RB-36-069  ');
      await page.route(`**${SALE_NOTES}/credit/preview`, (route) =>
        route.fulfill({
          status: 400,
          json: { code: 'VALIDATION_FAILED', params: {}, fieldErrors: [{ field: 'goodsReference', code: 'INVALID_FORMAT' }] }
        })
      );
      await page.getByTestId('send-note').click();
      await expect(page.getByTestId('goods-reference')).toContainText('El formato no es válido.');
      await page.unroute(`**${SALE_NOTES}/credit/preview`);
      await reference.fill('  RB-36-069  ');

      await page.getByTestId('send-note').click();
      const review = reviewDialog(page);
      await expect(review.getByTestId('review-goods-outcome')).toHaveText(RECEIVED);
      await expect(review.getByTestId('review-goods-reference')).toHaveText('RB-36-069');
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;

      // TC-SAL-035-04: the authoriser sees both before deciding, on screen and in print.
      await finance.goto(`/ventas/notas-de-credito-y-debito/${noteId}`);
      const data = finance.getByTestId('note-data');
      await expect(data).toContainText(RECEIVED);
      await expect(data).toContainText('RB-36-069');
      await expect(finance.getByTestId('authorize-note')).toBeVisible();
      await finance.emulateMedia({ media: 'print' });
      await expect(data.getByText(RECEIVED)).toBeVisible();
      await expect(data.getByText('RB-36-069')).toBeVisible();
      await finance.emulateMedia({ media: null });
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });

  test('TC-SAL-036-70 on screen: an annulment of goods that never left, with no receipt', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 1 }] });
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      // An annulment returns every unit left, so it asks with nothing typed; another reason drops the answer.
      await chooseReason(page, 'Anulación de la factura');
      await answerGoods(page, NEVER_LEFT, 'ACTA-36-070');
      await chooseReason(page, 'Descuento posterior');
      await expect(page.getByTestId('note-goods')).toHaveCount(0);
      await chooseReason(page, 'Anulación de la factura');
      await expect(page.getByTestId('goods-outcome').getByRole('radio', { name: NEVER_LEFT })).not.toBeChecked();
      await expect(page.getByTestId('goods-reference').getByRole('textbox')).toHaveValue('');

      // Goods that never left need no number (user, 2026-12-25), so none is marked or typed.
      await answerGoods(page, NEVER_LEFT);
      await expect(page.getByTestId('goods-reference').locator('.required-mark, .mat-mdc-form-field-required-marker')).toHaveCount(0);
      await page.getByTestId('note-reason').getByRole('textbox').fill('La mercadería nunca se entregó');
      await page.getByTestId('send-note').click();
      const review = reviewDialog(page);
      await expect(review.getByTestId('review-goods-outcome')).toHaveText(NEVER_LEFT);
      await expect(review.getByTestId('review-goods-reference')).toHaveCount(0);
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;
      await expect(page.getByTestId('note-data')).toContainText(NEVER_LEFT);
      await expect(page.getByTestId('note-data')).not.toContainText('Recepción o acta');
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });

  test('TC-SAL-036-71 on screen: units still with the customer stop the form', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 2 }] });
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      await chooseReason(page, 'Anulación de la factura');
      await page.getByTestId('note-reason').getByRole('textbox').fill('El cliente se quedó con una unidad');
      let sent = 0;
      page.on('request', (request) => (sent += request.method() === 'POST' && request.url().includes('/sale-notes/') ? 1 : 0));
      await answerGoods(page, WITH_CUSTOMER);
      await expect(page.getByTestId('goods-with-customer')).toContainText('Haga una devolución parcial');
      await expect(page.getByTestId('goods-reference')).toHaveCount(0);
      await expect(page.getByTestId('send-blocked')).toContainText('unidades que siguen con el cliente');
      await expect(page.getByTestId('send-note').locator('button')).toBeDisabled();
      // Enter does not get around the disabled button.
      await page.getByTestId('note-date').getByRole('textbox').press('Enter');
      expect(sent).toBe(0);

      // The advice followed: a return of what did come back, and the warehouse's word on it.
      await chooseReason(page, 'Devolución de mercadería');
      await page.getByTestId('line-quantity').first().getByRole('textbox').fill('1');
      await answerGoods(page, RECEIVED, 'RB-36-071');
      await expect(page.getByTestId('send-blocked')).toHaveText('');
      await expect(page.getByTestId('send-note').locator('button')).toBeEnabled();
    } finally {
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
    }
  });

  test('TC-SAL-036-72 on screen: a cash refund at the till takes goods back with no receipt', async ({ page, browser }) => {
    test.setTimeout(180_000);
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    await closeOpenSessions(page);
    try {
      await openSession(page);
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CONTADO', lines: [{ code: SALE_PRODUCT, units: 2 }] });
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      await page.getByTestId('line-quantity').first().getByRole('textbox').fill('1');
      // Optional here, so it carries no asterisk.
      await expect(page.getByTestId('goods-reference').locator('.required-mark, .mat-mdc-form-field-required-marker')).toHaveCount(0);
      await answerGoods(page, RECEIVED);
      await page.getByTestId('note-reason').getByRole('textbox').fill('Devolución en caja sin constancia');
      await page.getByTestId('send-note').click();
      const review = reviewDialog(page);
      await expect(review.getByTestId('review-goods-outcome')).toHaveText(RECEIVED);
      await expect(review.getByTestId('review-goods-reference')).toHaveCount(0);
      await review.getByRole('button', { name: 'Solicitar', exact: true }).click();
      await supervisorSigns(page, 'Reintegro de mercadería revisado en la prueba e2e');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;
      await expect(page.getByTestId('note-status')).toHaveText('Autorizada');
      await expect(page.getByTestId('note-data')).toContainText(RECEIVED);
      await expect(page.getByTestId('note-data')).not.toContainText('Recepción o acta');
    } finally {
      try {
        if (noteId) {
          // As TC-SAL-036-67: a till refund is certified by the worker, and only then can the note be cancelled.
          await expect
            .poll(
              async () => ((await (await admin.request.get(`${SALE_NOTES}/${noteId}`)).json()) as { fel: { status: string } }).fel.status,
              { timeout: 100_000, intervals: [5_000] }
            )
            .toBe('CERTIFICADO');
          await voidNote(admin, noteId);
        }
        await voidSales(finance, [sale?.id ?? null]);
      } finally {
        await closeOpenSessions(page);
        await finance.context().close();
        await admin.context().close();
      }
    }
  });

  test('TC-SAL-036-73 on screen: a discount asks nothing of the goods and sends nothing', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let noteId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await issueSale(page, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 1 }] });
      await page.goto(`/ventas/notas-de-credito-y-debito/nueva?venta=${sale.id}`);
      // A return is started and answered, then the reason changes: none of it travels.
      await page.getByTestId('line-all').first().click();
      await answerGoods(page, RECEIVED, 'RB-36-073');
      await chooseReason(page, 'Descuento posterior');
      await page.getByTestId('line-amount').first().locator('input').fill('1.00');
      await expect(page.getByTestId('note-goods')).toHaveCount(0);
      await page.getByTestId('note-reason').getByRole('textbox').fill('Descuento sobre un bien');
      const bodies: Record<string, unknown>[] = [];
      page.on('request', (request) => {
        if (request.method() === 'POST' && request.url().includes('/sale-notes/credit')) bodies.push(request.postDataJSON());
      });
      await page.getByTestId('send-note').click();
      await expect(reviewDialog(page).getByTestId('posting-total')).toHaveText('Q 1.00');
      await expect(reviewDialog(page).getByTestId('review-goods')).toHaveCount(0);
      await confirmDialog(page, 'Solicitar');
      await expect(page).toHaveURL(/\/ventas\/notas-de-credito-y-debito\/[0-9a-f-]{36}$/);
      noteId = page.url().split('/').pop() ?? null;
      expect(bodies).toHaveLength(2);
      for (const body of bodies) expect(Object.keys(body).filter((key) => key.startsWith('goods'))).toEqual([]);
      await expect(page.getByTestId('note-data')).toBeVisible();
      await expect(page.getByTestId('note-data')).not.toContainText('Mercadería');
      await expect(page.getByTestId('note-data')).not.toContainText('Recepción o acta');
    } finally {
      await withdrawNotes(page, [noteId]);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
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

/**
 * The page's next readings of the sale carry [patch]: the seeds hold no sale that waits for the certifier, is past a term or sells an
 * asset, and the simulated certifier has no HTTP control. The server's data is not touched.
 */
async function readAs(page: Page, id: string, patch: Record<string, unknown>): Promise<void> {
  const url = `**/api/v1/sales/${id}`;
  await page.unroute(url);
  await page.route(url, async (route) => {
    const answer = await route.fetch();
    await route.fulfill({ response: answer, json: { ...((await answer.json()) as object), ...patch } });
  });
  await page.goto(`/ventas/${id}`);
}

/** An advance of Q112.00 to the seeded credit customer, received in cash (UC-SAL-003 A18). */
async function issueAdvance(page: Page): Promise<string> {
  const customer = await customerByName(page, CREDIT_CUSTOMER);
  const branch = await branchId(page, SALE_BRANCH);
  await ensureCashSession(page, branch);
  const answer = await page.request.post('/api/v1/sales', {
    data: {
      kind: 'ANTICIPO',
      customerId: customer.id,
      saleDate: today(),
      branchId: branch,
      costCenterId: await dimensionId(page, 'cost-centers', COST_CENTER.code),
      businessLineId: await dimensionId(page, 'business-lines', BUSINESS_LINE.code),
      condition: 'CONTADO',
      receivedIn: { kind: 'CASH' },
      lines: [{ description: 'Anticipo de evento e2e', amount: 11200 }]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`issuing an advance answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { id: string }).id;
}

const NOTE_BUTTONS = ['create-credit-note', 'create-debit-note'] as const;
const ACTIONS = [...NOTE_BUTTONS, 'void-sale'] as const;
const LINES = ['credit-note-blocked', 'debit-note-blocked', 'notes-blocked', 'note-late', 'actions-blocked'] as const;
const VOID_LINES = ['window-closed', 'void-barred', 'void-blocked'] as const;

test.describe('UC-SAL-002 Why an action is not available (V344 N-110)', () => {
  test('TC-SAL-002-30 the sale page keeps the action, disabled, with its reason', async ({ page, browser }) => {
    test.setTimeout(180_000);
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const auditor = await personPage(browser, USERS.auditor);
    let saleId: string | null = null;
    let ownId: string | null = null;
    let advanceId: string | null = null;
    let noteId: string | null = null;
    const button = (id: (typeof ACTIONS)[number]) => admin.getByTestId(id).getByRole('button');
    const none = async (on: Page, ids: readonly string[]) => {
      for (const id of ids) await expect(on.getByTestId(id)).toHaveCount(0);
    };
    try {
      const sale = await creditSale(page, 1);
      saleId = sale.id;

      // Available: every button, and no line.
      await admin.goto(`/ventas/${sale.id}`);
      for (const id of ACTIONS) await expect(button(id)).toBeEnabled();
      await none(admin, [...LINES, ...VOID_LINES, 'balance-cuts']);

      // Not certified yet.
      await readAs(admin, sale.id, { felStatus: 'PENDIENTE', voidableUntil: null });
      for (const id of ACTIONS) await expect(button(id)).toBeDisabled();
      await expect(admin.getByTestId('notes-blocked')).toHaveText(/Notas de crédito y de débito: la factura aún no está certificada\./);
      await expect(admin.getByTestId('void-blocked')).toHaveText(/Anular venta: la factura aún no está certificada\./);

      // Being voided: said once.
      await readAs(admin, sale.id, { felStatus: 'ANULACION_PENDIENTE', voidableUntil: null });
      for (const id of ACTIONS) await expect(button(id)).toBeDisabled();
      await expect(admin.getByTestId('actions-blocked')).toContainText('La anulación está pendiente del certificador');
      await none(admin, ['notes-blocked', ...VOID_LINES]);

      // A sale of fixed assets takes no note; it can be voided.
      await readAs(admin, sale.id, { assetSale: true });
      for (const id of NOTE_BUTTONS) await expect(button(id)).toBeDisabled();
      await expect(admin.getByTestId('notes-blocked')).toContainText('la factura es una venta de activos fijos');
      await expect(button('void-sale')).toBeEnabled();

      // Past the 60 days a note is still requested, dated within them; past the void's term it is not voided.
      const old = { saleDate: '2026-01-02', voidableUntil: '2026-01-31' };
      await readAs(admin, sale.id, old);
      for (const id of NOTE_BUTTONS) await expect(button(id)).toBeEnabled();
      await expect(admin.getByTestId('note-late')).toContainText('solo se puede fechar hasta el 03/03/2026');
      await expect(button('void-sale')).toBeDisabled();
      await expect(admin.getByTestId('window-closed')).toHaveText(
        /El plazo para anular el DTE venció el 31\/01\/2026: corresponde una nota de crédito\./
      );
      await readAs(admin, sale.id, { ...old, assetSale: true });
      await expect(admin.getByTestId('window-closed')).toHaveText(/El plazo para anular el DTE venció el 31\/01\/2026\.$/);
      await admin.unroute(`**/api/v1/sales/${sale.id}`);

      // Fully credited: said with the note still pending, which does not stop the void.
      noteId = (await requestDiscountNote(page, sale, sale.total)).id;
      await admin.goto(`/ventas/${sale.id}`);
      await expect(button('create-credit-note')).toBeDisabled();
      await expect(admin.getByTestId('credit-note-blocked')).toContainText('Nota de crédito: no queda nada por acreditar.');
      await expect(button('create-debit-note')).toBeEnabled();
      await expect(button('void-sale')).toBeEnabled();

      // Authorised, the note stands: no void, and the balance says what lowered it, not "Pagada".
      const authorised = await finance.request.post(`${SALE_NOTES}/${noteId}/authorize`, {
        headers: await headers(finance, { 'If-Match': `"${(await noteOf(finance, noteId)).version}"` })
      });
      expect(authorised.ok()).toBe(true);
      const { number } = await noteOf(finance, noteId);
      await admin.goto(`/ventas/${sale.id}`);
      await expect(button('void-sale')).toBeDisabled();
      await expect(admin.getByTestId('void-blocked')).toContainText(`la factura tenga notas vigentes (${number}).`);
      await expect(admin.getByTestId('sale-balance')).toHaveText('Q 0.00');
      await expect(admin.getByTestId('balance-cuts')).toHaveText('Rebajado por notas de crédito.');
      await expect(admin.getByTestId('sale-paid')).toHaveCount(0);
      // "Facturas de venta" neither: the list reads what the receipts applied too.
      const listed = admin.waitForResponse((response) => response.url().includes('/api/v1/sales?') && response.ok());
      await admin.goto(`/ventas?cliente=${sale.customer.id}`);
      await listed;
      const row = admin.getByTestId('sales').locator(`tr[data-number="${sale.number}"]`);
      await expect(row.getByTestId('sale-balance')).toHaveText('0.00');
      await expect(row.getByTestId('sale-paid')).toHaveCount(0);
      await admin.goto(`/ventas/${sale.id}`);

      // Without the permission no button and no line.
      await auditor.goto(`/ventas/${sale.id}`);
      await expect(auditor.getByTestId('balance-cuts')).toBeVisible();
      await none(auditor, [...ACTIONS, ...LINES, ...VOID_LINES]);

      // Voided, the state's banner says it: no button and no line.
      await voidNote(admin, noteId);
      await voidSales(finance, [sale.id]);
      await admin.goto(`/ventas/${sale.id}`);
      await expect(admin.getByTestId('state-note')).toContainText('Anulada el');
      await none(admin, [...ACTIONS, ...LINES, ...VOID_LINES]);

      // An advance takes a credit note and no debit note.
      advanceId = await issueAdvance(page);
      await admin.goto(`/ventas/${advanceId}`);
      await expect(button('create-credit-note')).toBeEnabled();
      await expect(button('create-debit-note')).toBeDisabled();
      await expect(admin.getByTestId('debit-note-blocked')).toContainText('la factura es un anticipo o aplica anticipos');

      // Its issuer does not void it (BR-APR-007).
      ownId = (await creditSale(admin, 1)).id;
      await admin.goto(`/ventas/${ownId}`);
      await expect(button('void-sale')).toBeDisabled();
      await expect(admin.getByTestId('void-barred')).toContainText('debe anularla otra persona');
    } finally {
      await withdrawNotes(page, [noteId]);
      if (noteId) await voidNote(admin, noteId);
      await voidSales(finance, [saleId, ownId, advanceId]);
      for (const person of [finance, admin, auditor]) await person.context().close();
    }
  });
});
