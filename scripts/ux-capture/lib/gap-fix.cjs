const G = require('./gaplib.cjs');
const { C } = G;
(async () => {
  const b = await C.launch();
  const { page } = await G.session(b, 'rrhh');
  await G.go(page, '/nomina/personal/suspensiones');
  await G.capPage(page, { area: 'payroll', entry: 'payroll-suspensions', user: 'rrhh', tag: 'with-row' });
  await b.close();
})();
