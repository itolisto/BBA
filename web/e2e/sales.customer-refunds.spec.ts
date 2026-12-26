import { type Page, expect, test } from '@playwright/test';
import { headers, today } from './support/api';
import { openMenuEntry } from './support/menu';
import { confirmDialog } from './support/purchase-orders';
import { type ReceiptJson, recordReceipt, voidReceipts } from './support/receipts';
import { CREDIT_CUSTOMER, SALE_SERVICE, type SaleJson, customerByName, issueSale, money, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { PAYING_BANK, payingBankId } from './support/supplier-payments';
import { personPage } from './support/suppliers';

// V344 T-REF part 5b, the refunds to customers (UC-SAL-060..067): the whole path on screen. The seller (ventas@) issues a credit sale
// of the delivery service; the treasurer (tesoreria@) records the transfer that collects it in full; the seller requests a discount
// note and the finance manager (finanzas@) authorises it, so its amount is owed to the customer; the treasurer prepares the
// refund; the finance manager approves it; the accountant (contador@), neither of the two, voids it. Everything is taken back in
// `finally`: the refund, the note (by the administrator, neither its requester nor its authoriser), the receipt and the sale. A refund
// is never deleted: it keeps its RCL number, and the voided transfer frees its reference.

const SALE_NOTES = '/api/v1/sale-notes';
const REFUNDS = '/api/v1/customer-refunds';
const RECEIPTS = '/api/v1/receipts';
const OWED = 1500;

interface DocumentJson {
  readonly id: string;
  readonly number: string;
  readonly status: string;
  readonly version: number;
}

async function read(page: Page, path: string): Promise<DocumentJson> {
  return (await (await page.request.get(path)).json()) as DocumentJson;
}

/** What the company owes the customer back, in cents, as UC-CLI-002 answers it for [page]'s user. */
async function refundsOwed(page: Page, customerId: string): Promise<number> {
  const answer = await page.request.get(`/api/v1/customers/${customerId}`);
  return ((await answer.json()) as { refundsOwed?: number }).refundsOwed ?? 0;
}

/** A write on a document at its current version, as [page]'s user; a refusal stops the test with its body. */
async function act(page: Page, path: string, action: string, data?: Record<string, unknown>): Promise<void> {
  const document = await read(page, path);
  const answer = await page.request.post(`${path}/${action}`, {
    ...(data ? { data } : {}),
    headers: await headers(page, { 'If-Match': `"${document.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} of ${document.number} answered ${answer.status()}: ${await answer.text()}`);
}

/** A DESCUENTO note of [amount] cents on the sale's first line, requested through the API (UC-SAL-036). */
async function requestNote(page: Page, sale: SaleJson, amount: number): Promise<string> {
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
  return ((await answer.json()) as DocumentJson).id;
}

/** A transfer refunding all of [OWED], prepared through the API as [page]'s user (UC-SAL-063); answers its id. */
async function prepareRefund(page: Page, sale: SaleJson): Promise<string> {
  const answer = await page.request.post(REFUNDS, {
    data: {
      saleId: sale.id,
      amount: OWED,
      refundDate: today(),
      method: 'TRANSFERENCIA',
      bankAccountId: await payingBankId(page),
      reference: `RCL-E2E-${Date.now()}`
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`preparing a refund answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as DocumentJson).id;
}

test.describe('UC-SAL-060 to UC-SAL-067 A refund to a customer', () => {
  test('TC-SAL-064-10 TC-SAL-060-02 TC-REP-004-38 prepare, approve, print and void a refund on screen', async ({ page, browser }) => {
    test.slow();
    await signIn(page, USERS.treasury);
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    const admin = await personPage(browser, USERS.admin);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    let noteId: string | null = null;
    let refundId: string | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      // What the company already owes this customer on other sales, so that the figure on its page is checked over it (UC-CLI-002).
      const owedBefore = await refundsOwed(page, customer.id);
      sale = await issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units: 2 }] });
      // The sale is collected in full first, so the whole of the note is owed back to the customer (BR-SAL-050).
      receipt = await recordReceipt(page, { customerId: customer.id, applications: [{ saleId: sale.id, amount: sale.total }] });
      noteId = await requestNote(seller, sale, OWED);
      await act(finance, `${SALE_NOTES}/${noteId}`, 'authorize');

      // The customer's page says what is owed back to it, apart from the balance, and links to "Por reembolsar" for it.
      await page.goto(`/socios/clientes/${customer.id}`);
      await expect(page.getByTestId('refunds-owed')).toHaveText(`Q ${money(owedBefore + OWED)}`);
      await expect(page.getByTestId('customer-refunds-link')).toHaveAttribute(
        'href',
        `/ventas/reembolsos?vista=porReembolsar&cliente=${customer.id}`
      );

      // The sale's page says what is owed back once and links to the form; with no refund yet it has no card for them.
      await page.goto(`/ventas/${sale.id}`);
      await expect(page.getByTestId('refund-owed')).toHaveText(`Q ${money(OWED)}`);
      await expect(page.getByText('Por devolver al cliente', { exact: true })).toHaveCount(1);
      await expect(page.getByTestId('sale-refunds')).toHaveCount(0);
      await page.getByTestId('prepare-refund-link').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/reembolsos/nuevo\\?venta=${sale.id}$`));

      // "Por reembolsar" lists the sale with what it owes; "Preparar reembolso" opens the form filled with all of it.
      await openMenuEntry(page, 'customer-refunds');
      await expect(page.getByRole('heading', { name: 'Reembolsos a clientes', level: 1 })).toBeVisible();
      await page.getByTestId('tab-porReembolsar').click();
      const owing = page.getByTestId('refund-payables').locator(`tbody tr[data-number="${sale.number}"]`);
      await expect(owing.getByTestId('payable-owed')).toHaveText(money(OWED));
      await owing.getByTestId('prepare-refund').click();
      await expect(page.getByRole('heading', { name: 'Preparar reembolso', level: 1 })).toBeVisible();
      await expect(page.getByTestId('refund-amount').locator('input')).toHaveValue(money(OWED));
      await page.getByTestId('refund-bank').getByRole('combobox').click();
      await page.getByRole('option', { name: new RegExp(PAYING_BANK) }).click();
      await page.getByTestId('refund-reference').locator('input').fill(`RCL-E2E-${Date.now()}`);
      await page.getByTestId('send-refund').click();
      await confirmDialog(page, 'Preparar');
      await expect(page).toHaveURL(/\/ventas\/reembolsos\/[0-9a-f-]{36}$/);
      refundId = page.url().split('/').pop()!;
      await expect(page.getByTestId('refund-status')).toHaveText('Pendiente de aprobación');
      // The preparer does not approve (BR-APR-002).
      await expect(page.getByTestId('approve-refund')).toHaveCount(0);
      const number = (await read(page, `${REFUNDS}/${refundId}`)).number;

      // "Por atender" tells the finance manager, and its line opens the pending refunds (UC-REP-004); the control
      // centre counts it among the documents in approval (UC-REP-006).
      await finance.goto('/reportes/centro-de-control');
      const inApproval = finance.getByTestId('waiting').locator('li[data-row="approvals-CUSTOMER_REFUND"]');
      await expect(inApproval).toContainText('Reembolsos a clientes por aprobar');
      await expect(inApproval.getByTestId('waiting-count')).toHaveText('1');
      await finance.goto('/por-atender');
      const waiting = finance.getByTestId('pending').locator('li[data-kind="CUSTOMER_REFUND_APPROVAL"]');
      await expect(waiting.getByTestId('pending-link')).toHaveText('Reembolsos a clientes por aprobar');
      await expect(waiting.getByTestId('pending-count')).toHaveText('1');
      await waiting.getByTestId('pending-link').click();
      await expect(finance).toHaveURL(/\/ventas\/reembolsos\?estado=PENDIENTE$/);
      await finance.getByTestId('refunds').locator(`tbody tr[data-number="${number}"]`).getByTestId('refund-link').click();

      // Another person approves it: it posts, and the sale owes nothing back.
      await expect(finance).toHaveURL(new RegExp(`/ventas/reembolsos/${refundId}$`));
      await finance.getByTestId('approve-refund').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(finance.getByText(`Se aprobó y contabilizó el reembolso ${number}.`)).toBeVisible();
      await expect(finance.getByTestId('refund-status')).toHaveText('Contabilizado');
      await expect(finance.getByTestId('entry-link')).toBeVisible();

      // The printed voucher has its heading and its signature lines.
      await finance.emulateMedia({ media: 'print' });
      await expect(finance.getByTestId('print-head')).toContainText(number);
      await expect(finance.getByText('Recibí conforme')).toBeVisible();
      await finance.emulateMedia({ media: 'screen' });
      // Decided, it no longer waits.
      await finance.goto('/por-atender');
      await expect(
        finance.getByTestId('pending-nothing').or(finance.getByTestId('pending').locator('li[data-kind]').first())
      ).toBeVisible();
      await expect(finance.locator('li[data-kind="CUSTOMER_REFUND_APPROVAL"]')).toHaveCount(0);

      // Fully refunded, the sale's page no longer says anything is owed and still lists the refund (UC-SAL-002).
      await page.goto(`/ventas/${sale.id}`);
      const listed = page.getByTestId('sale-refunds').locator(`tbody tr[data-number="${number}"]`);
      await expect(listed.getByTestId('sale-refund-status')).toHaveText('Contabilizado');
      await expect(listed.getByTestId('sale-refund-amount')).toHaveText(money(OWED));
      await expect(listed.getByTestId('sale-refund-link')).toHaveAttribute('href', `/ventas/reembolsos/${refundId}`);
      await expect(page.getByTestId('refund-owed')).toHaveCount(0);
      // One page of them: the card needs no link to the list.
      await expect(page.getByTestId('sale-refunds-link')).toHaveCount(0);
      // The customer is owed again only what it was before this sale.
      await page.goto(`/socios/clientes/${customer.id}`);
      await expect(page.getByTestId('receivables-balance')).toBeVisible();
      if (owedBefore > 0) await expect(page.getByTestId('refunds-owed')).toHaveText(`Q ${money(owedBefore)}`);
      else await expect(page.getByTestId('refunds-owed')).toHaveCount(0);

      // TC-SAL-060-02: the list shows it, and "Por reembolsar" no longer lists the sale.
      await page.goto('/ventas/reembolsos');
      const row = page.getByTestId('refunds').locator(`tbody tr[data-number="${number}"]`);
      await expect(row.getByTestId('refund-status')).toHaveText('Contabilizado');
      await expect(row.getByTestId('refund-amount')).toHaveText(money(OWED));
      await page.goto(`/ventas/reembolsos?vista=porReembolsar&q=${sale.number}`);
      await expect(page.getByRole('heading', { name: 'Reembolsos a clientes', level: 1 })).toBeVisible();
      await expect(page.getByTestId('refund-payables').locator(`tbody tr[data-number="${sale.number}"]`)).toHaveCount(0);

      // A receipt of a refunded sale is not voided, and the page says which refund holds it (BR-SAL-052).
      await finance.goto(`/ventas/cobros/${receipt.id}`);
      await finance.getByTestId('void-receipt').click();
      const dialog = finance.getByRole('dialog');
      await dialog.getByRole('textbox').fill('Prueba de la retención e2e');
      await dialog.getByRole('button', { name: 'Anular cobro', exact: true }).click();
      await expect(dialog).toContainText(number);
      await dialog.getByRole('button', { name: 'Cancelar', exact: true }).click();

      // A third person voids it.
      await accountant.goto(`/ventas/reembolsos/${refundId}`);
      await accountant.getByTestId('void-refund').click();
      await confirmDialog(accountant, 'Anular reembolso', 'La transferencia no salió (prueba e2e).');
      await expect(accountant.getByTestId('refund-status')).toHaveText('Anulado');
      await expect(accountant.getByTestId('reversal-link')).toBeVisible();
    } finally {
      if (refundId) {
        const refund = await read(page, `${REFUNDS}/${refundId}`);
        if (refund.status === 'PENDIENTE') await act(page, `${REFUNDS}/${refundId}`, 'withdraw');
        if (refund.status === 'CONTABILIZADO') await act(accountant, `${REFUNDS}/${refundId}`, 'void', { reason: 'Limpieza e2e' });
      }
      if (noteId && (await read(admin, `${SALE_NOTES}/${noteId}`)).status === 'AUTORIZADA') {
        await act(admin, `${SALE_NOTES}/${noteId}`, 'void', { reason: 'Limpieza de la prueba e2e' });
      }
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
      for (const person of [seller, finance, accountant, admin]) await person.context().close();
    }
  });

  test('TC-SAL-064-12 collect, void the sale and refund what was collected', async ({ page, browser }) => {
    test.slow();
    await signIn(page, USERS.treasury);
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    let refundId: string | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      sale = await issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units: 2 }] });
      receipt = await recordReceipt(page, { customerId: customer.id, applications: [{ saleId: sale.id, amount: sale.total }] });

      // Voiding a collected sale says what stays owed to the customer (UC-SAL-004 A7).
      await finance.goto(`/ventas/${sale.id}`);
      await finance.getByTestId('void-sale').getByRole('button').click();
      await expect(finance.getByRole('dialog')).toContainText(`Q ${money(sale.total)} cobrados quedarán por devolver al cliente.`);
      await confirmDialog(finance, 'Anular venta', 'Servicio no prestado (prueba e2e).');
      await expect(finance.getByText(`Se anuló la factura ${sale.number} y se canceló su DTE.`)).toBeVisible();
      await expect(finance.getByTestId('refund-owed')).toHaveText(`Q ${money(sale.total)}`);

      // The receipt stays posted, and the whole of it is prepared and approved as any refund.
      const prepared = await page.request.post(REFUNDS, {
        data: {
          saleId: sale.id,
          amount: sale.total,
          refundDate: today(),
          method: 'TRANSFERENCIA',
          bankAccountId: await payingBankId(page),
          reference: `RCL-E2E-${Date.now()}`
        },
        headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
      });
      expect(prepared.status(), await prepared.text()).toBe(201);
      refundId = ((await prepared.json()) as DocumentJson).id;
      await act(finance, `${REFUNDS}/${refundId}`, 'approve');

      await page.goto(`/ventas/${sale.id}`);
      await expect(page.getByTestId('refund-owed')).toHaveCount(0);
      await page.goto(`/ventas/reembolsos?vista=porReembolsar&q=${sale.number}`);
      await expect(page.getByRole('heading', { name: 'Reembolsos a clientes', level: 1 })).toBeVisible();
      await expect(page.getByTestId('refund-payables').locator(`tbody tr[data-number="${sale.number}"]`)).toHaveCount(0);
    } finally {
      if (refundId) {
        const refund = await read(page, `${REFUNDS}/${refundId}`);
        if (refund.status === 'PENDIENTE') await act(page, `${REFUNDS}/${refundId}`, 'withdraw');
        if (refund.status === 'CONTABILIZADO') await act(accountant, `${REFUNDS}/${refundId}`, 'void', { reason: 'Limpieza e2e' });
      }
      // Before part of the path ran the sale may still be live: the receipt first, then the sale.
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
      for (const person of [seller, finance, accountant]) await person.context().close();
    }
  });

  test('TC-SAL-064-11 "Aprobar" is disabled, with the reason, for the preparer and for who confirmed its cheque', async ({
    page,
    browser
  }) => {
    test.slow();
    // The administrator holds every code, so only who they are on the refund keeps the button disabled.
    await signIn(page, USERS.admin);
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    let noteId: string | null = null;
    let refundId: string | null = null;
    // Who prepared the refund that may still be pending, so that `finally` withdraws it.
    let preparer = treasury;
    let confirmed = false;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      sale = await issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units: 2 }] });
      receipt = await recordReceipt(treasury, {
        customerId: customer.id,
        applications: [{ saleId: sale.id, amount: sale.total }],
        form: 'CHEQUE',
        reference: `${Date.now()}`
      });
      noteId = await requestNote(seller, sale, OWED);
      await act(finance, `${SALE_NOTES}/${noteId}`, 'authorize');
      await act(page, `${RECEIPTS}/${receipt.id}`, 'confirm-cheque', { fundsReleasedOn: today() });
      confirmed = true;

      // Prepared by the treasurer: the administrator, who confirmed the cheque, is told why they may not approve it (BR-SAL-053).
      refundId = await prepareRefund(treasury, sale);
      await page.goto(`/ventas/reembolsos/${refundId}`);
      await expect(page.getByTestId('approve-refund').locator('button')).toBeDisabled();
      await expect(page.getByTestId('approve-barred')).toContainText('Usted confirmó los fondos de un cheque');
      await expect(page.getByTestId('reject-refund').locator('button')).toBeEnabled();
      await act(treasury, `${REFUNDS}/${refundId}`, 'withdraw');

      // Prepared by the administrator: neither approves nor rejects, and withdraws (BR-APR-002).
      refundId = await prepareRefund(page, sale);
      preparer = page;
      await page.goto(`/ventas/reembolsos/${refundId}`);
      await expect(page.getByTestId('approve-refund').locator('button')).toBeDisabled();
      await expect(page.getByTestId('approve-barred')).toContainText('Usted lo registró: debe decidirlo otra persona');
      await expect(page.getByTestId('reject-refund').locator('button')).toBeDisabled();
      await expect(page.getByTestId('withdraw-refund').locator('button')).toBeEnabled();
    } finally {
      if (refundId && (await read(page, `${REFUNDS}/${refundId}`)).status === 'PENDIENTE')
        await act(preparer, `${REFUNDS}/${refundId}`, 'withdraw');
      if (noteId && (await read(page, `${SALE_NOTES}/${noteId}`)).status === 'AUTORIZADA') {
        await act(page, `${SALE_NOTES}/${noteId}`, 'void', { reason: 'Limpieza de la prueba e2e' });
      }
      if (confirmed && receipt) await act(page, `${RECEIPTS}/${receipt.id}`, 'unconfirm-cheque');
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
      for (const person of [seller, finance, treasury]) await person.context().close();
    }
  });
});
