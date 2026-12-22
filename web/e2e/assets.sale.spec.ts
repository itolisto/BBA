import { type Page, expect, test } from '@playwright/test';
import {
  type AssetJson,
  approveMovement,
  completeInvoiceAsset,
  movementsOf,
  recordAssetInvoice,
  requestMovement,
  settleMovements
} from './support/assets';
import { BRANCH, confirmDialog, pick } from './support/purchase-orders';
import { CREDIT_CUSTOMER, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { voidInvoice } from './support/supplier-invoices';
import { personPage } from './support/suppliers';

// Slice 19c (UC-AST-011 the sale's authorisation, UC-SAL-003 A14 the invoice of fixed assets, UC-AST-016 its cancellation) in the first
// demo company. Each spec buys a laptop of its own on a one-line invoice and completes it to start next month, so no depreciation
// waits for it (BR-AST-018). The accountant (contador@: fixed_asset.move, sale.create, fixed_asset.read) requests, the finance
// manager (finanzas@: fixed_asset.move, sale.void) decides and voids, never the requester (BR-APR-002, BR-APR-007). In `finally`
// the finance manager voids the sale, cancels or rejects what waits, then voids the invoice, which voids the asset (BR-AST-013).

interface Own {
  invoiceId: string | null;
  assetId: string | null;
  saleId: string | null;
}

async function ownAsset(page: Page, label: string, own: Own): Promise<AssetJson> {
  own.invoiceId = (await recordAssetInvoice(page, `${label} e2e ${Date.now()}`)).id;
  const asset = await completeInvoiceAsset(page, own.invoiceId);
  own.assetId = asset.id;
  return asset;
}

async function settle(finance: Page, own: Own): Promise<void> {
  try {
    // A spec that failed after issuing the sale but before reading its id still leaves it: the asset's applied movement names it.
    const saleId =
      own.saleId ??
      (own.assetId ? ((await movementsOf(finance, own.assetId)).find((m) => m.status === 'APLICADO')?.sale?.saleId ?? null) : null);
    await voidSales(finance, [saleId]);
    await settleMovements(finance, own.assetId);
    await voidInvoice(finance, own.invoiceId);
  } finally {
    await finance.context().close();
  }
}

test.describe('UC-AST-011 and UC-SAL-003 A14: the sale of a fixed asset', () => {
  test('TC-AST-011-16 and TC-SAL-003-69 an authorisation requested, approved and invoiced on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const own: Own = { invoiceId: null, assetId: null, saleId: null };
    try {
      const asset = await ownAsset(page, 'Laptop venta', own);

      // The accountant asks to sell it at no less than Q4,500.00.
      await page.goto(`/activos-fijos/maestro/${asset.id}`);
      await page.getByTestId('authorise-sale').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog).toContainText(`Solicitar autorización de venta de ${asset.code}`);
      // The dialog focuses its first field once it has opened; typing before that can land in the wrong field.
      await expect(dialog.getByTestId('movement-price').getByRole('textbox')).toBeFocused();
      await dialog.getByTestId('movement-price').getByRole('textbox').fill('4500');
      await dialog.getByTestId('movement-reason').getByRole('textbox').fill('Prueba e2e: equipo de reemplazo');
      await dialog.getByTestId('movement-save').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByText('Autorización de venta solicitada. Queda por autorizar.')).toBeVisible();
      await expect(page.getByTestId('pending-movement')).toContainText('Venta');

      // Until another person approves it the asset cannot be invoiced: no asset is offered.
      await page.goto('/ventas/activos-fijos');
      await expect(page.getByTestId('asset-sale-rules')).toContainText('sin descuento');
      await expect(page.getByTestId('asset-sale-none')).toBeVisible();

      // The finance manager approves it: the asset's page says it is authorised.
      const [movement] = await movementsOf(page, asset.id);
      expect((await approveMovement(finance, movement)).status).toBe('APROBADO');
      await page.goto(`/activos-fijos/maestro/${asset.id}`);
      await expect(page.getByTestId('sale-authorisation')).toContainText('4,500.00');
      await expect(page.getByTestId('authorise-sale')).toHaveCount(0);
      await expect(page.getByTestId('cancel-sale').locator('button')).toBeDisabled();
      await expect(page.getByTestId('cancel-sale-barred')).toContainText('Usted solicitó esta autorización: debe cancelarla otra persona.');

      // The invoice of fixed assets: the price starts at the authorised minimum; below it the page refuses before sending.
      await page.goto('/ventas/activos-fijos');
      const form = page.getByTestId('asset-sale-save');
      await pick(page, page, 'Cliente', CREDIT_CUSTOMER);
      await pick(page, page, 'Sucursal', BRANCH);
      const line = page.getByTestId('asset-sale-line').first();
      await pick(page, line, 'Activo', asset.code);
      const price = line.getByTestId('line-price').getByRole('textbox');
      await expect(price).toHaveValue(/4,?500/);
      await price.fill('4000');
      await form.click();
      await expect(line).toContainText('El precio no puede ser menor que el autorizado');
      await price.fill('5000');
      await expect(page.getByTestId('asset-sale-total')).toContainText('5,000.00');
      await form.click();
      await confirmDialog(page, 'Emitir factura');
      await expect(page).toHaveURL(/\/ventas\/[0-9a-f-]{36}$/);
      own.saleId = page.url().split('/').pop() ?? null;

      // The sale's page: the asset in place of a product, no discount; the asset is sold.
      await expect(page.getByTestId('line-asset-code')).toHaveText(asset.code);
      await expect(page.getByTestId('line-discount')).toContainText('0.00');
      await page.goto(`/activos-fijos/maestro/${asset.id}`);
      await expect(page.getByTestId('asset-status')).toHaveText('Vendido');
      await expect(page.getByTestId('sold-note')).toContainText('VTA-');
      await expect(page.getByTestId('transfer')).toHaveCount(0);
      await expect(page.getByTestId('write-off')).toHaveCount(0);
      expect((await movementsOf(page, asset.id))[0].status).toBe('APLICADO');
    } finally {
      await settle(finance, own);
    }
  });
});

test.describe('UC-AST-016 Cancel an approved sale authorisation nobody used', () => {
  test('TC-AST-016-03 an authorisation cancelled on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const own: Own = { invoiceId: null, assetId: null, saleId: null };
    try {
      const asset = await ownAsset(page, 'Laptop cancelada', own);
      const approved = await approveMovement(finance, await requestMovement(page, asset.id, 'VENTA'));
      expect(approved.status).toBe('APROBADO');

      // Its requester sees the action disabled with the reason on the history too.
      await page.goto('/activos-fijos/movimientos/historial?tipo=VENTA');
      const ownRow = page.locator(`[data-testid="movement-row"][data-code="${approved.code}"]`);
      await expect(ownRow.getByTestId('movement-sale-price')).toContainText('4,500.00');
      await expect(ownRow.getByTestId('cancel-sale').locator('button')).toBeDisabled();
      await expect(ownRow.getByTestId('cancel-barred')).toContainText('Usted solicitó esta autorización: debe cancelarla otra persona.');

      // The finance manager cancels it with a reason.
      await finance.goto('/activos-fijos/movimientos/historial?tipo=VENTA');
      const row = finance.locator(`[data-testid="movement-row"][data-code="${approved.code}"]`);
      await row.getByTestId('cancel-sale').click();
      await expect(finance.getByRole('dialog')).toContainText(`¿Cancelar la autorización ${approved.code}?`);
      await confirmDialog(finance, 'Cancelar autorización', 'Prueba e2e: ya no se vende');
      await expect(finance.getByText('Autorización cancelada. El activo puede solicitarse de nuevo.')).toBeVisible();
      await expect(row.getByTestId('movement-status')).toHaveText('Cancelada');
      await expect(row.getByTestId('movement-void-reason')).toHaveText('Prueba e2e: ya no se vende');
      await expect(row.getByTestId('cancel-sale')).toHaveCount(0);

      // The asset is free again: its page offers the authorisation anew and no invoice can use the cancelled one.
      await page.goto(`/activos-fijos/maestro/${asset.id}`);
      await expect(page.getByTestId('authorise-sale')).toBeVisible();
      await expect(page.getByTestId('sale-authorisation')).toHaveCount(0);
      expect((await movementsOf(page, asset.id))[0].status).toBe('CANCELADO');
    } finally {
      await settle(finance, own);
    }
  });
});
