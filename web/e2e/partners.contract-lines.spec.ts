import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { pick } from './support/purchase-orders';
import { customerByName } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 20b: a contract's posts and rentals (UC-CLI-023; BR-BIL-005) and a line's rate (UC-CLI-024; BR-BIL-006). The spec adds a
// contract of its own to the demo hotel through the API, on the seeded project 001, edits its lines on screen as the sales
// assistant, sets a rate as the administrator (the one profile with `sale_price.update` and `customer.update`), and in `finally`
// puts the hotel's contracts back as they were: its own contract, named by nothing, is deleted with its lines and rates.

const INSTITUTIONAL = 'Corporación Hotelera del Lago, S.A.';

interface ContractJson {
  id: string;
  reference: string;
  businessLine: { id: string } | null;
  unit: string;
  validFrom: string | null;
  validTo: string | null;
  frequency: string | null;
  branch: { id: string } | null;
  project: { id: string; code: string } | null;
}

const requestOf = (contract: ContractJson) => ({
  reference: contract.reference,
  businessLineId: contract.businessLine?.id ?? null,
  unit: contract.unit,
  validFrom: contract.validFrom,
  validTo: contract.validTo,
  frequency: contract.frequency,
  branchId: contract.branch?.id ?? null,
  projectId: contract.project?.id ?? null
});

test('TC-CLI-023-01 and TC-CLI-024-05 posts, a rental and a rate on screen', async ({ page, browser }) => {
  await signIn(page, USERS.sales);
  const customer = await customerByName(page, INSTITUTIONAL);
  const read = async () =>
    (await (await page.request.get(`/api/v1/customers/${customer.id}`)).json()) as { version: number; contracts: ContractJson[] };
  const start = await read();
  const before = start.contracts;
  const project = before.find((contract) => contract.project?.code === '001')!.project!;
  const reference = `CT-E2E-${Date.now() % 1_000_000}`;
  try {
    const added = await page.request.put(`/api/v1/customers/${customer.id}/contracts`, {
      data: {
        contracts: [
          ...before.map(requestOf),
          {
            reference,
            businessLineId: null,
            unit: 'Sede e2e',
            validFrom: null,
            validTo: null,
            frequency: null,
            branchId: null,
            projectId: project.id
          }
        ]
      },
      headers: await headers(page, { 'If-Match': `"${start.version}"` })
    });
    expect(added.status()).toBe(200);

    await page.goto(`/socios/clientes/${customer.id}`);
    const section = page.locator(`[data-testid="contract-lines"][data-reference="${reference}"]`);
    await expect(section).toContainText('El contrato no tiene puestos ni rentas.');
    await section.getByTestId('edit-lines').click();
    const dialog = page.locator('mat-dialog-container');
    await dialog.getByTestId('line-add-post').click();
    await dialog.getByTestId('line-add-rental').click();
    const post = dialog.getByTestId('line-row').nth(0);
    const rental = dialog.getByTestId('line-row').nth(1);
    // The browser's own check first: a post's service, schedule and hours.
    await dialog.getByTestId('lines-save').click();
    await expect(post.getByTestId('line-problems')).toContainText('Falta el servicio');
    await pick(page, post, 'Servicio', 'SV-SEG');
    await post.getByLabel('Descripción').fill('Garita e2e');
    await post.getByLabel('Horario').fill('24x24');
    await post.getByLabel('Horas por turno').fill('24');
    await post.getByLabel('Horas al mes').fill('360');
    await pick(page, rental, 'Servicio', 'SV-ARR');
    await rental.getByLabel('Cantidad por período').fill('1');
    await dialog.getByTestId('lines-save').click();

    await expect(page.getByText('Se guardaron los puestos y rentas.')).toBeVisible();
    const rows = section.getByTestId('contract-line-row');
    await expect(rows).toHaveCount(2);
    await expect(rows.nth(0)).toHaveAttribute('data-number', '1');
    await expect(rows.nth(0)).toContainText('Puesto');
    await expect(rows.nth(0)).toContainText('360 h');
    await expect(rows.nth(1)).toHaveAttribute('data-number', '2');
    await expect(rows.nth(1)).toContainText('Renta');
    await expect(rows.nth(0).getByTestId('line-rate')).toHaveText('—');
    // The assistant holds no `sale_price.update`: no "Nueva tarifa".
    await expect(section.getByTestId('new-rate')).toHaveCount(0);

    // TC-CLI-024-05: the administrator's rate from today.
    const admin = await personPage(browser, USERS.admin);
    try {
      await admin.goto(`/socios/clientes/${customer.id}`);
      const adminSection = admin.locator(`[data-testid="contract-lines"][data-reference="${reference}"]`);
      await adminSection.getByTestId('contract-line-row').nth(0).getByTestId('new-rate').click();
      const rate = admin.locator('mat-dialog-container');
      await rate.getByLabel('Tarifa (Q)').fill('45.00');
      await rate.getByTestId('rate-save').click();
      await expect(admin.getByText('Se registró la tarifa.')).toBeVisible();
      await expect(adminSection.getByTestId('contract-line-row').nth(0).getByTestId('line-rate')).toContainText('45.00');
    } finally {
      await admin.context().close();
    }
  } finally {
    const current = await read();
    const answer = await page.request.put(`/api/v1/customers/${customer.id}/contracts`, {
      data: { contracts: before.map(requestOf) },
      headers: await headers(page, { 'If-Match': `"${current.version}"` })
    });
    expect(answer.status()).toBe(200);
  }
});
