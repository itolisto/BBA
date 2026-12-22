import { type Page, expect, test } from '@playwright/test';
import { accountByCode, headers, seededSupplierId, today } from './support/api';
import { USERS, signIn } from './support/session';
import { openMenuEntry } from './support/menu';

const BASE = '/organizacion/dimensiones';
const dialog = (page: Page) => page.locator('mat-dialog-container');

interface ValueJson {
  id: string;
  code: string;
  name: string;
  active: boolean;
  version: number;
  lineCount?: number | null;
}

async function valuesOf(page: Page, kind: string): Promise<ValueJson[]> {
  const answer = await page.request.get(`/api/v1/dimensions/${kind}?size=200`);
  return ((await answer.json()) as { items: ValueJson[] }).items;
}

/** A free code of the kind, from the top of its range down, so specs keep clear of the seeded values. */
async function freeCode(page: Page, kind: string, length: number): Promise<string> {
  const used = new Set((await valuesOf(page, kind)).map((value) => value.code));
  for (let n = 10 ** length - 1; n > 0; n--) {
    const code = String(n).padStart(length, '0');
    if (!used.has(code)) return code;
  }
  throw new Error(`no free code left for ${kind}`);
}

async function createValue(page: Page, kind: string, code: string, name: string): Promise<ValueJson> {
  const answer = await page.request.post(`/api/v1/dimensions/${kind}`, {
    data: { code, name },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`creating ${kind} ${code} answered ${answer.status()}`);
  return (await answer.json()) as ValueJson;
}

/** Deletes what a spec created, when it is still there and unused: the seeded values stay as they were. */
async function removeValue(page: Page, kind: string, code: string): Promise<void> {
  const value = (await valuesOf(page, kind)).find((item) => item.code === code);
  if (!value || (value.lineCount ?? 0) > 0) return;
  await page.request.delete(`/api/v1/dimensions/${kind}/${value.id}`, {
    headers: await headers(page, { 'If-Match': `"${value.version}"` })
  });
}

test.describe('UC-DIM-001 List the values of one kind', () => {
  test('TC-DIM-001-01 overview on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'dimensions');
    await expect(page.getByRole('heading', { name: 'Dimensiones y centros de costo', level: 1 })).toBeVisible();
    await expect(page.getByTestId('tab-structure')).toHaveClass(/mdc-tab--active/);

    const tiles = page.getByTestId('structure-tiles');
    await expect(tiles.locator('[data-kind="regions"]')).toContainText('Regiones');
    await expect(tiles.locator('[data-kind="cost-centers"]')).toContainText('Centros de costo');
    const metropolitana = page.locator('[data-region="01"]');
    await expect(metropolitana).toContainText('Región Metropolitana');
    await expect(metropolitana.locator('tr[data-code="0101"]')).toContainText('ASTRA Zona 12');
    await expect(metropolitana.locator('tr[data-code="0101"]')).toContainText('Guatemala');
    await expect(page.locator('[data-region="04"] tr[data-code="0403"]')).toContainText('Alta Verapaz');
  });

  test('TC-DIM-001-11 tabs, search and inactive values', async ({ page }) => {
    await signIn(page, USERS.admin);
    const code = await freeCode(page, 'cost-centers', 2);
    const name = `Ventas inactivo e2e ${Date.now()}`;
    const created = await createValue(page, 'cost-centers', code, name);
    await page.request.patch(`/api/v1/dimensions/cost-centers/${created.id}`, {
      data: { active: false },
      headers: await headers(page, { 'If-Match': `"${created.version}"` })
    });
    try {
      await page.goto(BASE);
      await page.getByTestId('tab-cost-centers').click();
      const table = page.getByTestId('values-cost-centers');
      await expect(table.locator('tr[data-code="02"]')).toContainText('Ventas');
      await expect(table.locator(`tr[data-code="${code}"]`)).toHaveCount(0);

      await page.getByLabel('Buscar código o descripción').fill('ven');
      await expect(page).toHaveURL(/q=ven/);
      await expect(table.locator('tbody tr')).toHaveCount(1);
      await expect(table.locator('tr[data-code="02"]')).toBeVisible();

      await page.getByRole('switch', { name: 'Ver inactivos' }).click();
      await expect(page).toHaveURL(/inactivos=1/);
      await expect(table.locator(`tr[data-code="${code}"]`).getByTestId('value-state')).toHaveText('Inactivo');
      await page.reload();
      await expect(page.getByTestId('values-cost-centers').locator(`tr[data-code="${code}"]`)).toBeVisible();
    } finally {
      await removeValue(page, 'cost-centers', code);
    }
  });
});

test.describe('UC-DIM-001 for a reader', () => {
  test('TC-DIM-001-12 read only for a reader', async ({ page }) => {
    await signIn(page, USERS.auditor);
    await openMenuEntry(page, 'dimensions');
    await expect(page.locator('[data-region="01"]')).toContainText('ASTRA Zona 12');
    await page.getByTestId('tab-cost-centers').click();
    await expect(page.getByTestId('values-cost-centers').locator('tr[data-code="02"]')).toContainText('Ventas');
    await expect(page.getByTestId('new-value')).toHaveCount(0);
    for (const action of ['edit', 'row-menu', 'deactivate', 'reactivate', 'delete']) {
      await expect(page.getByTestId(action)).toHaveCount(0);
    }
    await page.getByTestId('tab-branches').click();
    await expect(page.getByTestId('values-regions').locator('tr[data-code="01"]')).toBeVisible();
    await expect(page.getByTestId('new-region')).toHaveCount(0);
    await expect(page.getByTestId('new-branch')).toHaveCount(0);
  });
});

test.describe('UC-DIM-002 Create a value', () => {
  test('TC-DIM-002-01 create from the screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto(`${BASE}/centros-de-costo`);
    await page.getByTestId('new-value').click();
    await expect(dialog(page).getByRole('heading', { name: 'Nuevo centro de costo' })).toBeVisible();
    const code = await dialog(page).getByLabel('Código').inputValue();
    expect(code).toMatch(/^\d{2}$/);
    try {
      await dialog(page).getByLabel('Descripción').fill('Finanzas e2e');
      await dialog(page).getByLabel('Responsable').fill('Gerencia Financiera');
      await dialog(page).getByRole('button', { name: 'Crear' }).click();
      await expect(page.getByText(`Centro de costo ${code} creado`)).toBeVisible();
      const row = page.getByTestId('values-cost-centers').locator(`tr[data-code="${code}"]`);
      await expect(row).toContainText('Finanzas e2e');
      await expect(row).toContainText('Gerencia Financiera');
      await expect(row.getByTestId('value-usage')).toHaveText('0');
    } finally {
      await removeValue(page, 'cost-centers', code);
    }
  });

  test('TC-DIM-002-12 branch on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto(`${BASE}/sucursales`);
    await page.getByTestId('values-regions').locator('tr[data-code="04"]').getByTestId('select').click();
    await expect(page.getByTestId('branches-block')).toContainText('Sucursales de 04 · Región Nororiente');
    await page.getByTestId('new-branch').click();
    const code = await dialog(page).getByLabel('Código').inputValue();
    expect(code).toMatch(/^04\d{2}$/);
    try {
      await dialog(page).getByLabel('Código').fill('0399');
      await dialog(page).getByLabel('Descripción').fill('Puerto Barrios e2e');
      await dialog(page).getByRole('button', { name: 'Crear' }).click();
      await expect(dialog(page)).toContainText('debe empezar con 04');
      await dialog(page).getByLabel('Código').fill(code);
      await dialog(page).getByLabel('Departamento').click();
      await page.getByRole('option', { name: 'Izabal' }).click();
      await dialog(page).getByRole('button', { name: 'Crear' }).click();
      await expect(page.getByText(`Sucursal ${code} creada`)).toBeVisible();
      const row = page.getByTestId('values-branches').locator(`tr[data-code="${code}"]`);
      await expect(row).toContainText('Puerto Barrios e2e');
      await expect(row).toContainText('Izabal');
    } finally {
      await removeValue(page, 'branches', code);
    }
  });
});

test.describe('UC-DIM-003 Change a value', () => {
  test('TC-DIM-003-01 edit and inactivate on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const code = await freeCode(page, 'cost-centers', 2);
    await createValue(page, 'cost-centers', code, 'Editable e2e');
    try {
      await page.goto(`${BASE}/centros-de-costo`);
      const row = () => page.getByTestId('values-cost-centers').locator(`tr[data-code="${code}"]`);
      await row().getByTestId('edit').click();
      await expect(dialog(page).getByLabel('Código')).toBeDisabled();
      await expect(dialog(page)).toContainText('El código no cambia');
      await dialog(page).getByLabel('Descripción').fill('Editado e2e');
      await dialog(page).getByRole('button', { name: 'Guardar' }).click();
      await expect(page.getByText(`Centro de costo ${code} guardado`)).toBeVisible();
      await expect(row()).toContainText('Editado e2e');

      // Inactivar and Eliminar are in the row's menu (GAP-ORG-02); Editar stays on the row.
      await row().getByTestId('row-menu').click();
      await page.getByTestId('deactivate').click();
      await dialog(page).getByRole('button', { name: 'Inactivar' }).click();
      await expect(row()).toHaveCount(0);
      await page.getByRole('switch', { name: 'Ver inactivos' }).click();
      await expect(row().getByTestId('value-state')).toHaveText('Inactivo');
      await row().getByTestId('row-menu').click();
      await page.getByTestId('reactivate').click();
      await expect(row().getByTestId('value-state')).toHaveText('Activo');
    } finally {
      await removeValue(page, 'cost-centers', code);
    }
  });

  test("TC-DIM-003-15 a branch's FEL establishment on screen", async ({ page }) => {
    await signIn(page, USERS.admin);
    // A branch of its own under region 04, so the seeded branches keep their establishments (db/seeds/130_demo_company_profiles.sql).
    const region = (await valuesOf(page, 'regions')).find((value) => value.code === '04');
    if (!region) throw new Error('no seeded region 04');
    const taken = new Set((await valuesOf(page, 'branches')).map((value) => value.code));
    const code = ['0499', '0498', '0497', '0496'].find((candidate) => !taken.has(candidate));
    if (!code) throw new Error('no free branch code under region 04');
    const answer = await page.request.post('/api/v1/dimensions/branches', {
      data: { code, name: 'Sucursal FEL e2e', regionId: region.id },
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
    });
    expect(answer.status()).toBe(201);
    try {
      await page.goto(`${BASE}/sucursales?region=${region.id}`);
      const row = () => page.getByTestId('values-branches').locator(`tr[data-code="${code}"]`);
      await expect(row().getByTestId('value-establishment')).toHaveText('—');
      await row().getByTestId('edit').click();
      await dialog(page).getByLabel('Establecimiento FEL').click();
      // Only the active establishments are offered, each as "code · name".
      await page.getByRole('option', { name: /^1 · / }).click();
      await dialog(page).getByRole('button', { name: 'Guardar' }).click();
      await expect(page.getByText(`Sucursal ${code} guardada`)).toBeVisible();
      await expect(row().getByTestId('value-establishment')).toHaveText(/^1( · .+)?$/);

      // "Sin establecimiento" clears it (an office that does not sell, decision 6 of slice 23a).
      await row().getByTestId('edit').click();
      await dialog(page).getByLabel('Establecimiento FEL').click();
      await page.getByRole('option', { name: 'Sin establecimiento' }).click();
      await dialog(page).getByRole('button', { name: 'Guardar' }).click();
      await expect(row().getByTestId('value-establishment')).toHaveText('—');
    } finally {
      await removeValue(page, 'branches', code);
    }
  });
});

test.describe('UC-DIM-004 Delete a value nothing uses', () => {
  test('TC-DIM-004-01 delete on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const code = await freeCode(page, 'projects', 3);
    await createValue(page, 'projects', code, 'Proyecto e2e');
    // A value with movements: a line carrying the seeded project... none is seeded, so the cost centre 02 gets one.
    const costCenter = (await valuesOf(page, 'cost-centers')).find((value) => value.code === '02')!;
    const cash = await accountByCode(page, '111010101', 'ASSET');
    const suppliers = await accountByCode(page, '211010101', 'LIABILITY');
    await page.request.post('/api/v1/journal-entries', {
      data: {
        date: today(),
        concept: `e2e movimiento de centro de costo ${Date.now()}`,
        // Slice 12e: the payables account asks for a supplier (BR-JRN-017).
        partner: { kind: 'SUPPLIER', id: await seededSupplierId(page) },
        lines: [
          { accountId: suppliers.id, debit: 100, credit: 0, costCenterId: costCenter.id },
          { accountId: cash.id, debit: 0, credit: 100 }
        ]
      },
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
    });
    try {
      await page.goto(`${BASE}/proyectos`);
      const row = page.getByTestId('values-projects').locator(`tr[data-code="${code}"]`);
      await row.getByTestId('row-menu').click();
      await page.getByTestId('delete').click();
      await expect(dialog(page)).toContainText('no se puede deshacer');
      await dialog(page).getByRole('button', { name: 'Eliminar' }).click();
      await expect(page.getByText(`${code} · Proyecto e2e eliminado`)).toBeVisible();
      await expect(row).toHaveCount(0);

      await page.getByTestId('tab-cost-centers').click();
      const used = page.getByTestId('values-cost-centers').locator('tr[data-code="02"]');
      await expect(used.getByTestId('edit')).toBeVisible();
      await used.getByTestId('row-menu').click();
      await expect(page.getByTestId('deactivate')).toBeVisible();
      await expect(page.getByTestId('delete')).toHaveCount(0);
      await page.keyboard.press('Escape');
    } finally {
      await removeValue(page, 'projects', code);
    }
  });
});
