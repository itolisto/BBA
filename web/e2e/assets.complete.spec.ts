import { expect, test } from '@playwright/test';
import { assetOf, pendingAssetsOf, recordAssetInvoice } from './support/assets';
import { openMenuEntry } from './support/menu';
import { pick, todayGT } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { voidInvoice } from './support/supplier-invoices';
import { personPage } from './support/suppliers';

// Slice 19a stage 2 (UC-AST-004): a supplier invoice's ACTIVO_FIJO line creates a pending asset, which the first company's
// accountant (contador@: supplier_invoice.post, fixed_asset.update, dimension.read) completes on the master's tab "Por completar".
// The invoice is dated today, so the default start month is next month, in the future: accepted without a period check (A1). The
// finance manager voids the invoice in `finally`, which voids its asset too (BR-AST-013); no run depreciates it in between.

/** The month after today's, as the dialog shows it (`MM/YYYY`). */
function nextMonthLabel(): string {
  const [year, month] = todayGT().split('-').map(Number);
  return month === 12 ? `01/${year + 1}` : `${String(month + 1).padStart(2, '0')}/${year}`;
}

test.describe('UC-AST-004 Complete a pending asset', () => {
  test('TC-AST-004-06 complete on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let invoiceId: string | null = null;
    try {
      const invoice = await recordAssetInvoice(page, `Laptop e2e ${Date.now()}`);
      invoiceId = invoice.id;
      const [pending] = await pendingAssetsOf(page, invoice.id);
      expect(pending.status).toBe('PENDIENTE');

      await openMenuEntry(page, 'fixed-assets');
      await page.getByTestId('tab-pending').click();
      await expect(page).toHaveURL(/vista=por-completar/);
      await expect(page.getByTestId('tab-pending')).toContainText('Por completar');
      const row = page.locator(`[data-testid="asset-row"][data-code="${pending.code}"]`);
      await expect(row).toContainText(pending.description);
      await row.getByTestId('complete-row').click();

      const dialog = page.getByRole('dialog');
      await expect(dialog).toContainText(`Completar el activo ${pending.code}`);
      await expect(dialog.getByTestId('complete-facts')).toContainText('COMP');
      await expect(dialog.getByTestId('complete-start-month').getByRole('textbox')).toHaveValue(nextMonthLabel());
      await pick(page, dialog, 'Sucursal', 'ASTRA Zona 12');
      await pick(page, dialog, 'Centro de costo', 'Tecnología');
      await dialog.getByTestId('complete-save').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByText('Activo completado.')).toBeVisible();
      await expect(row).toHaveCount(0);

      // The asset's page: active now, with the invoice it came from.
      expect((await assetOf(page, pending.id)).status).toBe('ACTIVO');
      await page.goto(`/activos-fijos/maestro/${pending.id}`);
      await expect(page.getByTestId('asset-status')).toHaveText('Activo');
      await expect(page.getByTestId('asset-invoice')).toContainText(invoice.number);
      await expect(page.getByTestId('complete')).toHaveCount(0);
      // An invoice asset is voided only with its invoice (UC-AST-005 E11).
      await expect(page.getByTestId('void')).toHaveCount(0);
    } finally {
      await voidInvoice(finance, invoiceId);
      await finance.context().close();
    }
  });
});
