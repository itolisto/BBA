const G = require('./gaplib.cjs');
const { C } = G;
const A = 'sales';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'supervisor');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await G.go(page, '/ventas/caja/sesiones');
  await page.getByRole('link', { name: 'CAJ-2026-000007' }).first().click();
  await C.settle(page);
  await G.capPage(page, { area: A, entry: 'cash-sessions', user: 'supervisor', tag: 'in-review' });
  await step('review', async () => {
    await page.locator('main button').filter({ hasText: /Revisar cierre/ }).first().click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: A, entry: 'cash-sessions', user: 'supervisor', ctx: 'detail', name: 'revisar-cierre', opener: 'Revisar cierre', close: false });
    console.log(await page.evaluate(() => { const d = document.querySelector('mat-dialog-container'); return { t: d.innerText.replace(/\s+/g, ' ').slice(0, 700), inputs: [...d.querySelectorAll('input,textarea')].map((i) => i.type + ':' + (i.getAttribute('aria-label') || i.id)), btn: [...d.querySelectorAll('button')].map((x) => x.innerText.replace(/\s+/g, ' ').trim()) }; }));
  });
  await b.close();
})();
