// The proxy of the e2e web server (web/playwright.config.ts passes the API address): /api goes to the e2e API, never to
// the development API on 8080. No default on purpose: without the variable the server must not start.
const target = process.env['BBA_E2E_API_URL'];
if (!target) throw new Error('BBA_E2E_API_URL is not set: the e2e web server is started by Playwright (scripts/e2e.sh).');

export default {
  '/api': { target, secure: false, changeOrigin: false }
};
