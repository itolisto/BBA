import { expect, test } from '@playwright/test';
import { today } from './support/api';
import { actOnCustomer, requestCustomer } from './support/customers';
import { choose } from './support/inventory';
import { confirmDialog } from './support/purchase-orders';
import { receiptByReference, freshReceiptReference, voidReceipts } from './support/receipts';
import { SALE_SERVICE, type SaleJson, issueSale, money, saleOf, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { PAYING_BANK, payingBankId } from './support/supplier-payments';
import { personPage } from './support/suppliers';

// Slice 14f stage 4 (UC-SAL-009 A6, BR-SAL-035, BR-CLI-017): a receipt from an IVA withholding agent carries the IVA it withheld,
// with its certificate, on each sale it applies to. The spec makes its own agent customer through the API (a customer is never
// deleted, and no seeded customer's history moves): requested as an institutional credit customer marked an agent by the sales
// assistant, validated by the sales reviewer and approved by the commercial manager. In `finally` the finance manager, not the
// treasurer who recorded it, voids the receipt, then the sale; the fresh customer needs no unmarking.

/** a × b / c rounded half up, on integers (the page's rounding, receipt-rules.ts). */
const mulDivHalfUp = (a: number, b: number, c: number): number => Number((BigInt(a) * BigInt(b) * 2n + BigInt(c)) / (2n * BigInt(c)));

/** DD/MM/YYYY of an ISO date, as the screens write it. */
const shown = (iso: string): string => iso.split('-').reverse().join('/');

test.describe('UC-SAL-009 Record a receipt', () => {
  test('TC-SAL-009-27 the IVA withheld by an agent customer on screen', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const seller = await personPage(browser, USERS.sales);
    const reviewer = await personPage(browser, USERS.salesReviewer);
    const commercial = await personPage(browser, USERS.commercial);
    const finance = await personPage(browser, USERS.finance);
    const reference = freshReceiptReference();
    let sale: SaleJson | null = null;
    let receiptId: string | null = null;
    try {
      const customer = await requestCustomer(seller, `Agente de retención e2e ${Date.now()}`, {
        vatWithholdingAgent: true,
        creditEnabled: true,
        creditLimit: 1_000_000,
        creditDays: 30
      });
      await actOnCustomer(reviewer, customer.id, 'validate');
      expect((await actOnCustomer(commercial, customer.id, 'approve')).status).toBe('ACTIVO');
      // A credit sale of Q3,000.00 (120 deliveries of Q25.00): from Q2,500.00 the page suggests 15 % of its IVA (A6).
      sale = await issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units: 120 }] });
      const issued = sale;
      await expect.poll(async () => (await saleOf(seller, issued.id)).felStatus).toBe('CERTIFICADO');
      expect(sale.total).toBeGreaterThanOrEqual(250_000);
      const withheld = mulDivHalfUp(sale.vat, 1_500, 10_000);
      const received = sale.total - withheld;

      // From the sale's page: the sale's balance is applied, the suggested withholding settles part of it and the rest is received.
      await page.goto(`/ventas/cobros/nuevo?cliente=${customer.id}&venta=${sale.id}`);
      await expect(page.getByTestId('withholding-agent')).toBeVisible();
      const row = page.getByTestId('receipt-sales').locator(`tr[data-sale="${sale.number}"]`);
      const withholding = page.getByTestId('receipt-sales').locator(`tr[data-withholding="${sale.number}"]`);
      await expect(withholding.getByTestId('line-withheld').locator('input')).toHaveValue(money(withheld));
      await expect(withholding.getByTestId('line-withheld')).toContainText(`Sugerido Q ${money(withheld)}`);
      await expect(page.getByTestId('receipt-amount').locator('input')).toHaveValue(money(received));
      await expect(row.getByTestId('line-amount').locator('input')).toHaveValue(money(sale.total));

      await choose(page, page.getByTestId('receipt-form'), 'Transferencia');
      const bank = (await (await page.request.get(`/api/v1/bank-accounts/${await payingBankId(page)}`)).json()) as {
        name: string;
        bankName: string;
        accountNumber: string;
      };
      await choose(
        page,
        page.getByTestId('receipt-bank'),
        bank.name ? `${bank.name} · ${bank.bankName} ${bank.accountNumber}` : PAYING_BANK
      );
      await page.getByTestId('receipt-reference').getByRole('textbox').fill(reference);

      // Above the 15 % cap the field says the most it takes (E16).
      await withholding
        .getByTestId('line-withheld')
        .locator('input')
        .fill(money(withheld + 1));
      await withholding.getByTestId('line-withheld').locator('input').blur();
      await expect(withholding.getByTestId('line-withheld')).toContainText(`Hasta Q ${money(withheld)}`);
      await withholding.getByTestId('line-withheld').locator('input').fill(money(withheld));
      await withholding.getByTestId('line-withheld').locator('input').blur();
      // Without the certificate the receipt is not sent (E2).
      await page.getByTestId('send-receipt').getByRole('button').click();
      await expect(withholding.getByTestId('line-certificate-number')).toContainText('Escriba el número de la constancia.');
      await withholding.getByTestId('line-certificate-number').getByRole('textbox').fill('CR-E2E-1');
      await withholding.getByLabel('Fecha de la constancia').fill(shown(today()));
      await withholding.getByLabel('Fecha de la constancia').blur();
      await expect(page.getByTestId('applied-total')).toHaveText(`Q ${money(sale.total)}`);
      await expect(page.getByTestId('withheld-total')).toHaveText(`Q ${money(withheld)}`);
      await expect(page.getByTestId('unapplied-total')).toHaveText(`Q ${money(0)}`);

      await page.getByTestId('send-receipt').getByRole('button').click();
      await confirmDialog(page, 'Registrar cobro');
      await expect(page).toHaveURL(/\/ventas\/cobros\/[0-9a-f-]{36}$/);
      receiptId = (await receiptByReference(page, reference))?.id ?? null;
      await expect(page.getByTestId('receipt-amount')).toHaveText(`Q ${money(received)}`);
      await expect(page.getByTestId('receipt-vat-withheld')).toHaveText(`Q ${money(withheld)}`);
      const applied = page.getByTestId('receipt-applications').locator(`tr[data-sale="${sale.number}"]`);
      await expect(applied.getByTestId('line-amount')).toContainText(money(sale.total));
      await expect(applied.getByTestId('line-vat-withheld')).toContainText(`Q ${money(withheld)}`);
      await expect(applied.getByTestId('line-vat-withheld')).toContainText('CR-E2E-1');
      await expect(page.getByTestId('applications-total')).toHaveText(`Q ${money(sale.total)}`);
      // The sale is collected in full: its balance is 0.
      await expect(applied.getByTestId('line-balance')).toHaveText(money(0));

      // A receipt that withheld IVA stops the sale's void until it is voided (UC-SAL-004 E6).
      await finance.goto(`/ventas/${sale.id}`);
      await expect(finance.getByTestId('void-sale').getByRole('button')).toBeDisabled();
      await expect(finance.getByTestId('void-blocked')).toContainText('Un cobro retuvo IVA de esta factura: anule primero ese cobro.');
    } finally {
      receiptId ??= (await receiptByReference(finance, reference))?.id ?? null;
      await voidReceipts(finance, [receiptId]);
      await voidSales(finance, [sale?.id ?? null]);
      await finance.context().close();
      await commercial.context().close();
      await reviewer.context().close();
      await seller.context().close();
    }
  });
});
