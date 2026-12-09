import { type Page, expect, test } from '@playwright/test';
import { today } from './support/api';
import { choose } from './support/inventory';
import { openMenuEntry } from './support/menu';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';

// Slice 18b stage 3: "Panel de control" (UC-REP-008), "Gerencia" (UC-REP-009) and the business-line matrix (UC-REP-018) in the
// boards' frame. The screens are compared with the API's answer for the same session and period, so the specs hold whatever the
// other specs left in the demo company. They only read.

interface FigureJson {
  value: number | null;
  level: 'GOOD' | 'WARNING' | 'BAD' | null;
}
interface LineJson {
  line: { code: string; name: string } | null;
  netSales: number;
  operatingResult: number;
}
interface PanelJson {
  from: string;
  to: string;
  netSales: number;
  byLine: { rows: LineJson[]; total: { netSales: number } } | null;
  months: { month: string; netSales: number }[];
  control: { entries: number | null; invoices: number | null; stockAlerts: number | null; criticalEvents: number | null };
}
interface ManagementJson {
  from: string;
  to: string;
  liquidity: { currentRatio: FigureJson; quickRatio: FigureJson } | null;
  results: { grossMarginBp: FigureJson; operatingMarginBp: FigureJson; netMarginBp: FigureJson } | null;
}
interface MatrixJson {
  from: string;
  to: string;
  columns: { line: { code: string; name: string } | null; figures: { netSales: number; operatingResult: number } }[];
  total: { netSales: number; operatingResult: number };
}

const MONTHS = [
  'Enero',
  'Febrero',
  'Marzo',
  'Abril',
  'Mayo',
  'Junio',
  'Julio',
  'Agosto',
  'Septiembre',
  'Octubre',
  'Noviembre',
  'Diciembre'
];
const LEVEL = { GOOD: 'Sano', WARNING: 'Atención', BAD: 'Riesgo' } as const;
const THIS_YEAR = today().slice(0, 4);

/** The last month that has ended this year (the filter's "Período" offers it), or null in January. */
const earlierMonth = (): number | null => {
  const month = Number(today().slice(5, 7));
  return month > 1 ? month - 1 : null;
};

const display = (iso: string): string => iso.split('-').reverse().join('/');

async function read<T>(page: Page, path: string): Promise<T> {
  const answer = await page.request.get(path);
  expect(answer.ok()).toBe(true);
  return (await answer.json()) as T;
}

/** The frame's "Imprimir / PDF" with the browser's print replaced by a counter. */
async function stubPrint(page: Page): Promise<void> {
  await page.evaluate(() => {
    (window as unknown as { printed: number }).printed = 0;
    window.print = () => {
      (window as unknown as { printed: number }).printed++;
    };
  });
}

test.describe('UC-REP-008 Panel de control', () => {
  test('TC-REP-008-01 the board on screen, a month and print', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'control-panel');
    await expect(page).toHaveURL(/\/tableros\/panel-de-control/);
    await expect(page.getByRole('heading', { level: 1, name: 'Panel de control' })).toBeVisible();
    await expect(page.getByTestId('board-tab-control-panel')).toHaveAttribute('aria-current', 'page');

    const year = await read<PanelJson>(page, `/api/v1/reports/panel?year=${THIS_YEAR}`);
    await expect(page.getByTestId('panel-range')).toContainText(`${display(year.from)} al ${display(year.to)}`);

    // The four tiles, the table by business line with "Corporativo" and "Total", the months and the four counts.
    const tiles = page.getByTestId('panel-tiles');
    await expect(tiles.locator('[data-tile="netSales"]')).toContainText(`Q ${money(year.netSales)}`);
    for (const tile of ['receivables', 'inventory', 'cashAndBanks']) await expect(tiles.locator(`[data-tile="${tile}"]`)).toBeVisible();
    const byLine = page.getByTestId('panel-by-line');
    await expect(byLine.getByRole('heading', { name: 'Actividad por línea de negocio' })).toBeVisible();
    await expect(byLine.locator('tr[data-line="08"]')).toContainText('Corporativo');
    await expect(byLine.getByTestId('by-line-total').getByTestId('total-net-sales')).toHaveText(money(year.byLine!.total.netSales));
    expect(year.byLine!.total.netSales).toBe(year.netSales);
    await expect(page.getByTestId('panel-months').getByRole('heading', { name: 'Evolución de la operación' })).toBeVisible();
    await expect(page.getByTestId('months').locator('tbody tr')).toHaveCount(year.months.length);
    const control = page.getByTestId('panel-control');
    await expect(control.getByRole('heading', { name: 'Control operativo' })).toBeVisible();
    for (const [tile, count] of [
      ['entries', year.control.entries],
      ['invoices', year.control.invoices],
      ['stockAlerts', year.control.stockAlerts],
      ['criticalEvents', year.control.criticalEvents]
    ] as const) {
      await expect(control.locator(`[data-tile="${tile}"]`)).toContainText(String(count));
    }

    // A line's name opens the matrix filtered to it, with the period.
    await byLine.getByTestId('line-link').first().click();
    await expect(page).toHaveURL(/\/tableros\/lineas-de-negocio\?.*linea=/);
    await expect(page).toHaveURL(new RegExp(`anio=${THIS_YEAR}`));
    await page.goBack();

    // A month of the filter: in the URL, the figures are that month's.
    const month = earlierMonth();
    if (month) {
      const answer = page.waitForResponse((response) => response.url().includes(`/api/v1/reports/panel?year=${THIS_YEAR}&month=${month}`));
      await choose(page, page.getByTestId('filter-month'), MONTHS[month - 1]);
      await answer;
      await expect(page).toHaveURL(new RegExp(`mes=${month}`));
      const chosen = await read<PanelJson>(page, `/api/v1/reports/panel?year=${THIS_YEAR}&month=${month}`);
      await expect(page.getByTestId('panel-tiles').locator('[data-tile="netSales"]')).toContainText(`Q ${money(chosen.netSales)}`);
      await expect(page.getByTestId('months').locator('tbody tr')).toHaveCount(1);
      await expect(page.getByTestId('months-total')).toHaveCount(0);
    }

    // Print: the frame's button runs the board's own print; the filter is not on paper, the heading is.
    await stubPrint(page);
    const company = page.waitForResponse((response) => /\/api\/v1\/company$/.test(response.url()) && response.ok());
    await page.getByTestId('print').click();
    await company;
    await expect.poll(() => page.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(1);
    await page.emulateMedia({ media: 'print' });
    const head = page.getByTestId('print-head');
    await expect(head).toContainText('Panel de control');
    await expect(head).toContainText('PRELIMINAR');
    await expect(page.getByTestId('board-filter')).toBeHidden();
    await expect(page.getByTestId('board-frame')).toBeHidden();
    await page.emulateMedia({ media: 'screen' });
  });

  test("TC-REP-008-08 a profile lacking a count's code shows no zero in its place", async ({ page }) => {
    // FIN_GER holds report.read and not audit.read: the four counts are each gated by their own code.
    await signIn(page, USERS.finance);
    await page.goto(`/tableros/panel-de-control?anio=${THIS_YEAR}`);
    const answer = await read<PanelJson>(page, `/api/v1/reports/panel?year=${THIS_YEAR}`);
    expect(answer.control.criticalEvents).toBeNull();
    const control = page.getByTestId('panel-control');
    await expect(control.getByRole('heading', { name: 'Control operativo' })).toBeVisible();
    await expect(control.locator('[data-tile="criticalEvents"]')).toHaveCount(0);
    await expect(control).not.toContainText('Eventos críticos en el período');
    await expect(control.getByTestId('see-critical')).toHaveCount(0);
  });
});

test.describe('UC-REP-009 Gerencia', () => {
  test('TC-REP-009-01 the board on screen, last month and the links', async ({ page }) => {
    await signIn(page, USERS.finance);
    await page.goto(`/tableros/gerencia?anio=${THIS_YEAR}`);
    await expect(page.getByRole('heading', { level: 1, name: 'Gerencia' })).toBeVisible();
    await expect(page.getByTestId('board-tab-management')).toHaveAttribute('aria-current', 'page');

    const month = earlierMonth();
    if (month) {
      const answer = page.waitForResponse((response) =>
        response.url().includes(`/api/v1/reports/management?year=${THIS_YEAR}&month=${month}`)
      );
      await choose(page, page.getByTestId('filter-month'), MONTHS[month - 1]);
      await answer;
      await expect(page).toHaveURL(new RegExp(`mes=${month}`));
    }
    const query = month ? `year=${THIS_YEAR}&month=${month}` : `year=${THIS_YEAR}`;
    const management = await read<ManagementJson>(page, `/api/v1/reports/management?${query}`);

    // The four tiles with their levels and interpretations; the sections.
    const tiles = page.getByTestId('management-tiles');
    for (const [key, figure] of [
      ['currentRatio', management.liquidity!.currentRatio],
      ['quickRatio', management.liquidity!.quickRatio]
    ] as const) {
      await expect(tiles.locator(`[data-tile="${key}"]`)).toBeVisible();
      if (figure.level) {
        await expect(tiles.getByTestId(`level-${key}`)).toHaveText(LEVEL[figure.level]);
        await expect(tiles.getByTestId(`reading-${key}`)).toHaveText(/\S/);
      } else {
        await expect(tiles.getByTestId(`level-${key}`)).toHaveCount(0);
        await expect(tiles.getByTestId(`reading-${key}`)).toHaveCount(0);
      }
    }
    for (const tile of ['cashAndBanks', 'resultBeforeTax']) await expect(tiles.locator(`[data-tile="${tile}"]`)).toBeVisible();
    for (const section of ['management-by-line', 'management-position', 'management-results']) {
      await expect(page.getByTestId(section)).toBeVisible();
    }

    // The operating margin has no level, so no interpretation; the margins that have one show it.
    const operating = page.getByTestId('results').locator('tr[data-figure="operatingMargin"]');
    await expect(operating.getByTestId('level-operatingMargin')).toHaveCount(0);
    await expect(operating.getByTestId('reading')).toHaveText('');
    for (const [key, figure] of [
      ['grossMargin', management.results!.grossMarginBp],
      ['netMargin', management.results!.netMarginBp]
    ] as const) {
      const row = page.getByTestId('results').locator(`tr[data-figure="${key}"]`);
      if (figure.level) {
        await expect(row.getByTestId(`level-${key}`)).toHaveText(LEVEL[figure.level]);
        await expect(row.getByTestId('reading')).toHaveText(/\S/);
      } else await expect(row.getByTestId(`level-${key}`)).toHaveCount(0);
    }

    // "Estado de resultados" opens UC-FIN-004 for the period; "Balance general" UC-FIN-005.
    await expect(page.getByTestId('see-balance-sheet')).toHaveAttribute('href', /\/reportes\/balance-general\?/);
    await page.getByTestId('see-income-statement').click();
    await expect(page.getByRole('heading', { level: 1, name: 'Estado de resultados' })).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`anio=${THIS_YEAR}`));
  });
});

test.describe('UC-REP-018 Rentabilidad por línea de negocio', () => {
  test('TC-REP-018-01 the matrix on screen, its accounts, Corporativo and print', async ({ page }) => {
    await signIn(page, USERS.finance);
    await openMenuEntry(page, 'business-line-profitability');
    await expect(page).toHaveURL(/\/tableros\/lineas-de-negocio/);
    await expect(page.getByRole('heading', { level: 1, name: 'Rentabilidad por línea de negocio' })).toBeVisible();

    const matrix = await read<MatrixJson>(page, `/api/v1/reports/business-line-matrix?year=${THIS_YEAR}`);
    // The 13 rows per column, "Sin línea asignada" and "Total" among the columns.
    const table = page.getByTestId('matrix');
    await expect(table.locator('tbody tr[data-row]')).toHaveCount(13);
    await expect(table.locator('thead th[data-column="unassigned"]')).toHaveText('Sin línea asignada');
    await expect(table.locator('thead th[data-column="total"]')).toHaveText('Total');
    await expect(table.locator('thead th.num')).toHaveCount(matrix.columns.length + 1);
    await expect(table.locator('tr[data-row="netSales"] [data-testid="total-cell"]')).toContainText(money(matrix.total.netSales));
    // The bars of each line's share of the operating result are drawn only with every line.
    await expect(page.getByTestId('matrix-bars')).toBeVisible();

    // The CSV is a button of the page.
    await expect(page.getByTestId('csv').getByRole('button')).toBeEnabled();

    // "Ver cuentas contables": the accounts with movement, in the URL.
    await page.getByTestId('toggle-accounts').click();
    await expect(page).toHaveURL(/cuentas=1/);
    await expect(page.getByTestId('matrix-accounts')).toBeVisible();

    // Corporativo alone: its column with its tiles, no total column, no bars; the line in the URL.
    const corporate = matrix.columns.find((column) => column.line?.code === '08')!;
    expect(corporate).toBeTruthy();
    await choose(page, page.getByTestId('filter-line'), `${corporate.line!.code} ${corporate.line!.name}`);
    await expect(page).toHaveURL(/linea=/);
    await expect(table.locator('thead th.num')).toHaveCount(1);
    await expect(table.locator('thead th[data-column="08"]')).toContainText('Corporativo');
    await expect(page.getByTestId('matrix-bars')).toHaveCount(0);
    await expect(page.getByTestId('matrix-tiles')).toBeVisible();

    // Print: the frame's button runs the page's own print; the filter and the toggle are not on paper.
    await stubPrint(page);
    const company = page.waitForResponse((response) => /\/api\/v1\/company$/.test(response.url()) && response.ok());
    await page.getByTestId('print').click();
    await company;
    await expect.poll(() => page.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(1);
    await page.emulateMedia({ media: 'print' });
    await expect(page.getByTestId('print-head')).toContainText('Rentabilidad por línea de negocio');
    await expect(page.getByTestId('board-filter')).toBeHidden();
    await expect(page.getByTestId('toggle-accounts')).toBeHidden();
    await page.emulateMedia({ media: 'screen' });
  });
});
