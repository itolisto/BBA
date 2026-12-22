import { type Browser, type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { ConsoleErrors } from './support/console';
import { settleMovements, recordBaja } from './support/movements';
import {
  type RunJson,
  advanceBankId,
  createEmployee,
  freshEmployeeCode,
  openFile,
  openedPeriod,
  prepareRun,
  proposeChange,
  proposeFileChange,
  readRun,
  recordDocument,
  retire,
  runStep,
  sealedAdvance,
  undoRun
} from './support/payroll';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// V338 HR-4 (UC-PRL-124, UC-PRL-125, UC-PRL-126): Gerencia's board of staff requests and a run's personnel annex.
// The board specs make the requests they decide over the API (human resources propose; the finance manager decides on screen, the
// administrator holds a request of her own), each with an employee and a file of its own that `retire` leaves clean (it closes what is
// still pending). Other specs' pending requests may be on the board too: every assertion names its row by the file's code.
// The annex specs prepare an advance of the first fortnight of July 2026 (a period no other spec runs), freeze its annex by
// submitting it, and put the run back with `undoRun`.

interface Seed {
  readonly employeeId: string;
  readonly fileId: string;
  readonly code: string;
}

async function seedFile(
  hr: Page,
  suffix: string,
  hired = '2026-06-01',
  frequency: 'MENSUAL' | 'MENSUAL_ANTICIPO' = 'MENSUAL'
): Promise<Seed> {
  const employeeId = await createEmployee(hr, `Colaborador decisiones e2e ${suffix} ${Date.now()}`);
  const code = `${freshEmployeeCode()}-${suffix}`;
  const file = await openFile(hr, employeeId, code, hired, frequency, frequency === 'MENSUAL' ? 450000 : 1_000_000);
  return { employeeId, fileId: file.id, code };
}

/** What a board of three requests needs: a salary change, a file change and a staff document, all proposed by human resources. */
interface Trio {
  readonly pay: Seed;
  readonly file: Seed;
  readonly doc: Seed;
  readonly docId: string;
  readonly docVersion: number;
  readonly payId: string;
}

async function makeTrio(hr: Page): Promise<Trio> {
  const pay = await seedFile(hr, 'S');
  const file = await seedFile(hr, 'F');
  const doc = await seedFile(hr, 'D');
  const change = await proposeChange(hr, pay.fileId, {
    kind: 'SUELDO',
    amount: 480_000,
    effectiveFrom: '2026-11-16',
    support: 'Carta de la gerencia'
  });
  await proposeFileChange(
    hr,
    file.fileId,
    'IDENTIDAD',
    { givenNames: null, surnames: null },
    { givenNames: 'Persona', surnames: 'Sintetica' },
    'Corrección del nombre'
  );
  const document = await recordDocument(hr, doc.fileId, {
    kind: 'AUSENCIA_SIN_GOCE',
    dateFrom: '2026-12-10',
    dateTo: '2026-12-10',
    reference: 'Acta e2e decisiones'
  });
  return { pay, file, doc, docId: document.id, docVersion: document.version, payId: change.id };
}

const rowOf = (page: Page, code: string): Locator => page.locator(`tr[data-testid="board-row"][data-code="${code}"]`);
const choiceOf = (row: Locator, value: string): Locator => row.getByTestId('board-choice').locator(`[data-value="${value}"]`);
const saveOf = (page: Page): Locator => page.getByTestId('board-save').locator('button');

async function retireAll(browser: Browser, hr: Page, seeds: Seed[]): Promise<void> {
  for (const seed of seeds) await retire(browser, hr, seed.fileId, seed.employeeId).catch(() => undefined);
}

test.describe("UC-PRL-124 Gerencia's board of staff requests", () => {
  test('TC-PRL-124-11 The board lists each pending request with what to review and a choice; her own has none', async ({
    page,
    browser
  }) => {
    test.setTimeout(180_000);
    const hr = await personPage(browser, USERS.hr);
    await signIn(page, USERS.admin);
    const seeds: Seed[] = [];
    try {
      const trio = await makeTrio(hr);
      seeds.push(trio.pay, trio.file, trio.doc);
      // The administrator proposes a commission herself: it is listed and is not hers to decide (BR-APR-002).
      const own = await seedFile(hr, 'O');
      seeds.push(own);
      await proposeChange(page, own.fileId, { kind: 'COMISION', amount: 150_000, effectiveFrom: '2026-11-01', support: 'Convenio e2e' });

      await page.goto('/nomina/autorizaciones');
      await expect(page.getByTestId('decision-board')).toBeVisible();
      const salary = rowOf(page, trio.pay.code);
      await expect(salary).toHaveCount(1);
      await expect(salary.getByTestId('board-request')).toContainText('Sueldo');
      // What to review: the value before and after, the date applied and the support, as the request's own list returns them.
      await expect(salary.getByTestId('review-before')).toContainText('4,500.00');
      await expect(salary.getByTestId('review-after')).toContainText('4,800.00');
      await expect(salary).toContainText('16/11/2026');
      await expect(salary).toContainText('Carta de la gerencia');
      for (const label of ['Pendiente', 'Autorizar', 'Devolver a RR. HH.', 'Cerrar sin autorizar']) {
        await expect(salary.getByTestId('board-choice')).toContainText(label);
      }

      const file = rowOf(page, trio.file.code);
      await expect(file.getByTestId('board-request')).toContainText('FI-');
      await expect(file.locator('[data-field="givenNames"]')).toContainText('Persona');
      await expect(file).toContainText('Corrección del nombre');
      await expect(choiceOf(file, 'CERRAR')).toHaveCount(1);

      // A staff document is authorised or returned, never closed.
      const document = rowOf(page, trio.doc.code);
      await expect(document).toContainText('Acta e2e decisiones');
      await expect(choiceOf(document, 'AUTORIZAR')).toHaveCount(1);
      await expect(choiceOf(document, 'CERRAR')).toHaveCount(0);

      // Her own request is listed, "Pendiente de Gerencia", with no choice.
      const mine = rowOf(page, own.code);
      await expect(mine.getByTestId('board-waiting')).toContainText('Pendiente de Gerencia');
      await expect(mine.getByTestId('board-own')).toBeVisible();
      await expect(mine.getByTestId('board-choice')).toHaveCount(0);

      // Nothing is chosen: "Guardar decisiones" is off and says why.
      await expect(saveOf(page)).toBeDisabled();
      await expect(page.getByTestId('board-save-hint')).toContainText('Seleccione una decisión para guardar.');
    } finally {
      await retireAll(browser, hr, seeds);
      await hr.context().close();
    }
  });

  test('TC-PRL-124-12 The salary is typed back and the note is asked; the button counts the choices', async ({ page, browser }) => {
    test.setTimeout(180_000);
    const hr = await personPage(browser, USERS.hr);
    await signIn(page, USERS.finance);
    let trio: Trio | null = null;
    try {
      trio = await makeTrio(hr);
      await page.goto('/nomina/autorizaciones');
      const salary = rowOf(page, trio.pay.code);
      const file = rowOf(page, trio.file.code);

      await choiceOf(salary, 'AUTORIZAR').locator('label').click();
      await expect(salary.getByTestId('board-salary')).toBeVisible();
      await expect(salary.getByTestId('board-note')).toBeVisible();
      await expect(salary.getByTestId('board-preview')).toHaveText('Al guardar, quedará autorizada.');

      await choiceOf(file, 'DEVOLVER').locator('label').click();
      await expect(file.getByTestId('board-note')).toBeVisible();
      await expect(file.getByTestId('board-salary')).toHaveCount(0);
      await expect(page.getByTestId('board-save')).toContainText('Guardar decisiones (2)');
      // Neither row can be sent yet: the salary is not typed, the note is not written.
      await expect(saveOf(page)).toBeDisabled();
      await expect(salary.getByTestId('board-problem')).toContainText('Escriba el salario autorizado.');
      await expect(file.getByTestId('board-problem')).toContainText('Escriba un comentario que explique su decisión.');
    } finally {
      if (trio) await retireAll(browser, hr, [trio.pay, trio.file, trio.doc]);
      await hr.context().close();
    }
  });
});

test.describe('UC-PRL-125 Decide several requests at once', () => {
  test('TC-PRL-125-23 A note is required and the salary is typed back before the row can be saved', async ({ page, browser }) => {
    test.setTimeout(180_000);
    const hr = await personPage(browser, USERS.hr);
    await signIn(page, USERS.finance);
    // The board logs no error while rows change under it (a draft read before the row left the page).
    const errors = new ConsoleErrors();
    errors.watch(page);
    let trio: Trio | null = null;
    try {
      trio = await makeTrio(hr);
      await page.goto('/nomina/autorizaciones');
      const salary = rowOf(page, trio.pay.code);
      const file = rowOf(page, trio.file.code);

      await choiceOf(file, 'CERRAR').locator('label').click();
      await file.getByTestId('board-note').locator('input').fill('no');
      await expect(saveOf(page)).toBeDisabled();
      await expect(file.getByTestId('board-problem')).toContainText('Escriba un comentario que explique su decisión.');
      await file.getByTestId('board-note').locator('input').fill('No hay respaldo del cambio');
      await expect(file.getByTestId('board-problem')).toHaveCount(0);
      await expect(saveOf(page)).toBeEnabled();

      await choiceOf(salary, 'AUTORIZAR').locator('label').click();
      await expect(saveOf(page)).toBeDisabled();
      await expect(salary.getByTestId('board-problem')).toContainText('Escriba el salario autorizado.');
      await salary.getByTestId('board-salary').locator('input').fill('4800.00');
      await expect(salary.getByTestId('board-problem')).toHaveCount(0);
      await expect(saveOf(page)).toBeEnabled();

      // "Pendiente" takes the choice back: nothing to save again.
      await choiceOf(file, 'NONE').locator('label').click();
      await choiceOf(salary, 'NONE').locator('label').click();
      await expect(saveOf(page)).toBeDisabled();
      expect(errors.messages).toEqual([]);
    } finally {
      if (trio) await retireAll(browser, hr, [trio.pay, trio.file, trio.doc]);
      await hr.context().close();
    }
  });

  test('TC-PRL-125-22 A refusal saves nothing, names the request and keeps the other choices', async ({ page, browser }) => {
    test.setTimeout(180_000);
    const hr = await personPage(browser, USERS.hr);
    const admin = await personPage(browser, USERS.admin);
    await signIn(page, USERS.finance);
    // The board logs no error while rows change under it (a draft read before the row left the page).
    const errors = new ConsoleErrors();
    errors.watch(page);
    let trio: Trio | null = null;
    try {
      trio = await makeTrio(hr);
      await page.goto('/nomina/autorizaciones');
      const salary = rowOf(page, trio.pay.code);
      const file = rowOf(page, trio.file.code);
      const document = rowOf(page, trio.doc.code);
      await choiceOf(salary, 'AUTORIZAR').locator('label').click();
      await salary.getByTestId('board-salary').locator('input').fill('4800.00');
      await choiceOf(file, 'DEVOLVER').locator('label').click();
      await file.getByTestId('board-note').locator('input').fill('Falta el documento que respalda el cambio');
      await choiceOf(document, 'AUTORIZAR').locator('label').click();
      await expect(page.getByTestId('board-save')).toContainText('Guardar decisiones (3)');

      // Another person decides the document after the board was read: its version moved.
      const decided = await admin.request.post(`/api/v1/payroll/staff-documents/${trio.docId}/approve`, {
        headers: await headers(admin, { 'If-Match': `"${trio.docVersion}"` })
      });
      expect(decided.status()).toBe(200);

      await saveOf(page).click();
      // The notice names the request that moved and says nothing was saved.
      const refused = page.getByTestId('board-refused');
      await expect(refused).toContainText('No se guardó nada.');
      await expect(refused.getByTestId('board-refused-item')).toContainText('Ausencia sin goce');
      await expect(refused.getByTestId('board-refused-item')).toContainText(trio.doc.code);

      // The board reads again: the moved request is gone, the other two keep their choices and their notes.
      await expect(document).toHaveCount(0);
      await expect(salary).toHaveCount(1);
      await expect(choiceOf(salary, 'AUTORIZAR')).toHaveClass(/mat-mdc-radio-checked/);
      await expect(salary.getByTestId('board-salary').locator('input')).toHaveValue(/4,?800/);
      await expect(choiceOf(file, 'DEVOLVER')).toHaveClass(/mat-mdc-radio-checked/);
      await expect(file.getByTestId('board-note').locator('input')).toHaveValue('Falta el documento que respalda el cambio');
      await expect(page.getByTestId('board-save')).toContainText('Guardar decisiones (2)');

      // Nothing of the batch was written: the salary change and the file change are still pending.
      const pay = (await (await page.request.get(`/api/v1/payroll/pay-changes?employeeId=${trio.pay.fileId}&size=10`)).json()) as {
        items: { status: string }[];
      };
      expect(pay.items.map((item) => item.status)).toEqual(['PENDIENTE']);
      const fileChanges = (await (
        await page.request.get(`/api/v1/payroll/file-changes?employeeId=${trio.file.fileId}&size=10`)
      ).json()) as {
        items: { status: string }[];
      };
      expect(fileChanges.items.map((item) => item.status)).toEqual(['PENDIENTE']);
      expect(errors.messages).toEqual([]);
    } finally {
      if (trio) await retireAll(browser, hr, [trio.pay, trio.file, trio.doc]);
      await admin.context().close();
      await hr.context().close();
    }
  });

  test('TC-PRL-125-21 Three decisions are saved together and the receipt names each result', async ({ page, browser }) => {
    test.setTimeout(180_000);
    const hr = await personPage(browser, USERS.hr);
    await signIn(page, USERS.finance);
    let trio: Trio | null = null;
    try {
      trio = await makeTrio(hr);
      await page.goto('/nomina/autorizaciones');
      const salary = rowOf(page, trio.pay.code);
      const file = rowOf(page, trio.file.code);
      const document = rowOf(page, trio.doc.code);

      await choiceOf(salary, 'AUTORIZAR').locator('label').click();
      await salary.getByTestId('board-salary').locator('input').fill('4800.00');
      await salary.getByTestId('board-note').locator('input').fill('Verificado contra la carta');
      // The file change is closed, not returned: a returned request stays open on its file and would stop the next control's confirmation.
      await choiceOf(file, 'CERRAR').locator('label').click();
      await file.getByTestId('board-note').locator('input').fill('No hay respaldo del cambio de nombre');
      await choiceOf(document, 'AUTORIZAR').locator('label').click();
      await expect(page.getByTestId('board-save')).toContainText('Guardar decisiones (3)');
      await expect(saveOf(page)).toBeEnabled();
      await saveOf(page).click();

      // The three rows leave the board; the receipt names each request and its result.
      await expect(salary).toHaveCount(0);
      await expect(file).toHaveCount(0);
      await expect(document).toHaveCount(0);
      const receipt = page.getByTestId('board-receipt');
      await expect(receipt.getByTestId('receipt-line')).toHaveCount(3);
      await expect(receipt.getByTestId('receipt-line').filter({ hasText: 'Sueldo' })).toContainText('Autorizada.');
      await expect(receipt.getByTestId('receipt-line').filter({ hasText: 'Sueldo' })).toContainText('Vigente desde 16/11/2026');
      await expect(receipt.getByTestId('receipt-line').filter({ hasText: 'FI-' })).toContainText('Cerrada sin autorizar. No se aplicó.');
      await expect(receipt.getByTestId('receipt-line').filter({ hasText: 'Ausencia sin goce' })).toContainText('Autorizada.');
      // Nothing left to save: the button is off, or the board has no row (and no button) when these were the last requests.
      await expect(page.locator('[data-testid="board-save"] button:not([disabled])')).toHaveCount(0);

      // What the single calls would have written.
      const pay = (await (await page.request.get(`/api/v1/payroll/pay-changes?employeeId=${trio.pay.fileId}&size=10`)).json()) as {
        items: { status: string }[];
      };
      expect(pay.items.map((item) => item.status)).toEqual(['APROBADO']);
      const fileChanges = (await (
        await page.request.get(`/api/v1/payroll/file-changes?employeeId=${trio.file.fileId}&size=10`)
      ).json()) as {
        items: { status: string; decisionNote: string | null }[];
      };
      expect(fileChanges.items.map((item) => item.status)).toEqual(['NO_AUTORIZADA']);
      expect(fileChanges.items[0].decisionNote).toBe('No hay respaldo del cambio de nombre');
    } finally {
      if (trio) await retireAll(browser, hr, [trio.pay, trio.file, trio.doc]);
      await hr.context().close();
    }
  });
});

const ANNEX_MONTH = '2026-07';

test.describe.serial("UC-PRL-126 A run's personnel annex", () => {
  const people = {} as { hr: Page; contador: Page; finance: Page };
  let leaver: Seed;
  let newcomer: Seed;
  let periodId = '';
  let run: RunJson;

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(240_000);
    people.hr = await personPage(browser, USERS.hr);
    people.contador = await personPage(browser, USERS.contador);
    people.finance = await personPage(browser, USERS.finance);
    leaver = await seedFile(people.hr, 'L', '2026-06-01', 'MENSUAL_ANTICIPO');
    // Hired inside the fortnight with no Alta movement: a file "En expediente" (UC-PRL-126, "Which records").
    newcomer = await seedFile(people.hr, 'N', '2026-07-02', 'MENSUAL_ANTICIPO');
    periodId = await openedPeriod(people.hr, ANNEX_MONTH, 'Q1');
    await recordBaja(people.hr, leaver.fileId, '2026-07-10');
    run = await prepareRun(people.hr, periodId, 'MENSUAL_ANTICIPO', 'ANTICIPO');
    run = await sealedAdvance(people.hr, run, await advanceBankId(people.finance));
    // Submitting freezes the annex (UC-PRL-126).
    run = await runStep(people.hr, run, 'submit');
  });

  test.afterAll(async ({ browser }) => {
    try {
      if (run) await undoRun(people, run.id).catch(() => undefined);
      await settleMovements(people.hr, [periodId]).catch(() => undefined);
      await retireAll(browser, people.hr, [leaver, newcomer].filter(Boolean));
    } finally {
      for (const person of Object.values(people)) await person.context().close();
    }
  });

  test('TC-PRL-126-17 The annex frozen at the submission is on the run page and prints on its own', async () => {
    const { contador } = people;
    // `window.print` is only counted: the dialog is the browser's.
    await contador.addInitScript(() => {
      (window as unknown as { prints: number }).prints = 0;
      window.print = () => {
        (window as unknown as { prints: number }).prints++;
      };
    });
    await contador.goto(`/nomina/planillas/${run.id}`);
    await expect(contador.getByTestId('run-status')).toContainText('En revisión');
    const annex = contador.getByTestId('personnel-annex');
    await expect(annex.getByTestId('annex-folio')).toHaveText(`${run.number}-R1`);

    // The three declarations, each with its author: the Baja was recorded, so it was answered "Sí".
    await expect(annex.getByTestId('annex-declaration')).toHaveCount(3);
    const baja = annex.locator('[data-testid="annex-declaration"][data-kind="BAJA"]');
    await expect(baja).toHaveAttribute('data-answer', 'yes');
    await expect(baja).toContainText('Sí');
    await expect(annex.locator('[data-testid="annex-declaration"][data-kind="ALTA"]')).toHaveAttribute('data-answer', 'no');

    // The Baja (a movement, with its number and its recorder) and the Alta of the file "En expediente".
    const leaving = annex.locator(`[data-testid="annex-record"][data-kind="BAJA"][data-code="${leaver.code}"]`);
    await expect(leaving).toHaveAttribute('data-origin', 'MOVEMENT');
    await expect(leaving).toContainText('MOV-');
    await expect(leaving).toContainText('10/07/2026');
    // The recorder (a name the directory knows) and the revision, as frozen.
    await expect(leaving.locator('td').last()).not.toHaveText(/^\s*—/);
    await expect(leaving.locator('td').last()).toContainText('Revisión 1');
    const joining = annex.locator(`[data-testid="annex-record"][data-kind="ALTA"][data-code="${newcomer.code}"]`);
    await expect(joining).toHaveAttribute('data-origin', 'FILE');
    await expect(joining).toContainText('En expediente');
    await expect(joining).toContainText('02/07/2026');

    // No pay change of the fortnight.
    await expect(annex.getByTestId('annex-no-changes')).toContainText('Sin cambios');

    // The four signature blocks: the preparer's is signed; the reviewer's and the approver's wait for their person.
    await expect(annex.getByTestId('annex-signature')).toHaveCount(4);
    await expect(annex.locator('[data-block="prepared"]')).toHaveAttribute('data-signed', 'true');
    await expect(annex.locator('[data-block="reviewed"]')).toHaveAttribute('data-signed', 'false');
    await expect(annex.locator('[data-block="approved"]')).toHaveAttribute('data-signed', 'false');
    await expect(annex.getByTestId('annex-signatures')).toContainText('Revisó · Contabilidad');
    await expect(annex.getByTestId('annex-signatures')).toContainText('Autorizó · Gerencia');
    await expect(annex.getByTestId('annex-signatures')).toContainText('Junta Directiva');

    // The print: only the annex is on the paper (the rest of the run's page is `no-print`), and it is the browser's `window.print`.
    await annex.getByTestId('print-annex').click();
    expect(await contador.evaluate(() => (window as unknown as { prints: number }).prints)).toBe(1);
    await contador.emulateMedia({ media: 'print' });
    try {
      await expect(contador.getByTestId('run-actions')).toBeHidden();
      await expect(annex.getByTestId('annex-title')).toBeVisible();
      await expect(annex.getByTestId('print-annex')).toBeHidden();
    } finally {
      await contador.emulateMedia({ media: 'screen' });
    }
  });

  test('TC-PRL-126-18 The review is refused when the annex changed: the notice names the employee and offers the return', async () => {
    const { contador, finance, hr } = { ...people };
    // A file change of the identity is authorised after the submission: the annex rebuilt today is not the one frozen (BR-PRL-081).
    const change = await proposeFileChange(
      hr,
      newcomer.fileId,
      'IDENTIDAD',
      { givenNames: null, surnames: null },
      { givenNames: 'Persona', surnames: 'Sintetica' },
      'Corrección del nombre'
    );
    const decided = await finance.request.post(`/api/v1/payroll/file-changes/${change.id}/approve`, {
      headers: await headers(finance, { 'If-Match': `"${change.version}"` })
    });
    expect(decided.status()).toBe(200);

    await contador.goto(`/nomina/planillas/${run.id}`);
    await contador.getByTestId('review-run').click();
    const dialog = contador.getByRole('dialog');
    await dialog.getByRole('button', { name: 'Revisar', exact: true }).click();
    await expect(dialog.getByRole('alert')).toContainText('anexo de personal');
    await dialog.getByRole('button', { name: 'Cancelar', exact: true }).click();
    await expect(dialog).toHaveCount(0);

    // The run stays "En revisión"; the notice stays with the way out: the return, and then a new submission.
    await expect(contador.getByTestId('run-status')).toContainText('En revisión');
    const notice = contador.getByTestId('run-annex-changed');
    await expect(notice).toContainText('El anexo de personal cambió');
    await expect(notice).toContainText(newcomer.code);
    await notice.getByTestId('annex-return').click();
    await confirmDialog(contador, 'Devolver', 'Cambió el nombre de un expediente después del envío');
    await expect(contador.getByTestId('run-status')).toContainText('Borrador');
    await expect(contador.getByTestId('run-annex-changed')).toHaveCount(0);
    expect((await readRun(people.hr, run.id)).status).toBe('BORRADOR');
  });
});
