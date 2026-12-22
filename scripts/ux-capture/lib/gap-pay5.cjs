const G = require('./gaplib.cjs');
const { C } = G;
const A = 'payroll';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'rrhh');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await G.go(page, '/nomina/expedientes');
  await page.locator('main tbody tr a[href]').first().click();
  await C.settle(page, 3000);
  console.log(page.url());
  await G.capPage(page, { area: A, entry: 'payroll-files', user: 'rrhh', tag: 'file-detail' });
  const url = page.url();
  await step('change-salary', async () => {
    await page.getByTestId('change-salary').click();
    const d = page.getByRole('dialog'); await d.waitFor(); await C.settle(page, 1500);
    await G.capDialog(page, { area: A, entry: 'payroll-changes', user: 'rrhh', ctx: 'detail', name: 'cambiar-sueldo', opener: 'Cambiar sueldo', close: false });
    console.log(await page.evaluate(() => { const d = document.querySelector('mat-dialog-container'); return { t: d.innerText.replace(/\s+/g, ' ').slice(0, 600), btn: [...d.querySelectorAll('button')].map((x) => x.innerText.replace(/\s+/g, ' ').trim()), inputs: [...d.querySelectorAll('[data-testid]')].map((x) => x.getAttribute('data-testid')) }; }));
  });
  await b.close();
})();
