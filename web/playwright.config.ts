import { defineConfig, devices } from '@playwright/test';

// e2e test cases of the use cases (Layer `e2e`), named by their TC id, against the real local stack (ADR-0011):
//   docker compose up -d && docker compose run --rm migrate && docker compose run --rm seed   (repository root)
//   ./gradlew :app:bootRun --args='--spring.profiles.active=dev'                                (backend/, port 8080)
//   BBA_DEMO_PASSWORD=<the demo password of db/seeds/README.md> npm run e2e                     (web/; starts ng serve)
// The specs share the seeded demo tenant, so they run one at a time and put back what they change.
export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  forbidOnly: !!process.env['CI'],
  retries: 0,
  reporter: [['list']],
  globalSetup: './e2e/support/global-setup.ts',
  use: {
    baseURL: 'http://localhost:4200',
    locale: 'es-GT',
    trace: 'retain-on-failure'
  },
  // channel 'chromium' runs the full browser in new headless mode. The default headless shell (build 1255) never fires
  // requestAnimationFrame on macOS 27, so no element ever counts as stable (found 2026-11-14).
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'], channel: 'chromium' } }],
  webServer: {
    command: 'npm start',
    url: 'http://localhost:4200',
    reuseExistingServer: true,
    timeout: 120_000
  }
});
