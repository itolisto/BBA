import { API_URL, pointsAtDevelopmentStack } from './stack';

// Fails early, with the reason, when the stack the specs need is not there.
export default async function globalSetup(): Promise<void> {
  // Playwright starts the web server before the global setup: scripts/e2e.sh passes its start time to print when it answered.
  const startedAt = Number(process.env['BBA_E2E_SPECS_START_MS']);
  if (startedAt > 0) console.log(`e2e-time: web-ready   ${String(Math.round((Date.now() - startedAt) / 1000)).padStart(4)} s`);
  if (!process.env['BBA_DEMO_PASSWORD']) {
    throw new Error('Set BBA_DEMO_PASSWORD to the demo password written in db/seeds/README.md ("Demo users").');
  }
  // The specs create users, entries and invoices that can never be deleted: only the stack scripts/e2e.sh starts is theirs.
  if (pointsAtDevelopmentStack() && process.env['BBA_E2E_ALLOW_DEV_STACK'] !== '1') {
    throw new Error(
      'The e2e specs are pointed at the development stack (ports 4200/8080) and would write to its database. ' +
        'Run scripts/e2e.sh, which starts a stack of its own; set BBA_E2E_ALLOW_DEV_STACK=1 only to run on the development stack on purpose.'
    );
  }
  try {
    const answer = await fetch(`${API_URL}/api/v1/me`);
    if (answer.status !== 401) throw new Error(`GET /api/v1/me answered ${answer.status}`);
  } catch (error) {
    throw new Error(`The e2e API is not running on ${API_URL}: start the whole stack with scripts/e2e.sh (${String(error)})`);
  }
}
