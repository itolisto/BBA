const G = require('./gaplib.cjs');
const { C } = G;
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'admin');
  await G.go(page, '/bitacora');
  const rows = page.locator('main tbody tr');
  const n = await rows.count();
  const texts = await rows.allInnerTexts();
  const want = [/Cr[ií]tic/, /Advertencia/, /Revisi|Cierre|Anula|Cambio|Dep[oó]sito|Creaci/];
  const seen = new Set();
  for (const w of want) {
    const i = texts.findIndex((t, k) => w.test(t) && !/Inicio de sesión/.test(t) && !seen.has(k));
    if (i < 0) { console.log('none for', String(w)); continue; }
    seen.add(i);
    await rows.nth(i).locator('button.row-link').click();
    await page.locator('mat-dialog-container').waitFor();
    await G.capDialog(page, { area: 'audit', entry: 'audit-log', user: 'admin', name: 'detalle-' + String(w).replace(/[^a-z]/gi, '').slice(0, 10) + '-fila' + i, opener: texts[i].replace(/\s+/g, ' ').slice(0, 60) });
    if (seen.size >= 2) break;
  }
  await b.close();
})();
