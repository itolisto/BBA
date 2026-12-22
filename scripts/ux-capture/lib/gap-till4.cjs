const G = require('./gaplib.cjs');
const { C } = G;
const A = 'sales';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'cajero');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await G.go(page, '/ventas/punto-de-venta');
  const prod = page.locator('[data-testid="counter-product"] input');
  await prod.click(); await prod.fill('AB-001'); await page.waitForTimeout(1000);
  await page.getByRole('option').first().click(); await C.settle(page, 2500); await page.mouse.click(5, 5);
  await step('override', async () => {
    await page.locator('main table button').first().click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: A, entry: 'counter', user: 'cajero', name: 'cambio-de-precio', opener: 'tag icon' });
  });
  await page.getByRole('button', { name: /Cobrar/ }).first().click();
  await page.locator('mat-dialog-container').waitFor();
  await C.settle(page, 2000);
  await G.capDialog(page, { area: A, entry: 'counter', user: 'cajero', name: 'cobrar', opener: 'Cobrar', close: false });
  console.log(await page.evaluate(() => { const d = document.querySelector('mat-dialog-container'); return { text: d.innerText.replace(/\s+/g, ' ').slice(0, 600), buttons: [...d.querySelectorAll('button')].map((x) => x.innerText.replace(/\s+/g, ' ').trim()), inputs: [...d.querySelectorAll('input')].map((i) => i.id + '=' + i.value) }; }));
  await b.close();
})();
