// Usage (WEB_PORT and BBA_DEMO_PASSWORD set; see README.md): node lib/capture.cjs --phase A|B|C [--plan plan.json] [--user admin] [--ids a,b] [--from N] [--to N] [--suffix @cajero]
// Resumable: one result file per (entry, phase) in UX/work; an entry with a file is skipped. A watchdog ends the process (exit 75)
// when one entry hangs, after writing an error record for it; the driver loop restarts the script.
const C = require('./common.cjs');
const { fs, path, UX, scrub, scrubDeep, slug } = C;

const argv = process.argv.slice(2);
const arg = (k, d = null) => {
  const i = argv.indexOf('--' + k);
  return i >= 0 ? argv[i + 1] : d;
};
const PHASE = arg('phase', 'A');
const PLAN = arg('plan', 'plan.json'); // a path, or the name of a file in plans/
const SUFFIX = arg('suffix', '');
const WATCHDOG = { A: 150000, B: 150000, C: 420000 }[PHASE];
const MAX_OPENERS = 6;
fs.mkdirSync(UX + '/work', { recursive: true });

const planPath = fs.existsSync(PLAN) ? PLAN : path.join(C.PLANS, PLAN);
let plan = JSON.parse(fs.readFileSync(planPath));
if (arg('user')) plan = plan.filter((e) => e.user === arg('user'));
if (arg('ids')) plan = plan.filter((e) => arg('ids').split(',').includes(e.id));
plan = plan.slice(Number(arg('from', 0)), arg('to') ? Number(arg('to')) : undefined);

const workFile = (e) => `${UX}/work/${e.id}${SUFFIX}.${PHASE}.json`;
const shotFile = (e, name) => `${UX}/shots/${e.area}/${e.id}${SUFFIX}__${name}.png`;
const rel = (f) => path.relative(UX + '/shots', f);

// ---- diagnostics ----
let diag;
let blockWrites = false;
const resetDiag = () => (diag = { console: [], pageErrors: [], http: [], blocked: [], downloads: [] });
resetDiag();

function attach(page) {
  page.on('console', (m) => {
    if (m.type() === 'error') diag.console.push(scrub(m.text()).slice(0, 240));
  });
  page.on('pageerror', (e) => diag.pageErrors.push(scrub(String(e.message || e)).slice(0, 240)));
  page.on('response', (r) => {
    const u = r.url();
    if (u.includes('/api/') && r.status() >= 400) diag.http.push(`${r.status()} ${r.request().method()} ${new URL(u).pathname}`);
  });
  page.on('download', (d) => diag.downloads.push(scrub(d.suggestedFilename())));
  page.context().route('**/api/**', (route) => {
    const req = route.request();
    const m = req.method();
    const p = new URL(req.url()).pathname;
    if (blockWrites && !['GET', 'HEAD', 'OPTIONS'].includes(m) && !p.includes('/auth/')) {
      diag.blocked.push(`${m} ${p}`);
      return route.abort('blockedbyclient');
    }
    return route.continue();
  });
}

// ---- navigation ----
async function ensureSignedIn(page, user) {
  const hasRail = async () => (await page.locator('[data-group-head]').count()) > 0;
  if (page.url().includes('/ingresar') || !(await hasRail())) {
    // the navy workspaces (boards) draw no rail: the splash does
    if (!page.url().includes('/ingresar')) {
      await page.goto('/');
      await page.locator('[data-group-head]').first().waitFor({ timeout: 8000 }).catch(() => {});
    }
    if (page.url().includes('/ingresar') || !(await hasRail())) {
      await C.signIn(page, user + '@example.test');
      await C.settle(page, 3000);
    }
  }
}
async function navigateEntry(page, e) {
  await C.closeDialogs(page);
  await ensureSignedIn(page, e.user);
  let viaMenu = true;
  try {
    if (e.direct) throw new Error('direct');
    await C.openMenuEntry(page, e.id);
    await page.waitForTimeout(400);
    // an unsaved-changes guard may have asked: discard
    if (await page.locator('mat-dialog-container').count()) await C.closeDialogs(page);
  } catch (err) {
    viaMenu = false;
    await C.closeDialogs(page);
    await page.goto(e.href);
  }
  await C.settle(page);
  if (page.url().includes('/ingresar')) {
    await ensureSignedIn(page, e.user);
    await page.goto(e.href);
    await C.settle(page);
  }
  return viaMenu;
}

// ---- capture of a page in three variants ----
async function pageCapture(page, e, tag, extra = {}) {
  const prefix = tag ? tag + '__' : '';
  const shots = [];
  const url = page.url();
  const rec = { kind: 'page', entry: e.id, user: e.user, area: e.area, tag: tag || 'page', url, path: new URL(url).pathname, shots, ...extra };
  await C.setTheme(page, 'light');
  await C.setVp(page, 1280, 800);
  rec.metrics = await page.evaluate(C.PAGE_METRICS);
  let f = shotFile(e, `${prefix}light-1280`);
  await C.shot(page, f);
  shots.push(rel(f));
  await C.setTheme(page, 'dark');
  f = shotFile(e, `${prefix}dark-1280`);
  await C.shot(page, f);
  shots.push(rel(f));
  rec.darkApplied = (await C.themeOf(page)) === 'dark';
  await C.setTheme(page, 'light');
  await C.setVp(page, 768, 1024);
  await C.settle(page, 2000);
  rec.metrics768 = await page.evaluate(C.PAGE_METRICS);
  f = shotFile(e, `${prefix}light-768`);
  await C.shot(page, f);
  shots.push(rel(f));
  await C.setVp(page, 1280, 800);
  rec.overflow768 = rec.metrics768.overflowX;
  rec.consoleErrors = diag.console.slice(0, 8);
  rec.pageErrors = diag.pageErrors.slice(0, 4);
  rec.httpErrors = diag.http.slice(0, 8);
  return rec;
}

// ---- rows ----
async function tagRow(page) {
  return page.evaluate(() => {
    const vis = (el) => {
      const r = el.getBoundingClientRect();
      const s = getComputedStyle(el);
      return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
    };
    document.querySelectorAll('[data-ux-row]').forEach((x) => x.removeAttribute('data-ux-row'));
    const main = document.querySelector('main') || document.body;
    const rows = [...main.querySelectorAll('tbody tr')].filter((r) => vis(r) && !r.closest('mat-dialog-container'));
    if (!rows.length) return { found: false, reason: 'no-rows' };
    for (const row of rows.slice(0, 3)) {
      const a = [...row.querySelectorAll('a[href]')].find((x) => {
        const h = x.getAttribute('href') || '';
        return vis(x) && h && !h.startsWith('mailto:') && !h.startsWith('tel:') && !h.startsWith('http') && !x.hasAttribute('download') && x.target !== '_blank';
      });
      if (a) {
        a.setAttribute('data-ux-row', '1');
        return { found: true, kind: 'link', href: a.getAttribute('href'), text: (a.innerText || '').trim().slice(0, 60) };
      }
    }
    const row = rows[0];
    const cur = getComputedStyle(row).cursor;
    if (cur === 'pointer' || row.getAttribute('role') === 'button' || row.hasAttribute('tabindex') || row.hasAttribute('data-clickable')) {
      row.setAttribute('data-ux-row', '1');
      return { found: true, kind: 'row', text: (row.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 60) };
    }
    return { found: false, reason: 'rows-not-clickable', rows: rows.length };
  });
}
/** Clicks the tagged row; answers 'navigated', 'dialog' or 'none'. */
async function clickRow(page) {
  const q0 = page.url();
  await page.locator('[data-ux-row="1"]').first().click({ timeout: 5000 });
  for (let i = 0; i < 30; i++) {
    await page.waitForTimeout(100);
    if (await page.locator('mat-dialog-container').count()) return 'dialog';
    if (page.url() !== q0) return 'navigated';
  }
  return page.url() !== q0 ? 'navigated' : 'none';
}

// ---- dialogs ----
async function captureDialog(page, e, ctx, n, opener, base) {
  const rec = { kind: 'dialog', entry: e.id, user: e.user, area: e.area, context: ctx, opener, url: page.url(), path: new URL(page.url()).pathname, shots: [] };
  await C.settle(page, 2500);
  for (let i = 0; i < 12; i++) {
    const m = await page.evaluate(C.DIALOG_METRICS);
    if (m && m.title && m.actions.length) break;
    await page.waitForTimeout(350);
  }
  await page.waitForTimeout(200);
  rec.m1280 = await page.evaluate(C.DIALOG_METRICS);
  rec.title = rec.m1280 && rec.m1280.title;
  const name = `dialog-${ctx}-${n}-${slug(rec.title || opener.label)}`;
  let f = shotFile(e, `${name}__light-1280`);
  await C.shot(page, f, { full: false });
  rec.shots.push(rel(f));
  await C.setVp(page, 768, 1024);
  rec.m768 = await page.evaluate(C.DIALOG_METRICS);
  f = shotFile(e, `${name}__light-768`);
  await C.shot(page, f, { full: false });
  rec.shots.push(rel(f));
  await C.setVp(page, 1280, 800);
  Object.assign(rec, base);
  return rec;
}

const TAG_BY_LABEL = (arg) => {
  const { label, rx, index } = arg;
  const vis = (el) => {
    const r = el.getBoundingClientRect();
    const s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
  };
  const lab = (b) => {
    const c = b.cloneNode(true);
    c.querySelectorAll('mat-icon').forEach((i) => i.remove());
    return (c.textContent || '').replace(/\s+/g, ' ').trim();
  };
  document.querySelectorAll('[data-ux-op]').forEach((x) => x.removeAttribute('data-ux-op'));
  const main = document.querySelector('main') || document.body;
  const re = new RegExp(rx, 'i');
  const list = [...main.querySelectorAll('button')].filter((b) => !b.closest('mat-dialog-container') && !b.closest('tbody') && vis(b) && !b.disabled && re.test(lab(b)));
  if (label === null) return list.map((b) => lab(b));
  const t = list.find((b) => lab(b) === label);
  if (!t) return null;
  t.setAttribute('data-ux-op', '1');
  return label;
};

async function runOpeners(page, e, ctx, out) {
  blockWrites = true;
  let found = await page.evaluate(TAG_BY_LABEL, { label: null, rx: C.OPENER_RX.source });
  if (!found.length) {
    await page.waitForTimeout(1500);
    found = await page.evaluate(TAG_BY_LABEL, { label: null, rx: C.OPENER_RX.source });
  }
  const labels = [...new Set(found)].slice(0, MAX_OPENERS);
  const rowMenu = await page.evaluate(() => {
    document.querySelectorAll('[data-ux-rowmenu]').forEach((x) => x.removeAttribute('data-ux-rowmenu'));
    const main = document.querySelector('main') || document.body;
    const b = [...main.querySelectorAll('tbody tr button[aria-haspopup="menu"]')].find((x) => {
      const r = x.getBoundingClientRect();
      return r.width > 0 && r.height > 0 && !x.disabled;
    });
    if (b) b.setAttribute('data-ux-rowmenu', '1');
    return !!b;
  });
  const items = labels.map((l) => ({ label: l, row: false }));
  if (rowMenu) items.push({ label: '(menú de acciones de la primera fila)', row: true });
  out.openersTried = (out.openersTried || []).concat(items.map((i) => `${ctx}:${i.label}`));
  let n = 0;
  for (const it of items) {
    n++;
    const rec0 = { entry: e.id, context: ctx, opener: it, n };
    try {
      await C.closeDialogs(page);
      const url0 = page.url();
      const path0 = new URL(url0).pathname;
      resetDiag();
      if (it.row) {
        const ok = await page.evaluate(() => {
          const b = document.querySelector('[data-ux-rowmenu="1"]');
          return !!b;
        });
        if (!ok) { out.records.push({ kind: 'opener', ...rec0, result: 'row-menu-gone' }); continue; }
        await page.locator('[data-ux-rowmenu="1"]').first().click({ timeout: 4000 });
        const mi = page.locator('[role="menuitem"]').first();
        await mi.waitFor({ timeout: 2500 });
        it.firstItem = ((await mi.innerText()) || '').replace(/\s+/g, ' ').trim();
        if (!(await mi.isEnabled())) { await page.keyboard.press('Escape'); out.records.push({ kind: 'opener', ...rec0, result: 'menu-item-disabled' }); continue; }
        await mi.click({ timeout: 3000 });
      } else {
        const tagged = await page.evaluate(TAG_BY_LABEL, { label: it.label, rx: C.OPENER_RX.source });
        if (!tagged) { out.records.push({ kind: 'opener', ...rec0, result: 'gone-after-rerender' }); continue; }
        await page.locator('[data-ux-op="1"]').first().click({ timeout: 4000 });
      }
      let result = 'none';
      let toPath;
      for (let i = 0; i < 28; i++) {
        await page.waitForTimeout(100);
        if (await page.locator('mat-dialog-container').count()) { result = 'dialog'; break; }
        if (new URL(page.url()).pathname !== path0) { result = 'navigated'; toPath = new URL(page.url()).pathname; break; }
      }
      const base = { blocked: diag.blocked.slice(), downloads: diag.downloads.slice() };
      if (result === 'dialog') {
        const d = await captureDialog(page, e, ctx, n, it, base);
        out.records.push(d);
        out.shots.push(...d.shots);
        base.blocked = diag.blocked.slice();
      } else if (result === 'navigated') {
        const tag = `open-${ctx}-${n}-${slug(it.label)}`;
        const prec = await pageCapture(page, e, tag, { opener: it, openedFrom: url0 });
        out.records.push(prec);
        out.shots.push(...prec.shots);
        blockWrites = true;
        await page.goBack().catch(() => {});
        await C.settle(page, 3000);
      } else {
        const snack = await page.locator('.mat-mdc-snack-bar-container').first().innerText().catch(() => null);
        out.records.push({ kind: 'opener', ...rec0, result: 'no-effect', toast: snack && scrub(snack).slice(0, 160), ...base });
      }
      out.records.push({ kind: 'opener', ...rec0, result, blocked: diag.blocked.slice(), downloads: diag.downloads.slice(), consoleErrors: diag.console.slice(0, 4), toUrl: toPath, title: result === 'dialog' ? out.records[out.records.length - 1].title : undefined });
      if (!(await C.closeDialogs(page))) await page.reload();
      if (page.url() !== url0) {
        await page.goto(url0);
        await C.settle(page, 3000);
      }
    } catch (err) {
      out.records.push({ kind: 'opener', ...rec0, result: 'error', error: scrub(String(err.message || err)).slice(0, 240) });
      await C.closeDialogs(page).catch(() => {});
    }
  }
  blockWrites = false;
}

// ---- phases ----
async function phaseA(page, e) {
  const out = { entry: e.id, user: e.user, area: e.area, phase: 'A', href: e.href, records: [], shots: [] };
  resetDiag();
  out.viaMenu = await navigateEntry(page, e);
  const rec = await pageCapture(page, e, '', { viaMenu: out.viaMenu });
  out.records.push(rec);
  out.shots.push(...rec.shots);
  return out;
}

async function phaseB(page, e) {
  const out = { entry: e.id, user: e.user, area: e.area, phase: 'B', records: [], shots: [] };
  resetDiag();
  await navigateEntry(page, e);
  const row = await tagRow(page);
  out.row = row;
  if (!row.found) return out;
  const how = await clickRow(page);
  out.rowClick = how;
  if (how === 'navigated') {
    await C.settle(page);
    const rec = await pageCapture(page, e, 'detail', { row });
    out.records.push(rec);
    out.shots.push(...rec.shots);
    out.detailPath = rec.path;
  } else if (how === 'dialog') {
    const d = await captureDialog(page, e, 'row', 0, { label: '(clic en la primera fila)' }, {});
    out.records.push(d);
    out.shots.push(...d.shots);
    await C.closeDialogs(page);
  }
  return out;
}

async function phaseC(page, e) {
  const out = { entry: e.id, user: e.user, area: e.area, phase: 'C', records: [], shots: [] };
  resetDiag();
  await navigateEntry(page, e);
  await runOpeners(page, e, 'list', out);
  // the first record's page, if the row opens one
  await navigateEntry(page, e);
  const row = await tagRow(page);
  if (row.found) {
    const how = await clickRow(page);
    if (how === 'navigated') {
      await C.settle(page);
      out.detailPath = new URL(page.url()).pathname;
      await runOpeners(page, e, 'detail', out);
    } else if (how === 'dialog') {
      out.rowOpensDialog = true;
      await C.closeDialogs(page);
    }
  }
  return out;
}

const RUN = { A: phaseA, B: phaseB, C: phaseC };

async function main() {
  const todo = plan.filter((e) => !fs.existsSync(workFile(e)));
  console.log(`phase ${PHASE}: ${plan.length} in plan, ${todo.length} to do`);
  if (!todo.length) return;
  const browser = await C.launch();
  const ctxs = {};
  for (const e of todo) {
    const t0 = Date.now();
    const dog = setTimeout(() => {
      fs.writeFileSync(workFile(e), JSON.stringify({ entry: e.id, user: e.user, area: e.area, phase: PHASE, error: 'watchdog-timeout', records: [], shots: [] }));
      console.log(`${e.id}: WATCHDOG`);
      process.exit(75);
    }, WATCHDOG);
    try {
      if (!ctxs[e.user]) {
        const ctx = await C.newCtx(browser);
        const page = await ctx.newPage();
        resetDiag();
        attach(page);
        await C.signIn(page, e.user + '@example.test');
        await C.settle(page, 3000);
        ctxs[e.user] = { ctx, page };
      }
      const { page } = ctxs[e.user];
      let out;
      try {
        out = await RUN[PHASE](page, e);
      } catch (err) {
        out = { entry: e.id, user: e.user, area: e.area, phase: PHASE, error: scrub(String(err.message || err)).split('\n')[0].slice(0, 300), records: [], shots: [] };
        blockWrites = false;
        await C.setVp(page, 1280, 800).catch(() => {});
        await C.setTheme(page, 'light').catch(() => {});
        await C.closeDialogs(page).catch(() => {});
        await page.goto('/').catch(() => {});
      }
      out.seconds = Math.round((Date.now() - t0) / 1000);
      fs.writeFileSync(workFile(e), JSON.stringify(scrubDeep(out)));
      console.log(`${e.id}${SUFFIX} [${e.user}] ${out.error ? 'ERROR ' + out.error : out.records.length + ' records, ' + out.shots.length + ' shots'} ${out.seconds}s`);
    } finally {
      clearTimeout(dog);
    }
  }
  await browser.close();
}
main().catch((e) => {
  console.log('FATAL', scrub(String(e.message || e)).slice(0, 300));
  process.exit(1);
});
