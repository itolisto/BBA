const G = require('./gaplib.cjs');
const { C } = G;
const A = 'org';
const TABS = [['sucursales', 'regiones-y-sucursales'], ['centros-de-costo', 'centros-de-costo'], ['lineas-de-negocio', 'lineas-de-negocio'], ['proyectos', 'proyectos']];
(async () => {
  const b = await C.launch();
  for (const user of ['admin']) {
    const { page } = await G.session(b, user);
    const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${user} ${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
    for (const [path, tag] of TABS) {
      await step(tag, async () => {
        await G.go(page, '/organizacion/dimensiones/' + path);
        await G.capPage(page, { area: A, entry: 'dimensions', user, tag: 'tab-' + tag });
        if (user !== 'admin') return;
        const labels = await page.evaluate(() => {
          const seen = []; 
          [...document.querySelectorAll('main button')].forEach((b) => {
            if (b.closest('mat-dialog-container')) return;
            const l = b.innerText.replace(/mat-icon/g, '').replace(/\s+/g, ' ').trim().replace(/^[a-z_]+ /, '');
            if (/^(Nuev|Editar|Inactivar|Eliminar|Reactivar|Activar|Ver )/.test(l) && !seen.includes(l)) seen.push(l);
          });
          return seen;
        });
        console.log('  ', tag, labels);
        for (const l of labels.filter((x) => !/^Ver /.test(x))) {
          await step(tag + ' ' + l, async () => {
            await G.go(page, '/organizacion/dimensiones/' + path);
            const loc = page.locator('main button').filter({ hasText: new RegExp('(^|\\s)' + l.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '\\s*$') }).first();
            await loc.click();
            await page.locator('mat-dialog-container').waitFor();
            await G.capDialog(page, { area: A, entry: 'dimensions', user, name: tag + '-' + l, opener: l });
          });
        }
      });
    }
    await page.context().close();
  }
  await b.close();
})();
