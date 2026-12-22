const G = require('./gaplib.cjs');
const { C } = G;
const A = 'payroll';
const cui = () => String(3_000_000_000_000 + Math.floor(Math.random() * 999_999_999_999));
const inputOf = (d, id) => d.getByTestId(id).locator('input:not(.sr-only)').first();
async function choose(page, sel, opt) { await sel.locator('mat-form-field').click(); await page.getByRole('option', { name: opt, exact: true }).click(); }
async function pick(page, scope, label, opt) { const c = scope.getByRole('combobox', { name: label }); await c.click(); await c.fill(opt); await page.getByRole('option', { name: new RegExp(opt) }).first().click(); }
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'rrhh');
  await G.go(page, '/nomina/personal/altas');
  await page.getByTestId('record-movement').click();
  const d = page.getByRole('dialog');
  await d.waitFor();
  await inputOf(d, 'hire-given').fill('Empleado');
  await inputOf(d, 'hire-surnames').fill('Prueba Captura');
  await inputOf(d, 'hire-cui').fill(cui());
  await inputOf(d, 'hire-position').fill('Auxiliar de captura');
  await inputOf(d, 'hire-date').fill('05/12/2026');
  await choose(page, d.getByTestId('hire-scheme'), 'Salario fijo');
  await choose(page, d.getByTestId('hire-frequency'), 'Quincenal');
  await pick(page, d, 'Sucursal', '0101');
  await pick(page, d, 'Línea de negocio', 'Corporativo');
  await pick(page, d, 'Centro de costo', 'Administración');
  await inputOf(d, 'hire-salary').fill('4500.00');
  await choose(page, d.getByTestId('hire-payment-method'), 'Cheque');
  const asked = d.getByTestId('hire-employer');
  await page.waitForTimeout(1500);
  if (await asked.count()) await inputOf(d, 'hire-employer').fill('9000001');
  await G.capDialog(page, { area: A, entry: 'payroll-hires', user: 'rrhh', name: 'registrar-alta-llena', opener: 'Registrar alta', close: false });
  await d.getByTestId('save-hire').click();
  await C.settle(page, 4000);
  console.log('dialogs', await page.locator('mat-dialog-container').count(), G.diag().http);
  if (await page.locator('mat-dialog-container').count()) console.log(await page.evaluate(() => document.querySelector('mat-dialog-container').innerText.replace(/\s+/g, ' ').slice(-500)));
  await b.close();
})();
