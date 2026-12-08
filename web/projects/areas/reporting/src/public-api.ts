export { REPORTING_ROUTES } from './reporting.routes';
// "Por atender" (UC-REP-004) and "Inicio ejecutivo" (UC-REP-003): the shell's own paths load them (ADR-0024), since an area cannot
// own a root path.
export { PendingPage } from './home/pending-page';
export { ExecutiveHomePage } from './home/executive-home-page';
