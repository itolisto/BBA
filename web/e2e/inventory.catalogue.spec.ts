import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { USERS, signIn } from './support/session';
import { openMenuEntry } from './support/menu';

// The demo catalogue (db/seeds/120_demo_item_catalogue.sql): read in the first company, changed in the second, where the specs
// that change data run. A node is
// never deleted (BR-INV-014): a created node takes a code of its own, and a changed seeded node is put back in `finally`.

interface NodeJson {
  id: string;
  path: string;
  name: string;
  active: boolean;
  version: number;
}

/** A node code no other node of its parent has: 1 to 6 capital letters or digits, from the clock. */
const freshNodeCode = (): string => `Z${Date.now().toString(36).toUpperCase().slice(-5)}`;

async function nodeByPath(page: Page, path: string): Promise<NodeJson> {
  const answer = await page.request.get('/api/v1/item-classes?size=200');
  const found = ((await answer.json()) as { items: NodeJson[] }).items.find((node) => node.path === path);
  if (!found) throw new Error(`node ${path} not found`);
  return found;
}

/** Puts a node's name and state back through the API, with the page's cookies. */
async function restoreNode(page: Page, path: string, name: string, active: boolean): Promise<void> {
  const node = await nodeByPath(page, path);
  const changes = { ...(node.name !== name ? { name } : {}), ...(node.active !== active ? { active } : {}) };
  if (Object.keys(changes).length === 0) return;
  const answer = await page.request.patch(`/api/v1/item-classes/${node.id}`, {
    data: changes,
    headers: await headers(page, { 'If-Match': `"${node.version}"` })
  });
  if (!answer.ok()) throw new Error(`restoring ${path} answered ${answer.status()}`);
}

test.describe('UC-INV-012..014 The item catalogue', () => {
  test('TC-INV-012-01 the tree on screen', async ({ page }) => {
    // The first company, whose catalogue and products the specs only read, so the counts hold whatever ran before.
    await signIn(page, USERS.logistics);
    await openMenuEntry(page, 'catalogue');
    await expect(page.getByRole('heading', { name: 'Clases y familias', level: 1 })).toBeVisible();
    const tree = page.getByTestId('catalogue-tree');
    await expect(tree.locator('[data-path="AB"]')).toBeVisible();
    await expect(tree.locator('[data-path="SV"]')).toBeVisible();

    // One class from the rail, opened: its families sit under it, with their products.
    await page.getByRole('button', { name: /AB Abarrotes/ }).click();
    await expect(page).toHaveURL(/clase=AB/);
    const family = tree.locator('[role="treeitem"]', { has: page.locator('[data-path="AB/BEB"]') });
    await expect(family).toHaveAttribute('aria-level', '2');
    await expect(family).toContainText('Bebidas');
    // Its items: the demo's own and, since slice 12g, the client's catalogue on its subfamilies (seed 140).
    await expect(family).toContainText(/\d[\d,.]* artículos?/);

    // Its card: the accounts that apply, inherited from its class (the seeded provisional accounts, a-42).
    await family.click();
    const card = page.getByTestId('class-card');
    await expect(card).toContainText('AB/BEB');
    await expect(card.getByTestId('class-accounts')).toContainText('113010201');
    await expect(card.getByTestId('class-accounts')).toContainText('Heredada');

    // An inactive node is still listed, with its state.
    await page.getByRole('button', { name: /SO Souvenirs/ }).click();
    await page.getByRole('button', { name: 'Desplegar todo' }).click();
    await expect(tree.locator('[role="treeitem"]', { has: page.locator('[data-path="SO/PRO"]') })).toContainText('Inactivo');
  });

  test('TC-INV-013-01 create on screen', async ({ page }) => {
    await signIn(page, USERS.logistics2);
    await page.goto('/inventario/clases');
    const classCode = freshNodeCode();
    await page.getByTestId('new-class').click();
    let dialog = page.locator('mat-dialog-container');
    await expect(dialog.getByRole('heading', { name: 'Nueva clase' })).toBeVisible();
    // Typed in lower case, kept in upper case (BR-INV-014).
    await dialog.getByLabel('Código', { exact: true }).fill(classCode.toLowerCase());
    await expect(dialog.getByLabel('Código', { exact: true })).toHaveValue(classCode);
    await dialog.getByLabel('Nombre').fill(`Bebidas ${classCode}`);
    // The logistics manager names no accounts (item_account.update is the administrator's).
    await expect(dialog.getByText('Cuentas y línea de negocio')).toHaveCount(0);
    await dialog.getByTestId('save-class').click();
    await expect(page.getByText('Se creó la clase.')).toBeVisible();
    await expect(page.getByTestId('class-card')).toContainText(`Bebidas ${classCode}`);

    // A family under it, from its card.
    await page.getByTestId('new-child').click();
    dialog = page.locator('mat-dialog-container');
    await expect(dialog.getByRole('heading', { name: 'Nueva familia' })).toBeVisible();
    await dialog.getByLabel('Código', { exact: true }).fill('JUG');
    await dialog.getByLabel('Nombre').fill('Jugos');
    await dialog.getByTestId('save-class').click();
    await expect(page.getByText('Se creó la familia.')).toBeVisible();

    const tree = page.getByTestId('catalogue-tree');
    const family = tree.locator('[role="treeitem"]', { has: page.locator(`[data-path="${classCode}/JUG"]`) });
    await expect(family).toHaveAttribute('aria-level', '2');
    await expect(family).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByTestId('class-card')).toContainText(`${classCode} Bebidas ${classCode}`);
  });

  test('TC-INV-014-01 rename and deactivate on screen', async ({ page }) => {
    await signIn(page, USERS.logistics2);
    try {
      await page.goto('/inventario/clases?clase=SO');
      await page.getByRole('button', { name: 'Desplegar todo' }).click();
      const tree = page.getByTestId('catalogue-tree');
      const row = tree.locator('[role="treeitem"]', { has: page.locator('[data-path="SO/GOR"]') });
      await row.click();

      await page.getByTestId('edit-class').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByTestId('fixed-code')).toHaveText('GOR');
      await dialog.getByLabel('Nombre').fill('Gorras y viseras');
      await dialog.getByTestId('save-class').click();
      await expect(page.getByText('Se guardaron los cambios.')).toBeVisible();
      await expect(row).toContainText('Gorras y viseras');

      await page.getByTestId('deactivate-class').click();
      const confirm = page.locator('mat-dialog-container');
      await expect(confirm).toContainText('Desactivar SO/GOR');
      await confirm.getByRole('button', { name: 'Desactivar' }).click();
      await expect(page.getByText('Se desactivó.')).toBeVisible();
      // An inactive node is still listed, with its state.
      await expect(row).toContainText('Inactivo');
      await expect(page.getByTestId('class-status')).toHaveText('Inactivo');
      await expect(page.getByTestId('activate-class')).toBeVisible();
    } finally {
      await restoreNode(page, 'SO/GOR', 'Gorras', true);
    }
  });
});
