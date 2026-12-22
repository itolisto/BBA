const G = require('./gaplib.cjs');
const { C } = G;
const A = 'sales';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'cajero');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await G.go(page, '/ventas/caja');
  await step('session page', async () => {
    await page.locator('a[href*="/ventas/caja/"]').first().click();
    await C.settle(page);
    await G.capPage(page, { area: A, entry: 'cash-sessions', user: 'cajero', tag: 'open-session-with-sale-deposit' });
  });
  await step('close dialog with sale', async () => {
    await G.go(page, '/ventas/caja');
    await page.getByRole('button', { name: /Cerrar caja/ }).first().click();
    await page.locator('mat-dialog-container').waitFor();
    const d = page.locator('mat-dialog-container');
    console.log(await page.evaluate(() => document.querySelector('mat-dialog-container').innerText.replace(/\s+/g, ' ').slice(0, 700)));
    await d.locator('bba-money-input input').first().fill('480');
    await page.waitForTimeout(500);
    await G.capDialog(page, { area: A, entry: 'cash-desk', user: 'cajero', name: 'cerrar-caja-arqueo-con-diferencia', opener: 'Cerrar caja / arqueo' });
  });
  await step('other branch dialog', async () => {
    await G.go(page, '/ventas/caja');
    await page.getByRole('button', { name: /Abrir caja en otra sucursal/ }).first().click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: A, entry: 'cash-desk', user: 'cajero', name: 'abrir-caja-otra-sucursal', opener: 'Abrir caja en otra sucursal', close: false });
    const d = page.locator('mat-dialog-container');
    console.log(await page.evaluate(() => document.querySelector('mat-dialog-container').innerText.replace(/\s+/g, ' ').slice(0, 400)));
    await d.locator('bba-money-input input').fill('100');
    await d.locator('button', { hasText: 'Abrir caja' }).click();
    await C.settle(page, 4000);
    console.log((await page.locator('main').innerText()).replace(/\s+/g, ' ').slice(0, 500), G.diag().http);
  });
  await b.close();
})();
