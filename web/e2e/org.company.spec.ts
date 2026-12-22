import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { menuIds, openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

const BASE = '/organizacion/empresa';
const dialog = (page: Page) => page.locator('mat-dialog-container');

interface EstablishmentJson {
  id: string;
  code: number;
  name: string;
  active: boolean;
  version: number;
}

interface CompanyJson {
  tradeName: string | null;
  vatRegime?: string | null;
  isrRegime?: string | null;
  version: number;
  establishments: EstablishmentJson[];
}

async function company(page: Page): Promise<CompanyJson> {
  return (await (await page.request.get('/api/v1/company')).json()) as CompanyJson;
}

/** A free establishment code from the top of the range down, clear of the seeded 1 and 2 (an establishment is never deleted). */
async function freeCode(page: Page): Promise<number> {
  const used = new Set((await company(page)).establishments.map((item) => item.code));
  for (let code = 999; code > 0; code--) if (!used.has(code)) return code;
  throw new Error('no free establishment code left');
}

test.describe('UC-ORG-001 Get the company profile and its establishments', () => {
  test('TC-ORG-001-01 "Empresa" on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'company');
    await expect(page).toHaveURL(/\/organizacion\/empresa/);
    await expect(page.getByRole('heading', { name: 'Empresa', level: 1 })).toBeVisible();

    // The seeded profile (db/seeds/130_demo_company_profiles.sql): synthetic names and NIT.
    const profile = page.getByTestId('company-profile');
    await expect(profile.getByLabel('Razón social')).toHaveValue('Empresa Demo, S.A.');
    await expect(profile.getByLabel('NIT')).not.toHaveValue('');
    await expect(profile.getByLabel('Dirección fiscal')).not.toHaveValue('');

    // Establishments 1 and 2, by code, each with the branches that issue under it.
    const table = page.getByTestId('establishments-table');
    await expect(table.locator('tbody tr').first()).toHaveAttribute('data-code', '1');
    await expect(table.locator('tr[data-code="1"]').getByTestId('establishment-branches')).toContainText('0101');
    await expect(table.locator('tr[data-code="2"]').getByTestId('establishment-state')).toContainText('Activo');
    await expect(table.locator('tr[data-code="2"]').getByTestId('establishment-branches')).not.toBeEmpty();

    // The auditor reads the profile through the API but has no "Empresa" in the menu (company.update, ADMIN only).
    await page.context().clearCookies();
    await signIn(page, USERS.auditor);
    expect(await menuIds(page)).not.toContain('company');
    await page.goto(BASE);
    await expect(page.getByRole('heading', { name: 'Sin acceso' })).toBeVisible();
  });
});

test.describe('UC-ORG-002 Change the company profile', () => {
  test('TC-ORG-002-01 save on screen', async ({ page }) => {
    // The second demo company, so the first company's profile the other specs read stays as seeded.
    await signIn(page, USERS.admin2);
    const before = await company(page);
    const name = `Nombre comercial e2e ${Date.now()}`;
    try {
      await page.goto(BASE);
      const profile = page.getByTestId('company-profile');
      await profile.getByLabel('Nombre comercial').fill(name);
      await page.getByTestId('save-profile').getByRole('button').click();
      await expect(page.getByText('Datos de la empresa guardados')).toBeVisible();

      await page.reload();
      await expect(page.getByTestId('company-profile').getByLabel('Nombre comercial')).toHaveValue(name);
    } finally {
      const now = await company(page);
      if (now.tradeName !== before.tradeName) {
        await page.request.patch('/api/v1/company', {
          data: { tradeName: before.tradeName },
          headers: await headers(page, { 'If-Match': `"${now.version}"` })
        });
      }
    }
  });
});

test.describe('UC-ORG-002 the regimes (revision UX-28)', () => {
  test('TC-ORG-002-12 the "Régimen fiscal" card on screen', async ({ page }) => {
    // The second demo company; a regime once set is never cleared, so the first company stays as seeded.
    await signIn(page, USERS.admin2);
    await page.goto(BASE);
    const card = page.getByTestId('company-regimes');
    await expect(card.getByRole('heading', { name: 'Régimen fiscal' })).toBeVisible();
    await card.getByTestId('regime-vat').getByRole('combobox').click();
    await page.getByRole('option', { name: 'General, 12 %' }).click();
    await card.getByTestId('regime-isr').getByRole('combobox').click();
    await page.getByRole('option', { name: 'Sobre las utilidades de actividades lucrativas' }).click();
    await card.getByTestId('save-regimes').getByRole('button').click();
    await expect(page.getByText('Régimen fiscal guardado')).toBeVisible();
    const saved = await company(page);
    expect(saved.vatRegime).toBe('GENERAL_12');
    expect(saved.isrRegime).toBe('UTILIDADES');

    // Set, a regime is changed to another value but never cleared: the select no longer offers "Sin declarar".
    await page.reload();
    await page.getByTestId('company-regimes').getByTestId('regime-vat').getByRole('combobox').click();
    await expect(page.getByRole('option', { name: 'Sin declarar' })).toHaveCount(0);
    await expect(page.getByRole('option', { name: 'Pequeño contribuyente' })).toBeVisible();
  });
});

test.describe('UC-ORG-003 Add an FEL establishment', () => {
  test('TC-ORG-003-01 add on screen', async ({ page }) => {
    // The second demo company: an establishment is never deleted, and no spec counts that company's establishments.
    await signIn(page, USERS.admin2);
    await page.goto(BASE);
    await page.getByTestId('new-establishment').getByRole('button').click();
    // The code proposed is the lowest free one; a spec takes one from the top of the range, clear of the seeded ones.
    await expect(dialog(page).getByLabel('Código')).not.toHaveValue('');
    const code = await freeCode(page);
    await dialog(page).getByLabel('Código').fill(String(code));
    await dialog(page).getByLabel('Nombre').fill(`Establecimiento e2e ${code}`);
    await dialog(page).getByLabel('Dirección').fill('Avenida e2e 1-23 zona 1');
    await dialog(page).getByRole('button', { name: 'Crear' }).click();
    await expect(page.getByText(`Establecimiento ${code} creado`)).toBeVisible();
    const row = page.getByTestId('establishments-table').locator(`tr[data-code="${code}"]`);
    await expect(row).toContainText(`Establecimiento e2e ${code}`);
    await expect(row.getByTestId('establishment-state')).toContainText('Activo');
  });
});

test.describe('UC-ORG-004 Change an establishment', () => {
  test('TC-ORG-004-01 edit and inactivate on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    const code = await freeCode(page);
    const created = await page.request.post('/api/v1/company/establishments', {
      data: { code, name: `Editable e2e ${code}`, address: 'Calle e2e 4-56 zona 9' },
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
    });
    expect(created.status()).toBe(201);

    await page.goto(BASE);
    const row = () => page.getByTestId('establishments-table').locator(`tr[data-code="${code}"]`);
    await row().getByTestId('edit-establishment').getByRole('button').click();
    await expect(dialog(page).getByLabel('Código')).toBeDisabled();
    await dialog(page).getByLabel('Nombre').fill(`Renombrado e2e ${code}`);
    await dialog(page).getByRole('button', { name: 'Guardar' }).click();
    await expect(page.getByText(`Establecimiento ${code} guardado`)).toBeVisible();
    await expect(row()).toContainText(`Renombrado e2e ${code}`);

    await row().getByTestId('toggle-establishment').getByRole('button').click();
    await dialog(page).getByRole('button', { name: 'Inactivar' }).click();
    await expect(page.getByText(`Establecimiento ${code} inactivado`)).toBeVisible();
    await expect(row().getByTestId('establishment-state')).toContainText('Inactivo');

    await row().getByTestId('toggle-establishment').getByRole('button').click();
    await expect(page.getByText(`Establecimiento ${code} reactivado`)).toBeVisible();
    await expect(row().getByTestId('establishment-state')).toContainText('Activo');
  });
});
