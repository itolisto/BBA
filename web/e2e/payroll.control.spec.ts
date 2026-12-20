import { type Page, expect, test } from '@playwright/test';
import { type ControlKindJson, controlOf, controlPath, declareOverApi, recordBajaDraft } from './support/control';
import { openMenuEntry } from './support/menu';
import { recordBaja, settleMovements } from './support/movements';
import { createEmployee, freshEmployeeCode, openFile, openedPeriod, retire } from './support/payroll';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// "Control de personal" (V338 HR-2 stage 3, UC-PRL-109..111): the three declarations, the roster and the confirmation of a fortnight.
// The control is one row per period and frequency and its declarations are never deleted, so each test works in a month of its own
// (June, July, August and October 2026, a `MES` period of `MENSUAL` files made over the API, hired on 2026-06-01). `payroll.attendance.spec.ts`
// opens the `MES` periods of June to August too, but only for novedades: no spec prepares a run, confirms a control or records a movement
// in them, so these controls start undeclared. The Baja dates are inside their period (UC-PRL-100: the open fortnight of the date).
// What a test records is withdrawn and its drafts discarded in `finally` (a leftover draft would stop every later control from being
// confirmed, `HR_PENDING`); the employee partners are deactivated by `retire`.

const FREQUENCY = 'MENSUAL';

/** A fixed-salary `MENSUAL` file made over the API for the test, hired in June 2026 (or [hired]) at Q4,500.00. */
async function monthlyFile(
  page: Page,
  label: string,
  hired = '2026-06-01',
  suffix = ''
): Promise<{ fileId: string; employeeId: string; code: string }> {
  const employeeId = await createEmployee(page, `${label} ${Date.now()}`);
  const code = `${freshEmployeeCode()}${suffix}`;
  const file = await openFile(page, employeeId, code, hired);
  return { fileId: file.id, employeeId, code };
}

/** The row of a kind on the page's table of declarations. */
const rowOf = (page: Page, kind: ControlKindJson) => page.locator(`[data-testid="control-row"][data-kind="${kind}"]`);

/** Chooses "Sí" or "No" on a kind's row and presses "Declarar". */
async function declare(page: Page, kind: ControlKindJson, choice: 'yes' | 'no'): Promise<void> {
  await rowOf(page, kind).getByTestId(`answer-${kind}`).locator(`[data-value="${choice}"]`).click();
  await rowOf(page, kind).getByTestId(`declare-${kind}`).click();
}

test.describe('UC-PRL-109..111 Control de personal', () => {
  test('TC-PRL-109-11 The control lists the three declarations, the included staff and the excluded with their reason', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const stamp = Date.now();
    const mes = await openedPeriod(page, '2026-06', 'MES');
    const included = await monthlyFile(page, `Control e2e ${stamp}`);
    // A file hired after the fortnight's cut-off is left out of the roster (BR-PRL-075).
    const later = await monthlyFile(page, `Posterior e2e ${stamp}`, '2026-07-10', '-P');
    try {
      await openMenuEntry(page, 'payroll-staff-control');
      await expect(page).toHaveURL(/\/nomina\/personal\/control/);
      await expect(page.getByRole('heading', { name: 'Control de personal', level: 1 })).toBeVisible();

      await page.goto(controlPath(mes, FREQUENCY));
      await expect(page.getByTestId('control-window')).toContainText('01/06/2026');
      await expect(page.getByTestId('control-window')).toContainText('30/06/2026');
      await expect(page.getByTestId('control-row')).toHaveCount(3);
      for (const kind of ['ALTA', 'BAJA', 'SUSPENSION'] as const) {
        await expect(rowOf(page, kind)).toHaveAttribute('data-standing', 'NONE');
        await expect(rowOf(page, kind).getByTestId('control-standing')).toHaveText('Sin declarar');
        await expect(rowOf(page, kind).getByTestId('control-author')).toHaveText('—');
      }
      await expect(page.getByTestId('control-current')).toContainText('0 de 3');

      // The staff: code, names (read from the file), cost centre and monthly salary, by cents.
      // The table shows 25 files by code and the files other specs left active come first: page forward to this one.
      await expect(page.getByTestId('included-row').first()).toBeVisible();
      const row = page.locator(`[data-testid="included-row"][data-code="${included.code}"]`);
      const next = page.getByTestId('control-included').getByRole('button', { name: 'Siguiente' });
      for (let turned = 0; turned < 40 && (await row.count()) === 0 && (await next.isEnabled()); turned++) await next.click();
      await expect(row).toContainText(`Control e2e ${stamp}`);
      await expect(row).toContainText('Administración');
      await expect(row).toContainText('4,500.00');
      await expect(page.locator(`[data-testid="included-row"][data-code="${later.code}"]`)).toHaveCount(0);

      // The excluded, with the reason in words.
      await page.getByTestId('control-excluded').locator('summary').click();
      const left = page.locator(`[data-testid="excluded-row"][data-code="${later.code}"]`);
      await expect(left).toHaveAttribute('data-reason', 'ALTA_POSTERIOR');
      await expect(left).toContainText('Ingresó después de la fecha de corte');

      // Nothing is declared: the confirmation is not offered and says why.
      await expect(page.getByTestId('control-readiness')).toHaveAttribute('data-state', 'OPEN');
      await expect(page.getByTestId('confirm-control').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('confirm-reason')).toContainText('Falta declarar');
      expect((await controlOf(page, mes, FREQUENCY)).confirmation).toBeNull();
    } finally {
      await retire(browser, page, later.fileId, later.employeeId);
      await retire(browser, page, included.fileId, included.employeeId);
    }
  });

  test('TC-PRL-109-12 A user without payroll.employee reads the control and sees no way to declare or confirm', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const mes = await openedPeriod(page, '2026-06', 'MES');
    const finance = await personPage(browser, USERS.finance);
    try {
      await finance.goto(controlPath(mes, FREQUENCY));
      await expect(finance.getByTestId('control-row')).toHaveCount(3);
      await expect(finance.getByTestId('read-only')).toBeVisible();
      await expect(finance.getByTestId('answer-ALTA')).toHaveCount(0);
      await expect(finance.getByTestId('declare-ALTA')).toHaveCount(0);
      await expect(finance.getByTestId('confirm-control')).toHaveCount(0);

      // The recorder of the movements, on the same page, has them.
      await page.goto(controlPath(mes, FREQUENCY));
      await expect(page.getByTestId('answer-ALTA')).toBeVisible();
      await expect(page.getByTestId('confirm-control')).toBeVisible();
      await expect(page.getByTestId('read-only')).toHaveCount(0);
    } finally {
      await finance.context().close();
    }
  });

  test('TC-PRL-110-11 The three kinds are declared on screen; an answer the movements contradict is refused with its reason', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const mes = await openedPeriod(page, '2026-07', 'MES');
    const file = await monthlyFile(page, `Declaración e2e`);
    try {
      await recordBaja(page, file.fileId, '2026-07-10');
      await page.goto(controlPath(mes, FREQUENCY));
      await expect(rowOf(page, 'BAJA').getByTestId('control-count')).toHaveAttribute('data-count', '1');
      await expect(rowOf(page, 'ALTA').getByTestId('control-count')).toHaveAttribute('data-count', '0');
      // "Declarar" waits for a choice.
      await expect(rowOf(page, 'ALTA').getByTestId('declare-ALTA').getByRole('button')).toBeDisabled();

      await declare(page, 'ALTA', 'no');
      await expect(rowOf(page, 'ALTA')).toHaveAttribute('data-standing', 'CURRENT');
      await expect(rowOf(page, 'ALTA')).toHaveAttribute('data-answer', 'no');
      await expect(rowOf(page, 'ALTA').getByTestId('control-standing')).toHaveText('Declarado: No');
      // Who answered and when: the author is the person signed in, the time a date and an hour.
      await expect(rowOf(page, 'ALTA').getByTestId('control-author')).not.toHaveText('—');
      await expect(rowOf(page, 'ALTA').getByTestId('control-at')).toContainText(/\d{2}\/\d{2}\/\d{4}/);

      // "No" with a registered Baja: the API refuses, the page names the reason and keeps the row undeclared.
      await declare(page, 'BAJA', 'no');
      await expect(page.getByTestId('control-notice')).toContainText('No puede declarar "No" para Baja');
      await expect(rowOf(page, 'BAJA')).toHaveAttribute('data-standing', 'NONE');

      await declare(page, 'BAJA', 'yes');
      await expect(rowOf(page, 'BAJA')).toHaveAttribute('data-answer', 'yes');
      await declare(page, 'SUSPENSION', 'no');
      await expect(rowOf(page, 'SUSPENSION')).toHaveAttribute('data-standing', 'CURRENT');

      await expect(page.getByTestId('control-current')).toContainText('3 de 3');
      await expect(page.getByTestId('control-readiness')).toHaveAttribute('data-state', 'READY');
      await expect(page.getByTestId('confirm-control').getByRole('button')).toBeEnabled();
      const control = await controlOf(page, mes, FREQUENCY);
      expect(control.declarations.map((item) => [item.kind, item.answer])).toEqual([
        ['ALTA', false],
        ['BAJA', true],
        ['SUSPENSION', false]
      ]);
    } finally {
      await settleMovements(page, [mes]);
      await retire(browser, page, file.fileId, file.employeeId);
    }
  });

  test('TC-PRL-110-12 An answer turns stale when a movement changes; a stale page is refused, reloaded and says so', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const mes = await openedPeriod(page, '2026-08', 'MES');
    const file = await monthlyFile(page, `Desactualizada e2e`);
    try {
      for (const kind of ['ALTA', 'BAJA', 'SUSPENSION'] as const) await declareOverApi(page, mes, FREQUENCY, kind, false);
      await page.goto(controlPath(mes, FREQUENCY));
      await expect(page.getByTestId('control-readiness')).toHaveAttribute('data-state', 'READY');

      // A Baja is recorded while the page is open: its "No" is no longer true and the page does not know yet.
      await recordBaja(page, file.fileId, '2026-08-10');
      await declare(page, 'BAJA', 'yes');
      await expect(page.getByTestId('control-notice')).toContainText('El control cambió desde que lo abrió');
      await expect(rowOf(page, 'BAJA')).toHaveAttribute('data-standing', 'STALE');
      await expect(rowOf(page, 'BAJA').getByTestId('control-standing')).toHaveText('Desactualizado (era No)');
      await expect(rowOf(page, 'BAJA').getByTestId('control-count')).toHaveAttribute('data-count', '1');
      // The stale answer is not preselected, the confirmation is not offered, and the blocker says why.
      await expect(page.getByTestId('control-readiness')).toHaveAttribute('data-state', 'OPEN');
      await expect(page.getByTestId('confirm-control').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('confirm-reason')).toContainText('desactualizadas');

      // Declared again on the movements as they are, the answer is current.
      await declare(page, 'BAJA', 'yes');
      await expect(rowOf(page, 'BAJA')).toHaveAttribute('data-standing', 'CURRENT');
      await expect(rowOf(page, 'BAJA')).toHaveAttribute('data-answer', 'yes');
      expect((await controlOf(page, mes, FREQUENCY)).declarations.find((item) => item.kind === 'BAJA')?.answer).toBe(true);
    } finally {
      await settleMovements(page, [mes]);
      await retire(browser, page, file.fileId, file.employeeId);
    }
  });

  test('TC-PRL-111-12 The confirmation is refused naming the reason when a draft appeared after the page was read', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const mes = await openedPeriod(page, '2026-10', 'MES');
    const file = await monthlyFile(page, `Pendiente e2e`);
    try {
      for (const kind of ['ALTA', 'BAJA', 'SUSPENSION'] as const) await declareOverApi(page, mes, FREQUENCY, kind, false);
      await page.goto(controlPath(mes, FREQUENCY));
      await expect(page.getByTestId('control-readiness')).toHaveAttribute('data-state', 'READY');
      await expect(page.getByTestId('confirm-control').getByRole('button')).toBeEnabled();

      // A Baja draft is saved while the page is open: it changes no fingerprint, so the refusal is the pending one.
      await recordBajaDraft(page, file.fileId);
      await page.getByTestId('confirm-control').click();
      await expect(page.getByTestId('control-notice')).toContainText('borrador');
      await expect(page.getByTestId('control-notice')).toContainText('Baja');
      // The page was read again: the draft is listed among what blocks, and the button says why it is off.
      await expect(page.locator('[data-testid="pending-draft"][data-kind="BAJA"]')).toBeVisible();
      await expect(page.getByTestId('confirm-control').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('confirm-reason')).toContainText('borrador');
      expect((await controlOf(page, mes, FREQUENCY)).confirmation).toBeNull();
    } finally {
      await settleMovements(page, [mes]);
      await retire(browser, page, file.fileId, file.employeeId);
    }
  });

  test('TC-PRL-111-11 "Confirmar personal e iniciar grabación" confirms the roster on screen', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const mes = await openedPeriod(page, '2026-10', 'MES');
    const file = await monthlyFile(page, `Confirmación e2e`);
    try {
      for (const kind of ['ALTA', 'BAJA', 'SUSPENSION'] as const) await declareOverApi(page, mes, FREQUENCY, kind, false);
      await page.goto(controlPath(mes, FREQUENCY));
      await expect(page.getByTestId('control-readiness')).toHaveAttribute('data-state', 'READY');
      await page.getByTestId('confirm-control').click();

      await expect(page.getByTestId('control-readiness')).toHaveAttribute('data-state', 'CONFIRMED');
      await expect(page.getByTestId('control-readiness')).toContainText('Personal confirmado por');
      // Nothing is left to confirm.
      await expect(page.getByTestId('confirm-control').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('confirm-reason')).toContainText('ya está confirmado');
      const control = await controlOf(page, mes, FREQUENCY);
      expect(control.confirmation?.current).toBe(true);
      expect(control.gate.reason).toBeNull();

      // A movement recorded after the confirmation changes the roster: the page says so and offers to confirm again.
      await recordBaja(page, file.fileId, '2026-10-10');
      await page.reload();
      await expect(page.getByTestId('control-readiness')).toHaveAttribute('data-state', 'CHANGED');
      await expect(page.getByTestId('confirm-control').getByRole('button')).toBeDisabled();
      await expect(rowOf(page, 'BAJA')).toHaveAttribute('data-standing', 'STALE');
    } finally {
      await settleMovements(page, [mes]);
      await retire(browser, page, file.fileId, file.employeeId);
    }
  });
});
