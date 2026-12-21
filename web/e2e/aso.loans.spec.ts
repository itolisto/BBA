import { readFileSync } from 'node:fs';
import { type Browser, type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { createMember, moneyText } from './support/association';
import {
  type LoanJson,
  approveLoan,
  discardQuote,
  fileSignedPromissory,
  inDays,
  issuePromissory,
  loanById,
  quoteFor,
  receiveLoan,
  rejectRelease,
  sha256,
  signRelease,
  tinyPdf,
  typedDate
} from './support/loans';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { sheetCells } from './support/xlsx-read';

// "Solicitudes y cobros" (UC-ASO-040..044, 047..049, 057, 058; db/seeds/200_demo_association.sql: the Gerencia's limit is Q 50,000.00 and
// the agreements are dated 2026-01-01, so any planned date from today on takes them). A loan is never deleted: every spec registers its
// own members and quotes and leaves them, so no count another association spec reads moves; a list is read through the member the
// spec made or compared with what the API answers for the same filter. The people of a credit are distinct (BR-ASO-017, BR-ASO-020):
// `operaciones3` quotes and files the signed pagaré, `analista3` analyses, `gerencia3` approves up to the limit and `junta3` above it,
// `presidencia3` and `tesoreriajd3` sign the release. The decision and the signatures are the approvals page's (a later part): here
// they are made through the API, and the specs assert what the loan's page then shows.

const BIG = 6_000_000;

async function pick(page: Page, field: Locator, option: string): Promise<void> {
  await field.getByRole('combobox').click();
  await page.getByRole('option', { name: option, exact: true }).click();
}

/** Stands in for the browser's print dialog, so a spec counts the prints (as the simulator's spec does). */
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

interface Seats {
  operator: Page;
  analyst: Page;
  gerencia: Page;
  junta: Page;
  presidency: Page;
  boardTreasury: Page;
}

/** One signed-in page per person of a credit, closed together. */
async function withSeats(browser: Browser, operator: Page, run: (seats: Seats) => Promise<void>): Promise<void> {
  const pages: Page[] = [];
  const open = async (email: string) => {
    const page = await personPage(browser, email);
    pages.push(page);
    return page;
  };
  try {
    await run({
      operator,
      analyst: await open(USERS.asoAnalyst),
      gerencia: await open(USERS.asoManager),
      junta: await open(USERS.asoBoard),
      presidency: await open(USERS.asoPresidency),
      boardTreasury: await open(USERS.asoBoardTreasury)
    });
  } finally {
    for (const page of pages) await page.context().close();
  }
}

/** A loan `EN_APROBACION`: quoted by the operator, analysed by the analyst. */
async function inApproval(seats: Seats, amount = 1_000_000): Promise<{ loan: LoanJson; name: string }> {
  const name = `Asociado e2e ${Date.now()}${Math.floor(Math.random() * 90 + 10)}`;
  const member = await createMember(seats.operator, name);
  const quote = await quoteFor(seats.operator, member, { amount });
  return { loan: await receiveLoan(seats.analyst, quote), name };
}

/** A loan `APROBADO` (the pagaré not issued unless [places]). */
async function approved(seats: Seats, amount = 1_000_000, places = false): Promise<{ loan: LoanJson; name: string }> {
  const { loan, name } = await inApproval(seats, amount);
  return { loan: await approveLoan(amount > 5_000_000 ? seats.junta : seats.gerencia, loan, places), name };
}

/** A loan `EN_LIBERACION`: approved, its pagaré issued and the signed one filed by the operator. */
async function inRelease(seats: Seats, bytes = tinyPdf()): Promise<{ loan: LoanJson; name: string; bytes: Buffer }> {
  const { loan, name } = await approved(seats, 1_000_000, true);
  return { loan: await fileSignedPromissory(seats.operator, loan, bytes), name, bytes };
}

const detail = (page: Page, loan: LoanJson) => page.goto(`/asociacion/solicitudes/${loan.id}`);

/** The plan on screen equals the plan the API answers for the loan, instalment by instalment. */
async function expectPlan(page: Page, loan: LoanJson): Promise<void> {
  const plan = (await loanById(page, loan.id)).plan!;
  const rows = page.getByTestId('plan').locator('tbody tr');
  await expect(rows).toHaveCount(plan.instalments.length);
  for (const item of plan.instalments) {
    await expect(page.getByTestId('plan').locator(`tbody tr[data-number="${item.number}"]`).getByTestId('plan-payment')).toHaveText(
      `Q ${moneyText(item.payment)}`
    );
  }
  await expect(page.getByTestId('total-payments')).toHaveText(`Q ${moneyText(plan.totals.payments)}`);
  await expect(page.getByTestId('total-capital')).toHaveText(`Q ${moneyText(plan.totals.capital)}`);
}

test.describe('UC-ASO-040 Save a quote from the simulator', () => {
  test('TC-ASO-040-11 "Guardar como solicitud" on the simulator', async ({ page, browser }) => {
    await signIn(page, USERS.asoOperations);
    const name = `Asociado e2e ${Date.now()}`;
    const member = await createMember(page, name);
    await openMenuEntry(page, 'asoc-simulator');
    await expect(page.getByRole('heading', { name: 'Simulador de préstamos', level: 1 })).toBeVisible();

    // Nothing to save before a plan is on screen.
    await expect(page.getByTestId('save-as-request').getByRole('button')).toBeDisabled();
    await page.getByTestId('sim-amount').locator('input').fill('10,000.00');
    await page.getByLabel('Fecha de desembolso').fill(typedDate(inDays(30)));
    await page.getByLabel('Fecha de desembolso').blur();
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('plan').locator('tbody tr')).toHaveCount(24);
    await expect(page.getByTestId('save-as-request').getByRole('button')).toBeEnabled();

    await page.getByTestId('save-as-request').click();
    const dialog = page.getByRole('dialog');
    // A purpose is required: the form refuses an empty one before sending.
    await dialog.getByTestId('save-quote').click();
    await expect(dialog.getByText('Este campo es obligatorio.').first()).toBeVisible();
    await dialog.getByRole('combobox', { name: 'Asociado' }).fill(name);
    await page.getByRole('option', { name }).click();
    await dialog.getByLabel('Destino del crédito').fill('Compra de prueba');
    await dialog.getByTestId('save-quote').click();

    // The loan's page opens: a quote with its folio, the simulated terms and the plan the server computes from them.
    await expect(page).toHaveURL(/\/asociacion\/solicitudes\/[0-9a-f-]{36}$/);
    await expect(page.getByRole('heading', { level: 1, name: /^SC-\d{4}-\d{6}$/ })).toBeVisible();
    await expect(page.getByTestId('loan-status')).toHaveText('Cotización');
    await expect(page.getByTestId('terms')).toContainText('Q 10,000.00');
    await expect(page.getByTestId('terms')).toContainText('14.50 %');
    await expect(page.getByTestId('terms')).toContainText('Compra de prueba');
    await expect(page.getByTestId('terms')).toContainText(member.number);
    const id = page.url().split('/').pop()!;
    await expectPlan(page, { id } as LoanJson);
    await expect(page.getByTestId('plan-source')).toContainText('calculado');
    await expect(page.getByTestId('history').locator('tbody tr[data-event="association_loan.quote"]')).toHaveCount(1);

    // Whoever may not create a request sees the simulator without the action (the server refuses it as well).
    const reader = await personPage(browser, USERS.asoManager);
    try {
      await reader.goto('/asociacion/simulador');
      await expect(reader.getByRole('heading', { name: 'Simulador de préstamos', level: 1 })).toBeVisible();
      await expect(reader.getByTestId('save-as-request')).toHaveCount(0);
    } finally {
      await reader.context().close();
    }
  });
});

test.describe('UC-ASO-042 "Solicitudes y cobros"', () => {
  test('TC-ASO-042-05 The list, its order and its filters', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const stamp = Date.now();
    const a = await createMember(page, `Asociado e2e A${stamp}`);
    const b = await createMember(page, `Asociado e2e B${stamp}`);
    const quoteA = await quoteFor(page, a, { product: 'EXTRAFINANCIAMIENTO', termMonths: 6 });
    const quoteB = await quoteFor(page, b);
    const discarded = await discardQuote(page, quoteB);

    await openMenuEntry(page, 'asoc-loans');
    await expect(page.getByRole('heading', { name: 'Solicitudes y cobros', level: 1 })).toBeVisible();
    await expect(page.getByTestId('new-request')).toBeVisible();

    // The newest folio first: the folios on screen descend and the newest two are this spec's.
    const folios = page.getByTestId('request-link');
    await expect(folios.first()).toBeVisible();
    const shown = await folios.allTextContents();
    expect(shown).toEqual([...shown].sort().reverse());
    expect(shown.slice(0, 2)).toEqual([discarded.folio, quoteA.folio].sort().reverse());

    // By member: only that member's request, with its number and status, and the count the API gives.
    await page.getByTestId('member-filter').getByRole('combobox').fill(a.name);
    await page.getByRole('option', { name: a.name }).click();
    await expect(page).toHaveURL(new RegExp(`socio=${a.id}`));
    const rows = page.getByTestId('requests').locator('tbody tr');
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toHaveAttribute('data-folio', quoteA.folio);
    await expect(rows.first().getByTestId('request-member')).toContainText(a.name);
    await expect(rows.first().getByTestId('request-product')).toHaveText('Extrafinanciamiento');
    await expect(rows.first().getByTestId('request-status')).toHaveText('Cotización');
    await expect(rows.first().getByTestId('request-amount')).toHaveText('Q 10,000.00');
    await expect(page.getByTestId('request-count')).toContainText('Solicitudes con estos filtros: 1');

    // By status and by product: the other filters AND with the member; a combination with no row says so.
    await pick(page, page.getByTestId('status-filter'), 'Descartado');
    await expect(page).toHaveURL(/estado=DESCARTADO/);
    await expect(page.getByTestId('requests')).toHaveCount(0);
    await page.getByTestId('member-filter').getByRole('combobox').fill(b.name);
    await page.getByRole('option', { name: b.name }).click();
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toHaveAttribute('data-folio', discarded.folio);
    await expect(rows.first().getByTestId('request-status')).toHaveText('Descartado');

    // The product filter alone: every row is that product and the total is the API's.
    await page.goto('/asociacion/solicitudes');
    await pick(page, page.getByTestId('product-filter'), 'Extrafinanciamiento');
    await expect(page).toHaveURL(/producto=EXTRAFINANCIAMIENTO/);
    const answer = await page.request.get('/api/v1/association/loans?product=EXTRAFINANCIAMIENTO&size=1');
    const total = ((await answer.json()) as { page: { total: number } }).page.total;
    await expect(page.getByTestId('request-count')).toContainText(`Solicitudes con estos filtros: ${total.toLocaleString('en-US')}`);
    for (const product of await page.getByTestId('request-product').allTextContents()) expect(product).toBe('Extrafinanciamiento');

    // A row opens the loan.
    await page.goto(`/asociacion/solicitudes?socio=${a.id}`);
    await page.getByTestId('request-link').click();
    await expect(page).toHaveURL(new RegExp(`/asociacion/solicitudes/${quoteA.id}$`));
    await expect(page.getByRole('heading', { level: 1, name: quoteA.folio })).toBeVisible();
  });
});

test.describe('UC-ASO-041 and UC-ASO-058 Change and discard a quote', () => {
  test('TC-ASO-041-08 Change the terms and discard the quote on screen', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`);
    const loan = await quoteFor(page, member);
    await detail(page, loan);
    await expect(page.getByTestId('loan-status')).toHaveText('Cotización');
    await expect(page.getByTestId('total-capital')).toHaveText('Q 10,000.00');

    // The terms change in a dialog: the amount, then the plan is computed again; the folio stays.
    await page.getByTestId('edit-terms').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByTestId('terms-amount').locator('input').fill('20,000.00');
    await dialog.getByTestId('save-terms').click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByTestId('terms')).toContainText('Q 20,000.00');
    await expect(page.getByTestId('total-capital')).toHaveText('Q 20,000.00');
    await expect(page.getByRole('heading', { level: 1, name: loan.folio })).toBeVisible();
    await expectPlan(page, loan);
    await expect(page.getByTestId('history').locator('tbody tr[data-event="association_loan.update"]')).toHaveCount(1);

    // A refusal of the server shows in the dialog and nothing changes: a term out of the product's range.
    await page.getByTestId('edit-terms').click();
    await dialog.getByTestId('terms-term').locator('input').fill('61');
    await dialog.getByTestId('save-terms').click();
    await expect(dialog.getByTestId('terms-error')).toContainText('plazo');
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByTestId('terms')).toContainText('24 meses');

    // Another person changed the quote after this page read it: the save is refused as stale (`412`), the page reloads what is
    // stored and says to review.
    const stale = await loanById(page, loan.id);
    const other = await page.request.patch(`/api/v1/association/loans/${loan.id}`, {
      headers: await headers(page, { 'If-Match': `"${stale.version}"` }),
      data: { purpose: 'Cambiado por otra persona' }
    });
    expect(other.status()).toBe(200);
    await page.getByTestId('edit-terms').click();
    await dialog.getByTestId('terms-amount').locator('input').fill('20,500.00');
    await dialog.getByTestId('save-terms').click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByTestId('loan-conflict')).toBeVisible();
    await expect(page.getByTestId('terms')).toContainText('Cambiado por otra persona');
    await expect(page.getByTestId('terms')).toContainText('Q 20,000.00');

    // Discard: a confirmation, then the quote is read-only and keeps its folio.
    await page.getByTestId('discard').click();
    const confirm = page.getByRole('dialog');
    await expect(confirm).toContainText(`¿Descartar la cotización ${loan.folio}?`);
    await confirm.getByRole('button', { name: 'Descartar' }).click();
    await expect(confirm).toHaveCount(0);
    await expect(page.getByTestId('loan-status')).toHaveText('Descartado');
    await expect(page.getByRole('heading', { level: 1, name: loan.folio })).toBeVisible();
    await expect(page.getByTestId('edit-terms')).toHaveCount(0);
    await expect(page.getByTestId('discard')).toHaveCount(0);
    await expect(page.getByTestId('receive')).toHaveCount(0);
    expect((await loanById(page, loan.id)).status).toBe('DESCARTADO');
  });
});

test.describe('UC-ASO-044 Receive the signed request and record the analysis', () => {
  test('TC-ASO-044-17 The analysis by another person, and the creator refused', async ({ page, browser }) => {
    await signIn(page, USERS.asoOperations);
    await withSeats(browser, page, async (seats) => {
      const member = await createMember(page, `Asociado e2e ${Date.now()}`);
      const loan = await quoteFor(page, member);
      const reference = `SOL-${Date.now()}`;

      // The creator holds the analyst's permission and is refused: the screen shows the error and the quote stays a quote.
      await detail(page, loan);
      await page.getByTestId('receive').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('save-receive').click();
      await expect(dialog.getByText('Este campo es obligatorio.').first()).toBeVisible();
      await dialog.getByLabel('Referencia de la solicitud firmada').fill(reference);
      await dialog.getByLabel('Dictamen y referencia del análisis').fill('Capacidad de pago suficiente');
      await dialog.getByTestId('save-receive').click();
      await expect(dialog.getByTestId('receive-error')).toContainText('Segregación de funciones');
      await dialog.getByRole('button', { name: 'Cancelar' }).click();
      expect((await loanById(page, loan.id)).status).toBe('COTIZACION');

      // The analyst is another person: a favourable analysis sends the credit to its approval, by the Gerencia's route.
      await detail(seats.analyst, loan);
      await seats.analyst.getByTestId('receive').click();
      const analysis = seats.analyst.getByRole('dialog');
      await analysis.getByLabel('Referencia de la solicitud firmada').fill(reference);
      await analysis.getByLabel('Dictamen y referencia del análisis').fill('Capacidad de pago suficiente');
      await analysis.getByTestId('save-receive').click();
      await expect(analysis).toHaveCount(0);
      await expect(seats.analyst.getByTestId('loan-status')).toHaveText('En aprobación');
      await expect(seats.analyst.getByTestId('loan-route')).toContainText('Decide la Gerencia');
      await expect(seats.analyst.getByTestId('numbers')).toContainText(reference);
      await expect(seats.analyst.getByTestId('credit')).toContainText('Favorable');
      await expect(seats.analyst.getByTestId('edit-terms')).toHaveCount(0);

      // The same reference on another request is refused.
      const other = await quoteFor(page, member);
      await detail(seats.analyst, other);
      await seats.analyst.getByTestId('receive').click();
      const duplicate = seats.analyst.getByRole('dialog');
      await duplicate.getByLabel('Referencia de la solicitud firmada').fill(reference);
      await duplicate.getByLabel('Dictamen y referencia del análisis').fill('Otro análisis');
      await duplicate.getByTestId('save-receive').click();
      await expect(duplicate.getByTestId('receive-error')).toContainText('Otra solicitud ya usa esa referencia');

      // An unfavourable analysis closes the request: it is rejected with no approval.
      await pick(seats.analyst, duplicate.getByTestId('receive-result'), 'No favorable · cerrar');
      await duplicate.getByLabel('Referencia de la solicitud firmada').fill(`${reference}-N`);
      await duplicate.getByTestId('save-receive').click();
      await expect(duplicate).toHaveCount(0);
      await expect(seats.analyst.getByTestId('loan-status')).toHaveText('Rechazado');
      await expect(seats.analyst.getByTestId('progress').locator('li[data-step="1"]')).toHaveAttribute('data-state', 'rejected');
      await expect(seats.analyst.getByTestId('credit')).toContainText('No favorable');
    });
  });
});

test.describe('UC-ASO-043 The loan by stage', () => {
  test('TC-ASO-043-09 In approval: who decides, and what a reader sees', async ({ page, browser }) => {
    await signIn(page, USERS.asoOperations);
    await withSeats(browser, page, async (seats) => {
      const small = await inApproval(seats);
      await detail(page, small.loan);
      await expect(page.getByTestId('loan-status')).toHaveText('En aprobación');
      await expect(page.getByTestId('stage-text')).toContainText('Autorizaciones de crédito');
      await expect(page.getByTestId('loan-route')).toContainText('Decide la Gerencia');
      await expect(page.getByTestId('print-solicitud')).toBeVisible();
      await expect(page.getByTestId('print-contrato')).toHaveCount(0);
      await expect(page.getByTestId('progress').locator('li[data-step="2"]')).toHaveAttribute('data-state', 'current');
      await expect(page.getByTestId('credit')).toContainText('Favorable');
      await expect(page.getByTestId('credit')).toContainText('Análisis de prueba');
      await expect(page.getByTestId('credit-round')).toContainText('Dictamen enviado a aprobación');

      // Above the Gerencia's limit the Junta decides.
      const big = await inApproval(seats, BIG);
      await detail(page, big.loan);
      await expect(page.getByTestId('loan-route')).toContainText('Decide la Junta');

      // The accountant only reads: no action of a stage, the plan and its download.
      const reader = await personPage(browser, USERS.asoAccountant);
      try {
        await detail(reader, small.loan);
        await expect(reader.getByTestId('loan-status')).toHaveText('En aprobación');
        for (const action of ['edit-terms', 'receive', 'discard', 'issue-promissory', 'file-signed'])
          await expect(reader.getByTestId(action)).toHaveCount(0);
        await expect(reader.getByTestId('download-plan')).toBeVisible();
        await expect(reader.getByTestId('print-solicitud')).toBeVisible();
        // Approved: the operator's actions of that stage are still not the reader's.
        const decided = await approveLoan(seats.gerencia, small.loan);
        await detail(reader, decided);
        await expect(reader.getByTestId('loan-status')).toHaveText('Aprobado');
        await expect(reader.getByTestId('issue-promissory')).toHaveCount(0);
        await expect(reader.getByTestId('plan-source')).toContainText('guardado');
      } finally {
        await reader.context().close();
      }
    });
  });

  test('TC-ASO-043-10 Approved: the pagaré is issued, then the signed one is filed, on screen', async ({ page, browser }) => {
    await signIn(page, USERS.asoOperations);
    await withSeats(browser, page, async (seats) => {
      const { loan } = await approved(seats);
      await detail(page, loan);
      await expect(page.getByTestId('loan-status')).toHaveText('Aprobado');
      await expect(page.getByTestId('numbers')).toContainText('CT-');
      await expect(page.getByTestId('plan-source')).toContainText('guardado');
      await expect(page.getByTestId('print-contrato')).toBeVisible();
      await expect(page.getByTestId('print-pagare')).toHaveCount(0);
      await expect(page.getByTestId('file-signed')).toHaveCount(0);

      // Issue the pagaré (UC-ASO-047): the two places, then its number, once.
      await page.getByTestId('issue-promissory').click();
      const issue = page.getByRole('dialog');
      await issue.getByTestId('save-issue').click();
      await expect(issue.getByText('Este campo es obligatorio.').first()).toBeVisible();
      await issue.getByLabel('Lugar de emisión').fill('Ciudad de Guatemala');
      await issue.getByLabel('Lugar de pago').fill('Oficina de la Asociación');
      await issue.getByTestId('save-issue').click();
      await expect(issue).toHaveCount(0);
      await expect(page.getByTestId('numbers')).toContainText('PG-');
      await expect(page.getByTestId('issue-promissory')).toHaveCount(0);
      await expect(page.getByTestId('print-pagare')).toBeVisible();
      await expect(page.getByTestId('file-signed')).toBeVisible();
      expect((await loanById(page, loan.id)).promissory).not.toBeNull();

      // File the signed pagaré (UC-ASO-059 asks, the browser sends the file to the store, UC-ASO-049 confirms).
      await page.getByTestId('file-signed').click();
      const filing = page.getByRole('dialog');
      await filing.getByTestId('save-signed').click();
      await expect(filing.getByTestId('signed-error')).toContainText('Elija el archivo');
      // A file of another type is refused before anything is sent.
      await filing
        .getByTestId('signed-file')
        .locator('input[type=file]')
        .setInputFiles({
          name: 'pagare.txt',
          mimeType: 'text/plain',
          buffer: Buffer.from('no es un pagaré')
        });
      await expect(filing.getByTestId('signed-file')).toContainText('Ese tipo de archivo no se puede usar aquí.');
      const bytes = tinyPdf();
      expect(bytes.subarray(0, 5).toString()).toBe('%PDF-');
      await filing.getByTestId('signed-file').locator('input[type=file]').setInputFiles({
        name: 'pagare-firmado.pdf',
        mimeType: 'application/pdf',
        buffer: bytes
      });
      // The contract's reference must not be the request's: the server refuses it and the form keeps the upload.
      const request = (await loanById(page, loan.id)) as LoanJson & { requestReference: string };
      await filing.getByTestId('signed-reference').locator('input').fill(request.requestReference);
      await filing.getByTestId('save-signed').click();
      await expect(filing.getByTestId('signed-error')).toContainText('referencia del contrato firmado');
      await filing.getByTestId('signed-reference').locator('input').fill(`FIRMA-${Date.now()}`);
      await filing.getByTestId('save-signed').click();
      await expect(filing).toHaveCount(0);

      // The loan is in its release: the signed file is linked (its bytes are the ones sent) and the two signatures wait.
      await expect(page.getByTestId('loan-status')).toHaveText('En liberación');
      await expect(page.getByTestId('file-signed')).toHaveCount(0);
      await expect(page.getByTestId('signed-promissory')).toContainText(sha256(bytes));
      const link = await page.getByTestId('signed-link').getAttribute('href');
      expect(link).toBeTruthy();
      const served = Buffer.from(await (await fetch(link!)).arrayBuffer());
      expect(served.subarray(0, 5).toString()).toBe('%PDF-');
      expect(sha256(served)).toBe(sha256(bytes));
      await expect(page.getByTestId('release-status')).toContainText('Esperando las firmas');
      await expect(page.getByTestId('signatures').locator('li[data-state="current"]')).toHaveCount(1);
      await expect(page.getByTestId('signatures').locator('li[data-state="done"]')).toHaveCount(0);
      await expect(page.getByTestId('history').locator('tbody tr[data-event="association_loan.promissory_upload"]')).toHaveCount(1);
    });
  });

  test('TC-ASO-043-11 In release, authorised and rejected at the release', async ({ page, browser }) => {
    await signIn(page, USERS.asoOperations);
    await withSeats(browser, page, async (seats) => {
      // Authorised: the first signature shows its seat, the second authorises with the loan and the order numbers.
      const { loan } = await inRelease(seats);
      await signRelease(seats.presidency, loan);
      await detail(page, loan);
      await expect(page.getByTestId('loan-status')).toHaveText('En liberación');
      await expect(page.getByTestId('signatures').locator('li[data-state="done"]')).toHaveCount(1);
      await expect(page.getByTestId('signatures')).toContainText('Presidencia');
      await expect(page.getByTestId('numbers')).not.toContainText('PR-');
      await signRelease(seats.boardTreasury, await loanById(page, loan.id));
      await detail(page, loan);
      await expect(page.getByTestId('loan-status')).toHaveText('Autorizado');
      await expect(page.getByTestId('signatures').locator('li[data-state="done"]')).toHaveCount(2);
      await expect(page.getByTestId('signatures')).toContainText('Tesorería de la Junta');
      await expect(page.getByTestId('numbers')).toContainText('PR-');
      await expect(page.getByTestId('numbers')).toContainText('SD-');
      await expect(page.getByTestId('release-status')).toContainText('Liberación autorizada');
      await expect(page.getByTestId('disbursement-pending')).toBeVisible();
      await expect(page.getByTestId('progress').locator('li[data-step="4"]')).toHaveAttribute('data-state', 'current');
      for (const action of ['edit-terms', 'receive', 'discard', 'issue-promissory', 'file-signed'])
        await expect(page.getByTestId(action)).toHaveCount(0);

      // Rejected at the release: the reason, the plan and the signed pagaré stay as history.
      const second = await inRelease(seats);
      const reason = `Motivo de prueba ${Date.now()}`;
      await rejectRelease(seats.presidency, second.loan, reason);
      await detail(page, second.loan);
      await expect(page.getByTestId('loan-status')).toHaveText('Rechazado');
      await expect(page.getByTestId('rejection-reason')).toContainText(reason);
      await expect(page.getByTestId('release-status')).toContainText('Liberación rechazada');
      await expect(page.getByTestId('signed-link')).toBeVisible();
      await expect(page.getByTestId('plan-source')).toContainText('guardado');
      // Its documents are no longer printed: the request, the contract and the pagaré are of a loan that goes ahead (UC-ASO-048).
      await expect(page.getByTestId('print-contrato')).toHaveCount(0);
      await expect(page.getByTestId('print-solicitud')).toHaveCount(0);
      await expect(page.getByTestId('progress').locator('li[data-step="3"]')).toHaveAttribute('data-state', 'rejected');
    });
  });
});

test.describe('UC-ASO-048 The printed documents', () => {
  test('TC-ASO-048-06 The request, the contract and the pagaré print from the data of the API', async ({ page, browser }) => {
    await signIn(page, USERS.asoOperations);
    await withSeats(browser, page, async (seats) => {
      const { loan, name } = await inRelease(seats);
      const api = async (kind: string) =>
        (await (await page.request.get(`/api/v1/association/loans/${loan.id}/documents/${kind}`)).json()) as {
          termsHash: string;
          association: string;
          contractNumber: string;
          promissoryNumber: string;
          plan: { instalments: unknown[] };
        };
      await stubPrint(page);
      await detail(page, loan);

      // The contract: its number, the parties, the approved terms, the plan and the hash the API computed.
      await page.getByTestId('print-contrato').click();
      await expect(page).toHaveURL(new RegExp(`/documento/contrato$`));
      await expect(page.getByRole('heading', { name: 'Contrato de préstamo', level: 1 })).toBeVisible();
      const contract = await api('CONTRATO');
      const paper = page.getByTestId('document');
      await expect(paper).toHaveAttribute('data-kind', 'CONTRATO');
      await expect(page.getByTestId('document-notice')).toContainText('Modelo de prueba · pendiente de revisión legal');
      await expect(page.getByTestId('document-numbers')).toContainText(contract.contractNumber);
      await expect(page.getByTestId('document-text')).toContainText(name);
      await expect(page.getByTestId('document-text')).toContainText(contract.association);
      await expect(page.getByTestId('document-text')).toContainText('Q 10,000.00');
      await expect(page.getByTestId('document-hash')).toContainText(contract.termsHash);
      await expect(page.getByTestId('document-plan').locator('tbody tr')).toHaveCount(contract.plan.instalments.length);
      await page.getByTestId('print').click();
      expect(await prints(page)).toBe(1);

      // The pagaré: the same hash, its number and places, and V338's promissory clause with its annex.
      await detail(page, loan);
      await page.getByTestId('print-pagare').click();
      await expect(page).toHaveURL(new RegExp(`/documento/pagare$`));
      const promissory = await api('PAGARE');
      expect(promissory.termsHash).toBe(contract.termsHash);
      await expect(page.getByTestId('document-hash')).toContainText(contract.termsHash);
      await expect(page.getByTestId('document-numbers')).toContainText(promissory.promissoryNumber);
      await expect(page.getByTestId('document-text')).toContainText('prometo pagar incondicionalmente');
      await expect(page.getByTestId('document-text')).toContainText(name);
      await expect(page.getByTestId('document-text')).toContainText('Oficina de la Asociación');
      await expect(page.getByTestId('document-stats')).toContainText('Q 10,000.00');
      await expect(page.getByTestId('document-annexed')).toBeVisible();
      await expect(page.getByTestId('document-plan').locator('tbody tr')).toHaveCount(24);

      // The request.
      await detail(page, loan);
      await page.getByTestId('print-solicitud').click();
      await expect(page).toHaveURL(new RegExp(`/documento/solicitud$`));
      await expect(page.getByTestId('document-text')).toContainText('solicito a la');
      await expect(page.getByTestId('document-hash')).toContainText(contract.termsHash);

      // A document whose hash is not the loan's terms' is not printed (BR-ASO-018). The API never answers it, so the answer is
      // changed here (`page.route`), the one way to reach the state: the hash is replaced by another.
      await page.route(`**/api/v1/association/loans/${loan.id}/documents/PAGARE`, async (route) => {
        const response = await route.fetch();
        const body = (await response.json()) as Record<string, unknown>;
        await route.fulfill({ response, json: { ...body, termsHash: 'f'.repeat(64) } });
      });
      await page.goto(`/asociacion/solicitudes/${loan.id}/documento/pagare`);
      await expect(page.getByTestId('document-mismatch')).toContainText('no concuerda con las condiciones aprobadas');
      await expect(page.getByTestId('document')).toHaveCount(0);
      await expect(page.getByTestId('print').getByRole('button')).toBeDisabled();

      // An unknown kind is an error, not a blank page.
      await page.goto(`/asociacion/solicitudes/${loan.id}/documento/sobre`);
      await expect(page.getByTestId('document')).toHaveCount(0);
      await expect(page.getByText('No se encontró el registro.')).toBeVisible();
    });
  });

  test('TC-ASO-048-07 A quote has no document', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const loan = await quoteFor(page, await createMember(page, `Asociado e2e ${Date.now()}`));
    await page.goto(`/asociacion/solicitudes/${loan.id}/documento/contrato`);
    // `ASO_LOAN_STATUS_INVALID`: the status does not allow the document.
    await expect(page.getByText('El préstamo no está en un estado que permita esta acción.')).toBeVisible();
    await expect(page.getByTestId('document')).toHaveCount(0);
  });
});

test.describe('UC-ASO-057 The plan as a sheet', () => {
  test('TC-ASO-057-05 "Descargar plan (XLSX)" on the loan', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const loan = await quoteFor(page, await createMember(page, `Asociado e2e ${Date.now()}`));
    await detail(page, loan);
    const plan = (await loanById(page, loan.id)).plan!;
    const downloading = page.waitForEvent('download');
    await page.getByTestId('download-plan').click();
    const download = await downloading;
    expect(download.suggestedFilename()).toContain(loan.folio);
    expect(download.suggestedFilename()).toMatch(/\.xlsx$/);
    const plain = (cents: number) => `${Math.trunc(cents / 100)}.${String(cents % 100).padStart(2, '0')}`;
    const numbers = new Set(
      [...sheetCells(readFileSync(await download.path())).values()].filter((cell) => cell.numeric).map((cell) => cell.text)
    );
    for (const item of plan.instalments) expect(numbers).toContain(plain(item.payment));
    for (const cents of [plan.totals.capital, plan.totals.interest, plan.totals.payments]) expect(numbers).toContain(plain(cents));
    await expect(page.getByTestId('loan-error')).toHaveCount(0);
  });
});
