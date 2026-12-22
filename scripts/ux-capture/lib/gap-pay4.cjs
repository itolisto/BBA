const G = require('./gaplib.cjs');
const { C } = G;
const A = 'payroll';
const inputOf = (d, id) => d.getByTestId(id).locator('input:not(.sr-only)').first();
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'rrhh');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  await step('suspension', async () => {
    await G.go(page, '/nomina/personal/suspensiones');
    await page.getByTestId('record-movement').click();
    const d = page.getByRole('dialog'); await d.waitFor(); await C.settle(page, 1500);
    const c = d.getByRole('combobox').first(); await c.click(); await page.waitForTimeout(800);
    await page.getByRole('option', { name: /G-0001/ }).first().click();
    await inputOf(d, 'suspension-from').fill('08/12/2026');
    await inputOf(d, 'suspension-to').fill('14/12/2026');
    await d.getByTestId('suspension-reference').locator('input,textarea').first().fill('Constancia IGSS captura UX');
    await d.locator('input[type=file]').setInputFiles(C.FIXTURES + '/proof.png');
    await page.waitForTimeout(500);
    await d.getByRole('button', { name: 'Registrar suspensión', exact: true }).last().click();
    await C.settle(page, 4000);
    console.log('susp dialogs left', await page.locator('mat-dialog-container').count(), G.diag().http);
    if (await page.locator('mat-dialog-container').count()) console.log(await page.evaluate(() => document.querySelector('mat-dialog-container').innerText.replace(/\s+/g, ' ').slice(-300)));
  });
  await G.go(page, '/nomina/personal/suspensiones');
  await G.capPage(page, { area: A, entry: 'payroll-suspensions', user: 'rrhh', tag: 'with-row' });
  for (const [path, entry, lab, nm] of [['suspensiones', 'payroll-suspensions', 'Corregir', 'corregir-suspension'], ['suspensiones', 'payroll-suspensions', 'Retirar', 'retirar-suspension']]) {
    await step(nm, async () => {
      await G.go(page, '/nomina/personal/' + path);
      await page.getByTestId('movement-row').first().getByRole('button', { name: lab }).click();
      await page.locator('mat-dialog-container').waitFor();
      await G.capDialog(page, { area: A, entry, user: 'rrhh', ctx: 'row', name: nm, opener: lab });
    });
  }
  await b.close();
})();
