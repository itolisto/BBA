const G = require('./gaplib.cjs');
const { C } = G;
const A = 'payroll';
const LISTS = [['payroll-hires', '/nomina/personal/altas'], ['payroll-terminations', '/nomina/personal/bajas'], ['payroll-suspensions', '/nomina/personal/suspensiones'], ['payroll-changes', '/nomina/cambios'], ['labour-files', '/nomina/expedientes'], ['payroll-staff-control', '/nomina/personal/control'], ['payroll-approvals', '/nomina/autorizaciones'], ['payroll', '/nomina/planillas'], ['payroll-batches', '/nomina/lotes'], ['payroll-settlements', '/nomina/liquidaciones'], ['attendance', '/nomina/asistencia']];
(async () => {
  const b = await C.launch();
  for (const user of ['rrhh', 'admin', 'operaciones']) {
    const { page } = await G.session(b, user);
    const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${user} ${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
    const lists = user === 'operaciones' ? LISTS.filter((l) => l[0] === 'attendance') : LISTS;
    for (const [entry, href] of lists) {
      await step(entry, async () => {
        await G.go(page, href);
        const landed = new URL(page.url()).pathname;
        if (landed !== href) { G.note(`${user} ${href} landed on ${landed}`); return; }
        await G.capPage(page, { area: A, entry, user, tag: 'after-writes' });
      });
    }
    if (user !== 'operaciones') {
      await step('planilla detail', async () => {
        await G.go(page, '/nomina/planillas');
        await page.locator('main tbody tr a[href]').first().click();
        await C.settle(page, 3000);
        await G.capPage(page, { area: A, entry: 'payroll', user, tag: 'run-detail' });
        const base = page.url();
        await page.goto(base + '/boletas'); await C.settle(page, 3000);
        await G.capPage(page, { area: A, entry: 'payroll', user, tag: 'boletas' });
      });
    }
    await page.context().close();
  }
  await b.close();
})();
