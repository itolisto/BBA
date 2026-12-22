const G = require('./gaplib.cjs');
const { C } = G;
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'admin');
  await G.go(page, '/compras/ordenes/01a29b1c-4464-706a-836d-76d38e598d62/editar');
  console.log(page.url());
  await G.capPage(page, { area: 'purchasing', entry: 'purchase-orders', user: 'admin', tag: 'edit-form' });
  // import edit + new import drafts: see if any import exists
  await G.go(page, '/compras/importaciones');
  console.log((await page.locator('main').innerText()).replace(/\s+/g, ' ').slice(0, 300));
  await b.close();
})();
