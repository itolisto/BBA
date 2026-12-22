const G = require('./gaplib.cjs');
const { C } = G;
const A = 'payroll';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'rrhh');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await G.go(page, '/nomina/personal/altas');
  await G.capPage(page, { area: A, entry: 'payroll-hires', user: 'rrhh', tag: 'with-row' });
  console.log(await page.evaluate(() => { const r = document.querySelector('[data-testid=movement-row]'); return r ? r.outerHTML.slice(0, 200) + ' | ' + r.innerText.replace(/\s+/g, ' ') + ' | btns ' + [...r.querySelectorAll('button')].map((x) => x.innerText.trim() + '/' + (x.getAttribute('aria-label') || '')).join(';') : 'none'; }));
  await step('row click', async () => {
    await page.getByTestId('movement-row').first().click();
    await C.settle(page, 3000);
    console.log('  after row click', page.url(), await page.locator('mat-dialog-container').count());
    if (await page.locator('mat-dialog-container').count()) await G.capDialog(page, { area: A, entry: 'payroll-hires', user: 'rrhh', ctx: 'row', name: 'detalle-de-alta', opener: 'row' });
    else await G.capPage(page, { area: A, entry: 'payroll-hires', user: 'rrhh', tag: 'detail' });
  });
  await G.go(page, '/nomina/personal/bajas');
  await page.getByTestId('record-movement').click();
  const d = page.getByRole('dialog'); await d.waitFor();
  await C.settle(page, 2000);
  console.log(await page.evaluate(() => document.querySelector('mat-dialog-container').innerText.replace(/\s+/g, ' ').slice(0, 700)));
  await G.capDialog(page, { area: A, entry: 'payroll-terminations', user: 'rrhh', name: 'registrar-baja', opener: 'Registrar baja', close: false });
  const emp = d.getByTestId('termination-employee');
  console.log('emp html', (await emp.innerHTML()).slice(0, 200));
  await b.close();
})();
