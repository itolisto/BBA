const G = require('./gaplib.cjs');
const { C } = G;
const A = 'payroll';
const inputOf = (d, id) => d.getByTestId(id).locator('input:not(.sr-only)').first();
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'rrhh');
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  // altas row actions
  for (const [lab, nm] of [['Corregir', 'corregir-alta'], ['Retirar', 'retirar-alta']]) {
    await step(nm, async () => {
      await G.go(page, '/nomina/personal/altas');
      await page.getByTestId('movement-row').first().getByRole('button', { name: lab }).click();
      await page.locator('mat-dialog-container').waitFor();
      await G.capDialog(page, { area: A, entry: 'payroll-hires', user: 'rrhh', ctx: 'row', name: nm, opener: lab });
    });
  }
  // baja
  await step('baja', async () => {
    await G.go(page, '/nomina/personal/bajas');
    await page.getByTestId('record-movement').click();
    const d = page.getByRole('dialog'); await d.waitFor(); await C.settle(page, 1500);
    await d.getByTestId('termination-employee').locator('mat-form-field').click();
    await page.getByRole('option', { name: /A-0002/ }).click();
    await inputOf(d, 'termination-date').fill('10/12/2026');
    await d.getByTestId('termination-reference').locator('input,textarea').first().fill('Carta de renuncia captura UX');
    await page.waitForTimeout(300);
    await d.getByRole('button', { name: 'Registrar baja', exact: true }).last().click();
    await C.settle(page, 4000);
    console.log('baja dialogs left', await page.locator('mat-dialog-container').count(), G.diag().http);
    if (await page.locator('mat-dialog-container').count()) console.log(await page.evaluate(() => document.querySelector('mat-dialog-container').innerText.replace(/\s+/g, ' ').slice(-300)));
  });
  await G.go(page, '/nomina/personal/bajas');
  await G.capPage(page, { area: A, entry: 'payroll-terminations', user: 'rrhh', tag: 'with-row' });
  console.log(await page.evaluate(() => { const r = document.querySelector('[data-testid=movement-row]'); return r ? [...r.querySelectorAll('button')].map((x) => x.innerText.trim()).join(';') : 'none'; }));
  // suspension
  await step('suspension', async () => {
    await G.go(page, '/nomina/personal/suspensiones');
    await page.getByTestId('record-movement').click();
    const d = page.getByRole('dialog'); await d.waitFor(); await C.settle(page, 1500);
    await G.capDialog(page, { area: A, entry: 'payroll-suspensions', user: 'rrhh', name: 'registrar-suspension', opener: 'Registrar suspensión', close: false });
    const c = d.getByRole('combobox').first(); await c.click(); await page.waitForTimeout(800);
    await page.getByRole('option').first().click();
    await inputOf(d, 'suspension-from').fill('08/12/2026');
    await inputOf(d, 'suspension-to').fill('20/12/2026');
    await d.getByTestId('suspension-reference').locator('input,textarea').first().fill('Constancia IGSS captura UX');
    await page.waitForTimeout(300);
    await G.capDialog(page, { area: A, entry: 'payroll-suspensions', user: 'rrhh', name: 'registrar-suspension-llena', opener: 'Registrar suspensión', close: false });
    console.log(await page.evaluate(() => [...document.querySelectorAll('mat-dialog-container button')].map((x) => x.innerText.replace(/\s+/g, ' ').trim())));
    await d.getByRole('button', { name: 'Registrar suspensión', exact: true }).last().click();
    await C.settle(page, 4000);
    console.log('susp dialogs left', await page.locator('mat-dialog-container').count(), G.diag().http);
    if (await page.locator('mat-dialog-container').count()) console.log(await page.evaluate(() => document.querySelector('mat-dialog-container').innerText.replace(/\s+/g, ' ').slice(-400)));
  });
  await G.go(page, '/nomina/personal/suspensiones');
  await G.capPage(page, { area: A, entry: 'payroll-suspensions', user: 'rrhh', tag: 'with-row' });
  await b.close();
})();
