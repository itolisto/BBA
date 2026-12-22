const fs = require('fs');
const path = require('path');
const { createRequire } = require('module');

// Layout: scripts/ux-capture/{lib,plans,fixtures,out}. Everything the run writes goes under UX (default out/, gitignored).
const HERE = path.resolve(__dirname, '..');
const REPO = path.resolve(HERE, '..', '..');
const UX = path.resolve(process.env.UX_OUT || path.join(HERE, 'out'));
const PLANS = path.join(HERE, 'plans');
const FIXTURES = path.join(HERE, 'fixtures');
// Playwright comes from the web workspace: UX_WEB_DIR when this worktree has no node_modules of its own.
const WEB_DIR = path.resolve(process.env.UX_WEB_DIR || path.join(REPO, 'web'));
let chromium;
try {
  chromium = createRequire(path.join(WEB_DIR, 'package.json'))('@playwright/test').chromium;
} catch (e) {
  console.error(`ux-capture: cannot load @playwright/test from ${WEB_DIR} (run npm ci in web/, or set UX_WEB_DIR to a checkout that has node_modules)`);
  process.exit(2);
}
const req = createRequire(path.join(WEB_DIR, 'package.json'));

// The stack under test: an isolated e2e lane, never the development stack (ports 4200 and 8080).
const WEB = process.env.UX_WEB_URL || (process.env.WEB_PORT ? `http://localhost:${process.env.WEB_PORT}` : '');
if (!WEB) {
  console.error('ux-capture: set WEB_PORT (14200 + the lane) or UX_WEB_URL to the web server of an isolated e2e lane stack (see README.md)');
  process.exit(2);
}
if (/:(4200|8080)\b/.test(WEB)) {
  console.error(`ux-capture: ${WEB} is the development stack; this tool only runs against an e2e lane (README.md)`);
  process.exit(2);
}
const PASS = process.env.BBA_DEMO_PASSWORD || '';
if (!PASS) {
  console.error('ux-capture: set BBA_DEMO_PASSWORD (the demo password of db/seeds/README.md, "Demo users")');
  process.exit(2);
}

/** Every string that reaches a file or a log goes through this: the demo password never does. */
const scrub = (s) => (PASS && typeof s === 'string' ? s.split(PASS).join('***') : s);
const scrubDeep = (o) => {
  if (typeof o === 'string') return scrub(o);
  if (Array.isArray(o)) return o.map(scrubDeep);
  if (o && typeof o === 'object') return Object.fromEntries(Object.entries(o).map(([k, v]) => [scrub(k), scrubDeep(v)]));
  return o;
};

async function launch() {
  return chromium.launch({ channel: 'chromium', headless: true });
}
async function newCtx(browser, vp = { width: 1280, height: 800 }) {
  return browser.newContext({ locale: 'es-GT', viewport: vp, baseURL: WEB, reducedMotion: 'reduce' });
}
async function signIn(page, email) {
  await page.goto('/ingresar');
  await page.getByLabel('Correo electrónico').fill(email);
  await page.getByLabel('Contraseña').fill(PASS);
  await page.getByRole('button', { name: 'Ingresar' }).click();
  await page.getByTestId('user-name').waitFor({ timeout: 30000 });
}

const slug = (s) =>
  String(s || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 40) || 'x';

// ---- the side menu (copied from web/e2e/support/menu.ts) ----
async function revealEntry(page, id) {
  await page.locator('[data-panel]').first().waitFor();
  if ((await page.locator(`[data-menu="${id}"]`).count()) > 0) return;
  const trigger = page.locator(`[data-submenu][data-entries~="${id}"]`).first();
  await trigger.click();
  await page.locator(`[data-subpanel] [data-menu="${id}"]`).first().waitFor();
}
async function openMenuEntry(page, id) {
  const head = page.locator(`[data-group-head][data-entries~="${id}"]`).first();
  await head.waitFor({ timeout: 15000 });
  if ((await head.getAttribute('aria-expanded')) !== 'true') await head.click();
  await page.waitForFunction(
    (sel) => document.querySelector(sel)?.getAttribute('aria-expanded') === 'true',
    `[data-group-head][data-entries~="${id}"]`,
    { timeout: 5000 }
  );
  await revealEntry(page, id);
  await page.locator(`[data-menu="${id}"]`).first().click();
}

const BUSY = 'bba-spinner, [aria-busy="true"], mat-progress-bar, [class*="skeleton"]';
async function settle(page, idleMs = 5000) {
  await page.waitForLoadState('networkidle', { timeout: idleMs }).catch(() => {});
  await page.waitForFunction((sel) => !document.querySelector(sel), BUSY, { timeout: 10000 }).catch(() => {});
  await page.waitForTimeout(350);
}

/** Closes dialogs left open: Escape, then "Descartar", then a Cancel/Close button; true when none remain. */
async function closeDialogs(page) {
  for (let i = 0; i < 6; i++) {
    const n = await page.locator('mat-dialog-container').count();
    if (!n) return true;
    await page.keyboard.press('Escape');
    await page.waitForTimeout(350);
    if (!(await page.locator('mat-dialog-container').count())) return true;
    const discard = page.locator('mat-dialog-container button').filter({ hasText: /^\s*(\w+\s)?Descartar/i }).last();
    if (await discard.count()) {
      await discard.click({ timeout: 2000 }).catch(() => {});
      await page.waitForTimeout(350);
      continue;
    }
    const cancel = page.locator('mat-dialog-container button').filter({ hasText: /^\s*(\w+\s)?(Cancelar|Cerrar|Volver|Salir)\s*$/i }).last();
    if (await cancel.count()) {
      await cancel.click({ timeout: 2000 }).catch(() => {});
      await page.waitForTimeout(350);
    }
  }
  return (await page.locator('mat-dialog-container').count()) === 0;
}

/** Grows the viewport to the scroll container's height, shoots, restores. The page scrolls inside mat-sidenav-content. */
async function shot(page, file, { full = true, vp = null } = {}) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const cur = vp || page.viewportSize();
  let grown = false;
  if (full) {
    const sh = await page.evaluate(() => {
      const sc = document.querySelector('mat-sidenav-content');
      return sc ? sc.scrollHeight : document.documentElement.scrollHeight;
    });
    if (sh > cur.height) {
      await page.setViewportSize({ width: cur.width, height: Math.min(sh, 6000) });
      await page.waitForTimeout(250);
      grown = true;
    }
  }
  await page.screenshot({ path: file });
  if (grown) {
    await page.setViewportSize(cur);
    await page.waitForTimeout(150);
  }
}
async function setVp(page, w, h) {
  await page.setViewportSize({ width: w, height: h });
  await page.waitForTimeout(450);
}

async function themeOf(page) {
  return page.evaluate(() => (document.body.classList.contains('dark-theme') ? 'dark' : 'light'));
}
async function setTheme(page, want) {
  if ((await themeOf(page)) === want) return;
  const t = page.locator('bba-theme-toggle button').first();
  if ((await t.count()) && (await t.isVisible().catch(() => false))) {
    await t.click({ timeout: 3000 }).catch(() => {});
    await page.waitForTimeout(300);
  }
  if ((await themeOf(page)) !== want) {
    await page.evaluate((w) => {
      document.body.classList.remove('light-theme', 'dark-theme');
      document.body.classList.add(w + '-theme');
    }, want);
    await page.waitForTimeout(200);
  }
}

// ---- in-page measurements ----
const PAGE_METRICS = () => {
  const vis = (el) => {
    const r = el.getBoundingClientRect();
    const s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
  };
  const txt = (el) => ((el && el.innerText) || '').replace(/\s+/g, ' ').trim();
  const label = (b) => {
    const c = b.cloneNode(true);
    c.querySelectorAll('mat-icon').forEach((i) => i.remove());
    return (c.textContent || '').replace(/\s+/g, ' ').trim() || b.getAttribute('aria-label') || '';
  };
  const main = document.querySelector('main') || document.body;
  const inMain = (sel) => [...main.querySelectorAll(sel)].filter((e) => !e.closest('mat-dialog-container') && vis(e));
  const h1 = inMain('h1');
  const header = main.querySelector('bba-page-header');
  const sub = header ? header.querySelector('.heading > p') : null;
  const firstHeading = inMain('h1,h2,h3')[0];
  const crumbs = inMain('nav[aria-label*="igas" i], nav[class*="breadcrumb" i], [class*="breadcrumb" i], [data-testid*="breadcrumb" i]');
  const back = inMain('button, a').filter((b) => {
    const icons = [...b.querySelectorAll('mat-icon')].map((i) => i.textContent.trim());
    return icons.includes('arrow_back') || icons.includes('arrow_back_ios_new') || /^(volver|regresar)/i.test(label(b));
  });
  const fields = inMain('bba-field');
  const matFields = inMain('mat-form-field');
  const hints = inMain('mat-hint');
  const INFO = ['info', 'help', 'help_outline', 'info_outline', 'question_mark', 'contact_support', 'lightbulb', 'tips_and_updates'];
  const infoIcons = inMain('mat-icon').filter((i) => INFO.includes(i.textContent.trim()));
  const btns = inMain('button');
  const cls = (b) => b.className || '';
  const filled = btns.filter((b) => /mat-mdc-unelevated-button/.test(cls(b)));
  const outlined = btns.filter((b) => /mat-mdc-outlined-button/.test(cls(b)));
  const textB = btns.filter((b) => /mat-mdc-button\b/.test(cls(b)) && !/unelevated|outlined/.test(cls(b)));
  const iconB = btns.filter((b) => /mat-mdc-icon-button/.test(cls(b)));
  const empty = inMain('bba-empty-state');
  const err = inMain('bba-error-state');
  const banners = inMain('bba-banner');
  const scroller = document.querySelector('mat-sidenav-content') || document.documentElement;
  const offenders = [];
  let offenderCount = 0;
  const limit = scroller.clientWidth + 1;
  const scrollParent = (el) => {
    for (let p = el.parentElement; p && p !== scroller; p = p.parentElement) {
      const o = getComputedStyle(p).overflowX;
      if (o === 'auto' || o === 'scroll' || o === 'hidden') return true;
    }
    return false;
  };
  main.querySelectorAll('*').forEach((el) => {
    const r = el.getBoundingClientRect();
    if (r.width > 0 && r.right > limit && !scrollParent(el) && vis(el)) {
      offenderCount++;
      if (offenders.length < 4) offenders.push(`${el.tagName.toLowerCase()}.${String(el.className || '').toString().slice(0, 50)}@${Math.round(r.right)}`);
    }
  });
  const innerScrollers = [...main.querySelectorAll('*')].filter((e) => {
    const o = getComputedStyle(e).overflowX;
    return (o === 'auto' || o === 'scroll') && e.scrollWidth > e.clientWidth + 1;
  }).length;
  const raw = (main.innerText || '').match(/\b[a-z]{2,14}\.[a-z][A-Za-z0-9]+\.[A-Za-z][A-Za-z0-9.]*\b/g) || [];
  return {
    h1: h1.length ? txt(h1[0]) : null,
    h1Count: h1.length,
    firstHeading: firstHeading ? txt(firstHeading) : null,
    framed: !!(header && header.classList.contains('framed')),
    pageHeader: !!header,
    lead: sub ? txt(sub) : null,
    breadcrumbs: crumbs.length > 0,
    backButton: back.length > 0,
    backLabels: back.slice(0, 2).map(label),
    fields: fields.length,
    matFormFields: matFields.length,
    fieldsWithHint: matFields.filter((f) => f.querySelector('mat-hint')).length,
    hints: hints.length,
    infoIcons: infoIcons.length,
    emptyState: empty.length ? txt(empty[0]).slice(0, 200) : null,
    errorState: err.length ? txt(err[0]).slice(0, 200) : null,
    banners: banners.slice(0, 3).map((b) => txt(b).slice(0, 140)),
    filledButtons: filled.length,
    filledLabels: filled.slice(0, 6).map(label),
    outlinedButtons: outlined.length,
    textButtons: textB.length,
    iconButtons: iconB.length,
    tables: inMain('table, bba-table').length,
    tableRows: inMain('tbody tr').length,
    kpiTiles: inMain('bba-kpi-tile').length,
    rawKeys: [...new Set(raw)].slice(0, 5),
    scroller: { sw: scroller.scrollWidth, cw: scroller.clientWidth, sh: scroller.scrollHeight, ch: scroller.clientHeight },
    overflowX: scroller.scrollWidth > scroller.clientWidth + 1 || document.documentElement.scrollWidth > document.documentElement.clientWidth + 1,
    overflowOffenders: offenderCount,
    overflowExamples: offenders,
    innerScrollers,
    viewport: [window.innerWidth, window.innerHeight]
  };
};

const DIALOG_METRICS = () => {
  const vis = (el) => {
    const r = el.getBoundingClientRect();
    const s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
  };
  const label = (b) => {
    const c = b.cloneNode(true);
    c.querySelectorAll('mat-icon').forEach((i) => i.remove());
    return (c.textContent || '').replace(/\s+/g, ' ').trim() || b.getAttribute('aria-label') || '';
  };
  const cs = [...document.querySelectorAll('mat-dialog-container')].filter(vis);
  const c = cs[cs.length - 1];
  if (!c) return null;
  const pane = c.closest('.cdk-overlay-pane') || c;
  const pr = pane.getBoundingClientRect();
  const cr = c.getBoundingClientRect();
  const titleEl = c.querySelector('[mat-dialog-title], .mat-mdc-dialog-title, h1, h2');
  const actions = c.querySelector('.mat-mdc-dialog-actions, mat-dialog-actions, [mat-dialog-actions]');
  const content = c.querySelector('mat-dialog-content, .mat-mdc-dialog-content, [mat-dialog-content]');
  let acts = [];
  let gaps = [];
  let wraps = false;
  let lastToEdge = null;
  let actionsStyle = null;
  if (actions) {
    const ar = actions.getBoundingClientRect();
    const as = getComputedStyle(actions);
    actionsStyle = { gap: as.gap, justify: as.justifyContent, wrap: as.flexWrap, padding: as.padding, flexDirection: as.flexDirection, rect: [Math.round(ar.left), Math.round(ar.right), Math.round(ar.top), Math.round(ar.bottom)] };
    const bs = [...actions.querySelectorAll('button')].filter(vis).map((b) => {
      const r = b.getBoundingClientRect();
      return { label: label(b), classes: b.className, left: r.left, right: r.right, top: r.top, bottom: r.bottom, width: r.width, height: r.height, disabled: b.disabled };
    });
    bs.sort((a, b) => a.left - b.left || a.top - b.top);
    acts = bs.map((b) => ({ label: b.label, variant: /unelevated/.test(b.classes) ? (/accent/.test(b.classes) ? 'accent' : 'filled') : /outlined/.test(b.classes) ? 'outlined' : /icon-button/.test(b.classes) ? 'icon' : /mat-mdc-button/.test(b.classes) ? 'text' : 'other', warn: /\bwarn\b/.test(b.classes), width: +b.width.toFixed(1), height: +b.height.toFixed(1), disabled: b.disabled, classes: b.classes }));
    for (let i = 1; i < bs.length; i++) {
      const sameRow = Math.abs(bs[i].top - bs[i - 1].top) < 6;
      if (sameRow) gaps.push(+(bs[i].left - bs[i - 1].right).toFixed(1));
      else wraps = true;
    }
    if (bs.length) {
      const rightmost = bs.reduce((m, b) => (b.right > m.right ? b : m), bs[0]);
      lastToEdge = { toContainerRight: +(cr.right - rightmost.right).toFixed(1), toPaneRight: +(pr.right - rightmost.right).toFixed(1), toActionsRight: +(ar.right - rightmost.right).toFixed(1), toBottom: +(cr.bottom - rightmost.bottom).toFixed(1) };
    }
  }
  const pw = Math.round(pr.width);
  const sizes = [[440, 'sm'], [640, 'md'], [760, 'lg'], [1060, 'xl']];
  const near = sizes.reduce((m, s) => (Math.abs(s[0] - pw) < Math.abs(m[0] - pw) ? s : m), sizes[0]);
  const paneCls = String(pane.className);
  return {
    title: titleEl ? (titleEl.innerText || '').replace(/\s+/g, ' ').trim() : null,
    paneClasses: paneCls.replace(/cdk-overlay-pane|mat-mdc-dialog-panel/g, '').trim(),
    drawer: /bba-drawer/.test(paneCls),
    navy: /navy-dialog/.test(paneCls),
    paneWidth: pw,
    paneHeight: Math.round(pr.height),
    sizeClass: /bba-drawer/.test(paneCls) ? 'drawer' : Math.abs(near[0] - pw) <= 6 ? near[1] : `custom-${pw}`,
    actionsFound: !!actions,
    actionsStyle,
    actions: acts,
    gaps,
    minGap: gaps.length ? Math.min(...gaps) : null,
    wraps,
    lastToEdge,
    fields: c.querySelectorAll('bba-field').length,
    matFormFields: c.querySelectorAll('mat-form-field').length,
    hints: c.querySelectorAll('mat-hint').length,
    fieldsWithHint: [...c.querySelectorAll('mat-form-field')].filter((f) => f.querySelector('mat-hint')).length,
    contentScrolls: content ? content.scrollHeight > content.clientHeight + 1 : null,
    contentH: content ? [content.scrollHeight, content.clientHeight] : null,
    stacked: cs.length,
    viewport: [window.innerWidth, window.innerHeight]
  };
};

const OPENER_RX = /^(nuevo|nueva|nuevos|nuevas|agregar|añadir|anadir|crear|registrar|editar|importar|cargar|asignar|configurar|solicitar|anular|rechazar|aprobar|validar|contabilizar|cerrar|abrir|generar|emitir|reabrir|modificar|autorizar|reversar|conciliar|pagar|cobrar|desembolsar|liquidar|depurar|enviar|revisar|devolver|cambiar|reactivar|desactivar|suspender|bloquear|activar|trasladar|transferir|ajustar|vincular)\b/i;

module.exports = { fs, path, chromium, UX, REPO, HERE, PLANS, FIXTURES, WEB, PASS, scrub, scrubDeep, launch, newCtx, signIn, slug, openMenuEntry, settle, closeDialogs, shot, setVp, setTheme, themeOf, PAGE_METRICS, DIALOG_METRICS, OPENER_RX, req };
