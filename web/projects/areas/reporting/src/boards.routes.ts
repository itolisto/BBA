import { Routes } from '@angular/router';
import { requirePermission } from '@bba/core';
import { BoardPage } from './board/board-page';
import { ExecutiveHomePage } from './home/executive-home-page';

/**
 * The boards (ADR-0024, 1d): the shell loads them under `/tableros` inside its full-screen frame, with no rail. "Inicio ejecutivo"
 * (UC-REP-003) is every signed-in user's, its tiles each by its own code (BR-REP-008); "Junta directiva" (UC-REP-005) needs
 * `report.read`, as at `/reportes/junta-directiva`, which now redirects here.
 */
export const BOARD_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'inicio-ejecutivo' },
  { path: 'inicio-ejecutivo', component: ExecutiveHomePage },
  { path: 'junta-directiva', component: BoardPage, canActivate: [requirePermission('report.read')] }
];
