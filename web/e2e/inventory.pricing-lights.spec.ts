import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { USERS, signIn } from './support/session';

// "Semáforo de márgenes" of "Fijación de precios" (T-PRICE stage 1, UC-INV-029, UC-INV-040, UC-INV-043) in the second company, as
// its administrator (ADMIN holds `stock_cost.read` and `sale_price.update`). The tab is reached by its URL: the pricing menu entries
// are T-UI's. The rules' record is append-only (BR-INV-027): what a spec sets it clears in `finally`, its record rows stay.

const LIGHTS = '/inventario/precios?vista=semaforo';
/** A family of the demo catalogue (`db/seeds/120_demo_item_catalogue.sql`) no other spec gives a rule. */
const FAMILY = 'AB/SNK';

interface RulesJson {
  nodes: { node: { id: string; path: string }; rule: { version: number } | null }[];
}

/** Clears [path]'s own rule through the API, when it has one (UC-INV-043). */
async function clearRule(page: Page, path: string): Promise<void> {
  const rules = (await (await page.request.get('/api/v1/margin-light-rules')).json()) as RulesJson;
  const row = rules.nodes.find((item) => item.node.path === path);
  if (!row?.rule) return;
  const answer = await page.request.delete(`/api/v1/margin-light-rules/${row.node.id}`, {
    data: { reason: 'e2e: limpiar la regla de prueba' },
    headers: await headers(page, { 'If-Match': `"${row.rule.version}"` })
  });
  if (!answer.ok()) throw new Error(`clearing the light rule answered ${answer.status()}: ${await answer.text()}`);
}

test.describe('UC-INV-029, UC-INV-040, UC-INV-043 Margin lights', () => {
  test('TC-INV-029-02 the tab on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    await page.goto(LIGHTS);
    await expect(page.getByRole('heading', { name: 'Fijación de precios', level: 1 })).toBeVisible();
    await expect(page.getByTestId('light-root')).toContainText('Toda la empresa');
    await expect(page.getByTestId('light-root-bands')).toContainText('Amarillo desde');
    const nodes = page.getByTestId('light-nodes');
    await expect(nodes.locator('tr[data-path="AB"]')).toContainText('Abarrotes');
    await expect(nodes.locator(`tr[data-path="${FAMILY}"]`).getByTestId('light-effective')).toContainText('Amarillo desde');
  });

  test('TC-INV-040-05 set and clear a rule on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    await clearRule(page, FAMILY);
    try {
      await page.goto(LIGHTS);
      const row = page.getByTestId('light-nodes').locator(`tr[data-path="${FAMILY}"]`);
      await expect(row.getByTestId('light-own')).toHaveText('—');

      await row.getByTestId('edit-light-rule').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Inicio del amarillo (%)').fill('15');
      await dialog.getByLabel('Inicio del verde (%)').fill('25');
      await dialog.getByLabel('Motivo del cambio').fill('e2e: margen de golosinas');
      await dialog.getByTestId('save-light-rule').click();
      await expect(dialog).toHaveCount(0);
      await expect(row.getByTestId('light-own')).toHaveText('Amarillo desde 15 %, verde desde 25 %');
      await expect(row.getByTestId('light-effective')).toContainText('Regla propia');
      await expect(page.getByTestId('light-history')).toContainText('e2e: margen de golosinas');

      // UC-INV-043: "Usar regla superior" with a reason returns the family to the rule above it.
      await row.getByTestId('clear-light-rule').click();
      const confirm = page.getByRole('dialog');
      await confirm.getByLabel('Motivo del cambio').fill('e2e: usar la regla superior');
      await confirm.getByRole('button', { name: 'Usar regla superior' }).click();
      await expect(confirm).toHaveCount(0);
      await expect(row.getByTestId('light-own')).toHaveText('—');
      await expect(row.getByTestId('clear-light-rule')).toHaveCount(0);
    } finally {
      await clearRule(page, FAMILY);
    }
  });
});
