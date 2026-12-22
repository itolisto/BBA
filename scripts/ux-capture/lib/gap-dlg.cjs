// usage: node gap-dlg.cjs <specs.json>; each spec: {user, href, area, entry, opener (regex source), nth, name, pre?, ctx?}
const G = require('./gaplib.cjs');
const { C } = G;
const specs = JSON.parse(require('fs').readFileSync(process.argv[2]));
(async () => {
  const b = await C.launch();
  const sess = {};
  for (const s of specs) {
    try {
      if (!sess[s.user]) sess[s.user] = await G.session(b, s.user);
      const { page } = sess[s.user];
      await G.go(page, s.href);
      if (s.pagetag) await G.capPage(page, { area: s.area, entry: s.entry, user: s.user, tag: s.pagetag });
      if (s.tab) { await page.getByRole('tab', { name: s.tab }).click(); await C.settle(page, 2500); if (s.pagetag2) await G.capPage(page, { area: s.area, entry: s.entry, user: s.user, tag: s.pagetag2 }); }
      if (!s.opener) continue;
      const scope = s.scope ? page.locator(s.scope) : page.locator('main');
      const loc = scope.locator(s.sel || 'button').filter({ hasText: new RegExp(s.opener, 'i') }).nth(s.nth || 0);
      await loc.click({ timeout: 6000 });
      await page.locator('mat-dialog-container').waitFor({ timeout: 6000 });
      await G.capDialog(page, { area: s.area, entry: s.entry, user: s.user, ctx: s.ctx || 'list', name: s.name, opener: s.opener });
    } catch (e) {
      G.note(`${s.user} ${s.entry} ${s.name || s.opener}: ${String(e.message).split('\n')[0]}`);
      const p = sess[s.user] && sess[s.user].page; if (p) await C.closeDialogs(p).catch(() => {});
    }
  }
  await b.close();
})();
