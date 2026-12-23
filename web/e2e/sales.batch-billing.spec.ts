import { type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { loseFirstAnswer } from './support/lost-answer';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 21a: batch billing's pre-invoicing on screen (UC-BIL-001, -004, -006, -007, -009, -012). The demo contract CT-HOTEL-01 is
// MENSUAL and its September 2026 is validated by seed 180 (post 1 "Garita principal": 360 h verified of 360, rate Q45.00; post 2
// "Parqueo de visitas": 12 h of relief, rate Q42.00; rental 3, one vehicle at Q3,500.00). Each spec that generates puts the month
// back in `finally`: its live pre-invoices discarded first (so the period may be billed again and "Por atender" counts nothing),
// then its extras cancelled. Rows are found by the ids the API answered, never by position or a fixed number.

const CONTRACT = 'CT-HOTEL-01';
const MONTH = { from: '2026-09-01', to: '2026-09-30' };

interface PostJson {
  line: { id: string; number: number; description: string };
  contractedHours: number;
  verifiedHours: number;
  reliefHours: number;
}

interface BillJson {
  id: string;
  status: string;
  total: number;
  version: number;
  contract: { reference: string };
  lines: { contractLine: { number: number }; kind: string; billableHours: number; amount: number; correctionReason?: string | null }[];
}

/** The demo contract's posts in September, read from the coverage (UC-BIL-012). */
async function septemberPosts(page: Page): Promise<PostJson[]> {
  const answer = await page.request.get(`/api/v1/billing/coverage?from=${MONTH.from}&to=${MONTH.to}`);
  expect(answer.status()).toBe(200);
  const coverage = (await answer.json()) as { contracts: { contract: { reference: string }; posts: PostJson[] }[] };
  return coverage.contracts.find((item) => item.contract.reference === CONTRACT)!.posts;
}

async function bill(page: Page, id: string): Promise<BillJson> {
  const answer = await page.request.get(`/api/v1/billing/bills/${id}`);
  expect(answer.status()).toBe(200);
  return (await answer.json()) as BillJson;
}

/** UC-BIL-004 through the API, as the precondition of the specs that start from a pre-invoice: the demo contract's September. */
async function generateSeptember(page: Page): Promise<string> {
  const answer = await page.request.post('/api/v1/billing/batches', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { month: '2026-09', half: null, contractIds: null }
  });
  expect(answer.status(), await answer.text()).toBe(201);
  const generated = (await answer.json()) as { bills: { id: string; contract: { reference: string } }[] };
  return generated.bills.find((item) => item.contract.reference === CONTRACT)!.id;
}

/** Discards every live pre-invoice of September (UC-BIL-011), each with the version read just before. */
async function discardSeptember(page: Page): Promise<void> {
  for (const status of ['BORRADOR', 'REVISADA']) {
    const answer = await page.request.get(`/api/v1/billing/bills?status=${status}&from=${MONTH.from}&to=${MONTH.to}&size=200`);
    const items = ((await answer.json()) as { items: BillJson[] }).items;
    for (const item of items) {
      const current = await bill(page, item.id);
      const discarded = await page.request.post(`/api/v1/billing/bills/${item.id}/discard`, {
        headers: await headers(page, { 'If-Match': `"${current.version}"` }),
        data: { reason: 'Limpieza de la prueba e2e' }
      });
      expect(discarded.status(), await discarded.text()).toBe(200);
    }
  }
}

interface ExtraJson {
  id: string;
  reference: string;
  status: string;
  hours: number;
  version: number;
}

/** The extra services of September carrying [reference] (UC-BIL-002). */
async function extrasOf(page: Page, reference: string): Promise<ExtraJson[]> {
  const answer = await page.request.get(`/api/v1/billing/extra-services?from=${MONTH.from}&to=${MONTH.to}&size=200`);
  expect(answer.status()).toBe(200);
  return ((await answer.json()) as { items: ExtraJson[] }).items.filter((item) => item.reference === reference);
}

/** "Nuevo servicio adicional" from post 1's row of "Cobertura", filled with 8 hours and [reference], not yet saved. */
async function fillExtra(page: Page, reference: string): Promise<Locator> {
  await page.goto(`/ventas/facturacion-masiva?desde=${MONTH.from}&hasta=${MONTH.to}`);
  await page.locator(`[data-testid=coverage-row][data-contract="${CONTRACT}"][data-line="1"]`).getByTestId('coverage-add-extra').click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByTestId('extra-post')).toContainText('Garita principal');
  await dialog.getByLabel('Horas').fill('8');
  await dialog.getByLabel('Referencia del cliente').fill(reference);
  return dialog;
}

/** Cancels an extra service still pending (UC-BIL-003), with the version read just before. */
async function cancelExtra(page: Page, reference: string): Promise<void> {
  for (const extra of (await extrasOf(page, reference)).filter((item) => item.status === 'PENDIENTE')) {
    const cancelled = await page.request.post(`/api/v1/billing/extra-services/${extra.id}/cancel`, {
      headers: await headers(page, { 'If-Match': `"${extra.version}"` }),
      data: { reason: 'Limpieza de la prueba e2e' }
    });
    expect(cancelled.status(), await cancelled.text()).toBe(200);
  }
}

/** Cents as the screens show them (es-GT): `20,204.00`. */
const money = (cents: number): string => `${Math.floor(cents / 100).toLocaleString('en-US')}.${String(cents % 100).padStart(2, '0')}`;

test('TC-BIL-012-03 The coverage of a validated month on screen', async ({ page }) => {
  await signIn(page, USERS.commercial);
  const posts = await septemberPosts(page);
  await page.goto(`/ventas/facturacion-masiva?desde=${MONTH.from}&hasta=${MONTH.to}`);
  await expect(page.getByTestId('coverage-range')).toContainText('01/09/2026');
  await expect(page.getByTestId('coverage-pending')).toHaveCount(0);
  const first = page.locator(`[data-testid=coverage-row][data-contract="${CONTRACT}"][data-line="1"]`);
  await expect(first.getByTestId('coverage-contracted')).toHaveText('360 h');
  await expect(first.getByTestId('coverage-verified')).toHaveText('360 h');
  await expect(first.getByTestId('coverage-percent')).toContainText('100');
  const second = page.locator(`[data-testid=coverage-row][data-contract="${CONTRACT}"][data-line="2"]`);
  expect(posts.find((post) => post.line.number === 2)!.verifiedHours).toBe(12000);
  await expect(second.getByTestId('coverage-verified')).toHaveText('12 h');
  await expect(second.getByTestId('coverage-relief')).toHaveText('12 h');
  await expect(second.getByTestId('coverage-percent')).toContainText('Incompleta');
  // The commercial manager (COM_GER, billing.read alone) reads the coverage but prepares nothing: no action to add an extra, no generation.
  await expect(page.getByTestId('coverage-add-extra')).toHaveCount(0);
  await expect(page.getByTestId('generate-bills')).toHaveCount(0);
});

test('TC-BIL-001-01 An extra service recorded on screen', async ({ page }) => {
  await signIn(page, USERS.sales);
  const reference = `E2E-${Date.now()}`;
  try {
    const dialog = await fillExtra(page, reference);
    await dialog.getByTestId('save-extra').click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByText(`Servicio adicional ${reference} registrado.`)).toBeVisible();
    await expect(page).toHaveURL(/vista=servicios-adicionales/);
    const row = page.locator(`[data-testid=extra-row][data-reference="${reference}"]`);
    await expect(row.getByTestId('extra-status')).toHaveText('Pendiente');
    await expect(row.getByTestId('extra-reference')).toHaveText(reference);
    await expect(row).toContainText('8');
  } finally {
    await cancelExtra(page, reference);
  }
});

test('TC-BIL-001-06 An extra service whose answer is lost, saved again, is recorded once', async ({ page }) => {
  await signIn(page, USERS.sales);
  const reference = `E2E-${Date.now()}`;
  try {
    const dialog = await fillExtra(page, reference);
    const keys = await loseFirstAnswer(page, '/api/v1/billing/extra-services');
    await dialog.getByTestId('save-extra').click();
    await expect(dialog.getByTestId('extra-failure')).toBeVisible();
    await dialog.getByTestId('save-extra').click();
    await expect(dialog).toHaveCount(0);
    expect(await extrasOf(page, reference)).toHaveLength(1);
    expect(keys).toHaveLength(2);
    expect(keys[1]).toBe(keys[0]);
  } finally {
    await cancelExtra(page, reference);
  }
});

test('TC-BIL-001-07 An extra service whose answer is lost, changed and saved again, is refused', async ({ page }) => {
  await signIn(page, USERS.sales);
  const reference = `E2E-${Date.now()}`;
  try {
    const dialog = await fillExtra(page, reference);
    const keys = await loseFirstAnswer(page, '/api/v1/billing/extra-services');
    await dialog.getByTestId('save-extra').click();
    await expect(dialog.getByTestId('extra-failure')).toBeVisible();
    await dialog.getByLabel('Horas').fill('9');
    await dialog.getByTestId('save-extra').click();
    await expect(dialog.getByTestId('extra-failure')).toContainText('La solicitud anterior sí se guardó, con otros datos.');
    expect((await extrasOf(page, reference)).map((extra) => extra.hours)).toEqual([8000]);
    expect(keys).toHaveLength(2);
    expect(keys[1]).toBe(keys[0]);
  } finally {
    await cancelExtra(page, reference);
  }
});

test('TC-BIL-004-01 A month generated on screen', async ({ page }) => {
  await signIn(page, USERS.sales);
  // An extra on post 1, whose September is already covered: no extras line (BR-BIL-005), but billed with the pre-invoice.
  const posts = await septemberPosts(page);
  const reference = `E2E-${Date.now()}`;
  const recorded = await page.request.post('/api/v1/billing/extra-services', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { contractLineId: posts.find((post) => post.line.number === 1)!.line.id, workDate: '2026-09-10', hours: 8000, reference }
  });
  expect(recorded.status(), await recorded.text()).toBe(201);
  const extraId = ((await recorded.json()) as { id: string }).id;
  try {
    await page.goto('/ventas/facturacion-masiva?vista=pre-facturas');
    await page.getByTestId('generate-bills').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('combobox', { name: 'Mes' }).click();
    await page.getByRole('option', { name: 'Septiembre 2026', exact: true }).click();
    await dialog.getByRole('combobox', { name: 'Período' }).click();
    await page.getByRole('option', { name: /Mes completo/ }).click();
    await expect(dialog.getByTestId('generate-period')).toContainText('01/09/2026');
    await expect(dialog.getByTestId('generate-period')).toContainText('30/09/2026');
    await dialog.getByTestId('confirm-generate').click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByTestId('generated-batch')).toBeVisible();
    await expect(page).toHaveURL(/lote=/);

    const answer = await page.request.get(`/api/v1/billing/bills?status=BORRADOR&from=${MONTH.from}&to=${MONTH.to}&size=200`);
    const generated = ((await answer.json()) as { items: BillJson[] }).items.find((item) => item.contract.reference === CONTRACT)!;
    const row = page.locator(`[data-testid=bill-row][data-id="${generated.id}"]`);
    await expect(row.getByTestId('bill-status')).toHaveText('Borrador');
    await expect(row.getByTestId('bill-total')).toHaveText(money(generated.total));
    await expect(row.getByTestId('bill-mine')).toBeVisible();

    const full = await bill(page, generated.id);
    expect(full.lines.some((line) => line.kind === 'ADICIONAL')).toBe(false);
    const extra = await page.request.get(`/api/v1/billing/extra-services?from=${MONTH.from}&to=${MONTH.to}&size=200`);
    const mine = ((await extra.json()) as { items: { id: string; status: string; bill?: { id: string } | null }[] }).items.find(
      (item) => item.id === extraId
    )!;
    expect(mine.status).toBe('FACTURADO');
    expect(mine.bill?.id).toBe(generated.id);
  } finally {
    await discardSeptember(page);
    await cancelExtra(page, reference);
  }
});

test('TC-BIL-006-03 A pre-invoice opened on screen', async ({ page }) => {
  await signIn(page, USERS.sales);
  const id = await generateSeptember(page);
  try {
    const expected = await bill(page, id);
    await page.goto('/ventas/facturacion-masiva?vista=pre-facturas&estado=BORRADOR');
    await page.locator(`[data-testid=bill-row][data-id="${id}"]`).getByTestId('bill-link').click();
    await expect(page).toHaveURL(new RegExp(`/ventas/facturacion-masiva/${id}$`));
    await expect(page.getByTestId('bill-status')).toHaveText('Borrador');
    const table = page.getByTestId('bill-lines');
    await expect(table.getByRole('columnheader', { name: 'Contratadas' })).toBeVisible();
    await expect(table.getByRole('columnheader', { name: 'Verificadas' })).toBeVisible();
    await expect(table.getByRole('columnheader', { name: 'Facturables' })).toBeVisible();
    const first = page.locator('[data-testid=bill-line][data-line="1"]');
    await expect(first.getByTestId('line-contracted')).toHaveText('360 h');
    await expect(first.getByTestId('line-verified')).toContainText('360');
    await expect(first.getByTestId('line-billable')).toHaveText('360 h');
    const second = page.locator('[data-testid=bill-line][data-line="2"]');
    await expect(second.getByTestId('line-billable')).toHaveText('12 h');
    await expect(second.getByTestId('line-relief')).toContainText('de ellas relevo: 12');
    await expect(page.locator('[data-testid=bill-line][data-kind="RENTA"]')).toHaveCount(1);
    // Freshly generated: no rate moved and no verified hours changed since, on any line.
    await expect(page.getByTestId('bill-line')).toHaveCount(3);
    await expect(page.getByTestId('line-rate-moved')).toHaveCount(0);
    await expect(page.getByTestId('line-verified-now')).toHaveCount(0);
    await expect(page.getByTestId('bill-total')).toHaveText(`Q ${money(expected.total)}`);
    await expect(page.getByTestId('bill-trail')).toContainText('Generada por');
    // No "Emitir" before slice 21b (UC-BIL-010).
    await expect(page.getByRole('button', { name: 'Emitir' })).toHaveCount(0);
  } finally {
    await discardSeptember(page);
  }
});

test('TC-BIL-007-04 A pre-invoice corrected on screen', async ({ page }) => {
  await signIn(page, USERS.sales);
  const id = await generateSeptember(page);
  try {
    const before = await bill(page, id);
    await page.goto(`/ventas/facturacion-masiva/${id}`);
    await page.getByTestId('correct-bill').click();
    const dialog = page.getByRole('dialog');
    const line = dialog.locator('[data-testid=correct-line][data-line="1"]');
    await line.getByLabel('Facturables').fill('400');
    await line.getByLabel('Motivo del cambio').fill('Puesto cubierto parcialmente');
    await dialog.getByTestId('save-correction').click();
    // Above the post's bound: refused on screen, the dialog stays.
    await expect(line).toContainText('máximo 360 horas');
    await line.getByLabel('Facturables').fill('348');
    await dialog.getByTestId('save-correction').click();
    await expect(dialog).toHaveCount(0);
    const after = await bill(page, id);
    expect(after.total).toBeLessThan(before.total);
    await expect(page.getByTestId('bill-total')).toHaveText(`Q ${money(after.total)}`);
    const first = page.locator('[data-testid=bill-line][data-line="1"]');
    await expect(first.getByTestId('line-billable')).toHaveText('348 h');
    await expect(first.getByTestId('line-reason')).toContainText('Puesto cubierto parcialmente');
  } finally {
    await discardSeptember(page);
  }
});

test('TC-BIL-009-01 A pre-invoice reviewed on screen', async ({ page, browser }) => {
  await signIn(page, USERS.sales);
  const id = await generateSeptember(page);
  const reviewer = await personPage(browser, USERS.salesReviewer);
  try {
    // Whoever generated it may not review it (BR-BIL-009): the preparer sees no "Revisar".
    await page.goto(`/ventas/facturacion-masiva/${id}`);
    await expect(page.getByTestId('bill-status')).toHaveText('Borrador');
    await expect(page.getByTestId('review-bill')).toHaveCount(0);

    await reviewer.goto(`/ventas/facturacion-masiva/${id}`);
    await reviewer.getByTestId('review-bill').click();
    await confirmDialog(reviewer, 'Revisar');
    await expect(reviewer.getByTestId('bill-status')).toHaveText('Revisada');
    const reviewed = (await (await reviewer.request.get(`/api/v1/billing/bills/${id}`)).json()) as {
      reviewedBy: { name: string };
    };
    await expect(reviewer.getByTestId('bill-trail')).toContainText(reviewed.reviewedBy.name);
  } finally {
    await reviewer.context().close();
    await discardSeptember(page);
  }
});

// Slice 21b (UC-BIL-010): a reviewed pre-invoice emitted on screen becomes a credit sale naming its contract. The sale is voided
// afterwards by another person (an administrator), which gives the period back, so the demo month is billable again.
// The sale date is the invoice date and a sale is refused after five days (the DTE window, BR-TAX-004): the demo's September 30th is
// long past, so this spec waits for a demo contract with a period that ended within five days of the run (a risk of slice 21b).
test.fixme('TC-BIL-010-01 A pre-invoice emitted on screen', async ({ page, browser }) => {
  await signIn(page, USERS.sales);
  const id = await generateSeptember(page);
  const reviewer = await personPage(browser, USERS.salesReviewer);
  const admin = await personPage(browser, USERS.admin);
  let saleId: string | null = null;
  try {
    await reviewer.goto(`/ventas/facturacion-masiva/${id}`);
    await reviewer.getByTestId('review-bill').click();
    await confirmDialog(reviewer, 'Revisar');
    await expect(reviewer.getByTestId('bill-status')).toHaveText('Revisada');

    await page.goto(`/ventas/facturacion-masiva/${id}`);
    await page.getByTestId('emit-bill').click();
    await confirmDialog(page, 'Emitir');
    await expect(page.getByTestId('bill-status')).toHaveText('Emitida');
    const emitted = await bill(page, id);
    const named = (await (await page.request.get(`/api/v1/billing/bills/${id}`)).json()) as { sale: { id: string } };
    saleId = named.sale.id;

    // The sale's page names the contract, and its total is the pre-invoice's.
    await page.goto(`/ventas/${saleId}`);
    await expect(page.getByText(CONTRACT).first()).toBeVisible();
    const sold = (await (await page.request.get(`/api/v1/sales/${saleId}`)).json()) as { total: number; contract: { reference: string } };
    expect(sold.total).toBe(emitted.total);
    expect(sold.contract.reference).toBe(CONTRACT);
  } finally {
    if (saleId) {
      const read = await admin.request.get(`/api/v1/sales/${saleId}`);
      const { version } = (await read.json()) as { version: number };
      await admin.request.post(`/api/v1/sales/${saleId}/void`, {
        headers: await headers(admin, { 'If-Match': `"${version}"`, 'Idempotency-Key': crypto.randomUUID() }),
        data: { reason: 'Prueba de la emision de pre-facturas' }
      });
    }
    await reviewer.context().close();
    await admin.context().close();
  }
});

// UC-SAL-003 A16: "Nueva factura"'s selector "Contrato del servicio" is not built on the web yet (slice 21b built the backend, the
// sale page's contract and the emission screens), so this spec waits for it.
test.fixme('TC-SAL-046-02 A sale naming a contract on "Nueva factura"', async () => {});
