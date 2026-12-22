const C = require('./common.cjs');
const { fs, path, UX } = C;
(async () => {
  const b = await C.launch(); const c = await C.newCtx(b); const p = await c.newPage();
  await C.signIn(p, 'admin@example.test'); await C.settle(p, 3000);
  const recs = JSON.parse(fs.readFileSync(UX + '/work/shell.json'));
  const heads = p.locator('[data-group-head]');
  const head = heads.filter({ hasText: /Nóminas/ }).first();
  await head.click(); await p.locator('[data-panel]').first().waitFor(); await p.waitForTimeout(400);
  const shots = [];
  for (const th of ['light', 'dark']) {
    await C.setTheme(p, th);
    const f = `${UX}/shots/shell/rail-payroll-group__${th}-1280.png`; await C.shot(p, f, { full: false }); shots.push(path.relative(UX + '/shots', f));
  }
  await C.setTheme(p, 'light');
  recs.push({ kind: 'shell', name: 'rail-payroll-group', url: p.url(), shots });
  const sub = p.locator('[data-panel] button[data-submenu]').first();
  console.log('submenus', await p.locator('[data-panel] button[data-submenu]').count());
  if (await sub.count()) {
    await sub.click(); await p.locator('[data-subpanel]').first().waitFor().catch(() => {}); await p.waitForTimeout(400);
    const s2 = [];
    for (const th of ['light', 'dark']) {
      await C.setTheme(p, th);
      const f = `${UX}/shots/shell/rail-submenu-open__${th}-1280.png`; await C.shot(p, f, { full: false }); s2.push(path.relative(UX + '/shots', f));
    }
    await C.setTheme(p, 'light');
    recs.push({ kind: 'shell', name: 'rail-submenu-open', url: p.url(), shots: s2 });
  }
  fs.writeFileSync(UX + '/work/shell.json', JSON.stringify(recs));
  await b.close();
})();
