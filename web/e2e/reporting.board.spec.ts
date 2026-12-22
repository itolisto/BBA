import { type Page, expect, test } from '@playwright/test';
import { type EntryJson, today, voidEntry } from './support/api';
import { postIncome } from './support/income';
import { branchId } from './support/purchase-orders';
import { amount, bands, ranked, share, tableView } from './support/charts';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

interface FigureJson {
  value: number | null;
  level: 'GOOD' | 'WARNING' | 'BAD' | null;
}
interface BoardJson {
  year: number;
  month: number | null;
  from: string;
  to: string;
  years: { year: number; netSales: number; operatingResult: number }[];
  regions: {
    rows: { value: { code: string; name: string } | null; netSales: number; result: number }[];
    totals: { netSales: number; result: number };
  };
  results: { netSales: number; operatingResult: number; result: number; operatingMarginBp: FigureJson };
}

interface MonthlyJson {
  preliminary: boolean;
  months: { month: string; netSales: number; result: number }[];
  totals: { netSales: number; result: number };
}

/** A region's share of the net sales in basis points, half away from zero (the page's own arithmetic). */
const shareBp = (part: number, total: number): number | null => (total > 0 ? Math.round((part * 10_000) / total) : null);

const dates = (from: string, to: string): string => `Del ${from.split('-').reverse().join('/')} al ${to.split('-').reverse().join('/')}`;

async function boardOf(page: Page, year: number): Promise<BoardJson> {
  return (await (await page.request.get(`/api/v1/reports/board?year=${year}`)).json()) as BoardJson;
}

// The accountant posts one entry today with income on a branch of region 01 and one of region 02, so the year has income in two
// regions; the finance manager (FIN_GER) reads the board and voids the entry in `finally` (an entry's author cannot void it,
// BR-APR-007); an entry and its reversal net to zero. The screen is compared with the API's answer for the same year.

test.describe('UC-REP-005 Board view of a year', () => {
  test('TC-REP-005-01 board on screen and in print', async ({ page, browser }) => {
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const entries: EntryJson[] = [];
    const year = Number(today().slice(0, 4));
    try {
      entries.push(
        await postIncome(accountant, `e2e junta directiva ${Date.now()}`, [
          { branchId: await branchId(accountant, '0101'), cents: 40_000 },
          { branchId: await branchId(accountant, '0201'), cents: 20_000 }
        ])
      );
      await signIn(page, USERS.finance);
      const board = await boardOf(page, year);
      const regionIncome = (code: string): number => board.regions.rows.find((row) => row.value?.code === code)?.netSales ?? 0;
      expect(regionIncome('01')).toBeGreaterThanOrEqual(40_000);
      expect(regionIncome('02')).toBeGreaterThanOrEqual(20_000);

      await openMenuEntry(page, 'board');
      await expect(page.getByRole('heading', { level: 1, name: 'Junta directiva' })).toBeVisible();
      // Full screen in the boards' frame (ADR-0024, 1d): no rail; the frame's tab is the chosen one.
      await expect(page).toHaveURL(/\/tableros\/junta-directiva/);
      await expect(page.locator('mat-sidenav')).toHaveCount(0);
      await expect(page.getByTestId('board-tab-board')).toHaveAttribute('aria-current', 'page');
      await expect(page.getByTestId('preliminary')).toHaveText('Preliminar');
      await expect(page.getByTestId('as-of')).toHaveText(dates(board.from, board.to));
      // The filter every board shares and the cards at its head (BR-REP-024, V231's top cards).
      await expect(page.getByTestId('board-filter')).toBeVisible();
      for (const key of ['netSales', 'operatingResult', 'operatingMargin'])
        await expect(page.getByTestId('board-tiles').locator(`[data-tile="${key}"]`)).toBeVisible();
      await expect(page.getByTestId('board-tiles').locator('[data-tile="netSales"]')).toContainText(money(board.results.netSales));

      // The year's card (the years the company opened, oldest first).
      await expect(page.getByTestId('years').locator('[data-year]')).toHaveCount(board.years.length);
      await expect(page.getByTestId('years').locator(`[data-year="${year}"]`)).toContainText('Ventas netas');
      await expect(page.getByTestId('board-by-line')).toBeVisible();

      // The regions with "Sin asignar" last and the grand total at 100.0 %, their net sales.
      // The section's own heading (the chart's card beside the table has its heading too).
      await expect(page.locator('#regions-heading')).toContainText('Ventas netas por región');
      const table = page.getByTestId('regions');
      for (const code of ['01', '02']) {
        await expect(table.locator(`tr[data-code="${code}"]`).getByTestId('row-income')).toHaveText(money(regionIncome(code)));
      }
      await expect(table.locator('tbody tr').last()).toHaveAttribute('data-code', 'unassigned');
      const totals = page.getByTestId('totals');
      await expect(totals).toContainText('Total');
      await expect(totals.getByTestId('total-income')).toHaveText(money(board.regions.totals.netSales));
      await expect(totals.getByTestId('total-share')).toHaveText('100.0 %');

      // The operating margin has no level (BR-REP-007).
      await expect(page.getByTestId('board-tiles').locator('[data-tile="operatingMargin"] [data-testid="level"]')).toHaveCount(0);

      // Print (UC-REP-005 A2): the company, the board's title and "PRELIMINAR" in the heading; the filter is not on paper.
      await page.emulateMedia({ media: 'print' });
      const head = page.getByTestId('print-head');
      await expect(head).toContainText('Empresa Demo, S.A.');
      await expect(head).toContainText('Junta directiva');
      await expect(head).toContainText('PRELIMINAR');
      await expect(page.getByTestId('board-filter')).toBeHidden();
      await expect(page.getByTestId('regions')).toBeVisible();
      await page.emulateMedia({ media: 'screen' });
    } finally {
      for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
      await accountant.context().close();
      await finance.context().close();
    }
  });

  test('TC-REP-005-07 the board charts', async ({ page, browser }) => {
    // Slice 11b: "Comparación de años", "Ventas y resultado por mes" and "Ingresos por región". As TC-REP-005-01: the accountant
    // posts one income entry today (so the year has income to share) and the finance manager reads the board and voids it in `finally`.
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const entries: EntryJson[] = [];
    const year = Number(today().slice(0, 4));
    try {
      entries.push(await postIncome(accountant, `e2e graficas junta ${Date.now()}`, [{ branchId: null, cents: 52_000 }]));
      await signIn(page, USERS.finance);
      const board = await boardOf(page, year);
      // The current year: the board asks the months at today, with no asOf (UC-REP-007 step 2).
      const monthly = (await (await page.request.get('/api/v1/reports/monthly-results')).json()) as MonthlyJson;
      const card = board.years.find((item) => item.year === year)!;
      expect(monthly.totals.netSales).toBe(card.netSales);
      expect(monthly.totals.result).toBe(board.results.result);

      const read = page.waitForResponse((response) => /\/api\/v1\/reports\/monthly-results$/.test(response.url()));
      await page.goto(`/tableros/junta-directiva?anio=${year}`);
      await read;

      // "Comparación de años": per year its net sales and result; the table holds what the year cards say. With one year there is nothing
      // to compare, so the chart is not drawn (REP-10).
      const years = page.getByTestId('years-chart');
      if (board.years.length > 1) {
        await expect(years.getByRole('heading', { name: 'Ventas netas y resultado operativo por año' })).toBeVisible();
        await expect(bands(years)).toHaveCount(board.years.length);
        const yearsTable = await tableView(years);
        expect(yearsTable.rows).toEqual(
          board.years.map((item) => [String(item.year), amount(item.netSales), amount(item.operatingResult)])
        );
        expect(yearsTable.total).toBeNull();
      } else {
        await expect(years).toHaveCount(0);
      }
      await expect(page.getByTestId('years').locator(`[data-year="${year}"]`)).toContainText(`Q ${money(card.netSales)}`);
      if (board.years.length > 1) await years.getByRole('button', { name: 'Ver gráfica' }).click();

      // "Ventas y resultado por mes": a column per month to the current one; its total equals the year card.
      const months = page.getByTestId('monthly');
      await expect(bands(months)).toHaveCount(Number(today().slice(5, 7)));
      // The answer's `preliminary` as the tag "Preliminar" in the card's head (BR-FIN-004 Draft), on screen and on paper.
      expect(monthly.preliminary).toBe(true);
      await expect(months.getByTestId('monthly-preliminary')).toHaveText('Preliminar');
      const monthsTable = await tableView(months);
      // With a version in force the budget's two series sit beside the figures they plan (net sales, budgeted net sales, result,
      // budgeted result); other specs leave the current year with one, so the actual's columns are picked either way.
      const actual = (cells: string[]) => (cells.length === 4 ? [cells[0], cells[2]] : cells);
      expect(monthsTable.rows.map((row) => actual(row.slice(1)))).toEqual(
        monthly.months.map((item) => [amount(item.netSales), amount(item.result)])
      );
      expect(monthsTable.total).not.toBeNull();
      expect([monthsTable.total![0], ...actual(monthsTable.total!.slice(1))]).toEqual([
        'Total',
        amount(card.netSales),
        amount(board.results.result)
      ]);
      await months.getByRole('button', { name: 'Ver gráfica' }).click();

      // "Ventas netas por región": a bar per row of the regions table, "Sin asignar" included, the largest net sales first, each
      // named with its net sales and share; the table view holds the regions table's net sales and share.
      const regions = page.getByTestId('regions-chart');
      await expect(regions.getByRole('heading', { name: 'Ventas netas por región' })).toBeVisible();
      const total = board.regions.totals.netSales;
      const name = (row: BoardJson['regions']['rows'][number]) => row.value?.name ?? 'Sin asignar';
      const order = ranked(board.regions.rows, (row) => row.netSales);
      await expect(bands(regions)).toHaveCount(board.regions.rows.length);
      for (const [i, row] of order.entries()) {
        await expect(bands(regions).nth(i)).toHaveAttribute(
          'aria-label',
          `${name(row)}: Ventas netas ${amount(row.netSales)}, % participación ${share(shareBp(row.netSales, total))}`
        );
      }
      const regionsTable = await tableView(regions);
      expect(regionsTable.rows).toEqual(order.map((row) => [name(row), amount(row.netSales), share(shareBp(row.netSales, total))]));
      const boardRegions = page.getByTestId('regions');
      for (const row of board.regions.rows) {
        const line = boardRegions.locator(`tr[data-code="${row.value?.code ?? 'unassigned'}"]`);
        await expect(line.getByTestId('row-income')).toHaveText(money(row.netSales));
        await expect(line.getByTestId('row-share')).toHaveText(share(shareBp(row.netSales, total)));
      }
      await regions.getByRole('button', { name: 'Ver gráfica' }).click();

      // Print: the three charts are on paper with the board, their toggles are not.
      await page.emulateMedia({ media: 'print' });
      if (board.years.length > 1) await expect(years.getByRole('img')).toBeVisible();
      await expect(months.getByRole('img')).toBeVisible();
      await expect(months.getByTestId('monthly-preliminary')).toBeVisible();
      await expect(regions.getByRole('img')).toBeVisible();
      if (board.years.length > 1) await expect(years.getByRole('button', { name: 'Ver tabla' })).toBeHidden();
      await expect(months.getByRole('button', { name: 'Ver tabla' })).toBeHidden();
      await expect(regions.getByRole('button', { name: 'Ver tabla' })).toBeHidden();
      await page.emulateMedia({ media: 'screen' });
    } finally {
      for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
      await accountant.context().close();
      await finance.context().close();
    }
  });
});

test.describe('ADR-0024 The boards full screen', () => {
  test('the frame: no rail, the tabs, the old address, the back button and "Menú principal"', async ({ page }) => {
    const year = Number(today().slice(0, 4));
    await signIn(page, USERS.finance);
    // From the menu, the first board: full screen, no rail and no menu button; the company under "BBA CORE".
    await openMenuEntry(page, 'executive-home');
    await expect(page).toHaveURL(/\/tableros\/inicio-ejecutivo$/);
    await expect(page.getByTestId('board-frame')).toBeVisible();
    await expect(page.locator('mat-sidenav')).toHaveCount(0);
    await expect(page.getByTestId('open-menu')).toHaveCount(0);
    await expect(page.getByTestId('board-company')).toHaveText(/^BBA CORE · .+/);
    await expect(page.getByTestId('board-tab-executive-home')).toHaveAttribute('aria-current', 'page');
    await expect(page.getByTestId('board-home')).toHaveText('Menú principal');
    // The board's title is the frame's, its only h1 (stage 5b). One print path: the frame's "Imprimir / PDF" runs the board's own
    // print, which reads the company's legal name and NIT for the paper's heading first (stage 5c: "Inicio ejecutivo" prints too, the
    // user's decision of 2026-12-08, UC-REP-003 A4).
    await expect(page.getByTestId('board-title')).toHaveText('Inicio ejecutivo');
    await expect(page.getByRole('heading', { level: 1 })).toHaveCount(1);
    await page.evaluate(() => {
      (window as unknown as { printed: number }).printed = 0;
      window.print = () => {
        (window as unknown as { printed: number }).printed++;
      };
    });
    const homePrint = page.getByTestId('board-frame').getByTestId('print');
    await expect(page.getByTestId('print')).toHaveCount(1);
    await expect(homePrint).toHaveText(/Imprimir \/ PDF/);
    await expect(homePrint).toBeEnabled();
    const company = page.waitForResponse((response) => /\/api\/v1\/company$/.test(response.url()) && response.ok());
    await homePrint.click();
    await company;
    await expect.poll(() => page.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(1);
    await expect(page.getByTestId('print-head')).toContainText('Inicio ejecutivo');
    await expect(page.getByTestId('see-also')).toHaveClass(/no-print/);

    // A tab opens the other board; the back button returns to the first.
    await page.getByTestId('board-tab-board').click();
    await expect(page.getByTestId('board-frame').getByRole('heading', { level: 1, name: 'Junta directiva' })).toBeVisible();
    await expect(page.getByRole('heading', { level: 1 })).toHaveCount(1);
    await expect(page.getByTestId('board-tab-board')).toHaveAttribute('aria-current', 'page');
    // The same path on "Junta directiva".
    const print = page.getByTestId('board-frame').getByTestId('print');
    await expect(page.getByTestId('print')).toHaveCount(1);
    await expect(print).toBeEnabled();
    const boardCompany = page.waitForResponse((response) => /\/api\/v1\/company$/.test(response.url()) && response.ok());
    await print.click();
    await boardCompany;
    await expect.poll(() => page.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(2);
    await expect(page.getByTestId('print-company')).toHaveText(/\S/);
    await page.goBack();
    await expect(page).toHaveURL(/\/tableros\/inicio-ejecutivo$/);
    await expect(page.getByRole('heading', { level: 1, name: 'Inicio ejecutivo' })).toBeVisible();

    // The board's old address redirects (the current year is the board's default, so the page drops it from the address); a reload
    // of a deep link stays in the frame.
    await page.goto(`/reportes/junta-directiva?anio=${year}`);
    await expect(page).toHaveURL(/\/tableros\/junta-directiva/);
    await page.reload();
    await expect(page.getByTestId('board-frame')).toBeVisible();

    // The header and the tabs are not on paper.
    await page.emulateMedia({ media: 'print' });
    await expect(page.getByTestId('board-frame')).toBeHidden();
    await page.emulateMedia({ media: 'screen' });

    // "Menú principal" goes back to the splash, with the rail.
    await page.getByTestId('board-home').click();
    await expect(page).toHaveURL(/\/$/);
    await expect(page.getByTestId('splash')).toBeVisible();
    await expect(page.locator('mat-sidenav')).toHaveCount(1);
  });

  test('a cashier has "Inicio ejecutivo" alone in the frame, and "Junta directiva" is refused', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await page.goto('/tableros/inicio-ejecutivo');
    await expect(page.getByTestId('board-tab-executive-home')).toBeVisible();
    await expect(page.getByTestId('board-tab-board')).toHaveCount(0);
    await page.goto('/tableros/junta-directiva');
    await expect(page.getByTestId('no-access')).toBeVisible();
  });
});
