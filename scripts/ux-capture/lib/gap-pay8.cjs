const G = require('./gaplib.cjs');
const { C } = G;
const A = 'payroll';
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'admin');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await G.go(page, '/nomina/autorizaciones');
  await G.capPage(page, { area: A, entry: 'payroll-approvals', user: 'admin', tag: 'with-request' });
  await step('devolver', async () => {
    await page.getByText('Devolver a RR. HH.', { exact: true }).first().click();
    await page.waitForTimeout(800);
    console.log('dialog after devolver', await page.locator('mat-dialog-container').count());
    if (await page.locator('mat-dialog-container').count()) await G.capDialog(page, { area: A, entry: 'payroll-approvals', user: 'admin', name: 'devolver-a-rrhh', opener: 'Devolver a RR. HH.' });
    else await G.capPage(page, { area: A, entry: 'payroll-approvals', user: 'admin', tag: 'decision-return' });
  });
  await step('autorizar', async () => {
    await page.getByText('Autorizar', { exact: true }).first().click();
    await page.waitForTimeout(500);
    await G.capPage(page, { area: A, entry: 'payroll-approvals', user: 'admin', tag: 'decision-authorise' });
    await page.getByRole('button', { name: /Guardar decisiones/ }).click();
    await page.waitForTimeout(1500);
    console.log('dialog after guardar', await page.locator('mat-dialog-container').count());
    if (await page.locator('mat-dialog-container').count()) {
      console.log(await page.evaluate(() => document.querySelector('mat-dialog-container').innerText.replace(/\s+/g, ' ').slice(0, 500)));
      await G.capDialog(page, { area: A, entry: 'payroll-approvals', user: 'admin', name: 'guardar-decisiones', opener: 'Guardar decisiones', close: false });
    }
  });
  await b.close();
})();
