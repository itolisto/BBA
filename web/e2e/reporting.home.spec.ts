import { type Page, expect, test } from '@playwright/test';
import { type EntryJson, today, voidEntry } from './support/api';
import { postIncome } from './support/income';
import { USERS, fillSignIn, signIn } from './support/session';
import { personPage } from './support/suppliers';

interface FigureJson {
  value: number | null;
  level: 'GOOD' | 'WARNING' | 'BAD' | null;
}
interface DashboardJson {
  asOf: string;
  preliminary: boolean;
  results: { netSales: number; grossMarginBp: FigureJson; netMarginBp: FigureJson } | null;
  liquidity: { currentRatio: FigureJson; quickRatio: FigureJson } | null;
  cashAndBanks: { amount: number; accounts: number } | null;
  receivables: { amount: number; source: 'STORED' | 'AGING' } | null;
  payables: { amount: number; source: 'STORED' | 'AGING' } | null;
  inventory: { amount: number } | null;
}
interface PendingJson {
  lines: { kind: string; count: number; waiting: number | null }[];
}

const LEVEL = { GOOD: 'Sano', WARNING: 'Atención', BAD: 'Riesgo' } as const;

const display = (iso: string): string => iso.split('-').reverse().join('/');

/** "Q 1,234.56", the home page's tiles' money (es-GT grouping, integer cents). */
const quetzales = (cents: number): string => {
  const sign = cents < 0 ? '-' : '';
  const absolute = Math.abs(cents);
  return `Q ${sign}${Math.floor(absolute / 100).toLocaleString('en-US')}.${String(absolute % 100).padStart(2, '0')}`;
};

async function dashboardOf(page: Page, asOf?: string): Promise<DashboardJson> {
  return (await (await page.request.get(`/api/v1/reports/dashboard${asOf ? `?asOf=${asOf}` : ''}`)).json()) as DashboardJson;
}

async function pendingOf(page: Page): Promise<PendingJson> {
  return (await (await page.request.get('/api/v1/reports/pending')).json()) as PendingJson;
}

/** The tile's level tag: its words for a figure with a level, none for a figure with no value. */
async function expectLevel(page: Page, tile: string, figure: FigureJson): Promise<void> {
  const tag = page.locator(`[data-tile="${tile}"]`).getByTestId('level');
  if (figure.level) await expect(tag).toHaveText(LEVEL[figure.level]);
  else await expect(tag).toHaveCount(0);
}

// The figures are compared with the API's own answer for the same session, so the spec holds whatever the other specs left in the
// demo company. TC-REP-003-01 has the accountant post one income entry today, so the year has net sales and the margins carry a
// level the tiles show; the finance manager voids it in `finally` (support/income.ts). The other tests only read.

test.describe('UC-REP-003 Home page with the company key figures', () => {
  test('TC-REP-003-01 home page on screen', async ({ page, browser }) => {
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const entries: EntryJson[] = [];
    try {
      entries.push(await postIncome(accountant, `e2e inicio ${Date.now()}`, [{ branchId: null, cents: 75_000 }]));
      await page.goto('/ingresar');
      await fillSignIn(page, USERS.admin);
      // The landing after sign-in is "Inicio" (UC-REP-003 step 1).
      await expect(page.getByRole('heading', { level: 1, name: 'Inicio' })).toBeVisible();
      await expect(page).toHaveURL(/\/$/);
      await expect(page.getByText('Le damos la bienvenida, Administradora Demo')).toBeVisible();
      await expect(page.getByTestId('no-access-notice')).toHaveCount(0);

      const answer = await dashboardOf(page);
      expect(answer.asOf).toBe(today());
      await expect(page.getByTestId('pending').getByRole('heading', { name: 'Por atender' })).toBeVisible();
      const results = page.getByTestId('results');
      await expect(results.getByRole('heading', { name: 'Resultado del año' })).toBeVisible();
      await expect(results.getByTestId('preliminary')).toHaveText('Preliminar');
      await expect(results.locator('[data-tile="netSales"]')).toContainText(quetzales(answer.results!.netSales));
      // With the year's income the gross margin has a value, so its tile carries its level as a status tag.
      expect(answer.results!.grossMarginBp.level).not.toBeNull();
      await expectLevel(page, 'grossMargin', answer.results!.grossMarginBp);
      await expectLevel(page, 'netMargin', answer.results!.netMarginBp);
      const liquidity = page.getByTestId('liquidity');
      await expect(liquidity.getByRole('heading', { name: 'Liquidez' })).toBeVisible();
      await expectLevel(page, 'currentRatio', answer.liquidity!.currentRatio);
      await expectLevel(page, 'quickRatio', answer.liquidity!.quickRatio);
      const balances = page.getByTestId('balances');
      await expect(balances.locator('[data-tile="cashAndBanks"]')).toContainText('Caja y bancos');
      await expect(balances.locator('[data-tile="cashAndBanks"]')).toContainText(quetzales(answer.cashAndBanks!.amount));
      await expect(balances.locator('[data-tile="receivables"]')).toContainText('Cuentas por cobrar');
      await expect(balances.locator('[data-tile="receivables"]')).toContainText(`Al ${display(answer.asOf)}`);
      await expect(balances.locator('[data-tile="payables"]')).toContainText('Cuentas por pagar');
      await expect(balances.locator('[data-tile="inventory"]')).toContainText('Inventario valorizado');
      await expect(balances.locator('[data-tile="inventory"]')).toContainText(quetzales(answer.inventory!.amount));
      // "Ver también": the other dashboards, for a reader of reports (report.read).
      const seeAlso = page.getByTestId('see-also');
      await expect(seeAlso).toContainText('Ver también');
      await expect(seeAlso.getByTestId('see-board')).toHaveAttribute('href', '/reportes/junta-directiva');
      await expect(seeAlso.getByTestId('see-control-centre')).toHaveAttribute('href', '/reportes/centro-de-control');
      // "Su sesión" stays the last card.
      const session = page.getByTestId('session-card');
      await expect(session).toContainText('Su sesión');
      await expect(session).toContainText('admin@example.test');

      // An earlier date (UC-REP-003 A3): in the URL, every tile at it, the agings' tiles say so.
      const [year, month, day] = today().split('-').map(Number);
      const earlier =
        day > 1 ? `${year}-${String(month).padStart(2, '0')}-01` : month > 1 ? `${year}-${String(month - 1).padStart(2, '0')}-15` : null;
      if (earlier) {
        const read = page.waitForResponse((response) => response.url().includes(`/api/v1/reports/dashboard?asOf=${earlier}`));
        await page.getByLabel('Fecha').fill(display(earlier));
        await page.getByLabel('Fecha').blur();
        await read;
        await expect(page).toHaveURL(new RegExp(`fecha=${earlier}`));
        const before = await dashboardOf(page, earlier);
        await expect(page.locator('[data-tile="receivables"]')).toContainText(`Antigüedad al ${display(earlier)}`);
        await expect(page.locator('[data-tile="payables"]')).toContainText(`Antigüedad al ${display(earlier)}`);
        await expect(page.locator('[data-tile="netSales"]')).toContainText(quetzales(before.results!.netSales));
        await expect(page.locator('[data-tile="inventory"]')).toContainText(quetzales(before.inventory!.amount));
        // A reload keeps the date.
        await page.reload();
        await expect(page.getByLabel('Fecha')).toHaveValue(display(earlier));
      }

      // "Ver estado de resultados" opens the income statement (UC-FIN-004) from January to the date's month.
      await page.getByTestId('see-income-statement').click();
      await expect(page.getByRole('heading', { level: 1, name: 'Estado de resultados' })).toBeVisible();
      await expect(page).toHaveURL(/\/reportes\/estado-de-resultados\?.*de=1/);
    } finally {
      for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
      await accountant.context().close();
      await finance.context().close();
    }
  });

  test('UC-REP-003 A1 a cashier sees only the tiles of their codes, and a user with no profile only the welcome', async ({
    page,
    browser
  }) => {
    // CAJERO holds sale.read: the receivables tile only, no ledger section and no date picker beyond it (BR-REP-008).
    await signIn(page, USERS.cashier);
    const answer = await dashboardOf(page);
    await expect(page.getByRole('heading', { level: 1, name: 'Inicio' })).toBeVisible();
    await expect(page.getByTestId('pending')).toBeVisible();
    await expect(page.getByTestId('results')).toHaveCount(0);
    await expect(page.getByTestId('liquidity')).toHaveCount(0);
    for (const tile of ['cashAndBanks', 'receivables', 'payables', 'inventory'] as const) {
      await expect(page.locator(`[data-tile="${tile}"]`)).toHaveCount(answer[tile] ? 1 : 0);
    }
    await expect(page.getByTestId('session-card')).toBeVisible();
    await expect(page.getByTestId('no-access-notice')).toHaveCount(0);
    await expect(page.getByTestId('see-also')).toHaveCount(0);

    // A user with no profile: every tile null and no line, so the welcome, the warning, "Nada por atender." and "Su sesión".
    const nobody = await (await browser.newContext()).newPage();
    try {
      await signIn(nobody, USERS.noProfile);
      await expect(nobody.getByTestId('no-access-notice')).toBeVisible();
      await expect(nobody.getByTestId('pending-nothing')).toHaveText('Nada por atender.');
      await expect(nobody.getByTestId('session-card')).toContainText('sinperfil@example.test');
      await expect(nobody.getByTestId('as-of')).toHaveCount(0);
      await expect(nobody.locator('[data-tile]')).toHaveCount(0);
    } finally {
      await nobody.context().close();
    }
  });
});

test.describe('UC-REP-004 The work waiting for me', () => {
  test('TC-REP-004-01 the card on the home page', async ({ page, browser }) => {
    // The demo company's seeded supplier "Servicios de Limpieza Brillante, S.A." was requested by COMPRAS_AUX and waits for its
    // review (db/seeds/080_demo_suppliers.sql), so the purchasing reviewer COMPRAS_REV has it to review: nothing is written. The
    // count is the API's, so a supplier another spec left in review in this company is counted too. COMPRAS_REV holds no sale code,
    // so the sale pending certification of the use case's preconditions would not be on this card: it is not created (and the
    // simulated certifier of the e2e stack certifies every sale at once).
    await signIn(page, USERS.reviewer);
    const pending = await pendingOf(page);
    const review = pending.lines.find((line) => line.kind === 'SUPPLIER_VALIDATION');
    expect(review?.count ?? 0).toBeGreaterThanOrEqual(1);
    const card = page.getByTestId('pending');
    const line = card.locator('li[data-kind="SUPPLIER_VALIDATION"]');
    await expect(line.getByTestId('pending-link')).toHaveText('Proveedores por revisar');
    await expect(line.getByTestId('pending-count')).toHaveText(String(review!.count));
    await expect(card.locator('li[data-kind^="SALE_"]')).toHaveCount(0);
    // Every line shown has something to do.
    for (const shown of pending.lines.filter((item) => item.count > 0)) {
      await expect(card.locator(`li[data-kind="${shown.kind}"]`)).toBeVisible();
    }
    await expect(card.locator('li[data-kind]')).toHaveCount(pending.lines.filter((item) => item.count > 0).length);

    await line.getByTestId('pending-link').click();
    await expect(page).toHaveURL(/\/socios\/proveedores\/aprobaciones\/por-revisar/);
    await expect(page.getByText('Servicios de Limpieza Brillante, S.A.')).toBeVisible();

    // A user with nothing to act on: the auditor reads everything and acts on nothing (TC-REP-004-07).
    const auditor = await (await browser.newContext()).newPage();
    try {
      await signIn(auditor, USERS.auditor);
      expect((await pendingOf(auditor)).lines.filter((item) => item.count > 0)).toEqual([]);
      await expect(auditor.getByTestId('pending-nothing')).toHaveText('Nada por atender.');
    } finally {
      await auditor.context().close();
    }
  });
});
