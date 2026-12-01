import { type Locator, type Page, expect } from '@playwright/test';

/**
 * The charts of slice 11b (`bba-column-chart`, UseCase-REP.md "Web of slice 11b"), read the way a keyboard user reads them: each
 * category is a band in one tab stop named "<category>: <series> <value>, …", the focused band shows the same text in its tooltip,
 * and "Ver tabla" swaps the drawing for a table of the very figures.
 */

/** Integer cents as a chart writes a value in full: "Q 1,234.56", "-Q 1,234.56". */
export const amount = (cents: number): string => {
  const absolute = Math.abs(cents);
  return `${cents < 0 ? '-' : ''}Q ${Math.floor(absolute / 100).toLocaleString('en-US')}.${String(absolute % 100).padStart(2, '0')}`;
};

/** The chart's category bands, in order. */
export const bands = (chart: Locator): Locator => chart.locator('.band');

/** Focuses the first band and moves right [steps] times with the keyboard; the tooltip then shows that category. */
export async function focusCategory(chart: Locator, steps: number): Promise<Locator> {
  await bands(chart).first().focus();
  for (let step = 0; step < steps; step++) await chart.page().keyboard.press('ArrowRight');
  await expect(bands(chart).nth(steps)).toBeFocused();
  return chart.locator('.tip');
}

/** "Ver tabla", then the table's rows as text cells (the category first), and the total row when there is one. */
export async function tableView(chart: Locator): Promise<{ rows: string[][]; total: string[] | null }> {
  await chart.getByRole('button', { name: 'Ver tabla' }).click();
  const table = chart.getByRole('table');
  await expect(table).toBeVisible();
  const cellsOf = (row: Locator) => row.locator('th, td').allInnerTexts();
  const rows: string[][] = [];
  for (const row of await table.locator('tbody tr').all()) rows.push((await cellsOf(row)).map((text) => text.trim()));
  const footer = table.locator('tfoot tr');
  const total = (await footer.count()) ? (await cellsOf(footer)).map((text) => text.trim()) : null;
  return { rows, total };
}

/** The aging buckets of BR-SAL-021 and BR-PAY-007 in the tiles' order, with the tiles' labels. */
export const BUCKETS = ['current', 'due1To30', 'due31To60', 'due61To90', 'dueOver90'] as const;
const BUCKET_LABELS = ['Corriente', '1–30 días', '31–60 días', '61–90 días', 'Más de 90 días'];
export type AgingTotals = Record<(typeof BUCKETS)[number] | 'total', number>;

/**
 * The chart "Antigüedad" of an aging (TC-SAL-006-10, TC-PAY-005-08) against the answer's `totals`: five columns in the buckets'
 * order, each focused column's tooltip with its bucket and amount, the table view's amounts equal to the tiles and its "Total" to
 * the total tile.
 */
export async function expectAgingChart(page: Page, totals: AgingTotals): Promise<void> {
  const chart = page.getByTestId('aging-chart');
  await expect(bands(chart)).toHaveCount(BUCKETS.length);
  for (const [i, bucket] of BUCKETS.entries()) {
    await expect(bands(chart).nth(i)).toHaveAttribute('aria-label', `${BUCKET_LABELS[i]}: Saldo ${amount(totals[bucket])}`);
  }
  const tip = await focusCategory(chart, 0);
  for (const [i, bucket] of BUCKETS.entries()) {
    if (i > 0) await page.keyboard.press('ArrowRight');
    await expect(bands(chart).nth(i)).toBeFocused();
    await expect(tip).toContainText(BUCKET_LABELS[i]);
    await expect(tip).toContainText(amount(totals[bucket]));
  }
  await page.keyboard.press('Escape');
  const table = await tableView(chart);
  expect(table.rows).toEqual(BUCKETS.map((bucket, i) => [BUCKET_LABELS[i], amount(totals[bucket])]));
  expect(table.total).toEqual(['Total', amount(totals.total)]);
  for (const bucket of BUCKETS) await expect(page.getByTestId(`tile-${bucket}`)).toContainText(amount(totals[bucket]));
  await expect(page.getByTestId('tile-total')).toContainText(amount(totals.total));
  await chart.getByRole('button', { name: 'Ver gráfica' }).click();
}
