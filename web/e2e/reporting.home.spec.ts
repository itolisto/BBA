import { type Page, expect, test } from '@playwright/test';
import { CLOSE_YEAR, type EntryJson, decideReopen, ensureYear, periodsOf, requestReopen, setPeriod, today, voidEntry } from './support/api';
import { postIncome } from './support/income';
import { createEmployee, freshEmployeeCode, openFile, proposeFileChange, retire } from './support/payroll';
import { amount, bands, focusCategory, tableView } from './support/charts';
import { CREDIT_PEOPLE, creditInApproval, rejectCredit, withPeople } from './support/credit';
import { openMenuEntry } from './support/menu';
import { USERS, fillSignIn, signIn } from './support/session';
import { WEB_URL } from './support/stack';
import { personPage } from './support/suppliers';

interface FigureJson {
  value: number | null;
  level: 'GOOD' | 'WARNING' | 'BAD' | null;
}
interface DashboardJson {
  year: number;
  month: number | null;
  from: string;
  to: string;
  preliminary: boolean;
  results: { netSales: number; result: number; grossMarginBp: FigureJson; netMarginBp: FigureJson } | null;
  receivables: { amount: number; source: 'STORED' | 'AGING' } | null;
  payables: { amount: number; source: 'STORED' | 'AGING' } | null;
  byLine: { total: { netSales: number } } | null;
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

async function dashboardOf(page: Page, month?: number): Promise<DashboardJson> {
  return (await (
    await page.request.get(`/api/v1/reports/dashboard${month ? `?year=${today().slice(0, 4)}&month=${month}` : ''}`)
  ).json()) as DashboardJson;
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
        ['Resultado antes de ISR', month.result],
        ['Presupuesto resultado antes de ISR', month.budget.result]
      ]
    : [
        ['Ventas netas', month.netSales],
        ['Resultado antes de ISR', month.result]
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

/** The last month of this year that has ended (the filter's "Período"), or null in January: its last day is where the card's months stop. */
const earlierMonth = (): { month: number; last: string } | null => {
  const [year, month] = today().split('-').map(Number);
  if (month === 1) return null;
  const last = new Date(Date.UTC(year, month - 1, 0)).getUTCDate();
  return { month: month - 1, last: `${year}-${String(month - 1).padStart(2, '0')}-${String(last).padStart(2, '0')}` };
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
      // The landing is "Por atender" when something waits for the person and the splash otherwise (UX-4); the work waiting depends on
      // what the other specs left, so the answer is pinned to nothing (`page.route`) to reach the splash.
      await page.route('**/api/v1/reports/pending', (route) => route.fulfill({ json: { total: 0, lines: [] } }));
      await page.goto('/ingresar');
      await fillSignIn(page, USERS.admin);
      // "Inicio ejecutivo" is opened from the menu (UC-REP-003 step 1).
      await expect(page.getByTestId('splash')).toBeVisible();
      await expect(page).toHaveURL(/\/$/);
      await openMenuEntry(page, 'executive-home');
      await expect(page.getByRole('heading', { level: 1, name: 'Inicio ejecutivo' })).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`${EXECUTIVE_HOME}$`));
      // "Por atender" and "Su sesión" are pages of their own now.
      await expect(page.getByTestId('pending')).toHaveCount(0);
      await expect(page.getByTestId('session-card')).toHaveCount(0);
      // The board is a navy-workspace screen (ADR-0024, 1i): the shared filter's selects are 36 px high, as text fields are.
      await expect(page.getByTestId('filter-year').locator('.mat-mdc-text-field-wrapper')).toHaveCSS('height', '36px');

      const answer = await dashboardOf(page);
      expect(answer.to).toBe(today());
      expect(answer.from).toBe(`${today().slice(0, 4)}-01-01`);
      const results = page.getByTestId('results');
      await expect(results.getByRole('heading', { name: 'Resultado del período' })).toBeVisible();
      await expect(results.getByTestId('preliminary')).toHaveText('Preliminar');
      await expect(results.locator('[data-tile="netSales"]')).toContainText(quetzales(answer.results!.netSales));
      // With the year's income the gross margin has a value, so its tile carries its level as a status tag.
      expect(answer.results!.grossMarginBp.level).not.toBeNull();
      await expectLevel(page, 'grossMargin', answer.results!.grossMarginBp);
      await expectLevel(page, 'netMargin', answer.results!.netMarginBp);
      // The table by business line adds up to the year's net sales; the liquidity, cash and stock left for the other boards.
      await expect(page.getByTestId('home-by-line')).toBeVisible();
      expect(answer.byLine!.total.netSales).toBe(answer.results!.netSales);
      await expect(page.getByTestId('liquidity')).toHaveCount(0);
      await expect(page.locator('[data-tile="cashAndBanks"]')).toHaveCount(0);
      await expect(page.locator('[data-tile="inventory"]')).toHaveCount(0);
      const balances = page.getByTestId('balances');
      await expect(balances.locator('[data-tile="receivables"]')).toContainText('Cuentas por cobrar');
      await expect(balances.locator('[data-tile="receivables"]')).toContainText(`Al ${display(answer.to)}`);
      await expect(balances.locator('[data-tile="payables"]')).toContainText('Cuentas por pagar');
      // "Ver también": the other boards with the period, and the control centre, for a reader of reports (report.read).
      const seeAlso = page.getByTestId('see-also');
      await expect(seeAlso).toContainText('Ver también');
      const year = today().slice(0, 4);
      await expect(seeAlso.getByTestId('see-control-panel')).toHaveAttribute('href', `/tableros/panel-de-control?anio=${year}`);
      await expect(seeAlso.getByTestId('see-board')).toHaveAttribute('href', `/tableros/junta-directiva?anio=${year}`);
      await expect(seeAlso.getByTestId('see-management')).toHaveAttribute('href', `/tableros/gerencia?anio=${year}`);
      await expect(seeAlso.getByTestId('see-business-lines')).toHaveAttribute('href', `/tableros/lineas-de-negocio?anio=${year}`);
      await expect(seeAlso.getByTestId('see-control-centre')).toHaveAttribute('href', '/reportes/centro-de-control');

      // A month of the filter (BR-REP-024): in the URL, the results are that month's, the agings' tiles are at its end.
      const earlier = earlierMonth();
      if (earlier) {
        const read = page.waitForResponse((response) =>
          response.url().includes(`/api/v1/reports/dashboard?year=${year}&month=${earlier.month}`)
        );
        await page.goto(`${EXECUTIVE_HOME}?anio=${year}&mes=${earlier.month}`);
        await read;
        const before = await dashboardOf(page, earlier.month);
        expect(before.to).toBe(earlier.last);
        await expect(page.locator('[data-tile="receivables"]')).toContainText(`Antigüedad al ${display(earlier.last)}`);
        await expect(page.locator('[data-tile="netSales"]')).toContainText(quetzales(before.results!.netSales));
        // The tabs carry the period along.
        await expect(page.getByTestId('board-tab-board')).toHaveAttribute('href', new RegExp(`mes=${earlier.month}`));
        // A reload keeps the month.
        await page.reload();
        await expect(page).toHaveURL(new RegExp(`mes=${earlier.month}`));
      }

      // "Ver estado de resultados" opens the income statement (UC-FIN-004) from January to the date's month.
      await page.getByTestId('see-income-statement').click();
      await expect(page.getByRole('heading', { level: 1, name: 'Estado de resultados' })).toBeVisible();
      await expect(page).toHaveURL(/\/reportes\/estado-de-resultados\?.*de=\d+/);
    } finally {
      for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
      await accountant.context().close();
      await finance.context().close();
    }
  });

  test('UC-REP-003 A1 a cashier sees only the tiles of their codes, and a user with no profile no figure', async ({ page, browser }) => {
    // CAJERO holds sale.read: the receivables tile only, no ledger section and no table by business line (BR-REP-008).
    await signIn(page, USERS.cashier);
    const answer = await dashboardOf(page);
    await openMenuEntry(page, 'executive-home');
    await expect(page.getByRole('heading', { level: 1, name: 'Inicio ejecutivo' })).toBeVisible();
    await expect(page.getByTestId('results')).toHaveCount(0);
    await expect(page.getByTestId('home-by-line')).toHaveCount(0);
    for (const tile of ['receivables', 'payables'] as const) {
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
      const earlier = earlierMonth();
      if (earlier)
        entries.push(
          await postIncome(
            accountant,
            `e2e meses antes ${Date.now()}`,
            [{ branchId: null, cents: 21_000 }],
            `${earlier.last.slice(0, 8)}01`
          )
        );
      await signIn(page, USERS.finance);
      await page.goto(EXECUTIVE_HOME);
      const answer = await monthlyOf(page);
      const dashboard = await dashboardOf(page);
      const month = Number(today().slice(5, 7));
      expect(answer.months).toHaveLength(month);
      expect(answer.totals.netSales).toBe(dashboard.results!.netSales);
      expect(answer.totals.result).toBe(dashboard.results!.result);

      // The card after "Resultado del período": a column per month from January to this one, the result as a line, one named image.
      const card = page.getByTestId('monthly');
      await expect(card.getByRole('heading', { name: 'Ventas y resultado por mes' })).toBeVisible();
      // The answer's `preliminary` as the tag "Preliminar" in the card's head, as "Resultado del período" carries it (BR-FIN-004 Draft).
      expect(answer.preliminary).toBe(true);
      await expect(card.getByTestId('monthly-preliminary')).toHaveText('Preliminar');
      await expect(card.getByRole('img')).toHaveAttribute(
        'aria-label',
        `Ventas y resultado por mes, del ${display(answer.totals.from)} al ${display(answer.totals.to)}`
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

      // A month of the filter (UC-REP-007 A2, BR-REP-024): the months stop at that month's end, whole, and the table follows.
      if (earlier) {
        const year = today().slice(0, 4);
        const read = page.waitForResponse((response) => response.url().includes(`/api/v1/reports/monthly-results?asOf=${earlier.last}`));
        await page.goto(`${EXECUTIVE_HOME}?anio=${year}&mes=${earlier.month}`);
        await read;
        const before = await monthlyOf(page, earlier.last);
        expect(before.months).toHaveLength(earlier.month);
        expect(before.months.at(-1)!.to).toBe(earlier.last);
        expect(before.months.at(-1)!.netSales).toBeGreaterThanOrEqual(21_000);
        await expect(bands(card)).toHaveCount(before.months.length);
        await expect(bands(card).last()).toHaveAttribute('aria-label', bandText(before.months.at(-1)!));
        const tableBefore = await tableView(card);
        expect(tableBefore.rows).toEqual(before.months.map(rowOf));
        expect(tableBefore.total).toEqual(totalOf(before.months));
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

  // V338 HR-3 (BR-PRL-077): a file change waiting counts in the pay change line, which opens "Cambios de sueldo y prestaciones".
  test('TC-REP-004-24 a file change counts in "Cambios de pago por aprobar"', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const context = await browser.newContext({ baseURL: WEB_URL, locale: 'es-GT' });
    const finance = await context.newPage();
    let fileId: string | null = null;
    try {
      await signIn(finance, USERS.finance);
      const counted = async (): Promise<number> => {
        await finance.goto('/por-atender');
        // The card shows before its lines are read: without them the count would read as 0.
        await expect(finance.getByTestId('pending').locator('ul.lines, [data-testid="pending-nothing"]')).toBeVisible();
        const line = finance.getByTestId('pending').locator('li[data-kind="PAYROLL_CHANGE_APPROVAL"]');
        return (await line.count()) === 0 ? 0 : Number(await line.getByTestId('pending-count').innerText());
      };
      const before = await counted();
      fileId = (await openFile(page, employeeId, freshEmployeeCode())).id;
      await proposeFileChange(page, fileId, 'LIBRO', { nationality: null }, { nationality: 'Guatemalteca' });
      // A draft counts for nobody.
      await proposeFileChange(page, fileId, 'ORGANIZACION', { department: null }, { department: 'Operaciones' }, 'Prueba e2e', true);
      expect(await counted()).toBe(before + 1);
      const line = finance.getByTestId('pending').locator('li[data-kind="PAYROLL_CHANGE_APPROVAL"]');
      await line.getByTestId('pending-link').click();
      await expect(finance).toHaveURL(/\/nomina\/cambios\?estado=PENDIENTE/);
    } finally {
      await context.close();
      await retire(browser, page, fileId, employeeId);
    }
  });
});

test.describe('UC-REP-004 The association lines (T-ASOC S5)', () => {
  // The Gerencia's approver (db/seeds/025) holds the credit, lot-approval and exception codes but no release seat: the credit line counts
  // the credits it may decide and links to the approvals page narrowed to those (`decidir=si`); the lot-cancellation and exception
  // lines show for it (its codes), and the release line does not (no seat code).
  test('TC-REP-004-31 a credit to decide counts for the Gerencia and opens the approvals page', async ({ browser }) => {
    await withPeople(browser, CREDIT_PEOPLE, async (people) => {
      const counted = async (): Promise<number> =>
        (await pendingOf(people.gerencia)).lines.find((item) => item.kind === 'ASOC_CREDIT_APPROVAL')?.count ?? 0;
      const before = await counted();
      const { loan } = await creditInApproval(people);
      try {
        expect(await counted()).toBe(before + 1);
        const kinds = (await pendingOf(people.gerencia)).lines.map((item) => item.kind);
        expect(kinds).toContain('ASOC_CREDIT_APPROVAL');
        expect(kinds).not.toContain('ASOC_RELEASE_SIGNATURE');
        expect(kinds).toContain('ASOC_LOT_CANCEL_APPROVAL');
        expect(kinds).toContain('ASOC_EXCEPTION_APPROVAL');
        await people.gerencia.goto('/por-atender');
        const line = people.gerencia.getByTestId('pending').locator('li[data-kind="ASOC_CREDIT_APPROVAL"]');
        await expect(line.getByTestId('pending-link')).toHaveText('Créditos de asociados por decidir');
        await expect(line.getByTestId('pending-count')).toHaveText(String(before + 1));
        await line.getByTestId('pending-link').click();
        await expect(people.gerencia).toHaveURL(/\/asociacion\/autorizaciones\?tipo=CREDIT&decidir=si/);
        await expect(people.gerencia.getByTestId('approvals').locator(`tr[data-folio="${loan.folio}"]`)).toBeVisible();
      } finally {
        await rejectCredit(people.gerencia, loan);
      }
    });
  });
});
