import { type Page, expect, test } from '@playwright/test';
import { CLOSE_YEAR, type EntryJson, decideReopen, ensureYear, periodsOf, requestReopen, setPeriod, today, voidEntry } from './support/api';
import { postIncome } from './support/income';
import { amount, bands, focusCategory, tableView } from './support/charts';
import { openMenuEntry } from './support/menu';
import { USERS, fillSignIn, signIn } from './support/session';
import { WEB_URL } from './support/stack';
import { personPage } from './support/suppliers';

interface FigureJson {
  value: number | null;
  level: 'GOOD' | 'WARNING' | 'BAD' | null;
}
interface DashboardJson {
  asOf: string;
  preliminary: boolean;
  results: { netSales: number; result: number; grossMarginBp: FigureJson; netMarginBp: FigureJson } | null;
  liquidity: { currentRatio: FigureJson; quickRatio: FigureJson } | null;
  cashAndBanks: { amount: number; accounts: number } | null;
  receivables: { amount: number; source: 'STORED' | 'AGING' } | null;
  payables: { amount: number; source: 'STORED' | 'AGING' } | null;
  inventory: { amount: number } | null;
}
interface MonthlyJson {
  asOf: string;
  preliminary: boolean;
  months: { month: string; to: string; netSales: number; result: number; budget?: { netSales: number; result: number } | null }[];
  totals: { from: string; to: string; netSales: number; result: number };
}
interface PendingJson {
  lines: { kind: string; count: number; waiting: number | null }[];
}

const LEVEL = { GOOD: 'Sano', WARNING: 'Atención', BAD: 'Riesgo' } as const;

const display = (iso: string): string => iso.split('-').reverse().join('/');

/** "Inicio ejecutivo", the board the home page's figures moved to (ADR-0024, 1a). */
const EXECUTIVE_HOME = '/tableros/inicio-ejecutivo';

/** "Q 1,234.56", the home page's tiles' money (es-GT grouping, integer cents). */
const quetzales = (cents: number): string => {
  const sign = cents < 0 ? '-' : '';
  const absolute = Math.abs(cents);
  return `Q ${sign}${Math.floor(absolute / 100).toLocaleString('en-US')}.${String(absolute % 100).padStart(2, '0')}`;
};

async function dashboardOf(page: Page, asOf?: string): Promise<DashboardJson> {
  return (await (await page.request.get(`/api/v1/reports/dashboard${asOf ? `?asOf=${asOf}` : ''}`)).json()) as DashboardJson;
}

async function monthlyOf(page: Page, asOf?: string): Promise<MonthlyJson> {
  return (await (await page.request.get(`/api/v1/reports/monthly-results${asOf ? `?asOf=${asOf}` : ''}`)).json()) as MonthlyJson;
}

/**
 * A month's series as the card draws them, in the legend's order: net sales and the result, and since slice 18d the budget of each
 * beside it when the answer carries one (a holder of `budget.read` with a version in force; TC-REP-003-13 leaves one approved).
 */
const seriesOf = (month: MonthlyJson['months'][number]): [string, number][] =>
  month.budget
    ? [
        ['Ventas netas', month.netSales],
        ['Presupuesto ventas', month.budget.netSales],
        ['Resultado', month.result],
        ['Presupuesto resultado', month.budget.result]
      ]
    : [
        ['Ventas netas', month.netSales],
        ['Resultado', month.result]
      ];
const bandText = (month: MonthlyJson['months'][number]): string =>
  `${monthText(month)}: ${seriesOf(month)
    .map(([label, cents]) => `${label} ${amount(cents)}`)
    .join(', ')}`;
const rowOf = (month: MonthlyJson['months'][number]): string[] => [monthText(month), ...seriesOf(month).map(([, cents]) => amount(cents))];
/** The table's total row: each series' sum, net sales and the result equal to the tiles. */
const totalOf = (months: MonthlyJson['months']): string[] => [
  'Total',
  ...seriesOf(months[0]).map((_, index) => amount(months.reduce((sum, month) => sum + seriesOf(month)[index][1], 0)))
];

const SHORT = ['ene', 'feb', 'mar', 'abr', 'may', 'jun', 'jul', 'ago', 'sep', 'oct', 'nov', 'dic'];

/** A month as the chart names it: "nov", or "dic (al 1)" when the answer cuts it before its last day. */
const monthText = (month: { month: string; to: string }): string => {
  const [year, number] = month.month.split('-').map(Number);
  const day = Number(month.to.slice(8, 10));
  return day === new Date(Date.UTC(year, number, 0)).getUTCDate() ? SHORT[number - 1] : `${SHORT[number - 1]} (al ${day})`;
};

/** An earlier date of this year the home page takes: the 1st of this month, or the 15th of the last one on a 1st. */
const earlierDate = (): string | null => {
  const [year, month, day] = today().split('-').map(Number);
  return day > 1 ? `${year}-${String(month).padStart(2, '0')}-01` : month > 1 ? `${year}-${String(month - 1).padStart(2, '0')}-15` : null;
};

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

test.describe('UC-REP-003 Inicio ejecutivo with the company key figures', () => {
  test('TC-REP-003-01 Inicio ejecutivo on screen', async ({ page, browser }) => {
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const entries: EntryJson[] = [];
    try {
      entries.push(await postIncome(accountant, `e2e inicio ${Date.now()}`, [{ branchId: null, cents: 75_000 }]));
      await page.goto('/ingresar');
      await fillSignIn(page, USERS.admin);
      // The landing after sign-in is the splash (ADR-0024); "Inicio ejecutivo" is opened from the menu (UC-REP-003 step 1).
      await expect(page.getByTestId('splash')).toBeVisible();
      await expect(page).toHaveURL(/\/$/);
      await openMenuEntry(page, 'executive-home');
      await expect(page.getByRole('heading', { level: 1, name: 'Inicio ejecutivo' })).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`${EXECUTIVE_HOME}$`));
      // "Por atender" and "Su sesión" are pages of their own now.
      await expect(page.getByTestId('pending')).toHaveCount(0);
      await expect(page.getByTestId('session-card')).toHaveCount(0);
      // The board is a navy-workspace screen (ADR-0024, 1i): its date field is 36 px high, as text fields and selects are.
      await expect(
        page
          .locator('mat-form-field')
          .filter({ has: page.getByLabel('Fecha') })
          .locator('.mat-mdc-text-field-wrapper')
      ).toHaveCSS('height', '36px');

      const answer = await dashboardOf(page);
      expect(answer.asOf).toBe(today());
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
      await expect(seeAlso.getByTestId('see-board')).toHaveAttribute('href', '/tableros/junta-directiva');
      await expect(seeAlso.getByTestId('see-control-centre')).toHaveAttribute('href', '/reportes/centro-de-control');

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

  test('UC-REP-003 A1 a cashier sees only the tiles of their codes, and a user with no profile no figure', async ({ page, browser }) => {
    // CAJERO holds sale.read: the receivables tile only, no ledger section and no date picker beyond it (BR-REP-008).
    await signIn(page, USERS.cashier);
    const answer = await dashboardOf(page);
    await openMenuEntry(page, 'executive-home');
    await expect(page.getByRole('heading', { level: 1, name: 'Inicio ejecutivo' })).toBeVisible();
    await expect(page.getByTestId('results')).toHaveCount(0);
    await expect(page.getByTestId('liquidity')).toHaveCount(0);
    for (const tile of ['cashAndBanks', 'receivables', 'payables', 'inventory'] as const) {
      await expect(page.locator(`[data-tile="${tile}"]`)).toHaveCount(answer[tile] ? 1 : 0);
    }
    await expect(page.getByTestId('see-also')).toHaveCount(0);

    // A user with no profile: no "Inicio ejecutivo" in the menu; opened by its address, every tile null, so it says so. The warning
    // and "Nada por atender." are on "Por atender" (ADR-0024).
    const nobody = await (await browser.newContext()).newPage();
    try {
      await signIn(nobody, USERS.noProfile);
      await expect(nobody.locator('[data-group-head][data-entries~="executive-home"]')).toHaveCount(0);
      await nobody.goto(EXECUTIVE_HOME);
      await expect(nobody.getByTestId('no-figures')).toBeVisible();
      await expect(nobody.getByTestId('as-of')).toHaveCount(0);
      await expect(nobody.locator('[data-tile]')).toHaveCount(0);
      // The board is full screen (no rail): "Menú principal" goes back to the splash and its menu.
      await nobody.getByTestId('board-home').click();
      await openMenuEntry(nobody, 'pending');
      await expect(nobody.getByRole('heading', { level: 1, name: 'Por atender' })).toBeVisible();
      await expect(nobody.getByTestId('no-access-notice')).toBeVisible();
      await expect(nobody.getByTestId('pending-nothing')).toHaveText('Nada por atender.');
    } finally {
      await nobody.context().close();
    }
  });

  test('TC-REP-003-12 the monthly chart on Inicio ejecutivo', async ({ page, browser }) => {
    // The accountant posts one income entry today and one on the earlier date the spec moves to, so both cuts have net sales and a
    // result to draw; the finance manager (FIN_GER, report.read) reads the chart and voids both in `finally`. The chart is compared with the API's answers for the same session.
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const entries: EntryJson[] = [];
    try {
      entries.push(await postIncome(accountant, `e2e meses ${Date.now()}`, [{ branchId: null, cents: 64_000 }]));
      // A second entry on the earlier date the spec moves to, so the cut month has figures to draw there too.
      const earlier = earlierDate();
      if (earlier)
        entries.push(await postIncome(accountant, `e2e meses antes ${Date.now()}`, [{ branchId: null, cents: 21_000 }], earlier));
      await signIn(page, USERS.finance);
      await page.goto(EXECUTIVE_HOME);
      const answer = await monthlyOf(page);
      const dashboard = await dashboardOf(page);
      const month = Number(today().slice(5, 7));
      expect(answer.months).toHaveLength(month);
      expect(answer.totals.netSales).toBe(dashboard.results!.netSales);
      expect(answer.totals.result).toBe(dashboard.results!.result);

      // The card after "Resultado del año": a column per month from January to this one, the result as a line, one named image.
      const card = page.getByTestId('monthly');
      await expect(card.getByRole('heading', { name: 'Ventas y resultado por mes' })).toBeVisible();
      // The answer's `preliminary` as the tag "Preliminar" in the card's head, as "Resultado del año" carries it (BR-FIN-004 Draft).
      expect(answer.preliminary).toBe(true);
      await expect(card.getByTestId('monthly-preliminary')).toHaveText('Preliminar');
      await expect(card.getByRole('img')).toHaveAttribute(
        'aria-label',
        `Ventas y resultado por mes, del ${display(answer.totals.from)} al ${display(answer.asOf)}`
      );
      await expect(card.locator('.legend')).toHaveText(
        new RegExp(
          seriesOf(answer.months[0])
            .map(([label]) => label)
            .join('\\s+')
        )
      );
      await expect(bands(card)).toHaveCount(month);
      const current = answer.months[month - 1];
      expect(current.netSales).toBeGreaterThanOrEqual(64_000);
      await expect(bands(card).nth(month - 1)).toHaveAttribute('aria-label', bandText(current));

      // The keyboard: one tab stop, the arrows move along the months, the focused month's tooltip gives its figures.
      const tip = await focusCategory(card, month - 1);
      await expect(tip).toContainText(monthText(current));
      await expect(tip).toContainText(`${amount(current.netSales)} Ventas netas`);
      await expect(tip).toContainText(`${amount(current.result)} Resultado`);

      // "Ver tabla": every month's figures, and the total equal to the tiles "Ventas netas" and "Resultado".
      const table = await tableView(card);
      expect(table.rows).toEqual(answer.months.map(rowOf));
      expect(table.total).toEqual(totalOf(answer.months));
      expect(answer.totals.netSales).toBe(dashboard.results!.netSales);
      await expect(page.locator('[data-tile="netSales"]')).toContainText(quetzales(dashboard.results!.netSales));
      await expect(page.locator('[data-tile="result"]')).toContainText(quetzales(dashboard.results!.result));
      await card.getByRole('button', { name: 'Ver gráfica' }).click();

      // An earlier date (UC-REP-007 A2): the months stop at that date's month, cut at the date, and still add up to the tiles.
      if (earlier) {
        const read = page.waitForResponse((response) => response.url().includes(`/api/v1/reports/monthly-results?asOf=${earlier}`));
        await page.getByLabel('Fecha').fill(display(earlier));
        await page.getByLabel('Fecha').blur();
        await read;
        const before = await monthlyOf(page, earlier);
        const dashboardBefore = await dashboardOf(page, earlier);
        expect(before.months).toHaveLength(Number(earlier.slice(5, 7)));
        expect(before.months.at(-1)!.to).toBe(earlier);
        expect(before.months.at(-1)!.netSales).toBeGreaterThanOrEqual(21_000);
        await expect(bands(card)).toHaveCount(before.months.length);
        await expect(bands(card).last()).toHaveAttribute('aria-label', bandText(before.months.at(-1)!));
        // The earlier date is the 1st or the 15th, never a month's last day, so its month is always cut: "dic*" under its column
        // and "*dic: hasta el 1" in the caption (stage 3; the band, the tooltip and the table keep "dic (al 1)").
        const cutMonth = SHORT[Number(earlier.slice(5, 7)) - 1];
        const cutDay = Number(earlier.slice(8, 10));
        await expect(card.locator('svg text.tick[text-anchor="middle"]').last()).toHaveText(`${cutMonth}*`);
        await expect(card.locator('.head .text-caption')).toHaveText(
          `Del ${display(before.totals.from)} al ${display(earlier)} · *${cutMonth}: hasta el ${cutDay}`
        );
        const tableBefore = await tableView(card);
        expect(tableBefore.rows).toEqual(before.months.map(rowOf));
        expect(tableBefore.total).toEqual(totalOf(before.months));
        expect(before.totals.netSales).toBe(dashboardBefore.results!.netSales);
        expect(before.totals.result).toBe(dashboardBefore.results!.result);
      }

      // The chart's failure leaves the tiles shown. The seeds never make the read fail, so the browser gets a 500 for it here.
      await page.route('**/api/v1/reports/monthly-results**', (route) =>
        route.fulfill({ status: 500, json: { code: 'INTERNAL_ERROR', traceId: 'e2e-monthly' } })
      );
      await page.goto(EXECUTIVE_HOME);
      await expect(card.getByRole('button', { name: 'Reintentar' })).toBeVisible();
      await expect(page.locator('[data-tile="netSales"]')).toBeVisible();
      await page.unroute('**/api/v1/reports/monthly-results**');
      await card.getByRole('button', { name: 'Reintentar' }).click();
      await expect(bands(card)).toHaveCount(month);

      // A cashier (CAJERO, no report.read): no card, and the page never asks for the months.
      const cashier = await (await browser.newContext()).newPage();
      try {
        const asked: string[] = [];
        cashier.on('request', (request) => {
          if (request.url().includes('/api/v1/reports/monthly-results')) asked.push(request.url());
        });
        await signIn(cashier, USERS.cashier);
        await cashier.goto(EXECUTIVE_HOME);
        await expect(cashier.getByRole('heading', { level: 1, name: 'Inicio ejecutivo' })).toBeVisible();
        await expect(cashier.getByTestId('monthly')).toHaveCount(0);
        expect(asked).toEqual([]);
      } finally {
        await cashier.context().close();
      }
    } finally {
      for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
      await accountant.context().close();
      await finance.context().close();
    }
  });
});

test.describe('UC-REP-004 The work waiting for me', () => {
  test('TC-REP-004-01 the page "Por atender"', async ({ page, browser }) => {
    // The demo company's seeded supplier "Servicios de Limpieza Brillante, S.A." was requested by COMPRAS_AUX and waits for its
    // review (db/seeds/080_demo_suppliers.sql), so the purchasing reviewer COMPRAS_REV has it to review: nothing is written. The
    // count is the API's, so a supplier another spec left in review in this company is counted too. COMPRAS_REV holds no sale code,
    // so the sale pending certification of the use case's preconditions would not be on this card: it is not created (and the
    // simulated certifier of the e2e stack certifies every sale at once).
    await signIn(page, USERS.reviewer);
    // A page of its own, first in the menu (ADR-0024, 1a).
    await openMenuEntry(page, 'pending');
    await expect(page).toHaveURL(/\/por-atender$/);
    await expect(page.getByRole('heading', { level: 1, name: 'Por atender' })).toBeVisible();
    await expect(page.getByTestId('no-access-notice')).toHaveCount(0);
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
      await auditor.goto('/por-atender');
      expect((await pendingOf(auditor)).lines.filter((item) => item.count > 0)).toEqual([]);
      await expect(auditor.getByTestId('pending-nothing')).toHaveText('Nada por atender.');
    } finally {
      await auditor.context().close();
    }
  });
});

test.describe('UC-REP-004 The period lines (slice 13a)', () => {
  test('TC-REP-004-13 the period lines on the card', async ({ page, browser }) => {
    // December of the past year the period specs close and reopen: closed, a reopening asked by the administrator.
    await signIn(page, USERS.admin);
    await ensureYear(page, CLOSE_YEAR);
    await setPeriod(page, CLOSE_YEAR, 12, 'CLOSED');
    const december = (await periodsOf(page, CLOSE_YEAR)).find((item) => item.month === 12)!;
    const request = december.pendingReopen ?? (await requestReopen(page, december, 'Ajuste autorizado por gerencia'));
    const context = await browser.newContext({ baseURL: WEB_URL, locale: 'es-GT' });
    const finance = await context.newPage();
    try {
      await signIn(finance, USERS.finance);
      // The landing is the splash since ADR-0024; the card is the page "Por atender".
      await finance.goto('/por-atender');
      const line = finance.getByTestId('pending').locator('li[data-kind="PERIOD_REOPEN_APPROVAL"]');
      await expect(line.getByTestId('pending-link')).toHaveText('Reaperturas de período por aprobar');
      await expect(line.getByTestId('pending-count')).toHaveText('1');
      await line.getByTestId('pending-link').click();
      await expect(finance).toHaveURL(/\/contabilidad\/periodos/);
    } finally {
      // Put back: the request rejected by the finance manager, then December reopened as the other specs expect it.
      await context.close();
      await decideReopen(page, request, 'reject');
      await setPeriod(page, CLOSE_YEAR, 12, 'OPEN');
    }
  });
});
