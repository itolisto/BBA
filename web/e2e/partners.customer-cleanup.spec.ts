import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { actOnCustomer } from './support/customers';
import { customerByName } from './support/sales';
import { USERS, signIn } from './support/session';

// T-AR stage 4: the clean-up of the customers still "Pendiente de clasificar" (UC-CLI-013, UC-CLI-014; BR-CLI-015) and an
// institutional customer's contracts (UC-CLI-015; BR-CLI-016). The segment ANTERIOR is written only by the owner, so the clean-up
// stops a seeded customer kept for this spec alone, Ferretería El Clavo Ejemplo, and reactivates it in `finally` (an INACTIVO
// customer comes back ACTIVO at once, UC-CLI-009). The contracts are the hotel's two seeded ones, put back in `finally`.

const CLEANUP_CUSTOMER = 'Ferretería El Clavo Ejemplo';
const INSTITUTIONAL = 'Corporación Hotelera del Lago, S.A.';

interface ContractJson {
  reference: string;
  businessLine: { id: string } | null;
  unit: string;
  validFrom: string | null;
  validTo: string | null;
  frequency: string | null;
  branch: { id: string } | null;
  project: { id: string } | null;
}

test('TC-CLI-014-01 stop a pending-classification customer on screen', async ({ page }) => {
  await signIn(page, USERS.commercial);
  const customer = await customerByName(page, CLEANUP_CUSTOMER);
  try {
    await page.goto('/socios/clientes');
    await page.getByTestId('open-cleanup').click();
    await expect(page).toHaveURL(/\/socios\/clientes\/depuracion$/);
    await expect(page.getByRole('heading', { name: 'Depuración de clientes', level: 1 })).toBeVisible();
    // V231's navy workspace on the Cuentas por cobrar screens (ADR-0024, 1i): the flat navy header.
    await expect(page.locator('bba-page-header')).toHaveCSS('background-color', 'rgb(16, 55, 89)');

    const row = page.locator(`tr[data-code="${customer.code}"]`);
    await expect(row).toContainText(CLEANUP_CUSTOMER);
    await expect(row).toContainText('Puede darse de baja');
    await expect(page.getByTestId('cleanup-confirm').getByRole('button')).toBeDisabled();
    await row.getByTestId('pick').locator('input').check();
    await page.getByLabel('Motivo de la baja').fill('Cliente sin movimiento desde la migración.');
    await expect(page.getByTestId('cleanup-confirm')).toHaveText(/Dar de baja \(1\)/);
    await page.getByTestId('cleanup-confirm').click();

    const confirm = page.locator('mat-dialog-container');
    await expect(confirm).toContainText('¿Dar de baja a 1 clientes?');
    await confirm.getByRole('button', { name: 'Dar de baja' }).click();
    await expect(page.getByText('Se dio de baja a 1 clientes.')).toBeVisible();
    await expect(page.locator(`tr[data-code="${customer.code}"]`)).toHaveCount(0);

    // The customer's page: inactive, with the clean-up's reason.
    await page.goto(`/socios/clientes/${customer.id}`);
    await expect(page.getByTestId('customer-status')).toHaveText('Inactivo');
    await expect(page.getByTestId('stop-reason')).toContainText('Cliente sin movimiento desde la migración.');
  } finally {
    const now = (await (await page.request.get(`/api/v1/customers/${customer.id}`)).json()) as { status: string };
    if (now.status === 'INACTIVO') await actOnCustomer(page, customer.id, 'reactivate');
  }
});

test("TC-CLI-015-01 edit an institutional customer's contracts on screen", async ({ page }) => {
  await signIn(page, USERS.sales);
  const customer = await customerByName(page, INSTITUTIONAL);
  const before = ((await (await page.request.get(`/api/v1/customers/${customer.id}`)).json()) as { contracts?: ContractJson[] }).contracts!;
  expect(before.map((contract) => contract.reference)).toEqual(['CT-HOTEL-01', 'CT-HOTEL-02']);
  const reference = `CT-E2E-${Date.now() % 1_000_000}`;
  try {
    await page.goto(`/socios/clientes/${customer.id}`);
    const card = page.getByTestId('contracts');
    await expect(card.getByTestId('contract')).toHaveCount(2);
    await expect(card.locator('tr[data-reference="CT-HOTEL-01"]')).toContainText('Vehículo P-123ABC');
    const status = await page.getByTestId('customer-status').textContent();

    await card.getByTestId('edit-contracts').click();
    const dialog = page.locator('mat-dialog-container');
    await expect(dialog.getByTestId('contract-row')).toHaveCount(2);
    await dialog.getByTestId('contract-add').click();
    const added = dialog.getByTestId('contract-row').nth(2);
    // The browser's own check first: a reference and a unit.
    await dialog.getByTestId('contracts-save').click();
    await expect(added.getByTestId('contract-problems')).toContainText('Falta el contrato');
    await added.getByLabel('Contrato', { exact: true }).fill(reference);
    await added.getByLabel('Unidad / placa').fill('Puesto de garita norte');
    await dialog.getByTestId('contracts-save').click();

    await expect(page.getByText('Se guardaron los contratos.')).toBeVisible();
    await expect(card.getByTestId('contract')).toHaveCount(3);
    await expect(card.locator(`tr[data-reference="${reference}"]`)).toContainText('Puesto de garita norte');
    // Saved in place: the status and the round stay as they were (BR-CLI-016).
    await expect(page.getByTestId('customer-status')).toHaveText(status!.trim());
  } finally {
    const current = (await (await page.request.get(`/api/v1/customers/${customer.id}`)).json()) as { version: number };
    const answer = await page.request.put(`/api/v1/customers/${customer.id}/contracts`, {
      data: {
        contracts: before.map((contract) => ({
          reference: contract.reference,
          businessLineId: contract.businessLine?.id ?? null,
          unit: contract.unit,
          validFrom: contract.validFrom,
          validTo: contract.validTo,
          // Since slice 20b CT-HOTEL-01 is billed monthly with posts (seed 110): its frequency, branch and project come back too.
          frequency: contract.frequency,
          branchId: contract.branch?.id ?? null,
          projectId: contract.project?.id ?? null
        }))
      },
      headers: await headers(page, { 'If-Match': `"${current.version}"` })
    });
    expect(answer.status()).toBe(200);
  }
});
