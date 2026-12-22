const fs = require('fs');
const { launch, newCtx, signIn, UX } = require('./common.cjs');
const USERS = process.argv.slice(2); // demo user names without the domain: admin cajero ...
fs.mkdirSync(UX + '/logs', { recursive: true });
(async () => {
  const b = await launch();
  const out = fs.existsSync(UX + '/menus.json') ? JSON.parse(fs.readFileSync(UX + '/menus.json')) : {};
  for (const u of USERS) {
    const c = await newCtx(b); const p = await c.newPage();
    try {
      await signIn(p, u + '@example.test');
      await p.waitForLoadState('networkidle');
      const nGroups = await p.locator('[data-group-head]').count();
      const entries = {};
      const heads = await p.locator('[data-group-head]').evaluateAll(hs => hs.map((h, i) => ({ i, entries: h.getAttribute('data-entries') || '', label: h.textContent.trim().replace(/chevron_right|\w+$/,'').slice(0, 40) })));
      for (const h of heads) {
        const head = p.locator('[data-group-head]').nth(h.i);
        if ((await head.getAttribute('aria-expanded')) !== 'true') await head.click();
        await p.locator('[data-panel]').first().waitFor();
        await p.waitForTimeout(150);
        const grab = async (sel, sub) => {
          const links = await p.locator(sel).evaluateAll(as => as.map(a => ({ id: a.getAttribute('data-menu'), href: a.getAttribute('href'), text: a.textContent.trim().slice(0, 80) })));
          for (const l of links) if (!entries[l.id]) entries[l.id] = { ...l, group: h.label, groupIndex: h.i, submenu: sub || null };
        };
        await grab('[data-panel] a[data-menu]', null);
        const subs = await p.locator('[data-panel] button[data-submenu]').evaluateAll(bs => bs.map((x, i) => ({ i, ent: x.getAttribute('data-entries'), label: x.textContent.trim().slice(0, 40) })));
        for (const s of subs) {
          await p.locator('[data-panel] button[data-submenu]').nth(s.i).click();
          await p.locator('[data-subpanel]').first().waitFor();
          await grab('[data-subpanel] a[data-menu]', s.label);
          await p.keyboard.press('Escape');
          await p.waitForTimeout(150);
        }
        await p.keyboard.press('Escape');
        await p.waitForTimeout(150);
      }
      const ids = await p.locator('[data-group-head]').evaluateAll(hs => hs.flatMap(h => (h.getAttribute('data-entries') || '').split(' ')).filter(Boolean));
      out[u] = { groups: heads.length, listed: [...new Set(ids)].length, entries };
      console.log(u, 'groups', heads.length, 'listedIds', [...new Set(ids)].length, 'links', Object.keys(entries).length);
    } catch (e) { console.log(u, 'ERR', e.message.slice(0, 200)); await p.screenshot({ path: UX + '/logs/inv-' + u + '.png' }); }
    await c.close();
  }
  fs.writeFileSync(UX + '/menus.json', JSON.stringify(out, null, 1));
  await b.close();
})();
