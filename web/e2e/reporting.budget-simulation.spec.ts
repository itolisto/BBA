import { expect, test } from '@playwright/test';
import { accountByCode, headers, periodsOf, postEntry, voidEntry } from './support/api';
import {
  BUDGET_ACCOUNTS,
  COST_ACCOUNT,
  CURRENT_YEAR,
  NEXT_YEAR,
  type BudgetVersionJson,
  freeYear,
  setBudgetable,
  versionsOf
} from './support/budgets';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// V270 T-BUD B4 stage 3 (UC-REP-044..046): "Simulación" and the budget's income statement with the annual goal. The accountant
// (contador@: `budget.prepare`, `budget.read`, `report.read`) prepares. TC-REP-045-01 works next year, whose base is this year's
// actual (the base of a year is the year before's): the spec posts an expense of its own in an open month and voids it at the end,
// and reads the expected figures from the base the API answers, so whatever else the demo books hold does not matter. TC-REP-046-01
// works the current year + 5, which no other spec reads, so its figures are the spec's own. Both discard their drafts in `finally`.

test.describe.configure({ mode: 'serial' });

const STATEMENT_YEAR = CURRENT_YEAR + 5;
const EXPENSE = BUDGET_ACCOUNTS.expense;
const INCOME = BUDGET_ACCOUNTS.income;
const REASON = 'e2e: simulación';

/** A figure as the statement's cells write it (`100,000.00`) and as its goal block does, with the currency (`Q 25,000.00`). */
const plain = (cents: number): string => (cents / 100).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const money = (cents: number): string => `Q ${plain(cents)}`;

/** BR-REP-035's rounding, half away from zero, of `value × 105 %` (a +5 % adjustment), in integers. */
function plusFivePercent(value: number): number {
  const scaled = value * 10_500;
  const whole = Math.trunc(scaled / 10_000);
  const rest = Math.abs(scaled % 10_000);
  return rest * 2 >= 10_000 ? whole + Math.sign(scaled) : whole;
}

test.beforeAll(async ({ browser }) => {
  await setBudgetable(browser, true);
  await setBudgetable(browser, true, [COST_ACCOUNT]);
});

test.afterAll(async ({ browser }) => {
  await freeYear(browser, NEXT_YEAR);
  await freeYear(browser, STATEMENT_YEAR);
  await setBudgetable(browser, false);
  await setBudgetable(browser, false, [COST_ACCOUNT]);
});

test("TC-REP-045-01 simulate +5 % on last year's base and apply it to a draft on screen", async ({ page, browser }) => {
  await freeYear(browser, NEXT_YEAR);
  const admin = await personPage(browser, USERS.admin);
  const finance = await personPage(browser, USERS.finance);
  let entry: Awaited<ReturnType<typeof postEntry>> | null = null;
  try {
    // A Real of Q 600.00 on the expense account, in an open month of this year that is not December (December is the average
    // of January to November while its period is open, UC-REP-044).
    const month = (await periodsOf(admin, CURRENT_YEAR)).find((period) => period.status === 'OPEN' && period.month <= 11)?.month;
    if (!month) throw new Error(`no open month of ${CURRENT_YEAR} before December`);
    const expense = await accountByCode(admin, EXPENSE.code, EXPENSE.family);
    const cash = await accountByCode(admin, '111010101', 'ASSET');
    const posted = await admin.request.post('/api/v1/journal-entries', {
      data: {
        date: `${CURRENT_YEAR}-${String(month).padStart(2, '0')}-15`,
        concept: 'e2e: lo real de la simulación',
        lines: [
          { accountId: expense.id, debit: 60_000, credit: 0 },
          { accountId: cash.id, debit: 0, credit: 60_000 }
        ]
      },
      headers: await headers(admin, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!posted.ok()) throw new Error(`posting the expense answered ${posted.status()}: ${await posted.text()}`);
    entry = (await posted.json()) as Awaited<ReturnType<typeof postEntry>>;

    await signIn(page, USERS.contador);
    const asked = await page.request.get(`/api/v1/budget-years/${NEXT_YEAR}/base?families=4,5,6`);
    expect(asked.ok()).toBe(true);
    const base = (await asked.json()) as {
      items: { accountId: string; costCenterId: string | null; businessLineId: string | null; months: number[]; annual: number }[];
    };
    expect(base.items.length).toBeGreaterThan(0);
    const expected = base.items.map((item) => item.months.map(plusFivePercent));

    await page.goto(`/reportes/simulacion-presupuestaria?anio=${NEXT_YEAR}`);
    await expect(page.getByRole('heading', { name: 'Simulación', level: 1 })).toBeVisible();
    await page.getByTestId('load-base').click();
    await expect(page.getByTestId('base-summary')).toBeVisible();

    // +5 % over the whole year, and "Calcular": nothing is stored.
    await page.getByTestId('adjustment-percent').getByRole('textbox').fill('5');
    await page.getByTestId('calculate').click();
    const rows = page.getByTestId('simulation-row');
    await expect(rows).toHaveCount(base.items.length);
    for (const [index, item] of base.items.entries()) {
      const row = rows.nth(index);
      await expect(row).toHaveAttribute('data-base', String(item.annual));
      await expect(row).toHaveAttribute('data-annual', String(expected[index].reduce((sum, cents) => sum + cents, 0)));
    }
    expect((await versionsOf(page, NEXT_YEAR)).items.filter((item) => item.status === 'BORRADOR')).toHaveLength(0);

    // "Aplicar a un borrador": a new draft (a modification, with its reason, when the year has a version in force).
    await page.getByTestId('apply').click();
    const inForce = (await versionsOf(page, NEXT_YEAR)).inForce;
    await confirmDialog(page, 'Aplicar', inForce ? REASON : undefined);
    await expect(page).toHaveURL(/\/reportes\/presupuestos\/[0-9a-f-]{36}$/);

    const draft = (await versionsOf(page, NEXT_YEAR)).items.find((item) => item.status === 'BORRADOR');
    expect(draft).toBeTruthy();
    const saved = (await (await page.request.get(`/api/v1/budget-versions/${draft!.id}`)).json()) as {
      lines: { account: { id: string }; costCenter: { id: string } | null; businessLine: { id: string } | null; annual: number }[];
      simulation: { adjustment: { kind: string; value: number }; spread: string } | null;
    };
    expect(saved.lines).toHaveLength(base.items.length);
    for (const [index, item] of base.items.entries()) {
      const line = saved.lines.find(
        (candidate) =>
          candidate.account.id === item.accountId &&
          (candidate.costCenter?.id ?? null) === item.costCenterId &&
          (candidate.businessLine?.id ?? null) === item.businessLineId
      );
      expect(line?.annual).toBe(expected[index].reduce((sum, cents) => sum + cents, 0));
    }
    // The parameters are kept with the lines, for the record (BR-REP-035).
    expect(saved.simulation?.adjustment).toMatchObject({ kind: 'PERCENT', value: 500 });
    expect(saved.simulation?.spread).toBe('MONTHLY');
  } finally {
    await freeYear(browser, NEXT_YEAR);
    if (entry) await voidEntry(finance, entry);
    await admin.context().close();
    await finance.context().close();
  }
});

/** BR-FIN-004's sign of an account's change in the result: the credit sections add, the debit sections subtract. */
function sectionSign(code: string): number {
  if (code.startsWith('4')) return ['4110105', '4110205'].some((discount) => code.startsWith(discount)) ? -1 : 1;
  if (code.startsWith('5')) return -1;
  if (code.startsWith('6130101')) return -1;
  return code.startsWith('6130102') ? 1 : -1;
}

test('TC-REP-045-15 the effect on the profit before tax: the footer, the period selector and ?mes=', async ({ page, browser }) => {
  await freeYear(browser, NEXT_YEAR);
  const admin = await personPage(browser, USERS.admin);
  const finance = await personPage(browser, USERS.finance);
  let entry: Awaited<ReturnType<typeof postEntry>> | null = null;
  try {
    // A Real of Q 600.00 on the expense account in an open month of this year (as TC-REP-045-01), so the base is not empty.
    const month = (await periodsOf(admin, CURRENT_YEAR)).find((period) => period.status === 'OPEN' && period.month <= 11)?.month;
    if (!month) throw new Error(`no open month of ${CURRENT_YEAR} before December`);
    const expense = await accountByCode(admin, EXPENSE.code, EXPENSE.family);
    const cash = await accountByCode(admin, '111010101', 'ASSET');
    const posted = await admin.request.post('/api/v1/journal-entries', {
      data: {
        date: `${CURRENT_YEAR}-${String(month).padStart(2, '0')}-15`,
        concept: 'e2e: lo real de la utilidad',
        lines: [
          { accountId: expense.id, debit: 60_000, credit: 0 },
          { accountId: cash.id, debit: 0, credit: 60_000 }
        ]
      },
      headers: await headers(admin, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!posted.ok()) throw new Error(`posting the expense answered ${posted.status()}: ${await posted.text()}`);
    entry = (await posted.json()) as Awaited<ReturnType<typeof postEntry>>;

    await signIn(page, USERS.contador);
    await page.goto(`/reportes/simulacion-presupuestaria?anio=${NEXT_YEAR}`);
    await page.getByTestId('load-base').click();
    await expect(page.getByTestId('base-summary')).toBeVisible();
    await page.getByTestId('adjustment-percent').getByRole('textbox').fill('5');
    await page.getByTestId('calculate').click();
    const rows = page.getByTestId('simulation-row');
    await expect(rows.first()).toBeVisible();

    // The footer: "Utilidad antes de impuestos", and its variation is the rows' change, each signed by its account's section.
    const changes = await rows.evaluateAll((items) =>
      items.map((item) => ({
        code: item.getAttribute('data-account') ?? '',
        change: Number(item.getAttribute('data-change'))
      }))
    );
    const expected = changes.reduce((sum, row) => sum + sectionSign(row.code) * row.change, 0);
    const footer = page.getByTestId('effect-row');
    await expect(footer).toContainText('Utilidad antes de impuestos');
    await expect(footer).toContainText('Utilidad actual');
    await expect(footer).toContainText('Utilidad proyectada');
    await expect(page.getByTestId('effect-figure')).toContainText('Efecto anual en utilidad antes de impuestos');
    const direction = expected > 0 ? 'Aumento' : expected < 0 ? 'Disminución' : 'Sin cambio';
    await expect(page.getByTestId('effect-variation')).toContainText(direction);
    const shown = (await page.getByTestId('effect-value').innerText()).replace(/[^0-9-]/g, '');
    expect(Number(shown)).toBe(expected);

    // One month: the figure's words, the URL and a reload keep it.
    await page.getByTestId('period').locator('mat-form-field').click();
    await page.getByRole('option', { name: 'Marzo', exact: true }).click();
    await expect(page).toHaveURL(/mes=3/);
    await expect(page.getByTestId('effect-figure')).toContainText('Efecto de Marzo en utilidad antes de impuestos');
    await page.reload();
    await page.getByTestId('load-base').click();
    await expect(page.getByTestId('base-summary')).toBeVisible();
    await page.getByTestId('adjustment-percent').getByRole('textbox').fill('5');
    await page.getByTestId('calculate').click();
    await expect(page.getByTestId('effect-figure')).toContainText('Efecto de Marzo en utilidad antes de impuestos');
    await expect(page.getByTestId('period')).toContainText('Marzo');
  } finally {
    await freeYear(browser, NEXT_YEAR);
    if (entry) await voidEntry(finance, entry);
    await admin.context().close();
    await finance.context().close();
  }
});

test('TC-REP-046-01 the budgeted income statement and the goal on screen, from the draft', async ({ page, browser }) => {
  await freeYear(browser, STATEMENT_YEAR);
  try {
    await signIn(page, USERS.contador);
    const income = await accountByCode(page, INCOME.code, INCOME.family);
    const cost = await accountByCode(page, COST_ACCOUNT.code, COST_ACCOUNT.family);
    const expense = await accountByCode(page, EXPENSE.code, EXPENSE.family);

    // The fixture, through the API: net sales Q 100,000.00, cost of sales Q 60,000.00 and operating expenses Q 30,000.00 (a result
    // of Q 10,000.00) and a first goal that the screen then changes.
    const created = await page.request.post('/api/v1/budget-versions', {
      data: { year: STATEMENT_YEAR },
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!created.ok()) throw new Error(`creating ${STATEMENT_YEAR} answered ${created.status()}: ${await created.text()}`);
    const version = (await created.json()) as BudgetVersionJson;
    const saved = await page.request.put(`/api/v1/budget-versions/${version.id}/lines`, {
      data: {
        lines: [
          { accountId: income.id, annual: 10_000_000, months: null },
          { accountId: cost.id, annual: 6_000_000, months: null },
          { accountId: expense.id, annual: 3_000_000, months: null }
        ],
        goal: 2_000_000
      },
      headers: await headers(page, { 'If-Match': `"${version.version}"` })
    });
    if (!saved.ok()) throw new Error(`saving the lines answered ${saved.status()}: ${await saved.text()}`);

    // "Plan operativo", the draft, and its "Meta anual de utilidad": the creator changes it to Q 25,000.00 and saves.
    await page.goto(`/reportes/presupuestos?anio=${STATEMENT_YEAR}`);
    await page.locator('[data-testid="budget-version"] a').first().click();
    await expect(page.getByTestId('goal-input')).toBeVisible();
    await page.getByTestId('goal-input').getByRole('textbox').fill('25000.00');
    await page.getByTestId('save-budget').click();
    await expect
      .poll(async () => ((await (await page.request.get(`/api/v1/budget-versions/${version.id}`)).json()) as { goal: number | null }).goal)
      .toBe(2_500_000);

    // "Estado de resultados": the sections, the goal, the shortfall and the sales needed (15 000 ÷ 40 % margin).
    await page.getByTestId('open-statement').click();
    await expect(page).toHaveURL(/\/reportes\/presupuesto-estado-de-resultados\?anio=\d{4}&version=/);
    await expect(page.getByRole('heading', { name: 'Estado de resultados del presupuesto', level: 1 })).toBeVisible();
    const table = page.getByTestId('budget-statement');
    await expect(table).toBeVisible();
    await expect(table.locator('[data-key="NET_SALES"] [data-testid="section-budget"]')).toHaveText(plain(10_000_000));
    await expect(table.locator('[data-key="COST_OF_SALES"] [data-testid="section-budget"]')).toHaveText(plain(6_000_000));
    await expect(table.locator('[data-key="GROSS_PROFIT"] [data-testid="section-budget"]')).toHaveText(plain(4_000_000));
    await expect(table.locator('[data-key="OPERATING_EXPENSES"] [data-testid="section-budget"]')).toHaveText(plain(3_000_000));
    await expect(table.locator('[data-key="RESULT_BEFORE_TAX"] [data-testid="section-budget"]')).toHaveText(plain(1_000_000));
    // The difference of each section is Real - budget; the year has no actual, so it is the budget's opposite.
    await expect(table.locator('[data-key="RESULT_BEFORE_TAX"] [data-testid="section-variation"]')).toContainText('10,000.00');

    await expect(page.getByTestId('goal-value')).toHaveText(money(2_500_000));
    await expect(page.getByTestId('goal-projected')).toHaveText(money(1_000_000));
    await expect(page.getByTestId('goal-shortfall')).toHaveText(money(1_500_000));
    await expect(page.getByTestId('goal-extra-sales')).toHaveText(money(3_750_000));
  } finally {
    await freeYear(browser, STATEMENT_YEAR);
  }
});
