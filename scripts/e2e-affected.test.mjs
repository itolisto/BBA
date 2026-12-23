// Tests of scripts/e2e-affected.mjs: node --test scripts/e2e-affected.test.mjs (from the repository root).
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, describe, it } from 'node:test';

const scratch = mkdtempSync(join(tmpdir(), 'e2e-affected-'));
process.env['BBA_E2E_LEDGER'] = join(scratch, 'ledger.json');
process.env['BBA_E2E_FOOTPRINT'] = join(scratch, 'footprint.json');
const lib = await import('./e2e-affected.mjs');
const { REPO, affectedBy, analyse, specFiles, normaliseVersion, upwardEdges, supertypesOf, parseModuleTable, unitOf } = lib;

const stem = (spec) => spec.replace(/^e2e\//, '').replace(/\.spec\.ts$/, '');
const smoke = ['auth.sign-in', 'menu.rail', 'shell.my-account', 'ux.origin-back', 'reporting.home'];
const specs = specFiles();
const featureModules = () => [...new Set(specs.flatMap((spec) => [...analyse(spec).modules.keys()]))].sort();

describe('the map', () => {
  it('is complete: nothing unmapped, no unknown migration prefix', () => {
    assert.deepEqual(lib.check(), []);
    assert.equal(specs.length, 140);
  });

  it('reads the module table like ModuleDependencyTest does', () => {
    const table = parseModuleTable(readFileSync(join(REPO, 'backend/CLAUDE.md'), 'utf8'));
    assert.deepEqual(table.modules.get('ledger').prefixes, ['coa', 'per', 'jrn']);
    assert.deepEqual(table.modules.get('tax').prefixes, ['tax']);
    assert.deepEqual(table.modules.get('purchasing').prefixes, ['pur', 'pay']);
    assert.deepEqual(table.modules.get('platform').prefixes, []);
    assert.ok(table.modules.get('reporting').deps.has('payroll') && !table.modules.get('reporting').deps.has('reporting'));
    assert.ok(table.modules.get('payroll').deps.has('kernel'), 'base expands to its four modules');
  });

  it('derives the six upward implementations the backend guide names', () => {
    const has = (declarer, iface, implementer) =>
      upwardEdges().some((edge) => edge.declarer === declarer && edge.iface === iface && edge.implementer === implementer);
    assert.ok(has('ledger', 'PeriodCloseChecks', 'payroll'), 'PeriodCloseChecks answered by an upper module');
    for (const module of ['assets', 'association', 'purchasing', 'sales', 'treasury'])
      assert.ok(has('ledger', 'PeriodCloseChecks', module), module);
    assert.ok(has('sales', 'FelCertifier', 'integrations'));
    assert.ok(has('payroll', 'AttendanceHolds', 'sales'));
    assert.ok(has('payroll', 'SalaryAdvances', 'purchasing'));
    assert.ok(has('purchasing', 'FixedAssetIntake', 'assets'));
    assert.ok(has('sales', 'FixedAssetSales', 'assets'));
    assert.ok(!upwardEdges().some((edge) => edge.declarer === edge.implementer), 'an interface is not an edge to its own module');
  });

  it('reads supertypes on one line, across lines, with a constructor and anonymously', () => {
    const names = supertypesOf(`
class A(private val x: Int) : First, Second<Int> {}
internal class B(
    private val y: String = "(",
) : Third {}
class C :
    Fourth {
}
val z = object : Fifth { }
class D(val q: Int) { fun f(): NotASupertype = TODO() }
`);
    for (const name of ['First', 'Second', 'Third', 'Fourth', 'Fifth']) assert.ok(names.has(name), name);
    assert.ok(!names.has('NotASupertype'));
  });
});

describe('what a change selects', () => {
  it('a change in an area selects its specs and the smoke set, not the specs that never reach it', () => {
    const selected = new Set(affectedBy(['web/projects/areas/payroll/src/x.ts']).map(stem));
    for (const spec of specs.map(stem).filter((name) => name.startsWith('payroll.'))) assert.ok(selected.has(spec), spec);
    for (const name of smoke) assert.ok(selected.has(name), name);
    const salesWithoutPayroll = specs.filter((spec) => stem(spec).startsWith('sales.') && !analyse(spec).areas.has('payroll'));
    assert.ok(salesWithoutPayroll.length > 10);
    for (const spec of salesWithoutPayroll) assert.ok(!selected.has(stem(spec)), spec);
    assert.ok(selected.size < specs.length / 3, `${selected.size} specs`);
  });

  it('a change in a backend module selects exactly the specs whose closure holds it', () => {
    let excluded = 0;
    for (const module of featureModules()) {
      const selected = new Set(affectedBy([`backend/modules/${module}/src/main/kotlin/x.kt`]));
      for (const spec of specs) {
        assert.equal(selected.has(spec), analyse(spec).modules.has(module), `${module}: ${spec}`);
        if (!selected.has(spec)) excluded++;
      }
    }
    assert.ok(excluded > 0, 'some module is outside some spec closure');
    // A spec of the organisation screens never reaches payroll; one that opens payroll does.
    assert.ok(!affectedBy(['backend/modules/payroll/src/main/kotlin/x.kt']).includes('e2e/org.backups.spec.ts'));
    assert.ok(affectedBy(['backend/modules/ledger/src/main/kotlin/x.kt']).includes('e2e/journal.spec.ts'));
    assert.ok(affectedBy(['backend/modules/payroll/src/main/kotlin/x.kt']).includes('e2e/payroll.runs.spec.ts'));
  });

  it("payroll's close checks reach the periods spec (the upward PeriodCloseChecks edge)", () => {
    assert.ok(
      affectedBy(['backend/modules/payroll/src/main/kotlin/com/bbacore/payroll/prl/PayrollPeriodChecks.kt']).includes('e2e/periods.spec.ts')
    );
  });

  it("integrations' FEL certifier reaches the sales specs", () => {
    const selected = affectedBy(['backend/modules/integrations/src/main/kotlin/com/bbacore/integrations/fel/InfileFelCertifier.kt']);
    for (const name of ['sales.invoices', 'sales.counter', 'sales.sale-notes']) assert.ok(selected.includes(`e2e/${name}.spec.ts`), name);
    assert.ok(selected.length < specs.length, 'integrations is outside some closures');
  });

  it('shared inputs select every spec', () => {
    for (const path of [
      'web/projects/ui/src/lib/button.ts',
      'web/projects/core/src/lib/x.ts',
      'web/projects/web/i18n/es.json',
      'db/seeds/010_x.sql',
      'db/bootstrap/x.sql',
      'backend/modules/platform/src/main/kotlin/x.kt',
      'backend/app/src/main/resources/application.yml',
      'backend/openapi.json',
      'web/playwright.config.ts',
      'web/package-lock.json',
      'db/migrations/V20261212000000__reg_v231_codes.sql',
      'db/migrations/V20990101000000__platform_new.sql'
    ]) {
      assert.equal(affectedBy([path]).length, specs.length, path);
    }
  });

  it('files that are no input select nothing', () => {
    for (const path of [
      'docs/backlog.md',
      'backend/modules/ledger/src/test/kotlin/com/bbacore/ledger/X.kt',
      'backend/modules/ledger/README.md',
      'db/VERSION',
      'web/projects/areas/payroll/src/x.spec.ts',
      'web/CLAUDE.md',
      'scripts/e2e-affected.mjs',
      'scripts/e2e-affected.test.mjs',
      'web/e2e/areas.json',
      'backend/MODULE_API.md'
    ]) {
      assert.deepEqual(affectedBy([path]), [], path);
    }
  });

  it('a support file selects the specs that import it, a spec file only itself', () => {
    const selected = affectedBy(['web/e2e/support/payroll.ts']);
    assert.ok(selected.includes('e2e/payroll.runs.spec.ts'));
    assert.ok(!selected.includes('e2e/journal.spec.ts') || analyse('e2e/journal.spec.ts').closure.includes('web/e2e/support/payroll.ts'));
    assert.deepEqual(affectedBy(['web/e2e/journal.spec.ts']), ['e2e/journal.spec.ts']);
    assert.deepEqual(affectedBy(['web/e2e/journal.spec.ts'], { ignoreSpecFiles: true }), []);
  });

  it('a migration selects the specs whose closure holds its module', () => {
    const selected = affectedBy(['db/migrations/V20261113120400__coa_account.sql']);
    assert.ok(selected.includes('e2e/journal.spec.ts'));
    const payroll = affectedBy(['db/migrations/V20261222000000__prl_something.sql']);
    assert.ok(payroll.includes('e2e/payroll.runs.spec.ts') && !payroll.includes('e2e/org.backups.spec.ts'));
    assert.equal(unitOf('db/migrations/V20261211100000__int_exchange_rate.sql'), 'mig:int');
    assert.ok(analyse('e2e/journal.spec.ts').units.db.includes('mig:int'), 'the exchange rates are ledger tables under the int prefix');
  });
});

describe('versions and keys', () => {
  const git = (...args) => spawnSync('git', args, { cwd: REPO, encoding: 'utf8' }).stdout;
  it('release 0.338.15 changes no hashed text', () => {
    const files = ['web/package.json', 'web/package-lock.json', 'backend/build.gradle.kts', 'db/VERSION'];
    for (const file of files) {
      const before = git('show', `9a8bdb98~1:${file}`);
      const after = git('show', `9a8bdb98:${file}`);
      assert.notEqual(before, after, `${file} did change`);
      assert.equal(normaliseVersion(file, before), normaliseVersion(file, after), file);
    }
    for (const path of ['web/package.json', 'web/package-lock.json', 'backend/build.gradle.kts', 'db/VERSION']) {
      assert.deepEqual(affectedBy([path]).length === specs.length || path === 'db/VERSION', true);
    }
    assert.equal(normaliseVersion('db/VERSION', '0.1.2\n'), '');
  });

  it('normalises only the version lines', () => {
    const gradle = 'plugins {}\nallprojects {\n    version = "0.1.2"\n    group = "x"\n}\n// version = "9"\n';
    assert.equal(normaliseVersion('backend/build.gradle.kts', gradle).includes('"0.1.2"'), false);
    assert.ok(normaliseVersion('backend/build.gradle.kts', gradle).includes('group = "x"'));
    const lock =
      '{\n  "name": "w",\n  "version": "1.0.0",\n  "packages": {\n    "": {\n      "name": "w",\n      "version": "1.0.0"\n    },\n    "node_modules/a": {\n      "version": "2.0.0"\n    }\n  }\n}\n';
    const out = normaliseVersion('web/package-lock.json', lock);
    assert.equal(out.match(/"version": "1\.0\.0"/g), null);
    assert.ok(out.includes('"version": "2.0.0"'));
  });

  it('a key is stable and has the six parts', () => {
    const one = lib.keyOf('e2e/journal.spec.ts');
    assert.deepEqual(one, lib.keyOf('e2e/journal.spec.ts'));
    assert.deepEqual(Object.keys(one.parts), ['spec', 'global', 'shared-web', 'areas', 'backend', 'db']);
    assert.notEqual(one.key, lib.keyOf('e2e/payroll.runs.spec.ts').key);
  });
});

describe('the ledger', () => {
  const test = (title, status, extra = {}) => ({
    title,
    ok: status === 'expected',
    tests: [{ status, annotations: [], results: [{ status: status === 'expected' ? 'passed' : 'failed' }], ...extra }]
  });
  const report = (specsByFile, errors = []) => ({
    config: { rootDir: join(REPO, 'web', 'e2e') },
    errors,
    stats: {},
    suites: Object.entries(specsByFile).map(([file, list]) => ({ title: file, file, specs: list }))
  });

  it('passes a spec whose tests all passed or skipped themselves, and no other', () => {
    const skipped = { title: 's', tests: [{ status: 'skipped', annotations: [{ type: 'skip' }], results: [{ status: 'skipped' }] }] };
    const fixme = { title: 'f', tests: [{ status: 'skipped', annotations: [{ type: 'fixme' }], results: [] }] };
    const notRun = { title: 'n', tests: [{ status: 'skipped', annotations: [], results: [] }] };
    const flaky = { title: 'k', tests: [{ status: 'flaky', annotations: [], results: [{ status: 'failed' }, { status: 'passed' }] }] };
    const passed = lib.passedSpecs(
      report({
        'a.spec.ts': [test('1', 'expected'), skipped, fixme],
        'b.spec.ts': [test('1', 'expected'), test('2', 'unexpected')],
        'c.spec.ts': [test('1', 'expected'), notRun],
        'd.spec.ts': [flaky]
      })
    );
    assert.deepEqual(passed, ['e2e/a.spec.ts']);
    assert.deepEqual(lib.passedSpecs(report({ 'a.spec.ts': [test('1', 'expected')] }, [{ message: 'crash' }])), []);
  });

  it('records the pending keys of the passed specs only, and nothing for a filtered or crashed run', () => {
    const pending = {
      selected: ['e2e/a.spec.ts', 'e2e/b.spec.ts'],
      keys: {
        'e2e/a.spec.ts': { key: 'ka', parts: {} },
        'e2e/b.spec.ts': { key: 'kb', parts: {} },
        'e2e/z.spec.ts': { key: 'kz', parts: {} }
      }
    };
    const run = report({
      'a.spec.ts': [test('1', 'expected')],
      'b.spec.ts': [test('1', 'unexpected')],
      'z.spec.ts': [test('1', 'expected')]
    });
    assert.equal(lib.record({ pending, report: run, filtered: true }).recorded, 0);
    assert.equal(lib.record({ pending, report: run, exitCode: 130 }).recorded, 0);
    assert.equal(lib.record({ pending, report: run, exitCode: 1 }).recorded, 1, 'only the selected spec that passed');
    const ledger = JSON.parse(readFileSync(process.env['BBA_E2E_LEDGER'], 'utf8'));
    assert.deepEqual(Object.keys(ledger), ['e2e/a.spec.ts']);
    // The recorded key makes the spec unchanged; the rest stay selected.
    const chosen = lib.select({ ledger: { 'e2e/journal.spec.ts': lib.keyOf('e2e/journal.spec.ts') } });
    assert.ok(!chosen.selected.includes('e2e/journal.spec.ts') && chosen.selected.length === specs.length - 1);
    assert.equal(
      lib.select({ all: true, ledger: { 'e2e/journal.spec.ts': lib.keyOf('e2e/journal.spec.ts') } }).selected.length,
      specs.length
    );
  });
});

describe('the api calls of a spec', () => {
  it('maps a /api/v1 literal to the openapi tags, template parts being any', () => {
    assert.ok(lib.tagsOfApiLiteral('/api/v1/payroll/employees/${id}/settlement-draft').has('prl'));
    assert.ok(lib.tagsOfApiLiteral('/api/v1/journal-entries').has('jrn'));
    assert.equal(lib.tagsOfApiLiteral('/api/v1/${path}'), null);
    assert.equal(lib.tagsOfApiLiteral('/api/v1/nope-nothing').size, 0);
  });
});

describe('the footprint', () => {
  const at = Date.parse('2026-12-23T10:00:00.000Z');
  const test = (start, duration) => ({
    status: 'expected',
    annotations: [],
    results: [{ status: 'passed', startTime: new Date(start).toISOString(), duration }]
  });
  const report = {
    config: { rootDir: join(REPO, 'web', 'e2e') },
    errors: [],
    stats: {},
    suites: [
      { title: 'a', file: 'journal.spec.ts', specs: [{ title: '1', file: 'journal.spec.ts', tests: [test(at, 1000)] }] },
      {
        title: 'b',
        file: 'payroll.runs.spec.ts',
        suites: [{ title: 'inner', specs: [{ title: '2', file: 'payroll.runs.spec.ts', tests: [test(at + 2000, 1000)] }] }]
      }
    ]
  };

  it('matches a request to the operation of its path template, a static segment beating a parameter', () => {
    assert.equal(lib.matchOperation('GET', '/api/v1/journal-entries').op, 'GET /api/v1/journal-entries');
    assert.deepEqual(lib.matchOperation('GET', '/api/v1/payroll/settings').tags, ['prl']);
    assert.equal(
      lib.matchOperation('GET', '/api/v1/association/deduction-lots/preview').op,
      'GET /api/v1/association/deduction-lots/preview'
    );
    assert.equal(
      lib.matchOperation('GET', '/api/v1/association/deduction-lots/0190a7a0-0000-7000-8000-000000000001').op,
      'GET /api/v1/association/deduction-lots/{id}'
    );
    assert.equal(lib.matchOperation('GET', '/api/v1/nothing/like/this'), null);
    assert.equal(lib.matchOperation('GET', '/not-api'), null);
  });

  it('gives each request to the test whose interval holds it, in any line order, and drops the rest', () => {
    const log = [
      `${at + 2500} GET /api/v1/payroll/settings`,
      `${at + 100} POST /api/v1/journal-entries`,
      `${at + 2600} GET /api/v1/journal-entries`,
      `${at + 1500} GET /api/v1/payroll/settings`,
      `${at + 900} GET /api/v1/mystery/path/12345`,
      `${at - 50} GET /api/v1/me`,
      'a line that is not a request',
      `${at + 3500} GET /api/v1/me`
    ].join('\n');
    const found = lib.joinFootprints(report, log);
    assert.deepEqual([...found.keys()].sort(), ['e2e/journal.spec.ts', 'e2e/payroll.runs.spec.ts']);
    const journal = found.get('e2e/journal.spec.ts');
    assert.deepEqual([...journal.ops], ['POST /api/v1/journal-entries']);
    assert.deepEqual([...journal.unknown], ['GET /api/v1/mystery/path/{n}'], 'an unknown path is kept without its ids');
    assert.equal(journal.requests, 2);
    const payroll = found.get('e2e/payroll.runs.spec.ts');
    assert.deepEqual([...payroll.ops].sort(), ['GET /api/v1/journal-entries', 'GET /api/v1/payroll/settings']);
  });

  it('falls back on the static derivation without a footprint, and narrows the modules with one', () => {
    const spec = 'e2e/org.backups.spec.ts';
    const fallback = analyse(spec, {});
    assert.equal(fallback.source, 'static');
    const narrow = analyse(spec, { [spec]: { specPart: 'x', ops: ['GET /api/v1/payroll/settings'], unknown: [] } });
    assert.equal(narrow.source, 'footprint');
    assert.ok(narrow.modules.has('payroll') && narrow.modules.has('ledger'), 'its module and everything below');
    assert.ok(!narrow.modules.has('reporting') && !narrow.modules.has('assets'));
    assert.ok(narrow.units.backend.includes('mod:payroll') && !narrow.units.backend.includes('mod:reporting'));
    // The static areas and the spec files stay as they were.
    assert.deepEqual([...narrow.areas], [...fallback.areas]);
    assert.deepEqual(narrow.units.spec, fallback.units.spec);
  });

  it('counts a spec with a path unknown to openapi.json as calling every module', () => {
    const spec = 'e2e/org.backups.spec.ts';
    const all = analyse(spec, { [spec]: { specPart: 'x', ops: [], unknown: ['GET /api/v1/gone'] } });
    assert.equal(all.modules.size, 15);
    assert.match(all.modules.get('reporting'), /unknown path GET \/api\/v1\/gone/);
  });

  it('drops the operations nearly every spec calls, once enough specs have a footprint', () => {
    const footprints = {};
    specs.slice(0, 25).forEach((spec, i) => {
      footprints[spec] = {
        specPart: 'x',
        ops: ['GET /api/v1/payroll/settings', ...(i === 0 ? ['GET /api/v1/journal-entries'] : [])],
        unknown: []
      };
    });
    assert.deepEqual([...lib.ambientOps(footprints)], ['GET /api/v1/payroll/settings']);
    assert.equal(analyse(specs[3], footprints).modules.has('payroll'), false, 'only ambient calls: no module of its own');
    assert.ok(analyse(specs[0], footprints).modules.has('ledger'));
    assert.equal(lib.ambientOps({ [specs[0]]: { ops: ['GET /api/v1/payroll/settings'] } }).size, 0, 'too few footprints to tell');
  });

  it('records the footprint of a passed spec with the ledger, and the next selection finds the same key', () => {
    const spec = 'e2e/journal.spec.ts';
    const pending = { selected: [spec], keys: { [spec]: lib.keyOf(spec) }, hashes: Object.fromEntries(lib.currentHashes()) };
    const log = `${at + 100} GET /api/v1/journal-entries\n${at + 200} POST /api/v1/journal-entries\n`;
    const done = lib.record({ pending, report, log, exitCode: 0 });
    assert.equal(done.recorded, 1);
    assert.equal(done.footprints, 1);
    const stored = JSON.parse(readFileSync(process.env['BBA_E2E_FOOTPRINT'], 'utf8'));
    assert.deepEqual(stored[spec].ops, ['GET /api/v1/journal-entries', 'POST /api/v1/journal-entries']);
    assert.equal(stored[spec].specPart, lib.keyOf(spec).parts.spec);
    assert.equal(JSON.parse(readFileSync(process.env['BBA_E2E_LEDGER'], 'utf8'))[spec].key, lib.keyOf(spec, { footprints: stored }).key);
    // A failed spec, or a run with no log, refreshes no footprint.
    const failing = {
      ...report,
      suites: [{ ...report.suites[0], specs: [{ ...report.suites[0].specs[0], tests: [{ ...test(at, 1000), status: 'unexpected' }] }] }]
    };
    assert.equal(lib.record({ pending, report: failing, log, exitCode: 1 }).footprints, 0);
    assert.equal(lib.record({ pending, report, exitCode: 0 }).footprints, 0);
  });
});

describe('upward edges by usage', () => {
  const spec = 'e2e/org.backups.spec.ts';
  const withOps = (...ops) => analyse(spec, { [spec]: { specPart: 'x', ops, unknown: [] } });
  const whyAdded = (result, module) => result.modules.get(module);

  it('finds where each interface is used, not where it is implemented', () => {
    const usage = lib.interfaceUsage();
    assert.deepEqual([...usage.get('ledger|PeriodCloseChecks').tags].sort(), ['per', 'rep']);
    assert.deepEqual([...usage.get('approval|ApprovalPlans').tags], ['apr']);
    assert.ok(usage.get('sales|FelCertifier').tags.has('sal'));
    assert.ok(![...usage.get('ledger|PeriodCloseChecks').tags].includes('coa'));
  });

  it('does not take the close checks or the approval plans for a spec that only lists accounts', () => {
    const accounts = withOps('GET /api/v1/accounts');
    assert.ok(accounts.modules.has('ledger'));
    for (const module of ['association', 'assets', 'payroll', 'purchasing', 'sales', 'treasury']) {
      assert.ok(!/PeriodCloseChecks|ApprovalPlans/.test(whyAdded(accounts, module) ?? ''), module);
    }
    assert.ok(!accounts.modules.has('association'));
  });

  it('takes every implementer of PeriodCloseChecks for a spec that closes a period', () => {
    const close = withOps('POST /api/v1/periods/{id}/close');
    for (const module of ['association', 'assets', 'payroll', 'purchasing', 'sales', 'treasury']) {
      assert.match(
        whyAdded(close, module),
        /implements PeriodCloseChecks of ledger, used by prefix per, called through POST \/api\/v1\/periods/,
        module
      );
    }
  });

  it('takes the approval plans for a spec that calls the approval engine', () => {
    const approval = lib.matchOperation('GET', '/api/v1/approval-plans');
    const op = approval?.op;
    assert.ok(op, 'an approval operation exists');
    assert.match(whyAdded(withOps(op), 'association') ?? '', /ApprovalPlans of approval, used by prefix apr/);
  });

  it('takes the FEL certifier of integrations for a sales spec', () => {
    const sale = lib.matchOperation('GET', '/api/v1/sales');
    assert.ok(sale.tags.includes('sal'));
    assert.match(whyAdded(withOps(sale.op), 'integrations') ?? '', /implements FelCertifier of sales, used by prefix sal/);
    assert.ok(!withOps('GET /api/v1/accounts').modules.has('integrations'));
  });

  it('keeps the seeds behaviour for a spec with no footprint', () => {
    const none = analyse(spec, {});
    assert.equal(none.source, 'static');
    assert.ok(none.modules.has('ledger'));
  });
});

after(() => {
  writeFileSync(join(scratch, 'done'), '');
});
