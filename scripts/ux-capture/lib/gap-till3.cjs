const G = require('./gaplib.cjs');
const { C } = G;
const A = 'sales';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'cajero');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await step('desk', async () => {
    await G.go(page, '/ventas/caja');
    await G.capPage(page, { area: A, entry: 'cash-desk', user: 'cajero', tag: 'open-session' });
  });
  await step('close dialog', async () => {
    await page.getByRole('button', { name: /Cerrar caja/ }).first().click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: A, entry: 'cash-desk', user: 'cajero', name: 'cerrar-caja-arqueo', opener: 'Cerrar caja / arqueo' });
  });
  await step('deposit dialog', async () => {
    await G.go(page, '/ventas/caja');
    await page.getByRole('button', { name: /Registrar depósito/ }).first().click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: A, entry: 'cash-desk', user: 'cajero', name: 'registrar-deposito', opener: 'Registrar depósito' });
  });
  await step('session page', async () => {
    await G.go(page, '/ventas/caja');
    await page.getByRole('link', { name: /Ver la página de la sesión|CAJ-2026/ }).first().click().catch(async () => { await page.locator('a[href*="/ventas/caja/"]').first().click(); });
    await C.settle(page);
    console.log('  session url', page.url());
    await G.capPage(page, { area: A, entry: 'cash-sessions', user: 'cajero', tag: 'open-session-page' });
  });
  await step('counter line', async () => {
    await G.go(page, '/ventas/punto-de-venta');
    await G.capPage(page, { area: A, entry: 'counter', user: 'cajero', tag: 'open-session-empty' });
    const prod = page.locator('[data-testid="counter-product"] input');
    await prod.click(); await prod.fill('AB-001');
    await page.waitForTimeout(1000);
    await page.getByRole('option').first().click();
    await C.settle(page, 2500);
    await page.mouse.click(5, 5);
    await G.capPage(page, { area: A, entry: 'counter', user: 'cajero', tag: 'one-line' });
  });
  console.log('http', JSON.stringify(G.diag().http));
  await b.close();
})();
