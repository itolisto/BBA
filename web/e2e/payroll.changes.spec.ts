import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { openMenuEntry } from './support/menu';
import {
  changesOf,
  createEmployee,
  fileChangesOf,
  freshEmployeeCode,
  labourFile,
  openFile,
  proposeChange,
  proposeFileChange,
  retire
} from './support/payroll';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// V338 HR-3 (BR-PRL-077..079): "Cambios de sueldo y prestaciones" lists the pay changes, the file changes and the staff documents with
// their drafts and returned rows. Each spec registers its own employee and file and retires them in `finally` (BR-PRL-019, BR-PRL-020).

test.describe('UC-PRL-115 UC-PRL-120..122 Cambios de sueldo y prestaciones', () => {
  test('TC-PRL-051-10 TC-PRL-120-01 TC-PRL-121-05 TC-PRL-054-05 A pay change: draft, sent, returned with a note, corrected and closed "No autorizada"', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const code = freshEmployeeCode();
      const file = await openFile(page, employeeId, code);
      fileId = file.id;

      // A draft: saved with no effect and no approval, and it holds the employee's one open slot.
      await page.goto(`/nomina/expedientes/${file.id}`);
      await page.getByTestId('change-salary').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('change-amount').locator('input').fill('4800.00');
      await dialog.getByLabel('Vigente desde').fill('16/11/2026');
      await dialog.getByLabel('Motivo').fill('Aumento por desempeño');
      await dialog.getByTestId('save-change-draft').click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      expect((await labourFile(page, file.id)).salaryInForce).toBe(450_000);
      expect((await changesOf(page, file.id))[0].status).toBe('BORRADOR');

      // It shows in the list with its actions for its proposer; the approver has none on a draft.
      await openMenuEntry(page, 'payroll-changes');
      await expect(page).toHaveURL(/\/nomina\/cambios/);
      const mine = page.locator(`tr[data-code="${code}"][data-type="PAY"]`);
      await expect(mine).toHaveAttribute('data-status', 'BORRADOR');
      await expect(mine.getByTestId('request-discard')).toBeVisible();
      await mine.getByTestId('request-complete').click();
      await page.getByRole('dialog').getByTestId('save-change').click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(mine).toHaveAttribute('data-status', 'PENDIENTE');
      await expect(mine.getByTestId('request-approve')).toHaveCount(0);

      // Gerencia returns it with a note: a note that says nothing is refused inside the dialog.
      await finance.goto('/nomina/cambios');
      const theirs = finance.locator(`tr[data-code="${code}"][data-type="PAY"]`);
      await theirs.getByTestId('request-return').click();
      const confirm = finance.getByRole('dialog');
      await confirm.getByRole('textbox').fill('no procede');
      await confirm.getByRole('button', { name: 'Devolver', exact: true }).click();
      await expect(confirm).toContainText('La nota debe decir el motivo');
      await confirm.getByRole('textbox').fill('Falta el soporte firmado del aumento');
      await confirm.getByRole('button', { name: 'Devolver', exact: true }).click();
      await expect(finance.getByRole('dialog')).toHaveCount(0);
      await expect(theirs).toHaveAttribute('data-status', 'DEVUELTA');
      await expect(theirs.getByTestId('request-note')).toContainText('Falta el soporte firmado del aumento');
      await expect(theirs.getByTestId('request-correct')).toHaveCount(0);

      // Its proposer corrects it (the same row, one revision more) and sends it again.
      await page.reload();
      await expect(mine).toHaveAttribute('data-status', 'DEVUELTA');
      await mine.getByTestId('request-correct').click();
      const correction = page.getByRole('dialog');
      await expect(correction.getByTestId('returned-note')).toContainText('Falta el soporte firmado del aumento');
      await correction.getByLabel('Motivo').fill('Aumento por desempeño, con el soporte firmado');
      await correction.getByTestId('save-change').click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(mine).toHaveAttribute('data-status', 'PENDIENTE');
      expect((await changesOf(page, file.id)).filter((change) => change.status === 'PENDIENTE')).toHaveLength(1);

      // Gerencia closes it "No autorizada" with a note: final, nothing applied, the slot is free again.
      await finance.reload();
      await theirs.getByTestId('request-close').click();
      await confirmDialog(finance, 'Cerrar sin autorizar', 'La gerencia no autoriza este aumento');
      await expect(theirs).toHaveAttribute('data-status', 'RECHAZADO');
      await expect(theirs.getByTestId('request-note')).toContainText('La gerencia no autoriza este aumento');
      await expect(theirs.locator('bba-status-tag')).toContainText('No autorizada');
      expect((await labourFile(page, file.id)).salaryInForce).toBe(450_000);
      await page.goto(`/nomina/expedientes/${file.id}?vista=cambios`);
      await expect(page.getByTestId('change-salary').locator('button')).toBeEnabled();
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-053-14 A change returned, corrected and sent again while it is being approved: decided again, never overwritten (GEN-11)', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const code = freshEmployeeCode();
      const file = await openFile(page, employeeId, code);
      fileId = file.id;
      const asked = { effectiveFrom: '2026-11-16', support: 'Aumento por desempeño' };
      const change = await proposeChange(page, file.id, { kind: 'SUELDO', amount: 480_000, ...asked });
      const current = async () => (await changesOf(page, file.id))[0];
      /** Another step on the change, at the version it holds now. */
      const act = async (actor: typeof page, path: string, data: Record<string, unknown>, method: 'post' | 'put' = 'post') => {
        const answer = await actor.request[method](`/api/v1/payroll/pay-changes/${change.id}${path}`, {
          headers: await headers(actor, { 'If-Match': `"${(await current()).version}"` }),
          data
        });
        expect(answer.status(), await answer.text()).toBe(200);
      };

      await finance.goto('/nomina/cambios');
      const row = finance.locator(`tr[data-code="${code}"][data-type="PAY"]`);
      await row.getByTestId('request-approve').click();
      const dialog = finance.getByRole('dialog');
      const salary = dialog.getByTestId('approve-salary').locator('input');
      await salary.fill('4800.00');

      // Returned and sent again with another amount: it stays pending at a later version.
      await act(finance, '/return', { note: 'El monto no es el acordado' });
      await act(page, '', { amount: 490_000, ...asked }, 'put');

      await dialog.getByTestId('confirm-approve').click();
      const notice = dialog.getByTestId('conflict-notice');
      await expect(notice).toContainText('Otra persona cambió estos datos');
      await expect(notice).toBeFocused();
      await expect(notice.locator('tr[data-field="amount"] td')).toHaveText([/4,800\.00/, /4,900\.00/]);
      await expect(dialog.getByTestId('use-stored')).toHaveCount(0);
      await expect(dialog.getByTestId('confirm-approve')).toContainText('Aprobar');
      await expect(salary).toHaveValue('');
      expect((await current()).status).toBe('PENDIENTE');

      // The salary typed back is compared with the amount just read: the old one is refused.
      await salary.fill('4800.00');
      await dialog.getByTestId('confirm-approve').click();
      await expect(dialog.getByTestId('approve-error')).toBeVisible();
      expect((await current()).status).toBe('PENDIENTE');

      // Closed by someone else: the dialog says it can no longer be decided.
      await salary.fill('4900.00');
      await act(finance, '/reject', { reason: 'La gerencia no autoriza este aumento' });
      await dialog.getByTestId('confirm-approve').click();
      await expect(notice).toContainText('El cambio ya no está pendiente');
      await expect(dialog.getByTestId('confirm-approve').locator('button')).toBeDisabled();
      await expect(dialog.getByTestId('approve-blocked')).toContainText('El cambio ya no está pendiente.');
      expect((await labourFile(page, file.id)).salaryInForce).toBe(450_000);
      await dialog.getByRole('button', { name: 'Cancelar' }).click();
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-122-01 TC-PRL-053-11 A draft is discarded by its proposer, and the proposer cannot decide his own request', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.admin);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const code = freshEmployeeCode();
      const file = await openFile(page, employeeId, code);
      fileId = file.id;
      const draft = await proposeChange(page, file.id, { kind: 'BONO_EXTRA', amount: 100_000, effectiveFrom: '2026-11-01', draft: true });
      expect(draft.status).toBe('BORRADOR');
      await page.goto('/nomina/cambios');
      const row = page.locator(`tr[data-code="${code}"][data-type="PAY"]`);
      await expect(row).toHaveAttribute('data-status', 'BORRADOR');
      await row.getByTestId('request-discard').click();
      await confirmDialog(page, 'Descartar');
      await expect(row).toHaveAttribute('data-status', 'DESCARTADA');
      await expect(row.getByTestId('request-discard')).toHaveCount(0);

      // A pending request of the administrator who proposes it: the buttons stay, disabled, with the reason; the API refuses too.
      const change = await proposeChange(page, file.id, { kind: 'BONO_EXTRA', amount: 100_000, effectiveFrom: '2026-11-01' });
      await page.reload();
      const pending = page.locator(`tr[data-code="${code}"][data-type="PAY"][data-status="PENDIENTE"]`);
      await expect(pending.getByTestId('request-approve').locator('button')).toBeDisabled();
      await expect(pending.getByTestId('request-close').locator('button')).toBeDisabled();
      await expect(pending.getByTestId('own-request')).toBeVisible();
      const answer = await page.request.post(`/api/v1/payroll/pay-changes/${change.id}/return`, {
        headers: await headers(page, { 'If-Match': `"${change.version}"` }),
        data: { note: 'Falta el soporte' }
      });
      expect(answer.status()).toBe(422);
      expect(((await answer.json()) as { code: string }).code).toBe('APR_SEGREGATION_OF_DUTIES');
    } finally {
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-112-03 TC-PRL-118-01 TC-PRL-113-02 TC-PRL-119-01 A file change: stale values shown, returned, corrected, closed with its history', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const code = freshEmployeeCode();
      const file = await openFile(page, employeeId, code);
      fileId = file.id;

      // The values seen are no longer in force when the request is sent: refused with its fields, nothing saved (TC-PRL-112-03).
      await page.goto(`/nomina/expedientes/${file.id}`);
      await page.getByTestId('edit-file').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('fc-phone').locator('input').fill('5555-0002');
      await dialog.getByTestId('fc-support').locator('textarea').fill('Teléfono nuevo del empleado');
      await expect(dialog.getByTestId('fc-send').locator('button')).toBeEnabled();
      const other = await proposeFileChange(page, file.id, 'IDENTIDAD', { phone: null }, { phone: '5555-0001' });
      const decided = await finance.request.post(`/api/v1/payroll/file-changes/${other.id}/approve`, {
        headers: await headers(finance, { 'If-Match': `"${other.version}"` })
      });
      expect(decided.status()).toBe(200);
      await dialog.getByTestId('fc-send').click();
      await expect(dialog.getByTestId('fc-error')).toContainText('cambiaron');
      await expect(dialog.getByTestId('fc-error')).toContainText('Teléfono');
      await dialog.getByRole('button', { name: 'Cancelar' }).click();
      expect(await fileChangesOf(page, file.id)).toHaveLength(1);

      // A request in "Organización", returned by Gerencia with a note.
      const request = await proposeFileChange(page, file.id, 'ORGANIZACION', { department: null }, { department: 'Seguridad electrónica' });
      await finance.goto('/nomina/cambios');
      const row = finance.locator(`tr[data-code="${code}"][data-type="FILE"][data-status="PENDIENTE"]`);
      await expect(row.getByTestId('request-summary')).toContainText('Departamento');
      await row.getByTestId('request-return').click();
      await confirmDialog(finance, 'Devolver', 'Indique el centro de costo del traslado');
      await expect(finance.locator(`tr[data-code="${code}"][data-type="FILE"][data-status="DEVUELTA"]`)).toContainText(
        'Indique el centro de costo del traslado'
      );

      // The file page shows it as open; its proposer corrects it there and sends it again (a new revision, the same number).
      await page.goto(`/nomina/expedientes/${file.id}`);
      await expect(page.getByTestId('file-change-open')).toBeVisible();
      const mine = page.getByTestId('file-change-row').filter({ hasText: 'Organización' });
      await expect(mine).toHaveAttribute('data-status', 'DEVUELTA');
      await mine.getByTestId('request-correct').click();
      const correction = page.getByRole('dialog');
      await expect(correction.getByTestId('returned-note')).toContainText('Indique el centro de costo del traslado');
      await expect(correction.getByTestId('fc-department').locator('input')).toHaveValue('Seguridad electrónica');
      await correction.getByTestId('fc-section').locator('input').fill('Monitoreo');
      await correction.getByTestId('fc-support').locator('textarea').fill('Traslado autorizado, centro de costo indicado');
      await correction.getByTestId('fc-send').click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(mine).toHaveAttribute('data-status', 'PENDIENTE');
      await expect(mine.getByTestId('request-approve')).toHaveCount(0);

      // Gerencia closes it "No autorizada" with a note; the history shows both revisions and the note.
      await finance.reload();
      const pending = finance.locator(`tr[data-code="${code}"][data-type="FILE"][data-status="PENDIENTE"]`);
      await pending.getByTestId('request-close').click();
      await confirmDialog(finance, 'Cerrar sin autorizar', 'El traslado no está presupuestado');
      const closed = finance.locator(`tr[data-code="${code}"][data-type="FILE"][data-status="NO_AUTORIZADA"]`);
      await expect(closed.locator('bba-status-tag')).toContainText('No autorizada');
      await closed.getByTestId('request-detail').click();
      const detail = finance.getByRole('dialog');
      await expect(detail.getByTestId('fc-summary')).toContainText(request.number);
      await expect(detail.getByTestId('fc-decision-note')).toContainText('El traslado no está presupuestado');
      await expect(detail.getByTestId('fc-revision')).toHaveCount(2);
      await expect(detail.getByTestId('fc-revision').first()).toContainText('Indique el centro de costo del traslado');
      await detail.getByTestId('fc-close').click();
      expect((await labourFile(page, file.id)).department ?? null).toBeNull();
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });
});
