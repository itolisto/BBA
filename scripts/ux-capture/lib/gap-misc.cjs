const G = require('./gaplib.cjs');
const { C } = G;
(async () => {
  const b = await C.launch();
  const ad = await G.session(b, 'admin');
  const page = ad.page;
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await step('managers', async () => {
    await G.go(page, '/reportes/control-presupuestario');
    await page.getByTestId('edit-managers').first().click();
    await page.getByTestId('managers-form').waitFor();
    await G.capPage(page, { area: 'reporting', entry: 'budget-control', user: 'admin', tag: 'managers-edit-inline' });
  });
  await step('sucursal edit', async () => {
    await G.go(page, '/organizacion/dimensiones/sucursales');
    const eds = page.locator('main button').filter({ hasText: /Editar\s*$/ });
    console.log('edit buttons', await eds.count());
    await eds.nth(4).click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: 'org', entry: 'dimensions', user: 'admin', name: 'editar-sucursal', opener: 'Editar sucursal' });
  });
  await page.context().close();
  const te = await G.session(b, 'tesoreria');
  await G.go(te.page, '/tesoreria/depositos-en-transito');
  await G.capPage(te.page, { area: 'treasury', entry: 'deposits-in-transit', user: 'tesoreria', tag: 'with-rows' });
  console.log(await te.page.evaluate(() => [...document.querySelectorAll('main tbody tr button, main tbody tr a')].map((x) => x.innerText.replace(/\s+/g, ' ').trim() + '|' + (x.getAttribute('href') || '')).slice(0, 8)));
  await b.close();
})();
