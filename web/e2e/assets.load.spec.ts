import { expect, test } from '@playwright/test';
import { voidAssets } from './support/assets';
import { todayGT } from './support/purchase-orders';
import { USERS, signIn, signInTo } from './support/session';

// UC-AST-006, the opening load, as the second demo company's administrator (admin2@), whose register the specs may change: an asset
// is never deleted, so the two loaded here are voided in `finally` (UC-AST-005 A2) by the ids of the 201 answer, by the external
// accountant (externo@, ADMIN of that company): the loader does not void what it loaded (UC-AST-005 E13, BR-APR-007; the user's
// decision 2026-12-08), and the loader's page shows "Anular" disabled with the reason. The rows hold no period: one is fully
// depreciated, the other starts next month (UC-AST-006 A1, A2), so the second company's periods do not matter.

const HEADER =
  'clase,descripcion,serie,custodio,codigo_anterior,referencia,fecha_adquisicion,costo,depreciacion_acumulada,depreciado_hasta,mes_inicio,tasa,sucursal,centro_costo,linea_negocio';

function nextMonth(today: string): string {
  const [year, month] = today.split('-').map(Number);
  return month === 12 ? `01/${year + 1}` : `${String(month + 1).padStart(2, '0')}/${year}`;
}

function file(name: string, lines: string[]): { name: string; mimeType: string; buffer: Buffer } {
  return { name, mimeType: 'text/csv', buffer: Buffer.from([HEADER, ...lines].join('\r\n') + '\r\n', 'utf-8') };
}

test.describe('UC-AST-006 Load existing assets', () => {
  test('TC-AST-006-01 and TC-AST-005-16 load a CSV on screen; the loader may not void it', async ({ page, browser }) => {
    await signIn(page, USERS.admin2);
    const run = `E2E-${Date.now()}`;
    const today = todayGT();
    const acquired = today.split('-').reverse().join('/');
    const rows = [
      `MOB,Archivo ${run},,Bodega,,,${acquired},1500.00,,,${nextMonth(today)},,0101,01,`,
      `COMP,Impresora ${run},SN-${run},,,,15/01/2020,1000.00,1000.00,12/2022,01/2020,,0101,01,`
    ];
    const loaded: string[] = [];
    try {
      await page.goto('/activos-fijos/maestro');
      await page.getByTestId('to-load').click();
      await expect(page).toHaveURL(/\/activos-fijos\/carga-inicial$/);
      const upload = page.locator('input[type=file]');

      // A row with an unknown class is marked, and "Cargar" stays disabled.
      await upload.setInputFiles(
        file('activos-mal.csv', [rows[0], `XX,Otro ${run},,,,,${acquired},10.00,,,${nextMonth(today)},,0101,01,`])
      );
      const marked = page.locator('[data-testid="load-row"][data-marked="true"]');
      await expect(marked).toHaveCount(1);
      await expect(marked.getByTestId('row-issues')).toContainText('Clase: no es una clase de la empresa.');
      await expect(page.getByTestId('load-submit').getByRole('button')).toBeDisabled();

      await upload.setInputFiles(file('activos-iniciales.csv', rows));
      await expect(page.getByTestId('load-row')).toHaveCount(2);
      await expect(page.locator('[data-testid="load-row"][data-marked="true"]')).toHaveCount(0);
      await expect(page.getByTestId('load-count')).toHaveText('2');
      await expect(page.getByTestId('load-cost')).toHaveText('2,500.00');
      const answer = page.waitForResponse((response) => response.url().endsWith('/api/v1/fixed-assets/opening-load'));
      await page.getByTestId('load-submit').click();
      const created = await answer;
      expect(created.status()).toBe(201);
      loaded.push(...((await created.json()) as { items: { id: string }[] }).items.map((item) => item.id));
      await expect(page.getByText('Se cargaron 2 activos.')).toBeVisible();
      await expect(page).toHaveURL(/\/activos-fijos\/maestro$/);

      await page.getByTestId('asset-search').getByRole('searchbox').fill(run.toLowerCase());
      await expect(page.getByTestId('asset-row')).toHaveCount(2);

      // TC-AST-005-16: the loader sees "Anular" disabled with the reason.
      await page.goto(`/activos-fijos/maestro/${loaded[0]}`);
      await expect(page.getByTestId('void').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('void-barred')).toContainText('Usted lo cargó: debe anularlo otra persona.');
    } finally {
      const context = await browser.newContext();
      const other = await context.newPage();
      try {
        await signInTo(other, USERS.external, 'Otra Empresa Demo, S.A.');
        await voidAssets(other, loaded);
      } finally {
        await context.close();
      }
    }
  });
});
