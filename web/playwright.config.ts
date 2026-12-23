import { defineConfig, devices } from '@playwright/test';
import { API_URL, WEB_URL } from './e2e/support/stack';

const distBuild = process.env['BBA_E2E_DIST'] === '1';
const webPort = new URL(WEB_URL).port;

// e2e test cases of the use cases (Layer `e2e`), named by their TC id, against a stack of their own (ADR-0011, amended):
//   BBA_DEMO_PASSWORD=<the demo password of db/seeds/README.md> scripts/e2e.sh                   (repository root)
// The script starts a separate PostgreSQL and Mailpit (docker project bba-e2e, seeded), the API and this web server on their own
// ports, runs `npm run e2e` here and removes the stack, so the development stack and its data are never touched.
// The specs share the seeded demo tenant, so they run one at a time and put back what they change.
export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  forbidOnly: !!process.env['CI'],
  retries: 0,
  // BBA_E2E_JSON_REPORT=<file> adds Playwright's JSON report, which scripts/e2e-affected.mjs reads to record the specs that passed.
  reporter: process.env['BBA_E2E_JSON_REPORT'] ? [['list'], ['json', { outputFile: process.env['BBA_E2E_JSON_REPORT'] }]] : [['list']],
  globalSetup: './e2e/support/global-setup.ts',
  use: {
    baseURL: WEB_URL,
    locale: 'es-GT',
    trace: 'retain-on-failure'
  },
  // channel 'chromium' runs the full browser in new headless mode. The default headless shell (build 1255) never fires
  // requestAnimationFrame on macOS 27, so no element ever counts as stable (found 2026-11-14).
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'], channel: 'chromium' } }],
  webServer: {
    // Its own server, never the development one, and /api goes to the e2e API in both forms. With BBA_E2E_DIST=1 it serves the
    // production build (`npx ng build` in web/, output dist/web/browser) through e2e/support/serve-dist.mjs: what ships, and no
    // `ng serve` start-up. Otherwise it is `ng serve` with proxy.e2e.conf.mjs.
    command: distBuild
      ? `node e2e/support/serve-dist.mjs --port ${webPort}`
      : `npx ng serve --port ${webPort} --proxy-config proxy.e2e.conf.mjs`,
    url: WEB_URL,
    env: { BBA_E2E_API_URL: API_URL },
    reuseExistingServer: false,
    timeout: distBuild ? 30_000 : 120_000
  }
});
