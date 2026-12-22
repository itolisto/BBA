import { type Locator, type Page, expect, test } from '@playwright/test';
import { CREDIT_PEOPLE, creditAuthorised, creditInApproval, rejectCredit, withPeople } from './support/credit';
import { menuIds } from './support/menu';
import { USERS } from './support/session';

// "Junta Directiva" (UC-ASO-085, 087; BR-ASO-031, BR-ASO-032), on the real stack against the association (db/seeds/025, 200): the
// association's own Board report, not `reporting`'s board. The spec takes one credit to `AUTORIZADO` (signed by two seats) and rejects
// another (a flagged row of the log, so an alert), then reads the report as the Board and the log by subject and by flag. The
// company's log is shared by every spec: only what this spec wrote is asserted by name; the rest is "at least" or "every row".

const PEOPLE = { ...CREDIT_PEOPLE, reader: USERS.asoAuditor } as const;

async function pick(page: Page, field: Locator, option: string): Promise<void> {
  await field.getByRole('combobox').click();
  await page.getByRole('option', { name: option, exact: true }).click();
}

/** Stands in for the browser's print dialog, so a spec counts the prints and then looks at the paper layout (`emulateMedia`). */
async function stubPrint(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const paper = window as unknown as { __prints: number };
    paper.__prints = 0;
    window.print = () => {
      paper.__prints++;
    };
  });
}
const prints = (page: Page): Promise<number> => page.evaluate(() => (window as unknown as { __prints: number }).__prints);

/** The top edge of a section of the report, to say which comes first. */
const topOf = async (page: Page, testId: string): Promise<number> => (await page.getByTestId(testId).boundingBox())!.y;

test.describe('UC-ASO-085 UC-ASO-087 The Board report and the log on screen', () => {
  test('TC-ASO-085-20 the report and its print, TC-ASO-087-20 the log by subject and flag', async ({ browser }) => {
    await withPeople(browser, PEOPLE, async (people) => {
      const authorised = (await creditAuthorised(people)).loan;
      const rejected = (await creditInApproval(people)).loan;
      await rejectCredit(people.gerencia, rejected, 'Rechazo de prueba del informe');

      // Who reads the report: the Board and the auditor; the operator sees neither the report's entry nor the ledger's, but the statement's.
      await people.operator.goto('/asociacion');
      const ids = await menuIds(people.operator);
      expect(ids).toContain('asoc-statement');
      expect(ids).not.toContain('asoc-board');
      expect(ids).not.toContain('asoc-ledger');

      const board = people.junta;
      await stubPrint(board);
      await board.goto('/asociacion');
      expect(await menuIds(board)).toContain('asoc-board');
      await board.goto('/asociacion/junta-directiva');
      await expect(board.getByRole('heading', { name: 'Junta Directiva de la Asociación', level: 1 })).toBeVisible();

      // The tiles, then the alerts, the loans and the full log, in that order.
      for (const tile of ['tile-requests', 'tile-pending', 'tile-capital', 'tile-alerts'])
        await expect(board.getByTestId(tile)).toBeVisible();
      await expect(board.getByTestId('board-loans')).toBeVisible();
      expect(await topOf(board, 'board-tiles')).toBeLessThan(await topOf(board, 'board-alerts'));
      expect(await topOf(board, 'board-alerts')).toBeLessThan(await topOf(board, 'board-loans'));
      expect(await topOf(board, 'board-loans')).toBeLessThan(await topOf(board, 'board-log'));

      // The credit that was rejected is an alert, marked in words; the authorised one is in the loans with its route and two signatures.
      const alert = board.getByTestId('board-alerts').locator('tr[data-event="association_loan.reject"]').first();
      await expect(alert).toContainText('Crédito rechazado');
      await expect(alert.getByTestId('log-flag')).toHaveText('Marcado');
      const loan = board.getByTestId('board-loans').locator(`tr[data-folio="${authorised.folio}"]`);
      await expect(loan).toContainText(authorised.memberName);
      await expect(loan).toContainText('Autorizado');
      await expect(loan.getByTestId('loan-route')).toContainText('Gerencia');
      await expect(loan.locator('li[data-seat]')).toHaveCount(2);
      await expect(loan.locator('li[data-seat="PRESIDENCIA"]')).toContainText('Presidencia');
      await expect(loan.locator('li[data-seat="TESORERIA"]')).toContainText('Tesorería de la Junta');
      await expect(board.getByTestId('board-log').locator('tr[data-event="association_loan.reject"]').first()).toBeVisible();
      // The report shows the latest events only; the whole log is its own tab, one link away (ASO-02).
      expect(await board.getByTestId('board-log').locator('tbody tr').count()).toBeLessThanOrEqual(20);
      await expect(board.getByTestId('log-all')).toBeVisible();

      // The paper: the report only, with its heading; no tabs and no button.
      await expect(board.getByTestId('print').getByRole('button')).toHaveText(/Imprimir \/ PDF/);
      await board.getByTestId('print').click();
      expect(await prints(board)).toBe(1);
      await board.emulateMedia({ media: 'print' });
      await expect(board.getByTestId('print-head')).toContainText('Junta Directiva');
      await expect(board.getByTestId('board-tiles')).toBeVisible();
      await expect(board.getByTestId('board-loans')).toBeVisible();
      await expect(board.locator('bba-tabs > nav')).toBeHidden();
      await board.emulateMedia({ media: 'screen' });

      // The log: its own tab, newest first; by subject (a loan's rows) and by flag (only the marked ones, ours among them).
      await board.getByTestId('tab-bitacora').click();
      await expect(board).toHaveURL(/vista=bitacora/);
      const rows = board.getByTestId('log-rows').locator('tbody tr');
      await expect(rows.first()).toBeVisible();
      await pick(board, board.getByTestId('subject-filter'), 'Préstamo');
      await expect(board).toHaveURL(/sujeto=ASSOCIATION_LOAN/);
      await expect(rows.first()).toBeVisible();
      await expect
        .poll(() => rows.evaluateAll((trs) => trs.every((tr) => tr.querySelectorAll('td')[1]?.textContent?.includes('Préstamo'))))
        .toBe(true);
      await pick(board, board.getByTestId('flag-filter'), 'Solo marcados');
      await expect(board).toHaveURL(/marca=si/);
      await expect(board.getByTestId('log-rows').locator('tr[data-event="association_loan.reject"]').first()).toBeVisible();
      await expect.poll(() => rows.evaluateAll((trs) => trs.every((tr) => tr.getAttribute('data-flagged') === 'true'))).toBe(true);
    });
  });

  test('TC-ASO-085-21 the reader sees the report and cannot change anything on it', async ({ browser }) => {
    await withPeople(browser, PEOPLE, async (people) => {
      await people.reader.goto('/asociacion/junta-directiva');
      await expect(people.reader.getByRole('heading', { name: 'Junta Directiva de la Asociación', level: 1 })).toBeVisible();
      await expect(people.reader.getByTestId('tile-requests')).toBeVisible();
      await expect(people.reader.getByRole('button', { name: /Aprobar|Rechazar|Firmar|Anular/ })).toHaveCount(0);
    });
  });
});
