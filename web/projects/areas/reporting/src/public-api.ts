export { REPORTING_ROUTES } from './reporting.routes';
// "Por atender" (UC-REP-004) and the boards, "Inicio ejecutivo" (UC-REP-003) and "Junta directiva" (UC-REP-005): the shell's own
// paths load them (ADR-0024), the boards inside its full-screen frame, since an area cannot own a root path.
export { PendingPage } from './home/pending-page';
export { BOARD_ROUTES } from './boards.routes';
