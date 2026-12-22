import { type Locator, type Page, expect, test } from '@playwright/test';
import { CREDIT_PEOPLE, creditInApproval, creditInRelease, rejectCredit, withPeople } from './support/credit';
import { type LoanJson, loanById, receiveLoan, quoteFor, signRelease, typedDate, inDays, rejectRelease } from './support/loans';
import { createMember } from './support/association';
import { openMenuEntry } from './support/menu';
import { USERS } from './support/session';

// "Autorizaciones de crédito" (UC-ASO-055) and the decisions it opens: the credit's approval and rejection (UC-ASO-045, UC-ASO-046) and
// the release's signatures and rejection (UC-ASO-050, UC-ASO-051), on the real stack against the association (db/seeds/025, 200). The
// people of a credit are distinct (BR-ASO-017, BR-ASO-020): `operaciones3` quotes and files the signed pagaré, `analista3` analyses,
// `gerencia3` approves up to the Gerencia's limit (Q 50,000.00) and `junta3` above it, `presidencia3` and `tesoreriajd3` sign the release;
// `admin3` holds every code and is bound like anyone (BR-APR-002). Every spec registers its own members and loans (never deleted) and
// closes what it leaves open, so the list holds few rows; the list is read newest folio first so a spec's own rows are on its first page.

const BIG = 6_000_000;
const APPROVALS = '/asociacion/autorizaciones?orden=-folio';

const rowOf = (page: Page, folio: string): Locator => page.getByTestId('approvals').locator(`tr[data-folio="${folio}"]`);

async function openApprovals(page: Page, query = ''): Promise<void> {
  await page.goto(`${APPROVALS}${query ? `&${query}` : ''}`);
  await expect(page.getByRole('heading', { name: 'Autorizaciones de crédito', level: 1 })).toBeVisible();
  await expect(page.getByTestId('approvals')).toBeVisible();
}

test.describe('UC-ASO-055 Autorizaciones de crédito', () => {
  test("TC-ASO-055-11 the list says why a row is not the caller's", async ({ browser }) => {
    await withPeople(browser, { ...CREDIT_PEOPLE, admin: USERS.asoAdmin }, async (people) => {
      const open: LoanJson[] = [];
      try {
        // One under the limit, one above it (the Junta's), one the administrator created and one the administrator analysed.
        const small = await creditInApproval(people);
        const big = await creditInApproval(people, { amount: BIG });
        const adminMember = await createMember(people.operator, `Asociado e2e ${Date.now()}`);
        const createdByAdmin = await receiveLoan(people.analyst, await quoteFor(people.admin, adminMember));
        const analysedByAdmin = await receiveLoan(
          people.admin,
          await quoteFor(people.operator, await createMember(people.operator, `Asociado e2e ${Date.now()}b`))
        );
        open.push(small.loan, big.loan, createdByAdmin, analysedByAdmin);

        // The entry is in the menu of who holds a deciding code and opens the page.
        await openMenuEntry(people.gerencia, 'asoc-approvals');
        await expect(people.gerencia).toHaveURL(/\/asociacion\/autorizaciones/);
        // The Gerencia: takes the credit under the limit, sees the Junta's with its reason, and no release.
        await openApprovals(people.gerencia, 'tipo=CREDIT');
        await expect(rowOf(people.gerencia, small.loan.folio).getByTestId('decide-link')).toBeVisible();
        await expect(rowOf(people.gerencia, small.loan.folio).getByTestId('approval-stage')).toHaveText('Gerencia');
        const bigRow = rowOf(people.gerencia, big.loan.folio);
        await expect(bigRow.getByTestId('decide-link')).toHaveCount(0);
        await expect(bigRow.getByTestId('why')).toHaveAttribute('data-why', 'AUTHORITY');
        await expect(bigRow.getByTestId('approval-stage')).toHaveText('Junta');
        // The Junta takes both.
        await openApprovals(people.junta, 'tipo=CREDIT');
        await expect(rowOf(people.junta, big.loan.folio).getByTestId('decide-link')).toBeVisible();

        // The administrator holds every code and is barred like anyone: the creator as one of its authors, the analyst as the submitter.
        await openApprovals(people.admin, 'tipo=CREDIT');
        const created = rowOf(people.admin, createdByAdmin.folio);
        await expect(created.getByTestId('decide-link')).toHaveCount(0);
        await expect(created.getByTestId('why')).toHaveAttribute('data-why', 'EDITOR');
        await expect(created.getByTestId('why')).toContainText('Usted creó, cambió o aprobó este crédito');
        const analysed = rowOf(people.admin, analysedByAdmin.folio);
        await expect(analysed.getByTestId('decide-link')).toHaveCount(0);
        await expect(analysed.getByTestId('why')).toHaveAttribute('data-why', 'SUBMITTER');
        // "Solo las que puedo decidir" leaves the barred rows out.
        await people.admin.goto(`${APPROVALS}&tipo=CREDIT&decidir=si`);
        await expect(people.admin.getByTestId('approvals')).toBeVisible();
        await expect(rowOf(people.admin, createdByAdmin.folio)).toHaveCount(0);
        await expect(rowOf(people.admin, small.loan.folio).getByTestId('decide-link')).toBeVisible();
      } finally {
        for (const loan of open) await rejectCredit(people.junta, await loanById(people.junta, loan.id)).catch(() => undefined);
      }
    });
  });

  test('TC-ASO-055-12 a release shows its next signature and who signed', async ({ browser }) => {
    await withPeople(browser, CREDIT_PEOPLE, async (people) => {
      const { loan } = await creditInRelease(people);
      try {
        await openApprovals(people.presidency, 'tipo=RELEASE');
        const row = rowOf(people.presidency, loan.folio);
        await expect(row.getByTestId('approval-kind')).toHaveText('Liberación');
        await expect(row.getByTestId('approval-stage')).toHaveText('Primera firma');
        await expect(row.getByTestId('decide-link')).toBeVisible();
        // The credit rows are not the seat holder's: unfiltered, a caller with a seat code and no credit code is listed no credit.
        await openApprovals(people.presidency);
        await expect(people.presidency.getByTestId('approvals').locator('tr[data-kind="CREDIT"]')).toHaveCount(0);

        // After the first signature the signer is barred from the second; the other seat holder takes it.
        await signRelease(people.presidency, loan);
        await openApprovals(people.presidency, 'tipo=RELEASE');
        await expect(rowOf(people.presidency, loan.folio).getByTestId('why')).toHaveAttribute('data-why', 'VALIDATOR');
        await openApprovals(people.boardTreasury, 'tipo=RELEASE');
        const second = rowOf(people.boardTreasury, loan.folio);
        await expect(second.getByTestId('approval-stage')).toContainText('Segunda firma');
        await expect(second.getByTestId('approval-stage')).toContainText('Presidencia');
        await expect(second.getByTestId('decide-link')).toBeVisible();
      } finally {
        await rejectRelease(people.boardTreasury, await loanById(people.boardTreasury, loan.id), 'Cierre de prueba').catch(() => undefined);
      }
    });
  });
});

test.describe('UC-ASO-045 UC-ASO-046 The credit decision', () => {
  test('TC-ASO-045-18 the Gerencia approves on screen, confirming the date', async ({ browser }) => {
    await withPeople(browser, CREDIT_PEOPLE, async (people) => {
      const { loan } = await creditInApproval(people);
      const page = people.gerencia;
      await openApprovals(page, 'tipo=CREDIT');
      // The queue only opens the request: the decision is taken on its page (UX-35).
      await rowOf(page, loan.folio).getByTestId('decide-link').click();
      await page.getByTestId('approve-credit').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('approve-terms')).toBeVisible();
      // The planned date is read from the loan and prefilled: the approver confirms it.
      await expect(dialog.getByLabel('Fecha de desembolso')).toHaveValue(typedDate(loan.disbursedOn));

      // A date that is not the loan's is refused by the server and the dialog says so; nothing changes.
      await dialog.getByLabel('Fecha de desembolso').fill(typedDate(inDays(40)));
      await dialog.getByLabel('Fecha de desembolso').blur();
      await dialog.getByTestId('save-approve').click();
      await expect(dialog.getByTestId('approve-error')).toContainText('Las condiciones ya no son las cotizadas');
      expect((await loanById(page, loan.id)).status).toBe('EN_APROBACION');

      // One place alone is refused before it is sent.
      await dialog.getByLabel('Fecha de desembolso').fill(typedDate(loan.disbursedOn));
      await dialog.getByLabel('Fecha de desembolso').blur();
      await dialog.getByLabel('Lugar de emisión del pagaré').fill('Ciudad de Guatemala');
      await dialog.getByTestId('save-approve').click();
      await expect(dialog.getByTestId('approve-payment-place')).toContainText('Este campo es obligatorio');

      await dialog.getByLabel('Lugar de pago del pagaré').fill('Oficina de la Asociación');
      await dialog.getByTestId('save-approve').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('loan-status')).toHaveText('Aprobado');
      // "Volver" returns to the queue the request was opened from, where the credit is no longer waiting.
      await page.getByTestId('page-back').click();
      await expect(page.getByRole('heading', { name: 'Autorizaciones de crédito', level: 1 })).toBeVisible();
      const approved = await loanById(page, loan.id);
      expect(approved.status).toBe('APROBADO');
      expect(approved.contractNumber).toMatch(/^CT-\d{4}-\d{6}$/);
      // The places were given, so the pagaré was issued with the approval.
      expect(approved.promissory?.number).toMatch(/^PG-\d{4}-\d{6}$/);
    });
  });

  test("TC-ASO-045-19 the Junta decides above the limit and the loan page offers the decision to who holds the route's code", async ({
    browser
  }) => {
    await withPeople(browser, CREDIT_PEOPLE, async (people) => {
      const { loan } = await creditInApproval(people, { amount: BIG });
      // The loan's page: the Gerencia holds `association_credit.approve` only, which the Junta's route does not take.
      await people.gerencia.goto(`/asociacion/solicitudes/${loan.id}`);
      await expect(people.gerencia.getByTestId('loan-route')).toContainText('Decide la Junta');
      await expect(people.gerencia.getByTestId('approve-credit')).toHaveCount(0);
      // The Junta approves from the page itself, with the date confirmed.
      await people.junta.goto(`/asociacion/solicitudes/${loan.id}`);
      await people.junta.getByTestId('approve-credit').click();
      const dialog = people.junta.getByRole('dialog');
      await expect(dialog.getByLabel('Fecha de desembolso')).toHaveValue(typedDate(loan.disbursedOn));
      await dialog.getByTestId('save-approve').click();
      await expect(dialog).toHaveCount(0);
      await expect(people.junta.getByTestId('loan-status')).toHaveText('Aprobado');
      expect((await loanById(people.junta, loan.id)).approvalRoute).toBe('JUNTA');
    });
  });

  test('TC-ASO-046-07 a credit is rejected on screen with its reason', async ({ browser }) => {
    await withPeople(browser, CREDIT_PEOPLE, async (people) => {
      const { loan } = await creditInApproval(people);
      const page = people.gerencia;
      await openApprovals(page, 'tipo=CREDIT');
      await rowOf(page, loan.folio).getByTestId('decide-link').click();
      await page.getByTestId('reject-credit').click();
      const dialog = page.getByRole('dialog');
      // The reason is required and says so; the button stays enabled and asks for it on submit (UX-1).
      await expect(dialog.getByRole('button', { name: 'Rechazar' })).toBeEnabled();
      await expect(dialog).toContainText('Obligatorio: queda en la bitácora');
      await dialog.getByLabel('Motivo del rechazo').fill('Capacidad de pago insuficiente');
      await dialog.getByRole('button', { name: 'Rechazar' }).click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('loan-status')).toHaveText('Rechazado');
      const rejected = await loanById(page, loan.id);
      expect(rejected.status).toBe('RECHAZADO');
      expect(rejected.rejectionReason).toBe('Capacidad de pago insuficiente');
    });
  });
});

test.describe('UC-ASO-050 UC-ASO-051 The release', () => {
  test('TC-ASO-050-14 one person signs once; a second person completes the release', async ({ browser }) => {
    await withPeople(browser, { ...CREDIT_PEOPLE, admin: USERS.asoAdmin }, async (people) => {
      const { loan } = await creditInRelease(people);
      const admin = people.admin;
      // The administrator holds all three seat codes: it signs as Presidencia from the loan's page...
      await admin.goto(`/asociacion/solicitudes/${loan.id}`);
      await admin.getByTestId('sign-release').click();
      let dialog = admin.getByRole('dialog');
      await expect(dialog.getByTestId('sign-seat')).toContainText('Presidencia');
      await dialog.getByTestId('save-sign').click();
      await expect(dialog).toHaveCount(0);
      await expect(admin.getByTestId('signatures')).toContainText('Presidencia');
      expect((await loanById(admin, loan.id)).signatures?.map((signature) => signature.seat)).toEqual(['PRESIDENCIA']);

      // ...and is refused as Tesorería: two people, not two seats (BR-ASO-020, BR-APR-002). The refusal is shown and nothing changes.
      await admin.getByTestId('sign-release').click();
      dialog = admin.getByRole('dialog');
      await dialog.getByTestId('sign-seat').getByRole('combobox').click();
      await admin.getByRole('option', { name: 'Tesorería de la Junta', exact: true }).click();
      await dialog.getByTestId('save-sign').click();
      await expect(dialog.getByTestId('sign-error')).toContainText('Segregación de funciones');
      await dialog.getByRole('button', { name: 'Cancelar' }).click();
      expect((await loanById(admin, loan.id)).status).toBe('EN_LIBERACION');

      // The list shows the administrator why, and the Board's Tesorería takes the second signature from there.
      await openApprovals(admin, 'tipo=RELEASE');
      await expect(rowOf(admin, loan.folio).getByTestId('why')).toHaveAttribute('data-why', 'VALIDATOR');
      const treasury = people.boardTreasury;
      await openApprovals(treasury, 'tipo=RELEASE');
      await expect(rowOf(treasury, loan.folio).getByTestId('approval-stage')).toContainText('Segunda firma');
      await rowOf(treasury, loan.folio).getByTestId('decide-link').click();
      await treasury.getByTestId('sign-release').click();
      await treasury.getByRole('dialog').getByTestId('save-sign').click();
      await expect(treasury.getByRole('dialog')).toHaveCount(0);
      await expect(treasury.getByTestId('signatures')).toContainText('Tesorería');
      const authorised = await loanById(treasury, loan.id);
      expect(authorised.status).toBe('AUTORIZADO');
      expect(authorised.loanNumber).toMatch(/^PR-\d{4}-\d{6}$/);
      expect(authorised.orderNumber).toMatch(/^SD-\d{4}-\d{6}$/);
      expect(authorised.signatures).toHaveLength(2);
    });
  });

  test('TC-ASO-051-07 a seat holder rejects the release with a reason, from the list', async ({ browser }) => {
    await withPeople(browser, CREDIT_PEOPLE, async (people) => {
      const { loan } = await creditInRelease(people);
      const page = people.presidency;
      await openApprovals(page, 'tipo=RELEASE');
      await rowOf(page, loan.folio).getByTestId('decide-link').click();
      await page.getByTestId('reject-release').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Motivo del rechazo').fill('El pagaré no coincide con el contrato');
      await dialog.getByRole('button', { name: 'Rechazar' }).click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('loan-status')).toHaveText('Rechazado');
      const rejected = await loanById(page, loan.id);
      expect(rejected.status).toBe('RECHAZADO');
      expect(rejected.rejectionReason).toBe('El pagaré no coincide con el contrato');
      // The loan's page ends the story: no decision of an earlier stage is offered.
      await page.goto(`/asociacion/solicitudes/${loan.id}`);
      await expect(page.getByTestId('loan-status')).toHaveText('Rechazado');
      await expect(page.getByTestId('sign-release')).toHaveCount(0);
    });
  });
});
