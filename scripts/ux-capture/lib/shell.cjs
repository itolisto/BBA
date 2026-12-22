const C = require('./common.cjs');
const { fs, path, UX, scrub, scrubDeep } = C;
const OUT = UX + '/work/shell.json';
fs.mkdirSync(UX + '/work', { recursive: true });
const recs = [];
const dir = UX + '/shots/shell';
const rel = (f) => path.relative(UX + '/shots', f);
async function three(page, name, opts = {}) {
  const shots = [];
  await C.setVp(page, 1280, 800);
  await C.setTheme(page, 'light');
  let f = `${dir}/${name}__light-1280.png`; await C.shot(page, f, opts); shots.push(rel(f));
  await C.setTheme(page, 'dark');
  f = `${dir}/${name}__dark-1280.png`; await C.shot(page, f, opts); shots.push(rel(f));
  await C.setTheme(page, 'light');
  if (!opts.no768) {
    await C.setVp(page, 768, 1024);
    f = `${dir}/${name}__light-768.png`; await C.shot(page, f, opts); shots.push(rel(f));
    await C.setVp(page, 1280, 800);
  }
  recs.push({ kind: 'shell', name, url: page.url(), shots });
  console.log('shell', name, shots.length);
}
(async () => {
  const b = await C.launch();
  // sign-in
  {
    const c = await C.newCtx(b); const p = await c.newPage();
    await p.goto('/ingresar'); await C.settle(p, 3000);
    await three(p, 'signin');
    // wrong-password error state is not provoked: five wrong attempts lock the address
    await c.close();
  }
  // company chooser
  {
    const c = await C.newCtx(b); const p = await c.newPage();
    await p.goto('/ingresar');
    await p.getByLabel('Correo electrónico').fill('externo@example.test');
    await p.getByLabel('Contraseña').fill(C.PASS);
    await p.getByRole('button', { name: 'Ingresar' }).click();
    await p.getByTestId('company-chooser').waitFor({ timeout: 20000 }).catch(() => {});
    await C.settle(p, 3000);
    await three(p, 'company-chooser', { no768: false });
    await c.close();
  }
  // admin shell
  {
    const c = await C.newCtx(b); const p = await c.newPage();
    await C.signIn(p, 'admin@example.test'); await C.settle(p, 4000);
    await three(p, 'splash');
    // rail with a group panel open (Finanzas y Contabilidad = group index 1)
    const heads = p.locator('[data-group-head]');
    await heads.nth(1).click(); await p.locator('[data-panel]').first().waitFor(); await p.waitForTimeout(400);
    await three(p, 'rail-group-open', { full: false, no768: true });
    await p.keyboard.press('Escape'); await p.waitForTimeout(300);
    // a submenu (Nóminas)
    const n = await heads.count();
    for (let i = 0; i < n; i++) {
      const ent = await heads.nth(i).getAttribute('data-entries');
      if (/payroll-batches|payroll-entries/.test(ent || '')) {
        await heads.nth(i).click(); await p.locator('[data-panel]').first().waitFor(); await p.waitForTimeout(300);
        await three(p, 'rail-payroll-open', { full: false, no768: true });
        const sub = p.locator('[data-panel] button[data-submenu]').first();
        if (await sub.count()) {
          await sub.click(); await p.locator('[data-subpanel]').first().waitFor().catch(() => {}); await p.waitForTimeout(400);
          await three(p, 'rail-submenu-open', { full: false, no768: true });
          await p.keyboard.press('Escape');
        }
        await p.keyboard.press('Escape'); await p.waitForTimeout(300);
        break;
      }
    }
    // rail search
    const search = p.getByPlaceholder(/Buscar módulo/i).first();
    if (await search.count()) {
      await search.fill('balance'); await p.waitForTimeout(600);
      await three(p, 'rail-search', { full: false, no768: true });
      await search.fill(''); await p.keyboard.press('Escape');
    }
    // narrow: menu button, drill-in
    await C.setVp(p, 768, 1024);
    const ob = p.getByTestId('open-menu');
    if (await ob.count()) {
      await ob.click(); await p.waitForTimeout(600);
      let f = `${dir}/rail-narrow-open__light-768.png`; await C.shot(p, f, { full: false }); recs.push({ kind: 'shell', name: 'rail-narrow-open', url: p.url(), shots: [rel(f)] });
      await p.locator('[data-group-head]').nth(1).click().catch(() => {}); await p.waitForTimeout(600);
      f = `${dir}/rail-narrow-group__light-768.png`; await C.shot(p, f, { full: false }); recs.push({ kind: 'shell', name: 'rail-narrow-group', url: p.url(), shots: [rel(f)] });
      await p.keyboard.press('Escape'); await p.keyboard.press('Escape');
    }
    await C.setVp(p, 1280, 800);
    await c.close();
  }
  fs.writeFileSync(OUT, JSON.stringify(scrubDeep(recs)));
  await b.close();
})().catch((e) => { console.log('FATAL', scrub(String(e.message)).slice(0, 300)); fs.writeFileSync(OUT, JSON.stringify(scrubDeep(recs))); process.exit(1); });
