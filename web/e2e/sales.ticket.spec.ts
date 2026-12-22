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

  test('TC-SAL-002-08 back from the sale and from its entry, and the focus after the ticket', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const reader = await personPage(browser, USERS.admin);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      await openSession(page);
      const issued = await counterSale(page, 1, 'CARD');
      ids.push(issued.id);
      const sale = (await saleOf(page, issued.id)) as unknown as { number: string };

      // Opened from the sales list with its query, "Volver" goes back to that list and its query.
      await reader.goto(`/ventas?q=${sale.number}`);
      await reader.getByTestId('sales').getByTestId('sale-link').click();
      await expect(reader.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();
      await reader.getByTestId('page-back').first().click();
      await expect(reader).toHaveURL(new RegExp(`/ventas\\?q=${sale.number}`));

      // The entry opens with a way back to the sale, and the focus returns to the link that opened it.
      await reader.getByTestId('sales').getByTestId('sale-link').click();
      await expect(reader.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();
      await reader.getByTestId('entry-link').click();
      await expect(reader).toHaveURL(/\/contabilidad\/partidas\/.+volver=/);
      const back = reader.getByTestId('back-entry');
      await expect(back).toContainText('Regresar al comprobante');
      await back.getByRole('button').click();
      await expect(reader).toHaveURL(new RegExp(`/ventas/${issued.id}$`));
      await expect(reader.getByTestId('entry-link')).toBeFocused();

      // Opened with no list behind it (a reload of the sale), "Volver" goes to the sales list.
      await reader.reload();
      await reader.getByTestId('page-back').first().click();
      await expect(reader).toHaveURL(/\/ventas$/);

      // The ticket: after the print dialog closes the focus is back on "Imprimir ticket"; the button is the reprint.
      await reader.goto(`/ventas/${issued.id}`);
      await reader.evaluate(() => {
        window.print = () => undefined;
      });
      const print = reader.getByTestId('print-ticket').getByRole('button');
      await print.click();
      await expect(reader.getByTestId('sale-ticket')).toBeAttached();
      await expect(print).toBeFocused(); // the print call returned: the focus is back already
      await reader.getByTestId('entry-link').focus();
      await reader.evaluate(() => window.dispatchEvent(new Event('afterprint')));
      await expect(reader.getByTestId('sale-ticket')).toHaveCount(0);
      await expect(print).toBeFocused();
      await print.click();
      await expect(reader.getByTestId('sale-ticket')).toBeAttached();
    } finally {
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });
});
