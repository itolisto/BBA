import { type Page, expect, test } from '@playwright/test';
import {
  type AssetJson,
  approveMovement,
  completeInvoiceAsset,
  movementsOf,
  recordAssetInvoice,
  requestMovement,
  settleMovements
} from './support/assets';
import { openMenuEntry } from './support/menu';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { voidInvoice } from './support/supplier-invoices';
import { personPage } from './support/suppliers';

// Slice 19b (UC-AST-011..015): "Traslados y bajas" in the first demo company. Each spec moves an asset of its own: the accountant
// (contador@: supplier_invoice.post, fixed_asset.move) records a one-laptop invoice and completes its asset at ASTRA Zona 12 ·
// Tecnología, starting next month, so no depreciation waits for it (BR-AST-018); the seeded opening assets the depreciation specs
// count are never moved. The accountant requests; the finance manager (finanzas@, fixed_asset.move) decides, never the requester
// (BR-APR-002). In `finally` the finance manager rejects what still waits and voids an approved write-off, then voids the invoice,
// which voids the asset (BR-AST-013).

/** What a spec created, for its `finally`: the invoice and the asset it gave. */
interface Own {
  invoiceId: string | null;
  assetId: string | null;
}

/** An `ACTIVO` asset of the spec's own, recorded and completed by [page]'s user (the accountant). */
async function ownAsset(page: Page, label: string, own: Own): Promise<AssetJson> {
  own.invoiceId = (await recordAssetInvoice(page, `${label} e2e ${Date.now()}`)).id;
  const asset = await completeInvoiceAsset(page, own.invoiceId);
  own.assetId = asset.id;
  return asset;
}

test.describe("UC-AST-011 Request an asset's movement", () => {
  test('TC-AST-011-11 a transfer requested on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const own: Own = { invoiceId: null, assetId: null };
    try {
      const asset = await ownAsset(page, 'Laptop traslado', own);
      await page.goto(`/activos-fijos/maestro/${asset.id}`);
      await page.getByTestId('transfer').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog).toContainText(`Trasladar ${asset.code}`);
      await expect(dialog.getByTestId('movement-from')).toContainText('ASTRA Zona 12');
      await pick(page, dialog, 'Sucursal destino', 'Escuintla');
      await pick(page, dialog, 'Centro de costo destino', 'Operaciones');
      await dialog.getByTestId('movement-reason').getByRole('textbox').fill('Prueba e2e: reasignado a Escuintla');
      await dialog.getByTestId('movement-save').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByText('Traslado solicitado. Queda por autorizar.')).toBeVisible();

      // The asset's page shows the waiting transfer and no longer offers a movement.
      await expect(page.getByTestId('pending-movement')).toContainText('Traslado');
      await expect(page.getByTestId('transfer')).toHaveCount(0);
      await expect(page.getByTestId('write-off')).toHaveCount(0);
      const [movement] = await movementsOf(page, asset.id);
      expect(movement.status).toBe('PENDIENTE');
      await expect(page.locator(`[data-testid="movement-row"][data-code="${movement.code}"]`)).toContainText('Pendiente de autorización');
    } finally {
      await settleMovements(finance, own.assetId);
      await voidInvoice(finance, own.invoiceId);
      await finance.context().close();
    }
  });
});

test.describe('UC-AST-012 List movements: the tray and the history', () => {
  test('TC-AST-012-05 the tray on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const own: Own = { invoiceId: null, assetId: null };
    try {
      const asset = await ownAsset(page, 'Laptop bandeja', own);
      const movement = await requestMovement(page, asset.id, 'TRASLADO');

      // The finance manager decides it.
      await openMenuEntry(finance, 'asset-movements');
      await expect(finance).toHaveURL(/\/activos-fijos\/movimientos$/);
      await expect(finance.getByTestId('tab-tray')).toContainText('Por autorizar');
      const row = finance.locator(`[data-testid="movement-row"][data-code="${movement.code}"]`);
      await expect(row).toContainText(asset.code);
      await expect(row.getByTestId('movement-destination')).toContainText('Escuintla');
      await expect(row.getByTestId('approve').locator('button')).toBeEnabled();
      await expect(row.getByTestId('reject').locator('button')).toBeEnabled();

      // Its requester sees the same row with both actions disabled and the reason.
      await page.goto('/activos-fijos/movimientos');
      const ownRow = page.locator(`[data-testid="movement-row"][data-code="${movement.code}"]`);
      await expect(ownRow.getByTestId('approve').locator('button')).toBeDisabled();
      await expect(ownRow.getByTestId('reject').locator('button')).toBeDisabled();
      await expect(ownRow.getByTestId('decide-barred')).toContainText('Usted solicitó este movimiento: debe decidirlo otra persona.');
    } finally {
      await settleMovements(finance, own.assetId);
      await voidInvoice(finance, own.invoiceId);
      await finance.context().close();
    }
  });
});

test.describe("UC-AST-013 Approve an asset's movement", () => {
  test('TC-AST-013-08 a transfer approved on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const own: Own = { invoiceId: null, assetId: null };
    try {
      const asset = await ownAsset(page, 'Laptop aprobada', own);
      const movement = await requestMovement(page, asset.id, 'TRASLADO');

      // "Por atender" leads to the tray (UC-REP-004).
      await finance.goto('/activos-fijos/movimientos?estado=PENDIENTE');
      const row = finance.locator(`[data-testid="movement-row"][data-code="${movement.code}"]`);
      await row.getByTestId('approve').click();
      await expect(finance.getByRole('dialog')).toContainText(`¿Aprobar el traslado ${movement.code}?`);
      await confirmDialog(finance, 'Aprobar');
      await expect(finance.getByText('Traslado aprobado.')).toBeVisible();
      await expect(row).toHaveCount(0);

      // The asset's page: its new location, and the movement in "Movimientos".
      await finance.goto(`/activos-fijos/maestro/${asset.id}`);
      await expect(finance.getByTestId('asset-data')).toContainText('Escuintla');
      await expect(finance.getByTestId('asset-data')).toContainText('Operaciones');
      const moved = finance.locator(`[data-testid="movement-row"][data-code="${movement.code}"]`);
      await expect(moved).toHaveAttribute('data-status', 'APROBADO');
      await expect(moved).toContainText('Aprobado');
      await expect(finance.getByTestId('pending-movement')).toHaveCount(0);
    } finally {
      await settleMovements(finance, own.assetId);
      await voidInvoice(finance, own.invoiceId);
      await finance.context().close();
    }
  });
});

test.describe("UC-AST-014 Reject an asset's movement", () => {
  test('TC-AST-014-04 a transfer rejected on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const own: Own = { invoiceId: null, assetId: null };
    try {
      const asset = await ownAsset(page, 'Laptop rechazada', own);
      const movement = await requestMovement(page, asset.id, 'TRASLADO');

      await openMenuEntry(finance, 'asset-movements');
      const row = finance.locator(`[data-testid="movement-row"][data-code="${movement.code}"]`);
      await row.getByTestId('reject').click();
      await expect(finance.getByRole('dialog')).toContainText('Motivo del rechazo');
      await confirmDialog(finance, 'Rechazar', 'Prueba e2e: destino equivocado');
      await expect(finance.getByText('Movimiento rechazado.')).toBeVisible();
      await expect(row).toHaveCount(0);

      await finance.getByTestId('tab-history').click();
      await expect(finance).toHaveURL(/\/activos-fijos\/movimientos\/historial$/);
      const rejected = finance.locator(`[data-testid="movement-row"][data-code="${movement.code}"]`);
      await expect(rejected.getByTestId('movement-status')).toHaveText('Rechazado');
      await expect(rejected.getByTestId('movement-reject-reason')).toHaveText('Prueba e2e: destino equivocado');
    } finally {
      await settleMovements(finance, own.assetId);
      await voidInvoice(finance, own.invoiceId);
      await finance.context().close();
    }
  });
});

test.describe('UC-AST-015 Void an approved write-off', () => {
  test('TC-AST-015-03 a write-off voided on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const own: Own = { invoiceId: null, assetId: null };
    try {
      const asset = await ownAsset(page, 'Laptop baja', own);
      const approved = await approveMovement(finance, await requestMovement(page, asset.id, 'BAJA'));
      expect(approved.status).toBe('APROBADO');
      expect(approved.writeOff?.entry?.number).toMatch(/^BAJ-/);

      // Its requester sees the asset written off and the void disabled with the reason (A2, BR-APR-007).
      await page.goto(`/activos-fijos/maestro/${asset.id}`);
      await expect(page.getByTestId('asset-status')).toHaveText('Baja');
      await expect(page.getByTestId('disposed-note')).toBeVisible();
      await expect(page.getByTestId('void-write-off').locator('button')).toBeDisabled();
      await expect(page.getByTestId('void-write-off-barred')).toContainText('Usted solicitó esta baja: debe anularla otra persona.');

      // The administrator voids it.
      await admin.goto(`/activos-fijos/maestro/${asset.id}`);
      await admin.getByTestId('void-write-off').click();
      const dialog = admin.getByRole('dialog');
      await expect(dialog).toContainText(`¿Anular la baja ${approved.code}?`);
      await expect(dialog).toContainText(approved.writeOff!.entry!.number);
      await confirmDialog(admin, 'Anular baja', 'Prueba e2e: el equipo apareció');
      await expect(admin.getByText('Baja anulada. El activo vuelve al registro.')).toBeVisible();
      await expect(admin.getByTestId('asset-status')).toHaveText('Activo');
      await expect(admin.locator(`[data-testid="movement-row"][data-code="${approved.code}"]`)).toHaveAttribute('data-status', 'ANULADO');
    } finally {
      await settleMovements(finance, own.assetId);
      await voidInvoice(finance, own.invoiceId);
      await finance.context().close();
      await admin.context().close();
    }
  });
});
