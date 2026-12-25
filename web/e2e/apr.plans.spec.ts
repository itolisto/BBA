import { expect, test } from '@playwright/test';
import { menuIds } from './support/menu';
import { USERS, signIn } from './support/session';

// UC-APR-001.

test('TC-APR-001-01 plans on screen', async ({ page }) => {
  await signIn(page, USERS.auditor);
  // The auditor reaches the plans from the menu, and in "Usuarios y perfiles" sees only the plans' two tabs.
  expect(await menuIds(page)).toContain('approval-plans');
  await page.goto('/usuarios/planes');
  const plans = page.getByTestId('approval-plans');
  // Twenty-three subjects (since V338 HR-3 a labour file's change, `PAYROLL_FILE_CHANGE`, one step by another holder of `payroll_change.approve`), every one of the engine's `SubjectType`: the seven of slices 23a and 12c, since slice 13a the reopening of a closed period (one step by another holder of
  // `period.reopen`), since slice 19b an asset's movement (one step by another holder of `fixed_asset.move`), since slice 18c a
  // budget version (one step by a holder of `budget.approve` other than its creator), and since slice 17-adj a stock adjustment (one
  // step by another holder of `stock_adjustment.approve`), and those the sprint of 2026-12-11 added: the year's closing entry (22), a
  // payroll run (20d), the regularisation notes of a supplier (14d-2) and of a customer (15c), an expense report (14c-2), a sale's
  // credit note (15d), an import file's close (16d) and a supplier's SAT payment (14a).
  // Then the three of V270: the store-credit matrix's version (A1), a budget segment (T-BUD B2, one step by a holder of `budget.approve`
  // who is none of its editors) and a pay change (T-PRL P3, one step by another holder of `payroll_change.approve`, BR-PRL-042).
  // Twenty-eight since V344's customer refund (`CUSTOMER_REFUND`, one step by another holder of `customer_refund.approve`, BR-SAL-051).
  // Twenty-seven since RUN-1's held case (`PAYROLL_HELD_CASE`), T-ASOC S4's credit (`ASOC_CREDIT`, one step by a holder of `association_credit.approve`), its release (`ASOC_RELEASE`, two signatures of two people holding a seat code) and T-ASOC S5's lot cancellation (`ASOC_LOT_CANCEL`, one step by a holder of `association_lot.approve` who is not the requester).
  // UX-29: the plans of modules the company does not use stay hidden (the association's three, here), with a line that says so and a switch.
  await expect(page.getByTestId('hidden-plans')).toContainText('3 planes de módulos que la empresa no usa están ocultos');
  await expect(plans.locator('[data-subject="ASOC_CREDIT"]')).toHaveCount(0);
  await expect(plans.locator('[data-subject]')).toHaveCount(25);
  await page.getByTestId('show-all-plans').getByRole('switch').click();
  await expect(plans.locator('[data-subject]')).toHaveCount(28);
  await expect(plans.locator('[data-subject="ASOC_CREDIT"]').getByTestId('plan-unused')).toContainText('Sin uso en esta empresa');
  await expect(plans.locator('[data-subject="PAYROLL"]')).toContainText('Planilla de nómina');
  // T-PRL P1 (BR-APR-001): the run's round has two steps after the submission, as the supplier's: the accountant validates it
  // (`payroll.review`) and another person approves it (`payroll.approve`); closing and paying are payroll's own checks, not steps.
  const payroll = plans.locator('[data-subject="PAYROLL"]');
  await expect(payroll.locator('[data-tier="0"] li')).toHaveCount(2);
  await expect(payroll.locator('li[data-kind="VALIDATE"]')).toContainText('Revisar planilla');
  await expect(payroll.locator('li[data-kind="APPROVE"]')).toContainText('Aprobar planilla');
  const change = plans.locator('[data-subject="PAYROLL_CHANGE"]');
  await expect(change).toContainText('Cambio de pago de un empleado');
  await expect(change.locator('[data-tier="0"] li')).toHaveCount(1);
  await expect(change.locator('li[data-kind="APPROVE"]')).toContainText('Aprobar cambios de planilla');
  // V338 HR-3 (BR-PRL-077): the change of a labour file, one step by another holder of `payroll_change.approve`.
  const fileChange = plans.locator('[data-subject="PAYROLL_FILE_CHANGE"]');
  await expect(fileChange).toContainText('Cambio del expediente laboral');
  await expect(fileChange.locator('[data-tier="0"] li')).toHaveCount(1);
  await expect(fileChange.locator('li[data-kind="APPROVE"]')).toContainText('Aprobar cambios de planilla');
  // T-ASOC S4 and S5: the credit (one step, `association_credit.approve`), the release (two steps, two people with a seat) and the lot's
  // cancellation (one step, `association_lot.approve`).
  const credit = plans.locator('[data-subject="ASOC_CREDIT"]');
  await expect(credit).toContainText('Crédito de un asociado');
  await expect(credit.locator('[data-tier="0"] li')).toHaveCount(1);
  await expect(credit.locator('li[data-kind="APPROVE"]')).toContainText('Aprobar créditos de la Asociación');
  await expect(plans.locator('[data-subject="ASOC_RELEASE"]')).toContainText('Liberación de un crédito aprobado');
  const lotCancel = plans.locator('[data-subject="ASOC_LOT_CANCEL"]');
  await expect(lotCancel).toContainText('Anulación de un lote de descuentos');
  await expect(lotCancel.locator('li[data-kind="APPROVE"]')).toContainText('Aprobar lotes de la Asociación');
  await expect(plans.locator('[data-subject="FIXED_ASSET_MOVEMENT"]')).toContainText('Movimiento de activo fijo');
  await expect(plans.locator('[data-subject="STOCK_ADJUSTMENT"]')).toContainText('Ajuste de inventario');
  await expect(plans.locator('[data-subject="PERIOD_REOPEN"]')).toContainText('Reapertura de un período contable cerrado');
  await expect(plans.locator('[data-subject="BUDGET"]')).toContainText('Versión del presupuesto anual');
  await expect(plans.locator('[data-subject="BUDGET_SEGMENT"]')).toContainText('Segmento del presupuesto anual');
  const refund = plans.locator('[data-subject="CUSTOMER_REFUND"]');
  await expect(refund.locator('[data-tier="0"] li')).toHaveCount(1);
  // V270 build, slice A1 (TC-APR-001-06): the store-credit matrix's plan, from `partners`.
  await expect(plans.locator('[data-subject="STORE_CREDIT_MATRIX"]')).toContainText('Versión de la matriz de cuotas de crédito de tienda');
  await expect(page.getByRole('tab', { name: 'Usuarios', exact: true })).toHaveCount(0);

  // AUTH-04, AUTH-03, AUTH-05: the header follows the tab, a step with no permission says who signs, plans sit under their module and
  // the rule every document follows opens the page.
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Planes de autorización');
  await expect(page.getByText('Los pasos que exige cada documento antes de surtir efecto')).toBeVisible();
  await expect(plans.locator('[data-subject="ASOC_RELEASE"]').getByTestId('unnamed-step').first()).toContainText(
    'Presidencia, Vicepresidencia o Tesorería'
  );
  await expect(page.getByTestId('segregation-general')).toContainText('El administrador');

  // The purchase order: three tiers of its total, one step up to Q 25,000.00 since R3 (slice 12c), two above.
  const order = plans.locator('[data-subject="PURCHASE_ORDER"]');
  await expect(order.locator('[data-tier="0"]')).toContainText('Hasta Q 5,000.00');
  await expect(order.locator('[data-tier="1"]')).toContainText('De Q 5,000.01 a Q 25,000.00');
  await expect(order.locator('[data-tier="2"]')).toContainText('Más de Q 25,000.00');
  await expect(order.locator('[data-tier="0"] li')).toHaveCount(1);
  await expect(order.locator('[data-tier="1"] li')).toHaveCount(1);
  await expect(plans.locator('[data-subject="SUPPLIER_INVOICE"]')).toContainText('Cualquier monto');
  await expect(order.locator('[data-tier="2"] li[data-kind="APPROVE"]')).toContainText('Aprobar sin límite órdenes de compra');
  await expect(plans.locator('[data-subject="PAYMENT"]')).toContainText('Cualquier monto');

  // The module filter (AUTH-05): the plans cut to one module, in the URL.
  await expect(page.locator('[data-module="inventory"] [data-subject]')).toHaveCount(2);
  await page.getByTestId('module-filter').getByRole('combobox').click();
  await page.getByRole('option', { name: 'Inventarios' }).click();
  await expect(page).toHaveURL(/modulo=inventory/);
  await expect(page.locator('[data-subject]')).toHaveCount(2);

  // Segregation: each plan's bars, then the rules every document follows.
  await page.goto('/usuarios/segregacion');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Segregación de funciones');
  const segregation = page.getByTestId('segregation');
  await expect(segregation.locator('[data-subject="PURCHASE_ORDER"] [data-bar="VALIDATOR_NOT_REJECT_AT_APPROVAL"]')).toBeVisible();
  await expect(segregation.locator('[data-subject="SUPPLIER"] [data-bar]')).toHaveCount(7);
  await expect(page.getByTestId('segregation-general')).toContainText('no lo anula');
  await expect(page.getByTestId('segregation-general')).toContainText('El administrador');
});
