const G = require('./gaplib.cjs');
const { C } = G;
const A = 'sales';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'supervisor');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await G.go(page, '/ventas/caja/sesiones');
  await G.capPage(page, { area: A, entry: 'cash-sessions', user: 'supervisor', tag: 'with-closed-shortage-session' });
  await page.getByRole('link', { name: 'CAJ-2026-000007' }).first().click();
  await C.settle(page);
  await G.capPage(page, { area: A, entry: 'cash-sessions', user: 'supervisor', tag: 'closed-with-shortage' });
  console.log(await page.evaluate(() => [...document.querySelectorAll('main button')].map((b) => b.innerText.replace(/\s+/g, ' ').trim() + (b.disabled ? '(dis)' : ''))));
  await step('corregir', async () => {
    await page.locator('main button').filter({ hasText: /Corregir/ }).first().click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: A, entry: 'cash-sessions', user: 'supervisor', ctx: 'detail', name: 'corregir-deposito', opener: 'Corregir' });
  });
  await G.go(page, '/ventas/caja/faltantes');
  await G.capPage(page, { area: A, entry: 'cash-shortages', user: 'supervisor', tag: 'with-row' });
  await step('repay', async () => {
    await page.locator('main button').filter({ hasText: /Registrar reintegro/ }).first().click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: A, entry: 'cash-shortages', user: 'supervisor', name: 'registrar-reintegro-con-fila', opener: 'Registrar reintegro' });
  });
  await step('shortage row', async () => {
    await G.go(page, '/ventas/caja/faltantes');
    console.log(await page.evaluate(() => document.querySelector('main tbody tr') && document.querySelector('main tbody tr').innerHTML.slice(0, 300)));
  });
  await b.close();
})();
