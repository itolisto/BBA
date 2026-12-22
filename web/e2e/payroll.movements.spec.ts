import { expect, test } from '@playwright/test';
import { openMenuEntry } from './support/menu';
import { fillHire, inputOf, movementsOf, recordBaja, recordHireOnScreen, settleMovements } from './support/movements';
import {
  approvedRun,
  createEmployee,
  freshEmployeeCode,
  labourFile,
  openFile,
  openedPeriod,
  retire,
  undoRun,
  validatedPeriod
} from './support/payroll';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// "Altas", "Bajas" and "Suspensiones del IGSS" (V338 HR-1, UC-PRL-100..108). The three screens work in December 2026, a month no other
// payroll spec opens: the Alta specs in its first fortnight (Q1, a `QUINCENAL` hire), the approval spec in its second (Q2), and the
// Baja and suspension specs in its month (`MES`, a `MENSUAL` file made over the API). A movement is withdrawn (an Alta leaves its file
// "Alta retirada") and a draft discarded in `finally`; the employee partner is deactivated by `retire`. The one thing that stays: the
// approval spec's Alta, which Gerencia authorises, leaves an active file (files are never deleted, BR-PRL-019) and writes the employer's
// IGSS number in the settings when they hold none (a synthetic one, BR-PRL-072).

const MONTH = '2026-12';
// A tiny PDF the API takes as a proof (type and size are all the web and the API check, UC-PRL-102).
const PDF = Buffer.from('%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n');

test.describe('UC-PRL-100..108 Personnel movements', () => {
  test('TC-PRL-100-19 An Alta recorded on screen, in four groups, is Registrada and its file Alta registrada', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const stamp = `${Date.now()}`;
    const q1 = await openedPeriod(page, MONTH, 'Q1');
    let fileId: string | null = null;
    let employeeId: string | null = null;
    try {
      await openMenuEntry(page, 'payroll-hires');
      await expect(page).toHaveURL(/\/nomina\/personal\/altas/);
      await expect(page.getByRole('heading', { name: 'Altas', level: 1 })).toBeVisible();
      await page.goto(`/nomina/personal/altas?periodo=${q1}`);
      await page.getByTestId('record-movement').click();
      const dialog = page.getByRole('dialog');
      for (const group of ['hire-person', 'hire-contract', 'hire-organisation', 'hire-pay'])
        await expect(dialog.getByTestId(group)).toBeVisible();
      await fillHire(page, dialog, { hireDate: '03/12/2026', surnames: `E2E ${stamp}`, transfer: true });
      await dialog.getByTestId('save-hire').click();
      await expect(dialog).toHaveCount(0);

      const row = page.getByTestId('movement-row').filter({ hasText: `E2E ${stamp}` });
      await expect(row).toHaveAttribute('data-status', 'REGISTRADA');
      await expect(row.getByTestId('movement-status')).toHaveText('Registrada');
      await expect(row.getByTestId('movement-correct')).toBeVisible();
      await expect(row.getByTestId('movement-more')).toBeVisible();
      const code = (await row.getAttribute('data-code'))!;
      const movement = (await movementsOf(page, { kind: 'ALTA', periodId: q1 })).find((item) => item.employeeCode === code)!;
      fileId = movement.employeeId;
      const file = await labourFile(page, fileId!);
      employeeId = file.employee.id;
      expect(file.status).toBe('ALTA_REGISTRADA');

      await page.goto(`/nomina/expedientes/${fileId}`);
      await expect(page.getByTestId('file-status')).toHaveText('Alta registrada');
    } finally {
      await settleMovements(page, [q1]);
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-100-20 An Alta draft is saved with few data and completed later', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const stamp = `${Date.now()}`;
    const q1 = await openedPeriod(page, MONTH, 'Q1');
    let fileId: string | null = null;
    let employeeId: string | null = null;
    try {
      await page.goto(`/nomina/personal/altas?periodo=${q1}`);
      await page.getByTestId('record-movement').click();
      const dialog = page.getByRole('dialog');
      await inputOf(dialog, 'hire-given').fill('Empleado');
      await inputOf(dialog, 'hire-surnames').fill(`Borrador ${stamp}`);
      await dialog.getByTestId('save-hire-draft').click();
      await expect(dialog).toHaveCount(0);

      // A draft has no fortnight and no employee yet: it is listed first, "Borrador", and its recorder completes or discards it.
      const draft = (await movementsOf(page, { kind: 'ALTA', status: 'BORRADOR' }))[0];
      expect(draft.employeeId).toBeNull();
      const row = page.locator(`[data-testid="movement-row"][data-number="${draft.number}"]`);
      await expect(row).toHaveAttribute('data-status', 'BORRADOR');
      await expect(row.getByTestId('movement-status')).toHaveText('Borrador');
      await expect(row.getByTestId('movement-more')).toBeVisible();
      await row.getByTestId('movement-complete').click();

      const completing = page.getByRole('dialog');
      await expect(inputOf(completing, 'hire-surnames')).toHaveValue(`Borrador ${stamp}`);
      await fillHire(page, completing, { hireDate: '04/12/2026', surnames: `Borrador ${stamp}` });
      await completing.getByTestId('save-hire').click();
      await expect(completing).toHaveCount(0);

      // The same number, now registered in the fortnight of its date.
      await expect(row).toHaveAttribute('data-status', 'REGISTRADA');
      await expect(row.getByTestId('movement-status')).toHaveText('Registrada');
      const registered = (await movementsOf(page, { kind: 'ALTA', periodId: q1 })).find((item) => item.number === draft.number)!;
      fileId = registered.employeeId;
      employeeId = (await labourFile(page, fileId!)).employee.id;
    } finally {
      await settleMovements(page, [q1]);
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-104-12 A registered Alta is corrected on screen: a new revision, the old one kept', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const q1 = await openedPeriod(page, MONTH, 'Q1');
    let fileId: string | null = null;
    let employeeId: string | null = null;
    try {
      const hired = await recordHireOnScreen(page, q1, { hireDate: '05/12/2026', surnames: `Corrección ${Date.now()}` });
      fileId = hired.fileId;
      employeeId = hired.employeeId;
      await hired.row.getByTestId('movement-correct').click();
      const dialog = page.getByRole('dialog');
      await expect(inputOf(dialog, 'hire-position')).toHaveValue('Auxiliar e2e');
      await inputOf(dialog, 'hire-position').fill('Supervisor e2e');
      await dialog.getByTestId('save-hire').click();
      await expect(dialog).toHaveCount(0);

      const corrected = (await movementsOf(page, { kind: 'ALTA', periodId: q1 })).find((item) => item.id === hired.movement.id)!;
      expect(corrected.revision).toBe(2);
      await hired.row.getByTestId('movement-open').click();
      const detail = page.getByRole('dialog');
      await expect(detail.getByTestId('detail-number')).toContainText(hired.movement.number);
      await expect(detail.getByTestId('detail-status')).toHaveText('Registrada');
      await expect(detail.getByTestId('detail-values')).toContainText('Supervisor e2e');
      // The revision before the correction is kept, with its own values (UC-PRL-107).
      await expect(detail.getByTestId('detail-revision')).toHaveCount(1);
      await expect(detail.getByTestId('detail-revision')).toContainText('Auxiliar e2e');
      await detail.getByTestId('close-detail').click();
      await expect(detail).toHaveCount(0);
    } finally {
      await settleMovements(page, [q1]);
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-105-11 An Alta is withdrawn with a reason and its file is Alta retirada', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const q1 = await openedPeriod(page, MONTH, 'Q1');
    let fileId: string | null = null;
    let employeeId: string | null = null;
    try {
      const hired = await recordHireOnScreen(page, q1, { hireDate: '07/12/2026', surnames: `Retiro ${Date.now()}` });
      fileId = hired.fileId;
      employeeId = hired.employeeId;
      await hired.row.getByTestId('movement-more').click();
      await page.getByTestId('movement-withdraw').click();
      await confirmDialog(page, 'Retirar', 'La persona no se presentó');

      await expect(hired.row).toHaveAttribute('data-status', 'RETIRADA');
      await expect(hired.row.getByTestId('movement-status')).toHaveText('Retirada');
      // A withdrawn movement has no more actions.
      await expect(hired.row.getByTestId('movement-correct')).toHaveCount(0);
      await expect(hired.row.getByTestId('movement-more')).toHaveCount(0);
      expect((await labourFile(page, fileId)).status).toBe('ALTA_RETIRADA');
      await page.goto(`/nomina/expedientes/${fileId}`);
      await expect(page.getByTestId('file-status')).toHaveText('Alta retirada');

      await page.goto(`/nomina/personal/altas?periodo=${q1}`);
      await hired.row.getByTestId('movement-open').click();
      await expect(page.getByRole('dialog').getByTestId('detail-status')).toHaveText('Retirada');
      await expect(page.getByRole('dialog')).toContainText('La persona no se presentó');
    } finally {
      await settleMovements(page, [q1]);
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-101-11 A Baja is recorded on screen for an active file and waits for the approval', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Baja e2e ${Date.now()}`);
    const code = freshEmployeeCode();
    const mes = await openedPeriod(page, MONTH, 'MES');
    let fileId: string | null = null;
    try {
      fileId = (await openFile(page, employeeId, code)).id;
      await page.goto(`/nomina/personal/bajas?periodo=${mes}`);
      await expect(page.getByRole('heading', { name: 'Bajas', level: 1 })).toBeVisible();
      await page.getByTestId('record-movement').click();
      const dialog = page.getByRole('dialog');
      await pick(page, dialog, 'Empleado', code);
      await inputOf(dialog, 'termination-date').fill('10/12/2026');
      await inputOf(dialog, 'termination-reference').fill('Carta de renuncia e2e');
      await dialog.getByTestId('save-termination').click();
      await expect(dialog).toHaveCount(0);

      const row = page.locator(`[data-testid="movement-row"][data-code="${code}"]`);
      await expect(row).toHaveAttribute('data-status', 'REGISTRADA');
      await expect(row.getByTestId('movement-status')).toHaveText('Registrada');
      await expect(row).toContainText('10/12/2026');
      // The file stays active until Gerencia approves the run: the Baja is only registered (BR-PRL-071).
      expect((await labourFile(page, fileId)).status).toBe('ACTIVO');
    } finally {
      await settleMovements(page, [mes]);
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-103-07 A suspension with its proof is recorded on screen and the proof is downloaded', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Suspensión e2e ${Date.now()}`);
    const code = freshEmployeeCode();
    const mes = await openedPeriod(page, MONTH, 'MES');
    let fileId: string | null = null;
    try {
      fileId = (await openFile(page, employeeId, code)).id;
      await page.goto(`/nomina/personal/suspensiones?periodo=${mes}`);
      await expect(page.getByRole('heading', { name: 'Suspensiones del IGSS', level: 1 })).toBeVisible();
      await page.getByTestId('record-movement').click();
      const dialog = page.getByRole('dialog');
      await pick(page, dialog, 'Empleado', code);
      await inputOf(dialog, 'suspension-from').fill('01/12/2026');
      await inputOf(dialog, 'suspension-to').fill('05/12/2026');
      await inputOf(dialog, 'suspension-reference').fill('Constancia IGSS e2e');
      await inputOf(dialog, 'suspension-adjustment').fill('500.00');
      await dialog
        .getByTestId('suspension-proof')
        .locator('input[type=file]')
        .setInputFiles({ name: 'constancia-e2e.pdf', mimeType: 'application/pdf', buffer: PDF });
      await dialog.getByTestId('save-suspension').click();
      await expect(dialog).toHaveCount(0);

      const row = page.locator(`[data-testid="movement-row"][data-code="${code}"]`);
      await expect(row).toHaveAttribute('data-status', 'REGISTRADA');
      await expect(row).toContainText('01/12/2026');
      await expect(row).toContainText('05/12/2026');

      // The detail names the proof and downloads it through a short-lived link (UC-PRL-108); the file is never in the list.
      await row.getByTestId('movement-open').click();
      const detail = page.getByRole('dialog');
      await expect(detail.getByTestId('detail-proof')).toContainText('constancia-e2e.pdf');
      const opened = page.context().waitForEvent('page');
      await detail.getByTestId('download-proof').click();
      await (await opened).close();
      const movement = (await movementsOf(page, { kind: 'SUSPENSION', periodId: mes })).find((item) => item.employeeCode === code)!;
      const link = await page.request.get(`/api/v1/payroll/movements/${movement.id}/proof`);
      expect(link.status()).toBe(200);
    } finally {
      await settleMovements(page, [mes]);
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-106-11 A user without payroll.employee reads the movements and sees no action', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Lectura e2e ${Date.now()}`);
    const code = freshEmployeeCode();
    const mes = await openedPeriod(page, MONTH, 'MES');
    let fileId: string | null = null;
    const finance = await personPage(browser, USERS.finance);
    try {
      fileId = (await openFile(page, employeeId, code)).id;
      await recordBaja(page, fileId, '2026-12-11');
      await finance.goto(`/nomina/personal/bajas?periodo=${mes}`);
      await expect(finance.locator(`[data-testid="movement-row"][data-code="${code}"]`)).toHaveAttribute('data-status', 'REGISTRADA');
      // A reader sees the row and its detail; nothing to record, correct or withdraw, and the page says so.
      await expect(finance.getByTestId('record-movement')).toHaveCount(0);
      await expect(finance.getByTestId('read-only')).toBeVisible();
      await expect(finance.getByTestId('movement-correct')).toHaveCount(0);
      await expect(finance.getByTestId('movement-more')).toHaveCount(0);
      await expect(finance.getByTestId('movement-complete')).toHaveCount(0);

      // The recorder, on the same page, has the actions.
      await page.goto(`/nomina/personal/bajas?periodo=${mes}`);
      await expect(page.locator(`[data-testid="movement-row"][data-code="${code}"]`).getByTestId('movement-more')).toBeVisible();
      await expect(page.getByTestId('record-movement')).toBeVisible();
    } finally {
      await finance.context().close();
      await settleMovements(page, [mes]);
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-100-21 The approval of the fortnight authorises its Alta: Autorizada and an active file', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const contador = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const operations = await personPage(browser, USERS.operations);
    const people = { hr: page, contador, finance };
    let runId: string | null = null;
    let fileId: string | null = null;
    let employeeId: string | null = null;
    const q2 = await openedPeriod(page, MONTH, 'Q2');
    try {
      const hired = await recordHireOnScreen(page, q2, { hireDate: '18/12/2026', surnames: `Aprobación ${Date.now()}` });
      fileId = hired.fileId;
      employeeId = hired.employeeId;
      await expect(hired.row.getByTestId('movement-status')).toHaveText('Registrada');

      await validatedPeriod({ hr: page, operations }, MONTH, 'Q2');
      runId = (await approvedRun(people, q2, 'QUINCENAL')).id;

      await page.goto(`/nomina/personal/altas?periodo=${q2}`);
      await expect(hired.row).toHaveAttribute('data-status', 'AUTORIZADA');
      await expect(hired.row.getByTestId('movement-status')).toHaveText('Autorizada');
      await expect(hired.row.getByTestId('movement-correct')).toHaveCount(0);
      await expect(hired.row.getByTestId('movement-more')).toHaveCount(0);
      expect((await labourFile(page, fileId)).status).toBe('ACTIVO');
      await page.goto(`/nomina/expedientes/${fileId}`);
      await expect(page.getByTestId('file-status')).toHaveText('Activo');
    } finally {
      if (runId) await undoRun(people, runId);
      await settleMovements(page, [q2]);
      await retire(browser, page, fileId, employeeId);
      await Promise.all([contador, finance, operations].map((other) => other.context().close()));
    }
  });
});
