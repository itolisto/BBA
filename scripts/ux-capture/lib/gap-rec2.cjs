const G = require('./gaplib.cjs');
const { C } = G;
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'admin');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await step('quote edit', async () => {
    await G.go(page, '/ventas/cotizaciones');
    await page.getByRole('link', { name: 'COT-2026-000001' }).click();
    await C.settle(page, 3000);
    console.log(await page.evaluate(() => [...document.querySelectorAll('main button, main a.mat-mdc-button, main a[href*=editar]')].map((x) => x.innerText.replace(/\s+/g, ' ').trim())));
    await page.getByRole('button', { name: /Editar/ }).first().click().catch(async () => page.getByRole('link', { name: /Editar/ }).first().click());
    await C.settle(page, 3000);
    console.log(page.url());
    await G.capPage(page, { area: 'sales', entry: 'quotes', user: 'admin', tag: 'edit-form' });
  });
  await step('po edit', async () => {
    await G.go(page, '/compras/ordenes');
    const rows = await page.locator('main tbody tr').allInnerTexts();
    console.log(rows.map((r) => r.replace(/\s+/g, ' ').slice(0, 90)));
    const row = page.locator('main tbody tr').filter({ hasText: /Borrador|Rechazada/ }).first();
    await row.locator('a').first().click();
    await C.settle(page, 3000);
    console.log(page.url(), await page.evaluate(() => [...document.querySelectorAll('main button')].map((x) => x.innerText.replace(/\s+/g, ' ').trim())));
    await page.getByRole('button', { name: /Editar/ }).first().click().catch(async () => page.getByRole('link', { name: /Editar/ }).first().click());
    await C.settle(page, 3000);
    console.log(page.url());
    await G.capPage(page, { area: 'purchasing', entry: 'purchase-orders', user: 'admin', tag: 'edit-form' });
  });
  await b.close();
})();
