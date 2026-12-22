const G = require('./gaplib.cjs');
const { C } = G;
const A = 'sales';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'supervisor');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await G.go(page, '/ventas/caja/sesiones');
  await G.capPage(page, { area: A, entry: 'cash-sessions', user: 'supervisor', tag: 'with-open-session' });
  await step('open session', async () => {
    await page.getByRole('link', { name: 'CAJ-2026-000007' }).first().click();
    await C.settle(page);
    await G.capPage(page, { area: A, entry: 'cash-sessions', user: 'supervisor', tag: 'open-session-detail' });
    console.log(await page.evaluate(() => [...document.querySelectorAll('main button')].map((b) => b.innerText.replace(/\s+/g, ' ').trim() + (b.disabled ? '(dis)' : ''))));
  });
  for (const [re, name] of [[/Corregir/, 'corregir-deposito'], [/Anular dep/, 'anular-deposito']]) {
    await step(name, async () => {
      const bt = page.locator('main button').filter({ hasText: re }).first();
      await bt.click();
      await page.locator('mat-dialog-container').waitFor();
      await G.capDialog(page, { area: A, entry: 'cash-sessions', user: 'supervisor', ctx: 'detail', name, opener: String(re) });
    });
  }
  await b.close();
})();
