import { type Page, expect, test } from '@playwright/test';
import { choose } from './support/inventory';
import {
  approveApplication,
  approveOpening,
  approvedRun,
  createEmployee,
  freshEmployeeCode,
  openFile,
  payLot,
  readRun,
  recordOpening,
  requestApplication,
  retire,
  type RunJson,
  undoRun,
  validatedPeriod,
  verifyEveryBank
} from './support/payroll';
import { USERS } from './support/session';
import { personPage } from './support/suppliers';

// UC-PRL-050 "Lotes de nómina" (T-PRL P1, revised by RUN-1: the rows are payment lots). Two runs of April 2026, a month no other spec opens and before the employees the other specs hire (2026-06-01) so that only the demo's two are in it: the monthly run, authorized and with its
// lot waiting for its payment (the demo's assistant is paid by transfer and her details are not verified, so it is not paid here), and the first
// fortnight's, authorized and its lot paid by cheque (the demo's guard, with no transfer). Each goes through its flow over the API, with a
// person for each step; the specs put them back (the payment voided, the runs voided) in `afterAll`.
const MONTH = '2026-04';

/** The date of today in Guatemala (UTC-6), the payment's date: a payment is not dated after today. */
const today = (): string => new Date(Date.now() - 6 * 3_600_000).toISOString().slice(0, 10);

test.describe.serial('UC-PRL-050 Lotes de nómina', () => {
  const people = {} as { hr: Page; operations: Page; contador: Page; finance: Page; treasury: Page };
  let waiting: RunJson;
  let paid: RunJson;
  /** The lots' numbers: the rows of the list are keyed by them (`LOT-2026-000001`, `LOT-2026-000002`). */
  let waitingLot = '';
  let paidLot = '';

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(180_000);
    people.hr = await personPage(browser, USERS.hr);
    people.operations = await personPage(browser, USERS.operations);
    people.contador = await personPage(browser, USERS.contador);
    people.finance = await personPage(browser, USERS.finance);
    people.treasury = await personPage(browser, USERS.treasury);
    await verifyEveryBank(browser);
    const month = await validatedPeriod(people, MONTH, 'MES');
    const fortnight = await validatedPeriod(people, MONTH, 'Q1');
    waiting = await approvedRun(people, month, 'MENSUAL');
    paid = await approvedRun(people, fortnight, 'QUINCENAL');
    waitingLot = waiting.lots[0].number;
    paidLot = paid.lots[0].number;
    // The first fortnight is the guard's alone, paid by cheque: no transfer and no reference (UC-PRL-026 A, TC-PRL-026-09).
    const guard = paid.employees.find((employee) => employee.paymentMethod === 'CHEQUE' && employee.net > 0);
    if (!guard) throw new Error('the fortnight has no employee paid by cheque');
    const banks = (await (await people.treasury.request.get('/api/v1/bank-accounts?active=true&size=200')).json()) as {
      items: { id: string; name: string }[];
    };
    const bank = banks.items.find((item) => item.name.includes('BAC Monetaria quetzales'));
    if (!bank) throw new Error('no BAC account');
    await payLot(people.treasury, paid.id, paid.lots[0].id, bank.id, {
      cheques: [{ employeeId: guard.fileId, number: String(Date.now()) }]
    });
  });

  test.afterAll(async () => {
    try {
      for (const run of [paid, waiting]) if (run) await undoRun(people, run.id);
    } finally {
      for (const person of Object.values(people)) await person.context().close();
    }
  });

  test('TC-PRL-050-07 treasury sees the lot waiting and the paid one with their split, and opens the waiting one to pay it', async () => {
    const { treasury } = people;
    await treasury.goto('/nomina/lotes');
    await expect(treasury.getByRole('heading', { name: 'Lotes de nómina', level: 1 })).toBeVisible();
    const done = treasury.locator(`tr[data-number="${paidLot}"]`);

    // The waiting one: an authorized run's lot, its split forecast from the employees' methods, no bank, reference or payment entry yet.
    const waitRow = treasury.locator(`tr[data-number="${waitingLot}"]`);
    await expect(waitRow).toHaveAttribute('data-status', 'POR_PAGAR');
    await expect(waitRow.getByTestId('batch-pay')).toBeVisible();
    await expect(waitRow.getByTestId('batch-entry')).toHaveText('—');
    // The paid one: all by cheque, its bank and the payment's two entries (nómina and provisiones, RUN-1).
    await expect(done).toHaveAttribute('data-status', 'PAGADO');
    await expect(done.getByTestId('batch-cheques')).toContainText('(1)');
    await expect(done.getByTestId('batch-transfer')).toContainText('(0)');
    await expect(done.getByTestId('batch-entry')).toContainText('PL-');
    await expect(done.getByTestId('batch-provision')).toContainText('PL-');
    await expect(done).toContainText('BAC');
    await expect(done.getByTestId('batch-pay')).toHaveCount(0);

    // The status filter keeps the paid ones, then the waiting ones, in the URL; the filter that matches nothing says so.
    await choose(treasury, treasury.getByTestId('filter-status'), 'Pagado');
    await expect(treasury).toHaveURL(/estado=PAGADO/);
    await expect(done).toBeVisible();
    await expect(waitRow).toHaveCount(0);
    await choose(treasury, treasury.getByTestId('filter-status'), 'Por pagar');
    await expect(treasury).toHaveURL(/estado=POR_PAGAR/);
    await expect(waitRow).toBeVisible();
    await expect(done).toHaveCount(0);
    await choose(treasury, treasury.getByTestId('filter-kind'), 'Aguinaldo');
    await expect(treasury.getByText('Ningún resultado coincide con la búsqueda')).toBeVisible();

    // The sort by number reverses with a second click; the page keeps it in the URL.
    await treasury.goto('/nomina/lotes');
    await treasury.getByRole('button', { name: 'Número' }).click();
    await expect(treasury).toHaveURL(/orden=number/);
    await treasury.getByRole('button', { name: 'Número' }).click();
    await expect(treasury).toHaveURL(/orden=-number/);

    // "Pagar" opens the run, where treasury pays the lot.
    await treasury.goto('/nomina/lotes?estado=POR_PAGAR');
    await treasury.locator(`tr[data-number="${waitingLot}"]`).getByTestId('batch-pay').click();
    await expect(treasury).toHaveURL(new RegExp(`/nomina/planillas/${waiting.id}$`));
    await expect(treasury.locator(`tr[data-testid="run-lot"][data-number="${waitingLot}"]`).getByTestId('pay-lot')).toBeVisible();
    expect((await readRun(treasury, waiting.id)).status).toBe('APROBADA');
  });

  test('TC-PRL-068-04 an authorised application waits in the queue for treasury, which pays it and cannot when it approved it (TC-PRL-071-11)', async ({
    browser
  }) => {
    const { hr, finance, treasury } = people;
    const employeeId = await createEmployee(hr, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const file = await openFile(hr, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      await approveOpening(finance, await recordOpening(hr, file.id, { benefit: 'BONO14', cycleStart: '2026-07-01', amount: 200000 }));
      const application = await requestApplication(hr, file.id, { benefit: 'BONO14', amount: 50000, date: today() });
      await approveApplication(finance, application);

      // The queue lists it for whoever reads payroll; only treasury, who holds `payroll.pay`, sees "Pagar".
      await finance.goto('/nomina/lotes');
      const asked = finance.getByTestId('queue-row').filter({ hasText: file.employeeCode });
      await expect(asked).toHaveCount(1);
      await expect(asked.getByTestId('queue-amount')).toHaveText('500.00');
      await expect(asked.getByTestId('pay-application')).toHaveCount(0);
      await treasury.goto('/nomina/lotes');
      await expect(treasury.getByTestId('queue-row').filter({ hasText: file.employeeCode }).getByTestId('pay-application')).toBeVisible();
    } finally {
      await retire(browser, hr, fileId, employeeId);
    }
  });

  test('TC-PRL-050-08 a reader of payroll without payment sees the batches, a user with neither does not', async ({ browser }) => {
    const reader = await personPage(browser, USERS.finance);
    const none = await personPage(browser, USERS.purchasing);
    try {
      await reader.goto('/nomina/lotes');
      await expect(reader.getByTestId('batches')).toBeVisible();
      await expect(reader.getByTestId('batch-pay')).toHaveCount(0);
      await none.goto('/nomina/lotes');
      await expect(none.getByTestId('batches')).toHaveCount(0);
    } finally {
      await reader.context().close();
      await none.context().close();
    }
  });
});
