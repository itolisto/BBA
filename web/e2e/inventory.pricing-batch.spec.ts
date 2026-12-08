import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { branchId, choose, createProduct, freshCode } from './support/inventory';
import { USERS, signIn } from './support/session';

// "Modificar precios" of "Fijación de precios" (T-PRICE stage 2, UC-INV-041, UC-INV-042) in the second company, as its administrator
// (ADMIN holds `sale_price.update` and `stock_cost.read`). The tab is reached by its URL: the pricing menu entries are T-UI's. The
// spec prices a product of its own, made with a fresh code, and removes in `finally` the branch price its batch set; the batch and
// its history rows stay (BR-INV-025: append-only).

const BRANCH = '0101';

/** Removes a product's own price at a branch through the API (UC-INV-024), when it has one. */
async function removeBranchPrice(page: Page, productId: string, branch: string, code: string): Promise<void> {
  const list = await page.request.get(`/api/v1/sale-prices?branchId=${branch}&q=${encodeURIComponent(code)}&size=200`);
  const items = ((await list.json()) as { items: { product: { code: string }; branchPriceVersion: number }[] }).items;
  const version = items.find((item) => item.product.code === code)?.branchPriceVersion ?? 0;
  if (version === 0) return;
  const answer = await page.request.put(`/api/v1/products/${productId}/branch-prices/${branch}`, {
    data: { unitPrice: null, reason: 'e2e: quitar el precio del lote' },
    headers: await headers(page, { 'If-Match': `"${version}"` })
  });
  if (!answer.ok()) throw new Error(`removing the branch price answered ${answer.status()}: ${await answer.text()}`);
}

test.describe('UC-INV-041, UC-INV-042 Price batches', () => {
  test('TC-INV-042-08 a batch on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const code = freshCode();
    const product = await createProduct(page, {
      code,
      name: `Lote de precios ${code}`,
      priceTiers: [{ fromQuantity: 0, unitPrice: 1000 }]
    });
    const branch = await branchId(page, BRANCH);
    try {
      await page.goto('/inventario/precios?vista=modificar');
      await page.getByTestId('batch-list').locator('mat-form-field').click();
      await page.getByRole('option').filter({ hasText: BRANCH }).click();
      await expect(page.getByRole('listbox')).toHaveCount(0);
      await page.getByTestId('batch-search').getByRole('textbox').fill(code);
      await choose(page, page.getByTestId('batch-method'), 'Escribir el precio');
      await page.getByTestId('batch-preview').click();

      // The proposal at the current price changes nothing: the line cannot be published until a new price is written and previewed.
      const row = page.getByTestId('batch-lines').locator(`tr[data-code="${code}"]`);
      await expect(row.getByTestId('batch-current')).toHaveText('10.00');
      await row.getByLabel(`Precio nuevo ${code}`).fill('12.50');
      await expect(page.getByTestId('batch-edited')).toBeVisible();
      await expect(page.getByTestId('batch-publish').getByRole('button')).toBeDisabled();
      await page.getByTestId('batch-preview').click();
      // The new preview has answered when the "edited" note is gone and the publish is enabled: the reason field is re-rendered
      // with the answer, so text typed before it would land in the field being replaced.
      await expect(page.getByTestId('batch-edited')).toHaveCount(0);
      await expect(page.getByTestId('batch-publish').getByRole('button')).toBeEnabled();
      await expect(row.getByTestId('batch-proposed').getByRole('textbox')).toHaveValue('12.50');

      const reason = page.getByTestId('batch-reason').getByRole('textbox');
      await reason.fill('e2e: lote de precios');
      await expect(reason).toHaveValue('e2e: lote de precios');
      await page.getByTestId('batch-publish').click();

      // The history opens on the batch's number with its row.
      await expect(page).toHaveURL(/vista=historial/);
      await expect(page.getByTestId('history-batch')).toContainText('MP-');
      const history = page.getByTestId('price-history').locator(`tr[data-product="${code}"]`);
      await expect(history.getByTestId('history-after')).toContainText('12.50');
      await expect(history.getByTestId('history-reason')).toHaveText('e2e: lote de precios');
      await expect(history.getByTestId('history-batch-number')).toContainText('MP-');
    } finally {
      await removeBranchPrice(page, product.id, branch, code);
    }
  });
});
