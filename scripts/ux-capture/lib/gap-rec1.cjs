const G = require('./gaplib.cjs');
const { C } = G;
async function choose(page, sel, opt) { await sel.locator('mat-form-field').click(); await page.getByRole('option', opt ? { name: opt } : {}).first().click(); }
async function combo(page, sel, text) { const c = sel.locator('input').first(); await c.click(); if (text) await c.fill(text); await page.waitForTimeout(900); await page.getByRole('option').first().click(); }
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'admin');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  // A customer note
  await step('customer note', async () => {
    await G.go(page, '/ventas/notas-de-cargo-y-abono/nueva');
    await G.capPage(page, { area: 'sales', entry: 'customer-notes', user: 'admin', tag: 'new-form-blank' });
    await combo(page, page.getByTestId('note-customer'), 'Hotelera');
    await page.getByTestId('note-amount').locator('input').fill('50');
    await combo(page, page.getByTestId('note-account'), '613010103');
    await choose(page, page.getByTestId('note-branch'));
    await page.getByTestId('note-reason').locator('input,textarea').first().fill('Gastos de cobranza de captura UX');
    await page.waitForTimeout(500);
    await G.capPage(page, { area: 'sales', entry: 'customer-notes', user: 'admin', tag: 'new-form-filled' });
    await page.getByRole('button', { name: /Solicitar nota/ }).click();
    await C.settle(page, 1500);
    await G.capDialog(page, { area: 'sales', entry: 'customer-notes', user: 'admin', ctx: 'form', name: 'solicitar-la-nota', opener: 'Solicitar nota', close: false });
    await page.locator('mat-dialog-container').getByRole('button', { name: /Solicitar/ }).click();
    await C.settle(page, 4000);
    console.log('after submit', page.url(), G.diag().http);
    console.log((await page.locator('main').innerText()).replace(/\s+/g, ' ').slice(180, 900));
    await G.capPage(page, { area: 'sales', entry: 'customer-notes', user: 'admin', tag: 'record-page' });
  });
  await b.close();
})();
