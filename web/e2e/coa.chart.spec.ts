import { type Page, expect, test } from '@playwright/test';
import { ORIGINAL, accountByCode, accountsOf, headers, postEntry, restoreSettings } from './support/api';
import { USERS, signIn } from './support/session';
import { openMenuEntry } from './support/menu';
import { WEB_URL } from './support/stack';

const rail = (page: Page) => page.getByRole('group', { name: 'Familias de cuentas' });
const tree = (page: Page) => page.getByRole('tree', { name: 'Cuentas' });
const row = (page: Page, code: string) =>
  tree(page)
    .getByRole('treeitem')
    .filter({ has: page.locator('.code', { hasText: new RegExp(`^${code}$`) }) });
const card = (page: Page) => page.getByTestId('account-card');

async function openChart(page: Page): Promise<void> {
  await signIn(page, USERS.admin);
  await openMenuEntry(page, 'chart-of-accounts');
  await expect(card(page)).toBeVisible();
}

test.describe('UC-COA-006 and UC-COA-007 System accounts', () => {
  test('TC-COA-006-01 system accounts on screen', async ({ page }) => {
    await openChart(page);
    await page.getByTestId('open-system-accounts').click();
    await expect(page.getByRole('heading', { name: 'Cuentas del sistema', level: 1 })).toBeVisible();
    const table = page.getByTestId('system-accounts');
    // 7d (UC-COA-006): CASH_DIFFERENCE (since the 7d fix round on the seeded provisional 613010108, pending a-32) and
    // CARD_RECEIVABLES (112010103); 10a stage 2: fourteen roles; since the fix round of 10a CARD_FEES on V41's 613010104 (a-33);
    // slice T-SUP: fifteen, SUPPLIERS_FOREIGN; slice 19b stage 2: sixteen, ASSET_WRITE_OFF on V41's 613010106 (a-70 a);
    // slice 17-adj: seventeen, INVENTORY_ADJUSTMENT (R-11 a); slice 19c: nineteen, ASSET_SALE_REVENUE and ASSET_SALE_COST (a-70 a);
    // slice 17-rest stage 5: twenty, FUEL_IDP (provisional on a-66); slice 15b stage 4: twenty-two, CASH_SHORTAGE_RECEIVABLE and
    // CASH_OVERAGE (provisional on a-32); slice 14h: twenty-seven, the five tax roles (provisional on N-9);
    // slice 14c-1: twenty-eight, ADVANCES on V41's 112040105 (provisional on a-52); slice 14e: twenty-nine, CASH_IN_TRANSIT;
    // slice 14f: CUSTOMER_ADVANCES and VAT_WITHHELD_RECEIVED (provisional on a-63 and a-39); slice 20d: the sixteen payroll roles
    // (provisional on a-71 a, a-72 a): forty-seven; slice 16c: forty-eight, DUCA_PAYABLE; slice 22: forty-nine, YEAR_RESULT on 311040101 (provisional on a-55); slice 14d-1: fifty, SUPPLIER_DEBIT_BALANCES on the provisional 112040112 (BR-PAY-049); T-PRL P2: fifty-one, PAYROLL_ADVANCES on the provisional 112040113 (D-1 b); T-PRL P3: fifty-four, PAYROLL_COMMISSIONS on V41's 612010102, EMPLOYEE_LOANS on 112040101 and ASSOCIATION_FEES_PAYABLE on 211020301; T-PRL-RUN RUN-4: fifty-five, JUDICIAL_WITHHOLDINGS_PAYABLE on the provisional 211020113; T-REF stage 4: fifty-six, CUSTOMER_REFUNDS_PAYABLE on the provisional 211020114 (BR-SAL-050).
    await expect(table.locator('tr[data-role]')).toHaveCount(56);
    // T-REF stage 4: what is owed back to a customer on the provisional 211020114 (seed 070, BR-SAL-050).
    await expect(table.locator('tr[data-role="CUSTOMER_REFUNDS_PAYABLE"]').getByTestId('role-account')).toContainText('211020114');
    // T-PRL-RUN RUN-4: a court-ordered withholding on the provisional 211020113 (seed 070, BR-PRL-058).
    await expect(table.locator('tr[data-role="JUDICIAL_WITHHOLDINGS_PAYABLE"]').getByTestId('role-account')).toContainText('211020113');
    // Slice 14f: a customer's advance on the provisional 211020111, the IVA a customer withholds on V41's 112020106 (seed 070).
    await expect(table.locator('tr[data-role="CUSTOMER_ADVANCES"]').getByTestId('role-account')).toContainText('211020111');
    await expect(table.locator('tr[data-role="VAT_WITHHELD_RECEIVED"]').getByTestId('role-account')).toContainText('112020106');
    // Slice 14e: a cash deposit waits on the provisional 111020115 until treasury confirms it (seed 070, conflict #19, BR-POS-015).
    await expect(table.locator('tr[data-role="CASH_IN_TRANSIT"]').getByTestId('role-account')).toContainText('111020115');
    await expect(table.locator('tr[data-role="CASH"]').getByTestId('role-account')).toContainText('111010101');
    await expect(table.locator('tr[data-role="CASH"]').getByTestId('role-account')).toContainText('Caja Tienda');
    // Slice 14a: the ISR withheld at a supplier's payment on 211020204 (seed 070; a-01 c, BR-PAY-005).
    await expect(table.locator('tr[data-role="ISR_WITHHELD"]').getByTestId('role-account')).toContainText('211020204');
    await expect(table.locator('tr[data-role="CASH_DIFFERENCE"]').getByTestId('role-account')).toContainText('613010108');
    await expect(table.locator('tr[data-role="CARD_RECEIVABLES"]').getByTestId('role-account')).toContainText('112010103');
    await expect(table.locator('tr[data-role="CARD_FEES"]').getByTestId('role-account')).toContainText('613010104');
    // Slice T-SUP: an EXTERIOR supplier's payables on V41's 211010105 (seed 070, provisional).
    await expect(table.locator('tr[data-role="SUPPLIERS_FOREIGN"]').getByTestId('role-account')).toContainText('211010105');
    // Slice 17-adj: an approved adjustment's counterpart on the provisional 612010160 (seed 070, R-11 a, c-53 a).
    await expect(table.locator('tr[data-role="INVENTORY_ADJUSTMENT"]').getByTestId('role-account')).toContainText('612010160');
    // Slice 19c: a sold asset's price and its book value, on V41's 421010101 and 511020801 (seed 070, provisional on a-70 a).
    await expect(table.locator('tr[data-role="ASSET_SALE_REVENUE"]').getByTestId('role-account')).toContainText('421010101');
    await expect(table.locator('tr[data-role="ASSET_SALE_COST"]').getByTestId('role-account')).toContainText('511020801');
    // Slice 17-rest stage 5: a fuel purchase's IDP on the provisional 612010161 (seed 070, a-66, BR-TAX-030; the user, 2026-12-10).
    await expect(table.locator('tr[data-role="FUEL_IDP"]').getByTestId('role-account')).toContainText('612010161');
    // Slice 15b stage 4: a shortage put on the cashier on the provisional 112040111, an overage on the provisional 421010105 (seed 070,
    // a-32, BR-POS-013).
    await expect(table.locator('tr[data-role="CASH_SHORTAGE_RECEIVABLE"]').getByTestId('role-account')).toContainText('112040111');
    await expect(table.locator('tr[data-role="CASH_OVERAGE"]').getByTestId('role-account')).toContainText('421010105');
    // Slice 14h: the five tax roles on V41's own accounts (seed 070, provisional on N-9; BR-TAX-026).
    await expect(table.locator('tr[data-role="ISR_PAYABLE"]').getByTestId('role-account')).toContainText('211020202');
    await expect(table.locator('tr[data-role="ISR_ANNUAL_PAYABLE"]').getByTestId('role-account')).toContainText('211020205');
    await expect(table.locator('tr[data-role="ISR_PREPAYMENT"]').getByTestId('role-account')).toContainText('112020103');
    await expect(table.locator('tr[data-role="ISO_PAYABLE"]').getByTestId('role-account')).toContainText('211020209');
    await expect(table.locator('tr[data-role="VAT_SPECIAL_WITHHELD"]').getByTestId('role-account')).toContainText('211020206');
    await expect(table.locator('tr[data-role="ADVANCES"]').getByTestId('role-account')).toContainText('112040105');
  });

  test('TC-COA-006-05 read only for a reader', async ({ page }) => {
    await signIn(page, USERS.auditor);
    await page.goto('/contabilidad/cuentas-del-sistema');
    const table = page.getByTestId('system-accounts');
    await expect(table.locator('tr[data-role="SALES"]').getByTestId('role-account')).toContainText('411010101');
    await expect(table.getByTestId('change')).toHaveCount(0);
  });

  test('TC-COA-007-01 change on screen', async ({ page }) => {
    await openChart(page);
    await page.goto('/contabilidad/cuentas-del-sistema');
    const row = page.getByTestId('system-accounts').locator('tr[data-role="SALES_RETURNS"]');
    await expect(row.getByTestId('role-account')).toContainText('411010501');
    try {
      await row.getByTestId('change').click({ timeout: 8_000 });
      const dialog = page.locator('mat-dialog-container');
      const box = dialog.getByRole('combobox');
      // The dialog's box shows the role's account once its bindings ran: typing before its first change detection reached an
      // autocomplete without its panel ("undefined instance of mat-autocomplete", seen in every e2e run until 2026-11-28).
      await expect(box).toHaveValue(/^411010501 /);
      // One role per account (UC-COA-007 E7, the 7d fix round): the sales role's own account is refused, so another one is chosen.
      await box.fill('ventas de abarrotes');
      await page.getByRole('option').filter({ hasText: '411010101' }).click({ timeout: 8_000 });
      await dialog.getByRole('button', { name: 'Guardar' }).click({ timeout: 8_000 });
      await expect(dialog).toContainText('La cuenta 411010101 ya es la cuenta del sistema de');
      await box.fill('descuento sobre ventas souvenir');
      await page.getByRole('option').filter({ hasText: '411010502' }).click({ timeout: 8_000 });
      await dialog.getByRole('button', { name: 'Guardar' }).click({ timeout: 8_000 });
      await expect(page.getByText('Se guardó la cuenta del sistema.')).toBeVisible();
      await expect(row.getByTestId('role-account')).toContainText('411010502');

      // Grouping accounts are not offered.
      await row.getByTestId('change').click({ timeout: 8_000 });
      await expect(box).toHaveValue(/^411010502 /);
      await box.fill('11101');
      // The list is open with the typed text (a match of the search would show here), and no grouping account is in it.
      await expect(page.getByRole('option').first()).toBeVisible();
      await expect(page.getByRole('option').filter({ hasText: /^\s*11101\s/ })).toHaveCount(0);
      await box.fill('descuento sobre ventas de abarrotes');
      await page.getByRole('option').filter({ hasText: '411010501' }).click({ timeout: 8_000 });
      await dialog.getByRole('button', { name: 'Guardar' }).click({ timeout: 8_000 });
      await expect(row.getByTestId('role-account')).toContainText('411010501');
    } finally {
      const items = (
        (await (await page.request.get('/api/v1/system-accounts')).json()) as {
          items: { role: string; version: number; account: { code: string } | null }[];
        }
      ).items;
      const item = items.find((entry) => entry.role === 'SALES_RETURNS')!;
      if (item.account?.code !== '411010501') {
        const original = await accountByCode(page, '411010501', 'INCOME');
        await page.request.put('/api/v1/system-accounts/SALES_RETURNS', {
          data: { accountId: original.id },
          headers: await headers(page, { 'If-Match': `"${item.version}"` })
        });
      }
    }
  });
});

test.describe('UC-COA-001 List account families', () => {
  test('TC-COA-001-01 drawers with counts', async ({ page }) => {
    await openChart(page);
    await expect(rail(page).getByRole('button')).toHaveCount(7);
    const catalogue = rail(page).getByRole('button').first();
    await expect(catalogue).toContainText('Catálogo');
    // The V41 catalogue's 364 accounts (251 posting) plus the provisional "Diferencias de caja" 613010108 the seeds add (7d fix round);
    // CARD_FEES names V41's own 613010104 since the fix round of 10a, so the seeds no longer add 613010109. Since T-AR the seeds add
    // the provisional receivables account 112010107 (an asset) as well, and since slice 17-adj the provisional "Ajuste de inventario de
    // mermas y regalías" 612010160 (R-11 a), and since slice 17-rest stage 5 the provisional "IDP sobre combustibles" 612010161 (a-66),
    // and since slice 15b stage 4 the provisional 112040111 (an asset) and 421010105 (a-32), and since slice 20b the provisional
    // "Servicios de seguridad" 411020112 (income), the demo's service item's sales account, and since slice 14f the provisional
    // "Anticipos de clientes" 211020111 (a liability, a-63 a), and since slice 14d-1 the provisional "Saldos a favor con proveedores"
    // 112040112 (an asset, BR-PAY-049), and since slice 20g the provisional "Cuota IRTRA por pagar" 211020112 (a liability, role
    // IRTRA_PAYABLE; the Activo drawer is unchanged), and since T-PRL P2 the provisional "Anticipos de nómina" 112040113 (an asset, role
    // PAYROLL_ADVANCES, D-1 b), and since T-PRL-RUN RUN-4 the provisional "Retenciones judiciales por pagar" 211020113 (a liability, role
    // JUDICIAL_WITHHOLDINGS_PAYABLE; the Activo drawer is unchanged), and since T-REF stage 4 the provisional "Reembolsos a clientes por
    // pagar" 211020114 (a liability, role CUSTOMER_REFUNDS_PAYABLE, BR-SAL-050).
    await expect(catalogue).toContainText('377 cuentas · 264 de movimiento');
    await expect(rail(page).getByRole('button', { name: /Activo/ })).toContainText('128 cuentas · 90 de movimiento');
  });
});

test.describe('UC-COA-002 List the accounts of a family', () => {
  test('TC-COA-002-01 tree of the default drawer', async ({ page }) => {
    await openChart(page);
    await expect(rail(page).getByRole('button', { name: /Activo/ })).toHaveAttribute('aria-pressed', 'true');
    const selected = tree(page).locator('[role="treeitem"][aria-selected="true"]');
    await expect(selected).toContainText('111010101');
    await expect(selected).toContainText('Caja Tienda');
    await expect(selected).toHaveAttribute('aria-level', '6');
    await expect(card(page).getByRole('heading', { name: 'Caja Tienda' })).toBeVisible();
    const levels = await tree(page)
      .getByRole('treeitem')
      .evaluateAll((items) => [...new Set(items.map((item) => item.getAttribute('aria-level')))].sort());
    expect(levels).toEqual(['1', '2', '3', '4', '5', '6']);
  });

  test('TC-COA-002-09 search keeps ancestors', async ({ page }) => {
    await openChart(page);
    const requests: string[] = [];
    page.on('request', (request) => {
      if (request.url().includes('/api/')) requests.push(request.url());
    });
    const search = page.getByLabel('Buscar por código o nombre');
    const codes = async (text: string): Promise<string[]> => {
      await search.fill(text);
      await expect(tree(page).getByRole('treeitem').first()).toBeVisible();
      await page.waitForTimeout(400); // the search box waits 300 ms after typing
      return tree(page).locator('.code').allTextContents();
    };
    const plain = await codes('caja');
    expect(plain).toContain('111010101');
    expect(plain.slice(0, 3)).toEqual(['1', '11', '111']);
    const expandable = tree(page).locator('[role="treeitem"][aria-expanded]');
    expect(await expandable.evaluateAll((items) => items.every((item) => item.getAttribute('aria-expanded') === 'true'))).toBe(true);
    expect(await codes('CAJA')).toEqual(plain);
    expect(await codes('cájá')).toEqual(plain);
    expect(requests).toEqual([]);
  });

  test('TC-COA-002-10 inactive account is marked', async ({ page }) => {
    await openChart(page);
    await rail(page)
      .getByRole('button', { name: /Ingresos/ })
      .click();
    await page.getByLabel('Buscar por código o nombre').fill('4110103');
    await expect(row(page, '4110103')).toContainText('Inactiva');
    await expect(row(page, '411010301')).not.toContainText('Inactiva');
  });
});

test.describe('UC-COA-003 Get one account', () => {
  test('TC-COA-003-01 card from a direct link', async ({ page }) => {
    await signIn(page, USERS.admin);
    const cash = await accountByCode(page, '111010101', 'ASSET');
    await page.goto(`/contabilidad/plan-de-cuentas?cuenta=${cash.id}`);
    await expect(card(page).getByRole('heading', { name: 'Caja Tienda' })).toBeVisible();
    await expect(rail(page).getByRole('button', { name: /Activo/ })).toHaveAttribute('aria-pressed', 'true');
    await expect(row(page, '111010101')).toHaveAttribute('aria-selected', 'true');
    // An account that is not the drawer's default opens its own drawer and path too.
    const supplier = await accountByCode(page, '211010101', 'LIABILITY');
    await page.goto(`/contabilidad/plan-de-cuentas?cuenta=${supplier.id}`);
    await expect(card(page).getByRole('heading', { name: supplier.name })).toBeVisible();
    await expect(rail(page).getByRole('button', { name: /Pasivo/ })).toHaveAttribute('aria-pressed', 'true');
    await expect(row(page, '211010101')).toHaveAttribute('aria-selected', 'true');
  });

  test('TC-COA-003-08 balance, the catalogue note and the reports from the card', async ({ page }) => {
    await signIn(page, USERS.admin);
    // An entry on the cash account this month: it has a balance whatever the other specs posted.
    await postEntry(page, `e2e saldo ${Date.now()}`);
    const cash = await accountByCode(page, '111010101', 'ASSET');
    await page.goto(`/contabilidad/plan-de-cuentas?cuenta=${cash.id}`);
    await expect(card(page).getByRole('heading', { name: 'Caja Tienda' })).toBeVisible();
    // The balance at the end of the month, with its side in words, and on the tree row of the account.
    await expect(card(page)).toContainText(/Saldo al cierre de \p{L}+ de \d{4}/u);
    await expect(card(page)).toContainText(/\d\.\d{2} (deudor|acreedor)/);
    await expect(row(page, '111010101').getByTestId('row-balance')).toBeVisible();
    // "Ver libro mayor" opens the general ledger of the account.
    await card(page).getByRole('button', { name: 'Ver libro mayor' }).click();
    await expect(page).toHaveURL(new RegExp(`/reportes/libro-mayor\\?cuenta=${cash.id}`));
    await expect(page.getByTestId('ledger-account')).toContainText('111010101');

    // The official catalogue's note, on the one account whose level above is missing.
    const tyres = await accountByCode(page, '113020201', 'ASSET');
    await page.goto(`/contabilidad/plan-de-cuentas?cuenta=${tyres.id}`);
    await expect(card(page).getByTestId('source-note')).toContainText('No figura la cuenta inmediata 1130202');
    // A grouping account has no ledger of its own, but the journal book and the trial balance are there.
    await row(page, '11302').click();
    await expect(card(page).getByRole('button', { name: 'Ver libro mayor' })).toHaveCount(0);
    await card(page).getByRole('button', { name: 'Balanza de comprobación' }).click();
    await expect(page.getByRole('heading', { name: 'Balanza de comprobación' })).toBeVisible();
  });

  test('TC-COA-003-10 lines on the card', async ({ page }) => {
    await signIn(page, USERS.admin);
    await postEntry(page, `e2e movimientos ${Date.now()}`);
    const accounts = await accountsOf(page, 'ASSET');
    const cash = accounts.find((account) => account.code === '111010101')!;
    const under = accounts.filter((account) => account.code.startsWith('1110101')).reduce((sum, account) => sum + account.lineCount, 0);
    const lines = (scope: Page) =>
      card(scope).locator('dt', { hasText: 'Movimientos registrados' }).locator('xpath=following-sibling::dd[1]');
    const count = (value: number): string => new Intl.NumberFormat('es-GT').format(value);

    await page.goto(`/contabilidad/plan-de-cuentas?cuenta=${cash.id}`);
    await expect(card(page).getByRole('heading', { name: 'Caja Tienda' })).toBeVisible();
    expect(cash.lineCount).toBeGreaterThan(0);
    await expect(lines(page)).toHaveText(count(cash.lineCount));
    // A grouping account has no lines of its own: the card shows the total of its sub-accounts.
    await row(page, '1110101').click();
    await expect(card(page).getByRole('heading', { name: 'CAJA GENERAL' })).toBeVisible();
    await expect(lines(page)).toHaveText(count(under));
  });

  test('UC-COA-003 E1 an unknown account shows the not-found state', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto('/contabilidad/plan-de-cuentas?cuenta=0193a5c2-0000-7000-8000-000000000000');
    await expect(page.getByTestId('account-not-found')).toContainText('No se encontró el registro.');
  });
});

test.describe('UC-COA-004 Update an account', () => {
  test('TC-COA-004-01 save settings from the card', async ({ page }) => {
    await openChart(page);
    try {
      await row(page, '111010102').click();
      await expect(card(page).getByRole('heading', { name: 'Caja general' })).toBeVisible();
      await card(page).getByRole('switch', { name: 'Exigir centro de costo' }).click();
      await card(page).getByRole('button', { name: 'Guardar cambios' }).click();
      await expect(page.getByText('Se guardaron los cambios de la cuenta.')).toBeVisible();
      await expect(row(page, '111010102')).toContainText('Auto');
      await page.reload();
      await row(page, '111010102').click();
      await expect(card(page).getByRole('switch', { name: 'Exigir centro de costo' })).toBeChecked();
    } finally {
      await restoreSettings(page, '111010102', 'ASSET', ORIGINAL);
    }
  });

  test('TC-COA-004-20 defaults on the card', async ({ page }) => {
    await openChart(page);
    try {
      await row(page, '111010102').click();
      await expect(card(page).getByRole('heading', { name: 'Caja general' })).toBeVisible();
      // The empty select's floating label covers it: the click goes to the field, as a person's does.
      await card(page).getByTestId('defaultCostCenterId').click();
      // Active values only: an option per active cost centre, and "Según operación" for none.
      await page.getByRole('option', { name: '02 · Ventas' }).click();
      await card(page).getByRole('button', { name: 'Guardar cambios' }).click();
      await expect(page.getByText('Se guardaron los cambios de la cuenta.')).toBeVisible();
      await expect(row(page, '111010102')).toContainText('Auto');
      await page.reload();
      await row(page, '111010102').click();
      await expect(card(page).getByLabel('Centro de costo predeterminado')).toContainText('02 · Ventas');
    } finally {
      const account = await accountByCode(page, '111010102', 'ASSET');
      await page.request.patch(`/api/v1/accounts/${account.id}`, {
        data: { defaultCostCenterId: null },
        headers: await headers(page, { 'If-Match': `"${account.version}"` })
      });
    }
  });

  test('TC-COA-004-05 stale card on screen', async ({ page, browser }) => {
    const other = await browser.newPage();
    try {
      await openChart(page);
      await openChart(other);
      for (const tab of [page, other]) await row(tab, '111010102').click();
      await card(page).getByRole('switch', { name: 'Cuenta presupuestable' }).click();
      await card(page).getByRole('button', { name: 'Guardar cambios' }).click();
      await expect(page.getByText('Se guardaron los cambios de la cuenta.')).toBeVisible();
      // The second tab still shows the old version and saves after the first.
      await card(other).getByRole('switch', { name: 'Exigir proyecto' }).click();
      await card(other).getByRole('button', { name: 'Guardar cambios' }).click();
      await expect(other.getByTestId('conflict-notice')).toContainText('Otra persona cambió esta cuenta');
      await expect(other.getByTestId('conflict-notice')).toContainText('Exigir proyecto: Sí');
      await expect(card(other).getByRole('switch', { name: 'Cuenta presupuestable' })).toBeChecked();
      await expect(card(other).getByRole('switch', { name: 'Exigir proyecto' })).not.toBeChecked();
      // The state word beside the switch follows the reloaded value too.
      await expect(card(other).locator('bba-switch').filter({ hasText: 'Exigir proyecto' }).locator('.state')).toHaveText('No');
    } finally {
      await restoreSettings(page, '111010102', 'ASSET', ORIGINAL);
      await other.close();
    }
  });

  test('TC-COA-004-08 grouping account on screen', async ({ page }) => {
    await openChart(page);
    await row(page, '1').click();
    await expect(card(page).getByRole('heading', { name: 'ACTIVO' })).toBeVisible();
    for (const name of ['Cuenta presupuestable', 'Exigir centro de costo', 'Exigir línea de negocio', 'Exigir proyecto']) {
      await expect(card(page).getByRole('switch', { name })).toBeDisabled();
    }
    await expect(card(page).getByRole('button', { name: 'Guardar cambios' })).toBeDisabled();
    await expect(card(page).getByTestId('grouping-hint')).toBeVisible();
  });

  test('TC-COA-004-14 read-only card', async ({ page }) => {
    // The seeded AUDITOR holds account.read without account.update (PERMISSIONS.md): a real read-only user. The server refuses
    // the write on its own (TC-COA-004-13).
    await signIn(page, USERS.auditor);
    await openMenuEntry(page, 'chart-of-accounts');
    await expect(card(page).getByRole('heading', { name: 'Caja Tienda' })).toBeVisible();
    await expect(card(page).getByRole('switch', { name: 'Exigir centro de costo' })).toBeDisabled();
    await expect(card(page).getByRole('button', { name: 'Guardar cambios' })).toHaveCount(0);
  });
});

test.describe('UC-COA-005 Create a sub-account', () => {
  test('TC-COA-005-01 create from the card', async ({ page }) => {
    // An account cannot be deleted, so this spec creates in the second demo company, whose counts no spec asserts.
    await signIn(page, USERS.admin2);
    const families = async (): Promise<{ accountCount: number }[]> =>
      ((await (await page.request.get('/api/v1/account-families')).json()) as { items: { accountCount: number }[] }).items;
    const before = (await families())[0].accountCount;
    await openMenuEntry(page, 'chart-of-accounts');
    await expect(card(page)).toBeVisible();
    await row(page, '1110102').click();
    await expect(card(page).getByRole('heading', { name: 'CAJA CHICA' })).toBeVisible();
    await card(page).getByRole('button', { name: 'Nueva subcuenta' }).click();

    const dialog = page.locator('mat-dialog-container');
    await expect(dialog.getByRole('heading', { name: 'Nueva subcuenta' })).toBeVisible();
    await expect(dialog).toContainText('1110102 · CAJA CHICA');
    await expect(dialog.getByTestId('sub-account-role')).toContainText('cuenta de movimiento');
    const code = await dialog.getByLabel(/^Código/).inputValue();
    test.skip(!/^1110102\d{2}$/.test(code), 'no code is left under 1110102 on this stack (accounts cannot be deleted)');
    const name = `Caja e2e ${Date.now()}`;
    await dialog.getByLabel('Nombre de la cuenta').fill(name);
    await dialog.getByRole('button', { name: 'Crear' }).click();

    await expect(page.getByText(`Se creó la cuenta ${code}.`)).toBeVisible();
    await expect(dialog).toHaveCount(0);
    await expect(card(page).getByRole('heading', { name })).toBeVisible();
    await expect(card(page).getByTestId('company-own')).toHaveText('Cuenta propia');
    await expect(card(page)).toContainText('Recibe movimientos');
    await expect(row(page, code)).toHaveAttribute('aria-selected', 'true');
    await expect(row(page, code)).toContainText('Propia');
    expect((await families())[0].accountCount).toBe(before + 1);
    await expect(rail(page).getByRole('button', { name: /Activo/ })).toContainText(`${before + 1} cuentas`);
  });

  test('TC-COA-005-24 the header\'s "Nueva subcuenta" with a parent picker and its settings', async ({ page }) => {
    // An account cannot be deleted, so this spec creates in the second demo company, whose counts no spec asserts.
    await signIn(page, USERS.admin2);
    await openMenuEntry(page, 'chart-of-accounts');
    await expect(card(page)).toBeVisible();
    // A posting account is selected: the picker proposes its parent and says the new account sits at its level.
    await row(page, '111010101').click();
    await expect(card(page).getByRole('heading', { name: 'Caja Tienda' })).toBeVisible();
    await page.getByTestId('header-new-sub-account').click();
    const dialog = page.locator('mat-dialog-container');
    await expect(dialog.getByRole('heading', { name: 'Nueva subcuenta' })).toBeVisible();
    await expect(dialog.getByTestId('sub-account-parent')).toContainText('1110101 · CAJA GENERAL');
    await expect(dialog).toContainText('La nueva subcuenta quedará al mismo nivel que 111010101.');
    await expect(dialog.getByTestId('sub-account-role')).toContainText('Nivel 6');
    const code = dialog.getByLabel(/^Código/);
    expect(await code.inputValue()).toMatch(/^1110101\d{2}$/);

    // Another parent re-proposes the code and the level; going back proposes the first parent's again.
    await dialog.getByTestId('sub-account-parent').click();
    await page.getByRole('option', { name: /^11101 ·/ }).click();
    await expect(dialog.getByTestId('sub-account-role')).toContainText('Nivel 5');
    await expect(dialog.getByTestId('sub-account-role')).toContainText('cuenta de agrupación');
    expect(await code.inputValue()).toMatch(/^11101\d{2}$/);
    await expect(dialog.getByTestId('sub-account-settings')).toHaveCount(0);
    await dialog.getByTestId('sub-account-parent').click();
    await page.getByRole('option', { name: /^1110101 ·/ }).click();
    await expect(dialog.getByTestId('sub-account-role')).toContainText('Nivel 6');
    const proposed = await code.inputValue();
    test.skip(!/^1110101\d{2}$/.test(proposed), 'no code is left under 1110101 on this stack (accounts cannot be deleted)');

    // The settings of a posting account: a required cost centre and its default.
    const name = `Caja e2e ${Date.now()}`;
    await dialog.getByLabel('Nombre de la cuenta').fill(name);
    await expect(dialog.getByTestId('sub-account-settings')).toBeVisible();
    await dialog.getByRole('switch', { name: 'Exigir centro de costo' }).click();
    await dialog.getByTestId('sub-account-defaultCostCenterId').click();
    await page.getByRole('option', { name: '02 · Ventas' }).click();
    await dialog.getByRole('button', { name: 'Crear' }).click();

    await expect(page.getByText(`Se creó la cuenta ${proposed}.`)).toBeVisible();
    await expect(dialog).toHaveCount(0);
    await expect(card(page).getByRole('heading', { name })).toBeVisible();
    await expect(card(page).getByRole('switch', { name: 'Exigir centro de costo' })).toBeChecked();
    await expect(card(page).getByLabel('Centro de costo predeterminado')).toContainText('02 · Ventas');

    // A new line on the account starts with its default cost centre.
    await openMenuEntry(page, 'new-entry');
    await expect(page.getByRole('heading', { name: 'Nueva partida' })).toBeVisible();
    const box = page.locator('tr[data-line="1"]').getByRole('combobox');
    await box.fill(name);
    await page.getByRole('option').filter({ hasText: proposed }).click();
    const dims = page.locator('tr[data-dims="1"]').locator('[data-dimension="costCenterId"]');
    await expect(dims).toContainText('Centro de costo *');
    await expect(dims.getByRole('combobox')).toHaveValue(/02/);
  });

  test('TC-COA-005-17 no button where it does not apply', async ({ page, browser }) => {
    await openChart(page);
    // A posting account takes no sub-account.
    await expect(card(page).getByRole('heading', { name: 'Caja Tienda' })).toBeVisible();
    await expect(card(page).getByRole('button', { name: 'Nueva subcuenta' })).toHaveCount(0);
    // An active grouping account does, for this administrator.
    await row(page, '1110101').click();
    await expect(card(page).getByRole('button', { name: 'Nueva subcuenta' })).toBeVisible();
    // An inactive grouping account does not.
    const inactive = await accountByCode(page, '4110103', 'INCOME');
    await page.goto(`/contabilidad/plan-de-cuentas?cuenta=${inactive.id}`);
    await expect(card(page)).toContainText('Inactiva');
    await expect(card(page).getByRole('button', { name: 'Nueva subcuenta' })).toHaveCount(0);

    // The read-only user sees no button on a grouping account either.
    const context = await browser.newContext();
    const auditor = await context.newPage();
    await signIn(auditor, USERS.auditor);
    await openMenuEntry(auditor, 'chart-of-accounts');
    await expect(card(auditor)).toBeVisible();
    await row(auditor, '1110101').click();
    await expect(card(auditor).getByRole('heading', { name: 'CAJA GENERAL' })).toBeVisible();
    await expect(card(auditor).getByRole('button', { name: 'Nueva subcuenta' })).toHaveCount(0);
    await expect(auditor.getByTestId('header-new-sub-account')).toHaveCount(0);
    await context.close();
  });
});

test.describe('UC-COA-008 and UC-COA-009 Inactivate and reactivate an account', () => {
  test('TC-COA-008-09 inactivate from the card', async ({ page }) => {
    // The second demo company, whose counts no spec asserts; the account is reactivated at the end, whatever happens.
    await signIn(page, USERS.admin2);
    const code = '421010102';
    const account = await accountByCode(page, code, 'INCOME');
    const reactivate = async (): Promise<void> => {
      const current = await accountByCode(page, code, 'INCOME');
      if (current.status !== 'INACTIVE') return;
      const xsrf = (await page.context().cookies()).find((cookie) => cookie.name === 'XSRF-TOKEN')?.value ?? '';
      await page.request.post(`/api/v1/accounts/${account.id}/reactivate`, {
        headers: { 'If-Match': `"${current.version}"`, 'X-XSRF-TOKEN': xsrf, Origin: WEB_URL }
      });
    };
    try {
      await page.goto(`/contabilidad/plan-de-cuentas?familia=INCOME&cuenta=${account.id}`);
      await expect(card(page).getByRole('heading', { name: account.name })).toBeVisible();
      await card(page).getByTestId('deactivate-account').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Inactivar cuenta' })).toBeVisible();
      await dialog.getByLabel('Motivo').fill('Cuenta en desuso (e2e)');
      await dialog.getByTestId('status-confirm').click();
      await expect(page.getByText(`Se inactivó la cuenta ${code}.`)).toBeVisible();
      await expect(card(page)).toContainText('Inactiva');
      await expect(card(page).getByTestId('status-reason')).toContainText('Cuenta en desuso (e2e)');

      await card(page).getByTestId('reactivate-account').click();
      await expect(dialog.getByRole('heading', { name: 'Reactivar cuenta' })).toBeVisible();
      await dialog.getByTestId('status-confirm').click();
      await expect(page.getByText(`Se reactivó la cuenta ${code}.`)).toBeVisible();
      await expect(card(page).getByTestId('deactivate-account')).toBeVisible();
    } finally {
      await reactivate();
    }
  });
});
