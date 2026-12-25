import { type Page, expect, test } from '@playwright/test';
import { version } from '../package.json';
import { USERS, fillSignIn, password, signIn } from './support/session';
import { menuIds } from './support/menu';

/**
 * Pins the answer of "Por atender" (`page.route`): the lines (kind, count) the person has, to reach a landing the seeds do not fix.
 * With [until], the answer is held back until it resolves.
 */
async function pinPending(page: Page, lines: readonly { kind: string; count: number }[], until?: Promise<void>): Promise<void> {
  await page.route('**/api/v1/reports/pending', async (route) => {
    await until;
    await route.fulfill({
      json: {
        // `total` is the API's: the warnings (DTE_ALERTS, LOW_STOCK, SALE_FEL_REJECTED) are left out of it (UX-53).
        total: lines
          .filter((line) => !['DTE_ALERTS', 'LOW_STOCK', 'SALE_FEL_REJECTED'].includes(line.kind))
          .reduce((sum, line) => sum + line.count, 0),
        lines: lines.map((line) => ({ ...line, waiting: null, since: null, batches: null }))
      }
    });
  });
}

test.describe('UX-4 The landing after sign-in', () => {
  test('TC-AUTH-001-20 lands on "Por atender" with the count when something waits, the informational lines left out', async ({ page }) => {
    await pinPending(page, [
      { kind: 'SALE_FEL_PENDING', count: 3 },
      { kind: 'SUPPLIER_VALIDATION', count: 2 },
      { kind: 'LOW_STOCK', count: 40 },
      { kind: 'DTE_ALERTS', count: 9 }
    ]);
    await page.goto('/ingresar');
    await fillSignIn(page, USERS.admin);
    await expect(page).toHaveURL(/\/por-atender$/);
    await expect(page.getByTestId('pending')).toBeVisible();
    // The rail's group header carries the total of the actionable lines, and the entry too once its panel is open.
    await expect(page.getByTestId('group-badge')).toHaveText('5');
    await page.locator('[data-group-head][data-entries~="pending"]').click();
    await expect(page.locator('[data-menu="pending"] [data-testid="menu-badge"]')).toHaveText('5');
  });

  test('TC-AUTH-001-21 lands on the splash when nothing waits, and no badge shows', async ({ page }) => {
    await page.goto('/ingresar');
    await fillSignIn(page, USERS.noProfile);
    await expect(page.getByTestId('splash')).toBeVisible();
    await expect(page.getByTestId('group-badge')).toHaveCount(0);
  });

  test('TC-AUTH-001-22 a ?volver= path wins over the count', async ({ page }) => {
    await pinPending(page, [{ kind: 'SALE_FEL_PENDING', count: 3 }]);
    await page.goto('/ingresar?volver=/mi-cuenta');
    await fillSignIn(page, USERS.admin);
    await expect(page).toHaveURL(/\/mi-cuenta$/);
  });

  test('TC-AUTH-001-23 a failed read of the count lands on the splash', async ({ page }) => {
    await page.route('**/api/v1/reports/pending', (route) => route.fulfill({ status: 500, json: { code: 'INTERNAL_ERROR' } }));
    await page.goto('/ingresar');
    await fillSignIn(page, USERS.admin);
    await expect(page.getByTestId('splash')).toBeVisible();
  });
});

test.describe('UC-AUTH-001 Sign in', () => {
  test("TC-AUTH-001-33 the entry page's theme toggle works before signing in and carries into the app", async ({ page }) => {
    await page.goto('/ingresar');
    const body = page.locator('body');
    const toggle = page.getByTestId('theme-toggle').getByRole('button');
    const startedDark = (await body.getAttribute('class'))?.includes('dark-theme') ?? false;
    const next = startedDark ? 'light' : 'dark';
    await expect(toggle).toHaveAccessibleName(startedDark ? 'Cambiar a tema claro' : 'Cambiar a tema oscuro');
    await toggle.click();
    await expect(body).toHaveClass(new RegExp(`${next}-theme`));
    await page.reload();
    await expect(body).toHaveClass(new RegExp(`${next}-theme`));
    await fillSignIn(page, USERS.admin);
    await expect(page.getByTestId('user-name')).toBeVisible();
    await expect(body).toHaveClass(new RegExp(`${next}-theme`));
    // The rail footer's toggle names the way back; the page is left as it was found.
    const railToggle = page.getByTestId('theme-toggle').getByRole('button');
    await expect(railToggle).toHaveAccessibleName(startedDark ? 'Cambiar a tema oscuro' : 'Cambiar a tema claro');
    await railToggle.click();
    await expect(body).toHaveClass(new RegExp(`${startedDark ? 'dark' : 'light'}-theme`));
  });

  test('TC-AUTH-001-34 the sign-in form stays as typed, loading, until the landing opens', async ({ page }) => {
    // The count's answer is held back (`page.route`): the seeded stack answers too fast to look at the wait before the landing.
    let release = (): void => undefined;
    await pinPending(page, [], new Promise<void>((resolve) => (release = resolve)));
    await page.goto('/ingresar');
    try {
      const asked = page.waitForRequest('**/api/v1/reports/pending');
      await fillSignIn(page, USERS.admin);
      await asked;
      await expect(page.getByLabel('Correo electrónico')).toHaveValue(USERS.admin);
      // Compared here, so that a failure never prints the password.
      await expect.poll(async () => (await page.getByLabel('Contraseña').inputValue()) === password()).toBe(true);
      await expect(page.locator('mat-error')).toHaveCount(0);
      await expect(page.getByTestId('sign-in-error')).toHaveCount(0);
      const submit = page.getByRole('button', { name: 'Ingresar', exact: true });
      await expect(submit).toBeDisabled();
      await expect(submit).toHaveAttribute('aria-busy', 'true');
    } finally {
      release();
    }
    await expect(page.getByTestId('splash')).toBeVisible();
  });

  test('TC-AUTH-001-01 sign in and land on home', async ({ page }) => {
    // The landing is V231's splash (ADR-0024, 1a), whose h1 is the product's name.
    await page.goto('/');
    await expect(page).toHaveURL(/\/ingresar/);
    await expect(page.getByLabel('Correo electrónico')).toHaveValue('');
    await expect(page.getByLabel('Contraseña')).toHaveValue('');
    await expect(page.getByTestId('app-version')).toHaveText(`Versión ${version}`);
    // The landing depends on the work waiting for the person (UX-4), which the seeds and the other specs move: the count is pinned to
    // nothing here (`page.route`) to reach the splash; the landing on "Por atender" has its own cases below.
    await pinPending(page, []);
    await fillSignIn(page, USERS.admin);
    await expect(page.getByTestId('splash')).toBeVisible();
    await expect(page.getByRole('heading', { level: 1, name: 'BBA CORE' })).toBeVisible();
    await expect(page.getByTestId('company-chooser')).toHaveCount(0);
    await expect(page.getByTestId('user-name')).toHaveText('Administradora Demo');
    await expect(page.getByTestId('user-profile')).toHaveText('Administrador');
    // The version moved from the rail's footer to "Mi cuenta" (ADR-0024, 1c).
    await page.goto('/mi-cuenta');
    await expect(page.getByTestId('app-version')).toHaveText(`Versión ${version}`);
    // ADMIN holds the permission of every built screen, so the menu shows exactly those and nothing that is not built.
    const built = [
      'chart-of-accounts',
      'journal-register',
      'new-entry',
      'periods',
      'year-close',
      'trial-balance',
      'journal-book',
      'general-ledger',
      'income-statement',
      'balance-sheet',
      'equity-changes',
      'purchase-book',
      'sales-book',
      // 14f stage 4 (UC-REP-026): "Retenciones de IVA recibidas".
      'vat-withheld',
      'result-by-region',
      'result-by-business-line',
      // 11a-2 (UC-REP-005, UC-REP-006): the board and the control centre, after the result by dimension.
      'board',
      // 18b: V231's other three boards, in place of their "Próximamente" (UC-REP-008, UC-REP-009, UC-REP-018).
      'control-panel',
      'management',
      'business-line-profitability',
      'control-centre',
      // 18c (UC-REP-010): "Presupuestos", in its own group since ADR-0028.
      'budgets',
      // 18d (UC-REP-016): "Presupuesto y ejecución", after it.
      'budget-execution',
      'budget-control',
      // V270 T-BUD B2 (UC-REP-032..039): "Aprobación", "Mantenimiento" and "Ampliaciones o disminuciones", in place of their "Próximamente".
      'budget-approvals',
      'budget-maintenance',
      'budget-revisions',
      // V270 T-BUD B3 (UC-REP-041..043): "Reservas y compromisos", in place of its "Próximamente".
      'budget-reservations',
      // V270 T-BUD B4 (UC-REP-044, UC-REP-045): "Simulación", in place of its "Próximamente".
      'budget-simulation',
      // 18e (UC-FIN-011): "Flujo de efectivo", in Reportería, and (UC-TRE-026, UC-TRE-027) the rubros and their map, in Tesorería.
      'cash-flow-statement',
      'cash-flow-rubros',
      'suppliers',
      'supplier-approvals',
      'customers',
      'customer-approvals',
      // 14b stage 4 (UC-SUP-010): "Empleados", in Nómina.
      'employees',
      // 20a (UC-PRL-004, UC-PRL-002): "Expedientes" and "Reglas Guatemala", in Nómina after it.
      'labour-files',
      // V338 HR-3: "Cambios de sueldo y prestaciones", in place of its "Próximamente".
      'payroll-changes',
      // V338 HR-5: "Liquidaciones y finiquitos", in place of its "Próximamente".
      'payroll-settlements',
      // V338 HR-1: "Altas", "Bajas" and "Suspensiones del IGSS", in place of their "Próximamente".
      'payroll-hires',
      'payroll-terminations',
      'payroll-suspensions',
      // V338 HR-2: "Control de personal", in place of its "Próximamente".
      'payroll-staff-control',
      'legal-rules',
      // 20g (UC-PRL-030, UC-PRL-033): "Pagos de cuotas" and "Reportes de nómina", after them.
      'payroll-contributions',
      'payroll-reports',
      // 20c (UC-PRL-010): "Asistencia y novedades", after them.
      'attendance',
      // 20d (UC-PRL-017..025): "Planillas", in place of the "Próximamente" of the same id.
      'payroll',
      // T-PRL P1 (UC-PRL-048, UC-PRL-049, UC-PRL-050): "Autorizaciones", in Nómina, and "Lotes de nómina", in Tesorería through `MenuEntry.group`.
      'payroll-approvals',
      'payroll-batches',
      // T-PRL P4: "Libro de salarios" and "Partidas contables" (a filtered journal link), in Nómina, in place of their "Próximamente".
      'salary-book',
      'payroll-entries',
      'purchase-orders',
      // 16c (UC-PUR-020): "Importaciones", in place of its "Próximamente"; the rail's id is `imports`.
      'imports',
      'supplier-invoices',
      // 17-rest (UC-INV-037..039): the purchase reports, "Historial de compras" in place of its "Próximamente".
      'replenishment',
      'purchase-history',
      'purchases-by-supplier',
      'payables',
      'supplier-payments',
      // 14a (UC-PAY-016, UC-PAY-018): "Retenciones ISR", in place of its "Próximamente", and "Pagos a SAT".
      'isr-withholdings',
      'sat-payments',
      // 14c-1 stage d (UC-PAY-027): "Anticipos", closing Cuentas por pagar.
      'advances',
      // 14d-2 (UC-PAY-057): "Regularizaciones", in Cuentas por pagar after "Anticipos".
      'supplier-regularisations',
      // 14c-2 (UC-PAY-047, UC-PAY-041): "Anticipos a empleados" and "Liquidaciones de gastos", after "Regularizaciones".
      'employee-advances',
      'expense-reports',
      // 14c-3 web (UC-PAY-069, UC-PAY-049, UC-TRE-032): "Pagos a empleados" and "Comprobantes de caja chica", in Cuentas por pagar,
      // and "Fondos de caja chica", in Tesorería through `MenuEntry.group`.
      'employee-payments',
      'petty-cash-vouchers',
      'petty-cash-funds',
      // 14d-1 (UC-PAY-051): "Notas de crédito", after them.
      'supplier-credit-notes',
      'sale-invoices',
      // 15a (UC-SAL-020): "Cotizaciones".
      'quotes',
      'receivables',
      'receipts',
      // 15c (UC-SAL-027..033): "Notas de cargo y abono", in "Cuentas por cobrar" through `MenuEntry.group`.
      'customer-notes',
      // 15d (UC-SAL-034..041): "Notas de crédito y débito", in place of its "Próximamente".
      'credit-debit-notes',
      // 7d (UC-POS): the counter, the cashier's "Caja" and the sessions' list.
      'counter',
      'cash-desk',
      'cash-sessions',
      // 15b (UC-POS-012..014): "Cajas", the cash terminals, for cash.configure.
      'cash-terminals',
      // 15b stage 5 (UC-POS-017..020): "Faltantes de cajeros", for cash.read.
      'cash-shortages',
      // 12d (UC-SAL-013): the price changes at sale, for price_override.read.
      'price-changes',
      // T-REF 5b (UC-SAL-060): "Reembolsos a clientes", in Ventas.
      'customer-refunds',
      // 21a (UC-BIL-012, UC-BIL-013): "Facturación masiva", for billing.read, last in Ventas.
      'batch-billing',
      // V270 slice A1 (UC-SAL-049, UC-CLI-026): "Descuentos por planilla", for store_credit.read, in "Cuentas por cobrar" through `MenuEntry.group`.
      'payroll-deductions',
      // 14e (UC-POS-021..023): "Depósitos en tránsito", for bank.reconcile or cash.read.
      'deposits-in-transit',
      'bank-accounts',
      'bank-movements',
      // 10a (UC-TRE-010, UC-TRE-016): the bank reconciliation and the card settlements.
      'bank-reconciliation',
      'card-settlements',
      // 14g (UC-REP-027, UC-REP-025): "Flujo de caja histórico y proyectado", in place of its "Próximamente", and the tray.
      'cash-flow',
      'treasury-tray',
      // 10b (UC-INT-001): the received DTEs; 17-rest (UC-INT-013): "Equivalencias de proveedor".
      'received-dtes',
      'dte-item-map',
      'products',
      'catalogue',
      'stock',
      // 17-adj (UC-INV-030): "Ajustes de inventario", in place of its "Próximamente".
      'stock-adjustments',
      'inventory-book',
      'transfers',
      // 12f (UC-INV-019): "Carga inicial", for stock_cost.read.
      'opening-loads',
      // 12d (UC-INV-023, UC-INV-026): "Fijación de precios", its tabs filling V231's rail slots; T-PRICE stage 2 "Modificar
      // precios" (UC-INV-041/042), stage 3 "Rentabilidad ABC" under `price-margins` (UC-REP-021).
      'price-batch',
      'price-lists',
      'price-margins',
      'price-history',
      // Gap G-54: "Integración de precios" opens the break-even sheet.
      'price-integration',
      // T-PRICE stage 5 (UC-INV-027/028): "Descuentos por segmento", for product.read.
      'segment-discounts',
      // 19a (UC-AST-002, UC-AST-010): the fixed assets' master, location view and book; since stage 4 "Depreciación" (UC-AST-008),
      // and since 19b "Traslados y bajas" (UC-AST-012).
      'fixed-assets',
      'assets-by-location',
      'assets-book',
      'depreciation',
      'asset-movements',
      'dimensions',
      'number-series',
      // 23a (UC-ORG-001..004): "Empresa", under Configuración.
      'company',
      // 23d (UC-ORG-005..007): "Exportar datos de la empresa" (UX-14), in place of its "Próximamente".
      'settings-backups',
      // UX-16: "Cuentas del sistema", its own entry under Configuración.
      'system-accounts',
      'users',
      // 23a (UC-APR-001): "Planes de autorización", under Configuración.
      'approval-plans',
      'audit-log',
      // UX-38: "Casos retenidos", its own entry in Nóminas.
      'payroll-held-cases',
      // 23c (UC-INT-016): "SAT / FEL / DTE", the FEL queue, for sale.read.
      'fel-queue'
    ];
    expect(await menuIds(page)).toEqual([...built].sort());
  });

  test('TC-AUTH-001-04 wrong password', async ({ page, context }) => {
    // The lock counts failures per network address, and every browser test connects from the same one. This test names
    // its own (the dev profile trusts the dev server's proxy, application-dev.yml), or five runs within 15 minutes
    // would lock sign-in for all the others.
    await context.setExtraHTTPHeaders({
      'X-Forwarded-For': `10.${Math.floor(Math.random() * 256)}.${Math.floor(Math.random() * 256)}.${1 + Math.floor(Math.random() * 254)}`
    });
    await page.goto('/ingresar');
    const answer = page.waitForResponse('**/api/v1/auth/sign-in');
    await fillSignIn(page, USERS.auditor, `${password()}-wrong`);
    expect((await answer).status()).toBe(401);
    await expect(page.getByTestId('sign-in-error')).toContainText('El correo o la contraseña no son correctos.');
    await expect(page.getByLabel('Correo electrónico')).toHaveValue(USERS.auditor);
    await expect(page.getByLabel('Contraseña')).toHaveValue('');
    expect((await context.cookies()).map((cookie) => cookie.name)).not.toContain('bba_access');
    // One failure does not lock: the right password still gets in (BR-AUTH-003 locks at the fifth).
    await fillSignIn(page, USERS.auditor);
    await expect(page.getByTestId('user-name')).toBeVisible();
  });

  test('TC-AUTH-001-18 choose a company on screen', async ({ page }) => {
    await page.goto('/ingresar');
    await fillSignIn(page, USERS.external);
    const chooser = page.getByTestId('company-chooser');
    await expect(page.getByRole('heading', { level: 1, name: 'Elija la empresa' })).toBeVisible();
    // Ordered by name (UC-AUTH-001 A1 step 2).
    await expect(chooser.getByRole('button').nth(0)).toHaveAccessibleName('Empresa Demo, S.A.');
    await expect(chooser.getByRole('button').nth(1)).toHaveAccessibleName('Otra Empresa Demo, S.A.');
    await expect(chooser.getByRole('button')).toHaveCount(2);
    expect(await storedText(page)).not.toContain(password());
    await chooser.getByRole('button', { name: 'Otra Empresa Demo, S.A.' }).click();
    await expect(page.getByTestId('company-name')).toHaveText('Otra Empresa Demo, S.A.');
    // externo@example.test is AUDITOR in Empresa Demo and ADMIN in Otra Empresa Demo (db/seeds/030_demo_users.sql).
    await expect(page.getByTestId('user-profile')).toHaveText('Administrador');
    expect(await storedText(page)).not.toContain(password());
  });
});

/** Everything the page keeps in browser storage and readable cookies. */
async function storedText(page: import('@playwright/test').Page): Promise<string> {
  return page.evaluate(() => JSON.stringify({ local: { ...localStorage }, session: { ...sessionStorage }, cookies: document.cookie }));
}

test('UC-AUTH-001 a signed-in user opening the sign-in screen goes home', async ({ page }) => {
  await signIn(page, USERS.admin);
  await page.goto('/ingresar');
  await expect(page.getByTestId('splash')).toBeVisible();
});

test.describe('UC-AUTH-001 The entry frame (ADR-0020 amendment 1)', () => {
  test('UC-AUTH-001 two columns with the brand panel from sm up, one column below it, never a company field', async ({ page }) => {
    await page.goto('/ingresar');
    const brand = page.locator('bba-auth-card .brand-panel');
    const form = page.locator('bba-auth-card .body');
    await expect(brand).toBeVisible();
    const [b, f] = [await brand.boundingBox(), await form.boundingBox()];
    // V338's card: the brand panel on the left, the form on the right, side by side.
    expect(b!.x).toBeLessThan(f!.x);
    expect(Math.abs(b!.y - f!.y)).toBeLessThanOrEqual(1);
    await expect(page.getByRole('heading', { level: 1, name: 'Ingresar' })).toBeVisible();
    // The company is chosen after the password (BR-AUTH-004): nothing here asks for one.
    await expect(page.getByLabel('Empresa')).toHaveCount(0);
    await expect(page.getByLabel('Correo electrónico')).toBeVisible();
    await expect(page.getByLabel('Contraseña')).toBeVisible();

    await page.setViewportSize({ width: 375, height: 800 });
    const [nb, nf] = [await brand.boundingBox(), await form.boundingBox()];
    // Below sm the brand is a band above the form, and the form does not overflow the viewport.
    expect(nb!.y).toBeLessThan(nf!.y);
    expect(nf!.x + nf!.width).toBeLessThanOrEqual(375 + 1);
    await expect(page.getByRole('button', { name: 'Ingresar' })).toBeVisible();
  });
});
