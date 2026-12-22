// Helpers for the gap pass: sessions per user, page/dialog captures like capture.cjs, writes allowed.
const C = require('./common.cjs');
const { fs, path, UX, scrub, scrubDeep, slug } = C;
const OUT = UX + '/metrics-gap.jsonl';
fs.mkdirSync(UX, { recursive: true });

let diag;
const reset = () => (diag = { console: [], pageErrors: [], http: [] });
reset();
const rel = (f) => path.relative(UX + '/shots', f);
const append = (rec) => fs.appendFileSync(OUT, JSON.stringify(scrubDeep(rec)) + '\n');

async function session(browser, user, vp) {
  const ctx = await C.newCtx(browser, vp);
  const page = await ctx.newPage();
  page.setDefaultTimeout(8000);
  page.on('console', (m) => { if (m.type() === 'error') diag.console.push(scrub(m.text()).slice(0, 240)); });
  page.on('pageerror', (e) => diag.pageErrors.push(scrub(String(e.message || e)).slice(0, 240)));
  page.on('response', (r) => {
    const u = r.url();
    if (u.includes('/api/') && r.status() >= 400) diag.http.push(`${r.status()} ${r.request().method()} ${new URL(u).pathname}`);
  });
  await C.signIn(page, user + '@example.test');
  await C.settle(page, 3000);
  reset();
  return { ctx, page, user };
}
async function go(page, href) {
  await C.closeDialogs(page);
  await page.goto(href);
  await C.settle(page);
}
function f(area, entry, user, name) {
  return `${UX}/shots/${area}/gap__${entry}${user && user !== 'admin' ? '@' + user : ''}__${name}.png`;
}
/** page: three variants + metrics, one record. */
async function capPage(page, { area, entry, user, tag = 'page', note }) {
  const prefix = tag === 'page' ? '' : tag + '__';
  const shots = [];
  const rec = { kind: 'page', entry, user, area, tag, gap: true, url: page.url(), path: new URL(page.url()).pathname, shots };
  if (note) rec.note = note;
  await C.setTheme(page, 'light');
  await C.setVp(page, 1280, 800);
  await C.settle(page, 2500);
  rec.metrics = await page.evaluate(C.PAGE_METRICS);
  let file = f(area, entry, user, `${prefix}light-1280`);
  await C.shot(page, file); shots.push(rel(file));
  await C.setTheme(page, 'dark');
  file = f(area, entry, user, `${prefix}dark-1280`);
  await C.shot(page, file); shots.push(rel(file));
  rec.darkApplied = (await C.themeOf(page)) === 'dark';
  await C.setTheme(page, 'light');
  await C.setVp(page, 768, 1024);
  await C.settle(page, 2000);
  rec.metrics768 = await page.evaluate(C.PAGE_METRICS);
  file = f(area, entry, user, `${prefix}light-768`);
  await C.shot(page, file); shots.push(rel(file));
  await C.setVp(page, 1280, 800);
  rec.overflow768 = rec.metrics768.overflowX;
  rec.consoleErrors = diag.console.slice(0, 8);
  rec.pageErrors = diag.pageErrors.slice(0, 4);
  rec.httpErrors = diag.http.slice(0, 8);
  reset();
  append(rec);
  console.log(`  page ${entry}@${user} ${tag} h1=${rec.metrics.h1} rows=${rec.metrics.tableRows} ov768=${rec.overflow768} raw=${rec.metrics.rawKeys.join(',')} err=${rec.consoleErrors.length + rec.pageErrors.length}`);
  return rec;
}
/** dialog open now: two variants, record; then Escape (never confirms). */
async function capDialog(page, { area, entry, user, ctx = 'list', name, opener = '', close = true }) {
  const rec = { kind: 'dialog', entry, user, area, context: ctx, opener: { label: opener }, gap: true, url: page.url(), path: new URL(page.url()).pathname, shots: [] };
  await C.settle(page, 2000);
  for (let i = 0; i < 12; i++) {
    const m = await page.evaluate(C.DIALOG_METRICS);
    if (m && m.title && m.actions.length) break;
    await page.waitForTimeout(350);
  }
  await page.waitForTimeout(200);
  rec.m1280 = await page.evaluate(C.DIALOG_METRICS);
  rec.title = rec.m1280 && rec.m1280.title;
  const nm = `dialog-${ctx}-${slug(name || rec.title || opener)}`;
  let file = f(area, entry, user, `${nm}__light-1280`);
  await C.shot(page, file, { full: false }); rec.shots.push(rel(file));
  await C.setVp(page, 768, 1024);
  rec.m768 = await page.evaluate(C.DIALOG_METRICS);
  file = f(area, entry, user, `${nm}__light-768`);
  await C.shot(page, file, { full: false }); rec.shots.push(rel(file));
  await C.setVp(page, 1280, 800);
  rec.consoleErrors = diag.console.slice(0, 4);
  rec.httpErrors = diag.http.slice(0, 6);
  reset();
  append(rec);
  console.log(`  dialog ${entry}@${user} "${rec.title}" size=${rec.m1280 && rec.m1280.sizeClass}`);
  if (close) await C.closeDialogs(page);
  return rec;
}
function note(msg) { console.log('  NOTE ' + msg); append({ kind: 'note', msg }); }
module.exports = { C, session, go, capPage, capDialog, note, reset, diag: () => diag, append };
