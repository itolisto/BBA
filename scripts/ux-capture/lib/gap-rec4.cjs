const G = require('./gaplib.cjs');
const { C } = G;
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'admin');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await step('sat', async () => {
    await G.go(page, '/compras/pagos-sat/nuevo');
    await G.capPage(page, { area: 'purchasing', entry: 'sat-payments', user: 'admin', tag: 'new-form-filled-defaults' });
    await page.getByRole('button', { name: /Enviar a aprobación/ }).click();
    await C.settle(page, 2000);
    if (await page.locator('mat-dialog-container').count()) {
      await G.capDialog(page, { area: 'purchasing', entry: 'sat-payments', user: 'admin', ctx: 'form', name: 'confirmar-envio', opener: 'Enviar a aprobación', close: false });
      await page.locator('mat-dialog-container button').last().click();
    }
    await C.settle(page, 4000);
    console.log(page.url(), G.diag().http);
    await G.capPage(page, { area: 'purchasing', entry: 'sat-payments', user: 'admin', tag: 'record-page' });
    await G.go(page, '/compras/pagos-sat');
    await G.capPage(page, { area: 'purchasing', entry: 'sat-payments', user: 'admin', tag: 'with-row' });
  });
  await b.close();
})();
