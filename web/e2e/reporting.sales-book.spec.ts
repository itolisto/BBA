import { expect, test } from '@playwright/test';
import { today } from './support/api';
import {
  CREDIT_CUSTOMER,
  SALE_PRODUCT,
  SALE_SERVICE,
  customerByName,
  finalConsumerId,
  issueSale,
  saleOf,
  voidSales
} from './support/sales';
import { actOnCustomer, requestCustomer } from './support/customers';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// Two sales the spec issues and the certifier simulator certifies this month, one of them voided at once: the book lists both, the
// voided one as "Anulada" (UC-SAL-005). Earlier specs' sales of the month are in the book too (voided), so the spec finds its rows by
// their number and reads the footer's counts from the API's summary, never as fixed numbers. The other sale is voided in `finally`.

test.describe('UC-SAL-005 Sales book of a month', () => {
  test('TC-SAL-005-01 book on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let kept: string | null = null;
    let voided: string | null = null;
    let person: string | null = null;
    try {
      // T-AR (BR-CLI-002 as revised): a person identified by a CUI, invoiced with it; the book says so ("CUI" before it).
      const cui = '0' + String(Date.now()).slice(-12);
      const customer = await requestCustomer(await personPage(browser, USERS.sales2), `Persona CUI ${Date.now()}`, {
        nit: cui,
        idKind: 'CUI',
        customerType: 'PERSONA',
        segment: 'PUBLICO'
      });
      await actOnCustomer(await personPage(browser, USERS.salesReviewer2), customer.id, 'validate');
      await actOnCustomer(await personPage(browser, USERS.commercial2), customer.id, 'approve');
      const toPerson = await issueSale(seller, {
        customerId: customer.id,
        condition: 'CONTADO',
        lines: [{ code: SALE_SERVICE, units: 1 }]
      });
      person = toPerson.id;
      expect(toPerson.receiver).toMatchObject({ nit: cui, idKind: 'CUI' });
      const credit = await issueSale(seller, {
        customerId: (await customerByName(seller, CREDIT_CUSTOMER)).id,
        condition: 'CREDITO',
        lines: [
          { code: SALE_PRODUCT, units: 1 },
          { code: SALE_SERVICE, units: 1 }
        ]
      });
      kept = credit.id;
      const cash = await issueSale(seller, {
        customerId: await finalConsumerId(seller),
        condition: 'CONTADO',
        lines: [{ code: SALE_PRODUCT, units: 1 }]
      });
      voided = cash.id;
      await voidSales(finance, [cash.id]);
      expect((await saleOf(finance, cash.id)).felStatus).toBe('ANULADO');
      const [year, month] = today().split('-').map(Number);
      const summary = (
        (await (await page.request.get(`/api/v1/reports/sales-book?year=${year}&month=${month}&size=1`)).json()) as {
          summary: { validCount: number; cancelledCount: number };
        }
      ).summary;

      await openMenuEntry(page, 'sales-book');
      await expect(page.getByRole('heading', { name: 'Libro de ventas', level: 1 })).toBeVisible();
      const book = page.getByTestId('sales-book');
      const live = book.locator(`tr[data-number="${credit.number}"]`);
      await expect(live.getByTestId('row-dte')).toHaveText(credit.fel.number!);
      await expect(live.getByTestId('row-series')).toHaveText(credit.fel.series!);
      await expect(live.getByTestId('row-cancelled')).toHaveCount(0);
      const annulled = book.locator(`tr[data-number="${cash.number}"]`);
      await expect(annulled.getByTestId('row-dte')).toHaveText(cash.fel.number!);
      await expect(annulled.getByTestId('row-cancelled')).toHaveText('Anulada');
      await expect(annulled.getByTestId('row-total')).toHaveText('—');
      await expect(book.locator(`tr[data-number="${toPerson.number}"]`).getByTestId('receiver-id')).toContainText(`CUI`);
      await expect(book.locator(`tr[data-number="${toPerson.number}"]`).getByTestId('receiver-id')).toContainText(cui);
      await expect(live.getByTestId('receiver-id')).not.toContainText('CUI');
      await expect(page.getByTestId('book-footer')).toContainText(
        `TOTALES · ${summary.validCount} VIGENTES · ${summary.cancelledCount} ANULADAS`
      );

      // The CSV is the same month, as a file (UC-SAL-005 A1).
      const download = page.waitForEvent('download');
      await page.getByTestId('csv').getByRole('button').click();
      expect((await download).suggestedFilename()).toBe(`libro-de-ventas-${year}-${String(month).padStart(2, '0')}.csv`);

      // The print layout: the heading with the company, the book and the month; the actions are not on paper.
      await page.emulateMedia({ media: 'print' });
      await expect(page.getByTestId('print-head')).toContainText('Empresa Demo, S.A.');
      await expect(page.getByTestId('print-head')).toContainText('REGISTRO DE VENTAS · OPERACIÓN DEL MES');
      await expect(page.getByTestId('csv')).toBeHidden();
      await page.emulateMedia({ media: 'screen' });

      // A row's internal number opens the sale (the accountant reads the sales).
      await live.getByTestId('sale-link').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/${credit.id}$`));
      await expect(page.getByRole('heading', { name: credit.number, level: 1 })).toBeVisible();
    } finally {
      await voidSales(finance, [voided, kept, person]);
    }
  });
});
