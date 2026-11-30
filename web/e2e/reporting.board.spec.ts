import { type Page, expect, test } from '@playwright/test';
import { type EntryJson, today, voidEntry } from './support/api';
import { postIncome } from './support/income';
import { branchId } from './support/purchase-orders';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

interface FigureJson {
  value: number | null;
  level: 'GOOD' | 'WARNING' | 'BAD' | null;
}
interface BoardJson {
  year: number;
  asOf: string;
  years: { year: number }[];
  regions: { rows: { value: { code: string } | null; income: number; result: number }[]; totals: { income: number; result: number } };
  kpis: {
    results: { grossMarginBp: FigureJson; netMarginBp: FigureJson };
    liquidity: { currentRatio: FigureJson; quickRatio: FigureJson };
  };
}

const LEVEL = { GOOD: 'Sano', WARNING: 'Atención', BAD: 'Riesgo' } as const;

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
      const regionIncome = (code: string): number => board.regions.rows.find((row) => row.value?.code === code)?.income ?? 0;
      expect(regionIncome('01')).toBeGreaterThanOrEqual(40_000);
      expect(regionIncome('02')).toBeGreaterThanOrEqual(20_000);

      await page.locator('[data-menu="board"]').click();
      await expect(page.getByRole('heading', { level: 1, name: `Junta directiva ${year}` })).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`/reportes/junta-directiva\\?anio=${year}`));
      await expect(page.locator('[data-menu="board"]')).toHaveAttribute('aria-current', 'page');
      await expect(page.getByTestId('preliminary')).toHaveText('Preliminar');
      await expect(page.getByTestId('as-of')).toHaveText(`Cifras al ${board.asOf.split('-').reverse().join('/')}`);

      // The year's card (the years the company opened, oldest first).
      await expect(page.getByTestId('years').locator('[data-year]')).toHaveCount(board.years.length);
      await expect(page.getByTestId('years').locator(`[data-year="${year}"]`)).toContainText('Ventas netas');

      // The regions with "Sin asignar" last and the grand total at 100.0 %, labelled as income with other income.
      await expect(page.getByTestId('regions-section').getByRole('heading', { level: 2 })).toContainText(
        'Ingresos por región (ventas netas y otros ingresos)'
      );
      const table = page.getByTestId('regions');
      for (const code of ['01', '02']) {
        await expect(table.locator(`tr[data-code="${code}"]`).getByTestId('row-income')).toHaveText(money(regionIncome(code)));
      }
      await expect(table.locator('tbody tr').last()).toHaveAttribute('data-code', 'unassigned');
      const totals = page.getByTestId('totals');
      await expect(totals).toContainText('GRAN TOTAL');
      await expect(totals.getByTestId('total-income')).toHaveText(money(board.regions.totals.income));
      await expect(totals.getByTestId('total-share')).toHaveText('100.0 %');

      // The key figures with their levels (a figure with no value has none).
      const figures: [string, FigureJson][] = [
        ['grossMargin', board.kpis.results.grossMarginBp],
        ['netMargin', board.kpis.results.netMarginBp],
        ['currentRatio', board.kpis.liquidity.currentRatio],
        ['quickRatio', board.kpis.liquidity.quickRatio]
      ];
      for (const [key, figure] of figures) {
        const tag = page.getByTestId('kpis').getByTestId(`level-${key}`);
        if (figure.level) await expect(tag).toHaveText(LEVEL[figure.level]);
        else await expect(tag).toHaveCount(0);
      }

      // Print (UC-REP-005 A2): the company, the board's year and "PRELIMINAR" in the heading; the year picker is not on paper.
      await page.emulateMedia({ media: 'print' });
      const head = page.getByTestId('print-head');
      await expect(head).toContainText('Empresa Demo, S.A.');
      await expect(head).toContainText(`Junta directiva ${year}`);
      await expect(head).toContainText('PRELIMINAR');
      await expect(page.getByTestId('year')).toBeHidden();
      await expect(page.getByTestId('regions')).toBeVisible();
      await page.emulateMedia({ media: 'screen' });
    } finally {
      for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
      await accountant.context().close();
      await finance.context().close();
    }
  });
});
