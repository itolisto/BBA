const G = require('./gaplib.cjs');
const { C } = G;
(async () => {
  const b = await C.launch();
  const te = await G.session(b, 'tesoreria');
  const page = te.page;
  const step = async (name, fn) => { try { await fn(); } catch (e) { G.note(`${name}: ${String(e.message).split('\n')[0]}`); await C.closeDialogs(page).catch(() => {}); } };
  for (const [lab, nm] of [['Sin acreditar', 'sin-acreditar'], ['Confirmar', 'confirmar-deposito']]) {
    await step(nm, async () => {
      await G.go(page, '/tesoreria/depositos-en-transito');
      await page.locator('main tbody tr').filter({ hasText: 'UX-0001' }).getByRole('button', { name: lab }).click();
      await page.locator('mat-dialog-container').waitFor();
      await G.capDialog(page, { area: 'treasury', entry: 'deposits-in-transit', user: 'tesoreria', name: nm, opener: lab, close: nm === 'sin-acreditar' });
    });
  }
  console.log(await page.evaluate(() => { const d = document.querySelector('mat-dialog-container'); return d ? { t: d.innerText.replace(/\s+/g, ' ').slice(0, 500), btn: [...d.querySelectorAll('button')].map((x) => x.innerText.replace(/\s+/g, ' ').trim()) } : 'none'; }));
  await b.close();
})();
