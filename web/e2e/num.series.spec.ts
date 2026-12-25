import { expect, test } from '@playwright/test';
import { postEntry } from './support/api';
import { USERS, signIn } from './support/session';
import { openMenuEntry } from './support/menu';

test.describe('UC-NUM-001 List the number series of a year', () => {
  test('TC-NUM-001-01 series on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    // At least one journal number this year, whatever the stack already holds.
    const entry = await postEntry(page, `e2e series ${Date.now()}`);
    await openMenuEntry(page, 'number-series');
    await expect(page.getByRole('heading', { name: 'Series de numeración' })).toBeVisible();

    const journal = page.locator('tr[data-type="DI"]');
    await expect(journal).toContainText('Partida de diario');
    await expect(journal).toContainText(entry.number);
    // A type no document has used yet reads "—": the sales' credit notes (NCV), not built until slice 15d. Not VTA: since
    // T-PRICE stage 3 the workbench's e2e (inventory.pricing.spec.ts, run before this one) issues a sale in this company.
    await expect(page.locator('tr[data-type="NCV"]')).toContainText('—');
    // Every type of the catalogue (BR-NUM-001), the treasury's IN, EG and TB since increment 6a, purchasing's CO since 6c,
    // the customers' CLI since 7a, the sales' entry type VE since 7b-1, the journal's AP and RV since slice 12e, the quotes' COT
    // since slice 15a, the depreciation's entry type DEP since slice 19a stage 4, the opening loads of stock INI since slice 12f, the price batches MP since T-PRICE stage 2,
    // the assets' movements MAF since slice 19b, an asset's write-off's entry type BAJ since its stage 2 and the stock adjustments AJI
    // since slice 17-adj, the payments to SAT PSA since slice 14a, the cashiers' shortage repayments RF since slice 15b stage 5, and
    // the employees EMP since slice 14b stage 4, and the advances ANT and their refunds RAN since slice 14c-1, and the batches of pre-invoices FM since slice 21a, and the import files IMP since slice 16c.
    // Slice 20d: the payroll runs NOM and their entry type PL (two more rows); slice 22: the closing entry CI (one more); slice 15c: the customer notes NRC (one more); slice 20g: the payroll contribution payments PCS (one more), slice 14d-2: the supplier regularisation notes REG (one more), and the closing entry CI (slice 22, counted above with the entry types):
    // the 32 types of the catalogue before the sprint's slices plus their 12 (ANT, CI, EMP, FM, IMP, NCC, NOM, NRC, PCS, PL, RAN, REG), forty-four.
    // V338 HR-3: the file-change requests FI (forty-five); V338 HR-1: the personnel movements MOV (forty-six); the V338 wave end's thirteen (LOT, EXP and the association's eleven) make fifty-nine; UX-17: the employees' advances AEM (sixty); V344 T-REF 5b: the refunds to customers RCL (sixty-one).
    await expect(page.locator('tbody tr[data-type]')).toHaveCount(61);
    await expect(page.locator('tr[data-type="RCL"]')).toContainText('Reembolso a cliente');
    await expect(page.locator('tr[data-type="AEM"]')).toHaveCount(1);
    await expect(page.locator('tr[data-type="MOV"]')).toContainText('Movimiento de personal');
    await expect(page.locator('tr[data-type="LOT"]')).toContainText('Lote de pago de planilla');
    await expect(page.locator('tr[data-type="RH"]')).toContainText('Lote de retención por planilla');
    await expect(page.locator('tr[data-type="FI"]')).toContainText('Solicitud de cambio del expediente');
    await expect(page.locator('tr[data-type="CI"]')).toContainText('Asiento de cierre del ejercicio');
    await expect(page.locator('tr[data-type="NOM"]')).toContainText('Planilla');
    await expect(page.locator('tr[data-type="PCS"]')).toContainText('Pago de cuotas de nómina');
    // Slice 14d-1: the suppliers' credit notes NCC.
    await expect(page.locator('tr[data-type="NCC"]')).toContainText('Nota de crédito de proveedor');
    // Slice 14d-2: the suppliers' regularisation notes REG (forty-three).
    await expect(page.locator('tr[data-type="REG"]')).toContainText('Regularización de proveedor');
    await expect(page.locator('tr[data-type="PL"]')).toContainText('Partida de planilla');
    // Slice 15c: the customer regularisation notes NRC (one more row).
    await expect(page.locator('tr[data-type="NRC"]')).toContainText('Nota de regularización de cliente');
    await expect(page.locator('tr[data-type="FM"]')).toContainText('Lote de pre-facturas');
    await expect(page.locator('tr[data-type="IMP"]')).toContainText('Expediente de importación');
    await expect(page.locator('tr[data-type="ANT"]')).toContainText('Anticipo');
    await expect(page.locator('tr[data-type="RAN"]')).toContainText('Reintegro de anticipo');
    await expect(page.locator('tr[data-type="RF"]')).toContainText('Reintegro de faltante de caja');
    await expect(page.locator('tr[data-type="EMP"]')).toContainText('Empleado');
    await expect(page.locator('tr[data-type="PSA"]')).toContainText('Pago a SAT');
    await expect(page.locator('tr[data-type="TB"]')).toContainText('Partida de traslado bancario');
    await expect(page.locator('tr[data-type="VE"]')).toContainText('Partida de ventas');
    await expect(page.locator('tr[data-type="DEP"]')).toContainText('Partida de depreciación');
    await expect(page.locator('tr[data-type="INI"]')).toContainText('Carga inicial de inventario');
  });
});
