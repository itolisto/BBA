/**
 * Where the e2e stack listens (scripts/e2e.sh starts it: PostgreSQL, Mailpit, the API and `ng serve`, all separate from the
 * development stack). The defaults are the e2e ports, so a bare `npx playwright test` can never reach the development stack
 * on 4200 and 8080 by accident; the script passes the same values through the environment.
 */
export const WEB_URL = process.env['BBA_E2E_WEB_URL'] ?? 'http://localhost:14200';
export const API_URL = process.env['BBA_E2E_API_URL'] ?? 'http://localhost:18080';
export const MAILPIT_URL = process.env['BBA_MAILPIT_URL'] ?? 'http://127.0.0.1:18035';

/** The ports of the development stack. The specs write irreversible data (entries, invoices, users): they never run there. */
const DEVELOPMENT_PORTS = ['4200', '8080'];

/** True when the API or the web server the specs were pointed at is the development stack's. */
export const pointsAtDevelopmentStack = (): boolean => [WEB_URL, API_URL].some((url) => DEVELOPMENT_PORTS.includes(new URL(url).port));
