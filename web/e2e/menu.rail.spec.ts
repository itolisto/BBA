import { type Page, expect, test } from '@playwright/test';
import { expectCurrentEntry, menuIds, openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

/** The side menu as V270's rail and side panel (ADR-0028): group headers, a panel beside them, a search, and entries "Próximamente" that open nothing. */
test.describe('UC-AUTH-004 The rail of the side menu', () => {
  const head = (page: Page, group: string) => page.locator(`[data-group="${group}"] [data-group-head]`);
  const panel = (page: Page, group: string) => page.locator(`[data-panel="${group}"]`);

  test(
    'UC-AUTH-004 the header of the screen' + "'" + 's group is marked, a click opens its panel and opening another replaces it',
    async ({ page }) => {
      await signIn(page, USERS.admin);
      await openMenuEntry(page, 'chart-of-accounts');
      await expect(page).toHaveURL(/\/contabilidad\/plan-de-cuentas/);
      // Choosing an entry closes the panel; the group of the page keeps its mark, which is not the open state.
      await expect(page.locator('[data-panel]')).toHaveCount(0);
      await expect(head(page, 'finance')).toHaveAttribute('data-current', '');
      await expect(head(page, 'finance')).toHaveAttribute('aria-expanded', 'false');
      await expect(page.locator('[data-group-head][data-current]')).toHaveCount(1);

      // Opening the group moves focus to its first entry; the active entry keeps `aria-current`.
      await head(page, 'finance').click();
      await expect(head(page, 'finance')).toHaveAttribute('aria-expanded', 'true');
      await expect(panel(page, 'finance').locator('[data-menu]').first()).toBeFocused();
      await expect(panel(page, 'finance').locator('[data-menu="chart-of-accounts"]')).toHaveAttribute('aria-current', 'page');
      await expect(page.getByRole('navigation', { name: 'Finanzas y Contabilidad' })).toBeVisible();

      // Another header replaces the panel; a second click on the open one closes it.
      await head(page, 'payables').click();
      await expect(head(page, 'payables')).toHaveAttribute('aria-expanded', 'true');
      await expect(head(page, 'finance')).toHaveAttribute('aria-expanded', 'false');
      await expect(panel(page, 'finance')).toHaveCount(0);
      await expect(panel(page, 'payables').locator('[data-menu="payables"]')).toBeVisible();
      await head(page, 'payables').click();
      await expect(page.locator('[data-panel]')).toHaveCount(0);
    }
  );

  test('UC-AUTH-004 a page that syncs its query string after the panel opened does not close it', async ({ page }) => {
    await signIn(page, USERS.admin);
    // `page.route` only to reach a slow machine's timing: the chart's accounts arrive late, so its `replaceUrl` navigation (the
    // drawer and the account in the query string) lands after the person has opened another group's panel.
    await page.route('**/api/v1/accounts?*', async (route) => {
      await new Promise((resolve) => setTimeout(resolve, 2500));
      await route.continue();
    });
    await openMenuEntry(page, 'chart-of-accounts');
    await head(page, 'payables').click();
    await expect(head(page, 'payables')).toHaveAttribute('aria-expanded', 'true');
    await expect(page).toHaveURL(/familia=/); // the late navigation has happened
    await expect(head(page, 'payables')).toHaveAttribute('aria-expanded', 'true');
    await expect(panel(page, 'payables').locator('[data-menu="payables"]')).toBeVisible();
  });

  test('UC-AUTH-004 the panel sits beside the rail, over the page and yields to a dialog above them', async ({ page }) => {
    await signIn(page, USERS.admin);
    await head(page, 'finance').click();
    const box = await panel(page, 'finance').boundingBox();
    const rail = await page.locator('bba-sidenav').boundingBox();
    const viewport = page.viewportSize()!;
    // Not clipped by the drawer: it starts where the rail ends, takes the full height and is the element at its own centre.
    expect(Math.abs(box!.x - (rail!.x + rail!.width))).toBeLessThanOrEqual(1);
    expect(Math.round(box!.height)).toBe(viewport.height);
    expect(
      await page.evaluate(() => {
        const element = document.querySelector('[data-panel]')!;
        const rect = element.getBoundingClientRect();
        return element.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2));
      })
    ).toBe(true);
    // Over the page: nothing shifts.
    const mainBefore = await page.locator('main').boundingBox();
    await head(page, 'payables').click();
    expect(await page.locator('main').boundingBox()).toEqual(mainBefore);

    // A dialog takes focus out of the rail and the panel, so the panel yields (focus outside closes it); the dialog is above the
    // rail it was opened from: the CDK overlay container's layer is over the drawer that holds the rail and the panel.
    await page.getByTestId('sign-out').click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await expect(dialog.locator(':focus')).toHaveCount(1);
    await expect(panel(page, 'payables')).toHaveCount(0);
    const layers = await page.evaluate(() => ({
      overlay: Number(getComputedStyle(document.querySelector('.cdk-overlay-container')!).zIndex),
      drawer: Number(getComputedStyle(document.querySelector('mat-sidenav')!).zIndex),
      onTop: (() => {
        const element = document.querySelector('[role="dialog"]')!;
        const rect = element.getBoundingClientRect();
        return element.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2));
      })()
    }));
    expect(layers.overlay).toBeGreaterThan(layers.drawer);
    expect(layers.onTop).toBe(true);
    // Once the dialog has focus, Escape reaches it: the rail's own Escape handler only acts while a panel is open.
    await page.keyboard.press('Escape');
    await expect(dialog).toHaveCount(0);
  });

  test('UC-AUTH-004 Escape and ArrowLeft close the panel, and focus returns to its header; the back button is for narrow screens (SHELL-09)', async ({
    page
  }) => {
    await signIn(page, USERS.admin);
    for (const close of [() => page.keyboard.press('Escape'), () => page.keyboard.press('ArrowLeft')]) {
      await head(page, 'finance').click();
      await expect(panel(page, 'finance')).toBeVisible();
      await close();
      await expect(panel(page, 'finance')).toHaveCount(0);
      await expect(head(page, 'finance')).toHaveAttribute('aria-expanded', 'false');
      await expect(head(page, 'finance')).toBeFocused();
    }
    // At the desktop width the "‹ Menú principal" link is not drawn (Escape and a click outside close the panel).
    await head(page, 'finance').click();
    await expect(page.locator('[data-panel-back]')).toHaveCount(0);
    await page.keyboard.press('Escape');
    // A pointer outside the rail and the panel closes it; the page is not clicked through to anything but its own body.
    await head(page, 'finance').click();
    await expect(panel(page, 'finance')).toBeVisible();
    await page.locator('main').click({ position: { x: 600, y: 300 } });
    await expect(panel(page, 'finance')).toHaveCount(0);
    // So does focus leaving to the page.
    await head(page, 'finance').click();
    await expect(panel(page, 'finance')).toBeVisible();
    await page.evaluate(() => (document.querySelector('main') as HTMLElement).setAttribute('tabindex', '-1'));
    await page.locator('main').focus();
    await expect(panel(page, 'finance')).toHaveCount(0);
  });

  test('UC-AUTH-004 ArrowDown and ArrowUp walk the entries of the panel and wrap', async ({ page }) => {
    await signIn(page, USERS.admin);
    await head(page, 'integrations').click();
    const entries = panel(page, 'integrations').locator('[data-menu]');
    await expect(entries.first()).toBeVisible();
    const count = await entries.count();
    expect(count).toBeGreaterThan(1);
    await expect(entries.first()).toBeFocused();
    await page.keyboard.press('ArrowUp');
    await expect(entries.last()).toBeFocused();
    await page.keyboard.press('ArrowDown');
    await expect(entries.first()).toBeFocused();
    await page.keyboard.press('ArrowDown');
    await expect(entries.nth(1)).toBeFocused();
  });

  test('UC-AUTH-004 a book listed in two groups is active in the group it was opened from', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'journal-book');
    await expect(page).toHaveURL(/\/reportes\/libro-diario/);
    await expect(head(page, 'finance')).toHaveAttribute('data-current', '');
    await expect(head(page, 'reports')).not.toHaveAttribute('data-current', '');
    await head(page, 'reports').click();
    // The book is in this panel too, but not the active entry of it: one entry is active in the whole menu.
    await expect(panel(page, 'reports').locator('[data-menu="journal-book"]')).not.toHaveAttribute('aria-current', 'page');
    await expect(page.locator('[aria-current="page"]')).toHaveCount(0);

    // Opened from Reportería, it is active there.
    await panel(page, 'reports').locator('[data-menu="journal-book"]').click();
    await expect(head(page, 'reports')).toHaveAttribute('data-current', '');
    await expect(head(page, 'finance')).not.toHaveAttribute('data-current', '');
    await head(page, 'reports').click();
    await expect(panel(page, 'reports').locator('[data-menu="journal-book"]')).toHaveAttribute('aria-current', 'page');
  });

  test('UC-AUTH-004 the search lists its matches in the panel by group and says so when none does', async ({ page }) => {
    await signIn(page, USERS.admin);
    const search = page.getByTestId('menu-search');
    // The accents do not matter: "comprobacion" finds "Balance de comprobación", under Reportería (UX-10: the statements left Finanzas).
    await search.fill('comprobacion');
    await expect(panel(page, 'search')).toBeVisible();
    await expect(panel(page, 'search').getByRole('heading', { name: 'Resultados de búsqueda' })).toBeVisible();
    await expect(page.locator('[data-menu="trial-balance"]')).toHaveCount(1);
    await expect(page.locator('[data-results-group="reports"] [data-menu="trial-balance"]')).toHaveCount(1);
    await expect(page.locator('[data-menu="chart-of-accounts"]')).toHaveCount(0);
    // No header is open while the results show.
    await expect(page.locator('[data-group-head][aria-expanded="true"]')).toHaveCount(0);

    // Words that are no menu label find the entry by its keywords (UX-3): the page's own title, a synonym, an acronym.
    for (const [text, id] of [
      ['orden de compra', 'purchase-orders'],
      ['balanza', 'trial-balance'],
      ['punto de venta', 'counter'],
      ['permisos', 'users'],
      ['kardex', 'stock'],
      ['planilla', 'payroll'],
      // V344:R-90: V344's word for the sales' credit and debit notes.
      ['ajustes de facturas', 'credit-debit-notes']
    ]) {
      await search.fill(text);
      await expect(page.locator(`[data-results-group] [data-menu="${id}"]`).first()).toBeVisible();
    }

    await search.fill('zzzz');
    await expect(panel(page, 'search').getByText('Ningún módulo o reporte coincide con la búsqueda.')).toBeVisible();

    // Escape clears the search, closes the results and leaves the field where it was.
    await search.press('Escape');
    await expect(search).toHaveValue('');
    await expect(panel(page, 'search')).toHaveCount(0);
    await expect(head(page, 'finance')).toBeVisible();
    await expect(page.getByTestId('company-name')).toBeVisible();

    // Choosing a match opens its screen and closes the results.
    await search.fill('plan de cuentas');
    await page.locator('[data-results-group] [data-menu="chart-of-accounts"]').click();
    await expect(page).toHaveURL(/\/contabilidad\/plan-de-cuentas/);
    await expect(panel(page, 'search')).toHaveCount(0);
    await expect(search).toHaveValue('');
  });

  test('UC-AUTH-004 below md the panel replaces the group list; Escape goes back, a second Escape closes the menu, an entry closes it', async ({
    page
  }) => {
    await signIn(page, USERS.admin);
    // Narrow after signing in: the sign-in's own check reads the user's name, which sits in the rail.
    await page.setViewportSize({ width: 800, height: 900 });
    await page.getByTestId('open-menu').click();
    await expect(head(page, 'finance')).toBeVisible();

    await head(page, 'finance').click();
    await expect(panel(page, 'finance')).toBeVisible();
    // The drill-in: the group list is out of the way and the panel fills the rail.
    await expect(head(page, 'payables')).toBeHidden();
    const rail = await page.locator('bba-sidenav').boundingBox();
    const box = await panel(page, 'finance').boundingBox();
    expect(Math.abs(box!.x - rail!.x)).toBeLessThanOrEqual(1);
    expect(Math.abs(box!.width - rail!.width)).toBeLessThanOrEqual(1);

    await page.keyboard.press('Escape');
    await expect(panel(page, 'finance')).toHaveCount(0);
    await expect(head(page, 'payables')).toBeVisible();
    await expect(head(page, 'finance')).toBeFocused();
    await expect(page.locator('bba-sidenav')).toBeVisible();

    await page.keyboard.press('Escape');
    await expect(page.locator('bba-sidenav')).toBeHidden();

    await page.getByTestId('open-menu').click();
    await head(page, 'finance').click();
    await panel(page, 'finance').locator('[data-menu="chart-of-accounts"]').click();
    await expect(page).toHaveURL(/\/contabilidad\/plan-de-cuentas/);
    await expect(page.locator('bba-sidenav')).toBeHidden();
  });

  test('UC-AUTH-004 no V231 screen is left to come: nothing in Integraciones is greyed out "Próximamente" for ADMIN', async ({ page }) => {
    await signIn(page, USERS.admin);
    // Since the sprint of 2026-12-11 (15d "Notas de crédito y débito", 16c "Importaciones", 17-rest "Historial de compras", 23c the
    // integrations' centre) no V231 entry is left to come: `COMING_SOON` keeps its three ids only until an area declares them, and the
    // rail never greys one out for a user who may see it. The greyed-out entry itself (aria-disabled, no href, no click) is covered by
    // `rail.spec.ts` on a menu that does not declare the id.
    await head(page, 'integrations').click();
    await expect(head(page, 'integrations')).toHaveAttribute('aria-expanded', 'true');
    await expect(page.locator('[data-soon]')).toHaveCount(0);

    // Opening the group moves focus to its first entry, "Centro de integraciones", the shell's own.
    await expect(panel(page, 'integrations').locator('[data-menu="integrations-centre"]')).toBeFocused();
  });

  test('UC-AUTH-004 the menu of every user holds "Por atender", and "Próximamente" only for one with a permission', async ({ page }) => {
    await signIn(page, USERS.noProfile);
    // "Inicio ejecutivo" is for a user who holds some permission (ADR-0024): this one has "Por atender" alone in Tableros.
    await expect(head(page, 'dashboards')).toHaveAttribute('data-entries', 'pending');
    await head(page, 'dashboards').click();
    await expect(page.locator('[data-panel="dashboards"] [data-menu="pending"]')).toBeVisible();
    await expect(page.locator('[data-soon]')).toHaveCount(0);
    expect(await menuIds(page)).toEqual([]);
  });

  test('ADR-0028 the sixteen groups of V270, in its order and with its words', async ({ page }) => {
    await signIn(page, USERS.admin);
    await expect(page.locator('[data-group]')).toHaveCount(16);
    const groups = await page.locator('[data-group]').evaluateAll((items) => items.map((item) => item.getAttribute('data-group')));
    expect(groups).toEqual([
      'dashboards',
      'finance',
      'budgets',
      'payables',
      'purchases',
      'sales',
      'receivables',
      'treasury',
      'inventory',
      'pricing',
      'assets',
      'payroll',
      'integrations',
      'reports',
      'audit',
      'settings'
    ]);
    await expect(head(page, 'budgets')).toContainText('Presupuestos');
    await expect(head(page, 'payroll')).toContainText('Nóminas');
    await expect(head(page, 'receivables')).toContainText('Cuentas por cobrar');
    await head(page, 'receivables').click();
    const receivables = panel(page, 'receivables');
    await expect(receivables.locator('[data-menu="customers"]')).toHaveText(/Clientes/);
    await expect(receivables.locator('[data-menu="receivables"]')).toHaveText(/Saldos por cobrar/);
    // V270's third slot, "Descuentos por planilla" (T-AR), is built since slice A1 (for who holds `store_credit.read`): no longer a "Próximamente".
    await expect(receivables.locator('[data-menu="payroll-deductions"]')).toHaveText(/Descuentos por planilla/);
    await expect(receivables.locator('[data-menu], [data-soon]').nth(2)).toHaveAttribute('data-menu', 'payroll-deductions');
    await expect(receivables.locator('[data-menu="customer-approvals"]')).toHaveText(/Aprobación de clientes/);
    // UX-27: "Descuentos por segmento" moved to Fijación de precios.
    await expect(receivables.locator('[data-menu="segment-discounts"]')).toHaveCount(0);
    // Ours, with no V231 entry, close the group: the receipts, then since slice 15c "Notas de cargo y abono" and, beside it (UX-25),
    // the fiscal "Notas de crédito y débito".
    await expect(receivables.locator('[data-menu="receipts"]')).toHaveText(/Cobros/);
    const lastTwo = await receivables
      .locator('[data-menu], [data-soon]')
      .evaluateAll((items) => items.slice(-2).map((item) => item.getAttribute('data-menu') ?? item.getAttribute('data-soon')));
    expect(lastTwo).toEqual(['customer-notes', 'credit-debit-notes']);

    // Cuentas por pagar opens with "Proveedores"; the received DTEs (V231's "Base única SAT/FEL") moved to Integraciones (UX-27),
    // the statements to Reportería (UX-10), and the pricing group takes "Descuentos por segmento" last.
    await head(page, 'payables').click();
    await expect(panel(page, 'payables').locator('[data-menu]').first()).toHaveAttribute('data-menu', 'suppliers');
    await head(page, 'integrations').click();
    await expect(panel(page, 'integrations').locator('[data-menu="received-dtes"]')).toHaveText(/DTE recibidos \(SAT\)/);
    await expect(panel(page, 'integrations').locator('[data-menu="dte-item-map"]')).toBeVisible();
    await head(page, 'finance').click();
    for (const id of ['balance-sheet', 'income-statement', 'trial-balance', 'equity-changes', 'received-dtes']) {
      await expect(panel(page, 'finance').locator(`[data-menu="${id}"]`)).toHaveCount(0);
    }
    await head(page, 'reports').click();
    for (const id of ['balance-sheet', 'income-statement', 'trial-balance', 'equity-changes', 'cash-flow-statement']) {
      await expect(panel(page, 'reports').locator(`[data-menu="${id}"]`)).toBeVisible();
    }
    await head(page, 'pricing').click();
    await expect(panel(page, 'pricing').locator('[data-menu]').last()).toHaveAttribute('data-menu', 'segment-discounts');
    await head(page, 'settings').click();
    for (const id of ['cash-terminals', 'system-accounts'])
      await expect(panel(page, 'settings').locator(`[data-menu="${id}"]`)).toBeVisible();
    await openMenuEntry(page, 'customers');
    await expect(page).toHaveURL(/\/socios\/clientes/);
  });

  test('ADR-0028 Presupuestos holds two headings, its eight built screens and no "Próximamente" entry for ADMIN', async ({ page }) => {
    await signIn(page, USERS.admin);
    await head(page, 'budgets').click();
    const budgets = panel(page, 'budgets');
    await expect(budgets.locator('[data-heading]')).toHaveText(['Preparación', 'Después de la aprobación']);
    // V270's order: the plan, simulation and approval, then the five after the approval, the execution last.
    const slots = await budgets
      .locator('[data-menu], [data-soon]')
      .evaluateAll((items) => items.map((item) => item.getAttribute('data-menu') ?? item.getAttribute('data-soon')));
    expect(slots).toEqual([
      'budgets',
      'budget-simulation',
      'budget-approvals',
      'budget-maintenance',
      'budget-revisions',
      'budget-control',
      'budget-reservations',
      'budget-execution'
    ]);
    // T-BUD B1 built "Control presupuestario" (`budget-control`) and B2 "Aprobación", "Mantenimiento" and "Ampliaciones o
    // disminuciones" (`budget-approvals`, `budget-maintenance`, `budget-revisions`); B3 "Reservas y compromisos"
    // (`budget-reservations`); B4 "Simulación" (`budget-simulation`); each took its slot: no "Próximamente" is left in Presupuestos.
    await expect(budgets.locator('[data-soon]')).toHaveCount(0);
    for (const id of [
      'budget-control',
      'budget-approvals',
      'budget-maintenance',
      'budget-revisions',
      'budget-reservations',
      'budget-simulation'
    ]) {
      await expect(budgets.locator(`[data-menu="${id}"]`)).toBeVisible();
    }
    // The built entries moved out of Reportería, which no longer lists them.
    await budgets.locator('[data-menu="budgets"]').click();
    await expect(page).toHaveURL(/\/reportes\/presupuestos/);
    await expect(head(page, 'budgets')).toHaveAttribute('data-current', '');
    await expect(head(page, 'reports')).not.toHaveAttribute('data-entries', /\bbudgets\b/);
  });

  test('ADR-0024 1h the pricing entries need stock_cost.read besides product.read', async ({ page, browser }) => {
    const PRICING = ['price-integration', 'price-lists', 'price-history'];
    // COMPRAS_AUX reads the products but not their cost: no pricing entry (the menu only; the screen's own checks are unchanged).
    await signIn(page, USERS.purchasing);
    const buyer = await menuIds(page);
    expect(buyer).toContain('products');
    for (const id of PRICING) expect(buyer).not.toContain(id);
    // Nor the group's "Próximamente"; since UX-27 the group holds "Descuentos por segmento" alone for a reader of products.
    await expect(head(page, 'pricing')).toHaveAttribute('data-entries', 'segment-discounts');
    // LOG_GER holds both: the two entries; not "Rentabilidad ABC" (`price-margins`, which needs `report.read` too, T-PRICE),
    // nor "Modificar precios" (`price-batch`, `sale_price.update`).
    const manager = await (await browser.newContext()).newPage();
    try {
      await signIn(manager, USERS.logistics);
      const ids = await menuIds(manager);
      for (const id of PRICING) expect(ids).toContain(id);
      expect(ids).not.toContain('price-margins');
      expect(ids).not.toContain('price-batch');
      // No pricing entry is greyed any more: "Integración de precios" opens the break-even sheet (gap G-54).
      await head(manager, 'pricing').click();
      await expect(manager.locator('[data-soon="price-integration"]')).toHaveCount(0);
      await expect(manager.locator('[data-soon="price-batch"]')).toHaveCount(0);
    } finally {
      await manager.context().close();
    }
  });

  test('T-PRL P1 "Autorizaciones" in Nómina and "Lotes de nómina" in Tesorería, and the two relabelled entries', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.admin);
    await head(page, 'payroll').click();
    const payroll = panel(page, 'payroll');
    // V338's slots under the page's own titles (UX-3): the run is "Planillas", inside the second panel; the batches "Lotes de nómina" here too.
    await expect(payroll.locator('[data-menu="payroll"]')).toHaveCount(0);
    await payroll.locator('[data-submenu="payroll-process"]').click();
    await expect(page.locator('[data-subpanel="payroll-process"] [data-menu="payroll"]')).toHaveText(/Planillas/);
    await page.keyboard.press('Escape');
    await expect(payroll.locator('[data-menu="labour-files"]')).toHaveText(/Expedientes$/);
    await expect(payroll.locator('[data-menu="payroll-approvals"]')).toHaveText(/Autorizaciones/);
    await expect(payroll.locator('[data-menu="payroll-batches"]')).toHaveText(/Lotes de nómina/);
    // Tesorería keeps the area's own label for the same entry.
    await head(page, 'treasury').click();
    await expect(panel(page, 'treasury').locator('[data-menu="payroll-batches"]')).toHaveText(/Lotes de nómina/);
    await openMenuEntry(page, 'payroll-batches');
    await expect(page).toHaveURL(/\/nomina\/lotes/);

    // Treasury pays but reads no payroll: its batches, not the approvals' tray; the finance manager (who authorizes) has both.
    const treasurer = await (await browser.newContext()).newPage();
    const manager = await (await browser.newContext()).newPage();
    try {
      await signIn(treasurer, USERS.treasury);
      const treasury = await menuIds(treasurer);
      expect(treasury).toContain('payroll-batches');
      expect(treasury).not.toContain('payroll-approvals');
      await signIn(manager, USERS.finance);
      const finance = await menuIds(manager);
      expect(finance).toContain('payroll-batches');
      expect(finance).toContain('payroll-approvals');
    } finally {
      await treasurer.context().close();
      await manager.context().close();
    }
  });

  test("V338 Nóminas holds its ten entries in V338's order, under its labels", async ({ page }) => {
    await signIn(page, USERS.admin);
    await head(page, 'payroll').click();
    await expect(panel(page, 'payroll')).toBeVisible();
    const ids = await panel(page, 'payroll')
      .locator('[data-menu],[data-submenu],[data-soon]')
      .evaluateAll((items) =>
        items.map((item) => item.getAttribute('data-menu') ?? item.getAttribute('data-submenu') ?? item.getAttribute('data-soon'))
      );
    expect(ids.slice(0, 10)).toEqual([
      'payroll-process',
      'labour-files',
      'payroll-changes',
      'payroll-approvals',
      'payroll-reports',
      'payroll-entries',
      'salary-book',
      'payroll-settlements',
      'payroll-batches',
      'legal-rules'
    ]);
    const payroll = panel(page, 'payroll');
    await expect(payroll.locator('[data-submenu="payroll-process"]')).toHaveText(/Proceso de nómina/);
    await expect(payroll.locator('[data-menu="payroll-reports"]')).toHaveText(/Reportes de nómina/);
    await expect(payroll.locator('[data-menu="legal-rules"]')).toHaveText(/Parámetros de nómina/);
    // V338 HR-3: "Cambios de sueldo y prestaciones" is built, in place of its "Próximamente".
    await expect(payroll.locator('[data-menu="payroll-changes"]')).toHaveText(/Cambios de sueldo y prestaciones/);
    // V338 HR-5: "Liquidaciones y finiquitos" is built, in place of its "Próximamente".
    await expect(payroll.locator('[data-menu="payroll-settlements"]')).toHaveText(/Liquidaciones y finiquitos/);
    // V338 HR-1: "Altas", "Bajas" and "Suspensiones del IGSS" are built (the second panel lists them).
    await panel(page, 'payroll').locator('[data-submenu="payroll-process"]').click();
    const process = page.locator('[data-subpanel="payroll-process"]');
    await expect(process.locator('[data-menu="payroll-hires"]')).toHaveText(/Altas/);
    await expect(process.locator('[data-menu="payroll-terminations"]')).toHaveText(/Bajas/);
    await expect(process.locator('[data-menu="payroll-suspensions"]')).toHaveText(/Suspensiones del IGSS/);
    // ADMIN is not a member of the association: no 17th group.
    await expect(page.locator('[data-group="associates"]')).toHaveCount(0);
  });

  test('V338 the second panel opens beside the first, with its keys, and closes before the first', async ({ page }) => {
    await signIn(page, USERS.admin);
    await head(page, 'payroll').click();
    const first = panel(page, 'payroll');
    const trigger = first.locator('[data-submenu="payroll-process"]');
    await expect(trigger).toHaveAttribute('aria-expanded', 'false');
    await expect(trigger).toBeFocused();
    await trigger.click();
    const second = page.locator('[data-subpanel="payroll-process"]');
    await expect(second).toBeVisible();
    await expect(trigger).toHaveAttribute('aria-expanded', 'true');
    await expect(page.getByRole('navigation', { name: 'Proceso de nómina' })).toBeVisible();
    // Beside the first panel, over the page: the first stays open, the page does not shift, and the focus is on the first openable entry.
    const [a, b] = [await first.boundingBox(), await second.boundingBox()];
    expect(Math.abs(b!.x - (a!.x + a!.width))).toBeLessThanOrEqual(1);
    expect(Math.round(b!.width)).toBe(Math.round(a!.width));
    await expect(page.locator('[data-group-head][aria-expanded="true"]')).toHaveCount(1);
    // V338 HR-1 built the first three entries: the focus lands on "Altas", the first openable one.
    await expect(second.locator('[data-menu="payroll-hires"]')).toBeFocused();
    const order = await second
      .locator('[data-menu],[data-soon]')
      .evaluateAll((items) => items.map((item) => item.getAttribute('data-menu') ?? item.getAttribute('data-soon')));
    expect(order).toEqual(['payroll-hires', 'payroll-terminations', 'payroll-suspensions', 'payroll-staff-control', 'payroll']);
    // Arrows wrap among the openable entries; ArrowLeft closes only the second panel and returns to the trigger.
    await page.keyboard.press('ArrowDown');
    await expect(second.locator('[data-menu="payroll-terminations"]')).toBeFocused();
    await page.keyboard.press('ArrowUp');
    await page.keyboard.press('ArrowUp');
    await expect(second.locator('[data-menu="payroll"]')).toBeFocused();
    await page.keyboard.press('ArrowLeft');
    await expect(second).toHaveCount(0);
    await expect(first).toBeVisible();
    await expect(trigger).toBeFocused();
    // ArrowRight on the trigger opens it again; Escape closes only it, a second Escape closes the first panel.
    await page.keyboard.press('ArrowRight');
    await expect(second).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(second).toHaveCount(0);
    await expect(first).toBeVisible();
    await expect(trigger).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(first).toHaveCount(0);
    await expect(head(page, 'payroll')).toBeFocused();
    // The back control and a click outside both panels.
    await head(page, 'payroll').click();
    await trigger.click();
    await second.locator('[data-subpanel-back]').click();
    await expect(second).toHaveCount(0);
    await expect(trigger).toBeFocused();
    await trigger.click();
    await page.locator('main').click({ position: { x: 700, y: 300 } });
    await expect(second).toHaveCount(0);
    await expect(first).toHaveCount(0);
    // Choosing an entry closes both.
    await openMenuEntry(page, 'payroll');
    await expect(page).toHaveURL(/\/nomina\/planillas/);
    await expect(page.locator('[data-panel]')).toHaveCount(0);
    await expect(page.locator('[data-subpanel]')).toHaveCount(0);
    await expect(page.locator('[data-submenu]')).toHaveCount(0);
    await expectCurrentEntry(page, 'payroll');
  });

  test('V338 below md the second panel is a third drill-in level, and Escape goes back one level at a time', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.setViewportSize({ width: 800, height: 900 });
    await page.getByTestId('open-menu').click();
    await head(page, 'payroll').click();
    await panel(page, 'payroll').locator('[data-submenu="payroll-process"]').click();
    const second = page.locator('[data-subpanel="payroll-process"]');
    await expect(second).toBeVisible();
    // The list and the first panel are out of the way; the second fills the rail.
    await expect(head(page, 'payables')).toBeHidden();
    await expect(panel(page, 'payroll')).toBeHidden();
    const rail = await page.locator('bba-sidenav').boundingBox();
    const box = await second.boundingBox();
    expect(Math.abs(box!.x - rail!.x)).toBeLessThanOrEqual(1);
    expect(Math.abs(box!.width - rail!.width)).toBeLessThanOrEqual(1);
    await page.keyboard.press('Escape');
    await expect(second).toHaveCount(0);
    await expect(panel(page, 'payroll')).toBeVisible();
    await expect(page.locator('[data-submenu="payroll-process"]')).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(panel(page, 'payroll')).toHaveCount(0);
    await expect(head(page, 'payables')).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.locator('bba-sidenav')).toBeHidden();
    // An entry of the second level closes the overlay.
    await page.getByTestId('open-menu').click();
    await head(page, 'payroll').click();
    await panel(page, 'payroll').locator('[data-submenu="payroll-process"]').click();
    await second.locator('[data-menu="payroll"]').click();
    await expect(page).toHaveURL(/\/nomina\/planillas/);
    await expect(page.locator('bba-sidenav')).toBeHidden();
  });

  test('V338 the trigger shows to a reader of the payroll and not to a treasurer who only pays the batches', async ({ page, browser }) => {
    await signIn(page, USERS.auditor);
    await head(page, 'payroll').click();
    await expect(panel(page, 'payroll').locator('[data-submenu="payroll-process"]')).toBeVisible();
    await panel(page, 'payroll').locator('[data-submenu="payroll-process"]').click();
    await expect(page.locator('[data-subpanel] [data-menu="payroll"]')).toBeVisible();
    const treasurer = await (await browser.newContext()).newPage();
    try {
      await signIn(treasurer, USERS.treasury);
      expect(await menuIds(treasurer)).not.toContain('payroll');
      await expect(treasurer.locator('[data-submenu]')).toHaveCount(0);
      await head(treasurer, 'payroll').click();
      await expect(treasurer.locator('[data-panel="payroll"] [data-submenu]')).toHaveCount(0);
      await expect(treasurer.locator('[data-panel="payroll"] [data-menu="payroll-batches"]')).toHaveText(/Lotes de nómina/);
    } finally {
      await treasurer.context().close();
    }
  });

  test('T-PRL P4 "Libro de salarios" and "Partidas contables" are built entries of Nómina', async ({ page }) => {
    await signIn(page, USERS.admin);
    await head(page, 'payroll').click();
    const payroll = panel(page, 'payroll');
    await expect(payroll.locator('[data-menu="salary-book"]')).toHaveText(/Libro de salarios/);
    await expect(payroll.locator('[data-menu="payroll-entries"]')).toHaveText(/Partidas de planilla/);
    await expect(payroll.locator('[data-soon="salary-book"]')).toHaveCount(0);
    await expect(payroll.locator('[data-soon="payroll-entries"]')).toHaveCount(0);
    await openMenuEntry(page, 'salary-book');
    await expect(page).toHaveURL(/\/nomina\/libro-de-salarios/);
    await expect(page.getByRole('heading', { name: 'Libro de salarios', level: 1 })).toBeVisible();
    await openMenuEntry(page, 'payroll-entries');
    // The journal's register filtered to payroll's entries (their numbers start with PL-).
    await expect(page).toHaveURL(/\/contabilidad\/partidas\?q=PL-/);
  });
});

/** The panel in the dark theme (ADR-0028: V270 has none, so the values are ours and darker than the rail's surface). */
test.describe('UC-AUTH-004 The side panel in the dark theme', () => {
  test.use({ colorScheme: 'dark' });

  test('UC-AUTH-004 the panel takes its dark surface and still marks the current group', async ({ page }) => {
    await signIn(page, USERS.admin);
    await expect(page.locator('body')).toHaveClass(/dark-theme/);
    await openMenuEntry(page, 'chart-of-accounts');
    await expect(page).toHaveURL(/plan-de-cuentas/);
    await page.locator('[data-group="finance"] [data-group-head]').click();
    const panel = page.locator('[data-panel="finance"]');
    await expect(panel).toBeVisible();
    // `nav-panel-bg` in the dark theme (tokens.json): #050B16, darker than the rail's own surface (#070F1D to #050B15).
    expect(await panel.evaluate((element) => getComputedStyle(element).backgroundColor)).toBe('rgb(5, 11, 22)');
    await expect(panel.locator('[data-menu="chart-of-accounts"]')).toHaveAttribute('aria-current', 'page');
    await expect(page.locator('[data-group-head][data-current]')).toHaveCount(1);
  });
  test("V338 the second panel takes the first panel's dark surface, told apart by its border", async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.locator('[data-group="payroll"] [data-group-head]').click();
    await page.locator('[data-panel="payroll"] [data-submenu="payroll-process"]').click();
    const first = page.locator('[data-panel="payroll"]');
    const second = page.locator('[data-subpanel="payroll-process"]');
    await expect(second).toBeVisible();
    const surface = (locator: typeof first) => locator.evaluate((element) => getComputedStyle(element).backgroundColor);
    expect(await surface(second)).toBe('rgb(5, 11, 22)');
    expect(await surface(second)).toBe(await surface(first));
    expect(await second.evaluate((element) => getComputedStyle(element).borderLeftWidth)).toBe('1px');
  });
});
