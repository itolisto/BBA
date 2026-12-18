import { type Browser, type Page, expect, test } from '@playwright/test';
import {
  type BudgetVersionJson,
  BUDGET_ACCOUNTS,
  CURRENT_YEAR,
  act,
  approveAsFinance,
  freeYear,
  setBudgetable,
  versionsOf
} from './support/budgets';
import { accountByCode, headers, postEntry, today, voidEntry } from './support/api';
import { choose } from './support/inventory';
import { confirmDialog, pick } from './support/purchase-orders';
import { dimensionId } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// V270 T-BUD B2: the budget's segments on screen (UC-REP-031..039). `logistica@` manages the business line 01 (the demo's seed
// 185_demo_budget_managers.sql), `finanzas@` approves, `contador@` prepares whole versions but holds no `budget.approve`. TC-REP-034-03
// and TC-REP-037-05 work a year nothing else reads (the current one +3); an approved segment is merged for good (BR-REP-030), so the
// year keeps its versions. TC-REP-037-06 needs a Real, so it works the current year, where it posts an expense of its own and voids it
// in `finally` (as another user, BR-APR-007) and rejects and discards its segment. What it leaves in the current year for good: an approved
// version with the cell expense x line 01 (the expense 612010109 of line 01), which per-cell originals keep as a row of UC-REP-016.
// The barring of an editor who also holds `budget.approve` is tested at the api (TC-REP-037-02).

test.describe.configure({ mode: 'serial' });

const YEAR = CURRENT_YEAR + 3;
const ACCOUNT = BUDGET_ACCOUNTS.expense;
const LINE = { code: '01', label: '01 · Transporte' };
const SCOPE = `e2e: línea ${LINE.code}, ${Date.now()}`;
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

test.beforeAll(async ({ browser }) => {
  await setBudgetable(browser, true);
});

test.afterAll(async ({ browser }) => {
  await setBudgetable(browser, false);
});

/** The id of the business line [LINE] (read by the administrator: a manager holds no `dimension.read`). */
async function businessLine(browser: Browser): Promise<string> {
  const admin = await personPage(browser, USERS.admin);
  try {
    return await dimensionId(admin, 'business-lines', LINE.code);
  } finally {
    await admin.context().close();
  }
}

/**
 * Makes sure the year's version in force carries the cell of [ACCOUNT] on the business line with [cents] in [month] (and nothing in
 * the other months): a first version, or a modification of the one in force with the cell added, approved by the finance manager.
 */
async function ensureCell(browser: Browser, year: number, month: number, cents: number): Promise<void> {
  await freeYear(browser, year);
  const lineId = await businessLine(browser);
  const accountant = await personPage(browser, USERS.contador);
  try {
    const account = await accountByCode(accountant, ACCOUNT.code, ACCOUNT.family);
    const inForce = (await versionsOf(accountant, year)).inForce;
    const carried: Record<string, unknown>[] = [];
    if (inForce) {
      const current = (await (await accountant.request.get(`/api/v1/budget-versions/${inForce.id}`)).json()) as {
        lines: {
          account: { id: string };
          costCenter: { id: string } | null;
          businessLine: { id: string } | null;
          annual: number;
          months: number[];
        }[];
      };
      if (current.lines.some((line) => line.account.id === account.id && !line.costCenter && line.businessLine?.id === lineId)) return;
      for (const line of current.lines) {
        carried.push({
          accountId: line.account.id,
          costCenterId: line.costCenter?.id ?? null,
          businessLineId: line.businessLine?.id ?? null,
          annual: line.annual,
          months: line.months
        });
      }
    }
    const created = await accountant.request.post('/api/v1/budget-versions', {
      data: inForce ? { year, reason: 'e2e: segmentos' } : { year },
      headers: await headers(accountant, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!created.ok()) throw new Error(`creating ${year} answered ${created.status()}: ${await created.text()}`);
    const draft = (await created.json()) as BudgetVersionJson;
    const months = Array.from({ length: 12 }, (_, index) => (index + 1 === month ? cents : 0));
    const saved = await accountant.request.put(`/api/v1/budget-versions/${draft.id}/lines`, {
      data: { lines: [...carried, { accountId: account.id, costCenterId: null, businessLineId: lineId, annual: cents, months }] },
      headers: await headers(accountant, { 'If-Match': `"${draft.version}"` })
    });
    if (!saved.ok()) throw new Error(`saving ${year} answered ${saved.status()}: ${await saved.text()}`);
    await approveAsFinance(browser, await act(accountant, (await saved.json()) as BudgetVersionJson, 'submit'));
  } finally {
    await accountant.context().close();
  }
}

const cellRow = (page: Page) => page.locator(`[data-testid="segment-cell"][data-account="${ACCOUNT.code}"]`);

let segmentUrl = '';

test('TC-REP-034-03 a manager creates and sends a segment on screen', async ({ page, browser }) => {
  await ensureCell(browser, YEAR, 1, 100_000);
  await signIn(page, USERS.logistics);
  await page.goto(`/reportes/ampliaciones-presupuestarias?anio=${YEAR}`);
  await expect(page.getByRole('heading', { name: 'Ampliaciones o disminuciones', level: 1 })).toBeVisible();

  await page.getByTestId('segment-scope').getByRole('textbox').fill(SCOPE);
  await page.getByTestId('new-segment').click();
  await expect(page.getByRole('heading', { name: new RegExp(`Segmento \\d+ del presupuesto ${YEAR}`), level: 1 })).toBeVisible();
  await expect(page.getByTestId('segment-status')).toHaveText('Borrador');
  segmentUrl = new URL(page.url()).pathname;

  // The cell of the manager's line: it starts from the amounts in force, which the line "Antes" shows.
  await pick(page, page, 'Cuenta', ACCOUNT.code);
  await choose(page, page.getByTestId('add-business-line'), LINE.label);
  await page.getByTestId('add-line').click();
  await expect(cellRow(page).getByTestId('cell-before')).toContainText('1,000.00');
  await cellRow(page).getByTestId('line-annual').getByRole('textbox').fill('1500.00');
  await cellRow(page).getByTestId('spread-line').click();
  const saved = page.waitForResponse((response) => /\/api\/v1\/budget-segments\/[^/]+\/lines$/.test(response.url()));
  await page.getByTestId('save-segment').click();
  expect((await saved).status()).toBe(200);

  await page.getByTestId('submit-segment').click();
  await confirmDialog(page, 'Enviar');
  await expect(page.getByTestId('segment-status')).toHaveText('En aprobación');
  // A manager cannot decide: no approval action on the page (they hold no `budget.approve`).
  await expect(page.getByTestId('approve-segment')).toHaveCount(0);

  // The segment is in "Aprobación" for the finance manager.
  const finance = await personPage(browser, USERS.finance);
  try {
    await finance.goto(`/reportes/aprobacion-presupuestaria?anio=${YEAR}&estado=EN_APROBACION`);
    await expect(finance.locator('[data-testid="budget-segment"]', { hasText: SCOPE })).toHaveCount(1);
  } finally {
    await finance.context().close();
  }
});

test('TC-REP-037-05 another person approves on screen', async ({ page, browser }) => {
  expect(segmentUrl).not.toBe('');
  await signIn(page, USERS.finance);
  await page.goto(`/reportes/aprobacion-presupuestaria?anio=${YEAR}&estado=EN_APROBACION`);
  await page.locator('[data-testid="budget-segment"]', { hasText: SCOPE }).getByRole('link').click();
  await expect(page.getByTestId('segment-status')).toHaveText('En aprobación');
  // Before and after of the cell, and the difference.
  await expect(cellRow(page).getByTestId('cell-before')).toContainText('1,000.00');
  await expect(cellRow(page).getByTestId('cell-after')).toContainText('1,500.00');
  await expect(cellRow(page).getByTestId('cell-difference')).toContainText('500.00');
  await page.getByTestId('approve-segment').click();
  await confirmDialog(page, 'Aprobar');
  await expect(page.getByTestId('segment-status')).toHaveText('Aprobada');

  // The cell's amount in force is the new one, in "Mantenimiento".
  await page.goto(`/reportes/mantenimiento-presupuestario?anio=${YEAR}`);
  await expect(
    page
      .locator(`[data-testid="maintenance-cell"][data-account="${ACCOUNT.code}"][data-business-line="${LINE.code}"]`)
      .getByTestId('cell-annual')
  ).toContainText('1,500.00');
  await expect(page.getByTestId('in-force-reason')).toContainText('Segmento');

  // Who prepared it (and the accountant, who may not decide) see the segment with no way to approve or reject it.
  for (const email of [USERS.logistics, USERS.contador]) {
    const other = await personPage(browser, email);
    try {
      await other.goto(segmentUrl);
      await expect(other.getByTestId('segment-status')).toHaveText('Aprobada');
      await expect(other.getByTestId('approve-segment')).toHaveCount(0);
      await expect(other.getByTestId('reject-segment')).toHaveCount(0);
    } finally {
      await other.context().close();
    }
  }
});

test('TC-REP-037-06 the floor on screen', async ({ page, browser }) => {
  const month = Number(today().slice(5, 7));
  await ensureCell(browser, CURRENT_YEAR, month, 100_000);
  const lineId = await businessLine(browser);

  // A Real of Q 600.00 in the month, on the cell: an expense of the administrator's, voided at the end by the finance manager.
  const admin = await personPage(browser, USERS.admin);
  const finance = await personPage(browser, USERS.finance);
  const manager = await personPage(browser, USERS.logistics);
  let entry: Awaited<ReturnType<typeof postEntry>> | null = null;
  let segment: { id: string; version: number } | null = null;
  try {
    const expense = await accountByCode(admin, ACCOUNT.code, ACCOUNT.family);
    const cash = await accountByCode(admin, '111010101', 'ASSET');
    const posted = await admin.request.post('/api/v1/journal-entries', {
      data: {
        date: today(),
        concept: 'e2e: piso del presupuesto',
        lines: [
          { accountId: expense.id, debit: 60_000, credit: 0, businessLineId: lineId },
          { accountId: cash.id, debit: 0, credit: 60_000 }
        ]
      },
      headers: await headers(admin, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!posted.ok()) throw new Error(`posting the expense answered ${posted.status()}: ${await posted.text()}`);
    entry = (await posted.json()) as Awaited<ReturnType<typeof postEntry>>;

    // The manager's segment lowers the month to Q 400.00, under the Q 600.00 already spent.
    const created = await manager.request.post('/api/v1/budget-segments', {
      data: { year: CURRENT_YEAR, kind: 'AJUSTE', scope: `e2e: piso ${Date.now()}` },
      headers: await headers(manager, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!created.ok()) throw new Error(`creating the segment answered ${created.status()}: ${await created.text()}`);
    segment = (await created.json()) as { id: string; version: number };
    const months = Array.from({ length: 12 }, (_, index) => (index + 1 === month ? 40_000 : 0));
    const saved = await manager.request.put(`/api/v1/budget-segments/${segment.id}/lines`, {
      data: { lines: [{ accountId: expense.id, costCenterId: null, businessLineId: lineId, annual: 40_000, months }] },
      headers: await headers(manager, { 'If-Match': `"${segment.version}"` })
    });
    if (!saved.ok()) throw new Error(`saving the segment answered ${saved.status()}: ${await saved.text()}`);
    segment = (await saved.json()) as { id: string; version: number };
    const sent = await manager.request.post(`/api/v1/budget-segments/${segment.id}/submit`, {
      headers: await headers(manager, { 'If-Match': `"${segment.version}"` })
    });
    if (!sent.ok()) throw new Error(`sending the segment answered ${sent.status()}: ${await sent.text()}`);
    segment = (await sent.json()) as { id: string; version: number };

    await signIn(page, USERS.finance);
    await page.goto(`/reportes/segmentos-presupuestarios/${segment.id}`);
    await page.getByTestId('approve-segment').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('button', { name: 'Aprobar', exact: true }).click();
    // The refusal names the cell, the month, the amount and the floor, and the dialog stays open.
    const refusal = dialog.locator('.form-error');
    await expect(refusal).toContainText(ACCOUNT.code);
    await expect(refusal).toContainText(MONTHS[month - 1]);
    await expect(refusal).toContainText('400.00');
    await expect(refusal).toContainText('600.00');
    await dialog.getByRole('button', { name: 'Cancelar', exact: true }).click();
    await expect(page.getByTestId('segment-status')).toHaveText('En aprobación');
  } finally {
    // Restore: reject (the finance manager) and discard the segment, void the expense (not by its author).
    if (segment) {
      try {
        const rejected = await finance.request.post(`/api/v1/budget-segments/${segment.id}/reject`, {
          data: { reason: 'e2e: restore' },
          headers: await headers(finance, { 'If-Match': `"${segment.version}"` })
        });
        if (rejected.ok()) {
          const draft = (await rejected.json()) as { id: string; version: number };
          await finance.request.post(`/api/v1/budget-segments/${draft.id}/discard`, {
            headers: await headers(finance, { 'If-Match': `"${draft.version}"` })
          });
        }
      } catch {
        // Nothing to restore when the segment is gone.
      }
    }
    if (entry) await voidEntry(finance, entry);
    await admin.context().close();
    await finance.context().close();
    await manager.context().close();
  }
});
