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
  await page.locator('main button').filter({ hasText: /Revisar cierre/ }).first().click();
  const d = page.locator('mat-dialog-container');
  await d.waitFor();
  await d.locator('mat-radio-button').first().click();
  await d.locator('textarea').fill('Faltante comprobado en el arqueo de prueba');
  await page.waitForTimeout(300);
  await d.getByRole('button', { name: /Confirmar cierre/ }).click();
  await C.settle(page, 5000);
  console.log('dialogs', await page.locator('mat-dialog-container').count(), G.diag().http);
  console.log((await page.locator('main').innerText()).replace(/\s+/g, ' ').slice(0, 300));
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
  await step('shortage detail', async () => {
    await G.go(page, '/ventas/caja/faltantes');
    const a = page.locator('main tbody tr a[href]').first();
    if (await a.count()) { await a.click(); await C.settle(page); await G.capPage(page, { area: A, entry: 'cash-shortages', user: 'supervisor', tag: 'detail-row' }); }
    else G.note('shortages: no link row');
  });
  await b.close();
})();
