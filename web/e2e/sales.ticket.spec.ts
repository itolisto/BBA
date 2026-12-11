import { expect, test } from '@playwright/test';
import { closeOpenSessions, counterSale, openSession } from './support/cash';
import { money, saleOf, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

/**
 * Slice 15b stage 6 (D9; UC-SAL-002 A3): the sale's ticket, printed through the browser as a quote prints. The seeded cashier sells by
 * card at the counter (its voucher's reference) and prints the ticket from the sale's page; the browser's print is replaced so the
 * spec reads the ticket in the print media instead of a dialog. The session is closed balanced and the sale voided by the finance
 * manager afterwards.
 */
test.describe('UC-SAL-002 A3 The sale ticket', () => {
  test('TC-SAL-002-07 ticket print', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      await openSession(page);
      const issued = await counterSale(page, 2, 'CARD');
      ids.push(issued.id);
      const sale = (await saleOf(page, issued.id)) as unknown as {
        number: string;
        total: number;
        paymentReference: string;
        fel: { series: string | null; number: string | null };
      };

      await page.goto(`/ventas/${issued.id}`);
      await expect(page.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();
      // No ticket in the page until it prints.
      await expect(page.getByTestId('sale-ticket')).toHaveCount(0);
      // The print dialog is the browser's: the spec counts the calls instead (the page waits for `afterprint`, which never fires).
      await page.evaluate(() => {
        (window as unknown as { printed: number }).printed = 0;
        window.print = () => {
          (window as unknown as { printed: number }).printed += 1;
        };
      });
      await page.getByTestId('print-ticket').getByRole('button').click();
      await expect.poll(() => page.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(1);

      await page.emulateMedia({ media: 'print' });
      const ticket = page.getByTestId('sale-ticket');
      await expect(ticket).toBeVisible();
      await expect(page.getByTestId('print-ticket')).toBeHidden();
      if (sale.fel.series && sale.fel.number) {
        await expect(ticket.getByTestId('ticket-dte')).toHaveText(`Serie ${sale.fel.series} · Número ${sale.fel.number}`);
      }
      await expect(ticket.getByTestId('ticket-receiver')).toContainText('Consumidor Final');
      await expect(ticket.getByTestId('ticket-total')).toHaveText(`Q ${money(sale.total)}`);
      await expect(ticket.getByTestId('ticket-payment')).toContainText('Tarjeta');
      await expect(ticket.getByTestId('ticket-reference')).toHaveText(sale.paymentReference);
      await page.emulateMedia({ media: 'screen' });
    } finally {
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });
});
